package app.linkpoint.core.tools

import java.util.UUID

/**
 * Active RLVa `@camtextures` / `@camtextures:<uuid>` texture override state.
 *
 * When [active] is `true` and [textureId] is `null`, world object textures are blanked
 * (untextured solid surface). When [textureId] is non-null, world object faces render with
 * that texture asset UUID.
 */
data class RlvaCameraTextureOverride(
    val active: Boolean,
    val textureId: UUID? = null,
)

/**
 * Explicit, fail-closed allowlist of RLVa-safe debug setting names for `@setdebug_*` and
 * `@getdebug_*` commands.
 *
 * Only non-sensitive graphics and rendering settings are permitted; credentials, endpoints,
 * trust policies, and arbitrary preference keys are strictly excluded.
 */
object RlvaDebugSettingAllowlist {
    const val RENDER_FAR_CLIP = "renderfarclip"
    const val RENDER_RESOLUTION_DIVISOR = "renderresolutiondivisor"
    const val RENDER_VOLUME_LOD_FACTOR = "rendervolumelodfactor"
    const val RENDER_AVATAR_MAX_COMPLEXITY = "renderavatarmaxcomplexity"
    const val RENDER_AVATAR_MAX_NON_IMPOSTORS = "renderavatarmaxnonimpostors"
    const val RENDER_GLOW = "renderglow"
    const val RENDER_SHADOW_DETAIL = "rendershadowdetail"
    const val RENDER_AVATAR_PHYSICS_LOD_FACTOR = "renderavatarphysicslodfactor"
    const val RENDER_FOG_RATIO = "renderfogratio"

    val ALLOWED_KEYS: Set<String> = setOf(
        RENDER_FAR_CLIP,
        RENDER_RESOLUTION_DIVISOR,
        RENDER_VOLUME_LOD_FACTOR,
        RENDER_AVATAR_MAX_COMPLEXITY,
        RENDER_AVATAR_MAX_NON_IMPOSTORS,
        RENDER_GLOW,
        RENDER_SHADOW_DETAIL,
        RENDER_AVATAR_PHYSICS_LOD_FACTOR,
        RENDER_FOG_RATIO,
    )

    /** Normalize an incoming RLVa debug setting suffix to its canonical lowercase allowlist key, or `null` if disallowed. */
    fun canonicalKey(rawSettingName: String): String? {
        val normalized = rawSettingName.trim().lowercase()
        return normalized.takeIf { it in ALLOWED_KEYS }
    }

    /** True if [rawSettingName] is on the explicit RLVa-safe debug setting allowlist. */
    fun isAllowed(rawSettingName: String): Boolean = canonicalKey(rawSettingName) != null
}

/**
 * Host-registered bridge allowing `core` to read, apply, and roll back allowlisted RLVa
 * `@setdebug_*` / `@getdebug_*` settings without depending on Android `SharedPreferences` or
 * `viewer-data`.
 */
interface RlvaDebugSettingBridge {
    /** Apply a session-scoped debug setting override for [sourceObjectId]. Returns `true` if applied. */
    fun setDebugSetting(
        sourceObjectId: UUID,
        settingName: String,
        rawValue: String,
    ): Boolean

    /** Read the current string representation of an allowlisted debug setting, or `null` if disallowed/unavailable. */
    fun getDebugSetting(settingName: String): String?

    /** Restore session-scoped debug setting overrides owned by [sourceObjectId] matching [filter] (or all when blank). */
    fun restoreForObject(
        sourceObjectId: UUID,
        filter: String = "",
    )

    /** Restore all session-scoped debug setting overrides across all issuing objects. */
    fun restoreAll()
}

private const val RLVA_MIN_HOVER_HEIGHT_METERS = -2.0f
private const val RLVA_MAX_HOVER_HEIGHT_METERS = 2.0f

/**
 * Parse RLVa `@adjustheight:<distance>[;<factor>[;<delta>]]=force` option into a finite hover
 * height in meters clamped to `[-2.0, +2.0]`, or `null` when malformed/non-finite.
 * An empty option resets hover height to `0f`.
 */
internal fun parseRlvaAdjustHeightMeters(option: String): Float? {
    val trimmed = option.trim()
    if (trimmed.isEmpty()) return 0f
    val parts = trimmed.split(';')
    if (parts.size > 3) return null
    val distance = parts[0].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
    val factor = if (parts.size >= 2 && parts[1].isNotBlank()) {
        parts[1].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
    } else {
        1f
    }
    val delta = if (parts.size >= 3 && parts[2].isNotBlank()) {
        parts[2].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
    } else {
        0f
    }
    val computed = distance * factor + delta
    if (!computed.isFinite()) return null
    return computed.coerceIn(RLVA_MIN_HOVER_HEIGHT_METERS, RLVA_MAX_HOVER_HEIGHT_METERS)
}

