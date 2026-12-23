package app.linkpoint.viewer.theme

import android.app.ActivityManager
import android.content.Context

/** Coarse hardware capability tier evaluated once at startup for default UI effect selection. */
enum class DeviceHardwareTier {
    CONSTRAINED,
    STANDARD,
}

/**
 * Memory class threshold (in MiB) at or below which a device is classified as
 * [DeviceHardwareTier.CONSTRAINED] even when [ActivityManager.isLowRamDevice] is false.
 */
const val DEVICE_LOW_MEMORY_CLASS_MB: Int = 128

/** Pure hardware-tier classifier suitable for unit tests and startup detection. */
fun classifyDeviceHardwareTier(
    isLowRamDevice: Boolean,
    memoryClassMb: Int,
): DeviceHardwareTier = if (isLowRamDevice || (memoryClassMb in 1..DEVICE_LOW_MEMORY_CLASS_MB)) {
    DeviceHardwareTier.CONSTRAINED
} else {
    DeviceHardwareTier.STANDARD
}

/** Evaluates the device hardware tier once from Android's [ActivityManager]. */
fun detectDeviceHardwareTier(context: Context): DeviceHardwareTier {
    val am = runCatching {
        context.applicationContext.getSystemService(ActivityManager::class.java)
    }.getOrNull() ?: return DeviceHardwareTier.STANDARD
    val isLowRam = runCatching { am.isLowRamDevice }.getOrDefault(false)
    val memClass = runCatching { am.memoryClass }.getOrDefault(0)
    return classifyDeviceHardwareTier(isLowRamDevice = isLowRam, memoryClassMb = memClass)
}

/** Default preference value for optional CRT and Liquid Glass effects when no preference is stored. */
fun defaultUiEffectsEnabled(hardwareTier: DeviceHardwareTier): Boolean = hardwareTier != DeviceHardwareTier.CONSTRAINED
