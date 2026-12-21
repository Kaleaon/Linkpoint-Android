package app.linkpoint.viewer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private data class ActiveColorSampleRequest(
    val onPicked: (SampledSrgbColor) -> Unit,
)

/**
 * Hosts Build Studio's viewport loupe and live CameraX color eyedropper modals plus the shared
 * session recent-swatch tray, keeping `BuildStudioSheet` concise and lifecycle-safe.
 */
@Composable
internal fun rememberBuildStudioColorSamplerState(
    onCaptureViewportBitmap: (suspend () -> Bitmap?)?,
    onStatus: (String, Boolean) -> Unit,
    cameraSessionBinder: CameraColorSessionBinder? = null,
): BuildStudioColorSamplerState {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val recentSwatches by BuildStudioRecentSwatchSession.swatches.collectAsStateWithLifecycle()
    val viewportUnavailableMsg = stringResource(R.string.world_build_studio_viewport_eyedropper_unavailable)
    val hasCameraHardware = remember(ctx) {
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }

    var cameraPermissionGranted by remember(ctx) {
        mutableStateOf(
            ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var cameraPermissionDenied by remember { mutableStateOf(false) }
    var activeViewportBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var activeViewportRequest by remember { mutableStateOf<ActiveColorSampleRequest?>(null) }
    var activeCameraRequest by remember { mutableStateOf<ActiveColorSampleRequest?>(null) }
    var captureInFlight by remember { mutableStateOf(false) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        cameraPermissionGranted = granted
        cameraPermissionDenied = !granted
    }

    fun launchViewportCapture(onPicked: (SampledSrgbColor) -> Unit) {
        val capture = onCaptureViewportBitmap
        if (capture == null) {
            onStatus(viewportUnavailableMsg, true)
            return
        }
        if (captureInFlight) return
        captureInFlight = true
        scope.launch {
            try {
                val bmp = try {
                    capture()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (bmp == null || bmp.isRecycled) {
                    onStatus(viewportUnavailableMsg, true)
                } else {
                    activeViewportBitmap = bmp
                    activeViewportRequest = ActiveColorSampleRequest(onPicked = onPicked)
                }
            } finally {
                captureInFlight = false
            }
        }
    }

    fun launchCameraEyedropper(onPicked: (SampledSrgbColor) -> Unit) {
        val currentlyGranted =
            ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        cameraPermissionGranted = currentlyGranted
        activeCameraRequest = ActiveColorSampleRequest(onPicked = onPicked)
        if (hasCameraHardware && !currentlyGranted) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val viewportBmp = activeViewportBitmap
    val viewportReq = activeViewportRequest
    if (viewportBmp != null && viewportReq != null) {
        ViewportColorLoupeDialog(
            snapshotBitmap = viewportBmp,
            onColorSelected = { srgb ->
                BuildStudioRecentSwatchSession.record(srgb)
                viewportReq.onPicked(srgb)
                activeViewportRequest = null
                activeViewportBitmap = null
            },
            onDismiss = {
                activeViewportRequest = null
                activeViewportBitmap = null
            },
            recycleOnDispose = true,
        )
    }

    val cameraReq = activeCameraRequest
    if (cameraReq != null) {
        CameraColorEyedropperDialog(
            hasCameraHardware = hasCameraHardware,
            cameraPermissionGranted = cameraPermissionGranted,
            cameraPermissionDenied = cameraPermissionDenied,
            onRequestCameraPermission = {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            },
            onColorSelected = { srgb ->
                BuildStudioRecentSwatchSession.record(srgb)
                cameraReq.onPicked(srgb)
                activeCameraRequest = null
            },
            onDismiss = {
                activeCameraRequest = null
            },
            onFallbackToViewport = if (onCaptureViewportBitmap != null) {
                {
                    val callback = cameraReq.onPicked
                    activeCameraRequest = null
                    launchViewportCapture(callback)
                }
            } else {
                null
            },
            cameraSessionBinder = cameraSessionBinder,
        )
    }

    return remember(recentSwatches, onCaptureViewportBitmap) {
        BuildStudioColorSamplerState(
            recentSwatches = recentSwatches,
            canSampleViewport = onCaptureViewportBitmap != null,
            onRequestViewportSample = { _, onPicked -> launchViewportCapture(onPicked) },
            onRequestCameraSample = { _, onPicked -> launchCameraEyedropper(onPicked) },
            onRecordRecentSwatch = { srgb -> BuildStudioRecentSwatchSession.record(srgb) },
        )
    }
}
