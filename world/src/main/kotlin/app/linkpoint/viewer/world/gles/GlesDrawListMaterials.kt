package app.linkpoint.viewer.world.gles

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.effectiveSlotTexture
import app.linkpoint.viewer.world.LitMaterial
import app.linkpoint.viewer.world.SubsurfaceUniforms
import app.linkpoint.viewer.world.resolveDiffuseAlphaEmissiveMask
import app.linkpoint.viewer.world.resolveDiffuseTransmissionColorChannel
import app.linkpoint.viewer.world.resolveDiffuseTransmissionFactor
import app.linkpoint.viewer.world.resolveLegacyNormalUv
import app.linkpoint.viewer.world.resolveLegacySpecularMode
import app.linkpoint.viewer.world.resolveSubsurfaceUniforms
import java.util.UUID

private val GLES_IDENTITY_TEXTURE_TRANSFORM = TextureTransform()

/**
 * Resolve the effective ambient-occlusion texture UUID for a GLES draw item on ES 3.0.
 *
 * Returns `null` on ES 2.0, for ARC JellyDolls, or when no explicit glTF 2.0 PBR material is
 * present. Resolves Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels through
 * [AvatarAppearanceResolver.resolveSecondaryTexture] when the face belongs to an avatar attachment.
 */
internal fun resolveGlesOcclusionTextureId(
    isEs3: Boolean,
    isJelly: Boolean,
    pbr: ResolvedPbr?,
    mediaTextureId: UUID? = null,
    hasOwnerAvatar: Boolean = false,
    ownerAppearance: AvatarAppearanceState? = null,
    ownerAvatarTextures: TextureEntry? = null,
    localBomOverride: ((Int) -> UUID?)? = null,
): UUID? {
    if (!isEs3 || isJelly || pbr == null) return null
    val rawOcclusionId = effectiveSlotTexture(pbr, TextureSlot.OCCLUSION, mediaTextureId)
    return AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawOcclusionId,
        hasOwnerAvatar = hasOwnerAvatar,
        state = ownerAppearance,
        avatarObjectTextures = ownerAvatarTextures,
        localBomOverride = localBomOverride,
    )
}

/**
 * Resolve the effective glTF `KHR_materials_specular` packed RGBA texture UUID for a GLES draw item
 * on ES 3.0.
 *
 * Returns `null` on ES 2.0, for ARC JellyDolls, or when no explicit glTF 2.0 PBR material is
 * present. Resolves Bakes on Mesh (`IMG_USE_BAKED_*`) sentinels through
 * [AvatarAppearanceResolver.resolveSecondaryTexture] when the face belongs to an avatar attachment.
 */
internal fun resolveGlesSpecularTextureId(
    isEs3: Boolean,
    isJelly: Boolean,
    pbr: ResolvedPbr?,
    mediaTextureId: UUID? = null,
    hasOwnerAvatar: Boolean = false,
    ownerAppearance: AvatarAppearanceState? = null,
    ownerAvatarTextures: TextureEntry? = null,
    localBomOverride: ((Int) -> UUID?)? = null,
): UUID? {
    if (!isEs3 || isJelly || pbr == null) return null
    val rawSpecularId = effectiveSlotTexture(pbr, TextureSlot.SPECULAR, mediaTextureId)
    return AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawSpecularId,
        hasOwnerAvatar = hasOwnerAvatar,
        state = ownerAppearance,
        avatarObjectTextures = ownerAvatarTextures,
        localBomOverride = localBomOverride,
    )
}

/**
 * Resolved extended glTF 2.0 PBR secondary texture UUIDs for GLES ES 3.0 extended shaders
 * (`PRIM_LIT_EXT` / `RIGGED_MESH_EXT`), with Bakes on Mesh sentinels resolved when applicable.
 */
internal data class GlesResolvedExtendedPbrTextures(
    val clearcoatTextureId: UUID? = null,
    val clearcoatRoughnessTextureId: UUID? = null,
    val clearcoatNormalTextureId: UUID? = null,
    val sheenColorTextureId: UUID? = null,
    val sheenRoughnessTextureId: UUID? = null,
    val anisotropyTextureId: UUID? = null,
    val diffuseTransmissionTextureId: UUID? = null,
    val diffuseTransmissionColorTextureId: UUID? = null,
)

