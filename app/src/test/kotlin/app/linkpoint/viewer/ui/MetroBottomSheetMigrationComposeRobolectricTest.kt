package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ContactSheetTile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies that representative bottom sheets migrated from the titleless [ThemedBottomSheet]
 * overload onto the titled [ThemedBottomSheet] overload render pack-owned Metro header typography
 * (lowercase, [FontWeight.Light], `headlineSmall`) and preserve header actions and close controls.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-port")
class MetroBottomSheetMigrationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertMetroLightHeadlineTitle(
        node: SemanticsNodeInteraction,
        expectedLowercaseTitle: String,
        expectedHeadlineSmallFontSize: TextUnit,
    ) {
        val _ = node.assertIsDisplayed()
        val semanticsNode = node.fetchSemanticsNode()
        assertTrue("Sheet title must expose Heading semantics", SemanticsProperties.Heading in semanticsNode.config)
        val renderedText = semanticsNode.config.getOrNull(SemanticsProperties.Text)
            ?.joinToString(" ") { it.text }
            .orEmpty()
        assertEquals(expectedLowercaseTitle, renderedText)
        assertEquals(renderedText.lowercase(), renderedText)

        val layoutResults = mutableListOf<TextLayoutResult>()
        val action = semanticsNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Sheet title must expose GetTextLayoutResult", action != null)
        val _ = action?.invoke(layoutResults)
        assertTrue("Expected non-empty TextLayoutResult for title", layoutResults.isNotEmpty())
        val style = layoutResults.first().layoutInput.style
        assertEquals(FontWeight.Light, style.fontWeight)
        assertEquals(expectedHeadlineSmallFontSize, style.fontSize)
    }

    @Test
    fun groupNotificationRulesSheetRendersMetroLightLowercaseTitleAndSnoozeAction() {
        var headlineSmallSize = TextUnit.Unspecified
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                headlineSmallSize = MaterialTheme.typography.headlineSmall.fontSize
                GroupNotificationRulesSheet(
                    groupName = "SL Builders Guild",
                    initialRule = GroupNotificationRule(),
                    activeSilenceRule = null,
                    onSaveRule = {},
                    onQuickSnooze = {},
                    onUnmute = {},
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeRule.waitForIdle()

        assertMetroLightHeadlineTitle(
            node = composeRule.onNodeWithText("notification rules"),
            expectedLowercaseTitle = "notification rules",
            expectedHeadlineSmallFontSize = headlineSmallSize,
        )
        val _ = composeRule.onNodeWithText("SL Builders Guild").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_notif_rules_snooze_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        assertTrue(!dismissed)
    }

    @Test
    fun altMonitorBottomSheetRendersMetroLightLowercaseTitleManageAltsAndClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var headlineSmallSize = TextUnit.Unspecified
        var manageAltsClicked = false
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                headlineSmallSize = MaterialTheme.typography.headlineSmall.fontSize
                AltMonitorBottomSheet(
                    host = app.host,
                    onManageAlts = { manageAltsClicked = true },
                    onPromoteAlt = {},
                    onReconnectAlt = { _, _ -> },
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeRule.waitForIdle()

        assertMetroLightHeadlineTitle(
            node = composeRule.onNodeWithTag("alt_monitor_header_title"),
            expectedLowercaseTitle = "alt monitor",
            expectedHeadlineSmallFontSize = headlineSmallSize,
        )
        val _ = composeRule.onNodeWithTag("alt_monitor_manage_alts_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(manageAltsClicked)
        assertTrue(dismissed)
    }

    @Test
    fun contactSheetStudioSheetRendersMetroLightLowercaseTitleAndCloseButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        val tiles = plan.angles.map { angle ->
            val bmp = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.DKGRAY)
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }
        var headlineSmallSize = TextUnit.Unspecified
        var dismissed = false

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.METRO,
                ) {
                    headlineSmallSize = MaterialTheme.typography.headlineSmall.fontSize
                    ContactSheetStudioSheet(
                        host = app.host,
                        tiles = tiles,
                        preset = TurnaroundPreset.LOOKBOOK_4,
                        studioBackdrop = StudioBackdropMode.WORLD,
                        onDismiss = { dismissed = true },
                    )
                }
            }
            composeRule.waitForIdle()

            assertMetroLightHeadlineTitle(
                node = composeRule.onNodeWithText("contact sheet"),
                expectedLowercaseTitle = "contact sheet",
                expectedHeadlineSmallFontSize = headlineSmallSize,
            )
            val _ = composeRule.onNodeWithTag("contact_sheet_subtitle").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_close")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertTrue(dismissed)
        } finally {
            tiles.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
        }
    }
}
