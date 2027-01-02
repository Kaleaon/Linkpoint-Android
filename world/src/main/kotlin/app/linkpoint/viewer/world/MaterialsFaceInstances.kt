package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.Materials.CacheKind
import app.linkpoint.viewer.world.Materials.Companion.DEFAULT_SKIN_SUBSURFACE_COLOR_B
import app.linkpoint.viewer.world.Materials.Companion.DEFAULT_SKIN_SUBSURFACE_COLOR_G
import app.linkpoint.viewer.world.Materials.Companion.DEFAULT_SKIN_SUBSURFACE_COLOR_R
import app.linkpoint.viewer.world.Materials.Companion.DEFAULT_SKIN_SUBSURFACE_POWER
import app.linkpoint.viewer.world.Materials.Companion.DEFAULT_SKIN_SUBSURFACE_THICKNESS
import app.linkpoint.viewer.world.Materials.Companion.HUD_NEUTRAL_LIGHTING
import app.linkpoint.viewer.world.Materials.Companion.HUD_NO_FOG_COLOR
import app.linkpoint.viewer.world.Materials.Companion.NO_WATER_FOG_HEIGHT
import app.linkpoint.viewer.world.Materials.Companion.buildLitBlendUnlitFallbackArgs
import app.linkpoint.viewer.world.Materials.Companion.resolveUnlitFullbright
import app.linkpoint.viewer.world.Materials.Companion.shouldUsePlanarMirror
import app.linkpoint.viewer.world.shared.ClearcoatIridescenceChannelMask
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture

/**
 * Computes `(cos(radians), sin(radians))` for a Filament `float2` UV rotation uniform, using a
 * `(1f, 0f)` fast path when `radians == 0f` to avoid trig work on unrotated faces.
 */
