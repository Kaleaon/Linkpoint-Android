package app.linkpoint.viewer

import app.linkpoint.core.tools.RlvaDebugSettingAllowlist
import app.linkpoint.core.tools.RlvaDebugSettingBridge
import app.linkpoint.viewer.data.DebugSettingRollback
import app.linkpoint.viewer.data.DebugSettingWriteResult
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.data.avatarPhysicsDetail
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.data.dynamicResolutionEnabled
import app.linkpoint.viewer.data.lodFactor
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.maxNonImpostorAvatars
import app.linkpoint.viewer.world.RenderSettingBounds
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Host-backed [RlvaDebugSettingBridge] connecting `core`'s allowlisted `@setdebug_*` / `@getdebug_*`
 * commands to [ViewerHostSettingsBackupController] with session-scoped automatic rollback.
 *
 * Only the non-sensitive graphics keys in [RlvaDebugSettingAllowlist] are accepted; all other
 * setting names are rejected fail-closed. Original preference snapshots are captured once before
 * the first RLVa override per key and restored when the issuing object clears/releases or when
 * RLVa is disabled / the session disconnects.
 */
internal class ViewerHostRlvaDebugSettingBridge(
    private val host: ViewerHost,
) : RlvaDebugSettingBridge {
    private val lock = Any()
    private val originalRollbacks = LinkedHashMap<String, DebugSettingRollback>()
    private val activeOverrides = LinkedHashMap<String, LinkedHashMap<UUID, TypedPrefValue>>()
    private val activeResolutionDivisors = LinkedHashMap<UUID, Float>()

    override fun setDebugSetting(
        sourceObjectId: UUID,
        settingName: String,
        rawValue: String,
    ): Boolean {
        val canonicalKey = RlvaDebugSettingAllowlist.canonicalKey(settingName) ?: return false
        val prefKey = prefKeyFor(canonicalKey) ?: return false
        val parsed = parseValueFor(canonicalKey, rawValue) ?: return false

        synchronized(lock) {
            val result = host.writeDebugSetting(prefKey, parsed.prefValue)
            if (result !is DebugSettingWriteResult.Success) return false

            if (canonicalKey !in originalRollbacks) {
                originalRollbacks[canonicalKey] = result.rollback
            }
            val owners = activeOverrides.getOrPut(canonicalKey) { LinkedHashMap() }
            owners.remove(sourceObjectId)
            owners[sourceObjectId] = parsed.prefValue
            if (canonicalKey == RlvaDebugSettingAllowlist.RENDER_RESOLUTION_DIVISOR && parsed.resolutionDivisor != null) {
                activeResolutionDivisors.remove(sourceObjectId)
                activeResolutionDivisors[sourceObjectId] = parsed.resolutionDivisor
            }
            return true
        }
    }

    override fun getDebugSetting(settingName: String): String? {
        val canonicalKey = RlvaDebugSettingAllowlist.canonicalKey(settingName) ?: return null
        val prefKey = prefKeyFor(canonicalKey) ?: return null

        synchronized(lock) {
            if (canonicalKey == RlvaDebugSettingAllowlist.RENDER_RESOLUTION_DIVISOR) {
                activeResolutionDivisors.values.lastOrNull()?.let { return formatFloat(it) }
            }
            val stored = host.inspectDebugSetting(prefKey)?.storedValue
            return when (canonicalKey) {
                RlvaDebugSettingAllowlist.RENDER_FAR_CLIP -> formatFloat(
                    (stored as? TypedPrefValue.FloatVal)?.value ?: host.prefs.drawDistanceMeters,
                )

                RlvaDebugSettingAllowlist.RENDER_RESOLUTION_DIVISOR -> {
                    val dynamicEnabled = (stored as? TypedPrefValue.BooleanVal)?.value ?: host.prefs.dynamicResolutionEnabled
                    if (dynamicEnabled) "2" else "1"
                }

                RlvaDebugSettingAllowlist.RENDER_VOLUME_LOD_FACTOR -> formatFloat(
                    (stored as? TypedPrefValue.FloatVal)?.value ?: host.prefs.lodFactor,
                )

                RlvaDebugSettingAllowlist.RENDER_AVATAR_MAX_COMPLEXITY -> (
                    (stored as? TypedPrefValue.IntVal)?.value ?: host.prefs.maxAvatarComplexity
                    ).toString()

                RlvaDebugSettingAllowlist.RENDER_AVATAR_MAX_NON_IMPOSTORS -> (
                    (stored as? TypedPrefValue.IntVal)?.value ?: host.prefs.maxNonImpostorAvatars
                    ).toString()

                RlvaDebugSettingAllowlist.RENDER_GLOW -> {
                    val glowOn = (stored as? TypedPrefValue.BooleanVal)?.value ?: host.prefs.glowOn
                    if (glowOn) "1" else "0"
                }

                RlvaDebugSettingAllowlist.RENDER_SHADOW_DETAIL -> (
                    (stored as? TypedPrefValue.IntVal)?.value ?: host.prefs.shadowDetail
                    ).toString()

                RlvaDebugSettingAllowlist.RENDER_AVATAR_PHYSICS_LOD_FACTOR -> formatFloat(
                    (stored as? TypedPrefValue.FloatVal)?.value ?: host.prefs.avatarPhysicsDetail,
                )

                RlvaDebugSettingAllowlist.RENDER_FOG_RATIO -> formatFloat(
                    (stored as? TypedPrefValue.FloatVal)?.value ?: host.prefs.auroraFogDensityMultiplier,
                )

                else -> null
            }
        }
    }

    override fun restoreForObject(
        sourceObjectId: UUID,
        filter: String,
    ) {
        val normalizedFilter = filter.trim().lowercase()
        synchronized(lock) {
            val matchingKeys = activeOverrides.keys.filter { canonicalKey ->
                normalizedFilter.isEmpty() ||
                    "setdebug_$canonicalKey".contains(normalizedFilter) ||
                    canonicalKey.contains(normalizedFilter) ||
                    "setdebug".contains(normalizedFilter)
            }
            for (canonicalKey in matchingKeys) {
                val owners = activeOverrides[canonicalKey] ?: continue
                if (owners.remove(sourceObjectId) == null) continue
                if (canonicalKey == RlvaDebugSettingAllowlist.RENDER_RESOLUTION_DIVISOR) {
                    activeResolutionDivisors.remove(sourceObjectId)
                }
                val fallback = owners.values.lastOrNull()
                if (fallback != null) {
                    val prefKey = prefKeyFor(canonicalKey)
                    if (prefKey != null) {
                        val _ = host.writeDebugSetting(prefKey, fallback)
                    }
                } else {
                    activeOverrides.remove(canonicalKey)
                    val rollback = originalRollbacks.remove(canonicalKey)
                    if (rollback != null) {
                        val _ = host.restoreDebugSettingRollback(rollback)
                    }
                }
            }
        }
    }

    override fun restoreAll() {
        synchronized(lock) {
            val rollbacks = originalRollbacks.values.toList()
            originalRollbacks.clear()
            activeOverrides.clear()
            activeResolutionDivisors.clear()
            for (rollback in rollbacks) {
                val _ = host.restoreDebugSettingRollback(rollback)
            }
        }
    }

    private data class ParsedDebugValue(
        val prefValue: TypedPrefValue,
        val resolutionDivisor: Float? = null,
    )

    private fun prefKeyFor(canonicalKey: String): String? = when (canonicalKey) {
        RlvaDebugSettingAllowlist.RENDER_FAR_CLIP -> "draw_distance_meters"
        RlvaDebugSettingAllowlist.RENDER_RESOLUTION_DIVISOR -> "dynamic_resolution_enabled"
        RlvaDebugSettingAllowlist.RENDER_VOLUME_LOD_FACTOR -> "mesh_lod_factor"
        RlvaDebugSettingAllowlist.RENDER_AVATAR_MAX_COMPLEXITY -> "max_avatar_complexity"
        RlvaDebugSettingAllowlist.RENDER_AVATAR_MAX_NON_IMPOSTORS -> "max_non_impostor_avatars"
        RlvaDebugSettingAllowlist.RENDER_GLOW -> "glow_on"
        RlvaDebugSettingAllowlist.RENDER_SHADOW_DETAIL -> "shadow_detail"
        RlvaDebugSettingAllowlist.RENDER_AVATAR_PHYSICS_LOD_FACTOR -> "avatar_physics_detail"
        RlvaDebugSettingAllowlist.RENDER_FOG_RATIO -> "aurora_fog_density_multiplier"
        else -> null
    }

    private fun parseValueFor(
        canonicalKey: String,
        rawValue: String,
    ): ParsedDebugValue? {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty()) return null
        return when (canonicalKey) {
            RlvaDebugSettingAllowlist.RENDER_FAR_CLIP -> {
                val parsed = trimmed.toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
                ParsedDebugValue(TypedPrefValue.FloatVal(RenderSettingBounds.clampDrawDistance(parsed)))
            }

            RlvaDebugSettingAllowlist.RENDER_RESOLUTION_DIVISOR -> {
                val parsed = trimmed.toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
                val clamped = parsed.coerceIn(1f, 4f)
                ParsedDebugValue(
                    prefValue = TypedPrefValue.BooleanVal(clamped > 1f),
                    resolutionDivisor = clamped,
                )
            }

            RlvaDebugSettingAllowlist.RENDER_VOLUME_LOD_FACTOR -> {
                val parsed = trimmed.toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
                ParsedDebugValue(TypedPrefValue.FloatVal(RenderSettingBounds.clampLodFactor(parsed)))
            }

            RlvaDebugSettingAllowlist.RENDER_AVATAR_MAX_COMPLEXITY -> {
                val parsed = parseFiniteInt(trimmed) ?: return null
                ParsedDebugValue(TypedPrefValue.IntVal(parsed.coerceIn(20_000, 350_000)))
            }

            RlvaDebugSettingAllowlist.RENDER_AVATAR_MAX_NON_IMPOSTORS -> {
                val parsed = parseFiniteInt(trimmed) ?: return null
                ParsedDebugValue(TypedPrefValue.IntVal(RenderSettingBounds.clampMaxNonImpostorAvatars(parsed)))
            }

            RlvaDebugSettingAllowlist.RENDER_GLOW -> {
                val parsed = parseBoolean(trimmed) ?: return null
                ParsedDebugValue(TypedPrefValue.BooleanVal(parsed))
            }

            RlvaDebugSettingAllowlist.RENDER_SHADOW_DETAIL -> {
                val parsed = parseFiniteInt(trimmed) ?: return null
                ParsedDebugValue(TypedPrefValue.IntVal(parsed.coerceIn(0, 2)))
            }

            RlvaDebugSettingAllowlist.RENDER_AVATAR_PHYSICS_LOD_FACTOR -> {
                val parsed = trimmed.toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
                ParsedDebugValue(TypedPrefValue.FloatVal(RenderSettingBounds.clampAvatarPhysicsDetail(parsed)))
            }

            RlvaDebugSettingAllowlist.RENDER_FOG_RATIO -> {
                val parsed = trimmed.toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
                ParsedDebugValue(TypedPrefValue.FloatVal(parsed.coerceIn(0f, 2f)))
            }

            else -> null
        }
    }

    private fun parseFiniteInt(raw: String): Int? = raw.toIntOrNull() ?: raw.toFloatOrNull()?.takeIf { it.isFinite() }?.roundToInt()

    private fun parseBoolean(raw: String): Boolean? = when (raw.lowercase()) {
        "1", "true", "yes", "on" -> true
        "0", "false", "no", "off" -> false
        else -> raw.toFloatOrNull()?.takeIf { it.isFinite() }?.let { it != 0f }
    }

    private fun formatFloat(value: Float): String {
        if (!value.isFinite()) return "0"
        val asInt = value.roundToInt()
        return if (value == asInt.toFloat()) asInt.toString() else value.toString()
    }
}
