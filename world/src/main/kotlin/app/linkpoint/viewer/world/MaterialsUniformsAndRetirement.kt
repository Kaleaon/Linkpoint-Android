package app.linkpoint.viewer.world

import android.os.Handler
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentAerialFogPlan
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.viewer.world.Materials.BoundTextureSlot
import app.linkpoint.viewer.world.Materials.CacheKind
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT_LOW
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT_MASK
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT_MASK_LOW
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_TERRAIN
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_TERRAIN_LOW
import app.linkpoint.viewer.world.Materials.Companion.TIER_DISABLEABLE_MATERIAL_NAMES
import app.linkpoint.viewer.world.Materials.Companion.applyUnlitTerrainBaseParams
import app.linkpoint.viewer.world.Materials.Companion.cacheCapsFor
import app.linkpoint.viewer.world.Materials.Companion.clampCacheCaps
import app.linkpoint.viewer.world.Materials.Companion.usesLowTierLitMaterials
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import java.util.Collections
import java.util.IdentityHashMap

internal fun Materials.coreWarmupMaterialForName(name: String): Material? = when (name) {
    MATERIAL_PRIM_LIT,
    MATERIAL_PRIM_LIT_LOW,
    -> primLit

    MATERIAL_PRIM_LIT_MASK,
    MATERIAL_PRIM_LIT_MASK_LOW,
    -> primLitMask

    "prim_lit_blend" -> primLitBlend

    RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass

    "prim" -> prim

    "prim_mask" -> primMask

    "prim_blend" -> primBlend

    RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass

    MATERIAL_TERRAIN,
    MATERIAL_TERRAIN_LOW,
    -> worldCoreMaterials?.terrain

    "sky" -> worldCoreMaterials?.sky

    "water" -> worldCoreMaterials?.water

    RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit

    "underwater" -> worldCoreMaterials?.underwater

    "clouds" -> worldCoreMaterials?.clouds

    RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays

    RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask

    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend

    RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract

    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss

    RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask

    else -> null
}

internal fun Materials.warmOptionalVariantImpl(
    name: String,
    handler: Handler?,
    ssrEnabled: Boolean,
    vsmEnabled: Boolean,
    allowShadows: Boolean,
    allowSkinning: Boolean,
    onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)?,
): Boolean {
    if (destroyed) return false
    val material = when (name) {
        "beacon" -> beacon
        RenderTierPolicy.MATERIAL_AURORA_SKY -> auroraSky
        RenderTierPolicy.MATERIAL_GOD_RAYS -> godRays
        "weather_precip" -> weatherPrecip
        RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER -> probeGgxPrefilter
        "avatar_silhouette" -> avatarSilhouette
        RenderTierPolicy.MATERIAL_PRIM_MIRROR -> primMirror
        RenderTierPolicy.MATERIAL_WATER_LIT -> waterLit
        RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS -> primBlend2Pass
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND -> primLitBlend
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS -> primLitBlend2Pass
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT -> primLitExt
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK -> primLitExtMask
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND -> primLitExtBlend
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE -> primLitExtProbe
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK -> primLitExtProbeMask
        RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND -> primLitExtProbeBlend
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT -> primLitRefract
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS -> avatarSkinSss
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK -> avatarSkinSssMask
        else -> null
    } ?: return false
    return scheduleMaterialWarmup(
        name = name,
        material = material,
        ssrEnabled = ssrEnabled,
        vsmEnabled = vsmEnabled,
        allowShadows = allowShadows,
        allowSkinning = allowSkinning,
        priorityQueue = MaterialVariantWarmupCoordinator.priorityQueueFor(name),
        handler = handler,
        onVariantWarmed = onVariantWarmed,
    )
}

internal fun Materials.scheduleMaterialWarmup(
    name: String,
    material: Material,
    ssrEnabled: Boolean,
    vsmEnabled: Boolean = false,
    allowShadows: Boolean = true,
    allowSkinning: Boolean = true,
    priorityQueue: Material.CompilerPriorityQueue = Material.CompilerPriorityQueue.HIGH,
    handler: Handler?,
    onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)?,
): Boolean {
    if (destroyed) return false
    val variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(
        name = name,
        ssrEnabled = ssrEnabled,
        vsmEnabled = vsmEnabled,
        allowShadows = allowShadows,
        allowSkinning = allowSkinning,
    )
    return warmupCoordinator.schedule(
        name = name,
        variantMask = variantMask,
        phase = MaterialVariantWarmupCoordinator.WarmupPhase.forPriorityQueue(priorityQueue),
        cancelAction = { runnable -> handler?.removeCallbacks(runnable) },
        enqueueCompile = { mask, callback ->
            material.compile(priorityQueue, mask, handler, callback)
        },
        onCompleted = onVariantWarmed,
        onError = { matName, err ->
            android.util.Log.w("LinkpointMaterials", "Skipping shader variant warmup for $matName: material unavailable", err)
        },
    )
}

internal fun Materials.enqueueSecondaryMaterialWarmup(
    name: String,
    material: Material,
    ssrEnabled: Boolean,
    vsmEnabled: Boolean = false,
    allowShadows: Boolean = true,
    allowSkinning: Boolean = true,
    handler: Handler?,
    onVariantWarmed: ((completed: Int, scheduled: Int) -> Unit)?,
): Boolean {
    if (destroyed) return false
    val variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(
        name = name,
        ssrEnabled = ssrEnabled,
        vsmEnabled = vsmEnabled,
        allowShadows = allowShadows,
        allowSkinning = allowSkinning,
    )
    return warmupCoordinator.enqueuePhase2(
        name = name,
        variantMask = variantMask,
        cancelAction = { runnable -> handler?.removeCallbacks(runnable) },
        enqueueCompile = { mask, callback ->
            material.compile(Material.CompilerPriorityQueue.LOW, mask, handler, callback)
        },
        onCompleted = onVariantWarmed,
        onError = { matName, err ->
            android.util.Log.w("LinkpointMaterials", "Skipping secondary shader variant warmup for $matName: material unavailable", err)
        },
    )
}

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

