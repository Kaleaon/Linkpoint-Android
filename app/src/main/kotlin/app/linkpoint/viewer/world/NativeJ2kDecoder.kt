package app.linkpoint.viewer.world

import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kException
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.J2kNativeDecoder
import java.util.concurrent.atomic.AtomicLong

/** Atomic decode latency and count snapshot for [NativeJ2kDecoder]. */
data class NativeJ2kTelemetrySnapshot(
    val decodeCount: Long = 0L,
    val failureCount: Long = 0L,
    val meanDecodeMs: Float? = null,
    val lastDecodeMs: Float? = null,
    val maxDecodeMs: Float? = null,
)

/**
 * JNI bridge to `liblinkpoint_j2k.so` providing fast native OpenJPEG JPEG 2000 decoding
 * with native `discardLevels` (`cp_reduce`) and pre-allocation `maxSourcePixels` enforcement.
 *
 * Gracefully degrades to unavailable on host JVM unit tests where native Android `.so`
 * libraries are not loaded, allowing [J2kDecoder] to fall back transparently to pure Kotlin.
 */
object NativeJ2kDecoder : J2kNativeDecoder {
    private const val STATUS_OK = 0
    private const val STATUS_IMAGE_TOO_LARGE = 2
    private const val NANOS_PER_MS = 1_000_000.0

    private val decodeCountCounter = AtomicLong(0L)
    private val failureCountCounter = AtomicLong(0L)
    private val totalDecodeNanosCounter = AtomicLong(0L)
    private val lastDecodeNanosCounter = AtomicLong(-1L)
    private val maxDecodeNanosCounter = AtomicLong(0L)

    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("linkpoint_j2k")
        true
    }.getOrDefault(false)

    val isAvailable: Boolean
        get() = libraryLoaded && runCatching { nativeIsAvailable() }.getOrDefault(false)

    /** Returns an immutable snapshot of native OpenJPEG decode counts and latency. */
    fun telemetrySnapshot(): NativeJ2kTelemetrySnapshot {
        val count = decodeCountCounter.get()
        val failures = failureCountCounter.get()
        val totalNs = totalDecodeNanosCounter.get()
        val lastNs = lastDecodeNanosCounter.get()
        val maxNs = maxDecodeNanosCounter.get()
        return NativeJ2kTelemetrySnapshot(
            decodeCount = count,
            failureCount = failures,
            meanDecodeMs = if (count > 0L) (totalNs.toDouble() / (count.toDouble() * NANOS_PER_MS)).toFloat() else null,
            lastDecodeMs = if (lastNs >= 0L) (lastNs / NANOS_PER_MS).toFloat() else null,
            maxDecodeMs = if (count > 0L) (maxNs / NANOS_PER_MS).toFloat() else null,
        )
    }

    /** Resets native decode telemetry counters (primarily for tests). */
    fun resetTelemetry() {
        decodeCountCounter.set(0L)
        failureCountCounter.set(0L)
        totalDecodeNanosCounter.set(0L)
        lastDecodeNanosCounter.set(-1L)
        maxDecodeNanosCounter.set(0L)
    }

    /**
     * Install this native OpenJPEG backend into [J2kDecoder] when `liblinkpoint_j2k.so`
     * is available on the current runtime. Returns `true` if installed.
     */
    fun installIfAvailable(): Boolean {
        if (!isAvailable) return false
        J2kDecoder.installNativeDecoder(this)
        return true
    }

    override fun decode(
        bytes: ByteArray,
        discardLevels: Int,
        maxSourcePixels: Long,
    ): J2kImage? {
        if (!libraryLoaded || bytes.isEmpty()) return null
        return decodeWithTiming(
            bytes = bytes,
            discardLevels = discardLevels,
            maxSourcePixels = maxSourcePixels,
            decodeFn = ::nativeDecode,
        )
    }

    internal fun decodeWithTiming(
        bytes: ByteArray,
        discardLevels: Int,
        maxSourcePixels: Long,
        decodeFn: (j2kBytes: ByteArray, discardLevels: Int, maxSourcePixels: Long, outMeta: IntArray) -> ByteArray?,
    ): J2kImage? {
        if (bytes.isEmpty()) return null
        val meta = IntArray(4)
        val startNanos = System.nanoTime()
        val pixels = runCatching {
            decodeFn(
                bytes,
                discardLevels.coerceAtLeast(0),
                maxSourcePixels.coerceAtLeast(1L),
                meta,
            )
        }.getOrNull()
        val elapsedNanos = (System.nanoTime() - startNanos).coerceAtLeast(0L)
        val status = meta[0]
        if (status == STATUS_IMAGE_TOO_LARGE) {
            val _ = failureCountCounter.incrementAndGet()
            throw J2kException("Image is too large")
        }
        if (status != STATUS_OK || pixels == null) {
            val _ = failureCountCounter.incrementAndGet()
            return null
        }
        val width = meta[1]
        val height = meta[2]
        val components = meta[3]
        if (width <= 0 || height <= 0 || components !in 1..4) {
            val _ = failureCountCounter.incrementAndGet()
            return null
        }
        val expectedBytes = width.toLong() * height.toLong() * components.toLong()
        if (pixels.size.toLong() != expectedBytes) {
            val _ = failureCountCounter.incrementAndGet()
            return null
        }
        recordDecodeSuccessNanos(elapsedNanos)
        return J2kImage(width = width, height = height, components = components, data = pixels)
    }

    private fun recordDecodeSuccessNanos(durationNanos: Long) {
        val safeNanos = durationNanos.coerceAtLeast(0L)
        val _ = decodeCountCounter.incrementAndGet()
        val _ = totalDecodeNanosCounter.addAndGet(safeNanos)
        lastDecodeNanosCounter.set(safeNanos)
        var prevMax = maxDecodeNanosCounter.get()
        while (safeNanos > prevMax && !maxDecodeNanosCounter.compareAndSet(prevMax, safeNanos)) {
            prevMax = maxDecodeNanosCounter.get()
        }
    }

    @JvmStatic
    private external fun nativeIsAvailable(): Boolean

    @JvmStatic
    private external fun nativeDecode(
        j2kBytes: ByteArray,
        discardLevels: Int,
        maxSourcePixels: Long,
        outMeta: IntArray,
    ): ByteArray?
}
