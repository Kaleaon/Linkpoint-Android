package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SKIN_PBR
import app.linkpoint.viewer.world.WorldRenderer.Companion.INVISIBLE_APPEARANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.WHITE_APPEARANCE
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackKey
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.canPackClearcoatIridescenceTransforms
import app.linkpoint.viewer.world.shared.canPackDiffuseTransmissionTransforms
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoat
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoatIridescence
import app.linkpoint.viewer.world.shared.resolveProgressiveSheen
import app.linkpoint.viewer.world.shared.resolveProgressiveSheenOrDiffuseTransmission
import com.google.android.filament.*
import java.util.UUID

internal fun WorldRendererSceneSyncDelegate.isLitBlendAllowedImpl(): Boolean = with(host) {
    WorldRenderOptimization.isLitBlendAllowed(
        batterySaverActive = effectiveBatterySaver,
        budgetTier = currentBudget.tier,
        tierPolicy = RenderTierPolicy.forTier(deviceTier),
        primLitBlendReady = materials.isPrimLitBlendReady,
    )
}

internal fun WorldRendererSceneSyncDelegate.isLitRefractionAllowedImpl(): Boolean = with(host) {
    WorldRenderOptimization.isLitRefractionAllowed(
        postProcessingSupported = postProcessingSupported,
        batterySaverActive = effectiveBatterySaver,
        budgetTier = currentBudget.tier,
        tierPolicy = RenderTierPolicy.forTier(deviceTier),
        primLitRefractReady = materials.primLitRefract != null,
        thermalThrottling = currentPowerLoadPolicy().thermalThrottling,
        primLitRefractThinReady = materials.primLitRefractThin != null,
    )
}

internal fun WorldRendererSceneSyncDelegate.isAvatarSkinSubsurfaceAllowedImpl(masked: Boolean = false): Boolean = with(host) {
    WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
        tierPolicy = RenderTierPolicy.forTier(deviceTier),
        materialReady = if (masked) materials.isAvatarSkinSssMaskReady else materials.isAvatarSkinSssReady,
        batterySaverActive = effectiveBatterySaver,
        budgetTier = currentBudget.tier,
        thermalThrottling = currentPowerLoadPolicy().thermalThrottling,
    )
}

internal fun WorldRendererSceneSyncDelegate.isTwoPassBlendAllowedImpl(litBlendAllowed: Boolean = host.isLitBlendAllowed()): Boolean = with(host) {
    WorldRenderOptimization.isTwoPassBlendAllowed(
        batterySaverActive = effectiveBatterySaver,
        budgetTier = currentBudget.tier,
        tierPolicy = RenderTierPolicy.forTier(deviceTier),
        thermalPressure = displayPowerMonitor.telemetry.value.powerState.thermalPressure,
        primBlend2PassReady = materials.isPrimBlend2PassReady,
        primLitBlend2PassReady = materials.isPrimLitBlend2PassReady,
        litBlendAllowed = litBlendAllowed,
    )
}

internal fun WorldRendererSceneSyncDelegate.materialInstanceForFaceImpl(d: Drawn, faceIndex: Int): MaterialInstance? {
    with(host) {
        for (p in d.primaryFaceIndices.indices) {
            if (d.primaryFaceIndices[p] == faceIndex) {
                val inst = rm.getInstance(d.entity)
                return if (inst != 0) rm.getMaterialInstanceAt(inst, p) else null
            }
        }
        if (d.blendEntity != 0) {
            for (p in d.blendFaceIndices.indices) {
                if (d.blendFaceIndices[p] == faceIndex) {
                    val inst = rm.getInstance(d.blendEntity)
                    return if (inst != 0) rm.getMaterialInstanceAt(inst, p) else null
                }
            }
        }
        if (d.headEntity != 0) {
            for (p in d.headFaceIndices.indices) {
                if (d.headFaceIndices[p] == faceIndex) {
                    val inst = rm.getInstance(d.headEntity)
                    return if (inst != 0) rm.getMaterialInstanceAt(inst, p) else null
                }
            }
        }
        return null
    }
}

internal fun WorldRendererSceneSyncDelegate.applyFaceMaterialInPlaceImpl(d: Drawn, faceIndex: Int, mi: MaterialInstance) {
    with(host) {
        for (p in d.primaryFaceIndices.indices) {
            if (d.primaryFaceIndices[p] == faceIndex) {
                val inst = rm.getInstance(d.entity)
                if (inst != 0) {
                    rm.setMaterialInstanceAt(inst, p, mi)
                    d.invalidateTexAnimUv(faceIndex)
                }
                return
            }
        }
        if (d.blendEntity != 0) {
            for (p in d.blendFaceIndices.indices) {
                if (d.blendFaceIndices[p] == faceIndex) {
                    val inst = rm.getInstance(d.blendEntity)
                    if (inst != 0) {
                        rm.setMaterialInstanceAt(inst, p, mi)
                        d.invalidateTexAnimUv(faceIndex)
                    }
                    return
                }
            }
        }
        if (d.headEntity != 0) {
            for (p in d.headFaceIndices.indices) {
                if (d.headFaceIndices[p] == faceIndex) {
                    val inst = rm.getInstance(d.headEntity)
                    if (inst != 0) {
                        rm.setMaterialInstanceAt(inst, p, mi)
                        d.invalidateTexAnimUv(faceIndex)
                    }
                    return
                }
            }
        }
    }
}

internal fun WorldRendererSceneSyncDelegate.buildDrawnRenderableComponent(
    entity: Int,
    d: Drawn,
    faceIndices: IntArray,
    priority: Int,
    waterLayerMaskValues: Int?,
    isMirror: Boolean,
    hud: Boolean,
    castShadows: Boolean,
    addToScene: Boolean,
) {
    with(host) {
        d.owner.remove(entity)
        if (rm.hasComponent(entity)) {
            rm.destroy(entity)
        }
        val b = RenderableManager.Builder(faceIndices.size)
        if (d.isGpuSkinned && d.boneCount > 0) {
            val sb = d.skinningBuffer
            if (sb != null) {
                b.skinning(sb, d.boneCount, d.skinningBufferOffset)
            } else {
                b.skinning(d.boneCount)
            }
        }
        val mtb = d.morphTargetBuffer
        val morphFaceOffsets = if (mtb != null) {
            b.morphing(mtb)
            AvatarBodyMesh.MORPH_TARGETS.faceVertexOffsets
        } else {
            null
        }
        val wireframe = !hud && renderDebugFilter.showWireframe
        val assignBlendOrder = !hud &&
            priority == FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES &&
            faceIndices.size >= 2
        val initialBlendOrders = if (assignBlendOrder) {
            val existing = d.appliedBlendOrders
            val ranks = if (existing != null && existing.size == faceIndices.size) {
                existing
            } else {
                IntArray(faceIndices.size)
            }
            WorldRenderOptimization.DynamicBlendOrder.computeInitialBlendOrders(
                faceIndices = faceIndices,
                faceLocalSortCenters = d.faceLocalSortCenters,
                modelMatrix = d.tx,
                camX = camPos[0],
                camY = camPos[1],
                camZ = camPos[2],
                scratch = blendOrderScratch,
                outRanks = ranks,
            )
            d.appliedBlendOrders = ranks
            d.blendOrderState?.invalidate()
            ranks
        } else {
            null
        }
        for ((primIdx, faceIdx) in faceIndices.withIndex()) {
            val f = d.faces[faceIdx]
            val mi = d.faceMaterials[faceIdx] ?: hiddenFaceMaterial()
            bindFaceGeometry(b, primIdx, f, wireframe)
            b.material(primIdx, mi)
            if (initialBlendOrders != null) {
                b.blendOrder(primIdx, initialBlendOrders[primIdx])
            }
            if (morphFaceOffsets != null) {
                b.morphing(0, primIdx, resolveAvatarMorphVertexOffset(f.faceIndex, f.sharedBufferHandle != null, morphFaceOffsets))
            }
        }
        b.boundingBox(d.localBoundingBox)
            .priority(priority)
            .culling(true)
            .castShadows(castShadows)
            .receiveShadows(!hud && shadowsSupported)
        if (!hud && isMirror && waterLayerMaskValues == null) {
            b.layerMask(WaterRenderLayers.MIRROR_LAYER_SELECT, WaterRenderLayers.MIRROR_LAYER_VALUES)
        } else if (!hud && !isMirror && d.mouselookSelfHidden) {
            b.layerMask(
                WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT,
                WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER_VALUES,
            )
        } else if (waterLayerMaskValues != null) {
            b.layerMask(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT, waterLayerMaskValues)
        }
        b.build(engine, entity)
        if (mtb != null) {
            avatarRenderer.applyMorphWeightsToEntity(entity, d.appliedVertexMorphs, rm)
        }
        if (addToScene) {
            if (d.owner === scene) sceneAddBatch.removeIfPresent(entity)
            d.owner.addEntity(entity)
        }
    }
}

/**
 * Synchronize Filament renderables, priorities, and water-reflection caster layer masks from
 * the entity's current per-face shader paths, partitioning mixed-face world objects into an
 * opaque/masked primary entity (`PRIORITY_OPAQUE_WORLD`) and a companion blended entity
 * (`PRIORITY_TRANSPARENT_AND_PARTICLES`). No-op for HUD entities.
 */
