package app.linkpoint.viewer.world

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.Window
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Capture one RGBA bitmap of the full host [Window] cropped to [surfaceView]'s viewport bounds
 * using [PixelCopy.request], including Compose viewer overlays and L$ balance chrome.
 *
 * Falls back safely to [SnapshotCapture.captureSurfaceBitmap] when no [Activity] window is
 * attached, viewport bounds are invalid, or window `PixelCopy` fails.
 */
suspend fun SnapshotCapture.captureWindowBitmap(
    surfaceView: SurfaceView,
    hostWindowView: View?,
    capturePolicy: PixelCopyCapturePolicy,
    targetWidth: Int = 0,
    targetHeight: Int = 0,
    framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
    preferredColorSpace: ColorSpace? = null,
): Bitmap? {
    val window = hostWindowView?.context?.findHostActivityWindow()
    val srcRect = if (window != null) {
        computeWindowViewportRect(surfaceView, window)
    } else {
        null
    }
    return captureWindowBitmapInternal(
        hasWindow = window != null && srcRect != null,
        srcW = srcRect?.width() ?: 0,
        srcH = srcRect?.height() ?: 0,
        capturePolicy = capturePolicy,
        targetWidth = targetWidth,
        targetHeight = targetHeight,
        framingMode = framingMode,
        preferredColorSpace = preferredColorSpace,
        requestWindowPixelCopy = { bmp, onFinished ->
            val attachedWindow = window
            val rect = srcRect
            if (attachedWindow == null || rect == null) {
                onFinished(PixelCopy.ERROR_SOURCE_INVALID)
            } else {
                PixelCopy.request(
                    attachedWindow,
                    rect,
                    bmp,
                    { code -> onFinished(code) },
                    Handler(Looper.getMainLooper()),
                )
            }
        },
        fallbackSurfaceCapture = {
            captureSurfaceBitmap(
                surfaceView = surfaceView,
                capturePolicy = capturePolicy,
                targetWidth = targetWidth,
                targetHeight = targetHeight,
                framingMode = framingMode,
                preferredColorSpace = preferredColorSpace,
            )
        },
    )
}

internal suspend fun SnapshotCapture.captureWindowBitmapInternal(
    hasWindow: Boolean,
    srcW: Int,
    srcH: Int,
    capturePolicy: PixelCopyCapturePolicy,
    targetWidth: Int = 0,
    targetHeight: Int = 0,
    framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
    preferredColorSpace: ColorSpace? = null,
    framingDispatcher: CoroutineDispatcher = Dispatchers.Default,
    requestWindowPixelCopy: (Bitmap, (Int) -> Unit) -> Unit,
    fallbackSurfaceCapture: suspend () -> Bitmap?,
): Bitmap? {
    if (hasWindow && srcW > 0 && srcH > 0) {
        val windowBitmap = captureSurfaceBitmapInternal(
            srcW = srcW,
            srcH = srcH,
            capturePolicy = capturePolicy,
            isSurfaceValid = true,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            framingMode = framingMode,
            preferredColorSpace = preferredColorSpace,
            framingDispatcher = framingDispatcher,
            requestPixelCopy = requestWindowPixelCopy,
        )
        if (windowBitmap != null) {
            return windowBitmap
        }
    }
    return fallbackSurfaceCapture()
}

internal suspend fun SnapshotCapture.captureSnapshotSourceBitmap(
    surfaceView: SurfaceView,
    showUiInSnapshot: Boolean,
    hostWindowView: View?,
    preferredColorSpace: ColorSpace?,
    capturePolicy: PixelCopyCapturePolicy,
): Bitmap? = if (showUiInSnapshot && hostWindowView != null) {
    captureWindowBitmap(
        surfaceView = surfaceView,
        hostWindowView = hostWindowView,
        capturePolicy = capturePolicy,
        preferredColorSpace = preferredColorSpace,
    )
} else {
    captureSurfaceBitmap(
        surfaceView = surfaceView,
        capturePolicy = capturePolicy,
        preferredColorSpace = preferredColorSpace,
    )
}

internal fun computeWindowViewportRect(
    surfaceView: SurfaceView,
    window: Window,
): Rect? {
    val viewW = surfaceView.width
    val viewH = surfaceView.height
    if (viewW <= 0 || viewH <= 0) return null
    val location = IntArray(2)
    surfaceView.getLocationInWindow(location)
    val rawLeft = location[0]
    val rawTop = location[1]
    val rawRight = rawLeft + viewW
    val rawBottom = rawTop + viewH
    val decorW = window.decorView.width
    val decorH = window.decorView.height
    val left = if (decorW > 0) rawLeft.coerceIn(0, decorW) else rawLeft.coerceAtLeast(0)
    val top = if (decorH > 0) rawTop.coerceIn(0, decorH) else rawTop.coerceAtLeast(0)
    val right = if (decorW > 0) rawRight.coerceIn(left, decorW) else rawRight.coerceAtLeast(left)
    val bottom = if (decorH > 0) rawBottom.coerceIn(top, decorH) else rawBottom.coerceAtLeast(top)
    if (right <= left || bottom <= top) return null
    return Rect(left, top, right, bottom)
}

private tailrec fun Context.findHostActivityWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext?.findHostActivityWindow()
    else -> null
}
