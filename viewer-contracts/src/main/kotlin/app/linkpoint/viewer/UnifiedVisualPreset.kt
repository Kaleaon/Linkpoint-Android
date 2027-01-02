package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookCodec
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.ThermalHeadroomTier
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

/** Selectable visual subsystems captured and restored by a [UnifiedVisualPreset]. */
enum class UnifiedPresetDomain {
    SKY,
    LOOK,
    QUALITY,
    CAMERA,
}

/** Reason a requested [UnifiedPresetDomain] was skipped while applying a [UnifiedVisualPreset]. */
enum class UnifiedPresetSkipReason {
    RLVA_ENVIRONMENT_LOCKED,
    INVENTORY_ASSET_UNAVAILABLE,
    CAMERA_RIG_UNAVAILABLE,
    POSTFX_BATTERY_SAVER,
    POSTFX_THERMAL_THROTTLING,
    POSTFX_THERMAL_PRE_THROTTLE,
    POSTFX_CONSTRAINED_TIER,
    POSTFX_GLES2_UNSUPPORTED,
    POSTFX_GOVERNOR_CONSERVE,
    DOMAIN_NOT_IN_PRESET,
}

/** Reason a requested [UnifiedPresetDomain] was clamped to safe limits while applying a [UnifiedVisualPreset]. */
enum class UnifiedPresetClampReason {
    BATTERY_SAVER,
    THERMAL_THROTTLING,
    THERMAL_PRE_THROTTLE,
    CONSTRAINED_TIER,
    GLES_UNSUPPORTED,
}

/** Structured outcome of applying a [UnifiedVisualPreset] (full or selective). */
data class UnifiedPresetApplyResult(
    val presetId: String,
    val presetName: String,
    val appliedDomains: Set<UnifiedPresetDomain>,
    val skippedDomains: Map<UnifiedPresetDomain, UnifiedPresetSkipReason> = emptyMap(),
    val clampedDomains: Map<UnifiedPresetDomain, UnifiedPresetClampReason> = emptyMap(),
) {
    /** True when at least one requested domain was skipped or clamped and should surface an inline notice. */
    val hasNotices: Boolean
        get() = skippedDomains.isNotEmpty() || clampedDomains.isNotEmpty()
}

/** Result of clamping a [UnifiedQualitySnapshot] against device tier, power, thermal, and backend policy. */
data class EffectiveUnifiedQualityPolicy(
    val quality: UnifiedQualitySnapshot,
    val clampReason: UnifiedPresetClampReason? = null,
)

/**
 * Shared post-FX block policy used by Unified Scene Presets, Saved Look presets, and the
 * Phototools Look tab capability resolver.
 *
 * Precedence order:
 * 1. [UnifiedPresetSkipReason.POSTFX_BATTERY_SAVER]
 * 2. [UnifiedPresetSkipReason.POSTFX_THERMAL_THROTTLING]
 * 3. [UnifiedPresetSkipReason.POSTFX_THERMAL_PRE_THROTTLE]
 * 4. [UnifiedPresetSkipReason.POSTFX_CONSTRAINED_TIER]
 * 5. [UnifiedPresetSkipReason.POSTFX_GLES2_UNSUPPORTED]
 * 6. [UnifiedPresetSkipReason.POSTFX_GOVERNOR_CONSERVE]
 */
fun resolvePostFxBlockReason(
    renderBackendStatus: RenderBackendStatus,
    deviceTier: DeviceTier,
    effectiveBatterySaver: Boolean,
    thermalProtectionActive: Boolean,
    thermalPreThrottle: Boolean = false,
    governorConserveActive: Boolean = false,
): UnifiedPresetSkipReason? {
    if (effectiveBatterySaver) return UnifiedPresetSkipReason.POSTFX_BATTERY_SAVER
    if (thermalProtectionActive) return UnifiedPresetSkipReason.POSTFX_THERMAL_THROTTLING
    if (thermalPreThrottle) return UnifiedPresetSkipReason.POSTFX_THERMAL_PRE_THROTTLE
    if (RenderTierPolicy.forTier(deviceTier).capOptionalPostFx) {
        return UnifiedPresetSkipReason.POSTFX_CONSTRAINED_TIER
    }
    val isFilament = renderBackendStatus.activeBackend == RenderEngineBackend.FILAMENT
    if (!isFilament && renderBackendStatus.detectedGlesMajor in 1..2) {
        return UnifiedPresetSkipReason.POSTFX_GLES2_UNSUPPORTED
    }
    if (governorConserveActive) return UnifiedPresetSkipReason.POSTFX_GOVERNOR_CONSERVE
    return null
}

