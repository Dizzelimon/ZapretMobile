package com.zapretmobile.app.tester

import com.zapretmobile.app.data.AppLogger
import com.zapretmobile.app.data.UserSettings
import com.zapretmobile.app.data.VideoProfiles
import com.zapretmobile.app.sync.FlowsealSyncManager
import com.zapretmobile.app.data.StrategyPresets
import com.zapretmobile.app.nativebridge.ByeDpiTesterNative
import com.zapretmobile.app.vpn.ByeDpiArgsBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

data class DomainProbeResult(
    val domain: String,
    val success: Boolean,
    val latencyMs: Long,
    val detail: String
)

data class StrategyTestResult(
    val presetId: String,
    val name: String,
    val args: String,
    val isCustom: Boolean,
    val successCount: Int,
    val totalCount: Int,
    val avgLatencyMs: Long,
    val domainResults: List<DomainProbeResult>,
    val videoOnly: Boolean = false
) {
    val successPercent: Int
        get() = if (totalCount == 0) 0 else ((successCount * 100.0) / totalCount).toInt()
}

data class StrategyTestState(
    val isRunning: Boolean = false,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    val currentStrategyName: String = "",
    val testedDomains: List<String> = emptyList(),
    val results: List<StrategyTestResult> = emptyList(),
    val statusMessage: String = ""
)

/**
 * Automatic DPI strategy prober.
 * Launches an isolated ciadpi instance (libbyedpi_tester.so) on a temporary local port
 * for each preset without disturbing the active VPN service, and performs real TLS+HTTP
 * handshakes through SOCKS5 against Flowseal / user test domains.
 */
