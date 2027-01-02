package app.linkpoint.core.audio

import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

/** Planned slice boundaries and metadata for one Second Life sound upload chunk. */
data class SoundChunkPlan(
    val index: Int,
    val totalChunks: Int,
    val startSample: Int,
    val endSample: Int,
    val durationSec: Float,
    val suggestedName: String,
) {
    val sampleCount: Int
        get() = (endSample - startSample).coerceAtLeast(0)
}

/** Encoded mono 44.1 kHz WAV chunk ready for Vorbis transcoding and upload. */
data class SplitSoundChunk(
    val plan: SoundChunkPlan,
    val pcm16Mono: ShortArray,
    val wavBytes: ByteArray,
)

/** Result of splitting a long trimmed audio clip into Second Life chunks and a companion LSL player. */
data class SoundChunkSplitResult(
    val chunks: List<SplitSoundChunk>,
    val lslScriptSource: String,
    val lslScriptName: String,
    val estimatedTotalFeeLinden: Int,
)

/** Descriptor for a mono 44.1 kHz WAV chunk already streamed to disk. */
data class StagedWavSoundChunk(
    val plan: SoundChunkPlan,
    val filePath: String,
    val fileSizeBytes: Long,
)

/** Result of streaming a long trimmed audio clip into staged WAV files and a companion LSL player. */
data class SoundChunkFileSplitResult(
    val chunks: List<StagedWavSoundChunk>,
    val lslScriptSource: String,
    val lslScriptName: String,
    val estimatedTotalFeeLinden: Int,
)

/**
 * Pure-Kotlin multi-chunk audio splitter and companion LSL sequential player script generator.
 *
 * Clips longer than [SINGLE_UPLOAD_LIMIT_SEC] (30.0s) are balanced evenly into ordered chunks
 * of at most [MAX_CHUNK_DURATION_SEC] (29.9s) each — staying safely under Second Life's 30.05s
 * Vorbis encoder ceiling (`kMaxSecondLifeSamples`) — with short boundary cross-fades to avoid
 * audible clicks at chunk seams.
 */
object SoundChunkSplicer {

    const val SINGLE_UPLOAD_LIMIT_SEC: Float = WavPcmParser.SL_MAX_SOUND_DURATION_SEC
    const val MAX_CHUNK_DURATION_SEC: Float = 29.9f
    const val DEFAULT_CROSSFADE_MS: Int = 15
    const val DEFAULT_UPLOAD_FEE_LINDEN_PER_CHUNK: Int = 10

    /**
     * Plan ordered chunk boundaries for [totalSamples] at [sampleRateHz].
     *
     * When the clip fits within [SINGLE_UPLOAD_LIMIT_SEC], returns a single chunk.
     * When it exceeds [SINGLE_UPLOAD_LIMIT_SEC], splits evenly into `ceil(duration / maxChunkDurationSec)`
     * chunks so every chunk is at most [maxChunkDurationSec] seconds long.
     */
    fun planChunks(
        totalSamples: Int,
        baseName: String,
        sampleRateHz: Int = WavPcmParser.SL_SAMPLE_RATE_HZ,
        maxChunkDurationSec: Float = MAX_CHUNK_DURATION_SEC,
    ): List<SoundChunkPlan> {
        require(sampleRateHz > 0) { "sampleRateHz must be positive ($sampleRateHz)" }
        require(maxChunkDurationSec > 0f && maxChunkDurationSec <= SINGLE_UPLOAD_LIMIT_SEC) {
            "maxChunkDurationSec ($maxChunkDurationSec) must be in (0, $SINGLE_UPLOAD_LIMIT_SEC]"
        }
        if (totalSamples <= 0) return emptyList()

        val cleanBase = sanitizeBaseName(baseName)
        val durationSec = totalSamples.toDouble() / sampleRateHz.toDouble()
        val maxSingleSamples = (sampleRateHz.toDouble() * SINGLE_UPLOAD_LIMIT_SEC.toDouble()).toInt()
        if (totalSamples <= maxSingleSamples) {
            return listOf(
                SoundChunkPlan(
                    index = 0,
                    totalChunks = 1,
                    startSample = 0,
                    endSample = totalSamples,
                    durationSec = durationSec.toFloat(),
                    suggestedName = "$cleanBase.wav",
                ),
            )
        }

        val maxChunkSamples = (sampleRateHz.toDouble() * maxChunkDurationSec.toDouble()).toInt().coerceAtLeast(1)
        val chunkCount = ceil(totalSamples.toDouble() / maxChunkSamples.toDouble()).toInt().coerceAtLeast(2)
        val plans = ArrayList<SoundChunkPlan>(chunkCount)
        for (idx in 0 until chunkCount) {
            val start = ((idx.toLong() * totalSamples) / chunkCount).toInt()
            val end = (((idx + 1).toLong() * totalSamples) / chunkCount).toInt().coerceAtMost(totalSamples)
            val chunkSamples = (end - start).coerceAtLeast(1)
            val chunkDur = chunkSamples.toFloat() / sampleRateHz.toFloat()
            val suffix = String.format(Locale.US, "_part_%02d", idx + 1)
            val maxBaseLen = (59 - suffix.length).coerceAtLeast(1)
            val chunkFileName = "${cleanBase.take(maxBaseLen)}$suffix.wav"
            val _ = plans.add(
                SoundChunkPlan(
                    index = idx,
                    totalChunks = chunkCount,
                    startSample = start,
                    endSample = end,
                    durationSec = chunkDur,
                    suggestedName = chunkFileName,
                ),
            )
        }
        return plans
    }

