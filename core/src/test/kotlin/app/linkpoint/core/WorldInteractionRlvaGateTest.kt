package app.linkpoint.core

import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WorldInteractionRlvaGateTest {

    private val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherAvatarId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333333")

    private val worldRootId = UUID.fromString("44444444-4444-4444-8444-444444444441")
    private val worldChildId = UUID.fromString("44444444-4444-4444-8444-444444444442")
    private val selfAttachRootId = UUID.fromString("55555555-5555-4555-8555-555555555551")
    private val selfAttachChildId = UUID.fromString("55555555-5555-4555-8555-555555555552")
    private val otherAttachRootId = UUID.fromString("66666666-6666-4666-8666-666666666661")
    private val hudRootId = UUID.fromString("77777777-7777-4777-8777-777777777771")
    private val hudChildId = UUID.fromString("77777777-7777-4777-8777-777777777772")

    private class Harness(
        var ownPos: Vec3? = Vec3(128f, 128f, 25f),
        includeSelfAvatar: Boolean = true,
    ) {
        val rlva = RlvaEngine()
        val scene = SceneStore()
        val emitted = mutableListOf<ViewerNotice.Error>()
        val selfAvatar = if (includeSelfAvatar) {
            SimObject(
                localId = 100L,
                fullId = UUID.fromString("11111111-1111-4111-8111-111111111111"),
                pcode = PCode.AVATAR,
                position = ownPos ?: Vec3.ZERO,
            )
        } else {
            null
        }
        val gate = WorldInteractionRlvaGate(
            rlva = rlva,
            scene = scene,
            resolveSelfAvatarAndPosition = { selfAvatar to ownPos },
            emitNotice = { emitted += it },
        )

        init {
            rlva.enabled = true
            selfAvatar?.let { scene.putForTest(it) }
        }
    }

    private fun populateScene(h: Harness) {
        h.scene.putForTest(SimObject(localId = 200L, fullId = worldRootId, position = Vec3(129f, 128f, 25f)))
        h.scene.putForTest(SimObject(localId = 201L, fullId = worldChildId, parentId = 200L, position = Vec3(0.2f, 0f, 0f)))
        h.scene.putForTest(SimObject(localId = 300L, fullId = selfAttachRootId, parentId = 100L, attachmentPoint = 1, position = Vec3.ZERO))
        h.scene.putForTest(SimObject(localId = 301L, fullId = selfAttachChildId, parentId = 300L, position = Vec3(0.1f, 0f, 0f)))
        h.scene.putForTest(SimObject(localId = 400L, fullId = otherAvatarId, pcode = PCode.AVATAR, position = Vec3(129f, 128f, 25f)))
        h.scene.putForTest(SimObject(localId = 401L, fullId = otherAttachRootId, parentId = 400L, attachmentPoint = 1, position = Vec3.ZERO))
        h.scene.putForTest(SimObject(localId = 500L, fullId = hudRootId, parentId = 100L, attachmentPoint = 35, position = Vec3.ZERO))
        h.scene.putForTest(SimObject(localId = 501L, fullId = hudChildId, parentId = 500L, position = Vec3(0.1f, 0f, 0f)))
    }

    @Test
    fun `disabled rlva fast path allows all touch and edit checks`() {
        val h = Harness(ownPos = null, includeSelfAvatar = false)
        populateScene(h)
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchall=n,fartouch:0=n,edit=n")
        h.rlva.enabled = false

        assertTrue(h.gate.queryTouchReach(200L).allowed)
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.rlva.canTouchWorld(worldRootId))
        assertTrue(h.rlva.canTouchAttach())
        assertTrue(h.rlva.canTouchAttachSelf(selfAttachRootId))
        assertTrue(h.rlva.canTouchAttachOther(otherAttachRootId))
        assertTrue(h.rlva.canTouchThis(worldRootId))
        assertTrue(h.rlva.canEdit())
        assertTrue(h.rlva.canEditObject(worldRootId))
    }

    @Test
    fun `touchall blocks world, attachments, and huds across root and child prims`() {
        val h = Harness()
        populateScene(h)
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchall=n")

        for (id in listOf(200L, 201L, 300L, 301L, 401L, 500L, 501L)) {
            val reach = h.gate.queryTouchReach(id)
            assertFalse("localId=$id must be blocked by @touchall=n", reach.allowed)
            assertEquals(RlvaTouchBlockReason.TOUCH_RESTRICTED, reach.blockReason)
        }
    }

    @Test
    fun `touchworld blocks world prims and honors per-object uuid exceptions on root or child`() {
        val h = Harness()
        populateScene(h)
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchworld=n")

        assertFalse(h.gate.queryTouchReach(200L).allowed)
        assertFalse(h.gate.queryTouchReach(201L).allowed)
        // Attachments and HUDs remain touchable under @touchworld=n.
        assertTrue(h.gate.queryTouchReach(300L).allowed)
        assertTrue(h.gate.queryTouchReach(401L).allowed)
        assertTrue(h.gate.queryTouchReach(500L).allowed)

        // Exempting the linkset root allows both root and child prims.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchworld:$worldRootId=add")
        assertTrue(h.gate.queryTouchReach(200L).allowed)
        assertTrue(h.gate.queryTouchReach(201L).allowed)
    }

    @Test
    fun `touchattach, touchattachself, touchattachother, and touchthis enforce target classification`() {
        val h = Harness()
        populateScene(h)

        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchattachself=n")
        assertFalse(h.gate.queryTouchReach(300L).allowed)
        assertFalse(h.gate.queryTouchReach(301L).allowed)
        assertTrue(h.gate.queryTouchReach(401L).allowed)
        assertTrue(h.gate.queryTouchReach(200L).allowed)
        assertTrue(h.gate.queryTouchReach(500L).allowed)

        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchattachself=y,touchattachother=n")
        assertTrue(h.gate.queryTouchReach(300L).allowed)
        assertFalse(h.gate.queryTouchReach(401L).allowed)
        assertTrue(h.gate.queryTouchReach(200L).allowed)

        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchattachother=y,touchattach=n")
        assertFalse(h.rlva.canTouchAttach())
        assertFalse(h.gate.queryTouchReach(300L).allowed)
        assertFalse(h.gate.queryTouchReach(401L).allowed)
        assertTrue(h.gate.queryTouchReach(200L).allowed)
        assertTrue(h.gate.queryTouchReach(500L).allowed)

        // @touchthis:<uuid>=n overrides even unrestricted targets and HUDs.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchattach=y,touchthis:$worldRootId=n,touchthis:$hudRootId=n")
        assertFalse(h.gate.queryTouchReach(200L).allowed)
        assertFalse(h.gate.queryTouchReach(201L).allowed)
        assertFalse(h.gate.queryTouchReach(500L).allowed)
        assertFalse(h.gate.queryTouchReach(501L).allowed)
        assertTrue(h.gate.queryTouchReach(300L).allowed)
    }

    @Test
    fun `fartouch fails closed when avatar or target position is null while exempting hud and self-attachments`() {
        val h = Harness(ownPos = null, includeSelfAvatar = true)
        populateScene(h)
        val _ = h.rlva.processCommand(controllerId, "Collar", "@fartouch:0=n")

        // World object and other-avatar attachment must fail closed with MISSING_POSITION.
        val worldReach = h.gate.queryTouchReach(200L, Vec3(129f, 128f, 25f))
        assertFalse("Missing ownPos must fail closed under @fartouch", worldReach.allowed)
        assertEquals(RlvaTouchBlockReason.MISSING_POSITION, worldReach.blockReason)

        val otherAttachReach = h.gate.queryTouchReach(401L, Vec3(129f, 128f, 25f))
        assertFalse("Other attachment with missing ownPos must fail closed", otherAttachReach.allowed)
        assertEquals(RlvaTouchBlockReason.MISSING_POSITION, otherAttachReach.blockReason)

        // Unknown object (not in SceneStore) with Vec3.ZERO position fails closed even when ownPos is known.
        h.ownPos = Vec3(128f, 128f, 25f)
        val missingTargetReach = h.gate.queryTouchReach(9999L, Vec3.ZERO)
        assertFalse("Missing targetPos must fail closed under @fartouch", missingTargetReach.allowed)
        assertEquals(RlvaTouchBlockReason.MISSING_POSITION, missingTargetReach.blockReason)
        assertFalse(h.gate.checkTouchAllowed(9999L, Vec3.ZERO))
        assertEquals(SessionNoticeReason.RlvaTouchRestricted, h.emitted.last().typedReason)

        // HUD and self-attachments remain exempt from @fartouch, but NOT from @touchhud=n or @touchattachself=n.
        h.ownPos = null
        assertTrue(h.gate.queryTouchReach(500L).allowed)
        assertTrue(h.gate.queryTouchReach(300L).allowed)
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchhud=n,touchattachself=n")
        assertFalse(h.gate.queryTouchReach(500L).allowed)
        assertEquals(RlvaTouchBlockReason.TOUCH_RESTRICTED, h.gate.queryTouchReach(500L).blockReason)
        assertFalse(h.gate.queryTouchReach(300L).allowed)
        assertEquals(RlvaTouchBlockReason.TOUCH_RESTRICTED, h.gate.queryTouchReach(300L).blockReason)
    }

    @Test
    fun `edit and editobj enforce global locks, uuid exceptions, and linkset root resolution`() {
        val h = Harness()
        populateScene(h)

        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit=n")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.requireRlvaEditAllowed(localId = 200L))
        assertEquals(SessionNoticeReason.RlvaEditRestricted, h.emitted.last().typedReason)

        // Exempting the linkset root allows editing both root and child prims.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit:$worldRootId=add")
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)

        // Per-object @editobj:<uuid>=n overrides even when global @edit=n is lifted.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit=y,editobj:$worldRootId=n")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 300L).isAllowed)
    }

    @Test
    fun `touchhud honors parameterized n and add exceptions on root and child while touchthis enforces per-hud blocks`() {
        val h = Harness()
        populateScene(h)

        // Global @touchhud=n blocks both root and child prims.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchhud=n")
        assertFalse(h.gate.queryTouchReach(500L).allowed)
        assertFalse(h.gate.queryTouchReach(501L).allowed)
        assertEquals(RlvaTouchBlockReason.TOUCH_RESTRICTED, h.gate.queryTouchReach(501L).blockReason)

        // @touchhud:<rootUuid>=n acts as a canonical allow exception for both root and child prims.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchhud:$hudRootId=n")
        assertTrue(h.gate.queryTouchReach(500L).allowed)
        assertTrue(h.gate.queryTouchReach(501L).allowed)

        // Cross-alias @touchhud:<rootUuid>=rem clears the =n exception, and @touchhud:<childUuid>=n exempts only the child prim.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchhud:$hudRootId=rem,touchhud:$hudChildId=n")
        assertFalse(h.gate.queryTouchReach(500L).allowed)
        assertTrue(h.gate.queryTouchReach(501L).allowed)

        // Cross-alias @touchhud:<childUuid>=y clears it, and @touchhud:<rootUuid>=add permits touching both root and child prims.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchhud:$hudChildId=y,touchhud:$hudRootId=add")
        assertTrue(h.gate.queryTouchReach(500L).allowed)
        assertTrue(h.gate.queryTouchReach(501L).allowed)

        // @touchthis:<childUuid>=n overrides the root @touchhud exception for that child prim.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchthis:$hudChildId=n")
        assertTrue(h.gate.queryTouchReach(500L).allowed)
        assertFalse(h.gate.queryTouchReach(501L).allowed)
        assertEquals(RlvaTouchBlockReason.TOUCH_RESTRICTED, h.gate.queryTouchReach(501L).blockReason)
    }

    @Test
    fun `engine records APPLIED for pay, buy, interact, editworld, editattach, and touchme and clears on clear`() {
        val h = Harness()
        val commands = listOf("pay", "buy", "interact", "editworld", "editattach", "touchme")
        for (cmd in commands) {
            val _ = h.rlva.processCommand(controllerId, "Collar", "@$cmd=n")
            val last = h.rlva.auditLog().last()
            assertEquals("Expected APPLIED for @$cmd=n", app.linkpoint.core.tools.RlvaAuditOutcome.APPLIED, last.outcome)
        }
        assertFalse(h.rlva.canPay())
        assertFalse(h.rlva.canBuy())
        assertFalse(h.rlva.canInteract())
        assertFalse(h.rlva.canEdit())
        assertFalse(h.rlva.canEditWorld(worldRootId))
        assertFalse(h.rlva.canEditAttach(selfAttachRootId))
        assertFalse(h.rlva.canTouchMe(controllerId))

        val _ = h.rlva.processCommand(controllerId, "Collar", "@clear")
        assertTrue(h.rlva.canPay())
        assertTrue(h.rlva.canBuy())
        assertTrue(h.rlva.canInteract())
        assertTrue(h.rlva.canEdit())
        assertTrue(h.rlva.canEditWorld(worldRootId))
        assertTrue(h.rlva.canEditAttach(selfAttachRootId))
        assertTrue(h.rlva.canTouchMe(controllerId))
    }

    @Test
    fun `canEditObject separates world prims from attachments for editworld and editattach with uuid exceptions`() {
        val h = Harness()
        populateScene(h)

        // @editworld=n blocks world prims (root + child) while leaving attachments and HUDs editable.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@editworld=n")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 300L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 301L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 401L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 500L).isAllowed)

        // @editworld:<rootUuid>=add exempts the world linkset.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@editworld:$worldRootId=add")
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)

        // @editattach=n blocks worn attachments and HUDs while leaving world prims editable.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@clear")
        val _ = h.rlva.processCommand(controllerId, "Collar", "@editattach=n")
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 301L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 401L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 500L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 501L).isAllowed)

        // @editattach:<rootUuid>=add exempts that attachment root and its child prims.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@editattach:$selfAttachRootId=add")
        assertTrue(h.gate.canEditObject(localId = 300L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 301L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 500L).isAllowed)

        // @interact=n blocks both world and attachment edits.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@clear")
        val _ = h.rlva.processCommand(controllerId, "Collar", "@interact=n")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)
        assertFalse(h.gate.requireRlvaEditAllowed(localId = 200L))
        assertEquals(SessionNoticeReason.RlvaEditRestricted, h.emitted.last().typedReason)
    }

    @Test
    fun `queryTouchReach blocks touches on object issuing touchme while allowing other objects`() {
        val h = Harness()
        populateScene(h)

        // World root issues @touchme=n -> blocks touching world root and its child prim, allows attachments/HUD.
        val _ = h.rlva.processCommand(worldRootId, "Locked Box", "@touchme=n")
        val rootReach = h.gate.queryTouchReach(200L)
        assertFalse(rootReach.allowed)
        assertEquals(RlvaTouchBlockReason.TOUCH_RESTRICTED, rootReach.blockReason)
        assertFalse(h.gate.queryTouchReach(201L).allowed)
        assertTrue(h.gate.queryTouchReach(300L).allowed)
        assertTrue(h.gate.queryTouchReach(401L).allowed)
        assertTrue(h.gate.queryTouchReach(500L).allowed)

        // Child prim issuing @touchme=n blocks only that child prim, not other objects.
        val _ = h.rlva.processCommand(worldRootId, "Locked Box", "@clear")
        val _ = h.rlva.processCommand(selfAttachChildId, "Locked Button", "@touchme=n")
        assertTrue(h.gate.queryTouchReach(200L).allowed)
        assertTrue(h.gate.queryTouchReach(300L).allowed)
        assertFalse(h.gate.queryTouchReach(301L).allowed)

        // @interact=n blocks all touches.
        val _ = h.rlva.processCommand(selfAttachChildId, "Locked Button", "@clear")
        val _ = h.rlva.processCommand(controllerId, "Collar", "@interact=n")
        assertFalse(h.gate.queryTouchReach(200L).allowed)
        assertFalse(h.gate.queryTouchReach(300L).allowed)
        assertFalse(h.gate.queryTouchReach(500L).allowed)
    }

    @Test
    fun `commerce gates enforce pay, buy, and interact with typed reasons and opt-in fast path`() {
        val h = Harness()

        assertTrue(h.gate.canPay().isAllowed)
        assertTrue(h.gate.canBuyObject().isAllowed)

        val _ = h.rlva.processCommand(controllerId, "Collar", "@pay=n")
        val payBlocked = h.gate.requireRlvaPayAllowed()
        assertTrue(payBlocked is WorldInteractionRlvaGate.Decision.Blocked)
        assertEquals(SessionNoticeReason.RlvaPayRestricted, (payBlocked as WorldInteractionRlvaGate.Decision.Blocked).typedReason)
        assertEquals(SessionNoticeReason.RlvaPayRestricted, h.emitted.last().typedReason)
        assertTrue(h.gate.canBuyObject().isAllowed)

        val _ = h.rlva.processCommand(controllerId, "Collar", "@pay=y,buy=n")
        assertTrue(h.gate.canPay().isAllowed)
        val buyBlocked = h.gate.requireRlvaBuyAllowed()
        assertTrue(buyBlocked is WorldInteractionRlvaGate.Decision.Blocked)
        assertEquals(SessionNoticeReason.RlvaBuyRestricted, (buyBlocked as WorldInteractionRlvaGate.Decision.Blocked).typedReason)
        assertEquals(SessionNoticeReason.RlvaBuyRestricted, h.emitted.last().typedReason)

        val _ = h.rlva.processCommand(controllerId, "Collar", "@buy=y,interact=n")
        val payByInteract = h.gate.requireRlvaPayAllowed()
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, (payByInteract as WorldInteractionRlvaGate.Decision.Blocked).typedReason)
        val buyByInteract = h.gate.requireRlvaBuyAllowed()
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, (buyByInteract as WorldInteractionRlvaGate.Decision.Blocked).typedReason)

        // Disabled RLVa fast path allows commerce even with restrictions stored.
        h.rlva.enabled = false
        assertTrue(h.gate.canPay().isAllowed)
        assertTrue(h.gate.canBuyObject().isAllowed)
    }

    @Test
    fun `edit_sec blocks world prims, attachments, and huds and requires same-controller exception`() {
        val h = Harness()
        populateScene(h)
        val otherControllerId = UUID.fromString("88888888-8888-4888-8888-888888888881")

        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit_sec=n")

        // World prims, self attachments, other attachments, and HUDs are all blocked.
        for (id in listOf(200L, 201L, 300L, 301L, 401L, 500L, 501L)) {
            assertFalse("localId=$id must be blocked by @edit_sec=n", h.gate.canEditObject(localId = id).isAllowed)
        }
        assertFalse(h.gate.requireRlvaEditAllowed(localId = 200L))
        assertEquals(SessionNoticeReason.RlvaEditRestricted, h.emitted.last().typedReason)
        assertFalse(h.gate.requireRlvaEditAllowed(localId = 500L))
        assertEquals(SessionNoticeReason.RlvaEditRestricted, h.emitted.last().typedReason)

        // An exception from a different controller cannot bypass @edit_sec=n.
        val _ = h.rlva.processCommand(
            otherControllerId,
            "OtherRelay",
            "@edit:$worldRootId=add,edit:$selfAttachRootId=add,edit:$hudRootId=add",
        )
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 500L).isAllowed)

        // Same-controller @edit:<rootUuid>=add unlocks that linkset / attachment / HUD only.
        val _ = h.rlva.processCommand(
            controllerId,
            "Collar",
            "@edit:$worldRootId=add,edit:$hudRootId=add",
        )
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 500L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 501L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 401L).isAllowed)
    }

    @Test
    fun `permissive enforces per-object exception ownership across edit, editworld, and editattach`() {
        val h = Harness()
        populateScene(h)
        val controllerA = controllerId
        val controllerB = UUID.fromString("88888888-8888-4888-8888-888888888882")

        // Without @permissive=n, Controller B's exception unlocks Controller A's plain locks.
        val _ = h.rlva.processCommand(controllerA, "CollarA", "@edit=n,editworld=n,editattach=n")
        val _ = h.rlva.processCommand(
            controllerB,
            "RelayB",
            "@edit:$worldRootId=add,editworld:$worldRootId=add,edit:$selfAttachRootId=add,editattach:$selfAttachRootId=add",
        )
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 300L).isAllowed)

        // Activating @permissive=n isolates exceptions to the locking controller.
        val _ = h.rlva.processCommand(controllerA, "CollarA", "@permissive=n")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 301L).isAllowed)

        // Controller A granting only @edit:<worldRootId>=add is still blocked by its own @editworld=n.
        val _ = h.rlva.processCommand(controllerA, "CollarA", "@edit:$worldRootId=add")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)

        // Controller A granting @editworld:<worldRootId>=add satisfies both locks for the world linkset.
        val _ = h.rlva.processCommand(controllerA, "CollarA", "@editworld:$worldRootId=add")
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)

        // Controller A granting @edit and @editattach exceptions unlocks the attachment.
        val _ = h.rlva.processCommand(controllerA, "CollarA", "@edit:$selfAttachRootId=add,editattach:$selfAttachRootId=add")
        assertTrue(h.gate.canEditObject(localId = 300L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 301L).isAllowed)
    }

    @Test
    fun `split linkset root and child exceptions evaluate together and editobj overrides either prim`() {
        val h = Harness()
        populateScene(h)
        val controllerA = controllerId
        val controllerB = UUID.fromString("88888888-8888-4888-8888-888888888883")

        // Controller A locks with @edit_sec=n and exempts the linkset root;
        // Controller B locks with @edit_sec=n and exempts the child prim.
        val _ = h.rlva.processCommand(controllerA, "CollarA", "@edit_sec=n,edit:$worldRootId=add")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@edit_sec=n,edit:$worldChildId=add")

        // Editing the root prim fails because Controller B only exempted the child prim.
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        // Editing the child prim succeeds because every locking controller exempts at least one candidate UUID.
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)

        // Split behaviour exceptions: @edit exempts root while @editworld exempts child.
        h.rlva.clearAll()
        val _ = h.rlva.processCommand(controllerA, "CollarA", "@edit=n,edit:$worldRootId=add,editworld=n,editworld:$worldChildId=add")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)

        // @editobj:<childUuid>=n overrides the exemptions on the child prim.
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@editobj:$worldChildId=n")
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)

        // @editobj:<rootUuid>=n overrides the exemptions on both root and child prims.
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@editobj:$worldChildId=y,editobj:$worldRootId=n")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)
    }

    @Test
    fun `unloaded sceneObj uuid calls enforce edit_sec, permissive, editworld, and editobj`() {
        val h = Harness()
        val unloadedId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val otherController = UUID.fromString("88888888-8888-4888-8888-888888888884")

        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit_sec=n")
        assertFalse(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        // Cross-object exception is ignored under @edit_sec=n.
        val _ = h.rlva.processCommand(otherController, "Other", "@edit:$unloadedId=add")
        assertFalse(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        // Same-controller exception allows editing the unloaded world object.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit:$unloadedId=add")
        assertTrue(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        // Unloaded targets classify as WORLD_OBJECT so @editworld=n + @permissive=n apply.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@editworld=n,permissive=n")
        val _ = h.rlva.processCommand(otherController, "Other", "@editworld:$unloadedId=add")
        assertFalse(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        val _ = h.rlva.processCommand(controllerId, "Collar", "@editworld:$unloadedId=add")
        assertTrue(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        // @editobj:<uuid>=n overrides all exceptions for the unloaded UUID.
        val _ = h.rlva.processCommand(otherController, "Other", "@editobj:$unloadedId=n")
        assertFalse(h.gate.canEditObject(objectId = unloadedId).isAllowed)
    }
}
