package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose tests verifying that floating top overlays in flat landscape
 * tablet [SplitCockpitMode.WIDE_HORIZONTAL] splits stay strictly inside the leading 56% world pane
 * (`world_split_primary_pane`) and never cover or intercept taps on `AdaptiveSplitCockpitPane`
 * header controls in both LTR and RTL.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h768dp-land")
class TabletWideHorizontalSplitTopOverlayClampingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testApp(): TestLinkpointApp = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

    private fun setHostOnlineStatus(host: ViewerHost, online: Boolean) {
        host.networkMonitor.setOnlineStatus(online)
        runBlocking {
            val _ = host.errorRecoveryManager.isOnline.first { it == online }
        }
    }

    private fun assertTrailingEdgeAlignedToPrimarySeam(
        label: String,
        overlayBounds: DpRect,
        primaryPaneBounds: DpRect,
        layoutDirection: LayoutDirection,
        expectedTrailingMarginDp: Float = 0f,
        toleranceDp: Float = 1f,
    ) {
        if (layoutDirection == LayoutDirection.Ltr) {
            val expectedRight = primaryPaneBounds.right.value - expectedTrailingMarginDp
            assertEquals(
                "LTR $label trailing edge (${overlayBounds.right}) must align with compensated primary pane seam ($expectedRight dp)",
                expectedRight,
                overlayBounds.right.value,
                toleranceDp,
            )
        } else {
            val expectedLeft = primaryPaneBounds.left.value + expectedTrailingMarginDp
            assertEquals(
                "RTL $label trailing edge (${overlayBounds.left}) must align with compensated primary pane seam ($expectedLeft dp)",
                expectedLeft,
                overlayBounds.left.value,
                toleranceDp,
            )
        }
    }

    private fun intersectionAreaDp2(a: DpRect, b: DpRect): Float {
        val left = maxOf(a.left.value, b.left.value)
        val right = minOf(a.right.value, b.right.value)
        val top = maxOf(a.top.value, b.top.value)
        val bottom = minOf(a.bottom.value, b.bottom.value)
        val w = (right - left).coerceAtLeast(0f)
        val h = (bottom - top).coerceAtLeast(0f)
        return w * h
    }

    private fun assertStaysInsideLeadingPane(
        label: String,
        overlayBounds: DpRect,
        primaryPaneBounds: DpRect,
        secondaryPaneBounds: DpRect,
        layoutDirection: LayoutDirection,
    ) {
        assertEquals(
            "$label ($overlayBounds) must not overlap secondary split pane ($secondaryPaneBounds) in $layoutDirection",
            0f,
            intersectionAreaDp2(overlayBounds, secondaryPaneBounds),
            0.01f,
        )
        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "LTR $label trailing edge (${overlayBounds.right}) must not exceed primary pane seam (${primaryPaneBounds.right})",
                overlayBounds.right.value <= primaryPaneBounds.right.value + 0.5f,
            )
            assertTrue(
                "LTR $label leading edge (${overlayBounds.left}) must stay inside primary pane (${primaryPaneBounds.left})",
                overlayBounds.left.value >= primaryPaneBounds.left.value - 0.5f,
            )
        } else {
            assertTrue(
                "RTL $label trailing edge (${overlayBounds.left}) must not cross primary pane seam (${primaryPaneBounds.left})",
                overlayBounds.left.value >= primaryPaneBounds.left.value - 0.5f,
            )
            assertTrue(
                "RTL $label leading edge (${overlayBounds.right}) must stay inside primary pane (${primaryPaneBounds.right})",
                overlayBounds.right.value <= primaryPaneBounds.right.value + 0.5f,
            )
        }
    }

    @Test
    fun liquidGlassShell_wideHorizontal1024x768_clampsTopBarAndAllowsCockpitTaps_ltrAndRtl() {
        assertLiquidGlassWideHorizontalClamping(1024, 768)
    }

    @Test
    fun liquidGlassShell_wideHorizontal1280x800_clampsTopBarAndAllowsCockpitTaps_ltrAndRtl() {
        assertLiquidGlassWideHorizontalClamping(1280, 800)
    }

    @Test
    fun liquidGlassShell_wideHorizontal1440x900_clampsTopBarAndAllowsCockpitTaps_ltrAndRtl() {
        assertLiquidGlassWideHorizontalClamping(1440, 900)
    }

    private fun assertLiquidGlassWideHorizontalClamping(
        viewportWidthInt: Int,
        viewportHeightInt: Int,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = testApp()
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var selectedTab by mutableStateOf(SplitCockpitPane.CHAT)
        var collapseCount = 0

        composeRule.setContent {
            val density = LocalDensity.current
            val widthPx = with(density) { viewportWidthInt.dp.toPx() }
            val heightPx = with(density) { viewportHeightInt.dp.toPx() }
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalLayoutDirection provides direction,
            ) {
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
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = viewportWidthInt.dp,
                        ),
                    ) {
                        val floatingStartInsetDp = LocalShellOverlayInsets.current.calculateStartPadding(direction).value
                        val (worldWeight, dockedWeight) = resolvePostRailSplitCockpitWeights(
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            containerWidthDp = viewportWidthInt.toFloat(),
                            floatingStartInsetDp = floatingStartInsetDp,
                        )
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            currentPosture = WindowPostureState.FLAT,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = widthPx,
                            containerMaxHeightPx = heightPx,
                            worldWeight = worldWeight,
                            dockedWeight = dockedWeight,
                            mountWorldViewport = true,
                            splitPaneTab = selectedTab,
                            onSelectSplitPaneTab = { selectedTab = it },
                            onCollapseSplitCockpit = { collapseCount++ },
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread {
                direction = dir
                selectedTab = SplitCockpitPane.CHAT
            }
            composeRule.waitForIdle()

            val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val primaryPaneBounds = composeRule.onNodeWithTag("world_split_primary_pane")
                .getUnclippedBoundsInRoot()
            val secondaryPaneBounds = composeRule.onNodeWithTag("world_split_secondary_pane")
                .getUnclippedBoundsInRoot()

            assertStaysInsideLeadingPane(
                label = "LiquidGlass ${viewportWidthInt}x$viewportHeightInt topbar",
                overlayBounds = topBarBounds,
                primaryPaneBounds = primaryPaneBounds,
                secondaryPaneBounds = secondaryPaneBounds,
                layoutDirection = dir,
            )

            // Secondary pane preserves full vertical height (top = 0.dp when no status bar insets).
            assertEquals(
                "LiquidGlass ${viewportWidthInt}x$viewportHeightInt secondary pane must preserve top = 0.dp",
                0f,
                secondaryPaneBounds.top.value,
                1f,
            )

            // Header controls in AdaptiveSplitCockpitPane receive taps without interception.
            val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("split_pane_tab_sound")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(
                "LiquidGlass ${viewportWidthInt}x$viewportHeightInt ($dir) cockpit tab switch must succeed",
                SplitCockpitPane.SOUND,
                selectedTab,
            )

            val beforeCollapse = collapseCount
            val _ = composeRule.onNodeWithTag("split_cockpit_collapse")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(
                "LiquidGlass ${viewportWidthInt}x$viewportHeightInt ($dir) collapse control must receive click",
                beforeCollapse + 1,
                collapseCount,
            )
        }
    }

    @Test
    fun liquidGlassShell_wideHorizontal1280x800_fontScales1xTo2x_alignsTopOverlaysAndParcelAudioBarToCompensatedSeam_ltrAndRtl() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val app = testApp()
        app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/liquid-glass-compensated-seam.mp3")
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val scaledDensity = Density(baseDensity.density, fontScale)
            val widthPx = with(scaledDensity) { 1280.dp.toPx() }
            val heightPx = with(scaledDensity) { 800.dp.toPx() }
            CompositionLocalProvider(
                LocalDensity provides scaledDensity,
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalLayoutDirection provides direction,
            ) {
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
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 1280.dp,
                        ),
                    ) {
                        ShellBodyWithOverlayInsets(
                            host = app.host,
                            destination = NavDestination.WORLD,
                            shellHeight = 800.dp,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            isSplitCockpitOpen = true,
                        ) {
                            val floatingStartInsetDp = LocalShellOverlayInsets.current.calculateStartPadding(direction).value
                            val (worldWeight, dockedWeight) = resolvePostRailSplitCockpitWeights(
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                containerWidthDp = 1280f,
                                floatingStartInsetDp = floatingStartInsetDp,
                            )
                            RootSplitCockpitContent(
                                host = app.host,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                currentPosture = WindowPostureState.FLAT,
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
                                worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                            )
                        }
                    }
                }
            }
        }

        val liquidGlassPanelGapDp = LpLayoutModel.geometryFor(LayoutPacks.LIQUID_GLASS.key).panelGapDp.toFloat()
        setHostOnlineStatus(app.host, online = false)
        try {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                    composeRule.runOnUiThread {
                        fontScale = scale
                        direction = dir
                    }
                    composeRule.waitForIdle()

                    val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    val primaryPaneBounds = composeRule.onNodeWithTag("world_split_primary_pane")
                        .getUnclippedBoundsInRoot()
                    val secondaryPaneBounds = composeRule.onNodeWithTag("world_split_secondary_pane")
                        .getUnclippedBoundsInRoot()

                    assertStaysInsideLeadingPane(
                        label = "LiquidGlass 1280x800 scale=$scale topbar",
                        overlayBounds = topBarBounds,
                        primaryPaneBounds = primaryPaneBounds,
                        secondaryPaneBounds = secondaryPaneBounds,
                        layoutDirection = dir,
                    )
                    assertStaysInsideLeadingPane(
                        label = "LiquidGlass 1280x800 scale=$scale error_recovery_banner",
                        overlayBounds = bannerBounds,
                        primaryPaneBounds = primaryPaneBounds,
                        secondaryPaneBounds = secondaryPaneBounds,
                        layoutDirection = dir,
                    )
                    assertStaysInsideLeadingPane(
                        label = "LiquidGlass 1280x800 scale=$scale parcel_audio_bar",
                        overlayBounds = audioBounds,
                        primaryPaneBounds = primaryPaneBounds,
                        secondaryPaneBounds = secondaryPaneBounds,
                        layoutDirection = dir,
                    )

                    assertTrailingEdgeAlignedToPrimarySeam(
                        label = "LiquidGlass 1280x800 scale=$scale error_recovery_banner",
                        overlayBounds = bannerBounds,
                        primaryPaneBounds = primaryPaneBounds,
                        layoutDirection = dir,
                        expectedTrailingMarginDp = 0f,
                        toleranceDp = 1f,
                    )
                    assertTrailingEdgeAlignedToPrimarySeam(
                        label = "LiquidGlass 1280x800 scale=$scale parcel_audio_bar",
                        overlayBounds = audioBounds,
                        primaryPaneBounds = primaryPaneBounds,
                        layoutDirection = dir,
                        expectedTrailingMarginDp = liquidGlassPanelGapDp,
                        toleranceDp = 1f,
                    )
                }
            }
        } finally {
            setHostOnlineStatus(app.host, online = true)
        }
    }

    @Test
    fun pipBoyConsoleShell_wideHorizontal1024x768_clampsFloatingTelemetryToPostRailLeadingPane_ltrAndRtl() {
        assertPipBoyWideHorizontalFloatingTelemetry(1024, 768)
    }

    @Test
    fun pipBoyConsoleShell_wideHorizontal1280x800_clampsFloatingTelemetryToPostRailLeadingPane_ltrAndRtl() {
        assertPipBoyWideHorizontalFloatingTelemetry(1280, 800)
    }

    @Test
    fun pipBoyConsoleShell_wideHorizontal1440x900_clampsFloatingTelemetryToPostRailLeadingPane_ltrAndRtl() {
        assertPipBoyWideHorizontalFloatingTelemetry(1440, 900)
    }

    private fun assertPipBoyWideHorizontalFloatingTelemetry(
        viewportWidthInt: Int,
        viewportHeightInt: Int,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = testApp()
        val pipBoyLayout = LayoutPacks.byKey("pipboy")
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var selectedTab by mutableStateOf(SplitCockpitPane.CHAT)
        var collapseCount = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            // Use 1.5f font scale so shouldDockPipBoyTelemetryInRail undocks telemetry into the
            // floating world strip across 1024x768, 1280x800, and 1440x900 tablet viewports.
            val scaledDensity = Density(baseDensity.density, 1.5f)
            CompositionLocalProvider(
                LocalDensity provides scaledDensity,
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pipBoyLayout) {
                    val look = LocalLinkpointLook.current
                    Box(Modifier.size(width = viewportWidthInt.dp, height = viewportHeightInt.dp)) {
                        PipBoyConsoleShell(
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
                                navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                                layout = pipBoyLayout,
                                look = look,
                                packGeometry = LpLayoutModel.geometryFor(pipBoyLayout.key),
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                isSplitCockpitOpen = true,
                                viewportWidthDp = viewportWidthInt.dp,
                            ),
                        ) {
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val containerWidthPx = with(scaledDensity) { maxWidth.toPx() }
                                val containerHeightPx = with(scaledDensity) { maxHeight.toPx() }
                                RootSplitCockpitContent(
                                    host = app.host,
                                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                    currentPosture = WindowPostureState.FLAT,
                                    containerOriginInWindow = Offset.Zero,
                                    containerMaxWidthPx = containerWidthPx,
                                    containerMaxHeightPx = containerHeightPx,
                                    worldWeight = SPLIT_COCKPIT_WORLD_WEIGHT,
                                    dockedWeight = SPLIT_COCKPIT_DOCKED_WEIGHT,
                                    mountWorldViewport = true,
                                    splitPaneTab = selectedTab,
                                    onSelectSplitPaneTab = { selectedTab = it },
                                    onCollapseSplitCockpit = { collapseCount++ },
                                    onNavigateToDestination = {},
                                    onNavigateToMoreSubscreen = {},
                                    toggleZen = {},
                                    worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Expand floating telemetry strip via header toggle.
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread {
                direction = dir
                selectedTab = SplitCockpitPane.CHAT
            }
            composeRule.waitForIdle()

            val telemetryBounds = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val primaryPaneBounds = composeRule.onNodeWithTag("world_split_primary_pane")
                .getUnclippedBoundsInRoot()
            val secondaryPaneBounds = composeRule.onNodeWithTag("world_split_secondary_pane")
                .getUnclippedBoundsInRoot()

            assertStaysInsideLeadingPane(
                label = "PipBoy ${viewportWidthInt}x$viewportHeightInt telemetry",
                overlayBounds = telemetryBounds,
                primaryPaneBounds = primaryPaneBounds,
                secondaryPaneBounds = secondaryPaneBounds,
                layoutDirection = dir,
            )

            // Confirm docked rail width was NOT double-subtracted: telemetry fills nearly the full
            // post-rail 56% world pane width (within 4dp of primaryPaneBounds.width).
            assertTrue(
                "PipBoy ${viewportWidthInt}x$viewportHeightInt ($dir) telemetry width (${telemetryBounds.width}) " +
                    "must match post-rail leading pane width (${primaryPaneBounds.width}) without double-subtracting rail",
                telemetryBounds.width.value >= primaryPaneBounds.width.value - 4f,
            )

            val _ = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("split_pane_tab_sound")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(
                "PipBoy ${viewportWidthInt}x$viewportHeightInt ($dir) cockpit tab switch must succeed",
                SplitCockpitPane.SOUND,
                selectedTab,
            )

            val beforeCollapse = collapseCount
            val _ = composeRule.onNodeWithTag("split_cockpit_collapse")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(
                "PipBoy ${viewportWidthInt}x$viewportHeightInt ($dir) collapse control must receive click",
                beforeCollapse + 1,
                collapseCount,
            )
        }
    }

    @Test
    fun shellBodyWithOverlayInsets_wideHorizontal1024x768_clampsFloatingParcelAudioBar_ltrAndRtl() {
        assertParcelAudioBarWideHorizontalViewport(1024, 768)
    }

    @Test
    fun shellBodyWithOverlayInsets_wideHorizontal1280x800_clampsFloatingParcelAudioBar_ltrAndRtl() {
        assertParcelAudioBarWideHorizontalViewport(1280, 800)
    }

    @Test
    fun shellBodyWithOverlayInsets_wideHorizontal1440x900_clampsFloatingParcelAudioBar_ltrAndRtl() {
        assertParcelAudioBarWideHorizontalViewport(1440, 900)
    }

    private fun assertParcelAudioBarWideHorizontalViewport(
        viewportWidthInt: Int,
        viewportHeightInt: Int,
    ) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthInt}dp-h${viewportHeightInt}dp-land")
        val app = testApp()
        app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/wide-horizontal-split.mp3")
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var activePack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var floatingRailStartInsetDp by mutableFloatStateOf(84f)
        var dockedRailWidthDp by mutableFloatStateOf(0f)
        var collapseCount = 0

        composeRule.setContent {
            val density = LocalDensity.current
            val railPolicy = ShellCompactHeightPolicy(
                isCompactHeight = false,
                useStartRail = true,
                hideBottomBar = true,
                collapseHeaderToSingleLine = false,
                mergeHeaderIntoRail = false,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalLayoutDirection provides direction,
                LocalShellCompactHeightPolicy provides railPolicy,
                LocalShellOverlayInsets provides PaddingValues(start = floatingRailStartInsetDp.dp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    Row(Modifier.fillMaxSize()) {
                        if (dockedRailWidthDp > 0f) {
                            Box(
                                Modifier
                                    .width(dockedRailWidthDp.dp)
                                    .fillMaxHeight()
                                    .testTag("test_docked_start_rail"),
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            ShellBodyWithOverlayInsets(
                                host = app.host,
                                destination = NavDestination.WORLD,
                                shellHeight = viewportHeightInt.dp,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                isSplitCockpitOpen = true,
                            ) {
                                BoxWithConstraints(Modifier.fillMaxSize()) {
                                    val containerWidthPx = with(density) { maxWidth.toPx() }
                                    val containerHeightPx = with(density) { maxHeight.toPx() }
                                    val floatingStartInsetDp = LocalShellOverlayInsets.current.calculateStartPadding(direction).value
                                    val (worldWeight, dockedWeight) = resolvePostRailSplitCockpitWeights(
                                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                        containerWidthDp = maxWidth.value,
                                        floatingStartInsetDp = floatingStartInsetDp,
                                    )
                                    RootSplitCockpitContent(
                                        host = app.host,
                                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                        currentPosture = WindowPostureState.FLAT,
                                        containerOriginInWindow = Offset.Zero,
                                        containerMaxWidthPx = containerWidthPx,
                                        containerMaxHeightPx = containerHeightPx,
                                        worldWeight = worldWeight,
                                        dockedWeight = dockedWeight,
                                        mountWorldViewport = true,
                                        splitPaneTab = SplitCockpitPane.CHAT,
                                        onSelectSplitPaneTab = {},
                                        onCollapseSplitCockpit = { collapseCount++ },
                                        onNavigateToDestination = {},
                                        onNavigateToMoreSubscreen = {},
                                        toggleZen = {},
                                        worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val cases = listOf(
            Triple(LayoutPacks.LIQUID_GLASS, 84f, 0f),
            Triple(LayoutPacks.M3_EXPRESSIVE, 0f, 84f),
        )
        for ((pack, floatingStart, dockedStart) in cases) {
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread {
                    activePack = pack
                    floatingRailStartInsetDp = floatingStart
                    dockedRailWidthDp = dockedStart
                    direction = dir
                }
                composeRule.waitForIdle()

                val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val primaryPaneBounds = composeRule.onNodeWithTag("world_split_primary_pane")
                    .getUnclippedBoundsInRoot()
                val secondaryPaneBounds = composeRule.onNodeWithTag("world_split_secondary_pane")
                    .getUnclippedBoundsInRoot()

                assertStaysInsideLeadingPane(
                    label = "${pack.key} ${viewportWidthInt}x$viewportHeightInt parcel_audio_bar",
                    overlayBounds = audioBounds,
                    primaryPaneBounds = primaryPaneBounds,
                    secondaryPaneBounds = secondaryPaneBounds,
                    layoutDirection = dir,
                )
                val expectedMarginDp = if (LookResolver.usesFrostedCapsuleFloaterCorners(pack)) {
                    LpLayoutModel.geometryFor(pack.key).panelGapDp.toFloat()
                } else {
                    0f
                }
                assertTrailingEdgeAlignedToPrimarySeam(
                    label = "${pack.key} ${viewportWidthInt}x$viewportHeightInt parcel_audio_bar",
                    overlayBounds = audioBounds,
                    primaryPaneBounds = primaryPaneBounds,
                    layoutDirection = dir,
                    expectedTrailingMarginDp = expectedMarginDp,
                    toleranceDp = 1f,
                )

                val beforeCollapse = collapseCount
                val _ = composeRule.onNodeWithTag("split_cockpit_collapse")
                    .assertIsDisplayed()
                    .performClick()
                composeRule.waitForIdle()
                assertEquals(
                    "${pack.key} ${viewportWidthInt}x$viewportHeightInt ($dir) collapse control must receive click",
                    beforeCollapse + 1,
                    collapseCount,
                )
            }
        }
    }

    @Test
    fun shellBodyWithOverlayInsets_wideHorizontal1280x800_clampsFloatingParcelAudioBarAcrossAll20NonOrbitalPacksAndPreservesOrbitalCap() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val app = testApp()
        app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/all-packs-wide-horizontal.mp3")
        val nonOrbitalPacks = LayoutPacks.ALL.filter { it.navChrome != NavChrome.ORBITAL_HUD }
        assertEquals("Expected 20 non-Orbital layout packs", 20, nonOrbitalPacks.size)

        var direction by mutableStateOf(LayoutDirection.Ltr)
        var activePack by mutableStateOf(LayoutPacks.ALL.first())
        var floatingRailStartInsetDp by mutableFloatStateOf(0f)
        var dockedRailWidthDp by mutableFloatStateOf(84f)
        var collapseCount = 0

        composeRule.setContent {
            val density = LocalDensity.current
            val railPolicy = ShellCompactHeightPolicy(
                isCompactHeight = false,
                useStartRail = true,
                hideBottomBar = true,
                collapseHeaderToSingleLine = false,
                mergeHeaderIntoRail = false,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalLayoutDirection provides direction,
                LocalShellCompactHeightPolicy provides railPolicy,
                LocalShellOverlayInsets provides PaddingValues(start = floatingRailStartInsetDp.dp),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    Row(Modifier.fillMaxSize()) {
                        if (dockedRailWidthDp > 0f) {
                            Box(
                                Modifier
                                    .width(dockedRailWidthDp.dp)
                                    .fillMaxHeight()
                                    .testTag("test_docked_start_rail"),
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            ShellBodyWithOverlayInsets(
                                host = app.host,
                                destination = NavDestination.WORLD,
                                shellHeight = 800.dp,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                isSplitCockpitOpen = true,
                            ) {
                                BoxWithConstraints(Modifier.fillMaxSize()) {
                                    val containerWidthPx = with(density) { maxWidth.toPx() }
                                    val containerHeightPx = with(density) { maxHeight.toPx() }
                                    val floatingStartInsetDp = LocalShellOverlayInsets.current.calculateStartPadding(direction).value
                                    val (worldWeight, dockedWeight) = resolvePostRailSplitCockpitWeights(
                                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                        containerWidthDp = maxWidth.value,
                                        floatingStartInsetDp = floatingStartInsetDp,
                                    )
                                    RootSplitCockpitContent(
                                        host = app.host,
                                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                        currentPosture = WindowPostureState.FLAT,
                                        containerOriginInWindow = Offset.Zero,
                                        containerMaxWidthPx = containerWidthPx,
                                        containerMaxHeightPx = containerHeightPx,
                                        worldWeight = worldWeight,
                                        dockedWeight = dockedWeight,
                                        mountWorldViewport = true,
                                        splitPaneTab = SplitCockpitPane.CHAT,
                                        onSelectSplitPaneTab = {},
                                        onCollapseSplitCockpit = { collapseCount++ },
                                        onNavigateToDestination = {},
                                        onNavigateToMoreSubscreen = {},
                                        toggleZen = {},
                                        worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        for (pack in LayoutPacks.ALL) {
            val isFloatingRail = pack.navChrome == NavChrome.LIQUID_GLASS || pack.navChrome == NavChrome.ORBITAL_HUD
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread {
                    activePack = pack
                    floatingRailStartInsetDp = if (isFloatingRail) 84f else 0f
                    dockedRailWidthDp = if (isFloatingRail) 0f else 84f
                    direction = dir
                }
                composeRule.waitForIdle()

                val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val primaryPaneBounds = composeRule.onNodeWithTag("world_split_primary_pane")
                    .getUnclippedBoundsInRoot()
                val secondaryPaneBounds = composeRule.onNodeWithTag("world_split_secondary_pane")
                    .getUnclippedBoundsInRoot()

                assertStaysInsideLeadingPane(
                    label = "${pack.key} 1280x800 parcel_audio_bar",
                    overlayBounds = audioBounds,
                    primaryPaneBounds = primaryPaneBounds,
                    secondaryPaneBounds = secondaryPaneBounds,
                    layoutDirection = dir,
                )

                if (pack.navChrome == NavChrome.ORBITAL_HUD) {
                    assertTrue(
                        "Orbital HUD parcel_audio_bar width (${audioBounds.width}) must preserve ORBITAL_WIDE_CANOPY_MAX_WIDTH (${ORBITAL_WIDE_CANOPY_MAX_WIDTH})",
                        audioBounds.width.value <= ORBITAL_WIDE_CANOPY_MAX_WIDTH.value + 0.5f,
                    )
                } else {
                    val expectedMarginDp = if (LookResolver.usesFrostedCapsuleFloaterCorners(pack)) {
                        LpLayoutModel.geometryFor(pack.key).panelGapDp.toFloat()
                    } else {
                        0f
                    }
                    assertTrailingEdgeAlignedToPrimarySeam(
                        label = "${pack.key} 1280x800 parcel_audio_bar",
                        overlayBounds = audioBounds,
                        primaryPaneBounds = primaryPaneBounds,
                        layoutDirection = dir,
                        expectedTrailingMarginDp = expectedMarginDp,
                        toleranceDp = 1f,
                    )
                }

                val beforeCollapse = collapseCount
                val _ = composeRule.onNodeWithTag("split_cockpit_collapse")
                    .assertIsDisplayed()
                    .performClick()
                composeRule.waitForIdle()
                assertEquals(
                    "${pack.key} 1280x800 ($dir) collapse control must receive click",
                    beforeCollapse + 1,
                    collapseCount,
                )
            }
        }
    }
}
