package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.io.encoding.Base64

class SceneGraphDagCapsTest {

    private fun buildSingleTriPositionBytes(): ByteArray = ByteBuffer.allocate(3 * 3 * 4)
        .order(ByteOrder.LITTLE_ENDIAN)
        .apply {
            putFloat(0f)
            putFloat(0f)
            putFloat(0f)
            putFloat(1f)
            putFloat(0f)
            putFloat(0f)
            putFloat(0f)
            putFloat(1f)
            putFloat(0f)
        }
        .array()

    private fun buildColladaDag(depth: Int, fanOut: Int, includeGeometryAtLeaf: Boolean = true): ByteArray {
        val libNodes = StringBuilder()
        for (level in 1 until depth) {
            libNodes.append("<node id=\"n$level\">")
            repeat(fanOut) {
                libNodes.append("<instance_node url=\"#n${level + 1}\"/>")
            }
            libNodes.append("</node>")
        }
        libNodes.append("<node id=\"n$depth\">")
        if (includeGeometryAtLeaf) {
            libNodes.append("<instance_geometry url=\"#g0\"/>")
        }
        libNodes.append("</node>")

        val rootInstances = buildString {
            repeat(fanOut) {
                append("<instance_node url=\"#n1\"/>")
            }
        }

        return """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <library_geometries>
                <geometry id="g0"><mesh>
                  <source id="p">
                    <float_array id="pa" count="9">0 0 0 1 0 0 0 1 0</float_array>
                    <technique_common><accessor source="#pa" count="3" stride="3"/></technique_common>
                  </source>
                  <vertices id="v"><input semantic="POSITION" source="#p"/></vertices>
                  <triangles count="1"><input semantic="VERTEX" source="#v" offset="0"/><p>0 1 2</p></triangles>
                </mesh></geometry>
              </library_geometries>
              <library_nodes>
                $libNodes
              </library_nodes>
              <library_visual_scenes>
                <visual_scene id="Scene">
                  <node id="n0">$rootInstances</node>
                </visual_scene>
              </library_visual_scenes>
              <scene><instance_visual_scene url="#Scene"/></scene>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)
    }

    private fun buildEmbeddedGltfJson(nodesJson: String, scenesJson: String? = """[{"nodes":[0]}]"""): String {
        val posBuf = buildSingleTriPositionBytes()
        val b64 = Base64.Default.encode(posBuf)
        val sceneSection = if (scenesJson != null) {
            """"scene":0,"scenes":$scenesJson,"""
        } else {
            ""
        }
        return """
            {
              "asset":{"version":"2.0"},
              $sceneSection
              "nodes":$nodesJson,
              "meshes":[{"name":"Tri","primitives":[{"attributes":{"POSITION":0}}]}],
              "buffers":[{"uri":"data:application/octet-stream;base64,$b64","byteLength":${posBuf.size}}],
              "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":${posBuf.size}}],
              "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}]
            }
        """.trimIndent()
    }

    private fun packGlb(jsonStr: String, binBytes: ByteArray): ByteArray {
        val jsonRaw = jsonStr.toByteArray(Charsets.UTF_8)
        val jsonPad = (4 - (jsonRaw.size % 4)) % 4
        val jsonChunkLen = jsonRaw.size + jsonPad
        val binPad = (4 - (binBytes.size % 4)) % 4
        val binChunkLen = binBytes.size + binPad
        val totalLen = 12 + 8 + jsonChunkLen + 8 + binChunkLen

        val out = ByteArrayOutputStream(totalLen)
        val header = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x46546C67) // glTF
        header.putInt(2)
        header.putInt(totalLen)
        out.write(header.array())

        val jsonHdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        jsonHdr.putInt(jsonChunkLen)
        jsonHdr.putInt(0x4E4F534A) // JSON
        out.write(jsonHdr.array())
        out.write(jsonRaw)
        repeat(jsonPad) { out.write(0x20) }

        val binHdr = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        binHdr.putInt(binChunkLen)
        binHdr.putInt(0x004E4942) // BIN
        out.write(binHdr.array())
        out.write(binBytes)
        repeat(binPad) { out.write(0x00) }

        return out.toByteArray()
    }

    private fun buildDepth12FanOut2GltfNodesJson(): String {
        val depth = 12
        val entries = (0..depth).map { idx ->
            if (idx < depth) {
                """{"children":[${idx + 1},${idx + 1}]}"""
            } else {
                """{"mesh":0}"""
            }
        }
        return "[${entries.joinToString(",")}]"
    }

    @Test
    fun gltfDeclaredAccessorCountsAndSpansAreRejectedBeforeArrayAllocation() {
        val valid = buildEmbeddedGltfJson("""[{"mesh":0}]""")
        val indexed = valid
            .replace(""""POSITION":0}""", """"POSITION":0},"indices":1""")
            .replace(""""type":"VEC3"}]""", """"type":"VEC3"},{"bufferView":0,"componentType":5125,"count":2147483647,"type":"SCALAR"}]""")
        val mismatched = valid
            .replace(""""POSITION":0""", """"POSITION":0,"NORMAL":1""")
            .replace(""""type":"VEC3"}]""", """"type":"VEC3"},{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3"}]""")
        for ((malformed, message) in listOf(
            indexed to "total index limit",
            mismatched to "NORMAL accessor count",
            valid.replace(""""count":3""", """"count":2147483647""") to "vertex accessor count",
            valid.replace(""""count":3""", """"count":4""") to "accessor span",
            valid.replace(""""byteOffset":0""", """"byteOffset":2147483647""") to "accessor span",
        )) {
            val err = assertThrows(IllegalArgumentException::class.java) {
                val _ = MeshUploadEncoder.parseGltfJson(malformed.toByteArray(), "malformed.gltf")
            }
            assertTrue(err.message.orEmpty().contains(message))
        }
    }

    @Test
    fun gltfExcessRawPrimitiveDefinitionsAreRejectedBeforeSceneTraversal() {
        val valid = buildEmbeddedGltfJson("""[{"mesh":0}]""")
        val primitive = """{"attributes":{"POSITION":0}}"""
        val many = List(MeshUploadEncoder.MAX_MODEL_SUBMESHES + 1) { primitive }.joinToString(",")
        val malformed = valid.replace(primitive, many)
        val err = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseGltfJson(malformed.toByteArray(), "raw-primitives.gltf")
        }
        assertTrue(err.message.orEmpty().contains("glTF source"))
        assertTrue(err.message.orEmpty().contains("submesh"))
    }

    @Test
    fun colladaExcessRawPrimitivesAreRejectedDuringSourceDecode() {
        val original = buildColladaDag(depth = 1, fanOut = 1).toString(Charsets.UTF_8)
        val triangle = """<triangles count="1"><input semantic="VERTEX" source="#v" offset="0"/><p>0 1 2</p></triangles>"""
        val malformed = original.replace(triangle, triangle.repeat(MeshUploadEncoder.MAX_MODEL_SUBMESHES + 1))
        val err = assertThrows(IllegalArgumentException::class.java) {
            val doc = ColladaDomParser.parseDocument(malformed.toByteArray())
            val _ = ColladaDomParser.parseScenePrimitives(doc)
        }
        assertTrue(err.message.orEmpty().contains("Collada source"))
        assertTrue(err.message.orEmpty().contains("submesh"))
    }

    @Test
    fun indexBudgetRejectsRepeatedTopologyEvenWithFewUniqueVertices() {
        val budget = ColladaDomParser.SceneGraphBudget()
        budget.recordPrimitiveEmission(3, "test", MeshUploadEncoder.MAX_MODEL_TOTAL_INDICES)
        val err = assertThrows(IllegalArgumentException::class.java) {
            budget.recordPrimitiveEmission(3, "test", 3)
        }
        assertTrue(err.message.orEmpty().contains("total index limit"))
    }

    @Test
    fun colladaDepth12InstanceNodeDagBombIsRejectedAcrossPipelines() {
        val daeBytes = buildColladaDag(depth = 12, fanOut = 2, includeGeometryAtLeaf = true)

        val domErr = assertThrows(IllegalArgumentException::class.java) {
            val doc = ColladaDomParser.parseDocument(daeBytes)
            val _ = ColladaDomParser.parseScenePrimitives(doc)
        }
        assertTrue(
            "Expected submesh/primitive cap message, got: ${domErr.message}",
            domErr.message.orEmpty().contains("submesh", ignoreCase = true),
        )

        val encoderErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseModel(daeBytes, "dag.dae")
        }
        assertTrue(encoderErr.message.orEmpty().contains("submesh", ignoreCase = true))

        val converterErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = ColladaToGltfConverter.convert(daeBytes, "dag.dae")
        }
        assertTrue(converterErr.message.orEmpty().contains("submesh", ignoreCase = true))
    }

    @Test
    fun colladaNodeOnlyDagBombHitsNodeVisitLimit() {
        // Depth 12 fan-out 2 has 2^13 - 1 = 8,191 visits (> MAX_SCENE_GRAPH_VISITS = 4,096) with 0 geometry instances.
        val daeBytes = buildColladaDag(depth = 12, fanOut = 2, includeGeometryAtLeaf = false)

        val err = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseCollada(daeBytes, "node_only_dag.dae")
        }
        assertTrue(
            "Expected node visit limit message, got: ${err.message}",
            err.message.orEmpty().contains("node visit", ignoreCase = true),
        )
    }

    @Test
    fun colladaRepeatedInstancesExceedingTotalVertexBudgetAreRejected() {
        // Build a geometry with 5,001 unique vertices (1,667 triangles), instanced 101 times = 505,101 vertices (> 500,000)
        // while staying well below MAX_EMITTED_PRIMITIVES (101 <= 512).
        val triCount = 1_667
        val vertCount = triCount * 3
        val floats = StringBuilder(vertCount * 10)
        val indices = StringBuilder(vertCount * 6)
        for (v in 0 until vertCount) {
            floats.append(v).append(" 0 0 ")
            indices.append(v).append(' ')
        }
        val instances = buildString {
            repeat(101) {
                append("<instance_geometry url=\"#g0\"/>")
            }
        }
        val daeBytes = """
            <?xml version="1.0" encoding="utf-8"?>
            <COLLADA xmlns="http://www.collada.org/2005/11/COLLADASchema" version="1.4.1">
              <library_geometries>
                <geometry id="g0"><mesh>
                  <source id="p">
                    <float_array id="pa" count="${vertCount * 3}">$floats</float_array>
                    <technique_common><accessor source="#pa" count="$vertCount" stride="3"/></technique_common>
                  </source>
                  <vertices id="v"><input semantic="POSITION" source="#p"/></vertices>
                  <triangles count="$triCount"><input semantic="VERTEX" source="#v" offset="0"/><p>$indices</p></triangles>
                </mesh></geometry>
              </library_geometries>
              <library_visual_scenes>
                <visual_scene id="Scene">
                  <node id="root">$instances</node>
                </visual_scene>
              </library_visual_scenes>
              <scene><instance_visual_scene url="#Scene"/></scene>
            </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val err = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseCollada(daeBytes, "vertex_budget.dae")
        }
        assertTrue(
            "Expected total vertex limit message, got: ${err.message}",
            err.message.orEmpty().contains("total vertex", ignoreCase = true),
        )
    }

    @Test
    fun gltfDepth12DagBombIsRejectedInJsonAndGlb() {
        val nodesJson = buildDepth12FanOut2GltfNodesJson()
        val gltfJson = buildEmbeddedGltfJson(nodesJson = nodesJson)
        val gltfBytes = gltfJson.toByteArray(Charsets.UTF_8)

        val jsonErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseModel(gltfBytes, "dag.gltf")
        }
        assertTrue(
            "Expected single-parent tree invariant error, got: ${jsonErr.message}",
            jsonErr.message.orEmpty().contains("single-parent", ignoreCase = true),
        )

        val glbJson = """
            {
              "asset":{"version":"2.0"},
              "scene":0,
              "scenes":[{"nodes":[0]}],
              "nodes":$nodesJson,
              "meshes":[{"name":"Tri","primitives":[{"attributes":{"POSITION":0}}]}],
              "buffers":[{"byteLength":36}],
              "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36}],
              "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}]
            }
        """.trimIndent()
        val glbBytes = packGlb(glbJson, buildSingleTriPositionBytes())
        val glbErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseGlb(glbBytes, "dag.glb")
        }
        assertTrue(glbErr.message.orEmpty().contains("single-parent", ignoreCase = true))
    }

    @Test
    fun gltfMultiParentDiamondAndDuplicateRootAreRejected() {
        // Diamond DAG: node 0 -> [1, 2], node 1 -> [3], node 2 -> [3]
        val diamondNodes = """[
            {"children":[1,2]},
            {"children":[3]},
            {"children":[3]},
            {"mesh":0}
        ]"""
        val diamondBytes = buildEmbeddedGltfJson(nodesJson = diamondNodes).toByteArray(Charsets.UTF_8)
        val diamondErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseGltfJson(diamondBytes, "diamond.gltf")
        }
        assertTrue(diamondErr.message.orEmpty().contains("single-parent", ignoreCase = true))

        // Duplicate root node in scene: scenes[0].nodes = [0, 0]
        val dupRootBytes = buildEmbeddedGltfJson(
            nodesJson = """[{"mesh":0}]""",
            scenesJson = """[{"nodes":[0,0]}]""",
        ).toByteArray(Charsets.UTF_8)
        val dupRootErr = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseGltfJson(dupRootBytes, "dup_root.gltf")
        }
        assertTrue(dupRootErr.message.orEmpty().contains("single-parent", ignoreCase = true))
    }

    @Test
    fun gltfValidTreeExceedingSubmeshCapIsRejected() {
        val count = MeshUploadEncoder.MAX_MODEL_SUBMESHES + 1
        val childIndices = (1..count).joinToString(",")
        val nodes = buildString {
            append("""[{"children":[$childIndices]}""")
            repeat(count) {
                append(""",{"mesh":0}""")
            }
            append(']')
        }
        val bytes = buildEmbeddedGltfJson(nodesJson = nodes).toByteArray(Charsets.UTF_8)

        val err = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseGltfJson(bytes, "too_many_submeshes.gltf")
        }
        assertTrue(
            "Expected submesh limit error, got: ${err.message}",
            err.message.orEmpty().contains("submesh", ignoreCase = true),
        )
    }

    @Test
    fun gltfValidTreeExceedingNodeVisitCapIsRejected() {
        val count = ColladaDomParser.MAX_SCENE_GRAPH_VISITS
        val childIndices = (1..count).joinToString(",")
        val nodes = buildString {
            append("""[{"children":[$childIndices]}""")
            repeat(count) {
                append(""",{}""")
            }
            append(']')
        }
        val bytes = buildEmbeddedGltfJson(nodesJson = nodes).toByteArray(Charsets.UTF_8)

        val err = assertThrows(IllegalArgumentException::class.java) {
            val _ = MeshUploadEncoder.parseGltfJson(bytes, "too_many_nodes.gltf")
        }
        assertTrue(
            "Expected node visit limit error, got: ${err.message}",
            err.message.orEmpty().contains("node visit", ignoreCase = true),
        )
    }

    @Test
    fun validateModelGeometryEnforcesSubmeshAndTotalVertexCaps() {
        val triSubmesh = MeshUploadEncoder.SubmeshInput(
            name = "Tri",
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val tooManySubmeshes = MeshUploadEncoder.ParsedModel(
            name = "TooManySubmeshes",
            submeshes = List(MeshUploadEncoder.MAX_MODEL_SUBMESHES + 1) { triSubmesh },
        )
        val submeshErr = assertThrows(IllegalArgumentException::class.java) {
            MeshUploadEncoder.validateModelGeometry(tooManySubmeshes)
        }
        assertTrue(submeshErr.message.orEmpty().contains("submesh", ignoreCase = true))

        val bigVerts = 60_000
        val bigSubmesh = MeshUploadEncoder.SubmeshInput(
            name = "Big",
            positions = FloatArray(bigVerts * 3),
            normals = FloatArray(bigVerts * 3),
            uvs = FloatArray(bigVerts * 2),
            indices = intArrayOf(0, 1, 2),
        )
        // 9 * 60,000 = 540,000 > MAX_MODEL_TOTAL_VERTICES (500,000), while 9 <= MAX_MODEL_SUBMESHES (512).
        val tooManyVerts = MeshUploadEncoder.ParsedModel(
            name = "TooManyTotalVertices",
            submeshes = List(9) { bigSubmesh },
        )
        val vertErr = assertThrows(IllegalArgumentException::class.java) {
            MeshUploadEncoder.validateModelGeometry(tooManyVerts)
        }
        assertTrue(vertErr.message.orEmpty().contains("total vertex", ignoreCase = true))
    }

    @Test
    fun legitimateMultiInstanceColladaAndGltfModelsWithinCapsParseCleanly() {
        // Depth 3 fan-out 2 = 2^3 = 8 instances (well within caps).
        val daeBytes = buildColladaDag(depth = 3, fanOut = 2, includeGeometryAtLeaf = true)
        val parsedDae = MeshUploadEncoder.parseModel(daeBytes, "valid_instances.dae")
        assertEquals(8, parsedDae.submeshes.size)
        assertEquals(8, parsedDae.totalTriangles)

        // Valid glTF tree with 8 distinct child nodes instancing mesh 0.
        val childIndices = (1..8).joinToString(",")
        val gltfNodes = buildString {
            append("""[{"children":[$childIndices]}""")
            repeat(8) { append(""",{"mesh":0}""") }
            append(']')
        }
        val parsedGltf = MeshUploadEncoder.parseModel(
            buildEmbeddedGltfJson(nodesJson = gltfNodes).toByteArray(Charsets.UTF_8),
            "valid_instances.gltf",
        )
        assertEquals(8, parsedGltf.submeshes.size)
        assertEquals(8, parsedGltf.totalTriangles)
    }
}
