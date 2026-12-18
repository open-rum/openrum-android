package dev.openrum.core.protocol

/**
 * Zero-dependency, reflection-free JSON encoder for Envelope V1 payloads.
 * Strictly emits only fields allowed by `packages/protocol/schema/envelope-v1.json`.
 */
object EnvelopeJsonEncoder {
    fun encode(
        envelope: EnvelopeV1,
        supportedFields: Set<String> = DEFAULT_FIELDS,
    ): String {
        val sb = StringBuilder(512)
        sb.append('{')
        var first = true

        fun comma() {
            if (!first) sb.append(',')
            first = false
        }

        fun strField(key: String, value: String?) {
            if (value == null) return
            comma()
            appendJsonString(sb, key)
            sb.append(':')
            appendJsonString(sb, value)
        }

        strField("schema_version", envelope.schemaVersion)
        strField("sent_at", envelope.sentAt)

        comma()
        sb.append("\"sdk\":{")
        sb.append("\"name\":")
        appendJsonString(sb, envelope.sdk.name)
        sb.append(",\"version\":")
        appendJsonString(sb, envelope.sdk.version)
        sb.append('}')

        comma()
        sb.append("\"context\":")
        encodeContext(sb, envelope.context, supportedFields)

        comma()
        sb.append("\"events\":[")
        envelope.events.forEachIndexed { index, event ->
            if (index > 0) sb.append(',')
            encodeEvent(sb, event, supportedFields)
        }
        sb.append("]}")
        return sb.toString()
    }

    private fun encodeContext(sb: StringBuilder, ctx: EventContext, supportedFields: Set<String>) {
        val obj = JsonObj(sb)
        obj.str("environment", ctx.environment)
        obj.str("release", ctx.release)
        obj.str("dist", ctx.dist)
        obj.str("session_id", ctx.sessionId)
        obj.str("page_id", ctx.pageId)
        obj.str("anonymous_user_id", ctx.anonymousUserId)
        obj.str("user_id", ctx.userId)
        obj.raw("page") {
            val page = JsonObj(sb)
            page.str("url", ctx.page.url)
            page.str("route", ctx.page.route)
            page.str("title", ctx.page.title)
            page.str("referrer", ctx.page.referrer)
            page.close()
        }
        if (ctx.device != null && "device_context" in supportedFields) {
            obj.raw("device") {
                val d = JsonObj(sb)
                d.str("manufacturer", ctx.device.manufacturer)
                d.str("model", ctx.device.model)
                d.str("os_name", ctx.device.osName)
                d.str("os_version", ctx.device.osVersion)
                d.int("api_level", ctx.device.apiLevel)
                d.str("device_type", ctx.device.deviceType)
                d.int("screen_width", ctx.device.screenWidth)
                d.int("screen_height", ctx.device.screenHeight)
                d.str("locale", ctx.device.locale)
                d.str("network_type", ctx.device.networkType)
                d.close()
            }
        }
        if (ctx.app != null && "device_context" in supportedFields) {
            obj.raw("app") {
                val a = JsonObj(sb)
                a.str("package_name", ctx.app.packageName)
                a.str("version_name", ctx.app.versionName)
                a.str("version_code", ctx.app.versionCode)
                a.str("build_type", ctx.app.buildType)
                a.str("mapping_uuid", ctx.app.mappingUuid)
                a.bool("in_foreground", ctx.app.inForeground)
                a.close()
            }
        }
        if (ctx.trace != null) {
            obj.raw("trace") {
                val t = JsonObj(sb)
                t.str("trace_id", ctx.trace.traceId)
                t.str("span_id", ctx.trace.spanId)
                t.close()
            }
        }
        if (!ctx.tags.isNullOrEmpty()) {
            obj.strMap("tags", ctx.tags)
        }
        obj.close()
    }

