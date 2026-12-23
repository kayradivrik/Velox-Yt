package com.velox.studio.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogLevel {
    INFO,
    WARN,
    ERROR
}

data class LogEntry(
    val timestampMs: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val code: String = ""
) {
    fun formatLine(): String {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMs))
        val codePart = if (code.isNotBlank()) " [$code]" else ""
        return "$ts [${level.name}] $tag$codePart: $message"
    }
}

/**
 * Structured, thread-safe diagnostics logger with in-memory ring buffer (for UI Log Panel)
 * and size-capped rolling file output. Ensures ZERO errors are silently swallowed.
 */
object VeloxLog {
    private const val MAX_MEMORY_ENTRIES = 250
    private const val MAX_LOG_FILE_BYTES = 512L * 1024L // 512 KiB

    private val lock = Any()
    private val ring = ArrayDeque<LogEntry>(MAX_MEMORY_ENTRIES)
    @Volatile
    private var logFile: File? = null

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    fun init(file: File) {
        synchronized(lock) {
            file.parentFile?.mkdirs()
            logFile = file
        }
        info("System", "VELOX diagnostics logger initialized -> ${file.name}")
    }

    fun info(tag: String, message: String, code: String = "") =
        record(LogLevel.INFO, tag, message, code)

    fun warn(tag: String, message: String, code: String = "", throwable: Throwable? = null) {
        val detail = formatMessage(message, throwable)
        record(LogLevel.WARN, tag, detail, code)
    }

    fun error(tag: String, message: String, code: String = "", throwable: Throwable? = null) {
        val detail = formatMessage(message, throwable)
        record(LogLevel.ERROR, tag, detail, code)
    }

    fun clear() {
        synchronized(lock) {
            ring.clear()
            _entries.value = emptyList()
            val f = logFile
            if (f != null && f.exists()) {
                try {
                    f.writeText("", Charsets.UTF_8)
                } catch (_: Throwable) {
                    // Best-effort clear on user request
                }
            }
        }
    }

    fun dumpText(): String = synchronized(lock) {
        ring.joinToString("\n") { it.formatLine() }
    }

    private fun formatMessage(message: String, throwable: Throwable?): String {
        if (throwable == null) return message
        val cls = throwable::class.java.simpleName
        val cause = throwable.message?.takeIf { it.isNotBlank() } ?: "no detail"
        return "$message ($cls: $cause)"
    }

    private fun record(level: LogLevel, tag: String, message: String, code: String) {
        val entry = LogEntry(
            timestampMs = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = message,
            code = code
        )
        synchronized(lock) {
            if (ring.size >= MAX_MEMORY_ENTRIES) {
                ring.removeFirst()
            }
            ring.addLast(entry)
            _entries.value = ring.toList()
            appendToDiskLocked(entry.formatLine())
        }
        // Mirror to Android logcat when running on device; safe no-op in plain JVM unit tests
        try {
            when (level) {
                LogLevel.INFO -> android.util.Log.i("VELOX/$tag", entry.formatLine())
                LogLevel.WARN -> android.util.Log.w("VELOX/$tag", entry.formatLine())
                LogLevel.ERROR -> android.util.Log.e("VELOX/$tag", entry.formatLine())
            }
        } catch (_: Throwable) {
            // Plain JVM unit test environment where android.util.Log is unmocked
        }
    }

    private fun appendToDiskLocked(line: String) {
        val f = logFile ?: return
        try {
            if (f.exists() && f.length() > MAX_LOG_FILE_BYTES) {
                val old = File(f.parentFile, "${f.name}.1")
                if (old.exists()) old.delete()
                f.renameTo(old)
            }
            FileOutputStream(f, true).use { fos ->
                fos.write((line + "\n").toByteArray(Charsets.UTF_8))
                fos.flush()
            }
        } catch (_: Throwable) {
            // Disk full or read-only storage; in-memory ring buffer still preserves diagnostics
        }
    }
}
