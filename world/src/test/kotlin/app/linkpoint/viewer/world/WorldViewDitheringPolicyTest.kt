package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldViewDitheringPolicyTest {
    private val normalGrading = WorldRenderOptimization.resolveColorGradingOutputProfile(
        phototoolsGradingActive = true,
        displayWideColorGamut = false,
        deviceTier = DeviceTier.HIGH_END,
    )

    @Test
    fun sharedPowerCapOverridesTemporalGradingDuringOverloadAndConserve() {
        assertTrue(normalGrading.temporalDitheringEnabled)
        for (power in listOf(
            FilamentPowerLoadPolicy(gpuOverloaded = true),
            FilamentPowerLoadPolicy(conserveMode = true),
        )) {
            val shared = FilamentRenderPolicy.resolveViewBufferAndDithering(
                deviceTier = DeviceTier.HIGH_END,
                reducedQuality = !power.allowHighViewQuality,
            )
            assertEquals(FilamentDithering.NONE, shared.dithering)
            assertEquals(
                FilamentDithering.NONE,
                WorldRenderOptimization.resolveViewDithering(
                    viewQualityDithering = FilamentDithering.TEMPORAL,
                    colorGradingTemporalDitheringEnabled = normalGrading.temporalDitheringEnabled,
                    sharedViewDithering = shared.dithering,
                ),
            )
        }
    }

    @Test
    fun softwarePolicyDisablesTemporalGradingEvenWithoutThrottling() {
        val shared = FilamentRenderPolicy.resolveViewBufferAndDithering(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = false,
        )
        assertEquals(FilamentDithering.NONE, shared.dithering)
        assertEquals(
            FilamentDithering.NONE,
            WorldRenderOptimization.resolveViewDithering(
                viewQualityDithering = FilamentDithering.TEMPORAL,
                colorGradingTemporalDitheringEnabled = normalGrading.temporalDitheringEnabled,
                sharedViewDithering = shared.dithering,
            ),
        )
    }

    @Test
    fun normalHardwareRestoresDitheringOnlyWhenGradingViewAndCapturePermit() {
        val shared = FilamentRenderPolicy.resolveViewBufferAndDithering(deviceTier = DeviceTier.HIGH_END)
        assertEquals(FilamentDithering.TEMPORAL, shared.dithering)
        for (gradeEnabled in listOf(false, true)) {
            for (requested in FilamentDithering.entries) {
                for (capturing in listOf(false, true)) {
                    val expectTemporal = gradeEnabled && requested == FilamentDithering.TEMPORAL && !capturing
                    assertEquals(
                        if (expectTemporal) FilamentDithering.TEMPORAL else FilamentDithering.NONE,
                        WorldRenderOptimization.resolveViewDithering(
                            viewQualityDithering = requested,
                            colorGradingTemporalDitheringEnabled = gradeEnabled,
                            cubemapCaptureActive = capturing,
                            sharedViewDithering = shared.dithering,
                        ),
                    )
                }
            }
        }
    }
}
