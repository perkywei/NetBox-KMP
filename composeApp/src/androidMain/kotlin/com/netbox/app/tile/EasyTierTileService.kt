package com.netbox.app.tile

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.netbox.app.MainActivity
import com.netbox.app.R
import com.netbox.app.backend.AndroidLocalBackend
import com.netbox.app.vpn.NetBoxVpnService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class EasyTierTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var refreshJob: Job? = null
    private var busy = false

    override fun onTileAdded() { super.onTileAdded(); refreshTile() }
    override fun onStartListening() { super.onStartListening(); refreshTile() }
    override fun onStopListening() { refreshJob?.cancel(); refreshJob = null; super.onStopListening() }
    override fun onClick() {
        super.onClick()
        if (busy) return
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }
    override fun onDestroy() { refreshJob?.cancel(); scope.cancel(); super.onDestroy() }

    private fun openMainForVpnPerm() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun applyState(state: Int, subtitle: String) {
        qsTile?.let { t ->
            t.label = getString(R.string.tile_easytier_label)
            t.icon = Icon.createWithResource(this, R.drawable.ic_tile_easytier)
            t.state = state
            t.subtitle = subtitle
            t.updateTile()
        }
    }

    private fun refreshTile() {
        if (busy) return
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val s = AndroidLocalBackend.getEasyTierStatus(this@EasyTierTileService)
            when {
                !s.available -> applyState(Tile.STATE_UNAVAILABLE, "内核缺失")
                s.running -> applyState(Tile.STATE_ACTIVE, if (s.passiveMode) "远程管理" else "${s.activeCount} 个网络")
                else -> applyState(Tile.STATE_INACTIVE, "已停止")
            }
        }
    }

    private fun toggle() {
        if (busy) return
        refreshJob?.cancel()
        scope.launch {
            busy = true
            try {
                applyState(qsTile?.state ?: Tile.STATE_INACTIVE, "切换中…")
                val s = AndroidLocalBackend.getEasyTierStatus(this@EasyTierTileService)
                if (!s.available) { applyState(Tile.STATE_UNAVAILABLE, "内核缺失"); return@launch }
                if (!s.running && !NetBoxVpnService.runtimeRunning && VpnService.prepare(this@EasyTierTileService) != null) {
                    applyState(Tile.STATE_INACTIVE, "请先授权 VPN")
                    openMainForVpnPerm()
                    return@launch
                }
                val action = if (s.running) "stop" else "start"
                AndroidLocalBackend.easytierAction(this@EasyTierTileService, action)
                delay(300)
                val u = AndroidLocalBackend.getEasyTierStatus(this@EasyTierTileService)
                when {
                    !u.available -> applyState(Tile.STATE_UNAVAILABLE, "内核缺失")
                    u.running -> applyState(Tile.STATE_ACTIVE, if (u.passiveMode) "远程管理" else "${u.activeCount} 个网络")
                    else -> applyState(Tile.STATE_INACTIVE, "已停止")
                }
            } finally { busy = false }
        }
    }
}