internal fun Materials.retireDisabledOptionalMaterials(disabledNames: Set<String>) {
    if (RenderTierPolicy.MATERIAL_AURORA_SKY in disabledNames) {
        auroraSky?.let { retiredMaterials.add(it) }
        auroraSky = null
    }
    if (RenderTierPolicy.MATERIAL_GOD_RAYS in disabledNames) {
        godRays?.let { retiredMaterials.add(it) }
        godRays = null
    }
    if (RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER in disabledNames) {
        probeGgxPrefilter?.let { retiredMaterials.add(it) }
        probeGgxPrefilter = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_MIRROR in disabledNames) {
        primMirror?.let { retiredMaterials.add(it) }
        primMirror = null
    }
    if (RenderTierPolicy.MATERIAL_WATER_LIT in disabledNames) {
        waterLit?.let { retiredMaterials.add(it) }
        waterLit = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in disabledNames) {
        primBlend2Pass?.let { retiredMaterials.add(it) }
        primBlend2Pass = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in disabledNames) {
        primLitBlend?.let { retiredMaterials.add(it) }
        primLitBlend = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in disabledNames) {
        primLitBlend2Pass?.let { retiredMaterials.add(it) }
        primLitBlend2Pass = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT in disabledNames) {
        val _ = litInstances.evictWhere { it.useExtendedPbr }
        primLitExt?.let { retiredMaterials.add(it) }
        primLitExt = null
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK in disabledNames) {
        val _ = litMaskedInstances.evictWhere { it.useExtendedPbr }
        primLitExtMask?.let { retiredMaterials.add(it) }
        primLitExtMask = null
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND in disabledNames) {
        val _ = litBlendInstances.evictWhere { it.useExtendedPbr }
        primLitExtBlend?.let { retiredMaterials.add(it) }
        primLitExtBlend = null
        retireLazyProjectorMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE in disabledNames) {
        val _ = litInstances.evictWhere { it.useExtendedPbrProbe }
        primLitExtProbe?.let { retiredMaterials.add(it) }
        primLitExtProbe = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK in disabledNames) {
        val _ = litMaskedInstances.evictWhere { it.useExtendedPbrProbe }
        primLitExtProbeMask?.let { retiredMaterials.add(it) }
        primLitExtProbeMask = null
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND in disabledNames) {
        val _ = litBlendInstances.evictWhere { it.useExtendedPbrProbe }
        primLitExtProbeBlend?.let { retiredMaterials.add(it) }
        primLitExtProbeBlend = null
    }
    for (instancedName in resolveDisabledInstancedTintMaterialNames(disabledNames)) {
        retireInstancedTintMaterial(instancedName)
    }
    if (RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT in disabledNames) {
        primLitRefract?.let { retiredMaterials.add(it) }
        primLitRefract = null
    }
    if (RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS in disabledNames) {
        avatarSkinSss?.let { retiredMaterials.add(it) }
        avatarSkinSss = null
    }
    if (RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK in disabledNames) {
        avatarSkinSssMask?.let { retiredMaterials.add(it) }
        avatarSkinSssMask = null
    }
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
        avatarSkinSssInstances.evictAll()
        avatarSkinSssMaskInstances.evictAll()
        mirrorInstances.evictAll()
    } else {
        instances.evictOldestTo(instances.maxEntries / 2)
        litInstances.evictOldestTo(litInstances.maxEntries / 2)
        litMaskedInstances.evictOldestTo(litMaskedInstances.maxEntries / 2)
        litBlendInstances.evictOldestTo(litBlendInstances.maxEntries / 2)
        litRefractInstances.evictOldestTo(litRefractInstances.maxEntries / 2)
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
                retiredAvatarSkinSssInstances.remove(mi)
                retiredAvatarSkinSssMaskInstances.remove(mi)
                retiredUnlitInstances.remove(mi)
                retiredMirrorInstances.remove(mi)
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
                avatarSkinSssInstances.size +
                avatarSkinSssMaskInstances.size +
                mirrorInstances.size +
                retiredInstances.size +
                staticBatchLitInstances.size +
                staticBatchUnlitInstances.size +
                2,
        )
        allKnownInstances.addAll(instances.values)
        allKnownInstances.addAll(litInstances.values)
        allKnownInstances.addAll(litMaskedInstances.values)
        allKnownInstances.addAll(litBlendInstances.values)
        allKnownInstances.addAll(litRefractInstances.values)
        allKnownInstances.addAll(avatarSkinSssInstances.values)
        allKnownInstances.addAll(avatarSkinSssMaskInstances.values)
        allKnownInstances.addAll(mirrorInstances.values)
        allKnownInstances.addAll(retiredInstances)
        allKnownInstances.addAll(staticBatchLitInstances)
        allKnownInstances.addAll(staticBatchUnlitInstances)
        terrainInstance?.let { allKnownInstances.add(it) }
        unlitTerrainInstance?.let { allKnownInstances.add(it) }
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

internal fun Materials.createUnlitTerrainInstanceImpl(
    colorR: Float,
    colorG: Float,
    colorB: Float,
    colorA: Float,
    light: Lighting,
    outputLinear: Boolean,
): MaterialInstance = prim.createInstance().also { mi ->
    applyUnlitTerrainBaseParams(
        colorR = colorR,
        colorG = colorG,
        colorB = colorB,
        colorA = colorA,
        outputLinear = outputLinear,
        setFloat = { name, value -> mi.setParameter(name, value) },
        setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
        setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
        setFallbackSampler = { name -> mi.setParameter(name, white, sampler) },
    )
    mi.setDoubleSided(false)
    applyLight(mi, light)
    applyCachedWorldFog(mi)
}

internal fun Materials.registerStaticBatchUnlitInstanceImpl(mi: MaterialInstance) {
    val _ = staticBatchUnlitInstances.add(mi)
    applyLight(mi, lastLighting)
    applyCachedWorldFog(mi)
}

internal fun Materials.applyCachedWorldFog(mi: MaterialInstance) {
    UnlitAndParticleFogBindingLogic.bindCachedWorldFog(
        instance = mi,
        waterFog = fogStateCache,
        aerialFog = aerialFogStateCache,
        applyWaterFog = ::applyPrimWaterFog,
        applyAerialFog = ::applyAerialFogParams,
    )
}

internal inline fun Materials.forEachActiveLitPrimInstance(action: (MaterialInstance) -> Unit) {
    MaterialBroadcastScopeLogic.forEachActiveLitPrimTarget(
        lit = litInstances.values,
        litMasked = litMaskedInstances.values,
        litBlend = litBlendInstances.values,
        litRefract = litRefractInstances.values,
        avatarSkinSss = avatarSkinSssInstances.values,
        avatarSkinSssMask = avatarSkinSssMaskInstances.values,
        staticBatchLit = staticBatchLitInstances,
        isAlive = { safeMaterialNativeObject(it) != 0L },
        action = action,
    )
}

internal inline fun Materials.forEachActiveLitAndMaskedInstance(action: (MaterialInstance) -> Unit) {
    MaterialBroadcastScopeLogic.forEachActiveLitAndMaskedTarget(
        lit = litInstances.values,
        litMasked = litMaskedInstances.values,
        litBlend = litBlendInstances.values,
        litRefract = litRefractInstances.values,
        avatarSkinSss = avatarSkinSssInstances.values,
        avatarSkinSssMask = avatarSkinSssMaskInstances.values,
        staticBatchLit = staticBatchLitInstances,
        terrain = terrainInstance,
        isAlive = { safeMaterialNativeObject(it) != 0L },
        action = action,
    )
}

internal fun Materials.activeLitAndMaskedIterable(): Iterable<MaterialInstance> = sequence {
    yieldAll(litInstances.values)
    yieldAll(litMaskedInstances.values)
    yieldAll(litBlendInstances.values)
    yieldAll(litRefractInstances.values)
    yieldAll(avatarSkinSssInstances.values)
    yieldAll(avatarSkinSssMaskInstances.values)
    for (mi in staticBatchLitInstances) {
        if (safeMaterialNativeObject(mi) != 0L) yield(mi)
    }
    terrainInstance?.let { mi ->
        if (safeMaterialNativeObject(mi) != 0L) yield(mi)
    }
}.asIterable()

internal fun Materials.relightImpl(l: Lighting) {
    lastLighting = l
    for ((key, mi) in instances.entries) {
        if (!key.hud) applyLight(mi, l)
    }
    for (mi in staticBatchUnlitInstances) {
        if (safeMaterialNativeObject(mi) != 0L) applyLight(mi, l)
    }
    unlitTerrainInstance?.let { mi ->
        if (safeMaterialNativeObject(mi) != 0L) applyLight(mi, l)
    }
}