internal fun WorldRendererSceneSyncDelegate.syncDrawnMouselookLayersImpl(
    d: Drawn,
    o: SimObject,
    mouselookSelfHidden: Boolean,
    classicHeadMouselookHidden: Boolean,
) {
    with(host) {
        val isMirror = o.reflectionProbe?.isMirror == true
        val prevSelfHidden = d.mouselookSelfHidden
        val effectiveSelfHidden = !isMirror && mouselookSelfHidden
        val prevEffectiveHeadHidden = prevSelfHidden || d.classicHeadMouselookHidden
        val effectiveHeadHidden = d.headEntity != 0 && (effectiveSelfHidden || classicHeadMouselookHidden)
        if (prevSelfHidden != effectiveSelfHidden) {
            d.mouselookSelfHidden = effectiveSelfHidden
            if (!isMirror) {
                if (effectiveSelfHidden) {
                    WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(d.entity, d.blendEntity) { ent ->
                        val inst = rm.getInstance(ent)
                        if (inst != 0) {
                            rm.setLayerMask(
                                inst,
                                WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT,
                                WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER_VALUES,
                            )
                        }
                    }
                } else {
                    val plan = WorldRenderOptimization.resolveSplitRenderablePlan(
                        shaderPaths = d.appliedShaderPath,
                        isMirror = false,
                        hud = false,
                    )
                    val primaryInst = rm.getInstance(d.entity)
                    if (primaryInst != 0) {
                        val layerValues = plan.primaryWaterLayerMaskValues ?: WaterRenderLayers.CASTER_LAYER_VALUES
                        rm.setLayerMask(primaryInst, WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT, layerValues)
                    }
                    if (d.blendEntity != 0) {
                        val blendInst = rm.getInstance(d.blendEntity)
                        if (blendInst != 0) {
                            val blendLayerValues = plan.blendWaterLayerMaskValues ?: WaterRenderLayers.NON_CASTER_LAYER_VALUES
                            rm.setLayerMask(blendInst, WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT, blendLayerValues)
                        }
                    }
                }
            }
        }
        if (d.headEntity != 0) {
            d.classicHeadMouselookHidden = classicHeadMouselookHidden
            val headInst = rm.getInstance(d.headEntity)
            if (headInst != 0 && effectiveHeadHidden != prevEffectiveHeadHidden) {
                rm.setLayerMask(
                    headInst,
                    WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT,
                    if (effectiveHeadHidden) {
                        WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER_VALUES
                    } else {
                        WaterRenderLayers.CASTER_LAYER_VALUES
                    },
                )
            }
        }
    }
}

internal fun WorldRendererSceneSyncDelegate.syncDrawnSplitRenderablesImpl(d: Drawn, o: SimObject, hud: Boolean) {
    with(host) {
        if (hud || d.headEntity != 0) return
        val isMirror = o.reflectionProbe?.isMirror == true
        val transparentShadowsEnabled = WorldRenderOptimization.isTransparentShadowCastingEnabled(
            deviceTier = deviceTier,
            budgetTier = currentBudget.tier,
            batterySaverEnabled = effectiveBatterySaver,
        )
        val allFacesPbrBlend = d.appliedPbrAlpha.isNotEmpty() && d.appliedPbrAlpha.all { it == AlphaMode.BLEND.name }
        val primaryCastShadows = WorldRenderOptimization.SplitRenderableLifecycle.resolveEntityCastShadows(
            isCompanionBlendEntity = false,
            objectCastShadows = d.appliedCastShadows,
            allFacesPbrBlend = allFacesPbrBlend,
            transparentShadowsEnabled = transparentShadowsEnabled,
        )
        if (d.appliedCastShadows != primaryCastShadows || d.appliedTransparentShadows != transparentShadowsEnabled) {
            d.appliedCastShadows = primaryCastShadows
            d.appliedTransparentShadows = transparentShadowsEnabled
            setDrawnCastShadows(d, primaryCastShadows, transparentShadowsEnabled)
        }
        val plan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = d.appliedShaderPath,
            isMirror = isMirror,
            hud = false,
        )
        val result = WorldRenderOptimization.SplitRenderableLifecycle.syncDrawnSplit(
            primaryEntity = d.entity,
            currentBlendEntity = d.blendEntity,
            currentPrimaryFaceIndices = d.primaryFaceIndices,
            currentBlendFaceIndices = d.blendFaceIndices,
            plan = plan,
            hiddenInScene = d.isHiddenInScene,
            createCompanionEntity = {
                EntityManager.get().create().also { ent ->
                    tm.create(ent)
                }
            },
            destroyCompanionEntity = { ent ->
                if (d.owner === scene) sceneAddBatch.removeIfPresent(ent)
                d.owner.remove(ent)
                if (rm.hasComponent(ent)) rm.destroy(ent)
                engine.destroyEntity(ent)
                EntityManager.get().destroy(ent)
            },
            rebuildRenderable = { entity, faceIndices, priority, waterLayerMaskValues, addToScene ->
                val isCompanionBlend = entity != d.entity
                buildDrawnRenderableComponent(
                    entity = entity,
                    d = d,
                    faceIndices = faceIndices,
                    priority = priority,
                    waterLayerMaskValues = waterLayerMaskValues,
                    isMirror = isMirror,
                    hud = false,
                    castShadows = WorldRenderOptimization.SplitRenderableLifecycle.resolveEntityCastShadows(
                        isCompanionBlendEntity = isCompanionBlend,
                        objectCastShadows = primaryCastShadows,
                        allFacesPbrBlend = if (isCompanionBlend) false else allFacesPbrBlend,
                        transparentShadowsEnabled = transparentShadowsEnabled,
                    ),
                    addToScene = addToScene,
                )
            },
            updatePriorityAndLayer = { entity, priority, waterLayerMaskValues ->
                val inst = rm.getInstance(entity)
                if (inst != 0) {
                    rm.setPriority(inst, priority)
                    if (!isMirror && d.mouselookSelfHidden) {
                        rm.setLayerMask(
                            inst,
                            WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT,
                            WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER_VALUES,
                        )
                    } else if (waterLayerMaskValues != null) {
                        rm.setLayerMask(inst, WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_EXCLUSIVE_SELECT, waterLayerMaskValues)
                    }
                }
            },
            applyCompanionTransform = { ent ->
                tm.setTransform(tm.getInstance(ent), d.tx)
            },
            syncSkinningBones = { ent ->
                if (d.isGpuSkinned && d.boneCount > 0 && (d.skinningBuffer == null || ent == d.entity)) {
                    val fallbackScaleZ = if (o.isAvatar) {
                        o.scale.z
                    } else {
                        d.ownerAvatarLocalId?.let { session.scene.get(it)?.scale?.z } ?: AvatarRig.REST_HEIGHT
                    }
                    avatarRenderer.uploadBonesToEntity(
                        entity = ent,
                        drawn = d,
                        isSystemAvatar = o.isAvatar,
                        objectLocalId = o.localId,
                        fallbackScaleZ = fallbackScaleZ,
                        rm = rm,
                    )
                }
            },
        )
        val prevBlendOrderEntity = d.blendOrderEntity
        d.blendEntity = result.blendEntity
        d.primaryFaceIndices = result.primaryFaceIndices
        d.blendFaceIndices = result.blendFaceIndices
        val nextBlendOrderEntity = WorldRenderOptimization.DynamicBlendOrder.resolveTargetEntity(
            primaryEntity = d.entity,
            blendEntity = d.blendEntity,
            primaryFaceIndices = d.primaryFaceIndices,
            blendFaceIndices = d.blendFaceIndices,
            plan = plan,
            hud = false,
        )
        if (nextBlendOrderEntity != 0) {
            val nextBlendOrderFaces = WorldRenderOptimization.DynamicBlendOrder.resolveTargetFaceIndices(
                primaryFaceIndices = d.primaryFaceIndices,
                blendFaceIndices = d.blendFaceIndices,
                plan = plan,
                hud = false,
            )
            d.blendOrderEntity = nextBlendOrderEntity
            d.blendOrderFaceIndices = nextBlendOrderFaces
            val state = d.blendOrderState ?: DynamicBlendOrder.ObjectSortState().also {
                d.blendOrderState = it
            }
            if (!result.rebuilt && prevBlendOrderEntity != nextBlendOrderEntity) {
                // Non-rebuilt transition (e.g., all-opaque -> all-blend with identical face partition):
                // compute and apply valid blendOrder ranks immediately so this frame draws back-to-front.
                val ranks = d.appliedBlendOrders?.takeIf { it.size == nextBlendOrderFaces.size }
                    ?: IntArray(nextBlendOrderFaces.size).also { d.appliedBlendOrders = it }
                WorldRenderOptimization.DynamicBlendOrder.computeInitialBlendOrders(
                    faceIndices = nextBlendOrderFaces,
                    faceLocalSortCenters = d.faceLocalSortCenters,
                    modelMatrix = d.tx,
                    camX = camPos[0],
                    camY = camPos[1],
                    camZ = camPos[2],
                    scratch = blendOrderScratch,
                    outRanks = ranks,
                )
                val inst = rm.getInstance(nextBlendOrderEntity)
                if (inst != 0) {
                    for (primIdx in ranks.indices) {
                        rm.setBlendOrderAt(inst, primIdx, ranks[primIdx])
                    }
                }
                state.invalidate()
            } else if (d.appliedBlendOrders == null || d.appliedBlendOrders?.size != nextBlendOrderFaces.size) {
                val ranks = IntArray(nextBlendOrderFaces.size)
                WorldRenderOptimization.DynamicBlendOrder.computeInitialBlendOrders(
                    faceIndices = nextBlendOrderFaces,
                    faceLocalSortCenters = d.faceLocalSortCenters,
                    modelMatrix = d.tx,
                    camX = camPos[0],
                    camY = camPos[1],
                    camZ = camPos[2],
                    scratch = blendOrderScratch,
                    outRanks = ranks,
                )
                d.appliedBlendOrders = ranks
                val inst = rm.getInstance(nextBlendOrderEntity)
                if (inst != 0) {
                    for (primIdx in ranks.indices) {
                        rm.setBlendOrderAt(inst, primIdx, ranks[primIdx])
                    }
                }
                state.invalidate()
            }
        } else {
            d.blendOrderEntity = 0
            d.blendOrderFaceIndices = WorldRenderOptimization.DynamicBlendOrder.resolveTargetFaceIndices(
                primaryFaceIndices = d.primaryFaceIndices,
                blendFaceIndices = d.blendFaceIndices,
                plan = plan,
                hud = true,
            )
            d.appliedBlendOrders = null
            d.blendOrderState = null
        }
        syncMultiFaceBlendTracking(d)
    }
}

internal fun WorldRendererSceneSyncDelegate.hiddenFaceMaterialImpl(pbr: ResolvedPbr? = null): MaterialInstance = with(host) {
    if (litMaterialSupported) {
        materials.faceLitMasked(INVISIBLE_APPEARANCE, null, pbr, cutoff = 1.0f)
    } else {
        materials.face(
            app = INVISIBLE_APPEARANCE,
            texture = null,
            blend = false,
            light = lighting,
            outputLinear = postProcessingSupported,
            masked = true,
            cutoff = 1.0f,
        )
    }
}

