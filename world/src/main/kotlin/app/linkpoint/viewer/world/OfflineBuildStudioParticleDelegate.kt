package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.viewer.world.shared.SharedParticleStepCoordinator
import com.google.android.filament.Texture
import java.util.UUID

internal fun hasActiveOfflineParticleSource(
    scene: SceneStore,
    previewOverride: ParticlePreviewOverride?,
): Boolean {
    if (previewOverride != null && scene.get(previewOverride.localId) != null) {
        return true
    }
    return scene.particleObjects().isNotEmpty()
}

internal fun computeOfflineParticleStepDt(
    frameTimeNanos: Long,
    lastStepFrameTimeNanos: Long,
): Float {
    if (lastStepFrameTimeNanos <= 0L || frameTimeNanos <= lastStepFrameTimeNanos) {
        return DEFAULT_OFFLINE_PARTICLE_STEP_DT
    }
    return ((frameTimeNanos - lastStepFrameTimeNanos) / 1_000_000_000f)
        .coerceIn(MIN_OFFLINE_PARTICLE_STEP_DT, MAX_OFFLINE_PARTICLE_STEP_DT)
}

internal fun shouldContinueOfflineParticleAnimation(
    scene: SceneStore,
    previewOverride: ParticlePreviewOverride?,
    totalSprites: Int,
): Boolean = totalSprites > 0 || hasActiveOfflineParticleSource(scene, previewOverride)

private const val DEFAULT_OFFLINE_PARTICLE_STEP_DT = 1f / 60f
private const val MIN_OFFLINE_PARTICLE_STEP_DT = 1f / 240f
private const val MAX_OFFLINE_PARTICLE_STEP_DT = 0.1f

/**
 * Dedicated particle simulation and Filament [ParticleBatch] rendering delegate for
 * [OfflineBuildStudioRenderer].
 *
 * Mirrors [WorldRendererParticleDelegate] while keeping [MaterialLoadProfile.STUDIO] startup lean
 * by lazily loading the four particle shaders only when an active emitter or preview override is
 * present, and returning `false` from [stepParticles] once idle so [BuildStudioFramePacer] drops
 * back to demand-driven scheduling.
 */
