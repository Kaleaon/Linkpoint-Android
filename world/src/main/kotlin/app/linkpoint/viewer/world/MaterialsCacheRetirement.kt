package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.Materials.BoundTextureSlot
import app.linkpoint.viewer.world.Materials.CacheKind
import app.linkpoint.viewer.world.Materials.Companion.TIER_DISABLEABLE_MATERIAL_NAMES
import app.linkpoint.viewer.world.Materials.Companion.cacheCapsFor
import app.linkpoint.viewer.world.Materials.Companion.clampCacheCaps
import app.linkpoint.viewer.world.Materials.Companion.usesLowTierLitMaterials
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import java.util.Collections
import java.util.IdentityHashMap

internal fun Materials.setAnisotropyImpl(level: Float): Boolean {
    if (destroyed) return false
    val applied = SamplerAnisotropyLogic.applyAnisotropy(
        currentLevel = currentAnisotropy,
        requestedLevel = level,
        textureBindings = textureBindings,
        isTextureAlive = { safeTextureNativeObject(it) != 0L },
        instanceOf = { it.instance },
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        onAnisotropyChanged = { clamped ->
            currentAnisotropy = clamped
            sampler.anisotropy = clamped
        },
        rebindSlot = { texture, slot ->
            slot.instance.setParameter(slot.textureParam, texture, sampler)
        },
    ) ?: return false
    val projTex0 = validBindableTexture(projectorState.currentProjectorTexture)
    val projTex1 = validBindableTexture(projectorState.currentProjectorTexture1)
    val atlasPlan = projectorGoboAtlas.resolvePlan(
        hasProjector0 = projectorState.lastAppliedProjector != null && projTex0 != null,
        tex0 = projTex0,
        srgb0 = projectorState.currentProjectorRequiresShaderSrgbDecode,
        hasProjector1 = projectorState.lastAppliedProjector1 != null && projTex1 != null,
        tex1 = projTex1,
        srgb1 = projectorState.currentProjectorRequiresShaderSrgbDecode1,
    )
    SamplerAnisotropyLogic.rebindProjectorMapForAnisotropy(
        atlasPlan = atlasPlan,
        isTextureAlive = { validBindableTexture(it) != null },
        forEachLitInstance = { visit -> forEachLitAndMaskedInstance(visit) },
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        hasProjMap = { projectorParamCapsFor(it.material).hasProjMap },
        rebindProjMap = { mi, boundTex -> mi.setParameter("uProjMap", boundTex, sampler) },
    )
    return applied == currentAnisotropy
}

internal fun Materials.trackTextureBinding(
    texture: Texture?,
    mi: MaterialInstance,
    cacheKind: CacheKind,
    cacheKey: MaterialCacheKey?,
    textureParam: String,
    useFlagParam: String?,
) {
    if (texture == null || texture === white || texture === whiteCubemap) return
    TextureBindingIndexLogic.addBinding(
        textureBindings = textureBindings,
        instanceTextures = instanceTextures,
        texture = texture,
        instance = mi,
        slot = BoundTextureSlot(mi, cacheKind, cacheKey, textureParam, useFlagParam),
    )
}

