package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesOpaqueBatchScratch
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.computeGlesObjectSignature
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class JellyDollInstancedSilhouetteTest {
    private fun avatarObject(
        localId: Long,
        fullId: UUID = UUID(0L, localId),
        pos: Vec3 = Vec3(128f + (localId % 6) * 2f, 128f + (localId / 6) * 2f, 25f),
        rot: Quat = Quat.IDENTITY,
        scale: Vec3 = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        pcode = PCode.AVATAR,
        position = pos,
        rotation = rot,
        scale = scale,
    )

    @Test
    fun avatarEntitySignaturesIncludeJellyDollStateOnFilamentAndGles() {
        val av = avatarObject(localId = 100L)

        val filamentFull = computeWorldObjectSignature(av, gpuSkinningEnabled = true, isJellyDolled = false)
        val filamentJelly = computeWorldObjectSignature(av, gpuSkinningEnabled = true, isJellyDolled = true)
        assertNotEquals("Filament signature must change when JellyDoll state toggles", filamentFull, filamentJelly)
        assertEquals(
            "Filament signature must remain stable when JellyDoll state is unchanged",
            filamentJelly,
            computeWorldObjectSignature(av, gpuSkinningEnabled = true, isJellyDolled = true),
        )

        val glesFull = computeGlesObjectSignature(av, lod = null, ownerKey = 0L, gpuSkinningEnabled = true, isJellyDolled = false)
        val glesJelly = computeGlesObjectSignature(av, lod = null, ownerKey = 0L, gpuSkinningEnabled = true, isJellyDolled = true)
        assertNotEquals("GLES signature must change when JellyDoll state toggles", glesFull, glesJelly)
        assertEquals(
            "GLES signature must remain stable when JellyDoll state is unchanged",
            glesJelly,
            computeGlesObjectSignature(av, lod = null, ownerKey = 0L, gpuSkinningEnabled = true, isJellyDolled = true),
        )
    }

    @Test
    fun staticInstancingPolicyAllowsNonSelfJellyDolledAvatarsAndProtectsSelf() {
        val av = avatarObject(localId = 200L)

        assertFalse(
            "Normal full-detail avatars must remain ineligible for static instancing",
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = av,
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
                isJellyDolledAvatar = false,
                isSelfAvatar = false,
            ),
        )
        assertTrue(
            "Non-self JellyDolled avatars must be eligible for static instancing",
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = av,
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
                isJellyDolledAvatar = true,
                isSelfAvatar = false,
            ),
        )
        assertFalse(
            "Self avatar must never be demoted to static instanced silhouette",
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = av,
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = false,
                isJellyDolledAvatar = true,
                isSelfAvatar = true,
            ),
        )
        assertFalse(
            "Water-hidden JellyDolled avatars must not enter static instancing",
            StaticInstancingPolicy.isEligibleForStaticInstancing(
                o = av,
                hasOwnerAvatar = false,
                hasAttachRoot = false,
                isWaterHidden = true,
                isJellyDolledAvatar = true,
                isSelfAvatar = false,
            ),
        )
        assertEquals(
            SharedGeometryKey.AvatarJellyDollSilhouette,
            resolveStaticGeometryKey(av, meshLod = null),
        )
    }

    @Test
    fun skinningAndMorphsAreSkippedForJellyDolledAvatars() {
        assertFalse(
            "JellyDolled avatars must never allocate SkinningBuffer or bind morph targets",
            StaticInstancingPolicy.shouldAllocateAvatarSkinningAndMorphs(
                isAvatar = true,
                isGpuSkinned = true,
                boneCount = 60,
                isJellyDolled = true,
            ),
        )
        assertTrue(
            "Full-detail GPU-skinned avatars must continue allocating SkinningBuffer",
            StaticInstancingPolicy.shouldAllocateAvatarSkinningAndMorphs(
                isAvatar = true,
                isGpuSkinned = true,
                boneCount = 60,
                isJellyDolled = false,
            ),
        )
    }

    @Test
    fun silhouetteTransformAppliesHeightScaleAndPureYawOrientation() {
        assertEquals(1f, StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(AvatarRig.REST_HEIGHT), 1e-4f)
        assertEquals(2.28f / AvatarRig.REST_HEIGHT, StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(2.28f), 1e-4f)
        assertEquals(1f, StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(Float.NaN), 1e-4f)
        assertEquals(0.6f / AvatarRig.REST_HEIGHT, StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(0.3f), 1e-4f)

        val yawRad = (PI / 3.0).toFloat()
        val pureYaw = Quat(0f, 0f, sin(yawRad * 0.5f), cos(yawRad * 0.5f))
        val resolvedPure = StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(pureYaw)
        assertEquals(0f, resolvedPure.x, 1e-5f)
        assertEquals(0f, resolvedPure.y, 1e-5f)
        assertEquals(pureYaw.z, resolvedPure.z, 1e-4f)
        assertEquals(pureYaw.w, resolvedPure.w, 1e-4f)

        // Pitch/roll must be stripped so the standing silhouette remains upright.
        val tilted = Quat(0.15f, -0.10f, sin(yawRad * 0.5f), cos(yawRad * 0.5f))
        val upright = StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(tilted)
        assertEquals(0f, upright.x, 1e-5f)
        assertEquals(0f, upright.y, 1e-5f)
    }

    @Test
    fun thirtyJellyDolledAvatarsBatchIntoSingleDrawCallWithPerInstanceColorsAndCleanTransitions() {
        data class FakeJellyCandidate(
            val obj: SimObject,
            val key: StaticInstanceBatchKey,
            val faceColors: FloatArray,
            val yaw: Quat,
            val hScale: Float,
        )

        val baseKey = StaticInstanceBatchKey(
            geometryKey = SharedGeometryKey.AvatarJellyDollSilhouette,
            materialSignature = 777,
            castShadows = false,
            renderPriority = 4,
        )
        val localHalf = Vec3(0.30f, 0.30f, AvatarRig.REST_HEIGHT * 0.5f)

        val candidates = (1L..30L).map { id ->
            val av = avatarObject(
                localId = id,
                fullId = UUID(0x1000L + id, 0x2000L + id * 31L),
                pos = Vec3(128f + (id % 6) * 2f, 128f + (id / 6) * 2f, 25f),
                rot = Quat(0f, 0f, sin((id * 0.2f) * 0.5f), cos((id * 0.2f) * 0.5f)),
                scale = Vec3(0.45f, 0.60f, 1.60f + (id % 5) * 0.12f),
            )
            val hScale = StaticInstancingPolicy.resolveJellyDollSilhouetteHeightScale(av.scale.z)
            val rgba = AvatarComplexity.jellyDollColor(av.fullId!!)
            val key = StaticInstancingPolicy.withSpatialCell(
                key = baseKey,
                pos = av.position,
                scale = Vec3(hScale, hScale, hScale),
                localHalfExtents = localHalf,
            )
            FakeJellyCandidate(
                obj = av,
                key = key,
                faceColors = floatArrayOf(rgba[0], rgba[1], rgba[2], 1f),
                yaw = StaticInstancingPolicy.resolveJellyDollSilhouetteYaw(av.rotation),
                hScale = hScale,
            )
        }

        val (batches, singletons) = StaticInstancingPolicy.partitionBatches(
            candidates = candidates.map { it.key to it },
            localIdOf = { it.obj.localId },
        )
        assertEquals("All 30 JellyDolled avatars must batch into 1 instanced draw call", 1, batches.size)
        assertTrue("No JellyDolled avatars should fall back to singletons", singletons.isEmpty())
        assertEquals(30, batches[0].second.size)

        val pool = StickyStaticInstancePool<FakeJellyCandidate, String, String, Int>()
        var nextHandle = 1
        val destroyedHandles = ArrayList<Int>()
        var uploadedColorsCount = 0

        fun sync(groups: List<Pair<StaticInstanceBatchKey, List<FakeJellyCandidate>>>) {
            val _ = pool.syncBatches(
                groups = groups,
                localIdOf = { it.obj.localId },
                batchKeyOf = { it.key },
                facesOf = { listOf("silhouette_face_0") },
                materialsOf = { listOf("prim_lit_canonical") },
                meshLodOf = { null },
                referencedTexturesOf = { emptySet() },
                hasPreviewMipOf = { false },
                localHalfExtentsOf = { localHalf },
                posXOf = { it.obj.position.x },
                posYOf = { it.obj.position.y },
                posZOf = { it.obj.position.z },
                rotXOf = { it.yaw.x },
                rotYOf = { it.yaw.y },
                rotZOf = { it.yaw.z },
                rotWOf = { it.yaw.w },
                scaleXOf = { it.hScale },
                scaleYOf = { it.hScale },
                scaleZOf = { it.hScale },
                faceColorsOf = { it.faceColors },
                buildBatch = { key, _, memberIds, transforms, memberTransformInputs, memberBoundRadii, _, referencedTextures, hasPreviewMip, activeCount ->
                    StickyStaticInstanceBatch(
                        key = key,
                        handle = nextHandle++,
                        faces = listOf("silhouette_face_0"),
                        materialInstances = listOf("prim_lit_canonical"),
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = memberTransformInputs,
                        memberBoundRadii = memberBoundRadii,
                        meshLod = null,
                        referencedTextures = referencedTextures,
                        hasPreviewMip = hasPreviewMip,
                        localHalfExtents = localHalf,
                        activeCount = activeCount,
                    )
                },
                rebuildCompactedBatch = { old, memberIds, transforms, memberTransformInputs, memberBoundRadii, _, activeCount ->
                    StickyStaticInstanceBatch(
                        key = old.key,
                        handle = nextHandle++,
                        faces = old.faces,
                        materialInstances = old.materialInstances,
                        memberIds = memberIds,
                        transforms = transforms,
                        memberTransformInputs = memberTransformInputs,
                        memberBoundRadii = memberBoundRadii,
                        meshLod = old.meshLod,
                        referencedTextures = HashSet(old.referencedTextures),
                        hasPreviewMip = old.hasPreviewMip,
                        localHalfExtents = old.localHalfExtents,
                        activeCount = activeCount,
                    )
                },
                destroyBatch = { batch ->
                    destroyedHandles += batch.handle
                },
                onUploadTransforms = {},
                onUploadColors = { uploadedColorsCount++ },
                onUpdateBounds = { _, _ -> },
            )
        }

        sync(batches)
        assertEquals(30, pool.totalInstanceCount)
        assertEquals(1, uploadedColorsCount)

        // Verify per-instance colors match AvatarComplexity.jellyDollColor for distinct avatars.
        val batch = pool.memberToBatch[1L]!!
        val slot1 = pool.memberToIndex[1L]!!
        val slot2 = pool.memberToIndex[2L]!!
        val expectedColor1 = AvatarComplexity.jellyDollColor(candidates[0].obj.fullId!!)
        val expectedColor2 = AvatarComplexity.jellyDollColor(candidates[1].obj.fullId!!)
        assertEquals(expectedColor1[0], batch.instanceColors[slot1 * 4], 1e-5f)
        assertEquals(expectedColor1[1], batch.instanceColors[slot1 * 4 + 1], 1e-5f)
        assertEquals(expectedColor1[2], batch.instanceColors[slot1 * 4 + 2], 1e-5f)
        assertEquals(expectedColor2[0], batch.instanceColors[slot2 * 4], 1e-5f)
        assertEquals(expectedColor2[1], batch.instanceColors[slot2 * 4 + 1], 1e-5f)
        assertEquals(expectedColor2[2], batch.instanceColors[slot2 * 4 + 2], 1e-5f)

        // Promote avatar #1 back to full detail: it must be cleanly removed from the static pool.
        val remaining = candidates.drop(1)
        val (remainingBatches, _) = StaticInstancingPolicy.partitionBatches(
            candidates = remaining.map { it.key to it },
            localIdOf = { it.obj.localId },
        )
        sync(remainingBatches)
        assertFalse("Promoted avatar must not remain in static pool", pool.hasMember(1L))
        assertEquals(29, pool.totalInstanceCount)

        // Promote all remaining avatars: batch must be destroyed with zero orphan instances.
        sync(emptyList())
        assertEquals(0, pool.totalInstanceCount)
        assertEquals("Single batch handle must be destroyed when all JellyDolls leave", 1, destroyedHandles.size)
    }

    @Test
    fun glesDrawListPlannerAllowsUnskinnedSinglePrimitiveJellyDollSilhouettes() {
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val jellyItem = GlesDrawItem(
            localId = 42L,
            mesh = "jelly_silhouette",
            modelMatrix = identity,
            textureGlId = 1,
            colorR = 0.6f,
            colorG = 0.7f,
            colorB = 0.8f,
            colorA = 1f,
            isTransparent = false,
            isRigged = false,
            boneMatrices = null,
            boneCount = 0,
            isSilhouette = false,
        )
        val riggedItem = jellyItem.copy(localId = 43L, isRigged = true, boneMatrices = FloatArray(16), boneCount = 1)
        val loadingSilhouetteItem = jellyItem.copy(localId = 44L, isSilhouette = true)

        assertTrue(
            "Unskinned single-primitive JellyDoll silhouette must be eligible for GLES static instancing",
            GlesDrawListPlanner.isEligibleForStaticInstancing(jellyItem),
        )
        assertFalse("Rigged avatar body must remain ineligible", GlesDrawListPlanner.isEligibleForStaticInstancing(riggedItem))
        assertFalse("Loading reveal silhouette must remain ineligible", GlesDrawListPlanner.isEligibleForStaticInstancing(loadingSilhouetteItem))
    }

    @Test
    fun glesDrawListPlannerBatchesMultiAvatarJellyDollCrowdsWithDistinctUuidColors() {
        val avatarCount = 70
        val avatarItems = (1L..avatarCount.toLong()).map { localId ->
            val uuid = UUID(localId * 0x9E3779B97F4A7C15UL.toLong(), localId)
            val tint = AvatarComplexity.jellyDollColor(uuid)
            val model = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                localId.toFloat(), 0f, 0f, 1f,
            )
            GlesDrawItem(
                localId = localId,
                mesh = "jelly_silhouette",
                modelMatrix = model,
                textureGlId = 1,
                colorR = tint[0],
                colorG = tint[1],
                colorB = tint[2],
                colorA = 1f,
                isTransparent = false,
                isRigged = false,
                boneMatrices = null,
                boneCount = 0,
                distSq = 25f, // all in the same depth bucket
                isSilhouette = false,
            )
        }

        // Verify distinct per-avatar tints exist across the crowd.
        val distinctColors = avatarItems.map { Triple(it.colorR, it.colorG, it.colorB) }.toSet()
        assertTrue("Expected distinct per-avatar JellyDoll colors", distinctColors.size > 60)

        // planOpaqueInstanceBatches groups up to 64 distinct-color JellyDolls into one instanced batch.
        val plannedBatches = GlesDrawListPlanner.planOpaqueInstanceBatches(avatarItems)
        assertEquals(listOf(64, 6), plannedBatches.map { it.instanceCount })
        assertTrue("All multi-avatar JellyDoll batches must be instanced", plannedBatches.all { it.isInstanced })
        assertTrue(plannedBatches.all { it.programId == GlesShaderProgramId.PRIM_LIT })

        // planOpaqueInstanceBatchesInto (used by offscreen reflection/mirror/probe passes) matches.
        val scratch = GlesOpaqueBatchScratch<String>()
        val scratchBatches = GlesDrawListPlanner.planOpaqueInstanceBatchesInto(avatarItems, scratch)
        assertEquals(listOf(64, 6), scratchBatches.map { it.instanceCount })
        assertTrue(scratchBatches.all { it.isInstanced })

        // Pack both the full 64-avatar batch and the 6-avatar remainder into InstanceUniforms
        // and verify every avatar's exact AvatarComplexity.jellyDollColor RGB tint is preserved.
        val uboFloats = FloatArray(GlesShaderCatalog.INSTANCE_UBO_FLOATS)
        val colorOffset = GlesShaderCatalog.INSTANCE_COLORS_OFFSET_FLOATS

        val packedFirst = GlesUniformBuffers.packInstanceData(
            items = plannedBatches[0].items,
            out = uboFloats,
        )
        assertEquals(64, packedFirst)
        assertEquals(
            GlesShaderCatalog.INSTANCE_UBO_BYTES,
            GlesUniformBuffers.computeInstanceUploadByteCount(packedFirst),
        )
        for (i in 0 until 64) {
            val expected = plannedBatches[0].items[i]
            assertEquals(expected.localId.toFloat(), uboFloats[i * 16 + 12], 0f)
            assertEquals(expected.colorR, uboFloats[colorOffset + i * 4], 0f)
            assertEquals(expected.colorG, uboFloats[colorOffset + i * 4 + 1], 0f)
            assertEquals(expected.colorB, uboFloats[colorOffset + i * 4 + 2], 0f)
            assertEquals(expected.colorA, uboFloats[colorOffset + i * 4 + 3], 0f)
        }

        val packedSecond = GlesUniformBuffers.packInstanceData(
            items = plannedBatches[1].items,
            out = uboFloats,
        )
        assertEquals(6, packedSecond)
        assertEquals(
            (colorOffset + 6 * 4) * 4,
            GlesUniformBuffers.computeInstanceUploadByteCount(packedSecond),
        )
        for (i in 0 until 6) {
            val expected = plannedBatches[1].items[i]
            assertEquals(expected.localId.toFloat(), uboFloats[i * 16 + 12], 0f)
            assertEquals(expected.colorR, uboFloats[colorOffset + i * 4], 0f)
            assertEquals(expected.colorG, uboFloats[colorOffset + i * 4 + 1], 0f)
            assertEquals(expected.colorB, uboFloats[colorOffset + i * 4 + 2], 0f)
            assertEquals(expected.colorA, uboFloats[colorOffset + i * 4 + 3], 0f)
        }
    }
}