    /**
     * Slice [pcm16Mono] according to [planChunks], apply short boundary cross-fades at internal
     * split seams, encode each chunk to a valid 44.1 kHz mono WAV container, and emit a companion
     * LSL sequential player script using `llSetSoundQueueing`, `llPreloadSound`, `llPlaySound`,
     * and `llSetTimerEvent`.
     */
    fun splitAndGenerateLsl(
        pcm16Mono: ShortArray,
        baseName: String,
        sampleRateHz: Int = WavPcmParser.SL_SAMPLE_RATE_HZ,
        crossfadeMs: Int = DEFAULT_CROSSFADE_MS,
        loopPlayback: Boolean = true,
        feePerChunkLinden: Int = DEFAULT_UPLOAD_FEE_LINDEN_PER_CHUNK,
    ): SoundChunkSplitResult {
        val cleanBase = sanitizeBaseName(baseName)
        val plans = planChunks(
            totalSamples = pcm16Mono.size,
            baseName = cleanBase,
            sampleRateHz = sampleRateHz,
        )
        val crossfadeSamples = computeCrossfadeSamples(
            sampleRateHz = sampleRateHz,
            crossfadeMs = crossfadeMs,
            chunkCount = plans.size,
        )

        val chunks = plans.map { plan ->
            val slice = pcm16Mono.copyOfRange(plan.startSample, plan.endSample)
            applySeamCrossfadesInPlace(
                slice = slice,
                plan = plan,
                crossfadeSamples = crossfadeSamples,
            )
            SplitSoundChunk(
                plan = plan,
                pcm16Mono = slice,
                wavBytes = MicPcmCaptureBuffer.encodePcm16MonoToWav(slice, sampleRateHz),
            )
        }

        val soundRefs = chunks.map { it.plan.suggestedName.substringBeforeLast('.') }
        val durations = chunks.map { it.plan.durationSec }
        val lslSource = generateLslSequentialPlayerScript(
            soundReferences = soundRefs,
            chunkDurationsSec = durations,
            baseName = cleanBase,
            loop = loopPlayback,
        )
        val lslName = "${cleanBase.take(48)}_player.lsl"
        val totalFee = chunks.size * feePerChunkLinden.coerceAtLeast(0)
        return SoundChunkSplitResult(
            chunks = chunks,
            lslScriptSource = lslSource,
            lslScriptName = lslName,
            estimatedTotalFeeLinden = totalFee,
        )
    }