/**
 * The water-fog uniforms (design §6, underwater bullet; session 247,
 * E-4): pushes the per-sync fog parameters into every cached unlit-blend,
 * lit (`prim_lit.mat`, `prim_lit_mask.mat`, `prim_lit_blend.mat`), and
 * terrain (`terrain.mat`) instance — all materials that carry the
 * per-material underwater fog term. Eye position is read directly in-shader
 * via Filament's built-in `getWorldCameraPosition()`, so camera movement
 * never triggers a uniform broadcast. `WorldRenderer.syncEnvironment` calls
 * this beside [relight] when environment fog state updates; newly created
 * instances inherit the cached values immediately via [fogStateCache]. The
 * `instances` map mixes opaque (`prim`) and blend (`primBlend`) instances,
 * so only non-HUD blend instances take the fog uniforms — setting a
 * parameter a material does not declare would spam Filament's log, and
 * opaque unlit/HUD `prim.mat` carries no water fog term.
 */
internal fun Materials.applyCachedLitGlobals(
    mi: MaterialInstance,
    includeFog: Boolean,
    localProbeId: Long = 0L,
) {
    if (projectorState.hasAppliedProjector) {
        // Avoid eagerly binding currentProjectorShadowTexture here: newly created instances
        // may lie outside active projector influence spheres and must remain unbound (white,
        // uUseProjShadowMap = 0f) until scoped into the shadow pass to prevent ping-pong
        // read/write feedback loops.
        applyProjectorToInstance(
            mi = mi,
            projector = projectorState.lastAppliedProjector,
            texture = projectorState.currentProjectorTexture,
            projector1 = projectorState.lastAppliedProjector1,
            texture1 = projectorState.currentProjectorTexture1,
            applyShadow = false,
            shadowDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.NONE,
            requiresShaderSrgbDecode = projectorState.currentProjectorRequiresShaderSrgbDecode,
            requiresShaderSrgbDecode1 = projectorState.currentProjectorRequiresShaderSrgbDecode1,
        )
    }
    if (lastAmblitReady) {
        mi.setParameter("uAmblitGrey", lastAmblitGrey)
        mi.setParameter("uAmblitLightDir", lastAmblitDir[0], lastAmblitDir[1], lastAmblitDir[2])
        mi.setParameter("uAmblitWeight", lastAmblitWeight)
    }
    if (includeFog && fogStateCache.ready) {
        applyPrimWaterFog(mi, fogStateCache.color, fogStateCache.density, fogStateCache.ks, fogStateCache.waterHeight)
    }
    if (includeFog && aerialFogStateCache.ready) {
        applyAerialFogParams(mi)
    }
    if (includeFog && underwaterCausticsStateCache.strength > 0f) {
        applyUnderwaterCausticsParams(mi)
    }
    if (localProbeId != 0L && localBoxProbeBuckets.hasBoundProbe(localProbeId)) {
        applyLocalBoxProbeToInstance(
            mi,
            localBoxProbeBuckets.currentTexture(localProbeId),
            localBoxProbeBuckets.currentUniforms(localProbeId),
        )
    } else if (localProbeId == 0L && localBoxProbeState.hasBoundProbe) {
        applyLocalBoxProbeToInstance(mi, localBoxProbeState.currentTexture, localBoxProbeState.currentUniforms)
    }
    if (iblDiffuseShState.ready) {
        applyIblDiffuseShToInstance(mi)
    }
}

internal fun Materials.refogImpl(l: Lighting) {
    if (!fogStateCache.updateIfChanged(l)) {
        return
    }
    UnlitAndParticleFogBindingLogic.broadcastWaterFogToUnlitAndParticles(
        activeUnlitEntries = instances.entries,
        isHud = { it.hud },
        retiredUnlitInstances = retiredUnlitInstances,
        staticBatchUnlitInstances = staticBatchUnlitInstances,
        unlitTerrainInstance = unlitTerrainInstance,
        particleInstances = particleInstances,
        isAlive = { safeMaterialNativeObject(it) != 0L },
        applyWaterFog = { applyFogParams(it, l) },
    )
    forEachActiveLitAndMaskedInstance { mi -> applyFogParams(mi, l) }
    for (mi in mirrorInstances.values) {
        if (safeMaterialNativeObject(mi) != 0L) applyFogParams(mi, l)
    }
    // Retired instances may still be attached until native reclamation succeeds.
    UnlitAndParticleFogBindingLogic.forEachRetiredLitAndMirrorFogTarget(
        retiredLit = retiredLitIterable(),
        retiredMirror = retiredMirrorInstances,
        isAlive = { safeMaterialNativeObject(it) != 0L },
        applyFog = { applyFogParams(it, l) },
    )
}

internal fun Materials.reaerialFogImpl(plan: FilamentAerialFogPlan, activeLightDir: FloatArray) {
    if (!aerialFogStateCache.updateIfChanged(plan, activeLightDir)) {
        return
    }
    UnlitAndParticleFogBindingLogic.broadcastAerialFogToUnlitAndParticles(
        activeUnlitEntries = instances.entries,
        isHud = { it.hud },
        retiredUnlitInstances = retiredUnlitInstances,
        staticBatchUnlitInstances = staticBatchUnlitInstances,
        unlitTerrainInstance = unlitTerrainInstance,
        particleInstances = particleInstances,
        aerialFogOnlyInstances = aerialFogOnlyInstances,
        isAlive = { safeMaterialNativeObject(it) != 0L },
        applyAerialFog = ::applyAerialFogParams,
    )
    forEachActiveLitAndMaskedInstance { mi -> applyAerialFogParams(mi) }
    for (mi in mirrorInstances.values) {
        if (safeMaterialNativeObject(mi) != 0L) applyAerialFogParams(mi)
    }
    // Retired instances may still be attached until native reclamation succeeds.
    UnlitAndParticleFogBindingLogic.forEachRetiredLitAndMirrorFogTarget(
        retiredLit = retiredLitIterable(),
        retiredMirror = retiredMirrorInstances,
        isAlive = { safeMaterialNativeObject(it) != 0L },
        applyFog = ::applyAerialFogParams,
    )
}

internal fun Materials.applyNeutralAerialFogParams(mi: MaterialInstance) {
    if (!mi.material.hasParameter("uAerialFogParams")) return
    mi.setParameter("uAerialFogParams", 0f, 0f, 0f, 0f)
    mi.setParameter("uAerialFogColor", 0f, 0f, 0f)
    mi.setParameter("uAerialFogInscatterColor", 0f, 0f, 0f)
    mi.setParameter("uAerialFogLightDirPower", 0f, 0f, 1f, 1f)
}

internal fun Materials.applyAerialFogParams(mi: MaterialInstance) {
    if (!mi.material.hasParameter("uAerialFogParams")) return
    mi.setParameter(
        "uAerialFogParams",
        aerialFogStateCache.density,
        aerialFogStateCache.heightFalloff,
        aerialFogStateCache.startDistance,
        aerialFogStateCache.maxOpacity,
    )
    mi.setParameter(
        "uAerialFogColor",
        aerialFogStateCache.color[0],
        aerialFogStateCache.color[1],
        aerialFogStateCache.color[2],
    )
    mi.setParameter(
        "uAerialFogInscatterColor",
        aerialFogStateCache.inscatterColor[0],
        aerialFogStateCache.inscatterColor[1],
        aerialFogStateCache.inscatterColor[2],
    )
    mi.setParameter(
        "uAerialFogLightDirPower",
        aerialFogStateCache.lightDir[0],
        aerialFogStateCache.lightDir[1],
        aerialFogStateCache.lightDir[2],
        aerialFogStateCache.inscatterPower,
    )
}

