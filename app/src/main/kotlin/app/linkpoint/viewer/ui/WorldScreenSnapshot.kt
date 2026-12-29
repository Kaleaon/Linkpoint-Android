package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.view.View
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.captureWindowBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val STEP_NUDGE_MS = 350L
internal const val STEP_TURN_RAD = 0.28f
internal const val KEY_TAP_PULSE_MS = 160L
internal const val KEY_TAP_TURN_RAD = 0.08f

internal suspend fun captureViewportSnapshotBitmap(
    sv: WorldSurfaceView,
    renderer: WorldRenderEngine,
    requestHdr: Boolean,
    batterySaver: Boolean,
    capturePolicy: PixelCopyCapturePolicy,
    passthroughCameraBackgroundProvider: (suspend () -> Bitmap?)? = null,
    thermalProtectionActive: Boolean = false,
    showUiInSnapshot: Boolean = false,
    hostWindowView: View? = null,
): Bitmap? {
    val preferredColorSpace = if (renderer.isDisplayP3OutputActive) {
        ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
    } else {
        null
    }
    val bmp = when {
        passthroughCameraBackgroundProvider != null -> {
            SnapshotCapture.capturePassthroughCompositeBitmap(
                surfaceView = sv,
                cameraBackgroundProvider = passthroughCameraBackgroundProvider,
                capturePolicy = capturePolicy,
                preferredColorSpace = preferredColorSpace,
            )
        }

        showUiInSnapshot && hostWindowView != null -> {
            SnapshotCapture.captureWindowBitmap(
                surfaceView = sv,
                hostWindowView = hostWindowView,
                capturePolicy = capturePolicy,
                preferredColorSpace = preferredColorSpace,
            )
        }

        else -> {
            SnapshotCapture.captureSurfaceBitmap(
                surfaceView = sv,
                capturePolicy = capturePolicy,
                preferredColorSpace = preferredColorSpace,
            )
        }
    } ?: return null
    if (!showUiInSnapshot && requestHdr && renderer.isHdrSnapshotEligible(batterySaver, thermalProtectionActive)) {
        val hdrFrame = renderer.captureHdrLinearFrame()
        if (hdrFrame != null) {
            val _ = withContext(Dispatchers.Default) {
                SnapshotCapture.attachUltraHdrGainmap(bmp, hdrFrame)
            }
        }
    }
    return bmp
}
