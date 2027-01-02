package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedToolPanel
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrbitalHudShellOverlayComposeRobolectricPart4Test {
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
    fun orbitalDockOverflowChevronsAndRtlEndcapsClearCapsuleRimAcrossViewports() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pack = orbitalLayout()
        val densityTokens = LookResolver.densityTokensFor(pack.densityProfile)

        var viewportWidth by mutableStateOf(320.dp)
        var viewportHeight by mutableStateOf(640.dp)
        var activeFontScale by mutableFloatStateOf(1.0f)
        var activeDirection by mutableStateOf(LayoutDirection.Ltr)
        var isBookPosture by mutableStateOf(false)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        RuntimeEnvironment.setQualifiers("w600dp-h800dp-port")
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val bookPosture = if (isBookPosture) {
                val hingeLeftPx = with(baseDensity) { 290.dp.roundToPx() }
                val hingeRightPx = with(baseDensity) { 310.dp.roundToPx() }
                val heightPx = with(baseDensity) { viewportHeight.roundToPx() }
                WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx),
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                )
            } else {
                WindowPostureState()
            }
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalLayoutDirection provides activeDirection,
                LocalWindowPosture provides bookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.ORBITAL_HUD,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = viewportWidth,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                layout = pack,
                                splitMode = if (isBookPosture) SplitCockpitMode.BOOK else SplitCockpitMode.NONE,
                                isSplitCockpitOpen = isBookPosture,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        // 1. 360dp RTL at 1.0x: mirrored outer tabs clear both capsule endcaps.
        composeRule.runOnIdle {
            viewportWidth = 360.dp
            viewportHeight = 800.dp
            activeFontScale = 1.0f
            activeDirection = LayoutDirection.Rtl
            isBookPosture = false
            selectedDestination = NavDestination.CHAT
        }
        composeRule.waitForIdle()
        val rtlDockBounds = composeRule.onNodeWithTag("shell_orbital_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
        val rtlExpectedClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
            barHeight = rtlDockBounds.height,
            verticalPadding = densityTokens.microSpacing,
        )
        val rtlChatBounds = composeRule.onNodeWithTag("nav_tab_chat").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "RTL 360dp: CHAT (start/right) must clear right capsule endcap (${rtlDockBounds.right - rtlChatBounds.right} vs $rtlExpectedClearance)",
            rtlDockBounds.right - rtlChatBounds.right >= rtlExpectedClearance - 0.5.dp,
        )
        composeRule.runOnIdle {
            selectedDestination = NavDestination.MORE
        }
        composeRule.waitForIdle()
        val rtlMoreBounds = composeRule.onNodeWithTag("nav_tab_more").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "RTL 360dp: MORE (end/left) must clear left capsule endcap (${rtlMoreBounds.left - rtlDockBounds.left} vs $rtlExpectedClearance)",
            rtlMoreBounds.left - rtlDockBounds.left >= rtlExpectedClearance - 0.5.dp,
        )

        // 2. Overflowing viewports: 320dp phone, 360dp 2.0x font scale, 360dp 2.0x RTL, and 600dp foldable book.
        data class OverflowCase(
            val label: String,
            val width: Dp,
            val height: Dp,
            val fontScale: Float,
            val direction: LayoutDirection,
            val book: Boolean,
        )
        val overflowCases = listOf(
            OverflowCase("320dp_phone", 320.dp, 640.dp, 1.0f, LayoutDirection.Ltr, false),
            OverflowCase("360dp_font_2.0x", 360.dp, 800.dp, 2.0f, LayoutDirection.Ltr, false),
            OverflowCase("360dp_rtl_2.0x", 360.dp, 800.dp, 2.0f, LayoutDirection.Rtl, false),
            OverflowCase("600dp_foldable_book", 600.dp, 700.dp, 1.0f, LayoutDirection.Ltr, true),
        )
        for (case in overflowCases) {
            composeRule.runOnIdle {
                viewportWidth = case.width
                viewportHeight = case.height
                activeFontScale = case.fontScale
                activeDirection = case.direction
                isBookPosture = case.book
                selectedDestination = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
            val expectedClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
                barHeight = dockBounds.height,
                verticalPadding = densityTokens.microSpacing,
            )
            val endChevronBounds = composeRule
                .onNodeWithTag("adaptive_nav_overflow_end_chevron")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val endChevronInset = if (case.direction == LayoutDirection.Rtl) {
                endChevronBounds.left - dockBounds.left
            } else {
                dockBounds.right - endChevronBounds.right
            }
            assertTrue(
                "${case.label}: end overflow chevron inset ($endChevronInset) must clear capsule rim ($expectedClearance)",
                endChevronInset >= expectedClearance - 0.5.dp,
            )

            composeRule.runOnIdle {
                selectedDestination = NavDestination.MORE
            }
            composeRule.waitForIdle()

            val startChevronBounds = composeRule
                .onNodeWithTag("adaptive_nav_overflow_start_chevron")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val startChevronInset = if (case.direction == LayoutDirection.Rtl) {
                dockBounds.right - startChevronBounds.right
            } else {
                startChevronBounds.left - dockBounds.left
            }
            assertTrue(
                "${case.label}: start overflow chevron inset ($startChevronInset) must clear capsule rim ($expectedClearance)",
                startChevronInset >= expectedClearance - 0.5.dp,
            )
        }
    }

    @Test
    fun orbitalHudFloatingInsetsPropagateThroughFoldableTwoPaneScaffoldInWideHorizontalMode() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var outerInsets by mutableStateOf(PaddingValues(0.dp))
        var primaryInsets by mutableStateOf(PaddingValues(0.dp))
        var secondaryInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 1024.dp.toPx() }
            val heightPx = with(density) { 768.dp.toPx() }
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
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
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        ),
                    ) {
                        outerInsets = LocalShellOverlayInsets.current
                        FoldableTwoPaneScaffold(
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            posture = WindowPostureState.FLAT,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            modifier = Modifier.fillMaxSize(),
                            primaryContent = { paneModifier ->
                                primaryInsets = LocalShellOverlayInsets.current
                                Box(modifier = paneModifier.testTag("wide_split_primary"))
                            },
                            secondaryContent = { paneModifier ->
                                secondaryInsets = LocalShellOverlayInsets.current
                                Box(modifier = paneModifier.testTag("wide_split_secondary"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val outerStart = outerInsets.calculateStartPadding(LayoutDirection.Ltr)
        val primaryStart = primaryInsets.calculateStartPadding(LayoutDirection.Ltr)
        val secondaryStart = secondaryInsets.calculateStartPadding(LayoutDirection.Ltr)

        assertTrue(
            "OrbitalHudShell wide rail must publish positive start overlay inset, got $outerStart",
            outerStart > 0.dp,
        )
        assertEquals(
            "WIDE_HORIZONTAL primary pane must receive the shell start overlay inset",
            outerStart.value,
            primaryStart.value,
            1f,
        )
        assertEquals(
            "WIDE_HORIZONTAL secondary pane must not receive phantom start overlay inset",
            0f,
            secondaryStart.value,
            0.5f,
        )
    }

    @Test
    fun orbitalHudFloatingInsetsPropagateThroughFoldableTwoPaneScaffoldInBookModeAndLiftToolPanelFooter() {
        RuntimeEnvironment.setQualifiers("w600dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var outerInsets by mutableStateOf(PaddingValues(0.dp))
        var outerLeadingDockOnly by mutableStateOf(false)
        var primaryInsets by mutableStateOf(PaddingValues(0.dp))
        var secondaryInsets by mutableStateOf(PaddingValues(0.dp))
        var footerInnerBottomInset by mutableStateOf<Dp?>(null)

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 600.dp.toPx() }
            val heightPx = with(density) { 900.dp.toPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(
                    left = with(density) { 290.dp.roundToPx() },
                    top = 0,
                    right = with(density) { 310.dp.roundToPx() },
                    bottom = with(density) { 900.dp.roundToPx() },
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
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
                            splitMode = SplitCockpitMode.BOOK,
                            viewportWidthDp = 600.dp,
                        ),
                    ) {
                        outerInsets = LocalShellOverlayInsets.current
                        outerLeadingDockOnly = LocalShellLeadingPaneBottomDock.current
                        FoldableTwoPaneScaffold(
                            splitMode = SplitCockpitMode.BOOK,
                            posture = bookPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            modifier = Modifier.fillMaxSize(),
                            primaryContent = { paneModifier ->
                                primaryInsets = LocalShellOverlayInsets.current
                                ThemedToolPanel(
                                    title = "Book Leading Tool",
                                    embeddedInSheet = false,
                                    fillHeight = true,
                                    modifier = paneModifier.testTag("book_primary_panel"),
                                    footer = {
                                        footerInnerBottomInset = LocalShellOverlayInsets.current.calculateBottomPadding()
                                        ThemedButton(
                                            onClick = {},
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("book_primary_footer_btn"),
                                        ) {
                                            Text("Primary Action")
                                        }
                                    },
                                ) {
                                    Text("Leading pane body")
                                }
                            },
                            secondaryContent = { paneModifier ->
                                secondaryInsets = LocalShellOverlayInsets.current
                                Box(modifier = paneModifier.testTag("book_secondary_pane"))
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("book_primary_footer_btn").getUnclippedBoundsInRoot()

        assertTrue("BOOK mode OrbitalHudShell must publish LocalShellLeadingPaneBottomDock = true", outerLeadingDockOnly)
        assertTrue(
            "BOOK mode OrbitalHudShell must publish positive bottom overlay inset, got ${outerInsets.calculateBottomPadding()}",
            outerInsets.calculateBottomPadding() > 0.dp,
        )
        assertEquals(
            "BOOK primary pane must receive the floating bottom dock inset",
            outerInsets.calculateBottomPadding().value,
            primaryInsets.calculateBottomPadding().value,
            1f,
        )
        assertEquals(
            "BOOK trailing pane must not receive bottom dock inset when dock is constrained to leading pane",
            0f,
            secondaryInsets.calculateBottomPadding().value,
            0.5f,
        )
        assertEquals(
            "ThemedToolPanel must zero inner LocalShellOverlayInsets bottom after lifting sticky footer",
            0.dp,
            footerInnerBottomInset,
        )
        assertTrue(
            "ThemedToolPanel sticky footer (${footerBounds.bottom}) must clear shell_orbital_dock (${dockBounds.top})",
            footerBounds.bottom <= dockBounds.top + 1.dp,
        )
    }

    @Test
    fun orbitalHudFloatingInsetsPropagateThroughFoldableTwoPaneScaffoldInTabletopModeAndLiftToolPanelFooter() {
        RuntimeEnvironment.setQualifiers("w600dp-h800dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var outerInsets by mutableStateOf(PaddingValues(0.dp))
        var primaryInsets by mutableStateOf(PaddingValues(0.dp))
        var secondaryInsets by mutableStateOf(PaddingValues(0.dp))
        var footerInnerBottomInset by mutableStateOf<Dp?>(null)

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { 600.dp.toPx() }
            val heightPx = with(density) { 800.dp.toPx() }
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = with(density) { 390.dp.roundToPx() },
                    right = with(density) { 600.dp.roundToPx() },
                    bottom = with(density) { 410.dp.roundToPx() },
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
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
                        ),
                    ) {
                        outerInsets = LocalShellOverlayInsets.current
                        FoldableTwoPaneScaffold(
                            splitMode = SplitCockpitMode.TABLETOP,
                            posture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerWidthPx = widthPx,
                            containerHeightPx = heightPx,
                            modifier = Modifier.fillMaxSize(),
                            primaryContent = { paneModifier ->
                                primaryInsets = LocalShellOverlayInsets.current
                                Box(modifier = paneModifier.testTag("tabletop_primary_pane"))
                            },
                            secondaryContent = { paneModifier ->
                                secondaryInsets = LocalShellOverlayInsets.current
                                ThemedToolPanel(
                                    title = "Tabletop Bottom Tool",
                                    embeddedInSheet = false,
                                    fillHeight = true,
                                    modifier = paneModifier.testTag("tabletop_secondary_panel"),
                                    footer = {
                                        footerInnerBottomInset = LocalShellOverlayInsets.current.calculateBottomPadding()
                                        ThemedButton(
                                            onClick = {},
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("tabletop_secondary_footer_btn"),
                                        ) {
                                            Text("Bottom Action")
                                        }
                                    },
                                ) {
                                    Text("Tabletop bottom body")
                                }
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("tabletop_secondary_footer_btn").getUnclippedBoundsInRoot()

        assertTrue(
            "TABLETOP OrbitalHudShell must publish positive top and bottom overlay insets",
            outerInsets.calculateTopPadding() > 0.dp && outerInsets.calculateBottomPadding() > 0.dp,
        )
        assertEquals(
            "TABLETOP top pane must receive top overlay inset",
            outerInsets.calculateTopPadding().value,
            primaryInsets.calculateTopPadding().value,
            1f,
        )
        assertEquals(
            "TABLETOP top pane must not receive bottom dock overlay inset",
            0f,
            primaryInsets.calculateBottomPadding().value,
            0.5f,
        )
        assertEquals(
            "TABLETOP bottom pane must not receive top canopy overlay inset",
            0f,
            secondaryInsets.calculateTopPadding().value,
            0.5f,
        )
        assertEquals(
            "TABLETOP bottom pane must receive bottom dock overlay inset",
            outerInsets.calculateBottomPadding().value,
            secondaryInsets.calculateBottomPadding().value,
            1f,
        )
        assertEquals(
            "ThemedToolPanel must zero inner LocalShellOverlayInsets bottom in TABLETOP bottom pane",
            0.dp,
            footerInnerBottomInset,
        )
        assertTrue(
            "TABLETOP bottom ThemedToolPanel sticky footer (${footerBounds.bottom}) must clear shell_orbital_dock (${dockBounds.top})",
            footerBounds.bottom <= dockBounds.top + 1.dp,
        )
    }

    @Test
    fun shellBottomBarContainerWidthAndForceScrollPropagateCrossModuleToNavBarAndTabLabels() {
        RuntimeEnvironment.setQualifiers("de-rDE-w600dp-h900dp-port")
        var availableWidthOverride by mutableStateOf(320.dp)
        var forceScroll by mutableStateOf(false)
        var forceNonScroll by mutableStateOf(false)
        var observedScrollable by mutableStateOf<Boolean?>(null)
        var observedAvailableWidth by mutableStateOf<Dp?>(null)
        var observedPeopleLabel by mutableStateOf("")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                ShellBottomBarContainer(
                    minHeight = 64.dp,
                    color = MaterialTheme.colorScheme.surface,
                    applySystemBarPadding = false,
                    clampToBookLeadingPane = false,
                    availableWidthDpOverride = availableWidthOverride,
                ) {
                    AdaptiveCompactNavBar(
                        items = NavDestination.COMPACT_ITEMS,
                        selectedItem = NavDestination.WORLD,
                        forceScroll = forceScroll,
                        forceNonScroll = forceNonScroll,
                    ) { dest, itemModifier, isScrollable ->
                        if (dest == NavDestination.FRIENDS) {
                            observedScrollable = isScrollable
                            observedAvailableWidth = LocalCompactNavBarAvailableWidth.current
                            observedPeopleLabel = localizedTabLabel(dest)
                        }
                        Box(
                            modifier = itemModifier.testTag("cross_module_tab_${dest.testTagKey}"),
                        ) {
                            Text(text = localizedTabLabel(dest))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 320dp override from ShellBottomBarContainer (:viewer-ui-components) must reach
        // AdaptiveCompactNavBar (:app), enabling horizontal scroll even on a 600dp window.
        assertEquals(320.dp, observedAvailableWidth)
        assertEquals(true, observedScrollable)
        assertEquals("Personen", observedPeopleLabel)
        val scrollableSemantics = composeRule
            .onNodeWithTag("cross_module_tab_${NavDestination.FRIENDS.testTagKey}")
            .fetchSemanticsNode()
            .config
        assertFalse(
            "Scrollable tab shows full label and must not attach redundant compactTabFullLabelSemantics",
            SemanticsProperties.ContentDescription in scrollableSemantics,
        )

        // At 380dp (< 400dp) non-scrollable, localizedTabLabel and compactTabFullLabelSemantics
        // (:viewer-ui-components) must read LocalCompactNavBarAvailableWidth=380dp and
        // LocalCompactNavBarScrollable=false -> abbreviated label + full TalkBack contentDescription.
        composeRule.runOnIdle {
            availableWidthOverride = 380.dp
            forceScroll = false
            forceNonScroll = true
        }
        composeRule.waitForIdle()

        assertEquals(380.dp, observedAvailableWidth)
        assertEquals(false, observedScrollable)
        assertEquals("Leute", observedPeopleLabel)
        val shortLabelSemantics = composeRule
            .onNodeWithTag("cross_module_tab_${NavDestination.FRIENDS.testTagKey}")
            .fetchSemanticsNode()
            .config
        assertEquals(
            "Non-scrollable narrow tab must preserve full label in TalkBack contentDescription",
            listOf("Personen"),
            shortLabelSemantics[SemanticsProperties.ContentDescription],
        )

        // Enabling forceScroll at 380dp must propagate LocalCompactNavBarScrollable=true back into
        // :viewer-ui-components so localizedTabLabel switches to the full label and drops redundant semantics.
        composeRule.runOnIdle {
            forceNonScroll = false
            forceScroll = true
        }
        composeRule.waitForIdle()

        assertEquals(true, observedScrollable)
        assertEquals("Personen", observedPeopleLabel)
        val forceScrollSemantics = composeRule
            .onNodeWithTag("cross_module_tab_${NavDestination.FRIENDS.testTagKey}")
            .fetchSemanticsNode()
            .config
        assertFalse(
            "forceScroll tab must read LocalCompactNavBarScrollable=true and omit redundant contentDescription",
            SemanticsProperties.ContentDescription in forceScrollSemantics,
        )
    }

    @Test
    fun compactHeightNarrowBookWorldOrbitalHudPromotesToStartRailAndClampsCanopyBetweenRailAndHinge() {
        val viewportWidthInt = 760
        val viewportHeightInt = 460
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp
        var capturedChromeMode: RenderedNavChromeMode? = null
        var capturedLeadingBottomDock: Boolean? = null
        var capturedOverlayInsets by mutableStateOf(PaddingValues(0.dp))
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
                CompositionLocalProvider(
                    LocalWindowPosture provides bookPosture,
                    LocalRenderedNavChromeMode provides RenderedNavChromeMode.COMPACT_BAR,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                        OrbitalHudShell(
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
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                                layout = orbitalLayout(),
                            ),
                        ) {
                            capturedChromeMode = LocalRenderedNavChromeMode.current
                            capturedLeadingBottomDock = LocalShellLeadingPaneBottomDock.current
                            capturedOverlayInsets = LocalShellOverlayInsets.current
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals(
                "Compact-height narrow book World OrbitalHudShell must publish START_RAIL",
                RenderedNavChromeMode.START_RAIL,
                capturedChromeMode,
            )
            assertEquals(
                "Compact-height narrow book World OrbitalHudShell must report LocalShellLeadingPaneBottomDock = false",
                false,
                capturedLeadingBottomDock,
            )
            assertEquals(
                "Compact-height narrow book World OrbitalHudShell must clear bottom overlay inset",
                0.dp,
                capturedOverlayInsets.calculateBottomPadding(),
            )
            assertTrue(
                "Compact-height narrow book World OrbitalHudShell must publish positive start overlay inset",
                capturedOverlayInsets.calculateStartPadding(LayoutDirection.Ltr) > 0.dp,
            )

            val railBounds = composeRule.onNodeWithTag("shell_orbital_rail")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()

            val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Compact-height narrow book World Orbital canopy ($canopyBounds) must stay strictly between rail " +
                    "(${railBounds.right}) and hinge ($hingeLeftDp)",
                canopyBounds.left.value >= railBounds.right.value - 1f &&
                    canopyBounds.right.value <= hingeLeftDp + 1.5f,
            )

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
    fun compactHeightNarrowBookNonWorldOrbitalHudPromotesToStartRailAndSuppressesBottomDock() {
        val viewportWidthInt = 760
        val viewportHeightInt = 460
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
                CompositionLocalProvider(
                    LocalWindowPosture provides bookPosture,
                    LocalRenderedNavChromeMode provides RenderedNavChromeMode.COMPACT_BAR,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                        OrbitalHudShell(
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
                                layout = orbitalLayout(),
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
                "Compact-height narrow book non-World OrbitalHudShell must publish START_RAIL",
                RenderedNavChromeMode.START_RAIL,
                capturedChromeMode,
            )

            val railBounds = composeRule.onNodeWithTag("shell_orbital_rail")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()

            val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Compact-height narrow book non-World Orbital canopy ($canopyBounds) must stay strictly between rail " +
                    "(${railBounds.right}) and hinge ($hingeLeftDp)",
                canopyBounds.left.value >= railBounds.right.value - 1f &&
                    canopyBounds.right.value <= hingeLeftDp + 1.5f,
            )

            val pocketPillBounds = composeRule.onNodeWithTag("topbar_pocket_mode_pill")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Non-World PocketModeHeaderPill ($pocketPillBounds) must collapse to compact mode (width <= 60dp)",
                pocketPillBounds.width.value <= 60f,
            )

            val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Non-World shell_header_title_slot ($titleBounds) must retain readable uncrushed width (>= 36dp)",
                titleBounds.width.value >= 36f,
            )
        } finally {
            app.host.setPocketModeEnabled(false)
        }
    }

    @Test
    fun compactHeightNarrowBookOrbitalHudDisablesRailPromotionInKeypadMode() {
        val viewportWidthInt = 720
        val viewportHeightInt = 460
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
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
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    OrbitalHudShell(
                        state = ShellChromeState(
                            title = "World",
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
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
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
            "Keypad mode must keep compact-height narrow book OrbitalHudShell on COMPACT_BAR",
            RenderedNavChromeMode.COMPACT_BAR,
            capturedChromeMode,
        )
        val _ = composeRule.onNodeWithTag("shell_orbital_dock").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_orbital_rail").assertDoesNotExist()
    }

    @Test
    fun compactHeightNarrowBookOrbitalHudSynchronizesPolicyLocalAndClampsFrameOneBars() {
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
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    OrbitalHudShell(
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
                            layout = orbitalLayout(),
                        ),
                    ) {
                        capturedPolicy = LocalShellCompactHeightPolicy.current
                        capturedChromeMode = LocalRenderedNavChromeMode.current
                        // Frame-one clamp check (leadingOffsetDp = null) matching FavoritesBar,
                        // LovenseConsentBanner, SubViewBarHost, and non-World ParcelAudioBar.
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
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .trackLeadingWindowOffset { if (leadingOffsetDp != it) leadingOffsetDp = it },
                        ) {
                            Box(
                                modifier = Modifier
                                    .then(trackedBookMaxWidth?.let { Modifier.widthIn(max = it) } ?: Modifier)
                                    .fillMaxWidth()
                                    .height(32.dp)
                                    .testTag("frame_one_orbital_book_bar"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val policy = capturedPolicy
        assertTrue(
            "OrbitalHudShell must synchronize LocalShellCompactHeightPolicy.useStartRail = true on compact-height 600-839dp book foldable, got $policy",
            policy?.useStartRail == true && policy.hideBottomBar && !policy.mergeHeaderIntoRail,
        )
        assertEquals(RenderedNavChromeMode.START_RAIL, capturedChromeMode)

        val frameOneMaxWidth = capturedFrameOneBookBarMaxWidthDp
        assertTrue(
            "Frame-one book bar max width ($frameOneMaxWidth) must subtract non-zero fallbackRailWidthDp and stay strictly below hingeLeft ($hingeLeftDp)",
            frameOneMaxWidth != null && frameOneMaxWidth.value > 0f && frameOneMaxWidth.value < hingeLeftDp - 40f,
        )

        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val barBounds = composeRule.onNodeWithTag("frame_one_orbital_book_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Frame-one book bar ($barBounds) must start after rail (${railBounds.right}) and not cross vertical hinge ($hingeLeftDp)",
            barBounds.left.value >= railBounds.right.value - 1f && barBounds.right.value <= hingeLeftDp + 1.5f,
        )
    }

    @Test
    fun wideCompactBookOrbitalHudMergedErrorBannerClampsToLeadingPaneAndOmitsEndCutoutPadding() {
        val viewportWidthInt = 840
        val viewportHeightInt = 420
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp
        lateinit var hostView: View

        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        try {
            composeRule.setContent {
                hostView = LocalView.current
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
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                        OrbitalHudShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Ahern",
                                balance = "L$ 4,250",
                                isWide = true,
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
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                                layout = orbitalLayout(),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }

            val cutoutRightDp = 36f
            composeRule.runOnIdle {
                dispatchInsets(
                    view = hostView,
                    statusTopDp = 24f,
                    cutoutLeftDp = 12f,
                    cutoutRightDp = cutoutRightDp,
                )
            }
            composeRule.waitForIdle()

            val railBounds = composeRule.onNodeWithTag("shell_orbital_rail")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Merged Orbital error banner ($bannerBounds) must start after rail (${railBounds.right}) and stay left of hinge ($hingeLeftDp)",
                bannerBounds.left.value >= railBounds.right.value - 1f &&
                    bannerBounds.right.value <= hingeLeftDp + 1.5f,
            )
            assertTrue(
                "Merged Orbital error banner ($bannerBounds) must omit trailing WindowInsetsSides.End cutout padding ($cutoutRightDp dp) against hinge ($hingeLeftDp)",
                hingeLeftDp - bannerBounds.right.value < cutoutRightDp * 0.5f,
            )
        } finally {
            runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        }
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portraitTabletWorldOrbitalRailWrapsContentAndCentersVertically() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                OrbitalHudShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        viewportWidthDp = 800.dp,
                        snack = remember { SnackbarHostState() },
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
                    Box(Modifier.fillMaxSize())
                }
            }
        }

        val statusTopDp = 24f
        val navBottomDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
            )
        }
        composeRule.waitForIdle()

        val expectedPanelGapDp = LpLayoutModel.geometryFor(orbitalLayout().key).panelGapDp.toFloat()
        val availableHeightDp = 1280f - statusTopDp - navBottomDp - expectedPanelGapDp * 2f
        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Portrait 800x1280 World floating Orbital rail height (${railBounds.height}) must wrap content rather than stretch across available height ($availableHeightDp dp)",
            railBounds.height.value < availableHeightDp - 200f,
        )
        assertTrue(
            "Portrait 800x1280 World floating Orbital rail ($railBounds) must leave vertical breathing room above and below",
            railBounds.top.value > statusTopDp + expectedPanelGapDp + 100f &&
                railBounds.bottom.value < 1280f - navBottomDp - expectedPanelGapDp - 100f,
        )
        val railCenterY = (railBounds.top.value + railBounds.bottom.value) / 2f
        assertEquals(
            "Portrait 800x1280 World floating Orbital rail must center vertically on the start edge",
            1280f / 2f,
            railCenterY,
            4f,
        )
        composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun landscapeTabletWorldOrbitalRailWrapsContentAndCentersVertically() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                OrbitalHudShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        viewportWidthDp = 1280.dp,
                        snack = remember { SnackbarHostState() },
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
                    Box(Modifier.fillMaxSize())
                }
            }
        }

        val statusTopDp = 24f
        val navBottomDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
            )
        }
        composeRule.waitForIdle()

        val expectedPanelGapDp = LpLayoutModel.geometryFor(orbitalLayout().key).panelGapDp.toFloat()
        val availableHeightDp = 800f - statusTopDp - navBottomDp - expectedPanelGapDp * 2f
        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Landscape 1280x800 World floating Orbital rail height (${railBounds.height}) must wrap content rather than stretch across available height ($availableHeightDp dp)",
            railBounds.height.value < availableHeightDp - 100f,
        )
        val railCenterY = (railBounds.top.value + railBounds.bottom.value) / 2f
        assertEquals(
            "Landscape 1280x800 World floating Orbital rail must center vertically on the start edge",
            800f / 2f,
            railCenterY,
            4f,
        )
        composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun dockedNonWorldTabletOrbitalRailRemainsFullHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                OrbitalHudShell(
                    state = ShellChromeState(
                        title = "Chat",
                        subtitle = "Nearby",
                        balance = "L$ 4,250",
                        isWide = true,
                        viewportWidthDp = 800.dp,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = orbitalLayout(),
                    ),
                ) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }

        val statusTopDp = 24f
        val navBottomDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
            )
        }
        composeRule.waitForIdle()

        val expectedPanelGapDp = LpLayoutModel.geometryFor(orbitalLayout().key).panelGapDp.toFloat()
        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertEquals(
            "Docked non-World Orbital rail top must align to status bar + panelGap",
            statusTopDp + expectedPanelGapDp,
            railBounds.top.value,
            2f,
        )
        assertEquals(
            "Docked non-World Orbital rail bottom must stretch to viewport bottom - nav bar - panelGap",
            1280f - navBottomDp - expectedPanelGapDp,
            railBounds.bottom.value,
            2f,
        )
    }

    @Test
    fun compactHeightWorldOrbitalRailStaysBoundedAndShowsBottomOverflow() {
        RuntimeEnvironment.setQualifiers("w800dp-h360dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                OrbitalHudShell(
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
                        viewportWidthDp = 800.dp,
                        snack = remember { SnackbarHostState() },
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
                    Box(Modifier.fillMaxSize())
                }
            }
        }

        val statusTopDp = 24f
        val navBottomDp = 16f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
            )
        }
        composeRule.waitForIdle()

        val expectedPanelGapDp = LpLayoutModel.geometryFor(orbitalLayout().key).panelGapDp.toFloat()
        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Compact-height 800x360 World floating Orbital rail ($railBounds) must stay inside system bars + panelGap margins",
            railBounds.top.value >= statusTopDp + expectedPanelGapDp - 1f &&
                railBounds.bottom.value <= 360f - navBottomDp - expectedPanelGapDp + 1f,
        )
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertIsDisplayed()
    }

    @Test
    fun wideLiquidGlassErrorBannerSuspendsCanopyClearanceAndClearsZenToggle() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        try {
            lateinit var hostView: View
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var reportedTopInsetDp by mutableStateOf(0.dp)
            var measuredTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)
            var reportedTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    CompositionLocalProvider(
                        LocalShellTopOverlayInsetReporter provides { reportedTopInsetDp = it },
                        LocalShellTopCenterClearanceReporter provides { reportedTopCenterClearance = it },
                    ) {
                        LiquidGlassShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = true,
                                viewportWidthDp = 1024.dp,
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
                            val overlayInsets = LocalShellOverlayInsets.current
                            measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                            measuredTopCenterClearance = LocalShellTopCenterClearance.current
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .worldHudOverlayInsetPadding(overlayInsets),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(48.dp)
                                        .testTag("world_zen_toggle"),
                                )
                            }
                        }
                    }
                }
            }

            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTopDp = 24f, navBottomDp = 16f)
            }
            composeRule.waitForIdle()

            val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val zenToggleBounds = composeRule.onNodeWithTag("world_zen_toggle")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Wide Liquid Glass must report non-zero full-width top inset while error banner is active ($measuredTopOverlayInsetDp)",
                measuredTopOverlayInsetDp > 0.dp,
            )
            assertEquals(measuredTopOverlayInsetDp.value, reportedTopInsetDp.value, 0.5f)
            assertEquals(ShellTopCenterClearance.Zero, measuredTopCenterClearance)
            assertEquals(ShellTopCenterClearance.Zero, reportedTopCenterClearance)
            assertTrue(
                "world_zen_toggle ($zenToggleBounds) must not overlap error_recovery_banner ($bannerBounds)",
                !intersects(zenToggleBounds, bannerBounds) &&
                    zenToggleBounds.top.value >= bannerBounds.bottom.value - 1f,
            )

            runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()
            assertEquals(0f, measuredTopOverlayInsetDp.value, 0.5f)
            assertEquals(0f, reportedTopInsetDp.value, 0.5f)
            assertTrue(
                "Wide Liquid Glass must restore active top-center clearance after error banner dismisses ($measuredTopCenterClearance)",
                measuredTopCenterClearance.isActive,
            )
            assertEquals(measuredTopCenterClearance, reportedTopCenterClearance)
        } finally {
            runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        }
    }

    @Test
    fun wideOrbitalErrorBannerSuspendsCanopyClearanceAndClearsZenToggle() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        try {
            lateinit var hostView: View
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var reportedTopInsetDp by mutableStateOf(0.dp)
            var measuredTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
            var reportedTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    CompositionLocalProvider(
                        LocalShellTopOverlayInsetReporter provides { reportedTopInsetDp = it },
                        LocalShellTopLeadingClearanceReporter provides { reportedTopLeadingClearance = it },
                    ) {
                        OrbitalHudShell(
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = true,
                                viewportWidthDp = 1024.dp,
                                snack = remember { SnackbarHostState() },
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
                            val overlayInsets = LocalShellOverlayInsets.current
                            measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                            measuredTopLeadingClearance = LocalShellTopLeadingClearance.current
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .worldHudOverlayInsetPadding(overlayInsets),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(48.dp)
                                        .testTag("world_zen_toggle"),
                                )
                            }
                        }
                    }
                }
            }

            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTopDp = 24f, navBottomDp = 16f)
            }
            composeRule.waitForIdle()

            val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val zenToggleBounds = composeRule.onNodeWithTag("world_zen_toggle")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Wide Orbital must report non-zero full-width top inset while error banner is active ($measuredTopOverlayInsetDp)",
                measuredTopOverlayInsetDp > 0.dp,
            )
            assertEquals(measuredTopOverlayInsetDp.value, reportedTopInsetDp.value, 0.5f)
            assertEquals(ShellTopLeadingClearance.Zero, measuredTopLeadingClearance)
            assertEquals(ShellTopLeadingClearance.Zero, reportedTopLeadingClearance)
            assertTrue(
                "world_zen_toggle ($zenToggleBounds) must not overlap error_recovery_banner ($bannerBounds)",
                !intersects(zenToggleBounds, bannerBounds) &&
                    zenToggleBounds.top.value >= bannerBounds.bottom.value - 1f,
            )

            runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()
            assertEquals(0f, measuredTopOverlayInsetDp.value, 0.5f)
            assertEquals(0f, reportedTopInsetDp.value, 0.5f)
            assertTrue(
                "Wide Orbital must restore active top-leading clearance after error banner dismisses ($measuredTopLeadingClearance)",
                measuredTopLeadingClearance.isActive,
            )
            assertEquals(measuredTopLeadingClearance, reportedTopLeadingClearance)
        } finally {
            runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        }
    }
}
