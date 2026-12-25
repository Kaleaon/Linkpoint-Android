package app.linkpoint.viewer.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(UnstableApi::class)
class BeatClockAndHubTest {

    private fun synthesizeKickTrackPcm16(
        sampleRateHz: Int = 44_100,
        channels: Int = 2,
        durationSeconds: Float = 3.0f,
        bpm: Float = 128f,
        kickFreqHz: Float = 75f,
    ): ByteBuffer {
        val totalFrames = (sampleRateHz * durationSeconds).roundToInt()
        val samples = ShortArray(totalFrames * channels)
        val beatIntervalSamples = (sampleRateHz * 60f / bpm).roundToInt()
        val kickLengthSamples = (sampleRateHz * 0.08f).roundToInt()

        for (frame in 0 until totalFrames) {
            val sampleVal = if (frame >= sampleRateHz / 10) {
                val posInBeat = (frame - sampleRateHz / 10) % beatIntervalSamples
                if (posInBeat < kickLengthSamples) {
                    val t = posInBeat.toDouble() / sampleRateHz.toDouble()
                    val envelope = exp(-t * 32.0)
                    val tone = sin(2.0 * PI * kickFreqHz * t)
                    (tone * envelope * 0.85 * Short.MAX_VALUE).roundToInt().coerceIn(
                        Short.MIN_VALUE.toInt(),
                        Short.MAX_VALUE.toInt(),
                    ).toShort()
                } else {
                    0
                }
            } else {
                0
            }
            for (ch in 0 until channels) {
                samples[frame * channels + ch] = sampleVal
            }
        }
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val _ = buf.putShort(s)
        }
        val _ = buf.flip()
        return buf
    }

    @Test
    fun beatClockTrackerEstimates128BpmAndAdvancesBarPhase() {
        var nowMs = 1_000L
        val tracker = BeatClockTracker(clockMs = { nowMs })
        val intervalMs = 469L // ~127.93 BPM

        for (beat in 0 until 8) {
            assertTrue(tracker.onOnset(strength = 0.8f, timestampMs = nowMs))
            assertEquals(beat % 4, tracker.beatInBar)
            nowMs += intervalMs
        }

        val snap = tracker.snapshot()
        assertEquals(BeatClockSource.PARCEL_STREAM, snap.source)
        assertEquals(BeatClockConfidence.LOCKED, snap.confidence)
        assertTrue(
            "Expected BPM close to 128, got ${snap.bpm}",
            abs(snap.bpm - 128f) <= 2.5f,
        )
        assertEquals(8L, snap.beatCount)
    }

    @Test
    fun tapTempoOverridesParcelStreamAndClearsBackToAuto() {
        var nowMs = 5_000L
        val tracker = BeatClockTracker(clockMs = { nowMs })

        // Tap 4 times at 120 BPM (500ms apart).
        for (i in 0 until 4) {
            val _ = tracker.recordTap(nowMs)
            nowMs += 500L
        }

        val manualSnap = tracker.snapshot()
        assertEquals(BeatClockSource.MANUAL_TAP, manualSnap.source)
        assertEquals(BeatClockConfidence.LOCKED, manualSnap.confidence)
        assertTrue(abs(manualSnap.bpm - 120f) <= 1.0f)

        // Parcel audio onsets should not overwrite manual tap mode.
        assertFalse(tracker.onOnset(strength = 0.9f, timestampMs = nowMs))
        assertEquals(BeatClockSource.MANUAL_TAP, tracker.source)

        // Clearing manual tempo restores PARCEL_STREAM mode.
        val cleared = tracker.clearManualTempo()
        assertEquals(BeatClockSource.PARCEL_STREAM, cleared.source)
    }

    @Test
    fun parcelBeatHubActivatesWhenDanceDeckEnabledEvenWithHapticsOffAndBypassesWhenBothOff() {
        var hapticsEnabled = false
        var danceDeckEnabled = false
        var hapticsBeats = 0
        var danceBeats = 0
        var syntheticNowMs = 10_000L

        val hub = ParcelBeatHub(
            isHapticsDemandActive = { hapticsEnabled },
            isDanceDeckDemandActive = { danceDeckEnabled },
            onHapticsBeat = { hapticsBeats++ },
            onDanceBeatTick = { _, _, _, _, _ -> danceBeats++ },
            clockMs = {
                syntheticNowMs += 469L
                syntheticNowMs
            },
        )

        val processor = hub.parcelAudioBeatProcessor
        val format = AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)
        assertEquals(format, processor.configure(format))
        processor.flush()

        // 1. Both off -> zero beats dispatched (PCM analysis bypassed).
        processor.queueInput(synthesizeKickTrackPcm16(durationSeconds = 2.0f, bpm = 128f))
        assertEquals(0, hapticsBeats)
        assertEquals(0, danceBeats)

        // 2. Dance deck enabled, haptics off -> dance beats fire, haptics stay at 0.
        danceDeckEnabled = true
        processor.queueInput(synthesizeKickTrackPcm16(durationSeconds = 2.0f, bpm = 128f))
        assertEquals(0, hapticsBeats)
        assertTrue("Expected dance beats when dance deck is active, got $danceBeats", danceBeats >= 2)
        assertTrue("Expected beat clock to track tempo", hub.clockState.value.beatCount >= 2L)

        // 3. Disabling dance deck again returns analysis to bypassed state.
        val danceCountBeforeDisable = danceBeats
        danceDeckEnabled = false
        processor.queueInput(synthesizeKickTrackPcm16(durationSeconds = 2.0f, bpm = 128f))
        assertEquals(danceCountBeforeDisable, danceBeats)
        assertEquals(0, hapticsBeats)
    }
}
