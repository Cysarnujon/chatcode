package com.cysarnujon.chatcode.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.HistoryToggleOff
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.cysarnujon.chatcode.ChatViewModel
import com.cysarnujon.chatcode.core.Agent
import com.cysarnujon.chatcode.core.AgentProgress
import com.cysarnujon.chatcode.core.AgentRunner
import com.cysarnujon.chatcode.core.ChatMessage
import com.cysarnujon.chatcode.core.ToolRecord
import com.cysarnujon.chatcode.core.Toolkit
import com.cysarnujon.chatcode.core.planSteps
import com.cysarnujon.chatcode.voice.SpeechInput
import com.cysarnujon.chatcode.voice.VoiceOut
import com.cysarnujon.chatcode.core.ToolNames
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

sealed interface Page {
    data object Providers : Page
    data class EditProvider(val id: String?) : Page
    data object Agents : Page
    data class EditAgent(val id: String?) : Page
    data object Brain : Page
    data object Tools : Page
    data object Update : Page
    data object Voice : Page
    data object Github : Page
    data object Folders : Page
    data object Phone : Page
}

@Composable
fun ChatApp(vm: ChatViewModel, sharedText: String? = null) {
    val context = LocalContext.current
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<Page?>(null) }
    var input by rememberSaveable { mutableStateOf(sharedText.orEmpty()) }

    val speech = remember { SpeechInput(context) }
    val main = remember { Handler(Looper.getMainLooper()) }
    val voice = remember { VoiceOut(context) { msg -> main.post { Toast.makeText(context, msg, Toast.LENGTH_LONG).show() } } }
    DisposableEffect(Unit) { onDispose { speech.stop(); voice.shutdown() } }

    var listening by remember { mutableStateOf(false) }
    var callActive by remember { mutableStateOf(false) }
    var callStatus by remember { mutableStateOf("") }
    var callHeard by remember { mutableStateOf("") }
    var pendingMicAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) pendingMicAction?.invoke()
        else Toast.makeText(context, "Sem permissão do microfone.", Toast.LENGTH_SHORT).show()
        pendingMicAction = null
    }
    fun withMic(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else { pendingMicAction = action; micPermission.launch(Manifest.permission.RECORD_AUDIO) }
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.attachImage(uri)
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.attachFile(uri)
    }

    LaunchedEffect(vm.notice) {
        vm.notice?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); vm.notice = null }
    }

    // ---- Chamada de voz: ouvir -> responder -> falar -> ouvir de novo ----
    fun listenForCall() {
        if (!callActive) return
        callStatus = "Ouvindo…"; callHeard = ""
        speech.start(
            onPartial = { callHeard = it },
            onResult = { text ->
                if (!callActive) return@start
                if (text.isBlank()) { main.postDelayed({ listenForCall() }, 300) }
                else {
                    callHeard = text; callStatus = "Pensando…"
                    if (!vm.send(text)) main.postDelayed({ listenForCall() }, 600)
                }
            },
            onError = { msg ->
                if (!callActive) return@start
                if (msg == "Não ouvi nada.") main.postDelayed({ listenForCall() }, 300)
                else callStatus = msg
            }
        )
    }
    fun endCall() {
        callActive = false; speech.stop(); voice.stop(); vm.stop()
    }
    DisposableEffect(vm) {
        vm.onReplyFinished = { reply ->
            if (callActive) {
                callStatus = "Falando…"
                voice.speak(reply, vm.voiceSettings()) { main.post { if (callActive) listenForCall() } }
            } else if (vm.speakReplies) voice.speak(reply, vm.voiceSettings())
        }
        onDispose { vm.onReplyFinished = null }
    }
    LaunchedEffect(vm.sending) {
        if (!vm.sending && callActive && callStatus == "Pensando…") {
            val last = vm.messages().lastOrNull()
            callStatus = "Falando…"
            voice.speak(last?.text ?: "Não consegui responder.", vm.voiceSettings()) { main.post { if (callActive) listenForCall() } }
        }
    }

    BackHandler(enabled = page != null || drawer.isOpen || callActive) {
        when {
            callActive -> endCall()
            page != null -> page = when (val p = page) {
                is Page.EditProvider -> Page.Providers
                is Page.EditAgent -> Page.Agents
                else -> null
            }
            else -> scope.launch { drawer.close() }
        }
    }

    CompositionLocalProvider(LocalSpeak provides { text: String -> voice.speak(text, vm.voiceSettings()) }, LocalNotesProgress provides vm.notesProgress) {
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = page == null && !callActive,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Color(0xFF0A0A0A),
                drawerContentColor = Palette.Text,
                modifier = Modifier.width(318.dp)
            ) {
                DrawerContent(
                    vm = vm,
                    onClose = { scope.launch { drawer.close() } },
                    onOpenPage = { page = it; scope.launch { drawer.close() } },
                    onNewChat = { vm.newChat(); input = ""; scope.launch { drawer.close() } },
                    onOpenConversation = { vm.openConversation(it); scope.launch { drawer.close() } }
                )
            }
        }
    ) {
        Box(Modifier.fillMaxSize().background(Palette.Background)) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                TopBar(
                    vm = vm,
                    onMenu = { scope.launch { drawer.open() } },
                    onCall = {
                        withMic {
                            if (!speech.available) {
                                Toast.makeText(context, "Este aparelho não tem reconhecimento de voz.", Toast.LENGTH_LONG).show()
                            } else {
                                callActive = true; listenForCall()
                            }
                        }
                    }
                )
                vm.updateInfo?.let { rel ->
                    UpdateBanner(rel.version, onOpen = { page = Page.Update }, onDismiss = { vm.dismissUpdate() })
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val msgs = vm.messages()
                    if (msgs.isEmpty() && !vm.sending) {
                        Welcome(vm.activeProvider()?.name ?: "nenhum", vm.isTemporary(vm.currentId) || vm.temporaryMode)
                    } else {
                        MessageList(vm, msgs)
                    }
                }
                vm.pendingPermission?.let { req ->
                    PermissionCard(
                        agentName = req.agentName, record = req.record, taskTitle = { vm.advisorItemName(it) },
                        onAllow = { vm.answerPermission(true) },
                        onAlways = { vm.answerPermission(true, always = true) },
                        onDeny = { vm.answerPermission(false) }
                    )
                }
                Composer(
                    vm = vm,
                    input = input,
                    onInput = { input = it },
                    listening = listening,
                    onSend = { if (vm.send(input)) input = "" },
                    onAttach = {
                        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onAttachFile = { pickFile.launch(arrayOf("*/*")) },
                    onMic = {
                        if (listening) { speech.stop(); listening = false }
                        else withMic {
                            val base = if (input.isBlank()) "" else input.trimEnd() + " "
                            listening = true
                            speech.start(
                                onPartial = { input = base + it },
                                onResult = { t -> input = base + t; listening = false },
                                onError = { m -> listening = false; Toast.makeText(context, m, Toast.LENGTH_SHORT).show() }
                            )
                        }
                    },
                    onOpenPage = { page = it }
                )
            }

            page?.let { current ->
                PageHost(current, vm, onNavigate = { page = it }, voice = voice)
            }

            if (callActive) {
                CallOverlay(
                    providerName = vm.activeProvider()?.name.orEmpty(),
                    agent = vm.activeAgent(),
                    status = callStatus,
                    heard = callHeard,
                    reply = vm.live?.text ?: vm.messages().lastOrNull { it.role == "assistant" }?.text.orEmpty(),
                    onEnd = { endCall() }
                )
            }
        }
    }
    }
}

