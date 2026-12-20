package app.linkpoint.viewer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface
import android.view.View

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
