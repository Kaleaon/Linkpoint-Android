package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.ShoppingWishlistBudgetCalculator
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.theme.CustomThemeCodec
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WideGridWidthPolicyComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertSharedTopRowInOrder(
        label: String,
        bounds: List<DpRect>,
        tolerance: Dp = 2.dp,
    ) {
        assertTrue("$label: expected at least 4 items, got ${bounds.size}", bounds.size >= 4)
        val rowTop = bounds.first().top
        for (i in 1 until bounds.size) {
            val deltaTop = abs(bounds[i].top.value - rowTop.value).dp
            assertTrue(
                "$label: expected item $i top (${bounds[i].top}) on same row as item 0 ($rowTop)",
                deltaTop <= tolerance,
            )
            assertTrue(
                "$label: expected item $i left (${bounds[i].left}) to be right of item ${i - 1} left (${bounds[i - 1].left})",
                bounds[i].left > bounds[i - 1].left,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun responsiveLazyColumnRespectsReadingWideGridAndFullWorkspacePoliciesUnderPress() {
        var policy by mutableStateOf(PanelContentWidthPolicy.READING)
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(1440, 900)
            override val isWindowFocused: Boolean = true
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1f),
                LocalWindowInfo provides windowInfo,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PRESS,
                ) {
                    Box(modifier = Modifier.size(1440.dp, 900.dp)) {
                        ResponsiveLazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            widthPolicy = policy,
                        ) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(64.dp)
                                        .testTag("responsive_lazy_probe"),
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val readingBounds = composeRule.onNodeWithTag("responsive_lazy_probe").getUnclippedBoundsInRoot()
        val readingWidth = readingBounds.right - readingBounds.left
        assertTrue(
            "Expected READING policy under Press (520.dp) to clamp width <= 524.dp, got $readingWidth",
            readingWidth <= 524.dp,
        )

        composeRule.runOnIdle { policy = PanelContentWidthPolicy.WIDE_GRID }
        composeRule.waitForIdle()
        val wideGridBounds = composeRule.onNodeWithTag("responsive_lazy_probe").getUnclippedBoundsInRoot()
        val wideGridWidth = wideGridBounds.right - wideGridBounds.left
        assertTrue(
            "Expected WIDE_GRID policy under Press to expand past 960.dp, got $wideGridWidth",
            wideGridWidth >= 960.dp,
        )

        composeRule.runOnIdle { policy = PanelContentWidthPolicy.FULL_WORKSPACE }
        composeRule.waitForIdle()
        val fullWorkspaceBounds = composeRule.onNodeWithTag("responsive_lazy_probe").getUnclippedBoundsInRoot()
        val fullWorkspaceWidth = fullWorkspaceBounds.right - fullWorkspaceBounds.left
        assertTrue(
            "Expected FULL_WORKSPACE policy under Press to expand past 960.dp, got $fullWorkspaceWidth",
            fullWorkspaceWidth >= 960.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun performanceDeckCuePadReachesFourColumnsWithinReadingCapAndAlignsUnderPress() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activeLayout by mutableStateOf(LayoutPacks.DEFAULT.copy(densityProfile = DensityProfile.COMFORTABLE))
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(1280, 800)
            override val isWindowFocused: Boolean = true
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1f),
                LocalWindowInfo provides windowInfo,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activeLayout,
                ) {
                    Box(modifier = Modifier.size(1280.dp, 800.dp)) {
                        PerformanceDeckScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("performance_deck_screen")
        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_pad_panel"))
        composeRule.waitForIdle()

        val defaultCuePanelBounds = composeRule.onNodeWithTag("performance_deck_cue_pad_panel")
            .getUnclippedBoundsInRoot()
        val defaultCuePanelWidth = defaultCuePanelBounds.right - defaultCuePanelBounds.left
        assertTrue(
            "Expected PerformanceDeck cue pad panel within 760dp reading cap on Default, got $defaultCuePanelWidth",
            defaultCuePanelWidth <= 764.dp,
        )

        val cues = host.performanceDeckState.value.config.cueMacros
        assertTrue("Expected at least 4 default cues", cues.size >= 4)
        val firstFourBounds = cues.take(4).map { cue ->
            composeRule.onNodeWithTag("performance_deck_cue_btn_${cue.id}")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
        }
        assertSharedTopRowInOrder(
            label = "PerformanceDeck HostCuePadGrid (1280dp Default+COMFORTABLE)",
            bounds = firstFourBounds,
        )

        // Switch to Press layout pack: cue pad must align to Press's 520dp reading measure with
        // the rest of PerformanceDeckScreen instead of jutting out as a WIDE_GRID panel.
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.PRESS.copy(densityProfile = DensityProfile.COMFORTABLE)
        }
        composeRule.waitForIdle()

        val _ = list.performScrollToNode(hasTestTag("performance_deck_cue_pad_panel"))
        composeRule.waitForIdle()
        val pressCuePanelBounds = composeRule.onNodeWithTag("performance_deck_cue_pad_panel")
            .getUnclippedBoundsInRoot()
        val pressCuePanelWidth = pressCuePanelBounds.right - pressCuePanelBounds.left
        assertTrue(
            "Expected PerformanceDeck cue pad panel within 520dp reading cap on Press, got $pressCuePanelWidth",
            pressCuePanelWidth <= 524.dp,
        )

        val _ = list.performScrollToNode(hasTestTag("performance_deck_set_header_panel"))
        composeRule.waitForIdle()
        val pressHeaderBounds = composeRule.onNodeWithTag("performance_deck_set_header_panel")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Press cue pad left (${pressCuePanelBounds.left}) to match header left (${pressHeaderBounds.left})",
            abs(pressCuePanelBounds.left.value - pressHeaderBounds.left.value) <= 2f,
        )
        assertTrue(
            "Expected Press cue pad right (${pressCuePanelBounds.right}) to match header right (${pressHeaderBounds.right})",
            abs(pressCuePanelBounds.right.value - pressHeaderBounds.right.value) <= 2f,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-land")
    fun appearanceBottomSheetLayoutPackGridReachesFourColumnsOn840dpTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(840, 900)
            override val isWindowFocused: Boolean = true
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1f),
                LocalWindowInfo provides windowInfo,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT.copy(densityProfile = DensityProfile.COMFORTABLE),
                ) {
                    Box(modifier = Modifier.size(840.dp, 900.dp)) {
                        AppearanceBottomSheet(host = app.host, onDismiss = {})
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val firstFourPacks = LayoutPacks.ALL.take(4)
        val _ = composeRule.onNode(androidx.compose.ui.test.hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("appearance_layout_packs_recessed_container"))
        composeRule.waitForIdle()
        val bounds = firstFourPacks.map { pack ->
            composeRule.onNodeWithTag("layout_pack_${pack.key}")
                .assertExists()
                .getUnclippedBoundsInRoot()
        }
        assertSharedTopRowInOrder(
            label = "AppearanceLayoutPackSection (840dp COMFORTABLE)",
            bounds = bounds,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun customThemeStudioSwatchGridReachesFourColumnsOn1024dpTabletAcrossAllDensities() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        var densityProfile by mutableStateOf(DensityProfile.COMPACT)
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(1024, 768)
            override val isWindowFocused: Boolean = true
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1f),
                LocalWindowInfo provides windowInfo,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT.copy(densityProfile = densityProfile),
                ) {
                    Box(modifier = Modifier.size(1024.dp, 768.dp)) {
                        AppearanceBottomSheet(host = app.host, onDismiss = {})
                    }
                }
            }
        }

        val firstFourTokens = CustomThemeCodec.EDITABLE_THEME_TOKENS.take(4)
        for (profile in listOf(DensityProfile.COMPACT, DensityProfile.STANDARD, DensityProfile.COMFORTABLE)) {
            composeRule.runOnIdle { densityProfile = profile }
            composeRule.waitForIdle()

            val bounds = firstFourTokens.map { token ->
                composeRule.onNodeWithTag("theme_token_${token.key}")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .getUnclippedBoundsInRoot()
            }
            assertSharedTopRowInOrder(
                label = "CustomThemeStudioTabContent swatches (1024dp $profile)",
                bounds = bounds,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun hudToolbarToyboxAvailableGridExpandsToFourColumnsOnWideTablet() {
        val layout = HudToolbarLayoutSettings.DEFAULT.copy(
            bottomButtons = listOf(HudToolbarActionCatalog.entries.first().id),
        )
        val expectedAvailable = HudToolbarActionCatalog.entries
            .filter { it.id !in layout.bottomButtons }
            .take(4)
        assertTrue("Expected at least 4 available HUD actions", expectedAvailable.size == 4)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT.copy(densityProfile = DensityProfile.COMFORTABLE),
                ) {
                    Box(modifier = Modifier.width(960.dp)) {
                        HudToolbarToyboxSheetBody(
                            layout = layout,
                            selectedEdge = HudToolbarDockEdge.BOTTOM,
                            onSelectEdge = {},
                            searchQuery = "",
                            onSearchQueryChange = {},
                            onSelectDisplayMode = {},
                            onMoveUp = {},
                            onMoveDown = {},
                            onRemove = {},
                            onAdd = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = expectedAvailable.map { spec ->
            composeRule.onNodeWithTag("hud_toolbar_add_${spec.id}")
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
        }
        assertSharedTopRowInOrder(
            label = "HudToolbarToyboxSheetBody available grid (960dp)",
            bounds = bounds,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun shoppingWishlistComparisonGridExpandsToFourColumnsOnWideTabletAndCollapsesAtLargeFont() {
        val items = (1..4).map { idx ->
            ShoppingWishlistItem(
                id = "dress-$idx",
                title = "Dress $idx",
                creatorName = "Atelier $idx",
                priceLinden = 250 + idx * 50,
                storeSlurl = "secondlife://Velvet%20Sim/128/64/25",
                category = "Dresses",
                decision = WishlistDecision.CONSIDERING,
                createdAtMs = idx * 1_000L,
                updatedAtMs = idx * 1_000L,
            )
        }
        val budgetRollup = ShoppingWishlistBudgetCalculator.calculate(
            items = items,
            ledger = emptyList(),
            config = LindenSpendGuardrailConfig(dailyCapLinden = 2_000),
        )
        var containerWidth by mutableStateOf(960.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT.copy(densityProfile = DensityProfile.COMFORTABLE),
                ) {
                    Box(modifier = Modifier.width(containerWidth)) {
                        ShoppingWishlistDrawerContent(
                            items = items,
                            budgetRollup = budgetRollup,
                            statusMessage = null,
                            onWearDemo = {},
                            onOpenDemoPicker = {},
                            onTeleport = {},
                            onToggleDecision = { _, _ -> },
                            onRemoveItem = {},
                            onLaunchBuyTour = {},
                            onRequestTrashSkipped = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val wideBounds = items.map { item ->
            composeRule.onNodeWithTag("shopping_wishlist_card_${item.id}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
        }
        assertSharedTopRowInOrder(
            label = "ShoppingWishlistDrawerContent comparison grid (960dp)",
            bounds = wideBounds,
        )

        // Collapse to 1 column on narrow 360dp phone at 1.5x accessibility font scale
        composeRule.runOnIdle {
            containerWidth = 360.dp
            fontScale = 1.5f
        }
        composeRule.waitForIdle()

        val firstCard = composeRule.onNodeWithTag("shopping_wishlist_card_dress-1").getUnclippedBoundsInRoot()
        val secondCard = composeRule.onNodeWithTag("shopping_wishlist_card_dress-2").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ShoppingWishlistDrawerContent to collapse to 1 column at 360dp 1.5x font scale",
            secondCard.top >= firstCard.bottom - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun estatePathfindingWalkabilityGridExpandsToFourColumnsOnWideTablet() {
        val worldInput = app.linkpoint.viewer.input.WorldInputController()

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT.copy(densityProfile = DensityProfile.COMFORTABLE),
                ) {
                    Box(modifier = Modifier.width(840.dp)) {
                        WalkabilityFieldsGrid(
                            aText = "100",
                            bText = "80",
                            cText = "60",
                            dText = "40",
                            fieldErrors = WalkabilityFieldErrors(),
                            onAChange = {},
                            onBChange = {},
                            onCChange = {},
                            onDChange = {},
                            worldInput = worldInput,
                            tagPrefix = "pathfinding_wide_walk",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds = listOf("a", "b", "c", "d").map { suffix ->
            composeRule.onNodeWithTag("pathfinding_wide_walk_$suffix")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
        }
        assertSharedTopRowInOrder(
            label = "EstatePathfindingTab WalkabilityFieldsGrid (840dp)",
            bounds = bounds,
        )
    }
}
