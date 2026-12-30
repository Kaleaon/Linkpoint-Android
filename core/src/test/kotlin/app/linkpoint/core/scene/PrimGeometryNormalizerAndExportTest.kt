package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs

class PrimGeometryNormalizerAndExportTest {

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
    fun `negative scale export with 1, 2, or 3 negative axes emits positive determinant matrices and valid outward winding across LODs and physics`() {
        val cases = listOf(
            "1-neg-x" to Vec3(-1.5f, 1.0f, 2.0f),
            "2-neg-xy" to Vec3(-1.5f, -0.8f, 2.0f),
            "3-neg-xyz" to Vec3(-1.5f, -0.8f, -2.0f),
        )

        for ((label, scale) in cases) {
            val obj = SimObject(
                localId = 101L,
                fullId = UUID(0L, 101L),
                pcode = PCode.PRIM,
                position = Vec3(10f, 20f, 30f),
                rotation = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (PI / 6.0).toFloat()),
                scale = scale,
                params = PrimParams(),
            )

            val single = PrimToColladaExporter.exportLinkset(
                objects = listOf(obj),
                options = PrimToColladaExporter.ColladaExportOptions(
                    assetName = "NegScale_$label",
                    validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
                ),
            )
            val singleXml = single.daeBytes.toString(Charsets.UTF_8)
            val singleDets = extractColladaMatrixDeterminants(singleXml)
            assertTrue("$label single export must emit at least one transform matrix", singleDets.isNotEmpty())
            for (det in singleDets) {
                assertTrue("$label single export matrix determinant must be positive, was $det", det > 0f)
            }

            val pkg = PrimToColladaExporter.exportLinksetLodPackage(
                objects = listOf(obj),
                options = PrimToColladaExporter.ColladaExportOptions(
                    assetName = "NegScalePkg_$label",
                    validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
                ),
            )
            val allTiers = listOf(
                "high" to pkg.highLod,
                "medium" to pkg.mediumLod,
                "low" to pkg.lowLod,
                "lowest" to pkg.lowestLod,
                "physics" to pkg.physicsConvex,
            )
            for ((tierName, res) in allTiers) {
                val dets = extractColladaMatrixDeterminants(res.daeBytes.toString(Charsets.UTF_8))
                assertTrue("$label/$tierName must emit transform matrix", dets.isNotEmpty())
                for (det in dets) {
                    assertTrue("$label/$tierName matrix determinant must be positive, was $det", det > 0f)
                }
                val validation = PrimToColladaExporter.validateCollada(res.daeBytes, assetName = "$label-$tierName")
                assertTrue("$label/$tierName must have positive triangle count", validation.totalTriangles > 0)
            }
        }
    }

    @Test
    fun `mirrored prim with planar UV mapping exports UVs matching PrimGeometryNormalizer`() {
        val scale = Vec3(-2.5f, 1.25f, 3.0f)
        val textures = TextureEntry(default = planarAppearance(), faces = emptyMap())
        val params = PrimParams()
        val obj = SimObject(
            localId = 202L,
            fullId = UUID(0L, 202L),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 1f),
            rotation = Quat.IDENTITY,
            scale = scale,
            params = params,
            textures = textures,
        )

        val detail = MeshLod.primDetailForTier(3)
        val expectedFaces = PrimGeometryNormalizer.prepareUnitSpaceFaces(
            faces = PrimVolume.build(params, detail = detail).faces,
            scale = scale,
            textures = textures,
            flexible = null,
            worldRot = Quat.IDENTITY,
        )

        val exported = PrimToColladaExporter.exportLinkset(
            objects = listOf(obj),
            options = PrimToColladaExporter.ColladaExportOptions(
                detail = detail,
                validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
            ),
        )
        val doc = ColladaDomParser.parseDocument(exported.daeBytes, wrapErrors = true)
        val parsedPrims = ColladaDomParser.parseGeometries(doc)
        assertEquals("Exported face count must match expected", expectedFaces.size, parsedPrims.size)

        for (i in expectedFaces.indices) {
            // ColladaDomParser deduplicates (pi, ni, ui) tuples in first-seen triangle-corner
            // order, so mirroring's winding flip reorders the deduplicated vertex table relative
            // to expectedFace. Expand both faces by their triangle indices so every corner's UV
            // and triangle winding are compared directly.
            val expectedFace = expectedFaces[i]
            val parsedPrim = parsedPrims[i]
            val expectedOrder = if (expectedFace.indices.isNotEmpty()) expectedFace.indices else IntArray(expectedFace.vertexCount) { it }
            val actualOrder = if (parsedPrim.indices.isNotEmpty()) parsedPrim.indices else IntArray(parsedPrim.uvs.size / 2) { it }
            assertEquals("Face $i triangle index count must match", expectedOrder.size, actualOrder.size)
            val expectedUv = FloatArray(expectedOrder.size * 2) { k ->
                expectedFace.uvs.getOrElse(expectedOrder[k / 2] * 2 + k % 2) { 0f }
            }
            val actualUv = FloatArray(actualOrder.size * 2) { k ->
                parsedPrim.uvs.getOrElse(actualOrder[k / 2] * 2 + k % 2) { 0f }
            }
            assertEquals("Face $i UV float count must match", expectedUv.size, actualUv.size)
            for (k in expectedUv.indices) {
                assertEquals("Face $i UV[$k] must match mirrored planar projection", expectedUv[k], actualUv[k], 1e-4f)
            }
        }
    }

    @Test
    fun `flexible prim export bakes rest pose matching world rotation and emits bake warning`() {
        val flex = FlexibleParams(
            softness = 3,
            gravity = 1.5f,
            drag = 2.0f,
            wind = 1.2f,
            tension = 0.5f,
            force = Vec3(1.5f, -0.5f, 0.25f),
        )
        val worldRot = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), (PI / 4.0).toFloat())
        val scale = Vec3(-1.2f, 0.8f, 2.5f)
        val params = PrimParams()
        val obj = SimObject(
            localId = 303L,
            fullId = UUID(0L, 303L),
            pcode = PCode.PRIM,
            position = Vec3(5f, 5f, 2f),
            rotation = worldRot,
            scale = scale,
            params = params,
            flexible = flex,
        )

        val detail = MeshLod.primDetailForTier(3)
        val expectedFaces = PrimGeometryNormalizer.prepareUnitSpaceFaces(
            faces = PrimVolume.build(params, detail = detail).faces,
            scale = scale,
            textures = null,
            flexible = flex,
            worldRot = worldRot,
        )

        val exported = PrimToColladaExporter.exportLinkset(
            objects = listOf(obj),
            options = PrimToColladaExporter.ColladaExportOptions(
                detail = detail,
                validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
            ),
        )
        assertTrue(
            "Flexible prim export must include a rest-pose bake warning; got ${exported.summary.warnings}",
            exported.summary.warnings.any { it.contains("flexible", ignoreCase = true) && it.contains("rest pose", ignoreCase = true) },
        )

        val doc = ColladaDomParser.parseDocument(exported.daeBytes, wrapErrors = true)
        val parsedPrims = ColladaDomParser.parseGeometries(doc)
        assertEquals(expectedFaces.size, parsedPrims.size)
        for (i in expectedFaces.indices) {
            val expectedFace = expectedFaces[i]
            val parsedPrim = parsedPrims[i]
            val expectedOrder = if (expectedFace.indices.isNotEmpty()) expectedFace.indices else IntArray(expectedFace.vertexCount) { it }
            val actualOrder = if (parsedPrim.indices.isNotEmpty()) parsedPrim.indices else IntArray(parsedPrim.positions.size / 3) { it }
            assertEquals("Face $i triangle index count must match", expectedOrder.size, actualOrder.size)
            val expPos = FloatArray(expectedOrder.size * 3) { k ->
                expectedFace.positions.getOrElse(expectedOrder[k / 3] * 3 + k % 3) { 0f }
            }
            val actPos = FloatArray(actualOrder.size * 3) { k ->
                parsedPrim.positions.getOrElse(actualOrder[k / 3] * 3 + k % 3) { 0f }
            }
            assertEquals(expPos.size, actPos.size)
            for (k in expPos.indices) {
                assertEquals("Face $i pos[$k] must match rest-pose flexible geometry", expPos[k], actPos[k], 1e-4f)
            }
        }
    }

    @Test
    fun `WorldPicker default provider hits bent flexible prim beyond undeformed OBB and handles mirrored flexible prim without double mirroring`() {
        val flex = FlexibleParams(
            softness = 3,
            gravity = 0f,
            drag = 1f,
            wind = 0f,
            tension = 0.5f,
            force = Vec3(3.0f, 0f, 0f),
        )
        val flexObj = SimObject(
            localId = 404L,
            fullId = UUID(0L, 404L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(-1f, 1f, 2f),
            params = PrimParams(),
            flexible = flex,
        )
        val scene = SceneStore()
        scene.putObject(flexObj)

        val bentRay = Ray3(origin = Vec3(11.9f, -5f, 0.95f), dir = Vec3(0f, 1f, 0f))
        val hit = WorldPicker.pick(bentRay, scene)
        assertNotNull("Ray must hit bent tip of mirrored flexible prim at x=11.9", hit)
        assertEquals(flexObj.localId, hit!!.obj.localId)
        assertTrue("Hit world X should lie on the bent +X side", hit.worldPoint.x > 11.4f)

        val wrongSideRay = Ray3(origin = Vec3(8.1f, -5f, 0.95f), dir = Vec3(0f, 1f, 0f))
        val wrongHit = WorldPicker.pick(wrongSideRay, scene)
        assertNull("Ray on opposite -X side must not hit when bend is toward +X", wrongHit)

        val pad = PrimGeometryNormalizer.flexibleLocalBendPadding(flex, flexObj.scale, Quat.IDENTITY, includeWindEnvelope = false)
        assertTrue("Expected X bend padding >= 1.9m, got ${pad.x}", abs(pad.x) >= 1.9f)
    }
}
