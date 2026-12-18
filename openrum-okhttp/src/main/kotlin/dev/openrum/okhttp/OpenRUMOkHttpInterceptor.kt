package dev.openrum.okhttp

import dev.openrum.android.OpenRUM
import dev.openrum.core.OpenRUMClient
import dev.openrum.core.privacy.Scrubber
import dev.openrum.core.protocol.ApiRequestDetails
import okhttp3.Interceptor
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.security.SecureRandom

/**
 * OkHttp interceptor capturing API timing, status codes, failure classes, optional
 * W3C `traceparent` headers, and server-governed opt-in header/body snapshots.
 */
class OpenRUMOkHttpInterceptor(
    private val tracePropagationTargets: List<String> = emptyList(),
    private val clientProvider: () -> OpenRUMClient? = { OpenRUM.getClient() },
) : Interceptor {
    private val random = SecureRandom()

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val client = clientProvider() ?: return chain.proceed(originalRequest)
        val urlString = originalRequest.url.toString()
        // Never self-instrument OpenRUM's own ingest or config endpoints.
        if (client.isOwnMonitoringEndpoint(urlString)) {
            return chain.proceed(originalRequest)
        }

        val request = if (shouldPropagateTrace(originalRequest.url.host) && originalRequest.header("traceparent") == null) {
            originalRequest.newBuilder()
                .header("traceparent", generateTraceParent())
                .build()
        } else {
            originalRequest
        }

        val method = normalizeMethod(request.method)
        val rule = client.matchingCaptureRule(method, urlString)
        val reqHeaders = if (rule != null && rule.requestHeaders.isNotEmpty()) {
            Scrubber.scrubHeaders(headersToMap(request.headers), rule.requestHeaders).ifEmpty { null }
        } else null
        val reqBody = if (rule != null && rule.requestBody) {
            readRequestBody(request)
        } else null

        val startNs = System.nanoTime()
        return try {
            val response = chain.proceed(request)
            val durationMs = (System.nanoTime() - startNs) / 1_000_000.0
            val resHeaders = if (rule != null && rule.responseHeaders.isNotEmpty()) {
                Scrubber.scrubHeaders(headersToMap(response.headers), rule.responseHeaders).ifEmpty { null }
            } else null
            val resBody = if (rule != null && rule.responseBody) {
                readResponseBody(response)
            } else null
            val contentLength = response.body?.contentLength()?.takeIf { it >= 0L }
            val failure = if (response.code >= 400) "http" else null

            client.captureApi(
                ApiRequestDetails(
                    method = method,
                    url = urlString.substringBefore('?').substringBefore('#').take(2048),
                    status = response.code,
                    durationMs = durationMs,
                    transferSize = contentLength,
                    failure = failure,
                    requestHeaders = reqHeaders,
                    responseHeaders = resHeaders,
                    requestBody = reqBody,
                    responseBody = resBody,
                ),
            )
            client.addBreadcrumb(
                category = "http",
                message = "$method ${request.url.encodedPath} -> ${response.code}",
                level = if (response.code >= 400) "error" else "info",
            )
            response
        } catch (err: IOException) {
            val durationMs = (System.nanoTime() - startNs) / 1_000_000.0
            val failure = when {
                chain.call().isCanceled() -> "abort"
                err is InterruptedIOException -> "timeout"
                else -> "network"
            }
            client.captureApi(
                ApiRequestDetails(
                    method = method,
                    url = urlString.substringBefore('?').substringBefore('#').take(2048),
                    status = 0,
                    durationMs = durationMs,
                    failure = failure,
                    requestHeaders = reqHeaders,
                    requestBody = reqBody,
                ),
            )
            client.addBreadcrumb(
                category = "http",
                message = "$method ${request.url.encodedPath} failed ($failure)",
                level = "error",
            )
            throw err
        }
    }

    private fun shouldPropagateTrace(host: String): Boolean =
        tracePropagationTargets.any { target ->
            host.equals(target, ignoreCase = true) || host.endsWith(".$target", ignoreCase = true)
        }

    private fun generateTraceParent(): String {
        val traceBytes = ByteArray(16).also { random.nextBytes(it) }
        val spanBytes = ByteArray(8).also { random.nextBytes(it) }
        return "00-${traceBytes.toHex()}-${spanBytes.toHex()}-01"
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun normalizeMethod(raw: String): String = when (val upper = raw.uppercase()) {
        "GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS" -> upper
        else -> "GET"
    }

    private fun headersToMap(headers: okhttp3.Headers): Map<String, String> {
        val map = LinkedHashMap<String, String>(headers.size)
        for (i in 0 until headers.size) {
            map[headers.name(i)] = headers.value(i)
        }
        return map
    }

    private fun readRequestBody(request: okhttp3.Request): String? {
        val body = request.body ?: return null
        if (body.isOneShot()) return "[omitted: streaming body]"
        val contentType = body.contentType()?.toString()
        val len = body.contentLength()
        if (len > Scrubber.MAX_BODY_READ_BYTES) {
            return "[omitted: body exceeds ${Scrubber.MAX_BODY_READ_BYTES / 1024} KB]"
        }
        return try {
            val buffer = Buffer()
            body.writeTo(buffer)
            Scrubber.scrubBody(buffer.readByteArray(), contentType)
        } catch (_: Exception) {
            null
        }
    }

    private fun readResponseBody(response: Response): String? {
        return try {
            val peeked = response.peekBody((Scrubber.MAX_BODY_READ_BYTES + 1).toLong())
            Scrubber.scrubBody(peeked.bytes(), response.body?.contentType()?.toString())
        } catch (_: Exception) {
            null
        }
    }
}
