package com.netbox.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.interop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.UIKit.UIColor
import platform.WebKit.WKWebView

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun DashboardWebView(
    url: String,
    dark: Boolean,
    modifier: Modifier,
    onController: (WebViewController?) -> Unit,
) {
    val holder = remember { IosWebViewHolder() }
    UIKitView(
        modifier = modifier,
        factory = {
            val wv = WKWebView()
            wv.backgroundColor = if (dark) UIColor.colorWithRed(0.067, green = 0.094, blue = 0.153, alpha = 1.0)
            else UIColor.whiteColor
            NSURL(string = url)?.let { wv.loadRequest(NSURLRequest.requestWithURL(it)) }
            holder.lastUrl = url
            holder.webView = wv
            onController(holder)
            wv
        },
        update = { wv ->
            wv.backgroundColor = if (dark) UIColor.colorWithRed(0.067, green = 0.094, blue = 0.153, alpha = 1.0)
            else UIColor.whiteColor
            if (holder.lastUrl != url) {
                holder.lastUrl = url
                NSURL(string = url)?.let { wv.loadRequest(NSURLRequest.requestWithURL(it)) }
            }
        },
    )
    DisposableEffect(Unit) {
        onDispose {
            holder.webView = null
            onController(null)
        }
    }
}

private class IosWebViewHolder : WebViewController {
    var webView: WKWebView? = null
    var lastUrl: String? = null

    override fun goBack(): Boolean {
        val wv = webView ?: return false
        if (!wv.canGoBack) return false
        wv.goBack()
        return true
    }

    override fun evaluateJavascript(script: String, onResult: (String?) -> Unit) {
        webView?.evaluateJavaScript(script) { result, _ -> onResult(result?.toString()) }
    }

    override fun reload(url: String) {
        lastUrl = url
        NSURL(string = url)?.let { webView?.loadRequest(NSURLRequest.requestWithURL(it)) }
    }
}
