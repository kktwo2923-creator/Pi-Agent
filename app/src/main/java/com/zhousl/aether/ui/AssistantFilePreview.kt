package com.zhousl.aether.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zhousl.aether.AetherAppRuntime
import com.zhousl.aether.R
import com.zhousl.aether.data.LocalRuntimeId
import com.zhousl.aether.ui.theme.AetherBackground
import com.zhousl.aether.ui.theme.AetherOnSurface
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val PreviewLimit = 64 * 1024 * 1024
private const val TextLimit = 2_000_000

private sealed interface DeliveryPreview {
    data object Loading : DeliveryPreview
    data class Notice(val message: Int) : DeliveryPreview
    data class Ready(val file: File, val kind: AlpinePreviewKind, val text: String?, val assets: File?) : DeliveryPreview
}

// Only the private snapshot is ever handed to FileProvider. Never clean up a workspace directory.
private suspend fun stageDelivery(runtime: AetherAppRuntime, path: String, directory: File): DeliveryPreview {
    val file = File(directory, path.substringAfterLast('/'))
    check(directory.mkdirs())
    val source = if (path.startsWith("/workspace/")) {
        val host = runtime.alpineRuntime.resolveWorkspaceHostPath(path)?.hostFile
        check(host != null && host.isFile && host.canRead())
        if (host.length() > PreviewLimit) return DeliveryPreview.Notice(R.string.attachment_preview_too_large)
        host.inputStream().buffered().use { input ->
            file.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > PreviewLimit) return DeliveryPreview.Notice(R.string.attachment_preview_too_large)
                    output.write(buffer, 0, count)
                }
            }
        }
        host
    } else {
        val payload = runtime.runtimeWorkspaceFileBridge.readWorkspaceFile(
            path = path, workingDirectory = path.substringBeforeLast('/'),
            defaultRuntimeId = LocalRuntimeId.Termux, byteLimit = 12 * 1024 * 1024,
        ).getOrThrow()
        file.writeBytes(payload.bytes)
        null
    }
    val kind = alpinePreviewKind(file.name, file.inputStream().use { stream ->
        val buf = ByteArray(4096)
        buf.copyOf(stream.read(buf).coerceAtLeast(0))
    })
    if (kind != AlpinePreviewKind.Text) return DeliveryPreview.Ready(file, kind, null, null)
    if (file.length() > TextLimit) return DeliveryPreview.Notice(R.string.attachment_preview_too_large)
    val text = runCatching { file.readBytes().decodeToString(throwOnInvalidSequence = true) }.getOrNull()
        ?.removePrefix("\uFEFF")?.takeUnless { content -> content.any { it < ' ' && it !in "\r\n\t\u000C" } }
    return DeliveryPreview.Ready(file, if (text == null) AlpinePreviewKind.External else kind, text, source?.parentFile)
}

@Composable
internal fun AssistantFilePreview(path: String, runtime: AetherAppRuntime, onClose: () -> Unit, onSave: () -> Unit) {
    val context = LocalContext.current
    val name = path.substringAfterLast('/')
    var attempt by remember(path) { mutableIntStateOf(0) }
    var sourceMode by remember(path) { mutableStateOf(false) }
    val result by produceState<DeliveryPreview>(DeliveryPreview.Loading, path, attempt) {
        value = DeliveryPreview.Loading
        val dir = File(context.cacheDir, "assistant-local-open/delivery-${UUID.randomUUID()}")
        try {
            value = withContext(Dispatchers.IO) { stageDelivery(runtime, path, dir) }
            kotlinx.coroutines.awaitCancellation()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            value = DeliveryPreview.Notice(R.string.delivery_failed)
        } finally {
            dir.deleteRecursively()
        }
    }
    val ready = result as? DeliveryPreview.Ready
    val formatted = ready?.text != null && name.substringAfterLast('.').lowercase() in setOf("htm", "html", "md", "markdown", "csv", "tsv")
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = AetherBackground, contentColor = AetherOnSurface) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.common_back)) }
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (ready != null) IconButton(onClick = {
                        runCatching { openAlpineFileWithOtherApp(context, ready.file) }.onFailure {
                            Toast.makeText(context, R.string.delivery_no_app, Toast.LENGTH_SHORT).show()
                        }
                    }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.delivery_open)) }
                    IconButton(onClick = onSave) { Icon(Icons.Rounded.Download, stringResource(R.string.common_save)) }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(path, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (formatted) TextButton(onClick = { sourceMode = !sourceMode }) {
                        Text(stringResource(if (sourceMode) R.string.delivery_preview else R.string.delivery_source))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    when (val state = result) {
                        DeliveryPreview.Loading -> CircularProgressIndicator()
                        is DeliveryPreview.Notice -> Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(state.message))
                            if (state.message == R.string.delivery_failed) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.common_retry)) }
                            else TextButton(onClick = onSave) { Text(stringResource(R.string.common_save)) }
                        }
                        is DeliveryPreview.Ready -> when (state.kind) {
                            AlpinePreviewKind.Pdf -> AlpinePdfPreview(state.file)
                            AlpinePreviewKind.Image -> AlpineImagePreview(state.file)
                            AlpinePreviewKind.Media -> AlpineMediaPreview(state.file)
                            AlpinePreviewKind.Text -> DeliveryText(state, sourceMode, path)
                            AlpinePreviewKind.External -> Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.attachment_file_preview_unavailable))
                                TextButton(onClick = onSave) { Text(stringResource(R.string.common_save)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeliveryText(state: DeliveryPreview.Ready, sourceMode: Boolean, path: String) {
    val text = state.text.orEmpty()
    val ext = state.file.extension.lowercase()
    when {
        text.isEmpty() -> Text(stringResource(R.string.delivery_empty))
        !sourceMode && ext in setOf("html", "htm") -> DeliveryHtml(state.file, state.assets)
        !sourceMode && ext in setOf("md", "markdown") && text.length <= 100_000 -> SelectionContainer {
            MarkdownContent(markdown = text, workspaceDirectory = path.substringBeforeLast('/'),
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp))
        }
        !sourceMode && ext in setOf("csv", "tsv") -> DeliveryTable(text, if (ext == "csv") ',' else '\t')
        else -> {
            val chunks = remember(text) { text.chunked(4096) }
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                    items(chunks.size) { index ->
                        Text(chunks[index], fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeliveryTable(text: String, delimiter: Char) {
    val table by produceState<DeliveryRows?>(null, text, delimiter) {
        value = withContext(Dispatchers.Default) { deliveryRows(text, delimiter) }
    }
    val data = table
    if (data == null) { CircularProgressIndicator(); return }
    val columns = data.rows.maxOfOrNull { it.size } ?: 1
    Column(Modifier.fillMaxSize()) {
        if (data.truncated) Text(stringResource(R.string.delivery_table_limit), Modifier.padding(12.dp))
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            LazyColumn(Modifier.width((columns * 156).dp).fillMaxHeight()) {
                items(data.rows.size) { index ->
                    Row {
                        data.rows[index].forEach { cell ->
                            Text(cell, Modifier.width(156.dp).padding(10.dp), maxLines = 5, overflow = TextOverflow.Ellipsis,
                                style = if (index == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
