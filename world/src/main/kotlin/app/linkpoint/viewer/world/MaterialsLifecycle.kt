package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.Materials.CacheKind
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT
import app.linkpoint.viewer.world.Materials.Companion.MATERIAL_PRIM_LIT_MASK
import app.linkpoint.viewer.world.Materials.Companion.MaterialCacheCaps
import app.linkpoint.viewer.world.Materials.Companion.applyUnlitTerrainBaseParams
import app.linkpoint.viewer.world.Materials.Companion.cacheCapsFor
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture

internal fun <K : MaterialCacheKey> Materials.newMaterialCache(
    maxSize: Int,
    kind: CacheKind,
): BoundedMaterialCache<K, MaterialInstance> = BoundedMaterialCache(maxSize) { key, mi ->
    retireFromCache(kind, key, mi, alreadyRemoved = true)
}

internal fun Materials.unbindShadowOnRetiredInstance(mi: MaterialInstance) {
    projectorShadowScope.onInstanceRetired(mi)
    if (projectorState.hasBoundShadow && safeMaterialNativeObject(mi) != 0L) {
        applyProjectorShadowToInstance(mi, null, null, ProjectorShadowBindingLogic.ShadowUpdateDelta.DISABLE)
    }
}

internal fun Materials.unbindLocalBoxProbeOnRetiredInstance(mi: MaterialInstance) {
    val probeId = localBoxProbeBuckets.onInstanceRetired(mi)
    val hadBucketSh = probeId != null && localBoxProbeBuckets.hasBoundDiffuseSh(probeId)
    if ((probeId != null || localBoxProbeState.hasBoundProbe) && safeMaterialNativeObject(mi) != 0L) {
        applyLocalBoxProbeToInstance(mi, null, null, LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.UNBIND)
        if (hadBucketSh && iblDiffuseShState.ready) {
            applyIblDiffuseShToInstance(mi)
        }
    }
}

internal fun Materials.validBindableTexture(texture: Texture?): Texture? = texture?.takeIf {
    safeTextureNativeObject(it) != 0L && !isTexturePendingDestroy(it)
}

internal fun Materials.registerTerrainInstanceImpl(mi: MaterialInstance) {
    val _ = terrainInstances.add(mi)
    mi.setParameter("uUseProjector", 0f)
    mi.setParameter("uProjMap", white, sampler)
    mi.setParameter("uUseProjector1", 0f)
    applyProjectorShadowToInstance(mi, null, null)
    mi.setParameter("uAmblitGrey", 0f)
    mi.setParameter("uAmblitLightDir", 0f, 0f, 1f)
    mi.setParameter("uAmblitWeight", 0f)
    mi.setParameter("uWaterFogColor", 0f, 0f, 0f)
    mi.setParameter("uWaterFogDensity", 0f)
    mi.setParameter("uWaterFogKS", 1f)
    mi.setParameter("uWaterHeight", -1e6f)
    if (mi.material.hasParameter("uAerialFogParams")) {
        mi.setParameter("uAerialFogParams", 0f, 0f, 36f, 0f)
        mi.setParameter("uAerialFogColor", 0f, 0f, 0f)
        mi.setParameter("uAerialFogInscatterColor", 0f, 0f, 0f)
        mi.setParameter("uAerialFogLightDirPower", 0f, 0f, 1f, 6.5f)
    }
    applyCachedLitGlobals(mi, includeFog = true)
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
        setFloat2 = { name, x, y -> mi.setParameter(name, x, y) },
        setFloat3 = { name, x, y, z -> mi.setParameter(name, x, y, z) },
        setFloat4 = { name, x, y, z, w -> mi.setParameter(name, x, y, z, w) },
        setFallbackSampler = { name -> mi.setParameter(name, white, sampler) },
    )
    mi.setDoubleSided(false)
    applyLight(mi, light)
    applyCachedWorldFog(mi)
}

internal fun Materials.unregisterTerrainInstanceImpl(mi: MaterialInstance) {
    val _ = terrainInstances.remove(mi)
    projectorShadowScope.onInstanceRetired(mi)
}

