package dev.openrum.core.session

import java.util.UUID

interface SessionStore {
    fun getAnonymousUserId(): String?
    fun saveAnonymousUserId(id: String)
    fun getSessionState(): PersistedSession?
    fun saveSessionState(state: PersistedSession)
}

data class PersistedSession(
    val sessionId: String,
    val startedAtMs: Long,
    val lastActivityAtMs: Long,
)

class InMemorySessionStore : SessionStore {
    private var anonId: String? = null
    private var state: PersistedSession? = null
    override fun getAnonymousUserId(): String? = anonId
    override fun saveAnonymousUserId(id: String) { anonId = id }
    override fun getSessionState(): PersistedSession? = state
    override fun saveSessionState(state: PersistedSession) { this.state = state }
}

/**
 * Enforces OpenRUM's session boundary rules:
 * - Rotates after 30 minutes of inactivity.
 * - Rotates after 24 hours of continuous activity.
 * - Keeps `anonymous_user_id` stable across launches.
 */
class SessionManager(
    private val store: SessionStore,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val uuidFactory: () -> String = { UUID.randomUUID().toString() },
    private val idleTimeoutMs: Long = 30L * 60L * 1000L,
    private val maxDurationMs: Long = 24L * 60L * 60L * 1000L,
) {
    val anonymousUserId: String
    private var currentSession: PersistedSession
    private var currentPageId: String = uuidFactory()

    init {
        val existingAnon = store.getAnonymousUserId()
        anonymousUserId = if (!existingAnon.isNullOrBlank()) {
            existingAnon
        } else {
            uuidFactory().also { store.saveAnonymousUserId(it) }
        }
        val now = clockMs()
        val persisted = store.getSessionState()
        currentSession = if (persisted != null && !isExpired(persisted, now)) {
            persisted.copy(lastActivityAtMs = now).also { store.saveSessionState(it) }
        } else {
            PersistedSession(uuidFactory(), now, now).also { store.saveSessionState(it) }
        }
    }

    @Synchronized
    fun activeSessionId(): String {
        val now = clockMs()
        if (isExpired(currentSession, now)) {
            currentSession = PersistedSession(uuidFactory(), now, now)
        } else {
            currentSession = currentSession.copy(lastActivityAtMs = now)
        }
        store.saveSessionState(currentSession)
        return currentSession.sessionId
    }

    @Synchronized
    fun onForeground(): Boolean {
        val now = clockMs()
        return if (isExpired(currentSession, now)) {
            currentSession = PersistedSession(uuidFactory(), now, now)
            store.saveSessionState(currentSession)
            true
        } else {
            currentSession = currentSession.copy(lastActivityAtMs = now)
            store.saveSessionState(currentSession)
            false
        }
    }

    @Synchronized
    fun onBackground() {
        currentSession = currentSession.copy(lastActivityAtMs = clockMs())
        store.saveSessionState(currentSession)
    }

    @Synchronized
    fun currentPageId(): String = currentPageId

    @Synchronized
    fun rotatePageId(): String {
        currentPageId = uuidFactory()
        return currentPageId
    }

    private fun isExpired(session: PersistedSession, nowMs: Long): Boolean {
        val idle = nowMs - session.lastActivityAtMs
        val age = nowMs - session.startedAtMs
        return idle >= idleTimeoutMs || age >= maxDurationMs
    }
}
