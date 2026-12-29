package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.StudioLightGelSwatch
import app.linkpoint.core.scene.StudioLightPreset
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
    val composeRule = createComposeRule()

    @Test
    fun switchSlotsTapPresetsDragOrbitPadAndSelectColorGel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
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

        // Select Cyan gel swatch on the Rim light and verify RGB gel updates
        val _ = composeRule.onNodeWithTag("phototools_studio_gel_cyan")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val gelUpdatedRim = host.cinematicLook.value.studioLight.rim
        assertEquals(StudioLightGelSwatch.CYAN.r, gelUpdatedRim.gelR, 1e-3f)
        assertEquals(StudioLightGelSwatch.CYAN.g, gelUpdatedRim.gelG, 1e-3f)
        assertEquals(StudioLightGelSwatch.CYAN.b, gelUpdatedRim.gelB, 1e-3f)
        assertEquals(StudioLightGelSwatch.CYAN.blend, gelUpdatedRim.gelBlend, 1e-3f)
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
        val _ = composeRule.onNodeWithTag("phototools_studio_light_thermal_cap")
            .assertExists()
    }
}
