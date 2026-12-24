package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedMorphTargetBufferCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID

class SharedFilamentMorphTargetBufferTest {
    private val camPos = Vec3(128f, 128f, 25f)

    private fun makeAvatar(localId: Long, distanceMeters: Float): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0x5200L, localId),
        pcode = PCode.AVATAR,
        position = Vec3(128f, 128f + distanceMeters, 25f),
        rotation = Quat.IDENTITY,
        scale = Vec3(0.45f, 0.6f, 1.75f),
    )

    private fun morphedVisualParams(): ByteArray {
        val defaultVp = VisualParams.defaultParams()
        val chinCleftSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_CHIN_CLEFT }
        val eyePopSpec = VisualParams.EDITABLE_SLIDERS.first { it.id == VisualParams.PARAM_ID_EYE_POP }
        return VisualParams.writeSlider(VisualParams.writeSlider(defaultVp, chinCleftSpec, 1f), eyePopSpec, 1f)
    }

    private fun setVisualParams(scene: SceneStore, avatarId: UUID, vp: ByteArray, version: Int) {
        val _ = scene.applyAvatarAppearance(
            avatarId = avatarId,
            textureEntryBytes = ByteArray(0),
            visualParams = vp,
            appearanceVersion = version,
            cofVersion = version,
        )
    }

    @Test
    fun `SharedMorphTargetBufferCache reuses single buffer and defers destruction until no renderable references it`() {
        val cache = SharedMorphTargetBufferCache<Any>()
        var createCount = 0
        val destroyed = ArrayList<Any>()

        val first = cache.getOrCreate {
            createCount++
            Any()
        }
        val reused = cache.getOrCreate {
            createCount++
            Any()
        }
        assertSame(first, reused)
        assertEquals(1, createCount)
        assertSame(first, cache.current)

        // Evict while a live renderable still references `first`.
        assertTrue(cache.evict())
        assertNull(cache.current)
        assertEquals(1, cache.pendingRetirementCount)

        val active: MutableSet<Any> = Collections.newSetFromMap(IdentityHashMap())
        active.add(first)
        assertEquals(0, cache.sweepPending(active) { destroyed += it })
        assertTrue("Active buffer must not be destroyed while referenced", destroyed.isEmpty())

        // Once the renderable is destroyed, sweep destroys `first`.
        active.clear()
        assertEquals(1, cache.sweepPending(active) { destroyed += it })
        assertEquals(1, destroyed.size)
        assertSame(first, destroyed[0])
        assertEquals(0, cache.pendingRetirementCount)

        // Recreate and verify destroyAll cleans up both cached and pending buffers on teardown.
        val second = cache.getOrCreate {
            createCount++
            Any()
        }
        assertTrue(cache.evict())
        val third = cache.getOrCreate {
            createCount++
            Any()
        }
        assertEquals(3, createCount)
        cache.destroyAll { destroyed += it }
        assertNull(cache.current)
        assertEquals(0, cache.pendingRetirementCount)
        assertEquals(3, destroyed.size)
        assertTrue(destroyed.any { it === second })
        assertTrue(destroyed.any { it === third })
    }

    @Test
    fun `resolveAvatarMorphVertexOffset returns 0 for consolidated buffers and face base offset otherwise`() {
        val offsets = AvatarBodyMesh.MORPH_TARGETS.faceVertexOffsets
        for (faceIdx in offsets.indices) {
            assertEquals(
                "Consolidated face $faceIdx already offsets indices in IndexBuffer",
                0,
                resolveAvatarMorphVertexOffset(faceIdx, isConsolidated = true, faceVertexOffsets = offsets),
            )
            assertEquals(
                "Non-consolidated face $faceIdx must offset into shared MorphTargetBuffer",
                offsets[faceIdx],
                resolveAvatarMorphVertexOffset(faceIdx, isConsolidated = false, faceVertexOffsets = offsets),
            )
        }
    }

    @Test
    fun `coordinator with gpuMorphTargetsSupported skips compactedMeshFor and bypasses maxMorphedRemoteAvatars cap`() {
        val scene = SceneStore()
        val self = makeAvatar(localId = 1L, distanceMeters = 2f)
        val selfId = requireNotNull(self.fullId)
        scene.putForTest(self)
        val morphedVp = morphedVisualParams()
        setVisualParams(scene, selfId, morphedVp, version = 1)

        val remoteIds = (1..30).map { idx ->
            val avatar = makeAvatar(localId = 200L + idx, distanceMeters = 3f + idx * 1.2f)
            scene.putForTest(avatar)
            setVisualParams(scene, requireNotNull(avatar.fullId), morphedVp, version = 1)
            avatar.localId
        }

        val coordinator = SharedAvatarPoseCoordinator(animFetcher = null)
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
            maxMorphedRemoteAvatars = RenderTierPolicy.CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS,
            avatarMorphMaxDistanceMeters = RenderTierPolicy.CONSTRAINED_AVATAR_MORPH_MAX_DISTANCE_METERS,
            gpuMorphTargetsSupported = true,
        )

        assertEquals(
            "GPU-morphed path must perform zero AvatarBodyMesh.compactedMeshFor rebuilds",
            0L,
            coordinator.bodyMorphRebuildCount,
        )
        val selfState = coordinator.stateFor(self.localId)!!
        assertTrue(selfState.vertexMorphEligible)
        assertSame(AvatarBodyMesh.COMPACTED_MESH, selfState.cachedBodyCompactedMesh)
        assertFalse(selfState.effectiveVertexMorphs.isNeutral)

        // All 30 remote avatars must retain active morph weights beyond maxMorphedRemoteAvatars (4) and 20m cap.
        for (id in remoteIds) {
            val st = coordinator.stateFor(id)!!
            assertTrue("Remote avatar $id must be morph-eligible on GPU morph path", st.vertexMorphEligible)
            assertSame(AvatarBodyMesh.COMPACTED_MESH, st.cachedBodyCompactedMesh)
            assertEquals(st.shapeMorph.vertexMorphs, st.effectiveVertexMorphs)
            assertFalse(st.effectiveVertexMorphs.isNeutral)
        }

        // A subsequent animation-only frame must retain the same GPU mode as scene sync.
        val initialWeights = (listOf(self.localId) + remoteIds).associateWith { id ->
            coordinator.stateFor(id)!!.effectiveVertexMorphs
        }
        val initialRevisions = initialWeights.keys.associateWith { id ->
            coordinator.stateFor(id)!!.vertexMorphRevision
        }
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
            maxMorphedRemoteAvatars = RenderTierPolicy.CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS,
            avatarMorphMaxDistanceMeters = RenderTierPolicy.CONSTRAINED_AVATAR_MORPH_MAX_DISTANCE_METERS,
            gpuMorphTargetsSupported = true,
        )
        assertEquals(0L, coordinator.bodyMorphRebuildCount)
        for ((id, weights) in initialWeights) {
            val st = coordinator.stateFor(id)!!
            assertEquals(weights, st.effectiveVertexMorphs)
            assertEquals(initialRevisions.getValue(id), st.vertexMorphRevision)
            assertSame(AvatarBodyMesh.COMPACTED_MESH, st.cachedBodyCompactedMesh)
        }

        // Switching to CPU skinning fallback (gpuMorphTargetsSupported = false) restores crowd caps and CPU rebuilds.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 2_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
            maxMorphedRemoteAvatars = RenderTierPolicy.CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS,
            avatarMorphMaxDistanceMeters = RenderTierPolicy.CONSTRAINED_AVATAR_MORPH_MAX_DISTANCE_METERS,
            gpuMorphTargetsSupported = false,
        )
        val fallbackEligibleRemotes = remoteIds.filter { coordinator.stateFor(it)!!.vertexMorphEligible }
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_MORPHED_REMOTE_AVATARS, fallbackEligibleRemotes.size)
        assertNotSame(AvatarBodyMesh.COMPACTED_MESH, coordinator.stateFor(self.localId)!!.cachedBodyCompactedMesh)
        assertEquals(5L, coordinator.bodyMorphRebuildCount)
    }

    @Test
    fun `Drawn exposes morphTargetBuffer field and AvatarRenderer has no dedicated morphable face builder`() {
        val field = WorldRenderer.Drawn::class.java.getDeclaredField("morphTargetBuffer")
        assertNotNull(field)
        val dedicatedBuilder = AvatarRenderer::class.java.declaredMethods.firstOrNull {
            it.name == "buildDedicatedMorphableAvatarBodyFaces"
        }
        assertNull("Dedicated morphable avatar body face builder must be removed from Filament AvatarRenderer", dedicatedBuilder)
    }
}
