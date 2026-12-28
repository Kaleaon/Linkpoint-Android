package app.linkpoint.viewer.world

import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugMessageKind
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ProjectedScriptErrorBadgesTest {

    private fun testPose(): CameraPose = CameraPose(
        eye = Vec3(120f, 128f, 25f),
        center = Vec3(128f, 128f, 25f),
        up = Vec3(0f, 0f, 1f),
    )

    private fun testGroup(objectId: UUID, name: String, pos: Vec3): ScriptDebugObjectGroup = ScriptDebugObjectGroup(
        objectId = objectId,
        objectName = name,
        ownerId = UUID.randomUUID(),
        position = pos,
        entries = listOf(
            ScriptDebugEntry(
                id = 1L,
                objectId = objectId,
                objectName = name,
                ownerId = null,
                position = pos,
                message = "Script run-time error: Stack-Heap Collision",
                timestampMs = 1_700_000_000_000L,
            ),
        ),
        unreadCount = 1,
        lastTimestampMs = 1_700_000_000_000L,
    )

    @Test
    fun projectsVisibleOffendingObjectAndSkipsOutOfSceneOrBehindCamera() {
        val scene = SceneStore()
        val visibleId = UUID.randomUUID()
        val behindId = UUID.randomUUID()
        val missingId = UUID.randomUUID()

        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = visibleId,
                position = Vec3(128f, 128f, 25f),
                scale = Vec3(1f, 1f, 2f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = behindId,
                position = Vec3(110f, 128f, 25f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )

        val groups = listOf(
            testGroup(visibleId, "Door Controller", Vec3(128f, 128f, 25f)),
            testGroup(behindId, "Rear Lamp", Vec3(110f, 128f, 25f)),
            testGroup(missingId, "Gone Prim", Vec3(128f, 128f, 25f)),
        )

        val badges = WorldLabelProjector.projectScriptErrorBadges(
            scene = scene,
            groups = groups,
            selfAvatarId = null,
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 1920,
        )

        assertEquals(1, badges.size)
        assertEquals(visibleId, badges.first().objectId)
        assertEquals("Door Controller", badges.first().objectName)
        assertEquals(1, badges.first().errorCount)
        assertTrue(badges.first().screenX in 0f..1080f)
        assertTrue(badges.first().screenY in 0f..1920f)
    }

    @Test
    fun coordinatorPublishesBadgesEvenWhenHoverTextAndNameplatesAreDisabledAndClearsWhenEmpty() {
        val scene = SceneStore()
        val doorId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = doorId,
                position = Vec3(128f, 128f, 25f),
                scale = Vec3(1f, 1f, 2f),
            ),
        )
        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showHoverTextLabels = false
            showAvatarNameplateLabels = false
        }

        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 100_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scriptDebugGroups = listOf(testGroup(doorId, "Door Controller", Vec3(128f, 128f, 25f))),
        )
        assertEquals(1, coordinator.projectedScriptErrorBadges.value.size)

        // Clearing errors removes the floating badge
        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 200_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scriptDebugGroups = emptyList(),
        )
        assertTrue(coordinator.projectedScriptErrorBadges.value.isEmpty())
    }

    @Test
    fun scriptErrorBadgesChangedRespectsCustomPositionChangeThresholdPx() {
        val id = UUID.randomUUID()
        val base = listOf(
            ProjectedScriptErrorBadge(
                objectId = id,
                objectName = "Door Controller",
                errorCount = 2,
                screenX = 500f,
                screenY = 800f,
                distanceMeters = 8f,
            ),
        )
        val shiftedBy1_5Px = listOf(base[0].copy(screenX = 501.5f))
        assertTrue(WorldLabelProjector.scriptErrorBadgesChanged(base, shiftedBy1_5Px))
        assertFalse(
            WorldLabelProjector.scriptErrorBadgesChanged(
                previous = base,
                next = shiftedBy1_5Px,
                positionChangeThresholdPx = 2.25f,
            ),
        )

        val shiftedBy2_5Px = listOf(base[0].copy(screenY = 802.5f))
        assertTrue(
            WorldLabelProjector.scriptErrorBadgesChanged(
                previous = base,
                next = shiftedBy2_5Px,
                positionChangeThresholdPx = 2.25f,
            ),
        )
    }

    @Test
    fun coordinatorHonorsCustomBudgetIntervalBadgeCapDistanceCutoffAndPixelThreshold() {
        val scene = SceneStore()
        val groups = (1..8).map { i ->
            val id = UUID(10L, i.toLong())
            val pos = Vec3(120f + i * 3f, 128f, 25f)
            scene.putForTest(
                SimObject(
                    localId = 300L + i,
                    fullId = id,
                    position = pos,
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
            testGroup(id, "Script #$i", pos)
        }
        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showHoverTextLabels = false
            showAvatarNameplateLabels = false
        }
        val customIntervalNs = 132_000_000L
        val t0 = 6_000_000_000L

        // Distances from eye (120, 128, 25) are 3, 6, 9, 12, 15, 18, 21, 24m.
        // With maxDistanceMeters = 16f (5 objects) and maxScriptErrorBadges = 3, only 3 closest project.
        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = t0,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scriptDebugGroups = groups,
            minUpdateIntervalNanos = customIntervalNs,
            maxScriptErrorBadges = 3,
            maxDistanceMeters = 16f,
            positionChangeThresholdPx = 3.0f,
        )
        assertEquals(listOf("Script #1", "Script #2", "Script #3"), coordinator.projectedScriptErrorBadges.value.map { it.objectName })

        // Before custom interval elapses, increasing cap must still be throttled.
        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = t0 + WorldLabelProjector.MIN_UPDATE_INTERVAL_NANOS,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scriptDebugGroups = groups,
            minUpdateIntervalNanos = customIntervalNs,
            maxScriptErrorBadges = 8,
            maxDistanceMeters = 16f,
            positionChangeThresholdPx = 3.0f,
        )
        assertEquals(3, coordinator.projectedScriptErrorBadges.value.size)

        // After custom interval elapses, 5 objects within 16m project.
        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = t0 + customIntervalNs,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scriptDebugGroups = groups,
            minUpdateIntervalNanos = customIntervalNs,
            maxScriptErrorBadges = 8,
            maxDistanceMeters = 16f,
            positionChangeThresholdPx = 3.0f,
        )
        assertEquals(5, coordinator.projectedScriptErrorBadges.value.size)
        val snapshotBeforeMicroShift = coordinator.projectedScriptErrorBadges.value

        // Micro camera shift suppressed under 10px threshold.
        val microShiftedPose = CameraPose(
            eye = Vec3(120f, 128.005f, 25f),
            center = Vec3(128f, 128.005f, 25f),
            up = Vec3(0f, 0f, 1f),
        )
        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = microShiftedPose,
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = t0 + customIntervalNs * 2,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scriptDebugGroups = groups,
            minUpdateIntervalNanos = customIntervalNs,
            maxScriptErrorBadges = 8,
            maxDistanceMeters = 16f,
            positionChangeThresholdPx = 10.0f,
        )
        assertEquals(snapshotBeforeMicroShift, coordinator.projectedScriptErrorBadges.value)
    }

    @Test
    fun riggedAttachmentsAndAnimeshChildrenAnchorScriptErrorBadgesToPosedBounds() {
        val scene = SceneStore()
        val avPos = Vec3(128f, 128f, 25f)
        val av = SimObject(
            localId = 400L,
            fullId = UUID(20L, 400L),
            pcode = PCode.AVATAR,
            position = avPos,
            scale = Vec3(0.5f, 0.5f, 2.0f),
        )
        val riggedAttachId = UUID(20L, 401L)
        val riggedAttach = SimObject(
            localId = 401L,
            fullId = riggedAttachId,
            parentId = av.localId,
            attachmentPoint = 6, // Right Hand
            pcode = PCode.PRIM,
            position = Vec3(0f, 3.0f, -1.5f),
            scale = Vec3(0.1f, 0.1f, 0.1f),
        )
        val unriggedAttachId = UUID(20L, 402L)
        val unriggedAttach = SimObject(
            localId = 402L,
            fullId = unriggedAttachId,
            parentId = av.localId,
            attachmentPoint = 6,
            pcode = PCode.PRIM,
            position = Vec3(0f, 3.0f, -1.5f),
            scale = Vec3(0.4f, 0.4f, 0.8f),
        )
        val animeshRoot = SimObject(
            localId = 403L,
            fullId = UUID(20L, 403L),
            parentId = av.localId,
            attachmentPoint = 2, // Skull
            pcode = PCode.PRIM,
            isAnimesh = true,
            position = Vec3(0f, -0.4f, 0.2f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        val animeshChildId = UUID(20L, 404L)
        val animeshChild = SimObject(
            localId = 404L,
            fullId = animeshChildId,
            parentId = animeshRoot.localId,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = Vec3(0f, 4.0f, -2.0f),
            scale = Vec3(0.5f, 0.5f, 1.0f),
        )
        scene.putForTest(av)
        scene.putForTest(riggedAttach)
        scene.putForTest(unriggedAttach)
        scene.putForTest(animeshRoot)
        scene.putForTest(animeshChild)

        val ownerPose = AvatarRig.computePose(av.scale.z)
        val pose = testPose()
        val riggedExtents = Vec3(0.4f, 0.3f, 1.2f)
        val groups = listOf(
            testGroup(riggedAttachId, "Rigged Coat", avPos),
            testGroup(unriggedAttachId, "Unrigged Prop", avPos),
            testGroup(animeshChildId, "Animesh Companion", avPos),
        )

        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showHoverTextLabels = false
            showAvatarNameplateLabels = false
        }
        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            avatarPoseProvider = { ownerPose },
            scriptDebugGroups = groups,
            isRiggedProvider = { it.localId == riggedAttach.localId || it.localId == animeshChild.localId },
            riggedHalfExtentsProvider = {
                when (it.localId) {
                    riggedAttach.localId -> riggedExtents
                    else -> null
                }
            },
        )

        val badges = coordinator.projectedScriptErrorBadges.value
        val riggedBadge = badges.first { it.objectId == riggedAttachId }
        val expectedRigged = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(avPos.x, avPos.y, avPos.z + riggedExtents.z + 0.40f),
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        assertEquals(expectedRigged.x, riggedBadge.screenX, 0.5f)
        assertEquals(expectedRigged.y, riggedBadge.screenY, 0.5f)

        val (handBonePos, handBoneRot) = ownerPose.attachmentTransform(unriggedAttach.attachmentPoint)
        val unriggedWorldPos = avPos + (handBonePos + handBoneRot.rotate(unriggedAttach.position))
        val expectedUnrigged = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(unriggedWorldPos.x, unriggedWorldPos.y, unriggedWorldPos.z + 0.4f + 0.40f),
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val unriggedBadge = badges.first { it.objectId == unriggedAttachId }
        assertEquals(expectedUnrigged.x, unriggedBadge.screenX, 0.5f)
        assertEquals(expectedUnrigged.y, unriggedBadge.screenY, 0.5f)

        // Rigged worn Animesh child with null posed extents uses attachRoot.position and obj.scale.z * 0.5f.
        val (skullBonePos, skullBoneRot) = ownerPose.attachmentTransform(animeshRoot.attachmentPoint)
        val animeshWorldPos = avPos + (skullBonePos + skullBoneRot.rotate(animeshRoot.position))
        val expectedAnimesh = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(animeshWorldPos.x, animeshWorldPos.y, animeshWorldPos.z + 0.5f + 0.40f),
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        val animeshBadge = badges.first { it.objectId == animeshChildId }
        assertEquals(expectedAnimesh.x, animeshBadge.screenX, 0.5f)
        assertEquals(expectedAnimesh.y, animeshBadge.screenY, 0.5f)

        // Null posed-extents fallback for rigged non-Animesh attachment uses ownerAv.scale.z * 0.5f.
        val fallbackBadges = WorldLabelProjector.projectScriptErrorBadges(
            scene = scene,
            groups = listOf(testGroup(riggedAttachId, "Rigged Coat", avPos)),
            selfAvatarId = null,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 1920,
            avatarPoseProvider = { ownerPose },
            isRiggedProvider = { it.localId == riggedAttach.localId },
            riggedHalfExtentsProvider = { null },
        )
        val expectedFallback = WorldLabelProjector.projectWorldPoint(
            worldPoint = Vec3(avPos.x, avPos.y, avPos.z + (av.scale.z * 0.5f) + 0.40f),
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            width = 1080,
            height = 1920,
        )!!
        assertEquals(expectedFallback.x, fallbackBadges.single().screenX, 0.5f)
        assertEquals(expectedFallback.y, fallbackBadges.single().screenY, 0.5f)
    }

    @Test
    fun projectScriptErrorBadgesIgnoresNonErrorObjectChatAndCountsOnlyDebugErrors() {
        val scene = SceneStore()
        val chatOnlyId = UUID.randomUUID()
        val mixedId = UUID.randomUUID()
        val posA = Vec3(128f, 128f, 25f)
        val posB = Vec3(128f, 130f, 25f)

        scene.putForTest(SimObject(localId = 501L, fullId = chatOnlyId, position = posA, scale = Vec3(1f, 1f, 2f)))
        scene.putForTest(SimObject(localId = 502L, fullId = mixedId, position = posB, scale = Vec3(1f, 1f, 2f)))

        val chatOnlyGroup = ScriptDebugObjectGroup(
            objectId = chatOnlyId,
            objectName = "Chatty HUD",
            ownerId = UUID.randomUUID(),
            position = posA,
            entries = listOf(
                ScriptDebugEntry(
                    id = 10L,
                    objectId = chatOnlyId,
                    objectName = "Chatty HUD",
                    ownerId = null,
                    position = posA,
                    message = "Owner status ping",
                    timestampMs = 1_700_000_000_000L,
                    kind = ScriptDebugMessageKind.OWNER_SAY,
                ),
                ScriptDebugEntry(
                    id = 11L,
                    objectId = chatOnlyId,
                    objectName = "Chatty HUD",
                    ownerId = null,
                    position = posA,
                    message = "Door opened",
                    timestampMs = 1_700_000_001_000L,
                    kind = ScriptDebugMessageKind.OBJECT_CHAT,
                ),
            ),
            unreadCount = 2,
            lastTimestampMs = 1_700_000_001_000L,
        )

        val mixedGroup = ScriptDebugObjectGroup(
            objectId = mixedId,
            objectName = "Mixed Prim",
            ownerId = UUID.randomUUID(),
            position = posB,
            entries = listOf(
                ScriptDebugEntry(
                    id = 20L,
                    objectId = mixedId,
                    objectName = "Mixed Prim",
                    ownerId = null,
                    position = posB,
                    message = "Math error",
                    timestampMs = 1_700_000_002_000L,
                    kind = ScriptDebugMessageKind.DEBUG_ERROR,
                ),
                ScriptDebugEntry(
                    id = 21L,
                    objectId = mixedId,
                    objectName = "Mixed Prim",
                    ownerId = null,
                    position = posB,
                    message = "Owner notice",
                    timestampMs = 1_700_000_003_000L,
                    kind = ScriptDebugMessageKind.OWNER_SAY,
                ),
                ScriptDebugEntry(
                    id = 22L,
                    objectId = mixedId,
                    objectName = "Mixed Prim",
                    ownerId = null,
                    position = posB,
                    message = "Stack-Heap Collision",
                    timestampMs = 1_700_000_004_000L,
                    kind = ScriptDebugMessageKind.DEBUG_ERROR,
                ),
            ),
            unreadCount = 3,
            lastTimestampMs = 1_700_000_004_000L,
        )

        val badges = WorldLabelProjector.projectScriptErrorBadges(
            scene = scene,
            groups = listOf(chatOnlyGroup, mixedGroup),
            selfAvatarId = null,
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            width = 1080,
            height = 1920,
        )
        assertEquals(1, badges.size)
        assertEquals(mixedId, badges.single().objectId)
        assertEquals(2, badges.single().errorCount)

        // Coordinator with only non-error object chat produces no badges
        val coordinator = SharedProjectedWorldLabelCoordinator().apply {
            showHoverTextLabels = false
            showAvatarNameplateLabels = false
        }
        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.25f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 100_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            scriptDebugGroups = listOf(chatOnlyGroup),
        )
        assertTrue(coordinator.projectedScriptErrorBadges.value.isEmpty())
    }
}
