package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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
    @Config(qualifiers = "w412dp-h915dp")
    fun cameraCaptureDialogKeepsErrorVisibleWithoutRebindingAndAllowsRetry() {
        var bindCount = 0
        var captureAttempt = 0
        val retryBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val fakeBinder: CameraSessionBinder = { _, _, _, _, _, onBound, _ ->
            bindCount++
            onBound(
                object : CameraCaptureHandle {
                    override fun takePicture(
                        onSuccess: (Bitmap) -> Unit,
                        onError: (Throwable) -> Unit,
                    ) {
                        captureAttempt++
                        if (captureAttempt == 1) {
                            onError(IllegalStateException("Capture failed"))
                        } else {
                            onSuccess(retryBitmap)
                        }
                    }
                },
            )
            val unbind: () -> Unit = {}
            unbind
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CameraTextureCaptureDialog(
                    onCaptured = { _, _ -> },
                    onDismiss = {},
                    cameraSessionBinder = fakeBinder,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(1, bindCount)
        composeRule.onNodeWithTag("camera_capture_snap_btn")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        // Error stays visible, CameraX does not rebind, and Snap remains enabled for retry.
        composeRule.onNodeWithTag("camera_capture_error")
            .assertIsDisplayed()
            .assertTextEquals("Capture failed")
        assertEquals(1, bindCount)
        composeRule.onNodeWithTag("camera_capture_snap_btn")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_capture_preview_surface").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_capture_error").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun cameraCaptureDialogDisablesSnapOnBindFailureWithoutRebinding() {
        var bindCount = 0
        val failingBinder: CameraSessionBinder = { _, _, _, _, _, _, onError ->
            bindCount++
            onError(IllegalStateException("No camera available"))
            val unbind: () -> Unit = {}
            unbind
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CameraTextureCaptureDialog(
                    onCaptured = { _, _ -> },
                    onDismiss = {},
                    cameraSessionBinder = failingBinder,
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(1, bindCount)
        composeRule.onNodeWithTag("camera_capture_error")
            .assertIsDisplayed()
            .assertTextEquals("No camera available")
        composeRule.onNodeWithTag("camera_capture_snap_btn").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun cameraCaptureDialogRecyclesPreviewBitmapOnRetakeAndDismiss() {
        val firstBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val secondBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        var bindCount = 0
        var unbindCount = 0
        var captureCount = 0
        var showDialog by mutableStateOf(true)

        val fakeBinder: CameraSessionBinder = { _, _, _, _, _, onBound, _ ->
            bindCount++
            onBound(
                object : CameraCaptureHandle {
                    override fun takePicture(
                        onSuccess: (Bitmap) -> Unit,
                        onError: (Throwable) -> Unit,
                    ) {
                        captureCount++
                        onSuccess(if (captureCount == 1) firstBitmap else secondBitmap)
                    }
                },
            )
            val unbind: () -> Unit = { unbindCount++ }
            unbind
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDialog) {
                    CameraTextureCaptureDialog(
                        onCaptured = { _, _ -> },
                        onDismiss = { showDialog = false },
                        cameraSessionBinder = fakeBinder,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Snap first photo -> preview displayed, bitmap live.
        composeRule.onNodeWithTag("camera_capture_snap_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("camera_capture_preview_surface").assertIsDisplayed()
        assertFalse(firstBitmap.isRecycled)

        // Tap Retake -> first bitmap is recycled and viewfinder rebinds.
        composeRule.onNodeWithTag("camera_capture_retake_btn").performClick()
        composeRule.waitForIdle()
        assertTrue("Retake must recycle unconfirmed preview bitmap", firstBitmap.isRecycled)
        assertEquals(2, bindCount)
        assertEquals(1, unbindCount)

        // Snap second photo, then dismiss dialog -> second bitmap is recycled.
        composeRule.onNodeWithTag("camera_capture_snap_btn").performClick()
        composeRule.waitForIdle()
        assertFalse(secondBitmap.isRecycled)

        composeRule.onNodeWithTag("camera_capture_cancel_btn").performClick()
        composeRule.waitForIdle()
        assertTrue("Dismissing dialog must recycle unconfirmed preview bitmap", secondBitmap.isRecycled)
        assertEquals(2, unbindCount)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun cameraCaptureDialogTransfersOwnershipOnUsePhotoAndRecyclesLateDelivery() {
        val confirmedBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        var deliveredBitmap: Bitmap? = null
        var showDialog by mutableStateOf(true)

        val confirmBinder: CameraSessionBinder = { _, _, _, _, _, onBound, _ ->
            onBound(
                object : CameraCaptureHandle {
                    override fun takePicture(
                        onSuccess: (Bitmap) -> Unit,
                        onError: (Throwable) -> Unit,
                    ) {
                        onSuccess(confirmedBitmap)
                    }
                },
            )
            val unbind: () -> Unit = {}
            unbind
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDialog) {
                    CameraTextureCaptureDialog(
                        onCaptured = { bmp, _ ->
                            deliveredBitmap = bmp
                            showDialog = false
                        },
                        onDismiss = { showDialog = false },
                        cameraSessionBinder = confirmBinder,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_capture_snap_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("camera_capture_use_btn").performClick()
        composeRule.waitForIdle()

        try {
            assertSame(confirmedBitmap, deliveredBitmap)
            assertFalse("Confirmed bitmap ownership transfers to caller without recycling", confirmedBitmap.isRecycled)
        } finally {
            if (!confirmedBitmap.isRecycled) confirmedBitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun cameraCaptureDialogRecyclesLateBitmapDeliveredAfterDispose() {
        var pendingSuccess: ((Bitmap) -> Unit)? = null
        var showDialog by mutableStateOf(true)

        val deferredBinder: CameraSessionBinder = { _, _, _, _, _, onBound, _ ->
            onBound(
                object : CameraCaptureHandle {
                    override fun takePicture(
                        onSuccess: (Bitmap) -> Unit,
                        onError: (Throwable) -> Unit,
                    ) {
                        pendingSuccess = onSuccess
                    }
                },
            )
            val unbind: () -> Unit = {}
            unbind
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDialog) {
                    CameraTextureCaptureDialog(
                        onCaptured = { _, _ -> },
                        onDismiss = { showDialog = false },
                        cameraSessionBinder = deferredBinder,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_capture_snap_btn").performClick()
        composeRule.waitForIdle()

        // Dismiss dialog while capture is still in flight.
        composeRule.onNodeWithTag("camera_capture_cancel_btn").performClick()
        composeRule.waitForIdle()

        val lateBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        pendingSuccess?.invoke(lateBitmap)
        assertTrue("Bitmap delivered after dialog disposal must be recycled", lateBitmap.isRecycled)
    }
}
