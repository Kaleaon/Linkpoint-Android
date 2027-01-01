package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import app.linkpoint.core.image.LocalTextureRegistry
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import android.util.Size as AndroidSize

enum class CameraCaptureMode {
    /** Single raw diffuse bitmap capture for legacy textures and standard image uploads. */
    DIFFUSE_TEXTURE,

    /** On-device seamless PBR material scanner synthesizing Base Color, Normal, and packed ORM maps. */
    PBR_MATERIAL,
}

fun buildCameraCaptureResolutionSelector(
    maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
): ResolutionSelector {
    val clampedCap = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
    return ResolutionSelector.Builder()
        .setResolutionStrategy(
            ResolutionStrategy(
                AndroidSize(clampedCap, clampedCap),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
            ),
        )
        .build()
}

interface CameraCaptureHandle {
    fun takePicture(
        onSuccess: (Bitmap) -> Unit,
        onError: (Throwable) -> Unit,
    )
}

typealias CameraSessionBinder = (
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    captureExecutor: ExecutorService,
    dialogDisposed: AtomicBoolean,
    onBound: (CameraCaptureHandle) -> Unit,
    onError: (Throwable) -> Unit,
) -> () -> Unit
