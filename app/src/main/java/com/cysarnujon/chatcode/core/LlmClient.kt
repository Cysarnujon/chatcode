package com.cysarnujon.chatcode.core

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Endereço + chave de um provedor. */
data class Endpoint(val baseUrl: String, val apiKey: String?)

class ApiException(val code: Int, message: String, val body: String = "") : IOException(message)

/** Pedido de ferramenta feito pelo modelo. */
data class ToolCallRequest(val id: String, val name: String, val arguments: String)

data class CompletionResult(
    val text: String,
    val reasoning: String,
    val toolCalls: List<ToolCallRequest>,
    val finishReason: String
)

/**
 * Cliente da API de chat compatível com a OpenAI (/chat/completions e /models),
 * com respostas em tempo real (stream) e chamadas de ferramentas.
 */
class LlmClient(private val http: OkHttpClient = defaultHttp()) {

    companion object {
        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

        /** Aceita a URL base com ou sem "/chat/completions" ou "/models" no fim. */
        fun normalizeBaseUrl(raw: String): String {
            var url = raw.trim().trimEnd('/')
            for (suffix in listOf("/chat/completions", "/completions", "/models")) {
                if (url.endsWith(suffix, ignoreCase = true)) url = url.dropLast(suffix.length).trimEnd('/')
            }
            if (url.isNotEmpty() && !url.startsWith("http://", true) && !url.startsWith("https://", true)) {
                url = "https://$url"
            }
            return url
        }

        /** Mensagem de erro em português para cada situação. */
        fun friendlyError(e: Throwable): String = when (e) {
            is ApiException -> when (e.code) {
                400 -> "O provedor recusou o pedido (400). ${shortDetail(e.body)}".trim()
                401, 403 -> "O provedor recusou a chave de API (${e.code}). Confira a chave em Provedores."
                404 -> "Modelo ou endereço não encontrado (404). Confira o nome do modelo e a URL do provedor."
                408, 504 -> "O provedor demorou demais para responder (${e.code}). Tente de novo."
                413 -> "A conversa ficou grande demais para este modelo (413). Comece uma conversa nova."
                429 -> "Limite de uso do provedor atingido (429). Espere um pouco ou troque de modelo."
                in 500..599 -> "O provedor está com problema agora (${e.code}). Tente de novo ou troque de modelo."
                else -> "Erro ${e.code} do provedor. ${shortDetail(e.body)}".trim()
            }
            is java.net.UnknownHostException -> "Sem internet ou endereço do provedor errado."
            is java.net.SocketTimeoutException -> "O provedor demorou demais para responder. Tente de novo."
            is javax.net.ssl.SSLException -> "Falha de conexão segura com o provedor."
            else -> e.message?.takeIf { it.isNotBlank() } ?: "Erro desconhecido."
        }

        fun shortDetail(body: String): String {
            if (body.isBlank()) return ""
            val msg = runCatching {
                val o = JSONObject(body)
                val err = o.opt("error")
                when (err) {
                    is JSONObject -> err.optString("message")
                    is String -> err
                    else -> o.optString("message")
                }
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: body
            return msg.replace(Regex("\\s+"), " ").take(220)
        }
    }

    private fun Request.Builder.auth(apiKey: String?): Request.Builder {
        // Sem chave não manda Authorization: alguns provedores sem chave recusam o cabeçalho vazio.
        if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer ${apiKey.trim()}")
        header("User-Agent", "ChatCode-Android")
        return this
    }

    /** Lista os modelos do provedor (GET /models). */
    fun listModels(endpoint: Endpoint): List<String> {
        val request = Request.Builder()
            .url(normalizeBaseUrl(endpoint.baseUrl) + "/models")
            .auth(endpoint.apiKey)
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw ApiException(response.code, "HTTP ${response.code}", body)
            val root = runCatching { JSONObject(body) }.getOrNull()
            val arr: JSONArray = root?.optJSONArray("data")
                ?: root?.optJSONArray("models")
                ?: runCatching { JSONArray(body) }.getOrNull()
                ?: throw ApiException(response.code, "Resposta sem lista de modelos", body)
            val ids = (0 until arr.length()).mapNotNull { i ->
                when (val item = arr.opt(i)) {
                    is JSONObject -> item.optString("id").ifBlank { item.optString("name") }
                    is String -> item
                    else -> null
                }
            }.map { it.removePrefix("models/") }.filter { it.isNotBlank() }
            return ids.distinct().sorted()
        }
    }