internal fun Materials.retireFromCache(
    kind: CacheKind,
    key: MaterialCacheKey?,
    mi: MaterialInstance,
    alreadyRemoved: Boolean = false,
) {
    if (kind.isStaticBatch || key == null) return
    if (kind == CacheKind.MIRROR) {
        val mirrorKey = key as? MirrorMaterialKey ?: return
        val removed = if (alreadyRemoved) {
            true
        } else {
            mirrorInstances.removeIfSame(mirrorKey, mi)
        }
        if (removed) {
            retireMirrorInstance(mirrorKey.mirrorLocalId, mi)
        }
        return
    }
    val removed = if (alreadyRemoved) {
        true
    } else {
        when (kind) {
            CacheKind.UNLIT -> key is UnlitMaterialKey && instances.removeIfSame(key, mi)
            CacheKind.LIT -> key is LitMaterialKey && litInstances.removeIfSame(key, mi)
            CacheKind.LIT_MASKED -> key is LitMaterialKey && litMaskedInstances.removeIfSame(key, mi)
            CacheKind.LIT_BLEND -> key is LitMaterialKey && litBlendInstances.removeIfSame(key, mi)
            CacheKind.LIT_REFRACT -> key is LitMaterialKey && litRefractInstances.removeIfSame(key, mi)
            CacheKind.LIT_REFRACT_THIN -> key is LitMaterialKey && litRefractThinInstances.removeIfSame(key, mi)
            CacheKind.AVATAR_SKIN_SSS -> key is LitMaterialKey && avatarSkinSssInstances.removeIfSame(key, mi)
            CacheKind.AVATAR_SKIN_SSS_MASK -> key is LitMaterialKey && avatarSkinSssMaskInstances.removeIfSame(key, mi)
            CacheKind.MIRROR, CacheKind.STATIC_BATCH_LIT, CacheKind.STATIC_BATCH_UNLIT -> false
        }
    }
    if (removed) {
        retiredInstances.add(mi)
        when (kind) {
            CacheKind.UNLIT -> {
                if (key is UnlitMaterialKey && !key.hud) {
                    retiredUnlitInstances.add(mi)
                }
            }

            CacheKind.LIT -> {
                retiredLitInstances.add(mi)
                unbindShadowOnRetiredInstance(mi)
                unbindLocalBoxProbeOnRetiredInstance(mi)
            }

            CacheKind.LIT_MASKED -> {
                retiredLitMaskedInstances.add(mi)
                unbindShadowOnRetiredInstance(mi)
                unbindLocalBoxProbeOnRetiredInstance(mi)
            }

            CacheKind.LIT_BLEND -> {
                retiredLitBlendInstances.add(mi)
                unbindShadowOnRetiredInstance(mi)
                unbindLocalBoxProbeOnRetiredInstance(mi)
            }

            CacheKind.LIT_REFRACT -> {
                retiredLitRefractInstances.add(mi)
                unbindShadowOnRetiredInstance(mi)
                unbindLocalBoxProbeOnRetiredInstance(mi)
            }

            CacheKind.LIT_REFRACT_THIN -> {
                retiredLitRefractThinInstances.add(mi)
                unbindShadowOnRetiredInstance(mi)
                unbindLocalBoxProbeOnRetiredInstance(mi)
            }

            CacheKind.AVATAR_SKIN_SSS -> {
                retiredAvatarSkinSssInstances.add(mi)
                unbindShadowOnRetiredInstance(mi)
                unbindLocalBoxProbeOnRetiredInstance(mi)
            }

            CacheKind.AVATAR_SKIN_SSS_MASK -> {
                retiredAvatarSkinSssMaskInstances.add(mi)
                unbindShadowOnRetiredInstance(mi)
                unbindLocalBoxProbeOnRetiredInstance(mi)
            }

            CacheKind.MIRROR -> retiredMirrorInstances.add(mi)

            CacheKind.STATIC_BATCH_LIT, CacheKind.STATIC_BATCH_UNLIT -> Unit
        }
    }
}

internal fun Materials.retireIsolatedImpl(isolationKey: Long): Int {
    if (isolationKey == 0L) return 0
    var retired = 0
    retired += instances.evictWhere { it.isolationKey == isolationKey }
    retired += litInstances.evictWhere { it.isolationKey == isolationKey }
    retired += litMaskedInstances.evictWhere { it.isolationKey == isolationKey }
    retired += litBlendInstances.evictWhere { it.isolationKey == isolationKey }
    retired += litRefractInstances.evictWhere { it.isolationKey == isolationKey }
    retired += litRefractThinInstances.evictWhere { it.isolationKey == isolationKey }
    retired += avatarSkinSssInstances.evictWhere { it.isolationKey == isolationKey }
    retired += avatarSkinSssMaskInstances.evictWhere { it.isolationKey == isolationKey }
    retired += mirrorInstances.evictWhere { it.isolationKey == isolationKey }
    return retired
}