/**
 * Pure quality-clamping policy function for [UnifiedPresetDomain.QUALITY].
 *
 * Keeps all eight quality fields unchanged when [deviceTier] is not [DeviceTier.CONSTRAINED],
 * [effectiveBatterySaver] is false, [thermalTier] is [ThermalHeadroomTier.NORMAL], and the
 * active backend supports Filament quality features. Otherwise clamps all eight fields to align
 * with [RenderTierPolicy.forTier] and `GraphicsControlCapabilities`, returning a non-null
 * [EffectiveUnifiedQualityPolicy.clampReason] whenever any field was reduced or disabled.
 */
fun resolveEffectiveUnifiedQuality(
    requested: UnifiedQualitySnapshot,
    deviceTier: DeviceTier,
    effectiveBatterySaver: Boolean,
    thermalTier: ThermalHeadroomTier,
    renderBackendStatus: RenderBackendStatus,
): EffectiveUnifiedQualityPolicy {
    val clean = requested.sanitized()
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val isConstrainedTier = tierPolicy.tier == DeviceTier.CONSTRAINED
    val isThermalPressured = thermalTier != ThermalHeadroomTier.NORMAL
    val isFilament = renderBackendStatus.activeBackend == RenderEngineBackend.FILAMENT
    val isGlesActive = !isFilament
    val isGles2Only = isGlesActive && renderBackendStatus.detectedGlesMajor in 1..2

    if (!isConstrainedTier && !effectiveBatterySaver && !isThermalPressured && isFilament) {
        return EffectiveUnifiedQualityPolicy(quality = clean, clampReason = null)
    }

    val sunMoonDisabledByPolicy = effectiveBatterySaver || isThermalPressured
    val sunMoonShadowEnabled = !isGles2Only && !sunMoonDisabledByPolicy
    val projectorsShadowEnabled = !isGles2Only &&
        !effectiveBatterySaver &&
        !isThermalPressured &&
        !isConstrainedTier
    val clampedShadowDetail = when {
        !sunMoonShadowEnabled -> 0
        !projectorsShadowEnabled && clean.shadowDetail >= 2 -> 1
        else -> clean.shadowDetail
    }

    val isBudgetGuarded = isConstrainedTier || effectiveBatterySaver || isThermalPressured
    val constrainedDefaults = DeviceTierDefaults.CONSTRAINED
    val clampedShadowResolutionScale = if (isBudgetGuarded || isGles2Only) {
        minOf(clean.shadowResolutionScale, constrainedDefaults.shadowResolutionScale)
    } else {
        clean.shadowResolutionScale
    }
    val clampedLodFactor = if (isBudgetGuarded) {
        minOf(clean.lodFactor, constrainedDefaults.lodFactor)
    } else {
        clean.lodFactor
    }

    val postProcessingQualityEnabled = !isGles2Only
    val heavyPostAndAaEnabled = postProcessingQualityEnabled &&
        !effectiveBatterySaver &&
        !isThermalPressured &&
        tierPolicy.allowHeavyPostAndAa
    val clampedAntiAliasingMode = when {
        !isFilament -> AntiAliasingMode.NONE

        !heavyPostAndAaEnabled &&
            (clean.antiAliasingMode == AntiAliasingMode.TAA || clean.antiAliasingMode == AntiAliasingMode.MSAA_4X) ->
            AntiAliasingMode.NONE

        else -> clean.antiAliasingMode
    }

    val clampedSsaoQuality = if (heavyPostAndAaEnabled) clean.ssaoQuality else SsaoQuality.OFF
    val clampedDynamicSkyIbl = if (isBudgetGuarded || !isFilament) false else clean.dynamicSkyIbl
    val clampedSsrEnabled = heavyPostAndAaEnabled && clampedDynamicSkyIbl && clean.ssrEnabled

    val optionalPostFxEnabled = !effectiveBatterySaver && !isThermalPressured && !tierPolicy.capOptionalPostFx
    val clampedGlowOn = optionalPostFxEnabled && clean.glowOn

    val clamped = UnifiedQualitySnapshot(
        shadowDetail = clampedShadowDetail,
        shadowResolutionScale = clampedShadowResolutionScale,
        lodFactor = clampedLodFactor,
        antiAliasingMode = clampedAntiAliasingMode,
        ssaoQuality = clampedSsaoQuality,
        ssrEnabled = clampedSsrEnabled,
        glowOn = clampedGlowOn,
        dynamicSkyIbl = clampedDynamicSkyIbl,
    ).sanitized()

    val reason = if (clamped != clean) {
        when {
            effectiveBatterySaver -> UnifiedPresetClampReason.BATTERY_SAVER
            thermalTier == ThermalHeadroomTier.THROTTLED -> UnifiedPresetClampReason.THERMAL_THROTTLING
            thermalTier == ThermalHeadroomTier.PRE_THROTTLE -> UnifiedPresetClampReason.THERMAL_PRE_THROTTLE
            isConstrainedTier -> UnifiedPresetClampReason.CONSTRAINED_TIER
            else -> UnifiedPresetClampReason.GLES_UNSUPPORTED
        }
    } else {
        null
    }

    return EffectiveUnifiedQualityPolicy(
        quality = clamped,
        clampReason = reason,
    )
}

