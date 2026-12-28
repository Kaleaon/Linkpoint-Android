package app.linkpoint.core.scene

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Public synthetic DCC fixtures; no resident files or simulator access. */
class LocalMeshSkinBasisTest {
    private fun minimalRiggedCollada(): ByteArray = """
        <?xml version="1.0" encoding="utf-8"?>
        <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
          <asset><up_axis>Z_UP</up_axis></asset>
          <library_geometries>
            <geometry id="cube-mesh" name="Cube">
              <mesh>
                <source id="cube-pos">
                  <float_array id="cube-pos-arr" count="12">
                    0 0 0  1 0 0  0 1 0  0 0 1
                  </float_array>
                  <technique_common>
                    <accessor source="#cube-pos-arr" count="4" stride="3">
                      <param name="X" type="float"/><param name="Y" type="float"/><param name="Z" type="float"/>
                    </accessor>
                  </technique_common>
                </source>
                <vertices id="cube-verts">
                  <input semantic="POSITION" source="#cube-pos"/>
                </vertices>
                <triangles count="2">
                  <input semantic="VERTEX" source="#cube-verts" offset="0"/>
                  <p>0 1 2  0 2 3</p>
                </triangles>
              </mesh>
            </geometry>
          </library_geometries>
          <library_controllers>
            <controller id="cube-skin">
              <skin source="#cube-mesh">
                <bind_shape_matrix>1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1</bind_shape_matrix>
                <source id="skin-joints">
                  <Name_array id="skin-joints-arr" count="2">hips abdomen</Name_array>
                  <technique_common>
                    <accessor source="#skin-joints-arr" count="2" stride="1">
                      <param name="JOINT" type="name"/>
                    </accessor>
                  </technique_common>
                </source>
                <source id="skin-invbind">
                  <float_array id="skin-invbind-arr" count="32">
                    1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1
                    1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1
                  </float_array>
                  <technique_common>
                    <accessor source="#skin-invbind-arr" count="2" stride="16">
                      <param name="TRANSFORM" type="float4x4"/>
                    </accessor>
                  </technique_common>
                </source>
                <source id="skin-weights">
                  <float_array id="skin-weights-arr" count="3">1.0 0.6 0.4</float_array>
                  <technique_common>
                    <accessor source="#skin-weights-arr" count="3" stride="1">
                      <param name="WEIGHT" type="float"/>
                    </accessor>
                  </technique_common>
                </source>
                <joints>
                  <input semantic="JOINT" source="#skin-joints"/>
                  <input semantic="INV_BIND_MATRIX" source="#skin-invbind"/>
                </joints>
                <vertex_weights count="4">
                  <input semantic="JOINT" source="#skin-joints" offset="0"/>
                  <input semantic="WEIGHT" source="#skin-weights" offset="1"/>
                  <vcount>1 2 2 1</vcount>
                  <v>0 0  0 1 1 2  0 1 1 2  1 0</v>
                </vertex_weights>
              </skin>
            </controller>
          </library_controllers>
          <library_visual_scenes>
            <visual_scene id="Scene">
              <node id="RiggedMesh">
                <instance_controller url="#cube-skin"/>
              </node>
            </visual_scene>
          </library_visual_scenes>
        </COLLADA>
    """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun minimalRiggedGltf(inverseBindTranslationY: Float = 0f): ByteArray {
        val buf = ByteBuffer.allocate(3 * 12 + 3 * 4 + 3 * 16 + 3 * 2 + 2 * 64).order(ByteOrder.LITTLE_ENDIAN)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(1f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(1f)
        buf.putFloat(0f)
        buf.put(0)
        buf.put(1)
        buf.put(0)
        buf.put(0)
        buf.put(0)
        buf.put(1)
        buf.put(0)
        buf.put(0)
        buf.put(1)
        buf.put(0)
        buf.put(0)
        buf.put(0)
        buf.putFloat(0.7f)
        buf.putFloat(0.3f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0.5f)
        buf.putFloat(0.5f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(1.0f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putShort(0)
        buf.putShort(1)
        buf.putShort(2)
        repeat(2) {
            val id = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, inverseBindTranslationY, 0f, 1f,
            )
            for (f in id) buf.putFloat(f)
        }
        val b64 = Base64.getEncoder().encodeToString(buf.array())
        val json = """
            {
              "asset": { "version": "2.0" },
              "buffers": [{ "uri": "data:application/octet-stream;base64,$b64", "byteLength": ${buf.capacity()} }],
              "bufferViews": [
                { "buffer": 0, "byteOffset": 0, "byteLength": 36 },
                { "buffer": 0, "byteOffset": 36, "byteLength": 12 },
                { "buffer": 0, "byteOffset": 48, "byteLength": 48 },
                { "buffer": 0, "byteOffset": 96, "byteLength": 6 },
                { "buffer": 0, "byteOffset": 102, "byteLength": 128 }
              ],
              "accessors": [
                { "bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3" },
                { "bufferView": 1, "componentType": 5121, "count": 3, "type": "VEC4" },
                { "bufferView": 2, "componentType": 5126, "count": 3, "type": "VEC4" },
                { "bufferView": 3, "componentType": 5123, "count": 3, "type": "SCALAR" },
                { "bufferView": 4, "componentType": 5126, "count": 2, "type": "MAT4" }
              ],
              "nodes": [
                { "name": "lCollar" },
                { "name": "rCollar" },
                { "name": "MeshNode", "mesh": 0, "skin": 0 }
              ],
              "skins": [
                { "inverseBindMatrices": 4, "joints": [0, 1] }
              ],
              "meshes": [
                {
                  "primitives": [{
                    "attributes": { "POSITION": 0, "JOINTS_0": 1, "WEIGHTS_0": 2 },
                    "indices": 3
                  }]
                }
              ]
            }
        """.trimIndent()
        return json.toByteArray(Charsets.UTF_8)
    }

    @Test
    fun gltfRiggedBasisConversionKeepsInverseBindAlignedWithConvertedVertices() {
        val bytes = minimalRiggedGltf(inverseBindTranslationY = 2f)
        val raw = MeshUploadEncoder.parseGltfJson(bytes, "rigged.gltf", convertYUpToZUp = false)
        val converted = MeshUploadEncoder.parseGltfJson(bytes, "rigged.gltf")
        val manuallyConverted = MeshUploadEncoder.normalizeModelToZUp(raw, "Y_UP")
        val rawSkin = requireNotNull(raw.skin)
        val skin = requireNotNull(converted.skin)
        val manualSkin = requireNotNull(manuallyConverted.skin)
        assertEquals(2f, rawSkin.inverseBind.first()[13], 0.0001f)
        assertEquals(0f, skin.inverseBind.first()[13], 0.0001f)
        assertEquals(2f, skin.inverseBind.first()[14], 0.0001f)
        assertArrayEquals(skin.inverseBind.first(), manualSkin.inverseBind.first(), 0.0001f)
        assertArrayEquals(converted.submeshes.first().positions, manuallyConverted.submeshes.first().positions, 0.0001f)
        assertSame(converted, MeshUploadEncoder.normalizeModelToZUp(converted, "Z_UP"))

        val sourceResult = transformPositions(floatArrayOf(1f, 2f, 3f), rawSkin.inverseBind.first())
        val targetResult = transformPositions(floatArrayOf(1f, -3f, 2f), skin.inverseBind.first())
        assertArrayEquals(floatArrayOf(sourceResult[0], -sourceResult[2], sourceResult[1]), targetResult, 0.0001f)
        assertTrue(requireNotNull(raw.submeshes.first().skinJoints).contentEquals(converted.submeshes.first().skinJoints))
        assertTrue(requireNotNull(raw.submeshes.first().skinWeights).contentEquals(converted.submeshes.first().skinWeights))
    }

    @Test
    fun colladaRiggedUnitAndAxisConversionAppliesToBindShapeAndInverseBind() {
        val identity = "1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1"
        val xml = minimalRiggedCollada().toString(Charsets.UTF_8)
            .replace("<asset><up_axis>Z_UP</up_axis></asset>", """<asset><unit meter="0.5"/><up_axis>Y_UP</up_axis></asset>""")
            .replace("<bind_shape_matrix>$identity</bind_shape_matrix>", "<bind_shape_matrix>1 0 0 0 0 1 0 4 0 0 1 0 0 0 0 1</bind_shape_matrix>")
            .replaceFirst("$identity" + 10.toChar(), "1 0 0 0 0 1 0 6 0 0 1 0 0 0 0 1" + 10.toChar())
        val parsed = MeshUploadEncoder.parseCollada(xml.toByteArray(Charsets.UTF_8), "rigged.dae")
        val skin = requireNotNull(parsed.skin)
        assertEquals(0f, skin.bindShape[13], 0.0001f)
        assertEquals(2f, skin.bindShape[14], 0.0001f)
        assertEquals(0f, skin.inverseBind.first()[13], 0.0001f)
        assertEquals(3f, skin.inverseBind.first()[14], 0.0001f)
        assertTrue(parsed.submeshes.first().positions.asList().chunked(3).any { it[2] == 0.5f })
    }

    @Test
    fun colladaNonIdentitySkinMatricesFollowXUpYUpAndUnitOnlyGeometry() {
        val identity = "1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1"
        val bind = "0 -1 0 2 1 0 0 4 0 0 1 6 0 0 0 1"
        val inverse = "2 0 0 1 0 1 0 3 0 0 0.5 -2 0 0 0 1"
        val xml = minimalRiggedCollada().toString(Charsets.UTF_8)
            .replace("<bind_shape_matrix>$identity</bind_shape_matrix>", "<bind_shape_matrix>$bind</bind_shape_matrix>")
            .replaceFirst("$identity" + 10.toChar(), "$inverse" + 10.toChar())
        val raw = MeshUploadEncoder.parseCollada(xml.toByteArray(Charsets.UTF_8), "rigged.dae")
        val rawSkin = requireNotNull(raw.skin)
        val source = floatArrayOf(1f, 2f, 3f)
        val sourceResult = transformPositions(transformPositions(source, rawSkin.bindShape), rawSkin.inverseBind.first())
        val unit = 0.5f

        fun convert(v: FloatArray, axis: String): FloatArray = when (axis) {
            "Y_UP" -> floatArrayOf(v[0] * unit, -v[2] * unit, v[1] * unit)
            "X_UP" -> floatArrayOf(-v[1] * unit, -v[2] * unit, v[0] * unit)
            else -> FloatArray(3) { v[it] * unit }
        }

        for (axis in listOf("X_UP", "Y_UP", "Z_UP")) {
            val convertedXml = xml.replace(
                "<asset><up_axis>Z_UP</up_axis></asset>",
                """<asset><unit meter="0.5"/><up_axis>$axis</up_axis></asset>""",
            )
            val converted = MeshUploadEncoder.parseCollada(convertedXml.toByteArray(Charsets.UTF_8), "rigged.dae")
            val skin = requireNotNull(converted.skin)
            val transformed = transformPositions(transformPositions(convert(source, axis), skin.bindShape), skin.inverseBind.first())
            assertArrayEquals(axis, convert(sourceResult, axis), transformed, 0.0001f)
            val expectedPositions = raw.submeshes.first().positions.asList().chunked(3)
                .flatMap { convert(it.toFloatArray(), axis).toList() }.toFloatArray()
            assertArrayEquals(axis, expectedPositions, converted.submeshes.first().positions, 0.0001f)
            assertTrue(requireNotNull(raw.submeshes.first().skinJoints).contentEquals(converted.submeshes.first().skinJoints))
            assertTrue(requireNotNull(raw.submeshes.first().skinWeights).contentEquals(converted.submeshes.first().skinWeights))
        }
    }

    @Test
    fun canonicalMaterialFaceMergeRetainsEveryVertexSkinTuple() {
        val original = MeshUploadEncoder.parseModel(minimalRiggedGltf(), "rigged.gltf").submeshes.single()
        val second = original.copy(
            name = "second",
            skinJoints = IntArray(requireNotNull(original.skinJoints).size) { 1 },
            skinWeights = FloatArray(requireNotNull(original.skinWeights).size) { if (it % 4 == 0) 1f else 0f },
        )
        val merged = MeshUploadEncoder.groupSubmeshesByMaterial(listOf(original, second)).single()
        assertEquals(original.positions.size * 2, merged.positions.size)
        assertTrue((requireNotNull(original.skinJoints) + requireNotNull(second.skinJoints)).contentEquals(merged.skinJoints))
        assertTrue((requireNotNull(original.skinWeights) + requireNotNull(second.skinWeights)).contentEquals(merged.skinWeights))
        assertEquals(original.indices.size + second.indices.size, merged.indices.size)
    }
}
