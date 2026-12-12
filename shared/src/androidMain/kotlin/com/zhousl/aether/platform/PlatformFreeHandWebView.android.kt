package com.zhousl.aether.platform

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.zhousl.aether.runtime.FreeHandEndpoint

@SuppressLint("SetJavaScriptEnabled") // Only the foreground loopback server hosts the UI.
@Composable
internal actual fun rememberFreeHandWebView(endpoint: FreeHandEndpoint): @Composable (Modifier) -> Unit {
    val context = LocalContext.current
    val page = remember(context, endpoint) {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame || endpoint.isLocalNavigation(request.url.toString())) return false
                    if (request.hasGesture()) openExternalHttps(context, request.url)
                    return true
                }
            }
            // No native JavaScript bridge, file access or Pi credentials.
            loadUrl(endpoint.url)
        }
    }
    DisposableEffect(page) {
        onDispose {
            page.stopLoading()
            page.destroy()
        }
    }
    return { modifier ->
        AndroidView(modifier = modifier, factory = { page })
    }
}

private fun openExternalHttps(context: Context, url: Uri) {
    if (url.scheme != "https" || url.host.isNullOrBlank() || url.userInfo != null) return
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
    }
}
