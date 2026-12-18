package dev.openrum.android.integrations

import dev.openrum.core.OpenRUMClient
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Chains into the default `UncaughtExceptionHandler`, persists the crash envelope
 * atomically to disk without blocking on network I/O, and always delegates to the
 * previous handler.
 */
class UncaughtExceptionIntegration(
    private val client: OpenRUMClient,
) : Thread.UncaughtExceptionHandler {
    private var previousHandler: Thread.UncaughtExceptionHandler? = null
    private val handling = AtomicBoolean(false)

    fun install() {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current !== this) {
            previousHandler = current
            Thread.setDefaultUncaughtExceptionHandler(this)
        }
    }

    fun uninstall() {
        if (Thread.getDefaultUncaughtExceptionHandler() === this) {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        if (handling.compareAndSet(false, true)) {
            try {
                client.captureCrashSynchronously(throwable, mechanism = "android.uncaught_exception")
            } catch (_: Throwable) {
                // Never mask the original crash.
            }
        }
        previousHandler?.uncaughtException(thread, throwable)
    }
}