    /**
     * Slice [pcm16Mono] one chunk at a time according to [planChunks], apply short boundary
     * cross-fades in place, stream each chunk directly to a WAV file inside [outputDir], and
     * discard the slice before starting the next chunk.
     *
     * If an exception or cancellation occurs mid-export, any partially written WAV files created
     * by this call are deleted before rethrowing.
     */
    fun splitToWavFilesAndGenerateLsl(
        pcm16Mono: ShortArray,
        baseName: String,
        outputDir: File,
        sampleRateHz: Int = WavPcmParser.SL_SAMPLE_RATE_HZ,
        crossfadeMs: Int = DEFAULT_CROSSFADE_MS,
        loopPlayback: Boolean = true,
        feePerChunkLinden: Int = DEFAULT_UPLOAD_FEE_LINDEN_PER_CHUNK,
        fileNamePrefix: String = UUID.randomUUID().toString(),
        onBeforeWriteChunk: ((SoundChunkPlan) -> Unit)? = null,
    ): SoundChunkFileSplitResult {
        val cleanBase = sanitizeBaseName(baseName)
        val plans = planChunks(
            totalSamples = pcm16Mono.size,
            baseName = cleanBase,
            sampleRateHz = sampleRateHz,
        )
        val crossfadeSamples = computeCrossfadeSamples(
            sampleRateHz = sampleRateHz,
            crossfadeMs = crossfadeMs,
            chunkCount = plans.size,
        )
        if (!outputDir.exists()) {
            val _ = outputDir.mkdirs()
        }

        val stagedChunks = ArrayList<StagedWavSoundChunk>(plans.size)
        val createdFiles = ArrayList<File>(plans.size)
        try {
            for (plan in plans) {
                onBeforeWriteChunk?.invoke(plan)
                val slice = pcm16Mono.copyOfRange(plan.startSample, plan.endSample)
                applySeamCrossfadesInPlace(
                    slice = slice,
                    plan = plan,
                    crossfadeSamples = crossfadeSamples,
                )
                val outFile = File(outputDir, "${fileNamePrefix}_${plan.suggestedName}")
                val _ = createdFiles.add(outFile)
                FileOutputStream(outFile).buffered().use { out ->
                    MicPcmCaptureBuffer.writePcm16MonoToWav(
                        pcm16Mono = slice,
                        output = out,
                        sampleRateHz = sampleRateHz,
                    )
                }
                val _ = stagedChunks.add(
                    StagedWavSoundChunk(
                        plan = plan,
                        filePath = outFile.absolutePath,
                        fileSizeBytes = outFile.length(),
                    ),
                )
            }
        } catch (t: Throwable) {
            for (file in createdFiles) {
                val _ = runCatching { file.delete() }
            }
            throw t
        }

        val soundRefs = stagedChunks.map { it.plan.suggestedName.substringBeforeLast('.') }
        val durations = stagedChunks.map { it.plan.durationSec }
        val lslSource = generateLslSequentialPlayerScript(
            soundReferences = soundRefs,
            chunkDurationsSec = durations,
            baseName = cleanBase,
            loop = loopPlayback,
        )
        val lslName = "${cleanBase.take(48)}_player.lsl"
        val totalFee = stagedChunks.size * feePerChunkLinden.coerceAtLeast(0)
        return SoundChunkFileSplitResult(
            chunks = stagedChunks,
            lslScriptSource = lslSource,
            lslScriptName = lslName,
            estimatedTotalFeeLinden = totalFee,
        )
    }

    private fun computeCrossfadeSamples(
        sampleRateHz: Int,
        crossfadeMs: Int,
        chunkCount: Int,
    ): Int = if (crossfadeMs > 0 && chunkCount > 1) {
        ((sampleRateHz.toDouble() * crossfadeMs.toDouble()) / 1000.0).roundToInt().coerceAtLeast(0)
    } else {
        0
    }

    private fun applySeamCrossfadesInPlace(
        slice: ShortArray,
        plan: SoundChunkPlan,
        crossfadeSamples: Int,
    ) {
        if (crossfadeSamples <= 0 || plan.totalChunks <= 1) return
        val maxSeamFade = slice.size / 4
        val fadeIn = if (plan.index > 0) min(crossfadeSamples, maxSeamFade) else 0
        val fadeOut = if (plan.index < plan.totalChunks - 1) min(crossfadeSamples, maxSeamFade) else 0
        if (fadeIn > 0 || fadeOut > 0) {
            SoundStudioDsp.applyFadesInPlace(
                pcm = slice,
                fadeInSamples = fadeIn,
                fadeOutSamples = fadeOut,
                curve = FadeCurve.EQUAL_POWER,
            )
        }
    }

