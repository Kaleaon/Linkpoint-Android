package app.linkpoint.core

import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

class KinematicsAndDeadReckoningTest {

    @Test
    fun deadReckoningAdvancesPositionVelocityAccelerationAndRotationAndClampsAtHalfSecond() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        store.process(Received(Msg.ObjectUpdate, ObjectPackets.full(ObjectSpec(10L, fullId = UUID(1, 10), position = Vec3(10f, 20f, 30f)))))

        val vel = Vec3(4f, 0f, 0f)
        val acc = Vec3(2f, 0f, 0f)
        val angVel = Vec3(0f, 0f, (PI / 2.0).toFloat())
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(
                    localId = 10L,
                    pos = Vec3(10f, 20f, 30f),
                    rot = Quat.IDENTITY,
                    velocity = vel,
                    acceleration = acc,
                    angularVelocity = angVel,
                ),
            ),
        )

        val obj = store.get(10L)!!
        assertEquals(1, store.activeMovingCount())
        assertTrue(10L in store.activeMovingLocalIds(nowNs))

        // At dt = 0.25s: x = 10 + 4*0.25 + 0.5*2*0.25^2 = 11.0625, yaw = pi/8
        val t1 = nowNs + 250_000_000L
        val (p1, r1) = store.interpolatedWorldTransform(obj, t1)!!
        assertEquals(11.0625f, p1.x, 0.02f)
        assertEquals(20f, p1.y, 0.02f)
        val expectedR1 = Quat.aroundZ((PI / 8.0).toFloat())
        assertEquals(1f, abs(r1.dot(expectedR1)), 1e-3f)
        assertEquals(1f, sqrt(r1.dot(r1)), 1e-5f)

        // At dt = 2.0s (packet stall): must clamp to MAX_EXTRAPOLATION_SECONDS (0.5s).
        // x_clamped = 10 + 4*0.5 + 0.5*2*0.25 = 12.25
        val tStall = nowNs + 2_000_000_000L
        val (pStall, rStall) = store.interpolatedWorldTransform(obj, tStall)!!
        assertEquals(12.25f, pStall.x, 0.02f)
        val expectedRClamped = Quat.aroundZ((PI / 4.0).toFloat())
        assertEquals(1f, abs(rStall.dot(expectedRClamped)), 1e-3f)
    }

    @Test
    fun correctionErrorDecaysSmoothlyWithoutVisualPopAndSnapsOnTeleport() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        store.process(Received(Msg.ObjectUpdate, ObjectPackets.full(ObjectSpec(20L, fullId = UUID(2, 20), position = Vec3(50f, 50f, 25f)))))

        // Packet 1: moving at 4 m/s along +X
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(20L, Vec3(50f, 50f, 25f), velocity = Vec3(4f, 0f, 0f)),
            ),
        )

        // Advance 250ms: predicted x = 51.0
        nowNs += 250_000_000L
        val beforePacket2 = store.interpolatedWorldTransform(store.get(20L)!!, nowNs)!!.first
        assertEquals(51.0f, beforePacket2.x, 0.02f)

        // Packet 2 arrives saying authoritative position is actually 50.6 (0.4m behind prediction) and stopped.
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(20L, Vec3(50.6f, 50f, 25f), velocity = Vec3.ZERO),
            ),
        )

        // Immediately at packet arrival (dt = 0): zero visual pop (still at 51.0).
        val objAfter = store.get(20L)!!
        val atArrival = store.interpolatedWorldTransform(objAfter, nowNs)!!.first
        assertEquals(beforePacket2.x, atArrival.x, 1e-3f)

        // After 100ms (1 tau): error decays by ~e^-1 (~36.8% remaining -> ~50.747).
        val at100ms = store.interpolatedWorldTransform(objAfter, nowNs + 100_000_000L)!!.first
        assertTrue("Expected decay between 50.6 and 50.9, got ${at100ms.x}", at100ms.x in 50.70f..50.80f)

        // After 1.0s (past settle window): settled at exact 50.6 and pruned from active movers.
        val settledNs = nowNs + 1_000_000_000L
        val settled = store.interpolatedWorldTransform(objAfter, settledNs)!!.first
        assertEquals(50.6f, settled.x, 1e-4f)
        store.activeMovingLocalIds(settledNs) // triggers prune
        assertEquals(0, store.activeMovingCount())

        // Large jump (> 5m teleport) snaps immediately with zero error smoothing.
        nowNs = settledNs + 100_000_000L
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(20L, Vec3(120f, 50f, 25f), velocity = Vec3.ZERO),
            ),
        )
        val afterTeleport = store.interpolatedWorldTransform(store.get(20L)!!, nowNs)!!.first
        assertEquals(120f, afterTeleport.x, 1e-3f)
        assertEquals(0, store.activeMovingCount())
    }

    @Test
    fun staticObjectsStayOutOfActiveMoverSetAndLinksetChildrenFollowMovingParent() {
        var nowNs = 5_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })

        // 50 static objects
        for (i in 1L..50L) {
            store.putForTest(SimObject(localId = i, fullId = UUID(3, i), position = Vec3(i.toFloat(), 0f, 20f)))
        }
        assertEquals("Static objects must stay out of active movers", 0, store.activeMovingCount())

        // Moving vehicle root (100) + linked child (101)
        store.putForTest(SimObject(localId = 100L, fullId = UUID(4, 100), position = Vec3(10f, 10f, 20f)))
        store.putForTest(SimObject(localId = 101L, fullId = UUID(4, 101), parentId = 100L, position = Vec3(2f, 0f, 0f)))

        val structBefore = store.structuralVersion
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(100L, Vec3(10f, 10f, 20f), velocity = Vec3(5f, 0f, 0f)),
            ),
        )
        assertEquals("Texture-free motion must not bump structuralVersion", structBefore, store.structuralVersion)
        assertEquals(1, store.activeMovingCount())

        val activeIds = store.activeMovingLocalIds(nowNs).toSet()
        assertEquals(setOf(100L, 101L), activeIds)
        assertFalse(1L in activeIds)

        // Child 101 advances along with moving parent 100 at dt = 0.2s -> 10 + 1 + 2 = 13.0
        val (childPos, _) = store.interpolatedWorldTransform(store.get(101L)!!, nowNs + 200_000_000L)!!
        assertEquals(13f, childPos.x, 0.02f)
    }

    @Test
    fun seatedAvatarIgnoresVehicleEchoedLinearVelocityWithoutDoubleExtrapolation() {
        var nowNs = 10_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })

        // Moving vehicle root at (100, 50, 25)
        store.putForTest(
            SimObject(
                localId = 200L,
                fullId = UUID(5, 200),
                pcode = PCode.PRIM,
                position = Vec3(100f, 50f, 25f),
                rotation = Quat.IDENTITY,
            ),
        )
        // Seated avatar at local offset (0, 0, 0.5) on vehicle root 200
        store.putForTest(
            SimObject(
                localId = 201L,
                fullId = UUID(5, 201),
                parentId = 200L,
                pcode = PCode.AVATAR,
                position = Vec3(0f, 0f, 0.5f),
                rotation = Quat.IDENTITY,
            ),
        )

        val vehicleVel = Vec3(12f, 0f, 0f)
        val vehicleAcc = Vec3(4f, 0f, 0f)
        // Both parent and seated avatar receive vehicle-echoed linear kinematics in terse updates.
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(
                    localId = 200L,
                    pos = Vec3(100f, 50f, 25f),
                    rot = Quat.IDENTITY,
                    velocity = vehicleVel,
                    acceleration = vehicleAcc,
                ),
            ),
        )
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(
                    localId = 201L,
                    pos = Vec3(0f, 0f, 0.5f),
                    rot = Quat.IDENTITY,
                    velocity = vehicleVel,
                    acceleration = vehicleAcc,
                    angularVelocity = Vec3(0f, 0f, 1.5f),
                ),
            ),
        )

        // Only the root vehicle should be tracked as an active mover; the seated avatar follows as a descendant.
        assertEquals(1, store.activeMovingCount())
        assertEquals(setOf(200L, 201L), store.activeMovingLocalIds(nowNs).toSet())

        // At dt = 0.25s: vehicle x = 100 + 12*0.25 + 0.5*4*0.25^2 = 103.125
        // Seated avatar must sit at exact parent-composed world position (103.125, 50, 25.5) with zero drift.
        val t1 = nowNs + 250_000_000L
        val (parentPos, parentRot) = store.interpolatedWorldTransform(store.get(200L)!!, t1)!!
        val (avatarPos, avatarRot) = store.interpolatedWorldTransform(store.get(201L)!!, t1)!!
        assertEquals(103.125f, parentPos.x, 0.02f)
        assertEquals(parentPos.x, avatarPos.x, 1e-4f)
        assertEquals(parentPos.y, avatarPos.y, 1e-4f)
        assertEquals(parentPos.z + 0.5f, avatarPos.z, 1e-4f)
        assertEquals(1f, abs(avatarRot.dot(parentRot)), 1e-4f)
    }

    @Test
    fun childPrimPreservesLocalAngularVelocityWhileFollowingMovingParent() {
        var nowNs = 20_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })

        store.putForTest(
            SimObject(
                localId = 300L,
                fullId = UUID(6, 300),
                pcode = PCode.PRIM,
                position = Vec3(40f, 20f, 22f),
                rotation = Quat.IDENTITY,
            ),
        )
        // Spinning wheel/propeller child prim at local offset (1, 0, 0)
        store.putForTest(
            SimObject(
                localId = 301L,
                fullId = UUID(6, 301),
                parentId = 300L,
                pcode = PCode.PRIM,
                position = Vec3(1f, 0f, 0f),
                rotation = Quat.IDENTITY,
            ),
        )

        val vehicleVel = Vec3(8f, 0f, 0f)
        val wheelSpin = Vec3(0f, 0f, (PI / 2.0).toFloat())
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(
                    localId = 300L,
                    pos = Vec3(40f, 20f, 22f),
                    rot = Quat.IDENTITY,
                    velocity = vehicleVel,
                ),
            ),
        )
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(
                    localId = 301L,
                    pos = Vec3(1f, 0f, 0f),
                    rot = Quat.IDENTITY,
                    velocity = vehicleVel,
                    angularVelocity = wheelSpin,
                ),
            ),
        )

        // Both parent (linear) and wheel child (local angular) remain active movers.
        assertEquals(2, store.activeMovingCount())

        // At dt = 0.25s: parent x = 40 + 8*0.25 = 42.0, wheel x = 43.0 (no double linear extrapolation),
        // and wheel local yaw = (pi/2) * 0.25 = pi/8.
        val t1 = nowNs + 250_000_000L
        val (wheelPos, wheelRot) = store.interpolatedWorldTransform(store.get(301L)!!, t1)!!
        assertEquals(43f, wheelPos.x, 0.02f)
        assertEquals(20f, wheelPos.y, 0.02f)
        assertEquals(22f, wheelPos.z, 0.02f)
        val expectedRot = Quat.aroundZ((PI / 8.0).toFloat())
        assertEquals(1f, abs(wheelRot.dot(expectedRot)), 1e-3f)
    }

    @Test
    fun avatarRigGroundsPelvisFromValidCollisionPlaneAndFallsBackOnInvalidPlanes() {
        val scaleZ = AvatarRig.REST_HEIGHT // 1.90m -> defaultSoleZ = -0.95m
        val baselineStand = AvatarRig.computePose(avatarScaleZ = scaleZ, motion = AvatarMotionPose.STAND)
        val baselineWalk = AvatarRig.computePose(avatarScaleZ = scaleZ, motion = AvatarMotionPose.WALK)

        // Sloped ground plane: normal tilted slightly along +X, ground at z = 20.0 under x=128,y=128.
        // Avatar capsule center at z = 21.15 (0.20m higher than default 20.95 due to slope contact).
        val nx = 0.25f
        val nz = sqrt(1f - nx * nx)
        val avatarPos = Vec3(128f, 128f, 21.15f)
        val groundZ = 20.0f
        val d = -(nx * avatarPos.x + nz * groundZ)
        val slopePlane = Vec4(nx, 0f, nz, d)

        val grounded = AvatarRig.computePose(
            avatarScaleZ = scaleZ,
            motion = AvatarMotionPose.WALK,
            collisionPlane = slopePlane,
            avatarWorldPos = avatarPos,
        )
        // groundLocalZ = 20.0 - 21.15 = -1.15 vs default -0.95 => pelvis lowered by 0.20m
        assertEquals(baselineWalk.pelvisZ - 0.20f, grounded.pelvisZ, 1e-4f)

        // Zero-normal plane must fall back cleanly to baseline.
        val zeroNormal = AvatarRig.computePose(
            avatarScaleZ = scaleZ,
            motion = AvatarMotionPose.STAND,
            collisionPlane = Vec4.ZERO,
            avatarWorldPos = avatarPos,
        )
        assertEquals(baselineStand.pelvisZ, zeroNormal.pelvisZ, 1e-5f)

        // Vertical wall normal (nz = 0) must fall back cleanly.
        val wallPlane = AvatarRig.computePose(
            avatarScaleZ = scaleZ,
            motion = AvatarMotionPose.STAND,
            collisionPlane = Vec4(1f, 0f, 0f, -128f),
            avatarWorldPos = avatarPos,
        )
        assertEquals(baselineStand.pelvisZ, wallPlane.pelvisZ, 1e-5f)

        // Uninitialized default plane (0, 0, 1, 0) at z = 21.15m is out of leg reach -> fall back cleanly.
        val uninitializedPlane = AvatarRig.computePose(
            avatarScaleZ = scaleZ,
            motion = AvatarMotionPose.STAND,
            collisionPlane = Vec4(0f, 0f, 1f, 0f),
            avatarWorldPos = avatarPos,
        )
        assertEquals(baselineStand.pelvisZ, uninitializedPlane.pelvisZ, 1e-5f)

        // Airborne pose (FLY) ignores collision plane.
        val flyingWithPlane = AvatarRig.computePose(
            avatarScaleZ = scaleZ,
            motion = AvatarMotionPose.FLY,
            collisionPlane = slopePlane,
            avatarWorldPos = avatarPos,
        )
        val flyingBaseline = AvatarRig.computePose(avatarScaleZ = scaleZ, motion = AvatarMotionPose.FLY)
        assertEquals(flyingBaseline.pelvisZ, flyingWithPlane.pelvisZ, 1e-5f)
    }

    @Test
    fun physicalAngularVelocityClampsAtHalfSecondWhileNonPhysicalTargetOmegaSpinsContinuouslyPast24Hours() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        val omega = Vec3(0f, 0f, (PI / 2.0).toFloat()) // 90 deg/s

        // Physical prim (FLAGS_USE_PHYSICS): must clamp angular dead-reckoning at 0.5s (45 deg) during a stall.
        store.putForTest(
            SimObject(
                localId = 500L,
                fullId = UUID(9, 500),
                position = Vec3(10f, 10f, 20f),
                rotation = Quat.IDENTITY,
                angularVelocity = omega,
                updateFlags = SceneStore.FLAGS_USE_PHYSICS,
                motionTimestampNanos = nowNs,
            ),
        )
        val physObj = store.get(500L)!!
        val (_, physAt2s) = store.interpolatedWorldTransform(physObj, nowNs + 2_000_000_000L)!!
        val expectedClamped = Quat.aroundZ((PI / 4.0).toFloat()) // 0.5s * pi/2 = pi/4
        assertEquals(1f, abs(physAt2s.dot(expectedClamped)), 1e-4f)

        // Non-physical llTargetOmega prim: must continue rotating past 2.0s and past 24 hours without NaN or drift.
        store.putForTest(
            SimObject(
                localId = 501L,
                fullId = UUID(9, 501),
                position = Vec3(20f, 10f, 20f),
                rotation = Quat.IDENTITY,
                angularVelocity = omega,
                updateFlags = 0L,
                motionTimestampNanos = nowNs,
            ),
        )
        val nonPhysObj = store.get(501L)!!

        // At dt = 2.0s: 2.0 * pi/2 = pi (180 deg)
        val (_, rotAt2s) = store.interpolatedWorldTransform(nonPhysObj, nowNs + 2_000_000_000L)!!
        val expected2s = Quat.aroundZ(PI.toFloat())
        assertEquals(1f, abs(rotAt2s.dot(expected2s)), 1e-4f)

        // At dt = 24 hours + 1.0s (86_401s): 86_400s is an exact integer number of full turns (21_600 turns),
        // so the residual angle is +pi/2 (90 deg) with full double-precision accuracy.
        val dt24hPlus1sNanos = 86_401L * 1_000_000_000L
        val (_, rotAt24h) = store.interpolatedWorldTransform(nonPhysObj, nowNs + dt24hPlus1sNanos)!!
        assertTrue(rotAt24h.x.isFinite() && rotAt24h.y.isFinite() && rotAt24h.z.isFinite() && rotAt24h.w.isFinite())
        assertEquals(1f, sqrt(rotAt24h.dot(rotAt24h)), 1e-5f)
        val expected24h = Quat.aroundZ((PI / 2.0).toFloat())
        assertEquals(1f, abs(rotAt24h.dot(expected24h)), 1e-4f)
    }

    @Test
    fun interpolatedRelativeTransformAndIntoComposeSpinningRootAndChildIdentically() {
        val baseNs = 5_000_000_000L
        val store = SceneStore(clockNanos = { baseNs })

        val avatar = SimObject(
            localId = 600L,
            fullId = UUID(10, 600),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 21f),
        )
        // Attachment / HUD root spinning around +Z at pi/2 rad/s
        val attachRoot = SimObject(
            localId = 601L,
            fullId = UUID(10, 601),
            parentId = 600L,
            position = Vec3(0.1f, 0.2f, 0.3f),
            rotation = Quat.IDENTITY,
            angularVelocity = Vec3(0f, 0f, (PI / 2.0).toFloat()),
            motionTimestampNanos = baseNs,
        )
        // Child prim offset along +X by 1.0m, also spinning around +X at pi rad/s
        val child = SimObject(
            localId = 602L,
            fullId = UUID(10, 602),
            parentId = 601L,
            position = Vec3(1f, 0f, 0f),
            rotation = Quat.IDENTITY,
            angularVelocity = Vec3(PI.toFloat(), 0f, 0f),
            motionTimestampNanos = baseNs,
        )
        val orphan = SimObject(
            localId = 603L,
            fullId = UUID(10, 603),
            parentId = 9999L,
            position = Vec3(2f, 3f, 4f),
        )
        store.putForTest(avatar)
        store.putForTest(attachRoot)
        store.putForTest(child)
        store.putForTest(orphan)

        // At dt = 1.0s: root rotated +90 deg around Z -> child's (1, 0, 0) offset moves to (0, 1, 0)
        // plus root position (0.1, 0.2, 0.3) = (0.1, 1.2, 0.3).
        val t1 = baseNs + 1_000_000_000L
        val rel = store.interpolatedRelativeTransform(child, attachRoot, t1)!!
        assertEquals(0.1f, rel.first.x, 1e-4f)
        assertEquals(1.2f, rel.first.y, 1e-4f)
        assertEquals(0.3f, rel.first.z, 1e-4f)

        val expectedRot = (Quat.aroundZ((PI / 2.0).toFloat()) * Quat.fromAxisAngle(Vec3(1f, 0f, 0f), PI.toFloat())).normalized()
        assertEquals(1f, abs(rel.second.dot(expectedRot)), 1e-4f)

        val out = FloatArray(10)
        assertTrue(store.interpolatedRelativeTransformInto(child, attachRoot, out, offset = 2, nowNanos = t1))
        assertEquals(rel.first.x, out[2], 1e-5f)
        assertEquals(rel.first.y, out[3], 1e-5f)
        assertEquals(rel.first.z, out[4], 1e-5f)
        val intoQuat = Quat(out[5], out[6], out[7], out[8])
        assertEquals(1f, abs(rel.second.dot(intoQuat)), 1e-5f)

        // Broken chain must return false without mutating out.
        val sentinel = FloatArray(7) { -42f }
        assertFalse(store.interpolatedRelativeTransformInto(orphan, attachRoot, sentinel, offset = 0, nowNanos = t1))
        for (v in sentinel) {
            assertEquals(-42f, v, 0f)
        }
    }
}
