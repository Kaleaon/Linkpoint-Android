package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.WorldRenderer.Companion.INVISIBLE_APPEARANCE
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager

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