internal fun Materials.retireTerrainInstanceImpl(mi: MaterialInstance) {
    unregisterTerrainInstance(mi)
    unbindShadowOnRetiredInstance(mi)
    val _ = retiredInstances.add(mi)
    val _ = retiredTerrainInstances.add(mi)
}

internal fun Materials.registerUnlitTerrainInstanceImpl(mi: MaterialInstance) {
    val _ = unlitTerrainInstances.add(mi)
    applyLight(mi, lastLighting)
    applyCachedWorldFog(mi)
}

internal fun Materials.unregisterUnlitTerrainInstanceImpl(mi: MaterialInstance) {
    val _ = unlitTerrainInstances.remove(mi)
}

internal fun Materials.retireUnlitTerrainInstanceImpl(mi: MaterialInstance) {
    unregisterUnlitTerrainInstance(mi)
    val _ = retiredInstances.add(mi)
    val _ = retiredTerrainInstances.add(mi)
}

internal fun Materials.registerParticleInstanceImpl(mi: MaterialInstance) {
    val _ = particleInstances.add(mi)
    applyCachedWorldFog(mi)
}

internal fun Materials.unregisterParticleInstanceImpl(mi: MaterialInstance) {
    val _ = particleInstances.remove(mi)
}

internal fun Materials.registerAerialFogOnlyInstanceImpl(mi: MaterialInstance) {
    val _ = aerialFogOnlyInstances.add(mi)
    applyCachedAerialFog(mi)
}

internal fun Materials.unregisterAerialFogOnlyInstanceImpl(mi: MaterialInstance) {
    val _ = aerialFogOnlyInstances.remove(mi)
}

internal fun Materials.applyCachedAerialFogImpl(mi: MaterialInstance) {
    if (aerialFogStateCache.ready) {
        applyAerialFogParams(mi)
    } else {
        applyNeutralAerialFogParams(mi)
    }
}

internal inline fun Materials.forEachRetiredLitPrimInstance(action: (MaterialInstance) -> Unit) {
    for (mi in retiredLitInstances) action(mi)
    for (mi in retiredLitMaskedInstances) action(mi)
    for (mi in retiredLitBlendInstances) action(mi)
    for (mi in retiredLitRefractInstances) action(mi)
    for (mi in retiredLitRefractThinInstances) action(mi)
    for (mi in retiredAvatarSkinSssInstances) action(mi)
    for (mi in retiredAvatarSkinSssMaskInstances) action(mi)
}

internal inline fun Materials.forEachLitPrimInstance(action: (MaterialInstance) -> Unit) {
    forEachActiveLitPrimInstance(action)
    forEachRetiredLitPrimInstance(action)
}

internal inline fun Materials.forEachLitAndMaskedInstance(action: (MaterialInstance) -> Unit) {
    forEachLitPrimInstance(action)
    for (mi in terrainInstances) {
        if (safeMaterialNativeObject(mi) != 0L) action(mi)
    }
}

internal fun Materials.retiredLitIterable(): Iterable<MaterialInstance> = sequence {
    yieldAll(retiredLitInstances)
    yieldAll(retiredLitMaskedInstances)
    yieldAll(retiredLitBlendInstances)
    yieldAll(retiredLitRefractInstances)
    yieldAll(retiredLitRefractThinInstances)
    yieldAll(retiredAvatarSkinSssInstances)
    yieldAll(retiredAvatarSkinSssMaskInstances)
}.asIterable()

internal fun Materials.isActiveLitPoolInstance(mi: MaterialInstance): Boolean = mi !in retiredLitInstances &&
    mi !in retiredLitMaskedInstances &&
    mi !in retiredLitBlendInstances &&
    mi !in retiredLitRefractInstances &&
    mi !in retiredLitRefractThinInstances &&
    mi !in retiredAvatarSkinSssInstances &&
    mi !in retiredAvatarSkinSssMaskInstances &&
    mi !in retiredInstances

