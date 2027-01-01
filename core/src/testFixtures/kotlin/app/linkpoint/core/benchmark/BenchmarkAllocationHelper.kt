package app.linkpoint.core.benchmark

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.util.Locale

/**
 * Shared JVM thread heap-allocation measurement helper for hot-path `benchmarkTest` suites.
 *
 * Queries `com.sun.management.ThreadMXBean.getCurrentThreadAllocatedBytes`, primes allocation
 * accounting before sampling, records per-pass byte deltas with `unit = "bytes"` via
 * [BenchmarkReporter.recordSamples], and optionally enforces a hard per-pass byte ceiling.
 *
 * Degrades cleanly (returning `null` without crashing) on JVMs where
 * `com.sun.management.ThreadMXBean` is absent or thread allocation measurement is unsupported
 * or disabled.
 */
object BenchmarkAllocationHelper {
    const val DEFAULT_SAMPLE_COUNT: Int = 30

    /**
     * SAM callback invoked for each warmup and measured pass. Using a primitive-int SAM interface
     * prevents `Int` boxing inside the allocation measurement window.
     */
    fun interface AllocationPass {
        fun run(pass: Int)
    }

    /**
     * Injectable allocation byte counter used for deterministic unit testing and safe JVM
     * probing. Returns a negative value when allocation accounting is unavailable, avoiding
     * boxed [Long] allocations inside the measured loop.
     */
    internal fun interface ThreadAllocatedBytesSource {
        fun currentThreadAllocatedBytes(): Long
    }

