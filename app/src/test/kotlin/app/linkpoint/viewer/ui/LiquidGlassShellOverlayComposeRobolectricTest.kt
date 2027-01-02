package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpLayoutPackDescriptors
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.NavIndicatorRadius
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import app.linkpoint.viewer.ui.components.resolveParcelAudioBarCornerRadius
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun setHostOnlineStatus(host: ViewerHost, online: Boolean) {
        host.networkMonitor.setOnlineStatus(online)
        runBlocking {
            val _ = host.errorRecoveryManager.isOnline.first { it == online }
        }
    }

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        captionTop: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
        imeBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, captionTop, 0, 0))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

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
                        // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                        // geometry suites exercise the full 12-destination rail, so pin it explicitly.
                        navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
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

    @Test
    fun portraitWorldHudClearsCanopyAndDockWithoutDoubleCountingSafeArea() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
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
                    ),
                ) {
                    val shellOverlayInsets = LocalShellOverlayInsets.current
                    measuredInsets = shellOverlayInsets
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(shellOverlayInsets)
                            .testTag("world_hud_safe_container"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 32f
        val captionTopDp = 24f
        val cutoutTopDp = 36f
        val navBottomDp = 48f
        val cutoutBottomDp = 20f
        val cutoutLeftDp = 18f
        val cutoutRightDp = 22f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                captionTop = (captionTopDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutTop = (cutoutTopDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
                cutoutBottom = (cutoutBottomDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_liquid_glass_dock").getUnclippedBoundsInRoot()
        val hudBounds = composeRule.onNodeWithTag("world_hud_safe_container").getUnclippedBoundsInRoot()

        val expectedTop = measuredInsets.calculateTopPadding().value
        val expectedBottom = rootBounds.bottom.value - measuredInsets.calculateBottomPadding().value

        assertTrue("Top overlay inset must include safe top inset ($cutoutTopDp)", expectedTop > cutoutTopDp)
        assertTrue("Bottom overlay inset must include safe bottom inset ($navBottomDp)", measuredInsets.calculateBottomPadding().value > navBottomDp)
        assertEquals(
            "World HUD top must match top overlay inset without double-counting safe area (topBar.bottom=${topBarBounds.bottom})",
            expectedTop,
            hudBounds.top.value,
            1f,
        )
        assertEquals(
            "World HUD bottom must match dock top inset without double-counting safe area (dock.top=${dockBounds.top})",
            expectedBottom,
            hudBounds.bottom.value,
            1f,
        )
        assertTrue("World HUD top must clear floating top canopy", hudBounds.top.value >= topBarBounds.bottom.value - 1f)
        assertTrue("World HUD bottom must clear floating bottom dock", hudBounds.bottom.value <= dockBounds.top.value + 1f)
        assertEquals(
            "Uncovered start display cutout must remain applied in portrait mode",
            cutoutLeftDp,
            hudBounds.left.value,
            1f,
        )
        assertEquals(
            "Uncovered end display cutout must remain applied in portrait mode",
            rootBounds.right.value - cutoutRightDp,
            hudBounds.right.value,
            1f,
        )
    }

    @Test
    fun portraitMapControlsClearDockWithoutDoubleCountingBottomSafeArea() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Map",
                        subtitle = "Ahern",
                        balance = "L$ 4,250",
                        isWide = false,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.MAP,
                        onSelectDestination = {},
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    measuredInsets = LocalShellOverlayInsets.current
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(PaddingValues(12.dp).withShellOverlayBottom())
                                .safeBottomBarPadding()
                                .height(48.dp)
                                .fillMaxWidth()
                                .testTag("map_quick_actions_probe"),
                        )
                        MapPortraitActionFooter(
                            isConnected = true,
                            canTeleport = true,
                            onTeleport = {},
                            onBookmark = {},
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val navBottomDp = 48f
        val cutoutRightDp = 16f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_liquid_glass_dock").getUnclippedBoundsInRoot()
        val quickActionsBounds = composeRule.onNodeWithTag("map_quick_actions_probe").getUnclippedBoundsInRoot()
        val teleportButtonBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

        val bottomOverlayDp = measuredInsets.calculateBottomPadding().value
        assertTrue("Bottom overlay inset must include nav bar ($navBottomDp)", bottomOverlayDp > navBottomDp)
        assertEquals(
            "Map quick-action bar must sit directly above bottom dock + 12dp gap without double-counting nav bar",
            rootBounds.bottom.value - bottomOverlayDp - 12f,
            quickActionsBounds.bottom.value,
            1f,
        )
        assertEquals(
            "MapPortraitActionFooter button must sit directly above bottom dock + 8dp row padding without double-counting nav bar",
            rootBounds.bottom.value - bottomOverlayDp - 8f,
            teleportButtonBounds.bottom.value,
            1f,
        )
        assertTrue("Map teleport button must clear floating bottom dock", teleportButtonBounds.bottom.value <= dockBounds.top.value + 1f)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideModeConsumesStartAndTopWhileKeepingBottomAndEndSafeAreaUnconsumed() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern",
                        balance = "L$ 4,250",
                        isWide = true,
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
                    val shellOverlayInsets = LocalShellOverlayInsets.current
                    measuredInsets = shellOverlayInsets
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .padding(shellOverlayInsets)
                                .testTag("wide_world_hud_probe"),
                        )
                        MapPortraitActionFooter(
                            isConnected = true,
                            canTeleport = true,
                            onTeleport = {},
                            onBookmark = {},
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val captionTopDp = 34f
        val navBottomDp = 44f
        val cutoutLeftDp = 26f
        val cutoutRightDp = 20f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                captionTop = (captionTopDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val hudBounds = composeRule.onNodeWithTag("wide_world_hud_probe").getUnclippedBoundsInRoot()
        val teleportButtonBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

        assertEquals("Wide mode has no bottom dock", 0.dp, measuredInsets.calculateBottomPadding())
        assertEquals(
            "Wide mode start inset must be applied once",
            measuredInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            hudBounds.left.value,
            1f,
        )
        assertEquals(
            "Wide mode top inset must be applied once",
            measuredInsets.calculateTopPadding().value,
            hudBounds.top.value,
            1f,
        )
        assertEquals(
            "Wide mode bottom safe-area inset must remain unconsumed for HUD",
            rootBounds.bottom.value - navBottomDp,
            hudBounds.bottom.value,
            1f,
        )
        assertEquals(
            "Wide mode end cutout inset must remain unconsumed for HUD",
            rootBounds.right.value - cutoutRightDp,
            hudBounds.right.value,
            1f,
        )
        assertEquals(
            "Wide mode Map footer must still clear unconsumed bottom navigation bar once",
            rootBounds.bottom.value - navBottomDp - 8f,
            teleportButtonBounds.bottom.value,
            1f,
        )
    }

    @Test
    fun compactHeightMergedHeaderLeavesTopAndBottomSafeAreaUnconsumed() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setHostOnlineStatus(app.host, online = true)
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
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
                    val shellOverlayInsets = LocalShellOverlayInsets.current
                    measuredInsets = shellOverlayInsets
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(shellOverlayInsets)
                            .testTag("compact_merged_hud_probe"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val navBottomDp = 40f
        val cutoutLeftDp = 24f
        val cutoutRightDp = 18f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val hudBounds = composeRule.onNodeWithTag("compact_merged_hud_probe").getUnclippedBoundsInRoot()

        assertEquals("Merged header reports 0.dp top overlay inset", 0.dp, measuredInsets.calculateTopPadding())
        assertEquals("Wide mode reports 0.dp bottom overlay inset", 0.dp, measuredInsets.calculateBottomPadding())
        assertEquals(
            "Uncovered top safe-area inset must remain unconsumed when header is merged into rail",
            statusTopDp,
            hudBounds.top.value,
            1f,
        )
        assertEquals(
            "Uncovered bottom safe-area inset must remain unconsumed when bottom dock is hidden",
            rootBounds.bottom.value - navBottomDp,
            hudBounds.bottom.value,
            1f,
        )
        assertEquals(
            "Covered start rail inset must be applied once",
            measuredInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            hudBounds.left.value,
            1f,
        )
        assertEquals(
            "Uncovered end cutout inset must remain unconsumed",
            rootBounds.right.value - cutoutRightDp,
            hudBounds.right.value,
            1f,
        )
    }

    @Test
    fun portraitImeHidesDockAndPreservesImeClearanceWithoutDoubleCountingTop() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern",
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
                    ),
                ) {
                    val shellOverlayInsets = LocalShellOverlayInsets.current
                    measuredInsets = shellOverlayInsets
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(shellOverlayInsets)
                            .testTag("ime_hud_probe"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 30f
        val navBottomDp = 44f
        val imeBottomDp = 240f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                imeBottom = (imeBottomDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val hudBounds = composeRule.onNodeWithTag("ime_hud_probe").getUnclippedBoundsInRoot()

        assertEquals("IME hides bottom dock so bottom overlay inset must be 0.dp", 0.dp, measuredInsets.calculateBottomPadding())
        assertEquals(
            "Top safe-area inset must be applied once when IME is visible",
            measuredInsets.calculateTopPadding().value,
            hudBounds.top.value,
            1f,
        )
        assertEquals(
            "Content must clear IME without double-counting bottom insets",
            rootBounds.bottom.value - imeBottomDp,
            hudBounds.bottom.value,
            1f,
        )
    }

    @Test
    fun worldViewport320x533UltraCompactMeetsUnobstructedBudgetAndCollapsedHeader() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = false,
                        isCompactHeight = false,
                        isUltraCompactWidth = true,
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
        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_liquid_glass_dock").getUnclippedBoundsInRoot()

        composeRule.onNodeWithText("Ahern (128, 128, 24)").assertDoesNotExist()
        assertTrue(
            "[320x533] Collapsed header height ${topBarBounds.height} must be within " +
                "$SHELL_COMPACT_HEADER_MIN_HEIGHT..$SHELL_COMPACT_HEADER_MAX_HEIGHT",
            topBarBounds.height.value >= SHELL_COMPACT_HEADER_MIN_HEIGHT.value - 0.5f &&
                topBarBounds.height.value <= SHELL_COMPACT_HEADER_MAX_HEIGHT.value + 0.5f,
        )

        val rootArea = rectAreaDp2(rootBounds)
        val chromeArea = rectAreaDp2(topBarBounds) +
            rectAreaDp2(dockBounds) -
            intersectionAreaDp2(topBarBounds, dockBounds)
        val unobstructedFraction = 1f - (chromeArea / rootArea)
        assertTrue(
            "[320x533] Expected unobstructed World viewport >= ${LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION}, " +
                "got ${"%.4f".format(unobstructedFraction)} " +
                "(root=${rootBounds.width}x${rootBounds.height}, " +
                "topBar=${topBarBounds.width}x${topBarBounds.height}, " +
                "dock=${dockBounds.width}x${dockBounds.height})",
            unobstructedFraction >= LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION,
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "[320x533] Tab ${dest.name} width ${tabBounds.width} must be >= 48.dp",
                tabBounds.width.value >= 47.5f,
            )
            assertTrue(
                "[320x533] Tab ${dest.name} height ${tabBounds.height} must be >= 48.dp",
                tabBounds.height.value >= 47.5f,
            )
        }
    }

    @Test
    fun overflowingLandscapeRailOverlaysStayWithinRailBounds() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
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
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail").getUnclippedBoundsInRoot()
        val bottomOverlayBounds = composeRule
            .onNodeWithTag("adaptive_rail_overflow_bottom")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Bottom overflow overlay ($bottomOverlayBounds) must stay within rail bounds ($railBounds)",
            bottomOverlayBounds.left.value >= railBounds.left.value - 1f &&
                bottomOverlayBounds.top.value >= railBounds.top.value - 1f &&
                bottomOverlayBounds.right.value <= railBounds.right.value + 1f &&
                bottomOverlayBounds.bottom.value <= railBounds.bottom.value + 1f,
        )

        repeat(4) {
            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
                composeRule.waitForIdle()
            }
        }

        val topOverlayBounds = composeRule
            .onNodeWithTag("adaptive_rail_overflow_top")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Top overflow overlay ($topOverlayBounds) must stay within rail bounds ($railBounds)",
            topOverlayBounds.left.value >= railBounds.left.value - 1f &&
                topOverlayBounds.top.value >= railBounds.top.value - 1f &&
                topOverlayBounds.right.value <= railBounds.right.value + 1f &&
                topOverlayBounds.bottom.value <= railBounds.bottom.value + 1f,
        )
    }

    @Test
    fun landscapeNonWorldContentClearsStatusNavAndEndCutoutWithoutDoubleCountingStartRail() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setHostOnlineStatus(app.host, online = true)
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Chat",
                        subtitle = "Nearby",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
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
                    val shellOverlayInsets = LocalShellOverlayInsets.current
                    measuredInsets = shellOverlayInsets
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = shellOverlayInsets.calculateStartPadding(LayoutDirection.Ltr),
                                top = shellOverlayInsets.calculateTopPadding(),
                            )
                            .testTag("landscape_non_world_content"),
                    ) {
                        MapPortraitActionFooter(
                            isConnected = true,
                            canTeleport = true,
                            onTeleport = {},
                            onBookmark = {},
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val navBottomDp = 40f
        val cutoutLeftDp = 24f
        val cutoutRightDp = 18f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("landscape_non_world_content").getUnclippedBoundsInRoot()
        val teleportButtonBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

        assertEquals("Merged header reports 0.dp top overlay inset when online", 0.dp, measuredInsets.calculateTopPadding())
        assertEquals("Landscape rail hides bottom dock", 0.dp, measuredInsets.calculateBottomPadding())
        assertEquals(
            "Non-World content must clear top status bar on 844x390 landscape",
            statusTopDp,
            contentBounds.top.value,
            1f,
        )
        assertEquals(
            "Non-World content must clear bottom navigation bar on 844x390 landscape",
            rootBounds.bottom.value - navBottomDp,
            contentBounds.bottom.value,
            1f,
        )
        assertEquals(
            "Non-World content must clear end display cutout on 844x390 landscape",
            rootBounds.right.value - cutoutRightDp,
            contentBounds.right.value,
            1f,
        )
        assertEquals(
            "Non-World content must clear start rail once without double-counting start cutout",
            measuredInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            contentBounds.left.value,
            1f,
        )
        assertEquals(
            "Child safeBottomBarPadding() must not double-count consumed bottom nav bar",
            rootBounds.bottom.value - navBottomDp - 8f,
            teleportButtonBounds.bottom.value,
            1f,
        )
    }

    private fun assertTabletNonWorldContentClearsSafeAreaInsets(
        qualifiers: String,
        viewportLabel: String,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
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
                    val shellOverlayInsets = LocalShellOverlayInsets.current
                    measuredInsets = shellOverlayInsets
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = shellOverlayInsets.calculateStartPadding(LayoutDirection.Ltr),
                                top = shellOverlayInsets.calculateTopPadding(),
                            )
                            .testTag("tablet_non_world_content"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val captionTopDp = 32f
        val navBottomDp = 44f
        val cutoutLeftDp = 24f
        val cutoutRightDp = 20f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                captionTop = (captionTopDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("tablet_non_world_content").getUnclippedBoundsInRoot()

        assertEquals("[$viewportLabel] Wide mode reports 0.dp bottom overlay inset", 0.dp, measuredInsets.calculateBottomPadding())
        assertEquals(
            "[$viewportLabel] Non-World content must clear start rail once",
            measuredInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            contentBounds.left.value,
            1f,
        )
        assertEquals(
            "[$viewportLabel] Non-World content must clear top bar once",
            measuredInsets.calculateTopPadding().value,
            contentBounds.top.value,
            1f,
        )
        assertEquals(
            "[$viewportLabel] Non-World content must clear bottom navigation bar",
            rootBounds.bottom.value - navBottomDp,
            contentBounds.bottom.value,
            1f,
        )
        assertEquals(
            "[$viewportLabel] Non-World content must clear end display cutout",
            rootBounds.right.value - cutoutRightDp,
            contentBounds.right.value,
            1f,
        )
    }

    @Test
    fun tablet1024x768NonWorldContentClearsBottomNavAndEndCutout() {
        assertTabletNonWorldContentClearsSafeAreaInsets(
            qualifiers = "w1024dp-h768dp-land",
            viewportLabel = "1024x768",
        )
    }

    @Test
    fun tablet1280x800NonWorldContentClearsBottomNavAndEndCutout() {
        assertTabletNonWorldContentClearsSafeAreaInsets(
            qualifiers = "w1280dp-h800dp-land",
            viewportLabel = "1280x800",
        )
    }

    @Test
    fun portraitImeOpenSnackbarClearsKeyboardWithoutSubtractingNavBar() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val snack = remember { SnackbarHostState() }
            LaunchedEffect(Unit) {
                val _ = snack.showSnackbar("Message sent")
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Chat",
                        subtitle = "Nearby",
                        balance = "L$ 4,250",
                        isWide = false,
                        snack = snack,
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
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 30f
        val navBottomDp = 44f
        val cutoutLeftDp = 16f
        val cutoutRightDp = 20f
        val imeBottomDp = 240f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
                imeBottom = (imeBottomDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertEquals(
            "Snackbar must sit directly above keyboard (plus 12dp surface padding) without subtracting nav bar",
            rootBounds.bottom.value - imeBottomDp - 12f,
            snackbarBounds.bottom.value,
            1f,
        )
        assertEquals(
            "Snackbar must clear start display cutout when no start rail is shown",
            cutoutLeftDp + 12f,
            snackbarBounds.left.value,
            1f,
        )
        assertEquals(
            "Snackbar must clear end display cutout",
            rootBounds.right.value - cutoutRightDp - 12f,
            snackbarBounds.right.value,
            1f,
        )
    }

    @Test
    fun tabletImeClosedSnackbarClearsBottomNavBarStartRailAndEndCutout() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val snack = remember { SnackbarHostState() }
            LaunchedEffect(Unit) {
                val _ = snack.showSnackbar("Saved outfit")
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Inventory",
                        subtitle = "My Inventory",
                        balance = "L$ 4,250",
                        isWide = true,
                        snack = snack,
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
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val navBottomDp = 44f
        val cutoutLeftDp = 24f
        val cutoutRightDp = 20f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertEquals(
            "Tablet snackbar must clear bottom navigation bar (plus 12dp surface padding) when IME is closed",
            rootBounds.bottom.value - navBottomDp - 12f,
            snackbarBounds.bottom.value,
            1f,
        )
        assertEquals(
            "Tablet snackbar must clear start rail once without double-counting start cutout",
            measuredInsets.calculateStartPadding(LayoutDirection.Ltr).value + 12f,
            snackbarBounds.left.value,
            1f,
        )
        assertEquals(
            "Tablet snackbar must clear end display cutout",
            rootBounds.right.value - cutoutRightDp - 12f,
            snackbarBounds.right.value,
            1f,
        )
    }

    @Test
    fun landscapeMergedHeaderErrorRecoveryBannerClearsStatusBarAndPushesNonWorldContent() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setHostOnlineStatus(app.host, online = true)
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)
        var reportedTopInsetDp = 0.dp

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(
                    LocalShellTopOverlayInsetReporter provides { reportedTopInsetDp = it },
                ) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "Chat",
                            subtitle = "Nearby",
                            balance = "L$ 4,250",
                            isWide = true,
                            isCompactHeight = true,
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
                        val shellOverlayInsets = LocalShellOverlayInsets.current
                        measuredInsets = shellOverlayInsets
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(
                                    start = shellOverlayInsets.calculateStartPadding(LayoutDirection.Ltr),
                                    top = shellOverlayInsets.calculateTopPadding(),
                                )
                                .testTag("merged_error_banner_content"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val cutoutTopDp = 34f
        val navBottomDp = 40f
        val cutoutLeftDp = 24f
        val cutoutRightDp = 18f

        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutTop = (cutoutTopDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        assertEquals("Online merged header must keep topOverlayInsetDp at 0.dp", 0.dp, measuredInsets.calculateTopPadding())
        assertEquals("Online merged header must report 0.dp to LocalShellTopOverlayInsetReporter", 0.dp, reportedTopInsetDp)
        composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()

        try {
            setHostOnlineStatus(app.host, online = false)
            composeRule.waitForIdle()

            val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val contentBounds = composeRule.onNodeWithTag("merged_error_banner_content").getUnclippedBoundsInRoot()

            assertTrue(
                "ErrorRecoveryBanner top (${bannerBounds.top}) must clear status bar and top cutout ($cutoutTopDp)",
                bannerBounds.top.value >= cutoutTopDp - 1f,
            )
            assertTrue(
                "Active ErrorRecoveryBanner must report positive topOverlayInsetDp (${measuredInsets.calculateTopPadding()})",
                measuredInsets.calculateTopPadding().value >= bannerBounds.bottom.value - 1f,
            )
            assertEquals(
                "LocalShellTopOverlayInsetReporter must match topOverlayInsetDp when ErrorRecoveryBanner is active",
                measuredInsets.calculateTopPadding().value,
                reportedTopInsetDp.value,
                1f,
            )
            assertTrue(
                "Non-World content top (${contentBounds.top}) must start below ErrorRecoveryBanner (${bannerBounds.bottom})",
                contentBounds.top.value >= bannerBounds.bottom.value - 1f,
            )
            assertEquals(
                "Non-World content top must match banner bottom without double-counting status bar",
                bannerBounds.bottom.value,
                contentBounds.top.value,
                1f,
            )
        } finally {
            setHostOnlineStatus(app.host, online = true)
            composeRule.waitForIdle()
        }

        composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()
        assertEquals("Restoring online state must reset topOverlayInsetDp to 0.dp", 0.dp, measuredInsets.calculateTopPadding())
        assertEquals("Restoring online state must reset LocalShellTopOverlayInsetReporter to 0.dp", 0.dp, reportedTopInsetDp)
    }

    private fun assertWideTabletTopBarPreservesTitleWidth(
        qualifiers: String,
        viewportLabel: String,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        try {
            app.host.setPrivacyShieldManualEnabled(true)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = true,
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
            composeRule.waitForIdle()

            val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "[$viewportLabel] Wide LiquidGlass top bar (${topBarBounds.width}) must stay within 400.dp pill cap",
                topBarBounds.width.value <= 401f,
            )

            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "[$viewportLabel] LiquidGlass title slot (${titleSlotBounds.width}) must retain readable width (>= 120.dp) even with Privacy Shield active",
                titleSlotBounds.width.value >= 120f,
            )
            composeRule.onNodeWithText("World").assertIsDisplayed()
        } finally {
            app.host.setPrivacyShieldManualEnabled(false)
        }
    }

    @Test
    fun wideTablet768dpTopBarCollapsesSecondaryActionsAndPreservesTitleWidth() {
        assertWideTabletTopBarPreservesTitleWidth(
            qualifiers = "w768dp-h1024dp-port",
            viewportLabel = "768x1024",
        )
    }

    @Test
    fun wideTablet1024dpTopBarCollapsesSecondaryActionsAndPreservesTitleWidth() {
        assertWideTabletTopBarPreservesTitleWidth(
            qualifiers = "w1024dp-h768dp-land",
            viewportLabel = "1024x768",
        )
    }

    @Test
    fun wideTablet1280dpTopBarCollapsesSecondaryActionsAndPreservesTitleWidth() {
        assertWideTabletTopBarPreservesTitleWidth(
            qualifiers = "w1280dp-h800dp-land",
            viewportLabel = "1280x800",
        )
    }

    private fun assertPortraitOverflowingCapsuleDockInsetsChevrons(
        layoutDirection: LayoutDirection,
        directionLabel: String,
    ) {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        RuntimeEnvironment.setFontScale(1.6f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selectedDestination by mutableStateOf(NavDestination.COMPACT_ITEMS.first())
        val minInsetDp = LIQUID_GLASS_DOCK_OVERFLOW_CHEVRON_INSET.value - 0.5f

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                        val look = LocalLinkpointLook.current
                        LiquidGlassShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Ahern",
                                balance = "L$ 4,250",
                                isWide = false,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                layout = LayoutPacks.LIQUID_GLASS,
                                look = look,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_liquid_glass_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val expectedClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
                barHeight = dockBounds.height,
                verticalPadding = LookResolver.densityTokensFor(LayoutPacks.LIQUID_GLASS.densityProfile).microSpacing,
            )
            val resolvedMinInsetDp = maxOf(minInsetDp, expectedClearance.value - 0.5f)
            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
                .assertIsDisplayed()
            val overflowEndBounds = composeRule.onNodeWithTag("adaptive_nav_overflow_end_chevron")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()

            if (layoutDirection == LayoutDirection.Ltr) {
                val endInset = dockBounds.right.value - overflowEndBounds.right.value
                assertTrue(
                    "[$directionLabel] End overflow chevron ($overflowEndBounds) must clear capsule right edge ($dockBounds, expected>=$expectedClearance), got ${endInset}dp",
                    endInset >= resolvedMinInsetDp,
                )
            } else {
                val endInset = overflowEndBounds.left.value - dockBounds.left.value
                assertTrue(
                    "[$directionLabel] End overflow chevron ($overflowEndBounds) must clear capsule left edge ($dockBounds, expected>=$expectedClearance), got ${endInset}dp",
                    endInset >= resolvedMinInsetDp,
                )
            }

            composeRule.runOnIdle {
                selectedDestination = NavDestination.COMPACT_ITEMS.last()
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_start")
                .assertIsDisplayed()
            val overflowStartBounds = composeRule.onNodeWithTag("adaptive_nav_overflow_start_chevron")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            if (layoutDirection == LayoutDirection.Ltr) {
                val startInset = overflowStartBounds.left.value - dockBounds.left.value
                assertTrue(
                    "[$directionLabel] Start overflow chevron ($overflowStartBounds) must clear capsule left edge ($dockBounds, expected>=$expectedClearance), got ${startInset}dp",
                    startInset >= resolvedMinInsetDp,
                )
            } else {
                val startInset = dockBounds.right.value - overflowStartBounds.right.value
                assertTrue(
                    "[$directionLabel] Start overflow chevron ($overflowStartBounds) must clear capsule right edge ($dockBounds, expected>=$expectedClearance), got ${startInset}dp",
                    startInset >= resolvedMinInsetDp,
                )
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun portraitOverflowingCapsuleDockInsetsChevronsInLtr() {
        assertPortraitOverflowingCapsuleDockInsetsChevrons(
            layoutDirection = LayoutDirection.Ltr,
            directionLabel = "LTR",
        )
    }

    @Test
    fun portraitOverflowingCapsuleDockInsetsChevronsInRtl() {
        assertPortraitOverflowingCapsuleDockInsetsChevrons(
            layoutDirection = LayoutDirection.Rtl,
            directionLabel = "RTL",
        )
    }

    @Test
    fun containerFormAdaptiveCompactNavBarInsetsFrostedChevronsInLtrAndRtl() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        var activeDirection by mutableStateOf(LayoutDirection.Ltr)
        val inset = LIQUID_GLASS_DOCK_OVERFLOW_CHEVRON_INSET

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides activeDirection) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    Box(
                        modifier = Modifier
                            .width(240.dp)
                            .testTag("frosted_container_nav_host"),
                    ) {
                        AdaptiveCompactNavBar(
                            forceScroll = true,
                            surfaceTreatment = SurfaceTreatment.FROSTED,
                            overflowChevronInset = inset,
                        ) {
                            repeat(6) { idx ->
                                Box(
                                    modifier = Modifier
                                        .adaptiveItemModifier(selected = idx == 0, minScrollItemWidth = 84.dp)
                                        .testTag("container_nav_item_$idx"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Tab $idx")
                                }
                            }
                        }
                    }
                }
            }
        }

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnIdle { activeDirection = direction }
            composeRule.waitForIdle()

            val hostBounds = composeRule.onNodeWithTag("frosted_container_nav_host").getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
                .assertIsDisplayed()
            val endBounds = composeRule.onNodeWithTag("adaptive_nav_overflow_end_chevron")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val actualInset = if (direction == LayoutDirection.Ltr) {
                hostBounds.right.value - endBounds.right.value
            } else {
                endBounds.left.value - hostBounds.left.value
            }
            assertTrue(
                "[$direction] Container-form frosted chevron must be inset >= $inset (got ${actualInset}dp)",
                actualInset >= inset.value - 0.5f,
            )
        }
    }

    @Test
    fun landscapeMergedRailHeaderBudgetsHeightAndSeparatesDividerFromTabs() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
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
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val headerBounds = composeRule.onNodeWithTag("shell_compact_rail_header")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val dividerBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail_header_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val firstTabBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.ALL_ITEMS.first().testTagKey}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Merged rail header height (${headerBounds.height}) must preserve 48.dp touch target",
            headerBounds.height.value >= 47.5f,
        )
        assertTrue(
            "Merged rail header ($headerBounds) must sit inside floating rail ($railBounds)",
            headerBounds.top.value >= railBounds.top.value - 0.5f,
        )
        assertTrue(
            "Rail header divider (${dividerBounds.top}) must sit below merged rail header (${headerBounds.bottom})",
            dividerBounds.top.value >= headerBounds.bottom.value - 0.5f,
        )
        assertTrue(
            "First rail destination tab (${firstTabBounds.top}) must clear header divider (${dividerBounds.bottom})",
            firstTabBounds.top.value >= dividerBounds.bottom.value - 0.5f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideStartRailWithStartCutoutCentersTopCanopyWithoutDoubleStartPadding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setHostOnlineStatus(app.host, online = true)
        lateinit var hostView: View
        var measuredStartInsetDp = 0.dp

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Inventory",
                        subtitle = "My Inventory",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = false,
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
                    measuredStartInsetDp = LocalShellOverlayInsets.current.calculateStartPadding(LayoutDirection.Ltr)
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val cutoutLeftDp = 48f
        val cutoutRightDp = 32f
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val paneStartDp = measuredStartInsetDp.value
        val paneEndDp = rootBounds.right.value - cutoutRightDp
        val expectedCenterX = (paneStartDp + paneEndDp) / 2f
        val actualCenterX = (topBarBounds.left.value + topBarBounds.right.value) / 2f

        assertEquals(
            "Floating top canopy must center in [startOverlayInsetDp, viewportEnd - endCutout] with zero double start padding " +
                "(paneStart=$paneStartDp, paneEnd=$paneEndDp, topBar=$topBarBounds)",
            expectedCenterX,
            actualCenterX,
            1.5f,
        )
        assertTrue(
            "Floating top canopy top (${topBarBounds.top}) must clear ${statusTopDp}dp status bar",
            topBarBounds.top.value >= statusTopDp - 0.5f,
        )
        assertTrue(
            "Floating top canopy right (${topBarBounds.right}) must clear ${cutoutRightDp}dp end cutout",
            topBarBounds.right.value <= paneEndDp + 0.5f,
        )
    }

    @Test
    fun wideMergedHeaderErrorBannerWithStartCutoutAvoidsDoubleStartPadding() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setHostOnlineStatus(app.host, online = false)
        try {
            lateinit var hostView: View
            var measuredStartInsetDp = 0.dp

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern",
                            balance = "L$ 4,250",
                            isWide = true,
                            isCompactHeight = true,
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
                        measuredStartInsetDp = LocalShellOverlayInsets.current.calculateStartPadding(LayoutDirection.Ltr)
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
            composeRule.waitForIdle()

            val density = hostView.resources.displayMetrics.density
            val statusTopDp = 28f
            val cutoutLeftDp = 48f
            val cutoutRightDp = 24f
            composeRule.runOnIdle {
                dispatchInsets(
                    view = hostView,
                    statusTop = (statusTopDp * density).toInt(),
                    cutoutLeft = (cutoutLeftDp * density).toInt(),
                    cutoutRight = (cutoutRightDp * density).toInt(),
                )
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
            val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertEquals(
                "Merged-header error banner must start at startOverlayInsetDp without double start padding",
                measuredStartInsetDp.value,
                bannerBounds.left.value,
                1.5f,
            )
            assertEquals(
                "Merged-header error banner must apply top safe-area inset",
                statusTopDp,
                bannerBounds.top.value,
                1.5f,
            )
            assertEquals(
                "Merged-header error banner must apply end safe-area inset",
                cutoutRightDp,
                rootBounds.right.value - bannerBounds.right.value,
                1.5f,
            )
        } finally {
            setHostOnlineStatus(app.host, online = true)
        }
    }

    @Test
    fun portraitWithoutStartRailPreservesFullTopAndHorizontalSafeTopBarPadding() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setHostOnlineStatus(app.host, online = true)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Inventory",
                        subtitle = "My Inventory",
                        balance = "L$ 4,250",
                        isWide = false,
                        isCompactHeight = false,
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
                    Box(Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val cutoutLeftDp = 36f
        val cutoutRightDp = 20f
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val panelGapDp = LpLayoutModel.geometryFor(LayoutPacks.LIQUID_GLASS.key).panelGapDp.toFloat()
        val rootBounds = composeRule.onNodeWithTag("shell_liquid_glass_root").getUnclippedBoundsInRoot()
        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Portrait top canopy top (${topBarBounds.top}) must clear ${statusTopDp}dp status bar",
            topBarBounds.top.value >= statusTopDp - 0.5f,
        )
        assertEquals(
            "Portrait top canopy left must preserve start cutout + panelGap via safeTopBarPadding()",
            cutoutLeftDp + panelGapDp,
            topBarBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Portrait top canopy right must preserve end cutout + panelGap via safeTopBarPadding()",
            cutoutRightDp + panelGapDp,
            rootBounds.right.value - topBarBounds.right.value,
            1.5f,
        )
    }

    private fun verifyBookNonRailLeadingPane(
        viewportWidthInt: Int,
        viewportHeightInt: Int,
        layoutDirection: LayoutDirection,
        isWide: Boolean = false,
        keypadActive: Boolean = false,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var leadingPaneBottomDockEmitted: Boolean? = null
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp
        val keypadState = if (keypadActive) {
            KeypadModeState(
                hasNoTouchscreen = true,
                hasDpadNavigation = true,
                has12KeyKeyboard = true,
            )
        } else {
            KeypadModeState.INACTIVE
        }

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
            val widthPx = with(density) { viewportWidthInt.dp.toPx() }
            val heightPx = with(density) { viewportHeightInt.dp.toPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx.toInt(),
                ),
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
                LocalKeypadMode provides keypadState,
            ) {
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
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = viewportWidthInt.dp,
                        ),
                    ) {
                        leadingPaneBottomDockEmitted = LocalShellLeadingPaneBottomDock.current
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.BOOK,
                            currentPosture = bookPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = widthPx,
                            containerMaxHeightPx = heightPx,
                            worldWeight = 0.5f,
                            dockedWeight = 0.5f,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        val startCutoutDp = 12f
        val endCutoutDp = 28f
        val cutoutLeftDp = if (layoutDirection == LayoutDirection.Ltr) startCutoutDp else endCutoutDp
        val cutoutRightDp = if (layoutDirection == LayoutDirection.Ltr) endCutoutDp else startCutoutDp
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (16f * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        assertEquals(
            "LocalShellLeadingPaneBottomDock must be true for ${viewportWidthInt}dp BOOK non-rail ($layoutDirection)",
            true,
            leadingPaneBottomDockEmitted,
        )
        assertEquals(
            "Start rail must not render in ${viewportWidthInt}dp BOOK non-rail ($layoutDirection)",
            0,
            composeRule.onAllNodesWithTag("shell_liquid_glass_rail").fetchSemanticsNodes().size,
        )

        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_liquid_glass_dock")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()

        assertEquals(
            "Top canopy ($topBarBounds) must not intersect hinge ($hingeBounds) in ${viewportWidthInt}dp BOOK ($layoutDirection)",
            0f,
            intersectionAreaDp2(topBarBounds, hingeBounds),
            0.01f,
        )
        assertEquals(
            "Bottom dock ($dockBounds) must not intersect hinge ($hingeBounds) in ${viewportWidthInt}dp BOOK ($layoutDirection)",
            0f,
            intersectionAreaDp2(dockBounds, hingeBounds),
            0.01f,
        )
        assertEquals(
            "Bottom dock ($dockBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            0f,
            intersectionAreaDp2(dockBounds, secondaryPaneBounds),
            0.01f,
        )
        assertEquals(
            "Trailing split pane must clear status bar top inset without consuming leading-pane top canopy",
            24f,
            secondaryPaneBounds.top.value,
            2f,
        )
        assertEquals(
            "Trailing split pane must clear navigation bar bottom inset without leading-pane dock padding",
            viewportHeightInt.toFloat() - 16f,
            secondaryPaneBounds.bottom.value,
            2f,
        )
        assertTrue(
            "Trailing split pane bottom (${secondaryPaneBounds.bottom}) must extend below leading-pane dock top (${dockBounds.top})",
            secondaryPaneBounds.bottom.value > dockBounds.top.value,
        )

        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK top canopy ($topBarBounds) must stay strictly left of hinge ($hingeBounds)",
                topBarBounds.left.value >= 0f && topBarBounds.right.value <= hingeBounds.left.value + 1f,
            )
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK bottom dock ($dockBounds) must stay strictly left of hinge ($hingeBounds)",
                dockBounds.left.value >= 0f && dockBounds.right.value <= hingeBounds.left.value + 1f,
            )
        } else {
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK top canopy ($topBarBounds) must stay strictly right of hinge ($hingeBounds)",
                topBarBounds.left.value >= hingeBounds.right.value - 1f &&
                    topBarBounds.right.value <= viewportWidthInt.toFloat() + 1f,
            )
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK bottom dock ($dockBounds) must stay strictly right of hinge ($hingeBounds)",
                dockBounds.left.value >= hingeBounds.right.value - 1f &&
                    dockBounds.right.value <= viewportWidthInt.toFloat() + 1f,
            )
        }

        val panelGapDp = LpLayoutModel.geometryFor(LayoutPacks.LIQUID_GLASS.key).panelGapDp.toFloat()
        val expectedLeadingPaneWidth = viewportWidthInt / 2f - hingeHalfWidthDp
        val expectedDockWidth = expectedLeadingPaneWidth - startCutoutDp - panelGapDp * 2f
        assertEquals(
            "End cutout on trailing pane must not squeeze leading-pane bottom dock width",
            expectedDockWidth,
            dockBounds.width.value,
            2f,
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48dp in ${viewportWidthInt}dp BOOK ($layoutDirection)",
                tabBounds.width.value >= 47.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48dp in ${viewportWidthInt}dp BOOK ($layoutDirection)",
                tabBounds.height.value >= 47.5f,
            )
        }
    }

    private fun verifyBookStartRailCanopy(
        viewportWidthInt: Int,
        viewportHeightInt: Int,
        isWide: Boolean,
        isCompactHeight: Boolean,
        layoutDirection: LayoutDirection,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var leadingPaneBottomDockEmitted: Boolean? = null
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
            val heightPx = with(density) { viewportHeightInt.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx,
                ),
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = LayoutPacks.LIQUID_GLASS,
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = viewportWidthInt.dp,
                        ),
                    ) {
                        leadingPaneBottomDockEmitted = LocalShellLeadingPaneBottomDock.current
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                cutoutLeft = (12f * density).toInt(),
                cutoutRight = (24f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        assertEquals(
            "LocalShellLeadingPaneBottomDock must be false when start rail hides bottom dock",
            false,
            leadingPaneBottomDockEmitted,
        )
        assertEquals(
            "Bottom dock must be hidden when start rail is active",
            0,
            composeRule.onAllNodesWithTag("shell_liquid_glass_dock").fetchSemanticsNodes().size,
        )

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val hingeRect = DpRect(
            left = hingeLeftDp.dp,
            top = 0.dp,
            right = hingeRightDp.dp,
            bottom = viewportHeightInt.dp,
        )

        assertEquals(
            "Top canopy ($topBarBounds) must not intersect start rail ($railBounds) in ${viewportWidthInt}dp BOOK ($layoutDirection)",
            0f,
            intersectionAreaDp2(topBarBounds, railBounds),
            0.01f,
        )
        assertEquals(
            "Top canopy ($topBarBounds) must not intersect hinge ($hingeRect) in ${viewportWidthInt}dp BOOK ($layoutDirection)",
            0f,
            intersectionAreaDp2(topBarBounds, hingeRect),
            0.01f,
        )

        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK top canopy ($topBarBounds) must sit strictly between rail ($railBounds) and hinge ($hingeRect)",
                topBarBounds.left.value >= railBounds.right.value - 1f &&
                    topBarBounds.right.value <= hingeRect.left.value + 1f,
            )
        } else {
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK top canopy ($topBarBounds) must sit strictly between hinge ($hingeRect) and rail ($railBounds)",
                topBarBounds.left.value >= hingeRect.right.value - 1f &&
                    topBarBounds.right.value <= railBounds.left.value + 1f,
            )
        }
    }

    @Test
    fun bookFoldable600LtrConstrainsCanopyAndDockToLeadingPane() {
        verifyBookNonRailLeadingPane(
            viewportWidthInt = 600,
            viewportHeightInt = 600,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable600RtlConstrainsCanopyAndDockToLeadingPane() {
        verifyBookNonRailLeadingPane(
            viewportWidthInt = 600,
            viewportHeightInt = 600,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Test
    fun bookFoldable700LtrConstrainsCanopyAndDockToLeadingPane() {
        verifyBookNonRailLeadingPane(
            viewportWidthInt = 700,
            viewportHeightInt = 600,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable700RtlConstrainsCanopyAndDockToLeadingPane() {
        verifyBookNonRailLeadingPane(
            viewportWidthInt = 700,
            viewportHeightInt = 600,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Test
    fun bookFoldable700CompactHeightWithRailConstrainsCanopyBetweenRailAndHingeInLtr() {
        verifyBookStartRailCanopy(
            viewportWidthInt = 700,
            viewportHeightInt = 420,
            isWide = false,
            isCompactHeight = true,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable700CompactHeightWithRailConstrainsCanopyBetweenHingeAndRailInRtl() {
        verifyBookStartRailCanopy(
            viewportWidthInt = 700,
            viewportHeightInt = 420,
            isWide = false,
            isCompactHeight = true,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Test
    fun bookFoldable840WideWithRailConstrainsCanopyBetweenRailAndHingeInLtr() {
        verifyBookStartRailCanopy(
            viewportWidthInt = 840,
            viewportHeightInt = 600,
            isWide = true,
            isCompactHeight = false,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable840WideWithRailConstrainsCanopyBetweenHingeAndRailInRtl() {
        verifyBookStartRailCanopy(
            viewportWidthInt = 840,
            viewportHeightInt = 600,
            isWide = true,
            isCompactHeight = false,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Test
    fun bookFoldable840KeypadNonRailConstrainsCanopyAndDockToLeadingPane() {
        verifyBookNonRailLeadingPane(
            viewportWidthInt = 840,
            viewportHeightInt = 600,
            layoutDirection = LayoutDirection.Ltr,
            isWide = true,
            keypadActive = true,
        )
    }

    @Test
    fun bookNullHingeAndFlatPosturePreserveCenteredCanopyAndFullWidthDock() {
        RuntimeEnvironment.setQualifiers("w640dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var leadingPaneBottomDockEmitted: Boolean? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern",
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
                            viewportWidthDp = 640.dp,
                        ),
                    ) {
                        leadingPaneBottomDockEmitted = LocalShellLeadingPaneBottomDock.current
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val flatTopBar = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot()
        val flatDock = composeRule.onNodeWithTag("shell_liquid_glass_dock").getUnclippedBoundsInRoot()
        assertFalse(
            "FLAT posture must emit LocalShellLeadingPaneBottomDock = false",
            leadingPaneBottomDockEmitted ?: true,
        )
        assertTrue(
            "FLAT 640dp top canopy ($flatTopBar) must keep full-width centered geometry",
            flatTopBar.width.value > 580f,
        )
        assertEquals(
            "FLAT 640dp top canopy ($flatTopBar) must stay horizontally centered",
            320f,
            (flatTopBar.left.value + flatTopBar.right.value) / 2f,
            1.5f,
        )
        assertTrue(
            "FLAT 640dp bottom dock ($flatDock) must keep full-width geometry",
            flatDock.width.value > 580f,
        )

        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                hingeBoundsPx = null,
            )
        }
        composeRule.waitForIdle()

        val nullHingeTopBar = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot()
        val nullHingeDock = composeRule.onNodeWithTag("shell_liquid_glass_dock").getUnclippedBoundsInRoot()
        assertFalse(
            "Null-hinge BOOK posture must emit LocalShellLeadingPaneBottomDock = false",
            leadingPaneBottomDockEmitted ?: true,
        )
        assertTrue(
            "Null-hinge BOOK top canopy ($nullHingeTopBar) must fall back to full-width centered geometry",
            nullHingeTopBar.width.value > 580f,
        )
        assertEquals(
            "Null-hinge BOOK top canopy ($nullHingeTopBar) must stay horizontally centered",
            320f,
            (nullHingeTopBar.left.value + nullHingeTopBar.right.value) / 2f,
            1.5f,
        )
        assertTrue(
            "Null-hinge BOOK bottom dock ($nullHingeDock) must fall back to full-width geometry",
            nullHingeDock.width.value > 580f,
        )
    }

    @Test
    fun bookPolishedGlassSecondaryPaneClearsSystemBarsAndSnackbarStaysInLeadingPane() {
        val viewportWidthInt = 640
        val viewportHeightInt = 600
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
        val snackbarHostState = SnackbarHostState()
        lateinit var hostView: View
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
            val widthPx = with(density) { viewportWidthInt.dp.toPx() }
            val heightPx = with(density) { viewportHeightInt.dp.toPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx.toInt(),
                ),
            )
            LaunchedEffect(snackbarHostState) {
                val _ = snackbarHostState.showSnackbar("Polished Book snackbar")
            }
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern",
                            balance = "L$ 4,250",
                            isWide = false,
                            snack = snackbarHostState,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = polishedPack,
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = viewportWidthInt.dp,
                        ),
                    ) {
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.BOOK,
                            currentPosture = bookPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = widthPx,
                            containerMaxHeightPx = heightPx,
                            worldWeight = 0.5f,
                            dockedWeight = 0.5f,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (16f * density).toInt(),
                cutoutLeft = (12f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithText("Polished Book snackbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "PolishedGlassShell secondary pane top (${secondaryPaneBounds.top}) must clear status bar (>= 24dp)",
            secondaryPaneBounds.top.value >= 23.5f,
        )
        assertEquals(
            "PolishedGlassShell secondary pane bottom must clear 16dp navigation bar in Book posture",
            viewportHeightInt.toFloat() - 16f,
            secondaryPaneBounds.bottom.value,
            2f,
        )
        assertTrue(
            "PolishedGlassShell snackbar ($snackbarBounds) must stay strictly left of Book hinge ($hingeLeftDp)",
            snackbarBounds.right.value <= hingeLeftDp + 1f,
        )
    }

    private fun verifyBookLiquidGlassStartRailErrorBanner(isCompactHeight: Boolean) {
        val viewportWidthInt = 840
        val viewportHeightInt = if (isCompactHeight) 420 else 600
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setHostOnlineStatus(app.host, online = false)
        lateinit var hostView: View
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp

        try {
            composeRule.setContent {
                hostView = LocalView.current
                val density = LocalDensity.current
                val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
                val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
                val heightPx = with(density) { viewportHeightInt.dp.roundToPx() }
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = hingeLeftPx,
                        top = 0,
                        right = hingeRightPx,
                        bottom = heightPx,
                    ),
                )
                CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                        LiquidGlassShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Ahern",
                                balance = "L$ 4,250",
                                isWide = true,
                                isCompactHeight = isCompactHeight,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                                layout = LayoutPacks.LIQUID_GLASS,
                                splitMode = SplitCockpitMode.BOOK,
                                isSplitCockpitOpen = true,
                                viewportWidthDp = viewportWidthInt.dp,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }

            val density = hostView.resources.displayMetrics.density
            composeRule.runOnIdle {
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    cutoutLeft = (12f * density).toInt(),
                    cutoutRight = (28f * density).toInt(),
                )
            }
            composeRule.waitForIdle()

            val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "ErrorRecoveryBanner ($bannerBounds) must start after rail (${railBounds.right}) and stay left of hinge ($hingeLeftDp) (compactHeight=$isCompactHeight)",
                bannerBounds.left.value >= railBounds.right.value - 1f &&
                    bannerBounds.right.value <= hingeLeftDp + 1f,
            )
        } finally {
            setHostOnlineStatus(app.host, online = true)
        }
    }

    @Test
    fun bookLiquidGlassStartRailErrorBannerStaysInLeadingPaneStandard() {
        verifyBookLiquidGlassStartRailErrorBanner(isCompactHeight = false)
    }

    @Test
    fun bookLiquidGlassStartRailErrorBannerStaysInLeadingPaneMergedHeader() {
        verifyBookLiquidGlassStartRailErrorBanner(isCompactHeight = true)
    }

    private fun verifyBookLiquidGlassSnackbar(isWide: Boolean) {
        val viewportWidthInt = if (isWide) 840 else 640
        val viewportHeightInt = 600
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val snackbarHostState = SnackbarHostState()
        lateinit var hostView: View
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
            val heightPx = with(density) { viewportHeightInt.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx,
                ),
            )
            LaunchedEffect(snackbarHostState) {
                val _ = snackbarHostState.showSnackbar("Liquid Book snackbar wide=$isWide")
            }
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern",
                            balance = "L$ 4,250",
                            isWide = isWide,
                            snack = snackbarHostState,
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = LayoutPacks.LIQUID_GLASS,
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = viewportWidthInt.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (16f * density).toInt(),
                cutoutLeft = (12f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val snackbarBounds = composeRule.onNodeWithText("Liquid Book snackbar wide=$isWide")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "LiquidGlassShell snackbar ($snackbarBounds) must stay strictly left of hinge ($hingeLeftDp) (isWide=$isWide)",
            snackbarBounds.right.value <= hingeLeftDp + 1f,
        )
        if (isWide) {
            val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "LiquidGlassShell wide snackbar ($snackbarBounds) must start clear of start rail (${railBounds.right})",
                snackbarBounds.left.value >= railBounds.right.value - 1f,
            )
        }
    }

    @Test
    fun bookLiquidGlassSnackbarStaysInLeadingPaneWithoutRail() {
        verifyBookLiquidGlassSnackbar(isWide = false)
    }

    @Test
    fun bookLiquidGlassSnackbarStaysInLeadingPaneWithRail() {
        verifyBookLiquidGlassSnackbar(isWide = true)
    }

    @Test
    fun bookWorldParcelAudioBarClampsToLeadingPaneAndUsesRoundedLiquidGlassCorners() {
        val viewportWidthInt = 700
        val viewportHeightInt = 600
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/liquid-book.mp3")
        lateinit var hostView: View
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
            val heightPx = with(density) { viewportHeightInt.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx,
                ),
            )
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern",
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
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = viewportWidthInt.dp,
                        ),
                    ) {
                        ShellBodyWithOverlayInsets(
                            host = app.host,
                            destination = NavDestination.WORLD,
                            shellHeight = viewportHeightInt.dp,
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (16f * density).toInt(),
                cutoutLeft = (12f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val audioBarBounds = composeRule.onNodeWithTag("parcel_audio_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "World ParcelAudioBar ($audioBarBounds) must stay strictly left of Book hinge ($hingeLeftDp)",
            audioBarBounds.left.value >= 0f && audioBarBounds.right.value <= hingeLeftDp + 1f,
        )
        assertEquals(
            "Floating World ParcelAudioBar under Liquid Glass must use layout.cornerLarge rounded corners",
            LayoutPacks.LIQUID_GLASS.cornerLarge,
            resolveParcelAudioBarCornerRadius(
                floatingOverlay = true,
                layout = LayoutPacks.LIQUID_GLASS,
            ),
        )
        assertEquals(
            "Docked non-World ParcelAudioBar must remain rectangular (0.dp corner radius)",
            0.dp,
            resolveParcelAudioBarCornerRadius(
                floatingOverlay = false,
                layout = LayoutPacks.LIQUID_GLASS,
            ),
        )
    }

    @Test
    fun nonWorldShellBodyWithOverlayInsetsZeroesTopAndStartWhilePreservingEndAndBottom() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var observedInsets by mutableStateOf<PaddingValues?>(null)
        val providedInsets = PaddingValues(start = 88.dp, top = 72.dp, end = 14.dp, bottom = 64.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalShellOverlayInsets provides providedInsets) {
                    ShellBodyWithOverlayInsets(
                        host = app.host,
                        destination = NavDestination.CHAT,
                        shellHeight = 800.dp,
                    ) {
                        observedInsets = LocalShellOverlayInsets.current
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("non_world_body_probe"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val actual = checkNotNull(observedInsets)
        assertEquals("Non-World start overlay inset must be zeroed", 0.dp, actual.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals("Non-World top overlay inset must be zeroed", 0.dp, actual.calculateTopPadding())
        assertEquals("Non-World end overlay inset must be preserved", 14.dp, actual.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals("Non-World bottom overlay inset must be preserved", 64.dp, actual.calculateBottomPadding())

        val bodyBounds = composeRule.onNodeWithTag("non_world_body_probe")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals("Non-World body must pad start exactly once", 88f, bodyBounds.left.value, 1.5f)
        assertEquals("Non-World body must pad top exactly once", 72f, bodyBounds.top.value, 1.5f)
    }

    @Test
    fun portraitLargeFontScaleCollapsesHeaderDropsCanopyPaddingAndShrinksTopOverlayInset() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var fontScale by mutableFloatStateOf(1.0f)
        var reportedTopInsetDp by mutableStateOf(0.dp)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                LocalShellTopOverlayInsetReporter provides { reportedTopInsetDp = it },
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    val look = LocalLinkpointLook.current
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern",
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
        }
        composeRule.waitForIdle()

        // 1.0x: uncollapsed two-line header with subtitle and extra canopy vertical padding.
        val _ = composeRule.onNodeWithText("World").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ahern").assertIsDisplayed()
        val uncollapsedTopBar = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val uncollapsedInsetDp = reportedTopInsetDp
        assertTrue(
            "At 1.0x, LiquidGlass canopy must include extra vertical padding (top=${uncollapsedTopBar.top})",
            uncollapsedTopBar.top > 0.dp,
        )
        assertTrue(
            "At 1.0x, reported topOverlayInsetDp ($uncollapsedInsetDp) must exceed canopy height (${uncollapsedTopBar.height}) due to vertical padding",
            uncollapsedInsetDp > uncollapsedTopBar.height,
        )

        // 1.5x: collapsed single-line header hides subtitle, drops extra canopy vertical padding, and shrinks topOverlayInsetDp.
        composeRule.runOnIdle { fontScale = 1.5f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("World").assertIsDisplayed()
        composeRule.onNodeWithText("Ahern").assertDoesNotExist()
        val collapsed15TopBar = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val collapsed15InsetDp = reportedTopInsetDp
        assertEquals(
            "At 1.5x, collapsed LiquidGlass canopy must drop top vertical padding",
            0f,
            collapsed15TopBar.top.value,
            0.5f,
        )
        assertEquals(
            "At 1.5x, topOverlayInsetDp must match collapsed canopy height without extra vertical padding",
            collapsed15TopBar.height.value,
            collapsed15InsetDp.value,
            1.0f,
        )
        assertTrue(
            "At 1.5x, collapsed topOverlayInsetDp ($collapsed15InsetDp) must be smaller than 1.0x uncollapsed inset ($uncollapsedInsetDp)",
            collapsed15InsetDp < uncollapsedInsetDp,
        )

        // 2.0x: collapsed single-line header hides subtitle and drops extra canopy vertical padding while keeping title visible.
        composeRule.runOnIdle { fontScale = 2.0f }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("World").assertIsDisplayed()
        composeRule.onNodeWithText("Ahern").assertDoesNotExist()
        val collapsed20TopBar = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val collapsed20InsetDp = reportedTopInsetDp
        assertEquals(
            "At 2.0x, collapsed LiquidGlass canopy must drop top vertical padding",
            0f,
            collapsed20TopBar.top.value,
            0.5f,
        )
        assertEquals(
            "At 2.0x, topOverlayInsetDp must match collapsed canopy height without extra vertical padding",
            collapsed20TopBar.height.value,
            collapsed20InsetDp.value,
            1.0f,
        )
    }

    @Test
    fun compactHeightBook720dp_liquidGlassShell_collapsesSecondaryActionsAndPreservesTitleSpace() {
        val viewportWidthInt = 720
        val viewportHeightInt = 420
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp
        var capturedChromeMode: RenderedNavChromeMode? = null
        app.host.setPocketModeEnabled(true)

        try {
            composeRule.setContent {
                val density = LocalDensity.current
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = with(density) { hingeLeftDp.dp.roundToPx() },
                        top = 0,
                        right = with(density) { hingeRightDp.dp.roundToPx() },
                        bottom = with(density) { viewportHeightInt.dp.roundToPx() },
                    ),
                )
                CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                        val look = LocalLinkpointLook.current
                        LiquidGlassShell(
                            state = ShellChromeState(
                                title = "Ahern Welcome Hub",
                                subtitle = "128, 128, 25",
                                balance = "L$ 4,250",
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = viewportWidthInt.dp,
                                splitMode = SplitCockpitMode.BOOK,
                                isSplitCockpitOpen = true,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.CHAT,
                                onSelectDestination = {},
                                layout = LayoutPacks.LIQUID_GLASS,
                                look = look,
                            ),
                        ) {
                            capturedChromeMode = LocalRenderedNavChromeMode.current
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals(
                "Compact-height narrow book LiquidGlassShell must publish START_RAIL via LocalRenderedNavChromeMode",
                RenderedNavChromeMode.START_RAIL,
                capturedChromeMode,
            )
            val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            composeRule.onNodeWithTag("shell_liquid_glass_dock").assertDoesNotExist()

            val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Compact-height book LiquidGlass canopy ($topBarBounds) must stay strictly between rail " +
                    "(${railBounds.right}) and hinge ($hingeLeftDp)",
                topBarBounds.left.value >= railBounds.right.value - 1f &&
                    topBarBounds.right.value <= hingeLeftDp + 1.5f,
            )

            // Secondary status pill must collapse to compact icon-only width under useBookCompactRail.
            val pocketPillBounds = composeRule.onNodeWithTag("topbar_pocket_mode_pill")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "PocketModeHeaderPill ($pocketPillBounds) must collapse to compact mode (width <= 60dp)",
                pocketPillBounds.width.value <= 60f,
            )

            val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "shell_header_title_slot ($titleBounds) must retain readable uncrushed width (>= 36dp)",
                titleBounds.width.value >= 36f,
            )
        } finally {
            app.host.setPocketModeEnabled(false)
        }
    }

    @Test
    fun wideBook960dp_liquidGlassShell_clampsCanopyWithoutFrame1FallbackOverClamp() {
        val viewportWidthInt = 960
        val viewportHeightInt = 700
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hingeLeftDp = viewportWidthInt / 2f
        val hingeRightDp = viewportWidthInt / 2f
        val packGeometry = LpLayoutModel.geometryFor(LayoutPacks.LIQUID_GLASS.key)
        val panelGapDp = packGeometry.panelGapDp.toFloat()

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                val density = LocalDensity.current
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = with(density) { hingeLeftDp.dp.roundToPx() },
                        top = 0,
                        right = with(density) { hingeRightDp.dp.roundToPx() },
                        bottom = with(density) { viewportHeightInt.dp.roundToPx() },
                    ),
                )
                CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                        val look = LocalLinkpointLook.current
                        LiquidGlassShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Ahern",
                                balance = "L$ 4,250",
                                isWide = true,
                                isCompactHeight = false,
                                viewportWidthDp = viewportWidthInt.dp,
                                splitMode = SplitCockpitMode.BOOK,
                                isSplitCockpitOpen = true,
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
            }

            composeRule.mainClock.advanceTimeByFrame()
            val frame1Bounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Wide book LiquidGlass frame-1 canopy ($frame1Bounds) must stay left of hinge ($hingeLeftDp)",
                frame1Bounds.right.value <= hingeLeftDp + 1.5f,
            )

            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()

            val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val settledBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val expectedMaxCanopyWidthDp = minOf(
                400f,
                hingeLeftDp - railBounds.right.value - panelGapDp * 2f,
            )
            assertTrue(
                "Settled wide book LiquidGlass canopy ($settledBounds) must clear start rail (${railBounds.right}) " +
                    "and hinge ($hingeLeftDp)",
                settledBounds.left.value >= railBounds.right.value - 1f &&
                    settledBounds.right.value <= hingeLeftDp + 1.5f,
            )
            assertEquals(
                "Settled wide book LiquidGlass canopy width must match resolved book canopy max width",
                expectedMaxCanopyWidthDp,
                settledBounds.width.value,
                2.0f,
            )
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun nonCompactHeightNarrowBook720x800_liquidGlassShell_providesCompactBarChromeMode() {
        val viewportWidthInt = 720
        val viewportHeightInt = 800
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp
        var capturedChromeMode: RenderedNavChromeMode? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = with(density) { hingeLeftDp.dp.roundToPx() },
                    top = 0,
                    right = with(density) { hingeRightDp.dp.roundToPx() },
                    bottom = with(density) { viewportHeightInt.dp.roundToPx() },
                ),
            )
            // Seed START_RAIL externally to prove LiquidGlassShell publishes COMPACT_BAR when
            // non-compact-height narrow book keeps the leading-pane bottom dock.
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalRenderedNavChromeMode provides RenderedNavChromeMode.START_RAIL,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    val look = LocalLinkpointLook.current
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "Ahern Welcome Hub",
                            subtitle = "128, 128, 25",
                            balance = "L$ 4,250",
                            isWide = false,
                            isCompactHeight = false,
                            viewportWidthDp = viewportWidthInt.dp,
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.CHAT,
                            onSelectDestination = {},
                            layout = LayoutPacks.LIQUID_GLASS,
                            look = look,
                        ),
                    ) {
                        capturedChromeMode = LocalRenderedNavChromeMode.current
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(RenderedNavChromeMode.COMPACT_BAR, capturedChromeMode)
        val _ = composeRule.onNodeWithTag("shell_liquid_glass_dock").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_liquid_glass_rail").assertDoesNotExist()
    }

    private fun verifyBookNonWorldSecondarySafeArea(
        usePolishedGlass: Boolean,
        destination: NavDestination,
        expectedChildTag: String,
        dualPaneInventory: Boolean = false,
        imeBottomDp: Float = 0f,
    ) {
        val viewportWidthInt = 640
        val viewportHeightInt = 600
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previousDualPane = app.host.inventoryPaneCoordinator.dualPaneEnabled.value
        app.host.inventoryPaneCoordinator.setDualPaneEnabled(dualPaneInventory)
        lateinit var hostView: View
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp
        val pack = if (usePolishedGlass) {
            LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }
        } else {
            LayoutPacks.LIQUID_GLASS
        }

        try {
            composeRule.setContent {
                hostView = LocalView.current
                val density = LocalDensity.current
                val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
                val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
                val widthPx = with(density) { viewportWidthInt.dp.toPx() }
                val heightPx = with(density) { viewportHeightInt.dp.toPx() }
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = hingeLeftPx,
                        top = 0,
                        right = hingeRightPx,
                        bottom = heightPx.toInt(),
                    ),
                )
                val shellState = ShellChromeState(
                    title = destination.label,
                    subtitle = "Ahern",
                    balance = "L$ 4,250",
                    isWide = false,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = destination,
                    onSelectDestination = {},
                    layout = pack,
                    splitMode = SplitCockpitMode.BOOK,
                    isSplitCockpitOpen = true,
                    viewportWidthDp = viewportWidthInt.dp,
                )
                val splitBody: @Composable () -> Unit = {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = destination,
                        splitMode = SplitCockpitMode.BOOK,
                        posture = bookPosture,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        paneMode = PersistentSidePaneMode.RADAR,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                        primaryContent = { Box(Modifier.fillMaxSize()) },
                    )
                }
                CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                        if (usePolishedGlass) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.BOTTOM_DOCK,
                                state = shellState,
                                content = splitBody,
                            )
                        } else {
                            LiquidGlassShell(
                                state = shellState,
                                content = splitBody,
                            )
                        }
                    }
                }
            }

            val density = hostView.resources.displayMetrics.density
            val statusTopDp = 24f
            val navBottomDp = 16f
            composeRule.runOnIdle {
                dispatchInsets(
                    view = hostView,
                    statusTop = (statusTopDp * density).toInt(),
                    navBottom = (navBottomDp * density).toInt(),
                    cutoutLeft = (12f * density).toInt(),
                    cutoutRight = (28f * density).toInt(),
                    imeBottom = (imeBottomDp * density).toInt(),
                )
            }
            composeRule.waitForIdle()

            val secondaryContentBounds = composeRule.onNodeWithTag(expectedChildTag)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val detailOuterPaddingDp = if (expectedChildTag == "non_world_detail_pane") 4f else 0f

            if (usePolishedGlass) {
                assertTrue(
                    "PolishedGlassShell non-world trailing pane ($expectedChildTag) top (${secondaryContentBounds.top}) must clear status bar (>= ${statusTopDp + detailOuterPaddingDp}dp)",
                    secondaryContentBounds.top.value >= statusTopDp + detailOuterPaddingDp - 0.5f,
                )
            } else {
                assertEquals(
                    "LiquidGlassShell non-world trailing pane ($expectedChildTag) top must clear 24dp status bar without double padding",
                    statusTopDp + detailOuterPaddingDp,
                    secondaryContentBounds.top.value,
                    2f,
                )
            }

            val expectedBottomDp = if (imeBottomDp > 0f) {
                viewportHeightInt.toFloat() - imeBottomDp - detailOuterPaddingDp
            } else {
                viewportHeightInt.toFloat() - navBottomDp - detailOuterPaddingDp
            }
            assertEquals(
                "Non-world trailing pane ($expectedChildTag, polished=$usePolishedGlass, ime=$imeBottomDp) bottom must align to expected safe-area/IME bottom",
                expectedBottomDp,
                secondaryContentBounds.bottom.value,
                2f,
            )
        } finally {
            app.host.inventoryPaneCoordinator.setDualPaneEnabled(previousDualPane)
        }
    }

    @Test
    fun bookLiquidGlassNonWorldDetailPaneClearsStatusAndNavigationBars() {
        verifyBookNonWorldSecondarySafeArea(
            usePolishedGlass = false,
            destination = NavDestination.CHAT,
            expectedChildTag = "non_world_detail_pane",
        )
    }

    @Test
    fun bookLiquidGlassNonWorldRadarMapPaneClearsStatusAndNavigationBars() {
        verifyBookNonWorldSecondarySafeArea(
            usePolishedGlass = false,
            destination = NavDestination.MORE,
            expectedChildTag = "persistent_radar_map_pane",
        )
    }

    @Test
    fun bookLiquidGlassNonWorldDualPaneInventoryClearsStatusAndNavigationBars() {
        verifyBookNonWorldSecondarySafeArea(
            usePolishedGlass = false,
            destination = NavDestination.INVENTORY,
            expectedChildTag = "inventory_dual_pane_secondary_host",
            dualPaneInventory = true,
        )
    }

    @Test
    fun bookLiquidGlassNonWorldSecondaryPaneOmitsBottomSafeAreaWhenImeVisible() {
        verifyBookNonWorldSecondarySafeArea(
            usePolishedGlass = false,
            destination = NavDestination.CHAT,
            expectedChildTag = "non_world_detail_pane",
            imeBottomDp = 240f,
        )
    }

    @Test
    fun bookPolishedGlassNonWorldDetailPaneClearsNavigationBar() {
        verifyBookNonWorldSecondarySafeArea(
            usePolishedGlass = true,
            destination = NavDestination.CHAT,
            expectedChildTag = "non_world_detail_pane",
        )
    }

    @Test
    fun bookPolishedGlassNonWorldRadarMapPaneClearsNavigationBar() {
        verifyBookNonWorldSecondarySafeArea(
            usePolishedGlass = true,
            destination = NavDestination.MORE,
            expectedChildTag = "persistent_radar_map_pane",
        )
    }

    @Test
    fun bookPolishedGlassNonWorldDualPaneInventoryClearsNavigationBar() {
        verifyBookNonWorldSecondarySafeArea(
            usePolishedGlass = true,
            destination = NavDestination.INVENTORY,
            expectedChildTag = "inventory_dual_pane_secondary_host",
            dualPaneInventory = true,
        )
    }

    private fun verifyNonBookNonWorldSecondaryNoDoublePadding(
        label: String,
        splitMode: SplitCockpitMode,
        widthDp: Int,
        heightDp: Int,
        qualifiers: String,
        isWide: Boolean,
        posture: (Density) -> WindowPostureState,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val statusTopDp = 24f
        val navBottomDp = 16f
        RuntimeEnvironment.setQualifiers(qualifiers)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val widthPx = with(density) { widthDp.dp.toPx() }
            val heightPx = with(density) { heightDp.dp.toPx() }
            val currentPosture = posture(density)
            CompositionLocalProvider(LocalWindowPosture provides currentPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "Chat",
                            subtitle = "Ahern",
                            balance = "L$ 4,250",
                            isWide = isWide,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.MORE,
                            onSelectDestination = {},
                            layout = LayoutPacks.LIQUID_GLASS,
                            splitMode = splitMode,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = widthDp.dp,
                        ),
                    ) {
                        NonWorldSplitHost(
                            host = app.host,
                            destination = NavDestination.MORE,
                            splitMode = splitMode,
                            posture = currentPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            paneMode = PersistentSidePaneMode.RADAR,
                            onCyclePaneMode = {},
                            onSelectPaneMode = {},
                            sidePaneVisible = true,
                            primaryContent = { Box(Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val secondaryPaneBounds = composeRule.onNodeWithTag("non_world_split_secondary_pane")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("persistent_radar_map_pane")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertEquals(
            "$label: persistent_radar_map_pane bottom must match secondary pane bottom without double-padding consumed nav bar insets",
            secondaryPaneBounds.bottom.value,
            contentBounds.bottom.value,
            1f,
        )
        if (splitMode == SplitCockpitMode.WIDE_HORIZONTAL) {
            assertEquals(
                "WIDE_HORIZONTAL: persistent_radar_map_pane top must clear 24dp status bar without double padding",
                statusTopDp,
                contentBounds.top.value,
                2f,
            )
        } else {
            assertEquals(
                "$label: persistent_radar_map_pane top must align with secondary pane top without double-padding status bar",
                secondaryPaneBounds.top.value,
                contentBounds.top.value,
                1f,
            )
        }
    }

    @Test
    fun tabletopLiquidGlassNonWorldSecondaryPaneDoesNotDoublePadSystemBars() {
        verifyNonBookNonWorldSecondaryNoDoublePadding(
            label = "TABLETOP",
            splitMode = SplitCockpitMode.TABLETOP,
            widthDp = 640,
            heightDp = 640,
            qualifiers = "w640dp-h640dp",
            isWide = false,
            posture = { density ->
                val widthPx = with(density) { 640.dp.roundToPx() }
                val hingeTopPx = with(density) { 312.dp.roundToPx() }
                val hingeBottomPx = with(density) { 328.dp.roundToPx() }
                WindowPostureState(
                    kind = DevicePostureKind.TABLETOP,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = 0,
                        top = hingeTopPx,
                        right = widthPx,
                        bottom = hingeBottomPx,
                    ),
                )
            },
        )
    }

    @Test
    fun portraitStackedLiquidGlassNonWorldSecondaryPaneDoesNotDoublePadSystemBars() {
        verifyNonBookNonWorldSecondaryNoDoublePadding(
            label = "PORTRAIT_STACKED",
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            widthDp = 768,
            heightDp = 960,
            qualifiers = "w768dp-h960dp-port",
            isWide = false,
            posture = { _ -> WindowPostureState.FLAT },
        )
    }

    @Test
    fun wideHorizontalLiquidGlassNonWorldSecondaryPaneDoesNotDoublePadSystemBars() {
        verifyNonBookNonWorldSecondaryNoDoublePadding(
            label = "WIDE_HORIZONTAL",
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            widthDp = 960,
            heightDp = 640,
            qualifiers = "w960dp-h640dp-land",
            isWide = true,
            posture = { _ -> WindowPostureState.FLAT },
        )
    }

    @Test
    fun compactHeightNarrowBookLiquidGlassSynchronizesPolicyLocalAndClampsFrameOneBars() {
        val viewportWidthInt = 760
        val viewportHeightInt = 460
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp
        var capturedPolicy: ShellCompactHeightPolicy? = null
        var capturedChromeMode: RenderedNavChromeMode? = null
        var capturedFrameOneBookBarMaxWidthDp: Dp? = null

        composeRule.setContent {
            val density = LocalDensity.current
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = with(density) { hingeLeftDp.dp.roundToPx() },
                    top = 0,
                    right = with(density) { hingeRightDp.dp.roundToPx() },
                    bottom = with(density) { viewportHeightInt.dp.roundToPx() },
                ),
            )
            val staleBasePolicy = resolveShellCompactHeightPolicy(
                isWide = false,
                isCompactHeight = true,
                windowWidthDp = viewportWidthInt.dp,
                posture = bookPosture,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalShellCompactHeightPolicy provides staleBasePolicy,
                LocalRenderedNavChromeMode provides RenderedNavChromeMode.COMPACT_BAR,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "Local Chat",
                            subtitle = "Ahern",
                            balance = "L$ 4,250",
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = viewportWidthInt.dp,
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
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
                        capturedPolicy = LocalShellCompactHeightPolicy.current
                        capturedChromeMode = LocalRenderedNavChromeMode.current
                        val frameOneMaxWidth = rememberSubViewBarBookMaxWidthDp(
                            useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
                            leadingOffsetDp = null,
                        )
                        capturedFrameOneBookBarMaxWidthDp = frameOneMaxWidth
                        var leadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
                        val trackedBookMaxWidth = rememberSubViewBarBookMaxWidthDp(
                            useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
                            leadingOffsetDp = leadingOffsetDp,
                        )
                        val startPadding = LocalShellOverlayInsets.current.calculateStartPadding(LayoutDirection.Ltr)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = startPadding)
                                .trackLeadingWindowOffset { if (leadingOffsetDp != it) leadingOffsetDp = it },
                        ) {
                            Box(
                                modifier = Modifier
                                    .then(trackedBookMaxWidth?.let { Modifier.widthIn(max = it) } ?: Modifier)
                                    .fillMaxWidth()
                                    .height(32.dp)
                                    .testTag("frame_one_liquid_glass_book_bar"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val policy = capturedPolicy
        assertTrue(
            "LiquidGlassShell must synchronize LocalShellCompactHeightPolicy.useStartRail = true on compact-height 600-839dp book foldable, got $policy",
            policy?.useStartRail == true && policy.hideBottomBar && !policy.mergeHeaderIntoRail,
        )
        assertEquals(RenderedNavChromeMode.START_RAIL, capturedChromeMode)

        val frameOneMaxWidth = capturedFrameOneBookBarMaxWidthDp
        assertTrue(
            "Frame-one book bar max width ($frameOneMaxWidth) must subtract non-zero fallbackRailWidthDp and stay strictly below hingeLeft ($hingeLeftDp)",
            frameOneMaxWidth != null && frameOneMaxWidth.value > 0f && frameOneMaxWidth.value < hingeLeftDp - 40f,
        )

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val barBounds = composeRule.onNodeWithTag("frame_one_liquid_glass_book_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Frame-one book bar ($barBounds) must start after rail (${railBounds.right}) and not cross vertical hinge ($hingeLeftDp)",
            barBounds.left.value >= railBounds.right.value - 1f && barBounds.right.value <= hingeLeftDp + 1.5f,
        )
    }

    private fun verifyPortraitTabletRailWrapsContentAndStaysCentered(
        qualifiers: String,
        viewportHeightDp: Float,
        wideItems: List<NavDestination>,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        navLayout = NavigationLayoutProjection(wideItems = wideItems),
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val firstItemBounds = composeRule.onNodeWithTag("nav_tab_${wideItems.first().testTagKey}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val lastItemBounds = composeRule.onNodeWithTag("nav_tab_${wideItems.last().testTagKey}")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "[$qualifiers, items=${wideItems.size}] Overflow top chevron must not render when all items fit",
            composeRule.onAllNodesWithTag("adaptive_rail_overflow_top").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "[$qualifiers, items=${wideItems.size}] Overflow bottom chevron must not render when all items fit",
            composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isEmpty(),
        )

        val topInsetDp = firstItemBounds.top.value - railBounds.top.value
        val bottomInsetDp = railBounds.bottom.value - lastItemBounds.bottom.value
        assertTrue(
            "[$qualifiers, items=${wideItems.size}] Top rail content inset ($topInsetDp dp) must tightly hug first item (<= 24dp)",
            topInsetDp in 0f..24f,
        )
        assertTrue(
            "[$qualifiers, items=${wideItems.size}] Bottom rail content inset ($bottomInsetDp dp) must tightly hug last item without empty trailing glass (<= 24dp)",
            bottomInsetDp in 0f..24f,
        )
        assertTrue(
            "[$qualifiers, items=${wideItems.size}] Rail height (${railBounds.height}) must wrap content rather than stretching to viewport height ($viewportHeightDp dp)",
            railBounds.height.value < viewportHeightDp - 40f,
        )

        val railCenterY = (railBounds.top.value + railBounds.bottom.value) / 2f
        val viewportCenterY = viewportHeightDp / 2f
        assertTrue(
            "[$qualifiers, items=${wideItems.size}] Floating glass rail center ($railCenterY dp) must stay vertically centered around viewport center ($viewportCenterY dp)",
            abs(railCenterY - viewportCenterY) <= 2.5f,
        )
    }

    @Test
    fun portraitTablet768x1024RailWrapsContentAndStaysCentered() {
        verifyPortraitTabletRailWrapsContentAndStaysCentered(
            qualifiers = "w768dp-h1024dp-port",
            viewportHeightDp = 1024f,
            wideItems = NavDestination.ALL_ITEMS,
        )
    }

    @Test
    fun portraitTablet840x1280RailWrapsContentAndStaysCentered() {
        verifyPortraitTabletRailWrapsContentAndStaysCentered(
            qualifiers = "w840dp-h1280dp-port",
            viewportHeightDp = 1280f,
            wideItems = NavDestination.ALL_ITEMS,
        )
    }

    @Test
    fun portraitTablet840x1280PrimaryRailWrapsContentAndStaysCentered() {
        verifyPortraitTabletRailWrapsContentAndStaysCentered(
            qualifiers = "w840dp-h1280dp-port",
            viewportHeightDp = 1280f,
            wideItems = NavDestination.PRIMARY_ITEMS,
        )
    }

    private fun verifyOverflowingRailClampsAndShowsChevronsWithinBounds(
        qualifiers: String,
        viewportHeightDp: Float,
        isCompactHeight: Boolean,
        fontScale: Float,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    LiquidGlassShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = true,
                            isCompactHeight = isCompactHeight,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                            layout = LayoutPacks.LIQUID_GLASS,
                        ),
                    ) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "[$qualifiers, fontScale=$fontScale] Overflowing rail ($railBounds) must clamp within ${viewportHeightDp}dp viewport bounds",
            railBounds.top.value >= 0f && railBounds.bottom.value <= viewportHeightDp + 0.5f,
        )

        val bottomOverlayBounds = composeRule
            .onNodeWithTag("adaptive_rail_overflow_bottom")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "[$qualifiers, fontScale=$fontScale] Bottom overflow overlay ($bottomOverlayBounds) must stay within rail bounds ($railBounds)",
            bottomOverlayBounds.left.value >= railBounds.left.value - 1f &&
                bottomOverlayBounds.top.value >= railBounds.top.value - 1f &&
                bottomOverlayBounds.right.value <= railBounds.right.value + 1f &&
                bottomOverlayBounds.bottom.value <= railBounds.bottom.value + 1f,
        )

        repeat(4) {
            if (composeRule.onAllNodesWithTag("adaptive_rail_overflow_bottom").fetchSemanticsNodes().isNotEmpty()) {
                val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
                composeRule.waitForIdle()
            }
        }

        val topOverlayBounds = composeRule
            .onNodeWithTag("adaptive_rail_overflow_top")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "[$qualifiers, fontScale=$fontScale] Top overflow overlay ($topOverlayBounds) must stay within rail bounds ($railBounds)",
            topOverlayBounds.left.value >= railBounds.left.value - 1f &&
                topOverlayBounds.top.value >= railBounds.top.value - 1f &&
                topOverlayBounds.right.value <= railBounds.right.value + 1f &&
                topOverlayBounds.bottom.value <= railBounds.bottom.value + 1f,
        )
    }

    @Test
    fun compactHeightLandscapeRailClampsAndShowsOverflowChevronsWithinBounds() {
        verifyOverflowingRailClampsAndShowsChevronsWithinBounds(
            qualifiers = "w844dp-h390dp-land",
            viewportHeightDp = 390f,
            isCompactHeight = true,
            fontScale = 1.0f,
        )
    }

    @Test
    fun highFontScaleTabletRailClampsAndShowsOverflowChevronsWithinBounds() {
        verifyOverflowingRailClampsAndShowsChevronsWithinBounds(
            qualifiers = "w1024dp-h600dp-land",
            viewportHeightDp = 600f,
            isCompactHeight = false,
            fontScale = 2.0f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideTablet1024dpNonWorldExpandsLiquidGlassRailTo104dpAndKeepsWorldModeSlim() {
        verifyLiquidGlassWideTabletRailContract(viewportLabel = "1024x768")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wideTablet1280dpNonWorldExpandsLiquidGlassRailTo104dpAndKeepsWorldModeSlim() {
        verifyLiquidGlassWideTabletRailContract(viewportLabel = "1280x800")
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun mediumWide840dpNonWorldPreservesSlim72dpLiquidGlassRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Inventory",
                        subtitle = "Ahern (128, 128, 24)",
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
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "840dp non-World Liquid Glass rail must preserve slim 72dp base width",
            72f,
            railBounds.width.value,
            2f,
        )
    }

    private fun verifyLiquidGlassWideTabletRailContract(viewportLabel: String) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selected by mutableStateOf(NavDestination.INVENTORY)
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = if (selected == NavDestination.WORLD) "World" else "Inventory",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selected,
                        onSelectDestination = { selected = it },
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    measuredOverlayInsets = LocalShellOverlayInsets.current
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val expandedRailBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "[$viewportLabel] Liquid Glass non-World rail must expand to 104dp",
            104f,
            expandedRailBounds.width.value,
            2f,
        )
        val expandedStartInset = measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr)
        assertTrue(
            "[$viewportLabel] Liquid Glass overlay start inset ($expandedStartInset) must clear expanded rail right (${expandedRailBounds.right})",
            expandedStartInset.value >= expandedRailBounds.right.value - 1f,
        )

        for (dest in NavDestination.PRIMARY_ITEMS) {
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tabNode.performScrollTo()
            composeRule.waitForIdle()
            val textLayouts = mutableListOf<TextLayoutResult>()
            val resolved = tabNode.fetchSemanticsNode()
                .config.getOrNull(SemanticsActions.GetTextLayoutResult)
                ?.action
                ?.invoke(textLayouts) == true
            assertTrue("[$viewportLabel] Expected TextLayoutResult for ${dest.testTagKey}", resolved && textLayouts.isNotEmpty())
            val labelLayout = textLayouts.last()
            val labelText = labelLayout.layoutInput.text.text
            val maxWidthPx = labelLayout.layoutInput.constraints.maxWidth.toFloat()
            assertFalse(
                "[$viewportLabel LiquidGlass ${dest.testTagKey}] label '$labelText' must not overflow vertically",
                labelLayout.didOverflowHeight,
            )
            for (line in 0 until labelLayout.lineCount) {
                assertFalse(
                    "[$viewportLabel LiquidGlass ${dest.testTagKey}] label '$labelText' line $line must not ellipsize",
                    labelLayout.isLineEllipsized(line),
                )
                val lineWidthPx = labelLayout.getLineRight(line) - labelLayout.getLineLeft(line)
                assertTrue(
                    "[$viewportLabel LiquidGlass ${dest.testTagKey}] label '$labelText' line $line width ($lineWidthPx px) must fit within maxWidth ($maxWidthPx px)",
                    lineWidthPx <= maxWidthPx + 0.5f,
                )
            }
            for (line in 0 until labelLayout.lineCount - 1) {
                val lineEnd = labelLayout.getLineEnd(line, visibleEnd = true)
                val breaksAtWordBoundary = (lineEnd > 0 && labelText[lineEnd - 1].isWhitespace()) ||
                    (lineEnd < labelText.length && labelText[lineEnd].isWhitespace())
                assertTrue(
                    "[$viewportLabel LiquidGlass ${dest.testTagKey}] label '$labelText' must not wrap mid-word",
                    breaksAtWordBoundary,
                )
            }
        }

        selected = NavDestination.WORLD
        composeRule.waitForIdle()
        val worldRailBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "[$viewportLabel] Liquid Glass World-mode rail must return to slim 72dp",
            72f,
            worldRailBounds.width.value,
            2f,
        )
        val worldStartInset = measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr)
        assertTrue(
            "[$viewportLabel] Liquid Glass World overlay start inset ($worldStartInset) must clear slim rail right (${worldRailBounds.right})",
            worldStartInset.value >= worldRailBounds.right.value - 1f,
        )
    }
}
