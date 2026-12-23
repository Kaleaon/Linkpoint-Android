package app.linkpoint.viewer.world

import android.content.Context
import android.util.Log
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.LightEstimate
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Non-blocking capability prober for optional Google Play Services for AR (ARCore).
 * Never blocks app startup and safely returns [ArCoreAvailabilityStatus.UNSUPPORTED] on devices
 * without ARCore or in Robolectric unit tests.
 */
object ArCoreAvailabilityProber {
    private const val MAX_CHECKING_ATTEMPTS = 6
    private const val CHECKING_POLL_DELAY_MS = 200L

    /** Synchronous single-shot query mapped to [ArCoreAvailabilityStatus]. */
    fun queryOnce(context: Context): ArCoreAvailabilityStatus = runCatching {
        when (ArCoreApk.getInstance().checkAvailability(context)) {
            ArCoreApk.Availability.SUPPORTED_INSTALLED -> ArCoreAvailabilityStatus.SUPPORTED_INSTALLED

            ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD,
            ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED,
            -> ArCoreAvailabilityStatus.SUPPORTED_NEEDS_INSTALL

            ArCoreApk.Availability.UNKNOWN_CHECKING -> ArCoreAvailabilityStatus.CHECKING

            ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE,
            ArCoreApk.Availability.UNKNOWN_ERROR,
            ArCoreApk.Availability.UNKNOWN_TIMED_OUT,
            -> ArCoreAvailabilityStatus.UNSUPPORTED
        }
    }.getOrDefault(ArCoreAvailabilityStatus.UNSUPPORTED)

    /**
     * Suspend-friendly probe that resolves transient [ArCoreAvailabilityStatus.CHECKING] states
     * with a bounded retry loop before settling.
     */
    suspend fun probe(context: Context): ArCoreAvailabilityStatus {
        var status = queryOnce(context)
        var attempts = 1
        while (status == ArCoreAvailabilityStatus.CHECKING && attempts < MAX_CHECKING_ATTEMPTS) {
            delay(CHECKING_POLL_DELAY_MS)
            status = queryOnce(context)
            attempts++
        }
        return if (status == ArCoreAvailabilityStatus.CHECKING) {
            ArCoreAvailabilityStatus.UNSUPPORTED
        } else {
            status
        }
    }
}

/** Per-frame output from [ArCorePassthroughSession.updateFrame]. */
internal data class ArCoreFrameSnapshot(
    val cameraPoseMatrixAr: FloatArray,
    val projectionMatrixAr: FloatArray,
    val anchorMatrixAr: FloatArray,
    val trackingStatus: ArCoreTrackingStatus,
    val isAnchored: Boolean,
    val hasDetectedPlane: Boolean,
    val transformedUvCoords: FloatArray?,
    val lightEstimate: ArCoreHdrLightEstimate?,
    val anchorYawOffsetRad: Float,
    val avatarScale: Float,
)

/** Typed result from [ArCorePassthroughSession.updateFrame]. */
internal sealed interface ArCoreFrameUpdateResult {
    /** Session is not created or currently paused; no frame update was attempted. */
    data object NotReady : ArCoreFrameUpdateResult

    /** Successful frame step with updated ARCore camera pose, projection, UVs, and tracking state. */
    data class Frame(val snapshot: ArCoreFrameSnapshot) : ArCoreFrameUpdateResult

    /** Fatal runtime error while updating ARCore; session has been closed and caller should fall back to CameraX. */
    data class Failed(
        val message: String,
        val cause: Throwable? = null,
    ) : ArCoreFrameUpdateResult
}

/**
 * Manages an optional ARCore [Session] for rear-camera 6DoF surface anchoring and Environmental
 * HDR light estimation. All methods are guarded against device/driver exceptions so any ARCore
 * fault cleanly signals fallback to 2D CameraX passthrough.
 */
