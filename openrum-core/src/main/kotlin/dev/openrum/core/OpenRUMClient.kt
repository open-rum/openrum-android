package dev.openrum.core

import dev.openrum.core.breadcrumb.BreadcrumbBuffer
import dev.openrum.core.config.ApiCaptureRule
import dev.openrum.core.config.RemoteConfigClient
import dev.openrum.core.config.RemoteSdkConfig
import dev.openrum.core.dsn.DsnParser
import dev.openrum.core.dsn.ParsedDsn
import dev.openrum.core.limits.ErrorLimiter
import dev.openrum.core.privacy.Scrubber
import dev.openrum.core.protocol.*
import dev.openrum.core.sampling.Sampler
import dev.openrum.core.sampling.SamplingConfig
import dev.openrum.core.session.InMemorySessionStore
import dev.openrum.core.session.SessionManager
import dev.openrum.core.session.SessionStore
import dev.openrum.core.transport.*
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class OpenRUMClient(
    val options: OpenRUMOptions,
    private val contextProvider: ContextProvider,
    sessionStore: SessionStore = InMemorySessionStore(),
    private val envelopeStore: EnvelopeStore = InMemoryEnvelopeStore(),
    transportOverride: Transport? = null,
    private val sdkName: String = "openrum-android",
    private val sdkVersion: String = "0.1.0",
    private val isOnline: () -> Boolean = { true },
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    val dsn: ParsedDsn = DsnParser.parse(options.dsn)
    val sessionManager = SessionManager(sessionStore, clockMs)
    val breadcrumbs = BreadcrumbBuffer(50)
    val logger = OpenRUMLogger { level, message, loggerName, attributes ->
        captureLog(level, message, loggerName, attributes)
    }

    private val userAgent: String = buildString {
        val dev = contextProvider.deviceContext()
        val app = contextProvider.appContext()
        append("OpenRUM-Android/").append(sdkVersion)
        append(" (Android ").append(dev.osVersion ?: "0")
        if (!dev.model.isNullOrBlank()) append("; ").append(dev.model)
        if (!app.packageName.isNullOrBlank()) {
            append("; ").append(app.packageName)
            if (!app.versionName.isNullOrBlank()) append('/').append(app.versionName)
        }
        append(')')
    }

    private val transport: Transport = transportOverride ?: HttpTransport(
        endpoint = dsn.endpoint,
        writeKey = dsn.writeKey,
        userAgent = userAgent,
    )

    private val errorLimiter = ErrorLimiter(
        dedupeWindowMs = options.errorDedupeWindowMs,
        maxErrorsPerMinute = options.maxErrorsPerMinute,
        clockMs = clockMs,
    )

    private val tags = ConcurrentHashMap<String, String>()
    private val pendingEvents = ArrayList<CapturedEvent>()
    private val closed = AtomicBoolean(false)

    @Volatile private var userId: String? = null
    @Volatile private var currentRoute: String = "/"
    @Volatile private var currentTitle: String? = null
    @Volatile private var samplingConfig = SamplingConfig(
        eventSampleRate = options.eventSampleRate,
        apiSampleRate = options.apiSampleRate,
        errorSampleRate = options.errorSampleRate,
    )
    @Volatile private var supportedEventFields: Set<String> = EnvelopeJsonEncoder.DEFAULT_FIELDS
    @Volatile private var apiCaptureRules: List<ApiCaptureRule> = emptyList()
    @Volatile private var retryNotBeforeMs: Long = 0L
    @Volatile private var consecutiveRetries: Int = 0

    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "openrum-worker").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    init {
        val interval = options.flushIntervalMs.coerceAtLeast(1_000L)
        executor.scheduleWithFixedDelay({ safeRun { flushSync() } }, interval, interval, TimeUnit.MILLISECONDS)
        // Drain any persisted crash envelopes from previous runs immediately.
        executor.execute { safeRun { drainDiskQueue() } }
        if (options.enableRemoteConfig) {
            executor.execute { safeRun { refreshRemoteConfig() } }
        }
    }

    fun setUser(id: String?) {
        userId = id?.trim()?.take(128)?.takeIf { it.isNotEmpty() }
    }

    fun setTag(key: String, value: String?) {
        val cleanKey = key.trim().take(64)
        if (cleanKey.isEmpty()) return
        if (value == null) {
            tags.remove(cleanKey)
        } else if (tags.size < 20 || tags.containsKey(cleanKey)) {
            tags[cleanKey] = Scrubber.scrubString(value, 512)
        }
    }

    fun setScreen(route: String, title: String? = null, emitPageView: Boolean = true) {
        val normalized = if (route.startsWith("/")) route else "/$route"
        currentRoute = normalized.take(512)
        currentTitle = title?.take(512)
        sessionManager.rotatePageId()
        if (emitPageView) {
            capturePageView("screen_change")
        }
    }

    fun addBreadcrumb(category: String, message: String, level: String = "info", data: Map<String, String>? = null) {
        breadcrumbs.add(isoNow(), category, message, level, data)
    }

    fun capturePageView(navigationType: String = "screen_change") {
        if (closed.get()) return
        val sessionId = sessionManager.activeSessionId()
        val rate = Sampler.effectiveRate(samplingConfig.eventSampleRate, samplingConfig.emergencySampleRate)
        if (!Sampler.shouldSampleSession(sessionId, rate)) return
        enqueue(
            EventV1.PageView(
                eventId = UUID.randomUUID().toString(),
                timestamp = isoNow(),
                sampleRate = rate,
                navigationType = navigationType,
            ),
            priority = EventPriority.NORMAL,
        )
    }

    fun captureEvent(
        name: String,
        attributes: Map<String, String>? = null,
        measurements: Map<String, Double>? = null,
    ) {
        if (closed.get()) return
        val cleanName = name.trim().take(80)
        if (cleanName.isEmpty()) return
        val sessionId = sessionManager.activeSessionId()
        val rate = Sampler.effectiveRate(samplingConfig.eventSampleRate, samplingConfig.emergencySampleRate)
        if (!Sampler.shouldSampleSession(sessionId, rate)) return
        val cleanMeasurements = measurements?.entries
            ?.filter { it.key.isNotBlank() && it.value.isFinite() }
            ?.take(20)
            ?.associate { it.key.take(64) to it.value }
        enqueue(
            EventV1.Custom(
                eventId = UUID.randomUUID().toString(),
                timestamp = isoNow(),
                sampleRate = rate,
                name = cleanName,
                attributes = Scrubber.scrubAttributes(attributes, 20).ifEmpty { null },
                measurements = cleanMeasurements?.ifEmpty { null },
            ),
            priority = EventPriority.NORMAL,
        )
    }

    fun captureLog(level: String, message: String, loggerName: String? = null, attributes: Map<String, String>? = null) {
        if (closed.get()) return
        val cleanMsg = Scrubber.scrubString(message.trim(), 4096)
        if (cleanMsg.isEmpty()) return
        val normalizedLevel = when (level.lowercase()) {
            "trace", "debug", "info", "warn", "error", "fatal" -> level.lowercase()
            else -> "info"
        }
        val sessionId = sessionManager.activeSessionId()
        val rate = Sampler.effectiveRate(samplingConfig.eventSampleRate, samplingConfig.emergencySampleRate)
        if (!Sampler.shouldSampleSession(sessionId, rate)) return
        var logEvent = EventV1.Log(
            eventId = UUID.randomUUID().toString(),
            timestamp = isoNow(),
            sampleRate = rate,
            level = normalizedLevel,
            message = cleanMsg,
            logger = loggerName?.trim()?.take(80),
            attributes = Scrubber.scrubAttributes(attributes, 20).ifEmpty { null },
        )
        options.beforeSendLog?.let { hook ->
            logEvent = safeCall { hook(logEvent) } ?: return
        }
        enqueue(logEvent, priority = EventPriority.LOW)
    }

    fun captureMobileVital(name: String, value: Double, rating: String, delta: Double? = null) {
        if (closed.get() || !value.isFinite() || value < 0.0) return
        if ("mobile_vital" !in supportedEventFields) return
        val sessionId = sessionManager.activeSessionId()
        val rate = Sampler.effectiveRate(samplingConfig.eventSampleRate, samplingConfig.emergencySampleRate)
        if (!Sampler.shouldSampleSession(sessionId, rate)) return
        enqueue(
            EventV1.MobileVital(
                eventId = UUID.randomUUID().toString(),
                timestamp = isoNow(),
                sampleRate = rate,
                metric = MobileVitalMetric(name = name, value = value, delta = delta, rating = rating),
            ),
            priority = EventPriority.NORMAL,
        )
    }

    fun captureApi(details: ApiRequestDetails) {
        if (closed.get()) return
        val sessionId = sessionManager.activeSessionId()
        val isFailure = details.failure != null || (details.status != null && (details.status == 0 || details.status >= 400))
        val baseRate = if (isFailure) samplingConfig.errorSampleRate else samplingConfig.apiSampleRate
        val rate = Sampler.effectiveRate(baseRate, samplingConfig.emergencySampleRate)
        val sampled = if (isFailure) {
            Sampler.shouldSampleError(sessionId, UUID.randomUUID().toString(), rate)
        } else {
            Sampler.shouldSampleSession(sessionId, rate)
        }
        if (!sampled) return
        enqueue(
            EventV1.Api(
                eventId = UUID.randomUUID().toString(),
                timestamp = isoNow(),
                sampleRate = rate,
                request = details,
            ),
            priority = if (isFailure) EventPriority.HIGH else EventPriority.NORMAL,
        )
    }

    fun captureException(
        throwable: Throwable,
        handled: Boolean = true,
        mechanism: String = "android.caught_exception",
        fingerprint: List<String>? = null,
    ) {
        if (closed.get()) return
        val errorName = (throwable.javaClass.name.ifBlank { "Throwable" }).take(128)
        val errorMessage = Scrubber.scrubString(throwable.message.orEmpty(), 2048)
        val stack = formatStackTrace(throwable)
        captureRawError(
            name = errorName,
            message = errorMessage,
            stack = stack,
            handled = handled,
            mechanism = mechanism,
            original = throwable,
            fingerprint = fingerprint,
            persistSynchronously = false,
        )
    }

    /**
     * Synchronously serializes and atomically persists a fatal crash envelope to disk
     * without touching the network so it is guaranteed to be sent on next launch.
     */
    fun captureCrashSynchronously(throwable: Throwable, mechanism: String = "android.uncaught_exception") {
        val errorName = (throwable.javaClass.name.ifBlank { "Throwable" }).take(128)
        val errorMessage = Scrubber.scrubString(throwable.message.orEmpty(), 2048)
        val stack = formatStackTrace(throwable)
        captureRawError(
            name = errorName,
            message = errorMessage,
            stack = stack,
            handled = false,
            mechanism = mechanism,
            original = throwable,
            fingerprint = null,
            persistSynchronously = true,
        )
    }

    fun captureRawError(
        name: String,
        message: String,
        stack: String?,
        handled: Boolean,
        mechanism: String,
        timestampIso: String? = null,
        original: Throwable? = null,
        fingerprint: List<String>? = null,
        persistSynchronously: Boolean = false,
    ) {
        if (closed.get()) return
        val sessionId = sessionManager.activeSessionId()
        val eventId = UUID.randomUUID().toString()
        val errorRate = Sampler.effectiveRate(samplingConfig.errorSampleRate, samplingConfig.emergencySampleRate)
        if (!Sampler.shouldSampleError(sessionId, eventId, errorRate)) return

        if (!persistSynchronously) {
            when (errorLimiter.evaluate(name, message, stack)) {
                is ErrorLimiter.Decision.Folded, ErrorLimiter.Decision.RateLimited -> return
                is ErrorLimiter.Decision.Send -> Unit
            }
        }
        val eventRate = Sampler.effectiveRate(samplingConfig.eventSampleRate, samplingConfig.emergencySampleRate)
        val sessionSampled = Sampler.shouldSampleSession(sessionId, eventRate)

        val event = EventV1.Error(
            eventId = eventId,
            timestamp = timestampIso ?: isoNow(),
            sampleRate = errorRate,
            error = ErrorDetails(
                name = name.take(128),
                message = Scrubber.scrubString(message, 2048),
                stack = stack?.take(65536),
                handled = handled,
                mechanism = mechanism.take(64),
            ),
            sessionSampled = if (sessionSampled) null else false,
            fingerprint = fingerprint?.take(10),
            breadcrumbs = breadcrumbs.snapshot().ifEmpty { null },
        )

        if (persistSynchronously) {
            val ctx = buildContext(sessionId)
            val finalEvent = applyBeforeSend(event, original, ctx) ?: return
            val envelope = EnvelopeV1(
                sentAt = isoNow(),
                sdk = SdkInfo(sdkName, sdkVersion),
                context = ctx,
                events = listOf(finalEvent),
            )
            val json = EnvelopeJsonEncoder.encode(envelope, supportedEventFields)
            envelopeStore.write(
                StoredEnvelope(
                    id = "crash_${clockMs()}_${UUID.randomUUID()}",
                    payloadJson = json,
                    priority = EventPriority.CRITICAL,
                    createdAtMs = clockMs(),
                ),
            )
        } else {
            enqueue(event, priority = EventPriority.HIGH, original = original)
        }
    }

    fun matchingCaptureRule(method: String, url: String): ApiCaptureRule? =
        apiCaptureRules.firstOrNull { it.matches(method, url) }

    fun isOwnMonitoringEndpoint(url: String): Boolean =
        url.startsWith(dsn.endpoint) || url.startsWith(dsn.configEndpoint)

    fun onAppBackground() {
        sessionManager.onBackground()
        addBreadcrumb("app.lifecycle", "Application entered background")
        flushAsync()
    }

    fun onAppForeground() {
        val rotated = sessionManager.onForeground()
        addBreadcrumb("app.lifecycle", if (rotated) "New session started in foreground" else "Application entered foreground")
    }

    fun onNetworkAvailable() {
        retryNotBeforeMs = 0L
        flushAsync()
    }

    fun flushAsync() {
        if (closed.get()) return
        executor.execute { safeRun { flushSync() } }
    }

    fun flushSync() {
        val batch = synchronized(pendingEvents) {
            if (pendingEvents.isEmpty()) emptyList() else ArrayList(pendingEvents).also { pendingEvents.clear() }
        }
        if (batch.isNotEmpty()) {
            persistBatches(batch)
        }
        drainDiskQueue()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        safeRun { flushSync() }
        executor.shutdown()
        try {
            executor.awaitTermination(2, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun enqueue(event: EventV1, priority: EventPriority, original: Throwable? = null) {
        val ctx = buildContext(sessionManager.activeSessionId())
        val finalEvent = applyBeforeSend(event, original, ctx) ?: return
        val shouldFlush: Boolean
        synchronized(pendingEvents) {
            pendingEvents.add(CapturedEvent(ctx, finalEvent, priority))
            shouldFlush = pendingEvents.size >= options.maxBatchSize
        }
        if (shouldFlush) flushAsync()
    }

    private fun applyBeforeSend(event: EventV1, original: Throwable?, ctx: EventContext): EventV1? {
        val hook = options.beforeSend ?: return event
        return safeCall { hook(event, EventHint(original, ctx)) }
    }

    private fun persistBatches(items: List<CapturedEvent>) {
        // Group consecutive events sharing the same page/session context into batches of up to 100.
        var index = 0
        while (index < items.size) {
            val first = items[index]
            val group = ArrayList<EventV1>()
            var maxPriority = first.priority
            while (index < items.size && group.size < 100 && items[index].context == first.context) {
                group.add(items[index].event)
                if (items[index].priority.weight > maxPriority.weight) {
                    maxPriority = items[index].priority
                }
                index++
            }
            val envelope = EnvelopeV1(
                sentAt = isoNow(),
                sdk = SdkInfo(sdkName, sdkVersion),
                context = first.context,
                events = group,
            )
            val json = EnvelopeJsonEncoder.encode(envelope, supportedEventFields)
            envelopeStore.write(
                StoredEnvelope(
                    id = "batch_${clockMs()}_${UUID.randomUUID()}",
                    payloadJson = json,
                    priority = maxPriority,
                    createdAtMs = clockMs(),
                ),
            )
        }
    }

    private fun drainDiskQueue() {
        if (!isOnline() || clockMs() < retryNotBeforeMs) return
        val items = envelopeStore.peek(10)
        for (item in items) {
            if (!isOnline()) break
            when (val outcome = transport.send(item.payloadJson)) {
                DeliveryOutcome.Accepted -> {
                    consecutiveRetries = 0
                    retryNotBeforeMs = 0L
                    envelopeStore.delete(item.id)
                }

                DeliveryOutcome.HardStop -> {
                    // Server asked clients to drain queues cleanly during storage emergency.
                    consecutiveRetries = 0
                    envelopeStore.delete(item.id)
                }

                is DeliveryOutcome.PermanentFailure -> {
                    envelopeStore.delete(item.id)
                }

                is DeliveryOutcome.Retryable -> {
                    consecutiveRetries = (consecutiveRetries + 1).coerceAtMost(6)
                    val backoffMs = outcome.retryAfterMs ?: (1_000L shl consecutiveRetries).coerceAtMost(60_000L)
                    retryNotBeforeMs = clockMs() + backoffMs
                    break
                }
            }
        }
    }

    private fun refreshRemoteConfig() {
        val remote: RemoteSdkConfig = RemoteConfigClient.fetch(dsn.configEndpoint, dsn.writeKey, userAgent) ?: return
        samplingConfig = SamplingConfig(
            eventSampleRate = remote.eventSampleRate ?: options.eventSampleRate,
            apiSampleRate = remote.apiSampleRate ?: options.apiSampleRate,
            errorSampleRate = remote.errorSampleRate ?: options.errorSampleRate,
            emergencySampleRate = remote.emergencySampleRate,
        )
        remote.errorDedupeWindowMs?.let { errorLimiter.dedupeWindowMs = it }
        remote.maxErrorsPerMinute?.let { errorLimiter.maxErrorsPerMinute = it }
        if (remote.eventFields.isNotEmpty()) {
            supportedEventFields = remote.eventFields
        }
        apiCaptureRules = remote.apiCaptureRules
        if (!closed.get()) {
            executor.schedule({ safeRun { refreshRemoteConfig() } }, remote.refreshAfterSeconds.toLong(), TimeUnit.SECONDS)
        }
    }

    private fun buildContext(sessionId: String): EventContext {
        val pkg = contextProvider.packageName().lowercase().ifBlank { "app" }
        val app = contextProvider.appContext()
        val dev = contextProvider.deviceContext()
        val route = currentRoute.ifBlank { "/" }
        return EventContext(
            environment = options.environment,
            release = options.release ?: app.versionName,
            dist = options.dist ?: app.versionCode,
            sessionId = sessionId,
            pageId = sessionManager.currentPageId(),
            anonymousUserId = sessionManager.anonymousUserId,
            userId = userId,
            page = PageContext(
                url = "app://$pkg$route",
                route = route,
                title = currentTitle,
            ),
            device = dev,
            app = app,
            tags = if (tags.isEmpty()) null else HashMap(tags),
        )
    }

    private fun formatStackTrace(throwable: Throwable): String {
        val writer = StringWriter(1024)
        throwable.printStackTrace(PrintWriter(writer))
        return writer.toString().take(65536)
    }

    private fun isoNow(): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        formatter.timeZone = TimeZone.getTimeZone("UTC")
        return formatter.format(Date(clockMs()))
    }

    private inline fun safeRun(block: () -> Unit) {
        try {
            block()
        } catch (err: Throwable) {
            if (options.debug) err.printStackTrace()
        }
    }

    private inline fun <T> safeCall(block: () -> T): T? = try {
        block()
    } catch (err: Throwable) {
        if (options.debug) err.printStackTrace()
        null
    }
}
