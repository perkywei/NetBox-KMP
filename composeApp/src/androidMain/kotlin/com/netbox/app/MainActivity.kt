package com.netbox.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.netbox.app.common.AndroidPlatformBridge
import com.netbox.app.common.registerAndroidPlatformBridge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AndroidPlatformBridge().also { bridge ->
            registerAndroidPlatformBridge(bridge)
            bridge.attach(this)
        }
        setContent {
            NetBoxApp()
        }
    }
}
