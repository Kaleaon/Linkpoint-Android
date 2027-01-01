package app.linkpoint.viewer.world.gles

import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.viewer.world.LitMaterial
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import java.util.UUID

/**
 * Pure-Kotlin color-space bridge between CPU draw items and OpenGL ES 3.0 / ES 2.0 shaders.
 *
 * Keeps [GlesDrawItem] backend-agnostic so [RetainedGlesDrawCache] stays valid across frames:
 * PBR faces store linear RGB (matching [LitMaterial.resolveLitColor]), non-PBR/jelly faces stay in
 * display-sRGB, and alpha stays linear on all paths. Display-space ES 2.0 shaders receive
 * CPU-encoded sRGB uniforms at upload time without adding fragment shader ALU transfer functions.
 */
object GlesPbrColorSpace {
    private val JELLY_TINT_SRGB = floatArrayOf(0.55f, 0.62f, 0.72f, 1f)
    private val DEFAULT_WHITE_RGBA = floatArrayOf(1f, 1f, 1f, 1f)

    fun resolveDrawColor(
        app: FaceAppearance?,
        pbr: ResolvedPbr?,
        isJelly: Boolean,
        legacyMaterial: LegacyMaterial? = null,
    ): FloatArray {
        if (isJelly) return JELLY_TINT_SRGB.copyOf()
        val effectivePbr = pbr ?: legacyMaterial?.toDielectricPbr()
        if (effectivePbr != null) {
            if (app != null) {
                return LitMaterial.resolveLitColor(app, effectivePbr)
            }
            val linearWhite = DynamicSH.srgbToLinear(1.0).toFloat()
            return floatArrayOf(
                linearWhite * effectivePbr.baseColor.getOrElse(0) { 1f },
                linearWhite * effectivePbr.baseColor.getOrElse(1) { 1f },
                linearWhite * effectivePbr.baseColor.getOrElse(2) { 1f },
                effectivePbr.baseColor.getOrElse(3) { 1f },
            )
        }
        val rgba = app?.color ?: DEFAULT_WHITE_RGBA
        return floatArrayOf(
            rgba.getOrElse(0) { 1f },
            rgba.getOrElse(1) { 1f },
            rgba.getOrElse(2) { 1f },
            rgba.getOrElse(3) { 1f },
        )
    }

    fun <T> resolveColorUniform(
        item: GlesDrawItem<T>,
        isEs3Shader: Boolean,
        outRgba: FloatArray,
    ) {
        if (!isEs3Shader && (item.isPbr || item.legacySpecularMode)) {
            outRgba[0] = linearChannelToSrgb(item.colorR)
            outRgba[1] = linearChannelToSrgb(item.colorG)
            outRgba[2] = linearChannelToSrgb(item.colorB)
        } else {
            outRgba[0] = item.colorR
            outRgba[1] = item.colorG
            outRgba[2] = item.colorB
        }
        outRgba[3] = item.colorA
    }

    fun <T> resolveEmissiveUniform(
        item: GlesDrawItem<T>,
        isEs3Shader: Boolean,
        outRgb: FloatArray,
    ) {
        if (!isEs3Shader && (item.emissiveR > 0f || item.emissiveG > 0f || item.emissiveB > 0f)) {
            outRgb[0] = linearChannelToSrgb(item.emissiveR)
            outRgb[1] = linearChannelToSrgb(item.emissiveG)
            outRgb[2] = linearChannelToSrgb(item.emissiveB)
        } else {
            outRgb[0] = item.emissiveR
            outRgb[1] = item.emissiveG
            outRgb[2] = item.emissiveB
        }
    }

    private fun linearChannelToSrgb(channel: Float): Float = if (!(channel > 0f)) 0f else DynamicSH.linearToSrgb(channel.toDouble()).toFloat()
}

/**
 * Rebinds or clears [oldGlId] across all diffuse and PBR texture slots in [items] in place,
 * keeping `textureFlipY`, `normalTexFlipY`, `mrTexFlipY`, and `emissiveTexFlipY` synchronized
 * with [replacementFlipY] on replacement and resetting matched flip flags to `false` on clear.
 *
 * Returns `true` if at least one item in [items] referenced [oldGlId].
 */