/**
 * Resolve all extended glTF 2.0 PBR texture UUIDs (`clearcoat`, `clearcoatRoughness`,
 * `clearcoatNormal`, `sheenColor`, `sheenRoughness`, `anisotropy`) for a GLES face on ES 3.0,
 * mirroring Filament's `WorldRendererSceneSyncMaterials` resolution and BoM secondary lookup.
 *
 * Returns all `null` fields on ES 2.0, for ARC JellyDolls, unlit/legacy faces, or when layered PBR
 * is disallowed.
 */
internal fun resolveGlesExtendedPbrTextures(
    isEs3: Boolean,
    isJelly: Boolean,
    pbr: ResolvedPbr?,
    allowClearcoatSheen: Boolean = true,
    hasOwnerAvatar: Boolean = false,
    ownerAppearance: AvatarAppearanceState? = null,
    ownerAvatarTextures: TextureEntry? = null,
    localBomOverride: ((Int) -> UUID?)? = null,
): GlesResolvedExtendedPbrTextures {
    if (!isEs3 || isJelly || !allowClearcoatSheen || pbr == null || pbr.unlit) {
        return GlesResolvedExtendedPbrTextures()
    }
    fun resolveSecondary(rawId: UUID?): UUID? = AvatarAppearanceResolver.resolveSecondaryTexture(
        id = rawId,
        hasOwnerAvatar = hasOwnerAvatar,
        state = ownerAppearance,
        avatarObjectTextures = ownerAvatarTextures,
        localBomOverride = localBomOverride,
    )
    return GlesResolvedExtendedPbrTextures(
        clearcoatTextureId = resolveSecondary(pbr.textures[TextureSlot.CLEARCOAT]),
        clearcoatRoughnessTextureId = resolveSecondary(pbr.textures[TextureSlot.CLEARCOAT_ROUGHNESS]),
        clearcoatNormalTextureId = resolveSecondary(pbr.textures[TextureSlot.CLEARCOAT_NORMAL]),
        sheenColorTextureId = resolveSecondary(pbr.textures[TextureSlot.SHEEN_COLOR]),
        sheenRoughnessTextureId = resolveSecondary(pbr.textures[TextureSlot.SHEEN_ROUGHNESS]),
        anisotropyTextureId = resolveSecondary(pbr.textures[TextureSlot.ANISOTROPY]),
        diffuseTransmissionTextureId = resolveSecondary(pbr.textures[TextureSlot.DIFFUSE_TRANSMISSION]),
        diffuseTransmissionColorTextureId = resolveSecondary(pbr.textures[TextureSlot.DIFFUSE_TRANSMISSION_COLOR]),
    )
}

/**
 * Resolve the 3-mode `uPbrMapFlags.w` occlusion selector for a GLES draw item, matching
 * Filament's [LitMaterial.resolveOcclusionMode]:
 * - [LitMaterial.OCCLUSION_MODE_NONE] (`0f`): no occlusion map, legacy specular, or zero strength.
 * - [LitMaterial.OCCLUSION_MODE_PACKED_ORM] (`1f`): occlusion shares the bound MR texture and KHR transform.
 * - [LitMaterial.OCCLUSION_MODE_SEPARATE] (`2f`): standalone or separately transformed occlusion map on unit 8.
 */
internal fun resolveGlesOcclusionMode(item: GlesDrawItem<*>): Float = LitMaterial.resolveOcclusionMode(
    hasLegacySpecular = item.legacySpecularMode,
    occlusionStrength = item.occlusionStrength,
    mrNative = if (item.hasMrMap && item.mrTexGlId != 0) item.mrTexGlId.toLong() else 0L,
    khrMr = item.mrKhr ?: GLES_IDENTITY_TEXTURE_TRANSFORM,
    occlusionNative = if (item.hasOcclusionMap && item.occlusionTexGlId != 0) item.occlusionTexGlId.toLong() else 0L,
    khrOcclusion = item.occlusionKhr ?: GLES_IDENTITY_TEXTURE_TRANSFORM,
)

