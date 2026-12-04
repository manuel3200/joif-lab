package com.joif.lab.logging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR
}

data class LabLogEntry(
    val timestampMs: Long,
    val level: LogLevel,
    val tag: String,
    val message: String
)

object LogSanitizer {
    private val uuidRegex = Regex(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    )
    private val jsonSecretRegex = Regex(
        "(\"(?:password|uuid|secret|token|bearer|key)\"\\s*:\\s*\")([^\"]+)(\")",
        RegexOption.IGNORE_CASE
    )
    private val authHeaderRegex = Regex(
        "(Authorization\\s*:\\s*(?:Bearer|Basic)\\s+)([^\\r\\n]+)",
        RegexOption.IGNORE_CASE
    )

    fun sanitize(input: String, extraSecrets: List<String> = emptyList()): String {
        var out = input
        extraSecrets.filter { it.length >= 4 }.forEach { secret ->
            out = out.replace(secret, "[REDACTED]")
        }
        out = out.replace(jsonSecretRegex, "$1[REDACTED]$3")
        out = out.replace(authHeaderRegex, "$1[REDACTED]")
        out = out.replace(uuidRegex) { match ->
            val v = match.value
            "${v.take(4)}****-****-****-${v.takeLast(4)}"
        }
        return out
    }
}

object LabLogger {
    private const val MAX_ENTRIES = 600
    private val lock = Any()
    private val buffer = ArrayDeque<LabLogEntry>(MAX_ENTRIES)
    private val _entries = MutableStateFlow<List<LabLogEntry>>(emptyList())
    val entries: StateFlow<List<LabLogEntry>> = _entries.asStateFlow()

    fun log(level: LogLevel, tag: String, message: String) {
        val entry = LabLogEntry(
            timestampMs = System.currentTimeMillis(),
            level = level,
            tag = tag,
            message = LogSanitizer.sanitize(message)
        )
        synchronized(lock) {
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _entries.value = buffer.toList()
        }
    }

    fun i(tag: String, message: String) = log(LogLevel.INFO, tag, message)
    fun w(tag: String, message: String) = log(LogLevel.WARN, tag, message)
    fun e(tag: String, message: String) = log(LogLevel.ERROR, tag, message)
    fun d(tag: String, message: String) = log(LogLevel.DEBUG, tag, message)

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
        }
    }

    fun exportSanitized(extraSecrets: List<String> = emptyList()): String {
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        val snapshot = synchronized(lock) { buffer.toList() }
        return buildString {
            appendLine("# JOIF-lab sanitized log export")
            snapshot.forEach { entry ->
                val ts = fmt.format(Date(entry.timestampMs))
                val msg = LogSanitizer.sanitize(entry.message, extraSecrets)
                appendLine("[$ts] [${entry.level.name}] [${entry.tag}] $msg")
            }
        }
    }
}
