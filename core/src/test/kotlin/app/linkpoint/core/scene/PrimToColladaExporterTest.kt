package app.linkpoint.core.scene

import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.util.XmlSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.io.StringWriter
import java.util.UUID
import kotlin.math.abs

class PrimToColladaExporterTest {

    @Test
    fun singleBoxPrimRoundTripsThroughColladaDomParserUploadEncoderAndDiagnostics() {
        val mesh = PrimVolume.build(PrimParams(), detail = 24)
        val expectedFaces = mesh.faces.size
        val expectedVerts = mesh.faces.sumOf { it.vertexCount }
        val expectedTris = mesh.faces.sumOf { it.indices.size / 3 }

        val customTextures = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(0.8f, 0.2f, 0.1f, 1.0f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0.15f,
                shininess = 2,
            ),
            faces = mapOf(
                0 to FaceAppearance(
                    textureId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
                    color = floatArrayOf(0.1f, 0.6f, 0.9f, 0.75f),
                    repeatU = 2f,
                    repeatV = 2f,
                    glow = 0f,
                    fullbright = true,
                    shininess = 3,
                ),
            ),
        )

        val result = PrimToColladaExporter.exportPrimMesh(
            mesh = mesh,
            name = "TestBox",
            textures = customTextures,
            scale = Vec3(2f, 3f, 4f),
        )

        // Verify COLLADA 1.4.1 header, Z_UP, and 1.0 meter unit scale.
        val doc = ColladaDomParser.parseDocument(result.daeBytes)
        val root = doc.documentElement
        assertEquals("COLLADA", root.tagName)
        assertEquals("1.4.1", root.getAttribute("version"))
        val assetEl = doc.getElementsByTagName("asset").item(0) as Element
        assertEquals("Z_UP", XmlSupport.firstChildByTag(assetEl, "up_axis")?.textContent?.trim())
        assertEquals("1.0", XmlSupport.firstChildByTag(assetEl, "unit")?.getAttribute("meter"))

        // Round-trip through ColladaDomParser.parseGeometries.
        val parsedPrims = ColladaDomParser.parseGeometries(doc)
        assertEquals(expectedFaces, parsedPrims.size)
        assertEquals(expectedVerts, parsedPrims.sumOf { it.positions.size / 3 })
        assertEquals(expectedTris, parsedPrims.sumOf { it.indices.size / 3 })
        assertTrue(parsedPrims.all { it.materialSymbol.isNotBlank() })

        // Round-trip through MeshUploadEncoder.parseCollada + encodeMultiLodPackage.
        val uploadModel = MeshUploadEncoder.parseCollada(result.daeBytes, "TestBox.dae")
        assertEquals(expectedFaces, uploadModel.submeshes.size)
        assertEquals(expectedTris, uploadModel.totalTriangles)
        val encodedPkg = MeshUploadEncoder.encodeMultiLodPackage(uploadModel)
        assertTrue(encodedPkg.llMeshBytes.isNotEmpty())
        assertEquals(expectedTris, encodedPkg.highTriangles)

        // Round-trip through ColladaToGltfConverter to verify material slots and colors.
        val gltf = ColladaToGltfConverter.convert(result.daeBytes, "TestBox.dae")
        assertEquals("Z_UP", gltf.sourceUpAxis)
        assertEquals(1.0f, gltf.unitMeterScale, 1e-5f)
        assertEquals(expectedFaces, gltf.materials.size)
        assertEquals(0.1f, gltf.materials[0].baseColorFactor[0], 1e-3f)
        assertEquals(0.6f, gltf.materials[0].baseColorFactor[1], 1e-3f)
        assertEquals(0.9f, gltf.materials[0].baseColorFactor[2], 1e-3f)
        assertEquals(0.75f, gltf.materials[0].baseColorFactor[3], 1e-3f)
        assertEquals(0.8f, gltf.materials[1].baseColorFactor[0], 1e-3f)

