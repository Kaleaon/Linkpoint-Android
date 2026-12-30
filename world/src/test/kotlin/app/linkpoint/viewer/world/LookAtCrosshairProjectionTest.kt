package app.linkpoint.viewer.world

import app.linkpoint.core.LookAtTargetState
import app.linkpoint.core.PointAtTargetState
import app.linkpoint.core.net.LookAtTargetType
import app.linkpoint.core.net.PointAtTargetType
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LookAtCrosshairProjectionTest {

    private fun testPose() = CameraPose(
        eye = Vec3(0f, 0f, 2f),
        center = Vec3(10f, 0f, 2f),
        up = Vec3(0f, 0f, 1f),
    )

    @Test
    fun projectsGlobalAndObjectTargetsAndFiltersBehindCameraAndMaxDistance() {
        val scene = SceneStore()
        val objId = UUID.randomUUID()
        val sourceA = UUID.randomUUID()
        val sourceB = UUID.randomUUID()
        val sourceBehind = UUID.randomUUID()
        val sourceTooFar = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = objId,
                pcode = PCode.PRIM,
                position = Vec3(12f, 1f, 2f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = sourceA,
                pcode = PCode.AVATAR,
                position = Vec3(8f, -1f, 2f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )

        val targets = listOf(
            LookAtTargetState(
                sourceId = sourceA,
                targetId = UUID(0L, 0L),
                targetOffsetX = 10.0,
                targetOffsetY = 0.0,
                targetOffsetZ = 2.0,
                lookAtType = LookAtTargetType.FREELOOK,
                colorArgb = 0xFF57F1DB.toInt(),
                updatedAtMs = 1_000L,
            ),
            LookAtTargetState(
                sourceId = sourceB,
                targetId = objId,
                targetOffsetX = 0.0,
                targetOffsetY = 0.5,
                targetOffsetZ = 0.0,
                lookAtType = LookAtTargetType.SELECT,
                colorArgb = 0xFFFFB95F.toInt(),
                updatedAtMs = 1_000L,
            ),
            LookAtTargetState(
                sourceId = sourceBehind,
                targetId = UUID(0L, 0L),
                targetOffsetX = -5.0,
                targetOffsetY = 0.0,
                targetOffsetZ = 2.0,
                lookAtType = LookAtTargetType.FREELOOK,
                colorArgb = 0xFFFFFFFF.toInt(),
                updatedAtMs = 1_000L,
            ),
            LookAtTargetState(
                sourceId = sourceTooFar,
                targetId = UUID(0L, 0L),
                targetOffsetX = 95.0,
                targetOffsetY = 0.0,
                targetOffsetZ = 2.0,
                lookAtType = LookAtTargetType.FREELOOK,
                colorArgb = 0xFFFFFFFF.toInt(),
                updatedAtMs = 1_000L,
            ),
        )

        val projected = WorldLabelProjector.projectLookAtCrosshairs(
            scene = scene,
            targets = targets,
            selfAvatarId = null,
            regionHandle = 0L,
            knownNameProvider = { id ->
                when (id) {
                    sourceA -> "Maya Lin"
                    sourceB -> "Devon Park"
                    else -> null
                }
            },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1000,
            height = 2000,
            showNames = true,
            allowAvatarNames = true,
            hideOwnCrosshair = true,
            showTargetLines = true,
        )

        assertEquals(2, projected.size)
        val first = projected[0]
        assertEquals(sourceA, first.sourceId)
        assertEquals("Maya Lin", first.displayName)
        assertEquals(500f, first.screenX, 1f)
        assertEquals(1000f, first.screenY, 1f)
        assertNotNull(first.sourceScreenX)
        assertNotNull(first.sourceScreenY)

        val second = projected[1]
        assertEquals(sourceB, second.sourceId)
        assertEquals("Devon Park", second.displayName)
        assertNull(second.sourceScreenX)
    }

    @Test
    fun honorsHideOwnCrosshairAllowAvatarNamesAndMaxCap() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val otherA = UUID.randomUUID()
        val otherB = UUID.randomUUID()
        val targets = listOf(
            LookAtTargetState(selfId, UUID(0L, 0L), 6.0, 0.0, 2.0, LookAtTargetType.IDLE, 0xFFFFFFFF.toInt(), 1_000L),
            LookAtTargetState(otherA, UUID(0L, 0L), 8.0, 0.5, 2.0, LookAtTargetType.FREELOOK, 0xFFFFFFFF.toInt(), 1_000L),
            LookAtTargetState(otherB, UUID(0L, 0L), 14.0, -0.5, 2.0, LookAtTargetType.FREELOOK, 0xFFFFFFFF.toInt(), 1_000L),
        )

        val hiddenOwnAndNames = WorldLabelProjector.projectLookAtCrosshairs(
            scene = scene,
            targets = targets,
            selfAvatarId = selfId,
            regionHandle = 0L,
            knownNameProvider = { "Resident Name" },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1000,
            height = 2000,
            showNames = true,
            allowAvatarNames = false,
            hideOwnCrosshair = true,
            showTargetLines = false,
            maxCrosshairs = 1,
        )
        assertEquals(1, hiddenOwnAndNames.size)
        assertEquals(otherA, hiddenOwnAndNames.single().sourceId)
        assertNull(hiddenOwnAndNames.single().displayName)

        val withOwnVisible = WorldLabelProjector.projectLookAtCrosshairs(
            scene = scene,
            targets = targets,
            selfAvatarId = selfId,
            regionHandle = 0L,
            knownNameProvider = { "Self Resident" },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1000,
            height = 2000,
            showNames = true,
            allowAvatarNames = true,
            hideOwnCrosshair = false,
            showTargetLines = false,
        )
        assertEquals(3, withOwnVisible.size)
        assertTrue(withOwnVisible.first().isSelf)
        assertEquals("Self Resident", withOwnVisible.first().displayName)
    }

    @Test
    fun coordinatorPrunesCrosshairsAndNamesImmediatelyOnPolicyChange() {
        val coordinator = SharedProjectedWorldLabelCoordinator()
        val scene = SceneStore()
        val otherId = UUID.randomUUID()
        val target = LookAtTargetState(otherId, UUID(0L, 0L), 10.0, 0.0, 2.0, LookAtTargetType.FREELOOK, 0xFF57F1DB.toInt(), 1_000L)

        coordinator.showLookAtCrosshairs = true
        coordinator.showLookAtNames = true
        coordinator.allowAvatarNameplateLabels = true

        coordinator.update(
            scene = scene,
            selfAvatarId = null,
            knownNameProvider = { "Maya Lin" },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = 100_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            lookAtTargets = listOf(target),
        )
        assertEquals(1, coordinator.projectedLookAtCrosshairs.value.size)
        assertEquals("Maya Lin", coordinator.projectedLookAtCrosshairs.value.single().displayName)

        // Privacy Shield / RLVa disables avatar names -> immediate name pruning without waiting for next frame
        coordinator.allowAvatarNameplateLabels = false
        assertEquals(1, coordinator.projectedLookAtCrosshairs.value.size)
        assertNull(coordinator.projectedLookAtCrosshairs.value.single().displayName)

        // Disabling crosshairs clears immediately
        coordinator.showLookAtCrosshairs = false
        assertTrue(coordinator.projectedLookAtCrosshairs.value.isEmpty())
    }

    @Test
    fun projectsPointAtBeamsForObjectAndGlobalTargetsAndFiltersBehindCamera() {
        val scene = SceneStore()
        val objId = UUID.randomUUID()
        val sourceA = UUID.randomUUID()
        val sourceBehind = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = objId,
                pcode = PCode.PRIM,
                position = Vec3(12f, 1f, 2f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = sourceA,
                pcode = PCode.AVATAR,
                position = Vec3(8f, -1f, 2f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 1.8f),
            ),
        )

        val targets = listOf(
            PointAtTargetState(
                sourceId = sourceA,
                targetId = objId,
                targetOffsetX = 0.0,
                targetOffsetY = 0.0,
                targetOffsetZ = 0.0,
                pointAtType = PointAtTargetType.SELECT,
                colorArgb = 0xFF57F1DB.toInt(),
                updatedAtMs = 1_000L,
            ),
            PointAtTargetState(
                sourceId = sourceBehind,
                targetId = UUID(0L, 0L),
                targetOffsetX = -5.0,
                targetOffsetY = 0.0,
                targetOffsetZ = 2.0,
                pointAtType = PointAtTargetType.GRAB,
                colorArgb = 0xFF57F1DB.toInt(),
                updatedAtMs = 1_000L,
            ),
        )

        val projected = WorldLabelProjector.projectPointAtBeams(
            scene = scene,
            targets = targets,
            selfAvatarId = sourceA,
            regionHandle = 0L,
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            width = 1000,
            height = 2000,
        )

        assertEquals(1, projected.size)
        val beam = projected.single()
        assertEquals(sourceA, beam.sourceId)
        assertTrue(beam.isSelf)
        assertEquals(PointAtTargetType.SELECT, beam.pointAtType)
        assertTrue(beam.targetScreenX > 0f)
        assertTrue(beam.sourceScreenX > 0f)
    }

    @Test
    fun coordinatorProjectsAndImmediatelyPrunesPointAtBeamsOnToggle() {
        val coordinator = SharedProjectedWorldLabelCoordinator()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val beamTarget = PointAtTargetState(
            sourceId = selfId,
            targetId = UUID(0L, 0L),
            targetOffsetX = 10.0,
            targetOffsetY = 0.0,
            targetOffsetZ = 2.0,
            pointAtType = PointAtTargetType.SELECT,
            colorArgb = 0xFF57F1DB.toInt(),
            updatedAtMs = 1_000L,
        )

        coordinator.showSelectionBeam = true
        coordinator.update(
            scene = scene,
            selfAvatarId = selfId,
            knownNameProvider = { null },
            pose = testPose(),
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = 1000,
            viewportHeight = 2000,
            nowNanos = 100_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
            pointAtTargets = listOf(beamTarget),
        )
        assertEquals(1, coordinator.projectedPointAtBeams.value.size)
        assertEquals(selfId, coordinator.projectedPointAtBeams.value.single().sourceId)

        // Disabling selection beam immediately clears projected beams without waiting for next frame
        coordinator.showSelectionBeam = false
        assertTrue(coordinator.projectedPointAtBeams.value.isEmpty())
    }
}
