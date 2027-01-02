package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.StudioLightGelSwatch
import app.linkpoint.core.scene.StudioLightPreset
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests for the 3-point Studio Light rig in [PhototoolsLookTab]:
 * portrait presets, Key/Fill/Rim slot tabs, 2D touch-drag orbit pad, RGB color gel swatches,
 * and thermal protection notice.
 */
@RunWith(RobolectricTestRunner::class)
class PhototoolsStudioLightComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun switchSlotsTapPresetsDragOrbitPadAndSelectColorGel() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        host.auroraWeather.updateCinematicLook(
            CinematicLookSettings.DEFAULT.copy(
                studioLight = StudioLightState.fromPreset(StudioLightPreset.REMBRANDT, enabled = true),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                )
            }
        }

        // Open Look tab and expand Studio Portrait accordion
        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_look_studio").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Tap each built-in portrait preset and verify the state updates
        for (preset in StudioLightPreset.entries) {
            val _ = composeRule.onNodeWithTag("phototools_studio_preset_${preset.id}")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val rig = host.cinematicLook.value.studioLight
            assertEquals(preset.id, rig.activePresetId)
            assertTrue(rig.enabled)
        }

        // Select Neon Rim preset then switch between Key, Fill, and Rim tabs (all >= 48.dp)
        val _ = composeRule.onNodeWithTag("phototools_studio_preset_neon_rim").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_studio_slot_key")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("phototools_studio_slot_fill")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("phototools_studio_slot_rim")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Verify Rim readout initially shows Neon Rim azimuth (-135°) and elevation (32°)
        val _ = composeRule.onNodeWithTag("phototools_studio_orbit_readout")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("-135", substring = true)

        // Drag on the 2D orbit pad to reposition the Rim light
        val beforeAz = host.cinematicLook.value.studioLight.rim.azimuthDegrees
        val beforeEl = host.cinematicLook.value.studioLight.rim.elevationDegrees
        val _ = composeRule.onNodeWithTag("phototools_studio_orbit_pad")
            .performScrollTo()
            .performTouchInput {
                swipe(
                    start = Offset(width * 0.25f, height * 0.25f),
                    end = Offset(width * 0.85f, height * 0.75f),
                    durationMillis = 120,
                )
            }
        composeRule.waitForIdle()
        val afterRim = host.cinematicLook.value.studioLight.rim
        assertNotEquals(beforeAz, afterRim.azimuthDegrees)
        assertNotEquals(beforeEl, afterRim.elevationDegrees)

        // Color Gel accordion starts collapsed by default; expand to select Cyan gel swatch on the Rim light
        composeRule.onNodeWithTag("phototools_studio_gel_cyan").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("phototools_studio_gel_accordion")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_studio_gel_cyan")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val gelUpdatedRim = host.cinematicLook.value.studioLight.rim
        assertEquals(StudioLightGelSwatch.CYAN.r, gelUpdatedRim.gelR, 1e-3f)
        assertEquals(StudioLightGelSwatch.CYAN.g, gelUpdatedRim.gelG, 1e-3f)
        assertEquals(StudioLightGelSwatch.CYAN.b, gelUpdatedRim.gelB, 1e-3f)
        assertEquals(StudioLightGelSwatch.CYAN.blend, gelUpdatedRim.gelBlend, 1e-3f)
        // Active-override badge appears once gel blend > 0
        val _ = composeRule.onNodeWithTag("phototools_studio_gel_accordion_override_badge", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun thermalCapNoticeDisplaysWhenStudioLightEnabledAndThrottled() {
        val state = StudioLightState.fromPreset(StudioLightPreset.REMBRANDT, enabled = true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsStudioLightRigSection(
                    studioLight = state,
                    thermalCapActive = true,
                    onStudioLightChange = {},
                )
            }
        }
        // Slot tuning accordion starts collapsed with an active-override badge when thermally capped
        composeRule.onNodeWithTag("phototools_studio_light_thermal_cap").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("phototools_studio_slot_tuning_accordion_override_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_studio_slot_tuning_accordion").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_studio_light_thermal_cap")
            .assertExists()
    }

    @Test
    fun presetsAndGelSwatchesStayWithin320dpBounds() {
        val state = StudioLightState.fromPreset(StudioLightPreset.REMBRANDT, enabled = true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(
                    modifier = Modifier
                        .width(320.dp)
                        .verticalScroll(rememberScrollState())
                        .testTag("studio_rig_320dp_container"),
                ) {
                    PhototoolsStudioLightRigSection(
                        studioLight = state,
                        thermalCapActive = false,
                        onStudioLightChange = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val containerBounds = composeRule
            .onNodeWithTag("studio_rig_320dp_container")
            .fetchSemanticsNode()
            .boundsInRoot

        val _ = composeRule.onNodeWithTag("phototools_studio_presets_row").assertExists()
        for (preset in StudioLightPreset.entries) {
            val node = composeRule
                .onNodeWithTag("phototools_studio_preset_${preset.id}")
                .performScrollTo()
                .assertIsDisplayed()
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Preset ${preset.id} left (${bounds.left}) should be >= container left (${containerBounds.left})",
                bounds.left >= containerBounds.left - 1f,
            )
            assertTrue(
                "Preset ${preset.id} right (${bounds.right}) should be <= container right (${containerBounds.right})",
                bounds.right <= containerBounds.right + 1f,
            )
        }

        val _ = composeRule.onNodeWithTag("phototools_studio_gel_accordion")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_studio_gel_swatches").assertExists()
        for (swatch in StudioLightGelSwatch.entries) {
            val node = composeRule
                .onNodeWithTag("phototools_studio_gel_${swatch.id}")
                .performScrollTo()
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Gel swatch ${swatch.id} left (${bounds.left}) should be >= container left (${containerBounds.left})",
                bounds.left >= containerBounds.left - 1f,
            )
            assertTrue(
                "Gel swatch ${swatch.id} right (${bounds.right}) should be <= container right (${containerBounds.right})",
                bounds.right <= containerBounds.right + 1f,
            )
        }
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun orbitPadSupportsDpadCaptureSteppingAndTalkBackCustomActions() {
        val initial = StudioLightState.fromPreset(StudioLightPreset.REMBRANDT, enabled = true)
        var rigState by mutableStateOf(
            initial.copy(
                key = initial.key.copy(enabled = false),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PhototoolsStudioLightRigSection(
                        studioLight = rigState,
                        thermalCapActive = false,
                        onStudioLightChange = { rigState = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val pad = composeRule.onNodeWithTag("phototools_studio_orbit_pad")
        val _ = pad.performScrollTo().requestFocus()
        composeRule.waitForIdle()
        val _ = pad.assertIsFocused()
        val _ = pad.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))

        // Enter capture with DirectionCenter
        val _ = pad.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = pad.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))
        val _ = pad.assert(
            SemanticsMatcher("orbit pad stateDescription includes readout and capture state") { node ->
                val stateDesc = node.config.getOrNull(SemanticsProperties.StateDescription)
                stateDesc != null && stateDesc.contains("45") && stateDesc.contains("32")
            },
        )

        // Step azimuth right and elevation up — also enables the previously disabled Key slot
        val startAz = rigState.key.azimuthDegrees
        val startEl = rigState.key.elevationDegrees
        val _ = pad.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        assertTrue("D-pad stepping should enable a disabled light slot", rigState.key.enabled)
        assertTrue("DirectionRight should increase azimuth", rigState.key.azimuthDegrees > startAz)

        val azAfterRight = rigState.key.azimuthDegrees
        val _ = pad.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        assertTrue("DirectionUp should increase elevation", rigState.key.elevationDegrees > startEl)

        val elAfterUp = rigState.key.elevationDegrees
        val _ = pad.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        assertTrue("DirectionLeft should decrease azimuth", rigState.key.azimuthDegrees < azAfterRight)

        val _ = pad.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        assertTrue("DirectionDown should decrease elevation", rigState.key.elevationDegrees < elAfterUp)

        // Exit capture with Back while retaining focus on the orbit pad
        val _ = pad.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = pad.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = pad.assertIsFocused()

        // Verify TalkBack customActions step azimuth and elevation without touch drag
        val actions = pad.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)
        assertNotNull("Orbit pad should expose TalkBack customActions", actions)
        assertEquals(4, actions!!.size)
        val azBeforeAction = rigState.key.azimuthDegrees
        val elBeforeAction = rigState.key.elevationDegrees
        val orbitRight = actions.first { it.label.contains("Right", ignoreCase = true) }
        val orbitUp = actions.first { it.label.contains("Up", ignoreCase = true) }
        composeRule.runOnUiThread {
            assertTrue(orbitRight.action())
        }
        composeRule.waitForIdle()
        assertTrue("TalkBack Orbit Right should increase azimuth", rigState.key.azimuthDegrees > azBeforeAction)
        composeRule.runOnUiThread {
            assertTrue(orbitUp.action())
        }
        composeRule.waitForIdle()
        assertTrue("TalkBack Orbit Up should increase elevation", rigState.key.elevationDegrees > elBeforeAction)
    }
}
