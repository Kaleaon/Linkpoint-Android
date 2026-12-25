package app.linkpoint.core

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookCodec
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.LiveSplitWipeFallbackReason
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.ToneMapperCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.tan

class CinematicLookComparisonTest {

    @Test
    fun clampSplitRatioEnforcesSafeBoundsAndHandlesNonFiniteInputs() {
        assertEquals(CinematicLook.MIN_SPLIT_WIPE_RATIO, CinematicLook.clampSplitRatio(0f), 1e-6f)
        assertEquals(CinematicLook.MIN_SPLIT_WIPE_RATIO, CinematicLook.clampSplitRatio(-0.5f), 1e-6f)
        assertEquals(CinematicLook.MAX_SPLIT_WIPE_RATIO, CinematicLook.clampSplitRatio(1f), 1e-6f)
        assertEquals(CinematicLook.MAX_SPLIT_WIPE_RATIO, CinematicLook.clampSplitRatio(2.5f), 1e-6f)
        assertEquals(0.42f, CinematicLook.clampSplitRatio(0.42f), 1e-6f)
        assertEquals(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO, CinematicLook.clampSplitRatio(Float.NaN), 1e-6f)
        assertEquals(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO, CinematicLook.clampSplitRatio(Float.POSITIVE_INFINITY), 1e-6f)
        assertEquals(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO, CinematicLook.clampSplitRatio(Float.NEGATIVE_INFINITY), 1e-6f)
    }

    @Test
    fun comparisonStateSanitizedClampsRatioSanitizesReferenceAndDropsOrphanLabel() {
        val raw = CinematicLookComparisonState(
            bypassActive = true,
            splitWipeEnabled = true,
            splitRatio = 1.4f,
            referenceLook = CinematicLookSettings(exposureEv = 99f, contrast = -3f),
            referenceLabel = "  Golden Reference  ",
        ).sanitized()
        assertEquals(CinematicLook.MAX_SPLIT_WIPE_RATIO, raw.splitRatio, 1e-6f)
        val ref = requireNotNull(raw.referenceLook)
        assertEquals(2.0f, ref.exposureEv, 1e-6f)
        assertEquals(0.4f, ref.contrast, 1e-6f)
        assertEquals("Golden Reference", raw.referenceLabel)

        val orphanLabel = CinematicLookComparisonState(
            referenceLook = null,
            referenceLabel = "Should Be Cleared",
        ).sanitized()
        assertNull(orphanLabel.referenceLook)
        assertNull(orphanLabel.referenceLabel)
    }

    @Test
    fun computeSplitWipeFrustumsDividesFullSymmetricFrustumWithoutSeamGap() {
        val fovY = 60.0
        val aspect = 16.0 / 9.0
        val near = 0.25
        val far = 512.0
        val splitRatio = 0.35f

        val frustums = CinematicLook.computeSplitWipeFrustums(
            fovYDegrees = fovY,
            aspect = aspect,
            near = near,
            far = far,
            splitRatio = splitRatio,
        )

        val expectedTop = near * tan((fovY * PI / 180.0) * 0.5)
        val expectedFullRight = expectedTop * aspect
        val expectedFullLeft = -expectedFullRight

        assertEquals(splitRatio, frustums.clampedSplitRatio, 1e-6f)
        assertEquals(expectedFullLeft, frustums.left.left, 1e-9)
        assertEquals(expectedFullRight, frustums.right.right, 1e-9)
        assertEquals(frustums.left.right, frustums.right.left, 1e-12)
        assertEquals(-expectedTop, frustums.left.bottom, 1e-9)
        assertEquals(expectedTop, frustums.left.top, 1e-9)
        assertEquals(frustums.left.bottom, frustums.right.bottom, 1e-12)
        assertEquals(frustums.left.top, frustums.right.top, 1e-12)
        assertEquals(near, frustums.left.near, 1e-9)
        assertEquals(far, frustums.left.far, 1e-9)

        val leftWidth = frustums.left.right - frustums.left.left
        val totalWidth = frustums.right.right - frustums.left.left
        assertEquals(splitRatio.toDouble(), leftWidth / totalWidth, 1e-6)
    }

