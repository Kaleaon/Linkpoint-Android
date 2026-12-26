package app.linkpoint.viewer

import android.content.ComponentCallbacks2
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier

/**
 * Pure mapping from Android's `ComponentCallbacks2.onTrimMemory(level)` into [MemoryTrimTier].
 *
 * Numeric literals 5/10/15 cover foreground `TRIM_MEMORY_RUNNING_MODERATE/LOW/CRITICAL` on API < 34
 * without referencing deprecated constants; `TRIM_MEMORY_UI_HIDDEN` / `TRIM_MEMORY_BACKGROUND` handle API 34+.
 * On [DeviceTier.CONSTRAINED] devices, `TRIM_MEMORY_UI_HIDDEN` escalates to [MemoryTrimTier.AGGRESSIVE]
 * while preserving [MemoryTrimTier.NORMAL] on [DeviceTier.STANDARD] and [DeviceTier.HIGH_END] tiers.
 */
fun mapTrimMemoryLevel(
    level: Int,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): MemoryTrimTier? = when {
    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == 15 -> MemoryTrimTier.AGGRESSIVE

    level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
        if (deviceTier == DeviceTier.CONSTRAINED) MemoryTrimTier.AGGRESSIVE else MemoryTrimTier.NORMAL
    }

    level == 10 -> MemoryTrimTier.NORMAL

    level == 5 -> MemoryTrimTier.MODERATE

    else -> null
}
