package app.linkpoint.core.sim

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.XmlRpc
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class LocalGridCollaboratorsTest {

    @Test
    fun importedAssetStoreRejectsBatchAtomicallyOnByteOrCountOverflow() {
        val store = LocalGridImportedAssetStore(maxBytes = 10L, maxCount = 2)
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val id3 = UUID.randomUUID()

        val initialBytes = byteArrayOf(1, 2, 3, 4)
        store.putBatchCopy(mapOf(id1 to IarArchiveAsset(id1, 0, "assets/$id1", initialBytes)))
        // Mutating caller array must not affect retained bytes.
        initialBytes[0] = 99
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), store.get(id1))
        assertEquals(4L, store.retainedBytes())
        assertEquals(1, store.size())

        // Exceeding byte budget rejects entire batch without inserting id2 (count stays within maxCount=2).
        try {
            store.putBatchCopy(
                mapOf(
                    id2 to IarArchiveAsset(id2, 0, "assets/$id2", ByteArray(7)),
                ),
            )
            fail("Expected IarLimitExceededException for byte capacity overflow")
        } catch (e: IarLimitExceededException) {
            assertEquals(IarLimitType.MAX_IMPORTED_ASSET_BYTES, e.limitType)
        }
        assertNull(store.get(id2))
        assertEquals(1, store.size())
        assertEquals(4L, store.retainedBytes())

        // Exceeding count budget rejects entire batch atomically.
        try {
            store.putBatchCopy(
                mapOf(
                    id2 to IarArchiveAsset(id2, 0, "assets/$id2", ByteArray(1)),
                    id3 to IarArchiveAsset(id3, 0, "assets/$id3", ByteArray(1)),
                ),
            )
            fail("Expected IarLimitExceededException for count capacity overflow")
        } catch (e: IarLimitExceededException) {
            assertEquals(IarLimitType.MAX_IMPORTED_ASSET_COUNT, e.limitType)
        }
        assertNull(store.get(id2))
        assertNull(store.get(id3))
        assertEquals(1, store.size())
    }

    @Test
    fun importedAssetStorePutWithinBudgetAdmitsFittingEntriesAndSkipsEmpty() {
        val store = LocalGridImportedAssetStore(maxBytes = 8L, maxCount = 2)
        val emptyId = UUID.randomUUID()
        val smallId = UUID.randomUUID()
        val tooBigId = UUID.randomUUID()
        val secondId = UUID.randomUUID()

        val committed = store.putWithinBudget(
            linkedMapOf(
                emptyId to ByteArray(0),
                smallId to byteArrayOf(10, 20, 30, 40),
                tooBigId to ByteArray(6),
                secondId to byteArrayOf(50, 60, 70, 80),
            ),
        )
        assertEquals(setOf(smallId, secondId), committed)
        assertEquals(2, store.size())
        assertEquals(8L, store.retainedBytes())
        assertArrayEquals(byteArrayOf(10, 20, 30, 40), store.get(smallId))
        assertNull(store.get(emptyId))
        assertNull(store.get(tooBigId))
    }

    private class FakeHttpState(
        override val advertisedHost: String = "127.0.0.1",
        var tlsEnabled: Boolean = false,
        override val inviteCode: String? = null,
        var nowMs: Long = 10_000L,
    ) : LocalGridHttpStateBridge {
        override val endpoint: LocalGridServer.Endpoint
            get() = LocalGridServer.Endpoint(
                host = advertisedHost,
                httpPort = 19000,
                udpPort = 19001,
                tlsEnabled = tlsEnabled,
            )
        override val maxHttpBodyBytes: Int = LocalGridServer.DEFAULT_MAX_BODY_BYTES
        override val clock: () -> Long = { nowMs }
        override val libraryInventory = AccountInventory(
            LocalGridServer.LIBRARY_OWNER_ID,
            LocalGridServer.LIBRARY_ROOT_ID,
            isLibrary = true,
        )
        override val importedAssets = LocalGridImportedAssetStore(1024 * 1024L, 64)
        override val capabilityOwners = ConcurrentHashMap<String, LocalGridCapabilityOwner>()
        override val loginFailures = ConcurrentHashMap<String, LocalGridAuthFailureBucket>()
        override val peerByCircuit = ConcurrentHashMap<Int, LocalGridPeer>()
        override val peerByAgent = ConcurrentHashMap<UUID, LocalGridPeer>()
        private val accounts = ConcurrentHashMap<String, LocalGridAccount>()

        override fun account(first: String, last: String): LocalGridAccount {
            val key = "${first.lowercase()} ${last.lowercase()}"
            return accounts.computeIfAbsent(key) {
                LocalGridAccount(UUID.randomUUID(), first, last, UUID.randomUUID())
            }
        }

        override fun persistAccounts() = Unit
        override fun updatePhysicsSchedule() = Unit
        override fun getOrGenerateMapTilePng(): ByteArray = byteArrayOf(1, 2, 3, 4)
    }

    @Test
    fun httpRouterPreservesHttpAndHttpsSchemesInGridInfoAndSeedCapabilities() {
        val state = FakeHttpState(advertisedHost = "127.0.0.1", tlsEnabled = false)
        val router = LocalGridHttpRouter(state)
        val loopback = InetAddress.getByName("127.0.0.1")
        val account = state.account("Test", "Resident")
        state.capabilityOwners["tok123"] = LocalGridCapabilityOwner(account, loopback.hostAddress ?: "127.0.0.1")

        val httpInfo = router.route(LocalGridHttpRequest("GET", "/get_grid_info", body = ByteArray(0)), loopback)
        assertEquals(200, httpInfo.status)
        assertTrue(String(httpInfo.body, Charsets.UTF_8).contains("<login>http://127.0.0.1:19000/login</login>"))

        val httpSeed = router.route(LocalGridHttpRequest("POST", "/seed/tok123", body = ByteArray(0)), loopback)
        assertEquals(200, httpSeed.status)
        val httpCaps = Llsd.parseXml(httpSeed.body) as? Map<*, *>
        assertNotNull(httpCaps)
        assertEquals("http://127.0.0.1:19000/eq/tok123", httpCaps?.get("EventQueueGet"))
        assertEquals("http://127.0.0.1:19000/asset/tok123", httpCaps?.get("ViewerAsset"))

        // Switch to TLS and verify https scheme is emitted verbatim.
        state.tlsEnabled = true
        val httpsInfo = router.route(LocalGridHttpRequest("GET", "/get_grid_info", body = ByteArray(0)), loopback)
        assertTrue(String(httpsInfo.body, Charsets.UTF_8).contains("<login>https://127.0.0.1:19000/login</login>"))

        val httpsSeed = router.route(LocalGridHttpRequest("POST", "/seed/tok123", body = ByteArray(0)), loopback)
        val httpsCaps = Llsd.parseXml(httpsSeed.body) as? Map<*, *>
        assertEquals("https://127.0.0.1:19000/eq/tok123", httpsCaps?.get("EventQueueGet"))
        assertEquals("https://127.0.0.1:19000/asset/tok123", httpsCaps?.get("ViewerAsset"))

        // Different client IP is rejected with 403.
        val otherIp = InetAddress.getByName("127.0.0.2")
        val forbidden = router.route(LocalGridHttpRequest("POST", "/seed/tok123", body = ByteArray(0)), otherIp)
        assertEquals(403, forbidden.status)
    }

    @Test
    fun httpRouterEnforcesInviteCodeLockoutAndServesAssetByteRanges() {
        val state = FakeHttpState(inviteCode = "secret-invite", nowMs = 1_000L)
        val router = LocalGridHttpRouter(state)
        val loopback = InetAddress.getByName("127.0.0.1")

        val badLoginXml = XmlRpc.methodCall(
            "login_to_simulator",
            mapOf("first" to "Test", "last" to "User", "passwd" to LoginClient.hashPassword("wrong")),
        ).toByteArray(Charsets.UTF_8)

        repeat(LocalGridServer.MAX_LOGIN_FAILURES) {
            val resp = router.route(LocalGridHttpRequest("POST", "/login", body = badLoginXml), loopback)
            assertEquals(200, resp.status)
        }
        val locked = router.route(LocalGridHttpRequest("POST", "/login", body = badLoginXml), loopback)
        assertEquals(429, locked.status)
        assertNotNull(locked.extraHeaders["Retry-After"])

        // Advance past cooldown and succeed with valid invite code.
        state.nowMs += LocalGridServer.LOGIN_LOCKOUT_MS + 1L
        val goodLoginXml = XmlRpc.methodCall(
            "login_to_simulator",
            mapOf("first" to "Test", "last" to "User", "passwd" to LoginClient.hashPassword("secret-invite")),
        ).toByteArray(Charsets.UTF_8)
        val okLogin = router.route(LocalGridHttpRequest("POST", "/login", body = goodLoginXml), loopback)
        assertEquals(200, okLogin.status)
        assertTrue(String(okLogin.body, Charsets.UTF_8).contains("true"))

        // Asset serving with byte range.
        val token = state.capabilityOwners.keys.single()
        val assetId = UUID.randomUUID()
        val payload = byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9)
        val _ = state.importedAssets.putWithinBudget(mapOf(assetId to payload))

        val partial = router.route(
            LocalGridHttpRequest(
                method = "GET",
                path = "/asset/$token",
                query = "texture_id=$assetId",
                headers = mapOf("range" to "bytes=2-5"),
                body = ByteArray(0),
            ),
            loopback,
        )
        assertEquals(206, partial.status)
        assertEquals("bytes", partial.extraHeaders["Accept-Ranges"])
        assertEquals("bytes 2-5/10", partial.extraHeaders["Content-Range"])
        assertArrayEquals(byteArrayOf(2, 3, 4, 5), partial.body)

        val badRange = router.route(
            LocalGridHttpRequest(
                method = "GET",
                path = "/asset/$token",
                query = "texture_id=$assetId",
                headers = mapOf("range" to "bytes=50-60"),
                body = ByteArray(0),
            ),
            loopback,
        )
        assertEquals(416, badRange.status)
    }
}