@Composable
private fun TopBar(vm: ChatViewModel, onMenu: () -> Unit, onCall: () -> Unit) {
    val provider = vm.activeProvider()
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onMenu,
            modifier = Modifier.testTag("abrir_menu").semantics { contentDescription = "Abrir menu" }
        ) {
            TwoLinesIcon()
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                provider?.name ?: "Escolha um modelo",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("titulo_provedor")
            )
            if (vm.activeModel.isNotBlank()) {
                Text(
                    vm.activeModel, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
                    color = Palette.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(onClick = { vm.toggleTemporary() }) {
            Icon(
                Icons.Filled.HistoryToggleOff,
                contentDescription = if (vm.temporaryMode) "Desligar conversa temporária" else "Conversa temporária",
                tint = if (vm.temporaryMode) Palette.Accent else Palette.Text,
                modifier = Modifier.size(28.dp)
            )
        }
        IconButton(onClick = onCall) {
            Icon(Icons.Filled.Call, contentDescription = "Chamada de voz", tint = Palette.Text, modifier = Modifier.size(28.dp).testTag("botao_chamada"))
        }
    }
}

/** O ícone de duas linhas do menu, como no print. */
@Composable
private fun TwoLinesIcon() {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.width(24.dp).height(2.6.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Text))
        Box(Modifier.width(24.dp).height(2.6.dp).clip(RoundedCornerShape(2.dp)).background(Palette.Text))
    }
}

