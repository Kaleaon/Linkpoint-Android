package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhototoolsDofAutofocusComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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

        // Rack Focus Pull card exposes Set A, Set B, Easing cycle, Duration slider, and Pull A -> B button.
        val _ = composeRule.onNodeWithTag("phototools_dof_rack_card").performScrollTo().assertIsDisplayed()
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
}
