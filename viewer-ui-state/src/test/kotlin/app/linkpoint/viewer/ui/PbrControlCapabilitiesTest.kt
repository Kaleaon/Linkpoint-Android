package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import app.linkpoint.viewer.world.shared.BudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class PbrControlCapabilitiesTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    private val vulkan12Status = RenderBackendStatus(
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

    private val vulkan11Status = vulkan12Status.copy(
        vulkanCapability = vulkan12Status.vulkanCapability.copy(major = 1, minor = 1, patch = 2),
    )

    private val glesStatus = RenderBackendStatus(
        requestedBackend = RenderEngineBackend.OPENGL_ES,
        activeBackend = RenderEngineBackend.OPENGL_ES,
        activeFilamentApi = FilamentBackendApi.OPENGL_ES,
        detectedGlesMajor = 3,
        detectedGlesMinor = 2,
    )

    @Test
    fun constrainedTierDisablesWorldPbrOnVulkan12AndOpenGlEs() {
        for (status in listOf(vulkan12Status, glesStatus)) {
            val cap = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertFalse(cap.pbrAutoDisabledForVulkan)
            assertFalse(cap.pbrMaterialsControlEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, cap.pbrMaterialsBadgeKey)
            assertFalse(cap.effectivePbrMaterialsChecked(rawEnabled = true))
            assertFalse(cap.effectivePbrMaterialsChecked(rawEnabled = false))
            assertEquals(PbrMaterialsSummaryKey.CONSTRAINED_TIER, cap.pbrMaterialsSummaryKey(rawEnabled = true))
            assertEquals(PbrMaterialsSummaryKey.CONSTRAINED_TIER, cap.pbrMaterialsSummaryKey(rawEnabled = false))
        }
    }

    @Test
    fun vulkanBelow12TakesPrecedenceOverConstrainedTierForWorldAndAvatarPbr() {
        val cap = resolveGraphicsControlCapabilities(
            status = vulkan11Status,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = true,
            thermalProtectionActive = true,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertTrue(cap.pbrAutoDisabledForVulkan)
        assertFalse(cap.pbrMaterialsControlEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2, cap.pbrMaterialsBadgeKey)
        assertFalse(cap.effectivePbrMaterialsChecked(rawEnabled = true))
        assertEquals(PbrMaterialsSummaryKey.VULKAN_BELOW_1_2, cap.pbrMaterialsSummaryKey(rawEnabled = true))

        val avatarState = cap.resolveAvatarPbrControlState(
            requestedMode = AvatarPbrMaterialsMode.FULL,
            secondaryMapsClampedBySafetyCeiling = true,
            safetyCeilingActive = true,
        )
        assertFalse(avatarState.pbrControlEnabled)
        assertFalse(avatarState.isSecondaryMapsClamped)
        assertEquals(GraphicsCapabilityBadgeKey.VULKAN_BELOW_1_2, avatarState.badgeKey)
        assertEquals(AvatarPbrSummaryKey.VULKAN_BELOW_1_2, avatarState.summaryKey)
        assertFalse(avatarState.isModeEnabled(AvatarPbrMaterialsMode.MATCH_WORLD))
        assertFalse(avatarState.isModeEnabled(AvatarPbrMaterialsMode.FULL))
        assertFalse(avatarState.isModeEnabled(AvatarPbrMaterialsMode.BASE_COLOR_ONLY))
        assertTrue(avatarState.isModeEnabled(AvatarPbrMaterialsMode.OFF))
    }

    @Test
    fun constrainedTierDisablesNonOffAvatarPbrModesAndNeverReportsSecondaryMapsClamped() {
        val scenarios = listOf(
            resolveGraphicsControlCapabilities(
                status = vulkan12Status,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
            resolveGraphicsControlCapabilities(
                status = glesStatus,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = true,
            ),
            resolveGraphicsControlCapabilities(
                status = vulkan12Status,
                deviceTier = DeviceTier.CONSTRAINED,
                thermalProtectionActive = true,
            ),
            resolveGraphicsControlCapabilities(
                status = vulkan12Status,
                deviceTier = DeviceTier.CONSTRAINED,
                governorBudgetTier = BudgetTier.CONSERVE,
            ),
        )
        for (cap in scenarios) {
            for (requestedMode in AvatarPbrMaterialsMode.entries) {
                val state = cap.resolveAvatarPbrControlState(
                    requestedMode = requestedMode,
                    secondaryMapsClampedBySafetyCeiling = true,
                    safetyCeilingActive = true,
                )
                assertEquals(requestedMode, state.requestedMode)
                assertFalse(state.pbrControlEnabled)
                assertFalse(state.isSecondaryMapsClamped)
                assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, state.badgeKey)
                assertEquals(AvatarPbrSummaryKey.CONSTRAINED_TIER, state.summaryKey)
                assertFalse(state.isModeEnabled(AvatarPbrMaterialsMode.MATCH_WORLD))
                assertFalse(state.isModeEnabled(AvatarPbrMaterialsMode.FULL))
                assertFalse(state.isModeEnabled(AvatarPbrMaterialsMode.BASE_COLOR_ONLY))
                assertTrue(state.isModeEnabled(AvatarPbrMaterialsMode.OFF))
            }
        }
    }

    @Test
    fun standardAndHighEndTiersAllowWorldAndAvatarPbrAndReportSafetyCeilingClamp() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (status in listOf(vulkan12Status, glesStatus)) {
                val clearCap = resolveGraphicsControlCapabilities(
                    status = status,
                    deviceTier = tier,
                )
                assertTrue(clearCap.pbrMaterialsControlEnabled)
                assertNull(clearCap.pbrMaterialsBadgeKey)
                assertTrue(clearCap.effectivePbrMaterialsChecked(rawEnabled = true))
                assertFalse(clearCap.effectivePbrMaterialsChecked(rawEnabled = false))
                assertEquals(PbrMaterialsSummaryKey.ENABLED, clearCap.pbrMaterialsSummaryKey(rawEnabled = true))
                assertEquals(PbrMaterialsSummaryKey.DISABLED, clearCap.pbrMaterialsSummaryKey(rawEnabled = false))

                val clearAvatar = clearCap.resolveAvatarPbrControlState(
                    requestedMode = AvatarPbrMaterialsMode.FULL,
                    secondaryMapsClampedBySafetyCeiling = false,
                    safetyCeilingActive = false,
                )
                assertTrue(clearAvatar.pbrControlEnabled)
                assertFalse(clearAvatar.isSecondaryMapsClamped)
                assertNull(clearAvatar.badgeKey)
                assertEquals(AvatarPbrSummaryKey.AVAILABLE, clearAvatar.summaryKey)
                for (mode in AvatarPbrMaterialsMode.entries) {
                    assertTrue(clearAvatar.isModeEnabled(mode))
                }

                val conserveCap = resolveGraphicsControlCapabilities(
                    status = status,
                    deviceTier = tier,
                    governorBudgetTier = BudgetTier.CONSERVE,
                )
                val clampedAvatar = conserveCap.resolveAvatarPbrControlState(
                    requestedMode = AvatarPbrMaterialsMode.FULL,
                    secondaryMapsClampedBySafetyCeiling = true,
                    safetyCeilingActive = true,
                )
                assertTrue(clampedAvatar.pbrControlEnabled)
                assertTrue(clampedAvatar.isSecondaryMapsClamped)
                assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, clampedAvatar.badgeKey)
                assertEquals(AvatarPbrSummaryKey.SAFETY_CEILING, clampedAvatar.summaryKey)
                for (mode in AvatarPbrMaterialsMode.entries) {
                    assertTrue(clampedAvatar.isModeEnabled(mode))
                }
            }
        }
    }
}