@Composable
private fun UpdateBanner(version: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
            .background(Palette.SurfaceHigh).clickable { onOpen() }.padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp), tint = Palette.Accent)
        Spacer(Modifier.width(8.dp))
        Text("Versão $version disponível. Toque para atualizar.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Fechar aviso", modifier = Modifier.size(18.dp)) }
    }
}

@Composable
private fun Welcome(providerName: String, temporary: Boolean) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(96.dp).clip(CircleShape).background(Palette.SurfaceHigh)
                .border(1.dp, Palette.Border, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(44.dp), tint = Color.White)
        }
        Spacer(Modifier.height(30.dp))
        Text(
            "Olá! Vamos conversar?",
            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 27.sp),
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("boas_vindas")
        )
        Spacer(Modifier.height(14.dp))
        Text(
            if (temporary) "Conversa temporária: nada fica salvo. Provedor ativo: $providerName."
            else "Provedor ativo: $providerName. Escreva abaixo, dite pelo microfone ou toque no telefone para uma chamada de voz.",
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 25.sp),
            color = Palette.TextMuted,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun MessageList(vm: ChatViewModel, msgs: List<ChatMessage>) {
    val state = rememberLazyListState()
    val live = vm.live
    val total = msgs.size + if (live != null) 1 else 0
    LaunchedEffect(msgs.size, vm.currentId) {
        if (total > 0) state.scrollToItem(total - 1, Int.MAX_VALUE / 2)
    }
    LaunchedEffect(live?.text?.length, live?.tools?.size) {
        if (live != null && total > 0) {
            // Só acompanha se a pessoa estava no fim da conversa.
            val info = state.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (lastVisible >= total - 2) state.scrollToItem(total - 1, Int.MAX_VALUE / 2)
        }
    }
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize().testTag("lista_mensagens"),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        itemsIndexed(msgs, key = { _, m -> m.id }) { i, m ->
            if (m.role == "user") UserBubble(m)
            else AssistantMessage(
                vm = vm, msg = m,
                agent = vm.agents.firstOrNull { it.id == m.agentId },
                isLast = i == msgs.lastIndex && live == null
            )
        }
        if (live != null) {
            item(key = "ao_vivo") {
                LiveMessage(live, vm.agents.firstOrNull { it.id == vm.liveAgentId }, vm.activeModel)
            }
        }
    }
}

@Composable
private fun UserBubble(m: ChatMessage) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier.widthIn(max = 310.dp).clip(RoundedCornerShape(22.dp)).background(Palette.SurfaceHigher)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.End
        ) {
            m.imageDataUrl?.let {
                DataImage(it, Modifier.size(180.dp).clip(RoundedCornerShape(14.dp)))
                if (m.text.isNotBlank()) Spacer(Modifier.height(8.dp))
            }
            m.fileName?.let { name ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("anexo:$name")) {
                    Icon(Icons.Filled.Description, contentDescription = null, tint = Palette.Text, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(name, style = MaterialTheme.typography.bodyMedium, color = Palette.Text)
                }
                if (m.text.isNotBlank()) Spacer(Modifier.height(8.dp))
            }
            if (m.text.isNotBlank()) {
                SelectionContainer {
                    Text(m.text, style = MaterialTheme.typography.bodyLarge, color = Palette.Text)
                }
            }
        }
    }
}