internal inline fun resolveExtendedPbrPlanForPolicy(
    pbr: ResolvedPbr?,
    mediaId: UUID?,
    allowSecondaryMaps: Boolean,
    allowExtendedPbr: Boolean,
    resolveSecondaryId: (UUID?) -> UUID?,
): ExtendedPbrPlan = resolveExtendedPbrPlan(
    pbr = pbr,
    allowExtendedPbr = allowSecondaryMaps && allowExtendedPbr,
) { resolvedPbr, slot ->
    resolveSecondaryId(effectiveSlotTexture(resolvedPbr, slot, mediaId))
}

internal inline fun WorldRendererSceneSyncDelegate.resolveExtendedPbrPlan(
    pbr: ResolvedPbr?,
    mediaId: UUID?,
    allowSecondaryMaps: Boolean,
    allowExtendedPbr: Boolean = RenderTierPolicy.forTier(host.deviceTier).allowExtendedPbr,
    resolveSecondaryId: (UUID?) -> UUID?,
): ExtendedPbrPlan = resolveExtendedPbrPlanForPolicy(
    pbr = pbr,
    mediaId = mediaId,
    allowSecondaryMaps = allowSecondaryMaps,
    allowExtendedPbr = allowExtendedPbr,
    resolveSecondaryId = resolveSecondaryId,
)

internal fun ExtendedPbrPlan.buildDiffuseTransmissionPackKey(targetDim: Int): DiffuseTransmissionPackKey? {
    if (sheenId != null && sheenChannelMask > 0.5f) return null
    val factorId = diffuseTransmissionId ?: return null
    val colorId = diffuseTransmissionColorId ?: return null
    val factorXform = diffuseTransmissionKhr ?: TextureTransform()
    val colorXform = diffuseTransmissionColorKhr ?: TextureTransform()
    if (factorId == colorId && factorXform == colorXform) return null
    if (!canPackDiffuseTransmissionTransforms(colorTransform = colorXform, factorTransform = factorXform)) {
        return null
    }
    return DiffuseTransmissionPackKey(
        diffuseTransmissionColorTextureId = colorId,
        diffuseTransmissionColorTransform = colorXform,
        diffuseTransmissionTextureId = factorId,
        diffuseTransmissionTransform = factorXform,
        targetMaxDimension = targetDim,
    )
}

internal fun ExtendedPbrPlan.buildClearcoatIridescencePackKey(targetDim: Int): ClearcoatIridescencePackKey? {
    val hasCc = clearcoatId != null && clearcoatChannelMask > 0.5f
    val hasIrid = iridescenceId != null
    val hasThick = iridescenceThicknessId != null
    if (!hasIrid && !hasThick) return null
    val ccXform = clearcoatKhr ?: TextureTransform()
    val iridXform = iridescenceKhr ?: TextureTransform()
    val thickXform = iridescenceThicknessKhr ?: TextureTransform()
    val needsPack = if (hasCc) {
        true
    } else {
        hasIrid && hasThick && (iridescenceId != iridescenceThicknessId || iridXform != thickXform)
    }
    if (!needsPack) return null
    if (!canPackClearcoatIridescenceTransforms(
            clearcoatId = if (hasCc) clearcoatId else null,
            clearcoatTransform = ccXform,
            iridescenceId = iridescenceId,
            iridescenceTransform = iridXform,
            iridescenceThicknessId = iridescenceThicknessId,
            iridescenceThicknessTransform = thickXform,
        )
    ) {
        return null
    }
    return ClearcoatIridescencePackKey(
        clearcoatTextureId = if (hasCc) clearcoatId else null,
        clearcoatTransform = ccXform,
        iridescenceTextureId = iridescenceId,
        iridescenceTransform = iridXform,
        iridescenceThicknessTextureId = iridescenceThicknessId,
        iridescenceThicknessTransform = thickXform,
        targetMaxDimension = targetDim,
    )
}

