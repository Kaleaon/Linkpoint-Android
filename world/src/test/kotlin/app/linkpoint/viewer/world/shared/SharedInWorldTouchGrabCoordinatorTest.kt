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
    fun allowsTouchGrabOnUnscriptedChildPrimOfRootScriptedLinksetAndSendsChildLocalId() {
        val root = touchablePrim(localId = 10L, updateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH)
        val child = touchablePrim(localId = 11L, updateFlags = 0L, parentId = 10L)
        val objects = mapOf(10L to root, 11L to child)
        var nowMs = 1_000L
        var nextHit: PickHit? = pickHitFor(
            obj = child,
            faceIndex = 4,
            worldPoint = Vec3(2f, 4f, 6f),
            uv = Vec3(0.2f, 0.3f, 0f),
            st = Vec3(0.4f, 0.5f, 0f),
        )
        val haptics = mutableListOf<WorldHapticCue>()
        val events = mutableListOf<TouchEvent>()

        val coordinator = SharedInWorldTouchGrabCoordinator(
            isDestroyed = { false },
            isDiagnosticPickMode = { false },
            pickAtScreen = { _, _, _, _ -> nextHit },
            sceneObjectProvider = { objects[it] },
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

        assertTrue(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))
        assertTrue(coordinator.hasActiveGrab)
        assertEquals(listOf(WorldHapticCue.GESTURE_START), haptics)
        assertEquals(1, events.size)
        assertEquals("begin", events[0].phase)
        assertEquals(11L, events[0].localId)
        assertEquals(4, events[0].faceIndex)
        assertEquals(Vec3(2f, 4f, 6f), events[0].position)

        nowMs = 1_060L
        nextHit = pickHitFor(
            obj = child,
            faceIndex = 5,
            worldPoint = Vec3(2.5f, 4.5f, 6.5f),
            uv = Vec3(0.7f, 0.8f, 0f),
            st = Vec3(0.75f, 0.85f, 0f),
        )
        coordinator.onWorldGrabMove(1080, 1920, 520f, 610f)
        assertEquals(2, events.size)
        assertEquals("update", events[1].phase)
        assertEquals(11L, events[1].localId)
        assertEquals(5, events[1].faceIndex)

        coordinator.onWorldGrabUp(1080, 1920, 520f, 610f)
        assertFalse(coordinator.hasActiveGrab)
        assertEquals(3, events.size)
        assertEquals("end", events[2].phase)
        assertEquals(11L, events[2].localId)
        assertEquals(5, events[2].faceIndex)
    }

    @Test
    fun allowsTouchGrabAcrossMultiHopLinksetAndRootScriptedAttachment() {
        val avatar = touchablePrim(localId = 100L, pcode = PCode.AVATAR, updateFlags = 0L)
        val attachRoot = touchablePrim(
            localId = 101L,
            updateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH,
            parentId = 100L,
        )
        val midPrim = touchablePrim(localId = 102L, updateFlags = 0L, parentId = 101L)
        val leafPrim = touchablePrim(localId = 103L, updateFlags = 0L, parentId = 102L)
        val objects = mapOf(
            100L to avatar,
            101L to attachRoot,
            102L to midPrim,
            103L to leafPrim,
        )
        val begunIds = mutableListOf<Long>()

        val coordinator = SharedInWorldTouchGrabCoordinator(
            isDestroyed = { false },
            isDiagnosticPickMode = { false },
            pickAtScreen = { _, _, _, _ -> pickHitFor(leafPrim) },
            sceneObjectProvider = { objects[it] },
            performHaptic = { _, _ -> },
            beginTouchObject = { id, _, _, _, _, _, _ ->
                begunIds += id
                true
            },
            updateTouchObject = { _, _, _, _, _, _, _ -> true },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        assertTrue(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))
        assertTrue(coordinator.hasActiveGrab)
        assertEquals(listOf(103L), begunIds)
    }

    @Test
    fun rejectsMissingParentsFlaggedAvatarParentsAndCyclesInTouchHandlerTraversal() {
        val objects = mutableMapOf<Long, SimObject>()
        var currentHit: PickHit? = null
        val begunIds = mutableListOf<Long>()

        val coordinator = SharedInWorldTouchGrabCoordinator(
            isDestroyed = { false },
            isDiagnosticPickMode = { false },
            pickAtScreen = { _, _, _, _ -> currentHit },
            sceneObjectProvider = { objects[it] },
            performHaptic = { _, _ -> },
            beginTouchObject = { id, _, _, _, _, _, _ ->
                begunIds += id
                true
            },
            updateTouchObject = { _, _, _, _, _, _, _ -> true },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        // 1. Missing parent in sceneObjectProvider is rejected.
        val orphanChild = touchablePrim(localId = 201L, updateFlags = 0L, parentId = 999L)
        objects[201L] = orphanChild
        currentHit = pickHitFor(orphanChild)
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))

        // 2. Unscripted attachment worn on a flagged avatar does not inherit avatar flags.
        val flaggedAvatar = touchablePrim(
            localId = 202L,
            pcode = PCode.AVATAR,
            updateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH,
        )
        val unscriptedAttachment = touchablePrim(localId = 203L, updateFlags = 0L, parentId = 202L)
        objects[202L] = flaggedAvatar
        objects[203L] = unscriptedAttachment
        currentHit = pickHitFor(unscriptedAttachment)
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))

        // 3. Cyclic parent links without FLAG_HANDLE_TOUCH terminate cleanly and are rejected.
        val cycleA = touchablePrim(localId = 204L, updateFlags = 0L, parentId = 205L)
        val cycleB = touchablePrim(localId = 205L, updateFlags = 0L, parentId = 204L)
        objects[204L] = cycleA
        objects[205L] = cycleB
        currentHit = pickHitFor(cycleA)
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))

        // 4. Flagged ancestor beyond MAX_LINKSET_PARENT_HOPS (8 hops) is rejected.
        objects[300L] = touchablePrim(localId = 300L, updateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH)
        for (hop in 1..9) {
            val id = 300L + hop
            objects[id] = touchablePrim(localId = id, updateFlags = 0L, parentId = id - 1L)
        }
        currentHit = pickHitFor(objects.getValue(309L))
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))

        assertTrue(begunIds.isEmpty())
        assertFalse(coordinator.hasActiveGrab)
    }

    @Test
    fun rejectsRemovedAndRecycledLocalIdBeforeStartingRootScriptedGrab() {
        val root = touchablePrim(localId = 10L)
        val child = touchablePrim(localId = 11L, updateFlags = 0L, parentId = 10L)
            .copy(fullId = UUID.randomUUID())
        val replacement = child.copy(fullId = UUID.randomUUID())
        val objects = mutableMapOf(10L to root)
        var hit = pickHitFor(child)
        val started = mutableListOf<Long>()
        val haptics = mutableListOf<WorldHapticCue>()
        val coordinator = SharedInWorldTouchGrabCoordinator(
            isDestroyed = { false },
            isDiagnosticPickMode = { false },
            pickAtScreen = { _, _, _, _ -> hit },
            sceneObjectProvider = { objects[it] },
            performHaptic = { _, cue -> haptics += cue },
            beginTouchObject = { id, _, _, _, _, _, _ ->
                started += id
                true
            },
            updateTouchObject = { _, _, _, _, _, _, _ -> true },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        // The scripted root is still present, but the hit child has been removed.
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))
        // The same local ID now identifies a different UUID, not the picked child.
        objects[11L] = replacement
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))
        // A live prim whose UUID is unknown or nil cannot establish a sustained grab.
        val unknown = replacement.copy(fullId = null)
        objects[11L] = unknown
        hit = pickHitFor(unknown)
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))
        val nil = replacement.copy(fullId = UUID(0L, 0L))
        objects[11L] = nil
        hit = pickHitFor(nil)
        assertFalse(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))
        assertTrue(started.isEmpty())
        assertTrue(haptics.isEmpty())

        // A fresh pick of the replacement is allowed and still sends its child local ID.
        objects[11L] = replacement
        hit = pickHitFor(replacement)
        assertTrue(coordinator.onWorldGrabHold(1080, 1920, 500f, 600f))
        assertEquals(listOf(11L), started)
        assertEquals(listOf(WorldHapticCue.GESTURE_START), haptics)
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
