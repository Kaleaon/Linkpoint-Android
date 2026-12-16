package app.linkpoint.viewer.world

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.classifyDeviceTier

/**
 * Coarse hardware performance classification derived at startup from Android's
 * [ActivityManager] memory metadata, CPU core count, OpenGL ES version, and
 * [RenderBackendProbe] Vulkan capability metadata (without opening EGL or Vulkan).
 */
enum class DevicePerformanceTier(
    val key: String,
    val recommendedPreset: GraphicsPreset,
) {
    LOW_RAM(key = "low_ram", recommendedPreset = GraphicsPreset.LOW),
    BUDGET(key = "budget", recommendedPreset = GraphicsPreset.LOW_MID),
    MID_RANGE(key = "mid_range", recommendedPreset = GraphicsPreset.MID),
    HIGH_END(key = "high_end", recommendedPreset = GraphicsPreset.MID_HIGH),
}

/**
 * Snapshot of device hardware capabilities probed at startup without initializing
 * any native graphics context.
 */
data class DeviceCapabilityProfile(
    val isLowRamDevice: Boolean = false,
    val totalRamBytes: Long = 0L,
    val memoryClassMb: Int = 0,
    val cpuCores: Int = 0,
    val glesMajor: Int = 3,
    val glesMinor: Int = 0,
    val vulkan11Supported: Boolean = false,
    val vulkanDriverDenylisted: Boolean = false,
    val tier: DevicePerformanceTier = DevicePerformanceTier.MID_RANGE,
) {
    /** Recommended [GraphicsPreset] matched to [tier]. */
    val recommendedPreset: GraphicsPreset
        get() = tier.recommendedPreset

    /** Total physical RAM in GiB (0.0 when unavailable). */
    val totalRamGb: Double
        get() = if (totalRamBytes > 0L) totalRamBytes.toDouble() / DeviceCapabilityProbe.BYTES_PER_GIB else 0.0
}

/**
 * Pure-Kotlin + Android startup hardware capability probe and performance-tier classifier.
 *
 * Reads only [ActivityManager], [Runtime], and [RenderBackendProbe] metadata without
 * touching EGL, OpenGL ES, or Vulkan driver initialization.
 */
object DeviceCapabilityProbe {
    const val BYTES_PER_MIB: Long = 1024L * 1024L
    const val BYTES_PER_GIB: Long = 1024L * 1024L * 1024L

    /** Physical RAM ceiling (3.5 GiB) for classifying 2 GB and 3 GB devices as [DevicePerformanceTier.LOW_RAM]. */
    const val LOW_RAM_THRESHOLD_BYTES: Long = 3_584L * BYTES_PER_MIB

    /** Physical RAM ceiling (5.5 GiB) for classifying 4 GB devices as [DevicePerformanceTier.BUDGET]. */
    const val BUDGET_RAM_THRESHOLD_BYTES: Long = 5_632L * BYTES_PER_MIB

    /** Physical RAM floor (7.5 GiB) for classifying 8 GB+ devices as [DevicePerformanceTier.HIGH_END]. */
    const val HIGH_END_RAM_THRESHOLD_BYTES: Long = 7_680L * BYTES_PER_MIB

    const val LOW_RAM_MEMORY_CLASS_MB: Int = 128
    const val BUDGET_MEMORY_CLASS_MB: Int = 192
    const val BUDGET_CPU_CORE_MAX: Int = 4
    const val HIGH_END_CPU_CORE_MIN: Int = 8

    /** Pure-Kotlin tier classifier for JVM unit testing and deterministic startup classification. */
    fun classifyTier(
        isLowRamDevice: Boolean,
        totalRamBytes: Long,
        memoryClassMb: Int,
        cpuCores: Int,
        glesMajor: Int,
        vulkan11Supported: Boolean,
        vulkanDriverDenylisted: Boolean,
    ): DevicePerformanceTier = when {
        isLowRamDevice ||
            (totalRamBytes in 1L until LOW_RAM_THRESHOLD_BYTES) ||
            (memoryClassMb in 1..LOW_RAM_MEMORY_CLASS_MB) ||
            (glesMajor in 1..2) -> DevicePerformanceTier.LOW_RAM

        (totalRamBytes in 1L until BUDGET_RAM_THRESHOLD_BYTES) ||
            (memoryClassMb in 1..BUDGET_MEMORY_CLASS_MB) ||
            (cpuCores in 1..BUDGET_CPU_CORE_MAX) ||
            vulkanDriverDenylisted -> DevicePerformanceTier.BUDGET

        totalRamBytes >= HIGH_END_RAM_THRESHOLD_BYTES &&
            cpuCores >= HIGH_END_CPU_CORE_MIN &&
            glesMajor >= 3 &&
            vulkan11Supported &&
            !vulkanDriverDenylisted -> DevicePerformanceTier.HIGH_END

        else -> DevicePerformanceTier.MID_RANGE
    }

