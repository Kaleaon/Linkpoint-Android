package app.linkpoint.core

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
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
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class LegacyRebakeContextPreservationTest {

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
            val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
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
            val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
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
            val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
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
}
