package dev.openrum.android

import android.app.Application
import android.content.Context
import dev.openrum.android.context.AndroidContextProvider
import dev.openrum.android.integrations.*
import dev.openrum.android.network.AndroidConnectivityMonitor
import dev.openrum.android.storage.FileEnvelopeStore
import dev.openrum.android.storage.PrefsSessionStore
import dev.openrum.core.OpenRUMClient
import dev.openrum.core.OpenRUMLogger
import dev.openrum.core.OpenRUMOptions
import java.io.File

/**
 * Primary public entry point for OpenRUM Android SDK.
 * Safe to call from Kotlin and Java across any thread; calls before `init()` are silent no-ops.
 */
object OpenRUM {
    @Volatile
    private var activeClient: OpenRUMClient? = null
    private var lifecycleIntegration: ActivityLifecycleIntegration? = null
    private var crashIntegration: UncaughtExceptionIntegration? = null
    private var anrWatchdog: AnrWatchdogIntegration? = null
    private var connectivityMonitor: AndroidConnectivityMonitor? = null
    private var frameMetricsIntegration: FrameMetricsIntegration? = null

    @JvmStatic
    val logger: OpenRUMLogger = OpenRUMLogger { level, message, loggerName, attributes ->
        activeClient?.captureLog(level, message, loggerName, attributes)
    }

    @JvmStatic
    @Synchronized
    fun init(context: Context, configure: OpenRUMOptions.() -> Unit): OpenRUMClient {
        activeClient?.let { return it }
        val options = OpenRUMOptions().apply(configure)
        return init(context, options)
    }

    @JvmStatic
    @Synchronized
    fun init(context: Context, options: OpenRUMOptions): OpenRUMClient {
        activeClient?.let { return it }
        val appContext = context.applicationContext
        val provider = AndroidContextProvider(appContext)
        val queueDir = File(appContext.cacheDir, "openrum")
        val client = OpenRUMClient(
            options = options,
            contextProvider = provider,
            sessionStore = PrefsSessionStore(appContext),
            envelopeStore = FileEnvelopeStore(queueDir),
            isOnline = { provider.isOnline() },
        )
        activeClient = client

        if (options.captureUncaughtExceptions) {
            crashIntegration = UncaughtExceptionIntegration(client).also { it.install() }
        }
        if (options.captureAnr) {
            anrWatchdog = AnrWatchdogIntegration(client, provider, options.anrTimeoutMs).also { it.start() }
            ApplicationExitInfoIntegration.inspectPreviousExits(appContext, client)
        }
        if (options.captureFrames) {
            frameMetricsIntegration = FrameMetricsIntegration(client)
        }
        if (appContext is Application) {
            lifecycleIntegration = ActivityLifecycleIntegration(
                application = appContext,
                client = client,
                contextProvider = provider,
                captureScreens = options.captureScreens,
                captureAppStart = options.captureAppStart,
                frameMetrics = frameMetricsIntegration,
            ).also { it.register() }
        }
        connectivityMonitor = AndroidConnectivityMonitor(appContext) {
            client.onNetworkAvailable()
        }.also { it.start() }

        return client
    }

    @JvmStatic
    fun getClient(): OpenRUMClient? = activeClient

    @JvmStatic
    fun setUser(userId: String?) {
        activeClient?.setUser(userId)
    }

    @JvmStatic
    fun setTag(key: String, value: String?) {
        activeClient?.setTag(key, value)
    }

    @JvmStatic
    @JvmOverloads
    fun setScreen(route: String, title: String? = null) {
        activeClient?.setScreen(route, title = title, emitPageView = true)
    }

    /** Alias for [setScreen] matching `@openrum/browser`'s `setRoute`. */
    @JvmStatic
    fun setRoute(route: String) {
        activeClient?.setScreen(route, emitPageView = false)
    }

    @JvmStatic
    @JvmOverloads
    fun captureEvent(
        name: String,
        attributes: Map<String, String>? = null,
        measurements: Map<String, Double>? = null,
    ) {
        activeClient?.captureEvent(name, attributes, measurements)
    }

    @JvmStatic
    @JvmOverloads
    fun captureException(
        throwable: Throwable,
        handled: Boolean = true,
        mechanism: String = "android.caught_exception",
    ) {
        activeClient?.captureException(throwable, handled = handled, mechanism = mechanism)
    }

    @JvmStatic
    @JvmOverloads
    fun addBreadcrumb(
        category: String,
        message: String,
        level: String = "info",
        data: Map<String, String>? = null,
    ) {
        activeClient?.addBreadcrumb(category, message, level, data)
    }

    @JvmStatic
    fun flush() {
        activeClient?.flushAsync()
    }

    @JvmStatic
    @Synchronized
    fun close() {
        lifecycleIntegration?.unregister()
        lifecycleIntegration = null
        crashIntegration?.uninstall()
        crashIntegration = null
        anrWatchdog?.stop()
        anrWatchdog = null
        connectivityMonitor?.stop()
        connectivityMonitor = null
        frameMetricsIntegration?.close()
        frameMetricsIntegration = null
        activeClient?.close()
        activeClient = null
    }
}
