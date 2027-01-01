package app.linkpoint.core

import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RlvaReachQueryTest {

    private fun newSessionWithSelfAvatar(avatarPos: Vec3 = Vec3(128f, 128f, 25f)): Pair<ViewerSession, CoroutineScope> {
        val scope = liveIoTestScope()
        val session = createTestViewerSession(
            http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val agentId = UUID(0xAAAA_0001L, 0x1L)
        session.agentIdBacking = agentId
        session.setAgentPositionForTest(avatarPos)
        session.scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = agentId,
                pcode = PCode.AVATAR,
                position = avatarPos,
            ),
        )
        session.setRlvaEnabled(true)
        return session to scope
    }

    @Test
    fun `third person orbit allows nearby chair while alt-cam blocks distant chair`() {
        val (session, scope) = newSessionWithSelfAvatar(Vec3(128f, 128f, 25f))
        try {
            val controllerId = UUID(0xBBBB_0001L, 1L)
            val _ = session.rlva.processCommand(controllerId, "Collar", "@fartouch=n,sittp=n")

            val nearChairId = UUID(0xCCCC_0001L, 1L)
            val nearChair = SimObject(
                localId = 201L,
                fullId = nearChairId,
                position = Vec3(129.0f, 128f, 25f), // 1.0 m from avatar
            )
            val farChairId = UUID(0xCCCC_0002L, 2L)
            val farChair = SimObject(
                localId = 202L,
                fullId = farChairId,
                position = Vec3(138.0f, 128f, 25f), // 10.0 m from avatar
            )
            session.scene.putForTest(nearChair)
            session.scene.putForTest(farChair)

            // Nearby object (1.0 m from avatar) is allowed under 1.5 m limit regardless of camera distance.
            val nearTouch = session.queryRlvaTouchReach(nearChair.localId, nearChair.position)
            assertTrue("Nearby object must be touchable under 1.5 m limit", nearTouch.allowed)
            assertFalse(nearTouch.blockedByRlva)
            assertEquals(1.5f, nearTouch.maxDistanceMeters ?: -1f, 1e-4f)
            assertEquals(1.0f, nearTouch.avatarDistanceMeters ?: -1f, 1e-3f)

            val nearSit = session.queryRlvaSitReach(nearChairId)
            assertTrue("Nearby object must be sittable under 1.5 m limit", nearSit.allowed)
            assertFalse(nearSit.blockedByRlva)
            assertFalse(nearSit.blockedByDistance)
            assertEquals(1.5f, nearSit.maxDistanceMeters ?: -1f, 1e-4f)

            // Distant object (10.0 m from avatar) is blocked even if camera alt-cams close to it.
            val farTouch = session.queryRlvaTouchReach(farChair.localId, farChair.position)
            assertFalse("Distant object must be blocked by @fartouch", farTouch.allowed)
            assertTrue(farTouch.blockedByRlva)
            assertEquals(1.5f, farTouch.maxDistanceMeters ?: -1f, 1e-4f)
            assertEquals(10.0f, farTouch.avatarDistanceMeters ?: -1f, 1e-3f)

            val farSit = session.queryRlvaSitReach(farChairId)
            assertFalse("Distant object must be blocked by @sittp", farSit.allowed)
            assertTrue(farSit.blockedByRlva)
            assertTrue(farSit.blockedByDistance)
            assertFalse(farSit.blockedBySitRestriction)
            assertEquals(1.5f, farSit.maxDistanceMeters ?: -1f, 1e-4f)

            // Side-effect-free queries must never emit ViewerNotice.Error.
            assertTrue(
                "Side-effect-free reach queries must not emit error notices",
                session.notices.replayCache.filterIsInstance<ViewerNotice.Error>().isEmpty(),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `touch reach query exempts huds and self-attached linksets but not other avatars attachments`() {
        val (session, scope) = newSessionWithSelfAvatar(Vec3(128f, 128f, 25f))
        try {
            val controllerId = UUID(0xBBBB_0002L, 1L)
            val _ = session.rlva.processCommand(controllerId, "Collar", "@fartouch=n")

            // Direct HUD prim and child prim of HUD linkset.
            val hudRoot = SimObject(
                localId = 301L,
                fullId = UUID(0xDDDD_0001L, 1L),
                parentId = 100L,
                attachmentPoint = 35, // HUD Center
                position = Vec3(0f, 0f, 0f),
            )
            val hudChild = SimObject(
                localId = 302L,
                fullId = UUID(0xDDDD_0001L, 2L),
                parentId = 301L,
                position = Vec3(0f, 0.1f, 0f),
            )
            // Self-attached worn root and child prim.
            val wornRoot = SimObject(
                localId = 303L,
                fullId = UUID(0xDDDD_0002L, 1L),
                parentId = 100L,
                attachmentPoint = 1, // Chest
                position = Vec3(0f, 0f, 0f),
            )
            val wornChild = SimObject(
                localId = 304L,
                fullId = UUID(0xDDDD_0002L, 2L),
                parentId = 303L,
                position = Vec3(0f, 0.05f, 0f),
            )
            // Another avatar 10 m away wearing an attachment.
            val otherAvatar = SimObject(
                localId = 400L,
                fullId = UUID(0xEEEE_0001L, 1L),
                pcode = PCode.AVATAR,
                position = Vec3(138f, 128f, 25f),
            )
            val otherWorn = SimObject(
                localId = 401L,
                fullId = UUID(0xEEEE_0001L, 2L),
                parentId = 400L,
                attachmentPoint = 1, // Chest
                position = Vec3(0f, 0f, 0f),
            )

            for (o in listOf(hudRoot, hudChild, wornRoot, wornChild, otherAvatar, otherWorn)) {
                session.scene.putForTest(o)
            }

            // Even with a distant synthetic worldPoint, HUD and self-attached prims are exempt.
            val distantPoint = Vec3(200f, 200f, 25f)
            for (exempt in listOf(hudRoot, hudChild, wornRoot, wornChild)) {
                val reach = session.queryRlvaTouchReach(exempt.localId, distantPoint)
                assertTrue("HUD/self-attachment ${exempt.localId} must be exempt", reach.allowed)
                assertTrue(reach.exemptAsHudOrSelfAttachment)
            }

            // Another avatar's attachment 10 m away is NOT exempt.
            val otherReach = session.queryRlvaTouchReach(otherWorn.localId, Vec3(138f, 128f, 25f))
            assertFalse("Other avatar's distant attachment must be blocked by @fartouch", otherReach.allowed)
            assertFalse(otherReach.exemptAsHudOrSelfAttachment)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `reach queries honor tolerance, rlvaEnabled bypass, and live avatar movement`() {
        val (session, scope) = newSessionWithSelfAvatar(Vec3(128f, 128f, 25f))
        try {
            val controllerId = UUID(0xBBBB_0003L, 1L)
            val _ = session.rlva.processCommand(controllerId, "Collar", "@fartouch=n,sittp=n")

            val boundaryId = UUID(0xFFFF_0001L, 1L)
            val boundaryObj = SimObject(
                localId = 501L,
                fullId = boundaryId,
                position = Vec3(129.5005f, 128f, 25f), // 1.5005 m -> within 1e-3f tolerance
            )
            val justOutsideId = UUID(0xFFFF_0002L, 2L)
            val justOutsideObj = SimObject(
                localId = 502L,
                fullId = justOutsideId,
                position = Vec3(129.502f, 128f, 25f), // 1.502 m -> outside 1e-3f tolerance
            )
            session.scene.putForTest(boundaryObj)
            session.scene.putForTest(justOutsideObj)

            assertTrue(session.queryRlvaTouchReach(boundaryObj.localId, boundaryObj.position).allowed)
            assertTrue(session.queryRlvaSitReach(boundaryId).allowed)
            assertFalse(session.queryRlvaTouchReach(justOutsideObj.localId, justOutsideObj.position).allowed)
            assertFalse(session.queryRlvaSitReach(justOutsideId).allowed)

            // Disabling RLVa bypasses immediately via parameter or session toggle.
            assertTrue(session.queryRlvaTouchReach(justOutsideObj.localId, justOutsideObj.position, rlvaEnabled = false).allowed)
            assertTrue(session.queryRlvaSitReach(justOutsideId, rlvaEnabled = false).allowed)

            // Moving the avatar closer updates reachability automatically.
            val closerPos = Vec3(129.0f, 128f, 25f)
            session.setAgentPositionForTest(closerPos)
            session.scene.putForTest(
                SimObject(
                    localId = 100L,
                    fullId = session.selfId,
                    pcode = PCode.AVATAR,
                    position = closerPos,
                ),
            )
            assertNotNull(session.agentPosition.value)
            assertTrue(session.queryRlvaTouchReach(justOutsideObj.localId, justOutsideObj.position).allowed)
            assertTrue(session.queryRlvaSitReach(justOutsideId).allowed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `touch reach query enforces touchworld, touchall, and fails closed on missing positions under fartouch`() {
        val (session, scope) = newSessionWithSelfAvatar(Vec3(128f, 128f, 25f))
        try {
            val controllerId = UUID(0xBBBB_0009L, 1L)
            val nearObjId = UUID(0xCCCC_0099L, 1L)
            val nearObj = SimObject(
                localId = 701L,
                fullId = nearObjId,
                position = Vec3(129.0f, 128f, 25f),
            )
            session.scene.putForTest(nearObj)

            val _ = session.rlva.processCommand(controllerId, "Collar", "@touchworld=n")
            val blockedByWorld = session.queryRlvaTouchReach(nearObj.localId, nearObj.position)
            assertFalse(blockedByWorld.allowed)
            assertEquals(RlvaTouchBlockReason.TOUCH_RESTRICTED, blockedByWorld.blockReason)

            val _ = session.rlva.processCommand(controllerId, "Collar", "@touchworld:$nearObjId=add")
            assertTrue(session.queryRlvaTouchReach(nearObj.localId, nearObj.position).allowed)

            val _ = session.rlva.processCommand(controllerId, "Collar", "@touchworld=y,fartouch:0=n")
            val missingTarget = session.queryRlvaTouchReach(9999L, Vec3.ZERO)
            assertFalse("Unknown target position under @fartouch must fail closed", missingTarget.allowed)
            assertEquals(RlvaTouchBlockReason.MISSING_POSITION, missingTarget.blockReason)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `sit reach query blocks seat switching when seated or parented under unsit restriction and preserves precedence`() {
        val (session, scope) = newSessionWithSelfAvatar(Vec3(128f, 128f, 25f))
        try {
            val controllerId = UUID(0xBBBB_0004L, 1L)
            val nearChairId = UUID(0xCCCC_0010L, 1L)
            val farChairId = UUID(0xCCCC_0011L, 1L)
            session.scene.putForTest(
                SimObject(
                    localId = 601L,
                    fullId = nearChairId,
                    position = Vec3(129.0f, 128f, 25f), // 1.0 m from avatar
                ),
            )
            session.scene.putForTest(
                SimObject(
                    localId = 602L,
                    fullId = farChairId,
                    position = Vec3(138.0f, 128f, 25f), // 10.0 m from avatar
                ),
            )

            // Standing under @unsit=n is still allowed to sit.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@unsit=n")
            val standingReach = session.queryRlvaSitReach(nearChairId)
            assertTrue("Standing avatar under @unsit=n must be allowed to sit", standingReach.allowed)
            assertFalse(standingReach.blockedByUnsitRestriction)
            assertFalse(standingReach.blockedByRlva)

            // Seated (_isSeated = true) under @unsit=n blocks seat switching with blockedByUnsitRestriction.
            session.setSeatedForTest(true)
            val seatedReach = session.queryRlvaSitReach(nearChairId)
            assertFalse("Seated avatar under @unsit=n must be blocked from switching seats", seatedReach.allowed)
            assertTrue(seatedReach.blockedByRlva)
            assertTrue(seatedReach.blockedByUnsitRestriction)
            assertFalse(seatedReach.blockedBySitRestriction)
            assertFalse(seatedReach.blockedByDistance)

            // Disabling RLVa bypasses seated @unsit=n immediately.
            val bypassedReach = session.queryRlvaSitReach(nearChairId, rlvaEnabled = false)
            assertTrue(bypassedReach.allowed)
            assertFalse(bypassedReach.blockedByUnsitRestriction)

            // Precedence: @sittp distance limit takes precedence over seated @unsit=n when target is too far.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@sittp=n")
            val farSeatedReach = session.queryRlvaSitReach(farChairId)
            assertFalse(farSeatedReach.allowed)
            assertTrue("Distance restriction must take precedence over seated @unsit=n", farSeatedReach.blockedByDistance)
            assertFalse(farSeatedReach.blockedByUnsitRestriction)
            assertFalse(farSeatedReach.blockedBySitRestriction)
            assertEquals(1.5f, farSeatedReach.maxDistanceMeters ?: -1f, 1e-4f)

            // Nearby target under both @sittp=n and seated @unsit=n is blocked by @unsit=n.
            val nearSeatedReach = session.queryRlvaSitReach(nearChairId)
            assertFalse(nearSeatedReach.allowed)
            assertTrue(nearSeatedReach.blockedByUnsitRestriction)
            assertFalse(nearSeatedReach.blockedByDistance)
            assertEquals(1.5f, nearSeatedReach.maxDistanceMeters ?: -1f, 1e-4f)

            // Precedence: @sit=n takes precedence over both @sittp and seated @unsit=n.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@sit=n")
            val sitRestrictedReach = session.queryRlvaSitReach(farChairId)
            assertFalse(sitRestrictedReach.allowed)
            assertTrue("@sit=n must take precedence over @sittp and @unsit=n", sitRestrictedReach.blockedBySitRestriction)
            assertFalse(sitRestrictedReach.blockedByDistance)
            assertFalse(sitRestrictedReach.blockedByUnsitRestriction)

            // Parented self avatar (parentId != 0L) with _isSeated = false still blocks under @unsit=n.
            session.rlva.clearAll()
            val _ = session.rlva.processCommand(controllerId, "Collar", "@unsit=n")
            session.setSeatedForTest(false)
            session.scene.putForTest(
                SimObject(
                    localId = 100L,
                    fullId = session.selfId,
                    pcode = PCode.AVATAR,
                    parentId = 601L,
                    position = Vec3(128f, 128f, 25f),
                ),
            )
            val parentedReach = session.queryRlvaSitReach(nearChairId)
            assertFalse("Parented avatar under @unsit=n must be blocked even if _isSeated is false", parentedReach.allowed)
            assertTrue(parentedReach.blockedByUnsitRestriction)

            // Side-effect-free queries must never emit ViewerNotice.Error.
            assertTrue(
                "Side-effect-free reach queries must not emit error notices",
                session.notices.replayCache.filterIsInstance<ViewerNotice.Error>().isEmpty(),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `sit reach query safely handles disconnected session with null agentIdBacking`() {
        val scope = TestScope()
        val session = createTestViewerSession(
            http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(UUID(0xBBBB_0005L, 1L), "Collar", "@unsit=n")
            val targetId = UUID(0xCCCC_0020L, 1L)

            // With agentIdBacking == null and not seated, query must not throw and must allow.
            val standing = session.queryRlvaSitReach(targetId)
            assertTrue(standing.allowed)
            assertFalse(standing.blockedByUnsitRestriction)

            // With agentIdBacking == null and _isSeated == true, query must not throw and must block.
            session.setSeatedForTest(true)
            val seated = session.queryRlvaSitReach(targetId)
            assertFalse(seated.allowed)
            assertTrue(seated.blockedByUnsitRestriction)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `sit reach query fails closed on unloaded target, null targetId, and missing avatar position under sittp`() {
        val (session, scope) = newSessionWithSelfAvatar(Vec3(128f, 128f, 25f))
        try {
            val controllerId = UUID(0xBBBB_0006L, 1L)
            val unloadedTargetId = UUID(0xCCCC_0030L, 1L)

            // Without @sittp active, unloaded targets and null targetId remain allowed.
            val withoutSittp = session.queryRlvaSitReach(unloadedTargetId)
            assertTrue("Without @sittp, unloaded target must remain allowed", withoutSittp.allowed)
            assertFalse(withoutSittp.blockedByMissingPosition)
            assertTrue("Without @sittp, null targetId must remain allowed", session.queryRlvaSitReach(null).allowed)

            // With @sittp=n active, unloaded target must fail closed with blockedByMissingPosition.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@sittp=n")
            val missingTarget = session.queryRlvaSitReach(unloadedTargetId)
            assertFalse("Unloaded target under @sittp must fail closed", missingTarget.allowed)
            assertTrue(missingTarget.blockedByRlva)
            assertTrue(missingTarget.blockedByMissingPosition)
            assertFalse(missingTarget.blockedByDistance)
            assertFalse(missingTarget.blockedBySitRestriction)
            assertFalse(missingTarget.blockedByUnsitRestriction)
            assertEquals(1.5f, missingTarget.maxDistanceMeters ?: -1f, 1e-4f)
            assertNull(missingTarget.avatarDistanceMeters)

            // Null targetId under @sittp must also fail closed with blockedByMissingPosition.
            val nullTarget = session.queryRlvaSitReach(null)
            assertFalse("Null targetId under @sittp must fail closed", nullTarget.allowed)
            assertTrue(nullTarget.blockedByMissingPosition)
            assertFalse(nullTarget.blockedByDistance)
            assertEquals(1.5f, nullTarget.maxDistanceMeters ?: -1f, 1e-4f)
            assertNull(nullTarget.avatarDistanceMeters)

            // Disabling RLVa bypasses missing-position block immediately.
            val bypassed = session.queryRlvaSitReach(unloadedTargetId, rlvaEnabled = false)
            assertTrue(bypassed.allowed)
            assertFalse(bypassed.blockedByMissingPosition)

            // Precedence: missing position under @sittp takes precedence over seated @unsit=n.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@unsit=n")
            session.setSeatedForTest(true)
            val missingWhileSeated = session.queryRlvaSitReach(unloadedTargetId)
            assertFalse(missingWhileSeated.allowed)
            assertTrue("Missing position under @sittp must take precedence over seated @unsit=n", missingWhileSeated.blockedByMissingPosition)
            assertFalse(missingWhileSeated.blockedByUnsitRestriction)
            assertFalse(missingWhileSeated.blockedBySitRestriction)

            // Precedence: @sit=n takes precedence over missing position under @sittp.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@sit=n")
            val sitRestricted = session.queryRlvaSitReach(unloadedTargetId)
            assertFalse(sitRestricted.allowed)
            assertTrue("@sit=n must take precedence over missing position under @sittp", sitRestricted.blockedBySitRestriction)
            assertFalse(sitRestricted.blockedByMissingPosition)

            // Side-effect-free queries must never emit ViewerNotice.Error.
            assertTrue(
                "Side-effect-free reach queries must not emit error notices",
                session.notices.replayCache.filterIsInstance<ViewerNotice.Error>().isEmpty(),
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `sit reach query fails closed when avatar position is null under sittp`() {
        val scope = TestScope()
        val session = createTestViewerSession(
            http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            session.setRlvaEnabled(true)
            val chairId = UUID(0xCCCC_0031L, 1L)
            session.scene.putForTest(
                SimObject(
                    localId = 801L,
                    fullId = chairId,
                    position = Vec3(129.0f, 128f, 25f),
                ),
            )

            // Without @sittp, null avatar position does not block sitting.
            assertTrue(session.queryRlvaSitReach(chairId).allowed)

            // With @sittp=n and null ownPos (no self avatar in scene and _agentPosition == null), fail closed.
            val _ = session.rlva.processCommand(UUID(0xBBBB_0007L, 1L), "Collar", "@sittp=n")
            val missingOwnPos = session.queryRlvaSitReach(chairId)
            assertFalse("Null avatar position under @sittp must fail closed", missingOwnPos.allowed)
            assertTrue(missingOwnPos.blockedByRlva)
            assertTrue(missingOwnPos.blockedByMissingPosition)
            assertFalse(missingOwnPos.blockedByDistance)
            assertFalse(missingOwnPos.blockedBySitRestriction)
            assertFalse(missingOwnPos.blockedByUnsitRestriction)
            assertEquals(1.5f, missingOwnPos.maxDistanceMeters ?: -1f, 1e-4f)
            assertNull(missingOwnPos.avatarDistanceMeters)
        } finally {
            scope.cancel()
        }
    }
}