        // Diagnostics must report healthy with zero reversed or degenerate normals.
        val validation = requireNotNull(result.summary.validation)
        assertTrue(validation.diagnostics.isHealthy)
        assertFalse(MeshAnomalyType.REVERSED_NORMALS in validation.diagnostics.anomalies)
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in validation.diagnostics.anomalies)
        assertEquals(expectedTris, result.summary.triangleCount)
    }

    @Test
    fun curvedPrimShapesExportCleanlyWithHealthyDiagnostics() {
        val shapes = listOf(
            "Cylinder" to PrimParams(pathCurve = 0x10, profileCurve = 0),
            "Sphere" to PrimParams(pathCurve = 0x20, profileCurve = 5),
            "Torus" to PrimParams(pathCurve = 0x20, profileCurve = 0, pathScaleX = 1f, pathScaleY = 0.25f),
            "Prism" to PrimParams(pathCurve = 0x10, profileCurve = 3),
        )
        for ((name, params) in shapes) {
            val expected = PrimVolume.build(params, detail = 24)
            val result = PrimToColladaExporter.exportPrimParams(params, name = name)
            val doc = ColladaDomParser.parseDocument(result.daeBytes)
            val parsed = ColladaDomParser.parseGeometries(doc)
            assertEquals("$name face count", expected.faces.size, parsed.size)
            assertEquals(
                "$name triangle count",
                expected.faces.sumOf { it.indices.size / 3 },
                parsed.sumOf { it.indices.size / 3 },
            )
            val diag = result.summary.validation!!.diagnostics
            assertTrue("$name should be healthy, anomalies=${diag.anomalies}", diag.isHealthy)
            assertFalse("$name reversed normals", diag.hasReversedNormals)
        }
    }

    @Test
    fun triangulatedPrimMeshBufferExportsWithSplitOrRemap() {
        // PrimMesh.triangulated() produces 1 MeshFace per triangle (16 faces for a PrimVolume box).
        val box = PrimVolume.build(PrimParams(), detail = 24)
        val expectedTris = box.faces.sumOf { it.indices.size / 3 }
        val triangulatedBox = box.triangulated()
        assertEquals(expectedTris, triangulatedBox.faces.size)
        assertTrue(expectedTris > PrimToColladaExporter.MAX_SL_MATERIAL_FACES)

        val splitRes = PrimToColladaExporter.exportPrimMesh(
            mesh = triangulatedBox,
            name = "TriangulatedBox",
            options = PrimToColladaExporter.ColladaExportOptions(
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                assetName = "TriangulatedBox",
            ),
        )
        assertEquals(
            (expectedTris + PrimToColladaExporter.MAX_SL_MATERIAL_FACES - 1) / PrimToColladaExporter.MAX_SL_MATERIAL_FACES,
            splitRes.summary.geometryCount,
        )
        assertEquals(expectedTris, splitRes.summary.triangleCount)
        assertTrue(splitRes.summary.warnings.isNotEmpty())
        assertTrue(splitRes.summary.validation!!.diagnostics.isHealthy)
    }

    @Test
    fun nineFaceCutHollowPrimEnforcesEightMaterialFaceLimit() {
        // Cut hollow square prim produces 9 faces in Second Life LLVolume.
        val nineFaceParams = PrimParams(
            pathCurve = 0x10,
            profileCurve = 1,
            profileBegin = 0.1f,
            profileEnd = 0.9f,
            profileHollow = 0.5f,
        )
        val built = PrimVolume.build(nineFaceParams, detail = 24)
        assertEquals(9, built.faces.size)

        val node = PrimToColladaExporter.PrimExportNode(
            id = "hollow_cut_box",
            name = "HollowCutBox",
            params = nineFaceParams,
        )

        // Pre-flight inspection warns before writing.
        val preflightWarnings = PrimToColladaExporter.inspectFaceLimits(listOf(node))
        assertEquals(1, preflightWarnings.size)
        assertTrue(preflightWarnings[0].contains("9"))
        assertTrue(preflightWarnings[0].contains("8"))

        // Policy FAIL throws actionable FaceLimitExceededException.
        try {
            val _ = PrimToColladaExporter.exportNodes(
                listOf(node),
                PrimToColladaExporter.ColladaExportOptions(
                    faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL,
                ),
            )
            fail("Expected FaceLimitExceededException for 9-face prim")
        } catch (e: PrimToColladaExporter.FaceLimitExceededException) {
            assertEquals("HollowCutBox", e.primName)
            assertEquals(9, e.faceCount)
            assertEquals(8, e.maxFaces)
        }

        // Policy SPLIT_MESHES splits into 2 geometries (8 faces + 1 face).
        val splitRes = PrimToColladaExporter.exportNodes(
            listOf(node),
            PrimToColladaExporter.ColladaExportOptions(
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
            ),
        )
        assertEquals(2, splitRes.summary.geometryCount)
        assertEquals(9, splitRes.summary.faceCount)
        val splitDoc = ColladaDomParser.parseDocument(splitRes.daeBytes)
        val geometries = splitDoc.getElementsByTagName("geometry")
        assertEquals(2, geometries.length)
        val geom0Tris = XmlSupport.childElementsByTag(
            XmlSupport.firstChildByTag(geometries.item(0) as Element, "mesh"),
            "triangles",
        )
        val geom1Tris = XmlSupport.childElementsByTag(
            XmlSupport.firstChildByTag(geometries.item(1) as Element, "mesh"),
            "triangles",
        )
        assertEquals(8, geom0Tris.size)
        assertEquals(1, geom1Tris.size)

        // Policy REMAP_EXCESS_FACES keeps 1 geometry with exactly 8 material slots.
        val remapRes = PrimToColladaExporter.exportNodes(
            listOf(node),
            PrimToColladaExporter.ColladaExportOptions(
                faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
            ),
        )
        assertEquals(1, remapRes.summary.geometryCount)
        assertEquals(8, remapRes.summary.faceCount)
        assertEquals(built.faces.sumOf { it.indices.size / 3 }, remapRes.summary.triangleCount)
    }

    @Test
    fun multiPrimLinksetPreservesLocalAndWorldTransformsWithoutParentScaleLeak() {
        val rootRot = Quat.fromEulerDegrees(0f, 0f, 90f) // +90 deg yaw: +X -> +Y
        val root = SimObject(
            localId = 100L,
            parentId = 0L,
            position = Vec3(10f, 20f, 30f),
            rotation = rootRot,
            scale = Vec3(4f, 2f, 1f), // Non-uniform root scale must NOT scale child offset or child size.
            params = PrimParams(),
        )
        val child = SimObject(
            localId = 101L,
            parentId = 100L,
            position = Vec3(2f, 0f, 1f), // Relative to root: rotated +90 deg yaw -> (0, 2, 1) -> world (10, 22, 31)
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(pathCurve = 0x10, profileCurve = 0),
        )

        // 1. LOCAL_HIERARCHY mode: scale-free root frame node + child nodes with exact local TRS.
        val localRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(root, child),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
            ),
        )
        val localDoc = ColladaDomParser.parseDocument(localRes.daeBytes)
        val visualScene = localDoc.getElementsByTagName("visual_scene").item(0) as Element
        val topNodes = XmlSupport.childElementsByTag(visualScene, "node")
        assertEquals(1, topNodes.size)
        val rootFrame = topNodes[0]
        val rootFrameMat = ColladaDomParser.parseFloatList(
            XmlSupport.firstChildByTag(rootFrame, "matrix")!!.textContent,
        )
        assertEquals(16, rootFrameMat.size)
        // Row-major translation is at indices 3, 7, 11.
        assertEquals(10f, rootFrameMat[3], 1e-4f)
        assertEquals(20f, rootFrameMat[7], 1e-4f)
        assertEquals(30f, rootFrameMat[11], 1e-4f)

        val childNodes = XmlSupport.childElementsByTag(rootFrame, "node")
        assertEquals(2, childNodes.size)
        val rootGeomMat = ColladaDomParser.parseFloatList(
            XmlSupport.firstChildByTag(childNodes[0], "matrix")!!.textContent,
        )
        // Root geometry node carries root scale (4, 2, 1) at origin of frame.
        assertEquals(4f, rootGeomMat[0], 1e-4f)
        assertEquals(2f, rootGeomMat[5], 1e-4f)
        assertEquals(1f, rootGeomMat[10], 1e-4f)

        val childGeomMat = ColladaDomParser.parseFloatList(
            XmlSupport.firstChildByTag(childNodes[1], "matrix")!!.textContent,
        )
        // Multiply rootFrameMat * childGeomMat and verify exact world position (10, 22, 31) and scale 0.5.
        val composed = multiplyRowMajor4x4(rootFrameMat, childGeomMat)
        assertEquals(10f, composed[3], 1e-3f)
        assertEquals(22f, composed[7], 1e-3f)
        assertEquals(31f, composed[11], 1e-3f)
        // Child X-axis length should remain 0.5 (not scaled by root's 4.0).
        val childAxisXLen = kotlin.math.sqrt(
            composed[0] * composed[0] + composed[4] * composed[4] + composed[8] * composed[8],
        )
        assertEquals(0.5f, childAxisXLen, 1e-3f)

        // 2. WORLD_FLAT mode: each prim has its composed world transform directly.
        val worldRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(root, child),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.WORLD_FLAT,
            ),
        )
        val worldDoc = ColladaDomParser.parseDocument(worldRes.daeBytes)
        val worldScene = worldDoc.getElementsByTagName("visual_scene").item(0) as Element
        val flatNodes = XmlSupport.childElementsByTag(worldScene, "node")
        assertEquals(2, flatNodes.size)
        val flatChildMat = ColladaDomParser.parseFloatList(
            XmlSupport.firstChildByTag(flatNodes[1], "matrix")!!.textContent,
        )
        assertEquals(10f, flatChildMat[3], 1e-3f)
        assertEquals(22f, flatChildMat[7], 1e-3f)
        assertEquals(31f, flatChildMat[11], 1e-3f)
    }

    @Test
    fun lodPackageProducesFourMonotonicallyDecreasingVariantsAndConvexHullPhysics() {
        val cylinder = SimObject(
            localId = 1L,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 2f),
            params = PrimParams(pathCurve = 0x10, profileCurve = 0),
        )
        val pkg = PrimToColladaExporter.exportLinksetLodPackage(listOf(cylinder))
        val entries = pkg.entriesByName()
        assertEquals(setOf("high_lod", "medium_lod", "low_lod", "lowest_lod", "physics_convex"), entries.keys)

        val highTris = pkg.highLod.summary.triangleCount
        val medTris = pkg.mediumLod.summary.triangleCount
        val lowTris = pkg.lowLod.summary.triangleCount
        val lowestTris = pkg.lowestLod.summary.triangleCount
        val physTris = pkg.physicsConvex.summary.triangleCount

        assertTrue(
            "Expected strictly decreasing LOD triangles for cylinder, got $highTris > $medTris > $lowTris > $lowestTris",
            highTris > medTris && medTris > lowTris && lowTris > lowestTris && lowestTris >= 4,
        )
        assertTrue("Physics convex hull should have >= 4 triangles, got $physTris", physTris >= 4)
        assertTrue("Physics convex hull should be simpler than high LOD", physTris < highTris)

        // Every exported .dae in the package must parse cleanly and pass MeshAssetDiagnostics.
        for ((lodName, res) in entries) {
            val parsed = MeshUploadEncoder.parseCollada(res.daeBytes, "$lodName.dae")
            assertTrue("$lodName parsed triangles > 0", parsed.totalTriangles > 0)
            val diag = res.summary.validation!!.diagnostics
            assertTrue("$lodName diagnostics healthy, anomalies=${diag.anomalies}", diag.isHealthy)
            assertFalse("$lodName no reversed normals", diag.hasReversedNormals)
        }
    }

    @Test
    fun specialXmlCharactersInNamesAreSafelyEscaped() {
        val res = PrimToColladaExporter.exportPrimParams(
            params = PrimParams(),
            name = "Arch & Pillar <1> \"Main\" 'A'",
        )
        val doc = ColladaDomParser.parseDocument(res.daeBytes)
        val geomEl = doc.getElementsByTagName("geometry").item(0) as Element
        assertEquals("Arch & Pillar <1> \"Main\" 'A'", geomEl.getAttribute("name"))
    }

    @Test
    fun fiftyPrimLinksetStreamsDirectlyToDiskAndValidates() {
        val nodes = ArrayList<PrimToColladaExporter.PrimExportNode>(50)
        val rootId = 1000L
        nodes += PrimToColladaExporter.PrimExportNode(
            id = "linkset_root_0",
            name = "BuildingRoot",
            params = PrimParams(),
            position = Vec3(128f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(4f, 4f, 0.5f),
            localId = rootId,
            parentId = 0L,
        )
        for (i in 1 until 50) {
            val params = when (i % 3) {
                0 -> PrimParams(pathCurve = 0x10, profileCurve = 1)

                // Box
                1 -> PrimParams(pathCurve = 0x10, profileCurve = 0)

                // Cylinder
                else -> PrimParams(pathCurve = 0x10, profileCurve = 3) // Prism
            }
            nodes += PrimToColladaExporter.PrimExportNode(
                id = "child_$i",
                name = "ChildPrim_$i",
                params = params,
                position = Vec3((i % 10) * 1.2f, (i / 10) * 1.2f, 1.0f),
                rotation = Quat.fromEulerDegrees(0f, 0f, (i * 15f) % 360f),
                scale = Vec3(0.8f, 0.8f, 1.5f),
                localId = rootId + i,
                parentId = rootId,
            )
        }

        val tempFile = File.createTempFile("linkpoint_50prim_", ".dae")
        try {
            val summary = PrimToColladaExporter.exportToFile(
                nodes = nodes,
                outputFile = tempFile,
                options = PrimToColladaExporter.ColladaExportOptions(
                    assetName = "FiftyPrimLinkset",
                    validateOutput = true,
                ),
            )
            assertTrue("Output file should be non-empty", tempFile.length() > 10_000L)
            assertEquals(50, summary.geometryCount)
            assertTrue(summary.triangleCount > 500)
            val validation = summary.validation!!
            assertEquals(summary.triangleCount, validation.totalTriangles)
            assertTrue(validation.diagnostics.isHealthy)
            assertFalse(validation.diagnostics.hasReversedNormals)

            // Also verify direct Writer streaming produces identical well-formed XML.
            val sw = StringWriter()
            val streamSummary = PrimToColladaExporter.exportToWriter(nodes, sw)
            assertEquals(50, streamSummary.geometryCount)
            assertEquals(summary.triangleCount, streamSummary.triangleCount)
            assertTrue(sw.toString().contains("<up_axis>Z_UP</up_axis>"))
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun validateColladaDetectsCorruptedNormals() {
        // Minimal COLLADA with zero-length normals must fail validateCollada.
        val badDae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset><unit name="meter" meter="1.0"/><up_axis>Z_UP</up_axis></asset>
              <library_geometries>
                <geometry id="g0" name="Bad">
                  <mesh>
                    <source id="g0-pos">
                      <float_array id="g0-pos-arr" count="9">0 0 0 1 0 0 0 1 0</float_array>
                      <technique_common><accessor source="#g0-pos-arr" count="3" stride="3">
                        <param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/>
                      </accessor></technique_common>
                    </source>
                    <source id="g0-norm">
                      <float_array id="g0-norm-arr" count="9">0 0 0 0 0 0 0 0 0</float_array>
                      <technique_common><accessor source="#g0-norm-arr" count="3" stride="3">
                        <param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/>
                      </accessor></technique_common>
                    </source>
                    <vertices id="g0-verts"><input semantic="POSITION" source="#g0-pos"/></vertices>
                    <triangles count="1">
                      <input semantic="VERTEX" source="#g0-verts" offset="0"/>
                      <input semantic="NORMAL" source="#g0-norm" offset="1"/>
                      <p>0 0 1 1 2 2</p>
                    </triangles>
                  </mesh>
                </geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        try {
            val _ = PrimToColladaExporter.validateCollada(badDae, assetName = "BadNormals")
            fail("Expected IllegalStateException for degenerate zero normals")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("degenerate"))
        }

        // Also confirm MeshAssetDiagnostics directly flags it.
        val doc = ColladaDomParser.parseDocument(badDae)
        val prims = ColladaDomParser.parseGeometries(doc)
        val report = MeshAssetDiagnostics.analyzeAsset(
            assetId = "test",
            name = "Bad",
            sourceKind = MeshAssetSourceKind.PRIM_VOLUME,
            lod = "high_lod",
            faces = prims.mapIndexed { i, p ->
                MeshFace(i, p.positions, p.normals!!, p.uvs, p.indices)
            },
        )
        assertTrue(MeshAnomalyType.DEGENERATE_NORMALS in report.anomalies)
    }

    private fun multiplyRowMajor4x4(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (r in 0 until 4) {
            for (c in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += a[r * 4 + k] * b[k * 4 + c]
                }
                out[r * 4 + c] = if (abs(sum) < 1e-7f) 0f else sum
            }
        }
        return out
    }
}
