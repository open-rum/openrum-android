package dev.openrum.android.integrations

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewTreeObserver
import dev.openrum.android.context.AndroidContextProvider
import dev.openrum.core.OpenRUMClient
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ActivityLifecycleIntegration(
    private val application: Application,
    private val client: OpenRUMClient,
    private val contextProvider: AndroidContextProvider,
    private val captureScreens: Boolean,
    private val captureAppStart: Boolean,
    private val frameMetrics: FrameMetricsIntegration?,
) : Application.ActivityLifecycleCallbacks {
    private val startedCount = AtomicInteger(0)
    private val appStartReported = AtomicBoolean(false)
    private val activityCreatedAtMs = WeakHashMap<Activity, Long>()

    fun register() {
        application.registerActivityLifecycleCallbacks(this)
    }

    fun unregister() {
        application.unregisterActivityLifecycleCallbacks(this)
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        activityCreatedAtMs[activity] = SystemClock.uptimeMillis()
        client.addBreadcrumb("navigation", "Created ${activity.javaClass.simpleName}")
    }

    override fun onActivityStarted(activity: Activity) {
        val count = startedCount.incrementAndGet()
        if (count == 1) {
            contextProvider.setForeground(true)
            client.onAppForeground()
        }
        frameMetrics?.attach(activity)
    }

    override fun onActivityResumed(activity: Activity) {
        val screenName = activity.javaClass.simpleName
        if (captureScreens) {
            client.setScreen("/$screenName", title = activity.title?.toString(), emitPageView = true)
        }
        client.addBreadcrumb("navigation", "Resumed $screenName")
        observeFirstDraw(activity)
    }

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) {
        frameMetrics?.detachAndReport(activity)
        val count = startedCount.decrementAndGet().coerceAtLeast(0)
        if (count == 0) {
            contextProvider.setForeground(false)
            client.onAppBackground()
        }
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) {
        activityCreatedAtMs.remove(activity)
    }

    private fun observeFirstDraw(activity: Activity) {
        val decorView = activity.window?.decorView ?: return
        val createdAt = activityCreatedAtMs.remove(activity) ?: return
        val listener = object : ViewTreeObserver.OnDrawListener {
            private var fired = false
            override fun onDraw() {
                if (fired) return
                fired = true
                decorView.post {
                    try {
                        decorView.viewTreeObserver.removeOnDrawListener(this)
                    } catch (_: Exception) {
                    }
                    val now = SystemClock.uptimeMillis()
                    val ttidMs = (now - createdAt).coerceAtLeast(0).toDouble()
                    client.captureMobileVital(
                        name = "TTID",
                        value = ttidMs,
                        rating = when {
                            ttidMs < 500.0 -> "good"
                            ttidMs < 1000.0 -> "needs-improvement"
                            else -> "poor"
                        },
                    )
                    if (captureAppStart && appStartReported.compareAndSet(false, true)) {
                        val processStart = AppStartContentProvider.processStartUptimeMs
                        if (processStart > 0L && now >= processStart) {
                            val coldMs = (now - processStart).toDouble()
                            // Cap implausible pre-warmed background launches (> 60s).
                            if (coldMs <= 60_000.0) {
                                client.captureMobileVital(
                                    name = "APP_START_COLD",
                                    value = coldMs,
                                    rating = when {
                                        coldMs < 1500.0 -> "good"
                                        coldMs < 3000.0 -> "needs-improvement"
                                        else -> "poor"
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        try {
            decorView.viewTreeObserver.addOnDrawListener(listener)
        } catch (_: Exception) {
        }
    }
}
