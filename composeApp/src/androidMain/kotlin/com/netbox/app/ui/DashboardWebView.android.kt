package com.netbox.app.ui.components

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun DashboardWebView(
    url: String,
    dark: Boolean,
    modifier: Modifier,
    onController: (WebViewController?) -> Unit,
) {
    val holder = remember { WebViewHolder() }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(if (dark) 0xFF111827.toInt() else 0xFFFFFFFF.toInt())
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                webViewClient = WebViewClient()
                webChromeClient = WebChromeClient()
                loadUrl(url)
                holder.lastUrl = url
                holder.webView = this
                onController(holder)
            }
        },
        update = { wv ->
            wv.setBackgroundColor(if (dark) 0xFF111827.toInt() else 0xFFFFFFFF.toInt())
            if (holder.lastUrl != url) {
                holder.lastUrl = url
                wv.loadUrl(url)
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

private class WebViewHolder : WebViewController {
    var webView: WebView? = null
    var lastUrl: String? = null

    override fun goBack(): Boolean {
        val wv = webView ?: return false
        if (!wv.canGoBack()) return false
        wv.goBack()
        return true
    }

    override fun evaluateJavascript(script: String, onResult: (String?) -> Unit) {
        webView?.evaluateJavascript(script, onResult)
    }

    override fun reload(url: String) {
        lastUrl = url
        webView?.loadUrl(url)
    }
}
