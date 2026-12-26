package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.MeshLodLevelOption
import app.linkpoint.core.scene.MeshLodSourceMode
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.MeshUploadOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.io.encoding.Base64

class AssetUploadMeshFaceBindingTest {

    // Quote tests provide already encoded textures; the production resource builder requires real J2C.
    private fun j2cTexture(seed: Byte): ByteArray = J2kEncoder.encode(
        width = 4,
        height = 4,
        components = 3,
        pixels = ByteArray(4 * 4 * 3) { seed },
    ).bytes

    private fun buildEmbeddedGltfWithTwoMaterials(): ByteArray {
        val binBuf = ByteBuffer.allocate(36 + 6 + 2).order(ByteOrder.LITTLE_ENDIAN)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(1f)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(0f)
        binBuf.putFloat(1f)
        binBuf.putFloat(0f)
        binBuf.putShort(0)
        binBuf.putShort(1)
        binBuf.putShort(2)
        binBuf.putShort(0)
        val binBytes = binBuf.array()
        val dataUri = "data:application/octet-stream;base64,${Base64.Default.encode(binBytes)}"

        val firstTexture = Base64.Default.encode(j2cTexture(1))
        val secondTexture = Base64.Default.encode(j2cTexture(2))

        return """{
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
            {"uri": "data:image/j2c;base64,$firstTexture"},
            {"uri": "data:image/j2c;base64,$secondTexture"}
          ],
          "textures": [
            {"source": 1}
          ],
          "materials": [
            {
              "name": "BaseWood",
              "pbrMetallicRoughness": {
                "baseColorFactor": [0.5, 0.3, 0.1, 1.0],
                "baseColorTexture": {"index": 0}
              }
            }
          ],
          "meshes": [
            {
              "name": "Box",
              "primitives": [
                {"attributes": {"POSITION": 0}, "indices": 1, "material": 0}
              ]
            }
          ],
          "nodes": [{"mesh": 0}],
          "scenes": [{"nodes": [0]}],
          "scene": 0
        }""".toByteArray(Charsets.UTF_8)
    }

    @Test
    fun requestSingleAssetUploadQuoteForwardsResolvedHighLodFacesAndMaterialBindings() = runBlocking {
        val baseGltf = buildEmbeddedGltfWithTwoMaterials()
        val prepared = AssetUploadLogic.prepareDirectGltfMesh(
            bytes = baseGltf,
            fileName = "crate.gltf",
            meshUploadOptions = MeshUploadOptions(includeTextures = true),
        )
        assertEquals(1, prepared.lodPackage.resolvedFaces.size)
        assertEquals("BaseWood", prepared.lodPackage.resolvedFaces[0].materialKey)
        assertEquals(1, prepared.lodPackage.resolvedFaces[0].textureIndex)

        // Override high_lod with a custom 2-face model to verify requestSingleAssetUploadQuote forwards resolvedFaces
        val customHighModel = MeshUploadEncoder.ParsedModel(
            name = "CustomHigh",
            submeshes = listOf(
                MeshUploadEncoder.SubmeshInput(
                    name = "Trim",
                    positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
                    normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                    uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                    indices = intArrayOf(0, 1, 2),
                    materialKey = "CustomTrim",
                    diffuseColor = floatArrayOf(0.2f, 0.8f, 0.4f, 0.9f),
                    textureIndex = 1,
                ),
                MeshUploadEncoder.SubmeshInput(
                    name = "Untextured",
                    positions = floatArrayOf(1f, 0f, 0f, 2f, 0f, 0f, 1f, 1f, 0f),
                    normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                    uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                    indices = intArrayOf(0, 1, 2),
                    materialKey = "CustomSteel",
                    diffuseColor = floatArrayOf(0.7f, 0.7f, 0.7f, 1.0f),
                    textureIndex = -1,
                ),
            ),
        )
        val reencoded = AssetUploadLogic.reencodePreparedMesh(
            current = prepared,
            meshUploadOptions = MeshUploadOptions(
                highLod = MeshLodLevelOption(
                    mode = MeshLodSourceMode.LOAD_FROM_FILE,
                    customModel = customHighModel,
                    customFileName = "custom_high.glb",
                ),
                includeTextures = true,
            ),
        )
        assertEquals(listOf("CustomTrim", "CustomSteel"), reencoded.lodPackage.resolvedFaces.map { it.materialKey })

        val capUrl = "http://127.0.0.1:18080/new-file-agent-inventory"
        val uploaderUrl = "http://127.0.0.1:18080/uploader"
        var seedUrl: String? = null
        var capturedStep1Body: Map<String, Any?>? = null
        val delegateHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)

