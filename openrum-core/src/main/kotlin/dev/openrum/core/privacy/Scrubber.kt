package dev.openrum.core.privacy

/**
 * Client-side privacy scrubbing aligned with OpenRUM's server-side rules
 * (`internal/privacy/headers.go` and `internal/privacy/body.go`).
 */
object Scrubber {
    const val MAX_HEADERS = 20
    const val MAX_HEADER_NAME_BYTES = 64
    const val MAX_HEADER_VALUE_BYTES = 256
    const val MAX_BODY_READ_BYTES = 64 * 1024
    const val MAX_BODY_KEPT_BYTES = 4 * 1024
    const val REDACTED = "[redacted]"
    const val TRUNCATED_SUFFIX = "…[truncated]"

    private val refusedHeaderFragments = listOf(
        "auth", "cookie", "token", "secret", "password", "passwd",
        "apikey", "accesskey", "session", "csrf", "xsrf", "signature",
        "credential", "forwardedfor", "realip", "clientip", "email", "phone",
    )

    private val sensitiveBodyFragments = listOf(
        "password", "passwd", "passphrase", "secret", "token", "apikey",
        "accesskey", "cookie", "session", "csrf", "xsrf", "signature",
        "credential", "authorization", "creditcard", "cardnumber", "cvv",
        "ssn", "privatekey",
    )

    private val bearerPattern = Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]{8,}""")
    private val emailPattern = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val jwtPattern = Regex("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b""")
    private val jsonSensitiveKeyPattern = Regex(
        """("([^"\\]{1,64})"\s*:\s*)("(?:[^"\\]|\\.)*"|\d+(?:\.\d+)?|true|false)""",
    )

    fun isRefusedHeaderName(name: String): Boolean {
        val compact = name.lowercase().filter { it.isLetterOrDigit() }
        return refusedHeaderFragments.any { compact.contains(it) }
    }

    fun isSensitiveBodyKey(key: String): Boolean {
        val compact = key.lowercase().filter { it.isLetterOrDigit() }
        return sensitiveBodyFragments.any { compact.contains(it) }
    }

    fun scrubString(input: String, maxLength: Int): String {
        if (input.isEmpty()) return ""
        var cleaned = jwtPattern.replace(input, REDACTED)
        cleaned = bearerPattern.replace(cleaned, "Bearer $REDACTED")
        cleaned = emailPattern.replace(cleaned, REDACTED)
        return if (cleaned.length > maxLength) cleaned.substring(0, maxLength) else cleaned
    }

    fun scrubAttributes(input: Map<String, String>?, maxEntries: Int = 20): Map<String, String> {
        if (input.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>(minOf(input.size, maxEntries))
        for ((rawKey, rawValue) in input) {
            if (result.size >= maxEntries) break
            val key = rawKey.trim().take(64)
            if (key.isEmpty()) continue
            result[key] = if (isSensitiveBodyKey(key)) REDACTED else scrubString(rawValue, 512)
        }
        return result
    }

    fun scrubHeaders(headers: Map<String, String>, allowedNames: Set<String>): Map<String, String> {
        if (headers.isEmpty() || allowedNames.isEmpty()) return emptyMap()
        val normalizedAllow = allowedNames.map { it.lowercase() }.toSet()
        val result = LinkedHashMap<String, String>()
        for ((name, value) in headers) {
            if (result.size >= MAX_HEADERS) break
            val lower = name.trim().lowercase()
            if (lower.isEmpty() || lower.length > MAX_HEADER_NAME_BYTES) continue
            if (lower !in normalizedAllow || isRefusedHeaderName(lower)) continue
            result[lower] = scrubString(value.trim(), MAX_HEADER_VALUE_BYTES)
        }
        return result
    }

    fun scrubBody(rawBytes: ByteArray?, contentType: String?): String? {
        if (rawBytes == null || rawBytes.isEmpty()) return null
        val ct = contentType?.lowercase().orEmpty()
        val isTextual = ct.contains("json") || ct.startsWith("text/") || ct.contains("x-www-form-urlencoded")
        if (!isTextual) return "[omitted: unsupported content-type]"
        if (rawBytes.size > MAX_BODY_READ_BYTES) {
            return "[omitted: body exceeds ${MAX_BODY_READ_BYTES / 1024} KB]"
        }
        var text = rawBytes.toString(Charsets.UTF_8)
        if (ct.contains("json")) {
            text = jsonSensitiveKeyPattern.replace(text) { m ->
                val key = m.groupValues[2]
                if (isSensitiveBodyKey(key)) "${m.groupValues[1]}\"$REDACTED\"" else m.value
            }
        } else if (ct.contains("x-www-form-urlencoded")) {
            text = text.split('&').joinToString("&") { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0 && isSensitiveBodyKey(pair.substring(0, eq))) {
                    "${pair.substring(0, eq)}=$REDACTED"
                } else {
                    pair
                }
            }
        }
        text = scrubString(text, MAX_BODY_READ_BYTES)
        val encoded = text.toByteArray(Charsets.UTF_8)
        if (encoded.size <= MAX_BODY_KEPT_BYTES) return text
        val cutLength = MAX_BODY_KEPT_BYTES - TRUNCATED_SUFFIX.toByteArray(Charsets.UTF_8).size
        return String(encoded, 0, cutLength.coerceAtLeast(0), Charsets.UTF_8) + TRUNCATED_SUFFIX
    }
}
