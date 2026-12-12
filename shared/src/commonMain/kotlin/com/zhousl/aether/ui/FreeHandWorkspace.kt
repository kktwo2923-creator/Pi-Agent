package com.zhousl.aether.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zhousl.aether.platform.rememberFreeHandWebView
import com.zhousl.aether.runtime.FreeHandStartFailure
import com.zhousl.aether.runtime.FreeHandWorkspace
import com.zhousl.aether.runtime.FreeHandWorkspaceState
import com.zhousl.aether.shared.resources.Res
import com.zhousl.aether.shared.resources.freehand_workspace_name
import com.zhousl.aether.shared.resources.freehand_workspace_not_ready
import com.zhousl.aether.shared.resources.freehand_workspace_prepare
import com.zhousl.aether.shared.resources.freehand_workspace_retry
import com.zhousl.aether.shared.resources.freehand_workspace_return_pi
import com.zhousl.aether.shared.resources.freehand_workspace_start
import com.zhousl.aether.shared.resources.freehand_workspace_start_failed
import com.zhousl.aether.shared.resources.freehand_workspace_timed_out
import com.zhousl.aether.ui.theme.AetherOnSurface
import com.zhousl.aether.ui.theme.AetherOnSurfaceVariant
import com.zhousl.aether.ui.theme.AetherOutlineSoft
import com.zhousl.aether.ui.theme.AetherSurface
import org.jetbrains.compose.resources.stringResource

/** Kept outside the Pi navigation subtree, so going back never resets its draft or list. */
@Composable
fun FreeHandWorkspaceHost(
    workspace: FreeHandWorkspace,
    visible: Boolean,
    onReturnToPi: () -> Unit,
) {
    val state = workspace.state.collectAsState().value
    LaunchedEffect(workspace, visible) {
        if (visible && state == FreeHandWorkspaceState.Idle) workspace.start()
    }
    // Keep the live page (drafts, attachments, scroll, login) while Pi is in front.
    val endpoint = (state as? FreeHandWorkspaceState.Ready)?.endpoint
    val webView = endpoint?.let { rememberFreeHandWebView(it) }
    if (!visible) return

    Dialog(
        onDismissRequest = onReturnToPi,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().testTag("freehand-workspace"),
            color = AetherSurface,
            contentColor = AetherOnSurface,
        ) {
            Column(
                Modifier.fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .imePadding(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onReturnToPi, modifier = Modifier.heightIn(min = 48.dp).testTag("freehand-return-to-pi")) {
                        Text(stringResource(Res.string.freehand_workspace_return_pi))
                    }
                    Text(
                        text = stringResource(Res.string.freehand_workspace_name),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                }
                HorizontalDivider(color = AetherOutlineSoft)
                if (webView != null) {
                    webView(Modifier.weight(1f).fillMaxWidth())
                } else {
                    val current = state
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(
                            modifier = Modifier.widthIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val label = when (current) {
                                FreeHandWorkspaceState.Idle, FreeHandWorkspaceState.Starting -> Res.string.freehand_workspace_start
                                FreeHandWorkspaceState.Preparing -> Res.string.freehand_workspace_prepare
                                is FreeHandWorkspaceState.Failed -> when (current.reason) {
                                    FreeHandStartFailure.AlpineNotReady -> Res.string.freehand_workspace_not_ready
                                    FreeHandStartFailure.TimedOut -> Res.string.freehand_workspace_timed_out
                                    FreeHandStartFailure.StartupFailed, FreeHandStartFailure.Exited -> Res.string.freehand_workspace_start_failed
                                }
                                is FreeHandWorkspaceState.Ready -> error("Already presented above")
                            }
                            if (current !is FreeHandWorkspaceState.Failed) {
                                CircularProgressIndicator()
                            }
                            Text(stringResource(label), color = AetherOnSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            if (current is FreeHandWorkspaceState.Failed) {
                                Button(onClick = workspace::start, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(stringResource(Res.string.freehand_workspace_retry))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FreeHandWorkspaceEntry(onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("open-freehand"),
    ) {
        Text(stringResource(Res.string.freehand_workspace_name), modifier = Modifier.fillMaxWidth())
    }
}
