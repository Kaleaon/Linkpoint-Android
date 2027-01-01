package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShadowDetailSettingsBlockComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val filamentStatus = RenderBackendStatus(
        requestedBackend = RenderEngineBackend.FILAMENT,
        activeBackend = RenderEngineBackend.FILAMENT,
        detectedGlesMajor = 3,
        detectedGlesMinor = 2,
    )

    @Test
    fun shadowScaleSliderShowsCapBadgeAndEffectivePixelsWhenClampedOn1080p() {
        val controlCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                ShadowDetailSettingsBlock(
                    backendCap = controlCap.backend,
                    controlCap = controlCap,
                    effectiveShadowDetail = 1,
                    shadowScale = 1.5f,
                    onSelectShadowDetail = {},
                    onShadowScaleChange = {},
                    viewportWidthPx = 1080,
                    viewportHeightPx = 1920,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_shadow_scale_slider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_shadow_scale_cap_badge")
            .assertIsDisplayed()
            .assertTextContains("1024px cap", substring = true)
        val _ = composeRule.onNodeWithText("1.50x (1024px)", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "Active 1024px shadow map (capped at 1024px for this shadow detail level)",
            substring = true,
        ).assertIsDisplayed()
    }

    @Test
    fun shadowScaleSliderHidesCapBadgeWhenUncapped() {
        val controlCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                ShadowDetailSettingsBlock(
                    backendCap = controlCap.backend,
                    controlCap = controlCap,
                    effectiveShadowDetail = 2,
                    shadowScale = 0.5f,
                    onSelectShadowDetail = {},
                    onShadowScaleChange = {},
                    viewportWidthPx = 1080,
                    viewportHeightPx = 1920,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_shadow_scale_slider").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_shadow_scale_cap_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("0.50x (976px)", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "Active 976px shadow map (up to 1536px ceiling)",
            substring = true,
        ).assertIsDisplayed()
    }

    @Test
    fun shadowScaleSliderFallsBackToCeilingLabelWhenViewportUnavailable() {
        val controlCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                ShadowDetailSettingsBlock(
                    backendCap = controlCap.backend,
                    controlCap = controlCap,
                    effectiveShadowDetail = 2,
                    shadowScale = 1.25f,
                    onSelectShadowDetail = {},
                    onShadowScaleChange = {},
                    viewportWidthPx = 0,
                    viewportHeightPx = 0,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_shadow_scale_slider").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_shadow_scale_cap_badge").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("max 1536px", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Shadow map ceiling: 1536px", substring = true).assertIsDisplayed()
    }

    @Test
    fun constrainedGles3EnablesSunMoonWithOneCascadeSummaryAndShadowScaleSlider() {
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val controlCap = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("")) {
                ShadowDetailSettingsBlock(
                    backendCap = controlCap.backend,
                    controlCap = controlCap,
                    effectiveShadowDetail = controlCap.effectiveShadowDetail(1),
                    shadowScale = 1.5f,
                    onSelectShadowDetail = {},
                    onShadowScaleChange = {},
                    viewportWidthPx = 1080,
                    viewportHeightPx = 1920,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("settings_shadow_detail_1").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("settings_shadow_detail_2").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithText(
            "Sun/Moon shadows are limited to 1 cascade on constrained devices to protect framerate",
            substring = true,
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_shadow_scale_slider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_shadow_scale_cap_badge")
            .assertIsDisplayed()
            .assertTextContains("1024px cap", substring = true)
    }
}