@Composable
private fun MessageHeader(agent: Agent?, model: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AgentAvatar(agent, 22.dp)
        Spacer(Modifier.width(8.dp))
        Text(agent?.name ?: "Assistente", style = MaterialTheme.typography.labelLarge, color = Palette.Text, modifier = Modifier.testTag("nome_agente"))
        if (model.isNotBlank()) {
            Text(
                "  ·  $model", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AssistantMessage(vm: ChatViewModel, msg: ChatMessage, agent: Agent?, isLast: Boolean) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val speak = LocalSpeak.current
    Column(Modifier.fillMaxWidth().testTag(if (msg.error) "resposta_erro" else "resposta_assistente")) {
        MessageHeader(agent, msg.model)
        Spacer(Modifier.height(8.dp))
        if (msg.reasoning.isNotBlank()) { ThoughtBox(msg.reasoning); Spacer(Modifier.height(8.dp)) }
        ToolList(msg.tools)
        msg.tools.filter { it.name == "rascunho_mensagem" && it.status == "ok" }.forEach { DraftCard(it) }
        if (msg.error) {
            Text(msg.text, style = MaterialTheme.typography.bodyLarge, color = Palette.Danger)
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { vm.regenerate() }) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp)); Text("Tentar de novo")
            }
        } else {
            SelectionContainer { MarkdownText(msg.text) }
            Row(Modifier.padding(top = 2.dp)) {
                SmallAction(Icons.Outlined.ContentCopy, "Copiar resposta") {
                    clipboard.setText(AnnotatedString(msg.text))
                    Toast.makeText(context, "Resposta copiada", Toast.LENGTH_SHORT).show()
                }
                SmallAction(Icons.Outlined.VolumeUp, "Ouvir resposta") { speak(msg.text) }
                if (isLast) SmallAction(Icons.Filled.Refresh, "Gerar de novo") { vm.regenerate() }
            }
        }
    }
}

/** Rascunho de mensagem feito pelo agente: a pessoa copia ou compartilha. O app nunca envia sozinho. */
@Composable
private fun DraftCard(r: ToolRecord) {
    val o = runCatching { org.json.JSONObject(r.arguments) }.getOrNull() ?: return
    val text = o.optString("texto").trim().ifBlank { return }
    val to = o.optString("para").trim()
    val channel = o.optString("canal").lowercase()
    val subject = o.optString("assunto").trim()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(14.dp)).background(Palette.Surface)
            .padding(12.dp).testTag("rascunho")
    ) {
        Text(
            "Rascunho" + (if (to.isNotBlank()) " para $to" else "") + when { channel.startsWith("e") -> " (e-mail)"; channel == "sms" -> " (SMS)"; channel.startsWith("w") -> " (WhatsApp)"; else -> "" },
            style = MaterialTheme.typography.labelLarge, color = Palette.TextMuted
        )
        if (subject.isNotBlank()) Text("Assunto: $subject", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(4.dp))
        SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("rascunho_texto")) }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                clipboard.setText(AnnotatedString(text))
                Toast.makeText(context, "Rascunho copiado", Toast.LENGTH_SHORT).show()
            }, modifier = Modifier.testTag("copiar_rascunho")) { Text("Copiar") }
            OutlinedButton(onClick = {
                val intent = if (channel.startsWith("e") && to.contains("@"))
                    android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:" + android.net.Uri.encode(to)))
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, subject).putExtra(android.content.Intent.EXTRA_TEXT, text)
                else android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
                    .apply { if (subject.isNotBlank()) putExtra(android.content.Intent.EXTRA_SUBJECT, subject) }
                runCatching { context.startActivity(android.content.Intent.createChooser(intent, "Enviar com")) }
            }, modifier = Modifier.testTag("compartilhar_rascunho")) { Text("Compartilhar") }
        }
        Text("Nada foi enviado: você manda se quiser.", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint)
    }
}

