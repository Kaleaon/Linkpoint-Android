package app.linkpoint.macrobenchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterialCodec
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.ObjectChange
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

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
    fun densePbrCrowdedAvatarsAndTeleportChurnServeViewerAssetAndRenderMaterials() {
        for (workload in listOf(BenchmarkWorkload.DENSE_PBR, BenchmarkWorkload.CROWDED_AVATARS, BenchmarkWorkload.TELEPORT_CHURN)) {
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

    @Test
    fun enrichedScenePacketEncodersRoundTripThroughCoreDecoders() {
        val avatarId = UUID.fromString("aaaaaaaa-1111-4222-8333-444444444444")
        val objectId = UUID.fromString("bbbbbbbb-1111-4222-8333-444444444444")
        val meshId = UUID.fromString("cccccccc-1111-4222-8333-444444444444")
        val pbrId = UUID.fromString("dddddddd-1111-4222-8333-444444444444")
        val textures = List(5) { idx -> UUID.fromString("eeeeeeee-1111-4222-8333-00000000000$idx") }

        val animBody = BenchmarkWorkloadServer.encodeAvatarAnimation(
            avatarId = avatarId,
            animationIds = listOf(AvatarAnimations.STAND_ID, AvatarAnimations.WALK_ID),
            sequenceBase = 7,
        )
        val decodedAnim = Messages.parse(Msg.AvatarAnimation, animBody) as? Incoming.AvatarAnimation
        assertNotNull("Expected AvatarAnimation to decode", decodedAnim)
        assertEquals(avatarId, decodedAnim!!.avatarId)
        assertEquals(listOf(AvatarAnimations.STAND_ID, AvatarAnimations.WALK_ID), decodedAnim.animations)

        val objAnimBody = BenchmarkWorkloadServer.encodeObjectAnimation(
            objectId = objectId,
            animationIds = listOf(AvatarAnimations.HOVER_ID),
            sequenceBase = 3,
        )
        val decodedObjAnim = Messages.parse(Msg.ObjectAnimation, objAnimBody) as? Incoming.ObjectAnimation
        assertNotNull("Expected ObjectAnimation to decode", decodedObjAnim)
        assertEquals(objectId, decodedObjAnim!!.objectId)
        assertEquals(listOf(AvatarAnimations.HOVER_ID), decodedObjAnim.animations)

        val bakedMap = BenchmarkWorkloadServer.buildBomBakedTextureMap(textures, offset = 0)
        val appearanceBody = BenchmarkWorkloadServer.encodeAvatarAppearance(
            avatarId = avatarId,
            bakedTextures = bakedMap,
            defaultTextureId = textures.first(),
        )
        val decodedApp = Messages.parse(Msg.AvatarAppearance, appearanceBody) as? Incoming.AvatarAppearance
        assertNotNull("Expected AvatarAppearance to decode", decodedApp)
        assertEquals(avatarId, decodedApp!!.avatarId)
        val parsedAppTe = TextureEntry.parse(decodedApp.textureEntry)
        assertNotNull("Expected AvatarAppearance TextureEntry to parse", parsedAppTe)
        assertEquals(textures[0], parsedAppTe!!.face(AvatarTextureSlots.HEAD_BAKED).textureId)
        assertEquals(textures[1], parsedAppTe.face(AvatarTextureSlots.UPPER_BAKED).textureId)
        assertEquals(textures[2], parsedAppTe.face(AvatarTextureSlots.LOWER_BAKED).textureId)

        val psBlock = BenchmarkWorkloadServer.encodeParticleBlock(textures[0])
        assertEquals(ParticleParams.LEGACY_SIZE, psBlock.size)
        val parsedParticles = ParticleParams.parse(psBlock)
        assertNotNull("Expected ParticleParams to parse", parsedParticles)
        assertEquals(textures[0], parsedParticles!!.textureId)
        assertTrue(parsedParticles.burstPartCount > 0)

        val fullUpdateBody = BenchmarkWorkloadServer.encodeFullObjectUpdate(
            localId = 4242L,
            fullId = objectId,
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 26f),
            scale = Vec3(2f, 2f, 2f),
            textureEntry = BenchmarkWorkloadServer.encodeSingleTextureEntry(textures[0]),
            meshAssetId = meshId,
            pbrMaterialId = pbrId,
            isAnimesh = true,
            particleBlock = psBlock,
        )
        val fullChanges = ObjectDecoder.decode(Msg.ObjectUpdate, fullUpdateBody)
        assertEquals(1, fullChanges.size)
        val simObj = (fullChanges.first() as ObjectChange.Full).obj
        assertTrue("Expected Animesh flag on decoded object", simObj.isAnimesh)
        assertNotNull("Expected ParticleParams on decoded object", simObj.particles)
        assertEquals(listOf(pbrId), simObj.materialIds)

        val terseBody = BenchmarkWorkloadServer.encodeImprovedTerseObjectUpdate(
            regionHandle = 123456L,
            localId = 4242L,
            position = Vec3(129.5f, 127.25f, 26.5f),
            velocity = Vec3(1.5f, -0.5f, 0f),
            rotation = Quat(0f, 0f, 0.38268343f, 0.9238795f),
            isAvatar = true,
        )
        val terseChanges = ObjectDecoder.decode(Msg.ImprovedTerseObjectUpdate, terseBody)
        assertEquals(1, terseChanges.size)
        val motion = terseChanges.first() as ObjectChange.Motion
        assertEquals(4242L, motion.localId)
        assertTrue(motion.isAvatar)
        assertEquals(129.5f, motion.position.x, 0.01f)
        assertEquals(127.25f, motion.position.y, 0.01f)
    }

    @Test
    fun diagnosticSummaryExposesEnrichedTelemetryCounters() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.CROWDED_AVATARS).start().use { server ->
            assertEquals(0, server.avatarAnimationPacketsSent)
            assertEquals(0, server.avatarAppearancePacketsSent)
            assertEquals(0, server.animeshObjectsSent)
            assertEquals(0, server.particleObjectsSent)
            assertEquals(0, server.terseUpdatePacketsSent)
            val summary = server.diagnosticSummary()
            assertTrue("Expected avatarAnim in summary: $summary", summary.contains("avatarAnim=0"))
            assertTrue("Expected avatarApp in summary: $summary", summary.contains("avatarApp=0"))
            assertTrue("Expected animesh in summary: $summary", summary.contains("animesh=0"))
            assertTrue("Expected particles in summary: $summary", summary.contains("particles=0"))
            assertTrue("Expected terse in summary: $summary", summary.contains("terse=0"))
            // Verify packet codec round-trip helper compiles and stays valid.
            val encoded = PacketCodec.encode(1, 0, Msg.StartPingCheck, byteArrayOf(1))
            assertTrue(encoded.isNotEmpty())
        }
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