internal fun WorldRendererSceneSyncDelegate.fetchExtendedPbrTexturesImpl(
    plan: ExtendedPbrPlan,
    prioritize: Boolean,
    prioTier: Int,
    distMeters: Float,
    targetDim: Int,
): ResolvedExtendedPbrTextures = with(host) {
    if (!plan.hasAnyId) return ResolvedExtendedPbrTextures()
    val clearcoatPrimaryTex = fetchLinearSecondaryTexture(
        id = plan.clearcoatId,
        prioritize = prioritize,
        prioTier = prioTier,
        distMeters = distMeters,
        targetDim = targetDim,
    )
    val clearcoatRoughnessTex = if (plan.clearcoatNeedsPacked && plan.clearcoatRoughnessId != null) {
        if (plan.clearcoatRoughnessId == plan.clearcoatId) {
            clearcoatPrimaryTex
        } else {
            fetchLinearSecondaryTexture(
                id = plan.clearcoatRoughnessId,
                prioritize = prioritize,
                prioTier = prioTier,
                distMeters = distMeters,
                targetDim = targetDim,
            )
        }
    } else {
        null
    }
    val packedClearcoatEntry = if (plan.clearcoatNeedsPacked && plan.clearcoatId != null && plan.clearcoatRoughnessId != null) {
        val splitKey = SplitClearcoatKey(
            clearcoatTextureId = plan.clearcoatId,
            clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
            clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
            clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
            targetMaxDimension = targetDim,
        )
        val packedCpu = splitClearcoatPackCache.getOrEnqueue(
            key = splitKey,
            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
            onReady = { forceSync = true },
        )
        if (packedCpu != null) splitClearcoatGpuCache.getOrUpload(splitKey, packedCpu) else null
    } else {
        null
    }
    val clearcoatTex: GpuTexture?
    val clearcoatTextureOverride: Texture?
    val clearcoatKhr: TextureTransform?
    val clearcoatChannelMask: Float
    val clearcoatUsingPackedRg: Boolean
    if (plan.clearcoatNeedsPacked) {
        val sel = resolveProgressiveClearcoat(
            clearcoatTextureId = plan.clearcoatId,
            clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
            clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
            clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
            clearcoatTexture = clearcoatPrimaryTex?.texture,
            clearcoatRoughnessTexture = clearcoatRoughnessTex?.texture,
            packedTexture = packedClearcoatEntry?.texture,
            packedTransform = packedClearcoatEntry?.outputTransform,
        )
        clearcoatUsingPackedRg = sel.usingPackedRg
        clearcoatTextureOverride = if (sel.usingPackedRg) sel.texture else null
        clearcoatTex = when {
            sel.usingPackedRg -> null
            sel.channelMask == ClearcoatChannelMask.CLEARCOAT -> clearcoatPrimaryTex
            sel.channelMask == ClearcoatChannelMask.CLEARCOAT_ROUGHNESS -> clearcoatRoughnessTex
            else -> null
        }
        clearcoatKhr = if (sel.texture != null) sel.transform else plan.clearcoatKhr
        clearcoatChannelMask = sel.channelMask
    } else {
        clearcoatTex = clearcoatPrimaryTex
        clearcoatTextureOverride = null
        clearcoatKhr = plan.clearcoatKhr
        clearcoatChannelMask = plan.clearcoatChannelMask
        clearcoatUsingPackedRg = false
    }
    val clearcoatNormalTex = fetchLinearSecondaryTexture(
        id = plan.clearcoatNormalId,
        prioritize = prioritize,
        prioTier = prioTier,
        distMeters = distMeters,
        targetDim = targetDim,
        usage = TextureUsage.TANGENT_NORMAL,
    )
    val sheenPrimaryTex = if (plan.sheenUsesSrgb) {
        fetchSpecularSecondaryTexture(
            id = plan.sheenId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    } else {
        fetchLinearSecondaryTexture(
            id = plan.sheenId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    }
    val sheenRoughnessTex = if (plan.sheenNeedsPacked && plan.sheenRoughnessId != null) {
        fetchLinearSecondaryTexture(
            id = plan.sheenRoughnessId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    } else {
        null
    }
    val packedSheenEntry = if (plan.sheenNeedsPacked && plan.sheenId != null && plan.sheenRoughnessId != null) {
        val splitKey = SplitSheenKey(
            sheenColorTextureId = plan.sheenId,
            sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
            sheenRoughnessTextureId = plan.sheenRoughnessId,
            sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
            targetMaxDimension = targetDim,
        )
        val packedCpu = splitSheenPackCache.getOrEnqueue(
            key = splitKey,
            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
            onReady = { forceSync = true },
        )
        if (packedCpu != null) splitSheenGpuCache.getOrUpload(splitKey, packedCpu) else null
    } else {
        null
    }
    val sheenTex: GpuTexture?
    val sheenTextureOverride: Texture?
    val sheenRequiresShaderSrgbDecodeOverride: Boolean?
    val sheenKhr: TextureTransform?
    val sheenChannelMask: Float
    val sheenUsesSrgb: Boolean
    val sheenUsingPackedRgba: Boolean
    if (plan.sheenNeedsPacked) {
        val sel = resolveProgressiveSheen(
            sheenColorTextureId = plan.sheenId,
            sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
            sheenRoughnessTextureId = plan.sheenRoughnessId,
            sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
            sheenColorTexture = sheenPrimaryTex?.texture,
            sheenRoughnessTexture = sheenRoughnessTex?.texture,
            packedTexture = packedSheenEntry?.texture,
            packedTransform = packedSheenEntry?.outputTransform,
        )
        sheenUsingPackedRgba = sel.usingPackedRgba
        sheenTextureOverride = if (sel.usingPackedRgba) sel.texture else null
        sheenRequiresShaderSrgbDecodeOverride = if (sel.usingPackedRgba) packedSheenEntry?.requiresShaderSrgbDecode else null
        sheenTex = when {
            sel.usingPackedRgba -> null
            sel.channelMask == SheenChannelMask.SHEEN_COLOR -> sheenPrimaryTex
            sel.channelMask == SheenChannelMask.SHEEN_ROUGHNESS -> sheenRoughnessTex
            else -> null
        }
        sheenKhr = if (sel.texture != null) sel.transform else plan.sheenKhr
        sheenChannelMask = sel.channelMask
        sheenUsesSrgb = sel.usesSrgb
    } else {
        sheenTex = sheenPrimaryTex
        sheenTextureOverride = null
        sheenRequiresShaderSrgbDecodeOverride = null
        sheenKhr = plan.sheenKhr
        sheenChannelMask = plan.sheenChannelMask
        sheenUsesSrgb = plan.sheenUsesSrgb
        sheenUsingPackedRgba = false
    }
    val anisotropyTex = fetchLinearSecondaryTexture(
        id = plan.anisotropyId,
        prioritize = prioritize,
        prioTier = prioTier,
        distMeters = distMeters,
        targetDim = targetDim,
    )
    val hasIridescence = plan.iridescenceId != null || plan.iridescenceThicknessId != null
    val sheenOwnsSlot = plan.sheenId != null && plan.sheenChannelMask > 0.5f
    val hasDiffuseTransmission = !sheenOwnsSlot && (plan.diffuseTransmissionId != null || plan.diffuseTransmissionColorId != null)
    val iridTex = if (hasIridescence) {
        when {
            plan.iridescenceId == null -> null

            plan.iridescenceId == plan.clearcoatId -> clearcoatTex

            else -> fetchLinearSecondaryTexture(
                id = plan.iridescenceId,
                prioritize = prioritize,
                prioTier = prioTier,
                distMeters = distMeters,
                targetDim = targetDim,
            )
        }
    } else {
        null
    }
    val iridThickTex = if (hasIridescence) {
        when {
            plan.iridescenceThicknessId == null -> null

            plan.iridescenceThicknessId == plan.iridescenceId -> iridTex

            plan.iridescenceThicknessId == plan.clearcoatId -> clearcoatTex

            else -> fetchLinearSecondaryTexture(
                id = plan.iridescenceThicknessId,
                prioritize = prioritize,
                prioTier = prioTier,
                distMeters = distMeters,
                targetDim = targetDim,
            )
        }
    } else {
        null
    }
    val packKey = if (hasIridescence) plan.buildClearcoatIridescencePackKey(targetDim) else null
    val packedGpu = if (packKey != null) {
        val packedCpu = clearcoatIridescencePackCache.getOrEnqueue(
            key = packKey,
            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
            onReady = { forceSync = true },
        )
        if (packedCpu != null) clearcoatIridescenceGpuCache.getOrUpload(packKey, packedCpu) else null
    } else {
        null
    }
    val dtTex = if (hasDiffuseTransmission && plan.diffuseTransmissionId != null) {
        fetchLinearSecondaryTexture(
            id = plan.diffuseTransmissionId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    } else {
        null
    }
    val dtColorTex = if (hasDiffuseTransmission && plan.diffuseTransmissionColorId != null) {
        fetchSpecularSecondaryTexture(
            id = plan.diffuseTransmissionColorId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    } else {
        null
    }
    val dtPackKey = if (hasDiffuseTransmission) plan.buildDiffuseTransmissionPackKey(targetDim) else null
    val dtPackedGpu = if (dtPackKey != null) {
        val packedCpu = diffuseTransmissionPackCache.getOrEnqueue(
            key = dtPackKey,
            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
            onReady = { forceSync = true },
        )
        if (packedCpu != null) diffuseTransmissionGpuCache.getOrUpload(dtPackKey, packedCpu) else null
    } else {
        null
    }
    finalizeExtendedPbrTextures(
        plan = plan,
        clearcoatTex = clearcoatTex,
        clearcoatTextureOverride = clearcoatTextureOverride,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatUsingPackedRg = clearcoatUsingPackedRg,
        clearcoatRoughnessTex = clearcoatRoughnessTex,
        clearcoatNormalTex = clearcoatNormalTex,
        sheenTex = sheenTex,
        sheenTextureOverride = sheenTextureOverride,
        sheenRequiresShaderSrgbDecodeOverride = sheenRequiresShaderSrgbDecodeOverride,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenUsesSrgb = sheenUsesSrgb,
        sheenUsingPackedRgba = sheenUsingPackedRgba,
        sheenRoughnessTex = sheenRoughnessTex,
        anisotropyTex = anisotropyTex,
        hasIridescence = hasIridescence,
        iridTex = iridTex,
        iridThickTex = iridThickTex,
        ccIridPackedGpuTex = packedGpu?.let {
            GpuTexture(
                texture = it.texture,
                hasAlpha = packKey?.usesRgba8 == true,
                width = it.width,
                height = it.height,
            )
        },
        ccIridPackedTransform = packedGpu?.outputTransform,
        hasDiffuseTransmission = hasDiffuseTransmission,
        dtTex = dtTex,
        dtColorTex = dtColorTex,
        dtPackedGpuTex = dtPackedGpu?.let {
            GpuTexture(
                texture = it.texture,
                hasAlpha = true,
                width = it.width,
                height = it.height,
                requiresShaderSrgbDecode = it.requiresShaderSrgbDecode,
            )
        },
        dtPackedTransform = dtPackedGpu?.outputTransform,
    )
}

internal fun WorldRendererSceneSyncDelegate.peekResidentExtendedPbrTexturesImpl(
    plan: ExtendedPbrPlan,
    targetDim: Int,
): ResolvedExtendedPbrTextures = with(host) {
    if (!plan.hasAnyId) return ResolvedExtendedPbrTextures()
    val clearcoatPrimaryTex = plan.clearcoatId?.let {
        gpuTextures.peekResident(it, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
    }
    val clearcoatRoughnessTex = if (plan.clearcoatNeedsPacked && plan.clearcoatRoughnessId != null) {
        if (plan.clearcoatRoughnessId == plan.clearcoatId) {
            clearcoatPrimaryTex
        } else {
            gpuTextures.peekResident(plan.clearcoatRoughnessId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val packedClearcoatEntry = if (plan.clearcoatNeedsPacked &&
        plan.clearcoatId != null &&
        plan.clearcoatRoughnessId != null &&
        splitClearcoatGpuCacheLazy.isInitialized()
    ) {
        splitClearcoatGpuCache.peek(
            SplitClearcoatKey(
                clearcoatTextureId = plan.clearcoatId,
                clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
                clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
                clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
                targetMaxDimension = targetDim,
            ),
        )
    } else {
        null
    }
    val clearcoatTex: GpuTexture?
    val clearcoatTextureOverride: Texture?
    val clearcoatKhr: TextureTransform?
    val clearcoatChannelMask: Float
    val clearcoatUsingPackedRg: Boolean
    if (plan.clearcoatNeedsPacked) {
        val sel = resolveProgressiveClearcoat(
            clearcoatTextureId = plan.clearcoatId,
            clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
            clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
            clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
            clearcoatTexture = clearcoatPrimaryTex?.texture,
            clearcoatRoughnessTexture = clearcoatRoughnessTex?.texture,
            packedTexture = packedClearcoatEntry?.texture,
            packedTransform = packedClearcoatEntry?.outputTransform,
        )
        clearcoatUsingPackedRg = sel.usingPackedRg
        clearcoatTextureOverride = if (sel.usingPackedRg) sel.texture else null
        clearcoatTex = when {
            sel.usingPackedRg -> null
            sel.channelMask == ClearcoatChannelMask.CLEARCOAT -> clearcoatPrimaryTex
            sel.channelMask == ClearcoatChannelMask.CLEARCOAT_ROUGHNESS -> clearcoatRoughnessTex
            else -> null
        }
        clearcoatKhr = if (sel.texture != null) sel.transform else plan.clearcoatKhr
        clearcoatChannelMask = sel.channelMask
    } else {
        clearcoatTex = clearcoatPrimaryTex
        clearcoatTextureOverride = null
        clearcoatKhr = plan.clearcoatKhr
        clearcoatChannelMask = plan.clearcoatChannelMask
        clearcoatUsingPackedRg = false
    }
    val clearcoatNormalTex = plan.clearcoatNormalId?.let {
        gpuTextures.peekResident(it, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL, allowCompactRgb565 = false)
    }
    val sheenPrimaryTex = plan.sheenId?.let {
        val cs = if (plan.sheenUsesSrgb) TextureColorSpace.SRGB else TextureColorSpace.LINEAR
        gpuTextures.peekResident(it, cs, allowCompactRgb565 = false)
    }
    val sheenRoughnessTex = if (plan.sheenNeedsPacked && plan.sheenRoughnessId != null) {
        gpuTextures.peekResident(plan.sheenRoughnessId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
    } else {
        null
    }
    val packedSheenEntry = if (plan.sheenNeedsPacked &&
        plan.sheenId != null &&
        plan.sheenRoughnessId != null &&
        splitSheenGpuCacheLazy.isInitialized()
    ) {
        splitSheenGpuCache.peek(
            SplitSheenKey(
                sheenColorTextureId = plan.sheenId,
                sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
                sheenRoughnessTextureId = plan.sheenRoughnessId,
                sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
                targetMaxDimension = targetDim,
            ),
        )
    } else {
        null
    }
    val sheenTex: GpuTexture?
    val sheenTextureOverride: Texture?
    val sheenRequiresShaderSrgbDecodeOverride: Boolean?
    val sheenKhr: TextureTransform?
    val sheenChannelMask: Float
    val sheenUsesSrgb: Boolean
    val sheenUsingPackedRgba: Boolean
    if (plan.sheenNeedsPacked) {
        val sel = resolveProgressiveSheen(
            sheenColorTextureId = plan.sheenId,
            sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
            sheenRoughnessTextureId = plan.sheenRoughnessId,
            sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
            sheenColorTexture = sheenPrimaryTex?.texture,
            sheenRoughnessTexture = sheenRoughnessTex?.texture,
            packedTexture = packedSheenEntry?.texture,
            packedTransform = packedSheenEntry?.outputTransform,
        )
        sheenUsingPackedRgba = sel.usingPackedRgba
        sheenTextureOverride = if (sel.usingPackedRgba) sel.texture else null
        sheenRequiresShaderSrgbDecodeOverride = if (sel.usingPackedRgba) packedSheenEntry?.requiresShaderSrgbDecode else null
        sheenTex = when {
            sel.usingPackedRgba -> null
            sel.channelMask == SheenChannelMask.SHEEN_COLOR -> sheenPrimaryTex
            sel.channelMask == SheenChannelMask.SHEEN_ROUGHNESS -> sheenRoughnessTex
            else -> null
        }
        sheenKhr = if (sel.texture != null) sel.transform else plan.sheenKhr
        sheenChannelMask = sel.channelMask
        sheenUsesSrgb = sel.usesSrgb
    } else {
        sheenTex = sheenPrimaryTex
        sheenTextureOverride = null
        sheenRequiresShaderSrgbDecodeOverride = null
        sheenKhr = plan.sheenKhr
        sheenChannelMask = plan.sheenChannelMask
        sheenUsesSrgb = plan.sheenUsesSrgb
        sheenUsingPackedRgba = false
    }
    val anisotropyTex = plan.anisotropyId?.let {
        gpuTextures.peekResident(it, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
    }
    val hasIridescence = plan.iridescenceId != null || plan.iridescenceThicknessId != null
    val sheenOwnsSlot = plan.sheenId != null && plan.sheenChannelMask > 0.5f
    val hasDiffuseTransmission = !sheenOwnsSlot && (plan.diffuseTransmissionId != null || plan.diffuseTransmissionColorId != null)
    val iridTex = if (hasIridescence) {
        when {
            plan.iridescenceId == null -> null
            plan.iridescenceId == plan.clearcoatId -> clearcoatTex
            else -> gpuTextures.peekResident(plan.iridescenceId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val iridThickTex = if (hasIridescence) {
        when {
            plan.iridescenceThicknessId == null -> null
            plan.iridescenceThicknessId == plan.iridescenceId -> iridTex
            plan.iridescenceThicknessId == plan.clearcoatId -> clearcoatTex
            else -> gpuTextures.peekResident(plan.iridescenceThicknessId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val packKey = if (hasIridescence) plan.buildClearcoatIridescencePackKey(targetDim) else null
    val packedGpu = if (packKey != null && clearcoatIridescenceGpuCacheLazy.isInitialized()) {
        clearcoatIridescenceGpuCache.peek(packKey)
    } else {
        null
    }
    val dtTex = if (hasDiffuseTransmission) {
        plan.diffuseTransmissionId?.let {
            gpuTextures.peekResident(it, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val dtColorTex = if (hasDiffuseTransmission) {
        plan.diffuseTransmissionColorId?.let {
            gpuTextures.peekResident(it, TextureColorSpace.SRGB, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val dtPackKey = if (hasDiffuseTransmission) plan.buildDiffuseTransmissionPackKey(targetDim) else null
    val dtPackedGpu = if (dtPackKey != null && diffuseTransmissionGpuCacheLazy.isInitialized()) {
        diffuseTransmissionGpuCache.peek(dtPackKey)
    } else {
        null
    }
    finalizeExtendedPbrTextures(
        plan = plan,
        clearcoatTex = clearcoatTex,
        clearcoatTextureOverride = clearcoatTextureOverride,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatUsingPackedRg = clearcoatUsingPackedRg,
        clearcoatRoughnessTex = clearcoatRoughnessTex,
        clearcoatNormalTex = clearcoatNormalTex,
        sheenTex = sheenTex,
        sheenTextureOverride = sheenTextureOverride,
        sheenRequiresShaderSrgbDecodeOverride = sheenRequiresShaderSrgbDecodeOverride,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenUsesSrgb = sheenUsesSrgb,
        sheenUsingPackedRgba = sheenUsingPackedRgba,
        sheenRoughnessTex = sheenRoughnessTex,
        anisotropyTex = anisotropyTex,
        hasIridescence = hasIridescence,
        iridTex = iridTex,
        iridThickTex = iridThickTex,
        ccIridPackedGpuTex = packedGpu?.let {
            GpuTexture(
                texture = it.texture,
                hasAlpha = packKey?.usesRgba8 == true,
                width = it.width,
                height = it.height,
            )
        },
        ccIridPackedTransform = packedGpu?.outputTransform,
        hasDiffuseTransmission = hasDiffuseTransmission,
        dtTex = dtTex,
        dtColorTex = dtColorTex,
        dtPackedGpuTex = dtPackedGpu?.let {
            GpuTexture(
                texture = it.texture,
                hasAlpha = true,
                width = it.width,
                height = it.height,
                requiresShaderSrgbDecode = it.requiresShaderSrgbDecode,
            )
        },
        dtPackedTransform = dtPackedGpu?.outputTransform,
    )
}

private fun finalizeExtendedPbrTextures(
    plan: ExtendedPbrPlan,
    clearcoatTex: GpuTexture?,
    clearcoatTextureOverride: Texture?,
    clearcoatKhr: TextureTransform?,
    clearcoatChannelMask: Float,
    clearcoatUsingPackedRg: Boolean,
    clearcoatRoughnessTex: GpuTexture?,
    clearcoatNormalTex: GpuTexture?,
    sheenTex: GpuTexture?,
    sheenTextureOverride: Texture?,
    sheenRequiresShaderSrgbDecodeOverride: Boolean?,
    sheenKhr: TextureTransform?,
    sheenChannelMask: Float,
    sheenUsesSrgb: Boolean,
    sheenUsingPackedRgba: Boolean,
    sheenRoughnessTex: GpuTexture?,
    anisotropyTex: GpuTexture?,
    hasIridescence: Boolean,
    iridTex: GpuTexture?,
    iridThickTex: GpuTexture?,
    ccIridPackedGpuTex: GpuTexture?,
    ccIridPackedTransform: TextureTransform?,
    hasDiffuseTransmission: Boolean,
    dtTex: GpuTexture?,
    dtColorTex: GpuTexture?,
    dtPackedGpuTex: GpuTexture?,
    dtPackedTransform: TextureTransform?,
): ResolvedExtendedPbrTextures {
    val ccIridSel = if (hasIridescence) {
        resolveProgressiveClearcoatIridescence(
            clearcoatId = plan.clearcoatId,
            clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
            clearcoatChannelMask = plan.clearcoatChannelMask,
            clearcoatTexture = clearcoatTex,
            iridescenceId = plan.iridescenceId,
            iridescenceTransform = plan.iridescenceKhr ?: TextureTransform(),
            iridescenceTexture = iridTex,
            iridescenceThicknessId = plan.iridescenceThicknessId,
            iridescenceThicknessTransform = plan.iridescenceThicknessKhr ?: TextureTransform(),
            iridescenceThicknessTexture = iridThickTex,
            packedTexture = ccIridPackedGpuTex,
            packedTransform = ccIridPackedTransform,
        )
    } else {
        null
    }
    val sheenDtSel = if (hasDiffuseTransmission) {
        resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = null,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            sheenUsesSrgb = false,
            sheenTexture = null,
            diffuseTransmissionId = plan.diffuseTransmissionId,
            diffuseTransmissionTransform = plan.diffuseTransmissionKhr ?: TextureTransform(),
            diffuseTransmissionTexture = dtTex,
            diffuseTransmissionColorId = plan.diffuseTransmissionColorId,
            diffuseTransmissionColorTransform = plan.diffuseTransmissionColorKhr ?: TextureTransform(),
            diffuseTransmissionColorTexture = dtColorTex,
            packedTexture = dtPackedGpuTex,
            packedTransform = dtPackedTransform,
        )
    } else {
        null
    }
    return ResolvedExtendedPbrTextures(
        clearcoatTex = if (ccIridSel != null) ccIridSel.texture else clearcoatTex,
        clearcoatTextureOverride = if (ccIridSel != null) null else clearcoatTextureOverride,
        clearcoatKhr = if (ccIridSel != null) {
            if (ccIridSel.clearcoatChannelMask > 0.5f) ccIridSel.clearcoatTransform else null
        } else {
            clearcoatKhr
        },
        clearcoatChannelMask = ccIridSel?.clearcoatChannelMask ?: clearcoatChannelMask,
        clearcoatUsingPackedRg = if (ccIridSel != null) false else clearcoatUsingPackedRg,
        clearcoatRoughnessResident = if (ccIridSel != null) {
            clearcoatRoughnessTex != null
        } else {
            clearcoatRoughnessTex != null || clearcoatUsingPackedRg
        },
        clearcoatNormalTex = clearcoatNormalTex,
        clearcoatNormalKhr = plan.clearcoatNormalKhr,
        sheenTex = if (sheenDtSel != null) sheenDtSel.texture else sheenTex,
        sheenTextureOverride = if (sheenDtSel != null) null else sheenTextureOverride,
        sheenRequiresShaderSrgbDecodeOverride = if (sheenDtSel != null) null else sheenRequiresShaderSrgbDecodeOverride,
        sheenKhr = if (sheenDtSel != null) null else sheenKhr,
        sheenChannelMask = sheenDtSel?.sheenChannelMask ?: sheenChannelMask,
        sheenUsesSrgb = sheenDtSel?.usesSrgb ?: sheenUsesSrgb,
        sheenUsingPackedRgba = if (sheenDtSel != null) false else sheenUsingPackedRgba,
        sheenRoughnessResident = if (sheenDtSel != null) {
            false
        } else {
            sheenRoughnessTex != null || sheenUsingPackedRgba
        },
        anisotropyTex = anisotropyTex,
        anisotropyKhr = plan.anisotropyKhr,
        iridescenceKhr = if (ccIridSel != null && ccIridSel.iridescenceChannelMask > 0.5f) {
            ccIridSel.iridescenceTransform
        } else {
            null
        },
        iridescenceChannelMask = ccIridSel?.iridescenceChannelMask ?: 0f,
        clearcoatIridescencePacked = ccIridSel?.usingPackedTexture == true,
        iridescenceRawTex = iridTex,
        iridescenceThicknessRawTex = iridThickTex,
        diffuseTransmissionKhr = if (sheenDtSel != null && sheenDtSel.diffuseTransmissionChannelMask > 0.5f) {
            sheenDtSel.diffuseTransmissionTransform
        } else {
            null
        },
        diffuseTransmissionChannelMask = sheenDtSel?.diffuseTransmissionChannelMask ?: 0f,
        diffuseTransmissionPacked = sheenDtSel?.usingPackedTexture == true,
        diffuseTransmissionRawTex = dtTex,
        diffuseTransmissionColorRawTex = dtColorTex,
    )
}

internal fun WorldRendererSceneSyncDelegate.instanceForWithLabelImpl(
    o: SimObject,
    f: GpuFace,
    tex: GpuTexture?,
    pbr: ResolvedPbr? = null,
    normalTex: GpuTexture? = null,
    mrTex: GpuTexture? = null,
    emissiveTex: GpuTexture? = null,
    hud: Boolean = false,
    isBom: Boolean = false,
    legacyMaterial: LegacyMaterial? = null,
    occlusionTex: GpuTexture? = null,
    mrKhrOverride: TextureTransform? = null,
    occlusionKhrOverride: TextureTransform? = null,
    specularTex: GpuTexture? = null,
    specularTextureOverride: Texture? = null,
    specularRequiresSrgbOverride: Boolean? = null,
    specularKhrOverride: TextureTransform? = null,
    specularChannelMask: Float? = null,
    extendedPbrTextures: ResolvedExtendedPbrTextures? = null,
    transmissionThicknessTextureOverride: Texture? = null,
    transmissionKhrOverride: TextureTransform? = null,
    thicknessKhrOverride: TextureTransform? = null,
    transmissionThicknessChannelMask: Float = TransmissionThicknessChannelMask.NONE,
    fallbackLuminanceBumpTex: GpuTexture? = null,
    priorityTier: Int = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
    distanceSq: Float = 0f,
    allowSecondaryMaps: Boolean = true,
    resolvedBase: ResolvedAvatarTexture? = null,
    canonicalUntinted: Boolean = false,
    allowExtendedPbrPasses: Boolean = host.resolveExtendedPbrPassesAllowed(o, hud),
): Pair<MaterialInstance, String> {
    with(host) {
        if (o.isAvatar) {
            val baseApp = if (tex != null) WHITE_APPEARANCE else avatarFallbackAppearance(f.faceIndex)
            val baseNeedsSrgbDecode = tex?.requiresShaderSrgbDecode == true
            if (!litMaterialSupported) {
                val masked = tex != null && tex.hasAlpha
                return materials.face(
                    app = baseApp,
                    texture = tex?.texture,
                    blend = false,
                    light = lighting,
                    outputLinear = postProcessingSupported,
                    masked = masked,
                    cutoff = 0.5f,
                    baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                ) to if (masked) "prim_mask" else "prim"
            }
            val isSkinFace = isClassicAvatarSkinFace(f.faceIndex)
            return if (tex != null && tex.hasAlpha) {
                if (isSkinFace && isAvatarSkinSubsurfaceAllowed(masked = true)) {
                    materials.faceAvatarSkinSubsurfaceMasked(
                        baseApp,
                        tex.texture,
                        AVATAR_SKIN_PBR,
                        cutoff = 0.5f,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    ) to RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK
                } else {
                    materials.faceLitMasked(
                        baseApp,
                        tex.texture,
                        AVATAR_SKIN_PBR,
                        cutoff = 0.5f,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    ) to "prim_lit_mask"
                }
            } else {
                if (isSkinFace && isAvatarSkinSubsurfaceAllowed(masked = false)) {
                    materials.faceAvatarSkinSubsurface(
                        baseApp,
                        tex?.texture,
                        AVATAR_SKIN_PBR,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    ) to RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS
                } else {
                    materials.faceLit(
                        baseApp,
                        tex?.texture,
                        AVATAR_SKIN_PBR,
                        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
                    ) to "prim_lit"
                }
            }
        }
        val app = faceApp(o, f) ?: WHITE_APPEARANCE
        val resolved = pbr ?: resolvePbr(o, f)
        val legacyMat = legacyMaterial ?: resolveLegacyMaterial(o, f.faceIndex, app)
        val rawMediaIdForFace = o.mediaTextureIds.getOrNull(f.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val rlvaMediaIdForFace = resolveRlvaEffectiveMediaId(rawMediaIdForFace, rlvaCameraTextureOverride, hud)
        val mediaIdForFace = resolveResidentMediaTextureId(rlvaMediaIdForFace) {
            gpuTextures.getResidentMedia(it, TextureColorSpace.SRGB)
        }
        val effectiveRawTexId = effectiveBaseColorTexture(
            resolved,
            if (app.hasTexture) app.textureId else null,
            mediaIdForFace,
        )
        val effectiveResolvedBase = resolveInstanceBaseTexture(resolvedBase, effectiveRawTexId)
        val isInvisibleTex = effectiveResolvedBase.isInvisible
        val effectiveAlpha = if (resolved != null) {
            (app.color[3] * resolved.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
        } else {
            app.color[3]
        }
        if (hud && isInvisibleTex && resolved?.alphaMode != AlphaMode.OPAQUE) {
            return materials.face(INVISIBLE_APPEARANCE, null, blend = true, lighting, outputLinear = false, hud = true) to "prim_blend"
        }
        val isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(o.pcode, f.faceIndex)
        val effectivePbrAlphaMode = resolved?.alphaMode ?: if (isFoliageCard && legacyMat?.diffuseAlphaMode == null) AlphaMode.MASK else null
        val effectivePbrAlphaCutoff = if (resolved?.alphaMode != null) resolved.alphaCutoff else FoliageMeshGenerator.FOLIAGE_ALPHA_CUTOFF
        val resolvedAlpha = AlphaResolver.resolve(
            hud = hud,
            isInvisibleTexture = isInvisibleTex,
            faceAlpha = effectiveAlpha,
            isBom = isBom,
            textureHasAlpha = tex?.hasAlpha == true,
            textureFullyTransparent = tex?.isFullyTransparent == true,
            pbrAlphaMode = effectivePbrAlphaMode,
            pbrAlphaCutoff = effectivePbrAlphaCutoff,
            legacyAlphaMode = legacyMat?.diffuseAlphaMode,
            legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
        )
        val allowLitBlend = isLitBlendAllowed()
        val allowLitRefraction = isLitRefractionAllowed() && allowExtendedPbrPasses
        val shader = WorldRenderOptimization.selectFilamentFaceShader(
            resolvedAlpha = resolvedAlpha,
            fullbright = app.fullbright,
            glow = app.glow,
            hud = hud,
            allowLitBlend = allowLitBlend,
            allowLit = litMaterialSupported,
            isUnlit = resolved?.unlit == true,
            transmissionFactor = if (allowExtendedPbrPasses) resolved?.transmissionFactor ?: 0f else 0f,
            allowLitRefraction = allowLitRefraction,
            thicknessFactor = if (allowExtendedPbrPasses) resolved?.thicknessFactor ?: 0f else 0f,
        )
        // Non-PBR faces convert legacy RenderMaterials into dielectric PBR (metallic = 0),
        // or fall back to FaceAppearance legacy shininess / matte AVATAR_SKIN_PBR / LEGACY_PRIM_PBR
        // — never glTF sDefault (metallic = 1.0).
        val effectivePbr = resolveEffectiveFacePbr(
            pbr = resolved,
            legacyMaterial = legacyMat,
            isBom = isBom,
            isGpuSkinned = f.isGpuSkinned,
            hud = hud,
            shininess = app.shininess,
            allowExtendedPbrPasses = allowExtendedPbrPasses,
        )
        val emissiveMask = resolveDiffuseAlphaEmissiveMask(
            pbr = resolved,
            legacyMaterial = legacyMat,
            hud = hud,
        )
        val legacyBumpiness = resolveEffectiveLegacyBumpiness(
            pbr = resolved,
            legacyMaterial = legacyMat,
            bumpiness = app.bumpiness,
            hud = hud,
            allowSecondaryMaps = allowSecondaryMaps,
        )
        val fallbackLegacyBump = if (normalTex == null && legacyBumpiness != 0) {
            if (fallbackLuminanceBumpTex != null && LegacySurfaceMaterial.isLuminanceBump(legacyBumpiness)) {
                FilamentLegacyBumpCache.Entry(
                    texture = fallbackLuminanceBumpTex.texture,
                    isRg8 = fallbackLuminanceBumpTex.pixelFormat == TexturePixelFormat.RG8,
                )
            } else {
                val resolvedDiffuseId = effectiveResolvedBase.textureId
                val isMediaBase = isSyntheticMediaTextureId(resolvedDiffuseId, mediaIdForFace)
                legacyBumpCache.getOrCreate(
                    bumpiness = legacyBumpiness,
                    diffuseTextureId = if (isMediaBase) null else resolvedDiffuseId,
                    priorityTier = priorityTier,
                    distanceSq = distanceSq,
                )
            }
        } else {
            null
        }
        val effectiveNormalTexture = normalTex?.texture ?: fallbackLegacyBump?.texture
        val legacyNormalUv = normalTex != null && resolveLegacyNormalUv(
            pbr = resolved,
            legacyMaterial = legacyMat,
            hud = hud,
        )
        val isolationKey = materialIsolationKeyForFace(o, f.faceIndex, hud)
        val pbrBaseKhr = resolved?.textures?.get(TextureSlot.BASE_COLOR)
            ?.let { resolved.transforms[TextureSlot.BASE_COLOR] }
        val khr = if (isSyntheticMediaTextureId(effectiveResolvedBase.textureId, mediaIdForFace) && tex != null) {
            val mediaImpl = o.fullId?.let { session.mediaImplFor(it, f.faceIndex) }
            resolveFaceMediaAutoScaleTransform(
                obj = o,
                faceIndex = f.faceIndex,
                mediaImpl = mediaImpl,
                residentTextureWidth = tex.width,
                residentTextureHeight = tex.height,
                flipV = false,
                baseTransform = pbrBaseKhr,
            )
        } else {
            pbrBaseKhr
        }
        val normalKhr = normalTex?.let { effectivePbr.transforms[TextureSlot.NORMAL] }
        val mrKhr = mrKhrOverride ?: mrTex?.let {
            if (resolved != null) {
                resolved.transforms[TextureSlot.METALLIC_ROUGHNESS]
            } else {
                effectivePbr.legacySpecular?.specTransform
            }
        }
        val occlusionKhr = occlusionKhrOverride ?: occlusionTex?.let { resolved?.transforms?.get(TextureSlot.OCCLUSION) }
        val emissiveKhr = emissiveTex?.let { resolved?.transforms?.get(TextureSlot.EMISSIVE) }
        val effectiveSpecularTexture = specularTextureOverride ?: specularTex?.texture
        val specularKhr = when {
            specularKhrOverride != null -> specularKhrOverride
            effectiveSpecularTexture != null -> resolved?.transforms?.get(TextureSlot.SPECULAR)
            else -> null
        }
        val effectiveSpecularChannelMask = when {
            effectiveSpecularTexture == null -> SpecularChannelMode.MASK_NONE
            specularChannelMask != null -> specularChannelMask
            else -> resolved?.specularChannelMode?.shaderMask ?: SpecularChannelMode.MASK_RGBA
        }
        val normalMapIsRg8 = (normalTex?.pixelFormat == TexturePixelFormat.RG8) ||
            (normalTex == null && fallbackLegacyBump?.isRg8 == true)
        val baseTextureRequiresShaderSrgbDecode = tex?.requiresShaderSrgbDecode == true
        val emissiveTextureRequiresShaderSrgbDecode = emissiveTex?.requiresShaderSrgbDecode == true
        val specularTextureRequiresShaderSrgbDecode =
            specularRequiresSrgbOverride ?: (specularTex?.requiresShaderSrgbDecode == true)
        val doubleSided = resolveFaceDoubleSided(hud, effectivePbr.doubleSided)
        val extPbr = if (allowExtendedPbrPasses && effectivePbr.legacySpecular == null) extendedPbrTextures else null
        val hasExtPbrTextures = extPbr?.hasAnyTexture == true
        val extClearcoatTex = extPbr?.clearcoatTextureOverride ?: extPbr?.clearcoatTex?.texture
        val extClearcoatKhr = extPbr?.clearcoatKhr
        val extClearcoatMask = extPbr?.clearcoatChannelMask ?: 0f
        val extClearcoatNormalTex = extPbr?.clearcoatNormalTex?.texture
        val extClearcoatNormalKhr = extPbr?.clearcoatNormalKhr
        val extClearcoatNormalIsRg8 = extPbr?.clearcoatNormalTex?.pixelFormat == TexturePixelFormat.RG8
        val extSheenTex = extPbr?.sheenTextureOverride ?: extPbr?.sheenTex?.texture
        val extSheenKhr = extPbr?.sheenKhr
        val extSheenMask = extPbr?.sheenChannelMask ?: 0f
        val extSheenNeedsSrgb = extPbr?.sheenUsesSrgb == true && (
            extPbr.sheenRequiresShaderSrgbDecodeOverride ?: (extPbr.sheenTex?.requiresShaderSrgbDecode == true)
            )
        val extAnisotropyTex = extPbr?.anisotropyTex?.texture
        val extAnisotropyKhr = extPbr?.anisotropyKhr
        val extIridescenceKhr = extPbr?.iridescenceKhr
        val extIridescenceMask = extPbr?.iridescenceChannelMask ?: 0f
        val extDiffuseTransmissionKhr = extPbr?.diffuseTransmissionKhr
        val extDiffuseTransmissionMask = extPbr?.diffuseTransmissionChannelMask ?: 0f
        val localProbeId = resolveObjectLocalProbeId(o, hud)
        val useBomSkinSubsurface = isNonPbrBomSkinFace(
            isBom = isBom,
            bomSlot = effectiveResolvedBase.bomSlot,
            pbr = resolved,
            hud = hud,
            fullbright = app.fullbright,
        )
        return when (shader) {
            WorldRenderOptimization.FilamentFaceShader.HIDDEN ->
                hiddenFaceMaterial() to "hidden"

            WorldRenderOptimization.FilamentFaceShader.MASKED_LIT ->
                if (useBomSkinSubsurface && isAvatarSkinSubsurfaceAllowed(masked = true)) {
                    materials.faceAvatarSkinSubsurfaceMasked(
                        app, tex?.texture, effectivePbr, khr,
                        effectiveNormalTexture, normalKhr,
                        mrTex?.texture, mrKhr,
                        emissiveTex?.texture, emissiveKhr,
                        cutoff = resolvedAlpha.alphaCutoff,
                        emissiveMask = emissiveMask,
                        legacyNormalUv = legacyNormalUv,
                        normalMapIsRg8 = normalMapIsRg8,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                        isolationKey = isolationKey,
                        occlusionTexture = occlusionTex?.texture,
                        occlusionKhr = occlusionKhr,
                        specularTexture = effectiveSpecularTexture,
                        specularKhr = specularKhr,
                        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                        specularChannelMask = effectiveSpecularChannelMask,
                        localProbeId = localProbeId,
                    ) to RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK
                } else {
                    materials.faceLitMasked(
                        app, tex?.texture, effectivePbr, khr,
                        effectiveNormalTexture, normalKhr,
                        mrTex?.texture, mrKhr,
                        emissiveTex?.texture, emissiveKhr,
                        cutoff = resolvedAlpha.alphaCutoff,
                        emissiveMask = emissiveMask,
                        legacyNormalUv = legacyNormalUv,
                        normalMapIsRg8 = normalMapIsRg8,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                        isolationKey = isolationKey,
                        occlusionTexture = occlusionTex?.texture,
                        occlusionKhr = occlusionKhr,
                        specularTexture = effectiveSpecularTexture,
                        specularKhr = specularKhr,
                        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                        specularChannelMask = effectiveSpecularChannelMask,
                        clearcoatTexture = extClearcoatTex,
                        clearcoatKhr = extClearcoatKhr,
                        clearcoatChannelMask = extClearcoatMask,
                        clearcoatNormalTexture = extClearcoatNormalTex,
                        clearcoatNormalKhr = extClearcoatNormalKhr,
                        clearcoatNormalMapIsRg8 = extClearcoatNormalIsRg8,
                        sheenTexture = extSheenTex,
                        sheenKhr = extSheenKhr,
                        sheenChannelMask = extSheenMask,
                        sheenTextureRequiresShaderSrgbDecode = extSheenNeedsSrgb,
                        anisotropyTexture = extAnisotropyTex,
                        anisotropyKhr = extAnisotropyKhr,
                        iridescenceKhr = extIridescenceKhr,
                        iridescenceChannelMask = extIridescenceMask,
                        diffuseTransmissionKhr = extDiffuseTransmissionKhr,
                        diffuseTransmissionChannelMask = extDiffuseTransmissionMask,
                        stripTint = canonicalUntinted,
                        localProbeId = localProbeId,
                    ) to materials.selectExtShaderPath(
                        "prim_lit_mask",
                        hasExtPbrTextures,
                        extAnisotropyTex != null,
                        hasLocalProbe = localProbeId != 0L,
                    )
                }

            WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT ->
                if (!hud && o.reflectionProbe?.isMirror == true &&
                    Materials.shouldUsePlanarMirror(deviceTier, materials.primMirror != null)
                ) {
                    materials.faceMirror(
                        app = app,
                        mirrorLocalId = o.localId,
                        texture = tex?.texture,
                        pbr = effectivePbr,
                        khr = khr,
                        normalTexture = effectiveNormalTexture,
                        normalKhr = normalKhr,
                        mrTexture = mrTex?.texture,
                        mrKhr = mrKhr,
                        legacyNormalUv = legacyNormalUv,
                        normalMapIsRg8 = normalMapIsRg8,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        isolationKey = isolationKey,
                    ) to RenderTierPolicy.MATERIAL_PRIM_MIRROR
                } else if (useBomSkinSubsurface && isAvatarSkinSubsurfaceAllowed(masked = false)) {
                    materials.faceAvatarSkinSubsurface(
                        app, tex?.texture, effectivePbr, khr,
                        effectiveNormalTexture, normalKhr,
                        mrTex?.texture, mrKhr,
                        emissiveTex?.texture, emissiveKhr,
                        emissiveMask = emissiveMask,
                        legacyNormalUv = legacyNormalUv,
                        normalMapIsRg8 = normalMapIsRg8,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                        isolationKey = isolationKey,
                        occlusionTexture = occlusionTex?.texture,
                        occlusionKhr = occlusionKhr,
                        specularTexture = effectiveSpecularTexture,
                        specularKhr = specularKhr,
                        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                        specularChannelMask = effectiveSpecularChannelMask,
                        localProbeId = localProbeId,
                    ) to RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS
                } else {
                    materials.faceLit(
                        app, tex?.texture, effectivePbr, khr,
                        effectiveNormalTexture, normalKhr,
                        mrTex?.texture, mrKhr,
                        emissiveTex?.texture, emissiveKhr,
                        emissiveMask = emissiveMask,
                        legacyNormalUv = legacyNormalUv,
                        normalMapIsRg8 = normalMapIsRg8,
                        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                        isolationKey = isolationKey,
                        occlusionTexture = occlusionTex?.texture,
                        occlusionKhr = occlusionKhr,
                        specularTexture = effectiveSpecularTexture,
                        specularKhr = specularKhr,
                        specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                        specularChannelMask = effectiveSpecularChannelMask,
                        clearcoatTexture = extClearcoatTex,
                        clearcoatKhr = extClearcoatKhr,
                        clearcoatChannelMask = extClearcoatMask,
                        clearcoatNormalTexture = extClearcoatNormalTex,
                        clearcoatNormalKhr = extClearcoatNormalKhr,
                        clearcoatNormalMapIsRg8 = extClearcoatNormalIsRg8,
                        sheenTexture = extSheenTex,
                        sheenKhr = extSheenKhr,
                        sheenChannelMask = extSheenMask,
                        sheenTextureRequiresShaderSrgbDecode = extSheenNeedsSrgb,
                        anisotropyTexture = extAnisotropyTex,
                        anisotropyKhr = extAnisotropyKhr,
                        iridescenceKhr = extIridescenceKhr,
                        iridescenceChannelMask = extIridescenceMask,
                        diffuseTransmissionKhr = extDiffuseTransmissionKhr,
                        diffuseTransmissionChannelMask = extDiffuseTransmissionMask,
                        stripTint = canonicalUntinted,
                        localProbeId = localProbeId,
                    ) to materials.selectExtShaderPath(
                        "prim_lit",
                        hasExtPbrTextures,
                        extAnisotropyTex != null,
                        hasLocalProbe = localProbeId != 0L,
                    )
                }

            WorldRenderOptimization.FilamentFaceShader.BLEND_LIT -> {
                val allowTwoPassBlend = !hud && isTwoPassBlendAllowed(allowLitBlend)
                val baseBlendLabel = Materials.selectLitBlendMaterialName(
                    doubleSided = effectivePbr.doubleSided,
                    allowTwoPassBlend = allowTwoPassBlend,
                )
                materials.faceLitBlend(
                    app, tex?.texture, effectivePbr, khr,
                    effectiveNormalTexture, normalKhr,
                    mrTex?.texture, mrKhr,
                    emissiveTex?.texture, emissiveKhr,
                    emissiveMask = emissiveMask,
                    legacyNormalUv = legacyNormalUv,
                    normalMapIsRg8 = normalMapIsRg8,
                    baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                    emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                    isolationKey = isolationKey,
                    occlusionTexture = occlusionTex?.texture,
                    occlusionKhr = occlusionKhr,
                    allowTwoPassBlend = allowTwoPassBlend,
                    specularTexture = effectiveSpecularTexture,
                    specularKhr = specularKhr,
                    specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                    specularChannelMask = effectiveSpecularChannelMask,
                    clearcoatTexture = extClearcoatTex,
                    clearcoatKhr = extClearcoatKhr,
                    clearcoatChannelMask = extClearcoatMask,
                    clearcoatNormalTexture = extClearcoatNormalTex,
                    clearcoatNormalKhr = extClearcoatNormalKhr,
                    clearcoatNormalMapIsRg8 = extClearcoatNormalIsRg8,
                    sheenTexture = extSheenTex,
                    sheenKhr = extSheenKhr,
                    sheenChannelMask = extSheenMask,
                    sheenTextureRequiresShaderSrgbDecode = extSheenNeedsSrgb,
                    anisotropyTexture = extAnisotropyTex,
                    anisotropyKhr = extAnisotropyKhr,
                    iridescenceKhr = extIridescenceKhr,
                    iridescenceChannelMask = extIridescenceMask,
                    diffuseTransmissionKhr = extDiffuseTransmissionKhr,
                    diffuseTransmissionChannelMask = extDiffuseTransmissionMask,
                    stripTint = canonicalUntinted,
                    localProbeId = localProbeId,
                ) to materials.selectExtShaderPath(
                    baseBlendLabel,
                    hasExtPbrTextures,
                    extAnisotropyTex != null,
                    hasLocalProbe = localProbeId != 0L,
                )
            }

            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ->
                materials.faceLitRefract(
                    app, tex?.texture, effectivePbr, khr,
                    effectiveNormalTexture, normalKhr,
                    mrTex?.texture, mrKhr,
                    emissiveTex?.texture, emissiveKhr,
                    emissiveMask = emissiveMask,
                    legacyNormalUv = legacyNormalUv,
                    normalMapIsRg8 = normalMapIsRg8,
                    baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                    emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                    isolationKey = isolationKey,
                    occlusionTexture = occlusionTex?.texture,
                    occlusionKhr = occlusionKhr,
                    specularTexture = effectiveSpecularTexture,
                    specularKhr = specularKhr,
                    specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                    specularChannelMask = effectiveSpecularChannelMask,
                    localProbeId = localProbeId,
                    transmissionThicknessTexture = transmissionThicknessTextureOverride,
                    transmissionKhr = transmissionKhrOverride,
                    thicknessKhr = thicknessKhrOverride,
                    transmissionThicknessChannelMask = transmissionThicknessChannelMask,
                ) to RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT

            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT ->
                materials.faceLitRefractThin(
                    app, tex?.texture, effectivePbr, khr,
                    effectiveNormalTexture, normalKhr,
                    mrTex?.texture, mrKhr,
                    emissiveTex?.texture, emissiveKhr,
                    emissiveMask = emissiveMask,
                    legacyNormalUv = legacyNormalUv,
                    normalMapIsRg8 = normalMapIsRg8,
                    baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                    emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                    isolationKey = isolationKey,
                    occlusionTexture = occlusionTex?.texture,
                    occlusionKhr = occlusionKhr,
                    specularTexture = effectiveSpecularTexture,
                    specularKhr = specularKhr,
                    specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
                    specularChannelMask = effectiveSpecularChannelMask,
                    localProbeId = localProbeId,
                    transmissionThicknessTexture = transmissionThicknessTextureOverride,
                    transmissionKhr = transmissionKhrOverride,
                    thicknessKhr = thicknessKhrOverride,
                    transmissionThicknessChannelMask = transmissionThicknessChannelMask,
                ) to RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN

            WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK ->
                materials.face(
                    app,
                    tex?.texture,
                    blend = false,
                    lighting,
                    doubleSided = doubleSided,
                    isolationKey = isolationKey,
                    outputLinear = !hud && postProcessingSupported,
                    hud = hud,
                    pbr = effectivePbr,
                    khr = khr,
                    masked = true,
                    cutoff = resolvedAlpha.alphaCutoff,
                    baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                    emissiveTexture = emissiveTex?.texture,
                    emissiveKhr = emissiveKhr,
                    emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                    stripTint = canonicalUntinted,
                ) to "prim_mask"

            WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND -> {
                val allowTwoPassBlend = !hud && isTwoPassBlendAllowed(allowLitBlend)
                materials.face(
                    app,
                    tex?.texture,
                    blend = true,
                    lighting,
                    doubleSided = doubleSided,
                    isolationKey = isolationKey,
                    outputLinear = !hud && postProcessingSupported,
                    hud = hud,
                    pbr = effectivePbr,
                    khr = khr,
                    baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                    allowTwoPassBlend = allowTwoPassBlend,
                    emissiveTexture = emissiveTex?.texture,
                    emissiveKhr = emissiveKhr,
                    emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                    stripTint = canonicalUntinted,
                ) to Materials.selectUnlitMaterialName(
                    blend = true,
                    masked = false,
                    doubleSided = doubleSided,
                    allowTwoPassBlend = allowTwoPassBlend,
                    hud = hud,
                )
            }

            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE ->
                materials.face(
                    app,
                    tex?.texture,
                    blend = false,
                    lighting,
                    doubleSided = doubleSided,
                    isolationKey = isolationKey,
                    outputLinear = !hud && postProcessingSupported,
                    hud = hud,
                    pbr = effectivePbr,
                    khr = khr,
                    baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
                    emissiveTexture = emissiveTex?.texture,
                    emissiveKhr = emissiveKhr,
                    emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
                    stripTint = canonicalUntinted,
                ) to "prim"
        }
    }
}

internal fun WorldRendererSceneSyncDelegate.resolveLegacyMaterialImpl(
    o: SimObject,
    faceIndex: Int,
    app: FaceAppearance?,
    sceneStore: SceneStore = host.session.scene,
): LegacyMaterial? {
    with(host) {
        sceneStore.localLegacyMaterialsFor(o.localId)?.get(faceIndex)?.let { return it }
        val id = app?.materialId?.takeUnless { it == FaceAppearance.NULL_ID } ?: return null
        val fetcher = legacyMaterialFetcher ?: return null
        fetcher.request(id)
        return fetcher.peek(id)
    }
}

internal fun WorldRendererSceneSyncDelegate.resolvePbrImpl(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = host.session.scene,
): ResolvedPbr? {
    with(host) {
        if (!isPbrEnabledForObject(o)) return null
        val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val override = sceneStore.overridesFor(o.localId)?.get(faceIndex)
        if (id == null && override == null) return null
        if (id != null) materialFetcher.request(id)
        return ResolvedPbr.resolve(id?.let { materialFetcher.peek(it) }, override)
    }
}

internal fun WorldRendererSceneSyncDelegate.resolvePbrNoFetchImpl(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = host.session.scene,
): ResolvedPbr? {
    with(host) {
        if (!isPbrEnabledForObject(o)) return null
        val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val override = sceneStore.overridesFor(o.localId)?.get(faceIndex)
        if (id == null && override == null) return null
        return ResolvedPbr.resolve(id?.let { materialFetcher.peek(it) }, override)
    }
}

internal fun WorldRendererSceneSyncDelegate.resolvePbrAlphaModeNoFetch(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = host.session.scene,
): AlphaMode? {
    with(host) {
        if (!isPbrEnabledForObject(o)) return null
        val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val override = sceneStore.overridesFor(o.localId)?.get(faceIndex)
        if (id == null && override == null) return null
        if (override?.alphaMode != null) return override.alphaMode
        if (id != null && materialFetcher.peek(id) == null) return null
        return resolvePbrNoFetch(o, faceIndex, sceneStore)?.alphaMode
    }
}

internal fun WorldRendererSceneSyncDelegate.resolvePbrShadowInfoNoFetch(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = host.session.scene,
): WorldRenderOptimization.PbrFaceShadowInfo? {
    with(host) {
        if (!isPbrEnabledForObject(o)) return null
        val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val override = sceneStore.overridesFor(o.localId)?.get(faceIndex)
        if (id == null && override == null) return null
        if (id != null && materialFetcher.peek(id) == null) {
            val overrideMode = override?.alphaMode ?: return null
            return WorldRenderOptimization.PbrFaceShadowInfo(
                alphaMode = overrideMode,
                baseColorAlpha = override.baseColor?.getOrNull(3) ?: 1f,
            )
        }
        val pbr = resolvePbrNoFetch(o, faceIndex, sceneStore) ?: return null
        return WorldRenderOptimization.PbrFaceShadowInfo(
            alphaMode = pbr.alphaMode,
            baseColorAlpha = pbr.baseColor.getOrElse(3) { 1f },
            transmissionFactor = pbr.transmissionFactor,
            hasTransmissionMap = pbr.transmissionTextureId != null,
        )
    }
}

internal fun WorldRendererSceneSyncDelegate.resolveBaseColorNoFetchImpl(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = host.session.scene,
): UUID? {
    with(host) {
        if (!isPbrEnabledForObject(o)) return null
        val override = sceneStore.overridesFor(o.localId)?.get(faceIndex)
        override?.textures?.getOrNull(TextureSlot.BASE_COLOR.ordinal)?.let { return it }
        val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID } ?: return null
        return materialFetcher.peek(id)?.textures?.get(TextureSlot.BASE_COLOR)
    }
}

internal fun WorldRendererSceneSyncDelegate.isPbrFaceVisibleNoFetchImpl(
    o: SimObject,
    faceIndex: Int,
    sceneStore: SceneStore = host.session.scene,
): Boolean {
    with(host) {
        if (!isPbrEnabledForObject(o)) return true
        val matOverride = sceneStore.overridesFor(o.localId)?.get(faceIndex)
        val id = o.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        if (matOverride == null && id == null) return true
        val base = id?.let { materialFetcher.peek(it) }
        return AvatarAppearanceResolver.isPbrFaceVisible(base, matOverride)
    }
}
