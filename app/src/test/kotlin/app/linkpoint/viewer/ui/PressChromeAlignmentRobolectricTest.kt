package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewBarWidthPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_FOOTER_ACTION_ROW_TAG
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.sectionTitleDividerStyle
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class PressChromeAlignmentRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun makePressShellState(
        host: ViewerHost,
        isWide: Boolean,
        selected: NavDestination,
        subscreenHeader: ShellSubscreenHeader? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        subscreenHeader = subscreenHeader,
    )

    private fun extractFontFamilies(node: SemanticsNode): List<FontFamily?> {
        val getTextLayoutResult = node.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult) { null }
            ?.action ?: return emptyList()
        val results = mutableListOf<TextLayoutResult>()
        val _ = getTextLayoutResult(results)
        return results.map { it.layoutInput.style.fontFamily }
    }

    @Test
    fun pressCompactShellRendersHairlineUnderlineBelowActiveTabLabel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_EDITORIAL,
                    state = makePressShellState(
                        host = app.host,
                        isWide = false,
                        selected = NavDestination.CHAT,
                    ),
                ) {}
            }
        }
        composeRule.waitForIdle()

        val activeTabNode = composeRule.onNodeWithTag("nav_tab_chat")
        val _ = activeTabNode.assertIsDisplayed()
        val tabBounds = activeTabNode.getUnclippedBoundsInRoot()
        assertTrue("Compact Press tab width must be >= 48.dp, got ${tabBounds.width}", tabBounds.width >= 48.dp)
        assertTrue("Compact Press tab height must be >= 48.dp, got ${tabBounds.height}", tabBounds.height >= 48.dp)

        val underlineNode = composeRule.onNodeWithTag("press_compact_tab_underline_chat", useUnmergedTree = true)
        val _ = underlineNode.assertExists()
        composeRule.onNodeWithTag("press_compact_tab_underline_people", useUnmergedTree = true).assertDoesNotExist()

        val underlineBounds = underlineNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Press compact underline height must be in 1.dp..1.5.dp, got ${underlineBounds.height}",
            underlineBounds.height in 0.9.dp..1.6.dp,
        )
        val labelBounds = composeRule.onNodeWithText("Chat", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Press compact underline (${underlineBounds.top}) must sit below the tab label (${labelBounds.bottom})",
            underlineBounds.top >= labelBounds.bottom - 1.dp,
        )
    }

    @Test
    fun pressCompactShellScalesActiveTabUnderlineTo2DpInHighContrast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
                highContrastOverride = true,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_EDITORIAL,
                    state = makePressShellState(
                        host = app.host,
                        isWide = false,
                        selected = NavDestination.CHAT,
                    ),
                ) {}
            }
        }
        composeRule.waitForIdle()

        val activeTabNode = composeRule.onNodeWithTag("nav_tab_chat")
        val _ = activeTabNode.assertIsDisplayed()
        val tabBounds = activeTabNode.getUnclippedBoundsInRoot()
        assertTrue("Compact Press tab width must be >= 48.dp, got ${tabBounds.width}", tabBounds.width >= 48.dp)
        assertTrue("Compact Press tab height must be >= 48.dp, got ${tabBounds.height}", tabBounds.height >= 48.dp)

        val underlineNode = composeRule.onNodeWithTag("press_compact_tab_underline_chat", useUnmergedTree = true)
        val _ = underlineNode.assertExists()
        composeRule.onNodeWithTag("press_compact_tab_underline_people", useUnmergedTree = true).assertDoesNotExist()

        val underlineBounds = underlineNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Press compact high-contrast underline height must be 2.dp, got ${underlineBounds.height}",
            underlineBounds.height in 1.9.dp..2.1.dp,
        )
        val labelBounds = composeRule.onNodeWithText("Chat", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Press compact high-contrast underline (${underlineBounds.top}) must sit below the tab label (${labelBounds.bottom})",
            underlineBounds.top >= labelBounds.bottom - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressWideRailRendersDestinationLinksInSerifBodyFontFamily() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_EDITORIAL,
                    state = makePressShellState(
                        host = app.host,
                        isWide = true,
                        selected = NavDestination.CHAT,
                    ),
                ) {}
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_press_rail").assertIsDisplayed()
        val railTabNode = composeRule.onNodeWithTag("nav_tab_chat").fetchSemanticsNode()
        val families = extractFontFamilies(railTabNode)
        assertTrue(
            "Expected Press wide rail link to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $families",
            families.contains(LayoutPacks.PRESS.bodyFontFamily),
        )
    }

    @Test
    fun pressLoginScreenExposesEditorialHeaderTagAndSerifMastheadStyles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.PRESS.key)

        composeRule.setContent {
            LinkpointApp(app.host)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_header_editorial").assertExists()

        val brandNodes = composeRule.onAllNodesWithText("Linkpoint", substring = true)
            .fetchSemanticsNodes()
        assertTrue("Expected Linkpoint login brand title node", brandNodes.isNotEmpty())
        val brandFamilies = brandNodes.flatMap { extractFontFamilies(it) }
        assertTrue(
            "Expected Press login brand title to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $brandFamilies",
            brandFamilies.contains(LayoutPacks.PRESS.bodyFontFamily),
        )
    }

    @Test
    fun sectionTitleDividerStyleMapsBottomEditorialToDoubleEditorialAndKeepsLeftRailArtDeco() {
        assertEquals(ThemedDividerStyle.DOUBLE_EDITORIAL, sectionTitleDividerStyle(NavChrome.BOTTOM_EDITORIAL))
        assertNull(sectionTitleDividerStyle(NavChrome.LEFT_RAIL))
        assertEquals(ThemedDividerStyle.SINGLE, sectionTitleDividerStyle(NavChrome.WIN95_CLASSIC))
        assertEquals(ThemedDividerStyle.SINGLE, sectionTitleDividerStyle(NavChrome.SWISS_GRID))
        assertNull(sectionTitleDividerStyle(NavChrome.BOTTOM_DOCK))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ThemedSectionTitle(title = "Editorial Dispatch")
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Editorial Dispatch").assertExists()
    }

    @Test
    fun pressLiveDesignPreviewCardUsesQuietFramingSerifMastheadAndTwoFloatWireframeRadius() {
        val palette = Palettes.ALL.first()
        val pressCs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, pressCs, pressExtra)
        val pressTypography = LayoutPacks.typographyFor(LayoutPacks.PRESS)

        assertEquals(PreviewCardChrome.SWISS_HAIRLINE, LookResolver.previewCardChromeFor(LayoutPacks.PRESS))
        assertTrue(previewCardUsesEditorialInkRules(pressLook.previewCardChrome, LayoutPacks.PRESS.navChrome))
        assertEquals(Color.Transparent, previewCardInnerContainerColor(useEditorialInkRules = true, colorScheme = pressCs))
        assertNull(previewCardInnerBorder(useEditorialInkRules = true, previewLook = pressLook, colorScheme = pressCs))
        assertEquals(
            pressCs.surfaceBright.copy(alpha = 0.85f),
            previewCardInnerContainerColor(useEditorialInkRules = false, colorScheme = pressCs),
        )
        assertNotNull(previewCardInnerBorder(useEditorialInkRules = false, previewLook = pressLook, colorScheme = pressCs))
        assertEquals(
            LayoutPacks.editorialMastheadTitleStyle(LayoutPacks.PRESS, pressTypography),
            previewCardTitleStyle(useEditorialInkRules = true, activeLayout = LayoutPacks.PRESS, typography = pressTypography),
        )
        assertEquals(CornerRadius(2f, 2f), wireframeOuterCornerRadius(NavChrome.BOTTOM_EDITORIAL))

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.PRESS.key)
        app.host.setPalette(palette.key)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.PRESS) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_editorial_frame").assertExists()
        composeRule.onNodeWithTag("appearance_live_preview_top_rule").assertDoesNotExist()
        val titleNode = composeRule.onNodeWithTag("appearance_live_preview_title").fetchSemanticsNode()
        val titleFamilies = extractFontFamilies(titleNode)
        assertTrue(
            "Expected Press preview title to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $titleFamilies",
            titleFamilies.contains(LayoutPacks.PRESS.bodyFontFamily),
        )
    }

    private fun extractTextLayoutResults(node: SemanticsNode): List<TextLayoutResult> {
        val getTextLayoutResult = node.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult) { null }
            ?.action ?: return emptyList()
        val results = mutableListOf<TextLayoutResult>()
        val _ = getTextLayoutResult(results)
        return results
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressWideRailRendersActiveIndicatorBarAndScalesWidthInHighContrast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
                highContrastOverride = false,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_EDITORIAL,
                    state = makePressShellState(
                        host = app.host,
                        isWide = true,
                        selected = NavDestination.CHAT,
                    ),
                ) {}
            }
        }
        composeRule.waitForIdle()

        val indicatorNode = composeRule.onNodeWithTag("press_rail_tab_indicator_chat", useUnmergedTree = true)
        val _ = indicatorNode.assertExists()
        composeRule.onNodeWithTag("press_rail_tab_indicator_people", useUnmergedTree = true).assertDoesNotExist()

        val indicatorBounds = indicatorNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Press wide rail standard indicator width must be 2.dp, got ${indicatorBounds.width}",
            indicatorBounds.width in 1.9.dp..2.1.dp,
        )
        assertTrue(
            "Press wide rail indicator height must be 20.dp, got ${indicatorBounds.height}",
            indicatorBounds.height in 19.5.dp..20.5.dp,
        )
        val labelBounds = composeRule.onNodeWithText("Chat", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Press wide rail indicator (${indicatorBounds.right}) must sit to the left of label (${labelBounds.left})",
            indicatorBounds.right <= labelBounds.left + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressWideRailActiveIndicatorScalesTo3DpInHighContrast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("paper"),
                layout = LayoutPacks.PRESS,
                highContrastOverride = true,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_EDITORIAL,
                    state = makePressShellState(
                        host = app.host,
                        isWide = true,
                        selected = NavDestination.CHAT,
                    ),
                ) {}
            }
        }
        composeRule.waitForIdle()

        val indicatorNode = composeRule.onNodeWithTag("press_rail_tab_indicator_chat", useUnmergedTree = true)
        val _ = indicatorNode.assertExists()
        composeRule.onNodeWithTag("press_rail_tab_indicator_people", useUnmergedTree = true).assertDoesNotExist()

        val indicatorBounds = indicatorNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Press wide rail High Contrast indicator width must be 3.dp, got ${indicatorBounds.width}",
            indicatorBounds.width in 2.9.dp..3.1.dp,
        )
        assertTrue(
            "Press wide rail High Contrast indicator height must be 20.dp, got ${indicatorBounds.height}",
            indicatorBounds.height in 19.5.dp..20.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pressWideRailContentsHeaderRemainsSingleLineAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.byKey("paper"), layout = LayoutPacks.PRESS) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_EDITORIAL,
                        state = makePressShellState(
                            host = app.host,
                            isWide = true,
                            selected = NavDestination.CHAT,
                        ),
                    ) {}
                }
            }
        }
        composeRule.waitForIdle()

        val contentsNode = composeRule.onNodeWithText("CONTENTS", useUnmergedTree = true)
        val _ = contentsNode.assertIsDisplayed()
        val layoutResults = extractTextLayoutResults(contentsNode.fetchSemanticsNode())
        assertTrue("Expected text layout result for CONTENTS header", layoutResults.isNotEmpty())
        assertEquals(
            "Press wide rail CONTENTS header must stay single-line at 1.5x font scale",
            1,
            layoutResults.first().lineCount,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pressCompactScrollableUnderlineScalesBeyond32DpAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_EDITORIAL,
                        state = makePressShellState(
                            host = app.host,
                            isWide = false,
                            selected = NavDestination.INVENTORY,
                        ),
                    ) {}
                }
            }
        }
        composeRule.waitForIdle()

        val activeTabNode = composeRule.onNodeWithTag("nav_tab_inventory")
        val _ = activeTabNode.assertIsDisplayed()
        val tabBounds = activeTabNode.getUnclippedBoundsInRoot()

        val underlineNode = composeRule.onNodeWithTag("press_compact_tab_underline_inventory", useUnmergedTree = true)
        val _ = underlineNode.assertExists()
        val underlineBounds = underlineNode.getUnclippedBoundsInRoot()

        assertTrue(
            "Press scrollable compact underline width at 1.5x font scale must exceed 32.dp, got ${underlineBounds.width} (tab width=${tabBounds.width})",
            underlineBounds.width > 32.dp,
        )
        assertTrue(
            "Press scrollable compact underline width (${underlineBounds.width}) must stay within tab width (${tabBounds.width})",
            underlineBounds.width <= tabBounds.width,
        )
    }

    private fun setPressContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
            ) {
                content()
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressThemedToolPanelAlignsHeaderTitleAndActionsWithBodyAndFooterWithinOneDp() {
        setPressContent {
            Box(modifier = Modifier.fillMaxSize()) {
                ThemedToolPanel(
                    title = "Editorial Panel",
                    subtitle = "Column alignment check",
                    subtitleTestTag = "press_panel_subtitle",
                    onClose = {},
                    closeTestTag = "press_panel_close",
                    headerActions = {
                        ThemedButton(
                            onClick = {},
                            modifier = Modifier.testTag("press_panel_header_action"),
                        ) {
                            Text("Action")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    footer = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("press_panel_footer_probe"),
                        ) {
                            Text("Footer")
                        }
                    },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("press_panel_body_probe"),
                    ) {
                        Text("Body")
                    }
                }
            }
        }

        val headerChromeBounds = composeRule.onNodeWithTag("tool_panel_chrome_header").getUnclippedBoundsInRoot()
        val headerContentBounds = composeRule.onNodeWithTag("tool_panel_chrome_header_content").getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithText("Editorial Panel", substring = true).getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("press_panel_close").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("press_panel_body_probe").getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("press_panel_footer_probe").getUnclippedBoundsInRoot()

        val headerChromeWidth = headerChromeBounds.right - headerChromeBounds.left
        val headerContentWidth = headerContentBounds.right - headerContentBounds.left
        val bodyWidth = bodyBounds.right - bodyBounds.left
        val footerWidth = footerBounds.right - footerBounds.left

        assertTrue(
            "Header chrome background should remain full-width on 1024dp viewport (got $headerChromeWidth)",
            headerChromeWidth >= 900.dp,
        )
        assertTrue(
            "Header content column should be clamped to 520dp Press measure (got $headerContentWidth)",
            abs(headerContentWidth.value - 520f) <= 1.0f,
        )
        assertTrue(
            "Body column should be clamped within 520dp Press measure (got $bodyWidth)",
            bodyWidth <= 520.dp + 1.dp,
        )
        assertTrue(
            "Footer column should be clamped within 520dp Press measure (got $footerWidth)",
            footerWidth <= 520.dp + 1.dp,
        )
        assertTrue(
            "Header content center must align within 1dp of body center",
            abs(((headerContentBounds.left + headerContentBounds.right).value / 2f) - ((bodyBounds.left + bodyBounds.right).value / 2f)) <= 1.0f,
        )
        assertTrue(
            "Footer left (${footerBounds.left}) must align within 1dp of body left (${bodyBounds.left})",
            abs(footerBounds.left.value - bodyBounds.left.value) <= 1.0f,
        )
        assertTrue(
            "Header title left (${titleBounds.left}) must stay inside the centered 520dp header column (${headerContentBounds.left}..${headerContentBounds.right})",
            titleBounds.left >= headerContentBounds.left - 1.dp && titleBounds.left <= bodyBounds.left + 1.dp,
        )
        assertTrue(
            "Header close right (${closeBounds.right}) must stay inside the centered 520dp header column (${headerContentBounds.left}..${headerContentBounds.right})",
            closeBounds.right <= headerContentBounds.right + 1.dp && closeBounds.right >= bodyBounds.right - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonPressPackAndWidePoliciesKeepFullWidthHeadersAndBodies() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                ThemedToolPanel(
                    title = "Default Pack Panel",
                    onClose = {},
                    closeTestTag = "default_panel_close",
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("default_panel_body"),
                    ) {
                        Text("Wide Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val defaultBodyBounds = composeRule.onNodeWithTag("default_panel_body").getUnclippedBoundsInRoot()
        val defaultCloseBounds = composeRule.onNodeWithTag("default_panel_close").getUnclippedBoundsInRoot()
        assertTrue(
            "Non-Press layout pack should remain wider than 520dp (got ${defaultBodyBounds.right - defaultBodyBounds.left})",
            (defaultBodyBounds.right - defaultBodyBounds.left) > 700.dp,
        )
        assertTrue(
            "Non-Press close button should stay near right edge (got ${defaultCloseBounds.right})",
            defaultCloseBounds.right > 900.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressWideGridPolicyKeepsFullWidthHeaderAndBody() {
        setPressContent {
            ThemedToolPanel(
                title = "Wide Grid Panel",
                widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
                onClose = {},
                closeTestTag = "wide_grid_close",
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("wide_grid_body"),
                ) {
                    Text("Grid Content")
                }
            }
        }

        val bodyBounds = composeRule.onNodeWithTag("wide_grid_body").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("wide_grid_close").getUnclippedBoundsInRoot()
        assertTrue(
            "WIDE_GRID body should bypass 520dp Press measure (got ${bodyBounds.right - bodyBounds.left})",
            (bodyBounds.right - bodyBounds.left) > 700.dp,
        )
        assertTrue(
            "WIDE_GRID header close button should remain full-width (got ${closeBounds.right})",
            closeBounds.right > 900.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land", fontScale = 2.0f)
    fun pressHeaderUsesCompactTwoRowLayoutAt2xFontScaleWhenClampedTo520dp() {
        setPressContent {
            ThemedToolPanel(
                title = "Long Press Header",
                headerActions = {
                    ThemedButton(
                        onClick = {},
                        modifier = Modifier.testTag("press_2x_action"),
                    ) {
                        Text("Inspect")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("press_2x_body"),
                ) {
                    Text("Body")
                }
            }
        }

        val headerContentBounds = composeRule.onNodeWithTag("tool_panel_chrome_header_content").getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithText("Long Press Header", substring = true).getUnclippedBoundsInRoot()
        val actionBounds = composeRule.onNodeWithTag("press_2x_action").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("press_2x_body").getUnclippedBoundsInRoot()

        assertTrue(
            "At 2.0x fontScale under 520dp Press clamp, action (${actionBounds.top}) should wrap below title (${titleBounds.bottom})",
            actionBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "Wrapped action right (${actionBounds.right}) must stay inside the centered 520dp header column (${headerContentBounds.right}, body right=${bodyBounds.right})",
            actionBounds.right <= headerContentBounds.right + 1.dp && actionBounds.right >= bodyBounds.right - 1.dp,
        )
    }

    @Test
    fun resolveAdaptiveSheetSpecCapsBottomSheetToPressMeasureAndPreservesNonPress() {
        val pressMeasure = LayoutPacks.PRESS.look.measure
        assertEquals(520.dp, pressMeasure)

        for (archetype in AdaptiveSheetArchetype.entries) {
            val pressCompact = resolveAdaptiveSheetSpec(
                windowWidthDp = 800.dp,
                archetype = archetype,
                windowHeightDp = 400.dp,
                lookMeasure = pressMeasure,
            )
            assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, pressCompact.presentation)
            assertEquals(520.dp, pressCompact.maxWidth)
            assertFalse(pressCompact.twoColumn)

            val nonPressCompact = resolveAdaptiveSheetSpec(
                windowWidthDp = 800.dp,
                archetype = archetype,
                windowHeightDp = 400.dp,
                lookMeasure = null,
            )
            assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, nonPressCompact.presentation)
            assertEquals(Dp.Unspecified, nonPressCompact.maxWidth)
            assertFalse(nonPressCompact.twoColumn)
        }

        val pressDefault = resolveAdaptiveSheetSpec(
            windowWidthDp = 1024.dp,
            archetype = AdaptiveSheetArchetype.DEFAULT,
            windowHeightDp = 768.dp,
            lookMeasure = pressMeasure,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, pressDefault.presentation)
        assertEquals(520.dp, pressDefault.maxWidth)

        val nonPressDefault = resolveAdaptiveSheetSpec(
            windowWidthDp = 1024.dp,
            archetype = AdaptiveSheetArchetype.DEFAULT,
            windowHeightDp = 768.dp,
            lookMeasure = null,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, nonPressDefault.presentation)
        assertEquals(Dp.Unspecified, nonPressDefault.maxWidth)

        val pressNarrowWide = resolveAdaptiveSheetSpec(
            windowWidthDp = 560.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            windowHeightDp = 800.dp,
            lookMeasure = pressMeasure,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, pressNarrowWide.presentation)
        assertEquals(520.dp, pressNarrowWide.maxWidth)

        val pressFoldableCompact = resolveAdaptiveSheetSpec(
            windowWidthDp = 800.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            windowHeightDp = 400.dp,
            safePaneWidthDp = 380.dp,
            lookMeasure = pressMeasure,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, pressFoldableCompact.presentation)
        assertEquals(380.dp, pressFoldableCompact.maxWidth)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun pressModalBottomSheetClampsCompactHeightWideViewportTo520dp() {
        RuntimeEnvironment.setQualifiers("w800dp-h400dp-land")
        setPressContent {
            ThemedBottomSheet(
                onDismissRequest = {},
                title = "Compact Sheet",
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("compact_sheet_body"),
                ) {
                    Text("Compact content")
                }
            }
        }

        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        val sheetWidth = sheetBounds.right - sheetBounds.left
        assertTrue(
            "Compact-height Press ModalBottomSheet should be capped at 520dp (got $sheetWidth)",
            sheetWidth <= 520.dp + 1.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressDefaultModalBottomSheetClampsTo520dpOnWideViewport() {
        setPressContent {
            ThemedBottomSheet(
                onDismissRequest = {},
                title = "Default Sheet",
                archetype = AdaptiveSheetArchetype.DEFAULT,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("default_sheet_body"),
                ) {
                    Text("Default sheet content")
                }
            }
        }

        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        val sheetWidth = sheetBounds.right - sheetBounds.left
        assertTrue(
            "DEFAULT Press ModalBottomSheet should be capped at 520dp on 1024dp viewport (got $sheetWidth)",
            sheetWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun reclassifiedPresenceSettingsDialogClampsToPressMeasureOnDesktop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            PresenceSettingsDialog(
                host = app.host,
                onDismiss = {},
            )
        }
        val bounds = composeRule.onNodeWithTag("presence_settings_dialog").getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "PresenceSettingsDialog should stay within 520dp Press measure (got $width)",
            width <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun reclassifiedRoleEditorDialogClampsToPressMeasureOnDesktop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            RoleEditorDialog(
                host = app.host,
                groupId = UUID.fromString("50000000-0000-0000-0000-000000000001"),
                existingRole = null,
                isOwnersRole = false,
                effectivePowers = GroupPowers.ROLE_CREATE or GroupPowers.ROLE_PROPERTIES,
                onDismiss = {},
            )
        }
        val bounds = composeRule.onNodeWithTag("group_role_name_input").getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "RoleEditorDialog content should stay within 520dp Press measure (got $width)",
            width <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun reclassifiedEditGroupInfoDialogClampsToPressMeasureOnDesktop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val group = GroupInfo(
            id = UUID.fromString("50000000-0000-0000-0000-000000000002"),
            name = "Press Guild",
            acceptNotices = true,
        )
        setPressContent {
            EditGroupInfoDialog(
                host = app.host,
                group = group,
                profile = null,
                onDismiss = {},
            )
        }
        val bounds = composeRule.onNodeWithTag("group_edit_charter_input").getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "EditGroupInfoDialog content should stay within 520dp Press measure (got $width)",
            width <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun reclassifiedCreateGroupDialogClampsToPressMeasureOnDesktop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            CreateGroupDialog(
                host = app.host,
                onDismiss = {},
            )
        }
        val bounds = composeRule.onNodeWithTag("group_create_name_input").getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "CreateGroupDialog content should stay within 520dp Press measure (got $width)",
            width <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun reclassifiedLandWatchdogDialogClampsToPressMeasureOnDesktop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            ParcelGeneralLandWatchdogAction(host = app.host)
        }
        val _ = composeRule.onNodeWithTag("parcel_general_land_watchdog_button").performClick()
        composeRule.waitForIdle()

        val bounds = composeRule.onNodeWithTag("parcel_land_watchdog_dialog").getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "ParcelGeneralLandWatchdogAction dialog should stay within 520dp Press measure (got $width)",
            width <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun reclassifiedRoutinesDialogAndRuleEditorSheetClampToPressMeasureOnDesktop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            RoutinesAndRulesDialog(
                host = app.host,
                onDismiss = {},
            )
        }
        val dialogBounds = composeRule.onNodeWithTag("routines_rules_dialog").getUnclippedBoundsInRoot()
        val dialogWidth = dialogBounds.right - dialogBounds.left
        assertTrue(
            "RoutinesAndRulesDialog should stay within 520dp Press measure (got $dialogWidth)",
            dialogWidth <= 520.dp + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("routines_rules_new_button").performClick()
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("rule_editor_sheet").getUnclippedBoundsInRoot()
        val sheetWidth = sheetBounds.right - sheetBounds.left
        assertTrue(
            "AutomationRuleEditorSheet should stay within 520dp Press measure (got $sheetWidth)",
            sheetWidth <= 520.dp + 1.dp,
        )
        val inputBounds = composeRule.onNodeWithTag("rule_editor_name_input").getUnclippedBoundsInRoot()
        val inputWidth = inputBounds.right - inputBounds.left
        assertTrue(
            "AutomationRuleEditorSheet form input should stay within 520dp Press measure (got $inputWidth)",
            inputWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun reclassifiedRoutineBuilderSheetClampsToPressMeasureOnDesktop() {
        setPressContent {
            RoutineBuilderSheet(
                initialRoutine = null,
                availableAoSetNames = emptyList(),
                availableOutfits = emptyList(),
                availableLandmarks = emptyList(),
                onDismiss = {},
                onSave = {},
            )
        }
        val sheetBounds = composeRule.onNodeWithTag("routine_builder_sheet").getUnclippedBoundsInRoot()
        val sheetWidth = sheetBounds.right - sheetBounds.left
        assertTrue(
            "RoutineBuilderSheet should stay within 520dp Press measure (got $sheetWidth)",
            sheetWidth <= 520.dp + 1.dp,
        )
        val inputBounds = composeRule.onNodeWithTag("routine_builder_name_input").getUnclippedBoundsInRoot()
        val inputWidth = inputBounds.right - inputBounds.left
        assertTrue(
            "RoutineBuilderSheet form input should stay within 520dp Press measure (got $inputWidth)",
            inputWidth <= 520.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun reclassifiedRoutineBuilderSheetRemainsUsableOn360dpCompactPhoneUnderPress() {
        setPressContent {
            RoutineBuilderSheet(
                initialRoutine = null,
                availableAoSetNames = emptyList(),
                availableOutfits = emptyList(),
                availableLandmarks = emptyList(),
                onDismiss = {},
                onSave = {},
            )
        }
        val _ = composeRule.onNodeWithTag("routine_builder_name_input").assertIsDisplayed()
        val inputBounds = composeRule.onNodeWithTag("routine_builder_name_input").getUnclippedBoundsInRoot()
        assertTrue(
            "RoutineBuilderSheet input should fit within 360dp compact phone (got ${inputBounds.right - inputBounds.left})",
            (inputBounds.right - inputBounds.left) <= 360.dp,
        )
        assertTrue(
            "RoutineBuilderSheet input should have usable width on 360dp phone (got ${inputBounds.right - inputBounds.left})",
            (inputBounds.right - inputBounds.left) >= 240.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun reclassifiedPresenceSettingsDialogRemainsUsableOn360dpCompactPhoneUnderPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            PresenceSettingsDialog(
                host = app.host,
                onDismiss = {},
            )
        }
        val _ = composeRule.onNodeWithTag("presence_settings_close").assertIsDisplayed()
        val dialogBounds = composeRule.onNodeWithTag("presence_settings_dialog").getUnclippedBoundsInRoot()
        assertTrue(
            "PresenceSettingsDialog should fit within 360dp compact phone (got ${dialogBounds.right - dialogBounds.left})",
            (dialogBounds.right - dialogBounds.left) <= 360.dp,
        )
    }

    private val nonPressPack by lazy { LayoutPacks.ALL.first { it.look.measure == null } }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    private fun assertHorizontallyCenteredWithinMeasure(
        bounds: DpRect,
        rootBounds: DpRect,
        label: String,
        maxMeasureDp: Float = 520f,
    ) {
        val width = bounds.width.value
        assertTrue(
            "Expected $label width ($width dp) to be > 0 and <= $maxMeasureDp dp",
            width > 0f && width <= maxMeasureDp + 1f,
        )
        val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
        val nodeCenterX = (bounds.left.value + bounds.right.value) / 2f
        assertTrue(
            "Expected $label center ($nodeCenterX dp) to be centered on root ($rootCenterX dp)",
            abs(nodeCenterX - rootCenterX) <= 4f,
        )
    }

    private fun assertWithinCenteredColumn(
        bounds: DpRect,
        rootBounds: DpRect,
        label: String,
        measureDp: Float = 520f,
    ) {
        val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
        val columnLeft = rootCenterX - measureDp / 2f
        val columnRight = rootCenterX + measureDp / 2f
        assertTrue(
            "Expected $label left (${bounds.left.value} dp) >= column left ($columnLeft dp)",
            bounds.left.value >= columnLeft - 2f,
        )
        assertTrue(
            "Expected $label right (${bounds.right.value} dp) <= column right ($columnRight dp)",
            bounds.right.value <= columnRight + 2f,
        )
    }

    private fun seededInventoryState(): InventoryState {
        val rootId = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val clothingId = UUID.fromString("10000000-0000-0000-0000-000000000002")
        return InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1, 0),
            ),
            items = linkedMapOf(
                rootId to emptyList(),
                clothingId to emptyList(),
            ),
            loaded = setOf(rootId, clothingId),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersInventoryEmptyAndListModeWithin520dpWhileGridExpands() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", InventoryState())

        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
        var layoutMode by mutableStateOf(InventoryLayoutMode.LIST)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                key(layoutMode) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val emptyBounds = composeRule.onNodeWithTag("inventory_screen_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(emptyBounds, rootBounds, "Press empty inventory state")

        setSessionFlow(host.session, "_inventory", seededInventoryState())
        composeRule.waitForIdle()

        val listBounds = composeRule.onNodeWithTag("inventory_screen_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(listBounds, rootBounds, "Press inventory list mode")

        composeRule.runOnIdle {
            host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
            layoutMode = InventoryLayoutMode.GRID
        }
        composeRule.waitForIdle()

        val gridBounds = composeRule.onNodeWithTag("inventory_screen_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Press inventory grid mode width (${gridBounds.width.value} dp) to exceed 520 dp and fill wide viewport",
            gridBounds.width.value >= rootBounds.width.value - 4f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonPressPackKeepsInventoryListModeAt840dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", seededInventoryState())
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = nonPressPack) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val listBounds = composeRule.onNodeWithTag("inventory_screen_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press inventory list width (${listBounds.width.value} dp) to exceed 520 dp and stay <= 840 dp",
            listBounds.width.value > 520f && listBounds.width.value <= 840f + 1f,
        )
        assertHorizontallyCenteredWithinMeasure(
            bounds = listBounds,
            rootBounds = rootBounds,
            label = "non-Press inventory list mode",
            maxMeasureDp = 840f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersSoundScreenTabStripWithin520dpAndNonPressAllowsUpTo760dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeLayout by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                Box(Modifier.fillMaxSize()) {
                    SubViewBarHost(
                        host = app.host,
                        screenKey = ScreenSubViewRegistry.SCREEN_SOUND,
                        hideOnLcars = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val pressMixerBounds = composeRule.onNodeWithTag("sound_screen_tab_mixer", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val pressAlertsBounds = composeRule.onNodeWithTag("sound_screen_tab_alerts", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val pressStripBounds = DpRect(
            left = pressMixerBounds.left,
            top = pressMixerBounds.top,
            right = pressAlertsBounds.right,
            bottom = pressAlertsBounds.bottom,
        )
        assertHorizontallyCenteredWithinMeasure(pressStripBounds, rootBounds, "Press SubViewBarHost(SOUND)")

        composeRule.runOnIdle { activeLayout = nonPressPack }
        composeRule.waitForIdle()

        val nonPressBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press SubViewBarHost(SOUND) width (${nonPressBounds.width.value} dp) to exceed 520 dp",
            nonPressBounds.width.value > 520f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersConferenceSelectionActionBarInFriendsAndRadarWithin520dp() {
        var activeLayout by mutableStateOf(LayoutPacks.PRESS)
        var barTag by mutableStateOf("radar_conference_action_bar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                ConferenceSelectionActionBar(
                    selectedCount = 2,
                    onStart = {},
                    onCancel = {},
                    barTestTag = barTag,
                    buttonTestTag = "conference_start_btn",
                )
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val radarBarBounds = composeRule.onNodeWithTag("radar_conference_action_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(radarBarBounds, rootBounds, "Press Radar ConferenceSelectionActionBar")

        composeRule.runOnIdle { barTag = "friends_conference_action_bar" }
        composeRule.waitForIdle()

        val friendsBarBounds = composeRule.onNodeWithTag("friends_conference_action_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(friendsBarBounds, rootBounds, "Press Friends ConferenceSelectionActionBar")

        composeRule.runOnIdle { activeLayout = nonPressPack }
        composeRule.waitForIdle()

        val nonPressBarBounds = composeRule.onNodeWithTag("friends_conference_action_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press ConferenceSelectionActionBar width (${nonPressBarBounds.width.value} dp) to exceed 520 dp and stay <= 760 dp",
            nonPressBarBounds.width.value > 520f && nonPressBarBounds.width.value <= 760f + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersLocalTypingIndicatorRowWithin520dpOn1024dpViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val peerId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_localTypingPeers", linkedMapOf(peerId to "Elena Vance"))
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    ChatScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
            val typingBounds = composeRule.onNodeWithTag("local_typing_indicator", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertWithinCenteredColumn(typingBounds, rootBounds, "Press LocalTypingIndicatorRow")
        } finally {
            setSessionFlow(host.session, "_localTypingPeers", emptyMap<UUID, String>())
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressMeasureCentersEmptyGroupSessionNoticesWithin520dpWhileKeepingSurfaceFullBleed() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val groupId = UUID.fromString("66666666-6666-6666-6666-666666666666")
        setSessionSelfId(host.session, selfId)
        host.setChatLogsEnabled(false)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Editorial Guild", acceptNotices = true)),
        )
        setSessionFlow(host.session, "_groupNotices", emptyList<GroupNotice>())
        host.groupTarget.value = groupId to "Editorial Guild"
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_header_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_session_notices_toggle").performClick()
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val noticeSurfaceBounds = composeRule.onNodeWithTag("group_session_notice_list", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected outer group_session_notice_list (${noticeSurfaceBounds.width.value} dp) to remain full-bleed (~1024 dp)",
            noticeSurfaceBounds.width.value >= rootBounds.width.value - 2f,
        )

        val emptyNoticeTextBounds = composeRule.onNodeWithText("No notices received", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertWithinCenteredColumn(emptyNoticeTextBounds, rootBounds, "Press empty group session notice text")
    }

    @Test
    fun pressMoreSubscreenInlineHeaderRendersSerifMastheadAndDoubleEditorialDivider() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                MoreSubscreenInlineHeader(
                    title = "Diagnostics",
                    onBack = {},
                )
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithText("Diagnostics").assertIsDisplayed().fetchSemanticsNode()
        val families = extractFontFamilies(titleNode)
        assertTrue(
            "Expected MoreSubscreenInlineHeader title under Press to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $families",
            families.contains(LayoutPacks.PRESS.bodyFontFamily),
        )
        val _ = composeRule.onNodeWithTag("panel_double_editorial_divider", useUnmergedTree = true).assertExists()
    }

    @Test
    fun nonEditorialMoreSubscreenInlineHeaderDoesNotRenderDoubleEditorialDivider() {
        val nonEditorialPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = nonEditorialPack) {
                MoreSubscreenInlineHeader(
                    title = "Diagnostics",
                    onBack = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Diagnostics", ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithTag("panel_double_editorial_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun pressImHeaderTitleWithContactContextUsesEditorialSerifMasthead() {
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000042")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ImHeaderTitleWithContactContext(
                    peerId = peerId,
                    displayName = "Aria Linden",
                    contactSetState = ContactSetState(),
                    knownNames = emptyMap(),
                    blocked = false,
                )
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithText("Aria Linden").assertIsDisplayed().fetchSemanticsNode()
        val families = extractFontFamilies(titleNode)
        assertTrue(
            "Expected ImHeaderTitleWithContactContext under Press to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $families",
            families.contains(LayoutPacks.PRESS.bodyFontFamily),
        )
    }

    @Test
    fun pressInventoryFilterSheetUsesPanelDoubleEditorialAndSectionDoubleEditorialDividers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                InventoryFilterSheet(
                    filterState = InventoryFilterState(),
                    selectedAssetTypes = emptySet(),
                    enabled = true,
                    onSelectAssetFilter = {},
                    onToggleExtraAssetType = {},
                    onTogglePermissionFilter = {},
                    onToggleIncludeTrash = {},
                    onToggleDemosOnly = {},
                    onReset = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("panel_double_editorial_divider", useUnmergedTree = true).assertExists()
        val sectionDividers = composeRule.onAllNodesWithTag(
            "section_title_double_editorial_divider",
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected migrated InventoryFilterSheet section titles to render DOUBLE_EDITORIAL dividers under Press, got ${sectionDividers.size}",
            sectionDividers.size >= 4,
        )
        val sheetTitle = app.getString(R.string.commerce_grid_search_filters)
        val titleNode = composeRule.onNodeWithText(sheetTitle).assertIsDisplayed().fetchSemanticsNode()
        val families = extractFontFamilies(titleNode)
        assertTrue(
            "Expected InventoryFilterSheet masthead under Press to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $families",
            families.contains(LayoutPacks.PRESS.bodyFontFamily),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun pressWorldMapLegendSheetRendersEditorialMastheadDoubleDividerAnd48DpResetOnCompactWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                WorldMapLegendSheet(
                    layers = WorldMapOverlayLayers.DEFAULT,
                    onUpdateLayers = {},
                    onReset = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_map_legend_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("panel_double_editorial_divider", useUnmergedTree = true).assertExists()
        val sheetTitle = app.getString(R.string.world_map_legend_title)
        val titleNode = composeRule.onNodeWithText(sheetTitle).assertIsDisplayed().fetchSemanticsNode()
        val families = extractFontFamilies(titleNode)
        assertTrue(
            "Expected WorldMapLegendSheet title under Press to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $families",
            families.contains(LayoutPacks.PRESS.bodyFontFamily),
        )
        val _ = composeRule.onNodeWithTag("world_map_legend_reset")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun pressLanguagePickerSheetRendersDoubleEditorialDividerAndCloseButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.PRESS.key)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                LanguagePickerSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("panel_double_editorial_divider", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("language_sheet_close").assertIsDisplayed()
    }

    @Test
    fun resolveSubViewBarWidthPolicyCoversReadingAndWideScreens() {
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT, "local"),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(ScreenSubViewRegistry.SCREEN_SETTINGS, "general"),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(ScreenSubViewRegistry.SCREEN_PROFILE, "about"),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(ScreenSubViewRegistry.SCREEN_NOTICES, "notices"),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(ScreenSubViewRegistry.SCREEN_SEARCH, "all"),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_SEARCH,
                activeSubView = "destinations",
                hasSearchDestinationsUrl = false,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.FULL_WORKSPACE,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_SEARCH,
                activeSubView = "destinations",
                hasSearchDestinationsUrl = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.FULL_WORKSPACE,
            resolveSubViewBarWidthPolicy(ScreenSubViewRegistry.SCREEN_MAP, "world"),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(ScreenSubViewRegistry.SCREEN_PARCEL, "general"),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_PARCEL,
                activeSubView = "media",
                isParcelTerraformBoundsActive = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_PARCEL,
                activeSubView = "terraform",
                isParcelTerraformBoundsActive = false,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.FULL_WORKSPACE,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_PARCEL,
                activeSubView = "terraform",
                isParcelTerraformBoundsActive = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits"),
        )
        assertEquals(
            PanelContentWidthPolicy.WIDE_GRID,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_OUTFITS,
                activeSubView = "saved",
                isOutfitsGridMode = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_OUTFITS,
                activeSubView = "saved",
                isOutfitsGridMode = false,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.WIDE_GRID,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_OUTFITS,
                activeSubView = "starters",
                isOutfitsGridMode = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_OUTFITS,
                activeSubView = "starters",
                isOutfitsGridMode = false,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                activeSubView = "all",
                isInventoryGridMode = true,
                hasInventoryContent = false,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                activeSubView = "all",
                isInventoryGridMode = false,
                hasInventoryContent = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.WIDE_GRID,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                activeSubView = "all",
                isInventoryGridMode = true,
                hasInventoryContent = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                activeSubView = "marketplace",
                isInventoryGridMode = true,
                hasInventoryContent = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_RADAR,
                activeSubView = "nearby",
                isRadarTwoPaneActive = false,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.FULL_WORKSPACE,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_RADAR,
                activeSubView = "nearby",
                isRadarTwoPaneActive = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_PEOPLE,
                activeSubView = "all",
                isFriendsTwoPaneActive = false,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.FULL_WORKSPACE,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_PEOPLE,
                activeSubView = "all",
                isFriendsTwoPaneActive = true,
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.WIDE_GRID,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_GESTURES,
                activeSubView = "list",
            ),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolveSubViewBarWidthPolicy(
                screenKey = ScreenSubViewRegistry.SCREEN_GESTURES,
                activeSubView = "editor",
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostCentersReadingScreensAndChatTrailingActionsWithin520dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        var activeLayout by mutableStateOf(LayoutPacks.PRESS)
        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_CHAT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                Box(Modifier.fillMaxSize()) {
                    SubViewBarHost(
                        host = host,
                        screenKey = activeScreenKey,
                        hideOnLcars = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val readingScreens = listOf(
            ScreenSubViewRegistry.SCREEN_CHAT,
            ScreenSubViewRegistry.SCREEN_SETTINGS,
            ScreenSubViewRegistry.SCREEN_PROFILE,
            ScreenSubViewRegistry.SCREEN_NOTICES,
            ScreenSubViewRegistry.SCREEN_SEARCH,
            ScreenSubViewRegistry.SCREEN_SOUND,
        )
        for (screenKey in readingScreens) {
            composeRule.runOnIdle { activeScreenKey = screenKey }
            composeRule.waitForIdle()

            val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertHorizontallyCenteredWithinMeasure(barBounds, rootBounds, "Press SubViewBarHost($screenKey)")

            if (screenKey == ScreenSubViewRegistry.SCREEN_CHAT) {
                val trailingBounds = composeRule.onNodeWithTag(
                    "themed_segmented_subview_bar_trailing",
                    useUnmergedTree = true,
                ).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertWithinCenteredColumn(trailingBounds, rootBounds, "Press ChatSubViewTrailingActions")
            }
        }

        composeRule.runOnIdle {
            activeScreenKey = ScreenSubViewRegistry.SCREEN_CHAT
            activeLayout = nonPressPack
        }
        composeRule.waitForIdle()

        val nonPressBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press SubViewBarHost width (${nonPressBounds.width.value} dp) to span full 1024dp viewport",
            nonPressBounds.width.value >= rootBounds.width.value - 4f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostKeepsWideGridAndWorkspaceScreensFullWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousGridKey = host.activeGrid.value.key
        host.subViews.reset()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", seededInventoryState())
        setSessionFlow(host.session, "_parcel", null)
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
        host.inventoryNavigation.selectTab("all", recordHistory = false)

        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_MAP)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    Box(Modifier.fillMaxSize()) {
                        SubViewBarHost(
                            host = host,
                            screenKey = activeScreenKey,
                            hideOnLcars = false,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()

            fun assertFullWidth(label: String) {
                val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Expected $label width (${barBounds.width.value} dp) to exceed 520dp and stay full width (>= ${rootBounds.width.value - 24f} dp)",
                    barBounds.width.value > 520f && barBounds.width.value >= rootBounds.width.value - 24f,
                )
            }

            fun assertCenteredReading(label: String) {
                val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertHorizontallyCenteredWithinMeasure(barBounds, rootBounds, label)
            }

            // SCREEN_MAP stays full width.
            assertFullWidth("Press SubViewBarHost(MAP)")

            // SCREEN_PARCEL: "media" and "general" center within 520dp; "terraform" is full width only
            // when a parcel is loaded and parcel bounds mode is active.
            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "media")
                activeScreenKey = ScreenSubViewRegistry.SCREEN_PARCEL
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PARCEL media)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PARCEL general)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "terraform")
                host.subViews.setParcelTerraformBoundsActive(true)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PARCEL terraform with null parcel)")

            composeRule.runOnIdle {
                setSessionFlow(
                    host.session,
                    "_parcel",
                    ParcelInfo(
                        localId = 7,
                        name = "Sandbox Parcel",
                        description = "Test parcel for SubViewBar width policy.",
                        areaSqm = 1024,
                        ownerId = UUID(0L, 7L),
                        maxPrims = 351,
                        totalPrims = 12,
                        musicUrl = "",
                        mediaUrl = "",
                    ),
                )
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(PARCEL terraform bounds active)")

            composeRule.runOnIdle {
                host.subViews.setParcelTerraformBoundsActive(false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PARCEL terraform brush mode)")

            // SCREEN_SEARCH: "places" centers within 520dp; "destinations" is full width only when
            // the active grid provides a non-blank destinations URL.
            composeRule.runOnIdle {
                host.selectActiveGrid(Grid.AGNI.key)
                host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
                activeScreenKey = ScreenSubViewRegistry.SCREEN_SEARCH
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(SEARCH places)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "destinations")
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(SEARCH destinations with URL)")

            composeRule.runOnIdle {
                host.selectActiveGrid(Grid.LOCAL.key)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(SEARCH destinations with blank URL)")

            // SCREEN_OUTFITS: "saved" and "starters" follow grid vs list mode; "outfits" centers within 520dp.
            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
                activeScreenKey = ScreenSubViewRegistry.SCREEN_OUTFITS
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(OUTFITS saved grid)")

            composeRule.runOnIdle {
                host.subViews.setOutfitsGridMode("saved", false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(OUTFITS saved list)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(OUTFITS starters grid)")

            composeRule.runOnIdle {
                host.subViews.setOutfitsGridMode("starters", false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(OUTFITS starters list)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(OUTFITS outfits)")

            // SCREEN_INVENTORY: non-empty non-marketplace grid mode is full width; list, empty, and marketplace center.
            composeRule.runOnIdle {
                activeScreenKey = ScreenSubViewRegistry.SCREEN_INVENTORY
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(INVENTORY grid non-empty)")

            composeRule.runOnIdle {
                host.inventoryNavigation.selectTab("marketplace", recordHistory = false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(INVENTORY marketplace)")

            composeRule.runOnIdle {
                host.inventoryNavigation.selectTab("all", recordHistory = false)
                host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(INVENTORY list)")

            composeRule.runOnIdle {
                host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
                setSessionFlow(host.session, "_inventory", InventoryState())
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(INVENTORY grid empty)")

            // SCREEN_RADAR: follows two-pane active state.
            composeRule.runOnIdle {
                host.subViews.setRadarTwoPaneActive(false)
                activeScreenKey = ScreenSubViewRegistry.SCREEN_RADAR
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(RADAR single-pane)")

            composeRule.runOnIdle {
                host.subViews.setRadarTwoPaneActive(true)
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(RADAR two-pane)")

            composeRule.runOnIdle {
                host.subViews.setRadarTwoPaneActive(false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(RADAR single-pane after reset)")

            // SCREEN_PEOPLE: follows Friends two-pane active state.
            composeRule.runOnIdle {
                host.subViews.setFriendsTwoPaneActive(false)
                activeScreenKey = ScreenSubViewRegistry.SCREEN_PEOPLE
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PEOPLE single-pane)")

            composeRule.runOnIdle {
                host.subViews.setFriendsTwoPaneActive(true)
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(PEOPLE two-pane)")

            composeRule.runOnIdle {
                host.subViews.setFriendsTwoPaneActive(false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PEOPLE single-pane after reset)")
        } finally {
            setSessionFlow(host.session, "_parcel", null)
            host.selectActiveGrid(previousGridKey)
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostAlignsWithRadarAndFriendsTwoPaneAndResetsOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val friendId = UUID(0L, 42L)
        var activeScreen by mutableStateOf<String?>(ScreenSubViewRegistry.SCREEN_RADAR)
        var containerWidthDp by mutableStateOf(1024.dp)
        var layoutClass by mutableStateOf(classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT))

        try {
            host.subViews.reset()
            setSessionFlow(
                host.session,
                "_friends",
                listOf(
                    Friend(
                        id = friendId,
                        name = "Alice Example",
                        online = true,
                        rightsGiven = FriendRights.ONLINE,
                        rightsHas = FriendRights.ONLINE,
                    ),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                        Column(Modifier.size(containerWidthDp, 768.dp)) {
                            activeScreen?.let { screenKey ->
                                SubViewBarHost(
                                    host = host,
                                    screenKey = screenKey,
                                    hideOnLcars = false,
                                )
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                when (activeScreen) {
                                    ScreenSubViewRegistry.SCREEN_RADAR -> RadarScreen(
                                        host = host,
                                        showSubViewFilterBar = true,
                                    )

                                    ScreenSubViewRegistry.SCREEN_PEOPLE -> FriendsScreen(
                                        host = host,
                                        showSubViewFilterBar = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Radar at 1024dp: two-pane active -> SubViewBarHost spans full width.
            assertTrue("Expected radarTwoPaneActive=true at 1024dp", host.subViews.radarTwoPaneActive.value)
            val radarWideBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(RADAR two-pane) width (${radarWideBar.width}) >= 900dp",
                radarWideBar.width >= 900.dp,
            )

            // Narrowing Radar to 500dp switches to single-pane -> radarTwoPaneActive resets to false.
            composeRule.runOnIdle {
                containerWidthDp = 500.dp
                layoutClass = classifyWindowLayout(500f, 768f, WindowPostureState.FLAT)
            }
            composeRule.waitForIdle()
            assertFalse("Expected radarTwoPaneActive=false at 500dp", host.subViews.radarTwoPaneActive.value)

            // Restore 1024dp and switch to Friends: Radar disposes cleanly, Friends starts single-pane.
            composeRule.runOnIdle {
                containerWidthDp = 1024.dp
                layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
                activeScreen = ScreenSubViewRegistry.SCREEN_PEOPLE
            }
            composeRule.waitForIdle()
            assertFalse("Expected radarTwoPaneActive=false after leaving Radar", host.subViews.radarTwoPaneActive.value)
            assertFalse("Expected friendsTwoPaneActive=false with no selected friend", host.subViews.friendsTwoPaneActive.value)
            val friendsSingleBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(PEOPLE single-pane) width (${friendsSingleBar.width}) <= 524dp",
                friendsSingleBar.width <= 524.dp,
            )

            // Selecting a friend on 1024dp opens two-pane detail -> SubViewBarHost expands to full width.
            val _ = composeRule.onNodeWithText("Alice Example").performClick()
            composeRule.waitForIdle()
            assertTrue("Expected friendsTwoPaneActive=true when friend detail pane is open", host.subViews.friendsTwoPaneActive.value)
            val friendsTwoPaneBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(PEOPLE two-pane) width (${friendsTwoPaneBar.width}) >= 900dp",
                friendsTwoPaneBar.width >= 900.dp,
            )

            // Leaving Friends resets friendsTwoPaneActive cleanly on disposal.
            composeRule.runOnIdle {
                activeScreen = null
            }
            composeRule.waitForIdle()
            assertFalse("Expected friendsTwoPaneActive=false after leaving Friends", host.subViews.friendsTwoPaneActive.value)
        } finally {
            setSessionFlow(host.session, "_friends", emptyList<Friend>())
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostHonorsReportedWidthPolicyOverridePrecedence() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_CHAT)

        try {
            host.subViews.reset()
            host.chatNavigationState.clearAll()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    Box(Modifier.fillMaxSize()) {
                        SubViewBarHost(
                            host = host,
                            screenKey = activeScreenKey,
                            hideOnLcars = false,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()

            // Without an override, SCREEN_CHAT falls back to READING width.
            val initialBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertHorizontallyCenteredWithinMeasure(initialBounds, rootBounds, "Press SubViewBarHost(CHAT fallback)")

            // Reporting FULL_WORKSPACE overrides the fallback and expands to full width.
            composeRule.runOnIdle {
                host.subViews.setActiveWidthPolicy(
                    ScreenSubViewRegistry.SCREEN_CHAT,
                    SubViewBarWidthPolicy.FULL_WORKSPACE,
                )
            }
            composeRule.waitForIdle()
            val expandedBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected overridden Press SubViewBarHost(CHAT) width (${expandedBounds.width}) >= 900dp",
                expandedBounds.width >= 900.dp,
            )

            // Reporting READING on SCREEN_MAP overrides its FULL_WORKSPACE fallback.
            composeRule.runOnIdle {
                host.subViews.setActiveWidthPolicy(
                    ScreenSubViewRegistry.SCREEN_MAP,
                    SubViewBarWidthPolicy.READING,
                )
                activeScreenKey = ScreenSubViewRegistry.SCREEN_MAP
            }
            composeRule.waitForIdle()
            val narrowedMapBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertHorizontallyCenteredWithinMeasure(narrowedMapBounds, rootBounds, "Press SubViewBarHost(MAP READING override)")

            // Clearing the override restores the SCREEN_MAP FULL_WORKSPACE fallback.
            composeRule.runOnIdle {
                host.subViews.clearActiveWidthPolicy(ScreenSubViewRegistry.SCREEN_MAP)
            }
            composeRule.waitForIdle()
            val restoredMapBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected cleared Press SubViewBarHost(MAP) width (${restoredMapBounds.width}) >= 900dp",
                restoredMapBounds.width >= 900.dp,
            )
        } finally {
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostAlignsWithOutfitsBomLayerManagerAndClearsOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var showOutfits by mutableStateOf(true)

        try {
            host.subViews.reset()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    Column(Modifier.size(1024.dp, 768.dp)) {
                        SubViewBarHost(
                            host = host,
                            screenKey = ScreenSubViewRegistry.SCREEN_OUTFITS,
                            hideOnLcars = false,
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            if (showOutfits) {
                                OutfitsAppearanceScreen(host = host)
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Initial Worn tab uses READING width.
            assertEquals(
                SubViewBarWidthPolicy.READING,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
            val wornBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(OUTFITS worn) width (${wornBar.width}) <= 524dp",
                wornBar.width <= 524.dp,
            )

            // Opening the BoM Layer Manager widens SubViewBarHost to WIDE_GRID.
            val _ = composeRule.onNodeWithTag("outfits_tab_layers").performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
            val bomBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(OUTFITS BoM Layer Manager) width (${bomBar.width}) >= 900dp",
                bomBar.width >= 900.dp,
            )

            // Closing the BoM Layer Manager restores READING width.
            val _ = composeRule.onNodeWithTag("bom_back_to_outfits_button").performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.READING,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
            val restoredBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(OUTFITS worn restored) width (${restoredBar.width}) <= 524dp",
                restoredBar.width <= 524.dp,
            )

            // Disposing OutfitsAppearanceScreen clears the reported override.
            composeRule.runOnIdle {
                showOutfits = false
            }
            composeRule.waitForIdle()
            assertNull(
                "Expected OUTFITS width policy override to clear on disposal",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
        } finally {
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostAlignsWithGroupsChatTwoPaneAndGuardsSecondaryHosts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID(0L, 99L)
        val groupName = "Builders Guild"
        var containerWidthDp by mutableStateOf(1024.dp)
        var layoutClass by mutableStateOf(classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT))
        var showMainGroupsChat by mutableStateOf(true)
        var showBubbleGroupsChat by mutableStateOf(false)
        var showFloaterOutfits by mutableStateOf(false)
        var showSplitCockpitOutfits by mutableStateOf(false)

        try {
            host.subViews.reset()
            host.chatNavigationState.clearAll()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            setSessionFlow(
                host.session,
                "_groups",
                listOf(GroupInfo(id = groupId, name = groupName, acceptNotices = true)),
            )
            host.chatNavigationState.openGroup(groupId, groupName)
            val bubbleNavState = ChatNavigationStateStore().apply {
                openGroup(groupId, groupName)
            }

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                        Column(Modifier.size(containerWidthDp, 768.dp)) {
                            SubViewBarHost(
                                host = host,
                                screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                                hideOnLcars = false,
                            )
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                if (showMainGroupsChat) {
                                    GroupsChat(
                                        host = host,
                                        groupTarget = null,
                                        isConnected = true,
                                    )
                                }
                                if (showBubbleGroupsChat) {
                                    GroupsChat(
                                        host = host,
                                        groupTarget = groupId to groupName,
                                        isConnected = true,
                                        chatNavigationState = bubbleNavState,
                                        consumeHostTargets = false,
                                        clearNotificationOnOpen = false,
                                    )
                                }
                                if (showFloaterOutfits) {
                                    CompositionLocalProvider(LocalEmbeddedInFloater provides true) {
                                        OutfitsAppearanceScreen(host = host)
                                    }
                                }
                                if (showSplitCockpitOutfits) {
                                    CompositionLocalProvider(LocalInSplitCockpitPane provides true) {
                                        OutfitsAppearanceScreen(host = host)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Main-shell GroupsChat on 1024dp tablet expands SubViewBarHost to FULL_WORKSPACE.
            assertEquals(
                SubViewBarWidthPolicy.FULL_WORKSPACE,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val wideChatBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT two-pane) width (${wideChatBar.width}) >= 900dp",
                wideChatBar.width >= 900.dp,
            )

            // Narrowing viewport to single-pane width clears the override and restores READING width.
            composeRule.runOnIdle {
                containerWidthDp = 500.dp
                layoutClass = classifyWindowLayout(500f, 768f, WindowPostureState.FLAT)
            }
            composeRule.waitForIdle()
            assertNull(
                "Expected CHAT width policy override to clear at narrow viewport",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )

            // Restoring 1024dp re-applies FULL_WORKSPACE; closing the group thread clears it.
            composeRule.runOnIdle {
                containerWidthDp = 1024.dp
                layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
            }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.FULL_WORKSPACE,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )

            composeRule.runOnIdle {
                host.chatNavigationState.clearActiveGroup()
            }
            composeRule.waitForIdle()
            assertNull(
                "Expected CHAT width policy override to clear when closing group thread",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val closedThreadBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT thread closed) width (${closedThreadBar.width}) <= 524dp",
                closedThreadBar.width <= 524.dp,
            )

            // Opening bubble chat (consumeHostTargets = false) on a wide viewport must NOT widen main shell bar.
            composeRule.runOnIdle {
                showMainGroupsChat = false
                showBubbleGroupsChat = true
            }
            composeRule.waitForIdle()
            assertNull(
                "Expected bubble GroupsChat (consumeHostTargets=false) not to overwrite main shell CHAT width policy",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val bubbleBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected main shell SubViewBarHost to stay <= 524dp while bubble chat is open (was ${bubbleBar.width})",
                bubbleBar.width <= 524.dp,
            )

            // Secondary hosts (desktop floater & split-cockpit pane) must not overwrite or clear main-shell OUTFITS policy.
            composeRule.runOnIdle {
                host.subViews.setActiveWidthPolicy(
                    ScreenSubViewRegistry.SCREEN_OUTFITS,
                    SubViewBarWidthPolicy.WIDE_GRID,
                )
                showBubbleGroupsChat = false
                showFloaterOutfits = true
                showSplitCockpitOutfits = true
            }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )

            // Disposing secondary hosts must not clear the main-shell OUTFITS policy.
            composeRule.runOnIdle {
                showFloaterOutfits = false
                showSplitCockpitOutfits = false
            }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
        } finally {
            host.chatNavigationState.clearAll()
            setSessionFlow(host.session, "_groups", emptyList<GroupInfo>())
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostRespectsBookMaxWidthDpOuterCap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                Box(Modifier.fillMaxSize()) {
                    SubViewBarHost(
                        host = host,
                        screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                        hideOnLcars = false,
                        bookMaxWidthDp = 352.dp,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected BOOK-clamped Press SubViewBarHost width (${barBounds.width.value} dp) <= 352 dp",
            barBounds.width.value <= 352f + 1f,
        )
        assertTrue(
            "Expected BOOK-clamped Press SubViewBarHost right edge (${barBounds.right.value} dp) <= 352 dp",
            barBounds.right.value <= 352f + 1f,
        )
        val trailingBounds = composeRule.onNodeWithTag(
            "themed_segmented_subview_bar_trailing",
            useUnmergedTree = true,
        ).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected BOOK-clamped ChatSubViewTrailingActions right edge (${trailingBounds.right.value} dp) <= 352 dp",
            trailingBounds.right.value <= 352f + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressAutoReplaceDialogHostClampsTo520dpAndRendersEditorialMastheadOn1024dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            AutoReplaceSettingsDialogHost(
                host = app.host,
                onDismiss = {},
            )
        }

        val paneBounds = composeRule.onNodeWithTag("hinge_safe_auto_replace_settings_pane")
            .getUnclippedBoundsInRoot()
        val frameBounds = composeRule.onNodeWithTag("auto_replace_settings_modal_frame")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(frameBounds, paneBounds, "Press AutoReplaceSettingsDialogHost 1024dp")

        val _ = composeRule.onNodeWithTag("auto_replace_editorial_divider", useUnmergedTree = true).assertExists()
        val titleNode = composeRule.onNodeWithText("Auto-Replace Settings").assertIsDisplayed().fetchSemanticsNode()
        val families = extractFontFamilies(titleNode)
        assertTrue(
            "Expected AutoReplaceSettingsDialogHost title under Press to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $families",
            families.contains(LayoutPacks.PRESS.bodyFontFamily),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressAutoReplaceDialogHostClampsTo520dpOn1280dpDesktop() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            AutoReplaceSettingsDialogHost(
                host = app.host,
                onDismiss = {},
            )
        }

        val paneBounds = composeRule.onNodeWithTag("hinge_safe_auto_replace_settings_pane")
            .getUnclippedBoundsInRoot()
        val frameBounds = composeRule.onNodeWithTag("auto_replace_settings_modal_frame")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(frameBounds, paneBounds, "Press AutoReplaceSettingsDialogHost 1280dp")
        val _ = composeRule.onNodeWithTag("auto_replace_editorial_divider", useUnmergedTree = true).assertExists()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressAutoReplaceScreenAlignsTopBarWithReadingColumnAndRendersDoubleEditorialDivider() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeLayout by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                AutoReplaceSettingsScreen(
                    host = app.host,
                    onBack = {},
                )
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val topBarBounds = composeRule.onNodeWithTag("auto_replace_top_bar_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val dividerBounds = composeRule.onNodeWithTag("auto_replace_editorial_divider", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        val switchBounds = composeRule.onNodeWithTag("auto_replace_master_switch")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertHorizontallyCenteredWithinMeasure(topBarBounds, rootBounds, "Press AutoReplace top bar content")
        assertHorizontallyCenteredWithinMeasure(dividerBounds, rootBounds, "Press AutoReplace editorial divider")
        assertWithinCenteredColumn(switchBounds, rootBounds, "Press AutoReplace master switch")

        composeRule.runOnIdle { activeLayout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("auto_replace_editorial_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun pressAutoReplaceDialogHostRemainsFullScreenOn360dpCompactPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            AutoReplaceSettingsDialogHost(
                host = app.host,
                onDismiss = {},
            )
        }

        val _ = composeRule.onNodeWithTag("auto_replace_settings_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("auto_replace_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("auto_replace_settings_modal_frame").assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressEditorialShellWrapsLongSubtitleWithin46ChCapAndHidesInCompactHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val longSubtitle =
            "Caledon Oxbridge University · Victorian Reading Room, Broadsheet Plaza & Grand Municipal Conservatory · 128,128"
        var compactHeight by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_EDITORIAL,
                    state = makePressShellState(
                        host = app.host,
                        isWide = true,
                        selected = NavDestination.CHAT,
                    ).copy(
                        subtitle = longSubtitle,
                        isCompactHeight = compactHeight,
                    ),
                ) {
                    Text("Body")
                }
            }
        }
        composeRule.waitForIdle()

        val subtitleNode = composeRule.onNodeWithText(longSubtitle)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val layoutResults = extractTextLayoutResults(subtitleNode)
        assertTrue("Expected subtitle text layout results", layoutResults.isNotEmpty())
        val layout = layoutResults.first()
        assertTrue(
            "PressEditorialShell subtitle must wrap across multiple lines, got lineCount=${layout.lineCount}",
            layout.lineCount >= 2,
        )
        assertEquals(12.sp, layout.layoutInput.style.fontSize)
        assertEquals(0.sp, layout.layoutInput.style.letterSpacing)

        val subtitleBounds = composeRule.onNodeWithText(longSubtitle).getUnclippedBoundsInRoot()
        assertTrue(
            "PressEditorialShell subtitle width (${subtitleBounds.width}) must stay within 46ch-equivalent cap (<= 305.dp)",
            subtitleBounds.width <= 305.dp,
        )

        composeRule.runOnIdle { compactHeight = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(longSubtitle).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressCompactTranscriptListClampsTo520dpAndUsesZeroDpStackSpacing() {
        val sampleMessages = listOf(
            TranscriptMessage(
                id = 1L,
                timestampMs = 1_700_000_000_000L,
                outgoing = false,
                senderHeader = "Ada Lovelace",
                bodyText = "First compact transcript message in Press editorial measure.",
                senderId = UUID.fromString("00000000-0000-0000-0000-000000000101"),
                actionSenderName = "Ada Lovelace",
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 2L,
                timestampMs = 1_700_000_060_000L,
                outgoing = false,
                senderHeader = "Grace Hopper",
                bodyText = "Second compact transcript message verifying 0dp hairline stack spacing.",
                senderId = UUID.fromString("00000000-0000-0000-0000-000000000102"),
                actionSenderName = "Grace Hopper",
                isObject = false,
                isHistorical = false,
            ),
        )

        setPressContent {
            CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides true) {
                Box(modifier = Modifier.fillMaxSize()) {
                    TranscriptList(
                        messages = sampleMessages,
                        emptyMessage = "No messages",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "compact_msg_",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val listBounds = composeRule.onNodeWithTag("chat_transcript_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(
            bounds = listBounds,
            rootBounds = rootBounds,
            label = "Press compact TranscriptList",
        )

        val row1Bounds = composeRule.onNodeWithTag("compact_msg_1", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val row2HeaderBounds = composeRule.onNodeWithTag("compact_msg_actions_2", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val gapDp = row2HeaderBounds.top.value - row1Bounds.bottom.value
        assertTrue(
            "Expected adjacent Press compact TranscriptList items to have 0dp gap, got $gapDp dp",
            abs(gapDp) <= 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressUnboundedAndEmptyTranscriptListClampTo520dpCentered() {
        val sampleMessages = listOf(
            TranscriptMessage(
                id = 11L,
                timestampMs = 1_700_000_000_000L,
                outgoing = false,
                senderHeader = "Alan Turing",
                bodyText = "Unbounded-height transcript row inside verticalScroll parent.",
                senderId = UUID.fromString("00000000-0000-0000-0000-000000000103"),
                actionSenderName = "Alan Turing",
                isObject = false,
                isHistorical = false,
            ),
        )
        var showEmpty by mutableStateOf(false)

        setPressContent {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                TranscriptList(
                    messages = if (showEmpty) emptyList() else sampleMessages,
                    emptyMessage = "No transcript messages yet",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "unbounded_msg_",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val listBounds = composeRule.onNodeWithTag("chat_transcript_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(
            bounds = listBounds,
            rootBounds = rootBounds,
            label = "Press unbounded TranscriptList",
        )

        composeRule.runOnIdle { showEmpty = true }
        composeRule.waitForIdle()

        val emptyTextBounds = composeRule.onNodeWithText("No transcript messages yet")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertWithinCenteredColumn(
            bounds = emptyTextBounds,
            rootBounds = rootBounds,
            label = "Press empty TranscriptList state",
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressDesktopModalOverlayDialogClampsReadingModeTo520dpAndAllowsWideOptOut() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        var activeLayout by mutableStateOf(LayoutPacks.PRESS)
        var applyReadingMeasure by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                Box(modifier = Modifier.fillMaxSize()) {
                    DesktopModalOverlayDialog(
                        title = "Settings",
                        onDismissRequest = {},
                        applyReadingMeasure = applyReadingMeasure,
                    ) {
                        Text(
                            text = "Desktop modal body",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val pressReadingBounds = composeRule.onNodeWithTag("desktop_modal_overlay_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Press reading-mode DesktopModalOverlayDialog width (${pressReadingBounds.width.value} dp) <= 520 dp",
            pressReadingBounds.width.value in 480f..521f,
        )

        composeRule.runOnIdle { applyReadingMeasure = false }
        composeRule.waitForIdle()

        val pressWideOptOutBounds = composeRule.onNodeWithTag("desktop_modal_overlay_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Press wide opt-out DesktopModalOverlayDialog width (${pressWideOptOutBounds.width.value} dp) > 520 dp and <= 720 dp",
            pressWideOptOutBounds.width.value > 520f + 1f && pressWideOptOutBounds.width.value <= 720f + 1f,
        )

        composeRule.runOnIdle {
            activeLayout = LayoutPacks.DEFAULT
            applyReadingMeasure = true
        }
        composeRule.waitForIdle()

        val nonPressBounds = composeRule.onNodeWithTag("desktop_modal_overlay_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press DesktopModalOverlayDialog width (${nonPressBounds.width.value} dp) > 520 dp and <= 720 dp",
            nonPressBounds.width.value > 520f + 1f && nonPressBounds.width.value <= 720f + 1f,
        )
    }

    @Test
    fun resolveDesktopMoreModalApplyReadingMeasureRespectsReadingAndWideTools() {
        assertTrue(resolveDesktopMoreModalApplyReadingMeasure(null))
        assertTrue(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.SETTINGS))
        assertTrue(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.PROFILE))
        assertTrue(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.DIAGNOSTICS))
        assertFalse(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.INVENTORY))
        assertFalse(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.OUTFITS))
        assertFalse(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.PERFORMANCE_DECK))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun pressShellHeaderRendersHairlineReturnToTabActionAndNavigatesBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var returnedTo: NavDestination? = null
        var returnDestination by mutableStateOf<NavDestination?>(NavDestination.WORLD)

        composeRule.setContent {
            val controller = remember { ShellSubscreenHeaderController() }
            val moreHeaderHostCallback: (ShellSubscreenHeader?) -> Unit = remember(controller) {
                { header -> controller.set("more_subscreen", header) }
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                CompositionLocalProvider(
                    LocalShellSubscreenHeaderController provides controller,
                    LocalMoreSubscreenHeaderHost provides moreHeaderHostCallback,
                ) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_EDITORIAL,
                            state = makePressShellState(
                                host = host,
                                isWide = false,
                                selected = NavDestination.MORE,
                                subscreenHeader = controller.activeHeader,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                MoreScreen(
                                    host = host,
                                    returnDestination = returnDestination,
                                    onReturnToDestination = { returnedTo = it },
                                )
                            }
                        }
                    }
                }
            }
        }

        try {
            composeRule.runOnUiThread {
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
            val chipBounds = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot")
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Press shell return-to-tab chip width (${chipBounds.width}) must stay within 176.dp cap",
                chipBounds.width <= 176.dp + 1.dp,
            )
            assertTrue(
                "Press shell return-to-tab chip (${chipBounds.left}) must not overlap title slot (${titleSlotBounds.right})",
                titleSlotBounds.right <= chipBounds.left + 1.dp,
            )
            assertTrue(
                "Press shell return-to-tab chip (${chipBounds.right}) must stay within 360.dp viewport",
                chipBounds.right <= 361.dp,
            )

            val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.WORLD, returnedTo)

            composeRule.runOnUiThread {
                returnDestination = null
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pressInlineSubscreenHeaderRendersHairlineReturnToTabActionAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var returnedTo: NavDestination? = null
        var returnDestination by mutableStateOf<NavDestination?>(NavDestination.INVENTORY)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        MoreScreen(
                            host = host,
                            returnDestination = returnDestination,
                            onReturnToDestination = { returnedTo = it },
                        )
                    }
                }
            }
        }

        try {
            composeRule.runOnUiThread {
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.AVATAR_RENDER_SETTINGS.name)
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
            val titleBounds = composeRule.onNodeWithTag("more_subscreen_title")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val chipBounds = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Press inline return-to-tab chip width (${chipBounds.width}) must stay within 176.dp cap",
                chipBounds.width <= 176.dp + 1.dp,
            )
            assertTrue(
                "Press inline return-to-tab chip (${chipBounds.left}) must not overlap title (${titleBounds.right})",
                titleBounds.right <= chipBounds.left + 1.dp,
            )
            assertTrue(
                "Press inline return-to-tab chip (${chipBounds.right}) must stay within 360.dp viewport",
                chipBounds.right <= 361.dp,
            )

            val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.INVENTORY, returnedTo)

            composeRule.runOnUiThread {
                returnDestination = null
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.AVATAR_RENDER_SETTINGS.name)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    private fun extractNodeBackgroundColors(layoutInfo: LayoutInfo): List<Color> = layoutInfo.getModifierInfo().mapNotNull { info ->
        val modifier = info.modifier
        if (modifier.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
        val colorField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
            .firstOrNull()
        colorField?.let { field ->
            field.isAccessible = true
            when (val raw = field.get(modifier)) {
                is Color -> raw
                is Long -> Color(raw.toULong())
                else -> null
            }
        }
    }

    @Test
    fun pressDialogFooterRendersDoubleEditorialDividerOverTransparentActionRowInStandardAndHighContrast() {
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
                highContrastOverride = highContrast,
            ) {
                ThemedDialog(
                    onDismissRequest = {},
                    title = "Confirm Action",
                    confirmButton = {
                        ThemedButton(onClick = {}) {
                            Text("Confirm")
                        }
                    },
                    dismissButton = {
                        ThemedButton(onClick = {}) {
                            Text("Cancel")
                        }
                    },
                ) {
                    Text("Press editorial dialog body")
                }
            }
        }

        composeRule.waitForIdle()
        val standardDividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Standard Press dialog footer divider must render double editorial height >= 3.5.dp, got ${standardDividerBounds.height}",
            standardDividerBounds.height >= 3.5.dp,
        )
        val standardFooterNode = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val standardFooterBackgrounds = extractNodeBackgroundColors(standardFooterNode.layoutInfo)
        assertTrue(
            "Standard Press dialog footer action row must stay transparent, got $standardFooterBackgrounds",
            standardFooterBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )

        highContrast = true
        composeRule.waitForIdle()
        val hcDividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast Press dialog footer divider (${hcDividerBounds.height}) must be thicker than standard (${standardDividerBounds.height})",
            hcDividerBounds.height > standardDividerBounds.height,
        )
        val hcFooterNode = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val hcFooterBackgrounds = extractNodeBackgroundColors(hcFooterNode.layoutInfo)
        assertTrue(
            "High-contrast Press dialog footer action row must stay transparent, got $hcFooterBackgrounds",
            hcFooterBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun pressUntitledBottomSheetFooterRendersDoubleEditorialDividerInStandardAndHighContrast() {
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
                highContrastOverride = highContrast,
            ) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(modifier = Modifier.fillMaxSize()) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Press Untitled Sheet",
                        sheetState = sheetState,
                        playTransitionSound = false,
                        footer = {
                            Text("Close")
                        },
                    ) {
                        Text("Untitled sheet body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val standardBounds = composeRule
            .onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Standard Press untitled sheet footer divider must render double editorial height >= 3.5.dp, got ${standardBounds.height}",
            standardBounds.height >= 3.5.dp,
        )

        highContrast = true
        composeRule.waitForIdle()
        val hcBounds = composeRule
            .onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast Press untitled sheet footer divider (${hcBounds.height}) must be thicker than standard (${standardBounds.height})",
            hcBounds.height > standardBounds.height,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun pressTitledBottomSheetAndToolPanelFootersRenderDoubleEditorialDividerInStandardAndHighContrast() {
        var highContrast by mutableStateOf(false)
        var showSheet by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
                highContrastOverride = highContrast,
            ) {
                if (showSheet) {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    Surface(modifier = Modifier.fillMaxSize()) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            title = "Press Titled Sheet",
                            sheetState = sheetState,
                            playTransitionSound = false,
                            footer = {
                                Text("Sheet Footer")
                            },
                        ) {
                            Text("Titled sheet body")
                        }
                    }
                } else {
                    ThemedToolPanel(
                        title = "Press Tool Panel",
                        embeddedInSheet = false,
                        modifier = Modifier.fillMaxWidth(),
                        footer = {
                            Text("Panel Footer")
                        },
                    ) {
                        Text("Tool panel body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val panelStandardBounds = composeRule
            .onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Standard Press tool panel footer divider must render double editorial height >= 3.5.dp, got ${panelStandardBounds.height}",
            panelStandardBounds.height >= 3.5.dp,
        )

        highContrast = true
        composeRule.waitForIdle()
        val panelHcBounds = composeRule
            .onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast Press tool panel footer divider (${panelHcBounds.height}) must be thicker than standard (${panelStandardBounds.height})",
            panelHcBounds.height > panelStandardBounds.height,
        )

        highContrast = false
        showSheet = true
        composeRule.waitForIdle()
        val sheetStandardBounds = composeRule
            .onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Standard Press titled sheet footer divider must render double editorial height >= 3.5.dp, got ${sheetStandardBounds.height}",
            sheetStandardBounds.height >= 3.5.dp,
        )

        highContrast = true
        composeRule.waitForIdle()
        val sheetHcBounds = composeRule
            .onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast Press titled sheet footer divider (${sheetHcBounds.height}) must be thicker than standard (${sheetStandardBounds.height})",
            sheetHcBounds.height > sheetStandardBounds.height,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressPeopleHubChromeAndSubViewBarAlignAcrossAllTabsAndResetOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val friendId = UUID(0L, 42L)
        val recentId = UUID(0L, 84L)
        val layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
        var showPeopleHub by mutableStateOf(true)

        try {
            host.subViews.reset()
            host.peopleHubTab.value = null
            setSessionFlow(
                host.session,
                "_friends",
                listOf(
                    Friend(
                        id = friendId,
                        name = "Alice Example",
                        online = true,
                        rightsGiven = FriendRights.ONLINE,
                        rightsHas = FriendRights.ONLINE,
                    ),
                ),
            )
            (host.session.autoPilot as MutableStateFlow<AutoPilotState>).value = AutoPilotState.WalkingTo(
                label = "Town Square",
                targetX = 128f,
                targetY = 128f,
                targetZ = 25f,
                distanceMeters = 24f,
            )
            host.session.hydrateRecentPeople(
                listOf(
                    RecentPerson(
                        id = recentId,
                        name = "Kira Vance",
                        source = RecentInteractionSource.LOCAL_CHAT,
                        lastSeenAtMs = System.currentTimeMillis() - 60_000L,
                    ),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                        Column(Modifier.size(1024.dp, 768.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("test_shell_subview_host"),
                            ) {
                                SubViewBarHost(
                                    host = host,
                                    screenKey = ScreenSubViewRegistry.SCREEN_PEOPLE,
                                    hideOnLcars = false,
                                )
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                if (showPeopleHub) {
                                    PeopleHubScreen(host = host)
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            fun shellSubViewBarBounds() = composeRule
                .onNode(
                    hasTestTag("themed_segmented_subview_bar") and
                        hasAnyAncestor(hasTestTag("test_shell_subview_host")),
                    useUnmergedTree = true,
                )
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            fun parentTabBarBounds() = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            fun autoPilotBannerBounds() = composeRule
                .onNodeWithTag("autopilot_status_banner", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            fun assertReadingWidth(label: String, checkAutoPilot: Boolean = true) {
                assertEquals(
                    "Expected READING width policy for $label",
                    SubViewBarWidthPolicy.READING,
                    host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
                )
                val parentBounds = parentTabBarBounds()
                assertTrue(
                    "Expected $label parent tab bar width (${parentBounds.width}) <= 524dp",
                    parentBounds.width <= 524.dp,
                )
                val shellBounds = shellSubViewBarBounds()
                assertTrue(
                    "Expected $label SubViewBarHost width (${shellBounds.width}) <= 524dp",
                    shellBounds.width <= 524.dp,
                )
                if (checkAutoPilot) {
                    val bannerBounds = autoPilotBannerBounds()
                    assertTrue(
                        "Expected $label AutoPilot banner width (${bannerBounds.width}) <= 524dp",
                        bannerBounds.width <= 524.dp,
                    )
                }
            }

            fun assertFullWorkspaceWidth(label: String, checkAutoPilot: Boolean = true) {
                assertEquals(
                    "Expected FULL_WORKSPACE width policy for $label",
                    SubViewBarWidthPolicy.FULL_WORKSPACE,
                    host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
                )
                val parentBounds = parentTabBarBounds()
                assertTrue(
                    "Expected $label parent tab bar width (${parentBounds.width}) >= 900dp",
                    parentBounds.width >= 900.dp,
                )
                val shellBounds = shellSubViewBarBounds()
                assertTrue(
                    "Expected $label SubViewBarHost width (${shellBounds.width}) >= 900dp",
                    shellBounds.width >= 900.dp,
                )
                if (checkAutoPilot) {
                    val bannerBounds = autoPilotBannerBounds()
                    assertTrue(
                        "Expected $label AutoPilot banner width (${bannerBounds.width}) >= 900dp",
                        bannerBounds.width >= 900.dp,
                    )
                }
            }

            // Friends single-pane starts at reading width.
            assertReadingWidth("Friends single-pane")

            // Selecting a friend enters two-pane mode -> parent tabs, banner, and SubViewBarHost expand.
            val _ = composeRule.onNodeWithText("Alice Example").performClick()
            composeRule.waitForIdle()
            assertFullWorkspaceWidth("Friends two-pane")

            // Dismissing the friend detail pane returns all chrome to reading width.
            val _ = composeRule
                .onNodeWithContentDescription("Close", substring = true)
                .performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Friends single-pane after close")

            // Nearby enters two-pane radar mode on 1024dp -> parent tabs and SubViewBarHost match child filter strip.
            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
            composeRule.waitForIdle()
            assertFullWorkspaceWidth("Nearby two-pane", checkAutoPilot = false)
            val nearbyFilterStrip = composeRule
                .onNodeWithTag("people_subscreen_filter_strip_radar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Nearby child filter strip width (${nearbyFilterStrip.width}) >= 900dp",
                nearbyFilterStrip.width >= 900.dp,
            )
            assertTrue(
                "Expected Nearby parent tab bar (${parentTabBarBounds().width}) to align with full-width filter strip (${nearbyFilterStrip.width})",
                abs(parentTabBarBounds().width.value - nearbyFilterStrip.width.value) <= 24f,
            )

            // Switching to Groups resets all chrome to reading width.
            val _ = composeRule.onNodeWithTag("people_hub_tab_groups").performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Groups single-pane")

            // Recent starts at reading width until a person is selected.
            val _ = composeRule.onNodeWithTag("people_hub_tab_recent").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Recent single-pane")

            // Selecting a recent person opens two-pane detail -> all chrome expands to full width.
            val _ = composeRule.onNodeWithTag("recent_person_row_$recentId").performClick()
            composeRule.waitForIdle()
            assertFullWorkspaceWidth("Recent two-pane")

            // Dismissing the recent person detail pane restores reading width.
            val _ = composeRule
                .onNode(
                    hasContentDescription("Close", substring = true) and
                        hasAnyAncestor(hasTestTag("recent_person_detail_sheet")),
                )
                .performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Recent single-pane after close")

            // Switching to Contacts keeps reading width.
            val _ = composeRule.onNodeWithTag("people_hub_tab_contacts").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertReadingWidth("Contacts single-pane")

            // Disposing PeopleHubScreen clears SCREEN_PEOPLE width policy cleanly.
            composeRule.runOnIdle { showPeopleHub = false }
            composeRule.waitForIdle()
            assertNull(
                "Expected SCREEN_PEOPLE width policy to clear on PeopleHubScreen dispose",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )
        } finally {
            setSessionFlow(host.session, "_friends", emptyList<Friend>())
            (host.session.autoPilot as MutableStateFlow<AutoPilotState>).value = AutoPilotState.Idle
            host.session.hydrateRecentPeople(emptyList())
            host.peopleHubTab.value = null
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pipBoyBottomPeopleHubTabBarFollowsActiveChildWidthPolicy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)

        try {
            host.subViews.reset()
            host.peopleHubTab.value = null

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                        Box(Modifier.size(1024.dp, 768.dp)) {
                            PeopleHubScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("people_hub_pipboy_bottom_tabs", useUnmergedTree = true).assertIsDisplayed()
            val friendsBottomBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Pip-Boy bottom PeopleHub tab bar width (${friendsBottomBar.width}) <= 764dp on Friends single-pane",
                friendsBottomBar.width <= 764.dp,
            )

            // Switch to Nearby two-pane -> bottom-docked parent tab bar expands to full workspace width.
            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
            composeRule.waitForIdle()
            val nearbyBottomBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Pip-Boy bottom PeopleHub tab bar width (${nearbyBottomBar.width}) >= 900dp on Nearby two-pane",
                nearbyBottomBar.width >= 900.dp,
            )

            // Switch to Groups -> bottom-docked parent tab bar returns to reading width.
            val _ = composeRule.onNodeWithTag("people_hub_tab_groups").performClick()
            composeRule.waitForIdle()
            val groupsBottomBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Pip-Boy bottom PeopleHub tab bar width (${groupsBottomBar.width}) <= 764dp on Groups single-pane",
                groupsBottomBar.width <= 764.dp,
            )
        } finally {
            host.peopleHubTab.value = null
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun embeddedPeopleHubInSplitCockpitOrFloaterUpdatesLocalTabsWithoutMutatingMainShellPolicy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
        var mode by mutableStateOf("floater")

        try {
            host.subViews.reset()
            host.peopleHubTab.value = null
            host.subViews.setActiveWidthPolicy(
                ScreenSubViewRegistry.SCREEN_PEOPLE,
                SubViewBarWidthPolicy.WIDE_GRID,
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                        Box(Modifier.size(1024.dp, 768.dp)) {
                            when (mode) {
                                "floater" -> CompositionLocalProvider(LocalEmbeddedInFloater provides true) {
                                    PeopleHubScreen(host = host)
                                }

                                "split" -> CompositionLocalProvider(LocalInSplitCockpitPane provides true) {
                                    PeopleHubScreen(host = host)
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Floater starts at local reading width without overwriting main-shell SCREEN_PEOPLE policy.
            val floaterFriendsBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected floater PeopleHub tab bar (${floaterFriendsBar.width}) <= 524dp on Friends single-pane",
                floaterFriendsBar.width <= 524.dp,
            )
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )

            // Switching floater to Nearby expands local tab bar without mutating main-shell policy.
            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
            composeRule.waitForIdle()
            val floaterNearbyBar = composeRule
                .onNodeWithTag("people_hub_tab_bar_container", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected floater PeopleHub tab bar (${floaterNearbyBar.width}) >= 900dp on Nearby two-pane",
                floaterNearbyBar.width >= 900.dp,
            )
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )
            assertFalse("Expected floater Radar not to mutate main-shell radarTwoPaneActive", host.subViews.radarTwoPaneActive.value)

            // Switching to split-cockpit pane and disposing must not overwrite or clear main-shell policy.
            composeRule.runOnIdle { mode = "split" }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )

            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )

            composeRule.runOnIdle { mode = "none" }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_PEOPLE),
            )
        } finally {
            host.peopleHubTab.value = null
            host.subViews.reset()
        }
    }
}
