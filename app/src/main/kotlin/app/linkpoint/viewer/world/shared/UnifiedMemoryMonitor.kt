package app.linkpoint.viewer.world.shared

import android.os.Debug
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified GPU + process memory snapshot replacing texture-only VRAM accounting across both
 * Filament and OpenGL ES backends.
 *
 * [nativePssKb] and [graphicsPssKb] are `-1` when not yet sampled or unavailable.
 */
internal data class UnifiedMemorySnapshot(
    val textureBytes: Long = 0L,
    val geometryBytes: Long = 0L,
    val shadowBufferBytes: Long = 0L,
    val nativePssKb: Int = UNMEASURED_KB,
    val graphicsPssKb: Int = UNMEASURED_KB,
) {
    val trackedGpuBytes: Long
        get() = textureBytes.coerceAtLeast(0L) +
            geometryBytes.coerceAtLeast(0L) +
            shadowBufferBytes.coerceAtLeast(0L)

    val textureMb: Int get() = bytesToMb(textureBytes)
    val geometryMb: Int get() = bytesToMb(geometryBytes)
    val shadowMb: Int get() = bytesToMb(shadowBufferBytes)
    val trackedGpuMb: Int get() = bytesToMb(trackedGpuBytes)
    val nativePssMb: Int get() = if (nativePssKb >= 0) nativePssKb / 1024 else UNMEASURED_KB
    val graphicsPssMb: Int get() = if (graphicsPssKb >= 0) graphicsPssKb / 1024 else UNMEASURED_KB

    companion object {
        const val UNMEASURED_KB: Int = -1
        private const val BYTES_PER_MIB: Long = 1024L * 1024L

        fun bytesToMb(bytes: Long): Int = (bytes.coerceAtLeast(0L) / BYTES_PER_MIB).toInt()

        /**
         * Estimates GPU memory consumed by active directional sun shadow cascades and punctual
         * spot shadow maps (assuming 32-bit depth/moment storage per texel).
         */
        fun estimateShadowBufferBytes(
            sunShadowsActive: Boolean,
            sunMapSize: Int,
            sunCascades: Int,
            spotShadowMapSizes: Collection<Int> = emptyList(),
            bytesPerTexel: Long = 4L,
        ): Long {
            var total = 0L
            if (sunShadowsActive && sunMapSize > 0 && sunCascades > 0) {
                val side = sunMapSize.toLong()
                total += side * side * bytesPerTexel * sunCascades.toLong()
            }
            for (spotSize in spotShadowMapSizes) {
                if (spotSize > 0) {
                    val side = spotSize.toLong()
                    total += side * side * bytesPerTexel
                }
            }
            return total
        }
    }
}

/**
 * Throttled off-render-thread `Debug.MemoryInfo` sampler.
 *
 * Enforces a minimum cadence of [minIntervalNanos] (default 2 seconds) so binder IPC never stalls
 * frame pacing. Reads on the render thread are lock-free `@Volatile` loads with zero allocations.
 */
internal class ProcessMemorySampler(
    private val minIntervalNanos: Long = DEFAULT_SAMPLE_INTERVAL_NS,
    private val sampleProvider: () -> Pair<Int, Int> = ::sampleProcessMemoryKb,
    private val executorFactory: () -> ExecutorService = ::createDefaultExecutor,
) {
    @Volatile
    var nativePssKb: Int = UnifiedMemorySnapshot.UNMEASURED_KB
        private set

    @Volatile
    var graphicsPssKb: Int = UnifiedMemorySnapshot.UNMEASURED_KB
        private set

    private var lastScheduledNanos: Long = 0L
    private val inFlight = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    @Volatile
    private var executor: ExecutorService? = null

    /**
     * Schedules an asynchronous `Debug.MemoryInfo` query if at least [minIntervalNanos] have
     * elapsed since the last sample and no query is currently in flight.
     *
     * Returns `true` if a new background sample was scheduled.
     */
    fun maybeScheduleSample(nowNanos: Long): Boolean {
        if (closed.get()) return false
        if (lastScheduledNanos != 0L && nowNanos - lastScheduledNanos < minIntervalNanos) {
            return false
        }
        if (!inFlight.compareAndSet(false, true)) {
            return false
        }
        lastScheduledNanos = nowNanos
        val exec = ensureExecutor()
        val submitted = runCatching {
            exec.execute {
                try {
                    if (!closed.get()) {
                        val (nativeKb, graphicsKb) = sampleProvider()
                        nativePssKb = nativeKb
                        graphicsPssKb = graphicsKb
                    }
                } finally {
                    inFlight.set(false)
                }
            }
            true
        }.getOrDefault(false)
        if (!submitted) {
            inFlight.set(false)
        }
        return submitted
    }

    fun close() {
        if (closed.compareAndSet(false, true)) {
            executor?.shutdownNow()
            executor = null
        }
    }

    private fun ensureExecutor(): ExecutorService {
        executor?.let { return it }
        synchronized(this) {
            executor?.let { return it }
            val created = executorFactory()
            executor = created
            return created
        }
    }

    companion object {
        const val DEFAULT_SAMPLE_INTERVAL_NS: Long = 2_000_000_000L

        private fun createDefaultExecutor(): ExecutorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "linkpoint-pss-sampler").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }

        private fun sampleProcessMemoryKb(): Pair<Int, Int> = runCatching {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            val nativeKb = info.nativePss.takeIf { it >= 0 } ?: UnifiedMemorySnapshot.UNMEASURED_KB
            val graphicsKb = info.getMemoryStat("summary.graphics")?.toIntOrNull()?.takeIf { it >= 0 }
                ?: UnifiedMemorySnapshot.UNMEASURED_KB
            nativeKb to graphicsKb
        }.getOrDefault(UnifiedMemorySnapshot.UNMEASURED_KB to UnifiedMemorySnapshot.UNMEASURED_KB)
    }
}
