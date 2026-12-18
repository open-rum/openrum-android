package dev.openrum.core.protocol

/**
 * Strongly-typed data classes mirroring `packages/protocol/schema/envelope-v1.json`.
 */
data class EnvelopeV1(
    val schemaVersion: String = "1.0",
    val sentAt: String,
    val sdk: SdkInfo,
    val context: EventContext,
    val events: List<EventV1>,
)

data class SdkInfo(
    val name: String,
    val version: String,
)

data class EventContext(
    val environment: String,
    val release: String? = null,
    val dist: String? = null,
    val sessionId: String,
    val pageId: String,
    val anonymousUserId: String,
    val userId: String? = null,
    val page: PageContext,
    val device: DeviceContext? = null,
    val app: AppContext? = null,
    val trace: TraceContext? = null,
    val tags: Map<String, String>? = null,
)

data class PageContext(
    val url: String,
    val route: String? = null,
    val title: String? = null,
    val referrer: String? = null,
)

data class DeviceContext(
    val manufacturer: String? = null,
    val model: String? = null,
    val osName: String? = null,
    val osVersion: String? = null,
    val apiLevel: Int? = null,
    val deviceType: String? = null,
    val screenWidth: Int? = null,
    val screenHeight: Int? = null,
    val locale: String? = null,
    val networkType: String? = null,
)

data class AppContext(
    val packageName: String? = null,
    val versionName: String? = null,
    val versionCode: String? = null,
    val buildType: String? = null,
    val mappingUuid: String? = null,
    val inForeground: Boolean? = null,
)

data class TraceContext(
    val traceId: String,
    val spanId: String? = null,
)

data class Breadcrumb(
    val timestamp: String,
    val category: String,
    val message: String,
    val level: String? = null,
    val data: Map<String, String>? = null,
)

data class ErrorDetails(
    val name: String,
    val message: String,
    val stack: String? = null,
    val handled: Boolean,
    val mechanism: String? = null,
)

data class MobileVitalMetric(
    val name: String,
    val value: Double,
    val delta: Double? = null,
    val rating: String,
)

data class ApiRequestDetails(
    val method: String,
    val url: String,
    val status: Int? = null,
    val durationMs: Double,
    val transferSize: Long? = null,
    val failure: String? = null,
    val requestHeaders: Map<String, String>? = null,
    val responseHeaders: Map<String, String>? = null,
    val requestBody: String? = null,
    val responseBody: String? = null,
)

sealed class EventV1 {
    abstract val eventId: String
    abstract val type: String
    abstract val timestamp: String
    abstract val sampleRate: Double?

    data class PageView(
        override val eventId: String,
        override val timestamp: String,
        override val sampleRate: Double? = null,
        val navigationType: String = "screen_change",
    ) : EventV1() {
        override val type: String = "page_view"
    }

    data class Error(
        override val eventId: String,
        override val timestamp: String,
        override val sampleRate: Double? = null,
        val error: ErrorDetails,
        val repeatCount: Int? = null,
        val sessionSampled: Boolean? = null,
        val fingerprint: List<String>? = null,
        val breadcrumbs: List<Breadcrumb>? = null,
    ) : EventV1() {
        override val type: String = "error"
    }

    data class MobileVital(
        override val eventId: String,
        override val timestamp: String,
        override val sampleRate: Double? = null,
        val metric: MobileVitalMetric,
    ) : EventV1() {
        override val type: String = "mobile_vital"
    }

    data class Api(
        override val eventId: String,
        override val timestamp: String,
        override val sampleRate: Double? = null,
        val request: ApiRequestDetails,
    ) : EventV1() {
        override val type: String = "api"
    }

    data class Custom(
        override val eventId: String,
        override val timestamp: String,
        override val sampleRate: Double? = null,
        val name: String,
        val attributes: Map<String, String>? = null,
        val measurements: Map<String, Double>? = null,
    ) : EventV1() {
        override val type: String = "custom"
    }

    data class Log(
        override val eventId: String,
        override val timestamp: String,
        override val sampleRate: Double? = null,
        val level: String,
        val message: String,
        val logger: String? = null,
        val attributes: Map<String, String>? = null,
    ) : EventV1() {
        override val type: String = "log"
    }
}

enum class EventPriority(val weight: Int) {
    LOW(0),
    NORMAL(1),
    HIGH(2),
    CRITICAL(3),
}

data class CapturedEvent(
    val context: EventContext,
    val event: EventV1,
    val priority: EventPriority,
)
