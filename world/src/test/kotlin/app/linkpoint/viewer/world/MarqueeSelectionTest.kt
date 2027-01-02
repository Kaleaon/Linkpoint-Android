package app.linkpoint.viewer.world

import android.view.View
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.MarqueeSelectionProjector
import app.linkpoint.viewer.world.shared.MarqueeSelectionRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MarqueeSelectionTest {

    private class RecordingView : View(null) {
        var performClickCount = 0

        override fun performClick(): Boolean {
            performClickCount++
            return true
        }
    }

    @Test
    fun boxSelectSingleFingerDragEmitsMarqueeCallbacksWithoutOrbitingCamera() {
        val view = RecordingView()
        val rig = CameraRig().apply {
            yaw = 0.75f
            pitch = 0.25f
        }
        var boxSelectEnabled = true
        val starts = mutableListOf<Pair<Float, Float>>()
        val moves = mutableListOf<Pair<Float, Float>>()
        val commits = mutableListOf<MarqueeSelectionRect>()
        var cancelCount = 0
        var tapCount = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onFallbackTap = { _, _, _ -> tapCount++ },
            isBoxSelectModeEnabled = { boxSelectEnabled },
            onMarqueeStart = { _, x, y -> starts += x to y },
            onMarqueeMove = { _, x, y -> moves += x to y },
            onMarqueeCommit = { _, sx, sy, ex, ey -> commits += MarqueeSelectionRect(sx, sy, ex, ey) },
            onMarqueeCancel = { cancelCount++ },
        )

        controller.dispatchDown(view, pointerId = 0, x = 100f, y = 120f, eventTimeMs = 1_000L)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 240f to 310f else null }
        controller.dispatchUp(view, pointerId = 0, x = 240f, y = 310f, eventTimeMs = 1_120L)

        assertEquals(listOf(100f to 120f), starts)
        assertEquals(listOf(240f to 310f), moves)
        assertEquals(1, commits.size)
        assertEquals(MarqueeSelectionRect(100f, 120f, 240f, 310f), commits.single())
        assertEquals(0, cancelCount)
        assertEquals(0, tapCount)
        assertEquals(0.75f, rig.yaw, 1e-5f)
        assertEquals(0.25f, rig.pitch, 1e-5f)
        assertFalse(controller.isPointerGestureActive)

        // Short tap within touchSlop falls back to normal tap instead of committing marquee.
        controller.dispatchDown(view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 2_000L)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 204f to 203f else null }
        controller.dispatchUp(view, pointerId = 0, x = 204f, y = 203f, eventTimeMs = 2_050L)
        assertEquals(1, tapCount)
        assertEquals(1, commits.size)

        // Disabling Box Select restores normal camera orbit.
        boxSelectEnabled = false
        controller.dispatchDown(view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 3_000L)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 240f to 200f else null }
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 360f to 200f else null }
        controller.dispatchUp(view, pointerId = 0, x = 360f, y = 200f, eventTimeMs = 3_100L)
        assertTrue(rig.yaw != 0.75f)
    }

    @Test
    fun boxSelectTwoFingerHandoffCancelsMarqueeAndControlsCameraRig() {
        val view = RecordingView()
        val rig = CameraRig().apply { distance = 12f }
        var cancelCount = 0
        var commitCount = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isBoxSelectModeEnabled = { true },
            onMarqueeCommit = { _, _, _, _, _ -> commitCount++ },
            onMarqueeCancel = { cancelCount++ },
        )

        controller.dispatchDown(view, pointerId = 0, x = 200f, y = 400f, eventTimeMs = 1_000L)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 260f to 440f else null }

        // Second finger touches down mid-marquee -> cancels marquee and hands off to pinch/pan.
        controller.dispatchPointerDown(view, pointerId = 1, x = 460f, y = 440f, eventTimeMs = 1_030L)
        assertEquals(1, cancelCount)

        val distanceBeforePinch = rig.distance
        controller.dispatchMove(view, viewHeight = 1000) { pid ->
            when (pid) {
                0 -> 210f to 440f
                1 -> 510f to 440f
                else -> null
            }
        }
        assertTrue(rig.distance < distanceBeforePinch)

        controller.dispatchPointerUp(view, pointerId = 1, x = 510f, y = 440f, eventTimeMs = 1_080L)
        controller.dispatchUp(view, pointerId = 0, x = 210f, y = 440f, eventTimeMs = 1_100L)
        assertEquals(0, commitCount)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun boxSelectCancelClearsGestureStateCleanly() {
        val view = RecordingView()
        val rig = CameraRig()
        var cancelCount = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isBoxSelectModeEnabled = { true },
            onMarqueeCancel = { cancelCount++ },
        )

        controller.dispatchDown(view, pointerId = 0, x = 100f, y = 100f, eventTimeMs = 1_000L)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 200f to 200f else null }
        assertTrue(controller.isPointerGestureActive)

        controller.dispatchCancel()
        assertEquals(1, cancelCount)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun marqueeProjectorPromotesRootsSkipsAvatarsAndDerenderedAndEnforcesFiltersAnd255Cap() {
        val scene = SceneStore()
        val derenderedUuid = UUID.randomUUID()
        // Root prim inside viewport center
        val rootA = SimObject(
            localId = 10L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
        )
        // Child prim of rootA (should promote to 10L, not duplicate)
        val childA = SimObject(
            localId = 11L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            pcode = PCode.PRIM,
            position = Vec3(0.5f, 0f, 0f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        // Second root prim inside viewport
        val rootB = SimObject(
            localId = 20L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(1.5f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
        )
        // Derendered prim inside viewport (must be skipped)
        val derendered = SimObject(
            localId = 30L,
            fullId = derenderedUuid,
            pcode = PCode.PRIM,
            position = Vec3(-1.5f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
        )
        // Avatar inside viewport (must be skipped)
        val avatar = SimObject(
            localId = 40L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            position = Vec3(0f, 0f, 1f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        // Far off-screen prim (must be outside marquee)
        val offscreen = SimObject(
            localId = 50L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(200f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
        )
        listOf(rootA, childA, rootB, derendered, avatar, offscreen).forEach { scene.putForTest(it) }

        val pose = CameraPose(
            eye = Vec3(0f, -10f, 0f),
            center = Vec3(0f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
        )

        val fullScreenRect = MarqueeSelectionRect(startX = 0f, startY = 0f, endX = 1000f, endY = 1000f)

        val filtered = MarqueeSelectionProjector.selectRootsInMarquee(
            rect = fullScreenRect,
            viewWidth = 1000,
            viewHeight = 1000,
            pose = pose,
            fovDegrees = 60f,
            scene = scene,
            derenderedIds = setOf(derenderedUuid),
            candidateFilter = { obj, _ -> obj.localId != 20L },
        )
        assertEquals(listOf(10L), filtered)

        // Without candidate filter, both rootA (10L) and rootB (20L) are returned; avatar & derendered still skipped.
        val unfiltered = MarqueeSelectionProjector.selectRootsInMarquee(
            rect = fullScreenRect,
            viewWidth = 1000,
            viewHeight = 1000,
            pose = pose,
            fovDegrees = 60f,
            scene = scene,
            derenderedIds = setOf(derenderedUuid),
        )
        assertEquals(listOf(10L, 20L), unfiltered)

        // Verify 255 selection cap
        val denseScene = SceneStore()
        for (i in 1L..280L) {
            denseScene.putForTest(
                SimObject(
                    localId = i,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3((i % 10 - 5) * 0.2f, 0f, (i / 10 - 14) * 0.1f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.2f, 0.2f, 0.2f),
                ),
            )
        }
        val capped = MarqueeSelectionProjector.selectRootsInMarquee(
            rect = fullScreenRect,
            viewWidth = 1000,
            viewHeight = 1000,
            pose = pose,
            fovDegrees = 60f,
            scene = denseScene,
        )
        assertEquals(MarqueeSelectionProjector.MAX_WIRE_SELECTION_COUNT, capped.size)
    }

    @Test
    fun selectBySurroundingRequiresAllObbCornersInsideMarqueeAndRejectsPartialOverlap() {
        val scene = SceneStore()
        // Small prim centered at origin: projects near (500, 500) with small screen footprint.
        val enclosedPrim = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        // Large prim centered at origin: center is inside the small marquee, but corners extend outside.
        val partialOverlapPrim = SimObject(
            localId = 200L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            scale = Vec3(6f, 0.5f, 0.5f),
        )
        // Prim whose front corners are in front of the camera, but back corners are behind the camera eye (y = -10).
        val behindCameraCornerPrim = SimObject(
            localId = 300L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, -9.5f, 0f),
            scale = Vec3(0.2f, 2f, 0.2f),
        )
        listOf(enclosedPrim, partialOverlapPrim, behindCameraCornerPrim).forEach { scene.putForTest(it) }

        val pose = CameraPose(
            eye = Vec3(0f, -10f, 0f),
            center = Vec3(0f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
        )
        // Tight box around screen center (500, 500): encloses 0.5m prim at distance 10m, but not 6m-wide prim.
        val centerBox = MarqueeSelectionRect(startX = 400f, startY = 400f, endX = 600f, endY = 600f)

        // Default overlap mode selects all three (all touch/center inside centerBox).
        val overlapIds = MarqueeSelectionProjector.selectRootsInMarquee(
            rect = centerBox,
            viewWidth = 1000,
            viewHeight = 1000,
            pose = pose,
            fovDegrees = 60f,
            scene = scene,
            selectBySurrounding = false,
        )
        assertTrue(100L in overlapIds)
        assertTrue(200L in overlapIds)
        assertTrue(300L in overlapIds)

        // Enclosed-only mode selects only enclosedPrim (100L); rejects partial overlap (200L) and behind-camera corner (300L).
        val surroundedIds = MarqueeSelectionProjector.selectRootsInMarquee(
            rect = centerBox,
            viewWidth = 1000,
            viewHeight = 1000,
            pose = pose,
            fovDegrees = 60f,
            scene = scene,
            selectBySurrounding = true,
        )
        assertEquals(listOf(100L), surroundedIds)

        // Full-screen marquee still rejects behindCameraCornerPrim (300L) because its back corners fail projection.
        val fullScreenRect = MarqueeSelectionRect(startX = 0f, startY = 0f, endX = 1000f, endY = 1000f)
        val fullSurroundedIds = MarqueeSelectionProjector.selectRootsInMarquee(
            rect = fullScreenRect,
            viewWidth = 1000,
            viewHeight = 1000,
            pose = pose,
            fovDegrees = 60f,
            scene = scene,
            selectBySurrounding = true,
        )
        assertEquals(listOf(100L, 200L), fullSurroundedIds)

        // Zero-area marquee rectangle rejects everything in enclosed-only mode.
        val zeroAreaRect = MarqueeSelectionRect(startX = 500f, startY = 500f, endX = 500f, endY = 500f)
        val zeroAreaIds = MarqueeSelectionProjector.selectRootsInMarquee(
            rect = zeroAreaRect,
            viewWidth = 1000,
            viewHeight = 1000,
            pose = pose,
            fovDegrees = 60f,
            scene = scene,
            selectBySurrounding = true,
        )
        assertTrue(zeroAreaIds.isEmpty())
    }
}
