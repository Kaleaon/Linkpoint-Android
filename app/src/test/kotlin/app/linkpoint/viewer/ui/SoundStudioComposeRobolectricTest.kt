package app.linkpoint.viewer.ui

import android.Manifest
import android.app.Application
import android.os.Looper
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.SoundChunkSplicer
import app.linkpoint.core.audio.WavPcmParser
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SoundStudioComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
    }

    private fun makeSinePcm(durationSec: Int, amplitude: Int = 8_000): ShortArray {
        val sampleCount = WavPcmParser.SL_SAMPLE_RATE_HZ * durationSec
        return ShortArray(sampleCount) { i ->
            (amplitude * sin(2.0 * PI * 440.0 * i / WavPcmParser.SL_SAMPLE_RATE_HZ)).roundToInt().toShort()
        }
    }

    @Test
    fun singleClip_showsWaveformDspChipsAndExportsProcessedWav() {
        val pcm = makeSinePcm(durationSec = 4, amplitude = 4_000)
        val recordedLatch = CountDownLatch(1)
        val recordedWav = AtomicReference<ByteArray?>(null)
        val recordedName = AtomicReference<String?>(null)
        val multiChunkExport = AtomicReference<SoundStudioMultiChunkExport?>(null)

        composeRule.setContent {
            MicSoundRecorderDialog(
                onRecorded = { wav, name ->
                    recordedWav.set(wav)
                    recordedName.set(name)
                    recordedLatch.countDown()
                },
                onMultiChunkExport = { export ->
                    multiChunkExport.set(export)
                },
                onDismiss = {},
                initialRecordedPcm = pcm,
                initialClipName = "door_chime",
                ioDispatcher = liveIoTestDispatcher(),
            )
        }

        composeRule.onNodeWithTag("mic_studio_waveform").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_trim_start_handle").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_trim_end_handle").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_fade_in_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_fade_out_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_normalize_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_loop_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_autosplit_card").assertDoesNotExist()

        composeRule.onNodeWithTag("mic_studio_fade_in_chip").performClick()
        composeRule.onNodeWithTag("mic_studio_fade_out_chip").performClick()
        composeRule.onNodeWithTag("mic_studio_normalize_chip").performClick()
        composeRule.onNodeWithTag("mic_record_use_btn").performClick()

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!recordedLatch.await(25, TimeUnit.MILLISECONDS) && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.waitForIdle()
        }

        val wavBytes = recordedWav.get()
        assertNotNull("Expected single-clip WAV export", wavBytes)
        assertNull("Single clip <= 30s must not trigger multi-chunk export", multiChunkExport.get())
        assertEquals("door_chime.wav", recordedName.get())

        val parsed = WavPcmParser.parseAndNormalizeForSecondLife(requireNotNull(wavBytes))
        assertEquals(4.0f, parsed.durationSec, 0.05f)
        // Fade-in starts at silence and -14 dBFS RMS normalization raises body peak well above original 4,000 (~9,200+ for sine).
        assertEquals(0, parsed.pcm16Mono44100.first().toInt())
        val maxPeak = parsed.pcm16Mono44100.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Expected normalized peak > 8000, was $maxPeak", maxPeak > 8_000)
    }

    @Test
    fun longClipOver30s_showsAutoSplitCardLslPreviewAndExportsMultiChunk() {
        val pcm = makeSinePcm(durationSec = 75, amplitude = 10_000)
        val exportLatch = CountDownLatch(1)
        val exportRef = AtomicReference<SoundStudioMultiChunkExport?>(null)
        val singleRecorded = AtomicReference<ByteArray?>(null)

        composeRule.setContent {
            MicSoundRecorderDialog(
                onRecorded = { wav, _ -> singleRecorded.set(wav) },
                onMultiChunkExport = { export ->
                    exportRef.set(export)
                    exportLatch.countDown()
                },
                onDismiss = {},
                initialRecordedPcm = pcm,
                initialClipName = "forest_ambience",
                ioDispatcher = liveIoTestDispatcher(),
            )
        }

        composeRule.onNodeWithTag("mic_studio_autosplit_card").performScrollTo().assertIsDisplayed()
        val lslToggle = composeRule.onNodeWithTag("mic_studio_lsl_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val lslToggleCd = lslToggle.fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
            .joinToString(" ")
        assertTrue(
            "Expected non-empty accessible name on mic_studio_lsl_toggle, got: '$lslToggleCd'",
            lslToggleCd.isNotBlank(),
        )
        composeRule.onNodeWithTag("mic_studio_preview_lsl_btn").performClick()

        composeRule.onNodeWithTag("mic_studio_lsl_preview_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_lsl_preview_code").assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_lsl_done_btn").performClick()
        composeRule.onNodeWithTag("mic_studio_lsl_preview_dialog").assertDoesNotExist()

        composeRule.onNodeWithTag("mic_record_use_btn").performClick()

        composeRule.waitUntil(timeoutMillis = 15_000L) {
            shadowOf(Looper.getMainLooper()).idle()
            exportLatch.count == 0L
        }
        composeRule.waitForIdle()

        val exported = exportRef.get()
        assertNotNull("Expected multi-chunk export for 75s clip", exported)
        assertNull("Multi-chunk clip should not invoke single-clip onRecorded", singleRecorded.get())
        val result = requireNotNull(exported)
        assertEquals("forest_ambience", result.baseName)
        assertEquals(3, result.chunks.size)
        assertTrue(result.includeLslScript)
        assertTrue(result.lslScriptSource.isNotBlank())

        val lsl = result.lslScriptSource
        assertTrue(lsl.contains("llSetSoundQueueing(TRUE);"))
        assertTrue(lsl.contains("llPreloadSound("))
        assertTrue(lsl.contains("llPlaySound("))
        assertTrue(lsl.contains("llSetTimerEvent("))

        val expectedDir = File(app.cacheDir, SOUND_STUDIO_CHUNKS_DIR)
        result.chunks.forEach { chunk ->
            assertTrue(
                "Chunk ${chunk.plan.suggestedName} exceeded 29.9s: ${chunk.plan.durationSec}",
                chunk.plan.durationSec <= SoundChunkSplicer.MAX_CHUNK_DURATION_SEC + 0.01f,
            )
            val stagedFile = File(chunk.filePath)
            assertTrue("Expected staged WAV file to exist: ${chunk.filePath}", stagedFile.exists())
            assertEquals(expectedDir.canonicalPath, stagedFile.parentFile?.canonicalPath)
            val wavBytes = stagedFile.readBytes()
            assertEquals(wavBytes.size.toLong(), chunk.fileSizeBytes)
            val parsed = WavPcmParser.parseAndNormalizeForSecondLife(wavBytes)
            assertEquals(chunk.plan.sampleCount, parsed.pcm16Mono44100.size)
            val _ = stagedFile.delete()
        }
    }

    @Test
    fun longClipWithLslToggleDisabled_exportsChunksWithoutLslScript() {
        val pcm = makeSinePcm(durationSec = 65, amplitude = 9_000)
        val exportLatch = CountDownLatch(1)
        val exportRef = AtomicReference<SoundStudioMultiChunkExport?>(null)

        composeRule.setContent {
            MicSoundRecorderDialog(
                onRecorded = { _, _ -> },
                onMultiChunkExport = { export ->
                    exportRef.set(export)
                    exportLatch.countDown()
                },
                onDismiss = {},
                initialRecordedPcm = pcm,
                initialClipName = "rain_loop",
                ioDispatcher = liveIoTestDispatcher(),
            )
        }

        composeRule.onNodeWithTag("mic_studio_autosplit_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("mic_studio_lsl_toggle").performClick()
        composeRule.onNodeWithTag("mic_record_use_btn").performClick()

        composeRule.waitUntil(timeoutMillis = 15_000L) {
            shadowOf(Looper.getMainLooper()).idle()
            exportLatch.count == 0L
        }
        composeRule.waitForIdle()

        val exported = requireNotNull(exportRef.get())
        assertEquals(3, exported.chunks.size)
        assertFalse(exported.includeLslScript)
        assertTrue(exported.lslScriptSource.isEmpty())
        exported.chunks.forEach { chunk ->
            val file = File(chunk.filePath)
            assertTrue(file.exists())
            val _ = file.delete()
        }
    }

    @Test
    fun constrainedTier_capsSoundStudioRecordingDurationAt60sViaCaptureHosts() {
        val testApp = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prevTier = testApp.host.deviceTierState.value
        testApp.host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
        try {
            composeRule.setContent {
                AssetUploadCaptureDialogs(
                    host = testApp.host,
                    showCameraCaptureDialog = false,
                    showMicRecordDialog = true,
                    onCameraCaptured = { _, _ -> },
                    onDismissCamera = {},
                    onMicRecorded = { _, _ -> },
                    onMicMultiChunkExport = {},
                    onDismissMic = {},
                )
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("mic_record_elapsed")
                .assertIsDisplayed()
                .assertTextContains("0.0s / 60s", substring = true)
            val _ = composeRule.onNodeWithTag("mic_record_countdown")
                .assertIsDisplayed()
                .assertTextContains("60.0s", substring = true)
        } finally {
            testApp.host.applyRuntimeDeviceTierReclassification(prevTier)
        }
    }

    @Test
    fun companionSoundLslState_substitutesUploadedChunkUuids() {
        val uuid1 = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val uuid2 = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val initial = CompanionSoundLslState(
            baseName = "ambient_rain",
            scriptName = "ambient_rain_player",
            chunkNames = listOf("ambient_rain_01", "ambient_rain_02"),
            chunkDurationsSec = listOf(25.0f, 25.0f),
            loopPlayback = true,
        )
        assertEquals(0, initial.linkedUuidCount)
        assertTrue(initial.resolvedScriptSource().contains("\"ambient_rain_01\""))

        val updated = initial.copy(
            uploadedUuidByChunkName = mapOf("ambient_rain_01" to uuid1, "ambient_rain_02" to uuid2),
        )
        assertEquals(2, updated.linkedUuidCount)
        val resolved = updated.resolvedScriptSource()
        assertTrue(resolved.contains("\"$uuid1\""))
        assertTrue(resolved.contains("\"$uuid2\""))
        assertTrue(resolved.contains("integer gLoop = TRUE;"))
    }

    @Test
    fun trimSteppers_adjustTrimBoundsWith48dpTargetsAndDisableAtEdges() {
        val pcm = makeSinePcm(durationSec = 4, amplitude = 4_000)

        composeRule.setContent {
            MicSoundRecorderDialog(
                onRecorded = { _, _ -> },
                onMultiChunkExport = {},
                onDismiss = {},
                initialRecordedPcm = pcm,
                initialClipName = "stepper_test",
                ioDispatcher = liveIoTestDispatcher(),
            )
        }

        val startDec = composeRule.onNodeWithTag("mic_studio_trim_start_dec")
        val startInc = composeRule.onNodeWithTag("mic_studio_trim_start_inc")
        val endDec = composeRule.onNodeWithTag("mic_studio_trim_end_dec")
        val endInc = composeRule.onNodeWithTag("mic_studio_trim_end_inc")
        val startHandle = composeRule.onNodeWithTag("mic_studio_trim_start_handle")
        val endHandle = composeRule.onNodeWithTag("mic_studio_trim_end_handle")

        listOf(startDec, startInc, endDec, endInc).forEach { node ->
            val _ = node.performScrollTo()
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        val _ = startDec.assertIsNotEnabled()
        val _ = startInc.assertIsEnabled()
        val _ = endDec.assertIsEnabled()
        val _ = endInc.assertIsNotEnabled()

        val _ = startInc.performClick()
        composeRule.waitForIdle()
        val startRangeAfterInc = requireNotNull(
            startHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.0625f, startRangeAfterInc.current, 0.005f)
        val _ = startDec.assertIsEnabled()

        val _ = startDec.performClick()
        composeRule.waitForIdle()
        val startRangeAfterDec = requireNotNull(
            startHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0f, startRangeAfterDec.current, 0.005f)
        val _ = startDec.assertIsNotEnabled()

        val _ = endDec.performClick()
        composeRule.waitForIdle()
        val endRangeAfterDec = requireNotNull(
            endHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.9375f, endRangeAfterDec.current, 0.005f)
        val _ = endInc.assertIsEnabled()

        val _ = endInc.performClick()
        composeRule.waitForIdle()
        val endRangeAfterInc = requireNotNull(
            endHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(1f, endRangeAfterInc.current, 0.005f)
        val _ = endInc.assertIsNotEnabled()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun trimHandles_supportDpadCaptureKeyNudgingClampingAndEscapeExit() {
        val pcm = makeSinePcm(durationSec = 4, amplitude = 4_000)

        composeRule.setContent {
            MicSoundRecorderDialog(
                onRecorded = { _, _ -> },
                onMultiChunkExport = {},
                onDismiss = {},
                initialRecordedPcm = pcm,
                initialClipName = "dpad_test",
                ioDispatcher = liveIoTestDispatcher(),
            )
        }

        val startHandle = composeRule.onNodeWithTag("mic_studio_trim_start_handle")
        val endHandle = composeRule.onNodeWithTag("mic_studio_trim_end_handle")

        // Focus start handle, enter D-pad capture, nudge right, jump to end (clamped), jump home, exit with Escape.
        val _ = startHandle.requestFocus()
        composeRule.waitForIdle()
        val _ = startHandle.assertIsFocused()
        val _ = startHandle.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val initialStartState = startHandle.fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.StateDescription)
        assertNotNull("Expected initial timestamp stateDescription on start handle", initialStartState)

        val _ = startHandle.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = startHandle.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))

        val _ = startHandle.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val afterRight = requireNotNull(
            startHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.0625f, afterRight.current, 0.005f)

        val _ = startHandle.performKeyInput { pressKey(Key.MoveEnd) }
        composeRule.waitForIdle()
        val afterMoveEnd = requireNotNull(
            startHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        // 4.0s clip -> minSpanFraction = 0.1f / 4.0f = 0.025f, so max start is 0.975f.
        assertEquals(0.975f, afterMoveEnd.current, 0.005f)

        val _ = startHandle.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        val afterMoveHome = requireNotNull(
            startHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0f, afterMoveHome.current, 0.005f)

        val _ = startHandle.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        val _ = startHandle.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))

        // Focus end handle, enter capture with Enter, nudge left, jump home (clamped), jump end, exit with Escape.
        val _ = endHandle.requestFocus()
        composeRule.waitForIdle()
        val _ = endHandle.assertIsFocused()
        val _ = endHandle.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        val _ = endHandle.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))

        val _ = endHandle.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        val endAfterLeft = requireNotNull(
            endHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.9375f, endAfterLeft.current, 0.005f)

        val _ = endHandle.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        val endAfterHome = requireNotNull(
            endHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.025f, endAfterHome.current, 0.005f)

        val _ = endHandle.performKeyInput { pressKey(Key.MoveEnd) }
        composeRule.waitForIdle()
        val endAfterEnd = requireNotNull(
            endHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(1f, endAfterEnd.current, 0.005f)

        val _ = endHandle.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        val _ = endHandle.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
    }

    @Test
    fun trimHandles_exposeRangeSemanticsSetProgressAndCustomActionsWithMinSpanClamping() {
        val pcm = makeSinePcm(durationSec = 4, amplitude = 4_000)

        composeRule.setContent {
            MicSoundRecorderDialog(
                onRecorded = { _, _ -> },
                onMultiChunkExport = {},
                onDismiss = {},
                initialRecordedPcm = pcm,
                initialClipName = "a11y_semantics_test",
                ioDispatcher = liveIoTestDispatcher(),
            )
        }

        val startHandle = composeRule.onNodeWithTag("mic_studio_trim_start_handle")
        val endHandle = composeRule.onNodeWithTag("mic_studio_trim_end_handle")

        // Verify setProgress updates and clamps against minSpanFraction (0.025f on 4s clip).
        val _ = startHandle.performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
            assertTrue(setProgress(0.5f))
        }
        composeRule.waitForIdle()
        val startAtHalf = requireNotNull(
            startHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.5f, startAtHalf.current, 0.005f)
        val startStateAtHalf = startHandle.fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.StateDescription)
        assertTrue("Expected start stateDescription to include 0:02.0, was $startStateAtHalf", startStateAtHalf?.contains("0:02.0") == true)

        // End handle cannot cross below trimStart + minSpanFraction (0.525f).
        val _ = endHandle.performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
            assertTrue(setProgress(0.1f))
        }
        composeRule.waitForIdle()
        val clampedEnd = requireNotNull(
            endHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.525f, clampedEnd.current, 0.005f)

        // Execute customActions on end handle: reset to clip end (1.0f), then step backward.
        val endActions = endHandle.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals("Expected 3 custom actions on end trim handle", 3, endActions.size)
        val endResetAction = endActions.first { it.label.contains("Reset", ignoreCase = true) }
        composeRule.runOnIdle { assertTrue(endResetAction.action()) }
        composeRule.waitForIdle()
        val endAfterReset = requireNotNull(
            endHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(1f, endAfterReset.current, 0.005f)

        val endStepEarlier = endActions.first { it.label.contains("earlier", ignoreCase = true) }
        composeRule.runOnIdle { assertTrue(endStepEarlier.action()) }
        composeRule.waitForIdle()
        val endAfterEarlier = requireNotNull(
            endHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.9375f, endAfterEarlier.current, 0.005f)

        // Execute customActions on start handle: step earlier, then reset to clip start (0.0f).
        val startActions = startHandle.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals("Expected 3 custom actions on start trim handle", 3, startActions.size)
        val startStepEarlier = startActions.first { it.label.contains("earlier", ignoreCase = true) }
        composeRule.runOnIdle { assertTrue(startStepEarlier.action()) }
        composeRule.waitForIdle()
        val startAfterEarlier = requireNotNull(
            startHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.4375f, startAfterEarlier.current, 0.005f)

        val startResetAction = startActions.first { it.label.contains("Reset", ignoreCase = true) }
        composeRule.runOnIdle { assertTrue(startResetAction.action()) }
        composeRule.waitForIdle()
        val startAfterReset = requireNotNull(
            startHandle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0f, startAfterReset.current, 0.005f)
    }
}
