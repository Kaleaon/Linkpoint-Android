package app.linkpoint.core

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialCodec
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.LegacyMaterialPutEntry
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.Inflater

class LegacyMaterialPutWriterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val normId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val specId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

    @Suppress("UNCHECKED_CAST")
    private fun decodePutEntries(xmlBytes: ByteArray): List<Map<String, Any?>> {
        val outer = Llsd.parseXml(xmlBytes) as Map<String, Any?>
        val zipped = outer["Zipped"] as ByteArray
        val inflater = Inflater()
        val out = ByteArrayOutputStream()
        try {
            inflater.setInput(zipped)
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        } finally {
            inflater.end()
        }
        val inner = LlsdBinary.parse(out.toByteArray()).value as Map<String, Any?>
        return inner["FullMaterialsPerFace"] as List<Map<String, Any?>>
    }

    @Test
    fun encodePutRequestEncodesFixedPointUvsSpecColorAndClearEntry() {
        val material = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = normId,
            normTransform = TextureTransform(
                offsetU = 0.25f,
                offsetV = -0.5f,
                scaleU = 2.5f,
                scaleV = 3.0f,
                rotation = 0.7854f,
            ),
            specMap = specId,
            specTransform = TextureTransform(
                offsetU = -0.125f,
                offsetV = 0.75f,
                scaleU = 4.0f,
                scaleV = 1.5f,
                rotation = -0.5f,
            ),
            specColorR = 1.0f,
            specColorG = 0.5f,
            specColorB = 0.0f,
            specColorA = 1.0f,
            specExp = 180,
            envIntensity = 96,
        )
        val payload = LegacyMaterialCodec.encodePutRequest(
            listOf(
                LegacyMaterialPutEntry(localId = 1001L, face = 2, material = material),
                LegacyMaterialPutEntry(localId = 1001L, face = 3, material = null),
            ),
        )
        val entries = decodePutEntries(payload)
        assertEquals(2, entries.size)

        val setEntry = entries[0]
        assertEquals(1001, (setEntry["ID"] as Number).toInt())
        assertEquals(2, (setEntry["Face"] as Number).toInt())
        @Suppress("UNCHECKED_CAST")
        val matMap = setEntry["Material"] as Map<String, Any?>
        assertEquals(LegacyAlphaMode.MASK.wireValue, (matMap["DiffuseAlphaMode"] as Number).toInt())
        assertEquals(128, (matMap["AlphaMaskCutoff"] as Number).toInt())
        assertEquals(normId, matMap["NormMap"])
        assertEquals(2500, (matMap["NormOffsetX"] as Number).toInt())
        assertEquals(-5000, (matMap["NormOffsetY"] as Number).toInt())
        assertEquals(25000, (matMap["NormRepeatX"] as Number).toInt())
        assertEquals(30000, (matMap["NormRepeatY"] as Number).toInt())
        assertEquals(7854, (matMap["NormRotation"] as Number).toInt())
        assertEquals(specId, matMap["SpecMap"])
        assertEquals(-1250, (matMap["SpecOffsetX"] as Number).toInt())
        assertEquals(7500, (matMap["SpecOffsetY"] as Number).toInt())
        assertEquals(40000, (matMap["SpecRepeatX"] as Number).toInt())
        assertEquals(15000, (matMap["SpecRepeatY"] as Number).toInt())
        assertEquals(-5000, (matMap["SpecRotation"] as Number).toInt())
        @Suppress("UNCHECKED_CAST")
        val specColor = matMap["SpecColor"] as List<Number>
        assertEquals(listOf(255, 128, 0, 255), specColor.map { it.toInt() })
        assertEquals(180, (matMap["SpecExp"] as Number).toInt())
        assertEquals(96, (matMap["EnvIntensity"] as Number).toInt())

        // Clearing a face omits the Material key so the simulator removes the legacy material.
        val clearEntry = entries[1]
        assertEquals(1001, (clearEntry["ID"] as Number).toInt())
        assertEquals(3, (clearEntry["Face"] as Number).toInt())
        assertFalse(clearEntry.containsKey("Material"))
    }

    @Test
    fun commitLegacyFaceMaterialsSendsHttpPutPreservingHttpAndHttpsCapUrlsAndGuardsSyntheticAndConcurrency() = runBlocking {
        // Verify both https:// (SL) and http:// (OpenSim) capability URLs are preserved verbatim.
        for (capUrl in listOf("https://sim.test/cap/render-materials", "http://opensim.test:9000/CAPS/rm/")) {
            val sim = FakeSim()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val putRequests = ArrayList<Pair<String, ByteArray>>()
            val gateStarted = CompletableDeferred<Unit>()
            val gateRelease = CompletableDeferred<Unit>()
            var blockNextPut = false

            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "https://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("RenderMaterials" to capUrl)).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }

                override suspend fun put(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    putRequests += url to body
                    if (blockNextPut) {
                        blockNextPut = false
                        val _ = gateStarted.complete(Unit)
                        gateRelease.await()
                    }
                    return HttpResponse(200, Llsd.toXml(mapOf("Zipped" to ByteArray(0))).toByteArray())
                }
            }

            val session = createTestViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val fetcher = LegacyMaterialFetcher(
                http = http,
                scope = scope,
                capability = { session.capabilities.value["RenderMaterials"] },
            )
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 77,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://sim.test/seed",
                    firstName = "Legacy",
                    lastName = "Tester",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    inventorySkeleton = emptyList(),
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                val _ = session.capabilities.awaitState(what = "RenderMaterials") {
                    "RenderMaterials" in it
                }
                assertEquals(capUrl, session.capabilities.value["RenderMaterials"])

                // Synthetic local texture UUID in normal or specular map must be rejected before HTTP PUT.
                val syntheticUuid = LocalTextureRegistry.generateSyntheticUuid(1L, 1_700_000_000_000L)
                val syntheticMat = LegacyMaterial(normMap = syntheticUuid)
                assertFalse(
                    session.commitLegacyFaceMaterials(
                        localId = 5001L,
                        faceIndices = listOf(0, 1),
                        material = syntheticMat,
                        legacyMaterialFetcher = fetcher,
                    ),
                )
                assertTrue(putRequests.isEmpty())

                // Valid material commits over HTTP PUT using the exact verbatim capability URL.
                val validMat = LegacyMaterial(
                    diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
                    normMap = normId,
                    specMap = specId,
                    specExp = 140,
                    envIntensity = 64,
                )
                assertTrue(
                    session.commitLegacyFaceMaterials(
                        localId = 5001L,
                        faceIndices = listOf(0, 2),
                        material = validMat,
                        legacyMaterialFetcher = fetcher,
                    ),
                )
                assertEquals(1, putRequests.size)
                assertEquals(capUrl, putRequests[0].first)
                val decoded = decodePutEntries(putRequests[0].second)
                assertEquals(listOf(0, 2), decoded.map { (it["Face"] as Number).toInt() })

                // Concurrent overlapping commit must be rejected cleanly while the first PUT is in flight.
                blockNextPut = true
                val firstJob = async {
                    session.commitLegacyFaceMaterials(
                        localId = 5001L,
                        faceIndices = listOf(1),
                        material = validMat,
                        legacyMaterialFetcher = fetcher,
                    )
                }
                gateStarted.await()
                assertFalse(
                    session.commitLegacyFaceMaterials(
                        localId = 5001L,
                        faceIndices = listOf(3),
                        material = validMat,
                        legacyMaterialFetcher = fetcher,
                    ),
                )
                val _ = gateRelease.complete(Unit)
                assertTrue(firstJob.await())
                assertEquals(2, putRequests.size)

                // Clearing a face sends an entry with no Material key.
                assertTrue(
                    session.commitLegacyFaceMaterials(
                        localId = 5001L,
                        faceIndices = listOf(0),
                        material = null,
                        legacyMaterialFetcher = fetcher,
                    ),
                )
                val clearDecoded = decodePutEntries(putRequests[2].second)
                assertEquals(1, clearDecoded.size)
                assertEquals(0, (clearDecoded[0]["Face"] as Number).toInt())
                assertFalse(clearDecoded[0].containsKey("Material"))
            } finally {
                scope.cancel()
                sim.close()
            }
        }
    }

    @Test
    fun commitLegacyFaceMaterialsBatchEncodesMultiPrimPutPreservesCapUrlsAndGuardsSyntheticAndConcurrency() = runBlocking {
        for (capUrl in listOf("https://sim.test/cap/render-materials", "http://opensim.test:9000/CAPS/rm/")) {
            val sim = FakeSim()
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val putRequests = ArrayList<Pair<String, ByteArray>>()
            val gateStarted = CompletableDeferred<Unit>()
            val gateRelease = CompletableDeferred<Unit>()
            var blockNextPut = false

            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "https://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("RenderMaterials" to capUrl)).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }

                override suspend fun put(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    putRequests += url to body
                    if (blockNextPut) {
                        blockNextPut = false
                        val _ = gateStarted.complete(Unit)
                        gateRelease.await()
                    }
                    return HttpResponse(200, Llsd.toXml(mapOf("Zipped" to ByteArray(0))).toByteArray())
                }
            }

            val session = createTestViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val fetcher = LegacyMaterialFetcher(
                http = http,
                scope = scope,
                capability = { session.capabilities.value["RenderMaterials"] },
            )
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 78,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://sim.test/seed",
                    firstName = "Batch",
                    lastName = "Tester",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    inventorySkeleton = emptyList(),
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                val _ = session.capabilities.awaitState(what = "RenderMaterials") {
                    "RenderMaterials" in it
                }
                assertEquals(capUrl, session.capabilities.value["RenderMaterials"])

                val validMatA = LegacyMaterial(
                    diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
                    normMap = normId,
                    specMap = specId,
                    specExp = 140,
                    envIntensity = 64,
                )
                val validMatB = LegacyMaterial(
                    diffuseAlphaMode = LegacyAlphaMode.MASK,
                    alphaMaskCutoff = 110,
                    normMap = specId,
                    specExp = 90,
                    envIntensity = 32,
                )

                // A batch containing any synthetic local texture UUID must be rejected before HTTP PUT.
                val syntheticUuid = LocalTextureRegistry.generateSyntheticUuid(2L, 1_700_000_000_000L)
                val syntheticMat = LegacyMaterial(specMap = syntheticUuid)
                assertFalse(
                    session.commitLegacyFaceMaterialsBatch(
                        entries = listOf(
                            LegacyMaterialPutEntry(localId = 5001L, face = 0, material = validMatA),
                            LegacyMaterialPutEntry(localId = 5002L, face = 1, material = syntheticMat),
                        ),
                        legacyMaterialFetcher = fetcher,
                    ),
                )
                assertTrue(putRequests.isEmpty())

                // Multi-prim batch encodes all localId/face entries into a single FullMaterialsPerFace PUT.
                assertTrue(
                    session.commitLegacyFaceMaterialsBatch(
                        entries = listOf(
                            LegacyMaterialPutEntry(localId = 5001L, face = 0, material = validMatA),
                            LegacyMaterialPutEntry(localId = 5001L, face = 2, material = validMatA),
                            LegacyMaterialPutEntry(localId = 5002L, face = 1, material = validMatB),
                            LegacyMaterialPutEntry(localId = 5003L, face = 0, material = null),
                        ),
                        legacyMaterialFetcher = fetcher,
                    ),
                )
                assertEquals(1, putRequests.size)
                assertEquals(capUrl, putRequests[0].first)
                val decoded = decodePutEntries(putRequests[0].second)
                assertEquals(4, decoded.size)
                assertEquals(
                    listOf(5001 to 0, 5001 to 2, 5002 to 1, 5003 to 0),
                    decoded.map { (it["ID"] as Number).toInt() to (it["Face"] as Number).toInt() },
                )
                assertTrue(decoded[0].containsKey("Material"))
                assertTrue(decoded[1].containsKey("Material"))
                assertTrue(decoded[2].containsKey("Material"))
                assertFalse(decoded[3].containsKey("Material"))

                // Concurrent overlapping batch commit must be rejected while first PUT is in flight.
                blockNextPut = true
                val firstJob = async {
                    session.commitLegacyFaceMaterialsBatch(
                        entries = listOf(LegacyMaterialPutEntry(localId = 5001L, face = 1, material = validMatA)),
                        legacyMaterialFetcher = fetcher,
                    )
                }
                gateStarted.await()
                assertFalse(
                    session.commitLegacyFaceMaterialsBatch(
                        entries = listOf(LegacyMaterialPutEntry(localId = 5002L, face = 2, material = validMatB)),
                        legacyMaterialFetcher = fetcher,
                    ),
                )
                val _ = gateRelease.complete(Unit)
                assertTrue(firstJob.await())
                assertEquals(2, putRequests.size)
            } finally {
                scope.cancel()
                sim.close()
            }
        }
    }

    @Test
    fun commitLegacyFaceMaterialsBatchSkipsStaleInvalidateAndPutWhenCacheClearsMidRequest() = runBlocking {
        val sim = FakeSim()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val capUrl = "https://sim.test/cap/render-materials"
        val prevMatId = UUID.fromString("66000000-0000-0000-0000-000000000001")
        val returnedMatId = UUID.fromString("66000000-0000-0000-0000-000000000002")
        val newGridPrevMat = LegacyMaterial(LegacyAlphaMode.BLEND, 210)
        val newGridReturnedMat = LegacyMaterial(LegacyAlphaMode.EMISSIVE, 255)
        val oldGridUpdatedMat = LegacyMaterial(LegacyAlphaMode.MASK, 88)
        val putStarted = CompletableDeferred<Unit>()
        val releasePut = CompletableDeferred<Unit>()

        val responseEntries = listOf(
            mapOf(
                "ID" to LegacyMaterialCodec.uuidToBytes(returnedMatId),
                "Material" to mapOf(
                    "DiffuseAlphaMode" to oldGridUpdatedMat.diffuseAlphaMode.wireValue,
                    "AlphaMaskCutoff" to oldGridUpdatedMat.alphaMaskCutoff,
                ),
            ),
        )
        val responseBody = Llsd.toXml(
            mapOf("Zipped" to LegacyMaterialCodec.zlibCompress(LlsdBinary.encode(responseEntries))),
        ).toByteArray(Charsets.UTF_8)

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("RenderMaterials" to capUrl)).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun put(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = putStarted.complete(Unit)
                releasePut.await()
                return HttpResponse(200, responseBody)
            }
        }

        val session = createTestViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val fetcher = LegacyMaterialFetcher(
            http = http,
            scope = scope,
            capability = { session.capabilities.value["RenderMaterials"] },
        )
        try {
            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 79,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://sim.test/seed",
                firstName = "Legacy",
                lastName = "Race",
                regionX = 256000,
                regionY = 256256,
                message = "",
                buddies = emptyList(),
                inventoryRootId = null,
                inventorySkeleton = emptyList(),
                mfaHash = null,
                raw = emptyMap(),
            )
            session.connect(login)
            val _ = session.capabilities.awaitState(what = "RenderMaterials") {
                "RenderMaterials" in it
            }

            // Seed a prim face with prevMatId so commitLegacyFaceMaterialsBatch records it for invalidation.
            val faceWithPrevMat = FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                materialId = prevMatId,
            )
            session.scene.putForTest(
                SimObject(
                    localId = 6001L,
                    fullId = UUID.fromString("66000000-0000-0000-0000-000000006001"),
                    pcode = PCode.PRIM,
                    textures = TextureEntry(faceWithPrevMat, emptyMap()),
                ),
            )
            fetcher.put(prevMatId, LegacyMaterial(LegacyAlphaMode.NONE, 0))

            val commitJob = async {
                session.commitLegacyFaceMaterialsBatch(
                    entries = listOf(LegacyMaterialPutEntry(localId = 6001L, face = 0, material = oldGridUpdatedMat)),
                    legacyMaterialFetcher = fetcher,
                )
            }
            withTimeout(5_000L) { putStarted.await() }

            // Simulate a grid switch / clear() while the HTTP PUT is in flight, then populate new-grid entries.
            fetcher.clear()
            fetcher.put(prevMatId, newGridPrevMat)
            val versionBeforeRelease = fetcher.completionVersion

            val _ = releasePut.complete(Unit)
            assertTrue("HTTP 200 commit still reports success", withTimeout(5_000L) { commitJob.await() })

            assertEquals(
                "Stale PUT must not invalidate new-grid entry for prevMatId",
                newGridPrevMat,
                fetcher.peek(prevMatId),
            )
            assertNull(
                "Stale PUT must not insert old-grid response material into cleared cache",
                fetcher.peek(returnedMatId),
            )
            assertEquals(
                "Stale PUT must not spuriously bump completionVersion on the new grid",
                versionBeforeRelease,
                fetcher.completionVersion,
            )

            // Also confirm a subsequent clear + new-grid entry at returnedMatId is never overwritten.
            fetcher.put(returnedMatId, newGridReturnedMat)
            assertEquals(newGridReturnedMat, fetcher.peek(returnedMatId))
        } finally {
            scope.cancel()
            sim.close()
        }
    }
}
