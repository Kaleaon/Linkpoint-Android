package app.linkpoint.viewer.world.shared

/**
 * Runtime physical memory capability snapshot probed via Android's `ActivityManager`
 * (`MemoryInfo.totalMem` and `isLowRamDevice`).
 *
 * When [totalPhysicalRamBytes] is `0L` (e.g., pure JVM tests without an Android `Context`),
 * [RenderMemoryBudget.effectiveVramBudgetMb] falls back to the Java heap-based cap.
 */
data class DeviceMemoryProfile(
    val totalPhysicalRamBytes: Long,
    val isLowRamDevice: Boolean = false,
    val maxJavaHeapBytes: Long = Runtime.getRuntime().maxMemory(),
) {
    val totalPhysicalRamMb: Int
        get() = (totalPhysicalRamBytes / RenderMemoryBudget.BYTES_PER_MIB).toInt().coerceAtLeast(0)
}

/**
 * Physical-RAM ceiling helpers shared with [app.linkpoint.viewer.MemoryBudgetProfile].
 *
 * All GPU, material, shared CPU, native staging, and asset fetcher budgets are computed centrally
 * by [app.linkpoint.viewer.MemoryBudgetProfile.forDevice].
 */
object RenderMemoryBudget {
    const val MIN_VRAM_BUDGET_MB: Int = 64
    const val MAX_VRAM_BUDGET_MB: Int = 1024
    const val DEFAULT_VRAM_BUDGET_MB: Int = 256
    const val REFERENCE_HIGH_VRAM_BUDGET_MB: Int = 512

    const val BYTES_PER_KIB: Long = 1024L
    const val BYTES_PER_MIB: Long = 1024L * 1024L

    // Physical RAM class thresholds (accounting for ~5-10% kernel/modem carve-out on Android).
    private const val RAM_CLASS_2GB_MAX_MB: Long = 2304L
    private const val RAM_CLASS_3GB_MAX_MB: Long = 3328L
    private const val RAM_CLASS_4GB_MAX_MB: Long = 4608L
    private const val RAM_CLASS_6GB_MAX_MB: Long = 6656L

    /**
     * Safe effective VRAM budget ceiling (in MiB) derived from physical device RAM and
     * Android's low-RAM flag, immune to `android:largeHeap="true"` heap inflation.
     */
    fun physicalRamCeilingMb(
        totalPhysicalRamBytes: Long,
        isLowRamDevice: Boolean = false,
    ): Int {
        val ramMb = (totalPhysicalRamBytes / BYTES_PER_MIB).coerceAtLeast(0L)
        if (ramMb <= 0L) return if (isLowRamDevice) 128 else MAX_VRAM_BUDGET_MB
        val tierCap = when {
            ramMb <= RAM_CLASS_2GB_MAX_MB -> if (isLowRamDevice) 96 else 128
            ramMb <= RAM_CLASS_3GB_MAX_MB -> 192
            ramMb <= RAM_CLASS_4GB_MAX_MB -> 256
            ramMb <= RAM_CLASS_6GB_MAX_MB -> 768
            else -> MAX_VRAM_BUDGET_MB
        }
        return if (isLowRamDevice) minOf(tierCap, 128) else tierCap
    }

    /**
     * Resolve the effective VRAM budget in MiB (`64..1024`), clamped to the device's
     * physical RAM ceiling when [memoryProfile] provides [DeviceMemoryProfile.totalPhysicalRamBytes] > 0,
     * or falling back to 40% of [DeviceMemoryProfile.maxJavaHeapBytes] when physical RAM is unavailable.
     */
    fun effectiveVramBudgetMb(
        requestedMb: Int,
        memoryProfile: DeviceMemoryProfile? = null,
    ): Int {
        val clamped = requestedMb.coerceIn(MIN_VRAM_BUDGET_MB, MAX_VRAM_BUDGET_MB)
        val ceilingMb = if (memoryProfile != null && memoryProfile.totalPhysicalRamBytes > 0L) {
            physicalRamCeilingMb(
                totalPhysicalRamBytes = memoryProfile.totalPhysicalRamBytes,
                isLowRamDevice = memoryProfile.isLowRamDevice,
            )
        } else {
            val maxHeapBytes = memoryProfile?.maxJavaHeapBytes ?: Runtime.getRuntime().maxMemory()
            val heapCapMb = (maxHeapBytes / BYTES_PER_MIB * 2L / 5L).toInt().coerceAtLeast(MIN_VRAM_BUDGET_MB)
            if (memoryProfile?.isLowRamDevice == true) minOf(heapCapMb, 128) else heapCapMb
        }
        return clamped.coerceAtMost(ceilingMb.coerceAtLeast(MIN_VRAM_BUDGET_MB))
    }
}