internal fun Materials.updateDeviceTierImpl(tier: DeviceTier) {
    if (destroyed || tier == activeDeviceTier) return
    activeDeviceTier = tier
    val policy = RenderTierPolicy.forTier(tier)
    val nextCaps = cacheCapsFor(tier)
    cacheCaps = nextCaps
    resizeCaches(
        maxUnlit = nextCaps.maxUnlit,
        maxLit = nextCaps.maxLit,
        maxLitMasked = nextCaps.maxLitMasked,
        maxLitBlend = nextCaps.maxLitBlend,
        maxMirror = nextCaps.maxMirror,
        maxLitRefract = nextCaps.maxLitRefract,
        maxAvatarSkinSss = nextCaps.maxAvatarSkinSss,
        maxAvatarSkinSssMask = nextCaps.maxAvatarSkinSssMask,
    )
    if (!policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS)) {
        val _ = instances.evictWhere { it.twoPassBlend }
    }
    val disabledNames = TIER_DISABLEABLE_MATERIAL_NAMES.filterNot(policy::isMaterialEnabled).toSet()
    if (disabledNames.isNotEmpty()) {
        val _ = warmupCoordinator.cancelMaterials(disabledNames)
        retireDisabledOptionalMaterials(disabledNames)
    }
    val worldMats = worldCoreMaterials
    val _ = CoreLitMaterialSwapLogic.swapIfNeeded(
        currentUsesLowTier = usesLowTierLitMaterials,
        currentGeneration = coreLitMaterialGeneration,
        targetTier = tier,
        currentPrimLit = primLit,
        currentPrimLitMask = primLitMask,
        currentTerrain = worldMats?.terrain,
        includeTerrain = loadProfile.loadsWorldMaterials,
        cancelWarmups = { outgoingNames ->
            val _ = warmupCoordinator.cancelMaterials(outgoingNames)
        },
        loadMaterial = ::load,
        evictLitCaches = {
            litInstances.evictAll()
            litMaskedInstances.evictAll()
        },
        retireMaterial = { outgoing ->
            val _ = retiredMaterials.add(outgoing)
        },
        onSwapped = { nextUsesLowTier, nextGeneration, nextPrimLit, nextPrimLitMask, nextTerrain ->
            if (nextUsesLowTier != usesLowTierLitMaterials) {
                val outgoingPrimLitInstanced = if (usesLowTierLitMaterials) {
                    Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED
                } else {
                    Materials.MATERIAL_PRIM_LIT_INSTANCED
                }
                val outgoingPrimLitMaskInstanced = if (usesLowTierLitMaterials) {
                    Materials.MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED
                } else {
                    Materials.MATERIAL_PRIM_LIT_MASK_INSTANCED
                }
                retireInstancedTintMaterial(outgoingPrimLitInstanced)
                retireInstancedTintMaterial(outgoingPrimLitMaskInstanced)
            }
            primLit = nextPrimLit
            primLitMask = nextPrimLitMask
            if (worldMats != null && nextTerrain != null) {
                worldMats.terrain = nextTerrain
            }
            usesLowTierLitMaterials = nextUsesLowTier
            coreLitMaterialGeneration = nextGeneration
        },
    )
}

internal fun Materials.retireMirrorInstance(mirrorLocalId: Long, mi: MaterialInstance) {
    if (safeMaterialNativeObject(mi) != 0L) {
        applyMirrorToInstance(mi, null, null, mirrorBindingState.currentStrength, 0f)
    }
    retiredInstances.add(mi)
    retiredMirrorInstances.add(mi)
    if (mirrorInstances.entries.none { it.key.mirrorLocalId == mirrorLocalId }) {
        mirrorBindingState.onMirrorRetired(mirrorLocalId)
    }
}

internal fun Materials.resizeCachesImpl(
    maxUnlit: Int,
    maxLit: Int,
    maxLitMasked: Int,
    maxLitBlend: Int,
    maxMirror: Int,
    maxLitRefract: Int,
    maxAvatarSkinSss: Int,
    maxAvatarSkinSssMask: Int,
) {
    val clamped = clampCacheCaps(
        deviceTier = activeDeviceTier,
        maxUnlit = maxUnlit,
        maxLit = maxLit,
        maxLitMasked = maxLitMasked,
        maxLitBlend = maxLitBlend,
        maxMirror = maxMirror,
        maxLitRefract = maxLitRefract,
        maxAvatarSkinSss = maxAvatarSkinSss,
        maxAvatarSkinSssMask = maxAvatarSkinSssMask,
    )
    cacheCaps = clamped
    instances.resize(clamped.maxUnlit)
    litInstances.resize(clamped.maxLit)
    litMaskedInstances.resize(clamped.maxLitMasked)
    litBlendInstances.resize(clamped.maxLitBlend)
    litRefractInstances.resize(clamped.maxLitRefract)
    litRefractThinInstances.resize(clamped.maxLitRefract)
    avatarSkinSssInstances.resize(clamped.maxAvatarSkinSss)
    avatarSkinSssMaskInstances.resize(clamped.maxAvatarSkinSssMask)
    mirrorInstances.resize(clamped.maxMirror)
}

