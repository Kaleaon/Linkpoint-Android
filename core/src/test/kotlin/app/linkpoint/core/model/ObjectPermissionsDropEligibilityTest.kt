package app.linkpoint.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ObjectPermissionsDropEligibilityTest {

    private val zeroUuid = UUID(0L, 0L)
    private val agentId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherOwnerId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val groupId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val objectId = UUID.fromString("44444444-4444-4444-8444-444444444444")

    @Test
    fun classifyTaskDropTargetHandlesSelfGroupThirdPartyAndMetadataPending() {
        val selfFromProps = ObjectPermissionsLogic.classifyTaskDropTarget(
            objectProperties = ObjectInspectInfo(
                objectId = objectId,
                ownerId = agentId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            objectOwnerId = null,
            agentId = agentId,
        )
        assertEquals(ObjectPermissionsLogic.TaskDropTargetOwnership.SELF_OWNED, selfFromProps.ownership)
        assertNull(selfFromProps.recipientOwnerId)
        assertFalse(selfFromProps.requiresTransferPermission)
        assertFalse(selfFromProps.requiresRlvaShareCheck)

        val selfFromSceneOwner = ObjectPermissionsLogic.classifyTaskDropTarget(
            objectProperties = null,
            objectOwnerId = agentId,
            agentId = agentId,
        )
        assertEquals(ObjectPermissionsLogic.TaskDropTargetOwnership.SELF_OWNED, selfFromSceneOwner.ownership)
        assertFalse(selfFromSceneOwner.requiresTransferPermission)

        val groupOwned = ObjectPermissionsLogic.classifyTaskDropTarget(
            objectProperties = ObjectInspectInfo(
                objectId = objectId,
                ownerId = zeroUuid,
                groupId = groupId,
                groupMask = ObjectPermissionsLogic.PERM_MODIFY,
            ),
            objectOwnerId = null,
            agentId = agentId,
        )
        assertEquals(ObjectPermissionsLogic.TaskDropTargetOwnership.GROUP_OWNED, groupOwned.ownership)
        assertNull(groupOwned.recipientOwnerId)
        assertTrue(groupOwned.requiresTransferPermission)
        assertTrue(groupOwned.requiresRlvaShareCheck)

        val thirdParty = ObjectPermissionsLogic.classifyTaskDropTarget(
            objectProperties = ObjectInspectInfo(
                objectId = objectId,
                ownerId = otherOwnerId,
                everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
            ),
            objectOwnerId = null,
            agentId = agentId,
        )
        assertEquals(ObjectPermissionsLogic.TaskDropTargetOwnership.THIRD_PARTY, thirdParty.ownership)
        assertEquals(otherOwnerId, thirdParty.recipientOwnerId)
        assertTrue(thirdParty.requiresTransferPermission)
        assertTrue(thirdParty.requiresRlvaShareCheck)

        val pendingNoMeta = ObjectPermissionsLogic.classifyTaskDropTarget(
            objectProperties = null,
            objectOwnerId = null,
            agentId = agentId,
        )
        assertEquals(ObjectPermissionsLogic.TaskDropTargetOwnership.METADATA_PENDING, pendingNoMeta.ownership)
        assertNull(pendingNoMeta.recipientOwnerId)
        assertTrue(pendingNoMeta.requiresTransferPermission)
        assertTrue(pendingNoMeta.requiresRlvaShareCheck)

        val pendingNullAgent = ObjectPermissionsLogic.classifyTaskDropTarget(
            objectProperties = ObjectInspectInfo(
                objectId = objectId,
                ownerId = otherOwnerId,
                everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
            ),
            objectOwnerId = otherOwnerId,
            agentId = null,
        )
        assertEquals(ObjectPermissionsLogic.TaskDropTargetOwnership.METADATA_PENDING, pendingNullAgent.ownership)
        assertTrue(pendingNullAgent.requiresTransferPermission)
        assertTrue(pendingNullAgent.requiresRlvaShareCheck)
    }

    @Test
    fun evaluateTaskInventoryDropEligibilityEnforcesRlvaAndTransferRules() {
        val selfTarget = ObjectPermissionsLogic.TaskDropTargetInfo(
            ownership = ObjectPermissionsLogic.TaskDropTargetOwnership.SELF_OWNED,
        )
        val pendingTarget = ObjectPermissionsLogic.TaskDropTargetInfo(
            ownership = ObjectPermissionsLogic.TaskDropTargetOwnership.METADATA_PENDING,
        )
        val groupTarget = ObjectPermissionsLogic.TaskDropTargetInfo(
            ownership = ObjectPermissionsLogic.TaskDropTargetOwnership.GROUP_OWNED,
        )
        val thirdPartyTarget = ObjectPermissionsLogic.TaskDropTargetInfo(
            ownership = ObjectPermissionsLogic.TaskDropTargetOwnership.THIRD_PARTY,
            recipientOwnerId = otherOwnerId,
        )

        // @rez=n blocks all targets regardless of ownership or transfer rights.
        for (target in listOf(selfTarget, pendingTarget, groupTarget, thirdPartyTarget)) {
            assertEquals(
                ObjectPermissionsLogic.TaskDropEligibility.RLVA_REZ_RESTRICTED,
                ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                    target = target,
                    canOwnerTransfer = true,
                    rlvaAllowsRez = false,
                    rlvaAllowsShare = true,
                ),
            )
        }

        // @share=n blocks any target not verified as self-owned.
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.ELIGIBLE,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = selfTarget,
                canOwnerTransfer = false,
                rlvaAllowsRez = true,
                rlvaAllowsShare = false,
            ),
        )
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.RLVA_SHARE_RESTRICTED,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = pendingTarget,
                canOwnerTransfer = false,
                rlvaAllowsRez = true,
                rlvaAllowsShare = false,
            ),
        )
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.RLVA_SHARE_RESTRICTED,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = groupTarget,
                canOwnerTransfer = true,
                rlvaAllowsRez = true,
                rlvaAllowsShare = false,
            ),
        )
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.RLVA_SHARE_RESTRICTED,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = thirdPartyTarget,
                canOwnerTransfer = true,
                rlvaAllowsRez = true,
                rlvaAllowsShare = false,
            ),
        )

        // Transfer permission is required for all non-self targets when RLVa allows drop.
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.NO_TRANSFER_PERMISSION,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = pendingTarget,
                canOwnerTransfer = false,
                rlvaAllowsRez = true,
                rlvaAllowsShare = true,
            ),
        )
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.ELIGIBLE,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = pendingTarget,
                canOwnerTransfer = true,
                rlvaAllowsRez = true,
                rlvaAllowsShare = true,
            ),
        )
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.NO_TRANSFER_PERMISSION,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = groupTarget,
                canOwnerTransfer = false,
                rlvaAllowsRez = true,
                rlvaAllowsShare = true,
            ),
        )
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.NO_TRANSFER_PERMISSION,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = thirdPartyTarget,
                canOwnerTransfer = false,
                rlvaAllowsRez = true,
                rlvaAllowsShare = true,
            ),
        )
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.ELIGIBLE,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = groupTarget,
                canOwnerTransfer = true,
                rlvaAllowsRez = true,
                rlvaAllowsShare = true,
            ),
        )
        assertEquals(
            ObjectPermissionsLogic.TaskDropEligibility.ELIGIBLE,
            ObjectPermissionsLogic.evaluateTaskInventoryDropEligibility(
                target = thirdPartyTarget,
                canOwnerTransfer = true,
                rlvaAllowsRez = true,
                rlvaAllowsShare = true,
            ),
        )
    }
}
