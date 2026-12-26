package app.linkpoint.core

import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshLodLevelOption
import app.linkpoint.core.scene.MeshLodSourceMode
import app.linkpoint.core.scene.MeshPhysicsDecompositionMode
import app.linkpoint.core.scene.MeshPhysicsShapeMode
import app.linkpoint.core.scene.MeshPhysicsSource
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.MeshUploadOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

class MeshUploadStudioEncoderTest {

    private fun buildGridMesh(name: String = "TestGrid", cells: Int = 10): MeshUploadEncoder.ParsedModel {
        val cols = cells + 1
        val verts = cols * cols
        val positions = FloatArray(verts * 3)
        val normals = FloatArray(verts * 3)
        val uvs = FloatArray(verts * 2)
        for (r in 0 until cols) {
            for (c in 0 until cols) {
                val i = r * cols + c
                positions[i * 3] = c.toFloat() / cells
                positions[i * 3 + 1] = r.toFloat() / cells
                positions[i * 3 + 2] = ((r + c) % 3) * 0.1f
                normals[i * 3 + 2] = 1f
                uvs[i * 2] = c.toFloat() / cells
                uvs[i * 2 + 1] = r.toFloat() / cells
            }
        }
        val indices = IntArray(cells * cells * 6)
        var cursor = 0
        for (r in 0 until cells) {
            for (c in 0 until cells) {
                val a = r * cols + c
                val b = a + 1
                val d = a + cols
                val e = d + 1
                indices[cursor++] = a
                indices[cursor++] = b
                indices[cursor++] = e
                indices[cursor++] = a
                indices[cursor++] = e
                indices[cursor++] = d
            }
        }
        return MeshUploadEncoder.ParsedModel(
            name = name,
            submeshes = listOf(MeshUploadEncoder.SubmeshInput("GridFace", positions, normals, uvs, indices)),
        )
    }

    private fun buildSingleTriMesh(name: String = "CustomTri"): MeshUploadEncoder.ParsedModel = MeshUploadEncoder.ParsedModel(
        name = name,
        submeshes = listOf(
            MeshUploadEncoder.SubmeshInput(
                name = "Tri",
                positions = floatArrayOf(0f, 0f, 0f, 2f, 0f, 0f, 0f, 2f, 0.5f),
                normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                indices = intArrayOf(0, 1, 2),
            ),
        ),
    )