internal fun resolveRlvaMaxCameraDistanceMeters(store: RlvaRestrictionStore): Float? {
    var limit: Float? = null
    store.forEachRestrictionKey { k ->
        val raw = when {
            k.startsWith("camdistmax:") -> k.substringAfter(':')
            k.startsWith("setcam_distmax:") -> k.substringAfter(':')
            else -> return@forEachRestrictionKey
        }
        val d = raw.toFloatOrNull()
        if (d != null && d.isFinite() && d >= 0f) {
            limit = minOf(limit ?: d, d)
        }
    }
    return limit
}

internal fun resolveRlvaMinCameraDistanceMeters(store: RlvaRestrictionStore): Float? {
    var limit: Float? = null
    store.forEachRestrictionKey { k ->
        val raw = when {
            k.startsWith("camdistmin:") -> k.substringAfter(':')
            k.startsWith("setcam_distmin:") -> k.substringAfter(':')
            else -> return@forEachRestrictionKey
        }
        val d = raw.toFloatOrNull()
        if (d != null && d.isFinite() && d >= 0f) {
            limit = maxOf(limit ?: d, d)
        }
    }
    return limit
}

internal fun resolveRlvaMinCameraZoomFactor(store: RlvaRestrictionStore): Float? {
    var limit: Float? = null
    store.forEachRestrictionKey { k ->
        if (k.startsWith("camzoommin:")) {
            val z = k.substringAfter(':').toFloatOrNull()
            if (z != null && z.isFinite() && z > 0f) {
                limit = maxOf(limit ?: z, z)
            }
        }
    }
    return limit
}

internal fun resolveRlvaMaxCameraZoomFactor(store: RlvaRestrictionStore): Float? {
    var limit: Float? = null
    store.forEachRestrictionKey { k ->
        if (k.startsWith("camzoommax:")) {
            val z = k.substringAfter(':').toFloatOrNull()
            if (z != null && z.isFinite() && z > 0f) {
                limit = minOf(limit ?: z, z)
            }
        }
    }
    return limit
}

internal fun resolveRlvaMinCameraFovRadians(store: RlvaRestrictionStore): Float? {
    var limit: Float? = null
    store.forEachRestrictionKey { k ->
        if (k.startsWith("setcam_fovmin:")) {
            val rad = k.substringAfter(':').toFloatOrNull()
            if (rad != null && rad.isFinite() && rad > 0f) {
                limit = maxOf(limit ?: rad, rad)
            }
        }
    }
    return limit
}

internal fun resolveRlvaMaxCameraFovRadians(store: RlvaRestrictionStore): Float? {
    var limit: Float? = null
    store.forEachRestrictionKey { k ->
        if (k.startsWith("setcam_fovmax:")) {
            val rad = k.substringAfter(':').toFloatOrNull()
            if (rad != null && rad.isFinite() && rad > 0f) {
                limit = minOf(limit ?: rad, rad)
            }
        }
    }
    return limit
}

internal fun resolveRlvaMaxAvatarVisibleDistanceMeters(store: RlvaRestrictionStore): Float? {
    var limit: Float? = null
    store.forEachRestrictionKey { k ->
        if (k == "camavdist") {
            limit = minOf(limit ?: 0f, 0f)
        } else if (k.startsWith("camavdist:")) {
            val d = k.substringAfter(':').toFloatOrNull()
            if (d != null && d.isFinite() && d >= 0f) {
                limit = minOf(limit ?: d, d)
            }
        }
    }
    return limit
}

internal fun resolveRlvaCameraTextureOverride(store: RlvaRestrictionStore): RlvaCameraTextureOverride? {
    var active = false
    var bareActive = false
    var explicitUuid: UUID? = null
    val matchingKeys = ArrayList<String>()
    store.forEachRestrictionKey { k ->
        if (k == "camtextures" || k.startsWith("camtextures:")) {
            matchingKeys += k
        }
    }
    if (matchingKeys.isEmpty()) return null
    matchingKeys.sort()
    for (k in matchingKeys) {
        active = true
        if (k == "camtextures") {
            bareActive = true
        } else if (explicitUuid == null) {
            val rawOpt = k.substringAfter(':').trim()
            if (rawOpt.isNotEmpty()) {
                explicitUuid = runCatching { UUID.fromString(rawOpt) }.getOrNull()
            }
        }
    }
    if (!active) return null
    return RlvaCameraTextureOverride(
        active = true,
        textureId = if (bareActive && explicitUuid == null) null else explicitUuid,
    )
}

internal fun resolveRlvaMinDistanceLimitMeters(
    store: RlvaRestrictionStore,
    behaviour: String,
    defaultMeters: Float,
): Float? {
    var limit: Float? = null
    val prefix = "$behaviour:"
    store.forEachRestrictionKey { k ->
        if (k == behaviour) {
            limit = minOf(limit ?: defaultMeters, defaultMeters)
        } else if (k.startsWith(prefix)) {
            val d = k.substringAfter(':').toFloatOrNull()
            if (d != null && d.isFinite() && d >= 0f) {
                limit = minOf(limit ?: d, d)
            }
        }
    }
    return limit
}
