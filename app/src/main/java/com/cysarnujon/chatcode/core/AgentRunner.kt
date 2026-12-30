package com.cysarnujon.chatcode.core

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import org.json.JSONArray
import org.json.JSONObject

/** Mensagem do histórico enviada ao modelo. */
data class HistoryItem(val role: String, val text: String, val imageDataUrl: String? = null)

/** O que já apareceu da resposta (texto, raciocínio e ferramentas usadas). */
data class AgentProgress(
    val text: String = "",
    val reasoning: String = "",
    val tools: List<ToolRecord> = emptyList()
)

/**
 * Roda um agente: manda a conversa, executa as ferramentas que o modelo pedir
 * (perguntando antes quando a ferramenta exige) e repete até a resposta final.
 */
class AgentRunner(private val client: LlmClient) {

    companion object {
        const val PLAN_TOOL = "plano"

        fun buildMessages(systemPrompt: String, history: List<HistoryItem>): JSONArray {
            val arr = JSONArray()
            if (systemPrompt.isNotBlank()) arr.put(JSONObject().put("role", "system").put("content", systemPrompt))
            history.forEach { h ->
                val msg = JSONObject().put("role", h.role)
                if (h.imageDataUrl != null && h.role == "user") {
                    msg.put(
                        "content",
                        JSONArray()
                            .put(JSONObject().put("type", "text").put("text", h.text.ifBlank { "Veja a imagem." }))
                            .put(
                                JSONObject().put("type", "image_url")
                                    .put("image_url", JSONObject().put("url", h.imageDataUrl))
                            )
                    )
                } else {
                    msg.put("content", h.text)
                }
                arr.put(msg)
            }
            return arr
        }

        /** Texto do erro, mesmo quando a exceção não tem mensagem. */
        fun describeError(e: Throwable): String {
            val msg = e.message?.takeIf { it.isNotBlank() }
            return when (e) {
                is java.net.UnknownHostException -> "Sem internet (não achei o servidor)."
                is java.net.SocketTimeoutException -> "O servidor demorou demais para responder."
                else -> msg?.let { "${e.javaClass.simpleName}: $it" } ?: e.javaClass.simpleName
            }
        }

        /** O provedor recusou porque não aceita ferramentas? */
        fun looksLikeToolsUnsupported(e: ApiException): Boolean {
            if (e.code !in setOf(400, 404, 405, 415, 422, 500, 501)) return false
            val b = e.body.lowercase()
            return listOf("tool", "function", "unsupported", "not support", "não suport").any { b.contains(it) }
        }
    }

    /** Modelos que já recusaram ferramentas nesta sessão do app. */
    private val noToolModels = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    suspend fun run(
        endpoint: Endpoint,
        model: String,
        systemPrompt: String,
        history: List<HistoryItem>,
        tools: List<ToolSpec>,
        temperature: Double?,
        needsPermission: (String) -> Boolean,
        askPermission: suspend (ToolRecord) -> Boolean,
        onUpdate: (AgentProgress) -> Unit,
        maxRounds: Int = 8
    ): AgentProgress {
        val messages = buildMessages(systemPrompt, history)
        val modelKey = endpoint.baseUrl + "|" + model
        var useTools = tools.isNotEmpty() && modelKey !in noToolModels
        val toolsJson = JSONArray().apply { tools.forEach { put(it.toApi()) } }
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val records = mutableListOf<ToolRecord>()

        fun publish() = onUpdate(AgentProgress(text.toString(), reasoning.toString(), records.toList()))

        var round = 0
        while (true) {
            val lastRound = round >= maxRounds
            val sendTools = useTools && !lastRound
            val roundStart = text.length
            val result = try {
                completeCancellable(endpoint, model, messages, if (sendTools) toolsJson else null, temperature,
                    onText = { piece ->
                        if (text.length == roundStart && roundStart > 0 && !text.endsWith("\n")) text.append("\n\n")
                        text.append(piece); publish()
                    },
                    onReasoning = { piece -> reasoning.append(piece); publish() }
                )
            } catch (e: ApiException) {
                if (sendTools && looksLikeToolsUnsupported(e)) {
                    noToolModels += modelKey
                    useTools = false
                    continue
                }
                throw e
            }

            if (result.toolCalls.isEmpty() || !sendTools) {
                if (text.isBlank() && result.text.isBlank() && records.isNotEmpty() && !lastRound) {
                    // Modelo usou ferramentas e parou sem texto: pede o fechamento.
                    round = maxRounds
                    continue
                }
                publish()
                return AgentProgress(text.toString().trim(), reasoning.toString(), records.toList())
            }

            // Registra o pedido de ferramentas na conversa enviada ao modelo.
            val assistant = JSONObject().put("role", "assistant")
            val roundText = text.substring(minOf(roundStart, text.length)).trim()
            assistant.put("content", if (roundText.isEmpty()) JSONObject.NULL else roundText)
            assistant.put("tool_calls", JSONArray().apply {
                result.toolCalls.forEach { c ->
                    put(
                        JSONObject().put("id", c.id).put("type", "function")
                            .put("function", JSONObject().put("name", c.name).put("arguments", c.arguments))
                    )
                }
            })
            messages.put(assistant)

            for (call in result.toolCalls) {
                val spec = tools.firstOrNull { it.name == call.name }
                val args = runCatching { JSONObject(call.arguments) }.getOrElse { JSONObject() }
                val prettyArgs = args.toString()
                val index = records.size
                val output: String
                if (spec == null) {
                    output = JSONObject().put("erro", "Ferramenta \"${call.name}\" não existe").toString()
                    records += ToolRecord(call.name, prettyArgs, output, "erro")
                } else {
                    var allowed = true
                    if (needsPermission(call.name)) {
                        records += ToolRecord(call.name, prettyArgs, "", "aguardando")
                        publish()
                        allowed = askPermission(records[index])
                        records.removeAt(index)
                    }
                    if (!allowed) {
                        output = JSONObject().put("erro", "A pessoa não permitiu usar esta ferramenta agora.").toString()
                        records += ToolRecord(call.name, prettyArgs, output, "recusada")
                    } else {
                        records += ToolRecord(call.name, prettyArgs, "", "rodando")
                        publish()
                        val out = try {
                            // Ferramentas usam internet: nunca na linha principal (o Android bloqueia).
                            withContext(Dispatchers.IO) { spec.run(args) }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            JSONObject().put("erro", describeError(e)).toString()
                        }
                        output = out
                        val failed = runCatching { JSONObject(out).has("erro") }.getOrDefault(false)
                        records[index] = ToolRecord(call.name, prettyArgs, out, if (failed) "erro" else "ok")
                    }
                }
                publish()
                messages.put(
                    JSONObject().put("role", "tool").put("tool_call_id", call.id)
                        .put("content", output.take(16000))
                )
            }
            round++
        }
    }

    private suspend fun completeCancellable(
        endpoint: Endpoint,
        model: String,
        messages: JSONArray,
        tools: JSONArray?,
        temperature: Double?,
        onText: (String) -> Unit,
        onReasoning: (String) -> Unit
    ): CompletionResult = coroutineScope {
        val holder = AtomicReference<Call?>(null)
        val watcher = launch {
            try {
                awaitCancellation()
            } finally {
                holder.get()?.cancel()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                client.complete(endpoint, model, messages, tools, temperature, onText, onReasoning) { holder.set(it) }
            }
        } finally {
            holder.set(null)
            watcher.cancel()
        }
    }
}