internal class OfflineBuildStudioParticleDelegate(
    private val host: OfflineBuildStudioRenderer,
) {
    private val particleStepCoordinator = SharedParticleStepCoordinator()
    private val particleStepBatches = ParticleBatchSet()
    private val particleBatches = ArrayList<FilamentParticleBatchSlot>()
    private val particleLeftScratch = FloatArray(3)
    private val particleUpScratch = FloatArray(3)
    private val particleSceneIrradiance = FloatArray(3)
    private val studioFilter = RenderDebugFilter()
    private var lastStepFrameTimeNanos: Long = 0L

    var hasActiveParticlesThisFrame: Boolean = false
        private set

    fun onPaused() {
        lastStepFrameTimeNanos = 0L
    }

    /**
     * Steps scene particle emitters and any active [ParticlePreviewOverride], uploads billboard
     * vertices into [ParticleBatch] slots, and returns `true` while continuous animation frames
     * should remain scheduled.
     */
    fun stepParticles(frameTimeNanos: Long): Boolean {
        val sceneStore = host.session.scene
        val preview = host.particlePreviewOverride
        val hasSource = hasActiveOfflineParticleSource(sceneStore, preview)
        if (!hasSource && particleStepCoordinator.activeEmitterCount == 0 && particleBatches.isEmpty()) {
            lastStepFrameTimeNanos = 0L
            hasActiveParticlesThisFrame = false
            return false
        }
        val mats = host.materials ?: return false
        val activeScene = host.scene ?: return false
        val activeCamera = host.camera ?: return false
        if (hasSource && !mats.ensureParticleMaterialsLoaded()) {
            lastStepFrameTimeNanos = 0L
            hasActiveParticlesThisFrame = false
            return false
        }

        val dt = computeOfflineParticleStepDt(frameTimeNanos, lastStepFrameTimeNanos)
        lastStepFrameTimeNanos = frameTimeNanos
        val eye = host.cameraState.eyePosition()
        val maxParticles = DeviceTierDefaults.forTier(host.deviceTier).maxParticles
        val batches = particleStepCoordinator.step(
            dt = dt,
            scene = sceneStore,
            camX = eye.x,
            camY = eye.y,
            camZ = eye.z,
            drawDistanceMeters = OfflineBuildStudioRenderer.FAR_PLANE_METERS,
            filter = studioFilter,
            isMouselook = false,
            maxParticles = maxParticles,
            particleStepDivisor = 1,
            frustumCuller = null,
            outBatches = particleStepBatches,
            previewOverride = preview,
        ).batches

        val l = particleLeftScratch
        val u = particleUpScratch
        activeCamera.getLeftVector(l)
        activeCamera.getUpVector(u)

        val lighting = host.currentLighting()
        computeParticleSceneIrradiance(lighting.ambient, lighting.lightColor, particleSceneIrradiance)
        val irrR = particleSceneIrradiance[0]
        val irrG = particleSceneIrradiance[1]
        val irrB = particleSceneIrradiance[2]

        val particleLimits = resolveFilamentParticleBufferLimits(host.deviceTier)
        if (mats.areParticleMaterialsReady) {
            for (b in 0 until batches.batchCount) {
                val texId = batches.textureIdAt(b)
                val blendMode = batches.blendModeAt(b)
                if (findParticleBatchSlot(texId, blendMode) != null) continue
                if (particleBatches.size >= particleLimits.maxBatches) {
                    var inactiveIdx = -1
                    for (i in 0 until particleBatches.size) {
                        val candidate = particleBatches[i]
                        if (!batches.contains(candidate.textureId, candidate.blendMode)) {
                            inactiveIdx = i
                            break
                        }
                    }
                    if (inactiveIdx < 0) break
                    val evicted = particleBatches.removeAt(inactiveIdx)
                    mats.unregisterParticleInstance(evicted.materialInstance)
                    evicted.batch.destroy()
                    host.engine.destroyMaterialInstance(evicted.materialInstance)
                }
                val blendPreset = resolveFilamentParticleBlendPreset(blendMode)
                val baseMaterial = when (blendPreset) {
                    FilamentParticleBlendPreset.TRANSPARENT -> mats.particle
                    FilamentParticleBlendPreset.ADD -> mats.particleAdd
                    FilamentParticleBlendPreset.MULTIPLY -> mats.particleMultiply
                    FilamentParticleBlendPreset.SCREEN -> mats.particleScreen
                }
                val mi = baseMaterial.createInstance()
                mi.setParameter("uUseTexture", 0f)
                mi.setParameter("uTexture", mats.white, mats.sampler)
                mi.setParameter("uDepthNear", OfflineBuildStudioRenderer.NEAR_PLANE_METERS)
                mi.setParameter("uDepthFar", OfflineBuildStudioRenderer.FAR_PLANE_METERS)
                mi.setParameter("uSoftFadeDistance", ParticleBatch.DEFAULT_SOFT_FADE_DISTANCE_METERS)
                mi.setParameter("uSceneDepthMap", mats.white, mats.shadowMapSampler)
                mi.setParameter("uUseSceneDepth", 0f)
                mats.registerParticleInstance(mi)
                val slot = FilamentParticleBatchSlot(
                    textureId = texId,
                    blendMode = blendMode,
                    batch = ParticleBatch(
                        engine = host.engine,
                        scene = activeScene,
                        material = mi,
                        capacity = particleLimits.batchCapacity,
                        blendPreset = blendPreset,
                    ),
                    materialInstance = mi,
                    depthBound = true,
                    boundDepthTexture = null,
                )
                val _ = particleBatches.add(slot)
            }
        }

        var total = 0
        for (i in 0 until particleBatches.size) {
            val slot = particleBatches[i]
            val sprites = batches.find(slot.textureId, slot.blendMode)
            if (AvatarTextureSlots.isInvisibleTexture(slot.textureId)) {
                val _ = slot.batch.update(null, -l[0], -l[1], -l[2], u[0], u[1], u[2], eye.x, eye.y, eye.z)
                continue
            }
            val needsTexture = slot.textureId != FaceAppearance.NULL_ID && slot.textureId != FaceAppearance.BLANK_ID
            if (needsTexture && !slot.textureApplied) {
                val tex = host.uploadedTextures.colorTexture(slot.textureId)
                if (tex != null) {
                    val requiresSrgbDecode = host.uploadedTextures.colorTextureRequiresShaderSrgbDecode(slot.textureId)
                    slot.materialInstance.setParameter(
                        "uUseTexture",
                        TextureRebindLogic.resolveLitColorUseFlag(
                            hasTexture = true,
                            requiresShaderSrgbDecode = requiresSrgbDecode,
                        ),
                    )
                    slot.materialInstance.setParameter("uTexture", tex, mats.sampler)
                    slot.textureApplied = true
                    slot.boundTexture = tex
                }
            }
            val readyToDraw = FilamentRenderPolicy.shouldRenderParticleBatch(
                hasRequestedTexture = needsTexture,
                textureResident = slot.textureApplied,
            )
            val drawnSprites = if (readyToDraw) sprites else null
            total += slot.batch.update(
                drawnSprites,
                -l[0],
                -l[1],
                -l[2],
                u[0],
                u[1],
                u[2],
                eye.x,
                eye.y,
                eye.z,
                irradianceR = irrR,
                irradianceG = irrG,
                irradianceB = irrB,
            )
        }

        val shouldContinue = shouldContinueOfflineParticleAnimation(sceneStore, preview, total)
        if (!shouldContinue) {
            lastStepFrameTimeNanos = 0L
        }
        hasActiveParticlesThisFrame = total > 0
        return shouldContinue
    }

    fun onBeforeDestroyTexture(oldTexture: Texture) {
        val mats = host.materials ?: return
        for (i in 0 until particleBatches.size) {
            val slot = particleBatches[i]
            if (slot.boundTexture !== oldTexture) continue
            slot.materialInstance.setParameter("uUseTexture", 0f)
            slot.materialInstance.setParameter("uTexture", mats.white, mats.sampler)
            slot.textureApplied = false
            slot.boundTexture = null
        }
    }

    fun clearGpuResources() {
        val mats = host.materials
        for (i in 0 until particleBatches.size) {
            val slot = particleBatches[i]
            mats?.unregisterParticleInstance(slot.materialInstance)
            slot.batch.destroy()
            host.engine.destroyMaterialInstance(slot.materialInstance)
        }
        particleBatches.clear()
        particleStepCoordinator.clear()
        lastStepFrameTimeNanos = 0L
        hasActiveParticlesThisFrame = false
    }

    fun abandonCpuOnly() {
        particleBatches.clear()
        particleStepCoordinator.clear()
        lastStepFrameTimeNanos = 0L
        hasActiveParticlesThisFrame = false
    }

    private fun findParticleBatchSlot(textureId: UUID, blendMode: Int): FilamentParticleBatchSlot? {
        for (i in 0 until particleBatches.size) {
            val slot = particleBatches[i]
            if (slot.textureId == textureId && slot.blendMode == blendMode) return slot
        }
        return null
    }
}