/** Immutable snapshot of EEP sky preset, sun orientation, optional inventory asset, and weather. */
data class UnifiedSkySnapshot(
    val activePreset: String = "Region",
    val sunAzimuthDeg: Float = DEFAULT_SUN_AZIMUTH_DEG,
    val sunElevationDeg: Float = DEFAULT_SUN_ELEVATION_DEG,
    val activeAssetId: UUID? = null,
    val weatherPreset: WeatherPreset = WeatherPreset.CLEAR,
    val activeAssetGridKey: String? = null,
) {
    fun sanitized(): UnifiedSkySnapshot {
        val cleanAssetGridKey = if (activeAssetId != null) {
            activeAssetGridKey?.trim()?.take(MAX_GRID_KEY_LENGTH)?.ifEmpty { null }
        } else {
            null
        }
        return UnifiedSkySnapshot(
            activePreset = activePreset.trim().take(MAX_SKY_PRESET_NAME_LENGTH).ifEmpty { "Region" },
            sunAzimuthDeg = sunAzimuthDeg.finiteOr(DEFAULT_SUN_AZIMUTH_DEG).coerceIn(MIN_SUN_AZIMUTH_DEG, MAX_SUN_AZIMUTH_DEG),
            sunElevationDeg = sunElevationDeg.finiteOr(DEFAULT_SUN_ELEVATION_DEG).coerceIn(MIN_SUN_ELEVATION_DEG, MAX_SUN_ELEVATION_DEG),
            activeAssetId = activeAssetId,
            weatherPreset = weatherPreset,
            activeAssetGridKey = cleanAssetGridKey,
        )
    }

    fun toPhototoolsSkyState(): PhototoolsSkyState {
        val clean = sanitized()
        return PhototoolsSkyState(
            activePreset = clean.activePreset,
            sunAzimuthDeg = clean.sunAzimuthDeg,
            sunElevationDeg = clean.sunElevationDeg,
            activeAssetId = clean.activeAssetId,
        )
    }

    companion object {
        const val MIN_SUN_AZIMUTH_DEG = 0f
        const val MAX_SUN_AZIMUTH_DEG = 360f
        const val DEFAULT_SUN_AZIMUTH_DEG = 45f
        const val MIN_SUN_ELEVATION_DEG = -35f
        const val MAX_SUN_ELEVATION_DEG = 88f
        const val DEFAULT_SUN_ELEVATION_DEG = 55f
        const val MAX_SKY_PRESET_NAME_LENGTH = 64
        const val MAX_GRID_KEY_LENGTH = 64

        fun from(
            skyState: PhototoolsSkyState,
            weatherPreset: WeatherPreset,
            activeAssetGridKey: String? = null,
        ): UnifiedSkySnapshot = UnifiedSkySnapshot(
            activePreset = skyState.activePreset,
            sunAzimuthDeg = skyState.sunAzimuthDeg,
            sunElevationDeg = skyState.sunElevationDeg,
            activeAssetId = skyState.activeAssetId,
            weatherPreset = weatherPreset,
            activeAssetGridKey = if (skyState.activeAssetId != null) activeAssetGridKey else null,
        ).sanitized()
    }
}

