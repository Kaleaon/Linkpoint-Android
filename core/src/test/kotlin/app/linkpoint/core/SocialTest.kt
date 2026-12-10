package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

/** Sending friend requests and teleport offers, and what happens when the other side answers. */
class SocialTest {
    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun login(sim: FakeSim) = LoginResult(
        agentId = sim.agent.toString(), sessionId = UUID.randomUUID().toString(), secureSessionId = "", circuitCode = 99,
        simIp = "127.0.0.1", simPort = sim.socket.localPort, seedCapability = "", firstName = "Test", lastName = "Resident",
        regionX = 256000, regionY = 256256, message = "", buddies = emptyList(), inventoryRootId = null, mfaHash = null, raw = emptyMap(),
    )

    private suspend fun <T> eventually(timeoutMs: Long = 5000, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { f()?.let { return it }; delay(25) }
        throw AssertionError("condition not met in ${timeoutMs}ms")
    }

    private fun im(sim: FakeSim, from: UUID, name: String, dialog: Int, text: String) = sim.inject(Outgoing(Msg.ImprovedInstantMessage,
        WireWriter().uuid(from).uuid(UUID(0, 0)).bool(false).uuid(sim.agent).u32(0).uuid(UUID(0, 0)).vec3(0f, 0f, 0f).u8(0).u8(dialog)
            .uuid(UUID(5, 5)).u32(0).str1(name).str2(text).bin2(ByteArray(0)).u32(0).toByteArray(), true))

    @Test fun aFriendRequestIsSentAsDialog38ToTheRightPerson() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope(); val s = ViewerSession(noHttp, sc)
            s.connect(login(sim))
            val pal = UUID.randomUUID()
            s.sendFriendRequest(pal, "be my friend")
            val sent = eventually { sim.imsSent.firstOrNull() }
            assertEquals(38, sent.first); assertEquals(pal, sent.second); assertEquals("be my friend", sent.third)
            assertTrue(s.chat.value.any { it.kind == ChatKind.SYSTEM && it.text.contains("Friend request sent") })
            s.logout(); sc.cancel()
        }
    }

    @Test fun anAcceptedFriendRequestAddsTheFriend() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope(); val s = ViewerSession(noHttp, sc)
            s.connect(login(sim))
            val pal = UUID.randomUUID()
            im(sim, pal, "Pal Friendly", 39, "")
            val f = eventually { s.friends.value.firstOrNull { it.id == pal } }
            assertEquals("Pal Friendly", f.name)
            assertTrue(s.chat.value.any { it.text.contains("accepted your friendship") })
            im(sim, pal, "Pal Friendly", 39, "") // a repeat must not duplicate
            delay(200)
            assertEquals(1, s.friends.value.count { it.id == pal })
            s.logout(); sc.cancel()
        }
    }

    @Test fun aDeclinedFriendRequestIsReportedAndNobodyIsAdded() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope(); val s = ViewerSession(noHttp, sc)
            s.connect(login(sim))
            im(sim, UUID.randomUUID(), "Shy Person", 40, "")
            eventually { s.chat.value.firstOrNull { it.text.contains("declined your friendship") } }
            assertTrue(s.friends.value.isEmpty())
            s.logout(); sc.cancel()
        }
    }

    @Test fun aTeleportOfferGoesToTheChosenResident() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope(); val s = ViewerSession(noHttp, sc)
            s.connect(login(sim))
            val pal = UUID.randomUUID()
            s.offerTeleport(pal, "come over")
            val offer = eventually { sim.lureOffers.firstOrNull() }
            assertEquals(pal, offer.first); assertEquals("come over", offer.second)
            s.logout(); sc.cancel()
        }
    }

    @Test fun youCannotBefriendOrLureYourself() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope(); val s = ViewerSession(noHttp, sc)
            s.connect(login(sim))
            assertThrows(IllegalArgumentException::class.java) { s.sendFriendRequest(sim.agent) }
            assertThrows(IllegalArgumentException::class.java) { s.offerTeleport(sim.agent) }
            s.logout(); sc.cancel()
        }
    }

    @Test fun socialActionsNeedAConnection() {
        val s = ViewerSession(noHttp, CoroutineScope(Dispatchers.Default))
        assertThrows(IllegalStateException::class.java) { s.sendFriendRequest(UUID.randomUUID()) }
        assertThrows(IllegalStateException::class.java) { s.offerTeleport(UUID.randomUUID()) }
    }
}

/**
 * Grid mute list synchronization (MuteListRequest / MuteListUpdate / UseCachedMuteList / Xfer)
 * and blocking enforcement across chat, IMs, offers, script dialogs/permissions, and sounds.
 */
class MuteListTest {
    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun <T> eventually(timeoutMs: Long = 5000, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { f()?.let { return it }; delay(25) }
        throw AssertionError("condition not met in ${timeoutMs}ms")
    }

