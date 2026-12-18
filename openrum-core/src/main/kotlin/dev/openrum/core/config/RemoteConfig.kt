package dev.openrum.core.config

import java.net.HttpURLConnection
import java.net.URL

data class ApiCaptureRule(
    val method: String,
    val urlPattern: String,
    val requestHeaders: Set<String> = emptySet(),
    val responseHeaders: Set<String> = emptySet(),
    val requestBody: Boolean = false,
    val responseBody: Boolean = false,
) {
    fun matches(httpMethod: String, url: String): Boolean {
        if (method != "*" && !method.equals(httpMethod, ignoreCase = true)) return false
        val regex = Regex("^" + Regex.escape(urlPattern).replace("\\*", ".*") + "$")
        val cleanUrl = url.substringBefore('?').substringBefore('#')
        return regex.matches(cleanUrl)
    }
}

data class RemoteSdkConfig(
    val version: Long = 0,
    val refreshAfterSeconds: Int = 300,
    val eventSampleRate: Double? = null,
    val apiSampleRate: Double? = null,
    val errorSampleRate: Double? = null,
    val emergencySampleRate: Double? = null,
    val errorDedupeWindowMs: Long? = null,
    val maxErrorsPerMinute: Int? = null,
    val eventFields: Set<String> = emptySet(),
    val apiCaptureRules: List<ApiCaptureRule> = emptyList(),
)

/**
 * Fetches `/api/v1/sdk/config` with `X-OpenRUM-Key`. An unreadable response yields
 * no capture rules (fail-closed for privacy) while leaving default sampling intact.
 */
object RemoteConfigClient {
    private val numberField = { key: String -> Regex("\"$key\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)") }
    private val arrayField = { key: String -> Regex("\"$key\"\\s*:\\s*\\[([^\\]]*)\\]") }
    private val quotedToken = Regex("\"([^\"]+)\"")

    fun fetch(configUrl: String, writeKey: String, userAgent: String): RemoteSdkConfig? {
        val conn = (URL(configUrl).openConnection() as? HttpURLConnection) ?: return null
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 5_000
            conn.readTimeout = 5_000
            conn.setRequestProperty("X-OpenRUM-Key", writeKey)
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parse(body)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    internal fun parse(json: String): RemoteSdkConfig {
        fun doubleOf(key: String): Double? = numberField(key).find(json)?.groupValues?.get(1)?.toDoubleOrNull()
        fun longOf(key: String): Long? = numberField(key).find(json)?.groupValues?.get(1)?.toLongOrNull()
        fun intOf(key: String): Int? = numberField(key).find(json)?.groupValues?.get(1)?.toIntOrNull()

        val fieldsRaw = arrayField("eventFields").find(json)?.groupValues?.get(1).orEmpty()
        val eventFields = quotedToken.findAll(fieldsRaw).map { it.groupValues[1] }.toSet()

        return RemoteSdkConfig(
            version = longOf("version") ?: 0L,
            refreshAfterSeconds = (intOf("refreshAfterSeconds") ?: 300).coerceIn(30, 3600),
            eventSampleRate = doubleOf("eventSampleRate"),
            apiSampleRate = doubleOf("apiSampleRate"),
            errorSampleRate = doubleOf("errorSampleRate"),
            emergencySampleRate = doubleOf("emergencySampleRate"),
            errorDedupeWindowMs = longOf("errorDedupeWindowMs"),
            maxErrorsPerMinute = intOf("maxErrorsPerMinute"),
            eventFields = eventFields,
        )
    }
}
