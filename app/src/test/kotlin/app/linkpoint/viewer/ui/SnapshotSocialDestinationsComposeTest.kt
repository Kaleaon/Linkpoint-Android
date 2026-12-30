package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.ProfileFeedUploadResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SnapshotSocialDestinationsComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun switchingDestinationsPreservesPreviewAndFramingMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SnapshotPreviewSheet(
                        host = app.host,
                        rawBitmap = bitmap,
                        selectedFormat = SnapshotFormat.PNG,
                        selectedResolution = SnapshotResolution.SQUARE_1080,
                        hideHudBeforeCapture = false,
                        retaking = false,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onHideHudBeforeCaptureChange = {},
                        onRetake = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Switch framing mode to Fit
            val _ = composeRule.onNodeWithTag("snapshot_preview_frame_fit").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_frame_fit").assertIsSelected()

            // Switch across all 4 destinations
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_profile_feed").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_profile_feed_section").performScrollTo().assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_postcard").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_postcard_section").performScrollTo().assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_inventory").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_upload_action").performScrollTo().assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_device").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_save_device").performScrollTo().assertIsDisplayed()

            // Preview image and Fit framing selection remain intact
            val _ = composeRule.onNodeWithTag("snapshot_preview_image").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_frame_fit").performScrollTo().assertIsSelected()
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun disconnectedSessionDisablesSocialDestinationsWhileKeepingDeviceAvailable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(240, 160, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SnapshotPreviewSheet(
                        host = app.host,
                        rawBitmap = bitmap,
                        selectedFormat = SnapshotFormat.PNG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        hideHudBeforeCapture = false,
                        retaking = false,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onHideHudBeforeCaptureChange = {},
                        onRetake = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Device save & share remain enabled
            val _ = composeRule.onNodeWithTag("snapshot_preview_save_device").performScrollTo().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("snapshot_preview_share").performScrollTo().assertIsEnabled()

            // Profile Feed shows unavailable notice and disables submit
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_profile_feed").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_profile_unavailable").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_post_profile").performScrollTo().assertIsNotEnabled()

            // Postcard shows unavailable notice and disables submit
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_postcard").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_postcard_unavailable").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_send_postcard").performScrollTo().assertIsNotEnabled()
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun profileFeedPostsPngWithCaptionAndLocationPreference() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 200, Bitmap.Config.ARGB_8888)
        var capturedBytes: ByteArray? = null
        var capturedCaption: String? = null
        var capturedIncludeLocation: Boolean? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(
                        LocalSnapshotProfileFeedUploader provides { pngBytes, caption, includeLocation ->
                            capturedBytes = pngBytes
                            capturedCaption = caption
                            capturedIncludeLocation = includeLocation
                            ProfileFeedUploadResult(publishedUrl = "https://my.secondlife.com/posts/99")
                        },
                    ) {
                        SnapshotPreviewSheet(
                            host = app.host,
                            rawBitmap = bitmap,
                            selectedFormat = SnapshotFormat.PNG,
                            selectedResolution = SnapshotResolution.NATIVE,
                            hideHudBeforeCapture = false,
                            retaking = false,
                            onSelectFormat = {},
                            onSelectResolution = {},
                            onHideHudBeforeCaptureChange = {},
                            onRetake = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_profile_feed").performScrollTo().performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_fee")
                .performScrollTo()
                .assertTextContains("Free", substring = true)

            composeRule.onNodeWithTag("snapshot_preview_profile_caption")
                .performScrollTo()
                .performTextReplacement("Golden hour at Ahern")
            composeRule.waitForIdle()

            // Toggle location switch off (defaults to true)
            val _ = composeRule.onNodeWithTag("snapshot_preview_profile_include_location")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_post_profile")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                capturedBytes != null
            }

            val bytes = requireNotNull(capturedBytes)
            assertTrue("Expected PNG header bytes", bytes.size > 8)
            assertEquals(0x89.toByte(), bytes[0])
            assertEquals(0x50.toByte(), bytes[1])
            assertEquals(0x4E.toByte(), bytes[2])
            assertEquals(0x47.toByte(), bytes[3])
            assertEquals("Golden hour at Ahern", capturedCaption)
            assertEquals(false, capturedIncludeLocation)

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("snapshot_preview_status").performScrollTo().assertIsDisplayed()
                    val _ = composeRule.onNodeWithText("Posted snapshot to your Profile Feed.", substring = true)
                        .assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun postcardValidatesEmailAndSendsJpegPayload() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 200, Bitmap.Config.ARGB_8888)
        var sendCalls = 0
        var capturedJpeg: ByteArray? = null
        var capturedTo: String? = null
        var capturedSender: String? = null
        var capturedSubject: String? = null
        var capturedMessage: String? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(
                        LocalSnapshotPostcardSender provides { jpegBytes, toEmail, senderName, subject, message ->
                            sendCalls++
                            capturedJpeg = jpegBytes
                            capturedTo = toEmail
                            capturedSender = senderName
                            capturedSubject = subject
                            capturedMessage = message
                        },
                    ) {
                        SnapshotPreviewSheet(
                            host = app.host,
                            rawBitmap = bitmap,
                            selectedFormat = SnapshotFormat.PNG,
                            selectedResolution = SnapshotResolution.NATIVE,
                            hideHudBeforeCapture = false,
                            retaking = false,
                            onSelectFormat = {},
                            onSelectResolution = {},
                            onHideHudBeforeCaptureChange = {},
                            onRetake = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_postcard").performScrollTo().performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_fee")
                .performScrollTo()
                .assertTextContains("Free", substring = true)

            // Invalid email blocks submission
            composeRule.onNodeWithTag("snapshot_preview_postcard_to")
                .performScrollTo()
                .performTextReplacement("not-an-email")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_send_postcard")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(0, sendCalls)

            // Valid email + fields sends JPEG postcard
            composeRule.onNodeWithTag("snapshot_preview_postcard_to")
                .performScrollTo()
                .performTextReplacement("friend@example.com")
            composeRule.onNodeWithTag("snapshot_preview_postcard_sender")
                .performScrollTo()
                .performTextReplacement("Alex Resident")
            composeRule.onNodeWithTag("snapshot_preview_postcard_subject")
                .performScrollTo()
                .performTextReplacement("Greetings from Ahern")
            composeRule.onNodeWithTag("snapshot_preview_postcard_message")
                .performScrollTo()
                .performTextReplacement("Wish you were here!")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_send_postcard")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                sendCalls == 1
            }

            val bytes = requireNotNull(capturedJpeg)
            assertTrue("Expected JPEG SOI header", bytes.size > 4)
            assertEquals(0xFF.toByte(), bytes[0])
            assertEquals(0xD8.toByte(), bytes[1])
            assertEquals("friend@example.com", capturedTo)
            assertEquals("Alex Resident", capturedSender)
            assertEquals("Greetings from Ahern", capturedSubject)
            assertEquals("Wish you were here!", capturedMessage)
            assertFalse(bytes.isEmpty())

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("snapshot_preview_status").performScrollTo().assertIsDisplayed()
                    val _ = composeRule.onNodeWithText("Postcard sent.", substring = true)
                        .assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
        } finally {
            bitmap.recycle()
        }
    }
}
