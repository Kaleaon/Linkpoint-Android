package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.PbrMaterialSynthesizer
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class CameraPbrScannerComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testSquareBitmap(size: Int = 32): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val r = (x * 255) / (size - 1)
                val g = (y * 255) / (size - 1)
                bmp.setPixel(x, y, Color.rgb(r, g, 128))
            }
        }
        return bmp
    }

    @Test
    fun `PBR scanner mode renders channel chips, sliders, 2x2 tile preview, and returns synthesized maps`() {
        val sampleBmp = testSquareBitmap(32)
        var capturedMaps: SynthesizedPbrMaps? = null
        var capturedName: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CameraTextureCaptureDialog(
                    mode = CameraCaptureMode.PBR_MATERIAL,
                    maxDimension = 32,
                    initialCapturedBitmap = sampleBmp,
                    onCaptured = { _, _ -> },
                    onPbrCaptured = { maps, name ->
                        capturedMaps = maps
                        capturedName = name
                    },
                    onDismiss = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                true
            }.getOrDefault(false)
        }

        // All 4 PBR channel chips & slider controls are visible (scroll inside ThemedDialog body)
        composeRule.onNodeWithTag("camera_pbr_channel_base_color").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_channel_normal").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("camera_pbr_channel_roughness").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("camera_pbr_channel_occlusion").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("camera_pbr_seam_blend").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_normal_strength").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_roughness").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_metallic").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_invert_normal_y").performScrollTo().assertIsDisplayed().performClick()

        // Toggle seamless 2x2 tile preview
        composeRule.onNodeWithTag("camera_capture_tile_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("camera_capture_tile_grid").performScrollTo().assertIsDisplayed()

        // Confirm synthesized PBR material
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("camera_capture_use_btn").performClick()
        composeRule.waitForIdle()

        assertNotNull("Expected synthesized PBR maps callback", capturedMaps)
        assertNotNull("Expected captured material name", capturedName)
        assertEquals(32, capturedMaps?.size)
        assertEquals(true, capturedMaps?.params?.invertNormalY)
    }

    @Test
    fun `PBR scanner themed switch and sliders accept focus with test tags intact`() {
        val sampleBmp = testSquareBitmap(32)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CameraTextureCaptureDialog(
                    mode = CameraCaptureMode.PBR_MATERIAL,
                    maxDimension = 32,
                    initialCapturedBitmap = sampleBmp,
                    onCaptured = { _, _ -> },
                    onPbrCaptured = { _, _ -> },
                    onDismiss = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                true
            }.getOrDefault(false)
        }

        val sliderTags = listOf(
            "camera_pbr_seam_blend",
            "camera_pbr_normal_strength",
            "camera_pbr_roughness",
            "camera_pbr_metallic",
        )
        for (tag in sliderTags) {
            val sliderNode = composeRule.onNodeWithTag(tag)
            val _ = sliderNode.performScrollTo().assertIsDisplayed().assert(isFocusable())
            val _ = sliderNode.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = sliderNode.assertIsFocused()
        }

        val invertSwitch = composeRule.onNodeWithTag("camera_pbr_invert_normal_y")
        val _ = invertSwitch
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(isFocusable())
        val _ = invertSwitch.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = invertSwitch.assertIsFocused()
    }

    @Test
    fun `PBR pack upload summary card switch uses ThemedSwitch and accepts focus`() {
        var applyAfterUpload by mutableStateOf(true)
        val faceTarget = PbrPackFaceTarget(objectId = UUID.randomUUID(), side = 0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PbrPackUploadSummaryCard(
                    pack = PbrPackUploadSession(
                        packName = "Test PBR Pack",
                        encodedMapsJ2c = emptyMap(),
                        faceTargets = listOf(faceTarget),
                        applyToPreviewedFacesAfterUpload = applyAfterUpload,
                    ),
                    onToggleApplyAfterUpload = { applyAfterUpload = it },
                )
            }
        }

        val applySwitch = composeRule.onNodeWithTag("upload_pbr_apply_after_switch")
        val _ = applySwitch
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(isFocusable())
        val _ = applySwitch.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = applySwitch.assertIsFocused()

        val _ = applySwitch.performClick()
        composeRule.waitForIdle()
        assertFalse("Expected ThemedSwitch click to toggle applyToPreviewedFacesAfterUpload", applyAfterUpload)
    }

    @Test
    fun `PBR scanner debounces rapid slider changes at bounded 256px preview and confirms full resolution`() {
        val sampleBmp = testSquareBitmap(512)
        val synthesisCalls = CopyOnWriteArrayList<Pair<Int, PbrSynthesisParams>>()
        val confirmStarted = CountDownLatch(1)
        val allowConfirmFinish = CountDownLatch(1)
        var capturedMaps: SynthesizedPbrMaps? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CameraTextureCaptureDialog(
                        mode = CameraCaptureMode.PBR_MATERIAL,
                        maxDimension = 512,
                        initialCapturedBitmap = sampleBmp,
                        onCaptured = { _, _ -> },
                        onPbrCaptured = { maps, _ -> capturedMaps = maps },
                        onDismiss = {},
                        pbrSynthesizer = { size, rgba, params ->
                            synthesisCalls.add(size to params)
                            if (size == 512) {
                                confirmStarted.countDown()
                                val _ = allowConfirmFinish.await(5, TimeUnit.SECONDS)
                            }
                            PbrMaterialSynthesizer.synthesize(size, rgba, params)
                        },
                    )
                }
            }

            // Initial load synthesizes immediately at the bounded 256px preview cap.
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }
            assertEquals(1, synthesisCalls.size)
            assertEquals(PBR_INTERACTIVE_PREVIEW_MAX_DIMENSION, synthesisCalls[0].first)

            // Rapid slider drags within the debounce window cancel superseded runs without synthesizing.
            val roughnessSlider = composeRule.onNodeWithTag("camera_pbr_roughness").performScrollTo()
            composeRule.mainClock.autoAdvance = false
            try {
                val _ = roughnessSlider.performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(0.2f) }
                composeRule.mainClock.advanceTimeBy(40L)
                val _ = roughnessSlider.performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(0.5f) }
                composeRule.mainClock.advanceTimeBy(40L)
                val _ = roughnessSlider.performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(0.8f) }
                composeRule.mainClock.advanceTimeBy(40L)

                assertEquals(
                    "Superseded slider ticks inside debounce window must not invoke synthesis",
                    1,
                    synthesisCalls.size,
                )

                // Advance past the debounce interval to allow the settled preview synthesis to fire once.
                composeRule.mainClock.advanceTimeBy(PBR_SLIDER_DEBOUNCE_MS + 50L)
            } finally {
                composeRule.mainClock.autoAdvance = true
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                synthesisCalls.size >= 2 &&
                    runCatching {
                        val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                        true
                    }.getOrDefault(false)
            }
            assertEquals(2, synthesisCalls.size)
            assertEquals(PBR_INTERACTIVE_PREVIEW_MAX_DIMENSION, synthesisCalls[1].first)
            assertEquals(0.8f, synthesisCalls[1].second.roughnessBias, 0.01f)

            // Confirming when maxDimension (512) > previewCap (256) shows busy state and outputs 512px maps.
            composeRule.mainClock.autoAdvance = false
            try {
                val _ = composeRule.onNodeWithTag("camera_capture_use_btn").performClick()
                assertTrue("Full-resolution confirm synthesis did not start", confirmStarted.await(5, TimeUnit.SECONDS))
                composeRule.mainClock.advanceTimeByFrame()

                val _ = composeRule.onNodeWithTag("camera_capture_use_busy", useUnmergedTree = true).assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsNotEnabled()

                allowConfirmFinish.countDown()
            } finally {
                composeRule.mainClock.autoAdvance = true
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) { capturedMaps != null }
            assertEquals(3, synthesisCalls.size)
            assertEquals(512, synthesisCalls[2].first)
            assertEquals(512, capturedMaps?.size)
            assertEquals(0.8f, capturedMaps!!.params.roughnessBias, 0.01f)
        } finally {
            allowConfirmFinish.countDown()
            if (!sampleBmp.isRecycled) sampleBmp.recycle()
        }
    }

    @Test
    fun `PBR scanner reuses preview maps on confirm when maxDimension is within 256px`() {
        val sampleBmp = testSquareBitmap(64)
        val synthesisCalls = CopyOnWriteArrayList<Pair<Int, PbrSynthesisParams>>()
        var capturedMaps: SynthesizedPbrMaps? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CameraTextureCaptureDialog(
                        mode = CameraCaptureMode.PBR_MATERIAL,
                        maxDimension = 64,
                        initialCapturedBitmap = sampleBmp,
                        onCaptured = { _, _ -> },
                        onPbrCaptured = { maps, _ -> capturedMaps = maps },
                        onDismiss = {},
                        pbrSynthesizer = { size, rgba, params ->
                            synthesisCalls.add(size to params)
                            PbrMaterialSynthesizer.synthesize(size, rgba, params)
                        },
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }
            assertEquals(1, synthesisCalls.size)
            assertEquals(64, synthesisCalls[0].first)

            val _ = composeRule.onNodeWithTag("camera_capture_use_btn").performClick()
            composeRule.waitForIdle()

            assertNotNull("Expected synthesized PBR maps callback", capturedMaps)
            assertEquals(64, capturedMaps?.size)
            assertEquals("Confirm should reuse preview maps when previewCap == clampedCap", 1, synthesisCalls.size)
        } finally {
            if (!sampleBmp.isRecycled) sampleBmp.recycle()
        }
    }

    @Test
    fun `PBR scanner disables controls during confirm and discards stale targetParams`() {
        val sampleBmp = testSquareBitmap(512)
        val pbrParamsState = mutableStateOf(PbrSynthesisParams())
        val firstConfirmStarted = CountDownLatch(1)
        val allowFirstConfirmFinish = CountDownLatch(1)
        val capturedResults = CopyOnWriteArrayList<SynthesizedPbrMaps>()
        var fullResCalls = 0

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CameraTextureCaptureDialog(
                        mode = CameraCaptureMode.PBR_MATERIAL,
                        maxDimension = 512,
                        initialCapturedBitmap = sampleBmp,
                        onCaptured = { _, _ -> },
                        onPbrCaptured = { maps, _ -> val _ = capturedResults.add(maps) },
                        onDismiss = {},
                        pbrPreviewDebounceMs = 0L,
                        pbrParamsState = pbrParamsState,
                        pbrSynthesizer = { size, rgba, params ->
                            if (size == 512) {
                                fullResCalls++
                                if (fullResCalls == 1) {
                                    firstConfirmStarted.countDown()
                                    val _ = allowFirstConfirmFinish.await(5, TimeUnit.SECONDS)
                                }
                            }
                            PbrMaterialSynthesizer.synthesize(size, rgba, params)
                        },
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }

            val controlTags = listOf(
                "camera_pbr_seam_blend",
                "camera_pbr_normal_strength",
                "camera_pbr_roughness",
                "camera_pbr_metallic",
                "camera_pbr_invert_normal_y",
            )
            for (tag in controlTags) {
                val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
            }

            // Start full-resolution confirm and verify every PBR control disables while pbrConfirming is true.
            composeRule.mainClock.autoAdvance = false
            try {
                val _ = composeRule.onNodeWithTag("camera_capture_use_btn").performClick()
                assertTrue("Full-resolution confirm synthesis did not start", firstConfirmStarted.await(5, TimeUnit.SECONDS))
                composeRule.mainClock.advanceTimeByFrame()

                for (tag in controlTags) {
                    val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
                }

                // Mutate pbrParams out-of-band so the in-flight confirm targetParams becomes stale.
                pbrParamsState.value = pbrParamsState.value.copy(roughnessBias = 0.9f, invertNormalY = true)
                allowFirstConfirmFinish.countDown()
            } finally {
                composeRule.mainClock.autoAdvance = true
            }

            // Wait for the stale confirm to finish and preview synthesis for updated params to settle.
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }

            assertTrue("Stale full-resolution confirm result must not be delivered", capturedResults.isEmpty())
            for (tag in controlTags) {
                val _ = composeRule.onNodeWithTag(tag).performScrollTo().assertIsEnabled()
            }

            // Confirming again delivers the updated parameters.
            val _ = composeRule.onNodeWithTag("camera_capture_use_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { capturedResults.isNotEmpty() }
            assertEquals(1, capturedResults.size)
            assertEquals(512, capturedResults[0].size)
            assertEquals(0.9f, capturedResults[0].params.roughnessBias, 0.01f)
            assertTrue(capturedResults[0].params.invertNormalY)
        } finally {
            allowFirstConfirmFinish.countDown()
            if (!sampleBmp.isRecycled) sampleBmp.recycle()
        }
    }

    @Test
    fun `PBR scanner clears preview buffers before full-res confirm and handles NORMAL and AGGRESSIVE trims`() {
        val sampleBmp = testSquareBitmap(512)
        val trimEvents = MutableStateFlow(ViewerHost.MemoryTrimEvent())
        val latestBuffers = AtomicReference<PbrPreviewBufferSnapshot?>(null)
        val buffersDuringFullResConfirm = AtomicReference<PbrPreviewBufferSnapshot?>(null)
        var capturedMaps: SynthesizedPbrMaps? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CameraTextureCaptureDialog(
                        mode = CameraCaptureMode.PBR_MATERIAL,
                        maxDimension = 512,
                        initialCapturedBitmap = sampleBmp,
                        memoryTrimEvents = trimEvents,
                        onPbrBufferStateChanged = { latestBuffers.set(it) },
                        onCaptured = { _, _ -> },
                        onPbrCaptured = { maps, _ -> capturedMaps = maps },
                        onDismiss = {},
                        pbrSynthesizer = { size, rgba, params ->
                            if (size == 512) {
                                buffersDuringFullResConfirm.set(latestBuffers.get())
                            }
                            PbrMaterialSynthesizer.synthesize(size, rgba, params)
                        },
                    )
                }
            }

            // Wait until initial preview synthesis + channel bitmap are resident.
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                val snap = latestBuffers.get()
                snap != null &&
                    snap.hasCapturedBitmap &&
                    snap.hasPreviewSourceRgba &&
                    snap.hasSynthesizedMaps &&
                    snap.hasChannelBitmap
            }

            // NORMAL trim clears pbrChannelBitmap when idle while keeping capturedBitmap and synthesized preview maps.
            trimEvents.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.NORMAL)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                val snap = latestBuffers.get()
                snap != null && !snap.hasChannelBitmap
            }
            val afterNormal = requireNotNull(latestBuffers.get())
            assertTrue("NORMAL trim must preserve capturedBitmap", afterNormal.hasCapturedBitmap)
            assertFalse("NORMAL trim must clear pbrChannelBitmap", afterNormal.hasChannelBitmap)
            assertTrue("NORMAL trim preserves pbrPreviewSourceRgba", afterNormal.hasPreviewSourceRgba)
            assertTrue("NORMAL trim preserves synthesizedPbrMaps", afterNormal.hasSynthesizedMaps)
            assertFalse("capturedBitmap must remain unrecycled", sampleBmp.isRecycled)

            // AGGRESSIVE trim also clears pbrPreviewSourceRgba and synthesizedPbrMaps while keeping capturedBitmap intact.
            trimEvents.value = ViewerHost.MemoryTrimEvent(sequence = 2L, tier = MemoryTrimTier.AGGRESSIVE)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                val snap = latestBuffers.get()
                snap != null && !snap.hasPreviewSourceRgba && !snap.hasSynthesizedMaps
            }
            val afterAggressive = requireNotNull(latestBuffers.get())
            assertTrue("AGGRESSIVE trim must preserve capturedBitmap", afterAggressive.hasCapturedBitmap)
            assertFalse("AGGRESSIVE trim must clear pbrPreviewSourceRgba", afterAggressive.hasPreviewSourceRgba)
            assertFalse("AGGRESSIVE trim must clear synthesizedPbrMaps", afterAggressive.hasSynthesizedMaps)
            assertFalse("AGGRESSIVE trim must clear pbrChannelBitmap", afterAggressive.hasChannelBitmap)
            assertFalse("capturedBitmap must remain unrecycled after AGGRESSIVE trim", sampleBmp.isRecycled)

            // Tapping a channel chip rebuilds preview buffers, then confirming clears them before full-res synthesis.
            composeRule.onNodeWithTag("camera_pbr_channel_normal").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                val snap = latestBuffers.get()
                snap != null &&
                    snap.hasPreviewSourceRgba &&
                    snap.hasSynthesizedMaps &&
                    snap.hasChannelBitmap &&
                    runCatching {
                        val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                        true
                    }.getOrDefault(false)
            }

            composeRule.onNodeWithTag("camera_capture_use_btn").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { capturedMaps != null }

            val duringConfirm = requireNotNull(buffersDuringFullResConfirm.get())
            assertFalse("pbrPreviewSourceRgba must be cleared before full-res synthesis", duringConfirm.hasPreviewSourceRgba)
            assertFalse("synthesizedPbrMaps must be cleared before full-res synthesis", duringConfirm.hasSynthesizedMaps)
            assertFalse("pbrChannelBitmap must be cleared before full-res synthesis", duringConfirm.hasChannelBitmap)
            assertEquals(512, capturedMaps?.size)
        } finally {
            if (!sampleBmp.isRecycled) sampleBmp.recycle()
        }
    }

    @Test
    fun `NORMAL trim during first synthesis retains captured scan and permits recovery`() {
        val sampleBmp = testSquareBitmap(32)
        val trimEvents = MutableStateFlow(ViewerHost.MemoryTrimEvent())
        val firstPreviewStarted = CountDownLatch(1)
        val allowFirstPreviewFinish = CountDownLatch(1)
        val latestBuffers = AtomicReference<PbrPreviewBufferSnapshot?>(null)
        val synthesisCalls = java.util.concurrent.atomic.AtomicInteger()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CameraTextureCaptureDialog(
                        mode = CameraCaptureMode.PBR_MATERIAL,
                        maxDimension = 32,
                        initialCapturedBitmap = sampleBmp,
                        memoryTrimEvents = trimEvents,
                        onPbrBufferStateChanged = { latestBuffers.set(it) },
                        onCaptured = { _, _ -> },
                        onPbrCaptured = { _, _ -> },
                        onDismiss = {},
                        pbrSynthesizer = { size, rgba, params ->
                            if (synthesisCalls.incrementAndGet() == 1) {
                                firstPreviewStarted.countDown()
                                assertTrue(allowFirstPreviewFinish.await(10L, TimeUnit.SECONDS))
                            }
                            PbrMaterialSynthesizer.synthesize(size, rgba, params)
                        },
                    )
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) { firstPreviewStarted.count == 0L }
            trimEvents.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.NORMAL)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }
            assertFalse(sampleBmp.isRecycled)
            assertTrue(requireNotNull(latestBuffers.get()).hasCapturedBitmap)
            assertFalse(requireNotNull(latestBuffers.get()).hasSynthesizedMaps)

            allowFirstPreviewFinish.countDown()
            val _ = composeRule.onNodeWithTag("camera_pbr_channel_normal").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                latestBuffers.get()?.hasSynthesizedMaps == true && latestBuffers.get()?.hasChannelBitmap == true
            }
            assertTrue(synthesisCalls.get() >= 2)
        } finally {
            allowFirstPreviewFinish.countDown()
            if (!sampleBmp.isRecycled) sampleBmp.recycle()
        }
    }
}