/**
 * Pure-Kotlin resolved PBR / legacy `RenderMaterials` parameters for one GLES world face.
 */
internal data class GlesResolvedFaceMaterial(
    val effectivePbr: ResolvedPbr? = null,
    val isPbr: Boolean = false,
    val metallic: Float = 0f,
    val roughness: Float = 0.85f,
    val emissiveR: Float = 0f,
    val emissiveG: Float = 0f,
    val emissiveB: Float = 0f,
    val normalScale: Float = 1f,
    val occlusionStrength: Float = 0f,
    val ior: Float = app.linkpoint.core.scene.GltfMaterial.DEFAULT_IOR,
    val specularFactor: Float = 1f,
    val specularColorR: Float = 1f,
    val specularColorG: Float = 1f,
    val specularColorB: Float = 1f,
    val clearcoatFactor: Float = 0f,
    val clearcoatRoughnessFactor: Float = 0f,
    val clearcoatNormalScale: Float = 1f,
    val sheenColorR: Float = 0f,
    val sheenColorG: Float = 0f,
    val sheenColorB: Float = 0f,
    val sheenRoughnessFactor: Float = 0f,
    val anisotropyStrength: Float = 0f,
    val anisotropyRotation: Float = 0f,
    val iridescenceFactor: Float = 0f,
    val iridescenceIor: Float = 1.3f,
    val iridescenceThickness: Float = 0f,
    val transmissionFactor: Float = 0f,
    val thicknessFactor: Float = 0f,
    val absorptionR: Float = 0f,
    val absorptionG: Float = 0f,
    val absorptionB: Float = 0f,
    val diffuseTransmissionSubsurface: Boolean = false,
    val subsurfaceThickness: Float = 0f,
    val subsurfacePower: Float = 0f,
    val subsurfaceColorR: Float = 0f,
    val subsurfaceColorG: Float = 0f,
    val subsurfaceColorB: Float = 0f,
    val specularChannelMask: Float = SpecularChannelMode.MASK_NONE,
    val doubleSided: Boolean = false,
    val baseKhr: TextureTransform? = null,
    val normalKhr: TextureTransform? = null,
    val mrKhr: TextureTransform? = null,
    val emissiveKhr: TextureTransform? = null,
    val occlusionKhr: TextureTransform? = null,
    val specularKhr: TextureTransform? = null,
    val transmissionKhr: TextureTransform? = null,
    val thicknessKhr: TextureTransform? = null,
    val clearcoatKhr: TextureTransform? = null,
    val clearcoatRoughnessKhr: TextureTransform? = null,
    val clearcoatNormalKhr: TextureTransform? = null,
    val sheenColorKhr: TextureTransform? = null,
    val sheenRoughnessKhr: TextureTransform? = null,
    val anisotropyKhr: TextureTransform? = null,
    val diffuseTransmissionKhr: TextureTransform? = null,
    val diffuseTransmissionColorKhr: TextureTransform? = null,
    val legacySpecularMode: Boolean = false,
    val legacyNormalUv: Boolean = false,
    val emissiveMask: Boolean = false,
    val specColorR: Float = 1f,
    val specColorG: Float = 1f,
    val specColorB: Float = 1f,
    val specExp: Float = 0f,
    val envIntensity: Float = 0f,
)

/**
 * Resolve effective PBR and legacy Blinn-Phong `RenderMaterials` parameters for one GLES face.
 *
 * Strict precedence:
 * 1. ARC JellyDolls (`isJelly == true`) suppress all PBR, legacy specular, and emissive-mask routing.
 * 2. Explicit glTF 2.0 PBR material or `0x4175` override ([pbr]) ignores all legacy fields.
 * 3. Non-jelly legacy `RenderMaterials` ([legacyMaterial]) converts via [LegacyMaterial.toDielectricPbr]
 *    and routes `normTransform` into `normalKhr`, `specTransform` into `mrKhr`, and specular/emissive
 *    mode flags via Filament's shared resolution helpers.
 * 4. When [pbrMaterialsEnabled] is `true`, non-jelly legacy `FaceAppearance` [shininess] (`1..3`) or
 *    [bumpiness] (`1..17`) routes through the existing dielectric PBR path (`metallic = 0.0f`,
 *    bounded roughness from [LegacySurfaceMaterial]).
 * 5. Plain non-material faces (and legacy shininess/bumpiness faces when [pbrMaterialsEnabled] is
 *    `false`) remain on the non-PBR path.
 */