/**
 * Immutable photography render quality subset extracted from [GraphicsQualitySnapshot].
 * Covers shadows, LOD, anti-aliasing, SSAO, SSR, glow, and dynamic sky IBL without overwriting
 * unrelated memory/device preferences.
 */
data class UnifiedQualitySnapshot(
    val shadowDetail: Int = 1,
    val shadowResolutionScale: Float = 1.0f,
    val lodFactor: Float = RenderSettingBounds.DEFAULT_LOD_FACTOR,
    val antiAliasingMode: AntiAliasingMode = AntiAliasingMode.DEFAULT,
    val ssaoQuality: SsaoQuality = SsaoQuality.DEFAULT,
    val ssrEnabled: Boolean = false,
    val glowOn: Boolean = true,
    val dynamicSkyIbl: Boolean = true,
) {
    fun sanitized(): UnifiedQualitySnapshot = UnifiedQualitySnapshot(
        shadowDetail = shadowDetail.coerceIn(0, 2),
        shadowResolutionScale = shadowResolutionScale.finiteOr(1.0f).coerceIn(0.5f, 1.5f),
        lodFactor = RenderSettingBounds.clampLodFactor(lodFactor.finiteOr(RenderSettingBounds.DEFAULT_LOD_FACTOR)),
        antiAliasingMode = antiAliasingMode,
        ssaoQuality = ssaoQuality,
        ssrEnabled = ssrEnabled,
        glowOn = glowOn,
        dynamicSkyIbl = dynamicSkyIbl,
    )

    companion object {
        fun from(snapshot: GraphicsQualitySnapshot): UnifiedQualitySnapshot = UnifiedQualitySnapshot(
            shadowDetail = snapshot.shadowDetail,
            shadowResolutionScale = snapshot.shadowResolutionScale,
            lodFactor = snapshot.lodFactor,
            antiAliasingMode = snapshot.antiAliasingMode,
            ssaoQuality = snapshot.ssaoQuality,
            ssrEnabled = snapshot.ssrEnabled,
            glowOn = snapshot.glowOn,
            dynamicSkyIbl = snapshot.dynamicSkyIbl,
        ).sanitized()
    }
}

/**
 * Immutable unified Phototools scene preset linking up to four optional visual domains:
 * EEP sky/weather, PostFX ([CinematicLookSettings]), photography render quality, and camera pose.
 *
 * Intentionally excludes ephemeral comparison state ([app.linkpoint.core.scene.CinematicLookComparisonState]).
 */