    /** Loopback simulator that speaks the mute-list and Xfer packets on top of handshake traffic. */
    private class MuteSim(
        val agent: UUID = UUID.randomUUID(),
        @Volatile var muteFileText: String? = null,
        @Volatile var chunkSize: Int = 64,
    ) : AutoCloseable {
        val socket = java.net.DatagramSocket(0, java.net.InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val muteRequests = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val xferRequests = java.util.concurrent.CopyOnWriteArrayList<Triple<Long, String, Int>>()
        val xferConfirms = java.util.concurrent.CopyOnWriteArrayList<Pair<Long, Long>>()
        val updatesReceived = java.util.concurrent.CopyOnWriteArrayList<MuteEntry>()
        val removalsReceived = java.util.concurrent.CopyOnWriteArrayList<Pair<UUID, String>>()
        @Volatile var useCachedSent = 0
        @Volatile private var running = true
        @Volatile private var client: java.net.SocketAddress? = null
        private var seq = 0

        private val thread = Thread {
            val buf = ByteArray(2048)
            while (running) {
                val dp = java.net.DatagramPacket(buf, buf.size)
                try { socket.receive(dp) } catch (_: java.net.SocketTimeoutException) { continue } catch (_: Exception) { return@Thread }
                val from = dp.socketAddress
                client = from
                val p = PacketCodec.decode(buf, dp.length)
                if (p.reliable) send(Messages.packetAck(listOf(p.sequence)))
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter().uuid(agent).uuid(UUID.randomUUID())
                                    .vec3(10f, 20f, 30f).vec3(1f, 0f, 0f)
                                    .u64((1000L * 256L shl 32) or (1001L * 256L)).u32(0).u16(0).toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                        send(
                            Outgoing(
                                Msg.RegionHandshake,
                                WireWriter().u32(0).u8(13).str1("MuteVille").uuid(UUID.randomUUID())
                                    .bool(false).f32(20f).f32(1f).uuid(UUID.randomUUID())
                                    .also { w ->
                                        repeat(4) { w.uuid(UUID(0, 0)) }
                                        repeat(4) { w.uuid(UUID(9, it.toLong())) }
                                        repeat(4) { w.f32(10f + it) }
                                        repeat(4) { w.f32(40f) }
                                    }.toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }
                    Msg.MuteListRequest -> {
                        val r = WireReader(p.body)
                        r.uuid(); r.uuid() // AgentID, SessionID
                        val crc = r.u32()
                        muteRequests += crc
                        val file = muteFileText
                        if (file != null) {
                            val bytes = file.toByteArray(Charsets.UTF_8)
                            val expectedCrc = MuteListCodec.crc32(bytes)
                            if (bytes.isEmpty()) {
                                send(
                                    Outgoing(
                                        Msg.GenericMessage,
                                        WireWriter().uuid(agent).uuid(UUID(0, 0)).uuid(UUID(0, 0))
                                            .str1("emptymutelist").uuid(UUID(0, 0)).u8(0).toByteArray(),
                                        true,
                                    ),
                                    zero = true,
                                )
                            } else if (crc != 0L && crc == expectedCrc) {
                                useCachedSent++
                                send(Messages.useCachedMuteList(agent))
                            } else {
                                send(Messages.muteListUpdate(agent, "mute_$agent.tmp"))
                            }
                        }
                    }
                    Msg.RequestXfer -> {
                        val r = WireReader(p.body)
                        val xferId = r.u64()
                        val filename = r.str1()
                        val filePath = r.u8()
                        xferRequests += Triple(xferId, filename, filePath)
                        val bytes = (muteFileText ?: "").toByteArray(Charsets.UTF_8)
                        val chunks = bytes.asList().chunked(chunkSize.coerceAtLeast(1)).map { it.toByteArray() }
                        val payloads = if (chunks.isEmpty()) listOf(ByteArray(0)) else chunks
                        payloads.forEachIndexed { idx, part ->
                            send(
                                Messages.sendXferPacket(
                                    xferId = xferId,
                                    packetNum = idx,
                                    payload = part,
                                    isLast = idx == payloads.lastIndex,
                                    totalSizePrefix = if (idx == 0) bytes.size else null,
                                ),
                            )
                        }
                    }
                    Msg.ConfirmXferPacket -> {
                        val r = WireReader(p.body)
                        xferConfirms += r.u64() to r.u32()
                    }
                    Msg.UpdateMuteListEntry -> {
                        val r = WireReader(p.body)
                        r.uuid(); r.uuid()
                        val muteId = r.uuid()
                        val muteName = r.str1()
                        val type = MuteType.fromCode(r.s32())
                        val flags = r.u32()
                        updatesReceived += MuteEntry(id = muteId, name = muteName, type = type, flags = flags)
                    }
                    Msg.RemoveMuteListEntry -> {
                        val r = WireReader(p.body)
                        r.uuid(); r.uuid()
                        removalsReceived += r.uuid() to r.str1()
                    }
                    Msg.LogoutRequest -> {
                        send(Outgoing(Msg.LogoutReply, WireWriter().uuid(agent).uuid(agent).u8(1).uuid(UUID(0, 0)).toByteArray(), true))
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        fun login() = LoginResult(
            agentId = agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = "",
            circuitCode = 99,
            simIp = "127.0.0.1",
            simPort = socket.localPort,
            seedCapability = "",
            firstName = "Test",
            lastName = "Resident",
            regionX = 256000,
            regionY = 256256,
            message = "",
            buddies = emptyList(),
            inventoryRootId = null,
            mfaHash = null,
            raw = emptyMap(),
        )

        fun inject(m: Outgoing, zero: Boolean = false) = send(m, zero)

        private fun send(m: Outgoing, zero: Boolean = false) {
            val c = client ?: return
            val s = ++seq
            val flags = if (m.reliable) PacketFlags.RELIABLE else 0
            val b = if (zero) PacketCodec.encodeZeroCoded(s, flags, m.id, m.body) else PacketCodec.encode(s, flags, m.id, m.body)
            socket.send(java.net.DatagramPacket(b, b.size, c))
        }

        override fun close() {
            running = false
            socket.close()
        }
    }

    @Test fun muteWireIdsAndCodecsMatchMessageTemplate() {
        // Pin literal wire IDs from message_template.msg so wrong constants cannot pass self-consistent tests.
        assertEquals(0xFFFF0105L.toInt(), Msg.GenericMessage)
        assertEquals(0xFFFF0106L.toInt(), Msg.MuteListRequest)
        assertEquals(0xFFFF0107L.toInt(), Msg.UpdateMuteListEntry)
        assertEquals(0xFFFF0108L.toInt(), Msg.RemoveMuteListEntry)
        assertEquals(0xFFFF013EL.toInt(), Msg.MuteListUpdate)
        assertEquals(0xFFFF013FL.toInt(), Msg.UseCachedMuteList)
        assertEquals(0xFFFF009CL.toInt(), Msg.RequestXfer)
        assertEquals(0xFFFF009DL.toInt(), Msg.AbortXfer)
        assertEquals(18, Msg.SendXferPacket)
        assertEquals(19, Msg.ConfirmXferPacket)

        val agent = UUID.randomUUID()
        val session = UUID.randomUUID()
        val target = UUID.randomUUID()

        val req = Messages.muteListRequest(agent, session, 0xDEADBEEFL)
        assertEquals(0xFFFF0106L.toInt(), req.id)
        WireReader(req.body).let { r ->
            assertEquals(agent, r.uuid())
            assertEquals(session, r.uuid())
            assertEquals(0xDEADBEEFL, r.u32())
            assertEquals(0, r.remaining)
        }

        val upd = Messages.updateMuteListEntry(agent, session, target, "Noisy Horn", MuteType.OBJECT.code, MuteFlags.TEXT_CHAT)
        assertEquals(0xFFFF0107L.toInt(), upd.id)
        WireReader(upd.body).let { r ->
            assertEquals(agent, r.uuid())
            assertEquals(session, r.uuid())
            assertEquals(target, r.uuid())
            assertEquals("Noisy Horn", r.str1())
            assertEquals(2, r.s32())
            assertEquals(MuteFlags.TEXT_CHAT, r.u32())
            assertEquals(0, r.remaining)
        }

        val rem = Messages.removeMuteListEntry(agent, session, target, "Noisy Horn")
        assertEquals(0xFFFF0108L.toInt(), rem.id)
        WireReader(rem.body).let { r ->
            assertEquals(agent, r.uuid())
            assertEquals(session, r.uuid())
            assertEquals(target, r.uuid())
            assertEquals("Noisy Horn", r.str1())
            assertEquals(0, r.remaining)
        }

        val mlu = Messages.muteListUpdate(agent, "mute_test.tmp")
        val parsedMlu = Messages.parse(0xFFFF013EL.toInt(), mlu.body) as Incoming.MuteListUpdate
        assertEquals(agent, parsedMlu.agentId)
        assertEquals("mute_test.tmp", parsedMlu.filename)

        val cached = Messages.useCachedMuteList(agent)
        val parsedCached = Messages.parse(0xFFFF013FL.toInt(), cached.body) as Incoming.UseCachedMuteList
        assertEquals(agent, parsedCached.agentId)

        val xferReq = Messages.requestXfer(42L, "mute_test.tmp")
        assertEquals(0xFFFF009CL.toInt(), xferReq.id)
        WireReader(xferReq.body).let { r ->
            assertEquals(42L, r.u64())
            assertEquals("mute_test.tmp", r.str1())
            assertEquals(Messages.XFER_FILE_PATH_CACHE, r.u8())
            assertTrue(r.bool()) // DeleteOnCompletion
            assertFalse(r.bool()) // UseBigPackets
            assertEquals(UUID(0, 0), r.uuid())
            assertEquals(-1, r.s16())
            assertEquals(0, r.remaining)
        }

        val xferPkt = Messages.sendXferPacket(42L, 3, payload = byteArrayOf(1, 2, 3, 4), isLast = true)
        assertEquals(18, xferPkt.id)
        val parsedXfer = Messages.parse(18, xferPkt.body) as Incoming.SendXferPacket
        assertEquals(42L, parsedXfer.xferId)
        assertEquals(3, parsedXfer.packetNum)
        assertTrue(parsedXfer.isLastPacket)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), parsedXfer.data)

        val ack = Messages.confirmXferPacket(42L, 3L)
        assertEquals(19, ack.id)
        WireReader(ack.body).let { r ->
            assertEquals(42L, r.u64())
            assertEquals(3L, r.u32())
            assertEquals(0, r.remaining)
        }

        val abort = Messages.abortXfer(42L, -1)
        val parsedAbort = Messages.parse(0xFFFF009DL.toInt(), abort.body) as Incoming.AbortXfer
        assertEquals(42L, parsedAbort.xferId)
        assertEquals(-1, parsedAbort.result)
    }

    @Test fun muteXferFileParsingFormattingAndInvertedFlags() {
        val griefer = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val loudBox = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val partial = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val raw = buildString {
            append("1 $griefer Griefer Resident|0\n")
            append("2 $loudBox Loud Horn With Spaces|0\n")
            append("0 00000000-0000-0000-0000-000000000000 Spam ShoutBox|0\n")
            // Inverted bitmask (llmutelist.cpp): setting OBJECT_SOUNDS (0x8) ALLOWS sounds while muting chat/voice/particles.
            append("2 $partial Chime Clock|${MuteFlags.OBJECT_SOUNDS}\n")
        }

        val parsed = MuteListCodec.parse(raw)
        assertEquals(4, parsed.size)
        assertEquals(MuteEntry(griefer, "Griefer Resident", MuteType.AGENT, 0L), parsed[0])
        assertEquals(MuteEntry(loudBox, "Loud Horn With Spaces", MuteType.OBJECT, 0L), parsed[1])
        assertEquals(MuteEntry(UUID(0, 0), "Spam ShoutBox", MuteType.BY_NAME, 0L), parsed[2])
        assertEquals(MuteEntry(partial, "Chime Clock", MuteType.OBJECT, MuteFlags.OBJECT_SOUNDS), parsed[3])

        // Verify inverted flag semantics: flags == 0 blocks everything; flag bit == 1 exempts that property.
        assertTrue(parsed[0].blocksProperty(MuteFlags.TEXT_CHAT))
        assertTrue(parsed[0].blocksProperty(MuteFlags.OBJECT_SOUNDS))
        assertTrue(parsed[3].blocksProperty(MuteFlags.TEXT_CHAT))
        assertFalse(parsed[3].blocksProperty(MuteFlags.OBJECT_SOUNDS))

        val formatted = MuteListCodec.format(parsed)
        assertEquals(parsed, MuteListCodec.parse(formatted))
        assertTrue(MuteListCodec.crc32(formatted.toByteArray(Charsets.UTF_8)) != 0L)
        assertEquals(0L, MuteListCodec.crc32(ByteArray(0)))
    }

    @Test fun muteListSyncsOverMultiPacketXferAndReusesCrcWithUseCachedMuteList() = runBlocking {
        val agent = UUID.randomUUID()
        val mutedAvatar = UUID.randomUUID()
        val mutedObject = UUID.randomUUID()
        val xferText = "1 $mutedAvatar Blocked Avatar|0\n2 $mutedObject Loud Vendor|0\n"
        val expectedCrc = MuteListCodec.crc32(xferText.toByteArray(Charsets.UTF_8))
        val cacheStore = InMemoryMuteCacheStore()

        // Session 1: empty cache -> MuteCRC = 0 -> MuteListUpdate -> multi-packet Xfer download -> persisted CRC.
        MuteSim(agent = agent, muteFileText = xferText, chunkSize = 24).use { sim ->
            val sc = scope()
            val s1 = ViewerSession(noHttp, sc, muteCacheStore = cacheStore)
            s1.connect(sim.login())

            eventually { sim.muteRequests.firstOrNull() }
            assertEquals(0L, sim.muteRequests.first())

            val entries = eventually { s1.muteList.value.takeIf { it.size == 2 } }
            assertEquals(setOf(mutedAvatar, mutedObject), s1.mutedIds.value)
            assertEquals("Blocked Avatar", entries.first { it.id == mutedAvatar }.name)
            assertEquals("Loud Vendor", entries.first { it.id == mutedObject }.name)
            assertTrue("Xfer should have split across multiple packets and been acked", sim.xferConfirms.size >= 2)
            assertEquals(Messages.XFER_FILE_PATH_CACHE, sim.xferRequests.single().third)

            val saved = eventually { cacheStore.load(agent) }
            assertEquals(expectedCrc, saved.crc)
            assertEquals(xferText, saved.rawText)

            s1.logout()
            sc.cancel()
        }

        // Session 2: reconnects with cached CRC -> simulator answers UseCachedMuteList -> saved blocks stay active without Xfer.
        MuteSim(agent = agent, muteFileText = xferText, chunkSize = 24).use { sim ->
            val sc = scope()
            val s2 = ViewerSession(noHttp, sc, muteCacheStore = cacheStore)
            s2.connect(sim.login())

            val sentCrc = eventually { sim.muteRequests.firstOrNull() }
            assertEquals(expectedCrc, sentCrc)
            eventually { sim.useCachedSent.takeIf { it == 1 } }
            assertTrue("UseCachedMuteList must skip Xfer download", sim.xferRequests.isEmpty())
            assertEquals(setOf(mutedAvatar, mutedObject), s2.mutedIds.value)

            s2.logout()
            sc.cancel()
        }
    }

    @Test fun emptyMuteListClearsStaleCachedEntries() = runBlocking {
        val agent = UUID.randomUUID()
        val stale = UUID.randomUUID()
        val cacheStore = InMemoryMuteCacheStore()
        val staleRaw = "1 $stale Old Block|0\n"
        cacheStore.save(agent, staleRaw, MuteListCodec.crc32(staleRaw.toByteArray(Charsets.UTF_8)))

        MuteSim(agent = agent, muteFileText = "").use { sim ->
            val sc = scope()
            val s = ViewerSession(noHttp, sc, muteCacheStore = cacheStore)
            s.connect(sim.login())

            eventually { s.muteList.value.takeIf { it.isEmpty() } }
            assertTrue(s.mutedIds.value.isEmpty())
            assertEquals(0L, cacheStore.load(agent)?.crc ?: 0L)

            s.logout()
            sc.cancel()
        }
    }

    @Test fun mutedSourcesAreDroppedAcrossChatWhileSystemAlertsNeverFilter() = runBlocking {
        val mutedAvatar = UUID.randomUUID()
        val mutedObject = UUID.randomUUID()
        val unmutedObjectOfMutedOwner = UUID.randomUUID()
        val friendAvatar = UUID.randomUUID()

        MuteSim().use { sim ->
            val sc = scope()
            val s = ViewerSession(noHttp, sc)
            s.connect(sim.login())

            s.muteEntity(mutedAvatar, "Griefer Resident", isObject = false)
            s.muteEntity(mutedObject, "Spam Box", isObject = true)
            s.muteByName("Named Repeater")
            eventually { sim.updatesReceived.takeIf { it.size == 3 } }

            // 1) Muted resident chat (sourceType = 1) -> dropped.
            sim.inject(
                Outgoing(
                    Msg.ChatFromSimulator,
                    WireWriter().str1("Griefer Resident").uuid(mutedAvatar).uuid(mutedAvatar)
                        .u8(1).u8(1).u8(1).vec3(0f, 0f, 0f).str2("muted avatar chat").toByteArray(),
                    true,
                )
            )
            // 2) Muted object chat (sourceType = 2) -> dropped.
            sim.inject(
                Outgoing(
                    Msg.ChatFromSimulator,
                    WireWriter().str1("Spam Box").uuid(mutedObject).uuid(friendAvatar)
                        .u8(2).u8(1).u8(1).vec3(0f, 0f, 0f).str2("muted object chat").toByteArray(),
                    true,
                )
            )
            // 3) Object owned by muted resident (sourceType = 2, ownerId = mutedAvatar) -> dropped.
            sim.inject(
                Outgoing(
                    Msg.ChatFromSimulator,
                    WireWriter().str1("Innocent Prim").uuid(unmutedObjectOfMutedOwner).uuid(mutedAvatar)
                        .u8(2).u8(1).u8(1).vec3(0f, 0f, 0f).str2("muted owner object chat").toByteArray(),
                    true,
                )
            )
            // 4) Object muted by name (sourceType = 2) -> dropped.
            sim.inject(
                Outgoing(
                    Msg.ChatFromSimulator,
                    WireWriter().str1("Named Repeater").uuid(UUID.randomUUID()).uuid(friendAvatar)
                        .u8(2).u8(1).u8(1).vec3(0f, 0f, 0f).str2("by-name muted chat").toByteArray(),
                    true,
                )
            )
            // 5) Simulator system alert (ChatSourceType == 0) MUST NEVER be filtered, even with muted source/owner IDs!
            sim.inject(
                Outgoing(
                    Msg.ChatFromSimulator,
                    WireWriter().str1("Second Life").uuid(mutedAvatar).uuid(mutedAvatar)
                        .u8(0).u8(1).u8(1).vec3(0f, 0f, 0f).str2("Region restart in 5 minutes").toByteArray(),
                    true,
                )
            )
            // 6) Unmuted resident chat -> delivered.
            sim.inject(
                Outgoing(
                    Msg.ChatFromSimulator,
                    WireWriter().str1("Friendly Neighbor").uuid(friendAvatar).uuid(friendAvatar)
                        .u8(1).u8(1).u8(1).vec3(0f, 0f, 0f).str2("hello there").toByteArray(),
                    true,
                )
            )

            eventually { s.chat.value.firstOrNull { it.text == "hello there" } }
            val texts = s.chat.value.map { it.text }
            assertTrue("Simulator system alerts (sourceType == 0) must never be filtered", "Region restart in 5 minutes" in texts)
            assertFalse("muted avatar chat" in texts)
            assertFalse("muted object chat" in texts)
            assertFalse("muted owner object chat" in texts)
            assertFalse("by-name muted chat" in texts)

            // Unblocking restores chat delivery and sends RemoveMuteListEntry.
            s.unmuteEntity(mutedAvatar)
            eventually { sim.removalsReceived.firstOrNull { it.first == mutedAvatar } }
            sim.inject(
                Outgoing(
                    Msg.ChatFromSimulator,
                    WireWriter().str1("Griefer Resident").uuid(mutedAvatar).uuid(mutedAvatar)
                        .u8(1).u8(1).u8(1).vec3(0f, 0f, 0f).str2("apology message").toByteArray(),
                    true,
                )
            )
            eventually { s.chat.value.firstOrNull { it.text == "apology message" } }

            s.logout()
            sc.cancel()
        }
    }

    @Test fun mutedSourcesAreDroppedAcrossImOffersDialogsPermissionsAndObjectSounds() = runBlocking {
        val mutedAvatar = UUID.randomUUID()
        val mutedObject = UUID.randomUUID()
        val soundAllowedObject = UUID.randomUUID()
        val unmutedAvatar = UUID.randomUUID()
        val soundAsset = UUID.fromString("5a5a5a5a-0000-4000-8000-000000000099")

        val initialMuteFile = buildString {
            append("1 $mutedAvatar Griefer Resident|0\n")
            append("2 $mutedObject Loud Trap|0\n")
            // Inverted flag: OBJECT_SOUNDS set means object sounds ARE allowed while text chat is still muted.
            append("2 $soundAllowedObject Music Box|${MuteFlags.OBJECT_SOUNDS}\n")
        }

        MuteSim(muteFileText = initialMuteFile).use { sim ->
            val sc = scope()
            val s = ViewerSession(noHttp, sc)
            val sounds = java.util.concurrent.CopyOnWriteArrayList<app.linkpoint.core.audio.SoundEvent>()
            sc.launch(start = CoroutineStart.UNDISPATCHED) { s.soundEvents.collect { sounds += it } }
            s.connect(sim.login())
            eventually { s.muteList.value.takeIf { it.size == 3 } }

            fun injectIm(from: UUID, name: String, dialog: Int, text: String) {
                sim.inject(
                    Outgoing(
                        Msg.ImprovedInstantMessage,
                        WireWriter().uuid(from).uuid(UUID(0, 0)).bool(false).uuid(sim.agent).u32(0)
                            .uuid(UUID(0, 0)).vec3(0f, 0f, 0f).u8(0).u8(dialog)
                            .uuid(UUID.randomUUID()).u32(0).str1(name).str2(text).bin2(ByteArray(0)).u32(0).toByteArray(),
                        true,
                    )
                )
            }

            // Personal IM (0), Object IM (19), Teleport lure (22), Friendship offer (38) from muted avatar -> all dropped.
            injectIm(mutedAvatar, "Griefer Resident", 0, "spam dm")
            injectIm(mutedAvatar, "Griefer Object", 19, "spam object im")
            injectIm(mutedAvatar, "Griefer Resident", 22, "tp trap")
            injectIm(mutedAvatar, "Griefer Resident", 38, "friend spam")

            // ScriptDialog from muted object and from unmuted object owned by muted avatar -> both dropped.
            fun dialogBody(objId: UUID, objName: String, ownerId: UUID): ByteArray =
                WireWriter().uuid(objId).str1("Griefer").str1("Resident").str1(objName).str2("Click me")
                    .s32(-99).uuid(UUID(0, 0)).u8(1).str1("OK").u8(1).uuid(ownerId).toByteArray()

            sim.inject(Outgoing(Msg.ScriptDialog, dialogBody(mutedObject, "Loud Trap", unmutedAvatar), true))
            sim.inject(Outgoing(Msg.ScriptDialog, dialogBody(UUID.randomUUID(), "Owned Trap", mutedAvatar), true))

            // ScriptQuestion from muted taskId -> dropped.
            sim.inject(
                Outgoing(
                    Msg.ScriptQuestion,
                    WireWriter().uuid(mutedObject).uuid(mutedObject).str1("Loud Trap").str1("Somebody").s32(2).toByteArray(),
                    true,
                )
            )

            // Sounds from muted object or muted owner -> dropped.
            sim.inject(
                Outgoing(
                    Msg.SoundTrigger,
                    WireWriter().uuid(soundAsset).uuid(unmutedAvatar).uuid(mutedObject).uuid(UUID(0, 0))
                        .u64(0).vec3(1f, 2f, 3f).f32(1f).toByteArray(),
                    false,
                )
            )
            sim.inject(
                Outgoing(
                    Msg.AttachedSound,
                    WireWriter().uuid(soundAsset).uuid(UUID.randomUUID()).uuid(mutedAvatar).f32(0.8f).u8(0).toByteArray(),
                    true,
                )
            )
            sim.inject(
                Outgoing(
                    Msg.PreloadSound,
                    WireWriter().u8(1).uuid(mutedObject).uuid(unmutedAvatar).uuid(soundAsset).toByteArray(),
                    true,
                )
            )

            // Sound from soundAllowedObject (flags = OBJECT_SOUNDS) -> allowed, followed by unmuted IM & dialog & offer as fence!
            val allowedSound = UUID.fromString("5a5a5a5a-0000-4000-8000-0000000000aa")
            sim.inject(
                Outgoing(
                    Msg.SoundTrigger,
                    WireWriter().uuid(allowedSound).uuid(unmutedAvatar).uuid(soundAllowedObject).uuid(UUID(0, 0))
                        .u64(0).vec3(4f, 5f, 6f).f32(0.5f).toByteArray(),
                    false,
                )
            )
            injectIm(unmutedAvatar, "Friendly Pal", 0, "legit dm")
            injectIm(unmutedAvatar, "Friendly Pal", 22, "join me")
            val legitObject = UUID.randomUUID()
            sim.inject(Outgoing(Msg.ScriptDialog, dialogBody(legitObject, "Welcome Mat", unmutedAvatar), true))

            eventually { s.dialogs.value.firstOrNull { it.objectId == legitObject } }
            eventually { s.offers.value.firstOrNull { it.fromName == "Friendly Pal" } }
            eventually { s.chat.value.firstOrNull { it.kind == ChatKind.IM && it.fromId == unmutedAvatar && it.text == "legit dm" } }
            eventually { sounds.filterIsInstance<app.linkpoint.core.audio.SoundEvent.Trigger>().firstOrNull { it.soundId == allowedSound } }

            // Verify all muted items were suppressed.
            assertFalse(s.chat.value.any { it.kind == ChatKind.IM && it.fromId == mutedAvatar })
            assertFalse(s.chat.value.any { it.text.contains("spam object im") })
            assertEquals(1, s.offers.value.size)
            assertEquals(listOf(legitObject), s.dialogs.value.map { it.objectId })
            assertTrue(s.scriptPermissions.value.isEmpty())
            assertEquals(listOf(allowedSound), sounds.filterIsInstance<app.linkpoint.core.audio.SoundEvent.Trigger>().map { it.soundId })
            assertTrue(sounds.filterIsInstance<app.linkpoint.core.audio.SoundEvent.Attached>().isEmpty())
            assertTrue(sounds.filterIsInstance<app.linkpoint.core.audio.SoundEvent.Preload>().isEmpty())

            // Blocking an entity whose dialog/offer is already visible immediately purges them from the active queues.
            s.muteEntity(unmutedAvatar, "Friendly Pal", isObject = false)
            assertTrue(s.offers.value.isEmpty())
            assertTrue(s.dialogs.value.isEmpty())

            s.logout()
            sc.cancel()
        }
    }
}

class RadarTest {
    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private suspend fun <T> eventually(timeoutMs: Long = 5000, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) { f()?.let { return it }; delay(25) }
        throw AssertionError("condition not met in ${timeoutMs}ms")
    }

    /**
     * Real OpenSim layout, captured from a live OpenSim 0.9.3 packet: two locations, "you" is index 0, and the AgentData
     * block lists an id for EVERY location including our own. (An earlier version assumed our id was left out, so the
     * radar showed us as our own neighbour and dropped the real neighbour.)
     */
    @Test fun coarseLocationsAreReadWithAgentIdsParallelToLocations() = runBlocking {
        FakeSim().use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val s = ViewerSession(noHttp, sc)
            s.connect(LoginResult(agentId = sim.agent.toString(), sessionId = UUID.randomUUID().toString(), secureSessionId = "", circuitCode = 99,
                simIp = "127.0.0.1", simPort = sim.socket.localPort, seedCapability = "", firstName = "Test", lastName = "Resident",
                regionX = 256000, regionY = 256256, message = "", buddies = emptyList(), inventoryRootId = null, mfaHash = null, raw = emptyMap()))
            val other = UUID.randomUUID()
            sim.inject(Outgoing(Msg.CoarseLocationUpdate, WireWriter().u8(2).u8(0x7f).u8(0x7f).u8(6).u8(0x80).u8(0x7f).u8(7)
                .u16(0).u16(0xFFFF).u8(2).uuid(sim.agent).uuid(other).toByteArray(), false))
            val near = eventually { s.nearby.value.takeIf { it.isNotEmpty() } }
            assertEquals("only the other avatar is listed, never ourselves", listOf(other), near.map { it.id })
            assertEquals(128, near[0].x); assertEquals(28, near[0].z)
            // A later update where the neighbour left leaves an empty radar rather than a stale entry.
            sim.inject(Outgoing(Msg.CoarseLocationUpdate, WireWriter().u8(1).u8(0x7f).u8(0x7f).u8(6).u16(0).u16(0xFFFF).u8(1).uuid(sim.agent).toByteArray(), false))
            eventually { s.nearby.value.takeIf { it.isEmpty() } }
            s.logout(); sc.cancel()
        }
    }

    @Test fun lumiyaSocialAndNavigationWireCodecsMatchMessageTemplate() {
        val agent = UUID.randomUUID()
        val session = UUID.randomUUID()
        val friendId = UUID.randomUUID()

        // TerminateFriendship (Low 300 -> 0xFFFF012C)
        assertEquals(0xFFFF012CL.toInt(), Msg.TerminateFriendship)
        val term = Messages.terminateFriendship(agent, session, friendId)
        assertEquals(Msg.TerminateFriendship, term.id)
        val parsedTerm = Messages.parse(Msg.TerminateFriendship, term.body) as Incoming.TerminateFriendship
        assertEquals(agent, parsedTerm.agentId)
        assertEquals(friendId, parsedTerm.exFriendId)

        // GrantUserRights (Low 320 -> 0xFFFF0140)
        assertEquals(0xFFFF0140L.toInt(), Msg.GrantUserRights)
        val rightsBits = FriendRights.ONLINE or FriendRights.MAP or FriendRights.MODIFY
        val grant = Messages.grantUserRights(agent, session, friendId, rightsBits)
        assertEquals(Msg.GrantUserRights, grant.id)
        WireReader(grant.body).let { r ->
            assertEquals(agent, r.uuid())
            assertEquals(session, r.uuid())
            assertEquals(1, r.u8())
            assertEquals(friendId, r.uuid())
            assertEquals(rightsBits, r.s32())
            assertEquals(0, r.remaining)
        }

        // ChangeUserRights (Low 321 -> 0xFFFF0141)
        assertEquals(0xFFFF0141L.toInt(), Msg.ChangeUserRights)
        val changeBody = WireWriter().uuid(agent).u8(1).uuid(friendId).s32(FriendRights.ONLINE or FriendRights.MAP).toByteArray()
        val parsedChange = Messages.parse(Msg.ChangeUserRights, changeBody) as Incoming.ChangeUserRights
        assertEquals(agent, parsedChange.agentId)
        assertEquals(listOf(friendId to (FriendRights.ONLINE or FriendRights.MAP)), parsedChange.rights)

        // SetStartLocationRequest (Low 324 -> 0xFFFF0144)
        assertEquals(0xFFFF0144L.toInt(), Msg.SetStartLocationRequest)
        val setHome = Messages.setStartLocationRequest(
            agentId = agent,
            sessionId = session,
            simName = "Ahern",
            position = app.linkpoint.core.scene.Vec3(100f, 110f, 25f),
            lookAt = app.linkpoint.core.scene.Vec3(1f, 0f, 0f),
            locationId = 1L,
        )
        assertEquals(Msg.SetStartLocationRequest, setHome.id)
        WireReader(setHome.body).let { r ->
            assertEquals(agent, r.uuid())
            assertEquals(session, r.uuid())
            assertEquals("Ahern", r.str1())
            assertEquals(1L, r.u32())
            assertEquals(100f, r.f32(), 0.01f)
            assertEquals(110f, r.f32(), 0.01f)
            assertEquals(25f, r.f32(), 0.01f)
            assertEquals(1f, r.f32(), 0.01f)
            assertEquals(0f, r.f32(), 0.01f)
            assertEquals(0f, r.f32(), 0.01f)
            assertEquals(0, r.remaining)
        }

        // CreateInventoryItem (Low 305 -> 0xFFFF0131)
        assertEquals(0xFFFF0131L.toInt(), Msg.CreateInventoryItem)
        val folderId = UUID.randomUUID()
        val txId = UUID.randomUUID()
        val createLm = Messages.createInventoryItem(
            agentId = agent,
            sessionId = session,
            folderId = folderId,
            transactionId = txId,
            callbackId = 7L,
            nextOwnerMask = 0x0008E000L,
            assetType = 3,
            invType = 3,
            wearableType = 0,
            name = "Ahern (128, 128, 25)",
            description = "Landmark",
        )
        assertEquals(Msg.CreateInventoryItem, createLm.id)
        WireReader(createLm.body).let { r ->
            assertEquals(agent, r.uuid())
            assertEquals(session, r.uuid())
            assertEquals(7L, r.u32())
            assertEquals(folderId, r.uuid())
            assertEquals(txId, r.uuid())
            assertEquals(0x0008E000L, r.u32())
            assertEquals(3, r.u8())
            assertEquals(3, r.u8())
            assertEquals(0, r.u8())
            assertEquals("Ahern (128, 128, 25)", r.str1())
            assertEquals("Landmark", r.str1())
            assertEquals(0, r.remaining)
        }
    }

    @Test fun radarTeleportToAvatarTeleportHistoryAndAutoPilotWorkEndToEnd() = runBlocking {
        FakeSim().use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val s = ViewerSession(noHttp, sc)
            s.connect(LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 99,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "",
                firstName = "Test",
                lastName = "Resident",
                regionX = 256000,
                regionY = 256256,
                message = "",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            ))

            eventually { s.region.value?.takeIf { it.handle != 0L } }
            val other = UUID.randomUUID()
            sim.inject(Outgoing(
                Msg.CoarseLocationUpdate,
                WireWriter().u8(2).u8(100).u8(100).u8(6).u8(140).u8(150).u8(8)
                    .u16(0).u16(0xFFFF).u8(2).uuid(sim.agent).uuid(other).toByteArray(),
                false,
            ))
            eventually { s.nearby.value.firstOrNull { it.id == other } }

            // 1. Teleport to nearby avatar on radar moves near (140, 150, 32) and records teleport history
            s.teleportToAvatar(other)
            assertTrue(s.teleportHistory.value.canGoBack)
            assertFalse(s.teleportHistory.value.canGoForward)
            assertTrue(s.teleportHistory.value.recentLocations.isNotEmpty())

            // 2. Teleport Back returns to previous spot and enables Teleport Forward
            assertTrue(s.teleportBack())
            assertFalse(s.teleportHistory.value.canGoBack)
            assertTrue(s.teleportHistory.value.canGoForward)

            // 3. Teleport Forward re-applies forward destination
            assertTrue(s.teleportForward())
            assertTrue(s.teleportHistory.value.canGoBack)

            // 3b. Direct teleport via recent history entry
            val recentEntry = s.teleportHistory.value.recentLocations.first()
            assertTrue(s.teleportToHistoryEntry(recentEntry))

            // 4. Follow avatar & Auto-Pilot walk-to state transitions
            s.startFollowAvatar(other, "Neighbor Resident")
            assertTrue(s.autoPilot.value is AutoPilotState.Following)
            s.startAutoPilotTo(180f, 190f, 30f, "Plaza")
            assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
            s.stopAutoPilot("Stopped")
            assertEquals(AutoPilotState.Idle, s.autoPilot.value)

            // 5. Request Teleport sends IM dialog 26; incoming dialog 26 surfaces PendingOffer.TeleportRequest
            s.requestTeleport(other, "Can I join you?")
            val sentReq = eventually { sim.imsSent.firstOrNull { it.first == ImDialog.TELEPORT_REQUEST } }
            assertEquals(other, sentReq.second)

            sim.inject(Outgoing(
                Msg.ImprovedInstantMessage,
                WireWriter().uuid(other).uuid(UUID(0, 0)).bool(false).uuid(sim.agent).u32(0)
                    .uuid(UUID(0, 0)).vec3(0f, 0f, 0f).u8(0).u8(ImDialog.TELEPORT_REQUEST)
                    .uuid(UUID.randomUUID()).u32(0).str1("Neighbor Resident").str2("Please teleport me").bin2(ByteArray(0)).u32(0).toByteArray(),
                true,
            ))
            val offer = eventually { s.offers.value.filterIsInstance<PendingOffer.TeleportRequest>().firstOrNull() }
            assertEquals(other, offer.fromId)
            s.acceptOffer(offer)
            val lureSent = eventually { sim.lureOffers.firstOrNull { it.first == other } }
            assertEquals(other, lureSent.first)

            s.logout()
            sc.cancel()
        }
    }
}

