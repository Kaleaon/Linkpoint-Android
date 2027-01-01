package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarQualityResolution
import app.linkpoint.viewer.world.shared.RendererScratchLifecycleCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import java.util.UUID
import java.util.concurrent.Executor

internal fun WorldRenderer.createSecondaryViews(): SecondaryFilamentViewPool<View> = SecondaryFilamentViewPool(
    createView = { engine.createView() },
    configureView = { role, secondaryView ->
        environmentDelegate.syncSecondaryViewFromPrimary(role, secondaryView)
    },
    destroyView = { secondaryView ->
        secondaryView.colorGrading = null
        secondaryView.scene = null
        secondaryView.camera = null
        secondaryView.renderTarget = null
        engine.destroyView(secondaryView)
    },
    isTeardownAbandoned = { teardownAbandoned },
)

internal fun WorldRenderer.createScratchLifecycleCoordinator(): RendererScratchLifecycleCoordinator = RendererScratchLifecycleCoordinator().apply {
    register(
        onMemoryTrim = { tier ->
            if (tier.isAggressive) {
                avatarRenderer.trimBoneStagingBuffers()
            }
        },
        onRegionChange = {
            avatarRenderer.trimBoneStagingBuffers()
        },
        onDestroy = {
            avatarRenderer.trimBoneStagingBuffers()
        },
    )
    register(
        onMemoryTrim = {
            bgPrepWorker.invalidate()
        },
        onRegionChange = {
            bgPrepWorker.invalidate()
        },
        onDestroy = {
            bgPrepWorker.shutdown()
        },
    )
}

internal fun WorldRenderer.createFirstFrameCallbackTracker(): FirstFrameSwapChainCallbackTracker<SwapChain> {
    val directCallbackExecutor = Executor { it.run() }
    val swapChainFrameScheduledRunnable = Runnable {
        if (destroyed) return@Runnable
        val _ = gpuCompletionTracker.onFrameScheduled(System.nanoTime())
    }
    val swapChainFrameCompletedRunnable = Runnable {
        if (destroyed) return@Runnable
        val _ = gpuCompletionTracker.onFrameCompleted(System.nanoTime())
        if (!firstFrameGate.hasCompleted || regionFirstFrameGate.isArmed) {
            val _ = mainHandler.post(firstFrameCompletedRunnable)
        }
    }
    return FirstFrameSwapChainCallbackTracker(
        attachCallback = { sc ->
            sc.setFrameScheduledCallback(directCallbackExecutor, swapChainFrameScheduledRunnable)
            sc.setFrameCompletedCallback(directCallbackExecutor, swapChainFrameCompletedRunnable)
        },
        detachCallback = { sc ->
            sc.setFrameScheduledCallback(null, null)
            sc.setFrameCompletedCallback(null, null)
            gpuCompletionTracker.reset()
        },
        cancelPendingRunnable = { mainHandler.removeCallbacks(firstFrameCompletedRunnable) },
    )
}

internal fun WorldRenderer.syncMultiFaceBlendTracking(d: Drawn) {
    if (d.blendOrderEntity != 0 && d.blendOrderFaceIndices.size >= 2) {
        if (d.blendOrderTrackIndex < 0) {
            d.blendOrderTrackIndex = multiFaceBlendDrawn.size
            multiFaceBlendDrawn.add(d)
        }
    } else {
        untrackMultiFaceBlendDrawn(d)
    }
}

internal fun WorldRenderer.untrackMultiFaceBlendDrawn(d: Drawn) {
    val idx = d.blendOrderTrackIndex
    if (idx < 0) return
    val lastIdx = multiFaceBlendDrawn.size - 1
    if (idx <= lastIdx) {
        if (idx != lastIdx) {
            val moved = multiFaceBlendDrawn[lastIdx]
            multiFaceBlendDrawn[idx] = moved
            moved.blendOrderTrackIndex = idx
        }
        val _ = multiFaceBlendDrawn.removeAt(lastIdx)
    }
    d.blendOrderTrackIndex = -1
}

internal fun WorldRenderer.clearMultiFaceBlendTracking() {
    for (i in 0 until multiFaceBlendDrawn.size) {
        multiFaceBlendDrawn[i].blendOrderTrackIndex = -1
    }
    multiFaceBlendDrawn.clear()
}

internal fun WorldRenderer.effectiveTerrainMaxTextureDimension(): Int = if (gpuMipmapGenerationSupported) {
    textureFetcherRef.maxDimension
} else {
    minOf(textureFetcherRef.maxDimension, TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED)
}

internal fun WorldRenderer.findParticleBatchSlot(textureId: UUID, blendMode: Int): FilamentParticleBatchSlot? {
    for (i in 0 until particleBatches.size) {
        val slot = particleBatches[i]
        if (slot.blendMode == blendMode && slot.textureId == textureId) return slot
    }
    return null
}

internal fun WorldRenderer.resolveAvatarQualityPolicy(
    budget: AdaptiveFrameGovernor.BudgetSnapshot = currentBudget,
): AvatarQualityResolution = SharedAvatarQualityPolicy.resolve(
    tierPolicy = RenderTierPolicy.forTier(deviceTier),
    budget = budget,
    worldLodFactor = lodFactor,
    userAvatarLodFactor = avatarLodFactor,
    worldPbrMaterialsEnabled = effectivePbrMaterialsEnabled(),
    userAvatarPbrMaterialsMode = avatarPbrMaterialsMode,
    worldDrawDistanceMeters = drawDistanceMeters,
    userAvatarDrawDistanceMeters = avatarDrawDistanceMeters,
    rlvaMaxAvatarDistanceMeters = rlvaMaxAvatarDistanceMeters,
    userMaxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
    batterySaverEnabled = effectiveBatterySaver,
    thermalProtectionActive = appliedThermalTier == ThermalHeadroomTier.THROTTLED,
    pbrAutoDisabledForVulkan = pbrAutoDisabledForVulkan,
)

internal fun WorldRenderer.isPbrEnabledForObject(o: SimObject): Boolean {
    if (deviceTier == DeviceTier.CONSTRAINED) return false
    val attachRoot = session.scene.attachmentRoot(o)
    return if (attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint)) {
        resolveAvatarQualityPolicy().avatarPbrEnabled
    } else {
        effectivePbrMaterialsEnabled()
    }
}

internal fun WorldRenderer.resolveExtendedPbrPassesAllowed(o: SimObject, hud: Boolean = false): Boolean {
    if (hud || o.isAvatar) return true
    val attachRoot = session.scene.attachmentRoot(o)
    return if (attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint)) {
        resolveAvatarQualityPolicy().avatarPbrExtendedPassesAllowed
    } else {
        true
    }
}
