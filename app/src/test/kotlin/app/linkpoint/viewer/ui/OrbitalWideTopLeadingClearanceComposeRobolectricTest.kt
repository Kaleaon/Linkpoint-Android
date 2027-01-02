package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofTapFocusTarget
import app.linkpoint.core.scene.RackFocusPullState
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class OrbitalWideTopLeadingClearanceComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun orbitalLayout() = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }

    private fun dispatchInsets(
        view: View,
        statusTopDp: Float = 24f,
        navBottomDp: Float = 20f,
    ) {
        val density = view.resources.displayMetrics.density
        val insets = WindowInsetsCompat.Builder()
            .setInsets(
                WindowInsetsCompat.Type.statusBars(),
                Insets.of(0, (statusTopDp * density).toInt(), 0, 0),
            )
            .setInsets(
                WindowInsetsCompat.Type.navigationBars(),
                Insets.of(0, 0, 0, (navBottomDp * density).toInt()),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    private fun intersects(a: DpRect, b: DpRect): Boolean = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top

    private fun assertWideNonSplitOrbitalClearance(
        shellHeightDp: Dp,
        withParcelAudio: Boolean,
        expectCenteredOverlayIntersects: Boolean,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.onActivityStarted()
        try {
            if (withParcelAudio) {
                app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-wide-clearance.mp3")
            } else {
                app.host.parcelAudio.setCustomMusicUrl("")
            }
            assertWideNonSplitOrbitalClearanceWithStartedHost(
                app = app,
                shellHeightDp = shellHeightDp,
                withParcelAudio = withParcelAudio,
                expectCenteredOverlayIntersects = expectCenteredOverlayIntersects,
            )
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    private fun assertWideNonSplitOrbitalClearanceWithStartedHost(
        app: TestLinkpointApp,
        shellHeightDp: Dp,
        withParcelAudio: Boolean,
        expectCenteredOverlayIntersects: Boolean,
    ) {
        lateinit var hostView: View
        var reportedTopInsetDp by mutableStateOf(0.dp)
        var reportedTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
        var measuredTopOverlayInsetDp by mutableStateOf(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                Box(Modifier.fillMaxSize()) {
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
                            ShellBodyWithOverlayInsets(
                                host = app.host,
                                destination = NavDestination.WORLD,
                                shellHeight = shellHeightDp,
                            ) {
                                val overlayInsets = LocalShellOverlayInsets.current
                                measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                                val clearance = LocalShellTopLeadingClearance.current
                                val density = LocalDensity.current
                                val topSafeAreaDp = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
                                val unconsumedTopStartDp = clearance.resolveUnconsumedTopClearanceDp(topSafeAreaDp)
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .worldHudOverlayInsetPadding(overlayInsets)
                                        .testTag("orbital_test_world_hud_host"),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(top = unconsumedTopStartDp)
                                            .size(48.dp)
                                            .testTag("orbital_test_top_start_cluster"),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(48.dp)
                                            .testTag("orbital_test_top_end_control"),
                                    )
                                }
                            }
                        }
                    }
                    TopOverlayStack(
                        host = app.host,
                        privacyShield = PrivacyShieldState(screenshotNoticeVisible = true),
                        topChromeInsetDp = reportedTopInsetDp,
                        topLeadingClearance = reportedTopLeadingClearance,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }

        val statusTopDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(view = hostView, statusTopDp = statusTopDp)
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val hudHostBounds = composeRule.onNodeWithTag("orbital_test_world_hud_host").getUnclippedBoundsInRoot()
        val topStartBounds = composeRule.onNodeWithTag("orbital_test_top_start_cluster").getUnclippedBoundsInRoot()
        val topEndBounds = composeRule.onNodeWithTag("orbital_test_top_end_control").getUnclippedBoundsInRoot()
        val topOverlayBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()

        val expectedLeadingBottom = if (withParcelAudio) {
            val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar").getUnclippedBoundsInRoot()
            assertFalse(
                "ParcelAudioBar ($audioBounds) must not intersect canopy ($canopyBounds)",
                intersects(audioBounds, canopyBounds),
            )
            audioBounds.bottom.value
        } else {
            canopyBounds.bottom.value
        }

        assertEquals(0.dp, measuredTopOverlayInsetDp)
        assertEquals(0.dp, reportedTopInsetDp)
        assertTrue(reportedTopLeadingClearance.isActive)
        assertEquals(
            "World HUD host top must align directly to status bar ($statusTopDp dp)",
            statusTopDp,
            hudHostBounds.top.value,
            2f,
        )
        assertEquals(
            "Top-end HUD controls must align directly to status bar ($statusTopDp dp) with 0.dp extra canopy drop",
            statusTopDp,
            topEndBounds.top.value,
            2f,
        )
        assertTrue(
            "Top-start HUD cluster top (${topStartBounds.top}) must clear leading chrome bottom ($expectedLeadingBottom dp) without double-counting status bar",
            topStartBounds.top.value >= expectedLeadingBottom - 1f &&
                topStartBounds.top.value <= expectedLeadingBottom + 10f,
        )
        if (expectCenteredOverlayIntersects) {
            assertFalse(
                "TopOverlayStack ($topOverlayBounds) must not intersect shell_orbital_canopy ($canopyBounds)",
                intersects(topOverlayBounds, canopyBounds),
            )
            assertTrue(
                "Intersecting TopOverlayStack top (${topOverlayBounds.top}) must clear leading bottom ($expectedLeadingBottom dp)",
                topOverlayBounds.top.value >= expectedLeadingBottom - 1f,
            )
        }
    }

    @Test
    fun wide960x600_withoutParcelAudio_alignsTopEndToStatusBarAndClearsTopStart() {
        RuntimeEnvironment.setQualifiers("w960dp-h600dp-land")
        assertWideNonSplitOrbitalClearance(
            shellHeightDp = 600.dp,
            withParcelAudio = false,
            expectCenteredOverlayIntersects = true,
        )
    }

    @Test
    fun wide1024x600_withParcelAudio_alignsTopEndToStatusBarAndClearsTopStartAndCenteredOverlay() {
        RuntimeEnvironment.setQualifiers("w1024dp-h600dp-land")
        assertWideNonSplitOrbitalClearance(
            shellHeightDp = 600.dp,
            withParcelAudio = true,
            expectCenteredOverlayIntersects = true,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wide1280x800_withParcelAudio_alignsTopEndToStatusBarAndClearsTopStart() {
        assertWideNonSplitOrbitalClearance(
            shellHeightDp = 800.dp,
            withParcelAudio = true,
            expectCenteredOverlayIntersects = true,
        )
    }

    @Test
    fun wide720x600_withParcelAudio_centeredTopOverlayClearsLeadingCanopyAndAudio() {
        RuntimeEnvironment.setQualifiers("w720dp-h600dp-land")
        assertWideNonSplitOrbitalClearance(
            shellHeightDp = 600.dp,
            withParcelAudio = true,
            expectCenteredOverlayIntersects = true,
        )
    }

    private fun runInWideOrbitalWorldShell(
        shellHeightDp: Dp,
        withParcelAudio: Boolean,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        statusTopDp: Float = 24f,
        overlayContent: @Composable () -> Unit,
        assertions: (canopyBounds: DpRect, audioBounds: DpRect?) -> Unit,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl(
                if (withParcelAudio) "https://stream.example.test/orbital-six-overlays.mp3" else "",
            )
            lateinit var hostView: View
            composeRule.setContent {
                hostView = LocalView.current
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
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
                            ShellBodyWithOverlayInsets(
                                host = app.host,
                                destination = NavDestination.WORLD,
                                shellHeight = shellHeightDp,
                            ) {
                                Box(Modifier.fillMaxSize()) {
                                    overlayContent()
                                }
                            }
                        }
                    }
                }
            }
            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTopDp = statusTopDp)
            }
            composeRule.waitForIdle()
            val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            val audioBounds = if (withParcelAudio) {
                composeRule.onNodeWithTag("parcel_audio_bar").getUnclippedBoundsInRoot()
            } else {
                null
            }
            assertions(canopyBounds, audioBounds)
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun lookCompareOverlay_clearsLogicalStartBadgeInLtrAndRtlWhileKeepingTrailingBadgeAtTop() {
        RuntimeEnvironment.setQualifiers("w960dp-h600dp-land")
        runInWideOrbitalWorldShell(
            shellHeightDp = 600.dp,
            withParcelAudio = true,
            layoutDirection = LayoutDirection.Ltr,
            overlayContent = {
                ViewportLookCompareOverlay(
                    visible = true,
                    splitRatio = 0.5f,
                    beforeLabel = null,
                    onSplitRatioChange = {},
                )
            },
            assertions = { canopy, audio ->
                val beforeBounds = composeRule.onNodeWithTag("viewport_look_compare_before_badge").getUnclippedBoundsInRoot()
                val afterBounds = composeRule.onNodeWithTag("viewport_look_compare_after_badge").getUnclippedBoundsInRoot()
                assertFalse("LTR BEFORE ($beforeBounds) must not intersect canopy ($canopy)", intersects(beforeBounds, canopy))
                assertFalse("LTR BEFORE ($beforeBounds) must not intersect ParcelAudioBar ($audio)", intersects(beforeBounds, audio!!))
                assertTrue("LTR AFTER ($afterBounds) must remain near top safe area", afterBounds.top.value <= 40f)
            },
        )
    }

    @Test
    fun lookCompareOverlay_rtlMirrorsClearanceToAfterBadgeAndKeepsBeforeAtTop() {
        RuntimeEnvironment.setQualifiers("w960dp-h600dp-land")
        runInWideOrbitalWorldShell(
            shellHeightDp = 600.dp,
            withParcelAudio = true,
            layoutDirection = LayoutDirection.Rtl,
            overlayContent = {
                ViewportLookCompareOverlay(
                    visible = true,
                    splitRatio = 0.5f,
                    beforeLabel = null,
                    onSplitRatioChange = {},
                )
            },
            assertions = { canopy, audio ->
                val beforeBounds = composeRule.onNodeWithTag("viewport_look_compare_before_badge").getUnclippedBoundsInRoot()
                val afterBounds = composeRule.onNodeWithTag("viewport_look_compare_after_badge").getUnclippedBoundsInRoot()
                assertFalse("RTL AFTER ($afterBounds) must not intersect canopy ($canopy)", intersects(afterBounds, canopy))
                assertFalse("RTL AFTER ($afterBounds) must not intersect ParcelAudioBar ($audio)", intersects(afterBounds, audio!!))
                assertTrue("RTL BEFORE ($beforeBounds) must remain near top safe area", beforeBounds.top.value <= 40f)
            },
        )
    }

    @Test
    fun radialPieMenu_upperLeftPickClearsCanopyAndParcelAudioBar() {
        RuntimeEnvironment.setQualifiers("w960dp-h600dp-land")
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
        runInWideOrbitalWorldShell(
            shellHeightDp = 600.dp,
            withParcelAudio = true,
            overlayContent = {
                WorldRadialPieMenuContent(
                    targetName = "Crate",
                    anchorXPx = 180f,
                    anchorYPx = 40f,
                    slices = slices,
                    onSelectAction = {},
                    onMoreActions = {},
                    onDismiss = {},
                )
            },
            assertions = { canopy, audio ->
                val ringBounds = composeRule.onNodeWithTag("world_radial_ring").getUnclippedBoundsInRoot()
                val moreBounds = composeRule.onNodeWithTag("world_radial_more_actions").getUnclippedBoundsInRoot()
                assertFalse("Radial ring ($ringBounds) must not intersect canopy ($canopy)", intersects(ringBounds, canopy))
                assertFalse("Radial ring ($ringBounds) must not intersect ParcelAudioBar ($audio)", intersects(ringBounds, audio!!))
                assertFalse("More Actions ($moreBounds) must not intersect canopy ($canopy)", intersects(moreBounds, canopy))
                assertFalse("More Actions ($moreBounds) must not intersect ParcelAudioBar ($audio)", intersects(moreBounds, audio))
            },
        )
    }

    @Test
    fun dofTapFocusOverlay_clearsLeadingReticlesAndPromptPillOn844dpAndPreserves1280dpBaseline() {
        RuntimeEnvironment.setQualifiers("w844dp-h480dp-land")
        val cinematicLook = CinematicLookSettings(
            dofEnabled = true,
            dofTapFocusTarget = DofTapFocusTarget(
                distanceMeters = 6.5f,
                screenNormX = 0.16f,
                screenNormY = 0.05f,
            ),
            dofRackFocus = RackFocusPullState(
                pointADistanceMeters = 6.5f,
                pointBDistanceMeters = 14.0f,
                pointBScreenNormX = 0.25f,
                pointBScreenNormY = 0.05f,
            ),
        )
        runInWideOrbitalWorldShell(
            shellHeightDp = 480.dp,
            withParcelAudio = true,
            overlayContent = {
                DofTapFocusReticleOverlay(
                    cinematicLook = cinematicLook,
                    tapFocusPickMode = true,
                    captureSlot = DofTapFocusCaptureSlot.ACTIVE,
                    liveFocusDistanceMeters = 6.5f,
                    onDoneTapFocus = {},
                    onToggleTrackSubject = {},
                )
            },
            assertions = { canopy, audio ->
                val reticleA = composeRule.onNodeWithTag("dof_focus_reticle").getUnclippedBoundsInRoot()
                val reticleB = composeRule.onNodeWithTag("dof_rack_marker_b").getUnclippedBoundsInRoot()
                val promptPill = composeRule.onNodeWithTag("dof_tap_focus_prompt_pill").getUnclippedBoundsInRoot()
                assertFalse("Point A reticle ($reticleA) must not intersect canopy ($canopy)", intersects(reticleA, canopy))
                assertFalse("Point A reticle ($reticleA) must not intersect ParcelAudioBar ($audio)", intersects(reticleA, audio!!))
                assertFalse("Point B reticle ($reticleB) must not intersect canopy ($canopy)", intersects(reticleB, canopy))
                assertFalse("Point B reticle ($reticleB) must not intersect ParcelAudioBar ($audio)", intersects(reticleB, audio))
                assertFalse("DoF prompt pill ($promptPill) must not intersect canopy ($canopy)", intersects(promptPill, canopy))
                assertFalse("DoF prompt pill ($promptPill) must not intersect ParcelAudioBar ($audio)", intersects(promptPill, audio))
            },
        )
    }

    @Test
    fun buildMarqueeOverlay_clearsCanopyAndAudioOn960dpAndKeepsBaselineOn1280dp() {
        RuntimeEnvironment.setQualifiers("w960dp-h600dp-land")
        runInWideOrbitalWorldShell(
            shellHeightDp = 600.dp,
            withParcelAudio = true,
            overlayContent = {
                BuildMarqueeOverlay(
                    marqueeRect = null,
                    boxSelectEnabled = true,
                    copySelectionEnabled = false,
                    selectedCount = 2,
                )
            },
            assertions = { canopy, audio ->
                val pillBounds = composeRule.onNodeWithTag("build_selection_mode_pill").getUnclippedBoundsInRoot()
                assertFalse("Build marquee pill ($pillBounds) must not intersect canopy ($canopy)", intersects(pillBounds, canopy))
                assertFalse("Build marquee pill ($pillBounds) must not intersect ParcelAudioBar ($audio)", intersects(pillBounds, audio!!))
            },
        )
    }

    @Test
    fun buildMarqueeOverlay_1280dpNonIntersectingPillKeepsBaselineTop() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        runInWideOrbitalWorldShell(
            shellHeightDp = 800.dp,
            withParcelAudio = true,
            overlayContent = {
                BuildMarqueeOverlay(
                    marqueeRect = null,
                    boxSelectEnabled = true,
                    copySelectionEnabled = false,
                    selectedCount = 0,
                )
            },
            assertions = { canopy, audio ->
                val pillBounds = composeRule.onNodeWithTag("build_selection_mode_pill").getUnclippedBoundsInRoot()
                assertFalse("1280dp marquee pill ($pillBounds) must not intersect canopy ($canopy)", intersects(pillBounds, canopy))
                assertFalse("1280dp marquee pill ($pillBounds) must not intersect ParcelAudioBar ($audio)", intersects(pillBounds, audio!!))
                assertTrue(
                    "1280dp non-intersecting marquee pill top (${pillBounds.top}) should stay near baseline top (< 60.dp)",
                    pillBounds.top.value < 60f,
                )
            },
        )
    }

    @Test
    fun viewportGizmoAndTerrainSculptBars_clearParcelAudioBarOn1024dp() {
        RuntimeEnvironment.setQualifiers("w1024dp-h600dp-land")
        val gizmoFlow = MutableStateFlow(
            ProjectedGizmoState(
                active = true,
                isPoserMode = false,
                pivotScreenX = 512f,
                pivotScreenY = 300f,
            ),
        )
        runInWideOrbitalWorldShell(
            shellHeightDp = 600.dp,
            withParcelAudio = true,
            overlayContent = {
                ViewportGizmoOverlay(
                    stateFlow = gizmoFlow,
                    visible = true,
                    topHudClearance = 66.dp,
                    onModeChange = {},
                    onCoordFrameToggle = {},
                    onSnapToggle = {},
                )
                val screenPadding = LocalLinkpointDensity.current.screenPadding
                val topLeadingClearance = LocalShellTopLeadingClearance.current
                val composeDensity = LocalDensity.current
                val topSafeAreaInsetDp = with(composeDensity) { WindowInsets.safeDrawing.getTop(this).toDp() }
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
                    paneContentAlignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                ) { overlayMetrics ->
                    var pillWidthPx by remember { mutableIntStateOf(0) }
                    val pillWidthDp = if (pillWidthPx > 0) with(composeDensity) { pillWidthPx.toDp() } else 320.dp
                    val effectiveTop = topLeadingClearance.resolveCenteredOverlayTopClearanceDp(
                        baseTopClearanceDp = 66.dp,
                        topSafeAreaInsetDp = topSafeAreaInsetDp,
                        containerWidthDp = overlayMetrics.paneWidthDp,
                        centeredWidthDp = pillWidthDp,
                        startPaddingDp = screenPadding,
                        endPaddingDp = screenPadding,
                        clearanceGapDp = HUD_SLOT_VERTICAL_GUTTER,
                    )
                    TerrainSculptTopStatusPill(
                        elevationMeters = 24.5f,
                        lockedHeightMeters = null,
                        stylusPressure = 0.5f,
                        strengthFraction = 0.5f,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        isConnected = true,
                        undoFeedback = null,
                        onUndo = {},
                        onClose = {},
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(top = effectiveTop, start = screenPadding, end = screenPadding)
                            .widthIn(max = 420.dp)
                            .onSizeChanged { if (it.width != pillWidthPx) pillWidthPx = it.width },
                    )
                }
            },
            assertions = { canopy, audio ->
                val gizmoBar = composeRule.onNodeWithTag("viewport_gizmo_mode_bar").getUnclippedBoundsInRoot()
                val terrainPill = composeRule.onNodeWithTag("terrain_sculpt_top_pill_container").getUnclippedBoundsInRoot()
                assertFalse("Gizmo mode bar ($gizmoBar) must not intersect canopy ($canopy)", intersects(gizmoBar, canopy))
                assertFalse("Gizmo mode bar ($gizmoBar) must not intersect ParcelAudioBar ($audio)", intersects(gizmoBar, audio!!))
                assertFalse("Terrain sculpt pill ($terrainPill) must not intersect canopy ($canopy)", intersects(terrainPill, canopy))
                assertFalse("Terrain sculpt pill ($terrainPill) must not intersect ParcelAudioBar ($audio)", intersects(terrainPill, audio))
            },
        )
    }

    @Test
    fun dofPromptAndTerrainSculptPill_keepBaselineTopClearanceOn1280dpWhenNonIntersecting() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val cinematicLook = CinematicLookSettings(dofEnabled = true)
        runInWideOrbitalWorldShell(
            shellHeightDp = 800.dp,
            withParcelAudio = true,
            overlayContent = {
                DofTapFocusReticleOverlay(
                    cinematicLook = cinematicLook,
                    tapFocusPickMode = true,
                    captureSlot = DofTapFocusCaptureSlot.ACTIVE,
                    liveFocusDistanceMeters = 6.5f,
                    onDoneTapFocus = {},
                    onToggleTrackSubject = {},
                )
                val screenPadding = LocalLinkpointDensity.current.screenPadding
                val topLeadingClearance = LocalShellTopLeadingClearance.current
                val composeDensity = LocalDensity.current
                val topSafeAreaInsetDp = with(composeDensity) { WindowInsets.safeDrawing.getTop(this).toDp() }
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    horizontalAnchor = HingeSafeOverlayHorizontalAnchor.LEADING,
                    paneContentAlignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                ) { overlayMetrics ->
                    var pillWidthPx by remember { mutableIntStateOf(0) }
                    val pillWidthDp = if (pillWidthPx > 0) with(composeDensity) { pillWidthPx.toDp() } else 320.dp
                    val effectiveTop = topLeadingClearance.resolveCenteredOverlayTopClearanceDp(
                        baseTopClearanceDp = 66.dp,
                        topSafeAreaInsetDp = topSafeAreaInsetDp,
                        containerWidthDp = overlayMetrics.paneWidthDp,
                        centeredWidthDp = pillWidthDp,
                        startPaddingDp = screenPadding,
                        endPaddingDp = screenPadding,
                        clearanceGapDp = HUD_SLOT_VERTICAL_GUTTER,
                    )
                    TerrainSculptTopStatusPill(
                        elevationMeters = 24.5f,
                        lockedHeightMeters = null,
                        stylusPressure = 0.5f,
                        strengthFraction = 0.5f,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        isConnected = true,
                        undoFeedback = null,
                        onUndo = {},
                        onClose = {},
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(top = effectiveTop, start = screenPadding, end = screenPadding)
                            .widthIn(max = 420.dp)
                            .onSizeChanged { if (it.width != pillWidthPx) pillWidthPx = it.width },
                    )
                }
            },
            assertions = { canopy, audio ->
                val promptPill = composeRule.onNodeWithTag("dof_tap_focus_prompt_pill").getUnclippedBoundsInRoot()
                val terrainPill = composeRule.onNodeWithTag("terrain_sculpt_top_pill_container").getUnclippedBoundsInRoot()
                assertFalse("1280dp DoF prompt ($promptPill) must not intersect canopy ($canopy)", intersects(promptPill, canopy))
                assertFalse("1280dp DoF prompt ($promptPill) must not intersect ParcelAudioBar ($audio)", intersects(promptPill, audio!!))
                assertTrue("1280dp non-intersecting DoF prompt top (${promptPill.top}) should stay near baseline (< 60.dp)", promptPill.top.value < 60f)
                assertFalse("1280dp Terrain pill ($terrainPill) must not intersect canopy ($canopy)", intersects(terrainPill, canopy))
                assertFalse("1280dp Terrain pill ($terrainPill) must not intersect ParcelAudioBar ($audio)", intersects(terrainPill, audio))
                val leadingRight = maxOf(canopy.right.value, audio.right.value)
                if (terrainPill.left.value >= leadingRight) {
                    assertEquals(
                        "Non-intersecting Terrain pill top should stay at 24dp status + 66dp baseline = 90dp",
                        90f,
                        terrainPill.top.value,
                        2f,
                    )
                }
            },
        )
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
}