internal fun resolveGlesFaceMaterial(
    pbr: ResolvedPbr?,
    legacyMaterial: LegacyMaterial?,
    isJelly: Boolean,
    shininess: Int = 0,
    bumpiness: Int = 0,
    pbrMaterialsEnabled: Boolean = true,
    allowClearcoatSheen: Boolean = true,
): GlesResolvedFaceMaterial {
    if (isJelly) return GlesResolvedFaceMaterial()
    val maskedShininess = LegacySurfaceMaterial.normalizedShininess(shininess)
    val hasLegacyBump = LegacySurfaceMaterial.isSupportedBump(bumpiness)
    val legacySurfaceFallbackPbr =
        if (pbrMaterialsEnabled && pbr == null && legacyMaterial == null && (maskedShininess != 0 || hasLegacyBump)) {
            LegacySurfaceMaterial.toDielectricPbr(maskedShininess, includeNone = true)
        } else {
            null
        }
    val effectivePbr = pbr ?: legacyMaterial?.toDielectricPbr() ?: legacySurfaceFallbackPbr
    val legacySpecularMode = resolveLegacySpecularMode(pbr, legacyMaterial, hud = false)
    val legacyNormalUv = resolveLegacyNormalUv(pbr, legacyMaterial, hud = false)
    val emissiveMask = resolveDiffuseAlphaEmissiveMask(pbr, legacyMaterial, hud = false)
    val legacySpec = if (legacySpecularMode) effectivePbr?.legacySpecular else null
    val resolvedEmissive = effectivePbr?.let { LitMaterial.resolveLitEmissive(it) }
    val enableLayeredPbr = !legacySpecularMode && allowClearcoatSheen
    val explicitLitPbr = if (!legacySpecularMode && pbr != null && !pbr.unlit) pbr else null
    val extendedLitPbr = if (enableLayeredPbr) explicitLitPbr else null
    val resolvedClearcoatNormalScale =
        extendedLitPbr?.clearcoatNormalScale?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 1f
    val resolvedAnisotropyStrength =
        extendedLitPbr?.anisotropyStrength?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val resolvedAnisotropyRotation =
        extendedLitPbr?.anisotropyRotation?.takeIf { it.isFinite() } ?: 0f
    val resolvedIridescenceFactor =
        extendedLitPbr?.iridescenceFactor?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val resolvedIridescenceIor =
        extendedLitPbr?.iridescenceIor?.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1.3f
    val resolvedIridescenceThickness =
        if (resolvedIridescenceFactor > 0f) {
            extendedLitPbr?.iridescenceThicknessMaximum?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        } else {
            0f
        }
    val resolvedTransmission =
        explicitLitPbr?.transmissionFactor?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    val resolvedThickness =
        explicitLitPbr?.thicknessFactor?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val resolvedAbsorption =
        if (explicitLitPbr != null && resolvedTransmission > 0f) {
            explicitLitPbr.computeAbsorption()
        } else {
            null
        }
    val hasDiffuseTransmissionSubsurface =
        explicitLitPbr != null &&
            explicitLitPbr.diffuseTransmissionFactor.isFinite() &&
            explicitLitPbr.diffuseTransmissionFactor > 0f
    val resolvedSss =
        if (hasDiffuseTransmissionSubsurface) {
            resolveGlesDiffuseTransmissionSubsurfaceUniforms(explicitLitPbr)
        } else {
            null
        }
    return GlesResolvedFaceMaterial(
        effectivePbr = effectivePbr,
        isPbr = effectivePbr != null,
        metallic = effectivePbr?.metallic ?: 0f,
        roughness = effectivePbr?.roughness ?: 0.85f,
        emissiveR = resolvedEmissive?.get(0) ?: 0f,
        emissiveG = resolvedEmissive?.get(1) ?: 0f,
        emissiveB = resolvedEmissive?.get(2) ?: 0f,
        normalScale = effectivePbr?.normalScale ?: 1f,
        occlusionStrength = effectivePbr?.occlusionStrength ?: 0f,
        ior = effectivePbr?.ior ?: app.linkpoint.core.scene.GltfMaterial.DEFAULT_IOR,
        specularFactor = effectivePbr?.specularFactor ?: 1f,
        specularColorR = effectivePbr?.specularColorFactor?.getOrElse(0) { 1f } ?: 1f,
        specularColorG = effectivePbr?.specularColorFactor?.getOrElse(1) { 1f } ?: 1f,
        specularColorB = effectivePbr?.specularColorFactor?.getOrElse(2) { 1f } ?: 1f,
        clearcoatFactor = if (enableLayeredPbr) (effectivePbr?.clearcoatFactor ?: 0f).coerceIn(0f, 1f) else 0f,
        clearcoatRoughnessFactor = if (enableLayeredPbr) (effectivePbr?.clearcoatRoughnessFactor ?: 0f).coerceIn(0f, 1f) else 0f,
        clearcoatNormalScale = resolvedClearcoatNormalScale,
        sheenColorR = if (enableLayeredPbr) (effectivePbr?.sheenColorFactor?.getOrElse(0) { 0f } ?: 0f).coerceIn(0f, 1f) else 0f,
        sheenColorG = if (enableLayeredPbr) (effectivePbr?.sheenColorFactor?.getOrElse(1) { 0f } ?: 0f).coerceIn(0f, 1f) else 0f,
        sheenColorB = if (enableLayeredPbr) (effectivePbr?.sheenColorFactor?.getOrElse(2) { 0f } ?: 0f).coerceIn(0f, 1f) else 0f,
        sheenRoughnessFactor = if (enableLayeredPbr) (effectivePbr?.sheenRoughnessFactor ?: 0f).coerceIn(0f, 1f) else 0f,
        anisotropyStrength = resolvedAnisotropyStrength,
        anisotropyRotation = resolvedAnisotropyRotation,
        iridescenceFactor = resolvedIridescenceFactor,
        iridescenceIor = resolvedIridescenceIor,
        iridescenceThickness = resolvedIridescenceThickness,
        transmissionFactor = resolvedTransmission,
        thicknessFactor = resolvedThickness,
        absorptionR = resolvedAbsorption?.get(0) ?: 0f,
        absorptionG = resolvedAbsorption?.get(1) ?: 0f,
        absorptionB = resolvedAbsorption?.get(2) ?: 0f,
        diffuseTransmissionSubsurface = hasDiffuseTransmissionSubsurface,
        subsurfaceThickness = resolvedSss?.thickness ?: 0f,
        subsurfacePower = resolvedSss?.power ?: 0f,
        subsurfaceColorR = resolvedSss?.colorR ?: 0f,
        subsurfaceColorG = resolvedSss?.colorG ?: 0f,
        subsurfaceColorB = resolvedSss?.colorB ?: 0f,
        specularChannelMask = effectivePbr?.specularChannelMode?.shaderMask ?: SpecularChannelMode.MASK_NONE,
        doubleSided = effectivePbr?.doubleSided == true,
        baseKhr = effectivePbr?.transforms?.get(TextureSlot.BASE_COLOR),
        normalKhr = effectivePbr?.transforms?.get(TextureSlot.NORMAL),
        mrKhr = effectivePbr?.transforms?.get(TextureSlot.METALLIC_ROUGHNESS) ?: legacySpec?.specTransform,
        emissiveKhr = effectivePbr?.transforms?.get(TextureSlot.EMISSIVE),
        occlusionKhr = effectivePbr?.transforms?.get(TextureSlot.OCCLUSION),
        specularKhr = effectivePbr?.transforms?.get(TextureSlot.SPECULAR),
        transmissionKhr = explicitLitPbr?.transmissionTextureTransform,
        thicknessKhr = explicitLitPbr?.thicknessTextureTransform,
        clearcoatKhr = extendedLitPbr?.transforms?.get(TextureSlot.CLEARCOAT),
        clearcoatRoughnessKhr = extendedLitPbr?.transforms?.get(TextureSlot.CLEARCOAT_ROUGHNESS),
        clearcoatNormalKhr = extendedLitPbr?.transforms?.get(TextureSlot.CLEARCOAT_NORMAL),
        sheenColorKhr = extendedLitPbr?.transforms?.get(TextureSlot.SHEEN_COLOR),
        sheenRoughnessKhr = extendedLitPbr?.transforms?.get(TextureSlot.SHEEN_ROUGHNESS),
        anisotropyKhr = extendedLitPbr?.transforms?.get(TextureSlot.ANISOTROPY),
        diffuseTransmissionKhr = extendedLitPbr?.transforms?.get(TextureSlot.DIFFUSE_TRANSMISSION),
        diffuseTransmissionColorKhr = extendedLitPbr?.transforms?.get(TextureSlot.DIFFUSE_TRANSMISSION_COLOR),
        legacySpecularMode = legacySpecularMode,
        legacyNormalUv = legacyNormalUv,
        emissiveMask = emissiveMask,
        specColorR = legacySpec?.specColorR ?: 1f,
        specColorG = legacySpec?.specColorG ?: 1f,
        specColorB = legacySpec?.specColorB ?: 1f,
        specExp = legacySpec?.normalizedSpecExp ?: 0f,
        envIntensity = legacySpec?.normalizedEnvIntensity ?: 0f,
    )
}

