package com.zhousl.aether.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.zhousl.aether.shared.resources.*
import com.zhousl.aether.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** Collect a snapshot only on tap. A streaming token must never trigger a history scan. */
@Composable
fun ChatDeliveryShelf(
    sessionKey: String,
    workspace: String,
    otherWorkspace: String? = null,
    repliesNewestFirst: () -> List<String>,
    onPreview: (String) -> Unit,
    engineSelector: @Composable () -> Unit,
) {
    var snapshot by remember(sessionKey, workspace, otherWorkspace) { mutableStateOf<List<String>?>(null) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { engineSelector() }
        IconButton(
            onClick = { snapshot = repliesNewestFirst() },
            modifier = Modifier.size(48.dp).testTag("chat-deliveries"),
        ) {
            Icon(Icons.Rounded.FolderOpen, stringResource(Res.string.shelf_title),
                Modifier.background(AetherSurfaceHigh, CircleShape).padding(9.dp).size(21.dp), tint = AetherOnSurface)
        }
    }
    val replies = snapshot ?: return
    val index by produceState<ChatDeliveries?>(null, replies, workspace, otherWorkspace) {
        value = withContext(Dispatchers.Default) { chatDeliveries(replies, workspace, otherWorkspace) }
    }
    Dialog(onDismissRequest = { snapshot = null }) {
        DeliveryPanel(index, onClose = { snapshot = null }) { path ->
            snapshot = null
            onPreview(path)
        }
    }
}

@Composable
private fun DeliveryPanel(index: ChatDeliveries?, onClose: () -> Unit, onOpen: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val visible = remember(index, query) { index?.files?.filter { it.matches(query) }.orEmpty() }
    Surface(
        modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().safeDrawingPadding().imePadding(),
        shape = RoundedCornerShape(24.dp), color = AetherSurface, contentColor = AetherOnSurface,
    ) {
        Column(Modifier.heightIn(max = 580.dp).padding(vertical = 8.dp)) {
            Row(Modifier.padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.shelf_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(LucideIcons.X, stringResource(Res.string.common_close))
                }
            }
            if (index == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(20.dp))
                return@Column
            }
            if (index.files.isNotEmpty()) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it.take(160) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(16.dp),
                    leadingIcon = { Icon(LucideIcons.Search, null) },
                    placeholder = { Text(stringResource(Res.string.shelf_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                if (index.limited) item {
                    Text(stringResource(Res.string.shelf_limit), Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = AetherOnSurfaceVariant)
                }
                if (visible.isEmpty()) item {
                    Text(stringResource(if (index.files.isEmpty()) Res.string.shelf_empty else Res.string.shelf_no_results),
                        Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium)
                }
                items(visible, key = { it.path }) { file ->
                    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clickable(role = Role.Button) { onOpen(file.path) }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val directory = file.path.substringBeforeLast('/')
                        val caption = if (file.label.isBlank() || file.label == file.name) directory else "${file.label} · $directory"
                        Text(caption, style = MaterialTheme.typography.bodySmall, color = AetherOnSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
