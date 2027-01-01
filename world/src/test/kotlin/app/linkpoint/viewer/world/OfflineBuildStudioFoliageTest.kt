package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.UUID

class OfflineBuildStudioFoliageTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    private fun computeBounds(faces: List<MeshFace>): Pair<Vec3, Vec3> {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (face in faces) {
            var i = 0
            while (i + 2 < face.positions.size) {
                val x = face.positions[i]
                val y = face.positions[i + 1]
                val z = face.positions[i + 2]
                if (x < minX) minX = x
                if (y < minY) minY = y
                if (z < minZ) minZ = z
                if (x > maxX) maxX = x
                if (y > maxY) maxY = y
                if (z > maxZ) maxZ = z
                i += 3
            }
        }
        return Vec3(minX, minY, minZ) to Vec3(maxX, maxY, maxZ)
    }

    @Test
    fun `buildOfflineStudioUnprojectedPrimFaces builds foliage meshes for TREE, NEW_TREE, and GRASS`() {
        val pine = SimObject(
            localId = 10L,
            pcode = PCode.TREE,
            treeSpecies = 0,
            scale = Vec3(4f, 4f, 8f),
        )
        val oak = SimObject(
            localId = 11L,
            pcode = PCode.NEW_TREE,
            treeSpecies = 1,
            scale = Vec3(5f, 5f, 9f),
        )
        val grass = SimObject(
            localId = 12L,
            pcode = PCode.GRASS,
            treeSpecies = 2,
            scale = Vec3(10f, 10f, 1.5f),
        )

        val pineFaces = buildOfflineStudioUnprojectedPrimFaces(pine, Quat.IDENTITY)
        val expectedPine = FoliageMeshGenerator.build(pine)
        assertEquals(FoliageMeshGenerator.TREE_FACE_COUNT, pineFaces.size)
        assertEquals(expectedPine.map { it.faceIndex }, pineFaces.map { it.faceIndex })
        assertEquals(expectedPine.map { it.positions.size }, pineFaces.map { it.positions.size })

        val oakFaces = buildOfflineStudioUnprojectedPrimFaces(oak, Quat.IDENTITY)
        val expectedOak = FoliageMeshGenerator.build(oak)
        assertEquals(FoliageMeshGenerator.TREE_FACE_COUNT, oakFaces.size)
        assertEquals(expectedOak.map { it.positions.size }, oakFaces.map { it.positions.size })

        val grassFaces = buildOfflineStudioUnprojectedPrimFaces(grass, Quat.IDENTITY)
        val expectedGrass = FoliageMeshGenerator.build(grass)
        assertEquals(FoliageMeshGenerator.GRASS_FACE_COUNT, grassFaces.size)
        assertEquals(expectedGrass.map { it.faceIndex }, grassFaces.map { it.faceIndex })
        assertEquals(expectedGrass.map { it.positions.size }, grassFaces.map { it.positions.size })
    }

    @Test
    fun `offline foliage render geometry aligns with SharedWorldPickingSupport raycast geometry`() {
        val scene = SceneStore()
        val tree = SimObject(
            localId = 20L,
            pcode = PCode.TREE,
            treeSpecies = 3,
            position = Vec3(10f, 10f, 2f),
            scale = Vec3(4f, 4f, 7f),
        )
        val grass = SimObject(
            localId = 21L,
            pcode = PCode.GRASS,
            treeSpecies = 1,
            position = Vec3(14f, 10f, 0.75f),
            scale = Vec3(10f, 10f, 1.5f),
        )
        scene.putForTest(tree)
        scene.putForTest(grass)

        val picking = SharedWorldPickingSupport(
            scene = scene,
            sharedPool = SharedRenderResourcePool(),
            peekMesh = { _, _ -> null },
            requestMesh = {},
            requestMeshForLod = { _, _ -> },
            peekSculpt = { null },
            requestSculpt = { false },
            avatarPoseProvider = { null },
            animeshPoseProvider = { null },
            lodFactorProvider = { 4.0f },
        )

        for (obj in listOf(tree, grass)) {
            val renderFaces = buildOfflineStudioUnprojectedPrimFaces(obj, Quat.IDENTITY)
            val pickFaces = picking.cpuFacesForPick(obj, distance = 2.0f)!!
            assertEquals(renderFaces.map { it.faceIndex }, pickFaces.map { it.faceIndex })
            val (renderMin, renderMax) = computeBounds(renderFaces)
            val (pickMin, pickMax) = computeBounds(pickFaces)
            assertEquals(renderMin.x, pickMin.x, 1e-4f)
            assertEquals(renderMin.y, pickMin.y, 1e-4f)
            assertEquals(renderMin.z, pickMin.z, 1e-4f)
            assertEquals(renderMax.x, pickMax.x, 1e-4f)
            assertEquals(renderMax.y, pickMax.y, 1e-4f)
            assertEquals(renderMax.z, pickMax.z, 1e-4f)
        }
    }

    @Test
    fun `resolveOfflineStudioFaceAppearance uses foliage species colors and honors explicit textures`() {
        val oak = SimObject(
            localId = 30L,
            pcode = PCode.TREE,
            treeSpecies = 1,
            scale = Vec3(4f, 4f, 7f),
        )
        val oakSpec = FoliageMeshGenerator.treeSpecies(1)
        val trunkApp = resolveOfflineStudioFaceAppearance(oak, FoliageMeshGenerator.FACE_TRUNK)
        val canopyApp = resolveOfflineStudioFaceAppearance(oak, FoliageMeshGenerator.FACE_FOLIAGE)
        assertArrayEquals(oakSpec.trunkColor, trunkApp.color, 1e-5f)
        assertArrayEquals(oakSpec.foliageColor, canopyApp.color, 1e-5f)

        val grass = SimObject(
            localId = 31L,
            pcode = PCode.GRASS,
            treeSpecies = 4,
            scale = Vec3(10f, 10f, 1.5f),
        )
        val grassSpec = FoliageMeshGenerator.grassSpecies(4)
        val grassApp = resolveOfflineStudioFaceAppearance(grass, FoliageMeshGenerator.FACE_GRASS)
        assertArrayEquals(grassSpec.grassColor, grassApp.color, 1e-5f)

        val customTexId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val customTree = oak.copy(
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = customTexId,
                    color = floatArrayOf(0.8f, 0.9f, 0.7f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        )
        val customApp = resolveOfflineStudioFaceAppearance(customTree, FoliageMeshGenerator.FACE_FOLIAGE)
        assertEquals(customTexId, customApp.textureId)
    }

    @Test
    fun `resolveBuildStudioFaceDecision applies FOLIAGE_ALPHA_CUTOFF masking to foliage cards and grass`() {
        val oak = SimObject(localId = 40L, pcode = PCode.TREE, treeSpecies = 1)
        val trunkDecision = resolveBuildStudioFaceDecision(
            faceApp = resolveOfflineStudioFaceAppearance(oak, FoliageMeshGenerator.FACE_TRUNK),
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = true,
            isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(oak.pcode, FoliageMeshGenerator.FACE_TRUNK),
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, trunkDecision.shader)

        val canopyDecision = resolveBuildStudioFaceDecision(
            faceApp = resolveOfflineStudioFaceAppearance(oak, FoliageMeshGenerator.FACE_FOLIAGE),
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = true,
            isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(oak.pcode, FoliageMeshGenerator.FACE_FOLIAGE),
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, canopyDecision.shader)
        assertEquals(FoliageMeshGenerator.FOLIAGE_ALPHA_CUTOFF, canopyDecision.resolvedAlpha.alphaCutoff, 1e-5f)

        val grass = SimObject(localId = 41L, pcode = PCode.GRASS, treeSpecies = 0)
        val grassDecision = resolveBuildStudioFaceDecision(
            faceApp = resolveOfflineStudioFaceAppearance(grass, FoliageMeshGenerator.FACE_GRASS),
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = true,
            isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(grass.pcode, FoliageMeshGenerator.FACE_GRASS),
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, grassDecision.shader)
        assertEquals(FoliageMeshGenerator.FOLIAGE_ALPHA_CUTOFF, grassDecision.resolvedAlpha.alphaCutoff, 1e-5f)

        val explicitOpaqueDecision = resolveBuildStudioFaceDecision(
            faceApp = resolveOfflineStudioFaceAppearance(oak, FoliageMeshGenerator.FACE_FOLIAGE),
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = true,
            pbrAlphaMode = AlphaMode.OPAQUE,
            isFoliageCard = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, explicitOpaqueDecision.shader)
    }

    @Test
    fun `selectBuildStudioPrimsForUpload and resolveBuildStudioStageAnchor include foliage objects`() {
        val scene = SceneStore()
        val tree = SimObject(
            localId = 50L,
            pcode = PCode.TREE,
            treeSpecies = 0,
            position = Vec3(10f, 20f, 4f),
            scale = Vec3(4f, 4f, 8f),
        )
        val grass = SimObject(
            localId = 51L,
            pcode = PCode.GRASS,
            treeSpecies = 2,
            position = Vec3(15f, 20f, 0.75f),
            scale = Vec3(10f, 10f, 1.5f),
        )
        scene.putForTest(tree)
        scene.putForTest(grass)

        val selected = selectBuildStudioPrimsForUpload(
            scene = scene,
            selectedLocalIds = emptySet(),
            cameraTarget = Vec3(10f, 20f, 0f),
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(setOf(50L, 51L), selected.map { it.localId }.toSet())

        val anchor = resolveBuildStudioStageAnchor(
            scene = scene,
            cameraTarget = Vec3.ZERO,
        )
        assertTrue(anchor.hasActivePrims)
        assertTrue(anchor.lightCenter.x >= 10f)
        assertTrue(anchor.lightCenter.y >= 15f)
        assertEquals(0f, anchor.floorOrigin.z, 1e-3f)
    }
}