fun <T> rebindOrClearDrawItemsTexture(
    items: MutableList<GlesDrawItem<T>>,
    oldGlId: Int,
    replacementGlId: Int?,
    whiteTextureId: Int,
    replacementFlipY: Boolean = false,
    replacementIsSrgb: Boolean = false,
): Boolean {
    if (oldGlId == 0) return false
    val replacement = replacementGlId?.takeIf { it != 0 }
    if (replacement == oldGlId) return false
    var updated = false
    for (i in items.indices) {
        val item = items[i]
        val matchDiffuse = item.textureGlId == oldGlId
        val matchNormal = item.normalTexGlId == oldGlId
        val matchMr = item.mrTexGlId == oldGlId
        val matchEmissive = item.emissiveTexGlId == oldGlId
        val matchOcclusion = item.occlusionTexGlId == oldGlId
        val matchSpecular = item.specularTexGlId == oldGlId
        val matchTransThick = item.transmissionThicknessTexGlId == oldGlId
        val matchClearcoat = item.clearcoatTexGlId == oldGlId
        val matchClearcoatNormal = item.clearcoatNormalTexGlId == oldGlId
        val matchSheen = item.sheenTexGlId == oldGlId
        val matchAnisotropy = item.anisotropyTexGlId == oldGlId
        if (!matchDiffuse &&
            !matchNormal &&
            !matchMr &&
            !matchEmissive &&
            !matchOcclusion &&
            !matchSpecular &&
            !matchTransThick &&
            !matchClearcoat &&
            !matchClearcoatNormal &&
            !matchSheen &&
            !matchAnisotropy
        ) {
            continue
        }
        updated = true
        items[i] =
            if (replacement != null) {
                item.copy(
                    textureGlId = if (matchDiffuse) replacement else item.textureGlId,
                    normalTexGlId = if (matchNormal) replacement else item.normalTexGlId,
                    mrTexGlId = if (matchMr) replacement else item.mrTexGlId,
                    emissiveTexGlId = if (matchEmissive) replacement else item.emissiveTexGlId,
                    occlusionTexGlId = if (matchOcclusion) replacement else item.occlusionTexGlId,
                    specularTexGlId = if (matchSpecular) replacement else item.specularTexGlId,
                    transmissionThicknessTexGlId = if (matchTransThick) replacement else item.transmissionThicknessTexGlId,
                    clearcoatTexGlId = if (matchClearcoat) replacement else item.clearcoatTexGlId,
                    clearcoatNormalTexGlId = if (matchClearcoatNormal) replacement else item.clearcoatNormalTexGlId,
                    sheenTexGlId = if (matchSheen) replacement else item.sheenTexGlId,
                    anisotropyTexGlId = if (matchAnisotropy) replacement else item.anisotropyTexGlId,
                    textureFlipY = if (matchDiffuse) replacementFlipY else item.textureFlipY,
                    normalTexFlipY = if (matchNormal) replacementFlipY else item.normalTexFlipY,
                    mrTexFlipY = if (matchMr) replacementFlipY else item.mrTexFlipY,
                    emissiveTexFlipY = if (matchEmissive) replacementFlipY else item.emissiveTexFlipY,
                    occlusionTexFlipY = if (matchOcclusion) replacementFlipY else item.occlusionTexFlipY,
                    specularTexFlipY = if (matchSpecular) replacementFlipY else item.specularTexFlipY,
                    transmissionThicknessTexFlipY = if (matchTransThick) replacementFlipY else item.transmissionThicknessTexFlipY,
                    clearcoatTexFlipY = if (matchClearcoat) replacementFlipY else item.clearcoatTexFlipY,
                    clearcoatNormalTexFlipY = if (matchClearcoatNormal) replacementFlipY else item.clearcoatNormalTexFlipY,
                    sheenTexFlipY = if (matchSheen) replacementFlipY else item.sheenTexFlipY,
                    anisotropyTexFlipY = if (matchAnisotropy) replacementFlipY else item.anisotropyTexFlipY,
                    textureIsSrgb = if (matchDiffuse) replacementIsSrgb else item.textureIsSrgb,
                    emissiveTexIsSrgb = if (matchEmissive) replacementIsSrgb else item.emissiveTexIsSrgb,
                    specularTexIsSrgb = if (matchSpecular) replacementIsSrgb else item.specularTexIsSrgb,
                    sheenTexIsSrgb = if (matchSheen) replacementIsSrgb else item.sheenTexIsSrgb,
                )
            } else {
                item.copy(
                    textureGlId = if (matchDiffuse) whiteTextureId else item.textureGlId,
                    normalTexGlId = if (matchNormal) 0 else item.normalTexGlId,
                    mrTexGlId = if (matchMr) 0 else item.mrTexGlId,
                    emissiveTexGlId = if (matchEmissive) 0 else item.emissiveTexGlId,
                    occlusionTexGlId = if (matchOcclusion) 0 else item.occlusionTexGlId,
                    specularTexGlId = if (matchSpecular) 0 else item.specularTexGlId,
                    transmissionThicknessTexGlId = if (matchTransThick) 0 else item.transmissionThicknessTexGlId,
                    clearcoatTexGlId = if (matchClearcoat) 0 else item.clearcoatTexGlId,
                    clearcoatNormalTexGlId = if (matchClearcoatNormal) 0 else item.clearcoatNormalTexGlId,
                    sheenTexGlId = if (matchSheen) 0 else item.sheenTexGlId,
                    anisotropyTexGlId = if (matchAnisotropy) 0 else item.anisotropyTexGlId,
                    hasNormalMap = if (matchNormal) false else item.hasNormalMap,
                    hasMrMap = if (matchMr) false else item.hasMrMap,
                    hasEmissiveMap = if (matchEmissive) false else item.hasEmissiveMap,
                    hasOcclusionMap = if (matchOcclusion) false else item.hasOcclusionMap,
                    hasSpecularMap = if (matchSpecular) false else item.hasSpecularMap,
                    hasTransmissionThicknessMap = if (matchTransThick) false else item.hasTransmissionThicknessMap,
                    hasClearcoatMap = if (matchClearcoat) false else item.hasClearcoatMap,
                    hasClearcoatNormalMap = if (matchClearcoatNormal) false else item.hasClearcoatNormalMap,
                    hasSheenMap = if (matchSheen) false else item.hasSheenMap,
                    hasAnisotropyMap = if (matchAnisotropy) false else item.hasAnisotropyMap,
                    textureFlipY = if (matchDiffuse) false else item.textureFlipY,
                    normalTexFlipY = if (matchNormal) false else item.normalTexFlipY,
                    mrTexFlipY = if (matchMr) false else item.mrTexFlipY,
                    emissiveTexFlipY = if (matchEmissive) false else item.emissiveTexFlipY,
                    occlusionTexFlipY = if (matchOcclusion) false else item.occlusionTexFlipY,
                    specularTexFlipY = if (matchSpecular) false else item.specularTexFlipY,
                    transmissionThicknessTexFlipY = if (matchTransThick) false else item.transmissionThicknessTexFlipY,
                    clearcoatTexFlipY = if (matchClearcoat) false else item.clearcoatTexFlipY,
                    clearcoatNormalTexFlipY = if (matchClearcoatNormal) false else item.clearcoatNormalTexFlipY,
                    sheenTexFlipY = if (matchSheen) false else item.sheenTexFlipY,
                    anisotropyTexFlipY = if (matchAnisotropy) false else item.anisotropyTexFlipY,
                    textureIsSrgb = if (matchDiffuse) false else item.textureIsSrgb,
                    emissiveTexIsSrgb = if (matchEmissive) false else item.emissiveTexIsSrgb,
                    specularTexIsSrgb = if (matchSpecular) false else item.specularTexIsSrgb,
                    sheenTexIsSrgb = if (matchSheen) false else item.sheenTexIsSrgb,
                    specularChannelMask = if (matchSpecular) SpecularChannelMode.MASK_NONE else item.specularChannelMask,
                    transmissionThicknessChannelMask =
                    if (matchTransThick) TransmissionThicknessChannelMask.NONE else item.transmissionThicknessChannelMask,
                    clearcoatChannelMask =
                    if (matchClearcoat) ClearcoatChannelMask.NONE else item.clearcoatChannelMask,
                    sheenChannelMask =
                    if (matchSheen) SheenChannelMask.NONE else item.sheenChannelMask,
                    diffuseTransmissionChannelMask =
                    if (matchSheen) DiffuseTransmissionChannelMask.NONE else item.diffuseTransmissionChannelMask,
                )
            }
    }
    return updated
}