internal inline fun bindUvRotation(
    name: String,
    radians: Float,
    setFloat2: (String, Float, Float) -> Unit,
) {
    if (radians == 0f) {
        setFloat2(name, 1f, 0f)
    } else {
        val angle = radians.toDouble()
        setFloat2(name, kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
    }
}

internal fun MaterialInstance.setUvRotationParameter(name: String, radians: Float) {
    bindUvRotation(name, radians) { uniformName, cosVal, sinVal ->
        setParameter(uniformName, cosVal, sinVal)
    }
}

internal fun Materials.ensureInstancedTintMaterial(assetName: String): Material? {
    if (destroyed) return null
    instancedTintMaterials[assetName]?.let { return it }
    if (assetName in failedInstancedTintMaterials) return null
    val loaded = MobileMaterialCompiler.loadOrCompile(
        engine = engine,
        context = context,
        name = assetName,
        targetApi = targetApi,
    )
    if (loaded != null) {
        instancedTintMaterials[assetName] = loaded
    } else {
        val _ = failedInstancedTintMaterials.add(assetName)
    }
    return loaded
}

internal fun Materials.retireInstancedTintMaterial(assetName: String) {
    instancedTintMaterials.remove(assetName)?.let { mat ->
        val _ = retiredMaterials.add(mat)
    }
    val _ = failedInstancedTintMaterials.remove(assetName)
}

internal fun Materials.getOrLoadDepthOnlyInstanceImpl(): MaterialInstance? {
    if (destroyed) return null
    depthOnlyMaterial?.let { mat ->
        return if (safeMaterialObjectNativeHandle(mat) != 0L) mat.defaultInstance else null
    }
    if (depthOnlyLoadFailed) return null
    val loaded = runCatching {
        MobileMaterialCompiler.loadOrCompile(
            engine = engine,
            context = context,
            name = Materials.MATERIAL_DEPTH_ONLY,
            targetApi = targetApi,
        )
    }.getOrNull()
    if (loaded != null) {
        depthOnlyMaterial = loaded
        return loaded.defaultInstance
    }
    depthOnlyLoadFailed = true
    return null
}

internal fun Materials.faceImpl(
    app: FaceAppearance,
    texture: Texture?,
    blend: Boolean,
    light: Lighting,
    doubleSided: Boolean,
    isolationKey: Long,
    outputLinear: Boolean,
    hud: Boolean,
    pbr: ResolvedPbr?,
    khr: TextureTransform?,
    masked: Boolean,
    cutoff: Float,
    baseTextureRequiresShaderSrgbDecode: Boolean,
    allowTwoPassBlend: Boolean,
    emissiveTexture: Texture?,
    emissiveKhr: TextureTransform?,
    emissiveTextureRequiresShaderSrgbDecode: Boolean,
    stripTint: Boolean,
): MaterialInstance {
    val validTex = validBindableTexture(texture)
    val baseNeedsSrgbDecode = validTex != null && baseTextureRequiresShaderSrgbDecode
    val validEmissive = validBindableTexture(emissiveTexture)
    val emissiveNeedsSrgbDecode = validEmissive != null && emissiveTextureRequiresShaderSrgbDecode
    val k = khr ?: TextureTransform()
    val ke = emissiveKhr ?: TextureTransform()
    val twoPassMaterial = primBlend2Pass
    val useTwoPass = blend && !masked && !hud && doubleSided && allowTwoPassBlend && twoPassMaterial != null
    val standardMaterial = when {
        masked -> primMask
        useTwoPass -> twoPassMaterial
        blend -> primBlend
        else -> prim
    }
    val instancedBaseName = when {
        masked -> "prim_mask"
        useTwoPass || blend -> null
        else -> "prim"
    }
    val instancedMaterial = if (stripTint && !hud && instancedBaseName != null) {
        Materials.resolveInstancedTintMaterialName(instancedBaseName, activeDeviceTier)?.let { ensureInstancedTintMaterial(it) }
    } else {
        null
    }
    val useInstancedTint = instancedMaterial != null
    val effectiveStripTint = stripTint && useInstancedTint
    val baseMaterial = instancedMaterial ?: standardMaterial
    val key = UnlitMaterialKey.of(
        app = app,
        textureNative = safeTextureNativeObject(validTex),
        blend = blend,
        doubleSided = doubleSided,
        twoPassBlend = useTwoPass,
        outputLinear = outputLinear,
        hud = hud,
        isolationKey = isolationKey,
        pbr = pbr,
        khrBase = k,
        masked = masked,
        cutoff = cutoff,
        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        emissiveTextureNative = safeTextureNativeObject(validEmissive),
        khrEmissive = ke,
        emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
        stripTint = effectiveStripTint,
        instancedTint = useInstancedTint,
    )
    return instances.getOrPut(key) {
        baseMaterial.createInstance().also { mi ->
            mi.setParameter("uColor", key.colorR, key.colorG, key.colorB, key.colorA)
            mi.setParameter(
                "uBaseColorFactor",
                key.baseColorR,
                key.baseColorG,
                key.baseColorB,
                key.baseColorA,
            )
            mi.setParameter("uGlow", app.glow)
            mi.setParameter("uFullbright", resolveUnlitFullbright(hud = hud, fullbright = app.fullbright, unlit = pbr?.unlit == true))
            mi.setParameter(
                "uUseTexture",
                TextureRebindLogic.resolveLitColorUseFlag(
                    hasTexture = validTex != null,
                    requiresShaderSrgbDecode = baseNeedsSrgbDecode,
                ),
            )
            mi.setParameter("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
            mi.setUvRotationParameter("uRotation", app.rotation)
            mi.setParameter("uKhrXform", k.offsetU, k.offsetV, k.scaleU, k.scaleV)
            mi.setUvRotationParameter("uKhrRotation", k.rotation)
            mi.setParameter("uOutputLinear", if (outputLinear) 1f else 0f)
            mi.setParameter("uTexture", validTex ?: white, sampler)
            mi.setParameter("uEmissive", key.emissiveR, key.emissiveG, key.emissiveB)
            mi.setParameter(
                "uUseEmissiveMap",
                TextureRebindLogic.resolveLitColorUseFlag(
                    hasTexture = validEmissive != null,
                    requiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
                ),
            )
            mi.setParameter("uKhrEmissiveXform", ke.offsetU, ke.offsetV, ke.scaleU, ke.scaleV)
            mi.setUvRotationParameter("uKhrEmissiveRotation", ke.rotation)
            mi.setParameter("uEmissiveMap", validEmissive ?: white, sampler)
            if (!useTwoPass) {
                mi.setDoubleSided(doubleSided)
            }
            if (masked) {
                mi.setMaskThreshold(cutoff)
            }
            trackTextureBinding(validTex, mi, CacheKind.UNLIT, key, "uTexture", "uUseTexture")
            trackTextureBinding(validEmissive, mi, CacheKind.UNLIT, key, "uEmissiveMap", "uUseEmissiveMap")
            applyLight(mi, if (hud) HUD_NEUTRAL_LIGHTING else light)
            if (hud) {
                applyPrimWaterFog(mi, HUD_NO_FOG_COLOR, 0f, 1f, NO_WATER_FOG_HEIGHT)
                applyNeutralAerialFogParams(mi)
            } else {
                applyCachedWorldFog(mi)
            }
        }
    }
}

internal fun Materials.faceLitBlendImpl(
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
    allowTwoPassBlend: Boolean,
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
): MaterialInstance {
    val resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR
    val twoPassMaterial = primLitBlend2Pass
    val singlePassMaterial = primLitBlend
    val useTwoPass = resolved.doubleSided && allowTwoPassBlend && twoPassMaterial != null
    val baseMaterial = if (useTwoPass) twoPassMaterial else singlePassMaterial
    if (baseMaterial == null) {
        val fallback = buildLitBlendUnlitFallbackArgs(
            app = app,
            texture = texture,
            light = lastLighting,
            pbr = resolved,
            isolationKey = isolationKey,
            khr = khr,
            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
            allowTwoPassBlend = allowTwoPassBlend,
            emissiveTexture = emissiveTexture,
            emissiveKhr = emissiveKhr,
            emissiveTextureRequiresShaderSrgbDecode = emissiveTextureRequiresShaderSrgbDecode,
        )
        return face(
            app = fallback.app,
            texture = fallback.texture,
            blend = fallback.blend,
            light = fallback.light,
            doubleSided = fallback.doubleSided,
            isolationKey = fallback.isolationKey,
            outputLinear = fallback.outputLinear,
            hud = fallback.hud,
            pbr = fallback.pbr,
            khr = fallback.khr,
            masked = fallback.masked,
            baseTextureRequiresShaderSrgbDecode = fallback.baseTextureRequiresShaderSrgbDecode,
            allowTwoPassBlend = fallback.allowTwoPassBlend,
            emissiveTexture = fallback.emissiveTexture,
            emissiveKhr = fallback.emissiveKhr,
            emissiveTextureRequiresShaderSrgbDecode = fallback.emissiveTextureRequiresShaderSrgbDecode,
            stripTint = stripTint,
        )
    }
    return resolveLitFaceInstance(
        material = baseMaterial,
        extendedMaterial = if (useTwoPass) (primLitExtBlend2Pass ?: primLitExtBlend) else primLitExtBlend,
        extendedProbeMaterial = if (useTwoPass) (primLitExtProbeBlend2Pass ?: primLitExtProbeBlend) else primLitExtProbeBlend,
        instancedTintBaseName = null,
        cache = litBlendInstances,
        cacheKind = CacheKind.LIT_BLEND,
        app = app,
        texture = texture,
        resolved = resolved,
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
        useTwoPass = useTwoPass,
        stripTint = stripTint,
        localProbeId = localProbeId,
    )
}

internal fun Materials.faceLitRefractImpl(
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
    allowTwoPassBlend: Boolean,
    specularTexture: Texture?,
    specularKhr: TextureTransform?,
    specularTextureRequiresShaderSrgbDecode: Boolean,
    specularChannelMask: Float,
    localProbeId: Long,
    transmissionThicknessTexture: Texture?,
    transmissionKhr: TextureTransform?,
    thicknessKhr: TextureTransform?,
    transmissionThicknessChannelMask: Float,
): MaterialInstance = faceLitRefractInternal(
    thin = false,
    app = app,
    texture = texture,
    pbr = pbr,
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
    allowTwoPassBlend = allowTwoPassBlend,
    specularTexture = specularTexture,
    specularKhr = specularKhr,
    specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
    specularChannelMask = specularChannelMask,
    localProbeId = localProbeId,
    transmissionThicknessTexture = transmissionThicknessTexture,
    transmissionKhr = transmissionKhr,
    thicknessKhr = thicknessKhr,
    transmissionThicknessChannelMask = transmissionThicknessChannelMask,
)

/**
 * A shared thin-walled refractive lit material instance backed by `prim_lit_refract_thin.filamat`
 * for zero-thickness transmissive glTF 2.0 PBR faces (`KHR_materials_transmission` with
 * `thicknessFactor <= 0`). Falls back cleanly to [Materials.faceLitBlend] when `prim_lit_refract_thin`
 * is disabled or not yet attached.
 */
fun Materials.faceLitRefractThin(
    app: FaceAppearance,
    texture: Texture?,
    pbr: ResolvedPbr? = null,
    khr: TextureTransform? = null,
    normalTexture: Texture? = null,
    normalKhr: TextureTransform? = null,
    mrTexture: Texture? = null,
    mrKhr: TextureTransform? = null,
    emissiveTexture: Texture? = null,
    emissiveKhr: TextureTransform? = null,
    emissiveMask: Boolean = false,
    legacyNormalUv: Boolean = false,
    normalMapIsRg8: Boolean = false,
    baseTextureRequiresShaderSrgbDecode: Boolean = false,
    emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
    isolationKey: Long = 0L,
    occlusionTexture: Texture? = null,
    occlusionKhr: TextureTransform? = null,
    allowTwoPassBlend: Boolean = true,
    specularTexture: Texture? = null,
    specularKhr: TextureTransform? = null,
    specularTextureRequiresShaderSrgbDecode: Boolean = false,
    specularChannelMask: Float = 0f,
    localProbeId: Long = 0L,
    transmissionThicknessTexture: Texture? = null,
    transmissionKhr: TextureTransform? = null,
    thicknessKhr: TextureTransform? = null,
    transmissionThicknessChannelMask: Float = 0f,
): MaterialInstance = faceLitRefractInternal(
    thin = true,
    app = app,
    texture = texture,
    pbr = pbr,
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
    allowTwoPassBlend = allowTwoPassBlend,
    specularTexture = specularTexture,
    specularKhr = specularKhr,
    specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
    specularChannelMask = specularChannelMask,
    localProbeId = localProbeId,
    transmissionThicknessTexture = transmissionThicknessTexture,
    transmissionKhr = transmissionKhr,
    thicknessKhr = thicknessKhr,
    transmissionThicknessChannelMask = transmissionThicknessChannelMask,
)

private fun Materials.faceLitRefractInternal(
    thin: Boolean,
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
    allowTwoPassBlend: Boolean,
    specularTexture: Texture?,
    specularKhr: TextureTransform?,
    specularTextureRequiresShaderSrgbDecode: Boolean,
    specularChannelMask: Float,
    localProbeId: Long,
    transmissionThicknessTexture: Texture?,
    transmissionKhr: TextureTransform?,
    thicknessKhr: TextureTransform?,
    transmissionThicknessChannelMask: Float,
): MaterialInstance {
    val resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR
    val refractRouting = resolveRefractRouting(
        thin = thin,
        supportsFeatureLevel2 = supportsFeatureLevel2(),
        localProbeId = localProbeId,
        resolveFl2Material = { isThin -> resolveRefractFl2Material(isThin) },
        fl1Material = if (thin) primLitRefractThin else primLitRefract,
    )
    val refractMaterial = refractRouting.selectedMaterial
    if (refractMaterial == null) {
        return faceLitBlend(
            app = app,
            texture = texture,
            pbr = resolved,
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
            allowTwoPassBlend = allowTwoPassBlend,
            specularTexture = specularTexture,
            specularKhr = specularKhr,
            specularTextureRequiresShaderSrgbDecode = specularTextureRequiresShaderSrgbDecode,
            specularChannelMask = specularChannelMask,
            localProbeId = localProbeId,
        )
    }
    return resolveLitFaceInstance(
        material = refractMaterial,
        cache = if (thin) litRefractThinInstances else litRefractInstances,
        cacheKind = if (thin) CacheKind.LIT_REFRACT_THIN else CacheKind.LIT_REFRACT,
        app = app,
        texture = texture,
        resolved = resolved,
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
        localProbeId = refractRouting.effectiveLocalProbeId,
        transmissionThicknessTexture = transmissionThicknessTexture,
        transmissionKhr = transmissionKhr,
        thicknessKhr = thicknessKhr,
        transmissionThicknessChannelMask = transmissionThicknessChannelMask,
        useRefractFl2 = refractRouting.useRefractFl2,
    )
}

internal fun Materials.faceAvatarSkinSubsurfaceImpl(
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
    localProbeId: Long,
): MaterialInstance {
    val resolved = pbr ?: LitMaterial.AVATAR_SKIN_PBR
    val sssMaterial = avatarSkinSss
    if (sssMaterial == null) {
        return faceLit(
            app = app,
            texture = texture,
            pbr = resolved,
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
            localProbeId = localProbeId,
        )
    }
    return resolveLitFaceInstance(
        material = sssMaterial,
        cache = avatarSkinSssInstances,
        cacheKind = CacheKind.AVATAR_SKIN_SSS,
        app = app,
        texture = texture,
        resolved = resolved,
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
        localProbeId = localProbeId,
    )
}

internal fun Materials.faceAvatarSkinSubsurfaceMaskedImpl(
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
    localProbeId: Long,
): MaterialInstance {
    val resolved = pbr ?: LitMaterial.AVATAR_SKIN_PBR
    val sssMaskMaterial = avatarSkinSssMask
    if (sssMaskMaterial == null) {
        return faceLitMasked(
            app = app,
            texture = texture,
            pbr = resolved,
            khr = khr,
            normalTexture = normalTexture,
            normalKhr = normalKhr,
            mrTexture = mrTexture,
            mrKhr = mrKhr,
            emissiveTexture = emissiveTexture,
            emissiveKhr = emissiveKhr,
            cutoff = cutoff,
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
            localProbeId = localProbeId,
        )
    }
    return resolveLitFaceInstance(
        material = sssMaskMaterial,
        cache = avatarSkinSssMaskInstances,
        cacheKind = CacheKind.AVATAR_SKIN_SSS_MASK,
        app = app,
        texture = texture,
        resolved = resolved,
        khr = khr,
        normalTexture = normalTexture,
        normalKhr = normalKhr,
        mrTexture = mrTexture,
        mrKhr = mrKhr,
        emissiveTexture = emissiveTexture,
        emissiveKhr = emissiveKhr,
        cutoff = cutoff,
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
        localProbeId = localProbeId,
    )
}

internal fun Materials.resolveLitFaceInstance(
    material: Material,
    extendedMaterial: Material? = null,
    extendedProbeMaterial: Material? = null,
    instancedTintBaseName: String? = null,
    cache: BoundedMaterialCache<LitMaterialKey, MaterialInstance>,
    cacheKind: CacheKind,
    app: FaceAppearance,
    texture: Texture?,
    resolved: ResolvedPbr,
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
    specularTexture: Texture? = null,
    specularKhr: TextureTransform? = null,
    specularTextureRequiresShaderSrgbDecode: Boolean = false,
    specularChannelMask: Float = 0f,
    clearcoatTexture: Texture? = null,
    clearcoatKhr: TextureTransform? = null,
    clearcoatChannelMask: Float = 0f,
    clearcoatNormalTexture: Texture? = null,
    clearcoatNormalKhr: TextureTransform? = null,
    clearcoatNormalMapIsRg8: Boolean = false,
    sheenTexture: Texture? = null,
    sheenKhr: TextureTransform? = null,
    sheenChannelMask: Float = 0f,
    sheenTextureRequiresShaderSrgbDecode: Boolean = false,
    anisotropyTexture: Texture? = null,
    anisotropyKhr: TextureTransform? = null,
    iridescenceKhr: TextureTransform? = null,
    iridescenceChannelMask: Float = 0f,
    diffuseTransmissionKhr: TextureTransform? = null,
    diffuseTransmissionChannelMask: Float = 0f,
    transmissionThicknessTexture: Texture? = null,
    transmissionKhr: TextureTransform? = null,
    thicknessKhr: TextureTransform? = null,
    transmissionThicknessChannelMask: Float = 0f,
    useRefractFl2: Boolean = false,
    cutoff: Float = 0f,
    useTwoPass: Boolean = false,
    stripTint: Boolean = false,
    localProbeId: Long = 0L,
): MaterialInstance {
    val validTex = validBindableTexture(texture)
    val validNormal = validBindableTexture(normalTexture)
    val validMr = validBindableTexture(mrTexture)
    val validOcclusion = validBindableTexture(occlusionTexture)
    val validEmissive = validBindableTexture(emissiveTexture)
    val validSpecular = validBindableTexture(specularTexture)
    val validClearcoat = validBindableTexture(clearcoatTexture)
    val validClearcoatNormal = validBindableTexture(clearcoatNormalTexture)
    val validSheen = validBindableTexture(sheenTexture)
    val validAnisotropy = validBindableTexture(anisotropyTexture)
    val validTransmissionThickness = validBindableTexture(transmissionThicknessTexture)
    val wantsExtendedPbr = resolved.legacySpecular == null && (
        validClearcoat != null ||
            validClearcoatNormal != null ||
            validSheen != null ||
            validAnisotropy != null
        )
    val extRouting = resolveExtendedPbrRouting(
        wantsExtendedPbr = wantsExtendedPbr,
        supportsFeatureLevel2 = supportsFeatureLevel2(),
        hasAnisotropyMap = validAnisotropy != null,
        hasActiveProjector = hasActiveProjector,
        localProbeId = localProbeId,
        useTwoPass = useTwoPass,
        resolveFl2Material = { twoPass -> resolveExtendedFl2Material(cacheKind, useTwoPass = twoPass) },
        resolveProjMaterial = { twoPass -> resolveExtendedProjectorMaterial(cacheKind, useTwoPass = twoPass) },
        extendedProbeMaterial = extendedProbeMaterial,
        extendedProbeIsTwoPass = extendedProbeMaterial === primLitExtProbeBlend2Pass,
        extendedMaterial = extendedMaterial,
        extendedIsTwoPass = extendedMaterial === primLitExtBlend2Pass,
        supportsFeatureLevel3 = supportsFeatureLevel3(),
        hasProjectorShadows = hasBoundProjectorShadow,
        resolveFl3Material = { twoPass -> resolveExtendedFl3Material(cacheKind, useTwoPass = twoPass) },
    )
    val useExtendedPbrFl3 = extRouting.useExtendedPbrFl3
    val useExtendedPbrFl2 = extRouting.useExtendedPbrFl2
    val useExtendedPbrProj = extRouting.useExtendedPbrProj
    val useExtendedPbrProbe = extRouting.useExtendedPbrProbe
    val useExtendedPbr = extRouting.useExtendedPbr
    val instancedSelection = resolveLitInstancedTintSelection(
        cacheKind = cacheKind,
        useExtendedPbr = useExtendedPbr,
        useExtendedPbrProbe = useExtendedPbrProbe,
        useExtendedPbrProj = useExtendedPbrProj,
        defaultBaseName = instancedTintBaseName,
        stripTint = stripTint,
        deviceTier = activeDeviceTier,
        loadInstancedTintMaterial = ::ensureInstancedTintMaterial,
        useExtendedPbrFl2 = useExtendedPbrFl2,
        useExtendedPbrFl3 = useExtendedPbrFl3,
    )
    val instancedTintMaterial = instancedSelection.instancedTintMaterial
    val useInstancedTint = instancedSelection.useInstancedTint
    val effectiveStripTint = instancedSelection.effectiveStripTint
    val activeMaterial = when {
        useInstancedTint -> checkNotNull(instancedTintMaterial)
        useExtendedPbr -> checkNotNull(extRouting.selectedMaterial)
        else -> material
    }
    val effectiveLocalProbeId = extRouting.effectiveLocalProbeId
    val effectiveTwoPass = when {
        !useTwoPass -> false
        useInstancedTint -> true
        useExtendedPbr -> extRouting.selectedTwoPass
        else -> true
    }
    val k = khr ?: TextureTransform()
    val kn = normalKhr ?: TextureTransform()
    val km = mrKhr ?: TextureTransform()
    val ko = occlusionKhr ?: TextureTransform()
    val ke = emissiveKhr ?: TextureTransform()
    val ks = specularKhr ?: TextureTransform()
    val kcc = clearcoatKhr ?: TextureTransform()
    val kccn = clearcoatNormalKhr ?: TextureTransform()
    val ksh = sheenKhr ?: TextureTransform()
    val kan = anisotropyKhr ?: TextureTransform()
    val kir = iridescenceKhr ?: TextureTransform()
    val kdt = diffuseTransmissionKhr ?: TextureTransform()
    val isRefract = cacheKind == CacheKind.LIT_REFRACT || cacheKind == CacheKind.LIT_REFRACT_THIN
    val ktr = if (isRefract) transmissionKhr ?: TextureTransform() else TextureTransform()
    val kth = if (isRefract) thicknessKhr ?: TextureTransform() else TextureTransform()
    val isRg8Normal = validNormal != null && normalMapIsRg8
    val isRg8ClearcoatNormal = useExtendedPbr && validClearcoatNormal != null && clearcoatNormalMapIsRg8
    val baseNeedsSrgbDecode = validTex != null && baseTextureRequiresShaderSrgbDecode
    val emissiveNeedsSrgbDecode = validEmissive != null && emissiveTextureRequiresShaderSrgbDecode
    val specularNeedsSrgbDecode = validSpecular != null && specularTextureRequiresShaderSrgbDecode
    val sheenNeedsSrgbDecode = useExtendedPbr && validSheen != null && sheenTextureRequiresShaderSrgbDecode
    val effectiveSpecularChannelMask = if (validSpecular != null) specularChannelMask else 0f
    val effectiveClearcoatChannelMask = if (useExtendedPbr && validClearcoat != null) clearcoatChannelMask else 0f
    val effectiveIridescenceChannelMask = if (useExtendedPbr && validClearcoat != null) iridescenceChannelMask else 0f
    val effectiveSheenChannelMask = if (useExtendedPbr && validSheen != null) sheenChannelMask else 0f
    val effectiveDiffuseTransmissionChannelMask = if (useExtendedPbr && validSheen != null) diffuseTransmissionChannelMask else 0f
    val effectiveTransmissionThicknessMask =
        if (isRefract && validTransmissionThickness != null) transmissionThicknessChannelMask else 0f
    val textureNative = safeTextureNativeObject(validTex)
    val normalNative = safeTextureNativeObject(validNormal)
    val mrNative = safeTextureNativeObject(validMr)
    val occlusionNative = safeTextureNativeObject(validOcclusion)
    val emissiveNative = safeTextureNativeObject(validEmissive)
    val specularNative = safeTextureNativeObject(validSpecular)
    val clearcoatNative = if (useExtendedPbr) safeTextureNativeObject(validClearcoat) else 0L
    val clearcoatNormalNative = if (useExtendedPbr) safeTextureNativeObject(validClearcoatNormal) else 0L
    val sheenNative = if (useExtendedPbr) safeTextureNativeObject(validSheen) else 0L
    val anisotropyNative = if (useExtendedPbr) safeTextureNativeObject(validAnisotropy) else 0L
    val transmissionThicknessNative = if (isRefract) safeTextureNativeObject(validTransmissionThickness) else 0L
    val key = when (cacheKind) {
        CacheKind.LIT -> LitMaterialKey.ofOpaque(
            app = app,
            textureNative = textureNative,
            resolved = resolved,
            khrBase = k,
            normalNative = normalNative,
            khrNormal = kn,
            mrNative = mrNative,
            khrMr = km,
            emissiveNative = emissiveNative,
            khrEmissive = ke,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = isRg8Normal,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            isolationKey = isolationKey,
            occlusionNative = occlusionNative,
            khrOcclusion = ko,
            specularNative = specularNative,
            khrSpecular = ks,
            specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
            specularChannelMask = effectiveSpecularChannelMask,
            useExtendedPbr = useExtendedPbr,
            useExtendedPbrProbe = useExtendedPbrProbe,
            useExtendedPbrProjector = useExtendedPbrProj,
            useExtendedPbrFl2 = useExtendedPbrFl2,
            useExtendedPbrFl3 = useExtendedPbrFl3,
            clearcoatNative = clearcoatNative,
            khrClearcoat = kcc,
            clearcoatChannelMask = effectiveClearcoatChannelMask,
            clearcoatNormalNative = clearcoatNormalNative,
            khrClearcoatNormal = kccn,
            clearcoatNormalMapIsRg8 = isRg8ClearcoatNormal,
            sheenNative = sheenNative,
            khrSheen = ksh,
            sheenChannelMask = effectiveSheenChannelMask,
            sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
            anisotropyNative = anisotropyNative,
            khrAnisotropy = kan,
            khrIridescence = kir,
            iridescenceChannelMask = effectiveIridescenceChannelMask,
            khrDiffuseTransmission = kdt,
            diffuseTransmissionChannelMask = effectiveDiffuseTransmissionChannelMask,
            stripTint = effectiveStripTint,
            instancedTint = useInstancedTint,
            localProbeId = effectiveLocalProbeId,
        )

        CacheKind.LIT_MASKED -> LitMaterialKey.ofMasked(
            app = app,
            textureNative = textureNative,
            resolved = resolved,
            khrBase = k,
            normalNative = normalNative,
            khrNormal = kn,
            mrNative = mrNative,
            khrMr = km,
            emissiveNative = emissiveNative,
            khrEmissive = ke,
            cutoff = cutoff,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = isRg8Normal,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            isolationKey = isolationKey,
            occlusionNative = occlusionNative,
            khrOcclusion = ko,
            specularNative = specularNative,
            khrSpecular = ks,
            specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
            specularChannelMask = effectiveSpecularChannelMask,
            useExtendedPbr = useExtendedPbr,
            useExtendedPbrProbe = useExtendedPbrProbe,
            useExtendedPbrProjector = useExtendedPbrProj,
            useExtendedPbrFl2 = useExtendedPbrFl2,
            useExtendedPbrFl3 = useExtendedPbrFl3,
            clearcoatNative = clearcoatNative,
            khrClearcoat = kcc,
            clearcoatChannelMask = effectiveClearcoatChannelMask,
            clearcoatNormalNative = clearcoatNormalNative,
            khrClearcoatNormal = kccn,
            clearcoatNormalMapIsRg8 = isRg8ClearcoatNormal,
            sheenNative = sheenNative,
            khrSheen = ksh,
            sheenChannelMask = effectiveSheenChannelMask,
            sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
            anisotropyNative = anisotropyNative,
            khrAnisotropy = kan,
            khrIridescence = kir,
            iridescenceChannelMask = effectiveIridescenceChannelMask,
            khrDiffuseTransmission = kdt,
            diffuseTransmissionChannelMask = effectiveDiffuseTransmissionChannelMask,
            stripTint = effectiveStripTint,
            instancedTint = useInstancedTint,
            localProbeId = effectiveLocalProbeId,
        )

        CacheKind.LIT_BLEND -> LitMaterialKey.ofBlend(
            app = app,
            textureNative = textureNative,
            resolved = resolved,
            khrBase = k,
            normalNative = normalNative,
            khrNormal = kn,
            mrNative = mrNative,
            khrMr = km,
            emissiveNative = emissiveNative,
            khrEmissive = ke,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = isRg8Normal,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            isolationKey = isolationKey,
            occlusionNative = occlusionNative,
            khrOcclusion = ko,
            twoPassBlend = effectiveTwoPass,
            specularNative = specularNative,
            khrSpecular = ks,
            specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
            specularChannelMask = effectiveSpecularChannelMask,
            useExtendedPbr = useExtendedPbr,
            useExtendedPbrProbe = useExtendedPbrProbe,
            useExtendedPbrProjector = useExtendedPbrProj,
            useExtendedPbrFl2 = useExtendedPbrFl2,
            useExtendedPbrFl3 = useExtendedPbrFl3,
            clearcoatNative = clearcoatNative,
            khrClearcoat = kcc,
            clearcoatChannelMask = effectiveClearcoatChannelMask,
            clearcoatNormalNative = clearcoatNormalNative,
            khrClearcoatNormal = kccn,
            clearcoatNormalMapIsRg8 = isRg8ClearcoatNormal,
            sheenNative = sheenNative,
            khrSheen = ksh,
            sheenChannelMask = effectiveSheenChannelMask,
            sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
            anisotropyNative = anisotropyNative,
            khrAnisotropy = kan,
            khrIridescence = kir,
            iridescenceChannelMask = effectiveIridescenceChannelMask,
            khrDiffuseTransmission = kdt,
            diffuseTransmissionChannelMask = effectiveDiffuseTransmissionChannelMask,
            stripTint = effectiveStripTint,
            instancedTint = useInstancedTint,
            localProbeId = effectiveLocalProbeId,
        )

        CacheKind.LIT_REFRACT,
        CacheKind.LIT_REFRACT_THIN,
        -> LitMaterialKey.ofRefract(
            app = app,
            textureNative = textureNative,
            resolved = resolved,
            khrBase = k,
            normalNative = normalNative,
            khrNormal = kn,
            mrNative = mrNative,
            khrMr = km,
            emissiveNative = emissiveNative,
            khrEmissive = ke,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = isRg8Normal,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            isolationKey = isolationKey,
            occlusionNative = occlusionNative,
            khrOcclusion = ko,
            specularNative = specularNative,
            khrSpecular = ks,
            specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
            specularChannelMask = effectiveSpecularChannelMask,
            localProbeId = effectiveLocalProbeId,
            transmissionThicknessNative = transmissionThicknessNative,
            khrTransmission = ktr,
            khrThickness = kth,
            transmissionThicknessChannelMask = effectiveTransmissionThicknessMask,
            useRefractFl2 = useRefractFl2,
        )

        CacheKind.AVATAR_SKIN_SSS -> LitMaterialKey.ofSubsurface(
            app = app,
            textureNative = textureNative,
            resolved = resolved,
            khrBase = k,
            normalNative = normalNative,
            khrNormal = kn,
            mrNative = mrNative,
            khrMr = km,
            emissiveNative = emissiveNative,
            khrEmissive = ke,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = isRg8Normal,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            isolationKey = isolationKey,
            occlusionNative = occlusionNative,
            khrOcclusion = ko,
            specularNative = specularNative,
            khrSpecular = ks,
            specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
            specularChannelMask = effectiveSpecularChannelMask,
            localProbeId = effectiveLocalProbeId,
        )

        CacheKind.AVATAR_SKIN_SSS_MASK -> LitMaterialKey.ofSubsurfaceMasked(
            app = app,
            textureNative = textureNative,
            resolved = resolved,
            khrBase = k,
            normalNative = normalNative,
            khrNormal = kn,
            mrNative = mrNative,
            khrMr = km,
            emissiveNative = emissiveNative,
            khrEmissive = ke,
            cutoff = cutoff,
            emissiveMask = emissiveMask,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = isRg8Normal,
            baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
            emissiveTextureRequiresShaderSrgbDecode = emissiveNeedsSrgbDecode,
            isolationKey = isolationKey,
            occlusionNative = occlusionNative,
            khrOcclusion = ko,
            specularNative = specularNative,
            khrSpecular = ks,
            specularTextureRequiresShaderSrgbDecode = specularNeedsSrgbDecode,
            specularChannelMask = effectiveSpecularChannelMask,
            localProbeId = effectiveLocalProbeId,
        )

        CacheKind.UNLIT, CacheKind.MIRROR, CacheKind.STATIC_BATCH_LIT, CacheKind.STATIC_BATCH_UNLIT -> error("resolveLitFaceInstance called with $cacheKind")
    }
    return cache.getOrPut(key) {
        activeMaterial.createInstance().also { mi ->
            applyLitParams(
                mi,
                cacheKind,
                key,
                app,
                validTex,
                resolved,
                k,
                kn,
                km,
                ko,
                ke,
                ks,
                validNormal,
                validMr,
                validOcclusion,
                validEmissive,
                validSpecular,
                emissiveMask,
                legacyNormalUv,
                isRg8Normal,
                baseNeedsSrgbDecode,
                emissiveNeedsSrgbDecode,
                specularNeedsSrgbDecode,
                effectiveSpecularChannelMask,
                skipDoubleSidedOverride = cacheKind == CacheKind.LIT_BLEND && effectiveTwoPass,
                useExtendedPbr = useExtendedPbr,
                useExtendedPbrProbe = useExtendedPbrProbe,
                useExtendedPbrProj = useExtendedPbrProj,
                useExtendedPbrFl2 = useExtendedPbrFl2,
                useExtendedPbrFl3 = useExtendedPbrFl3,
                clearcoatTexture = if (useExtendedPbr) validClearcoat else null,
                kcc = kcc,
                clearcoatChannelMask = effectiveClearcoatChannelMask,
                clearcoatNormalTexture = if (useExtendedPbr) validClearcoatNormal else null,
                kccn = kccn,
                clearcoatNormalMapIsRg8 = isRg8ClearcoatNormal,
                sheenTexture = if (useExtendedPbr) validSheen else null,
                ksh = ksh,
                sheenChannelMask = effectiveSheenChannelMask,
                sheenTextureRequiresShaderSrgbDecode = sheenNeedsSrgbDecode,
                anisotropyTexture = if (useExtendedPbr) validAnisotropy else null,
                kan = kan,
                kir = kir,
                iridescenceChannelMask = effectiveIridescenceChannelMask,
                kdt = kdt,
                diffuseTransmissionChannelMask = effectiveDiffuseTransmissionChannelMask,
                transmissionThicknessTexture = if (isRefract) validTransmissionThickness else null,
                ktr = ktr,
                kth = kth,
                transmissionThicknessChannelMask = effectiveTransmissionThicknessMask,
                stripTint = effectiveStripTint,
            )
            mi.setParameter("uGlow", app.glow)
            if (cacheKind == CacheKind.LIT_MASKED || cacheKind == CacheKind.AVATAR_SKIN_SSS_MASK) {
                mi.setMaskThreshold(cutoff)
            }
            if (cacheKind == CacheKind.LIT_REFRACT || cacheKind == CacheKind.LIT_REFRACT_THIN) {
                val absorption = resolved.computeAbsorption()
                mi.setParameter("uTransmission", resolved.transmissionFactor.coerceIn(0f, 1f))
                mi.setParameter("uThickness", if (resolved.thicknessFactor > 0f) resolved.thicknessFactor else 0f)
                mi.setParameter("uAbsorption", absorption[0], absorption[1], absorption[2])
                mi.setParameter("uDispersion", resolveDispersion(resolved))
            }
            if (cacheKind == CacheKind.AVATAR_SKIN_SSS || cacheKind == CacheKind.AVATAR_SKIN_SSS_MASK) {
                val sss = resolveSubsurfaceUniforms()
                mi.setParameter("uSubsurfaceThickness", sss.thickness)
                mi.setParameter("uSubsurfacePower", sss.power)
                mi.setParameter("uSubsurfaceColor", sss.colorR, sss.colorG, sss.colorB)
            }
            if (effectiveLocalProbeId != 0L) {
                localBoxProbeBuckets.register(effectiveLocalProbeId, mi)
            }
            applyCachedLitGlobals(mi, includeFog = true, localProbeId = effectiveLocalProbeId)
        }
    }
}

/**
 * The shared lit-instance parameters (design §6, steps 2–6): the resolved
 * factors/textures/transforms, applied identically by [faceLit] and
 * [faceLitMasked]. Double-sided is per instance here (design §6, step 6;
 * pinned official viewer cf58687 — the viewer's pools disable GL_CULL_FACE
 * per batch when the material's `mDoubleSided` field is set, and Filament's
 * `setDoubleSided` is the same per-instance cull switch; Filament flips
 * back-face normals internally when it is on). The caller must fold
 * `resolved.doubleSided` into the cache key — a single-sided and a
 * double-sided face with otherwise identical parameters must not share an
 * instance.
 */
internal fun Materials.applyLitParams(
    mi: MaterialInstance,
    cacheKind: CacheKind,
    cacheKey: MaterialCacheKey,
    app: FaceAppearance,
    texture: Texture?,
    resolved: ResolvedPbr,
    khr: TextureTransform,
    kn: TextureTransform,
    km: TextureTransform,
    ko: TextureTransform,
    ke: TextureTransform,
    ks: TextureTransform,
    normalTexture: Texture?,
    mrTexture: Texture?,
    occlusionTexture: Texture?,
    emissiveTexture: Texture?,
    specularTexture: Texture?,
    emissiveMask: Boolean,
    legacyNormalUv: Boolean,
    normalMapIsRg8: Boolean = false,
    baseTextureRequiresShaderSrgbDecode: Boolean = false,
    emissiveTextureRequiresShaderSrgbDecode: Boolean = false,
    specularTextureRequiresShaderSrgbDecode: Boolean = false,
    specularChannelMask: Float = 0f,
    skipDoubleSidedOverride: Boolean = false,
    useExtendedPbr: Boolean = false,
    useExtendedPbrProbe: Boolean = false,
    useExtendedPbrProj: Boolean = false,
    useExtendedPbrFl2: Boolean = false,
    useExtendedPbrFl3: Boolean = false,
    clearcoatTexture: Texture? = null,
    kcc: TextureTransform = TextureTransform(),
    clearcoatChannelMask: Float = 0f,
    clearcoatNormalTexture: Texture? = null,
    kccn: TextureTransform = TextureTransform(),
    clearcoatNormalMapIsRg8: Boolean = false,
    sheenTexture: Texture? = null,
    ksh: TextureTransform = TextureTransform(),
    sheenChannelMask: Float = 0f,
    sheenTextureRequiresShaderSrgbDecode: Boolean = false,
    anisotropyTexture: Texture? = null,
    kan: TextureTransform = TextureTransform(),
    kir: TextureTransform = TextureTransform(),
    iridescenceChannelMask: Float = 0f,
    kdt: TextureTransform = TextureTransform(),
    diffuseTransmissionChannelMask: Float = 0f,
    transmissionThicknessTexture: Texture? = null,
    ktr: TextureTransform = TextureTransform(),
    kth: TextureTransform = TextureTransform(),
    transmissionThicknessChannelMask: Float = 0f,
    stripTint: Boolean = false,
) {
    val uColor = if (stripTint) floatArrayOf(1f, 1f, 1f, 1f) else LitMaterial.resolveLitColor(app, resolved)
    val uEmissive = LitMaterial.resolveLitEmissive(resolved)
    mi.setParameter("uColor", uColor[0], uColor[1], uColor[2], uColor[3])
    mi.setParameter("uRoughness", resolved.roughness)
    mi.setParameter("uMetallic", resolved.metallic)
    mi.setParameter("uEmissive", uEmissive[0], uEmissive[1], uEmissive[2])
    mi.setParameter("uEmissiveMask", if (emissiveMask) 1f else 0f)
    mi.setParameter(
        "uUseTexture",
        TextureRebindLogic.resolveLitColorUseFlag(texture != null, baseTextureRequiresShaderSrgbDecode),
    )
    mi.setParameter("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
    mi.setUvRotationParameter("uRotation", app.rotation)
    mi.setParameter("uKhrXform", khr.offsetU, khr.offsetV, khr.scaleU, khr.scaleV)
    mi.setUvRotationParameter("uKhrRotation", khr.rotation)
    mi.setParameter("uTexture", texture ?: white, sampler)
    trackTextureBinding(texture, mi, cacheKind, cacheKey, "uTexture", "uUseTexture")
    val normalModeFlag = TextureRebindLogic.resolveNormalMapUseFlag(
        hasTexture = normalTexture != null,
        isTwoChannelNormal = normalMapIsRg8,
    )
    mi.setParameter("uUseNormalMap", normalModeFlag)
    mi.setParameter("uNormalScale", resolved.normalScale)
    mi.setParameter("uLegacyNormalUv", if (legacyNormalUv) 1f else 0f)
    mi.setParameter("uKhrNormalXform", kn.offsetU, kn.offsetV, kn.scaleU, kn.scaleV)
    mi.setUvRotationParameter("uKhrNormalRotation", kn.rotation)
    mi.setParameter("uNormalMap", normalTexture ?: white, sampler)
    trackTextureBinding(normalTexture, mi, cacheKind, cacheKey, "uNormalMap", "uUseNormalMap")
    val legacySpec = resolved.legacySpecular
    val mrNative = safeTextureNativeObject(mrTexture)
    val occlusionNative = safeTextureNativeObject(occlusionTexture)
    val rawOcclusionMode = LitMaterial.resolveOcclusionMode(
        hasLegacySpecular = legacySpec != null,
        occlusionStrength = resolved.occlusionStrength,
        mrNative = mrNative,
        khrMr = km,
        occlusionNative = occlusionNative,
        khrOcclusion = ko,
    )
    val occlusionMode = if (useExtendedPbr && rawOcclusionMode == LitMaterial.OCCLUSION_MODE_SEPARATE) {
        LitMaterial.OCCLUSION_MODE_NONE
    } else {
        rawOcclusionMode
    }
    val separateOcclusionTex = if (!useExtendedPbr && occlusionMode == LitMaterial.OCCLUSION_MODE_SEPARATE) {
        occlusionTexture
    } else {
        null
    }
    mi.setParameter("uUseMetallicRoughnessMap", if (mrTexture != null) 1f else 0f)
    mi.setParameter("uUseOcclusionMap", occlusionMode)
    mi.setParameter("uOcclusionStrength", resolved.occlusionStrength)
    mi.setParameter("uLegacySpecularMode", if (legacySpec != null) 1f else 0f)
    mi.setParameter(
        "uSpecColor",
        legacySpec?.specColorR ?: 1f,
        legacySpec?.specColorG ?: 1f,
        legacySpec?.specColorB ?: 1f,
    )
    mi.setParameter("uSpecExp", legacySpec?.normalizedSpecExp ?: 0f)
    mi.setParameter("uEnvIntensity", legacySpec?.normalizedEnvIntensity ?: 0f)
    mi.setParameter("uKhrMrXform", km.offsetU, km.offsetV, km.scaleU, km.scaleV)
    mi.setUvRotationParameter("uKhrMrRotation", km.rotation)
    mi.setParameter("uMetallicRoughnessMap", mrTexture ?: white, sampler)
    trackTextureBinding(mrTexture, mi, cacheKind, cacheKey, "uMetallicRoughnessMap", "uUseMetallicRoughnessMap")
    if (!useExtendedPbr) {
        mi.setParameter("uKhrOcclusionXform", ko.offsetU, ko.offsetV, ko.scaleU, ko.scaleV)
        mi.setUvRotationParameter("uKhrOcclusionRotation", ko.rotation)
        mi.setParameter("uOcclusionMap", separateOcclusionTex ?: white, sampler)
        trackTextureBinding(separateOcclusionTex, mi, cacheKind, cacheKey, "uOcclusionMap", "uUseOcclusionMap")
    }
    mi.setParameter(
        "uUseEmissiveMap",
        TextureRebindLogic.resolveLitColorUseFlag(emissiveTexture != null, emissiveTextureRequiresShaderSrgbDecode),
    )
    mi.setParameter("uKhrEmissiveXform", ke.offsetU, ke.offsetV, ke.scaleU, ke.scaleV)
    mi.setUvRotationParameter("uKhrEmissiveRotation", ke.rotation)
    mi.setParameter("uEmissiveMap", emissiveTexture ?: white, sampler)
    trackTextureBinding(emissiveTexture, mi, cacheKind, cacheKey, "uEmissiveMap", "uUseEmissiveMap")
    val boundSpecularTexture = if (legacySpec != null) null else specularTexture
    mi.setParameter("uIor", resolved.ior)
    mi.setParameter("uSpecularFactor", resolved.specularFactor)
    mi.setParameter(
        "uSpecularColorFactor",
        resolved.specularColorFactor.getOrElse(0) { 1f },
        resolved.specularColorFactor.getOrElse(1) { 1f },
        resolved.specularColorFactor.getOrElse(2) { 1f },
    )
    mi.setParameter(
        "uUseSpecularMap",
        TextureRebindLogic.resolveLitColorUseFlag(boundSpecularTexture != null, specularTextureRequiresShaderSrgbDecode),
    )
    mi.setParameter(
        "uSpecularChannelMask",
        if (boundSpecularTexture != null) specularChannelMask else 0f,
    )
    mi.setParameter("uKhrSpecularXform", ks.offsetU, ks.offsetV, ks.scaleU, ks.scaleV)
    mi.setUvRotationParameter("uKhrSpecularRotation", ks.rotation)
    mi.setParameter("uSpecularMap", boundSpecularTexture ?: white, sampler)
    trackTextureBinding(boundSpecularTexture, mi, cacheKind, cacheKey, "uSpecularMap", "uUseSpecularMap")
    mi.setParameter("uClearCoat", resolved.clearcoatFactor)
    mi.setParameter("uClearCoatRoughness", resolved.clearcoatRoughnessFactor)
    mi.setParameter(
        "uSheenColor",
        resolved.sheenColorFactor.getOrElse(0) { 0f },
        resolved.sheenColorFactor.getOrElse(1) { 0f },
        resolved.sheenColorFactor.getOrElse(2) { 0f },
    )
    mi.setParameter("uSheenRoughness", resolved.sheenRoughnessFactor)
    val anisoRot = resolved.anisotropyRotation.toDouble()
    mi.setParameter("uAnisotropy", resolved.anisotropyStrength)
    mi.setParameter(
        "uAnisotropyDirection",
        kotlin.math.cos(anisoRot).toFloat(),
        kotlin.math.sin(anisoRot).toFloat(),
        0f,
    )
    val boundClearcoat = if (useExtendedPbr && legacySpec == null) clearcoatTexture else null
    val effectiveIridMask = if (boundClearcoat != null) iridescenceChannelMask else 0f
    val hasBoundIridThickness = ClearcoatIridescenceChannelMask.hasThickness(effectiveIridMask)
    mi.setParameter("uIridescenceFactor", resolveIridescenceFactor(resolved))
    mi.setParameter("uIridescenceIor", resolveIridescenceIor(resolved))
    mi.setParameter(
        "uIridescenceThickness",
        resolveIridescenceThickness(resolved, hasBoundThicknessTexture = hasBoundIridThickness),
    )
    mi.setParameter("uDiffuseTransmissionFactor", resolveDiffuseTransmissionFactor(resolved))
    mi.setParameter(
        "uDiffuseTransmissionColor",
        resolveDiffuseTransmissionColorChannel(resolved, 0),
        resolveDiffuseTransmissionColorChannel(resolved, 1),
        resolveDiffuseTransmissionColorChannel(resolved, 2),
    )
    if (useExtendedPbr) {
        mi.setParameter("uUseClearcoatMap", if (boundClearcoat != null) 1f else 0f)
        mi.setParameter("uClearcoatChannelMask", if (boundClearcoat != null) clearcoatChannelMask else 0f)
        mi.setParameter("uKhrClearcoatXform", kcc.offsetU, kcc.offsetV, kcc.scaleU, kcc.scaleV)
        mi.setUvRotationParameter("uKhrClearcoatRotation", kcc.rotation)
        mi.setParameter("uClearcoatMap", boundClearcoat ?: white, sampler)
        trackTextureBinding(boundClearcoat, mi, cacheKind, cacheKey, "uClearcoatMap", "uUseClearcoatMap")
        mi.setParameter("uIridescenceThicknessMin", resolveIridescenceThicknessMin(resolved))
        mi.setParameter("uIridescenceChannelMask", effectiveIridMask)
        mi.setParameter("uKhrIridescenceXform", kir.offsetU, kir.offsetV, kir.scaleU, kir.scaleV)
        mi.setUvRotationParameter("uKhrIridescenceRotation", kir.rotation)

        val boundClearcoatNormal = if (legacySpec != null) null else clearcoatNormalTexture
        val ccNormalModeFlag = TextureRebindLogic.resolveNormalMapUseFlag(
            hasTexture = boundClearcoatNormal != null,
            isTwoChannelNormal = clearcoatNormalMapIsRg8,
        )
        mi.setParameter("uUseClearcoatNormalMap", ccNormalModeFlag)
        mi.setParameter("uClearcoatNormalScale", resolved.clearcoatNormalScale)
        mi.setParameter("uKhrClearcoatNormalXform", kccn.offsetU, kccn.offsetV, kccn.scaleU, kccn.scaleV)
        mi.setUvRotationParameter("uKhrClearcoatNormalRotation", kccn.rotation)
        mi.setParameter("uClearcoatNormalMap", boundClearcoatNormal ?: white, sampler)
        trackTextureBinding(boundClearcoatNormal, mi, cacheKind, cacheKey, "uClearcoatNormalMap", "uUseClearcoatNormalMap")

        val boundSheen = if (legacySpec != null) null else sheenTexture
        mi.setParameter(
            "uUseSheenMap",
            TextureRebindLogic.resolveLitColorUseFlag(boundSheen != null, sheenTextureRequiresShaderSrgbDecode),
        )
        mi.setParameter("uSheenChannelMask", if (boundSheen != null) sheenChannelMask else 0f)
        mi.setParameter("uKhrSheenXform", ksh.offsetU, ksh.offsetV, ksh.scaleU, ksh.scaleV)
        mi.setUvRotationParameter("uKhrSheenRotation", ksh.rotation)
        mi.setParameter("uSheenMap", boundSheen ?: white, sampler)
        trackTextureBinding(boundSheen, mi, cacheKind, cacheKey, "uSheenMap", "uUseSheenMap")
        mi.setParameter(
            "uDiffuseTransmissionChannelMask",
            if (boundSheen != null) diffuseTransmissionChannelMask else 0f,
        )
        mi.setParameter("uKhrDiffuseTransmissionXform", kdt.offsetU, kdt.offsetV, kdt.scaleU, kdt.scaleV)
        mi.setUvRotationParameter("uKhrDiffuseTransmissionRotation", kdt.rotation)

        mi.setParameter("uUseProjector", 0f)
        mi.setParameter("uUseProjector1", 0f)
        if (useExtendedPbrFl3) {
            applyProjectorShadowToInstance(mi, null, null)
            mi.setParameter("uProjMap", white, sampler)
            mi.setParameter("uProjUvRect0", 0f, 0f, 1f, 1f)
            mi.setParameter("uProjUvRect1", 0f, 0f, 1f, 1f)
            applyLocalBoxProbeToInstance(mi, null, null)
            applyIblDiffuseShToInstance(mi)
            val boundAnisotropy = if (legacySpec != null) null else anisotropyTexture
            mi.setParameter("uUseAnisotropyMap", if (boundAnisotropy != null) 1f else 0f)
            mi.setParameter("uKhrAnisotropyXform", kan.offsetU, kan.offsetV, kan.scaleU, kan.scaleV)
            mi.setUvRotationParameter("uKhrAnisotropyRotation", kan.rotation)
            mi.setParameter("uAnisotropyMap", boundAnisotropy ?: white, sampler)
            trackTextureBinding(boundAnisotropy, mi, cacheKind, cacheKey, "uAnisotropyMap", "uUseAnisotropyMap")
        } else if (useExtendedPbrFl2) {
            mi.setParameter("uProjShadow", 1f)
            mi.setParameter("uProjMap", white, sampler)
            mi.setParameter("uProjUvRect0", 0f, 0f, 1f, 1f)
            mi.setParameter("uProjUvRect1", 0f, 0f, 1f, 1f)
            applyLocalBoxProbeToInstance(mi, null, null)
            applyIblDiffuseShToInstance(mi)
            val boundAnisotropy = if (legacySpec != null) null else anisotropyTexture
            mi.setParameter("uUseAnisotropyMap", if (boundAnisotropy != null) 1f else 0f)
            mi.setParameter("uKhrAnisotropyXform", kan.offsetU, kan.offsetV, kan.scaleU, kan.scaleV)
            mi.setUvRotationParameter("uKhrAnisotropyRotation", kan.rotation)
            mi.setParameter("uAnisotropyMap", boundAnisotropy ?: white, sampler)
            trackTextureBinding(boundAnisotropy, mi, cacheKind, cacheKey, "uAnisotropyMap", "uUseAnisotropyMap")
        } else if (useExtendedPbrProj) {
            mi.setParameter("uProjShadow", 1f)
            mi.setParameter("uProjMap", white, sampler)
            mi.setParameter("uProjUvRect0", 0f, 0f, 1f, 1f)
            mi.setParameter("uProjUvRect1", 0f, 0f, 1f, 1f)
        } else if (useExtendedPbrProbe) {
            mi.setParameter("uProjShadow", 1f)
            applyLocalBoxProbeToInstance(mi, null, null)
            applyIblDiffuseShToInstance(mi)
        } else {
            mi.setParameter("uProjShadow", 1f)
            val boundAnisotropy = if (legacySpec != null) null else anisotropyTexture
            mi.setParameter("uUseAnisotropyMap", if (boundAnisotropy != null) 1f else 0f)
            mi.setParameter("uKhrAnisotropyXform", kan.offsetU, kan.offsetV, kan.scaleU, kan.scaleV)
            mi.setUvRotationParameter("uKhrAnisotropyRotation", kan.rotation)
            mi.setParameter("uAnisotropyMap", boundAnisotropy ?: white, sampler)
            trackTextureBinding(boundAnisotropy, mi, cacheKind, cacheKey, "uAnisotropyMap", "uUseAnisotropyMap")
        }
    } else {
        mi.setParameter("uUseProjector", 0f)
        mi.setParameter("uUseProjector1", 0f)
        applyProjectorShadowToInstance(mi, null, null)
        mi.setParameter("uProjMap", white, sampler)
        mi.setParameter("uProjUvRect0", 0f, 0f, 1f, 1f)
        mi.setParameter("uProjUvRect1", 0f, 0f, 1f, 1f)
        applyLocalBoxProbeToInstance(mi, null, null)
        applyIblDiffuseShToInstance(mi)
        if (cacheKind == CacheKind.LIT_REFRACT || cacheKind == CacheKind.LIT_REFRACT_THIN) {
            val boundTransmissionThickness = if (legacySpec != null) null else transmissionThicknessTexture
            mi.setParameter(
                "uUseTransmissionThicknessMap",
                if (boundTransmissionThickness != null) 1f else 0f,
            )
            mi.setParameter(
                "uTransmissionThicknessChannelMask",
                if (boundTransmissionThickness != null) transmissionThicknessChannelMask else 0f,
            )
            mi.setParameter("uKhrTransmissionXform", ktr.offsetU, ktr.offsetV, ktr.scaleU, ktr.scaleV)
            mi.setUvRotationParameter("uKhrTransmissionRotation", ktr.rotation)
            mi.setParameter("uKhrThicknessXform", kth.offsetU, kth.offsetV, kth.scaleU, kth.scaleV)
            mi.setUvRotationParameter("uKhrThicknessRotation", kth.rotation)
            mi.setParameter("uTransmissionThicknessMap", boundTransmissionThickness ?: white, sampler)
            trackTextureBinding(
                boundTransmissionThickness,
                mi,
                cacheKind,
                cacheKey,
                "uTransmissionThicknessMap",
                "uUseTransmissionThicknessMap",
            )
        }
    }
    if (!skipDoubleSidedOverride) {
        mi.setDoubleSided(resolved.doubleSided)
    }
}

internal fun Materials.applyLightImpl(mi: MaterialInstance, l: Lighting) {
    mi.setParameter("uLightDir", l.lightDir[0], l.lightDir[1], l.lightDir[2])
    mi.setParameter("uLightColor", l.lightColor[0], l.lightColor[1], l.lightColor[2])
    mi.setParameter("uAmbientColor", l.ambient[0], l.ambient[1], l.ambient[2])
}

internal fun Materials.faceMirrorImpl(
    app: FaceAppearance,
    mirrorLocalId: Long,
    texture: Texture?,
    pbr: ResolvedPbr?,
    khr: TextureTransform?,
    normalTexture: Texture?,
    normalKhr: TextureTransform?,
    mrTexture: Texture?,
    mrKhr: TextureTransform?,
    legacyNormalUv: Boolean,
    normalMapIsRg8: Boolean,
    baseTextureRequiresShaderSrgbDecode: Boolean,
    isolationKey: Long,
): MaterialInstance {
    val mat = primMirror
    if (!shouldUsePlanarMirror(activeDeviceTier, mat != null) || mat == null) {
        return faceLit(
            app = app,
            texture = texture,
            pbr = pbr,
            khr = khr,
            normalTexture = normalTexture,
            normalKhr = normalKhr,
            mrTexture = mrTexture,
            mrKhr = mrKhr,
            legacyNormalUv = legacyNormalUv,
            normalMapIsRg8 = normalMapIsRg8,
            baseTextureRequiresShaderSrgbDecode = baseTextureRequiresShaderSrgbDecode,
            isolationKey = isolationKey,
        )
    }
    val validTex = validBindableTexture(texture)
    val validNormal = validBindableTexture(normalTexture)
    val validMr = validBindableTexture(mrTexture)
    val resolved = pbr ?: LitMaterial.LEGACY_PRIM_PBR
    val k = khr ?: TextureTransform()
    val kn = normalKhr ?: TextureTransform()
    val km = mrKhr ?: TextureTransform()
    val isRg8Normal = validNormal != null && normalMapIsRg8
    val baseNeedsSrgbDecode = validTex != null && baseTextureRequiresShaderSrgbDecode
    val key = MirrorMaterialKey.of(
        mirrorLocalId = mirrorLocalId,
        app = app,
        textureNative = safeTextureNativeObject(validTex),
        resolved = resolved,
        khrBase = k,
        normalNative = safeTextureNativeObject(validNormal),
        khrNormal = kn,
        mrNative = safeTextureNativeObject(validMr),
        khrMr = km,
        legacyNormalUv = legacyNormalUv,
        normalMapIsRg8 = isRg8Normal,
        baseTextureRequiresShaderSrgbDecode = baseNeedsSrgbDecode,
        isolationKey = isolationKey,
    )
    return mirrorInstances.getOrPut(key) {
        mat.createInstance().also { created ->
            val uColor = LitMaterial.resolveMirrorColor(app, resolved)
            created.setParameter("uColor", uColor[0], uColor[1], uColor[2], uColor[3])
            created.setParameter("uRoughness", resolved.roughness)
            created.setParameter("uMetallic", resolved.metallic)
            created.setParameter(
                "uUseTexture",
                TextureRebindLogic.resolveLitColorUseFlag(validTex != null, baseNeedsSrgbDecode),
            )
            created.setParameter("uUvXform", app.repeatU, app.repeatV, app.offsetU, app.offsetV)
            created.setUvRotationParameter("uRotation", app.rotation)
            created.setParameter("uKhrXform", k.offsetU, k.offsetV, k.scaleU, k.scaleV)
            created.setUvRotationParameter("uKhrRotation", k.rotation)
            created.setParameter("uTexture", validTex ?: white, sampler)
            trackTextureBinding(validTex, created, CacheKind.MIRROR, key, "uTexture", "uUseTexture")

            val normalModeFlag = TextureRebindLogic.resolveNormalMapUseFlag(
                hasTexture = validNormal != null,
                isTwoChannelNormal = isRg8Normal,
            )
            created.setParameter("uUseNormalMap", normalModeFlag)
            created.setParameter("uNormalScale", resolved.normalScale)
            created.setParameter("uLegacyNormalUv", if (legacyNormalUv) 1f else 0f)
            created.setParameter("uKhrNormalXform", kn.offsetU, kn.offsetV, kn.scaleU, kn.scaleV)
            created.setUvRotationParameter("uKhrNormalRotation", kn.rotation)
            created.setParameter("uNormalMap", validNormal ?: white, sampler)
            trackTextureBinding(validNormal, created, CacheKind.MIRROR, key, "uNormalMap", "uUseNormalMap")

            val legacySpec = resolved.legacySpecular
            created.setParameter("uUseMetallicRoughnessMap", if (validMr != null) 1f else 0f)
            created.setParameter("uLegacySpecularMode", if (legacySpec != null) 1f else 0f)
            created.setParameter(
                "uSpecColor",
                legacySpec?.specColorR ?: 1f,
                legacySpec?.specColorG ?: 1f,
                legacySpec?.specColorB ?: 1f,
            )
            created.setParameter("uSpecExp", legacySpec?.normalizedSpecExp ?: 0f)
            created.setParameter("uEnvIntensity", legacySpec?.normalizedEnvIntensity ?: 0f)
            created.setParameter("uKhrMrXform", km.offsetU, km.offsetV, km.scaleU, km.scaleV)
            created.setUvRotationParameter("uKhrMrRotation", km.rotation)
            created.setParameter("uMetallicRoughnessMap", validMr ?: white, sampler)
            trackTextureBinding(validMr, created, CacheKind.MIRROR, key, "uMetallicRoughnessMap", "uUseMetallicRoughnessMap")

            created.setDoubleSided(resolved.doubleSided)

            if (fogStateCache.ready && mat.hasParameter("uWaterFogColor")) {
                applyPrimWaterFog(
                    created,
                    fogStateCache.color,
                    fogStateCache.density,
                    fogStateCache.ks,
                    fogStateCache.waterHeight,
                )
            }
            if (aerialFogStateCache.ready && mat.hasParameter("uAerialFogParams")) {
                applyAerialFogParams(created)
            }
            if (underwaterCausticsStateCache.strength > 0f && hasUnderwaterCausticsParam(mat)) {
                applyUnderwaterCausticsParams(created)
            }

            val isActive = mirrorBindingState.isActiveFor(mirrorLocalId)
            applyMirrorToInstance(
                mi = created,
                mirrorTexture = if (isActive) mirrorBindingState.currentTexture else null,
                mirrorMatrix = if (isActive) mirrorBindingState.currentMatrix else null,
                strength = mirrorBindingState.currentStrength,
                maxLod = if (isActive) mirrorBindingState.currentMaxLod else 0f,
            )
            applyIblDiffuseShToInstance(created)
        }
    }
}

internal fun Materials.bindPlanarMirrorMapImpl(
    texture: Texture?,
    mirrorMatrix: FloatArray?,
    activeMirrorLocalId: Long?,
    strength: Float,
    maxLod: Float,
) {
    val validTexture = texture?.takeIf { safeTextureNativeObject(it) != 0L }
    val changed = mirrorBindingState.update(
        texture = validTexture,
        mirrorMatrix = mirrorMatrix,
        activeMirrorLocalId = activeMirrorLocalId,
        strength = strength,
        maxLod = maxLod,
    )
    if (!changed) return

    val effectiveActiveId = mirrorBindingState.activeMirrorLocalId
    val effectiveTexture = mirrorBindingState.currentTexture
    val effectiveMatrix = if (mirrorBindingState.hasCurrentMatrix) mirrorBindingState.currentMatrix else null
    val safeStrength = mirrorBindingState.currentStrength
    val safeMaxLod = mirrorBindingState.currentMaxLod
    for ((key, mi) in mirrorInstances.entries) {
        if (safeMaterialNativeObject(mi) != 0L) {
            if (effectiveActiveId != null && key.mirrorLocalId == effectiveActiveId) {
                applyMirrorToInstance(mi, effectiveTexture, effectiveMatrix, safeStrength, safeMaxLod)
            } else {
                applyMirrorToInstance(mi, null, null, safeStrength, 0f)
            }
        }
    }
}

internal data class SubsurfaceUniforms(
    val thickness: Float,
    val power: Float,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
)

internal fun resolveDispersion(resolved: ResolvedPbr): Float = resolved.dispersion.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f

internal fun resolveIridescenceFactor(resolved: ResolvedPbr): Float = resolved.iridescenceFactor.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f

internal fun resolveIridescenceIor(resolved: ResolvedPbr): Float = resolved.iridescenceIor.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: GltfMaterial.DEFAULT_IRIDESCENCE_IOR

internal fun resolveIridescenceThicknessMin(resolved: ResolvedPbr): Float = resolved.iridescenceThicknessMinimum
    .takeIf { it.isFinite() }
    ?.coerceAtLeast(0f)
    ?: GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MINIMUM

internal fun resolveIridescenceThickness(
    resolved: ResolvedPbr,
    hasBoundThicknessTexture: Boolean = false,
): Float {
    val maxNm = resolved.iridescenceThicknessMaximum
        .takeIf { it.isFinite() }
        ?.coerceAtLeast(0f)
        ?: GltfMaterial.DEFAULT_IRIDESCENCE_THICKNESS_MAXIMUM
    if (hasBoundThicknessTexture || TextureSlot.IRIDESCENCE_THICKNESS !in resolved.textures) {
        return maxNm
    }
    val minNm = resolveIridescenceThicknessMin(resolved)
    return 0.5f * (minNm + maxNm)
}

internal fun resolveDiffuseTransmissionFactor(resolved: ResolvedPbr): Float = resolved.diffuseTransmissionFactor.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f

internal fun resolveDiffuseTransmissionColorChannel(resolved: ResolvedPbr, index: Int): Float = resolved.diffuseTransmissionColorFactor.getOrElse(index) { 1f }.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f

/**
 * Returns Filament `subsurface` shader uniforms for classic system avatar and non-PBR BoM skin
 * (`avatar_skin_sss` / `avatar_skin_sss_mask`).
 *
 * Explicit glTF 2.0 `KHR_materials_diffuse_transmission` materials are shaded natively via
 * `material.diffuseTransmission` / `material.diffuseTransmissionColor` on all lit shaders
 * (`prim_lit*` and `prim_lit_ext*`), keeping subsurface shaders dedicated to skin defaults.
 */
internal fun resolveSubsurfaceUniforms(): SubsurfaceUniforms = SubsurfaceUniforms(
    thickness = DEFAULT_SKIN_SUBSURFACE_THICKNESS,
    power = DEFAULT_SKIN_SUBSURFACE_POWER,
    colorR = DEFAULT_SKIN_SUBSURFACE_COLOR_R,
    colorG = DEFAULT_SKIN_SUBSURFACE_COLOR_G,
    colorB = DEFAULT_SKIN_SUBSURFACE_COLOR_B,
)