data class UnifiedVisualPreset(
    val id: String,
    val name: String,
    val sky: UnifiedSkySnapshot? = null,
    val look: CinematicLookSettings? = null,
    val quality: UnifiedQualitySnapshot? = null,
    val camera: CameraBookmark? = null,
) {
    val includedDomains: Set<UnifiedPresetDomain>
        get() = buildSet {
            if (sky != null) add(UnifiedPresetDomain.SKY)
            if (look != null) add(UnifiedPresetDomain.LOOK)
            if (quality != null) add(UnifiedPresetDomain.QUALITY)
            if (camera != null) add(UnifiedPresetDomain.CAMERA)
        }

    fun sanitized(): UnifiedVisualPreset {
        val safeName = sanitizeName(name).ifEmpty { "Custom Scene" }
        val safeId = id.trim().take(MAX_ID_LENGTH).ifEmpty { safeName }
        return UnifiedVisualPreset(
            id = safeId,
            name = safeName,
            sky = sky?.sanitized(),
            look = look?.sanitized(),
            quality = quality?.sanitized(),
            camera = camera?.let { sanitizeCameraBookmark(it, fallbackName = safeName) },
        )
    }

    companion object {
        const val MAX_NAME_LENGTH = 48
        const val MAX_ID_LENGTH = 64
        const val MAX_SAVED_PRESETS = 24
        const val SCHEMA_VERSION = 1
        const val PREFS_KEY = "unified_visual_presets_v1"
        const val ACTIVE_SKY_STATE_PREFS_KEY = "phototools_sky_state_v1"

        fun sanitizeName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ").take(MAX_NAME_LENGTH)
    }
}

/**
 * Versioned JSON codec (`unified_visual_presets_v1`) for [UnifiedVisualPreset] persistence.
 * Bounds lists to [UnifiedVisualPreset.MAX_SAVED_PRESETS], sanitizes names to
 * [UnifiedVisualPreset.MAX_NAME_LENGTH], clamps numeric ranges on decode, and falls back to an
 * empty list on malformed or unsupported payloads.
 */
object UnifiedVisualPresetCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun encode(presets: List<UnifiedVisualPreset>): String {
        val safeList = presets
            .asSequence()
            .filter { UnifiedVisualPreset.sanitizeName(it.name).isNotEmpty() }
            .map { it.sanitized() }
            .distinctBy { it.name.lowercase() }
            .take(UnifiedVisualPreset.MAX_SAVED_PRESETS)
            .toList()
        val root = buildJsonObject {
            put("v", UnifiedVisualPreset.SCHEMA_VERSION)
            put(
                "items",
                buildJsonArray {
                    for (preset in safeList) {
                        addJsonObject {
                            put("id", preset.id)
                            put("name", preset.name)
                            preset.sky?.let { put("sky", skyToJson(it)) }
                            preset.look?.let {
                                val lookElem = runCatching {
                                    json.parseToJsonElement(CinematicLookCodec.encodeSettings(it))
                                }.getOrNull()
                                if (lookElem is JsonObject) {
                                    put("look", lookElem)
                                }
                            }
                            preset.quality?.let { put("quality", qualityToJson(it)) }
                            preset.camera?.let { put("camera", cameraToJson(it)) }
                        }
                    }
                },
            )
        }
        return root.toString()
    }

    fun decode(raw: String?): List<UnifiedVisualPreset> {
        if (raw.isNullOrBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(raw.trim()) }.getOrNull() ?: return emptyList()
        val items = when (root) {
            is JsonObject -> {
                val version = root.intOrNull("v")
                if (version != null && version != UnifiedVisualPreset.SCHEMA_VERSION) return emptyList()
                root["items"] as? JsonArray ?: return emptyList()
            }

            is JsonArray -> root

            else -> return emptyList()
        }
        val out = ArrayList<UnifiedVisualPreset>(minOf(items.size, UnifiedVisualPreset.MAX_SAVED_PRESETS))
        val seenNames = HashSet<String>()
        for (elem in items) {
            if (out.size >= UnifiedVisualPreset.MAX_SAVED_PRESETS) break
            val obj = elem as? JsonObject ?: continue
            val name = UnifiedVisualPreset.sanitizeName(obj.stringOrNull("name").orEmpty())
            if (name.isEmpty() || !seenNames.add(name.lowercase())) continue
            val id = obj.stringOrNull("id")?.trim()?.take(UnifiedVisualPreset.MAX_ID_LENGTH).orEmpty().ifEmpty { name }
            val sky = (obj["sky"] as? JsonObject)?.let(::jsonToSky)
            val look = (obj["look"] as? JsonObject)?.let { CinematicLookCodec.decodeSettings(it.toString()) }
            val quality = (obj["quality"] as? JsonObject)?.let(::jsonToQuality)
            val camera = (obj["camera"] as? JsonObject)?.let { jsonToCamera(it, fallbackName = name) }
            if (sky == null && look == null && quality == null && camera == null) continue
            out += UnifiedVisualPreset(
                id = id,
                name = name,
                sky = sky,
                look = look,
                quality = quality,
                camera = camera,
            ).sanitized()
        }
        return out
    }

    private fun skyToJson(s: UnifiedSkySnapshot): JsonObject = buildJsonObject {
        put("activePreset", s.activePreset)
        put("sunAzimuthDeg", s.sunAzimuthDeg.toDouble())
        put("sunElevationDeg", s.sunElevationDeg.toDouble())
        s.activeAssetId?.let { put("activeAssetId", it.toString()) }
        if (s.activeAssetId != null) {
            s.activeAssetGridKey?.takeIf { it.isNotBlank() }?.let { put("activeAssetGridKey", it) }
        }
        put("weatherPreset", s.weatherPreset.name)
    }

    private fun jsonToSky(obj: JsonObject): UnifiedSkySnapshot {
        val assetId = obj.stringOrNull("activeAssetId")?.let { rawId ->
            runCatching { UUID.fromString(rawId.trim()) }.getOrNull()
        }
        return UnifiedSkySnapshot(
            activePreset = obj.stringOrNull("activePreset").orEmpty().ifBlank { "Region" },
            sunAzimuthDeg = obj.floatOrNull("sunAzimuthDeg") ?: UnifiedSkySnapshot.DEFAULT_SUN_AZIMUTH_DEG,
            sunElevationDeg = obj.floatOrNull("sunElevationDeg") ?: UnifiedSkySnapshot.DEFAULT_SUN_ELEVATION_DEG,
            activeAssetId = assetId,
            weatherPreset = WeatherPreset.fromKey(obj.stringOrNull("weatherPreset")),
            activeAssetGridKey = if (assetId != null) {
                obj.stringOrNull("activeAssetGridKey")?.trim()?.ifEmpty { null }
            } else {
                null
            },
        ).sanitized()
    }

    private fun qualityToJson(q: UnifiedQualitySnapshot): JsonObject = buildJsonObject {
        put("shadowDetail", q.shadowDetail)
        put("shadowResolutionScale", q.shadowResolutionScale.toDouble())
        put("lodFactor", q.lodFactor.toDouble())
        put("antiAliasingMode", q.antiAliasingMode.key)
        put("ssaoQuality", q.ssaoQuality.key)
        put("ssrEnabled", q.ssrEnabled)
        put("glowOn", q.glowOn)
        put("dynamicSkyIbl", q.dynamicSkyIbl)
    }

    private fun jsonToQuality(obj: JsonObject): UnifiedQualitySnapshot = UnifiedQualitySnapshot(
        shadowDetail = obj.intOrNull("shadowDetail") ?: 1,
        shadowResolutionScale = obj.floatOrNull("shadowResolutionScale") ?: 1.0f,
        lodFactor = obj.floatOrNull("lodFactor") ?: RenderSettingBounds.DEFAULT_LOD_FACTOR,
        antiAliasingMode = AntiAliasingMode.byKey(obj.stringOrNull("antiAliasingMode")),
        ssaoQuality = SsaoQuality.byKey(obj.stringOrNull("ssaoQuality")),
        ssrEnabled = obj.boolOrNull("ssrEnabled") ?: false,
        glowOn = obj.boolOrNull("glowOn") ?: true,
        dynamicSkyIbl = obj.boolOrNull("dynamicSkyIbl") ?: true,
    ).sanitized()

    private fun cameraToJson(b: CameraBookmark): JsonObject = buildJsonObject {
        put("id", b.id)
        put("name", b.name)
        put("yaw", b.yaw.toDouble())
        put("pitch", b.pitch.toDouble())
        put("distance", b.distance.toDouble())
        put("fovDegrees", b.fovDegrees.toDouble())
        put("mode", b.mode.name)
        b.focusTarget?.let { put("focusTarget", vecToJson(it)) }
        put("freeOffset", vecToJson(b.freeOffset))
        put("rollDegrees", b.rollDegrees.toDouble())
    }

    private fun jsonToCamera(
        obj: JsonObject,
        fallbackName: String,
    ): CameraBookmark? {
        val yaw = obj.floatOrNull("yaw") ?: return null
        val pitch = obj.floatOrNull("pitch") ?: return null
        val distance = obj.floatOrNull("distance") ?: return null
        val name = obj.stringOrNull("name")?.trim()?.take(CameraBookmark.MAX_NAME_LENGTH).orEmpty().ifEmpty { fallbackName }
        return sanitizeCameraBookmark(
            bookmark = CameraBookmark(
                id = obj.stringOrNull("id")?.trim()?.take(UnifiedVisualPreset.MAX_ID_LENGTH).orEmpty().ifEmpty { name },
                name = name,
                yaw = yaw,
                pitch = pitch,
                distance = distance,
                fovDegrees = obj.floatOrNull("fovDegrees") ?: 60f,
                mode = CameraMode.entries.firstOrNull { it.name == obj.stringOrNull("mode") } ?: CameraMode.ORBIT,
                focusTarget = (obj["focusTarget"] as? JsonObject)?.let(::jsonToVec),
                freeOffset = (obj["freeOffset"] as? JsonObject)?.let(::jsonToVec) ?: Vec3.ZERO,
                rollDegrees = obj.floatOrNull("rollDegrees") ?: 0f,
            ),
            fallbackName = fallbackName,
        )
    }

    private fun vecToJson(v: Vec3): JsonObject = buildJsonObject {
        put("x", v.x.toDouble())
        put("y", v.y.toDouble())
        put("z", v.z.toDouble())
    }

    private fun jsonToVec(obj: JsonObject): Vec3? {
        val x = obj.floatOrNull("x") ?: return null
        val y = obj.floatOrNull("y") ?: return null
        val z = obj.floatOrNull("z") ?: return null
        return Vec3(
            x.coerceIn(-MAX_CAMERA_COORD, MAX_CAMERA_COORD),
            y.coerceIn(-MAX_CAMERA_COORD, MAX_CAMERA_COORD),
            z.coerceIn(-MAX_CAMERA_COORD, MAX_CAMERA_COORD),
        )
    }

    private const val MAX_CAMERA_COORD = 4096f
}

