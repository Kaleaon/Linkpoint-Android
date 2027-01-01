package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RemoteParcelRequestProtocolTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun loginResult(sim: FakeSim, seedCap: String = ""): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 101,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCap,
        firstName = "Test",
        lastName = "Resident",
        regionX = 1000 * 256,
        regionY = 1000 * 256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun capsWantedIncludesRemoteParcelRequestAndResolvedLandmarkPersistsRegionId() {
        assertTrue("Caps.WANTED must include RemoteParcelRequest", "RemoteParcelRequest" in Caps.WANTED)
        val regionId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val resolved = ResolvedLandmark(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Caledon Oxbridge",
            description = "Main plaza",
            isFavorite = true,
            regionHandle = MapTiles.regionHandle(1000, 1001),
            regionName = "Caledon Oxbridge",
            gridX = 1000,
            gridY = 1001,
            localX = 128f,
            localY = 128f,
            localZ = 26f,
            status = ResolvedLandmark.Status.RESOLVED,
            regionId = regionId,
        )
        assertEquals(regionId, resolved.regionId)
    }

    @Test
    fun resolveRemoteParcelIdPostsLocationRegionIdAndRegionHandleToHttpCapVerbatim() = runBlocking {
        val expectedParcelId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val regionId = UUID.fromString("66666666-7777-4888-8999-aaaaaaaaaaaa")
        val regionHandle = MapTiles.regionHandle(1000, 1001)
        val seedCapUrl = "http://127.0.0.1:9198/cap/seed"
        val remoteParcelCapUrl = "http://127.0.0.1:9198/cap/RemoteParcelRequest"
        val fakeHttp = FakeHttp { url, _ ->
            when (url) {
                seedCapUrl -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("RemoteParcelRequest" to remoteParcelCapUrl)).toByteArray(Charsets.UTF_8),
                )

                remoteParcelCapUrl -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("parcel_id" to expectedParcelId)).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sc = liveIoTestScope()
            val session = createTestViewerSession(fakeHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(loginResult(sim, seedCap = seedCapUrl))
                val _ = session.capabilities.awaitStateValue(what = "RemoteParcelRequest capability") { caps ->
                    if ("RemoteParcelRequest" in caps) caps else null
                }

                val resolvedId = session.resolveRemoteParcelId(
                    localX = 128.5f,
                    localY = 64.25f,
                    localZ = 26f,
                    regionId = regionId,
                    regionHandle = regionHandle,
                )
                assertEquals(expectedParcelId, resolvedId)

                val remotePost = fakeHttp.requests.firstOrNull { it.first == remoteParcelCapUrl }
                assertNotNull("RemoteParcelRequest must be posted to opaque http:// cap URL verbatim", remotePost)
                val parsedBody = Llsd.parseXml(remotePost!!.second.toByteArray(Charsets.UTF_8)).asLlsdMap()
                assertNotNull(parsedBody)
                val location = parsedBody!!["location"].asLlsdList()
                assertNotNull(location)
                assertEquals(3, location!!.size)
                assertEquals(128.5, (location[0] as Number).toDouble(), 1e-4)
                assertEquals(64.25, (location[1] as Number).toDouble(), 1e-4)
                assertEquals(26.0, (location[2] as Number).toDouble(), 1e-4)
                assertEquals(regionId, parsedBody["region_id"])
                val expectedHandleBytes = ByteArray(8) { i ->
                    ((regionHandle ushr (56 - i * 8)) and 0xFFL).toByte()
                }
                assertArrayEquals(expectedHandleBytes, parsedBody["region_handle"] as? ByteArray)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun resolveRemoteParcelIdReturnsNullWhenCapMissingOrErrorOrZeroParcelId() = runBlocking {
        val seedCapUrl = "http://127.0.0.1:9197/cap/seed"
        val remoteParcelCapUrl = "http://127.0.0.1:9197/cap/RemoteParcelRequest"
        var responseToReturn = HttpResponse(500, ByteArray(0))

        val fakeHttp = FakeHttp { url, _ ->
            when (url) {
                seedCapUrl -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("RemoteParcelRequest" to remoteParcelCapUrl)).toByteArray(Charsets.UTF_8),
                )

                remoteParcelCapUrl -> responseToReturn

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val sc = liveIoTestScope()
            val session = createTestViewerSession(fakeHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                // Before connect (no capability): returns null without throwing.
                assertNull(
                    session.resolveRemoteParcelId(
                        localX = 128f,
                        localY = 128f,
                        localZ = 25f,
                        regionId = UUID.randomUUID(),
                    ),
                )

                session.connect(loginResult(sim, seedCap = seedCapUrl))
                val _ = session.capabilities.awaitStateValue(what = "RemoteParcelRequest capability") { caps ->
                    if ("RemoteParcelRequest" in caps) caps else null
                }

                // Missing both regionId and regionHandle -> returns null.
                assertNull(
                    session.resolveRemoteParcelId(
                        localX = 128f,
                        localY = 128f,
                        localZ = 25f,
                        regionId = Messages.NULL_UUID,
                        regionHandle = 0L,
                    ),
                )

                // HTTP 500 -> returns null.
                assertNull(
                    session.resolveRemoteParcelId(
                        localX = 128f,
                        localY = 128f,
                        localZ = 25f,
                        regionHandle = MapTiles.regionHandle(1000, 1000),
                    ),
                )

                // Zero UUID parcel_id -> returns null.
                responseToReturn = HttpResponse(
                    200,
                    Llsd.toXml(mapOf("parcel_id" to Messages.NULL_UUID)).toByteArray(Charsets.UTF_8),
                )
                assertNull(
                    session.resolveRemoteParcelId(
                        localX = 128f,
                        localY = 128f,
                        localZ = 25f,
                        regionHandle = MapTiles.regionHandle(1000, 1000),
                    ),
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }
}