/** Lê um texto com a voz escolhida (fornecido pela tela principal). */
val LocalSpeak = staticCompositionLocalOf<(String) -> Unit> { {} }
/** Quanto do cofre já foi lido, para mostrar enquanto as ferramentas de notas trabalham. */
val LocalNotesProgress = androidx.compose.runtime.compositionLocalOf<String?> { null }

@Composable
private fun SmallAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(18.dp), tint = Palette.TextFaint)
    }
}

@Composable
private fun LiveMessage(live: AgentProgress, agent: Agent?, model: String) {
    Column(Modifier.fillMaxWidth().testTag("resposta_ao_vivo")) {
        MessageHeader(agent, model)
        Spacer(Modifier.height(8.dp))
        if (live.reasoning.isNotBlank()) { ThoughtBox(live.reasoning, liveNow = live.text.isBlank()); Spacer(Modifier.height(8.dp)) }
        ToolList(live.tools)
        if (live.status.isNotBlank()) {
            Text(live.status, color = Palette.TextMuted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("reconectando").padding(bottom = 6.dp))
        }
        if (live.text.isBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Palette.TextMuted)
                Spacer(Modifier.width(10.dp))
                Text(
                    when {
                        live.tools.any { it.status == "aguardando" } -> "Esperando sua permissão…"
                        live.tools.any { it.status == "rodando" } -> "Usando ferramenta…"
                        else -> "Pensando…"
                    },
                    color = Palette.TextMuted, style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            MarkdownText(live.text)
        }
    }
}

@Composable
private fun ThoughtBox(text: String, liveNow: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Surface)
            .clickable { open = !open }.padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Psychology, contentDescription = null, modifier = Modifier.size(16.dp), tint = Palette.TextMuted)
            Spacer(Modifier.width(6.dp))
            Text(if (liveNow) "Pensando…" else "Pensamento", style = MaterialTheme.typography.labelMedium, color = Palette.TextMuted, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Palette.TextMuted, modifier = Modifier.size(18.dp))
        }
        if (open) {
            Spacer(Modifier.height(6.dp))
            Text(text.trim(), style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
        }
    }
}

@Composable
private fun ToolList(records: List<ToolRecord>) {
    if (records.isEmpty()) return
    val steps = Toolkit.planSteps(records)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        if (steps.isNotEmpty()) PlanBox(steps)
        val progress = LocalNotesProgress.current
        records.filter { it.name != AgentRunner.PLAN_TOOL }.forEach { ToolRow(it, progress) }
    }
}

@Composable
private fun PlanBox(steps: List<Pair<String, Boolean>>) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Border, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("Plano", style = MaterialTheme.typography.labelLarge)
        steps.forEach { (text, done) ->
            Row(verticalAlignment = Alignment.Top) {
                Text(if (done) "✓" else "○", color = if (done) Palette.Success else Palette.TextMuted, modifier = Modifier.width(20.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium, color = if (done) Palette.TextMuted else Palette.Text)
            }
        }
    }
}

