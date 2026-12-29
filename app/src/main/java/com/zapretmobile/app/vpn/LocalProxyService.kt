package com.zapretmobile.app.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.zapretmobile.app.MainActivity
import com.zapretmobile.app.R
import com.zapretmobile.app.ZapretApp
import com.zapretmobile.app.data.AppLogger
import com.zapretmobile.app.nativebridge.ByeDpiNative
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.thread

/** Standalone foreground service. No VPN consent, virtual interface or route changes. */
class LocalProxyService : Service() {
    companion object {
        private const val CHANNEL = "local_proxy"
        private const val NOTIFICATION = 1002
        private const val BACKEND = 1081
        private val count = MutableStateFlow(0L)
        val connections = count.asStateFlow()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: Job? = null
    private var owner = false
    private var stopping = false
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!ServiceMode.proxy(this) || !ServiceMode.claim(this)) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        owner = true
        val stop = intent?.action == ZapretVpnService.ACTION_STOP
        if (!stop && !stopping && session?.isActive == true &&
            intent?.action != ZapretVpnService.ACTION_RESTART) return START_STICKY
        stopping = stop
        if (stop) {
            VpnStateHolder.setStopping()
        } else {
            showNotification("Запуск локального прокси…")
            VpnStateHolder.setStarting("Служба", "")
        }
        ZapretTileService.requestSync(this)
        val previous = session
        session = scope.launch {
            // A restart cannot overtake the old listener's shutdown.
            withContext(NonCancellable) { previous?.cancelAndJoin() }
            ensureActive()
            count.value = 0
            if (stop) {
                VpnStateHolder.setStopped()
            } else {
                try {
                    runProxy()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    ensureActive()
                    AppLogger.e("PROXY", "Служба остановлена", e)
                    VpnStateHolder.setError(e.message ?: "Не удалось запустить локальный прокси")
                }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return if (stop) START_NOT_STICKY else START_STICKY
    }

    private suspend fun runProxy() {
        val app = application as ZapretApp
        val settings = withContext(Dispatchers.IO) {
            app.syncManager.ensureBundledListsExtracted()
            app.settingsRepo.getSnapshot().copy(useCustomArgs = false)
        }
        val args = withContext(Dispatchers.IO) {
            ByeDpiArgsBuilder.buildProxyArgs(BACKEND, settings, app.syncManager)
        }
        AppLogger.resetVideo(settings.videoProfile)
        val gateway = LoopbackProxy(BACKEND, settings.enableIpv6)
        var worker: Thread? = null
        try {
            worker = thread(name = "ciadpi-service") {
                runCatching { ByeDpiNative.nativeStart(args) }
                    .onFailure { AppLogger.e("PROXY", "Не удалось загрузить ядро", it) }
            }
            withTimeoutOrNull(4000) {
                while (worker.isAlive && !ByeDpiNative.nativeIsRunning()) delay(25)
                true
            } ?: error("Превышено время запуска ядра")
            check(worker.isAlive && ByeDpiNative.nativeIsRunning()) {
                "Ядро не запустилось. Проверьте порт $BACKEND и стратегию."
            }
            withContext(Dispatchers.IO) {
                try { gateway.start() } catch (_: java.net.BindException) {
                    error("Порт ${LoopbackProxy.PORT} занят. Остановите другой прокси.")
                }
            }
            VpnStateHolder.setRunning(settings.activeStrategyTitle, settings.activeStrategyArgs)
            showNotification("Прокси на ${LoopbackProxy.HOST}:${LoopbackProxy.PORT} • без VPN")
            AppLogger.i("PROXY", "Локальный HTTP-прокси запущен. VPN выключен.")
            ZapretTileService.requestSync(this)
            while (worker.isAlive && gateway.isAlive) {
                count.value = gateway.connections.get()
                withContext(Dispatchers.IO) { drain() }
                delay(500)
            }
            error("Прокси неожиданно завершил работу")
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { gateway.close() }
                // A stop can race the initial native parse, before listen() is ready.
                worker?.let {
                    while (it.isAlive) {
                        runCatching { ByeDpiNative.nativeStop() }
                        it.join(100)
                    }
                }
                runCatching { drain() }
                AppLogger.i("PROXY", "Локальный прокси остановлен")
            }
        }
    }

    private fun drain() {
        ByeDpiNative.nativeDrainLogs().forEach { AppLogger.appendRawNative("CIADPI", it) }
    }

    private fun showNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Локальный прокси", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, LocalProxyService::class.java)
            .setAction(ZapretVpnService.ACTION_STOP), flags)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_vpn_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(open).addAction(0, "Остановить", stop).build()
        ServiceCompat.startForeground(this, NOTIFICATION, notification,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
    }

    override fun onDestroy() {
        scope.cancel()
        if (owner) {
            val current = session
            CoroutineScope(Dispatchers.Main.immediate).launch {
                current?.join()
                count.value = 0
                if (VpnStateHolder.state.value.status != VpnStatus.ERROR) VpnStateHolder.setStopped()
                ServiceMode.release(this@LocalProxyService)
                ZapretTileService.requestSync(this@LocalProxyService)
            }
        }
        super.onDestroy()
    }
}
