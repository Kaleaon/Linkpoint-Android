package app.linkpoint.viewer.ui

import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WorldQuickTouchSitTest {

    private fun pickHit(
        obj: SimObject,
        distance: Float = 2.0f,
        worldPoint: Vec3 = obj.position,
        fullId: UUID? = obj.fullId,
        faceIndex: Int = 0,
    ): PickHit = PickHit(
        obj = obj,
        distance = distance,
        worldPoint = worldPoint,
        localPoint = Vec3.ZERO,
        faceIndex = faceIndex,
        uv = Vec3(0.5f, 0.5f, 0f),
        isAvatar = false,
        fullId = fullId,
    )

    private fun sceneWith(vararg specs: ObjectSpec): SceneStore {
        val scene = SceneStore()
        for (spec in specs) {
            assertTrue(scene.process(Received(Msg.ObjectUpdateCompressed, ObjectPackets.compressed(spec))).isEmpty())
        }
        return scene
    }

    @Test
    fun clickActionSitDispatchesSitAndSkipsRlvaTouchDistanceLimit() {
        val chairId = UUID(0x100, 1L)
        val scene = sceneWith(
            ObjectSpec(
                localId = 10L,
                fullId = chairId,
                clickAction = ClickAction.SIT,
                position = Vec3(10f, 20f, 30f),
            ),
        )
        val chair = scene.get(10L)!!
        val hit = pickHit(
            obj = chair,
            distance = 12.0f,
            worldPoint = Vec3(10.25f, 20.5f, 30.1f),
        )

        var satTarget: UUID? = null
        var satOffset: Vec3? = null
        var touchCalled = false

        val outcome = dispatchQuickTouch(
            hit = hit,
            liveObj = chair,
            scene = scene,
            label = "Lounge Chair",
            rlvaEnabled = true,
            maxTouchDistanceMeters = 1.5f,
            canSit = true,
            isSeated = false,
            canUnsit = true,
            onSit = { id, offset ->
                satTarget = id
                satOffset = offset
                true
            },
            onTouch = {
                touchCalled = true
                true
            },
        )

        assertEquals(chairId, satTarget)
        val offset = requireNotNull(satOffset)
        assertEquals(0.25f, offset.x, 1e-4f)
        assertEquals(0.5f, offset.y, 1e-4f)
        assertEquals(0.1f, offset.z, 1e-4f)
        assertFalse(touchCalled)
        assertTrue(outcome.performHaptic)
        assertEquals("Sitting on Lounge Chair", outcome.bannerMessage)
    }

    @Test
    fun childPrimWithTouchInheritsParentClickActionSit() {
        val rootId = UUID(0x200, 1L)
        val cushionId = UUID(0x200, 2L)
        val scene = sceneWith(
            ObjectSpec(
                localId = 20L,
                fullId = rootId,
                clickAction = ClickAction.SIT,
                position = Vec3(5f, 5f, 5f),
            ),
            ObjectSpec(
                localId = 21L,
                fullId = cushionId,
                parent = 20L,
                clickAction = ClickAction.TOUCH,
                position = Vec3(0f, 0f, 0.5f),
            ),
        )
        val cushion = scene.get(21L)!!
        assertEquals(ClickAction.SIT, resolveEffectiveClickAction(cushion, scene))

        val hit = pickHit(obj = cushion, worldPoint = Vec3(5f, 5f, 5.5f))
        var satTarget: UUID? = null
        var touchCalled = false

        val outcome = dispatchQuickTouch(
            hit = hit,
            liveObj = cushion,
            scene = scene,
            label = "Sofa Cushion",
            rlvaEnabled = false,
            maxTouchDistanceMeters = null,
            canSit = true,
            isSeated = false,
            canUnsit = true,
            onSit = { id, _ ->
                satTarget = id
                true
            },
            onTouch = {
                touchCalled = true
                true
            },
        )

        assertEquals(cushionId, satTarget)
        assertFalse(touchCalled)
        assertEquals("Sitting on Sofa Cushion", outcome.bannerMessage)
    }

    @Test
    fun childPrimExplicitNonTouchOverridesParentClickAction() {
        val scene = sceneWith(
            ObjectSpec(
                localId = 30L,
                fullId = UUID(0x300, 1L),
                clickAction = ClickAction.SIT,
                position = Vec3.ZERO,
            ),
            ObjectSpec(
                localId = 31L,
                fullId = UUID(0x300, 2L),
                parent = 30L,
                clickAction = ClickAction.PAY,
                position = Vec3(0f, 0f, 1f),
            ),
        )
        val child = scene.get(31L)!!
        assertEquals(ClickAction.PAY, resolveEffectiveClickAction(child, scene))
    }

    @Test
    fun rlvaSitBlockAndSeatedUnsitBlockShowDistinctBannerMessages() {
        val seatId = UUID(0x400, 1L)
        val seat = SimObject(localId = 40L, fullId = seatId, clickAction = ClickAction.SIT)
        val scene = SceneStore()
        val hit = pickHit(obj = seat)

        val sitBlocked = dispatchQuickTouch(
            hit = hit,
            liveObj = seat,
            scene = scene,
            label = "Bench",
            rlvaEnabled = true,
            maxTouchDistanceMeters = null,
            canSit = false,
            isSeated = false,
            canUnsit = true,
            onSit = { _, _ -> false },
            onTouch = { error("touchObject must not be called when sitTargetId is non-null") },
        )

        val unsitBlocked = dispatchQuickTouch(
            hit = hit,
            liveObj = seat,
            scene = scene,
            label = "Bench",
            rlvaEnabled = true,
            maxTouchDistanceMeters = null,
            canSit = true,
            isSeated = true,
            canUnsit = false,
            onSit = { _, _ -> false },
            onTouch = { error("touchObject must not be called when sitTargetId is non-null") },
        )

        assertEquals("Sit blocked by RLVa", sitBlocked.bannerMessage)
        assertEquals("Stand blocked by RLVa", unsitBlocked.bannerMessage)
        assertNotEquals(sitBlocked.bannerMessage, unsitBlocked.bannerMessage)
    }

    @Test
    fun sitWithoutTargetUuidFallsBackToTouchObject() {
        val noUuidSeat = SimObject(localId = 50L, fullId = null, clickAction = ClickAction.SIT)
        val scene = SceneStore()
        val hit = pickHit(obj = noUuidSeat, fullId = null, faceIndex = 2)

        var sitCalled = false
        var touchCalled = false
        val outcome = dispatchQuickTouch(
            hit = hit,
            liveObj = noUuidSeat,
            scene = scene,
            label = "Object #50",
            rlvaEnabled = false,
            maxTouchDistanceMeters = null,
            canSit = true,
            isSeated = false,
            canUnsit = true,
            onSit = { _, _ ->
                sitCalled = true
                true
            },
            onTouch = {
                touchCalled = true
                true
            },
        )

        assertFalse(sitCalled)
        assertTrue(touchCalled)
        assertEquals("Touched Object #50 · Face 2", outcome.bannerMessage)
    }

    @Test
    fun touchActionStillEnforcesRlvaMaxTouchDistance() {
        val button = SimObject(localId = 60L, fullId = UUID(0x600, 1L), clickAction = ClickAction.TOUCH)
        val scene = SceneStore()
        val hit = pickHit(obj = button, distance = 5.0f)

        var touchCalled = false
        val outcome = dispatchQuickTouch(
            hit = hit,
            liveObj = button,
            scene = scene,
            label = "Button",
            rlvaEnabled = true,
            maxTouchDistanceMeters = 1.5f,
            canSit = true,
            isSeated = false,
            canUnsit = true,
            onSit = { _, _ -> error("sitOn must not be called for ClickAction.TOUCH") },
            onTouch = {
                touchCalled = true
                true
            },
        )

        assertFalse(touchCalled)
        assertFalse(outcome.performHaptic)
        assertTrue(outcome.bannerMessage.startsWith("Too far to touch"))
    }
}
