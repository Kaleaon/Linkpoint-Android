package app.linkpoint.core.audio

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SoundChunkSplicerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun sinePcm(durationSec: Float, sampleRateHz: Int = WavPcmParser.SL_SAMPLE_RATE_HZ): ShortArray {
        val count = (durationSec * sampleRateHz).toInt()
        return ShortArray(count) { i ->
            val t = i.toDouble() / sampleRateHz.toDouble()
            (sin(2.0 * PI * 440.0 * t) * 16_000.0).toInt().toShort()
        }
    }

    @Test
    fun `planChunks keeps clips at or under 30s as a single chunk`() {
        val plans = SoundChunkSplicer.planChunks(
            totalSamples = 44_100 * 30,
            baseName = "voice_greeting.wav",
        )
        assertEquals(1, plans.size)
        assertEquals(0, plans[0].startSample)
        assertEquals(44_100 * 30, plans[0].endSample)
        assertEquals(30.0f, plans[0].durationSec, 0.001f)
        assertEquals("voice_greeting.wav", plans[0].suggestedName)
    }

    @Test
    fun `splitAndGenerateLsl splits 75s clip into three 25s chunks passing Second Life WAV validation`() {
        val pcm75s = sinePcm(75.0f)
        val result = SoundChunkSplicer.splitAndGenerateLsl(
            pcm16Mono = pcm75s,
            baseName = "rain_soundscape",
            loopPlayback = true,
        )

        assertEquals(3, result.chunks.size)
        assertEquals(30, result.estimatedTotalFeeLinden)
        assertEquals("rain_soundscape_player.lsl", result.lslScriptName)

        // Every chunk must be balanced (~25.0s), <= 29.9s, and pass WavPcmParser.parseAndNormalizeForSecondLife
        val maxAllowedSamples = 44_100 * 30 + 2_205 // kMaxSecondLifeSamples in linkpoint_vorbis.h
        result.chunks.forEachIndexed { idx, chunk ->
            assertEquals(idx, chunk.plan.index)
            assertEquals(3, chunk.plan.totalChunks)
            assertEquals(25.0f, chunk.plan.durationSec, 0.05f)
            assertTrue("Chunk $idx exceeded 29.9s", chunk.plan.durationSec <= SoundChunkSplicer.MAX_CHUNK_DURATION_SEC)
            assertTrue("Chunk $idx exceeded kMaxSecondLifeSamples", chunk.pcm16Mono.size <= maxAllowedSamples)

            val parsed = WavPcmParser.parseAndNormalizeForSecondLife(chunk.wavBytes)
            assertEquals(44_100, parsed.sourceSampleRateHz)
            assertEquals(1, parsed.sourceChannels)
            assertEquals(25.0f, parsed.durationSec, 0.05f)
        }

        // Internal seam boundaries have cross-fade ramps to 0
        assertEquals(0.toShort(), result.chunks[0].pcm16Mono.last())
        assertEquals(0.toShort(), result.chunks[1].pcm16Mono.first())
        assertEquals(0.toShort(), result.chunks[1].pcm16Mono.last())
        assertEquals(0.toShort(), result.chunks[2].pcm16Mono.first())

        // LSL script contains required sequential playback primitives and all 3 ordered chunk names
        assertTrue(result.lslScriptSource.contains("llSetSoundQueueing(TRUE);"))
        assertTrue(result.lslScriptSource.contains("llPreloadSound("))
        assertTrue(result.lslScriptSource.contains("llPlaySound("))
        assertTrue(result.lslScriptSource.contains("llSetTimerEvent("))
        assertTrue(result.lslScriptSource.contains("\"rain_soundscape_part_01\""))
        assertTrue(result.lslScriptSource.contains("\"rain_soundscape_part_02\""))
        assertTrue(result.lslScriptSource.contains("\"rain_soundscape_part_03\""))
        assertTrue(result.lslScriptSource.contains("integer gLoop = TRUE;"))
    }

    @Test
    fun `planChunks enforces 29_9s maximum per chunk for awkward durations like 90s and 300s`() {
        val plans90s = SoundChunkSplicer.planChunks(totalSamples = 44_100 * 90, baseName = "ambient")
        assertEquals(4, plans90s.size) // ceil(90 / 29.9) = 4 -> 22.5s each
        assertTrue(plans90s.all { it.durationSec <= SoundChunkSplicer.MAX_CHUNK_DURATION_SEC })
        assertEquals(0, plans90s.first().startSample)
        assertEquals(44_100 * 90, plans90s.last().endSample)

        val plans300s = SoundChunkSplicer.planChunks(totalSamples = 44_100 * 300, baseName = "symphony")
        assertEquals(11, plans300s.size) // ceil(300 / 29.9) = 11 -> ~27.27s each
        assertTrue(plans300s.all { it.durationSec <= SoundChunkSplicer.MAX_CHUNK_DURATION_SEC })
        assertEquals(44_100 * 300, plans300s.last().endSample)
    }

    @Test
    fun `generateLslSequentialPlayerScript supports non-looping mode and UUID substitution`() {
        val uuids = listOf(
            "11111111-1111-1111-1111-111111111111",
            "22222222-2222-2222-2222-222222222222",
        )
        val script = SoundChunkSplicer.generateLslSequentialPlayerScript(
            soundReferences = uuids,
            chunkDurationsSec = listOf(24.5f, 24.5f),
            baseName = "narration",
            loop = false,
        )
        assertTrue(script.contains("integer gLoop = FALSE;"))
        assertTrue(script.contains("\"11111111-1111-1111-1111-111111111111\""))
        assertTrue(script.contains("\"22222222-2222-2222-2222-222222222222\""))
        assertTrue(script.contains("24.50, 24.50"))
        assertTrue(abs(script.indexOf(uuids[0])) < script.indexOf(uuids[1]))
    }

    @Test
    fun `splitToWavFilesAndGenerateLsl streams byte-for-byte identical WAV files and cleans up on mid-export failure`() {
        val pcm75s = sinePcm(75.0f)
        val inMemory = SoundChunkSplicer.splitAndGenerateLsl(
            pcm16Mono = pcm75s,
            baseName = "rain_soundscape",
            loopPlayback = true,
        )
        val tempDir = Files.createTempDirectory("sound_studio_chunks_test").toFile()
        try {
            val streamed = SoundChunkSplicer.splitToWavFilesAndGenerateLsl(
                pcm16Mono = pcm75s,
                baseName = "rain_soundscape",
                outputDir = tempDir,
                loopPlayback = true,
                fileNamePrefix = "test_prefix",
            )
            assertEquals(inMemory.chunks.size, streamed.chunks.size)
            assertEquals(inMemory.lslScriptName, streamed.lslScriptName)
            assertEquals(inMemory.lslScriptSource, streamed.lslScriptSource)
            assertEquals(inMemory.estimatedTotalFeeLinden, streamed.estimatedTotalFeeLinden)

            streamed.chunks.forEachIndexed { idx, staged ->
                val expectedChunk = inMemory.chunks[idx]
                assertEquals(expectedChunk.plan, staged.plan)
                val file = File(staged.filePath)
                assertTrue("Expected staged WAV file to exist: ${staged.filePath}", file.exists())
                val bytes = file.readBytes()
                assertEquals(bytes.size.toLong(), staged.fileSizeBytes)
                assertArrayEquals("Streamed WAV bytes differed for chunk $idx", expectedChunk.wavBytes, bytes)
                val parsed = WavPcmParser.parseAndNormalizeForSecondLife(bytes)
                assertEquals(expectedChunk.pcm16Mono.size, parsed.pcm16Mono44100.size)
                val _ = file.delete()
            }

            // Simulate mid-export failure on chunk index 2; previously written chunks 0 and 1 must be deleted.
            var failed = false
            try {
                val _ = SoundChunkSplicer.splitToWavFilesAndGenerateLsl(
                    pcm16Mono = pcm75s,
                    baseName = "rain_soundscape",
                    outputDir = tempDir,
                    loopPlayback = true,
                    fileNamePrefix = "abort_prefix",
                    onBeforeWriteChunk = { plan ->
                        if (plan.index == 2) {
                            throw IllegalStateException("Simulated mid-export cancel")
                        }
                    },
                )
            } catch (_: IllegalStateException) {
                failed = true
            }
            assertTrue("Expected mid-export failure to propagate", failed)
            val remaining = tempDir.listFiles().orEmpty()
            assertEquals("Expected all partial WAV files to be deleted on failure", 0, remaining.size)
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