/**
 * Incrementally updates texture bindings on [items] in place for textures that finished uploading.
 *
 * - When [uploadedIds] is non-null, only slots whose tracked UUID is contained in [uploadedIds]
 *   are queried via [resolveBinding].
 * - When [uploadedIds] is `null` (used after predictive preload warmups where individual warmed
 *   UUIDs are not enumerated), only currently unbound slots (`textureGlId == whiteTextureId` or
 *   `isSilhouette` for diffuse; `0` for normal/MR/emissive) are queried via [resolveBinding].
 *
 * Returns a [GlesTextureRebindResult] indicating how many items changed, whether any item flipped
 * from opaque to transparent (`bucketChanged`), whether an opaque sort key (`alphaCutoff > 0f`)
 * changed, or whether a structural change (`isSilhouette`, `isFullyTransparent`, or
 * [GlesDiffuseAlphaPolicy.REBUILD_ON_ALPHA]) requires a full draw-list rebuild.
 */
fun <T> applyUploadedTexturesToDrawItems(
    items: MutableList<GlesDrawItem<T>>,
    uploadedIds: Set<UUID>?,
    whiteTextureId: Int = 0,
    resolveBinding: (UUID, GlesTextureSlot) -> GlesResolvedTextureBinding?,
    onGlIdBound: ((Int) -> Unit)? = null,
    onItemBecameTransparent: ((Long) -> Unit)? = null,
    onRegionItemBecameTransparent: ((Long, Long) -> Unit)? = null,
): GlesTextureRebindResult {
    if (items.isEmpty()) return GlesTextureRebindResult()
    if (uploadedIds != null && uploadedIds.isEmpty()) return GlesTextureRebindResult()

    var updatedCount = 0
    var requiresFullRebuild = false
    var bucketChanged = false
    var opaqueSortKeyChanged = false

    for (i in items.indices) {
        val item = items[i]
        val diffId = item.diffuseTextureId
        val normId = item.normalTextureId
        val mrId = item.mrTextureId
        val emisId = item.emissiveTextureId
        val occId = item.occlusionTextureId
        val specId = item.specularTextureId
        val transThickId = item.transmissionThicknessTextureId
        val clearcoatId = item.clearcoatTextureId
        val clearcoatNormalId = item.clearcoatNormalTextureId
        val sheenId = item.sheenTextureId
        val anisotropyId = item.anisotropyTextureId

        val checkDiffuse =
            diffId != null &&
                if (uploadedIds != null) {
                    diffId in uploadedIds
                } else {
                    item.textureGlId == whiteTextureId || item.isSilhouette
                }
        val checkNormal =
            normId != null &&
                if (uploadedIds != null) {
                    normId in uploadedIds
                } else {
                    item.normalTexGlId == 0
                }
        val checkMr =
            mrId != null &&
                if (uploadedIds != null) {
                    mrId in uploadedIds
                } else {
                    item.mrTexGlId == 0
                }
        val checkEmissive =
            emisId != null &&
                if (uploadedIds != null) {
                    emisId in uploadedIds
                } else {
                    item.emissiveTexGlId == 0
                }
        val checkOcclusion =
            occId != null &&
                if (uploadedIds != null) {
                    occId in uploadedIds
                } else {
                    item.occlusionTexGlId == 0
                }
        val checkSpecular =
            specId != null &&
                if (uploadedIds != null) {
                    specId in uploadedIds
                } else {
                    item.specularTexGlId == 0
                }
        val checkTransThick =
            transThickId != null &&
                if (uploadedIds != null) {
                    transThickId in uploadedIds
                } else {
                    item.transmissionThicknessTexGlId == 0
                }
        val checkClearcoat =
            clearcoatId != null &&
                if (uploadedIds != null) {
                    clearcoatId in uploadedIds
                } else {
                    item.clearcoatTexGlId == 0
                }
        val checkClearcoatNormal =
            clearcoatNormalId != null &&
                if (uploadedIds != null) {
                    clearcoatNormalId in uploadedIds
                } else {
                    item.clearcoatNormalTexGlId == 0
                }
        val checkSheen =
            sheenId != null &&
                if (uploadedIds != null) {
                    sheenId in uploadedIds
                } else {
                    item.sheenTexGlId == 0
                }
        val checkAnisotropy =
            anisotropyId != null &&
                if (uploadedIds != null) {
                    anisotropyId in uploadedIds
                } else {
                    item.anisotropyTexGlId == 0
                }

        if (
            !checkDiffuse &&
            !checkNormal &&
            !checkMr &&
            !checkEmissive &&
            !checkOcclusion &&
            !checkSpecular &&
            !checkTransThick &&
            !checkClearcoat &&
            !checkClearcoatNormal &&
            !checkSheen &&
            !checkAnisotropy
        ) {
            continue
        }

        var newTexGlId = item.textureGlId
        var newTexFlipY = item.textureFlipY
        var newTexIsSrgb = item.textureIsSrgb
        var newColorR = item.colorR
        var newColorG = item.colorG
        var newColorB = item.colorB
        var newAlphaCutoff = item.alphaCutoff
        var newIsTransparent = item.isTransparent
        var newAvatarSkinSubsurface = item.avatarSkinSubsurface
        var newPbrDiffuseTransmissionSubsurface = item.pbrDiffuseTransmissionSubsurface
        var newUsesAvatarPlaceholder = item.usesAvatarPlaceholderTint
        var newNormalGlId = item.normalTexGlId
        var newHasNormalMap = item.hasNormalMap
        var newNormalFlipY = item.normalTexFlipY
        var newMrGlId = item.mrTexGlId
        var newHasMrMap = item.hasMrMap
        var newMrFlipY = item.mrTexFlipY
        var newEmissiveGlId = item.emissiveTexGlId
        var newHasEmissiveMap = item.hasEmissiveMap
        var newEmissiveFlipY = item.emissiveTexFlipY
        var newEmissiveIsSrgb = item.emissiveTexIsSrgb
        var newOcclusionGlId = item.occlusionTexGlId
        var newHasOcclusionMap = item.hasOcclusionMap
        var newOcclusionFlipY = item.occlusionTexFlipY
        var newSpecularGlId = item.specularTexGlId
        var newHasSpecularMap = item.hasSpecularMap
        var newSpecularFlipY = item.specularTexFlipY
        var newSpecularIsSrgb = item.specularTexIsSrgb
        var newSpecularChannelMask = item.specularChannelMask
        var newTransThickGlId = item.transmissionThicknessTexGlId
        var newHasTransThickMap = item.hasTransmissionThicknessMap
        var newTransThickFlipY = item.transmissionThicknessTexFlipY
        var newTransThickChannelMask = item.transmissionThicknessChannelMask
        var newClearcoatGlId = item.clearcoatTexGlId
        var newHasClearcoatMap = item.hasClearcoatMap
        var newClearcoatFlipY = item.clearcoatTexFlipY
        var newClearcoatChannelMask = item.clearcoatChannelMask
        var newClearcoatNormalGlId = item.clearcoatNormalTexGlId
        var newHasClearcoatNormalMap = item.hasClearcoatNormalMap
        var newClearcoatNormalFlipY = item.clearcoatNormalTexFlipY
        var newSheenGlId = item.sheenTexGlId
        var newHasSheenMap = item.hasSheenMap
        var newSheenFlipY = item.sheenTexFlipY
        var newSheenIsSrgb = item.sheenTexIsSrgb
        var newSheenChannelMask = item.sheenChannelMask
        var newDiffuseTransmissionChannelMask = item.diffuseTransmissionChannelMask
        var newAnisotropyGlId = item.anisotropyTexGlId
        var newHasAnisotropyMap = item.hasAnisotropyMap
        var newAnisotropyFlipY = item.anisotropyTexFlipY
        var itemChanged = false

        if (checkDiffuse) {
            val binding = resolveBinding(diffId, GlesTextureSlot.DIFFUSE)
            if (binding != null && binding.glId != 0) {
                if (item.isSilhouette || binding.isFullyTransparent) {
                    requiresFullRebuild = true
                } else {
                    if (newTexGlId != binding.glId || newTexFlipY != binding.isTopDown || newTexIsSrgb != binding.isSrgb) {
                        newTexGlId = binding.glId
                        newTexFlipY = binding.isTopDown
                        newTexIsSrgb = binding.isSrgb
                        itemChanged = true
                    }
                    onGlIdBound?.invoke(binding.glId)
                    if (newUsesAvatarPlaceholder) {
                        newColorR = 1f
                        newColorG = 1f
                        newColorB = 1f
                        newUsesAvatarPlaceholder = false
                        itemChanged = true
                    }
                    if (binding.hasAlpha) {
                        when (item.diffuseAlphaPolicy) {
                            GlesDiffuseAlphaPolicy.FIXED -> Unit

                            GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA -> {
                                if (!newIsTransparent) {
                                    newIsTransparent = true
                                    newAvatarSkinSubsurface = false
                                    newPbrDiffuseTransmissionSubsurface = false
                                    bucketChanged = true
                                    itemChanged = true
                                    if (item.regionHandle == 0L) {
                                        onItemBecameTransparent?.invoke(item.localId)
                                    }
                                    onRegionItemBecameTransparent?.invoke(item.regionHandle, item.localId)
                                }
                            }

                            GlesDiffuseAlphaPolicy.AVATAR_MASK_ON_ALPHA -> {
                                if (newAlphaCutoff <= 0f) {
                                    newAlphaCutoff = 0.5f
                                    opaqueSortKeyChanged = true
                                    itemChanged = true
                                }
                            }

                            GlesDiffuseAlphaPolicy.REBUILD_ON_ALPHA -> {
                                requiresFullRebuild = true
                            }
                        }
                    }
                }
            }
        }

        if (checkNormal) {
            val binding = resolveBinding(normId, GlesTextureSlot.NORMAL)
            if (binding != null && binding.glId != 0) {
                if (newNormalGlId != binding.glId || !newHasNormalMap || newNormalFlipY != binding.isTopDown) {
                    newNormalGlId = binding.glId
                    newHasNormalMap = true
                    newNormalFlipY = binding.isTopDown
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (checkMr) {
            val binding = resolveBinding(mrId, GlesTextureSlot.METALLIC_ROUGHNESS)
            if (binding != null && binding.glId != 0) {
                if (newMrGlId != binding.glId || !newHasMrMap || newMrFlipY != binding.isTopDown) {
                    newMrGlId = binding.glId
                    newHasMrMap = true
                    newMrFlipY = binding.isTopDown
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (checkEmissive) {
            val binding = resolveBinding(emisId, GlesTextureSlot.EMISSIVE)
            if (binding != null && binding.glId != 0) {
                if (
                    newEmissiveGlId != binding.glId ||
                    !newHasEmissiveMap ||
                    newEmissiveFlipY != binding.isTopDown ||
                    newEmissiveIsSrgb != binding.isSrgb
                ) {
                    newEmissiveGlId = binding.glId
                    newHasEmissiveMap = true
                    newEmissiveFlipY = binding.isTopDown
                    newEmissiveIsSrgb = binding.isSrgb
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (checkOcclusion) {
            val binding = resolveBinding(occId, GlesTextureSlot.OCCLUSION)
            if (binding != null && binding.glId != 0) {
                if (newOcclusionGlId != binding.glId || !newHasOcclusionMap || newOcclusionFlipY != binding.isTopDown) {
                    newOcclusionGlId = binding.glId
                    newHasOcclusionMap = true
                    newOcclusionFlipY = binding.isTopDown
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (checkSpecular) {
            val binding = resolveBinding(specId, GlesTextureSlot.SPECULAR)
            if (binding != null && binding.glId != 0) {
                val resolvedMask =
                    if (newSpecularChannelMask > 0.5f) {
                        newSpecularChannelMask
                    } else {
                        item.pendingSpecularChannelMask
                    }
                if (resolvedMask <= 0.5f) {
                    requiresFullRebuild = true
                } else {
                    if (
                        newSpecularGlId != binding.glId ||
                        !newHasSpecularMap ||
                        newSpecularFlipY != binding.isTopDown ||
                        newSpecularIsSrgb != binding.isSrgb ||
                        newSpecularChannelMask != resolvedMask
                    ) {
                        newSpecularGlId = binding.glId
                        newHasSpecularMap = true
                        newSpecularFlipY = binding.isTopDown
                        newSpecularIsSrgb = binding.isSrgb
                        newSpecularChannelMask = resolvedMask
                        itemChanged = true
                    }
                    onGlIdBound?.invoke(binding.glId)
                }
            }
        }

        if (checkTransThick) {
            val binding = resolveBinding(transThickId, GlesTextureSlot.TRANSMISSION_THICKNESS)
            if (binding != null && binding.glId != 0) {
                val resolvedMask =
                    if (newTransThickChannelMask > 0.5f) {
                        newTransThickChannelMask
                    } else {
                        item.pendingTransmissionThicknessChannelMask
                    }
                if (resolvedMask <= 0.5f) {
                    requiresFullRebuild = true
                } else {
                    if (
                        newTransThickGlId != binding.glId ||
                        !newHasTransThickMap ||
                        newTransThickFlipY != binding.isTopDown ||
                        newTransThickChannelMask != resolvedMask
                    ) {
                        newTransThickGlId = binding.glId
                        newHasTransThickMap = true
                        newTransThickFlipY = binding.isTopDown
                        newTransThickChannelMask = resolvedMask
                        itemChanged = true
                    }
                    onGlIdBound?.invoke(binding.glId)
                }
            }
        }

        if (checkClearcoat) {
            val binding = resolveBinding(clearcoatId, GlesTextureSlot.CLEARCOAT)
            if (binding != null && binding.glId != 0) {
                val resolvedMask =
                    if (newClearcoatChannelMask > 0.5f) {
                        newClearcoatChannelMask
                    } else {
                        item.pendingClearcoatChannelMask
                    }
                if (resolvedMask <= 0.5f) {
                    requiresFullRebuild = true
                } else {
                    if (
                        newClearcoatGlId != binding.glId ||
                        !newHasClearcoatMap ||
                        newClearcoatFlipY != binding.isTopDown ||
                        newClearcoatChannelMask != resolvedMask
                    ) {
                        if (!newHasClearcoatMap) opaqueSortKeyChanged = true
                        newClearcoatGlId = binding.glId
                        newHasClearcoatMap = true
                        newClearcoatFlipY = binding.isTopDown
                        newClearcoatChannelMask = resolvedMask
                        itemChanged = true
                    }
                    onGlIdBound?.invoke(binding.glId)
                }
            }
        }

        if (checkClearcoatNormal) {
            val binding = resolveBinding(clearcoatNormalId, GlesTextureSlot.CLEARCOAT_NORMAL)
            if (binding != null && binding.glId != 0) {
                if (
                    newClearcoatNormalGlId != binding.glId ||
                    !newHasClearcoatNormalMap ||
                    newClearcoatNormalFlipY != binding.isTopDown
                ) {
                    if (!newHasClearcoatNormalMap) opaqueSortKeyChanged = true
                    newClearcoatNormalGlId = binding.glId
                    newHasClearcoatNormalMap = true
                    newClearcoatNormalFlipY = binding.isTopDown
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (checkSheen) {
            val binding = resolveBinding(sheenId, GlesTextureSlot.SHEEN)
            if (binding != null && binding.glId != 0) {
                val resolvedSheenMask =
                    if (newSheenChannelMask > 0.5f) {
                        newSheenChannelMask
                    } else {
                        item.pendingSheenChannelMask
                    }
                val resolvedDtMask =
                    if (resolvedSheenMask > 0.5f) {
                        DiffuseTransmissionChannelMask.NONE
                    } else if (newDiffuseTransmissionChannelMask > 0.5f) {
                        newDiffuseTransmissionChannelMask
                    } else {
                        item.pendingDiffuseTransmissionChannelMask
                    }
                if (resolvedSheenMask <= 0.5f && resolvedDtMask <= 0.5f) {
                    requiresFullRebuild = true
                } else {
                    if (
                        newSheenGlId != binding.glId ||
                        !newHasSheenMap ||
                        newSheenFlipY != binding.isTopDown ||
                        newSheenIsSrgb != binding.isSrgb ||
                        newSheenChannelMask != resolvedSheenMask ||
                        newDiffuseTransmissionChannelMask != resolvedDtMask
                    ) {
                        if (!newHasSheenMap) opaqueSortKeyChanged = true
                        newSheenGlId = binding.glId
                        newHasSheenMap = true
                        newSheenFlipY = binding.isTopDown
                        newSheenIsSrgb = binding.isSrgb
                        newSheenChannelMask = resolvedSheenMask
                        newDiffuseTransmissionChannelMask = resolvedDtMask
                        itemChanged = true
                    }
                    onGlIdBound?.invoke(binding.glId)
                }
            }
        }

        if (checkAnisotropy) {
            val binding = resolveBinding(anisotropyId, GlesTextureSlot.ANISOTROPY)
            if (binding != null && binding.glId != 0) {
                if (
                    newAnisotropyGlId != binding.glId ||
                    !newHasAnisotropyMap ||
                    newAnisotropyFlipY != binding.isTopDown
                ) {
                    if (!newHasAnisotropyMap) opaqueSortKeyChanged = true
                    newAnisotropyGlId = binding.glId
                    newHasAnisotropyMap = true
                    newAnisotropyFlipY = binding.isTopDown
                    itemChanged = true
                }
                onGlIdBound?.invoke(binding.glId)
            }
        }

        if (itemChanged) {
            updatedCount++
            items[i] =
                item.copy(
                    textureGlId = newTexGlId,
                    colorR = newColorR,
                    colorG = newColorG,
                    colorB = newColorB,
                    alphaCutoff = newAlphaCutoff,
                    isTransparent = newIsTransparent,
                    avatarSkinSubsurface = newAvatarSkinSubsurface,
                    pbrDiffuseTransmissionSubsurface = newPbrDiffuseTransmissionSubsurface,
                    normalTexGlId = newNormalGlId,
                    mrTexGlId = newMrGlId,
                    emissiveTexGlId = newEmissiveGlId,
                    occlusionTexGlId = newOcclusionGlId,
                    specularTexGlId = newSpecularGlId,
                    transmissionThicknessTexGlId = newTransThickGlId,
                    clearcoatTexGlId = newClearcoatGlId,
                    clearcoatNormalTexGlId = newClearcoatNormalGlId,
                    sheenTexGlId = newSheenGlId,
                    anisotropyTexGlId = newAnisotropyGlId,
                    hasNormalMap = newHasNormalMap,
                    hasMrMap = newHasMrMap,
                    hasEmissiveMap = newHasEmissiveMap,
                    hasOcclusionMap = newHasOcclusionMap,
                    hasSpecularMap = newHasSpecularMap,
                    hasTransmissionThicknessMap = newHasTransThickMap,
                    hasClearcoatMap = newHasClearcoatMap,
                    hasClearcoatNormalMap = newHasClearcoatNormalMap,
                    hasSheenMap = newHasSheenMap,
                    hasAnisotropyMap = newHasAnisotropyMap,
                    textureFlipY = newTexFlipY,
                    normalTexFlipY = newNormalFlipY,
                    mrTexFlipY = newMrFlipY,
                    emissiveTexFlipY = newEmissiveFlipY,
                    occlusionTexFlipY = newOcclusionFlipY,
                    specularTexFlipY = newSpecularFlipY,
                    transmissionThicknessTexFlipY = newTransThickFlipY,
                    clearcoatTexFlipY = newClearcoatFlipY,
                    clearcoatNormalTexFlipY = newClearcoatNormalFlipY,
                    sheenTexFlipY = newSheenFlipY,
                    anisotropyTexFlipY = newAnisotropyFlipY,
                    textureIsSrgb = newTexIsSrgb,
                    emissiveTexIsSrgb = newEmissiveIsSrgb,
                    specularTexIsSrgb = newSpecularIsSrgb,
                    sheenTexIsSrgb = newSheenIsSrgb,
                    specularChannelMask = newSpecularChannelMask,
                    transmissionThicknessChannelMask = newTransThickChannelMask,
                    clearcoatChannelMask = newClearcoatChannelMask,
                    sheenChannelMask = newSheenChannelMask,
                    diffuseTransmissionChannelMask = newDiffuseTransmissionChannelMask,
                    usesAvatarPlaceholderTint = newUsesAvatarPlaceholder,
                )
        }
    }

    return GlesTextureRebindResult(
        updatedCount = updatedCount,
        requiresFullRebuild = requiresFullRebuild,
        bucketChanged = bucketChanged,
        opaqueSortKeyChanged = opaqueSortKeyChanged,
    )
}

/**
 * Reverse index mapping pending or preview world texture UUIDs to the region-scoped
 * [RegionObjectKey]s (`regionHandle`, `localId`) of drawn objects that depend on them.
 *
 * Intersecting newly uploaded texture UUIDs against this index ensures HUD, particle, and
 * unreferenced texture uploads perform zero draw-cache work while world uploads patch only
 * the K affected objects without cross-region `localId` collisions.
 */
class GlesPendingTextureIndex {
    private val textureToObjects = HashMap<UUID, HashSet<RegionObjectKey>>()
    private val objectToTextures = HashMap<RegionObjectKey, HashSet<UUID>>()
    private val recordedUploadedTextures = HashSet<UUID>()

    val isNotEmpty: Boolean
        get() = textureToObjects.isNotEmpty()

    val trackedTextureCount: Int
        get() = textureToObjects.size

    fun record(
        textureId: UUID,
        key: RegionObjectKey,
    ) {
        val objSet = textureToObjects.getOrPut(textureId) { HashSet(4) }
        val _ = objSet.add(key)
        val texSet = objectToTextures.getOrPut(key) { HashSet(4) }
        val _ = texSet.add(textureId)
    }

    fun clearObject(key: RegionObjectKey) {
        val texSet = objectToTextures.remove(key) ?: return
        for (texId in texSet) {
            val objSet = textureToObjects[texId] ?: continue
            val _ = objSet.remove(key)
            if (objSet.isEmpty()) {
                val _ = textureToObjects.remove(texId)
            }
        }
    }

    fun clear() {
        textureToObjects.clear()
        objectToTextures.clear()
        recordedUploadedTextures.clear()
    }

    /**
     * Record a successful asset upload regardless of which renderer pass triggered it.
     * Only remember textures currently awaited by retained draw items; unrelated uploads
     * need no object patch and cannot grow this set.
     */
    fun recordUploadedTexture(textureId: UUID) {
        if (textureId in textureToObjects) {
            val _ = recordedUploadedTextures.add(textureId)
        }
    }

    /** Consume pending upload notifications once, after their GPU uploads have completed. */
    fun collectRecordedUploads(outKeys: MutableSet<RegionObjectKey>): Boolean {
        val matched = collectAffectedObjects(recordedUploadedTextures, outKeys)
        recordedUploadedTextures.clear()
        return matched
    }

    /**
     * Collects all [RegionObjectKey]s affected by any texture UUID in [uploadedIds] into
     * [outKeys]. Returns `true` if at least one object was matched.
     */
    fun collectAffectedObjects(
        uploadedIds: Set<UUID>,
        outKeys: MutableSet<RegionObjectKey>,
    ): Boolean {
        if (uploadedIds.isEmpty() || textureToObjects.isEmpty()) return false
        var matched = false
        for (texId in uploadedIds) {
            val objSet = textureToObjects[texId] ?: continue
            for (key in objSet) {
                val _ = outKeys.add(key)
                matched = true
            }
        }
        return matched
    }
}

/**
 * Replaces all entries for `([regionHandle], [localId])` inside a flat [scratchItems] build list
 * with [newItems]. Used during a single-pass rebuild when foreground post-uploads finish
 * mid-rebuild so only the affected objects are rebuilt instead of running `buildDrawItems` a
 * second time.
 */
fun <T> spliceObjectItemsInScratch(
    scratchItems: MutableList<GlesDrawItem<T>>,
    localId: Long,
    newItems: List<GlesDrawItem<T>>,
    regionHandle: Long = 0L,
) {
    var writeIdx = 0
    for (readIdx in scratchItems.indices) {
        val item = scratchItems[readIdx]
        if (item.regionHandle != regionHandle || item.localId != localId) {
            if (writeIdx != readIdx) {
                scratchItems[writeIdx] = item
            }
            writeIdx++
        }
    }
    for (trimIdx in scratchItems.size - 1 downTo writeIdx) {
        val _ = scratchItems.removeAt(trimIdx)
    }
    for (i in newItems.indices) {
        val _ = scratchItems.add(newItems[i])
    }
}

/** Convenience overload of [spliceObjectItemsInScratch] accepting a [RegionObjectKey]. */
fun <T> spliceObjectItemsInScratch(
    scratchItems: MutableList<GlesDrawItem<T>>,
    key: RegionObjectKey,
    newItems: List<GlesDrawItem<T>>,
) {
    spliceObjectItemsInScratch(
        scratchItems = scratchItems,
        localId = key.localId,
        newItems = newItems,
        regionHandle = key.regionHandle,
    )
}

/**
 * Replaces all entries whose `(regionHandle, localId)` is in [replacedKeys] inside a flat
 * [scratchItems] build list with [newItems] in a single compaction pass.
 */
fun <T> spliceObjectsBatchInScratch(
    scratchItems: MutableList<GlesDrawItem<T>>,
    replacedKeys: Set<RegionObjectKey>,
    newItems: List<GlesDrawItem<T>>,
) {
    if (replacedKeys.isEmpty()) {
        for (i in newItems.indices) {
            val _ = scratchItems.add(newItems[i])
        }
        return
    }
    if (replacedKeys.size == 1) {
        val key = replacedKeys.first()
        spliceObjectItemsInScratch(
            scratchItems = scratchItems,
            localId = key.localId,
            newItems = newItems,
            regionHandle = key.regionHandle,
        )
        return
    }
    val keyLookup = RegionObjectKeyLookup(initialCapacity = (replacedKeys.size * 2).coerceAtLeast(16))
    keyLookup.populate(replacedKeys)
    var writeIdx = 0
    for (readIdx in scratchItems.indices) {
        val item = scratchItems[readIdx]
        if (!keyLookup.contains(item.regionHandle, item.localId)) {
            if (writeIdx != readIdx) {
                scratchItems[writeIdx] = item
            }
            writeIdx++
        }
    }
    for (trimIdx in scratchItems.size - 1 downTo writeIdx) {
        val _ = scratchItems.removeAt(trimIdx)
    }
    for (i in newItems.indices) {
        val _ = scratchItems.add(newItems[i])
    }
}
