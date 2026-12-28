package app.linkpoint.core

import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.scene.ColladaToGltfConverter
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Vec3
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.io.encoding.Base64
import kotlin.math.abs

class ColladaToGltfConverterTest {

    private val sampleZUpCollada = """
        <?xml version="1.0" encoding="utf-8"?>
        <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
          <asset>
            <contributor>
              <authoring_tool>Blender 4.2</authoring_tool>
            </contributor>
            <unit name="centimeter" meter="0.01"/>
            <up_axis>Z_UP</up_axis>
          </asset>
          <library_effects>
            <effect id="Mat-effect">
              <profile_COMMON>
                <technique sid="common">
                  <phong>
                    <diffuse>
                      <color>0.2 0.6 0.8 1.0</color>
                    </diffuse>
                    <shininess>
                      <float>64.0</float>
                    </shininess>
                  </phong>
                </technique>
              </profile_COMMON>
            </effect>
          </library_effects>
          <library_materials>
            <material id="Mat-material" name="TealPaint">
              <instance_effect url="#Mat-effect"/>
            </material>
          </library_materials>
          <library_geometries>
            <geometry id="Tri-mesh" name="TriMesh">
              <mesh>
                <source id="Tri-pos">
                  <float_array id="Tri-pos-array" count="9">0 0 100 100 0 100 0 200 100</float_array>
                  <technique_common>
                    <accessor source="#Tri-pos-array" count="3" stride="3">
                      <param name="X" type="float"/>
                      <param name="Y" type="float"/>
                      <param name="Z" type="float"/>
                    </accessor>
                  </technique_common>
                </source>
                <source id="Tri-nrm">
                  <float_array id="Tri-nrm-array" count="3">0 0 1</float_array>
                  <technique_common>
                    <accessor source="#Tri-nrm-array" count="1" stride="3">
                      <param name="X" type="float"/>
                      <param name="Y" type="float"/>
                      <param name="Z" type="float"/>
                    </accessor>
                  </technique_common>
                </source>
                <source id="Tri-uv">
                  <float_array id="Tri-uv-array" count="6">0 0 1 0 0 1</float_array>
                  <technique_common>
                    <accessor source="#Tri-uv-array" count="3" stride="2">
                      <param name="S" type="float"/>
                      <param name="T" type="float"/>
                    </accessor>
                  </technique_common>
                </source>
                <vertices id="Tri-verts">
                  <input semantic="POSITION" source="#Tri-pos"/>
                </vertices>
                <triangles material="Mat-material" count="1">
                  <input semantic="VERTEX" source="#Tri-verts" offset="0"/>
                  <input semantic="NORMAL" source="#Tri-nrm" offset="1"/>
                  <input semantic="TEXCOORD" source="#Tri-uv" offset="2"/>
                  <p>0 0 0 1 0 1 2 0 2</p>
                </triangles>
              </mesh>
            </geometry>
          </library_geometries>
        </COLLADA>
    """.trimIndent().toByteArray(Charsets.UTF_8)

    @Test
    fun convertsColladaToValidGlbWithAxisAndUnitNormalizationAndMaterial() {
        val res = ColladaToGltfConverter.convert(
            daeBytes = sampleZUpCollada,
            fileName = "crate_mesh.dae",
            options = ColladaToGltfOptions(convertToYUp = true, applyUnitScale = true),
        )

        assertEquals("crate_mesh", res.modelName)
        assertEquals("Z_UP", res.sourceUpAxis)
        assertEquals(0.01f, res.unitMeterScale)
        assertEquals("Blender 4.2", res.authoringTool)
        assertTrue(res.convertedToYUp)
        assertTrue(res.appliedUnitScale)
        assertEquals(1, res.submeshCount)
        assertEquals(3, res.totalVertices)
        assertEquals(1, res.totalTriangles)
        assertEquals(1, res.materials.size)
        assertEquals("TealPaint", res.materials[0].name)

        // Verify valid GLB header and 4-byte alignment
        assertTrue(res.glbBytes.size >= 28)
        assertEquals(0, res.glbBytes.size % 4)
        val bb = ByteBuffer.wrap(res.glbBytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546C67, bb.int) // "glTF"
        assertEquals(2, bb.int) // glTF 2.0
        assertEquals(res.glbBytes.size, bb.int)

        // Verify JSON manifest contents
        val root = Json.parseToJsonElement(res.gltfJson).jsonObject
        assertEquals("2.0", root["asset"]!!.jsonObject["version"]!!.jsonPrimitive.content)
        val materialsJson = root["materials"]!!.jsonArray
        assertEquals(1, materialsJson.size)
        val baseColor = materialsJson[0].jsonObject["pbrMetallicRoughness"]!!
            .jsonObject["baseColorFactor"]!!.jsonArray
        assertTrue(abs(baseColor[0].jsonPrimitive.float - 0.2f) < 1e-4f)
        assertTrue(abs(baseColor[1].jsonPrimitive.float - 0.6f) < 1e-4f)
        assertTrue(abs(baseColor[2].jsonPrimitive.float - 0.8f) < 1e-4f)

        // Verify Z-up -> Y-up + 0.01 scale transform in exported .glb:
        // Original vertex 2: (0, 200, 100) * 0.01 = (0, 2, 1) -> Z_UP to Y_UP (x, z, -y) = (0, 1, -2)
        val rawYUpGlb = MeshUploadEncoder.parseGlb(res.glbBytes, "crate_mesh.glb", convertYUpToZUp = false)
        assertEquals(1, rawYUpGlb.submeshes.size)
        val rawPos = rawYUpGlb.submeshes[0].positions
        assertTrue(abs(rawPos[6] - 0f) < 1e-4f)
        assertTrue(abs(rawPos[7] - 1f) < 1e-4f)
        assertTrue(abs(rawPos[8] - (-2f)) < 1e-4f)

        // Default MeshUploadEncoder.parseGlb rotates Y-up back to Z-up (0, 2, 1) for LLMesh upload
        val roundTripped = MeshUploadEncoder.parseGlb(res.glbBytes, "crate_mesh.glb")
        assertEquals(1, roundTripped.submeshes.size)
        val pos = roundTripped.submeshes[0].positions
        assertTrue(abs(pos[6] - 0f) < 1e-4f)
        assertTrue(abs(pos[7] - 2f) < 1e-4f)
        assertTrue(abs(pos[8] - 1f) < 1e-4f)

        // Verify LLMesh encoding and LlMesh decoding round-trip
        val llBytes = MeshUploadEncoder.encodeToLlMesh(roundTripped)
        val decoded = LlMesh.decode(llBytes)
        assertEquals(1, decoded.faces.size)
        assertEquals(3, decoded.faces[0].vertexCount)
        assertTrue(res.diagnostics.isHealthy)
    }

