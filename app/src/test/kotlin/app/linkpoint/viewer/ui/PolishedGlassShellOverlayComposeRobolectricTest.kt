package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupAccountingState
import app.linkpoint.core.model.GroupAccountingSubView
import app.linkpoint.core.model.GroupContributionResult
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.DocumentAudioDocument
import app.linkpoint.viewer.audio.DocumentAudioSourceKind
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceBorder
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

        // Verify the active tab draws the canonical 2dp bottom accent bar in cs.primary and
        // the bottom-anchored dock omits a bottom border stroke.
        val activeTabBitmap = captureNodeBitmap(rootView, "nav_tab_${NavDestination.MORE.testTagKey}")
        val accentPixel = Color(
            activeTabBitmap.getPixel(
                (activeTabBitmap.width / 2).coerceIn(0, activeTabBitmap.width - 1),
                (activeTabBitmap.height - 1).coerceAtLeast(0),
            ),
        )
        assertTrue(
            "Active tab bottom center pixel ($accentPixel) must match cs.primary (${scheme.primary})",
            colorDistance(accentPixel, scheme.primary) <= 0.08f,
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

    @Test
    fun scrollableContentClearsFloatingDockWhenNavBottomIsNonZero() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        lateinit var hostView: View
        lateinit var listState: LazyListState

        composeRule.setContent {
            hostView = LocalView.current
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
                                        .testTag("polished_nav_list_item_$idx"),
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

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            listState.requestScrollToItem(24)
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val lastItemBounds = composeRule.onNodeWithTag("polished_nav_list_item_24").getUnclippedBoundsInRoot()
        assertTrue(
            "Last list item bottom (${lastItemBounds.bottom}) must clear floating dock top (${dockBounds.top}) with navBottom=48dp",
            lastItemBounds.bottom.value <= dockBounds.top.value + 1.5f,
        )
    }

    @Test
    fun wideAndCompactHeightStartRailConsumeStartCutoutWhilePreservingEndCutoutAndNavBottom() {
        lateinit var hostView: View
        var isWide by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            val viewportWidth = if (isWide) 800.dp else 640.dp
            val viewportHeight = if (isCompactHeight) 360.dp else 600.dp
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(
                    Modifier
                        .size(width = viewportWidth, height = viewportHeight)
                        .testTag("polished_wide_viewport"),
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                        ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("polished_wide_content_body"),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .windowInsetsPadding(WindowInsets.safeDrawing)
                                    .testTag("polished_wide_safe_probe"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val cutoutLeftDp = 32f
        val cutoutRightDp = 20f
        val navBottomDp = 48f

        // Measure baseline top-bar title offset from rail right edge without start cutout.
        val baselineRailBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
        val baselineTitleBounds = composeRule.onNodeWithText("Welcome Island").getUnclippedBoundsInRoot()
        val baselineTitleOffsetFromRail = baselineTitleBounds.left.value - baselineRailBounds.right.value

        // Dispatch 32dp start cutout, 20dp end cutout, and 48dp nav bar in wide mode.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutLeft = (cutoutLeftDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val wideViewportBounds = composeRule.onNodeWithTag("polished_wide_viewport").getUnclippedBoundsInRoot()
        val wideRailBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
        val wideTitleBounds = composeRule.onNodeWithText("Welcome Island").getUnclippedBoundsInRoot()
        val wideBodyBounds = composeRule.onNodeWithTag("polished_wide_content_body").getUnclippedBoundsInRoot()
        val wideSafeProbeBounds = composeRule.onNodeWithTag("polished_wide_safe_probe").getUnclippedBoundsInRoot()

        val wideTitleOffsetFromRail = wideTitleBounds.left.value - wideRailBounds.right.value
        assertEquals(
            "Top bar title must not receive a duplicate 32dp start cutout gutter beside wide rail",
            baselineTitleOffsetFromRail,
            wideTitleOffsetFromRail,
            1.5f,
        )
        assertTrue(
            "Wide content body (${wideBodyBounds.left}) must start flush beside rail divider (${wideRailBounds.right}) without extra 32dp cutout",
            wideBodyBounds.left.value - wideRailBounds.right.value <= 4f,
        )
        assertEquals(
            "Child applying WindowInsets.safeDrawing inside wide mode must not re-apply start cutout",
            wideBodyBounds.left.value,
            wideSafeProbeBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Wide mode must still respect right-edge display cutout",
            wideViewportBounds.right.value - cutoutRightDp,
            wideSafeProbeBounds.right.value,
            1.5f,
        )
        assertEquals(
            "Wide mode must still respect bottom navigation bar inset",
            wideViewportBounds.bottom.value - navBottomDp,
            wideSafeProbeBounds.bottom.value,
            1.5f,
        )

        // Compact-height mode (640x360dp, useStartRail == true) must also consume start cutout.
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = true
        }
        composeRule.waitForIdle()

        val compactHeightViewportBounds = composeRule.onNodeWithTag("polished_wide_viewport").getUnclippedBoundsInRoot()
        val compactHeightRailBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
        val compactHeightBodyBounds = composeRule.onNodeWithTag("polished_wide_content_body").getUnclippedBoundsInRoot()
        val compactHeightSafeProbeBounds = composeRule.onNodeWithTag("polished_wide_safe_probe").getUnclippedBoundsInRoot()

        assertTrue(
            "Compact-height content body (${compactHeightBodyBounds.left}) must start flush beside rail divider (${compactHeightRailBounds.right})",
            compactHeightBodyBounds.left.value - compactHeightRailBounds.right.value <= 4f,
        )
        assertEquals(
            "Compact-height child applying WindowInsets.safeDrawing must not re-apply start cutout",
            compactHeightBodyBounds.left.value,
            compactHeightSafeProbeBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Compact-height mode must still respect right-edge display cutout",
            compactHeightViewportBounds.right.value - cutoutRightDp,
            compactHeightSafeProbeBounds.right.value,
            1.5f,
        )
    }

    @Test
    fun compactImeLiftsContentAboveKeyboardAndPreservesEndCutout() {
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
                        .testTag("polished_ime_viewport"),
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(viewportWidthDp = viewportWidth),
                    ) {
                        measuredInsets = LocalShellOverlayInsets.current
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .testTag("polished_ime_content_probe"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val navBottomDp = 48f
        val imeBottomDp = 260f
        val cutoutRightDp = 20f

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
                imeBottom = (imeBottomDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("polished_ime_viewport").getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("polished_ime_content_probe").getUnclippedBoundsInRoot()

        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        assertEquals(0.dp, measuredInsets.calculateBottomPadding())
        assertEquals(
            "Destination content must clear full IME height without double-counting navBottom",
            viewportBounds.bottom.value - imeBottomDp,
            contentBounds.bottom.value,
            1.5f,
        )
        assertEquals(
            "Destination content must still respect right-edge display cutout when IME is visible",
            viewportBounds.right.value - cutoutRightDp,
            contentBounds.right.value,
            1.5f,
        )
    }

    @Test
    fun polishedGlassShellLiftsMoreSubscreenHeaderAboveSubViewBarAndPopsRouteStack() {
        val host = testHost()
        var restoredDestination: NavDestination? = null
        var returnDest by mutableStateOf<NavDestination?>(NavDestination.WORLD)

        composeRule.setContent {
            var liftedHeader by remember { mutableStateOf<ShellSubscreenHeader?>(null) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalMoreSubscreenHeaderHost provides { header -> liftedHeader = header },
                ) {
                    Box(Modifier.size(width = 411.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                selected = NavDestination.MORE,
                                subscreenHeader = liftedHeader,
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                val activeMore by host.activeMoreSubscreen.collectAsStateWithLifecycle()
                                val subViewKey = resolveSubViewKey(
                                    destination = NavDestination.MORE,
                                    activeMoreSubscreen = activeMore,
                                    activeWorldToolName = null,
                                )
                                Box(Modifier.fillMaxWidth().testTag("test_subview_host_slot")) {
                                    SubViewBarHost(
                                        host = host,
                                        screenKey = subViewKey,
                                    )
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    MoreScreen(
                                        host = host,
                                        returnDestination = returnDest,
                                        onReturnToDestination = { restoredDestination = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate directly into Settings from More with returnDestination = WORLD.
        composeRule.runOnUiThread {
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()

        // Only one back button exists, inside the shell top bar above SubViewBarHost, with >= 48dp touch target.
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        val backNode = composeRule.onNodeWithTag("more_back_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val returnChipNode = composeRule.onNodeWithTag("more_return_tab_chip")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val subViewNode = composeRule.onNodeWithTag("test_subview_host_slot").assertIsDisplayed()

        val backBounds = backNode.getUnclippedBoundsInRoot()
        val returnChipBounds = returnChipNode.getUnclippedBoundsInRoot()
        val subViewBounds = subViewNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Lifted more_back_button bottom (${backBounds.bottom}) must sit above SubViewBarHost top (${subViewBounds.top})",
            backBounds.bottom <= subViewBounds.top + 1.dp,
        )
        assertTrue(
            "Lifted more_return_tab_chip bottom (${returnChipBounds.bottom}) must sit above SubViewBarHost top (${subViewBounds.top})",
            returnChipBounds.bottom <= subViewBounds.top + 1.dp,
        )
        val titleBounds = composeRule.onNodeWithText("Settings & appearance")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Lifted subscreen title bottom (${titleBounds.bottom}) must sit above SubViewBarHost top (${subViewBounds.top})",
            titleBounds.bottom <= subViewBounds.top + 1.dp,
        )

        // Tapping return chip pops MoreRouteStack and restores returnDestination.
        val _ = returnChipNode.performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, restoredDestination)
        composeRule.onNodeWithTag("more_back_button").assertDoesNotExist()
        composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()

        // Re-open Settings without a returnDestination and verify more_back_button returns to More hub.
        composeRule.runOnUiThread {
            returnDest = null
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_back_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()
    }

    @Test
    fun polishedGlassShellCompactHeightLiftsMoreHeaderIntoShellHeaderRow() {
        val host = testHost()

        composeRule.setContent {
            var liftedHeader by remember { mutableStateOf<ShellSubscreenHeader?>(null) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalMoreSubscreenHeaderHost provides { header -> liftedHeader = header },
                ) {
                    Box(Modifier.size(width = 411.dp, height = 420.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isCompactHeight = true,
                                selected = NavDestination.MORE,
                                subscreenHeader = liftedHeader,
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxWidth().testTag("compact_subview_slot")) {
                                    SubViewBarHost(
                                        host = host,
                                        screenKey = ScreenSubViewRegistry.SCREEN_SETTINGS,
                                    )
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    MoreScreen(
                                        host = host,
                                        returnDestination = NavDestination.WORLD,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.runOnUiThread {
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        val backBounds = composeRule.onNodeWithTag("more_back_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val subViewBounds = composeRule.onNodeWithTag("compact_subview_slot").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact-height ShellHeaderRow more_back_button (${backBounds.bottom}) must sit above SubViewBarHost (${subViewBounds.top})",
            backBounds.bottom <= subViewBounds.top + 1.dp,
        )
        val _ = composeRule.onNodeWithTag("more_return_tab_chip")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun polishedGlassShellWideCompactHeightRendersInlineMoreHeaderAndHandlesTransitions() {
        val host = testHost()
        var restoredDestination: NavDestination? = null
        var returnDest by mutableStateOf<NavDestination?>(NavDestination.WORLD)
        var isWide by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(true)
        var viewportWidth by mutableStateOf(800.dp)
        var viewportHeight by mutableStateOf(360.dp)

        // Policy contract: only wide compact-height disables shell hosting via mergeHeaderIntoRail.
        val wideCompactPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 800.dp,
            keypadActive = false,
        )
        assertTrue(wideCompactPolicy.mergeHeaderIntoRail)
        assertFalse(
            shouldHostMoreHeaderInShell(
                effectiveNavChrome = NavChrome.BOTTOM_DOCK,
                isDesktopShellActive = false,
                zenMode = false,
                compactPolicy = wideCompactPolicy,
            ),
        )
        val liftedPolicies = listOf(
            resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = false, windowWidthDp = 411.dp),
            resolveShellCompactHeightPolicy(isWide = true, isCompactHeight = false, windowWidthDp = 1024.dp),
            resolveShellCompactHeightPolicy(isWide = false, isCompactHeight = true, windowWidthDp = 411.dp),
        )
        for (policy in liftedPolicies) {
            assertFalse(policy.mergeHeaderIntoRail)
            assertTrue(
                shouldHostMoreHeaderInShell(
                    effectiveNavChrome = NavChrome.BOTTOM_DOCK,
                    isDesktopShellActive = false,
                    zenMode = false,
                    compactPolicy = policy,
                ),
            )
        }

        composeRule.setContent {
            var liftedHeader by remember { mutableStateOf<ShellSubscreenHeader?>(null) }
            val compactPolicy = resolveShellCompactHeightPolicy(
                isWide = isWide,
                isCompactHeight = isCompactHeight,
                windowWidthDp = viewportWidth,
                keypadActive = false,
            )
            val hostMoreHeaderInShell = shouldHostMoreHeaderInShell(
                effectiveNavChrome = NavChrome.BOTTOM_DOCK,
                isDesktopShellActive = false,
                zenMode = false,
                compactPolicy = compactPolicy,
            )
            val moreHeaderHostCallback: ((ShellSubscreenHeader?) -> Unit)? = remember(hostMoreHeaderInShell) {
                if (hostMoreHeaderInShell) {
                    { header -> liftedHeader = header }
                } else {
                    null
                }
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalMoreSubscreenHeaderHost provides moreHeaderHostCallback,
                ) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = isWide,
                                isCompactHeight = isCompactHeight,
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.MORE,
                                subscreenHeader = if (hostMoreHeaderInShell) liftedHeader else null,
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxWidth().testTag("wide_compact_subview_slot")) {
                                    SubViewBarHost(
                                        host = host,
                                        screenKey = ScreenSubViewRegistry.SCREEN_SETTINGS,
                                    )
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    MoreScreen(
                                        host = host,
                                        returnDestination = returnDest,
                                        onReturnToDestination = { restoredDestination = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Navigate directly into Settings with returnDestination = WORLD on wide compact-height (800dp x 360dp).
        composeRule.runOnUiThread {
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()

        // Rail merges the top bar, so MoreScreen renders exactly one inline back button, title, and return chip below SubViewBarHost.
        val _ = composeRule.onNodeWithTag("shell_polished_rail").assertIsDisplayed()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        val backNode = composeRule.onNodeWithTag("more_back_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val returnChipNode = composeRule.onNodeWithTag("more_return_tab_chip")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val titleNode = composeRule.onNodeWithText("Settings & appearance").assertIsDisplayed()
        val subViewBounds = composeRule.onNodeWithTag("wide_compact_subview_slot").getUnclippedBoundsInRoot()
        val backBounds = backNode.getUnclippedBoundsInRoot()
        val titleBounds = titleNode.getUnclippedBoundsInRoot()
        val returnChipBounds = returnChipNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Inline more_back_button top (${backBounds.top}) must sit below SubViewBarHost bottom (${subViewBounds.bottom})",
            backBounds.top >= subViewBounds.bottom - 1.dp,
        )
        assertTrue(
            "Inline title top (${titleBounds.top}) must sit below SubViewBarHost bottom (${subViewBounds.bottom})",
            titleBounds.top >= subViewBounds.bottom - 1.dp,
        )
        assertTrue(
            "Inline more_return_tab_chip top (${returnChipBounds.top}) must sit below SubViewBarHost bottom (${subViewBounds.bottom})",
            returnChipBounds.top >= subViewBounds.bottom - 1.dp,
        )

        // Transitioning to portrait lifts the header above SubViewBarHost without duplicating controls.
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = false
            viewportWidth = 411.dp
            viewportHeight = 700.dp
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        val portraitBackBounds = composeRule.onNodeWithTag("more_back_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val portraitSubViewBounds = composeRule.onNodeWithTag("wide_compact_subview_slot").getUnclippedBoundsInRoot()
        assertTrue(
            "Portrait lifted more_back_button bottom (${portraitBackBounds.bottom}) must sit above SubViewBarHost top (${portraitSubViewBounds.top})",
            portraitBackBounds.bottom <= portraitSubViewBounds.top + 1.dp,
        )

        // Transitioning back to wide compact-height restores the inline header with no duplicates.
        composeRule.runOnUiThread {
            isWide = true
            isCompactHeight = true
            viewportWidth = 800.dp
            viewportHeight = 360.dp
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)

        // Tapping more_return_tab_chip invokes onReturnToDestination and returns to the More hub.
        val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, restoredDestination)
        composeRule.onNodeWithTag("more_back_button").assertDoesNotExist()
        composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()

        // Re-open Settings without returnDestination and verify more_back_button pops MoreRouteStack to More hub.
        composeRule.runOnUiThread {
            returnDest = null
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_back_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("more_menu_list").assertIsDisplayed()
    }

    @Test
    fun moreHubSectionPaddingAndSpacingScaleBetweenComfortableAndCompactDensityPacks() {
        val host = testHost()
        val compactPack = LayoutPacks.ALL.first { it.densityProfile == app.linkpoint.viewer.theme.DensityProfile.COMPACT }
        var activePack by mutableStateOf(polishedPack)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                Box(Modifier.size(width = 411.dp, height = 800.dp)) {
                    MoreScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val comfortableCard = composeRule.onNodeWithTag("more_section_card_world_and_assets").getUnclippedBoundsInRoot()
        val comfortableGrid = composeRule.onNodeWithTag("more_section_grid_world_and_assets").getUnclippedBoundsInRoot()
        val comfortablePadding = comfortableGrid.left - comfortableCard.left
        assertEquals(
            "Polished Glass section card padding must adopt COMFORTABLE cardPadding (16.dp)",
            16f,
            comfortablePadding.value,
            1.0f,
        )

        composeRule.runOnUiThread {
            activePack = compactPack
        }
        composeRule.waitForIdle()

        val compactCard = composeRule.onNodeWithTag("more_section_card_world_and_assets").getUnclippedBoundsInRoot()
        val compactGrid = composeRule.onNodeWithTag("more_section_grid_world_and_assets").getUnclippedBoundsInRoot()
        val compactPadding = compactGrid.left - compactCard.left
        assertEquals(
            "Compact pack section card padding must adopt COMPACT cardPadding (8.dp)",
            8f,
            compactPadding.value,
            1.0f,
        )
        assertTrue(
            "COMFORTABLE section card padding ($comfortablePadding) must exceed COMPACT ($compactPadding)",
            comfortablePadding > compactPadding,
        )
    }

    @Test
    fun bottomAnchoredControlsClearFloatingDockForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        var mode by mutableStateOf("inventory_bulk")
        var splitMode by mutableStateOf(SplitCockpitMode.TABLETOP)
        val host = testHost()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = when (mode) {
                                    "inventory_bulk" -> NavDestination.INVENTORY
                                    "conference_bar" -> NavDestination.FRIENDS
                                    else -> NavDestination.WORLD
                                },
                            ),
                        ) {
                            when (mode) {
                                "inventory_bulk" -> Column(Modifier.fillMaxSize()) {
                                    Box(Modifier.weight(1f).fillMaxWidth())
                                    InventoryBulkActionBar(
                                        capabilities = InventoryBulkCapabilities(
                                            selectedCount = 2,
                                            canMove = true,
                                            canMoveToTrash = true,
                                            canWearOrAdd = true,
                                        ),
                                        busy = false,
                                        progress = null,
                                        progressVerb = null,
                                        canCopySelection = true,
                                        onCopySelection = {},
                                        onMove = {},
                                        onDeleteToTrash = {},
                                        onRestoreFromTrash = {},
                                        onDeletePermanently = {},
                                        onWearOrAdd = {},
                                        onDetach = {},
                                        onShare = {},
                                        onPermissions = {},
                                    )
                                }

                                "conference_bar" -> Column(Modifier.fillMaxSize()) {
                                    Box(Modifier.weight(1f).fillMaxWidth())
                                    ConferenceSelectionActionBar(
                                        selectedCount = 2,
                                        onStart = {},
                                        onCancel = {},
                                        barTestTag = "friends_conference_action_bar",
                                        buttonTestTag = "friends_conference_start_btn",
                                        onTeleport = {},
                                        teleportEnabled = true,
                                        teleportButtonTestTag = "friends_conference_teleport_btn",
                                    )
                                }

                                else -> RootDestinationBody(
                                    host = host,
                                    currentDestination = NavDestination.WORLD,
                                    isZen = false,
                                    canSplit = true,
                                    splitMode = splitMode,
                                    splitCockpitEnabled = false,
                                    mountWorldViewport = false,
                                    returnDestination = null,
                                    toggleZen = {},
                                    onExpandSplitCockpit = {},
                                    onSelectDestination = {},
                                    onReturnToDestination = {},
                                    worldViewport = { _, _, _, _ -> },
                                )
                            }
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                mode = "inventory_bulk"
            }
            composeRule.waitForIdle()
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            val bulkBarBounds = composeRule.onNodeWithTag("inventory_bulk_action_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "InventoryBulkActionBar bottom (${bulkBarBounds.bottom}) must clear floating dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                bulkBarBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            composeRule.runOnUiThread {
                mode = "conference_bar"
            }
            composeRule.waitForIdle()
            val confBarBounds = composeRule.onNodeWithTag("friends_conference_action_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "ConferenceSelectionActionBar bottom (${confBarBounds.bottom}) must clear floating dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                confBarBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            composeRule.runOnUiThread {
                mode = "split_expand"
                splitMode = SplitCockpitMode.TABLETOP
            }
            composeRule.waitForIdle()
            val tabletopChipBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
            assertTrue(
                "Tabletop split_cockpit_expand bottom (${tabletopChipBounds.bottom}) must clear floating dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                tabletopChipBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            composeRule.runOnUiThread {
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL
            }
            composeRule.waitForIdle()
            val sideChipBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
            assertTrue(
                "Side-by-side split_cockpit_expand must remain centered above tabletop position (glass=$effectsEnabled)",
                sideChipBounds.top < tabletopChipBounds.top,
            )
        }
    }

    @Test
    fun responsiveLazyColumnAndGroupLandTabClearFloatingDockForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        var applyOverlay by mutableStateOf(true)
        var showGroupLandTab by mutableStateOf(false)
        lateinit var listState: LazyListState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.FRIENDS,
                            ),
                        ) {
                            if (showGroupLandTab) {
                                val groupId = remember { UUID.randomUUID() }
                                GroupLandAndMoneyTab(
                                    groupId = groupId,
                                    personalContribution = 512,
                                    totalContributed = 1024,
                                    parcelsState = GroupParcelsState(groupId = groupId),
                                    accountingState = GroupAccountingState(groupId = groupId),
                                    canViewAccounting = false,
                                    activeSubView = GroupAccountingSubView.PLANNING,
                                    onSelectSubView = {},
                                    onSelectInterval = {},
                                    onApplyContribution = { GroupContributionResult.Submitted },
                                    onTeleportToParcel = {},
                                    onRefreshParcels = {},
                                    onRefreshAccounting = {},
                                )
                            } else {
                                listState = rememberLazyListState()
                                ResponsiveLazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    listModifier = Modifier.testTag("responsive_overlay_list"),
                                    state = listState,
                                    applyShellOverlayBottomPadding = applyOverlay,
                                ) {
                                    items(25) { idx ->
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(52.dp)
                                                .testTag("responsive_item_$idx"),
                                        ) {
                                            Text("Row $idx")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                showGroupLandTab = false
                applyOverlay = true
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                listState.requestScrollToItem(24)
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            val listBounds = composeRule.onNodeWithTag("responsive_overlay_list").getUnclippedBoundsInRoot()
            val lastItemBounds = composeRule.onNodeWithTag("responsive_item_24").getUnclippedBoundsInRoot()
            assertTrue(
                "ResponsiveLazyColumn must extend behind floating dock (glass=$effectsEnabled)",
                listBounds.bottom > dockBounds.top,
            )
            assertTrue(
                "ResponsiveLazyColumn last item (${lastItemBounds.bottom}) must clear floating dock (${dockBounds.top}) when opted in (glass=$effectsEnabled)",
                lastItemBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            // Opting out prevents double-padding for lists hosted above a bottom composer/bar.
            composeRule.runOnUiThread {
                applyOverlay = false
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                listState.requestScrollToItem(24)
            }
            composeRule.waitForIdle()
            val unpaddedLastItemBounds = composeRule.onNodeWithTag("responsive_item_24").getUnclippedBoundsInRoot()
            assertTrue(
                "ResponsiveLazyColumn with applyShellOverlayBottomPadding=false must not add overlay inset (glass=$effectsEnabled)",
                unpaddedLastItemBounds.bottom > dockBounds.top,
            )

            composeRule.runOnUiThread {
                showGroupLandTab = true
            }
            composeRule.waitForIdle()
            val landTabBounds = composeRule.onNodeWithTag("group_land_and_money_tab").getUnclippedBoundsInRoot()
            assertTrue(
                "GroupLandAndMoneyTab must extend behind floating dock (glass=$effectsEnabled)",
                landTabBounds.bottom > dockBounds.top,
            )
        }
    }

    @Test
    fun unwrappedDestinationsExtendBehindFloatingDockForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        var activeDestination by mutableStateOf(NavDestination.OUTFITS)
        val host = testHost()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = activeDestination,
                            ),
                        ) {
                            RootDestinationBody(
                                host = host,
                                currentDestination = activeDestination,
                                isZen = false,
                                canSplit = false,
                                splitMode = SplitCockpitMode.NONE,
                                splitCockpitEnabled = false,
                                mountWorldViewport = false,
                                returnDestination = null,
                                toggleZen = {},
                                onExpandSplitCockpit = {},
                                onSelectDestination = {},
                                onReturnToDestination = {},
                                worldViewport = { _, _, _, _ -> },
                            )
                        }
                    }
                }
            }
        }

        val destinationTags = listOf(
            NavDestination.OUTFITS to "outfits_content_grid",
            NavDestination.OBJECTS to "area_search_results_list",
            NavDestination.PARCEL to "parcel_admin_screen",
            NavDestination.TRANSACTIONS to "transactions_notices_list",
            NavDestination.MUTE_LIST to "blocked_list_lazy_column",
            NavDestination.MORE to "more_menu_list",
        )

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
            }
            for ((destination, containerTag) in destinationTags) {
                composeRule.runOnUiThread {
                    activeDestination = destination
                }
                composeRule.waitForIdle()

                val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
                val containerBounds = composeRule.onNodeWithTag(containerTag).getUnclippedBoundsInRoot()
                assertTrue(
                    "$destination ($containerTag) bottom (${containerBounds.bottom}) must extend behind floating dock top (${dockBounds.top}) without hard clipping (glass=$effectsEnabled)",
                    containerBounds.bottom > dockBounds.top,
                )
            }
        }
    }

    @Test
    fun nestedMoreScreenRoutesApplyFloatingDockInsetOnceForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        var glassEnabled by mutableStateOf(true)
        val host = testHost()
        var navSeq = 100L

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.MORE,
                            ),
                        ) {
                            RootDestinationBody(
                                host = host,
                                currentDestination = NavDestination.MORE,
                                isZen = false,
                                canSplit = false,
                                splitMode = SplitCockpitMode.NONE,
                                splitCockpitEnabled = false,
                                mountWorldViewport = false,
                                returnDestination = null,
                                toggleZen = {},
                                onExpandSplitCockpit = {},
                                onSelectDestination = {},
                                onReturnToDestination = {},
                                worldViewport = { _, _, _, _ -> },
                            )
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                host.pendingMoreNavigation.value = (++navSeq) to MoreScreen.GROUPS.name
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            val groupsBounds = composeRule.onNodeWithTag("groups_screen_content").getUnclippedBoundsInRoot()
            assertTrue(
                "Nested MoreScreen.GROUPS must extend behind floating dock without outer dock-padded wrapper (glass=$effectsEnabled)",
                groupsBounds.bottom > dockBounds.top,
            )

            composeRule.runOnUiThread {
                host.pendingMoreNavigation.value = (++navSeq) to MoreScreen.SETTINGS.name
            }
            composeRule.waitForIdle()
            val settingsBounds = composeRule.onNodeWithTag("settings_prefs_section").getUnclippedBoundsInRoot()
            assertEquals(
                "Nested MoreScreen.SETTINGS must reach viewport bottom without outer dock-padded wrapper (glass=$effectsEnabled)",
                viewportHeight.value,
                settingsBounds.bottom.value,
                2.0f,
            )
        }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w600dp-h900dp-port")
    fun book600dpFloatingDockClearsVerticalHingeForBothGlassStates() {
        val viewportWidth = 600.dp
        val viewportHeight = 900.dp
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { 290.dp.roundToPx() }
            val hingeRightPx = with(density) { 310.dp.roundToPx() }
            val heightPx = with(density) { viewportHeight.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx,
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalGlassEffectsEnabled provides glassEnabled,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.WORLD,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("polished_book_world_body"))
                        }
                    }
                }
            }
        }

        for (effectsEnabled in listOf(true, false)) {
            composeRule.runOnUiThread { glassEnabled = effectsEnabled }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            assertTrue(
                "600dp BOOK shell_polished_dock ($dockBounds) must stay disjoint from vertical hinge [290dp..310dp] (glass=$effectsEnabled)",
                dockBounds.right.value <= 290f + 1.5f || dockBounds.left.value >= 310f - 1.5f,
            )
            assertTrue(
                "600dp BOOK shell_polished_dock ($dockBounds) must stay within viewport width (glass=$effectsEnabled)",
                dockBounds.left.value >= -1.5f && dockBounds.right.value <= viewportWidth.value + 1.5f,
            )
        }
    }

    @Test
    fun bookFoldable640PolishedDockStaysInsideLeadingPaneAndClearsHinge() {
        verifyBookPolishedDock(
            viewportWidthInt = 640,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable720PolishedDockStaysInsideLeadingPaneAndClearsHinge() {
        verifyBookPolishedDock(
            viewportWidthInt = 720,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable760With20dpHingeActivatesScrollingAndRendersUnclippedLabels() {
        RuntimeEnvironment.setQualifiers("w760dp-h600dp-land")
        RuntimeEnvironment.setFontScale(1.0f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val viewportWidthInt = 760
        val hingeHalfWidthDp = 10f
        val hingeLeftDp = viewportWidthInt / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidthInt / 2f + hingeHalfWidthDp

        composeRule.setContent {
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(density) { hingeRightDp.dp.roundToPx() }
            val heightPx = with(density) { 600.dp.roundToPx() }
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
            val isWide = shouldUseWideNavChrome(
                availWidthDp = viewportWidthInt.toFloat(),
                posture = bookPosture,
            )
            assertFalse("760dp BOOK posture must remain in compact bottom-dock mode", isWide)
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = NavDestination.WORLD,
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
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        assertEquals(
            "760dp BOOK leading pane (370dp) minus 16dp horizontal margins must produce a 354dp dock",
            354f,
            dockBounds.width.value,
            1.5f,
        )
        assertTrue(
            "760dp BOOK dock ($dockBounds) must stay strictly left of the 20dp hinge ($hingeLeftDp)",
            dockBounds.right.value <= hingeLeftDp + 1f,
        )
        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()

        for (dest in NavDestination.COMPACT_ITEMS) {
            val expectedFullLabel = app.getString(dest.labelRes)
            val tabNode = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").fetchSemanticsNode()
            val labelTexts = tabNode.config[SemanticsProperties.Text].map { it.text }
            assertTrue(
                "Scrollable 760dp BOOK dock tab ${dest.testTagKey} must render full label '$expectedFullLabel', got $labelTexts",
                expectedFullLabel in labelTexts,
            )
            val textLayoutResults = mutableListOf<TextLayoutResult>()
            val _ = tabNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(textLayoutResults)
            assertTrue(
                "Expected TextLayoutResult for tab ${dest.testTagKey}",
                textLayoutResults.isNotEmpty(),
            )
            for (layoutResult in textLayoutResults) {
                assertFalse(
                    "Tab ${dest.testTagKey} label '${layoutResult.layoutInput.text}' must not visually overflow on 760dp BOOK dock",
                    layoutResult.hasVisualOverflow,
                )
            }
        }
    }

    @Test
    fun phone412dpFloatingDockUsesShortLabelsAt1xAndScrollsAt1_3xFontScale() {
        RuntimeEnvironment.setQualifiers("w412dp-h915dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val viewportWidth = 412.dp
        val viewportHeight = 915.dp
        val inventoryShortLabel = app.getString(NavDestination.INVENTORY.compactShortLabelRes)
        val inventoryFullLabel = app.getString(NavDestination.INVENTORY.labelRes)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides androidx.compose.ui.unit.Density(
                    density = baseDensity.density,
                    fontScale = fontScale,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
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

        // 1.0x font scale: 412dp - 24dp = 388dp inner dock width (< 400dp -> compact short labels);
        // after reserving 2x15dp capsule endcap insets and 5x4dp gaps, each equal slot has 52.33dp
        // text budget so the compact Inventory label fits without overflow scrolling.
        composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()
        val initialInvTexts = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}")
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .map { it.text }
        assertTrue(
            "412dp phone at 1.0x font scale must render compact short label '$inventoryShortLabel', got $initialInvTexts",
            inventoryShortLabel in initialInvTexts,
        )

        // 1.6x font scale: elevated font scale exceeds the 52.33dp per-slot text budget on
        // the 388dp inner dock -> activates horizontal scrolling with full unclipped labels.
        composeRule.runOnUiThread { fontScale = 1.6f }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()
        val scrollableInvNode = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}")
            .fetchSemanticsNode()
        val scrollableInvTexts = scrollableInvNode.config[SemanticsProperties.Text].map { it.text }
        assertTrue(
            "412dp phone at 1.6x font scale (388dp inner width) must scroll with full label '$inventoryFullLabel', got $scrollableInvTexts",
            inventoryFullLabel in scrollableInvTexts,
        )
        val textLayoutResults = mutableListOf<TextLayoutResult>()
        val _ = scrollableInvNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(textLayoutResults)
        assertTrue("Expected TextLayoutResult for Inventory tab at 1.3x font scale", textLayoutResults.isNotEmpty())
        for (layoutResult in textLayoutResults) {
            assertFalse(
                "Scrollable Inventory label at 1.3x font scale must not vertically overflow",
                layoutResult.didOverflowHeight,
            )
            if (layoutResult.layoutInput.constraints.hasBoundedWidth) {
                assertFalse(
                    "Scrollable Inventory label at 1.3x font scale must not visually overflow width",
                    layoutResult.didOverflowWidth,
                )
            } else {
                assertTrue(
                    "Scrollable Inventory label at 1.3x font scale must fit within its measured width " +
                        "(lineRight=${layoutResult.getLineRight(0)}, sizeWidth=${layoutResult.size.width})",
                    layoutResult.getLineRight(0) <= layoutResult.size.width + 0.5f,
                )
            }
        }
    }

    @Test
    fun bookFoldable640PolishedDockAnchorsToLogicalStartInRtl() {
        verifyBookPolishedDock(
            viewportWidthInt = 640,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Test
    fun bookFoldablePolishedDockFallsBackToFullWidthWhenHingeGeometryUnavailable() {
        RuntimeEnvironment.setQualifiers("w640dp-h600dp-land")
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            val isWide = shouldUseWideNavChrome(availWidthDp = 640f, posture = posture)
            assertFalse("640dp viewport must stay in compact bottom-dock branch", isWide)
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            viewportWidthDp = 640.dp,
                            selected = NavDestination.WORLD,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val flatDock = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "FLAT 640dp shell_polished_dock ($flatDock) must keep full-width centered layout",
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

        val fallbackDock = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "Null-hinge BOOK shell_polished_dock ($fallbackDock) must fall back to full-width layout",
            fallbackDock.width.value > 580f,
        )
    }

    private fun verifyBookPolishedDock(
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
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            viewportWidthDp = viewportWidthInt.dp,
                            selected = NavDestination.WORLD,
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
                statusTop = 24,
                navBottom = 16,
                cutoutLeft = 12,
                cutoutRight = 12,
            )
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()

        assertFalse(
            "Polished ${viewportWidthInt}dp BOOK ($layoutDirection) dock ($dockBounds) must not intersect hinge ($hingeBounds)",
            rectsIntersect(dockBounds, hingeBounds),
        )
        assertFalse(
            "Polished ${viewportWidthInt}dp BOOK ($layoutDirection) dock ($dockBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            rectsIntersect(dockBounds, secondaryPaneBounds),
        )
        assertEquals(
            "Trailing split pane must reach full bottom (600dp) without unnecessary bottom padding for leading-pane dock",
            600f,
            secondaryPaneBounds.bottom.value,
            2f,
        )

        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK shell_polished_dock ($dockBounds) must stay strictly left of hinge ($hingeBounds)",
                dockBounds.left.value >= 0f && dockBounds.right.value <= hingeBounds.left.value + 1f,
            )
        } else {
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK shell_polished_dock ($dockBounds) must stay strictly right of hinge ($hingeBounds)",
                dockBounds.left.value >= hingeBounds.right.value - 1f &&
                    dockBounds.right.value <= viewportWidthInt.toFloat() + 1f,
            )
        }

        val navBottomDp = 16f / hostView.resources.displayMetrics.density
        assertEquals(
            "Polished ${viewportWidthInt}dp BOOK ($layoutDirection) dock bottom must sit flush with viewport bottom",
            600f,
            dockBounds.bottom.value,
            1.5f,
        )

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} bottom (${tabBounds.bottom}) must stay above ${navBottomDp}dp navBottom inset in ${viewportWidthInt}dp BOOK ($layoutDirection)",
                tabBounds.bottom.value <= 600f - navBottomDp + 1.5f,
            )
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
    fun snackbarClearsNavBarCutoutsAndImeWhenBottomDockHides() {
        lateinit var hostView: View
        var isWide by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            val snack = remember { SnackbarHostState() }
            LaunchedEffect(snack) {
                val _ = snack.showSnackbar(
                    message = "Hidden dock snackbar",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            val boxWidth = when {
                isWide -> 800.dp
                isCompactHeight -> 640.dp
                else -> 411.dp
            }
            val boxHeight = when {
                isWide -> 600.dp
                isCompactHeight -> 360.dp
                else -> 700.dp
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = boxWidth, height = boxHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = boxWidth,
                            snack = snack,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density

        // 1. Wide mode: bottom dock hidden, snackbar must clear nav bar, rail, and end display cutout.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (24f * density).toInt(),
                cutoutRight = (20f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        val wideRailBounds = composeRule.onNodeWithTag("shell_polished_rail").getUnclippedBoundsInRoot()
        val wideSnackBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Wide-mode snackbar bottom (${wideSnackBounds.bottom}) must clear 48dp nav bar + 12dp margin",
            wideSnackBounds.bottom.value <= 600f - 48f - 12f + 1.5f,
        )
        assertTrue(
            "Wide-mode snackbar left (${wideSnackBounds.left}) must clear start rail right (${wideRailBounds.right})",
            wideSnackBounds.left.value >= wideRailBounds.right.value - 1.5f,
        )
        assertTrue(
            "Wide-mode snackbar right (${wideSnackBounds.right}) must clear 20dp end display cutout + 12dp margin",
            wideSnackBounds.right.value <= 800f - 20f - 12f + 1.5f,
        )

        // 2. Compact-height landscape mode: bottom dock hidden, snackbar must clear nav bar and end cutout.
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = true
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (40f * density).toInt(),
                cutoutLeft = (24f * density).toInt(),
                cutoutRight = (20f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        val compactHeightSnackBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Compact-height snackbar bottom (${compactHeightSnackBounds.bottom}) must clear 40dp nav bar + 12dp margin",
            compactHeightSnackBounds.bottom.value <= 360f - 40f - 12f + 1.5f,
        )
        assertTrue(
            "Compact-height snackbar right (${compactHeightSnackBounds.right}) must clear 20dp end cutout + 12dp margin",
            compactHeightSnackBounds.right.value <= 640f - 20f - 12f + 1.5f,
        )

        // 3. Compact portrait with open IME: bottom dock hidden, snackbar must clear 260dp IME and horizontal cutouts.
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = false
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (16f * density).toInt(),
                cutoutRight = (20f * density).toInt(),
                imeBottom = (260f * density).toInt(),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        val imeSnackBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "IME-open snackbar bottom (${imeSnackBounds.bottom}) must clear 260dp IME + 12dp margin",
            imeSnackBounds.bottom.value <= 700f - 260f - 12f + 1.5f,
        )
        assertTrue(
            "IME-open snackbar left (${imeSnackBounds.left}) must clear 16dp start cutout + 12dp margin",
            imeSnackBounds.left.value >= 16f + 12f - 1.5f,
        )
        assertTrue(
            "IME-open snackbar right (${imeSnackBounds.right}) must clear 20dp end cutout + 12dp margin",
            imeSnackBounds.right.value <= 411f - 20f - 12f + 1.5f,
        )
    }

    @Test
    fun snackbarClearsSoftKeyBarInKeypadMode() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val snack = remember { SnackbarHostState() }
            LaunchedEffect(snack) {
                val _ = snack.showSnackbar(
                    message = "Keypad dock snackbar",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(
                    LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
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

        val softKeyBounds = composeRule.onNodeWithTag("soft_key_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "SoftKeyBar must have positive height in keypad mode",
            softKeyBounds.height > 0.dp,
        )
        assertTrue(
            "Snackbar bottom (${snackbarBounds.bottom}) must clear SoftKeyBar top (${softKeyBounds.top}) in keypad mode",
            snackbarBounds.bottom <= softKeyBounds.top + 1.dp,
        )
    }

    @Test
    fun shellBottomBarContainerForwardsCustomContentColorAndPreservesDefaultOnSurface() {
        val customColor = Color(0xFF12AB89)
        var capturedDefaultContentColor = Color.Unspecified
        var capturedDefaultOnSurface = Color.Unspecified
        var capturedCustomContentColor = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    capturedDefaultOnSurface = MaterialTheme.colorScheme.onSurface
                    Column {
                        ShellBottomBarContainer(
                            minHeight = 56.dp,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            applySystemBarPadding = false,
                        ) {
                            capturedDefaultContentColor = LocalContentColor.current
                            Text("Default")
                        }
                        ShellBottomBarContainer(
                            minHeight = 56.dp,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = customColor,
                            applySystemBarPadding = false,
                        ) {
                            capturedCustomContentColor = LocalContentColor.current
                            Text("Custom")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "ShellBottomBarContainer must preserve default MaterialTheme.colorScheme.onSurface contentColor",
            capturedDefaultOnSurface,
            capturedDefaultContentColor,
        )
        assertEquals(
            "ShellBottomBarContainer must forward explicit contentColor to DecoratedChromeSurface",
            customColor,
            capturedCustomContentColor,
        )
    }

    @Test
    fun polishedHeaderAppliesCanonicalLetterSpacingAndCalibratedChromeAcrossLightAndDarkPalettes() {
        val palettes = listOf(
            Palettes.ALL.first { it.light },
            Palettes.ALL.first { !it.light },
        )
        var activePalette by mutableStateOf(palettes.first())
        var glassEnabled by mutableStateOf(true)
        var isCompactHeight by mutableStateOf(false)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            val boxWidth = if (isCompactHeight) 640.dp else 411.dp
            val boxHeight = if (isCompactHeight) 360.dp else 800.dp
            LinkpointTheme(palette = activePalette, layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = boxWidth, height = boxHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = isCompactHeight,
                                isCompactHeight = isCompactHeight,
                                viewportWidthDp = boxWidth,
                                selected = NavDestination.WORLD,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().background(Color(0xFF00E5FF)))
                        }
                    }
                }
            }
        }

        for (palette in palettes) {
            val scheme = buildLinkpointColorScheme(palette, polishedPack)
            val extra = buildLinkpointExtraColors(palette, polishedPack)
            val look = LookResolver.resolve(polishedPack, scheme, extra)
            val expectedActivePillBg = scheme.opaqueContainerColors(ContainerTone.PRIMARY).container

            for (effectsEnabled in listOf(true, false)) {
                // 1. Compact portrait mode: header letter spacing (0.2sp) + opaque active dock pill.
                composeRule.runOnUiThread {
                    activePalette = palette
                    glassEnabled = effectsEnabled
                    isCompactHeight = false
                }
                composeRule.waitForIdle()

                val titleNode = composeRule.onNodeWithText("Welcome Island").fetchSemanticsNode()
                val textLayoutResults = mutableListOf<TextLayoutResult>()
                val _ = titleNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(textLayoutResults)
                assertTrue(
                    "Expected title TextLayoutResult for ${palette.key} (glass=$effectsEnabled)",
                    textLayoutResults.isNotEmpty(),
                )
                assertEquals(
                    "Polished header title must apply canonical 0.2sp letter spacing (${palette.key}, glass=$effectsEnabled)",
                    polishedPack.headerLetterSpacing.sp,
                    textLayoutResults.first().layoutInput.style.letterSpacing,
                )

                val activeDockBitmap = captureNodeBitmap(rootView, "nav_tab_${NavDestination.WORLD.testTagKey}")
                val dockPillSample = Color(
                    activeDockBitmap.getPixel(
                        (activeDockBitmap.width * 0.15f).roundToInt().coerceIn(0, activeDockBitmap.width - 1),
                        (activeDockBitmap.height * 0.5f).roundToInt().coerceIn(0, activeDockBitmap.height - 1),
                    ),
                )
                assertTrue(
                    "Active dock pill pixel ($dockPillSample) must match opaque primaryContainer " +
                        "($expectedActivePillBg) for ${palette.key} (glass=$effectsEnabled)",
                    colorDistance(dockPillSample, expectedActivePillBg) <= 0.08f,
                )

                // 2. Compact-height landscape merged-rail mode: calibrated divider + opaque active rail pill.
                composeRule.runOnUiThread {
                    isCompactHeight = true
                }
                composeRule.waitForIdle()

                val dividerNode = composeRule.onNodeWithTag("shell_polished_rail_header_divider")
                val _ = dividerNode.assertIsDisplayed()
                if (!effectsEnabled) {
                    val expectedDivider = resolveLiquidGlassRailDividerColor(
                        colorScheme = scheme,
                        look = look,
                        glassEnabled = false,
                        surfaceColor = scheme.surfaceContainer,
                    )
                    val dividerBitmap = captureNodeBitmap(rootView, "shell_polished_rail_header_divider")
                    val dividerSample = Color(
                        dividerBitmap.getPixel(
                            dividerBitmap.width / 2,
                            dividerBitmap.height / 2,
                        ),
                    )
                    assertTrue(
                        "Merged-rail divider pixel ($dividerSample) must match resolveLiquidGlassRailDividerColor " +
                            "($expectedDivider) for ${palette.key} when glass is disabled",
                        colorDistance(dividerSample, expectedDivider) <= 0.08f,
                    )
                }

                val activeRailBitmap = captureNodeBitmap(rootView, "nav_tab_${NavDestination.WORLD.testTagKey}")
                val railPillSample = Color(
                    activeRailBitmap.getPixel(
                        (activeRailBitmap.width * 0.15f).roundToInt().coerceIn(0, activeRailBitmap.width - 1),
                        (activeRailBitmap.height * 0.5f).roundToInt().coerceIn(0, activeRailBitmap.height - 1),
                    ),
                )
                assertTrue(
                    "Active rail pill pixel ($railPillSample) must match opaque primaryContainer " +
                        "($expectedActivePillBg) for ${palette.key} (glass=$effectsEnabled)",
                    colorDistance(railPillSample, expectedActivePillBg) <= 0.08f,
                )
            }
        }
    }

    @Test
    fun polishedGlassShellHighContrastAndGlassDisabledDividersAndTopBarRule() {
        val palette = Palettes.ALL.first { !it.light }
        var highContrast by mutableStateOf(false)
        var glassEnabled by mutableStateOf(true)
        var isWide by mutableStateOf(false)
        var isCompactHeight by mutableStateOf(false)
        var hasSubscreen by mutableStateOf(false)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            val boxWidth = if (isWide) 640.dp else 411.dp
            val boxHeight = if (isCompactHeight) 360.dp else 800.dp
            LinkpointTheme(
                palette = palette,
                layout = polishedPack,
                glassEffectsEnabled = glassEnabled,
                highContrastOverride = highContrast,
            ) {
                Box(Modifier.size(width = boxWidth, height = boxHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = isWide,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = boxWidth,
                            selected = NavDestination.WORLD,
                            subscreenHeader = if (hasSubscreen) {
                                ShellSubscreenHeader(
                                    title = "Settings",
                                    onBack = {},
                                )
                            } else {
                                null
                            },
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                    }
                }
            }
        }

        val scheme = buildLinkpointColorScheme(palette, polishedPack, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, polishedPack, highContrast = false)
        val hcScheme = buildLinkpointColorScheme(palette, polishedPack, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, polishedPack, highContrast = true)
        val standardLook = LookResolver.resolve(polishedPack, scheme, extra, palette.effects, highContrast = false)
        val highContrastLook = LookResolver.resolve(polishedPack, hcScheme, hcExtra, palette.effects, highContrast = true)

        // 1. Standard frosted portrait: 1dp contrast-verified top bar bottom rule is visible.
        composeRule.waitForIdle()
        val frostedTopDivider = composeRule.onNodeWithTag("shell_polished_top_bar_divider")
        val _ = frostedTopDivider.assertIsDisplayed()
        assertEquals(1f, frostedTopDivider.getUnclippedBoundsInRoot().height.value, 0.25f)
        val expectedFrostedTopColor = resolvePolishedTopBarRuleColor(
            colorScheme = scheme,
            look = standardLook,
            isFrosted = true,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
        )
        val frostedTopBitmap = captureNodeBitmap(rootView, "shell_polished_top_bar_divider")
        val frostedTopSample = Color(frostedTopBitmap.getPixel(frostedTopBitmap.width / 2, frostedTopBitmap.height / 2))
        assertTrue(
            "Frosted top bar divider ($frostedTopSample) must match calibrated color ($expectedFrostedTopColor)",
            colorDistance(frostedTopSample, expectedFrostedTopColor) <= 0.08f,
        )

        // 2. Standard glass-disabled portrait: 1dp contrast-verified top bar bottom rule is visible.
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val glassOffTopDivider = composeRule.onNodeWithTag("shell_polished_top_bar_divider")
        val _ = glassOffTopDivider.assertIsDisplayed()
        assertEquals(1f, glassOffTopDivider.getUnclippedBoundsInRoot().height.value, 0.25f)
        val expectedGlassOffTopColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = scheme.outlineVariant,
            backgrounds = listOf(scheme.surfaceContainer, scheme.background),
            minRatio = standardLook.chromeFloor,
        )
        val glassOffTopBitmap = captureNodeBitmap(rootView, "shell_polished_top_bar_divider")
        val glassOffTopSample = Color(glassOffTopBitmap.getPixel(glassOffTopBitmap.width / 2, glassOffTopBitmap.height / 2))
        assertTrue(
            "Glass-disabled top bar divider ($glassOffTopSample) must match calibrated color ($expectedGlassOffTopColor)",
            colorDistance(glassOffTopSample, expectedGlassOffTopColor) <= 0.08f,
        )

        // 3. High Contrast portrait (even with glassEnabled = true): 2dp 4.5:1 top bar bottom rule.
        composeRule.runOnUiThread {
            glassEnabled = true
            highContrast = true
        }
        composeRule.waitForIdle()
        val hcTopDivider = composeRule.onNodeWithTag("shell_polished_top_bar_divider")
        val _ = hcTopDivider.assertIsDisplayed()
        assertEquals(2f, hcTopDivider.getUnclippedBoundsInRoot().height.value, 0.25f)
        val expectedHcTopColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = hcScheme.outlineVariant,
            backgrounds = listOf(hcScheme.surfaceContainer, hcScheme.background),
            minRatio = highContrastLook.chromeFloor,
        )
        val hcTopBitmap = captureNodeBitmap(rootView, "shell_polished_top_bar_divider")
        val hcTopSample = Color(hcTopBitmap.getPixel(hcTopBitmap.width / 2, hcTopBitmap.height / 2))
        assertTrue(
            "High Contrast top bar divider ($hcTopSample) must match calibrated 4.5:1 color ($expectedHcTopColor)",
            colorDistance(hcTopSample, expectedHcTopColor) <= 0.08f,
        )

        // 4. Compact-height portrait with High Contrast bottom rule preserves 48dp interactive targets.
        composeRule.runOnUiThread {
            isWide = false
            isCompactHeight = true
            hasSubscreen = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_polished_top_bar_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_back_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // 5. Compact-height landscape merged rail: 2dp dividers in High Contrast, 1dp in standard mode.
        composeRule.runOnUiThread {
            hasSubscreen = false
            isWide = true
            isCompactHeight = true
            highContrast = true
            glassEnabled = true
        }
        composeRule.waitForIdle()
        val hcRailHeaderDivider = composeRule.onNodeWithTag("shell_polished_rail_header_divider")
        val hcRailEdgeDivider = composeRule.onNodeWithTag("shell_polished_rail_edge_divider")
        val _ = hcRailHeaderDivider.assertIsDisplayed()
        val _ = hcRailEdgeDivider.assertIsDisplayed()
        assertEquals(2f, hcRailHeaderDivider.getUnclippedBoundsInRoot().height.value, 0.25f)
        assertEquals(2f, hcRailEdgeDivider.getUnclippedBoundsInRoot().width.value, 0.25f)

        composeRule.runOnUiThread {
            highContrast = false
            glassEnabled = true
        }
        composeRule.waitForIdle()
        assertEquals(1f, composeRule.onNodeWithTag("shell_polished_rail_header_divider").getUnclippedBoundsInRoot().height.value, 0.25f)
        assertEquals(1f, composeRule.onNodeWithTag("shell_polished_rail_edge_divider").getUnclippedBoundsInRoot().width.value, 0.25f)
    }

    @Test
    fun bulkUploadBottomTrayInThemedToolPanelFooterClearsPolishedDockForBothGlassStates() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        val folderId = UUID.randomUUID()
        val sampleQuote: (String, Int) -> AssetUploadQuote = { name, price ->
            AssetUploadQuote(
                assetType = "texture",
                inventoryType = "texture",
                assetTypeCode = 0,
                invTypeCode = 0,
                folderId = folderId,
                name = name,
                description = "",
                nextOwnerMask = AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
                uploaderUrl = "https://sim.example.test/upload/$name",
                uploadPrice = price,
            )
        }
        val items = listOf(
            BulkUploadItem(
                id = 1,
                sourceUri = "content://test/brick_wall.png",
                fileName = "brick_wall.png",
                assetName = "brick_wall",
                kind = UploadAssetKind.IMAGE,
                status = BulkUploadItemStatus.QUOTED,
                payloadBytes = byteArrayOf(1, 2, 3),
                quote = sampleQuote("brick_wall", 10),
            ),
            BulkUploadItem(
                id = 2,
                sourceUri = "content://test/stone_floor.png",
                fileName = "stone_floor.png",
                assetName = "stone_floor",
                kind = UploadAssetKind.IMAGE,
                status = BulkUploadItemStatus.QUOTED,
                payloadBytes = byteArrayOf(4, 5, 6),
                quote = sampleQuote("stone_floor", 10),
            ),
            BulkUploadItem(
                id = 3,
                sourceUri = "content://test/failed_sound.wav",
                fileName = "failed_sound.wav",
                assetName = "failed_sound",
                kind = UploadAssetKind.SOUND,
                status = BulkUploadItemStatus.FAILED,
                payloadBytes = byteArrayOf(7, 8, 9),
                errorMessage = "Upload timed out",
            ),
        )
        val batchQuoteState = BatchUploadQuoteState.Quoted(
            itemQuotes = items.mapNotNull { item -> item.quote?.let { item.id to it } }.toMap(),
            totalPriceLinden = 20,
            compatibleCount = 2,
        )

        var glassEnabled by mutableStateOf(true)
        var balanceLinden by mutableStateOf<Int?>(5)
        var refreshClicks = 0
        var retryClicks = 0
        var confirmClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.INVENTORY,
                            ),
                        ) {
                            ThemedToolPanel(
                                title = "Upload Asset",
                                subtitle = "Bulk queue",
                                compactHeightScrollAdaptive = true,
                                footer = {
                                    BulkUploadBottomTray(
                                        items = items,
                                        batchQuoteState = batchQuoteState,
                                        balanceLinden = balanceLinden,
                                        hasUploadCap = true,
                                        preparing = false,
                                        onQuoteOrConfirmUpload = { confirmClicks++ },
                                        onRetryFailed = { retryClicks++ },
                                        onRefreshBalance = {
                                            refreshClicks++
                                            balanceLinden = 250
                                        },
                                    )
                                },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                                BulkUploadStudioPane(
                                    items = items,
                                    thumbnails = emptyMap(),
                                    bulkBusy = false,
                                    initialFolderId = folderId,
                                    currentFolderDisplayName = "My Uploads",
                                    useCurrentFolder = true,
                                    permModify = true,
                                    permCopy = true,
                                    permTransfer = true,
                                    statusNotice = null,
                                    receipts = emptyList(),
                                    onAddPhotos = {},
                                    onAddFiles = {},
                                    onRenameItem = { _, _ -> },
                                    onToggleSkipItem = {},
                                    onRemoveItem = {},
                                    onClearQueue = {},
                                    onUseCurrentFolderChange = {},
                                    onToggleModify = {},
                                    onToggleCopy = {},
                                    onToggleTransfer = {},
                                    onCopyReceiptUuid = {},
                                    modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
        }

        for ((index, effectsEnabled) in listOf(true, false).withIndex()) {
            composeRule.runOnUiThread {
                glassEnabled = effectsEnabled
                balanceLinden = 5
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            val trayBounds = composeRule.onNodeWithTag("bulk_upload_bottom_tray").assertIsDisplayed().getUnclippedBoundsInRoot()
            val refreshBtn = composeRule.onNodeWithTag("bulk_refresh_balance_btn").assertIsDisplayed()
            val retryBtn = composeRule.onNodeWithTag("bulk_retry_failed_btn").assertIsDisplayed()
            val confirmBtn = composeRule.onNodeWithTag("bulk_confirm_upload_btn").assertIsDisplayed()

            val refreshBounds = refreshBtn.getUnclippedBoundsInRoot()
            val retryBounds = retryBtn.getUnclippedBoundsInRoot()
            val confirmBounds = confirmBtn.getUnclippedBoundsInRoot()

            assertTrue(
                "bulk_upload_bottom_tray bottom (${trayBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                trayBounds.bottom <= dockBounds.top,
            )
            assertTrue(
                "bulk_refresh_balance_btn bottom (${refreshBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                refreshBounds.bottom <= dockBounds.top,
            )
            assertTrue(
                "bulk_retry_failed_btn bottom (${retryBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                retryBounds.bottom <= dockBounds.top,
            )
            assertTrue(
                "bulk_confirm_upload_btn bottom (${confirmBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                confirmBounds.bottom <= dockBounds.top,
            )

            val _ = retryBtn.performClick()
            assertEquals(index + 1, retryClicks)

            val _ = refreshBtn.performClick()
            composeRule.waitForIdle()
            assertEquals(index + 1, refreshClicks)

            val enabledConfirmBtn = composeRule.onNodeWithTag("bulk_confirm_upload_btn").assertIsDisplayed().assertIsEnabled()
            val enabledConfirmBounds = enabledConfirmBtn.getUnclippedBoundsInRoot()
            assertTrue(
                "Enabled bulk_confirm_upload_btn bottom (${enabledConfirmBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top}) (glass=$effectsEnabled)",
                enabledConfirmBounds.bottom <= dockBounds.top,
            )
            val _ = enabledConfirmBtn.performClick()
            assertEquals(index + 1, confirmClicks)
        }
    }

    @Test
    fun bulkUploadFooterRemainsReachableInCompactHeightUnifiedScrollMode() {
        val viewportWidth = 640.dp
        val viewportHeight = 360.dp
        val folderId = UUID.randomUUID()
        val items = (1..6).map { id ->
            BulkUploadItem(
                id = id,
                sourceUri = "content://test/texture_$id.png",
                fileName = "texture_$id.png",
                assetName = "texture_$id",
                kind = UploadAssetKind.IMAGE,
                status = BulkUploadItemStatus.QUOTED,
                payloadBytes = byteArrayOf(1, 2, 3),
                quote = AssetUploadQuote(
                    assetType = "texture",
                    inventoryType = "texture",
                    assetTypeCode = 0,
                    invTypeCode = 0,
                    folderId = folderId,
                    name = "texture_$id",
                    description = "",
                    nextOwnerMask = AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
                    uploaderUrl = "https://sim.example.test/upload/$id",
                    uploadPrice = 10,
                ),
            )
        }
        val batchQuoteState = BatchUploadQuoteState.Quoted(
            itemQuotes = items.associate { it.id to requireNotNull(it.quote) },
            totalPriceLinden = 60,
            compatibleCount = items.size,
        )
        var confirmClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isCompactHeight = true,
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.INVENTORY,
                        ),
                    ) {
                        ThemedToolPanel(
                            title = "Upload Asset",
                            subtitle = "Bulk queue",
                            compactHeightScrollAdaptive = true,
                            footer = {
                                BulkUploadBottomTray(
                                    items = items,
                                    batchQuoteState = batchQuoteState,
                                    balanceLinden = 500,
                                    hasUploadCap = true,
                                    preparing = false,
                                    onQuoteOrConfirmUpload = { confirmClicks++ },
                                    onRetryFailed = {},
                                    onRefreshBalance = {},
                                )
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                            BulkUploadStudioPane(
                                items = items,
                                thumbnails = emptyMap(),
                                bulkBusy = false,
                                initialFolderId = folderId,
                                currentFolderDisplayName = "My Uploads",
                                useCurrentFolder = true,
                                permModify = true,
                                permCopy = true,
                                permTransfer = true,
                                statusNotice = null,
                                receipts = emptyList(),
                                onAddPhotos = {},
                                onAddFiles = {},
                                onRenameItem = { _, _ -> },
                                onToggleSkipItem = {},
                                onRemoveItem = {},
                                onClearQueue = {},
                                onUseCurrentFolderChange = {},
                                onToggleModify = {},
                                onToggleCopy = {},
                                onToggleTransfer = {},
                                onCopyReceiptUuid = {},
                                modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val confirmBtn = composeRule.onNodeWithTag("bulk_confirm_upload_btn")
        val _ = confirmBtn.performScrollTo()
        val _ = confirmBtn.assertIsDisplayed().assertIsEnabled()
        val _ = confirmBtn.performClick()
        assertEquals(1, confirmClicks)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionFlowValue(session: ViewerSession, fieldName: String, value: Any?) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        (field.get(owner) as MutableStateFlow<Any?>).value = value
    }

    @Test
    fun marketplaceListingsListClearsFloatingDockAndRestoresBaselineWhenDockHides() {
        val host = testHost()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000008001")
        val mktRootId = UUID.fromString("00000000-0000-4000-8000-000000008053")
        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
        )
        val listings = mutableListOf<MarketplaceListing>()
        val count = 12
        for (idx in 1..count) {
            val folderId = UUID.fromString("00000000-0000-4000-8000-0000000081%02d".format(idx))
            val versionId = UUID.fromString("00000000-0000-4000-8000-0000000082%02d".format(idx))
            val title = "Listing %02d".format(idx)
            folders[folderId] = InventoryFolder(folderId, mktRootId, title, -1, 1)
            folders[versionId] = InventoryFolder(versionId, folderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1)
            listings += MarketplaceListing(
                listingId = 3000000 + idx,
                listingUuid = folderId,
                versionFolderUuid = versionId,
                isListed = idx % 2 == 0,
                editUrl = "https://marketplace.secondlife.com/merchants/store/products/${3000000 + idx}/edit",
                countOnHand = null,
                title = title,
            )
        }
        val inv = InventoryState(
            rootId = rootId,
            folders = folders,
            items = emptyMap(),
            loaded = folders.keys.toSet(),
        )
        val previousMarketplaceState = host.session.marketplaceListings.value
        setSessionFlowValue(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                listings = listings,
                isLoading = false,
            ),
        )

        var isWide by mutableStateOf(false)
        var baselineBottomPadding = 0.dp
        val lastCardTag = "marketplace_card_listing_${3000000 + count}"

        try {
            composeRule.setContent {
                val boxWidth = if (isWide) 800.dp else 411.dp
                val boxHeight = if (isWide) 600.dp else 800.dp
                val uiScope = rememberCoroutineScope()
                val snack = remember { SnackbarHostState() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    baselineBottomPadding = LocalLinkpointDensity.current.menuItemVerticalPadding
                    Box(Modifier.size(width = boxWidth, height = boxHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = isWide,
                                viewportWidthDp = boxWidth,
                                selected = NavDestination.INVENTORY,
                                snack = snack,
                            ),
                        ) {
                            MarketplaceListingsView(
                                host = host,
                                inv = inv,
                                isConnected = false,
                                searchQuery = "",
                                onSearchQueryChange = {},
                                uiScope = uiScope,
                                snack = snack,
                                onOpenWebUrl = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Compact portrait: last listing card must scroll clear of shell_polished_dock.
            val _ = composeRule.onNodeWithTag("marketplace_listings_list")
                .performScrollToNode(hasTestTag(lastCardTag))
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            val lastCardBounds = composeRule.onNodeWithTag(lastCardTag).getUnclippedBoundsInRoot()
            assertTrue(
                "Last Marketplace listing card bottom (${lastCardBounds.bottom}) must clear floating dock top (${dockBounds.top})",
                lastCardBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            // Wide mode hides floating dock: bottom padding returns to baseline without extra dock gap.
            composeRule.runOnUiThread { isWide = true }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("marketplace_listings_list")
                .performScrollToNode(hasTestTag(lastCardTag))
            composeRule.waitForIdle()

            val wideListBounds = composeRule.onNodeWithTag("marketplace_listings_list").getUnclippedBoundsInRoot()
            val wideCardBounds = composeRule.onNodeWithTag(lastCardTag).getUnclippedBoundsInRoot()
            val wideBottomGap = wideListBounds.bottom - wideCardBounds.bottom
            assertEquals(
                "Wide mode Marketplace list must keep baseline bottom padding ($baselineBottomPadding) without dock inset",
                baselineBottomPadding.value,
                wideBottomGap.value,
                2.0f,
            )
        } finally {
            setSessionFlowValue(host.session, "_marketplaceListings", previousMarketplaceState)
        }
    }

    @Test
    fun favoriteWearablesListClearsFloatingDockAndRestoresBaselineWhenDockHides() {
        val host = testHost()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000009001")
        val firestormId = UUID.fromString("00000000-0000-4000-8000-000000009002")
        val favsId = UUID.fromString("00000000-0000-4000-8000-000000009003")
        val clothingId = UUID.fromString("00000000-0000-4000-8000-000000009004")

        val targets = mutableListOf<InventoryItem>()
        val links = mutableListOf<InventoryItem>()
        val count = 12
        lateinit var lastLinkId: UUID
        for (idx in 1..count) {
            val targetId = UUID.fromString("00000000-0000-4000-8000-0000000091%02d".format(idx))
            val linkId = UUID.fromString("00000000-0000-4000-8000-0000000092%02d".format(idx))
            val name = "Favorite Jacket %02d".format(idx)
            targets += InventoryItem(
                id = targetId,
                parentId = clothingId,
                name = name,
                assetType = 5,
                invType = 18,
                description = "",
                assetId = UUID.randomUUID(),
                flags = WearableType.JACKET.code,
                creationDate = 1000 + idx,
            )
            links += InventoryItem(
                id = linkId,
                parentId = favsId,
                name = name,
                assetType = 24,
                invType = 18,
                description = "",
                assetId = targetId,
                creationDate = 1000 + idx,
            )
            lastLinkId = linkId
        }
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                firestormId to InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                favsId to InventoryFolder(favsId, firestormId, "#Wearable Favorites", -1, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            ),
            items = mapOf(
                clothingId to targets,
                favsId to links,
            ),
            loaded = setOf(rootId, firestormId, favsId, clothingId),
        )
        val previousConnState = host.session.state.value
        val previousInv = host.session.inventory.value
        setSessionFlowValue(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlowValue(host.session, "_inventory", inv)
        host.setRlvaEnabled(false)

        var isWide by mutableStateOf(false)
        var baselineBottomPadding = 0.dp
        val lastCardTag = "outfits_favorites_card_$lastLinkId"

        try {
            composeRule.setContent {
                val boxWidth = if (isWide) 800.dp else 411.dp
                val boxHeight = if (isWide) 600.dp else 800.dp
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    baselineBottomPadding = LocalLinkpointDensity.current.sectionSpacing
                    Box(Modifier.size(width = boxWidth, height = boxHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = isWide,
                                viewportWidthDp = boxWidth,
                                selected = NavDestination.MORE,
                            ),
                        ) {
                            FavoriteWearablesTab(
                                host = host,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Compact portrait: scroll to sync footer (end of list) so last wearable card and footer clear floating dock.
            val _ = composeRule.onNodeWithTag("outfits_favorites_list")
                .performScrollToNode(hasTestTag("outfits_favorites_sync_footer"))
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
            val lastCardBounds = composeRule.onNodeWithTag(lastCardTag).getUnclippedBoundsInRoot()
            val syncFooterBounds = composeRule.onNodeWithTag("outfits_favorites_sync_footer").getUnclippedBoundsInRoot()
            assertTrue(
                "Last favorite wearable card bottom (${lastCardBounds.bottom}) must clear floating dock top (${dockBounds.top})",
                lastCardBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )
            assertTrue(
                "Favorites sync footer bottom (${syncFooterBounds.bottom}) must clear floating dock top (${dockBounds.top})",
                syncFooterBounds.bottom.value <= dockBounds.top.value + 1.0f,
            )

            // Wide mode hides floating dock: bottom padding returns to baseline sectionSpacing.
            composeRule.runOnUiThread { isWide = true }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("outfits_favorites_list")
                .performScrollToNode(hasTestTag("outfits_favorites_sync_footer"))
            composeRule.waitForIdle()

            val wideListBounds = composeRule.onNodeWithTag("outfits_favorites_list").getUnclippedBoundsInRoot()
            val wideFooterBounds = composeRule.onNodeWithTag("outfits_favorites_sync_footer").getUnclippedBoundsInRoot()
            val wideBottomGap = wideListBounds.bottom - wideFooterBounds.bottom
            assertEquals(
                "Wide mode Favorites list must keep baseline bottom padding ($baselineBottomPadding) without dock inset",
                baselineBottomPadding.value,
                wideBottomGap.value,
                2.0f,
            )
        } finally {
            setSessionFlowValue(host.session, "_inventory", previousInv)
            setSessionFlowValue(host.session, "_state", previousConnState)
        }
    }

    @Test
    fun groupDetailFoldedActionsClearFloatingDockWithoutDoublePaddingWhenUnfoldedOrDockHidden() {
        val host = testHost()
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000007777")
        val group = GroupInfo(
            id = groupId,
            name = "Linkpoint Builders Guild",
            acceptNotices = true,
            powers = 0L,
            listInProfile = true,
        )
        val notices = (1..15).map { idx ->
            GroupNoticeSummary(
                groupId = groupId,
                noticeId = UUID.fromString("00000000-0000-4000-8000-0000000078%02d".format(idx)),
                timestamp = 1_700_000_000L - idx * 60L,
                fromName = "Builder $idx",
                subject = "Notice $idx",
                hasAttachment = false,
                assetType = 0,
            )
        }
        val lastNoticeTag = "group_notice_row_${notices.last().noticeId}"

        var viewportWidth by mutableStateOf(411.dp)
        var viewportHeight by mutableStateOf(300.dp)
        var isCompactHeight by mutableStateOf(true)
        var baselineScreenBottomPadding = 0.dp

        composeRule.setContent {
            val uiScope = rememberCoroutineScope()
            val ctx = LocalContext.current
            val modals = remember { GroupsModalState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                baselineScreenBottomPadding = LocalLinkpointLook.current.densityTokens.screenContentPadding.calculateBottomPadding()
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = false,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.MORE,
                        ),
                    ) {
                        GroupDetailView(
                            host = host,
                            current = group,
                            activeGroupId = null,
                            profiles = emptyMap(),
                            titlesMap = emptyMap(),
                            rolesMap = emptyMap(),
                            roleMembersMap = emptyMap(),
                            membersMap = emptyMap(),
                            banListsMap = emptyMap(),
                            parcelsMap = emptyMap(),
                            accountingMap = emptyMap(),
                            knownNames = emptyMap(),
                            friendIds = emptySet(),
                            noticesMap = mapOf(groupId to notices),
                            liveNotices = emptyList(),
                            isConnected = false,
                            disconnectedMsg = "Disconnected",
                            titleUpdateFailedMsg = "Failed",
                            prefUpdateFailedMsg = "Failed",
                            roleTitleLoadFailedMsg = "Failed",
                            roleTitleLoadTimeoutMsg = "Timeout",
                            rolesLoadFailedMsg = "Failed",
                            rolesLoadTimeoutMsg = "Timeout",
                            runGroupInlineSessionAction = { _, _ -> },
                            showMemberSnackbar = {},
                            uiScope = uiScope,
                            ctx = ctx,
                            modals = modals,
                            initialTab = GroupDetailTab.NOTICES,
                            onBack = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Folded mode (< 280dp content height, < 560dp width): dock stays visible and folded footer buttons clear dock.
        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag("group_open_chat_$groupId"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag("group_activate_tag"))
        composeRule.waitForIdle()

        val foldedDockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val foldedChatBounds = composeRule.onNodeWithTag("group_open_chat_$groupId").getUnclippedBoundsInRoot()
        val foldedTagBounds = composeRule.onNodeWithTag("group_activate_tag").getUnclippedBoundsInRoot()
        assertTrue(
            "Folded Group Chat button bottom (${foldedChatBounds.bottom}) must clear floating dock top (${foldedDockBounds.top})",
            foldedChatBounds.bottom.value <= foldedDockBounds.top.value + 1.0f,
        )
        assertTrue(
            "Folded Activate Tag button bottom (${foldedTagBounds.bottom}) must clear floating dock top (${foldedDockBounds.top})",
            foldedTagBounds.bottom.value <= foldedDockBounds.top.value + 1.0f,
        )

        // 2. Unfolded mode (411x800dp portrait): pinned bottomActionsBar clears dock and LazyColumn adds NO duplicate dock padding.
        composeRule.runOnUiThread {
            viewportWidth = 411.dp
            viewportHeight = 800.dp
            isCompactHeight = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag(lastNoticeTag))
        composeRule.waitForIdle()

        val portraitDockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val pinnedChatBounds = composeRule.onNodeWithTag("group_open_chat_$groupId").getUnclippedBoundsInRoot()
        val pinnedTagBounds = composeRule.onNodeWithTag("group_activate_tag").getUnclippedBoundsInRoot()
        assertTrue(
            "Pinned Group Chat button bottom (${pinnedChatBounds.bottom}) must clear floating dock top (${portraitDockBounds.top})",
            pinnedChatBounds.bottom.value <= portraitDockBounds.top.value + 1.0f,
        )
        assertTrue(
            "Pinned Activate Tag button bottom (${pinnedTagBounds.bottom}) must clear floating dock top (${portraitDockBounds.top})",
            pinnedTagBounds.bottom.value <= portraitDockBounds.top.value + 1.0f,
        )

        val unfoldedListBounds = composeRule.onNodeWithTag("group_detail_list").getUnclippedBoundsInRoot()
        val lastNoticeBounds = composeRule.onNodeWithTag(lastNoticeTag).getUnclippedBoundsInRoot()
        val unfoldedBottomGap = unfoldedListBounds.bottom - lastNoticeBounds.bottom
        assertEquals(
            "Unfolded GroupDetailView LazyColumn must keep baseline bottom padding ($baselineScreenBottomPadding) with zero duplicate dock padding",
            baselineScreenBottomPadding.value,
            unfoldedBottomGap.value,
            2.0f,
        )

        // 3. Dock hidden in compact-height landscape (640x260dp): rail hides dock and folded list keeps baseline padding.
        composeRule.runOnUiThread {
            viewportWidth = 640.dp
            viewportHeight = 260.dp
            isCompactHeight = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag("group_activate_tag"))
        composeRule.waitForIdle()

        val landscapeListBounds = composeRule.onNodeWithTag("group_detail_list").getUnclippedBoundsInRoot()
        val landscapeTagBounds = composeRule.onNodeWithTag("group_activate_tag").getUnclippedBoundsInRoot()
        val landscapeBottomGap = landscapeListBounds.bottom - landscapeTagBounds.bottom
        assertTrue(
            "Compact-height landscape folded actions must not include extra dock inset (gap=$landscapeBottomGap)",
            landscapeBottomGap < 48.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun polishedDockOuterTabsClearCapsuleEndcapsAcrossAllDensitiesAndFontScales() {
        val viewportWidth = 360.dp
        val viewportHeight = 800.dp
        var activeDensity by mutableStateOf(DensityProfile.COMPACT)
        var activeFontScale by mutableFloatStateOf(1.0f)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val layout = polishedPack.copy(densityProfile = activeDensity)
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = viewportWidth,
                                snack = remember { SnackbarHostState() },
                                host = testHost(),
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                compactItems = listOf(
                                    NavDestination.CHAT,
                                    NavDestination.FRIENDS,
                                    NavDestination.MAP,
                                    NavDestination.WORLD,
                                    NavDestination.INVENTORY,
                                    NavDestination.MORE,
                                ),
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
            for (fontScale in listOf(1.5f, 2.0f)) {
                val label = "$densityProfile/${fontScale}x"
                composeRule.runOnIdle {
                    activeDensity = densityProfile
                    activeFontScale = fontScale
                    selectedDestination = NavDestination.CHAT
                }
                composeRule.waitForIdle()

                val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
                val expectedClearance = 6.dp

                val chatBounds = composeRule.onNodeWithTag("nav_tab_chat").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: CHAT tab left (${chatBounds.left}) must honor 6.dp dock inset (${dockBounds.left} + $expectedClearance)",
                    chatBounds.left - dockBounds.left >= expectedClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: CHAT tab touch target must preserve >= 48dp size (width=${chatBounds.width}, height=${chatBounds.height})",
                    chatBounds.width >= 47.5.dp && chatBounds.height >= 47.5.dp,
                )

                val endChevronBounds = composeRule
                    .onNodeWithTag("adaptive_nav_overflow_end_chevron")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: end overflow chevron (${dockBounds.right - endChevronBounds.right}) must honor 6.dp dock inset ($expectedClearance)",
                    dockBounds.right - endChevronBounds.right >= expectedClearance - 0.5.dp,
                )

                composeRule.runOnIdle {
                    selectedDestination = NavDestination.MORE
                }
                composeRule.waitForIdle()

                val moreBounds = composeRule.onNodeWithTag("nav_tab_more").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: MORE tab right (${moreBounds.right}) must honor 6.dp dock inset (${dockBounds.right} - $expectedClearance)",
                    dockBounds.right - moreBounds.right >= expectedClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: MORE tab touch target must preserve >= 48dp size (width=${moreBounds.width}, height=${moreBounds.height})",
                    moreBounds.width >= 47.5.dp && moreBounds.height >= 47.5.dp,
                )

                val startChevronBounds = composeRule
                    .onNodeWithTag("adaptive_nav_overflow_start_chevron")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: start overflow chevron (${startChevronBounds.left - dockBounds.left}) must honor 6.dp dock inset ($expectedClearance)",
                    startChevronBounds.left - dockBounds.left >= expectedClearance - 0.5.dp,
                )
            }
        }
    }

    @Test
    fun polishedDockOverflowChevronsAndTabsClearCapsuleRimInBookPostureAndRtl() {
        var viewportWidth by mutableStateOf(360.dp)
        var viewportHeight by mutableStateOf(800.dp)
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
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = viewportWidth,
                                snack = remember { SnackbarHostState() },
                                host = testHost(),
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                layout = polishedPack,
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

        data class OverflowCase(
            val label: String,
            val width: Dp,
            val height: Dp,
            val fontScale: Float,
            val direction: LayoutDirection,
            val book: Boolean,
        )
        val cases = listOf(
            OverflowCase("360dp_rtl_2.0x", 360.dp, 800.dp, 2.0f, LayoutDirection.Rtl, false),
            OverflowCase("600dp_foldable_book_1.0x", 600.dp, 700.dp, 1.0f, LayoutDirection.Ltr, true),
            OverflowCase("600dp_foldable_book_1.5x", 600.dp, 700.dp, 1.5f, LayoutDirection.Ltr, true),
        )
        for (case in cases) {
            composeRule.runOnIdle {
                viewportWidth = case.width
                viewportHeight = case.height
                activeFontScale = case.fontScale
                activeDirection = case.direction
                isBookPosture = case.book
                selectedDestination = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
            val expectedClearance = 6.dp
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
    fun polishedDockReservesStableOverflowGuttersWithoutFirstPixelJumpOrDoubleInset() {
        var viewportWidth by mutableStateOf(360.dp)
        var viewportHeight by mutableStateOf(800.dp)
        var activeFontScale by mutableFloatStateOf(1.5f)
        var isBookPosture by mutableStateOf(false)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var measuredDensity by mutableStateOf(Density(1f))

        RuntimeEnvironment.setQualifiers("w600dp-h800dp-port")
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            measuredDensity = baseDensity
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
                LocalWindowPosture provides bookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = viewportWidth,
                                snack = remember { SnackbarHostState() },
                                host = testHost(),
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                compactItems = listOf(
                                    NavDestination.CHAT,
                                    NavDestination.FRIENDS,
                                    NavDestination.MAP,
                                    NavDestination.WORLD,
                                    NavDestination.INVENTORY,
                                    NavDestination.MORE,
                                ),
                                layout = polishedPack,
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

        data class DockCase(
            val label: String,
            val width: Dp,
            val height: Dp,
            val fontScale: Float,
            val book: Boolean,
        )
        val cases = listOf(
            DockCase("360dp_phone_1.5x", 360.dp, 800.dp, 1.5f, false),
            DockCase("600dp_book_1.0x", 600.dp, 700.dp, 1.0f, true),
        )
        val scrollMatcher = hasAnyAncestor(hasTestTag("shell_polished_dock")) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)

        for (case in cases) {
            composeRule.runOnIdle {
                viewportWidth = case.width
                viewportHeight = case.height
                activeFontScale = case.fontScale
                isBookPosture = case.book
                selectedDestination = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
            val expectedClearance = 6.dp
            val endGutterBounds = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed().getUnclippedBoundsInRoot()
            val reservedGutterWidth = endGutterBounds.width
            composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()

            val scrollViewportAtStart = composeRule.onNode(scrollMatcher).getUnclippedBoundsInRoot()
            val firstTabAtStart = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
            val startTabInset = firstTabAtStart.left - dockBounds.left
            assertTrue(
                "${case.label}: start tab inset ($startTabInset) must match single reserved gutter ($reservedGutterWidth) without double-insetting",
                abs(startTabInset.value - reservedGutterWidth.value) <= 1.0f,
            )
            assertTrue(
                "${case.label}: start tab inset ($startTabInset) must clear capsule rim ($expectedClearance)",
                startTabInset >= expectedClearance - 0.5.dp,
            )

            // Scroll by 1px to trigger start overflow gutter and verify 0dp tab-strip jump and constant viewport width.
            var scrolled = false
            composeRule.runOnUiThread {
                val scrollNode = composeRule.onNode(scrollMatcher).fetchSemanticsNode()
                scrolled = scrollNode.config[SemanticsActions.ScrollBy].action?.invoke(1f, 0f) == true
            }
            assertTrue("${case.label}: expected 1px horizontal scroll to succeed", scrolled)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()
            val scrollViewportMidScroll = composeRule.onNode(scrollMatcher).getUnclippedBoundsInRoot()
            val firstTabAfterOnePx = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
            val onePxDp = with(measuredDensity) { 1f.toDp() }
            val expectedFirstTabLeft = firstTabAtStart.left - onePxDp
            assertTrue(
                "${case.label}: first scroll pixel must not jump tab strip (before=${firstTabAtStart.left}, after=${firstTabAfterOnePx.left}, expected=$expectedFirstTabLeft)",
                abs(firstTabAfterOnePx.left.value - expectedFirstTabLeft.value) <= 1.0f,
            )
            assertTrue(
                "${case.label}: scroll viewport width must stay constant mid-scroll (start=${scrollViewportAtStart.width}, mid=${scrollViewportMidScroll.width})",
                abs(scrollViewportMidScroll.width.value - scrollViewportAtStart.width.value) <= 0.5f,
            )
            assertTrue(
                "${case.label}: scroll viewport left edge must stay constant mid-scroll (start=${scrollViewportAtStart.left}, mid=${scrollViewportMidScroll.left})",
                abs(scrollViewportMidScroll.left.value - scrollViewportAtStart.left.value) <= 0.5f,
            )

            // Select last destination so dock scrolls to end; verify constant viewport width and no double-insetting at end.
            composeRule.runOnIdle {
                selectedDestination = NavDestination.MORE
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertIsDisplayed()
            composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()
            val scrollViewportAtEnd = composeRule.onNode(scrollMatcher).getUnclippedBoundsInRoot()
            val lastTabAtEnd = composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").getUnclippedBoundsInRoot()
            val endTabInset = dockBounds.right - lastTabAtEnd.right
            assertTrue(
                "${case.label}: scroll viewport width must stay constant at scroll end (start=${scrollViewportAtStart.width}, end=${scrollViewportAtEnd.width})",
                abs(scrollViewportAtEnd.width.value - scrollViewportAtStart.width.value) <= 0.5f,
            )
            assertTrue(
                "${case.label}: end tab inset ($endTabInset) must match single reserved gutter ($reservedGutterWidth) without double-insetting",
                abs(endTabInset.value - reservedGutterWidth.value) <= 1.0f,
            )
            assertTrue(
                "${case.label}: end tab inset ($endTabInset) must clear capsule rim ($expectedClearance)",
                endTabInset >= expectedClearance - 0.5.dp,
            )
        }
    }

    @Test
    fun compactActiveAudioMiniPlayerClearsPolishedDockAndNavBarWithInteractive48DpControls() {
        val host = testHost()
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-polished-compact",
                title = "Polished Compact Audio Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "First paragraph.\n\nSecond paragraph.\n\nThird paragraph.",
            ),
        )
        try {
            lateinit var hostView: View
            val viewportWidth = 411.dp
            val viewportHeight = 800.dp
            var bottomChromeHeightDp = 0.dp

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = viewportWidth),
                        ) {
                            bottomChromeHeightDp = LocalShellBottomChromeHeightDp.current
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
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

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val miniPlayerBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertFalse(
                "Polished dock ($dockBounds) and mini-player ($miniPlayerBounds) must not intersect",
                rectsIntersect(dockBounds, miniPlayerBounds),
            )
            assertTrue(
                "Polished dock bottom (${dockBounds.bottom}) must sit above mini-player top (${miniPlayerBounds.top})",
                dockBounds.bottom <= miniPlayerBounds.top + 1.dp,
            )
            assertTrue(
                "Mini-player bottom (${miniPlayerBounds.bottom}) must clear 48.dp navBar (max=${viewportHeight - 48.dp})",
                miniPlayerBounds.bottom <= viewportHeight - 48.dp + 1.dp,
            )
            assertTrue(
                "LocalShellBottomChromeHeightDp ($bottomChromeHeightDp) must stay positive while mini-player is active",
                bottomChromeHeightDp > 0.dp,
            )

            val _ = composeRule.onNodeWithTag("document_audio_mini_play_pause")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertTrue(
                "Play/Pause tap must toggle playback state to paused",
                host.documentAudioReader.state.value.isPaused,
            )

            val _ = composeRule.onNodeWithTag("document_audio_mini_next")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Next paragraph tap must advance paragraph index",
                1,
                host.documentAudioReader.state.value.currentParagraphIndex,
            )

            val _ = composeRule.onNodeWithTag("document_audio_mini_close")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                !host.documentAudioReader.state.value.isActive
            }
            composeRule.waitForIdle()
            assertEquals(
                "LocalShellBottomChromeHeightDp must return to 0.dp once audio stops",
                0.dp,
                bottomChromeHeightDp,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }

    @Test
    fun snackbarClearsPolishedDockAndActiveMiniPlayerWithoutDoubleNavPadding() {
        val host = testHost()
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-polished-snack",
                title = "Snackbar Audio Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Paragraph one.\n\nParagraph two.",
            ),
        )
        try {
            lateinit var hostView: View
            val viewportWidth = 411.dp
            val viewportHeight = 800.dp

            composeRule.setContent {
                hostView = LocalView.current
                val snack = remember { SnackbarHostState() }
                LaunchedEffect(snack) {
                    val _ = snack.showSnackbar(
                        message = "Audio active snackbar",
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = viewportWidth, snack = snack),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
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

            val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val miniPlayerBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertFalse(
                "Snackbar ($snackbarBounds) must not intersect floating dock ($dockBounds)",
                rectsIntersect(snackbarBounds, dockBounds),
            )
            assertFalse(
                "Snackbar ($snackbarBounds) must not intersect mini-player ($miniPlayerBounds)",
                rectsIntersect(snackbarBounds, miniPlayerBounds),
            )
            assertTrue(
                "Snackbar bottom (${snackbarBounds.bottom}) must sit above floating dock top (${dockBounds.top})",
                snackbarBounds.bottom <= dockBounds.top + 1.dp,
            )
            val gapAboveDock = dockBounds.top - snackbarBounds.bottom
            assertTrue(
                "Snackbar gap above floating dock ($gapAboveDock) must not double-pad 48.dp navBar",
                gapAboveDock <= 24.dp,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }

    @Test
    fun wideStartRailPolishedGlassMiniPlayerClearsNavBarWhenSoftKeyBarHidden() {
        val host = testHost()
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-polished-wide-rail",
                title = "Wide Rail Audio Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Paragraph one.\n\nParagraph two.",
            ),
        )
        try {
            lateinit var hostView: View
            val viewportWidth = 840.dp
            val viewportHeight = 600.dp

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = true,
                                viewportWidthDp = viewportWidth,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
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

            val _ = composeRule.onNodeWithTag("shell_polished_rail").assertIsDisplayed()
            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val miniPlayerBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Wide start-rail mini-player bottom (${miniPlayerBounds.bottom}) must clear 48.dp navBar (max=${viewportHeight - 48.dp})",
                miniPlayerBounds.bottom <= viewportHeight - 48.dp + 1.dp,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }

    @Test
    fun bookPosturePolishedDockAndActiveMiniPlayerStayClampedToLeadingPaneWithoutOverlap() {
        RuntimeEnvironment.setQualifiers("w720dp-h800dp-port")
        val host = testHost()
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-polished-book",
                title = "Book Posture Audio Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Paragraph one.\n\nParagraph two.",
            ),
        )
        try {
            var activeDirection by mutableStateOf(LayoutDirection.Ltr)
            var densityScale = 1f
            val viewportWidth = 720.dp
            val viewportHeight = 800.dp

            composeRule.setContent {
                densityScale = LocalDensity.current.density
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = (350f * densityScale).toInt(),
                        top = 0,
                        right = (370f * densityScale).toInt(),
                        bottom = (800f * densityScale).toInt(),
                    ),
                )
                CompositionLocalProvider(
                    LocalWindowPosture provides bookPosture,
                    LocalLayoutDirection provides activeDirection,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                        Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.BOTTOM_DOCK,
                                state = makeState(
                                    isWide = false,
                                    viewportWidthDp = viewportWidth,
                                ),
                            ) {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
            }
            composeRule.waitForIdle()

            // LTR: both dock and mini-player stay in leading pane [0..350dp] and do not overlap.
            val ltrDockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val ltrMiniBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertFalse(
                "BOOK LTR dock ($ltrDockBounds) and mini-player ($ltrMiniBounds) must not intersect",
                rectsIntersect(ltrDockBounds, ltrMiniBounds),
            )
            assertTrue(
                "BOOK LTR dock ($ltrDockBounds) must stay <= 350dp hinge",
                ltrDockBounds.right.value <= 351.5f,
            )
            assertTrue(
                "BOOK LTR mini-player ($ltrMiniBounds) must stay <= 350dp hinge",
                ltrMiniBounds.right.value <= 351.5f,
            )

            // RTL: both mirror to leading pane [370..720dp] and do not overlap.
            composeRule.runOnUiThread {
                activeDirection = LayoutDirection.Rtl
            }
            composeRule.waitForIdle()
            val rtlDockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val rtlMiniBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertFalse(
                "BOOK RTL dock ($rtlDockBounds) and mini-player ($rtlMiniBounds) must not intersect",
                rectsIntersect(rtlDockBounds, rtlMiniBounds),
            )
            assertTrue(
                "BOOK RTL dock ($rtlDockBounds) must stay >= 370dp hinge",
                rtlDockBounds.left.value >= 368.5f,
            )
            assertTrue(
                "BOOK RTL mini-player ($rtlMiniBounds) must stay >= 370dp hinge",
                rtlMiniBounds.left.value >= 368.5f,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }

    @Test
    fun radialPieMenuClearsFloatingPolishedDockAndRemainsClickable() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        val selectedActions = mutableListOf<RadialPieAction>()
        var moreActionsClicks = 0
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            val density = LocalDensity.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(viewportWidthDp = viewportWidth),
                    ) {
                        WorldRadialPieMenuContent(
                            targetName = "Dockside Lamp",
                            anchorXPx = with(density) { (viewportWidth * 0.5f).toPx() },
                            anchorYPx = with(density) { (viewportHeight - 16.dp).toPx() },
                            slices = slices,
                            onSelectAction = { selectedActions += it },
                            onMoreActions = { moreActionsClicks++ },
                            onDismiss = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
        val scrimBounds = composeRule.onNodeWithTag("world_radial_scrim").getUnclippedBoundsInRoot()
        assertEquals(0f, scrimBounds.left.value, 1.0f)
        assertEquals(viewportWidth.value, scrimBounds.right.value, 1.0f)
        assertEquals(viewportHeight.value, scrimBounds.bottom.value, 1.0f)
        assertTrue(
            "Radial scrim bottom (${scrimBounds.bottom}) must extend behind floating dock top (${dockBounds.top})",
            scrimBounds.bottom > dockBounds.top,
        )

        val ringBounds = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed().getUnclippedBoundsInRoot()
        val moreBounds = composeRule.onNodeWithTag("world_radial_more_actions").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertFalse(
            "Radial ring ($ringBounds) must not overlap shell_polished_dock ($dockBounds)",
            rectsIntersect(ringBounds, dockBounds),
        )
        assertTrue(
            "Radial ring bottom (${ringBounds.bottom}) must stay above shell_polished_dock top (${dockBounds.top})",
            ringBounds.bottom <= dockBounds.top + 1.dp,
        )
        assertFalse(
            "More Actions pill ($moreBounds) must not overlap shell_polished_dock ($dockBounds)",
            rectsIntersect(moreBounds, dockBounds),
        )
        assertTrue(
            "More Actions pill bottom (${moreBounds.bottom}) must stay above radial ring top (${ringBounds.top})",
            moreBounds.bottom <= ringBounds.top + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("world_radial_more_actions").assertIsEnabled().performClick()
        val _ = composeRule.onNodeWithTag("world_radial_slice_inspect").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, moreActionsClicks)
        assertEquals(listOf(RadialPieAction.INSPECT), selectedActions)
    }

    @Test
    fun systemDialogSheetAndMacroReplayBannerClearFloatingDockWhenImeClosed() {
        val host = testHost()
        val session = host.session
        val alert = NotificationRecord(
            id = "alert:polished-dock:${UUID.randomUUID()}",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            subtitle = "Estate",
            body = "Parcel access rules updated for this region.",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            modal = true,
        )
        val runningMacro = ScriptDialogMacroReplayState.Running(
            macroName = "Dock Clearance Macro",
            objectId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
            steps = listOf(
                ScriptDialogMacroStep(kind = ScriptDialogMacroStepKind.BUTTON, value = "Next"),
                ScriptDialogMacroStep(kind = ScriptDialogMacroStepKind.BUTTON, value = "Confirm"),
            ),
            currentStepIndex = 0,
            waitingForNextDialog = true,
            stepStartedAtMs = 1_700_000_000_000L,
        )

        setSessionFlowValue(session, "_notifications", listOf(alert))
        setSessionFlowValue(session, "_scriptDialogMacroReplay", runningMacro)
        lateinit var hostView: View
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp

        try {
            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = viewportWidth),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                SystemDialogSheetHost(
                                    host = host,
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                )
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

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val sheetBounds = composeRule.onNodeWithTag("simulator_alert_sheet")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val dismissBounds = composeRule.onNodeWithTag("simulator_alert_dismiss")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "System dialog sheet bottom (${sheetBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                sheetBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "System dialog dismiss action bottom (${dismissBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                dismissBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "System dialog dismiss action ($dismissBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(dismissBounds, dockBounds),
            )

            // Dismissing the active dialog reveals the running ScriptDialogMacroReplayBanner,
            // whose Stop button must also sit cleanly above shell_polished_dock.
            setSessionFlowValue(session, "_notifications", emptyList<NotificationRecord>())
            composeRule.waitForIdle()

            val bannerBounds = composeRule.onNodeWithTag("script_dialog_macro_replay_status")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val stopBounds = composeRule.onNodeWithTag("script_dialog_macro_stop")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Macro replay banner bottom (${bannerBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                bannerBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "Macro replay stop button bottom (${stopBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                stopBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "Macro replay stop button ($stopBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(stopBounds, dockBounds),
            )
        } finally {
            setSessionFlowValue(session, "_notifications", emptyList<NotificationRecord>())
            setSessionFlowValue(session, "_scriptDialogMacroReplay", ScriptDialogMacroReplayState.Idle)
        }
    }

    @Test
    fun systemDialogSheetClearsImeWithoutDoublePaddingAndHonorsWideRail() {
        val host = testHost()
        val session = host.session
        val alert = NotificationRecord(
            id = "alert:polished-ime-wide:${UUID.randomUUID()}",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            subtitle = "Estate",
            body = "Testing IME and wide-rail clearance.",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            modal = true,
        )
        setSessionFlowValue(session, "_notifications", listOf(alert))
        lateinit var hostView: View
        var isWide by mutableStateOf(false)
        val viewportHeight = 800.dp

        try {
            composeRule.setContent {
                hostView = LocalView.current
                val viewportWidth = if (isWide) 840.dp else 411.dp
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = isWide,
                                viewportWidthDp = viewportWidth,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                SystemDialogSheetHost(
                                    host = host,
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                )
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // IME open hides shell_polished_dock and resets LocalShellOverlayInsets bottom to 0.dp,
            // so the sheet sits flush above the 260dp IME without double-counting dock height.
            val density = hostView.resources.displayMetrics.density
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    navBottom = (48f * density).toInt(),
                    imeBottom = (260f * density).toInt(),
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val sheetImeBounds = composeRule.onNodeWithTag("simulator_alert_sheet")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val expectedImeTop = viewportHeight - 260.dp
            assertTrue(
                "Sheet bottom with IME open (${sheetImeBounds.bottom}) must clear 260dp IME ($expectedImeTop)",
                sheetImeBounds.bottom <= expectedImeTop + 1.dp,
            )
            assertTrue(
                "Sheet bottom with IME open (${sheetImeBounds.bottom}) must not double-pad dock above IME ($expectedImeTop)",
                sheetImeBounds.bottom >= expectedImeTop - 16.dp,
            )

            // Wide mode (useStartRail = true) with IME closed hides dock and reserves only the 48dp nav bar.
            composeRule.runOnUiThread {
                isWide = true
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    navBottom = (48f * density).toInt(),
                    imeBottom = 0,
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_polished_rail").assertIsDisplayed()
            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val sheetWideBounds = composeRule.onNodeWithTag("simulator_alert_sheet")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val expectedNavTop = viewportHeight - 48.dp
            assertTrue(
                "Wide-rail sheet bottom (${sheetWideBounds.bottom}) must clear 48dp nav bar ($expectedNavTop)",
                sheetWideBounds.bottom <= expectedNavTop + 1.dp,
            )
            assertTrue(
                "Wide-rail sheet bottom (${sheetWideBounds.bottom}) must not add floating dock padding above nav bar ($expectedNavTop)",
                sheetWideBounds.bottom >= expectedNavTop - 16.dp,
            )
        } finally {
            setSessionFlowValue(session, "_notifications", emptyList<NotificationRecord>())
        }
    }

    @Test
    fun systemDialogSheetInBookPostureWithLeadingPaneDockDoesNotOverPadTrailingPane() {
        RuntimeEnvironment.setQualifiers("w720dp-h800dp-port")
        val host = testHost()
        val session = host.session
        val alert = NotificationRecord(
            id = "alert:polished-book:${UUID.randomUUID()}",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            subtitle = "Estate",
            body = "Testing BOOK posture trailing-pane placement.",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            modal = true,
        )
        setSessionFlowValue(session, "_notifications", listOf(alert))
        val viewportWidth = 720.dp
        val viewportHeight = 800.dp
        var leadingPaneDockOnly = false

        try {
            composeRule.setContent {
                val densityScale = LocalDensity.current.density
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = (350f * densityScale).toInt(),
                        top = 0,
                        right = (370f * densityScale).toInt(),
                        bottom = (800f * densityScale).toInt(),
                    ),
                )
                CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                        Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.BOTTOM_DOCK,
                                state = makeState(
                                    isWide = false,
                                    viewportWidthDp = viewportWidth,
                                ),
                            ) {
                                leadingPaneDockOnly = LocalShellLeadingPaneBottomDock.current
                                Box(Modifier.fillMaxSize()) {
                                    SystemDialogSheetHost(
                                        host = host,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            assertTrue(
                "BOOK posture PolishedGlassShell must publish LocalShellLeadingPaneBottomDock = true",
                leadingPaneDockOnly,
            )
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val sheetBounds = composeRule.onNodeWithTag("simulator_alert_sheet")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "BOOK LTR dock ($dockBounds) must stay in leading pane (<= 350dp)",
                dockBounds.right.value <= 351.5f,
            )
            assertTrue(
                "BOOK LTR system dialog sheet ($sheetBounds) must stay in trailing pane (>= 370dp)",
                sheetBounds.left.value >= 368.5f,
            )
            assertTrue(
                "Trailing-pane sheet bottom (${sheetBounds.bottom}) must not reserve leading-pane dock padding (dock top=${dockBounds.top})",
                sheetBounds.bottom > dockBounds.top,
            )
        } finally {
            setSessionFlowValue(session, "_notifications", emptyList<NotificationRecord>())
        }
    }

    @Test
    fun linkpointStateBlockOptInClearsFloatingDockAndDefaultKeepsInlineSpacing() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val viewportWidth = 360.dp
        val viewportHeight = 460.dp
        var optInClearance by mutableStateOf(true)
        var isWide by mutableStateOf(false)

        try {
            composeRule.setContent {
                val width = if (isWide) 840.dp else viewportWidth
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = width, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = isWide,
                                viewportWidthDp = width,
                            ),
                        ) {
                            LinkpointStateBlock(
                                title = "No items yet",
                                message = "This full-screen state block has a long description so its action button sits near the lower edge on compact viewports.",
                                actionLabel = "Create item",
                                onAction = {},
                                applyShellOverlayBottomPadding = optInClearance,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("test_state_block_host"),
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Opt-in enabled under PolishedGlassShell keeps card and CTA strictly above floating dock.
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val optInCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta").performScrollTo()
            composeRule.waitForIdle()
            val optInCtaBounds = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Opt-in state block card bottom (${optInCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                optInCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "Opt-in state block CTA bottom (${optInCtaBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                optInCtaBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "Opt-in state block CTA ($optInCtaBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(optInCtaBounds, dockBounds),
            )

            // Default (applyShellOverlayBottomPadding = false) preserves inline spacing without dock padding.
            composeRule.runOnUiThread { optInClearance = false }
            composeRule.waitForIdle()
            val defaultCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Opt-in clearance card center (${(optInCardBounds.top + optInCardBounds.bottom) / 2}) must shift above default inline card center (${(defaultCardBounds.top + defaultCardBounds.bottom) / 2})",
                (optInCardBounds.top + optInCardBounds.bottom) < (defaultCardBounds.top + defaultCardBounds.bottom) - 10.dp,
            )

            // When dock hides in wide mode, LocalShellOverlayInsets drops to 0.dp so opt-in adds no extra bottom gap.
            composeRule.runOnUiThread {
                isWide = true
                optInClearance = true
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val wideOptInCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            composeRule.runOnUiThread { optInClearance = false }
            composeRule.waitForIdle()
            val wideDefaultCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(
                "Wide mode with hidden dock must produce identical bottom position with or without opt-in",
                wideDefaultCardBounds.bottom.value,
                wideOptInCardBounds.bottom.value,
                1.0f,
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun groupsEmptyStateScrollsAndClearsFloatingDockAtCompactViewportAndLargeFontScale() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.8f)
        val host = testHost()
        val session = host.session
        val previousGroups = session.groups.value
        val previousNotices = session.groupNotices.value
        setSessionFlowValue(session, "_groups", emptyList<GroupInfo>())
        setSessionFlowValue(session, "_groupNotices", emptyList<GroupNotice>())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        val viewportWidth = 360.dp
        val viewportHeight = 480.dp

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.GROUPS,
                            ),
                        ) {
                            GroupsScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("group_create_button").performScrollTo()
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val createButtonBounds = composeRule.onNodeWithTag("group_create_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "group_create_button bottom (${createButtonBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                createButtonBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "group_create_button ($createButtonBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(createButtonBounds, dockBounds),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            setSessionFlowValue(session, "_groups", previousGroups)
            setSessionFlowValue(session, "_groupNotices", previousNotices)
        }
    }

    @Test
    fun chatImAndGroupEmptyStatesClearFloatingDockAtCompactViewport() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val host = testHost()
        val session = host.session
        val previousChat = session.chat.value
        val previousGroups = session.groups.value
        val previousActiveSessions = session.activeGroupSessions.value
        setSessionFlowValue(session, "_chat", emptyList<ChatEntry>())
        setSessionFlowValue(session, "_groups", emptyList<GroupInfo>())
        setSessionFlowValue(session, "_activeGroupSessions", emptySet<UUID>())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        val viewportWidth = 360.dp
        val viewportHeight = 520.dp

        try {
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
                            ChatScreen(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            val _ = composeRule.onNodeWithTag("im_empty_state").assertIsDisplayed()
            val imCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("linkpoint_state_block_secondary_cta").performScrollTo()
            composeRule.waitForIdle()
            val imSecondaryCtaBounds = composeRule.onNodeWithTag("linkpoint_state_block_secondary_cta")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "im_empty_state card bottom (${imCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                imCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "im_empty_state CTA bottom (${imSecondaryCtaBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                imSecondaryCtaBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "im_empty_state CTA ($imSecondaryCtaBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(imSecondaryCtaBounds, dockBounds),
            )

            // Switch to empty group chat and verify group_empty_state clears floating dock.
            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("group_empty_state").assertIsDisplayed()
            val groupCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta").performScrollTo()
            composeRule.waitForIdle()
            val groupPrimaryCtaBounds = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "group_empty_state card bottom (${groupCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                groupCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "group_empty_state CTA bottom (${groupPrimaryCtaBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                groupPrimaryCtaBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "group_empty_state CTA ($groupPrimaryCtaBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(groupPrimaryCtaBounds, dockBounds),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            setSessionFlowValue(session, "_chat", previousChat)
            setSessionFlowValue(session, "_groups", previousGroups)
            setSessionFlowValue(session, "_activeGroupSessions", previousActiveSessions)
        }
    }

    @Test
    fun experiencesEmptyStateClearsFloatingDockAtCompactViewport() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val host = testHost()
        val viewportWidth = 360.dp
        val viewportHeight = 640.dp

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.MORE,
                            ),
                        ) {
                            ExperiencesScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("experiences_empty_state").assertIsDisplayed()
            val cardTag = if (composeRule.onAllNodesWithTag("linkpoint_state_block_offline").fetchSemanticsNodes().isNotEmpty()) {
                "linkpoint_state_block_offline"
            } else {
                "linkpoint_state_block_empty"
            }
            val stateCardBounds = composeRule.onNodeWithTag(cardTag)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "experiences_empty_state card bottom (${stateCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                stateCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "experiences_empty_state card ($stateCardBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(stateCardBounds, dockBounds),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun marketplaceNotMerchantCardAndEmptyStateClearFloatingDockAtLargeFontScale() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.8f)
        val host = testHost()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000008801")
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        val previousMarketplaceState = host.session.marketplaceListings.value
        setSessionFlowValue(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.NOT_MERCHANT,
                listings = emptyList(),
                isLoading = false,
            ),
        )

        val viewportWidth = 360.dp
        val viewportHeight = 500.dp

        try {
            composeRule.setContent {
                val uiScope = rememberCoroutineScope()
                val snack = remember { SnackbarHostState() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.INVENTORY,
                                snack = snack,
                            ),
                        ) {
                            MarketplaceListingsView(
                                host = host,
                                inv = inv,
                                isConnected = false,
                                searchQuery = "",
                                onSearchQueryChange = {},
                                uiScope = uiScope,
                                snack = snack,
                                onOpenWebUrl = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            val _ = composeRule.onNodeWithTag("marketplace_register_button").performScrollTo()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("marketplace_not_merchant_card")
                .assertIsDisplayed()
            val registerButtonBounds = composeRule.onNodeWithTag("marketplace_register_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "marketplace_register_button bottom (${registerButtonBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                registerButtonBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "marketplace_register_button ($registerButtonBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(registerButtonBounds, dockBounds),
            )

            // Switch to merchant empty state and verify marketplace_empty_state clears floating dock.
            setSessionFlowValue(
                host.session,
                "_marketplaceListings",
                MarketplaceListingsState(
                    merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                    listings = emptyList(),
                    isLoading = false,
                ),
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("marketplace_empty_state").assertIsDisplayed()
            val emptyCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "marketplace_empty_state card bottom (${emptyCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                emptyCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "marketplace_empty_state card ($emptyCardBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(emptyCardBounds, dockBounds),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            setSessionFlowValue(host.session, "_marketplaceListings", previousMarketplaceState)
        }
    }

    private fun rectsIntersect(a: DpRect, b: DpRect): Boolean = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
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
