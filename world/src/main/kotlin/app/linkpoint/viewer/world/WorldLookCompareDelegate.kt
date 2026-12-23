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
import com.google.android.filament.Viewport
import kotlin.math.roundToInt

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
    var activeBoundColorGrading: ColorGrading = neutralFallbackColorGrading
        private set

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
        appliedComparisonBypassActive = comparison.bypassActive
        appliedComparisonReferenceActive = comparison.referenceLook != null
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
            renderer.render(view)
            return
        }
        val splitX = (activeWidth * sanitized.splitRatio).roundToInt().coerceIn(1, activeWidth - 1)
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
        try {
            view.viewport = Viewport(0, 0, splitX, activeHeight)
            camera.setProjection(
                Camera.Projection.PERSPECTIVE,
                frustums.left.left,
                frustums.left.right,
                frustums.left.bottom,
                frustums.left.top,
                frustums.left.near,
                frustums.left.far,
            )
            bindIfChanged(view, beforeGrading)
            renderer.render(view)

            view.viewport = Viewport(splitX, 0, activeWidth - splitX, activeHeight)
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
            view.viewport = Viewport(0, 0, activeWidth, activeHeight)
            camera.setProjection(fovDegrees, activeAspect, near, far, Camera.Fov.VERTICAL)
            bindIfChanged(view, afterGrading)
        }
    }

    fun destroy(engine: Engine) {
        referenceColorGrading?.let { engine.destroyColorGrading(it) }
        referenceColorGrading = null
        referenceColorGradingKey = null
        lastReferenceGradingInputChangeNanos = null
    }

    private fun beforeColorGrading(comparison: CinematicLookComparisonState): ColorGrading = if (comparison.referenceLook != null) {
        referenceColorGrading ?: neutralFallbackColorGrading
    } else {
        neutralFallbackColorGrading
    }

    private fun afterColorGrading(appliedColorGrading: ColorGrading?): ColorGrading = appliedColorGrading ?: neutralFallbackColorGrading
}