/**
 * Prune expired media textures, drain queued [ObjectMediaPlayback.MediaFrameEvent]s, upload each
 * dirty rect into [textures], mark successful creations on [session], and invalidate
 * [retainedDrawCache] whenever a media texture is newly created or replaced.
 *
 * Must be called on the active EGL render thread after `makeCurrent` succeeds.
 *
 * @return `true` if at least one media texture was newly created or replaced.
 */
internal fun <T> drainAndUploadGlesMediaFrames(
    session: ViewerSession,
    textures: GlesTextureCache,
    retainedDrawCache: RetainedGlesDrawCache<T>,
    nowMs: Long = System.currentTimeMillis(),
): Boolean = drainAndUploadGlesMediaFrames(
    drainFrames = session::drainMediaFrames,
    mediaImplFor = session::mediaImplFor,
    markMediaTextureCreated = session::markMediaTextureCreated,
    textures = textures,
    retainedDrawCache = retainedDrawCache,
    nowMs = nowMs,
    drainParcelVideoFrames = session::drainParcelVideoFrames,
    drainParcelVideoEvictions = session::drainParcelVideoEvictions,
)

/**
 * Core per-frame GLES media drain-and-upload pump decoupled from [ViewerSession] for direct JVM
 * behavioral testing.
 *
 * Must be called on the active EGL render thread after `makeCurrent` succeeds.
 *
 * @return `true` if at least one media texture was newly created, replaced, or evicted.
 */
