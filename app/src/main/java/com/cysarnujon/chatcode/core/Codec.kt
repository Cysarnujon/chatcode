package com.cysarnujon.chatcode.core

import org.json.JSONArray
import org.json.JSONObject

/** Converte os dados do app para JSON e de volta. */
object Codec {

    private fun JSONArray.strings(): List<String> =
        (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }

    private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key, "")

    // ---- Provedores ----
    fun providerToJson(p: Provider): JSONObject = JSONObject()
        .put("id", p.id).put("name", p.name).put("baseUrl", p.baseUrl)
        .put("models", JSONArray(p.models)).put("builtIn", p.builtIn)
        .put("keyUrl", p.keyUrl).put("note", p.note)

    fun providerFromJson(o: JSONObject): Provider = Provider(
        id = o.str("id"), name = o.str("name"), baseUrl = o.str("baseUrl"),
        models = o.optJSONArray("models")?.strings() ?: emptyList(),
        builtIn = o.optBoolean("builtIn", false), keyUrl = o.str("keyUrl"), note = o.str("note")
    )

    fun encodeProviders(list: List<Provider>): String =
        JSONArray().apply { list.forEach { put(providerToJson(it)) } }.toString()

    fun decodeProviders(raw: String?): List<Provider> = runCatching {
        val arr = JSONArray(raw ?: return emptyList())
        (0 until arr.length()).map { providerFromJson(arr.getJSONObject(it)) }
            .filter { it.id.isNotBlank() }
    }.getOrDefault(emptyList())

    // ---- Agentes ----
    fun agentToJson(a: Agent): JSONObject = JSONObject()
        .put("id", a.id).put("name", a.name).put("emoji", a.emoji).put("color", a.color)
        .put("description", a.description).put("instructions", a.instructions)
        .put("tools", JSONArray(a.tools.toList())).put("temperature", a.temperature ?: JSONObject.NULL)
        .put("providerId", a.providerId).put("model", a.model).put("builtIn", a.builtIn)

    fun agentFromJson(o: JSONObject): Agent = Agent(
        id = o.str("id"), name = o.str("name"), emoji = o.str("emoji").ifBlank { "🤖" },
        color = o.optLong("color", 0xFFE879F9), description = o.str("description"),
        instructions = o.str("instructions"),
        tools = o.optJSONArray("tools")?.strings()?.toSet() ?: emptySet(),
        temperature = if (o.isNull("temperature") || !o.has("temperature")) null else o.optDouble("temperature"),
        providerId = o.str("providerId"), model = o.str("model"), builtIn = o.optBoolean("builtIn", false)
    )

    fun encodeAgents(list: List<Agent>): String =
        JSONArray().apply { list.forEach { put(agentToJson(it)) } }.toString()

    fun decodeAgents(raw: String?): List<Agent> = runCatching {
        val arr = JSONArray(raw ?: return emptyList())
        (0 until arr.length()).map { agentFromJson(arr.getJSONObject(it)) }.filter { it.id.isNotBlank() }
    }.getOrDefault(emptyList())

    // ---- Conversas ----
    private fun toolToJson(t: ToolRecord) = JSONObject()
        .put("name", t.name).put("arguments", t.arguments).put("result", t.result).put("status", t.status)

    private fun toolFromJson(o: JSONObject) = ToolRecord(
        name = o.str("name"), arguments = o.str("arguments"), result = o.str("result"), status = o.str("status")
    )

    fun messageToJson(m: ChatMessage): JSONObject = JSONObject()
        .put("id", m.id).put("role", m.role).put("text", m.text).put("reasoning", m.reasoning)
        .put("image", m.imageDataUrl ?: JSONObject.NULL)
        .put("arquivo", m.fileName ?: JSONObject.NULL)
        .put("arquivo_texto", m.fileText ?: JSONObject.NULL)
        .put("tools", JSONArray().apply { m.tools.forEach { put(toolToJson(it)) } })
        .put("model", m.model).put("providerName", m.providerName).put("agentId", m.agentId)
        .put("error", m.error).put("createdAt", m.createdAt)

    fun messageFromJson(o: JSONObject): ChatMessage = ChatMessage(
        id = o.str("id").ifBlank { newId() }, role = o.str("role"), text = o.str("text"),
        reasoning = o.str("reasoning"),
        imageDataUrl = if (o.isNull("image")) null else o.optString("image").takeIf { it.isNotBlank() },
        fileName = if (o.isNull("arquivo")) null else o.optString("arquivo").takeIf { it.isNotBlank() },
        fileText = if (o.isNull("arquivo_texto")) null else o.optString("arquivo_texto"),
        tools = o.optJSONArray("tools")?.let { arr -> (0 until arr.length()).map { toolFromJson(arr.getJSONObject(it)) } }
            ?: emptyList(),
        model = o.str("model"), providerName = o.str("providerName"), agentId = o.str("agentId"),
        error = o.optBoolean("error", false), createdAt = o.optLong("createdAt", 0L)
    )

    fun conversationToJson(c: Conversation): JSONObject = JSONObject()
        .put("id", c.id).put("title", c.title).put("createdAt", c.createdAt).put("updatedAt", c.updatedAt)
        .put("pinned", c.pinned)
        .put("messages", JSONArray().apply { c.messages.forEach { put(messageToJson(it)) } })

    fun conversationFromJson(o: JSONObject): Conversation = Conversation(
        id = o.str("id").ifBlank { newId() }, title = o.str("title"),
        createdAt = o.optLong("createdAt", 0L), updatedAt = o.optLong("updatedAt", 0L),
        pinned = o.optBoolean("pinned", false),
        messages = o.optJSONArray("messages")?.let { arr ->
            (0 until arr.length()).map { messageFromJson(arr.getJSONObject(it)) }
        } ?: emptyList()
    )

    fun encodeConversations(list: List<Conversation>): String =
        JSONArray().apply { list.forEach { put(conversationToJson(it)) } }.toString()

    fun decodeConversations(raw: String?): List<Conversation> = runCatching {
        val arr = JSONArray(raw ?: return emptyList())
        (0 until arr.length()).map { conversationFromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    // ---- Memória ----
    fun encodeMemory(list: List<MemoryItem>): String = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("text", it.text).put("createdAt", it.createdAt)) }
    }.toString()

    fun decodeMemory(raw: String?): List<MemoryItem> = runCatching {
        val arr = JSONArray(raw ?: return emptyList())
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            MemoryItem(id = o.str("id").ifBlank { newId() }, text = o.str("text"), createdAt = o.optLong("createdAt", 0L))
        }.filter { it.text.isNotBlank() }
    }.getOrDefault(emptyList())

    // ---- Permissões das ferramentas ----
    fun encodePolicies(map: Map<String, ToolPolicy>): String =
        JSONObject().apply { map.forEach { (k, v) -> put(k, v.name) } }.toString()

    fun decodePolicies(raw: String?): Map<String, ToolPolicy> {
        val base = ToolNames.DEFAULT_POLICIES.toMutableMap()
        runCatching {
            val o = JSONObject(raw ?: return base)
            o.keys().forEach { k ->
                runCatching { ToolPolicy.valueOf(o.getString(k)) }.getOrNull()?.let { base[k] = it }
            }
        }
        return base
    }
}
