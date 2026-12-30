package com.cysarnujon.chatcode

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cysarnujon.chatcode.core.Agent
import com.cysarnujon.chatcode.core.AgentProgress
import com.cysarnujon.chatcode.core.AgentRunner
import com.cysarnujon.chatcode.core.BuiltinTools
import com.cysarnujon.chatcode.core.ChatMessage
import com.cysarnujon.chatcode.core.Conversation
import com.cysarnujon.chatcode.core.Endpoint
import com.cysarnujon.chatcode.core.HistoryItem
import com.cysarnujon.chatcode.core.LlmClient
import com.cysarnujon.chatcode.core.MemoryItem
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.core.GithubClient
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.core.ToolRecord
import com.cysarnujon.chatcode.core.Toolkit
import com.cysarnujon.chatcode.core.autoTitle
import com.cysarnujon.chatcode.core.newId
import com.cysarnujon.chatcode.data.Store
import com.cysarnujon.chatcode.update.Updater
import java.io.ByteArrayOutputStream
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Pedido de permissão para uma ferramenta, mostrado na conversa. */
class PermissionRequest(val record: ToolRecord, val agentName: String) {
    val answer = CompletableDeferred<Boolean>()
}

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    val store = Store(app)
    private val client = LlmClient()
    private val network = com.cysarnujon.chatcode.data.NetworkWaiter(app)
    /** Se a conexão com o provedor cair: espera a internet voltar e tenta de novo do mesmo ponto (até uns 10 minutos). */
    private val runner = AgentRunner(client) { attempt, _, setStatus ->
        if (attempt > 8) return@AgentRunner false
        if (!network.isOnline()) {
            setStatus("Sem internet. Esperando a conexão voltar para continuar…")
            com.cysarnujon.chatcode.data.AgentService.update(app, "Sem internet. Esperando a conexão voltar…")
            if (!network.awaitOnline(10 * 60_000L)) return@AgentRunner false
        }
        setStatus("A conexão com o provedor caiu. Tentando de novo (tentativa $attempt)…")
        com.cysarnujon.chatcode.data.AgentService.update(app, "Reconectando ao provedor (tentativa $attempt)…")
        kotlinx.coroutines.delay(minOf(30_000L, 1500L shl (attempt - 1)))
        true
    }
    private val appRef get() = getApplication<ChatCodeApp>()
    private val builtin = BuiltinTools()
    private val github = GithubClient({ store.githubToken }, { store.githubDefaultRepo })
    /** O mesmo cofre entre as ferramentas: o índice e as notas ficam guardados e só o que mudou é lido de novo. */
    private var noteStore: com.cysarnujon.chatcode.data.DeviceNoteStore? = null
    private var noteStoreFolders: List<com.cysarnujon.chatcode.data.Folder> = emptyList()
    var notesProgress by mutableStateOf<String?>(null)

    @Synchronized
    private fun currentNoteStore(): com.cysarnujon.chatcode.data.DeviceNoteStore? {
        val f = store.folders
        if (f.isEmpty()) { noteStore?.close(); noteStore = null; return null }
        if (noteStore == null || f != noteStoreFolders) {
            noteStore?.close()
            noteStore = com.cysarnujon.chatcode.data.DeviceNoteStore(getApplication(), f).also { st ->
                st.onProgress = { msg -> viewModelScope.launch(Dispatchers.Main) { notesProgress = msg } }
            }
            noteStoreFolders = f
        }
        viewModelScope.launch(Dispatchers.Main) { notesProgress = "Lendo o cofre…" }
        return noteStore
    }

    private val notes = com.cysarnujon.chatcode.core.NotesTools({ currentNoteStore() })
    /** Tarefas do Assessor: ficam só neste celular, num arquivo do app. */
    private val advisorStore = com.cysarnujon.chatcode.data.FileAdvisorStore(java.io.File(app.filesDir, "assessor.json"))
    val advisor = com.cysarnujon.chatcode.core.AdvisorTools(advisorStore, { phone })
    val advisorLife = com.cysarnujon.chatcode.core.AdvisorLife(advisorStore, { phone })
    val advisorPeople = com.cysarnujon.chatcode.core.AdvisorPeople(advisorStore, { contacts }, { phone })
    private val contacts by lazy { com.cysarnujon.chatcode.data.AndroidContacts(getApplication()) }
    /** Nome da tarefa, meta, hábito, conta ou gasto pelo id, para o pedido de permissão. */
    fun advisorItemName(id: String): String? = advisor.titleOf(id) ?: advisorLife.nameOf(id) ?: advisorPeople.nameOf(id)
    private val toolkit = Toolkit(
        builtin, github, notes, com.cysarnujon.chatcode.core.Quotes(),
        com.cysarnujon.chatcode.core.Weather(), com.cysarnujon.chatcode.core.YoutubeTranscript(),
        com.cysarnujon.chatcode.core.PhoneTools({ phone }),
        advisor,
        advisorLife,
        advisorPeople,
        attachments = {
            currentConversation()?.messages.orEmpty().mapNotNull { m -> m.fileName?.let { n -> m.fileText?.let { n to it } } }
        }
    ) { fact -> rememberFact(fact) }

    var providers by mutableStateOf(store.loadProviders()); private set
    var agents by mutableStateOf(store.loadAgents()); private set
    var conversations by mutableStateOf(store.loadConversations().sortedByDescending { it.updatedAt }); private set
    var currentId by mutableStateOf<String?>(null); private set
    var activeProviderId by mutableStateOf(store.activeProviderId); private set
    var activeModel by mutableStateOf(store.activeModel); private set
    var activeAgentId by mutableStateOf(store.activeAgentId); private set
    var policies by mutableStateOf(store.loadPolicies()); private set
    var memory by mutableStateOf(store.loadMemory()); private set
    var brainInstructions by mutableStateOf(store.brainInstructions); private set
    var memoryEnabled by mutableStateOf(store.memoryEnabled); private set
    var speakReplies by mutableStateOf(store.speakReplies); private set

    var sending by mutableStateOf(false); private set
    var live by mutableStateOf<AgentProgress?>(null); private set
    var liveAgentId by mutableStateOf(""); private set
    var pendingImage by mutableStateOf<String?>(null); private set
    var pendingPermission by mutableStateOf<PermissionRequest?>(null); private set
    var temporaryMode by mutableStateOf(false); private set
    var notice by mutableStateOf<String?>(null)
    var keyVersion by mutableStateOf(0); private set

    var updateInfo by mutableStateOf<Updater.Release?>(null); private set

    // Voz
    var voiceEngine by mutableStateOf(store.voiceEngine); private set
    var googleVoice by mutableStateOf(store.googleVoice); private set
    var deviceVoice by mutableStateOf(store.deviceVoice); private set
    var speechRate by mutableStateOf(store.speechRate); private set
    var voiceKeyVersion by mutableStateOf(0); private set

    // GitHub
    var githubLogin by mutableStateOf<String?>(null); private set
    var githubRepo by mutableStateOf(GithubClient.normalizeRepo(store.githubDefaultRepo) ?: ""); private set
    var githubHasToken by mutableStateOf(store.githubToken != null); private set

    /** Chamado quando uma resposta termina (usado pela chamada de voz). */
    var onReplyFinished: ((String) -> Unit)? = null

    private var job: Job? = null
    private val temporaryIds = mutableSetOf<String>()

    init {
        // Se o modelo salvo sumiu, escolhe o primeiro disponível.
        if (activeProvider() == null || activeModel.isBlank()) pickFirstModel()
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { Updater.check(getApplication()) }.getOrNull() }
            if (r is Updater.CheckResult.Available) updateInfo = r.release
        }
    }

    // ---- Leitura ----
    fun activeProvider(): Provider? = providers.firstOrNull { it.id == activeProviderId }
    fun activeAgent(): Agent = agents.firstOrNull { it.id == activeAgentId } ?: agents.first()
    fun currentConversation(): Conversation? = conversations.firstOrNull { it.id == currentId }
    fun messages(): List<ChatMessage> = currentConversation()?.messages ?: emptyList()
    fun keyFor(providerId: String): String? = store.getKey(providerId)
    fun isTemporary(id: String?) = id != null && id in temporaryIds

    private fun pickFirstModel() {
        val p = providers.firstOrNull { it.models.isNotEmpty() } ?: return
        selectModel(p.id, p.models.first())
    }

    // ---- Modelo e agente ----
    fun selectModel(providerId: String, model: String) {
        activeProviderId = providerId; activeModel = model
        store.activeProviderId = providerId; store.activeModel = model
    }

    fun selectAgent(id: String) {
        activeAgentId = id; store.activeAgentId = id
    }

    // ---- Conversas ----
    fun newChat() {
        if (sending) stop()
        currentId = null
        pendingImage = null; pendingFileName = null; pendingFileText = null
    }

    fun openConversation(id: String) {
        if (sending) stop()
        currentId = id
        temporaryMode = id in temporaryIds
    }

    fun deleteConversation(id: String) {
        if (id == currentId) newChat()
        temporaryIds.remove(id)
        conversations = conversations.filterNot { it.id == id }
        persist()
    }

    fun renameConversation(id: String, title: String) {
        update(id) { it.copy(title = title.trim().ifBlank { it.title }) }
    }

    fun togglePin(id: String) = update(id) { it.copy(pinned = !it.pinned) }

    fun toggleTemporary() {
        temporaryMode = !temporaryMode
        // Começa uma conversa nova para não misturar com a atual.
        currentId = null
        notice = if (temporaryMode) "Conversa temporária: não fica salva." else "Conversas voltam a ser salvas."
    }

    private fun update(id: String, change: (Conversation) -> Conversation) {
        conversations = conversations.map { if (it.id == id) change(it) else it }
        persist()
    }

    override fun onCleared() {
        com.cysarnujon.chatcode.data.AgentService.stop(getApplication())
        super.onCleared()
    }

    private fun persist() {
        val toSave = conversations.filterNot { it.id in temporaryIds }
        viewModelScope.launch(Dispatchers.IO) { runCatching { store.saveConversations(toSave) } }
    }

    // ---- Enviar ----
    fun attachImage(uri: Uri) {
        viewModelScope.launch {
            val data = withContext(Dispatchers.IO) { runCatching { imageToDataUrl(uri) }.getOrNull() }
            if (data == null) notice = "Não consegui abrir a imagem." else pendingImage = data
        }
    }

    fun removeImage() { pendingImage = null }

    var pendingFileName by mutableStateOf<String?>(null); private set
    private var pendingFileText: String? = null

    /** Lê o arquivo escolhido e tira o texto dele (PDF, Word, Excel, PowerPoint, texto). */
    fun attachFile(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = app.contentResolver
                    var name = "arquivo"; var size = -1L
                    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                        if (c.moveToFirst()) { name = c.getString(0) ?: name; if (!c.isNull(1)) size = c.getLong(1) }
                    }
                    if (size > 30L * 1024 * 1024) error("O arquivo tem mais de 30 MB. Mande um arquivo menor.")
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Não consegui abrir o arquivo.")
                    val mime = resolver.getType(uri)
                    val text = if (name.endsWith(".pdf", true) || mime == "application/pdf") com.cysarnujon.chatcode.data.PdfText.extract(app, bytes)
                        else com.cysarnujon.chatcode.core.FileText.extract(name, mime, bytes)
                    name to text
                }
            }
            result.onSuccess { (name, text) ->
                pendingFileName = name; pendingFileText = text
                notice = "Arquivo pronto: $name (${text.length} caracteres)."
            }.onFailure { notice = it.message ?: "Não consegui ler o arquivo." }
        }
    }

    fun removeFile() { pendingFileName = null; pendingFileText = null }

    private fun imageToDataUrl(uri: Uri): String {
        val resolver = getApplication<Application>().contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
        val bmp = resolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("imagem inválida")
        val maxSide = 1280
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bmp.width, bmp.height))
        val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun send(text: String): Boolean {
        if (sending) return false
        val clean = text.trim()
        val image = pendingImage
        val fileName = pendingFileName
        val fileText = pendingFileText
        if (clean.isEmpty() && image == null && fileName == null) return false
        if (activeProvider() == null || activeModel.isBlank()) {
            notice = "Escolha um modelo no seletor de baixo."
            return false
        }
        val existing = currentConversation()
        val conv = existing ?: Conversation().also { if (temporaryMode) temporaryIds += it.id }
        val userMsg = ChatMessage(role = "user", text = clean, imageDataUrl = image, fileName = fileName, fileText = fileText)
        val updated = conv.copy(
            title = conv.title.ifBlank { autoTitle(clean.ifBlank { fileName ?: "Imagem" }) },
            messages = conv.messages + userMsg,
            updatedAt = System.currentTimeMillis()
        )
        conversations = listOf(updated) + conversations.filterNot { it.id == updated.id }
        currentId = updated.id
        pendingImage = null
        pendingFileName = null; pendingFileText = null
        persist()
        runAssistant(updated.id)
        return true
    }

    /** Gera de novo a última resposta. */
    fun regenerate() {
        if (sending) return
        val conv = currentConversation() ?: return
        val lastUser = conv.messages.indexOfLast { it.role == "user" }
        if (lastUser < 0) return
        update(conv.id) { it.copy(messages = it.messages.take(lastUser + 1)) }
        runAssistant(conv.id)
    }

    fun stop() {
        job?.cancel()
    }

    private fun nowText(): String =
        ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM 'de' yyyy, HH:mm", Locale("pt", "BR")))

    private fun resolveModel(agent: Agent): Pair<Provider, String>? {
        if (agent.providerId.isNotBlank() && agent.model.isNotBlank()) {
            providers.firstOrNull { it.id == agent.providerId }?.let { return it to agent.model }
        }
        val p = activeProvider() ?: return null
        return p to activeModel
    }

    private fun runAssistant(convId: String) {
        val agent = activeAgent()
        val (provider, model) = resolveModel(agent) ?: run {
            notice = "Escolha um modelo no seletor de baixo."; return
        }
        com.cysarnujon.chatcode.data.AgentService.start(appRef, "${agent.name} pensando…")
        appRef.keepConversation = true
        job = viewModelScope.launch {
            sending = true
            liveAgentId = agent.id
            live = AgentProgress()
            var lastNote = ""
            val endpoint = Endpoint(provider.baseUrl, store.getKey(provider.id))
            val conv = conversations.first { it.id == convId }
            val visible = conv.messages.filterNot { it.error }.takeLast(40)
            val lastImageIdx = visible.indexOfLast { it.imageDataUrl != null }
            val lastFileIdx = visible.indexOfLast { it.fileName != null }
            val history = visible.mapIndexed { i, m ->
                // Só a imagem e o arquivo mais recentes vão inteiros, para não pesar a conversa.
                HistoryItem(m.role, com.cysarnujon.chatcode.core.messageWithAttachment(m.text, m.fileName, m.fileText, i == lastFileIdx),
                    if (i == lastImageIdx) m.imageDataUrl else null)
            }
            val helpers = if (agent.id == "principal") agents.filter { it.id != agent.id } else emptyList()
            val specs = toolkit.specs(
                agent.tools, policies, helpers,
                delegate = if (helpers.isNotEmpty()) { helper, task -> runHelper(helper, task, provider, model) } else null
            )
            val system = Toolkit.buildSystemPrompt(
                agent, brainInstructions, if (memoryEnabled) memory else emptyList(), nowText(),
                specs.map { it.name }.toSet(), helpers
            ) + guides(specs.map { it.name }.toSet())
            var finalText = ""
            try {
                val (used, result) = runner.runWithFallback(
                    fallbackCandidates(provider, model), system, history, specs, agent.temperature,
                    needsPermission = { ToolNames.effectivePolicy(it, policies) == ToolPolicy.PERGUNTAR },
                    askPermission = { rec -> askUser(rec, agent.name) },
                    onUpdate = { p ->
                        live = p
                        val note = workNote(agent.name, p)
                        if (note != lastNote) { lastNote = note; com.cysarnujon.chatcode.data.AgentService.update(appRef, note) }
                    },
                    onSwitch = { from, to, err ->
                        // Continua do mesmo ponto com o outro modelo, sem repetir as ferramentas já usadas.
                        notice = "${from.model} falhou (${LlmClient.friendlyError(err)}). Continuando com ${to.model}."
                    },
                    isChange = { ToolNames.groupOf(it) in ToolNames.ALWAYS_ASK }
                )
                finalText = result.text
                appendAssistant(
                    convId, ChatMessage(
                        role = "assistant", text = result.text.ifBlank { "(O modelo não mandou texto.)" },
                        reasoning = result.reasoning, tools = result.tools, model = used.model,
                        providerName = used.label, agentId = agent.id
                    )
                )
            } catch (e: CancellationException) {
                val partial = live
                if (partial != null && (partial.text.isNotBlank() || partial.tools.isNotEmpty())) {
                    appendAssistant(
                        convId, ChatMessage(
                            role = "assistant", text = partial.text.ifBlank { "(Parado antes da resposta.)" } + "\n\n_(resposta interrompida)_",
                            reasoning = partial.reasoning, tools = partial.tools.filter { it.status != "aguardando" },
                            model = model, providerName = provider.name, agentId = agent.id
                        )
                    )
                }
                throw e
            } catch (e: Exception) {
                appendAssistant(
                    convId, ChatMessage(
                        role = "assistant", text = LlmClient.friendlyError(e), error = true,
                        model = model, providerName = provider.name, agentId = agent.id,
                        tools = live?.tools?.filter { it.status != "aguardando" } ?: emptyList()
                    )
                )
            } finally {
                pendingPermission?.answer?.complete(false)
                pendingPermission = null
                sending = false
                live = null
                com.cysarnujon.chatcode.data.AgentService.stop(appRef)
                appRef.keepConversation = !appRef.isVisible
            }
            if (!appRef.isVisible) {
                val last = conversations.firstOrNull { it.id == convId }?.messages?.lastOrNull()
                if (last != null && last.role == "assistant")
                    com.cysarnujon.chatcode.data.AgentService.alert(
                        appRef, if (last.error) "${agent.name}: a resposta parou" else "${agent.name} respondeu",
                        last.text.replace(Regex("[*_`#>]"), "").take(300)
                    )
            }
            if (finalText.isNotBlank()) onReplyFinished?.invoke(finalText)
        }
    }

    /** Modelo escolhido primeiro; se ele falhar, outros modelos do mesmo provedor e dos provedores prontos. */
    private fun fallbackCandidates(provider: Provider, model: String): List<AgentRunner.Candidate> {
        fun cand(p: Provider, m: String) = AgentRunner.Candidate(Endpoint(p.baseUrl, store.getKey(p.id)), m, p.name)
        val list = mutableListOf(cand(provider, model))
        provider.models.filter { it != model }.take(2).forEach { list += cand(provider, it) }
        providers.filter { it.id != provider.id && (it.builtIn || !store.getKey(it.id).isNullOrBlank()) }
            .forEach { p -> p.models.take(2).forEach { list += cand(p, it) } }
        return list.distinctBy { it.endpoint.baseUrl + "|" + it.model }.take(7)
    }

    private suspend fun runHelper(helper: Agent, task: String, provider: Provider, model: String): String {
        val (p, m) = if (helper.providerId.isNotBlank() && helper.model.isNotBlank())
            (providers.firstOrNull { it.id == helper.providerId } ?: provider) to helper.model
        else provider to model
        val specs = toolkit.specs(helper.tools, policies, emptyList(), null)
        val system = Toolkit.buildSystemPrompt(
            helper, brainInstructions, if (memoryEnabled) memory else emptyList(), nowText(),
            specs.map { it.name }.toSet(), emptyList()
        ) + guides(specs.map { it.name }.toSet())
        val r = runner.run(
            Endpoint(p.baseUrl, store.getKey(p.id)), m, system, listOf(HistoryItem("user", task)), specs,
            helper.temperature,
            needsPermission = { ToolNames.effectivePolicy(it, policies) == ToolPolicy.PERGUNTAR },
            askPermission = { rec -> askUser(rec, helper.name) },
            onUpdate = {}, maxRounds = 6
        )
        return r.text
    }

    private fun appendAssistant(convId: String, msg: ChatMessage) {
        conversations = conversations.map {
            if (it.id == convId) it.copy(messages = it.messages + msg, updatedAt = System.currentTimeMillis()) else it
        }
        persist()
    }

    /** Texto da notificação enquanto o agente trabalha. */
    private fun workNote(agentName: String, p: AgentProgress): String = when {
        p.status.isNotBlank() -> p.status
        p.tools.any { it.status == "aguardando" } -> "Esperando o seu Permitir"
        p.tools.lastOrNull { it.status == "rodando" } != null -> "Usando: " + Toolkit.label(p.tools.last { it.status == "rodando" }.name)
        p.text.isNotBlank() -> "$agentName escrevendo a resposta…"
        else -> "$agentName pensando…"
    }

    private suspend fun askUser(record: ToolRecord, agentName: String): Boolean {
        val req = PermissionRequest(record, agentName)
        withContext(Dispatchers.Main) { pendingPermission = req }
        if (!appRef.isVisible) com.cysarnujon.chatcode.data.AgentService.alert(appRef, "$agentName precisa do seu Permitir", Toolkit.label(record.name))
        val ok = req.answer.await()
        withContext(Dispatchers.Main) { if (pendingPermission === req) pendingPermission = null }
        return ok
    }

    fun answerPermission(allow: Boolean, always: Boolean = false) {
        val req = pendingPermission ?: return
        val group = ToolNames.groupOf(req.record.name)
        if (allow && always && group !in ToolNames.ALWAYS_ASK) setPolicy(group, ToolPolicy.LIBERADA)
        req.answer.complete(allow)
        pendingPermission = null
    }

    // ---- Memória e Cérebro ----
    private fun rememberFact(fact: String): String {
        val clean = fact.trim()
        if (clean.isEmpty()) return JSONObject().put("erro", "Fato vazio").toString()
        if (memory.any { it.text.equals(clean, ignoreCase = true) }) {
            return JSONObject().put("ok", true).put("aviso", "Já estava na memória").toString()
        }
        val list = memory + MemoryItem(text = clean)
        memory = list
        store.saveMemory(list)
        return JSONObject().put("ok", true).put("guardado", clean).toString()
    }

    fun addMemory(text: String) { if (text.isNotBlank()) rememberFact(text) }

    fun deleteMemory(id: String) {
        memory = memory.filterNot { it.id == id }; store.saveMemory(memory)
    }

    fun clearMemory() { memory = emptyList(); store.saveMemory(memory) }

    fun setBrain(text: String) { brainInstructions = text; store.brainInstructions = text }
    fun setMemoryOn(on: Boolean) { memoryEnabled = on; store.memoryEnabled = on }
    fun setSpeak(on: Boolean) { speakReplies = on; store.speakReplies = on }

    fun setPolicy(tool: String, policy: ToolPolicy) {
        policies = policies + (tool to policy); store.savePolicies(policies)
    }

    // ---- Provedores ----
    fun saveProvider(provider: Provider, key: String?) {
        val exists = providers.any { it.id == provider.id }
        providers = if (exists) providers.map { if (it.id == provider.id) provider else it } else providers + provider
        store.saveProviders(providers)
        store.setKey(provider.id, key)
        keyVersion++
        if (activeProviderId == provider.id && activeModel !in provider.models) {
            provider.models.firstOrNull()?.let { selectModel(provider.id, it) }
        }
        if (activeProvider() == null) pickFirstModel()
    }

    fun deleteProvider(id: String) {
        val p = providers.firstOrNull { it.id == id } ?: return
        if (p.builtIn) return
        providers = providers.filterNot { it.id == id }
        store.saveProviders(providers)
        store.setKey(id, null)
        agents.filter { it.providerId == id }.forEach { saveAgent(it.copy(providerId = "", model = "")) }
        if (activeProviderId == id) pickFirstModel()
    }

    suspend fun fetchModels(baseUrl: String, key: String?): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching { client.listModels(Endpoint(baseUrl, key)) }
    }

    suspend fun testProvider(baseUrl: String, key: String?, model: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val msgs = org.json.JSONArray().put(JSONObject().put("role", "user").put("content", "Responda só: ok"))
            client.complete(Endpoint(baseUrl, key), model, msgs, null, null, {}, {}).text.ifBlank { "(resposta vazia)" }
        }
    }

    fun newProviderId(): String = "prov_" + newId().take(8)

    // ---- Agentes ----
    fun saveAgent(agent: Agent) {
        val exists = agents.any { it.id == agent.id }
        agents = if (exists) agents.map { if (it.id == agent.id) agent else it } else agents + agent
        store.saveAgents(agents)
    }

    fun deleteAgent(id: String) {
        val a = agents.firstOrNull { it.id == id } ?: return
        if (a.builtIn) return
        agents = agents.filterNot { it.id == id }
        store.saveAgents(agents)
        if (activeAgentId == id) selectAgent("principal")
    }

    fun newAgentId(): String = "agente_" + newId().take(8)

    fun dismissUpdate() { updateInfo = null }

    // ---- Voz ----
    /** Chave para as vozes do Google: a colada em Voz ou a de um provedor do Gemini. */
    fun googleVoiceKey(): String? = store.voiceKey ?: providers
        .firstOrNull { it.baseUrl.contains("generativelanguage.googleapis.com") && !store.getKey(it.id).isNullOrBlank() }
        ?.let { store.getKey(it.id) }

    fun googleKeySource(): String = when {
        store.voiceKey != null -> "chave colada aqui"
        googleVoiceKey() != null -> "chave do provedor Google Gemini"
        else -> ""
    }

    fun voiceSettings() = com.cysarnujon.chatcode.voice.VoiceSettings(
        engine = voiceEngine, googleVoice = googleVoice, googleKey = googleVoiceKey(),
        deviceVoice = deviceVoice, rate = speechRate
    )

    fun chooseVoiceEngine(v: String) { voiceEngine = v; store.voiceEngine = v }
    fun chooseGoogleVoice(v: String) { googleVoice = v; store.googleVoice = v }
    fun chooseDeviceVoice(v: String) { deviceVoice = v; store.deviceVoice = v }
    fun setRate(v: Float) { speechRate = v; store.speechRate = v }
    fun setVoiceKey(v: String?) { store.voiceKey = v; voiceKeyVersion++ }

    // ---- Celular: lembretes, alarmes e agenda ----
    val phone by lazy { com.cysarnujon.chatcode.data.AndroidPhone(getApplication()) }
    var reminders by mutableStateOf(emptyList<com.cysarnujon.chatcode.core.Reminder>()); private set
    fun refreshReminders() { reminders = phone.reminders().sortedBy { it.at } }
    fun deleteReminder(id: String) { phone.deleteReminder(id); refreshReminders() }

    // ---- Pastas ----
    var folders by mutableStateOf(store.folders); private set

    /** Guarda a pasta escolhida no seletor do Android, com acesso para ler e gravar mesmo depois de reiniciar. */
    fun addFolder(uri: android.net.Uri): String {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { getApplication<Application>().contentResolver.takePersistableUriPermission(uri, flags) }
            .onFailure { return "O Android não deu acesso a essa pasta: ${it.message}" }
        if (folders.any { it.uri == uri.toString() }) return "Essa pasta já está na lista."
        val treeId = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrDefault("")
        val base = treeId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Pasta" }
        var name = base; var n = 2
        while (folders.any { it.name == name }) name = "$base ${n++}"
        folders = folders + com.cysarnujon.chatcode.data.Folder(name, uri.toString())
        store.folders = folders
        return "Pasta \"$name\" adicionada. Os agentes já podem usar as notas dela."
    }

    fun removeFolder(folder: com.cysarnujon.chatcode.data.Folder) {
        runCatching {
            getApplication<Application>().contentResolver.releasePersistableUriPermission(android.net.Uri.parse(folder.uri),
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        folders = folders - folder
        store.folders = folders
    }

    /** Quantos arquivos a pasta tem (para mostrar na aba Pastas). */
    suspend fun countFiles(folder: com.cysarnujon.chatcode.data.Folder): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val st = com.cysarnujon.chatcode.data.DeviceNoteStore(getApplication(), listOf(folder), cacheDir = null)
            try { st.list().size } finally { st.close() }
        }
    }

    // ---- GitHub ----
    fun setGithubToken(token: String?) {
        store.githubToken = token
        githubHasToken = !token.isNullOrBlank()
        githubLogin = null
    }

    /** Aceita dono/nome ou a URL inteira; devolve false se não reconhecer. */
    fun saveGithubRepo(repo: String): Boolean {
        if (repo.isBlank()) { githubRepo = ""; store.githubDefaultRepo = ""; return true }
        val clean = GithubClient.normalizeRepo(repo) ?: return false
        githubRepo = clean; store.githubDefaultRepo = clean
        return true
    }

    /** Orientações extras do sistema, conforme as ferramentas que o agente tem. */
    private fun guides(names: Set<String>): String = githubNote(names) + com.cysarnujon.chatcode.core.githubWorkflow(names) +
        com.cysarnujon.chatcode.core.notesWorkflow(names) +
        com.cysarnujon.chatcode.core.phoneWorkflow(names, java.time.LocalDateTime.now().withSecond(0).withNano(0).toString()) +
        com.cysarnujon.chatcode.core.advisorWorkflow(names, java.time.LocalDateTime.now().withSecond(0).withNano(0).toString())

    private fun githubNote(toolNames: Set<String>): String {
        if (toolNames.none { it.startsWith("github_") }) return ""
        return if (store.githubToken != null) {
            "\n\nGitHub: o token da pessoa já está salvo no app" +
                (githubLogin?.let { " (conta $it)" } ?: "") +
                " e as ferramentas github_ já usam ele sozinhas; não peça token. " +
                (if (githubRepo.isNotBlank()) "Repositório padrão: $githubRepo. " else "") +
                "Se uma ferramenta der erro, conte à pessoa a mensagem de erro exata."
        } else {
            "\n\nGitHub: ainda não há token salvo. Se precisar do GitHub, peça para a pessoa colar o token no menu lateral, aba GitHub."
        }
    }

    suspend fun testGithub(): Result<String> = withContext(Dispatchers.IO) { github.whoAmI() }
        .also { r -> r.onSuccess { githubLogin = it } }
}
