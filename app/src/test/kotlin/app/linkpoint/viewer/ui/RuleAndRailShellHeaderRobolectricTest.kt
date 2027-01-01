package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class RuleAndRailShellHeaderRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        title: String = "Local Chat",
        subtitle: String = "Welcome Island · 128,128",
        isWide: Boolean = false,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp = 360.dp,
        isUltraCompactWidth: Boolean = viewportWidthDp < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT,
        subscreenHeader: ShellSubscreenHeader? = null,
        parcelStatus: ParcelStatusSnapshot? = null,
        onOpenParcelStatus: (() -> Unit)? = null,
    ): ShellChromeState = ShellChromeState(
        title = title,
        subtitle = subtitle,
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        isUltraCompactWidth = isUltraCompactWidth,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.CHAT,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        subscreenHeader = subscreenHeader,
        parcelStatus = parcelStatus,
        onOpenParcelStatus = onOpenParcelStatus,
    )

    private fun textLayoutFor(matcher: SemanticsMatcher): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = composeRule.onNode(matcher, useUnmergedTree = true).fetchSemanticsNode()
        val resolved = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true
        assertTrue("Expected TextLayoutResult for $matcher", resolved && layouts.isNotEmpty())
        return layouts.first()
    }

    @Test
    fun groupDetailSubscreen_showsUppercaseTitleAndSingleCenteredGroupSubtitleWithoutInlineDuplicate() {
        val decoPalette = Palettes.byKey("deco")
        val ruleRailLayout = LayoutPacks.RULE_RAIL
        val decoCs = buildLinkpointColorScheme(decoPalette, ruleRailLayout)
        var isWide by mutableStateOf(true)
        var viewportWidth by mutableStateOf(1024.dp)
        var viewportHeight by mutableStateOf(768.dp)
        var isCompactHeight by mutableStateOf(false)

        val groupHeader = ShellSubscreenHeader(
            title = "Builders Guild",
            subtitle = "42 members · Open",
            onBack = {},
            backButtonTestTag = "group_detail_back_button",
        )

        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = ruleRailLayout) {
                Box(Modifier.requiredSize(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            title = "Groups",
                            subtitle = "Welcome Island · 128,128",
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                            subscreenHeader = groupHeader,
                        ),
                    ) {
                        Text("Group detail content")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // Wide subscreen: uppercase title, TextAlign.Start, 0.25.em tracking, single start-aligned group subtitle.
        val titleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals("BUILDERS GUILD", titleLayout.layoutInput.text.text)
        assertEquals(TextAlign.Start, titleLayout.layoutInput.style.textAlign)
        assertEquals(0.25.em, titleLayout.layoutInput.style.letterSpacing)

        // Exactly one text node (the heading) inside shell_header_title_slot — zero inline subtitle nodes.
        val titleSlotTextNodes = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
            useUnmergedTree = true,
        )
        titleSlotTextNodes.assertCountEquals(1)

        // Unified subtitle row renders only the uppercase group subtitle, never the parent residentSubtitle.
        val subtitleLayout = textLayoutFor(hasTestTag("shell_rule_rail_subtitle"))
        assertEquals("42 MEMBERS · OPEN", subtitleLayout.layoutInput.text.text)
        assertEquals(TextAlign.Start, subtitleLayout.layoutInput.style.textAlign)
        assertEquals(0.16.em, subtitleLayout.layoutInput.style.letterSpacing)
        assertEquals(
            ColorContrast.ensureMinContrast(decoCs.onSurfaceVariant, decoCs.surface, ColorContrast.WCAG_AA_TEXT),
            subtitleLayout.layoutInput.style.color,
        )
        composeRule.onAllNodes(hasText("WELCOME ISLAND", substring = true, ignoreCase = true)).assertCountEquals(0)
        composeRule.onNodeWithTag("group_detail_back_button").assertIsDisplayed()

        // Compact 360dp subscreen keeps 0.25.em tracking and single start-aligned group subtitle.
        composeRule.runOnUiThread {
            isWide = false
            viewportWidth = 360.dp
            viewportHeight = 720.dp
        }
        composeRule.waitForIdle()
        val compactTitleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals("BUILDERS GUILD", compactTitleLayout.layoutInput.text.text)
        assertEquals(TextAlign.Start, compactTitleLayout.layoutInput.style.textAlign)
        assertEquals(0.25.em, compactTitleLayout.layoutInput.style.letterSpacing)
        composeRule.onAllNodesWithTag("shell_rule_rail_subtitle").assertCountEquals(1)
        val compactSubtitleLayout = textLayoutFor(hasTestTag("shell_rule_rail_subtitle"))
        assertEquals(TextAlign.Start, compactSubtitleLayout.layoutInput.style.textAlign)

        // Compact-height single-line mode hides shell_rule_rail_subtitle on subscreens too.
        composeRule.runOnUiThread {
            viewportWidth = 640.dp
            viewportHeight = 360.dp
            isCompactHeight = true
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("shell_rule_rail_subtitle").assertCountEquals(0)
    }

    @Test
    fun subtitlelessSubscreens_hideParentResidentSubtitleAndUseMicroLeadingPadding() {
        val decoPalette = Palettes.byKey("deco")
        val ruleRailLayout = LayoutPacks.RULE_RAIL
        var expectedMicroSpacing = 0.dp
        var activeSubscreen by mutableStateOf<ShellSubscreenHeader?>(
            ShellSubscreenHeader(
                title = "Inventory",
                subtitle = null,
                onBack = {},
                backButtonTestTag = "subscreen_back_button",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = ruleRailLayout) {
                expectedMicroSpacing = LocalLinkpointDensity.current.microSpacing
                Box(Modifier.requiredSize(width = 360.dp, height = 720.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            title = "More",
                            subtitle = "Welcome Island · 128,128",
                            isWide = false,
                            viewportWidthDp = 360.dp,
                            subscreenHeader = activeSubscreen,
                        ),
                    ) {
                        Text("Subscreen body")
                    }
                }
            }
        }

        val subscreenTitles = listOf("More", "Inventory", "Group Roles", "Bakes on Mesh")
        for (title in subscreenTitles) {
            composeRule.runOnUiThread {
                activeSubscreen = ShellSubscreenHeader(
                    title = title,
                    subtitle = null,
                    onBack = {},
                    backButtonTestTag = "subscreen_back_button",
                )
            }
            composeRule.waitForIdle()

            val titleLayout = textLayoutFor(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasAnyAncestor(hasTestTag("shell_header_title_slot")),
            )
            assertEquals(title.uppercase(), titleLayout.layoutInput.text.text)
            assertEquals(TextAlign.Start, titleLayout.layoutInput.style.textAlign)
            assertEquals(0.25.em, titleLayout.layoutInput.style.letterSpacing)

            // Zero subtitle nodes anywhere (no stale parent residentSubtitle).
            composeRule.onAllNodesWithTag("shell_rule_rail_subtitle").assertCountEquals(0)
            composeRule.onAllNodes(hasText("WELCOME ISLAND", substring = true, ignoreCase = true)).assertCountEquals(0)

            // Leading padding of ShellHeaderRow matches microSpacing when subscreenHeader is non-null.
            val backButtonBounds = composeRule.onNodeWithTag("subscreen_back_button").getUnclippedBoundsInRoot()
            val headerRowBounds = composeRule.onNodeWithTag("shell_rule_rail_header_row").getUnclippedBoundsInRoot()
            val leadingInset = backButtonBounds.left - headerRowBounds.left
            assertTrue(
                "Expected subscreen back button inset ($leadingInset) to match microSpacing ($expectedMicroSpacing)",
                kotlin.math.abs((leadingInset - expectedMicroSpacing).value) <= 1.5f,
            )
        }
    }

    @Test
    fun compact360dpTopLevelTab_fitsStandardTitleWithoutPrematureEllipsisAt025EmTracking() {
        val decoPalette = Palettes.byKey("deco")
        val ruleRailLayout = LayoutPacks.RULE_RAIL

        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = ruleRailLayout) {
                Box(Modifier.requiredSize(width = 360.dp, height = 720.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            title = "Local Chat",
                            subtitle = "Welcome Island · 128,128",
                            isWide = false,
                            viewportWidthDp = 360.dp,
                            subscreenHeader = null,
                        ),
                    ) {
                        Text("Chat body")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val titleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals("LOCAL CHAT", titleLayout.layoutInput.text.text)
        assertEquals(TextAlign.Center, titleLayout.layoutInput.style.textAlign)
        assertEquals(0.25.em, titleLayout.layoutInput.style.letterSpacing)
        assertFalse(
            "Standard tab title 'LOCAL CHAT' must fit without ellipsis at 360dp with 0.25.em tracking",
            titleLayout.hasVisualOverflow,
        )

        val subtitleLayout = textLayoutFor(hasTestTag("shell_rule_rail_subtitle"))
        assertEquals("WELCOME ISLAND · 128,128", subtitleLayout.layoutInput.text.text)
        assertEquals(TextAlign.Center, subtitleLayout.layoutInput.style.textAlign)
        assertEquals(0.16.em, subtitleLayout.layoutInput.style.letterSpacing)
        assertFalse(
            "Standard subtitle must fit without visual overflow at 360dp",
            subtitleLayout.hasVisualOverflow,
        )
    }

    @Test
    fun polishedGlassShell_preservesDefaultShellHeaderRowBehaviorWithoutUppercaseOrSuppressedInlineSubtitle() {
        val palette = Palettes.ALL.first()
        val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                Box(Modifier.requiredSize(width = 360.dp, height = 720.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            title = "Groups",
                            subtitle = "Welcome Island · 128,128",
                            isWide = false,
                            viewportWidthDp = 360.dp,
                            subscreenHeader = ShellSubscreenHeader(
                                title = "Builders Guild",
                                subtitle = "42 members · Open",
                                onBack = {},
                            ),
                        ),
                    ) {
                        Text("Polished glass subscreen")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val titleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals("Builders Guild", titleLayout.layoutInput.text.text)
        composeRule.onNode(
            hasText("42 members · Open") and hasAnyAncestor(hasTestTag("shell_header_title_slot")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun resolveRuleAndRailTitleLetterSpacing_preservesStandardTrackingAndTightensWhenConstrained() {
        assertEquals(
            0.35.em,
            resolveRuleAndRailTitleLetterSpacing(
                isWide = true,
                isSubscreen = false,
                collapseHeader = false,
                fontScale = 1.0f,
                isUltraCompactWidth = false,
            ),
        )
        assertEquals(
            0.25.em,
            resolveRuleAndRailTitleLetterSpacing(
                isWide = true,
                isSubscreen = true,
                collapseHeader = false,
                fontScale = 1.0f,
                isUltraCompactWidth = false,
            ),
        )
        assertEquals(
            0.25.em,
            resolveRuleAndRailTitleLetterSpacing(
                isWide = false,
                isSubscreen = false,
                collapseHeader = false,
                fontScale = 1.0f,
                isUltraCompactWidth = false,
            ),
        )

        val collapsedTracking = resolveRuleAndRailTitleLetterSpacing(
            isWide = false,
            isSubscreen = false,
            collapseHeader = true,
            fontScale = 1.0f,
            isUltraCompactWidth = false,
        )
        assertTrue("Collapsed tracking ($collapsedTracking) must be < 0.25.em", collapsedTracking.value < 0.25f)

        val largeFont15Tracking = resolveRuleAndRailTitleLetterSpacing(
            isWide = false,
            isSubscreen = false,
            collapseHeader = true,
            fontScale = 1.5f,
            isUltraCompactWidth = false,
        )
        val largeFont20Tracking = resolveRuleAndRailTitleLetterSpacing(
            isWide = false,
            isSubscreen = false,
            collapseHeader = true,
            fontScale = 2.0f,
            isUltraCompactWidth = false,
        )
        assertTrue("1.5x tracking ($largeFont15Tracking) must be < 0.25.em", largeFont15Tracking.value < 0.25f)
        assertTrue("2.0x tracking ($largeFont20Tracking) must be <= 1.5x tracking", largeFont20Tracking.value <= largeFont15Tracking.value)

        val ultraCompactTracking = resolveRuleAndRailTitleLetterSpacing(
            isWide = false,
            isSubscreen = true,
            collapseHeader = true,
            fontScale = 1.0f,
            isUltraCompactWidth = true,
        )
        assertTrue("Ultra-compact tracking ($ultraCompactTracking) must be < 0.25.em", ultraCompactTracking.value < 0.25f)

        for (invalidScale in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -1f)) {
            assertEquals(
                0.35.em,
                resolveRuleAndRailTitleLetterSpacing(
                    isWide = true,
                    isSubscreen = false,
                    collapseHeader = false,
                    fontScale = invalidScale,
                    isUltraCompactWidth = false,
                ),
            )
        }
    }

    @Test
    fun wide1024dpTopLevelTabAt1x_keeps035EmTrackingAndShowsTopDividerAndSubtitle() {
        val decoPalette = Palettes.byKey("deco")
        val ruleRailLayout = LayoutPacks.RULE_RAIL

        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = ruleRailLayout) {
                Box(Modifier.requiredSize(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            title = "Local Chat",
                            subtitle = "Welcome Island · 128,128",
                            isWide = true,
                            viewportWidthDp = 1024.dp,
                            subscreenHeader = null,
                        ),
                    ) {
                        Text("Wide chat body")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val titleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals("LOCAL CHAT", titleLayout.layoutInput.text.text)
        assertEquals(TextAlign.Center, titleLayout.layoutInput.style.textAlign)
        assertEquals(0.35.em, titleLayout.layoutInput.style.letterSpacing)
        assertFalse(
            "Wide 1024dp title 'LOCAL CHAT' must fit without visual overflow",
            titleLayout.hasVisualOverflow,
        )
        val subtitleLayout = textLayoutFor(hasTestTag("shell_rule_rail_subtitle"))
        assertEquals(TextAlign.Center, subtitleLayout.layoutInput.style.textAlign)
        assertFalse(
            "Wide 1024dp subtitle must fit without visual overflow",
            subtitleLayout.hasVisualOverflow,
        )
        composeRule.onNodeWithTag("shell_rule_rail_top_divider").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_rule_rail_subtitle").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").assertIsDisplayed()
    }

    @Test
    fun rootScreensAcrossBreakpoints_centerTitleAndSubtitleWithoutOverflowAndStartAlignWithParcelCluster() {
        val decoPalette = Palettes.byKey("deco")
        val ruleRailLayout = LayoutPacks.RULE_RAIL
        var isWide by mutableStateOf(false)
        var viewportWidth by mutableStateOf(360.dp)
        var viewportHeight by mutableStateOf(720.dp)
        var parcelStatus by mutableStateOf<ParcelStatusSnapshot?>(null)
        var onOpenParcelStatus by mutableStateOf<(() -> Unit)?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = ruleRailLayout) {
                Box(Modifier.requiredSize(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            title = "Local Chat",
                            subtitle = "Welcome Island · 128,128",
                            isWide = isWide,
                            viewportWidthDp = viewportWidth,
                            parcelStatus = parcelStatus,
                            onOpenParcelStatus = onOpenParcelStatus,
                        ),
                    ) {
                        Text("Symmetry body")
                    }
                }
            }
        }

        val rootViewports = listOf(
            Triple(false, 360.dp, 720.dp),
            Triple(true, 840.dp, 800.dp),
            Triple(true, 1280.dp, 800.dp),
        )
        for ((wide, width, height) in rootViewports) {
            composeRule.runOnUiThread {
                isWide = wide
                viewportWidth = width
                viewportHeight = height
                parcelStatus = null
                onOpenParcelStatus = null
            }
            composeRule.waitForIdle()

            val titleLayout = textLayoutFor(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasAnyAncestor(hasTestTag("shell_header_title_slot")),
            )
            val subtitleLayout = textLayoutFor(hasTestTag("shell_rule_rail_subtitle"))
            assertEquals("Root title at $width must be centered", TextAlign.Center, titleLayout.layoutInput.style.textAlign)
            assertEquals("Root subtitle at $width must be centered", TextAlign.Center, subtitleLayout.layoutInput.style.textAlign)
            assertFalse("Root title at $width must not overflow", titleLayout.hasVisualOverflow)
            assertFalse("Root subtitle at $width must not overflow", subtitleLayout.hasVisualOverflow)
        }

        // When parcel status cluster occupies the leading edge, both title and subtitle align to Start.
        composeRule.runOnUiThread {
            isWide = true
            viewportWidth = 1280.dp
            viewportHeight = 800.dp
            parcelStatus = ParcelStatusSnapshot(
                regionName = "Welcome Island",
                parcelName = "Plaza",
                maturityKind = RegionRatingKind.GENERAL,
                maturityBadge = "G",
                maturityLabel = "General",
                coordinates = Triple(128, 128, 25),
                activeRestrictions = emptyList(),
                hideLocation = false,
                isConnected = true,
            )
            onOpenParcelStatus = {}
        }
        composeRule.waitForIdle()

        val clusterTitleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        val clusterSubtitleLayout = textLayoutFor(hasTestTag("shell_rule_rail_subtitle"))
        assertEquals(TextAlign.Start, clusterTitleLayout.layoutInput.style.textAlign)
        assertEquals(TextAlign.Start, clusterSubtitleLayout.layoutInput.style.textAlign)
    }

    @Test
    fun portrait360dpAtLargeFontScales_collapsesHeaderTightensTrackingAndKeepsTitlesReadable() {
        val decoPalette = Palettes.byKey("deco")
        val ruleRailLayout = LayoutPacks.RULE_RAIL
        var fontScale by mutableFloatStateOf(1.5f)
        var activeSubscreen by mutableStateOf<ShellSubscreenHeader?>(null)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = decoPalette, layout = ruleRailLayout) {
                    Box(Modifier.requiredSize(width = 360.dp, height = 720.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LEFT_RAIL,
                            state = makeState(
                                title = "Local Chat",
                                subtitle = "Welcome Island · 128,128",
                                isWide = false,
                                viewportWidthDp = 360.dp,
                                subscreenHeader = activeSubscreen,
                            ),
                        ) {
                            Text("Large font body")
                        }
                    }
                }
            }
        }

        for (scale in listOf(1.5f, 2.0f)) {
            // Top-level tab
            composeRule.runOnUiThread {
                fontScale = scale
                activeSubscreen = null
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("shell_rule_rail_top_divider").assertCountEquals(0)
            composeRule.onAllNodesWithTag("shell_rule_rail_subtitle").assertCountEquals(0)
            composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").assertIsDisplayed()

            val headerBounds = composeRule.onNodeWithTag("shell_rule_rail_header_row").getUnclippedBoundsInRoot()
            val dividerBounds = composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").getUnclippedBoundsInRoot()
            assertTrue(
                "At ${scale}x top-level, bottom rule (${dividerBounds.bottom}) must overlay header row (${headerBounds.bottom})",
                dividerBounds.bottom <= headerBounds.bottom + 1.dp,
            )

            val topLevelTitleLayout = textLayoutFor(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasAnyAncestor(hasTestTag("shell_header_title_slot")),
            )
            assertEquals("LOCAL CHAT", topLevelTitleLayout.layoutInput.text.text)
            assertTrue(
                "At ${scale}x top-level, titleLetterSpacing (${topLevelTitleLayout.layoutInput.style.letterSpacing}) must be < 0.25.em",
                topLevelTitleLayout.layoutInput.style.letterSpacing.value < 0.25f,
            )
            assertFalse(
                "At ${scale}x 360dp, top-level title 'LOCAL CHAT' must fit without visual overflow",
                topLevelTitleLayout.hasVisualOverflow,
            )

            // Subscreen with back button
            composeRule.runOnUiThread {
                activeSubscreen = ShellSubscreenHeader(
                    title = "Inventory",
                    subtitle = "128 items",
                    onBack = {},
                    backButtonTestTag = "subscreen_back_button",
                )
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("shell_rule_rail_top_divider").assertCountEquals(0)
            composeRule.onAllNodesWithTag("shell_rule_rail_subtitle").assertCountEquals(0)
            composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").assertIsDisplayed()

            val subscreenTitleLayout = textLayoutFor(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasAnyAncestor(hasTestTag("shell_header_title_slot")),
            )
            assertEquals("INVENTORY", subscreenTitleLayout.layoutInput.text.text)
            assertTrue(
                "At ${scale}x subscreen, titleLetterSpacing (${subscreenTitleLayout.layoutInput.style.letterSpacing}) must be < 0.25.em",
                subscreenTitleLayout.layoutInput.style.letterSpacing.value < 0.25f,
            )
            assertFalse(
                "At ${scale}x 360dp, subscreen title 'INVENTORY' must fit without visual overflow",
                subscreenTitleLayout.hasVisualOverflow,
            )
        }
    }

    @Test
    fun ultraCompact320dpAt1x_collapsesHeaderTightensTrackingAndPreventsTitleOverflow() {
        val decoPalette = Palettes.byKey("deco")
        val ruleRailLayout = LayoutPacks.RULE_RAIL
        var activeSubscreen by mutableStateOf<ShellSubscreenHeader?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = ruleRailLayout) {
                Box(Modifier.requiredSize(width = 320.dp, height = 640.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            title = "Local Chat",
                            subtitle = "Welcome Island · 128,128",
                            isWide = false,
                            viewportWidthDp = 320.dp,
                            subscreenHeader = activeSubscreen,
                        ),
                    ) {
                        Text("Ultra-compact body")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // Top-level tab at 320dp 1.0x
        composeRule.onAllNodesWithTag("shell_rule_rail_top_divider").assertCountEquals(0)
        composeRule.onAllNodesWithTag("shell_rule_rail_subtitle").assertCountEquals(0)
        composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").assertIsDisplayed()

        val headerBounds = composeRule.onNodeWithTag("shell_rule_rail_header_row").getUnclippedBoundsInRoot()
        val dividerBounds = composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").getUnclippedBoundsInRoot()
        assertTrue(
            "At 320dp ultra-compact, bottom rule (${dividerBounds.bottom}) must overlay header row (${headerBounds.bottom})",
            dividerBounds.bottom <= headerBounds.bottom + 1.dp,
        )

        val topLevelTitleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals("LOCAL CHAT", topLevelTitleLayout.layoutInput.text.text)
        assertTrue(
            "At 320dp top-level, titleLetterSpacing (${topLevelTitleLayout.layoutInput.style.letterSpacing}) must be < 0.25.em",
            topLevelTitleLayout.layoutInput.style.letterSpacing.value < 0.25f,
        )
        assertFalse(
            "At 320dp 1.0x, top-level title 'LOCAL CHAT' must fit without visual overflow",
            topLevelTitleLayout.hasVisualOverflow,
        )

        // Subscreen with back button and return chip at 320dp 1.0x
        composeRule.runOnUiThread {
            activeSubscreen = ShellSubscreenHeader(
                title = "Inventory",
                subtitle = "128 items",
                onBack = {},
                backButtonTestTag = "subscreen_back_button",
                returnToTabLabel = "Chat",
                onReturnToTab = {},
            )
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("shell_rule_rail_top_divider").assertCountEquals(0)
        composeRule.onAllNodesWithTag("shell_rule_rail_subtitle").assertCountEquals(0)
        composeRule.onNodeWithTag("shell_rule_rail_bottom_header_divider").assertIsDisplayed()

        val subscreenTitleLayout = textLayoutFor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("shell_header_title_slot")),
        )
        assertEquals("INVENTORY", subscreenTitleLayout.layoutInput.text.text)
        assertTrue(
            "At 320dp subscreen, titleLetterSpacing (${subscreenTitleLayout.layoutInput.style.letterSpacing}) must be < 0.25.em",
            subscreenTitleLayout.layoutInput.style.letterSpacing.value < 0.25f,
        )
        assertFalse(
            "At 320dp 1.0x, subscreen title 'INVENTORY' must fit without visual overflow",
            subscreenTitleLayout.hasVisualOverflow,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun bottomHeaderDivider_resolvesLookHeaderDividerColorAcrossTerminalCrtAndChamferLooks() {
        val decoPalette = Palettes.byKey("deco")
        val terminalLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_TERMINAL }
        val chamferLayout = LayoutPacks.ALL.first { it.look.card == CardStyle.CHAMFER }

        var activeLayout by mutableStateOf(terminalLayout)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedOutlineVariant by mutableStateOf(Color.Unspecified)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = decoPalette, layout = activeLayout) {
                capturedLook = LocalLinkpointLook.current
                capturedOutlineVariant = MaterialTheme.colorScheme.outlineVariant
                Box(Modifier.requiredSize(width = 360.dp, height = 720.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LEFT_RAIL,
                        state = makeState(
                            title = "Local Chat",
                            subtitle = "Welcome Island · 128,128",
                            isWide = false,
                            viewportWidthDp = 360.dp,
                        ),
                    ) {
                        Text("Divider test body")
                    }
                }
            }
        }

        fun captureTagBitmap(tag: String): Bitmap {
            composeRule.waitForIdle()
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val fullBitmap = createBitmap(
                width = rootView.width.coerceAtLeast(1),
                height = rootView.height.coerceAtLeast(1),
                config = Bitmap.Config.ARGB_8888,
            )
            composeRule.runOnIdle {
                rootView.draw(Canvas(fullBitmap))
            }
            val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
            val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
            val right = bounds.right.roundToInt().coerceIn(left + 1, fullBitmap.width)
            val bottom = bounds.bottom.roundToInt().coerceIn(top + 1, fullBitmap.height)
            return Bitmap.createBitmap(fullBitmap, left, top, right - left, bottom - top)
        }

        for (layout in listOf(terminalLayout, chamferLayout)) {
            composeRule.runOnUiThread {
                activeLayout = layout
            }
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook) { "Expected ResolvedLook for ${layout.key}" }
            if (layout == terminalLayout) {
                assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)
            }
            val expectedDividerColor = resolveThemedDividerStyle(look = look).color
            assertNotEquals(
                "Test precondition: ${layout.key} headerDividerColor must differ from outlineVariant",
                capturedOutlineVariant,
                expectedDividerColor,
            )

            val bitmap = captureTagBitmap("shell_rule_rail_bottom_header_divider")
            val samplePixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            assertEquals(
                "shell_rule_rail_bottom_header_divider under ${layout.key} must render resolveThemedDividerStyle color rather than outlineVariant",
                expectedDividerColor.toArgb(),
                samplePixel,
            )
        }
    }
}
