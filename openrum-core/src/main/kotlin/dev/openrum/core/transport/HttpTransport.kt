package dev.openrum.core.transport

import dev.openrum.core.protocol.EventPriority
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPOutputStream

data class StoredEnvelope(
    val id: String,
    val payloadJson: String,
    val priority: EventPriority,
    val createdAtMs: Long,
)

interface EnvelopeStore {
    fun write(envelope: StoredEnvelope)
    fun peek(limit: Int): List<StoredEnvelope>
    fun delete(id: String)
    fun size(): Int
}

class InMemoryEnvelopeStore(private val maxEntries: Int = 100) : EnvelopeStore {
    private val items = ArrayList<StoredEnvelope>()

    @Synchronized
    override fun write(envelope: StoredEnvelope) {
        if (items.size >= maxEntries) {
            val dropIndex = items.indices.minByOrNull { items[it].priority.weight } ?: 0
            if (items[dropIndex].priority.weight <= envelope.priority.weight) {
                items.removeAt(dropIndex)
            } else {
                return
            }
        }
        items.add(envelope)
    }

    @Synchronized
    override fun peek(limit: Int): List<StoredEnvelope> =
        items.sortedWith(compareByDescending<StoredEnvelope> { it.priority.weight }.thenBy { it.createdAtMs })
            .take(limit)

    @Synchronized
    override fun delete(id: String) {
        items.removeAll { it.id == id }
    }

    @Synchronized
    override fun size(): Int = items.size
}

sealed class DeliveryOutcome {
    object Accepted : DeliveryOutcome()
    object HardStop : DeliveryOutcome()
    data class Retryable(val retryAfterMs: Long? = null) : DeliveryOutcome()
    data class PermanentFailure(val statusCode: Int) : DeliveryOutcome()
}

interface Transport {
    fun send(payloadJson: String): DeliveryOutcome
}

/**
 * Dependency-free HTTP transport using standard `HttpURLConnection` with gzip
 * compression, `X-OpenRUM-Key` auth, `Retry-After` handling, and storage hard-stop support.
 */
class HttpTransport(
    private val endpoint: String,
    private val writeKey: String,
    private val userAgent: String,
    private val gzipEnabled: Boolean = true,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
) : Transport {
    override fun send(payloadJson: String): DeliveryOutcome {
        val raw = payloadJson.toByteArray(Charsets.UTF_8)
        val useGzip = gzipEnabled && raw.size >= 512
        val body = if (useGzip) gzip(raw) else raw
        val conn = (URL(endpoint).openConnection() as? HttpURLConnection)
            ?: return DeliveryOutcome.Retryable()
        return try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("X-OpenRUM-Key", writeKey)
            conn.setRequestProperty("User-Agent", userAgent)
            if (useGzip) {
                conn.setRequestProperty("Content-Encoding", "gzip")
            }
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }

            val code = conn.responseCode
            val storagePressure = conn.getHeaderField("X-OpenRUM-Storage-Pressure")
            val retryAfterSeconds = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
            // Drain body so keep-alive sockets can be reused cleanly.
            try {
                (if (code in 200..399) conn.inputStream else conn.errorStream)?.use { it.readBytes() }
            } catch (_: Exception) {
            }

            when {
                storagePressure.equals("hard-stop", ignoreCase = true) -> DeliveryOutcome.HardStop
                code == 202 || code == 207 || code in 200..299 -> DeliveryOutcome.Accepted
                code == 429 || code == 503 || code >= 500 -> DeliveryOutcome.Retryable(retryAfterSeconds?.times(1000L))
                code == 401 || code == 403 || code == 400 || code == 413 || code == 415 ->
                    DeliveryOutcome.PermanentFailure(code)
                else -> DeliveryOutcome.Retryable()
            }
        } catch (_: Exception) {
            DeliveryOutcome.Retryable()
        } finally {
            conn.disconnect()
        }
    }

    private fun gzip(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(input.size / 2)
        GZIPOutputStream(out).use { it.write(input) }
        return out.toByteArray()
    }
}
