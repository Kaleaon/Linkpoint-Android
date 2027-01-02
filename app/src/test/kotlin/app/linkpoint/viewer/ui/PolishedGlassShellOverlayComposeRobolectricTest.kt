package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceBorder
import org.junit.Assert.assertEquals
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
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishedGlassShellOverlayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean = false,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp = 411.dp,
        selected: NavDestination = NavDestination.WORLD,
        snack: SnackbarHostState = remember { SnackbarHostState() },
        destinationBadges: Map<NavDestination, Int> = emptyMap(),
        compactItems: List<NavDestination> = NavDestination.COMPACT_ITEMS,
        subscreenHeader: ShellSubscreenHeader? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = snack,
        host = testHost(),
        destinationBadges = destinationBadges,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        compactItems = compactItems,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
        subscreenHeader = subscreenHeader,
    )

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
        imeBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    fun compactDockFloatsOverFullBleedContentAndPublishesOverlayInsetsForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = viewportWidth),
                        ) {
                            measuredInsets = LocalShellOverlayInsets.current
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("polished_full_bleed_content"),
                            )
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            composeRule.waitForIdle()

            val contentBounds = composeRule
                .onNodeWithTag("polished_full_bleed_content")
                .getUnclippedBoundsInRoot()
            val dockBounds = composeRule
                .onNodeWithTag("shell_polished_dock")
                .getUnclippedBoundsInRoot()

            assertEquals(
                "Full-bleed content bottom must reach viewport bottom beneath floating dock (glass=$effectsEnabled)",
                viewportHeight.value,
                contentBounds.bottom.value,
                1.0f,
            )
            assertTrue(
                "Full-bleed content bottom (${contentBounds.bottom}) must extend behind floating dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                contentBounds.bottom > dockBounds.top,
            )
            assertEquals(
                "Docked top bar must keep top LocalShellOverlayInsets at 0.dp (glass=$effectsEnabled)",
                0.dp,
                measuredInsets.calculateTopPadding(),
            )
            assertEquals(
                "Bottom-anchored dock start margin must match 8.dp (glass=$effectsEnabled)",
                8f,
                dockBounds.left.value,
                1.0f,
            )
            assertEquals(
                "Bottom-anchored dock end margin must match 8.dp (glass=$effectsEnabled)",
                8f,
                (viewportWidth - dockBounds.right).value,
                1.0f,
            )
            assertEquals(
                "Bottom-anchored dock bottom margin must match 0.dp (glass=$effectsEnabled)",
                viewportHeight.value,
                dockBounds.bottom.value,
                1.0f,
            )
            assertEquals(
                "Floating dock height must match 58.dp dockBarHeightDp contract at default font scale (glass=$effectsEnabled)",
                58f,
                dockBounds.height.value,
                1.5f,
            )
            val expectedBottomInset = dockBounds.height
            assertEquals(
                "Bottom LocalShellOverlayInsets must match bottom-anchored dock height with 0.dp bottom margin (glass=$effectsEnabled)",
                expectedBottomInset.value,
                measuredInsets.calculateBottomPadding().value,
                1.5f,
            )
        }
    }

    @Test
    fun scrollableContentConsumingOverlayInsetsClearsFloatingDock() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        lateinit var listState: LazyListState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.CHAT,
                        ),
                    ) {
                        val insets = LocalShellOverlayInsets.current
                        listState = rememberLazyListState()
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = insets.calculateBottomPadding()),
                        ) {
                            items(25) { idx ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .testTag("polished_list_item_$idx"),
                                ) {
                                    Text("Item $idx")
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            listState.requestScrollToItem(24)
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val lastItemBounds = composeRule.onNodeWithTag("polished_list_item_24").getUnclippedBoundsInRoot()
        assertTrue(
            "Last list item bottom (${lastItemBounds.bottom}) must clear floating dock top (${dockBounds.top})",
            lastItemBounds.bottom.value <= dockBounds.top.value + 1.0f,
        )
    }

    @Test
    fun overlayInsetsResetToZeroWhenDockHiddenByWideModeCompactHeightOrIme() {
        lateinit var hostView: View
        var isWide by mutableStateOf(false)
        var isCompactHeight by mutableStateOf(false)
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val boxWidth = when {
                isWide -> 800.dp
                isCompactHeight -> 640.dp
                else -> 411.dp
            }
            val boxHeight = if (isCompactHeight) 360.dp else 600.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = boxWidth, height = boxHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = boxWidth,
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
            "Compact mode with dock visible must publish positive bottom overlay inset",
            measuredInsets.calculateBottomPadding() > 0.dp,
        )

        // Wide mode hides floating dock and resets bottom inset to 0.dp.
        composeRule.runOnUiThread {
            isWide = true
            isCompactHeight = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_polished_rail").assertExists()
        assertEquals(0.dp, measuredInsets.calculateBottomPadding())

        // Compact height (640x360dp) hides floating dock and resets bottom inset to 0.dp.
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_polished_rail").assertExists()
        assertEquals(0.dp, measuredInsets.calculateBottomPadding())

        // IME open in compact mode hides floating dock and resets bottom inset to 0.dp.
        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = false
            dispatchInsets(
                view = hostView,
                navBottom = (48f * density).toInt(),
                imeBottom = (260f * density).toInt(),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        assertEquals(0.dp, measuredInsets.calculateBottomPadding())
    }

    @Test
    fun snackbarSitsAboveFloatingDockAndSoftKeyBarRemainsVisibleInKeypadMode() {
        lateinit var hostView: View
        var keypadActive by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            val snack = remember { SnackbarHostState() }
            LaunchedEffect(snack) {
                val _ = snack.showSnackbar(
                    message = "Polished dock snackbar",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalKeypadMode provides KeypadModeState(
                        developerOverride = if (keypadActive) KeypadModeOverride.FORCE_ON else KeypadModeOverride.AUTO,
                    ),
                ) {
                    Box(Modifier.size(width = 411.dp, height = 700.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = 411.dp, snack = snack),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Snackbar bottom (${snackbarBounds.bottom}) must sit above floating dock top (${dockBounds.top})",
            snackbarBounds.bottom <= dockBounds.top,
        )
        val gapAboveDock = dockBounds.top - snackbarBounds.bottom
        assertTrue(
            "Snackbar gap above floating dock ($gapAboveDock) must not double-pad navBar",
            gapAboveDock <= 16.dp,
        )

        // Enabling keypad mode preserves SoftKeyBar visibility when IME is hidden.
        composeRule.runOnUiThread {
            keypadActive = true
        }
        composeRule.waitForIdle()

        val softKeyBounds = composeRule.onNodeWithTag("soft_key_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "SoftKeyBar must remain visible with positive height in keypad mode",
            softKeyBounds.height > 0.dp,
        )
    }

    @Test
    fun polishedDockBorderResolutionEnablesFrostedRimWhenGlassOnAndRestoresBorderWhenGlassOff() {
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, polishedPack)
        val extra = buildLinkpointExtraColors(palette, polishedPack)
        val look = LookResolver.resolve(polishedPack, scheme, extra)
        val fallbackBorder = requireNotNull(look.panelBorder) {
            "Polished Glass look must provide a non-null 1.dp panelBorder fallback"
        }

        assertNull(
            "resolveChromeSurfaceBorder must return null when glassEnabled is true so DecoratedChromeSurface draws the frosted specular rim",
            resolveChromeSurfaceBorder(
                pack = polishedPack,
                border = fallbackBorder,
                glassEnabled = true,
            ),
        )

        val glassOffBorder = resolveChromeSurfaceBorder(
            pack = polishedPack,
            border = fallbackBorder,
            glassEnabled = false,
        )
        assertNotNull(
            "resolveChromeSurfaceBorder must restore non-null fallback border when glassEnabled is false",
            glassOffBorder,
        )
        assertEquals(fallbackBorder, glassOffBorder)
        assertEquals(1.dp, glassOffBorder?.width)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun compactDockAt360dpKeepsBadgesAndNavShapeCornersInsideBounds() {
        val viewportWidth = 360.dp
        val viewportHeight = 800.dp
        val allBadges = NavDestination.COMPACT_ITEMS.mapIndexed { index, dest ->
            dest to when (index) {
                0 -> 1
                1 -> 12
                2 -> 99
                else -> 120
            }
        }.toMap()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.MORE,
                            destinationBadges = allBadges,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val dockTopCornerRadiusDp = 18f
        val navRadiusDp = polishedPack.navIndicatorRadius.topStart.value
        assertEquals("POLISHED navIndicatorRadius must remain 12.dp", 12f, navRadiusDp, 0.01f)

        // With 8dp outer margins and 6dp inner padding, default COMPACT_ITEMS fit at 360dp 1.0x
        // without horizontal scrolling or overflow indicators.
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule
                .onNodeWithTag("nav_tab_${dest.testTagKey}")
                .getUnclippedBoundsInRoot()
            val badgeBounds = composeRule
                .onNodeWithTag("nav_tab_badge_${dest.testTagKey}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Tab ${dest.testTagKey} width (${tabBounds.width}) must meet 48.dp touch target",
                tabBounds.width.value >= 48f - 0.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} height (${tabBounds.height}) must meet 48.dp touch target",
                tabBounds.height.value >= 48f - 0.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} vertical bounds ($tabBounds) must stay inside outer dock ($dockBounds)",
                tabBounds.top.value >= dockBounds.top.value - 0.5f &&
                    tabBounds.bottom.value <= dockBounds.bottom.value + 0.5f,
            )
            assertTrue(
                "Badge on ${dest.testTagKey} ($badgeBounds) must sit inside its tab bounds ($tabBounds)",
                badgeBounds.left.value >= tabBounds.left.value - 0.5f &&
                    badgeBounds.right.value <= tabBounds.right.value + 0.5f &&
                    badgeBounds.top.value >= tabBounds.top.value - 0.5f &&
                    badgeBounds.bottom.value <= tabBounds.bottom.value + 0.5f,
            )
            if (dest == NavDestination.MORE) {
                assertTrue(
                    "Selected tab ${dest.testTagKey} bounds ($tabBounds) must stay inside outer dock ($dockBounds)",
                    tabBounds.left.value >= dockBounds.left.value - 0.5f &&
                        tabBounds.right.value <= dockBounds.right.value + 0.5f,
                )
                assertTrue(
                    "Badge on selected ${dest.testTagKey} ($badgeBounds) must sit inside outer dock bounds ($dockBounds)",
                    badgeBounds.left.value >= dockBounds.left.value - 0.5f &&
                        badgeBounds.right.value <= dockBounds.right.value + 0.5f &&
                        badgeBounds.top.value >= dockBounds.top.value - 0.5f &&
                        badgeBounds.bottom.value <= dockBounds.bottom.value + 0.5f,
                )
            }

            // Verify the rounded badge pill (radius = badgeHeight / 2) clears the 12dp navShape tab top-right arc.
            val tabRadiusDp = navRadiusDp
            val badgeRadiusDp = badgeBounds.height.value / 2f
            val badgeArcCenterX = (badgeBounds.right.value - tabBounds.left.value) - badgeRadiusDp
            val badgeArcCenterY = (badgeBounds.top.value - tabBounds.top.value) + badgeRadiusDp
            val cornerCenterX = tabBounds.width.value - tabRadiusDp
            val cornerCenterY = tabRadiusDp
            if (badgeArcCenterX > cornerCenterX - badgeRadiusDp && badgeArcCenterY < cornerCenterY + badgeRadiusDp) {
                val badgeArcReach = hypot(
                    (badgeArcCenterX - cornerCenterX).coerceAtLeast(0f),
                    (cornerCenterY - badgeArcCenterY).coerceAtLeast(0f),
                ) + badgeRadiusDp
                assertTrue(
                    "Badge pill on ${dest.testTagKey} (reach=${"%.2f".format(badgeArcReach)}dp) " +
                        "must stay within ${"%.2f".format(tabRadiusDp)}dp navShape corner arc",
                    badgeArcReach <= tabRadiusDp + 0.5f,
                )
            }
        }

        // Verify 8dp outer margins, 6dp horizontal inner padding, and that the snapped
        // last 12dp tab clears the outer 18dp top-rounded dock corner.
        val lastTab = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.COMPACT_ITEMS.last().testTagKey}")
            .getUnclippedBoundsInRoot()
        val outerStartMarginDp = dockBounds.left.value
        val outerEndMarginDp = viewportWidth.value - dockBounds.right.value
        val endInsetDp = dockBounds.right.value - lastTab.right.value
        val topInsetDp = lastTab.top.value - dockBounds.top.value
        val expectedInnerPadding = 6.dp
        assertEquals(
            "Outer start margin must match 8.dp",
            8f,
            outerStartMarginDp,
            0.75f,
        )
        assertEquals(
            "Outer end margin must match 8.dp",
            8f,
            outerEndMarginDp,
            0.75f,
        )
        assertTrue(
            "Inner end bar padding (${endInsetDp}dp) must meet 6.dp horizontal padding ($expectedInnerPadding)",
            endInsetDp >= expectedInnerPadding.value - 0.5f,
        )
        val lastCornerReach = hypot(
            (dockTopCornerRadiusDp - (endInsetDp + navRadiusDp)).coerceAtLeast(0f),
            (dockTopCornerRadiusDp - (topInsetDp + navRadiusDp)).coerceAtLeast(0f),
        ) + navRadiusDp
        assertTrue(
            "Last tab 12dp corner reach (${"%.2f".format(lastCornerReach)}dp) must clear outer 18dp top corner (${"%.2f".format(dockTopCornerRadiusDp)}dp)",
            lastCornerReach <= dockTopCornerRadiusDp + 0.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun compactDockAt360dpWithFittingLabelsStaysNonScrollableWith52dpTargets() {
        val viewportWidth = 360.dp
        val viewportHeight = 800.dp
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, polishedPack)
        val fittingSixItems = listOf(
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.MAP,
            NavDestination.WORLD,
            NavDestination.GROUPS,
            NavDestination.MORE,
        )
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.MORE,
                                compactItems = fittingSixItems,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        assertEquals("Outer start margin at 360dp must match 8.dp", 8f, dockBounds.left.value, 0.75f)
        assertEquals("Outer end margin at 360dp must match 8.dp", 8f, (viewportWidth - dockBounds.right).value, 0.75f)
        assertEquals("Outer bottom margin at 360dp must match 0.dp", viewportHeight.value, dockBounds.bottom.value, 0.75f)

        // 360dp viewport -> 344dp dock width (2x8dp margins); 2x6dp horizontal padding + 5x4dp gaps
        // leaves 312dp / 6 = 52dp (>= 48dp), so PolishedGlassShell stays non-scrollable at 360dp 1.0x.
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()
        val scrollableNodes = composeRule.onAllNodes(
            matcher = hasAnyAncestor(hasTestTag("shell_polished_dock")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected shell_polished_dock to stay non-scrollable at 360dp 1.0x with 52dp equal slots",
            scrollableNodes.isEmpty(),
        )

        val firstTab = composeRule
            .onNodeWithTag("nav_tab_${fittingSixItems.first().testTagKey}")
            .getUnclippedBoundsInRoot()
        val lastTab = composeRule
            .onNodeWithTag("nav_tab_${fittingSixItems.last().testTagKey}")
            .getUnclippedBoundsInRoot()
        assertEquals(
            "First tab left inset must match 6.dp horizontal padding",
            6f,
            (firstTab.left - dockBounds.left).value,
            0.75f,
        )
        assertEquals(
            "Last tab right inset must match 6.dp horizontal padding",
            6f,
            (dockBounds.right - lastTab.right).value,
            0.75f,
        )

        for (dest in fittingSixItems) {
            val tabBounds = composeRule
                .onNodeWithTag("nav_tab_${dest.testTagKey}")
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} width (${tabBounds.width}) must meet 48.dp touch target",
                tabBounds.width.value >= 48f - 0.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} height (${tabBounds.height}) must meet 48.dp touch target",
                tabBounds.height.value >= 48f - 0.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} vertical bounds ($tabBounds) must stay inside outer dock ($dockBounds)",
                tabBounds.top.value >= dockBounds.top.value - 0.5f &&
                    tabBounds.bottom.value <= dockBounds.bottom.value + 0.5f,
            )
        }

        // Verify the active tab draws the canonical 2dp bottom accent bar using the contrast-calibrated
        // rule color and the bottom-anchored dock omits a bottom border stroke.
        val extra = buildLinkpointExtraColors(palette, polishedPack)
        val look = LookResolver.resolve(polishedPack, scheme, extra, palette.effects)
        val expectedRuleColor = resolvePolishedDockActiveTabRuleColor(scheme, look)
        val activeTabBitmap = captureNodeBitmap(rootView, "nav_tab_${NavDestination.MORE.testTagKey}")
        val accentPixel = Color(
            activeTabBitmap.getPixel(
                (activeTabBitmap.width / 2).coerceIn(0, activeTabBitmap.width - 1),
                (activeTabBitmap.height - 1).coerceAtLeast(0),
            ),
        )
        assertTrue(
            "Active tab bottom center pixel ($accentPixel) must match calibrated rule color ($expectedRuleColor)",
            colorDistance(accentPixel, expectedRuleColor) <= 0.08f,
        )
        val dockBitmap = captureNodeBitmap(rootView, "shell_polished_dock")
        val dockBottomCenterPixel = Color(
            dockBitmap.getPixel(
                (dockBitmap.width / 2).coerceIn(0, dockBitmap.width - 1),
                (dockBitmap.height - 1).coerceAtLeast(0),
            ),
        )
        assertTrue(
            "Dock bottom edge pixel ($dockBottomCenterPixel) must match surfaceContainerHigh " +
                "(${scheme.surfaceContainerHigh}) with no bottom border stroke",
            colorDistance(dockBottomCenterPixel, scheme.surfaceContainerHigh) <= 0.08f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun compactDockActiveTabAccentRuleCalibratesContrastOnRetroOs() {
        val viewportWidth = 360.dp
        val viewportHeight = 800.dp
        val palette = Palettes.byKey("retro_os")
        val scheme = buildLinkpointColorScheme(palette, polishedPack)
        val extra = buildLinkpointExtraColors(palette, polishedPack)
        val look = LookResolver.resolve(polishedPack, scheme, extra, palette.effects)
        val expectedRuleColor = resolvePolishedDockActiveTabRuleColor(scheme, look)
        val container = scheme.opaqueContainerColors(ContainerTone.PRIMARY).container
        val fittingSixItems = listOf(
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.MAP,
            NavDestination.WORLD,
            NavDestination.GROUPS,
            NavDestination.MORE,
        )
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.MORE,
                                compactItems = fittingSixItems,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val activeTabBitmap = captureNodeBitmap(rootView, "nav_tab_${NavDestination.MORE.testTagKey}")
        val accentPixel = Color(
            activeTabBitmap.getPixel(
                (activeTabBitmap.width / 2).coerceIn(0, activeTabBitmap.width - 1),
                (activeTabBitmap.height - 1).coerceAtLeast(0),
            ),
        )
        assertTrue(
            "retro_os active tab bottom center pixel ($accentPixel) must match calibrated rule color ($expectedRuleColor)",
            colorDistance(accentPixel, expectedRuleColor) <= 0.08f,
        )
        val renderedContrast = ColorContrast.contrastRatio(accentPixel, container)
        assertTrue(
            "retro_os active tab bottom rule pixel contrast (${"%.2f".format(renderedContrast)}:1) must be >= 3.0:1",
            renderedContrast >= ColorContrast.WCAG_AA_CHROME - 0.05,
        )
    }

    @Test
    fun compactDockAt390dpWithFittingLabelsStaysNonScrollableAndClearsEndcaps() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp")
        RuntimeEnvironment.setFontScale(1.0f)
        val viewportWidth = 390.dp
        val viewportHeight = 844.dp
        val fittingSixItems = NavDestination.resolveCompactItems(groupsReplacedSlot = NavDestination.INVENTORY)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.MORE,
                            compactItems = fittingSixItems,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val expectedClearance = 6.dp
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()
        val scrollableNodes = composeRule.onAllNodes(
            matcher = hasAnyAncestor(hasTestTag("shell_polished_dock")) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected shell_polished_dock to stay non-scrollable at 390dp 1.0x when all six labels fit",
            scrollableNodes.isEmpty(),
        )

        val firstTab = composeRule.onNodeWithTag("nav_tab_${fittingSixItems.first().testTagKey}").getUnclippedBoundsInRoot()
        val lastTab = composeRule.onNodeWithTag("nav_tab_${fittingSixItems.last().testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "First tab left (${firstTab.left}) must clear left capsule endcap (${dockBounds.left} + $expectedClearance)",
            firstTab.left - dockBounds.left >= expectedClearance - 0.5.dp,
        )
        assertTrue(
            "Last tab right (${lastTab.right}) must clear right capsule endcap (${dockBounds.right} - $expectedClearance)",
            dockBounds.right - lastTab.right >= expectedClearance - 0.5.dp,
        )

        for (dest in fittingSixItems) {
            val tabBounds = composeRule
                .onNodeWithTag("nav_tab_${dest.testTagKey}")
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} width (${tabBounds.width}) must meet 48.dp touch target",
                tabBounds.width.value >= 48f - 0.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} height (${tabBounds.height}) must meet 48.dp touch target",
                tabBounds.height.value >= 48f - 0.5f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp", fontScale = 1.0f)
    fun compactDockAt320dpKeepsBadgesAndTouchTargetsInsideConcentricCapsules() {
        val viewportWidth = 320.dp
        val viewportHeight = 533.dp
        val allBadges = NavDestination.COMPACT_ITEMS.mapIndexed { index, dest ->
            dest to when (index) {
                0 -> 1
                1 -> 12
                2 -> 99
                else -> 120
            }
        }.toMap()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.WORLD,
                            destinationBadges = allBadges,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        assertEquals(
            "Outer start margin on 320dp viewport must match 8.dp",
            8f,
            dockBounds.left.value,
            0.75f,
        )
        assertEquals(
            "Outer end margin on 320dp viewport must match 8.dp",
            8f,
            viewportWidth.value - dockBounds.right.value,
            0.75f,
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule
                .onNodeWithTag("nav_tab_${dest.testTagKey}")
                .getUnclippedBoundsInRoot()
            val badgeBounds = composeRule
                .onNodeWithTag("nav_tab_badge_${dest.testTagKey}", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "320dp tab ${dest.testTagKey} width (${tabBounds.width}) must meet 48.dp touch target",
                tabBounds.width.value >= 48f - 0.5f,
            )
            assertTrue(
                "320dp tab ${dest.testTagKey} height (${tabBounds.height}) must meet 48.dp touch target",
                tabBounds.height.value >= 48f - 0.5f,
            )
            assertTrue(
                "320dp badge on ${dest.testTagKey} ($badgeBounds) must sit inside its tab bounds ($tabBounds)",
                badgeBounds.left.value >= tabBounds.left.value - 0.5f &&
                    badgeBounds.right.value <= tabBounds.right.value + 0.5f &&
                    badgeBounds.top.value >= tabBounds.top.value - 0.5f &&
                    badgeBounds.bottom.value <= tabBounds.bottom.value + 0.5f,
            )

            val tabRadiusDp = polishedPack.navIndicatorRadius.topStart.value
            val badgeRadiusDp = badgeBounds.height.value / 2f
            val badgeArcCenterX = (badgeBounds.right.value - tabBounds.left.value) - badgeRadiusDp
            val badgeArcCenterY = (badgeBounds.top.value - tabBounds.top.value) + badgeRadiusDp
            val cornerCenterX = tabBounds.width.value - tabRadiusDp
            val cornerCenterY = tabRadiusDp
            if (badgeArcCenterX > cornerCenterX - badgeRadiusDp && badgeArcCenterY < cornerCenterY + badgeRadiusDp) {
                val badgeArcReach = hypot(
                    (badgeArcCenterX - cornerCenterX).coerceAtLeast(0f),
                    (cornerCenterY - badgeArcCenterY).coerceAtLeast(0f),
                ) + badgeRadiusDp
                assertTrue(
                    "320dp badge pill on ${dest.testTagKey} (reach=${"%.2f".format(badgeArcReach)}dp) " +
                        "must stay within ${"%.2f".format(tabRadiusDp)}dp navShape corner arc",
                    badgeArcReach <= tabRadiusDp + 0.5f,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactDockAtLargeFontScaleShowsMatchedSurfaceContainerHighOverflowFade() {
        RuntimeEnvironment.setFontScale(1.5f)
        val viewportWidth = 360.dp
        val viewportHeight = 800.dp
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, polishedPack)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.CHAT,
                                destinationBadges = mapOf(NavDestination.CHAT to 7),
                                compactItems = listOf(
                                    NavDestination.CHAT,
                                    NavDestination.FRIENDS,
                                    NavDestination.MAP,
                                    NavDestination.WORLD,
                                    NavDestination.INVENTORY,
                                    NavDestination.MORE,
                                ),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val overflowEndNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
        val _ = overflowEndNode.assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()

        val overflowEndBounds = overflowEndNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Overflow end fade ($overflowEndBounds) must sit inside outer dock bounds ($dockBounds)",
            overflowEndBounds.left.value >= dockBounds.left.value - 0.5f &&
                overflowEndBounds.right.value <= dockBounds.right.value + 0.5f &&
                overflowEndBounds.top.value >= dockBounds.top.value - 0.5f &&
                overflowEndBounds.bottom.value <= dockBounds.bottom.value + 0.5f,
        )

        val expectedClearance = 6.dp
        val endChevronNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end_chevron")
        val _ = endChevronNode.assertIsDisplayed()
        val endChevronBounds = endChevronNode.getUnclippedBoundsInRoot()
        val endChevronInsetDp = dockBounds.right.value - endChevronBounds.right.value
        assertTrue(
            "End overflow chevron must honor 6.dp dock inset (inset=${endChevronInsetDp}dp, expected>=$expectedClearance)",
            endChevronInsetDp >= expectedClearance.value - 0.5f &&
                endChevronBounds.left.value >= dockBounds.left.value - 0.5f &&
                endChevronBounds.right.value <= dockBounds.right.value + 0.5f &&
                endChevronBounds.top.value >= dockBounds.top.value - 0.5f &&
                endChevronBounds.bottom.value <= dockBounds.bottom.value + 0.5f,
        )

        // Verify touch targets are preserved in scrollable mode.
        val chatTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "Scrollable tab width (${chatTab.width}) must meet 48.dp minimum",
            chatTab.width.value >= 48f - 0.5f,
        )
        assertTrue(
            "Scrollable tab height (${chatTab.height}) must meet 48.dp minimum",
            chatTab.height.value >= 48f - 0.5f,
        )

        // Sample inside the outer 999dp capsule end cap above the centered 16dp chevron and verify
        // the 26dp end fade blends with cs.surfaceContainerHigh rather than cs.surface.
        val fadeBitmap = captureNodeBitmap(rootView, "adaptive_nav_overflow_end")
        val sampleX = (fadeBitmap.width * 0.72f).roundToInt().coerceIn(0, fadeBitmap.width - 1)
        val sampleY = (fadeBitmap.height * 0.25f).roundToInt().coerceIn(0, fadeBitmap.height - 1)
        val sampledArgb = fadeBitmap.getPixel(sampleX, sampleY)
        val sampledColor = Color(sampledArgb)
        val distToContainerHigh = colorDistance(sampledColor, scheme.surfaceContainerHigh)
        val distToSurface = colorDistance(sampledColor, scheme.surface)
        assertTrue(
            "End overflow fade edge pixel ($sampledColor) should match surfaceContainerHigh " +
                "(${scheme.surfaceContainerHigh}, dist=$distToContainerHigh) closer than surface " +
                "(${scheme.surface}, dist=$distToSurface)",
            distToContainerHigh <= 0.08f && distToContainerHigh <= distToSurface,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactDockAtLargeFontScaleWithGlassEnabledUsesFrostedMaskAndInsetsChevron() {
        RuntimeEnvironment.setFontScale(1.5f)
        val viewportWidth = 360.dp
        val viewportHeight = 800.dp
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, polishedPack)
        val vividBackdrop = Color(0xFF00E5FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.CHAT,
                                destinationBadges = mapOf(NavDestination.CHAT to 7),
                                compactItems = listOf(
                                    NavDestination.CHAT,
                                    NavDestination.FRIENDS,
                                    NavDestination.MAP,
                                    NavDestination.WORLD,
                                    NavDestination.INVENTORY,
                                    NavDestination.MORE,
                                ),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().background(vividBackdrop))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val overflowEndNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
        val _ = overflowEndNode.assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()

        val overflowEndBounds = overflowEndNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Frosted overflow end overlay ($overflowEndBounds) must sit inside outer dock bounds ($dockBounds)",
            overflowEndBounds.left.value >= dockBounds.left.value - 0.5f &&
                overflowEndBounds.right.value <= dockBounds.right.value + 0.5f &&
                overflowEndBounds.top.value >= dockBounds.top.value - 0.5f &&
                overflowEndBounds.bottom.value <= dockBounds.bottom.value + 0.5f,
        )

        val expectedClearance = 6.dp
        val endChevronNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end_chevron")
        val _ = endChevronNode.assertIsDisplayed()
        val endChevronBounds = endChevronNode.getUnclippedBoundsInRoot()
        val endChevronInsetDp = dockBounds.right.value - endChevronBounds.right.value
        assertTrue(
            "Frosted end overflow chevron ($endChevronBounds) must honor 6.dp dock inset (inset=${endChevronInsetDp}dp, expected>=$expectedClearance)",
            endChevronInsetDp >= expectedClearance.value - 0.5f &&
                endChevronBounds.left.value >= dockBounds.left.value - 0.5f &&
                endChevronBounds.right.value <= dockBounds.right.value + 0.5f &&
                endChevronBounds.top.value >= dockBounds.top.value - 0.5f &&
                endChevronBounds.bottom.value <= dockBounds.bottom.value + 0.5f,
        )

        val chatTab = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "Frosted scrollable tab width (${chatTab.width}) must meet 48.dp minimum",
            chatTab.width.value >= 48f - 0.5f,
        )
        assertTrue(
            "Frosted scrollable tab height (${chatTab.height}) must meet 48.dp minimum",
            chatTab.height.value >= 48f - 0.5f,
        )

        // In frosted mode with LocalGlassEffectsEnabled = true, AdaptiveNavBarOverflowOverlay must
        // not paint an opaque surfaceContainerHigh slab over the translucent glass pill.
        val fadeBitmap = captureNodeBitmap(rootView, "adaptive_nav_overflow_end")
        val sampleX = (fadeBitmap.width * 0.72f).roundToInt().coerceIn(0, fadeBitmap.width - 1)
        val sampleY = (fadeBitmap.height * 0.25f).roundToInt().coerceIn(0, fadeBitmap.height - 1)
        val sampledColor = Color(fadeBitmap.getPixel(sampleX, sampleY))
        val distToContainerHigh = colorDistance(sampledColor, scheme.surfaceContainerHigh)
        assertTrue(
            "Frosted overflow end pixel ($sampledColor) must not be an opaque surfaceContainerHigh slab " +
                "(${scheme.surfaceContainerHigh}, dist=$distToContainerHigh)",
            distToContainerHigh > 0.20f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactDockAtLargeFontScaleInRtlMirrorsFrostedMaskAndChevronInset() {
        RuntimeEnvironment.setFontScale(1.5f)
        val viewportWidth = 360.dp
        val viewportHeight = 800.dp
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, polishedPack)
        val vividBackdrop = Color(0xFF00E5FF)
        var selected by mutableStateOf(NavDestination.COMPACT_ITEMS.first())
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = polishedPack) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    LocalGlassEffectsEnabled provides true,
                ) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = selected,
                                compactItems = listOf(
                                    NavDestination.CHAT,
                                    NavDestination.FRIENDS,
                                    NavDestination.MAP,
                                    NavDestination.WORLD,
                                    NavDestination.INVENTORY,
                                    NavDestination.MORE,
                                ),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().background(vividBackdrop))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val overflowEndNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
        val _ = overflowEndNode.assertIsDisplayed()
        val overflowEndBounds = overflowEndNode.getUnclippedBoundsInRoot()
        assertTrue(
            "RTL overflow end overlay ($overflowEndBounds) must align to physical left edge of dock ($dockBounds)",
            abs(overflowEndBounds.left.value - dockBounds.left.value) <= 1.5f,
        )

        val expectedClearance = 6.dp
        val endChevronNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end_chevron")
        val _ = endChevronNode.assertIsDisplayed()
        val endChevronBounds = endChevronNode.getUnclippedBoundsInRoot()
        val endChevronInsetDp = endChevronBounds.left.value - dockBounds.left.value
        assertTrue(
            "RTL end overflow chevron ($endChevronBounds) must honor 6.dp dock inset (inset=${endChevronInsetDp}dp, expected>=$expectedClearance)",
            endChevronInsetDp >= expectedClearance.value - 0.5f &&
                endChevronBounds.left.value >= dockBounds.left.value - 0.5f &&
                endChevronBounds.right.value <= dockBounds.right.value + 0.5f,
        )

        val fadeBitmap = captureNodeBitmap(rootView, "adaptive_nav_overflow_end")
        val sampleX = (fadeBitmap.width * 0.28f).roundToInt().coerceIn(0, fadeBitmap.width - 1)
        val sampleY = (fadeBitmap.height * 0.25f).roundToInt().coerceIn(0, fadeBitmap.height - 1)
        val sampledColor = Color(fadeBitmap.getPixel(sampleX, sampleY))
        val distToContainerHigh = colorDistance(sampledColor, scheme.surfaceContainerHigh)
        assertTrue(
            "RTL frosted overflow end pixel ($sampledColor) must not be an opaque surfaceContainerHigh slab " +
                "(${scheme.surfaceContainerHigh}, dist=$distToContainerHigh)",
            distToContainerHigh > 0.20f,
        )

        // Scroll to the last tab so start overflow appears on the physical right edge in RTL.
        composeRule.runOnUiThread {
            selected = NavDestination.COMPACT_ITEMS.last()
        }
        composeRule.waitForIdle()

        val overflowStartNode = composeRule.onNodeWithTag("adaptive_nav_overflow_start")
        val _ = overflowStartNode.assertIsDisplayed()
        val overflowStartBounds = overflowStartNode.getUnclippedBoundsInRoot()
        assertTrue(
            "RTL overflow start overlay ($overflowStartBounds) must align to physical right edge of dock ($dockBounds)",
            abs(overflowStartBounds.right.value - dockBounds.right.value) <= 1.5f,
        )

        val startChevronNode = composeRule.onNodeWithTag("adaptive_nav_overflow_start_chevron")
        val _ = startChevronNode.assertIsDisplayed()
        val startChevronBounds = startChevronNode.getUnclippedBoundsInRoot()
        val startChevronInsetDp = dockBounds.right.value - startChevronBounds.right.value
        assertTrue(
            "RTL start overflow chevron ($startChevronBounds) must clear 999dp capsule edge (inset=${startChevronInsetDp}dp, expected>=$expectedClearance)",
            startChevronInsetDp >= expectedClearance.value - 0.5f &&
                startChevronBounds.left.value >= dockBounds.left.value - 0.5f &&
                startChevronBounds.right.value <= dockBounds.right.value + 0.5f,
        )
    }

    @Test
    fun compactNonZeroNavBottomConsumesBottomSafeAreaWithoutDoubleCountingAndPreservesEndCutout() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(
                    Modifier
                        .size(width = viewportWidth, height = viewportHeight)
                        .testTag("polished_root_viewport"),
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.MAP,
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
                                    .testTag("polished_safe_drawing_probe"),
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(PaddingValues(12.dp).withShellOverlayBottom())
                                    .safeBottomBarPadding()
                                    .height(48.dp)
                                    .fillMaxWidth()
                                    .testTag("polished_map_controls_probe"),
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
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val navBottomDp = 48f
        val cutoutRightDp = 20f

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("polished_root_viewport").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val safeDrawingBounds = composeRule.onNodeWithTag("polished_safe_drawing_probe").getUnclippedBoundsInRoot()
        val mapControlsBounds = composeRule.onNodeWithTag("polished_map_controls_probe").getUnclippedBoundsInRoot()
        val teleportButtonBounds = composeRule.onNodeWithTag("map_teleport_button").getUnclippedBoundsInRoot()

        val bottomOverlayDp = measuredInsets.calculateBottomPadding().value
        assertTrue(
            "Bottom overlay inset ($bottomOverlayDp) must include navBottom ($navBottomDp)",
            bottomOverlayDp > navBottomDp,
        )
        assertEquals(
            "WindowInsets.safeDrawing + LocalShellOverlayInsets must align directly above floating dock without double-counting navBottom",
            rootBounds.bottom.value - bottomOverlayDp,
            safeDrawingBounds.bottom.value,
            1.5f,
        )
        assertEquals(
            "Floating map controls combining withShellOverlayBottom() and safeBottomBarPadding() must sit flush above dock + 12dp gap",
            rootBounds.bottom.value - bottomOverlayDp - 12f,
            mapControlsBounds.bottom.value,
            1.5f,
        )
        assertEquals(
            "MapPortraitActionFooter button must sit directly above floating dock + 8dp row padding without extra 48dp navBottom gap",
            rootBounds.bottom.value - bottomOverlayDp - 8f,
            teleportButtonBounds.bottom.value,
            1.5f,
        )
        assertTrue(
            "Map teleport button (${teleportButtonBounds.bottom}) must clear floating dock top (${dockBounds.top})",
            teleportButtonBounds.bottom.value <= dockBounds.top.value + 1.5f,
        )
        assertEquals(
            "Polished dock bottom must sit flush with root viewport bottom when navBottom is non-zero",
            rootBounds.bottom.value,
            dockBounds.bottom.value,
            1.5f,
        )
        assertEquals(
            "Polished dock start edge must preserve 8dp outer margin",
            rootBounds.left.value + 8f,
            dockBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Polished dock right edge must clear right-edge display cutout plus 8dp outer margin",
            rootBounds.right.value - cutoutRightDp - 8f,
            dockBounds.right.value,
            1.5f,
        )
        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} bottom (${tabBounds.bottom}) must stay above ${navBottomDp}dp navBottom inset",
                tabBounds.bottom.value <= rootBounds.bottom.value - navBottomDp + 1.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} height (${tabBounds.height}) must remain >= 48dp",
                tabBounds.height.value >= 48f - 0.5f,
            )
        }
        assertEquals(
            "Right-edge display cutout must remain applied on destination content",
            rootBounds.right.value - cutoutRightDp,
            safeDrawingBounds.right.value,
            1.5f,
        )
    }

    @Test
    fun bookPosturePolishedDockExtendsBehindNavBarAndOmitsTrailingCutoutInset() {
        RuntimeEnvironment.setQualifiers("w640dp-h600dp-land")
        val viewportWidth = 640.dp
        val viewportHeight = 600.dp
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidth.value / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidth.value / 2f + hingeHalfWidthDp
        val navBottomDp = 48f
        val cutoutLeftDp = 20f
        val cutoutRightDp = 20f
        lateinit var hostView: View
        var directionState by mutableStateOf(LayoutDirection.Ltr)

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
                    bottom = with(density) { viewportHeight.roundToPx() },
                ),
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides directionState,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(
                        modifier = Modifier
                            .size(width = viewportWidth, height = viewportHeight)
                            .testTag("polished_book_root_viewport"),
                    ) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = false,
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.WORLD,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density

        for (layoutDirection in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            directionState = layoutDirection
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    navBottom = (navBottomDp * density).toInt(),
                    cutoutLeft = if (layoutDirection == LayoutDirection.Rtl) (cutoutLeftDp * density).toInt() else 0,
                    cutoutRight = if (layoutDirection == LayoutDirection.Ltr) (cutoutRightDp * density).toInt() else 0,
                )
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onNodeWithTag("polished_book_root_viewport").getUnclippedBoundsInRoot()
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()

            assertEquals(
                "BOOK ($layoutDirection) Polished dock bottom must sit flush with viewport bottom when navBottom=$navBottomDp",
                rootBounds.bottom.value,
                dockBounds.bottom.value,
                1.5f,
            )
            if (layoutDirection == LayoutDirection.Ltr) {
                assertEquals(
                    "LTR BOOK Polished dock left must preserve 8dp outer margin",
                    rootBounds.left.value + 8f,
                    dockBounds.left.value,
                    1.5f,
                )
                assertEquals(
                    "LTR BOOK Polished dock right must clamp to leading pane ($hingeLeftDp) - 8dp margin without trailing cutout inset",
                    hingeLeftDp - 8f,
                    dockBounds.right.value,
                    1.5f,
                )
            } else {
                assertEquals(
                    "RTL BOOK Polished dock right must preserve 8dp outer margin",
                    rootBounds.right.value - 8f,
                    dockBounds.right.value,
                    1.5f,
                )
                assertEquals(
                    "RTL BOOK Polished dock left must clamp to leading pane ($hingeRightDp) + 8dp margin without trailing cutout inset",
                    hingeRightDp + 8f,
                    dockBounds.left.value,
                    1.5f,
                )
            }
            for (dest in NavDestination.COMPACT_ITEMS) {
                val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "BOOK ($layoutDirection) tab ${dest.testTagKey} bottom (${tabBounds.bottom}) must stay above ${navBottomDp}dp navBottom",
                    tabBounds.bottom.value <= rootBounds.bottom.value - navBottomDp + 1.5f,
                )
                assertTrue(
                    "BOOK ($layoutDirection) tab ${dest.testTagKey} height (${tabBounds.height}) must remain >= 48dp",
                    tabBounds.height.value >= 48f - 0.5f,
                )
            }
        }
    }

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    private fun colorDistance(a: Color, b: Color): Float = abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)
}