@Composable
internal fun ToolRow(r: ToolRecord, progress: String? = null) {
    var open by remember { mutableStateOf(false) }
    val (icon, color) = when (r.status) {
        "ok" -> "✓" to Palette.Success
        "erro" -> "!" to Palette.Danger
        "recusada" -> "✕" to Palette.TextMuted
        "aguardando" -> "?" to Palette.Accent
        else -> "…" to Palette.TextMuted
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Surface)
            .clickable { open = !open }.padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("ferramenta:${r.name}:${r.status}")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(icon, color = color, modifier = Modifier.width(18.dp), fontWeight = FontWeight.Bold)
            Text(Toolkit.label(r.name), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text(
                when (r.status) {
                    "ok" -> "feito"; "erro" -> "falhou"; "recusada" -> "recusada"
                    "aguardando" -> "esperando você"; else -> "rodando"
                },
                style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint
            )
        }
        if (r.status == "rodando" && r.name.startsWith("notas_")) {
            Text(progress ?: "Lendo o cofre…", style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted, modifier = Modifier.testTag("lendo_cofre"))
        }
        val errorText = if (r.status == "erro") runCatching { org.json.JSONObject(r.result).optString("erro") }.getOrDefault("") else ""
        if (errorText.isNotBlank()) {
            Text(errorText, style = MaterialTheme.typography.bodySmall, color = Palette.Danger, modifier = Modifier.testTag("erro_ferramenta"))
        }
        if (!open) {
            val summary = toolSummary(r)
            if (summary.isNotBlank()) Text(summary, style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Spacer(Modifier.height(4.dp))
            Text("Pedido: ${r.arguments}", style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
            if (r.result.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text("Resultado: ${r.result.take(1500)}", style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
            }
        }
    }
}

private fun toolSummary(r: ToolRecord): String = runCatching {
    val o = org.json.JSONObject(r.arguments)
    listOf("consulta", "link", "expressao", "fato", "agente", "tarefa", "repositorio", "ramo", "nome", "a_partir_de", "base", "numero", "execucao", "linguagem", "tag", "decisao", "caminho", "pasta", "busca", "filtro", "titulo", "mensagem").mapNotNull { k ->
        o.optString(k).takeIf { it.isNotBlank() }
    }.joinToString(" — ")
}.getOrDefault("")

@Composable
private fun PermissionCard(
    agentName: String,
    record: ToolRecord,
    taskTitle: (String) -> String? = { null },
    onAllow: () -> Unit,
    onAlways: () -> Unit,
    onDeny: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(20.dp))
            .background(Palette.SurfaceHigh).border(1.dp, Palette.Accent.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            .padding(14.dp).testTag("pedido_permissao")
    ) {
        Text("$agentName quer usar: ${Toolkit.label(record.name)}", style = MaterialTheme.typography.titleSmall)
        val summary = toolSummary(record)
        if (summary.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
        }
        val preview = com.cysarnujon.chatcode.core.permissionPreview(record.name, record.arguments, taskTitle)
        if (preview.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                preview.take(3000) + if (preview.length > 3000) "\n[…]" else "",
                style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted,
                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp))
                    .background(Palette.Surface).verticalScroll(rememberScrollState()).padding(8.dp).testTag("previa_mudanca")
            )
        }
        val isChange = ToolNames.groupOf(record.name) in ToolNames.ALWAYS_ASK
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAllow, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) { Text("Permitir") }
            if (!isChange) OutlinedButton(onClick = onAlways) { Text("Sempre") }
            TextButton(onClick = onDeny) { Text("Recusar", color = Palette.TextMuted) }
        }
    }
}

