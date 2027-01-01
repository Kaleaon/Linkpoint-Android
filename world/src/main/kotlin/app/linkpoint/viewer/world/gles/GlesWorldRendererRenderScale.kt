package app.linkpoint.viewer.world.gles

import android.view.SurfaceHolder
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldRenderOptimization.RenderResolutionProfile

internal fun GlesWorldRenderer.resolveActiveRenderResolutionProfile(): RenderResolutionProfile = WorldRenderOptimization.resolveRenderResolutionProfile(
    dynamicResolutionEnabled = FilamentRenderPolicy.resolveDynamicResolutionEnabled(
        userEnabled = dynamicResolutionEnabled,
        filter = renderDebugFilter,
    ),
    drawDistanceMeters = drawDistanceMeters,
    maxDrawnObjects = maxDrawnObjects,
    batterySaverEnabled = effectiveBatterySaver,
    pictureInPictureMode = pictureInPictureMode,
    thermalTier = appliedThermalTier,
    governorMaxScale = currentBudget.dynamicResMaxScale,
    governorMinScale = currentBudget.dynamicResMinScale,
    deviceTier = deviceTier,
    gameMode = displayPowerMonitor.telemetry.value.powerState.gameMode,
    dynamicResolutionSupported = useEs3Pipeline &&
        (postBloomPass?.isFboBroken != true) &&
        softwareRendererCaps.allowOffscreenPostProcessing,
)

internal fun GlesWorldRenderer.syncAppliedRenderScaleStats(
    scale: Float,
    dynamicResActive: Boolean,
) {
    appliedRenderScale = scale
    appliedDynamicResolutionActive = dynamicResActive
    val percent = appliedRenderScalePercent()
    if (stats.maxRenderScalePercent != percent) {
        stats = stats.copy(maxRenderScalePercent = percent)
    }
}

internal fun GlesWorldRenderer.applySurfaceScaleIfNeeded(holder: SurfaceHolder?) {
    if (holder == null) return
    // A fixed buffer may not get a callback when its View layout changes.
    attachedSurface?.let { surfaceScaleState.onLayoutSizeChanged(it.width, it.height) }
    when (
        resolveGlesWorldSurfaceScaleAction(
            surfaceScaleState = surfaceScaleState,
            isHealthyEs3Fbo = glContext.isEs3 &&
                softwareRendererCaps.allowOffscreenPostProcessing &&
                postBloomPass?.isFboBroken != true,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            pictureInPictureMode = pictureInPictureMode,
            thermalTier = appliedThermalTier,
            governorMaxScale = currentBudget.dynamicResMaxScale,
        )
    ) {
        GlesSurfaceScaleAction.NO_OP -> Unit

        GlesSurfaceScaleAction.SET_FIXED_SIZE -> {
            val targetW = surfaceScaleState.appliedFixedWidth
            val targetH = surfaceScaleState.appliedFixedHeight
            holder.setFixedSize(targetW, targetH)
        }

        GlesSurfaceScaleAction.RESTORE_NATIVE -> holder.setSizeFromLayout()
    }
}
