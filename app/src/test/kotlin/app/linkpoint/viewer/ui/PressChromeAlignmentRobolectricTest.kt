package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupPowers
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
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.sectionTitleDividerStyle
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
}
