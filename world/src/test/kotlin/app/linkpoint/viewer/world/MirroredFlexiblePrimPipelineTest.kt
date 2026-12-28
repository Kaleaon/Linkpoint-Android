package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimGeometryNormalizer
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Ray3
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI

class MirroredFlexiblePrimPipelineTest {

    private fun planarAppearance(): FaceAppearance = FaceAppearance(
        textureId = FaceAppearance.NULL_ID,
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
        texGen = FaceAppearance.TEX_GEN_PLANAR,
    )

    private fun extractColladaMatrixDeterminants(daeXml: String): List<Float> {
        val regex = Regex("""<matrix sid="transform">([^<]+)</matrix>""")
        return regex.findAll(daeXml).map { match ->
            val m = match.groupValues[1].trim().split(Regex("""\s+""")).map { it.toFloat() }
            assertEquals("COLLADA matrix must have 16 floats", 16, m.size)
            val m00 = m[0]
            val m01 = m[1]
            val m02 = m[2]
            val m10 = m[4]
            val m11 = m[5]
            val m12 = m[6]
            val m20 = m[8]
            val m21 = m[9]
            val m22 = m[10]
            m00 * (m11 * m22 - m12 * m21) -
                m01 * (m10 * m22 - m12 * m20) +
                m02 * (m10 * m21 - m11 * m20)
        }.toList()
    }

    @Test
    fun `studio prim sync matches shared normalizer and COLLADA export produces positive-determinant valid mesh for mirrored flexible prim`() {
        val flex = FlexibleParams(
            softness = 2,
            gravity = 1.0f,
            drag = 2.0f,
            wind = 0.8f,
            tension = 0.75f,
            force = Vec3(0.6f, -0.4f, 0.1f),
        )
        val scale = Vec3(-1.8f, 1.2f, -2.4f)
        val worldRot = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (PI / 3.0).toFloat())
        val textures = TextureEntry(default = planarAppearance(), faces = emptyMap())
        val obj = SimObject(
            localId = 501L,
            fullId = UUID(0L, 501L),
            pcode = PCode.PRIM,
            position = Vec3(2f, 3f, 4f),
            rotation = worldRot,
            scale = scale,
            params = PrimParams(),
            textures = textures,
            flexible = flex,
        )

        val studioFaces = buildOfflineStudioPrimFaces(obj = obj, worldRot = worldRot)
        val normalizedFaces = PrimGeometryNormalizer.prepareUnitSpaceFaces(
            faces = PrimVolume.build(obj.params).faces,
            scale = scale,
            textures = textures,
            flexible = flex,
            worldRot = worldRot,
        )
        assertEquals(normalizedFaces.size, studioFaces.size)
        for (i in studioFaces.indices) {
            assertEquals(normalizedFaces[i].positions.size, studioFaces[i].positions.size)
            for (k in studioFaces[i].positions.indices) {
                assertEquals(normalizedFaces[i].positions[k], studioFaces[i].positions[k], 1e-6f)
            }
            assertEquals(normalizedFaces[i].uvs.size, studioFaces[i].uvs.size)
            for (k in studioFaces[i].uvs.indices) {
                assertEquals(normalizedFaces[i].uvs[k], studioFaces[i].uvs[k], 1e-6f)
            }
        }

