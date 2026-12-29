package com.zapretmobile.app.vpn

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** HTTP proxy for WebView and explicit clients. DNS runs off the native event loop.
 * CONNECT is an opaque byte stream. No certificates or URLs are logged. */
internal class LoopbackProxy(
    private val socksPort: Int,
    private val ipv6: Boolean,
    private val port: Int = PORT
) : Closeable {
    companion object {
        const val HOST = "127.0.0.1"
        const val PORT = 8080
        private const val MAX_HEADER = 32768
    }

    private val listener = ServerSocket()
    private val slots = Semaphore(40)
    private val workers = Executors.newCachedThreadPool { Thread(it, "proxy-io").apply { isDaemon = true } }
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    val connections = AtomicLong()
    private lateinit var acceptor: Thread
    val isAlive get() = acceptor.isAlive
    val localPort get() = listener.localPort

    fun start() {
        listener.reuseAddress = true
        listener.bind(InetSocketAddress(HOST, port), 32)
        acceptor = thread(isDaemon = true, name = "proxy-accept") {
            while (!listener.isClosed) {
                val client = try { listener.accept() } catch (_: IOException) { break }
                if (!slots.tryAcquire()) {
                    client.close()
                    continue
                }
                sockets.add(client)
                try {
                    workers.execute {
                        try {
                            client.use { if (!listener.isClosed) serve(it) }
                        } catch (_: Exception) {
                            // A browser cancelling a stream is normal.
                        } finally {
                            sockets.remove(client)
                            slots.release()
                        }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    sockets.remove(client)
                    client.close()
                    slots.release()
                }
            }
        }
    }

    private fun readHead(input: InputStream): List<String> {
        val buf = ByteArray(MAX_HEADER)
        for (i in buf.indices) {
            val b = input.read()
            require(b == 9 || b == 10 || b == 13 || b in 32..255)
            buf[i] = b.toByte()
            if (i >= 3 && b == 10 && buf[i-1].toInt() == 13 &&
                buf[i-2].toInt() == 10 && buf[i-3].toInt() == 13) {
                val lines = String(buf, 0, i-3, Charsets.ISO_8859_1).split("\r\n")
                require(lines.none { '\r' in it || '\n' in it })
                return lines
            }
        }
        throw IllegalArgumentException("header size")
    }

    private fun serve(client: Socket) {
        client.soTimeout = 10000
        client.tcpNoDelay = true
        val input = client.getInputStream().buffered()
        val out = client.getOutputStream()
        var committed = false
        val remote = Socket(Proxy.NO_PROXY)
        sockets.add(remote)
        try {
            if (listener.isClosed) return
            val lines = readHead(input)
            val first = lines.first().split(' ')
            require(first.size == 3 && first[2] in listOf("HTTP/1.0", "HTTP/1.1"))
            val (method, target) = first
            val tunnel = method == "CONNECT"
            val uri = URI(if (tunnel) "http://$target" else target)
            require(uri.scheme.equals("http", true) && uri.rawUserInfo == null && uri.fragment == null)
            if (tunnel) require(uri.rawPath.isNullOrEmpty() && uri.rawQuery == null)
            val destPort = if (!tunnel && uri.port == -1) 80 else uri.port
            require(destPort in 1..65535)
            val host = requireNotNull(uri.host)
            val addresses = InetAddress.getAllByName(host)
            val address = addresses.firstOrNull { it is Inet4Address }
                ?: addresses.firstOrNull { ipv6 } ?: throw IOException("DNS")
            require(!address.isAnyLocalAddress && !address.isMulticastAddress)
            require(!address.isLoopbackAddress || destPort !in listOf(localPort, socksPort))
            remote.tcpNoDelay = true
            remote.soTimeout = 10000
            connectSocks(remote, address, destPort)
            remote.soTimeout = 300000
            client.soTimeout = 300000
            val upstream = remote.getOutputStream()
            if (tunnel) {
                committed = true
                out.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                workers.execute {
                    try {
                        input.copyTo(upstream, 32768)
                        remote.shutdownOutput()
                    } catch (_: IOException) {
                        remote.close()
                    }
                }
            } else {
                // One absolute-form request only. Never forward proxy credentials,
                // pipelined bytes or conflicting length/transfer-encoding headers.
                require(method in listOf("GET","HEAD","POST","PUT","DELETE","OPTIONS","PATCH"))
                val headers = lines.drop(1).map {
                    require(':' in it)
                    val key = it.substringBefore(':')
                    require(key.matches(Regex("[a-zA-Z0-9!#$%&'*+.^_`|~-]+")))
                    key.lowercase() to it.substringAfter(':').trim()
                }
                require(headers.none { it.first in listOf("transfer-encoding","expect","upgrade") })
                val lengths = headers.filter { it.first == "content-length" }
                require(lengths.size <= 1)
                val length = lengths.firstOrNull()?.second?.toLong() ?: 0L
                require(length >= 0)
                val path = uri.rawPath.ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
                val drop = setOf("connection","host","keep-alive","te","trailer","content-length") +
                    headers.filter { it.first == "connection" }.flatMap { it.second.lowercase().split(',').map(String::trim) }
                val request = buildString {
                    append("$method $path HTTP/1.1\r\nHost: ${uri.rawAuthority}\r\n")
                    headers.forEach { (key, value) ->
                        if (!key.startsWith("proxy-") && key !in drop) append("$key: $value\r\n")
                    }
                    if (lengths.isNotEmpty()) append("Content-Length: $length\r\n")
                    append("Connection: close\r\n\r\n")
                }
                upstream.write(request.toByteArray(Charsets.ISO_8859_1))
                var remaining = length
                val chunk = ByteArray(16384)
                while (remaining > 0) {
                    val n = input.read(chunk, 0, minOf(remaining, chunk.size.toLong()).toInt())
                    if (n < 0) return
                    upstream.write(chunk, 0, n)
                    remaining -= n
                }
                committed = true
            }
            connections.incrementAndGet()
            remote.getInputStream().copyTo(out, 32768)
        } catch (e: Exception) {
            if (!committed) {
                val status = if (e is IOException) "502 Bad Gateway" else "400 Bad Request"
                out.write("HTTP/1.1 $status\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray())
            }
        } finally {
            sockets.remove(remote)
            remote.close()
        }
    }

    private fun connectSocks(socket: Socket, address: InetAddress, port: Int) {
        socket.connect(InetSocketAddress(HOST, socksPort), 2000)
        val input = DataInputStream(socket.getInputStream())
        val output = socket.getOutputStream()
        output.write(byteArrayOf(5, 1, 0))
        if (input.readUnsignedShort() != 0x0500) throw IOException("SOCKS auth")
        output.write(byteArrayOf(5, 1, 0, if (address is Inet4Address) 1 else 4) +
            address.address + byteArrayOf((port shr 8).toByte(), port.toByte()))
        if (input.readUnsignedShort() != 0x0500 || input.readUnsignedByte() != 0) throw IOException("SOCKS")
        val n = when (input.readUnsignedByte()) {
            1 -> 4
            4 -> 16
            3 -> input.readUnsignedByte()
            else -> throw IOException("SOCKS address")
        }
        input.readFully(ByteArray(n + 2))
    }

    override fun close() {
        listener.close()
        workers.shutdownNow()
        sockets.forEach { runCatching { it.close() } }
    }
}
