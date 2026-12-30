package com.cysarnujon.chatcode.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.cysarnujon.chatcode.ChatViewModel
import com.cysarnujon.chatcode.core.AGENT_COLORS
import com.cysarnujon.chatcode.core.Agent
import com.cysarnujon.chatcode.core.LlmClient
import com.cysarnujon.chatcode.core.PROVIDER_TEMPLATES
import com.cysarnujon.chatcode.core.Provider
import com.cysarnujon.chatcode.core.ToolNames
import com.cysarnujon.chatcode.core.ToolPolicy
import com.cysarnujon.chatcode.update.Updater
import com.cysarnujon.chatcode.voice.VoiceOut
import com.cysarnujon.chatcode.core.GeminiVoices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PageHost(page: Page, vm: ChatViewModel, onNavigate: (Page?) -> Unit, voice: VoiceOut) {
    Box(Modifier.fillMaxSize().background(Palette.Background).imePadding()) {
        when (page) {
            Page.Providers -> ProvidersPage(vm, onBack = { onNavigate(null) }, onEdit = { onNavigate(Page.EditProvider(it)) })
            is Page.EditProvider -> ProviderEditor(vm, page.id, onDone = { onNavigate(Page.Providers) })
            Page.Agents -> AgentsPage(vm, onBack = { onNavigate(null) }, onEdit = { onNavigate(Page.EditAgent(it)) })
            is Page.EditAgent -> AgentEditor(vm, page.id, onDone = { onNavigate(Page.Agents) })
            Page.Brain -> BrainPage(vm, onBack = { onNavigate(null) })
            Page.Tools -> ToolsPage(vm, onBack = { onNavigate(null) })
            Page.Update -> UpdatePage(vm, onBack = { onNavigate(null) })
            Page.Voice -> VoicePage(vm, voice, onBack = { onNavigate(null) })
            Page.Github -> GithubPage(vm, onBack = { onNavigate(null) })
            Page.Folders -> FoldersPage(vm, onBack = { onNavigate(null) })
            Page.Phone -> PhonePage(vm, onBack = { onNavigate(null) })
        }
    }
}

@Composable
private fun ScrollBody(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) { content() }
}

@Composable
private fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier,
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
        shape = RoundedCornerShape(999.dp)
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

// ===================== Provedores =====================