        val interceptingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = delegateHttp.get(url, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                seedUrl -> {
                    val upstream = delegateHttp.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
                    val parsed = Llsd.parseXml(upstream.body).asLlsdMap().orEmpty().toMutableMap()
                    parsed["NewFileAgentInventory"] = capUrl
                    HttpResponse(
                        upstream.status,
                        Llsd.toXml(parsed).toByteArray(Charsets.UTF_8),
                    )
                }

                capUrl -> {
                    capturedStep1Body = Llsd.parseXml(body).asLlsdMap()
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "upload",
                                "uploader" to uploaderUrl,
                                "upload_price" to 11,
                                "resource_cost" to 1.0,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )
                }

                else -> delegateHttp.post(url, body, contentType, headers, timeoutMs, maxResponseBytes)
            }
        }

        val grid = MockGrid().start()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val session = ViewerSession(interceptingHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val login = LoginClient.login(
                delegateHttp,
                LoginRequest(
                    grid = Grid("local", "MockGrid", grid.loginUrl),
                    username = "Mesh Tester",
                    password = "secret",
                    deviceId = "dev-mesh-face-binding",
                ),
            )
            seedUrl = login.seedCapability
            session.connect(login)
            val _ = withTimeout(5_000L) {
                session.capabilities.first { "NewFileAgentInventory" in it }
            }

            val quote = AssetUploadLogic.requestSingleAssetUploadQuote(
                session = session,
                kind = UploadAssetKind.MESH,
                inspection = reencoded,
                cleanName = "Custom Crate",
                cleanDesc = "Resolved face test",
                targetFolderId = UUID.randomUUID(),
                permMask = AssetUploadLogic.nextOwnerPermissionsMask(modify = true, copy = true, transfer = true),
                meshIncompleteMsg = "Mesh not ready",
            )
            assertEquals(11, quote.uploadPrice)
            val resources = capturedStep1Body?.get("asset_resources").asLlsdMap()
            assertTrue("Expected asset_resources map in step-1 quote request", resources != null)
            val textures = resources!!["texture_list"].asLlsdList()!!
            assertEquals(2, textures.size)
            assertArrayEquals(j2cTexture(1), textures[0] as ByteArray)
            assertArrayEquals(j2cTexture(2), textures[1] as ByteArray)
            val faceList = resources["instance_list"].asLlsdList()!!.first().asLlsdMap()!!["face_list"].asLlsdList()!!
            assertEquals(2, faceList.size)

            val face0 = faceList[0].asLlsdMap()!!
            val c0 = face0["diffuse_color"].asLlsdList()!!.map { (it as Number).toDouble() }
            assertEquals(0.2, c0[0], 1e-4)
            assertEquals(0.8, c0[1], 1e-4)
            assertEquals(0.4, c0[2], 1e-4)
            assertEquals(0.9, c0[3], 1e-4)
            assertEquals(1, (face0["image"] as Number).toInt())

            val face1 = faceList[1].asLlsdMap()!!
            assertEquals(-1, (face1["image"] as Number).toInt())
        } finally {
            try {
                session.logout()
            } catch (_: Throwable) {
            }
            scope.cancel()
            grid.close()
        }
    }
}
