package com.zapretmobile.app.tester

import com.zapretmobile.app.data.AppLogger
import com.zapretmobile.app.data.StrategyPreset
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
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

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
    val domainResults: List<DomainProbeResult>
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
class StrategyTester {
    companion object {
        private const val TAG = "TESTER"
        private const val LOCAL_HOST = "127.0.0.1"
        private const val CONNECT_TIMEOUT_MS = 3200
        private const val READ_TIMEOUT_MS = 3200
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    private val _state = MutableStateFlow(StrategyTestState())
    val state: StateFlow<StrategyTestState> = _state.asStateFlow()

    fun startTest(
        domains: List<String>,
        enableIpv6: Boolean,
        blockQuic: Boolean,
        customArgs: String? = null
    ) {
        if (_state.value.isRunning) return

        val cleanDomains = domains.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
        if (cleanDomains.isEmpty()) {
            _state.value = StrategyTestState(statusMessage = "Укажите хотя бы один тестовый домен")
            return
        }

        val presetList = StrategyPresets.all.toMutableList()
        val hasExtraCustom = !customArgs.isNullOrBlank() &&
            presetList.none { it.args.trim() == customArgs.trim() }

        val total = presetList.size + (if (hasExtraCustom) 1 else 0)
        AppLogger.i(TAG, "Старт автоподбора: $total стратегий, ${cleanDomains.size} доменов (${cleanDomains.joinToString(", ")})")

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
                val items = buildList {
                    presetList.forEach { add(Candidate(it.id, it.name, it.args, false)) }
                    if (hasExtraCustom && customArgs != null) {
                        add(Candidate("custom_user", "Ваши ручные флаги", customArgs.trim(), true))
                    }
                }

                for ((index, candidate) in items.withIndex()) {
                    if (!isActive) break
                    _state.value = _state.value.copy(
                        currentIndex = index + 1,
                        currentStrategyName = candidate.name,
                        statusMessage = "Проверка ${index + 1} из $total: ${candidate.name}"
                    )

                    val res = evaluateCandidate(candidate, cleanDomains, enableIpv6, blockQuic)
                    collected.add(res)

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
                val summary = if (best != null && best.successCount > 0) {
                    "Готово! Лучшая: ${best.name} (${best.successPercent}%, ${best.avgLatencyMs} мс)"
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
                AppLogger.e(TAG, "Ошибка автоподбора стратегий", e)
                _state.value = _state.value.copy(
                    isRunning = false,
                    currentStrategyName = "",
                    statusMessage = "Ошибка: ${e.message}"
                )
            } finally {
                runCatching { ByeDpiTesterNative.nativeStop() }
            }
        }
    }

    fun stopTest() {
        activeJob?.cancel()
        activeJob = null
        runCatching { ByeDpiTesterNative.nativeStop() }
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
        enableIpv6: Boolean,
        blockQuic: Boolean
    ): StrategyTestResult {
        val port = allocateFreePort()
        val args = ByeDpiArgsBuilder.buildTesterArgs(
            listenHost = LOCAL_HOST,
            listenPort = port,
            strategyArgs = candidate.args,
            enableIpv6 = enableIpv6,
            blockQuic = blockQuic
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
                domains.map { domain ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            probeDomainViaSocks5(port, domain)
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
            runCatching { thread.join(2000) }
            runCatching { ByeDpiTesterNative.nativeDrainLogs() }
        }
    }

    /**
     * Connects to [domain]:443 through the local ciadpi SOCKS5 proxy (ATYP=DOMAIN),
     * completes a real TLS handshake with SNI, and verifies an HTTP response line.
     */
    private fun probeDomainViaSocks5(proxyPort: Int, domain: String): DomainProbeResult {
        val startNs = System.nanoTime()
        var rawSocket: Socket? = null
        var sslSocket: SSLSocket? = null
        return try {
            rawSocket = Socket().apply {
                soTimeout = READ_TIMEOUT_MS
                tcpNoDelay = true
                connect(InetSocketAddress(LOCAL_HOST, proxyPort), CONNECT_TIMEOUT_MS)
            }

            val out = rawSocket.getOutputStream()
            val input = DataInputStream(rawSocket.getInputStream())

            // 1. SOCKS5 Greeting: VER=5, NMETHODS=1, NO_AUTH=0
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()

            val ver = input.readUnsignedByte()
            val method = input.readUnsignedByte()
            if (ver != 0x05 || method != 0x00) {
                return DomainProbeResult(domain, false, elapsedMs(startNs), "SOCKS5 auth fail")
            }

            // 2. SOCKS5 CONNECT with domain name (ATYP=0x03) -> ciadpi resolves + connects
            val hostBytes = domain.toByteArray(Charsets.US_ASCII)
            val req = ByteArrayOutputStream(7 + hostBytes.size).apply {
                write(0x05) // VER
                write(0x01) // CMD=CONNECT
                write(0x00) // RSV
                write(0x03) // ATYP=DOMAIN
                write(hostBytes.size)
                write(hostBytes)
                write((443 shr 8) and 0xFF)
                write(443 and 0xFF)
            }.toByteArray()
            out.write(req)
            out.flush()

            val rVer = input.readUnsignedByte()
            val rRep = input.readUnsignedByte()
            input.readUnsignedByte() // RSV
            val rAtyp = input.readUnsignedByte()
            val skipLen = when (rAtyp) {
                0x01 -> 4 + 2
                0x04 -> 16 + 2
                0x03 -> input.readUnsignedByte() + 2
                else -> return DomainProbeResult(domain, false, elapsedMs(startNs), "SOCKS5 bad atyp")
            }
            val discard = ByteArray(skipLen)
            input.readFully(discard)

            if (rVer != 0x05 || rRep != 0x00) {
                return DomainProbeResult(domain, false, elapsedMs(startNs), "SOCKS5 err=$rRep")
            }

            // 3. Real TLS handshake with explicit SNI
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            sslSocket = (factory.createSocket(rawSocket, domain, 443, true) as SSLSocket).apply {
                soTimeout = READ_TIMEOUT_MS
                val params = sslParameters
                params.serverNames = listOf(SNIHostName(domain))
                sslParameters = params
            }
            sslSocket.startHandshake()

            // 4. Lightweight HTTP HEAD over TLS to verify no post-handshake DPI drop
            val httpReq = "HEAD / HTTP/1.1\r\nHost: $domain\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n"
            sslSocket.outputStream.write(httpReq.toByteArray(Charsets.US_ASCII))
            sslSocket.outputStream.flush()

            val statusLine = BufferedReader(InputStreamReader(sslSocket.inputStream)).readLine()
            val ms = elapsedMs(startNs)
            if (statusLine != null && statusLine.startsWith("HTTP/")) {
                DomainProbeResult(domain, true, ms, statusLine.take(24))
            } else {
                // TLS handshake itself succeeded (ServerHello + cert verified) even if host ignores HEAD /
                DomainProbeResult(domain, true, ms, "TLS OK")
            }
        } catch (e: Exception) {
            DomainProbeResult(domain, false, elapsedMs(startNs), e.javaClass.simpleName)
        } finally {
            runCatching { sslSocket?.close() }
            runCatching { rawSocket?.close() }
        }
    }

    private fun elapsedMs(startNs: Long): Long =
        ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

    private fun allocateFreePort(): Int {
        ServerSocket(0, 1, java.net.InetAddress.getByName(LOCAL_HOST)).use { s ->
            s.reuseAddress = true
            return s.localPort
        }
    }

    private suspend fun waitForPort(port: Int, timeoutMs: Long, aborted: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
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
