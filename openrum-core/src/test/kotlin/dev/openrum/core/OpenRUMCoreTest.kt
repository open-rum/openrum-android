package dev.openrum.core

import dev.openrum.core.dsn.DsnParser
import dev.openrum.core.limits.ErrorLimiter
import dev.openrum.core.privacy.Scrubber
import dev.openrum.core.protocol.*
import dev.openrum.core.session.InMemorySessionStore
import dev.openrum.core.session.SessionManager
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class OpenRUMCoreTest {
    @Test
    fun `parses DSN and removes credentials from endpoint`() {
        val parsed = DsnParser.parse("https://orr_pk_abc123@rum.example.com/ingest/v1/envelope")
        assertEquals("https://rum.example.com/ingest/v1/envelope", parsed.endpoint)
        assertEquals("orr_pk_abc123", parsed.writeKey)
        assertEquals("https://rum.example.com/api/v1/sdk/config", parsed.configEndpoint)
    }

    @Test
    fun `rejects unsafe or incomplete DSN`() {
        assertThrows(IllegalArgumentException::class.java) {
            DsnParser.parse("https://rum.example.com/ingest/v1/envelope")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DsnParser.parse("https://key:secret@rum.example.com/ingest/v1/envelope")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DsnParser.parse("https://key@rum.example.com/ingest/v1/envelope?foo=1")
        }
    }

    @Test
    fun `scrubs refused headers and sensitive JSON body fields`() {
        val headers = Scrubber.scrubHeaders(
            headers = mapOf(
                "Authorization" to "Bearer secret_token_123456",
                "X-Request-Id" to "req-42",
                "X-Api-Key" to "abc",
                "Content-Type" to "application/json",
            ),
            allowedNames = setOf("authorization", "x-request-id", "x-api-key", "content-type"),
        )
        assertEquals(mapOf("x-request-id" to "req-42", "content-type" to "application/json"), headers)

        val body = Scrubber.scrubBody(
            """{"username":"alice","password":"mySecretPassword","token":"tok_12345"}""".toByteArray(),
            "application/json",
        )
        assertNotNull(body)
        assertTrue(body!!.contains("\"username\":\"alice\""))
        assertFalse(body.contains("mySecretPassword"))
        assertFalse(body.contains("tok_12345"))
    }

    @Test
    fun `rotates session after 30 minutes idle or 24 hours active`() {
        var now = 1_000_000L
        val manager = SessionManager(InMemorySessionStore(), clockMs = { now })
        val first = manager.activeSessionId()

        now += 10 * 60 * 1000L
        assertEquals(first, manager.activeSessionId())

        now += 31 * 60 * 1000L
        val rotated = manager.activeSessionId()
        assertNotEquals(first, rotated)
    }

    @Test
    fun `folds duplicate errors within window and enforces per-minute limit`() {
        var now = 10_000L
        val limiter = ErrorLimiter(dedupeWindowMs = 10_000L, maxErrorsPerMinute = 2, clockMs = { now })

        assertTrue(limiter.evaluate("IOException", "timeout", "at a.b.c(Foo.kt:1)") is ErrorLimiter.Decision.Send)
        assertTrue(limiter.evaluate("IOException", "timeout", "at a.b.c(Foo.kt:1)") is ErrorLimiter.Decision.Folded)
        assertTrue(limiter.evaluate("IllegalStateException", "bad", "at a.b.d(Bar.kt:2)") is ErrorLimiter.Decision.Send)
        assertTrue(limiter.evaluate("RuntimeException", "third", "at a.b.e(Baz.kt:3)") is ErrorLimiter.Decision.RateLimited)
    }

    @Test
    fun `encodes envelope V1 respecting server capability negotiation`() {
        val envelope = EnvelopeV1(
            sentAt = "2026-12-18T11:00:00.000Z",
            sdk = SdkInfo("openrum-android", "0.1.0"),
            context = EventContext(
                environment = "production",
                release = "2.4.0",
                dist = "20400",
                sessionId = "11111111-1111-4111-8111-111111111111",
                pageId = "22222222-2222-4222-8222-222222222222",
                anonymousUserId = "anon-1",
                page = PageContext(url = "app://com.example.shop/orders/123", route = "/orders/:id"),
                device = DeviceContext(manufacturer = "Google", model = "Pixel 8", osName = "Android", osVersion = "14"),
                app = AppContext(packageName = "com.example.shop", versionName = "2.4.0", versionCode = "20400"),
            ),
            events = listOf(
                EventV1.PageView(
                    eventId = "33333333-3333-4333-8333-333333333333",
                    timestamp = "2026-12-18T10:59:59.000Z",
                    navigationType = "screen_change",
                ),
            ),
        )
        val full = EnvelopeJsonEncoder.encode(envelope, EnvelopeJsonEncoder.DEFAULT_FIELDS)
        assertTrue(full.contains("\"device\":"))
        assertTrue(full.contains("\"screen_change\""))

        // Older server without new capabilities falls back safely.
        val legacy = EnvelopeJsonEncoder.encode(envelope, emptySet())
        assertFalse(legacy.contains("\"device\":"))
        assertTrue(legacy.contains("\"route_change\""))
    }
}