    /** Build a classified [DeviceCapabilityProfile] from raw hardware signals. */
    fun classify(
        isLowRamDevice: Boolean,
        totalRamBytes: Long,
        memoryClassMb: Int,
        cpuCores: Int,
        glesMajor: Int,
        glesMinor: Int,
        vulkan11Supported: Boolean,
        vulkanDriverDenylisted: Boolean,
    ): DeviceCapabilityProfile {
        val tier = classifyTier(
            isLowRamDevice = isLowRamDevice,
            totalRamBytes = totalRamBytes,
            memoryClassMb = memoryClassMb,
            cpuCores = cpuCores,
            glesMajor = glesMajor,
            vulkan11Supported = vulkan11Supported,
            vulkanDriverDenylisted = vulkanDriverDenylisted,
        )
        return DeviceCapabilityProfile(
            isLowRamDevice = isLowRamDevice,
            totalRamBytes = totalRamBytes,
            memoryClassMb = memoryClassMb,
            cpuCores = cpuCores,
            glesMajor = glesMajor,
            glesMinor = glesMinor,
            vulkan11Supported = vulkan11Supported,
            vulkanDriverDenylisted = vulkanDriverDenylisted,
            tier = tier,
        )
    }

    /** Probe physical RAM (`totalMemBytes`) and `ActivityManager.isLowRamDevice` safely. */
    fun probeMemory(context: Context): Pair<Long, Boolean> = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        if (am == null) return@runCatching 0L to false
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        memInfo.totalMem.coerceAtLeast(0L) to am.isLowRamDevice
    }.getOrDefault(0L to false)

    /**
     * Probe device RAM, CPU cores, OpenGL ES version, and Vulkan 1.1 capability from Android
     * system services without opening an EGL or Vulkan context.
     *
     * Pass [allowEglProbe] = `true` only from background threads when an offscreen EGL probe is
     * explicitly desired; cold startup paths must keep the default `false`.
     */
    fun probe(
        context: Context,
        allowEglProbe: Boolean = false,
    ): DeviceCapabilityProfile = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val isLowRam = am?.isLowRamDevice ?: false
        val totalRamBytes = memInfo.totalMem.coerceAtLeast(0L)
        val memoryClassMb = am?.memoryClass?.coerceAtLeast(0) ?: 0
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(0)
        val (glesMajor, glesMinor) = RenderBackendProbe.detectDeviceGlEsVersion(context)
        val vulkanCapability = RenderBackendProbe.detectDeviceVulkanCapability(
            context,
            allowEglProbe = allowEglProbe,
        )
        val vulkanDenylisted = RenderBackendProbe.isVulkanDriverDenylisted(vulkanCapability)
        classify(
            isLowRamDevice = isLowRam,
            totalRamBytes = totalRamBytes,
            memoryClassMb = memoryClassMb,
            cpuCores = cpuCores,
            glesMajor = glesMajor,
            glesMinor = glesMinor,
            vulkan11Supported = vulkanCapability.isVulkan11OrHigher,
            vulkanDriverDenylisted = vulkanDenylisted,
        )
    }.getOrDefault(DeviceCapabilityProfile())

    fun probeHardwareProfile(context: Context): DeviceHardwareProfile {
        val am = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()
        val isLowRamDevice = runCatching { am?.isLowRamDevice == true }.getOrDefault(false)
        val totalRamBytes = runCatching {
            if (am == null) {
                0L
            } else {
                val memInfo = ActivityManager.MemoryInfo()
                am.getMemoryInfo(memInfo)
                memInfo.totalMem.coerceAtLeast(0L)
            }
        }.getOrDefault(0L)
        val memoryClassMb = runCatching { am?.memoryClass ?: 0 }.getOrDefault(0).coerceAtLeast(0)
        val largeMemoryClassMb = runCatching { am?.largeMemoryClass ?: 0 }.getOrDefault(0).coerceAtLeast(0)
        val maxHeapBytes = runCatching { Runtime.getRuntime().maxMemory() }.getOrDefault(0L).coerceAtLeast(0L)
        val mediaPerformanceClass = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { Build.VERSION.MEDIA_PERFORMANCE_CLASS }.getOrDefault(0).coerceAtLeast(0)
        } else {
            0
        }
        val (glesMajor, glesMinor) = runCatching {
            RenderBackendProbe.detectDeviceGlEsVersion(context)
        }.getOrDefault(0 to 0)
        val vulkanCapability = runCatching {
            RenderBackendProbe.detectDeviceVulkanCapability(context, allowEglProbe = false)
        }.getOrNull()
        return DeviceHardwareProfile(
            isLowRamDevice = isLowRamDevice,
            totalRamBytes = totalRamBytes,
            memoryClassMb = memoryClassMb,
            largeMemoryClassMb = largeMemoryClassMb,
            maxHeapBytes = maxHeapBytes,
            mediaPerformanceClass = mediaPerformanceClass,
            glesMajor = glesMajor.coerceAtLeast(0),
            glesMinor = glesMinor.coerceAtLeast(0),
            vulkanSupported = vulkanCapability?.supported == true,
            vulkanMajor = (vulkanCapability?.major ?: 0).coerceAtLeast(0),
            vulkanMinor = (vulkanCapability?.minor ?: 0).coerceAtLeast(0),
            gpuRenderer = vulkanCapability?.gpuRenderer.orEmpty(),
        )
    }

    fun probeDeviceTier(context: Context): DeviceTier = classifyDeviceTier(probeHardwareProfile(context))

    fun probeDefaults(context: Context): DeviceTierDefaults = DeviceTierDefaults.forTier(probeDeviceTier(context))
}
