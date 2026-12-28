package com.zapretmobile.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.InetAddresses
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.zapretmobile.app.MainActivity
import com.zapretmobile.app.R
import com.zapretmobile.app.data.AppLogger
import com.zapretmobile.app.data.AppSettingsRepository
import com.zapretmobile.app.data.SplitTunnelMode
import com.zapretmobile.app.data.UserSettings
import com.zapretmobile.app.nativebridge.ByeDpiNative
import com.zapretmobile.app.nativebridge.HevTunnelNative
import com.zapretmobile.app.sync.FlowsealSyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.RandomAccessFile
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.Socket

class ZapretVpnService : VpnService() {

    companion object {
        private const val TAG = "VPN"
        const val CHANNEL_ID = "zapret_vpn_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_START = "com.zapretmobile.app.vpn.START"
        const val ACTION_STOP = "com.zapretmobile.app.vpn.STOP"
        const val ACTION_RESTART = "com.zapretmobile.app.vpn.RESTART"

        private const val SOCKS_HOST = "127.0.0.1"
        private const val SOCKS_PORT = 1080
        private const val TUN_MTU = 8500

        fun startIntent(context: Context): Intent =
            Intent(context, ZapretVpnService::class.java).apply { action = ACTION_START }

        fun stopIntent(context: Context): Intent =
            Intent(context, ZapretVpnService::class.java).apply { action = ACTION_STOP }

        fun restartIntent(context: Context): Intent =
            Intent(context, ZapretVpnService::class.java).apply { action = ACTION_RESTART }

        fun createNotificationChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()

    private lateinit var settingsRepo: AppSettingsRepository
    private lateinit var syncManager: FlowsealSyncManager

    @Volatile
    private var tunInterface: ParcelFileDescriptor? = null

    @Volatile
    private var byeDpiThread: Thread? = null

    @Volatile
    private var byeDpiExitCode: Int = 0

    private var monitorJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var hevLogFile: File? = null
    private var hevLogOffset: Long = 0L

    override fun onCreate() {
        super.onCreate()
        settingsRepo = AppSettingsRepository(applicationContext)
        syncManager = FlowsealSyncManager(applicationContext, settingsRepo)
        createNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                serviceScope.launch {
                    stopVpnInternal(stopService = true)
                }
                return START_NOT_STICKY
            }

            ACTION_RESTART -> {
                promoteForeground("Перезапуск туннеля...", "")
                serviceScope.launch {
                    stopVpnInternal(stopService = false)
                    startVpnInternal()
                }
                return START_STICKY
            }

            else -> {
                promoteForeground("Запуск DPI-туннеля...", "")
                serviceScope.launch {
                    startVpnInternal()
                }
                return START_STICKY
            }
        }
    }

    override fun onRevoke() {
        AppLogger.w(TAG, "Система отозвала права VPN (onRevoke), выполняем остановку")
        serviceScope.launch {
            stopVpnInternal(stopService = true)
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        runCatching { unregisterNetworkMonitor() }
        monitorJob?.cancel()
        runCatching { HevTunnelNative.TProxyStopService() }
        runCatching { tunInterface?.close() }
        tunInterface = null
        runCatching { ByeDpiNative.nativeStop() }
        runCatching { byeDpiThread?.join(1500) }
        byeDpiThread = null
        drainNativeLogs()
        if (VpnStateHolder.state.value.status != VpnStatus.ERROR) {
            VpnStateHolder.setStopped()
        }
        ZapretTileService.requestSync(this)
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun startVpnInternal() {
        lifecycleMutex.withLock {
            if (VpnStateHolder.state.value.status == VpnStatus.RUNNING) {
                AppLogger.i(TAG, "VPN уже запущен")
                return
            }

            try {
                // Ensure previous native resources are fully cleaned before start
                cleanupNativeResources()

                syncManager.ensureBundledListsExtracted()
                val settings = settingsRepo.getSnapshot()

                VpnStateHolder.setStarting(settings.activeStrategyTitle, settings.activeStrategyArgs)
                promoteForeground("Подключение...", settings.activeStrategyTitle)
                ZapretTileService.requestSync(this)

                // 1. Build ciadpi arguments and start native event loop in dedicated thread
                val args = ByeDpiArgsBuilder.buildVpnArgs(
                    listenHost = SOCKS_HOST,
                    listenPort = SOCKS_PORT,
                    settings = settings,
                    syncManager = syncManager,
                    debugLevel = 1
                )
                AppLogger.i(TAG, "Запуск ciadpi: ${args.joinToString(" ")}")

                byeDpiExitCode = 0
                val worker = Thread({
                    byeDpiExitCode = ByeDpiNative.nativeStart(args)
                }, "ciadpi-vpn-loop")
                byeDpiThread = worker
                worker.start()

                val socksReady = waitForLocalPort(SOCKS_HOST, SOCKS_PORT, timeoutMs = 3500L) {
                    !worker.isAlive
                }
                drainNativeLogs()

                if (!socksReady) {
                    val err = if (!worker.isAlive) {
                        "ciadpi завершился с ошибкой (код $byeDpiExitCode). Проверьте флаги стратегии."
                    } else {
                        "Таймаут запуска локального SOCKS5 ciadpi на $SOCKS_HOST:$SOCKS_PORT"
                    }
                    throw IllegalStateException(err)
                }
                AppLogger.i(TAG, "Локальный SOCKS5 ciadpi готов на $SOCKS_HOST:$SOCKS_PORT")

                // 2. Establish Android VpnService TUN interface
                val pfd = buildTunInterface(settings)
                    ?: throw IllegalStateException("VpnService.Builder.establish() вернул null (нет разрешения VPN)")
                tunInterface = pfd
                AppLogger.i(TAG, "TUN-интерфейс создан (fd=${pfd.fd}, MTU=$TUN_MTU, IPv6=${settings.enableIpv6}, DNS=${settings.dnsServer})")

                // 3. Write hev-socks5-tunnel YAML config and start native tunnel
                val logFile = File(cacheDir, "hev-tunnel.log")
                runCatching { logFile.writeText("") }
                hevLogFile = logFile
                hevLogOffset = 0L

                val configFile = File(cacheDir, "hev-socks5-tunnel.yml")
                val yaml = ByeDpiArgsBuilder.buildHevTunnelConfigYaml(
                    socksHost = SOCKS_HOST,
                    socksPort = SOCKS_PORT,
                    enableIpv6 = settings.enableIpv6,
                    logFilePath = logFile.absolutePath,
                    mtu = TUN_MTU
                )
                configFile.writeText(yaml, Charsets.UTF_8)

                val tunnelStarted = HevTunnelNative.TProxyStartService(configFile.absolutePath, pfd.fd)
                if (!tunnelStarted) {
                    throw IllegalStateException("Не удалось запустить hev-socks5-tunnel")
                }
                AppLogger.i(TAG, "hev-socks5-tunnel запущен, трафик маршрутизируется через ciadpi")

                // 4. Monitor active network transitions (Wi-Fi <-> Mobile)
                registerNetworkMonitor()

                // 5. Mark running and start stats + native log monitor loop
                VpnStateHolder.setRunning(settings.activeStrategyTitle, settings.activeStrategyArgs)
                promoteForeground("Подключено • ${settings.activeStrategyTitle}", "Локальный DPI-туннель активен")
                ZapretTileService.requestSync(this)

                startMonitorLoop(settings.activeStrategyTitle)
            } catch (e: Exception) {
                AppLogger.e(TAG, "Ошибка запуска VPN", e)
                cleanupNativeResources()
                VpnStateHolder.setError(e.message ?: "Неизвестная ошибка запуска VPN")
                ZapretTileService.requestSync(this)
                stopForegroundCompat()
                stopSelf()
            }
        }
    }

    private suspend fun stopVpnInternal(stopService: Boolean) {
        lifecycleMutex.withLock {
            if (VpnStateHolder.state.value.status == VpnStatus.STOPPED && !stopService) {
                return
            }
            AppLogger.i(TAG, "Остановка ZapretMobile VPN...")
            VpnStateHolder.setStopping()
            cleanupNativeResources()
            VpnStateHolder.setStopped()
            ZapretTileService.requestSync(this)
            if (stopService) {
                stopForegroundCompat()
                stopSelf()
            }
            AppLogger.i(TAG, "VPN полностью остановлен")
        }
    }

    private fun cleanupNativeResources() {
        unregisterNetworkMonitor()
        monitorJob?.cancel()
        monitorJob = null

        // Stop hev-socks5-tunnel first so it stops reading/writing TUN fd
        runCatching {
            if (HevTunnelNative.TProxyIsRunning()) {
                HevTunnelNative.TProxyStopService()
            } else {
                HevTunnelNative.TProxyStopService()
            }
        }.onFailure { AppLogger.w(TAG, "Ошибка остановки hev-socks5-tunnel: ${it.message}") }

        // Close TUN descriptor cleanly
        runCatching { tunInterface?.close() }
        tunInterface = null

        // Stop ciadpi cleanly and join its worker thread
        runCatching { ByeDpiNative.nativeStop() }
        val thread = byeDpiThread
        if (thread != null && thread.isAlive) {
            runCatching { thread.join(2500) }
        }
        byeDpiThread = null

        drainNativeLogs()
        tailHevTunnelLog()
    }

    private fun buildTunInterface(settings: UserSettings): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("ZapretMobile")
            .setMtu(TUN_MTU)
            .addAddress("198.18.0.1", 32)
            .addRoute("0.0.0.0", 0)

        if (settings.enableIpv6) {
            builder.addAddress("fc00::1", 128)
            builder.addRoute("::", 0)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        val dns = settings.dnsServer.trim()
        if (!dns.equals("auto", ignoreCase = true) && dns.isNotEmpty()) {
            require(InetAddresses.isNumericAddress(dns)) { "DNS должен быть IP-адресом или auto" }
            val address = InetAddresses.parseNumericAddress(dns)
            require(settings.enableIpv6 || address !is Inet6Address) {
                "Для DNS с адресом IPv6 включите IPv6 или выберите DNS сети"
            }
            builder.addDnsServer(address)
        }

        applySplitTunneling(builder, settings)

        val cm = getSystemService(ConnectivityManager::class.java)
        val activeNet = cm?.activeNetwork
        if (activeNet != null) {
            runCatching { builder.setUnderlyingNetworks(arrayOf(activeNet)) }
            runCatching { cm.getLinkProperties(activeNet) }.getOrNull()?.let { link ->
                val mode = when {
                    link.privateDnsServerName != null -> "строгий"
                    link.isPrivateDnsActive -> "автоматический"
                    else -> "неактивен"
                }
                AppLogger.i(TAG, "Персональный DNS исходной сети — $mode")
            }
        }

        return builder.establish()
    }

    private fun applySplitTunneling(builder: Builder, settings: UserSettings) {
        val selfPkg = packageName
        when (settings.splitTunnelMode) {
            SplitTunnelMode.ALL -> {
                // Always exclude ourselves so ciadpi/StrategyTester/Sync bypass the TUN loop
                runCatching { builder.addDisallowedApplication(selfPkg) }
            }

            SplitTunnelMode.DISALLOW_SELECTED -> {
                runCatching { builder.addDisallowedApplication(selfPkg) }
                var count = 0
                for (pkg in settings.selectedAppPackages) {
                    if (pkg == selfPkg) continue
                    runCatching {
                        builder.addDisallowedApplication(pkg)
                        count++
                    }
                }
                AppLogger.i(TAG, "Split-tunneling: исключено приложений: $count")
            }

            SplitTunnelMode.ALLOW_SELECTED -> {
                val allowed = settings.selectedAppPackages.filter { it != selfPkg }
                if (allowed.isEmpty()) {
                    AppLogger.w(TAG, "Режим «Только выбранные», но список пуст — включён режим для всех приложений")
                    runCatching { builder.addDisallowedApplication(selfPkg) }
                } else {
                    var count = 0
                    for (pkg in allowed) {
                        runCatching {
                            builder.addAllowedApplication(pkg)
                            count++
                        }
                    }
                    if (count == 0) {
                        AppLogger.w(TAG, "Выбранные пакеты не найдены — включён режим для всех приложений")
                        runCatching { builder.addDisallowedApplication(selfPkg) }
                    } else {
                        AppLogger.i(TAG, "Split-tunneling: только для $count выбранных приложений")
                    }
                }
            }
        }
    }

    private fun registerNetworkMonitor() {
        unregisterNetworkMonitor()
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runCatching {
                    setUnderlyingNetworks(arrayOf(network))
                    val caps = cm.getNetworkCapabilities(network)
                    val kind = when {
                        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
                        caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "Мобильная сеть"
                        caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
                        else -> "Сеть"
                    }
                    AppLogger.i(TAG, "Переключение базовой сети VPN -> $kind")
                }
            }

            override fun onLost(network: Network) {
                runCatching {
                    val active = cm.activeNetwork
                    if (active != null && active != network) {
                        setUnderlyingNetworks(arrayOf(active))
                    } else {
                        setUnderlyingNetworks(null)
                    }
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(request, cb) }
            .onFailure { AppLogger.w(TAG, "Не удалось зарегистрировать NetworkCallback: ${it.message}") }
    }

    private fun unregisterNetworkMonitor() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    private fun startMonitorLoop(strategyTitle: String) {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            var tick = 0
            while (isActive) {
                drainNativeLogs()
                tailHevTunnelLog()

                // Verify native threads are still alive
                val dpiAlive = byeDpiThread?.isAlive == true && ByeDpiNative.nativeIsRunning()
                val tunAlive = HevTunnelNative.TProxyIsRunning()

                if (!dpiAlive || !tunAlive) {
                    if (VpnStateHolder.state.value.status == VpnStatus.RUNNING) {
                        AppLogger.e(TAG, "Неожиданная остановка движка (ciadpi=$dpiAlive, tunnel=$tunAlive)")
                        stopVpnInternal(stopService = true)
                    }
                    break
                }

                runCatching {
                    val stats = HevTunnelNative.TProxyGetStats()
                    if (stats.size >= 4) {
                        VpnStateHolder.updateStats(
                            txPackets = stats[0],
                            txBytes = stats[1],
                            rxPackets = stats[2],
                            rxBytes = stats[3]
                        )
                        if (tick % 6 == 0) {
                            val sub = "↑ ${formatBytes(stats[1])}  ↓ ${formatBytes(stats[3])}"
                            updateNotification("Подключено • $strategyTitle", sub)
                        }
                    }
                }

                tick++
                delay(500)
            }
        }
    }

    private fun drainNativeLogs() {
        runCatching {
            val lines = ByeDpiNative.nativeDrainLogs()
            for (line in lines) {
                if (line != null) {
                    AppLogger.appendRawNative("CIADPI", line)
                }
            }
        }
    }

    private fun tailHevTunnelLog() {
        val f = hevLogFile ?: return
        if (!f.exists()) return
        runCatching {
            val len = f.length()
            if (len < hevLogOffset) hevLogOffset = 0L
            if (len == hevLogOffset) return
            RandomAccessFile(f, "r").use { raf ->
                raf.seek(hevLogOffset)
                val toRead = minOf(len - hevLogOffset, 16384L).toInt()
                val buf = ByteArray(toRead)
                val read = raf.read(buf)
                if (read > 0) {
                    hevLogOffset += read
                    val text = String(buf, 0, read, Charsets.UTF_8)
                    text.lineSequence().forEach { line ->
                        if (line.isNotBlank()) {
                            AppLogger.appendRawNative("TUNNEL", line)
                        }
                    }
                }
            }
        }
    }

    private suspend fun waitForLocalPort(
        host: String,
        port: Int,
        timeoutMs: Long,
        aborted: () -> Boolean
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (aborted()) return false
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(host, port), 150)
                    return true
                }
            } catch (_: Exception) {
                delay(60)
            }
        }
        return false
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vpn_notification)
            .setContentTitle(title)
            .setContentText(text.ifBlank { "Локальный no-root DPI-обход" })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPi)
            .addAction(
                R.drawable.ic_vpn_notification,
                getString(R.string.notification_action_stop),
                stopPi
            )
            .build()
    }

    private fun promoteForeground(title: String, text: String) {
        val notification = buildNotification(title, text)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(title, text))
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes Б"
            bytes < 1024L * 1024L -> String.format("%.1f КБ", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format("%.2f МБ", bytes / (1024.0 * 1024.0))
            else -> String.format("%.2f ГБ", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }
}
