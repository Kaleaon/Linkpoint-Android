package app.linkpoint.viewer.world

import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.scene.CameraPose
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
}