    @Test
    fun respectsDisabledAxisAndScaleOptions() {
        val res = ColladaToGltfConverter.convert(
            daeBytes = sampleZUpCollada,
            fileName = "raw.dae",
            options = ColladaToGltfOptions(convertToYUp = false, applyUnitScale = false),
        )
        assertFalse(res.convertedToYUp)
        assertFalse(res.appliedUnitScale)
        val pos = res.parsedModel.submeshes[0].positions
        // Original vertex 2 stays (0, 200, 100)
        assertTrue(abs(pos[6] - 0f) < 1e-3f)
        assertTrue(abs(pos[7] - 200f) < 1e-3f)
        assertTrue(abs(pos[8] - 100f) < 1e-3f)
    }

    @Test
    fun meshUploadEncoderParsesEmbeddedGltfJson() {
        val posBuf = ByteBuffer.allocate(3 * 3 * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            putFloat(0f)
            putFloat(0f)
            putFloat(0f)
            putFloat(1f)
            putFloat(0f)
            putFloat(0f)
            putFloat(0f)
            putFloat(1f)
            putFloat(0f)
        }.array()
        val b64 = Base64.Default.encode(posBuf)
        val gltfJson = """
            {
              "asset": { "version": "2.0" },
              "buffers": [{ "uri": "data:application/octet-stream;base64,$b64", "byteLength": ${posBuf.size} }],
              "bufferViews": [{ "buffer": 0, "byteOffset": 0, "byteLength": ${posBuf.size} }],
              "accessors": [{ "bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3" }],
              "meshes": [{ "name": "EmbeddedTri", "primitives": [{ "attributes": { "POSITION": 0 } }] }]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val parsed = MeshUploadEncoder.parseModel(gltfJson, "embedded.gltf")
        assertEquals("embedded", parsed.name)
        assertEquals(1, parsed.submeshes.size)
        assertEquals(3, parsed.totalVertices)
        assertEquals(1, parsed.totalTriangles)
        val ll = MeshUploadEncoder.encodeToLlMesh(parsed)
        val decoded = LlMesh.decode(ll)
        assertEquals(1, decoded.faces.size)
        assertEquals(3, decoded.faces[0].indices.size)
    }

    @Test
    fun meshUploadEncoderParsesEmbeddedGltfJsonWithUnpaddedBase64Uri() {
        // 38 bytes (36 bytes of 3 VEC3 floats + 2 trailing pad bytes) is not a multiple of 3,
        // so standard Base64 requires '==' padding; stripping padding verifies optional-padding decode.
        val posBuf = ByteBuffer.allocate(3 * 3 * 4 + 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            putFloat(0f)
            putFloat(0f)
            putFloat(0f)
            putFloat(1f)
            putFloat(0f)
            putFloat(0f)
            putFloat(0f)
            putFloat(1f)
            putFloat(0f)
        }.array()
        val unpaddedB64 = Base64.Default.withPadding(Base64.PaddingOption.ABSENT).encode(posBuf)
        assertFalse(unpaddedB64.endsWith("="))
        val gltfJson = """
            {
              "asset": { "version": "2.0" },
              "buffers": [{ "uri": "data:application/octet-stream;base64,$unpaddedB64", "byteLength": ${posBuf.size} }],
              "bufferViews": [{ "buffer": 0, "byteOffset": 0, "byteLength": 36 }],
              "accessors": [{ "bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3" }],
              "meshes": [{ "name": "UnpaddedTri", "primitives": [{ "attributes": { "POSITION": 0 } }] }]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val parsed = MeshUploadEncoder.parseModel(gltfJson, "unpadded.gltf")
        assertEquals("unpadded", parsed.name)
        assertEquals(1, parsed.submeshes.size)
        assertEquals(3, parsed.totalVertices)
        assertEquals(1, parsed.totalTriangles)
    }

    @Test
    fun rejectsEmptyOrInvalidColladaXml() {
        assertThrows(IllegalArgumentException::class.java) {
            ColladaToGltfConverter.convert(ByteArray(0), "empty.dae")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ColladaToGltfConverter.convert("<COLLADA><library_geometries/></COLLADA>".toByteArray(), "nogeom.dae")
        }
    }

    @Test
    fun forwardsNormalsAndUvsDeclaredInsideVerticesForBothParsers() {
        // Triangle lies in the XY plane (geometric normal = (0, 0, 1)), while <vertices> supplies
        // custom tilted normals and non-zero UVs so any dropped attribute is immediately detected.
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset>
                <up_axis>Y_UP</up_axis>
              </asset>
              <library_geometries>
                <geometry id="VertAttr-mesh" name="VertAttr">
                  <mesh>
                    <source id="pos-src">
                      <float_array id="pos-arr" count="9">0 0 0  1 0 0  0 1 0</float_array>
                      <technique_common><accessor source="#pos-arr" count="3" stride="3"/></technique_common>
                    </source>
                    <source id="nrm-src">
                      <float_array id="nrm-arr" count="9">0 1 0  0 1 0  1 0 0</float_array>
                      <technique_common><accessor source="#nrm-arr" count="3" stride="3"/></technique_common>
                    </source>
                    <source id="uv-src">
                      <float_array id="uv-arr" count="6">0.25 0.5  0.75 0.5  0.5 0.9</float_array>
                      <technique_common><accessor source="#uv-arr" count="3" stride="2"/></technique_common>
                    </source>
                    <vertices id="verts">
                      <input semantic="POSITION" source="#pos-src"/>
                      <input semantic="NORMAL" source="#nrm-src"/>
                      <input semantic="TEXCOORD" source="#uv-src"/>
                    </vertices>
                    <triangles count="1">
                      <input semantic="VERTEX" source="#verts" offset="0"/>
                      <p>0 1 2</p>
                    </triangles>
                  </mesh>
                </geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val encoderParsed = MeshUploadEncoder.parseCollada(dae, "vert_attr.dae")
        val converterResult = ColladaToGltfConverter.convert(
            daeBytes = dae,
            fileName = "vert_attr.dae",
            options = ColladaToGltfOptions(convertToYUp = false, applyUnitScale = false),
        )

        val encSub = encoderParsed.submeshes.single()
        val convSub = converterResult.parsedModel.submeshes.single()
        for (submesh in listOf(encSub, convSub)) {
            assertEquals(3, submesh.positions.size / 3)
            assertEquals(3, submesh.indices.size)
            // Vertex 2 normal: (1, 0, 0) (invariant under rotation around X)
            assertEquals(1f, submesh.normals[6], 1e-4f)
            assertEquals(0f, submesh.normals[7], 1e-4f)
            assertEquals(0f, submesh.normals[8], 1e-4f)
            // UVs forwarded from <vertices>
            assertEquals(0.25f, submesh.uvs[0], 1e-4f)
            assertEquals(0.5f, submesh.uvs[1], 1e-4f)
            assertEquals(0.75f, submesh.uvs[2], 1e-4f)
            assertEquals(0.5f, submesh.uvs[3], 1e-4f)
            assertEquals(0.5f, submesh.uvs[4], 1e-4f)
            assertEquals(0.9f, submesh.uvs[5], 1e-4f)
        }
        // Converter with convertToYUp = false keeps Y_UP normal (0, 1, 0)
        assertEquals(0f, convSub.normals[0], 1e-4f)
        assertEquals(1f, convSub.normals[1], 1e-4f)
        assertEquals(0f, convSub.normals[2], 1e-4f)
        // MeshUploadEncoder.parseCollada normalizes Y_UP (0, 1, 0) -> Z_UP (0, 0, 1)
        assertEquals(0f, encSub.normals[0], 1e-4f)
        assertEquals(0f, encSub.normals[1], 1e-4f)
        assertEquals(1f, encSub.normals[2], 1e-4f)
    }

    @Test
    fun fanTriangulatesPolylistWithPerPrimitiveAndVerticesInputsAndSkipsDegeneratePolygons() {
        // Includes:
        // - A quad (vcount=4) that fan-triangulates to 2 triangles
        // - A degenerate 2-vertex polygon (vcount=2) that must be skipped
        // - A trailing polygon (vcount=3) with incomplete corner indices that must be ignored cleanly
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset>
                <up_axis>Y_UP</up_axis>
              </asset>
              <library_geometries>
                <geometry id="Poly-mesh" name="PolyQuad">
                  <mesh>
                    <source id="pos-src">
                      <float_array id="pos-arr" count="12">0 0 0  1 0 0  1 1 0  0 1 0</float_array>
                      <technique_common><accessor source="#pos-arr" count="4" stride="3"/></technique_common>
                    </source>
                    <source id="nrm-src">
                      <float_array id="nrm-arr" count="3">0 0 -1</float_array>
                      <technique_common><accessor source="#nrm-arr" count="1" stride="3"/></technique_common>
                    </source>
                    <source id="uv-src">
                      <float_array id="uv-arr" count="8">0 0  1 0  1 1  0 1</float_array>
                      <technique_common><accessor source="#uv-arr" count="4" stride="2"/></technique_common>
                    </source>
                    <vertices id="verts">
                      <input semantic="POSITION" source="#pos-src"/>
                      <input semantic="TEXCOORD" source="#uv-src"/>
                    </vertices>
                    <polylist count="3">
                      <input semantic="VERTEX" source="#verts" offset="0"/>
                      <input semantic="NORMAL" source="#nrm-src" offset="1"/>
                      <vcount>4 2 3</vcount>
                      <p>0 0 1 0 2 0 3 0  0 0 1 0  0 0 1</p>
                    </polylist>
                  </mesh>
                </geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val encoderParsed = MeshUploadEncoder.parseCollada(dae, "poly_quad.dae")
        val converterResult = ColladaToGltfConverter.convert(
            daeBytes = dae,
            fileName = "poly_quad.dae",
            options = ColladaToGltfOptions(convertToYUp = false, applyUnitScale = false),
        )

        val encSub = encoderParsed.submeshes.single()
        val convSub = converterResult.parsedModel.submeshes.single()
        for (submesh in listOf(encSub, convSub)) {
            assertEquals("PolyQuad #0", submesh.name)
            assertEquals(4, submesh.positions.size / 3)
            assertEquals(6, submesh.indices.size) // 2 triangles from the quad; degenerate and truncated polygons skipped
            // <vertices> TEXCOORD preserved for all 4 quad corners
            assertEquals(1f, submesh.uvs[4], 1e-4f)
            assertEquals(1f, submesh.uvs[5], 1e-4f)
            assertEquals(0f, submesh.uvs[6], 1e-4f)
            assertEquals(1f, submesh.uvs[7], 1e-4f)
        }
        // Converter keeps Y_UP per-primitive NORMAL (0, 0, -1)
        assertEquals(0f, convSub.normals[0], 1e-4f)
        assertEquals(0f, convSub.normals[1], 1e-4f)
        assertEquals(-1f, convSub.normals[2], 1e-4f)
        // MeshUploadEncoder.parseCollada rotates Y_UP (0, 0, -1) -> Z_UP (0, 1, 0)
        assertEquals(0f, encSub.normals[0], 1e-4f)
        assertEquals(1f, encSub.normals[1], 1e-4f)
        assertEquals(0f, encSub.normals[2], 1e-4f)
    }

    @Test
    fun primitiveLevelTexcoordOverridesVerticesTexcoordForBothParsers() {
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset>
                <up_axis>Y_UP</up_axis>
              </asset>
              <library_geometries>
                <geometry id="UvOverride-mesh" name="UvOverride">
                  <mesh>
                    <source id="pos-src">
                      <float_array id="pos-arr" count="9">0 0 0  1 0 0  0 1 0</float_array>
                      <technique_common><accessor source="#pos-arr" count="3" stride="3"/></technique_common>
                    </source>
                    <source id="vert-uv-src">
                      <float_array id="vert-uv-arr" count="6">0.1 0.1  0.2 0.2  0.3 0.3</float_array>
                      <technique_common><accessor source="#vert-uv-arr" count="3" stride="2"/></technique_common>
                    </source>
                    <source id="prim-uv-src">
                      <float_array id="prim-uv-arr" count="6">0.25 0.75  0.5 0.5  0.9 0.1</float_array>
                      <technique_common><accessor source="#prim-uv-arr" count="3" stride="2"/></technique_common>
                    </source>
                    <source id="prim-uv2-src">
                      <float_array id="prim-uv2-arr" count="6">0.99 0.99  0.88 0.88  0.77 0.77</float_array>
                      <technique_common><accessor source="#prim-uv2-arr" count="3" stride="2"/></technique_common>
                    </source>
                    <vertices id="verts">
                      <input semantic="POSITION" source="#pos-src"/>
                      <input semantic="TEXCOORD" source="#vert-uv-src"/>
                    </vertices>
                    <triangles count="1">
                      <input semantic="VERTEX" source="#verts" offset="0"/>
                      <input semantic="TEXCOORD" source="#prim-uv-src" offset="1" set="0"/>
                      <input semantic="TEXCOORD" source="#prim-uv2-src" offset="2" set="1"/>
                      <p>0 0 0  1 1 1  2 2 2</p>
                    </triangles>
                  </mesh>
                </geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val encoderSubmesh = MeshUploadEncoder.parseCollada(dae, "uv_override.dae").submeshes.single()
        val converterSubmesh = ColladaToGltfConverter.convert(
            daeBytes = dae,
            fileName = "uv_override.dae",
            options = ColladaToGltfOptions(convertToYUp = false, applyUnitScale = false),
        ).parsedModel.submeshes.single()

        for (submesh in listOf(encoderSubmesh, converterSubmesh)) {
            assertEquals(0.25f, submesh.uvs[0], 1e-4f)
            assertEquals(0.75f, submesh.uvs[1], 1e-4f)
            assertEquals(0.5f, submesh.uvs[2], 1e-4f)
            assertEquals(0.5f, submesh.uvs[3], 1e-4f)
            assertEquals(0.9f, submesh.uvs[4], 1e-4f)
            assertEquals(0.1f, submesh.uvs[5], 1e-4f)
        }
    }

    @Test
    fun negativeVcountInPolylistStopsCleanlyForBothParsers() {
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset>
                <up_axis>Y_UP</up_axis>
              </asset>
              <library_geometries>
                <geometry id="NegVcount-mesh" name="NegVcount">
                  <mesh>
                    <source id="pos-src">
                      <float_array id="pos-arr" count="12">0 0 0  1 0 0  0 1 0  1 1 0</float_array>
                      <technique_common><accessor source="#pos-arr" count="4" stride="3"/></technique_common>
                    </source>
                    <vertices id="verts">
                      <input semantic="POSITION" source="#pos-src"/>
                    </vertices>
                    <polylist count="3">
                      <input semantic="VERTEX" source="#verts" offset="0"/>
                      <vcount>3 -2 3</vcount>
                      <p>0 1 2  1 2 3</p>
                    </polylist>
                  </mesh>
                </geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val encoderSubmesh = MeshUploadEncoder.parseCollada(dae, "neg_vcount.dae").submeshes.single()
        val converterSubmesh = ColladaToGltfConverter.convert(
            daeBytes = dae,
            fileName = "neg_vcount.dae",
            options = ColladaToGltfOptions(convertToYUp = false, applyUnitScale = false),
        ).parsedModel.submeshes.single()

        for (submesh in listOf(encoderSubmesh, converterSubmesh)) {
            assertEquals(3, submesh.positions.size / 3)
            assertEquals(3, submesh.indices.size)
        }
    }

    @Test
    fun bakesColladaNodeTransformsInstanceNodesAndPerInstanceBindMaterial() {
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset>
                <unit name="meter" meter="1.0"/>
                <up_axis>Y_UP</up_axis>
              </asset>
              <library_effects>
                <effect id="Red-eff"><profile_COMMON><technique sid="common"><lambert><diffuse><color>1 0 0 1</color></diffuse></lambert></technique></profile_COMMON></effect>
                <effect id="Blue-eff"><profile_COMMON><technique sid="common"><lambert><diffuse><color>0 0 1 1</color></diffuse></lambert></technique></profile_COMMON></effect>
              </library_effects>
              <library_materials>
                <material id="Red-mat" name="Red"><instance_effect url="#Red-eff"/></material>
                <material id="Blue-mat" name="Blue"><instance_effect url="#Blue-eff"/></material>
              </library_materials>
              <library_geometries>
                <geometry id="Tri-mesh" name="Tri">
                  <mesh>
                    <source id="pos-src">
                      <float_array id="pos-arr" count="9">0 0 0  1 0 0  0 1 0</float_array>
                      <technique_common><accessor source="#pos-arr" count="3" stride="3"/></technique_common>
                    </source>
                    <source id="nrm-src">
                      <float_array id="nrm-arr" count="3">0 0 1</float_array>
                      <technique_common><accessor source="#nrm-arr" count="1" stride="3"/></technique_common>
                    </source>
                    <vertices id="verts"><input semantic="POSITION" source="#pos-src"/></vertices>
                    <triangles material="Slot0" count="1">
                      <input semantic="VERTEX" source="#verts" offset="0"/>
                      <input semantic="NORMAL" source="#nrm-src" offset="1"/>
                      <p>0 0 1 0 2 0</p>
                    </triangles>
                  </mesh>
                </geometry>
              </library_geometries>
              <library_nodes>
                <node id="SharedTriNode" name="SharedTri">
                  <scale>2 3 1</scale>
                  <instance_geometry url="#Tri-mesh">
                    <bind_material><technique_common>
                      <instance_material symbol="Slot0" target="#Blue-mat"/>
                    </technique_common></bind_material>
                  </instance_geometry>
                </node>
              </library_nodes>
              <library_visual_scenes>
                <visual_scene id="Scene">
                  <node id="NodeA">
                    <translate>10 0 0</translate>
                    <rotate>0 0 1 90</rotate>
                    <instance_geometry url="#Tri-mesh">
                      <bind_material><technique_common>
                        <instance_material symbol="Slot0" target="#Red-mat"/>
                      </technique_common></bind_material>
                    </instance_geometry>
                  </node>
                  <node id="NodeB">
                    <translate>0 5 0</translate>
                    <instance_node url="#SharedTriNode"/>
                  </node>
                </visual_scene>
              </library_visual_scenes>
              <scene>
                <instance_visual_scene url="#Scene"/>
              </scene>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val converted = ColladaToGltfConverter.convert(
            daeBytes = dae,
            fileName = "instanced.dae",
            options = ColladaToGltfOptions(convertToYUp = false, applyUnitScale = true),
        )
        assertEquals(2, converted.submeshCount)

        // Instance 0 (NodeA): translate(10,0,0) * rotZ(90deg) maps (1,0,0) -> (10,1,0) and (0,1,0) -> (9,0,0)
        val p0 = converted.parsedModel.submeshes[0].positions
        assertEquals(10f, p0[0], 1e-4f)
        assertEquals(0f, p0[1], 1e-4f)
        assertEquals(10f, p0[3], 1e-4f)
        assertEquals(1f, p0[4], 1e-4f)
        assertEquals(9f, p0[6], 1e-4f)
        assertEquals(0f, p0[7], 1e-4f)

        // Instance 1 (NodeB -> SharedTriNode): translate(0,5,0) * scale(2,3,1) maps (1,0,0) -> (2,5,0), (0,1,0) -> (0,8,0)
        val p1 = converted.parsedModel.submeshes[1].positions
        assertEquals(0f, p1[0], 1e-4f)
        assertEquals(5f, p1[1], 1e-4f)
        assertEquals(2f, p1[3], 1e-4f)
        assertEquals(5f, p1[4], 1e-4f)
        assertEquals(0f, p1[6], 1e-4f)
        assertEquals(8f, p1[7], 1e-4f)

        // Per-instance <bind_material> assigned distinct materials (Red=0, Blue=1).
        val rootJson = Json.parseToJsonElement(converted.gltfJson).jsonObject
        val primsJson = rootJson["meshes"]!!.jsonArray[0].jsonObject["primitives"]!!.jsonArray
        assertEquals(0, primsJson[0].jsonObject["material"]!!.jsonPrimitive.int)
        assertEquals(1, primsJson[1].jsonObject["material"]!!.jsonPrimitive.int)

        // MeshUploadEncoder.parseCollada produces the same two transformed instances normalized from Y_UP to Z_UP:
        // (2, 5, 0) -> (2, 0, 5) and (0, 8, 0) -> (0, 0, 8).
        val encoderModel = MeshUploadEncoder.parseCollada(dae, "instanced.dae")
        assertEquals(2, encoderModel.submeshes.size)
        assertEquals(2f, encoderModel.submeshes[1].positions[3], 1e-4f)
        assertEquals(0f, encoderModel.submeshes[1].positions[7], 1e-4f)
        assertEquals(8f, encoderModel.submeshes[1].positions[8], 1e-4f)
    }

    @Test
    fun negativeScaleColladaNodeFlipsWindingAndPassesDiagnostics() {
        val box = PrimVolume.build(PrimParams(), detail = 24)
        val exported = PrimToColladaExporter.exportPrimMesh(
            mesh = box,
            name = "MirroredBox",
            scale = Vec3(-2f, 3f, 4f),
        )

        val converted = ColladaToGltfConverter.convert(exported.daeBytes, "MirroredBox.dae")
        assertTrue("Expected healthy diagnostics, got ${converted.diagnostics.anomalies}", converted.diagnostics.isHealthy)
        assertFalse(MeshAnomalyType.REVERSED_NORMALS in converted.diagnostics.anomalies)
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in converted.diagnostics.anomalies)
        val glbPkg = MeshUploadEncoder.encodeMultiLodPackage(MeshUploadEncoder.parseGlb(converted.glbBytes))
        assertEquals(2f, glbPkg.boundsSize[0], 1e-3f)
        assertEquals(3f, glbPkg.boundsSize[1], 1e-3f)
        assertEquals(4f, glbPkg.boundsSize[2], 1e-3f)

        val daeModel = MeshUploadEncoder.parseCollada(exported.daeBytes, "MirroredBox.dae")
        val daeDiag = MeshAssetDiagnostics.analyzeAsset(
            assetId = "test:mirrored",
            name = "MirroredBox",
            sourceKind = MeshAssetSourceKind.LLMESH,
            lod = "HIGH",
            faces = daeModel.submeshes.mapIndexed { idx, sm ->
                MeshFace(idx, sm.positions, sm.normals, sm.uvs, sm.indices)
            },
        )
        assertTrue("Expected healthy parseCollada diagnostics, got ${daeDiag.anomalies}", daeDiag.isHealthy)
        assertFalse(MeshAnomalyType.REVERSED_NORMALS in daeDiag.anomalies)
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in daeDiag.anomalies)
    }

    @Test
    fun cyclicColladaInstanceNodeTerminatesSafely() {
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <library_geometries>
                <geometry id="G0"><mesh>
                  <source id="p"><float_array id="pa" count="9">0 0 0 1 0 0 0 1 0</float_array>
                    <technique_common><accessor source="#pa" count="3" stride="3"/></technique_common></source>
                  <vertices id="v"><input semantic="POSITION" source="#p"/></vertices>
                  <triangles count="1"><input semantic="VERTEX" source="#v" offset="0"/><p>0 1 2</p></triangles>
                </mesh></geometry>
              </library_geometries>
              <library_nodes>
                <node id="CycleA"><instance_geometry url="#G0"/><instance_node url="#CycleB"/></node>
                <node id="CycleB"><instance_node url="#CycleA"/></node>
              </library_nodes>
              <library_visual_scenes>
                <visual_scene id="Scene"><node id="Root"><instance_node url="#CycleA"/></node></visual_scene>
              </library_visual_scenes>
              <scene><instance_visual_scene url="#Scene"/></scene>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val parsed = MeshUploadEncoder.parseCollada(dae, "cyclic.dae")
        assertEquals(1, parsed.submeshes.size)
        assertEquals(1, parsed.totalTriangles)
    }

    @Test
    fun gltfNestedNodeTransformsAndNegativeScaleBakeCorrectlyAndGuardCycles() {
        // Build a closed unit box mesh in a single embedded .gltf buffer (positions, normals, indices).
        val box = PrimVolume.build(PrimParams(), detail = 24)
        val mergedPos = ArrayList<Float>()
        val mergedNorm = ArrayList<Float>()
        val mergedIdx = ArrayList<Int>()
        var vertBase = 0
        for (face in box.faces) {
            for (v in face.positions) mergedPos += v
            for (n in face.normals) mergedNorm += n
            for (idx in face.indices) mergedIdx += (vertBase + idx)
            vertBase += face.vertexCount
        }
        val posBytes = ByteBuffer.allocate(mergedPos.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (v in mergedPos) putFloat(v)
        }.array()
        val normBytes = ByteBuffer.allocate(mergedNorm.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (v in mergedNorm) putFloat(v)
        }.array()
        val idxBytes = ByteBuffer.allocate(mergedIdx.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (i in mergedIdx) putShort(i.toShort())
        }.array()
        val combined = posBytes + normBytes + idxBytes
        val b64 = Base64.Default.encode(combined)

        // Node 0 (parent): translation [10, 0, 0], rotation +90 deg around Z ([0, 0, sin(45), cos(45)]), scale [1, 1, 1]
        // Node 1 (child of 0): column-major matrix = translate(0, 2, 0) * scale(2, 4, 6)
        //   In parent space, child center is (0, 2, 0) -> rotated +90 deg Z -> (-2, 0, 0) + (10, 0, 0) = (8, 0, 0).
        //   Extents (2, 4, 6) rotated +90 deg Z -> (4, 2, 6), so child spans [6, 10] x [-1, 1] x [-3, 3].
        // Node 2 (root sibling): negative scale [-2, 2, 2] at translation [0, 0, 0] -> spans [-1, 1] x [-1, 1] x [-1, 1].
        // Combined bounds: X in [-1, 10] (11), Y in [-1, 1] (2), Z in [-3, 3] (6).
        val s45 = 0.70710677f
        val gltfJson = """
            {
              "asset": { "version": "2.0" },
              "scene": 0,
              "scenes": [{ "nodes": [0, 2] }],
              "nodes": [
                { "name": "Parent", "translation": [10, 0, 0], "rotation": [0, 0, $s45, $s45], "children": [1] },
                { "name": "Child", "mesh": 0, "matrix": [2,0,0,0, 0,4,0,0, 0,0,6,0, 0,2,0,1] },
                { "name": "Mirrored", "mesh": 0, "scale": [-2, 2, 2] }
              ],
              "meshes": [{
                "name": "UnitBox",
                "primitives": [{
                  "attributes": { "POSITION": 0, "NORMAL": 1 },
                  "indices": 2
                }]
              }],
              "buffers": [{ "uri": "data:application/octet-stream;base64,$b64", "byteLength": ${combined.size} }],
              "bufferViews": [
                { "buffer": 0, "byteOffset": 0, "byteLength": ${posBytes.size} },
                { "buffer": 0, "byteOffset": ${posBytes.size}, "byteLength": ${normBytes.size} },
                { "buffer": 0, "byteOffset": ${posBytes.size + normBytes.size}, "byteLength": ${idxBytes.size} }
              ],
              "accessors": [
                { "bufferView": 0, "componentType": 5126, "count": ${mergedPos.size / 3}, "type": "VEC3" },
                { "bufferView": 1, "componentType": 5126, "count": ${mergedNorm.size / 3}, "type": "VEC3" },
                { "bufferView": 2, "componentType": 5123, "count": ${mergedIdx.size}, "type": "SCALAR" }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        // In glTF Y-up space, bounds are (11, 2, 6); MeshUploadEncoder normalizes Y-up -> Z-up to (11, 6, 2).
        val parsed = MeshUploadEncoder.parseModel(gltfJson, "nested_nodes.gltf")
        assertEquals(2, parsed.submeshes.size)
        val pkg = MeshUploadEncoder.encodeMultiLodPackage(parsed)
        assertEquals(11f, pkg.boundsSize[0], 1e-3f)
        assertEquals(6f, pkg.boundsSize[1], 1e-3f)
        assertEquals(2f, pkg.boundsSize[2], 1e-3f)

        // All normals must be unit-length and pass diagnostics without REVERSED_NORMALS or DEGENERATE_NORMALS.
        for (sm in parsed.submeshes) {
            var i = 0
            while (i + 2 < sm.normals.size) {
                val len = kotlin.math.sqrt(
                    sm.normals[i] * sm.normals[i] +
                        sm.normals[i + 1] * sm.normals[i + 1] +
                        sm.normals[i + 2] * sm.normals[i + 2],
                )
                assertEquals(1f, len, 1e-3f)
                i += 3
            }
        }
        val diag = MeshAssetDiagnostics.analyzeAsset(
            assetId = "test:gltf_nested",
            name = "nested_nodes",
            sourceKind = MeshAssetSourceKind.LLMESH,
            lod = "HIGH",
            faces = parsed.submeshes.mapIndexed { idx, sm ->
                MeshFace(idx, sm.positions, sm.normals, sm.uvs, sm.indices)
            },
        )
        assertTrue("Expected healthy glTF diagnostics, got ${diag.anomalies}", diag.isHealthy)
        assertFalse(MeshAnomalyType.REVERSED_NORMALS in diag.anomalies)
        assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in diag.anomalies)

        // Cyclic glTF children must terminate safely without stack overflow.
        val cyclicGltf = """
            {
              "asset": { "version": "2.0" },
              "nodes": [
                { "mesh": 0, "children": [1] },
                { "children": [0] }
              ],
              "meshes": [{
                "name": "CyclicBox",
                "primitives": [{ "attributes": { "POSITION": 0 }, "indices": 2 }]
              }],
              "buffers": [{ "uri": "data:application/octet-stream;base64,$b64", "byteLength": ${combined.size} }],
              "bufferViews": [
                { "buffer": 0, "byteOffset": 0, "byteLength": ${posBytes.size} },
                { "buffer": 0, "byteOffset": ${posBytes.size}, "byteLength": ${normBytes.size} },
                { "buffer": 0, "byteOffset": ${posBytes.size + normBytes.size}, "byteLength": ${idxBytes.size} }
              ],
              "accessors": [
                { "bufferView": 0, "componentType": 5126, "count": ${mergedPos.size / 3}, "type": "VEC3" },
                { "bufferView": 1, "componentType": 5126, "count": ${mergedNorm.size / 3}, "type": "VEC3" },
                { "bufferView": 2, "componentType": 5123, "count": ${mergedIdx.size}, "type": "SCALAR" }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val cyclicParsed = MeshUploadEncoder.parseModel(cyclicGltf, "cyclic.gltf")
        assertTrue(cyclicParsed.submeshes.isNotEmpty())
    }

    @Test
    fun parseColladaNormalizesYUpAndXUpToZUpWhilePreservingZUpAndWinding() {
        fun buildBoxCollada(upAxis: String, sx: Float, sy: Float, sz: Float): ByteArray {
            val box = PrimVolume.build(PrimParams(), detail = 24)
            val baseDae = PrimToColladaExporter.exportPrimMesh(
                mesh = box,
                name = "AxisBox",
                scale = Vec3(sx, sy, sz),
            ).daeBytes.toString(Charsets.UTF_8)
            return baseDae.replace("<up_axis>Z_UP</up_axis>", "<up_axis>$upAxis</up_axis>")
                .toByteArray(Charsets.UTF_8)
        }

        // Z_UP (2, 3, 4) -> stays (2, 3, 4)
        val zUpModel = MeshUploadEncoder.parseCollada(buildBoxCollada("Z_UP", 2f, 3f, 4f), "z_up.dae")
        val zUpPkg = MeshUploadEncoder.encodeMultiLodPackage(zUpModel)
        assertEquals(2f, zUpPkg.boundsSize[0], 1e-3f)
        assertEquals(3f, zUpPkg.boundsSize[1], 1e-3f)
        assertEquals(4f, zUpPkg.boundsSize[2], 1e-3f)

        // Y_UP (2, 4, 3) -> Z_UP (2, 3, 4) via (x, -z, y)
        val yUpModel = MeshUploadEncoder.parseCollada(buildBoxCollada("Y_UP", 2f, 4f, 3f), "y_up.dae")
        val yUpPkg = MeshUploadEncoder.encodeMultiLodPackage(yUpModel)
        assertEquals(2f, yUpPkg.boundsSize[0], 1e-3f)
        assertEquals(3f, yUpPkg.boundsSize[1], 1e-3f)
        assertEquals(4f, yUpPkg.boundsSize[2], 1e-3f)

        // X_UP (4, 2, 3) -> Z_UP (2, 3, 4) via (-y, -z, x)
        val xUpModel = MeshUploadEncoder.parseCollada(buildBoxCollada("X_UP", 4f, 2f, 3f), "x_up.dae")
        val xUpPkg = MeshUploadEncoder.encodeMultiLodPackage(xUpModel)
        assertEquals(2f, xUpPkg.boundsSize[0], 1e-3f)
        assertEquals(3f, xUpPkg.boundsSize[1], 1e-3f)
        assertEquals(4f, xUpPkg.boundsSize[2], 1e-3f)

        for ((label, model) in listOf("Z_UP" to zUpModel, "Y_UP" to yUpModel, "X_UP" to xUpModel)) {
            val diag = MeshAssetDiagnostics.analyzeAsset(
                assetId = "test:$label",
                name = label,
                sourceKind = MeshAssetSourceKind.LLMESH,
                lod = "HIGH",
                faces = model.submeshes.mapIndexed { idx, sm ->
                    MeshFace(idx, sm.positions, sm.normals, sm.uvs, sm.indices)
                },
            )
            assertTrue("Expected healthy diagnostics for $label, got ${diag.anomalies}", diag.isHealthy)
            assertFalse(MeshAnomalyType.REVERSED_NORMALS in diag.anomalies)
            assertFalse(MeshAnomalyType.DEGENERATE_NORMALS in diag.anomalies)
        }
    }

    @Test
    fun parsesAOneAndRgbZeroTransparencyForTexturedAndUntexturedMaterialsAndSetsAlphaModeBlend() {
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x01, 0x02, 0x03, 0x04, 0x05,
        )
        val dataUri = "data:image/png;base64,${Base64.Default.encode(pngBytes)}"
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset><up_axis>Z_UP</up_axis></asset>
              <library_images>
                <image id="img_glass" name="glass"><init_from>$dataUri</init_from></image>
              </library_images>
              <library_effects>
                <effect id="eff_aone">
                  <profile_COMMON>
                    <newparam sid="surf"><surface type="2D"><init_from>img_glass</init_from></surface></newparam>
                    <newparam sid="samp"><sampler2D><source>surf</source></sampler2D></newparam>
                    <technique sid="common">
                      <phong>
                        <diffuse><texture texture="samp" texcoord="UVMap"/></diffuse>
                        <transparent opaque="A_ONE"><color>0 0 0 1</color></transparent>
                        <transparency><float>0.35</float></transparency>
                      </phong>
                    </technique>
                  </profile_COMMON>
                </effect>
                <effect id="eff_rgbzero">
                  <profile_COMMON>
                    <technique sid="common">
                      <lambert>
                        <diffuse><color>0.8 0.4 0.2 1.0</color></diffuse>
                        <transparent opaque="RGB_ZERO"><color>1 1 1 1</color></transparent>
                        <transparency><float>0.7</float></transparency>
                      </lambert>
                    </technique>
                  </profile_COMMON>
                </effect>
                <effect id="eff_opaque">
                  <profile_COMMON>
                    <technique sid="common">
                      <phong>
                        <diffuse><color>0.5 0.5 0.5 1.0</color></diffuse>
                        <transparent opaque="A_ONE"><color>0 0 0 1</color></transparent>
                        <transparency><float>1.0</float></transparency>
                      </phong>
                    </technique>
                  </profile_COMMON>
                </effect>
              </library_effects>
              <library_materials>
                <material id="mat_aone" name="AOneGlass"><instance_effect url="#eff_aone"/></material>
                <material id="mat_rgbzero" name="RgbZeroGlass"><instance_effect url="#eff_rgbzero"/></material>
                <material id="mat_opaque" name="OpaqueStone"><instance_effect url="#eff_opaque"/></material>
              </library_materials>
              <library_geometries>
                <geometry id="TriMesh" name="TriMesh">
                  <mesh>
                    <source id="pos">
                      <float_array id="pos-arr" count="9">0 0 0 1 0 0 0 1 0</float_array>
                      <technique_common><accessor source="#pos-arr" count="3" stride="3"><param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/></accessor></technique_common>
                    </source>
                    <vertices id="verts"><input semantic="POSITION" source="#pos"/></vertices>
                    <triangles material="mat_aone" count="1"><input semantic="VERTEX" source="#verts" offset="0"/><p>0 1 2</p></triangles>
                    <triangles material="mat_rgbzero" count="1"><input semantic="VERTEX" source="#verts" offset="0"/><p>0 1 2</p></triangles>
                    <triangles material="mat_opaque" count="1"><input semantic="VERTEX" source="#verts" offset="0"/><p>0 1 2</p></triangles>
                  </mesh>
                </geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val res = ColladaToGltfConverter.convert(dae, "glass_panel.dae")
        assertEquals(3, res.materials.size)
        assertEquals(0.35f, res.materials[0].baseColorFactor[3], 1e-4f)
        assertEquals(0.30f, res.materials[1].baseColorFactor[3], 1e-4f)
        assertEquals(1.0f, res.materials[2].baseColorFactor[3], 1e-4f)

        val root = Json.parseToJsonElement(res.gltfJson).jsonObject
        val matsJson = root["materials"]!!.jsonArray
        assertEquals("BLEND", matsJson[0].jsonObject["alphaMode"]!!.jsonPrimitive.content)
        assertEquals(0, matsJson[0].jsonObject["pbrMetallicRoughness"]!!.jsonObject["baseColorTexture"]!!.jsonObject["index"]!!.jsonPrimitive.int)
        assertEquals("BLEND", matsJson[1].jsonObject["alphaMode"]!!.jsonPrimitive.content)
        assertFalse("Opaque material must not set alphaMode", "alphaMode" in matsJson[2].jsonObject)

        val extracted = MeshUploadEncoder.extractEmbeddedTexturesFromGltf(res.glbBytes, "glass_panel.glb")
        assertEquals(1, extracted.size)
        assertTrue(pngBytes.contentEquals(extracted[0]))
    }

    @Test
    fun embedsDataUriAndCompanionImagesWithFourByteAlignmentAndRelativeUriFallback() {
        // Odd byte lengths verify 4-byte alignment padding between image bufferViews.
        val pngBytes = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x11, 0x22, 0x33,
        ) // 11 bytes
        val jpgBytes = byteArrayOf(
            0xFF.toByte(),
            0xD8.toByte(),
            0xFF.toByte(),
            0xE0.toByte(),
            0x00,
            0x10,
            0x4A,
        ) // 7 bytes
        val dataUri = "data:image/png;base64,${Base64.Default.encode(pngBytes)}"
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset><up_axis>Z_UP</up_axis></asset>
              <library_images>
                <image id="img_inline" name="inlinePng"><init_from>$dataUri</init_from></image>
                <image id="img_companion" name="companionJpg"><init_from>textures/albedo.jpg</init_from></image>
                <image id="img_missing" name="missingPng"><init_from>missing.png</init_from></image>
              </library_images>
              <library_effects>
                <effect id="eff_0">
                  <profile_COMMON>
                    <newparam sid="s0"><surface type="2D"><init_from>img_companion</init_from></surface></newparam>
                    <newparam sid="t0"><sampler2D><source>s0</source></sampler2D></newparam>
                    <technique sid="common"><phong><diffuse><texture texture="t0" texcoord="UVMap"/></diffuse></phong></technique>
                  </profile_COMMON>
                </effect>
              </library_effects>
              <library_materials>
                <material id="mat_0" name="Albedo"><instance_effect url="#eff_0"/></material>
              </library_materials>
              <library_geometries>
                <geometry id="G"><mesh>
                  <source id="p"><float_array id="pa" count="9">0 0 0 1 0 0 0 1 0</float_array>
                    <technique_common><accessor source="#pa" count="3" stride="3"><param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/></accessor></technique_common></source>
                  <vertices id="v"><input semantic="POSITION" source="#p"/></vertices>
                  <triangles material="mat_0" count="1"><input semantic="VERTEX" source="#v" offset="0"/><p>0 1 2</p></triangles>
                </mesh></geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val res = ColladaToGltfConverter.convert(
            daeBytes = dae,
            fileName = "companion.dae",
            imageResolver = { rel -> if (rel == "textures/albedo.jpg") jpgBytes else null },
        )
        assertEquals(0, res.glbBytes.size % 4)
        val root = Json.parseToJsonElement(res.gltfJson).jsonObject
        val imagesJson = root["images"]!!.jsonArray
        val bufferViewsJson = root["bufferViews"]!!.jsonArray
        val texturesJson = root["textures"]!!.jsonArray
        val samplersJson = root["samplers"]!!.jsonArray
        assertEquals(3, imagesJson.size)
        assertEquals(3, texturesJson.size)
        assertEquals(1, samplersJson.size)

        val bv0 = bufferViewsJson[imagesJson[0].jsonObject["bufferView"]!!.jsonPrimitive.int].jsonObject
        val bv1 = bufferViewsJson[imagesJson[1].jsonObject["bufferView"]!!.jsonPrimitive.int].jsonObject
        assertEquals(0, bv0["byteOffset"]!!.jsonPrimitive.int % 4)
        assertEquals(0, bv1["byteOffset"]!!.jsonPrimitive.int % 4)
        assertFalse("Image bufferView must not set target", "target" in bv0)
        assertFalse("Image bufferView must not set target", "target" in bv1)
        assertEquals("image/png", imagesJson[0].jsonObject["mimeType"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", imagesJson[1].jsonObject["mimeType"]!!.jsonPrimitive.content)
        assertEquals("missing.png", imagesJson[2].jsonObject["uri"]!!.jsonPrimitive.content)

        val extracted = MeshUploadEncoder.extractEmbeddedTexturesFromGltf(res.glbBytes, "companion.glb")
        assertEquals(2, extracted.size)
        assertTrue(pngBytes.contentEquals(extracted[0]))
        assertTrue(jpgBytes.contentEquals(extracted[1]))
    }

    @Test
    fun rejectsPathTraversalNetworkUrisAndDisallowedMimeTypes() {
        val svgDataUri = "data:image/svg+xml;base64,${Base64.Default.encode("<svg/>".toByteArray())}"
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset><up_axis>Z_UP</up_axis></asset>
              <library_images>
                <image id="img_trav"><init_from>../secret.png</init_from></image>
                <image id="img_enc_trav"><init_from>%2e%2e/secret.png</init_from></image>
                <image id="img_abs"><init_from>/etc/passwd</init_from></image>
                <image id="img_https"><init_from>https://evil.example/tex.png</init_from></image>
                <image id="img_http"><init_from>http://evil.example/tex.png</init_from></image>
                <image id="img_file"><init_from>file:///etc/passwd</init_from></image>
                <image id="img_svg"><init_from>$svgDataUri</init_from></image>
                <image id="img_badbytes"><init_from>textures/corrupt.png</init_from></image>
              </library_images>
              <library_geometries>
                <geometry id="G"><mesh>
                  <source id="p"><float_array id="pa" count="9">0 0 0 1 0 0 0 1 0</float_array>
                    <technique_common><accessor source="#pa" count="3" stride="3"><param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/></accessor></technique_common></source>
                  <vertices id="v"><input semantic="POSITION" source="#p"/></vertices>
                  <triangles count="1"><input semantic="VERTEX" source="#v" offset="0"/><p>0 1 2</p></triangles>
                </mesh></geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val resolverCalls = ArrayList<String>()
        val res = ColladaToGltfConverter.convert(
            daeBytes = dae,
            fileName = "untrusted.dae",
            imageResolver = { path ->
                resolverCalls += path
                "not-a-valid-image".toByteArray(Charsets.UTF_8)
            },
        )
        assertEquals(listOf("textures/corrupt.png"), resolverCalls)
        val root = Json.parseToJsonElement(res.gltfJson).jsonObject
        assertFalse("No unsafe or invalid images should be emitted", "images" in root)
        assertTrue(MeshUploadEncoder.extractEmbeddedTexturesFromGltf(res.glbBytes, "untrusted.glb").isEmpty())
    }

    @Test
    fun flipsVerticalUvsInGlbAndRestoresBottomLeftUvsThroughMeshUploadEncoder() {
        val dae = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <asset><up_axis>Z_UP</up_axis></asset>
              <library_geometries>
                <geometry id="UvTri"><mesh>
                  <source id="p"><float_array id="pa" count="9">0 0 0 1 0 0 0 1 0</float_array>
                    <technique_common><accessor source="#pa" count="3" stride="3"><param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/></accessor></technique_common></source>
                  <source id="uv"><float_array id="uva" count="6">0.1 0.2 0.8 0.35 0.4 0.9</float_array>
                    <technique_common><accessor source="#uva" count="3" stride="2"><param name="S" type="float"/><param name="T" type="float"/></accessor></technique_common></source>
                  <vertices id="v"><input semantic="POSITION" source="#p"/></vertices>
                  <triangles count="1">
                    <input semantic="VERTEX" source="#v" offset="0"/>
                    <input semantic="TEXCOORD" source="#uv" offset="1"/>
                    <p>0 0 1 1 2 2</p>
                  </triangles>
                </mesh></geometry>
              </library_geometries>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val res = ColladaToGltfConverter.convert(dae, "uv_tri.dae")

        // Inspect raw glTF 2.0 TEXCOORD_0 bytes inside the GLB binary chunk -> must be top-left (1 - v)
        val root = Json.parseToJsonElement(res.gltfJson).jsonObject
        val uvAccessorIdx = root["meshes"]!!.jsonArray[0].jsonObject["primitives"]!!.jsonArray[0]
            .jsonObject["attributes"]!!.jsonObject["TEXCOORD_0"]!!.jsonPrimitive.int
        val uvBvIdx = root["accessors"]!!.jsonArray[uvAccessorIdx].jsonObject["bufferView"]!!.jsonPrimitive.int
        val uvBv = root["bufferViews"]!!.jsonArray[uvBvIdx].jsonObject
        val uvOffset = uvBv["byteOffset"]!!.jsonPrimitive.int

        val glbBuf = ByteBuffer.wrap(res.glbBytes).order(ByteOrder.LITTLE_ENDIAN)
        glbBuf.position(12)
        val jsonChunkLen = glbBuf.int
        glbBuf.int // JSON chunk type
        val binStart = 12 + 8 + jsonChunkLen + 8
        glbBuf.position(binStart + uvOffset)
        val glbUvs = FloatArray(6) { glbBuf.float }
        assertEquals(0.1f, glbUvs[0], 1e-5f)
        assertEquals(0.8f, glbUvs[1], 1e-5f) // 1 - 0.2
        assertEquals(0.8f, glbUvs[2], 1e-5f)
        assertEquals(0.65f, glbUvs[3], 1e-5f) // 1 - 0.35
        assertEquals(0.4f, glbUvs[4], 1e-5f)
        assertEquals(0.1f, glbUvs[5], 1e-5f) // 1 - 0.9

        // Round-trip through MeshUploadEncoder.parseGlb restores original Second Life bottom-left UVs
        val parsed = MeshUploadEncoder.parseGlb(res.glbBytes, "uv_tri.glb")
        val restored = parsed.submeshes[0].uvs
        assertEquals(0.1f, restored[0], 1e-5f)
        assertEquals(0.2f, restored[1], 1e-5f)
        assertEquals(0.8f, restored[2], 1e-5f)
        assertEquals(0.35f, restored[3], 1e-5f)
        assertEquals(0.4f, restored[4], 1e-5f)
        assertEquals(0.9f, restored[5], 1e-5f)
    }
}
