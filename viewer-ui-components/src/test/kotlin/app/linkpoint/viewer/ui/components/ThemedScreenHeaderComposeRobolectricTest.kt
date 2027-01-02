package app.linkpoint.viewer.ui.components

import android.view.View
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
    fun ruleHeadRendersArtDecoTopRuleCenteredUppercaseSubtitleAndSingleBottomDivider() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                ThemedScreenHeader(
                    title = "Profile",
                    subtitle = "Resident",
                    titleTestTag = "rule_title",
                    subtitleTestTag = "rule_subtitle",
                )
            }
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithTag("rule_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val topRuleBounds = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("themed_screen_header_rule_subtitle_row", useUnmergedTree = true)
            .assertIsDisplayed()
        val subtitleBounds = composeRule.onNodeWithTag("rule_subtitle", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("RESIDENT")
            .getUnclippedBoundsInRoot()
        val bottomDividerBounds = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("themed_screen_header_art_deco_divider", useUnmergedTree = true).assertDoesNotExist()

        assertTrue(
            "Top Art Deco rule bottom (${topRuleBounds.bottom}) must sit at or above title top (${titleBounds.top})",
            topRuleBounds.bottom <= titleBounds.top,
        )
        assertTrue(
            "Art Deco subtitle top (${subtitleBounds.top}) must sit below title bottom (${titleBounds.bottom})",
            subtitleBounds.top >= titleBounds.bottom,
        )
        assertTrue(
            "Bottom hairline divider top (${bottomDividerBounds.top}) must sit at or below subtitle bottom (${subtitleBounds.bottom})",
            bottomDividerBounds.top >= subtitleBounds.bottom,
        )
    }

    @Test
    fun ruleHeadClearsStatusBarInsetBelowFullBleedContainerWhenSafeTopBarPaddingEnabled() {
        var hostView: View? = null
        var densityScale = 1f
        composeRule.setContent {
            hostView = LocalView.current
            densityScale = LocalDensity.current.density
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                ThemedScreenHeader(
                    title = "Auto-Replace",
                    subtitle = "Substitutions",
                    modifier = Modifier.testTag("rule_safe_container"),
                    titleTestTag = "rule_safe_title",
                    applySafeTopBarPadding = true,
                )
            }
        }
        composeRule.waitForIdle()

        val statusBarHeightDp = 32.dp
        val statusBarHeightPx = (statusBarHeightDp.value * densityScale).toInt()
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarHeightPx, 0, 0))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(requireNotNull(hostView), insets)
        }
        composeRule.waitForIdle()

        val containerBounds = composeRule.onNodeWithTag("rule_safe_container", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val topRuleBounds = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()

        assertEquals(0.dp, containerBounds.top)
        assertTrue(
            "Top Art Deco rule top (${topRuleBounds.top}) must clear status bar inset ($statusBarHeightDp)",
            topRuleBounds.top >= statusBarHeightDp - 1.dp,
        )
    }

    @Test
    fun ruleHeadCompactCollapseHidesTopRuleAndSubtitle() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.4f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                    ThemedScreenHeader(
                        title = "Profile",
                        subtitle = "Hidden when compact",
                        titleTestTag = "rule_compact_title",
                        subtitleTestTag = "rule_compact_subtitle",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rule_compact_title", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("themed_screen_header_rule_subtitle_row", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("rule_compact_subtitle", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()
    }

    @Test
    fun ruleHeadRespectsSubtitleMaxWidthOverrideOnBelowRowSlot() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                ThemedScreenHeader(
                    title = "Profile",
                    subtitle = "Very long subtitle text that should respect max width override",
                    subtitleTestTag = "rule_constrained_subtitle",
                    subtitleMaxWidth = 120.dp,
                    subtitleMaxLines = 2,
                )
            }
        }
        composeRule.waitForIdle()

        val subtitleBounds = composeRule.onNodeWithTag("rule_constrained_subtitle", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Constrained Art Deco subtitle width (${subtitleBounds.width}) must be <= 120.dp",
            subtitleBounds.width <= 120.dp + 1.dp,
        )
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

    private fun bevelElementsForTag(tag: String): List<Bevel3DFrameElement> = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        .assertIsDisplayed()
        .fetchSemanticsNode()
        .layoutInfo
        .getModifierInfo()
        .mapNotNull { it.modifier as? Bevel3DFrameElement }

    @Test
    fun winampHeadRendersRaisedBevelAndSunkenLedSubtitleWell() {
        var resolvedUseRaisedBevel = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("winamp_classic"), layout = LayoutPacks.WINAMP) {
                val style = app.linkpoint.viewer.theme.LookResolver.resolveScreenHeaderStyle(
                    layout = LayoutPacks.WINAMP,
                    colorScheme = MaterialTheme.colorScheme,
                    typography = MaterialTheme.typography,
                    extra = app.linkpoint.viewer.theme.LocalLinkpoint.current,
                    highContrast = app.linkpoint.viewer.theme.LocalLinkpointLook.current.highContrast,
                )
                resolvedUseRaisedBevel = style.useRaisedBevel
                ThemedScreenHeader(
                    title = "Auto-Replace",
                    subtitle = "Chat substitutions",
                    modifier = Modifier.testTag("winamp_header_root"),
                    titleTestTag = "winamp_title",
                    subtitleTestTag = "winamp_subtitle",
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue("Winamp screen header must enable raised bevel chrome", resolvedUseRaisedBevel)
        val headerBevels = bevelElementsForTag("winamp_header_root")
        assertEquals("winamp_header_root must attach exactly one Bevel3DFrameElement", 1, headerBevels.size)
        assertFalse("winamp_header_root Bevel3DFrameElement must be raised (sunken == false)", headerBevels.single().sunken)

        val titleNode = composeRule.onNodeWithTag("winamp_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Winamp title must preserve TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )
        val ledWellBevels = bevelElementsForTag("themed_screen_header_led_subtitle_well")
        assertEquals("themed_screen_header_led_subtitle_well must attach exactly one Bevel3DFrameElement", 1, ledWellBevels.size)
        assertTrue("themed_screen_header_led_subtitle_well Bevel3DFrameElement must be sunken (sunken == true)", ledWellBevels.single().sunken)

        val _ = composeRule.onNodeWithTag("winamp_subtitle", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("Chat substitutions")
        composeRule.onNodeWithTag("themed_screen_header_titlebar_subtitle_strip", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun winampHeadCompactCollapseHidesSunkenLedSubtitleWell() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.4f),
            ) {
                LinkpointTheme(palette = Palettes.byKey("winamp_classic"), layout = LayoutPacks.WINAMP) {
                    ThemedScreenHeader(
                        title = "Auto-Replace",
                        subtitle = "Hidden in compact mode",
                        titleTestTag = "winamp_compact_title",
                        subtitleTestTag = "winamp_compact_subtitle",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("winamp_compact_title", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("themed_screen_header_led_subtitle_well", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("winamp_compact_subtitle", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun winampHeadOmitsSunkenLedSubtitleWellWhenHeadDecoratorsDisabled() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("winamp_classic"), layout = LayoutPacks.WINAMP) {
                ThemedScreenHeader(
                    title = "World",
                    subtitle = "ONLINE",
                    modifier = Modifier.testTag("winamp_header_root"),
                    titleTestTag = "winamp_shell_title",
                    subtitleTestTag = "winamp_shell_subtitle",
                    showContainerBackground = false,
                    showDivider = false,
                    showHeadDecorators = false,
                )
            }
        }
        composeRule.waitForIdle()

        val headerBevels = bevelElementsForTag("winamp_header_root")
        assertTrue(
            "winamp_header_root must attach no Bevel3DFrameElement when showHeadDecorators is false",
            headerBevels.isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("winamp_shell_title", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("winamp_shell_subtitle", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("themed_screen_header_led_subtitle_well", useUnmergedTree = true).assertDoesNotExist()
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
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("themed_screen_header_art_deco_divider", useUnmergedTree = true).assertDoesNotExist()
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
        composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("themed_screen_header_art_deco_divider", useUnmergedTree = true).assertDoesNotExist()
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

    @Test
    fun pspXmbHeaderRendersFrostedHostDotIndicatorRoundedBackButtonAndHeadingSemantics() {
        var backClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                ThemedScreenHeader(
                    title = "Group Details",
                    subtitle = "Builders Guild · 128 members",
                    onBack = { backClicks += 1 },
                    backContentDescription = "Back",
                    backButtonTestTag = "psp_header_back",
                    titleTestTag = "psp_header_title",
                    subtitleTestTag = "psp_header_subtitle",
                    modifier = Modifier.testTag("psp_header_root"),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("themed_screen_header_frosted_host", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_frosted_specular_hairline", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_psp_back_chrome", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("psp_header_subtitle", useUnmergedTree = true).assertIsDisplayed()

        val titleNode = composeRule.onNodeWithTag("psp_header_title", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "PSP XMB title must preserve TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )

        val dotNode = composeRule.onNodeWithTag("themed_screen_header_psp_dot", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertFalse(
            "Decorative PSP dot indicator must clear TalkBack contentDescription",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription).matches(dotNode),
        )
        assertFalse(
            "Decorative PSP dot indicator must clear TalkBack text",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text).matches(dotNode),
        )

        val backBounds = composeRule.onNodeWithTag("psp_header_back")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("PSP XMB back touch target width ${backBounds.width} must be >= 48.dp", backBounds.width >= 48.dp)
        assertTrue("PSP XMB back touch target height ${backBounds.height} must be >= 48.dp", backBounds.height >= 48.dp)
        val _ = composeRule.onNodeWithTag("psp_header_back").performClick()
        assertEquals(1, backClicks)
    }

    @Test
    fun pspXmbHeaderCollapsesCleanlyInCompactSingleLineMode() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                ThemedScreenHeader(
                    title = "Group Details",
                    subtitle = "Builders Guild · 128 members",
                    onBack = {},
                    backContentDescription = "Back",
                    backButtonTestTag = "psp_compact_back",
                    titleTestTag = "psp_compact_title",
                    subtitleTestTag = "psp_compact_subtitle",
                    modifier = Modifier.testTag("psp_compact_header"),
                    collapseToSingleLine = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("psp_compact_title", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("psp_compact_subtitle", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("themed_screen_header_psp_dot", useUnmergedTree = true).assertIsDisplayed()
        val backBounds = composeRule.onNodeWithTag("psp_compact_back")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Compact PSP XMB back width ${backBounds.width} must stay >= 48.dp", backBounds.width >= 48.dp)
        assertTrue("Compact PSP XMB back height ${backBounds.height} must stay >= 48.dp", backBounds.height >= 48.dp)
    }

    @Test
    fun pspXmbHeaderFallsBackToOpaqueChromeInHighContrastAndGlassOffModes() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PSP_XMB,
                highContrastOverride = true,
            ) {
                ThemedScreenHeader(
                    title = "Group Details",
                    subtitle = "High contrast",
                    onBack = {},
                    backContentDescription = "Back",
                    backButtonTestTag = "psp_hc_back",
                    titleTestTag = "psp_hc_title",
                    dividerTestTag = "psp_hc_divider",
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("themed_screen_header_frosted_host", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("themed_screen_header_frosted_specular_hairline", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("psp_hc_title", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_psp_dot", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_psp_back_chrome", useUnmergedTree = true).assertIsDisplayed()
        val dividerBounds = composeRule.onNodeWithTag("psp_hc_divider", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast PSP XMB bottom divider height ${dividerBounds.height} must be >= 2.dp",
            dividerBounds.height >= 1.9.dp,
        )
    }

    @Test
    fun pspXmbHeaderDisablesFrostedHostWhenGlassOffOrNestedInFrostedHostOrBackgroundHidden() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    ThemedScreenHeader(
                        title = "Glass Off",
                        titleTestTag = "psp_glass_off_title",
                    )
                }
                CompositionLocalProvider(LocalFrostedBackdropHost provides true) {
                    ThemedScreenHeader(
                        title = "Nested Host",
                        titleTestTag = "psp_nested_title",
                    )
                }
                ThemedScreenHeader(
                    title = "Shell Slot",
                    titleTestTag = "psp_shell_slot_title",
                    showContainerBackground = false,
                    showDivider = false,
                    showHeadDecorators = false,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("themed_screen_header_frosted_host", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("psp_glass_off_title", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("psp_nested_title", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("psp_shell_slot_title", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun pspXmbToolPanelChromeStyleUsesSemiboldTitleFrostedTintAndOpaqueHighContrastFallback() {
        val typography = Typography()
        for (palette in Palettes.ALL) {
            val stdCs = buildLinkpointColorScheme(palette, layout = LayoutPacks.PSP_XMB, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, layout = LayoutPacks.PSP_XMB)
            val stdLook = LookResolver.resolve(LayoutPacks.PSP_XMB, stdCs, stdExtra, highContrast = false)
            val stdPanel = panelChromeStyle(
                pack = LayoutPacks.PSP_XMB,
                accentColor = stdCs.primary,
                colorScheme = stdCs,
                typography = typography,
                extra = stdExtra,
                resolvedLook = stdLook,
                glassEnabled = true,
            )
            assertEquals(PanelLeadingBadge.PSP_DOT, stdPanel.leadingBadge)
            assertEquals(FontWeight.SemiBold, stdPanel.titleStyle.fontWeight)
            assertEquals(LayoutPacks.PSP_XMB.headerLetterSpacing.sp, stdPanel.titleStyle.letterSpacing)
            assertTrue(
                "Standard PSP_XMB tool panel headerBackground must be translucent frosted specular tint (${palette.key})",
                stdPanel.headerBackground.alpha < 1f,
            )

            val hcCs = buildLinkpointColorScheme(palette, layout = LayoutPacks.PSP_XMB, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, layout = LayoutPacks.PSP_XMB)
            val hcLook = LookResolver.resolve(LayoutPacks.PSP_XMB, hcCs, hcExtra, highContrast = true)
            val hcPanel = panelChromeStyle(
                pack = LayoutPacks.PSP_XMB,
                accentColor = hcCs.primary,
                colorScheme = hcCs,
                typography = typography,
                extra = hcExtra,
                resolvedLook = hcLook,
                glassEnabled = true,
            )
            assertEquals(hcCs.surfaceContainerLow, hcPanel.headerBackground)
            val hcTitleContrast = ColorContrast.contrastRatio(hcPanel.titleColor, hcPanel.headerBackground.copy(alpha = 1f))
            assertTrue(
                "High-contrast PSP_XMB tool panel title contrast failed for ${palette.key}: $hcTitleContrast",
                hcTitleContrast >= ColorContrast.textFloor(true) - 0.05,
            )
        }
    }

    private fun collectRoundedTactileBevels(node: SemanticsNode): List<RoundedTactileBevelElement> {
        val out = mutableListOf<RoundedTactileBevelElement>()
        node.layoutInfo.getModifierInfo().forEach { info ->
            info.modifier.foldIn(Unit) { _, element ->
                if (element is RoundedTactileBevelElement) {
                    out += element
                }
            }
        }
        return out
    }

    private fun collectSharpRetroBevels(node: SemanticsNode): List<Bevel3DFrameElement> {
        val out = mutableListOf<Bevel3DFrameElement>()
        node.layoutInfo.getModifierInfo().forEach { info ->
            info.modifier.foldIn(Unit) { _, element ->
                if (element is Bevel3DFrameElement) {
                    out += element
                }
            }
        }
        return out
    }

    @Test
    fun skeuomorphHeaderAppliesRoundedTactileBevelWhenContainerChromeEnabled() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.SKEUOMORPH) {
                ThemedScreenHeader(
                    title = "Group Details",
                    subtitle = "Builders Guild",
                    modifier = Modifier.testTag("skeuo_header_container"),
                    titleTestTag = "skeuo_header_title",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("skeuo_header_title", useUnmergedTree = true).assertIsDisplayed()
        val containerNode = composeRule.onNodeWithTag("skeuo_header_container", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val roundedBevels = collectRoundedTactileBevels(containerNode)
        assertEquals(1, roundedBevels.size)
        val bevel = roundedBevels.single()
        assertEquals(0.dp, bevel.cornerRadius)
        assertEquals(0.dp, bevel.bottomCornerRadius)
        assertTrue("Skeuomorph header tactile bevel must be raised", bevel.raised)
        assertFalse("Skeuomorph full-width header must not draw a competing rim", bevel.drawRim)
        assertTrue("Skeuomorph flat-bottom header must omit bottom edge", bevel.omitBottomEdgeWhenFlat)
        assertTrue(
            "Skeuomorph header must not attach sharp retro Bevel3DFrameElement",
            collectSharpRetroBevels(containerNode).isEmpty(),
        )
    }

    @Test
    fun skeuomorphHeaderOmitsRoundedTactileBevelWhenHiddenOrHighContrast() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.SKEUOMORPH) {
                ThemedScreenHeader(
                    title = "Shell Slot",
                    modifier = Modifier.testTag("skeuo_header_no_bg"),
                    showContainerBackground = false,
                    showDivider = false,
                )
                ThemedScreenHeader(
                    title = "No Decorators",
                    modifier = Modifier.testTag("skeuo_header_no_decorators"),
                    showHeadDecorators = false,
                )
            }
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = true,
            ) {
                ThemedScreenHeader(
                    title = "High Contrast",
                    modifier = Modifier.testTag("skeuo_header_hc"),
                )
            }
        }
        composeRule.waitForIdle()

        for (tag in listOf("skeuo_header_no_bg", "skeuo_header_no_decorators", "skeuo_header_hc")) {
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            assertTrue(
                "Expected zero RoundedTactileBevelElements on $tag",
                collectRoundedTactileBevels(node).isEmpty(),
            )
        }
    }

    @Test
    fun sharpRetroHeadersPreserveRetroBevelWithoutRoundedTactileBevel() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WIN95) {
                ThemedScreenHeader(
                    title = "Win95 Header",
                    modifier = Modifier.testTag("win95_header_container"),
                )
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WINAMP) {
                ThemedScreenHeader(
                    title = "Winamp Header",
                    modifier = Modifier.testTag("winamp_header_container"),
                )
            }
        }
        composeRule.waitForIdle()

        for (tag in listOf("win95_header_container", "winamp_header_container")) {
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            assertTrue(
                "Expected sharp retro Bevel3DFrameElement on $tag",
                collectSharpRetroBevels(node).isNotEmpty(),
            )
            assertTrue(
                "Expected zero RoundedTactileBevelElements on $tag",
                collectRoundedTactileBevels(node).isEmpty(),
            )
        }
    }
}
