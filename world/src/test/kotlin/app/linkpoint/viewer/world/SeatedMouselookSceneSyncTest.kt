package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID
import kotlin.math.PI

/**
 * Behavioral parity tests verifying the Filament (`WorldRendererSceneSyncFrameUpdate`) and GLES
 * (`GlesWorldRendererSceneSync`) seated mouselook sync pipeline against [SceneStore],
 * [SharedAvatarPoseCoordinator], and [CameraRig].
 */
class SeatedMouselookSceneSyncTest {

    private fun syncSeatedFrame(
        scene: SceneStore,
        selfAvatar: SimObject?,
        rig: CameraRig,
        coordinator: SharedAvatarPoseCoordinator,
        nowNanos: Long,
        fallbackBodyYaw: Float = 0f,
    ) {
        val ownTransform = selfAvatar?.let { scene.interpolatedWorldTransform(it, nowNanos) }
        val seatTransform = rig.updateSitFrame(
            scene = scene,
            fallbackParentLocalId = selfAvatar?.parentId ?: 0L,
            nowNanos = nowNanos,
        )
        rig.updateSeatedAvatarRotation(if (seatTransform != null) ownTransform?.second else null)
        val avatarHeadingRad = if (seatTransform != null) {
            CameraRig.yawFromRotation(ownTransform?.second ?: seatTransform.second, fallbackBodyYaw)
        } else {
            fallbackBodyYaw
        }
        rig.updateSeatedHeading(if (seatTransform != null) avatarHeadingRad else null)
        val eyeHeight = coordinator.eyeOffsetZ(selfAvatar, scene, isSeated = seatTransform != null)
        val avatarPos = ownTransform?.first ?: Vec3.ZERO
        val _ = rig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
    }

    @Test
    fun filamentAndGlesSyncProduceIdenticalSeatedMonoAndStereoPosesOnBankedTurningVehicle() {
        var nowNanos = 1_000_000_000L
        val scene = SceneStore(clockNanos = { nowNanos })
        val seatId = UUID.randomUUID()
        val avatarId = UUID.randomUUID()

        val initialSeatRot = Quat.IDENTITY
        val seat = SimObject(
            localId = 100L,
            fullId = seatId,
            parentId = 0L,
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 25f),
            rotation = initialSeatRot,
            scale = Vec3(2f, 2f, 1f),
        )
        val avatar = SimObject(
            localId = 101L,
            fullId = avatarId,
            parentId = 100L,
            pcode = PCode.AVATAR,
            position = Vec3(0f, 0f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.45f, 0.6f, 1.9f),
        )
        scene.putForTest(seat)
        scene.putForTest(avatar)

        val filamentRig = CameraRig()
        val glesRig = CameraRig()
        val filamentCoord = SharedAvatarPoseCoordinator()
        val glesCoord = SharedAvatarPoseCoordinator()

        syncSeatedFrame(scene, avatar, filamentRig, filamentCoord, nowNanos)
        syncSeatedFrame(scene, avatar, glesRig, glesCoord, nowNanos)

        filamentRig.toggleMouselook(avatarYaw = 0f)
        glesRig.toggleMouselook(avatarYaw = 0f)
        filamentRig.pitch = 0f
        glesRig.pitch = 0f

        // Turn 90 deg around +Z and bank 30 deg around +X.
        val bankedTurnRot = Quat.aroundZ((PI / 2.0).toFloat()) * Quat.fromAxisAngle(Vec3(1f, 0f, 0f), (PI / 6.0).toFloat())
        scene.putForTest(seat.copy(rotation = bankedTurnRot))
        nowNanos += 1_000_000_000L

        syncSeatedFrame(scene, avatar, filamentRig, filamentCoord, nowNanos)
        syncSeatedFrame(scene, avatar, glesRig, glesCoord, nowNanos)

        val avatarPos = scene.interpolatedWorldTransform(avatar, nowNanos)!!.first
        val eyeHeight = filamentCoord.eyeOffsetZ(avatar, scene, isSeated = true)

        val filamentMono = filamentRig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
        val glesMono = glesRig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)
        val (fLeft, fRight) = filamentRig.resolveStereoEyes(avatarPos, avatarEyeHeight = eyeHeight)
        val (gLeft, gRight) = glesRig.resolveStereoEyes(avatarPos, avatarEyeHeight = eyeHeight)

        assertEquals(filamentMono, glesMono)
        assertEquals(fLeft, gLeft)
        assertEquals(fRight, gRight)

        val expectedFwd = bankedTurnRot.rotate(Vec3(1f, 0f, 0f))
        val expectedUp = bankedTurnRot.rotate(Vec3(0f, 0f, 1f))
        val expectedEye = avatarPos + bankedTurnRot.rotate(Vec3(0f, 0f, eyeHeight))
        val actualFwd = (filamentMono.center - filamentMono.eye).normalized()

        assertEquals(expectedEye.x, filamentMono.eye.x, 1e-4f)
        assertEquals(expectedEye.y, filamentMono.eye.y, 1e-4f)
        assertEquals(expectedEye.z, filamentMono.eye.z, 1e-4f)
        assertEquals(expectedFwd.x, actualFwd.x, 1e-4f)
        assertEquals(expectedFwd.y, actualFwd.y, 1e-4f)
        assertEquals(expectedFwd.z, actualFwd.z, 1e-4f)
        assertEquals(expectedUp.x, filamentMono.up.x, 1e-4f)
        assertEquals(expectedUp.y, filamentMono.up.y, 1e-4f)
        assertEquals(expectedUp.z, filamentMono.up.z, 1e-4f)

        // Standing up (parentId = 0L) clears sitFrameRotation and seatedAvatarRotation in both rigs.
        val standingAvatar = avatar.copy(parentId = 0L, position = Vec3(130f, 128f, 25f), rotation = Quat.IDENTITY)
        scene.putForTest(standingAvatar)
        syncSeatedFrame(scene, standingAvatar, filamentRig, filamentCoord, nowNanos)
        syncSeatedFrame(scene, standingAvatar, glesRig, glesCoord, nowNanos)

        assertNull(filamentRig.seatedAvatarRotation)
        assertNull(filamentRig.sitFrameRotation)
        assertNull(glesRig.seatedAvatarRotation)
        assertNull(glesRig.sitFrameRotation)
    }
}
