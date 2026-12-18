package dev.openrum.core.limits

import java.util.ArrayDeque

/**
 * Folds duplicate errors (same type, message, and top frame) within a sliding window
 * into `repeat_count` and bounds total errors emitted per minute.
 */
class ErrorLimiter(
    @Volatile var dedupeWindowMs: Long = 10_000L,
    @Volatile var maxErrorsPerMinute: Int = 30,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class PendingKey(val key: String, val firstSeenMs: Long, var count: Int)

    private val recentByKey = LinkedHashMap<String, PendingKey>()
    private val minuteTimestamps = ArrayDeque<Long>()

    sealed class Decision {
        data class Send(val repeatCount: Int) : Decision()
        object Folded : Decision()
        object RateLimited : Decision()
    }

    @Synchronized
    fun evaluate(errorName: String, message: String, stack: String?): Decision {
        val now = clockMs()
        pruneMinuteWindow(now)

        val key = buildKey(errorName, message, stack)
        val window = dedupeWindowMs
        if (window > 0) {
            val existing = recentByKey[key]
            if (existing != null && now - existing.firstSeenMs < window) {
                existing.count += 1
                return Decision.Folded
            }
            recentByKey[key] = PendingKey(key, now, 1)
            if (recentByKey.size > 128) {
                val oldestKey = recentByKey.keys.firstOrNull()
                if (oldestKey != null) recentByKey.remove(oldestKey)
            }
        }

        if (minuteTimestamps.size >= maxErrorsPerMinute.coerceAtLeast(1)) {
            return Decision.RateLimited
        }
        minuteTimestamps.addLast(now)
        return Decision.Send(repeatCount = 1)
    }

    @Synchronized
    fun flushFoldedCounts(): List<Pair<String, Int>> {
        val now = clockMs()
        val ready = mutableListOf<Pair<String, Int>>()
        val iterator = recentByKey.entries.iterator()
        while (iterator.hasNext()) {
            val (_, entry) = iterator.next()
            if (now - entry.firstSeenMs >= dedupeWindowMs) {
                if (entry.count > 1) {
                    ready.add(entry.key to (entry.count - 1))
                }
                iterator.remove()
            }
        }
        return ready
    }

    private fun pruneMinuteWindow(now: Long) {
        val cutoff = now - 60_000L
        while (minuteTimestamps.isNotEmpty() && minuteTimestamps.first() < cutoff) {
            minuteTimestamps.removeFirst()
        }
    }

    private fun buildKey(name: String, message: String, stack: String?): String {
        val firstFrame = stack?.lineSequence()
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("at ") }
            .orEmpty()
        return "$name|$message|$firstFrame"
    }
}
