package com.cysarnujon.chatcode.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cysarnujon.chatcode.ChatViewModel
import com.cysarnujon.chatcode.core.Conversation

@Composable
fun DrawerContent(
    vm: ChatViewModel,
    onClose: () -> Unit,
    onOpenPage: (Page) -> Unit,
    onNewChat: () -> Unit,
    onOpenConversation: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Conversation?>(null) }
    var deleting by remember { mutableStateOf<Conversation?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text("ChatCode", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Fechar menu") }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).height(48.dp)
                .clip(RoundedCornerShape(999.dp)).background(Color.White).clickable { onNewChat() }
                .testTag("nova_conversa"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Nova conversa", color = Color.Black, style = MaterialTheme.typography.labelLarge)
        }

        Spacer(Modifier.height(6.dp))
        NavRow(Icons.Filled.Hub, "Provedores", "menu_provedores") { onOpenPage(Page.Providers) }
        NavRow(Icons.Filled.Groups, "Agentes", "menu_agentes") { onOpenPage(Page.Agents) }
        NavRow(Icons.Filled.Build, "Ferramentas", "menu_ferramentas") { onOpenPage(Page.Tools) }
        NavRow(Icons.Filled.Psychology, "Cérebro", "menu_cerebro") { onOpenPage(Page.Brain) }
        NavRow(Icons.Filled.RecordVoiceOver, "Voz", "menu_voz") { onOpenPage(Page.Voice) }
        NavRow(Icons.Filled.Code, "GitHub", "menu_github") { onOpenPage(Page.Github) }
        NavRow(Icons.Filled.Folder, "Pastas", "menu_pastas") { onOpenPage(Page.Folders) }
        NavRow(Icons.Filled.PhoneAndroid, "Celular", "menu_celular") { onOpenPage(Page.Phone) }
        NavRow(
            Icons.Filled.SystemUpdate,
            if (vm.updateInfo != null) "Atualização (nova versão)" else "Atualização",
            "menu_atualizacao"
        ) { onOpenPage(Page.Update) }

        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp).clip(RoundedCornerShape(999.dp))
                .background(Palette.Surface).border(1.dp, Palette.Border, RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Search, contentDescription = null, tint = Palette.TextMuted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Pesquisar nas conversas", color = Palette.TextFaint, fontSize = 15.sp)
                BasicTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = Palette.Text, fontSize = 15.sp),
                    cursorBrush = SolidColor(Color.White), modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Text(
            "Conversas", style = MaterialTheme.typography.labelMedium, color = Palette.TextFaint,
            modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp)
        )
        val q = query.trim().lowercase()
        val list = vm.conversations
            .filter { c -> q.isEmpty() || c.title.lowercase().contains(q) || c.messages.any { it.text.lowercase().contains(q) } }
            .sortedWith(compareByDescending<Conversation> { it.pinned }.thenByDescending { it.updatedAt })
        if (list.isEmpty()) {
            Text(
                if (q.isEmpty()) "Nenhuma conversa ainda." else "Nada encontrado.",
                color = Palette.TextMuted, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }
        LazyColumn(Modifier.weight(1f)) {
            items(list, key = { it.id }) { c ->
                ConversationRow(
                    c, selected = c.id == vm.currentId, temporary = vm.isTemporary(c.id),
                    onClick = { onOpenConversation(c.id) },
                    onRename = { renaming = c },
                    onPin = { vm.togglePin(c.id) },
                    onDelete = { deleting = c }
                )
            }
        }
    }

    renaming?.let { c ->
        var title by remember(c.id) { mutableStateOf(c.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Renomear conversa") },
            text = { Field(title, { title = it }, "Título") },
            confirmButton = { TextButton(onClick = { vm.renameConversation(c.id, title); renaming = null }) { Text("Salvar") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancelar") } },
            containerColor = Palette.SurfaceHigh
        )
    }
    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Apagar conversa?") },
            text = { Text("\"${c.title}\" some deste aparelho e não dá para recuperar.") },
            confirmButton = { TextButton(onClick = { vm.deleteConversation(c.id); deleting = null }) { Text("Apagar", color = Palette.Danger) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
            containerColor = Palette.SurfaceHigh
        )
    }
}

@Composable
private fun NavRow(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(14.dp)).clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = Palette.Text)
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ConversationRow(
    c: Conversation,
    selected: Boolean,
    temporary: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) Palette.SurfaceHigh else Color.Transparent)
            .clickable { onClick() }.padding(start = 14.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (c.pinned) {
            Icon(Icons.Filled.PushPin, contentDescription = "Fixada", modifier = Modifier.size(14.dp), tint = Palette.TextMuted)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            (if (temporary) "(temporária) " else "") + c.title.ifBlank { "Nova conversa" },
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Opções da conversa", tint = Palette.TextFaint, modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.background(Palette.SurfaceHigh)) {
                DropdownMenuItem(text = { Text("Renomear") }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text(if (c.pinned) "Desafixar" else "Fixar no topo") }, onClick = { menu = false; onPin() })
                DropdownMenuItem(text = { Text("Apagar", color = Palette.Danger) }, onClick = { menu = false; onDelete() })
            }
        }
    }
}
