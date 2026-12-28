package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RuleAndRailShellHeaderRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        title: String = "Local Chat",
        subtitle: String = "Welcome Island · 128,128",
        isWide: Boolean = false,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp = 360.dp,
        subscreenHeader: ShellSubscreenHeader? = null,
    ): ShellChromeState = ShellChromeState(
        title = title,
        subtitle = subtitle,
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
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

        // Wide subscreen: uppercase title, TextAlign.Start, 0.25.em tracking, single centered group subtitle.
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
        assertEquals(TextAlign.Center, subtitleLayout.layoutInput.style.textAlign)
        assertEquals(0.16.em, subtitleLayout.layoutInput.style.letterSpacing)
        assertEquals(
            ColorContrast.ensureMinContrast(decoCs.onSurfaceVariant, decoCs.surface, ColorContrast.WCAG_AA_TEXT),
            subtitleLayout.layoutInput.style.color,
        )
        composeRule.onAllNodes(hasText("WELCOME ISLAND", substring = true, ignoreCase = true)).assertCountEquals(0)
        composeRule.onNodeWithTag("group_detail_back_button").assertIsDisplayed()

        // Compact 360dp subscreen keeps 0.25.em tracking and single centered group subtitle.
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
        assertEquals(TextAlign.Start, titleLayout.layoutInput.style.textAlign)
        assertEquals(0.25.em, titleLayout.layoutInput.style.letterSpacing)
        assertFalse(
            "Standard tab title 'LOCAL CHAT' must fit without ellipsis at 360dp with 0.25.em tracking",
            titleLayout.hasVisualOverflow,
        )

        val subtitleLayout = textLayoutFor(hasTestTag("shell_rule_rail_subtitle"))
        assertEquals("WELCOME ISLAND · 128,128", subtitleLayout.layoutInput.text.text)
        assertEquals(TextAlign.Center, subtitleLayout.layoutInput.style.textAlign)
        assertEquals(0.16.em, subtitleLayout.layoutInput.style.letterSpacing)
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
}
