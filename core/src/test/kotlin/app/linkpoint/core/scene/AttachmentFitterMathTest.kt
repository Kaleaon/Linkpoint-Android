package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.tools.RlvaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

class AttachmentFitterMathTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun bilateralSlotMapCoversEveryLeftRightPairInAttachmentPointsAll() {
        val leftPoints = AttachmentPoints.ALL.filter { (_, name) ->
            name.contains("Left") && !name.startsWith("HUD")
        }
        val rightPoints = AttachmentPoints.ALL.filter { (_, name) ->
            name.contains("Right") && !name.startsWith("HUD")
        }

        assertEquals(leftPoints.size, rightPoints.size)
        assertEquals(leftPoints.size, AttachmentSymmetry.BILATERAL_PAIRS.size)

        for ((leftId, leftName) in leftPoints) {
            val pairedRightId = AttachmentSymmetry.pairedPointOf(leftId)
            assertNotNull("Expected bilateral opposite for $leftName ($leftId)", pairedRightId)
            val expectedRightName = leftName.replace("Left", "Right")
            assertEquals(expectedRightName, AttachmentPoints.nameOf(requireNotNull(pairedRightId)))
            assertEquals(leftId, AttachmentSymmetry.pairedPointOf(pairedRightId))
            assertTrue(AttachmentSymmetry.isBilateral(leftId))
            assertTrue(AttachmentSymmetry.isBilateral(pairedRightId))
        }

