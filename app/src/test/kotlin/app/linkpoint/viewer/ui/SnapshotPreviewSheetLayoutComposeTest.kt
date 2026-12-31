package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SnapshotPreviewSheetLayoutComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wideTabletRendersTwoColumnStudioLayoutWithPreviewBesideControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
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

            // Two-column studio row and both panes render on >= 840dp tablets.
            val _ = composeRule.onNodeWithTag("snapshot_preview_two_column_row").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_preview_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_controls_pane").assertIsDisplayed()

            // Preview image and destination chips are both visible above the fold without scrolling.
            val _ = composeRule.onNodeWithTag("snapshot_preview_image").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_destination_row").assertIsDisplayed()

            val imageBounds = composeRule.onNodeWithTag("snapshot_preview_image").getUnclippedBoundsInRoot()
            val destBounds = composeRule.onNodeWithTag("snapshot_preview_destination_row").getUnclippedBoundsInRoot()
            assertTrue(
                "Expected preview image (${imageBounds.left}..${imageBounds.right}) to sit to the left of destination row (${destBounds.left}..${destBounds.right})",
                imageBounds.right <= destBounds.left,
            )

            // Switching destinations keeps the preview image visible in the left pane.
            val _ = composeRule.onNodeWithTag("snapshot_preview_dest_profile_feed").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("snapshot_preview_profile_feed_section").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_image").assertIsDisplayed()
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun narrowPhoneFallsBackToSingleColumnVerticalLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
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

            // Single-column fallback omits the two-column row and stacks preview above destinations.
            composeRule.onNodeWithTag("snapshot_preview_two_column_row").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("snapshot_preview_image").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_destination_row").assertIsDisplayed()

            val imageBounds = composeRule.onNodeWithTag("snapshot_preview_image").getUnclippedBoundsInRoot()
            val destBounds = composeRule.onNodeWithTag("snapshot_preview_destination_row").getUnclippedBoundsInRoot()
            assertTrue(
                "Expected preview image bottom (${imageBounds.bottom}) to sit above destination row top (${destBounds.top})",
                imageBounds.bottom <= destBounds.top,
            )
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscapePhoneBoundsPreviewHeightAndKeepsPrimaryControlsVisible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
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

            // Below 840dp width uses single-column layout with viewport-bounded preview height.
            composeRule.onNodeWithTag("snapshot_preview_two_column_row").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("snapshot_preview_image").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_destination_row").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("snapshot_preview_retake").assertIsDisplayed()

            val imageBounds = composeRule.onNodeWithTag("snapshot_preview_image").getUnclippedBoundsInRoot()
            val destBounds = composeRule.onNodeWithTag("snapshot_preview_destination_row").getUnclippedBoundsInRoot()
            assertTrue(
                "Expected compact landscape preview image height (${imageBounds.height}) to be > 0.dp and <= 152.dp",
                imageBounds.height > 0.dp && imageBounds.height <= 152.dp,
            )
            assertTrue(
                "Expected preview image bottom (${imageBounds.bottom}) to sit above destination row top (${destBounds.top})",
                imageBounds.bottom <= destBounds.top,
            )
        } finally {
            bitmap.recycle()
        }
    }
}
