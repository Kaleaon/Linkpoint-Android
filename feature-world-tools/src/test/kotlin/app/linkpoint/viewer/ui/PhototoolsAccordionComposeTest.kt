package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.SsaoQuality
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhototoolsAccordionComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allFourTabsStartWithSecondaryAccordionsCollapsedAnd48DpHeaders() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        host.auroraWeather.updateCinematicLook(CinematicLookSettings.DEFAULT)
        host.auroraWeather.setWeatherPreset(WeatherPreset.CLEAR)
        var captureMode by mutableStateOf(PhototoolsCaptureMode.PHOTO)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                    captureMode = captureMode,
                    onSelectCaptureMode = { captureMode = it },
                )
            }
        }

        // CAPTURE tab (PHOTO mode): Format & Resolution and Composition Guides start collapsed.
        for (tag in listOf(
            "phototools_accordion_capture_format",
            "phototools_accordion_capture_guides",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        }
        composeRule.onNodeWithTag("phototools_res_native").assertDoesNotExist()
        composeRule.onNodeWithTag("phototools_guide_rule_of_thirds").assertDoesNotExist()

        // CAPTURE tab (VIDEO mode): Video & Replay accordion starts collapsed.
        val _ = composeRule.onNodeWithTag("phototools_mode_video").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_capture_video")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        composeRule.onNodeWithTag("phototools_video_res_720p").assertDoesNotExist()

        // ENVIRONMENT tab: Atmosphere & Aurora and Dynamic Weather start collapsed.
        val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
        composeRule.waitForIdle()
        for (tag in listOf(
            "phototools_accordion_env_atmosphere",
            "phototools_accordion_env_weather",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        }
        composeRule.onNodeWithTag("phototools_weather_clear").assertDoesNotExist()

        // LOOK tab: 5 secondary groups start collapsed while Look Filter chips stay visible.
        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_look_neutral").performScrollTo().assertIsDisplayed()
        for (tag in listOf(
            "phototools_accordion_look_grading",
            "phototools_accordion_look_dof",
            "phototools_accordion_look_vignette",
            "phototools_accordion_look_studio",
            "phototools_accordion_look_quality",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        }
        composeRule.onNodeWithTag("phototools_dof_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("phototools_ssr_switch").assertDoesNotExist()

        // CAMERA tab: Saved Camera Presets and Camera Rail start collapsed while FOV/Roll stay visible.
        val _ = composeRule.onNodeWithTag("phototools_tab_camera").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_fov_slider").performScrollTo().assertIsDisplayed()
        for (tag in listOf(
            "phototools_accordion_camera_presets",
            "phototools_accordion_camera_rail",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        }
        composeRule.onNodeWithTag("phototools_camera_preset_name_input").assertDoesNotExist()
        composeRule.onNodeWithTag("phototools_camera_rail_section").assertDoesNotExist()
    }

    @Test
    fun collapsedAccordionsShowActiveOverrideBadgeAndPersistExpansionAcrossTabSwitches() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        host.auroraWeather.updateCinematicLook(
            CinematicLookSettings.DEFAULT.copy(dofEnabled = true),
        )
        host.auroraWeather.setWeatherPreset(WeatherPreset.THUNDERSTORM)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                )
            }
        }

        // Expand Format & Resolution on CAPTURE tab.
        val _ = composeRule.onNodeWithTag("phototools_accordion_capture_format")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_capture_format")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        val _ = composeRule.onNodeWithTag("phototools_res_native").performScrollTo().assertExists()

        // Switch to ENVIRONMENT tab: Dynamic Weather is collapsed with an Active override badge.
        val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_active_env_weather", useUnmergedTree = true)
            .assertExists()

        // Switch to LOOK tab: Depth of Field is collapsed with an Active override badge.
        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_active_look_dof", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("phototools_accordion_active_look_vignette", useUnmergedTree = true)
            .assertDoesNotExist()

        // Switch back to CAPTURE tab: Format & Resolution remains expanded across tab switches.
        val _ = composeRule.onNodeWithTag("phototools_tab_capture").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_capture_format")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        val _ = composeRule.onNodeWithTag("phototools_res_native").performScrollTo().assertExists()
    }

    @Test
    fun lookQualityOverridesExposeDrawDistanceAndLodSlidersWithResetAndActiveBadge() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        host.setDrawDistanceMeters(RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS)
        host.setLodFactor(RenderSettingBounds.DEFAULT_LOD_FACTOR)
        host.setAntiAliasingMode(AntiAliasingMode.DEFAULT)
        host.setSsaoQuality(SsaoQuality.DEFAULT)
        host.setSsrEnabled(false)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = CameraRig(),
                    )
                }
            }

            // Switch to LOOK tab and verify Quality Overrides starts collapsed with no active override badge.
            val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("phototools_accordion_active_look_quality", useUnmergedTree = true)
                .assertDoesNotExist()
            composeRule.onNodeWithTag("phototools_draw_distance_slider").assertDoesNotExist()
            composeRule.onNodeWithTag("phototools_lod_factor_slider").assertDoesNotExist()

            // Expand Quality Overrides and verify both sliders and Reset chips render.
            val _ = composeRule.onNodeWithTag("phototools_accordion_look_quality")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("phototools_draw_distance_slider").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_draw_distance_reset").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_lod_factor_slider").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_lod_factor_reset").performScrollTo().assertIsDisplayed()

            // Update Draw Distance via slider and verify host state + active badge.
            val _ = composeRule.onNodeWithTag("phototools_draw_distance_slider")
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
                    val _ = setProgress(256f)
                }
            composeRule.waitForIdle()
            assertEquals(256f, host.drawDistanceMeters.value, 0.01f)
            val _ = composeRule.onNodeWithTag("phototools_accordion_active_look_quality", useUnmergedTree = true)
                .assertExists()

            // Tap Draw Distance Reset chip and verify default restoration clears the active badge.
            val _ = composeRule.onNodeWithTag("phototools_draw_distance_reset")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS, host.drawDistanceMeters.value, 0.01f)
            composeRule.onNodeWithTag("phototools_accordion_active_look_quality", useUnmergedTree = true)
                .assertDoesNotExist()

            // Update Mesh LOD Factor via slider and verify host state + active badge.
            val _ = composeRule.onNodeWithTag("phototools_lod_factor_slider")
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
                    val _ = setProgress(2.5f)
                }
            composeRule.waitForIdle()
            assertEquals(2.5f, host.lodFactor.value, 0.01f)
            val _ = composeRule.onNodeWithTag("phototools_accordion_active_look_quality", useUnmergedTree = true)
                .assertExists()

            // Tap Mesh LOD Factor Reset chip and verify default restoration clears the active badge.
            val _ = composeRule.onNodeWithTag("phototools_lod_factor_reset")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(RenderSettingBounds.DEFAULT_LOD_FACTOR, host.lodFactor.value, 0.01f)
            composeRule.onNodeWithTag("phototools_accordion_active_look_quality", useUnmergedTree = true)
                .assertDoesNotExist()
        } finally {
            host.setDrawDistanceMeters(RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS)
            host.setLodFactor(RenderSettingBounds.DEFAULT_LOD_FACTOR)
            host.setAntiAliasingMode(AntiAliasingMode.DEFAULT)
            host.setSsaoQuality(SsaoQuality.DEFAULT)
            host.setSsrEnabled(false)
        }
    }
}