class StrategyTester(
    private val syncManager: FlowsealSyncManager,
    private val networkId: () -> Long?
) {
    companion object {
        private const val TAG = "TESTER"
        private const val LOCAL_HOST = "127.0.0.1"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(StrategyTestState())
    val state: StateFlow<StrategyTestState> = _state.asStateFlow()

    fun startTest(
        domains: List<String>,
        settings: UserSettings,
        playbackUrl: String = "",
        recentServers: Boolean = false
    ) {
        if (_state.value.isRunning || activeJob?.isCompleted == false) return

        val media = SocksProbe.playback(playbackUrl)
        if (playbackUrl.isNotBlank() && media == null) {
            _state.value = StrategyTestState(statusMessage = "Нужна полная HTTPS-ссылка на /videoplayback с узла *.googlevideo.com")
            return
        }
        val servers = if (recentServers) VideoServerProbe.recent(AppLogger.videoHosts()) else emptyList()
        if (recentServers && servers.isEmpty()) {
            _state.value = StrategyTestState(statusMessage =
                "Узлы видео пока не найдены. Включите службу или VPN, откройте ролик на 10 секунд и вернитесь сюда.")
            return
        }
        val cleanDomains = when {
            recentServers -> servers.map { it.host }
            media != null -> listOf(media.host)
            else -> domains.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
        }
        if (cleanDomains.isEmpty()) {
            _state.value = StrategyTestState(statusMessage = "Укажите хотя бы один тестовый домен")
            return
        }
        val videoOnly = recentServers || (media != null && settings.videoProfile != null)
        if (videoOnly && !ByeDpiArgsBuilder.videoAllowed(settings, syncManager)) {
            _state.value = StrategyTestState(statusMessage =
                "В списках нет googlevideo.com. Проверьте включённые домены и исключения.")
            return
        }
        val initialNetwork = networkId()
        val items = buildList<Candidate> {
            if (videoOnly) {
                VideoProfiles.trials.forEach { add(Candidate(it.id, it.title, it.args, false)) }
            } else {
                StrategyPresets.all.forEach { add(Candidate(it.id, it.name, it.args, false)) }
                val custom = settings.customArgs.trim()
                if (settings.useCustomArgs && custom.isNotEmpty() && none { it.args == custom }) {
                    add(Candidate("custom_user", "Ваши ручные флаги", custom, true))
                }
            }
        }
        val total = items.size
        AppLogger.i(TAG, "Старт автоподбора • $total стратегий • ${cleanDomains.joinToString(", ")}")

        _state.value = StrategyTestState(
            isRunning = true,
            currentIndex = 0,
            totalCount = total,
            currentStrategyName = "Подготовка...",
            testedDomains = cleanDomains,
            results = emptyList(),
            statusMessage = "Тестирование стратегий..."
        )

        activeJob = scope.launch {
            val collected = mutableListOf<StrategyTestResult>()
            try {
                for ((index, candidate) in items.withIndex()) {
                    if (!isActive) break
                    _state.value = _state.value.copy(
                        currentIndex = index + 1,
                        currentStrategyName = candidate.name,
                        statusMessage = "Проверка ${index + 1} из $total: ${candidate.name}"
                    )

                    val trial = if (videoOnly) settings.copy(videoProfileId = candidate.id)
                        else settings.copy(useCustomArgs = true, customArgs = candidate.args)
                    val res = evaluateCandidate(candidate, cleanDomains, trial, media, servers)
                        .copy(videoOnly = videoOnly)
                    if (videoOnly && networkId() != initialNetwork) {
                        _state.value = StrategyTestState(statusMessage =
                            "Сеть изменилась. Откройте ролик и повторите тест в одной сети.")
                        return@launch
                    }
                    collected.add(res)
                    if (media != null || recentServers) {
                        val details = res.domainResults.joinToString(" • ") { "${it.domain.substringBefore("---")} ${it.detail}" }
                        AppLogger.i(TAG, "${candidate.name} • $details")
                    }

                    val sorted = collected.sortedWith(
                        compareByDescending<StrategyTestResult> { it.successPercent }
                            .thenByDescending { it.successCount }
                            .thenBy { if (it.avgLatencyMs <= 0L) Long.MAX_VALUE else it.avgLatencyMs }
                    )

                    AppLogger.i(
                        TAG,
                        "[${index + 1}/$total] ${candidate.name}: ${res.successCount}/${res.totalCount} (${res.successPercent}%), ср. ${res.avgLatencyMs} мс"
                    )

                    _state.value = _state.value.copy(results = sorted)
                }

                val best = _state.value.results.firstOrNull()
                val summary = if (recentServers) {
                    if (best != null && best.successCount > 0) {
                        "TLS установлен на ${best.successCount} из ${best.totalCount} узлов. Можно выбрать первый способ и проверить ролик в YouTube."
                    } else {
                        "Соединение с видеосерверами не установлено. Настройки сохранены без изменений."
                    }
                } else if (media != null) {
                    if (best != null && best.successCount > 0) {
                        "128 КиБ получены • ${best.name} • ${best.avgLatencyMs} мс"
                    } else {
                        "Видео не подтверждено. Проверьте код ответа и срок действия ссылки."
                    }
                } else if (best != null && best.successCount > 0) {
                    "Проверены только заголовки. Лучший результат — ${best.name} (${best.successPercent}%, ${best.avgLatencyMs} мс)"
                } else {
                    "Проверка завершена. Рабочих стратегий не найдено — проверьте сеть или список доменов."
                }
                AppLogger.i(TAG, summary)
                _state.value = _state.value.copy(
                    isRunning = false,
                    currentStrategyName = "",
                    statusMessage = summary
                )
            } catch (_: CancellationException) {
                AppLogger.i(TAG, "Автоподбор стратегий отменён пользователем")
                _state.value = _state.value.copy(
                    isRunning = false,
                    currentStrategyName = "",
                    statusMessage = "Тестирование остановлено"
                )
            } catch (e: Exception) {
                AppLogger.e(TAG, "Ошибка автоподбора — ${e.javaClass.simpleName}")
                _state.value = _state.value.copy(
                    isRunning = false,
                    currentStrategyName = "",
                    statusMessage = "Ошибка автоподбора — ${e.javaClass.simpleName}"
                )
            } finally {
                runCatching { ByeDpiTesterNative.nativeStop() }
            }
        }
    }

    fun stopTest() {
        // The worker closes the proxy after cancelling its outstanding OkHttp calls.
        activeJob?.cancel()
    }

    private data class Candidate(
        val id: String,
        val name: String,
        val args: String,
        val isCustom: Boolean
    )

    private suspend fun evaluateCandidate(
        candidate: Candidate,
        domains: List<String>,
        settings: UserSettings,
        media: HttpUrl?,
        servers: List<VideoServer>
    ): StrategyTestResult {
        val port = allocateFreePort()
        val args = ByeDpiArgsBuilder.buildVpnArgs(
            listenHost = LOCAL_HOST,
            listenPort = port,
            settings = settings,
            syncManager = syncManager,
            debugLevel = 0
        )

        var exitCode = 0
        val thread = Thread({
            exitCode = ByeDpiTesterNative.nativeStart(args)
        }, "ciadpi-tester-$port")
        thread.start()

        try {
            val ready = waitForPort(port, 1600L) { !thread.isAlive }
            if (!ready) {
                val failList = domains.map { DomainProbeResult(it, false, 0, "ciadpi не запустился ($exitCode)") }
                return StrategyTestResult(
                    presetId = candidate.id,
                    name = candidate.name,
                    args = candidate.args,
                    isCustom = candidate.isCustom,
                    successCount = 0,
                    totalCount = domains.size,
                    avgLatencyMs = 0L,
                    domainResults = failList
                )
            }

            // Probe domains concurrently (up to 4 parallel TLS connections)
            val semaphore = Semaphore(4)
            val probes = coroutineScope {
                domains.mapIndexed { index, domain ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            if (servers.isNotEmpty()) VideoServerProbe.run(port, servers[index])
                            else SocksProbe.run(port, domain, media)
                        }
                    }
                }.awaitAll()
            }

            val succeeded = probes.filter { it.success }
            val avgMs = if (succeeded.isNotEmpty()) {
                succeeded.map { it.latencyMs }.average().toLong()
            } else {
                0L
            }

            return StrategyTestResult(
                presetId = candidate.id,
                name = candidate.name,
                args = candidate.args,
                isCustom = candidate.isCustom,
                successCount = succeeded.size,
                totalCount = domains.size,
                avgLatencyMs = avgMs,
                domainResults = probes
            )
        } finally {
            runCatching { ByeDpiTesterNative.nativeStop() }
            thread.join(2000)
            check(!thread.isAlive) { "ciadpi ещё завершает предыдущий тест" }
            runCatching { ByeDpiTesterNative.nativeDrainLogs() }
        }
    }

    private fun allocateFreePort(): Int {
        ServerSocket(0, 1, java.net.InetAddress.getByName(LOCAL_HOST)).use { s ->
            s.reuseAddress = true
            return s.localPort
        }
    }

    private suspend fun waitForPort(port: Int, timeoutMs: Long, aborted: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (aborted()) return false
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(LOCAL_HOST, port), 100)
                    return true
                }
            } catch (_: Exception) {
                delay(40)
            }
        }
        return false
    }
}
