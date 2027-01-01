package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_FAR
import app.linkpoint.viewer.world.WorldRenderer.Companion.CAMERA_NEAR
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedParticleStepCoordinator
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.*
import kotlinx.coroutines.flow.update
import java.util.UUID

internal class WorldRendererParticleDelegate(
    private val host: WorldRenderer,
) {
    private var cachedMuteEntries: List<MuteEntry>? = null
    private var cachedMutedParticleIds: Set<UUID> = emptySet()

    private fun resolveMutedParticleIds(entries: List<MuteEntry>): Set<UUID> {
        if (entries === cachedMuteEntries) return cachedMutedParticleIds
        val resolved = SharedParticleStepCoordinator.resolveMutedParticleIds(entries)
        cachedMuteEntries = entries
        cachedMutedParticleIds = resolved
        return resolved
    }

    fun stepParticles(dt: Float) {
        with(host) {
            val effectsBudget = resolveEffectsBudget()
            val effectiveMaxParticles = if (griefPanicShieldActive || safeArrivalOverrideActive) 0 else effectsBudget.maxParticles
            val activeCubemap = activeFrameCubemapToken.pose
            val eyeX = activeCubemap?.eye?.x ?: camPos[0]
            val eyeY = activeCubemap?.eye?.y ?: camPos[1]
            val eyeZ = activeCubemap?.eye?.z ?: camPos[2]
            val batches = particleStepCoordinator.step(
                dt = dt,
                scene = session.scene,
                camX = eyeX,
                camY = eyeY,
                camZ = eyeZ,
                drawDistanceMeters = effectiveDrawDistanceMeters(),
                filter = renderDebugFilter,
                isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
                maxParticles = effectiveMaxParticles,
                particleStepDivisor = effectsBudget.particleStepDivisor,
                frustumCuller = frustumCuller,
                assetBlacklist = assetBlacklist,
                ownLocalId = ownLocalId,
                selfUuid = session.selfId,
                isJellyDolled = avatarRenderer::isJellyDolled,
                attachmentWorldTransform = { ownerAvatar, avPos, avRot, attachRoot, o ->
                    avatarRenderer.attachmentWorldTransform(
                        ownerAvatar,
                        avPos,
                        avRot,
                        attachRoot,
                        o,
                        session.scene,
                        isRigged = drawn[o.localId]?.isRiggedAttachment == true,
                        isAnimesh = drawn[o.localId]?.isAnimesh == true || session.scene.animeshRoot(o) != null,
                    )?.let { it.first to it.second }
                },
                outBatches = particleStepBatches,
                griefGuard = griefGuard,
                mouselookSelfVisibility = mouselookSelfVisibilitySnapshot,
                isHeadRiggedMesh = meshes::peekIsHeadRigged,
                wind = SharedParticleStepCoordinator.resolveParticleWind(latestWeatherFrame),
                mutedParticleIds = resolveMutedParticleIds(session.muteList.value),
                previewOverride = particlePreviewOverride,
            ).batches
            val l = particleLeftScratch
            val u = particleUpScratch
            if (activeCubemap != null) {
                CubemapCaptureCoordinator.computeBillboardBasis(activeCubemap, l, u)
            } else {
                camera.getLeftVector(l)
                camera.getUpVector(u)
            }
            var total = 0
            val particleLimits = resolveFilamentParticleBufferLimits(deviceTier)
            val effectiveParticleDepth = resolveEffectiveParticleDepthTexture(activeParticleSceneDepthTexture)
            computeParticleSceneIrradiance(lighting.ambient, lighting.lightColor, particleSceneIrradiance)
            val irrR = particleSceneIrradiance[0]
            val irrG = particleSceneIrradiance[1]
            val irrB = particleSceneIrradiance[2]
            // One batch per (texture, blendMode) pair; evict inactive empty batches if capacity is reached.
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
                    materials.unregisterParticleInstance(evicted.materialInstance)
                    evicted.batch.destroy()
                    engine.destroyMaterialInstance(evicted.materialInstance)
                    if (evicted.boundTexture != null) {
                        gpuTextures.touch(evicted.textureId)
                    }
                }
                val blendPreset = resolveFilamentParticleBlendPreset(blendMode)
                val baseMaterial = when (blendPreset) {
                    FilamentParticleBlendPreset.TRANSPARENT -> materials.particle
                    FilamentParticleBlendPreset.ADD -> materials.particleAdd
                    FilamentParticleBlendPreset.MULTIPLY -> materials.particleMultiply
                    FilamentParticleBlendPreset.SCREEN -> materials.particleScreen
                }
                val mi = baseMaterial.createInstance()
                mi.setParameter("uUseTexture", 0f)
                mi.setParameter("uTexture", materials.white, materials.sampler)
                mi.setParameter("uDepthNear", CAMERA_NEAR)
                mi.setParameter("uDepthFar", CAMERA_FAR)
                mi.setParameter("uSoftFadeDistance", ParticleBatch.DEFAULT_SOFT_FADE_DISTANCE_METERS)
                materials.registerParticleInstance(mi)
                val slot = FilamentParticleBatchSlot(
                    textureId = texId,
                    blendMode = blendMode,
                    batch = ParticleBatch(
                        engine = engine,
                        scene = scene,
                        material = mi,
                        capacity = particleLimits.batchCapacity,
                        blendPreset = blendPreset,
                    ),
                    materialInstance = mi,
                )
                applyParticleDepthBinding(slot, effectiveParticleDepth, force = true)
                particleBatches.add(slot)
            }
            if (batches.isNotEmpty) {
                sharedPool.pumpAsyncStreams(textureFetcherRef)
                gpuTextures.drainPriorityQueueAndCollectUploaded(currentBudget.maxUploadsPerFrame)
            }
            for (i in 0 until particleBatches.size) {
                val slot = particleBatches[i]
                applyParticleDepthBinding(slot, effectiveParticleDepth)
                val sprites = batches.find(slot.textureId, slot.blendMode)
                val isInvisibleTex = AvatarTextureSlots.isInvisibleTexture(slot.textureId)
                if (isInvisibleTex) {
                    val _ = slot.batch.update(null, -l[0], -l[1], -l[2], u[0], u[1], u[2], eyeX, eyeY, eyeZ)
                    continue
                }
                val needsTexture = slot.textureId != FaceAppearance.NULL_ID && slot.textureId != FaceAppearance.BLANK_ID
                // Use the particle's texture once it is available; suppress rendering while downloading
                // so pending particle emitters never draw as opaque white placeholder squares.
                if (needsTexture && !slot.textureApplied) {
                    val tex = gpuTextures.get(
                        slot.textureId,
                        targetMaxDimension = 256,
                        colorSpace = TextureColorSpace.SRGB,
                    )
                    if (tex != null) {
                        slot.materialInstance.setParameter(
                            "uUseTexture",
                            TextureRebindLogic.resolveLitColorUseFlag(
                                hasTexture = true,
                                requiresShaderSrgbDecode = tex.requiresShaderSrgbDecode,
                            ),
                        )
                        slot.materialInstance.setParameter("uTexture", tex.texture, materials.sampler)
                        slot.textureApplied = true
                        slot.boundTexture = tex.texture
                    } else if (sprites != null && sprites.isNotEmpty) {
                        gpuTextures.enqueuePriority(
                            slot.textureId,
                            PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                            0f,
                            targetMaxDimension = 256,
                            highPriority = false,
                            colorSpace = TextureColorSpace.SRGB,
                        )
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
                    eyeX,
                    eyeY,
                    eyeZ,
                    irradianceR = irrR,
                    irradianceG = irrG,
                    irradianceB = irrB,
                )
            }
            hasActiveParticlesThisFrame = total > 0
            stats = stats.copy(particles = total)
        }
    }

    fun destroyParticleBatches(touchTextures: Boolean = true) {
        with(host) {
            for (i in 0 until particleBatches.size) {
                val slot = particleBatches[i]
                if (touchTextures && slot.boundTexture != null) {
                    gpuTextures.touch(slot.textureId)
                }
                materials.unregisterParticleInstance(slot.materialInstance)
                slot.batch.destroy()
                engine.destroyMaterialInstance(slot.materialInstance)
            }
            particleBatches.clear()
            hasActiveParticlesThisFrame = false
        }
    }

    fun rebindParticleBatchTexture(
        oldTexture: Texture,
        replacement: Texture?,
        replacementRequiresShaderSrgbDecode: Boolean = false,
    ) {
        with(host) {
            for (i in 0 until particleBatches.size) {
                val slot = particleBatches[i]
                if (slot.boundTexture !== oldTexture) continue
                if (replacement != null) {
                    slot.materialInstance.setParameter(
                        "uUseTexture",
                        TextureRebindLogic.resolveLitColorUseFlag(
                            hasTexture = true,
                            requiresShaderSrgbDecode = replacementRequiresShaderSrgbDecode,
                        ),
                    )
                    slot.materialInstance.setParameter("uTexture", replacement, materials.sampler)
                    slot.boundTexture = replacement
                } else {
                    slot.materialInstance.setParameter("uUseTexture", 0f)
                    slot.materialInstance.setParameter("uTexture", materials.white, materials.sampler)
                    slot.textureApplied = false
                    slot.boundTexture = null
                }
            }
        }
    }

    fun invalidateEvictedTexture(textureId: UUID) {
        with(host) {
            var anyCleared = false
            for (d in drawn.values) {
                var drawnCleared = false
                for (i in d.faces.indices) {
                    if (d.applied[i] == textureId) {
                        d.applied[i] = null
                        d.appliedPreview[i] = false
                        d.pbrFp[i] = Int.MIN_VALUE
                        drawnCleared = true
                    }
                    if (d.appliedNormal[i] == textureId) {
                        d.appliedNormal[i] = null
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                    if (d.appliedLuminanceBump[i] == textureId) {
                        d.appliedLuminanceBump[i] = null
                        d.appliedLuminanceBumpUsage[i] = null
                        drawnCleared = true
                    }
                    if (d.appliedMr[i] == textureId) {
                        d.appliedMr[i] = null
                        d.appliedOrmPacked[i] = false
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                    if (d.appliedOcclusion[i] == textureId) {
                        d.appliedOcclusion[i] = null
                        d.appliedOrmPacked[i] = false
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                    if (d.appliedEmissive[i] == textureId) {
                        d.appliedEmissive[i] = null
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                    if (d.appliedSpecular[i] == textureId || d.appliedSpecularColor[i] == textureId) {
                        if (d.appliedSpecular[i] == textureId) d.appliedSpecular[i] = null
                        if (d.appliedSpecularColor[i] == textureId) d.appliedSpecularColor[i] = null
                        d.appliedSpecularChannelMask[i] = SpecularChannelMode.MASK_NONE
                        d.appliedSpecularPacked[i] = false
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                    if (d.appliedClearcoat[i] == textureId ||
                        d.appliedClearcoatRoughness[i] == textureId ||
                        d.appliedIridescence[i] == textureId ||
                        d.appliedIridescenceThickness[i] == textureId
                    ) {
                        if (d.appliedClearcoat[i] == textureId) d.appliedClearcoat[i] = null
                        if (d.appliedClearcoatRoughness[i] == textureId) d.appliedClearcoatRoughness[i] = null
                        if (d.appliedIridescence[i] == textureId) d.appliedIridescence[i] = null
                        if (d.appliedIridescenceThickness[i] == textureId) d.appliedIridescenceThickness[i] = null
                        d.appliedClearcoatChannelMask[i] = 0f
                        d.appliedClearcoatPacked[i] = false
                        d.appliedIridescenceChannelMask[i] = 0f
                        d.appliedClearcoatIridescencePacked[i] = false
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                    if (d.appliedClearcoatNormal[i] == textureId) {
                        d.appliedClearcoatNormal[i] = null
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                    if (d.appliedSheen[i] == textureId ||
                        d.appliedSheenRoughness[i] == textureId ||
                        d.appliedDiffuseTransmission[i] == textureId ||
                        d.appliedDiffuseTransmissionColor[i] == textureId
                    ) {
                        if (d.appliedSheen[i] == textureId) d.appliedSheen[i] = null
                        if (d.appliedSheenRoughness[i] == textureId) d.appliedSheenRoughness[i] = null
                        if (d.appliedDiffuseTransmission[i] == textureId) d.appliedDiffuseTransmission[i] = null
                        if (d.appliedDiffuseTransmissionColor[i] == textureId) d.appliedDiffuseTransmissionColor[i] = null
                        d.appliedSheenChannelMask[i] = 0f
                        d.appliedSheenPacked[i] = false
                        d.appliedDiffuseTransmissionChannelMask[i] = 0f
                        d.appliedDiffuseTransmissionPacked[i] = false
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                    if (d.appliedAnisotropy[i] == textureId) {
                        d.appliedAnisotropy[i] = null
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                    if (d.appliedTransmission[i] == textureId || d.appliedThickness[i] == textureId) {
                        if (d.appliedTransmission[i] == textureId) d.appliedTransmission[i] = null
                        if (d.appliedThickness[i] == textureId) d.appliedThickness[i] = null
                        d.appliedTransmissionThicknessChannelMask[i] = 0f
                        d.appliedTransmissionThicknessPacked[i] = false
                        d.appliedPbrPreview[i] = false
                        drawnCleared = true
                    }
                }
                if (drawnCleared) {
                    d.staticSingletonSynced = false
                    anyCleared = true
                }
            }
            hudRenderer.invalidateAppliedTexture(textureId)
            val invalidatedStatic = preparedStaticCandidateCache.markDirtyForTexture(textureId)
            if (invalidatedStatic > 0 || staticInstancePool.hasTexture(textureId)) {
                anyCleared = true
            }
            if (anyCleared) {
                forceSync = true
            }
        }
    }
}