/** Versioned JSON codec for persisting the last active [PhototoolsSkyState] across restarts. */
object PhototoolsSkyStateCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun encode(state: PhototoolsSkyState): String {
        val clean = sanitizeSkyState(state)
        return buildJsonObject {
            put("v", UnifiedVisualPreset.SCHEMA_VERSION)
            put("activePreset", clean.activePreset)
            put("sunAzimuthDeg", clean.sunAzimuthDeg.toDouble())
            put("sunElevationDeg", clean.sunElevationDeg.toDouble())
            clean.activeAssetId?.let { put("activeAssetId", it.toString()) }
            put("activeWaterPreset", clean.activeWaterPreset)
        }.toString()
    }

    fun decode(raw: String?): PhototoolsSkyState {
        if (raw.isNullOrBlank()) return PhototoolsSkyState()
        val obj = runCatching { json.parseToJsonElement(raw.trim()) }.getOrNull() as? JsonObject
            ?: return PhototoolsSkyState()
        val version = obj.intOrNull("v")
        if (version != null && version != UnifiedVisualPreset.SCHEMA_VERSION) return PhototoolsSkyState()
        return sanitizeSkyState(
            PhototoolsSkyState(
                activePreset = obj.stringOrNull("activePreset").orEmpty().ifBlank { "Region" },
                sunAzimuthDeg = obj.floatOrNull("sunAzimuthDeg") ?: UnifiedSkySnapshot.DEFAULT_SUN_AZIMUTH_DEG,
                sunElevationDeg = obj.floatOrNull("sunElevationDeg") ?: UnifiedSkySnapshot.DEFAULT_SUN_ELEVATION_DEG,
                activeAssetId = obj.stringOrNull("activeAssetId")?.let { rawId ->
                    runCatching { UUID.fromString(rawId.trim()) }.getOrNull()
                },
                activeWaterPreset = obj.stringOrNull("activeWaterPreset").orEmpty().ifBlank { "Region" },
            ),
        )
    }

    fun sanitizeSkyState(state: PhototoolsSkyState): PhototoolsSkyState = PhototoolsSkyState(
        activePreset = state.activePreset.trim().take(UnifiedSkySnapshot.MAX_SKY_PRESET_NAME_LENGTH).ifEmpty { "Region" },
        sunAzimuthDeg = state.sunAzimuthDeg
            .finiteOr(UnifiedSkySnapshot.DEFAULT_SUN_AZIMUTH_DEG)
            .coerceIn(UnifiedSkySnapshot.MIN_SUN_AZIMUTH_DEG, UnifiedSkySnapshot.MAX_SUN_AZIMUTH_DEG),
        sunElevationDeg = state.sunElevationDeg
            .finiteOr(UnifiedSkySnapshot.DEFAULT_SUN_ELEVATION_DEG)
            .coerceIn(UnifiedSkySnapshot.MIN_SUN_ELEVATION_DEG, UnifiedSkySnapshot.MAX_SUN_ELEVATION_DEG),
        activeAssetId = state.activeAssetId,
        activeWaterPreset = state.activeWaterPreset.trim().take(UnifiedSkySnapshot.MAX_SKY_PRESET_NAME_LENGTH).ifEmpty { "Region" },
    )
}

