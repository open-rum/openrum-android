package dev.openrum.android.storage

import android.content.Context
import dev.openrum.core.session.PersistedSession
import dev.openrum.core.session.SessionStore

class PrefsSessionStore(context: Context) : SessionStore {
    private val prefs = context.getSharedPreferences("dev.openrum.session", Context.MODE_PRIVATE)

    override fun getAnonymousUserId(): String? = prefs.getString(KEY_ANON_ID, null)

    override fun saveAnonymousUserId(id: String) {
        prefs.edit().putString(KEY_ANON_ID, id).apply()
    }

    override fun getSessionState(): PersistedSession? {
        val id = prefs.getString(KEY_SESSION_ID, null) ?: return null
        val started = prefs.getLong(KEY_SESSION_STARTED, 0L)
        val last = prefs.getLong(KEY_SESSION_LAST, 0L)
        if (started <= 0L || last <= 0L) return null
        return PersistedSession(id, started, last)
    }

    override fun saveSessionState(state: PersistedSession) {
        prefs.edit()
            .putString(KEY_SESSION_ID, state.sessionId)
            .putLong(KEY_SESSION_STARTED, state.startedAtMs)
            .putLong(KEY_SESSION_LAST, state.lastActivityAtMs)
            .apply()
    }

    private companion object {
        const val KEY_ANON_ID = "anonymous_user_id"
        const val KEY_SESSION_ID = "session_id"
        const val KEY_SESSION_STARTED = "session_started_at"
        const val KEY_SESSION_LAST = "session_last_activity_at"
    }
}