@Composable
private fun ProvidersPage(vm: ChatViewModel, onBack: () -> Unit, onEdit: (String?) -> Unit) {
    PageScaffold("Provedores", onBack) {
        ScrollBody {
            Text(
                "Provedores são os serviços que respondem às conversas. Os que dizem \"sem chave\" funcionam de graça logo de cara. " +
                    "Você pode adicionar qualquer serviço compatível com a API da OpenAI; os modelos dele aparecem no seletor da tela inicial.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted
            )
            PrimaryButton("Adicionar provedor", Modifier.fillMaxWidth().testTag("adicionar_provedor")) { onEdit(null) }
            @Suppress("UNUSED_EXPRESSION") vm.keyVersion
            vm.providers.forEach { p ->
                val hasKey = !vm.keyFor(p.id).isNullOrBlank()
                SectionCard(Modifier.testTag("provedor:${p.name}"), onClick = { onEdit(p.id) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium, color = Palette.Text, modifier = Modifier.testTag("nome_provedor:${p.name}"))
                            Text(p.baseUrl, style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint, maxLines = 1)
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = Palette.TextMuted)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill("${p.models.size} ${if (p.models.size == 1) "modelo" else "modelos"}")
                        when {
                            hasKey -> Pill("chave salva", Palette.Success)
                            p.builtIn -> Pill("sem chave", Palette.Success)
                            else -> Pill("sem chave salva")
                        }
                        if (p.id == vm.activeProviderId) Pill("em uso", Color.Black, Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderEditor(vm: ChatViewModel, id: String?, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val existing = vm.providers.firstOrNull { it.id == id }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var url by remember { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var key by remember { mutableStateOf(if (existing != null) vm.keyFor(existing.id).orEmpty() else "") }
    var showKey by remember { mutableStateOf(false) }
    var modelsText by remember { mutableStateOf(existing?.models?.joinToString("\n").orEmpty()) }
    var keyUrl by remember { mutableStateOf(existing?.keyUrl.orEmpty()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var fetched by remember { mutableStateOf<List<String>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun models() = modelsText.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    PageScaffold(
        if (existing == null) "Novo provedor" else existing.name, onDone,
        actions = {
            if (existing != null && !existing.builtIn) {
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Excluir provedor", tint = Palette.Danger)
                }
            }
        }
    ) {
        ScrollBody {
            if (existing == null) {
                Text("Começar de um modelo pronto (todos têm uso grátis):", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PROVIDER_TEMPLATES.forEach { t ->
                        FilterChip(
                            selected = name == t.name,
                            onClick = { name = t.name; url = t.baseUrl; keyUrl = t.keyUrl; if (t.models.isNotEmpty()) modelsText = t.models.joinToString("\n") },
                            label = { Text(t.name) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color.White, selectedLabelColor = Color.Black
                            )
                        )
                    }
                }
            }
            if (existing?.builtIn == true) {
                Text("${existing.note} Este provedor vem com o app e não pode ser excluído.", style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
            }
            Field(name, { name = it }, "Nome", Modifier.testTag("campo_nome"), placeholder = "Ex.: Groq")
            Field(url, { url = it }, "URL base", Modifier.testTag("campo_url"), placeholder = "https://api.exemplo.com/v1", keyboardType = KeyboardType.Uri)
            Field(
                key, { key = it }, "Chave de API (opcional)", Modifier.testTag("campo_chave"),
                placeholder = "Deixe vazio se o serviço não pede chave",
                visual = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailing = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (showKey) "Esconder chave" else "Mostrar chave")
                    }
                }
            )
            if (keyUrl.isNotBlank()) {
                TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(keyUrl))) } }) {
                    Text("Pegar chave gratuita no site")
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }
            Field(
                modelsText, { modelsText = it }, "Modelos (um por linha)", Modifier.testTag("campo_modelos"),
                placeholder = "Toque em Buscar modelos ou escreva os nomes", singleLine = false, minLines = 3
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !busy && url.isNotBlank(),
                    onClick = {
                        busy = true; status = "Buscando modelos…"
                        scope.launch {
                            vm.fetchModels(url, key.ifBlank { null })
                                .onSuccess { list ->
                                    status = if (list.isEmpty()) "O provedor não listou modelos. Escreva o nome à mão."
                                    else "Achei ${list.size} modelos."
                                    if (list.isNotEmpty()) fetched = list
                                }
                                .onFailure { status = LlmClient.friendlyError(it) }
                            busy = false
                        }
                    }
                ) { Text("Buscar modelos") }
                OutlinedButton(
                    enabled = !busy && url.isNotBlank() && models().isNotEmpty(),
                    onClick = {
                        busy = true; status = "Testando com ${models().first()}…"
                        scope.launch {
                            vm.testProvider(url, key.ifBlank { null }, models().first())
                                .onSuccess { status = "Funcionou! Resposta: ${it.take(80)}" }
                                .onFailure { status = LlmClient.friendlyError(it) }
                            busy = false
                        }
                    }
                ) { Text("Testar") }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color.White, trackColor = Palette.SurfaceHigh)
            if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted, modifier = Modifier.testTag("status_provedor"))
            PrimaryButton("Salvar", Modifier.fillMaxWidth().testTag("salvar_provedor")) {
                val n = name.trim(); val u = LlmClient.normalizeBaseUrl(url)
                when {
                    n.isEmpty() -> status = "Dê um nome ao provedor."
                    u.isEmpty() -> status = "Coloque a URL base."
                    models().isEmpty() -> status = "Adicione pelo menos um modelo (ou toque em Buscar modelos)."
                    else -> {
                        val p = Provider(
                            id = existing?.id ?: vm.newProviderId(), name = n, baseUrl = u, models = models(),
                            builtIn = existing?.builtIn ?: false, keyUrl = keyUrl, note = existing?.note.orEmpty()
                        )
                        vm.saveProvider(p, key)
                        vm.notice = "Provedor salvo. Os modelos dele já aparecem no seletor da tela inicial."
                        onDone()
                    }
                }
            }
        }
    }

    fetched?.let { list ->
        ModelPickerDialog(
            all = list, preselected = models().toSet(),
            onDismiss = { fetched = null },
            onConfirm = { chosen -> modelsText = chosen.joinToString("\n"); fetched = null }
        )
    }
    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Excluir ${existing.name}?") },
            text = { Text("O provedor e a chave dele saem deste aparelho.") },
            confirmButton = { TextButton(onClick = { vm.deleteProvider(existing.id); confirmDelete = false; onDone() }) { Text("Excluir", color = Palette.Danger) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
            containerColor = Palette.SurfaceHigh
        )
    }
}

