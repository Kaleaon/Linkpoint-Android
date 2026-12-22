package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestLinkpointApp::class)
class CameraPbrScannerComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testSquareBitmap(size: Int = 32): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val r = (x * 255) / (size - 1)
                val g = (y * 255) / (size - 1)
                bmp.setPixel(x, y, Color.rgb(r, g, 128))
            }
        }
        return bmp
    }

    @Test
    fun `PBR scanner mode renders channel chips, sliders, 2x2 tile preview, and returns synthesized maps`() {
        val sampleBmp = testSquareBitmap(32)
        var capturedMaps: SynthesizedPbrMaps? = null
        var capturedName: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CameraTextureCaptureDialog(
                    mode = CameraCaptureMode.PBR_MATERIAL,
                    maxDimension = 32,
                    initialCapturedBitmap = sampleBmp,
                    onCaptured = { _, _ -> },
                    onPbrCaptured = { maps, name ->
                        capturedMaps = maps
                        capturedName = name
                    },
                    onDismiss = {},
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                true
            }.getOrDefault(false)
        }

        // All 4 PBR channel chips & slider controls are visible (scroll inside ThemedDialog body)
        composeRule.onNodeWithTag("camera_pbr_channel_base_color").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_channel_normal").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("camera_pbr_channel_roughness").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("camera_pbr_channel_occlusion").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("camera_pbr_seam_blend").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_normal_strength").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_roughness").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_metallic").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("camera_pbr_invert_normal_y").performScrollTo().assertIsDisplayed().performClick()

        // Toggle seamless 2x2 tile preview
        composeRule.onNodeWithTag("camera_capture_tile_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("camera_capture_tile_grid").performScrollTo().assertIsDisplayed()

        // Confirm synthesized PBR material
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("camera_capture_use_btn").performClick()
        composeRule.waitForIdle()

        assertNotNull("Expected synthesized PBR maps callback", capturedMaps)
        assertNotNull("Expected captured material name", capturedName)
        assertEquals(32, capturedMaps?.size)
        assertEquals(true, capturedMaps?.params?.invertNormalY)
    }
}
