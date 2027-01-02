package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WornAttachmentActionPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rezRestricted = "Rezzing objects is blocked by RLVa restrictions."
    private val sceneUnavailable = "Attachment is not loaded in the current scene."

    @Test
    fun normalLiveBodyAttachmentAllowsDetachAndDropWithoutHudConfirm() {
        val policy = evaluateWornAttachmentActionPolicy(
            canMutateOutfit = true,
            hasDetachTarget = true,
            isTemporary = false,
            hasLiveSceneObject = true,
            isHud = false,
            rlvaAllowsRez = true,
            detachBlockReason = null,
            rezRestrictedReason = rezRestricted,
            sceneUnavailableReason = sceneUnavailable,
        )

        assertTrue(policy.canDetach)
        assertNull(policy.detachBlockReason)
        assertTrue(policy.showDrop)
        assertTrue(policy.canDrop)
        assertNull(policy.dropDisabledReason)
        assertFalse(policy.requiresDropHudConfirm)
    }

    @Test
    fun normalLiveHudAttachmentRequiresDropHudConfirm() {
        val policy = evaluateWornAttachmentActionPolicy(
            canMutateOutfit = true,
            hasDetachTarget = true,
            isTemporary = false,
            hasLiveSceneObject = true,
            isHud = true,
            rlvaAllowsRez = true,
            detachBlockReason = null,
            rezRestrictedReason = rezRestricted,
            sceneUnavailableReason = sceneUnavailable,
        )

        assertTrue(policy.canDetach)
        assertTrue(policy.showDrop)
        assertTrue(policy.canDrop)
        assertNull(policy.dropDisabledReason)
        assertTrue(policy.requiresDropHudConfirm)
    }

    @Test
    fun temporaryAttachmentHidesDropAndSuppressesDropReasonsAndHudConfirm() {
        val policy = evaluateWornAttachmentActionPolicy(
            canMutateOutfit = true,
            hasDetachTarget = true,
            isTemporary = true,
            hasLiveSceneObject = true,
            isHud = true,
            rlvaAllowsRez = false,
            detachBlockReason = null,
            rezRestrictedReason = rezRestricted,
            sceneUnavailableReason = sceneUnavailable,
        )

        assertTrue(policy.canDetach)
        assertNull(policy.detachBlockReason)
        assertFalse(policy.showDrop)
        assertFalse(policy.canDrop)
        assertNull(policy.dropDisabledReason)
        assertFalse(policy.requiresDropHudConfirm)
    }

    @Test
    fun rlvaDetachBlockDisablesBothDetachAndDropWithDetachReason() {
        val lockReason = "Detaching is restricted by RLVa."
        val policy = evaluateWornAttachmentActionPolicy(
            canMutateOutfit = true,
            hasDetachTarget = true,
            isTemporary = false,
            hasLiveSceneObject = true,
            isHud = false,
            rlvaAllowsRez = false,
            detachBlockReason = lockReason,
            rezRestrictedReason = rezRestricted,
            sceneUnavailableReason = sceneUnavailable,
        )

        assertFalse(policy.canDetach)
        assertEquals(lockReason, policy.detachBlockReason)
        assertTrue(policy.showDrop)
        assertFalse(policy.canDrop)
        assertEquals(lockReason, policy.dropDisabledReason)
    }

    @Test
    fun rlvaRezBlockKeepsDetachEnabledAndDisablesDropWithRezReason() {
        val policy = evaluateWornAttachmentActionPolicy(
            canMutateOutfit = true,
            hasDetachTarget = true,
            isTemporary = false,
            hasLiveSceneObject = true,
            isHud = true,
            rlvaAllowsRez = false,
            detachBlockReason = null,
            rezRestrictedReason = rezRestricted,
            sceneUnavailableReason = sceneUnavailable,
        )

        assertTrue(policy.canDetach)
        assertNull(policy.detachBlockReason)
        assertTrue(policy.showDrop)
        assertFalse(policy.canDrop)
        assertEquals(rezRestricted, policy.dropDisabledReason)
        assertTrue(policy.requiresDropHudConfirm)
    }

    @Test
    fun missingLiveSceneObjectKeepsDetachEnabledAndDisablesDropWithSceneUnavailableReason() {
        val policy = evaluateWornAttachmentActionPolicy(
            canMutateOutfit = true,
            hasDetachTarget = true,
            isTemporary = false,
            hasLiveSceneObject = false,
            isHud = false,
            rlvaAllowsRez = true,
            detachBlockReason = null,
            rezRestrictedReason = rezRestricted,
            sceneUnavailableReason = sceneUnavailable,
        )

        assertTrue(policy.canDetach)
        assertTrue(policy.showDrop)
        assertFalse(policy.canDrop)
        assertEquals(sceneUnavailable, policy.dropDisabledReason)
    }

    @Test
    fun cannotMutateOutfitDisablesBothDetachAndDrop() {
        val policy = evaluateWornAttachmentActionPolicy(
            canMutateOutfit = false,
            hasDetachTarget = true,
            isTemporary = false,
            hasLiveSceneObject = true,
            isHud = false,
            rlvaAllowsRez = true,
            detachBlockReason = null,
            rezRestrictedReason = rezRestricted,
            sceneUnavailableReason = sceneUnavailable,
        )

        assertFalse(policy.canDetach)
        assertTrue(policy.showDrop)
        assertFalse(policy.canDrop)
        assertNull(policy.dropDisabledReason)
    }

    @Test
    fun missingDetachTargetDisablesDetachEvenWhenCanMutate() {
        val policy = evaluateWornAttachmentActionPolicy(
            canMutateOutfit = true,
            hasDetachTarget = false,
            isTemporary = false,
            hasLiveSceneObject = false,
            isHud = false,
            rlvaAllowsRez = true,
            detachBlockReason = "   ",
            rezRestrictedReason = rezRestricted,
            sceneUnavailableReason = sceneUnavailable,
        )

        assertFalse(policy.canDetach)
        assertNull(policy.detachBlockReason)
        assertTrue(policy.showDrop)
        assertFalse(policy.canDrop)
        assertEquals(sceneUnavailable, policy.dropDisabledReason)
    }
}
