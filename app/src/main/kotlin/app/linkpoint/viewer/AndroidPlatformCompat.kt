package app.linkpoint.viewer

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface
import android.view.View
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ui.NavDestination

/**
 * Resolve the active [Surface] rotation (`ROTATION_0`, `ROTATION_90`, `ROTATION_180`, or
 * `ROTATION_270`) for the current window display without requiring a visual [Context] to be
 * retained by sensor/system-service consumers.
 *
 * Resolution priority:
 * 1. Attached [hostView]'s [View.getDisplay] (API 29+).
 * 2. Visual [context]'s [Context.getDisplay] on API 30+ (safely ignoring
 *    [UnsupportedOperationException] thrown by non-visual `Application` contexts).
 * 3. [DisplayManager.getDisplay] for [Display.DEFAULT_DISPLAY].
 * 4. [Surface.ROTATION_0] fallback.
 */
internal fun resolveActiveDisplayRotation(
    context: Context,
    hostView: View? = null,
): Int {
    hostView?.display?.rotation?.let { return it }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val contextRotation = runCatching { context.display.rotation }.getOrNull()
        if (contextRotation != null) return contextRotation
    }
    val displayManager = context.getSystemService(DisplayManager::class.java)
    return displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
}

internal fun PackageManager.getPackageInfoCompat(
    packageName: String,
    flags: Int = 0,
): PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    getPackageInfo(packageName, flags)
}

internal fun PackageManager.getPackageArchiveInfoCompat(
    archiveFilePath: String,
    flags: Int = 0,
): PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getPackageArchiveInfo(archiveFilePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    getPackageArchiveInfo(archiveFilePath, flags)
}

internal fun PackageManager.queryIntentServicesCompat(
    intent: Intent,
    flags: Int = 0,
): List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    queryIntentServices(intent, flags)
}

internal fun PackageManager.getApplicationInfoCompat(
    packageName: String,
    flags: Int = 0,
): ApplicationInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    getApplicationInfo(packageName, flags)
}

internal fun PackageManager.resolveContentProviderCompat(
    authority: String,
    flags: Int = 0,
): ProviderInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    resolveContentProvider(authority, PackageManager.ComponentInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    resolveContentProvider(authority, flags)
}

/**
 * Pure, JVM-testable Picture-in-Picture eligibility and viewport lifecycle rules.
 *
 * PiP is only enabled when the resident is actively connected (or reconnecting) on [NavDestination.WORLD],
 * has opted into Picture-in-Picture in Settings, and the device supports Android PiP.
 */
object PictureInPicturePolicy {
    const val ASPECT_RATIO_NUMERATOR = 16
    const val ASPECT_RATIO_DENOMINATOR = 9
    const val ACTION_RESTORE_FULLSCREEN = "app.linkpoint.viewer.action.PIP_RESTORE_FULLSCREEN"
    const val REQ_PIP_RESTORE_FULLSCREEN = 4201

    fun isEligible(
        connectionState: ConnectionState,
        activeAppTab: String,
        settingEnabled: Boolean,
        deviceSupported: Boolean = true,
    ): Boolean {
        if (!deviceSupported || !settingEnabled) return false
        val loggedIn = connectionState == ConnectionState.CONNECTED ||
            connectionState == ConnectionState.RECONNECTING
        if (!loggedIn) return false
        return activeAppTab.equals(NavDestination.WORLD.name, ignoreCase = true)
    }

    /**
     * Determines whether the 3D World viewport should actively render frames.
     *
     * Android moves a visible Activity into the `STARTED` (paused, not `RESUMED`) lifecycle state
     * during translucent system dialogs, paused multi-window transitions, and Picture-in-Picture.
     * Keeping rendering active while `isResumed || isStarted` prevents frozen frames and aborted
     * recordings while visible, while still stopping cleanly on `ON_STOP` or tab deactivation.
     */
    fun shouldRenderWorldViewport(
        isActive: Boolean,
        isResumed: Boolean,
        isStarted: Boolean,
        isInPictureInPictureMode: Boolean,
    ): Boolean = isActive && (isResumed || isStarted)
}

/** Resolved installed application version metadata. */
data class AppVersionInfo(
    val versionName: String,
    val versionCode: Int,
)

/**
 * Reads the installed APK's `versionName` and `versionCode` from Android's
 * [PackageInfo] so release builds can inject per-run versions into the manifest
 * without changing `BuildConfig` (preserving Gradle build and configuration caches).
 *
 * Falls back to [BuildConfig.VERSION_NAME] / [BuildConfig.VERSION_CODE] when
 * running in JVM unit tests or when package metadata is unavailable.
 */
object AppVersion {
    fun read(context: Context?): AppVersionInfo {
        if (context == null) return fallback()
        val info =
            runCatching {
                val pm = context.packageManager ?: return@runCatching null
                val pkg = context.packageName ?: return@runCatching null
                pm.getPackageInfoCompat(pkg, 0)
            }.getOrNull()
        return fromPackageInfo(info)
    }

    internal fun fromPackageInfo(
        info: PackageInfo?,
        fallbackName: String = BuildConfig.VERSION_NAME,
        fallbackCode: Int = BuildConfig.VERSION_CODE,
    ): AppVersionInfo {
        if (info == null) return AppVersionInfo(fallbackName, fallbackCode)
        val name = info.versionName?.takeIf { it.isNotBlank() } ?: fallbackName
        val code = info.longVersionCode.toInt().takeIf { it > 0 } ?: fallbackCode
        return AppVersionInfo(name, code)
    }

    private fun fallback(): AppVersionInfo = AppVersionInfo(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
    )
}
