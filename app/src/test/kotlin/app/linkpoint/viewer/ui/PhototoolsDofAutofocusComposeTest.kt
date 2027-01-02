package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRailEasing
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofFocusMode
import app.linkpoint.core.scene.DofTapFocusTarget
import app.linkpoint.core.scene.RackFocusDirection
import app.linkpoint.core.scene.RackFocusPullState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhototoolsDofAutofocusComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    @Test
    fun dofDefaultsToAutoTracksLiveDistanceLocksInOneTapAndInitializesManualWithoutJump() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setBatterySaverEnabled(false)
        host.updateRenderBackendStatus(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
        )
        host.auroraWeather.updateCinematicLook(CinematicLookSettings.DEFAULT)

        var liveDistance by mutableFloatStateOf(3.4f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                    liveDofFocusDistanceMeters = liveDistance,
                )
            }
        }

        // Open Look tab, expand Depth of Field accordion, and enable Depth of Field (Bokeh).
        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_look_dof").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_dof_switch").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Defaults to Auto mode: mode selector + live distance readout + Lock Focus + Aperture visible; manual slider hidden.
        assertEquals(DofFocusMode.AUTO, host.cinematicLook.value.dofFocusMode)
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_auto")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_locked").assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_manual").assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("phototools_dof_status_label")
            .performScrollTo()
            .assertTextEquals(app.getString(R.string.world_phototools_dof_target_distance))
        val _ = composeRule.onNodeWithTag("phototools_dof_distance_readout")
            .assertTextEquals(app.getString(R.string.world_phototools_dof_distance_meters, 3.4f))
        val _ = composeRule.onNodeWithTag("phototools_dof_lock_toggle")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("phototools_dof_focus").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("phototools_dof_aperture").performScrollTo().assertIsDisplayed()

        // One-tap Lock Focus freezes current live distance (3.4 m) and ignores subsequent camera motion.
        val _ = composeRule.onNodeWithTag("phototools_dof_lock_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(DofFocusMode.LOCKED, host.cinematicLook.value.dofFocusMode)
        assertEquals(3.4f, host.cinematicLook.value.dofFocusDistanceMeters, 1e-4f)
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_locked").assertIsSelected()
        val _ = composeRule.onNodeWithTag("phototools_dof_status_label")
            .assertTextEquals(app.getString(R.string.world_phototools_dof_locked_focus))

        liveDistance = 9.2f
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_dof_distance_readout")
            .assertTextEquals(app.getString(R.string.world_phototools_dof_distance_meters, 3.4f))
        composeRule.onNodeWithTag("phototools_dof_focus").assertDoesNotExist()

        // One-tap Unlock returns to Auto and resumes tracking live distance (9.2 m).
        val _ = composeRule.onNodeWithTag("phototools_dof_lock_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(DofFocusMode.AUTO, host.cinematicLook.value.dofFocusMode)
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_auto").assertIsSelected()
        val _ = composeRule.onNodeWithTag("phototools_dof_distance_readout")
            .assertTextEquals(app.getString(R.string.world_phototools_dof_distance_meters, 9.2f))

        // Switching to Manual reveals Focus Distance slider initialized to 9.2 m with no jump; Aperture stays visible.
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_manual").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(DofFocusMode.MANUAL, host.cinematicLook.value.dofFocusMode)
        assertEquals(9.2f, host.cinematicLook.value.dofFocusDistanceMeters, 1e-4f)
        val _ = composeRule.onNodeWithTag("phototools_dof_focus").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_dof_aperture").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun dofAutofocusControlsAreDisabledUnderBatterySaver() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setBatterySaverEnabled(true)
        host.auroraWeather.updateCinematicLook(
            CinematicLookSettings(
                dofEnabled = true,
                dofFocusMode = DofFocusMode.AUTO,
                dofFocusDistanceMeters = 4.0f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                    liveDofFocusDistanceMeters = 5.5f,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_look_dof").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_dof_mode_auto").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_locked").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_manual").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("phototools_dof_lock_toggle").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun tapFocusButtonAndRackFocusPullCardUpdateStateAndRespectTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setBatterySaverEnabled(false)
        host.updateRenderBackendStatus(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
        )
        host.auroraWeather.updateCinematicLook(
            CinematicLookSettings(
                dofEnabled = true,
                dofFocusMode = DofFocusMode.LOCKED,
                dofFocusDistanceMeters = 2.1f,
                dofRackFocus = RackFocusPullState(
                    pointADistanceMeters = 2.1f,
                    pointBDistanceMeters = 8.6f,
                    pointAScreenNormX = 0.35f,
                    pointAScreenNormY = 0.45f,
                    pointBScreenNormX = 0.72f,
                    pointBScreenNormY = 0.38f,
                    durationSeconds = 2.4f,
                    easing = CameraRailEasing.EASE_IN_OUT,
                ),
            ),
        )

        var tapFocusModeActive = false
        var lastSlot: DofTapFocusCaptureSlot? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                    liveDofFocusDistanceMeters = 2.1f,
                    tapFocusPickMode = tapFocusModeActive,
                    onToggleTapFocusPickMode = { enabled -> tapFocusModeActive = enabled },
                    onSelectTapFocusCaptureSlot = { slot -> lastSlot = slot },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_look_dof").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Tap Focus toggle meets 48dp touch target and dispatches ACTIVE slot.
        val _ = composeRule.onNodeWithTag("phototools_dof_tap_focus_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(DofTapFocusCaptureSlot.ACTIVE, lastSlot)
        assertTrue(tapFocusModeActive)

        // Rack Focus Pull accordion starts collapsed by default with an active-override badge once A/B are set.
        val _ = composeRule.onNodeWithTag("phototools_dof_rack_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_dof_rack_set_a").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("phototools_dof_rack_accordion_override_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_dof_rack_accordion_header").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Rack Focus Pull card exposes Set A, Set B, Easing cycle, Duration slider, and Pull A -> B button.
        val _ = composeRule.onNodeWithTag("phototools_dof_rack_set_a").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("phototools_dof_rack_set_b").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("phototools_dof_rack_easing")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(CameraRailEasing.LINEAR, host.cinematicLook.value.dofRackFocus.easing)

        // Trigger Pull A -> B and verify activePull is created and nextDirection flips to B_TO_A.
        val _ = composeRule.onNodeWithTag("phototools_dof_rack_pull_button")
            .performScrollTo()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val activePull = host.cinematicLook.value.dofRackFocus.activePull
        assertNotNull("Expected active rack-focus pull to start", activePull)
        assertEquals(RackFocusDirection.A_TO_B, activePull!!.direction)
        assertEquals(2.1f, activePull.fromMeters, 1e-4f)
        assertEquals(8.6f, activePull.toMeters, 1e-4f)
        assertEquals(RackFocusDirection.B_TO_A, host.cinematicLook.value.dofRackFocus.nextDirection)
    }

    @Test
    fun dofTapFocusReticleOverlayDisplaysPromptMarkersAndTogglesTracking() {
        var doneClicked = false
        var trackingToggled = false
        val look = CinematicLookSettings(
            dofEnabled = true,
            dofFocusMode = DofFocusMode.TRACK_SUBJECT,
            dofFocusDistanceMeters = 2.1f,
            dofTapFocusTarget = DofTapFocusTarget(
                distanceMeters = 2.1f,
                screenNormX = 0.42f,
                screenNormY = 0.45f,
                localId = 55L,
                trackSubject = true,
            ),
            dofRackFocus = RackFocusPullState(
                pointADistanceMeters = 2.1f,
                pointBDistanceMeters = 8.6f,
                pointAScreenNormX = 0.42f,
                pointAScreenNormY = 0.45f,
                pointBScreenNormX = 0.78f,
                pointBScreenNormY = 0.36f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DofTapFocusReticleOverlay(
                    cinematicLook = look,
                    tapFocusPickMode = true,
                    captureSlot = DofTapFocusCaptureSlot.ACTIVE,
                    liveFocusDistanceMeters = 2.1f,
                    onDoneTapFocus = { doneClicked = true },
                    onToggleTrackSubject = { trackingToggled = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("dof_tap_focus_prompt_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("dof_focus_reticle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("dof_rack_marker_b").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("dof_focus_reticle_track_chip").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("dof_tap_focus_done_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(trackingToggled)
        assertTrue(doneClicked)
        assertFalse(look.dofRackFocus.activePull != null)
    }

    @Test
    fun phototoolsDofControlsPreservesTrackSubjectAndCollectsLiveFlow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val liveDistanceFlow = MutableStateFlow(4.6f)
        var currentLook by mutableStateOf(
            CinematicLookSettings(
                dofEnabled = true,
                dofFocusMode = DofFocusMode.AUTO,
                dofFocusDistanceMeters = 2.5f,
            ),
        )
        val emitted = mutableListOf<CinematicLookSettings>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PhototoolsDofControls(
                        cinematicLook = currentLook,
                        liveDofFocusDistanceMeters = null,
                        liveDofFocusDistanceMetersFlow = liveDistanceFlow,
                        enabled = true,
                        onUpdateLook = { next ->
                            emitted += next
                            currentLook = next
                        },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_dof_mode_track_subject")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(DofFocusMode.TRACK_SUBJECT, emitted.last().dofFocusMode)
        assertEquals(4.6f, emitted.last().dofFocusDistanceMeters, 1e-4f)
        val _ = composeRule.onNodeWithTag("phototools_dof_mode_track_subject").assertIsSelected()

        liveDistanceFlow.value = 7.8f
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_dof_distance_readout")
            .assertTextEquals(app.getString(R.string.world_phototools_dof_distance_meters, 7.8f))

        val _ = composeRule.onNodeWithTag("phototools_dof_mode_locked")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(DofFocusMode.LOCKED, emitted.last().dofFocusMode)
        assertEquals(7.8f, emitted.last().dofFocusDistanceMeters, 1e-4f)
    }

    @Test
    fun phototoolsDofControlsTrackSubjectFallsBackAndClampsWhenLiveFlowIsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var liveDistance by mutableStateOf<Float?>(5.2f)
        var currentLook by mutableStateOf(
            CinematicLookSettings(
                dofEnabled = true,
                dofFocusMode = DofFocusMode.TRACK_SUBJECT,
                dofFocusDistanceMeters = 999f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PhototoolsDofControls(
                        cinematicLook = currentLook,
                        liveDofFocusDistanceMeters = liveDistance,
                        liveDofFocusDistanceMetersFlow = null,
                        enabled = true,
                        onUpdateLook = { currentLook = it },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_dof_distance_readout")
            .assertTextEquals(app.getString(R.string.world_phototools_dof_distance_meters, 5.2f))

        liveDistance = null
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_dof_distance_readout")
            .assertTextEquals(
                app.getString(
                    R.string.world_phototools_dof_distance_meters,
                    CinematicLook.MAX_DOF_FOCUS_DISTANCE_METERS,
                ),
            )

        currentLook = currentLook.copy(dofFocusDistanceMeters = 0.01f)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_dof_distance_readout")
            .assertTextEquals(
                app.getString(
                    R.string.world_phototools_dof_distance_meters,
                    CinematicLook.MIN_DOF_FOCUS_DISTANCE_METERS,
                ),
            )
    }

    @Test
    fun dofTapFocusReticleOverlayDifferentiatesTrackingAndNonTrackingChipLabels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var currentLook by mutableStateOf(
            CinematicLookSettings(
                dofEnabled = true,
                dofFocusMode = DofFocusMode.TRACK_SUBJECT,
                dofFocusDistanceMeters = 3.0f,
                dofTapFocusTarget = DofTapFocusTarget(
                    distanceMeters = 3.0f,
                    screenNormX = 0.5f,
                    screenNormY = 0.5f,
                    localId = 77L,
                    trackSubject = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DofTapFocusReticleOverlay(
                    cinematicLook = currentLook,
                    tapFocusPickMode = false,
                    captureSlot = DofTapFocusCaptureSlot.ACTIVE,
                    liveFocusDistanceMeters = 3.0f,
                    onDoneTapFocus = {},
                    onToggleTrackSubject = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("dof_focus_reticle_track_chip")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertTextEquals(app.getString(R.string.world_phototools_dof_track_subject))

        currentLook = currentLook.copy(
            dofFocusMode = DofFocusMode.LOCKED,
            dofTapFocusTarget = currentLook.dofTapFocusTarget?.copy(trackSubject = false),
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("dof_focus_reticle_track_chip")
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assertTextEquals(app.getString(R.string.world_phototools_dof_track_subject_cd))
    }

    @Test
    fun computeDofMarkerOffsetPxCentersWiderColumnsClampsEdgesAndHandlesSmallViewports() {
        // Center tap with a column wider than the 80px reticle centers the whole column on normX
        // while keeping the reticle canvas vertically centered on normY.
        val centered = computeDofMarkerOffsetPx(
            normX = 0.5f,
            normY = 0.5f,
            widthPx = 390f,
            heightPx = 844f,
            reticleSizePx = 80f,
            measuredWidthPx = 160,
            measuredHeightPx = 156,
        )
        assertEquals(IntOffset(x = 115, y = 382), centered)

        // First composition pass (measured dimensions 0) falls back to reticleSizePx.
        val firstPass = computeDofMarkerOffsetPx(
            normX = 0.5f,
            normY = 0.5f,
            widthPx = 390f,
            heightPx = 844f,
            reticleSizePx = 80f,
            measuredWidthPx = 0,
            measuredHeightPx = 0,
        )
        assertEquals(IntOffset(x = 155, y = 382), firstPass)

        // Top-left tap clamps to safe left/top insets.
        val topLeft = computeDofMarkerOffsetPx(
            normX = 0.01f,
            normY = 0.02f,
            widthPx = 390f,
            heightPx = 844f,
            reticleSizePx = 80f,
            measuredWidthPx = 160,
            measuredHeightPx = 156,
            safeInsetLeftPx = 24f,
            safeInsetTopPx = 48f,
            safeInsetRightPx = 16f,
            safeInsetBottomPx = 36f,
        )
        assertEquals(IntOffset(x = 24, y = 48), topLeft)

        // Bottom-right tap clamps so full measured column stays inside safe right/bottom insets.
        val bottomRight = computeDofMarkerOffsetPx(
            normX = 0.98f,
            normY = 0.95f,
            widthPx = 390f,
            heightPx = 844f,
            reticleSizePx = 80f,
            measuredWidthPx = 160,
            measuredHeightPx = 156,
            safeInsetLeftPx = 24f,
            safeInsetTopPx = 48f,
            safeInsetRightPx = 16f,
            safeInsetBottomPx = 36f,
        )
        assertEquals(IntOffset(x = 390 - 16 - 160, y = 844 - 36 - 156), bottomRight)

        // Narrow/short viewport where measured column exceeds safe span falls back to min inset without throwing.
        val cramped = computeDofMarkerOffsetPx(
            normX = 0.9f,
            normY = 0.9f,
            widthPx = 180f,
            heightPx = 160f,
            reticleSizePx = 80f,
            measuredWidthPx = 220,
            measuredHeightPx = 200,
            safeInsetLeftPx = 20f,
            safeInsetTopPx = 30f,
            safeInsetRightPx = 20f,
            safeInsetBottomPx = 30f,
        )
        assertEquals(IntOffset(x = 20, y = 30), cramped)
    }

    @Test
    fun shouldShowDofTapFocusReticleOverlayRespectsEveryModeAndCaptureGuard() {
        assertTrue(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = true,
                zenMode = false,
                capturingPhoto = false,
                capturing360 = false,
                isHidingCaptureOverlaysForSnapshot = false,
                hud2dEditLayoutMode = false,
                showSnapshotPreview = false,
            ),
        )
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.NONE,
                dofEnabled = true,
                zenMode = false,
                capturingPhoto = false,
                capturing360 = false,
                isHidingCaptureOverlaysForSnapshot = false,
                hud2dEditLayoutMode = false,
                showSnapshotPreview = false,
            ),
        )
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = false,
                zenMode = false,
                capturingPhoto = false,
                capturing360 = false,
                isHidingCaptureOverlaysForSnapshot = false,
                hud2dEditLayoutMode = false,
                showSnapshotPreview = false,
            ),
        )
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = true,
                zenMode = true,
                capturingPhoto = false,
                capturing360 = false,
                isHidingCaptureOverlaysForSnapshot = false,
                hud2dEditLayoutMode = false,
                showSnapshotPreview = false,
            ),
        )
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = true,
                zenMode = false,
                capturingPhoto = true,
                capturing360 = false,
                isHidingCaptureOverlaysForSnapshot = false,
                hud2dEditLayoutMode = false,
                showSnapshotPreview = false,
            ),
        )
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = true,
                zenMode = false,
                capturingPhoto = false,
                capturing360 = true,
                isHidingCaptureOverlaysForSnapshot = false,
                hud2dEditLayoutMode = false,
                showSnapshotPreview = false,
            ),
        )
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = true,
                zenMode = false,
                capturingPhoto = false,
                capturing360 = false,
                isHidingCaptureOverlaysForSnapshot = true,
                hud2dEditLayoutMode = false,
                showSnapshotPreview = false,
            ),
        )
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = true,
                zenMode = false,
                capturingPhoto = false,
                capturing360 = false,
                isHidingCaptureOverlaysForSnapshot = false,
                hud2dEditLayoutMode = true,
                showSnapshotPreview = false,
            ),
        )
        assertFalse(
            shouldShowDofTapFocusReticleOverlay(
                activeTool = ActiveWorldTool.PHOTOTOOLS,
                dofEnabled = true,
                zenMode = false,
                capturingPhoto = false,
                capturing360 = false,
                isHidingCaptureOverlaysForSnapshot = false,
                hud2dEditLayoutMode = false,
                showSnapshotPreview = true,
            ),
        )
    }

    @Test
    fun dofTapFocusReticleOverlayHasZeroHorizontalDriftOnCenterTaps() {
        val look = CinematicLookSettings(
            dofEnabled = true,
            dofFocusMode = DofFocusMode.LOCKED,
            dofFocusDistanceMeters = 12.4f,
            dofTapFocusTarget = DofTapFocusTarget(
                distanceMeters = 12.4f,
                screenNormX = 0.5f,
                screenNormY = 0.5f,
                localId = 88L,
                trackSubject = false,
            ),
            dofRackFocus = RackFocusPullState(
                pointADistanceMeters = 12.4f,
                pointBDistanceMeters = 24.8f,
                pointAScreenNormX = 0.5f,
                pointAScreenNormY = 0.5f,
                pointBScreenNormX = 0.5f,
                pointBScreenNormY = 0.25f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 390.dp, height = 844.dp)) {
                    DofTapFocusReticleOverlay(
                        cinematicLook = look,
                        tapFocusPickMode = false,
                        captureSlot = DofTapFocusCaptureSlot.ACTIVE,
                        liveFocusDistanceMeters = 12.4f,
                        onDoneTapFocus = {},
                        onToggleTrackSubject = {},
                        safeAreaInsets = WindowInsets(0, 0, 0, 0),
                        shellOverlayInsets = PaddingValues(0.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val primaryBounds = composeRule.onNodeWithTag("dof_focus_reticle").getUnclippedBoundsInRoot()
        val primaryCenterX = (primaryBounds.left.value + primaryBounds.right.value) * 0.5f
        assertEquals(
            "Primary reticle column must stay horizontally centered on 0.5 * 390dp without rightward drift",
            195f,
            primaryCenterX,
            1.5f,
        )

        val pointBBounds = composeRule.onNodeWithTag("dof_rack_marker_b").getUnclippedBoundsInRoot()
        val pointBCenterX = (pointBBounds.left.value + pointBBounds.right.value) * 0.5f
        assertEquals(
            "Point B marker column must stay horizontally centered on 0.5 * 390dp without rightward drift",
            195f,
            pointBCenterX,
            1.5f,
        )
    }

    @Test
    fun dofTapFocusReticleOverlayClampsEdgeMarkersAndBadgesAt1xAnd15xFontScale() {
        val look = CinematicLookSettings(
            dofEnabled = true,
            dofFocusMode = DofFocusMode.LOCKED,
            dofFocusDistanceMeters = 12.4f,
            dofTapFocusTarget = DofTapFocusTarget(
                distanceMeters = 12.4f,
                screenNormX = 0.98f,
                screenNormY = 0.92f,
                localId = 91L,
                trackSubject = false,
            ),
            dofRackFocus = RackFocusPullState(
                pointADistanceMeters = 12.4f,
                pointBDistanceMeters = 28.5f,
                pointAScreenNormX = 0.98f,
                pointAScreenNormY = 0.92f,
                pointBScreenNormX = 0.98f,
                pointBScreenNormY = 0.92f,
            ),
        )
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 390.dp, height = 844.dp)) {
                        DofTapFocusReticleOverlay(
                            cinematicLook = look,
                            tapFocusPickMode = false,
                            captureSlot = DofTapFocusCaptureSlot.ACTIVE,
                            liveFocusDistanceMeters = 12.4f,
                            onDoneTapFocus = {},
                            onToggleTrackSubject = {},
                            safeAreaInsets = WindowInsets(0, 0, 0, 0),
                            shellOverlayInsets = PaddingValues(0.dp),
                        )
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.5f)) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val reticleBounds = composeRule.onNodeWithTag("dof_focus_reticle").getUnclippedBoundsInRoot()
            val badgeBounds = composeRule.onNodeWithTag("dof_focus_reticle_badge").getUnclippedBoundsInRoot()
            val chipBounds = composeRule.onNodeWithTag("dof_focus_reticle_track_chip").getUnclippedBoundsInRoot()
            val pointBBounds = composeRule.onNodeWithTag("dof_rack_marker_b").getUnclippedBoundsInRoot()

            val _ = composeRule.onNodeWithTag("dof_focus_reticle_badge").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("dof_focus_reticle_track_chip").assertIsDisplayed()

            assertTrue("Reticle left >= 0 at fontScale=$scale", reticleBounds.left.value >= -0.5f)
            assertTrue("Reticle right <= 390dp at fontScale=$scale", reticleBounds.right.value <= 390.5f)
            assertTrue("Reticle bottom <= 844dp at fontScale=$scale", reticleBounds.bottom.value <= 844.5f)
            assertTrue("Badge right <= 390dp at fontScale=$scale", badgeBounds.right.value <= 390.5f)
            assertTrue("Badge bottom <= 844dp at fontScale=$scale", badgeBounds.bottom.value <= 844.5f)
            assertTrue("Track chip left >= 0 at fontScale=$scale", chipBounds.left.value >= -0.5f)
            assertTrue("Track chip right <= 390dp at fontScale=$scale", chipBounds.right.value <= 390.5f)
            assertTrue("Track chip bottom <= 844dp at fontScale=$scale", chipBounds.bottom.value <= 844.5f)
            assertTrue("Point B right <= 390dp at fontScale=$scale", pointBBounds.right.value <= 390.5f)
            assertTrue("Point B bottom <= 844dp at fontScale=$scale", pointBBounds.bottom.value <= 844.5f)
        }
    }

    @Test
    fun dofTapFocusReticleOverlayRespectsSafeAreaAndShellOverlayInsetsInLtrAndRtl() {
        val topLeftLook = CinematicLookSettings(
            dofEnabled = true,
            dofFocusMode = DofFocusMode.LOCKED,
            dofFocusDistanceMeters = 4.2f,
            dofTapFocusTarget = DofTapFocusTarget(
                distanceMeters = 4.2f,
                screenNormX = 0.01f,
                screenNormY = 0.01f,
                localId = 101L,
                trackSubject = false,
            ),
            dofRackFocus = RackFocusPullState(
                pointADistanceMeters = 4.2f,
                pointBDistanceMeters = 11.8f,
                pointAScreenNormX = 0.01f,
                pointAScreenNormY = 0.01f,
                pointBScreenNormX = 0.99f,
                pointBScreenNormY = 0.99f,
            ),
        )
        var layoutDir by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                        DofTapFocusReticleOverlay(
                            cinematicLook = topLeftLook,
                            tapFocusPickMode = false,
                            captureSlot = DofTapFocusCaptureSlot.ACTIVE,
                            liveFocusDistanceMeters = 4.2f,
                            onDoneTapFocus = {},
                            onToggleTrackSubject = {},
                            safeAreaInsets = WindowInsets(left = 24.dp, top = 48.dp, right = 16.dp, bottom = 36.dp),
                            shellOverlayInsets = PaddingValues(start = 0.dp, top = 64.dp, end = 0.dp, bottom = 84.dp),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val overlayBounds = composeRule.onNodeWithTag("dof_tap_focus_overlay").getUnclippedBoundsInRoot()
        assertEquals("Overlay must remain full-bleed left=0dp", 0f, overlayBounds.left.value, 1f)
        assertEquals("Overlay must remain full-bleed top=0dp", 0f, overlayBounds.top.value, 1f)
        assertEquals("Overlay must remain full-bleed width=400dp", 400f, overlayBounds.right.value, 1f)
        assertEquals("Overlay must remain full-bleed height=800dp", 800f, overlayBounds.bottom.value, 1f)

        // LTR: uncovered left uses safeAreaInsets (24dp); covered top uses shellOverlayInsets (64dp) without double-counting 48dp.
        val primaryLtr = composeRule.onNodeWithTag("dof_focus_reticle").getUnclippedBoundsInRoot()
        assertEquals(24f, primaryLtr.left.value, 1.5f)
        assertEquals(64f, primaryLtr.top.value, 1.5f)

        // LTR bottom-right Point B: uncovered right uses 16dp; covered bottom uses shellOverlayInsets (84dp).
        val pointBLtr = composeRule.onNodeWithTag("dof_rack_marker_b").getUnclippedBoundsInRoot()
        assertEquals(400f - 16f, pointBLtr.right.value, 1.5f)
        assertEquals(800f - 84f, pointBLtr.bottom.value, 1.5f)

        // RTL: screenNormX stays in physical screen space (AbsoluteAlignment.TopLeft + absoluteOffset).
        composeRule.runOnIdle { layoutDir = LayoutDirection.Rtl }
        composeRule.waitForIdle()

        val primaryRtl = composeRule.onNodeWithTag("dof_focus_reticle").getUnclippedBoundsInRoot()
        assertEquals(24f, primaryRtl.left.value, 1.5f)
        assertEquals(64f, primaryRtl.top.value, 1.5f)

        val pointBRtl = composeRule.onNodeWithTag("dof_rack_marker_b").getUnclippedBoundsInRoot()
        assertEquals(400f - 16f, pointBRtl.right.value, 1.5f)
        assertEquals(800f - 84f, pointBRtl.bottom.value, 1.5f)
    }
}
