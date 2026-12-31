package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.LightSyncGate
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedWorldLightResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class SharedWorldLightResolverTest {
    private val sampleLight = LightParams(
        colorR = 1f,
        colorG = 0.85f,
        colorB = 0.6f,
        intensity = 0.9f,
        radius = 8f,
        falloff = 0.5f,
        cutoff = 0.05f,
    )

    private val sampleProjector = LightImageParams(
        texture = UUID(0x1111L, 0x2222L),
        fov = 0.8f,
        focus = 0.1f,
        ambiance = 0f,
    )

    private fun quatFromAxisAngle(ax: Float, ay: Float, az: Float, radians: Float): Quat {
        val half = radians * 0.5f
        val s = sin(half)
        return Quat(ax * s, ay * s, az * s, cos(half)).normalized()
    }

    private fun assertVec3Equals(expected: Vec3, actual: Vec3, eps: Float = 1e-4f) {
        assertEquals("x mismatch: expected=$expected actual=$actual", expected.x, actual.x, eps)
        assertEquals("y mismatch: expected=$expected actual=$actual", expected.y, actual.y, eps)
        assertEquals("z mismatch: expected=$expected actual=$actual", expected.z, actual.z, eps)
    }

    private fun assertQuatEquivalent(expected: Quat, actual: Quat, eps: Float = 1e-4f) {
        val e = expected.normalized()
        val a = actual.normalized()
        val dot = abs(e.x * a.x + e.y * a.y + e.z * a.z + e.w * a.w)
        assertTrue("quaternion mismatch: expected=$e actual=$a dot=$dot", dot >= 1f - eps)
    }

    @Test
    fun hudRootAndChildLightsAndProjectorsEmitNoWorldCandidates() {
        val store = SceneStore()
        val avatar = SimObject(
            localId = 10L,
            fullId = UUID(1, 10),
            pcode = PCode.AVATAR,
            position = Vec3(100f, 100f, 25f),
        )
        val hudRoot = SimObject(
            localId = 11L,
            fullId = UUID(1, 11),
            parentId = 10L,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0.1f, 0.2f),
            light = sampleLight,
            lightImage = sampleProjector,
        )
        val hudChild = SimObject(
            localId = 12L,
            fullId = UUID(1, 12),
            parentId = 11L,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0.05f, -0.05f),
            light = sampleLight,
            lightImage = sampleProjector,
        )
        store.putForTest(avatar)
        store.putForTest(hudRoot)
        store.putForTest(hudChild)

        val coordinator = SharedAvatarPoseCoordinator()
        val ownerCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
        val scratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()

        assertTrue(SharedWorldLightResolver.isHudLightObject(store, hudRoot))
        assertTrue(SharedWorldLightResolver.isHudLightObject(store, hudChild))

        val resolvedIds = ArrayList<Long>()
        SharedWorldLightResolver.forEachResolvedWorldLight(
            scene = store,
            poseCoordinator = coordinator,
            ownerTransformCache = ownerCache,
            attachmentScratch = scratch,
            nowNanos = 1_000_000_000L,
        ) { obj, _, _, _ ->
            resolvedIds += obj.localId
        }
        assertTrue("HUD root and child lights/projectors must emit zero world candidates", resolvedIds.isEmpty())
    }

    @Test
    fun orphanHudRootAndChildLightsAreExcludedWhenAvatarIsAbsent() {
        val store = SceneStore()
        val orphanHudRoot = SimObject(
            localId = 21L,
            fullId = UUID(2, 21),
            parentId = 999L, // wearing avatar not yet in SceneStore
            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            light = sampleLight,
            lightImage = sampleProjector,
        )
        val orphanHudChild = SimObject(
            localId = 22L,
            fullId = UUID(2, 22),
            parentId = 21L,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = Vec3(0.1f, 0f, 0f),
            light = sampleLight,
            lightImage = sampleProjector,
        )
        store.putForTest(orphanHudRoot)
        store.putForTest(orphanHudChild)

        val coordinator = SharedAvatarPoseCoordinator()
        val ownerCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
        val scratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()

        assertTrue(SharedWorldLightResolver.isHudLightObject(store, orphanHudRoot))
        assertTrue(SharedWorldLightResolver.isHudLightObject(store, orphanHudChild))

        val resolvedIds = ArrayList<Long>()
        SharedWorldLightResolver.forEachResolvedWorldLight(
            scene = store,
            poseCoordinator = coordinator,
            ownerTransformCache = ownerCache,
            attachmentScratch = scratch,
            nowNanos = 1_000_000_000L,
        ) { obj, _, _, _ ->
            resolvedIds += obj.localId
        }
        assertTrue("orphan HUD prims must emit zero world candidates", resolvedIds.isEmpty())
    }

    @Test
    fun bodyAttachedRootAndChildLightsComposeOwnerAvatarBoneAndLocalTransforms() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        val avFullId = UUID(3, 30)
        val avPos = Vec3(128f, 64f, 22f)
        val avRot = quatFromAxisAngle(0f, 0f, 1f, (PI / 3.0).toFloat())
        val avatar = SimObject(
            localId = 30L,
            fullId = avFullId,
            pcode = PCode.AVATAR,
            scale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
            position = avPos,
            rotation = avRot,
        )
        val rootRelPos = Vec3(0.05f, 0.12f, -0.03f)
        val rootRelRot = quatFromAxisAngle(0f, 1f, 0f, 0.4f)
        val attachRoot = SimObject(
            localId = 31L,
            fullId = UUID(3, 31),
            parentId = 30L,
            attachmentPoint = 6, // Right Hand
            pcode = PCode.PRIM,
            position = rootRelPos,
            rotation = rootRelRot,
            light = sampleLight,
            lightImage = sampleProjector,
        )
        val childLocalPos = Vec3(0.25f, -0.08f, 0.15f)
        val childLocalRot = quatFromAxisAngle(1f, 0f, 0f, 0.7f)
        val attachChild = SimObject(
            localId = 32L,
            fullId = UUID(3, 32),
            parentId = 31L,
            attachmentPoint = 0,
            pcode = PCode.PRIM,
            position = childLocalPos,
            rotation = childLocalRot,
            light = sampleLight,
            lightImage = sampleProjector,
        )
        store.putForTest(avatar)
        store.putForTest(attachRoot)
        store.putForTest(attachChild)

        val coordinator = SharedAvatarPoseCoordinator()
        val ownerCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
        val scratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()

        // 1. Before updatePoses, resolver falls back to AvatarRig.computePose(avatar.scale.z).
        val fallbackPose = AvatarRig.computePose(avatar.scale.z)
        val (fallbackBonePos, fallbackBoneRot) = fallbackPose.attachmentTransform(6)
        val expectedFallbackRootPos = avPos + avRot.rotate(fallbackBonePos + fallbackBoneRot.rotate(rootRelPos))
        val expectedFallbackRootRot = (avRot * (fallbackBoneRot * rootRelRot)).normalized()
        val childRelPos = rootRelPos + rootRelRot.rotate(childLocalPos)
        val childRelRot = (rootRelRot * childLocalRot).normalized()
        val expectedFallbackChildPos = avPos + avRot.rotate(fallbackBonePos + fallbackBoneRot.rotate(childRelPos))
        val expectedFallbackChildRot = (avRot * (fallbackBoneRot * childRelRot)).normalized()

        val fallbackResolved = HashMap<Long, Pair<Vec3, Quat>>()
        SharedWorldLightResolver.forEachResolvedWorldLight(
            scene = store,
            poseCoordinator = coordinator,
            ownerTransformCache = ownerCache,
            attachmentScratch = scratch,
            nowNanos = nowNs,
        ) { obj, _, pos, rot ->
            fallbackResolved[obj.localId] = pos to rot
        }
        assertEquals(2, fallbackResolved.size)
        assertVec3Equals(expectedFallbackRootPos, fallbackResolved.getValue(31L).first)
        assertQuatEquivalent(expectedFallbackRootRot, fallbackResolved.getValue(31L).second)
        assertVec3Equals(expectedFallbackChildPos, fallbackResolved.getValue(32L).first)
        assertQuatEquivalent(expectedFallbackChildRot, fallbackResolved.getValue(32L).second)

        // 2. After stepping an active pose in SharedAvatarPoseCoordinator, resolver uses the active pose.
        nowNs += 50_000_000L
        coordinator.updatePoses(
            scene = store,
            dt = 0.05f,
            nowNanos = nowNs,
            ownAvatarId = avFullId,
        )
        val activePose = coordinator.poseFor(30L)!!
        val ownerEntry = ownerCache.also { it.beginFrame() }.resolve(30L, store, coordinator, nowNs)!!
        val (activeBonePos, activeBoneRot) = activePose.attachmentTransform(6)
        val expectedActiveRootPos = ownerEntry.worldPos + ownerEntry.worldRot.rotate(activeBonePos + activeBoneRot.rotate(rootRelPos))
        val expectedActiveRootRot = (ownerEntry.worldRot * (activeBoneRot * rootRelRot)).normalized()
        val expectedActiveChildPos = ownerEntry.worldPos + ownerEntry.worldRot.rotate(activeBonePos + activeBoneRot.rotate(childRelPos))
        val expectedActiveChildRot = (ownerEntry.worldRot * (activeBoneRot * childRelRot)).normalized()

        val activeResolved = HashMap<Long, Pair<Vec3, Quat>>()
        SharedWorldLightResolver.forEachResolvedWorldLight(
            scene = store,
            poseCoordinator = coordinator,
            ownerTransformCache = ownerCache,
            attachmentScratch = scratch,
            nowNanos = nowNs,
        ) { obj, _, pos, rot ->
            activeResolved[obj.localId] = pos to rot
        }
        assertEquals(2, activeResolved.size)
        assertVec3Equals(expectedActiveRootPos, activeResolved.getValue(31L).first)
        assertQuatEquivalent(expectedActiveRootRot, activeResolved.getValue(31L).second)
        assertVec3Equals(expectedActiveChildPos, activeResolved.getValue(32L).first)
        assertQuatEquivalent(expectedActiveChildRot, activeResolved.getValue(32L).second)
    }

    @Test
    fun unattachedWorldLightUsesInterpolatedWorldTransform() {
        val t0 = 1_000_000_000L
        val t1 = 1_250_000_000L
        val store = SceneStore(clockNanos = { t0 })
        val movingLight = SimObject(
            localId = 40L,
            fullId = UUID(4, 40),
            pcode = PCode.PRIM,
            position = Vec3(50f, 50f, 25f),
            rotation = Quat.IDENTITY,
            velocity = Vec3(4f, 0f, 0f),
            angularVelocity = Vec3(0f, 0f, 2f),
            motionTimestampNanos = t0,
            light = sampleLight,
            lightImage = sampleProjector,
        )
        store.putForTest(movingLight)

        val coordinator = SharedAvatarPoseCoordinator()
        val ownerCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
        val scratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()

        assertTrue(
            SharedWorldLightResolver.resolveLightTransformInto(
                obj = movingLight,
                scene = store,
                poseCoordinator = coordinator,
                ownerTransformCache = ownerCache,
                attachmentScratch = scratch,
                nowNanos = t1,
            ),
        )
        val expected = store.interpolatedWorldTransform(movingLight, t1)!!
        assertVec3Equals(expected.first, Vec3(scratch.px, scratch.py, scratch.pz))
        assertQuatEquivalent(expected.second, Quat(scratch.qx, scratch.qy, scratch.qz, scratch.qw))
        assertTrue("interpolated X position must advance past rest position", scratch.px > 50.5f)
    }

    @Test
    fun dynamicLightRevisionGatesAnimatedAvatarAndKinematicLightsWhileSkippingStationaryFrames() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        val avFullId = UUID(5, 50)
        val avatar = SimObject(
            localId = 50L,
            fullId = avFullId,
            pcode = PCode.AVATAR,
            scale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
            position = Vec3(128f, 128f, 22f),
        )
        val bodyLight = SimObject(
            localId = 51L,
            fullId = UUID(5, 51),
            parentId = 50L,
            attachmentPoint = 6,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0.1f, 0f),
            light = sampleLight,
        )
        store.putForTest(avatar)
        store.putForTest(bodyLight)

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updatePoses(scene = store, dt = 0.016f, nowNanos = nowNs, ownAvatarId = avFullId)

        val gate = LightSyncGate()
        val rev0 = SharedWorldLightResolver.computeDynamicLightRevision(store, coordinator, nowNs)
        assertTrue(
            gate.shouldSync(
                sceneVersion = store.lightVersion,
                camX = 128f,
                camY = 120f,
                camZ = 24f,
                targetX = 128f,
                targetY = 128f,
                targetZ = 22f,
                maxLocalLights = 16,
                maxLightRangeMeters = 96f,
                allowProjectorPrefetch = true,
                effectiveSpotShadowDetail = 1,
                effectiveBatterySaver = false,
                gpuOverloaded = false,
                hasActiveFades = false,
                allowPendingProjectorRetry = false,
                dynamicLightRevision = rev0,
            ),
        )
        gate.recordSynced(
            sceneVersion = store.lightVersion,
            camX = 128f,
            camY = 120f,
            camZ = 24f,
            targetX = 128f,
            targetY = 128f,
            targetZ = 22f,
            maxLocalLights = 16,
            maxLightRangeMeters = 96f,
            allowProjectorPrefetch = true,
            effectiveSpotShadowDetail = 1,
            effectiveBatterySaver = false,
            gpuOverloaded = false,
            hasPendingProjectorTextures = false,
            dynamicLightRevision = rev0,
        )

        // Repeated frame without pose revision change or kinematics keeps revision constant and skips sync.
        val revStationary = SharedWorldLightResolver.computeDynamicLightRevision(store, coordinator, nowNs + 16_666_667L)
        assertEquals("stationary non-kinematic attached light revision must remain constant", rev0, revStationary)
        assertFalse(
            gate.shouldSync(
                sceneVersion = store.lightVersion,
                camX = 128f,
                camY = 120f,
                camZ = 24f,
                targetX = 128f,
                targetY = 128f,
                targetZ = 22f,
                maxLocalLights = 16,
                maxLightRangeMeters = 96f,
                allowProjectorPrefetch = true,
                effectiveSpotShadowDetail = 1,
                effectiveBatterySaver = false,
                gpuOverloaded = false,
                hasActiveFades = false,
                allowPendingProjectorRetry = false,
                dynamicLightRevision = revStationary,
            ),
        )

        // Advancing avatar pose steps poseRevision -> dynamicLightRevision changes -> gate triggers sync.
        nowNs += 100_000_000L
        coordinator.updatePoses(scene = store, dt = 0.1f, nowNanos = nowNs, ownAvatarId = avFullId)
        val revAfterPose = SharedWorldLightResolver.computeDynamicLightRevision(store, coordinator, nowNs)
        assertNotEquals("advancing light-bearing avatar poseRevision must change dynamicLightRevision", rev0, revAfterPose)
        assertTrue(
            gate.shouldSync(
                sceneVersion = store.lightVersion,
                camX = 128f,
                camY = 120f,
                camZ = 24f,
                targetX = 128f,
                targetY = 128f,
                targetZ = 22f,
                maxLocalLights = 16,
                maxLightRangeMeters = 96f,
                allowProjectorPrefetch = true,
                effectiveSpotShadowDetail = 1,
                effectiveBatterySaver = false,
                gpuOverloaded = false,
                hasActiveFades = false,
                allowPendingProjectorRetry = false,
                dynamicLightRevision = revAfterPose,
            ),
        )

        // Spinning world light changes revision whenever nowNanos advances.
        val spinningWorldLight = SimObject(
            localId = 52L,
            fullId = UUID(5, 52),
            pcode = PCode.PRIM,
            position = Vec3(130f, 128f, 23f),
            angularVelocity = Vec3(0f, 0f, 1.5f),
            motionTimestampNanos = nowNs,
            light = sampleLight,
        )
        store.putForTest(spinningWorldLight)
        val revSpin0 = SharedWorldLightResolver.computeDynamicLightRevision(store, coordinator, nowNs)
        val revSpin1 = SharedWorldLightResolver.computeDynamicLightRevision(store, coordinator, nowNs + 16_666_667L)
        assertNotEquals("active kinematic light must advance dynamicLightRevision across frames", revSpin0, revSpin1)
    }

    @Test
    fun hudOnlyAnimatingAvatarDoesNotPerturbDynamicLightRevision() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        val avFullId = UUID(6, 60)
        val avatar = SimObject(
            localId = 60L,
            fullId = avFullId,
            pcode = PCode.AVATAR,
            scale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
            position = Vec3(128f, 128f, 22f),
        )
        val hudLight = SimObject(
            localId = 61L,
            fullId = UUID(6, 61),
            parentId = 60L,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            light = sampleLight,
        )
        store.putForTest(avatar)
        store.putForTest(hudLight)

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updatePoses(scene = store, dt = 0.016f, nowNanos = nowNs, ownAvatarId = avFullId)
        val rev0 = SharedWorldLightResolver.computeDynamicLightRevision(store, coordinator, nowNs)

        nowNs += 100_000_000L
        coordinator.updatePoses(scene = store, dt = 0.1f, nowNanos = nowNs, ownAvatarId = avFullId)
        val rev1 = SharedWorldLightResolver.computeDynamicLightRevision(store, coordinator, nowNs)
        assertEquals("HUD-only avatar animation must not change dynamicLightRevision", rev0, rev1)
    }

    @Test
    fun renderAttachedLightsFalseSkipsBodyAttachedLightsWhileKeepingWorldLightsAndHudExclusion() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        val avFullId = UUID(7, 70)
        val avatar = SimObject(
            localId = 70L,
            fullId = avFullId,
            pcode = PCode.AVATAR,
            scale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
            position = Vec3(128f, 128f, 22f),
        )
        val bodyLight = SimObject(
            localId = 71L,
            fullId = UUID(7, 71),
            parentId = 70L,
            attachmentPoint = 2, // Head / face light
            pcode = PCode.PRIM,
            position = Vec3(0f, 0.2f, 0f),
            light = sampleLight,
        )
        val hudLight = SimObject(
            localId = 72L,
            fullId = UUID(7, 72),
            parentId = 70L,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            light = sampleLight,
        )
        val worldLight = SimObject(
            localId = 73L,
            fullId = UUID(7, 73),
            pcode = PCode.PRIM,
            position = Vec3(132f, 128f, 24f),
            light = sampleLight,
        )
        store.putForTest(avatar)
        store.putForTest(bodyLight)
        store.putForTest(hudLight)
        store.putForTest(worldLight)

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updatePoses(scene = store, dt = 0.016f, nowNanos = nowNs, ownAvatarId = avFullId)
        val ownerCache = SharedAvatarPoseCoordinator.OwnerTransformCache()
        val scratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()

        val resolvedWhenEnabled = mutableSetOf<Long>()
        SharedWorldLightResolver.forEachResolvedWorldLight(
            scene = store,
            poseCoordinator = coordinator,
            ownerTransformCache = ownerCache,
            attachmentScratch = scratch,
            nowNanos = nowNs,
            renderAttachedLights = true,
        ) { obj, _, _, _ ->
            resolvedWhenEnabled += obj.localId
        }
        assertEquals(setOf(71L, 73L), resolvedWhenEnabled)

        val resolvedWhenDisabled = mutableSetOf<Long>()
        SharedWorldLightResolver.forEachResolvedWorldLight(
            scene = store,
            poseCoordinator = coordinator,
            ownerTransformCache = ownerCache,
            attachmentScratch = scratch,
            nowNanos = nowNs,
            renderAttachedLights = false,
        ) { obj, _, _, _ ->
            resolvedWhenDisabled += obj.localId
        }
        assertEquals(setOf(73L), resolvedWhenDisabled)

        // Dynamic light revision changes when toggling renderAttachedLights,
        // and ignores animating body-attached lights while disabled.
        val revEnabled = SharedWorldLightResolver.computeDynamicLightRevision(
            scene = store,
            poseCoordinator = coordinator,
            nowNanos = nowNs,
            renderAttachedLights = true,
        )
        val revDisabled0 = SharedWorldLightResolver.computeDynamicLightRevision(
            scene = store,
            poseCoordinator = coordinator,
            nowNanos = nowNs,
            renderAttachedLights = false,
        )
        assertNotEquals("toggling renderAttachedLights must change dynamicLightRevision", revEnabled, revDisabled0)

        nowNs += 100_000_000L
        coordinator.updatePoses(scene = store, dt = 0.1f, nowNanos = nowNs, ownAvatarId = avFullId)
        val revDisabled1 = SharedWorldLightResolver.computeDynamicLightRevision(
            scene = store,
            poseCoordinator = coordinator,
            nowNanos = nowNs,
            renderAttachedLights = false,
        )
        assertEquals(
            "animating avatar wearing face light must not perturb revision when renderAttachedLights is false",
            revDisabled0,
            revDisabled1,
        )
    }
}
