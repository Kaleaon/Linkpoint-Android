package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Bounded RFC 9649 / Google WebP Container Spec animated WebP (`image/webp`) exporter.
 *
 * Enforces hard ceilings suitable for mobile messaging and Discord/Telegram sharing:
 * - Resolution capped within 720p (`1280 x 720`, aspect-preserving, even dimensions)
 * - Frame rate capped at `15 fps` (`minFrameDurationMs = 67 ms`)
 * - Total loop duration capped at `3 000 ms` (max `45` frames)
 * - Output container size capped at `5 MiB` (`5 242 880` bytes) via adaptive quality & frame thinning
 */
object AnimatedWebpEncoder {

    const val MIME_WEBP: String = "image/webp"
    const val FILE_EXTENSION: String = "webp"

    const val MAX_WIDTH: Int = 1280
    const val MAX_HEIGHT: Int = 720
    const val MAX_FPS: Int = 15
    const val MAX_DURATION_MS: Long = 3_000L
    const val MAX_OUTPUT_BYTES: Int = 5 * 1024 * 1024 // 5 MiB
    const val MIN_FRAME_DURATION_MS: Int = 67 // ceil(1000 / 15) -> <= 15 fps
    const val MAX_FRAME_COUNT: Int = 45 // 3s * 15 fps

    private const val DEFAULT_INITIAL_QUALITY: Int = 80
    private val QUALITY_STEPS: IntArray = intArrayOf(80, 68, 55, 42, 30, 22)
    private const val VP8X_ANIMATION_FLAG: Int = 0x02
    private const val VP8X_ALPHA_FLAG: Int = 0x10
    private const val ANMF_NO_BLEND_FLAG: Int = 0x02 // Do not blend (replace), do not dispose
    private const val ANMF_HEADER_SIZE: Int = 16
    private const val TEMP_DECODE_PREFIX: String = "linkpoint_webp_src_"
    private const val TEMP_DECODE_SUFFIX: String = ".mp4"

