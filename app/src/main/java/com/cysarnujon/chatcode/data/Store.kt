package com.cysarnujon.chatcode.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.cysarnujon.chatcode.core.Agent
import com.cysarnujon.chatcode.core.Codec
import com.cysarnujon.chatcode.core.Conversation
import com.cysarnujon.chatcode.core.DEFAULT_AGENTS
import com.cysarnujon.chatcode.core.DEFAULT_PROVIDERS
import com.cysarnujon.chatcode.core.MemoryItem
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import java.io.File

/**
 * Tudo que o app guarda no aparelho. As chaves de API ficam criptografadas
 * e nunca saem daqui (só vão para o provedor escolhido).
 */
class Store(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("chatcode", Context.MODE_PRIVATE)

    private val secure: SharedPreferences by lazy {
        try {
            val key = MasterKey.Builder(appContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                appContext, "chatcode_chaves", key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            // Aparelhos com o cofre de chaves quebrado: guarda no modo privado do app.
            appContext.getSharedPreferences("chatcode_chaves_simples", Context.MODE_PRIVATE)
        }
    }

    private val conversationsFile = File(appContext.filesDir, "conversas.json")

    // ---- Chaves ----
    fun getKey(providerId: String): String? =
        secure.getString("chave_$providerId", null)?.takeIf { it.isNotBlank() }

    fun setKey(providerId: String, key: String?) {
        if (key.isNullOrBlank()) secure.edit().remove("chave_$providerId").apply()
        else secure.edit().putString("chave_$providerId", key.trim()).apply()
    }

    // ---- Provedores ----
    fun loadProviders(): List<Provider> {
        val saved = Codec.decodeProviders(prefs.getString("provedores", null))
        if (saved.isEmpty()) return DEFAULT_PROVIDERS
        // Garante que os provedores sem chave continuem existindo.
        val missing = DEFAULT_PROVIDERS.filter { d -> saved.none { it.id == d.id } && !isRemovedDefault(d.id) }
        return saved + missing
    }

    fun saveProviders(list: List<Provider>) {
        prefs.edit().putString("provedores", Codec.encodeProviders(list)).apply()
    }

    private fun isRemovedDefault(id: String) = prefs.getStringSet("padroes_removidos", emptySet())!!.contains(id)

    // ---- Agentes ----
    fun loadAgents(): List<Agent> {
        val saved = Codec.decodeAgents(prefs.getString("agentes", null))
        if (saved.isEmpty()) return DEFAULT_AGENTS
        val missing = DEFAULT_AGENTS.filter { d -> saved.none { it.id == d.id } }
        var list = saved + missing
        // Versão 2 das ferramentas (1.0.2): o GitHub chega ao Principal e ao Código.
        if (prefs.getInt("versao_ferramentas", 1) < 2) {
            list = list.map { a ->
                if (a.builtIn && (a.id == "principal" || a.id == "codigo"))
                    a.copy(tools = a.tools + setOf(ToolNames.GITHUB_LER, ToolNames.GITHUB_MUDAR))
                else a
            }
            prefs.edit().putInt("versao_ferramentas", 2).putString("agentes", Codec.encodeAgents(list)).apply()
        }
        // Versão 3 (1.0.10): as notas das pastas chegam ao Principal.
        if (prefs.getInt("versao_ferramentas", 1) < 3) {
            list = list.map { a ->
                if (a.builtIn && a.id == "principal") a.copy(tools = a.tools + setOf(ToolNames.PASTAS_LER, ToolNames.PASTAS_MUDAR)) else a
            }
            prefs.edit().putInt("versao_ferramentas", 3).putString("agentes", Codec.encodeAgents(list)).apply()
        }
        // Versão 4 (1.0.11): cotações e arquivos anexados.
        if (prefs.getInt("versao_ferramentas", 1) < 4) {
            list = list.map { a ->
                when {
                    !a.builtIn -> a
                    a.id == "principal" || a.id == "analise" -> a.copy(tools = a.tools + setOf(ToolNames.COTACOES, ToolNames.ANEXOS))
                    else -> a.copy(tools = a.tools + ToolNames.ANEXOS)
                }
            }
            prefs.edit().putInt("versao_ferramentas", 4).putString("agentes", Codec.encodeAgents(list)).apply()
        }
        // Versão 5 (1.0.12): clima e YouTube.
        if (prefs.getInt("versao_ferramentas", 1) < 5) {
            list = list.map { a ->
                when {
                    !a.builtIn -> a
                    a.id == "principal" -> a.copy(tools = a.tools + setOf(ToolNames.CLIMA, ToolNames.YOUTUBE))
                    a.id == "pesquisa" || a.id == "estudos" -> a.copy(tools = a.tools + ToolNames.YOUTUBE)
                    else -> a
                }
            }
            prefs.edit().putInt("versao_ferramentas", 5).putString("agentes", Codec.encodeAgents(list)).apply()
        }
        // Versão 6 (1.0.13): lembretes, alarmes e agenda chegam ao Principal.
        if (prefs.getInt("versao_ferramentas", 1) < 6) {
            list = list.map { a -> if (a.builtIn && a.id == "principal") a.copy(tools = a.tools + setOf(ToolNames.CELULAR_LER, ToolNames.CELULAR_MUDAR)) else a }
            prefs.edit().putInt("versao_ferramentas", 6).putString("agentes", Codec.encodeAgents(list)).apply()
        }
        // Versão 7 (1.0.15): as tarefas do Assessor chegam ao Principal.
        if (prefs.getInt("versao_ferramentas", 1) < 7) {
            list = list.map { a -> if (a.builtIn && a.id == "principal") a.copy(tools = a.tools + setOf(ToolNames.ASSESSOR_LER, ToolNames.ASSESSOR_MUDAR)) else a }
            prefs.edit().putInt("versao_ferramentas", 7).putString("agentes", Codec.encodeAgents(list)).apply()
        }
        // Versão 8 (1.0.18): contatos do celular para o Principal e o Assessor.
        if (prefs.getInt("versao_ferramentas", 1) < 8) {
            list = list.map { a -> if (a.builtIn && (a.id == "principal" || a.id == "assessor")) a.copy(tools = a.tools + ToolNames.CONTATOS) else a }
            prefs.edit().putInt("versao_ferramentas", 8).putString("agentes", Codec.encodeAgents(list)).apply()
        }
        return list
    }

    fun saveAgents(list: List<Agent>) {
        prefs.edit().putString("agentes", Codec.encodeAgents(list)).apply()
    }

    // ---- Escolhas ----
    var activeProviderId: String
        get() = prefs.getString("provedor_ativo", "kilo") ?: "kilo"
        set(v) = prefs.edit().putString("provedor_ativo", v).apply()

    var activeModel: String
        get() = prefs.getString("modelo_ativo", "kilo-auto/free") ?: ""
        set(v) = prefs.edit().putString("modelo_ativo", v).apply()

    var activeAgentId: String
        get() = prefs.getString("agente_ativo", "principal") ?: "principal"
        set(v) = prefs.edit().putString("agente_ativo", v).apply()

    var brainInstructions: String
        get() = prefs.getString("instrucoes", "") ?: ""
        set(v) = prefs.edit().putString("instrucoes", v).apply()

    var memoryEnabled: Boolean
        get() = prefs.getBoolean("memoria_ligada", true)
        set(v) = prefs.edit().putBoolean("memoria_ligada", v).apply()

    var speakReplies: Boolean
        get() = prefs.getBoolean("falar_respostas", false)
        set(v) = prefs.edit().putBoolean("falar_respostas", v).apply()

    // ---- GitHub ----
    var githubToken: String?
        get() = secure.getString("github_token", null)?.takeIf { it.isNotBlank() }
        set(v) {
            if (v.isNullOrBlank()) secure.edit().remove("github_token").apply()
            else secure.edit().putString("github_token", v.trim()).apply()
        }

    var githubDefaultRepo: String
        get() = prefs.getString("github_repo_padrao", "") ?: ""
        set(v) = prefs.edit().putString("github_repo_padrao", v.trim()).apply()

    // ---- Pastas do celular (por exemplo o cofre do Obsidian) ----
    var folders: List<com.cysarnujon.chatcode.data.Folder>
        get() = runCatching {
            val arr = org.json.JSONArray(prefs.getString("pastas", "[]"))
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Folder(o.getString("nome"), o.getString("uri")) } }
        }.getOrDefault(emptyList())
        set(v) = prefs.edit().putString("pastas", org.json.JSONArray(v.map { org.json.JSONObject().put("nome", it.name).put("uri", it.uri) }).toString()).apply()

    // ---- Voz ----
    var voiceEngine: String
        get() = prefs.getString("voz_motor", "google") ?: "google"
        set(v) = prefs.edit().putString("voz_motor", v).apply()

    var googleVoice: String
        get() = prefs.getString("voz_google", "Kore") ?: "Kore"
        set(v) = prefs.edit().putString("voz_google", v).apply()

    var deviceVoice: String
        get() = prefs.getString("voz_aparelho", "") ?: ""
        set(v) = prefs.edit().putString("voz_aparelho", v).apply()

    var speechRate: Float
        get() = prefs.getFloat("voz_velocidade", 1f)
        set(v) = prefs.edit().putFloat("voz_velocidade", v).apply()

    var voiceKey: String?
        get() = secure.getString("chave_voz_google", null)?.takeIf { it.isNotBlank() }
        set(v) {
            if (v.isNullOrBlank()) secure.edit().remove("chave_voz_google").apply()
            else secure.edit().putString("chave_voz_google", v.trim()).apply()
        }

    fun loadMemory(): List<MemoryItem> = Codec.decodeMemory(prefs.getString("memoria", null))
    fun saveMemory(list: List<MemoryItem>) = prefs.edit().putString("memoria", Codec.encodeMemory(list)).apply()

    fun loadPolicies(): Map<String, ToolPolicy> = Codec.decodePolicies(prefs.getString("permissoes", null))
    fun savePolicies(map: Map<String, ToolPolicy>) =
        prefs.edit().putString("permissoes", Codec.encodePolicies(map)).apply()

    // ---- Conversas ----
    fun loadConversations(): List<Conversation> = try {
        if (conversationsFile.exists()) Codec.decodeConversations(conversationsFile.readText()) else emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    @Synchronized
    fun saveConversations(list: List<Conversation>) {
        val tmp = File(conversationsFile.parentFile, "conversas.json.tmp")
        tmp.writeText(Codec.encodeConversations(list))
        if (!tmp.renameTo(conversationsFile)) {
            conversationsFile.writeText(tmp.readText())
            tmp.delete()
        }
    }
}
