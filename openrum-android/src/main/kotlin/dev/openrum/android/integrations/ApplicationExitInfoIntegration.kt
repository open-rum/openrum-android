package dev.openrum.android.integrations

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import dev.openrum.core.OpenRUMClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Reads OS-recorded historical ANR and native crash exit reasons on Android 11+ (API 30+),
 * deduplicating by exit timestamp in SharedPreferences.
 */
object ApplicationExitInfoIntegration {
    private const val PREFS_NAME = "dev.openrum.exitinfo"
    private const val KEY_LAST_TS = "last_exit_timestamp"

    fun inspectPreviousExits(context: Context, client: OpenRUMClient) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastProcessed = prefs.getLong(KEY_LAST_TS, 0L)
        val exits = try {
            am.getHistoricalProcessExitReasons(context.packageName, 0, 10)
        } catch (_: Exception) {
            return
        }
        var maxSeen = lastProcessed
        for (exit in exits) {
            val ts = exit.timestamp
            if (ts <= lastProcessed) continue
            if (ts > maxSeen) maxSeen = ts
            when (exit.reason) {
                ApplicationExitInfo.REASON_ANR -> {
                    val trace = try {
                        exit.traceInputStream?.bufferedReader()?.use { it.readText().take(65536) }
                    } catch (_: Exception) {
                        null
                    }
                    client.captureRawError(
                        name = "ApplicationNotResponding",
                        message = exit.description ?: "Historical process exit: ANR",
                        stack = trace,
                        handled = false,
                        mechanism = "android.anr_exit_info",
                        timestampIso = formatIso(ts),
                    )
                }

                ApplicationExitInfo.REASON_CRASH_NATIVE -> {
                    client.captureRawError(
                        name = "NativeCrash",
                        message = exit.description ?: "Historical process exit: Native crash (status=${exit.status})",
                        stack = null,
                        handled = false,
                        mechanism = "android.native_crash",
                        timestampIso = formatIso(ts),
                    )
                }
            }
        }
        if (maxSeen > lastProcessed) {
            prefs.edit().putLong(KEY_LAST_TS, maxSeen).apply()
        }
    }

    private fun formatIso(epochMs: Long): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        formatter.timeZone = TimeZone.getTimeZone("UTC")
        return formatter.format(Date(epochMs))
    }
}
