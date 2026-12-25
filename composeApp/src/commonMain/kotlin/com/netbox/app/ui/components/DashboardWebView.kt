package com.netbox.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

interface WebViewController {
    fun goBack(): Boolean
    fun evaluateJavascript(script: String, onResult: (String?) -> Unit = {})
    fun reload(url: String)
}

/** Platform WebView hosting the Mihomo Zashboard panel. */
@Composable
expect fun DashboardWebView(
    url: String,
    dark: Boolean,
    modifier: Modifier,
    onController: (WebViewController?) -> Unit,
)