internal fun Materials.faceLitImpl(
    app: FaceAppearance,
    texture: Texture?,
    pbr: ResolvedPbr?,
    khr: TextureTransform?,
    normalTexture: Texture?,
    normalKhr: TextureTransform?,
    mrTexture: Texture?,
    mrKhr: TextureTransform?,
    emissiveTexture: Texture?,
    emissiveKhr: TextureTransform?,
    emissiveMask: Boolean,
    legacyNormalUv: Boolean,
    normalMapIsRg8: Boolean,
    baseTextureRequiresShaderSrgbDecode: Boolean,
    emissiveTextureRequiresShaderSrgbDecode: Boolean,
    isolationKey: Long,
    occlusionTexture: Texture?,
    occlusionKhr: TextureTransform?,
    specularTexture: Texture?,
    specularKhr: TextureTransform?,
    specularTextureRequiresShaderSrgbDecode: Boolean,
    specularChannelMask: Float,
    clearcoatTexture: Texture?,
    clearcoatKhr: TextureTransform?,
    clearcoatChannelMask: Float,
    clearcoatNormalTexture: Texture?,
    clearcoatNormalKhr: TextureTransform?,
    clearcoatNormalMapIsRg8: Boolean,
    sheenTexture: Texture?,
    sheenKhr: TextureTransform?,
    sheenChannelMask: Float,
    sheenTextureRequiresShaderSrgbDecode: Boolean,
    anisotropyTexture: Texture?,
    anisotropyKhr: TextureTransform?,
    iridescenceKhr: TextureTransform?,
    iridescenceChannelMask: Float,
    diffuseTransmissionKhr: TextureTransform?,
    diffuseTransmissionChannelMask: Float,
    stripTint: Boolean,
    localProbeId: Long,
): MaterialInstance = resolveLitFaceInstance(
    material = primLit,
    extendedMaterial = primLitExt,
    extendedProbeMaterial = primLitExtProbe,
    instancedTintBaseName = MATERIAL_PRIM_LIT,
    cache = litInstances,
    cacheKind = CacheKind.LIT,
    app = app,
    texture = texture,
    resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR,
    khr = khr,
    normalTexture = normalTexture,
    normalKhr = normalKhr,
    mrTexture = mrTexture,
    mrKhr = mrKhr,
    emissiveTexture = emissiveTexture,
    emissiveKhr = emissiveKhr,
    emissiveMask = emissiveMask,
    legacyNormalUv = legacyNormalUv,
    normalMapIsRg8 = normalMapIsRg8,
    baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
    emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
    isolationKey = isolationKey,
    occlusionTexture = occlusionTexture,
    occlusionKhr = occlusionKhr,
    specularTexture = specularTexture,
    specularKhr = specularKhr,
    specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
    specularChannelMask = specularChannelMask,
    clearcoatTexture = clearcoatTexture,
    clearcoatKhr = clearcoatKhr,
    clearcoatChannelMask = clearcoatChannelMask,
    clearcoatNormalTexture = clearcoatNormalTexture,
    clearcoatNormalKhr = clearcoatNormalKhr,
    clearcoatNormalMapIsRg8 = clearcoatNormalMapIsRg8,
    sheenTexture = sheenTexture,
    sheenKhr = sheenKhr,
    sheenChannelMask = sheenChannelMask,
    sheenTextureRequiresShaderSrgbDecode = sheenTextureRequiresShaderSrgbDecode,
    anisotropyTexture = anisotropyTexture,
    anisotropyKhr = anisotropyKhr,
    iridescenceKhr = iridescenceKhr,
    iridescenceChannelMask = iridescenceChannelMask,
    diffuseTransmissionKhr = diffuseTransmissionKhr,
    diffuseTransmissionChannelMask = diffuseTransmissionChannelMask,
    stripTint = stripTint,
    localProbeId = localProbeId,
)