    /**
     * Envia a conversa e lê a resposta em tempo real.
     * [messages] já no formato da API; [tools] no formato "tools" da API (ou null).
     */
    fun complete(
        endpoint: Endpoint,
        model: String,
        messages: JSONArray,
        tools: JSONArray?,
        temperature: Double?,
        onText: (String) -> Unit,
        onReasoning: (String) -> Unit,
        onCall: (Call) -> Unit = {}
    ): CompletionResult {
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", true)
        if (temperature != null) payload.put("temperature", temperature)
        if (tools != null && tools.length() > 0) {
            payload.put("tools", tools)
            payload.put("tool_choice", "auto")
        }
        val request = Request.Builder()
            .url(normalizeBaseUrl(endpoint.baseUrl) + "/chat/completions")
            .auth(endpoint.apiKey)
            .header("Accept", "text/event-stream, application/json")
            .post(payload.toString().toRequestBody(JSON_TYPE))
            .build()
        val call = http.newCall(request)
        onCall(call)
        call.execute().use { response ->
            if (!response.isSuccessful) {
                val body = response.body?.string().orEmpty()
                throw ApiException(response.code, "HTTP ${response.code}", body)
            }
            val body = response.body ?: throw ApiException(response.code, "Resposta vazia")
            val contentType = response.header("Content-Type").orEmpty()
            val splitter = ThinkSplitter(onText, onReasoning)
            val reasoning = StringBuilder()
            val calls = sortedMapOf<Int, ToolCallBuilder>()
            var finish = ""

            fun handleChoice(choice: JSONObject, isDelta: Boolean) {
                val part = if (isDelta) choice.optJSONObject("delta") else choice.optJSONObject("message")
                if (part != null) {
                    val r = part.optString("reasoning_content").ifEmpty { part.optString("reasoning") }
                    if (r.isNotEmpty() && r != "null") {
                        reasoning.append(r)
                        onReasoning(r)
                    }
                    val content = if (part.isNull("content")) "" else part.optString("content")
                    if (content.isNotEmpty()) splitter.feed(content)
                    val tc = part.optJSONArray("tool_calls")
                    if (tc != null) {
                        for (i in 0 until tc.length()) {
                            val item = tc.getJSONObject(i)
                            val index = if (item.has("index")) item.optInt("index") else i
                            val builder = calls.getOrPut(index) { ToolCallBuilder() }
                            item.optString("id").takeIf { it.isNotBlank() && it != "null" }?.let { builder.id = it }
                            item.optJSONObject("function")?.let { fn ->
                                fn.optString("name").takeIf { it.isNotBlank() && it != "null" }?.let {
                                    if (isDelta) builder.name.append(it) else { builder.name.setLength(0); builder.name.append(it) }
                                }
                                val args = fn.opt("arguments")
                                when (args) {
                                    is String -> builder.args.append(args)
                                    is JSONObject -> builder.args.append(args.toString())
                                }
                            }
                        }
                    }
                }
                choice.optString("finish_reason").takeIf { it.isNotBlank() && it != "null" }?.let { finish = it }
            }

            fun checkError(o: JSONObject) {
                val err = o.opt("error") ?: return
                val msg = when (err) {
                    is JSONObject -> err.optString("message").ifBlank { err.toString() }
                    else -> err.toString()
                }
                val code = (err as? JSONObject)?.optInt("code", 500)?.takeIf { it in 400..599 } ?: 500
                throw ApiException(code, msg, o.toString())
            }

            if (contentType.contains("application/json", ignoreCase = true) && !contentType.contains("stream")) {
                // Provedor ignorou o stream e respondeu tudo de uma vez.
                val text = body.string()
                val o = runCatching { JSONObject(text) }.getOrElse { throw ApiException(502, "Resposta inválida", text) }
                checkError(o)
                val choices = o.optJSONArray("choices")
                if (choices != null && choices.length() > 0) handleChoice(choices.getJSONObject(0), isDelta = false)
            } else {
                val source = body.source()
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith(":")) continue
                    if (!trimmed.startsWith("data:")) {
                        // Alguns provedores mandam o erro como JSON puro dentro do stream.
                        if (trimmed.startsWith("{")) runCatching { JSONObject(trimmed) }.getOrNull()?.let { checkError(it) }
                        continue
                    }
                    val data = trimmed.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val o = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    checkError(o)
                    val choices = o.optJSONArray("choices") ?: continue
                    if (choices.length() == 0) continue
                    handleChoice(choices.getJSONObject(0), isDelta = true)
                }
            }
            splitter.finish()
            val toolCalls = calls.values.mapIndexedNotNull { i, b ->
                val name = b.name.toString().trim()
                if (name.isEmpty()) null
                else ToolCallRequest(b.id.ifBlank { "call_$i" }, name, b.args.toString().ifBlank { "{}" })
            }
            return CompletionResult(
                text = splitter.text.toString(),
                reasoning = reasoning.toString() + splitter.thought.toString(),
                toolCalls = toolCalls,
                finishReason = finish
            )
        }
    }

    private class ToolCallBuilder {
        var id: String = ""
        val name = StringBuilder()
        val args = StringBuilder()
    }
}

/**
 * Separa o raciocínio que alguns modelos mandam entre <think> e </think>
 * do texto da resposta, mesmo quando a tag chega quebrada em pedaços.
 */
class ThinkSplitter(
    private val onText: (String) -> Unit,
    private val onThought: (String) -> Unit
) {
    val text = StringBuilder()
    val thought = StringBuilder()
    private var inThink = false
    private var pending = ""
    private var started = false

    fun feed(chunk: String) {
        var s = pending + chunk
        pending = ""
        while (s.isNotEmpty()) {
            val tag = if (inThink) "</think>" else "<think>"
            val idx = s.indexOf(tag)
            if (idx >= 0) {
                emit(s.substring(0, idx))
                inThink = !inThink
                s = s.substring(idx + tag.length)
                if (!inThink) s = s.trimStart('\n')
                continue
            }
            // Guarda um possível começo de tag para o próximo pedaço.
            var keep = 0
            for (k in minOf(tag.length - 1, s.length) downTo 1) {
                if (tag.startsWith(s.substring(s.length - k))) { keep = k; break }
            }
            emit(s.substring(0, s.length - keep))
            pending = s.substring(s.length - keep)
            s = ""
        }
    }

    private fun emit(part: String) {
        if (part.isEmpty()) return
        if (inThink) {
            thought.append(part); onThought(part)
        } else {
            val out = if (!started) part.trimStart() else part
            if (out.isEmpty()) return
            started = true
            text.append(out); onText(out)
        }
    }

    fun finish() {
        if (pending.isNotEmpty()) {
            val p = pending
            pending = ""
            emit(p)
        }
    }
}
