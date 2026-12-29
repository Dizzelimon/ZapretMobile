package com.zapretmobile.app.vpn

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.zapretmobile.app.MainActivity

class ZapretTileService : TileService() {

    companion object {
        const val EXTRA_AUTO_START_VPN = "extra_auto_start_vpn"

        fun requestSync(context: Context) {
            runCatching {
                requestListeningState(context, ComponentName(context, ZapretTileService::class.java))
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        val current = VpnStateHolder.state.value
        if (current.status == VpnStatus.RUNNING || current.status == VpnStatus.STARTING) {
            startService(ServiceMode.command(this, ZapretVpnService.ACTION_STOP))
            syncTileUi()
            return
        }

        if (current.status == VpnStatus.STOPPING) return
        if (ServiceMode.proxy(this)) {
            runCatching { ContextCompat.startForegroundService(this, ServiceMode.command(this, ZapretVpnService.ACTION_START)) }
                .onFailure { VpnStateHolder.setError("Запустите службу из приложения") }
            syncTileUi()
            return
        }
        // Check whether user already granted Android VpnService consent
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent == null) {
            ContextCompat.startForegroundService(this, ZapretVpnService.startIntent(this))
            syncTileUi()
        } else {
            // Need interactive VPN consent dialog in MainActivity
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_AUTO_START_VPN, true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    2001,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
        }
    }

    private fun syncTileUi() {
        val tile = qsTile ?: return
        val state = VpnStateHolder.state.value
        when (state.status) {
            VpnStatus.RUNNING -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = if (ServiceMode.proxy(this)) "Прокси • 8080" else "VPN"
            }
            VpnStatus.STARTING, VpnStatus.STOPPING -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = if (state.status == VpnStatus.STARTING) "Запуск..." else "Остановка..."
            }
            VpnStatus.STOPPED, VpnStatus.ERROR -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = if (ServiceMode.proxy(this)) "Служба выключена" else "VPN выключен"
            }
        }
        tile.updateTile()
    }
}
