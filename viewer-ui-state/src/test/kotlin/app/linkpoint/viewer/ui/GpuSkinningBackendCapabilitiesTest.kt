package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GpuSkinningBackendCapabilitiesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun filamentHardwareGpuEnablesGpuSkinningWithFilamentCopyAndNoBadge() {
        val labels = RenderBackendLabels()
        val cap = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                activeFilamentApi = FilamentBackendApi.VULKAN,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                gpuSkinningSupported = true,
            ),
            labels = labels,
        )

        assertTrue(cap.gpuSkinningEnabled)
        assertNull(cap.gpuSkinningBadge)
        assertEquals(labels.gpuSkinningActiveSummaryFilament, cap.gpuSkinningActiveSummary)
        assertNull(cap.gpuSkinningUnsupportedSummary)
    }

    @Test
    fun filamentSoftwareGlesDisablesGpuSkinningWithCpuFallbackBadge() {
        val labels = RenderBackendLabels()
        val cap = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                gpuSkinningSupported = false,
            ),
            labels = labels,
        )

        assertFalse(cap.gpuSkinningEnabled)
        assertEquals(labels.gpuSkinningCpuFallbackBadge, cap.gpuSkinningBadge)
        assertEquals(labels.gpuSkinningActiveSummaryFilament, cap.gpuSkinningActiveSummary)
        assertEquals(labels.gpuSkinningUnsupportedDriver, cap.gpuSkinningUnsupportedSummary)
    }

    @Test
    fun openGlEs3SupportedEnablesGpuSkinningWithDistinctGlesCopy() {
        val labels = RenderBackendLabels()
        val cap = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                gpuSkinningSupported = true,
            ),
            labels = labels,
        )

        assertTrue(cap.gpuSkinningEnabled)
        assertNull(cap.gpuSkinningBadge)
        assertEquals(labels.gpuSkinningActiveSummaryGles, cap.gpuSkinningActiveSummary)
        assertTrue(cap.gpuSkinningActiveSummary != labels.gpuSkinningActiveSummaryFilament)
        assertNull(cap.gpuSkinningUnsupportedSummary)
    }

    @Test
    fun openGlEs3UnsupportedDriverDisablesGpuSkinningWithCpuFallbackBadge() {
        val labels = RenderBackendLabels()
        val cap = resolveRenderBackendCapabilities(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 0,
                gpuSkinningSupported = false,
            ),
            labels = labels,
        )

        assertFalse(cap.gpuSkinningEnabled)
        assertEquals(labels.gpuSkinningCpuFallbackBadge, cap.gpuSkinningBadge)
        assertEquals(labels.gpuSkinningActiveSummaryGles, cap.gpuSkinningActiveSummary)
        assertEquals(labels.gpuSkinningUnsupportedDriver, cap.gpuSkinningUnsupportedSummary)
    }

    @Test
    fun openGlEs2DisablesGpuSkinningWithEs3Badge() {
        val labels = RenderBackendLabels()
        for (rawSupported in listOf(false, true)) {
            val cap = resolveRenderBackendCapabilities(
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 2,
                    detectedGlesMinor = 0,
                    gpuSkinningSupported = rawSupported,
                ),
                labels = labels,
            )

            assertFalse(cap.gpuSkinningEnabled)
            assertEquals("ES 3.0+", cap.gpuSkinningBadge)
            assertEquals(labels.gpuSkinningActiveSummaryGles, cap.gpuSkinningActiveSummary)
            assertEquals(labels.gpuSkinningUnsupportedEs2, cap.gpuSkinningUnsupportedSummary)
        }
    }
}
