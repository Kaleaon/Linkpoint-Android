package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrbitalHudShellOverlayComposeRobolectricTest {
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
        val snackbarScope = CoroutineScope(Dispatchers.Main.immediate).also { val _ = managedScopes.add(it) }
        val _ = snackbarScope.launch {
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
        val expectedCompactPanelGapDp = LpLayoutModel.geometryFor(orbitalLayout().key).panelGapDp.toFloat()
        assertTrue(
            "ParcelAudioBar ($parcelAudioBounds) must clear status bar and shell_orbital_canopy ($canopyBounds)",
            !intersects(parcelAudioBounds, canopyBounds) &&
                parcelAudioBounds.top.value >= canopyBounds.bottom.value - 1f &&
                parcelAudioBounds.top.value >= statusTopDp,
        )
        composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()
        assertEquals(
            "Compact floating Orbital ParcelAudioBar left must match shell_orbital_canopy ($expectedCompactPanelGapDp dp panelGap inset)",
            canopyBounds.left.value,
            parcelAudioBounds.left.value,
            1f,
        )
        assertEquals(
            "Compact floating Orbital ParcelAudioBar right must match shell_orbital_canopy ($expectedCompactPanelGapDp dp panelGap inset)",
            canopyBounds.right.value,
            parcelAudioBounds.right.value,
            1f,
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
        app.host.onActivityStarted()
        try {
            runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-wide.mp3")
            verifyWideWorldOrbitalHudClearsRailCanopyAndResetsReportedInsetOnMergeNonWorldAndDispose(app)
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    private fun verifyWideWorldOrbitalHudClearsRailCanopyAndResetsReportedInsetOnMergeNonWorldAndDispose(
        app: TestLinkpointApp,
    ) {
        val snackbarHostState = SnackbarHostState()
        lateinit var hostView: View
        var reportedTopInsetDp by mutableStateOf(0.dp)
        var reportedTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))
        var measuredTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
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
                            LocalShellTopLeadingClearanceReporter provides { reportedTopLeadingClearance = it },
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
                                    val worldTopLeadingClearance = LocalShellTopLeadingClearance.current
                                    measuredTopLeadingClearance = worldTopLeadingClearance
                                    val density = LocalDensity.current
                                    val topSafeAreaDp = with(density) {
                                        WindowInsets.safeDrawing.getTop(this).toDp()
                                    }
                                    val topStartClearanceDp = worldTopLeadingClearance.resolveUnconsumedTopClearanceDp(
                                        topSafeAreaInsetDp = topSafeAreaDp,
                                    )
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
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .padding(top = topStartClearanceDp)
                                                    .size(48.dp)
                                                    .testTag("orbital_wide_world_top_start_hud"),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .size(48.dp)
                                                    .testTag("orbital_wide_world_top_end_hud"),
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
                        topChromeInsetDp = if (showShell) reportedTopInsetDp else 0.dp,
                        topLeadingClearance = if (showShell) reportedTopLeadingClearance else ShellTopLeadingClearance.Zero,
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
        val snackbarScope = CoroutineScope(Dispatchers.Main.immediate).also { val _ = managedScopes.add(it) }
        val _ = snackbarScope.launch {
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
        val topStartHudBounds = composeRule.onNodeWithTag("orbital_wide_world_top_start_hud").getUnclippedBoundsInRoot()
        val topEndHudBounds = composeRule.onNodeWithTag("orbital_wide_world_top_end_hud").getUnclippedBoundsInRoot()

        val expectedPanelGapDp = LpLayoutModel.geometryFor(orbitalLayout().key).panelGapDp.toFloat()
        assertTrue(
            "Wide Orbital floating rail ($railBounds) must include start cutout ($cutoutLeftDp dp) + panelGap ($expectedPanelGapDp dp) + 68dp rail",
            railBounds.left.value >= cutoutLeftDp + expectedPanelGapDp - 1f &&
                railBounds.top.value >= statusTopDp + expectedPanelGapDp - 1f &&
                railBounds.bottom.value <= 768f - navBottomDp - expectedPanelGapDp + 1f &&
                railBounds.right.value >= cutoutLeftDp + expectedPanelGapDp + 67.5f,
        )
        assertEquals(
            "LocalShellOverlayInsets start must match measured outer rail width",
            railBounds.right.value,
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            2f,
        )
        assertEquals(
            "Wide non-split Orbital full-width LocalShellOverlayInsets top must be 0.dp",
            0.dp,
            measuredOverlayInsets.calculateTopPadding(),
        )
        assertEquals(
            "Wide non-split Orbital reported full-width top inset must be 0.dp",
            0.dp,
            reportedTopInsetDp,
        )
        assertTrue(
            "Wide Orbital top-leading clearance ($reportedTopLeadingClearance) must clear canopy (${canopyBounds.bottom}, ${canopyBounds.right}) and ParcelAudioBar (${parcelAudioBounds.bottom}, ${parcelAudioBounds.right})",
            reportedTopLeadingClearance.isActive &&
                reportedTopLeadingClearance.heightDp.value >= parcelAudioBounds.bottom.value - 1f &&
                reportedTopLeadingClearance.occupiedWidthDp.value >= canopyBounds.right.value - 1f &&
                measuredTopLeadingClearance.heightDp.value >= parcelAudioBounds.bottom.value - 1f,
        )
        assertTrue(
            "TopOverlayStack ($topOverlayBounds) must not intersect shell_orbital_canopy ($canopyBounds) or ParcelAudioBar ($parcelAudioBounds)",
            !intersects(topOverlayBounds, canopyBounds) &&
                !intersects(topOverlayBounds, parcelAudioBounds) &&
                topOverlayBounds.top.value >= parcelAudioBounds.bottom.value - 1f,
        )
        assertTrue(
            "ParcelAudioBar ($parcelAudioBounds) must clear both shell_orbital_rail ($railBounds) and shell_orbital_canopy ($canopyBounds)",
            !intersects(parcelAudioBounds, railBounds) &&
                !intersects(parcelAudioBounds, canopyBounds) &&
                parcelAudioBounds.left.value >= railBounds.right.value + expectedPanelGapDp - 1f &&
                parcelAudioBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()
        assertEquals(
            "Wide floating Orbital ParcelAudioBar left must align with shell_orbital_canopy ($expectedPanelGapDp dp panelGap inset)",
            canopyBounds.left.value,
            parcelAudioBounds.left.value,
            1f,
        )
        assertEquals(
            "Wide floating Orbital ParcelAudioBar width must cap at ORBITAL_WIDE_CANOPY_MAX_WIDTH (${ORBITAL_WIDE_CANOPY_MAX_WIDTH})",
            ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
            parcelAudioBounds.width.value,
            1f,
        )
        assertEquals(
            "Wide floating Orbital ParcelAudioBar right must align with shell_orbital_canopy",
            canopyBounds.right.value,
            parcelAudioBounds.right.value,
            1f,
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
            "Wide World HUD host top must align directly to status bar ($statusTopDp dp) with 0.dp canopy drop",
            statusTopDp,
            hudBounds.top.value,
            2f,
        )
        assertEquals(
            "Wide World top-end HUD region must align directly to status bar ($statusTopDp dp) with 0.dp canopy/audio drop",
            statusTopDp,
            topEndHudBounds.top.value,
            2f,
        )
        assertEquals(
            "Wide World top-start HUD region must clear ParcelAudioBar bottom (${parcelAudioBounds.bottom}) without double-counting status bar",
            parcelAudioBounds.bottom.value,
            topStartHudBounds.top.value,
            2f,
        )
        assertFalse(
            "Wide World top-start HUD region ($topStartHudBounds) must not intersect ParcelAudioBar ($parcelAudioBounds)",
            intersects(topStartHudBounds, parcelAudioBounds),
        )

        // Switching to a non-World tab resets top inset and top-leading clearance reporting.
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.CHAT
        }
        composeRule.waitForIdle()
        assertEquals("Non-World tab must reset reported top overlay inset to 0.dp", 0.dp, reportedTopInsetDp)
        assertEquals(
            "Non-World tab must reset reported top-leading clearance to Zero",
            ShellTopLeadingClearance.Zero,
            reportedTopLeadingClearance,
        )

        // Returning to World with compact height merges header into rail and keeps full-width
        // reported top inset at 0.dp while synthesizing top-leading clearance for active ParcelAudioBar.
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.WORLD
            isCompactHeight = true
        }
        composeRule.waitForIdle()
        assertEquals("Merged rail header must reset reported top overlay inset to 0.dp when online", 0.dp, reportedTopInsetDp)
        assertTrue(
            "Merged rail header with active ParcelAudioBar must synthesize active top-leading clearance",
            reportedTopLeadingClearance.isActive,
        )
        assertEquals(0.dp, measuredOverlayInsets.calculateTopPadding())
        composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_orbital_canopy").assertDoesNotExist()

        app.host.parcelAudio.setCustomMusicUrl("")
        composeRule.waitForIdle()
        assertEquals(
            "Merged rail header without ParcelAudioBar must reset reported top-leading clearance to Zero",
            ShellTopLeadingClearance.Zero,
            reportedTopLeadingClearance,
        )
        app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-wide.mp3")
        composeRule.waitForIdle()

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
                "Merged landscape ErrorRecoveryBanner must keep top-leading clearance at Zero",
                ShellTopLeadingClearance.Zero,
                reportedTopLeadingClearance,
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
        assertEquals(0.dp, measuredOverlayInsets.calculateTopPadding())
        composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()

        // Restoring standard height re-reports positive top-leading clearance; disposing (Zen mode) resets to Zero.
        composeRule.runOnUiThread {
            isCompactHeight = false
        }
        composeRule.waitForIdle()
        assertTrue(
            "Restored tall World layout must report active top-leading clearance",
            reportedTopLeadingClearance.isActive,
        )
        assertEquals(
            "Restored tall World layout must keep full-width reported top inset at 0.dp",
            0.dp,
            reportedTopInsetDp,
        )

        composeRule.runOnUiThread {
            showShell = false
        }
        composeRule.waitForIdle()
        assertEquals("Disposing OrbitalHudShell (e.g. Zen mode) must reset reported top inset to 0.dp", 0.dp, reportedTopInsetDp)
        assertEquals(
            "Disposing OrbitalHudShell (e.g. Zen mode) must reset reported top-leading clearance to Zero",
            ShellTopLeadingClearance.Zero,
            reportedTopLeadingClearance,
        )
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

        // Floating rail already clears cutoutLeftDp (40dp) + panelGap. Canopy sits after rail + panelGap
        // (no redundant vertical divider or duplicate start-cutout padding).
        assertTrue(
            "Non-World wide Orbital floating rail ($railBounds) must clear start cutout ($cutoutLeftDp dp) + panelGap ($expectedPanelGapDp dp)",
            railBounds.left.value >= cutoutLeftDp + expectedPanelGapDp - 1f,
        )
        val gapAfterRail = canopyBounds.left.value - railBounds.right.value
        assertTrue(
            "Non-World wide canopy gap after rail ($gapAfterRail dp) must equal panelGap " +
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
    fun orbitalRailChromeBudgetPreventsUnderBudgetingAcross390To760Dp() {
        val pack = orbitalLayout()
        val packGeometry = LpLayoutModel.geometryFor(pack.key)
        val railBaseGap = packGeometry.panelGapDp.dp.coerceIn(4.dp, 10.dp)
        val dividerThickness = resolveShellRuleWidth(pack.borderWidth)
        val verticalPadding = (pack.spacingUnit * 0.7f).coerceIn(6.dp, 10.dp) * 2

        val unmerged = resolveOrbitalRailChromeBudget(
            baseGap = railBaseGap,
            mergeHeaderIntoRail = false,
            dividerThickness = dividerThickness,
        )
        assertEquals(10.dp, unmerged.baseHeaderHeight)
        assertEquals(10.dp, unmerged.minHeaderHeight)
        assertEquals(0.dp, unmerged.extraFixedHeight)

        val merged = resolveOrbitalRailChromeBudget(
            baseGap = railBaseGap,
            mergeHeaderIntoRail = true,
            dividerThickness = dividerThickness,
        )
        assertEquals(58.dp, merged.baseHeaderHeight)
        assertEquals(58.dp, merged.minHeaderHeight)
        assertEquals(dividerThickness + railBaseGap * 2, merged.extraFixedHeight)

        val clampedMerged = resolveOrbitalRailChromeBudget(
            baseGap = (-4).dp,
            mergeHeaderIntoRail = true,
            dividerThickness = (-1).dp,
        )
        assertEquals(58.dp, clampedMerged.baseHeaderHeight)
        assertEquals(58.dp, clampedMerged.minHeaderHeight)
        assertEquals(0.dp, clampedMerged.extraFixedHeight)

        val itemCount = NavDestination.ALL_ITEMS.size
        val maxConservativeOverBudget = (railBaseGap - SHELL_FIT_RAIL_MIN_GAP).coerceAtLeast(0.dp) * 2
        val heightsDp = listOf(390, 412, 480, 560, 640, 650, 660, 700, 720, 760)
        for (viewportHeightDp in heightsDp) {
            val availableHeight = viewportHeightDp.dp - verticalPadding
            val metrics = computeFitRailMetrics(
                availableHeight = availableHeight,
                itemCount = itemCount,
                baseItemHeight = 68.dp,
                baseHeaderHeight = merged.baseHeaderHeight,
                baseGap = railBaseGap,
                minHeaderHeight = merged.minHeaderHeight,
                extraFixedHeight = merged.extraFixedHeight,
            )
            // Actual children: ShellCompactRailHeaderSection (48dp), divider, 10dp beacon, and
            // itemCount nav items -> (itemCount + 3) children with (itemCount + 2) Column gaps.
            val actualContentHeight =
                SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT +
                    dividerThickness +
                    10.dp +
                    metrics.itemHeight * itemCount +
                    metrics.itemSpacing * (itemCount + 2)
            assertEquals(
                "Merged Orbital rail must preserve 58dp header budget at ${viewportHeightDp}dp",
                58.dp,
                metrics.headerHeight,
            )
            assertTrue(
                "Merged Orbital rail at ${viewportHeightDp}dp must not under-budget " +
                    "(budgeted=${metrics.totalHeight}, actual=$actualContentHeight)",
                metrics.totalHeight >= actualContentHeight,
            )
            assertTrue(
                "Merged Orbital rail conservative over-budget at ${viewportHeightDp}dp " +
                    "(${metrics.totalHeight - actualContentHeight}) must stay within $maxConservativeOverBudget",
                metrics.totalHeight - actualContentHeight <= maxConservativeOverBudget,
            )
            if (actualContentHeight > availableHeight) {
                assertTrue(
                    "Merged Orbital rail at ${viewportHeightDp}dp must report requiresScroll=true " +
                        "when actual content ($actualContentHeight) exceeds available ($availableHeight)",
                    metrics.requiresScroll,
                )
            }
        }
    }

    @Test
    fun orbitalMergedRailAt640DpShowsBottomOverflowAndPreserves48DpHeader() {
        RuntimeEnvironment.setQualifiers("w1024dp-h640dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pack = orbitalLayout()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 640.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = true,
                            isCompactHeight = true,
                            viewportWidthDp = 1024.dp,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = pack,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail").assertIsDisplayed().getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("shell_compact_rail_header").assertIsDisplayed()
        val headerTriggerBounds = composeRule
            .onNodeWithTag("shell_rail_header_actions_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").assertIsDisplayed()

        assertTrue(
            "Merged Orbital rail header trigger height (${headerTriggerBounds.height}) must preserve 48dp minimum",
            headerTriggerBounds.height.value >= 48f - 0.5f,
        )
        assertTrue(
            "Merged Orbital rail header trigger ($headerTriggerBounds) must sit inside rail ($railBounds)",
            headerTriggerBounds.top.value >= railBounds.top.value - 0.5f &&
                headerTriggerBounds.bottom.value <= railBounds.bottom.value + 0.5f,
        )
    }

    @Test
    fun orbitalDockAtLargeFontScaleShowsMatchedSurfaceContainerHighOverflowFade() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        RuntimeEnvironment.setFontScale(1.5f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pack = orbitalLayout()
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, pack)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = pack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.ORBITAL_HUD,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = 360.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.CHAT,
                                onSelectDestination = {},
                                layout = pack,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
        val overflowEndNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
        val _ = overflowEndNode.assertIsDisplayed()
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()

        val overflowEndBounds = overflowEndNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Orbital dock overflow end fade ($overflowEndBounds) must sit inside dock bounds ($dockBounds)",
            overflowEndBounds.left.value >= dockBounds.left.value - 0.5f &&
                overflowEndBounds.right.value <= dockBounds.right.value + 0.5f &&
                overflowEndBounds.top.value >= dockBounds.top.value - 0.5f &&
                overflowEndBounds.bottom.value <= dockBounds.bottom.value + 0.5f,
        )

        val endChevronBounds = composeRule
            .onNodeWithTag("adaptive_nav_overflow_end_chevron")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val endChevronInsetDp = dockBounds.right.value - endChevronBounds.right.value
        assertTrue(
            "Orbital dock end overflow chevron must be inset 8dp from 999dp capsule edge (inset=${endChevronInsetDp}dp)",
            endChevronInsetDp >= 7.5f &&
                endChevronBounds.right.value <= dockBounds.right.value + 0.5f,
        )

        val fadeBitmap = captureNodeBitmap(rootView, "adaptive_nav_overflow_end")
        val sampleX = (fadeBitmap.width * 0.72f).roundToInt().coerceIn(0, fadeBitmap.width - 1)
        val sampleY = (fadeBitmap.height * 0.25f).roundToInt().coerceIn(0, fadeBitmap.height - 1)
        val sampledColor = Color(fadeBitmap.getPixel(sampleX, sampleY))
        val distToContainerHigh = colorDistance(sampledColor, scheme.surfaceContainerHigh)
        val distToSurface = colorDistance(sampledColor, scheme.surface)
        assertTrue(
            "Orbital dock end overflow fade pixel ($sampledColor) should match surfaceContainerHigh " +
                "(${scheme.surfaceContainerHigh}, dist=$distToContainerHigh) closer than surface " +
                "(${scheme.surface}, dist=$distToSurface)",
            distToContainerHigh <= 0.08f && distToContainerHigh <= distToSurface,
        )
    }

    @Test
    fun orbitalDockAtLargeFontScaleWithGlassEnabledUsesFrostedMaskAndInsetsChevron() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp-port")
        RuntimeEnvironment.setFontScale(1.5f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pack = orbitalLayout()
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, pack)
        val vividBackdrop = Color(0xFF00E5FF)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = pack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.ORBITAL_HUD,
                            state = ShellChromeState(
                                title = "World",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = 360.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = NavDestination.WORLD,
                                onSelectDestination = {},
                                layout = pack,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().background(vividBackdrop))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
        val overflowEndNode = composeRule.onNodeWithTag("adaptive_nav_overflow_end")
        val _ = overflowEndNode.assertIsDisplayed()

        val expectedClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
            barHeight = dockBounds.height,
            verticalPadding = LookResolver.densityTokensFor(pack.densityProfile).microSpacing,
        )
        val endChevronBounds = composeRule
            .onNodeWithTag("adaptive_nav_overflow_end_chevron")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val endChevronInsetDp = dockBounds.right.value - endChevronBounds.right.value
        assertTrue(
            "Frosted Orbital dock end overflow chevron must clear 999dp capsule edge (inset=${endChevronInsetDp}dp, expected>=$expectedClearance)",
            endChevronInsetDp >= expectedClearance.value - 0.5f &&
                endChevronBounds.right.value <= dockBounds.right.value + 0.5f,
        )
        val startChevronBounds = composeRule
            .onNodeWithTag("adaptive_nav_overflow_start_chevron")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val startChevronInsetDp = startChevronBounds.left.value - dockBounds.left.value
        assertTrue(
            "Frosted Orbital dock start overflow chevron must clear 999dp capsule edge (inset=${startChevronInsetDp}dp, expected>=$expectedClearance)",
            startChevronInsetDp >= expectedClearance.value - 0.5f &&
                startChevronBounds.left.value >= dockBounds.left.value - 0.5f,
        )

        val fadeBitmap = captureNodeBitmap(rootView, "adaptive_nav_overflow_end")
        val sampleX = (fadeBitmap.width * 0.72f).roundToInt().coerceIn(0, fadeBitmap.width - 1)
        val sampleY = (fadeBitmap.height * 0.25f).roundToInt().coerceIn(0, fadeBitmap.height - 1)
        val sampledColor = Color(fadeBitmap.getPixel(sampleX, sampleY))
        val distToContainerHigh = colorDistance(sampledColor, scheme.surfaceContainerHigh)
        assertTrue(
            "Frosted Orbital dock end overflow pixel ($sampledColor) must not be an opaque surfaceContainerHigh slab " +
                "(${scheme.surfaceContainerHigh}, dist=$distToContainerHigh)",
            distToContainerHigh > 0.20f,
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
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        lateinit var hostView: View
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))
        var measuredTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)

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
                    measuredTopLeadingClearance = LocalShellTopLeadingClearance.current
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
            "Landscape wide non-split Orbital must keep full-width top overlay inset at 0.dp",
            0f,
            measuredOverlayInsets.calculateTopPadding().value,
            0.5f,
        )
        assertEquals(
            "Landscape Orbital cockpit top must match single top-leading clearance height without double status-bar padding",
            measuredTopLeadingClearance.heightDp.value,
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
            "Landscape Orbital loupe top must match single top-leading clearance height + 12dp margin",
            measuredTopLeadingClearance.heightDp.value + 12f,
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
