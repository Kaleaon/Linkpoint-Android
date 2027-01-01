package app.linkpoint.viewer.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ThemedScreenHeaderComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stackHeadRendersHeadingSemanticsSubtitleAndSingleDivider() {
        var backClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                ThemedScreenHeader(
                    title = "Inventory",
                    subtitle = "42 items",
                    onBack = { backClicks += 1 },
                    backContentDescription = "Back",
                    backButtonTestTag = "header_back",
                    titleTestTag = "header_title",
                    subtitleTestTag = "header_subtitle",
                    trailingActions = {
                        Text("Filter", modifier = Modifier.testTag("header_trailing"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithTag("header_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "ThemedScreenHeader title must expose TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )
        val _ = composeRule.onNodeWithTag("header_subtitle", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("header_trailing", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()

        val backBounds = composeRule.onNodeWithTag("header_back")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Back button width ${backBounds.width} must be >= 48.dp", backBounds.width >= 48.dp)
        assertTrue("Back button height ${backBounds.height} must be >= 48.dp", backBounds.height >= 48.dp)
        val _ = composeRule.onNodeWithTag("header_back").performClick()
        assertEquals(1, backClicks)
    }

    @Test
    fun sweepHeadRendersUppercaseTitleAndEndcapsWithoutBottomDivider() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                ThemedScreenHeader(
                    title = "Contacts",
                    subtitle = "Online friends",
                    titleTestTag = "sweep_title",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Contacts", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_sweep_leading_cap", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_sweep_trailing_cap", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun pivotHeadRendersWithoutDividerAndPreservesHeadingSemantics() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                ThemedScreenHeader(
                    title = "Settings",
                    subtitle = "Preferences",
                    titleTestTag = "pivot_title",
                )
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithTag("pivot_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode))
        composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("themed_screen_header_editorial_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun ruleHeadRendersArtDecoTopAndBottomRules() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                ThemedScreenHeader(
                    title = "Profile",
                    subtitle = "Resident",
                    titleTestTag = "rule_title",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rule_title", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_art_deco_divider", useUnmergedTree = true).assertExists()
    }

    @Test
    fun editorialHeadRendersDoubleEditorialDivider() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ThemedScreenHeader(
                    title = "Notices",
                    subtitle = "Recent dispatches",
                    titleTestTag = "editorial_title",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("editorial_title", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_editorial_divider", useUnmergedTree = true).assertExists()
    }

    @Test
    fun titlebarHeadRendersRecessedSubtitleStrip() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WIN95) {
                ThemedScreenHeader(
                    title = "Auto-Replace",
                    subtitle = "Chat substitutions",
                    titleTestTag = "titlebar_title",
                    subtitleTestTag = "titlebar_subtitle",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("titlebar_title", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_titlebar_subtitle_strip", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("titlebar_subtitle", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun compactCollapseHidesSubtitleAtLargeFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.4f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedScreenHeader(
                        title = "Settings",
                        subtitle = "Should collapse at 1.4x font scale",
                        titleTestTag = "compact_title",
                        subtitleTestTag = "compact_subtitle",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("compact_title", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("compact_subtitle", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun shouldCollapseScreenHeaderPolicyThresholds() {
        assertFalse(shouldCollapseScreenHeader(collapseToSingleLine = false, fontScale = 1.0f, availableWidthDp = 411.dp))
        assertTrue(shouldCollapseScreenHeader(collapseToSingleLine = true, fontScale = 1.0f, availableWidthDp = 411.dp))
        assertTrue(shouldCollapseScreenHeader(collapseToSingleLine = false, fontScale = 1.3f, availableWidthDp = 411.dp))
        assertTrue(shouldCollapseScreenHeader(collapseToSingleLine = false, fontScale = 1.0f, availableWidthDp = 320.dp))
        assertFalse(
            shouldCollapseScreenHeader(
                collapseToSingleLine = false,
                fontScale = 1.5f,
                availableWidthDp = 320.dp,
                compactOnNarrowOrLargeFont = false,
            ),
        )
    }

    @Test
    fun adaptiveHeaderActionBarAppliesArtDecoRuleChromeOnlyWhenOptedIn() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                AdaptiveHeaderActionBar(
                    modifier = Modifier.testTag("rule_action_bar"),
                    applyHeaderChrome = true,
                    title = {
                        Text(
                            text = "GROUP CHAT",
                            modifier = Modifier
                                .testTag("rule_action_bar_title")
                                .linkpointHeaderTitleSemantics(
                                    rawTitle = "Group Chat",
                                    formattedTitle = "GROUP CHAT",
                                ),
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rule_action_bar", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_art_deco_divider", useUnmergedTree = true).assertExists()
        val titleNode = composeRule.onNodeWithTag("rule_action_bar_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Expected TalkBack heading semantics on transformed title",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )
        assertEquals(
            listOf("Group Chat"),
            titleNode.config[SemanticsProperties.Text].map { it.text },
        )
    }

    @Test
    fun adaptiveHeaderActionBarOmitsHeaderChromeByDefault() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                AdaptiveHeaderActionBar(
                    modifier = Modifier.testTag("plain_action_bar"),
                    title = { Text("Plain Bar") },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("plain_action_bar", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("themed_screen_header_art_deco_divider", useUnmergedTree = true).assertDoesNotExist()
    }
}