@Composable
private fun Composer(
    vm: ChatViewModel,
    input: String,
    onInput: (String) -> Unit,
    listening: Boolean,
    onSend: () -> Unit,
    onAttach: () -> Unit,
    onAttachFile: () -> Unit = {},
    onMic: () -> Unit,
    onOpenPage: (Page) -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp, top = 4.dp)
            .clip(RoundedCornerShape(30.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Border, RoundedCornerShape(30.dp))
            .padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 10.dp)
    ) {
        vm.pendingImage?.let { img ->
            Box(Modifier.padding(start = 8.dp, top = 6.dp)) {
                DataImage(img, Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)))
                Box(
                    Modifier.align(Alignment.TopEnd).size(22.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.7f))
                        .clickable { vm.removeImage() },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Filled.Close, contentDescription = "Tirar imagem", modifier = Modifier.size(14.dp)) }
            }
        }
        vm.pendingFileName?.let { name ->
            Row(
                Modifier.padding(start = 8.dp, top = 6.dp).clip(RoundedCornerShape(12.dp)).background(Palette.SurfaceHigh)
                    .padding(horizontal = 10.dp, vertical = 6.dp).testTag("anexo_pendente"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Description, contentDescription = null, tint = Palette.Text, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(name, style = MaterialTheme.typography.bodySmall, color = Palette.Text, maxLines = 1)
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Filled.Close, contentDescription = "Tirar arquivo", tint = Palette.Text,
                    modifier = Modifier.size(16.dp).clickable { vm.removeFile() })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 60.dp)) {
            var attachMenu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { attachMenu = true }) {
                    Icon(Icons.Filled.Add, contentDescription = "Anexar", tint = Palette.Text, modifier = Modifier.size(30.dp).testTag("botao_anexar"))
                }
                androidx.compose.material3.DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Imagem") }, modifier = Modifier.testTag("anexar_imagem"),
                        onClick = { attachMenu = false; onAttach() }
                    )
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text("Arquivo (PDF, Word, Excel, texto)") }, modifier = Modifier.testTag("anexar_arquivo"),
                        onClick = { attachMenu = false; onAttachFile() }
                    )
                }
            }
            Box(Modifier.weight(1f).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) {
                if (input.isEmpty()) {
                    Text(
                        if (listening) "Ouvindo…" else "Mensagem...",
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp), color = Palette.TextFaint
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = onInput,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, color = Palette.Text),
                    cursorBrush = SolidColor(Color.White),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().testTag("campo_mensagem")
                )
            }
            when {
                vm.sending -> RoundButton(Icons.Filled.Stop, "Parar") { vm.stop() }
                input.isNotBlank() || vm.pendingImage != null || vm.pendingFileName != null -> RoundButton(Icons.Filled.ArrowUpward, "Enviar", onSend)
                else -> IconButton(onClick = onMic) {
                    Icon(
                        Icons.Filled.Mic, contentDescription = if (listening) "Parar de ouvir" else "Ditar pelo microfone",
                        tint = if (listening) Palette.Accent else Palette.Text, modifier = Modifier.size(30.dp).testTag("botao_microfone")
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 6.dp)
        ) {
            ModelChip(vm, Modifier.weight(1.1f), onManage = { onOpenPage(Page.Providers) })
            AgentChip(vm, Modifier.weight(1f), onManage = { onOpenPage(Page.Agents) })
            BrainChip(vm.memory.size, onClick = { onOpenPage(Page.Brain) })
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.padding(4.dp).size(42.dp).clip(CircleShape).background(Color.White).clickable { onClick() },
        contentAlignment = Alignment.Center
    ) { Icon(icon, contentDescription = label, tint = Color.Black, modifier = Modifier.size(24.dp)) }
}

@Composable
private fun ChipShell(modifier: Modifier, filled: Boolean, tag: String, label: String, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(999.dp))
            .background(if (filled) Color.White else Palette.SurfaceHigh)
            .border(1.dp, if (filled) Color.White else Palette.Border, RoundedCornerShape(999.dp))
            .clickable(onClickLabel = label) { onClick() }
            .padding(start = 10.dp, end = 6.dp, top = 9.dp, bottom = 9.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) { content() }
}

@Composable
private fun ModelChip(vm: ChatViewModel, modifier: Modifier, onManage: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        val filled = vm.activeModel.isNotBlank()
        val fg = if (filled) Color.Black else Palette.Text
        ChipShell(Modifier.fillMaxWidth(), filled = filled, tag = "seletor_modelo", label = "Escolher modelo", onClick = { open = true }) {
            Icon(Icons.Filled.Memory, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                vm.activeModel.ifBlank { "Modelo" }, color = fg,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
            )
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(
            expanded = open, onDismissRequest = { open = false },
            modifier = Modifier.heightIn(max = 480.dp).background(Palette.SurfaceHigh)
        ) {
            vm.providers.filter { it.models.isNotEmpty() }.forEach { p ->
                Text(
                    p.name, style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp)
                )
                p.models.forEach { m ->
                    val selected = p.id == vm.activeProviderId && m == vm.activeModel
                    DropdownMenuItem(
                        text = { Text(m, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 2) },
                        trailingIcon = if (selected) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                        onClick = { vm.selectModel(p.id, m); open = false },
                        modifier = Modifier.testTag("modelo:${p.name}:$m")
                    )
                }
            }
            HorizontalDivider(color = Palette.Border)
            DropdownMenuItem(
                text = { Text("Adicionar ou editar provedores") },
                leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = { open = false; onManage() }
            )
        }
    }
}