    /**
     * Generate a Second Life / OpenSim LSL sequential sound player script.
     *
     * [soundReferences] can be inventory sound names (when staged) or uploaded sound asset UUIDs
     * (after bulk upload completes). Uses `llSetSoundQueueing(TRUE)`, `llPreloadSound`,
     * `llPlaySound`, and `llSetTimerEvent` for seamless multi-chunk playback.
     */
    fun generateLslSequentialPlayerScript(
        soundReferences: List<String>,
        chunkDurationsSec: List<Float>,
        baseName: String = "sound_clip",
        loop: Boolean = true,
    ): String {
        val cleanBase = sanitizeBaseName(baseName)
        val safeRefs = if (soundReferences.isEmpty()) listOf(cleanBase) else soundReferences
        val safeDurations = safeRefs.indices.map { idx ->
            (chunkDurationsSec.getOrNull(idx) ?: 10.0f).coerceIn(0.1f, SINGLE_UPLOAD_LIMIT_SEC)
        }
        val escapedRefs = safeRefs.joinToString(", ") { "\"${escapeLslString(it)}\"" }
        val formattedDurs = safeDurations.joinToString(", ") { String.format(Locale.US, "%.2f", it) }
        val loopConst = if (loop) "TRUE" else "FALSE"

        return buildString {
            appendLine("// Linkpoint Sound Studio — Sequential Multi-Chunk Player ($cleanBase)")
            appendLine("list gSounds = [$escapedRefs];")
            appendLine("list gDurations = [$formattedDurs];")
            appendLine("integer gLoop = $loopConst;")
            appendLine("float gVolume = 1.0;")
            appendLine("integer gIndex = 0;")
            appendLine("integer gPlaying = FALSE;")
            appendLine()
            appendLine("playCurrentChunk() {")
            appendLine("    integer count = llGetListLength(gSounds);")
            appendLine("    if (count == 0) return;")
            appendLine("    string currentSound = llList2String(gSounds, gIndex);")
            appendLine("    float currentDuration = llList2Float(gDurations, gIndex);")
            appendLine("    llPlaySound(currentSound, gVolume);")
            appendLine("    integer nextIndex = gIndex + 1;")
            appendLine("    if (nextIndex < count) {")
            appendLine("        llPreloadSound(llList2String(gSounds, nextIndex));")
            appendLine("    } else if (gLoop && count > 1) {")
            appendLine("        llPreloadSound(llList2String(gSounds, 0));")
            appendLine("    }")
            appendLine("    llSetTimerEvent(currentDuration);")
            appendLine("}")
            appendLine()
            appendLine("startPlayback() {")
            appendLine("    if (llGetListLength(gSounds) == 0) return;")
            appendLine("    gIndex = 0;")
            appendLine("    gPlaying = TRUE;")
            appendLine("    llSetSoundQueueing(TRUE);")
            appendLine("    llPreloadSound(llList2String(gSounds, 0));")
            appendLine("    playCurrentChunk();")
            appendLine("}")
            appendLine()
            appendLine("stopPlayback() {")
            appendLine("    gPlaying = FALSE;")
            appendLine("    llSetTimerEvent(0.0);")
            appendLine("    llStopSound();")
            appendLine("}")
            appendLine()
            appendLine("default {")
            appendLine("    state_entry() {")
            appendLine("        startPlayback();")
            appendLine("    }")
            appendLine()
            appendLine("    touch_start(integer total_number) {")
            appendLine("        if (gPlaying) {")
            appendLine("            stopPlayback();")
            appendLine("        } else {")
            appendLine("            startPlayback();")
            appendLine("        }")
            appendLine("    }")
            appendLine()
            appendLine("    timer() {")
            appendLine("        integer count = llGetListLength(gSounds);")
            appendLine("        gIndex += 1;")
            appendLine("        if (gIndex >= count) {")
            appendLine("            if (gLoop) {")
            appendLine("                gIndex = 0;")
            appendLine("            } else {")
            appendLine("                stopPlayback();")
            appendLine("                return;")
            appendLine("            }")
            appendLine("        }")
            appendLine("        playCurrentChunk();")
            appendLine("    }")
            appendLine("}")
        }
    }

    fun sanitizeBaseName(rawName: String): String {
        val stripped = rawName.trim().substringBeforeLast('.').trim()
        val sanitized = stripped.replace(Regex("[^A-Za-z0-9_\\- ]"), "_").trim()
        return sanitized.ifBlank { "sound_clip" }.take(50)
    }

    private fun escapeLslString(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
        .replace("\r", "")
}
