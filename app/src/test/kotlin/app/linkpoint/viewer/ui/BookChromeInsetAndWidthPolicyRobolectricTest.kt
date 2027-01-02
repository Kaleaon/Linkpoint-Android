package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.onConsumedWindowInsetsChanged
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Robolectric contract tests verifying centralized book-posture safe-area inset preservation,
 * non-World wide canopy hinge clearance, and compact navigation bar overflow detection across
 * PolishedGlassShell, LiquidGlassShell, OrbitalHudShell, and CyberpunkShell.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w720dp-h900dp-port")
class BookChromeInsetAndWidthPolicyRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun packFor(chrome: NavChrome): LayoutPack = LayoutPacks.ALL.first { it.navChrome == chrome }

    private fun buildCenteredBookPosture(
        viewportWidthDp: Int,
        viewportHeightDp: Int,
        density: Float,
        hingeWidthDp: Float = 16f,
    ): WindowPostureState {
        val hingeLeftPx = ((viewportWidthDp * 0.5f - hingeWidthDp * 0.5f) * density).toInt()
        val hingeRightPx = ((viewportWidthDp * 0.5f + hingeWidthDp * 0.5f) * density).toInt()
        val heightPx = (viewportHeightDp * density).toInt()
        return WindowPostureState(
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
    }

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Composable
    private fun makeState(
        pack: LayoutPack,
        isWide: Boolean,
        viewportWidthDp: Dp,
        selected: NavDestination = NavDestination.WORLD,
        splitMode: SplitCockpitMode = SplitCockpitMode.BOOK,
        isSplitCockpitOpen: Boolean = true,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = false,
        viewportWidthDp = viewportWidthDp,
        splitMode = splitMode,
        isSplitCockpitOpen = isSplitCockpitOpen,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
    )

    private fun assertInsideLeadingBookPane(
        label: String,
        bounds: DpRect,
        viewportWidthDp: Float,
        hingeLeftDp: Float,
        hingeRightDp: Float,
        layoutDirection: LayoutDirection,
        toleranceDp: Float = 1.5f,
    ) {
        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "$label ($bounds) must stay inside LTR leading pane [0..$hingeLeftDp]",
                bounds.left.value >= -toleranceDp && bounds.right.value <= hingeLeftDp + toleranceDp,
            )
        } else {
            assertTrue(
                "$label ($bounds) must stay inside RTL leading pane [$hingeRightDp..$viewportWidthDp]",
                bounds.left.value >= hingeRightDp - toleranceDp && bounds.right.value <= viewportWidthDp + toleranceDp,
            )
        }
    }

    @Test
    fun polishedGlassShell_bookPosture_preservesBottomSafeAreaForTrailingPaneWithoutDoublePaddingLeading() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val viewportWidthInt = 720
        val viewportHeightInt = 900
        val pack = packFor(NavChrome.BOTTOM_DOCK)
        var useBookPosture by mutableStateOf(true)
        var bodyBottomInsetPx = -1
        var leadingPaneBottomInsetPx = -1
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val posture = if (useBookPosture) {
                buildCenteredBookPosture(
                    viewportWidthDp = viewportWidthInt,
                    viewportHeightDp = viewportHeightInt,
                    density = density.density,
                )
            } else {
                WindowPostureState.FLAT
            }
            val splitMode = if (useBookPosture) SplitCockpitMode.BOOK else SplitCockpitMode.NONE
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            pack = pack,
                            isWide = false,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = NavDestination.WORLD,
                            splitMode = splitMode,
                            isSplitCockpitOpen = useBookPosture,
                        ),
                    ) {
                        var bodyConsumedInsets by remember { mutableStateOf(WindowInsets(0, 0, 0, 0)) }
                        bodyBottomInsetPx = safeAreaChromeInsets().exclude(bodyConsumedInsets).getBottom(density)
                        Box(
                            Modifier
                                .fillMaxSize()
                                .onConsumedWindowInsetsChanged { bodyConsumedInsets = it },
                        ) {
                            if (useBookPosture) {
                                RootSplitCockpitContent(
                                    host = host,
                                    splitMode = SplitCockpitMode.BOOK,
                                    currentPosture = posture,
                                    containerOriginInWindow = Offset.Zero,
                                    containerMaxWidthPx = viewportWidthInt * density.density,
                                    containerMaxHeightPx = viewportHeightInt * density.density,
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
                                        var leadingConsumedInsets by remember { mutableStateOf(WindowInsets(0, 0, 0, 0)) }
                                        leadingPaneBottomInsetPx =
                                            safeAreaChromeInsets().exclude(leadingConsumedInsets).getBottom(LocalDensity.current)
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .onConsumedWindowInsetsChanged { leadingConsumedInsets = it },
                                        )
                                    },
                                )
                            } else {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        val navBottomPx = (24f * density).toInt()
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = navBottomPx,
            )
        }
        composeRule.waitForIdle()

        assertTrue(
            "PolishedGlassShell in BOOK posture must leave bottom safe-area inset ($bodyBottomInsetPx) unconsumed for trailing pane (expected >= $navBottomPx)",
            bodyBottomInsetPx >= navBottomPx,
        )
        assertEquals(
            "PolishedGlassShell leading pane in RootSplitCockpitContent must consume bottom safe-area inset locally to prevent double-padding",
            0,
            leadingPaneBottomInsetPx,
        )

        // Switching to FLAT posture must still consume bottom safe-area inset globally.
        composeRule.runOnUiThread { useBookPosture = false }
        composeRule.waitForIdle()
        assertEquals(
            "PolishedGlassShell in FLAT posture must still consume bottom safe-area inset globally",
            0,
            bodyBottomInsetPx,
        )
    }

    @Test
    fun liquidGlassShell_bookPosture_preservesTopAndBottomSafeAreaForTrailingPaneWithoutDoublePaddingLeading() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val viewportWidthInt = 720
        val viewportHeightInt = 900
        val pack = packFor(NavChrome.LIQUID_GLASS)
        var useBookPosture by mutableStateOf(true)
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var bodyTopInsetPx = -1
        var bodyBottomInsetPx = -1
        var leadingPaneTopInsetPx = -1
        var leadingPaneBottomInsetPx = -1
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val posture = if (useBookPosture) {
                buildCenteredBookPosture(
                    viewportWidthDp = viewportWidthInt,
                    viewportHeightDp = viewportHeightInt,
                    density = density.density,
                )
            } else {
                WindowPostureState.FLAT
            }
            val splitMode = if (useBookPosture) SplitCockpitMode.BOOK else SplitCockpitMode.NONE
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LIQUID_GLASS,
                        state = makeState(
                            pack = pack,
                            isWide = false,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = selectedDestination,
                            splitMode = splitMode,
                            isSplitCockpitOpen = useBookPosture,
                        ),
                    ) {
                        var bodyConsumedInsets by remember { mutableStateOf(WindowInsets(0, 0, 0, 0)) }
                        val bodyRemainingInsets = safeAreaChromeInsets().exclude(bodyConsumedInsets)
                        bodyTopInsetPx = bodyRemainingInsets.getTop(density)
                        bodyBottomInsetPx = bodyRemainingInsets.getBottom(density)
                        Box(
                            Modifier
                                .fillMaxSize()
                                .onConsumedWindowInsetsChanged { bodyConsumedInsets = it },
                        ) {
                            if (useBookPosture && selectedDestination == NavDestination.WORLD) {
                                RootSplitCockpitContent(
                                    host = host,
                                    splitMode = SplitCockpitMode.BOOK,
                                    currentPosture = posture,
                                    containerOriginInWindow = Offset.Zero,
                                    containerMaxWidthPx = viewportWidthInt * density.density,
                                    containerMaxHeightPx = viewportHeightInt * density.density,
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
                                        var leadingConsumedInsets by remember { mutableStateOf(WindowInsets(0, 0, 0, 0)) }
                                        val leadingRemainingInsets = safeAreaChromeInsets().exclude(leadingConsumedInsets)
                                        val leadingDensity = LocalDensity.current
                                        leadingPaneTopInsetPx = leadingRemainingInsets.getTop(leadingDensity)
                                        leadingPaneBottomInsetPx = leadingRemainingInsets.getBottom(leadingDensity)
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .onConsumedWindowInsetsChanged { leadingConsumedInsets = it },
                                        )
                                    },
                                )
                            } else {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        val statusTopPx = (28f * density).toInt()
        val navBottomPx = (24f * density).toInt()
        composeRule.runOnIdle {
            dispatchInsets(
                view = hostView,
                statusTop = statusTopPx,
                navBottom = navBottomPx,
            )
        }
        composeRule.waitForIdle()

        // World BOOK posture: trailing pane gets full top & bottom insets; leading pane consumes them locally.
        assertTrue(
            "LiquidGlassShell World BOOK must leave top inset ($bodyTopInsetPx) unconsumed (>= $statusTopPx)",
            bodyTopInsetPx >= statusTopPx,
        )
        assertTrue(
            "LiquidGlassShell World BOOK must leave bottom inset ($bodyBottomInsetPx) unconsumed (>= $navBottomPx)",
            bodyBottomInsetPx >= navBottomPx,
        )
        assertEquals(
            "LiquidGlassShell leading pane must consume top safe-area inset locally",
            0,
            leadingPaneTopInsetPx,
        )
        assertEquals(
            "LiquidGlassShell leading pane must consume bottom safe-area inset locally",
            0,
            leadingPaneBottomInsetPx,
        )

        // Non-World BOOK posture: uncoveredSafeAreaSides excludes Top/Bottom when floating chrome is active,
        // so top & bottom insets remain unconsumed for trailing pane without double-padding the outer container.
        composeRule.runOnUiThread { selectedDestination = NavDestination.CHAT }
        composeRule.waitForIdle()
        assertTrue(
            "LiquidGlassShell non-World BOOK must keep top inset ($bodyTopInsetPx) unconsumed (>= $statusTopPx)",
            bodyTopInsetPx >= statusTopPx,
        )
        assertTrue(
            "LiquidGlassShell non-World BOOK must keep bottom inset ($bodyBottomInsetPx) unconsumed (>= $navBottomPx)",
            bodyBottomInsetPx >= navBottomPx,
        )

        // Flat posture regression check: floating top and bottom chrome consume top and bottom globally.
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.WORLD
            useBookPosture = false
        }
        composeRule.waitForIdle()
        assertEquals("LiquidGlassShell FLAT must consume top inset globally", 0, bodyTopInsetPx)
        assertEquals("LiquidGlassShell FLAT must consume bottom inset globally", 0, bodyBottomInsetPx)
    }

    @Test
    fun orbitalHudShell_nonWorldWideBook840Ltr_clampsCanopyInsideLeadingPaneWithoutEndPadding() {
        verifyOrbitalNonWorldWideBookCanopy(viewportWidthInt = 840, layoutDirection = LayoutDirection.Ltr)
    }

    @Test
    fun orbitalHudShell_nonWorldWideBook840Rtl_clampsCanopyInsideLeadingPaneWithoutEndPadding() {
        verifyOrbitalNonWorldWideBookCanopy(viewportWidthInt = 840, layoutDirection = LayoutDirection.Rtl)
    }

    @Test
    fun orbitalHudShell_nonWorldWideBook960Ltr_clampsCanopyInsideLeadingPaneWithoutEndPadding() {
        verifyOrbitalNonWorldWideBookCanopy(viewportWidthInt = 960, layoutDirection = LayoutDirection.Ltr)
    }

    @Test
    fun orbitalHudShell_nonWorldWideBook960Rtl_clampsCanopyInsideLeadingPaneWithoutEndPadding() {
        verifyOrbitalNonWorldWideBookCanopy(viewportWidthInt = 960, layoutDirection = LayoutDirection.Rtl)
    }

    private fun verifyOrbitalNonWorldWideBookCanopy(
        viewportWidthInt: Int,
        layoutDirection: LayoutDirection,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h768dp-land")
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val hingeLeftDp = viewportWidthInt * 0.5f - 8f
        val hingeRightDp = viewportWidthInt * 0.5f + 8f
        val pack = packFor(NavChrome.ORBITAL_HUD)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current.density
            val bookPosture = buildCenteredBookPosture(
                viewportWidthDp = viewportWidthInt,
                viewportHeightDp = 768,
                density = density,
            )
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertTrue("${viewportWidthInt}dp BOOK posture must be wide (start rail active)", isWide)
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = makeState(
                            pack = pack,
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = NavDestination.CHAT,
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        val startCutoutDp = 12f
        val endCutoutDp = 36f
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

        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertInsideLeadingBookPane(
            label = "Orbital non-World ${viewportWidthInt}dp ($layoutDirection) shell_orbital_canopy",
            bounds = canopyBounds,
            viewportWidthDp = viewportWidthInt.toFloat(),
            hingeLeftDp = hingeLeftDp,
            hingeRightDp = hingeRightDp,
            layoutDirection = layoutDirection,
        )

        // Canopy must sit strictly between the start rail and the vertical hinge, and omit End cutout padding.
        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "LTR canopy left (${canopyBounds.left}) must start after rail right (${railBounds.right})",
                canopyBounds.left.value >= railBounds.right.value - 1f,
            )
            assertTrue(
                "LTR canopy right (${canopyBounds.right}) must not be pushed away from hinge ($hingeLeftDp) by End cutout (${endCutoutDp}dp)",
                hingeLeftDp - canopyBounds.right.value < endCutoutDp,
            )
        } else {
            assertTrue(
                "RTL canopy right (${canopyBounds.right}) must end before rail left (${railBounds.left})",
                canopyBounds.right.value <= railBounds.left.value + 1f,
            )
            assertTrue(
                "RTL canopy left (${canopyBounds.left}) must not be pushed away from hinge ($hingeRightDp) by End cutout (${endCutoutDp}dp)",
                canopyBounds.left.value - hingeRightDp < endCutoutDp,
            )
        }
    }

    @Test
    fun cyberpunkShell_bookPosture_evaluatesOverflowScrollAgainstClampedLeadingPaneWidth() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val viewportWidthInt = 720
        val viewportHeightInt = 900
        val pack = packFor(NavChrome.CYBERPUNK)
        var useBookPosture by mutableStateOf(true)
        var measuredAvailableWidthDp: Dp? = null

        // Use fontScale = 1.15f so 5 uppercase tabs fit in 720dp flat viewport but overflow the 352dp book leading pane.
        RuntimeEnvironment.setFontScale(1.15f)
        try {
            composeRule.setContent {
                val density = LocalDensity.current.density
                val posture = if (useBookPosture) {
                    buildCenteredBookPosture(
                        viewportWidthDp = viewportWidthInt,
                        viewportHeightDp = viewportHeightInt,
                        density = density,
                    )
                } else {
                    WindowPostureState.FLAT
                }
                CompositionLocalProvider(LocalWindowPosture provides posture) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                        measuredAvailableWidthDp = rememberCompactNavBarAvailableWidthDp(
                            viewportWidthDp = viewportWidthInt.dp,
                        )
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.CYBERPUNK,
                            state = makeState(
                                pack = pack,
                                isWide = false,
                                viewportWidthDp = viewportWidthInt.dp,
                                selected = NavDestination.WORLD,
                                splitMode = if (useBookPosture) SplitCockpitMode.BOOK else SplitCockpitMode.NONE,
                                isSplitCockpitOpen = useBookPosture,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals(
                "BOOK posture available width must clamp to 352.dp leading pane",
                352.dp,
                measuredAvailableWidthDp,
            )
            val hasHorizontalScrollMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
            val _ = composeRule.onNode(
                hasTestTag("shell_cyberpunk_bar") and hasAnyDescendant(hasHorizontalScrollMatcher),
                useUnmergedTree = true,
            ).assertExists()

            // In FLAT posture at 720dp (fontScale 1.15f), tabs have plenty of room and do not need horizontal scroll.
            composeRule.runOnUiThread { useBookPosture = false }
            composeRule.waitForIdle()

            assertEquals(
                "FLAT posture available width must equal full 720.dp viewport",
                720.dp,
                measuredAvailableWidthDp,
            )
            val flatScrollMatches = composeRule.onAllNodes(
                hasTestTag("shell_cyberpunk_bar") and hasAnyDescendant(hasHorizontalScrollMatcher),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            assertFalse(
                "CyberpunkShell in 720dp FLAT posture must not force horizontal scroll when tabs fit",
                flatScrollMatches.isNotEmpty(),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }
}
