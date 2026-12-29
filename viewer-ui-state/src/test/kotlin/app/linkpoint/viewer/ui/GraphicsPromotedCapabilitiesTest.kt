package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphicsPromotedCapabilitiesTest {

    @Test
    fun glesDisablesAndBadgesFilamentOnlyPromotedControls() {
        val glesStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
            requestedFilamentApi = FilamentGraphicsApi.AUTO,
        )
        val cap = resolveGraphicsControlCapabilities(
            status = glesStatus,
            deviceTier = DeviceTier.HIGH_END,
        )

        assertTrue(cap.anisotropyEnabled)
        assertNull(cap.anisotropyBadgeKey)
        assertTrue(cap.terrainTriplanarEnabled)
        assertNull(cap.terrainTriplanarBadgeKey)
        assertFalse(cap.volumetricCloudsEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, cap.volumetricCloudsBadgeKey)
        assertFalse(cap.softShadowPcssEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, cap.softShadowPcssBadgeKey)
        assertNull(cap.effectsBudgetBadgeKey)
    }

    @Test
    fun filamentHighEndEnablesPromotedControlsAndCapsUnderThermalOrBatterySaver() {
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
            requestedFilamentApi = FilamentGraphicsApi.OPENGL_ES,
            activeFilamentApi = FilamentBackendApi.OPENGL_ES,
        )
        val uncapped = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertTrue(uncapped.anisotropyEnabled)
        assertTrue(uncapped.terrainTriplanarEnabled)
        assertTrue(uncapped.volumetricCloudsEnabled)
        assertTrue(uncapped.softShadowPcssEnabled)
        assertTrue(uncapped.isSoftShadowPcssEnabled(effectiveShadowDetail = 1))
        assertFalse(uncapped.isSoftShadowPcssEnabled(effectiveShadowDetail = 0))
        assertNull(uncapped.volumetricCloudsBadgeKey)
        assertNull(uncapped.softShadowPcssBadgeKey)

        val thermal = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            thermalProtectionActive = true,
        )
        assertFalse(thermal.anisotropyEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermal.anisotropyBadgeKey)
        assertFalse(thermal.terrainTriplanarEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermal.terrainTriplanarBadgeKey)
        assertFalse(thermal.volumetricCloudsEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermal.volumetricCloudsBadgeKey)
        assertFalse(thermal.softShadowPcssEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermal.softShadowPcssBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermal.effectsBudgetBadgeKey)
    }
}
