package dev.openrum.android.integrations

import android.os.Debug
import android.os.Handler
import android.os.Looper
import dev.openrum.android.context.AndroidContextProvider
import dev.openrum.core.OpenRUMClient
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight main-thread watchdog detecting ANRs across API 21+.
 * Skips reporting while a debugger is attached or the app is backgrounded.
 */
class AnrWatchdogIntegration(
    private val client: OpenRUMClient,
    private val contextProvider: AndroidContextProvider,
    private val timeoutMs: Long = 5_000L,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tick = AtomicLong(0L)
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val interval = timeoutMs.coerceAtLeast(1_000L)
        thread = Thread({
            var reportedForBlock = false
            while (running.get()) {
                val before = tick.get()
                mainHandler.post { tick.incrementAndGet() }
                try {
                    Thread.sleep(interval)
                } catch (_: InterruptedException) {
                    break
                }
                if (!running.get()) break
                val after = tick.get()
                if (after == before) {
                    val inForeground = contextProvider.appContext().inForeground == true
                    if (!reportedForBlock && inForeground && !Debug.isDebuggerConnected()) {
                        reportedForBlock = true
                        val mainThread = Looper.getMainLooper().thread
                        val stack = buildString {
                            append("ApplicationNotResponding: Main thread blocked for >= ")
                            append(interval)
                            append("ms\n")
                            for (el in mainThread.stackTrace) {
                                append("\tat ").append(el.toString()).append('\n')
                            }
                        }
                        client.captureRawError(
                            name = "ApplicationNotResponding",
                            message = "Main thread blocked for at least ${interval}ms",
                            stack = stack,
                            handled = false,
                            mechanism = "android.anr",
                        )
                    }
                } else {
                    reportedForBlock = false
                }
            }
        }, "openrum-anr-watchdog").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        thread?.interrupt()
        thread = null
    }
}
