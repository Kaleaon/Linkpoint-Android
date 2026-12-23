package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpLayoutPackDescriptors
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavIndicatorRadius
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiquidGlassShellOverlayComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun rectAreaDp2(rect: DpRect): Float = (rect.right.value - rect.left.value).coerceAtLeast(0f) *
        (rect.bottom.value - rect.top.value).coerceAtLeast(0f)

    private fun intersectionAreaDp2(a: DpRect, b: DpRect): Float {
        val left = maxOf(a.left.value, b.left.value)
        val top = maxOf(a.top.value, b.top.value)
        val right = minOf(a.right.value, b.right.value)
        val bottom = minOf(a.bottom.value, b.bottom.value)
        return (right - left).coerceAtLeast(0f) * (bottom - top).coerceAtLeast(0f)
    }

    private fun assertWorldViewportBudgetAndTouchTargets(
        isWide: Boolean,
        viewportLabel: String,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = isWide,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("world_full_bleed_surface"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val worldBounds = composeRule.onNodeWithTag("world_full_bleed_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "[$viewportLabel] World content must render edge-to-edge behind floating glass chrome " +
                "(root=$rootBounds, world=$worldBounds)",
            abs(worldBounds.left.value - rootBounds.left.value) <= 1f &&
                abs(worldBounds.top.value - rootBounds.top.value) <= 1f &&
                abs(worldBounds.right.value - rootBounds.right.value) <= 1f &&
                abs(worldBounds.bottom.value - rootBounds.bottom.value) <= 1f,
        )

        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot()
        val navChromeTag = if (isWide) "shell_liquid_glass_rail" else "shell_liquid_glass_dock"
        val navChromeBounds = composeRule.onNodeWithTag(navChromeTag).getUnclippedBoundsInRoot()

        val rootArea = rectAreaDp2(rootBounds)
        assertTrue("[$viewportLabel] Root area must be positive", rootArea > 0f)
        val chromeArea = rectAreaDp2(topBarBounds) +
            rectAreaDp2(navChromeBounds) -
            intersectionAreaDp2(topBarBounds, navChromeBounds)
        val unobstructedFraction = 1f - (chromeArea / rootArea)
        assertTrue(
            "[$viewportLabel] Expected unobstructed World viewport >= ${LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION}, " +
                "got ${"%.4f".format(unobstructedFraction)} " +
                "(root=${rootBounds.width}x${rootBounds.height}, " +
                "topBar=${topBarBounds.width}x${topBarBounds.height}, " +
                "nav=${navChromeBounds.width}x${navChromeBounds.height})",
            unobstructedFraction >= LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION,
        )

        val tabsToCheck = if (isWide) NavDestination.ALL_ITEMS else NavDestination.COMPACT_ITEMS
        for (dest in tabsToCheck) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "[$viewportLabel] Tab ${dest.name} width ${tabBounds.width} must be >= 48.dp",
                tabBounds.width.value >= 47.5f,
            )
            assertTrue(
                "[$viewportLabel] Tab ${dest.name} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height.value >= 47.5f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun worldViewport360x800IsFullBleedAndMeetsUnobstructedBudget() {
        assertWorldViewportBudgetAndTouchTargets(isWide = false, viewportLabel = "360x800")
    }

    @Test
    fun worldViewport390x844IsFullBleedAndMeetsUnobstructedBudget() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        assertWorldViewportBudgetAndTouchTargets(isWide = false, viewportLabel = "390x844")
    }

    @Test
    fun worldViewport844x390IsFullBleedAndMeetsUnobstructedBudget() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        assertWorldViewportBudgetAndTouchTargets(isWide = true, viewportLabel = "844x390")
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun worldViewport1024x768IsFullBleedAndMeetsUnobstructedBudget() {
        assertWorldViewportBudgetAndTouchTargets(isWide = true, viewportLabel = "1024x768")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun worldViewport1280x800IsFullBleedAndMeetsUnobstructedBudget() {
        assertWorldViewportBudgetAndTouchTargets(isWide = true, viewportLabel = "1280x800")
    }

    @Test
    fun overlayInsetsPreventScrollableContentClippingInNarrowMode() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var measuredInsets = PaddingValues(0.dp)
        lateinit var listState: androidx.compose.foundation.lazy.LazyListState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Chat",
                        subtitle = "Nearby",
                        balance = "L$ 4,250",
                        isWide = false,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    val insets = LocalShellOverlayInsets.current
                    measuredInsets = insets
                    listState = rememberLazyListState()
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            top = insets.calculateTopPadding(),
                            bottom = insets.calculateBottomPadding(),
                        ),
                    ) {
                        items(25) { idx ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("overlay_list_item_$idx"),
                            ) {
                                Text("Item $idx")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Narrow overlay insets must provide positive top padding, got ${measuredInsets.calculateTopPadding()}",
            measuredInsets.calculateTopPadding() > 0.dp,
        )
        assertTrue(
            "Narrow overlay insets must provide positive bottom padding, got ${measuredInsets.calculateBottomPadding()}",
            measuredInsets.calculateBottomPadding() > 0.dp,
        )

        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot()
        val firstItemBounds = composeRule.onNodeWithTag("overlay_list_item_0").getUnclippedBoundsInRoot()
        assertTrue(
            "First list item top (${firstItemBounds.top}) must sit below floating top canopy (${topBarBounds.bottom})",
            firstItemBounds.top.value >= topBarBounds.bottom.value - 1f,
        )

        composeRule.runOnIdle {
            listState.requestScrollToItem(24)
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_liquid_glass_dock").getUnclippedBoundsInRoot()
        val lastItemBounds = composeRule.onNodeWithTag("overlay_list_item_24").getUnclippedBoundsInRoot()
        assertTrue(
            "Last list item bottom (${lastItemBounds.bottom}) must clear floating bottom dock (${dockBounds.top})",
            lastItemBounds.bottom.value <= dockBounds.top.value + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun overlayInsetsProvideStartAndTopWithZeroBottomInWideMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var measuredInsets = PaddingValues(0.dp)
        var reportedTopInsetDp = 0.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(
                    LocalShellTopOverlayInsetReporter provides { reportedTopInsetDp = it },
                ) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "Inventory",
                            subtitle = "My Inventory",
                            balance = "L$ 4,250",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.INVENTORY,
                            onSelectDestination = {},
                            layout = LayoutPacks.LIQUID_GLASS,
                        ),
                    ) {
                        measuredInsets = LocalShellOverlayInsets.current
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Wide mode must report positive top inset",
            measuredInsets.calculateTopPadding() > 0.dp && reportedTopInsetDp > 0.dp,
        )
        assertTrue(
            "Wide mode must report positive start inset for floating rail",
            measuredInsets.calculateStartPadding(LayoutDirection.Ltr) > 0.dp,
        )
        assertEquals(
            "Wide mode has no bottom dock and must report 0.dp bottom inset",
            0.dp,
            measuredInsets.calculateBottomPadding(),
        )
    }

    @Test
    fun glassEffectsDisabledFallbackPreservesAllChromeAndTouchTargets() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern",
                            balance = "L$ 0",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = LayoutPacks.LIQUID_GLASS,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_liquid_glass_root").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_liquid_glass_topbar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_liquid_glass_dock").assertIsDisplayed()
        for (dest in NavDestination.COMPACT_ITEMS) {
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(bounds.width.value >= 47.5f)
            assertTrue(bounds.height.value >= 47.5f)
        }
    }

    @Test
    fun liquidGlassTokensMatchCanonicalLinkpointDesignSpec() {
        assertEquals(NavIndicatorRadius(999.dp), LayoutPacks.LIQUID_GLASS.navIndicatorRadius)
        assertEquals(0.64f, LayoutPacks.LIQUID_GLASS.headerLetterSpacing, 0.001f)
        assertEquals(12, LpLayoutPackDescriptors.buildGeometryMap().getValue("liquid_glass").panelGapDp)
    }

    @Test
    fun topBarSubtitleUsesLiquidGlassSecondaryForegroundOnDarkOverlayPalettes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetPalettes = listOf("aurora", "stargate_atlantis", "liquid_glass_dark", "aero_aurora")
        var activePaletteKey by mutableStateOf(targetPalettes.first())
        var activeLook: ResolvedLook? = null
        var activeSurfaceContainerHigh = Color.Unspecified
        var activeSpecularHighlight = Color.Unspecified
        var activeIsLight = false
        val subtitleText = "Ahern (128, 128, 24)"

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(activePaletteKey),
                layout = LayoutPacks.LIQUID_GLASS,
            ) {
                val look = LocalLinkpointLook.current
                val lp = LocalLinkpoint.current
                activeLook = look
                activeSurfaceContainerHigh = MaterialTheme.colorScheme.surfaceContainerHigh
                activeSpecularHighlight = lp.specularHighlight
                activeIsLight = lp.isLight
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = subtitleText,
                        balance = "L$ 4,250",
                        isWide = false,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LayoutPacks.LIQUID_GLASS,
                        look = look,
                    ),
                ) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }

        for (paletteKey in targetPalettes) {
            composeRule.runOnIdle {
                activePaletteKey = paletteKey
            }
            composeRule.waitForIdle()

            val look = requireNotNull(activeLook) { "Expected activeLook for $paletteKey" }
            val subtitleNode = composeRule.onNodeWithText(subtitleText)
            subtitleNode.assertIsDisplayed()

            val layouts = mutableListOf<TextLayoutResult>()
            val getLayoutAction = subtitleNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
            assertNotNull("[$paletteKey] Top-bar subtitle should expose GetTextLayoutResult", getLayoutAction)
            assertEquals(true, getLayoutAction!!.action?.invoke(layouts))
            assertTrue("[$paletteKey] Expected TextLayoutResult for top-bar subtitle", layouts.isNotEmpty())
            val renderedColor = layouts.first().layoutInput.style.color
            assertEquals(
                "[$paletteKey] Top-bar subtitle must use look.liquidGlassSecondaryForeground",
                look.liquidGlassSecondaryForeground,
                renderedColor,
            )

            val overlaidTopBarBase = applyLiquidGlassOverlayTint(
                tint = activeSurfaceContainerHigh,
                overlayColor = look.paletteOverlayColor,
                overlayOpacity = look.paletteOverlayOpacity,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )
            val resolvedTopBarTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = overlaidTopBarBase,
                alpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                highlight = activeSpecularHighlight,
                isLight = activeIsLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
            )
            val topBarEnvelope = listOf(activeSurfaceContainerHigh.copy(alpha = 1f)) +
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = resolvedTopBarTint,
                    highlight = activeSpecularHighlight,
                    isLight = activeIsLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                )
            val worstContrast = topBarEnvelope.minOf { ColorContrast.contrastRatio(renderedColor, it) }
            assertTrue(
                "[$paletteKey] Top-bar subtitle contrast ${"%.2f".format(worstContrast)}:1 must be >= 4.5:1",
                worstContrast >= ColorContrast.WCAG_AA_TEXT - 0.01,
            )
        }
    }
}