internal fun <T> drainAndUploadGlesMediaFrames(
    drainFrames: () -> List<ObjectMediaPlayback.MediaFrameEvent>,
    mediaImplFor: (UUID, Int) -> ObjectMediaPlayback.MediaImplState?,
    markMediaTextureCreated: (UUID, Int) -> Unit,
    textures: GlesTextureCache,
    retainedDrawCache: RetainedGlesDrawCache<T>,
    nowMs: Long = System.currentTimeMillis(),
    drainParcelVideoFrames: () -> List<ObjectMediaPlayback.ParcelVideoFrameEvent> = { emptyList() },
    drainParcelVideoEvictions: () -> Set<UUID> = { emptySet() },
): Boolean {
    textures.pruneMediaTextures(nowMs)
    var mediaTextureCreatedOrReplaced = false
    for (event in drainFrames()) {
        try {
            val impl = mediaImplFor(event.objectId, event.faceIndex) ?: continue
            val previousGlId = textures.peekResident(impl.mediaTextureId)?.glId
            if (textures.updateMediaFrame(
                    id = impl.mediaTextureId,
                    frameData = event.frame,
                    backgroundColorArgb = impl.backgroundColorArgb,
                    clearFirst = impl.needsNewTexture,
                )
            ) {
                markMediaTextureCreated(event.objectId, event.faceIndex)
                val currentGlId = textures.peekResident(impl.mediaTextureId)?.glId
                if (previousGlId != currentGlId) {
                    mediaTextureCreatedOrReplaced = true
                }
            }
        } finally {
            event.frame.release()
        }
    }
    for (evictId in drainParcelVideoEvictions()) {
        if (textures.evictMedia(evictId)) {
            mediaTextureCreatedOrReplaced = true
        }
    }
    for (event in drainParcelVideoFrames()) {
        try {
            val wasResident = textures.hasResidentMedia(event.mediaId)
            val previousGlId = textures.peekResident(event.mediaId)?.glId
            if (textures.updateMediaFrame(
                    id = event.mediaId,
                    frameData = event.frame,
                    backgroundColorArgb = event.backgroundColorArgb,
                    clearFirst = event.clearFirst,
                )
            ) {
                val currentGlId = textures.peekResident(event.mediaId)?.glId
                if (!wasResident || event.clearFirst || previousGlId != currentGlId) {
                    mediaTextureCreatedOrReplaced = true
                }
            }
        } finally {
            event.frame.release()
        }
    }
    if (mediaTextureCreatedOrReplaced) {
        retainedDrawCache.invalidate()
    }
    return mediaTextureCreatedOrReplaced
}