internal fun Materials.trimCachesImpl(aggressive: Boolean) {
    if (aggressive) {
        instances.evictAll()
        litInstances.evictAll()
        litMaskedInstances.evictAll()
        litBlendInstances.evictAll()
        litRefractInstances.evictAll()
        litRefractThinInstances.evictAll()
        avatarSkinSssInstances.evictAll()
        avatarSkinSssMaskInstances.evictAll()
        mirrorInstances.evictAll()
    } else {
        instances.evictOldestTo(instances.maxEntries / 2)
        litInstances.evictOldestTo(litInstances.maxEntries / 2)
        litMaskedInstances.evictOldestTo(litMaskedInstances.maxEntries / 2)
        litBlendInstances.evictOldestTo(litBlendInstances.maxEntries / 2)
        litRefractInstances.evictOldestTo(litRefractInstances.maxEntries / 2)
        litRefractThinInstances.evictOldestTo(litRefractThinInstances.maxEntries / 2)
        avatarSkinSssInstances.evictOldestTo(avatarSkinSssInstances.maxEntries / 2)
        avatarSkinSssMaskInstances.evictOldestTo(avatarSkinSssMaskInstances.maxEntries / 2)
        mirrorInstances.evictOldestTo(mirrorInstances.maxEntries / 2)
    }
}

internal fun Materials.reclaimUnusedRetiredImpl(activeNativeObjects: Set<Long>): Int {
    if (retiredInstances.isEmpty() && retiredMaterials.isEmpty()) return 0
    var reclaimed = 0
    if (retiredInstances.isNotEmpty()) {
        val removedInstances: MutableSet<MaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
        reclaimed += MaterialRetirementLogic.reclaimUnused(
            retired = retiredInstances,
            activeNativeObjects = activeNativeObjects,
            nativeObjectOf = ::safeMaterialNativeObject,
            onRemoveRetired = { mi ->
                retiredLitInstances.remove(mi)
                retiredLitMaskedInstances.remove(mi)
                retiredLitBlendInstances.remove(mi)
                retiredLitRefractInstances.remove(mi)
                retiredLitRefractThinInstances.remove(mi)
                retiredAvatarSkinSssInstances.remove(mi)
                retiredAvatarSkinSssMaskInstances.remove(mi)
                retiredUnlitInstances.remove(mi)
                retiredMirrorInstances.remove(mi)
                retiredTerrainInstances.remove(mi)
                removedInstances.add(mi)
            },
            onDestroy = { mi ->
                // Issue #71: destroyMaterialInstance throws IllegalArgumentException
                // when the instance is still bound to a renderable the active-set
                // scan did not enumerate. Never let that kill the frame — keep the
                // instance retired and retry once it detaches.
                try {
                    if (safeMaterialNativeObject(mi) != 0L) {
                        engine.destroyMaterialInstance(mi)
                    }
                    true
                } catch (e: IllegalArgumentException) {
                    if (!loggedRetiredDestroyRefusal) {
                        loggedRetiredDestroyRefusal = true
                        android.util.Log.w(
                            "LinkpointMaterials",
                            "Retired MaterialInstance still in use; keeping it retired for a later pass",
                            e,
                        )
                    }
                    false
                }
            },
        )
        TextureBindingIndexLogic.removeInstances(
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            removedInstances = removedInstances,
            instanceOf = { it.instance },
        )
    }
    if (retiredMaterials.isNotEmpty()) {
        val allKnownInstances = ArrayList<MaterialInstance>(
            instances.size +
                litInstances.size +
                litMaskedInstances.size +
                litBlendInstances.size +
                litRefractInstances.size +
                litRefractThinInstances.size +
                avatarSkinSssInstances.size +
                avatarSkinSssMaskInstances.size +
                mirrorInstances.size +
                retiredInstances.size +
                staticBatchLitInstances.size +
                staticBatchUnlitInstances.size +
                terrainInstances.size +
                unlitTerrainInstances.size,
        )
        allKnownInstances.addAll(instances.values)
        allKnownInstances.addAll(litInstances.values)
        allKnownInstances.addAll(litMaskedInstances.values)
        allKnownInstances.addAll(litBlendInstances.values)
        allKnownInstances.addAll(litRefractInstances.values)
        allKnownInstances.addAll(litRefractThinInstances.values)
        allKnownInstances.addAll(avatarSkinSssInstances.values)
        allKnownInstances.addAll(avatarSkinSssMaskInstances.values)
        allKnownInstances.addAll(mirrorInstances.values)
        allKnownInstances.addAll(retiredInstances)
        allKnownInstances.addAll(staticBatchLitInstances)
        allKnownInstances.addAll(staticBatchUnlitInstances)
        allKnownInstances.addAll(terrainInstances)
        allKnownInstances.addAll(unlitTerrainInstances)
        val _ = MaterialRetirementLogic.reclaimUnusedMaterials(
            retiredMaterials = retiredMaterials,
            activeNativeObjects = activeNativeObjects,
            liveAndRetiredInstances = allKnownInstances,
            materialNativeObjectOf = ::safeMaterialObjectNativeHandle,
            defaultInstanceNativeObjectOf = { mat ->
                try {
                    safeMaterialNativeObject(mat.defaultInstance)
                } catch (_: IllegalStateException) {
                    0L
                }
            },
            instanceNativeObjectOf = ::safeMaterialNativeObject,
            materialOfInstance = { mi ->
                try {
                    mi.material
                } catch (_: IllegalStateException) {
                    null
                }
            },
            onRemoveRetired = { mat ->
                mirrorParamCapsCache.remove(mat)
                shadowParamCapsCache.remove(mat)
                localBoxProbeCapsCache.remove(mat)
                iblDiffuseShCapsCache.remove(mat)
                underwaterCausticsCapsCache.remove(mat)
            },
            onDestroy = { mat ->
                try {
                    if (safeMaterialObjectNativeHandle(mat) != 0L) {
                        engine.destroyMaterial(mat)
                    }
                    true
                } catch (e: IllegalArgumentException) {
                    android.util.Log.w(
                        "LinkpointMaterials",
                        "Retired Material still has live references; keeping it retired for a later pass",
                        e,
                    )
                    false
                } catch (e: IllegalStateException) {
                    android.util.Log.w(
                        "LinkpointMaterials",
                        "Retired Material unavailable during deferred destroy; keeping it retired for a later pass",
                        e,
                    )
                    false
                }
            },
        )
    }
    return reclaimed
}

