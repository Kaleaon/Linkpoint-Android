package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Offline Robolectric Compose UI tests verifying:
 * 1. `AssetUploadScreen` exposes `Capture Camera` under the Image tab and `Record Mic` under the
 *    Sound tab with accessible `>= 48.dp` touch targets.
 * 2. Promoting a session Local Texture pre-fills `AssetUploadScreen` and displays the promotion banner.
 * 3. `LocalTexturePickerSheet` displays zero-permission Photo Picker, on-demand Capture Camera, and
 *    active session Local Texture entries with Apply, Upload Texture, and Remove controls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class CameraMicLocalTextureComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun uploadStudioShowsCaptureCameraAndRecordMicButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AssetUploadScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // Switch to Image tab -> Capture Camera button appears alongside Photo Picker & Files
        composeRule.onNodeWithTag("upload_kind_image").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("upload_capture_camera_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("upload_pick_photo_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Switch to Sound tab -> Record Mic button appears alongside File Picker
        composeRule.onNodeWithTag("upload_kind_sound").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("upload_record_mic_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("upload_pick_file_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun uploadStudioPreFillsLocalTexturePromotionBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val pngBytes = LocalTextureBitmapHelper.encodeBitmapToPngBytes(
            android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888),
        )
        val (entry, _) = host.session.localTextures.register(
            displayName = "Mossy Stone",
            width = 16,
            height = 16,
            rgbaBottomUp = ByteArray(16 * 16 * 4) { 0x55 },
            hasAlpha = false,
            pngBytes = pngBytes,
        )
        try {
            host.promoteLocalTextureToUpload(entry.id)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AssetUploadScreen(host = host)
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("upload_local_texture_promoted_banner").assertIsDisplayed()
        } finally {
            host.clearAllLocalTextures()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun localTexturePickerSheetRendersActionsAndHandlesApplyAndUpload() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val pngBytes = LocalTextureBitmapHelper.encodeBitmapToPngBytes(
            android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888),
        )
        val (entry, _) = host.session.localTextures.register(
            displayName = "Wood Plank",
            width = 16,
            height = 16,
            rgbaBottomUp = ByteArray(16 * 16 * 4) { 0x77 },
            hasAlpha = false,
            pngBytes = pngBytes,
        )
        var appliedEntry: LocalTextureEntry? = null
        var promotedId: UUID? = null
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTexturePickerSheet(
                        host = host,
                        onApplyLocalTexture = { appliedEntry = it },
                        onPromoteToUpload = { promotedId = it },
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("local_texture_pick_photo_btn")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("local_texture_capture_camera_btn")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

            composeRule.onNodeWithTag("local_texture_apply_btn").performClick()
            composeRule.waitForIdle()
            assertEquals(entry.id, appliedEntry?.id)

            composeRule.onNodeWithTag("local_texture_upload_btn").performClick()
            composeRule.waitForIdle()
            assertEquals(entry.id, promotedId)
        } finally {
            host.clearAllLocalTextures()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun localTexturePickerSheetCompactWidthStandardDensityKeepsMetadataReadableAndUnclipped() {
        assertLocalTexturePickerCompactLayout(
            layout = LayoutPacks.byKey("terminal"),
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun localTexturePickerSheetCompactWidthComfortableDensityKeepsMetadataReadableAndUnclipped() {
        assertLocalTexturePickerCompactLayout(
            layout = LayoutPacks.byKey("swiss"),
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun localTexturePickerSheetCompactWidthSpineDecoratedPackKeepsMetadataReadableAndUnclipped() {
        assertLocalTexturePickerCompactLayout(
            layout = LayoutPacks.byKey("lcars"),
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun cameraTextureCaptureDialogCompactWidthEnlargedFontScaleKeepsControlsUnclipped() {
        assertCameraCapturePreviewCompactLayout(
            layout = LayoutPacks.DEFAULT,
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun cameraTextureCaptureDialogSpineDecoratedPackKeepsControlsUnclipped() {
        assertCameraCapturePreviewCompactLayout(
            layout = LayoutPacks.byKey("lcars"),
            fontScale = 1.5f,
        )
    }

    private fun assertLocalTexturePickerCompactLayout(
        layout: LayoutPack,
        fontScale: Float,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val longName = "Victorian_Cobblestone_Diffuse_4096x4096_Final"
        val pngBytes = LocalTextureBitmapHelper.encodeBitmapToPngBytes(
            Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888),
        )
        val (entry, _) = host.session.localTextures.register(
            displayName = longName,
            width = 16,
            height = 16,
            rgbaBottomUp = ByteArray(16 * 16 * 4) { 0x66 },
            hasAlpha = false,
            pngBytes = pngBytes,
        )
        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                        LocalTexturePickerSheet(
                            host = host,
                            onApplyLocalTexture = {},
                            onPromoteToUpload = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val sheetBounds = composeRule.onNodeWithTag("local_texture_picker_sheet").getBoundsInRoot()
            val pickBtn = composeRule.onNodeWithTag("local_texture_pick_photo_btn")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val captureBtn = composeRule.onNodeWithTag("local_texture_capture_camera_btn")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

            val pickBounds = pickBtn.getUnclippedBoundsInRoot()
            val captureBounds = captureBtn.getUnclippedBoundsInRoot()
            assertTrue(
                "Pick Photo should stay within sheet bounds (${layout.key}): $pickBounds vs $sheetBounds",
                pickBounds.left >= sheetBounds.left - 0.5.dp && pickBounds.right <= sheetBounds.right + 0.5.dp,
            )
            assertTrue(
                "Capture Camera should stay within sheet bounds (${layout.key}): $captureBounds vs $sheetBounds",
                captureBounds.left >= sheetBounds.left - 0.5.dp && captureBounds.right <= sheetBounds.right + 0.5.dp,
            )

            val entryBounds = composeRule.onNodeWithTag("local_texture_entry_${entry.id}")
                .assertIsDisplayed()
                .getBoundsInRoot()
            val nameBounds = composeRule.onNodeWithText(longName)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Metadata filename column should be at least 200dp wide (${layout.key}), got ${nameBounds.width}",
                nameBounds.width >= 200.dp,
            )
            val badgeBounds = composeRule.onNodeWithText("Local Preview", substring = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Badge text should stay within entry card bounds (${layout.key}): $badgeBounds vs $entryBounds",
                badgeBounds.left >= entryBounds.left - 0.5.dp && badgeBounds.right <= entryBounds.right + 0.5.dp,
            )

            val applyBtn = composeRule.onNodeWithTag("local_texture_apply_btn")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val uploadBtn = composeRule.onNodeWithTag("local_texture_upload_btn")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val removeBtn = composeRule.onNodeWithTag("local_texture_remove_btn")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)

            val applyBounds = applyBtn.getUnclippedBoundsInRoot()
            val uploadBounds = uploadBtn.getUnclippedBoundsInRoot()
            val removeBounds = removeBtn.getUnclippedBoundsInRoot()
            assertTrue(
                "Apply button should be placed on tier 2 below metadata (${layout.key}): $applyBounds vs $nameBounds",
                applyBounds.top >= nameBounds.bottom,
            )
            for ((label, bounds) in listOf(
                "Apply" to applyBounds,
                "Upload Texture" to uploadBounds,
                "Remove" to removeBounds,
            )) {
                assertTrue(
                    "$label should stay within entry card bounds (${layout.key}): $bounds vs $entryBounds",
                    bounds.left >= entryBounds.left - 0.5.dp && bounds.right <= entryBounds.right + 0.5.dp,
                )
            }
        } finally {
            host.clearAllLocalTextures()
        }
    }

    private fun assertCameraCapturePreviewCompactLayout(
        layout: LayoutPack,
        fontScale: Float,
    ) {
        val sampleBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                        CameraTextureCaptureDialog(
                            onCaptured = { _, _ -> },
                            onDismiss = {},
                            initialCapturedBitmap = sampleBitmap,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val dialogBounds = composeRule.onNodeWithTag("camera_capture_dialog")
                .assertIsDisplayed()
                .getBoundsInRoot()
            val tileToggle = composeRule.onNodeWithTag("camera_capture_tile_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val retakeBtn = composeRule.onNodeWithTag("camera_capture_retake_btn")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

            val tileBounds = tileToggle.getUnclippedBoundsInRoot()
            val retakeBounds = retakeBtn.getUnclippedBoundsInRoot()
            assertTrue(
                "2x2 Tile Preview chip should stay within dialog bounds (${layout.key}): $tileBounds vs $dialogBounds",
                tileBounds.left >= dialogBounds.left - 0.5.dp && tileBounds.right <= dialogBounds.right + 0.5.dp,
            )
            assertTrue(
                "Retake button should stay within dialog bounds (${layout.key}): $retakeBounds vs $dialogBounds",
                retakeBounds.left >= dialogBounds.left - 0.5.dp && retakeBounds.right <= dialogBounds.right + 0.5.dp,
            )

            tileToggle.performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("camera_capture_tile_grid").assertIsDisplayed()
        } finally {
            if (!sampleBitmap.isRecycled) sampleBitmap.recycle()
        }
    }
}