internal fun Materials.updateUnderwaterCausticsImpl(
    strength: Float,
    timeSeconds: Float,
    colorR: Float,
    colorG: Float,
    colorB: Float,
    frozen: Boolean = false,
) {
    if (!underwaterCausticsStateCache.updateIfChanged(strength, timeSeconds, colorR, colorG, colorB, frozen)) {
        return
    }
    forEachLitPrimInstance { mi -> applyUnderwaterCausticsParams(mi) }
    for (mi in mirrorInstances.values) {
        if (safeMaterialNativeObject(mi) != 0L) applyUnderwaterCausticsParams(mi)
    }
    for (mi in retiredMirrorInstances) {
        if (safeMaterialNativeObject(mi) != 0L) applyUnderwaterCausticsParams(mi)
    }
}

internal fun Materials.applyUnderwaterCausticsParams(mi: MaterialInstance) {
    if (!hasUnderwaterCausticsParam(mi.material)) return
    val strength = underwaterCausticsStateCache.strength
    mi.setParameter("uUnderwaterCausticsStrength", strength)
    if (strength > 0f) {
        mi.setParameter("uUnderwaterCausticsTime", underwaterCausticsStateCache.timeSeconds)
        mi.setParameter(
            "uUnderwaterCausticsColor",
            underwaterCausticsStateCache.color[0],
            underwaterCausticsStateCache.color[1],
            underwaterCausticsStateCache.color[2],
        )
    }
}

internal fun Materials.applyDisplacersImpl(mi: MaterialInstance, cuts: List<WaterPrimRender.DisplacerCutGeometry>) {
    val n = minOf(cuts.size, WaterPrimRender.MAX_DISPLACERS)
    mi.setParameter("uDisplacerCount", n.toFloat())
    val rects = arrayOf("uDisplacerRect0", "uDisplacerRect1", "uDisplacerRect2", "uDisplacerRect3")
    val wakes = arrayOf("uDisplacerWake0", "uDisplacerWake1", "uDisplacerWake2", "uDisplacerWake3")
    for (i in 0 until WaterPrimRender.MAX_DISPLACERS) {
        val c = cuts.getOrNull(i)
        if (c != null && i < n) {
            mi.setParameter(rects[i], c.rect[0], c.rect[1], c.rect[2], c.rect[3])
            mi.setParameter(wakes[i], c.wakeStrength)
        } else {
            mi.setParameter(rects[i], 0f, 0f, 0f, 0f)
            mi.setParameter(wakes[i], 0f)
        }
    }
}

internal fun Materials.reprojectImpl(
    projectors: List<SpotProjector>,
    textures: List<Texture?>,
    requiresShaderSrgbDecode: List<Boolean>,
) {
    reprojectInternal(
        projector0 = projectors.getOrNull(0),
        texture0 = textures.getOrNull(0),
        requiresShaderSrgbDecode0 = requiresShaderSrgbDecode.getOrNull(0) ?: false,
        projector1 = projectors.getOrNull(1),
        texture1 = textures.getOrNull(1),
        requiresShaderSrgbDecode1 = requiresShaderSrgbDecode.getOrNull(1) ?: false,
        updateShadow = false,
        shadowTexture = null,
        lightSpaceMatrix0 = null,
        lightSpaceMatrix1 = null,
        activeSlotCount = 0,
        atlasSlotSize = projectorState.currentShadowAtlasSlotSize,
    )
}

internal fun Materials.reprojectImpl2(
    projector: SpotProjector?,
    texture: Texture?,
    requiresShaderSrgbDecode: Boolean,
) {
    reprojectInternal(
        projector0 = projector,
        texture0 = texture,
        requiresShaderSrgbDecode0 = requiresShaderSrgbDecode,
        projector1 = null,
        texture1 = null,
        requiresShaderSrgbDecode1 = false,
        updateShadow = false,
        shadowTexture = null,
        lightSpaceMatrix0 = null,
        lightSpaceMatrix1 = null,
        activeSlotCount = 0,
        atlasSlotSize = projectorState.currentShadowAtlasSlotSize,
    )
}

internal fun Materials.reprojectImpl3(
    projector: SpotProjector?,
    texture: Texture?,
    shadowTexture: Texture?,
    lightSpaceMatrix: FloatArray?,
    requiresShaderSrgbDecode: Boolean,
) {
    reprojectInternal(
        projector0 = projector,
        texture0 = texture,
        requiresShaderSrgbDecode0 = requiresShaderSrgbDecode,
        projector1 = null,
        texture1 = null,
        requiresShaderSrgbDecode1 = false,
        updateShadow = true,
        shadowTexture = shadowTexture,
        lightSpaceMatrix0 = lightSpaceMatrix,
        lightSpaceMatrix1 = null,
        activeSlotCount = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) 1 else 0,
        atlasSlotSize = projectorState.currentShadowAtlasSlotSize,
    )
}