internal class ArCorePassthroughSession(
    private val context: Context,
) {
    private var session: Session? = null
    private var resumed = false
    private var activeAnchor: Anchor? = null
    private var lastFrame: com.google.ar.core.Frame? = null
    private var lastDisplayRotation = -1
    private var lastViewportWidth = 0
    private var lastViewportHeight = 0
    private var boundTextureId = 0
    private var appliedLightEstimationMode: Config.LightEstimationMode? = null

    private val cameraMatrixAr = FloatArray(16)
    private val projectionMatrixAr = FloatArray(16)
    private val anchorMatrixAr = FloatArray(16)
    private val lightSmoother = ArCoreHdrLightSmoother()

    private val ndcQuadCoords: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }
    private val transformedTexCoords: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val uvArray = FloatArray(8)
    private var hasValidUvs = false

    var anchorYawOffsetRad: Float = 0f
        private set
    var avatarScale: Float = 1.0f
        private set

    val isAnchored: Boolean
        get() = activeAnchor != null

    /** Create (if needed) and resume the ARCore session. Returns error message on failure, else null. */
    fun resume(
        cameraTextureId: Int,
        lightEstimationEnabled: Boolean = true,
    ): String? = runCatching {
        val desiredLightMode = resolveLightEstimationMode(lightEstimationEnabled)
        val existingSession = session
        val activeSession = existingSession ?: Session(context).also { created ->
            val config = Config(created).apply {
                planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
                lightEstimationMode = desiredLightMode
                updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                focusMode = Config.FocusMode.AUTO
            }
            created.configure(config)
            session = created
            appliedLightEstimationMode = desiredLightMode
        }
        if (existingSession != null) {
            setLightEstimationEnabled(lightEstimationEnabled)
        }
        if (cameraTextureId != 0 && cameraTextureId != boundTextureId) {
            activeSession.setCameraTextureName(cameraTextureId)
            boundTextureId = cameraTextureId
        }
        if (!resumed) {
            activeSession.resume()
            resumed = true
        }
        null
    }.getOrElse { err ->
        if (err is CancellationException) throw err
        Log.w(TAG, "ARCore session resume failed; falling back to 2D CameraX passthrough", err)
        close()
        err.message ?: "ARCore session unavailable"
    }

    /**
     * Toggle ARCore light estimation between [Config.LightEstimationMode.ENVIRONMENTAL_HDR] and
     * [Config.LightEstimationMode.DISABLED], reconfiguring the [Session] only when the desired
     * mode differs from the currently applied mode.
     */
    fun setLightEstimationEnabled(enabled: Boolean) {
        val activeSession = session ?: return
        appliedLightEstimationMode = applyLightEstimationModeIfChanged(
            currentMode = appliedLightEstimationMode,
            enabled = enabled,
        ) { desiredMode ->
            val config = activeSession.config.apply {
                lightEstimationMode = desiredMode
            }
            activeSession.configure(config)
        }
    }

    /** Pause ARCore tracking immediately (app background, PiP, external display, severe thermal). */
    fun pause() {
        if (resumed) {
            try {
                session?.pause()
            } catch (_: Throwable) {
                // Best-effort pause during lifecycle tear-down.
            }
            resumed = false
        }
    }

    /** Detach anchors and release the ARCore session and camera hardware. */
    fun close() {
        try {
            activeAnchor?.detach()
        } catch (_: Throwable) {
            // Anchor may already be detached.
        }
        activeAnchor = null
        lastFrame = null
        if (resumed) {
            try {
                session?.pause()
            } catch (_: Throwable) {
                // Best-effort pause during close.
            }
            resumed = false
        }
        try {
            session?.close()
        } catch (_: Throwable) {
            // Best-effort close.
        }
        session = null
        boundTextureId = 0
        appliedLightEstimationMode = null
        lastDisplayRotation = -1
        lastViewportWidth = 0
        lastViewportHeight = 0
        hasValidUvs = false
        lightSmoother.reset()
    }

    /** Keep ARCore display geometry synchronized with the Filament viewport surface. */
    fun setDisplayGeometry(displayRotation: Int, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val activeSession = session ?: return
        if (displayRotation != lastDisplayRotation || width != lastViewportWidth || height != lastViewportHeight) {
            try {
                activeSession.setDisplayGeometry(displayRotation, width, height)
                lastDisplayRotation = displayRotation
                lastViewportWidth = width
                lastViewportHeight = height
            } catch (_: Throwable) {
                // Retry on next frame if session is transitioning.
            }
        }
    }

    /** Rotate the anchored avatar yaw around vertical axis (single-finger drag). */
    fun adjustAnchorYaw(deltaYawRad: Float) {
        if (!deltaYawRad.isFinite()) return
        anchorYawOffsetRad += deltaYawRad
    }

    /** Scale the anchored avatar via two-finger pinch ratio. */
    fun scaleAnchor(pinchRatio: Float) {
        if (!pinchRatio.isFinite() || pinchRatio <= 0f) return
        avatarScale = ArCoreCoordinateBridge.clampScale(avatarScale * pinchRatio)
    }

    /** Detach the current surface anchor and reset scale/yaw so the user can re-place the avatar. */
    fun resetAnchor() {
        try {
            activeAnchor?.detach()
        } catch (_: Throwable) {
            // Anchor may already be detached.
        }
        activeAnchor = null
        anchorYawOffsetRad = 0f
        avatarScale = 1.0f
    }

    /** Reset HDR light smoothing state when toggling Live Light Match. */
    fun resetLightSmoother() {
        lightSmoother.reset()
    }

    /**
     * Perform an ARCore horizontal plane hit-test at viewport coordinates `(screenX, screenY)` and
     * lock the avatar anchor onto the tapped surface. Returns true if a plane anchor was created.
     */
    fun hitTestAndAnchor(screenX: Float, screenY: Float): Boolean {
        val frame = lastFrame ?: return false
        if (frame.camera.trackingState != TrackingState.TRACKING) return false
        return runCatching {
            val hits = frame.hitTest(screenX, screenY)
            val planeHit = hits.firstOrNull { hit ->
                val trackable = hit.trackable
                trackable is Plane &&
                    trackable.trackingState == TrackingState.TRACKING &&
                    trackable.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                    trackable.isPoseInPolygon(hit.hitPose)
            } ?: return@runCatching false
            val newAnchor = planeHit.createAnchor()
            try {
                activeAnchor?.detach()
            } catch (_: Throwable) {
                // Previous anchor may already be detached.
            }
            activeAnchor = newAnchor
            true
        }.getOrDefault(false)
    }

    /**
     * Step ARCore once per Filament render frame on the Filament/GL thread.
     * Returns [ArCoreFrameUpdateResult.NotReady] if the session is paused or not yet created,
     * [ArCoreFrameUpdateResult.Frame] on success, or [ArCoreFrameUpdateResult.Failed] (after
     * closing the session) when ARCore throws a runtime error.
     */
    fun updateFrame(
        near: Float,
        far: Float,
        dtSeconds: Float,
        extractLightEstimate: Boolean,
    ): ArCoreFrameUpdateResult {
        val activeSession = session ?: return ArCoreFrameUpdateResult.NotReady
        if (!resumed) return ArCoreFrameUpdateResult.NotReady
        return executeUpdateFrameStep(
            onFailureClose = ::close,
        ) {
            val frame = activeSession.update()
            lastFrame = frame
            val arCamera = frame.camera

            if (frame.hasDisplayGeometryChanged() || !hasValidUvs) {
                ndcQuadCoords.position(0)
                transformedTexCoords.position(0)
                frame.transformCoordinates2d(
                    Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                    ndcQuadCoords,
                    Coordinates2d.TEXTURE_NORMALIZED,
                    transformedTexCoords,
                )
                transformedTexCoords.position(0)
                transformedTexCoords.get(uvArray)
                hasValidUvs = true
            }

            arCamera.displayOrientedPose.toMatrix(cameraMatrixAr, 0)
            arCamera.getProjectionMatrix(projectionMatrixAr, 0, near, far)

            val hasHorizontalPlane = activeSession.getAllTrackables(Plane::class.java).any { plane ->
                plane.trackingState == TrackingState.TRACKING &&
                    plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                    plane.subsumedBy == null
            }

            val currentAnchor = activeAnchor
            val anchorValid = currentAnchor != null && currentAnchor.trackingState == TrackingState.TRACKING
            if (anchorValid) {
                currentAnchor.pose.toMatrix(anchorMatrixAr, 0)
            } else {
                val defaultAnchor = ArCoreCoordinateBridge.buildDefaultAnchorInFrontOfCamera(cameraMatrixAr)
                defaultAnchor.copyInto(anchorMatrixAr)
            }

            val trackingStatus = when (arCamera.trackingState) {
                TrackingState.TRACKING -> when {
                    anchorValid -> ArCoreTrackingStatus.ANCHORED
                    hasHorizontalPlane -> ArCoreTrackingStatus.SURFACE_READY
                    else -> ArCoreTrackingStatus.SCANNING_SURFACES
                }

                TrackingState.PAUSED -> ArCoreTrackingStatus.TRACKING_LOST

                TrackingState.STOPPED -> ArCoreTrackingStatus.INACTIVE
            }

            val hdrEstimate = if (extractLightEstimate && arCamera.trackingState == TrackingState.TRACKING) {
                val estimate = frame.lightEstimate
                if (estimate.state == LightEstimate.State.VALID) {
                    lightSmoother.update(
                        mainLightDirAr = estimate.environmentalHdrMainLightDirection,
                        mainLightIntensityRgb = estimate.environmentalHdrMainLightIntensity,
                        ambientShAr = estimate.environmentalHdrAmbientSphericalHarmonics,
                        anchorYawOffsetRad = anchorYawOffsetRad,
                        dtSeconds = dtSeconds,
                        timestampNanos = frame.timestamp,
                    )
                } else {
                    null
                }
            } else {
                null
            }

            ArCoreFrameSnapshot(
                cameraPoseMatrixAr = cameraMatrixAr.copyOf(),
                projectionMatrixAr = projectionMatrixAr.copyOf(),
                anchorMatrixAr = anchorMatrixAr.copyOf(),
                trackingStatus = trackingStatus,
                isAnchored = anchorValid,
                hasDetectedPlane = hasHorizontalPlane,
                transformedUvCoords = if (hasValidUvs) uvArray.copyOf() else null,
                lightEstimate = hdrEstimate,
                anchorYawOffsetRad = anchorYawOffsetRad,
                avatarScale = avatarScale,
            )
        }
    }

    companion object {
        private const val TAG = "ArCorePassthrough"

        /** Map live-light-match state to ARCore's [Config.LightEstimationMode]. */
        internal fun resolveLightEstimationMode(enabled: Boolean): Config.LightEstimationMode = if (enabled) {
            Config.LightEstimationMode.ENVIRONMENTAL_HDR
        } else {
            Config.LightEstimationMode.DISABLED
        }

        /**
         * Pure-JVM testable helper that reconfigures ARCore light estimation only when the desired
         * mode differs from [currentMode], rethrowing [CancellationException] and preserving
         * [currentMode] if driver reconfiguration throws.
         */
        internal inline fun applyLightEstimationModeIfChanged(
            currentMode: Config.LightEstimationMode?,
            enabled: Boolean,
            configure: (Config.LightEstimationMode) -> Unit,
        ): Config.LightEstimationMode? {
            val desired = resolveLightEstimationMode(enabled)
            if (currentMode == desired) return currentMode
            return try {
                configure(desired)
                desired
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                val _ = runCatching {
                    Log.w(TAG, "Failed to update ARCore light estimation mode to $desired", err)
                }
                currentMode
            }
        }

        /**
         * Pure-JVM testable wrapper around an ARCore frame update step: rethrows
         * [CancellationException], otherwise closes the session via [onFailureClose] and returns
         * [ArCoreFrameUpdateResult.Failed] so callers can trigger CameraX fallback.
         */
        internal inline fun executeUpdateFrameStep(
            onFailureClose: () -> Unit,
            step: () -> ArCoreFrameSnapshot,
        ): ArCoreFrameUpdateResult = try {
            ArCoreFrameUpdateResult.Frame(step())
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            val _ = runCatching {
                Log.w(TAG, "ARCore updateFrame failed; closing session for CameraX fallback", err)
            }
            onFailureClose()
            ArCoreFrameUpdateResult.Failed(
                message = err.message?.takeIf { it.isNotBlank() } ?: "ARCore camera update failed",
                cause = err,
            )
        }
    }
}
