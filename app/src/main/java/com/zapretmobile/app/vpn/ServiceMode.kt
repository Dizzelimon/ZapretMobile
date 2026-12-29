package com.zapretmobile.app.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.zapretmobile.app.data.AppLogger

/** Read synchronously before a tile or a boot receiver decides which service to start. */
object ServiceMode {
    private fun prefs(context: Context) = context.getSharedPreferences("service_mode", Context.MODE_PRIVATE)

    fun proxy(context: Context): Boolean = prefs(context).getBoolean("proxy", context.packageName.endsWith(".video"))
    fun atBoot(context: Context): Boolean = proxy(context) && prefs(context).getBoolean("boot", false)

    // Accessed on the main thread. Both services use the same native instance.
    private var owner: Any? = null
    fun claim(service: Any): Boolean {
        if (owner != null && owner !== service) return false
        owner = service
        return true
    }

    fun release(service: Any) {
        if (owner === service) owner = null
    }

    fun select(context: Context, proxy: Boolean): Boolean {
        if (owner != null || VpnStateHolder.state.value.status !in listOf(VpnStatus.STOPPED, VpnStatus.ERROR)) return false
        prefs(context).edit().putBoolean("proxy", proxy).apply {
            if (!proxy) remove("boot")
        }.apply()
        VpnStateHolder.setStopped()
        return true
    }

    fun setBoot(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("boot", enabled && proxy(context)).apply()
    }

    fun command(context: Context, action: String) = Intent(context,
        if (proxy(context)) LocalProxyService::class.java else ZapretVpnService::class.java
    ).setAction(action)
}

class ProxyBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || !ServiceMode.atBoot(context)) return
        try {
            ContextCompat.startForegroundService(context, ServiceMode.command(context, ZapretVpnService.ACTION_START))
        } catch (e: RuntimeException) {
            AppLogger.e("PROXY", "Android не разрешил автозапуск", e)
            VpnStateHolder.setError("Автозапуск недоступен. Запустите службу вручную.")
        }
    }
}
