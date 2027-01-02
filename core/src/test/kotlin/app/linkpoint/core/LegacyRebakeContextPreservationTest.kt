package app.linkpoint.core

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ShapeSaveResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.UdpAssetUploader
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class LegacyRebakeContextPreservationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class RecordedAppearancePacket(
        val serialNum: Long,
        val textureEntry: ByteArray,
        val visualParams: ByteArray,
    )

    private class NonSsaRebakeSim(
        private val onWearablesRequest: ((NonSsaRebakeSim) -> Unit)? = null,
        private val onCachedTexture: ((NonSsaRebakeSim, Int, List<Pair<Int, UUID>>) -> Unit)? = null,
    ) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val sessionId: UUID = UUID.randomUUID()
        val wearablesRequests = AtomicInteger(0)
        val cachedTextureQueries = CopyOnWriteArrayList<Pair<Int, List<Pair<Int, UUID>>>>()
        val appearancePackets = CopyOnWriteArrayList<RecordedAppearancePacket>()
        val activitySignal = TestSignal()

        @Volatile var running = true
        private val txLock = Any()
        private var seq = 0

        @Volatile
        private var client: java.net.SocketAddress? = null

        private val thread = Thread {
            val buf = ByteArray(8192)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                client = dp.socketAddress
                val p = PacketCodec.decode(buf, dp.length)
                if (p.reliable) send(Messages.packetAck(listOf(p.sequence)))
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent).uuid(sessionId)
                                    .vec3(128f, 128f, 25f)
                                    .vec3(1f, 0f, 0f)
                                    .u64(0L).u32(0L)
                                    .str1("OpenSimLegacy")
                                    .toByteArray(),
                                true,
                            ),
                        )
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

                    Msg.AgentWearablesRequest -> {
                        val _ = wearablesRequests.incrementAndGet()
                        onWearablesRequest?.invoke(this)
                    }

                    Msg.AgentCachedTexture -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val serial = r.s32()
                        val count = r.u8()
                        val items = List(count) {
                            val hash = r.uuid()
                            val idx = r.u8()
                            idx to hash
                        }
                        cachedTextureQueries += serial to items
                        onCachedTexture?.invoke(this, serial, items)
                    }

                    Msg.AgentSetAppearance -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val serial = r.u32()
                        r.vec3()
                        val wCount = r.u8()
                        repeat(wCount) {
                            r.uuid()
                            r.u8()
                        }
                        val te = r.bin2()
                        val vpCount = r.u8()
                        val vps = ByteArray(vpCount) { r.u8().toByte() }
                        appearancePackets += RecordedAppearancePacket(serial, te, vps)
                    }
                }
                activitySignal.signal()
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun send(out: Outgoing) {
            val target = client ?: return
            synchronized(txLock) {
                val flags = if (out.reliable) PacketFlags.RELIABLE else 0
                val raw = PacketCodec.encode(++seq, flags, out.id, out.body)
                socket.send(DatagramPacket(raw, raw.size, target))
            }
        }

        fun sendWearablesUpdate(serialNum: Long, wearables: List<WornWearable>) {
            val w = WireWriter()
                .uuid(agent)
                .uuid(sessionId)
                .u32(serialNum)
                .u8(wearables.size)
            for (worn in wearables) {
                w.uuid(worn.itemId).uuid(worn.assetId).u8(worn.wearableType.code and 0xFF)
            }
            send(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true))
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(2_000)
        }
    }

    private fun buildLogin(sim: NonSsaRebakeSim, rootId: UUID, cofId: UUID): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = sim.sessionId.toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 8484,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "http://127.0.0.1/seed",
        firstName = "Legacy",
        lastName = "Rebaker",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun solidJ2k(r: Int, g: Int, b: Int): ByteArray {
        val w = 16
        val h = 16
        val rgba = ByteArray(w * h * 4)
        for (i in 0 until w * h) {
            rgba[i * 4] = r.toByte()
            rgba[i * 4 + 1] = g.toByte()
            rgba[i * 4 + 2] = b.toByte()
            rgba[i * 4 + 3] = 0xFF.toByte()
        }
        return J2kEncoder.encode(w, h, 4, rgba).bytes
    }

    private fun buildNonSsaHttp(
        seedUrl: String,
        uploadBakedCap: String,
        uploaderUrl: String,
        viewerAssetCap: String,
        getTextureCap: String,
        assets: Map<String, ByteArray>,
        uploadedAssets: CopyOnWriteArrayList<UUID>,
    ): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
            for ((key, payload) in assets) {
                if (url.contains(key)) return HttpResponse(200, payload)
            }
            return HttpResponse(404, ByteArray(0))
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = when (url) {
            seedUrl -> HttpResponse(
                200,
                Llsd.toXml(
                    mapOf(
                        "UploadBakedTexture" to uploadBakedCap,
                        "ViewerAsset" to viewerAssetCap,
                        "GetTexture" to getTextureCap,
                    ),
                ).toByteArray(),
            )

            uploadBakedCap -> HttpResponse(
                200,
                Llsd.toXml(mapOf("state" to "upload", "uploader" to uploaderUrl)).toByteArray(),
            )

            uploaderUrl -> {
                val newAsset = UUID.randomUUID()
                uploadedAssets += newAsset
                HttpResponse(
                    200,
                    Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAsset)).toByteArray(),
                )
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    @Test
    fun trackerMergesForcedIndicesAndDefersUnsolicitedSyncDuringWearableSave() {
        val tracker = LegacyBakeTracker()
        val allIndices = BakedTextureLayer.entries.map { it.bakeIndex }.toSet()

        // 1. Active forced bake merges its forced indices into a replacement unsolicited sync.
        val firstJob = Job()
        val firstOutcome = tracker.scheduleOrDefer(
            isRebake = true,
            forcedRebakeIndices = allIndices,
            allowEmptyFastPath = false,
            hasUploadCap = true,
        ) { effective ->
            assertEquals(allIndices, effective)
            LegacyBakeTracker.ActiveBakeContext(job = firstJob, forcedRebakeIndices = effective, isWearableSave = false)
        }
        assertTrue(firstOutcome is LegacyBakeTracker.ScheduleOutcome.Start)

        var mergedIndices: Set<Int>? = null
        val replacementJob = Job()
        val secondOutcome = tracker.scheduleOrDefer(
            isRebake = false,
            forcedRebakeIndices = emptySet(),
            allowEmptyFastPath = false,
            hasUploadCap = true,
        ) { effective ->
            mergedIndices = effective
            LegacyBakeTracker.ActiveBakeContext(job = replacementJob, forcedRebakeIndices = effective, isWearableSave = false)
        }
        assertTrue(secondOutcome is LegacyBakeTracker.ScheduleOutcome.Start)
        assertEquals(allIndices, mergedIndices)
        assertEquals(firstJob, (secondOutcome as LegacyBakeTracker.ScheduleOutcome.Start).previousJob)
        firstJob.cancel()

        // 2. Active wearable save defers unsolicited sync until completion without cancelling the save job.
        val saveJob = Job()
        val superseded = tracker.installExplicit(
            LegacyBakeTracker.ActiveBakeContext(
                job = saveJob,
                forcedRebakeIndices = setOf(BakedTextureLayer.UPPER.bakeIndex),
                isWearableSave = true,
                persistedAfterUpload = true,
            ),
        )
        assertEquals(replacementJob, superseded)
        replacementJob.cancel()

        val deferredOutcome = tracker.scheduleOrDefer(
            isRebake = false,
            forcedRebakeIndices = setOf(BakedTextureLayer.LOWER.bakeIndex),
            allowEmptyFastPath = false,
            hasUploadCap = true,
            deferDuringWearableSave = true,
        ) {
            error("Unsolicited sync must be deferred while wearable save is active")
        }
        assertEquals(LegacyBakeTracker.ScheduleOutcome.Deferred, deferredOutcome)
        assertEquals(saveJob, tracker.currentJob())

        // Normal completion pops the deferred sync.
        val completion = tracker.complete(saveJob, wasCancelled = false)
        assertTrue(completion.clearedSelf)
        assertFalse(completion.hasOtherActiveBake)
        assertEquals(
            LegacyBakeTracker.DeferredLegacySync(isRebake = false, forcedRebakeIndices = setOf(BakedTextureLayer.LOWER.bakeIndex)),
            completion.deferredSync,
        )
        assertNull(tracker.currentJob())

        // 3. Cancellation discards any deferred sync.
        val cancelledSaveJob = Job()
        val _ = tracker.installExplicit(
            LegacyBakeTracker.ActiveBakeContext(job = cancelledSaveJob, forcedRebakeIndices = emptySet(), isWearableSave = true),
        )
        val _ = tracker.scheduleOrDefer(
            isRebake = false,
            forcedRebakeIndices = emptySet(),
            allowEmptyFastPath = false,
            hasUploadCap = true,
        ) { error("Must defer") }
        val cancelledCompletion = tracker.complete(cancelledSaveJob, wasCancelled = true)
        assertTrue(cancelledCompletion.clearedSelf)
        assertNull(cancelledCompletion.deferredSync)
    }

    @Test
    fun nonSsaRebakeSkipsUnchangedAgentWearablesUpdateWithoutCancellingOrReusingStaleCache() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val skinTexId = UUID.randomUUID()
        val universalAssetId = UUID.randomUUID()
        val universalTexId = UUID.randomUUID()
        val staleCacheByIndex = BakedTextureLayer.entries.associate { it.bakeIndex to UUID.randomUUID() }

        val skinWearable = WornWearable(WearableType.SKIN, UUID.randomUUID(), skinAssetId, "Base Skin")
        val universalWearable = WornWearable(WearableType.UNIVERSAL, UUID.randomUUID(), universalAssetId, "Universal Layer")
        val wornList = listOf(skinWearable, universalWearable)

        val skinText = """
            LLWearable version 22
            Base Skin
            type 1
            textures 3
            ${AvatarTextureSlots.HEAD_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.UPPER_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.LOWER_BODYPAINT} $skinTexId
        """.trimIndent().toByteArray()
        val universalText = """
            LLWearable version 22
            Universal Layer
            type 15
            textures 11
            ${AvatarTextureSlots.HEAD_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.UPPER_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.LOWER_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.SKIRT_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.HAIR_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.EYES_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.LEFT_ARM_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.LEFT_LEG_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.AUX1_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.AUX2_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.AUX3_UNIVERSAL_TATTOO} $universalTexId
        """.trimIndent().toByteArray()
        val j2kBytes = solidJ2k(210, 175, 145)

        val uploadedAssets = CopyOnWriteArrayList<UUID>()
        val http = buildNonSsaHttp(
            seedUrl = "http://127.0.0.1/seed",
            uploadBakedCap = "http://127.0.0.1/cap/upload-baked",
            uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx",
            viewerAssetCap = "http://127.0.0.1/cap/viewer-asset",
            getTextureCap = "http://127.0.0.1/cap/get-texture",
            assets = mapOf(
                "bodypart_id=$skinAssetId" to skinText,
                "clothing_id=$universalAssetId" to universalText,
                "texture_id=$skinTexId" to j2kBytes,
                "texture_id=$universalTexId" to j2kBytes,
            ),
            uploadedAssets = uploadedAssets,
        )

        val serialCounter = AtomicInteger(1)
        NonSsaRebakeSim(
            onWearablesRequest = { sim ->
                sim.sendWearablesUpdate(serialCounter.incrementAndGet().toLong(), wornList)
            },
            onCachedTexture = { sim, serial, items ->
                val entries = items.map { (idx, _) ->
                    Incoming.CachedTextureEntry(
                        textureIndex = idx,
                        textureId = staleCacheByIndex.getValue(idx),
                        hostName = "sim.opensim.test",
                    )
                }
                sim.send(Messages.agentCachedTextureResponse(sim.agent, sim.sessionId, serial, entries))
            },
        ).use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.wearablesSynced.awaitState(what = "initial wearables synced") { it }
                sim.activitySignal.awaitCondition(what = "initial non-SSA appearance sync") {
                    sim.appearancePackets.isNotEmpty()
                }
                val _ = session.appearanceSyncState.awaitState(what = "initial sync succeeded") {
                    it is AppearanceSyncState.Succeeded
                }

                val wearablesReqBefore = sim.wearablesRequests.get()
                val cachedQueriesBefore = sim.cachedTextureQueries.size
                val appearanceBefore = sim.appearancePackets.size
                val uploadsBefore = uploadedAssets.size

                session.rebakeAvatarTextures()

                sim.activitySignal.awaitCondition(what = "manual rebake AgentSetAppearance") {
                    sim.appearancePackets.size > appearanceBefore
                }
                val _ = session.appearanceSyncState.awaitState(what = "manual rebake succeeded") {
                    it is AppearanceSyncState.Succeeded &&
                        it.outcome == AppearanceSyncSuccessReason.SyncedToGrid
                }

                assertTrue("Manual rebake must send AgentWearablesRequest", sim.wearablesRequests.get() > wearablesReqBefore)
                assertEquals(
                    "Unchanged AgentWearablesUpdate reply must not trigger a replacement bake",
                    cachedQueriesBefore + 1,
                    sim.cachedTextureQueries.size,
                )
                assertEquals(
                    "Manual rebake must complete in a single AgentSetAppearance",
                    appearanceBefore + 1,
                    sim.appearancePackets.size,
                )
                assertEquals(
                    "All 11 forced layers must be freshly uploaded instead of reusing stale cache",
                    uploadsBefore + BakedTextureLayer.entries.size,
                    uploadedAssets.size,
                )

                val te = TextureEntry.parse(sim.appearancePackets.last().textureEntry)
                assertNotNull(te)
                for (layer in BakedTextureLayer.entries) {
                    val texId = te!!.face(layer.textureEntrySlot).textureId
                    assertFalse(
                        "Layer ${layer.name} must not reuse stale cached texture",
                        texId == staleCacheByIndex[layer.bakeIndex],
                    )
                    assertTrue(
                        "Layer ${layer.name} must use a newly uploaded baked texture",
                        texId in uploadedAssets.drop(uploadsBefore),
                    )
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun nonSsaRebakePreservesAllForcedIndicesWhenChangedAgentWearablesUpdateArrivesMidBake() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val skinTexId = UUID.randomUUID()
        val universalAssetId = UUID.randomUUID()
        val universalTexId = UUID.randomUUID()
        val shirtAssetId = UUID.randomUUID()
        val shirtTexId = UUID.randomUUID()
        val staleCacheByIndex = BakedTextureLayer.entries.associate { it.bakeIndex to UUID.randomUUID() }

        val skinWearable = WornWearable(WearableType.SKIN, UUID.randomUUID(), skinAssetId, "Base Skin")
        val universalWearable = WornWearable(WearableType.UNIVERSAL, UUID.randomUUID(), universalAssetId, "Universal")
        val shirtWearable = WornWearable(WearableType.SHIRT, UUID.randomUUID(), shirtAssetId, "Mid-Bake Shirt")
        val initialWorn = listOf(skinWearable, universalWearable)
        val updatedWorn = listOf(skinWearable, universalWearable, shirtWearable)

        val skinText = """
            LLWearable version 22
            Base Skin
            type 1
            textures 3
            ${AvatarTextureSlots.HEAD_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.UPPER_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.LOWER_BODYPAINT} $skinTexId
        """.trimIndent().toByteArray()
        val universalText = """
            LLWearable version 22
            Universal
            type 15
            textures 11
            ${AvatarTextureSlots.HEAD_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.UPPER_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.LOWER_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.SKIRT_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.HAIR_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.EYES_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.LEFT_ARM_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.LEFT_LEG_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.AUX1_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.AUX2_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.AUX3_UNIVERSAL_TATTOO} $universalTexId
        """.trimIndent().toByteArray()
        val shirtText = """
            LLWearable version 22
            Mid-Bake Shirt
            type 4
            textures 1
            ${AvatarTextureSlots.UPPER_SHIRT} $shirtTexId
        """.trimIndent().toByteArray()
        val j2kBytes = solidJ2k(180, 120, 90)

        val uploadedAssets = CopyOnWriteArrayList<UUID>()
        val http = buildNonSsaHttp(
            seedUrl = "http://127.0.0.1/seed",
            uploadBakedCap = "http://127.0.0.1/cap/upload-baked",
            uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx",
            viewerAssetCap = "http://127.0.0.1/cap/viewer-asset",
            getTextureCap = "http://127.0.0.1/cap/get-texture",
            assets = mapOf(
                "bodypart_id=$skinAssetId" to skinText,
                "clothing_id=$universalAssetId" to universalText,
                "clothing_id=$shirtAssetId" to shirtText,
                "texture_id=$skinTexId" to j2kBytes,
                "texture_id=$universalTexId" to j2kBytes,
                "texture_id=$shirtTexId" to j2kBytes,
            ),
            uploadedAssets = uploadedAssets,
        )

        val serialCounter = AtomicInteger(1)
        val injectChangedWearablesOnNextCacheQuery = java.util.concurrent.atomic.AtomicBoolean(false)
        NonSsaRebakeSim(
            onWearablesRequest = { sim ->
                if (serialCounter.get() == 1) {
                    sim.sendWearablesUpdate(serialCounter.incrementAndGet().toLong(), initialWorn)
                }
            },
            onCachedTexture = { sim, serial, items ->
                if (injectChangedWearablesOnNextCacheQuery.compareAndSet(true, false)) {
                    // Simulate a genuine mid-bake wearable change arriving while the forced rebake is running.
                    sim.sendWearablesUpdate(serialCounter.incrementAndGet().toLong(), updatedWorn)
                }
                val entries = items.map { (idx, _) ->
                    Incoming.CachedTextureEntry(
                        textureIndex = idx,
                        textureId = staleCacheByIndex.getValue(idx),
                        hostName = "sim.opensim.test",
                    )
                }
                sim.send(Messages.agentCachedTextureResponse(sim.agent, sim.sessionId, serial, entries))
            },
        ).use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.wearablesSynced.awaitState(what = "initial wearables synced") { it }
                sim.activitySignal.awaitCondition(what = "initial sync") { sim.appearancePackets.isNotEmpty() }
                val _ = session.appearanceSyncState.awaitState(what = "initial sync done") { it is AppearanceSyncState.Succeeded }

                val appearanceBefore = sim.appearancePackets.size
                val uploadsBefore = uploadedAssets.size
                injectChangedWearablesOnNextCacheQuery.set(true)

                session.rebakeAvatarTextures()

                val _ = session.wornWearables.awaitState(what = "mid-bake shirt applied") {
                    it[WearableType.SHIRT]?.any { w -> w.itemId == shirtWearable.itemId } == true
                }
                sim.activitySignal.awaitCondition(what = "replacement rebake AgentSetAppearance") {
                    sim.appearancePackets.size > appearanceBefore &&
                        session.legacyBakeTracker.currentJob() == null &&
                        session.appearanceSyncState.value is AppearanceSyncState.Succeeded
                }

                val finalTe = TextureEntry.parse(sim.appearancePackets.last().textureEntry)
                assertNotNull(finalTe)
                val freshUploads = uploadedAssets.drop(uploadsBefore).toSet()
                for (layer in BakedTextureLayer.entries) {
                    val texId = finalTe!!.face(layer.textureEntrySlot).textureId
                    assertFalse(
                        "Replacement bake must still exclude forced layer ${layer.name} from stale cache",
                        texId == staleCacheByIndex[layer.bakeIndex],
                    )
                    assertTrue(
                        "Replacement bake layer ${layer.name} must come from a fresh upload",
                        texId in freshUploads,
                    )
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun nonSsaWearableSavePreservesVisualParamsOverrideAndDefersIncomingWearablesUpdate() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val skinTexId = UUID.randomUUID()
        val shirtAssetId = UUID.randomUUID()
        val shirtTexId = UUID.randomUUID()

        val skinWearable = WornWearable(WearableType.SKIN, UUID.randomUUID(), skinAssetId, "Base Skin")
        val shirtWearable = WornWearable(WearableType.SHIRT, UUID.randomUUID(), shirtAssetId, "Server Shirt")
        val initialWorn = listOf(skinWearable)
        val serverChangedWorn = listOf(skinWearable, shirtWearable)

        val skinText = """
            LLWearable version 22
            Base Skin
            type 1
            textures 1
            ${AvatarTextureSlots.UPPER_BODYPAINT} $skinTexId
        """.trimIndent().toByteArray()
        val shirtText = """
            LLWearable version 22
            Server Shirt
            type 4
            textures 1
            ${AvatarTextureSlots.UPPER_SHIRT} $shirtTexId
        """.trimIndent().toByteArray()
        val j2kBytes = solidJ2k(160, 140, 120)

        val uploadedAssets = CopyOnWriteArrayList<UUID>()
        val http = buildNonSsaHttp(
            seedUrl = "http://127.0.0.1/seed",
            uploadBakedCap = "http://127.0.0.1/cap/upload-baked",
            uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx",
            viewerAssetCap = "http://127.0.0.1/cap/viewer-asset",
            getTextureCap = "http://127.0.0.1/cap/get-texture",
            assets = mapOf(
                "bodypart_id=$skinAssetId" to skinText,
                "clothing_id=$shirtAssetId" to shirtText,
                "texture_id=$skinTexId" to j2kBytes,
                "texture_id=$shirtTexId" to j2kBytes,
            ),
            uploadedAssets = uploadedAssets,
        )

        val serialCounter = AtomicInteger(1)
        val pauseSaveBakeGate = CompletableDeferred<Unit>()
        val saveBakeReachedCacheQuery = CompletableDeferred<Pair<NonSsaRebakeSim, Pair<Int, List<Pair<Int, UUID>>>>>()
        val holdNextCacheResponse = java.util.concurrent.atomic.AtomicBoolean(false)

        NonSsaRebakeSim(
            onWearablesRequest = { sim ->
                if (serialCounter.get() == 1) {
                    sim.sendWearablesUpdate(serialCounter.incrementAndGet().toLong(), initialWorn)
                }
            },
            onCachedTexture = { sim, serial, items ->
                if (holdNextCacheResponse.compareAndSet(true, false)) {
                    val _ = saveBakeReachedCacheQuery.complete(sim to (serial to items))
                } else {
                    val entries = items.map { (idx, _) ->
                        Incoming.CachedTextureEntry(idx, Messages.NULL_UUID, "sim.opensim.test")
                    }
                    sim.send(Messages.agentCachedTextureResponse(sim.agent, sim.sessionId, serial, entries))
                }
            },
        ).use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.wearablesSynced.awaitState(what = "initial wearables synced") { it }
                sim.activitySignal.awaitCondition(what = "initial sync") { sim.appearancePackets.isNotEmpty() }
                val _ = session.appearanceSyncState.awaitState(what = "initial sync done") { it is AppearanceSyncState.Succeeded }

                val observedStates = CopyOnWriteArrayList<AppearanceSyncState>()
                val stateCollector = scope.launch(Dispatchers.Unconfined) {
                    session.appearanceSyncState.collect { observedStates += it }
                }

                val customVisualParams = VisualParams.defaultParams().apply {
                    this[0] = 211.toByte()
                    this[1] = 77.toByte()
                }
                val appearanceBefore = sim.appearancePackets.size
                holdNextCacheResponse.set(true)

                val saveBakeJob = session.launchTrackedLegacyBake(
                    forcedRebakeIndices = setOf(BakedTextureLayer.UPPER.bakeIndex),
                    visualParamsOverride = customVisualParams,
                    bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                    successOutcome = AppearanceSyncSuccessReason.SavedAndSyncedShape,
                    persistedAfterUpload = true,
                )

                val (capturedSim, serialAndItems) = saveBakeReachedCacheQuery.await()

                // Inject a genuinely changed AgentWearablesUpdate while the wearable save bake is in flight.
                capturedSim.sendWearablesUpdate(serialCounter.incrementAndGet().toLong(), serverChangedWorn)
                val _ = session.wornWearables.awaitState(what = "server shirt applied during save") {
                    it[WearableType.SHIRT]?.any { w -> w.itemId == shirtWearable.itemId } == true
                }

                assertFalse("Incoming AgentWearablesUpdate must NOT cancel an active wearable save bake", saveBakeJob.isCancelled)

                // Release the paused AgentCachedTextureResponse so the wearable save bake finishes.
                val (heldSerial, heldItems) = serialAndItems
                val heldEntries = heldItems.map { (idx, _) ->
                    Incoming.CachedTextureEntry(idx, Messages.NULL_UUID, "sim.opensim.test")
                }
                capturedSim.send(Messages.agentCachedTextureResponse(capturedSim.agent, capturedSim.sessionId, heldSerial, heldEntries))
                val _ = pauseSaveBakeGate.complete(Unit)

                saveBakeJob.join()
                assertFalse("Wearable save bake must complete without cancellation", saveBakeJob.isCancelled)

                // Wait for the deferred unsolicited sync to also finish so both appearance packets are observed.
                sim.activitySignal.awaitCondition(what = "save bake + deferred sync appearance packets") {
                    sim.appearancePackets.size >= appearanceBefore + 2
                }

                val saveAppearance = sim.appearancePackets[appearanceBefore]
                assertArrayEquals(
                    "Wearable save bake must preserve visualParamsOverride",
                    customVisualParams,
                    saveAppearance.visualParams,
                )
                assertTrue(
                    "Wearable save must emit Succeeded(SavedAndSyncedShape) terminal state",
                    observedStates.any {
                        it is AppearanceSyncState.Succeeded && it.outcome == AppearanceSyncSuccessReason.SavedAndSyncedShape
                    },
                )
                stateCollector.cancel()
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun trackerDefersRebakesAndForcedIndicesDuringWearableSaveAndPreservesTerminalState() = runBlocking {
        val tracker = LegacyBakeTracker()
        val headIdx = BakedTextureLayer.HEAD.bakeIndex
        val upperIdx = BakedTextureLayer.UPPER.bakeIndex
        val lowerIdx = BakedTextureLayer.LOWER.bakeIndex

        // 1. Active wearable save defers simulator forced-layer rebakes AND manual full rebakes by default.
        val saveJob = Job()
        val _ = tracker.installExplicit(
            LegacyBakeTracker.ActiveBakeContext(
                job = saveJob,
                forcedRebakeIndices = setOf(upperIdx),
                isWearableSave = true,
                persistedAfterUpload = true,
            ),
        )

        val simRebakeOutcome = tracker.scheduleOrDefer(
            isRebake = false,
            forcedRebakeIndices = setOf(headIdx),
            allowEmptyFastPath = false,
            hasUploadCap = true,
        ) { error("Simulator RebakeAvatarTextures must be deferred during wearable save") }
        assertEquals(LegacyBakeTracker.ScheduleOutcome.Deferred, simRebakeOutcome)

        val manualRebakeOutcome = tracker.scheduleOrDefer(
            isRebake = true,
            forcedRebakeIndices = setOf(lowerIdx, headIdx),
            allowEmptyFastPath = false,
            hasUploadCap = true,
        ) { error("Manual rebakeAvatarTextures must be deferred during wearable save") }
        assertEquals(LegacyBakeTracker.ScheduleOutcome.Deferred, manualRebakeOutcome)
        assertEquals(saveJob, tracker.currentJob())

        // Normal completion pops the coalesced deferred rebake with unioned forced indices.
        val completion = tracker.complete(saveJob, wasCancelled = false)
        assertTrue(completion.clearedSelf)
        assertFalse(completion.hasOtherActiveBake)
        assertEquals(
            LegacyBakeTracker.DeferredLegacySync(
                isRebake = true,
                forcedRebakeIndices = setOf(headIdx, lowerIdx),
            ),
            completion.deferredSync,
        )

        // 2. Cancelled wearable save discards deferred sync and does NOT leak it to a later non-save bake.
        val cancelledSaveJob = Job()
        val _ = tracker.installExplicit(
            LegacyBakeTracker.ActiveBakeContext(job = cancelledSaveJob, forcedRebakeIndices = emptySet(), isWearableSave = true),
        )
        val _ = tracker.scheduleOrDefer(
            isRebake = true,
            forcedRebakeIndices = setOf(upperIdx),
            allowEmptyFastPath = false,
            hasUploadCap = true,
        ) { error("Must defer during wearable save") }
        val cancelledCompletion = tracker.complete(cancelledSaveJob, wasCancelled = true)
        assertTrue(cancelledCompletion.clearedSelf)
        assertNull(cancelledCompletion.deferredSync)

        val laterRegularJob = Job()
        val regularOutcome = tracker.scheduleOrDefer(
            isRebake = false,
            forcedRebakeIndices = emptySet(),
            allowEmptyFastPath = false,
            hasUploadCap = true,
        ) { effective ->
            LegacyBakeTracker.ActiveBakeContext(job = laterRegularJob, forcedRebakeIndices = effective, isWearableSave = false)
        }
        assertTrue(regularOutcome is LegacyBakeTracker.ScheduleOutcome.Start)
        val laterCompletion = tracker.complete(laterRegularJob, wasCancelled = false)
        assertNull("Cancelled save's deferred rebake must not leak to later bakes", laterCompletion.deferredSync)

        // 3. createTrackedBakeContext records its own Succeeded / Failed(persisted = true) terminalState
        // even when onDeferredSync immediately overwrites shared state back to Baking.
        val scope = CoroutineScope(SupervisorJob())
        try {
            val mutex = Mutex()
            val sharedState = AtomicReference<AppearanceSyncState>(AppearanceSyncState.Idle)
            val deferredDispatched = CopyOnWriteArrayList<LegacyBakeTracker.DeferredLegacySync>()

            val successCtx = tracker.createTrackedBakeContext(
                scope = scope,
                legacyBakeMutex = mutex,
                forcedRebakeIndices = setOf(upperIdx),
                bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                successOutcome = AppearanceSyncSuccessReason.SavedAndSyncedShape,
                persistedAfterUpload = true,
                onState = { sharedState.set(it) },
                hasActiveSaveJob = { true },
                runBake = {
                    val outcome = tracker.scheduleOrDefer(
                        isRebake = true,
                        forcedRebakeIndices = setOf(lowerIdx),
                        allowEmptyFastPath = false,
                        hasUploadCap = true,
                    ) { error("Must defer while save bake runs") }
                    assertEquals(LegacyBakeTracker.ScheduleOutcome.Deferred, outcome)
                },
                onDeferredSync = { deferred ->
                    deferredDispatched += deferred
                    sharedState.set(AppearanceSyncState.Baking(AppearanceBakeStage.REQUESTING_GRID_BAKE))
                },
            )
            val _ = tracker.installExplicit(successCtx)
            val _ = successCtx.job.start()
            successCtx.job.join()

            assertEquals(
                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape),
                successCtx.terminalState.await(),
            )
            assertTrue(
                "Shared state was immediately overwritten by deferred rebake",
                sharedState.get() is AppearanceSyncState.Baking,
            )
            assertEquals(
                listOf(LegacyBakeTracker.DeferredLegacySync(isRebake = true, forcedRebakeIndices = setOf(lowerIdx))),
                deferredDispatched,
            )

            // Post-upload failure still exposes Failed(persisted = true) even when deferred rebake transitions shared state to Baking.
            val failCtx = tracker.createTrackedBakeContext(
                scope = scope,
                legacyBakeMutex = mutex,
                forcedRebakeIndices = setOf(upperIdx),
                bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                successOutcome = AppearanceSyncSuccessReason.SavedAndSyncedShape,
                persistedAfterUpload = true,
                onState = { sharedState.set(it) },
                hasActiveSaveJob = { true },
                runBake = {
                    val _ = tracker.scheduleOrDefer(
                        isRebake = false,
                        forcedRebakeIndices = setOf(headIdx),
                        allowEmptyFastPath = false,
                        hasUploadCap = true,
                    ) { error("Must defer while save bake runs") }
                    throw IOException("bake upload failed")
                },
                onDeferredSync = {
                    sharedState.set(AppearanceSyncState.Baking(AppearanceBakeStage.REQUESTING_GRID_BAKE))
                },
            )
            val _ = tracker.installExplicit(failCtx)
            val _ = failCtx.job.start()
            failCtx.job.join()

            val failTerminal = failCtx.terminalState.await()
            assertTrue("Expected Failed terminalState, got $failTerminal", failTerminal is AppearanceSyncState.Failed)
            assertTrue("Post-upload failure must preserve persisted = true", (failTerminal as AppearanceSyncState.Failed).persisted)
            assertTrue(sharedState.get() is AppearanceSyncState.Baking)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun nonSsaHandleRebakeAvatarTexturesAndManualRebakeDeferBehindWearableSave() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val skinTexId = UUID.randomUUID()
        val universalAssetId = UUID.randomUUID()
        val universalTexId = UUID.randomUUID()
        val staleCacheByIndex = BakedTextureLayer.entries.associate { it.bakeIndex to UUID.randomUUID() }

        val skinWearable = WornWearable(WearableType.SKIN, UUID.randomUUID(), skinAssetId, "Base Skin")
        val universalWearable = WornWearable(WearableType.UNIVERSAL, UUID.randomUUID(), universalAssetId, "Universal Layer")
        val wornList = listOf(skinWearable, universalWearable)

        val skinText = """
            LLWearable version 22
            Base Skin
            type 1
            textures 3
            ${AvatarTextureSlots.HEAD_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.UPPER_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.LOWER_BODYPAINT} $skinTexId
        """.trimIndent().toByteArray()
        val universalText = """
            LLWearable version 22
            Universal Layer
            type 15
            textures 11
            ${AvatarTextureSlots.HEAD_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.UPPER_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.LOWER_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.SKIRT_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.HAIR_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.EYES_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.LEFT_ARM_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.LEFT_LEG_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.AUX1_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.AUX2_UNIVERSAL_TATTOO} $universalTexId
            ${AvatarTextureSlots.AUX3_UNIVERSAL_TATTOO} $universalTexId
        """.trimIndent().toByteArray()
        val j2kBytes = solidJ2k(200, 165, 135)

        val uploadedAssets = CopyOnWriteArrayList<UUID>()
        val http = buildNonSsaHttp(
            seedUrl = "http://127.0.0.1/seed",
            uploadBakedCap = "http://127.0.0.1/cap/upload-baked",
            uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx",
            viewerAssetCap = "http://127.0.0.1/cap/viewer-asset",
            getTextureCap = "http://127.0.0.1/cap/get-texture",
            assets = mapOf(
                "bodypart_id=$skinAssetId" to skinText,
                "clothing_id=$universalAssetId" to universalText,
                "texture_id=$skinTexId" to j2kBytes,
                "texture_id=$universalTexId" to j2kBytes,
            ),
            uploadedAssets = uploadedAssets,
        )

        val serialCounter = AtomicInteger(1)
        val holdNextCacheResponse = AtomicBoolean(false)
        val saveBakeReachedCacheQuery = CompletableDeferred<Pair<NonSsaRebakeSim, Pair<Int, List<Pair<Int, UUID>>>>>()

        NonSsaRebakeSim(
            onWearablesRequest = { sim ->
                sim.sendWearablesUpdate(serialCounter.incrementAndGet().toLong(), wornList)
            },
            onCachedTexture = { sim, serial, items ->
                if (holdNextCacheResponse.compareAndSet(true, false)) {
                    val _ = saveBakeReachedCacheQuery.complete(sim to (serial to items))
                } else {
                    val entries = items.map { (idx, _) ->
                        Incoming.CachedTextureEntry(idx, staleCacheByIndex.getValue(idx), "sim.opensim.test")
                    }
                    sim.send(Messages.agentCachedTextureResponse(sim.agent, sim.sessionId, serial, entries))
                }
            },
        ).use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.wearablesSynced.awaitState(what = "initial wearables synced") { it }
                sim.activitySignal.awaitCondition(what = "initial sync") { sim.appearancePackets.isNotEmpty() }
                val _ = session.appearanceSyncState.awaitState(what = "initial sync done") { it is AppearanceSyncState.Succeeded }

                val observedStates = CopyOnWriteArrayList<AppearanceSyncState>()
                val stateCollector = scope.launch(Dispatchers.Unconfined) {
                    session.appearanceSyncState.collect { observedStates += it }
                }

                val customVisualParams = VisualParams.defaultParams().apply {
                    this[0] = 199.toByte()
                    this[1] = 88.toByte()
                }
                val appearanceBefore = sim.appearancePackets.size
                val wearablesReqBefore = sim.wearablesRequests.get()
                holdNextCacheResponse.set(true)

                val saveBakeCtx = session.launchTrackedLegacyBakeContext(
                    forcedRebakeIndices = setOf(BakedTextureLayer.UPPER.bakeIndex),
                    visualParamsOverride = customVisualParams,
                    bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                    successOutcome = AppearanceSyncSuccessReason.SavedAndSyncedShape,
                    persistedAfterUpload = true,
                )

                val (capturedSim, serialAndItems) = saveBakeReachedCacheQuery.await()

                // Trigger both simulator RebakeAvatarTextures and manual rebakeAvatarTextures while the save bake is in flight.
                session.handleRebakeAvatarTextures(staleCacheByIndex.getValue(BakedTextureLayer.HEAD.bakeIndex))
                session.rebakeAvatarTextures()

                assertFalse("handleRebakeAvatarTextures/rebakeAvatarTextures must NOT cancel an active wearable save bake", saveBakeCtx.job.isCancelled)
                assertEquals(
                    "Deferred manual rebake must NOT send AgentWearablesRequest while wearable save is still active",
                    wearablesReqBefore,
                    sim.wearablesRequests.get(),
                )

                val uploadsBeforeDeferred = uploadedAssets.size

                // Release the paused AgentCachedTextureResponse so the wearable save bake finishes and dispatches the deferred rebake.
                val (heldSerial, heldItems) = serialAndItems
                val heldEntries = heldItems.map { (idx, _) ->
                    Incoming.CachedTextureEntry(idx, staleCacheByIndex.getValue(idx), "sim.opensim.test")
                }
                capturedSim.send(Messages.agentCachedTextureResponse(capturedSim.agent, capturedSim.sessionId, heldSerial, heldEntries))

                saveBakeCtx.job.join()
                assertFalse("Wearable save bake must finish without cancellation", saveBakeCtx.job.isCancelled)
                assertEquals(
                    "Wearable save bake must preserve its own Succeeded(SavedAndSyncedShape) terminalState",
                    AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape),
                    saveBakeCtx.terminalState.await(),
                )

                // Wait for both the save bake packet and the deferred manual rebake packet to be sent.
                sim.activitySignal.awaitCondition(what = "save bake + deferred rebake AgentSetAppearance") {
                    sim.appearancePackets.size >= appearanceBefore + 2 &&
                        session.legacyBakeTracker.currentJob() == null &&
                        session.appearanceSyncState.value is AppearanceSyncState.Succeeded
                }

                assertTrue(
                    "Deferred manual rebake must send AgentWearablesRequest after wearable save completes",
                    sim.wearablesRequests.get() > wearablesReqBefore,
                )

                val saveAppearance = sim.appearancePackets[appearanceBefore]
                assertArrayEquals(
                    "Wearable save bake must preserve visualParamsOverride",
                    customVisualParams,
                    saveAppearance.visualParams,
                )

                val deferredRebakeTe = TextureEntry.parse(sim.appearancePackets.last().textureEntry)
                assertNotNull(deferredRebakeTe)
                val freshUploads = uploadedAssets.drop(uploadsBeforeDeferred).toSet()
                for (layer in BakedTextureLayer.entries) {
                    val texId = deferredRebakeTe!!.face(layer.textureEntrySlot).textureId
                    assertFalse(
                        "Deferred rebake layer ${layer.name} must not reuse stale cached texture",
                        texId == staleCacheByIndex[layer.bakeIndex],
                    )
                    assertTrue(
                        "Deferred rebake layer ${layer.name} must come from a fresh upload",
                        texId in freshUploads,
                    )
                }
                assertTrue(
                    "Wearable save must emit Succeeded(SavedAndSyncedShape)",
                    observedStates.any {
                        it is AppearanceSyncState.Succeeded && it.outcome == AppearanceSyncSuccessReason.SavedAndSyncedShape
                    },
                )
                stateCollector.cancel()
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun launchNonSsaSaveResponders(
        sim: FakeSim,
        scope: CoroutineScope,
        secureId: UUID,
        onUploaded: (UUID, ByteArray) -> Unit,
        onCachedTexture: (serial: Int, items: List<Pair<Int, UUID>>) -> Unit,
    ): List<Job> {
        var handledUploads = 0
        val uploadJob = scope.launch {
            var nextXferId = 9801L
            while (true) {
                val req = sim.awaitStateUntilCancelled { s ->
                    s.packets.filter { it.first == Msg.AssetUploadRequest }.getOrNull(handledUploads)
                }
                val idx = handledUploads++
                val r = WireReader(req.second)
                val txId = r.uuid()
                val assetType = r.u8()
                val _ = r.bool()
                val _ = r.bool()
                val inlineData = r.bin2()
                val expectedAsset = UdpAssetUploader.deriveAssetId(txId, secureId)
                val receivedBytes = if (inlineData.isNotEmpty()) {
                    inlineData
                } else {
                    val xferId = nextXferId++
                    sim.inject(
                        Messages.requestXfer(
                            xferId = xferId,
                            filename = "",
                            filePath = 0,
                            deleteOnCompletion = false,
                            useBigPackets = false,
                            vFileId = expectedAsset,
                            vFileType = assetType,
                        ),
                    )
                    val out = ByteArrayOutputStream()
                    var nextPkt = 0
                    while (true) {
                        val pkt = sim.awaitState(what = "SendXferPacket $xferId#$nextPkt") { s ->
                            s.packets.asSequence()
                                .filter { it.first == Msg.SendXferPacket }
                                .map { Messages.parse(Msg.SendXferPacket, it.second) as Incoming.SendXferPacket }
                                .firstOrNull { it.xferId == xferId && it.packetNum == nextPkt }
                        }
                        if (pkt.packetNum == 0) out.write(pkt.data, 4, pkt.data.size - 4) else out.write(pkt.data)
                        sim.inject(Messages.confirmXferPacket(xferId, pkt.packetNum.toLong()))
                        if (pkt.isLastPacket) break
                        nextPkt++
                    }
                    out.toByteArray()
                }
                onUploaded(expectedAsset, receivedBytes)
                val minUpdateCount = sim.packets.count { it.first == Msg.UpdateInventoryItem }
                sim.inject(Outgoing(Msg.AssetUploadComplete, WireWriter().uuid(expectedAsset).u8(assetType).bool(true).toByteArray(), true))
                val updatePkt = sim.awaitState(what = "UpdateInventoryItem #$idx") { s ->
                    s.packets.filter { it.first == Msg.UpdateInventoryItem }.getOrNull(minUpdateCount)
                }
                sim.inject(buildUpdateCreateInventoryItemConfirmation(sim.agent, updatePkt.second, expectedAsset))
            }
        }
        var handledCreates = 0
        val createJob = scope.launch {
            while (true) {
                val pkt = sim.awaitStateUntilCancelled { s ->
                    s.packets.filter { it.first == Msg.CreateInventoryItem }.getOrNull(handledCreates)
                }
                handledCreates++
                val created = parseCreateInventoryItem(pkt.second)
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = created.transactionId,
                        callbackId = created.callbackId,
                        item = InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = created.folderId,
                            name = created.name,
                            assetType = created.assetType,
                            invType = created.invType,
                            description = created.description,
                            assetId = null,
                            flags = created.wearableType,
                            creatorId = sim.agent,
                            ownerId = sim.agent,
                            baseMask = InventoryItem.PERM_ALL,
                            ownerMask = InventoryItem.PERM_ALL,
                            nextOwnerMask = created.nextOwnerMask,
                        ),
                    ),
                )
            }
        }
        var handledLinks = 0
        val linkJob = scope.launch {
            while (true) {
                val pkt = sim.awaitStateUntilCancelled { s ->
                    s.packets.filter { it.first == Msg.LinkInventoryItem }.getOrNull(handledLinks)
                }
                handledLinks++
                val r = WireReader(pkt.second)
                val _ = r.uuid() // AgentID
                val _ = r.uuid() // SessionID
                val callbackId = r.u32()
                val folderId = r.uuid()
                val txId = r.uuid()
                val oldItemId = r.uuid()
                val assetType = r.s8()
                val invType = r.s8()
                val name = r.str1()
                val desc = r.str1()
                sim.inject(
                    encodeUpdateCreateInventoryItem(
                        agentId = sim.agent,
                        transactionId = txId,
                        callbackId = callbackId,
                        item = InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderId,
                            name = name,
                            assetType = assetType,
                            invType = invType,
                            description = desc,
                            assetId = oldItemId,
                            flags = 0,
                            creatorId = sim.agent,
                            ownerId = sim.agent,
                            baseMask = InventoryItem.PERM_ALL,
                            ownerMask = InventoryItem.PERM_ALL,
                            nextOwnerMask = InventoryItem.PERM_ALL,
                        ),
                    ),
                )
            }
        }
        var handledCached = 0
        val cachedJob = scope.launch {
            while (true) {
                val pkt = sim.awaitStateUntilCancelled { s ->
                    s.packets.filter { it.first == Msg.AgentCachedTexture }.getOrNull(handledCached)
                }
                handledCached++
                val r = WireReader(pkt.second)
                val _ = r.uuid()
                val _ = r.uuid()
                val serial = r.s32()
                val count = r.u8()
                val items = List(count) {
                    val hash = r.uuid()
                    val idx = r.u8()
                    idx to hash
                }
                onCachedTexture(serial, items)
            }
        }
        return listOf(uploadJob, createJob, linkJob, cachedJob)
    }

    @Test
    fun nonSsaWearableSaveCallersSucceedAndClearDirtySlotsWhenDeferredRebakeFollowsImmediately() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val bodyPartsId = UUID.randomUUID()
        val clothingId = UUID.randomUUID()
        val secureId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()

        val shapeItemId = UUID.randomUUID()
        val shapeAssetId = UUID.randomUUID()
        val shirtItemId = UUID.randomUUID()
        val shirtAssetId = UUID.randomUUID()
        val shirtTexId = UUID.randomUUID()

        val shapeText = """
            LLWearable version 22
            My Shape
            type 0
            parameters 1
            33 0.5
            textures 0
        """.trimIndent().toByteArray()
        val shirtText = """
            LLWearable version 22
            My Shirt
            type 4
            parameters 0
            textures 1
            ${AvatarTextureSlots.UPPER_SHIRT} $shirtTexId
        """.trimIndent().toByteArray()
        val j2kBytes = solidJ2k(120, 160, 210)

        val storedAssets = ConcurrentHashMap<UUID, ByteArray>().apply {
            put(shapeAssetId, shapeText)
            put(shirtAssetId, shirtText)
            put(shirtTexId, j2kBytes)
        }
        val uploadedBakes = CopyOnWriteArrayList<UUID>()

        val seedUrl = "http://127.0.0.1/seed"
        val uploadBakedCap = "http://127.0.0.1/cap/upload-baked"
        val uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx"
        val viewerAssetCap = "http://127.0.0.1/cap/viewer-asset"
        val getTextureCap = "http://127.0.0.1/cap/get-texture"
        val fetchInvCap = "http://127.0.0.1/cap/fetch-inv"

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                for ((id, bytes) in storedAssets) {
                    if (url.contains(id.toString())) return HttpResponse(200, bytes)
                }
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                seedUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "UploadBakedTexture" to uploadBakedCap,
                            "ViewerAsset" to viewerAssetCap,
                            "GetTexture" to getTextureCap,
                            "FetchInventoryDescendents2" to fetchInvCap,
                        ),
                    ).toByteArray(),
                )

                uploadBakedCap -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("state" to "upload", "uploader" to uploaderUrl)).toByteArray(),
                )

                uploaderUrl -> {
                    val newAsset = UUID.randomUUID()
                    uploadedBakes += newAsset
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "complete", "new_asset" to newAsset)).toByteArray(),
                    )
                }

                fetchInvCap -> {
                    val req = String(body)
                    val folderResponse = when {
                        req.contains(bodyPartsId.toString()) -> mapOf(
                            "folder_id" to bodyPartsId,
                            "version" to 2,
                            "categories" to emptyList<Any>(),
                            "items" to listOf(
                                mapOf(
                                    "item_id" to shapeItemId,
                                    "parent_id" to bodyPartsId,
                                    "name" to "My Shape",
                                    "type" to 13,
                                    "inv_type" to 18,
                                    "asset_id" to shapeAssetId,
                                    "flags" to WearableType.SHAPE.code,
                                    "permissions" to mapOf(
                                        "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                        "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                    ),
                                ),
                            ),
                        )

                        req.contains(clothingId.toString()) -> mapOf(
                            "folder_id" to clothingId,
                            "version" to 2,
                            "categories" to emptyList<Any>(),
                            "items" to listOf(
                                mapOf(
                                    "item_id" to shirtItemId,
                                    "parent_id" to clothingId,
                                    "name" to "My Shirt",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "asset_id" to shirtAssetId,
                                    "flags" to WearableType.SHIRT.code,
                                    "permissions" to mapOf(
                                        "base_mask" to InventoryItem.PERM_ALL.toInt(),
                                        "owner_mask" to InventoryItem.PERM_ALL.toInt(),
                                    ),
                                ),
                            ),
                        )

                        else -> mapOf(
                            "folder_id" to cofId,
                            "version" to 2,
                            "categories" to emptyList<Any>(),
                            "items" to emptyList<Any>(),
                        )
                    }
                    HttpResponse(200, Llsd.toXml(mapOf("folders" to listOf(folderResponse))).toByteArray())
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val deferRebakeOnNextSaveBake = AtomicBoolean(false)
        val holdNextDeferredCache = AtomicBoolean(false)
        val heldDeferredCache = AtomicReference<Pair<Int, List<Pair<Int, UUID>>>?>(null)
        val heldDeferredReady = AtomicReference<CompletableDeferred<Unit>?>(null)

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(fakeHttp, scope, udpLinkReplyTimeoutMs = 2_000L)
            val responders = launchNonSsaSaveResponders(
                sim = sim,
                scope = scope,
                secureId = secureId,
                onUploaded = { id, bytes -> storedAssets[id] = bytes },
                onCachedTexture = { serial, items ->
                    if (deferRebakeOnNextSaveBake.compareAndSet(true, false)) {
                        // Queue a manual rebake while this wearable-save bake is active, and hold the
                        // deferred rebake's cache query so shared appearanceSyncState stays in Baking
                        // when the save caller resumes after syncWearableAppearanceToGrid.
                        holdNextDeferredCache.set(true)
                        session.rebakeAvatarTextures()
                        val entries = items.map { (idx, _) -> Incoming.CachedTextureEntry(idx, Messages.NULL_UUID, "sim.opensim.test") }
                        sim.inject(Messages.agentCachedTextureResponse(sim.agent, sessionId, serial, entries))
                    } else if (holdNextDeferredCache.compareAndSet(true, false)) {
                        heldDeferredCache.set(serial to items)
                        val _ = heldDeferredReady.get()?.complete(Unit)
                    } else {
                        val entries = items.map { (idx, _) -> Incoming.CachedTextureEntry(idx, Messages.NULL_UUID, "sim.opensim.test") }
                        sim.inject(Messages.agentCachedTextureResponse(sim.agent, sessionId, serial, entries))
                    }
                },
            )
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = sessionId.toString(),
                        secureSessionId = secureId.toString(),
                        circuitCode = 8485,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = seedUrl,
                        firstName = "Legacy",
                        lastName = "Saver",
                        regionX = 256000,
                        regionY = 256000,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = rootId.toString(),
                        inventorySkeleton = listOf(
                            InventoryFolder(rootId, null, "My Inventory", 8, 1),
                            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                            InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1),
                            InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                        ),
                        mfaHash = null,
                        raw = emptyMap(),
                    ),
                )
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                sim.inject(
                    Outgoing(
                        Msg.AgentWearablesUpdate,
                        WireWriter()
                            .uuid(sim.agent)
                            .uuid(UUID.randomUUID())
                            .u32(1L)
                            .u8(2)
                            .uuid(shapeItemId).uuid(shapeAssetId).u8(WearableType.SHAPE.code)
                            .uuid(shirtItemId).uuid(shirtAssetId).u8(WearableType.SHIRT.code)
                            .toByteArray(),
                        true,
                    ),
                )
                val _ = session.wornWearables.awaitState(what = "initial wearables") {
                    it[WearableType.SHAPE]?.any { w -> w.itemId == shapeItemId } == true &&
                        it[WearableType.SHIRT]?.any { w -> w.itemId == shirtItemId } == true
                }
                val _ = session.appearanceSyncState.awaitState(what = "initial sync succeeded") {
                    it is AppearanceSyncState.Succeeded
                }
                session.fetchInventoryFolder(bodyPartsId)
                session.fetchInventoryFolder(clothingId)

                suspend fun releaseHeldDeferredRebake() {
                    heldDeferredReady.get()?.await()
                    val held = heldDeferredCache.getAndSet(null)
                    assertNotNull("Expected deferred rebake to reach AgentCachedTexture", held)
                    val (serial, items) = held!!
                    val entries = items.map { (idx, _) -> Incoming.CachedTextureEntry(idx, Messages.NULL_UUID, "sim.opensim.test") }
                    sim.inject(Messages.agentCachedTextureResponse(sim.agent, sessionId, serial, entries))
                    val _ = session.appearanceSyncState.awaitState(what = "deferred rebake succeeded") {
                        it is AppearanceSyncState.Succeeded
                    }
                    session.legacyBakeTracker.currentJob()?.join()
                }

                // 1. saveAndSyncShape
                session.setDirtyAppearanceLayers(setOf(WearableType.SHAPE to shapeItemId))
                heldDeferredReady.set(CompletableDeferred())
                deferRebakeOnNextSaveBake.set(true)
                val saveShapeOk = session.saveAndSyncShape(VisualParams.defaultParams(), saveAsNew = false)
                assertTrue("saveAndSyncShape must return true even when deferred rebake immediately transitions state to Baking", saveShapeOk)
                assertTrue("saveAndSyncShape must clear SHAPE dirty slot", session.dirtyAppearanceLayers.value.none { it.first == WearableType.SHAPE })
                releaseHeldDeferredRebake()

                // 2. saveWornShapeAs
                session.setDirtyAppearanceLayers(setOf(WearableType.SHAPE to shapeItemId))
                heldDeferredReady.set(CompletableDeferred())
                deferRebakeOnNextSaveBake.set(true)
                val newShapeRes = session.saveWornShapeAs("Deferred Rebake Shape Copy", VisualParams.defaultParams())
                assertTrue("saveWornShapeAs must succeed despite immediate deferred rebake: $newShapeRes", newShapeRes is ShapeSaveResult.Success)
                assertTrue("saveWornShapeAs must clear SHAPE dirty slot", session.dirtyAppearanceLayers.value.none { it.first == WearableType.SHAPE })
                releaseHeldDeferredRebake()

                // 3. saveWearableInPlace
                val parsedShirt = LLWearable.parse(String(shirtText))
                session.setDirtyAppearanceLayers(setOf(WearableType.SHIRT to shirtItemId))
                heldDeferredReady.set(CompletableDeferred())
                deferRebakeOnNextSaveBake.set(true)
                val inPlaceAsset = session.saveWearableInPlace(WearableType.SHIRT, parsedShirt, itemId = shirtItemId)
                assertNotNull(inPlaceAsset)
                assertTrue("saveWearableInPlace must clear SHIRT dirty slot despite immediate deferred rebake", session.dirtyAppearanceLayers.value.none { it.first == WearableType.SHIRT })
                releaseHeldDeferredRebake()

                // 4. saveWearableAsCopy
                session.setDirtyAppearanceLayers(setOf(WearableType.SHIRT to shirtItemId))
                heldDeferredReady.set(CompletableDeferred())
                deferRebakeOnNextSaveBake.set(true)
                val copiedShirt = session.saveWearableAsCopy(
                    wearableType = WearableType.SHIRT,
                    wearable = parsedShirt,
                    newName = "Deferred Rebake Shirt Copy",
                    targetFolderId = clothingId,
                    itemId = shirtItemId,
                )
                assertNotNull(copiedShirt)
                assertTrue("saveWearableAsCopy must clear SHIRT dirty slot despite immediate deferred rebake", session.dirtyAppearanceLayers.value.none { it.first == WearableType.SHIRT })
                releaseHeldDeferredRebake()

                // 5. Post-upload bake failure while a rebake was deferred still observes Failed(persisted = true) and clears dirty slots.
                val failNextSaveComposite = AtomicBoolean(true)
                session.legacyBakeCompositeHookForTest = {
                    if (failNextSaveComposite.compareAndSet(true, false)) {
                        throw IOException("Simulated post-upload bake failure")
                    }
                }
                session.setDirtyAppearanceLayers(setOf(WearableType.SHIRT to copiedShirt.itemId))
                heldDeferredReady.set(CompletableDeferred())
                deferRebakeOnNextSaveBake.set(true)
                val failedInPlaceAsset = session.saveWearableInPlace(WearableType.SHIRT, parsedShirt, itemId = copiedShirt.itemId)
                assertNotNull(failedInPlaceAsset)
                assertTrue(
                    "Post-upload bake failure must still observe Failed(persisted = true) and clear SHIRT dirty slot even when deferred rebake follows",
                    session.dirtyAppearanceLayers.value.none { it.first == WearableType.SHIRT },
                )
                session.legacyBakeCompositeHookForTest = null
                releaseHeldDeferredRebake()
            } finally {
                session.legacyBakeCompositeHookForTest = null
                responders.forEach { it.cancel() }
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun trackerEmptyFastPathRequiresPopulatedAppearance() {
        val tracker = LegacyBakeTracker()
        val deferredJob = Job()
        val unpopulatedOutcome = tracker.scheduleOrDefer(
            isRebake = false,
            forcedRebakeIndices = emptySet(),
            allowEmptyFastPath = true,
            hasUploadCap = false,
            hasPopulatedAppearance = false,
        ) { effective ->
            LegacyBakeTracker.ActiveBakeContext(job = deferredJob, forcedRebakeIndices = effective, isWearableSave = false)
        }
        assertTrue(
            "Empty wearables with unpopulated appearance must start a tracked deferred job",
            unpopulatedOutcome is LegacyBakeTracker.ScheduleOutcome.Start,
        )
        assertEquals(deferredJob, tracker.currentJob())

        val populatedOutcome = tracker.scheduleOrDefer(
            isRebake = false,
            forcedRebakeIndices = emptySet(),
            allowEmptyFastPath = true,
            hasUploadCap = false,
            hasPopulatedAppearance = true,
        ) {
            error("Empty wearables with populated appearance must use EmptyFastPath")
        }
        assertEquals(LegacyBakeTracker.ScheduleOutcome.EmptyFastPath(previousJob = deferredJob), populatedOutcome)
        assertNull(tracker.currentJob())
        deferredJob.cancel()
    }

    @Test
    fun emptyWearablesLegacySyncDefersUntilAvatarAppearancePopulatesAndPreservesAppearance() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val http = buildNonSsaHttp(
            seedUrl = "http://127.0.0.1/seed",
            uploadBakedCap = "http://127.0.0.1/cap/upload-baked",
            uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx",
            viewerAssetCap = "http://127.0.0.1/cap/viewer-asset",
            getTextureCap = "http://127.0.0.1/cap/get-texture",
            assets = emptyMap(),
            uploadedAssets = CopyOnWriteArrayList(),
        )
        NonSsaRebakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.capabilitiesSettled.awaitState(what = "caps settled") { it }
                assertTrue("Expected empty wornWearables", session.wornWearables.value.isEmpty())
                assertNull("Expected cleared self appearance", session.scene.avatarAppearance(sim.agent))

                session.scheduleLegacyBake(isRebake = false, forcedRebakeIndices = emptySet())
                val deferredJob = session.legacyBakeTracker.currentJob()
                assertNotNull("Expected tracked deferred legacy sync job", deferredJob)
                yield()
                assertTrue("Deferred sync must remain active while appearance is unpopulated", deferredJob!!.isActive)
                assertTrue(
                    "Must not transmit AgentSetAppearance with defaults before AvatarAppearance arrives",
                    sim.appearancePackets.isEmpty(),
                )

                // A hover-only scene entry still has empty persistedVisualParams and must keep waiting.
                session.scene.setAvatarHoverHeight(sim.agent, 0.25f)
                assertFalse(isSelfAppearancePopulatedForLegacySync(session.scene.avatarAppearance(sim.agent)))
                yield()
                assertTrue("Hover-only scene entry must not trigger default AgentSetAppearance", sim.appearancePackets.isEmpty())

                val customTexId = UUID.randomUUID()
                val customTeBytes = TextureEntry(
                    FaceAppearance(customTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    emptyMap(),
                ).serialize()
                val customParams = VisualParams.defaultParams().apply {
                    this[VisualParams.IDX_HEIGHT] = 213.toByte()
                    this[0] = 187.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = customTeBytes,
                    visualParams = customParams,
                    appearanceVersion = 2,
                    cofVersion = 2,
                    hoverHeight = Vec3(0f, 0f, 0.25f),
                )

                sim.activitySignal.awaitCondition(what = "deferred AgentSetAppearance after appearance populates") {
                    sim.appearancePackets.isNotEmpty()
                }
                deferredJob.join()
                assertEquals(1, sim.appearancePackets.size)
                val sent = sim.appearancePackets.single()
                assertArrayEquals("Must transmit populated persistedVisualParams", customParams, sent.visualParams)
                val sentTe = TextureEntry.parse(sent.textureEntry)
                assertNotNull(sentTe)
                assertEquals("Must preserve real avatar texture instead of IMG_DEFAULT_AVATAR", customTexId, sentTe!!.default.textureId)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun emptyWearablesManualRebakeSendsWearablesRequestImmediatelyWhileDeferringAppearance() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val http = buildNonSsaHttp(
            seedUrl = "http://127.0.0.1/seed",
            uploadBakedCap = "http://127.0.0.1/cap/upload-baked",
            uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx",
            viewerAssetCap = "http://127.0.0.1/cap/viewer-asset",
            getTextureCap = "http://127.0.0.1/cap/get-texture",
            assets = emptyMap(),
            uploadedAssets = CopyOnWriteArrayList(),
        )
        NonSsaRebakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.capabilitiesSettled.awaitState(what = "caps settled") { it }
                val wearablesReqBefore = sim.wearablesRequests.get()

                session.scheduleLegacyBake(
                    isRebake = true,
                    forcedRebakeIndices = BakedTextureLayer.entries.map { it.bakeIndex }.toSet(),
                )
                sim.activitySignal.awaitCondition(what = "immediate AgentWearablesRequest on manual rebake") {
                    sim.wearablesRequests.get() > wearablesReqBefore
                }
                val deferredJob = session.legacyBakeTracker.currentJob()
                assertNotNull("Expected tracked deferred job for empty-wearables manual rebake", deferredJob)
                assertTrue("Must not send AgentSetAppearance before AvatarAppearance populates", sim.appearancePackets.isEmpty())

                val customTexId = UUID.randomUUID()
                val customTeBytes = TextureEntry(
                    FaceAppearance(customTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    emptyMap(),
                ).serialize()
                val customParams = VisualParams.defaultParams().apply {
                    this[VisualParams.IDX_HEIGHT] = 199.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = customTeBytes,
                    visualParams = customParams,
                    appearanceVersion = 1,
                    cofVersion = 1,
                    hoverHeight = Vec3.ZERO,
                )

                sim.activitySignal.awaitCondition(what = "AgentSetAppearance after appearance populates") {
                    sim.appearancePackets.isNotEmpty()
                }
                deferredJob!!.join()
                // First packet after populate is the deferred send (packets were
                // asserted empty before populate); the rebake upload may append a
                // second AgentSetAppearance with baked texture ids, so last() races.
                assertArrayEquals(customParams, sim.appearancePackets.first().visualParams)
                assertEquals(customTexId, TextureEntry.parse(sim.appearancePackets.first().textureEntry)!!.default.textureId)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun emptyWearablesDeferredLegacySyncCancelsCleanlyOnRegionChangeAndDisconnect() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val http = buildNonSsaHttp(
            seedUrl = "http://127.0.0.1/seed",
            uploadBakedCap = "http://127.0.0.1/cap/upload-baked",
            uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx",
            viewerAssetCap = "http://127.0.0.1/cap/viewer-asset",
            getTextureCap = "http://127.0.0.1/cap/get-texture",
            assets = emptyMap(),
            uploadedAssets = CopyOnWriteArrayList(),
        )
        NonSsaRebakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.capabilitiesSettled.awaitState(what = "caps settled") { it }

                // 1. Region transition cancels waiting deferred sync cleanly with zero packets sent.
                session.scheduleLegacyBake(isRebake = false, forcedRebakeIndices = emptySet())
                val regionWaitJob = session.legacyBakeTracker.currentJob()
                assertNotNull(regionWaitJob)
                val _ = session.appearanceSyncState.awaitState(what = "deferred sync entered Baking") {
                    it is AppearanceSyncState.Baking
                }
                val _ = session.appearanceBakeCoordinator.onRegionChanging()
                regionWaitJob!!.join()
                assertTrue("Deferred sync must cancel cleanly on region change", regionWaitJob.isCancelled)
                assertNull(session.legacyBakeTracker.currentJob())
                assertTrue("Zero packets must be sent on region change", sim.appearancePackets.isEmpty())

                // 2. Disconnect cancels waiting deferred sync cleanly with zero packets sent.
                session.scheduleLegacyBake(isRebake = false, forcedRebakeIndices = emptySet())
                val disconnectWaitJob = session.legacyBakeTracker.currentJob()
                assertNotNull(disconnectWaitJob)
                val _ = session.appearanceSyncState.awaitState(what = "deferred sync entered Baking before disconnect") {
                    it is AppearanceSyncState.Baking
                }
                session.logout()
                disconnectWaitJob!!.join()
                assertTrue("Deferred sync must cancel cleanly on disconnect", disconnectWaitJob.isCancelled)
                assertTrue("Zero packets must be sent on disconnect", sim.appearancePackets.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun stalePerformLegacyBakeEmptyFastPathThrowsSupersededAndSendsNoPacket() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val http = buildNonSsaHttp(
            seedUrl = "http://127.0.0.1/seed",
            uploadBakedCap = "http://127.0.0.1/cap/upload-baked",
            uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx",
            viewerAssetCap = "http://127.0.0.1/cap/viewer-asset",
            getTextureCap = "http://127.0.0.1/cap/get-texture",
            assets = emptyMap(),
            uploadedAssets = CopyOnWriteArrayList(),
        )
        NonSsaRebakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.capabilitiesSettled.awaitState(what = "caps settled") { it }

                val customParams = VisualParams.defaultParams().apply {
                    this[VisualParams.IDX_HEIGHT] = 205.toByte()
                }
                val _ = session.scene.applyAvatarAppearance(
                    avatarId = sim.agent,
                    textureEntryBytes = ByteArray(0),
                    visualParams = customParams,
                    appearanceVersion = 1,
                    cofVersion = 1,
                    hoverHeight = Vec3.ZERO,
                )

                val staleGeneration = session.appearanceBakeCoordinator.currentRegionGeneration()
                val _ = session.appearanceBakeCoordinator.onRegionChanging()

                try {
                    session.performLegacyBake(
                        forcedRebakeIndices = emptySet(),
                        expectedRegionGeneration = staleGeneration,
                    )
                    fail("Expected LegacyBakeSupersededException when region generation is stale")
                } catch (_: LegacyBakeSupersededException) {
                    // Expected publication guard rejection.
                }
                assertTrue("Stale performLegacyBake must send zero AgentSetAppearance packets", sim.appearancePackets.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun trackedLegacyBakeRetriesSameModeSupersessionAndPreservesActiveContext() = runBlocking {
        val tracker = LegacyBakeTracker()
        val mutex = Mutex()
        val scope = CoroutineScope(SupervisorJob())
        val upperIdx = BakedTextureLayer.UPPER.bakeIndex
        val lowerIdx = BakedTextureLayer.LOWER.bakeIndex
        try {
            val attempts = AtomicInteger(0)
            val states = CopyOnWriteArrayList<AppearanceSyncState>()
            val deferredDispatched = CopyOnWriteArrayList<LegacyBakeTracker.DeferredLegacySync>()

            val ctx = tracker.createTrackedBakeContext(
                scope = scope,
                legacyBakeMutex = mutex,
                forcedRebakeIndices = setOf(upperIdx),
                bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                successOutcome = AppearanceSyncSuccessReason.SavedAndSyncedShape,
                persistedAfterUpload = true,
                onState = { states += it },
                hasActiveSaveJob = { true },
                shouldRetrySupersession = { true },
                maxSupersessionRetries = LegacyBakeTracker.DEFAULT_MAX_SUPERSESSION_RETRIES,
                runBake = {
                    assertTrue("legacyBakeMutex must remain held during retries", mutex.isLocked)
                    val attempt = attempts.incrementAndGet()
                    if (attempt == 1) {
                        val deferredOutcome = tracker.scheduleOrDefer(
                            isRebake = true,
                            forcedRebakeIndices = setOf(lowerIdx),
                            allowEmptyFastPath = false,
                            hasUploadCap = true,
                        ) { error("Unsolicited sync must defer behind active save bake") }
                        assertEquals(LegacyBakeTracker.ScheduleOutcome.Deferred, deferredOutcome)
                        throw LegacyBakeSupersededException()
                    }
                    assertNotNull("ActiveBakeContext must stay installed across same-mode retries", tracker.currentContext())
                },
                onDeferredSync = { deferredDispatched += it },
            )
            val _ = tracker.installExplicit(ctx)
            val _ = ctx.job.start()
            ctx.job.join()

            assertFalse("Retried same-mode supersession must not cancel job", ctx.job.isCancelled)
            assertEquals(2, attempts.get())
            assertEquals(
                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape),
                ctx.terminalState.await(),
            )
            assertEquals(
                listOf(
                    AppearanceSyncState.Baking(AppearanceBakeStage.BAKING_APPEARANCE),
                    AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape),
                ),
                states,
            )
            assertEquals(
                listOf(LegacyBakeTracker.DeferredLegacySync(isRebake = true, forcedRebakeIndices = setOf(lowerIdx))),
                deferredDispatched,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun trackedLegacyBakeSupersessionExhaustionEmitsNullDetailFailure() = runBlocking {
        val tracker = LegacyBakeTracker()
        val mutex = Mutex()
        val scope = CoroutineScope(SupervisorJob())
        try {
            for (persisted in listOf(true, false)) {
                val attempts = AtomicInteger(0)
                val states = CopyOnWriteArrayList<AppearanceSyncState>()
                val ctx = tracker.createTrackedBakeContext(
                    scope = scope,
                    legacyBakeMutex = mutex,
                    forcedRebakeIndices = emptySet(),
                    bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                    persistedAfterUpload = persisted,
                    onState = { states += it },
                    hasActiveSaveJob = { persisted },
                    shouldRetrySupersession = { true },
                    maxSupersessionRetries = 2,
                    runBake = {
                        val _ = attempts.incrementAndGet()
                        throw LegacyBakeSupersededException()
                    },
                    onDeferredSync = {},
                )
                val _ = tracker.installExplicit(ctx)
                val _ = ctx.job.start()
                ctx.job.join()

                assertFalse("Retry exhaustion must finish as Failed, not cancelled", ctx.job.isCancelled)
                assertEquals("Expected 1 initial attempt + 2 retries", 3, attempts.get())
                val expectedFailed = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.LegacyBakeFailed(detail = null),
                    retryable = true,
                    persisted = persisted,
                )
                assertEquals(expectedFailed, ctx.terminalState.await())
                assertEquals(
                    listOf(
                        AppearanceSyncState.Baking(AppearanceBakeStage.BAKING_APPEARANCE),
                        expectedFailed,
                    ),
                    states,
                )
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun trackedLegacyBakeSupersessionCancelsCleanlyOnModeOrRegionTransition() = runBlocking {
        val tracker = LegacyBakeTracker()
        val mutex = Mutex()
        val scope = CoroutineScope(SupervisorJob())
        try {
            // 1. Explicit save SSA handoff: cancels without Failed or premature Idle when hasActiveSaveJob() is true.
            val explicitAttempts = AtomicInteger(0)
            val explicitStates = CopyOnWriteArrayList<AppearanceSyncState>()
            val explicitCtx = tracker.createTrackedBakeContext(
                scope = scope,
                legacyBakeMutex = mutex,
                forcedRebakeIndices = setOf(BakedTextureLayer.UPPER.bakeIndex),
                bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                persistedAfterUpload = true,
                onState = { explicitStates += it },
                hasActiveSaveJob = { true },
                shouldRetrySupersession = { false },
                maxSupersessionRetries = 2,
                runBake = {
                    val _ = explicitAttempts.incrementAndGet()
                    throw LegacyBakeSupersededException()
                },
                onDeferredSync = { fail("Cancelled bake must not dispatch deferred sync") },
            )
            val _ = tracker.installExplicit(explicitCtx)
            val _ = explicitCtx.job.start()
            explicitCtx.job.join()

            assertTrue("Non-retryable supersession must cancel the bake job", explicitCtx.job.isCancelled)
            assertEquals(1, explicitAttempts.get())
            assertNull(explicitCtx.terminalState.await())
            assertEquals(
                listOf(AppearanceSyncState.Baking(AppearanceBakeStage.BAKING_APPEARANCE)),
                explicitStates,
            )

            // 2. Background rebake on disconnect/region change: cancels without Failed and resets to Idle.
            val bgAttempts = AtomicInteger(0)
            val bgStates = CopyOnWriteArrayList<AppearanceSyncState>()
            val bgCtx = tracker.createTrackedBakeContext(
                scope = scope,
                legacyBakeMutex = mutex,
                forcedRebakeIndices = emptySet(),
                bakingStage = AppearanceBakeStage.REQUESTING_GRID_BAKE,
                persistedAfterUpload = false,
                onState = { bgStates += it },
                hasActiveSaveJob = { false },
                shouldRetrySupersession = { false },
                maxSupersessionRetries = 2,
                runBake = {
                    val _ = bgAttempts.incrementAndGet()
                    throw LegacyBakeSupersededException()
                },
                onDeferredSync = {},
            )
            val _ = tracker.installExplicit(bgCtx)
            val _ = bgCtx.job.start()
            bgCtx.job.join()

            assertTrue("Background supersession on region change/disconnect must cancel job", bgCtx.job.isCancelled)
            assertEquals(1, bgAttempts.get())
            assertNull(bgCtx.terminalState.await())
            assertEquals(
                listOf(
                    AppearanceSyncState.Baking(AppearanceBakeStage.REQUESTING_GRID_BAKE),
                    AppearanceSyncState.Idle,
                ),
                bgStates,
            )

            // 3. Coroutine cancellation stops supersession retries immediately.
            val cancelAttempts = AtomicInteger(0)
            val firstAttemptEntered = CompletableDeferred<Unit>()
            val releaseFirstAttempt = CompletableDeferred<Unit>()
            val cancelCtx = tracker.createTrackedBakeContext(
                scope = scope,
                legacyBakeMutex = mutex,
                forcedRebakeIndices = emptySet(),
                onState = {},
                hasActiveSaveJob = { false },
                shouldRetrySupersession = { true },
                maxSupersessionRetries = 2,
                runBake = {
                    val _ = cancelAttempts.incrementAndGet()
                    val _ = firstAttemptEntered.complete(Unit)
                    try {
                        releaseFirstAttempt.await()
                    } catch (_: kotlinx.coroutines.CancellationException) {
                        throw LegacyBakeSupersededException()
                    }
                },
                onDeferredSync = {},
            )
            val _ = tracker.installExplicit(cancelCtx)
            val _ = cancelCtx.job.start()
            firstAttemptEntered.await()
            cancelCtx.job.cancel()
            cancelCtx.job.join()

            assertTrue("Cancelled coroutine must remain cancelled even if runBake throws LegacyBakeSupersededException", cancelCtx.job.isCancelled)
            assertEquals("Cancelled coroutine must not retry runBake", 1, cancelAttempts.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun trackedLegacyBakeEndToEndRetriesMidBakeAuthoritativeAppearanceSupersession() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val skinTexId = UUID.randomUUID()
        val cachedByIndex = BakedTextureLayer.entries.associate { it.bakeIndex to UUID.randomUUID() }
        val skinWearable = WornWearable(WearableType.SKIN, UUID.randomUUID(), skinAssetId, "Base Skin")
        val wornList = listOf(skinWearable)
        val skinText = """
            LLWearable version 22
            Base Skin
            type 1
            textures 3
            ${AvatarTextureSlots.HEAD_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.UPPER_BODYPAINT} $skinTexId
            ${AvatarTextureSlots.LOWER_BODYPAINT} $skinTexId
        """.trimIndent().toByteArray()
        val j2kBytes = solidJ2k(210, 175, 145)
        val http = buildNonSsaHttp(
            seedUrl = "http://127.0.0.1/seed",
            uploadBakedCap = "http://127.0.0.1/cap/upload-baked",
            uploaderUrl = "http://127.0.0.1/cap/upload-baked/tx",
            viewerAssetCap = "http://127.0.0.1/cap/viewer-asset",
            getTextureCap = "http://127.0.0.1/cap/get-texture",
            assets = mapOf(
                "bodypart_id=$skinAssetId" to skinText,
                "texture_id=$skinTexId" to j2kBytes,
            ),
            uploadedAssets = CopyOnWriteArrayList(),
        )
        val serialCounter = AtomicInteger(1)
        val injectSupersessionOnce = AtomicBoolean(false)
        val sessionRef = AtomicReference<ViewerSession?>(null)
        val updatedParams = VisualParams.defaultParams().apply {
            this[VisualParams.IDX_HEIGHT] = 198.toByte()
        }

        NonSsaRebakeSim(
            onWearablesRequest = { sim ->
                sim.sendWearablesUpdate(serialCounter.incrementAndGet().toLong(), wornList)
            },
            onCachedTexture = { sim, serial, items ->
                if (injectSupersessionOnce.compareAndSet(true, false)) {
                    val _ = sessionRef.get()?.scene?.applyAvatarAppearance(
                        avatarId = sim.agent,
                        textureEntryBytes = ByteArray(0),
                        visualParams = updatedParams,
                        appearanceVersion = 2,
                        cofVersion = 2,
                        hoverHeight = Vec3.ZERO,
                    )
                }
                val entries = items.map { (idx, _) ->
                    Incoming.CachedTextureEntry(idx, cachedByIndex.getValue(idx), "sim.opensim.test")
                }
                sim.send(Messages.agentCachedTextureResponse(sim.agent, sim.sessionId, serial, entries))
            },
        ).use { sim ->
            val scope = CoroutineScope(SupervisorJob())
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            sessionRef.set(session)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }
                val _ = session.wearablesSynced.awaitState(what = "initial wearables synced") { it }
                sim.activitySignal.awaitCondition(what = "initial sync") { sim.appearancePackets.isNotEmpty() }

                sim.cachedTextureQueries.clear()
                sim.appearancePackets.clear()
                injectSupersessionOnce.set(true)

                val ctx = session.launchTrackedLegacyBakeContext(
                    forcedRebakeIndices = emptySet(),
                    bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                    successOutcome = AppearanceSyncSuccessReason.SavedAndSyncedShape,
                    persistedAfterUpload = true,
                )
                ctx.job.join()

                assertFalse("Same-mode supersession must retry instead of cancelling", ctx.job.isCancelled)
                assertEquals(
                    AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape),
                    ctx.terminalState.await(),
                )
                assertEquals(
                    AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape),
                    session.appearanceSyncState.value,
                )
                assertEquals("Expected 2 cached-texture queries (initial superseded attempt + retry)", 2, sim.cachedTextureQueries.size)
                sim.activitySignal.awaitCondition(what = "retry AgentSetAppearance") { sim.appearancePackets.isNotEmpty() }
                assertEquals("Expected exactly 1 AgentSetAppearance packet from the successful retry", 1, sim.appearancePackets.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
