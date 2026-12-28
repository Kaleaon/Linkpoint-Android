package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.applyLocalMeshOverride
import app.linkpoint.core.clearLocalMeshOverride
import app.linkpoint.core.clearLocalMeshes
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.reloadLocalMesh
import app.linkpoint.core.rezLocalMeshPlaceholder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.encoding.Base64

class LocalMeshPipelineTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val b64 = Base64.encode(buf.array())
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

    private fun fakeHttp(failOnCall: Boolean = false, counter: AtomicInteger? = null): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            counter?.incrementAndGet()
            if (failOnCall) error("MeshFetcher must never hit network for synthetic Local Mesh UUIDs")
            return HttpResponse(404, ByteArray(0), emptyMap())
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            counter?.incrementAndGet()
            if (failOnCall) error("MeshFetcher must never hit network for synthetic Local Mesh UUIDs")
            return HttpResponse(404, ByteArray(0), emptyMap())
        }
    }

    @Test
    fun colladaRiggedSkinningAliasesAndFourLodDecode() {
        val parsed = MeshUploadEncoder.parseModel(minimalRiggedCollada(), "rigged_jacket.dae")
        assertTrue("Expected rigged Collada model", parsed.isRigged)
        val skin = parsed.skin
        assertNotNull(skin)
        assertEquals(listOf("mPelvis", "mTorso"), skin!!.jointNames)

        val encoded = MeshUploadEncoder.encodeMultiLodPackage(
            model = parsed,
            options = MeshUploadOptions(includeSkinWeights = true, skin = parsed.skin),
        )
        val decodedLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes)
        assertEquals(LlMesh.LODS.toSet(), decodedLods.keys)
        for (lod in LlMesh.LODS) {
            val decoded = decodedLods[lod]
            assertNotNull("Missing LOD $lod", decoded)
            assertTrue("LOD $lod should declare skin", decoded!!.hasSkin)
            assertNotNull("LOD $lod should include skin block", decoded.skin)
            assertEquals(listOf("mPelvis", "mTorso"), decoded.skin!!.jointNames)
            assertTrue("LOD $lod should have at least 1 face", decoded.faces.isNotEmpty())
            val face = decoded.faces.first()
            assertNotNull("LOD $lod face should have decoded skinJoints", face.skinJoints)
            assertNotNull("LOD $lod face should have decoded skinWeights", face.skinWeights)
            assertTrue("LOD $lod should preserve non-zero skin weights", face.skinWeights!!.any { it > 0.1f })
        }
    }

    @Test
    fun gltfRiggedSkinningParsesJointsWeightsAndAliases() {
        val parsed = MeshUploadEncoder.parseModel(minimalRiggedGltf(), "rigged_collar.gltf")
        assertTrue("Expected rigged glTF model", parsed.isRigged)
        assertEquals(listOf("mCollarLeft", "mCollarRight"), parsed.skin?.jointNames)
        val sm = parsed.submeshes.first()
        assertNotNull(sm.skinJoints)
        assertNotNull(sm.skinWeights)
        assertTrue(sm.skinWeights!!.any { it > 0.25f })

        val encoded = MeshUploadEncoder.encodeMultiLodPackage(
            model = parsed,
            options = MeshUploadOptions(includeSkinWeights = true, skin = parsed.skin),
        )
        val decoded = LlMesh.decode(encoded.llMeshBytes, preferred = "high_lod")
        assertTrue(decoded.hasSkin)
        assertEquals(listOf("mCollarLeft", "mCollarRight"), decoded.skin?.jointNames)
        assertTrue(decoded.faces.first().skinWeights!!.any { it > 0.25f })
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
        assertEquals(skin.inverseBind.first().toList(), manualSkin.inverseBind.first().toList())
        assertEquals(converted.submeshes.first().positions.toList(), manuallyConverted.submeshes.first().positions.toList())

        // IBM * converted vertex must agree with the original result expressed in Z-up.
        val sourceResult = transformPositions(floatArrayOf(1f, 2f, 3f), rawSkin.inverseBind.first())
        val targetResult = transformPositions(floatArrayOf(1f, -3f, 2f), skin.inverseBind.first())
        assertEquals(listOf(sourceResult[0], -sourceResult[2], sourceResult[1]), targetResult.toList())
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
    fun registrySyntheticUuidNamespaceAndOutboundPacketGuard() {
        val registry = LocalMeshRegistry(maxEntries = 2, maxTotalBytes = 10L * 1024L * 1024L)
        val parsed = MeshUploadEncoder.parseModel(minimalRiggedCollada(), "jacket.dae")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(
            parsed,
            MeshUploadOptions(includeSkinWeights = true, skin = parsed.skin),
        )
        val decodedLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes)

        val (entry, _) = registry.register(
            displayName = "jacket",
            sourceFileName = "jacket.dae",
            sourceBytes = minimalRiggedCollada(),
            decodedLods = decodedLods,
            lodTriangleCounts = mapOf(MeshLodTier.HIGH to encoded.highTriangles),
            isRigged = true,
            jointCount = 2,
        )

        assertTrue(LocalMeshRegistry.isLocalMeshId(entry.id))
        assertFalse(LocalMeshRegistry.isLocalMeshId(UUID.randomUUID()))
        assertTrue(LocalMeshRegistry.containsSyntheticUuid(SculptInfo(entry.id, LocalMeshRegistry.SCULPT_TYPE_MESH)))

        val payload = ByteBuffer.allocate(17).order(ByteOrder.BIG_ENDIAN).apply {
            putLong(entry.id.mostSignificantBits)
            putLong(entry.id.leastSignificantBits)
            put(LocalMeshRegistry.SCULPT_TYPE_MESH.toByte())
        }.array()
        assertThrows(IllegalArgumentException::class.java) {
            val _ = Messages.objectExtraParams(
                agentId = UUID.randomUUID(),
                sessionId = UUID.randomUUID(),
                localId = 1001L,
                paramType = PARAMS_SCULPT,
                paramInUse = true,
                paramData = payload,
            )
        }

        val trim = registry.trimMemory(aggressive = true)
        assertTrue(entry.id in trim.evictedMeshIds)
        assertNull(registry.get(entry.id))
    }

    @Test
    fun oversizedLocalMeshAdmissionAndReloadPreserveExistingPreviewsAndBindings() {
        val restored = ArrayList<LocalMeshObjectRestore>()
        val registry = LocalMeshRegistry(maxEntries = 3, maxTotalBytes = 512L, onEvictedObjects = { restored += it })
        val decoded = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false))
        val triangles = mapOf(MeshLodTier.HIGH to 1)

        fun register(name: String, bytes: ByteArray = ByteArray(32)): LocalMeshEntry = registry.register(
            displayName = name,
            sourceFileName = "$name.dae",
            sourceBytes = bytes,
            decodedLods = decoded,
            lodTriangleCounts = triangles,
        ).first

        val first = register("first")
        val second = register("second")
        assertTrue(registry.bindObject(11L, first.id, originalSculpt = null))
        assertTrue(registry.bindObject(12L, second.id, originalSculpt = null))
        val beforeEntries = registry.activeEntries.value
        val beforeBindings = registry.activeBindings.value
        val beforeBytes = registry.totalResidentBytes

        // Old admission protected the oversized new ID and evicted every existing preview.
        val registration = runCatching { register("oversized", ByteArray(1024)) }
        assertEquals("Rejected admission must not replace existing previews", beforeEntries, registry.activeEntries.value)
        assertEquals(beforeBindings, registry.activeBindings.value)
        assertEquals(beforeBytes, registry.totalResidentBytes)
        assertTrue(restored.isEmpty())
        assertTrue(registration.exceptionOrNull() is IllegalArgumentException)

        // Source may individually fit while source plus decoded payload exceeds the budget.
        assertThrows(IllegalArgumentException::class.java) {
            val _ = registry.updateInPlace(
                localMeshId = first.id,
                sourceBytes = ByteArray(500),
                decodedLods = decoded,
                lodTriangleCounts = triangles,
                isRigged = false,
                jointCount = 0,
                unknownJointCount = 0,
                boundsSize = floatArrayOf(1f, 1f, 1f),
            )
        }
        assertEquals(beforeEntries, registry.activeEntries.value)
        assertEquals(beforeBindings, registry.activeBindings.value)
        assertEquals(beforeBytes, registry.totalResidentBytes)
        assertTrue(restored.isEmpty())
        assertEquals(0L, registry.get(first.id)?.contentVersion)

        // A normal reload still keeps the same synthetic identity and binding.
        val updated = requireNotNull(
            registry.updateInPlace(
                localMeshId = first.id,
                sourceBytes = ByteArray(40),
                decodedLods = decoded,
                lodTriangleCounts = triangles,
                isRigged = false,
                jointCount = 0,
                unknownJointCount = 0,
                boundsSize = floatArrayOf(1f, 1f, 1f),
            ),
        ).first
        assertEquals(first.id, updated.id)
        assertEquals(1L, updated.contentVersion)
        assertEquals(beforeBindings, registry.activeBindings.value)
        assertNotNull(registry.get(second.id))
        assertTrue(registry.totalResidentBytes <= registry.maxTotalBytes)
    }

    @Test
    fun localMeshBudgetIncludesRetainedCustomLodGeometryAndRigSkinArrays() {
        val registry = LocalMeshRegistry(maxEntries = 2, maxTotalBytes = 2048L)
        val decoded = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false))
        val triangles = mapOf(MeshLodTier.HIGH to 1)
        val original = registry.register("small", "small.dae", ByteArray(32), decoded, triangles).first
        val parsed = MeshUploadEncoder.ParsedModel(
            name = "custom",
            submeshes = listOf(
                MeshUploadEncoder.SubmeshInput(
                    name = "face",
                    positions = FloatArray(192),
                    normals = FloatArray(192),
                    uvs = FloatArray(128),
                    indices = intArrayOf(0, 1, 2),
                    skinJoints = IntArray(256),
                    skinWeights = FloatArray(256),
                ),
            ),
            skin = LlMesh.MeshSkin(listOf("mPelvis"), FloatArray(16), listOf(FloatArray(16)), null, null),
        )
        val options = MeshUploadOptions(
            mediumLod = MeshLodLevelOption(mode = MeshLodSourceMode.LOAD_FROM_FILE, customModel = parsed),
            skin = parsed.skin,
        )

        // The custom model alone retains over 4 KiB in arrays, even if its decoded LOD is tiny.
        val replacement = runCatching {
            registry.updateInPlace(
                localMeshId = original.id,
                decodedLods = decoded,
                lodTriangleCounts = triangles,
                uploadOptions = options,
                isRigged = true,
                jointCount = 1,
                unknownJointCount = 0,
                boundsSize = floatArrayOf(1f, 1f, 1f),
            )
        }
        assertEquals("Rejected custom LOD must not replace the prior entry", original, registry.get(original.id))
        assertTrue(registry.totalResidentBytes <= registry.maxTotalBytes)
        assertTrue(replacement.exceptionOrNull() is IllegalArgumentException)

        // A larger budget accounts for the retained model, even when reused by two LOD slots.
        val roomy = LocalMeshRegistry(maxTotalBytes = 8192L)
        val withCustom = roomy.register(
            "custom",
            "custom.dae",
            ByteArray(32),
            decoded,
            triangles,
            uploadOptions = options.withLodOption(MeshLodTier.LOW, options.mediumLod),
        ).first
        assertTrue(withCustom.residentBytes > 4000L)
        assertTrue(withCustom.residentBytes <= roomy.maxTotalBytes)
    }

    @Test
    fun meshFetcherShortCircuitsLocalMeshWithoutNetworkCall() = runBlocking {
        val registry = LocalMeshRegistry.forDeviceTier(DeviceTier.STANDARD)
        val parsed = MeshUploadEncoder.parseModel(minimalRiggedCollada(), "local_zero_net.dae")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(
            parsed,
            MeshUploadOptions(includeSkinWeights = true, skin = parsed.skin),
        )
        val decodedLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes)
        val (entry, _) = registry.register(
            displayName = "local_zero_net",
            sourceFileName = "local_zero_net.dae",
            sourceBytes = minimalRiggedCollada(),
            decodedLods = decodedLods,
            lodTriangleCounts = mapOf(MeshLodTier.HIGH to encoded.highTriangles),
            isRigged = true,
            jointCount = 2,
        )

        val httpCalls = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = MeshFetcher(
                http = fakeHttp(failOnCall = true, counter = httpCalls),
                scope = scope,
                capability = { "https://sim.example.invalid/cap/mesh" },
                localMeshResolver = registry::resolveDecodedMesh,
            )

            val peeked = fetcher.peekNonBlocking(entry.id, "high_lod")
            assertNotNull(peeked)
            assertEquals("high_lod", peeked!!.lod)
            val requested = fetcher.request(entry.id, "medium_lod")?.await()?.getOrNull()
            assertNotNull(requested)
            assertEquals("medium_lod", requested!!.lod)
            assertEquals(0, httpCalls.get())

            // Missing synthetic local mesh UUID must fail without hitting network
            val missingLocalId = UUID(
                (0x4c504c4d_4c4d4000L) or 0x999L,
                (0x8000000000000000UL.toLong()) or 0x999L,
            )
            assertTrue(LocalMeshRegistry.isLocalMeshId(missingLocalId))
            assertNull(fetcher.peekNonBlocking(missingLocalId, "high_lod"))
            val missingDeferred = fetcher.request(missingLocalId, "high_lod")
            assertTrue(missingDeferred == null || missingDeferred.await().isFailure)
            assertEquals(0, httpCalls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun selectedHighLodUsesNewFormatAndRetiresPreviousSourceIdentity() = runTest {
        val session = createTestViewerSession(http = fakeHttp(), scope = backgroundScope)
        val oldBytes = minimalRiggedGltf()
        val oldParsed = MeshUploadEncoder.parseModel(oldBytes, "old.gltf")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(oldParsed)
        val (entry, _) = session.localMeshes.register(
            displayName = "preview",
            sourceFileName = "old.gltf",
            sourceBytes = oldBytes,
            decodedLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes),
            lodTriangleCounts = mapOf(MeshLodTier.HIGH to encoded.highTriangles),
            sourceUri = "content://mesh/old",
            lastModifiedMs = 123L,
        )
        val placeholder = requireNotNull(session.rezLocalMeshPlaceholder(entry.id))
        val dae = minimalRiggedCollada()
        val parsed = MeshUploadEncoder.parseModel(dae, "replacement.dae")
        val replacement = requireNotNull(
            session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = dae,
                customLodModels = mapOf(MeshLodTier.HIGH to ("replacement.dae" to parsed)),
            ),
        ).first
        assertEquals(entry.id, replacement.id)
        assertEquals("replacement.dae", replacement.sourceFileName)
        assertNull(replacement.sourceUri)
        assertNull(replacement.lastModifiedMs)
        assertTrue(dae.contentEquals(replacement.sourceBytes))
        assertEquals("replacement.dae", replacement.lodCustomFileNames[MeshLodTier.HIGH])
        assertEquals(entry.id, session.scene.get(placeholder)?.sculpt?.assetId)
    }

    @Test
    fun explicitSourceReloadKeepsLatestIdentityAndRejectsOldWatcher() = runTest {
        val session = createTestViewerSession(http = fakeHttp(), scope = backgroundScope)
        val oldBytes = minimalRiggedGltf()
        val oldParsed = MeshUploadEncoder.parseModel(oldBytes, "old.gltf")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(oldParsed)
        val (entry, _) = session.localMeshes.register(
            displayName = "preview",
            sourceFileName = "old.gltf",
            sourceBytes = oldBytes,
            decodedLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes),
            lodTriangleCounts = mapOf(MeshLodTier.HIGH to encoded.highTriangles),
            sourceUri = "content://mesh/old",
            lastModifiedMs = 123L,
        )
        val placeholder = requireNotNull(session.rezLocalMeshPlaceholder(entry.id))
        val dae = minimalRiggedCollada()
        val parsed = MeshUploadEncoder.parseModel(dae, "replacement.dae")
        val replacement = requireNotNull(
            session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = dae,
                customLodModels = mapOf(MeshLodTier.HIGH to ("replacement.dae" to parsed)),
                sourceFileName = "replacement.dae",
                sourceUri = "content://mesh/replacement",
            ),
        ).first
        assertEquals(entry.id, replacement.id)
        assertEquals("replacement.dae", replacement.sourceFileName)
        assertEquals("content://mesh/replacement", replacement.sourceUri)
        assertNull(replacement.lastModifiedMs)
        assertTrue(dae.contentEquals(replacement.sourceBytes))
        assertEquals("replacement.dae", replacement.lodCustomFileNames[MeshLodTier.HIGH])
        assertEquals(entry.id, session.scene.get(placeholder)?.sculpt?.assetId)

        assertNull(
            session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = oldBytes,
                sourceFileName = "old.gltf",
                sourceUri = "content://mesh/old",
                expectedContentVersion = entry.contentVersion,
            ),
        )
        assertEquals(replacement.contentVersion, session.localMeshes.get(entry.id)?.contentVersion)
        val refreshedBytes = dae.decodeToString()
            .replace("0 0 0  1 0 0  0 1 0  0 0 1", "0 0 0  3 0 0  0 1 0  0 0 1")
            .encodeToByteArray()
        val refreshed = requireNotNull(
            session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = refreshedBytes,
                sourceFileName = "new.dae",
                sourceUri = null,
            ),
        ).first
        assertEquals("new.dae", refreshed.sourceFileName)
        assertNull(refreshed.sourceUri)
        assertEquals("new.dae", refreshed.lodCustomFileNames[MeshLodTier.HIGH])
        assertEquals("new.dae", refreshed.uploadOptions.highLod.customFileName)
        assertEquals(3f, refreshed.boundsSize[0], 0.0001f)
        assertEquals(entry.id, session.scene.get(placeholder)?.sculpt?.assetId)

        assertThrows(IllegalArgumentException::class.java) {
            session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = byteArrayOf(1, 2),
                sourceFileName = "broken.glb",
                sourceUri = "content://mesh/broken",
            )
        }
        assertEquals(refreshed.contentVersion, session.localMeshes.get(entry.id)?.contentVersion)
        assertEquals("new.dae", session.localMeshes.get(entry.id)?.sourceFileName)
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

    @Test
    fun highSourceReplacementAndReloadKeepIdentityAndRejectStaleWatcher() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(http = fakeHttp(), scope = scope)
        val oldBytes = minimalRiggedGltf()
        val oldParsed = MeshUploadEncoder.parseModel(oldBytes, "old.gltf")
        val encoded = MeshUploadEncoder.encodeMultiLodPackage(oldParsed)
        val (entry, _) = session.localMeshes.register(
            displayName = "preview",
            sourceFileName = "old.gltf",
            sourceBytes = oldBytes,
            decodedLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes),
            lodTriangleCounts = mapOf(MeshLodTier.HIGH to encoded.highTriangles),
            sourceUri = "content://mesh/old",
            lastModifiedMs = 123L,
        )
        val placeholder = requireNotNull(session.rezLocalMeshPlaceholder(entry.id))
        val dae = minimalRiggedCollada()
        val parsed = MeshUploadEncoder.parseModel(dae, "replacement.dae")
        val replacement = requireNotNull(
            session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = dae,
                customLodModels = mapOf(MeshLodTier.HIGH to ("replacement.dae" to parsed)),
                sourceFileName = "replacement.dae",
                sourceUri = "content://mesh/replacement",
            ),
        ).first
        assertEquals(entry.id, replacement.id)
        assertEquals("replacement.dae", replacement.sourceFileName)
        assertEquals("content://mesh/replacement", replacement.sourceUri)
        assertNull(replacement.lastModifiedMs)
        assertTrue(dae.contentEquals(replacement.sourceBytes))
        assertEquals("replacement.dae", replacement.lodCustomFileNames[MeshLodTier.HIGH])
        assertEquals(entry.id, session.scene.get(placeholder)?.sculpt?.assetId)

        // A previously scheduled auto-reload from the old URI must not undo the replacement.
        assertNull(
            session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = oldBytes,
                sourceFileName = "old.gltf",
                sourceUri = "content://mesh/old",
                expectedContentVersion = entry.contentVersion,
            ),
        )
        assertEquals(replacement.contentVersion, session.localMeshes.get(entry.id)?.contentVersion)

        // Explicit reload from a differently named source must also replace cached HIGH geometry.
        val refreshedBytes = dae.decodeToString()
            .replace("0 0 0  1 0 0  0 1 0  0 0 1", "0 0 0  3 0 0  0 1 0  0 0 1")
            .encodeToByteArray()
        val refreshed = requireNotNull(
            session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = refreshedBytes,
                sourceFileName = "new.dae",
                sourceUri = null,
            ),
        ).first
        assertEquals("new.dae", refreshed.sourceFileName)
        assertNull(refreshed.sourceUri)
        assertEquals("new.dae", refreshed.lodCustomFileNames[MeshLodTier.HIGH])
        assertEquals("new.dae", refreshed.uploadOptions.highLod.customFileName)
        assertEquals(3f, refreshed.boundsSize[0], 0.0001f)
        assertEquals(entry.id, session.scene.get(placeholder)?.sculpt?.assetId)

        assertThrows(IllegalArgumentException::class.java) {
            session.reloadLocalMesh(
                localMeshId = entry.id,
                sourceBytes = byteArrayOf(1, 2),
                sourceFileName = "broken.glb",
                sourceUri = "content://mesh/broken",
            )
        }
        assertEquals(refreshed.contentVersion, session.localMeshes.get(entry.id)?.contentVersion)
        assertEquals("new.dae", session.localMeshes.get(entry.id)?.sourceFileName)
    }

    @Test
    fun viewerSessionApplyReloadClearAndPlaceholderStayClientOnly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = fakeHttp(), scope = scope)
            val originalSculpt = SculptInfo(UUID.randomUUID(), LocalMeshRegistry.SCULPT_TYPE_MESH)
            val prim = SimObject(
                localId = 42L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                parentId = 0L,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 2f, 3f),
                sculpt = originalSculpt,
            )
            session.scene.putObjectLocal(prim)

            val bytes = minimalRiggedCollada()
            val parsed = MeshUploadEncoder.parseModel(bytes, "test_prop.dae")
            val encoded = MeshUploadEncoder.encodeMultiLodPackage(
                parsed,
                MeshUploadOptions(includeSkinWeights = true, skin = parsed.skin),
            )
            val (entry, _) = session.localMeshes.register(
                displayName = "test_prop",
                sourceFileName = "test_prop.dae",
                sourceBytes = bytes,
                decodedLods = MeshUploadEncoder.decodeAllLods(encoded.llMeshBytes),
                lodTriangleCounts = mapOf(MeshLodTier.HIGH to encoded.highTriangles),
                isRigged = true,
                jointCount = 2,
            )

            assertTrue(session.applyLocalMeshOverride(prim.localId, entry.id))
            val overridden = session.scene.get(prim.localId)
            assertNotNull(overridden)
            assertEquals(entry.id, overridden!!.sculpt?.assetId)
            assertEquals(Vec3(1f, 2f, 3f), overridden.scale)

            val reloadedPair = session.reloadLocalMesh(entry.id, sourceBytes = bytes)
            assertNotNull(reloadedPair)
            assertEquals(entry.id, reloadedPair!!.first.id)
            assertEquals(entry.id, session.scene.get(prim.localId)?.sculpt?.assetId)

            val placeholderId = session.rezLocalMeshPlaceholder(entry.id)
            assertNotNull(placeholderId)
            assertTrue(LocalMeshRegistry.isPlaceholderLocalId(placeholderId!!))
            assertNotNull(session.scene.get(placeholderId))

            // Clear override restores original sculpt and removes placeholder on clearLocalMeshes
            assertTrue(session.clearLocalMeshOverride(prim.localId))
            assertEquals(originalSculpt, session.scene.get(prim.localId)?.sculpt)

            val clearedIds = session.clearLocalMeshes()
            assertTrue(entry.id in clearedIds)
            assertNull(session.scene.get(placeholderId))
        } finally {
            scope.cancel()
        }
    }
}
