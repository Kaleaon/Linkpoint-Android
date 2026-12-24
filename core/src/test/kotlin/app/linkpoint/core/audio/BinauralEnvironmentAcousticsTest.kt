package app.linkpoint.core.audio

import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class BinauralEnvironmentAcousticsTest {

    private val eastListener = Listener(Vec3.ZERO, Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f))
    private val frontPose = SpatialAudio.computeSourcePose(eastListener, Vec3(3f, 0f, 0f), gain = 1f)!!

    private fun sineWave(freqHz: Float, frames: Int, amplitude: Float = 0.7f): FloatArray = FloatArray(frames) { i ->
        (amplitude * sin(2.0 * PI * freqHz * i / BinauralHrtfMixer.SAMPLE_RATE_HZ)).toFloat()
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
    fun underwaterCutoffScalesMonotonicallyAndAttenuatesHighFrequencies() {
        val mixer = BinauralHrtfMixer()
        val surfaceCutoff = mixer.computeLowPassCutoffHz(0f, 0f, 0f)
        val shallowCutoff = mixer.computeLowPassCutoffHz(0.25f, 0f, 0f)
        val midCutoff = mixer.computeLowPassCutoffHz(0.6f, 0f, 0f)
        val deepCutoff = mixer.computeLowPassCutoffHz(1.0f, 0f, 0f)

        assertTrue("Surface cutoff should be wide-band ($surfaceCutoff)", surfaceCutoff >= 17_000f)
        assertTrue("Shallow cutoff ($shallowCutoff) < surface ($surfaceCutoff)", shallowCutoff < surfaceCutoff)
        assertTrue("Mid cutoff ($midCutoff) < shallow ($shallowCutoff)", midCutoff < shallowCutoff)
        assertTrue("Deep cutoff ($deepCutoff) should land in 600..900 Hz range", deepCutoff in 600f..900f)

        // Compare rendered 4 kHz high tone vs 220 Hz low tone: dry vs fully underwater.
        val highTone = sineWave(freqHz = 4_000f, frames = 4096)
        val lowTone = sineWave(freqHz = 220f, frames = 4096)

        val dryHighMixer = BinauralHrtfMixer().apply { setListenerPose(eastListener) }
        val uwHighMixer = BinauralHrtfMixer().apply {
            setListenerPose(eastListener)
            setAcousticEnvironment(AcousticEnvironmentState(underwaterDepthFactor = 1f))
        }
        val _ = dryHighMixer.startSource(1, highTone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)
        val _ = uwHighMixer.startSource(1, highTone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)

        // Render enough blocks (~400 ms) for parameter smoothing to settle.
        val (dryHighL, _) = renderBlocks(dryHighMixer, blocks = 70)
        val (uwHighL, _) = renderBlocks(uwHighMixer, blocks = 70)
        val dryHighRms = rms(dryHighL, start = dryHighL.size - 2048)
        val uwHighRms = rms(uwHighL, start = uwHighL.size - 2048)
        assertTrue(
            "Underwater should strongly attenuate 4 kHz tone (dry=$dryHighRms, uw=$uwHighRms)",
            uwHighRms < dryHighRms * 0.15f,
        )

        val dryLowMixer = BinauralHrtfMixer().apply { setListenerPose(eastListener) }
        val uwLowMixer = BinauralHrtfMixer().apply {
            setListenerPose(eastListener)
            setAcousticEnvironment(AcousticEnvironmentState(underwaterDepthFactor = 1f))
        }
        val _ = dryLowMixer.startSource(1, lowTone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)
        val _ = uwLowMixer.startSource(1, lowTone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)
        val (dryLowL, _) = renderBlocks(dryLowMixer, blocks = 70)
        val (uwLowL, _) = renderBlocks(uwLowMixer, blocks = 70)
        val dryLowRms = rms(dryLowL, start = dryLowL.size - 2048)
        val uwLowRms = rms(uwLowL, start = uwLowL.size - 2048)
        assertTrue(
            "Underwater should preserve low 220 Hz energy (dry=$dryLowRms, uw=$uwLowRms)",
            uwLowRms > dryLowRms * 0.75f,
        )
    }

    @Test
    fun weatherAirAbsorptionAttenuatesHighsOutdoorsAndSoftensIndoors() {
        val mixer = BinauralHrtfMixer()
        val clearCutoff = mixer.computeLowPassCutoffHz(0f, weatherIntensity = 0f, indoorEnclosure = 0f)
        val stormOutdoorCutoff = mixer.computeLowPassCutoffHz(0f, weatherIntensity = 0.95f, indoorEnclosure = 0f)
        val stormIndoorCutoff = mixer.computeLowPassCutoffHz(0f, weatherIntensity = 0.95f, indoorEnclosure = 1f)

        assertTrue("Storm outdoors ($stormOutdoorCutoff) < clear ($clearCutoff)", stormOutdoorCutoff < clearCutoff * 0.4f)
        assertTrue("Indoor enclosure should relieve outdoor storm damping ($stormIndoorCutoff > $stormOutdoorCutoff)", stormIndoorCutoff > stormOutdoorCutoff * 1.8f)

        val tone = sineWave(freqHz = 8_000f, frames = 4096)
        val clearMixer = BinauralHrtfMixer().apply { setListenerPose(eastListener) }
        val stormMixer = BinauralHrtfMixer().apply {
            setListenerPose(eastListener)
            setAcousticEnvironment(AcousticEnvironmentState(weatherPrecipitationIntensity = 0.95f))
        }
        val _ = clearMixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)
        val _ = stormMixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)

        val (clearL, _) = renderBlocks(clearMixer, blocks = 65)
        val (stormL, _) = renderBlocks(stormMixer, blocks = 65)
        val clearRms = rms(clearL, start = clearL.size - 2048)
        val stormRms = rms(stormL, start = stormL.size - 2048)
        assertTrue("Storm should attenuate 8 kHz tone (clear=$clearRms, storm=$stormRms)", stormRms < clearRms * 0.65f)
    }

    @Test
    fun indoorEnclosureAddsDecayingStereoReverbTailScaledByRoomSize() {
        // Short 128-sample (~2.9 ms) transient burst inside a 512-sample one-shot clip.
        val burst = FloatArray(512) { i ->
            if (i in 256 until 384) {
                (0.85 * sin(2.0 * PI * 900.0 * i / BinauralHrtfMixer.SAMPLE_RATE_HZ)).toFloat()
            } else {
                0f
            }
        }
        val closePose = SpatialAudio.computeSourcePose(eastListener, Vec3(1f, 0f, 0f), gain = 1f)!!

        val dryMixer = BinauralHrtfMixer().apply { setListenerPose(eastListener) }
        val smallRoomMixer = BinauralHrtfMixer().apply {
            setListenerPose(eastListener)
            setAcousticEnvironment(AcousticEnvironmentState(indoorEnclosureFactor = 1f, roomSizeMeters = 6f))
        }
        val largeRoomMixer = BinauralHrtfMixer().apply {
            setListenerPose(eastListener)
            setAcousticEnvironment(AcousticEnvironmentState(indoorEnclosureFactor = 1f, roomSizeMeters = 30f))
        }

        // Prime indoor smoothers for ~350 ms before firing the burst so wet mix is settled.
        val _ = renderBlocks(smallRoomMixer, blocks = 60)
        val _ = renderBlocks(largeRoomMixer, blocks = 60)

        val _ = dryMixer.startSource(1, burst, loop = false, fallbackLeft = 1f, fallbackRight = 1f, pose = closePose)
        val _ = smallRoomMixer.startSource(1, burst, loop = false, fallbackLeft = 1f, fallbackRight = 1f, pose = closePose)
        val _ = largeRoomMixer.startSource(1, burst, loop = false, fallbackLeft = 1f, fallbackRight = 1f, pose = closePose)

        // Render 40 blocks (~232 ms) and inspect tail energy well after the direct impulse finished.
        val (dryL, _) = renderBlocks(dryMixer, blocks = 40)
        val (smallL, smallR) = renderBlocks(smallRoomMixer, blocks = 40)
        val (largeL, largeR) = renderBlocks(largeRoomMixer, blocks = 40)

        val tailStart = 1200
        val lateTailStart = 5000
        val dryTailRms = rms(dryL, start = tailStart)
        val smallTailRms = rms(smallL, start = tailStart)
        val largeTailRms = rms(largeL, start = tailStart)
        val smallLateRms = rms(smallL, start = lateTailStart)
        val largeLateRms = rms(largeL, start = lateTailStart)

        assertTrue("Dry tail should be silent (got $dryTailRms)", dryTailRms < 1e-4f)
        assertTrue("Indoor small room should produce audible reverb tail ($smallTailRms)", smallTailRms > 0.005f)
        assertTrue("Indoor large room should produce audible reverb tail ($largeTailRms)", largeTailRms > 0.005f)
        assertTrue(
            "Larger room should sustain more late tail energy (large=$largeLateRms, small=$smallLateRms)",
            largeLateRms > smallLateRms * 1.2f,
        )

        // Stereo spread should produce distinct L and R tail waveforms.
        var stereoDiff = 0f
        for (i in tailStart until smallL.size) {
            stereoDiff += abs(smallL[i] - smallR[i])
        }
        assertTrue("Stereo Schroeder reverb should decorrelate L and R tails (diff=$stereoDiff)", stereoDiff > 0.1f)
        // Verify large room R channel also has energy.
        assertTrue("Large room right channel tail should have energy", rms(largeR, start = tailStart) > 0.005f)
    }

    @Test
    fun waterSurfaceTransitionRampsSmoothlyWithoutClicksAndRestoresBandwidth() {
        val tone = sineWave(freqHz = 3_500f, frames = 4096, amplitude = 0.6f)
        val mixer = BinauralHrtfMixer().apply { setListenerPose(eastListener) }
        val _ = mixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)

        // Establish steady dry state.
        val (dryL, _) = renderBlocks(mixer, blocks = 10)
        val dryRms = rms(dryL, start = 1024)

        // Dive suddenly underwater and measure block-by-block RMS over 55 blocks (~320 ms).
        mixer.setAcousticEnvironment(AcousticEnvironmentState(underwaterDepthFactor = 1f))
        val blockRms = FloatArray(55)
        val buf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        var maxSampleJump = 0f
        var prevSample = dryL.last()
        for (b in blockRms.indices) {
            val _ = mixer.renderBlock(buf)
            var sumSq = 0.0
            for (i in 0 until BinauralHrtfMixer.BLOCK_FRAMES) {
                val s = buf[i * 2] / 32767f
                sumSq += s * s
                val jump = abs(s - prevSample)
                if (jump > maxSampleJump) maxSampleJump = jump
                prevSample = s
            }
            blockRms[b] = sqrt(sumSq / BinauralHrtfMixer.BLOCK_FRAMES).toFloat()
        }

        // First block should not instantaneously collapse to deep underwater level (smooth ramp).
        assertTrue(
            "First underwater block should still be close to dry while ramping (block0=${blockRms[0]}, dry=$dryRms)",
            blockRms[0] > dryRms * 0.45f,
        )
        // Settled block (~320 ms later) should be strongly attenuated.
        assertTrue(
            "Settled underwater block should be strongly attenuated (last=${blockRms.last()}, dry=$dryRms)",
            blockRms.last() < dryRms * 0.25f,
        )
        // No full-scale click/pop discontinuity during coefficient sweep.
        assertTrue("Sample-to-sample jump during transition should stay bounded (maxJump=$maxSampleJump)", maxSampleJump < 0.75f)

        // Surface back to dry and verify bandwidth recovers cleanly.
        mixer.setAcousticEnvironment(AcousticEnvironmentState.DRY)
        val (surfacedL, _) = renderBlocks(mixer, blocks = 70)
        val surfacedRms = rms(surfacedL, start = surfacedL.size - 2048)
        assertEquals("Surfacing should restore dry bandwidth", dryRms, surfacedRms, dryRms * 0.08f)
    }

    @Test
    fun remainsFiniteAndBoundedUnderExtremeInputsAndAdversarialEnvironmentStates() {
        val mixer = BinauralHrtfMixer().apply { setListenerPose(eastListener) }
        val nyquistSquare = FloatArray(1024) { i -> if (i % 2 == 0) 1.0f else -1.0f }
        val dcStep = FloatArray(1024) { 1.0f }
        val _ = mixer.startSource(1, nyquistSquare, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)
        val _ = mixer.startSource(2, dcStep, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)

        val adversarialStates = listOf(
            AcousticEnvironmentState(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 999f),
            AcousticEnvironmentState(1f, 1f, 100f, 1f),
            AcousticEnvironmentState(-5f, -2f, 0f, Float.NaN),
            AcousticEnvironmentState(0f, 1f, 32f, 0f),
        )

        val buf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        for (block in 0 until 120) {
            mixer.setAcousticEnvironment(adversarialStates[block % adversarialStates.size])
            val _ = mixer.renderBlock(buf)
            for (s in buf) {
                assertTrue("Sample within PCM16 bounds", s in Short.MIN_VALUE..Short.MAX_VALUE)
            }
        }

        // Stop sources and verify tail decays cleanly toward silence without runaway oscillation.
        mixer.stopAll()
        mixer.setAcousticEnvironment(AcousticEnvironmentState(indoorEnclosureFactor = 1f, roomSizeMeters = 32f))
        val (afterStopL, afterStopR) = renderBlocks(mixer, blocks = 10)
        assertTrue("Left channel after stopAll should be silent", rms(afterStopL) < 1e-4f)
        assertTrue("Right channel after stopAll should be silent", rms(afterStopR) < 1e-4f)
    }

    @Test
    fun disablingEnvironmentAcousticsImmediatelyReturnsBitIdenticalDryOutput() {
        val tone = sineWave(freqHz = 2_400f, frames = 4096, amplitude = 0.65f)
        val sidePose = SpatialAudio.computeSourcePose(eastListener, Vec3(1f, -2f, 0.5f), gain = 0.9f)!!

        val dryMixer = BinauralHrtfMixer().apply { setListenerPose(eastListener) }
        val bypassMixer = BinauralHrtfMixer().apply {
            setListenerPose(eastListener)
            setAcousticEnvironment(
                AcousticEnvironmentState(
                    underwaterDepthFactor = 1f,
                    indoorEnclosureFactor = 1f,
                    roomSizeMeters = 28f,
                    weatherPrecipitationIntensity = 1f,
                ),
            )
            setEnvironmentAcousticsEnabled(false)
        }

        val _ = dryMixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = sidePose)
        val _ = bypassMixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = sidePose)

        val dryBuf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        val bypassBuf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        repeat(20) { block ->
            val _ = dryMixer.renderBlock(dryBuf)
            val _ = bypassMixer.renderBlock(bypassBuf)
            assertArrayEquals("Block $block must be bit-identical when environmental acoustics is disabled", dryBuf, bypassBuf)
        }
    }

    @Test
    fun nonSpatialHudSourcesStayDryAndStereoIdenticalUnderwaterAndIndoors() {
        val tone = sineWave(freqHz = 4_000f, frames = 4096, amplitude = 0.6f)
        val mixer = BinauralHrtfMixer().apply {
            setListenerPose(eastListener)
            setAcousticEnvironment(
                AcousticEnvironmentState(
                    underwaterDepthFactor = 1f,
                    indoorEnclosureFactor = 1f,
                    roomSizeMeters = 24f,
                    weatherPrecipitationIntensity = 1f,
                ),
            )
        }
        val _ = mixer.startSource(
            channel = 9,
            pcmMono44k = tone,
            loop = true,
            fallbackLeft = 0.7f,
            fallbackRight = 0.7f,
            nonSpatial = true,
        )

        val (l, r) = renderBlocks(mixer, blocks = 40)
        for (i in l.indices) {
            assertEquals("Non-spatial HUD audio must stay L == R at frame $i", l[i], r[i], 0f)
        }
        val expectedRms = rms(tone, start = 0, end = 2048) * 0.7f
        val actualRms = rms(l, start = l.size - 2048)
        assertEquals("Non-spatial HUD audio must not be attenuated underwater", expectedRms, actualRms, 0.015f)
    }

    @Test
    fun acousticEnvironmentResolverComputesUnderwaterEnclosureAndWeather() {
        // Underwater depth curve.
        assertEquals(0f, AcousticEnvironmentResolver.computeUnderwaterDepthFactor(25f, 20f), 1e-6f)
        assertEquals(0f, AcousticEnvironmentResolver.computeUnderwaterDepthFactor(20f, 20f), 1e-6f)
        val shallow = AcousticEnvironmentResolver.computeUnderwaterDepthFactor(19.5f, 20f)
        val deep = AcousticEnvironmentResolver.computeUnderwaterDepthFactor(16.0f, 20f)
        assertTrue("Shallow dive ($shallow) should be in (0.3, 0.7)", shallow in 0.3f..0.7f)
        assertEquals(1f, deep, 1e-5f)

        val listener = Vec3(128f, 128f, 25f)
        val roof = SimObject(localId = 1L, position = Vec3(128f, 128f, 29f), scale = Vec3(12f, 12f, 0.5f))
        val wallPosX = SimObject(localId = 2L, position = Vec3(134f, 128f, 26f), scale = Vec3(0.5f, 12f, 6f))
        val wallNegX = SimObject(localId = 3L, position = Vec3(122f, 128f, 26f), scale = Vec3(0.5f, 12f, 6f))
        val wallPosY = SimObject(localId = 4L, position = Vec3(128f, 134f, 26f), scale = Vec3(12f, 0.5f, 6f))
        val wallNegY = SimObject(localId = 5L, position = Vec3(128f, 122f, 26f), scale = Vec3(12f, 0.5f, 6f))
        val phantomRoof = SimObject(localId = 6L, position = Vec3(128f, 128f, 28f), scale = Vec3(12f, 12f, 0.5f), updateFlags = 0x00000400L)
        val avatar = SimObject(localId = 7L, position = Vec3(128f, 128f, 28f), scale = Vec3(4f, 4f, 4f), pcode = PCode.AVATAR)

        assertEquals(
            0f,
            AcousticEnvironmentResolver.estimateEnclosure(listener, listOf(phantomRoof, avatar), waterHeight = 20f).enclosureFactor,
            1e-5f,
        )

        val roofOnly = AcousticEnvironmentResolver.estimateEnclosure(listener, listOf(roof), waterHeight = 20f)
        assertTrue("Roof only should give partial enclosure (${roofOnly.enclosureFactor})", roofOnly.enclosureFactor in 0.45f..0.65f)

        val fullRoom = AcousticEnvironmentResolver.estimateEnclosure(
            listener,
            listOf(roof, wallPosX, wallNegX, wallPosY, wallNegY),
            waterHeight = 20f,
        )
        assertEquals("Roof + 4 walls should give full enclosure", 1f, fullRoom.enclosureFactor, 1e-4f)
        assertTrue("Room size estimate (${fullRoom.roomSizeMeters}) should reflect ~12m span", fullRoom.roomSizeMeters in 8f..16f)

        val stormState = AcousticEnvironmentResolver.resolve(
            listenerPosition = listener,
            waterHeight = 20f,
            weatherSettings = WeatherPreset.THUNDERSTORM.toSettings(),
            enclosureEstimate = fullRoom,
        )
        assertEquals(0f, stormState.underwaterDepthFactor, 1e-5f)
        assertEquals(1f, stormState.indoorEnclosureFactor, 1e-5f)
        assertTrue(stormState.weatherPrecipitationIntensity > 0.8f)

        val clearState = AcousticEnvironmentResolver.resolve(
            listenerPosition = listener,
            waterHeight = 20f,
            weatherSettings = WeatherSettings.DEFAULT,
            enclosureEstimate = EnclosureEstimate.OPEN_AIR,
        )
        assertTrue(clearState.isDry)

        val objects = listOf(roof, wallPosX, wallNegX, wallPosY, wallNegY, phantomRoof, avatar)
        var visitedCount = 0
        val visitorEstimate = AcousticEnvironmentResolver.estimateEnclosure(
            listenerPosition = listener,
            waterHeight = 20f,
        ) { visit ->
            for (obj in objects) {
                visitedCount++
                visit(obj)
            }
        }
        assertEquals(objects.size, visitedCount)
        assertEquals(fullRoom, visitorEstimate)
    }

    @Test
    fun reverbStaysUnallocatedWhenDisabledOrDryAndAllocatesLazilyOnFirstIndoorBlock() {
        val tone = sineWave(freqHz = 1_200f, frames = 2048, amplitude = 0.6f)
        val mixer = BinauralHrtfMixer().apply { setListenerPose(eastListener) }

        assertFalse("Reverb must not be allocated on fresh mixer init", mixer.isReverbAllocated)

        val _ = mixer.startSource(1, tone, loop = true, fallbackLeft = 1f, fallbackRight = 1f, pose = frontPose)
        val _ = renderBlocks(mixer, blocks = 5)
        assertFalse("Reverb must stay unallocated during dry playback", mixer.isReverbAllocated)

        // Underwater / weather low-pass filtering should not allocate reverb.
        mixer.setAcousticEnvironment(
            AcousticEnvironmentState(
                underwaterDepthFactor = 0.8f,
                indoorEnclosureFactor = 0f,
                weatherPrecipitationIntensity = 0.9f,
            ),
        )
        val _ = renderBlocks(mixer, blocks = 5)
        assertFalse("Reverb must stay unallocated for underwater/weather-only DSP", mixer.isReverbAllocated)

        // Indoor acoustics while disabled must also keep reverb unallocated.
        mixer.setEnvironmentAcousticsEnabled(false)
        mixer.setAcousticEnvironment(AcousticEnvironmentState(indoorEnclosureFactor = 1f, roomSizeMeters = 18f))
        val _ = renderBlocks(mixer, blocks = 5)
        assertFalse("Reverb must stay unallocated while environmental acoustics is disabled", mixer.isReverbAllocated)

        // Re-enabling environmental acoustics in an indoor room lazily allocates reverb on the first wet block.
        mixer.setEnvironmentAcousticsEnabled(true)
        val _ = renderBlocks(mixer, blocks = 1)
        assertTrue("Reverb must allocate on first active indoor wet block", mixer.isReverbAllocated)

        // Disabling environmental acoustics clears the reverb reference on the next block so buffers can be collected.
        mixer.setEnvironmentAcousticsEnabled(false)
        val _ = renderBlocks(mixer, blocks = 1)
        assertFalse("Disabling environmental acoustics must clear reverb reference", mixer.isReverbAllocated)
    }

    @Test
    fun setActiveSourceLimitCapsActiveSlotsWithoutRecreatingMixer() {
        val tone = sineWave(freqHz = 880f, frames = 2048, amplitude = 0.4f)
        val mixer = BinauralHrtfMixer(maxSources = 16).apply { setListenerPose(eastListener) }

        assertEquals(16, mixer.currentActiveSourceLimit)
        for (ch in 1..12) {
            val started = mixer.startSource(
                channel = ch,
                pcmMono44k = tone,
                loop = true,
                fallbackLeft = 0.5f,
                fallbackRight = 0.5f,
                pose = frontPose,
            )
            assertTrue("Expected channel $ch to start", started)
        }
        assertEquals(12, mixer.activeSourceCount)

        // Lower limit at runtime (simulating CONSTRAINED reclassification) without recreating mixer.
        mixer.setActiveSourceLimit(8)
        assertEquals(8, mixer.currentActiveSourceLimit)
        assertEquals(8, mixer.activeSourceCount)

        // Starting additional channels must stay capped at 8 active slots via slot stealing.
        for (ch in 13..16) {
            val started = mixer.startSource(
                channel = ch,
                pcmMono44k = tone,
                loop = true,
                fallbackLeft = 0.8f,
                fallbackRight = 0.8f,
                pose = frontPose,
            )
            assertTrue("Expected channel $ch to start under cap", started)
        }
        assertEquals(8, mixer.activeSourceCount)

        val buf = ShortArray(BinauralHrtfMixer.BLOCK_FRAMES * 2)
        val mixed = mixer.renderBlock(buf)
        assertEquals(8, mixed)
    }

    @Test
    fun setActiveSourceLimitNotifiesOnChannelFinishedOutsideLockForEvictedSlots() {
        val tone = sineWave(freqHz = 660f, frames = 2048, amplitude = 0.4f)
        val evictedChannels = mutableListOf<Int>()
        val lockFreeDuringCallback = mutableListOf<Boolean>()
        lateinit var mixer: BinauralHrtfMixer
        mixer = BinauralHrtfMixer(
            maxSources = 12,
            onChannelFinished = { channelId ->
                evictedChannels += channelId
                // Verify mixer lock is NOT held while onChannelFinished runs by probing from another thread.
                val probeDone = java.util.concurrent.CountDownLatch(1)
                val probe = Thread {
                    val _ = mixer.currentActiveSourceLimit
                    probeDone.countDown()
                }
                probe.start()
                lockFreeDuringCallback += probeDone.await(2, java.util.concurrent.TimeUnit.SECONDS)
                probe.join(2_000L)
            },
        ).apply { setListenerPose(eastListener) }

        for (ch in 1..10) {
            val started = mixer.startSource(
                channel = ch,
                pcmMono44k = tone,
                loop = true,
                fallbackLeft = 0.5f,
                fallbackRight = 0.5f,
                pose = frontPose,
            )
            assertTrue("Expected channel $ch to start", started)
        }
        assertEquals(10, mixer.activeSourceCount)

        // Shrinking from 10 active slots to 6 must evict 4 channels and notify onChannelFinished outside lock.
        mixer.setActiveSourceLimit(6)
        assertEquals(6, mixer.currentActiveSourceLimit)
        assertEquals(6, mixer.activeSourceCount)
        assertEquals(4, evictedChannels.size)
        assertEquals(setOf(7, 8, 9, 10), evictedChannels.toSet())
        assertTrue(
            "Expected mixer lock to be released before invoking onChannelFinished",
            lockFreeDuringCallback.all { it },
        )
    }
}
