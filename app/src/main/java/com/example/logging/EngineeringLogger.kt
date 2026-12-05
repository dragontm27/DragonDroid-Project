package com.example.logging

import com.example.security.KeystoreSecretManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class LogLevel {
    INFO,
    WARN,
    ERROR,
    VERIFIED
}

enum class LogCategory {
    HOST_PROBE,
    FIRMWARE,
    STORAGE,
    FLASH,
    VM_ENGINE,
    BOOT_MANAGER,
    AI_ENGINE,
    SECURITY
}

data class EngineeringLogEntry(
    val id: Long,
    val timestampMs: Long,
    val level: LogLevel,
    val category: LogCategory,
    val message: String,
    val details: String? = null
) {
    fun formatLine(): String {
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        val time = fmt.format(Date(timestampMs))
        val detailSuffix = if (!details.isNullOrBlank()) " | $details" else ""
        return "[$time] [${category.name}] [${level.name}] $message$detailSuffix"
    }
}

class EngineeringLogger(private val maxEntries: Int = 500) {
    private val _logs = MutableStateFlow<List<EngineeringLogEntry>>(emptyList())
    val logs: StateFlow<List<EngineeringLogEntry>> = _logs.asStateFlow()
    private var nextId = 1L

    fun log(
        level: LogLevel,
        category: LogCategory,
        message: String,
        details: String? = null
    ) {
        val safeMsg = KeystoreSecretManager.redactSecret(message)
        val safeDetails = details?.let { KeystoreSecretManager.redactSecret(it) }
        val entry = EngineeringLogEntry(
            id = nextId++,
            timestampMs = System.currentTimeMillis(),
            level = level,
            category = category,
            message = safeMsg,
            details = safeDetails
        )
        _logs.update { current ->
            (listOf(entry) + current).take(maxEntries)
        }
    }

    fun clear() {
        _logs.value = emptyList()
    }
}
