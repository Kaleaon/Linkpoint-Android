package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportTouchControllerTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun pinchZoomRoutesThroughCameraRigZoomAndClampsToMinAndMaxDistance() {
        val rig = CameraRig().apply { distance = 50f }
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        controller.handlePointerDown(pointerId = 0, x = 200f, y = 400f, eventTimeMs = 1_000L)
        controller.handlePointerDown(pointerId = 1, x = 400f, y = 400f, eventTimeMs = 1_010L)

        // Pinch together (spread 200 -> 100, ratio 0.5): would push to 100m, must clamp to MAX_DISTANCE (64f).
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 250f to 400f
                1 -> 350f to 400f
                else -> null
            }
        }
        assertEquals(CameraRig.MAX_DISTANCE, rig.distance, 1e-4f)
        assertEquals(CameraMode.ORBIT, rig.mode)

        // Spread fingers wide (spread 100 -> 600, ratio 6.0) repeatedly to enter Mouselook via CameraRig.zoom.
        rig.distance = 2.0f
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 100f to 400f
                1 -> 500f to 400f
                else -> null
            }
        }
        assertEquals(CameraRig.MIN_DISTANCE, rig.distance, 1e-4f)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        // Smooth multi-frame pinch-out while in Mouselook exits back to ORBIT through CameraRig.zoom.
        var spread = 400f
        repeat(8) {
            spread *= 0.94f
            controller.handlePointersMove { pid ->
                when (pid) {
                    0 -> 300f - spread / 2f to 400f
                    1 -> 300f + spread / 2f to 400f
                    else -> null
                }
            }
        }
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertTrue(rig.distance >= CameraRig.MIN_DISTANCE)
    }

    @Test
    fun hudEditModeScalesAndPansHudWithoutMutatingCameraRig() {
        val rig = CameraRig().apply {
            distance = 8.0f
            yaw = 0.5f
        }
        var hudScale = 1.0f
        var hudOffsetX = 0f
        var hudOffsetY = 0f
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isHudEditActive = { true },
            onHudPinch = { ratio -> hudScale = (hudScale * ratio).coerceIn(0.4f, 1.9f) },
            onHudPan = { dx, dy, h ->
                val unit = h / 2f
                hudOffsetX = (hudOffsetX - dx / unit).coerceIn(-1.5f, 1.5f)
                hudOffsetY = (hudOffsetY - dy / unit).coerceIn(-1.5f, 1.5f)
            },
        )

        // Single-finger HUD pan leaves camera yaw unchanged.
        controller.handlePointerDown(pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_000L)
        controller.handlePointersMove(viewHeight = 1000) { if (it == 0) 225f to 200f else null }
        controller.handlePointersMove(viewHeight = 1000) { if (it == 0) 275f to 250f else null }
        assertEquals(0.5f, rig.yaw, 1e-5f)
        assertTrue(hudOffsetX < 0f)
        assertTrue(hudOffsetY < 0f)

        // Two-finger HUD pinch scales HUD within bounds and leaves camera distance unchanged.
        controller.handlePointerDown(pointerId = 1, x = 375f, y = 250f, eventTimeMs = 1_050L)
        controller.handlePointersMove(viewHeight = 1000) { pid ->
            when (pid) {
                0 -> 275f to 250f
                1 -> 575f to 250f // spread 100 -> 300 (ratio 3.0 -> clamped to 1.9)
                else -> null
            }
        }
        assertEquals(1.9f, hudScale, 1e-5f)
        assertEquals(8.0f, rig.distance, 1e-5f)
    }

    @Test
    fun bothRenderersUseSharedViewportTouchControllerWithoutDirectDistanceMutation() {
        val filament = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/WorldRenderer.kt")
        val gles = readAppSource("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRenderer.kt")

        assertTrue("WorldRenderer must use shared ViewportTouchController", filament.contains("ViewportTouchController("))
        assertTrue("GlesWorldRenderer must use shared ViewportTouchController", gles.contains("ViewportTouchController("))
        assertFalse("WorldRenderer must not bypass CameraRig.zoom with 1.5f..80f", filament.contains(".coerceIn(1.5f, 80f)"))
        assertFalse("GlesWorldRenderer must not bypass CameraRig.zoom with 1.5f..80f", gles.contains(".coerceIn(1.5f, 80f)"))
    }
}