internal fun Materials.faceLitMaskedImpl(
    app: FaceAppearance,
    texture: Texture?,
    pbr: ResolvedPbr?,
    khr: TextureTransform?,
    normalTexture: Texture?,
    normalKhr: TextureTransform?,
    mrTexture: Texture?,
    mrKhr: TextureTransform?,
    emissiveTexture: Texture?,
    emissiveKhr: TextureTransform?,
    cutoff: Float,
    emissiveMask: Boolean,
    legacyNormalUv: Boolean,
    normalMapIsRg8: Boolean,
    baseTextureRequiresShaderSrgbDecode: Boolean,
    emissiveTextureRequiresShaderSrgbDecode: Boolean,
    isolationKey: Long,
    occlusionTexture: Texture?,
    occlusionKhr: TextureTransform?,
    specularTexture: Texture?,
    specularKhr: TextureTransform?,
    specularTextureRequiresShaderSrgbDecode: Boolean,
    specularChannelMask: Float,
    clearcoatTexture: Texture?,
    clearcoatKhr: TextureTransform?,
    clearcoatChannelMask: Float,
    clearcoatNormalTexture: Texture?,
    clearcoatNormalKhr: TextureTransform?,
    clearcoatNormalMapIsRg8: Boolean,
    sheenTexture: Texture?,
    sheenKhr: TextureTransform?,
    sheenChannelMask: Float,
    sheenTextureRequiresShaderSrgbDecode: Boolean,
    anisotropyTexture: Texture?,
    anisotropyKhr: TextureTransform?,
    iridescenceKhr: TextureTransform?,
    iridescenceChannelMask: Float,
    diffuseTransmissionKhr: TextureTransform?,
    diffuseTransmissionChannelMask: Float,
    stripTint: Boolean,
    localProbeId: Long,
): MaterialInstance = resolveLitFaceInstance(
    material = primLitMask,
    extendedMaterial = primLitExtMask,
    extendedProbeMaterial = primLitExtProbeMask,
    instancedTintBaseName = MATERIAL_PRIM_LIT_MASK,
    cache = litMaskedInstances,
    cacheKind = CacheKind.LIT_MASKED,
    app = app,
    texture = texture,
    resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR,
    khr = khr,
    normalTexture = normalTexture,
    normalKhr = normalKhr,
    mrTexture = mrTexture,
    mrKhr = mrKhr,
    emissiveTexture = emissiveTexture,
    emissiveKhr = emissiveKhr,
    emissiveMask = emissiveMask,
    legacyNormalUv = legacyNormalUv,
    normalMapIsRg8 = normalMapIsRg8,
    baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
    emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
    isolationKey = isolationKey,
    occlusionTexture = occlusionTexture,
    occlusionKhr = occlusionKhr,
    specularTexture = specularTexture,
    specularKhr = specularKhr,
    specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
    specularChannelMask = specularChannelMask,
    clearcoatTexture = clearcoatTexture,
    clearcoatKhr = clearcoatKhr,
    clearcoatChannelMask = clearcoatChannelMask,
    clearcoatNormalTexture = clearcoatNormalTexture,
    clearcoatNormalKhr = clearcoatNormalKhr,
    clearcoatNormalMapIsRg8 = clearcoatNormalMapIsRg8,
    sheenTexture = sheenTexture,
    sheenKhr = sheenKhr,
    sheenChannelMask = sheenChannelMask,
    sheenTextureRequiresShaderSrgbDecode = sheenTextureRequiresShaderSrgbDecode,
    anisotropyTexture = anisotropyTexture,
    anisotropyKhr = anisotropyKhr,
    iridescenceKhr = iridescenceKhr,
    iridescenceChannelMask = iridescenceChannelMask,
    diffuseTransmissionKhr = diffuseTransmissionKhr,
    diffuseTransmissionChannelMask = diffuseTransmissionChannelMask,
    cutoff = cutoff,
    stripTint = stripTint,
    localProbeId = localProbeId,
)

internal fun Materials.createBeaconInstanceImpl(r: Float, g: Float, b: Float, a: Float): MaterialInstance? {
    val mat = beacon ?: return null
    val linearColor = LitMaterial.resolveBeaconColor(r, g, b, a)
    return mat.createInstance().apply {
        setParameter("beamColor", linearColor[0], linearColor[1], linearColor[2], linearColor[3])
        setParameter("timeSeconds", 0f)
    }
}

internal fun cacheCapsForImpl(deviceTier: DeviceTier): MaterialCacheCaps {
    val policy = RenderTierPolicy.forTier(deviceTier)
    return MaterialCacheCaps(
        maxUnlit = policy.maxUnlitMaterialInstances,
        maxLit = policy.maxLitMaterialInstances,
        maxLitMasked = policy.maxLitMaskedMaterialInstances,
        maxLitBlend = policy.maxLitBlendMaterialInstances,
        maxMirror = policy.maxMirrorMaterialInstances,
        maxLitRefract = policy.maxLitRefractMaterialInstances,
        maxAvatarSkinSss = policy.maxAvatarSkinSssMaterialInstances,
        maxAvatarSkinSssMask = policy.maxAvatarSkinSssMaskMaterialInstances,
    )
}

