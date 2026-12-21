package app.linkpoint.macrobenchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterialCodec
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

/**
 * Instrumentation verification for [BenchmarkWorkloadServer] contracts:
 * - `/seed` advertises `ViewerAsset` and `RenderMaterials` capabilities
 * - `DENSE_PBR` and `TELEPORT_CHURN` serve HTTP 200 glTF 2.0 envelopes and legacy materials
 * - Multi-LOD rigged LLMesh decodes across all 4 LODs via [LlMesh.decode]
 * - Deterministic 256px and 512px J2K textures decode cleanly via [J2kDecoder.decode]
 * - [StartupBenchmark] enforces the 5-iteration sample floor
 */
@RunWith(AndroidJUnit4::class)
class BenchmarkWorkloadServerTest {

    @Test
    fun densePbrAndTeleportChurnServeViewerAssetAndRenderMaterials() {
        for (workload in listOf(BenchmarkWorkload.DENSE_PBR, BenchmarkWorkload.TELEPORT_CHURN)) {
            BenchmarkWorkloadServer(workload = workload).start().use { server ->
                val seedResp = httpGet("${server.baseUrl}/seed?region=0")
                assertEquals(200, seedResp.first)
                val caps = Llsd.parseXml(seedResp.second) as? Map<*, *>
                assertNotNull("Expected LLSD map from /seed", caps)
                val viewerAssetUrl = caps?.get("ViewerAsset") as? String
                val renderMaterialsUrl = caps?.get("RenderMaterials") as? String
                assertNotNull("Expected ViewerAsset capability in /seed for $workload", viewerAssetUrl)
                assertNotNull("Expected RenderMaterials capability in /seed for $workload", renderMaterialsUrl)

                val region = server.regions.first()
                val pbrId = region.pbrMaterialIds.first()
                val assetResp = httpGet("$viewerAssetUrl?material_id=$pbrId")
                assertEquals(200, assetResp.first)
                val parsedMaterial = GltfMaterial.parseAsset(assetResp.second)
                assertTrue(
                    "Expected BASE_COLOR texture in parsed glTF material",
                    TextureSlot.BASE_COLOR in parsedMaterial.textures,
                )
                assertTrue(
                    "Expected NORMAL texture in parsed glTF material",
                    TextureSlot.NORMAL in parsedMaterial.textures,
                )
                assertTrue("Expected non-zero ViewerAsset hits for $workload", server.viewerAssetHits > 0)

                val legacyIds = region.legacyMaterialIds
                val postBody = LegacyMaterialCodec.encodeRequest(legacyIds)
                val matResp = httpPost(renderMaterialsUrl!!, postBody, "application/llsd+xml")
                assertEquals(200, matResp.first)
                val decodedLegacy = LegacyMaterialCodec.decodeResponse(matResp.second)
                assertEquals(legacyIds.size, decodedLegacy.size)
                assertTrue("Expected non-zero RenderMaterials hits for $workload", server.renderMaterialsHits > 0)
            }
        }
    }

    @Test
    fun multiLodRiggedMeshDecodesAllFourLodsWithNormalsUvsAndSkinWeights() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.CROWDED_AVATARS).start().use { server ->
            val meshId = server.regions.first().meshAssetId
            val meshResp = httpGet("${server.baseUrl}/mesh?mesh_id=$meshId")
            assertEquals(200, meshResp.first)
            assertTrue("Expected non-zero mesh hits", server.meshHits > 0)

            val lods = listOf("high_lod", "medium_lod", "low_lod", "lowest_lod")
            val triangleCounts = ArrayList<Int>(lods.size)
            for (lod in lods) {
                val decoded = LlMesh.decode(meshResp.second, preferred = lod)
                assertEquals(lod, decoded.lod)
                assertTrue("Expected hasSkin=true on $lod", decoded.hasSkin)
                val skin = decoded.skin
                assertNotNull("Expected non-null MeshSkin on $lod", skin)
                assertEquals(listOf("mPelvis", "mTorso", "mChest", "mHead"), skin!!.jointNames)
                assertTrue("Expected at least one face on $lod", decoded.faces.isNotEmpty())
                val face = decoded.faces.first()
                assertTrue("Expected positions on $lod", face.positions.isNotEmpty())
                assertEquals(face.positions.size, face.normals.size)
                assertEquals((face.positions.size / 3) * 2, face.uvs.size)
                assertNotNull("Expected skinJoints on $lod", face.skinJoints)
                assertNotNull("Expected skinWeights on $lod", face.skinWeights)
                assertTrue("Expected triangles on $lod", face.indices.size >= 36)
                val _ = triangleCounts.add(face.indices.size / 3)
            }
            assertTrue(
                "Expected decreasing triangle counts across LODs, got $triangleCounts",
                triangleCounts[0] > triangleCounts[1] &&
                    triangleCounts[1] > triangleCounts[2] &&
                    triangleCounts[2] > triangleCounts[3],
            )
        }
    }

    @Test
    fun deterministic256And512J2kTexturesDecodeToExpectedDimensions() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.DENSE_PBR).start().use { server ->
            val region = server.regions.first()
            val tex256Id = region.primTextureIds[0]
            val tex512Id = region.primTextureIds[1]
            assertEquals(256, server.textureDimensionFor(tex256Id))
            assertEquals(512, server.textureDimensionFor(tex512Id))

            val resp256 = httpGet("${server.baseUrl}/tex?texture_id=$tex256Id")
            assertEquals(200, resp256.first)
            val img256 = J2kDecoder.decode(resp256.second)
            assertEquals(256, img256.width)
            assertEquals(256, img256.height)

            val resp512 = httpGet("${server.baseUrl}/tex?texture_id=$tex512Id")
            assertEquals(200, resp512.first)
            val img512 = J2kDecoder.decode(resp512.second)
            assertEquals(512, img512.width)
            assertEquals(512, img512.height)
            assertTrue("Expected at least 2 texture hits", server.textureHits >= 2)
        }
    }

    @Test
    fun textureEntryEncodesLegacyMaterialIdAndStartupEnforcesFiveIterations() {
        val texId = java.util.UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val legacyMatId = java.util.UUID.fromString("11111111-2222-4333-8444-555555555555")
        val encoded = BenchmarkWorkloadServer.encodeSingleTextureEntry(texId, legacyMatId)
        val parsed = TextureEntry.parse(encoded)
        assertNotNull(parsed)
        assertEquals(texId, parsed!!.default.textureId)
        assertEquals(legacyMatId, parsed.default.materialId)

        val encodedWithoutLegacy = BenchmarkWorkloadServer.encodeSingleTextureEntry(texId)
        val parsedWithoutLegacy = TextureEntry.parse(encodedWithoutLegacy)
        assertNotNull(parsedWithoutLegacy)
        assertEquals(FaceAppearance.NULL_ID, parsedWithoutLegacy!!.default.materialId)

        assertEquals(5, StartupBenchmark.resolveStartupIterations(1))
        assertEquals(5, StartupBenchmark.resolveStartupIterations(3))
        assertEquals(5, StartupBenchmark.resolveStartupIterations(5))
        assertEquals(8, StartupBenchmark.resolveStartupIterations(8))
    }

    private fun httpGet(url: String): Pair<Int, ByteArray> {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 5_000
            conn.readTimeout = 10_000
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readBytes() } ?: ByteArray(0)
            code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun httpPost(url: String, payload: ByteArray, contentType: String): Pair<Int, ByteArray> {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 5_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("Content-Type", contentType)
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { it.readBytes() } ?: ByteArray(0)
            code to body
        } finally {
            conn.disconnect()
        }
    }
}