        // Midline & HUD slots must not have a bilateral opposite.
        val nonBilateralPoints = listOf(0, 1, 2, 9, 10, 11, 12, 17, 28, 31, 32, 35, 39, 40, 43, 44, 47, 52, 53)
        for (pt in nonBilateralPoints) {
            assertNull("Expected midline/HUD point $pt to have no bilateral pair", AttachmentSymmetry.pairedPointOf(pt))
            assertFalse(AttachmentSymmetry.isBilateral(pt))
        }
    }

    @Test
    fun mirroringTwiceRestoresOriginalPositionAndQuaternionAcrossAllBilateralPairs() {
        val samples = listOf(
            AttachmentLocalTransform(
                position = Vec3(0.015f, 0.042f, -0.028f),
                rotation = Quat.fromEulerDegrees(12f, -25f, 40f).normalized(),
                scale = Vec3(0.04f, 0.02f, 0.09f),
            ),
            AttachmentLocalTransform(
                position = Vec3(-0.12f, -0.35f, 0.48f),
                rotation = Quat.fromEulerDegrees(-75f, 110f, -15f).normalized(),
                scale = Vec3(0.85f, 0.20f, 1.15f),
            ),
            AttachmentLocalTransform(
                position = Vec3(0f, 0f, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.1f, 0.1f, 0.1f),
            ),
        )

        for ((leftId, rightId) in AttachmentSymmetry.BILATERAL_PAIRS) {
            assertEquals(rightId, AttachmentSymmetry.pairedPointOf(leftId))
            for (original in samples) {
                val mirroredOnce = AttachmentSymmetry.mirrorTransform(original)
                // Sagittal reflection negates Y and preserves X, Z, and scale.
                assertEquals(original.position.x, mirroredOnce.position.x, 1e-6f)
                assertEquals(-original.position.y, mirroredOnce.position.y, 1e-6f)
                assertEquals(original.position.z, mirroredOnce.position.z, 1e-6f)
                assertEquals(original.scale, mirroredOnce.scale)

                // Mirroring twice restores exact original position and equivalent unit quaternion.
                val mirroredTwice = AttachmentSymmetry.mirrorTransform(mirroredOnce)
                assertEquals(original.position.x, mirroredTwice.position.x, 1e-6f)
                assertEquals(original.position.y, mirroredTwice.position.y, 1e-6f)
                assertEquals(original.position.z, mirroredTwice.position.z, 1e-6f)
                assertEquals(original.scale, mirroredTwice.scale)
                assertTrue(
                    "Double-mirrored quaternion must match original rotation (q == ±q)",
                    abs(original.rotation.dot(mirroredTwice.rotation)) > 0.99999f,
                )
            }
        }
    }

    @Test
    fun mirrorRotationReflectsRotatedVectorsAcrossSagittalPlane() {
        val rot = Quat.fromEulerDegrees(18f, -32f, 47f).normalized()
        val mirroredRot = AttachmentSymmetry.mirrorRotation(rot)
        val probe = Vec3(0.3f, 0.7f, -0.5f)

        val rotatedThenMirrored = AttachmentSymmetry.mirrorPosition(rot.rotate(probe))
        val mirroredThenRotated = mirroredRot.rotate(AttachmentSymmetry.mirrorPosition(probe))

        assertEquals(rotatedThenMirrored.x, mirroredThenRotated.x, 1e-5f)
        assertEquals(rotatedThenMirrored.y, mirroredThenRotated.y, 1e-5f)
        assertEquals(rotatedThenMirrored.z, mirroredThenRotated.z, 1e-5f)
    }

    @Test
    fun bodyZoneClassificationAndCameraFramingCoverAllPointsAndSkipHud() {
        val avatarPos = Vec3(128f, 128f, 25f)
        for ((pointId, name) in AttachmentPoints.ALL) {
            val zone = AttachmentSymmetry.bodyZoneFor(pointId)
            if (AttachmentPoints.isHud(pointId)) {
                assertEquals("HUD point $name must map to HUD zone", AttachmentBodyZone.HUD, zone)
                for (angle in FitterCameraAngle.entries) {
                    assertNull(
                        "HUD point $name must not trigger 3D camera framing",
                        AttachmentCameraFramingSolver.computeFraming(avatarPos, 0f, pointId, angle),
                    )
                }
            } else {
                assertTrue("Non-HUD point $name must map to a 3D body zone", zone != AttachmentBodyZone.HUD)
                for (angle in FitterCameraAngle.entries) {
                    val framing = AttachmentCameraFramingSolver.computeFraming(
                        avatarPosition = avatarPos,
                        avatarYawRadians = 0.5f,
                        attachmentPoint = pointId,
                        angle = angle,
                        attachmentLocalId = 900L + pointId,
                        attachmentName = name,
                    )
                    assertNotNull("Expected 3D framing for $name ($angle)", framing)
                    assertEquals(zone, requireNotNull(framing).bodyZone)
                    assertEquals(900L + pointId, framing.focusTarget.localId)
                    assertTrue(framing.focusDistance in 1.0f..4.0f)
                }
            }
        }
    }

    @Test
    fun rlvaLocksAndNoModifyPermissionsBlockForbiddenActionsWithClearReasons() {
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val leftEarObjId = UUID.fromString("55555555-5555-4555-8555-555555555551")
        val rightEarObjId = UUID.fromString("55555555-5555-4555-8555-555555555552")

        // 1. Unlocked and modifiable allows editing and mirroring.
        val rlvaUnlocked = RlvaEngine(enabled = true)
        val modifiableInfo = ObjectInspectInfo(
            objectId = leftEarObjId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE,
        )
        val pairedModifiableInfo = ObjectInspectInfo(
            objectId = rightEarObjId,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE,
        )
        val openGate = AttachmentFitterPermissionEvaluator.evaluate(
            canMutateBackend = true,
            isObjectMovable = true,
            inspectInfo = modifiableInfo,
            attachmentPoint = 13, // Left Ear
            attachmentObjectId = leftEarObjId,
            rlvaEngine = rlvaUnlocked,
            pairedAttachmentPresent = true,
            pairedAttachmentMovable = true,
            pairedInspectInfo = pairedModifiableInfo,
            pairedObjectId = rightEarObjId,
        )
        assertTrue(openGate.canEdit)
        assertTrue(openGate.canMirrorToPaired)
        assertTrue(openGate.canDetachOrReattach)
        assertNull(openGate.editBlockReason)
        assertNull(openGate.mirrorBlockReason)

        // 2. Per-point RLVa @remattach:left ear=n blocks detach/reattach and editing on Left Ear.
        val rlvaPointLocked = RlvaEngine(enabled = true)
        val _ = rlvaPointLocked.processCommand(controllerId, "Collar", "@remattach:left ear=n")
        val lockedPointGate = AttachmentFitterPermissionEvaluator.evaluate(
            canMutateBackend = true,
            isObjectMovable = true,
            inspectInfo = modifiableInfo,
            attachmentPoint = 13,
            attachmentObjectId = leftEarObjId,
            rlvaEngine = rlvaPointLocked,
            pairedAttachmentPresent = true,
            pairedAttachmentMovable = true,
            pairedInspectInfo = pairedModifiableInfo,
            pairedObjectId = rightEarObjId,
        )
        assertFalse(lockedPointGate.canDetachOrReattach)
        assertFalse(lockedPointGate.canEdit)
        assertNotNull(lockedPointGate.detachBlockReason)
        assertNotNull(lockedPointGate.editBlockReason)

        // 3. Per-point RLVa @addattach:left ear=n blocks re-attach on Left Ear.
        val rlvaAddLocked = RlvaEngine(enabled = true)
        val _ = rlvaAddLocked.processCommand(controllerId, "Collar", "@addattach:left ear=n")
        val addLockedGate = AttachmentFitterPermissionEvaluator.evaluate(
            canMutateBackend = true,
            isObjectMovable = true,
            inspectInfo = modifiableInfo,
            attachmentPoint = 13,
            attachmentObjectId = leftEarObjId,
            rlvaEngine = rlvaAddLocked,
            pairedAttachmentPresent = true,
            pairedAttachmentMovable = true,
            pairedInspectInfo = pairedModifiableInfo,
            pairedObjectId = rightEarObjId,
        )
        assertFalse(addLockedGate.canDetachOrReattach)
        assertNotNull(addLockedGate.detachBlockReason)

        // 4. RLVa @edit=n blocks both editing and mirroring.
        val rlvaEditLocked = RlvaEngine(enabled = true)
        val _ = rlvaEditLocked.processCommand(controllerId, "Collar", "@edit=n")
        val editLockedGate = AttachmentFitterPermissionEvaluator.evaluate(
            canMutateBackend = true,
            isObjectMovable = true,
            inspectInfo = modifiableInfo,
            attachmentPoint = 13,
            attachmentObjectId = leftEarObjId,
            rlvaEngine = rlvaEditLocked,
            pairedAttachmentPresent = true,
            pairedAttachmentMovable = true,
            pairedInspectInfo = pairedModifiableInfo,
            pairedObjectId = rightEarObjId,
        )
        assertFalse(editLockedGate.canEdit)
        assertFalse(editLockedGate.canMirrorToPaired)

        // 5. No-modify paired item disables Mirror to Paired with explanation while keeping active item editable.
        val noModifyPairedInfo = ObjectInspectInfo(
            objectId = rightEarObjId,
            ownerMask = ObjectPermissionsLogic.PERM_MOVE, // lacks PERM_MODIFY
        )
        val pairedNoModGate = AttachmentFitterPermissionEvaluator.evaluate(
            canMutateBackend = true,
            isObjectMovable = true,
            inspectInfo = modifiableInfo,
            attachmentPoint = 13,
            attachmentObjectId = leftEarObjId,
            rlvaEngine = rlvaUnlocked,
            pairedAttachmentPresent = true,
            pairedAttachmentMovable = false,
            pairedInspectInfo = noModifyPairedInfo,
            pairedObjectId = rightEarObjId,
        )
        assertTrue(pairedNoModGate.canEdit)
        assertFalse(pairedNoModGate.canMirrorToPaired)
        assertTrue(pairedNoModGate.mirrorBlockReason.orEmpty().contains("no-modify", ignoreCase = true))
    }

    @Test
    fun sessionHistorySupportsUndoRedoResetAndThrottlerRateLimitsCommits() {
        val initial = AttachmentLocalTransform(Vec3(0f, 0f, 0f), Quat.IDENTITY, Vec3(0.1f, 0.1f, 0.1f))
        val step1 = initial.copy(position = Vec3(0.002f, 0f, 0f))
        val step2 = initial.copy(position = Vec3(0.004f, -0.002f, 0f))

        val history = AttachmentFitterSessionHistory(initial)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertFalse(history.isModified)

        val _ = history.commit(step1)
        val _ = history.commit(step2)
        assertTrue(history.canUndo)
        assertFalse(history.canRedo)
        assertTrue(history.isModified)

        assertEquals(step1, history.undo())
        assertTrue(history.canRedo)
        assertEquals(step2, history.redo())
        assertEquals(initial, history.reset())
        assertFalse(history.isModified)
        assertTrue(history.canUndo) // Reset itself is undoable.

        val throttler = AttachmentTransformCommitThrottler(minIntervalMs = 80L)
        assertTrue(throttler.shouldDispatch(nowMs = 1000L))
        assertFalse(throttler.shouldDispatch(nowMs = 1040L))
        assertTrue(throttler.shouldDispatch(nowMs = 1080L))
        assertTrue(throttler.shouldDispatch(nowMs = 1090L, force = true))
    }
}
