package app.linkpoint.viewer

import android.app.ForegroundServiceStartNotAllowedException
import android.os.Build
import android.util.Log

/**
 * Guards [LocalGridService] foreground startup against Android 12+ background start restrictions,
 * keeping `prefs.localGridEnabled` unchanged and publishing [LOCAL_GRID_BACKGROUND_START_MESSAGE]
 * when denied from the background.
 */
fun startLocalGridForegroundService(
    appInForeground: Boolean,
    serviceRunning: Boolean,
    currentStatus: LocalGridStatus,
    currentLocalGridEnabled: Boolean,
    setLocalGridEnabled: (Boolean) -> Unit,
    setLocalGridShareable: () -> Unit,
    updateStatus: (LocalGridStatus) -> Unit,
    startForegroundService: () -> Unit,
    sdkInt: Int = Build.VERSION.SDK_INT,
    backgroundStartMessage: String = LOCAL_GRID_BACKGROUND_START_MESSAGE,
    foregroundServiceFailureMessage: String = "Could not start Local Region foreground service",
) {
    if (!shouldStartLocalGridForegroundService(
            appInForeground = appInForeground,
            serviceRunning = serviceRunning,
            sdkInt = sdkInt,
        )
    ) {
        updateStatus(LocalGridStatus.Failed(backgroundStartMessage))
        return
    }
    setLocalGridEnabled(true)
    setLocalGridShareable()
    if (currentStatus !is LocalGridStatus.Hosting) {
        updateStatus(LocalGridStatus.Starting)
    }
    try {
        startForegroundService()
    } catch (e: Exception) {
        if (sdkInt >= Build.VERSION_CODES.S &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            e is ForegroundServiceStartNotAllowedException
        ) {
            setLocalGridEnabled(currentLocalGridEnabled)
            updateStatus(LocalGridStatus.Failed(backgroundStartMessage))
        } else {
            val _ = runCatching {
                Log.w("LocalGridForeground", "Failed to start LocalGrid foreground service (${e::class.java.simpleName}): ${e.message}", e)
            }
            setLocalGridEnabled(false)
            updateStatus(
                LocalGridStatus.Failed(foregroundServiceFailureMessage),
            )
        }
    }
}
