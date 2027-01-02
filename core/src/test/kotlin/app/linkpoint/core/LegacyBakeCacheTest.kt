package app.linkpoint.core

import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class LegacyBakeCacheTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class DecodedAppearancePacket(
        val serialNum: Long,
        val wearableData: List<Pair<Int, UUID>>,
        val textureEntry: ByteArray,
        val visualParams: ByteArray,
    )

    private fun stubHttp(
        onGet: suspend (String) -> HttpResponse = { HttpResponse(404, ByteArray(0)) },
        onPost: suspend (String, ByteArray) -> HttpResponse = { _, _ -> HttpResponse(404, ByteArray(0)) },
    ): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = onGet(url)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = onPost(url, body)
    }

    private class LegacyCacheFakeSim(
        val agent: UUID = UUID.randomUUID(),
        val sessionId: UUID = UUID.randomUUID(),
        private val onCompleteAgentMovement: ((LegacyCacheFakeSim) -> Unit)? = null,
    ) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val appearancePackets = CopyOnWriteArrayList<DecodedAppearancePacket>()
        val cachedTextureQueries = CopyOnWriteArrayList<Pair<Int, List<Pair<Int, UUID>>>>()
        val receivedPingIds = CopyOnWriteArrayList<Int>()
        val activitySignal = TestSignal()

        private val txLock = Any()

        @Volatile
        private var client: SocketAddress? = null

        @Volatile
        private var running = true
        private var seq = 0

        private val worker = Thread(
            {
                val buf = ByteArray(8192)
                while (running) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                    } catch (_: Exception) {
                        continue
                    }
                    client = dp.socketAddress
                    val pkt = try {
                        PacketCodec.decode(buf, dp.length)
                    } catch (_: Exception) {
                        continue
                    }
                    if (pkt.reliable) {
                        send(Messages.packetAck(listOf(pkt.sequence)))
                    }
                    when (pkt.messageId) {
                        Msg.UseCircuitCode -> Unit

                        Msg.CompleteAgentMovement -> {
                            onCompleteAgentMovement?.invoke(this)
                            val reply = WireWriter()
                                .uuid(agent)
                                .uuid(sessionId)
                                .vec3(128f, 128f, 25f)
                                .vec3(1f, 0f, 0f)
                                .u64((1000L * 256L shl 32) or (1000L * 256L))
                                .u32(0)
                                .u16(0)
                                .toByteArray()
                            send(Outgoing(Msg.AgentMovementComplete, reply, true), zero = true)
                        }

                        Msg.StartPingCheck -> {
                            val pingId = WireReader(pkt.body).u8()
                            receivedPingIds += pingId
                            send(Outgoing(Msg.CompletePingCheck, WireWriter().u8(pingId).toByteArray(), false))
                        }

                        Msg.AgentWearablesRequest -> {
                            send(
                                Outgoing(
                                    Msg.AgentWearablesUpdate,
                                    WireWriter().uuid(agent).uuid(sessionId).u32(1L).u8(0).toByteArray(),
                                    true,
                                ),
                            )
                        }

                        Msg.AgentCachedTexture -> {
                            val r = WireReader(pkt.body)
                            val _ = r.uuid()
                            val _ = r.uuid()
                            val serial = r.s32()
                            val count = r.u8()
                            val items = (0 until count).map {
                                val hash = r.uuid()
                                val idx = r.u8()
                                idx to hash
                            }
                            cachedTextureQueries += serial to items
                            val w = WireWriter().uuid(agent).uuid(sessionId).s32(serial).u8(items.size)
                            for ((idx, _) in items) {
                                w.uuid(Messages.NULL_UUID).u8(idx).str1("")
                            }
                            send(Outgoing(Msg.AgentCachedTextureResponse, w.toByteArray(), true))
                        }

                        Msg.AgentSetAppearance -> {
                            val r = WireReader(pkt.body)
                            val _ = r.uuid()
                            val _ = r.uuid()
                            val serialNum = r.u32()
                            val _ = r.vec3()
                            val wdCount = r.u8()
                            val wd = (0 until wdCount).map {
                                val cacheId = r.uuid()
                                val texIdx = r.u8()
                                texIdx to cacheId
                            }
                            val te = r.bin2()
                            val vpCount = r.u8()
                            val vp = ByteArray(vpCount) { r.u8().toByte() }
                            appearancePackets += DecodedAppearancePacket(serialNum, wd, te, vp)
                        }

                        Msg.LogoutRequest -> {
                            send(
                                Outgoing(
                                    Msg.LogoutReply,
                                    WireWriter().uuid(agent).uuid(sessionId).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                    true,
                                ),
                            )
                        }
                    }
                    activitySignal.signal()
                }
            },
            "legacy-bake-cache-fake-sim",
        ).apply {
            isDaemon = true
            start()
        }

        val port: Int get() = socket.localPort

        fun inject(out: Outgoing) = send(out)

        private fun send(out: Outgoing, zero: Boolean = false) {
            synchronized(txLock) {
                val c = client ?: return
                val s = ++seq
                val flags = if (out.reliable) PacketFlags.RELIABLE else 0
                val bytes = if (zero) {
                    PacketCodec.encodeZeroCoded(s, flags, out.id, out.body)
                } else {
                    PacketCodec.encode(s, flags, out.id, out.body)
                }
                try {
                    socket.send(DatagramPacket(bytes, bytes.size, c))
                } catch (_: Exception) {
                }
            }
        }

        override fun close() {
            running = false
            socket.close()
            worker.join(2_000)
        }
    }

    private fun loginResult(
        sim: LegacyCacheFakeSim,
        rootId: UUID = UUID.randomUUID(),
        cofId: UUID = UUID.randomUUID(),
        seedCapability: String = "",
    ): LoginResult {
        val skeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
        )
        return LoginResult(
            agentId = sim.agent.toString(),
            sessionId = sim.sessionId.toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 42,
            simIp = "127.0.0.1",
            simPort = sim.port,
            seedCapability = seedCapability,
            firstName = "Test",
            lastName = "Avatar",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = rootId.toString(),
            mfaHash = null,
            raw = emptyMap(),
            inventorySkeleton = skeleton,
        )
    }

    private fun buildSelfAvatarAppearancePacket(
        agentId: UUID,
        teBytes: ByteArray,
        visualParams: ByteArray = VisualParams.defaultParams(),
        appearanceVersion: Int = 1,
        cofVersion: Int = 1,
        hoverZ: Float = 0f,
    ): Outgoing {
        val w = WireWriter()
            .uuid(agentId)
            .bool(false)
            .bin2(teBytes)
            .u8(visualParams.size)
        for (b in visualParams) {
            w.u8(b.toInt() and 0xFF)
        }
        w.u8(1)
            .u8(appearanceVersion)
            .s32(cofVersion)
            .u32(0L)
            .u8(1)
            .vec3(0f, 0f, hoverZ)
        return Outgoing(Msg.AvatarAppearance, w.toByteArray(), true)
    }

    private fun buildBakedTeBytes(vararg entries: Pair<BakedTextureLayer, UUID>): ByteArray = AvatarLayerCompositor.buildBakedTextureEntry(
        entries.associate { (layer, id) -> layer.bakeIndex to id },
        hasSkirt = entries.any { it.first == BakedTextureLayer.SKIRT },
    ).serialize()

    // ---- Pure unit tests for LegacyBakeCache & preservePriorBaked -----------------------------

    @Test
    fun legacyBakeCacheEnforcesEpochOnCommitAndAppearanceSnapshot() {
        val cache = LegacyBakeCache()
        val upperTex = UUID.randomUUID()
        val upperHash = UUID.randomUUID()

        cache.invalidate(targetRegionGeneration = 1L)
        assertFalse(cache.hasCommittedBakeForRegion(1L))
        assertEquals(LegacyBakeCache.Snapshot.EMPTY, cache.snapshotForAppearanceSend(1L))

        val epoch1 = cache.captureBakeEpoch(1L)
        val committed = cache.commitBake(expectedRegionGeneration = 1L, expectedCacheEpoch = epoch1) { textures, hashes ->
            textures[BakedTextureLayer.UPPER.bakeIndex] = upperTex
            hashes[BakedTextureLayer.UPPER.bakeIndex] = upperHash
            true
        }
        assertEquals(true, committed)
        assertTrue(cache.hasCommittedBakeForRegion(1L))

        val snap1 = cache.snapshotForAppearanceSend(1L)
        assertEquals(upperTex, snap1.bakedTextures[BakedTextureLayer.UPPER.bakeIndex])
        assertEquals(upperHash, snap1.bakeCacheHashes[BakedTextureLayer.UPPER.bakeIndex])

        // Region generation mismatch hides cached entries.
        assertEquals(LegacyBakeCache.Snapshot.EMPTY, cache.snapshotForAppearanceSend(2L))
        assertTrue(cache.snapshotBakedTexturesForRegion(2L).isEmpty())

        // Invalidate advances epoch; stale bake from epoch1 cannot commit.
        cache.invalidate(targetRegionGeneration = 2L)
        assertTrue(cache.bakedTextures.isEmpty())
        assertTrue(cache.bakeCacheHashes.isEmpty())
        assertFalse(cache.hasCommittedBakeForRegion(2L))

        val staleCommit = cache.commitBake(expectedRegionGeneration = 1L, expectedCacheEpoch = epoch1) { textures, hashes ->
            textures[BakedTextureLayer.UPPER.bakeIndex] = upperTex
            hashes[BakedTextureLayer.UPPER.bakeIndex] = upperHash
            true
        }
        assertNull("Stale region/cache epoch commit must be rejected", staleCommit)
        assertTrue(cache.bakedTextures.isEmpty())
        assertTrue(cache.bakeCacheHashes.isEmpty())

        // Stale same-region epoch (e.g., invalidated by SSA switch without URL change) is also rejected.
        val epoch2 = cache.captureBakeEpoch(2L)
        cache.invalidate(targetRegionGeneration = 2L)
        val staleSameRegionCommit = cache.commitBake(expectedRegionGeneration = 2L, expectedCacheEpoch = epoch2) { textures, hashes ->
            textures[BakedTextureLayer.UPPER.bakeIndex] = upperTex
            hashes[BakedTextureLayer.UPPER.bakeIndex] = upperHash
            true
        }
        assertNull("Stale cache epoch in same region must be rejected", staleSameRegionCommit)
        assertTrue(cache.bakedTextures.isEmpty())
    }

    @Test
    fun legacyBakeCacheTrimMemoryClearsRgbaOffLockWhilePreservingMetadataAndEpoch() {
        val cache = LegacyBakeCache()
        val headTex = UUID.randomUUID()
        val headHash = UUID.randomUUID()
        val upperTex = UUID.randomUUID()
        val upperHash = UUID.randomUUID()
        val lowerTex = UUID.randomUUID()
        val lowerHash = UUID.randomUUID()

        cache.invalidate(targetRegionGeneration = 5L)
        val epoch = cache.captureBakeEpoch(5L)
        assertNotNull(
            cache.commitBake(expectedRegionGeneration = 5L, expectedCacheEpoch = epoch) { textures, hashes ->
                textures[BakedTextureLayer.HEAD.bakeIndex] = headTex
                hashes[BakedTextureLayer.HEAD.bakeIndex] = headHash
                textures[BakedTextureLayer.UPPER.bakeIndex] = upperTex
                hashes[BakedTextureLayer.UPPER.bakeIndex] = upperHash
                cache.putLocalBakedRgbaLocked(headTex, BakedRgbaBuffer(2, 2, ByteArray(16) { 255.toByte() }))
                cache.putLocalBakedRgbaLocked(upperTex, BakedRgbaBuffer(2, 2, ByteArray(16) { 128.toByte() }))
            },
        )
        assertEquals(2, cache.localBakedRgbaCount())
        assertNotNull(cache.resolveLocalBakedTextureData(headTex))
        assertNotNull(cache.resolveLocalBakedTextureData(upperTex))

        val evictedIds = CopyOnWriteArrayList<UUID>()
        val offLockReadSucceeded = AtomicBoolean(true)
        cache.onLocalBakedEvicted = { id ->
            val _ = evictedIds.add(id)
            // Verify the cache's private monitor is not held by acquiring it on a separate thread.
            val crossThreadOk = AtomicBoolean(false)
            val probe = Thread {
                val _ = cache.localBakedRgbaCount()
                crossThreadOk.set(true)
            }
            probe.start()
            probe.join(2_000)
            if (!crossThreadOk.get()) {
                offLockReadSucceeded.set(false)
            }
        }

        cache.trimMemory()

        assertEquals(0, cache.localBakedRgbaCount())
        assertNull(cache.resolveLocalBakedTextureData(headTex))
        assertNull(cache.resolveLocalBakedTextureData(upperTex))
        assertEquals(setOf(headTex, upperTex), evictedIds.toSet())
        assertTrue("onLocalBakedEvicted must be invoked off-lock", offLockReadSucceeded.get())

        // Metadata, epoch, and appearance snapshots must remain intact.
        assertEquals(5L, cache.currentRegionGeneration())
        assertEquals(epoch, cache.currentCacheEpoch())
        assertTrue(cache.hasCommittedBakeForRegion(5L))
        val snap = cache.snapshotForAppearanceSend(5L)
        assertEquals(headTex, snap.bakedTextures[BakedTextureLayer.HEAD.bakeIndex])
        assertEquals(headHash, snap.bakeCacheHashes[BakedTextureLayer.HEAD.bakeIndex])
        assertEquals(upperTex, snap.bakedTextures[BakedTextureLayer.UPPER.bakeIndex])
        assertEquals(upperHash, snap.bakeCacheHashes[BakedTextureLayer.UPPER.bakeIndex])
        assertEquals(
            mapOf(
                BakedTextureLayer.HEAD.bakeIndex to headTex,
                BakedTextureLayer.UPPER.bakeIndex to upperTex,
            ),
            cache.snapshotBakedTexturesForRegion(5L),
        )

        // An in-flight bake that captured the epoch before trimMemory() must still commit cleanly.
        val inFlightCommit = cache.commitBake(expectedRegionGeneration = 5L, expectedCacheEpoch = epoch) { textures, hashes ->
            textures[BakedTextureLayer.LOWER.bakeIndex] = lowerTex
            hashes[BakedTextureLayer.LOWER.bakeIndex] = lowerHash
            true
        }
        assertEquals(true, inFlightCommit)
        assertEquals(lowerTex, cache.bakedTextures[BakedTextureLayer.LOWER.bakeIndex])

        // Calling trimMemory() again when already empty must be a no-op with zero extra notifications.
        evictedIds.clear()
        cache.trimMemory()
        assertTrue("Empty trimMemory() must not emit eviction notifications", evictedIds.isEmpty())
    }

    @Test
    fun legacyBakeCacheReconcileEvictsMismatchedLegacySlotsRetainsEchoesAndClearsUnderSsa() {
        val cache = LegacyBakeCache()
        val upperEcho = UUID.randomUUID()
        val upperHash = UUID.randomUUID()
        val lowerCached = UUID.randomUUID()
        val lowerHash = UUID.randomUUID()
        val lowerAuthoritative = UUID.randomUUID()
        val headCached = UUID.randomUUID()
        val headHash = UUID.randomUUID()

        cache.invalidate(targetRegionGeneration = 3L)
        val epoch = cache.captureBakeEpoch(3L)
        assertNotNull(
            cache.commitBake(3L, epoch) { textures, hashes ->
                textures[BakedTextureLayer.UPPER.bakeIndex] = upperEcho
                hashes[BakedTextureLayer.UPPER.bakeIndex] = upperHash
                textures[BakedTextureLayer.LOWER.bakeIndex] = lowerCached
                hashes[BakedTextureLayer.LOWER.bakeIndex] = lowerHash
                textures[BakedTextureLayer.HEAD.bakeIndex] = headCached
                hashes[BakedTextureLayer.HEAD.bakeIndex] = headHash
            },
        )

        // Authoritative legacy AvatarAppearance echoes UPPER, changes LOWER, and leaves HEAD unset.
        val authoritativeTe = TextureEntry(
            FaceAppearance(AvatarTextureSlots.IMG_DEFAULT_AVATAR, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            mapOf(
                AvatarTextureSlots.UPPER_BAKED to FaceAppearance(upperEcho, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.LOWER_BAKED to FaceAppearance(lowerAuthoritative, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.HEAD_BAKED to FaceAppearance(AvatarTextureSlots.IMG_DEFAULT_AVATAR, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            ),
        )
        cache.reconcileAuthoritativeAppearance(
            currentRegionGeneration = 3L,
            isSsaEnabled = false,
            authoritativeTe = authoritativeTe,
        )

        assertEquals("Matching self-echo UPPER must be retained", upperEcho, cache.bakedTextures[BakedTextureLayer.UPPER.bakeIndex])
        assertEquals("Matching self-echo UPPER hash must be retained", upperHash, cache.bakeCacheHashes[BakedTextureLayer.UPPER.bakeIndex])
        assertFalse("Mismatched LOWER texture must be evicted", cache.bakedTextures.containsKey(BakedTextureLayer.LOWER.bakeIndex))
        assertFalse("Mismatched LOWER hash must be evicted", cache.bakeCacheHashes.containsKey(BakedTextureLayer.LOWER.bakeIndex))
        assertEquals("Unset HEAD face must not evict cached HEAD", headCached, cache.bakedTextures[BakedTextureLayer.HEAD.bakeIndex])

        // Under SSA, reconciliation clears all entries regardless of matching UUIDs.
        cache.reconcileAuthoritativeAppearance(
            currentRegionGeneration = 3L,
            isSsaEnabled = true,
            authoritativeTe = authoritativeTe,
        )
        assertTrue(cache.bakedTextures.isEmpty())
        assertTrue(cache.bakeCacheHashes.isEmpty())
        assertFalse(cache.hasCommittedBakeForRegion(3L))
    }

    @Test
    fun preservePriorBakedPrefersCurrentExistingTeOverCachedLegacyUuidOnLayerFailure() {
        val authoritativeUpper = UUID.randomUUID()
        val staleCachedUpper = UUID.randomUUID()
        val cachedLowerFallback = UUID.randomUUID()
        val upperHash = UUID.randomUUID()
        val lowerHash = UUID.randomUUID()

        val existingTe = TextureEntry(
            FaceAppearance(AvatarTextureSlots.IMG_DEFAULT_AVATAR, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            mapOf(
                AvatarTextureSlots.UPPER_BAKED to FaceAppearance(authoritativeUpper, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            ),
        )
        val lastBaked = mutableMapOf(
            BakedTextureLayer.UPPER.bakeIndex to staleCachedUpper,
            BakedTextureLayer.LOWER.bakeIndex to cachedLowerFallback,
        )
        val lastHashes = mutableMapOf<Int, UUID>()
        val failedLayers = ArrayList<BakedTextureLayer>()

        val resolved = resolveLegacyBakedLayers(
            hashes = listOf(
                BakedTextureLayer.UPPER.bakeIndex to upperHash,
                BakedTextureLayer.LOWER.bakeIndex to lowerHash,
            ),
            preResolvedByIndex = emptyMap(),
            bakedOutcomesByIndex = mapOf(
                BakedTextureLayer.UPPER.bakeIndex to LegacyBakeLayerOutcome(
                    bakeIdx = BakedTextureLayer.UPPER.bakeIndex,
                    hashId = upperHash,
                    layer = BakedTextureLayer.UPPER,
                    uploadedId = null,
                ),
                BakedTextureLayer.LOWER.bakeIndex to LegacyBakeLayerOutcome(
                    bakeIdx = BakedTextureLayer.LOWER.bakeIndex,
                    hashId = lowerHash,
                    layer = BakedTextureLayer.LOWER,
                    uploadedId = null,
                ),
            ),
            existingTe = existingTe,
            lastBakedTextures = lastBaked,
            lastBakeCacheHashes = lastHashes,
            failedLayers = failedLayers,
        )

        assertEquals(
            "preservePriorBaked must prefer authoritative existingTe over stale cached UUID",
            authoritativeUpper,
            resolved[BakedTextureLayer.UPPER.bakeIndex],
        )
        assertEquals(
            "preservePriorBaked must fall back to epoch-scoped legacy cache when existingTe has no valid face",
            cachedLowerFallback,
            resolved[BakedTextureLayer.LOWER.bakeIndex],
        )
        assertEquals(listOf(BakedTextureLayer.UPPER, BakedTextureLayer.LOWER), failedLayers)
    }

    // ---- Session-level integration tests ------------------------------------------------------

    @Test
    fun enterSimulatorClearsLegacyBakeCacheAndCancelsPendingCachedTextureWaitsBeforeHandshakeCompletes() = runBlocking {
        val clearedBeforeRegion2Handshake = AtomicBoolean(false)
        val waiterCancelledBeforeRegion2Handshake = AtomicBoolean(false)
        val pendingWaiter = CompletableDeferred<Incoming.AgentCachedTextureResponse>()
        var sessionRef: ViewerSession? = null

        LegacyCacheFakeSim().use { sim1 ->
            LegacyCacheFakeSim(
                agent = sim1.agent,
                sessionId = sim1.sessionId,
                onCompleteAgentMovement = {
                    val s = sessionRef
                    if (s != null) {
                        clearedBeforeRegion2Handshake.set(
                            s.lastBakedTextures.isEmpty() &&
                                s.lastBakeCacheHashes.isEmpty() &&
                                s.cachedTextureWaits.isEmpty(),
                        )
                        waiterCancelledBeforeRegion2Handshake.set(pendingWaiter.isCancelled)
                    }
                },
            ).use { sim2 ->
                val scope = liveIoTestScope()
                val session = ViewerSession(
                    http = stubHttp(),
                    scope = scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    logoutTimeoutMs = 100L,
                )
                sessionRef = session
                try {
                    session.connect(loginResult(sim1))
                    val region1Gen = session.appearanceBakeCoordinator.currentRegionGeneration()
                    val epoch1 = session.legacyBakeCache.captureBakeEpoch(region1Gen)
                    assertNotNull(
                        session.legacyBakeCache.commitBake(region1Gen, epoch1) { textures, hashes ->
                            textures[BakedTextureLayer.UPPER.bakeIndex] = UUID.randomUUID()
                            hashes[BakedTextureLayer.UPPER.bakeIndex] = UUID.randomUUID()
                        },
                    )
                    session.cachedTextureWaits[99] = pendingWaiter
                    assertFalse(session.lastBakedTextures.isEmpty())
                    assertFalse(session.lastBakeCacheHashes.isEmpty())
                    assertFalse(session.cachedTextureWaits.isEmpty())

                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.port,
                        seedCapability = "",
                        startCapabilities = false,
                    )

                    assertTrue(
                        "enterSimulator must clear legacy bake cache and cachedTextureWaits before new region handshake finishes",
                        clearedBeforeRegion2Handshake.get(),
                    )
                    assertTrue(
                        "enterSimulator must cancel pending cachedTextureWaits before new region handshake finishes",
                        waiterCancelledBeforeRegion2Handshake.get(),
                    )
                    assertTrue(session.lastBakedTextures.isEmpty())
                    assertTrue(session.lastBakeCacheHashes.isEmpty())
                    assertTrue(session.cachedTextureWaits.isEmpty())
                    assertTrue(pendingWaiter.isCancelled)
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun configureRegionClearsLegacyBakeCacheOnSsaActivationAndRegionUrlChange() = runBlocking {
        LegacyCacheFakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = stubHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                logoutTimeoutMs = 100L,
            )
            try {
                session.connect(loginResult(sim))
                val gen1 = session.appearanceBakeCoordinator.currentRegionGeneration()
                val epoch1 = session.legacyBakeCache.captureBakeEpoch(gen1)
                assertNotNull(
                    session.legacyBakeCache.commitBake(gen1, epoch1) { textures, hashes ->
                        textures[BakedTextureLayer.UPPER.bakeIndex] = UUID.randomUUID()
                        hashes[BakedTextureLayer.UPPER.bakeIndex] = UUID.randomUUID()
                    },
                )
                val wait1 = CompletableDeferred<Incoming.AgentCachedTextureResponse>()
                session.cachedTextureWaits[1] = wait1

                // Activating SSA clears legacy bake cache and pending cachedTextureWaits.
                val genSsa = session.appearanceBakeCoordinator.configureRegion("https://sim1.ssa.test/cap/update")
                assertTrue(session.lastBakedTextures.isEmpty())
                assertTrue(session.lastBakeCacheHashes.isEmpty())
                assertTrue(session.cachedTextureWaits.isEmpty())
                assertTrue(wait1.isCancelled)
                assertFalse(session.legacyBakeCache.hasCommittedBakeForRegion(genSsa))

                // Changing region URL (e.g., SSA -> legacy) also clears and advances region generation.
                val epochSsa = session.legacyBakeCache.captureBakeEpoch(genSsa)
                assertNotNull(
                    session.legacyBakeCache.commitBake(genSsa, epochSsa) { textures, hashes ->
                        textures[BakedTextureLayer.LOWER.bakeIndex] = UUID.randomUUID()
                        hashes[BakedTextureLayer.LOWER.bakeIndex] = UUID.randomUUID()
                    },
                )
                val genLegacy2 = session.appearanceBakeCoordinator.configureRegion(null)
                assertTrue(genLegacy2 > genSsa)
                assertTrue(session.lastBakedTextures.isEmpty())
                assertTrue(session.lastBakeCacheHashes.isEmpty())
                assertFalse(session.legacyBakeCache.hasCommittedBakeForRegion(genLegacy2))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun selfAvatarAppearanceReconcilesLegacySlotsAndClearsUnderSsa() = runBlocking {
        LegacyCacheFakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = stubHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                logoutTimeoutMs = 100L,
            )
            try {
                session.connect(loginResult(sim))
                val upperEcho = UUID.randomUUID()
                val upperHash = UUID.randomUUID()
                val lowerStale = UUID.randomUUID()
                val lowerHash = UUID.randomUUID()
                val lowerAuthoritative = UUID.randomUUID()

                val gen = session.appearanceBakeCoordinator.currentRegionGeneration()
                val epoch = session.legacyBakeCache.captureBakeEpoch(gen)
                assertNotNull(
                    session.legacyBakeCache.commitBake(gen, epoch) { textures, hashes ->
                        textures[BakedTextureLayer.UPPER.bakeIndex] = upperEcho
                        hashes[BakedTextureLayer.UPPER.bakeIndex] = upperHash
                        textures[BakedTextureLayer.LOWER.bakeIndex] = lowerStale
                        hashes[BakedTextureLayer.LOWER.bakeIndex] = lowerHash
                    },
                )

                // Legacy region: simulator echoes UPPER and sends a new authoritative LOWER.
                val legacyTeBytes = buildBakedTeBytes(
                    BakedTextureLayer.UPPER to upperEcho,
                    BakedTextureLayer.LOWER to lowerAuthoritative,
                )
                val beforeLegacyHoverSeq = session.authoritativeSelfHoverHeight.value?.first ?: 0L
                sim.inject(buildSelfAvatarAppearancePacket(sim.agent, legacyTeBytes, appearanceVersion = 2, cofVersion = 2))
                val _ = session.authoritativeSelfHoverHeight.awaitState(what = "legacy self AvatarAppearance reconciled") {
                    (it?.first ?: 0L) > beforeLegacyHoverSeq
                }
                assertEquals(2, session.scene.avatarAppearance(sim.agent)?.cofVersion)

                assertEquals("Matching self-echo UPPER must remain cached", upperEcho, session.lastBakedTextures[BakedTextureLayer.UPPER.bakeIndex])
                assertEquals("Matching self-echo UPPER hash must remain cached", upperHash, session.lastBakeCacheHashes[BakedTextureLayer.UPPER.bakeIndex])
                assertFalse("Mismatched LOWER must be evicted from lastBakedTextures", session.lastBakedTextures.containsKey(BakedTextureLayer.LOWER.bakeIndex))
                assertFalse("Mismatched LOWER must be evicted from lastBakeCacheHashes", session.lastBakeCacheHashes.containsKey(BakedTextureLayer.LOWER.bakeIndex))

                // Activate SSA, seed an entry to simulate any residual cache state, and deliver SSA AvatarAppearance.
                val _ = session.appearanceBakeCoordinator.configureRegion("https://sim.ssa.test/cap/update")
                session.lastBakedTextures[BakedTextureLayer.UPPER.bakeIndex] = upperEcho
                session.lastBakeCacheHashes[BakedTextureLayer.UPPER.bakeIndex] = upperHash
                val beforeSsaHoverSeq = session.authoritativeSelfHoverHeight.value?.first ?: 0L
                sim.inject(buildSelfAvatarAppearancePacket(sim.agent, legacyTeBytes, appearanceVersion = 3, cofVersion = 3))
                val _ = session.authoritativeSelfHoverHeight.awaitState(what = "SSA self AvatarAppearance reconciled") {
                    (it?.first ?: 0L) > beforeSsaHoverSeq
                }
                assertEquals(3, session.scene.avatarAppearance(sim.agent)?.cofVersion)
                assertTrue("SSA self AvatarAppearance must clear all lastBakedTextures", session.lastBakedTextures.isEmpty())
                assertTrue("SSA self AvatarAppearance must clear all lastBakeCacheHashes", session.lastBakeCacheHashes.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun inFlightLegacyBakeCannotRepopulateCacheAfterSsaSwitchOrRegionChange() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val shirtItemId = UUID.randomUUID()
        val shirtAssetId = UUID.randomUUID()
        val shirtTexId = UUID.randomUUID()
        val staleUploadedId = UUID.randomUUID()
        val uploadStarted = CompletableDeferred<Unit>()
        val releaseUpload = CompletableDeferred<Unit>()
        val uploadBakedCap = "https://sim.legacy.test/cap/upload-baked"
        val uploaderUrl = "https://sim.legacy.test/cap/uploader"
        val viewerAssetCap = "https://sim.legacy.test/cap/viewer-asset"
        val shirtJ2k = J2kEncoder.encode(4, 4, 4, ByteArray(4 * 4 * 4) { 255.toByte() }).bytes
        val shirtWearable = """
            LLWearable version 22
            Test Shirt
            type ${WearableType.SHIRT.code}
            parameters 0
            textures 1
            ${AvatarTextureSlots.UPPER_SHIRT} $shirtTexId
        """.trimIndent().toByteArray()

        val fakeHttp = stubHttp(
            onGet = { url ->
                when {
                    url.contains("clothing_id=$shirtAssetId") -> HttpResponse(200, shirtWearable)
                    url.contains("texture_id=$shirtTexId") -> HttpResponse(200, shirtJ2k)
                    else -> HttpResponse(404, ByteArray(0))
                }
            },
            onPost = { url, _ ->
                when (url) {
                    uploadBakedCap -> HttpResponse(200, Llsd.toXml(mapOf("uploader" to uploaderUrl)).toByteArray())

                    uploaderUrl -> {
                        val _ = uploadStarted.complete(Unit)
                        releaseUpload.await()
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "new_asset" to staleUploadedId)).toByteArray(),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            },
        )

        LegacyCacheFakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = fakeHttp,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                logoutTimeoutMs = 100L,
            )
            try {
                session.connect(loginResult(sim, rootId, cofId))
                val _ = session.wearablesSynced.awaitState(what = "initial wearables synced") { it }
                session._capabilities.value = mapOf(
                    "UploadBakedTexture" to uploadBakedCap,
                    "ViewerAsset" to viewerAssetCap,
                )
                val beforePackets = sim.appearancePackets.size
                sim.inject(
                    Outgoing(
                        Msg.AgentWearablesUpdate,
                        WireWriter().uuid(sim.agent).uuid(sim.sessionId)
                            .u32(2L).u8(1).uuid(shirtItemId).uuid(shirtAssetId)
                            .u8(WearableType.SHIRT.code).toByteArray(),
                        true,
                    ),
                )

                withTimeout(5_000) { uploadStarted.await() }
                val inFlightJob = checkNotNull(session.legacyBakeTracker.currentJob())

                // Switch to SSA while the legacy bake upload is in flight.
                val _ = session.appearanceBakeCoordinator.configureRegion("https://sim.ssa.test/cap/update")
                val _ = releaseUpload.complete(Unit)
                withTimeout(5_000) { inFlightJob.join() }

                checkNotNull(session.circuit).flushPendingSends()
                val beforePing = sim.receivedPingIds.count { it == 0x77 }
                checkNotNull(session.circuit).send(Messages.startPingCheck(0x77))
                sim.activitySignal.awaitCondition(what = "FIFO ping after stale legacy bake") {
                    sim.receivedPingIds.count { it == 0x77 } > beforePing
                }

                assertFalse(
                    "In-flight legacy bake from older epoch must not repopulate lastBakedTextures after SSA switch",
                    staleUploadedId in session.lastBakedTextures.values,
                )
                assertTrue(
                    "lastBakeCacheHashes must remain empty after SSA switch",
                    session.lastBakeCacheHashes.isEmpty(),
                )
                val leakedPacket = sim.appearancePackets.drop(beforePackets).any { pkt ->
                    TextureEntry.parse(pkt.textureEntry)?.face(AvatarTextureSlots.UPPER_BAKED)?.textureId == staleUploadedId
                }
                assertFalse("In-flight legacy bake must not transmit stale texture after SSA switch", leakedPacket)
            } finally {
                val _ = releaseUpload.complete(Unit)
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun sendAgentSetAppearanceNeverOverwritesAuthoritativeTexturesWhenUncommittedOrUnderSsa() = runBlocking {
        LegacyCacheFakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = ViewerSession(
                http = stubHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                logoutTimeoutMs = 100L,
            )
            try {
                session.connect(loginResult(sim))
                val authoritativeUpper = UUID.randomUUID()
                val staleLegacyUpper = UUID.randomUUID()
                val staleLegacyHash = UUID.randomUUID()
                val authTeBytes = buildBakedTeBytes(BakedTextureLayer.UPPER to authoritativeUpper)
                val authParams = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 140.toByte() }
                sim.inject(buildSelfAvatarAppearancePacket(sim.agent, authTeBytes, visualParams = authParams, appearanceVersion = 1, cofVersion = 1))
                val _ = session.scene.awaitSceneValue(what = "authoritative self appearance") { sc ->
                    sc.avatarAppearance(sim.agent)?.takeIf { it.authoritativeAppearanceReceived }
                }

                // Case 1: Uncommitted legacy epoch (even if maps were polluted out-of-band) must not merge.
                session.lastBakedTextures[BakedTextureLayer.UPPER.bakeIndex] = staleLegacyUpper
                session.lastBakeCacheHashes[BakedTextureLayer.UPPER.bakeIndex] = staleLegacyHash

                val beforeEmptyFastPath = sim.appearancePackets.size
                session.scheduleLegacyBake(isRebake = false, forcedRebakeIndices = emptySet())
                sim.activitySignal.awaitCondition(what = "empty-wearables fast-path AgentSetAppearance") {
                    sim.appearancePackets.size > beforeEmptyFastPath
                }
                val emptyFastPathPkt = sim.appearancePackets.last()
                assertEquals(
                    "Empty-wearable fast path must preserve authoritative simulator texture",
                    authoritativeUpper,
                    TextureEntry.parse(emptyFastPathPkt.textureEntry)!!.face(AvatarTextureSlots.UPPER_BAKED).textureId,
                )
                assertTrue(
                    "Empty-wearable fast path must not send uncommitted legacy wearableData hashes",
                    emptyFastPathPkt.wearableData.isEmpty(),
                )

                // Case 2: Hover-height sync on legacy region without committed bake preserves authoritative texture.
                val beforeHover = sim.appearancePackets.size
                session.setLocalHoverHeight(0.25f)
                sim.activitySignal.awaitCondition(what = "hover-height AgentSetAppearance") {
                    sim.appearancePackets.size > beforeHover
                }
                val hoverPkt = sim.appearancePackets.last()
                assertEquals(
                    "Hover-height sync must preserve authoritative simulator texture",
                    authoritativeUpper,
                    TextureEntry.parse(hoverPkt.textureEntry)!!.face(AvatarTextureSlots.UPPER_BAKED).textureId,
                )
                assertTrue("Hover-height sync must not send uncommitted legacy hashes", hoverPkt.wearableData.isEmpty())

                // Case 3: SSA active must never merge legacy cache entries even if committed earlier.
                val gen = session.appearanceBakeCoordinator.currentRegionGeneration()
                val epoch = session.legacyBakeCache.captureBakeEpoch(gen)
                assertNotNull(
                    session.legacyBakeCache.commitBake(gen, epoch) { textures, hashes ->
                        textures[BakedTextureLayer.UPPER.bakeIndex] = staleLegacyUpper
                        hashes[BakedTextureLayer.UPPER.bakeIndex] = staleLegacyHash
                    },
                )
                val _ = session.appearanceBakeCoordinator.configureRegion("https://sim.ssa.test/cap/update")
                val beforeSsaDirect = sim.appearancePackets.size
                session.sendAgentSetAppearance()
                sim.activitySignal.awaitCondition(what = "SSA sendAgentSetAppearance") {
                    sim.appearancePackets.size > beforeSsaDirect
                }
                val ssaPkt = sim.appearancePackets.last()
                assertEquals(
                    "SSA sendAgentSetAppearance must preserve authoritative simulator texture",
                    authoritativeUpper,
                    TextureEntry.parse(ssaPkt.textureEntry)!!.face(AvatarTextureSlots.UPPER_BAKED).textureId,
                )
                assertTrue("SSA sendAgentSetAppearance must not send legacy wearableData hashes", ssaPkt.wearableData.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
