package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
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
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.sectionTitleDividerStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PressChromeAlignmentRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun makePressShellState(
        host: ViewerHost,
        isWide: Boolean,
        selected: NavDestination,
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
}
