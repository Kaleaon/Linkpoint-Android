package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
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
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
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

    @Test
    fun worldTouchCockpitAndLoupeClearLiquidGlassChromeInLandscape() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        lateinit var hostView: View
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))
        var measuredTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)
        var reticleX by mutableStateOf(12f)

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
                    measuredTopCenterClearance = LocalShellTopCenterClearance.current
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
                            reticleX = reticleX,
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

        assertEquals(
            "Wide non-split Liquid Glass World screen must publish 0.dp full-width top overlay inset",
            0f,
            measuredOverlayInsets.calculateTopPadding().value,
            0.5f,
        )
        assertTrue(
            "Wide non-split Liquid Glass World screen must publish active top-center clearance ($measuredTopCenterClearance)",
            measuredTopCenterClearance.isActive,
        )
        assertEquals(topBarBounds.bottom.value, measuredTopCenterClearance.heightDp.value, 8f)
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
        assertEquals(measuredTopCenterClearance.heightDp.value, cockpitBounds.top.value, 2f)
        assertEquals(1024f - cutoutRightDp, cockpitBounds.right.value, 2f)
        assertEquals(768f - navBottomDp, cockpitBounds.bottom.value, 2f)

        assertTrue(
            "Corner loupe ($loupeCircleBounds) must not intersect rail ($railBounds) or topbar ($topBarBounds)",
            !intersects(loupeCircleBounds, railBounds) && !intersects(loupeCircleBounds, topBarBounds),
        )
        assertEquals(
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value + 12f,
            loupeGroupBounds.left.value,
            2f,
        )
        // With reticleY=16dp and 0.dp full-width top inset, loupe flips below finger to
        // centerY = 16 + 96 = 112dp (top = 112 - 72 = 40dp), well above topBarBounds.bottom.
        assertEquals(40f, loupeCircleBounds.top.value, 2f)
        assertTrue(
            "Corner loupe (${loupeCircleBounds.top}) must sit above centered topbar bottom (${topBarBounds.bottom})",
            loupeCircleBounds.top.value < topBarBounds.bottom.value,
        )

        // Move reticle into the centered canopy span and verify the loupe clamps below the topbar.
        composeRule.runOnUiThread {
            reticleX = (topBarBounds.left.value + topBarBounds.right.value) * 0.5f * hostView.resources.displayMetrics.density
        }
        composeRule.waitForIdle()
        val centeredLoupeCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()
        assertTrue(
            "Top-center loupe ($centeredLoupeCircleBounds) must clear Liquid Glass topbar ($topBarBounds)",
            !intersects(centeredLoupeCircleBounds, topBarBounds) &&
                centeredLoupeCircleBounds.top.value >= topBarBounds.bottom.value - 1f,
        )
    }

    @Test
    fun liquidGlassWideWorld1024x768TopCornersReclaimSpaceAndClearCenteredCanopyAndAudioInLtrAndRtl() {
        verifyLiquidGlassWideWorldTopCornersAndAudio(qualifiers = "w1024dp-h768dp-land", shellHeight = 768.dp)
    }

    @Test
    fun liquidGlassWideWorld1280x800TopCornersReclaimSpaceAndClearCenteredCanopyAndAudioInLtrAndRtl() {
        verifyLiquidGlassWideWorldTopCornersAndAudio(qualifiers = "w1280dp-h800dp-land", shellHeight = 800.dp)
    }

    private fun verifyLiquidGlassWideWorldTopCornersAndAudio(qualifiers: String, shellHeight: Dp) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/liquid-glass-wide.mp3")
            lateinit var hostView: View
            var activeDir by mutableStateOf(LayoutDirection.Ltr)
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var reportedTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)
            var measuredWorldTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                CompositionLocalProvider(LocalLayoutDirection provides activeDir) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                        Box(Modifier.fillMaxSize()) {
                            CompositionLocalProvider(
                                LocalShellTopCenterClearanceReporter provides { reportedTopCenterClearance = it },
                            ) {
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
                                    ShellBodyWithOverlayInsets(
                                        host = app.host,
                                        destination = NavDestination.WORLD,
                                        shellHeight = shellHeight,
                                    ) {
                                        val overlayInsets = LocalShellOverlayInsets.current
                                        measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                                        measuredWorldTopCenterClearance = LocalShellTopCenterClearance.current
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .worldHudOverlayInsetPadding(overlayInsets),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .size(48.dp)
                                                    .testTag("lg_test_top_start_hud"),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .size(48.dp)
                                                    .testTag("lg_test_top_end_hud"),
                                            )
                                        }
                                    }
                                }
                            }
                            TopOverlayStack(
                                host = app.host,
                                privacyShield = PrivacyShieldState(),
                                topCenterClearance = reportedTopCenterClearance,
                                regionRestartStateOverride = RegionRestartState(
                                    regionName = "Ahern",
                                    restartAtMs = System.currentTimeMillis() + 120_000L,
                                    rawMessage = "Region restarting soon",
                                    notificationId = "restart-lg-$qualifiers-$activeDir",
                                    updatedAtMs = System.currentTimeMillis(),
                                ),
                                modifier = Modifier.align(Alignment.TopCenter),
                            )
                        }
                    }
                }
            }

            val statusTopDp = 24f
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread {
                    activeDir = dir
                    dispatchInsets(view = hostView, statusTopDp = statusTopDp, navBottomDp = 20f)
                }
                composeRule.waitForIdle()

                val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar").assertIsDisplayed().getUnclippedBoundsInRoot()
                val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
                val topStartHud = composeRule.onNodeWithTag("lg_test_top_start_hud").getUnclippedBoundsInRoot()
                val topEndHud = composeRule.onNodeWithTag("lg_test_top_end_hud").getUnclippedBoundsInRoot()
                val restartBanner = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()

                assertEquals(
                    "$qualifiers ($dir): LocalShellOverlayInsets.top must remain 0.dp even with ParcelAudioBar active",
                    0f,
                    measuredTopOverlayInsetDp.value,
                    0.5f,
                )
                assertTrue(
                    "$qualifiers ($dir): parcel_audio_bar width (${audioBounds.width}) must be <= 400.dp",
                    audioBounds.width.value <= LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH.value + 1f,
                )
                assertEquals(
                    "$qualifiers ($dir): top-start HUD must sit at top safe area ($statusTopDp)",
                    statusTopDp,
                    topStartHud.top.value,
                    2f,
                )
                assertEquals(
                    "$qualifiers ($dir): top-end HUD must sit at top safe area ($statusTopDp)",
                    statusTopDp,
                    topEndHud.top.value,
                    2f,
                )
                assertTrue(
                    "$qualifiers ($dir): top-start HUD ($topStartHud) must not intersect topbar ($topBarBounds) or audio ($audioBounds)",
                    !intersects(topStartHud, topBarBounds) && !intersects(topStartHud, audioBounds),
                )
                assertTrue(
                    "$qualifiers ($dir): top-end HUD ($topEndHud) must not intersect topbar ($topBarBounds) or audio ($audioBounds)",
                    !intersects(topEndHud, topBarBounds) && !intersects(topEndHud, audioBounds),
                )
                assertTrue(
                    "$qualifiers ($dir): TopOverlayStack ($restartBanner) must clear both topbar ($topBarBounds) and audio ($audioBounds)",
                    !intersects(restartBanner, topBarBounds) &&
                        !intersects(restartBanner, audioBounds) &&
                        restartBanner.top.value >= audioBounds.bottom.value - 1f,
                )
                assertTrue(
                    "$qualifiers ($dir): LocalShellTopCenterClearance ($measuredWorldTopCenterClearance) must cover audio bottom (${audioBounds.bottom})",
                    measuredWorldTopCenterClearance.isActive &&
                        measuredWorldTopCenterClearance.heightDp.value >= audioBounds.bottom.value - 1f,
                )
            }
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun liquidGlassLandscapePhone844x390CentersAndCapsParcelAudioBarWithoutRaisingFullWidthInset() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/liquid-glass-phone.mp3")
            lateinit var hostView: View
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var reportedTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    val shellState = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LayoutPacks.LIQUID_GLASS,
                    )
                    val compactPolicy = rememberShellCompactHeightPolicy(shellState)
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(
                            LocalShellCompactHeightPolicy provides compactPolicy,
                            LocalShellTopCenterClearanceReporter provides { reportedTopCenterClearance = it },
                        ) {
                            LiquidGlassShell(state = shellState) {
                                ShellBodyWithOverlayInsets(
                                    host = app.host,
                                    destination = NavDestination.WORLD,
                                    shellHeight = 390.dp,
                                ) {
                                    val overlayInsets = LocalShellOverlayInsets.current
                                    measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .worldHudOverlayInsetPadding(overlayInsets),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .size(48.dp)
                                                .testTag("lg_phone_top_start_hud"),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(48.dp)
                                                .testTag("lg_phone_top_end_hud"),
                                        )
                                    }
                                }
                            }
                        }
                        TopOverlayStack(
                            host = app.host,
                            privacyShield = PrivacyShieldState(),
                            topCenterClearance = reportedTopCenterClearance,
                            regionRestartStateOverride = RegionRestartState(
                                regionName = "Ahern",
                                restartAtMs = System.currentTimeMillis() + 120_000L,
                                rawMessage = "Region restarting soon",
                                notificationId = "restart-lg-phone",
                                updatedAtMs = System.currentTimeMillis(),
                            ),
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }

            val statusTopDp = 24f
            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTopDp = statusTopDp, navBottomDp = 16f)
            }
            composeRule.waitForIdle()

            val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
            val topStartHud = composeRule.onNodeWithTag("lg_phone_top_start_hud").getUnclippedBoundsInRoot()
            val topEndHud = composeRule.onNodeWithTag("lg_phone_top_end_hud").getUnclippedBoundsInRoot()
            val restartBanner = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()

            assertEquals(0f, measuredTopOverlayInsetDp.value, 0.5f)
            assertTrue(
                "844x390 parcel_audio_bar width (${audioBounds.width}) must be <= 400.dp",
                audioBounds.width.value <= LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH.value + 1f,
            )
            assertEquals(statusTopDp, topStartHud.top.value, 2f)
            assertEquals(statusTopDp, topEndHud.top.value, 2f)
            assertTrue(!intersects(topStartHud, audioBounds))
            assertTrue(!intersects(topEndHud, audioBounds))
            assertTrue(
                "TopOverlayStack ($restartBanner) must clear centered parcel_audio_bar ($audioBounds)",
                !intersects(restartBanner, audioBounds) && restartBanner.top.value >= audioBounds.bottom.value - 1f,
            )
            assertTrue(reportedTopCenterClearance.isActive)
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun orbitalLandscapePhone844x390SynthesizesTopLeadingClearanceForParcelAudioBarWithoutRaisingFullWidthInset() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-phone.mp3")
            lateinit var hostView: View
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var measuredStartOverlayInsetDp by mutableStateOf(0.dp)
            var measuredTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
            var reportedTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    val shellState = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
                        viewportWidthDp = 844.dp,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = orbitalLayout(),
                    )
                    val compactPolicy = rememberShellCompactHeightPolicy(shellState)
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(
                            LocalShellCompactHeightPolicy provides compactPolicy,
                            LocalShellTopLeadingClearanceReporter provides { reportedTopLeadingClearance = it },
                        ) {
                            OrbitalHudShell(state = shellState) {
                                ShellBodyWithOverlayInsets(
                                    host = app.host,
                                    destination = NavDestination.WORLD,
                                    shellHeight = 390.dp,
                                ) {
                                    val overlayInsets = LocalShellOverlayInsets.current
                                    val layoutDirection = LocalLayoutDirection.current
                                    val clearance = LocalShellTopLeadingClearance.current
                                    val density = LocalDensity.current
                                    val topSafeAreaDp = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
                                    val unconsumedTopStartDp = clearance.resolveUnconsumedTopClearanceDp(topSafeAreaDp)
                                    measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                                    measuredStartOverlayInsetDp = overlayInsets.calculateStartPadding(layoutDirection)
                                    measuredTopLeadingClearance = clearance
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .worldHudOverlayInsetPadding(overlayInsets),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(top = unconsumedTopStartDp)
                                                .size(48.dp)
                                                .testTag("orbital_phone_top_start_hud"),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(48.dp)
                                                .testTag("orbital_phone_top_end_hud"),
                                        )
                                    }
                                }
                            }
                        }
                        TopOverlayStack(
                            host = app.host,
                            privacyShield = PrivacyShieldState(),
                            topLeadingClearance = reportedTopLeadingClearance,
                            regionRestartStateOverride = RegionRestartState(
                                regionName = "Ahern",
                                restartAtMs = System.currentTimeMillis() + 120_000L,
                                rawMessage = "Region restarting soon",
                                notificationId = "restart-orbital-phone",
                                updatedAtMs = System.currentTimeMillis(),
                            ),
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }

            val statusTopDp = 24f
            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTopDp = statusTopDp, navBottomDp = 16f)
            }
            composeRule.waitForIdle()

            val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
            val topStartHud = composeRule.onNodeWithTag("orbital_phone_top_start_hud").getUnclippedBoundsInRoot()
            val topEndHud = composeRule.onNodeWithTag("orbital_phone_top_end_hud").getUnclippedBoundsInRoot()
            val restartBanner = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()

            assertEquals(0f, measuredTopOverlayInsetDp.value, 0.5f)
            assertTrue(
                "844x390 Orbital parcel_audio_bar width (${audioBounds.width}) must be <= $ORBITAL_WIDE_CANOPY_MAX_WIDTH",
                audioBounds.width.value <= ORBITAL_WIDE_CANOPY_MAX_WIDTH.value + 1f,
            )
            assertEquals(statusTopDp, topEndHud.top.value, 2f)
            assertTrue(!intersects(topEndHud, audioBounds))
            assertTrue(
                "Top-start HUD ($topStartHud) must clear parcel_audio_bar ($audioBounds)",
                !intersects(topStartHud, audioBounds) && topStartHud.top.value >= audioBounds.bottom.value - 1f,
            )
            assertTrue(
                "TopOverlayStack ($restartBanner) must clear parcel_audio_bar ($audioBounds)",
                !intersects(restartBanner, audioBounds) && restartBanner.top.value >= audioBounds.bottom.value - 1f,
            )
            assertTrue(measuredTopLeadingClearance.isActive)
            assertTrue(reportedTopLeadingClearance.isActive)
            assertEquals(measuredTopLeadingClearance, reportedTopLeadingClearance)
            assertTrue(reportedTopLeadingClearance.includesTopSafeArea)
            assertEquals(
                measuredStartOverlayInsetDp.value,
                reportedTopLeadingClearance.contentStartOffsetDp.value,
                0.5f,
            )
            assertTrue(
                "Reported clearance occupiedWidthDp (${reportedTopLeadingClearance.occupiedWidthDp}) must cover rail + parcel_audio_bar (${audioBounds.right})",
                reportedTopLeadingClearance.occupiedWidthDp.value >= audioBounds.right.value - 1f,
            )

            app.host.parcelAudio.setCustomMusicUrl("")
            composeRule.waitForIdle()
            assertEquals(ShellTopLeadingClearance.Zero, reportedTopLeadingClearance)
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun orbitalLandscapePhone844x390OfflineBannerPreservesFullWidthTopInsetWithParcelAudioBar() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-phone-offline.mp3")
            lateinit var hostView: View
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var measuredTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
            var reportedTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    val shellState = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
                        viewportWidthDp = 844.dp,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = orbitalLayout(),
                    )
                    val compactPolicy = rememberShellCompactHeightPolicy(shellState)
                    CompositionLocalProvider(
                        LocalShellCompactHeightPolicy provides compactPolicy,
                        LocalShellTopLeadingClearanceReporter provides { reportedTopLeadingClearance = it },
                    ) {
                        OrbitalHudShell(state = shellState) {
                            ShellBodyWithOverlayInsets(
                                host = app.host,
                                destination = NavDestination.WORLD,
                                shellHeight = 390.dp,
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
                                            .testTag("orbital_phone_offline_top_end_hud"),
                                    )
                                }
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
            val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val topEndHud = composeRule.onNodeWithTag("orbital_phone_offline_top_end_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Offline Orbital HUD must preserve non-zero full-width top inset ($measuredTopOverlayInsetDp)",
                measuredTopOverlayInsetDp > 0.dp && measuredTopOverlayInsetDp.value >= audioBounds.bottom.value - 1f,
            )
            assertTrue(
                "parcel_audio_bar ($audioBounds) must stack below error_recovery_banner ($bannerBounds)",
                !intersects(audioBounds, bannerBounds) && audioBounds.top.value >= bannerBounds.bottom.value - 1f,
            )
            assertTrue(
                "Top-end HUD ($topEndHud) must clear parcel_audio_bar ($audioBounds) when offline banner raises full-width inset",
                !intersects(topEndHud, audioBounds) && topEndHud.top.value >= audioBounds.bottom.value - 1f,
            )
            assertEquals(ShellTopLeadingClearance.Zero, measuredTopLeadingClearance)
            assertEquals(ShellTopLeadingClearance.Zero, reportedTopLeadingClearance)
        } finally {
            runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun liquidGlassNonWorldAndCompactPortraitPreserveFullWidthTopOverlayInset() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var nonWorldTopInsetDp by mutableStateOf(0.dp)
        var nonWorldTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Chat",
                        subtitle = "Local",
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
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    nonWorldTopInsetDp = LocalShellOverlayInsets.current.calculateTopPadding()
                    nonWorldTopCenterClearance = LocalShellTopCenterClearance.current
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Non-World wide Liquid Glass must preserve non-zero full-width top inset ($nonWorldTopInsetDp)",
            nonWorldTopInsetDp > 0.dp,
        )
        assertEquals(ShellTopCenterClearance.Zero, nonWorldTopCenterClearance)
    }

    @Test
    fun tabletopCollapsedExpandChipClearsOrbitalDockAndCollapsesWhenImeOpens() {
        RuntimeEnvironment.setQualifiers("w540dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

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
                        splitMode = SplitCockpitMode.NONE,
                        isSplitCockpitOpen = false,
                        viewportWidthDp = 540.dp,
                    ),
                ) {
                    RootDestinationBody(
                        host = app.host,
                        currentDestination = NavDestination.WORLD,
                        isZen = false,
                        canSplit = true,
                        splitMode = SplitCockpitMode.TABLETOP,
                        splitCockpitEnabled = false,
                        mountWorldViewport = true,
                        returnDestination = null,
                        toggleZen = {},
                        onExpandSplitCockpit = {},
                        onSelectDestination = {},
                        onReturnToDestination = {},
                        worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                    )
                }
            }
        }

        val navBottomDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 28f,
                navBottomDp = navBottomDp,
            )
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertTrue(
            "Collapsed tabletop split_cockpit_expand ($expandBounds) must sit above shell_orbital_dock ($dockBounds)",
            !intersects(expandBounds, dockBounds) && expandBounds.bottom.value <= dockBounds.top.value - 6f,
        )

        // When IME opens, orbitalDock hides, OrbitalHudShell applies imePadding(240.dp),
        // and the expand chip clears the IME by 8.dp without leftover dock padding.
        val imeBottomDp = 240f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 28f,
                navBottomDp = navBottomDp,
                imeBottomDp = imeBottomDp,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()
        val imeExpandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertEquals(
            "Expand chip ($imeExpandBounds) must sit 8.dp above IME (${900f - imeBottomDp} dp) without leftover dock padding",
            900f - imeBottomDp - 8f,
            imeExpandBounds.bottom.value,
            2f,
        )
    }

    @Test
    fun bookCollapsedExpandChipClearsEndDisplayCutout() {
        RuntimeEnvironment.setQualifiers("w640dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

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
                        splitMode = SplitCockpitMode.NONE,
                        isSplitCockpitOpen = false,
                        viewportWidthDp = 640.dp,
                    ),
                ) {
                    RootDestinationBody(
                        host = app.host,
                        currentDestination = NavDestination.WORLD,
                        isZen = false,
                        canSplit = true,
                        splitMode = SplitCockpitMode.BOOK,
                        splitCockpitEnabled = false,
                        mountWorldViewport = true,
                        returnDestination = null,
                        toggleZen = {},
                        onExpandSplitCockpit = {},
                        onSelectDestination = {},
                        onReturnToDestination = {},
                        worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                    )
                }
            }
        }

        val cutoutRightDp = 28f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                cutoutLeftDp = 20f,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertTrue(
            "Book split_cockpit_expand ($expandBounds) must clear end display cutout ($cutoutRightDp dp)",
            expandBounds.right.value <= 640f - cutoutRightDp - 6f,
        )
    }

    @Test
    fun tabletopCollapsedWorldScreenExpandChipClearsHingeDockAndIme() {
        RuntimeEnvironment.setQualifiers("w600dp-h800dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeTopPx = with(density) { 390.dp.roundToPx() }
            val hingeBottomPx = with(density) { 410.dp.roundToPx() }
            val widthPx = with(density) { 600.dp.roundToPx() }
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = hingeTopPx,
                    right = widthPx,
                    bottom = hingeBottomPx,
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
                            isSplitCockpitOpen = false,
                            viewportWidthDp = 600.dp,
                        ),
                    ) {
                        RootDestinationBody(
                            host = app.host,
                            currentDestination = NavDestination.WORLD,
                            isZen = false,
                            canSplit = true,
                            splitMode = SplitCockpitMode.TABLETOP,
                            splitCockpitEnabled = false,
                            mountWorldViewport = true,
                            returnDestination = null,
                            toggleZen = {},
                            onExpandSplitCockpit = {},
                            onSelectDestination = {},
                            onReturnToDestination = {},
                            worldViewport = { isActive, isZen, onToggleZen, onFocusChat ->
                                val selection = remember {
                                    FakeWorldRenderEngine() to RenderBackendStatus()
                                }
                                WorldScreenHudTestHost(
                                    host = app.host,
                                    selection = selection,
                                    isActive = isActive,
                                    zenMode = isZen,
                                    onToggleZen = onToggleZen,
                                    onFocusChat = onFocusChat,
                                )
                            },
                        )
                    }
                }
            }
        }

        val navBottomDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 28f,
                navBottomDp = navBottomDp,
            )
        }
        composeRule.waitForIdle()

        val worldBounds = composeRule.onNodeWithTag("world_screen_hud_root").getUnclippedBoundsInRoot()
        assertTrue("Expected real WorldScreenHudTestHost root to have positive bounds ($worldBounds)", worldBounds.width.value > 0f && worldBounds.height.value > 0f)
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertTrue(
            "Collapsed tabletop WorldScreen split_cockpit_expand ($expandBounds) must sit above shell_orbital_dock ($dockBounds)",
            !intersects(expandBounds, dockBounds) && expandBounds.bottom.value <= dockBounds.top.value - 6f,
        )
        assertTrue(
            "Collapsed tabletop WorldScreen split_cockpit_expand ($expandBounds) must stay clear of horizontal hinge [390dp..410dp]",
            expandBounds.top.value >= 410f - 1.5f || expandBounds.bottom.value <= 390f + 1.5f,
        )

        val imeBottomDp = 240f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 28f,
                navBottomDp = navBottomDp,
                imeBottomDp = imeBottomDp,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()
        val imeExpandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertEquals(
            "WorldScreen tabletop expand chip ($imeExpandBounds) must sit 8.dp above IME (${800f - imeBottomDp} dp)",
            800f - imeBottomDp - 8f,
            imeExpandBounds.bottom.value,
            2f,
        )
        assertTrue(
            "WorldScreen tabletop expand chip ($imeExpandBounds) must stay clear of horizontal hinge [390dp..410dp] with IME open",
            imeExpandBounds.top.value >= 410f - 1.5f || imeExpandBounds.bottom.value <= 390f + 1.5f,
        )
    }

    @Test
    fun bookCollapsedWorldScreenExpandChipClearsVerticalHingeAndEndCutout() {
        RuntimeEnvironment.setQualifiers("w600dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { 290.dp.roundToPx() }
            val hingeRightPx = with(density) { 310.dp.roundToPx() }
            val heightPx = with(density) { 900.dp.roundToPx() }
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
                            isSplitCockpitOpen = false,
                            viewportWidthDp = 600.dp,
                        ),
                    ) {
                        RootDestinationBody(
                            host = app.host,
                            currentDestination = NavDestination.WORLD,
                            isZen = false,
                            canSplit = true,
                            splitMode = SplitCockpitMode.BOOK,
                            splitCockpitEnabled = false,
                            mountWorldViewport = true,
                            returnDestination = null,
                            toggleZen = {},
                            onExpandSplitCockpit = {},
                            onSelectDestination = {},
                            onReturnToDestination = {},
                            worldViewport = { isActive, isZen, onToggleZen, onFocusChat ->
                                val selection = remember {
                                    FakeWorldRenderEngine() to RenderBackendStatus()
                                }
                                WorldScreenHudTestHost(
                                    host = app.host,
                                    selection = selection,
                                    isActive = isActive,
                                    zenMode = isZen,
                                    onToggleZen = onToggleZen,
                                    onFocusChat = onFocusChat,
                                )
                            },
                        )
                    }
                }
            }
        }

        val cutoutRightDp = 28f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                cutoutLeftDp = 20f,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val worldBounds = composeRule.onNodeWithTag("world_screen_hud_root").getUnclippedBoundsInRoot()
        assertTrue("Expected real WorldScreenHudTestHost root to have positive bounds ($worldBounds)", worldBounds.width.value > 0f && worldBounds.height.value > 0f)
        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertTrue(
            "Book WorldScreen split_cockpit_expand ($expandBounds) must clear end display cutout ($cutoutRightDp dp)",
            expandBounds.right.value <= 600f - cutoutRightDp - 6f,
        )
        assertTrue(
            "Book WorldScreen split_cockpit_expand ($expandBounds) must stay right of vertical hinge [290dp..310dp]",
            expandBounds.left.value >= 310f - 1.5f,
        )
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertTrue(
            "Book WorldScreen shell_orbital_canopy ($canopyBounds) must stay disjoint from vertical hinge [290dp..310dp]",
            canopyBounds.right.value <= 290f + 1.5f || canopyBounds.left.value >= 310f - 1.5f,
        )
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "Book WorldScreen shell_orbital_dock ($dockBounds) must stay disjoint from vertical hinge [290dp..310dp]",
            dockBounds.right.value <= 290f + 1.5f || dockBounds.left.value >= 310f - 1.5f,
        )
    }

    private fun assertCompactBookCanopyBudgetAcrossFontScales(viewportWidthDp: Int) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthDp}dp-h700dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hingeHalfWidth = 10
        val hingeLeftDp = viewportWidthDp / 2 - hingeHalfWidth
        val hingeRightDp = viewportWidthDp / 2 + hingeHalfWidth
        var activeFontScale by mutableFloatStateOf(1.0f)
        var activeDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val hingeLeftPx = with(baseDensity) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(baseDensity) { hingeRightDp.dp.roundToPx() }
            val heightPx = with(baseDensity) { 700.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalWindowPosture provides bookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = if (activeDestination == NavDestination.WORLD) "World" else "Chat",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = activeDestination,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = viewportWidthDp.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (destination in listOf(NavDestination.WORLD, NavDestination.CHAT)) {
            for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    activeDestination = destination
                    activeFontScale = fontScale
                }
                composeRule.waitForIdle()

                val label = "${viewportWidthDp}dp book $destination @ ${fontScale}x"
                composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
                val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
                val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
                val overflowBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()

                assertTrue(
                    "$label shell_header_title_slot width (${titleBounds.width}) must be >= 48dp",
                    titleBounds.width.value >= 48f - 0.5f,
                )
                assertTrue(
                    "$label topbar_account_hub_button ($overflowBounds) must stay inside shell_orbital_canopy ($canopyBounds)",
                    overflowBounds.left.value >= canopyBounds.left.value - 1f &&
                        overflowBounds.right.value <= canopyBounds.right.value + 1f,
                )
            }
        }
    }

    @Test
    fun compactBook640dpCanopyFoldsBalanceAndPreservesTitleAcrossFontScales() {
        assertCompactBookCanopyBudgetAcrossFontScales(viewportWidthDp = 640)
    }

    @Test
    fun compactBook720dpCanopyFoldsBalanceAndPreservesTitleAcrossFontScales() {
        assertCompactBookCanopyBudgetAcrossFontScales(viewportWidthDp = 720)
    }

    @Test
    fun wide840dpBookCanopyFoldsBalanceWhenConstrainedAndPreservesTitleAcrossFontScales() {
        RuntimeEnvironment.setQualifiers("w840dp-h700dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.0f)
        var activeDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val hingeLeftPx = with(baseDensity) { 410.dp.roundToPx() }
            val hingeRightPx = with(baseDensity) { 430.dp.roundToPx() }
            val heightPx = with(baseDensity) { 700.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalWindowPosture provides bookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = if (activeDestination == NavDestination.WORLD) "World" else "Chat",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = activeDestination,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 840.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnIdle {
                activeDestination = NavDestination.WORLD
                activeFontScale = fontScale
            }
            composeRule.waitForIdle()

            val worldLabel = "840dp book WORLD @ ${fontScale}x"
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            val overflowBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
            assertTrue(
                "$worldLabel shell_header_title_slot width (${titleBounds.width}) must be >= 48dp",
                titleBounds.width.value >= 48f - 0.5f,
            )
            assertTrue(
                "$worldLabel topbar_account_hub_button ($overflowBounds) must stay inside shell_orbital_canopy ($canopyBounds)",
                overflowBounds.left.value >= canopyBounds.left.value - 1f &&
                    overflowBounds.right.value <= canopyBounds.right.value + 1f,
            )

            composeRule.runOnIdle {
                activeDestination = NavDestination.CHAT
                activeFontScale = fontScale
            }
            composeRule.waitForIdle()

            val nonWorldLabel = "840dp book CHAT @ ${fontScale}x"
            composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val nonWorldTitleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            assertTrue(
                "$nonWorldLabel shell_header_title_slot width (${nonWorldTitleBounds.width}) must be >= 48dp",
                nonWorldTitleBounds.width.value >= 48f - 0.5f,
            )
        }
    }

    @Test
    fun wide840dpSplitAndFloatingWorldCanopyBalanceBudgetAcrossFontScales() {
        RuntimeEnvironment.setQualifiers("w840dp-h700dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.0f)
        var splitOpen by mutableStateOf(true)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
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
                            isSplitCockpitOpen = splitOpen,
                            viewportWidthDp = 840.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (isSplit in listOf(true, false)) {
            for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    splitOpen = isSplit
                    activeFontScale = fontScale
                }
                composeRule.waitForIdle()

                val modeLabel = if (isSplit) "840dp WIDE_HORIZONTAL split" else "840dp floating WORLD"
                val label = "$modeLabel @ ${fontScale}x"
                // Balance lives inside the Account Hub sheet at every font scale;
                // the hub slot itself stays displayed in the canopy.
                composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()
                composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
                val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
                val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
                val overflowBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
                assertTrue(
                    "$label shell_header_title_slot width (${titleBounds.width}) must be >= 48dp",
                    titleBounds.width.value >= 48f - 0.5f,
                )
                assertTrue(
                    "$label topbar_account_hub_button ($overflowBounds) must stay inside shell_orbital_canopy ($canopyBounds)",
                    overflowBounds.left.value >= canopyBounds.left.value - 1f &&
                        overflowBounds.right.value <= canopyBounds.right.value + 1f,
                )
            }
        }
    }

    @Test
    fun nonWorldCompactBookCanopyOmitsEndCutoutPaddingAgainstHinge() {
        RuntimeEnvironment.setQualifiers("w640dp-h700dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        val panelGapDp = LpLayoutModel.geometryFor(orbitalLayout().key).panelGapDp.toFloat()

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { 310.dp.roundToPx() }
            val hingeRightPx = with(density) { 330.dp.roundToPx() }
            val heightPx = with(density) { 700.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Chat",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.CHAT,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 640.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val cutoutLeftDp = 12f
        val cutoutRightDp = 36f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertTrue(
            "Non-world compact book canopy ($canopyBounds) must respect start cutout ($cutoutLeftDp dp)",
            canopyBounds.left.value >= cutoutLeftDp + panelGapDp - 1.5f,
        )
        assertTrue(
            "Non-world compact book canopy ($canopyBounds) must stay left of vertical hinge [310dp..330dp]",
            canopyBounds.right.value <= 310f + 1.5f,
        )
        assertTrue(
            "Non-world compact book canopy ($canopyBounds) must omit end cutout ($cutoutRightDp dp) against the center hinge",
            canopyBounds.right.value >= 310f - panelGapDp - 2f,
        )
    }

    @Test
    fun tabletopSplitCockpitPartitionsOrbitalOverlayInsetsPerPane() {
        RuntimeEnvironment.setQualifiers("w540dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var measuredTopPaneInsets by mutableStateOf(PaddingValues(0.dp))

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeTopPx = with(density) { 438.dp.roundToPx() }
            val hingeBottomPx = with(density) { 462.dp.roundToPx() }
            val widthPx = with(density) { 540.dp.toPx() }
            val heightPx = with(density) { 900.dp.toPx() }
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = hingeTopPx, right = widthPx.toInt(), bottom = hingeBottomPx),
                isSeparating = true,
            )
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
                        viewportWidthDp = 540.dp,
                    ),
                ) {
                    RootSplitCockpitContent(
                        host = app.host,
                        splitMode = SplitCockpitMode.TABLETOP,
                        currentPosture = tabletopPosture,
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
                        worldViewport = { _, _, _, _ ->
                            measuredTopPaneInsets = LocalShellOverlayInsets.current
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current)
                                    .testTag("tabletop_top_world_hud_bounds"),
                            )
                        },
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
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val topHudBounds = composeRule.onNodeWithTag("tabletop_top_world_hud_bounds").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()

        assertEquals(
            "Top tabletop World pane must receive bottom = 0.dp in LocalShellOverlayInsets",
            0.dp,
            measuredTopPaneInsets.calculateBottomPadding(),
        )
        assertTrue(
            "Top tabletop World HUD ($topHudBounds) must clear canopy (${canopyBounds.bottom})",
            topHudBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        assertEquals(
            "Top tabletop World HUD bottom must reach hinge top (${hingeBounds.top}) without bottom dock or nav-bar padding above the hinge",
            hingeBounds.top.value,
            topHudBounds.bottom.value,
            2f,
        )
        assertTrue(
            "Bottom AdaptiveSplitCockpitPane ($secondaryPaneBounds) must clear shell_orbital_dock ($dockBounds)",
            !intersects(secondaryPaneBounds, dockBounds) && secondaryPaneBounds.bottom.value <= dockBounds.top.value + 1f,
        )

        // When IME opens, orbitalDock hides, OrbitalHudShell applies imePadding(240.dp),
        // and the bottom pane reclaims full height above the IME without leftover dock padding.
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
        val imePaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        assertEquals(
            "Bottom AdaptiveSplitCockpitPane must reclaim full height above IME when orbitalDock hides",
            900f - imeBottomDp,
            imePaneBounds.bottom.value,
            2f,
        )
    }

    @Test
    fun bookFoldableWideOrbitalCanopyStaysLeftOfSplitCockpitPaneAndFallsBackWhenClosed() {
        RuntimeEnvironment.setQualifiers("w840dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var isSplitCockpitOpen by mutableStateOf(true)
        var viewportWidthDp by mutableStateOf<Dp?>(840.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { 412.dp.roundToPx() }
            val hingeRightPx = with(density) { 428.dp.roundToPx() }
            val widthPx = with(density) { 840.dp.toPx() }
            val heightPx = with(density) { 600.dp.toPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx.toInt()),
            )
            val isWide = shouldUseWideNavChrome(availWidthDp = 840f, posture = bookPosture)
            assertTrue("840dp book foldable must classify as wide nav chrome", isWide)
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Very Long Second Life Region Title For Canopy Width Clamping",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = isWide,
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
                navBottomDp = 16f,
                cutoutLeftDp = 16f,
                cutoutRightDp = 16f,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val headerToolsBounds = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").getUnclippedBoundsInRoot()

        assertTrue(
            "Wide floating orbitalCanopy ($canopyBounds) must stay strictly left of hinge ($hingeBounds) on 840dp book foldable",
            !intersects(canopyBounds, hingeBounds) && canopyBounds.right.value <= hingeBounds.left.value + 1f,
        )
        assertTrue(
            "Wide floating orbitalCanopy ($canopyBounds) must stay strictly left of AdaptiveSplitCockpitPane ($secondaryPaneBounds) on 840dp book foldable",
            !intersects(canopyBounds, secondaryPaneBounds) && canopyBounds.right.value <= secondaryPaneBounds.left.value + 1f,
        )
        assertTrue(
            "Wide floating orbitalCanopy ($canopyBounds) must not overlap split_cockpit_tools_menu_trigger ($headerToolsBounds)",
            !intersects(canopyBounds, headerToolsBounds),
        )
        assertTrue(
            "Wide floating orbitalCanopy right (${canopyBounds.right}) must not cross 50% book midline (420dp)",
            canopyBounds.right.value <= 420f + 1f,
        )
        assertTrue(
            "Wide BOOK trailing split pane ($secondaryPaneBounds) must clear 24dp top status bar",
            secondaryPaneBounds.top.value >= 24f - 1f,
        )
        assertTrue(
            "Wide BOOK trailing header tools ($headerToolsBounds) must clear 24dp top status bar",
            headerToolsBounds.top.value >= 24f - 1f,
        )
        assertEquals(
            "Wide BOOK trailing split pane must clear 16dp bottom navigation bar (600dp - 16dp = 584dp)",
            600f - 16f,
            secondaryPaneBounds.bottom.value,
            2f,
        )
        assertTrue(
            "Wide BOOK trailing split pane ($secondaryPaneBounds) must clear 16dp trailing display cutout",
            secondaryPaneBounds.right.value <= 840f - 16f + 1f,
        )

        // Closing split cockpit in BOOK posture keeps orbitalCanopy clamped clear of the vertical hinge.
        composeRule.runOnUiThread {
            isSplitCockpitOpen = false
        }
        composeRule.waitForIdle()

        val closedSplitCanopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertTrue(
            "Closed split cockpit BOOK canopy ($closedSplitCanopyBounds) must stay strictly left of hinge ($hingeBounds)",
            !intersects(closedSplitCanopyBounds, hingeBounds) && closedSplitCanopyBounds.right.value <= hingeBounds.left.value + 1f,
        )
        assertTrue(
            "Closed split cockpit BOOK canopy right (${closedSplitCanopyBounds.right}) must not cross 50% book midline (420dp)",
            closedSplitCanopyBounds.right.value <= 420f + 1f,
        )

        // Null viewportWidthDp also falls back to ORBITAL_WIDE_CANOPY_MAX_WIDTH.
        composeRule.runOnUiThread {
            isSplitCockpitOpen = true
            viewportWidthDp = null
        }
        composeRule.waitForIdle()

        val nullWidthCanopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertTrue(
            "Null viewportWidthDp canopy width (${nullWidthCanopyBounds.width}) must fall back wider than clamped book width (${canopyBounds.width})",
            nullWidthCanopyBounds.width.value > canopyBounds.width.value + 20f,
        )

        // BOOK clamping applies whenever bookLeadingPaneWidthDp is non-null, even with split cockpit closed.
        assertEquals(
            328.dp,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.NONE,
                viewportWidthDp = 840.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = false,
                bookLeadingPaneWidthDp = 412.dp,
            ),
        )

        // Fallback contracts when viewportWidthDp is null or split cockpit is closed without book geometry.
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.BOOK,
                viewportWidthDp = null,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.BOOK,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = false,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.NONE,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.TABLETOP,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
            ),
        )
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.PORTRAIT_STACKED,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
            ),
        )
    }

    @Test
    fun portraitTablet840x1280_orbitalHudCanopyDoesNotCapTo56PercentInPortraitStacked() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val windowClass = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 1280f,
            posture = WindowPostureState.FLAT,
        )
        // With the Orbital HUD start rail (~76dp), post-rail width (< 840dp) resolves to PORTRAIT_STACKED.
        val postRailSplitState = resolveRootPostRailSplitState(
            windowClass = windowClass,
            containerWidthDp = 764f,
            desktopFloatersEnabled = false,
        )
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, postRailSplitState.worldSplitMode)

        var splitMode by mutableStateOf(postRailSplitState.worldSplitMode)
        lateinit var hostView: View
        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Second Life Main Grid — Ahern Orientation Sandbox",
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
                            splitMode = splitMode,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 840.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                cutoutLeftDp = 48f,
            )
        }
        composeRule.waitForIdle()

        val portraitStackedCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertEquals(
            "PORTRAIT_STACKED canopy must keep full ORBITAL_WIDE_CANOPY_MAX_WIDTH",
            ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
            portraitStackedCanopy.width.value,
            2f,
        )

        // Contrast against the buggy pre-rail WIDE_HORIZONTAL mode that caps canopy to 56%.
        composeRule.runOnUiThread { splitMode = SplitCockpitMode.WIDE_HORIZONTAL }
        composeRule.waitForIdle()
        val wideHorizontalCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()

        assertTrue(
            "PORTRAIT_STACKED canopy (${portraitStackedCanopy.width}) must exceed 56%-capped WIDE_HORIZONTAL canopy (${wideHorizontalCanopy.width})",
            portraitStackedCanopy.width.value > wideHorizontalCanopy.width.value + 16f,
        )
    }

    @Test
    fun mainPortraitTablet840x1280_orbitalHudCanopyKeepsFullWidthAcrossFontScaleLargeTypeAndIme() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousFloaters = host.desktopFloatersEnabled.value
        val previousLargeType = host.largeTypeEnabled.value
        host.setDesktopFloatersEnabled(false)
        host.setLargeTypeEnabled(false)
        val _ = host.requestAppNavigation(tab = "WORLD")

        var fontScale by mutableFloatStateOf(1.2f)
        var largeTypeEnabled by mutableStateOf(false)
        var provideAmbientWindowClass by mutableStateOf(true)
        lateinit var hostView: View

        try {
            composeRule.setContent {
                hostView = LocalView.current
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                    LocalLargeTypeEnabled provides largeTypeEnabled,
                ) {
                    val ambientWindowClass = if (provideAmbientWindowClass) {
                        rememberLinkpointWindowClass(
                            posture = WindowPostureState.FLAT,
                            largeTypeEnabled = largeTypeEnabled,
                        )
                    } else {
                        null
                    }
                    CompositionLocalProvider(
                        LocalLinkpointWindowClass provides ambientWindowClass,
                    ) {
                        LinkpointTheme(
                            palette = Palettes.ALL.first(),
                            layout = orbitalLayout(),
                            largeTypeEnabled = largeTypeEnabled,
                        ) {
                            Main(
                                host = host,
                                state = ConnectionState.CONNECTED,
                                worldViewportOverride = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // With custom fontScale = 1.2f on 840x1280 portrait tablet, shell must stay in PORTRAIT_STACKED
            // and keep the full ORBITAL_WIDE_CANOPY_MAX_WIDTH rather than narrowing to 56%.
            val fontScaledCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            assertEquals(
                "Custom fontScale=1.2f must not drop post-rail PORTRAIT_STACKED width on 840x1280 tablet",
                ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
                fontScaledCanopy.width.value,
                2f,
            )

            // Enabling Large Type must keep shell and body aligned on PORTRAIT_STACKED.
            composeRule.runOnUiThread {
                largeTypeEnabled = true
                host.setLargeTypeEnabled(true)
            }
            composeRule.waitForIdle()

            val largeTypeCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            assertEquals(
                "Large Type enabled must not narrow Orbital canopy to 56% on 840x1280 tablet",
                ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
                largeTypeCanopy.width.value,
                2f,
            )

            // Opening the on-screen keyboard reduces container height without changing width;
            // the shell must retain the measured post-rail width and keep full canopy width.
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTopDp = 24f,
                    imeBottomDp = 240f,
                )
            }
            composeRule.waitForIdle()

            val imeCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            assertEquals(
                "Active IME must not invalidate post-rail PORTRAIT_STACKED width on 840x1280 tablet",
                ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
                imeCanopy.width.value,
                2f,
            )

            // Standalone rendering with LocalLinkpointWindowClass == null still resolves via currentLinkpointWindowClass().
            composeRule.runOnUiThread {
                provideAmbientWindowClass = false
            }
            composeRule.waitForIdle()

            val standaloneCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            assertEquals(
                "Standalone rendering with null LocalLinkpointWindowClass must keep full canopy width",
                ORBITAL_WIDE_CANOPY_MAX_WIDTH.value,
                standaloneCanopy.width.value,
                2f,
            )
        } finally {
            host.setDesktopFloatersEnabled(previousFloaters)
            host.setLargeTypeEnabled(previousLargeType)
        }
    }

    @Test
    fun mainDesktop1440x900_withDesktopFloatersEnabledKeepsFullOrbitalCanopyWithoutDroppingSplitState() {
        RuntimeEnvironment.setQualifiers("w1440dp-h900dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousFloaters = host.desktopFloatersEnabled.value
        val previousLargeType = host.largeTypeEnabled.value
        val previousLayoutState = host.layoutState.value
        host.setDesktopFloatersEnabled(true)
        host.setLargeTypeEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")

        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 1.2f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                    LocalLargeTypeEnabled provides true,
                ) {
                    val ambientWindowClass = rememberLinkpointWindowClass(
                        posture = WindowPostureState.FLAT,
                        largeTypeEnabled = true,
                    )
                    CompositionLocalProvider(
                        LocalLinkpointWindowClass provides ambientWindowClass,
                    ) {
                        LinkpointTheme(
                            palette = Palettes.ALL.first(),
                            layout = orbitalLayout(),
                            largeTypeEnabled = true,
                        ) {
                            Main(
                                host = host,
                                state = ConnectionState.CONNECTED,
                                worldViewportOverride = { _, _, _, _ ->
                                    Box(Modifier.fillMaxSize().testTag("stub_desktop_world_viewport"))
                                },
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Both shell (desktop menu bar) and body (desktop floaters world viewport) resolve DESKTOP_FLOATERS.
            val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("stub_desktop_world_viewport").assertIsDisplayed()
        } finally {
            host.layoutPackController.updateState { previousLayoutState }
            host.setDesktopFloatersEnabled(previousFloaters)
            host.setLargeTypeEnabled(previousLargeType)
        }
    }

    @Test
    fun bookFoldable640CompactOrbitalCanopyAndDockClearHingeAndTrailingSplitPane() {
        verifyCompactBookOrbitalChrome(
            viewportWidthInt = 640,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable720CompactOrbitalCanopyAndDockClearHingeAndTrailingSplitPane() {
        verifyCompactBookOrbitalChrome(
            viewportWidthInt = 720,
            layoutDirection = LayoutDirection.Ltr,
        )
    }

    @Test
    fun bookFoldable640CompactOrbitalCanopyAndDockAnchorToLogicalStartInRtl() {
        verifyCompactBookOrbitalChrome(
            viewportWidthInt = 640,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Test
    fun bookFoldableCompactOrbitalChromeFallsBackToFullWidthWhenHingeGeometryUnavailable() {
        RuntimeEnvironment.setQualifiers("w640dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            val isWide = shouldUseWideNavChrome(availWidthDp = 640f, posture = posture)
            assertFalse("640dp viewport must stay in compact bottom-dock branch", isWide)
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Ahern",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = isWide,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.NONE,
                            isSplitCockpitOpen = false,
                            viewportWidthDp = 640.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val flatCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val flatDock = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "FLAT 640dp canopy ($flatCanopy) must keep full-width centered layout",
            flatCanopy.width.value > 580f,
        )
        assertTrue(
            "FLAT 640dp dock ($flatDock) must keep full-width centered layout",
            flatDock.width.value > 580f,
        )

        // BOOK posture with null hingeBoundsPx also falls back cleanly to full-width centered chrome.
        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                hingeBoundsPx = null,
            )
        }
        composeRule.waitForIdle()

        val fallbackCanopy = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val fallbackDock = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "Null-hinge BOOK canopy ($fallbackCanopy) must fall back to full-width layout",
            fallbackCanopy.width.value > 580f,
        )
        assertTrue(
            "Null-hinge BOOK dock ($fallbackDock) must fall back to full-width layout",
            fallbackDock.width.value > 580f,
        )
    }

    private fun verifyCompactBookOrbitalChrome(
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
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Very Long Second Life Region Title For Compact Book Canopy",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = isWide,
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
                            isSplitCockpitOpen = true,
                            viewportWidthDp = viewportWidthInt.dp,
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
                statusTopDp = 24f,
                navBottomDp = 16f,
                cutoutLeftDp = 12f,
                cutoutRightDp = 12f,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val headerToolsBounds = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").getUnclippedBoundsInRoot()

        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) canopy ($canopyBounds) must not intersect hinge ($hingeBounds)",
            intersects(canopyBounds, hingeBounds),
        )
        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) dock ($dockBounds) must not intersect hinge ($hingeBounds)",
            intersects(dockBounds, hingeBounds),
        )
        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) canopy ($canopyBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            intersects(canopyBounds, secondaryPaneBounds),
        )
        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) canopy ($canopyBounds) must not overlap trailing header tools ($headerToolsBounds)",
            intersects(canopyBounds, headerToolsBounds),
        )
        assertFalse(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) dock ($dockBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            intersects(dockBounds, secondaryPaneBounds),
        )
        assertTrue(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) trailing split pane ($secondaryPaneBounds) must clear 24dp top status bar",
            secondaryPaneBounds.top.value >= 24f - 1f,
        )
        assertTrue(
            "Compact ${viewportWidthInt}dp BOOK ($layoutDirection) trailing header tools ($headerToolsBounds) must clear 24dp top status bar",
            headerToolsBounds.top.value >= 24f - 1f,
        )
        assertEquals(
            "Trailing split pane must clear 16dp bottom navigation bar (600dp - 16dp = 584dp) without extra dock padding",
            600f - 16f,
            secondaryPaneBounds.bottom.value,
            2f,
        )

        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK canopy ($canopyBounds) must stay strictly left of hinge ($hingeBounds)",
                canopyBounds.left.value >= 0f && canopyBounds.right.value <= hingeBounds.left.value + 1f,
            )
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK dock ($dockBounds) must stay strictly left of hinge ($hingeBounds)",
                dockBounds.left.value >= 0f && dockBounds.right.value <= hingeBounds.left.value + 1f,
            )
            assertTrue(
                "LTR ${viewportWidthInt}dp BOOK trailing split pane ($secondaryPaneBounds) must stay flush with hinge (${hingeBounds.right}) and clear 12dp trailing cutout",
                secondaryPaneBounds.left.value >= hingeBounds.right.value - 1f &&
                    secondaryPaneBounds.right.value <= viewportWidthInt.toFloat() - 12f + 1f,
            )
        } else {
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK canopy ($canopyBounds) must stay strictly right of hinge ($hingeBounds)",
                canopyBounds.left.value >= hingeBounds.right.value - 1f &&
                    canopyBounds.right.value <= viewportWidthInt.toFloat() + 1f,
            )
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK dock ($dockBounds) must stay strictly right of hinge ($hingeBounds)",
                dockBounds.left.value >= hingeBounds.right.value - 1f &&
                    dockBounds.right.value <= viewportWidthInt.toFloat() + 1f,
            )
            assertTrue(
                "RTL ${viewportWidthInt}dp BOOK trailing split pane ($secondaryPaneBounds) must clear 12dp trailing cutout and stay flush with hinge (${hingeBounds.left})",
                secondaryPaneBounds.left.value >= 12f - 1f &&
                    secondaryPaneBounds.right.value <= hingeBounds.left.value + 1f,
            )
        }

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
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
    fun orbitalCanopyRendersErrorRecoveryBannerUnclippedAboveCanopyAt1xAnd2xFontScale() {
        verifyOrbitalCanopyErrorRecoveryBannerLayout(fontScale = 1.0f)
    }

    @Test
    fun orbitalCanopyRendersErrorRecoveryBannerUnclippedAboveCanopyAt2xFontScale() {
        verifyOrbitalCanopyErrorRecoveryBannerLayout(fontScale = 2.0f)
    }

    private fun verifyOrbitalCanopyErrorRecoveryBannerLayout(fontScale: Float) {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-banner.mp3")
        val snackbarHostState = SnackbarHostState()
        lateinit var hostView: View
        var reportedTopInsetDp by mutableStateOf(0.dp)
        var expectedMicroSpacingDp by mutableStateOf(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    expectedMicroSpacingDp = LocalLinkpointDensity.current.microSpacing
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
                                ShellBodyWithOverlayInsets(
                                    host = app.host,
                                    destination = NavDestination.WORLD,
                                    shellHeight = 844.dp,
                                ) {
                                    Box(Modifier.fillMaxSize())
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
        }

        val statusTopDp = 28f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = 24f,
            )
        }
        composeRule.waitForIdle()

        val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner").getUnclippedBoundsInRoot()
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val soundButtonBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()
        val topOverlayBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()
        val parcelAudioBounds = composeRule.onNodeWithTag("parcel_audio_bar").getUnclippedBoundsInRoot()

        assertTrue(
            "Orbital microSpacing ($expectedMicroSpacingDp) must be positive at fontScale=$fontScale",
            expectedMicroSpacingDp.value > 0f,
        )
        assertTrue(
            "ErrorRecoveryBanner ($bannerBounds) must clear status bar ($statusTopDp dp) at fontScale=$fontScale",
            bannerBounds.top.value >= statusTopDp - 1f,
        )
        assertFalse(
            "ErrorRecoveryBanner ($bannerBounds) must not intersect shell_orbital_canopy ($canopyBounds) at fontScale=$fontScale",
            intersects(bannerBounds, canopyBounds),
        )
        assertTrue(
            "shell_orbital_canopy top (${canopyBounds.top}) must sit below ErrorRecoveryBanner bottom (${bannerBounds.bottom}) by at least $expectedMicroSpacingDp at fontScale=$fontScale",
            canopyBounds.top.value - bannerBounds.bottom.value >= expectedMicroSpacingDp.value - 0.5f,
        )
        assertTrue(
            "topbar_sound_button ($soundButtonBounds) must retain >= 48dp height at fontScale=$fontScale",
            soundButtonBounds.height.value >= 48f - 0.5f,
        )
        assertTrue(
            "topbar_sound_button ($soundButtonBounds) must clear shell_orbital_canopy ($canopyBounds) top and bottom borders at fontScale=$fontScale",
            soundButtonBounds.top.value > canopyBounds.top.value + 1f &&
                soundButtonBounds.bottom.value < canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "Reported top overlay inset ($reportedTopInsetDp) must cover both banner and canopy bottom (${canopyBounds.bottom}) at fontScale=$fontScale",
            reportedTopInsetDp.value >= canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "TopOverlayStack ($topOverlayBounds) must clear shell_orbital_canopy ($canopyBounds) at fontScale=$fontScale",
            !intersects(topOverlayBounds, canopyBounds) && topOverlayBounds.top.value >= canopyBounds.bottom.value - 1f,
        )
        assertTrue(
            "ParcelAudioBar ($parcelAudioBounds) must clear shell_orbital_canopy ($canopyBounds) at fontScale=$fontScale",
            !intersects(parcelAudioBounds, canopyBounds) && parcelAudioBounds.top.value >= canopyBounds.bottom.value - 1f,
        )

        // When ErrorRecoveryBanner becomes inactive, ShellTopBarFrame adds 0dp banner gap above shell_orbital_canopy.
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("error_recovery_banner").assertDoesNotExist()
        val canopyBoundsWhenOnline = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertEquals(
            "When ErrorRecoveryBanner is inactive, shell_orbital_canopy top must sit where the banner started with 0dp leftover gap at fontScale=$fontScale",
            bannerBounds.top.value,
            canopyBoundsWhenOnline.top.value,
            0.5f,
        )
    }

    @Test
    fun orbitalNonWorldCanopyClearsStatusBarForBannerAndRespectsUppercaseHeaders() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        val snackbarHostState = SnackbarHostState()
        lateinit var hostView: View
        var uppercaseHeaders by mutableStateOf(true)
        var expectedMicroSpacingDp by mutableStateOf(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            val layout = orbitalLayout().copy(uppercaseHeaders = uppercaseHeaders)
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                expectedMicroSpacingDp = LocalLinkpointDensity.current.microSpacing
                LinkpointNavChromeShell(
                    navChrome = NavChrome.ORBITAL_HUD,
                    state = ShellChromeState(
                        title = "Nearby Chat",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = false,
                        snack = snackbarHostState,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = layout,
                    ),
                ) {
                    Box(Modifier.fillMaxSize())
                }
            }
        }

        val statusTopDp = 28f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = 24f,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("NEARBY CHAT").assertIsDisplayed()
        val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner").getUnclippedBoundsInRoot()
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val soundButtonBounds = composeRule.onNodeWithTag("topbar_sound_button").getUnclippedBoundsInRoot()

        assertTrue(
            "Non-World Orbital microSpacing ($expectedMicroSpacingDp) must be positive",
            expectedMicroSpacingDp.value > 0f,
        )
        assertTrue(
            "Non-World ErrorRecoveryBanner ($bannerBounds) must clear status bar ($statusTopDp dp)",
            bannerBounds.top.value >= statusTopDp - 1f,
        )
        assertFalse(
            "Non-World ErrorRecoveryBanner ($bannerBounds) must not intersect shell_orbital_canopy ($canopyBounds)",
            intersects(bannerBounds, canopyBounds),
        )
        assertTrue(
            "Non-World shell_orbital_canopy top (${canopyBounds.top}) must sit below ErrorRecoveryBanner bottom (${bannerBounds.bottom}) by at least $expectedMicroSpacingDp",
            canopyBounds.top.value - bannerBounds.bottom.value >= expectedMicroSpacingDp.value - 0.5f,
        )
        assertTrue(
            "Non-World topbar_sound_button ($soundButtonBounds) must retain >= 48dp height",
            soundButtonBounds.height.value >= 48f - 0.5f,
        )
        assertTrue(
            "Non-World topbar_sound_button ($soundButtonBounds) must clear shell_orbital_canopy ($canopyBounds) top and bottom borders",
            soundButtonBounds.top.value > canopyBounds.top.value + 1f &&
                soundButtonBounds.bottom.value < canopyBounds.bottom.value - 1f,
        )

        uppercaseHeaders = false
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Nearby Chat").assertIsDisplayed()
    }

    @Test
    fun wideHorizontalOrbitalSplitTrailingPaneClearsStatusNavAndCutoutWithoutPrimaryDoublePadding() {
        RuntimeEnvironment.setQualifiers("w1000dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val widthPx = with(density) { 1000.dp.toPx() }
            val heightPx = with(density) { 600.dp.toPx() }
            val flatPosture = WindowPostureState(kind = DevicePostureKind.FLAT)
            val isWide = shouldUseWideNavChrome(availWidthDp = 1000f, posture = flatPosture)
            assertTrue("1000dp landscape viewport must classify as wide nav chrome", isWide)
            CompositionLocalProvider(LocalWindowPosture provides flatPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Ahern Plaza",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = isWide,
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
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 1000.dp,
                        ),
                    ) {
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            currentPosture = flatPosture,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = widthPx,
                            containerMaxHeightPx = heightPx,
                            worldWeight = SPLIT_COCKPIT_WORLD_WEIGHT,
                            dockedWeight = 1f - SPLIT_COCKPIT_WORLD_WEIGHT,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ ->
                                val overlay = LocalShellOverlayInsets.current
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .padding(overlay)
                                        .safeAreaChromePadding()
                                        .testTag("wide_horizontal_primary_world_hud_bounds"),
                                )
                            },
                        )
                    }
                }
            }
        }

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                navBottomDp = 16f,
                cutoutLeftDp = 14f,
                cutoutRightDp = 14f,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val railBounds = composeRule.onNodeWithTag("shell_orbital_rail").getUnclippedBoundsInRoot()
        val primaryHudBounds = composeRule.onNodeWithTag("wide_horizontal_primary_world_hud_bounds").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val headerToolsBounds = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger").getUnclippedBoundsInRoot()

        assertTrue(
            "WIDE_HORIZONTAL trailing split pane ($secondaryPaneBounds) must clear 24dp top status bar",
            secondaryPaneBounds.top.value >= 24f - 1f,
        )
        assertTrue(
            "WIDE_HORIZONTAL trailing header tools ($headerToolsBounds) must clear 24dp top status bar",
            headerToolsBounds.top.value >= 24f - 1f,
        )
        assertEquals(
            "WIDE_HORIZONTAL trailing split pane must clear 16dp bottom navigation bar (600dp - 16dp = 584dp)",
            600f - 16f,
            secondaryPaneBounds.bottom.value,
            2f,
        )
        assertTrue(
            "WIDE_HORIZONTAL trailing split pane ($secondaryPaneBounds) must clear 14dp trailing display cutout",
            secondaryPaneBounds.right.value <= 1000f - 14f + 1f,
        )
        assertFalse(
            "WIDE_HORIZONTAL orbitalCanopy ($canopyBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            intersects(canopyBounds, secondaryPaneBounds),
        )
        assertTrue(
            "WIDE_HORIZONTAL primary World HUD ($primaryHudBounds) must start right below canopy (${canopyBounds.bottom}) without double-padding statusTopDp",
            primaryHudBounds.top.value >= canopyBounds.bottom.value - 1f &&
                primaryHudBounds.top.value <= canopyBounds.bottom.value + 16f,
        )
        assertTrue(
            "WIDE_HORIZONTAL primary World HUD ($primaryHudBounds) must start at rail right (${railBounds.right}) without double-padding cutoutLeftDp",
            primaryHudBounds.left.value >= railBounds.right.value - 1f &&
                primaryHudBounds.left.value <= railBounds.right.value + 2f,
        )
        assertEquals(
            "WIDE_HORIZONTAL primary World HUD must still clear 16dp bottom navigation bar when no bottom dock is present",
            600f - 16f,
            primaryHudBounds.bottom.value,
            2f,
        )
    }

    @Test
    fun resolveOrbitalWideCanopyMaxWidth_wideHorizontalMatchesCompensatedPrimaryPaneSeam() {
        // Narrow WIDE_HORIZONTAL clamps below ORBITAL_WIDE_CANOPY_MAX_WIDTH using the bounded seam:
        // unobstructed = 640 - 104 = 536dp; 50% cap = 268dp -> primary = 104 + 268 = 372dp; available = 268 - 16 = 252dp.
        assertEquals(
            252f,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                viewportWidthDp = 640.dp,
                startInset = 104.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ).value,
            0.01f,
        )

        // Wide 1024dp tablet viewport with 104dp rail has 588.8dp unobstructed primary width -> caps at 360dp.
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                viewportWidthDp = 1024.dp,
                startInset = 104.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ),
        )

        // Zero start inset matches bounded primary width (640 - 320 = 320dp) minus horizontal padding (16dp) = 304dp.
        assertEquals(
            304f,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                viewportWidthDp = 640.dp,
                startInset = 0.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ).value,
            0.01f,
        )

        // Degenerate start inset >= viewport width clamps cleanly to 0.dp.
        assertEquals(
            0.dp,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                viewportWidthDp = 104.dp,
                startInset = 104.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ),
        )

        // BOOK posture remains unchanged (50% of viewport width).
        assertEquals(
            236f,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = SplitCockpitMode.BOOK,
                viewportWidthDp = 640.dp,
                startInset = 68.dp,
                horizontalPadding = 16.dp,
                isSplitCockpitOpen = true,
            ).value,
            0.01f,
        )
    }

    @Test
    fun wideHorizontalFloatingRailWorldSplitPreserves56To44PostRailProportion() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var measuredStartInsetDp = 0f

        composeRule.setContent {
            val density = LocalDensity.current
            val widthDp = 1024f
            val widthPx = with(density) { widthDp.dp.toPx() }
            val heightPx = with(density) { 768.dp.toPx() }
            val flatPosture = WindowPostureState(kind = DevicePostureKind.FLAT)
            val isWide = shouldUseWideNavChrome(availWidthDp = widthDp, posture = flatPosture)
            assertTrue("1024dp landscape viewport must classify as wide nav chrome", isWide)
            CompositionLocalProvider(LocalWindowPosture provides flatPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Ahern Plaza",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = isWide,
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
                            isSplitCockpitOpen = true,
                            viewportWidthDp = widthDp.dp,
                        ),
                    ) {
                        val layoutDirection = LocalLayoutDirection.current
                        val startInsetDp = LocalShellOverlayInsets.current.calculateStartPadding(layoutDirection).value
                        measuredStartInsetDp = startInsetDp
                        val (worldWeight, dockedWeight) = resolvePostRailSplitCockpitWeights(
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            containerWidthDp = widthDp,
                            floatingStartInsetDp = startInsetDp,
                        )
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            currentPosture = flatPosture,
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
                            worldViewport = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize())
                            },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        assertTrue(
            "Orbital HUD shell must publish a positive floating start rail inset ($measuredStartInsetDp dp)",
            measuredStartInsetDp > 0f,
        )
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val primaryPaneBounds = composeRule.onNodeWithTag("world_split_primary_pane").getUnclippedBoundsInRoot()
        val secondaryPaneBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()

        val postRailWidthDp = 1024f - measuredStartInsetDp
        val unobstructedWorldWidthDp = primaryPaneBounds.width.value - measuredStartInsetDp
        val dockedPaneWidthDp = secondaryPaneBounds.width.value

        val expectedGeometry = resolveWideHorizontalSplitGeometry(
            containerWidthDp = 1024f,
            floatingStartInsetDp = measuredStartInsetDp,
        )
        assertEquals(
            "Unobstructed World pane must match bounded post-rail width ($postRailWidthDp dp)",
            expectedGeometry.unobstructedPrimaryWidthDp,
            unobstructedWorldWidthDp,
            3f,
        )
        assertEquals(
            "Docked split pane must match bounded 36% / 320..420dp width ($postRailWidthDp dp)",
            expectedGeometry.secondaryWidthDp,
            dockedPaneWidthDp,
            3f,
        )
        assertFalse(
            "WIDE_HORIZONTAL orbitalCanopy ($canopyBounds) must not overlap trailing split pane ($secondaryPaneBounds)",
            intersects(canopyBounds, secondaryPaneBounds),
        )
    }

    @Test
    fun orbitalDockTabsClearCapsuleEndcapsAcrossAllDensityTiersAndFontScales() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val basePack = orbitalLayout()
        var activeDensity by mutableStateOf(DensityProfile.COMPACT)
        var activeFontScale by mutableFloatStateOf(1.0f)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val layout = basePack.copy(densityProfile = activeDensity)
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Box(Modifier.size(width = 390.dp, height = 844.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.ORBITAL_HUD,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = 390.dp,
                                snack = remember { SnackbarHostState() },
                                host = app.host,
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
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
            val densityTokens = LookResolver.densityTokensFor(densityProfile)
            for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
                val label = "$densityProfile/${fontScale}x"
                composeRule.runOnIdle {
                    activeDensity = densityProfile
                    activeFontScale = fontScale
                    selectedDestination = NavDestination.CHAT
                }
                composeRule.waitForIdle()

                val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
                val expectedClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
                    barHeight = dockBounds.height,
                    verticalPadding = densityTokens.microSpacing,
                )
                val helperInset = resolveOrbitalDockCapsuleHorizontalInset(
                    dockBarHeight = LpLayoutModel.geometryFor(basePack.key).dockBarHeightDp.dp,
                    tabVerticalPadding = densityTokens.compactSpacing,
                    dockVerticalPadding = densityTokens.microSpacing,
                    labelLineHeight = (16f * fontScale).dp,
                    minHorizontalPadding = densityTokens.compactSpacing,
                )
                assertTrue(
                    "$label: helper inset ($helperInset) must meet capsule endcap clearance ($expectedClearance) and compactSpacing (${densityTokens.compactSpacing})",
                    helperInset >= expectedClearance && helperInset >= densityTokens.compactSpacing,
                )

                val chatBounds = composeRule.onNodeWithTag("nav_tab_chat").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: CHAT tab left (${chatBounds.left}) must clear capsule left endcap (${dockBounds.left} + $expectedClearance)",
                    chatBounds.left - dockBounds.left >= expectedClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: CHAT tab touch target must preserve >= 48dp size (width=${chatBounds.width}, height=${chatBounds.height})",
                    chatBounds.width >= 47.5.dp && chatBounds.height >= 47.5.dp,
                )

                composeRule.runOnIdle {
                    selectedDestination = NavDestination.MORE
                }
                composeRule.waitForIdle()

                val moreBounds = composeRule.onNodeWithTag("nav_tab_more").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: MORE tab right (${moreBounds.right}) must clear capsule right endcap (${dockBounds.right} - $expectedClearance)",
                    dockBounds.right - moreBounds.right >= expectedClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: MORE tab touch target must preserve >= 48dp size (width=${moreBounds.width}, height=${moreBounds.height})",
                    moreBounds.width >= 47.5.dp && moreBounds.height >= 47.5.dp,
                )
            }
        }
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
