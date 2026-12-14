package app.linkpoint.core

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.scene.GLOW_DEFAULT
import app.linkpoint.core.scene.SHADOW_DETAIL_DEFAULT

/**
 * Coarse hardware capability tier used to select safe first-launch fallback defaults
 * without persisting hardware-specific choices into user preferences.
 */
enum class DeviceTier {
    /** Low-RAM, Android Go, <= 3 GiB RAM, or <= 256 MiB JVM heap cap devices. */
    CONSTRAINED,

    /** Mid-range Android devices with standard memory and heap headroom. */
    STANDARD,

    /** Flagship Android devices with >= 8 GiB RAM or Media Performance Class >= 33. */
    HIGH_END,
}

/**
 * Pure-JVM snapshot of Android memory and performance-class signals probed once at startup.
 */
data class DeviceHardwareProfile(
    val isLowRamDevice: Boolean = false,
    val totalRamBytes: Long = 0L,
    val memoryClassMb: Int = 0,
    val largeMemoryClassMb: Int = 0,
    val maxHeapBytes: Long = 0L,
    val mediaPerformanceClass: Int = 0,
)

/**
 * Tier-specific fallback defaults for unset preference keys.
 *
 * These values are consulted only when a key is absent from `SharedPreferences`;
 * they are never written to `SharedPreferences` automatically, preserving clean
 * cross-device settings backup and restore.
 */
data class DeviceTierDefaults(
    val tier: DeviceTier,
    val shadowDetail: Int,
    val ssaoQualityKey: String,
    val glowOn: Boolean,
    val dynamicSkyIbl: Boolean,
    val drawDistanceMeters: Float,
    val maxDrawnObjects: Int,
    val vramBudgetMb: Int,
    val predictiveTexturePreloading: Boolean,
    val keepWorldSceneInBackground: Boolean,
    val crtEffectsEnabled: Boolean,
    val glassEffectsEnabled: Boolean,
    val cacheTotalLimitMb: Int,
    val recommendedGraphicsPresetKey: String,
    val maxFilamentLocalLights: Int = DEFAULT_STANDARD_FILAMENT_LOCAL_LIGHTS,
    val maxGlesLocalLights: Int = DEFAULT_STANDARD_GLES_LOCAL_LIGHTS,
    val maxParticles: Int = DEFAULT_STANDARD_MAX_PARTICLES,
    val maxWeatherDrops: Int = DEFAULT_STANDARD_MAX_WEATHER_DROPS,
) {
    companion object {
        private const val SSAO_OFF_KEY = "off"
        private const val SSAO_MEDIUM_KEY = "medium"
        private const val DEFAULT_DRAW_DISTANCE_METERS = 128f
        private const val DEFAULT_DRAWN_OBJECTS = 1000
        private const val DEFAULT_VRAM_BUDGET_MB = 256
        private const val DEFAULT_CONSTRAINED_FILAMENT_LOCAL_LIGHTS = 6
        private const val DEFAULT_CONSTRAINED_GLES_LOCAL_LIGHTS = 2
        private const val DEFAULT_CONSTRAINED_MAX_PARTICLES = 256
        private const val DEFAULT_CONSTRAINED_MAX_WEATHER_DROPS = 256
        private const val DEFAULT_STANDARD_FILAMENT_LOCAL_LIGHTS = 16
        private const val DEFAULT_STANDARD_GLES_LOCAL_LIGHTS = 6
        private const val DEFAULT_STANDARD_MAX_PARTICLES = 1024
        private const val DEFAULT_STANDARD_MAX_WEATHER_DROPS = 640
        private const val DEFAULT_HIGH_END_FILAMENT_LOCAL_LIGHTS = 24
        private const val DEFAULT_HIGH_END_GLES_LOCAL_LIGHTS = 8
        private const val DEFAULT_HIGH_END_MAX_PARTICLES = 1536
        private const val DEFAULT_HIGH_END_MAX_WEATHER_DROPS = 1024

        val CONSTRAINED: DeviceTierDefaults = DeviceTierDefaults(
            tier = DeviceTier.CONSTRAINED,
            shadowDetail = 0,
            ssaoQualityKey = SSAO_OFF_KEY,
            glowOn = false,
            dynamicSkyIbl = false,
            drawDistanceMeters = 64f,
            maxDrawnObjects = 500,
            vramBudgetMb = 128,
            predictiveTexturePreloading = false,
            keepWorldSceneInBackground = false,
            crtEffectsEnabled = false,
            glassEffectsEnabled = false,
            cacheTotalLimitMb = 512,
            recommendedGraphicsPresetKey = "low",
            maxFilamentLocalLights = DEFAULT_CONSTRAINED_FILAMENT_LOCAL_LIGHTS,
            maxGlesLocalLights = DEFAULT_CONSTRAINED_GLES_LOCAL_LIGHTS,
            maxParticles = DEFAULT_CONSTRAINED_MAX_PARTICLES,
            maxWeatherDrops = DEFAULT_CONSTRAINED_MAX_WEATHER_DROPS,
        )

        val STANDARD: DeviceTierDefaults = DeviceTierDefaults(
            tier = DeviceTier.STANDARD,
            shadowDetail = SHADOW_DETAIL_DEFAULT,
            ssaoQualityKey = SSAO_MEDIUM_KEY,
            glowOn = GLOW_DEFAULT,
            dynamicSkyIbl = true,
            drawDistanceMeters = DEFAULT_DRAW_DISTANCE_METERS,
            maxDrawnObjects = DEFAULT_DRAWN_OBJECTS,
            vramBudgetMb = DEFAULT_VRAM_BUDGET_MB,
            predictiveTexturePreloading = true,
            keepWorldSceneInBackground = true,
            crtEffectsEnabled = true,
            glassEffectsEnabled = true,
            cacheTotalLimitMb = AssetCacheManager.DEFAULT_TOTAL_CACHE_MB,
            recommendedGraphicsPresetKey = "mid",
            maxFilamentLocalLights = DEFAULT_STANDARD_FILAMENT_LOCAL_LIGHTS,
            maxGlesLocalLights = DEFAULT_STANDARD_GLES_LOCAL_LIGHTS,
            maxParticles = DEFAULT_STANDARD_MAX_PARTICLES,
            maxWeatherDrops = DEFAULT_STANDARD_MAX_WEATHER_DROPS,
        )

        val HIGH_END: DeviceTierDefaults = DeviceTierDefaults(
            tier = DeviceTier.HIGH_END,
            shadowDetail = SHADOW_DETAIL_DEFAULT,
            ssaoQualityKey = SSAO_MEDIUM_KEY,
            glowOn = GLOW_DEFAULT,
            dynamicSkyIbl = true,
            drawDistanceMeters = DEFAULT_DRAW_DISTANCE_METERS,
            maxDrawnObjects = DEFAULT_DRAWN_OBJECTS,
            vramBudgetMb = DEFAULT_VRAM_BUDGET_MB,
            predictiveTexturePreloading = true,
            keepWorldSceneInBackground = true,
            crtEffectsEnabled = true,
            glassEffectsEnabled = true,
            cacheTotalLimitMb = AssetCacheManager.DEFAULT_TOTAL_CACHE_MB,
            recommendedGraphicsPresetKey = "high",
            maxFilamentLocalLights = DEFAULT_HIGH_END_FILAMENT_LOCAL_LIGHTS,
            maxGlesLocalLights = DEFAULT_HIGH_END_GLES_LOCAL_LIGHTS,
            maxParticles = DEFAULT_HIGH_END_MAX_PARTICLES,
            maxWeatherDrops = DEFAULT_HIGH_END_MAX_WEATHER_DROPS,
        )

        fun forTier(tier: DeviceTier): DeviceTierDefaults = when (tier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED
            DeviceTier.STANDARD -> STANDARD
            DeviceTier.HIGH_END -> HIGH_END
        }
    }
}

