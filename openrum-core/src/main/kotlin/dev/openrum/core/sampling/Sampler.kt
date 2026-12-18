package dev.openrum.core.sampling

import java.security.MessageDigest

data class SamplingConfig(
    val eventSampleRate: Double = 1.0,
    val apiSampleRate: Double = 0.2,
    val errorSampleRate: Double = 1.0,
    val emergencySampleRate: Double? = null,
)

/**
 * Deterministic per-session sampler matching `@openrum/browser`'s sampling model
 * so complete sessions are admitted or shed together.
 */
object Sampler {
    fun deterministicFraction(seed: String): Double {
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val value = ((digest[0].toLong() and 0xFF) shl 24) or
            ((digest[1].toLong() and 0xFF) shl 16) or
            ((digest[2].toLong() and 0xFF) shl 8) or
            (digest[3].toLong() and 0xFF)
        return (value.toDouble() / 0x1_0000_0000L.toDouble()).coerceIn(0.0, 0.999999999)
    }

    fun effectiveRate(baseRate: Double, emergencyCap: Double?): Double {
        val clamped = baseRate.coerceIn(0.0, 1.0)
        return if (emergencyCap != null) minOf(clamped, emergencyCap.coerceIn(0.0, 1.0)) else clamped
    }

    fun shouldSampleSession(sessionId: String, rate: Double): Boolean {
        val clamped = rate.coerceIn(0.0, 1.0)
        if (clamped <= 0.0) return false
        if (clamped >= 1.0) return true
        return deterministicFraction("session:$sessionId") < clamped
    }

    fun shouldSampleError(sessionId: String, eventId: String, rate: Double): Boolean {
        val clamped = rate.coerceIn(0.0, 1.0)
        if (clamped <= 0.0) return false
        if (clamped >= 1.0) return true
        return deterministicFraction("error:$sessionId:$eventId") < clamped
    }
}
