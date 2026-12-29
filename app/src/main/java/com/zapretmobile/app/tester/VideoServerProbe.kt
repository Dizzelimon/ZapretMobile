package com.zapretmobile.app.tester

import com.zapretmobile.app.data.LogEntry
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLContext
import kotlin.coroutines.resume

internal data class VideoServer(val host: String, val address: InetAddress)

internal object VideoServerProbe {
    // One native line binds the SNI to the endpoint even when several fds are reused.
    private val endpoint = Regex(
        """host: (r{1,2}[0-9]{1,3}---sn-[a-z0-9-]{1,48}\.googlevideo\.com) \(\d+\) fd=\d+ addr=([0-9.]{7,15}) port=443"""
    )

    fun recent(logs: List<LogEntry>): List<VideoServer> =
        logs.asReversed().asSequence()
            .takeWhile { it.tag != "VPN" || !it.message.startsWith("Запуск ciadpi:") }
            .filter { it.tag == "CIADPI" }
            .mapNotNull { line ->
                val (host, raw) = endpoint.matchEntire(line.message)?.destructured ?: return@mapNotNull null
                val parts = raw.split('.')
                if (parts.size != 4) return@mapNotNull null
                val ip = parts.map { it.toIntOrNull()?.takeIf { x -> x in 0..255 } ?: return@mapNotNull null }
                val addr = InetAddress.getByAddress(ip.map { it.toByte() }.toByteArray())
                if (ip[0] !in 1..223 || addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress ||
                    (ip[0] == 100 && ip[1] in 64..127) || (ip[0] == 198 && ip[1] in 18..19)) {
                    return@mapNotNull null
                }
                VideoServer(host, addr)
            }.distinctBy { it.host }.take(2).toList()

    /** Numeric SOCKS destination keeps the phone's original route and avoids a second DNS lookup.
     * The TLS provider validates the original host with the platform trust store. No HTTP or URL. */
    suspend fun run(port: Int, server: VideoServer): DomainProbeResult {
        val start = System.nanoTime()
        var stage = "SOCKS5"
        fun result(ok: Boolean, detail: String) = DomainProbeResult(
            server.host, ok, ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L), detail
        )
        return withTimeoutOrNull(6000L) {
            suspendCancellableCoroutine { continuation ->
                val socket = Socket()
                continuation.invokeOnCancellation { runCatching { socket.close() } }
                val outcome = try {
                    socket.use { tcp ->
                        tcp.soTimeout = 4000
                        tcp.connect(InetSocketAddress("127.0.0.1", port), 1200)
                        val input = DataInputStream(tcp.getInputStream())
                        val output = tcp.getOutputStream()
                        output.write(byteArrayOf(5, 1, 0))
                        if (input.readUnsignedShort() != 0x0500) throw IOException("SOCKS5")
                        stage = "TCP"
                        output.write(byteArrayOf(5, 1, 0, 1) + server.address.address + byteArrayOf(1, 0xbb.toByte()))
                        if (input.readUnsignedShort() != 0x0500 || input.readUnsignedByte() != 0) {
                            throw IOException("CONNECT")
                        }
                        val length = when (input.readUnsignedByte()) {
                            1 -> 4
                            4 -> 16
                            3 -> input.readUnsignedByte()
                            else -> throw IOException("ATYP")
                        }
                        input.readFully(ByteArray(length + 2))
                        stage = "TLS"
                        // A fresh context prevents a prior candidate from resuming its session.
                        val factory = SSLContext.getInstance("TLS").apply { init(null, null, null) }.socketFactory
                        (factory.createSocket(tcp, server.host, 443, true) as SSLSocket).use { tls ->
                            tls.soTimeout = 4000
                            tls.sslParameters = tls.sslParameters.apply {
                                endpointIdentificationAlgorithm = "HTTPS"
                                serverNames = listOf(SNIHostName(server.host))
                                applicationProtocols = arrayOf("h2", "http/1.1")
                            }
                            tls.startHandshake()
                            result(true, "TLS установлен")
                        }
                    }
                } catch (_: SocketTimeoutException) {
                    result(false, "$stage • тайм-аут")
                } catch (e: Exception) {
                    result(false, "$stage • ${e.javaClass.simpleName}")
                }
                continuation.resume(outcome)
            }
        } ?: result(false, "$stage • тайм-аут")
    }
}
