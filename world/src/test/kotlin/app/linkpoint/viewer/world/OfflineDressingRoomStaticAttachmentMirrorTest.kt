package app.linkpoint.viewer.world

import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.SnapshotAttachment
import app.linkpoint.viewer.data.SnapshotVec3
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OfflineDressingRoomStaticAttachmentMirrorTest {

    private fun sampleMeshFace(faceIndex: Int = 0): MeshFace = MeshFace(
        faceIndex = faceIndex,
        positions = floatArrayOf(
            0.1f, 0.2f, 0.3f,
            0.4f, -0.1f, 0.2f,
            -0.2f, 0.5f, -0.4f,
        ),
        normals = floatArrayOf(
            0.6f, 0.8f, 0f,
            0f, 0.6f, 0.8f,
            0.8f, 0f, -0.6f,
        ),
        uvs = floatArrayOf(
            0.1f,
            0.2f,
            0.7f,
            0.3f,
            0.4f,
            0.9f,
        ),
        indices = intArrayOf(0, 1, 2),
    )

    private fun emptyLoadedAssets(
        meshes: Map<UUID, LlMesh.Decoded> = emptyMap(),
        sculpts: Map<UUID, J2kImage> = emptyMap(),
    ): OfflineDecodedOutfitAssets = OfflineDecodedOutfitAssets(
        audit = DressingRoomAssetAudit(),
        meshes = meshes,
        materials = emptyMap(),
        textures = emptyMap(),
        sculpts = sculpts,
    )

    @Test
    fun negativeScaleStaticMeshMirrorsOddAndEvenAxisCountsWithoutMutatingCachedFaces() {
        val meshId = UUID.randomUUID()
        val cachedFace = sampleMeshFace()
        val originalPositions = cachedFace.positions.copyOf()
        val originalNormals = cachedFace.normals.copyOf()
        val originalIndices = cachedFace.indices.copyOf()
        val decoded = LlMesh.Decoded(lod = "high_lod", faces = listOf(cachedFace), hasSkin = false)
        val loaded = emptyLoadedAssets(meshes = mapOf(meshId to decoded))

        // 1. Odd axis count (1 negative axis: X) negates X positions/normals and flips triangle winding.
        val oddSingleObj = SimObject(
            localId = 10L,
            pcode = PCode.PRIM,
            scale = Vec3(-0.5f, 0.4f, 0.3f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        val oddSingleFaces = resolveOfflineStaticAttachmentFaces(obj = oddSingleObj, loaded = loaded)
        assertEquals(1, oddSingleFaces.size)
        val oddSingle = oddSingleFaces.single()
        assertNotSame(cachedFace, oddSingle)
        assertArrayEquals(
            floatArrayOf(
                -0.1f, 0.2f, 0.3f,
                -0.4f, -0.1f, 0.2f,
                0.2f, 0.5f, -0.4f,
            ),
            oddSingle.positions,
            1e-6f,
        )
        assertArrayEquals(
            floatArrayOf(
                -0.6f, 0.8f, 0f,
                0f, 0.6f, 0.8f,
                -0.8f, 0f, -0.6f,
            ),
            oddSingle.normals,
            1e-6f,
        )
        assertArrayEquals(intArrayOf(0, 2, 1), oddSingle.indices)

        // 2. Even axis count (2 negative axes: X & Y) negates X/Y and preserves triangle winding.
        val evenObj = SimObject(
            localId = 11L,
            pcode = PCode.PRIM,
            scale = Vec3(-0.5f, -0.4f, 0.3f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        val evenFaces = resolveOfflineStaticAttachmentFaces(obj = evenObj, loaded = loaded)
        val even = evenFaces.single()
        assertArrayEquals(
            floatArrayOf(
                -0.1f, -0.2f, 0.3f,
                -0.4f, 0.1f, 0.2f,
                0.2f, -0.5f, -0.4f,
            ),
            even.positions,
            1e-6f,
        )
        assertArrayEquals(
            floatArrayOf(
                -0.6f, -0.8f, 0f,
                0f, -0.6f, 0.8f,
                -0.8f, 0f, -0.6f,
            ),
            even.normals,
            1e-6f,
        )
        assertArrayEquals(intArrayOf(0, 1, 2), even.indices)

        // 3. Odd axis count (3 negative axes: X, Y, Z) negates all axes and flips winding.
        val oddAllObj = SimObject(
            localId = 12L,
            pcode = PCode.PRIM,
            scale = Vec3(-0.5f, -0.4f, -0.3f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        val oddAllFaces = resolveOfflineStaticAttachmentFaces(obj = oddAllObj, loaded = loaded)
        val oddAll = oddAllFaces.single()
        assertArrayEquals(
            floatArrayOf(
                -0.1f, -0.2f, -0.3f,
                -0.4f, 0.1f, -0.2f,
                0.2f, -0.5f, 0.4f,
            ),
            oddAll.positions,
            1e-6f,
        )
        assertArrayEquals(
            floatArrayOf(
                -0.6f, -0.8f, 0f,
                0f, -0.6f, -0.8f,
                -0.8f, 0f, 0.6f,
            ),
            oddAll.normals,
            1e-6f,
        )
        assertArrayEquals(intArrayOf(0, 2, 1), oddAll.indices)

        // Cached LlMesh.Decoded face arrays must stay completely unmutated.
        assertArrayEquals(originalPositions, cachedFace.positions, 0f)
        assertArrayEquals(originalNormals, cachedFace.normals, 0f)
        assertArrayEquals(originalIndices, cachedFace.indices)
    }

    @Test
    fun positiveScaleNonPlanarStaticMeshPreservesZeroAllocationPassthrough() {
        val meshId = UUID.randomUUID()
        val cachedFace = sampleMeshFace()
        val decoded = LlMesh.Decoded(lod = "high_lod", faces = listOf(cachedFace), hasSkin = false)
        val loaded = emptyLoadedAssets(meshes = mapOf(meshId to decoded))
        val obj = SimObject(
            localId = 20L,
            pcode = PCode.PRIM,
            scale = Vec3(0.5f, 0.4f, 0.3f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )

        val result = resolveOfflineStaticAttachmentFaces(obj = obj, loaded = loaded)
        assertSame(decoded.faces, result)
        assertSame(cachedFace, result.single())
    }

    @Test
    fun missingStaticMeshWithNegativeScaleReturnsEmptyList() {
        val obj = SimObject(
            localId = 25L,
            pcode = PCode.PRIM,
            scale = Vec3(-0.5f, 0.5f, -0.5f),
            sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 5),
        )

        val result = resolveOfflineStaticAttachmentFaces(obj = obj, loaded = emptyLoadedAssets())
        assertTrue(result.isEmpty())
    }

    @Test
    fun negativeScaleStaticSculptAndPrimAttachmentsMirrorGeometry() {
        val sculptId = UUID.randomUUID()
        val sculptImage = J2kImage(
            width = 4,
            height = 4,
            components = 3,
            data = ByteArray(4 * 4 * 3) { i -> ((i * 29 + 13) and 0xFF).toByte() },
        )
        val loaded = emptyLoadedAssets(sculpts = mapOf(sculptId to sculptImage))
        val scale = Vec3(-0.6f, 0.5f, 0.4f)
        val expectedMask = Geometry.mirrorMask(scale.x, scale.y, scale.z)

        val sculptObj = SimObject(
            localId = 30L,
            pcode = PCode.PRIM,
            scale = scale,
            sculpt = SculptInfo(assetId = sculptId, type = 1),
        )
        val actualSculpt = resolveOfflineStaticAttachmentFaces(
            obj = sculptObj,
            loaded = loaded,
            sculptGridSize = 8,
        ).single()
        val expectedSculpt = Geometry.mirrorFace(
            Sculpt.build(sculptImage, sculptObj.sculpt!!.type, maxGrid = 8),
            expectedMask,
        )
        assertArrayEquals(expectedSculpt.positions, actualSculpt.positions, 1e-6f)
        assertArrayEquals(expectedSculpt.normals, actualSculpt.normals, 1e-6f)
        assertArrayEquals(expectedSculpt.indices, actualSculpt.indices)

        val primObj = SimObject(
            localId = 31L,
            pcode = PCode.PRIM,
            scale = Vec3(0.5f, -0.7f, 0.3f),
        )
        val primMask = Geometry.mirrorMask(primObj.scale.x, primObj.scale.y, primObj.scale.z)
        val actualPrimFaces = resolveOfflineStaticAttachmentFaces(obj = primObj, loaded = loaded)
        val expectedPrimFaces = PrimVolume.build(primObj.params).faces.map { Geometry.mirrorFace(it, primMask) }
        assertEquals(expectedPrimFaces.size, actualPrimFaces.size)
        for (i in expectedPrimFaces.indices) {
            assertArrayEquals(expectedPrimFaces[i].positions, actualPrimFaces[i].positions, 1e-6f)
            assertArrayEquals(expectedPrimFaces[i].normals, actualPrimFaces[i].normals, 1e-6f)
            assertArrayEquals(expectedPrimFaces[i].indices, actualPrimFaces[i].indices)
        }

        // Missing sculpt map falls back to PrimVolume.build and still mirrors negative scale.
        val missingSculptObj = SimObject(
            localId = 32L,
            pcode = PCode.PRIM,
            scale = Vec3(-0.5f, -0.7f, 0.3f),
            sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 1),
        )
        val missingSculptMask = Geometry.mirrorMask(missingSculptObj.scale.x, missingSculptObj.scale.y, missingSculptObj.scale.z)
        val actualFallbackFaces = resolveOfflineStaticAttachmentFaces(obj = missingSculptObj, loaded = loaded)
        val expectedFallbackFaces = PrimVolume.build(missingSculptObj.params).faces.map { Geometry.mirrorFace(it, missingSculptMask) }
        assertEquals(expectedFallbackFaces.size, actualFallbackFaces.size)
        for (i in expectedFallbackFaces.indices) {
            assertArrayEquals(expectedFallbackFaces[i].positions, actualFallbackFaces[i].positions, 1e-6f)
            assertArrayEquals(expectedFallbackFaces[i].normals, actualFallbackFaces[i].normals, 1e-6f)
            assertArrayEquals(expectedFallbackFaces[i].indices, actualFallbackFaces[i].indices)
        }
    }

    @Test
    fun planarUvProjectionAppliesAfterMirroringForStaticAttachments() {
        val meshId = UUID.randomUUID()
        val planarFace = sampleMeshFace(faceIndex = 0)
        val defaultFace = sampleMeshFace(faceIndex = 1)
        val decoded = LlMesh.Decoded(lod = "high_lod", faces = listOf(planarFace, defaultFace), hasSkin = false)
        val loaded = emptyLoadedAssets(meshes = mapOf(meshId to decoded))

        val defaultApp = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            texGen = FaceAppearance.TEX_GEN_DEFAULT,
        )
        val planarApp = defaultApp.copy(texGen = FaceAppearance.TEX_GEN_PLANAR)
        val textures = TextureEntry(default = defaultApp, faces = mapOf(0 to planarApp))
        val scale = Vec3(-2f, 1.5f, 3f)
        val obj = SimObject(
            localId = 40L,
            pcode = PCode.PRIM,
            scale = scale,
            sculpt = SculptInfo(assetId = meshId, type = 5),
            textures = textures,
        )

        val actual = resolveOfflineStaticAttachmentFaces(obj = obj, loaded = loaded)
        val mask = Geometry.mirrorMask(scale.x, scale.y, scale.z)
        val expected = PlanarUvProjector.applyIfNeeded(
            decoded.faces.map { Geometry.mirrorFace(it, mask) },
            scale,
            textures,
        )
        assertEquals(2, actual.size)
        assertArrayEquals(expected[0].positions, actual[0].positions, 1e-6f)
        assertArrayEquals(expected[0].normals, actual[0].normals, 1e-6f)
        assertArrayEquals(expected[0].uvs, actual[0].uvs, 1e-6f)
        assertArrayEquals(expected[0].indices, actual[0].indices)
        // Non-planar face keeps original UVs even after mirroring.
        assertArrayEquals(defaultFace.uvs, actual[1].uvs, 0f)
        // Planar face UVs must differ from the unprojected input UVs.
        assertFalse(planarFace.uvs.contentEquals(actual[0].uvs))
    }

    @Test
    fun nullTransformFallbackNormalizesStaticAttachmentScaleToPositiveMagnitudes() {
        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 500L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2, // Skull
                    position = SnapshotVec3(0.05f, -0.02f, 0.1f),
                    scale = SnapshotVec3(-0.25f, 0.35f, -0.45f),
                    isAnimesh = false,
                ),
                SnapshotAttachment(
                    localId = 501L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1, // Chest
                    position = SnapshotVec3(0.1f, 0.2f, 0.3f),
                    scale = SnapshotVec3(-0.5f, -0.5f, -0.5f),
                    isAnimesh = false,
                ),
                SnapshotAttachment(
                    localId = 502L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 4, // Right Shoulder
                    position = SnapshotVec3(0.04f, -0.03f, 0.08f),
                    scale = SnapshotVec3(-0.4f, 0.5f, 0.75f),
                    isAnimesh = true,
                ),
            ),
        )
        val scene = SceneStore()
        val hydrated = snapshot.hydrateIntoScene(scene)
        val avatarObj = scene.get(hydrated.avatarLocalId)!!
        val staticObj = scene.get(hydrated.attachmentLocalIds[0])!!
        val riggedClothingObj = scene.get(hydrated.attachmentLocalIds[1])!!
        val riggedAnimeshObj = scene.get(hydrated.attachmentLocalIds[2])!!

        val nullTransform: (
            SimObject,
            Vec3,
            Quat,
            SimObject,
            SimObject,
            SceneStore,
            Boolean,
            Boolean,
        ) -> Triple<Vec3, Quat, Vec3>? = { _, _, _, _, _, _, _, _ -> null }

        val staticFallback = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = staticObj,
            scene = scene,
            isRigged = false,
            avatarFallbackScaleZ = 1.8f,
            attachmentTransform = nullTransform,
        )
        assertFalse(staticFallback.isRiggedAnimesh)
        assertEquals(staticObj.position, staticFallback.position)
        assertEquals(staticObj.rotation, staticFallback.rotation)
        assertEquals(Vec3(0.25f, 0.35f, 0.45f), staticFallback.scale)

        val riggedClothingFallback = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = riggedClothingObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = 1.8f,
            attachmentTransform = nullTransform,
        )
        assertFalse(riggedClothingFallback.isRiggedAnimesh)
        assertEquals(Vec3.ZERO, riggedClothingFallback.position)
        assertEquals(Quat.IDENTITY, riggedClothingFallback.rotation)
        assertEquals(Vec3(1f, 1f, 1f), riggedClothingFallback.scale)

        val riggedAnimeshFallback = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = riggedAnimeshObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = 1.8f,
            attachmentTransform = nullTransform,
        )
        assertTrue(riggedAnimeshFallback.isRiggedAnimesh)
        assertEquals(riggedAnimeshObj.position, riggedAnimeshFallback.position)
        assertEquals(riggedAnimeshObj.rotation, riggedAnimeshFallback.rotation)
        assertEquals(Vec3(1f, 1f, 1f), riggedAnimeshFallback.scale)
    }

    @Test
    fun uploadOfflineStaticAttachmentFacesConsolidatesMultiFaceAttachmentsAndRefCountsRelease() {
        val face0 = sampleMeshFace(faceIndex = 0)
        val face1 = sampleMeshFace(faceIndex = 1)
        val emptyFace = MeshFace(
            faceIndex = 2,
            positions = FloatArray(0),
            normals = FloatArray(0),
            uvs = FloatArray(0),
            indices = IntArray(0),
        )
        var consolidatedCalls = 0
        var uploadedCount = 0
        val result = uploadOfflineStaticAttachmentFaces(
            faces = listOf(face0, emptyFace, face1),
            uploadConsolidated = { validFaces ->
                consolidatedCalls++
                uploadedCount = validFaces.size
                val plan = Geometry.computeConsolidatedLayout(
                    vertexCounts = IntArray(validFaces.size) { validFaces[it].vertexCount },
                    indexCounts = IntArray(validFaces.size) { validFaces[it].indices.size },
                )
                List(validFaces.size) { idx ->
                    validFaces[idx].faceIndex to plan.faceIndexOffsets[idx]
                }
            },
        )
        assertEquals(1, consolidatedCalls)
        assertEquals(2, uploadedCount)
        assertEquals(listOf(0 to 0, 1 to 3), result)

        var destroyCalls = 0
        val sharedHandle = SharedGpuBufferHandle(initialRefCount = 2) { destroyCalls++ }
        // Simulates skipping one hidden face and later clearing the visible face on scene teardown.
        assertFalse(sharedHandle.release())
        assertEquals(0, destroyCalls)
        assertTrue(sharedHandle.release())
        assertEquals(1, destroyCalls)
        assertTrue(sharedHandle.isDestroyed)
    }
}
