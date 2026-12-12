package com.zhousl.aether.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.zhousl.aether.runtime.FreeHandEndpoint

/** Deliberately does not install Pi Agent's extension JavaScript interface. */
@Composable
internal expect fun rememberFreeHandWebView(endpoint: FreeHandEndpoint): @Composable (Modifier) -> Unit