internal fun Materials.reprojectInternal(
    projector0: SpotProjector?,
    texture0: Texture?,
    requiresShaderSrgbDecode0: Boolean = false,
    projector1: SpotProjector? = null,
    texture1: Texture? = null,
    requiresShaderSrgbDecode1: Boolean = false,
    updateShadow: Boolean,
    shadowTexture: Texture?,
    lightSpaceMatrix0: FloatArray?,
    lightSpaceMatrix1: FloatArray? = null,
    activeSlotCount: Int = 0,
    atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
) {
    val validTexture0 = validBindableTexture(texture0)
    val validTexture1 = validBindableTexture(texture1)
    val validShadow = if (updateShadow) {
        validBindableTexture(shadowTexture)
    } else {
        null
    }
    val action = projectorState.updateProjectors(
        projector0 = projector0,
        validTexture0 = validTexture0,
        requiresShaderSrgbDecode0 = requiresShaderSrgbDecode0,
        projector1 = projector1,
        validTexture1 = validTexture1,
        requiresShaderSrgbDecode1 = requiresShaderSrgbDecode1,
        updateShadow = updateShadow,
        validShadowTexture = validShadow,
        lightSpaceMatrix0 = lightSpaceMatrix0,
        lightSpaceMatrix1 = lightSpaceMatrix1,
        activeSlotCount = activeSlotCount,
        atlasSlotSize = atlasSlotSize,
        isTextureValid = { tex -> validBindableTexture(tex) != null },
    )
    when (action) {
        ProjectorUniformState.ReprojectAction.NONE -> return

        ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY -> {
            val boundProjector0 = projectorState.lastAppliedProjector
            val boundTexture0 = projectorState.currentProjectorTexture
            val boundSrgb0 = projectorState.currentProjectorRequiresShaderSrgbDecode
            val boundProjector1 = projectorState.lastAppliedProjector1
            val boundTexture1 = projectorState.currentProjectorTexture1
            val boundSrgb1 = projectorState.currentProjectorRequiresShaderSrgbDecode1
            forEachActiveLitAndMaskedInstance { mi ->
                applyProjectorToInstance(
                    mi = mi,
                    projector = boundProjector0,
                    texture = boundTexture0,
                    projector1 = boundProjector1,
                    texture1 = boundTexture1,
                    applyShadow = false,
                    requiresShaderSrgbDecode = boundSrgb0,
                    requiresShaderSrgbDecode1 = boundSrgb1,
                )
            }
        }

        ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_AND_SHADOW -> {
            val boundProjector0 = projectorState.lastAppliedProjector
            val boundTexture0 = projectorState.currentProjectorTexture
            val boundSrgb0 = projectorState.currentProjectorRequiresShaderSrgbDecode
            val boundProjector1 = projectorState.lastAppliedProjector1
            val boundTexture1 = projectorState.currentProjectorTexture1
            val boundSrgb1 = projectorState.currentProjectorRequiresShaderSrgbDecode1
            val boundShadow = projectorState.currentProjectorShadowTexture
            val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull()
            val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
            val boundSlots = projectorState.currentShadowActiveSlotCount
            val boundSlotSize = projectorState.currentShadowAtlasSlotSize
            val shadowDelta = projectorState.lastShadowDelta
            val disableShadowInline = boundShadow == null && shadowDelta.hasChanges
            if (disableShadowInline) {
                projectorShadowScope.clear()
            }
            forEachActiveLitAndMaskedInstance { mi ->
                applyProjectorToInstance(
                    mi = mi,
                    projector = boundProjector0,
                    texture = boundTexture0,
                    projector1 = boundProjector1,
                    texture1 = boundTexture1,
                    shadowTexture = null,
                    lightSpaceMatrix = null,
                    applyShadow = disableShadowInline,
                    shadowDelta = shadowDelta,
                    requiresShaderSrgbDecode = boundSrgb0,
                    requiresShaderSrgbDecode1 = boundSrgb1,
                )
            }
            if (disableShadowInline) {
                forEachRetiredLitPrimInstance { mi ->
                    if (safeMaterialNativeObject(mi) != 0L) {
                        applyProjectorShadowToInstance(
                            mi = mi,
                            shadowTexture = null,
                            lightSpaceMatrix = null,
                            delta = ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE,
                        )
                    }
                }
            }
            if (boundShadow != null && shadowDelta.hasChanges) {
                val _ = projectorShadowScope.onActiveShadowUpdated(
                    scopedActiveInstances = activeLitAndMaskedIterable(),
                    delta = shadowDelta,
                    isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                    isActivePoolInstance = ::isActiveLitPoolInstance,
                    applyShadow = { mi, instDelta ->
                        applyProjectorShadowToInstance(
                            mi = mi,
                            shadowTexture = boundShadow,
                            lightSpaceMatrix = boundMatrix0,
                            delta = instDelta,
                            lightSpaceMatrix1 = boundMatrix1,
                            activeSlotCount = boundSlots,
                            atlasSlotSize = boundSlotSize,
                        )
                    },
                    applyDisable = { mi ->
                        applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
                    },
                )
            }
        }

        ProjectorUniformState.ReprojectAction.APPLY_SHADOW_ONLY -> {
            val boundShadow = projectorState.currentProjectorShadowTexture
            val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull()
            val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
            val boundSlots = projectorState.currentShadowActiveSlotCount
            val boundSlotSize = projectorState.currentShadowAtlasSlotSize
            val shadowDelta = projectorState.lastShadowDelta
            if (!shadowDelta.hasChanges) return
            if (boundShadow == null) {
                val _ = projectorShadowScope.unbindAllIncludingRetired(
                    activeInstances = activeLitAndMaskedIterable(),
                    retiredInstances = retiredLitIterable(),
                    isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                    applyDisable = { mi ->
                        applyProjectorShadowToInstance(mi, null, null, shadowDelta)
                    },
                )
            } else {
                val _ = projectorShadowScope.onActiveShadowUpdated(
                    scopedActiveInstances = activeLitAndMaskedIterable(),
                    delta = shadowDelta,
                    isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
                    isActivePoolInstance = ::isActiveLitPoolInstance,
                    applyShadow = { mi, instDelta ->
                        applyProjectorShadowToInstance(
                            mi = mi,
                            shadowTexture = boundShadow,
                            lightSpaceMatrix = boundMatrix0,
                            delta = instDelta,
                            lightSpaceMatrix1 = boundMatrix1,
                            activeSlotCount = boundSlots,
                            atlasSlotSize = boundSlotSize,
                        )
                    },
                    applyDisable = { mi ->
                        applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
                    },
                )
            }
        }
    }
}

internal fun Materials.bindProjectorShadowMapImpl(
    shadowTexture: Texture?,
    lightSpaceMatrix: FloatArray?,
    lightSpaceMatrix1: FloatArray?,
    activeSlotCount: Int,
    atlasSlotSize: Int,
    scopedNativeHandles: Set<Long>?,
) {
    val validShadow = validBindableTexture(shadowTexture)
    val delta = projectorState.updateShadowMapDelta(
        validShadowTexture = validShadow,
        lightSpaceMatrix = lightSpaceMatrix,
        lightSpaceMatrix1 = lightSpaceMatrix1,
        activeSlotCount = activeSlotCount,
        atlasSlotSize = atlasSlotSize,
    )
    if (!delta.hasChanges) return
    val boundShadow = projectorState.currentProjectorShadowTexture
    val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull()
    val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
    val boundSlots = projectorState.currentShadowActiveSlotCount
    val boundSlotSize = projectorState.currentShadowAtlasSlotSize
    if (boundShadow == null) {
        val _ = projectorShadowScope.unbindAllIncludingRetired(
            activeInstances = activeLitAndMaskedIterable(),
            retiredInstances = retiredLitIterable(),
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyDisable = { mi ->
                applyProjectorShadowToInstance(mi, null, null, delta)
            },
        )
    } else {
        val _ = projectorShadowScope.onActiveShadowUpdated(
            scopedActiveInstances = activeLitAndMaskedIterable(),
            delta = delta,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            isActivePoolInstance = ::isActiveLitPoolInstance,
            isInScope = { mi -> scopedNativeHandles == null || safeMaterialNativeObject(mi) in scopedNativeHandles },
            applyShadow = { mi, instDelta ->
                applyProjectorShadowToInstance(
                    mi = mi,
                    shadowTexture = boundShadow,
                    lightSpaceMatrix = boundMatrix0,
                    delta = instDelta,
                    lightSpaceMatrix1 = boundMatrix1,
                    activeSlotCount = boundSlots,
                    atlasSlotSize = boundSlotSize,
                )
            },
            applyDisable = { mi ->
                applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
            },
        )
    }
}

internal fun Materials.syncScopedProjectorShadowInstancesImpl(scopedNativeHandles: Set<Long>) {
    if (!projectorState.hasBoundShadow || scopedNativeHandles.isEmpty()) return
    val boundShadow = projectorState.currentProjectorShadowTexture ?: return
    val boundMatrix0 = projectorState.boundLightSpaceMatrixOrNull() ?: return
    val boundMatrix1 = projectorState.boundLightSpaceMatrix1OrNull()
    val boundSlots = projectorState.currentShadowActiveSlotCount
    val boundSlotSize = projectorState.currentShadowAtlasSlotSize
    val _ = projectorShadowScope.syncNewlyEntered(
        scopedActiveInstances = activeLitAndMaskedIterable(),
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        isActivePoolInstance = ::isActiveLitPoolInstance,
        isInScope = { mi -> safeMaterialNativeObject(mi) in scopedNativeHandles },
        applyFullSync = { mi ->
            applyProjectorShadowToInstance(
                mi = mi,
                shadowTexture = boundShadow,
                lightSpaceMatrix = boundMatrix0,
                delta = ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC,
                lightSpaceMatrix1 = boundMatrix1,
                activeSlotCount = boundSlots,
                atlasSlotSize = boundSlotSize,
            )
        },
    )
}

