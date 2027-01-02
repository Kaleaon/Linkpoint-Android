package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsNavigationLayoutPanelAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun destinationRowHidesDuplicateTitleAndStatusTextFromAccessibility() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()

        composeRule.setContent {
            val snackbarHost = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHost) {
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            SettingsNavigationLayoutPanel(
                                host = host,
                                accentColor = Color(0xFF3399FF),
                                collapsible = true,
                                expanded = true,
                                onToggleExpanded = {},
                                collapseToggleTestTag = "settings_nav_layout_header",
                                chromeMode = RenderedNavChromeMode.COMPACT_BAR,
                            )
                        }
                        LinkpointSnackbarHost(
                            hostState = snackbarHost,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val groupsLabel = app.getString(NavDestination.GROUPS.labelRes)
        val expectedTitle = app.getString(FeatureSettingsR.string.settings_nav_layout_row_title, 6, groupsLabel)
        val moreHubStatus = app.getString(R.string.settings_nav_layout_status_more_hub)

        val groupsRow = composeRule.onNodeWithTag("settings_nav_layout_row_groups")
        val _ = groupsRow.performScrollTo()
        val _ = groupsRow.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(expectedTitle)),
        )
        val _ = groupsRow.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, moreHubStatus),
        )
        val customActions = groupsRow.fetchSemanticsNode()
            .config
            .getOrElseNullable(SemanticsActions.CustomActions) { null }
        assertNotNull("Destination row must keep CustomAccessibilityActions", customActions)
        assertTrue("Destination row must expose all 4 custom actions", (customActions?.size ?: 0) >= 4)

        val _ = groupsRow.assert(hasAnyDescendant(hasText(moreHubStatus, substring = true)))

        val titleNode = composeRule.onNodeWithText(expectedTitle)
        val _ = titleNode.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        val titleLayouts = mutableListOf<TextLayoutResult>()
        val _ = titleNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            val _ = action(titleLayouts)
        }
        assertTrue("Hidden title Text must still expose GetTextLayoutResult", titleLayouts.isNotEmpty())

        val statusNode = composeRule.onNodeWithTag("settings_nav_layout_status_groups")
        val _ = statusNode.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        val _ = statusNode.assertTextEquals(moreHubStatus)
        val statusLayouts = mutableListOf<TextLayoutResult>()
        val _ = statusNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            val _ = action(statusLayouts)
        }
        assertTrue("Hidden status Text must still expose GetTextLayoutResult", statusLayouts.isNotEmpty())

        val actionTags = listOf(
            "settings_nav_layout_move_up_groups",
            "settings_nav_layout_move_down_groups",
            "settings_nav_layout_swap_groups",
            "settings_nav_layout_visibility_groups",
        )
        for (tag in actionTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
        }

        // Trigger inline feedback on the row and verify it remains visible to accessibility.
        val _ = composeRule.onNodeWithTag("settings_nav_layout_move_up_groups")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val inlineFeedback = composeRule.onNodeWithTag("settings_nav_layout_row_feedback_groups")
        val _ = inlineFeedback.performScrollTo()
        val _ = inlineFeedback.assertIsDisplayed()
        val _ = inlineFeedback.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.HideFromAccessibility))
    }
}
