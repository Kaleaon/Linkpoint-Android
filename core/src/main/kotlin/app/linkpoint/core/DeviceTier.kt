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
    val chatLogMaxBytes: Long = DEFAULT_CHAT_LOG_MAX_BYTES,
    val maxChatEntries: Int = DEFAULT_MAX_CHAT_ENTRIES,
    val maxGroupChatEntriesPerSession: Int = DEFAULT_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
    val maxRetainedGroupChatSessions: Int = DEFAULT_MAX_RETAINED_GROUP_CHAT_SESSIONS,
    val maxRetainedConferenceChatSessions: Int = DEFAULT_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
    val maxTotalGroupAndConferenceChatEntries: Int = DEFAULT_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
) {
    companion object {
        private const val SSAO_OFF_KEY = "off"
        private const val SSAO_MEDIUM_KEY = "medium"
        private const val DEFAULT_DRAW_DISTANCE_METERS = 128f
        private const val DEFAULT_DRAWN_OBJECTS = 1000
        private const val DEFAULT_VRAM_BUDGET_MB = 256
        const val CONSTRAINED_CHAT_LOG_MAX_BYTES: Long = 1L * 1024L * 1024L
        const val DEFAULT_CHAT_LOG_MAX_BYTES: Long = 4L * 1024L * 1024L
        const val CONSTRAINED_MAX_CHAT_ENTRIES: Int = 300
        const val DEFAULT_MAX_CHAT_ENTRIES: Int = 1_000
        const val CONSTRAINED_MAX_GROUP_CHAT_ENTRIES_PER_SESSION: Int = 150
        const val DEFAULT_MAX_GROUP_CHAT_ENTRIES_PER_SESSION: Int = 500
        const val CONSTRAINED_MAX_RETAINED_GROUP_CHAT_SESSIONS: Int = 8
        const val DEFAULT_MAX_RETAINED_GROUP_CHAT_SESSIONS: Int = 16
        const val CONSTRAINED_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS: Int = 4
        const val DEFAULT_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS: Int = 8
        const val CONSTRAINED_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES: Int = 1_000
        const val DEFAULT_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES: Int = 4_000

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
            chatLogMaxBytes = CONSTRAINED_CHAT_LOG_MAX_BYTES,
            maxChatEntries = CONSTRAINED_MAX_CHAT_ENTRIES,
            maxGroupChatEntriesPerSession = CONSTRAINED_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
            maxRetainedGroupChatSessions = CONSTRAINED_MAX_RETAINED_GROUP_CHAT_SESSIONS,
            maxRetainedConferenceChatSessions = CONSTRAINED_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
            maxTotalGroupAndConferenceChatEntries = CONSTRAINED_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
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
            chatLogMaxBytes = DEFAULT_CHAT_LOG_MAX_BYTES,
            maxChatEntries = DEFAULT_MAX_CHAT_ENTRIES,
            maxGroupChatEntriesPerSession = DEFAULT_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
            maxRetainedGroupChatSessions = DEFAULT_MAX_RETAINED_GROUP_CHAT_SESSIONS,
            maxRetainedConferenceChatSessions = DEFAULT_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
            maxTotalGroupAndConferenceChatEntries = DEFAULT_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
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
            chatLogMaxBytes = DEFAULT_CHAT_LOG_MAX_BYTES,
            maxChatEntries = DEFAULT_MAX_CHAT_ENTRIES,
            maxGroupChatEntriesPerSession = DEFAULT_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
            maxRetainedGroupChatSessions = DEFAULT_MAX_RETAINED_GROUP_CHAT_SESSIONS,
            maxRetainedConferenceChatSessions = DEFAULT_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
            maxTotalGroupAndConferenceChatEntries = DEFAULT_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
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
