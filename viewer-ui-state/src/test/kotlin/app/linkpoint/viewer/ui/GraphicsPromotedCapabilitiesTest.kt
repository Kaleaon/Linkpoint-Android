package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    @Test
    fun softShadowPcssBadgeKeyReturnsHighEndTierOnStandardAndConstrainedTierOnConstrained() {
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
            requestedFilamentApi = FilamentGraphicsApi.OPENGL_ES,
            activeFilamentApi = FilamentBackendApi.OPENGL_ES,
        )

        val standard = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse(standard.softShadowPcssEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.HIGH_END_TIER, standard.softShadowPcssBadgeKey)

        val constrained = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertFalse(constrained.softShadowPcssEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrained.softShadowPcssBadgeKey)

        val highEnd = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertTrue(highEnd.softShadowPcssEnabled)
        assertNull(highEnd.softShadowPcssBadgeKey)
    }

    @Test
    fun dynamicSkyIblGatingFollowsOpenGlEs3AndUnlocksSsr() {
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles3Backend = resolveRenderBackendCapabilities(gles3Status)
        assertTrue(gles3Backend.dynamicSkyIblEnabled)
        assertNull(gles3Backend.dynamicSkyIblBadge)
        assertNull(gles3Backend.dynamicSkyIblUnsupportedSummary)
        assertEquals(
            "OpenGL ES active · FXAA and 4x MSAA are available; TAA requires Filament PBR",
            gles3Backend.phototoolsGlesNotice,
        )

        val gles3Controls = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
        )
        assertTrue(gles3Controls.isSsrEnabled(dynamicSkyIbl = true))
        assertEquals(
            SsrSummaryKey.ENABLED,
            gles3Controls.ssrSummaryKey(rawSsrEnabled = true, dynamicSkyIbl = true),
        )
        assertFalse(gles3Controls.isSsrEnabled(dynamicSkyIbl = false))
        assertEquals(
            SsrSummaryKey.NEEDS_IBL,
            gles3Controls.ssrSummaryKey(rawSsrEnabled = true, dynamicSkyIbl = false),
        )

        val gles2Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )
        val gles2Backend = resolveRenderBackendCapabilities(gles2Status)
        assertFalse(gles2Backend.dynamicSkyIblEnabled)
        assertEquals("ES 3.0+", gles2Backend.dynamicSkyIblBadge)
        assertNotNull(gles2Backend.dynamicSkyIblUnsupportedSummary)
        assertEquals(
            "Dynamic sky image-based lighting (IBL) requires OpenGL ES 3.0+ (unavailable on OpenGL ES 2.0)",
            gles2Backend.dynamicSkyIblUnsupportedSummary,
        )
        assertEquals(
            "OpenGL ES 2.0 active · Dynamic resolution, spot projectors, Sky IBL, FXAA, and post-FX require ES 3.0+; TAA requires Filament PBR",
            gles2Backend.phototoolsGlesNotice,
        )
    }
}