internal fun clampCacheCapsImpl(
    deviceTier: DeviceTier,
    maxUnlit: Int,
    maxLit: Int,
    maxLitMasked: Int,
    maxLitBlend: Int,
    maxMirror: Int,
    maxLitRefract: Int,
    maxAvatarSkinSss: Int,
    maxAvatarSkinSssMask: Int,
): MaterialCacheCaps {
    val tierCaps = cacheCapsFor(deviceTier)
    return MaterialCacheCaps(
        maxUnlit = minOf(maxUnlit, tierCaps.maxUnlit),
        maxLit = minOf(maxLit, tierCaps.maxLit),
        maxLitMasked = minOf(maxLitMasked, tierCaps.maxLitMasked),
        maxLitBlend = minOf(maxLitBlend, tierCaps.maxLitBlend),
        maxMirror = minOf(maxMirror, tierCaps.maxMirror),
        maxLitRefract = minOf(maxLitRefract, tierCaps.maxLitRefract),
        maxAvatarSkinSss = minOf(maxAvatarSkinSss, tierCaps.maxAvatarSkinSss),
        maxAvatarSkinSssMask = minOf(maxAvatarSkinSssMask, tierCaps.maxAvatarSkinSssMask),
    )
}

internal fun applyUnlitTerrainBaseParamsImpl(
    colorR: Float,
    colorG: Float,
    colorB: Float,
    colorA: Float,
    outputLinear: Boolean,
    setFloat: (String, Float) -> Unit,
    setFloat2: (String, Float, Float) -> Unit,
    setFloat3: (String, Float, Float, Float) -> Unit,
    setFloat4: (String, Float, Float, Float, Float) -> Unit,
    setFallbackSampler: (String) -> Unit,
) {
    setFloat4("uColor", colorR, colorG, colorB, colorA)
    setFloat4("uBaseColorFactor", 1f, 1f, 1f, 1f)
    setFloat("uGlow", 0f)
    setFloat("uFullbright", 0f)
    setFloat("uUseTexture", 0f)
    setFloat4("uUvXform", 1f, 1f, 0f, 0f)
    setFloat2("uRotation", 1f, 0f)
    setFloat4("uKhrXform", 0f, 0f, 1f, 1f)
    setFloat2("uKhrRotation", 1f, 0f)
    setFloat("uOutputLinear", if (outputLinear) 1f else 0f)
    setFallbackSampler("uTexture")
    setFloat3("uEmissive", 0f, 0f, 0f)
    setFloat("uUseEmissiveMap", 0f)
    setFloat4("uKhrEmissiveXform", 0f, 0f, 1f, 1f)
    setFloat2("uKhrEmissiveRotation", 1f, 0f)
    setFallbackSampler("uEmissiveMap")
}

internal fun <T> buildLitBlendUnlitFallbackArgsImpl(
    app: FaceAppearance,
    texture: T?,
    light: Lighting,
    pbr: ResolvedPbr?,
    isolationKey: Long,
    khr: TextureTransform?,
    baseTextureRequiresShaderSrgbDecode: Boolean,
    allowTwoPassBlend: Boolean,
    emissiveTexture: T?,
    emissiveKhr: TextureTransform?,
    emissiveTextureRequiresShaderSrgbDecode: Boolean,
): Materials.Companion.LitBlendUnlitFallbackArgs<T> {
    val resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR
    return Materials.Companion.LitBlendUnlitFallbackArgs(
        app = app,
        texture = texture,
        blend = true,
        light = light,
        doubleSided = resolved.doubleSided,
        isolationKey = isolationKey,
        outputLinear = true,
        hud = false,
        pbr = resolved,
        khr = khr,
        masked = false,
        baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
        allowTwoPassBlend = allowTwoPassBlend,
        emissiveTexture = emissiveTexture,
        emissiveKhr = emissiveKhr,
        emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
    )
}