    /**
     * A single already-encoded WebP frame (either a full single-frame `RIFF....WEBP` file or raw
     * `VP8 `/`VP8L`/`ALPH` chunk bytes) paired with its display duration in milliseconds.
     */
    data class EncodedWebpFrame(
        val webpBytes: ByteArray,
        val durationMs: Int,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EncodedWebpFrame) return false
            return durationMs == other.durationMs && webpBytes.contentEquals(other.webpBytes)
        }

        override fun hashCode(): Int = 31 * webpBytes.contentHashCode() + durationMs
    }

    /**
     * Compute aspect-preserving target dimensions bounded within [maxWidth] x [maxHeight]
     * (default `1280 x 720`), snapped to even pixel dimensions `>= 2`.
     */
    fun computeBoundedDimensions(
        srcWidth: Int,
        srcHeight: Int,
        maxWidth: Int = MAX_WIDTH,
        maxHeight: Int = MAX_HEIGHT,
    ): Pair<Int, Int> {
        val safeW = srcWidth.coerceAtLeast(2)
        val safeH = srcHeight.coerceAtLeast(2)
        val capW = maxWidth.coerceAtLeast(2)
        val capH = maxHeight.coerceAtLeast(2)
        // Allow portrait clips to use the same 720p pixel budget oriented vertically.
        val (boundW, boundH) = if (safeH > safeW) {
            min(capW, capH) to maxOf(capW, capH)
        } else {
            maxOf(capW, capH) to min(capW, capH)
        }
        val scale = min(1.0, min(boundW.toDouble() / safeW.toDouble(), boundH.toDouble() / safeH.toDouble()))
        val rawW = (safeW * scale).roundToInt().coerceIn(2, boundW)
        val rawH = (safeH * scale).roundToInt().coerceIn(2, boundH)
        val evenW = (rawW and 1.inv()).coerceAtLeast(2)
        val evenH = (rawH and 1.inv()).coerceAtLeast(2)
        return evenW to evenH
    }

    /**
     * Normalize [requestedFps] and [requestedDurationMs] against the hard `15 fps` and `3 000 ms`
     * ceilings, returning `(effectiveFps, frameDurationMs, effectiveDurationMs)`.
     */
    fun clampTiming(
        requestedFps: Int = MAX_FPS,
        requestedDurationMs: Long = MAX_DURATION_MS,
    ): Triple<Int, Int, Long> {
        val effectiveFps = requestedFps.coerceIn(1, MAX_FPS)
        val frameDurationMs = ceil(1_000.0 / effectiveFps.toDouble()).toInt().coerceAtLeast(MIN_FRAME_DURATION_MS)
        val effectiveDurationMs = requestedDurationMs.coerceIn(frameDurationMs.toLong(), MAX_DURATION_MS)
        return Triple(effectiveFps, frameDurationMs, effectiveDurationMs)
    }

    /**
     * Select frame indices from a sequence of [totalFrames] at [sourceFrameDurationMs] so the
     * resulting animation never exceeds [MAX_FPS] (`MIN_FRAME_DURATION_MS`) or [MAX_DURATION_MS].
     * Returns `(selectedIndices, perFrameDurationMs)`.
     */
    fun selectBoundedFrameIndices(
        totalFrames: Int,
        sourceFrameDurationMs: Int,
        maxDurationMs: Long = MAX_DURATION_MS,
        maxFps: Int = MAX_FPS,
    ): Pair<List<Int>, Int> {
        if (totalFrames <= 0) return emptyList<Int>() to MIN_FRAME_DURATION_MS
        val safeSrcDuration = sourceFrameDurationMs.coerceAtLeast(1)
        val minAllowedDuration = ceil(1_000.0 / maxFps.coerceIn(1, MAX_FPS).toDouble())
            .toInt()
            .coerceAtLeast(MIN_FRAME_DURATION_MS)
        val stride = ceil(minAllowedDuration.toDouble() / safeSrcDuration.toDouble()).toInt().coerceAtLeast(1)
        val effectiveFrameDurationMs = (safeSrcDuration * stride).coerceAtLeast(minAllowedDuration)
        val clampedMaxDuration = maxDurationMs.coerceIn(effectiveFrameDurationMs.toLong(), MAX_DURATION_MS)
        val maxAllowedFrames = (clampedMaxDuration / effectiveFrameDurationMs.toLong())
            .toInt()
            .coerceIn(1, MAX_FRAME_COUNT)

        val indices = ArrayList<Int>(min(totalFrames, maxAllowedFrames))
        var i = 0
        while (i < totalFrames && indices.size < maxAllowedFrames) {
            val _ = indices.add(i)
            i += stride
        }
        return indices to effectiveFrameDurationMs
    }

    /**
     * Assemble a standards-compliant Animated WebP container (`RIFF` / `WEBP` / `VP8X` / `ANIM` /
     * `ANMF`...) from pre-encoded single-frame WebP payloads, enforcing duration, frame-rate, and
     * [maxOutputBytes] (default 5 MiB) ceilings.
     *
     * Returns `null` if [frames] is empty, no valid WebP frame chunks are found, or even a single
     * frame exceeds [maxOutputBytes].
     */
    fun muxAnimatedWebp(
        canvasWidth: Int,
        canvasHeight: Int,
        frames: List<EncodedWebpFrame>,
        loopCount: Int = 0,
        maxDurationMs: Long = MAX_DURATION_MS,
        maxOutputBytes: Int = MAX_OUTPUT_BYTES,
    ): ByteArray? {
        if (canvasWidth <= 0 || canvasHeight <= 0 || frames.isEmpty() || maxOutputBytes <= 64) {
            return null
        }
        val clampedWidth = canvasWidth.coerceIn(1, 0x1000000)
        val clampedHeight = canvasHeight.coerceIn(1, 0x1000000)
        val clampedMaxDurationMs = maxDurationMs.coerceIn(MIN_FRAME_DURATION_MS.toLong(), MAX_DURATION_MS)

        // Normalize frame durations (>= MIN_FRAME_DURATION_MS) and truncate once total duration > maxDurationMs.
        val normalizedFrames = ArrayList<Pair<ByteArray, Int>>()
        var hasAlpha = false
        var accumulatedMs = 0L
        for (frame in frames) {
            if (normalizedFrames.size >= MAX_FRAME_COUNT) break
            val extracted = extractFrameChunks(frame.webpBytes) ?: continue
            val frameDuration = frame.durationMs.coerceAtLeast(MIN_FRAME_DURATION_MS)
            if (normalizedFrames.isNotEmpty() && accumulatedMs + frameDuration > clampedMaxDurationMs) {
                break
            }
            if (extracted.hasAlpha) hasAlpha = true
            val _ = normalizedFrames.add(extracted.chunkBytes to frameDuration)
            accumulatedMs += frameDuration
        }
        if (normalizedFrames.isEmpty()) return null

        // Assemble, thinning/trimming frames if needed so output NEVER exceeds maxOutputBytes.
        var activeFrames: List<Pair<ByteArray, Int>> = normalizedFrames
        while (activeFrames.isNotEmpty()) {
            val assembled = writeAnimatedWebpContainer(
                canvasWidth = clampedWidth,
                canvasHeight = clampedHeight,
                frames = activeFrames,
                hasAlpha = hasAlpha,
                loopCount = loopCount.coerceIn(0, 0xFFFF),
            )
            if (assembled.size <= maxOutputBytes) {
                return assembled
            }
            if (activeFrames.size == 1) {
                return null
            }
            // Drop every second frame first (preserving total loop duration by doubling durations),
            // or drop trailing frame if down to 2 frames.
            activeFrames = if (activeFrames.size >= 4) {
                val thinned = ArrayList<Pair<ByteArray, Int>>((activeFrames.size + 1) / 2)
                var idx = 0
                while (idx < activeFrames.size) {
                    val (bytes, dur) = activeFrames[idx]
                    val nextDur = if (idx + 1 < activeFrames.size) dur + activeFrames[idx + 1].second else dur
                    val _ = thinned.add(bytes to nextDur.coerceAtMost(clampedMaxDurationMs.toInt()))
                    idx += 2
                }
                thinned
            } else {
                activeFrames.dropLast(1)
            }
        }
        return null
    }

    /**
     * Encode a list of [frames] (bitmaps) into a bounded Animated WebP container (`<= 720p`,
     * `<= 15 fps`, `<= 3 s`, `<= 5 MiB`). Does NOT recycle the caller's input [frames].
     *
     * [frameEncoder] can be injected in unit tests to supply deterministic WebP frame payloads.
     */
    fun encodeBitmapsToAnimatedWebp(
        frames: List<Bitmap>,
        sourceFrameDurationMs: Int = MIN_FRAME_DURATION_MS,
        maxDurationMs: Long = MAX_DURATION_MS,
        maxOutputBytes: Int = MAX_OUTPUT_BYTES,
        initialQuality: Int = DEFAULT_INITIAL_QUALITY,
        frameEncoder: (Bitmap, Int) -> ByteArray? = ::compressSingleFrameWebp,
    ): ByteArray? {
        val validFrames = frames.filter { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (validFrames.isEmpty()) return null

        val (targetW, targetH) = computeBoundedDimensions(validFrames.first().width, validFrames.first().height)
        val (selectedIndices, effectiveDurationMs) = selectBoundedFrameIndices(
            totalFrames = validFrames.size,
            sourceFrameDurationMs = sourceFrameDurationMs,
            maxDurationMs = maxDurationMs,
            maxFps = MAX_FPS,
        )
        if (selectedIndices.isEmpty()) return null

        // Scale selected frames once to targetW x targetH (tracking any allocated scaled bitmaps).
        val scaledFrames = ArrayList<Bitmap>(selectedIndices.size)
        val allocatedBitmaps = ArrayList<Bitmap>()
        try {
            for (idx in selectedIndices) {
                val src = validFrames[idx]
                if (src.width == targetW && src.height == targetH) {
                    val _ = scaledFrames.add(src)
                } else {
                    val scaled = src.scale(targetW, targetH)
                    val _ = scaledFrames.add(scaled)
                    val _ = allocatedBitmaps.add(scaled)
                }
            }

            val qualities = QUALITY_STEPS.filter { it <= initialQuality }.ifEmpty { listOf(initialQuality.coerceIn(10, 100)) }
            for (quality in qualities) {
                val encodedFrames = ArrayList<EncodedWebpFrame>(scaledFrames.size)
                var rawEstimate = 64
                for (bmp in scaledFrames) {
                    val frameBytes = frameEncoder(bmp, quality) ?: continue
                    rawEstimate += frameBytes.size + ANMF_HEADER_SIZE + 8
                    val _ = encodedFrames.add(EncodedWebpFrame(frameBytes, effectiveDurationMs))
                }
                if (encodedFrames.isEmpty()) continue
                // If the estimate already fits, mux directly; if it exceeds budget and we have lower
                // quality steps left, try lower quality before falling back to frame thinning.
                if (rawEstimate <= maxOutputBytes || quality == qualities.last()) {
                    val muxed = muxAnimatedWebp(
                        canvasWidth = targetW,
                        canvasHeight = targetH,
                        frames = encodedFrames,
                        loopCount = 0,
                        maxDurationMs = maxDurationMs,
                        maxOutputBytes = maxOutputBytes,
                    )
                    if (muxed != null && muxed.size <= maxOutputBytes) {
                        return muxed
                    }
                }
            }
            return null
        } finally {
            for (bmp in allocatedBitmaps) {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    /**
     * Decode frames from a trailing replay MP4 byte array at up to [targetFps] (`<= 15 fps`) and
     * [maxDurationMs] (`<= 3 s`) and encode them into a bounded Animated WebP loop (`<= 720p`,
     * `<= 5 MiB`). Always cleans up its temporary decode file and decoded frame bitmaps.
     */
    suspend fun exportFromReplayMp4(
        mp4Bytes: ByteArray,
        cacheDir: File,
        fallbackBitmap: Bitmap? = null,
        targetFps: Int = MAX_FPS,
        maxDurationMs: Long = MAX_DURATION_MS,
        maxOutputBytes: Int = MAX_OUTPUT_BYTES,
    ): ByteArray? = withContext(Dispatchers.Default) {
        if (mp4Bytes.isEmpty()) return@withContext null
        val (_, frameDurationMs, clampedMaxDurationMs) = clampTiming(targetFps, maxDurationMs)
        var tempFile: File? = null
        val decodedFrames = ArrayList<Bitmap>()
        val retriever = MediaMetadataRetriever()
        try {
            tempFile = File.createTempFile(TEMP_DECODE_PREFIX, TEMP_DECODE_SUFFIX, cacheDir)
            tempFile.writeBytes(mp4Bytes)
            retriever.setDataSource(tempFile.absolutePath)

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceIn(frameDurationMs.toLong(), clampedMaxDurationMs)
                ?: clampedMaxDurationMs
            val srcW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?: fallbackBitmap?.takeUnless { it.isRecycled }?.width
                ?: MAX_WIDTH
            val srcH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?: fallbackBitmap?.takeUnless { it.isRecycled }?.height
                ?: MAX_HEIGHT
            val (targetW, targetH) = computeBoundedDimensions(srcW, srcH)

            var tMs = 0L
            while (tMs <= durationMs && decodedFrames.size < MAX_FRAME_COUNT) {
                val frame = runCatching {
                    retriever.getScaledFrameAtTime(
                        tMs * 1_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST,
                        targetW,
                        targetH,
                    )
                }.getOrNull()
                if (frame != null && !frame.isRecycled) {
                    val _ = decodedFrames.add(frame)
                }
                tMs += frameDurationMs.toLong()
            }

            if (decodedFrames.isNotEmpty()) {
                encodeBitmapsToAnimatedWebp(
                    frames = decodedFrames,
                    sourceFrameDurationMs = frameDurationMs,
                    maxDurationMs = clampedMaxDurationMs,
                    maxOutputBytes = maxOutputBytes,
                )
            } else if (fallbackBitmap != null && !fallbackBitmap.isRecycled) {
                encodeBitmapsToAnimatedWebp(
                    frames = listOf(fallbackBitmap),
                    sourceFrameDurationMs = frameDurationMs,
                    maxDurationMs = clampedMaxDurationMs,
                    maxOutputBytes = maxOutputBytes,
                )
            } else {
                null
            }
        } catch (_: Exception) {
            if (fallbackBitmap != null && !fallbackBitmap.isRecycled) {
                encodeBitmapsToAnimatedWebp(
                    frames = listOf(fallbackBitmap),
                    sourceFrameDurationMs = frameDurationMs,
                    maxDurationMs = clampedMaxDurationMs,
                    maxOutputBytes = maxOutputBytes,
                )
            } else {
                null
            }
        } finally {
            val _ = runCatching { retriever.release() }
            for (bmp in decodedFrames) {
                if (!bmp.isRecycled) bmp.recycle()
            }
            tempFile?.let { file -> val _ = runCatching { file.delete() } }
        }
    }

    /**
     * Capture a short snapshot burst via [captureFrame] and encode into a bounded Animated WebP
     * loop (`<= 720p`, `<= 15 fps`, `<= 3 s`, `<= 5 MiB`). Recycles every burst frame it captures.
     */
    suspend fun encodeSnapshotBurst(
        frameCount: Int,
        targetFps: Int = MAX_FPS,
        maxDurationMs: Long = MAX_DURATION_MS,
        maxOutputBytes: Int = MAX_OUTPUT_BYTES,
        captureFrame: suspend (index: Int) -> Bitmap?,
    ): ByteArray? {
        val (_, frameDurationMs, clampedMaxDurationMs) = clampTiming(targetFps, maxDurationMs)
        val boundedCount = frameCount.coerceIn(1, (clampedMaxDurationMs / frameDurationMs.toLong()).toInt().coerceIn(1, MAX_FRAME_COUNT))
        val captured = ArrayList<Bitmap>(boundedCount)
        try {
            for (i in 0 until boundedCount) {
                val bmp = captureFrame(i) ?: break
                if (!bmp.isRecycled) {
                    val _ = captured.add(bmp)
                }
            }
            if (captured.isEmpty()) return null
            return withContext(Dispatchers.Default) {
                encodeBitmapsToAnimatedWebp(
                    frames = captured,
                    sourceFrameDurationMs = frameDurationMs,
                    maxDurationMs = clampedMaxDurationMs,
                    maxOutputBytes = maxOutputBytes,
                )
            }
        } finally {
            for (bmp in captured) {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun compressSingleFrameWebp(bitmap: Bitmap, quality: Int): ByteArray? {
        if (bitmap.isRecycled) return null
        val out = ByteArrayOutputStream()
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality.coerceIn(1, 100), out)
        } else {
            compressLegacyWebp(bitmap, quality.coerceIn(1, 100), out)
        }
        return if (ok) out.toByteArray().takeIf { it.isNotEmpty() } else null
    }

    @Suppress("DEPRECATION")
    private fun compressLegacyWebp(bitmap: Bitmap, quality: Int, out: ByteArrayOutputStream): Boolean = bitmap.compress(Bitmap.CompressFormat.WEBP, quality, out)

    internal data class ExtractedFrameChunks(
        val chunkBytes: ByteArray,
        val hasAlpha: Boolean,
    )

    /**
     * Extract `ALPH`, `VP8 `, and `VP8L` sub-chunks from a single-frame `RIFF....WEBP` byte array
     * (or pass through already-extracted `VP8 `/`VP8L` chunk bytes).
     */
    internal fun extractFrameChunks(webpBytes: ByteArray): ExtractedFrameChunks? {
        if (webpBytes.size < 12) return null
        val isRiffWebp = webpBytes[0] == 'R'.code.toByte() &&
            webpBytes[1] == 'I'.code.toByte() &&
            webpBytes[2] == 'F'.code.toByte() &&
            webpBytes[3] == 'F'.code.toByte() &&
            webpBytes[8] == 'W'.code.toByte() &&
            webpBytes[9] == 'E'.code.toByte() &&
            webpBytes[10] == 'B'.code.toByte() &&
            webpBytes[11] == 'P'.code.toByte()

        val startOffset = if (isRiffWebp) 12 else 0
        val out = ByteArrayOutputStream(webpBytes.size)
        var hasAlpha = false
        var hasImageChunk = false
        var cursor = startOffset
        while (cursor + 8 <= webpBytes.size) {
            val fourCc = String(webpBytes, cursor, 4, Charsets.US_ASCII)
            val chunkSize = readU32Le(webpBytes, cursor + 4)
            val paddedSize = chunkSize + (chunkSize and 1)
            val nextCursor = cursor + 8 + paddedSize
            if (chunkSize < 0 || nextCursor > webpBytes.size) break
            when (fourCc) {
                "ALPH" -> {
                    hasAlpha = true
                    out.write(webpBytes, cursor, 8 + paddedSize)
                }

                "VP8 ", "VP8L" -> {
                    hasImageChunk = true
                    out.write(webpBytes, cursor, 8 + paddedSize)
                }
            }
            cursor = nextCursor
        }
        return if (hasImageChunk) {
            ExtractedFrameChunks(chunkBytes = out.toByteArray(), hasAlpha = hasAlpha)
        } else {
            null
        }
    }

    private fun writeAnimatedWebpContainer(
        canvasWidth: Int,
        canvasHeight: Int,
        frames: List<Pair<ByteArray, Int>>,
        hasAlpha: Boolean,
        loopCount: Int,
    ): ByteArray {
        val body = ByteArrayOutputStream()
        body.writeFourCc("WEBP")

        // VP8X chunk (10 bytes payload)
        body.writeFourCc("VP8X")
        body.writeU32Le(10)
        val flags = VP8X_ANIMATION_FLAG or (if (hasAlpha) VP8X_ALPHA_FLAG else 0)
        body.writeU32Le(flags)
        body.writeU24Le(canvasWidth - 1)
        body.writeU24Le(canvasHeight - 1)

        // ANIM chunk (6 bytes payload)
        body.writeFourCc("ANIM")
        body.writeU32Le(6)
        // Background color BGRA = opaque black
        body.write(0x00)
        body.write(0x00)
        body.write(0x00)
        body.write(0xFF)
        body.writeU16Le(loopCount)

        // ANMF chunks
        for ((frameChunks, durationMs) in frames) {
            val anmfPayloadSize = ANMF_HEADER_SIZE + frameChunks.size
            body.writeFourCc("ANMF")
            body.writeU32Le(anmfPayloadSize)
            body.writeU24Le(0) // Frame X / 2
            body.writeU24Le(0) // Frame Y / 2
            body.writeU24Le(canvasWidth - 1)
            body.writeU24Le(canvasHeight - 1)
            body.writeU24Le(durationMs.coerceIn(1, 0xFFFFFF))
            body.write(ANMF_NO_BLEND_FLAG)
            body.write(frameChunks)
            if ((anmfPayloadSize and 1) != 0) {
                body.write(0)
            }
        }

        val bodyBytes = body.toByteArray()
        val riff = ByteArrayOutputStream(8 + bodyBytes.size)
        riff.writeFourCc("RIFF")
        riff.writeU32Le(bodyBytes.size)
        riff.write(bodyBytes)
        return riff.toByteArray()
    }

    private fun ByteArrayOutputStream.writeFourCc(tag: String) {
        for (i in 0 until 4) {
            write(tag[i].code and 0xFF)
        }
    }

    private fun ByteArrayOutputStream.writeU16Le(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeU24Le(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeU32Le(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 24) and 0xFF)
    }

    private fun readU32Le(bytes: ByteArray, offset: Int): Int = (bytes[offset].toInt() and 0xFF) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
