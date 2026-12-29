package com.zapretmobile.app.data

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogLevel {
    DEBUG, INFO, WARN, ERROR
}

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val tag: String,
    val level: LogLevel,
    val message: String
) {
    fun formatLine(): String {
        val lvl = when (level) {
            LogLevel.DEBUG -> "D"
            LogLevel.INFO -> "I"
            LogLevel.WARN -> "W"
            LogLevel.ERROR -> "E"
        }
        return "$timestamp [$lvl/$tag] $message"
    }
}

/** Native events count upstream TCP attempts, never decoded media or playback. */
data class VideoStats(
    val zero: Int = 0, val partial: Int = 0, val bulk: Int = 0,
    val retries: Int = 0, val rotations: Int = 0
) {
    fun withEvent(line: String): VideoStats = when (line.substringAfter("video: ").substringBefore(' ')) {
        "zero" -> copy(zero = zero + 1)
        "partial" -> copy(partial = partial + 1)
        "bulk" -> copy(bulk = bulk + 1)
        "retry" -> copy(retries = retries + 1)
        "rotate" -> copy(rotations = rotations + 1)
        else -> this
    }
}

object AppLogger {
    private const val MAX_ENTRIES = 800
    private val lock = Any()
    private val buffer = ArrayDeque<LogEntry>(MAX_ENTRIES)
    // Keep distinct media endpoints available even after a burst of DNS logging.
    private val endpoints = linkedMapOf<String, LogEntry>()
    private val _videoStats = MutableStateFlow(VideoStats())
    val videoStats = _videoStats.asStateFlow()
    fun videoHosts() = synchronized(lock) { endpoints.values.toList() }
    fun resetVideo() = synchronized(lock) {
        endpoints.clear()
        _videoStats.value = VideoStats()
    }

    private var nextId = 1L
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    fun d(tag: String, message: String) = append(tag, LogLevel.DEBUG, message)
    fun i(tag: String, message: String) = append(tag, LogLevel.INFO, message)
    fun w(tag: String, message: String) = append(tag, LogLevel.WARN, message)
    fun e(tag: String, message: String, throwable: Throwable? = null) {
        val full = if (throwable != null) "$message: ${throwable.message ?: throwable.javaClass.simpleName}" else message
        append(tag, LogLevel.ERROR, full)
    }

    fun appendRawNative(tag: String, rawLine: String) {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) return
        val level = when {
            trimmed.startsWith("[E]") || trimmed.contains(" [E] ") -> LogLevel.ERROR
            trimmed.startsWith("[W]") || trimmed.contains(" [W] ") -> LogLevel.WARN
            trimmed.startsWith("[D]") || trimmed.contains(" [D] ") -> LogLevel.DEBUG
            else -> LogLevel.INFO
        }
        val clean = trimmed
            .removePrefix("[E] ")
            .removePrefix("[W] ")
            .removePrefix("[I] ")
            .removePrefix("[D] ")
        append(tag, level, clean, mirrorLogcat = false)
    }

    private fun append(tag: String, level: LogLevel, message: String, mirrorLogcat: Boolean = true) {
        if (mirrorLogcat) {
            when (level) {
                LogLevel.DEBUG -> Log.d("Zapret-$tag", message)
                LogLevel.INFO -> Log.i("Zapret-$tag", message)
                LogLevel.WARN -> Log.w("Zapret-$tag", message)
                LogLevel.ERROR -> Log.e("Zapret-$tag", message)
            }
        }
        synchronized(lock) {
            val ts = timeFormat.format(Date())
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            val entry = LogEntry(nextId++, ts, tag, level, message)
            if (tag == "CIADPI") {
                if (message.startsWith("video: ")) {
                    _videoStats.value = _videoStats.value.withEvent(message)
                } else if (message.startsWith("host: r") && message.contains("---sn-") &&
                    message.contains(".googlevideo.com (")) {
                    val host = message.substringAfter("host: ").substringBefore(' ')
                    endpoints.remove(host)
                    endpoints[host] = entry
                    if (endpoints.size > 8) endpoints.remove(endpoints.keys.first())
                }
            }
            buffer.addLast(entry)
            _logs.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            resetVideo()
            buffer.clear()
            _logs.value = emptyList()
        }
    }

    fun exportAllText(): String {
        val snapshot = synchronized(lock) { buffer.toList() }
        return snapshot.joinToString("\n") { it.formatLine() }
    }
}
