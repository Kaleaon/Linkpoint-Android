package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.ResolvedCinematicGrade
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.View
import kotlin.math.roundToInt

/**
 * Tracks Phototools split-wipe divider motion across consecutive frames so TAA and SSR can be
 * suspended while the user actively drags the divider (avoiding per-frame history buffer
 * reallocation spikes) and re-enabled once the divider settles.
 */
internal class SplitWipeDividerDragTracker(
    private val settleFramesAfterMove: Int = DEFAULT_SETTLE_FRAMES_AFTER_MOVE,
) {
    private var lastSplitX: Int? = null
    private var stationaryFramesSinceMove: Int = 0

    var temporalEffectsSuspended: Boolean = false
        private set

    /**
     * Records [splitX] for the current split-wipe frame and returns `true` if
     * [temporalEffectsSuspended] changed.
     */
    fun onSplitFrame(splitX: Int): Boolean {
        val previous = lastSplitX
        lastSplitX = splitX
        if (previous == null) {
            stationaryFramesSinceMove = 0
            return false
        }
        val wasSuspended = temporalEffectsSuspended
        if (splitX != previous) {
            stationaryFramesSinceMove = 0
            temporalEffectsSuspended = true
        } else if (temporalEffectsSuspended) {
            stationaryFramesSinceMove++
            if (stationaryFramesSinceMove >= settleFramesAfterMove) {
                temporalEffectsSuspended = false
                stationaryFramesSinceMove = 0
            }
        }
        return temporalEffectsSuspended != wasSuspended
    }

    /**
     * Resets drag tracking when split-wipe deactivates and returns `true` if
     * [temporalEffectsSuspended] transitioned from `true` to `false`.
     */
    fun reset(): Boolean {
        val wasSuspended = temporalEffectsSuspended
        lastSplitX = null
        stationaryFramesSinceMove = 0
        temporalEffectsSuspended = false
        return wasSuspended
    }

    companion object {
        const val DEFAULT_SETTLE_FRAMES_AFTER_MOVE: Int = 2
    }
}

/**
 * Owns cached Filament [ColorGrading] handles for live A/B comparison (press-and-hold bypass,
 * pinned reference look A, and dual-viewport asymmetric-frustum split-wipe) so [WorldRenderer]
 * does not grow past its file-size ratchet while keeping LUT lifetimes safely bound to [Engine].
 */
