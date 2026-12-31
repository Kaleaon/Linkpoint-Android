package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.poser.PoseCaptureDialog
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import app.linkpoint.feature.worldtools.R as WorldToolsR

/**
 * Behavioral Robolectric Compose tests confirming that the four reclassified studio and picker
 * overlays (`PoseCaptureDialog`, `ObjectBackupExportDialog`, `PersonaStudioSheet`, and
 * `ChangeThumbnailSheet`) render with their expected tablet/desktop widths and presentations.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class CreativeStudioOverlayClassificationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun poseCaptureDialogExpandsToCreativeStudioWidthOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedPaneTitle = app.getString(WorldToolsR.string.world_poser_capture_dialog_title)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                PoseCaptureDialog(
                    onLandmarksCaptured = { _, _ -> },
                    onDismiss = {},
                    hasCameraHardwareOverride = false,
                    cameraPermissionGrantedOverride = false,
                )
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule
            .onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, expectedPaneTitle),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PoseCaptureDialog CREATIVE_STUDIO width (${bounds.width}) to exceed 560.dp and stay <= 860.dp",
            bounds.width > 560.dp && bounds.width <= 860.dp + 1.dp,
        )
    }

    @Test
    fun objectBackupExportDialogExpandsToCreativeStudioWidthOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ObjectBackupExportDialog(
                    session = app.host.session,
                    targetLocalId = 1042L,
                    fallbackName = "Ahern Plaza Kiosk",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule
            .onNodeWithTag("oxp_backup_export_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ObjectBackupExportDialog CREATIVE_STUDIO width (${bounds.width}) to exceed 560.dp and stay <= 860.dp",
            bounds.width > 560.dp && bounds.width <= 860.dp + 1.dp,
        )
    }

    @Test
    fun personaStudioSheetExpandsToCreativeStudioWidthOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                PersonaStudioSheet(
                    host = app.host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()

        val modalBounds = composeRule
            .onNodeWithTag("adaptive_centered_modal", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PersonaStudioSheet CREATIVE_STUDIO modal width (${modalBounds.width}) to exceed 560.dp and stay <= 1040.dp",
            modalBounds.width > 560.dp && modalBounds.width <= 1040.dp + 1.dp,
        )
    }

    @Test
    fun changeThumbnailSheetStaysAtCompactContentReaderWidthOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChangeThumbnailSheet(
                    host = app.host,
                    target = ChangeThumbnailTarget.OutfitFolder(OverlayFixtureFactory.sampleOutfitFolder()),
                    onDismiss = {},
                    onStatusMessage = { _, _ -> },
                    aisSupportedOverride = true,
                )
            }
        }
        composeRule.waitForIdle()

        val modalBounds = composeRule
            .onNodeWithTag("adaptive_centered_modal", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ChangeThumbnailSheet CONTENT_READER modal width (${modalBounds.width}) to stay <= 560.dp",
            modalBounds.width <= 560.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun personaStudioSheetLeavesAtLeast25PercentLeadingClearanceAt840dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PersonaStudioSheet(
                    host = app.host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule
            .onNodeWithTag("adaptive_trailing_side_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PersonaStudioSheet width (${sheetBounds.width}) <= 808.dp at 840dp (>=32.dp leading clearance)",
            sheetBounds.width <= 808.dp + 1.dp,
        )
    }
}
