package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.VideoRecordingResolutionCap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoResolutionPresetTest {

    @Test
    fun allSocialVideoPresetsUseEvenMultiplesOf16Pixels() {
        val socialPresets = VideoResolution.entries.filter { it.aspectRatio != VideoAspectRatio.LANDSCAPE_16_9 }
        assertTrue(socialPresets.isNotEmpty())
        for (preset in socialPresets) {
            assertEquals("Width of ${preset.name} must be a multiple of 16", 0, preset.width % 16)
            assertEquals("Height of ${preset.name} must be a multiple of 16", 0, preset.height % 16)
            assertEquals("Width of ${preset.name} must be even", 0, preset.width % 2)
            assertEquals("Height of ${preset.name} must be even", 0, preset.height % 2)
        }
    }

    @Test
    fun clampForTierPreservesSocialAspectRatiosAcrossAllDeviceTiers() {
        val requested = listOf(
            VideoResolution.FHD_1080P,
            VideoResolution.SQUARE_1088,
            VideoResolution.PORTRAIT_4_5_1088,
            VideoResolution.VERTICAL_9_16_1008,
        )

        for (tier in DeviceTier.entries) {
            val maxPixels = VideoResolution.maxForTier(tier).pixelCount
            for (res in requested) {
                val clamped = VideoResolution.clampForTier(res, tier)
                assertEquals(
                    "clampForTier($res, $tier) must preserve aspect ratio ${res.aspectRatio}",
                    res.aspectRatio,
                    clamped.aspectRatio,
                )
                assertTrue(
                    "clampForTier($res, $tier) pixel count ${clamped.pixelCount} must not exceed tier budget $maxPixels",
                    clamped.pixelCount <= maxPixels,
                )
            }
        }

        // Verify explicit constrained-tier step-downs preserve 9:16, 4:5, and 1:1.
        assertEquals(
            VideoResolution.VERTICAL_9_16_480,
            VideoResolution.clampForTier(VideoResolution.VERTICAL_9_16_1008, DeviceTier.CONSTRAINED),
        )
        assertEquals(
            VideoResolution.PORTRAIT_4_5_512,
            VideoResolution.clampForTier(VideoResolution.PORTRAIT_4_5_1088, DeviceTier.CONSTRAINED),
        )
        assertEquals(
            VideoResolution.SQUARE_624,
            VideoResolution.clampForTier(VideoResolution.SQUARE_1088, DeviceTier.CONSTRAINED),
        )
    }

    @Test
    fun clampForPolicyCapPreservesSocialAspectRatiosUnderThermalCap() {
        val hdCap = VideoRecordingResolutionCap.HD_720P
        val hdCapPixels = hdCap.width * hdCap.height

        val cases = listOf(
            VideoResolution.FHD_1080P to VideoResolution.HD_720P,
            VideoResolution.SQUARE_1088 to VideoResolution.SQUARE_960,
            VideoResolution.PORTRAIT_4_5_1088 to VideoResolution.PORTRAIT_4_5_832,
            VideoResolution.VERTICAL_9_16_1008 to VideoResolution.VERTICAL_9_16_720,
        )

        for ((requested, expected) in cases) {
            val clamped = VideoResolution.clampForPolicyCap(requested, hdCap)
            assertEquals(expected, clamped)
            assertEquals(requested.aspectRatio, clamped.aspectRatio)
            assertTrue(clamped.pixelCount <= hdCapPixels)
            // FHD policy cap preserves the requested preset unchanged.
            assertEquals(requested, VideoResolution.clampForPolicyCap(requested, VideoRecordingResolutionCap.FHD_1080P))
        }
    }

    @Test
    fun allowedForTierExposesOneSelectablePresetPerSocialAspectRatio() {
        for (tier in DeviceTier.entries) {
            val allowed = VideoResolution.allowedForTier(tier)
            val maxPixels = VideoResolution.maxForTier(tier).pixelCount
            assertTrue(allowed.all { it.pixelCount <= maxPixels })
            assertEquals(1, allowed.count { it.aspectRatio == VideoAspectRatio.SQUARE_1_1 })
            assertEquals(1, allowed.count { it.aspectRatio == VideoAspectRatio.PORTRAIT_4_5 })
            assertEquals(1, allowed.count { it.aspectRatio == VideoAspectRatio.VERTICAL_9_16 })
        }
    }
}
