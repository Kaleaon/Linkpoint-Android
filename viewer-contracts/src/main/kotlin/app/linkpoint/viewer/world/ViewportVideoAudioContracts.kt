package app.linkpoint.viewer.world

import java.util.concurrent.atomic.AtomicLong

/**
 * Consumer handle for draining interleaved 16-bit stereo PCM frames captured in-process
 * from the 3D world audio mixer.
 */
interface VideoAudioPcmTap : AutoCloseable {
    val sampleRateHz: Int
    val channelCount: Int

    /**
     * Drain up to [maxSamples] interleaved 16-bit PCM samples into [dest] starting at [offset].
     * Always drains a whole number of multi-channel frames (multiple of [channelCount]).
     * Never blocks or allocates.
     */
    fun drainInterleavedPcm16(
        dest: ShortArray,
        offset: Int = 0,
        maxSamples: Int = dest.size - offset,
    ): Int

    override fun close()
}

/**
 * Lock-free single-producer, single-consumer bounded ring buffer for interleaved 16-bit PCM.
 *
 * Designed for real-time audio capture on `THREAD_PRIORITY_URGENT_AUDIO`:
 * - [offer] never allocates and never blocks; excess samples are dropped in whole-frame units
 *   so left/right channels never become misaligned.
 * - [drain] never allocates and never blocks; returns a whole number of frames.
 */
class StereoPcmRingBuffer(
    capacityFrames: Int = DEFAULT_CAPACITY_FRAMES,
    val channelCount: Int = STEREO_CHANNELS,
) {
    init {
        require(capacityFrames > 0) { "capacityFrames must be positive ($capacityFrames)" }
        require(channelCount > 0) { "channelCount must be positive ($channelCount)" }
    }

    val capacityFrames: Int = nextPowerOfTwo(capacityFrames)
    val capacitySamples: Int = this.capacityFrames * channelCount
    private val buffer = ShortArray(capacitySamples)
    private val writeSampleIndex = AtomicLong(0L)
    private val readSampleIndex = AtomicLong(0L)
    private val droppedSampleCount = AtomicLong(0L)

    val droppedSamples: Long
        get() = droppedSampleCount.get()

    val droppedFrames: Long
        get() = droppedSampleCount.get() / channelCount

    fun availableSamples(): Int {
        val written = writeSampleIndex.get()
        val read = readSampleIndex.get()
        return (written - read).coerceIn(0L, capacitySamples.toLong()).toInt()
    }

    fun availableFrames(): Int = availableSamples() / channelCount

    /**
     * Non-blocking producer write. Copies whole frames from [pcm] into the ring buffer,
     * dropping any tail frames that do not fit. Returns the number of samples accepted.
     */
    fun offer(
        pcm: ShortArray,
        offset: Int = 0,
        sampleCount: Int = pcm.size - offset,
    ): Int {
        if (sampleCount <= 0) return 0
        val alignedRequest = (sampleCount / channelCount) * channelCount
        if (alignedRequest <= 0) return 0

        val w = writeSampleIndex.get()
        val r = readSampleIndex.get()
        val used = (w - r).coerceAtLeast(0L).toInt()
        val freeSamples = ((capacitySamples - used).coerceAtLeast(0) / channelCount) * channelCount
        if (freeSamples <= 0) {
            val _ = droppedSampleCount.addAndGet(alignedRequest.toLong())
            return 0
        }

        val toWrite = minOf(alignedRequest, freeSamples)
        val writePos = (w % capacitySamples).toInt()
        val firstChunk = minOf(toWrite, capacitySamples - writePos)
        pcm.copyInto(buffer, destinationOffset = writePos, startIndex = offset, endIndex = offset + firstChunk)
        val secondChunk = toWrite - firstChunk
        if (secondChunk > 0) {
            pcm.copyInto(buffer, destinationOffset = 0, startIndex = offset + firstChunk, endIndex = offset + firstChunk + secondChunk)
        }
        writeSampleIndex.set(w + toWrite.toLong())

        val dropped = alignedRequest - toWrite
        if (dropped > 0) {
            val _ = droppedSampleCount.addAndGet(dropped.toLong())
        }
        return toWrite
    }

    /**
     * Non-blocking consumer read. Copies up to [maxSamples] (aligned to whole frames) into [dest].
     * Returns the number of samples copied.
     */
    fun drain(
        dest: ShortArray,
        offset: Int = 0,
        maxSamples: Int = dest.size - offset,
    ): Int {
        if (maxSamples <= 0) return 0
        val alignedRequest = (maxSamples / channelCount) * channelCount
        if (alignedRequest <= 0) return 0

        val r = readSampleIndex.get()
        val w = writeSampleIndex.get()
        val available = ((w - r).coerceAtLeast(0L).toInt() / channelCount) * channelCount
        if (available <= 0) return 0

        val toRead = minOf(alignedRequest, available)
        val readPos = (r % capacitySamples).toInt()
        val firstChunk = minOf(toRead, capacitySamples - readPos)
        buffer.copyInto(dest, destinationOffset = offset, startIndex = readPos, endIndex = readPos + firstChunk)
        val secondChunk = toRead - firstChunk
        if (secondChunk > 0) {
            buffer.copyInto(dest, destinationOffset = offset + firstChunk, startIndex = 0, endIndex = secondChunk)
        }
        readSampleIndex.set(r + toRead.toLong())
        return toRead
    }

    fun clear() {
        readSampleIndex.set(writeSampleIndex.get())
    }

    companion object {
        const val STEREO_CHANNELS: Int = 2

        /** 32,768 stereo frames (~743 ms at 44.1 kHz, 128 KB). */
        const val DEFAULT_CAPACITY_FRAMES: Int = 32_768

        private fun nextPowerOfTwo(value: Int): Int {
            var v = value.coerceAtLeast(1) - 1
            v = v or (v shr 1)
            v = v or (v shr 2)
            v = v or (v shr 4)
            v = v or (v shr 8)
            v = v or (v shr 16)
            return v + 1
        }
    }
}
