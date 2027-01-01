package app.linkpoint.core

import app.linkpoint.core.audio.BinauralHrtfMixer
import app.linkpoint.core.audio.Listener
import app.linkpoint.core.audio.SpatialAudio
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class BinauralHrtfMixerTest {

    private val eastListener = Listener(Vec3.ZERO, Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f))

    private fun sineWave(freqHz: Float, frames: Int, amplitude: Float = 0.8f): FloatArray = FloatArray(frames) { i ->
        (amplitude * sin(2.0 * PI * freqHz * i / BinauralHrtfMixer.SAMPLE_RATE_HZ)).toFloat()
    }

    private fun impulse(frames: Int, impulseIndex: Int = 8, amplitude: Float = 0.9f): FloatArray = FloatArray(frames) { i ->
        if (i == impulseIndex) amplitude else 0f
    }

    private fun renderBlocks(mixer: BinauralHrtfMixer, blocks: Int): Pair<FloatArray, FloatArray> {
        val total = blocks * BinauralHrtfMixer.BLOCK_FRAMES
        val left = FloatArray(total)
        val right = FloatArray(total)
        val buf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        for (b in 0 until blocks) {
            val _ = mixer.renderBlock(buf)
            val base = b * BinauralHrtfMixer.BLOCK_FRAMES
            for (i in 0 until BinauralHrtfMixer.BLOCK_FRAMES) {
                left[base + i] = buf[i * 2] / 32767f
                right[base + i] = buf[i * 2 + 1] / 32767f
            }
        }
        return left to right
    }

    private fun rms(samples: FloatArray, start: Int = 0, end: Int = samples.size): Float {
        var sum = 0.0
        for (i in start until end) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / (end - start).coerceAtLeast(1)).toFloat()
    }

    @Test
    fun sourceToRightHasHigherRightLevelAndDelayedLeftEarItd() {
        val mixer = BinauralHrtfMixer()
        mixer.setListenerPose(eastListener)

        // -Y is directly to the right of an east-facing (+X) listener.
        val rightSource = Vec3(0f, -3f, 0f)
        val pose = SpatialAudio.computeSourcePose(eastListener, rightSource, gain = 1f)!!

        // 1. Check broadband + high-frequency ILD / head shadow on a 3 kHz tone.
        val tone = sineWave(freqHz = 3_000f, frames = 2048)
        assertTrue(mixer.startSource(1, tone, loop = true, fallbackLeft = 0f, fallbackRight = 1f, pose = pose))
        val (lTone, rTone) = renderBlocks(mixer, blocks = 6)
        val rmsL = rms(lTone, start = 512)
        val rmsR = rms(rTone, start = 512)
        assertTrue("Expected right ear louder than left ear for right source (L=$rmsL, R=$rmsR)", rmsR > rmsL * 1.4f)

        // 2. Check ITD using an impulse: peak in right ear must arrive earlier than peak in left ear.
        mixer.stopAll()
        val imp = impulse(frames = 512, impulseIndex = 16)
        assertTrue(mixer.startSource(2, imp, loop = false, fallbackLeft = 0f, fallbackRight = 1f, pose = pose))
        // Prime one silent block? No, delay ramps over block, so let's render after priming delay via a 2nd impulse.
        val twoImpulses = FloatArray(1024).apply { this[300] = 0.9f }
        mixer.stopAll()
        assertTrue(mixer.startSource(3, twoImpulses, loop = false, fallbackLeft = 0f, fallbackRight = 1f, pose = pose))
        val (lImp, rImp) = renderBlocks(mixer, blocks = 3)
        var peakIdxL = 0
        var peakValL = 0f
        var peakIdxR = 0
        var peakValR = 0f
        for (i in 256 until lImp.size) {
            if (abs(lImp[i]) > peakValL) {
                peakValL = abs(lImp[i])
                peakIdxL = i
            }
            if (abs(rImp[i]) > peakValR) {
                peakValR = abs(rImp[i])
                peakIdxR = i
            }
        }
        val itdSamples = peakIdxL - peakIdxR
        assertTrue(
            "Expected left ear delayed by 15..35 samples relative to right ear at 90 deg right (got $itdSamples)",
            itdSamples in 15..35,
        )
    }

    @Test
    fun sourceBehindIsSoftenedComparedToFront() {
        val tone = sineWave(freqHz = 4_000f, frames = 2048)

        val frontMixer = BinauralHrtfMixer()
        frontMixer.setListenerPose(eastListener)
        val frontPose = SpatialAudio.computeSourcePose(eastListener, Vec3(3f, 0f, 0f), gain = 1f)!!
        val _ = frontMixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)
        val (frontL, frontR) = renderBlocks(frontMixer, blocks = 6)

        val backMixer = BinauralHrtfMixer()
        backMixer.setListenerPose(eastListener)
        val backPose = SpatialAudio.computeSourcePose(eastListener, Vec3(-3f, 0f, 0f), gain = 1f)!!
        val _ = backMixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = backPose)
        val (backL, backR) = renderBlocks(backMixer, blocks = 6)

        val frontRms = (rms(frontL, 512) + rms(frontR, 512)) * 0.5f
        val backRms = (rms(backL, 512) + rms(backR, 512)) * 0.5f
        assertTrue("Expected front source brighter/louder than rear source (front=$frontRms, back=$backRms)", frontRms > backRms * 1.1f)
        // Both front and back should remain centered (left ~= right).
        assertEquals(rms(frontL, 512), rms(frontR, 512), 0.01f)
        assertEquals(rms(backL, 512), rms(backR, 512), 0.01f)
    }

    @Test
    fun headTrackingYawDeltaRotatesSoundFieldBetweenEars() {
        val mixer = BinauralHrtfMixer()
        mixer.setListenerPose(eastListener)

        // Sound directly straight ahead (+X).
        val frontPose = SpatialAudio.computeSourcePose(eastListener, Vec3(2f, 0f, 0f), gain = 1f)!!
        val tone = sineWave(freqHz = 2_000f, frames = 2048)
        val _ = mixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)

        // Neutral head: centered.
        val (neutralL, neutralR) = renderBlocks(mixer, blocks = 4)
        assertEquals(rms(neutralL, 256), rms(neutralR, 256), 0.01f)

        // Turn head 90 degrees to the right (clockwise around +Z => -PI/2 about Z).
        // A world-fixed sound straight ahead is now to the listener's LEFT!
        val halfAngle = (-PI / 4.0).toFloat()
        mixer.setHeadTrackingRotation(0f, 0f, sin(halfAngle), cos(halfAngle))
        val (turnedL, turnedR) = renderBlocks(mixer, blocks = 6)
        val rmsTurnedL = rms(turnedL, 512)
        val rmsTurnedR = rms(turnedR, 512)
        assertTrue(
            "Turning head right should shift straight-ahead sound into left ear (L=$rmsTurnedL, R=$rmsTurnedR)",
            rmsTurnedL > rmsTurnedR * 1.3f,
        )

        // Resetting head tracking re-centers the sound.
        mixer.resetHeadTracking()
        val (resetL, resetR) = renderBlocks(mixer, blocks = 6)
        assertEquals(rms(resetL, 512), rms(resetR, 512), 0.01f)
    }

    @Test
    fun headTrackingPositiveYawInversePutsFrontSourceInRightEar() {
        // Mirror cycle 574 (Apple 1eaece17): head quaternion
        // q=(0,0,sqrt(1/2),sqrt(1/2)) is +90 deg about up (+Z) in
        // listener space (+X right, +Y forward, +Z up). Applying the
        // inverse/conjugate rotation to a world-front source (+Y in
        // listener space) yields +X — the listener's RIGHT, not left.
        val mixer = BinauralHrtfMixer()
        mixer.setListenerPose(eastListener)
        val frontPose = SpatialAudio.computeSourcePose(eastListener, Vec3(2f, 0f, 0f), gain = 1f)!!
        val tone = sineWave(freqHz = 2_000f, frames = 2048)
        val _ = mixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)
        val s = sqrt(0.5f)
        mixer.setHeadTrackingRotation(0f, 0f, s, s)
        val (turnedL, turnedR) = renderBlocks(mixer, blocks = 6)
        val rmsTurnedL = rms(turnedL, 512)
        val rmsTurnedR = rms(turnedR, 512)
        assertTrue(
            "Inverse of +90 deg head yaw should shift straight-ahead sound into right ear (L=$rmsTurnedL, R=$rmsTurnedR)",
            rmsTurnedR > rmsTurnedL * 1.3f,
        )
    }

    @Test
    fun oneShotCompletionNotifiesCallbackOutsideLockAndCanReenterMixer() {
        val finished = CopyOnWriteArrayList<Int>()
        lateinit var mixer: BinauralHrtfMixer
        mixer = BinauralHrtfMixer(
            onChannelFinished = { ch ->
                finished += ch
                // Re-entering mixer inside callback verifies callback runs outside internal lock (no deadlock).
                assertEquals(0, mixer.activeSourceCount)
            },
        )
        mixer.setListenerPose(eastListener)
        val shortClip = sineWave(freqHz = 440f, frames = 300) // ~1.2 blocks
        val pose = SpatialAudio.computeSourcePose(eastListener, Vec3(2f, 0f, 0f), gain = 0.8f)!!
        assertTrue(mixer.startSource(7, shortClip, loop = false, fallbackLeft = 0.8f, fallbackRight = 0.8f, pose = pose))

        val buf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        val _ = mixer.renderBlock(buf)
        assertTrue("Not finished after first 256 frames", finished.isEmpty())
        val _ = mixer.renderBlock(buf)
        assertEquals(listOf(7), finished.toList())
        assertEquals(0, mixer.activeSourceCount)
    }

    @Test
    fun nonSpatialSlotProducesIdenticalLeftAndRightSamplesRegardlessOfListenerOrHeadTracking() {
        val mixer = BinauralHrtfMixer()
        mixer.setListenerPose(Listener(Vec3(150f, -40f, 12f), Vec3(0f, -1f, 0f), Vec3(0f, 0f, 1f)))
        // Apply a large arbitrary head-tracking rotation (90 deg right yaw + tilt).
        val halfAngle = (-PI / 4.0).toFloat()
        mixer.setHeadTrackingRotation(0.2f, -0.1f, sin(halfAngle), cos(halfAngle))

        val tone = sineWave(freqHz = 3_500f, frames = 2048, amplitude = 0.6f)
        // Even if a side-panned pose is passed, nonSpatial=true must bypass 3D projection, HRTF, and head tracking.
        val sidePose = SpatialAudio.computeSourcePose(eastListener, Vec3(0f, -4f, 0f), gain = 0.8f)!!
        assertTrue(
            mixer.startSource(
                channel = 42,
                pcmMono44k = tone,
                loop = true,
                fallbackLeft = 0.7f,
                fallbackRight = 0.7f,
                pose = sidePose,
                nonSpatial = true,
            ),
        )

        val buf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        // Block 1 ramps gain smoothly from 0 -> 0.7; subsequent blocks are at steady-state 0.7.
        repeat(4) { blockIdx ->
            val mixed = mixer.renderBlock(buf)
            assertEquals(1, mixed)
            for (i in 0 until BinauralHrtfMixer.BLOCK_FRAMES) {
                val leftSample = buf[i * 2]
                val rightSample = buf[i * 2 + 1]
                assertEquals(
                    "Non-spatial slot must produce identical L/R samples at block $blockIdx frame $i",
                    leftSample,
                    rightSample,
                )
            }
            // Rotate listener and head tracker between blocks to confirm zero sensitivity.
            mixer.setListenerPose(Listener.atYaw(Vec3(10f * blockIdx, 0f, 0f), (blockIdx + 1) * 1.1f))
            mixer.setHeadTrackingRotation(0f, 0f, sin(0.3f * (blockIdx + 1)), cos(0.3f * (blockIdx + 1)))
        }

        // Steady-state output should match uncolored mono input scaled by 0.7 (no head-shadow or pinna attenuation).
        val (steadyL, steadyR) = renderBlocks(mixer, blocks = 2)
        val expectedRms = rms(tone, start = 0, end = steadyL.size) * 0.7f
        assertEquals(expectedRms, rms(steadyL), 0.01f)
        assertEquals(expectedRms, rms(steadyR), 0.01f)

        // Updating volume via updateStereoFallback smoothly changes gain while staying bit-identical L == R.
        mixer.updateStereoFallback(42, 0.35f, 0.35f)
        val _ = renderBlocks(mixer, blocks = 1)
        val (halfL, halfR) = renderBlocks(mixer, blocks = 2)
        assertEquals(expectedRms * 0.5f, rms(halfL), 0.01f)
        assertEquals(rms(halfL), rms(halfR), 1e-6f)
    }

    @Test
    fun setActiveSourceLimitRelocationPreservesRenderSlotPlaybackContinuity() {
        val mixer = BinauralHrtfMixer(maxSources = 4)
        mixer.setListenerPose(eastListener)

        val silence = FloatArray(1024)
        // Impulse at sample 300 lands at frame 44 of block 2 (frames 256..511).
        val markerPcm = FloatArray(1024).apply { this[300] = 0.8f }

        // Slot 0 = channel 1 (will be stopped), Slot 1 = channel 2 (will be relocated to slot 0).
        assertTrue(mixer.startSource(1, silence, loop = true, fallbackLeft = 0.5f, fallbackRight = 0.5f, nonSpatial = true))
        assertTrue(mixer.startSource(2, markerPcm, loop = false, fallbackLeft = 0.8f, fallbackRight = 0.8f, nonSpatial = true))

        val block1 = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        assertEquals(2, mixer.renderBlock(block1))

        // Free slot 0 and shrink activeSourceLimit to 1, relocating channel 2 from slot 1 -> slot 0.
        mixer.stopSource(1)
        mixer.setActiveSourceLimit(1)
        assertEquals(1, mixer.activeSourceCount)

        val block2 = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        assertEquals(1, mixer.renderBlock(block2))

        // If RenderSlot was swapped by generation, playPos continued from 256 and gain stayed ramped at 0.8.
        val expectedFrameInBlock2 = 300 - BinauralHrtfMixer.BLOCK_FRAMES
        val sampleL = block2[expectedFrameInBlock2 * 2] / 32767f
        val sampleR = block2[expectedFrameInBlock2 * 2 + 1] / 32767f
        assertTrue(
            "Expected relocated slot to preserve playPos and gain at frame $expectedFrameInBlock2 (L=$sampleL, R=$sampleR)",
            sampleL > 0.55f && sampleR > 0.55f,
        )
    }

    @Test
    fun loopingSourcesReportLoopWrapWhileOneShotsOnlyReportFinished() {
        val finished = CopyOnWriteArrayList<Int>()
        val wrapped = CopyOnWriteArrayList<Int>()
        val mixer = BinauralHrtfMixer(
            onChannelFinished = { ch -> finished += ch },
            onChannelLoopWrapped = { ch -> wrapped += ch },
        )
        mixer.setListenerPose(eastListener)

        val shortLoop = sineWave(freqHz = 440f, frames = 300, amplitude = 0.5f)
        val pose = SpatialAudio.computeSourcePose(eastListener, Vec3(2f, 0f, 0f), gain = 0.8f)!!
        assertTrue(mixer.startSource(1, shortLoop, loop = true, fallbackLeft = 0.8f, fallbackRight = 0.8f, pose = pose))
        assertTrue(mixer.startSource(2, shortLoop, loop = true, fallbackLeft = 0.8f, fallbackRight = 0.8f, nonSpatial = true))
        assertTrue(mixer.startSource(3, shortLoop, loop = false, fallbackLeft = 0.8f, fallbackRight = 0.8f, pose = pose))

        val out = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        // Block 1 renders 256 frames (< 300): neither wrap nor finish yet.
        assertEquals(3, mixer.renderBlock(out))
        assertTrue(wrapped.isEmpty())
        assertTrue(finished.isEmpty())

        // Block 2 reaches frame 300: channels 1 and 2 wrap, channel 3 finishes.
        assertEquals(3, mixer.renderBlock(out))
        assertEquals(setOf(1, 2), wrapped.toSet())
        assertEquals(listOf(3), finished)
    }

    @Test
    fun concurrentControlMutationsDuringRenderBlockRemainSafe() {
        val finished = CopyOnWriteArrayList<Int>()
        val mixer = BinauralHrtfMixer(
            maxSources = BinauralHrtfMixer.MAX_SOURCES,
            onChannelFinished = { ch -> finished += ch },
        )
        mixer.setListenerPose(eastListener)

        val longTone = sineWave(freqHz = 880f, frames = 4096, amplitude = 0.5f)
        val shortClip = sineWave(freqHz = 440f, frames = 180, amplitude = 0.5f)
        for (ch in 1..BinauralHrtfMixer.MAX_SOURCES) {
            val pose = SpatialAudio.computeSourcePose(eastListener, Vec3(2f + ch * 0.25f, (ch - 8).toFloat(), 0f), gain = 0.6f)!!
            val _ = mixer.startSource(ch, longTone, loop = true, fallbackLeft = 0.6f, fallbackRight = 0.6f, pose = pose)
        }

        val startLatch = CountDownLatch(1)
        val stopFlag = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)

        val renderThread = Thread {
            try {
                startLatch.await(5, TimeUnit.SECONDS)
                val out = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
                var blocks = 0
                while (blocks < 250) {
                    val mixed = mixer.renderBlock(out)
                    assertTrue("mixedSources out of bounds: $mixed", mixed in 0..BinauralHrtfMixer.MAX_SOURCES)
                    blocks++
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            } finally {
                stopFlag.set(true)
            }
        }

        val headAndPoseThread = Thread {
            try {
                startLatch.await(5, TimeUnit.SECONDS)
                var step = 0
                while (!stopFlag.get()) {
                    val angle = (step % 360) * (PI.toFloat() / 180f) * 0.5f
                    mixer.setHeadTrackingRotation(0f, 0f, sin(angle), cos(angle))
                    mixer.setListenerPose(Listener.atYaw(Vec3((step % 20).toFloat(), 0f, 0f), angle))
                    step++
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }

        val sourceLifecycleThread = Thread {
            try {
                startLatch.await(5, TimeUnit.SECONDS)
                var step = 0
                while (!stopFlag.get()) {
                    val ch = (step % BinauralHrtfMixer.MAX_SOURCES) + 1
                    val pose = SpatialAudio.computeSourcePose(eastListener, Vec3(3f, (ch - 8).toFloat(), (step % 3).toFloat()), gain = 0.5f)!!
                    when (step % 5) {
                        0 -> {
                            val _ = mixer.startSource(ch, shortClip, loop = false, fallbackLeft = 0.5f, fallbackRight = 0.5f, pose = pose)
                        }

                        1 -> {
                            val _ = mixer.startSource(ch, longTone, loop = true, fallbackLeft = 0.5f, fallbackRight = 0.5f, pose = pose)
                        }

                        2 -> mixer.updateSourcePose(ch, pose)

                        3 -> mixer.stopSource(ch)

                        else -> mixer.setActiveSourceLimit(if ((step / 5) % 2 == 0) 8 else BinauralHrtfMixer.MAX_SOURCES)
                    }
                    step++
                }
            } catch (t: Throwable) {
                failure.compareAndSet(null, t)
            }
        }

        renderThread.start()
        headAndPoseThread.start()
        sourceLifecycleThread.start()
        startLatch.countDown()

        renderThread.join(10_000L)
        headAndPoseThread.join(10_000L)
        sourceLifecycleThread.join(10_000L)

        failure.get()?.let { throw AssertionError("Concurrent mixer test failed", it) }
        assertTrue("Render thread did not complete in time", !renderThread.isAlive)
        assertTrue("Head/pose thread did not complete in time", !headAndPoseThread.isAlive)
        assertTrue("Source lifecycle thread did not complete in time", !sourceLifecycleThread.isAlive)

        // Restore full limit and verify restarted looping sources are not clobbered by any stale state.
        mixer.setActiveSourceLimit(BinauralHrtfMixer.MAX_SOURCES)
        mixer.stopAll()
        finished.clear()
        for (ch in 1..4) {
            val pose = SpatialAudio.computeSourcePose(eastListener, Vec3(2f, ch.toFloat(), 0f), gain = 0.7f)!!
            assertTrue(mixer.startSource(ch, longTone, loop = true, fallbackLeft = 0.7f, fallbackRight = 0.7f, pose = pose))
        }
        val verifyBuf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        assertEquals(4, mixer.renderBlock(verifyBuf))
        assertEquals(4, mixer.activeSourceCount)
        assertTrue("Looping channels must not receive stale completion callbacks", finished.isEmpty())
    }

    @Test
    fun pitchRatioResamplesSpatialSlotFrequencyAndDurationWithoutAffectingNonSpatialSlot() {
        fun zeroCrossings(samples: FloatArray, start: Int, end: Int): Int {
            var crossings = 0
            for (i in (start + 1) until end) {
                if ((samples[i - 1] <= 0f && samples[i] > 0f) || (samples[i - 1] >= 0f && samples[i] < 0f)) {
                    crossings++
                }
            }
            return crossings
        }

        val tone = sineWave(freqHz = 440f, frames = 4096)
        val basePose = SpatialAudio.computeSourcePose(eastListener, Vec3(2f, 0f, 0f), gain = 0.9f)!!

        // 1.0x reference spatial tone.
        val mixerNormal = BinauralHrtfMixer()
        mixerNormal.setListenerPose(eastListener)
        assertTrue(mixerNormal.startSource(1, tone, loop = true, fallbackLeft = 0.9f, fallbackRight = 0.9f, pose = basePose.copy(pitchRatio = 1.0f)))
        val (lNormal, _) = renderBlocks(mixerNormal, blocks = 10)

        // 2.0x approaching Doppler spatial tone -> ~2x zero crossings after initial block ramp.
        val mixerFast = BinauralHrtfMixer()
        mixerFast.setListenerPose(eastListener)
        assertTrue(mixerFast.startSource(1, tone, loop = true, fallbackLeft = 0.9f, fallbackRight = 0.9f, pose = basePose.copy(pitchRatio = 2.0f)))
        val (lFast, _) = renderBlocks(mixerFast, blocks = 10)

        // 0.5x receding Doppler spatial tone -> ~0.5x zero crossings after initial block ramp.
        val mixerSlow = BinauralHrtfMixer()
        mixerSlow.setListenerPose(eastListener)
        assertTrue(mixerSlow.startSource(1, tone, loop = true, fallbackLeft = 0.9f, fallbackRight = 0.9f, pose = basePose.copy(pitchRatio = 0.5f)))
        val (lSlow, _) = renderBlocks(mixerSlow, blocks = 10)

        val zcNormal = zeroCrossings(lNormal, start = 512, end = lNormal.size)
        val zcFast = zeroCrossings(lFast, start = 512, end = lFast.size)
        val zcSlow = zeroCrossings(lSlow, start = 512, end = lSlow.size)

        assertTrue("Expected 2.0x pitch ratio to roughly double frequency (normal=$zcNormal, fast=$zcFast)", zcFast > zcNormal * 1.75)
        assertTrue("Expected 0.5x pitch ratio to roughly halve frequency (normal=$zcNormal, slow=$zcSlow)", zcSlow < zcNormal * 0.65)

        // Non-spatial HUD slot must ignore pitchRatio and stay at 1.0x.
        val mixerHud = BinauralHrtfMixer()
        mixerHud.setListenerPose(eastListener)
        assertTrue(
            mixerHud.startSource(
                channel = 1,
                pcmMono44k = tone,
                loop = true,
                fallbackLeft = 0.9f,
                fallbackRight = 0.9f,
                pose = basePose.copy(pitchRatio = 2.0f),
                nonSpatial = true,
            ),
        )
        mixerHud.updateSourcePose(1, basePose.copy(pitchRatio = 2.0f))
        val (lHud, _) = renderBlocks(mixerHud, blocks = 10)
        val zcHud = zeroCrossings(lHud, start = 512, end = lHud.size)
        assertTrue("Non-spatial HUD slot must stay at 1.0x pitch (normal=$zcNormal, hud=$zcHud)", abs(zcHud - zcNormal) <= 4)

        // One-shot completion happens sooner at 2.0x pitch than at 1.0x pitch.
        val shortClip = sineWave(freqHz = 440f, frames = 1024)
        var finishedFastBlocks = -1
        val fastOneShot = BinauralHrtfMixer(onChannelFinished = { finishedFastBlocks = 1 })
        fastOneShot.setListenerPose(eastListener)
        assertTrue(fastOneShot.startSource(1, shortClip, loop = false, fallbackLeft = 0.9f, fallbackRight = 0.9f, pose = basePose.copy(pitchRatio = 2.0f)))
        val out = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        var blocksRun = 0
        while (finishedFastBlocks < 0 && blocksRun < 10) {
            val _ = fastOneShot.renderBlock(out)
            blocksRun++
        }
        assertTrue("1024-frame one-shot at 2.0x pitch should finish in <= 3 blocks (took $blocksRun)", blocksRun in 2..3)
    }
}
