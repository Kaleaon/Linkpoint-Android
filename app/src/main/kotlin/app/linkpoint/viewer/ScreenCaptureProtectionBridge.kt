package app.linkpoint.viewer

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.annotation.RequiresApi
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ui.NavDestination
import java.util.function.Consumer

/**
 * Lifecycle-safe, API-guarded bridge for Android 14+ screenshot detection
 * ([Activity.registerScreenCaptureCallback]) and Android 15+ screen recording detection
 * ([WindowManager.addScreenRecordingCallback]).
 *
 * Maintains `minSdk = 29` compatibility via explicit `Build.VERSION.SDK_INT` guards and never
 * applies global `FLAG_SECURE`, allowing creators to record the 3D world while Privacy Shield
 * masks sensitive HUD data.
 */
internal class ScreenCaptureProtectionBridge(
    private val activity: Activity,
    private val onScreenCaptured: () -> Unit,
    private val onScreenRecordingStateChanged: (Boolean) -> Unit,
) {
    private var screenCaptureCallback: Any? = null
    private var screenRecordingConsumer: Consumer<Int>? = null

    fun register() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && screenCaptureCallback == null) {
            screenCaptureCallback = runCatching {
                Api34ScreenCapture.register(activity, onScreenCaptured)
            }.getOrNull()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && screenRecordingConsumer == null) {
            screenRecordingConsumer = runCatching {
                Api35ScreenRecording.register(activity, onScreenRecordingStateChanged)
            }.getOrNull()
        }
    }

    fun unregister() {
        val captureCb = screenCaptureCallback
        if (captureCb != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            screenCaptureCallback = null
            val _ = runCatching {
                Api34ScreenCapture.unregister(activity, captureCb)
            }
        }
        val recordingConsumer = screenRecordingConsumer
        if (recordingConsumer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            screenRecordingConsumer = null
            val _ = runCatching {
                Api35ScreenRecording.unregister(activity, recordingConsumer)
            }
            onScreenRecordingStateChanged(false)
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private object Api34ScreenCapture {
        fun register(
            activity: Activity,
            onCaptured: () -> Unit,
        ): Activity.ScreenCaptureCallback {
            val callback = Activity.ScreenCaptureCallback { onCaptured() }
            activity.registerScreenCaptureCallback(activity.mainExecutor, callback)
            return callback
        }

        fun unregister(
            activity: Activity,
            callback: Any,
        ) {
            activity.unregisterScreenCaptureCallback(callback as Activity.ScreenCaptureCallback)
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private object Api35ScreenRecording {
        fun register(
            activity: Activity,
            onRecordingStateChanged: (Boolean) -> Unit,
        ): Consumer<Int>? {
            val windowManager = activity.windowManager ?: return null
            val consumer = Consumer<Int> { state ->
                onRecordingStateChanged(isScreenRecordingVisibleState(state))
            }
            val initialState = windowManager.addScreenRecordingCallback(activity.mainExecutor, consumer)
            onRecordingStateChanged(isScreenRecordingVisibleState(initialState))
            return consumer
        }

        fun unregister(
            activity: Activity,
            consumer: Consumer<Int>,
        ) {
            activity.windowManager?.removeScreenRecordingCallback(consumer)
        }
    }

    companion object {
        const val SCREEN_RECORDING_STATE_NOT_VISIBLE_COMPAT = 0
        const val SCREEN_RECORDING_STATE_VISIBLE_COMPAT = 1

        fun isScreenCaptureDetectionSupported(sdkInt: Int): Boolean = sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

        fun isScreenRecordingDetectionSupported(sdkInt: Int): Boolean = sdkInt >= Build.VERSION_CODES.VANILLA_ICE_CREAM

        fun isScreenRecordingVisibleState(state: Int): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            state == WindowManager.SCREEN_RECORDING_STATE_VISIBLE
        } else {
            state == SCREEN_RECORDING_STATE_VISIBLE_COMPAT
        }
    }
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
     * Android moves an Activity in Picture-in-Picture into the `STARTED` (paused, not `RESUMED`)
     * lifecycle state. Keeping rendering active while `isStarted && isInPictureInPictureMode`
     * prevents black/frozen frames in PiP while still stopping cleanly on `ON_STOP`.
     */
    fun shouldRenderWorldViewport(
        isActive: Boolean,
        isResumed: Boolean,
        isStarted: Boolean,
        isInPictureInPictureMode: Boolean,
    ): Boolean = isActive && (isResumed || (isStarted && isInPictureInPictureMode))
}