    private fun encodeEvent(sb: StringBuilder, event: EventV1, supportedFields: Set<String>) {
        val obj = JsonObj(sb)
        obj.str("event_id", event.eventId)
        obj.str("type", event.type)
        obj.str("timestamp", event.timestamp)
        obj.num("sample_rate", event.sampleRate)
        when (event) {
            is EventV1.PageView -> {
                val nav = if (event.navigationType == "screen_change" && "screen_change" !in supportedFields) {
                    "route_change"
                } else {
                    event.navigationType
                }
                obj.str("navigation_type", nav)
            }

            is EventV1.Error -> {
                obj.raw("error") {
                    val e = JsonObj(sb)
                    e.str("name", event.error.name)
                    e.str("message", event.error.message)
                    e.str("stack", event.error.stack)
                    e.bool("handled", event.error.handled)
                    e.str("mechanism", event.error.mechanism)
                    e.close()
                }
                if (event.repeatCount != null && event.repeatCount > 1 && "repeat_count" in supportedFields) {
                    obj.int("repeat_count", event.repeatCount)
                }
                if (event.sessionSampled == false && "session_sampled" in supportedFields) {
                    obj.bool("session_sampled", false)
                }
                if (!event.fingerprint.isNullOrEmpty()) {
                    obj.strList("fingerprint", event.fingerprint)
                }
                if (!event.breadcrumbs.isNullOrEmpty()) {
                    obj.raw("breadcrumbs") {
                        sb.append('[')
                        event.breadcrumbs.forEachIndexed { idx, crumb ->
                            if (idx > 0) sb.append(',')
                            val c = JsonObj(sb)
                            c.str("timestamp", crumb.timestamp)
                            c.str("category", crumb.category)
                            c.str("message", crumb.message)
                            c.str("level", crumb.level)
                            if (!crumb.data.isNullOrEmpty()) c.strMap("data", crumb.data)
                            c.close()
                        }
                        sb.append(']')
                    }
                }
            }

            is EventV1.MobileVital -> {
                obj.raw("metric") {
                    val m = JsonObj(sb)
                    m.str("name", event.metric.name)
                    m.num("value", event.metric.value)
                    m.num("delta", event.metric.delta)
                    m.str("rating", event.metric.rating)
                    m.close()
                }
            }

            is EventV1.Api -> {
                obj.raw("request") {
                    val r = JsonObj(sb)
                    r.str("method", event.request.method)
                    r.str("url", event.request.url)
                    r.int("status", event.request.status)
                    r.num("duration_ms", event.request.durationMs)
                    r.long("transfer_size", event.request.transferSize)
                    r.str("failure", event.request.failure)
                    if (!event.request.requestHeaders.isNullOrEmpty()) r.strMap("request_headers", event.request.requestHeaders)
                    if (!event.request.responseHeaders.isNullOrEmpty()) r.strMap("response_headers", event.request.responseHeaders)
                    r.str("request_body", event.request.requestBody)
                    r.str("response_body", event.request.responseBody)
                    r.close()
                }
            }

            is EventV1.Custom -> {
                obj.str("name", event.name)
                if (!event.attributes.isNullOrEmpty()) obj.strMap("attributes", event.attributes)
                if (!event.measurements.isNullOrEmpty()) obj.numMap("measurements", event.measurements)
            }

            is EventV1.Log -> {
                obj.str("level", event.level)
                obj.str("message", event.message)
                obj.str("logger", event.logger)
                if (!event.attributes.isNullOrEmpty()) obj.strMap("attributes", event.attributes)
            }
        }
        obj.close()
    }

    val DEFAULT_FIELDS: Set<String> = setOf(
        "repeat_count",
        "session_sampled",
        "device_context",
        "screen_change",
        "mobile_vital",
    )

    private class JsonObj(private val sb: StringBuilder) {
        private var first = true

        init {
            sb.append('{')
        }

        private fun field(key: String) {
            if (!first) sb.append(',')
            first = false
            appendJsonString(sb, key)
            sb.append(':')
        }

        fun str(key: String, value: String?) {
            if (value == null) return
            field(key)
            appendJsonString(sb, value)
        }

        fun int(key: String, value: Int?) {
            if (value == null) return
            field(key)
            sb.append(value)
        }

        fun long(key: String, value: Long?) {
            if (value == null) return
            field(key)
            sb.append(value)
        }

        fun num(key: String, value: Double?) {
            if (value == null || !value.isFinite()) return
            field(key)
            if (value == value.toLong().toDouble()) {
                sb.append(value.toLong())
            } else {
                sb.append(value)
            }
        }

        fun bool(key: String, value: Boolean?) {
            if (value == null) return
            field(key)
            sb.append(value)
        }

        fun raw(key: String, writer: () -> Unit) {
            field(key)
            writer()
        }

        fun strList(key: String, values: List<String>) {
            field(key)
            sb.append('[')
            values.forEachIndexed { idx, v ->
                if (idx > 0) sb.append(',')
                appendJsonString(sb, v)
            }
            sb.append(']')
        }

        fun strMap(key: String, map: Map<String, String>) {
            field(key)
            val m = JsonObj(sb)
            for ((k, v) in map) m.str(k, v)
            m.close()
        }

        fun numMap(key: String, map: Map<String, Double>) {
            field(key)
            val m = JsonObj(sb)
            for ((k, v) in map) m.num(k, v)
            m.close()
        }

        fun close() {
            sb.append('}')
        }
    }

    internal fun appendJsonString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
    }
}