    @Test
    fun computeSplitWipeFrustumsHandlesNonFiniteInputsSafely() {
        val frustums = CinematicLook.computeSplitWipeFrustums(
            fovYDegrees = Double.NaN,
            aspect = Double.POSITIVE_INFINITY,
            near = -1.0,
            far = Double.NaN,
            splitRatio = Float.NaN,
        )
        assertTrue(frustums.left.left.isFinite())
        assertTrue(frustums.left.right.isFinite())
        assertTrue(frustums.right.right.isFinite())
        assertEquals(0.0, frustums.left.right, 1e-9)
        assertEquals(0.0, frustums.right.left, 1e-9)
        assertTrue(frustums.left.far > frustums.left.near)
    }

    @Test
    fun resolveLiveSplitWipeAvailabilityEnforcesGuardrailFallbacks() {
        val normal = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            capturingPanorama = false,
        )
        assertTrue(normal.available)
        assertNull(normal.fallbackReason)

        val battery = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = true,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
        )
        assertFalse(battery.available)
        assertEquals(LiveSplitWipeFallbackReason.BATTERY_SAVER, battery.fallbackReason)

        val thermal = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = true,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
        )
        assertFalse(thermal.available)
        assertEquals(LiveSplitWipeFallbackReason.THERMAL_THROTTLING, thermal.fallbackReason)

        val stereo = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = true,
            isFilamentBackend = true,
        )
        assertFalse(stereo.available)
        assertEquals(LiveSplitWipeFallbackReason.STEREO_PREVIEW, stereo.fallbackReason)

        val gles = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = false,
        )
        assertFalse(gles.available)
        assertEquals(LiveSplitWipeFallbackReason.GLES_BACKEND, gles.fallbackReason)

        val pano = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            capturingPanorama = true,
        )
        assertFalse(pano.available)
        assertEquals(LiveSplitWipeFallbackReason.PANORAMA_CAPTURE, pano.fallbackReason)

        val postFxUnsupported = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            postProcessingSupported = false,
        )
        assertFalse(postFxUnsupported.available)
        assertEquals(LiveSplitWipeFallbackReason.POST_PROCESSING_UNSUPPORTED, postFxUnsupported.fallbackReason)

        val constrained = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertFalse(constrained.available)
        assertEquals(LiveSplitWipeFallbackReason.CONSTRAINED_DEVICE, constrained.fallbackReason)

        val highEnd = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertTrue(highEnd.available)
        assertNull(highEnd.fallbackReason)

        val gpuOverload = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            gpuOverloadedOrConserve = true,
        )
        assertFalse(gpuOverload.available)
        assertEquals(LiveSplitWipeFallbackReason.GPU_OVERLOADED, gpuOverload.fallbackReason)

        // Fallback precedence: power/thermal/backend/post-FX/tier gates take precedence over dynamic GPU load.
        val batteryOverGpu = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = true,
            thermalThrottling = true,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            deviceTier = DeviceTier.CONSTRAINED,
            gpuOverloadedOrConserve = true,
            postProcessingSupported = false,
        )
        assertEquals(LiveSplitWipeFallbackReason.BATTERY_SAVER, batteryOverGpu.fallbackReason)

        val thermalOverTierAndGpu = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = true,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            deviceTier = DeviceTier.CONSTRAINED,
            gpuOverloadedOrConserve = true,
            postProcessingSupported = false,
        )
        assertEquals(LiveSplitWipeFallbackReason.THERMAL_THROTTLING, thermalOverTierAndGpu.fallbackReason)

        val glesOverPostFx = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = false,
            deviceTier = DeviceTier.CONSTRAINED,
            gpuOverloadedOrConserve = true,
            postProcessingSupported = false,
        )
        assertEquals(LiveSplitWipeFallbackReason.GLES_BACKEND, glesOverPostFx.fallbackReason)

        val postFxOverTierAndGpu = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            deviceTier = DeviceTier.CONSTRAINED,
            gpuOverloadedOrConserve = true,
            postProcessingSupported = false,
        )
        assertEquals(LiveSplitWipeFallbackReason.POST_PROCESSING_UNSUPPORTED, postFxOverTierAndGpu.fallbackReason)

        val constrainedOverGpu = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            deviceTier = DeviceTier.CONSTRAINED,
            gpuOverloadedOrConserve = true,
            postProcessingSupported = true,
        )
        assertEquals(LiveSplitWipeFallbackReason.CONSTRAINED_DEVICE, constrainedOverGpu.fallbackReason)

        // OpenGL ES 3.0 post-processing qualifies for live split-wipe.
        val gles3 = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = false,
            capturingPanorama = false,
            isGles3PostProcessSupported = true,
        )
        assertTrue(gles3.available)
        assertNull(gles3.fallbackReason)

        // OpenGL ES 2.0 direct mode still returns GLES_BACKEND fallback.
        val gles2 = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = false,
            capturingPanorama = false,
            isGles3PostProcessSupported = false,
        )
        assertFalse(gles2.available)
        assertEquals(LiveSplitWipeFallbackReason.GLES_BACKEND, gles2.fallbackReason)

        // Guardrail fallbacks still take precedence over ES 3.0 post-processing.
        val gles3Battery = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = true,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = false,
            isGles3PostProcessSupported = true,
        )
        assertFalse(gles3Battery.available)
        assertEquals(LiveSplitWipeFallbackReason.BATTERY_SAVER, gles3Battery.fallbackReason)

        val gles3Thermal = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = true,
            stereoPreviewEnabled = false,
            isFilamentBackend = false,
            isGles3PostProcessSupported = true,
        )
        assertFalse(gles3Thermal.available)
        assertEquals(LiveSplitWipeFallbackReason.THERMAL_THROTTLING, gles3Thermal.fallbackReason)

        // GLES 3 enforces deviceTier and gpuOverloadedOrConserve parity with Filament and LookCompareOverlay.
        val gles3Constrained = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = false,
            isGles3PostProcessSupported = true,
            deviceTier = DeviceTier.CONSTRAINED,
            gpuOverloadedOrConserve = false,
        )
        assertFalse(gles3Constrained.available)
        assertEquals(LiveSplitWipeFallbackReason.CONSTRAINED_DEVICE, gles3Constrained.fallbackReason)

        // A GLES 3 backend may be selected but post-processing unavailable at runtime.
        // Keep the actual unsupported capability as the explanation, before tier/GPU fallback.
        val gles3PostFxOverTierAndGpu = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = false,
            isGles3PostProcessSupported = true,
            deviceTier = DeviceTier.CONSTRAINED,
            gpuOverloadedOrConserve = true,
            postProcessingSupported = false,
        )
        assertFalse(gles3PostFxOverTierAndGpu.available)
        assertEquals(LiveSplitWipeFallbackReason.POST_PROCESSING_UNSUPPORTED, gles3PostFxOverTierAndGpu.fallbackReason)

        val gles3Conserve = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = false,
            isGles3PostProcessSupported = true,
            deviceTier = DeviceTier.STANDARD,
            gpuOverloadedOrConserve = true,
        )
        assertFalse(gles3Conserve.available)
        assertEquals(LiveSplitWipeFallbackReason.GPU_OVERLOADED, gles3Conserve.fallbackReason)

        // Standard tier in BALANCED budget (gpuOverloadedOrConserve = false) keeps split-wipe enabled on both backends.
        val filamentBalanced = CinematicLook.resolveLiveSplitWipeAvailability(
            batterySaverEnabled = false,
            thermalThrottling = false,
            stereoPreviewEnabled = false,
            isFilamentBackend = true,
            deviceTier = DeviceTier.STANDARD,
            gpuOverloadedOrConserve = false,
            postProcessingSupported = true,
        )
        assertTrue(filamentBalanced.available)
        assertNull(filamentBalanced.fallbackReason)
    }

    @Test
    fun savedLookPresetSerializationNeverPersistsComparisonState() {
        val preset = SavedLookPreset(
            id = "golden-hour",
            name = "Golden Hour",
            settings = CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.AGX_GOLDEN,
                exposureEv = 0.4f,
            ),
        )
        val json = CinematicLookCodec.encodePresets(listOf(preset))
        assertFalse(json.contains("splitRatio"))
        assertFalse(json.contains("splitWipeEnabled"))
        assertFalse(json.contains("bypassActive"))
        assertFalse(json.contains("referenceLook"))
        val decoded = CinematicLookCodec.decodePresets(json)
        assertEquals(listOf(preset), decoded)
    }
}