internal class WorldLookCompareDelegate(
    private val neutralFallbackColorGrading: ColorGrading,
) {
    private var referenceColorGrading: ColorGrading? = null
    private var referenceColorGradingKey: WorldRenderOptimization.ColorGradingBuildKey? = null
    private var lastReferenceGradingInputChangeNanos: Long? = null
    private var appliedComparisonBypassActive: Boolean = false
    private var appliedComparisonReferenceActive: Boolean = false
    private var splitWipeWasActive: Boolean = false
    private var leftBoundColorGrading: ColorGrading? = null
    private val dragTracker = SplitWipeDividerDragTracker()

    var activeBoundColorGrading: ColorGrading = neutralFallbackColorGrading
        private set

    val isSplitWipeTemporalSuspended: Boolean
        get() = dragTracker.temporalEffectsSuspended

    fun isComparisonDirty(
        comparison: CinematicLookComparisonState,
        candidateReferenceKey: WorldRenderOptimization.ColorGradingBuildKey?,
    ): Boolean {
        val referenceDirty = if (candidateReferenceKey == null) {
            referenceColorGrading != null || referenceColorGradingKey != null
        } else {
            referenceColorGradingKey != candidateReferenceKey
        }
        return referenceDirty ||
            appliedComparisonBypassActive != comparison.bypassActive ||
            appliedComparisonReferenceActive != (comparison.referenceLook != null)
    }

    fun bindIfChanged(view: View, grading: ColorGrading) {
        if (activeBoundColorGrading !== grading) {
            view.colorGrading = grading
            activeBoundColorGrading = grading
        }
    }

    private fun bindLeftIfChanged(leftView: View, grading: ColorGrading) {
        if (leftBoundColorGrading !== grading) {
            leftView.colorGrading = grading
            leftBoundColorGrading = grading
        }
    }

    fun beforeColorGradingForSync(comparison: CinematicLookComparisonState): ColorGrading = beforeColorGrading(comparison)

    fun onActiveColorGradingReplaced(
        view: View,
        oldGrading: ColorGrading?,
        newGrading: ColorGrading,
        bypassActive: Boolean,
    ) {
        if (activeBoundColorGrading === oldGrading || !bypassActive) {
            view.colorGrading = newGrading
            activeBoundColorGrading = newGrading
        }
    }

    fun syncReferenceAndActiveBinding(
        engine: Engine,
        view: View,
        comparison: CinematicLookComparisonState,
        referenceGrade: ResolvedCinematicGrade?,
        candidateReferenceKey: WorldRenderOptimization.ColorGradingBuildKey?,
        colorGradingProfile: WorldRenderOptimization.ColorGradingOutputProfile,
        appliedColorGrading: ColorGrading?,
        nowNanos: Long,
        buildColorGrading: (ResolvedCinematicGrade, ColorGradingLutQuality) -> ColorGrading,
        splitLeftView: View? = null,
    ) {
        if (referenceGrade != null && candidateReferenceKey != null) {
            val previousRefKey = referenceColorGradingKey
            if (previousRefKey != null && !previousRefKey.hasSameGradingInputs(candidateReferenceKey)) {
                lastReferenceGradingInputChangeNanos = nowNanos
            }
            val effectiveRefLutQuality = WorldRenderOptimization.resolveInteractiveColorGradingLutQuality(
                requestedLutQuality = colorGradingProfile.lutQuality,
                hasAppliedColorGrading = previousRefKey != null,
                nowNanos = nowNanos,
                lastGradingInputChangeNanos = lastReferenceGradingInputChangeNanos,
            )
            val targetRefKey = candidateReferenceKey.copy(lutQuality = effectiveRefLutQuality)
            if (previousRefKey != targetRefKey) {
                val oldRefGrading = referenceColorGrading
                val newRefGrading = buildColorGrading(referenceGrade, effectiveRefLutQuality)
                if (activeBoundColorGrading === oldRefGrading) {
                    view.colorGrading = newRefGrading
                    activeBoundColorGrading = newRefGrading
                }
                if (splitLeftView != null && leftBoundColorGrading === oldRefGrading) {
                    splitLeftView.colorGrading = newRefGrading
                    leftBoundColorGrading = newRefGrading
                }
                referenceColorGrading = newRefGrading
                referenceColorGradingKey = targetRefKey
                if (effectiveRefLutQuality == colorGradingProfile.lutQuality) {
                    lastReferenceGradingInputChangeNanos = null
                }
                if (oldRefGrading != null) {
                    engine.destroyColorGrading(oldRefGrading)
                }
            }
        } else if (referenceColorGrading != null || referenceColorGradingKey != null) {
            val oldRefGrading = referenceColorGrading
            val safeFallback = if (comparison.bypassActive) {
                neutralFallbackColorGrading
            } else {
                appliedColorGrading ?: neutralFallbackColorGrading
            }
            if (oldRefGrading != null && activeBoundColorGrading === oldRefGrading) {
                view.colorGrading = safeFallback
                activeBoundColorGrading = safeFallback
            }
            if (oldRefGrading != null && splitLeftView != null && leftBoundColorGrading === oldRefGrading) {
                splitLeftView.colorGrading = neutralFallbackColorGrading
                leftBoundColorGrading = neutralFallbackColorGrading
            }
            referenceColorGrading = null
            referenceColorGradingKey = null
            lastReferenceGradingInputChangeNanos = null
            if (oldRefGrading != null) {
                engine.destroyColorGrading(oldRefGrading)
            }
        }

        val desiredSinglePassGrading = if (comparison.bypassActive) {
            beforeColorGrading(comparison)
        } else {
            afterColorGrading(appliedColorGrading)
        }
        bindIfChanged(view, desiredSinglePassGrading)
        if (splitLeftView != null) {
            bindLeftIfChanged(splitLeftView, beforeColorGrading(comparison))
        }
        appliedComparisonBypassActive = comparison.bypassActive
        appliedComparisonReferenceActive = comparison.referenceLook != null
    }

    fun onSplitWipeInactive(
        view: View?,
        activeWidth: Int,
        activeHeight: Int,
        releaseSplitLeftView: () -> Unit,
        onSplitWipeTemporalSuspendChanged: (Boolean) -> Unit,
    ) {
        if (!splitWipeWasActive && !dragTracker.temporalEffectsSuspended) {
            releaseSplitLeftView()
            leftBoundColorGrading = null
            return
        }
        splitWipeWasActive = false
        leftBoundColorGrading = null
        releaseSplitLeftView()
        if (dragTracker.reset()) {
            onSplitWipeTemporalSuspendChanged(false)
        }
        if (view != null && activeWidth > 0 && activeHeight > 0) {
            view.setViewportIfChanged(0, 0, activeWidth, activeHeight)
        }
    }

    fun renderMainMonoViewWithOptionalSplitWipe(
        renderer: Renderer,
        view: View,
        camera: Camera,
        comparison: CinematicLookComparisonState,
        appliedColorGrading: ColorGrading?,
        effectiveBatterySaver: Boolean,
        thermalThrottling: Boolean,
        stereoPreviewEnabled: Boolean,
        capturingPanorama: Boolean,
        activeWidth: Int,
        activeHeight: Int,
        activeAspect: Double,
        fovDegrees: Double,
        near: Double,
        far: Double,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        gpuOverloadedOrConserve: Boolean = false,
        postProcessingSupported: Boolean = true,
        acquireSplitLeftView: () -> View,
        releaseSplitLeftView: () -> Unit,
        onSplitWipeTemporalSuspendChanged: (Boolean) -> Unit,
    ) {
        val sanitized = comparison.sanitized()
        val splitAvailability = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = effectiveBatterySaver,
            thermalThrottling = thermalThrottling,
            stereoPreviewEnabled = stereoPreviewEnabled,
            isFilamentBackend = true,
            capturingPanorama = capturingPanorama,
            deviceTier = deviceTier,
            gpuOverloadedOrConserve = gpuOverloadedOrConserve,
            postProcessingSupported = postProcessingSupported,
        )
        if (
            !splitAvailability.available ||
            !sanitized.splitWipeEnabled ||
            sanitized.bypassActive ||
            activeWidth < 2 ||
            activeHeight < 1
        ) {
            onSplitWipeInactive(
                view = view,
                activeWidth = activeWidth,
                activeHeight = activeHeight,
                releaseSplitLeftView = releaseSplitLeftView,
                onSplitWipeTemporalSuspendChanged = onSplitWipeTemporalSuspendChanged,
            )
            renderer.render(view)
            return
        }
        val splitX = (activeWidth * sanitized.splitRatio).roundToInt().coerceIn(1, activeWidth - 1)
        if (dragTracker.onSplitFrame(splitX)) {
            onSplitWipeTemporalSuspendChanged(dragTracker.temporalEffectsSuspended)
        }
        val pixelAlignedRatio = splitX.toFloat() / activeWidth.toFloat()
        val frustums = CinematicLook.computeSplitWipeFrustums(
            fovYDegrees = fovDegrees,
            aspect = activeAspect,
            near = near,
            far = far,
            splitRatio = pixelAlignedRatio,
        )
        val beforeGrading = beforeColorGrading(sanitized)
        val afterGrading = afterColorGrading(appliedColorGrading)
        val leftView = acquireSplitLeftView()
        splitWipeWasActive = true
        try {
            leftView.setViewportIfChanged(0, 0, splitX, activeHeight)
            camera.setProjection(
                Camera.Projection.PERSPECTIVE,
                frustums.left.left,
                frustums.left.right,
                frustums.left.bottom,
                frustums.left.top,
                frustums.left.near,
                frustums.left.far,
            )
            bindLeftIfChanged(leftView, beforeGrading)
            renderer.render(leftView)

            view.setViewportIfChanged(splitX, 0, activeWidth - splitX, activeHeight)
            camera.setProjection(
                Camera.Projection.PERSPECTIVE,
                frustums.right.left,
                frustums.right.right,
                frustums.right.bottom,
                frustums.right.top,
                frustums.right.near,
                frustums.right.far,
            )
            bindIfChanged(view, afterGrading)
            renderer.render(view)
        } finally {
            camera.setProjection(fovDegrees, activeAspect, near, far, Camera.Fov.VERTICAL)
            bindIfChanged(view, afterGrading)
        }
    }

    fun destroy(engine: Engine) {
        referenceColorGrading?.let { engine.destroyColorGrading(it) }
        referenceColorGrading = null
        referenceColorGradingKey = null
        lastReferenceGradingInputChangeNanos = null
        leftBoundColorGrading = null
        splitWipeWasActive = false
        val _ = dragTracker.reset()
    }

    private fun beforeColorGrading(comparison: CinematicLookComparisonState): ColorGrading = if (comparison.referenceLook != null) {
        referenceColorGrading ?: neutralFallbackColorGrading
    } else {
        neutralFallbackColorGrading
    }

    private fun afterColorGrading(appliedColorGrading: ColorGrading?): ColorGrading = appliedColorGrading ?: neutralFallbackColorGrading
}
