package com.cysarnujon.chatcode.core

import java.util.UUID

fun newId(): String = UUID.randomUUID().toString()

/** Provedor compatível com a API de chat da OpenAI. A chave fica fora daqui (guardada criptografada). */
data class Provider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val models: List<String>,
    val builtIn: Boolean = false,
    val keyUrl: String = "",
    val note: String = ""
)

/** Como uma ferramenta pode ser usada pelo agente. */
enum class ToolPolicy(val label: String) {
    DESLIGADA("Desligada"),
    PERGUNTAR("Perguntar antes"),
    LIBERADA("Liberada")
}

/** Agente: um jeito de trabalhar (instruções, ferramentas, modelo preferido). */
data class Agent(
    val id: String,
    val name: String,
    val emoji: String,
    val color: Long,
    val description: String,
    val instructions: String,
    val tools: Set<String>,
    val temperature: Double? = null,
    val providerId: String = "",
    val model: String = "",
    val builtIn: Boolean = false
)

data class ToolRecord(
    val name: String,
    val arguments: String,
    val result: String,
    val status: String // "ok", "recusada", "erro", "rodando", "aguardando"
)

data class ChatMessage(
    val id: String = newId(),
    val role: String, // "user" ou "assistant"
    val text: String,
    val reasoning: String = "",
    val imageDataUrl: String? = null,
    val tools: List<ToolRecord> = emptyList(),
    val model: String = "",
    val providerName: String = "",
    val agentId: String = "",
    val error: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

data class Conversation(
    val id: String = newId(),
    val title: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val pinned: Boolean = false
)

data class MemoryItem(
    val id: String = newId(),
    val text: String,
    val createdAt: Long = System.currentTimeMillis()
)

/** Título automático a partir da primeira mensagem. */
fun autoTitle(text: String): String {
    val clean = text.replace(Regex("\\s+"), " ").trim()
    if (clean.isEmpty()) return "Nova conversa"
    return if (clean.length <= 48) clean else clean.take(47).trimEnd() + "…"
}
