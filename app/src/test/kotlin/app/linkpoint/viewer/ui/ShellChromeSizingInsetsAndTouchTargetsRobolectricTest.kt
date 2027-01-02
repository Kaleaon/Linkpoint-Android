package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShellChromeSizingInsetsAndTouchTargetsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    private fun makeState(
        app: TestLinkpointApp,
        layout: app.linkpoint.viewer.theme.LayoutPack,
        selected: NavDestination = NavDestination.CHAT,
        isWide: Boolean = false,
        isCompactHeight: Boolean = false,
        snack: SnackbarHostState = SnackbarHostState(),
        onSelect: (NavDestination) -> Unit = {},
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$ 1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        snack = snack,
        host = app.host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = layout,
    )

    @Test
    fun terminalWireframeShell_clearsStatusBarInsetAndErrorBannerWithoutClipping() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking {
            app.host.errorRecoveryManager.setOnlineStatus(false)
        }
        val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_TERMINAL }
        lateinit var hostView: View

        try {
            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Box(Modifier.size(width = 390.dp, height = 440.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_TERMINAL,
                            state = makeState(
                                app = app,
                                layout = layout,
                                isWide = false,
                                isCompactHeight = true,
                            ),
                        ) {
                            Text("Terminal Body")
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val density = hostView.resources.displayMetrics.density
            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTop = (40f * density).toInt())
            }
            composeRule.waitForIdle()

            val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner").getBoundsInRoot()
            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
            val titleUnclippedBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()

            assertTrue(
                "ErrorRecoveryBanner top (${bannerBounds.top}) must clear 40.dp status bar inset",
                bannerBounds.top >= 39.dp,
            )
            assertTrue(
                "ErrorRecoveryBanner height (${bannerBounds.height}) must not be clipped",
                bannerBounds.height >= 24.dp,
            )
            assertTrue(
                "ShellHeaderRow title slot top (${titleSlotBounds.top}) must sit below ErrorRecoveryBanner bottom (${bannerBounds.bottom})",
                titleSlotBounds.top >= bannerBounds.bottom - 1.dp,
            )
            assertTrue(
                "ShellHeaderRow title slot clipped height (${titleSlotBounds.height}) must match unclipped height (${titleUnclippedBounds.height})",
                titleSlotBounds.height >= titleUnclippedBounds.height - 1.dp && titleSlotBounds.height >= 16.dp,
            )
        } finally {
            runBlocking {
                app.host.errorRecoveryManager.setOnlineStatus(true)
            }
        }
    }

    @Test
    fun swissGridShell_compactHeightScalesHeaderAt1_5xAnd2_0xFontScaleWithoutClipping() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking {
            app.host.errorRecoveryManager.setOnlineStatus(true)
        }
        val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.SWISS_GRID }
        var currentFontScale by mutableFloatStateOf(1.0f)
        var observedTitleLineHeightDp by mutableStateOf(0.dp)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = currentFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    val density = LocalDensity.current
                    observedTitleLineHeightDp = with(density) { MaterialTheme.typography.titleLarge.lineHeight.toDp() }
                    Box(Modifier.size(width = 390.dp, height = 440.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.SWISS_GRID,
                            state = makeState(
                                app = app,
                                layout = layout,
                                isWide = false,
                                isCompactHeight = true,
                            ),
                        ) {
                            Text("Swiss Body")
                        }
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnUiThread {
                currentFontScale = scale
            }
            composeRule.waitForIdle()

            val clippedBounds = composeRule.onNodeWithTag("shell_header_title_slot").getBoundsInRoot()
            val unclippedBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()

            assertTrue(
                "SwissGridShell compact title slot must not clip at ${scale}x fontScale " +
                    "(clipped=${clippedBounds.height}, unclipped=${unclippedBounds.height}, lineHeight=$observedTitleLineHeightDp)",
                clippedBounds.height >= unclippedBounds.height - 1.dp &&
                    clippedBounds.height >= observedTitleLineHeightDp - 1.dp,
            )
        }
    }

    @Test
    fun orbitalHudShell_reportsTopOverlayInsetClearsCanopyAndLiftsSnackbarAboveDockAndNavBar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        runBlocking {
            host.errorRecoveryManager.setOnlineStatus(true)
        }
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()

        val layout = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }
        val snackState = SnackbarHostState()
        var selected by mutableStateOf(NavDestination.WORLD)
        var reportedTopInsetDp by mutableStateOf(0.dp)
        var observedOverlayInsets by mutableStateOf(PaddingValues(0.dp))
        lateinit var hostView: View

        try {
            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                    LaunchedEffect(Unit) {
                        val _ = snackState.showSnackbar(
                            message = "Orbital snackbar clearance check",
                            duration = SnackbarDuration.Indefinite,
                        )
                    }
                    Box(Modifier.size(width = 390.dp, height = 780.dp)) {
                        CompositionLocalProvider(
                            LocalShellTopOverlayInsetReporter provides { reportedTopInsetDp = it },
                        ) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.ORBITAL_HUD,
                                state = makeState(
                                    app = app,
                                    layout = layout,
                                    selected = selected,
                                    isWide = false,
                                    isCompactHeight = false,
                                    snack = snackState,
                                    onSelect = { selected = it },
                                ),
                            ) {
                                observedOverlayInsets = LocalShellOverlayInsets.current
                                Box(Modifier.fillMaxSize())
                            }
                        }
                        TopOverlayStack(
                            host = host,
                            privacyShield = privacyShield,
                            topChromeInsetDp = reportedTopInsetDp,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val density = hostView.resources.displayMetrics.density
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (32f * density).toInt(),
                    navBottom = (48f * density).toInt(),
                )
            }
            composeRule.waitForIdle()

            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = "orbital-canopy-clearance-toast",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.FRIEND_PRESENCE,
                    title = "Orbit Alert",
                    subtitle = "Region",
                    body = "Canopy clearance toast",
                    timestampMs = System.currentTimeMillis(),
                    modal = false,
                ),
            )
            composeRule.waitForIdle()

            val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            val topOverlayBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
            val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
            val snackbarBounds = composeRule.onNodeWithText("Orbital snackbar clearance check").getUnclippedBoundsInRoot()

            assertTrue(
                "OrbitalHudShell must report top overlay inset >= canopy bottom ($reportedTopInsetDp vs ${canopyBounds.bottom})",
                reportedTopInsetDp >= canopyBounds.bottom - 1.dp,
            )
            assertTrue(
                "TopOverlayStack top (${topOverlayBounds.top}) must render below orbitalCanopy bottom (${canopyBounds.bottom})",
                topOverlayBounds.top >= canopyBounds.bottom - 1.dp,
            )
            assertTrue(
                "OrbitalHudShell bottom overlay inset (${observedOverlayInsets.calculateBottomPadding()}) must include both dock and 48.dp nav bar",
                observedOverlayInsets.calculateBottomPadding() >= (780.dp - dockBounds.top) - 1.dp,
            )
            assertTrue(
                "LinkpointSnackbarHost bottom (${snackbarBounds.bottom}) must render above orbitalDock top (${dockBounds.top})",
                snackbarBounds.bottom <= dockBounds.top + 1.dp,
            )

            // Leaving WORLD (floatOverWorld = false) must reset LocalShellTopOverlayInsetReporter to 0.dp.
            composeRule.runOnUiThread {
                selected = NavDestination.CHAT
            }
            composeRule.waitForIdle()
            assertEquals(
                "Leaving OrbitalHudShell WORLD mode must reset reported top overlay inset to 0.dp",
                0.dp,
                reportedTopInsetDp,
            )
        } finally {
            host.notificationPresentation.reset()
            host.quickReplyToasts.clear()
        }
    }

    @Test
    fun adaptiveRailOverflowOverlay_meets48dpTouchTargetHeightOnLandscapePhones() {
        var currentHeight by mutableStateOf(360.dp)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.runtime.key(currentHeight) {
                    Box(Modifier.size(width = 800.dp, height = currentHeight)) {
                        ScrollableShellRail(
                            baseWidth = 88.dp,
                            baseItemHeight = 64.dp,
                            applySystemBarPadding = false,
                            modifier = Modifier.testTag("test_overflow_rail"),
                        ) {
                            repeat(12) { index ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(64.dp)
                                        .testTag("rail_dest_$index"),
                                ) {
                                    Text("Dest $index")
                                }
                            }
                        }
                    }
                }
            }
        }

        for (heightDp in listOf(360.dp, 412.dp)) {
            composeRule.runOnUiThread {
                currentHeight = heightDp
            }
            composeRule.waitForIdle()

            val bottomBounds = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").getUnclippedBoundsInRoot()
            assertTrue(
                "adaptive_rail_overflow_bottom height (${bottomBounds.height}) must be >= 48.dp at height=$heightDp",
                bottomBounds.height >= 47.5.dp,
            )

            val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
            composeRule.waitForIdle()

            val topBounds = composeRule.onNodeWithTag("adaptive_rail_overflow_top").getUnclippedBoundsInRoot()
            assertTrue(
                "adaptive_rail_overflow_top height (${topBounds.height}) must be >= 48.dp at height=$heightDp",
                topBounds.height >= 47.5.dp,
            )
        }
    }

    @Test
    fun adaptiveRailOverflowBottom_docksOutsideScrollViewportWithoutOverlappingVisibleItems() {
        var currentHeight by mutableStateOf(320.dp)
        var useM3Rail by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.runtime.key(currentHeight, useM3Rail) {
                    Box(Modifier.size(width = 800.dp, height = currentHeight)) {
                        if (useM3Rail) {
                            AdaptiveM3NavigationRail(
                                containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surface,
                                contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
                                windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                                baseItemHeight = 64.dp,
                            ) {
                                repeat(12) { index ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(64.dp)
                                            .testTag("rail_dest_$index"),
                                    ) {
                                        Text("Dest $index")
                                    }
                                }
                            }
                        } else {
                            ScrollableShellRail(
                                baseWidth = 88.dp,
                                baseItemHeight = 64.dp,
                                applySystemBarPadding = false,
                                modifier = Modifier.testTag("test_overflow_rail"),
                            ) {
                                repeat(12) { index ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(64.dp)
                                            .testTag("rail_dest_$index"),
                                    ) {
                                        Text("Dest $index")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        for (m3 in listOf(false, true)) {
            for (heightDp in listOf(320.dp, 360.dp)) {
                composeRule.runOnUiThread {
                    useM3Rail = m3
                    currentHeight = heightDp
                }
                composeRule.waitForIdle()

                val bottomNode = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom")
                val bottomBoundsDp = bottomNode.getUnclippedBoundsInRoot()
                assertTrue(
                    "adaptive_rail_overflow_bottom height (${bottomBoundsDp.height}) must be >= 48.dp (m3=$m3, h=$heightDp)",
                    bottomBoundsDp.height >= 47.5.dp,
                )
                val bottomTopPx = bottomNode.fetchSemanticsNode().boundsInRoot.top

                for (index in 0 until 12) {
                    val itemRect = composeRule.onNodeWithTag("rail_dest_$index").fetchSemanticsNode().boundsInRoot
                    if (itemRect.height > 0f && itemRect.top < bottomTopPx) {
                        assertTrue(
                            "Visible rail_dest_$index bottom (${itemRect.bottom}) must not overlap " +
                                "adaptive_rail_overflow_bottom top ($bottomTopPx) (m3=$m3, h=$heightDp)",
                            itemRect.bottom <= bottomTopPx + 0.5f,
                        )
                    }
                }
            }
        }
    }
}
