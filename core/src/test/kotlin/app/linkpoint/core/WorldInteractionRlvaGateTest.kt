package app.linkpoint.core

import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.scene.ClickAction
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
        val otherControllerId = UUID.fromString("88888888-8888-4888-8888-888888888888")

        val _ = h.rlva.processCommand(controllerId, "CollarA", "@edit_sec=n")

        // World prims, self/other attachments, and HUDs are all blocked under @edit_sec=n.
        for (id in listOf(200L, 201L, 300L, 301L, 401L, 500L, 501L)) {
            assertFalse("localId=$id must be blocked by @edit_sec=n", h.gate.canEditObject(localId = id).isAllowed)
        }
        assertFalse(h.gate.requireRlvaEditAllowed(localId = 200L))
        assertEquals(SessionNoticeReason.RlvaEditRestricted, h.emitted.last().typedReason)
        assertFalse(h.gate.requireRlvaEditAllowed(localId = 500L))
        assertEquals(SessionNoticeReason.RlvaEditRestricted, h.emitted.last().typedReason)

        // A different controller granting @edit:<uuid>=add cannot bypass CollarA's @edit_sec=n.
        val _ = h.rlva.processCommand(
            otherControllerId,
            "RelayB",
            "@edit:$worldRootId=add,edit:$selfAttachRootId=add,edit:$hudRootId=add",
        )
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 500L).isAllowed)

        // CollarA granting @edit:<uuid>=add allows the matching prim (and child prims via root).
        val _ = h.rlva.processCommand(
            controllerId,
            "CollarA",
            "@edit:$worldRootId=add,edit:$selfAttachChildId=add,edit:$hudRootId=add",
        )
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 301L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 401L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 500L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 501L).isAllowed)
    }

    @Test
    fun `permissive enforces per-object exception ownership for edit, editworld, and editattach`() {
        val h = Harness()
        populateScene(h)
        val controllerB = UUID.fromString("88888888-8888-4888-8888-888888888888")
        val controllerC = UUID.fromString("99999999-9999-4999-8999-999999999999")

        // Controller A locks @edit=n, @editworld=n, and @editattach=n; Controller B grants exceptions.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@edit=n,editworld=n,editattach=n")
        val _ = h.rlva.processCommand(
            controllerB,
            "RelayB",
            "@edit:$worldRootId=add,editworld:$worldRootId=add,edit:$selfAttachRootId=add,editattach:$selfAttachRootId=add",
        )

        // Without @permissive=n, global cross-object exceptions allow editing.
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 300L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 301L).isAllowed)

        // Activating @permissive=n blocks edits because Controller A did not grant the exceptions.
        val _ = h.rlva.processCommand(controllerC, "LockC", "@permissive=n")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 301L).isAllowed)

        // Granting @editworld on Controller A unlocks the world linkset while leaving attachments blocked.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@editworld:$worldRootId=add")
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)

        // Granting @edit:<uuid>=add on Controller A satisfies both @edit=n and @editattach=n in one composite pass.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@edit:$selfAttachRootId=add")
        assertTrue(h.gate.canEditObject(localId = 300L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 301L).isAllowed)

        // Removing Controller A's exceptions and lifting @permissive=y restores global exception matching.
        val _ = h.rlva.processCommand(
            controllerId,
            "CollarA",
            "@editworld:$worldRootId=rem,edit:$selfAttachRootId=rem",
        )
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 300L).isAllowed)

        val _ = h.rlva.processCommand(controllerC, "LockC", "@permissive=y")
        assertTrue(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 300L).isAllowed)
    }

    @Test
    fun `split linkset root and child exceptions evaluate together and editobj overrides either prim`() {
        val h = Harness()
        populateScene(h)
        val controllerB = UUID.fromString("88888888-8888-4888-8888-888888888888")

        // Controller A locks @edit_sec=n and exempts the linkset root; Controller B locks @edit_sec=n and exempts the child.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@edit_sec=n,edit:$worldRootId=add")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@edit_sec=n,edit:$worldChildId=add")

        // Root prim has only worldRootId as candidate, so Controller B blocks it.
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        // Child prim evaluates [worldChildId, worldRootId] together, satisfying both Controller A and Controller B.
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)

        // Cross-scope & split controllers: Controller A locks @editworld_sec=n and exempts root via @edit;
        // Controller B locks @edit_sec=n and exempts child via @editworld.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@clear")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@clear")
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@editworld_sec=n,edit:$worldRootId=add")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@edit_sec=n,editworld:$worldChildId=add")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 201L).isAllowed)

        // @editattach_sec=n on Controller A blocks HUD/attachment when only Controller B grants @edit:<hud>=add,
        // while allowing the attachment exempted by Controller A.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@clear,editattach_sec=n,editattach:$selfAttachRootId=add")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@clear,edit:$hudRootId=add")
        assertFalse(h.gate.canEditObject(localId = 500L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 501L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 300L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 301L).isAllowed)
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@edit:$hudRootId=add")
        assertTrue(h.gate.canEditObject(localId = 500L).isAllowed)
        assertTrue(h.gate.canEditObject(localId = 501L).isAllowed)

        // @editobj:<childUuid>=n blocks the child prim even when both @edit and @editworld exempt it.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@clear,permissive=n,edit=n,edit:$worldRootId=add,editworld=n,editworld:$worldChildId=add")
        val _ = h.rlva.processCommand(controllerB, "DenierB", "@clear,editobj:$worldChildId=n")
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)

        // @editobj:<rootUuid>=n also blocks the child prim because rootId is part of the candidate set.
        val _ = h.rlva.processCommand(controllerB, "DenierB", "@clear")
        val _ = h.rlva.processCommand(controllerB, "DenierB", "@editobj:$worldRootId=n")
        assertFalse(h.gate.canEditObject(localId = 200L).isAllowed)
        assertFalse(h.gate.canEditObject(localId = 201L).isAllowed)
    }

    @Test
    fun `canEditObject enforces edit_sec, permissive, editworld, and editobj for unloaded sceneObj UUID calls`() {
        val h = Harness()
        val unloadedId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val controllerB = UUID.fromString("88888888-8888-4888-8888-888888888888")

        // Unloaded object defaults to WORLD scope and enforces @edit_sec=n.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@edit_sec=n")
        assertFalse(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        // Cross-object exception is ignored under @edit_sec=n.
        val _ = h.rlva.processCommand(controllerB, "RelayB", "@edit:$unloadedId=add")
        assertFalse(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        // Same-controller @edit:<uuid>=add allows the unloaded UUID.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@edit:$unloadedId=add")
        assertTrue(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        // @editworld=n + @permissive=n blocks unloaded UUID unless the locking controller grants an exception.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@clear,permissive=n,editworld=n")
        val _ = h.rlva.processCommand(controllerB, "RelayB", "@clear,edit:$unloadedId=add,editworld:$unloadedId=add")
        assertFalse(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        val _ = h.rlva.processCommand(controllerId, "CollarA", "@edit:$unloadedId=add")
        assertTrue(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        // @editworld_sec=n enforces per-object exception ownership on unloaded UUID calls too.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@clear,editworld_sec=n")
        assertFalse(h.gate.canEditObject(objectId = unloadedId).isAllowed)
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@editworld:$unloadedId=add")
        assertTrue(h.gate.canEditObject(objectId = unloadedId).isAllowed)

        // @editobj:<uuid>=n overrides the unloaded UUID even when all other locks are exempted.
        val _ = h.rlva.processCommand(controllerB, "DenierB", "@editobj:$unloadedId=n")
        assertFalse(h.gate.canEditObject(objectId = unloadedId).isAllowed)
    }

    @Test
    fun `queryClickAction disabled fast path allows every click action and first-click media`() {
        val h = Harness(ownPos = null, includeSelfAvatar = false)
        populateScene(h)
        val _ = h.rlva.processCommand(controllerId, "Collar", "@interact=n,pay=n,buy=n,edit=n,touchall=n,fartouch:0=n")
        h.rlva.enabled = false

        val allActions = listOf(
            ClickAction.TOUCH,
            ClickAction.SIT,
            ClickAction.BUY,
            ClickAction.PAY,
            ClickAction.OPEN,
            ClickAction.PLAY,
            ClickAction.OPEN_MEDIA,
            ClickAction.ZOOM,
            ClickAction.DISABLED,
            ClickAction.IGNORE,
        )
        for (action in allActions) {
            val decision = h.gate.queryClickAction(clickAction = action, localId = 200L, objectId = worldRootId)
            assertTrue("action=$action should be allowed when RLVa disabled", decision.allowed)
            assertEquals(null, decision.typedReason)
        }
        val mediaDecision = h.gate.queryClickAction(
            clickAction = ClickAction.OPEN_MEDIA,
            localId = 200L,
            objectId = worldRootId,
            isFirstClickMedia = true,
        )
        assertTrue(mediaDecision.allowed)
        assertTrue(h.emitted.isEmpty())
    }

    @Test
    fun `queryClickAction enforces pay, buy, edit, touch, fartouch, and interact without side effects`() {
        val h = Harness(ownPos = Vec3(128f, 128f, 25f))
        populateScene(h)

        // Unrestricted: all actions allowed.
        for (action in listOf(ClickAction.PAY, ClickAction.BUY, ClickAction.OPEN, ClickAction.PLAY, ClickAction.OPEN_MEDIA, ClickAction.ZOOM)) {
            assertTrue(h.gate.queryClickAction(action, localId = 200L, objectId = worldRootId).allowed)
        }
        assertTrue(h.gate.queryClickAction(ClickAction.OPEN_MEDIA, localId = 200L, isFirstClickMedia = true).allowed)

        // @pay=n blocks PAY only.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@pay=n")
        val payBlocked = h.gate.queryClickAction(ClickAction.PAY, localId = 200L)
        assertFalse(payBlocked.allowed)
        assertEquals(SessionNoticeReason.RlvaPayRestricted, payBlocked.typedReason)
        assertTrue(h.gate.queryClickAction(ClickAction.BUY, localId = 200L).allowed)
        assertTrue(h.gate.queryClickAction(ClickAction.ZOOM, localId = 200L).allowed)

        // @buy=n blocks BUY only.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@pay=y,buy=n")
        val buyBlocked = h.gate.queryClickAction(ClickAction.BUY, localId = 200L)
        assertFalse(buyBlocked.allowed)
        assertEquals(SessionNoticeReason.RlvaBuyRestricted, buyBlocked.typedReason)
        assertTrue(h.gate.queryClickAction(ClickAction.PAY, localId = 200L).allowed)
        assertTrue(h.gate.queryClickAction(ClickAction.ZOOM, localId = 200L).allowed)

        // @edit=n blocks OPEN with RlvaEditRestricted while PLAY/OPEN_MEDIA remain allowed.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@buy=y,edit=n")
        val openEditBlocked = h.gate.queryClickAction(ClickAction.OPEN, localId = 200L, objectId = worldRootId)
        assertFalse(openEditBlocked.allowed)
        assertEquals(SessionNoticeReason.RlvaEditRestricted, openEditBlocked.typedReason)
        assertTrue(h.gate.queryClickAction(ClickAction.PLAY, localId = 200L).allowed)
        assertTrue(h.gate.queryClickAction(ClickAction.OPEN_MEDIA, localId = 200L).allowed)

        // @fartouch:0.5=n blocks first-click media, PLAY, OPEN_MEDIA, and OPEN (distance=1.0m > 0.5m), but not ZOOM or PAY/BUY.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit=y,fartouch:0.5=n")
        for (action in listOf(ClickAction.PLAY, ClickAction.OPEN_MEDIA, ClickAction.OPEN)) {
            val d = h.gate.queryClickAction(action, localId = 200L, objectId = worldRootId)
            assertFalse("action=$action should be blocked by @fartouch", d.allowed)
            assertTrue(d.typedReason is SessionNoticeReason.RlvaTouchDistanceExceeded)
        }
        val mediaFarBlocked = h.gate.queryClickAction(
            clickAction = ClickAction.OPEN_MEDIA,
            localId = 200L,
            objectId = worldRootId,
            isFirstClickMedia = true,
        )
        assertFalse(mediaFarBlocked.allowed)
        assertTrue(mediaFarBlocked.typedReason is SessionNoticeReason.RlvaTouchDistanceExceeded)
        assertTrue(h.gate.queryClickAction(ClickAction.ZOOM, localId = 200L).allowed)

        // @touchworld=n blocks first-click media, PLAY, OPEN_MEDIA, OPEN on world objects, but exempts HUDs.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@fartouch:0.5=y,touchworld=n")
        assertEquals(
            SessionNoticeReason.RlvaTouchRestricted,
            h.gate.queryClickAction(ClickAction.OPEN_MEDIA, localId = 200L, isFirstClickMedia = true).typedReason,
        )
        assertEquals(
            SessionNoticeReason.RlvaTouchRestricted,
            h.gate.queryClickAction(ClickAction.PLAY, localId = 200L).typedReason,
        )
        assertTrue(h.gate.queryClickAction(ClickAction.OPEN_MEDIA, localId = 500L, isFirstClickMedia = true).allowed)

        // @interact=n blocks PAY, BUY, OPEN, PLAY, OPEN_MEDIA, and first-click media, while keeping ZOOM allowed.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@touchworld=y,interact=n")
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, h.gate.queryClickAction(ClickAction.PAY, localId = 200L).typedReason)
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, h.gate.queryClickAction(ClickAction.BUY, localId = 200L).typedReason)
        assertEquals(SessionNoticeReason.RlvaEditRestricted, h.gate.queryClickAction(ClickAction.OPEN, localId = 200L).typedReason)
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, h.gate.queryClickAction(ClickAction.PLAY, localId = 200L).typedReason)
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, h.gate.queryClickAction(ClickAction.OPEN_MEDIA, localId = 200L).typedReason)
        assertEquals(
            SessionNoticeReason.RlvaInteractRestricted,
            h.gate.queryClickAction(ClickAction.OPEN_MEDIA, localId = 200L, isFirstClickMedia = true).typedReason,
        )
        assertTrue(h.gate.queryClickAction(ClickAction.ZOOM, localId = 200L).allowed)

        // Side-effect-free guarantee: no ViewerNotice.Error emitted during UI queries.
        assertTrue(h.emitted.isEmpty())
    }

    @Test
    fun `land purchase gate enforces buy, pay, and interact with typed notices and disabled fast path`() {
        val h = Harness()

        assertTrue(h.gate.canBuyLandOrPass().isAllowed)
        assertTrue(h.gate.requireRlvaLandPurchaseAllowed().isAllowed)
        assertTrue(h.emitted.isEmpty())

        // @buy=n blocks with RlvaBuyRestricted.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@buy=n")
        val buyDecision = h.gate.requireRlvaLandPurchaseAllowed()
        assertTrue(buyDecision is WorldInteractionRlvaGate.Decision.Blocked)
        assertEquals(SessionNoticeReason.RlvaBuyRestricted, (buyDecision as WorldInteractionRlvaGate.Decision.Blocked).typedReason)
        assertEquals(SessionNoticeReason.RlvaBuyRestricted, h.emitted.last().typedReason)

        // @pay=n blocks with RlvaPayRestricted when @buy is unrestricted.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@buy=y,pay=n")
        val payDecision = h.gate.requireRlvaLandPurchaseAllowed()
        assertTrue(payDecision is WorldInteractionRlvaGate.Decision.Blocked)
        assertEquals(SessionNoticeReason.RlvaPayRestricted, (payDecision as WorldInteractionRlvaGate.Decision.Blocked).typedReason)
        assertEquals(SessionNoticeReason.RlvaPayRestricted, h.emitted.last().typedReason)

        // @interact=n blocks with RlvaInteractRestricted when @buy and @pay are unrestricted.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@pay=y,interact=n")
        val interactDecision = h.gate.requireRlvaLandPurchaseAllowed()
        assertTrue(interactDecision is WorldInteractionRlvaGate.Decision.Blocked)
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, (interactDecision as WorldInteractionRlvaGate.Decision.Blocked).typedReason)
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, h.emitted.last().typedReason)

        // Disabled RLVa fast path allows immediately even with active restrictions stored.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@buy=n,pay=n,interact=n")
        assertTrue(h.gate.canBuyLandOrPass(rlvaEnabled = false).isAllowed)
        h.rlva.enabled = false
        assertTrue(h.gate.canBuyLandOrPass().isAllowed)
        assertTrue(h.gate.requireRlvaLandPurchaseAllowed().isAllowed)
    }

    @Test
    fun `land edit gate enforces interact, edit, edit_sec, editworld, editobj, uuid exceptions, and disabled fast path`() {
        val h = Harness()
        populateScene(h)
        val unloadedTaskId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        val otherControllerId = UUID.fromString("88888888-8888-4888-8888-888888888888")

        assertTrue(h.gate.canModifyLandOrReturnObjects().isAllowed)
        assertTrue(h.gate.requireRlvaLandEditAllowed().isAllowed)
        assertTrue(h.emitted.isEmpty())

        // @interact=n emits RlvaInteractRestricted.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@interact=n")
        val interactBlocked = h.gate.requireRlvaLandEditAllowed()
        assertTrue(interactBlocked is WorldInteractionRlvaGate.Decision.Blocked)
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, (interactBlocked as WorldInteractionRlvaGate.Decision.Blocked).typedReason)
        assertEquals(SessionNoticeReason.RlvaInteractRestricted, h.emitted.last().typedReason)

        // @edit=n blocks terrain/parcel-wide ops and targeted estate returns with RlvaEditRestricted.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@clear")
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit=n")
        val editBlocked = h.gate.requireRlvaLandEditAllowed()
        assertEquals(SessionNoticeReason.RlvaEditRestricted, (editBlocked as WorldInteractionRlvaGate.Decision.Blocked).typedReason)
        assertEquals(SessionNoticeReason.RlvaEditRestricted, h.emitted.last().typedReason)
        assertFalse(h.gate.canModifyLandOrReturnObjects(localId = 200L).isAllowed)
        assertFalse(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)

        // @edit:<uuid>=add exempts matching target UUID and linkset child via root resolution.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit:$worldRootId=add,edit:$unloadedTaskId=add")
        assertFalse(h.gate.canModifyLandOrReturnObjects().isAllowed)
        assertTrue(h.gate.canModifyLandOrReturnObjects(localId = 200L).isAllowed)
        assertTrue(h.gate.canModifyLandOrReturnObjects(localId = 201L).isAllowed)
        assertTrue(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)

        // @edit_sec=n blocks unless the same controller grants the exception.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@clear")
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit_sec=n")
        val _ = h.rlva.processCommand(otherControllerId, "RelayB", "@edit:$unloadedTaskId=add")
        assertFalse(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit:$unloadedTaskId=add")
        assertTrue(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)

        // @editworld=n blocks land edits and estate returns unless exempted via @editworld:<uuid>=add or @edit:<uuid>=add.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@clear")
        val _ = h.rlva.processCommand(otherControllerId, "RelayB", "@clear")
        val _ = h.rlva.processCommand(controllerId, "Collar", "@editworld=n")
        assertFalse(h.gate.canModifyLandOrReturnObjects().isAllowed)
        assertFalse(h.gate.canModifyLandOrReturnObjects(localId = 200L).isAllowed)
        assertFalse(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit:$worldRootId=add")
        assertTrue(h.gate.canModifyLandOrReturnObjects(localId = 200L).isAllowed)
        assertTrue(h.gate.canModifyLandOrReturnObjects(localId = 201L).isAllowed)
        assertFalse(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)

        // @editworld_sec=n blocks cross-controller exceptions and requires same-controller exemption.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@clear,editworld_sec=n")
        val _ = h.rlva.processCommand(otherControllerId, "RelayB", "@edit:$worldRootId=add,editworld:$unloadedTaskId=add")
        assertFalse(h.gate.canModifyLandOrReturnObjects(localId = 200L).isAllowed)
        assertFalse(h.gate.canModifyLandOrReturnObjects(localId = 201L).isAllowed)
        assertFalse(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit:$worldRootId=add,editworld:$unloadedTaskId=add")
        assertTrue(h.gate.canModifyLandOrReturnObjects(localId = 200L).isAllowed)
        assertTrue(h.gate.canModifyLandOrReturnObjects(localId = 201L).isAllowed)
        assertTrue(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)

        // @editobj:<uuid>=n overrides even when global @edit/@editworld are unrestricted.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@clear")
        val _ = h.rlva.processCommand(controllerId, "Collar", "@editobj:$worldRootId=n,editobj:$unloadedTaskId=n")
        assertTrue(h.gate.canModifyLandOrReturnObjects().isAllowed)
        assertFalse(h.gate.canModifyLandOrReturnObjects(localId = 200L).isAllowed)
        assertFalse(h.gate.canModifyLandOrReturnObjects(localId = 201L).isAllowed)
        assertFalse(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)

        // Disabled RLVa fast path allows immediately with zero scene lookups.
        val _ = h.rlva.processCommand(controllerId, "Collar", "@edit=n,interact=n")
        assertTrue(h.gate.canModifyLandOrReturnObjects(localId = 200L, rlvaEnabled = false).isAllowed)
        h.rlva.enabled = false
        assertTrue(h.gate.canModifyLandOrReturnObjects().isAllowed)
        assertTrue(h.gate.canModifyLandOrReturnObjects(objectId = unloadedTaskId).isAllowed)
        assertTrue(h.gate.requireRlvaLandEditAllowed(localId = 200L).isAllowed)
    }

    @Test
    fun `split controller child and root touch exceptions succeed under sec and permissive across all scopes`() {
        val h = Harness()
        populateScene(h)
        val otherAttachChildId = UUID.fromString("66666666-6666-4666-8666-666666666662")
        h.scene.putForTest(
            SimObject(
                localId = 402L,
                fullId = otherAttachChildId,
                parentId = 401L,
                position = Vec3(0.1f, 0f, 0f),
            ),
        )
        val controllerB = UUID.fromString("88888888-8888-4888-8888-888888888888")
        val denier = UUID.fromString("99999999-9999-4999-8999-999999999999")

        // 1. @touchworld_sec=n split across Controller A (root) and Controller B (child).
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@touchworld_sec=n,touchworld:$worldRootId=add")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@touchworld_sec=n,touchworld:$worldChildId=add")
        assertFalse(h.gate.queryTouchReach(200L).allowed)
        assertTrue(h.gate.queryTouchReach(201L).allowed)

        // 2. @touchattachself_sec=n split across Controller A (root) and Controller B (child via @touchattach).
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@clear")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@clear")
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@touchattachself_sec=n,touchattachself:$selfAttachRootId=add")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@touchattachself_sec=n,touchattach:$selfAttachChildId=add")
        assertFalse(h.gate.queryTouchReach(300L).allowed)
        assertTrue(h.gate.queryTouchReach(301L).allowed)

        // 3. @touchattachother_sec=n split across Controller A (root) and Controller B (child).
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@clear")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@clear")
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@touchattachother_sec=n,touchattachother:$otherAttachRootId=add")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@touchattachother_sec=n,touchattachother:$otherAttachChildId=add")
        assertFalse(h.gate.queryTouchReach(401L).allowed)
        assertTrue(h.gate.queryTouchReach(402L).allowed)

        // 4. @touchhud_sec=n split across Controller A (root) and Controller B (child).
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@clear")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@clear")
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@touchhud_sec=n,touchhud:$hudRootId=add")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@touchhud_sec=n,touchhud:$hudChildId=add")
        assertFalse(h.gate.queryTouchReach(500L).allowed)
        assertTrue(h.gate.queryTouchReach(501L).allowed)

        // 5. @permissive=n with plain restrictions split across controllers for all four scopes.
        val _ = h.rlva.processCommand(controllerId, "CollarA", "@clear")
        val _ = h.rlva.processCommand(controllerB, "CollarB", "@clear")
        val _ = h.rlva.processCommand(
            controllerId,
            "CollarA",
            "@permissive=n," +
                "touchworld=n,touchworld:$worldRootId=add," +
                "touchattachself=n,touchattachself:$selfAttachRootId=add," +
                "touchattachother=n,touchattachother:$otherAttachRootId=add," +
                "touchhud=n,touchhud:$hudRootId=add",
        )
        val _ = h.rlva.processCommand(
            controllerB,
            "CollarB",
            "@touchworld=n,touchworld:$worldChildId=add," +
                "touchattachself=n,touchattachself:$selfAttachChildId=add," +
                "touchattachother=n,touchattachother:$otherAttachChildId=add," +
                "touchhud=n,touchhud:$hudChildId=add",
        )
        assertFalse(h.gate.queryTouchReach(200L).allowed)
        assertTrue(h.gate.queryTouchReach(201L).allowed)
        assertFalse(h.gate.queryTouchReach(300L).allowed)
        assertTrue(h.gate.queryTouchReach(301L).allowed)
        assertFalse(h.gate.queryTouchReach(401L).allowed)
        assertTrue(h.gate.queryTouchReach(402L).allowed)
        assertFalse(h.gate.queryTouchReach(500L).allowed)
        assertTrue(h.gate.queryTouchReach(501L).allowed)

        // 6. Per-prim @touchme=n and @touchthis:<uuid>=n on either child or root override split exceptions.
        val _ = h.rlva.processCommand(worldChildId, "WorldChild", "@touchme=n")
        assertFalse(h.gate.queryTouchReach(201L).allowed)
        val _ = h.rlva.processCommand(worldChildId, "WorldChild", "@clear")
        assertTrue(h.gate.queryTouchReach(201L).allowed)

        val _ = h.rlva.processCommand(worldRootId, "WorldRoot", "@touchme=n")
        assertFalse(h.gate.queryTouchReach(201L).allowed)
        val _ = h.rlva.processCommand(worldRootId, "WorldRoot", "@clear")
        assertTrue(h.gate.queryTouchReach(201L).allowed)

        val _ = h.rlva.processCommand(denier, "Denier", "@touchthis:$hudChildId=n")
        assertFalse(h.gate.queryTouchReach(501L).allowed)
        val _ = h.rlva.processCommand(denier, "Denier", "@clear")
        val _ = h.rlva.processCommand(denier, "Denier", "@touchthis:$hudRootId=n")
        assertFalse(h.gate.queryTouchReach(501L).allowed)
    }
}
