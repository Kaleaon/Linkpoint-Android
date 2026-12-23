package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrbitalHudShellOverlayComposeRobolectricTest {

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
    fun compactWorldOrbitalHudClearsCanopyDockAndSystemBarsWithoutDoublePadding() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-compact.mp3")
        val snackbarHostState = SnackbarHostState()
        lateinit var hostView: View
        var reportedTopInsetDp by mutableStateOf(0.dp)
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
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
                            measuredOverlayInsets = LocalShellOverlayInsets.current
                            ShellBodyWithOverlayInsets(
                                host = app.host,
                                destination = NavDestination.WORLD,
                                shellHeight = 844.dp,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("orbital_world_viewport_bounds"),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current)
                                            .testTag("orbital_world_hud_bounds"),
                                    ) {
                                        ThemedDockedSheetSurface(
                                            accentColor = MaterialTheme.colorScheme.primary,
                                            paneTitleText = "Docked tool sheet",
                                            showDragHandle = false,
                                            applyNavigationBarsPadding = true,
                                            applyImePadding = true,
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .fillMaxWidth()
                                                .testTag("orbital_docked_sheet"),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(80.dp)
                                                    .testTag("orbital_docked_sheet_content"),
                                            )
                                        }
                                    }
                                }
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

        val statusTopDp = 28f
        val navBottomDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = 12f,
                cutoutRightDp = 12f,
            )
        }
        CoroutineScope(Dispatchers.Main.immediate).launch {
            val _ = snackbarHostState.showSnackbar("Orbital compact snackbar", duration = SnackbarDuration.Indefinite)
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val topOverlayBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
        val parcelAudioBounds = composeRule.onNodeWithTag("parcel_audio_bar").getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithText("Orbital compact snackbar").getUnclippedBoundsInRoot()
        val viewportBounds = composeRule.onNodeWithTag("orbital_world_viewport_bounds").getUnclippedBoundsInRoot()
        val hudBounds = composeRule.onNodeWithTag("orbital_world_hud_bounds").getUnclippedBoundsInRoot()
        val dockedSheetContentBounds = composeRule.onNodeWithTag("orbital_docked_sheet_content").getUnclippedBoundsInRoot()

        assertTrue(
            "Reported top overlay inset ($reportedTopInsetDp) must cover outer canopy bottom (${canopyBounds.bottom})",
            reportedTopInsetDp.value >= canopyBounds.bottom.value - 1f,
        )
        assertEquals(
            "Reported top inset must match LocalShellOverlayInsets top",
            measuredOverlayInsets.calculateTopPadding().value,
            reportedTopInsetDp.value,
            1f,
        )
        assertTrue(
            "TopOverlayStack ($topOverlayBounds) must not intersect shell_orbital_canopy ($canopyBounds)",
            !intersects(topOverlayBounds, canopyBounds) && topOverlayBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "ParcelAudioBar ($parcelAudioBounds) must clear status bar and shell_orbital_canopy ($canopyBounds)",
            !intersects(parcelAudioBounds, canopyBounds) &&
                parcelAudioBounds.top.value >= canopyBounds.bottom.value - 1f &&
                parcelAudioBounds.top.value >= statusTopDp,
        )
        assertTrue(
            "Snackbar ($snackbarBounds) must sit above lifted shell_orbital_dock ($dockBounds)",
            !intersects(snackbarBounds, dockBounds) && snackbarBounds.bottom.value <= dockBounds.top.value + 1f,
        )
        assertEquals(
            "World 3D viewport must remain full-bleed at y = 0.dp behind Orbital canopy and ParcelAudioBar",
            0f,
            viewportBounds.top.value,
            1f,
        )
        // WorldViewportAndOverlayHost must clear canopy + ParcelAudioBar without double-counting canopy or status bar.
        assertEquals(
            "World HUD top must equal canopy overlay top + ParcelAudioBar height without double padding",
            measuredOverlayInsets.calculateTopPadding().value + parcelAudioBounds.height.value,
            hudBounds.top.value,
            2f,
        )
        assertEquals(
            "World HUD bottom must match single overlay bottom inset without double nav-bar padding",
            844f - measuredOverlayInsets.calculateBottomPadding().value,
            hudBounds.bottom.value,
            2f,
        )
        assertEquals(
            "ThemedDockedSheetSurface must not double-count bottom navigation bar padding",
            hudBounds.bottom.value,
            dockedSheetContentBounds.bottom.value,
            2f,
        )

        // When IME opens, dock hides, floating content lifts by IME height, and snackbar clears the IME.
        val imeBottomDp = 240f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = 12f,
                cutoutRightDp = 12f,
                imeBottomDp = imeBottomDp,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()
        assertEquals(0.dp, measuredOverlayInsets.calculateBottomPadding())
        val imeViewportBounds = composeRule.onNodeWithTag("orbital_world_viewport_bounds").getUnclippedBoundsInRoot()
        val imeHudBounds = composeRule.onNodeWithTag("orbital_world_hud_bounds").getUnclippedBoundsInRoot()
        assertEquals(
            "Floating content container must shrink by 240dp IME height so split-cockpit Chat clears the keyboard",
            844f - imeBottomDp,
            imeViewportBounds.bottom.value,
            2f,
        )
        assertEquals(
            "World HUD bottom must clear 240dp IME without double IME padding",
            844f - imeBottomDp,
            imeHudBounds.bottom.value,
            2f,
        )
        val imeSnackbarBounds = composeRule.onNodeWithText("Orbital compact snackbar").getUnclippedBoundsInRoot()
        assertTrue(
            "Snackbar bottom (${imeSnackbarBounds.bottom}) must clear 240dp IME (${844f - imeBottomDp}dp)",
            imeSnackbarBounds.bottom.value <= 844f - imeBottomDp + 2f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideWorldOrbitalHudClearsRailCanopyAndResetsReportedInsetOnMergeNonWorldAndDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-wide.mp3")
        val snackbarHostState = SnackbarHostState()
        lateinit var hostView: View
        var reportedTopInsetDp by mutableStateOf(0.dp)
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var isCompactHeight by mutableStateOf(false)
        var showShell by mutableStateOf(true)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                Box(Modifier.fillMaxSize()) {
                    if (showShell) {
                        CompositionLocalProvider(
                            LocalShellTopOverlayInsetReporter provides { reportedTopInsetDp = it },
                        ) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.ORBITAL_HUD,
                                state = ShellChromeState(
                                    title = "World",
                                    subtitle = "Ahern (128, 128, 24)",
                                    balance = "L$ 4,250",
                                    isWide = true,
                                    isCompactHeight = isCompactHeight,
                                    snack = snackbarHostState,
                                    host = app.host,
                                    onOpenBalance = {},
                                    onOpenMyProfile = {},
                                    onOpenAppearance = {},
                                    onLogout = {},
                                    selectedDestination = selectedDestination,
                                    onSelectDestination = { selectedDestination = it },
                                    layout = orbitalLayout(),
                                ),
                            ) {
                                measuredOverlayInsets = LocalShellOverlayInsets.current
                                ShellBodyWithOverlayInsets(
                                    host = app.host,
                                    destination = selectedDestination,
                                    shellHeight = if (isCompactHeight) 360.dp else 768.dp,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("orbital_wide_world_viewport_bounds"),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current)
                                                .testTag("orbital_wide_world_hud_bounds"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    TopOverlayStack(
                        host = app.host,
                        privacyShield = PrivacyShieldState(screenshotNoticeVisible = true),
                        topChromeInsetDp = if (showShell) reportedTopInsetDp else 0.dp,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }

        val statusTopDp = 24f
        val navBottomDp = 20f
        val cutoutLeftDp = 32f
        val cutoutRightDp = 16f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        CoroutineScope(Dispatchers.Main.immediate).launch {
            val _ = snackbarHostState.showSnackbar("Orbital wide snackbar", duration = SnackbarDuration.Indefinite)
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail").getUnclippedBoundsInRoot()
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val topOverlayBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
        val parcelAudioBounds = composeRule.onNodeWithTag("parcel_audio_bar").getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithText("Orbital wide snackbar").getUnclippedBoundsInRoot()
        val viewportBounds = composeRule.onNodeWithTag("orbital_wide_world_viewport_bounds").getUnclippedBoundsInRoot()
        val hudBounds = composeRule.onNodeWithTag("orbital_wide_world_hud_bounds").getUnclippedBoundsInRoot()

        assertTrue(
            "Wide Orbital rail ($railBounds) must include start cutout ($cutoutLeftDp dp) + 68dp rail",
            railBounds.right.value >= cutoutLeftDp + 67.5f,
        )
        assertEquals(
            "LocalShellOverlayInsets start must match measured outer rail width",
            railBounds.right.value,
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            2f,
        )
        assertTrue(
            "Wide Orbital reported top inset ($reportedTopInsetDp) must clear canopy bottom (${canopyBounds.bottom})",
            reportedTopInsetDp.value >= canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "TopOverlayStack ($topOverlayBounds) must not intersect shell_orbital_canopy ($canopyBounds)",
            !intersects(topOverlayBounds, canopyBounds) && topOverlayBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "ParcelAudioBar ($parcelAudioBounds) must clear both shell_orbital_rail ($railBounds) and shell_orbital_canopy ($canopyBounds)",
            !intersects(parcelAudioBounds, railBounds) &&
                !intersects(parcelAudioBounds, canopyBounds) &&
                parcelAudioBounds.left.value >= railBounds.right.value - 1f &&
                parcelAudioBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "Wide snackbar ($snackbarBounds) must clear shell_orbital_rail ($railBounds) and bottom nav bar ($navBottomDp dp)",
            !intersects(snackbarBounds, railBounds) &&
                snackbarBounds.left.value >= railBounds.right.value - 1f &&
                snackbarBounds.bottom.value <= 768f - navBottomDp + 2f,
        )
        assertEquals(
            "Wide World 3D viewport must remain full-bleed at y = 0.dp behind canopy and ParcelAudioBar",
            0f,
            viewportBounds.top.value,
            1f,
        )
        // WorldViewportAndOverlayHost must NOT double-pad start cutout, canopy, or top status bar.
        assertEquals(
            "Wide World HUD left must equal single overlay start inset without double start-cutout padding",
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            hudBounds.left.value,
            2f,
        )
        assertEquals(
            "Wide World HUD top must equal canopy overlay top + ParcelAudioBar height without double padding",
            measuredOverlayInsets.calculateTopPadding().value + parcelAudioBounds.height.value,
            hudBounds.top.value,
            2f,
        )

        // Switching to a non-World tab resets top inset reporting to 0.dp.
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.CHAT
        }
        composeRule.waitForIdle()
        assertEquals("Non-World tab must reset reported top overlay inset to 0.dp", 0.dp, reportedTopInsetDp)

        // Returning to World with compact height merges header into rail and resets reported top inset to 0.dp when online.
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.WORLD
            isCompactHeight = true
        }
        composeRule.waitForIdle()
        assertEquals("Merged rail header must reset reported top overlay inset to 0.dp when online", 0.dp, reportedTopInsetDp)

        // Showing ErrorRecoveryBanner in merged landscape mode must report its measured height instead of 0.dp.
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        composeRule.waitForIdle()
        try {
            val errorBannerBounds = composeRule.onNodeWithTag("error_recovery_banner").getUnclippedBoundsInRoot()
            assertTrue(
                "Merged landscape ErrorRecoveryBanner must report top overlay inset covering banner bottom (${errorBannerBounds.bottom}), got $reportedTopInsetDp",
                reportedTopInsetDp.value >= errorBannerBounds.bottom.value - 1f && reportedTopInsetDp.value > statusTopDp,
            )
            assertEquals(
                "Reported top inset must match LocalShellOverlayInsets top for merged ErrorRecoveryBanner",
                measuredOverlayInsets.calculateTopPadding().value,
                reportedTopInsetDp.value,
                1f,
            )
            val mergedBannerHudBounds = composeRule.onNodeWithTag("orbital_wide_world_hud_bounds").getUnclippedBoundsInRoot()
            assertTrue(
                "World HUD top (${mergedBannerHudBounds.top}) must clear merged ErrorRecoveryBanner ($reportedTopInsetDp)",
                mergedBannerHudBounds.top.value >= reportedTopInsetDp.value - 1f,
            )
        } finally {
            runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        }
        composeRule.waitForIdle()
        assertEquals("Clearing ErrorRecoveryBanner must reset merged top overlay inset to 0.dp", 0.dp, reportedTopInsetDp)

        // Restoring standard height re-reports positive inset; disposing (Zen mode) resets to 0.dp.
        composeRule.runOnUiThread {
            isCompactHeight = false
        }
        composeRule.waitForIdle()
        assertTrue("Restored tall World layout must report positive top inset", reportedTopInsetDp > 0.dp)

        composeRule.runOnUiThread {
            showShell = false
        }
        composeRule.waitForIdle()
        assertEquals("Disposing OrbitalHudShell (e.g. Zen mode) must reset reported top inset to 0.dp", 0.dp, reportedTopInsetDp)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun nonWorldWideOrbitalCanopyDoesNotDoublePadStartCutout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                Box(Modifier.fillMaxSize()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Chat",
                            subtitle = "Nearby",
                            balance = "L$ 4,250",
                            isWide = true,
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
        }

        val statusTopDp = 24f
        val cutoutLeftDp = 40f
        val cutoutRightDp = 20f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail").getUnclippedBoundsInRoot()
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val expectedPanelGapDp = LpLayoutModel.geometryFor(orbitalLayout().key).panelGapDp.toFloat()

        // Rail already clears cutoutLeftDp (40dp). Canopy sits after rail + ~1dp divider + panelGap,
        // NOT rail + divider + cutoutLeftDp + panelGap.
        val gapAfterRail = canopyBounds.left.value - railBounds.right.value
        assertTrue(
            "Non-World wide canopy gap after rail ($gapAfterRail dp) must equal divider + panelGap " +
                "($expectedPanelGapDp dp) without redundant ${cutoutLeftDp}dp start-cutout padding",
            abs(gapAfterRail - expectedPanelGapDp) <= 4f,
        )
        assertTrue(
            "Non-World wide canopy top (${canopyBounds.top}) must still clear status bar ($statusTopDp dp)",
            canopyBounds.top.value >= statusTopDp,
        )
        assertTrue(
            "Non-World wide canopy right (${canopyBounds.right}) must still clear end cutout ($cutoutRightDp dp)",
            canopyBounds.right.value <= 1024f - cutoutRightDp - expectedPanelGapDp + 2f,
        )
    }

    @Test
    fun liquidGlassWorldHudDoesNotDoublePadSystemBars() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))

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
                    measuredOverlayInsets = LocalShellOverlayInsets.current
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current)
                            .testTag("liquid_glass_world_hud_bounds"),
                    )
                }
            }
        }

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 28f,
                navBottomDp = 24f,
                cutoutLeftDp = 16f,
                cutoutRightDp = 16f,
            )
        }
        composeRule.waitForIdle()

        val hudBounds = composeRule.onNodeWithTag("liquid_glass_world_hud_bounds").getUnclippedBoundsInRoot()
        assertEquals(
            "LiquidGlass World HUD top must match single overlay top inset without double status-bar padding",
            measuredOverlayInsets.calculateTopPadding().value,
            hudBounds.top.value,
            2f,
        )
        assertEquals(
            "LiquidGlass World HUD bottom must match single overlay bottom inset without double nav-bar padding",
            844f - measuredOverlayInsets.calculateBottomPadding().value,
            hudBounds.bottom.value,
            2f,
        )
        assertEquals(
            "LiquidGlass World HUD left must still clear side display cutout",
            16f,
            hudBounds.left.value,
            2f,
        )
        assertEquals(
            "LiquidGlass World HUD right must still clear end display cutout",
            390f - 16f,
            hudBounds.right.value,
            2f,
        )
    }

    @Test
    fun orbitalRailBaseHeaderHeightBudgetsMergedHeaderAndBeaconDot() {
        val standardHeight = resolveOrbitalRailBaseHeaderHeight(mergeHeaderIntoRail = false)
        val mergedHeight = resolveOrbitalRailBaseHeaderHeight(mergeHeaderIntoRail = true)
        assertEquals(10.dp, standardHeight)
        assertTrue(
            "Merged Orbital rail baseHeaderHeight ($mergedHeight) must exceed standard ($standardHeight) " +
                "to budget ShellCompactRailHeaderSection (48dp) plus the 10dp beacon dot",
            mergedHeight >= 58.dp && mergedHeight > standardHeight,
        )
    }

    private fun samplePresentationState() = ExternalPresentationState(
        availableDisplays = listOf(
            ExternalPresentationDisplay(
                displayId = 1,
                name = "External Display",
                widthPx = 1920,
                heightPx = 1080,
                refreshRateHz = 60f,
            ),
        ),
        theaterModeEnabled = true,
        activeDisplayId = 1,
        activeDisplayName = "External Display",
        activeDisplayWidthPx = 1920,
        activeDisplayHeightPx = 1080,
        externalSurfaceReady = true,
    )

    @Test
    fun worldTouchCockpitAndLoupeClearOrbitalHudChromeInPortrait() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            hostView = LocalView.current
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
                    ),
                ) {
                    measuredOverlayInsets = LocalShellOverlayInsets.current
                    Box(Modifier.fillMaxSize()) {
                        WorldTouchCockpit(
                            presentationState = samplePresentationState(),
                            cameraRig = remember { CameraRig() },
                            bodyYawRadiansProvider = { 0f },
                            onToggleShowWornHuds = {},
                            onExitTheaterMode = {},
                            chatContent = { Text("Chat") },
                            radarContent = { Text("Radar") },
                            inventoryContent = { Text("Inventory") },
                            phototoolsContent = { Text("Phototools") },
                            driveState = TouchCockpitDriveState(isConnected = true, isSeated = true),
                            modifier = Modifier
                                .fillMaxSize()
                                .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current),
                        )
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = null,
                            reticleX = 12f,
                            reticleY = 16f,
                            pinOnRelease = false,
                            onTogglePinOnRelease = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        val statusTopDp = 28f
        val navBottomDp = 24f
        val cutoutLeftDp = 12f
        val cutoutRightDp = 12f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val cockpitBounds = composeRule.onNodeWithTag("world_touch_cockpit").getUnclippedBoundsInRoot()
        val loupeOverlayBounds = composeRule.onNodeWithTag("world_hud_loupe_overlay").getUnclippedBoundsInRoot()
        val loupeGroupBounds = composeRule.onNodeWithTag("world_hud_loupe_lens_group").getUnclippedBoundsInRoot()
        val loupeCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()

        assertTrue(
            "Portrait Orbital cockpit ($cockpitBounds) must not intersect canopy ($canopyBounds)",
            !intersects(cockpitBounds, canopyBounds) && cockpitBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "Portrait Orbital cockpit ($cockpitBounds) must not intersect dock ($dockBounds)",
            !intersects(cockpitBounds, dockBounds) && cockpitBounds.bottom.value <= dockBounds.top.value + 1f,
        )
        assertEquals(
            "Portrait Orbital cockpit top must match single overlay top inset",
            measuredOverlayInsets.calculateTopPadding().value,
            cockpitBounds.top.value,
            2f,
        )
        assertEquals(
            "Portrait Orbital cockpit bottom must match single overlay bottom inset",
            844f - measuredOverlayInsets.calculateBottomPadding().value,
            cockpitBounds.bottom.value,
            2f,
        )
        assertEquals(cutoutLeftDp, cockpitBounds.left.value, 2f)
        assertEquals(390f - cutoutRightDp, cockpitBounds.right.value, 2f)

        assertEquals(0f, loupeOverlayBounds.left.value, 1f)
        assertEquals(0f, loupeOverlayBounds.top.value, 1f)
        assertEquals(390f, loupeOverlayBounds.right.value, 1f)
        assertEquals(844f, loupeOverlayBounds.bottom.value, 1f)
        assertTrue(
            "Portrait Orbital loupe circle ($loupeCircleBounds) must not intersect canopy ($canopyBounds)",
            !intersects(loupeCircleBounds, canopyBounds),
        )
        assertEquals(
            "Portrait Orbital loupe top must match single overlay top inset + 12dp margin",
            measuredOverlayInsets.calculateTopPadding().value + 12f,
            loupeCircleBounds.top.value,
            2f,
        )
        assertEquals(
            "Portrait Orbital loupe left must clear left cutout + 12dp margin",
            cutoutLeftDp + 12f,
            loupeGroupBounds.left.value,
            2f,
        )

        // When IME opens, bottom dock hides and cockpit restores safeDrawing bottom clearance for IME.
        val imeBottomDp = 240f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
                imeBottomDp = imeBottomDp,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()
        assertEquals(0.dp, measuredOverlayInsets.calculateBottomPadding())
        val imeCockpitBounds = composeRule.onNodeWithTag("world_touch_cockpit").getUnclippedBoundsInRoot()
        assertEquals(
            "Cockpit bottom must clear 240dp IME when Orbital dock hides",
            844f - imeBottomDp,
            imeCockpitBounds.bottom.value,
            2f,
        )
    }

    @Test
    fun worldTouchCockpitAndLoupeClearOrbitalHudChromeInLandscape() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            hostView = LocalView.current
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
                    ),
                ) {
                    measuredOverlayInsets = LocalShellOverlayInsets.current
                    Box(Modifier.fillMaxSize()) {
                        WorldTouchCockpit(
                            presentationState = samplePresentationState(),
                            cameraRig = remember { CameraRig() },
                            bodyYawRadiansProvider = { 0f },
                            onToggleShowWornHuds = {},
                            onExitTheaterMode = {},
                            chatContent = { Text("Chat") },
                            radarContent = { Text("Radar") },
                            inventoryContent = { Text("Inventory") },
                            phototoolsContent = { Text("Phototools") },
                            driveState = TouchCockpitDriveState(isConnected = true, isSeated = true),
                            modifier = Modifier
                                .fillMaxSize()
                                .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current),
                        )
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = null,
                            reticleX = 12f,
                            reticleY = 16f,
                            pinOnRelease = false,
                            onTogglePinOnRelease = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        val statusTopDp = 24f
        val navBottomDp = 20f
        val cutoutLeftDp = 32f
        val cutoutRightDp = 16f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail").getUnclippedBoundsInRoot()
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val cockpitBounds = composeRule.onNodeWithTag("world_touch_cockpit").getUnclippedBoundsInRoot()
        val loupeGroupBounds = composeRule.onNodeWithTag("world_hud_loupe_lens_group").getUnclippedBoundsInRoot()
        val loupeCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()

        assertTrue(
            "Landscape Orbital cockpit ($cockpitBounds) must not intersect rail ($railBounds)",
            !intersects(cockpitBounds, railBounds) && cockpitBounds.left.value >= railBounds.right.value - 1f,
        )
        assertTrue(
            "Landscape Orbital cockpit ($cockpitBounds) must not intersect canopy ($canopyBounds)",
            !intersects(cockpitBounds, canopyBounds) && cockpitBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        assertEquals(
            "Landscape Orbital cockpit left must match single start overlay inset without double cutout padding",
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            cockpitBounds.left.value,
            2f,
        )
        assertEquals(
            "Landscape Orbital cockpit top must match single top overlay inset without double status-bar padding",
            measuredOverlayInsets.calculateTopPadding().value,
            cockpitBounds.top.value,
            2f,
        )
        assertEquals(1024f - cutoutRightDp, cockpitBounds.right.value, 2f)
        assertEquals(768f - navBottomDp, cockpitBounds.bottom.value, 2f)

        assertTrue(
            "Landscape Orbital loupe circle ($loupeCircleBounds) must not intersect rail ($railBounds) or canopy ($canopyBounds)",
            !intersects(loupeCircleBounds, railBounds) && !intersects(loupeCircleBounds, canopyBounds),
        )
        assertEquals(
            "Landscape Orbital loupe left must match single start overlay inset + 12dp margin",
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value + 12f,
            loupeGroupBounds.left.value,
            2f,
        )
        assertEquals(
            "Landscape Orbital loupe top must match single top overlay inset + 12dp margin",
            measuredOverlayInsets.calculateTopPadding().value + 12f,
            loupeCircleBounds.top.value,
            2f,
        )
    }

    @Test
    fun worldTouchCockpitAndLoupeClearLiquidGlassChromeInPortrait() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))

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
                    measuredOverlayInsets = LocalShellOverlayInsets.current
                    Box(Modifier.fillMaxSize()) {
                        WorldTouchCockpit(
                            presentationState = samplePresentationState(),
                            cameraRig = remember { CameraRig() },
                            bodyYawRadiansProvider = { 0f },
                            onToggleShowWornHuds = {},
                            onExitTheaterMode = {},
                            chatContent = { Text("Chat") },
                            radarContent = { Text("Radar") },
                            inventoryContent = { Text("Inventory") },
                            phototoolsContent = { Text("Phototools") },
                            driveState = TouchCockpitDriveState(isConnected = true, isSeated = true),
                            modifier = Modifier
                                .fillMaxSize()
                                .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current),
                        )
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = null,
                            reticleX = 12f,
                            reticleY = 16f,
                            pinOnRelease = false,
                            onTogglePinOnRelease = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        val statusTopDp = 28f
        val navBottomDp = 24f
        val cutoutLeftDp = 16f
        val cutoutRightDp = 16f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_liquid_glass_dock").getUnclippedBoundsInRoot()
        val cockpitBounds = composeRule.onNodeWithTag("world_touch_cockpit").getUnclippedBoundsInRoot()
        val loupeGroupBounds = composeRule.onNodeWithTag("world_hud_loupe_lens_group").getUnclippedBoundsInRoot()
        val loupeCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()

        assertTrue(
            "Portrait LiquidGlass cockpit ($cockpitBounds) must not intersect topbar ($topBarBounds)",
            !intersects(cockpitBounds, topBarBounds) && cockpitBounds.top.value >= topBarBounds.bottom.value - 1f,
        )
        assertTrue(
            "Portrait LiquidGlass cockpit ($cockpitBounds) must not intersect dock ($dockBounds)",
            !intersects(cockpitBounds, dockBounds) && cockpitBounds.bottom.value <= dockBounds.top.value + 1f,
        )
        assertEquals(measuredOverlayInsets.calculateTopPadding().value, cockpitBounds.top.value, 2f)
        assertEquals(844f - measuredOverlayInsets.calculateBottomPadding().value, cockpitBounds.bottom.value, 2f)
        assertEquals(cutoutLeftDp, cockpitBounds.left.value, 2f)
        assertEquals(390f - cutoutRightDp, cockpitBounds.right.value, 2f)

        assertTrue(
            "Portrait LiquidGlass loupe ($loupeCircleBounds) must not intersect topbar ($topBarBounds)",
            !intersects(loupeCircleBounds, topBarBounds),
        )
        assertEquals(measuredOverlayInsets.calculateTopPadding().value + 12f, loupeCircleBounds.top.value, 2f)
        assertEquals(cutoutLeftDp + 12f, loupeGroupBounds.left.value, 2f)
    }

    @Test
    fun worldTouchCockpitAndLoupeClearLiquidGlassChromeInLandscape() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            hostView = LocalView.current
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
                    measuredOverlayInsets = LocalShellOverlayInsets.current
                    Box(Modifier.fillMaxSize()) {
                        WorldTouchCockpit(
                            presentationState = samplePresentationState(),
                            cameraRig = remember { CameraRig() },
                            bodyYawRadiansProvider = { 0f },
                            onToggleShowWornHuds = {},
                            onExitTheaterMode = {},
                            chatContent = { Text("Chat") },
                            radarContent = { Text("Radar") },
                            inventoryContent = { Text("Inventory") },
                            phototoolsContent = { Text("Phototools") },
                            driveState = TouchCockpitDriveState(isConnected = true, isSeated = true),
                            modifier = Modifier
                                .fillMaxSize()
                                .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current),
                        )
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = null,
                            reticleX = 12f,
                            reticleY = 16f,
                            pinOnRelease = false,
                            onTogglePinOnRelease = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        val statusTopDp = 24f
        val navBottomDp = 20f
        val cutoutLeftDp = 32f
        val cutoutRightDp = 16f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail").getUnclippedBoundsInRoot()
        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot()
        val cockpitBounds = composeRule.onNodeWithTag("world_touch_cockpit").getUnclippedBoundsInRoot()
        val loupeGroupBounds = composeRule.onNodeWithTag("world_hud_loupe_lens_group").getUnclippedBoundsInRoot()
        val loupeCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()

        assertTrue(
            "Landscape LiquidGlass cockpit ($cockpitBounds) must not intersect rail ($railBounds)",
            !intersects(cockpitBounds, railBounds) && cockpitBounds.left.value >= railBounds.right.value - 1f,
        )
        assertTrue(
            "Landscape LiquidGlass cockpit ($cockpitBounds) must not intersect topbar ($topBarBounds)",
            !intersects(cockpitBounds, topBarBounds) && cockpitBounds.top.value >= topBarBounds.bottom.value - 1f,
        )
        assertEquals(
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            cockpitBounds.left.value,
            2f,
        )
        assertEquals(measuredOverlayInsets.calculateTopPadding().value, cockpitBounds.top.value, 2f)
        assertEquals(1024f - cutoutRightDp, cockpitBounds.right.value, 2f)
        assertEquals(768f - navBottomDp, cockpitBounds.bottom.value, 2f)

        assertTrue(
            "Landscape LiquidGlass loupe ($loupeCircleBounds) must not intersect rail ($railBounds) or topbar ($topBarBounds)",
            !intersects(loupeCircleBounds, railBounds) && !intersects(loupeCircleBounds, topBarBounds),
        )
        assertEquals(
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value + 12f,
            loupeGroupBounds.left.value,
            2f,
        )
        assertEquals(measuredOverlayInsets.calculateTopPadding().value + 12f, loupeCircleBounds.top.value, 2f)
    }

    @Test
    fun tabletopCollapsedExpandChipClearsOrbitalDockAndBookExpandChipClearsEndCutout() {
        RuntimeEnvironment.setQualifiers("w411dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var splitMode by mutableStateOf(SplitCockpitMode.TABLETOP)

        composeRule.setContent {
            hostView = LocalView.current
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
                        splitMode = splitMode,
                        isSplitCockpitOpen = false,
                        viewportWidthDp = 411.dp,
                    ),
                ) {
                    RootDestinationBody(
                        host = app.host,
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

        val statusTopDp = 28f
        val navBottomDp = 24f
        val cutoutRightDp = 18f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val tabletopChipBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertTrue(
            "Tabletop split_cockpit_expand ($tabletopChipBounds) must clear floating shell_orbital_dock ($dockBounds)",
            !intersects(tabletopChipBounds, dockBounds) && tabletopChipBounds.bottom.value <= dockBounds.top.value + 1f,
        )

        // When IME opens in tabletop mode, dock hides and expand chip collapses cleanly without leftover dock padding.
        val imeBottomDp = 240f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutRightDp = cutoutRightDp,
                imeBottomDp = imeBottomDp,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()
        val imeChipBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertEquals(
            "Tabletop split_cockpit_expand must sit 8dp above IME without leftover dock padding",
            844f - imeBottomDp - 8f,
            imeChipBounds.bottom.value,
            2f,
        )

        // In book mode with 0dp end overlay inset, expand chip clears end display cutout + 8dp.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutRightDp = cutoutRightDp,
            )
            splitMode = SplitCockpitMode.BOOK
        }
        composeRule.waitForIdle()

        val bookChipBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertEquals(
            "Book split_cockpit_expand must clear end display cutout + 8dp",
            411f - cutoutRightDp - 8f,
            bookChipBounds.right.value,
            2f,
        )
    }

    @Test
    fun tabletopSplitCockpitPartitionsOrbitalOverlayInsetsWithoutDoublePadding() {
        RuntimeEnvironment.setQualifiers("w411dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var primaryOverlayInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeTopPx = with(density) { 410.dp.roundToPx() }
            val hingeBottomPx = with(density) { 434.dp.roundToPx() }
            val containerWidthPx = with(density) { 411.dp.toPx() }
            val containerHeightPx = with(density) { 844.dp.toPx() }
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(0, hingeTopPx, containerWidthPx.toInt(), hingeBottomPx),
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
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 411.dp,
                        ),
                    ) {
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.TABLETOP,
                            currentPosture = tabletopPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = containerWidthPx,
                            containerMaxHeightPx = containerHeightPx,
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
                                primaryOverlayInsets = LocalShellOverlayInsets.current
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current)
                                        .testTag("tabletop_world_hud_bounds"),
                                )
                            },
                        )
                    }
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

        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val worldHudBounds = composeRule.onNodeWithTag("tabletop_world_hud_bounds").getUnclippedBoundsInRoot()
        val splitPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()

        assertEquals(
            "Top World pane in tabletop mode must receive 0.dp bottom overlay inset",
            0.dp,
            primaryOverlayInsets.calculateBottomPadding(),
        )
        assertEquals(
            "Top World HUD must reach hinge top without bottom dock/nav padding above the hinge",
            hingeBounds.top.value,
            worldHudBounds.bottom.value,
            2f,
        )
        assertTrue(
            "Bottom AdaptiveSplitCockpitPane ($splitPaneBounds) must clear floating shell_orbital_dock ($dockBounds)",
            !intersects(splitPaneBounds, dockBounds) && splitPaneBounds.bottom.value <= dockBounds.top.value + 1f,
        )

        // When IME opens, orbitalDock hides and secondary pane drops dock padding smoothly.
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
        val imeSplitPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        assertEquals(
            "Bottom AdaptiveSplitCockpitPane must sit flush at IME top without leftover dock padding",
            844f - imeBottomDp,
            imeSplitPaneBounds.bottom.value,
            2f,
        )
    }

    @Test
    fun bookFoldableWideOrbitalCanopyStaysLeftOfSplitCockpitAndFallsBackWhenClosedOrNullWidth() {
        RuntimeEnvironment.setQualifiers("w640dp-h720dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var isSplitCockpitOpen by mutableStateOf(true)
        var viewportWidthDp by mutableStateOf<Dp?>(640.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { 312.dp.roundToPx() }
            val hingeRightPx = with(density) { 328.dp.roundToPx() }
            val containerWidthPx = with(density) { 640.dp.toPx() }
            val containerHeightPx = with(density) { 720.dp.toPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(hingeLeftPx, 0, hingeRightPx, containerHeightPx.toInt()),
            )
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Very Long Second Life Region Title For Canopy Width Clamping",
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
                                containerMaxWidthPx = containerWidthPx,
                                containerMaxHeightPx = containerHeightPx,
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
                                    Box(Modifier.fillMaxSize())
                                },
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
                navBottomDp = 20f,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val splitPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val headerToolsBounds = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").getUnclippedBoundsInRoot()

        assertTrue(
            "Wide orbitalCanopy ($canopyBounds) must stay strictly left of hinge ($hingeBounds) on 640dp book foldable",
            !intersects(canopyBounds, hingeBounds) && canopyBounds.right.value <= hingeBounds.left.value + 1f,
        )
        assertTrue(
            "Wide orbitalCanopy ($canopyBounds) must stay strictly left of AdaptiveSplitCockpitPane ($splitPaneBounds) on 640dp book foldable",
            !intersects(canopyBounds, splitPaneBounds) && canopyBounds.right.value <= splitPaneBounds.left.value + 1f,
        )
        assertTrue(
            "Wide orbitalCanopy ($canopyBounds) must not overlap split_cockpit_tools_menu_trigger ($headerToolsBounds)",
            !intersects(canopyBounds, headerToolsBounds),
        )
        assertTrue(
            "Wide orbitalCanopy right edge (${canopyBounds.right}) must stay left of 50% book midline (320.dp)",
            canopyBounds.right.value <= 320f,
        )

        // Closing split cockpit allows orbitalCanopy to expand back toward ORBITAL_WIDE_CANOPY_MAX_WIDTH.
        composeRule.runOnUiThread {
            isSplitCockpitOpen = false
        }
        composeRule.waitForIdle()

        val closedSplitCanopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertTrue(
            "Closed split cockpit canopy width (${closedSplitCanopyBounds.width}) must expand wider than clamped book split width (${canopyBounds.width})",
            closedSplitCanopyBounds.width.value > canopyBounds.width.value + 20f,
        )

        // Null viewportWidthDp also falls back to ORBITAL_WIDE_CANOPY_MAX_WIDTH.
        composeRule.runOnUiThread {
            isSplitCockpitOpen = true
            viewportWidthDp = null
        }
        composeRule.waitForIdle()

        val nullWidthCanopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertEquals(
            "Null viewportWidthDp must fall back to ORBITAL_WIDE_CANOPY_MAX_WIDTH",
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.BOOK,
                isSplitCockpitOpen = true,
                viewportWidthDp = null,
                startInset = 80.dp,
                horizontalPadding = 16.dp,
            ),
        )
        assertTrue(
            "Null viewportWidthDp canopy width (${nullWidthCanopyBounds.width}) must fall back wider than clamped book width (${canopyBounds.width})",
            nullWidthCanopyBounds.width.value > canopyBounds.width.value + 20f,
        )
    }
}
