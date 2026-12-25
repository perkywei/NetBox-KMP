package com.netbox.app.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val appCtx = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching {
                    val settings = com.netbox.app.backend.AndroidLocalBackend.loadMihomoSettings(appCtx)
                    val etSettings = com.netbox.app.backend.AndroidLocalBackend.loadEasyTierSettings(appCtx)
                    if (etSettings.autoStart) {
                        com.netbox.app.backend.AndroidLocalBackend.easytierAction(appCtx, "start")
                    }
                    if (settings.bootAutoStart) {
                        com.netbox.app.backend.AndroidLocalBackend.mihomoAction(appCtx, "start")
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
