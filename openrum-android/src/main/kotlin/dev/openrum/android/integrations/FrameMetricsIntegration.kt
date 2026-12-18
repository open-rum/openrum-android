package dev.openrum.android.integrations

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import dev.openrum.core.OpenRUMClient
import java.util.WeakHashMap

/**
 * Tracks slow (> 16.67ms) and frozen (> 700ms) frame percentages per Activity on API 24+
 * using `Window.OnFrameMetricsAvailableListener` on a dedicated low-priority thread.
 */
class FrameMetricsIntegration(private val client: OpenRUMClient) {
    private class Counters {
        var total: Long = 0
        var slow: Long = 0
        var frozen: Long = 0
    }

    private val thread = HandlerThread("openrum-frames", Thread.MIN_PRIORITY).apply { start() }
    private val handler = Handler(thread.looper)
    private val listeners = WeakHashMap<Activity, Pair<Window.OnFrameMetricsAvailableListener, Counters>>()

    fun attach(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val window = activity.window ?: return
        synchronized(listeners) {
            if (listeners.containsKey(activity)) return
            val counters = Counters()
            val listener = Window.OnFrameMetricsAvailableListener { _, frameMetrics, _ ->
                val durationNs = frameMetrics.getMetric(FrameMetrics.TOTAL_DURATION)
                synchronized(counters) {
                    counters.total += 1
                    if (durationNs > FROZEN_THRESHOLD_NS) {
                        counters.frozen += 1
                        counters.slow += 1
                    } else if (durationNs > SLOW_THRESHOLD_NS) {
                        counters.slow += 1
                    }
                }
            }
            try {
                window.addOnFrameMetricsAvailableListener(listener, handler)
                listeners[activity] = listener to counters
            } catch (_: Exception) {
            }
        }
    }

    fun detachAndReport(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val entry = synchronized(listeners) { listeners.remove(activity) } ?: return
        try {
            activity.window?.removeOnFrameMetricsAvailableListener(entry.first)
        } catch (_: Exception) {
        }
        val (total, slow, frozen) = synchronized(entry.second) {
            Triple(entry.second.total, entry.second.slow, entry.second.frozen)
        }
        if (total < 10L) return
        val slowRate = (slow.toDouble() / total.toDouble()) * 100.0
        val frozenRate = (frozen.toDouble() / total.toDouble()) * 100.0
        client.captureMobileVital(
            name = "SLOW_FRAME_RATE",
            value = slowRate,
            rating = when {
                slowRate < 5.0 -> "good"
                slowRate < 15.0 -> "needs-improvement"
                else -> "poor"
            },
        )
        client.captureMobileVital(
            name = "FROZEN_FRAME_RATE",
            value = frozenRate,
            rating = when {
                frozenRate < 0.1 -> "good"
                frozenRate < 1.0 -> "needs-improvement"
                else -> "poor"
            },
        )
    }

    fun close() {
        thread.quitSafely()
    }

    private companion object {
        const val SLOW_THRESHOLD_NS = 16_666_667L // ~60 Hz budget
        const val FROZEN_THRESHOLD_NS = 700_000_000L // 700ms Android Vitals threshold
    }
}
