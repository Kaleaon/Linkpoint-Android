package app.linkpoint.viewer.world

import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedAvatarTexture
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SKIN_PBR
import app.linkpoint.viewer.world.WorldRenderer.Companion.INVISIBLE_APPEARANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.WHITE_APPEARANCE
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import java.util.UUID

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
