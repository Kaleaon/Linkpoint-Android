package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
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
    fun resolveCompactScreenHeaderHeightBoundsStaysUnscaledWhenTextFitsAndExpandsWhenNeeded() {
        // Standard labelMedium line height (16sp): 16dp at 1.0x, 24dp at 1.5x, 32dp at 2.0x.
        for (scaledLineHeight in listOf(16.dp, 24.dp, 32.dp)) {
            val bounds = resolveCompactScreenHeaderHeightBounds(
                minHeight = 48.dp,
                scaledTitleLineHeightDp = scaledLineHeight,
            )
            assertEquals(SCREEN_HEADER_COMPACT_MIN_HEIGHT, bounds.minHeight)
            assertEquals(SCREEN_HEADER_COMPACT_MAX_HEIGHT, bounds.maxHeight)
        }

        // Tall title style (e.g. titleLarge 28sp line height at 2.0x = 56dp) expands both bounds smoothly.
        val tallBounds = resolveCompactScreenHeaderHeightBounds(
            minHeight = 64.dp,
            scaledTitleLineHeightDp = 56.dp,
        )
        assertEquals(56.dp, tallBounds.minHeight)
        assertEquals(56.dp, tallBounds.maxHeight)

        // Vertical content padding is accounted for in required text height.
        val paddedBounds = resolveCompactScreenHeaderHeightBounds(
            minHeight = 64.dp,
            scaledTitleLineHeightDp = 32.dp,
            verticalPaddingDp = 24.dp,
        )
        assertEquals(56.dp, paddedBounds.minHeight)
        assertEquals(56.dp, paddedBounds.maxHeight)

        // Caller minHeight below 48dp is preserved when text fits.
        val smallFloorBounds = resolveCompactScreenHeaderHeightBounds(
            minHeight = 40.dp,
            scaledTitleLineHeightDp = 24.dp,
        )
        assertEquals(40.dp, smallFloorBounds.minHeight)
        assertEquals(SCREEN_HEADER_COMPACT_MAX_HEIGHT, smallFloorBounds.maxHeight)
    }

    @Test
    fun compactLabelMediumHeaderStaysWithinUnscaledBoundsAt15xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedScreenHeader(
                        title = "World",
                        subtitle = "Ahern · Resident",
                        modifier = Modifier.testTag("compact_header_15x"),
                        titleTestTag = "compact_title_15x",
                        subtitleTestTag = "compact_subtitle_15x",
                        titleStyleOverride = MaterialTheme.typography.labelMedium,
                        applyDefaultContentPadding = false,
                        minHeight = 48.dp,
                        collapseToSingleLine = true,
                        showDivider = false,
                        showHeadDecorators = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("compact_title_15x", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("compact_subtitle_15x", useUnmergedTree = true).assertDoesNotExist()
        val headerBounds = composeRule.onNodeWithTag("compact_header_15x", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected collapsed labelMedium header height >= 48.dp at 1.5x, was ${headerBounds.height}",
            headerBounds.height >= SCREEN_HEADER_COMPACT_MIN_HEIGHT - 0.5.dp,
        )
        assertTrue(
            "Expected collapsed labelMedium header height <= 52.dp at 1.5x, was ${headerBounds.height}",
            headerBounds.height <= SCREEN_HEADER_COMPACT_MAX_HEIGHT + 0.5.dp,
        )
    }

    @Test
    fun compactLabelMediumHeaderStaysWithinUnscaledBoundsAt20xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedScreenHeader(
                        title = "World",
                        subtitle = "Ahern · Resident",
                        modifier = Modifier.testTag("compact_header_20x"),
                        titleTestTag = "compact_title_20x",
                        subtitleTestTag = "compact_subtitle_20x",
                        titleStyleOverride = MaterialTheme.typography.labelMedium,
                        applyDefaultContentPadding = false,
                        minHeight = 48.dp,
                        collapseToSingleLine = true,
                        showDivider = false,
                        showHeadDecorators = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("compact_title_20x", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("compact_subtitle_20x", useUnmergedTree = true).assertDoesNotExist()
        val headerBounds = composeRule.onNodeWithTag("compact_header_20x", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected collapsed labelMedium header height >= 48.dp at 2.0x, was ${headerBounds.height}",
            headerBounds.height >= SCREEN_HEADER_COMPACT_MIN_HEIGHT - 0.5.dp,
        )
        assertTrue(
            "Expected collapsed labelMedium header height <= 52.dp at 2.0x, was ${headerBounds.height}",
            headerBounds.height <= SCREEN_HEADER_COMPACT_MAX_HEIGHT + 0.5.dp,
        )
    }

    @Test
    fun compactLargeTitleHeaderExpandsSmoothlyWithoutClippingAt20xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedScreenHeader(
                        title = "Settings",
                        subtitle = "Preferences",
                        modifier = Modifier.testTag("compact_tall_header"),
                        titleTestTag = "compact_tall_title",
                        subtitleTestTag = "compact_tall_subtitle",
                        titleStyleOverride = MaterialTheme.typography.headlineLarge,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        collapseToSingleLine = true,
                        showDivider = false,
                        showHeadDecorators = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithTag("compact_tall_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("compact_tall_subtitle", useUnmergedTree = true).assertDoesNotExist()
        val headerBounds = composeRule.onNodeWithTag("compact_tall_header", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected tall headlineLarge compact header at 2.0x to expand beyond 52.dp, was ${headerBounds.height}",
            headerBounds.height > SCREEN_HEADER_COMPACT_MAX_HEIGHT,
        )
        assertTrue(
            "Expected tall title (${titleBounds.height}) to fit inside expanded header (${headerBounds.height}) without clipping",
            headerBounds.height >= titleBounds.height + 7.5.dp,
        )
    }
}
