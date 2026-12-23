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
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.DeadlineExceededException
import com.google.ar.core.exceptions.FatalException
import com.google.ar.core.exceptions.MissingGlContextException
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.ResourceExhaustedException
import com.google.ar.core.exceptions.SessionPausedException
import com.google.ar.core.exceptions.SessionUnsupportedException
import com.google.ar.core.exceptions.TextureNotSetException
import com.google.ar.core.exceptions.UnavailableException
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
    val cameraTextureWidth: Int = 0,
    val cameraTextureHeight: Int = 0,
) {
    /** Generalized alias for spatial inspector callers. */
    val subjectScale: Float
        get() = avatarScale
}

/** Classification of exceptions thrown by ARCore `Session.update()`. */
internal enum class ArCoreUpdateErrorDisposition {
    /** Camera or tracking is transiently not ready; skip frame until consecutive limit is exceeded. */
    TRANSIENT,

    /** Fatal context, camera, or session failure; close session immediately and fall back to CameraX. */
    FATAL,
}

/** Typed result from [ArCorePassthroughSession.updateFrame]. */
internal sealed interface ArCoreFrameUpdateResult {
    /** Session is not created or currently paused; no frame update was attempted. */
    data object NotReady : ArCoreFrameUpdateResult

    /**
     * Camera hardware or tracking was transiently unavailable for this frame (below the
     * consecutive-error threshold); caller should skip this frame without tearing down ARCore.
     */
    data class TransientSkip(val reason: String) : ArCoreFrameUpdateResult

    /** Successful frame step with updated ARCore camera pose, projection, UVs, and tracking state. */
    data class Frame(val snapshot: ArCoreFrameSnapshot) : ArCoreFrameUpdateResult

    /** Classified error result produced by [ArCoreUpdateErrorTracker]. */
    data class Error(val message: String, val unrecoverable: Boolean) : ArCoreFrameUpdateResult

    /** Fatal or threshold-exceeded error requiring session teardown and CameraX fallback. */
    data class Failed(
        val message: String,
        val cause: Throwable? = null,
    ) : ArCoreFrameUpdateResult
}

/**
 * Classifies ARCore frame update exceptions and tracks consecutive transient failures so
 * unrecoverable or persistent faults surface cleanly to `onArCoreSessionError` instead of
 * leaving a black passthrough screen.
 */
internal class ArCoreUpdateErrorTracker(
    private val maxConsecutiveTransientErrors: Int = DEFAULT_MAX_CONSECUTIVE_ERRORS,
) {
    private var consecutiveErrors = 0

    fun recordSuccess() {
        consecutiveErrors = 0
    }

    fun reset() {
        consecutiveErrors = 0
    }

    fun classifyFailure(err: Throwable): ArCoreFrameUpdateResult {
        if (err is CancellationException) throw err
        if (err is SessionPausedException) {
            return ArCoreFrameUpdateResult.NotReady
        }
        val isTransient = err is NotYetAvailableException || err is DeadlineExceededException
        val immediatelyUnrecoverable = !isTransient && (
            err is MissingGlContextException ||
                err is FatalException ||
                err is CameraNotAvailableException ||
                err is SecurityException ||
                err is IllegalStateException
            )
        if (immediatelyUnrecoverable) {
            consecutiveErrors = maxConsecutiveTransientErrors
            val reason = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
            return ArCoreFrameUpdateResult.Error(
                message = "ARCore frame update failed: $reason",
                unrecoverable = true,
            )
        }
        consecutiveErrors++
        val reason = err.message?.takeIf { it.isNotBlank() } ?: err.javaClass.simpleName
        return ArCoreFrameUpdateResult.Error(
            message = "ARCore frame update failed: $reason",
            unrecoverable = consecutiveErrors >= maxConsecutiveTransientErrors,
        )
    }

    companion object {
        internal const val DEFAULT_MAX_CONSECUTIVE_ERRORS = 5
    }
}

/**
 * Manages an optional ARCore [Session] for rear-camera 6DoF surface anchoring and Environmental
 * HDR light estimation. All GL-dependent ARCore calls execute under [glContextScope] so they
 * work on both Vulkan and OpenGL ES Filament backends, and unrecoverable faults cleanly signal
 * fallback to 2D CameraX passthrough.
 */
