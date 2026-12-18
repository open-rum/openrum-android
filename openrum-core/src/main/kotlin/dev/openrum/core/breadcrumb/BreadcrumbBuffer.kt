package dev.openrum.core.breadcrumb

import dev.openrum.core.privacy.Scrubber
import dev.openrum.core.protocol.Breadcrumb
import java.util.ArrayDeque

/** Thread-safe bounded ring buffer retaining the most recent 50 breadcrumbs. */
class BreadcrumbBuffer(private val capacity: Int = 50) {
    private val deque = ArrayDeque<Breadcrumb>(capacity)

    @Synchronized
    fun add(timestamp: String, category: String, message: String, level: String? = "info", data: Map<String, String>? = null) {
        val cat = category.trim().take(64).ifEmpty { "default" }
        val msg = Scrubber.scrubString(message.trim(), 512)
        if (msg.isEmpty()) return
        val normalizedLevel = when (level?.lowercase()) {
            "debug", "info", "warning", "error" -> level.lowercase()
            "warn" -> "warning"
            else -> "info"
        }
        val cleanData = if (data.isNullOrEmpty()) null else Scrubber.scrubAttributes(data, 20)
        if (deque.size >= capacity) {
            deque.removeFirst()
        }
        deque.addLast(
            Breadcrumb(
                timestamp = timestamp,
                category = cat,
                message = msg,
                level = normalizedLevel,
                data = cleanData,
            ),
        )
    }

    @Synchronized
    fun snapshot(): List<Breadcrumb> = ArrayList(deque)

    @Synchronized
    fun clear() {
        deque.clear()
    }
}