        val exported = PrimToColladaExporter.exportLinkset(
            objects = listOf(obj),
            options = PrimToColladaExporter.ColladaExportOptions(
                detail = MeshLod.primDetailForTier(3),
                validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
            ),
        )
        val dets = extractColladaMatrixDeterminants(exported.daeBytes.toString(Charsets.UTF_8))
        assertTrue(dets.isNotEmpty())
        assertTrue(dets.all { it > 0f })
        assertTrue(
            exported.summary.warnings.any {
                it.contains("flexible", ignoreCase = true) && it.contains("rest pose", ignoreCase = true)
            },
        )
    }

    @Test
    fun `resolveBuildStudioStageAnchor uses abs scale for negative-scale prims and pads flexible prim bounds`() {
        val negScene = SceneStore()
        val negPrim = SimObject(
            localId = 601L,
            fullId = UUID(0L, 601L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 10f, 5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(-2f, -4f, -3f),
        )
        negScene.putObject(negPrim)

        val negAnchor = resolveBuildStudioStageAnchor(negScene, cameraTarget = Vec3.ZERO)
        assertTrue(negAnchor.hasActivePrims)
        // With position.z = 5 and |scale.z| = 3, bottom Z = 5 - 1.5 = 3.5 (NOT 5.0 from zeroed half-extent).
        assertEquals(3.5f, negAnchor.floorOrigin.z, 1e-4f)

        // Tilted flexible prim (90 deg around Y so local +Z points along +X; world gravity bends tip in -Z).
        val flex = FlexibleParams(
            softness = 3,
            gravity = 4.0f,
            drag = 1.0f,
            wind = 0f,
            tension = 0.5f,
            force = Vec3.ZERO,
        )
        val rigidTilted = SimObject(
            localId = 602L,
            fullId = UUID(0L, 602L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 10f, 5f),
            rotation = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), (PI / 2.0).toFloat()),
            scale = Vec3(1f, 1f, 2f),
            flexible = null,
        )
        val flexTilted = rigidTilted.copy(flexible = flex)

        val rigidScene = SceneStore().apply { putObject(rigidTilted) }
        val flexScene = SceneStore().apply { putObject(flexTilted) }

        val rigidAnchor = resolveBuildStudioStageAnchor(rigidScene, cameraTarget = Vec3.ZERO)
        val flexAnchor = resolveBuildStudioStageAnchor(flexScene, cameraTarget = Vec3.ZERO)
        assertTrue(
            "Flexible drooping prim must lower stage floor Z (${flexAnchor.floorOrigin.z} < ${rigidAnchor.floorOrigin.z})",
            flexAnchor.floorOrigin.z < rigidAnchor.floorOrigin.z - 0.5f,
        )
    }

    @Test
    fun `SharedWorldPickingSupport and WorldPicker hit bent flexible prim and do not double-mirror negative-scale prim`() {
        val scene = SceneStore()
        val flex = FlexibleParams(
            softness = 3,
            gravity = 0f,
            drag = 1f,
            wind = 0f,
            tension = 0.5f,
            force = Vec3(3.0f, 0f, 0f),
        )
        val mirroredFlex = SimObject(
            localId = 701L,
            fullId = UUID(0L, 701L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(-1f, 1f, 2f),
            params = PrimParams(),
            flexible = flex,
        )
        scene.putObject(mirroredFlex)

        val pool = SharedRenderResourcePool()
        val pickingSupport = SharedWorldPickingSupport(
            scene = scene,
            sharedPool = pool,
            lodFactorProvider = { 1f },
            peekMesh = { _, _ -> null },
            requestMesh = {},
            requestSculpt = { false },
            peekSculpt = { null },
        )

        val pickFaces = pickingSupport.cpuFacesForPick(mirroredFlex, distance = 5f)
        assertNotNull(pickFaces)
        val studioUnprojected = buildOfflineStudioUnprojectedPrimFaces(mirroredFlex, Quat.IDENTITY)
        assertEquals(studioUnprojected.size, pickFaces!!.size)
        for (i in studioUnprojected.indices) {
            assertEquals(studioUnprojected[i].positions.size, pickFaces[i].positions.size)
            for (k in studioUnprojected[i].positions.indices) {
                assertEquals(studioUnprojected[i].positions[k], pickFaces[i].positions[k], 1e-5f)
            }
        }

        // Ray hits bent tip at world x = 11.9, z = +0.95.
        val hit = WorldPicker.pick(
            ray = Ray3(origin = Vec3(11.9f, -5f, 0.95f), dir = Vec3(0f, 1f, 0f)),
            scene = scene,
            geometryProvider = pickingSupport::cpuFacesForPick,
            transformProvider = pickingSupport::pickTransformForObject,
        )
        assertNotNull("Picking via SharedWorldPickingSupport must hit bent flexible tip", hit)
        assertEquals(mirroredFlex.localId, hit!!.obj.localId)

        // Ray on the opposite -X side (where double-mirroring would place the bend) must miss.
        val miss = WorldPicker.pick(
            ray = Ray3(origin = Vec3(8.1f, -5f, 0.95f), dir = Vec3(0f, 1f, 0f)),
            scene = scene,
            geometryProvider = pickingSupport::cpuFacesForPick,
            transformProvider = pickingSupport::pickTransformForObject,
        )
        assertNull("Opposite side must miss when mirrored flexible prim bends toward +X", miss)

        // Default WorldPicker geometryProvider (without SharedWorldPickingSupport) must also hit bent tip
        // and miss the opposite side without double-mirroring.
        val defaultHit = WorldPicker.pick(
            ray = Ray3(origin = Vec3(11.9f, -5f, 0.95f), dir = Vec3(0f, 1f, 0f)),
            scene = scene,
        )
        assertNotNull("Default WorldPicker provider must hit bent mirrored flexible tip", defaultHit)
        assertEquals(mirroredFlex.localId, defaultHit!!.obj.localId)
        assertNull(
            "Default WorldPicker provider must miss opposite side",
            WorldPicker.pick(ray = Ray3(origin = Vec3(8.1f, -5f, 0.95f), dir = Vec3(0f, 1f, 0f)), scene = scene),
        )
    }

    @Test
    fun `negative scale COLLADA LOD and physics exports produce positive determinants and valid outward winding for 1, 2, and 3 negative axes`() {
        val cases = listOf(
            "1-neg" to Vec3(-1.5f, 1.0f, 2.0f),
            "2-neg" to Vec3(-1.5f, -0.8f, 2.0f),
            "3-neg" to Vec3(-1.5f, -0.8f, -2.0f),
        )
        for ((label, scale) in cases) {
            val obj = SimObject(
                localId = 801L,
                fullId = UUID(0L, 801L),
                pcode = PCode.PRIM,
                position = Vec3(5f, 6f, 7f),
                rotation = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (PI / 6.0).toFloat()),
                scale = scale,
                params = PrimParams(),
            )
            val pkg = PrimToColladaExporter.exportLinksetLodPackage(
                objects = listOf(obj),
                options = PrimToColladaExporter.ColladaExportOptions(
                    assetName = "NegLod_$label",
                    validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
                ),
            )
            val tiers = listOf(
                "high" to pkg.highLod,
                "medium" to pkg.mediumLod,
                "low" to pkg.lowLod,
                "lowest" to pkg.lowestLod,
                "physics" to pkg.physicsConvex,
            )
            for ((tierName, res) in tiers) {
                val dets = extractColladaMatrixDeterminants(res.daeBytes.toString(Charsets.UTF_8))
                assertTrue("$label/$tierName must emit transform matrix", dets.isNotEmpty())
                assertTrue("$label/$tierName must have positive determinant", dets.all { it > 0f })
                val validation = PrimToColladaExporter.validateCollada(res.daeBytes, assetName = "$label-$tierName")
                assertTrue("$label/$tierName must have positive triangle count", validation.totalTriangles > 0)
            }
        }
    }
}