object DeviceTierThresholds {
    const val BYTES_PER_MIB: Long = 1024L * 1024L
    const val BYTES_PER_GIB: Long = 1024L * 1024L * 1024L
    const val CONSTRAINED_MAX_RAM_BYTES: Long = 3L * BYTES_PER_GIB
    const val CONSTRAINED_MAX_HEAP_BYTES: Long = 256L * BYTES_PER_MIB
    const val HIGH_END_MIN_RAM_BYTES: Long = 8L * BYTES_PER_GIB
    const val HIGH_END_MIN_MEDIA_PERFORMANCE_CLASS: Int = 33
}

/**
 * Deterministic pure-JVM classifier mapping a [DeviceHardwareProfile] to a [DeviceTier].
 *
 * Precedence:
 * 1. Constrained signals (`isLowRamDevice`, positive `totalRamBytes <= 3 GiB`, or positive
 *    `maxHeapBytes <= 256 MiB`) always win so heap-capped or Android Go devices never get
 *    promoted to higher tiers.
 * 2. High-end signals (`totalRamBytes >= 8 GiB` or `mediaPerformanceClass >= 33`) classify
 *    non-constrained devices as [DeviceTier.HIGH_END].
 * 3. Everything else (including unknown/zero metrics) classifies as [DeviceTier.STANDARD].
 */
fun classifyDeviceTier(profile: DeviceHardwareProfile): DeviceTier {
    val isConstrainedRam =
        profile.totalRamBytes in 1L..DeviceTierThresholds.CONSTRAINED_MAX_RAM_BYTES
    val isConstrainedHeap =
        profile.maxHeapBytes in 1L..DeviceTierThresholds.CONSTRAINED_MAX_HEAP_BYTES
    if (profile.isLowRamDevice || isConstrainedRam || isConstrainedHeap) {
        return DeviceTier.CONSTRAINED
    }
    val isHighEndRam = profile.totalRamBytes >= DeviceTierThresholds.HIGH_END_MIN_RAM_BYTES
    val isHighEndPerformanceClass =
        profile.mediaPerformanceClass >= DeviceTierThresholds.HIGH_END_MIN_MEDIA_PERFORMANCE_CLASS
    if (isHighEndRam || isHighEndPerformanceClass) {
        return DeviceTier.HIGH_END
    }
    return DeviceTier.STANDARD
}
