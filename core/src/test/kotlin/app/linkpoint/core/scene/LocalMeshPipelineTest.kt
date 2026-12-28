package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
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
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class LocalMeshPipelineTest {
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

    private fun minimalRiggedGltf(): ByteArray {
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
                0f, 0f, 0f, 1f,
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
