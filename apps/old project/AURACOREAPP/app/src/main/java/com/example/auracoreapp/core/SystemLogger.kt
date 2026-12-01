package com.example.auracoreapp.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LogSeverity {
    INFO, SUCCESS, WARNING, ERROR
}

data class SystemLogEntry(
    val id: String = java.util.UUID.randomUUID().toString(),
    val timestamp: String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()),
    val tag: String,
    val message: String,
    val severity: LogSeverity = LogSeverity.INFO
)

object SystemLogger {

    private val _logs = MutableStateFlow<List<SystemLogEntry>>(
        listOf(
            SystemLogEntry(
                tag = "System",
                message = "AURA Core system logging initialized.",
                severity = LogSeverity.INFO
            )
        )
    )
    val logs: StateFlow<List<SystemLogEntry>> = _logs.asStateFlow()

    fun log(tag: String, message: String, severity: LogSeverity = LogSeverity.INFO) {
        val entry = SystemLogEntry(tag = tag, message = message, severity = severity)
        _logs.value = listOf(entry) + _logs.value.take(99) // keep latest 100 entries
    }

    fun info(tag: String, message: String) = log(tag, message, LogSeverity.INFO)
    fun success(tag: String, message: String) = log(tag, message, LogSeverity.SUCCESS)
    fun warning(tag: String, message: String) = log(tag, message, LogSeverity.WARNING)
    fun error(tag: String, message: String) = log(tag, message, LogSeverity.ERROR)

    fun clear() {
        _logs.value = emptyList()
    }
}
