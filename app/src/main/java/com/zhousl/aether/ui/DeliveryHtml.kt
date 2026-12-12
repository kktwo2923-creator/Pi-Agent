package com.zhousl.aether.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID

private val assetTypes = mapOf(
    "css" to "text/css", "js" to "text/javascript", "mjs" to "text/javascript", "json" to "application/json",
    "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif",
    "webp" to "image/webp", "svg" to "image/svg+xml", "avif" to "image/avif", "ico" to "image/x-icon",
    "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf", "otf" to "font/otf",
    "mp4" to "video/mp4", "webm" to "video/webm", "mp3" to "audio/mpeg", "wav" to "audio/wav",
)

/** An isolated document origin. The preview never gets a native bridge or a file:// URL. */
private class DeliveryClient(private val page: File, private val assets: File?) : WebViewClient() {
    private val host = "${UUID.randomUUID()}.invalid"
    val url = "https://$host/${Uri.encode(page.name)}"
    private val policy = "sandbox allow-scripts; default-src 'none'; base-uri 'none'; form-action 'none'; " +
        "script-src 'unsafe-inline' https://$host; style-src 'unsafe-inline' https://$host; " +
        "img-src data: blob: https://$host; font-src data: https://$host; media-src blob: https://$host; connect-src https://$host"

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
        val uri = request.url
        fun blocked() = WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        if (uri.scheme != "https" || uri.authority != host || request.method != "GET") return blocked()
        val relative = uri.path?.removePrefix("/") ?: return blocked()
        val source: File
        val type: String
        if (request.isForMainFrame) {
            if (relative != page.name) return blocked()
            source = page
            type = "text/html"
        } else {
            val root = assets ?: return blocked()
            if (!isDeliveryAssetPath(relative)) return blocked()
            type = assetTypes[relative.substringAfterLast('.').lowercase()] ?: return blocked()
            source = File(root, relative)
        }
        return try {
            if (source.canonicalFile != source || !source.isFile || source.length() > 30_000_000L) return blocked()
            WebResourceResponse(type, if (type.startsWith("text/")) "UTF-8" else null, 200, "OK", mapOf(
                "Content-Security-Policy" to policy, "Cache-Control" to "no-store",
                "Referrer-Policy" to "no-referrer", "Access-Control-Allow-Origin" to "*",
                "X-Content-Type-Options" to "nosniff",
            ), source.inputStream())
        } catch (_: Exception) { blocked() }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun DeliveryHtml(page: File, assets: File?) {
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
        WebView(context).apply {
            val client = DeliveryClient(page, assets)
            webViewClient = client
            settings.allowContentAccess = false
            settings.allowFileAccess = false
            settings.blockNetworkLoads = true
            settings.javaScriptEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            loadUrl(client.url)
        }
    }, onRelease = { it.stopLoading(); it.destroy() })
}
