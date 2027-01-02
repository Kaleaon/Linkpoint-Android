package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.TonalSurfaceTier
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedCard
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
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class M3ExpressiveShellSurfaceContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun normalContrastDarkBodySheetPreservesBackgroundAndSeparatesFromDock() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertNormalContrastBodyAndCardTonalHierarchy(paletteKey = "material_design_dark")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun normalContrastLightBodySheetPreservesBackgroundAndSeparatesFromDock() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-notnight")
        assertNormalContrastBodyAndCardTonalHierarchy(paletteKey = "material_design")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun normalContrastMaterialYouTopLevelCardReceivesBaseTier() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertNormalContrastBodyAndCardTonalHierarchy(paletteKey = Palettes.MATERIAL_YOU.key)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun highContrastBodySheetRendersWithoutOuterBorderOnMoreDestination() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertHighContrastBodySheetBorderless(destination = NavDestination.MORE)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun highContrastBodySheetRendersWithoutOuterBorderOnWorldDestination() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertHighContrastBodySheetBorderless(destination = NavDestination.WORLD)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun highContrastScrollableBottomDockRendersTopDividerWithoutFourSidedBorder() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var observedScheme: ColorScheme? = null

        composeRule.setContent {
            rootView = LocalView.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = true,
                ) {
                    observedScheme = MaterialTheme.colorScheme
                    val snackState = remember { SnackbarHostState() }
                    val shellState = ShellChromeState(
                        title = "Settings",
                        subtitle = "Material 3 Expressive",
                        balance = "L$ 0",
                        isWide = false,
                        snack = snackState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.MORE,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    )
                    M3ExpressiveShell(state = shellState) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG).assertIsDisplayed()
        val dockNode = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed().fetchSemanticsNode()
        assertFalse(
            "High-contrast scrollable M3ExpressiveShell dock must not carry a four-sided border modifier",
            hasBorderModifierInSubtree(dockNode.layoutInfo),
        )

        val cs = checkNotNull(observedScheme)
        val dockBitmap = captureNodeBitmap(checkNotNull(rootView), "shell_m3_expressive_dock")
        assertColorClose(
            message = "High-contrast scrollable dock bottom edge must render dock fill without outer bottom border",
            expected = cs.surfaceContainerHigh,
            actual = dockBitmap.pixelColor(dockBitmap.width / 2, dockBitmap.height - 1),
        )
        assertColorsDiffer(
            message = "High-contrast scrollable dock left edge must not render an outer high-contrast border stroke",
            first = dockBitmap.pixelColor(0, dockBitmap.height / 2),
            second = cs.outline,
        )
        assertColorsDiffer(
            message = "High-contrast scrollable dock right edge must not render an outer high-contrast border stroke",
            first = dockBitmap.pixelColor(dockBitmap.width - 1, dockBitmap.height / 2),
            second = cs.outline,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun normalContrastScrollableBottomDockOmitsTopDividerAndOuterBorder() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = false,
                ) {
                    val snackState = remember { SnackbarHostState() }
                    val shellState = ShellChromeState(
                        title = "Settings",
                        subtitle = "Material 3 Expressive",
                        balance = "L$ 0",
                        isWide = false,
                        snack = snackState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.MORE,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    )
                    M3ExpressiveShell(state = shellState) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockNode = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed().fetchSemanticsNode()
        composeRule.onNodeWithTag(M3_EXPRESSIVE_PORTRAIT_NAV_TOP_DIVIDER_TAG).assertDoesNotExist()
        assertFalse(
            "Normal-contrast scrollable M3ExpressiveShell dock must not carry a border modifier",
            hasBorderModifierInSubtree(dockNode.layoutInfo),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun scrollableBottomDockOverflowGutterMatchesSurfaceContainerHighInLtr() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertScrollableDockOverflowGutterBlendsWithDock(
            layoutDirection = LayoutDirection.Ltr,
            highContrast = false,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun scrollableBottomDockOverflowGutterMatchesSurfaceContainerHighInRtl() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertScrollableDockOverflowGutterBlendsWithDock(
            layoutDirection = LayoutDirection.Rtl,
            highContrast = false,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun highContrastScrollableBottomDockOverflowGutterMatchesSurfaceContainerHighInRtl() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertScrollableDockOverflowGutterBlendsWithDock(
            layoutDirection = LayoutDirection.Rtl,
            highContrast = true,
        )
    }

    private fun assertScrollableDockOverflowGutterBlendsWithDock(
        layoutDirection: LayoutDirection,
        highContrast: Boolean,
    ) {
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var observedScheme: ColorScheme? = null

        composeRule.setContent {
            rootView = LocalView.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = highContrast,
                ) {
                    observedScheme = MaterialTheme.colorScheme
                    val snackState = remember { SnackbarHostState() }
                    val shellState = ShellChromeState(
                        title = "Settings",
                        subtitle = "Material 3 Expressive",
                        balance = "L$ 0",
                        isWide = false,
                        snack = snackState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.MORE,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    )
                    M3ExpressiveShell(state = shellState) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed().getBoundsInRoot()
        val overflowBounds = composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertIsDisplayed().getBoundsInRoot()
        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "Expected LTR start overflow gutter to align with left edge of dock: overflow=$overflowBounds dock=$dockBounds",
                overflowBounds.left <= dockBounds.left + 2.dp,
            )
        } else {
            assertTrue(
                "Expected RTL start overflow gutter to align with right edge of dock: overflow=$overflowBounds dock=$dockBounds",
                overflowBounds.right >= dockBounds.right - 2.dp,
            )
        }

        val cs = checkNotNull(observedScheme)
        val dockBitmap = captureNodeBitmap(checkNotNull(rootView), "shell_m3_expressive_dock")
        val gutterX = if (layoutDirection == LayoutDirection.Ltr) 2 else dockBitmap.width - 3
        val gutterPixel = dockBitmap.pixelColor(gutterX, 4)
        assertColorClose(
            message = "Scrollable M3ExpressiveShell dock overflow gutter ($layoutDirection, highContrast=$highContrast) must blend with cs.surfaceContainerHigh",
            expected = cs.surfaceContainerHigh,
            actual = gutterPixel,
        )
        if (cs.surfaceContainerHigh != cs.surface) {
            assertColorsDiffer(
                message = "Scrollable M3ExpressiveShell dock overflow gutter ($layoutDirection, highContrast=$highContrast) must not fall back to darker cs.surface",
                first = gutterPixel,
                second = cs.surface,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSixTabsChatSelectedRendersUnclippedPillWithoutHorizontalScroll() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertCompactDockUnclippedOuterPill(
            selectedDestination = NavDestination.CHAT,
            checkLeadingEdge = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSixTabsMoreSelectedRendersUnclippedPillWithoutHorizontalScroll() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertCompactDockUnclippedOuterPill(
            selectedDestination = NavDestination.MORE,
            checkLeadingEdge = false,
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpSixTabsChatSelectedRendersUnclippedPillWithoutHorizontalScroll() {
        RuntimeEnvironment.setQualifiers("w412dp-h915dp-port-night")
        assertCompactDockUnclippedOuterPill(
            selectedDestination = NavDestination.CHAT,
            checkLeadingEdge = true,
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpSixTabsMoreSelectedRendersUnclippedPillWithoutHorizontalScroll() {
        RuntimeEnvironment.setQualifiers("w412dp-h915dp-port-night")
        assertCompactDockUnclippedOuterPill(
            selectedDestination = NavDestination.MORE,
            checkLeadingEdge = false,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun bookPostureSwitchesM3ExpressiveDockToHorizontalScroll() {
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sixCompactItems = listOf(
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.MAP,
            NavDestination.WORLD,
            NavDestination.INVENTORY,
            NavDestination.MORE,
        )
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 340, top = 0, right = 380, bottom = 900),
            isSeparating = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = false,
                ) {
                    val snackState = remember { SnackbarHostState() }
                    val shellState = ShellChromeState(
                        title = "Chat",
                        subtitle = "Material 3 Expressive",
                        balance = "L$ 0",
                        isWide = false,
                        snack = snackState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                        compactItems = sixCompactItems,
                    )
                    M3ExpressiveShell(state = shellState) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed().getBoundsInRoot()
        assertTrue(
            "Expected BOOK posture dock width (${dockBounds.width}) to stay within leading pane (<= 340.dp)",
            dockBounds.width <= 341.dp,
        )
        val scrollableNodes = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected M3ExpressiveShell dock to switch to horizontal scroll in BOOK posture",
            scrollableNodes.isNotEmpty(),
        )
        val chatBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected BOOK posture Chat tab touch target >= 48.dp x 48.dp, got ${chatBounds.width} x ${chatBounds.height}",
            chatBounds.width >= 47.5.dp && chatBounds.height >= 47.5.dp,
        )
    }

    private fun assertCompactDockUnclippedOuterPill(
        selectedDestination: NavDestination,
        checkLeadingEdge: Boolean,
    ) {
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sixCompactItems = listOf(
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.MAP,
            NavDestination.WORLD,
            NavDestination.INVENTORY,
            NavDestination.MORE,
        )
        var rootView: View? = null
        var observedScheme: ColorScheme? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrastOverride = false,
            ) {
                observedScheme = MaterialTheme.colorScheme
                val snackState = remember { SnackbarHostState() }
                val shellState = ShellChromeState(
                    title = "Settings",
                    subtitle = "Material 3 Expressive",
                    balance = "L$ 0",
                    isWide = false,
                    snack = snackState,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selectedDestination,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    compactItems = sixCompactItems,
                )
                M3ExpressiveShell(state = shellState) {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_m3_expressive_dock").assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()
        val scrollableNodes = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected all six compact tabs to fit in a single non-scrolling row at default font scale",
            scrollableNodes.isEmpty(),
        )

        sixCompactItems.forEach { dest ->
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
                .assertIsDisplayed()
                .getBoundsInRoot()
            assertTrue(
                "Expected tab ${dest.testTagKey} touch target >= 48.dp x 48.dp, got ${bounds.width} x ${bounds.height}",
                bounds.width >= 47.5.dp && bounds.height >= 47.5.dp,
            )
        }

        val cs = checkNotNull(observedScheme)
        val dockBitmap = captureNodeBitmap(checkNotNull(rootView), "shell_m3_expressive_dock")
        val edgeX = if (checkLeadingEdge) 0 else dockBitmap.width - 1
        val clippedEdgePixels = (0 until dockBitmap.height).count { y ->
            isColorClose(expected = cs.primaryContainer, actual = dockBitmap.pixelColor(edgeX, y))
        }
        assertEquals(
            "Expected zero primaryContainer pixels at x=$edgeX when $selectedDestination is selected",
            0,
            clippedEdgePixels,
        )

        val selectedTabBitmap = captureNodeBitmap(
            checkNotNull(rootView),
            "nav_tab_${selectedDestination.testTagKey}",
        )
        val pillPixelsInsideSelectedTab = (0 until selectedTabBitmap.height).sumOf { y ->
            (0 until selectedTabBitmap.width).count { x ->
                isColorClose(expected = cs.primaryContainer, actual = selectedTabBitmap.pixelColor(x, y))
            }
        }
        assertTrue(
            "Expected active indicator pill to render primaryContainer pixels inside $selectedDestination tab",
            pillPixelsInsideSelectedTab > 0,
        )
    }

    private fun isColorClose(
        expected: Color,
        actual: Color,
        tolerance: Float = 0.04f,
    ): Boolean = abs(expected.red - actual.red) <= tolerance &&
        abs(expected.green - actual.green) <= tolerance &&
        abs(expected.blue - actual.blue) <= tolerance

    private fun assertNormalContrastBodyAndCardTonalHierarchy(paletteKey: String) {
        val palette = Palettes.byKey(paletteKey)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var observedScheme: ColorScheme? = null
        var observedBodyTonalTier: TonalSurfaceTier? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrastOverride = false,
            ) {
                observedScheme = MaterialTheme.colorScheme
                val snackState = remember { SnackbarHostState() }
                val shellState = ShellChromeState(
                    title = "Settings",
                    subtitle = "Material 3 Expressive",
                    balance = "L$ 0",
                    isWide = false,
                    snack = snackState,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.MORE,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = shellState) {
                    observedBodyTonalTier = LocalTonalContainerTier.current
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                    ) {
                        ThemedCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .testTag("m3_top_level_card"),
                        ) {
                            Text("Top-level card")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val cs = checkNotNull(observedScheme)
        assertNotNull("Expected LocalTonalContainerTier to be observed inside M3ExpressiveShell", observedBodyTonalTier)
        assertEquals(
            "M3ExpressiveShell bodyWrapper must propagate TonalSurfaceTier.BASE for $paletteKey",
            TonalSurfaceTier.BASE,
            observedBodyTonalTier,
        )

        val bodySheetNode = composeRule.onNodeWithTag("shell_m3_expressive_body_sheet").assertIsDisplayed().fetchSemanticsNode()
        val bodyShadows = extractModifierShadowElevations(bodySheetNode.layoutInfo.getModifierInfo().map { it.modifier })
        assertTrue(
            "M3ExpressiveShell body sheet must keep 0.dp shadowElevation, got $bodyShadows",
            bodyShadows.all { it == 0f },
        )

        val view = checkNotNull(rootView)
        val bodyBitmap = captureNodeBitmap(view, "shell_m3_expressive_body_sheet")
        val bodyCanvasPixel = bodyBitmap.pixelColor(bodyBitmap.width / 2, bodyBitmap.height - 20)
        assertColorClose(
            message = "Normal-contrast M3ExpressiveShell body sheet ($paletteKey) must preserve colorScheme.background",
            expected = cs.background,
            actual = bodyCanvasPixel,
        )
        if (cs.background != cs.surfaceContainerHigh) {
            assertColorsDiffer(
                message = "Normal-contrast M3ExpressiveShell body sheet ($paletteKey) must stay distinct from surfaceContainerHigh dock fill",
                first = bodyCanvasPixel,
                second = cs.surfaceContainerHigh,
            )
        }

        val cardBitmap = captureNodeBitmap(view, "m3_top_level_card")
        val cardFillPixel = cardBitmap.pixelColor(cardBitmap.width / 2, cardBitmap.height - 10)
        assertColorClose(
            message = "Top-level ThemedCard inside M3ExpressiveShell ($paletteKey) must resolve to surfaceContainerHigh",
            expected = cs.surfaceContainerHigh,
            actual = cardFillPixel,
        )
        if (cs.surfaceContainerHigh != cs.surfaceContainer) {
            assertColorsDiffer(
                message = "Top-level ThemedCard inside M3ExpressiveShell ($paletteKey) must not step down to surfaceContainer",
                first = cardFillPixel,
                second = cs.surfaceContainer,
                minDelta = 0.015f,
            )
        }
    }

    private fun assertHighContrastBodySheetBorderless(destination: NavDestination) {
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var observedScheme: ColorScheme? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrastOverride = true,
            ) {
                observedScheme = MaterialTheme.colorScheme
                val snackState = remember { SnackbarHostState() }
                val shellState = ShellChromeState(
                    title = "Shell",
                    subtitle = "Material 3 Expressive",
                    balance = "L$ 0",
                    isWide = false,
                    snack = snackState,
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = destination,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                )
                M3ExpressiveShell(state = shellState) {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.waitForIdle()

        val bodySheetNode = composeRule.onNodeWithTag("shell_m3_expressive_body_sheet").assertIsDisplayed().fetchSemanticsNode()
        assertFalse(
            "High-contrast M3ExpressiveShell body sheet ($destination) must not carry a border modifier",
            hasBorderModifier(bodySheetNode.layoutInfo.getModifierInfo().map { it.modifier }),
        )

        val cs = checkNotNull(observedScheme)
        val bodyBitmap = captureNodeBitmap(checkNotNull(rootView), "shell_m3_expressive_body_sheet")
        assertColorClose(
            message = "High-contrast M3ExpressiveShell body sheet ($destination) left edge must render background without border stroke",
            expected = cs.background,
            actual = bodyBitmap.pixelColor(0, bodyBitmap.height / 2),
        )
        assertColorClose(
            message = "High-contrast M3ExpressiveShell body sheet ($destination) right edge must render background without border stroke",
            expected = cs.background,
            actual = bodyBitmap.pixelColor(bodyBitmap.width - 1, bodyBitmap.height / 2),
        )
        assertColorClose(
            message = "High-contrast M3ExpressiveShell body sheet ($destination) bottom edge must render background without border stroke",
            expected = cs.background,
            actual = bodyBitmap.pixelColor(bodyBitmap.width / 2, bodyBitmap.height - 1),
        )
    }

    private fun hasBorderModifier(modifiers: List<Modifier>): Boolean = modifiers.any { modifier ->
        modifier.javaClass.simpleName.contains("Border", ignoreCase = true)
    }

    private fun hasBorderModifierInSubtree(rootLayoutInfo: Any): Boolean {
        fun visit(layoutNode: Any): Boolean {
            val getModifierInfo = layoutNode.javaClass.methods.firstOrNull {
                it.name == "getModifierInfo" && it.parameterCount == 0
            }
            val modifierInfos = getModifierInfo?.invoke(layoutNode) as? List<*>
            if (modifierInfos != null) {
                for (info in modifierInfos) {
                    val modifier = info?.javaClass?.methods?.firstOrNull {
                        it.name == "getModifier" && it.parameterCount == 0
                    }?.invoke(info) as? Modifier ?: continue
                    if (modifier.javaClass.simpleName.contains("Border", ignoreCase = true)) {
                        return true
                    }
                }
            }
            val childrenMethod = layoutNode.javaClass.methods.firstOrNull {
                (it.name == "getChildren" || it.name.startsWith("getChildren\$")) && it.parameterCount == 0
            }
            val children = childrenMethod?.invoke(layoutNode) as? List<*>
            return children?.filterNotNull()?.any(::visit) == true
        }
        return visit(rootLayoutInfo)
    }

    private fun extractModifierShadowElevations(modifiers: List<Modifier>): List<Float> = modifiers.mapNotNull { modifier ->
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { field ->
                field.name == "shadowElevation" &&
                    (field.type == Float::class.javaPrimitiveType || field.type == Float::class.javaObjectType)
            }
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Float
            }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun scrollableDockActivePillUsesFull64dpWidthAt200FontScale() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        assertScrollableDockPillWidthIs64dp(
            selectedDestination = NavDestination.MORE,
            fontScale = 2.0f,
            posture = WindowPostureState.FLAT,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun scrollableDockActivePillUsesFull64dpWidthAt320dpWidth() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-night")
        assertScrollableDockPillWidthIs64dp(
            selectedDestination = NavDestination.MORE,
            fontScale = 1.0f,
            posture = WindowPostureState.FLAT,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun scrollableDockActivePillUsesFull64dpWidthInFoldableBookPosture() {
        RuntimeEnvironment.setQualifiers("w720dp-h900dp-port-night")
        assertScrollableDockPillWidthIs64dp(
            selectedDestination = NavDestination.CHAT,
            fontScale = 1.0f,
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 340, top = 0, right = 380, bottom = 900),
                isSeparating = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactDockPillAnimatesUnderExpressiveMotionAndSnapsUnderReducedMotion() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-night")
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var observedScheme: ColorScheme? = null
        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var reduceMotion by mutableStateOf(false)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalReduceMotionPreference provides reduceMotion) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = false,
                ) {
                    observedScheme = MaterialTheme.colorScheme
                    val snackState = remember { SnackbarHostState() }
                    val shellState = ShellChromeState(
                        title = "Shell",
                        subtitle = "Material 3 Expressive",
                        balance = "L$ 0",
                        isWide = false,
                        snack = snackState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selectedDestination,
                        onSelectDestination = { selectedDestination = it },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    )
                    M3ExpressiveShell(state = shellState) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1000L)
        composeRule.waitForIdle()

        val cs = checkNotNull(observedScheme)
        val view = checkNotNull(rootView)

        // Under MotionProfile.EXPRESSIVE, switching tabs animates across intermediate frames.
        composeRule.runOnIdle {
            selectedDestination = NavDestination.MORE
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(32L)
        val midTransitionBitmap = captureNodeBitmapNow(view, "nav_tab_pill_${NavDestination.MORE.testTagKey}")
        val sampleX = (midTransitionBitmap.width * 0.27f).roundToInt().coerceIn(1, midTransitionBitmap.width - 2)
        val sampleY = midTransitionBitmap.height / 2
        val midPixel = midTransitionBitmap.pixelColor(sampleX, sampleY)
        assertColorsDiffer(
            message = "Expected expressive dock pill mid-transition frame to differ from unselected dock surface",
            first = midPixel,
            second = cs.surfaceContainerHigh,
            minDelta = 0.015f,
        )
        assertColorsDiffer(
            message = "Expected expressive dock pill mid-transition frame to be strictly before settled primaryContainer",
            first = midPixel,
            second = cs.primaryContainer,
            minDelta = 0.015f,
        )

        composeRule.mainClock.advanceTimeBy(1000L)
        val settledBitmap = captureNodeBitmapNow(view, "nav_tab_pill_${NavDestination.MORE.testTagKey}")
        assertColorClose(
            message = "Expected expressive dock pill to settle to primaryContainer",
            expected = cs.primaryContainer,
            actual = settledBitmap.pixelColor(sampleX, sampleY),
        )

        // Under reduced motion, switching tabs must snap to primaryContainer on the first frame.
        composeRule.runOnIdle {
            reduceMotion = true
            selectedDestination = NavDestination.MAP
            Snapshot.sendApplyNotifications()
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val reducedBitmap = captureNodeBitmapNow(view, "nav_tab_pill_${NavDestination.MAP.testTagKey}")
        val reducedSampleX = (reducedBitmap.width * 0.27f).roundToInt().coerceIn(1, reducedBitmap.width - 2)
        val reducedSampleY = reducedBitmap.height / 2
        assertColorClose(
            message = "Expected reduced-motion dock pill to snap immediately to primaryContainer on frame 1",
            expected = cs.primaryContainer,
            actual = reducedBitmap.pixelColor(reducedSampleX, reducedSampleY),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compressedRailPillAnimatesUnderExpressiveMotionAndSnapsUnderReducedMotion() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land-night")
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var observedScheme: ColorScheme? = null
        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var reduceMotion by mutableStateOf(false)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalReduceMotionPreference provides reduceMotion) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = false,
                ) {
                    observedScheme = MaterialTheme.colorScheme
                    val snackState = remember { SnackbarHostState() }
                    val shellState = ShellChromeState(
                        title = "Shell",
                        subtitle = "Material 3 Expressive",
                        balance = "L$ 0",
                        isWide = true,
                        snack = snackState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selectedDestination,
                        onSelectDestination = { selectedDestination = it },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                    )
                    M3ExpressiveShell(state = shellState) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1000L)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_m3_expressive_rail").assertIsDisplayed()
        val cs = checkNotNull(observedScheme)
        val view = checkNotNull(rootView)

        // Under MotionProfile.EXPRESSIVE, compressed rail pill animates across intermediate frames.
        composeRule.runOnIdle {
            selectedDestination = NavDestination.FRIENDS
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(32L)
        val midBitmap = captureNodeBitmapNow(view, "nav_tab_${NavDestination.FRIENDS.testTagKey}")
        val sampleX = (midBitmap.width / 8).coerceIn(2, midBitmap.width - 3)
        val sampleY = midBitmap.height / 2
        val midPixel = midBitmap.pixelColor(sampleX, sampleY)
        assertColorsDiffer(
            message = "Expected compressed rail mid-transition frame to differ from unselected rail surface",
            first = midPixel,
            second = cs.surfaceContainer,
            minDelta = 0.015f,
        )
        assertColorsDiffer(
            message = "Expected compressed rail mid-transition frame to be strictly before settled primaryContainer",
            first = midPixel,
            second = cs.primaryContainer,
            minDelta = 0.015f,
        )

        composeRule.mainClock.advanceTimeBy(1000L)
        val settledBitmap = captureNodeBitmapNow(view, "nav_tab_${NavDestination.FRIENDS.testTagKey}")
        assertColorClose(
            message = "Expected compressed rail pill to settle to primaryContainer",
            expected = cs.primaryContainer,
            actual = settledBitmap.pixelColor(sampleX, sampleY),
        )

        // Under reduced motion, compressed rail pill must snap to primaryContainer on frame 1.
        composeRule.runOnIdle {
            reduceMotion = true
            selectedDestination = NavDestination.MAP
            Snapshot.sendApplyNotifications()
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val reducedBitmap = captureNodeBitmapNow(view, "nav_tab_${NavDestination.MAP.testTagKey}")
        val reducedSampleX = (reducedBitmap.width / 8).coerceIn(2, reducedBitmap.width - 3)
        val reducedSampleY = reducedBitmap.height / 2
        assertColorClose(
            message = "Expected reduced-motion compressed rail pill to snap immediately to primaryContainer on frame 1",
            expected = cs.primaryContainer,
            actual = reducedBitmap.pixelColor(reducedSampleX, reducedSampleY),
        )
    }

    private fun assertScrollableDockPillWidthIs64dp(
        selectedDestination: NavDestination,
        fontScale: Float,
        posture: WindowPostureState,
    ) {
        val palette = Palettes.byKey("material_design_dark")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sixCompactItems = listOf(
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.MAP,
            NavDestination.WORLD,
            NavDestination.INVENTORY,
            NavDestination.MORE,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                LocalWindowPosture provides posture,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrastOverride = false,
                ) {
                    val snackState = remember { SnackbarHostState() }
                    val shellState = ShellChromeState(
                        title = "Settings",
                        subtitle = "Material 3 Expressive",
                        balance = "L$ 0",
                        isWide = false,
                        snack = snackState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selectedDestination,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("m3_expressive"),
                        compactItems = sixCompactItems,
                    )
                    M3ExpressiveShell(state = shellState) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val scrollableNodes = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected scrollable compact dock for fontScale=$fontScale posture=${posture.kind}",
            scrollableNodes.isNotEmpty(),
        )

        val pillBounds = composeRule.onNodeWithTag(
            "nav_tab_pill_${selectedDestination.testTagKey}",
            useUnmergedTree = true,
        ).assertIsDisplayed().getBoundsInRoot()
        assertTrue(
            "Expected scrollable active pill width to be 64.dp (got ${pillBounds.width})",
            abs((pillBounds.width - 64.dp).value) <= 0.5f,
        )
        assertTrue(
            "Expected scrollable active pill height >= 32.dp (got ${pillBounds.height})",
            pillBounds.height >= 31.5.dp,
        )
    }

    private fun captureNodeBitmapNow(rootView: View, tag: String): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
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

    private fun Bitmap.pixelColor(x: Int, y: Int): Color = Color(getPixel(x, y))

    private fun assertColorClose(
        message: String,
        expected: Color,
        actual: Color,
        tolerance: Float = 0.03f,
    ) {
        val dr = abs(expected.red - actual.red)
        val dg = abs(expected.green - actual.green)
        val db = abs(expected.blue - actual.blue)
        assertTrue(
            "$message: expected=$expected actual=$actual (dr=$dr, dg=$dg, db=$db)",
            dr <= tolerance && dg <= tolerance && db <= tolerance,
        )
    }

    private fun assertColorsDiffer(
        message: String,
        first: Color,
        second: Color,
        minDelta: Float = 0.03f,
    ) {
        val maxDelta = maxOf(
            abs(first.red - second.red),
            abs(first.green - second.green),
            abs(first.blue - second.blue),
        )
        assertTrue(
            "$message: first=$first second=$second (maxDelta=$maxDelta <= $minDelta)",
            maxDelta > minDelta,
        )
    }
}