@Composable
private fun ModelPickerDialog(all: List<String>, preselected: Set<String>, onDismiss: () -> Unit, onConfirm: (List<String>) -> Unit) {
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(if (preselected.isNotEmpty()) preselected.intersect(all.toSet()) + preselected else emptySet()) }
    val visible = all.filter { query.isBlank() || it.contains(query.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHigh,
        title = { Text("Escolha os modelos") },
        text = {
            Column {
                Field(query, { query = it }, "Pesquisar", placeholder = "Ex.: free, llama, gemini")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                    TextButton(onClick = { chosen = chosen + visible }) { Text("Marcar visíveis") }
                    TextButton(onClick = { chosen = chosen + all.filter { it.contains("free", true) } }) { Text("Só grátis") }
                    TextButton(onClick = { chosen = emptySet() }) { Text("Limpar") }
                }
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(visible) { m ->
                        Row(
                            Modifier.fillMaxWidth().clickable { chosen = if (m in chosen) chosen - m else chosen + m },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = m in chosen, onCheckedChange = { chosen = if (it) chosen + m else chosen - m },
                                colors = CheckboxDefaults.colors(checkedColor = Color.White, checkmarkColor = Color.Black)
                            )
                            Text(m, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(all.filter { it in chosen } + chosen.filter { it !in all }) }) { Text("Usar ${chosen.size}") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

// ===================== Agentes =====================

@Composable
private fun AgentsPage(vm: ChatViewModel, onBack: () -> Unit, onEdit: (String?) -> Unit) {
    PageScaffold("Agentes", onBack) {
        ScrollBody {
            Text(
                "Cada agente tem instruções e ferramentas próprias. O Principal pode pedir ajuda aos outros agentes quando a tarefa pede.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted
            )
            PrimaryButton("Criar agente", Modifier.fillMaxWidth()) { onEdit(null) }
            vm.agents.forEach { a ->
                SectionCard(onClick = { onEdit(a.id) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AgentAvatar(a, 38.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.name, style = MaterialTheme.typography.titleMedium)
                            Text(a.description, style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted, maxLines = 2)
                        }
                        if (a.id == vm.activeAgentId) Pill("em uso", Color.Black, Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentEditor(vm: ChatViewModel, id: String?, onDone: () -> Unit) {
    val existing = vm.agents.firstOrNull { it.id == id }
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var emoji by remember { mutableStateOf(existing?.emoji ?: "🤖") }
    var color by remember { mutableStateOf(existing?.color ?: AGENT_COLORS.first()) }
    var description by remember { mutableStateOf(existing?.description.orEmpty()) }
    var instructions by remember { mutableStateOf(existing?.instructions.orEmpty()) }
    var tools by remember { mutableStateOf(existing?.tools ?: setOf(ToolNames.DATA_HORA, ToolNames.CALCULADORA, ToolNames.BUSCAR, ToolNames.ABRIR)) }
    var temp by remember { mutableStateOf((existing?.temperature ?: 0.7).toFloat()) }
    var useTemp by remember { mutableStateOf(existing?.temperature != null) }
    var modelChoice by remember { mutableStateOf(if (existing != null && existing.model.isNotBlank()) existing.providerId to existing.model else null) }
    var modelMenu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }

    PageScaffold(
        if (existing == null) "Novo agente" else existing.name, onDone,
        actions = {
            if (existing != null && !existing.builtIn) {
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, contentDescription = "Excluir agente", tint = Palette.Danger) }
            }
        }
    ) {
        ScrollBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AgentAvatar(Agent("x", name, emoji, color, "", "", emptySet()), 56.dp)
                Spacer(Modifier.width(12.dp))
                Field(emoji, { emoji = it.take(4) }, "Emoji", Modifier.width(110.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AGENT_COLORS.forEach { c ->
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).background(Color(c))
                            .border(if (c == color) 3.dp else 0.dp, Color.White, CircleShape)
                            .clickable { color = c }
                    )
                }
            }
            Field(name, { name = it }, "Nome")
            Field(description, { description = it }, "Descrição curta")
            Field(instructions, { instructions = it }, "Instruções (como o agente deve agir)", singleLine = false, minLines = 5)
            Text("Ferramentas", style = MaterialTheme.typography.titleSmall)
            ToolNames.ALL.forEach { t ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(ToolNames.label(t), style = MaterialTheme.typography.bodyLarge)
                        Text(ToolNames.describe(t), style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                    }
                    Switch(
                        checked = t in tools, onCheckedChange = { tools = if (it) tools + t else tools - t },
                        colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Color.Black)
                    )
                }
            }
            Text("Modelo do agente", style = MaterialTheme.typography.titleSmall)
            Box {
                OutlinedButton(onClick = { modelMenu = true }) {
                    Text(modelChoice?.let { (pid, m) -> "$m · ${vm.providers.firstOrNull { it.id == pid }?.name.orEmpty()}" } ?: "Usar o modelo escolhido na tela inicial")
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = modelMenu, onDismissRequest = { modelMenu = false },
                    modifier = Modifier.heightIn(max = 420.dp).background(Palette.SurfaceHigh)
                ) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text("Usar o modelo da tela inicial") }, onClick = { modelChoice = null; modelMenu = false })
                    vm.providers.forEach { p ->
                        p.models.forEach { m ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("$m · ${p.name}") },
                                onClick = { modelChoice = p.id to m; modelMenu = false }
                            )
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Criatividade própria", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Switch(
                    checked = useTemp, onCheckedChange = { useTemp = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Color.Black)
                )
            }
            if (useTemp) {
                Text("Temperatura: ${"%.1f".format(temp)} (baixa = mais precisa, alta = mais criativa)", style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                Slider(value = temp, onValueChange = { temp = it }, valueRange = 0f..1.5f, steps = 14)
            }
            if (error.isNotBlank()) Text(error, color = Palette.Danger)
            PrimaryButton("Salvar", Modifier.fillMaxWidth()) {
                if (name.isBlank()) { error = "Dê um nome ao agente."; return@PrimaryButton }
                if (instructions.isBlank()) { error = "Escreva as instruções do agente."; return@PrimaryButton }
                vm.saveAgent(
                    Agent(
                        id = existing?.id ?: vm.newAgentId(), name = name.trim(), emoji = emoji.ifBlank { "🤖" }, color = color,
                        description = description.trim(), instructions = instructions.trim(), tools = tools,
                        temperature = if (useTemp) (Math.round(temp * 10) / 10.0) else null,
                        providerId = modelChoice?.first.orEmpty(), model = modelChoice?.second.orEmpty(),
                        builtIn = existing?.builtIn ?: false
                    )
                )
                vm.notice = "Agente salvo."
                onDone()
            }
        }
    }
    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Excluir ${existing.name}?") },
            confirmButton = { TextButton(onClick = { vm.deleteAgent(existing.id); confirmDelete = false; onDone() }) { Text("Excluir", color = Palette.Danger) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
            containerColor = Palette.SurfaceHigh
        )
    }
}

// ===================== Cérebro =====================

@Composable
private fun BrainPage(vm: ChatViewModel, onBack: () -> Unit) {
    var instructions by remember { mutableStateOf(vm.brainInstructions) }
    var newFact by remember { mutableStateOf("") }
    PageScaffold("Cérebro", onBack) {
        ScrollBody {
            Text("Instruções para todas as conversas", style = MaterialTheme.typography.titleSmall)
            Field(
                instructions, { instructions = it }, "Ex.: me chame de Fernando, responda curto",
                singleLine = false, minLines = 4
            )
            PrimaryButton("Salvar instruções", Modifier.fillMaxWidth()) { vm.setBrain(instructions.trim()); vm.notice = "Instruções salvas." }

            Spacer(Modifier.size(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Memória", style = MaterialTheme.typography.titleSmall)
                    Text("Fatos que os agentes lembram em toda conversa.", style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                }
                Switch(
                    checked = vm.memoryEnabled, onCheckedChange = { vm.setMemoryOn(it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Color.Black)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Field(newFact, { newFact = it }, "Adicionar um fato", Modifier.weight(1f))
                IconButton(onClick = { vm.addMemory(newFact); newFact = "" }) { Icon(Icons.Filled.Add, contentDescription = "Adicionar fato") }
            }
            if (vm.memory.isEmpty()) {
                Text("Nada guardado ainda. Peça \"lembra que…\" numa conversa ou escreva acima.", color = Palette.TextMuted, style = MaterialTheme.typography.bodyMedium)
            }
            vm.memory.forEach { m ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Surface).padding(start = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(m.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                    IconButton(onClick = { vm.deleteMemory(m.id) }) { Icon(Icons.Filled.Delete, contentDescription = "Apagar fato", tint = Palette.TextMuted) }
                }
            }

        }
    }
}

// ===================== Ferramentas =====================

@Composable
private fun ToolsPage(vm: ChatViewModel, onBack: () -> Unit) {
    PageScaffold("Ferramentas", onBack) {
        ScrollBody {
            Text(
                "Escolha como os agentes podem usar cada ferramenta. \"Perguntar antes\" mostra um aviso na conversa para você permitir ou recusar.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted
            )
            ToolNames.ALL.forEach { t ->
                SectionCard {
                    Text(ToolNames.label(t), style = MaterialTheme.typography.titleMedium)
                    Text(ToolNames.describe(t), style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ToolPolicy.values().filter { !(t in ToolNames.ALWAYS_ASK && it == ToolPolicy.LIBERADA) }.forEach { pol ->
                            FilterChip(
                                selected = vm.policies[t] == pol,
                                onClick = { vm.setPolicy(t, pol) },
                                label = { Text(pol.label) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color.White, selectedLabelColor = Color.Black)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ===================== Atualização =====================

@Composable
private fun UpdatePage(vm: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var release by remember { mutableStateOf(vm.updateInfo) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var busy by remember { mutableStateOf(false) }
    PageScaffold("Atualização", onBack) {
        ScrollBody {
            Text("Versão instalada: ${Updater.installedVersion(context)}", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(enabled = !busy, onClick = {
                busy = true; status = "Verificando…"
                scope.launch {
                    when (val r = withContext(Dispatchers.IO) { Updater.check(context) }) {
                        is Updater.CheckResult.Available -> { release = r.release; status = "Versão ${r.release.version} disponível." }
                        is Updater.CheckResult.UpToDate -> { release = null; status = "Você já está na versão mais nova (${r.latest})." }
                        is Updater.CheckResult.Error -> status = r.message
                    }
                    busy = false
                }
            }) { Text("Verificar atualização") }
            if (status.isNotBlank()) Text(status, color = Palette.TextMuted)
            val installMsg = com.cysarnujon.chatcode.update.InstallStatus.message
            if (installMsg.isNotBlank()) {
                Text(
                    installMsg,
                    color = if (com.cysarnujon.chatcode.update.InstallStatus.code in setOf(-1, 0)) Palette.Text else Palette.Danger,
                    modifier = Modifier.testTag("status_instalacao")
                )
            }
            release?.let { rel ->
                if (rel.notes.isNotBlank()) SectionCard { MarkdownText(rel.notes) }
                PrimaryButton("Baixar e instalar ${rel.version}", Modifier.fillMaxWidth(), enabled = !busy) {
                    if (!Updater.canInstall(context)) {
                        status = "Permita instalar apps do ChatCode e toque de novo."
                        Updater.openInstallPermission(context)
                        return@PrimaryButton
                    }
                    busy = true; progress = 0f; status = "Baixando…"
                    scope.launch {
                        try {
                            val file = withContext(Dispatchers.IO) { Updater.download(context, rel) { p -> progress = p } }
                            status = "Download pronto. Abrindo o instalador do Android…"
                            withContext(Dispatchers.IO) { com.cysarnujon.chatcode.update.SystemInstaller.install(context, file) }
                        } catch (e: Exception) {
                            status = "Não deu certo: ${e.message ?: e.javaClass.simpleName}"
                        }
                        busy = false; progress = null
                    }
                }
                progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth(), color = Color.White, trackColor = Palette.SurfaceHigh) }
            }
        }
    }
}

// ===================== Voz =====================

@Composable
private fun VoicePage(vm: ChatViewModel, voice: VoiceOut, onBack: () -> Unit) {
    val context = LocalContext.current
    @Suppress("UNUSED_EXPRESSION") vm.voiceKeyVersion
    var keyInput by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var deviceVoices by remember { mutableStateOf(voice.device.portugueseVoices()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        // A lista de vozes do aparelho fica pronta alguns instantes depois de abrir.
        repeat(10) { if (deviceVoices.isEmpty()) { kotlinx.coroutines.delay(300); deviceVoices = voice.device.portugueseVoices() } }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { voice.stop() } }

    PageScaffold("Voz", onBack) {
        ScrollBody {
            Text(
                "Escolha a voz que lê as respostas e fala na chamada de voz.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = vm.voiceEngine == "google", onClick = { vm.chooseVoiceEngine("google") },
                    label = { Text("Vozes do Google") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color.White, selectedLabelColor = Color.Black),
                    modifier = Modifier.testTag("motor_google")
                )
                FilterChip(
                    selected = vm.voiceEngine == "aparelho", onClick = { vm.chooseVoiceEngine("aparelho") },
                    label = { Text("Voz do aparelho") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color.White, selectedLabelColor = Color.Black),
                    modifier = Modifier.testTag("motor_aparelho")
                )
            }

            if (vm.voiceEngine == "google") {
                SectionCard {
                    Text("Chave grátis do Gemini", style = MaterialTheme.typography.titleSmall)
                    val source = vm.googleKeySource()
                    if (source.isNotBlank()) {
                        Text("Usando a $source.", style = MaterialTheme.typography.bodySmall, color = Palette.Success)
                    } else {
                        Text(
                            "As vozes do Google usam a cota grátis do Google AI Studio, sem cartão. Pegue a chave no site e cole aqui.",
                            style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted
                        )
                    }
                    Field(
                        keyInput, { keyInput = it }, "Colar chave do Gemini",
                        visual = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailing = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (showKey) "Esconder chave" else "Mostrar chave")
                            }
                        }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton("Salvar chave", enabled = keyInput.isNotBlank()) {
                            vm.setVoiceKey(keyInput); keyInput = ""; vm.notice = "Chave das vozes salva neste aparelho."
                        }
                        TextButton(onClick = {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) }
                        }) { Text("Pegar chave grátis") }
                    }
                    if (vm.store.voiceKey != null) {
                        TextButton(onClick = { vm.setVoiceKey(null) }) { Text("Remover chave colada", color = Palette.TextMuted) }
                    }
                }
                Text("Vozes do Google", style = MaterialTheme.typography.titleSmall)
                GeminiVoices.VOICES.forEach { (name, desc) ->
                    VoiceRow(
                        title = name, subtitle = desc, selected = vm.googleVoice == name, tag = "voz:$name",
                        onSelect = { vm.chooseGoogleVoice(name) },
                        onPreview = { voice.preview(vm.voiceSettings().copy(engine = "google", googleVoice = name)) }
                    )
                }
            } else {
                Text("Vozes do aparelho", style = MaterialTheme.typography.titleSmall)
                VoiceRow(
                    title = "Padrão do aparelho", subtitle = "A voz em português que o celular usa", selected = vm.deviceVoice.isBlank(),
                    tag = "voz:padrao", onSelect = { vm.chooseDeviceVoice("") },
                    onPreview = { voice.preview(vm.voiceSettings().copy(engine = "aparelho", deviceVoice = "")) }
                )
                if (deviceVoices.isEmpty()) {
                    Text("Não achei outras vozes em português neste aparelho.", style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                }
                deviceVoices.forEach { (name, label) ->
                    VoiceRow(
                        title = label, subtitle = name, selected = vm.deviceVoice == name, tag = "voz:$name",
                        onSelect = { vm.chooseDeviceVoice(name) },
                        onPreview = { voice.preview(vm.voiceSettings().copy(engine = "aparelho", deviceVoice = name)) }
                    )
                }
            }

            Text("Velocidade: ${"%.1f".format(vm.speechRate)}x", style = MaterialTheme.typography.titleSmall)
            Slider(value = vm.speechRate, onValueChange = { vm.setRate((Math.round(it * 10) / 10f)) }, valueRange = 0.6f..1.8f, steps = 11)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Ler respostas em voz alta", style = MaterialTheme.typography.titleSmall)
                    Text("Fora da chamada de voz, o app fala cada resposta.", style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                }
                Switch(
                    checked = vm.speakReplies, onCheckedChange = { vm.setSpeak(it) },
                    colors = SwitchDefaults.colors(checkedTrackColor = Color.White, checkedThumbColor = Color.Black)
                )
            }
        }
    }
}

@Composable
private fun VoiceRow(title: String, subtitle: String, selected: Boolean, tag: String, onSelect: () -> Unit, onPreview: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (selected) Palette.SurfaceHigher else Palette.Surface)
            .border(1.dp, if (selected) Color.White else Palette.Border, RoundedCornerShape(14.dp))
            .clickable { onSelect() }.padding(start = 14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Palette.Text)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
        }
        TextButton(onClick = onPreview) { Text("Ouvir") }
    }
}

// ===================== GitHub =====================

@Composable
private fun GithubPage(vm: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var repo by remember { mutableStateOf(vm.githubRepo) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun test() {
        busy = true; status = "Conferindo o token…"
        scope.launch {
            vm.testGithub()
                .onSuccess { status = "Token funcionando. Conta: $it" }
                .onFailure { status = it.message ?: "O token não funcionou." }
            busy = false
        }
    }

    PageScaffold("GitHub", onBack) {
        ScrollBody {
            Text(
                "Com o token, os agentes Principal e Código leem seus repositórios e podem criar ou editar arquivos e abrir issues. " +
                    "Cada mudança aparece na conversa e só acontece depois do seu sim. O token fica só neste celular, criptografado.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted
            )
            SectionCard {
                Text(if (vm.githubHasToken) "Token salvo" else "Nenhum token salvo", style = MaterialTheme.typography.titleSmall,
                    color = if (vm.githubHasToken) Palette.Success else Palette.Text)
                vm.githubLogin?.let { Text("Conta: $it", style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted) }
                Field(
                    token, { token = it }, if (vm.githubHasToken) "Trocar o token" else "Colar o token do GitHub",
                    Modifier.testTag("campo_token_github"),
                    visual = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    trailing = {
                        IconButton(onClick = { show = !show }) {
                            Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (show) "Esconder token" else "Mostrar token")
                        }
                    }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Salvar e testar", enabled = token.isNotBlank() && !busy) {
                        vm.setGithubToken(token); token = ""; test()
                    }
                    if (vm.githubHasToken) OutlinedButton(enabled = !busy, onClick = { test() }) { Text("Testar") }
                }
                if (vm.githubHasToken) {
                    TextButton(onClick = { vm.setGithubToken(null); status = "Token removido deste aparelho." }) {
                        Text("Remover token", color = Palette.Danger)
                    }
                }
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/tokens"))) }
                }) {
                    Text("Criar um token no GitHub")
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Color.White, trackColor = Palette.SurfaceHigh)
            if (status.isNotBlank()) Text(status, color = Palette.TextMuted)
            SectionCard {
                Text("Repositório padrão (opcional)", style = MaterialTheme.typography.titleSmall)
                Text("Usado quando você não diz o repositório na conversa.", style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                Field(repo, { repo = it }, "dono/nome ou link do repositório", Modifier.testTag("campo_repositorio"), placeholder = "Cysarnujon/chatcode")
                PrimaryButton("Salvar repositório", Modifier.testTag("salvar_repositorio")) {
                    if (vm.saveGithubRepo(repo)) {
                        repo = vm.githubRepo
                        vm.notice = if (repo.isBlank()) "Repositório padrão apagado." else "Repositório padrão salvo: $repo"
                    } else {
                        vm.notice = "Não reconheci o repositório. Use dono/nome ou o link do GitHub."
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun FoldersPage(vm: ChatViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val counts = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.notice = vm.addFolder(uri)
    }
    androidx.compose.runtime.LaunchedEffect(vm.folders) {
        for (f in vm.folders) if (f.uri !in counts) {
            counts[f.uri] = "Contando arquivos…"
            counts[f.uri] = vm.countFiles(f).fold({ "$it arquivos" }, { "Não consegui ler: ${it.message}" })
        }
    }
    PageScaffold("Pastas", onBack) {
        ScrollBody {
            Text(
                "Escolha pastas do celular, como o cofre do Obsidian. Os agentes buscam e leem as notas delas, " +
                    "e criam, editam, movem ou mandam notas para a lixeira só depois do seu Permitir. As pastas que começam com ponto, como .obsidian, ficam de fora.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted
            )
            if (vm.folders.isEmpty()) Text("Nenhuma pasta ainda.", color = Palette.TextMuted, modifier = Modifier.testTag("sem_pastas"))
            for (f in vm.folders) SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("pasta:${f.name}"))
                        Text(counts[f.uri].orEmpty(), style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                    }
                    IconButton(onClick = { vm.removeFolder(f); counts.remove(f.uri); vm.notice = "Pasta \"${f.name}\" removida do app. As notas continuam no celular." }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Remover a pasta ${f.name}")
                    }
                }
            }
            PrimaryButton("Adicionar pasta", Modifier.testTag("adicionar_pasta")) {
                // Abre o seletor já em Documentos, onde o Obsidian costuma guardar os cofres.
                pick.launch(Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADocuments"))
            }
            Text(
                "No Obsidian, a pasta do cofre costuma ficar em Documentos. No seletor, abra a pasta do cofre e toque em Usar esta pasta.",
                style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun PhonePage(vm: ChatViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) { tick++; vm.refreshReminders() } }
        lifecycle.lifecycle.addObserver(obs)
        onDispose { lifecycle.lifecycle.removeObserver(obs) }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshReminders() }
    val p = com.cysarnujon.chatcode.data.AndroidPhone
    @Suppress("UNUSED_VARIABLE") val t = tick
    val calendarOk = p.hasPermission(context, android.Manifest.permission.READ_CALENDAR) && p.hasPermission(context, android.Manifest.permission.WRITE_CALENDAR)
    val notifyOk = p.canNotify(context)
    val contactsOk = p.hasPermission(context, android.Manifest.permission.READ_CONTACTS)
    val exactOk = p.canExact(context)
    PageScaffold("Celular", onBack) {
        ScrollBody {
            Text(
                "Os agentes veem a sua agenda e criam lembretes, alarmes e compromissos. Criar ou apagar sempre espera o seu Permitir. " +
                    "Os lembretes avisam por notificação, mesmo com o app fechado.",
                style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted
            )
            SectionCard {
                Text("Agenda", style = MaterialTheme.typography.titleSmall)
                Text(if (calendarOk) "Permitida" else "Ainda não permitida", color = if (calendarOk) Palette.Success else Palette.TextMuted, modifier = Modifier.testTag("estado_agenda"))
                if (!calendarOk) PrimaryButton("Permitir agenda", Modifier.testTag("permitir_agenda")) {
                    ask.launch(arrayOf(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR))
                }
            }
            SectionCard {
                Text("Contatos", style = MaterialTheme.typography.titleSmall)
                Text("O Assessor procura telefone, e-mail e aniversário de um contato e lembra os aniversários. Só lê, nunca muda nem manda nada.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                Text(if (contactsOk) "Permitidos" else "Ainda não permitidos", color = if (contactsOk) Palette.Success else Palette.TextMuted, modifier = Modifier.testTag("estado_contatos"))
                if (!contactsOk) PrimaryButton("Permitir contatos", Modifier.testTag("permitir_contatos")) {
                    ask.launch(arrayOf(android.Manifest.permission.READ_CONTACTS))
                }
            }
            SectionCard {
                Text("Notificações dos lembretes", style = MaterialTheme.typography.titleSmall)
                Text(if (notifyOk) "Permitidas" else "Ainda não permitidas", color = if (notifyOk) Palette.Success else Palette.TextMuted)
                if (!notifyOk && android.os.Build.VERSION.SDK_INT >= 33) PrimaryButton("Permitir notificações") {
                    ask.launch(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS))
                }
            }
            SectionCard {
                Text("Lembrete na hora certa", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (exactOk) "Permitido: os lembretes tocam no minuto marcado." else "Sem essa permissão, o Android pode atrasar o lembrete alguns minutos.",
                    color = if (exactOk) Palette.Success else Palette.TextMuted
                )
                if (!exactOk && android.os.Build.VERSION.SDK_INT >= 31) OutlinedButton(onClick = {
                    runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) }
                }) { Text("Abrir o ajuste") }
            }
            SectionCard {
                Text("Lembretes marcados", style = MaterialTheme.typography.titleSmall)
                if (vm.reminders.isEmpty()) Text("Nenhum lembrete.", color = Palette.TextMuted)
                for (r in vm.reminders) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("lembrete:${r.text}")) {
                    Column(Modifier.weight(1f)) {
                        Text(r.text, style = MaterialTheme.typography.bodyMedium)
                        Text(com.cysarnujon.chatcode.core.TimeText.show(r.at, java.time.ZoneId.systemDefault()) + if (r.repeat != "nenhum") " · ${r.repeat}" else "",
                            style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
                    }
                    IconButton(onClick = { vm.deleteReminder(r.id) }) { Icon(Icons.Filled.Delete, contentDescription = "Apagar o lembrete ${r.text}") }
                }
            }
        }
    }
}