    /**
     * Summary of per-pass allocated byte deltas recorded during a measurement run.
     */
    data class AllocationMeasurement(
        val samplesBytes: LongArray,
        val minBytes: Long,
        val medianBytes: Double,
        val p95Bytes: Double,
        val maxBytes: Long,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AllocationMeasurement) return false
            return samplesBytes.contentEquals(other.samplesBytes) &&
                minBytes == other.minBytes &&
                medianBytes == other.medianBytes &&
                p95Bytes == other.p95Bytes &&
                maxBytes == other.maxBytes
        }

        override fun hashCode(): Int {
            var result = samplesBytes.contentHashCode()
            result = 31 * result + minBytes.hashCode()
            result = 31 * result + medianBytes.hashCode()
            result = 31 * result + p95Bytes.hashCode()
            result = 31 * result + maxBytes.hashCode()
            return result
        }
    }

    private const val UNSUPPORTED_BYTES: Long = -1L

    private val defaultSource = ThreadAllocatedBytesSource {
        try {
            SunThreadMxBeanBridge.currentThreadAllocatedBytes()
        } catch (_: LinkageError) {
            UNSUPPORTED_BYTES
        } catch (_: UnsupportedOperationException) {
            UNSUPPORTED_BYTES
        }
    }

    /**
     * Returns `true` when the current JVM supports and has enabled per-thread allocation
     * accounting via `com.sun.management.ThreadMXBean`.
     */
    fun isSupported(): Boolean = defaultSource.currentThreadAllocatedBytes() >= 0L

    /**
     * Measures current-thread heap allocations across [sampleCount] passes, records them to
     * [BenchmarkReporter] with `unit = "bytes"`, and optionally asserts that no pass exceeds
     * [maxAllowedBytes].
     *
     * Returns the recorded [AllocationMeasurement], or `null` if the current JVM does not support
     * per-thread allocation accounting.
     */
    fun measureAndRecord(
        suite: String,
        metric: String,
        sampleCount: Int = DEFAULT_SAMPLE_COUNT,
        warmupPasses: Int = 0,
        maxAllowedBytes: Long? = null,
        passRunner: AllocationPass,
    ): AllocationMeasurement? = measureAndRecord(
        suite = suite,
        metric = metric,
        sampleCount = sampleCount,
        warmupPasses = warmupPasses,
        maxAllowedBytes = maxAllowedBytes,
        source = defaultSource,
        passRunner = passRunner,
    )

    internal fun measureAndRecord(
        suite: String,
        metric: String,
        sampleCount: Int = DEFAULT_SAMPLE_COUNT,
        warmupPasses: Int = 0,
        maxAllowedBytes: Long? = null,
        source: ThreadAllocatedBytesSource,
        passRunner: AllocationPass,
    ): AllocationMeasurement? {
        require(suite.isNotBlank()) { "suite must not be blank" }
        require(metric.isNotBlank()) { "metric must not be blank" }
        require(sampleCount >= 1) { "sampleCount must be >= 1, got $sampleCount" }
        require(warmupPasses >= 0) { "warmupPasses must be >= 0, got $warmupPasses" }
        if (maxAllowedBytes != null) {
            require(maxAllowedBytes >= 0L) { "maxAllowedBytes must be >= 0, got $maxAllowedBytes" }
        }

        if (source.currentThreadAllocatedBytes() < 0L) {
            return null
        }

        for (w in 0 until warmupPasses) {
            passRunner.run(w)
        }

        // Pre-allocate sample storage and prime ThreadMXBean accounting before entering the
        // measured loop so first-call initialization does not pollute pass 0.
        val rawSamples = LongArray(sampleCount) { UNSUPPORTED_BYTES }
        val _ = source.currentThreadAllocatedBytes()

        var validCount = 0
        for (pass in 0 until sampleCount) {
            val before = source.currentThreadAllocatedBytes()
            passRunner.run(pass)
            val after = source.currentThreadAllocatedBytes()
            if (before >= 0L && after >= 0L) {
                rawSamples[validCount] = (after - before).coerceAtLeast(0L)
                validCount++
            }
        }

        if (validCount == 0) {
            return null
        }

        val samplesBytes = if (validCount == sampleCount) rawSamples else rawSamples.copyOf(validCount)
        val samplesDouble = DoubleArray(validCount) { idx -> samplesBytes[idx].toDouble() }
        val sortedDouble = samplesDouble.copyOf()
        sortedDouble.sort()

        val minBytes = sortedDouble.first().toLong()
        val medianBytes = BenchmarkReporter.computeMedian(sortedDouble)
        val p95Bytes = BenchmarkReporter.computePercentile(sortedDouble, 95)
        val maxBytes = sortedDouble.last().toLong()

        BenchmarkReporter.recordSamples(
            suite = suite,
            metric = metric,
            unit = "bytes",
            samples = samplesDouble,
        )

        if (maxAllowedBytes != null && maxBytes > maxAllowedBytes) {
            throw AssertionError(
                "Steady-state allocation ceiling exceeded for $suite::$metric: " +
                    "max=${maxBytes}B > budget=${maxAllowedBytes}B " +
                    "(median=${String.format(Locale.US, "%.1f", medianBytes)}B, " +
                    "p95=${String.format(Locale.US, "%.1f", p95Bytes)}B, " +
                    "min=${minBytes}B, " +
                    "samples=${samplesBytes.contentToString()})",
            )
        }

        return AllocationMeasurement(
            samplesBytes = samplesBytes,
            minBytes = minBytes,
            medianBytes = medianBytes,
            p95Bytes = p95Bytes,
            maxBytes = maxBytes,
        )
    }

    /**
     * Isolated bridge referencing `com.sun.management.ThreadMXBean` so outer class loading never
     * fails on JVMs that omit `jdk.management`.
     */
    private object SunThreadMxBeanBridge {
        private val threadBean: ThreadMXBean? =
            (ManagementFactory.getThreadMXBean() as? ThreadMXBean)
                ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }

        fun currentThreadAllocatedBytes(): Long {
            val bean = threadBean ?: return UNSUPPORTED_BYTES
            val bytes = bean.currentThreadAllocatedBytes
            return if (bytes >= 0L) bytes else UNSUPPORTED_BYTES
        }
    }
}
