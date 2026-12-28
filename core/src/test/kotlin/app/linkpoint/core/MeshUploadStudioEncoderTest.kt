package app.linkpoint.core

import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.scene.ColladaToGltfConverter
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import kotlin.io.encoding.Base64

class MeshUploadStudioEncoderTest {

    private fun buildGridMesh(
        name: String = "TestGrid",
        cells: Int = 10,
        materialKey: String = "",
        diffuseColor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
        textureIndex: Int = -1,
    ): MeshUploadEncoder.ParsedModel {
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
            submeshes = listOf(
                MeshUploadEncoder.SubmeshInput(
                    name = "GridFace",
                    positions = positions,
                    normals = normals,
                    uvs = uvs,
                    indices = indices,
                    materialKey = materialKey,
                    diffuseColor = diffuseColor,
                    textureIndex = textureIndex,
                ),
            ),
        )
    }

    private fun buildSingleTriSubmesh(
        name: String = "Tri",
        offsetX: Float = 0f,
        materialKey: String = "",
        diffuseColor: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
        textureIndex: Int = -1,
    ): MeshUploadEncoder.SubmeshInput = MeshUploadEncoder.SubmeshInput(
        name = name,
        positions = floatArrayOf(
            offsetX, 0f, 0f,
            offsetX + 1f, 0f, 0f,
            offsetX, 1f, 0.5f,
        ),
        normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
        uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
        indices = intArrayOf(0, 1, 2),
        materialKey = materialKey,
        diffuseColor = diffuseColor,
        textureIndex = textureIndex,
    )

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
        val model = buildGridMesh(cells = 4, materialKey = "Body", textureIndex = 0)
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

        val validJ2cTex = j2cTexture(0x7F)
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

    @Test
    fun parseColladaExtractsMaterialKeyDiffuseColorAndTextureIndex() {
        val dae = """<?xml version="1.0" encoding="utf-8"?>
<COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
  <asset><unit meter="1.0"/><up_axis>Z_UP</up_axis></asset>
  <library_images>
    <image id="img_unused" name="unused"><init_from>unused.png</init_from></image>
    <image id="img_wood" name="wood"><init_from>wood.png</init_from></image>
  </library_images>
  <library_effects>
    <effect id="eff_wood">
      <profile_COMMON>
        <newparam sid="wood_surf"><surface type="2D"><init_from>img_wood</init_from></surface></newparam>
        <newparam sid="wood_samp"><sampler2D><source>wood_surf</source></sampler2D></newparam>
        <technique sid="common">
          <phong>
            <diffuse>
              <color>0.6 0.3 0.1 1.0</color>
              <texture texture="wood_samp" texcoord="UVMap"/>
            </diffuse>
          </phong>
        </technique>
      </profile_COMMON>
    </effect>
    <effect id="eff_metal">
      <profile_COMMON>
        <technique sid="common">
          <lambert>
            <diffuse><color>0.2 0.4 0.8 0.75</color></diffuse>
          </lambert>
        </technique>
      </profile_COMMON>
    </effect>
  </library_effects>
  <library_materials>
    <material id="mat_wood" name="OakWood"><instance_effect url="#eff_wood"/></material>
    <material id="mat_metal" name="BrushedSteel"><instance_effect url="#eff_metal"/></material>
  </library_materials>
  <library_geometries>
    <geometry id="ChairMesh" name="Chair">
      <mesh>
        <source id="pos">
          <float_array id="pos-arr" count="9">0 0 0 1 0 0 0 1 0</float_array>
          <technique_common><accessor source="#pos-arr" count="3" stride="3"><param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/></accessor></technique_common>
        </source>
        <vertices id="verts"><input semantic="POSITION" source="#pos"/></vertices>
        <triangles count="1" material="WoodSym">
          <input semantic="VERTEX" source="#verts" offset="0"/>
          <p>0 1 2</p>
        </triangles>
        <triangles count="1" material="MetalSym">
          <input semantic="VERTEX" source="#verts" offset="0"/>
          <p>0 1 2</p>
        </triangles>
      </mesh>
    </geometry>
  </library_geometries>
  <library_visual_scenes>
    <visual_scene id="Scene">
      <node id="ChairNode">
        <instance_geometry url="#ChairMesh">
          <bind_material><technique_common>
            <instance_material symbol="WoodSym" target="#mat_wood"/>
            <instance_material symbol="MetalSym" target="#mat_metal"/>
          </technique_common></bind_material>
        </instance_geometry>
      </node>
    </visual_scene>
  </library_visual_scenes>
  <scene><instance_visual_scene url="#Scene"/></scene>
</COLLADA>""".toByteArray(Charsets.UTF_8)

        val parsed = MeshUploadEncoder.parseCollada(dae, "chair.dae")
        assertEquals(2, parsed.submeshes.size)
        assertEquals("OakWood", parsed.submeshes[0].materialKey)
        assertEquals(0.6f, parsed.submeshes[0].diffuseColor[0], 1e-4f)
        assertEquals(0.3f, parsed.submeshes[0].diffuseColor[1], 1e-4f)
        assertEquals(0.1f, parsed.submeshes[0].diffuseColor[2], 1e-4f)
        assertEquals(1.0f, parsed.submeshes[0].diffuseColor[3], 1e-4f)
        assertEquals(1, parsed.submeshes[0].textureIndex)

        assertEquals("BrushedSteel", parsed.submeshes[1].materialKey)
        assertEquals(0.2f, parsed.submeshes[1].diffuseColor[0], 1e-4f)
        assertEquals(0.4f, parsed.submeshes[1].diffuseColor[1], 1e-4f)
        assertEquals(0.8f, parsed.submeshes[1].diffuseColor[2], 1e-4f)
        assertEquals(0.75f, parsed.submeshes[1].diffuseColor[3], 1e-4f)
        assertEquals(-1, parsed.submeshes[1].textureIndex)

        // ColladaToGltfConverter.convert() preserves parsed material metadata as well
        val converted = ColladaToGltfConverter.convert(dae, "chair.dae")
        assertEquals("OakWood", converted.parsedModel.submeshes[0].materialKey)
        assertEquals(1, converted.parsedModel.submeshes[0].textureIndex)
        assertEquals(0.6f, converted.parsedModel.submeshes[0].diffuseColor[0], 1e-4f)
        assertEquals("BrushedSteel", converted.parsedModel.submeshes[1].materialKey)
        assertEquals(-1, converted.parsedModel.submeshes[1].textureIndex)
    }

    @Test
    fun parseGlbAndGltfExtractMaterialKeyDiffuseColorAndTextureIndex() {
        val binBuf = ByteBuffer.allocate(36 + 6 + 2).order(ByteOrder.LITTLE_ENDIAN)
        // 3 vertices (36 bytes)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(1f)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(1f)
        binBuf.putFloat(0f)
        // 3 U16 indices (6 bytes) + 2 bytes padding
        binBuf.putShort(0)
        binBuf.putShort(1)
        binBuf.putShort(2)
        binBuf.putShort(0)
        val binBytes = binBuf.array()
        val dataUri = "data:application/octet-stream;base64,${Base64.Default.encode(binBytes)}"

        val gltfJson = """{
          "asset": {"version": "2.0"},
          "buffers": [{"uri": "$dataUri", "byteLength": ${binBytes.size}}],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 36},
            {"buffer": 0, "byteOffset": 36, "byteLength": 6}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 1, "componentType": 5123, "count": 3, "type": "SCALAR"}
          ],
          "images": [
            {"uri": "data:image/png;base64,AQID"},
            {"uri": "data:image/png;base64,BAUG"}
          ],
          "textures": [
            {"source": 1}
          ],
          "materials": [
            {
              "name": "PaintedWood",
              "pbrMetallicRoughness": {
                "baseColorFactor": [0.25, 0.5, 0.75, 0.9],
                "baseColorTexture": {"index": 0}
              }
            },
            {
              "pbrMetallicRoughness": {
                "baseColorFactor": [0.9, 0.1, 0.2, 1.0]
              }
            }
          ],
          "meshes": [
            {
              "name": "Panel",
              "primitives": [
                {"attributes": {"POSITION": 0}, "indices": 1, "material": 0},
                {"attributes": {"POSITION": 0}, "indices": 1, "material": 1}
              ]
            }
          ],
          "nodes": [{"mesh": 0}],
          "scenes": [{"nodes": [0]}],
          "scene": 0
        }"""

        val gltfParsed = MeshUploadEncoder.parseModel(gltfJson.toByteArray(Charsets.UTF_8), "panel.gltf")
        assertEquals(2, gltfParsed.submeshes.size)
        assertEquals("PaintedWood", gltfParsed.submeshes[0].materialKey)
        assertEquals(0.25f, gltfParsed.submeshes[0].diffuseColor[0], 1e-4f)
        assertEquals(0.5f, gltfParsed.submeshes[0].diffuseColor[1], 1e-4f)
        assertEquals(0.75f, gltfParsed.submeshes[0].diffuseColor[2], 1e-4f)
        assertEquals(0.9f, gltfParsed.submeshes[0].diffuseColor[3], 1e-4f)
        assertEquals(1, gltfParsed.submeshes[0].textureIndex)

        assertEquals("material_1", gltfParsed.submeshes[1].materialKey)
        assertEquals(0.9f, gltfParsed.submeshes[1].diffuseColor[0], 1e-4f)
        assertEquals(-1, gltfParsed.submeshes[1].textureIndex)

        // Build equivalent GLB container and verify parseGlb matches
        val glbJson = gltfJson.replace(""""uri": "$dataUri", """, "")
        val jsonBytes = glbJson.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (jsonBytes.size % 4)) % 4
        val paddedJsonLen = jsonBytes.size + jsonPad
        val totalLen = 12 + 8 + paddedJsonLen + 8 + binBytes.size
        val glb = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        glb.putInt(0x46546C67)
        glb.putInt(2)
        glb.putInt(totalLen)
        glb.putInt(paddedJsonLen)
        glb.putInt(0x4E4F534A)
        glb.put(jsonBytes)
        repeat(jsonPad) { glb.put(0x20.toByte()) }
        glb.putInt(binBytes.size)
        glb.putInt(0x004E4942)
        glb.put(binBytes)

        val glbParsed = MeshUploadEncoder.parseModel(glb.array(), "panel.glb")
        assertEquals("PaintedWood", glbParsed.submeshes[0].materialKey)
        assertEquals(1, glbParsed.submeshes[0].textureIndex)
        assertEquals("material_1", glbParsed.submeshes[1].materialKey)
        assertEquals(-1, glbParsed.submeshes[1].textureIndex)
    }

    @Test
    fun decimateSubmeshPreservesMaterialMetadata() {
        val grid = buildGridMesh(
            cells = 8,
            materialKey = "Fabric",
            diffuseColor = floatArrayOf(0.4f, 0.5f, 0.6f, 0.8f),
            textureIndex = 2,
        ).submeshes.single()

        val decimated = MeshUploadEncoder.decimateSubmesh(grid, targetRatio = 0.25f, gridCells = 8)
        assertEquals("Fabric", decimated.materialKey)
        assertEquals(0.4f, decimated.diffuseColor[0], 1e-4f)
        assertEquals(0.5f, decimated.diffuseColor[1], 1e-4f)
        assertEquals(0.6f, decimated.diffuseColor[2], 1e-4f)
        assertEquals(0.8f, decimated.diffuseColor[3], 1e-4f)
        assertEquals(2, decimated.textureIndex)

        // Also test the fallback branch (gridCells = 1 collapses all triangles -> fallback to 1 tri)
        val fallback = MeshUploadEncoder.decimateSubmesh(grid, targetRatio = 0.01f, gridCells = 0)
        assertEquals("Fabric", fallback.materialKey)
        assertEquals(2, fallback.textureIndex)
    }

    @Test
    fun twelvePrimitivesSharingFourMaterialsMergeIntoFourCanonicalFaces() {
        val materials = listOf(
            Triple("Wood", floatArrayOf(0.6f, 0.4f, 0.2f, 1f), 1),
            Triple("Brass", floatArrayOf(0.9f, 0.8f, 0.2f, 1f), -1),
            Triple("Glass", floatArrayOf(0.7f, 0.9f, 1f, 0.5f), 0),
            Triple("Fabric", floatArrayOf(0.3f, 0.2f, 0.5f, 1f), 2),
        )
        val primitives = (0 until 12).map { i ->
            val (mat, color, tex) = materials[i % materials.size]
            buildSingleTriSubmesh(
                name = "Part_$i",
                offsetX = i.toFloat(),
                materialKey = mat,
                diffuseColor = color,
                textureIndex = tex,
            )
        }
        val model = MeshUploadEncoder.ParsedModel("Furniture", primitives)
        val pkg = MeshUploadEncoder.encodeMultiLodPackage(model)

        assertEquals(12, pkg.highTriangles)
        assertEquals(4, pkg.resolvedFaces.size)
        assertEquals(listOf("Wood", "Brass", "Glass", "Fabric"), pkg.resolvedFaces.map { it.materialKey })

        val decodedHigh = LlMesh.decode(pkg.llMeshBytes, preferred = "high_lod")
        assertEquals(4, decodedHigh.faces.size)
        assertEquals(12, decodedHigh.faces.sumOf { it.indices.size / 3 })

        val textures = listOf(j2cTexture(1), j2cTexture(2), j2cTexture(3))
        val resources = MeshUploadEncoder.buildAssetResources(
            model = model,
            llMeshBytes = pkg.llMeshBytes,
            boundsSize = pkg.boundsSize,
            embeddedTextures = textures,
            options = MeshUploadOptions(includeTextures = true),
            resolvedFaces = pkg.resolvedFaces,
        )
        val faceList = resources["instance_list"].asLlsdList()!!.first().asLlsdMap()!!["face_list"].asLlsdList()!!
        assertEquals(4, faceList.size)
        assertEquals(1, (faceList[0].asLlsdMap()!!["image"] as Number).toInt())
        assertEquals(-1, (faceList[1].asLlsdMap()!!["image"] as Number).toInt())
        assertEquals(0, (faceList[2].asLlsdMap()!!["image"] as Number).toInt())
        assertEquals(2, (faceList[3].asLlsdMap()!!["image"] as Number).toInt())

        val glassDiffuse = faceList[2].asLlsdMap()!!["diffuse_color"].asLlsdList()!!.map { (it as Number).toDouble() }
        assertEquals(0.7, glassDiffuse[0], 1e-4)
        assertEquals(0.9, glassDiffuse[1], 1e-4)
        assertEquals(1.0, glassDiffuse[2], 1e-4)
        assertEquals(0.5, glassDiffuse[3], 1e-4)
    }

    @Test
    fun nineDistinctMaterialsAndMergedVertexOverflowFailValidation() {
        val nineMatModel = MeshUploadEncoder.ParsedModel(
            name = "TooManyMaterials",
            submeshes = (1..9).map { i ->
                buildSingleTriSubmesh(name = "Part_$i", offsetX = i.toFloat(), materialKey = "Mat_$i")
            },
        )
        val err = assertThrows(IllegalArgumentException::class.java) {
            MeshUploadEncoder.validateModelGeometry(nineMatModel)
        }
        assertTrue("Expected 8-face limit error, got: ${err.message}", err.message.orEmpty().contains("8-face"))
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.encodeMultiLodPackage(nineMatModel)
        }

        // Two primitives sharing one material whose merged vertices exceed 65,535
        val bigA = MeshUploadEncoder.SubmeshInput(
            name = "BigA",
            positions = FloatArray(40_000 * 3),
            normals = FloatArray(0),
            uvs = FloatArray(0),
            indices = intArrayOf(0, 1, 2),
            materialKey = "SharedMat",
        )
        val bigB = MeshUploadEncoder.SubmeshInput(
            name = "BigB",
            positions = FloatArray(30_000 * 3),
            normals = FloatArray(0),
            uvs = FloatArray(0),
            indices = intArrayOf(0, 1, 2),
            materialKey = "SharedMat",
        )
        val mergedOverflow = MeshUploadEncoder.ParsedModel("MergedOverflow", listOf(bigA, bigB))
        val overflowErr = assertThrows(IllegalArgumentException::class.java) {
            MeshUploadEncoder.validateModelGeometry(mergedOverflow)
        }
        assertTrue(
            "Expected 65535 merged vertex error, got: ${overflowErr.message}",
            overflowErr.message.orEmpty().contains("65535"),
        )
    }

    @Test
    fun customLowerLodRejectsUnknownMaterialAndAlignsValidSubsetWithNoGeometry() {
        val highModel = MeshUploadEncoder.ParsedModel(
            name = "DetailedDoor",
            submeshes = listOf(
                buildSingleTriSubmesh("WoodPart", offsetX = 0f, materialKey = "Wood"),
                buildSingleTriSubmesh("TrimPart", offsetX = 2f, materialKey = "Trim"),
                buildSingleTriSubmesh("GlassPart", offsetX = 4f, materialKey = "Glass"),
            ),
        )

        // Unknown material in custom medium_lod must fail naming the mismatched material
        val badMedium = MeshUploadEncoder.ParsedModel(
            name = "BadMedium",
            submeshes = listOf(
                buildSingleTriSubmesh("WoodLow", offsetX = 0f, materialKey = "Wood"),
                buildSingleTriSubmesh("UnknownLow", offsetX = 1f, materialKey = "SneakyChrome"),
            ),
        )
        val mismatchErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.encodeMultiLodPackage(
                highModel,
                MeshUploadOptions(
                    mediumLod = MeshLodLevelOption(
                        mode = MeshLodSourceMode.LOAD_FROM_FILE,
                        customModel = badMedium,
                        customFileName = "bad_medium.dae",
                    ),
                ),
            )
        }
        assertTrue(
            "Expected error naming mismatched material SneakyChrome, got: ${mismatchErr.message}",
            mismatchErr.message.orEmpty().contains("SneakyChrome"),
        )

        // Valid subset (reversed order, omitting "Trim") aligns slots and writes NoGeometry at slot 1
        val subsetMedium = MeshUploadEncoder.ParsedModel(
            name = "SubsetMedium",
            submeshes = listOf(
                buildSingleTriSubmesh("GlassMed", offsetX = 4f, materialKey = "Glass"),
                buildSingleTriSubmesh("WoodMed", offsetX = 0f, materialKey = "Wood"),
            ),
        )
        val pkg = MeshUploadEncoder.encodeMultiLodPackage(
            highModel,
            MeshUploadOptions(
                mediumLod = MeshLodLevelOption(
                    mode = MeshLodSourceMode.LOAD_FROM_FILE,
                    customModel = subsetMedium,
                    customFileName = "subset_medium.dae",
                ),
                lowLod = MeshLodLevelOption(mode = MeshLodSourceMode.USE_LOD_ABOVE),
                lowestLod = MeshLodLevelOption(mode = MeshLodSourceMode.AUTO_GENERATE, targetRatio = 0.5f),
            ),
        )

        val rawMedSlots = inflateHeaderBlock(pkg.llMeshBytes, "medium_lod").asLlsdList()!!
        assertEquals(3, rawMedSlots.size)
        assertNull(rawMedSlots[0].asLlsdMap()!!["NoGeometry"])
        assertEquals(true, rawMedSlots[1].asLlsdMap()!!["NoGeometry"])
        assertNull(rawMedSlots[2].asLlsdMap()!!["NoGeometry"])

        // LlMesh.decode preserves face indices [0, 2] and skips NoGeometry slot 1
        val decodedMed = LlMesh.decode(pkg.llMeshBytes, preferred = "medium_lod")
        assertEquals(listOf(0, 2), decodedMed.faces.map { it.faceIndex })

        // USE_LOD_ABOVE and AUTO_GENERATE below medium_lod also preserve NoGeometry at slot 1
        val rawLowSlots = inflateHeaderBlock(pkg.llMeshBytes, "low_lod").asLlsdList()!!
        assertEquals(3, rawLowSlots.size)
        assertEquals(true, rawLowSlots[1].asLlsdMap()!!["NoGeometry"])

        val rawLowestSlots = inflateHeaderBlock(pkg.llMeshBytes, "lowest_lod").asLlsdList()!!
        assertEquals(3, rawLowestSlots.size)
        assertEquals(true, rawLowestSlots[1].asLlsdMap()!!["NoGeometry"])
    }

    @Test
    fun buildAssetResourcesUsesResolvedHighLodOverrideAndClampsDiffuseColor() {
        val baseModel = MeshUploadEncoder.ParsedModel(
            name = "BaseAsset",
            submeshes = listOf(
                buildSingleTriSubmesh("BaseOnly", materialKey = "OldMat", diffuseColor = floatArrayOf(1f, 0f, 0f, 1f), textureIndex = 0),
            ),
        )
        val customHigh = MeshUploadEncoder.ParsedModel(
            name = "CustomHigh",
            submeshes = listOf(
                buildSingleTriSubmesh(
                    name = "FaceA",
                    offsetX = 0f,
                    materialKey = "NewMatA",
                    diffuseColor = floatArrayOf(-0.5f, 1.5f, 0.25f, 2.0f),
                    textureIndex = 1,
                ),
                buildSingleTriSubmesh(
                    name = "FaceB",
                    offsetX = 2f,
                    materialKey = "NewMatB",
                    diffuseColor = floatArrayOf(0.1f, 0.2f, 0.3f, 0.4f),
                    textureIndex = 5, // out of range -> must become -1
                ),
            ),
        )
        val options = MeshUploadOptions(
            highLod = MeshLodLevelOption(
                mode = MeshLodSourceMode.LOAD_FROM_FILE,
                customModel = customHigh,
                customFileName = "custom_high.glb",
            ),
            includeTextures = true,
        )
        val pkg = MeshUploadEncoder.encodeMultiLodPackage(baseModel, options)
        assertEquals(listOf("NewMatA", "NewMatB"), pkg.resolvedFaces.map { it.materialKey })

        val resources = MeshUploadEncoder.buildAssetResources(
            model = baseModel,
            llMeshBytes = pkg.llMeshBytes,
            boundsSize = pkg.boundsSize,
            embeddedTextures = listOf(j2cTexture(1), j2cTexture(2)),
            options = options,
            resolvedFaces = pkg.resolvedFaces,
        )
        val faceList = resources["instance_list"].asLlsdList()!!.first().asLlsdMap()!!["face_list"].asLlsdList()!!
        assertEquals(2, faceList.size)

        val face0 = faceList[0].asLlsdMap()!!
        val c0 = face0["diffuse_color"].asLlsdList()!!.map { (it as Number).toDouble() }
        assertEquals(listOf(0.0, 1.0, 0.25, 1.0), c0)
        assertEquals(1, (face0["image"] as Number).toInt())

        val face1 = faceList[1].asLlsdMap()!!
        assertEquals(-1, (face1["image"] as Number).toInt())
    }

    @Test
    fun parseGltfFlipsTopLeftTexcoord0ToSecondLifeBottomLeftUvs() {
        val binBuf = ByteBuffer.allocate(36 + 24 + 8).order(ByteOrder.LITTLE_ENDIAN)
        // 3 positions (36 bytes)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(1f)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(1f)
        binBuf.putFloat(0f)
        // 3 top-left glTF UVs (24 bytes): (0.25, 0.2), (0.75, 0.6), (0.5, 0.9)
        binBuf.putFloat(0.25f)
        binBuf.putFloat(0.2f)
        binBuf.putFloat(0.75f)
        binBuf.putFloat(0.6f)
        binBuf.putFloat(0.5f)
        binBuf.putFloat(0.9f)
        // 3 U16 indices (6 bytes) + 2 bytes padding
        binBuf.putShort(0)
        binBuf.putShort(1)
        binBuf.putShort(2)
        binBuf.putShort(0)
        val binBytes = binBuf.array()
        val dataUri = "data:application/octet-stream;base64,${Base64.Default.encode(binBytes)}"
        val gltfJson = """{
          "asset": {"version": "2.0"},
          "buffers": [{"uri": "$dataUri", "byteLength": ${binBytes.size}}],
          "bufferViews": [
            {"buffer": 0, "byteOffset": 0, "byteLength": 36},
            {"buffer": 0, "byteOffset": 36, "byteLength": 24},
            {"buffer": 0, "byteOffset": 60, "byteLength": 6}
          ],
          "accessors": [
            {"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"},
            {"bufferView": 1, "componentType": 5126, "count": 3, "type": "VEC2"},
            {"bufferView": 2, "componentType": 5123, "count": 3, "type": "SCALAR"}
          ],
          "meshes": [{
            "name": "UvQuad",
            "primitives": [{"attributes": {"POSITION": 0, "TEXCOORD_0": 1}, "indices": 2}]
          }],
          "nodes": [{"mesh": 0}],
          "scenes": [{"nodes": [0]}],
          "scene": 0
        }""".toByteArray(Charsets.UTF_8)

        val parsed = MeshUploadEncoder.parseModel(gltfJson, "uv_quad.gltf")
        val uvs = parsed.submeshes[0].uvs
        assertEquals(0.25f, uvs[0], 1e-5f)
        assertEquals(0.8f, uvs[1], 1e-5f)
        assertEquals(0.75f, uvs[2], 1e-5f)
        assertEquals(0.4f, uvs[3], 1e-5f)
        assertEquals(0.5f, uvs[4], 1e-5f)
        assertEquals(0.1f, uvs[5], 1e-5f)
    }

    /** Real JPEG 2000 codestream texture; buildAssetResources rejects non-.j2c bytes. */
    private fun j2cTexture(seed: Byte): ByteArray = J2kEncoder.encode(
        width = 4,
        height = 4,
        components = 3,
        pixels = ByteArray(4 * 4 * 3) { seed },
    ).bytes
}
