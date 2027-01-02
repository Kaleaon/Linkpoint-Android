package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests for [estimateHud2dClusterFootprintDp].
 */
class WorldHudClusterFootprintEstimatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun allClustersMeetMinimumTouchTargetFloorAcrossViewports() {
        val viewports = listOf(
            360f to 800f,
            844f to 390f,
            1024f to 768f,
        )
        val minScaleSettings = HudOverlayLayoutSettings(
            topEssentialsScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            movementPadScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            actionClusterScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            chatBarScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            minimapScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            perfOverlayScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            desktopCameraHudScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            macroStripScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            voiceCaptionsScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            hopItineraryScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
        ).normalized()

        for ((vpW, vpH) in viewports) {
            for (clusterId in Hud2dClusterId.entries) {
                val defaultFootprint = estimateHud2dClusterFootprintDp(
                    clusterId = clusterId,
                    viewportWidthDp = vpW,
                    viewportHeightDp = vpH,
                    layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                )
                val minScaleFootprint = estimateHud2dClusterFootprintDp(
                    clusterId = clusterId,
                    viewportWidthDp = vpW,
                    viewportHeightDp = vpH,
                    layoutSettings = minScaleSettings,
                )
                assertTrue("$clusterId width on ${vpW}x$vpH must be >= 48dp", defaultFootprint.widthDp >= HUD_MIN_TOUCH_TARGET.value)
                assertTrue("$clusterId height on ${vpW}x$vpH must be >= 48dp", defaultFootprint.heightDp >= HUD_MIN_TOUCH_TARGET.value)
                assertTrue("$clusterId min-scale width on ${vpW}x$vpH must be >= 48dp", minScaleFootprint.widthDp >= HUD_MIN_TOUCH_TARGET.value)
                assertTrue("$clusterId min-scale height on ${vpW}x$vpH must be >= 48dp", minScaleFootprint.heightDp >= HUD_MIN_TOUCH_TARGET.value)
            }
        }
    }

    @Test
    fun minimapAndJoystickMatchCanonicalLiveBudgets() {
        val portraitMinimap = estimateHud2dClusterFootprintDp(
            clusterId = Hud2dClusterId.MINIMAP,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
        assertEquals(HUD_MINIMAP_COMPACT_WIDTH.value, portraitMinimap.widthDp, 1e-3f)
        assertTrue(portraitMinimap.heightDp >= HUD_MINIMAP_COMPACT_CANVAS.value)

        val landscapeMinimap = estimateHud2dClusterFootprintDp(
            clusterId = Hud2dClusterId.MINIMAP,
            viewportWidthDp = 844f,
            viewportHeightDp = 390f,
        )
        assertEquals(HUD_MINIMAP_STANDARD_WIDTH.value, landscapeMinimap.widthDp, 1e-3f)
        assertTrue(landscapeMinimap.heightDp >= HUD_MINIMAP_STANDARD_CANVAS.value)

        val portraitJoystick = estimateHud2dClusterFootprintDp(
            clusterId = Hud2dClusterId.MOVEMENT_PAD,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
        assertEquals(HUD_COMPACT_JOYSTICK_DIAMETER.value, portraitJoystick.widthDp, 1e-3f)
        assertEquals(portraitJoystick.widthDp, portraitJoystick.heightDp, 1e-3f)

        val landscapeJoystick = estimateHud2dClusterFootprintDp(
            clusterId = Hud2dClusterId.MOVEMENT_PAD,
            viewportWidthDp = 844f,
            viewportHeightDp = 390f,
        )
        assertEquals(HUD_SHORT_JOYSTICK_DIAMETER.value, landscapeJoystick.widthDp, 1e-3f)
        assertEquals(landscapeJoystick.widthDp, landscapeJoystick.heightDp, 1e-3f)

        val tabletJoystick = estimateHud2dClusterFootprintDp(
            clusterId = Hud2dClusterId.MOVEMENT_PAD,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
        )
        assertEquals(HUD_STANDARD_JOYSTICK_DIAMETER.value, tabletJoystick.widthDp, 1e-3f)
        assertEquals(tabletJoystick.widthDp, tabletJoystick.heightDp, 1e-3f)
    }

    @Test
    fun increasingClusterScalesEnlargesEstimatedFootprints() {
        val base = HudOverlayLayoutSettings.DEFAULT
        val enlarged = HudOverlayLayoutSettings(
            minimapScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            movementPadScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            desktopCameraHudScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            macroStripScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
        ).normalized()

        for (clusterId in listOf(
            Hud2dClusterId.MINIMAP,
            Hud2dClusterId.MOVEMENT_PAD,
            Hud2dClusterId.DESKTOP_CAMERA_HUD,
            Hud2dClusterId.MACRO_STRIP,
        )) {
            val baseFootprint = estimateHud2dClusterFootprintDp(
                clusterId = clusterId,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                layoutSettings = base,
            )
            val enlargedFootprint = estimateHud2dClusterFootprintDp(
                clusterId = clusterId,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                layoutSettings = enlarged,
            )
            assertTrue(
                "$clusterId width must grow with scale (${baseFootprint.widthDp} -> ${enlargedFootprint.widthDp})",
                enlargedFootprint.widthDp > baseFootprint.widthDp,
            )
            assertTrue(
                "$clusterId height must grow with scale (${baseFootprint.heightDp} -> ${enlargedFootprint.heightDp})",
                enlargedFootprint.heightDp > baseFootprint.heightDp,
            )
        }
    }
}
