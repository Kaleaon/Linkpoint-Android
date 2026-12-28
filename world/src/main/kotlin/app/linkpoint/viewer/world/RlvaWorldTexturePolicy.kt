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
