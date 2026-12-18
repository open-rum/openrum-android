package dev.openrum.android.context

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import dev.openrum.core.ContextProvider
import dev.openrum.core.protocol.AppContext
import dev.openrum.core.protocol.DeviceContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class AndroidContextProvider(
    private val appContext: Context,
) : ContextProvider {
    private val inForeground = AtomicBoolean(true)

    fun setForeground(foreground: Boolean) {
        inForeground.set(foreground)
    }

    override fun packageName(): String = appContext.packageName

    override fun deviceContext(): DeviceContext {
        val metrics = appContext.resources.displayMetrics
        val config = appContext.resources.configuration
        val isTablet = (config.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK) >=
            Configuration.SCREENLAYOUT_SIZE_LARGE
        return DeviceContext(
            manufacturer = Build.MANUFACTURER?.take(64),
            model = Build.MODEL?.take(64),
            osName = "Android",
            osVersion = Build.VERSION.RELEASE?.take(32) ?: Build.VERSION.SDK_INT.toString(),
            apiLevel = Build.VERSION.SDK_INT,
            deviceType = if (isTablet) "tablet" else "mobile",
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
            locale = Locale.getDefault().toLanguageTag().take(32),
            networkType = currentNetworkType(),
        )
    }

    override fun appContext(): AppContext {
        val pkgName = appContext.packageName
        val pkgInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getPackageInfo(pkgName, 0)
            }
        } catch (_: Exception) {
            null
        }
        val versionCode = pkgInfo?.let {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode.toString()
            else @Suppress("DEPRECATION") it.versionCode.toString()
        }
        val isDebuggable = (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val mappingUuid = readManifestMeta(appContext, "dev.openrum.mapping-uuid")
        return AppContext(
            packageName = pkgName,
            versionName = pkgInfo?.versionName?.take(64),
            versionCode = versionCode?.take(32),
            buildType = if (isDebuggable) "debug" else "release",
            mappingUuid = mappingUuid?.take(64),
            inForeground = inForeground.get(),
        )
    }

    @Suppress("MissingPermission")
    fun isOnline(): Boolean = currentNetworkType() != "none"

    @Suppress("MissingPermission")
    private fun currentNetworkType(): String {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "unknown"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val active = cm.activeNetwork ?: return "none"
                val caps = cm.getNetworkCapabilities(active) ?: return "none"
                when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                    else -> "unknown"
                }
            } else {
                @Suppress("DEPRECATION")
                val info = cm.activeNetworkInfo
                if (info == null || !info.isConnected) "none" else "unknown"
            }
        } catch (_: Exception) {
            "unknown"
        }
    }

    private fun readManifestMeta(context: Context, key: String): String? = try {
        val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getApplicationInfo(
                context.packageName,
                PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        }
        appInfo.metaData?.getString(key)?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }
}
