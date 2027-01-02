package app.linkpoint.macrobenchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.linkpoint.core.benchmark.CanonicalWorkloads
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.env.Env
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
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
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
    fun regionCrossingServerBindsDistinctRegionPortsAndDeliversQueuedEventQueueEvents() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.REGION_CROSSING).start().use { server ->
            assertEquals(3, server.regions.size)
            val ports = (0 until server.regions.size).map { server.regionUdpPort(it) }
            assertEquals("Each region must bind a distinct UDP port", 3, ports.toSet().size)

            server.enableNeighbourSimulator(targetRegionIndex = 1, sourceRegionIndex = 0)
            val enableResp = httpGet("${server.baseUrl}/eq?region=0")
            assertEquals(200, enableResp.first)
            val enableMap = Llsd.parseXml(enableResp.second) as? Map<*, *>
            val enableEvents = enableMap?.get("events") as? List<*>
            assertEquals(1, enableEvents?.size)
            val enableEvent = enableEvents!![0] as Map<*, *>
            assertEquals("EnableSimulator", enableEvent["message"])
            val simInfo = ((enableEvent["body"] as Map<*, *>)["SimulatorInfo"] as List<*>)[0] as Map<*, *>
            assertEquals(server.regionUdpPort(1), simInfo["Port"])

            val address = InetAddress.getByName("127.0.0.1")
            DatagramSocket().use { socket ->
                val useCircuit = Messages.useCircuitCode(99, server.sessionId, server.agentId)
                sendUdpPacket(socket, address, server.regionUdpPort(1), 1, useCircuit.id, useCircuit.body)
                assertTrue(
                    "Expected child circuit pre-warm on region 1 UDP port",
                    server.waitForChildCircuitPrewarm(1, timeoutMs = 3_000L),
                )
                assertEquals(1, server.useCircuitCodeCountForRegion(1))

                server.triggerRegionCrossing(sourceRegionIndex = 0, targetRegionIndex = 1)
                val crossedResp = httpGet("${server.baseUrl}/eq?region=0")
                assertEquals(200, crossedResp.first)
                val crossedMap = Llsd.parseXml(crossedResp.second) as? Map<*, *>
                val crossedEvents = crossedMap?.get("events") as? List<*>
                assertEquals(1, crossedEvents?.size)
                val crossedEvent = crossedEvents!![0] as Map<*, *>
                assertEquals("CrossedRegion", crossedEvent["message"])

                val seedResp = httpGet("${server.baseUrl}/seed?region=1")
                assertEquals(200, seedResp.first)
                val complete = Messages.completeAgentMovement(server.agentId, server.sessionId, 99)
                sendUdpPacket(socket, address, server.regionUdpPort(1), 2, complete.id, complete.body)
                assertTrue(
                    "Expected region crossing completion after CompleteAgentMovement on region 1",
                    server.waitForRegionCrossingTransition(
                        expectedRegionIndex = 1,
                        minSeedCount = 1,
                        minCompletedCrossings = 1,
                        timeoutMs = 3_000L,
                    ),
                )
                assertEquals(1, server.completedRegionCrossingCount)
                assertEquals(0, server.completedTeleportCount)
            }
        }
    }

    @Test
    fun teleportRouteDiagnosticsCountRealRequestsWithoutExposingNamesOrHandles() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.TELEPORT_CHURN).start().use { server ->
            val login = httpGet(server.loginUrl)
            assertEquals(200, login.first)
            val udpPort = extractSimPort(String(login.second, Charsets.UTF_8))
            val address = InetAddress.getByName("127.0.0.1")
            val privateMarker = "private-unknown-region-marker"
            DatagramSocket().use { socket ->
                fun sendMap(seq: Int, name: String) {
                    val packet = Messages.mapNameRequest(server.agentId, server.sessionId, name)
                    sendUdpPacket(socket, address, udpPort, seq, packet.id, packet.body)
                }
                fun sendLocation(seq: Int, handle: Long) {
                    val packet = Messages.teleportLocationRequest(server.agentId, server.sessionId, handle, 128f, 128f, 25f)
                    sendUdpPacket(socket, address, udpPort, seq, packet.id, packet.body)
                }
                sendMap(1, server.regions[1].name)
                sendMap(2, "Bench teleport-churn")
                sendMap(3, privateMarker)
                sendLocation(4, server.regions[1].regionHandle)
                sendLocation(5, 1L)
                val expected = mapOf(
                    "mapNameReceived" to 3,
                    "mapNameExact" to 1,
                    "mapNamePartial" to 1,
                    "mapNameMiss" to 1,
                    "locationReceived" to 2,
                    "locationKnown" to 1,
                    "locationUnknownFallback" to 1,
                )
                val deadline = System.nanoTime() + 3_000_000_000L
                while (server.teleportRouteDiagnostics() != expected && System.nanoTime() < deadline) {
                    Thread.sleep(10L)
                }
                assertEquals(expected, server.teleportRouteDiagnostics())
                assertFalse(server.teleportRouteDiagnostics().toString().contains(privateMarker))
                assertEquals(0, server.completedTeleportCount)
                assertEquals(0, server.textureHits)
                assertEquals(0, server.meshHits)
            }
        }
    }

    @Test
    fun separateWorkloadServersDoNotAliasPersistentAssetCacheKeys() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.SPARSE_BASELINE, textureDimension = 128).start().use { first ->
            BenchmarkWorkloadServer(workload = BenchmarkWorkload.SPARSE_BASELINE, textureDimension = 128).start().use { second ->
                fun ids(server: BenchmarkWorkloadServer): Set<UUID> = server.regions.flatMap { region ->
                    region.primTextureIds + region.terrainTextureIds + region.staticMeshAssetIds +
                        region.riggedMeshAssetIds + region.pbrMaterialIds + region.legacyMaterialIds +
                        listOfNotNull(region.sculptTextureId)
                }.toSet()
                assertEquals(ids(first).size, ids(second).size)
                assertTrue(ids(first).intersect(ids(second)).isEmpty())
                assertFalse(FaceAppearance.NULL_ID in ids(first))
                assertFalse(FaceAppearance.NULL_ID in ids(second))
                assertEquals(first.agentId, second.agentId)
                assertEquals(first.sessionId, second.sessionId)
                assertEquals(first.regions.map { it.name to it.regionHandle }, second.regions.map { it.name to it.regionHandle })
                val a = first.regions.first()
                val b = second.regions.first()
                val firstMesh = httpGet("${first.baseUrl}/mesh?mesh_id=${a.staticMeshAssetIds.first()}")
                assertEquals(200, firstMesh.first)
                val cacheDir = kotlin.io.path.createTempDirectory("benchmark-mesh-cache").toFile()
                try {
                    val disk = DiskByteCache(cacheDir, 4L * 1024L * 1024L)
                    // The actual MeshSliceDownloader legacy disk key is mesh_<uuid>.
                    disk.put("mesh_${a.staticMeshAssetIds.first()}", firstMesh.second)
                    assertTrue(firstMesh.second.contentEquals(disk.get("mesh_${a.staticMeshAssetIds.first()}")))
                    assertNull(disk.get("mesh_${b.staticMeshAssetIds.first()}"))
                } finally {
                    val _ = cacheDir.deleteRecursively()
                }
                val secondMesh = httpGet("${second.baseUrl}/mesh?mesh_id=${b.staticMeshAssetIds.first()}")
                assertEquals(200, secondMesh.first)
                assertTrue(firstMesh.second.contentEquals(secondMesh.second))
                val firstTexture = httpGet("${first.baseUrl}/tex?texture_id=${a.primTextureIds.first()}")
                val secondTexture = httpGet("${second.baseUrl}/tex?texture_id=${b.primTextureIds.first()}")
                assertEquals(200, firstTexture.first)
                assertEquals(200, secondTexture.first)
                assertTrue(firstTexture.second.contentEquals(secondTexture.second))
                assertEquals(404, httpGet("${second.baseUrl}/mesh?mesh_id=${a.staticMeshAssetIds.first()}").first)
                assertEquals(404, httpGet("${second.baseUrl}/tex?texture_id=${a.primTextureIds.first()}").first)
                assertEquals(1, second.meshHits)
                assertEquals(1, second.textureHits)
                assertEquals(2, second.notFoundResponseCount)
            }
        }
    }

    @Test
    fun notFoundDiagnosticsClassifyMissesWithoutChangingStatusOrExposingRequestData() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.DENSE_PBR).start().use { server ->
            val textureId = server.regions.first().primTextureIds.first()
            val missingId = UUID.fromString("ffffffff-ffff-4fff-8fff-ffffffffffff")
            val unknownPath = "/private-path-marker"
            val requests = listOf(
                "/tex?texture_id=$missingId",
                "/tex?texture_id=$missingId",
                "/tex",
                "/tex?texture_id=invalid-value-marker",
                "/mesh?mesh_id=$textureId",
                "/asset?material_id=$missingId",
                "/asset?texture_id=${FaceAppearance.NULL_ID}",
                "/asset?mesh_id=$missingId",
                "/asset?sound_id=$missingId",
                "$unknownPath?token=private-query-marker",
            )
            requests.forEach { path -> assertEquals(404, httpGet(server.baseUrl + path).first) }
            assertEquals(requests.size, server.notFoundResponseCount)
            assertEquals(1, server.pbrMaterialNotFoundCount)
            assertEquals(0, server.environmentTextureHits)
            assertEquals(
                mapOf(
                    "tex:outside-fixture" to 2,
                    "tex:missing-id" to 1,
                    "tex:invalid-id" to 1,
                    "mesh:fixture-texture" to 1,
                    "asset-material:outside-fixture" to 1,
                    "asset-texture:zero-id" to 1,
                    "asset-mesh:outside-fixture" to 1,
                    "asset-unrecognized:missing-id" to 1,
                    "unhandled-route:not-applicable" to 1,
                ),
                server.httpNotFoundDiagnostics(),
            )
            val summary = server.diagnosticSummary()
            assertTrue(summary.contains("http404Categories="))
            listOf(
                missingId.toString(),
                textureId.toString(),
                unknownPath,
                "invalid-value-marker",
                "private-query-marker",
            ).forEach { raw -> assertFalse("Diagnostic must not contain request data", summary.contains(raw)) }
        }
    }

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
                if (server.tierSpec.usesPbrMaterials) {
                    assertEquals(server.tierSpec.pbrMaterialCount, region.pbrMaterialIds.size)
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
                } else {
                    assertTrue(
                        "Expected no PBR materials for non-PBR canonical tier $workload",
                        region.pbrMaterialIds.isEmpty(),
                    )
                }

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
            val region = server.regions.first()
            assertEquals(
                BenchmarkWorkloadServer.RIGGED_MESH_VARIANTS_PER_REGION,
                region.riggedMeshAssetIds.size,
            )
            val payloads = ArrayList<ByteArray>(region.riggedMeshAssetIds.size)
            val observedJointSets = ArrayList<List<String>>(region.riggedMeshAssetIds.size)
            val lods = listOf("high_lod", "medium_lod", "low_lod", "lowest_lod")

            region.riggedMeshAssetIds.forEachIndexed { variantIdx, meshId ->
                val meshResp = httpGet("${server.baseUrl}/mesh?mesh_id=$meshId")
                assertEquals(200, meshResp.first)
                val _ = payloads.add(meshResp.second)
                val triangleCounts = ArrayList<Int>(lods.size)
                for (lod in lods) {
                    val decoded = LlMesh.decode(meshResp.second, preferred = lod)
                    assertEquals(lod, decoded.lod)
                    assertTrue("Expected hasSkin=true on variant=$variantIdx $lod", decoded.hasSkin)
                    val skin = decoded.skin
                    assertNotNull("Expected non-null MeshSkin on variant=$variantIdx $lod", skin)
                    assertEquals(
                        BenchmarkWorkloadServer.RIGGED_JOINT_SETS[variantIdx],
                        skin!!.jointNames,
                    )
                    if (lod == "high_lod") {
                        val _ = observedJointSets.add(skin.jointNames)
                    }
                    assertTrue("Expected at least one face on variant=$variantIdx $lod", decoded.faces.isNotEmpty())
                    val face = decoded.faces.first()
                    assertTrue("Expected positions on variant=$variantIdx $lod", face.positions.isNotEmpty())
                    assertEquals(face.positions.size, face.normals.size)
                    assertEquals((face.positions.size / 3) * 2, face.uvs.size)
                    assertNotNull("Expected skinJoints on variant=$variantIdx $lod", face.skinJoints)
                    assertNotNull("Expected skinWeights on variant=$variantIdx $lod", face.skinWeights)
                    assertTrue("Expected triangles on variant=$variantIdx $lod", face.indices.size >= 36)
                    val _ = triangleCounts.add(face.indices.size / 3)
                }
                assertTrue(
                    "Expected decreasing triangle counts across LODs for variant=$variantIdx, got $triangleCounts",
                    triangleCounts[0] > triangleCounts[1] &&
                        triangleCounts[1] > triangleCounts[2] &&
                        triangleCounts[2] > triangleCounts[3],
                )
            }
            assertEquals(4, observedJointSets.distinct().size)
            assertEquals(4, payloads.map { it.contentHashCode() }.distinct().size)
            assertEquals(0, server.notFoundResponseCount)
            assertTrue("Expected >= 4 mesh hits", server.meshHits >= 4)
        }
    }

    @Test
    fun multiLodStaticMeshesDecodeAllFourDistinctVariantsWithZero404s() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.DENSE_PBR).start().use { server ->
            val region = server.regions.first()
            assertEquals(
                BenchmarkWorkloadServer.STATIC_MESH_VARIANTS_PER_REGION,
                region.staticMeshAssetIds.size,
            )
            val lods = listOf("high_lod", "medium_lod", "low_lod", "lowest_lod")
            val payloads = ArrayList<ByteArray>(region.staticMeshAssetIds.size)

            region.staticMeshAssetIds.forEachIndexed { variantIdx, meshId ->
                val meshResp = httpGet("${server.baseUrl}/asset?mesh_id=$meshId")
                assertEquals(200, meshResp.first)
                val _ = payloads.add(meshResp.second)
                val triangleCounts = ArrayList<Int>(lods.size)
                for (lod in lods) {
                    val decoded = LlMesh.decode(meshResp.second, preferred = lod)
                    assertEquals(lod, decoded.lod)
                    assertFalse("Expected static mesh variant=$variantIdx $lod to have hasSkin=false", decoded.hasSkin)
                    assertTrue("Expected at least one face on static variant=$variantIdx $lod", decoded.faces.isNotEmpty())
                    val face = decoded.faces.first()
                    assertTrue("Expected positions on static variant=$variantIdx $lod", face.positions.isNotEmpty())
                    assertEquals(face.positions.size, face.normals.size)
                    assertEquals((face.positions.size / 3) * 2, face.uvs.size)
                    assertTrue("Expected triangles on static variant=$variantIdx $lod", face.indices.size >= 36)
                    val _ = triangleCounts.add(face.indices.size / 3)
                }
                assertTrue(
                    "Expected decreasing triangle counts across static LODs for variant=$variantIdx, got $triangleCounts",
                    triangleCounts[0] > triangleCounts[1] &&
                        triangleCounts[1] > triangleCounts[2] &&
                        triangleCounts[2] > triangleCounts[3],
                )
            }
            assertEquals(4, payloads.map { it.contentHashCode() }.distinct().size)
            assertEquals(0, server.notFoundResponseCount)
            assertEquals(4, server.meshFetchCountForRegion(0))
        }
    }

    @Test
    fun teleportChurnTelemetryFailsWhenSkippedOrSingleRegionAndPassesOnMultiRegionTurnover() {
        // Negative case 1: teleport skipped (only region 0 seed and assets fetched).
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.TELEPORT_CHURN).start().use { server ->
            val region0 = server.regions[0]
            assertEquals(200, httpGet("${server.baseUrl}/seed?region=0").first)
            assertEquals(200, httpGet("${server.baseUrl}/tex?texture_id=${region0.primTextureIds.first()}").first)
            assertEquals(200, httpGet("${server.baseUrl}/mesh?mesh_id=${region0.staticMeshAssetIds.first()}").first)
            assertEquals(1, server.seedRequestCount)
            assertEquals(0, server.completedTeleportCount)
            assertEquals(1, server.distinctTextureRegionsCount)
            assertEquals(1, server.distinctMeshRegionsCount)
            try {
                FrameTimingBenchmark.verifyTeleportChurnTelemetry(server)
                fail("Expected verifyTeleportChurnTelemetry to fail when teleport is skipped")
            } catch (expected: AssertionError) {
                assertTrue(expected.message.orEmpty().contains("seedRequestCount"))
            }
        }

        // Negative case 2: single-region teleport (targets region 0 repeatedly, never streams region 1 assets).
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.TELEPORT_CHURN).start().use { server ->
            val region0 = server.regions[0]
            val loginResp = httpGet(server.loginUrl)
            assertEquals(200, loginResp.first)
            val udpPort = extractSimPort(String(loginResp.second, Charsets.UTF_8))
            DatagramSocket().use { clientSocket ->
                val serverAddr = InetAddress.getByName("127.0.0.1")
                assertEquals(200, httpGet("${server.baseUrl}/seed?region=0").first)
                sendUdpPacket(
                    clientSocket,
                    serverAddr,
                    udpPort,
                    seq = 1,
                    msgId = Msg.CompleteAgentMovement,
                    body = app.linkpoint.core.net.WireWriter()
                        .uuid(server.agentId)
                        .uuid(server.sessionId)
                        .u32(server.circuitCode.toLong())
                        .toByteArray(),
                )
                assertEquals(200, httpGet("${server.baseUrl}/tex?texture_id=${region0.primTextureIds.first()}").first)
                assertEquals(200, httpGet("${server.baseUrl}/mesh?mesh_id=${region0.staticMeshAssetIds.first()}").first)

                // Teleport to region 0 again (single-region target)
                sendUdpPacket(
                    clientSocket,
                    serverAddr,
                    udpPort,
                    seq = 2,
                    msgId = Msg.TeleportLocationRequest,
                    body = app.linkpoint.core.net.WireWriter()
                        .uuid(server.agentId)
                        .uuid(server.sessionId)
                        .u64(region0.regionHandle)
                        .vec3(128f, 128f, 26f)
                        .vec3(1f, 0f, 0f)
                        .toByteArray(),
                )
                Thread.sleep(100L)
                assertEquals(200, httpGet("${server.baseUrl}/seed?region=0").first)
                sendUdpPacket(
                    clientSocket,
                    serverAddr,
                    udpPort,
                    seq = 3,
                    msgId = Msg.CompleteAgentMovement,
                    body = app.linkpoint.core.net.WireWriter()
                        .uuid(server.agentId)
                        .uuid(server.sessionId)
                        .u32(server.circuitCode.toLong())
                        .toByteArray(),
                )
                assertTrue(
                    "Expected single-region transition ack",
                    server.waitForRegionTransition(
                        expectedRegionIndex = 0,
                        minSeedCount = 2,
                        minCompletedTeleports = 1,
                        timeoutMs = 3_000L,
                    ),
                )
            }
            try {
                FrameTimingBenchmark.verifyTeleportChurnTelemetry(server)
                fail("Expected verifyTeleportChurnTelemetry to fail when only a single region streams assets")
            } catch (expected: AssertionError) {
                assertTrue(expected.message.orEmpty().contains("distinct regions"))
            }
        }

        // Positive case: multi-region teleport transitions from region 0 to region 1 and streams both regions.
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.TELEPORT_CHURN).start().use { server ->
            val region0 = server.regions[0]
            val region1 = server.regions[1]
            val loginResp = httpGet(server.loginUrl)
            assertEquals(200, loginResp.first)
            val udpPort = extractSimPort(String(loginResp.second, Charsets.UTF_8))
            DatagramSocket().use { clientSocket ->
                val serverAddr = InetAddress.getByName("127.0.0.1")
                assertEquals(200, httpGet("${server.baseUrl}/seed?region=0").first)
                sendUdpPacket(
                    clientSocket,
                    serverAddr,
                    udpPort,
                    seq = 1,
                    msgId = Msg.CompleteAgentMovement,
                    body = app.linkpoint.core.net.WireWriter()
                        .uuid(server.agentId)
                        .uuid(server.sessionId)
                        .u32(server.circuitCode.toLong())
                        .toByteArray(),
                )
                assertEquals(200, httpGet("${server.baseUrl}/tex?texture_id=${region0.primTextureIds.first()}").first)
                assertEquals(200, httpGet("${server.baseUrl}/mesh?mesh_id=${region0.staticMeshAssetIds.first()}").first)

                sendUdpPacket(
                    clientSocket,
                    serverAddr,
                    udpPort,
                    seq = 2,
                    msgId = Msg.TeleportLocationRequest,
                    body = app.linkpoint.core.net.WireWriter()
                        .uuid(server.agentId)
                        .uuid(server.sessionId)
                        .u64(region1.regionHandle)
                        .vec3(128f, 128f, 26f)
                        .vec3(1f, 0f, 0f)
                        .toByteArray(),
                )
                Thread.sleep(100L)
                assertEquals(200, httpGet("${server.baseUrl}/seed?region=1").first)
                sendUdpPacket(
                    clientSocket,
                    serverAddr,
                    udpPort,
                    seq = 3,
                    msgId = Msg.CompleteAgentMovement,
                    body = app.linkpoint.core.net.WireWriter()
                        .uuid(server.agentId)
                        .uuid(server.sessionId)
                        .u32(server.circuitCode.toLong())
                        .toByteArray(),
                )
                assertEquals(200, httpGet("${server.baseUrl}/tex?texture_id=${region1.primTextureIds.first()}").first)
                assertEquals(200, httpGet("${server.baseUrl}/mesh?mesh_id=${region1.riggedMeshAssetIds.first()}").first)
                assertTrue(
                    "Expected region 1 transition and initial asset streaming",
                    server.waitForRegionTransition(
                        expectedRegionIndex = 1,
                        minSeedCount = 2,
                        minCompletedTeleports = 1,
                        timeoutMs = 3_000L,
                    ),
                )
            }
            FrameTimingBenchmark.verifyTeleportChurnTelemetry(server)
            assertEquals(0, server.notFoundResponseCount)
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
    fun defaultEnvironmentTexturesDecodeAndNeverSatisfyRegionWorkloadCounters() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.TELEPORT_CHURN).start().use { server ->
            val ids = listOf(
                Env.DEFAULT_CLOUD_NOISE,
                Env.DEFAULT_BLOOM,
                Env.DEFAULT_MOON,
                Env.DEFAULT_RAINBOW,
                Env.DEFAULT_HALO,
                Env.DEFAULT_WATER_NORMAL,
            )
            for (id in ids) {
                val texture = httpGet("${server.baseUrl}/tex?texture_id=$id")
                val viewerAsset = httpGet("${server.baseUrl}/asset?texture_id=$id")
                assertEquals(200, texture.first)
                assertEquals(200, viewerAsset.first)
                assertTrue(texture.second.contentEquals(viewerAsset.second))
                val decoded = J2kDecoder.decode(texture.second)
                assertEquals(BenchmarkEnvironmentTextures.DIMENSION, decoded.width)
                assertEquals(BenchmarkEnvironmentTextures.DIMENSION, decoded.height)
            }
            assertEquals(12, server.environmentTextureHits)
            assertEquals(0, server.textureHits)
            assertEquals(0, server.distinctTextureRegionsCount)
            assertTrue(server.regions.all { server.textureFetchCountForRegion(it.index) == 0 })
            assertEquals(0, server.notFoundResponseCount)
            val unknown = UUID.fromString("11111111-2222-3333-4444-555555555556")
            assertEquals(404, httpGet("${server.baseUrl}/tex?texture_id=$unknown").first)
            assertEquals(404, httpGet("${server.baseUrl}/asset?texture_id=$unknown").first)
            assertEquals(2, server.notFoundResponseCount)
            assertEquals(
                mapOf("tex:outside-fixture" to 1, "asset-texture:outside-fixture" to 1),
                server.httpNotFoundDiagnostics(),
            )
            assertEquals(0, server.pbrMaterialNotFoundCount)
            assertEquals(12, server.environmentTextureHits)
            assertEquals(0, server.textureHits)
            val prim = server.regions.first().primTextureIds.first()
            assertEquals(200, httpGet("${server.baseUrl}/tex?texture_id=$prim").first)
            assertEquals(1, server.textureHits)
            assertEquals(1, server.textureFetchCountForRegion(0))
            assertEquals(12, server.environmentTextureHits)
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

        for (backend in BenchmarkBackend.entries) {
            assertEquals(
                "Expected 5 min iterations for $backend (requireHardwareVulkan=false)",
                5,
                FrameTimingBenchmark.resolveMinIterations(backend, requireHardwareVulkan = false),
            )
            assertEquals(
                "Expected 5 min iterations for $backend (requireHardwareVulkan=true)",
                5,
                FrameTimingBenchmark.resolveMinIterations(backend, requireHardwareVulkan = true),
            )
        }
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
            assertTrue("Expected teleports in summary: $summary", summary.contains("teleports=0"))
            assertTrue("Expected distinctTexRegions in summary: $summary", summary.contains("distinctTexRegions=0"))
            assertTrue("Expected distinctMeshRegions in summary: $summary", summary.contains("distinctMeshRegions=0"))
            // Verify packet codec round-trip helper compiles and stays valid.
            val encoded = PacketCodec.encode(1, 0, Msg.StartPingCheck, byteArrayOf(1))
            assertTrue(encoded.isNotEmpty())
        }
    }

    @Test
    fun allCanonicalTiersMatchSharedCanonicalWorkloadsContractOnWire() {
        val cases = listOf(
            BenchmarkWorkload.SPARSE_BASELINE to CanonicalWorkloads.SPARSE_BASELINE_ID,
            BenchmarkWorkload.DENSE_PBR to CanonicalWorkloads.DENSE_PBR_ID,
            BenchmarkWorkload.CROWDED_AVATARS to CanonicalWorkloads.CROWDED_AVATARS_ID,
            BenchmarkWorkload.TELEPORT_CHURN to CanonicalWorkloads.TELEPORT_CHURN_ID,
            BenchmarkWorkload.HEAVY_COMBINED to CanonicalWorkloads.HEAVY_COMBINED_ID,
        )
        for ((workload, tierId) in cases) {
            val expected = CanonicalWorkloads.tierById(tierId)
            BenchmarkWorkloadServer(workload = workload).start().use { server ->
                assertEquals("Tier spec id mismatch for $workload", expected.id, server.tierSpec.id)
                assertEquals("Manifest version mismatch for $tierId", CanonicalWorkloads.manifest.schemaVersion, server.manifestVersion)
                assertEquals(
                    "Execution mode mismatch for $tierId",
                    CanonicalWorkloads.EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING,
                    server.executionMode,
                )
                val summary = server.diagnosticSummary()
                assertTrue("Expected manifestVersion in summary: $summary", summary.contains("manifestVersion=${server.manifestVersion}"))
                assertTrue("Expected tier in summary: $summary", summary.contains("tier=${expected.id}"))
                assertTrue("Expected executionMode in summary: $summary", summary.contains("executionMode=${server.executionMode}"))
                assertEquals("Region count mismatch for $tierId", expected.regionCount, server.regions.size)
                val region0 = server.regions.first()
                assertEquals(
                    "Texture budget mismatch for $tierId",
                    expected.textureBudgetPerRegion,
                    region0.primTextureIds.size,
                )
                val observedTexDims = region0.primTextureIds.mapNotNull { server.textureDimensionFor(it) }.toSet()
                assertEquals(
                    "Texture dimensions mismatch for $tierId",
                    expected.textureDimensions.toSet(),
                    observedTexDims,
                )
                assertEquals(
                    "PBR material count mismatch for $tierId",
                    expected.pbrMaterialCount,
                    region0.pbrMaterialIds.size,
                )
                assertEquals(
                    "Sculpt texture presence mismatch for $tierId",
                    expected.sculptCount > 0,
                    region0.sculptTextureId != null,
                )
                if (region0.sculptTextureId != null) {
                    val sculptResp = httpGet("${server.baseUrl}/tex?texture_id=${region0.sculptTextureId}")
                    assertEquals("Sculpt texture should return HTTP 200 for $tierId", 200, sculptResp.first)
                    val decodedSculpt = J2kDecoder.decode(sculptResp.second)
                    assertTrue("Sculpt J2K should decode with positive dimensions", decodedSculpt.width > 0 && decodedSculpt.height > 0)
                }

                val loginResp = httpGet(server.loginUrl)
                assertEquals(200, loginResp.first)
                val udpPort = extractSimPort(String(loginResp.second, Charsets.UTF_8))

                val objects = ArrayList<SimObject>()
                val appearances = ArrayList<Incoming.AvatarAppearance>()
                var terseUpdatesReceived = 0
                DatagramSocket().use { clientSocket ->
                    clientSocket.soTimeout = 400
                    val serverAddr = InetAddress.getByName("127.0.0.1")
                    sendUdpPacket(
                        clientSocket,
                        serverAddr,
                        udpPort,
                        seq = 1,
                        msgId = Msg.CompleteAgentMovement,
                        body = app.linkpoint.core.net.WireWriter()
                            .uuid(server.agentId)
                            .uuid(server.sessionId)
                            .u32(server.circuitCode.toLong())
                            .toByteArray(),
                    )
                    val buf = ByteArray(4096)
                    val deadline = System.currentTimeMillis() + 3_000L
                    while (System.currentTimeMillis() < deadline) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            clientSocket.receive(dp)
                        } catch (_: SocketTimeoutException) {
                            val terseSatisfied = expected.terseUpdateIntervalMs == 0L || terseUpdatesReceived > 0
                            if (objects.isNotEmpty() && appearances.isNotEmpty() && terseSatisfied) break
                            continue
                        }
                        val pkt = PacketCodec.decode(buf, dp.length)
                        when (pkt.messageId) {
                            Msg.ObjectUpdate -> {
                                for (change in ObjectDecoder.decode(Msg.ObjectUpdate, pkt.body)) {
                                    if (change is ObjectChange.Full) {
                                        val _ = objects.add(change.obj)
                                    }
                                }
                            }

                            Msg.AvatarAppearance -> {
                                val parsed = Messages.parse(Msg.AvatarAppearance, pkt.body) as? Incoming.AvatarAppearance
                                if (parsed != null) {
                                    val _ = appearances.add(parsed)
                                }
                            }

                            Msg.ImprovedTerseObjectUpdate -> {
                                terseUpdatesReceived += 1
                            }
                        }
                    }
                }

                val avatars = objects.filter { it.pcode == PCode.AVATAR }
                val remoteAvatars = avatars.filter { it.fullId != server.agentId }
                val avatarLocalIds = avatars.mapTo(HashSet()) { it.localId }
                val worldPrims = objects.filter { it.pcode == PCode.PRIM && it.parentId !in avatarLocalIds }
                val rootWorldPrims = worldPrims.filter { it.parentId == 0L }
                val childWorldPrims = worldPrims.filter { it.parentId != 0L }
                val linksetParentIds = childWorldPrims.mapTo(HashSet()) { it.parentId }
                val meshPrims = worldPrims.filter { it.sculpt?.kind == SculptKind.MESH }
                val rootMeshPrims = rootWorldPrims.filter { it.sculpt?.kind == SculptKind.MESH }
                val sculptPrims = worldPrims.filter { it.sculpt?.kind == SculptKind.SCULPT }
                val animeshPrims = worldPrims.filter { it.isAnimesh }
                val particlePrims = worldPrims.filter { it.particles != null }

                assertEquals("totalPrimCount mismatch for $tierId", expected.totalPrimCount, worldPrims.size)
                assertEquals("rootPrimCount mismatch for $tierId", expected.rootPrimCount, rootWorldPrims.size)
                assertEquals("linksetCount mismatch for $tierId", expected.linksetCount, linksetParentIds.size)
                assertEquals("linksetChildPrimCount mismatch for $tierId", expected.linksetChildPrimCount, childWorldPrims.size)
                assertEquals("meshCount mismatch for $tierId", expected.meshCount, meshPrims.size)
                assertEquals("rootMeshCount mismatch for $tierId", expected.rootMeshCount, rootMeshPrims.size)
                assertEquals("sculptCount mismatch for $tierId", expected.sculptCount, sculptPrims.size)
                assertEquals("animeshCount mismatch for $tierId", expected.animeshCount, animeshPrims.size)
                assertEquals("particleEmitterCount mismatch for $tierId", expected.particleEmitterCount, particlePrims.size)
                assertEquals("remoteAvatarCount mismatch for $tierId", expected.remoteAvatarCount, remoteAvatars.size)
                assertEquals("Expected 1 local agent avatar for $tierId", 1, avatars.size - remoteAvatars.size)
                assertEquals(
                    "Expected AvatarAppearance for every avatar in $tierId",
                    expected.remoteAvatarCount + 1,
                    appearances.size,
                )

                val distinctPbrMaterials = worldPrims.flatMapTo(HashSet()) { it.materialIds }
                if (expected.usesPbrMaterials) {
                    assertEquals(
                        "Distinct emitted PBR materials mismatch for $tierId",
                        expected.pbrMaterialCount,
                        distinctPbrMaterials.size,
                    )
                } else {
                    assertTrue(
                        "Expected no PBR materials emitted for $tierId",
                        distinctPbrMaterials.isEmpty(),
                    )
                }

                if (expected.usesWearableBakedVisualParams) {
                    val wearables = BenchmarkWorkloadServer.buildBomWearables(
                        textures = region0.primTextureIds,
                        ownerId = server.agentId,
                        offset = 0,
                    )
                    assertEquals("BoM wearable layer count mismatch for $tierId", expected.bomWearableCount, wearables.size)
                    for (app in appearances) {
                        assertEquals(
                            "Expected standard 249-byte visualParams for BoM tier $tierId",
                            VisualParams.STANDARD_PARAM_COUNT,
                            app.visualParams.size,
                        )
                        assertTrue(
                            "Expected non-zero visualParams bytes for BoM tier $tierId",
                            app.visualParams.any { it.toInt() != 0 },
                        )
                    }
                } else {
                    for (app in appearances) {
                        assertEquals(
                            "Expected empty visualParams for non-BoM tier $tierId",
                            0,
                            app.visualParams.size,
                        )
                    }
                }
                if (expected.terseUpdateIntervalMs > 0L) {
                    assertTrue(
                        "Expected terseUpdatePacketsSent > 0 for $tierId (interval=${expected.terseUpdateIntervalMs}ms), " +
                            "got ${server.terseUpdatePacketsSent}",
                        server.terseUpdatePacketsSent > 0,
                    )
                    assertTrue(
                        "Expected ImprovedTerseObjectUpdate packets on wire for $tierId, got $terseUpdatesReceived",
                        terseUpdatesReceived > 0,
                    )
                } else {
                    assertEquals(
                        "Expected 0 terseUpdatePacketsSent for $tierId (interval=0ms)",
                        0,
                        server.terseUpdatePacketsSent,
                    )
                    assertEquals(
                        "Expected 0 ImprovedTerseObjectUpdate packets on wire for $tierId",
                        0,
                        terseUpdatesReceived,
                    )
                }
                assertEquals("Expected zero HTTP 404s for $tierId", 0, server.notFoundResponseCount)
            }
        }
    }

    @Test
    fun regionRezConvergenceTracks90And100PercentAndSceneRezMetricComputesLatencies() {
        BenchmarkWorkloadServer(workload = BenchmarkWorkload.HEAVY_COMBINED).start().use { server ->
            val region = server.regions.first()
            server.beginRegionRezWindow(region.index)

            for (texId in region.primTextureIds + region.terrainTextureIds + listOfNotNull(region.sculptTextureId)) {
                assertEquals(200, httpGet("${server.baseUrl}/tex?texture_id=$texId").first)
            }
            for (meshId in region.staticMeshAssetIds + region.riggedMeshAssetIds) {
                assertEquals(200, httpGet("${server.baseUrl}/mesh?mesh_id=$meshId").first)
            }
            for (matId in region.pbrMaterialIds) {
                assertEquals(200, httpGet("${server.baseUrl}/asset?material_id=$matId").first)
            }
            val legacyResp = httpPost(
                "${server.baseUrl}/materials",
                LegacyMaterialCodec.encodeRequest(region.legacyMaterialIds),
                "application/llsd+xml",
            )
            assertEquals(200, legacyResp.first)

            val snap = server.regionRezSnapshot(region.index)
            assertEquals(1.0, snap.convergenceFraction, 1e-6)
            assertNotNull("Expected 90% convergence timestamp", snap.rez90TimestampNanos)
            assertNotNull("Expected 100% convergence timestamp", snap.rez100TimestampNanos)
            assertTrue("Expected 1024px texture fetched on heavy-combined", server.hasFetchedTextureDimension(1024))

            val slices = listOf(
                ResilientFrameTimingMetric.TraceSlice("launching: app.linkpoint", 1_000_000_000L, 10_000_000L),
                ResilientFrameTimingMetric.TraceSlice("Linkpoint.First3DFrame", 1_250_000_000L, 0L),
                ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezConverged", 1_900_000_000L, 0L),
            )
            val rez = SceneRezMetric.computeRezResult(
                pkg = "app.linkpoint",
                slices = slices,
                traceStartTs = 900_000_000L,
                convergenceSnapshot = snap,
            )
            assertEquals(250.0, rez.timeToFirst3DFrameMs, 0.01)
            assertEquals(900.0, rez.sceneRez100Ms, 0.01)
            assertTrue("Expected 0 < sceneRez90Ms <= sceneRez100Ms", rez.sceneRez90Ms > 0.0 && rez.sceneRez90Ms <= rez.sceneRez100Ms)
            assertTrue(rez.usedFirst3DFrameSlice)
            assertTrue(rez.usedPerfettoConvergedSlice)
        }
    }

    @Test
    fun beginRegionRezWindowEmitsWindowStartTraceAndConvergenceEmitsConvergedTrace() {
        val emittedSections = mutableListOf<String>()
        BenchmarkWorkloadServer(
            workload = BenchmarkWorkload.TELEPORT_CHURN,
            traceSectionEmitter = { section ->
                val _ = emittedSections.add(section)
            },
        ).start().use { server ->
            val region = server.regions.first()
            server.beginRegionRezWindow(region.index)
            assertEquals(listOf(BenchmarkWorkloadServer.SECTION_SCENE_REZ_WINDOW_START), emittedSections)

            for (texId in region.primTextureIds + region.terrainTextureIds + listOfNotNull(region.sculptTextureId)) {
                assertEquals(200, httpGet("${server.baseUrl}/tex?texture_id=$texId").first)
            }
            for (meshId in region.staticMeshAssetIds + region.riggedMeshAssetIds) {
                assertEquals(200, httpGet("${server.baseUrl}/mesh?mesh_id=$meshId").first)
            }
            for (matId in region.pbrMaterialIds) {
                assertEquals(200, httpGet("${server.baseUrl}/asset?material_id=$matId").first)
            }
            val legacyResp = httpPost(
                "${server.baseUrl}/materials",
                LegacyMaterialCodec.encodeRequest(region.legacyMaterialIds),
                "application/llsd+xml",
            )
            assertEquals(200, legacyResp.first)

            assertEquals(
                listOf(
                    BenchmarkWorkloadServer.SECTION_SCENE_REZ_WINDOW_START,
                    BenchmarkWorkloadServer.SECTION_SCENE_REZ_CONVERGED,
                ),
                emittedSections,
            )
        }
    }

    @Test
    fun sceneRezMetricAnchorsTransitionToWindowStartAndExcludesPrewarmAndPreTransitionFrames() {
        val query = SceneRezMetric.buildSliceQuery("app.linkpoint")
        assertTrue(query.contains(BenchmarkWorkloadServer.SECTION_SCENE_REZ_WINDOW_START))
        assertTrue(query.contains("Linkpoint.RegionFirst3DFrame"))

        // Simulate a region-crossing trace:
        // - trace starts at 1000ms (during source region rendering + child circuit prewarm)
        // - source region frames render at 1050ms and 1150ms
        // - Linkpoint.SceneRezWindowStart fires at 1500ms (after prewarm completes)
        // - destination Linkpoint.RegionFirst3DFrame completes at 1620ms (120ms after window start)
        // - Linkpoint.SceneRezConverged fires at 2100ms (600ms after window start)
        val slices = listOf(
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.Frame", 1_050_000_000L, 12_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.Frame", 1_150_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezWindowStart", 1_500_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.Frame", 1_520_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.RegionFirst3DFrame", 1_620_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezConverged", 2_100_000_000L, 0L),
        )
        val snapshot = RegionRezConvergenceSnapshot(
            regionIndex = 1,
            expectedTotalAssets = 10,
            fetchedUniqueTextures = 5,
            expectedTextures = 5,
            fetchedUniqueMeshes = 3,
            expectedMeshes = 3,
            fetchedUniquePbrMaterials = 1,
            expectedPbrMaterials = 1,
            fetchedUniqueLegacyMaterials = 1,
            expectedLegacyMaterials = 1,
            windowStartNanos = 1_500_000_000L,
            rez90TimestampNanos = 1_950_000_000L,
            rez100TimestampNanos = 2_100_000_000L,
        )

        val result = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = slices,
            traceStartTs = 1_000_000_000L,
            convergenceSnapshot = snapshot,
        )

        assertEquals(120.0, result.timeToFirst3DFrameMs, 0.01)
        assertEquals(450.0, result.sceneRez90Ms, 0.01)
        assertEquals(600.0, result.sceneRez100Ms, 0.01)
        assertTrue(result.usedFirst3DFrameSlice)
        assertTrue(result.usedPerfettoConvergedSlice)
    }

    @Test
    fun sceneRezMetricRejectsTransitionWithoutPostWindowRegionFirst3DFrame() {
        val slices = listOf(
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.Frame", 1_050_000_000L, 12_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.RegionFirst3DFrame", 1_200_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezWindowStart", 1_500_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.Frame", 1_550_000_000L, 12_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezConverged", 2_000_000_000L, 0L),
        )
        val failure = runCatching {
            SceneRezMetric.computeRezResult(
                pkg = "app.linkpoint",
                slices = slices,
                traceStartTs = 1_000_000_000L,
                convergenceSnapshot = null,
            )
        }.exceptionOrNull()
        assertTrue(
            "Expected IllegalStateException when Linkpoint.RegionFirst3DFrame is missing after window start, got $failure",
            failure is IllegalStateException,
        )
    }

    @Test
    fun sceneRezMetricRejectsPartialConvergenceInsteadOfAliasingRez90AsRez100() {
        val slices = listOf(
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezWindowStart", 1_500_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.RegionFirst3DFrame", 1_650_000_000L, 0L),
        )
        val partialSnapshot = RegionRezConvergenceSnapshot(
            regionIndex = 1,
            expectedTotalAssets = 20,
            fetchedUniqueTextures = 10,
            expectedTextures = 10,
            fetchedUniqueMeshes = 7,
            expectedMeshes = 8,
            fetchedUniquePbrMaterials = 1,
            expectedPbrMaterials = 1,
            fetchedUniqueLegacyMaterials = 1,
            expectedLegacyMaterials = 1,
            windowStartNanos = 1_500_000_000L,
            rez90TimestampNanos = 2_100_000_000L,
            rez100TimestampNanos = null,
        )
        val failure = runCatching {
            SceneRezMetric.computeRezResult(
                pkg = "app.linkpoint",
                slices = slices,
                traceStartTs = 1_000_000_000L,
                convergenceSnapshot = partialSnapshot,
            )
        }.exceptionOrNull()
        assertTrue(
            "Expected IllegalStateException when 100% convergence is incomplete, got $failure",
            failure is IllegalStateException,
        )

        val warmResult = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = slices,
            traceStartTs = 1_000_000_000L,
            convergenceSnapshot = partialSnapshot,
            convergenceMode = SceneRezMetric.ConvergenceMode.WARM_CLIENT_SLICES,
        )
        assertEquals(150.0, warmResult.timeToFirst3DFrameMs, 0.01)
        assertEquals(600.0, warmResult.sceneRez90Ms, 0.01)
        assertEquals(600.0, warmResult.sceneRez100Ms, 0.01)
        assertTrue(warmResult.usedFirst3DFrameSlice)
        assertFalse(warmResult.usedPerfettoConvergedSlice)
        assertFalse(warmResult.usedClientAssetSlices)
    }

    @Test
    fun sceneRezMetricUsesSnapshotRez100DurationWhenConvergedSliceAbsent() {
        val slices = listOf(
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezWindowStart", 1_500_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.RegionFirst3DFrame", 1_650_000_000L, 0L),
        )
        val convergedSnapshot = RegionRezConvergenceSnapshot(
            regionIndex = 1,
            expectedTotalAssets = 10,
            fetchedUniqueTextures = 5,
            expectedTextures = 5,
            fetchedUniqueMeshes = 3,
            expectedMeshes = 3,
            fetchedUniquePbrMaterials = 1,
            expectedPbrMaterials = 1,
            fetchedUniqueLegacyMaterials = 1,
            expectedLegacyMaterials = 1,
            windowStartNanos = 1_500_000_000L,
            rez90TimestampNanos = 1_900_000_000L,
            rez100TimestampNanos = 2_250_000_000L,
        )
        val result = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = slices,
            traceStartTs = 1_000_000_000L,
            convergenceSnapshot = convergedSnapshot,
        )
        assertEquals(150.0, result.timeToFirst3DFrameMs, 0.01)
        assertEquals(400.0, result.sceneRez90Ms, 0.01)
        assertEquals(750.0, result.sceneRez100Ms, 0.01)
        assertTrue(result.usedFirst3DFrameSlice)
        assertFalse(result.usedPerfettoConvergedSlice)
        assertFalse(result.usedClientAssetSlices)
    }

    @Test
    fun sceneRezMetricWarmClientSlicesComputes90And100PercentAndExcludesPreStartSlices() {
        val query = SceneRezMetric.buildSliceQuery("app.linkpoint")
        assertTrue(query.contains("Linkpoint.TextureDecode"))
        assertTrue(query.contains("Linkpoint.MeshDecode"))
        assertTrue(query.contains("Linkpoint.GpuTextureUpload"))
        assertTrue(query.contains("Linkpoint.AssetDecode.%"))

        // startTs = 1000ms via launching slice; pre-start decode slice ends at 950ms and must be ignored.
        // 10 post-start client slices finish at +100ms, +120ms, ..., +280ms (out-of-order input).
        // 90% of 10 = 9th slice (+260ms); 100% = 10th slice (+280ms).
        val slices = listOf(
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 900_000_000L, 50_000_000L),
            ResilientFrameTimingMetric.TraceSlice("launching: app.linkpoint", 1_000_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.First3DFrame", 1_080_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.GpuTextureUpload", 1_270_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 1_090_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.MeshDecode", 1_110_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.AssetDecode.Material", 1_130_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 1_150_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.GpuTextureUpload", 1_170_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.MeshDecode", 1_190_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.AssetDecode.Sculpt map", 1_210_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 1_230_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.GpuTextureUpload", 1_250_000_000L, 10_000_000L),
        )

        val result = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = slices,
            traceStartTs = 900_000_000L,
            convergenceSnapshot = null,
            convergenceMode = SceneRezMetric.ConvergenceMode.WARM_CLIENT_SLICES,
            allowZeroClientAssetSlicesForVramResidency = false,
        )

        assertEquals(80.0, result.timeToFirst3DFrameMs, 0.01)
        assertEquals(260.0, result.sceneRez90Ms, 0.01)
        assertEquals(280.0, result.sceneRez100Ms, 0.01)
        assertTrue(result.usedFirst3DFrameSlice)
        assertFalse(result.usedPerfettoConvergedSlice)
        assertTrue(result.usedClientAssetSlices)
    }

    @Test
    fun sceneRezMetricWarmCombinesPartialHttpSnapshotWithClientAssetSlicesUsingMaxOf() {
        val slices = listOf(
            ResilientFrameTimingMetric.TraceSlice("launching: app.linkpoint", 1_000_000_000L, 5_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.First3DFrame", 1_100_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 1_180_000_000L, 20_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.GpuTextureUpload", 1_260_000_000L, 40_000_000L),
        )
        // Residual HTTP fetch finishes at +250ms (between client 90%/100% or after client slices).
        val partialHttpFasterThanClient100 = RegionRezConvergenceSnapshot(
            regionIndex = 0,
            expectedTotalAssets = 10,
            fetchedUniqueTextures = 2,
            expectedTextures = 5,
            fetchedUniqueMeshes = 0,
            expectedMeshes = 3,
            fetchedUniquePbrMaterials = 0,
            expectedPbrMaterials = 1,
            fetchedUniqueLegacyMaterials = 0,
            expectedLegacyMaterials = 1,
            windowStartNanos = 1_000_000_000L,
            rez90TimestampNanos = 1_250_000_000L,
            rez100TimestampNanos = null,
        )
        val combined1 = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = slices,
            traceStartTs = 1_000_000_000L,
            convergenceSnapshot = partialHttpFasterThanClient100,
            convergenceMode = SceneRezMetric.ConvergenceMode.WARM_CLIENT_SLICES,
        )
        assertEquals(100.0, combined1.timeToFirst3DFrameMs, 0.01)
        assertEquals(300.0, combined1.sceneRez90Ms, 0.01)
        assertEquals(300.0, combined1.sceneRez100Ms, 0.01)
        assertTrue(combined1.usedClientAssetSlices)

        // Residual HTTP fetch finishes later at +450ms: maxOf must preserve the 450ms tail.
        val partialHttpSlowerThanClient100 = partialHttpFasterThanClient100.copy(
            rez90TimestampNanos = 1_450_000_000L,
        )
        val combined2 = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = slices,
            traceStartTs = 1_000_000_000L,
            convergenceSnapshot = partialHttpSlowerThanClient100,
            convergenceMode = SceneRezMetric.ConvergenceMode.WARM_CLIENT_SLICES,
        )
        assertEquals(100.0, combined2.timeToFirst3DFrameMs, 0.01)
        assertEquals(450.0, combined2.sceneRez90Ms, 0.01)
        assertEquals(450.0, combined2.sceneRez100Ms, 0.01)
        assertTrue(combined2.usedClientAssetSlices)
    }

    @Test
    fun sceneRezMetricWarmRejectsMissingClientSlicesUnlessVramResidencyOptInEnabled() {
        val warmLoginSlices = listOf(
            ResilientFrameTimingMetric.TraceSlice("launching: app.linkpoint", 1_000_000_000L, 5_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.First3DFrame", 1_140_000_000L, 0L),
        )
        val loginFailure = runCatching {
            SceneRezMetric.computeRezResult(
                pkg = "app.linkpoint",
                slices = warmLoginSlices,
                traceStartTs = 1_000_000_000L,
                convergenceSnapshot = null,
                convergenceMode = SceneRezMetric.ConvergenceMode.WARM_CLIENT_SLICES,
                allowZeroClientAssetSlicesForVramResidency = false,
            )
        }.exceptionOrNull()
        assertTrue(
            "Expected IllegalStateException on warm login when server convergence and client asset slices are both absent, got $loginFailure",
            loginFailure is IllegalStateException,
        )

        val warmReturnSlices = listOf(
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezWindowStart", 2_000_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.RegionFirst3DFrame", 2_090_000_000L, 0L),
        )
        val vramResidentResult = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = warmReturnSlices,
            traceStartTs = 1_000_000_000L,
            convergenceSnapshot = null,
            convergenceMode = SceneRezMetric.ConvergenceMode.WARM_CLIENT_SLICES,
            allowZeroClientAssetSlicesForVramResidency = true,
        )
        assertEquals(90.0, vramResidentResult.timeToFirst3DFrameMs, 0.01)
        assertEquals(90.0, vramResidentResult.sceneRez90Ms, 0.01)
        assertEquals(90.0, vramResidentResult.sceneRez100Ms, 0.01)
        assertFalse(vramResidentResult.usedClientAssetSlices)
        assertFalse(vramResidentResult.usedPerfettoConvergedSlice)
    }

    @Test
    fun sceneRezMetricStrictServerFailsWithoutServerConvergenceEvenWhenClientSlicesExist() {
        val slices = listOf(
            ResilientFrameTimingMetric.TraceSlice("launching: app.linkpoint", 1_000_000_000L, 5_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.First3DFrame", 1_120_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 1_200_000_000L, 50_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.GpuTextureUpload", 1_300_000_000L, 40_000_000L),
        )
        val partialSnapshot = RegionRezConvergenceSnapshot(
            regionIndex = 0,
            expectedTotalAssets = 20,
            fetchedUniqueTextures = 10,
            expectedTextures = 10,
            fetchedUniqueMeshes = 7,
            expectedMeshes = 8,
            fetchedUniquePbrMaterials = 1,
            expectedPbrMaterials = 1,
            fetchedUniqueLegacyMaterials = 1,
            expectedLegacyMaterials = 1,
            windowStartNanos = 1_000_000_000L,
            rez90TimestampNanos = 1_250_000_000L,
            rez100TimestampNanos = null,
        )
        val failure = runCatching {
            SceneRezMetric.computeRezResult(
                pkg = "app.linkpoint",
                slices = slices,
                traceStartTs = 1_000_000_000L,
                convergenceSnapshot = partialSnapshot,
                convergenceMode = SceneRezMetric.ConvergenceMode.STRICT_SERVER,
            )
        }.exceptionOrNull()
        assertTrue(
            "Expected IllegalStateException in STRICT_SERVER mode when 100% server convergence is missing even if client slices exist, got $failure",
            failure is IllegalStateException,
        )
    }

    @Test
    fun sceneRezMetricStrictServerMergesClientDecodeSlicesAndFallsBackCleanlyWhenAbsent() {
        val convergedSnapshot = RegionRezConvergenceSnapshot(
            regionIndex = 0,
            expectedTotalAssets = 10,
            fetchedUniqueTextures = 5,
            expectedTextures = 5,
            fetchedUniqueMeshes = 3,
            expectedMeshes = 3,
            fetchedUniquePbrMaterials = 1,
            expectedPbrMaterials = 1,
            fetchedUniqueLegacyMaterials = 1,
            expectedLegacyMaterials = 1,
            windowStartNanos = 1_000_000_000L,
            rez90TimestampNanos = 1_400_000_000L,
            rez100TimestampNanos = 1_500_000_000L,
        )

        // Case 1: Client decode/upload slices extend past server 100% convergence (+500ms).
        // Pre-start slice ending at 950ms must be ignored.
        // 10 post-start client slices finish at +420ms, +440ms, ..., +600ms -> 90% = +580ms, 100% = +600ms.
        val slicesSlowerClient = listOf(
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 900_000_000L, 50_000_000L),
            ResilientFrameTimingMetric.TraceSlice("launching: app.linkpoint", 1_000_000_000L, 5_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.First3DFrame", 1_100_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezConverged", 1_500_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.GpuTextureUpload", 1_590_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 1_410_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.MeshDecode", 1_430_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.AssetDecode.Material", 1_450_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 1_470_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.GpuTextureUpload", 1_490_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.MeshDecode", 1_510_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.AssetDecode.Sculpt map", 1_530_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 1_550_000_000L, 10_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.GpuTextureUpload", 1_570_000_000L, 10_000_000L),
        )
        val mergedSlowerClient = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = slicesSlowerClient,
            traceStartTs = 900_000_000L,
            convergenceSnapshot = convergedSnapshot,
            convergenceMode = SceneRezMetric.ConvergenceMode.STRICT_SERVER,
        )
        assertEquals(100.0, mergedSlowerClient.timeToFirst3DFrameMs, 0.01)
        assertEquals(580.0, mergedSlowerClient.sceneRez90Ms, 0.01)
        assertEquals(600.0, mergedSlowerClient.sceneRez100Ms, 0.01)
        assertTrue(mergedSlowerClient.usedFirst3DFrameSlice)
        assertTrue(mergedSlowerClient.usedPerfettoConvergedSlice)
        assertTrue(mergedSlowerClient.usedClientAssetSlices)

        // Case 2: Client decode/upload slices finish earlier than server convergence (+350ms < +500ms).
        // maxOf preserves server timestamps while still flagging usedClientAssetSlices = true.
        val slicesFasterClient = listOf(
            ResilientFrameTimingMetric.TraceSlice("launching: app.linkpoint", 1_000_000_000L, 5_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.First3DFrame", 1_100_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 1_200_000_000L, 50_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.GpuTextureUpload", 1_300_000_000L, 50_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezConverged", 1_500_000_000L, 0L),
        )
        val mergedFasterClient = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = slicesFasterClient,
            traceStartTs = 1_000_000_000L,
            convergenceSnapshot = convergedSnapshot,
            convergenceMode = SceneRezMetric.ConvergenceMode.STRICT_SERVER,
        )
        assertEquals(100.0, mergedFasterClient.timeToFirst3DFrameMs, 0.01)
        assertEquals(400.0, mergedFasterClient.sceneRez90Ms, 0.01)
        assertEquals(500.0, mergedFasterClient.sceneRez100Ms, 0.01)
        assertTrue(mergedFasterClient.usedPerfettoConvergedSlice)
        assertTrue(mergedFasterClient.usedClientAssetSlices)

        // Case 3: No post-start client slices (only a pre-start decode slice exists).
        // Falls back cleanly to server timestamps with usedClientAssetSlices = false.
        val slicesNoPostStartClient = listOf(
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.TextureDecode", 900_000_000L, 50_000_000L),
            ResilientFrameTimingMetric.TraceSlice("launching: app.linkpoint", 1_000_000_000L, 5_000_000L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.First3DFrame", 1_100_000_000L, 0L),
            ResilientFrameTimingMetric.TraceSlice("Linkpoint.SceneRezConverged", 1_500_000_000L, 0L),
        )
        val serverFallback = SceneRezMetric.computeRezResult(
            pkg = "app.linkpoint",
            slices = slicesNoPostStartClient,
            traceStartTs = 900_000_000L,
            convergenceSnapshot = convergedSnapshot,
            convergenceMode = SceneRezMetric.ConvergenceMode.STRICT_SERVER,
        )
        assertEquals(100.0, serverFallback.timeToFirst3DFrameMs, 0.01)
        assertEquals(400.0, serverFallback.sceneRez90Ms, 0.01)
        assertEquals(500.0, serverFallback.sceneRez100Ms, 0.01)
        assertTrue(serverFallback.usedPerfettoConvergedSlice)
        assertFalse(serverFallback.usedClientAssetSlices)
    }

    @Test
    fun baselineProfileGeneratorCoversAllCanonicalWorkloadTiers() {
        val canonicalIds = CanonicalWorkloads.manifest.tiers.map { it.id }.toSet()
        val profiledIds = BaselineProfileGenerator.LOOPBACK_WORKLOADS.map { it.argValue }.toSet()
        assertEquals(
            "Expected BaselineProfileGenerator.LOOPBACK_WORKLOADS to cover all canonical workload tiers",
            canonicalIds,
            profiledIds,
        )
        assertTrue(BenchmarkWorkload.HEAVY_COMBINED in BaselineProfileGenerator.LOOPBACK_WORKLOADS)
        assertTrue(BenchmarkWorkload.REGION_CROSSING in BaselineProfileGenerator.LOOPBACK_WORKLOADS)
        assertTrue(
            "Expected bounded positive cold rez decode settle window",
            SceneRezBenchmark.COLD_REZ_DECODE_SETTLE_MS in 500L..5_000L,
        )
    }

    @Test
    fun sceneRezBenchmarkWarmRepeatFetchCeilingBoundsCacheMisses() {
        assertEquals(0, SceneRezBenchmark.maxWarmRepeatFetchCeiling(0))
        assertEquals(0, SceneRezBenchmark.maxWarmRepeatFetchCeiling(1))
        assertEquals(0, SceneRezBenchmark.maxWarmRepeatFetchCeiling(4))
        assertEquals(1, SceneRezBenchmark.maxWarmRepeatFetchCeiling(5))
        assertEquals(2, SceneRezBenchmark.maxWarmRepeatFetchCeiling(10))
        assertEquals(10, SceneRezBenchmark.maxWarmRepeatFetchCeiling(50))
    }

    private fun extractSimPort(loginXml: String): Int {
        val match = Regex("<name>sim_port</name><value><i4>(\\d+)</i4></value>").find(loginXml)
        assertNotNull("Expected sim_port in login XML", match)
        return match!!.groupValues[1].toInt()
    }

    private fun sendUdpPacket(
        socket: DatagramSocket,
        address: InetAddress,
        port: Int,
        seq: Int,
        msgId: Int,
        body: ByteArray,
    ) {
        val encoded = PacketCodec.encode(seq, 0, msgId, body)
        socket.send(DatagramPacket(encoded, encoded.size, address, port))
    }

    @Test
    fun explicitAssetNamespaceReusesIdenticalAssetUuidsAndWarmHelpersConfirmArrivalWithoutRepeatAssetFetches() {
        val sharedNamespace = UUID.fromString("11111111-2222-4333-8444-555555555555")
        BenchmarkWorkloadServer(
            workload = BenchmarkWorkload.DENSE_PBR,
            regionCountOverride = 2,
            assetNamespace = sharedNamespace,
        ).start().use { first ->
            BenchmarkWorkloadServer(
                workload = BenchmarkWorkload.DENSE_PBR,
                regionCountOverride = 2,
                assetNamespace = sharedNamespace,
            ).start().use { second ->
                assertEquals(sharedNamespace, first.assetNamespace)
                assertEquals(sharedNamespace, second.assetNamespace)
                assertEquals(first.regions.first().primTextureIds, second.regions.first().primTextureIds)
                assertEquals(first.regions.first().staticMeshAssetIds, second.regions.first().staticMeshAssetIds)
                assertEquals(first.regions.first().pbrMaterialIds, second.regions.first().pbrMaterialIds)
                assertEquals(first.regions.first().legacyMaterialIds, second.regions.first().legacyMaterialIds)

                // Warm login arrival succeeds via /seed + CompleteAgentMovement with zero HTTP asset fetches.
                assertEquals(200, httpGet("${second.baseUrl}/seed?region=0").first)
                val address = InetAddress.getByName("127.0.0.1")
                DatagramSocket().use { socket ->
                    val complete = Messages.completeAgentMovement(second.agentId, second.sessionId, second.circuitCode)
                    sendUdpPacket(socket, address, second.regionUdpPort(0), 1, complete.id, complete.body)
                    assertTrue(
                        "Expected warm login arrival without repeat texture/mesh fetches",
                        second.waitForWarmLoginArrival(expectedRegionIndex = 0, minSeedCount = 1, timeoutMs = 3_000L),
                    )
                    assertEquals(0, second.totalAssetFetchCount)

                    // Warm teleport transition confirms seed + teleport completion with zero repeat asset fetches.
                    val tpReq = Messages.teleportLocationRequest(
                        second.agentId,
                        second.sessionId,
                        second.regions[1].regionHandle,
                        128f,
                        128f,
                        25f,
                    )
                    sendUdpPacket(socket, address, second.regionUdpPort(0), 2, tpReq.id, tpReq.body)
                    assertEquals(200, httpGet("${second.baseUrl}/seed?region=1").first)
                    sendUdpPacket(socket, address, second.regionUdpPort(1), 3, complete.id, complete.body)
                    assertTrue(
                        "Expected warm teleport transition without repeat texture/mesh fetches",
                        second.waitForWarmRegionTransition(
                            expectedRegionIndex = 1,
                            minSeedCount = 2,
                            minCompletedTeleports = 1,
                            timeoutMs = 3_000L,
                        ),
                    )
                    assertEquals(0, second.textureFetchCountForRegion(1))
                    assertEquals(0, second.meshFetchCountForRegion(1))
                    assertEquals(0, second.assetFetchCountForRegion(1))
                    assertFalse(
                        "Cold waitForRegionTransition must still require texture and mesh fetches",
                        second.waitForRegionTransition(
                            expectedRegionIndex = 1,
                            minSeedCount = 2,
                            minCompletedTeleports = 1,
                            timeoutMs = 150L,
                        ),
                    )
                }
            }
        }
    }

    private fun httpGet(url: String): Pair<Int, ByteArray> {
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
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
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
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
