package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PhototoolsCompositionAndCustomResolutionComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun phototoolsDrawerTogglesGuidesFrameMaskAndCustomResolutionControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var guideMode by mutableStateOf(CompositionGuideMode.OFF)
        var showMask by mutableStateOf(false)
        var resolution by mutableStateOf(SnapshotResolution.NATIVE)
        var customSize by mutableStateOf(CustomSnapshotSize(width = 1440, height = 1800, lockAspectRatio = true))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                    captureMode = PhototoolsCaptureMode.PHOTO,
                    selectedResolution = resolution,
                    onSelectResolution = { resolution = it },
                    compositionGuideMode = guideMode,
                    onSelectCompositionGuideMode = { guideMode = it },
                    showAspectFrameMask = showMask,
                    onToggleAspectFrameMask = { showMask = it },
                    customSnapshotSize = customSize,
                    onCustomSnapshotSizeChange = { customSize = it },
                )
            }
        }

        // Expand Format & Resolution and Composition Guides accordions
        val _ = composeRule.onNodeWithTag("phototools_accordion_capture_format").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("phototools_accordion_capture_guides").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Guide chips toggle state cleanly
        val _ = composeRule.onNodeWithTag("phototools_guide_off").performScrollTo().assertIsSelected()
        val _ = composeRule.onNodeWithTag("phototools_guide_rule_of_thirds").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(CompositionGuideMode.RULE_OF_THIRDS, guideMode)
        val _ = composeRule.onNodeWithTag("phototools_guide_rule_of_thirds").assertIsSelected()
        val _ = composeRule.onNodeWithTag("phototools_guide_off").assertIsNotSelected()

        val _ = composeRule.onNodeWithTag("phototools_guide_golden_ratio").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(CompositionGuideMode.GOLDEN_RATIO, guideMode)

        val _ = composeRule.onNodeWithTag("phototools_guide_center_crosshair").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(CompositionGuideMode.CENTER_CROSSHAIR, guideMode)

        // Frame Mask toggle chip flips state
        val _ = composeRule.onNodeWithTag("phototools_frame_mask_chip").performScrollTo().assertIsNotSelected().performClick()
        composeRule.waitForIdle()
        assertTrue(showMask)
        val _ = composeRule.onNodeWithTag("phototools_frame_mask_chip").assertIsSelected()

        // Custom dimension strip is hidden until Custom resolution is selected
        composeRule.onNodeWithTag("phototools_custom_dimensions_row").assertDoesNotExist()

        // Selecting Custom reveals Width, Height, 48dp Lock Aspect, and 48dp Swap Orientation controls
        val _ = composeRule.onNodeWithTag("phototools_res_custom").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(SnapshotResolution.CUSTOM, resolution)
        val _ = composeRule.onNodeWithTag("phototools_custom_dimensions_row").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_custom_lock_aspect")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertFalse(customSize.lockAspectRatio)

        val _ = composeRule.onNodeWithTag("phototools_custom_swap_orientation")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1800, customSize.width)
        assertEquals(1440, customSize.height)
    }

    @Test
    fun phototoolsCompositionOverlayRendersOnlyWhenVisibleAndActive() {
        var visible by mutableStateOf(true)
        var guideMode by mutableStateOf(CompositionGuideMode.OFF)
        var showMask by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(360.dp, 640.dp)) {
                    PhototoolsCompositionOverlay(
                        visible = visible,
                        guideMode = guideMode,
                        showAspectFrameMask = showMask,
                        resolution = SnapshotResolution.PORTRAIT_4_5,
                        customSnapshotSize = CustomSnapshotSize(),
                        deviceTier = DeviceTier.STANDARD,
                    )
                }
            }
        }

        // Hidden when both guideMode == OFF and showAspectFrameMask == false
        composeRule.onNodeWithTag("world_phototools_composition_overlay").assertDoesNotExist()

        // Visible when Rule of Thirds enabled
        guideMode = CompositionGuideMode.RULE_OF_THIRDS
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_phototools_composition_overlay").assertIsDisplayed()

        // Hidden during 360 capture (visible = false)
        visible = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_phototools_composition_overlay").assertDoesNotExist()

        // Visible when Frame Mask alone is enabled
        visible = true
        guideMode = CompositionGuideMode.OFF
        showMask = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_phototools_composition_overlay").assertIsDisplayed()
    }

    @Test
    fun snapshotPreviewSheetCustomEditsUpdateDimensionsAndInvalidateUploadQuote() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        var resolution by mutableStateOf(SnapshotResolution.CUSTOM)
        var customSize by mutableStateOf(CustomSnapshotSize(width = 1440, height = 1800, lockAspectRatio = true))
        var is360 by mutableStateOf(false)

        val stubQuote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "snapshot",
            assetTypeCode = 0,
            invTypeCode = 15,
            folderId = UUID.randomUUID(),
            name = "Test",
            description = "",
            nextOwnerMask = 581632,
            uploaderUrl = "https://sim.example/upload",
            uploadPrice = 10,
            state = "upload",
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(
                        LocalSnapshotUploadQuoteProvider provides { _, _ -> stubQuote },
                    ) {
                        SnapshotPreviewSheet(
                            host = host,
                            rawBitmap = bitmap,
                            selectedFormat = SnapshotFormat.JPEG,
                            selectedResolution = resolution,
                            customSnapshotSize = customSize,
                            onCustomSnapshotSizeChange = { customSize = it },
                            hideHudBeforeCapture = false,
                            retaking = false,
                            onSelectFormat = {},
                            onSelectResolution = { resolution = it },
                            onHideHudBeforeCaptureChange = {},
                            onRetake = {},
                            onDismiss = {},
                            is360Panorama = is360,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Initial caption reflects 1440 x 1800 custom size
            val _ = composeRule.onNodeWithTag("snapshot_preview_resolution_caption")
                .assertTextContains("1440 × 1800", substring = true)

            // Step 1: request quote -> fee shows L$10
            val _ = composeRule.onNodeWithTag("snapshot_preview_upload_action").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("snapshot_preview_fee")
                        .assertTextContains("L$10", substring = true)
                    true
                }.getOrDefault(false)
            }

            // Editing width with aspect-ratio lock commits on IME Done, updates height proportionally, and invalidates quote
            val widthField = composeRule.onNodeWithTag("snapshot_preview_custom_width").performScrollTo()
            widthField.performTextReplacement("800")
            widthField.performImeAction()
            composeRule.waitForIdle()
            assertEquals(800, customSize.width)
            assertEquals(1000, customSize.height)
            val _ = composeRule.onNodeWithTag("snapshot_preview_resolution_caption")
                .performScrollTo()
                .assertTextContains("800 × 1000", substring = true)
            val _ = composeRule.onNodeWithTag("snapshot_preview_fee")
                .performScrollTo()
                .assertTextContains("Quote on upload", substring = true)

            // Re-quote, then toggle aspect-lock -> invalidates quote again
            val _ = composeRule.onNodeWithTag("snapshot_preview_upload_action").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("snapshot_preview_fee")
                        .assertTextContains("L$10", substring = true)
                    true
                }.getOrDefault(false)
            }
            val _ = composeRule.onNodeWithTag("snapshot_preview_custom_lock_aspect").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertFalse(customSize.lockAspectRatio)
            val _ = composeRule.onNodeWithTag("snapshot_preview_fee")
                .performScrollTo()
                .assertTextContains("Quote on upload", substring = true)

            // 360 panorama mode hides custom dimension inputs and locks to native panorama dimensions
            is360 = true
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("snapshot_preview_custom_dimensions_row").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("snapshot_preview_resolution_caption")
                .performScrollTo()
                .assertTextContains("320 × 180", substring = true)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    @Test
    fun videoModeShowsAspectFrameMaskToggleAndUpdatesCompositionOverlayForVideoPresets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var captureMode by mutableStateOf(PhototoolsCaptureMode.PHOTO)
        var guideMode by mutableStateOf(CompositionGuideMode.RULE_OF_THIRDS)
        var showMask by mutableStateOf(false)
        var videoResolution by mutableStateOf(VideoResolution.FHD_1080P)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    PhototoolsCompositionOverlay(
                        visible = true,
                        guideMode = guideMode,
                        showAspectFrameMask = showMask,
                        resolution = SnapshotResolution.NATIVE,
                        customSnapshotSize = CustomSnapshotSize(),
                        deviceTier = DeviceTier.STANDARD,
                        captureMode = captureMode,
                        videoResolution = videoResolution,
                    )
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = null,
                        captureMode = captureMode,
                        onSelectCaptureMode = { captureMode = it },
                        videoRecordingSupported = true,
                        selectedVideoResolution = videoResolution,
                        onSelectVideoResolution = { videoResolution = it },
                        compositionGuideMode = guideMode,
                        onSelectCompositionGuideMode = { guideMode = it },
                        showAspectFrameMask = showMask,
                        onToggleAspectFrameMask = { showMask = it },
                    )
                }
            }
        }

        // Switch to VIDEO mode
        val _ = composeRule.onNodeWithTag("phototools_mode_video").performClick()
        composeRule.waitForIdle()
        assertEquals(PhototoolsCaptureMode.VIDEO, captureMode)

        // Expand Composition Guides and Video & Replay accordions
        val _ = composeRule.onNodeWithTag("phototools_accordion_capture_guides").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("phototools_accordion_capture_video").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Aspect frame mask toggle and composition guides are visible in VIDEO mode
        val _ = composeRule.onNodeWithTag("phototools_frame_mask_chip")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(showMask)
        val _ = composeRule.onNodeWithTag("phototools_frame_mask_chip").assertIsSelected()
        val _ = composeRule.onNodeWithTag("world_phototools_composition_overlay").assertIsDisplayed()

        // Switch between 16:9, 1:1, 4:5, and 9:16 video presets and verify overlay crop rect updates
        val presets = listOf(
            VideoResolution.FHD_1080P,
            VideoResolution.SQUARE_1088,
            VideoResolution.PORTRAIT_4_5_1088,
            VideoResolution.VERTICAL_9_16_1008,
        )
        for (preset in presets) {
            val _ = composeRule.onNodeWithTag("phototools_video_res_${preset.key}")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(preset, videoResolution)
            val _ = composeRule.onNodeWithTag("world_phototools_composition_overlay").assertIsDisplayed()
        }

        // Verify exact crop geometry computed for 16:9, 1:1, 4:5, and 9:16 in VIDEO mode on a 1080x1920 viewport
        val crop16x9 = computeCompositionOverlayCropRect(
            canvasWidth = 1080,
            canvasHeight = 1920,
            captureMode = PhototoolsCaptureMode.VIDEO,
            snapshotResolution = SnapshotResolution.NATIVE,
            customSnapshotSize = CustomSnapshotSize(),
            videoResolution = VideoResolution.FHD_1080P,
            deviceTier = DeviceTier.STANDARD,
        )
        val crop1x1 = computeCompositionOverlayCropRect(
            canvasWidth = 1080,
            canvasHeight = 1920,
            captureMode = PhototoolsCaptureMode.VIDEO,
            snapshotResolution = SnapshotResolution.NATIVE,
            customSnapshotSize = CustomSnapshotSize(),
            videoResolution = VideoResolution.SQUARE_1088,
            deviceTier = DeviceTier.STANDARD,
        )
        val crop4x5 = computeCompositionOverlayCropRect(
            canvasWidth = 1080,
            canvasHeight = 1920,
            captureMode = PhototoolsCaptureMode.VIDEO,
            snapshotResolution = SnapshotResolution.NATIVE,
            customSnapshotSize = CustomSnapshotSize(),
            videoResolution = VideoResolution.PORTRAIT_4_5_1088,
            deviceTier = DeviceTier.STANDARD,
        )
        val crop9x16 = computeCompositionOverlayCropRect(
            canvasWidth = 1080,
            canvasHeight = 1920,
            captureMode = PhototoolsCaptureMode.VIDEO,
            snapshotResolution = SnapshotResolution.NATIVE,
            customSnapshotSize = CustomSnapshotSize(),
            videoResolution = VideoResolution.VERTICAL_9_16_1008,
            deviceTier = DeviceTier.STANDARD,
        )

        assertTrue("16:9 crop must be wider than tall", crop16x9.width > crop16x9.height)
        assertEquals("1:1 crop must be square", crop1x1.width, crop1x1.height)
        assertEquals("4:5 crop must match 4:5 ratio", 4f / 5f, crop4x5.width.toFloat() / crop4x5.height.toFloat(), 0.01f)
        assertEquals("9:16 crop must match 9:16 ratio", 9f / 16f, crop9x16.width.toFloat() / crop9x16.height.toFloat(), 0.01f)
    }

    @Test
    fun customSnapshotDimensionsRowDefersClampingUntilImeDoneOrFocusLoss() {
        var customSize by mutableStateOf(CustomSnapshotSize(width = 1920, height = 1080, lockAspectRatio = true))
        val emissions = mutableListOf<CustomSnapshotSize>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CustomSnapshotDimensionsRow(
                    customSize = customSize,
                    deviceTier = DeviceTier.STANDARD,
                    enabled = true,
                    onCustomSizeChange = { next ->
                        emissions += next
                        customSize = next
                    },
                    testTagPrefix = "test_dims",
                )
            }
        }
        composeRule.waitForIdle()

        val widthField = composeRule.onNodeWithTag("test_dims_custom_width")
        val heightField = composeRule.onNodeWithTag("test_dims_custom_height")

        fun editableText(tag: String): String = composeRule.onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config[SemanticsProperties.EditableText]
            .text

        // Clearing width, typing leading "0", and typing partial digits must not snap or emit mid-edit.
        val _ = widthField.performClick()
        widthField.performTextClearance()
        composeRule.waitForIdle()
        assertEquals("", editableText("test_dims_custom_width"))
        assertTrue(emissions.isEmpty())

        widthField.performTextInput("0")
        composeRule.waitForIdle()
        assertEquals("0", editableText("test_dims_custom_width"))
        assertTrue(emissions.isEmpty())

        widthField.performTextInput("800")
        composeRule.waitForIdle()
        assertEquals("0800", editableText("test_dims_custom_width"))
        assertTrue(emissions.isEmpty())

        // External customSize update must not overwrite the focused width draft, while syncing unfocused height.
        composeRule.runOnUiThread {
            customSize = CustomSnapshotSize(width = 1280, height = 720, lockAspectRatio = true)
        }
        composeRule.waitForIdle()
        assertEquals("0800", editableText("test_dims_custom_width"))
        assertEquals("720", editableText("test_dims_custom_height"))

        // Pressing IME Done commits and normalizes the entered width.
        widthField.performImeAction()
        composeRule.waitForIdle()
        assertEquals(1, emissions.size)
        assertEquals(800, customSize.width)
        assertEquals("800", editableText("test_dims_custom_width"))

        // Typing "0" stays "0" while focused, then clamps to MIN_CUSTOM_DIMENSION_PX on focus loss.
        widthField.performTextClearance()
        widthField.performTextInput("0")
        composeRule.waitForIdle()
        assertEquals("0", editableText("test_dims_custom_width"))
        assertEquals(1, emissions.size)

        val _ = heightField.performClick()
        composeRule.waitForIdle()
        assertEquals(2, emissions.size)
        assertEquals(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, customSize.width)
        assertEquals(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX.toString(), editableText("test_dims_custom_width"))

        // Clearing height while focused keeps "" until focus loss, then reverts to the clamped height.
        val expectedHeight = customSize.height
        heightField.performTextClearance()
        composeRule.waitForIdle()
        assertEquals("", editableText("test_dims_custom_height"))
        assertEquals(2, emissions.size)

        val _ = widthField.performClick()
        composeRule.waitForIdle()
        assertEquals(2, emissions.size)
        assertEquals(expectedHeight.toString(), editableText("test_dims_custom_height"))
    }
}