/**
 * Derives GLES subsurface fallback uniforms from a resolved PBR material authoring
 * `KHR_materials_diffuse_transmission` (`diffuseTransmissionFactor > 0`).
 *
 * Unlike Filament 1.82.0 lit shaders (which support native `material.diffuseTransmission`), the
 * GLES fallback renderer maps `diffuseTransmissionFactor`, `diffuseTransmissionColorFactor`, and
 * `thicknessFactor` onto its subsurface approximation uniforms.
 */
internal fun resolveGlesDiffuseTransmissionSubsurfaceUniforms(resolved: ResolvedPbr): SubsurfaceUniforms {
    val dtFactor = resolveDiffuseTransmissionFactor(resolved)
    if (dtFactor <= 0f) {
        return resolveSubsurfaceUniforms()
    }
    val volumeThickness = resolved.thicknessFactor.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val volumeAttenuation = 1f / (1f + volumeThickness)
    val effectiveTransmission = (dtFactor * volumeAttenuation).coerceIn(0f, 1f)
    val subsurfaceThickness = (1f - effectiveTransmission).coerceIn(0f, 1f)
    val subsurfacePower = (2.0f + volumeThickness.coerceAtMost(4f) * 2.5f).coerceAtLeast(0.001f)
    return SubsurfaceUniforms(
        thickness = subsurfaceThickness,
        power = subsurfacePower,
        colorR = resolveDiffuseTransmissionColorChannel(resolved, 0),
        colorG = resolveDiffuseTransmissionColorChannel(resolved, 1),
        colorB = resolveDiffuseTransmissionColorChannel(resolved, 2),
    )
}

/**
 * Returns `true` for explicit glTF 2.0 PBR faces authoring `KHR_materials_diffuse_transmission`
 * (`diffuseTransmissionFactor > 0`) that should enable the GLES subsurface approximation when
 * rendered on opaque or masked lit paths and [allowExtendedPbrPasses] is `true`.
 */
internal fun isGlesPbrDiffuseTransmissionSubsurfaceFace(
    pbr: ResolvedPbr?,
    hud: Boolean = false,
    fullbright: Boolean = false,
    allowExtendedPbrPasses: Boolean = true,
): Boolean = allowExtendedPbrPasses &&
    !hud &&
    !fullbright &&
    pbr != null &&
    !pbr.unlit &&
    pbr.diffuseTransmissionFactor.isFinite() &&
    pbr.diffuseTransmissionFactor > 0f
