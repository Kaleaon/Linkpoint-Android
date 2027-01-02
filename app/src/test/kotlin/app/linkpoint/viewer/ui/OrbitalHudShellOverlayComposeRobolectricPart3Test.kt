package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrbitalHudShellOverlayComposeRobolectricPart3Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val managedScopes = ArrayList<CoroutineScope>()

    @After
    fun tearDownManagedScopes() {
        managedScopes.forEach { it.cancel() }
        managedScopes.clear()
    }

    @get:Rule
    val composeRule = createComposeRule()

    private fun orbitalLayout() = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }

    private fun dispatchInsets(
        view: View,
        statusTopDp: Float = 0f,
        navBottomDp: Float = 0f,
        cutoutLeftDp: Float = 0f,
        cutoutTopDp: Float = 0f,
        cutoutRightDp: Float = 0f,
        cutoutBottomDp: Float = 0f,
        imeBottomDp: Float = 0f,
    ) {
        val density = view.resources.displayMetrics.density
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (statusTopDp * density).toInt(), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (navBottomDp * density).toInt()))
            .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, 0, 0, 0))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(
                    (cutoutLeftDp * density).toInt(),
                    (cutoutTopDp * density).toInt(),
                    (cutoutRightDp * density).toInt(),
                    (cutoutBottomDp * density).toInt(),
                ),
            )
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (imeBottomDp * density).toInt()))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    private fun intersects(a: DpRect, b: DpRect, toleranceDp: Float = 1f): Boolean {
        val overlapX = minOf(a.right.value, b.right.value) - maxOf(a.left.value, b.left.value)
        val overlapY = minOf(a.bottom.value, b.bottom.value) - maxOf(a.top.value, b.top.value)
        return overlapX > toleranceDp && overlapY > toleranceDp
    }

    @Test
    fun tabletopSplitCockpitPartitionsOrbitalOverlayInsetsPerPane() {
        RuntimeEnvironment.setQualifiers("w540dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredTopPaneInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeTopPx = with(density) { 438.dp.roundToPx() }
            val hingeBottomPx = with(density) { 462.dp.roundToPx() }
            val widthPx = with(density) { 540.dp.toPx() }
            val heightPx = with(density) { 900.dp.toPx() }
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = hingeTopPx, right = widthPx.toInt(), bottom = hingeBottomPx),
                isSeparating = true,
            )
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.ORBITAL_HUD,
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
                        layout = orbitalLayout(),
                        splitMode = SplitCockpitMode.TABLETOP,
                        isSplitCockpitOpen = true,
                        viewportWidthDp = 540.dp,
                    ),
                ) {
                    RootSplitCockpitContent(
                        host = app.host,
                        splitMode = SplitCockpitMode.TABLETOP,
                        currentPosture = tabletopPosture,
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
                        worldViewport = { _, _, _, _ ->
                            measuredTopPaneInsets = LocalShellOverlayInsets.current
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current)
                                    .testTag("tabletop_top_world_hud_bounds"),
                            )
                        },
                    )
                }
            }
        }

        val statusTopDp = 28f
        val navBottomDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val topHudBounds = composeRule.onNodeWithTag("tabletop_top_world_hud_bounds").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()

        assertEquals(
            "Top tabletop World pane must receive bottom = 0.dp in LocalShellOverlayInsets",
            0.dp,
            measuredTopPaneInsets.calculateBottomPadding(),
        )
        assertTrue(
            "Top tabletop World HUD ($topHudBounds) must clear canopy (${canopyBounds.bottom})",
            topHudBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        assertEquals(
            "Top tabletop World HUD bottom must reach hinge top (${hingeBounds.top}) without bottom dock or nav-bar padding above the hinge",
            hingeBounds.top.value,
            topHudBounds.bottom.value,
            2f,
        )
        assertTrue(
            "Bottom AdaptiveSplitCockpitPane ($secondaryPaneBounds) must clear shell_orbital_dock ($dockBounds)",
            !intersects(secondaryPaneBounds, dockBounds) && secondaryPaneBounds.bottom.value <= dockBounds.top.value + 1f,
        )

        // When IME opens, orbitalDock hides, OrbitalHudShell applies imePadding(240.dp),
        // and the bottom pane reclaims full height above the IME without leftover dock padding.
        val imeBottomDp = 240f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                imeBottomDp = imeBottomDp,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()
        val imePaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        assertEquals(
            "Bottom AdaptiveSplitCockpitPane must reclaim full height above IME when orbitalDock hides",
            900f - imeBottomDp,
            imePaneBounds.bottom.value,
            2f,
        )
    }

    @Test
    fun bookFoldableWideOrbitalCanopyStaysLeftOfSplitCockpitPaneAndFallsBackWhenClosed() {
        RuntimeEnvironment.setQualifiers("w840dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var isSplitCockpitOpen by mutableStateOf(true)
        var viewportWidthDp by mutableStateOf<Dp?>(840.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { 412.dp.roundToPx() }
            val hingeRightPx = with(density) { 428.dp.roundToPx() }
            val widthPx = with(density) { 840.dp.toPx() }
            val heightPx = with(density) { 600.dp.toPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx.toInt()),
            )
            val isWide = shouldUseWideNavChrome(availWidthDp = 840f, posture = bookPosture)
            assertTrue("840dp book foldable must classify as wide nav chrome", isWide)
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Very Long Second Life Region Title For Canopy Width Clamping",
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
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = isSplitCockpitOpen,
                            viewportWidthDp = viewportWidthDp,
                        ),
                    ) {
                        if (isSplitCockpitOpen) {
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
                        } else {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                navBottomDp = 16f,
                cutoutLeftDp = 16f,
                cutoutRightDp = 16f,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val headerToolsBounds = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").getUnclippedBoundsInRoot()

        assertTrue(
            "Wide floating orbitalCanopy ($canopyBounds) must stay strictly left of hinge ($hingeBounds) on 840dp book foldable",
            !intersects(canopyBounds, hingeBounds) && canopyBounds.right.value <= hingeBounds.left.value + 1f,
        )
        assertTrue(
            "Wide floating orbitalCanopy ($canopyBounds) must stay strictly left of AdaptiveSplitCockpitPane ($secondaryPaneBounds) on 840dp book foldable",
            !intersects(canopyBounds, secondaryPaneBounds) && canopyBounds.right.value <= secondaryPaneBounds.left.value + 1f,
        )
        assertTrue(
            "Wide floating orbitalCanopy ($canopyBounds) must not overlap split_cockpit_tools_menu_trigger ($headerToolsBounds)",
            !intersects(canopyBounds, headerToolsBounds),
        )
        assertTrue(
            "Wide floating orbitalCanopy right (${canopyBounds.right}) must not cross 50% book midline (420dp)",
            canopyBounds.right.value <= 420f + 1f,
        )
        assertTrue(
            "Wide BOOK trailing split pane ($secondaryPaneBounds) must clear 24dp top status bar",
            secondaryPaneBounds.top.value >= 24f - 1f,
        )
        assertTrue(
            "Wide BOOK trailing header tools ($headerToolsBounds) must clear 24dp top status bar",
            headerToolsBounds.top.value >= 24f - 1f,
        )
        assertEquals(
            "Wide BOOK trailing split pane must clear 16dp bottom navigation bar (600dp - 16dp = 584dp)",
            600f - 16f,
            secondaryPaneBounds.bottom.value,
            2f,
        )
        assertTrue(
            "Wide BOOK trailing split pane ($secondaryPaneBounds) must clear 16dp trailing display cutout",
            secondaryPaneBounds.right.value <= 840f - 16f + 1f,
        )

        // Closing split cockpit in BOOK posture keeps orbitalCanopy clamped clear of the vertical hinge.
        composeRule.runOnUiThread {
            isSplitCockpitOpen = false
        }
        composeRule.waitForIdle()

        val closedSplitCanopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertTrue(
            "Closed split cockpit BOOK canopy ($closedSplitCanopyBounds) must stay strictly left of hinge ($hingeBounds)",
            !intersects(closedSplitCanopyBounds, hingeBounds) && closedSplitCanopyBounds.right.value <= hingeBounds.left.value + 1f,
        )
        assertTrue(
            "Closed split cockpit BOOK canopy right (${closedSplitCanopyBounds.right}) must not cross 50% book midline (420dp)",
            closedSplitCanopyBounds.right.value <= 420f + 1f,
        )

        // Null viewportWidthDp also falls back to ORBITAL_WIDE_CANOPY_MAX_WIDTH.
        composeRule.runOnUiThread {
            isSplitCockpitOpen = true
            viewportWidthDp = null
        }
        composeRule.waitForIdle()

        val nullWidthCanopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertTrue(
            "Null viewportWidthDp canopy width (${nullWidthCanopyBounds.width}) must fall back wider than clamped book width (${canopyBounds.width})",
            nullWidthCanopyBounds.width.value > canopyBounds.width.value + 20f,
        )

        // BOOK clamping applies whenever bookLeadingPaneWidthDp is non-null, even with split cockpit closed.
        assertEquals(
            328.dp,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.NONE,
                viewportWidthDp = 840.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = false,
                bookLeadingPaneWidthDp = 412.dp,
            ),
        )

        // Fallback contracts when viewportWidthDp is null or split cockpit is closed without book geometry.
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.BOOK,
                viewportWidthDp = null,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.BOOK,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = false,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.NONE,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.TABLETOP,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.PORTRAIT_STACKED,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
            ),
        )
    }

    @Test
    fun portraitTablet840x1280_orbitalHudCanopyDoesNotCapTo56PercentInPortraitStacked() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val windowClass = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 1280f,
            posture = WindowPostureState.FLAT,
        )
        // With the Orbital HUD start rail (~76dp), post-rail width (< 840dp) resolves to PORTRAIT_STACKED.
        val postRailSplitState = resolveRootPostRailSplitState(
            windowClass = windowClass,
            containerWidthDp = 764f,
            desktopFloatersEnabled = false,
        )
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, postRailSplitState.worldSplitMode)

        var splitMode by mutableStateOf(postRailSplitState.worldSplitMode)
        lateinit var hostView: View
        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Second Life Main Grid — Ahern Orientation Sandbox",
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
                            layout = orbitalLayout(),
                            splitMode = splitMode,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 840.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                cutoutLeftDp = 48f,
            )
        }
        composeRule.waitForIdle()

        val portraitStackedCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertEquals(
            "PORTRAIT_STACKED canopy must keep full ORBITAL_WIDE_CANOPY_MAX_WIDTH",
            ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
            portraitStackedCanopy.width.value,
            2f,
        )

        // Contrast against the buggy pre-rail WIDE_HORIZONTAL mode that caps canopy to 56%.
        composeRule.runOnUiThread { splitMode = SplitCockpitMode.WIDE_HORIZONTAL }
        composeRule.waitForIdle()
        val wideHorizontalCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()

        assertTrue(
            "PORTRAIT_STACKED canopy (${portraitStackedCanopy.width}) must exceed 56%-capped WIDE_HORIZONTAL canopy (${wideHorizontalCanopy.width})",
            portraitStackedCanopy.width.value > wideHorizontalCanopy.width.value + 16f,
        )
    }

    @Test
    fun mainPortraitTablet840x1280_orbitalHudCanopyKeepsFullWidthAcrossFontScaleLargeTypeAndIme() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousFloaters = host.desktopFloatersEnabled.value
        val previousLargeType = host.largeTypeEnabled.value
        host.setDesktopFloatersEnabled(false)
        host.setLargeTypeEnabled(false)
        val _ = host.requestAppNavigation(tab = "WORLD")

        var fontScale by mutableFloatStateOf(1.2f)
        var largeTypeEnabled by mutableStateOf(false)
        var provideAmbientWindowClass by mutableStateOf(true)
        lateinit var hostView: View

        try {
            composeRule.setContent {
                hostView = LocalView.current
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                    LocalLargeTypeEnabled provides largeTypeEnabled,
                ) {
                    val ambientWindowClass = if (provideAmbientWindowClass) {
                        rememberLinkpointWindowClass(
                            posture = WindowPostureState.FLAT,
                            largeTypeEnabled = largeTypeEnabled,
                        )
                    } else {
                        null
                    }
                    CompositionLocalProvider(
                        LocalLinkpointWindowClass provides ambientWindowClass,
                    ) {
                        LinkpointTheme(
                            palette = Palettes.ALL.first(),
                            layout = orbitalLayout(),
                            largeTypeEnabled = largeTypeEnabled,
                        ) {
                            Main(
                                host = host,
                                state = ConnectionState.CONNECTED,
                                worldViewportOverride = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // With custom fontScale = 1.2f on 840x1280 portrait tablet, shell must stay in PORTRAIT_STACKED
            // and keep the full ORBITAL_WIDE_CANOPY_MAX_WIDTH rather than narrowing to 56%.
            val fontScaledCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            assertEquals(
                "Custom fontScale=1.2f must not drop post-rail PORTRAIT_STACKED width on 840x1280 tablet",
                ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
                fontScaledCanopy.width.value,
                2f,
            )

            // Enabling Large Type must keep shell and body aligned on PORTRAIT_STACKED.
            composeRule.runOnUiThread {
                largeTypeEnabled = true
                host.setLargeTypeEnabled(true)
            }
            composeRule.waitForIdle()

            val largeTypeCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            assertEquals(
                "Large Type enabled must not narrow Orbital canopy to 56% on 840x1280 tablet",
                ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
                largeTypeCanopy.width.value,
                2f,
            )

            // Opening the on-screen keyboard reduces container height without changing width;
            // the shell must retain the measured post-rail width and keep full canopy width.
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTopDp = 24f,
                    imeBottomDp = 240f,
                )
            }
            composeRule.waitForIdle()

            val imeCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            assertEquals(
                "Active IME must not invalidate post-rail PORTRAIT_STACKED width on 840x1280 tablet",
                ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
                imeCanopy.width.value,
                2f,
            )

            // Standalone rendering with LocalLinkpointWindowClass == null still resolves via currentLinkpointWindowClass().
            composeRule.runOnUiThread {
                provideAmbientWindowClass = false
            }
            composeRule.waitForIdle()

            val standaloneCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            assertEquals(
                "Standalone rendering with null LocalLinkpointWindowClass must keep full canopy width",
                ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
                standaloneCanopy.width.value,
                2f,
            )
        } finally {
            host.setDesktopFloatersEnabled(previousFloaters)
            host.setLargeTypeEnabled(previousLargeType)
        }
    }

    @Test
    fun mainDesktop1440x900_withDesktopFloatersEnabledKeepsFullOrbitalCanopyWithoutDroppingSplitState() {
        RuntimeEnvironment.setQualifiers("w1440dp-h900dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousFloaters = host.desktopFloatersEnabled.value
        val previousLargeType = host.largeTypeEnabled.value
        val previousLayoutState = host.layoutState.value
        host.setDesktopFloatersEnabled(true)
        host.setLargeTypeEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")

        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 1.2f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                    LocalLargeTypeEnabled provides true,
                ) {
                    val ambientWindowClass = rememberLinkpointWindowClass(
                        posture = WindowPostureState.FLAT,
                        largeTypeEnabled = true,
                    )
                    CompositionLocalProvider(
                        LocalLinkpointWindowClass provides ambientWindowClass,
                    ) {
                        LinkpointTheme(
                            palette = Palettes.ALL.first(),
                            layout = orbitalLayout(),
                            largeTypeEnabled = true,
                        ) {
                            Main(
                                host = host,
                                state = ConnectionState.CONNECTED,
                                worldViewportOverride = { _, _, _, _ ->
                                    Box(Modifier.fillMaxSize().testTag("stub_desktop_world_viewport"))
                                },
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Both shell (desktop menu bar) and body (desktop floaters world viewport) resolve DESKTOP_FLOATERS.
            val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("stub_desktop_world_viewport").assertIsDisplayed()
        } finally {
            host.layoutPackController.updateState { previousLayoutState }
            host.setDesktopFloatersEnabled(previousFloaters)
            host.setLargeTypeEnabled(previousLargeType)
        }
    }

    @Test
    fun bookFoldable640CompactOrbitalCanopyAndDockClearHingeAndTrailingSplitPane() {
        verifyCompactBookOrbitalChrome(
            viewportWidthInt = 640,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable720CompactOrbitalCanopyAndDockClearHingeAndTrailingSplitPane() {
        verifyCompactBookOrbitalChrome(
            viewportWidthInt = 720,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable640CompactOrbitalCanopyAndDockAnchorToLogicalStartInRtl() {
        verifyCompactBookOrbitalChrome(
            viewportWidthInt = 640,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Test
    fun bookFoldableCompactOrbitalChromeFallsBackToFullWidthWhenHingeGeometryUnavailable() {
        RuntimeEnvironment.setQualifiers("w640dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            val isWide = shouldUseWideNavChrome(availWidthDp = 640f, posture = posture)
            assertFalse("640dp viewport must stay in compact bottom-dock branch", isWide)
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Ahern",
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
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.NONE,
                            isSplitCockpitOpen = false,
                            viewportWidthDp = 640.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val flatCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val flatDock = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "FLAT 640dp canopy ($flatCanopy) must keep full-width centered layout",
            flatCanopy.width.value > 580f,
        )
        assertTrue(
            "FLAT 640dp dock ($flatDock) must keep full-width centered layout",
            flatDock.width.value > 580f,
        )

        // BOOK posture with null hingeBoundsPx also falls back cleanly to full-width centered chrome.
        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                hingeBoundsPx = null,
            )
        }
        composeRule.waitForIdle()

        val fallbackCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val fallbackDock = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "Null-hinge BOOK canopy ($fallbackCanopy) must fall back to full-width layout",
            fallbackCanopy.width.value > 580f,
        )
        assertTrue(
            "Null-hinge BOOK dock ($fallbackDock) must fall back to full-width layout",
            fallbackDock.width.value > 580f,
        )
    }

    private fun verifyCompactBookOrbitalChrome(
        viewportWidthInt: Int,
        layoutDirection: LayoutDirection,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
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
            val heightPx = with(density) { 600.dp.toPx() }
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
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertFalse(
                "shouldUseWideNavChrome must return false for ${viewportWidthInt}dp BOOK posture",
                isWide,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Very Long Second Life Region Title For Compact Book Canopy",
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
                            layout = orbitalLayout(),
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

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                navBottomDp = 16f,
                cutoutLeftDp = 12f,
                cutoutRightDp = 12f,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val headerToolsBounds = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").getUnclippedBoundsInRoot()

        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) canopy ($canopyBounds) must not intersect hinge ($hingeBounds)",
            intersects(canopyBounds, hingeBounds),
        )
        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) dock ($dockBounds) must not intersect hinge ($hingeBounds)",
            intersects(dockBounds, hingeBounds),
        )
        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) canopy ($canopyBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            intersects(canopyBounds, secondaryPaneBounds),
        )
        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) canopy ($canopyBounds) must not overlap trailing header tools ($headerToolsBounds)",
            intersects(canopyBounds, headerToolsBounds),
        )
        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) dock ($dockBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            intersects(dockBounds, secondaryPaneBounds),
        )
        assertTrue(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) trailing split pane ($secondaryPaneBounds) must clear 24dp top status bar",
            secondaryPaneBounds.top.value >= 24f - 1f,
        )
        assertTrue(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) trailing header tools ($headerToolsBounds) must clear 24dp top status bar",
            headerToolsBounds.top.value >= 24f - 1f,
        )
        assertEquals(
            "Trailing split pane must clear 16dp bottom navigation bar (600dp - 16dp = 584dp) without extra dock padding",
            600f - 16f,
            secondaryPaneBounds.bottom.value,
            2f,
        )

        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK canopy ($canopyBounds) must stay strictly left of hinge ($hingeBounds)",
                canopyBounds.left.value >= 0f && canopyBounds.right.value <= hingeBounds.left.value + 1f,
            )
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK dock ($dockBounds) must stay strictly left of hinge ($hingeBounds)",
                dockBounds.left.value >= 0f && dockBounds.right.value <= hingeBounds.left.value + 1f,
            )
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK trailing split pane ($secondaryPaneBounds) must stay flush with hinge (${hingeBounds.right}) and clear 12dp trailing cutout",
                secondaryPaneBounds.left.value >= hingeBounds.right.value - 1f &&
                    secondaryPaneBounds.right.value <= viewportWidthInt.toFloat() - 12f + 1f,
            )
        } else {
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK canopy ($canopyBounds) must stay strictly right of hinge ($hingeBounds)",
                canopyBounds.left.value >= hingeBounds.right.value - 1f &&
                    canopyBounds.right.value <= viewportWidthInt.toFloat() + 1f,
            )
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK dock ($dockBounds) must stay strictly right of hinge ($hingeBounds)",
                dockBounds.left.value >= hingeBounds.right.value - 1f &&
                    dockBounds.right.value <= viewportWidthInt.toFloat() + 1f,
            )
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK trailing split pane ($secondaryPaneBounds) must clear 12dp trailing cutout and stay flush with hinge (${hingeBounds.left})",
                secondaryPaneBounds.left.value >= 12f - 1f &&
                    secondaryPaneBounds.right.value <= hingeBounds.left.value + 1f,
            )
        }

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} width (${tabBounds.width}) must be >= 48dp in ${viewportWidthInt}dp BOOK ($layoutDirection)",
                tabBounds.width.value >= 48f - 0.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} height (${tabBounds.height}) must be >= 48dp in ${viewportWidthInt}dp BOOK ($layoutDirection)",
                tabBounds.height.value >= 48f - 0.5f,
            )
        }
    }

    @Test
    fun orbitalCanopyRendersErrorRecoveryBannerUnclippedAboveCanopyAt1xAnd2xFontScale() {
        verifyOrbitalCanopyErrorRecoveryBannerLayout(fontScale = 1.0f)
    }

    @Test
    fun orbitalCanopyRendersErrorRecoveryBannerUnclippedAboveCanopyAt2xFontScale() {
        verifyOrbitalCanopyErrorRecoveryBannerLayout(fontScale = 2.0f)
    }

    private fun verifyOrbitalCanopyErrorRecoveryBannerLayout(fontScale: Float) {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-banner.mp3")
        val snackbarHostState = SnackbarHostState()
        lateinit var hostView: View
        var reportedTopInsetDp by mutableStateOf(0.dp)
        var expectedMicroSpacingDp by mutableStateOf(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    expectedMicroSpacingDp = LocalLinkpointDensity.current.microSpacing
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(
                            LocalShellTopOverlayInsetReporter provides { reportedTopInsetDp = it },
                        ) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.ORBITAL_HUD,
                                state = ShellChromeState(
                                    title = "World",
                                    subtitle = "Ahern (128, 128, 24)",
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
                                    layout = orbitalLayout(),
                                ),
                            ) {
                                ShellBodyWithOverlayInsets(
                                    host = app.host,
                                    destination = NavDestination.WORLD,
                                    shellHeight = 844.dp,
                                ) {
                                    Box(Modifier.fillMaxSize())
                                }
                            }
                        }
                        TopOverlayStack(
                            host = app.host,
                            privacyShield = PrivacyShieldState(screenshotNoticeVisible = true),
                            topChromeInsetDp = reportedTopInsetDp,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
        }

        val statusTopDp = 28f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = 24f,
            )
        }
        composeRule.waitForIdle()

        val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner").getUnclippedBoundsInRoot()
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val soundButtonBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
        val topOverlayBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
        val parcelAudioBounds = composeRule.onNodeWithTag("parcel_audio_bar").getUnclippedBoundsInRoot()

        assertTrue(
            "Orbital microSpacing ($expectedMicroSpacingDp) must be positive at fontScale=$fontScale",
            expectedMicroSpacingDp.value > 0f,
        )
        assertTrue(
            "ErrorRecoveryBanner ($bannerBounds) must clear status bar ($statusTopDp dp) at fontScale=$fontScale",
            bannerBounds.top.value >= statusTopDp - 1f,
        )
        assertFalse(
            "ErrorRecoveryBanner ($bannerBounds) must not intersect shell_orbital_canopy ($canopyBounds) at fontScale=$fontScale",
            intersects(bannerBounds, canopyBounds),
        )
        assertTrue(
            "shell_orbital_canopy top (${canopyBounds.top}) must sit below ErrorRecoveryBanner bottom (${bannerBounds.bottom}) by at least $expectedMicroSpacingDp at fontScale=$fontScale",
            canopyBounds.top.value - bannerBounds.bottom.value >= expectedMicroSpacingDp.value - 0.5f,
        )
        assertTrue(
            "topbar_sound_button ($soundButtonBounds) must retain >= 48dp height at fontScale=$fontScale",
            soundButtonBounds.height.value >= 48f - 0.5f,
        )
        assertTrue(
            "topbar_sound_button ($soundButtonBounds) must clear shell_orbital_canopy ($canopyBounds) top and bottom borders at fontScale=$fontScale",
            soundButtonBounds.top.value > canopyBounds.top.value + 1f &&
                soundButtonBounds.bottom.value < canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "Reported top overlay inset ($reportedTopInsetDp) must cover both banner and canopy bottom (${canopyBounds.bottom}) at fontScale=$fontScale",
            reportedTopInsetDp.value >= canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "TopOverlayStack ($topOverlayBounds) must clear shell_orbital_canopy ($canopyBounds) at fontScale=$fontScale",
            !intersects(topOverlayBounds, canopyBounds) && topOverlayBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "ParcelAudioBar ($parcelAudioBounds) must clear shell_orbital_canopy ($canopyBounds) at fontScale=$fontScale",
            !intersects(parcelAudioBounds, canopyBounds) && parcelAudioBounds.top.value >= canopyBounds.bottom.value - 1f,
        )

        // When ErrorRecoveryBanner becomes inactive, ShellTopBarFrame adds 0dp banner gap above shell_orbital_canopy.
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()
        val canopyBoundsWhenOnline = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertEquals(
            "When ErrorRecoveryBanner is inactive, shell_orbital_canopy top must sit where the banner started with 0dp leftover gap at fontScale=$fontScale",
            bannerBounds.top.value,
            canopyBoundsWhenOnline.top.value,
            0.5f,
        )
    }

    @Test
    fun orbitalNonWorldCanopyClearsStatusBarForBannerAndRespectsUppercaseHeaders() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        val snackbarHostState = SnackbarHostState()
        lateinit var hostView: View
        var uppercaseHeaders by mutableStateOf(true)
        var expectedMicroSpacingDp by mutableStateOf(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val layout = orbitalLayout().copy(uppercaseHeaders = uppercaseHeaders)
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                expectedMicroSpacingDp = LocalLinkpointDensity.current.microSpacing
                LinkpointNavChromeShell(
                    navChrome = NavChrome.ORBITAL_HUD,
                    state = ShellChromeState(
                        title = "Nearby Chat",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = false,
                        snack = snackbarHostState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = layout,
                    ),
                ) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }

        val statusTopDp = 28f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = 24f,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("NEARBY CHAT").assertIsDisplayed()
        val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner").getUnclippedBoundsInRoot()
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val soundButtonBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()

        assertTrue(
            "Non-World Orbital microSpacing ($expectedMicroSpacingDp) must be positive",
            expectedMicroSpacingDp.value > 0f,
        )
        assertTrue(
            "Non-World ErrorRecoveryBanner ($bannerBounds) must clear status bar ($statusTopDp dp)",
            bannerBounds.top.value >= statusTopDp - 1f,
        )
        assertFalse(
            "Non-World ErrorRecoveryBanner ($bannerBounds) must not intersect shell_orbital_canopy ($canopyBounds)",
            intersects(bannerBounds, canopyBounds),
        )
        assertTrue(
            "Non-World shell_orbital_canopy top (${canopyBounds.top}) must sit below ErrorRecoveryBanner bottom (${bannerBounds.bottom}) by at least $expectedMicroSpacingDp",
            canopyBounds.top.value - bannerBounds.bottom.value >= expectedMicroSpacingDp.value - 0.5f,
        )
        assertTrue(
            "Non-World topbar_sound_button ($soundButtonBounds) must retain >= 48dp height",
            soundButtonBounds.height.value >= 48f - 0.5f,
        )
        assertTrue(
            "Non-World topbar_sound_button ($soundButtonBounds) must clear shell_orbital_canopy ($canopyBounds) top and bottom borders",
            soundButtonBounds.top.value > canopyBounds.top.value + 1f &&
                soundButtonBounds.bottom.value < canopyBounds.bottom.value - 1f,
        )

        uppercaseHeaders = false
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Nearby Chat").assertIsDisplayed()
    }

    @Test
    fun wideHorizontalOrbitalSplitTrailingPaneClearsStatusNavAndCutoutWithoutPrimaryDoublePadding() {
        RuntimeEnvironment.setQualifiers("w1000dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val widthPx = with(density) { 1000.dp.toPx() }
            val heightPx = with(density) { 600.dp.toPx() }
            val flatPosture = WindowPostureState(kind = DevicePostureKind.FLAT)
            val isWide = shouldUseWideNavChrome(availWidthDp = 1000f, posture = flatPosture)
            assertTrue("1000dp landscape viewport must classify as wide nav chrome", isWide)
            CompositionLocalProvider(LocalWindowPosture provides flatPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Ahern Plaza",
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
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 1000.dp,
                        ),
                    ) {
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            currentPosture = flatPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = widthPx,
                            containerMaxHeightPx = heightPx,
                            worldWeight = SPLIT_COCKPIT_WORLD_WEIGHT,
                            dockedWeight = 1f - SPLIT_COCKPIT_WORLD_WEIGHT,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                val overlay = LocalShellOverlayInsets.current
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .padding(overlay)
                                        .safeAreaChromePadding()
                                        .testTag("wide_horizontal_primary_world_hud_bounds"),
                                )
                            },
                        )
                    }
                }
            }
        }

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                navBottomDp = 16f,
                cutoutLeftDp = 14f,
                cutoutRightDp = 14f,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail").getUnclippedBoundsInRoot()
        val primaryHudBounds = composeRule.onNodeWithTag("wide_horizontal_primary_world_hud_bounds").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val headerToolsBounds = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").getUnclippedBoundsInRoot()

        assertTrue(
            "WIDE_HORIZONTAL trailing split pane ($secondaryPaneBounds) must clear 24dp top status bar",
            secondaryPaneBounds.top.value >= 24f - 1f,
        )
        assertTrue(
            "WIDE_HORIZONTAL trailing header tools ($headerToolsBounds) must clear 24dp top status bar",
            headerToolsBounds.top.value >= 24f - 1f,
        )
        assertEquals(
            "WIDE_HORIZONTAL trailing split pane must clear 16dp bottom navigation bar (600dp - 16dp = 584dp)",
            600f - 16f,
            secondaryPaneBounds.bottom.value,
            2f,
        )
        assertTrue(
            "WIDE_HORIZONTAL trailing split pane ($secondaryPaneBounds) must clear 14dp trailing display cutout",
            secondaryPaneBounds.right.value <= 1000f - 14f + 1f,
        )
        assertFalse(
            "WIDE_HORIZONTAL orbitalCanopy ($canopyBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            intersects(canopyBounds, secondaryPaneBounds),
        )
        assertTrue(
            "WIDE_HORIZONTAL primary World HUD ($primaryHudBounds) must start right below canopy (${canopyBounds.bottom}) without double-padding statusTopDp",
            primaryHudBounds.top.value >= canopyBounds.bottom.value - 1f &&
                primaryHudBounds.top.value <= canopyBounds.bottom.value + 16f,
        )
        assertTrue(
            "WIDE_HORIZONTAL primary World HUD ($primaryHudBounds) must start at rail right (${railBounds.right}) without double-padding cutoutLeftDp",
            primaryHudBounds.left.value >= railBounds.right.value - 1f &&
                primaryHudBounds.left.value <= railBounds.right.value + 2f,
        )
        assertEquals(
            "WIDE_HORIZONTAL primary World HUD must still clear 16dp bottom navigation bar when no bottom dock is present",
            600f - 16f,
            primaryHudBounds.bottom.value,
            2f,
        )
    }

    @Test
    fun resolveOrbitalWideCanopyMaxWidth_wideHorizontalMatchesCompensatedPrimaryPaneSeam() {
        // Narrow WIDE_HORIZONTAL clamps below ORBITAL_WIDE_CANOPY_MAX_WIDTH using the bounded seam:
        // unobstructed = 640 - 104 = 536dp; 50% cap = 268dp -> primary = 104 + 268 = 372dp; available = 268 - 16 = 252dp.
        assertEquals(
            252f,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                viewportWidthDp = 640.dp,
                startInset = 104.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ).value,
            0.01f,
        )

        // Wide 1024dp tablet viewport with 104dp rail has 588.8dp unobstructed primary width -> caps at 360dp.
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                viewportWidthDp = 1024.dp,
                startInset = 104.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ),
        )

        // Zero start inset matches bounded primary width (640 - 320 = 320dp) minus horizontal padding (16dp) = 304dp.
        assertEquals(
            304f,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                viewportWidthDp = 640.dp,
                startInset = 0.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ).value,
            0.01f,
        )

        // Degenerate start inset >= viewport width clamps cleanly to 0.dp.
        assertEquals(
            0.dp,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                viewportWidthDp = 104.dp,
                startInset = 104.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ),
        )

        // BOOK posture remains unchanged (50% of viewport width).
        assertEquals(
            236f,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.BOOK,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ).value,
            0.01f,
        )
    }

    @Test
    fun wideHorizontalFloatingRailWorldSplitPreserves56To44PostRailProportion() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var measuredStartInsetDp = 0f

        composeRule.setContent {
            val density = LocalDensity.current
            val widthDp = 1024f
            val widthPx = with(density) { widthDp.dp.toPx() }
            val heightPx = with(density) { 768.dp.toPx() }
            val flatPosture = WindowPostureState(kind = DevicePostureKind.FLAT)
            val isWide = shouldUseWideNavChrome(availWidthDp = widthDp, posture = flatPosture)
            assertTrue("1024dp landscape viewport must classify as wide nav chrome", isWide)
            CompositionLocalProvider(LocalWindowPosture provides flatPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Ahern Plaza",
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
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = widthDp.dp,
                        ),
                    ) {
                        val layoutDirection = LocalLayoutDirection.current
                        val startInsetDp = LocalShellOverlayInsets.current.calculateStartPadding(layoutDirection).value
                        measuredStartInsetDp = startInsetDp
                        val (worldWeight, dockedWeight) = resolvePostRailSplitCockpitWeights(
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            containerWidthDp = widthDp,
                            floatingStartInsetDp = startInsetDp,
                        )
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            currentPosture = flatPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = widthPx,
                            containerMaxHeightPx = heightPx,
                            worldWeight = worldWeight,
                            dockedWeight = dockedWeight,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize())
                            },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        assertTrue(
            "Orbital HUD shell must publish a positive floating start rail inset ($measuredStartInsetDp dp)",
            measuredStartInsetDp > 0f,
        )
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val primaryPaneBounds = composeRule.onNodeWithTag("world_split_primary_pane").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()

        val postRailWidthDp = 1024f - measuredStartInsetDp
        val unobstructedWorldWidthDp = primaryPaneBounds.width.value - measuredStartInsetDp
        val dockedPaneWidthDp = secondaryPaneBounds.width.value

        val expectedGeometry = resolveWideHorizontalSplitGeometry(
            containerWidthDp = 1024f,
            floatingStartInsetDp = measuredStartInsetDp,
        )
        assertEquals(
            "Unobstructed World pane must match bounded post-rail width ($postRailWidthDp dp)",
            expectedGeometry.unobstructedPrimaryWidthDp,
            unobstructedWorldWidthDp,
            3f,
        )
        assertEquals(
            "Docked split pane must match bounded 36% / 320..420dp width ($postRailWidthDp dp)",
            expectedGeometry.secondaryWidthDp,
            dockedPaneWidthDp,
            3f,
        )
        assertFalse(
            "WIDE_HORIZONTAL orbitalCanopy ($canopyBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            intersects(canopyBounds, secondaryPaneBounds),
        )
    }

    @Test
    fun orbitalDockTabsClearCapsuleEndcapsAcrossAllDensityTiersAndFontScales() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val basePack = orbitalLayout()
        var activeDensity by mutableStateOf(DensityProfile.COMPACT)
        var activeFontScale by mutableFloatStateOf(1.0f)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val layout = basePack.copy(densityProfile = activeDensity)
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Box(Modifier.size(width = 390.dp, height = 844.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.ORBITAL_HUD,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = 390.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                layout = layout,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        for (densityProfile in DensityProfile.entries) {
            val densityTokens = LookResolver.densityTokensFor(densityProfile)
            for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
                val label = "$densityProfile/${fontScale}x"
                composeRule.runOnIdle {
                    activeDensity = densityProfile
                    activeFontScale = fontScale
                    selectedDestination = NavDestination.CHAT
                }
                composeRule.waitForIdle()

                val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
                val expectedClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
                    barHeight = dockBounds.height,
                    verticalPadding = densityTokens.microSpacing,
                )
                val helperInset = resolveOrbitalDockCapsuleHorizontalInset(
                    dockBarHeight = LpLayoutModel.geometryFor(basePack.key).dockBarHeightDp.dp,
                    tabVerticalPadding = densityTokens.compactSpacing,
                    dockVerticalPadding = densityTokens.microSpacing,
                    labelLineHeight = (16f * fontScale).dp,
                    minHorizontalPadding = densityTokens.compactSpacing,
                )
                assertTrue(
                    "$label: helper inset ($helperInset) must meet capsule endcap clearance ($expectedClearance) and compactSpacing (${densityTokens.compactSpacing})",
                    helperInset >= expectedClearance && helperInset >= densityTokens.compactSpacing,
                )

                val chatBounds = composeRule.onNodeWithTag("nav_tab_chat").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: CHAT tab left (${chatBounds.left}) must clear capsule left endcap (${dockBounds.left} + $expectedClearance)",
                    chatBounds.left - dockBounds.left >= expectedClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: CHAT tab touch target must preserve >= 48dp size (width=${chatBounds.width}, height=${chatBounds.height})",
                    chatBounds.width >= 47.5.dp && chatBounds.height >= 47.5.dp,
                )

                composeRule.runOnIdle {
                    selectedDestination = NavDestination.MORE
                }
                composeRule.waitForIdle()

                val moreBounds = composeRule.onNodeWithTag("nav_tab_more").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: MORE tab right (${moreBounds.right}) must clear capsule right endcap (${dockBounds.right} - $expectedClearance)",
                    dockBounds.right - moreBounds.right >= expectedClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: MORE tab touch target must preserve >= 48dp size (width=${moreBounds.width}, height=${moreBounds.height})",
                    moreBounds.width >= 47.5.dp && moreBounds.height >= 47.5.dp,
                )
            }
        }
    }
}
