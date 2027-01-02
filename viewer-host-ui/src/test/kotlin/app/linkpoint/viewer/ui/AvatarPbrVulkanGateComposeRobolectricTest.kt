package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import app.linkpoint.viewer.world.shared.BudgetTier
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AvatarPbrVulkanGateComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun vulkanBelow12ShowsBadgeUpdatedSummaryDisablesPbrChipsAndPreservesSavedSelection() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(360.dp)) {
                    AvatarQualityBudgetControls(
                        avatarLodFactor = 1.0f,
                        onAvatarLodFactorChange = {},
                        avatarPbrMaterialsMode = AvatarPbrMaterialsMode.BASE_COLOR_ONLY,
                        onAvatarPbrMaterialsModeChange = {},
                        avatarDrawDistanceMeters = 64f,
                        onAvatarDrawDistanceMetersChange = {},
                        maxAttachmentsPerAvatar = 20,
                        onMaxAttachmentsPerAvatarChange = {},
                        safetyCeilingActive = false,
                        pbrAutoDisabledForVulkan = true,
                        pbrMaterialsBadgeKey = GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2,
                        testTagPrefix = "vk_gate",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("vk_gate_avatar_pbr_mode_vulkan_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("Vulkan < 1.2", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            "Auto-disabled on Vulkan drivers below 1.2 — avatar attachments use legacy Blinn-Phong materials.",
            useUnmergedTree = true,
        ).assertIsDisplayed()

        composeRule.onNodeWithTag("vk_gate_avatar_pbr_mode_match_world", useUnmergedTree = true)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("vk_gate_avatar_pbr_mode_full", useUnmergedTree = true)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("vk_gate_avatar_pbr_mode_base_color_only", useUnmergedTree = true)
            .assertIsNotEnabled()
            .assertIsSelected()
        composeRule.onNodeWithTag("vk_gate_avatar_pbr_mode_off", useUnmergedTree = true)
            .assertIsEnabled()
    }

    @Test
    fun whenVulkanGateIsInactiveBadgeIsHiddenAndAllPbrModeChipsAreEnabled() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(360.dp)) {
                    AvatarQualityBudgetControls(
                        avatarLodFactor = 1.0f,
                        onAvatarLodFactorChange = {},
                        avatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
                        onAvatarPbrMaterialsModeChange = {},
                        avatarDrawDistanceMeters = 64f,
                        onAvatarDrawDistanceMetersChange = {},
                        maxAttachmentsPerAvatar = 20,
                        onMaxAttachmentsPerAvatarChange = {},
                        safetyCeilingActive = false,
                        pbrAutoDisabledForVulkan = false,
                        pbrMaterialsBadgeKey = null,
                        testTagPrefix = "vk_clear",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("vk_clear_avatar_pbr_mode_vulkan_badge", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("vk_clear_avatar_pbr_mode_match_world", useUnmergedTree = true)
            .assertIsEnabled()
        composeRule.onNodeWithTag("vk_clear_avatar_pbr_mode_full", useUnmergedTree = true)
            .assertIsEnabled()
            .assertIsSelected()
        composeRule.onNodeWithTag("vk_clear_avatar_pbr_mode_base_color_only", useUnmergedTree = true)
            .assertIsEnabled()
        composeRule.onNodeWithTag("vk_clear_avatar_pbr_mode_off", useUnmergedTree = true)
            .assertIsEnabled()
    }

    @Test
    fun constrainedTierShowsBadgeUpdatedSummaryDisablesNonOffChipsPreservesSelectionAndOmitsBaseColorReadout() {
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            activeFilamentApi = FilamentBackendApi.VULKAN,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
            vulkanCapability = VulkanCapabilityInfo(
                supported = true,
                major = 1,
                minor = 2,
                patch = 0,
                hardwareLevel = 1,
                sdkInt = 33,
            ),
        )
        val controlCap = resolveGraphicsControlCapabilities(
            status = status,
            deviceTier = DeviceTier.CONSTRAINED,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        val avatarPbrState = controlCap.resolveAvatarPbrControlState(
            requestedMode = AvatarPbrMaterialsMode.FULL,
            secondaryMapsClampedBySafetyCeiling = true,
            safetyCeilingActive = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(360.dp)) {
                    AvatarQualityBudgetControls(
                        avatarLodFactor = 1.0f,
                        onAvatarLodFactorChange = {},
                        avatarPbrMaterialsMode = AvatarPbrMaterialsMode.FULL,
                        onAvatarPbrMaterialsModeChange = {},
                        avatarDrawDistanceMeters = 64f,
                        onAvatarDrawDistanceMetersChange = {},
                        maxAttachmentsPerAvatar = 20,
                        onMaxAttachmentsPerAvatarChange = {},
                        safetyCeilingActive = true,
                        governorBadgeLabel = "Governor: Conserve",
                        avatarPbrControlState = avatarPbrState,
                        testTagPrefix = "constrained_gate",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("constrained_gate_avatar_pbr_mode_vulkan_badge", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("constrained_gate_avatar_pbr_mode_governor_badge", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("constrained_gate_avatar_pbr_mode_effective_value", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText("Constrained tier", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            "Disabled on constrained devices — avatar attachments use legacy Blinn-Phong materials.",
            useUnmergedTree = true,
        ).assertIsDisplayed()

        composeRule.onNodeWithTag("constrained_gate_avatar_pbr_mode_match_world", useUnmergedTree = true)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("constrained_gate_avatar_pbr_mode_full", useUnmergedTree = true)
            .assertIsNotEnabled()
            .assertIsSelected()
        composeRule.onNodeWithTag("constrained_gate_avatar_pbr_mode_base_color_only", useUnmergedTree = true)
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("constrained_gate_avatar_pbr_mode_off", useUnmergedTree = true)
            .assertIsEnabled()
    }
}
