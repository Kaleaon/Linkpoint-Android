package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.WorldHapticCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SharedInWorldTouchGrabCoordinatorTest {

    private data class TouchEvent(
        val phase: String,
        val localId: Long,
        val faceIndex: Int,
        val position: Vec3,
        val uv: Vec3,
        val st: Vec3,
        val normal: Vec3,
        val binormal: Vec3,
    )

    private fun touchablePrim(
        localId: Long = 42L,
        clickAction: Int = ClickAction.TOUCH,
        updateFlags: Long = BeaconClassifier.FLAG_HANDLE_TOUCH,
        parentId: Long = 0L,
        pcode: Int = PCode.PRIM,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = parentId,
        pcode = pcode,
        clickAction = clickAction,
        updateFlags = updateFlags,
    )

    private fun pickHitFor(
        obj: SimObject,
        faceIndex: Int = 2,
        worldPoint: Vec3 = Vec3(10f, 20f, 30f),
        uv: Vec3 = Vec3(0.25f, 0.5f, 0f),
        st: Vec3 = Vec3(0.3f, 0.6f, 0f),
        normal: Vec3 = Vec3(0f, 0f, 1f),
        binormal: Vec3 = Vec3(1f, 0f, 0f),
    ): PickHit = PickHit(
        obj = obj,
        distance = 3f,
        worldPoint = worldPoint,
        localPoint = Vec3.ZERO,
        faceIndex = faceIndex,
        uv = uv,
        st = st,
        normal = normal,
        binormal = binormal,
        isAvatar = obj.isAvatar,
        fullId = obj.fullId,
    )

    @Test
    fun rejectsAvatarsUnscriptedPrimsAndNonTouchClickActions() {
        val objects = mutableMapOf<Long, SimObject>()
        var currentHit: PickHit? = null
        val haptics = mutableListOf<WorldHapticCue>()
        val events = mutableListOf<TouchEvent>()

        val coordinator = SharedInWorldTouchGrabCoordinator(
            isDestroyed = { false },
            isDiagnosticPickMode = { false },
            pickAtScreen = { _, _, _, _ -> currentHit },
            sceneObjectProvider = { objects[it] },
            performHaptic = { _, cue -> haptics += cue },
            beginTouchObject = { id, face, pos, uv, st, n, b ->
                events += TouchEvent("begin", id, face, pos, uv, st, n, b)
                true
            },
            updateTouchObject = { _, _, _, _, _, _, _ -> true },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        // 1. Avatar hit is rejected even if flags are set.
        val avatar = touchablePrim(localId = 1L, pcode = PCode.AVATAR)
        objects[1L] = avatar
        currentHit = pickHitFor(avatar)
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))

        // 2. Unscripted prim (missing FLAG_HANDLE_TOUCH) is rejected.
        val unscripted = touchablePrim(localId = 2L, updateFlags = 0L)
        objects[2L] = unscripted
        currentHit = pickHitFor(unscripted)
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))

        // 3. Non-TOUCH ClickAction (e.g. SIT, PAY) is rejected.
        val sitPrim = touchablePrim(localId = 3L, clickAction = ClickAction.SIT)
        objects[3L] = sitPrim
        currentHit = pickHitFor(sitPrim)
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))

        // 4. Child prim inheriting non-TOUCH ClickAction from non-avatar linkset root is rejected.
        val payRoot = touchablePrim(localId = 4L, clickAction = ClickAction.PAY)
        val childPrim = touchablePrim(localId = 5L, clickAction = ClickAction.TOUCH, parentId = 4L)
        objects[4L] = payRoot
        objects[5L] = childPrim
        currentHit = pickHitFor(childPrim)
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))

        assertTrue(events.isEmpty())
        assertTrue(haptics.isEmpty())
        assertFalse(coordinator.hasActiveGrab)
    }

    @Test
    fun streamsThrottledRepicksAndEmitsSentinelsWhenPointerLeavesGrabbedPrim() {
        val prim = touchablePrim(localId = 42L)
        val otherPrim = touchablePrim(localId = 99L)
        var nowMs = 1_000L
        var pickCount = 0
        var nextHit: PickHit? = pickHitFor(
            obj = prim,
            faceIndex = 1,
            worldPoint = Vec3(1f, 2f, 3f),
            uv = Vec3(0.1f, 0.2f, 0f),
            st = Vec3(0.15f, 0.25f, 0f),
        )
        val haptics = mutableListOf<WorldHapticCue>()
        val events = mutableListOf<TouchEvent>()

        val coordinator = SharedInWorldTouchGrabCoordinator(
            isDestroyed = { false },
            isDiagnosticPickMode = { false },
            pickAtScreen = { _, _, _, _ ->
                pickCount++
                nextHit
            },
            sceneObjectProvider = { if (it == 42L) prim else otherPrim },
            performHaptic = { _, cue -> haptics += cue },
            beginTouchObject = { id, face, pos, uv, st, n, b ->
                events += TouchEvent("begin", id, face, pos, uv, st, n, b)
                true
            },
            updateTouchObject = { id, face, pos, uv, st, n, b ->
                events += TouchEvent("update", id, face, pos, uv, st, n, b)
                true
            },
            endTouchObject = { id, face, pos, uv, st, n, b ->
                events += TouchEvent("end", id, face, pos, uv, st, n, b)
            },
            nowMsProvider = { nowMs },
            updateMinIntervalMs = 50L,
        )

        assertTrue(coordinator.onWorldGrabHold(1080, 1920, 400f, 500f))
        assertTrue(coordinator.hasActiveGrab)
        assertEquals(listOf(WorldHapticCue.GESTURE_START), haptics)
        assertEquals(1, pickCount)
        assertEquals(1, events.size)
        assertEquals("begin", events[0].phase)

        // Move within 50 ms throttle window skips raycast and update completely.
        nowMs = 1_025L
        coordinator.onWorldGrabMove(1080, 1920, 420f, 500f)
        assertEquals(1, pickCount)
        assertEquals(1, events.size)

        // Move at >= 50 ms hits the same prim -> live coordinates streamed.
        nowMs = 1_055L
        nextHit = pickHitFor(
            obj = prim,
            faceIndex = 3,
            worldPoint = Vec3(1.5f, 2.5f, 3.5f),
            uv = Vec3(0.6f, 0.7f, 0f),
            st = Vec3(0.65f, 0.75f, 0f),
            normal = Vec3(0f, 1f, 0f),
            binormal = Vec3(0f, 0f, 1f),
        )
        coordinator.onWorldGrabMove(1080, 1920, 460f, 520f)
        assertEquals(2, pickCount)
        assertEquals(2, events.size)
        assertEquals("update", events[1].phase)
        assertEquals(3, events[1].faceIndex)
        assertEquals(Vec3(0.6f, 0.7f, 0f), events[1].uv)
        assertEquals(Vec3(0.65f, 0.75f, 0f), events[1].st)

        // Move off grabbed prim (hits a different prim) -> sentinel face/texcoord emitted.
        nowMs = 1_110L
        nextHit = pickHitFor(obj = otherPrim, faceIndex = 0)
        coordinator.onWorldGrabMove(1080, 1920, 700f, 520f)
        assertEquals(3, pickCount)
        assertEquals(3, events.size)
        assertEquals("update", events[2].phase)
        assertEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_FACE, events[2].faceIndex)
        assertEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[2].uv)
        assertEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[2].st)
        assertEquals(Vec3(1.5f, 2.5f, 3.5f), events[2].position)
        assertEquals(Vec3.ZERO, events[2].normal)
        assertEquals(Vec3.ZERO, events[2].binormal)

        // Release off-prim sends ObjectDeGrab with sentinels and clears active grab.
        nextHit = null
        coordinator.onWorldGrabUp(1080, 1920, 720f, 520f)
        assertFalse(coordinator.hasActiveGrab)
        assertEquals(4, events.size)
        assertEquals("end", events[3].phase)
        assertEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_FACE, events[3].faceIndex)
        assertEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[3].uv)
        assertEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[3].st)
    }

    @Test
    fun sessionAbortedGrabClearsLocalStateWithoutSendingDuplicateDeGrab() {
        val prim = touchablePrim(localId = 77L)
        var nowMs = 2_000L
        var sessionGrabActive = true
        var endCount = 0

        val coordinator = SharedInWorldTouchGrabCoordinator(
            isDestroyed = { false },
            isDiagnosticPickMode = { false },
            pickAtScreen = { _, _, _, _ -> pickHitFor(prim) },
            sceneObjectProvider = { prim },
            performHaptic = { _, _ -> },
            beginTouchObject = { _, _, _, _, _, _, _ -> true },
            updateTouchObject = { _, _, _, _, _, _, _ ->
                // Simulate RLVa reach violation aborting the grab inside ViewerSession.
                sessionGrabActive = false
                false
            },
            endTouchObject = { _, _, _, _, _, _, _ -> endCount++ },
            isTouchGrabActive = { sessionGrabActive },
            nowMsProvider = { nowMs },
            updateMinIntervalMs = 50L,
        )

        assertTrue(coordinator.onWorldGrabHold(1080, 1920, 300f, 300f))
        assertTrue(coordinator.hasActiveGrab)

        nowMs = 2_060L
        coordinator.onWorldGrabMove(1080, 1920, 350f, 300f)
        assertFalse("Session-aborted grab must clear local tracking", coordinator.hasActiveGrab)

        // Subsequent lift/cancel must not send a second ObjectDeGrab.
        coordinator.onWorldGrabUp(1080, 1920, 350f, 300f)
        coordinator.onWorldGrabCancel()
        assertEquals(0, endCount)
    }

    @Test
    fun rejectsStalePickedIdentityAndDoesNotStreamToRecycledLocalId() {
        val original = touchablePrim()
        val replacement = original.copy(fullId = UUID(1L, original.localId))
        var live: SimObject? = replacement
        var picked = original
        var begins = 0
        var updates = 0
        var ends = 0
        val coordinator = SharedInWorldTouchGrabCoordinator(
            isDestroyed = { false },
            isDiagnosticPickMode = { false },
            pickAtScreen = { _, _, _, _ -> pickHitFor(picked) },
            sceneObjectProvider = { live },
            performHaptic = { _, _ -> },
            beginTouchObject = { _, _, _, _, _, _, _ ->
                begins++
                true
            },
            updateTouchObject = { _, _, _, _, _, _, _ ->
                updates++
                true
            },
            endTouchObject = { _, _, _, _, _, _, _ -> ends++ },
        )
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 300f, 300f))
        live = null
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 300f, 300f))
        assertEquals(0, begins)

        live = original
        assertTrue(coordinator.onWorldGrabHold(1080, 1920, 300f, 300f))
        live = replacement
        picked = replacement
        coordinator.onWorldGrabMove(1080, 1920, 350f, 300f)
        assertFalse(coordinator.hasActiveGrab)
        assertEquals(0, updates)
        assertEquals(1, ends)
        coordinator.onWorldGrabUp(1080, 1920, 350f, 300f)
        assertEquals(1, ends)
    }
}
