@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.zhousl.aether.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.interop.UIKitView
import com.zhousl.aether.runtime.FreeHandEndpoint
import com.zhousl.aether.ui.LocalPlatformServices
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationTypeLinkActivated
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject

@Composable
internal actual fun rememberFreeHandWebView(endpoint: FreeHandEndpoint): @Composable (Modifier) -> Unit {
    val services = LocalPlatformServices.current ?: NoOpPlatformServices
    val navigation = remember(endpoint, services) { FreeHandNavigation(endpoint, services) }
    val page = remember(endpoint, navigation) {
        WKWebView(CGRectMake(0.0, 0.0, 0.0, 0.0), WKWebViewConfiguration().apply {
            websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
        }).apply {
            navigationDelegate = navigation
            NSURL.URLWithString(endpoint.url)?.let { loadRequest(NSURLRequest(it)) }
        }
    }
    DisposableEffect(page) {
        onDispose {
            page.stopLoading()
            page.navigationDelegate = null
        }
    }
    return { modifier -> UIKitView(modifier = modifier, factory = { page }) }
}

private class FreeHandNavigation(
    private val endpoint: FreeHandEndpoint,
    private val services: PlatformServices,
) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val target = decidePolicyForNavigationAction.targetFrame
        val url = decidePolicyForNavigationAction.request.URL
        val address = url?.absoluteString.orEmpty()
        if (target?.mainFrame == false || endpoint.isLocalNavigation(address)) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            return
        }
        decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        if (decidePolicyForNavigationAction.navigationType == WKNavigationTypeLinkActivated &&
            url?.scheme == "https" && !url.host.isNullOrBlank() && url.user == null && url.password == null
        ) {
            services.openUrl(address)
        }
    }
}
