package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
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
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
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
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishedGlassShellOverlayComposeRobolectricPart3Test {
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
