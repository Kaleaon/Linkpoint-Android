package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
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
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    composeRule.onNodeWithTag("local_texture_thumb_${entry.id}").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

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
}
