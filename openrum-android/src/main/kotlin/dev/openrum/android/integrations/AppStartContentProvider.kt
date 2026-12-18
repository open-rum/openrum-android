package dev.openrum.android.integrations

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.SystemClock

/**
 * Zero-work ContentProvider that solely captures process start uptime for accurate
 * cold-start measurement (`APP_START_COLD`) without initializing the SDK early.
 */
class AppStartContentProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        if (processStartUptimeMs == 0L) {
            processStartUptimeMs = SystemClock.uptimeMillis()
        }
        return true
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        @Volatile
        var processStartUptimeMs: Long = 0L
            private set
    }
}
