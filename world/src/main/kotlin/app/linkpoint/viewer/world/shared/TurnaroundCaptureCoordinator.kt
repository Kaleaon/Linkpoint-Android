package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.CameraRailAnchorPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.TurnaroundAnglePose
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundCapturePlan
import app.linkpoint.core.scene.TurnaroundPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Outcome of a stepped multi-angle turnaround capture sequence. */
sealed interface TurnaroundCaptureResult<out T> {
    data class Success<T>(
        val plan: TurnaroundCapturePlan,
        val frames: List<T>,
    ) : TurnaroundCaptureResult<T>

    data object BlockedByRlva : TurnaroundCaptureResult<Nothing>
    data object TimedOut : TurnaroundCaptureResult<Nothing>
    data object CaptureFailed : TurnaroundCaptureResult<Nothing>
}

/** Outcome of a single-tile turnaround retake. */
sealed interface TurnaroundRetakeResult<out T> {
    data class Success<T>(val frame: T) : TurnaroundRetakeResult<T>
    data object BlockedByRlva : TurnaroundRetakeResult<Nothing>
    data object TimedOut : TurnaroundRetakeResult<Nothing>
    data object CaptureFailed : TurnaroundRetakeResult<Nothing>
}

object TurnaroundCaptureCoordinator {
    const val DEFAULT_ANGLE_READY_TIMEOUT_MS: Long = 1_500L
    const val SCRIM_COMPOSE_DELAY_MS: Long = 32L
}

/**
 * Step [cameraRig] deterministically through every angle in [preset] anchored on
 * [CameraRig.captureRailAnchorPose], synchronizing each angle via [awaitFrameReady] before
 * capturing a frame with [captureFrame].
 *
 * Guarantees:
 * - Returns [TurnaroundCaptureResult.BlockedByRlva] immediately if `@camunlock=n` or forced
 *   mouselook prevents decoupled orbiting.
 * - Restores the original [CameraRailAnchorPose] in `finally` on completion, timeout, capture
 *   failure, or coroutine cancellation.
 * - Recycles all partially captured frames via [recycleFrame] if the sequence does not complete.
 */
suspend fun <T> captureTurnaroundSequence(
    cameraRig: CameraRig,
    preset: TurnaroundPreset,
    subjectYawRad: Float? = null,
    perAngleTimeoutMs: Long = TurnaroundCaptureCoordinator.DEFAULT_ANGLE_READY_TIMEOUT_MS,
    scrimDelayMs: Long = TurnaroundCaptureCoordinator.SCRIM_COMPOSE_DELAY_MS,
    delayFn: suspend (Long) -> Unit = { delay(it) },
    onStepProgress: (stepIndex: Int, totalSteps: Int, angleLabel: String) -> Unit = { _, _, _ -> },
    awaitFrameReady: suspend (timeoutMs: Long) -> Boolean,
    captureFrame: suspend (TurnaroundAnglePose) -> T?,
    recycleFrame: (T) -> Unit,
): TurnaroundCaptureResult<T> {
    if (!TurnaroundCapture.canRunTurnaround(
            cameraUnlockAllowed = cameraRig.cameraUnlockAllowed,
            mouselookForced = cameraRig.isMouselookForced(),
        )
    ) {
        return TurnaroundCaptureResult.BlockedByRlva
    }

    val anchor: CameraRailAnchorPose = cameraRig.captureRailAnchorPose()
    val plan = TurnaroundCapture.buildPlan(
        preset = preset,
        anchor = anchor,
        subjectYawRad = subjectYawRad ?: anchor.yaw,
    )
    val captured = ArrayList<T>(plan.angles.size)
    var completed = false

    try {
        if (scrimDelayMs > 0L) {
            delayFn(scrimDelayMs)
        }
        val total = plan.angles.size
        for ((idx, angle) in plan.angles.withIndex()) {
            onStepProgress(idx + 1, total, angle.label)
            if (!cameraRig.applyTurnaroundPose(angle)) {
                return TurnaroundCaptureResult.BlockedByRlva
            }
            val ready = awaitFrameReady(perAngleTimeoutMs)
            if (!ready) {
                return TurnaroundCaptureResult.TimedOut
            }
            val frame = captureFrame(angle) ?: return TurnaroundCaptureResult.CaptureFailed
            val _ = captured.add(frame)
        }
        completed = captured.size == plan.angles.size
        return if (completed) {
            TurnaroundCaptureResult.Success(plan = plan, frames = captured)
        } else {
            TurnaroundCaptureResult.CaptureFailed
        }
    } catch (e: CancellationException) {
        throw e
    } finally {
        cameraRig.restoreTurnaroundAnchorPose(anchor)
        if (!completed) {
            captured.forEach(recycleFrame)
            captured.clear()
        }
    }
}

/**
 * Re-capture a single [angle] at its stored yaw, pitch, distance, FOV, roll, and focus target
 * without altering any other tile, restoring the caller's live camera pose in `finally`.
 */
suspend fun <T> retakeSingleTurnaroundAngle(
    cameraRig: CameraRig,
    angle: TurnaroundAnglePose,
    perAngleTimeoutMs: Long = TurnaroundCaptureCoordinator.DEFAULT_ANGLE_READY_TIMEOUT_MS,
    scrimDelayMs: Long = TurnaroundCaptureCoordinator.SCRIM_COMPOSE_DELAY_MS,
    delayFn: suspend (Long) -> Unit = { delay(it) },
    awaitFrameReady: suspend (timeoutMs: Long) -> Boolean,
    captureFrame: suspend (TurnaroundAnglePose) -> T?,
): TurnaroundRetakeResult<T> {
    if (!TurnaroundCapture.canRunTurnaround(
            cameraUnlockAllowed = cameraRig.cameraUnlockAllowed,
            mouselookForced = cameraRig.isMouselookForced(),
        )
    ) {
        return TurnaroundRetakeResult.BlockedByRlva
    }

    val anchor = cameraRig.captureRailAnchorPose()
    try {
        if (scrimDelayMs > 0L) {
            delayFn(scrimDelayMs)
        }
        if (!cameraRig.applyTurnaroundPose(angle)) {
            return TurnaroundRetakeResult.BlockedByRlva
        }
        val ready = awaitFrameReady(perAngleTimeoutMs)
        if (!ready) {
            return TurnaroundRetakeResult.TimedOut
        }
        val frame = captureFrame(angle) ?: return TurnaroundRetakeResult.CaptureFailed
        return TurnaroundRetakeResult.Success(frame)
    } catch (e: CancellationException) {
        throw e
    } finally {
        cameraRig.restoreTurnaroundAnchorPose(anchor)
    }
}
