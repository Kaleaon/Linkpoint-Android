package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentAerialFogPlan
import app.linkpoint.core.scene.WaterPrimRender
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance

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
        litRefractThin = litRefractThinInstances.values,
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
        litRefractThin = litRefractThinInstances.values,
        avatarSkinSss = avatarSkinSssInstances.values,
        avatarSkinSssMask = avatarSkinSssMaskInstances.values,
        staticBatchLit = staticBatchLitInstances,
        terrain = terrainInstances,
        isAlive = { safeMaterialNativeObject(it) != 0L },
        action = action,
    )
}

internal fun Materials.activeLitAndMaskedIterable(): Iterable<MaterialInstance> = sequence {
    yieldAll(litInstances.values)
    yieldAll(litMaskedInstances.values)
    yieldAll(litBlendInstances.values)
    yieldAll(litRefractInstances.values)
    yieldAll(litRefractThinInstances.values)
    yieldAll(avatarSkinSssInstances.values)
    yieldAll(avatarSkinSssMaskInstances.values)
    for (mi in staticBatchLitInstances) {
        if (safeMaterialNativeObject(mi) != 0L) yield(mi)
    }
    for (mi in terrainInstances) {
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
    for (mi in unlitTerrainInstances) {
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
    val bucketDiffuseSh = if (localProbeId != 0L && localBoxProbeBuckets.hasBoundProbe(localProbeId)) {
        applyLocalBoxProbeToInstance(
            mi,
            localBoxProbeBuckets.currentTexture(localProbeId),
            localBoxProbeBuckets.currentUniforms(localProbeId),
        )
        localBoxProbeBuckets.currentDiffuseSh(localProbeId)
    } else {
        if (localProbeId == 0L && localBoxProbeState.hasBoundProbe) {
            applyLocalBoxProbeToInstance(mi, localBoxProbeState.currentTexture, localBoxProbeState.currentUniforms)
        }
        null
    }
    val initialDiffuseSh = IblDiffuseShBindingLogic.resolveInitialDiffuseSh(
        localProbeId = localProbeId,
        bucketDiffuseSh = bucketDiffuseSh,
        globalState = iblDiffuseShState,
    )
    if (initialDiffuseSh != null) {
        applyIblDiffuseShToInstance(mi, initialDiffuseSh)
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
        unlitTerrainInstances = unlitTerrainInstances,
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
        unlitTerrainInstances = unlitTerrainInstances,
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
internal fun Materials.applyFogParams(mi: MaterialInstance, l: Lighting) {
    applyPrimWaterFog(mi, fogStateCache.color, l.fogDensity, l.fogKS, l.waterHeight)
}

internal fun Materials.hasUnderwaterCausticsParam(mat: Material): Boolean = resolveUnderwaterCausticsSupport(underwaterCausticsCapsCache, mat) { name -> mat.hasParameter(name) }
