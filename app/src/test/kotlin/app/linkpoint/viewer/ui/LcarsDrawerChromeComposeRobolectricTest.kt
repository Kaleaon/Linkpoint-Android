package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LcarsDrawerChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun notificationCenterDrawerInLcarsRendersToolPanelSpineHeaderFocusAndActions() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        var fullScreenClicks = 0
        var settingsClicks = 0
        var dismissClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                Box(Modifier.fillMaxSize()) {
                    NotificationCenterDrawer(
                        host = host,
                        onDismiss = { dismissClicks++ },
                        onOpenFullScreen = { fullScreenClicks++ },
                        onOpenNotificationSettings = { settingsClicks++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val drawerBounds = composeRule.onNodeWithTag("notification_center_drawer", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("tool_panel_chrome_header", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()

        // In LCARS, ThemedToolPanel(embeddedInSheet = true) renders PanelSpineContainer with
        // LcarsPanelSpine on the leading edge, offsetting tool_panel_chrome_header from the
        // drawer's leading edge by at least LcarsChromeTokens.Default.wideSpineWidth.
        val leadingOffset = headerBounds.left - drawerBounds.left
        assertTrue(
            "Expected LCARS panel spine leading offset >= ${LcarsChromeTokens.Default.wideSpineWidth}, got $leadingOffset",
            leadingOffset >= LcarsChromeTokens.Default.wideSpineWidth - 1.dp,
        )

        // Accessible header focus: LocalPanelHeaderFocusRequester is provided so the header title
        // node inside tool_panel_chrome_header is marked as a heading and focusable.
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("tool_panel_chrome_header")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Focused),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        // Full-screen action works.
        val _ = composeRule.onNodeWithTag("notification_drawer_open_full_screen")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, fullScreenClicks)

        // Settings action via overflow menu works when both actions are present.
        val _ = composeRule.onNodeWithTag("notification_drawer_more_button")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notification_drawer_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_drawer_settings")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, settingsClicks)

        // Close action works.
        val _ = composeRule.onNodeWithTag("notification_drawer_close")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, dismissClicks)
    }

    @Test
    fun notificationCenterDrawerRendersDirectSettingsButtonWhenFullScreenOmitted() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        var settingsClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                Box(Modifier.fillMaxSize()) {
                    NotificationCenterDrawer(
                        host = host,
                        onDismiss = {},
                        onOpenFullScreen = null,
                        onOpenNotificationSettings = { settingsClicks++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notification_drawer_settings")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, settingsClicks)
    }

    @Test
    fun placesDrawerModalOverlayUsesLcarsCapWhenDockedAndRectangleWhenFullWidth() {
        var isFullWidth by mutableStateOf(false)
        var capturedFocusRequester: Any? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("lcars_tng"), layout = CanonicalLayoutPacks.LCARS) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawerModalOverlay(
                        placesTitle = "Places",
                        isFullWidth = isFullWidth,
                        onDismiss = {},
                    ) {
                        capturedFocusRequester = LocalPanelHeaderFocusRequester.current
                        Text("Places Body", modifier = Modifier.testTag("places_test_body"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotNull("PlacesDrawerModalOverlay must provide LocalPanelHeaderFocusRequester", capturedFocusRequester)
        val dockedNode = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val dockedModifiers = dockedNode.layoutInfo.getModifierInfo().map { it.modifier.toString() }.joinToString("\n")
        val expectedLcarsShape = CanonicalLayoutPacks.LCARS.startDockedDrawerShape() as RoundedCornerShape
        assertEquals(LcarsChromeTokens.Default.sheetLeadingEdgeShape, expectedLcarsShape)
        assertTrue(
            "Expected docked places_drawer to apply LCARS asymmetric 24dp/10dp cap shape, got:\n$dockedModifiers",
            dockedModifiers.contains(expectedLcarsShape.toString()),
        )

        composeRule.runOnIdle { isFullWidth = true }
        composeRule.waitForIdle()

        val fullWidthNode = composeRule.onNodeWithTag("places_drawer", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val fullWidthModifiers = fullWidthNode.layoutInfo.getModifierInfo().map { it.modifier.toString() }.joinToString("\n")
        assertTrue(
            "Expected full-width places_drawer to apply RectangleShape, got:\n$fullWidthModifiers",
            fullWidthModifiers.contains(RectangleShape.toString()),
        )
    }
}