    private fun inflateHeaderBlock(llMeshBytes: ByteArray, key: String): Any? {
        val parsedHeader = LlsdBinary.parse(llMeshBytes)
        val headerMap = parsedHeader.value.asLlsdMap()!!
        val entry = headerMap[key].asLlsdMap() ?: return null
        val offset = (entry["offset"] as Number).toInt()
        val size = (entry["size"] as Number).toInt()
        val inflater = Inflater()
        return try {
            inflater.setInput(llMeshBytes, parsedHeader.end + offset, size)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) out.write(buf, 0, n) else break
            }
            LlsdBinary.parse(out.toByteArray()).value
        } finally {
            inflater.end()
        }
    }

    @Test
    fun perLodModesSupportTriangleLimitUseLodAboveAndCustomFile() {
        val highModel = buildGridMesh(cells = 10) // 200 tris
        val customLowest = buildSingleTriMesh(name = "cottage_low") // 1 tri

        val options = MeshUploadOptions(
            mediumLod = MeshLodLevelOption(mode = MeshLodSourceMode.AUTO_GENERATE, triangleLimit = 60),
            lowLod = MeshLodLevelOption(mode = MeshLodSourceMode.USE_LOD_ABOVE),
            lowestLod = MeshLodLevelOption(
                mode = MeshLodSourceMode.LOAD_FROM_FILE,
                customModel = customLowest,
                customFileName = "cottage_low.glb",
            ),
        )

        val pkg = MeshUploadEncoder.encodeMultiLodPackage(highModel, options)
        assertEquals(200, pkg.highTriangles)
        assertTrue("Medium LOD should honor triangle limit <= 60 (was ${pkg.mediumTriangles})", pkg.mediumTriangles in 1..60)
        assertEquals("Low LOD using LOD above must match Medium triangles", pkg.mediumTriangles, pkg.lowTriangles)
        assertEquals("Lowest LOD using custom file must match custom model triangles", 1, pkg.lowestTriangles)
        assertEquals(3, pkg.lowestVertices)

        val decodedLow = LlMesh.decode(pkg.llMeshBytes, preferred = "low_lod")
        assertEquals(pkg.mediumTriangles * 3, decodedLow.faces.first().indices.size)
        val decodedLowest = LlMesh.decode(pkg.llMeshBytes, preferred = "lowest_lod")
        assertEquals(3, decodedLowest.faces.first().indices.size)
    }

    @Test
    fun physicsTriangleMeshAndConvexModesEncodeExpectedBlocksAndShapeType() {
        val model = buildGridMesh(cells = 6)
        val customDoorway = buildSingleTriMesh(name = "doorway_phys")

        val triOptions = MeshUploadOptions(
            physicsSource = MeshPhysicsSource.CUSTOM_FILE,
            physicsShapeMode = MeshPhysicsShapeMode.TRIANGLE_MESH,
            customPhysicsModel = customDoorway,
            customPhysicsFileName = "doorway_phys.dae",
        )
        val triPkg = MeshUploadEncoder.encodeMultiLodPackage(model, triOptions)
        val triHeader = LlsdBinary.parse(triPkg.llMeshBytes).value.asLlsdMap()!!
        assertNotNull("physics_mesh block must exist in TRIANGLE_MESH mode", triHeader["physics_mesh"])
        assertNull("physics_convex block must be omitted in TRIANGLE_MESH mode", triHeader["physics_convex"])
        assertEquals(1, triPkg.physicsTriangles)
        assertEquals(MeshPhysicsShapeMode.TRIANGLE_MESH, triPkg.physicsShapeMode)

        val physMeshList = inflateHeaderBlock(triPkg.llMeshBytes, "physics_mesh").asLlsdList()
        assertNotNull(physMeshList)
        assertEquals(1, physMeshList!!.size)

        val triResources = MeshUploadEncoder.buildAssetResources(
            model = model,
            llMeshBytes = triPkg.llMeshBytes,
            boundsSize = triPkg.boundsSize,
            options = triOptions,
        )
        val triInstance = triResources["instance_list"].asLlsdList()!!.first().asLlsdMap()!!
        assertEquals(MeshUploadEncoder.PRIM_PHYSICS_SHAPE_PRIM, (triInstance["physics_shape_type"] as Number).toInt())

        // Bounding Box convex hull
        val bboxOptions = MeshUploadOptions(
            physicsShapeMode = MeshPhysicsShapeMode.CONVEX_HULL,
            physicsDecompositionMode = MeshPhysicsDecompositionMode.BOUNDING_BOX,
        )
        val bboxPkg = MeshUploadEncoder.encodeMultiLodPackage(model, bboxOptions)
        val bboxHeader = LlsdBinary.parse(bboxPkg.llMeshBytes).value.asLlsdMap()!!
        assertNotNull(bboxHeader["physics_convex"])
        assertNull(bboxHeader["physics_mesh"])
        assertEquals(8, bboxPkg.physicsHullVertices)
        assertEquals(1, bboxPkg.physicsHullCount)

        // Multi-Hull convex decomposition
        val multiOptions = MeshUploadOptions(
            physicsShapeMode = MeshPhysicsShapeMode.CONVEX_HULL,
            physicsDecompositionMode = MeshPhysicsDecompositionMode.MULTI_HULL,
        )
        val multiPkg = MeshUploadEncoder.encodeMultiLodPackage(model, multiOptions)
        assertTrue("Multi-hull should produce > 1 hull (was ${multiPkg.physicsHullCount})", multiPkg.physicsHullCount >= 2)
        val multiPhysMap = inflateHeaderBlock(multiPkg.llMeshBytes, "physics_convex").asLlsdMap()!!
        assertNotNull("Multi-hull physics_convex must emit HullList", multiPhysMap["HullList"])
        assertNotNull("Multi-hull physics_convex must emit Positions", multiPhysMap["Positions"])

        val convexResources = MeshUploadEncoder.buildAssetResources(
            model = model,
            llMeshBytes = multiPkg.llMeshBytes,
            boundsSize = multiPkg.boundsSize,
            options = multiOptions,
        )
        val convexInstance = convexResources["instance_list"].asLlsdList()!!.first().asLlsdMap()!!
        assertEquals(MeshUploadEncoder.PRIM_PHYSICS_SHAPE_CONVEX, (convexInstance["physics_shape_type"] as Number).toInt())
    }

    @Test
    fun skinBlockAndAssetResourcesScaleAndTexturesRoundTripCleanly() {
        val model = buildGridMesh(cells = 4)
        val rigOptions = MeshUploadOptions(
            scaleMultiplier = 1.25f,
            includeTextures = true,
            includeSkinWeights = true,
            includeJointPositions = true,
        )

        val pkg = MeshUploadEncoder.encodeMultiLodPackage(model, rigOptions)
        assertTrue(pkg.hasSkinBlock)

        val decoded = LlMesh.decode(pkg.llMeshBytes, preferred = "high_lod")
        assertTrue("Decoded LLMesh must report hasSkin = true", decoded.hasSkin)
        assertNotNull("Decoded LLMesh must include MeshSkin", decoded.skin)
        assertTrue("Joint positions toggle must emit alt_inverse_bind_matrix overrides", decoded.skin!!.hasSkeletonOverrides)
        assertNotNull("Decoded face must carry skinJoints", decoded.faces.first().skinJoints)
        assertNotNull("Decoded face must carry skinWeights", decoded.faces.first().skinWeights)

        val validJ2cTex = app.linkpoint.core.image.J2kEncoder.encode(
            width = 4,
            height = 4,
            components = 3,
            pixels = ByteArray(4 * 4 * 3) { 0x7F },
        ).bytes
        val resourcesIncluded = MeshUploadEncoder.buildAssetResources(
            model = model,
            llMeshBytes = pkg.llMeshBytes,
            boundsSize = floatArrayOf(2f, 4f, 6f),
            embeddedTextures = listOf(validJ2cTex),
            options = rigOptions,
        )
        val inst = resourcesIncluded["instance_list"].asLlsdList()!!.first().asLlsdMap()!!
        val scale = inst["scale"].asLlsdList()!!.map { (it as Number).toDouble() }
        assertEquals(2.5, scale[0], 1e-4)
        assertEquals(5.0, scale[1], 1e-4)
        assertEquals(7.5, scale[2], 1e-4)
        assertEquals(1, resourcesIncluded["texture_list"].asLlsdList()!!.size)
        val face0 = inst["face_list"].asLlsdList()!!.first().asLlsdMap()!!
        assertEquals(0, (face0["image"] as Number).toInt())

        val resourcesExcluded = MeshUploadEncoder.buildAssetResources(
            model = model,
            llMeshBytes = pkg.llMeshBytes,
            boundsSize = floatArrayOf(2f, 4f, 6f),
            embeddedTextures = listOf(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)),
            options = rigOptions.copy(includeTextures = false),
        )
        assertTrue(resourcesExcluded["texture_list"].asLlsdList()!!.isEmpty())
        val faceExcluded = resourcesExcluded["instance_list"].asLlsdList()!!.first().asLlsdMap()!!["face_list"].asLlsdList()!!.first().asLlsdMap()!!
        assertEquals(-1, (faceExcluded["image"] as Number).toInt())
    }

    @Test
    fun buildAssetResourcesRejectsRawPngJpegAndNonJ2kTexturesWhenIncluded() {
        val model = buildGridMesh(cells = 2)
        val pkg = MeshUploadEncoder.encodeMultiLodPackage(model)
        val includeOpts = MeshUploadOptions(includeTextures = true)

        val rawPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val pngErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.buildAssetResources(
                model = model,
                llMeshBytes = pkg.llMeshBytes,
                embeddedTextures = listOf(rawPng),
                options = includeOpts,
            )
        }
        assertTrue("Error should mention PNG or JPEG 2000: ${pngErr.message}", pngErr.message.orEmpty().contains("PNG"))

        val rawJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val jpegErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.buildAssetResources(
                model = model,
                llMeshBytes = pkg.llMeshBytes,
                embeddedTextures = listOf(rawJpeg),
                options = includeOpts,
            )
        }
        assertTrue("Error should mention JPEG: ${jpegErr.message}", jpegErr.message.orEmpty().contains("JPEG"))

        val arbitrary = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.buildAssetResources(
                model = model,
                llMeshBytes = pkg.llMeshBytes,
                embeddedTextures = listOf(arbitrary),
                options = includeOpts,
            )
        }
    }

    @Test
    fun validateModelGeometryRejectsSubmeshExceeding65535Vertices() {
        val tooManyVerts = MeshUploadEncoder.ParsedModel(
            name = "Oversized",
            submeshes = listOf(
                MeshUploadEncoder.SubmeshInput(
                    name = "Huge",
                    positions = FloatArray((MeshUploadEncoder.MAX_SUBMESH_VERTICES + 1) * 3),
                    normals = FloatArray(0),
                    uvs = FloatArray(0),
                    indices = intArrayOf(0, 1, 2),
                ),
            ),
        )
        val _ = assertThrows(IllegalArgumentException::class.java) {
            MeshUploadEncoder.validateModelGeometry(tooManyVerts)
        }
    }

    @Test
    fun defaultEncodeToLlMeshRemainsBackwardCompatible() {
        val model = buildGridMesh(cells = 5)
        val bytes = MeshUploadEncoder.encodeToLlMesh(model)
        val decoded = LlMesh.decode(bytes)
        assertFalse(decoded.hasSkin)
        assertNull(decoded.skin)
        val header = LlsdBinary.parse(bytes).value.asLlsdMap()!!
        assertNotNull(header["physics_convex"])
        assertNull(header["physics_mesh"])
        assertNull(header["skin"])
    }
}
