package com.masaai.app.system

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LogEntry(
    val timestamp: String,
    val level: String,
    val tag: String,
    val message: String,
)

class CrashAndLogStore(context: Context) {
    private val logsDir = File(context.filesDir, "logs").apply { mkdirs() }
    private val crashFile = File(logsDir, "crashes.log")
    private val engineLogFile = File(logsDir, "engine.log")
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val dateTimeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val lock = Any()

    private val _engineLogs = MutableStateFlow<List<LogEntry>>(emptyList())
    val engineLogs: StateFlow<List<LogEntry>> = _engineLogs.asStateFlow()

    private val _crashLogText = MutableStateFlow(readCrashLog())
    val crashLogText: StateFlow<String> = _crashLogText.asStateFlow()

    fun installUncaughtExceptionHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            recordCrash("UncaughtException on thread ${thread.name}", throwable)
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun log(tag: String, message: String, level: String = "INFO") {
        val ts = synchronized(lock) { timeFmt.format(Date()) }
        val entry = LogEntry(ts, level, tag, message)
        synchronized(lock) {
            val current = _engineLogs.value
            val updated = if (current.size >= 400) {
                current.drop(current.size - 399) + entry
            } else {
                current + entry
            }
            _engineLogs.value = updated
            runCatching {
                if (engineLogFile.exists() && engineLogFile.length() > 1_500_000L) {
                    val tail = engineLogFile.readLines().takeLast(300).joinToString("\n")
                    engineLogFile.writeText("$tail\n")
                }
                engineLogFile.appendText("[$ts][$level][$tag] $message\n")
            }
        }
    }

    fun recordCrash(contextLabel: String, throwable: Throwable? = null, detail: String? = null) {
        val now = synchronized(lock) { dateTimeFmt.format(Date()) }
        val trace = if (throwable != null) {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            sw.toString()
        } else {
            detail.orEmpty()
        }
        val block = buildString {
            appendLine("=== [$now] $contextLabel ===")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT})")
            appendLine(trace.trim())
            appendLine()
        }
        synchronized(lock) {
            runCatching {
                if (crashFile.exists() && crashFile.length() > 1_000_000L) {
                    val keep = crashFile.readText().takeLast(200_000)
                    crashFile.writeText(keep)
                }
                crashFile.appendText(block)
            }
            _crashLogText.value = readCrashLog()
        }
        log("CRASH", "$contextLabel: ${throwable?.message ?: detail.orEmpty()}", level = "ERR")
    }

    fun readCrashLog(): String = synchronized(lock) {
        if (crashFile.exists()) runCatching { crashFile.readText() }.getOrDefault("") else ""
    }

    fun clearEngineLogs() {
        synchronized(lock) {
            _engineLogs.value = emptyList()
            runCatching { engineLogFile.writeText("") }
        }
    }

    fun clearCrashLogs() {
        synchronized(lock) {
            runCatching { crashFile.writeText("") }
            _crashLogText.value = ""
        }
    }

    fun exportAllLogsText(): String = buildString {
        appendLine("=== MASA AI ENGINE LOGS ===")
        _engineLogs.value.forEach {
            appendLine("[${it.timestamp}][${it.level}][${it.tag}] ${it.message}")
        }
        appendLine()
        appendLine("=== MASA AI CRASH LOGS ===")
        append(readCrashLog().ifBlank { "(لا توجد أعطال مسجلة)" })
    }
}
