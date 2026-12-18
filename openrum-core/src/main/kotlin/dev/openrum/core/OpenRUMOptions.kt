package dev.openrum.core

import dev.openrum.core.protocol.AppContext
import dev.openrum.core.protocol.DeviceContext
import dev.openrum.core.protocol.EventContext
import dev.openrum.core.protocol.EventV1

data class EventHint(
    val originalException: Throwable? = null,
    val context: EventContext,
)

class OpenRUMOptions {
    var dsn: String = ""
    var environment: String = "production"
    var release: String? = null
    var dist: String? = null
    var eventSampleRate: Double = 1.0
    var apiSampleRate: Double = 0.2
    var errorSampleRate: Double = 1.0
    var errorDedupeWindowMs: Long = 10_000L
    var maxErrorsPerMinute: Int = 30
    var flushIntervalMs: Long = 5_000L
    var maxBatchSize: Int = 25
    var enableRemoteConfig: Boolean = true
    var captureUncaughtExceptions: Boolean = true
    var captureAnr: Boolean = true
    var anrTimeoutMs: Long = 5_000L
    var captureScreens: Boolean = true
    var captureAppStart: Boolean = true
    var captureFrames: Boolean = true
    var debug: Boolean = false
    var beforeSend: ((EventV1, EventHint) -> EventV1?)? = null
    var beforeSendLog: ((EventV1.Log) -> EventV1.Log?)? = null
}

interface ContextProvider {
    fun packageName(): String
    fun deviceContext(): DeviceContext
    fun appContext(): AppContext
}

class OpenRUMLogger(private val emit: (level: String, message: String, logger: String?, attributes: Map<String, String>?) -> Unit) {
    fun trace(message: String, attributes: Map<String, String>? = null, logger: String? = null) = emit("trace", message, logger, attributes)
    fun debug(message: String, attributes: Map<String, String>? = null, logger: String? = null) = emit("debug", message, logger, attributes)
    fun info(message: String, attributes: Map<String, String>? = null, logger: String? = null) = emit("info", message, logger, attributes)
    fun warn(message: String, attributes: Map<String, String>? = null, logger: String? = null) = emit("warn", message, logger, attributes)
    fun error(message: String, attributes: Map<String, String>? = null, logger: String? = null) = emit("error", message, logger, attributes)
    fun fatal(message: String, attributes: Map<String, String>? = null, logger: String? = null) = emit("fatal", message, logger, attributes)
}