internal fun Materials.onBeforeDestroyTextureImpl(
    oldTexture: Texture,
    replacement: Texture?,
    replacementRequiresShaderSrgbDecode: Boolean,
    replacementIsRg8: Boolean,
) {
    val validReplacement = validBindableTexture(replacement)
    val target = validReplacement ?: white
    val slots = TextureBindingIndexLogic.removeTexture(
        textureBindings = textureBindings,
        instanceTextures = instanceTextures,
        texture = oldTexture,
        instanceOf = { it.instance },
    )
    TextureRebindLogic.rebindSlots(
        slots = slots,
        hasReplacement = validReplacement != null && validReplacement !== white && validReplacement !== whiteCubemap,
        instanceOf = { it.instance },
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        rebindSlot = { slot ->
            slot.instance.setParameter(slot.textureParam, target, sampler)
            val updatedUseFlag = TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = validReplacement != null,
                isLitMaterial = slot.cacheKind.isLitMaterial,
                useFlagParam = slot.useFlagParam,
                replacementRequiresShaderSrgbDecode = replacementRequiresShaderSrgbDecode,
                replacementIsRg8 = replacementIsRg8,
            )
            if (updatedUseFlag != null && slot.useFlagParam != null) {
                slot.instance.setParameter(slot.useFlagParam, updatedUseFlag)
            }
        },
        trackReplacement = { slot ->
            trackTextureBinding(validReplacement, slot.instance, slot.cacheKind, slot.cacheKey, slot.textureParam, slot.useFlagParam)
        },
        retireSlot = { slot ->
            if (!slot.cacheKind.isStaticBatch) {
                // Evict stale key embedding oldTexture.nativeObject to prevent ABA collisions on address reuse.
                retireFromCache(slot.cacheKind, slot.cacheKey, slot.instance)
            }
        },
    )
    projectorGoboAtlas.invalidateTexture(oldTexture)
    if (projectorState.currentProjectorTexture === oldTexture) {
        val shadowDisableDelta = if (validReplacement == null && projectorState.hasBoundShadow) {
            ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE
        } else {
            ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE
        }
        forEachLitAndMaskedInstance { mi ->
            if (safeMaterialNativeObject(mi) != 0L) {
                val caps = projectorParamCapsFor(mi.material)
                if (caps.hasProjector) {
                    if (caps.hasProjMap) {
                        mi.setParameter("uProjMap", target, sampler)
                    }
                    if (caps.hasProjUvRect) {
                        mi.setParameter("uProjUvRect0", 0f, 0f, 1f, 1f)
                        mi.setParameter("uProjUvRect1", 0f, 0f, 1f, 1f)
                    }
                    if (validReplacement == null) {
                        mi.setParameter("uUseProjector", 0f)
                        mi.setParameter("uUseProjector1", 0f)
                        if (shadowDisableDelta.hasChanges) {
                            applyProjectorShadowToInstance(mi, null, null, shadowDisableDelta)
                        }
                    } else {
                        mi.setParameter(
                            "uUseProjector",
                            if (caps.hasProjMap) {
                                TextureRebindLogic.resolveLitColorUseFlag(
                                    hasTexture = true,
                                    requiresShaderSrgbDecode = replacementRequiresShaderSrgbDecode,
                                )
                            } else {
                                3f
                            },
                        )
                    }
                }
            }
        }
        if (validReplacement == null) {
            projectorShadowScope.clear()
        }
        projectorState.onProjectorTextureReplaced(validReplacement, replacementRequiresShaderSrgbDecode)
    }
    if (projectorState.currentProjectorTexture1 === oldTexture) {
        val downgradeSlot1Shadow = validReplacement == null && projectorState.currentShadowActiveSlotCount >= 2
        val slot0Tex = validBindableTexture(projectorState.currentProjectorTexture)
        val slot0Target = slot0Tex ?: white
        val slot0Flag = if (slot0Tex != null) {
            TextureRebindLogic.resolveLitColorUseFlag(
                hasTexture = true,
                requiresShaderSrgbDecode = projectorState.currentProjectorRequiresShaderSrgbDecode,
            )
        } else {
            0f
        }
        val sharesSlot0Gobo = validReplacement != null && validReplacement === slot0Tex
        val replacementSlot1Flag = if (sharesSlot0Gobo) {
            TextureRebindLogic.resolveLitColorUseFlag(
                hasTexture = true,
                requiresShaderSrgbDecode = replacementRequiresShaderSrgbDecode,
            )
        } else {
            3f
        }
        forEachLitAndMaskedInstance { mi ->
            if (safeMaterialNativeObject(mi) != 0L) {
                val caps = projectorParamCapsFor(mi.material)
                if (caps.hasProjector) {
                    if (caps.hasProjMap) {
                        mi.setParameter("uProjMap", slot0Target, sampler)
                    }
                    if (caps.hasProjUvRect) {
                        mi.setParameter("uProjUvRect0", 0f, 0f, 1f, 1f)
                        mi.setParameter("uProjUvRect1", 0f, 0f, 1f, 1f)
                    }
                    if (slot0Tex != null) {
                        mi.setParameter("uUseProjector", if (caps.hasProjMap) slot0Flag else 3f)
                    }
                    if (validReplacement == null) {
                        mi.setParameter("uUseProjector1", 0f)
                        if (downgradeSlot1Shadow &&
                            projectorShadowScope.isInstanceSynced(mi) &&
                            shadowParamCapsFor(mi.material).hasShadowMapParams
                        ) {
                            mi.setParameter(ProjectorShadowBindingLogic.PARAM_USE_SHADOW_MAP, 1f)
                        }
                    } else {
                        mi.setParameter("uUseProjector1", if (caps.hasProjMap) replacementSlot1Flag else 3f)
                    }
                }
            }
        }
        projectorState.onProjectorTexture1Replaced(validReplacement, replacementRequiresShaderSrgbDecode)
    }
    if (projectorState.currentProjectorShadowTexture === oldTexture) {
        bindProjectorShadowMap(null, null)
    }
    if (localBoxProbeState.currentTexture === oldTexture) {
        unbindLocalBoxProbeToWhiteCubemap()
    } else if (localBoxProbeBuckets.referencesAny(listOf(oldTexture))) {
        unbindLocalBoxProbeIfRetiring(listOf(oldTexture))
    }
}
