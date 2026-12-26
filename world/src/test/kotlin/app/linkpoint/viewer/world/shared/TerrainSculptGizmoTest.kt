package app.linkpoint.viewer.world.shared

import android.view.MotionEvent
import android.view.View
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.viewer.world.ViewportTouchController
import app.linkpoint.viewer.world.WorldGizmoHaptic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerrainSculptGizmoTest {

    private val camera = CameraPose(
        eye = Vec3(32f, 18f, 36f),
        center = Vec3(32f, 32f, 20f),
        up = Vec3(0f, 0f, 1f),
    )

    private fun buildSlopedHeightmap(): Heightmap {
        val hm = Heightmap()
        for (py in 0 until 4) {
            for (px in 0 until 4) {
                val heights = FloatArray(16 * 16)
                for (j in 0 until 16) {
                    for (i in 0 until 16) {
                        val wx = px * 16 + i
                        val wy = py * 16 + j
                        heights[j * 16 + i] = 20f + 0.15f * (wx - 32f) + 0.1f * (wy - 32f)
                    }
                }
                hm.put(TerrainPatch(x = px, y = py, heights = heights))
            }
        }
        return hm
    }

    private fun updateDefaultFrame(controller: ViewportGizmoController) {
        controller.updateFrame(
            pose = camera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
    }

    @Test
    fun projectTerrainBrushRingSamplesHeightmapAroundCenter() {
        val hm = buildSlopedHeightmap()
        val projected = ViewportGizmoProjector.projectTerrainBrushRing(
            centerWorld = Vec3(32f, 32f, 20f),
            radiusMeters = 6f,
            actionLabel = "Raise",
            isActiveStroke = true,
            isSampleMode = false,
            isBlocked = false,
            pressure = 0.5f,
            lockedHeightMeters = null,
            pose = camera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            heightSampler = { x, y -> hm.sampleBilinear(x, y) },
        )
        val ring = projected.terrainBrush
        assertNotNull(ring)
        assertEquals(ViewportGizmoProjector.TERRAIN_RING_SEGMENT_COUNT + 1, ring!!.outerRingPoints.size)
        assertEquals(ViewportGizmoProjector.TERRAIN_RING_SEGMENT_COUNT + 1, ring.innerRingPoints.size)
        assertTrue(ring.outerRingPoints.all { it.first.isFinite() && it.second.isFinite() })
        assertEquals("Raise", ring.actionLabel)
    }

    @Test
    fun terrainSculptThrottlesStrokesTo8HzAndScalesStylusPressure() {
        val hm = buildSlopedHeightmap()
        var nowMs = 1_000L
        val strokes = mutableListOf<Pair<Vec3, Float>>()
        val hovered = mutableListOf<Vec3?>()
        val controller = ViewportGizmoController(
            scene = SceneStore(),
            ownLocalIdProvider = { null },
            heightmapProvider = { hm },
            clockMs = { nowMs },
            terrainStrokeThrottleMs = 125L,
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onTerrainSculptStroke = { target, seconds, _ -> strokes += target to seconds },
                onTerrainHoverUpdate = { target, _ -> hovered += target },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.TERRAIN_SCULPT,
                terrainActionLabel = "Raise",
                terrainRadiusMeters = 5f,
                terrainBaseSeconds = 0.50f,
                terrainCameraMode = false,
                terrainSampleMode = false,
                terrainBlocked = false,
            ),
        )
        updateDefaultFrame(controller)

        // Stylus hover projects the terrain brush ring without emitting a stroke.
        val _ = controller.onStylusHover(MotionEvent.ACTION_HOVER_MOVE, 540f, 960f)
        assertTrue("Expected hover callback with terrain point", hovered.lastOrNull() != null)
        assertNotNull("Expected projected terrain brush ring on hover", controller.gizmoState.value.terrainBrush)
        assertEquals(0, strokes.size)

        // Start a stylus drag with 0.4 pressure -> emits immediate first stroke with scaled seconds.
        // Stylus curve: baseSeconds * (0.25 + 0.75 * pressure) = 0.50 * 0.55 = 0.275s.
        controller.updatePointerPressure(0.4f, MotionEvent.TOOL_TYPE_STYLUS)
        assertTrue(controller.onGizmoGrabDown(540f, 960f, MotionEvent.TOOL_TYPE_STYLUS))
        assertEquals(1, strokes.size)
        val firstSeconds = strokes.first().second
        assertEquals(0.275f, firstSeconds, 0.01f)

        // Move 40ms later -> suppressed by 125ms (8 Hz) throttle.
        nowMs += 40L
        controller.onGizmoGrabMove(560f, 950f)
        assertEquals(1, strokes.size)

        // Move 130ms later with higher stylus pressure -> emits second stroke with higher seconds.
        nowMs += 130L
        controller.updatePointerPressure(1.0f, MotionEvent.TOOL_TYPE_STYLUS)
        controller.onGizmoGrabMove(580f, 940f)
        assertEquals(2, strokes.size)
        assertTrue("Higher stylus pressure should increase seconds", strokes[1].second > firstSeconds)
        assertTrue(strokes[1].second in 0.05f..2.0f)

        controller.onGizmoGrabUp(580f, 940f)
    }

    @Test
    fun terrainSculptSampleModeCapturesElevationAndBlockedSuppressesStrokes() {
        val hm = buildSlopedHeightmap()
        val strokes = mutableListOf<Vec3>()
        val sampledHeights = mutableListOf<Float>()
        val controller = ViewportGizmoController(
            scene = SceneStore(),
            ownLocalIdProvider = { null },
            heightmapProvider = { hm },
            clockMs = { 2_000L },
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onTerrainSculptStroke = { target, _, _ -> strokes += target },
                onTerrainSampleHeight = { z -> sampledHeights += z },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.TERRAIN_SCULPT,
                terrainActionLabel = "Flatten",
                terrainRadiusMeters = 4f,
                terrainBaseSeconds = 0.25f,
                terrainSampleMode = true,
                terrainBlocked = false,
            ),
        )
        updateDefaultFrame(controller)

        assertTrue(controller.onGizmoGrabDown(540f, 960f, MotionEvent.TOOL_TYPE_FINGER))
        assertEquals(1, sampledHeights.size)
        assertEquals("Sample Z must not emit ModifyLand stroke", 0, strokes.size)

        // Blocked region/parcel must suppress sculpt strokes.
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.TERRAIN_SCULPT,
                terrainActionLabel = "Raise",
                terrainRadiusMeters = 4f,
                terrainBaseSeconds = 0.25f,
                terrainSampleMode = false,
                terrainBlocked = true,
            ),
        )
        assertFalse(controller.onGizmoGrabDown(540f, 960f, MotionEvent.TOOL_TYPE_FINGER))
        assertEquals(0, strokes.size)
    }

    @Test
    fun twoFingerTouchHandoffCancelsTerrainBrushGrabAndZoomsCamera() {
        val rig = CameraRig().apply { distance = 20f }
        var gizmoCanceled = 0
        val touchController = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onGizmoGrabDown = { _, _, _, _ -> true },
            onGizmoGrabCancel = { gizmoCanceled++ },
            canHandoffGizmoToTwoFingerCamera = { true },
        )

        val view = object : View(null) {}
        // Pointer 0 starts a terrain brush grab via dispatchActionDown.
        touchController.dispatchActionDown(
            v = view,
            pointerId = 0,
            x = 300f,
            y = 500f,
            eventTimeMs = 1_000L,
        )
        assertEquals(0, gizmoCanceled)

        // Second finger touches down -> cancels active terrain grab and starts two-finger camera pinch/pan.
        touchController.dispatchPointerDown(
            v = view,
            pointerId = 1,
            x = 500f,
            y = 500f,
            eventTimeMs = 1_015L,
        )
        assertEquals(1, gizmoCanceled)

        val beforeDistance = rig.distance
        touchController.dispatchMove(v = view, viewHeight = 1080) { pid ->
            when (pid) {
                0 -> 200f to 500f
                1 -> 600f to 500f
                else -> null
            }
        }
        assertTrue("Two-finger spread should zoom camera closer", rig.distance < beforeDistance)
    }

    @Test
    fun reticleTriggerSculptsAtViewportCenterAndRespectsThrottleAndBlocked() {
        val hm = buildSlopedHeightmap()
        var nowMs = 3_000L
        val strokes = mutableListOf<Triple<Vec3, Float, Float?>>()
        val hovered = mutableListOf<Vec3?>()
        val haptics = mutableListOf<WorldGizmoHaptic>()
        val controller = ViewportGizmoController(
            scene = SceneStore(),
            ownLocalIdProvider = { null },
            heightmapProvider = { hm },
            clockMs = { nowMs },
            terrainStrokeThrottleMs = 125L,
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onTerrainSculptStroke = { target, seconds, pressure ->
                    strokes += Triple(target, seconds, pressure)
                },
                onTerrainHoverUpdate = { target, _ -> hovered += target },
                onHapticEvent = { haptics += it },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.TERRAIN_SCULPT,
                terrainActionLabel = "Raise",
                terrainRadiusMeters = 5f,
                terrainBaseSeconds = 0.60f,
                terrainCameraMode = false,
                terrainSampleMode = false,
                terrainBlocked = false,
            ),
        )
        updateDefaultFrame(controller)

        assertTrue(controller.triggerTerrainReticleAction())
        assertEquals(1, strokes.size)
        val (hitPoint, seconds, pressure) = strokes.first()
        assertEquals(32f, hitPoint.x, 0.5f)
        assertEquals(32f, hitPoint.y, 0.5f)
        assertEquals(20f, hitPoint.z, 0.5f)
        assertEquals(0.60f, seconds, 0.01f)
        assertEquals(null, pressure)
        assertEquals(hitPoint, hovered.lastOrNull())
        assertNotNull(controller.gizmoState.value.terrainBrush)
        assertTrue(haptics.lastOrNull() is WorldGizmoHaptic.AxisSelect)

        // Immediate repeat within 125ms throttle window must be suppressed.
        nowMs += 40L
        assertFalse(controller.triggerTerrainReticleAction())
        assertEquals(1, strokes.size)

        // After throttle window passes, next reticle trigger succeeds.
        nowMs += 130L
        assertTrue(controller.triggerTerrainReticleAction())
        assertEquals(2, strokes.size)

        // Blocked parcel/region suppresses sculpt strokes even after throttle window.
        nowMs += 200L
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.TERRAIN_SCULPT,
                terrainActionLabel = "Raise",
                terrainRadiusMeters = 5f,
                terrainBaseSeconds = 0.60f,
                terrainCameraMode = false,
                terrainSampleMode = false,
                terrainBlocked = true,
            ),
        )
        assertFalse(controller.triggerTerrainReticleAction())
        assertEquals(2, strokes.size)

        // Camera mode suppresses default reticle trigger unless explicit sampleOverride is supplied.
        nowMs += 200L
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.TERRAIN_SCULPT,
                terrainActionLabel = "Raise",
                terrainRadiusMeters = 5f,
                terrainBaseSeconds = 0.60f,
                terrainCameraMode = true,
                terrainSampleMode = false,
                terrainBlocked = false,
            ),
        )
        assertFalse(controller.triggerTerrainReticleAction())
        assertEquals(2, strokes.size)
        assertTrue(controller.triggerTerrainReticleAction(sampleOverride = false))
        assertEquals(3, strokes.size)
    }

    @Test
    fun reticleTriggerSamplesElevationInSampleModeOrWithSampleOverride() {
        val hm = buildSlopedHeightmap()
        val strokes = mutableListOf<Vec3>()
        val sampledHeights = mutableListOf<Float>()
        val controller = ViewportGizmoController(
            scene = SceneStore(),
            ownLocalIdProvider = { null },
            heightmapProvider = { hm },
            clockMs = { 5_000L },
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onTerrainSculptStroke = { target, _, _ -> strokes += target },
                onTerrainSampleHeight = { z -> sampledHeights += z },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.TERRAIN_SCULPT,
                terrainActionLabel = "Flatten",
                terrainRadiusMeters = 4f,
                terrainBaseSeconds = 0.35f,
                terrainCameraMode = false,
                terrainSampleMode = true,
                terrainBlocked = false,
            ),
        )
        updateDefaultFrame(controller)

        assertTrue(controller.triggerTerrainReticleAction())
        assertEquals(1, sampledHeights.size)
        assertEquals(20f, sampledHeights.first(), 0.5f)
        assertEquals("Sample mode must not emit sculpt stroke", 0, strokes.size)

        // Explicit sampleOverride = true samples even when terrainSampleMode is false and terrainBlocked is true.
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.TERRAIN_SCULPT,
                terrainActionLabel = "Raise",
                terrainRadiusMeters = 4f,
                terrainBaseSeconds = 0.35f,
                terrainCameraMode = true,
                terrainSampleMode = false,
                terrainBlocked = true,
            ),
        )
        assertTrue(controller.triggerTerrainReticleAction(sampleOverride = true))
        assertEquals(2, sampledHeights.size)
        assertEquals(0, strokes.size)
    }
}
