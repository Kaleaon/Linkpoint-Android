package app.linkpoint.viewer.world

import app.linkpoint.core.tools.RlvaCameraTextureOverride
import java.util.UUID

/**
 * Resolve the effective base-color texture ID for a face while enforcing active RLVa
 * `@camtextures` / `@camtextures:<uuid>` restrictions on non-HUD world surfaces.
 *
 * HUDs are always exempt so worn controls remain readable.
 */
internal fun resolveRlvaEffectiveTextureId(
    baseTextureId: UUID?,
    override: RlvaCameraTextureOverride?,
    isHud: Boolean,
): UUID? {
    if (isHud || override == null || !override.active) return baseTextureId
    return override.textureId
}

/**
 * Return `true` when active RLVa `@camtextures` restrictions must suppress secondary material
 * maps (normal, metallic-roughness, occlusion, specular, emissive, Shared Media, and procedural
 * bump maps) on non-HUD world surfaces.
 */
internal fun shouldSuppressRlvaSecondaryMaps(
    override: RlvaCameraTextureOverride?,
    isHud: Boolean,
): Boolean = !isHud && override?.active == true

/**
 * Resolve a secondary material texture slot (normal, metallic-roughness, occlusion, specular,
 * or emissive) under RLVa `@camtextures`. Secondary maps are suppressed on non-HUD world surfaces
 * whenever `@camtextures` is active so original surface details cannot leak through.
 */
internal fun resolveRlvaSecondaryTextureId(
    textureId: UUID?,
    override: RlvaCameraTextureOverride?,
    isHud: Boolean,
): UUID? = if (shouldSuppressRlvaSecondaryMaps(override, isHud)) null else textureId

/**
 * Resolve a Shared Media texture ID under RLVa `@camtextures`. Non-HUD world Shared Media
 * surfaces are suppressed while `@camtextures` is active; HUDs remain exempt.
 */
internal fun resolveRlvaEffectiveMediaId(
    mediaId: UUID?,
    override: RlvaCameraTextureOverride?,
    isHud: Boolean,
): UUID? = if (shouldSuppressRlvaSecondaryMaps(override, isHud)) null else mediaId

/**
 * Resolve the effective baked texture ID for a classic avatar body slot under RLVa `@camtextures`
 * while preserving jellydoll, Bakes on Mesh hidden slots, mouselook head hiding, and invisible
 * texture semantics.
 */
internal fun resolveRlvaClassicAvatarTextureId(
    resolvedTextureId: UUID?,
    isJelly: Boolean,
    isHiddenByBomOrMouselook: Boolean,
    isInvisible: Boolean,
    override: RlvaCameraTextureOverride?,
): UUID? {
    if (isJelly || isHiddenByBomOrMouselook || isInvisible) return null
    return resolveRlvaEffectiveTextureId(resolvedTextureId, override, isHud = false)
}

/**
 * Resolve a terrain detail/base-color texture ID under RLVa `@camtextures`. Terrain is always a
 * non-HUD world surface.
 */
internal fun resolveRlvaTerrainDetailTextureId(
    baseTextureId: UUID?,
    override: RlvaCameraTextureOverride?,
): UUID? = resolveRlvaEffectiveTextureId(baseTextureId, override, isHud = false)

/**
 * Resolve a spotlight projector gobo texture ID under RLVa `@camtextures`. Spotlights are always
 * non-HUD world surfaces; when `@camtextures` is blank this returns `null` so the projector gobo
 * is suppressed and does not trigger unnecessary texture fetches.
 */
internal fun resolveRlvaSpotProjectorTextureId(
    projectorTextureId: UUID?,
    override: RlvaCameraTextureOverride?,
): UUID? = resolveRlvaEffectiveTextureId(projectorTextureId, override, isHud = false)