internal fun Materials.applyLocalBoxProbeToInstance(
    mi: MaterialInstance,
    probeTexture: Texture?,
    uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
    delta: LocalBoxProbeBindingLogic.BoxProbeUpdateDelta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL,
) {
    val caps = localBoxProbeCapsFor(mi.material)
    LocalBoxProbeBindingLogic.applyBoxProbeParams(
        probeTexture = probeTexture,
        fallbackCubemap = whiteCubemap,
        uniforms = uniforms,
        caps = caps,
        delta = delta,
        setFloat = { name, value -> mi.setParameter(name, value) },
        setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
        setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
        setCubemap = { name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
    )
}

internal fun Materials.bindLocalBoxProbeImpl(
    probeTexture: Texture?,
    uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
) {
    if (usesLowTierLitMaterials && !localBoxProbeCapsFor(primLit).hasBoxProbeParams && primLitBlend == null && primLitBlend2Pass == null) {
        val _ = localBoxProbeState.clear()
        return
    }
    val validTex = validBindableTexture(probeTexture)
    val delta = localBoxProbeState.update(validTex, uniforms)
    if (!delta.hasChanges) return
    val boundTex = localBoxProbeState.currentTexture
    val boundUniforms = localBoxProbeState.currentUniforms
    val _ = LocalBoxProbeBindingLogic.dispatchBoxProbeUpdate(
        delta = delta,
        forEachActive = { action -> forEachActiveLitPrimInstance(action) },
        forEachRetired = { action -> forEachRetiredLitPrimInstance(action) },
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        applyToInstance = { mi -> applyLocalBoxProbeToInstance(mi, boundTex, boundUniforms, delta) },
    )
}

internal fun Materials.bindLocalBoxProbeBucketImpl(
    probeLocalId: Long,
    probeTexture: Texture?,
    uniforms: LocalBoxProbeBindingLogic.BoxProbeUniforms?,
) {
    if (probeLocalId == 0L) return
    if (usesLowTierLitMaterials && !localBoxProbeCapsFor(primLit).hasBoxProbeParams && primLitBlend == null && primLitBlend2Pass == null) {
        val _ = localBoxProbeBuckets.updateProbe(
            probeLocalId = probeLocalId,
            texture = null,
            uniforms = null,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
        )
        return
    }
    val validTex = validBindableTexture(probeTexture)
    val _ = localBoxProbeBuckets.updateProbe(
        probeLocalId = probeLocalId,
        texture = validTex,
        uniforms = uniforms,
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
    )
}

internal fun Materials.bindLocalBoxProbeBucketFromTransformImpl(
    probeLocalId: Long,
    probeTexture: Texture?,
    centerX: Float,
    centerY: Float,
    centerZ: Float,
    rotX: Float,
    rotY: Float,
    rotZ: Float,
    rotW: Float,
    halfExtentX: Float,
    halfExtentY: Float,
    halfExtentZ: Float,
    maxMipLevel: Float,
    iblIntensity: Float,
    weight: Float,
) {
    if (probeLocalId == 0L) return
    if (usesLowTierLitMaterials && !localBoxProbeCapsFor(primLit).hasBoxProbeParams && primLitBlend == null && primLitBlend2Pass == null) {
        val _ = localBoxProbeBuckets.updateProbe(
            probeLocalId = probeLocalId,
            texture = null,
            uniforms = null,
            isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
            applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
        )
        return
    }
    val validTex = validBindableTexture(probeTexture)
    val _ = localBoxProbeBuckets.updateProbeFromTransform(
        probeLocalId = probeLocalId,
        texture = validTex,
        centerX = centerX,
        centerY = centerY,
        centerZ = centerZ,
        rotX = rotX,
        rotY = rotY,
        rotZ = rotZ,
        rotW = rotW,
        halfExtentX = halfExtentX,
        halfExtentY = halfExtentY,
        halfExtentZ = halfExtentZ,
        maxMipLevel = maxMipLevel,
        iblIntensity = iblIntensity,
        weight = weight,
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        applyToInstance = { mi, tex, uni, delta -> applyLocalBoxProbeToInstance(mi, tex, uni, delta) },
    )
}

internal fun Materials.unbindLocalBoxProbeToWhiteCubemapImpl() {
    val _ = localBoxProbeState.clear()
    localBoxProbeBuckets.clearStates()
    val _ = LocalBoxProbeBindingLogic.unbindAllInstancesToFallback(
        activeInstances = sequence {
            yieldAll(litInstances.values)
            yieldAll(litMaskedInstances.values)
            yieldAll(litBlendInstances.values)
            yieldAll(litRefractInstances.values)
            yieldAll(avatarSkinSssInstances.values)
            yieldAll(avatarSkinSssMaskInstances.values)
            yieldAll(staticBatchLitInstances)
        }.asIterable(),
        retiredInstances = sequence {
            yieldAll(retiredLitInstances)
            yieldAll(retiredLitMaskedInstances)
            yieldAll(retiredLitBlendInstances)
            yieldAll(retiredLitRefractInstances)
            yieldAll(retiredAvatarSkinSssInstances)
            yieldAll(retiredAvatarSkinSssMaskInstances)
        }.asIterable(),
        fallbackCubemap = whiteCubemap,
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        capsFor = { localBoxProbeCapsFor(it.material) },
        setFloat = { mi, name, value -> mi.setParameter(name, value) },
        setCubemap = { mi, name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
    )
}

internal fun Materials.unbindLocalBoxProbeIfRetiringImpl(retiringTextures: Collection<Texture>) {
    if (retiringTextures.isEmpty()) return
    if (localBoxProbeState.referencesAny(retiringTextures)) {
        unbindLocalBoxProbeToWhiteCubemap()
        return
    }
    val _ = LocalBoxProbeBindingLogic.unbindRetiringProbeInstances(
        retiringTextures = retiringTextures,
        bucketCoordinator = localBoxProbeBuckets,
        forEachRetired = { action ->
            forEachRetiredLitPrimInstance(action)
            for (mi in staticBatchLitInstances) {
                action(mi)
            }
        },
        fallbackCubemap = whiteCubemap,
        isInstanceAlive = { safeMaterialNativeObject(it) != 0L },
        capsFor = { localBoxProbeCapsFor(it.material) },
        setFloat = { mi, name, value -> mi.setParameter(name, value) },
        setCubemap = { mi, name, tex -> mi.setParameter(name, tex, cubemapClampSampler) },
    )
}

internal fun Materials.applyProjectorShadowToInstance(
    mi: MaterialInstance,
    shadowTexture: Texture?,
    lightSpaceMatrix: FloatArray?,
    delta: ProjectorShadowBindingLogic.ShadowUpdateDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.INITIALIZE,
    lightSpaceMatrix1: FloatArray? = null,
    activeSlotCount: Int = if (shadowTexture != null && lightSpaceMatrix != null && lightSpaceMatrix.size >= 16) 1 else 0,
    atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
) {
    if (!delta.hasChanges) return
    val caps = shadowParamCapsFor(mi.material)
    ProjectorShadowBindingLogic.applyShadowParams(
        shadowTexture = shadowTexture,
        fallbackTexture = white,
        lightSpaceMatrix = lightSpaceMatrix,
        caps = caps,
        delta = delta,
        lightSpaceMatrix1 = lightSpaceMatrix1,
        activeSlotCount = activeSlotCount,
        atlasSlotSize = atlasSlotSize,
        setFloat = { name, value -> mi.setParameter(name, value) },
        setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
        setMat4 = { name, matrix -> mi.setParameter(name, MaterialInstance.FloatElement.MAT4, matrix, 0, 1) },
        setTexture = { name, tex -> mi.setParameter(name, tex, shadowMapSampler) },
    )
}

internal fun Materials.applyMirrorToInstance(
    mi: MaterialInstance,
    mirrorTexture: Texture?,
    mirrorMatrix: FloatArray?,
    strength: Float,
    maxLod: Float = 0f,
) {
    val caps = mirrorParamCapsFor(mi.material)
    val mirrorSampler = if (mirrorTexture != null && maxLod > 0f) {
        cubemapClampSampler
    } else {
        clampLinearSampler
    }
    MirrorBindingLogic.applyMirrorParams(
        mirrorTexture = mirrorTexture,
        fallbackTexture = white,
        mirrorMatrix = mirrorMatrix,
        strength = strength,
        caps = caps,
        setFloat = { name, value -> mi.setParameter(name, value) },
        setMat4 = { name, matrix -> mi.setParameter(name, MaterialInstance.FloatElement.MAT4, matrix, 0, 1) },
        setTexture = { name, tex -> mi.setParameter(name, tex, mirrorSampler) },
        maxLod = maxLod,
    )
}

internal fun Materials.applyProjectorToInstance(
    mi: MaterialInstance,
    projector: SpotProjector?,
    texture: Texture?,
    projector1: SpotProjector? = null,
    texture1: Texture? = null,
    shadowTexture: Texture? = null,
    lightSpaceMatrix: FloatArray? = null,
    lightSpaceMatrix1: FloatArray? = null,
    activeShadowSlotCount: Int = 0,
    atlasSlotSize: Int = ProjectorShadowPass.SHADOW_MAP_SIZE,
    applyShadow: Boolean = true,
    shadowDelta: ProjectorShadowBindingLogic.ShadowUpdateDelta = ProjectorShadowBindingLogic.ShadowUpdateDelta.FULL_SYNC,
    requiresShaderSrgbDecode: Boolean = false,
    requiresShaderSrgbDecode1: Boolean = false,
) {
    val mat = mi.material
    val caps = projectorParamCapsFor(mat)
    if (!caps.hasProjector) return
    if (projector == null || texture == null) {
        mi.setParameter("uUseProjector", 0f)
        if (caps.hasProjMap) {
            mi.setParameter("uProjMap", white, sampler)
        }
        if (caps.hasProjUvRect) {
            mi.setParameter("uProjUvRect0", 0f, 0f, 1f, 1f)
            mi.setParameter("uProjUvRect1", 0f, 0f, 1f, 1f)
        }
        mi.setParameter("uUseProjector1", 0f)
        if (applyShadow) {
            applyProjectorShadowToInstance(mi, null, null, shadowDelta)
        }
        return
    }
    val atlasPlan = projectorGoboAtlas.resolvePlan(
        hasProjector0 = true,
        tex0 = texture,
        srgb0 = requiresShaderSrgbDecode,
        hasProjector1 = projector1 != null && texture1 != null,
        tex1 = texture1,
        srgb1 = requiresShaderSrgbDecode1,
    )
    mi.setParameter("uUseProjector", if (caps.hasProjMap) atlasPlan.useFlag0 else 3f)
    mi.setParameter("uProjOrigin", projector.origin.x, projector.origin.y, projector.origin.z)
    mi.setParameter("uProjAxis", projector.axis.x, projector.axis.y, projector.axis.z)
    mi.setParameter("uProjRight", projector.right.x, projector.right.y, projector.right.z)
    mi.setParameter("uProjUp", projector.up.x, projector.up.y, projector.up.z)
    mi.setParameter("uProjTanHalfFov", projector.tanHalfFov)
    mi.setParameter("uProjAspect", projector.aspect)
    mi.setParameter("uProjNear", projector.near)
    mi.setParameter("uProjRange", projector.range)
    mi.setParameter("uProjFocus", projector.focus)
    mi.setParameter("uProjAmbiance", projector.ambiance)
    mi.setParameter("uProjLod", ProjectorGoboAtlas.effectiveProjLod(projector.projLod, atlasPlan.maxLodCap0))
    mi.setParameter("uProjColor", projector.colorR, projector.colorG, projector.colorB)
    mi.setParameter("uProjFalloff", projector.falloff)
    mi.setParameter("uProjSize", projector.size)
    mi.setParameter("uProjCenter", projector.center.x, projector.center.y, projector.center.z)
    if (caps.hasProjMap) {
        val projTex = atlasPlan.boundTexture ?: white
        val projSampler = if (atlasPlan.usesAtlas) cubemapClampSampler else sampler
        mi.setParameter("uProjMap", projTex, projSampler)
    }
    if (caps.hasProjUvRect) {
        val r0 = atlasPlan.uvRect0
        val r1 = atlasPlan.uvRect1
        mi.setParameter("uProjUvRect0", r0.uMin, r0.vMin, r0.uMax, r0.vMax)
        mi.setParameter("uProjUvRect1", r1.uMin, r1.vMin, r1.uMax, r1.vMax)
    }

    if (projector1 == null || texture1 == null) {
        mi.setParameter("uUseProjector1", 0f)
    } else {
        mi.setParameter("uUseProjector1", if (caps.hasProjMap) atlasPlan.useFlag1 else 3f)
        mi.setParameter("uProjOrigin1", projector1.origin.x, projector1.origin.y, projector1.origin.z)
        mi.setParameter("uProjAxis1", projector1.axis.x, projector1.axis.y, projector1.axis.z)
        mi.setParameter("uProjRight1", projector1.right.x, projector1.right.y, projector1.right.z)
        mi.setParameter("uProjUp1", projector1.up.x, projector1.up.y, projector1.up.z)
        mi.setParameter("uProjTanHalfFov1", projector1.tanHalfFov)
        mi.setParameter("uProjAspect1", projector1.aspect)
        mi.setParameter("uProjNear1", projector1.near)
        mi.setParameter("uProjRange1", projector1.range)
        mi.setParameter("uProjFocus1", projector1.focus)
        mi.setParameter("uProjAmbiance1", projector1.ambiance)
        mi.setParameter("uProjLod1", ProjectorGoboAtlas.effectiveProjLod(projector1.projLod, atlasPlan.maxLodCap1))
        mi.setParameter("uProjColor1", projector1.colorR, projector1.colorG, projector1.colorB)
        mi.setParameter("uProjFalloff1", projector1.falloff)
        mi.setParameter("uProjSize1", projector1.size)
        mi.setParameter("uProjCenter1", projector1.center.x, projector1.center.y, projector1.center.z)
    }
    if (applyShadow) {
        applyProjectorShadowToInstance(
            mi = mi,
            shadowTexture = shadowTexture,
            lightSpaceMatrix = lightSpaceMatrix,
            delta = shadowDelta,
            lightSpaceMatrix1 = lightSpaceMatrix1,
            activeSlotCount = activeShadowSlotCount,
            atlasSlotSize = atlasSlotSize,
        )
    }
}

internal fun Materials.reamblitImpl(grey: Float, lightDir: FloatArray, weight: Float) {
    if (lastAmblitReady &&
        kotlin.math.abs(lastAmblitGrey - grey) < 1e-4f &&
        kotlin.math.abs(lastAmblitDir[0] - lightDir[0]) < 1e-4f &&
        kotlin.math.abs(lastAmblitDir[1] - lightDir[1]) < 1e-4f &&
        kotlin.math.abs(lastAmblitDir[2] - lightDir[2]) < 1e-4f &&
        kotlin.math.abs(lastAmblitWeight - weight) < 1e-4f
    ) {
        return
    }
    lastAmblitReady = true
    lastAmblitGrey = grey
    lastAmblitDir[0] = lightDir[0]
    lastAmblitDir[1] = lightDir[1]
    lastAmblitDir[2] = lightDir[2]
    lastAmblitWeight = weight
    forEachActiveLitAndMaskedInstance { mi ->
        mi.setParameter("uAmblitGrey", grey)
        mi.setParameter("uAmblitLightDir", lightDir[0], lightDir[1], lightDir[2])
        mi.setParameter("uAmblitWeight", weight)
    }
}

internal fun Materials.rebindIblDiffuseShImpl(sh12: FloatArray) {
    if (!iblDiffuseShState.updateIfChanged(sh12)) return
    forEachActiveLitPrimInstance { mi ->
        if (safeMaterialNativeObject(mi) != 0L) {
            applyIblDiffuseShToInstance(mi)
        }
    }
    for (mi in mirrorInstances.values) {
        if (safeMaterialNativeObject(mi) != 0L) {
            applyIblDiffuseShToInstance(mi)
        }
    }
}

internal fun Materials.createAvatarSilhouetteInstanceImpl(
    revealHeight: Float,
    lightweightMode: Boolean,
    normalOffset: Float,
    pulsePhase: Float,
): MaterialInstance? {
    val mat = avatarSilhouette ?: return null
    val mi = mat.createInstance()
    updateAvatarSilhouetteInstance(
        mi = mi,
        revealHeight = revealHeight,
        lightweightMode = lightweightMode,
        normalOffset = normalOffset,
        pulsePhase = pulsePhase,
    )
    return mi
}

internal fun Materials.updateAvatarSilhouetteInstanceImpl(
    mi: MaterialInstance,
    revealHeight: Float,
    lightweightMode: Boolean,
    normalOffset: Float,
    pulsePhase: Float,
) {
    if (destroyed || safeMaterialNativeObject(mi) == 0L) return
    val mat = mi.material
    val caps = silhouetteParamCapsCache.getOrPut(mat) {
        AvatarSilhouetteBindingLogic.SilhouetteParamCaps.resolve { name -> mat.hasParameter(name) }
    }
    AvatarSilhouetteBindingLogic.applySilhouetteParams(
        caps = caps,
        revealHeight = revealHeight,
        lightweightMode = lightweightMode,
        normalOffset = normalOffset,
        pulsePhase = pulsePhase,
        setFloat = { name, v -> mi.setParameter(name, v) },
        setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
    )
}

internal fun Materials.destroyImpl() {
    destroyed = true
    cancelPendingWarmups()
    terrainInstance = null
    unlitTerrainInstance = null
    TextureBindingIndexLogic.clear(textureBindings, instanceTextures)
    projectorState.clear()
    projectorGoboAtlas.clear()
    projectorShadowScope.clear()
    projectorParamCapsCache.clear()
    shadowParamCapsCache.clear()
    val allInstances = Collections.newSetFromMap(IdentityHashMap<MaterialInstance, Boolean>())
    allInstances.addAll(instances.values)
    allInstances.addAll(litInstances.values)
    allInstances.addAll(litMaskedInstances.values)
    allInstances.addAll(litBlendInstances.values)
    allInstances.addAll(litRefractInstances.values)
    allInstances.addAll(avatarSkinSssInstances.values)
    allInstances.addAll(avatarSkinSssMaskInstances.values)
    allInstances.addAll(mirrorInstances.values)
    allInstances.addAll(retiredInstances)
    for (mi in allInstances) {
        if (safeMaterialNativeObject(mi) != 0L) {
            engine.destroyMaterialInstance(mi)
        }
    }
    instances.clear()
    litInstances.clear()
    litMaskedInstances.clear()
    litBlendInstances.clear()
    litRefractInstances.clear()
    avatarSkinSssInstances.clear()
    avatarSkinSssMaskInstances.clear()
    mirrorInstances.clear()
    retiredInstances.clear()
    retiredLitInstances.clear()
    retiredLitMaskedInstances.clear()
    retiredLitBlendInstances.clear()
    retiredLitRefractInstances.clear()
    retiredAvatarSkinSssInstances.clear()
    retiredAvatarSkinSssMaskInstances.clear()
    retiredUnlitInstances.clear()
    retiredMirrorInstances.clear()
    staticBatchLitInstances.clear()
    staticBatchUnlitInstances.clear()
    particleInstances.clear()
    aerialFogOnlyInstances.clear()
    localBoxProbeBuckets.clearAll()
    mirrorParamCapsCache.clear()
    underwaterCausticsCapsCache.clear()
    mirrorBindingState.clear()
    silhouetteParamCapsCache.clear()
    engine.destroyTexture(white)
    engine.destroyTexture(whiteCubemap)
    for (m in collectLoadedCoreMaterialsForDestroy(prim, primMask, primBlend, primLit, primLitMask, flat, worldCoreMaterials?.all())) {
        engine.destroyMaterial(m)
    }
    val optionalAndRetired: MutableSet<Material> = Collections.newSetFromMap(IdentityHashMap())
    primBlend2Pass?.let { optionalAndRetired.add(it) }
    primLitBlend?.let { optionalAndRetired.add(it) }
    primLitBlend2Pass?.let { optionalAndRetired.add(it) }
    primLitExt?.let { optionalAndRetired.add(it) }
    primLitExtMask?.let { optionalAndRetired.add(it) }
    primLitExtBlend?.let { optionalAndRetired.add(it) }
    primLitExtProbe?.let { optionalAndRetired.add(it) }
    primLitExtProbeMask?.let { optionalAndRetired.add(it) }
    primLitExtProbeBlend?.let { optionalAndRetired.add(it) }
    beacon?.let { optionalAndRetired.add(it) }
    auroraSky?.let { optionalAndRetired.add(it) }
    godRays?.let { optionalAndRetired.add(it) }
    weatherPrecip?.let { optionalAndRetired.add(it) }
    primMirror?.let { optionalAndRetired.add(it) }
    waterLit?.let { optionalAndRetired.add(it) }
    probeGgxPrefilter?.let { optionalAndRetired.add(it) }
    avatarSilhouette?.let { optionalAndRetired.add(it) }
    primLitRefract?.let { optionalAndRetired.add(it) }
    avatarSkinSss?.let { optionalAndRetired.add(it) }
    avatarSkinSssMask?.let { optionalAndRetired.add(it) }
    depthOnlyMaterial?.let { optionalAndRetired.add(it) }
    optionalAndRetired.addAll(instancedTintMaterials.values)
    optionalAndRetired.addAll(lazyProjectorMaterials.values)
    optionalAndRetired.addAll(retiredMaterials)
    for (mat in optionalAndRetired) {
        if (safeMaterialObjectNativeHandle(mat) != 0L) {
            engine.destroyMaterial(mat)
        }
    }
    instancedTintMaterials.clear()
    failedInstancedTintMaterials.clear()
    lazyProjectorMaterials.clear()
    failedLazyProjectorMaterials.clear()
    retiredMaterials.clear()
    primBlend2Pass = null
    primLitBlend = null
    primLitBlend2Pass = null
    primLitExt = null
    primLitExtMask = null
    primLitExtBlend = null
    primLitExtProbe = null
    primLitExtProbeMask = null
    primLitExtProbeBlend = null
    beacon = null
    auroraSky = null
    godRays = null
    weatherPrecip = null
    primMirror = null
    waterLit = null
    probeGgxPrefilter = null
    avatarSilhouette = null
    primLitRefract = null
    avatarSkinSss = null
    avatarSkinSssMask = null
    depthOnlyMaterial = null
    depthOnlyLoadFailed = false
}
