package app.linkpoint.core

import app.linkpoint.core.env.SkyArcEndpoints
import app.linkpoint.core.env.SkyArcInterpolator
import app.linkpoint.core.env.SkyHyperlapsePreset
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.SyntheticPtsRetimer
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.VideoBudgetTier
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.core.scene.VideoPolicyStopTrigger
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.core.scene.VideoRecordingResolutionCap
import app.linkpoint.core.scene.VideoThermalLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VideoTimelapseAndSkyArcTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()
    private val plentyStorage = VideoRecordingPolicy.MIN_START_FREE_STORAGE_BYTES * 4L

    @Test
    fun syntheticPtsRetimerProducesMonotonic30FpsAnd24FpsTimestamps() {
        val retimer30 = SyntheticPtsRetimer(outputFps = 30)
        assertEquals(0L, retimer30.nextPtsUs())
        assertEquals(33_333L, retimer30.nextPtsUs())
        assertEquals(66_666L, retimer30.nextPtsUs())
        assertEquals(100_000L, retimer30.nextPtsUs())
        for (i in 4 until 30) {
            val prev = (i - 1).toLong() * 1_000_000L / 30L
            val next = retimer30.nextPtsUs()
            assertTrue("PTS must strictly increase", next > prev)
        }
        assertEquals(30L, retimer30.frameIndex)
        assertEquals(1_000L, retimer30.encodedDurationMs())

        retimer30.reset()
        assertEquals(0L, retimer30.frameIndex)
        assertEquals(0L, retimer30.nextPtsUs())

        val retimer24 = SyntheticPtsRetimer(outputFps = 24)
        assertEquals(0L, retimer24.nextPtsUs())
        assertEquals(41_666L, retimer24.nextPtsUs())
        assertEquals(83_333L, retimer24.nextPtsUs())
        for (i in 3 until 24) {
            val _ = retimer24.nextPtsUs()
        }
        assertEquals(1_000L, retimer24.encodedDurationMs())
    }

    @Test
    fun timelapsePolicyEvaluatesFullBalancedElevatedAndBlocks() {
        val full = VideoRecordingPolicy.evaluateTimelapse(
            deviceTier = DeviceTier.STANDARD,
            graphicsPresetLevel = 2,
            thermalLevel = VideoThermalLevel.NONE,
            budgetTier = VideoBudgetTier.FULL,
            availableStorageBytes = plentyStorage,
        )
        assertTrue(full.allowed)
        assertNull(full.blockReason)
        assertEquals(VideoRecordingResolutionCap.FHD_1080P, full.maxResolution)
        assertEquals(VideoRecordingPolicy.FULL_MAX_BITRATE_BPS, full.maxBitrateBps)
        assertEquals(VideoRecordingPolicy.FULL_TIMELAPSE_MAX_OUTPUT_DURATION_MS, full.maxEncodedOutputDurationMs)
        assertEquals(VideoRecordingPolicy.FULL_TIMELAPSE_MAX_TEMP_FILE_BYTES, full.maxTempFileBytes)

        val balanced = VideoRecordingPolicy.evaluateTimelapse(
            deviceTier = DeviceTier.STANDARD,
            graphicsPresetLevel = 2,
            budgetTier = VideoBudgetTier.BALANCED,
            availableStorageBytes = plentyStorage,
        )
        assertTrue(balanced.allowed)
        assertEquals(VideoRecordingResolutionCap.HD_720P, balanced.maxResolution)
        assertEquals(VideoRecordingPolicy.CAPPED_MAX_BITRATE_BPS, balanced.maxBitrateBps)
        assertEquals(VideoRecordingPolicy.CAPPED_TIMELAPSE_MAX_OUTPUT_DURATION_MS, balanced.maxEncodedOutputDurationMs)
        assertEquals(VideoRecordingPolicy.CAPPED_TIMELAPSE_MAX_TEMP_FILE_BYTES, balanced.maxTempFileBytes)

        val blockedBatterySaver = VideoRecordingPolicy.evaluateTimelapse(
            deviceTier = DeviceTier.STANDARD,
            graphicsPresetLevel = 2,
            powerPolicy = FilamentPowerLoadPolicy(batterySaverEnabled = true),
            availableStorageBytes = plentyStorage,
        )
        assertFalse(blockedBatterySaver.allowed)
        assertEquals(VideoPolicyBlockReason.BATTERY_SAVER, blockedBatterySaver.blockReason)

        val blockedLowStorage = VideoRecordingPolicy.evaluateTimelapse(
            deviceTier = DeviceTier.STANDARD,
            graphicsPresetLevel = 2,
            availableStorageBytes = VideoRecordingPolicy.MIN_START_FREE_STORAGE_BYTES - 1L,
        )
        assertFalse(blockedLowStorage.allowed)
        assertEquals(VideoPolicyBlockReason.INSUFFICIENT_STORAGE, blockedLowStorage.blockReason)
    }

    @Test
    fun activeTimelapseStopReasonCapsEncodedOutputAndTempBytesNotWallClock() {
        val full = VideoRecordingPolicy.evaluateTimelapse(
            deviceTier = DeviceTier.STANDARD,
            graphicsPresetLevel = 3,
            budgetTier = VideoBudgetTier.FULL,
            availableStorageBytes = plentyStorage,
        )

        // Encoded output of 30s (e.g. from 30 wall-clock minutes at 2s interval) stays allowed.
        assertNull(
            VideoRecordingPolicy.evaluateActiveTimelapseStopReason(
                decision = full,
                activeMaxEncodedOutputDurationMs = full.maxEncodedOutputDurationMs,
                encodedOutputDurationMs = 30_000L,
                availableStorageBytes = plentyStorage,
                writtenTempFileBytes = 20L * 1024L * 1024L,
            ),
        )

        // Reaching encoded output duration cap triggers DURATION_LIMIT.
        assertEquals(
            VideoPolicyStopTrigger.DURATION_LIMIT,
            VideoRecordingPolicy.evaluateActiveTimelapseStopReason(
                decision = full,
                activeMaxEncodedOutputDurationMs = full.maxEncodedOutputDurationMs,
                encodedOutputDurationMs = full.maxEncodedOutputDurationMs,
                availableStorageBytes = plentyStorage,
            ),
        )

        // Reaching temp file size cap triggers LOW_STORAGE.
        assertEquals(
            VideoPolicyStopTrigger.LOW_STORAGE,
            VideoRecordingPolicy.evaluateActiveTimelapseStopReason(
                decision = full,
                activeMaxEncodedOutputDurationMs = full.maxEncodedOutputDurationMs,
                encodedOutputDurationMs = 15_000L,
                availableStorageBytes = plentyStorage,
                writtenTempFileBytes = full.maxTempFileBytes,
            ),
        )

        // Severe thermal stops immediately.
        assertEquals(
            VideoPolicyStopTrigger.SEVERE_THERMAL,
            VideoRecordingPolicy.evaluateActiveTimelapseStopReason(
                decision = full,
                activeMaxEncodedOutputDurationMs = full.maxEncodedOutputDurationMs,
                encodedOutputDurationMs = 1_000L,
                availableStorageBytes = plentyStorage,
                isSevereThermal = true,
            ),
        )

        // Low free storage floor stops immediately.
        assertEquals(
            VideoPolicyStopTrigger.LOW_STORAGE,
            VideoRecordingPolicy.evaluateActiveTimelapseStopReason(
                decision = full,
                activeMaxEncodedOutputDurationMs = full.maxEncodedOutputDurationMs,
                encodedOutputDurationMs = 1_000L,
                availableStorageBytes = full.lowStorageStopFloorBytes - 1L,
            ),
        )
    }

    @Test
    fun skyArcInterpolatorUsesShortestCircularAzimuthPathAndClampsElevation() {
        // Wrap-around across 360 -> 0 (350° to 10° should pass through 0°, not 180°).
        val wrapForward = SkyArcEndpoints(
            startAzimuthDeg = 350f,
            startElevationDeg = 10f,
            endAzimuthDeg = 10f,
            endElevationDeg = 50f,
        )
        val midForward = SkyArcInterpolator.sampleAt(wrapForward, stepIndex = 1, totalSteps = 3)
        assertEquals(0f, midForward.azimuthDeg, 0.01f)
        assertEquals(30f, midForward.elevationDeg, 0.01f)

        // Wrap-around backwards (10° to 350° should pass through 0°).
        val wrapBack = SkyArcEndpoints(
            startAzimuthDeg = 10f,
            startElevationDeg = 50f,
            endAzimuthDeg = 350f,
            endElevationDeg = 10f,
        )
        val midBack = SkyArcInterpolator.sampleAt(wrapBack, stepIndex = 1, totalSteps = 3)
        assertEquals(0f, midBack.azimuthDeg, 0.01f)
        assertEquals(30f, midBack.elevationDeg, 0.01f)

        // Preset sweep from Sunset to Midnight across 300 frames.
        val sunsetToMidnight = SkyArcEndpoints.fromPresets(
            startPreset = SkyHyperlapsePreset.SUNSET,
            endPreset = SkyHyperlapsePreset.MIDNIGHT,
        )
        val first = SkyArcInterpolator.sampleAt(sunsetToMidnight, stepIndex = 0, totalSteps = 300)
        val last = SkyArcInterpolator.sampleAt(sunsetToMidnight, stepIndex = 299, totalSteps = 300)
        assertEquals(SkyHyperlapsePreset.SUNSET.azimuthDeg, first.azimuthDeg, 0.01f)
        assertEquals(SkyHyperlapsePreset.SUNSET.elevationDeg, first.elevationDeg, 0.01f)
        assertEquals(SkyHyperlapsePreset.MIDNIGHT.azimuthDeg, last.azimuthDeg, 0.01f)
        assertEquals(SkyHyperlapsePreset.MIDNIGHT.elevationDeg, last.elevationDeg, 0.01f)

        // Building a Sky produces distinct star brightness between sunset and midnight.
        val startSky = SkyArcInterpolator.buildSkyForSample(first)
        val endSky = SkyArcInterpolator.buildSkyForSample(last)
        assertTrue("Midnight sky should have higher star brightness than sunset", endSky.starBrightness > startSky.starBrightness)
    }

    @Test
    fun timelapseConfigComputesExpectedTargetFramesAndDuration() {
        val cfg = TimelapseConfig(
            intervalMs = 2_000L,
            outputFps = 30,
            targetFrameCount = TimelapseConfig.targetFramesForDuration(durationSeconds = 10, outputFps = 30),
        )
        assertEquals(300, cfg.targetFrameCount)
        assertEquals(10_000L, cfg.estimatedOutputDurationMs(300))
        assertEquals(1_000L, cfg.estimatedOutputDurationMs(30))
        assertEquals(2_000_000_000L, cfg.intervalNanos)
    }
}
