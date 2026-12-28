package com.zapretmobile.app.tester

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

internal object SocksProbe {
    const val TARGET = 128 * 1024
    const val MIN_KBIT = 128L // Diagnostic floor, not a playback guarantee.
    private val range = Regex("""bytes 0-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

    // One session only. Never log the query or pass it to the settings repository.
    fun playback(raw: String): HttpUrl? {
        val u = raw.trim().toHttpUrlOrNull() ?: return null
        return u.takeIf {
            it.isHttps && it.port == 443 && it.host.endsWith(".googlevideo.com") &&
                it.username.isEmpty() && it.password.isEmpty() && it.fragment == null &&
                it.encodedPath == "/videoplayback" && !it.encodedQuery.isNullOrEmpty()
        }
    }

    private val base by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(14, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .build()
    }

    private class Stage : EventListener() {
        @Volatile var name = "SOCKS/TCP"
        override fun secureConnectStart(call: Call) { name = "TLS" }
        override fun secureConnectEnd(call: Call, handshake: Handshake?) { name = "HTTP" }
    }

    suspend fun run(port: Int, domain: String, media: HttpUrl?): DomainProbeResult {
        val stage = Stage()
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
        val client = base.newBuilder().proxy(proxy).eventListener(stage).build()
        val req = Request.Builder().header("Cache-Control", "no-store")
        if (media == null) {
            req.url(HttpUrl.Builder().scheme("https").host(domain).build()).head()
        } else {
            req.url(media).get().header("Range", "bytes=0-${TARGET - 1}")
                .header("Accept-Encoding", "identity")
        }
        val call = client.newCall(req.build())
        val start = System.nanoTime()
        fun ms() = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        var bytes = 0
        fun result(ok: Boolean, detail: String) = DomainProbeResult(domain, ok, ms(), detail)
        fun failure(e: IOException): DomainProbeResult {
            val cause = if (e is InterruptedIOException) "тайм-аут" else e.javaClass.simpleName
            return result(false, "${stage.name} • $cause • $bytes Б")
        }
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resume(failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = try {
                        response.use { r ->
                            if (media == null) return@use result(r.code in 200..399, "HEAD • HTTP ${r.code}")
                            if (r.code != 200 && r.code != 206) {
                                val hint = if (r.code == 403 || r.code == 410) " • проверьте срок ссылки" else ""
                                return@use result(false, "HTTP ${r.code}$hint")
                            }
                            val body = r.body ?: return@use result(false, "Нет тела ответа")
                            val contentType = r.header("Content-Type").orEmpty().lowercase()
                            val rejectedType = contentType.startsWith("text/html") ||
                                contentType.startsWith("text/plain") ||
                                contentType.startsWith("application/json") ||
                                contentType.startsWith("application/xml")
                            if (rejectedType) {
                                return@use result(false, "Ответ не является видеопотоком (${contentType.ifBlank { "тип не указан" }})")
                            }
                            val encoding = r.header("Content-Encoding").orEmpty().trim().lowercase()
                            if (encoding.isNotBlank() && encoding != "identity") {
                                return@use result(false, "Видеопоток пришёл в HTTP-сжатии: $encoding")
                            }
                            if (r.code == 206) {
                                val match = range.matchEntire(r.header("Content-Range").orEmpty().trim())
                                val end = match?.groupValues?.get(1)?.toLongOrNull() ?: -1
                                val size = match?.groupValues?.get(2)
                                if (end != TARGET - 1L || (size != "*" && (size?.toLongOrNull() ?: 0) <= end)) {
                                    return@use result(false, "Неверный Content-Range")
                                }
                            }
                            stage.name = "Видео"
                            // A retry can add 4–8 s before the HTTP response. Count it in
                            // total latency, not in the speed of the video body itself.
                            val bodyStart = ms()
                            val input = body.byteStream()
                            val buf = ByteArray(8192)
                            var firstMs = 0L
                            while (bytes < TARGET) {
                                val n = input.read(buf, 0, minOf(buf.size, TARGET - bytes))
                                if (n < 0) break
                                if (bytes == 0) firstMs = ms()
                                bytes += n
                            }
                            val elapsed = (ms() - bodyStart).coerceAtLeast(1L)
                            val kbit = bytes * 8L / elapsed
                            if (r.code == 200 && bytes == TARGET && body.contentLength() != TARGET.toLong()) {
                                // A server can ignore Range. Do not drain a full movie on close.
                                call.cancel()
                            }
                            val ok = bytes == TARGET && kbit >= MIN_KBIT
                            val why = when {
                                bytes < TARGET -> "Обрыв"
                                !ok -> "Медленно"
                                else -> "Видео"
                            }
                            result(ok, "$why • $bytes Б • $kbit кбит/с • первые данные за $firstMs мс")
                        }
                    } catch (e: IOException) {
                        failure(e)
                    } catch (_: Exception) {
                        result(false, "Ошибка чтения ответа")
                    }
                    continuation.resume(outcome)
                }
            })
        }
    }
}
