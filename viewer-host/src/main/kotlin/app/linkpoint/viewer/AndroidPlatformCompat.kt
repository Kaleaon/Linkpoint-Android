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
import app.linkpoint.viewer.host.ViewerHostBridge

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
fun resolveActiveDisplayRotation(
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

fun PackageManager.getPackageInfoCompat(
    packageName: String,
    flags: Int = 0,
): PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    getPackageInfo(packageName, flags)
}

fun PackageManager.getPackageArchiveInfoCompat(
    archiveFilePath: String,
    flags: Int = 0,
): PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getPackageArchiveInfo(archiveFilePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    getPackageArchiveInfo(archiveFilePath, flags)
}

fun PackageManager.queryIntentServicesCompat(
    intent: Intent,
    flags: Int = 0,
): List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    queryIntentServices(intent, flags)
}

fun PackageManager.getApplicationInfoCompat(
    packageName: String,
    flags: Int = 0,
): ApplicationInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(flags.toLong()))
} else {
    @Suppress("DEPRECATION")
    getApplicationInfo(packageName, flags)
}

fun PackageManager.resolveContentProviderCompat(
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
    const val MIN_ASPECT_RATIO_NUMERATOR = 100
    const val MIN_ASPECT_RATIO_DENOMINATOR = 239
    const val MAX_ASPECT_RATIO_NUMERATOR = 239
    const val MAX_ASPECT_RATIO_DENOMINATOR = 100
    const val ACTION_RESTORE_FULLSCREEN = "app.linkpoint.viewer.action.PIP_RESTORE_FULLSCREEN"
    const val REQ_PIP_RESTORE_FULLSCREEN = 4201

    /** Window-relative visible pixel bounds of the live 3D world viewport. */
    data class PipViewportBounds(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val width: Int
            get() = right - left

        val height: Int
            get() = bottom - top

        val isValid: Boolean
            get() = left >= 0 && top >= 0 && right > left && bottom > top
    }

    /** Clamped rational aspect ratio (`numerator / denominator`) safe for Android PiP. */
    data class PipAspectRatio(
        val numerator: Int,
        val denominator: Int,
    )

    /** Resolved PiP geometry parameters derived from live viewport bounds. */
    data class PipGeometrySpec(
        val sourceBounds: PipViewportBounds?,
        val aspectRatio: PipAspectRatio,
        val seamlessResizeEnabled: Boolean,
    )

    private val defaultAspectRatio = PipAspectRatio(ASPECT_RATIO_NUMERATOR, ASPECT_RATIO_DENOMINATOR)
    private val minAspectRatio = PipAspectRatio(MIN_ASPECT_RATIO_NUMERATOR, MIN_ASPECT_RATIO_DENOMINATOR)
    private val maxAspectRatio = PipAspectRatio(MAX_ASPECT_RATIO_NUMERATOR, MAX_ASPECT_RATIO_DENOMINATOR)

    fun isValidViewportBounds(bounds: PipViewportBounds?): Boolean = bounds != null && bounds.isValid

    /**
     * Computes a PiP aspect ratio from [bounds], clamped to Android's supported `[1:2.39, 2.39:1]`
     * range (`100:239` through `239:100`) to prevent `IllegalArgumentException` on extreme
     * split-screen or tabletop layouts. Falls back to `16:9` when [bounds] are missing or invalid.
     */
    fun computeAspectRatio(bounds: PipViewportBounds?): PipAspectRatio {
        if (!isValidViewportBounds(bounds)) return defaultAspectRatio
        val width = bounds!!.width
        val height = bounds.height
        val widthLong = width.toLong()
        val heightLong = height.toLong()
        if (widthLong * MIN_ASPECT_RATIO_DENOMINATOR < heightLong * MIN_ASPECT_RATIO_NUMERATOR) {
            return minAspectRatio
        }
        if (widthLong * MAX_ASPECT_RATIO_DENOMINATOR > heightLong * MAX_ASPECT_RATIO_NUMERATOR) {
            return maxAspectRatio
        }
        val divisor = gcd(width, height)
        return PipAspectRatio(width / divisor, height / divisor)
    }

    /**
     * Seamless resize is only safe when a valid live 3D viewport rect exists for `sourceRectHint`.
     * Disabling seamless resize when bounds are empty or hidden lets Android crossfade cleanly.
     */
    fun shouldEnableSeamlessResize(bounds: PipViewportBounds?): Boolean = isValidViewportBounds(bounds)

    /** Resolves complete PiP geometry rules for [bounds]. */
    fun resolveGeometry(bounds: PipViewportBounds?): PipGeometrySpec {
        val validBounds = bounds?.takeIf { it.isValid }
        return PipGeometrySpec(
            sourceBounds = validBounds,
            aspectRatio = computeAspectRatio(validBounds),
            seamlessResizeEnabled = shouldEnableSeamlessResize(validBounds),
        )
    }

    private fun gcd(
        a: Int,
        b: Int,
    ): Int {
        var x = a
        var y = b
        while (y != 0) {
            val rem = x % y
            x = y
            y = rem
        }
        return if (x > 0) x else 1
    }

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
        return activeAppTab.equals("WORLD", ignoreCase = true)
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
 * Falls back to [ViewerHostBridge.versionName()] / [ViewerHostBridge.versionCode()] when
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

    fun fromPackageInfo(
        info: PackageInfo?,
        fallbackName: String = ViewerHostBridge.versionName(),
        fallbackCode: Int = ViewerHostBridge.versionCode(),
    ): AppVersionInfo {
        if (info == null) return AppVersionInfo(fallbackName, fallbackCode)
        val name = info.versionName?.takeIf { it.isNotBlank() } ?: fallbackName
        val code = info.longVersionCode.toInt().takeIf { it > 0 } ?: fallbackCode
        return AppVersionInfo(name, code)
    }

    private fun fallback(): AppVersionInfo = AppVersionInfo(
        versionName = ViewerHostBridge.versionName(),
        versionCode = ViewerHostBridge.versionCode(),
    )
}