private fun sanitizeCameraBookmark(
    bookmark: CameraBookmark,
    fallbackName: String,
): CameraBookmark {
    val cleanName = bookmark.name.trim().take(CameraBookmark.MAX_NAME_LENGTH).ifEmpty { fallbackName }
    val cleanId = bookmark.id.trim().take(UnifiedVisualPreset.MAX_ID_LENGTH).ifEmpty { cleanName }
    return CameraBookmark(
        id = cleanId,
        name = cleanName,
        yaw = CameraRig.wrapAngle(bookmark.yaw.finiteOr(0f)),
        pitch = bookmark.pitch.finiteOr(0f).coerceIn(-1.42f, 1.42f),
        distance = bookmark.distance.finiteOr(CameraRig.DEFAULT_DISTANCE)
            .coerceIn(CameraRig.MIN_DISTANCE, CameraRig.UNCONSTRAINED_MAX_DISTANCE),
        fovDegrees = bookmark.fovDegrees.finiteOr(60f)
            .coerceIn(CameraRig.MIN_FOV_DEGREES, CameraRig.MAX_FOV_DEGREES),
        mode = bookmark.mode,
        focusTarget = bookmark.focusTarget?.let { v ->
            Vec3(
                v.x.finiteOr(0f).coerceIn(-4096f, 4096f),
                v.y.finiteOr(0f).coerceIn(-4096f, 4096f),
                v.z.finiteOr(0f).coerceIn(-4096f, 4096f),
            )
        },
        freeOffset = Vec3(
            bookmark.freeOffset.x.finiteOr(0f).coerceIn(-4096f, 4096f),
            bookmark.freeOffset.y.finiteOr(0f).coerceIn(-4096f, 4096f),
            bookmark.freeOffset.z.finiteOr(0f).coerceIn(-4096f, 4096f),
        ),
        rollDegrees = bookmark.rollDegrees.finiteOr(0f)
            .coerceIn(CameraRig.MIN_ROLL_DEGREES, CameraRig.MAX_ROLL_DEGREES),
    )
}

private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback

private fun JsonObject.stringOrNull(key: String): String? = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

private fun JsonObject.floatOrNull(key: String): Float? = runCatching { this[key]?.jsonPrimitive?.doubleOrNull?.toFloat() }.getOrNull()
    ?.takeIf { it.isFinite() }

private fun JsonObject.intOrNull(key: String): Int? = runCatching { this[key]?.jsonPrimitive?.intOrNull }.getOrNull()

private fun JsonObject.boolOrNull(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
