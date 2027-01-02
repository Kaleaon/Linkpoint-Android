package app.linkpoint.core.scene

import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.util.XmlSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.StringWriter
import java.io.Writer
import java.nio.file.Files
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

    @Test
    fun defaultExportToFileValidatesInlineWithoutReadingFileBackAndSupportsOptInDomValidation() {
        val nodes = (0 until 10).map { i ->
            PrimToColladaExporter.PrimExportNode(
                id = "inline_prim_$i",
                name = "InlinePrim_$i",
                params = if (i % 2 == 0) PrimParams() else PrimParams(pathCurve = 0x10, profileCurve = 0),
                position = Vec3(i * 1.5f, 0f, 0f),
                localId = 2000L + i,
                parentId = if (i == 0) 0L else 2000L,
            )
        }

        val tempFile = File.createTempFile("linkpoint_inline_only_", ".dae")
        try {
            // Make the file write-only (non-readable) so any attempt to call outputFile.readBytes()
            // fails with IOException. Default INLINE mode must still succeed and populate validation.
            val readCleared = tempFile.setReadable(false)
            val inlineSummary = PrimToColladaExporter.exportToFile(
                nodes = nodes,
                outputFile = tempFile,
                options = PrimToColladaExporter.ColladaExportOptions(assetName = "InlineLinkset"),
            )
            assertEquals(10, inlineSummary.geometryCount)
            val inlineValidation = requireNotNull(inlineSummary.validation)
            assertEquals(inlineSummary.triangleCount, inlineValidation.totalTriangles)
            assertEquals(inlineSummary.vertexCount, inlineValidation.totalVertices)
            assertEquals(inlineSummary.faceCount, inlineValidation.parsedPrimitiveCount)
            assertTrue(inlineValidation.diagnostics.isHealthy)
            assertFalse(inlineValidation.diagnostics.hasReversedNormals)

            // Explicit opt-in DOM_ROUND_TRIP must attempt to read the file back into ColladaDomParser.
            if (readCleared && !tempFile.canRead()) {
                try {
                    val _ = PrimToColladaExporter.exportToFile(
                        nodes = nodes,
                        outputFile = tempFile,
                        options = PrimToColladaExporter.ColladaExportOptions(
                            assetName = "DomLinkset",
                            validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
                        ),
                    )
                    fail("Expected IOException when DOM_ROUND_TRIP tries to read a non-readable file")
                } catch (_: IOException) {
                    // Expected: DOM_ROUND_TRIP reads serialized bytes from disk.
                }
            }

            // Restore read permission and confirm opt-in DOM_ROUND_TRIP matches inline validation metrics.
            val _ = tempFile.setReadable(true)
            val domSummary = PrimToColladaExporter.exportToFile(
                nodes = nodes,
                outputFile = tempFile,
                options = PrimToColladaExporter.ColladaExportOptions(
                    assetName = "DomLinkset",
                    validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
                ),
            )
            val domValidation = requireNotNull(domSummary.validation)
            assertEquals(inlineValidation.parsedPrimitiveCount, domValidation.parsedPrimitiveCount)
            assertEquals(inlineValidation.totalVertices, domValidation.totalVertices)
            assertEquals(inlineValidation.totalTriangles, domValidation.totalTriangles)
            assertTrue(domValidation.diagnostics.isHealthy)

            // ValidationMode.NONE and validateOutput = false (including via copy()) skip validation.
            val noneSummary = PrimToColladaExporter.exportToFile(
                nodes = nodes,
                outputFile = tempFile,
                options = PrimToColladaExporter.ColladaExportOptions(
                    validationMode = PrimToColladaExporter.ValidationMode.NONE,
                ),
            )
            assertNull(noneSummary.validation)

            val copiedDisabledSummary = PrimToColladaExporter.exportToFile(
                nodes = nodes,
                outputFile = tempFile,
                options = PrimToColladaExporter.ColladaExportOptions().copy(validateOutput = false),
            )
            assertNull(copiedDisabledSummary.validation)
        } finally {
            val _ = tempFile.setReadable(true)
            val _ = tempFile.delete()
        }
    }

    @Test
    fun exportLinksetToWriterStreamsOnePrimGeometryAtATime() {
        val objects = (0 until 6).map { i ->
            SimObject(
                localId = 3000L + i,
                parentId = if (i == 0) 0L else 3000L,
                position = Vec3(i * 2f, 0f, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                params = if (i % 2 == 0) PrimParams() else PrimParams(pathCurve = 0x10, profileCurve = 0),
            )
        }

        var inGeometryLibrary = false
        val timeline = ArrayList<String>()
        val backing = StringWriter()
        val observingWriter = object : Writer() {
            private val tail = StringBuilder()

            override fun write(cbuf: CharArray, off: Int, len: Int) {
                backing.write(cbuf, off, len)
                val _ = tail.append(cbuf, off, len)
                if (!inGeometryLibrary) {
                    val startIdx = tail.indexOf("<library_geometries>")
                    if (startIdx >= 0) {
                        inGeometryLibrary = true
                        val _ = tail.delete(0, startIdx + "<library_geometries>".length)
                    }
                }
                if (inGeometryLibrary) {
                    while (true) {
                        val geomEnd = tail.indexOf("</geometry>")
                        if (geomEnd < 0) break
                        val _ = timeline.add("WRITE_GEOM")
                        val _ = tail.delete(0, geomEnd + "</geometry>".length)
                    }
                    val libEnd = tail.indexOf("</library_geometries>")
                    if (libEnd >= 0) {
                        inGeometryLibrary = false
                        val _ = tail.delete(0, libEnd + "</library_geometries>".length)
                    }
                }
                // Keep only a short trailing window so tags split across writes are still matched.
                if (tail.length > 64) {
                    val _ = tail.delete(0, tail.length - 64)
                }
            }

            override fun flush() = backing.flush()

            override fun close() = backing.close()
        }

        val summary = PrimToColladaExporter.exportLinksetToWriter(
            objects = objects,
            writer = BufferedWriter(observingWriter, 1),
            options = PrimToColladaExporter.ColladaExportOptions(assetName = "StreamOrderTest"),
            meshResolver = { obj, detail ->
                if (inGeometryLibrary) {
                    val _ = timeline.add("RESOLVE_${obj.localId - 3000L}")
                }
                PrimVolume.build(obj.params, detail)
            },
        )

        assertEquals(6, summary.geometryCount)
        assertNotNull(summary.validation)
        assertTrue(summary.validation!!.diagnostics.isHealthy)
        // Each prim must be resolved and completely written before the next prim is resolved.
        val expectedTimeline = listOf(
            "RESOLVE_0",
            "WRITE_GEOM",
            "RESOLVE_1",
            "WRITE_GEOM",
            "RESOLVE_2",
            "WRITE_GEOM",
            "RESOLVE_3",
            "WRITE_GEOM",
            "RESOLVE_4",
            "WRITE_GEOM",
            "RESOLVE_5",
            "WRITE_GEOM",
        )
        assertEquals(expectedTimeline, timeline)

        // Confirm the streamed XML round-trips cleanly through ColladaDomParser.
        val parsed = ColladaDomParser.parseGeometries(
            ColladaDomParser.parseDocument(backing.toString().toByteArray(Charsets.UTF_8)),
        )
        assertEquals(summary.faceCount, parsed.size)
        assertEquals(summary.triangleCount, parsed.sumOf { it.indices.size / 3 })
    }

    @Test
    fun inlineValidationRejectsReversedNormalWindingMatchingValidateCollada() {
        // Right-handed CCW triangle in XY plane has geometric normal +Z; supply unit normals pointing -Z.
        val reversedFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, -1f, 0f, 0f, -1f, 0f, 0f, -1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val reversedMesh = PrimMesh(listOf(reversedFace))

        // Default INLINE validation via exportPrimMesh must reject reversed winding.
        try {
            val _ = PrimToColladaExporter.exportPrimMesh(
                mesh = reversedMesh,
                name = "ReversedTri",
            )
            fail("Expected IllegalStateException for reversed normal winding under inline validation")
        } catch (e: IllegalStateException) {
            assertTrue(
                "Expected reversed normal winding message, got: ${e.message}",
                e.message.orEmpty().contains("reversed normal winding"),
            )
        }

        // Default INLINE validation via exportToFile must enforce the same check.
        val tempFile = File.createTempFile("linkpoint_reversed_", ".dae")
        try {
            try {
                val _ = PrimToColladaExporter.exportToFile(
                    nodes = listOf(PrimToColladaExporter.PrimExportNode.fromPrimMesh(reversedMesh, name = "ReversedTri")),
                    outputFile = tempFile,
                    options = PrimToColladaExporter.ColladaExportOptions(assetName = "ReversedTri"),
                )
                fail("Expected IllegalStateException for reversed normal winding in exportToFile")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty().contains("reversed normal winding"))
            }
        } finally {
            val _ = tempFile.delete()
        }

        // Exporting with ValidationMode.NONE succeeds, and validateCollada rejects the same mesh identically.
        val unvalidated = PrimToColladaExporter.exportPrimMesh(
            mesh = reversedMesh,
            name = "ReversedTri",
            options = PrimToColladaExporter.ColladaExportOptions(
                assetName = "ReversedTri",
                validationMode = PrimToColladaExporter.ValidationMode.NONE,
            ),
        )
        assertNull(unvalidated.summary.validation)
        try {
            val _ = PrimToColladaExporter.validateCollada(unvalidated.daeBytes, assetName = "ReversedTri")
            fail("Expected IllegalStateException from validateCollada for reversed normal winding")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("reversed normal winding"))
        }
    }

    @Test
    fun exportLinksetLodPackageToDirectoryWritesFiveSequentialFilesWithDecreasingLods() {
        val objects = listOf(
            SimObject(
                localId = 10L,
                parentId = 0L,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 2f),
                params = PrimParams(pathCurve = 0x10, profileCurve = 0), // Cylinder
            ),
            SimObject(
                localId = 11L,
                parentId = 10L,
                position = Vec3(2f, 0f, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                params = PrimParams(pathCurve = 0x20, profileCurve = 5), // Sphere
            ),
            SimObject(
                localId = 12L,
                parentId = 10L,
                position = Vec3(-2f, 0f, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                params = PrimParams(), // Box
            ),
        )

        val outDir = Files.createTempDirectory("linkpoint_lod_dir_").toFile()
        try {
            val pkg = PrimToColladaExporter.exportLinksetLodPackageToDirectory(
                objects = objects,
                outputDirectory = outDir,
                options = PrimToColladaExporter.ColladaExportOptions(assetName = "DiskLodLinkset"),
            )
            assertEquals(outDir, pkg.outputDirectory)
            val entries = pkg.entriesByName()
            assertEquals(
                setOf("high_lod", "medium_lod", "low_lod", "lowest_lod", "physics_convex"),
                entries.keys,
            )

            val highTris = pkg.highLod.summary.triangleCount
            val medTris = pkg.mediumLod.summary.triangleCount
            val lowTris = pkg.lowLod.summary.triangleCount
            val lowestTris = pkg.lowestLod.summary.triangleCount
            val physTris = pkg.physicsConvex.summary.triangleCount

            assertTrue(
                "Expected strictly decreasing LOD triangles, got $highTris > $medTris > $lowTris > $lowestTris",
                highTris > medTris && medTris > lowTris && lowTris > lowestTris && lowestTris >= 12,
            )
            assertTrue("Physics convex hull should have >= 12 triangles for 3 prims, got $physTris", physTris >= 12)
            assertTrue("Physics convex hull should be simpler than high LOD", physTris < highTris)

            for ((lodName, entry) in entries) {
                assertEquals("$lodName.dae", entry.file.name)
                assertTrue("$lodName file must exist and be non-empty", entry.file.isFile && entry.file.length() > 0L)
                val inlineDiag = requireNotNull(entry.summary.validation).diagnostics
                assertTrue("$lodName inline diagnostics healthy, anomalies=${inlineDiag.anomalies}", inlineDiag.isHealthy)
                assertFalse("$lodName inline no reversed normals", inlineDiag.hasReversedNormals)

                // Verify the written file on disk also passes full DOM round-trip & MeshUploadEncoder parsing.
                val bytes = entry.file.readBytes()
                val domValidation = PrimToColladaExporter.validateCollada(bytes, assetName = "DiskLodLinkset", lod = lodName)
                assertEquals(entry.summary.triangleCount, domValidation.totalTriangles)
                assertTrue("$lodName DOM diagnostics healthy", domValidation.diagnostics.isHealthy)
                val parsed = MeshUploadEncoder.parseCollada(bytes, "$lodName.dae")
                assertEquals(entry.summary.triangleCount, parsed.totalTriangles)
            }
        } finally {
            val _ = outDir.deleteRecursively()
        }
    }

    @Test
    fun exportLodPackageToDirectoryWorksForPrebuiltPrimMeshNodes() {
        val cylinderMesh = PrimVolume.build(PrimParams(pathCurve = 0x10, profileCurve = 0), detail = 24)
        val node = PrimToColladaExporter.PrimExportNode.fromPrimMesh(
            mesh = cylinderMesh,
            name = "PrebuiltCylinder",
            scale = Vec3(1f, 1f, 2f),
        )

        val outDir = Files.createTempDirectory("linkpoint_meshonly_lod_").toFile()
        try {
            val pkg = PrimToColladaExporter.exportLodPackageToDirectory(
                nodes = listOf(node),
                outputDirectory = outDir,
                options = PrimToColladaExporter.ColladaExportOptions(assetName = "PrebuiltCyl"),
            )
            val highTris = pkg.highLod.summary.triangleCount
            val medTris = pkg.mediumLod.summary.triangleCount
            val lowTris = pkg.lowLod.summary.triangleCount
            val lowestTris = pkg.lowestLod.summary.triangleCount
            assertTrue(
                "Expected decreasing LOD triangles for prebuilt mesh, got $highTris > $medTris > $lowTris > $lowestTris",
                highTris > medTris && medTris > lowTris && lowTris > lowestTris && lowestTris >= 4,
            )
            for ((lodName, entry) in pkg.entriesByName()) {
                assertTrue("$lodName file must exist", entry.file.isFile && entry.file.length() > 0L)
                val domValidation = PrimToColladaExporter.validateCollada(entry.file.readBytes(), assetName = "PrebuiltCyl", lod = lodName)
                assertTrue("$lodName DOM diagnostics healthy", domValidation.diagnostics.isHealthy)
            }
        } finally {
            val _ = outDir.deleteRecursively()
        }
    }

    @Test
    fun exportLodPackageToDirectoryDecimatesNonIndexedPrimMeshAndPreservesNormals() {
        val cylinderMesh = PrimVolume.build(PrimParams(pathCurve = 0x10, profileCurve = 0), detail = 24)
        val nonIndexedFaces = cylinderMesh.faces.map { face ->
            val triVerts = (face.indices.size / 3) * 3
            val pos = FloatArray(triVerts * 3)
            val norm = FloatArray(triVerts * 3)
            val uv = FloatArray(triVerts * 2)
            for (k in 0 until triVerts) {
                val vi = face.indices[k]
                face.positions.copyInto(pos, destinationOffset = k * 3, startIndex = vi * 3, endIndex = vi * 3 + 3)
                face.normals.copyInto(norm, destinationOffset = k * 3, startIndex = vi * 3, endIndex = vi * 3 + 3)
                face.uvs.copyInto(uv, destinationOffset = k * 2, startIndex = vi * 2, endIndex = vi * 2 + 2)
            }
            MeshFace(face.faceIndex, pos, norm, uv, IntArray(0))
        } + MeshFace(
            faceIndex = cylinderMesh.faces.size,
            positions = floatArrayOf(
                0.5f, -0.5f, -0.5f, 0.5f, 0.5f, -0.5f, 0.5f, 0.5f, 0.5f,
                0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f, 0.5f, -0.5f, 0.5f,
            ),
            normals = FloatArray(18) { i -> if (i % 3 == 0) 1f else 0f },
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 0f, 1f, 1f, 0f, 1f),
            indices = IntArray(0),
        )
        val node = PrimToColladaExporter.PrimExportNode.fromPrimMesh(
            mesh = PrimMesh(nonIndexedFaces),
            name = "NonIndexedCylinder",
            scale = Vec3(1f, 1f, 2f),
        )
        val outDir = Files.createTempDirectory("linkpoint_nonindexed_lod_").toFile()
        try {
            val pkg = PrimToColladaExporter.exportLodPackageToDirectory(
                nodes = listOf(node),
                outputDirectory = outDir,
                options = PrimToColladaExporter.ColladaExportOptions(assetName = "NonIndexedCyl"),
            )
            val highTris = pkg.highLod.summary.triangleCount
            val medTris = pkg.mediumLod.summary.triangleCount
            val lowTris = pkg.lowLod.summary.triangleCount
            val lowestTris = pkg.lowestLod.summary.triangleCount
            assertTrue(
                "Expected decreasing LOD triangles for non-indexed mesh, got $highTris > $medTris > $lowTris > $lowestTris",
                highTris > medTris && medTris > lowTris && lowTris > lowestTris && lowestTris >= 4,
            )
            for ((lodName, entry) in pkg.entriesByName()) {
                val bytes = entry.file.readBytes()
                val domValidation = PrimToColladaExporter.validateCollada(bytes, assetName = "NonIndexedCyl", lod = lodName)
                assertTrue("$lodName DOM diagnostics healthy: ${domValidation.diagnostics.anomalies}", domValidation.diagnostics.isHealthy)
                val parsed = MeshUploadEncoder.parseCollada(bytes, "$lodName.dae")
                val hasNonZNormal = parsed.submeshes.any { sm ->
                    (0 until sm.normals.size / 3).any { v ->
                        abs(sm.normals[v * 3]) > 0.1f || abs(sm.normals[v * 3 + 1]) > 0.1f
                    }
                }
                assertTrue("$lodName must preserve non-(0,0,1) geometric normals", hasNonZNormal)
                if (lodName != "physics_convex") {
                    val twoTriSubmesh = parsed.submeshes.last()
                    assertEquals("$lodName 2-triangle face should keep 2 triangles", 2, twoTriSubmesh.indices.size / 3)
                    assertTrue(
                        "$lodName 2-triangle X-facing face must preserve +X normal instead of (0,0,1)",
                        (0 until twoTriSubmesh.normals.size / 3).all { v -> twoTriSubmesh.normals[v * 3] > 0.9f },
                    )
                }
            }
            val edgeCaseMesh = PrimMesh(
                listOf(
                    MeshFace(
                        faceIndex = 0,
                        positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f),
                        normals = floatArrayOf(0f, 1f, 0f, 0f, 1f, 0f),
                        uvs = floatArrayOf(0f, 0f, 1f, 0f),
                        indices = IntArray(0),
                    ),
                    MeshFace(
                        faceIndex = 1,
                        positions = floatArrayOf(
                            0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 1f,
                            2f, 0f, 0f, 2f, 1f, 0f,
                        ),
                        normals = FloatArray(15) { i -> if (i % 3 == 1) 1f else 0f },
                        uvs = FloatArray(10),
                        indices = IntArray(0),
                    ),
                ),
            )
            val decEdge = decimatePrimMesh(edgeCaseMesh, targetRatio = 0.5f, gridCells = 8)
            assertEquals(0, decEdge.faces[0].indices.size)
            assertTrue(decEdge.faces[0].normals[1] > 0.9f && decEdge.faces[0].normals[4] > 0.9f)
            assertEquals(3, decEdge.faces[1].indices.size)
            assertTrue(decEdge.faces[1].normals[0] > 0.9f)
            assertTrue(decEdge.faces[1].normals[10] > 0.9f && decEdge.faces[1].normals[13] > 0.9f)
        } finally {
            val _ = outDir.deleteRecursively()
        }
    }

    @Test
    fun faceAppearanceUvTransformsAndPlanarProjectionAreAppliedOnExport() {
        val rawMesh = PrimVolume.build(PrimParams(), detail = 24)
        val scale = Vec3(4f, 2f, 6f)
        val rotRad = (Math.PI / 2.0).toFloat()
        val textures = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = mapOf(
                0 to FaceAppearance(
                    textureId = FaceAppearance.BLANK_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 2f,
                    repeatV = 3f,
                    glow = 0f,
                    offsetU = 0.25f,
                    offsetV = -0.1f,
                    rotation = rotRad,
                ),
                1 to FaceAppearance(
                    textureId = FaceAppearance.BLANK_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 0.5f,
                    repeatV = 0.5f,
                    glow = 0f,
                    offsetU = 0.1f,
                    offsetV = 0.2f,
                    rotation = 0f,
                    texGen = FaceAppearance.TEX_GEN_PLANAR,
                ),
                2 to FaceAppearance(
                    textureId = FaceAppearance.BLANK_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = Float.NaN,
                    repeatV = Float.POSITIVE_INFINITY,
                    glow = 0f,
                    offsetU = Float.NaN,
                    offsetV = Float.NEGATIVE_INFINITY,
                    rotation = Float.NaN,
                ),
            ),
        )

        val result = PrimToColladaExporter.exportPrimMesh(
            mesh = rawMesh,
            name = "UvTransformBox",
            textures = textures,
            scale = scale,
        )
        val doc = ColladaDomParser.parseDocument(result.daeBytes)
        val parsed = ColladaDomParser.parseGeometries(doc)
        assertEquals(rawMesh.faces.size, parsed.size)

        // Face 0: repeat + offset + rotation on default UVs
        val rawFace0 = rawMesh.faces[0]
        val parsedFace0 = parsed[0]
        val parsedUvs0 = requireNotNull(parsedFace0.uvs)
        assertEquals(rawFace0.indices.size, parsedFace0.indices.size)
        val expectedUv = FloatArray(2)
        for (k in rawFace0.indices.indices) {
            val rawV = rawFace0.indices[k]
            val parsedV = parsedFace0.indices[k]
            PlanarUvProjector.applyTextureEntryTransform(
                u = rawFace0.uvs[rawV * 2],
                v = rawFace0.uvs[rawV * 2 + 1],
                repeatU = 2f,
                repeatV = 3f,
                offsetU = 0.25f,
                offsetV = -0.1f,
                rotation = rotRad,
                outUv = expectedUv,
            )
            assertEquals("face0 u[$k]", expectedUv[0], parsedUvs0[parsedV * 2], 1e-4f)
            assertEquals("face0 v[$k]", expectedUv[1], parsedUvs0[parsedV * 2 + 1], 1e-4f)
        }

        // Face 1: planar projection with prim scale followed by repeat + offset
        val projectedFace1 = PlanarUvProjector.projectFace(rawMesh.faces[1], scale)
        val parsedFace1 = parsed[1]
        val parsedUvs1 = requireNotNull(parsedFace1.uvs)
        assertEquals(projectedFace1.indices.size, parsedFace1.indices.size)
        for (k in projectedFace1.indices.indices) {
            val rawV = projectedFace1.indices[k]
            val parsedV = parsedFace1.indices[k]
            PlanarUvProjector.applyTextureEntryTransform(
                u = projectedFace1.uvs[rawV * 2],
                v = projectedFace1.uvs[rawV * 2 + 1],
                repeatU = 0.5f,
                repeatV = 0.5f,
                offsetU = 0.1f,
                offsetV = 0.2f,
                rotation = 0f,
                outUv = expectedUv,
            )
            assertEquals("face1 planar u[$k]", expectedUv[0], parsedUvs1[parsedV * 2], 1e-4f)
            assertEquals("face1 planar v[$k]", expectedUv[1], parsedUvs1[parsedV * 2 + 1], 1e-4f)
        }

        // Face 2: non-finite transforms fall back to identity (repeat=1, offset=0, rot=0) with finite UVs
        val rawFace2 = rawMesh.faces[2]
        val parsedFace2 = parsed[2]
        val parsedUvs2 = requireNotNull(parsedFace2.uvs)
        assertEquals(rawFace2.indices.size, parsedFace2.indices.size)
        for (k in rawFace2.indices.indices) {
            val rawV = rawFace2.indices[k]
            val parsedV = parsedFace2.indices[k]
            assertTrue("face2 u[$k] finite", parsedUvs2[parsedV * 2].isFinite())
            assertTrue("face2 v[$k] finite", parsedUvs2[parsedV * 2 + 1].isFinite())
            assertEquals("face2 fallback u[$k]", rawFace2.uvs[rawV * 2], parsedUvs2[parsedV * 2], 1e-4f)
            assertEquals("face2 fallback v[$k]", rawFace2.uvs[rawV * 2 + 1], parsedUvs2[parsedV * 2 + 1], 1e-4f)
        }
    }

    @Test
    fun textureFileResolverEmitsLibraryImagesAndDiffuseTextureWithFlatColorFallback() {
        val texResolved = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val texMissing = UUID.fromString("12345678-1234-1234-1234-1234567890ab")
        val textures = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(0.5f, 0.4f, 0.3f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = mapOf(
                0 to FaceAppearance(
                    textureId = texResolved,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                1 to FaceAppearance(
                    textureId = texResolved,
                    color = floatArrayOf(0.9f, 0.9f, 0.9f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                2 to FaceAppearance(
                    textureId = texMissing,
                    color = floatArrayOf(0.2f, 0.7f, 0.4f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
            ),
        )

        val texturedResult = PrimToColladaExporter.exportPrimParams(
            params = PrimParams(),
            name = "TexturedBox",
            textures = textures,
            options = PrimToColladaExporter.ColladaExportOptions(
                assetName = "TexturedBox",
                textureFileResolver = { id ->
                    if (id == texResolved) "textures/$id.png" else null
                },
            ),
        )
        val xml = texturedResult.daeBytes.toString(Charsets.UTF_8)
        assertTrue(
            "library_images should appear before library_effects",
            xml.indexOf("<library_images>") in 0 until xml.indexOf("<library_effects>"),
        )

        val doc = ColladaDomParser.parseDocument(texturedResult.daeBytes)
        val images = doc.getElementsByTagName("image")
        assertEquals("Shared texture UUID must be deduplicated in library_images", 1, images.length)
        val imgEl = images.item(0) as Element
        val imgId = imgEl.getAttribute("id")
        assertEquals("textures/$texResolved.png", XmlSupport.firstChildByTag(imgEl, "init_from")?.textContent?.trim())

        val effects = doc.getElementsByTagName("effect")
        assertTrue(effects.length >= 6)
        // Faces 0 and 1 bind the resolved texture via surface + sampler2D + diffuse/texture
        for (faceIdx in listOf(0, 1)) {
            val eff = effects.item(faceIdx) as Element
            val profile = requireNotNull(XmlSupport.firstChildByTag(eff, "profile_COMMON"))
            val newparams = XmlSupport.childElementsByTag(profile, "newparam")
            assertEquals(2, newparams.size)
            val surface = requireNotNull(XmlSupport.firstChildByTag(newparams[0], "surface"))
            assertEquals("2D", surface.getAttribute("type"))
            assertEquals(imgId, XmlSupport.firstChildByTag(surface, "init_from")?.textContent?.trim())
            val sampler = requireNotNull(XmlSupport.firstChildByTag(newparams[1], "sampler2D"))
            assertEquals(newparams[0].getAttribute("sid"), XmlSupport.firstChildByTag(sampler, "source")?.textContent?.trim())

            val phong = requireNotNull(
                XmlSupport.firstChildByTag(
                    XmlSupport.firstChildByTag(profile, "technique"),
                    "phong",
                ),
            )
            val diffuse = requireNotNull(XmlSupport.firstChildByTag(phong, "diffuse"))
            val textureEl = requireNotNull(XmlSupport.firstChildByTag(diffuse, "texture"))
            assertEquals(newparams[1].getAttribute("sid"), textureEl.getAttribute("texture"))
            assertEquals("UVMap", textureEl.getAttribute("texcoord"))
            assertNull(XmlSupport.firstChildByTag(diffuse, "color"))
        }

        // Face 2 (resolver returned null) and Face 3 (BLANK_ID) fall back to diffuse/color
        for (faceIdx in listOf(2, 3)) {
            val eff = effects.item(faceIdx) as Element
            val profile = requireNotNull(XmlSupport.firstChildByTag(eff, "profile_COMMON"))
            assertTrue(XmlSupport.childElementsByTag(profile, "newparam").isEmpty())
            val phong = requireNotNull(
                XmlSupport.firstChildByTag(
                    XmlSupport.firstChildByTag(profile, "technique"),
                    "phong",
                ),
            )
            val diffuse = requireNotNull(XmlSupport.firstChildByTag(phong, "diffuse"))
            assertNotNull(XmlSupport.firstChildByTag(diffuse, "color"))
            assertNull(XmlSupport.firstChildByTag(diffuse, "texture"))
        }

        // Exporting without a textureFileResolver omits library_images and keeps flat colors
        val flatResult = PrimToColladaExporter.exportPrimParams(
            params = PrimParams(),
            name = "FlatBox",
            textures = textures,
        )
        val flatDoc = ColladaDomParser.parseDocument(flatResult.daeBytes)
        assertEquals(0, flatDoc.getElementsByTagName("library_images").length)
        val gltf = ColladaToGltfConverter.convert(flatResult.daeBytes, "FlatBox.dae")
        assertEquals(0.2f, gltf.materials[2].baseColorFactor[0], 1e-3f)
        assertEquals(0.7f, gltf.materials[2].baseColorFactor[1], 1e-3f)
    }

    @Test
    fun localHierarchySeparatesUnlinkedRootsMultipleLinksetsAndHandlesParentCycles() {
        // 1. Two unlinked standalone prims must emit 2 top-level nodes with no linkset_root wrapper.
        val soloA = SimObject(
            localId = 500L,
            parentId = 0L,
            position = Vec3(1f, 2f, 3f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val soloB = SimObject(
            localId = 501L,
            parentId = 0L,
            position = Vec3(5f, 6f, 7f),
            rotation = Quat.IDENTITY,
            scale = Vec3(2f, 2f, 2f),
            params = PrimParams(pathCurve = 0x10, profileCurve = 0),
        )
        val soloRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(soloA, soloB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
            ),
        )
        val soloDoc = ColladaDomParser.parseDocument(soloRes.daeBytes)
        val soloScene = soloDoc.getElementsByTagName("visual_scene").item(0) as Element
        val soloTopNodes = XmlSupport.childElementsByTag(soloScene, "node")
        assertEquals(2, soloTopNodes.size)
        assertFalse(soloTopNodes.any { it.getAttribute("id").startsWith("linkset_root") })
        assertTrue(soloTopNodes.all { XmlSupport.childElementsByTag(it, "node").isEmpty() })
        val soloBMat = ColladaDomParser.parseFloatList(
            XmlSupport.firstChildByTag(soloTopNodes[1], "matrix")!!.textContent,
        )
        assertEquals(5f, soloBMat[3], 1e-4f)
        assertEquals(6f, soloBMat[7], 1e-4f)
        assertEquals(7f, soloBMat[11], 1e-4f)

        // 2. Two independent linksets in one scene get distinct linkset root IDs.
        val root1 = SimObject(
            localId = 600L,
            parentId = 0L,
            position = Vec3(10f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val child1 = SimObject(
            localId = 601L,
            parentId = 600L,
            position = Vec3(1f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val root2 = SimObject(
            localId = 700L,
            parentId = 0L,
            position = Vec3(20f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val child2 = SimObject(
            localId = 701L,
            parentId = 700L,
            position = Vec3(0f, 2f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val multiLinksetRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(root1, child1, root2, child2),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
            ),
        )
        val multiDoc = ColladaDomParser.parseDocument(multiLinksetRes.daeBytes)
        val multiScene = multiDoc.getElementsByTagName("visual_scene").item(0) as Element
        val multiTopNodes = XmlSupport.childElementsByTag(multiScene, "node")
        assertEquals(2, multiTopNodes.size)
        val id0 = multiTopNodes[0].getAttribute("id")
        val id1 = multiTopNodes[1].getAttribute("id")
        assertTrue("Expected unique linkset root IDs, got $id0 and $id1", id0 != id1)
        assertEquals(2, XmlSupport.childElementsByTag(multiTopNodes[0], "node").size)
        assertEquals(2, XmlSupport.childElementsByTag(multiTopNodes[1], "node").size)

        // 3. One linkset + one standalone prim keeps id="linkset_root" for the single linkset.
        val mixedRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(root1, child1, soloB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
            ),
        )
        val mixedDoc = ColladaDomParser.parseDocument(mixedRes.daeBytes)
        val mixedScene = mixedDoc.getElementsByTagName("visual_scene").item(0) as Element
        val mixedTopNodes = XmlSupport.childElementsByTag(mixedScene, "node")
        assertEquals(2, mixedTopNodes.size)
        assertEquals("linkset_root", mixedTopNodes[0].getAttribute("id"))
        assertEquals(2, XmlSupport.childElementsByTag(mixedTopNodes[0], "node").size)
        assertTrue(XmlSupport.childElementsByTag(mixedTopNodes[1], "node").isEmpty())

        // 4. Cyclic parentId chain terminates without compounding transforms and groups under one canonical root.
        val cyclicA = SimObject(
            localId = 800L,
            parentId = 801L,
            position = Vec3(1f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val cyclicB = SimObject(
            localId = 801L,
            parentId = 800L,
            position = Vec3(0f, 1f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val cyclicRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(cyclicA, cyclicB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
            ),
        )
        assertEquals(2, cyclicRes.summary.geometryCount)
        assertTrue(requireNotNull(cyclicRes.summary.validation).diagnostics.isHealthy)
        val cyclicDoc = ColladaDomParser.parseDocument(cyclicRes.daeBytes)
        val cyclicScene = cyclicDoc.getElementsByTagName("visual_scene").item(0) as Element
        val cyclicTopNodes = XmlSupport.childElementsByTag(cyclicScene, "node")
        assertEquals(1, cyclicTopNodes.size)
        assertEquals("linkset_root", cyclicTopNodes[0].getAttribute("id"))
        assertEquals(2, XmlSupport.childElementsByTag(cyclicTopNodes[0], "node").size)

        val cyclicUncenteredRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(cyclicA, cyclicB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = false,
            ),
        )
        val cyclicUncenteredDoc = ColladaDomParser.parseDocument(cyclicUncenteredRes.daeBytes)
        val cyclicUncenteredScene = cyclicUncenteredDoc.getElementsByTagName("visual_scene").item(0) as Element
        val cyclicUncenteredTopNodes = XmlSupport.childElementsByTag(cyclicUncenteredScene, "node")
        assertEquals(1, cyclicUncenteredTopNodes.size)
        val cyclicRootMat = ColladaDomParser.parseFloatList(
            XmlSupport.firstChildByTag(cyclicUncenteredTopNodes[0], "matrix")!!.textContent,
        )
        assertEquals(1f, cyclicRootMat[3], 1e-4f)
        assertEquals(1f, cyclicRootMat[7], 1e-4f)
        assertEquals(0f, cyclicRootMat[11], 1e-4f)
    }

    @Test
    fun pbrBaseColorTransformIsBakedAfterTextureEntryTransformOnlyOnMatchingFace() {
        val mesh = PrimVolume.build(PrimParams(), detail = 24)
        val id = UUID.randomUUID()
        val textures = TextureEntry(
            default = FaceAppearance(
                textureId = id,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 2f,
                repeatV = 3f,
                offsetU = 0.25f,
                offsetV = -0.1f,
                rotation = 0f,
                glow = 0f,
            ),
            faces = emptyMap(),
        )
        val pbr = ResolvedPbr.resolve(
            GltfMaterial(
                textures = mapOf(TextureSlot.BASE_COLOR to id),
                transforms = mapOf(
                    TextureSlot.BASE_COLOR to TextureTransform(
                        offsetU = 0.2f,
                        offsetV = -0.3f,
                        scaleU = 2f,
                        scaleV = 0.5f,
                        rotation = (kotlin.math.PI / 2).toFloat(),
                    ),
                ),
            ),
            null,
        )
        val node = PrimToColladaExporter.PrimExportNode.fromPrimMesh(
            mesh = mesh,
            name = "PbrUv",
            textures = textures,
            pbrFaces = mapOf(0 to pbr),
        )
        val legacy = PrimToColladaExporter.exportNodes(listOf(node.copy(pbrFaces = emptyMap())))
        val actual = PrimToColladaExporter.exportNodes(listOf(node))
        val expectedFaces = ColladaDomParser.parseGeometries(ColladaDomParser.parseDocument(legacy.daeBytes))
        val actualFaces = ColladaDomParser.parseGeometries(ColladaDomParser.parseDocument(actual.daeBytes))
        assertEquals(expectedFaces.size, actualFaces.size)
        for (i in expectedFaces.indices) {
            val expected = expectedFaces[i]
            val parsed = actualFaces[i]
            val expectedUvs = requireNotNull(expected.uvs)
            val actualUvs = requireNotNull(parsed.uvs)
            for (k in expected.indices.indices) {
                val v0 = expected.indices[k]
                val v1 = parsed.indices[k]
                val u = expectedUvs[v0 * 2]
                val v = expectedUvs[v0 * 2 + 1]
                assertEquals(if (i == 0) v * 0.5f + 0.2f else u, actualUvs[v1 * 2], 1e-4f)
                assertEquals(if (i == 0) -u * 2f - 0.3f else v, actualUvs[v1 * 2 + 1], 1e-4f)
            }
        }
    }

    @Test
    fun pbrFacesMapDiffuseBaseColorTextureEmissiveAndEmitLossyPbrWarnings() {
        val baseColorTexId = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
        val normalTexId = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444")
        val pbrFace0 = ResolvedPbr.resolve(
            base = GltfMaterial(
                baseColor = floatArrayOf(0.2f, 0.7f, 0.4f, 0.5f),
                metallicFactor = 0.8f,
                roughnessFactor = 0.25f,
                emissive = floatArrayOf(0.3f, 0.1f, 0.8f),
                alphaMode = AlphaMode.BLEND,
                textures = mapOf(TextureSlot.NORMAL to normalTexId),
            ),
            override = null,
        )
        val pbrFace1 = ResolvedPbr.resolve(
            base = GltfMaterial(
                baseColor = floatArrayOf(1f, 1f, 1f, 1f),
                metallicFactor = 0f,
                roughnessFactor = 1f,
                alphaMode = AlphaMode.MASK,
                doubleSided = true,
                textures = mapOf(TextureSlot.BASE_COLOR to baseColorTexId),
            ),
            override = null,
        )
        val pbrFace2Lossless = ResolvedPbr.resolve(
            base = GltfMaterial(
                baseColor = floatArrayOf(0.9f, 0.3f, 0.1f, 0.4f),
                metallicFactor = 0f,
                roughnessFactor = 1f,
                emissive = floatArrayOf(0f, 0f, 0f),
                alphaMode = AlphaMode.OPAQUE,
            ),
            override = null,
        )

        val node = PrimToColladaExporter.PrimExportNode(
            id = "pbr_box",
            name = "PbrBox",
            params = PrimParams(),
            pbrFaces = mapOf(
                0 to pbrFace0,
                1 to pbrFace1,
                2 to pbrFace2Lossless,
            ),
        )

        val preflightWarnings = PrimToColladaExporter.collectPbrWarnings(listOf(node))
        assertEquals(2, preflightWarnings.size)
        assertTrue(preflightWarnings[0].contains("face 0"))
        assertTrue(preflightWarnings[0].contains("metallic/roughness"))
        assertTrue(preflightWarnings[0].contains("normal map"))
        assertTrue(preflightWarnings[1].contains("face 1"))
        assertTrue(preflightWarnings[1].contains("MASK alpha mode"))
        assertTrue(preflightWarnings[1].contains("double-sided rendering"))

        val resolvedTextures = ArrayList<UUID>()
        val result = PrimToColladaExporter.exportNodes(
            nodes = listOf(node),
            options = PrimToColladaExporter.ColladaExportOptions(
                textureFileResolver = { id ->
                    val _ = resolvedTextures.add(id)
                    if (id == baseColorTexId) "textures/$id.png" else null
                },
            ),
        )
        val xml = result.daeBytes.toString(Charsets.UTF_8)

        assertEquals(listOf(baseColorTexId), resolvedTextures)
        assertTrue(xml.contains("<init_from>textures/$baseColorTexId.png</init_from>"))
        assertTrue(xml.contains("<diffuse><color sid=\"diffuse\">0.2 0.7 0.4 0.5</color></diffuse>"))
        assertTrue(xml.contains("<emission><color sid=\"emission\">0.3 0.1 0.8 1</color></emission>"))
        assertTrue(xml.contains("<diffuse><color sid=\"diffuse\">0.9 0.3 0.1 1</color></diffuse>"))
        assertTrue(result.summary.warnings.any { it.contains("face 0") && it.contains("normal map") })
        assertTrue(result.summary.warnings.any { it.contains("face 1") && it.contains("MASK alpha mode") })
        assertFalse(result.summary.warnings.any { it.contains("face 2") })
    }

    @Test
    fun exportLinksetLodPackageToDirectoryUsesCustomMeshResolverAndDecimatesWhenLowerLodMissing() {
        val sphereParams = PrimParams(pathCurve = 0x20, profileCurve = 5)
        val highSphere = PrimVolume.build(sphereParams, detail = MeshLod.primDetailForTier(3))
        val highSphereTris = highSphere.faces.sumOf { it.indices.size / 3 }
        val boxPrim = SimObject(
            localId = 9001L,
            fullId = UUID(0L, 9001L),
            position = Vec3.ZERO,
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
        )
        val boxTris = PrimVolume.build(boxPrim.params, detail = MeshLod.primDetailForTier(3))
            .faces
            .sumOf { it.indices.size / 3 }
        assertTrue("Sphere should have far more triangles than box", highSphereTris > boxTris * 4)

        // 1. Custom meshResolver returning the same high-LOD mesh for every detail (simulating missing lower LOD blocks)
        val singleLodDir = Files.createTempDirectory("collada_custom_single_lod_").toFile()
        try {
            val pkg = PrimToColladaExporter.exportLinksetLodPackageToDirectory(
                objects = listOf(boxPrim),
                outputDirectory = singleLodDir,
                meshResolver = { _, _ -> highSphere },
            )
            assertEquals(highSphereTris, pkg.highLod.summary.triangleCount)
            assertTrue(
                "mediumLod (${pkg.mediumLod.summary.triangleCount}) should decimate from custom mesh (< $highSphereTris)",
                pkg.mediumLod.summary.triangleCount < highSphereTris,
            )
            assertTrue(
                "mediumLod (${pkg.mediumLod.summary.triangleCount}) should not revert to 12-tri box",
                pkg.mediumLod.summary.triangleCount > boxTris,
            )
            assertTrue(pkg.lowLod.summary.triangleCount <= pkg.mediumLod.summary.triangleCount)
            assertTrue(pkg.lowestLod.summary.triangleCount <= pkg.lowLod.summary.triangleCount)
            assertTrue(pkg.physicsConvex.summary.triangleCount >= 4)
            assertTrue(requireNotNull(pkg.physicsConvex.summary.validation).diagnostics.isHealthy)
        } finally {
            val _ = singleLodDir.deleteRecursively()
        }

        // 2. Custom meshResolver returning distinct meshes per detail tier
        val multiLodDir = Files.createTempDirectory("collada_custom_multi_lod_").toFile()
        try {
            val queriedDetails = ArrayList<Int>()
            val pkg = PrimToColladaExporter.exportLinksetLodPackageToDirectory(
                objects = listOf(boxPrim),
                outputDirectory = multiLodDir,
                meshResolver = { _, detail ->
                    val _ = queriedDetails.add(detail)
                    PrimVolume.build(sphereParams, detail = detail)
                },
            )
            assertEquals(highSphereTris, pkg.highLod.summary.triangleCount)
            assertTrue(MeshLod.primDetailForTier(2) in queriedDetails)
            assertTrue(MeshLod.primDetailForTier(1) in queriedDetails)
            assertTrue(MeshLod.primDetailForTier(0) in queriedDetails)
            assertTrue(pkg.mediumLod.summary.triangleCount < pkg.highLod.summary.triangleCount)
            assertTrue(pkg.lowLod.summary.triangleCount < pkg.mediumLod.summary.triangleCount)
            assertTrue(pkg.lowestLod.summary.triangleCount < pkg.lowLod.summary.triangleCount)
        } finally {
            val _ = multiLodDir.deleteRecursively()
        }
    }

    @Test
    fun scaledPrimPreservesBoundsAcrossColladaConverterGlbAndEncoder() {
        val mesh = PrimVolume.build(PrimParams(), detail = 24)
        val result = PrimToColladaExporter.exportPrimMesh(
            mesh = mesh,
            name = "ScaledBox",
            scale = Vec3(2f, 3f, 4f),
        )

        // 1. Direct COLLADA parse (Z-up) preserves exact (2, 3, 4) meters.
        val daeModel = MeshUploadEncoder.parseCollada(result.daeBytes, "ScaledBox.dae")
        val daePkg = MeshUploadEncoder.encodeMultiLodPackage(daeModel)
        assertEquals(2f, daePkg.boundsSize[0], 1e-3f)
        assertEquals(3f, daePkg.boundsSize[1], 1e-3f)
        assertEquals(4f, daePkg.boundsSize[2], 1e-3f)

        // 2. ColladaToGltfConverter (default Z-up -> Y-up) emits a Y-up .glb (2, 4, 3), and
        // MeshUploadEncoder.parseGlb normalizes Y-up back to Z-up (2, 3, 4) for LLMesh upload.
        val gltfYUp = ColladaToGltfConverter.convert(result.daeBytes, "ScaledBox.dae")
        assertTrue(gltfYUp.diagnostics.isHealthy)
        assertFalse(MeshAnomalyType.REVERSED_NORMALS in gltfYUp.diagnostics.anomalies)
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in gltfYUp.diagnostics.anomalies)
        val rawGlbYUpPkg = MeshUploadEncoder.encodeMultiLodPackage(
            MeshUploadEncoder.parseGlb(gltfYUp.glbBytes, "ScaledBox.glb", convertYUpToZUp = false),
        )
        assertEquals(2f, rawGlbYUpPkg.boundsSize[0], 1e-3f)
        assertEquals(4f, rawGlbYUpPkg.boundsSize[1], 1e-3f)
        assertEquals(3f, rawGlbYUpPkg.boundsSize[2], 1e-3f)
        val glbYUpModel = MeshUploadEncoder.parseGlb(gltfYUp.glbBytes, "ScaledBox.glb")
        val glbYUpPkg = MeshUploadEncoder.encodeMultiLodPackage(glbYUpModel)
        assertEquals(2f, glbYUpPkg.boundsSize[0], 1e-3f)
        assertEquals(3f, glbYUpPkg.boundsSize[1], 1e-3f)
        assertEquals(4f, glbYUpPkg.boundsSize[2], 1e-3f)

        // 3. ColladaToGltfConverter with convertToYUp = false preserves exact (2, 3, 4) when parsed with convertYUpToZUp = false.
        val gltfZUp = ColladaToGltfConverter.convert(
            result.daeBytes,
            "ScaledBox.dae",
            options = ColladaToGltfOptions(convertToYUp = false, applyUnitScale = true),
        )
        val glbZUpModel = MeshUploadEncoder.parseGlb(gltfZUp.glbBytes, "ScaledBox.glb", convertYUpToZUp = false)
        val glbZUpPkg = MeshUploadEncoder.encodeMultiLodPackage(glbZUpModel)
        assertEquals(2f, glbZUpPkg.boundsSize[0], 1e-3f)
        assertEquals(3f, glbZUpPkg.boundsSize[1], 1e-3f)
        assertEquals(4f, glbZUpPkg.boundsSize[2], 1e-3f)
    }

    @Test
    fun multiPrimLinksetPreservesChildOffsetsAndRotationsAcrossParsers() {
        val rootRot = Quat.fromEulerDegrees(0f, 0f, 90f)
        val root = SimObject(
            localId = 500L,
            parentId = 0L,
            position = Vec3(10f, 20f, 30f),
            rotation = rootRot,
            scale = Vec3(4f, 2f, 1f),
            params = PrimParams(),
        )
        // Child at local offset (5, 0, 1) with +90 deg local yaw swaps its X/Y extents from (1, 3, 2) to (3, 1, 2).
        // Combined root [-2, 2] x [-1, 1] x [-0.5, 0.5] and child [3.5, 6.5] x [-0.5, 0.5] x [0, 2]
        // yields Z-up bounds [-2, 6.5] x [-1, 1] x [-0.5, 2] -> size (8.5, 2.0, 2.5).
        val child = SimObject(
            localId = 501L,
            parentId = 500L,
            position = Vec3(5f, 0f, 1f),
            rotation = Quat.fromEulerDegrees(0f, 0f, 90f),
            scale = Vec3(1f, 3f, 2f),
            params = PrimParams(),
        )

        val linksetRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(root, child),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = true,
            ),
        )

        val daeModel = MeshUploadEncoder.parseCollada(linksetRes.daeBytes, "Linkset.dae")
        val daeBounds = MeshUploadEncoder.computePhysicsConvexHull(daeModel.submeshes).boundsSize
        assertEquals(8.5f, daeBounds[0], 1e-3f)
        assertEquals(2.0f, daeBounds[1], 1e-3f)
        assertEquals(2.5f, daeBounds[2], 1e-3f)
        // A 2-box linkset has 12 distinct materials (6 per prim), exceeding single-prim SL 8-face limit.
        val daeFaceErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.encodeMultiLodPackage(daeModel)
        }
        assertTrue(daeFaceErr.message.orEmpty().contains("8-face"))

        // Verify child submeshes (second prim's 6 faces) are actually centered around (5, 0, 1), not origin.
        val childSubs = daeModel.submeshes.drop(daeModel.submeshes.size / 2)
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (sm in childSubs) {
            var i = 0
            while (i + 2 < sm.positions.size) {
                val x = sm.positions[i]
                val z = sm.positions[i + 2]
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (z < minZ) minZ = z
                if (z > maxZ) maxZ = z
                i += 3
            }
        }
        assertEquals(3.5f, minX, 1e-3f)
        assertEquals(6.5f, maxX, 1e-3f)
        assertEquals(0.0f, minZ, 1e-3f)
        assertEquals(2.0f, maxZ, 1e-3f)

        // Round-trip through ColladaToGltfConverter (Y-up) -> parseGlb (Z-up).
        val gltf = ColladaToGltfConverter.convert(linksetRes.daeBytes, "Linkset.dae")
        assertTrue(
            gltf.diagnostics.faceReports.all { it.windingMismatchTriangleCount == 0 && it.zeroOrNaNNormalCount == 0 },
        )
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in gltf.diagnostics.anomalies)
        val glbModel = MeshUploadEncoder.parseGlb(gltf.glbBytes, "Linkset.glb")
        val glbBounds = MeshUploadEncoder.computePhysicsConvexHull(glbModel.submeshes).boundsSize
        assertEquals(8.5f, glbBounds[0], 1e-3f)
        assertEquals(2.0f, glbBounds[1], 1e-3f)
        assertEquals(2.5f, glbBounds[2], 1e-3f)
        val glbFaceErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.encodeMultiLodPackage(glbModel)
        }
        assertTrue(glbFaceErr.message.orEmpty().contains("8-face"))
    }

    @Test
    fun translucentTexturedPrimEmitsTransparentAOneAndDiffuseTintAndRoundTrips() {
        val texId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val pngPayload = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        )
        val mesh = PrimVolume.build(PrimParams(), detail = 24)
        val textures = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = mapOf(
                0 to FaceAppearance(
                    textureId = texId,
                    color = floatArrayOf(0.25f, 0.5f, 0.75f, 0.4f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
            ),
        )
        val result = PrimToColladaExporter.exportPrimMesh(
            mesh = mesh,
            name = "GlassSign",
            textures = textures,
            options = PrimToColladaExporter.ColladaExportOptions(
                assetName = "GlassSign",
                textureFileResolver = { id -> if (id == texId) "textures/glass.png" else null },
            ),
        )
        val daeXml = result.daeBytes.toString(Charsets.UTF_8)
        assertTrue(
            "Expected <transparent opaque=\"A_ONE\"><color>0 0 0 1</color></transparent> in exported DAE",
            daeXml.contains("<transparent opaque=\"A_ONE\"><color>0 0 0 1</color></transparent>"),
        )
        assertTrue(
            "Expected <transparency><float sid=\"transparency\">0.4</float></transparency>",
            daeXml.contains("<transparency><float sid=\"transparency\">0.4</float></transparency>"),
        )
        assertTrue(
            "Expected <diffuse_tint> in <extra> for textured face",
            daeXml.contains("<diffuse_tint><color sid=\"diffuse_tint\">0.25 0.5 0.75 0.4</color></diffuse_tint>"),
        )

        val doc = ColladaDomParser.parseDocument(result.daeBytes)
        val materialTable = ColladaDomParser.parseMaterials(doc)
        assertEquals(1, materialTable.images.size)
        assertEquals("textures/glass.png", materialTable.images[0].initFrom)
        val glassMat = materialTable.materials[0]
        assertEquals(0, glassMat.textureIndex)
        assertEquals(0.25f, glassMat.baseColorFactor[0], 1e-3f)
        assertEquals(0.5f, glassMat.baseColorFactor[1], 1e-3f)
        assertEquals(0.75f, glassMat.baseColorFactor[2], 1e-3f)
        assertEquals(0.4f, glassMat.baseColorFactor[3], 1e-3f)

        val gltf = ColladaToGltfConverter.convert(
            daeBytes = result.daeBytes,
            fileName = "GlassSign.dae",
            imageResolver = { path -> if (path == "textures/glass.png") pngPayload else null },
        )
        assertTrue(gltf.gltfJson.contains("\"alphaMode\": \"BLEND\""))
        assertTrue(gltf.gltfJson.contains("\"baseColorTexture\""))
        val extracted = MeshUploadEncoder.extractEmbeddedTexturesFromGltf(gltf.glbBytes, "GlassSign.glb")
        assertEquals(1, extracted.size)
        assertTrue(pngPayload.contentEquals(extracted[0]))
    }

    @Test
    fun singlePrimExportInvokesMeshResolverOncePerTier() {
        val sphereParams = PrimParams(pathCurve = 0x20, profileCurve = 5)
        val prim = SimObject(
            localId = 9101L,
            fullId = UUID(0L, 9101L),
            position = Vec3.ZERO,
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
        )

        // Single-file export invokes meshResolver once (Pass 1 reuses resolved PrimMesh in Pass 2).
        var singleCalls = 0
        val singleResult = PrimToColladaExporter.exportLinkset(
            objects = listOf(prim),
            meshResolver = { _, detail ->
                singleCalls++
                PrimVolume.build(sphereParams, detail = detail)
            },
        )
        assertEquals(1, singleCalls)
        assertTrue(singleResult.summary.triangleCount > 0)

        // 4-LOD package export invokes meshResolver once per LOD tier (4 total calls).
        val callsByDetail = LinkedHashMap<Int, Int>()
        val outDir = Files.createTempDirectory("collada_single_prim_lod_").toFile()
        try {
            val pkg = PrimToColladaExporter.exportLinksetLodPackageToDirectory(
                objects = listOf(prim),
                outputDirectory = outDir,
                meshResolver = { _, detail ->
                    callsByDetail[detail] = (callsByDetail[detail] ?: 0) + 1
                    PrimVolume.build(sphereParams, detail = detail)
                },
            )
            assertEquals(4, callsByDetail.size)
            for (tier in 0..3) {
                val detail = MeshLod.primDetailForTier(tier)
                assertEquals("Expected single call for tier $tier (detail=$detail)", 1, callsByDetail[detail])
            }
            assertTrue(pkg.highLod.summary.triangleCount > pkg.mediumLod.summary.triangleCount)
            assertTrue(pkg.mediumLod.summary.triangleCount > pkg.lowLod.summary.triangleCount)
            assertTrue(pkg.lowLod.summary.triangleCount > pkg.lowestLod.summary.triangleCount)
        } finally {
            val _ = outDir.deleteRecursively()
        }
    }

    @Test
    fun multiPrimLodStreamingDecimatesSingleLodCustomMeshesLazilyWithoutPrebuildingAllNodes() {
        val sphereParams = PrimParams(pathCurve = 0x20, profileCurve = 5)
        val highSphere = PrimVolume.build(sphereParams, detail = MeshLod.primDetailForTier(3))
        val highSphereTris = highSphere.faces.sumOf { it.indices.size / 3 }
        val primA = SimObject(
            localId = 9201L,
            fullId = UUID(0L, 9201L),
            position = Vec3.ZERO,
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
        )
        val primB = SimObject(
            localId = 9202L,
            fullId = UUID(0L, 9202L),
            position = Vec3(2f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
        )

        // Single-LOD custom resolver: returns highSphere for every detail, forcing fallback decimation.
        // Because high-LOD meshes are not retained in carriedMeshes, medium_lod fetches highDetail on demand
        // to decimate, then carries only the decimated mesh across Pass 2 and into low/lowest tiers.
        val outDir = Files.createTempDirectory("collada_lazy_single_lod_").toFile()
        try {
            val singleLodCalls = ArrayList<Pair<Long, Int>>()
            val pkg = PrimToColladaExporter.exportLinksetLodPackageToDirectory(
                objects = listOf(primA, primB),
                outputDirectory = outDir,
                meshResolver = { obj, detail ->
                    val _ = singleLodCalls.add(obj.localId to detail)
                    highSphere
                },
            )
            assertEquals(highSphereTris * 2, pkg.highLod.summary.triangleCount)
            assertTrue(pkg.mediumLod.summary.triangleCount < pkg.highLod.summary.triangleCount)
            assertTrue(pkg.lowLod.summary.triangleCount <= pkg.mediumLod.summary.triangleCount)
            assertTrue(pkg.lowestLod.summary.triangleCount <= pkg.lowLod.summary.triangleCount)
            assertTrue(pkg.physicsConvex.summary.triangleCount >= 8)
            // During medium_lod, fallback decimation retains the decimated mesh in nextCarried so Pass 2
            // reuses it; therefore each prim's medDetail should only be queried once (in Pass 1).
            val medDetail = MeshLod.primDetailForTier(2)
            assertEquals(1, singleLodCalls.count { it == (primA.localId to medDetail) })
            assertEquals(1, singleLodCalls.count { it == (primB.localId to medDetail) })
            // In-memory exportLinksetLodPackage matches directory streaming monotonically.
            val memPkg = PrimToColladaExporter.exportLinksetLodPackage(
                objects = listOf(primA, primB),
                meshResolver = { _, _ -> highSphere },
            )
            assertEquals(pkg.highLod.summary.triangleCount, memPkg.highLod.summary.triangleCount)
            assertEquals(pkg.mediumLod.summary.triangleCount, memPkg.mediumLod.summary.triangleCount)
            assertEquals(pkg.lowLod.summary.triangleCount, memPkg.lowLod.summary.triangleCount)
            assertEquals(pkg.lowestLod.summary.triangleCount, memPkg.lowestLod.summary.triangleCount)
        } finally {
            val _ = outDir.deleteRecursively()
        }
    }

    @Test
    fun exportLodPackageOmitsEmptyPrimFromPhysicsConvexHull() {
        val validNode = PrimToColladaExporter.PrimExportNode(
            id = "valid_box",
            name = "ValidBox",
            params = PrimParams(),
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 2f, 3f),
            localId = 9001L,
            parentId = 0L,
        )
        val emptyNode = PrimToColladaExporter.PrimExportNode(
            id = "empty_child",
            name = "EmptyChild",
            mesh = PrimMesh(emptyList()),
            params = null,
            position = Vec3(2f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            localId = 9002L,
            parentId = 9001L,
        )

        val pkg = PrimToColladaExporter.exportLodPackage(
            nodes = listOf(validNode, emptyNode),
            options = PrimToColladaExporter.ColladaExportOptions(assetName = "LinksetWithEmptyPrim"),
        )

        assertEquals(1, pkg.highLod.summary.geometryCount)
        assertEquals(1, pkg.physicsConvex.summary.geometryCount)

        val physDoc = ColladaDomParser.parseDocument(pkg.physicsConvex.daeBytes)
        assertEquals(1, physDoc.getElementsByTagName("geometry").length)
        val physXml = pkg.physicsConvex.daeBytes.toString(Charsets.UTF_8)
        assertFalse("Empty prim must not appear in physics_convex.dae", physXml.contains("EmptyChild"))

        val physValidation = requireNotNull(pkg.physicsConvex.summary.validation)
        assertTrue(physValidation.diagnostics.isHealthy)
        assertTrue(physValidation.diagnostics.faceReports.all { it.degenerateTriangleCount == 0 })

        val domValidation = PrimToColladaExporter.validateCollada(
            pkg.physicsConvex.daeBytes,
            assetName = "LinksetWithEmptyPrim_physics",
            lod = "physics_convex",
        )
        assertTrue(domValidation.diagnostics.isHealthy)
        assertTrue(domValidation.diagnostics.faceReports.all { it.degenerateTriangleCount == 0 })
    }

    @Test
    fun exportLodPackageToDirectoryOmitsEmptyPrimFromPhysicsConvexHull() {
        val validNode = PrimToColladaExporter.PrimExportNode(
            id = "valid_cyl",
            name = "ValidCylinder",
            params = PrimParams(pathCurve = 0x10, profileCurve = 0),
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 2f),
            localId = 9101L,
            parentId = 0L,
        )
        val emptyNode = PrimToColladaExporter.PrimExportNode(
            id = "empty_child_dir",
            name = "EmptyChildDir",
            mesh = PrimMesh(emptyList()),
            params = null,
            position = Vec3(3f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            localId = 9102L,
            parentId = 9101L,
        )

        val outDir = Files.createTempDirectory("linkpoint_empty_prim_lod_").toFile()
        try {
            val pkg = PrimToColladaExporter.exportLodPackageToDirectory(
                nodes = listOf(validNode, emptyNode),
                outputDirectory = outDir,
                options = PrimToColladaExporter.ColladaExportOptions(assetName = "DiskLinksetWithEmptyPrim"),
            )

            assertEquals(1, pkg.highLod.summary.geometryCount)
            assertEquals(1, pkg.physicsConvex.summary.geometryCount)

            val physBytes = pkg.physicsConvex.file.readBytes()
            val physDoc = ColladaDomParser.parseDocument(physBytes)
            assertEquals(1, physDoc.getElementsByTagName("geometry").length)
            assertFalse(
                "Empty prim must not appear in physics_convex.dae on disk",
                physBytes.toString(Charsets.UTF_8).contains("EmptyChildDir"),
            )

            val inlineDiag = requireNotNull(pkg.physicsConvex.summary.validation).diagnostics
            assertTrue(inlineDiag.isHealthy)
            assertTrue(inlineDiag.faceReports.all { it.degenerateTriangleCount == 0 })

            val domValidation = PrimToColladaExporter.validateCollada(
                physBytes,
                assetName = "DiskLinksetWithEmptyPrim_physics",
                lod = "physics_convex",
            )
            assertTrue(domValidation.diagnostics.isHealthy)
            assertTrue(domValidation.diagnostics.faceReports.all { it.degenerateTriangleCount == 0 })
        } finally {
            val _ = outDir.deleteRecursively()
        }
    }

    @Test
    fun computePhysicsConvexHullGuardsEmptyAndNonFiniteVertices() {
        val emptyHull = MeshUploadEncoder.computePhysicsConvexHull(emptyList())
        assertTrue(emptyHull.min.all { it.isFinite() })
        assertTrue(emptyHull.max.all { it.isFinite() })
        assertTrue(emptyHull.boundsSize.all { it.isFinite() && it > 0f })
        assertEquals(0f, emptyHull.min[0], 0f)
        assertEquals(0f, emptyHull.min[1], 0f)
        assertEquals(0f, emptyHull.min[2], 0f)
        assertEquals(1e-4f, emptyHull.max[0], 1e-7f)
        assertEquals(1e-4f, emptyHull.max[1], 1e-7f)
        assertEquals(1e-4f, emptyHull.max[2], 1e-7f)
        assertTrue(emptyHull.vertices.size >= 4)
        assertTrue(emptyHull.vertices.all { v -> v.all { it.isFinite() } })

        val nonFiniteOnly = MeshUploadEncoder.SubmeshInput(
            name = "non_finite",
            positions = floatArrayOf(
                Float.NaN, 0f, 0f,
                Float.POSITIVE_INFINITY, 1f, 2f,
                0f, Float.NEGATIVE_INFINITY, 3f,
            ),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val nonFiniteHull = MeshUploadEncoder.computePhysicsConvexHull(listOf(nonFiniteOnly))
        assertTrue(nonFiniteHull.min.all { it.isFinite() })
        assertTrue(nonFiniteHull.max.all { it.isFinite() })
        assertTrue(nonFiniteHull.boundsSize.all { it.isFinite() && it > 0f })
        assertEquals(0f, nonFiniteHull.min[0], 0f)
        assertEquals(1e-4f, nonFiniteHull.max[0], 1e-7f)
        assertTrue(nonFiniteHull.vertices.all { v -> v.all { it.isFinite() } })

        // Mixed finite + non-finite vertices should ignore non-finite ones and bound the finite ones.
        val mixed = MeshUploadEncoder.SubmeshInput(
            name = "mixed",
            positions = floatArrayOf(
                Float.NaN, 100f, 100f,
                -1f, -2f, -3f,
                4f, 5f, 6f,
                Float.POSITIVE_INFINITY, 0f, 0f,
            ),
            normals = FloatArray(12) { if (it % 3 == 2) 1f else 0f },
            uvs = FloatArray(8),
            indices = intArrayOf(0, 1, 2),
        )
        val mixedHull = MeshUploadEncoder.computePhysicsConvexHull(listOf(mixed))
        assertEquals(-1f, mixedHull.min[0], 1e-5f)
        assertEquals(-2f, mixedHull.min[1], 1e-5f)
        assertEquals(-3f, mixedHull.min[2], 1e-5f)
        assertEquals(4f, mixedHull.max[0], 1e-5f)
        assertEquals(5f, mixedHull.max[1], 1e-5f)
        assertEquals(6f, mixedHull.max[2], 1e-5f)
        assertTrue(mixedHull.vertices.all { v -> v.all { it.isFinite() } })

        // buildPhysicsHullPrimMesh returns null for empty or all-non-finite source meshes.
        assertNull(buildPhysicsHullPrimMesh(PrimMesh(emptyList()), "EmptyPrim"))
        val nonFiniteMesh = PrimMesh(
            listOf(
                MeshFace(
                    faceIndex = 0,
                    positions = nonFiniteOnly.positions,
                    normals = nonFiniteOnly.normals,
                    uvs = nonFiniteOnly.uvs,
                    indices = nonFiniteOnly.indices,
                ),
            ),
        )
        assertNull(buildPhysicsHullPrimMesh(nonFiniteMesh, "NonFinitePrim"))
    }

    @Test
    fun validationRejectsAllDegenerateFaces() {
        // All vertices collapsed to (0, 0, 0) with valid unit normals: zero-area degenerate triangle.
        val collapsedFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val collapsedMesh = PrimMesh(listOf(collapsedFace))

        val inlineErr = assertThrows(IllegalStateException::class.java) {
            val _ = PrimToColladaExporter.exportPrimMesh(
                mesh = collapsedMesh,
                name = "CollapsedPrim",
            )
        }
        assertTrue(
            "Expected degenerate triangles validation error, got: ${inlineErr.message}",
            inlineErr.message.orEmpty().contains("degenerate triangles"),
        )

        // Exporting with ValidationMode.NONE succeeds, and validateCollada must reject the same COLLADA bytes.
        val unvalidated = PrimToColladaExporter.exportPrimMesh(
            mesh = collapsedMesh,
            name = "CollapsedPrim",
            options = PrimToColladaExporter.ColladaExportOptions(
                assetName = "CollapsedPrim",
                validationMode = PrimToColladaExporter.ValidationMode.NONE,
            ),
        )
        val domErr = assertThrows(IllegalStateException::class.java) {
            val _ = PrimToColladaExporter.validateCollada(unvalidated.daeBytes, assetName = "CollapsedPrim")
        }
        assertTrue(
            "Expected degenerate triangles validation error from validateCollada, got: ${domErr.message}",
            domErr.message.orEmpty().contains("degenerate triangles"),
        )
    }

    @Test
    fun computeWorldTransformsAndResolveRootIndicesGuardSelfParentedPrim() {
        val rotZ90 = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (kotlin.math.PI / 2).toFloat())
        val selfParented = PrimToColladaExporter.PrimExportNode(
            id = "self",
            name = "Self",
            localId = 10L,
            parentId = 10L,
            position = Vec3(2f, -3f, 4f),
            rotation = rotZ90,
        )

        val transforms = computeWorldTransforms(listOf(selfParented))
        val roots = resolveRootNodeIndices(listOf(selfParented))

        assertEquals(listOf(0), roots.toList())
        assertVec3Equals(Vec3(2f, -3f, 4f), transforms[0].first)
        assertQuatEquivalent(rotZ90.normalized(), transforms[0].second)
    }

    @Test
    fun computeWorldTransformsAndResolveRootIndicesGuardTwoNodeCycle() {
        val rotZ90 = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (kotlin.math.PI / 2).toFloat())
        val standalone = PrimToColladaExporter.PrimExportNode(
            id = "solo",
            name = "Solo",
            localId = 100L,
            parentId = 0L,
            position = Vec3(5f, 0f, 0f),
        )
        val nodeA = PrimToColladaExporter.PrimExportNode(
            id = "a",
            name = "A",
            localId = 800L,
            parentId = 801L,
            position = Vec3(1f, 0f, 0f),
            rotation = rotZ90,
        )
        val nodeB = PrimToColladaExporter.PrimExportNode(
            id = "b",
            name = "B",
            localId = 801L,
            parentId = 800L,
            position = Vec3(0f, 2f, 0f),
            rotation = rotZ90,
        )
        val nodes = listOf(standalone, nodeA, nodeB)

        val transforms = computeWorldTransforms(nodes)
        val roots = resolveRootNodeIndices(nodes)

        // Both cycle members share the canonical minimum index in the cycle (1), not 0 or distinct indices.
        assertEquals(listOf(0, 1, 1), roots.toList())

        val rotZ180 = (rotZ90 * rotZ90).normalized()
        // A applies B once: B.pos + rotZ90(A.pos) = (0, 2, 0) + (0, 1, 0) = (0, 3, 0).
        assertVec3Equals(Vec3(0f, 3f, 0f), transforms[1].first)
        assertQuatEquivalent(rotZ180, transforms[1].second)
        // B applies A once: A.pos + rotZ90(B.pos) = (1, 0, 0) + (-2, 0, 0) = (-1, 0, 0).
        assertVec3Equals(Vec3(-1f, 0f, 0f), transforms[2].first)
        assertQuatEquivalent(rotZ180, transforms[2].second)
    }

    @Test
    fun computeWorldTransformsAndResolveRootIndicesGuardThreeNodeCycle() {
        val nodeA = PrimToColladaExporter.PrimExportNode(
            id = "a",
            name = "A",
            localId = 10L,
            parentId = 20L,
            position = Vec3(1f, 0f, 0f),
        )
        val nodeB = PrimToColladaExporter.PrimExportNode(
            id = "b",
            name = "B",
            localId = 20L,
            parentId = 30L,
            position = Vec3(0f, 2f, 0f),
        )
        val nodeC = PrimToColladaExporter.PrimExportNode(
            id = "c",
            name = "C",
            localId = 30L,
            parentId = 10L,
            position = Vec3(0f, 0f, 3f),
        )
        val nodes = listOf(nodeA, nodeB, nodeC)

        val transforms = computeWorldTransforms(nodes)
        val roots = resolveRootNodeIndices(nodes)

        assertEquals(listOf(0, 0, 0), roots.toList())
        for (i in nodes.indices) {
            assertVec3Equals(Vec3(1f, 2f, 3f), transforms[i].first)
            assertQuatEquivalent(Quat.IDENTITY, transforms[i].second)
        }
    }

    @Test
    fun computeWorldTransformsAndResolveRootIndicesHandleChildAttachedToCycle() {
        // Place a child with localId == 0L at index 0 (lower than cycle indices 1 and 2)
        // to verify non-cycle tail exclusion and nodeIdx-based cycle tracking.
        val childWithZeroId = PrimToColladaExporter.PrimExportNode(
            id = "child",
            name = "Child",
            localId = 0L,
            parentId = 800L,
            position = Vec3(0f, 0f, 5f),
        )
        val cycleA = PrimToColladaExporter.PrimExportNode(
            id = "cycleA",
            name = "CycleA",
            localId = 800L,
            parentId = 801L,
            position = Vec3(1f, 0f, 0f),
        )
        val cycleB = PrimToColladaExporter.PrimExportNode(
            id = "cycleB",
            name = "CycleB",
            localId = 801L,
            parentId = 800L,
            position = Vec3(0f, 2f, 0f),
        )
        val nodes = listOf(childWithZeroId, cycleA, cycleB)

        val transforms = computeWorldTransforms(nodes)
        val roots = resolveRootNodeIndices(nodes)

        assertEquals(listOf(1, 1, 1), roots.toList())
        assertVec3Equals(Vec3(1f, 2f, 5f), transforms[0].first)
        assertVec3Equals(Vec3(1f, 2f, 0f), transforms[1].first)
        assertVec3Equals(Vec3(1f, 2f, 0f), transforms[2].first)
    }

    @Test
    fun computeWorldTransformsAndResolveRootIndicesPreserveNormalAcyclicChains() {
        val rotZ90 = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (kotlin.math.PI / 2).toFloat())
        val root = PrimToColladaExporter.PrimExportNode(
            id = "root",
            name = "Root",
            localId = 1L,
            parentId = 0L,
            position = Vec3(10f, 0f, 0f),
            rotation = rotZ90,
        )
        val mid = PrimToColladaExporter.PrimExportNode(
            id = "mid",
            name = "Mid",
            localId = 2L,
            parentId = 1L,
            position = Vec3(2f, 0f, 0f),
            rotation = rotZ90,
        )
        val leaf = PrimToColladaExporter.PrimExportNode(
            id = "leaf",
            name = "Leaf",
            localId = 3L,
            parentId = 2L,
            position = Vec3(3f, 0f, 0f),
            rotation = Quat.IDENTITY,
        )
        val nodes = listOf(leaf, root, mid)

        val transforms = computeWorldTransforms(nodes)
        val roots = resolveRootNodeIndices(nodes)

        assertEquals(listOf(1, 1, 1), roots.toList())
        // Root world: (10, 0, 0), rotZ90.
        assertVec3Equals(Vec3(10f, 0f, 0f), transforms[1].first)
        assertQuatEquivalent(rotZ90.normalized(), transforms[1].second)
        // Mid world: (10, 0, 0) + rotZ90((2, 0, 0)) = (10, 2, 0), rotZ180.
        assertVec3Equals(Vec3(10f, 2f, 0f), transforms[2].first)
        assertQuatEquivalent((rotZ90 * rotZ90).normalized(), transforms[2].second)
        // Leaf world: mid-local (2, 0, 0) + rotZ90((3, 0, 0)) = (2, 3, 0);
        // root-world (10, 0, 0) + rotZ90((2, 3, 0)) = (7, 2, 0), rotZ180.
        assertVec3Equals(Vec3(7f, 2f, 0f), transforms[0].first)
        assertQuatEquivalent((rotZ90 * rotZ90).normalized(), transforms[0].second)
    }

    @Test
    fun meshLodMapsPrimDetailStepsToFoliageDetailTiers() {
        assertEquals(0, MeshLod.detailTierForPrimDetail(6))
        assertEquals(1, MeshLod.detailTierForPrimDetail(10))
        assertEquals(2, MeshLod.detailTierForPrimDetail(16))
        assertEquals(3, MeshLod.detailTierForPrimDetail(24))
        // Boundary / custom detail counts clamp monotonically into 0..3.
        assertEquals(0, MeshLod.detailTierForPrimDetail(2))
        assertEquals(1, MeshLod.detailTierForPrimDetail(8))
        assertEquals(2, MeshLod.detailTierForPrimDetail(12))
        assertEquals(3, MeshLod.detailTierForPrimDetail(32))
    }

    @Test
    fun exportLinksetAndWriterDispatchFoliageWithSpeciesDefaultTintsAndValidDiagnostics() {
        val treeObj = SimObject(
            localId = 9001L,
            fullId = UUID(0L, 9001L),
            pcode = PCode.TREE,
            treeSpecies = 1, // Oak
            position = Vec3(10f, 20f, 25f),
            scale = Vec3(3f, 3f, 5f),
            rotation = Quat.IDENTITY,
            textures = null,
        )
        val newTreeObj = SimObject(
            localId = 9002L,
            fullId = UUID(0L, 9002L),
            pcode = PCode.NEW_TREE,
            treeSpecies = 6, // Palm
            position = Vec3(16f, 20f, 25f),
            scale = Vec3(3f, 3f, 6f),
            rotation = Quat.IDENTITY,
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = FaceAppearance.BLANK_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        )
        val grassObj = SimObject(
            localId = 9003L,
            fullId = UUID(0L, 9003L),
            pcode = PCode.GRASS,
            treeSpecies = 0, // Grass 0
            position = Vec3(12f, 24f, 22f),
            scale = Vec3(4f, 4f, 1f),
            rotation = Quat.IDENTITY,
            textures = null,
        )

        val objects = listOf(treeObj, newTreeObj, grassObj)
        val expectedTreeFaces = FoliageMeshGenerator.build(treeObj, detailTier = 3, heightmap = null)
        val expectedNewTreeFaces = FoliageMeshGenerator.build(newTreeObj, detailTier = 3, heightmap = null)
        val expectedGrassFaces = FoliageMeshGenerator.build(grassObj, detailTier = 3, heightmap = null)
        val expectedFaceCount = expectedTreeFaces.size + expectedNewTreeFaces.size + expectedGrassFaces.size
        val expectedTriCount = (expectedTreeFaces + expectedNewTreeFaces + expectedGrassFaces).sumOf { it.indices.size / 3 }
        assertEquals(2, expectedTreeFaces.size)
        assertEquals(2, expectedNewTreeFaces.size)
        assertEquals(1, expectedGrassFaces.size)
        assertEquals(5, expectedFaceCount)

        val linksetResult = PrimToColladaExporter.exportLinkset(
            objects = objects,
            options = PrimToColladaExporter.ColladaExportOptions(
                assetName = "FoliageLinkset",
                validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
            ),
        )
        val doc = ColladaDomParser.parseDocument(linksetResult.daeBytes)
        val parsed = ColladaDomParser.parseGeometries(doc)
        assertEquals(expectedFaceCount, parsed.size)
        assertEquals(expectedTriCount, parsed.sumOf { it.indices.size / 3 })
        assertEquals(expectedFaceCount, linksetResult.summary.faceCount)
        assertEquals(expectedTriCount, linksetResult.summary.triangleCount)
        val validation = requireNotNull(linksetResult.summary.validation)
        assertTrue(validation.diagnostics.isHealthy)
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in validation.diagnostics.anomalies)
        assertFalse(MeshAnomalyType.REVERSED_NORMALS in validation.diagnostics.anomalies)

        // Verify species default tints (trunk & canopy for trees, grass color for grass) are preserved.
        val gltf = ColladaToGltfConverter.convert(linksetResult.daeBytes, "FoliageLinkset.dae")
        assertEquals(expectedFaceCount, gltf.materials.size)
        val oakSpec = FoliageMeshGenerator.treeSpecies(1)
        val palmSpec = FoliageMeshGenerator.treeSpecies(6)
        val grassSpec = FoliageMeshGenerator.grassSpecies(0)
        assertEquals(oakSpec.trunkColor[0], gltf.materials[0].baseColorFactor[0], 1e-3f)
        assertEquals(oakSpec.trunkColor[1], gltf.materials[0].baseColorFactor[1], 1e-3f)
        assertEquals(oakSpec.trunkColor[2], gltf.materials[0].baseColorFactor[2], 1e-3f)
        assertEquals(oakSpec.foliageColor[0], gltf.materials[1].baseColorFactor[0], 1e-3f)
        assertEquals(oakSpec.foliageColor[1], gltf.materials[1].baseColorFactor[1], 1e-3f)
        assertEquals(oakSpec.foliageColor[2], gltf.materials[1].baseColorFactor[2], 1e-3f)
        assertEquals(palmSpec.trunkColor[0], gltf.materials[2].baseColorFactor[0], 1e-3f)
        assertEquals(palmSpec.foliageColor[1], gltf.materials[3].baseColorFactor[1], 1e-3f)
        assertEquals(grassSpec.grassColor[0], gltf.materials[4].baseColorFactor[0], 1e-3f)
        assertEquals(grassSpec.grassColor[1], gltf.materials[4].baseColorFactor[1], 1e-3f)
        assertEquals(grassSpec.grassColor[2], gltf.materials[4].baseColorFactor[2], 1e-3f)

        // Verify streaming exportLinksetToWriter produces identical non-box foliage geometry.
        val sw = StringWriter()
        val writerSummary = PrimToColladaExporter.exportLinksetToWriter(
            objects = objects,
            writer = sw,
            options = PrimToColladaExporter.ColladaExportOptions(assetName = "FoliageWriter"),
        )
        assertEquals(expectedFaceCount, writerSummary.faceCount)
        assertEquals(expectedTriCount, writerSummary.triangleCount)
        val writerValidation = PrimToColladaExporter.validateCollada(
            sw.toString().toByteArray(Charsets.UTF_8),
            assetName = "FoliageWriter",
        )
        assertEquals(expectedFaceCount, writerValidation.parsedPrimitiveCount)
        assertEquals(expectedTriCount, writerValidation.totalTriangles)
        assertTrue(writerValidation.diagnostics.isHealthy)
    }

    @Test
    fun exportLinksetLodPackageAndDirectoryUseNativeFoliageDetailTiersAndPhysicsHull() {
        val treeObj = SimObject(
            localId = 9101L,
            fullId = UUID(0L, 9101L),
            pcode = PCode.TREE,
            treeSpecies = 0, // Pine
            position = Vec3(0f, 0f, 0f),
            scale = Vec3(3f, 3f, 5f),
            rotation = Quat.IDENTITY,
        )
        val newTreeObj = SimObject(
            localId = 9102L,
            fullId = UUID(0L, 9102L),
            pcode = PCode.NEW_TREE,
            treeSpecies = 1, // Oak
            position = Vec3(5f, 0f, 0f),
            scale = Vec3(3f, 3f, 5f),
            rotation = Quat.IDENTITY,
        )
        val grassObj = SimObject(
            localId = 9103L,
            fullId = UUID(0L, 9103L),
            pcode = PCode.GRASS,
            treeSpecies = 0,
            position = Vec3(2f, 4f, 0f),
            scale = Vec3(4f, 4f, 1f),
            rotation = Quat.IDENTITY,
        )
        val objects = listOf(treeObj, newTreeObj, grassObj)
        val expectedTrisByTier = (0..3).associateWith { tier ->
            objects.sumOf { obj ->
                FoliageMeshGenerator.build(obj, detailTier = tier, heightmap = null)
                    .sumOf { it.indices.size / 3 }
            }
        }
        assertTrue(expectedTrisByTier.getValue(3) > expectedTrisByTier.getValue(2))
        assertTrue(expectedTrisByTier.getValue(2) > expectedTrisByTier.getValue(1))
        assertTrue(expectedTrisByTier.getValue(1) > expectedTrisByTier.getValue(0))

        val pkg = PrimToColladaExporter.exportLinksetLodPackage(
            objects = objects,
            options = PrimToColladaExporter.ColladaExportOptions(
                assetName = "FoliageLodPkg",
                validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
            ),
        )
        assertEquals(expectedTrisByTier.getValue(3), pkg.highLod.summary.triangleCount)
        assertEquals(expectedTrisByTier.getValue(2), pkg.mediumLod.summary.triangleCount)
        assertEquals(expectedTrisByTier.getValue(1), pkg.lowLod.summary.triangleCount)
        assertEquals(expectedTrisByTier.getValue(0), pkg.lowestLod.summary.triangleCount)
        assertEquals(5, pkg.highLod.summary.faceCount)
        assertTrue(pkg.physicsConvex.daeBytes.isNotEmpty())
        assertTrue(pkg.physicsConvex.summary.triangleCount > 0)
        for ((name, res) in pkg.entriesByName()) {
            val validation = requireNotNull(res.summary.validation) { "$name missing validation" }
            assertTrue("$name diagnostics unhealthy: ${validation.diagnostics.summaryMessage}", validation.diagnostics.isHealthy)
        }

        val tempDir = Files.createTempDirectory("foliage_lod_dir_").toFile()
        try {
            val dirPkg = PrimToColladaExporter.exportLinksetLodPackageToDirectory(
                objects = objects,
                outputDirectory = tempDir,
                options = PrimToColladaExporter.ColladaExportOptions(
                    assetName = "FoliageLodDir",
                    validationMode = PrimToColladaExporter.ValidationMode.DOM_ROUND_TRIP,
                ),
            )
            assertEquals(expectedTrisByTier.getValue(3), dirPkg.highLod.summary.triangleCount)
            assertEquals(expectedTrisByTier.getValue(2), dirPkg.mediumLod.summary.triangleCount)
            assertEquals(expectedTrisByTier.getValue(1), dirPkg.lowLod.summary.triangleCount)
            assertEquals(expectedTrisByTier.getValue(0), dirPkg.lowestLod.summary.triangleCount)
            assertTrue(dirPkg.physicsConvex.file.isFile && dirPkg.physicsConvex.file.length() > 0L)
            assertTrue(dirPkg.physicsConvex.summary.triangleCount > 0)
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun partialExportWithOmittedRotatedRootPreservesWorldTransformsAndLinksetRoot() {
        val rot90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val rot45Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 4.0).toFloat())
        val omittedRoot = PrimToColladaExporter.AncestorTransform(
            localId = 100L,
            parentId = 0L,
            position = Vec3(10f, 20f, 30f),
            rotation = rot90Z,
        )
        val childA = SimObject(
            localId = 101L,
            parentId = 100L,
            position = Vec3(2f, 0f, 1f), // Rotated +90 deg Z -> (0, 2, 1) -> world (10, 22, 31)
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val childB = SimObject(
            localId = 102L,
            parentId = 100L,
            position = Vec3(0f, 3f, -1f), // Rotated +90 deg Z -> (-3, 0, -1) -> world (7, 20, 29)
            rotation = rot45Z,
            scale = Vec3(1f, 0.5f, 2f),
            params = PrimParams(pathCurve = 0x10, profileCurve = 0),
        )
        val ancestors = mapOf(omittedRoot.localId to omittedRoot)

        // 1. LOCAL_HIERARCHY, uncentered: shared linkset_root carries omitted root world transform.
        val localUncentered = PrimToColladaExporter.exportLinkset(
            objects = listOf(childA, childB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = false,
                ancestorTransforms = ancestors,
            ),
        )
        assertEquals(2, localUncentered.summary.geometryCount)
        val uncenteredXml = localUncentered.daeBytes.toString(Charsets.UTF_8)
        assertFalse("Omitted root geometry must not be exported", uncenteredXml.contains("prim_100"))
        val uncenteredDoc = ColladaDomParser.parseDocument(localUncentered.daeBytes)
        val uncenteredScene = uncenteredDoc.getElementsByTagName("visual_scene").item(0) as Element
        val uncenteredTop = XmlSupport.childElementsByTag(uncenteredScene, "node")
        assertEquals(1, uncenteredTop.size)
        val rootFrame = uncenteredTop[0]
        assertEquals("linkset_root", rootFrame.getAttribute("id"))
        assertEquals("LinksetRoot", rootFrame.getAttribute("name"))
        val rootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(rootFrame, "matrix")!!.textContent)
        assertEquals(10f, rootMat[3], 1e-3f)
        assertEquals(20f, rootMat[7], 1e-3f)
        assertEquals(30f, rootMat[11], 1e-3f)

        val uncenteredChildren = XmlSupport.childElementsByTag(rootFrame, "node")
        assertEquals(2, uncenteredChildren.size)
        val childAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(uncenteredChildren[0], "matrix")!!.textContent)
        val childBMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(uncenteredChildren[1], "matrix")!!.textContent)
        val composedA = multiplyRowMajor4x4(rootMat, childAMat)
        assertEquals(10f, composedA[3], 1e-3f)
        assertEquals(22f, composedA[7], 1e-3f)
        assertEquals(31f, composedA[11], 1e-3f)
        val composedB = multiplyRowMajor4x4(rootMat, childBMat)
        assertEquals(7f, composedB[3], 1e-3f)
        assertEquals(20f, composedB[7], 1e-3f)
        assertEquals(29f, composedB[11], 1e-3f)

        // 2. LOCAL_HIERARCHY, centerLinksetAtRoot = true: centers on omitted root, not first child.
        val localCentered = PrimToColladaExporter.exportLinkset(
            objects = listOf(childA, childB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = true,
                ancestorTransforms = ancestors,
            ),
        )
        val centeredDoc = ColladaDomParser.parseDocument(localCentered.daeBytes)
        val centeredScene = centeredDoc.getElementsByTagName("visual_scene").item(0) as Element
        val centeredTop = XmlSupport.childElementsByTag(centeredScene, "node")
        assertEquals(1, centeredTop.size)
        assertEquals("linkset_root", centeredTop[0].getAttribute("id"))
        val centeredRootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(centeredTop[0], "matrix")!!.textContent)
        assertEquals(0f, centeredRootMat[3], 1e-4f)
        assertEquals(0f, centeredRootMat[7], 1e-4f)
        assertEquals(0f, centeredRootMat[11], 1e-4f)
        val centeredChildren = XmlSupport.childElementsByTag(centeredTop[0], "node")
        assertEquals(2, centeredChildren.size)
        val centeredAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(centeredChildren[0], "matrix")!!.textContent)
        assertEquals(2f, centeredAMat[3], 1e-3f)
        assertEquals(0f, centeredAMat[7], 1e-3f)
        assertEquals(1f, centeredAMat[11], 1e-3f)
        val centeredBMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(centeredChildren[1], "matrix")!!.textContent)
        assertEquals(0f, centeredBMat[3], 1e-3f)
        assertEquals(3f, centeredBMat[7], 1e-3f)
        assertEquals(-1f, centeredBMat[11], 1e-3f)

        // 3. WORLD_FLAT, uncentered & centered.
        val flatUncentered = PrimToColladaExporter.exportLinkset(
            objects = listOf(childA, childB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.WORLD_FLAT,
                centerLinksetAtRoot = false,
                ancestorTransforms = ancestors,
            ),
        )
        val flatUncenteredDoc = ColladaDomParser.parseDocument(flatUncentered.daeBytes)
        val flatUncenteredNodes = XmlSupport.childElementsByTag(
            flatUncenteredDoc.getElementsByTagName("visual_scene").item(0) as Element,
            "node",
        )
        assertEquals(2, flatUncenteredNodes.size)
        val flatAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(flatUncenteredNodes[0], "matrix")!!.textContent)
        assertEquals(10f, flatAMat[3], 1e-3f)
        assertEquals(22f, flatAMat[7], 1e-3f)
        assertEquals(31f, flatAMat[11], 1e-3f)

        val flatCentered = PrimToColladaExporter.exportLinkset(
            objects = listOf(childA, childB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.WORLD_FLAT,
                centerLinksetAtRoot = true,
                ancestorTransforms = ancestors,
            ),
        )
        val flatCenteredDoc = ColladaDomParser.parseDocument(flatCentered.daeBytes)
        val flatCenteredNodes = XmlSupport.childElementsByTag(
            flatCenteredDoc.getElementsByTagName("visual_scene").item(0) as Element,
            "node",
        )
        assertEquals(2, flatCenteredNodes.size)
        val flatCenteredAMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(flatCenteredNodes[0], "matrix")!!.textContent)
        assertEquals(2f, flatCenteredAMat[3], 1e-3f)
        assertEquals(0f, flatCenteredAMat[7], 1e-3f)
        assertEquals(1f, flatCenteredAMat[11], 1e-3f)
    }

    @Test
    fun partialExportEdgeCasesSingleChildMultiLevelChainMultipleLinksetsCyclesAndLodPhysics() {
        val rot90Z = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())

        // 1. Single-child export with omitted rotated root keeps linkset_root frame and exact world transform.
        val singleRoot = PrimToColladaExporter.AncestorTransform(
            localId = 200L,
            parentId = 0L,
            position = Vec3(10f, 20f, 30f),
            rotation = rot90Z,
        )
        val soloChild = SimObject(
            localId = 201L,
            parentId = 200L,
            position = Vec3(2f, 0f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val singleRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(soloChild),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = false,
                ancestorTransforms = mapOf(singleRoot.localId to singleRoot),
            ),
        )
        val singleScene = ColladaDomParser.parseDocument(singleRes.daeBytes)
            .getElementsByTagName("visual_scene").item(0) as Element
        val singleTop = XmlSupport.childElementsByTag(singleScene, "node")
        assertEquals(1, singleTop.size)
        assertEquals("linkset_root", singleTop[0].getAttribute("id"))
        val singleRootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(singleTop[0], "matrix")!!.textContent)
        val singleChildren = XmlSupport.childElementsByTag(singleTop[0], "node")
        assertEquals(1, singleChildren.size)
        val singleChildMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(singleChildren[0], "matrix")!!.textContent)
        val singleComposed = multiplyRowMajor4x4(singleRootMat, singleChildMat)
        assertEquals(10f, singleComposed[3], 1e-3f)
        assertEquals(22f, singleComposed[7], 1e-3f)
        assertEquals(31f, singleComposed[11], 1e-3f)

        // 2. Multi-level omitted chain (grandparent 300 -> omitted parent 301 -> exported child 302).
        val grandparent = PrimToColladaExporter.AncestorTransform(
            localId = 300L,
            parentId = 0L,
            position = Vec3(10f, 0f, 0f),
            rotation = rot90Z,
        )
        val omittedParent = PrimToColladaExporter.AncestorTransform(
            localId = 301L,
            parentId = 300L,
            position = Vec3(2f, 0f, 0f), // in grandparent frame -> world (10, 2, 0), rot = 180 deg Z
            rotation = rot90Z,
        )
        val grandchild = SimObject(
            localId = 302L,
            parentId = 301L,
            position = Vec3(1f, 0f, 0f), // rotated 180 deg Z -> (-1, 0, 0) -> world (9, 2, 0)
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        val chainRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(grandchild),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = false,
                ancestorTransforms = mapOf(
                    grandparent.localId to grandparent,
                    omittedParent.localId to omittedParent,
                ),
            ),
        )
        val chainScene = ColladaDomParser.parseDocument(chainRes.daeBytes)
            .getElementsByTagName("visual_scene").item(0) as Element
        val chainTop = XmlSupport.childElementsByTag(chainScene, "node")
        assertEquals(1, chainTop.size)
        val chainRootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(chainTop[0], "matrix")!!.textContent)
        val chainChildMat = ColladaDomParser.parseFloatList(
            XmlSupport.firstChildByTag(XmlSupport.childElementsByTag(chainTop[0], "node")[0], "matrix")!!.textContent,
        )
        val chainComposed = multiplyRowMajor4x4(chainRootMat, chainChildMat)
        assertEquals(9f, chainComposed[3], 1e-3f)
        assertEquals(2f, chainComposed[7], 1e-3f)
        assertEquals(0f, chainComposed[11], 1e-3f)

        // 3. Multiple partial linksets in one scene generate distinct linkset_root XML IDs.
        val rootA = PrimToColladaExporter.AncestorTransform(localId = 400L, position = Vec3(1f, 0f, 0f))
        val rootB = PrimToColladaExporter.AncestorTransform(localId = 500L, position = Vec3(5f, 0f, 0f))
        val partialA = SimObject(localId = 401L, parentId = 400L, position = Vec3(0f, 1f, 0f), params = PrimParams())
        val partialB = SimObject(localId = 501L, parentId = 500L, position = Vec3(0f, 2f, 0f), params = PrimParams())
        val multiPartialRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(partialA, partialB),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                ancestorTransforms = mapOf(rootA.localId to rootA, rootB.localId to rootB),
            ),
        )
        val multiPartialScene = ColladaDomParser.parseDocument(multiPartialRes.daeBytes)
            .getElementsByTagName("visual_scene").item(0) as Element
        val multiPartialTop = XmlSupport.childElementsByTag(multiPartialScene, "node")
        assertEquals(2, multiPartialTop.size)
        val idA = multiPartialTop[0].getAttribute("id")
        val idB = multiPartialTop[1].getAttribute("id")
        assertTrue("Expected distinct linkset_root IDs, got $idA and $idB", idA != idB)
        assertTrue(idA.startsWith("linkset_root_"))
        assertTrue(idB.startsWith("linkset_root_"))

        // 4. Parent cycle spanning exported node and ancestorTransforms terminates cleanly.
        val cyclicNode = SimObject(localId = 600L, parentId = 601L, position = Vec3(1f, 0f, 0f), params = PrimParams())
        val cyclicAncestor = PrimToColladaExporter.AncestorTransform(localId = 601L, parentId = 600L, position = Vec3(0f, 2f, 0f))
        val cyclicRes = PrimToColladaExporter.exportLinkset(
            objects = listOf(cyclicNode),
            options = PrimToColladaExporter.ColladaExportOptions(
                ancestorTransforms = mapOf(cyclicAncestor.localId to cyclicAncestor),
            ),
        )
        assertEquals(1, cyclicRes.summary.geometryCount)
        assertTrue(requireNotNull(cyclicRes.summary.validation).diagnostics.isHealthy)

        // 5. LOD package + physics_convex.dae preserve omitted root transform.
        val lodPkg = PrimToColladaExporter.exportLinksetLodPackage(
            objects = listOf(soloChild),
            options = PrimToColladaExporter.ColladaExportOptions(
                transformMode = PrimToColladaExporter.TransformMode.LOCAL_HIERARCHY,
                centerLinksetAtRoot = false,
                ancestorTransforms = mapOf(singleRoot.localId to singleRoot),
            ),
        )
        for ((tierName, tierRes) in listOf("high_lod" to lodPkg.highLod, "physics_convex" to lodPkg.physicsConvex)) {
            val tierScene = ColladaDomParser.parseDocument(tierRes.daeBytes)
                .getElementsByTagName("visual_scene").item(0) as Element
            val tierTop = XmlSupport.childElementsByTag(tierScene, "node")
            assertEquals("$tierName top node count", 1, tierTop.size)
            assertEquals("$tierName root id", "linkset_root", tierTop[0].getAttribute("id"))
            val tierRootMat = ColladaDomParser.parseFloatList(XmlSupport.firstChildByTag(tierTop[0], "matrix")!!.textContent)
            val tierChildMat = ColladaDomParser.parseFloatList(
                XmlSupport.firstChildByTag(XmlSupport.childElementsByTag(tierTop[0], "node")[0], "matrix")!!.textContent,
            )
            val tierComposed = multiplyRowMajor4x4(tierRootMat, tierChildMat)
            assertEquals("$tierName world X", 10f, tierComposed[3], 1e-3f)
            assertEquals("$tierName world Y", 22f, tierComposed[7], 1e-3f)
            assertEquals("$tierName world Z", 31f, tierComposed[11], 1e-3f)
        }
    }

    private fun assertVec3Equals(expected: Vec3, actual: Vec3, eps: Float = 1e-4f) {
        assertEquals("x mismatch", expected.x, actual.x, eps)
        assertEquals("y mismatch", expected.y, actual.y, eps)
        assertEquals("z mismatch", expected.z, actual.z, eps)
    }

    private fun assertQuatEquivalent(expected: Quat, actual: Quat, eps: Float = 1e-4f) {
        val dot = abs(
            expected.x * actual.x +
                expected.y * actual.y +
                expected.z * actual.z +
                expected.w * actual.w,
        )
        assertEquals("Quaternion mismatch: expected=$expected actual=$actual", 1f, dot, eps)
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