@Composable
private fun AgentChip(vm: ChatViewModel, modifier: Modifier, onManage: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val agent = vm.activeAgent()
    Box(modifier) {
        ChipShell(Modifier.fillMaxWidth(), filled = true, tag = "seletor_agente", label = "Escolher agente", onClick = { open = true }) {
            AgentAvatar(agent, 22.dp)
            Spacer(Modifier.width(5.dp))
            Text(
                agent.name, color = Color.Black, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
            )
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(
            expanded = open, onDismissRequest = { open = false },
            modifier = Modifier.heightIn(max = 480.dp).widthIn(max = 320.dp).background(Palette.SurfaceHigh)
        ) {
            vm.agents.forEach { a ->
                DropdownMenuItem(
                    leadingIcon = { AgentAvatar(a, 32.dp) },
                    text = {
                        Column {
                            Text(a.name, fontWeight = if (a.id == agent.id) FontWeight.Bold else FontWeight.Normal)
                            Text(a.description, style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted, maxLines = 2)
                        }
                    },
                    trailingIcon = if (a.id == agent.id) ({ Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                    onClick = { vm.selectAgent(a.id); open = false },
                    modifier = Modifier.testTag("agente:${a.name}")
                )
            }
            HorizontalDivider(color = Palette.Border)
            DropdownMenuItem(
                text = { Text("Criar ou editar agentes") },
                leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = { open = false; onManage() }
            )
        }
    }
}

@Composable
private fun BrainChip(memoryCount: Int, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(999.dp)).background(Palette.SurfaceHigh)
            .border(1.dp, Palette.Border, RoundedCornerShape(999.dp))
            .clickable(onClickLabel = "Abrir Cérebro") { onClick() }
            .padding(horizontal = 10.dp, vertical = 9.dp)
            .testTag("cerebro"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Psychology, contentDescription = null, tint = Palette.TextMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            if (memoryCount > 0) "Cérebro · $memoryCount" else "Cérebro",
            color = Palette.TextMuted, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), maxLines = 1
        )
    }
}

@Composable
private fun CallOverlay(
    providerName: String,
    agent: Agent,
    status: String,
    heard: String,
    reply: String,
    onEnd: () -> Unit
) {
    val pulse = rememberInfiniteTransition(label = "pulso")
    val scale by pulse.animateFloat(
        initialValue = 0.92f, targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "escala"
    )
    Column(
        Modifier.fillMaxSize().background(Palette.Background).windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Chamada de voz", style = MaterialTheme.typography.titleMedium)
        Text("${agent.name} · $providerName", style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.size(150.dp).scale(if (status == "Ouvindo…" || status == "Falando…") scale else 1f)
                .clip(CircleShape).background(Palette.SurfaceHigh).border(1.dp, Palette.Border, CircleShape),
            contentAlignment = Alignment.Center
        ) { Text(agent.emoji, fontSize = 60.sp) }
        Spacer(Modifier.height(26.dp))
        Text(status.ifBlank { "Conectando…" }, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        if (heard.isNotBlank()) Text("Você: $heard", color = Palette.TextMuted, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (reply.isNotBlank() && status != "Ouvindo…") {
            Spacer(Modifier.height(8.dp))
            Text(reply.take(280), color = Palette.Text, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(Palette.Danger).clickable { onEnd() },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Filled.CallEnd, contentDescription = "Encerrar chamada", tint = Color.White, modifier = Modifier.size(34.dp)) }
        Spacer(Modifier.height(10.dp))
        Text("Encerrar", color = Palette.TextMuted)
    }
}