internal class ArCorePassthroughSession(
    private val context: Context,
    private val glContextScope: ArCoreGlContextScope? = null,
    private val minScale: Float = ArCoreCoordinateBridge.MIN_AVATAR_SCALE,
    private val maxScale: Float = ArCoreCoordinateBridge.MAX_AVATAR_SCALE,
    private val defaultAnchorDistanceMeters: Float = ArCoreCoordinateBridge.DEFAULT_ANCHOR_DISTANCE_METERS,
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
    private var consecutiveTransientErrors = 0

    val isResumed: Boolean
        get() = resumed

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
    var subjectScale: Float = 1.0f
        private set

    /** Backward-compatible alias for avatar photo booth callers. */
    val avatarScale: Float
        get() = subjectScale

    private fun clampSessionScale(scale: Float): Float = if (scale.isFinite()) {
        scale.coerceIn(minScale, maxScale)
    } else {
        1.0f
    }

    val isAnchored: Boolean
        get() = activeAnchor != null

    /** Create (if needed) and resume the ARCore session. Returns error message on failure, else null. */
    fun resume(
        cameraTextureId: Int,
        lightEstimationEnabled: Boolean = true,
    ): String? {
        if (cameraTextureId <= 0) {
            val _ = runCatching {
                Log.w(TAG, "ARCore session resume rejected invalid cameraTextureId=$cameraTextureId")
            }
            close()
            return "Invalid ARCore camera texture ID ($cameraTextureId)"
        }
        return runCatching {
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
            val bindAndResume = {
                if (cameraTextureId != boundTextureId) {
                    activeSession.setCameraTextureName(cameraTextureId)
                    boundTextureId = cameraTextureId
                }
                if (!resumed) {
                    activeSession.resume()
                    resumed = true
                }
            }
            val scope = glContextScope
            if (scope != null) {
                scope.withContextCurrent(bindAndResume)
            } else {
                bindAndResume()
            }
            consecutiveTransientErrors = 0
            null
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            val _ = runCatching {
                Log.w(TAG, "ARCore session resume failed; falling back to 2D CameraX passthrough", err)
            }
            close()
            err.message?.takeIf { it.isNotBlank() } ?: "ARCore session unavailable"
        }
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
        consecutiveTransientErrors = 0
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

    /** Scale the anchored subject via two-finger pinch ratio. */
    fun scaleAnchor(pinchRatio: Float) {
        if (!pinchRatio.isFinite() || pinchRatio <= 0f) return
        subjectScale = clampSessionScale(subjectScale * pinchRatio)
    }

    /** Set the anchored subject scale directly (e.g., when switching Tabletop / 1:1 presets). */
    fun setSubjectScale(scale: Float) {
        subjectScale = clampSessionScale(scale)
    }

    /** Detach the current surface anchor and reset yaw/scale so the user can re-place the subject. */
    fun resetAnchor(defaultScale: Float = 1.0f) {
        try {
            activeAnchor?.detach()
        } catch (_: Throwable) {
            // Anchor may already be detached.
        }
        activeAnchor = null
        anchorYawOffsetRad = 0f
        subjectScale = clampSessionScale(defaultScale)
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
     * Step ARCore once per Filament render frame while the offscreen EGL context is current.
     * Returns [ArCoreFrameUpdateResult.NotReady] if paused/not ready, [ArCoreFrameUpdateResult.Frame]
     * on success, or [ArCoreFrameUpdateResult.Error] when an update fault occurs.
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
            consecutiveTransientErrors = consecutiveTransientErrors,
            onConsecutiveTransientErrorsChanged = { consecutiveTransientErrors = it },
            onFailureClose = ::close,
        ) {
            val scope = glContextScope
            val frame = if (scope != null) {
                scope.withContextCurrent { activeSession.update() }
            } else {
                activeSession.update()
            }
            lastFrame = frame
            val arCamera = frame.camera
            val texDims = runCatching { arCamera.textureIntrinsics.imageDimensions }.getOrNull()
            val camTexW = if (texDims != null && texDims.size >= 2) texDims[0] else 0
            val camTexH = if (texDims != null && texDims.size >= 2) texDims[1] else 0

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
                val defaultAnchor = ArCoreCoordinateBridge.buildDefaultAnchorInFrontOfCamera(
                    cameraMatrixAr = cameraMatrixAr,
                    distanceMeters = defaultAnchorDistanceMeters,
                )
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
                avatarScale = subjectScale,
                cameraTextureWidth = camTexW,
                cameraTextureHeight = camTexH,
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
         * Maximum consecutive transient `Session.update()` errors (e.g. [NotYetAvailableException]
         * or [DeadlineExceededException]) tolerated before escalating to a fatal error and
         * falling back to 2D CameraX (~0.17–0.33s at 30–60 Hz, well within 1s).
         */
        internal const val MAX_CONSECUTIVE_TRANSIENT_ERRORS = 10

        /**
         * Consecutive `HardwareBuffer`-to-Filament `Stream` submission failures allowed before
         * tearing down ARCore and falling back to 2D CameraX passthrough.
         */
        internal const val MAX_CONSECUTIVE_TRANSFER_ERRORS = 5

        /**
         * Classify an exception thrown by ARCore `Session.update()` as either
         * [ArCoreUpdateErrorDisposition.TRANSIENT] or [ArCoreUpdateErrorDisposition.FATAL].
         */
        internal fun classifyUpdateFrameError(err: Throwable): ArCoreUpdateErrorDisposition = when (err) {
            is NotYetAvailableException,
            is DeadlineExceededException,
            is SessionPausedException,
            is NotTrackingException,
            -> ArCoreUpdateErrorDisposition.TRANSIENT

            is MissingGlContextException,
            is CameraNotAvailableException,
            is TextureNotSetException,
            is FatalException,
            is ResourceExhaustedException,
            is SessionUnsupportedException,
            is UnavailableException,
            is SecurityException,
            -> ArCoreUpdateErrorDisposition.FATAL

            else -> ArCoreUpdateErrorDisposition.FATAL
        }

        /**
         * Pure-JVM testable wrapper around an ARCore frame update step:
         * - Rethrows [CancellationException].
         * - Resets transient error count on success.
         * - Returns [ArCoreFrameUpdateResult.TransientSkip] for transient camera-not-ready errors
         *   below [maxConsecutiveTransientErrors].
         * - Closes the session via [onFailureClose] and returns [ArCoreFrameUpdateResult.Failed]
         *   for fatal exceptions or once consecutive transient errors reach the threshold.
         */
        internal inline fun executeUpdateFrameStep(
            onFailureClose: () -> Unit,
            consecutiveTransientErrors: Int = 0,
            maxConsecutiveTransientErrors: Int = MAX_CONSECUTIVE_TRANSIENT_ERRORS,
            onConsecutiveTransientErrorsChanged: (Int) -> Unit = {},
            step: () -> ArCoreFrameSnapshot,
        ): ArCoreFrameUpdateResult = try {
            val snapshot = step()
            if (consecutiveTransientErrors != 0) {
                onConsecutiveTransientErrorsChanged(0)
            }
            ArCoreFrameUpdateResult.Frame(snapshot)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            val disposition = classifyUpdateFrameError(err)
            val detail = err.message?.takeIf { it.isNotBlank() }
                ?: err::class.java.simpleName
                ?: "ARCore camera update failed"
            if (disposition == ArCoreUpdateErrorDisposition.TRANSIENT) {
                val nextCount = consecutiveTransientErrors + 1
                onConsecutiveTransientErrorsChanged(nextCount)
                if (nextCount < maxConsecutiveTransientErrors) {
                    ArCoreFrameUpdateResult.TransientSkip(detail)
                } else {
                    val _ = runCatching {
                        Log.w(
                            TAG,
                            "ARCore updateFrame exceeded $maxConsecutiveTransientErrors consecutive transient errors; falling back to CameraX",
                            err,
                        )
                    }
                    onFailureClose()
                    ArCoreFrameUpdateResult.Failed(
                        message = "ARCore camera stalled ($nextCount consecutive errors): $detail",
                        cause = err,
                    )
                }
            } else {
                val _ = runCatching {
                    Log.w(TAG, "ARCore updateFrame failed; closing session for CameraX fallback", err)
                }
                onFailureClose()
                ArCoreFrameUpdateResult.Failed(
                    message = detail,
                    cause = err,
                )
            }
        }

        /**
         * Pure-JVM testable coordinator for [WorldRenderer.syncArCorePassthroughFrame]:
         * returns the [ArCoreBridgeFramePayload] when a frame succeeded, returns `null` for
         * [ArCoreBridgeStepResult.NotReady] / [ArCoreBridgeStepResult.TransientSkip] without
         * tearing down, and on [ArCoreBridgeStepResult.Failed] invokes [onTeardownAndDisable]
         * followed by [onSessionError] so `WorldScreenStateHost` switches to `CAMERAX_2D`.
         */
        internal inline fun handleBridgeStepResult(
            result: ArCoreBridgeStepResult,
            onTeardownAndDisable: () -> Unit,
            onSessionError: (String) -> Unit,
        ): ArCoreBridgeFramePayload? = when (result) {
            ArCoreBridgeStepResult.NotReady,
            is ArCoreBridgeStepResult.TransientSkip,
            -> null

            is ArCoreBridgeStepResult.Failed -> {
                onTeardownAndDisable()
                onSessionError(result.message)
                null
            }

            is ArCoreBridgeStepResult.Frame -> result.payload
        }

        /**
         * Pure-JVM testable coordinator for tracking consecutive `HardwareBuffer` transfer
         * failures when submitting frames into Filament's external `Stream`.
         *
         * Returns the updated consecutive error count. When [submitted] is `false` and the
         * incremented count reaches [maxConsecutiveErrors], invokes [onFailover] and resets
         * the returned count to `0`.
         */
        internal inline fun recordCameraTransferOutcome(
            submitted: Boolean,
            consecutiveErrors: Int,
            maxConsecutiveErrors: Int = MAX_CONSECUTIVE_TRANSFER_ERRORS,
            onFailover: (String) -> Unit,
        ): Int {
            if (submitted) return 0
            val nextErrors = consecutiveErrors + 1
            if (nextErrors >= maxConsecutiveErrors) {
                onFailover("ARCore offscreen camera frame transfer failed")
                return 0
            }
            return nextErrors
        }
    }
}
