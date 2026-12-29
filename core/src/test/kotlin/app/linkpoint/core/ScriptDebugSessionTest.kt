package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugMessageKind
import app.linkpoint.core.model.ScriptDebugStore
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class ScriptDebugSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class MiniDebugSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getLoopbackAddress()).apply { soTimeout = 100 }
        val port: Int get() = socket.localPort
        val agent: UUID = UUID.randomUUID()
        val sessionId: UUID = UUID.randomUUID()
        val regionId: UUID = UUID.randomUUID()

        data class CapturedChat(val text: String, val chatType: Int, val channel: Int)

        val capturedChats = CopyOnWriteArrayList<CapturedChat>()
        val chatSignal = TestSignal()

        @Volatile private var running = true

        @Volatile private var client: SocketAddress? = null
        private var seq = 0

        private val thread = Thread {
            val buf = ByteArray(4096)
            while (running) {
                val p = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(p)
                } catch (_: Exception) {
                    continue
                }
                client = p.socketAddress
                val pkt = PacketCodec.decode(buf, p.length)
                if (pkt.reliable) send(Messages.packetAck(listOf(pkt.sequence)))
                when (pkt.messageId) {
                    Msg.CompleteAgentMovement -> {
                        val body = WireWriter()
                            .uuid(agent)
                            .uuid(sessionId)
                            .vec3(128f, 128f, 25f)
                            .vec3(1f, 0f, 0f)
                            .u64((1000L * 256L shl 32) or (1000L * 256L))
                            .u32(0)
                            .u16(0)
                            .toByteArray()
                        send(Outgoing(Msg.AgentMovementComplete, body, true), zero = true)
                    }

                    Msg.ChatFromViewer -> {
                        val r = WireReader(pkt.body)
                        val _ = r.uuid() // agentId
                        val _ = r.uuid() // sessionId
                        val text = r.str2()
                        val chatType = r.u8()
                        val channel = r.s32()
                        capturedChats += CapturedChat(text = text, chatType = chatType, channel = channel)
                        chatSignal.signal()
                    }

                    Msg.LogoutRequest -> {
                        val body = WireWriter()
                            .uuid(agent)
                            .uuid(sessionId)
                            .u8(1)
                            .uuid(UUID(0, 0))
                            .toByteArray()
                        send(Outgoing(Msg.LogoutReply, body, true))
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun sendChatFromSimulator(
            sourceId: UUID,
            ownerId: UUID,
            fromName: String,
            message: String,
            chatType: Int,
            sourceType: Int = 2,
            pos: Vec3 = Vec3(128.4f, 144.2f, 24.1f),
        ) {
            val body = WireWriter()
                .str1(fromName)
                .uuid(sourceId)
                .uuid(ownerId)
                .u8(sourceType)
                .u8(chatType)
                .u8(1)
                .vec3(pos.x, pos.y, pos.z)
                .str2(message)
                .toByteArray()
            send(Outgoing(Msg.ChatFromSimulator, body, true))
        }

        private fun send(m: Outgoing, zero: Boolean = false) {
            val c = client ?: return
            val s = ++seq
            val flags = if (m.reliable) PacketFlags.RELIABLE else 0
            val bytes = if (zero) PacketCodec.encodeZeroCoded(s, flags, m.id, m.body) else PacketCodec.encode(s, flags, m.id, m.body)
            socket.send(DatagramPacket(bytes, bytes.size, c))
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(500)
        }
    }

    private fun noopHttp(): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0))
    }

    private fun buildLogin(sim: MiniDebugSim): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = sim.sessionId.toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.port,
        seedCapability = "",
        firstName = "Test",
        lastName = "Builder",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = UUID.randomUUID().toString(),
        mfaHash = null,
        raw = emptyMap(),
        inventorySkeleton = emptyList(),
    )

    @Test
    fun chatTypeDebugMsgConstantIsSix() {
        assertEquals(6, ChatType.DEBUG_MSG)
    }

    @Test
    fun chatTypeOwnerConstantIsEight() {
        assertEquals(8, ChatType.OWNER)
    }

    @Test
    fun scriptDebugStoreFiltersByKindAndTracksBoundedPerChannelCommandHistory() {
        val store = ScriptDebugStore(maxPerObject = 10, maxTotal = 50, maxHistoryPerChannel = 3)
        val objId = UUID.randomUUID()
        val _ = store.record(
            ScriptDebugEntry(
                id = 1L,
                objectId = objId,
                objectName = "Door Controller",
                ownerId = null,
                position = Vec3(10f, 20f, 30f),
                message = "Stack-Heap Collision",
                timestampMs = 1_000L,
                kind = ScriptDebugMessageKind.DEBUG_ERROR,
                chatType = ChatType.DEBUG_MSG,
            ),
        )
        val _ = store.record(
            ScriptDebugEntry(
                id = 2L,
                objectId = objId,
                objectName = "Door Controller",
                ownerId = null,
                position = Vec3(10f, 20f, 30f),
                message = "Door armed",
                timestampMs = 1_001L,
                kind = ScriptDebugMessageKind.OWNER_SAY,
                chatType = ChatType.OWNER,
            ),
        )
        val _ = store.record(
            ScriptDebugEntry(
                id = 3L,
                objectId = objId,
                objectName = "Door Controller",
                ownerId = null,
                position = Vec3(10f, 20f, 30f),
                message = "Door opened",
                timestampMs = 1_002L,
                kind = ScriptDebugMessageKind.OBJECT_CHAT,
                chatType = ChatType.NORMAL,
            ),
        )
        // Record 4 commands on channel -420 -> capped to 3 newest; consecutive duplicate skipped
        val _ = store.recordCommand(id = 4L, channel = -420, message = "status", chatType = ChatType.NORMAL, timestampMs = 1_003L)
        val _ = store.recordCommand(id = 5L, channel = -420, message = "status", chatType = ChatType.NORMAL, timestampMs = 1_004L)
        val _ = store.recordCommand(id = 6L, channel = -420, message = "reset", chatType = ChatType.SHOUT, timestampMs = 1_005L)
        val _ = store.recordCommand(id = 7L, channel = -420, message = "lock", chatType = ChatType.WHISPER, timestampMs = 1_006L)
        val _ = store.recordCommand(id = 8L, channel = -420, message = "unlock", chatType = ChatType.NORMAL, timestampMs = 1_007L)
        val _ = store.recordCommand(id = 9L, channel = 42, message = "ping", chatType = ChatType.NORMAL, timestampMs = 1_008L)

        val snap = store.snapshot()
        assertEquals(listOf("Stack-Heap Collision"), snap.entriesFor(null, ScriptDebugMessageKind.DEBUG_ERROR).map { it.message })
        assertEquals(listOf("Door armed"), snap.entriesFor(null, ScriptDebugMessageKind.OWNER_SAY).map { it.message })
        assertEquals(listOf("Door opened"), snap.entriesFor(null, ScriptDebugMessageKind.OBJECT_CHAT).map { it.message })
        assertEquals(6, snap.entriesFor(null, ScriptDebugMessageKind.OUTBOUND_COMMAND).size)
        assertEquals(1, snap.groups.single().errorCount)
        assertEquals(3, snap.groups.single().entries.size)
        assertEquals(listOf("reset", "lock", "unlock"), snap.historyForChannel(-420))
        assertEquals(listOf("ping"), snap.historyForChannel(42))
        assertTrue(snap.historyForChannel(999).isEmpty())

        // clearAll(clearHistory = false) preserves per-channel history
        val afterClear = store.clearAll(clearHistory = false)
        assertTrue(afterClear.entries.isEmpty())
        assertEquals(listOf("reset", "lock", "unlock"), afterClear.historyForChannel(-420))

        // clearAll(clearHistory = true) wipes history too
        val afterFullClear = store.clearAll(clearHistory = true)
        assertTrue(afterFullClear.historyForChannel(-420).isEmpty())
    }

    @Test
    fun scriptDebugStoreEnforcesPerObjectAndGlobalCaps() {
        val store = ScriptDebugStore(maxPerObject = 3, maxTotal = 5)
        val objA = UUID.randomUUID()
        val objB = UUID.randomUUID()
        var nextId = 1L

        // Record 4 entries for objA -> capped to 3
        repeat(4) { idx ->
            val _ = store.record(
                ScriptDebugEntry(
                    id = nextId++,
                    objectId = objA,
                    objectName = "Door Controller",
                    ownerId = null,
                    position = Vec3(10f, 20f, 30f),
                    message = "A-$idx",
                    timestampMs = 1_000L + idx,
                ),
            )
        }
        val afterA = store.snapshot()
        assertEquals(3, afterA.entries.size)
        assertEquals(listOf("A-1", "A-2", "A-3"), afterA.entries.map { it.message })

        // Record 3 entries for objB -> global cap of 5 evicts oldest 1 from objA
        repeat(3) { idx ->
            val _ = store.record(
                ScriptDebugEntry(
                    id = nextId++,
                    objectId = objB,
                    objectName = "Vendor Kiosk",
                    ownerId = null,
                    position = Vec3(50f, 60f, 25f),
                    message = "B-$idx",
                    timestampMs = 2_000L + idx,
                ),
            )
        }
        val afterB = store.snapshot()
        assertEquals(5, afterB.entries.size)
        assertEquals(2, afterB.groups.size)
        assertEquals(listOf("A-2", "A-3", "B-0", "B-1", "B-2"), afterB.entries.map { it.message })
    }

    @Test
    fun debugMessagesRouteToScriptDebugStoreAndSkipLocalChatByDefault() = runBlocking {
        var mirror = false
        MiniDebugSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = noopHttp(),
                scope = scope,
                mirrorScriptDebugToLocalChat = { mirror },
            )
            try {
                session.connect(buildLogin(sim))
                withTimeout(5_000L) {
                    session.state.first { it == ConnectionState.CONNECTED }
                }

                val doorId = UUID.randomUUID()
                val ownerId = UUID.randomUUID()
                sim.sendChatFromSimulator(
                    sourceId = doorId,
                    ownerId = ownerId,
                    fromName = "Door Controller",
                    message = "Script run-time error: Stack-Heap Collision",
                    chatType = ChatType.DEBUG_MSG,
                    pos = Vec3(128f, 144f, 24f),
                )

                val debugState = withTimeout(5_000L) {
                    session.scriptDebugState.first { it.entries.size == 1 }
                }
                assertEquals(1, debugState.unreadCount)
                assertEquals(1, debugState.groups.size)
                assertEquals("Door Controller", debugState.groups.first().objectName)
                assertEquals(Vec3(128f, 144f, 24f), debugState.groups.first().position)
                assertTrue(
                    "Default setting must exclude CHAT_TYPE_DEBUG_MSG from local chat",
                    session.chat.value.none { it.kind == ChatKind.OBJECT_IM && it.text.contains("Stack-Heap") },
                )

                // Mark read clears unread count
                session.markScriptDebugRead(doorId)
                assertEquals(0, session.scriptDebugState.value.unreadCount)

                // Enabling mirror duplicates subsequent debug messages into local chat
                mirror = true
                sim.sendChatFromSimulator(
                    sourceId = doorId,
                    ownerId = ownerId,
                    fromName = "Door Controller",
                    message = "llSetLinkPrimitiveParamsFast: Invalid link number (4)",
                    chatType = ChatType.DEBUG_MSG,
                )
                withTimeout(5_000L) {
                    session.scriptDebugState.first { it.entries.size == 2 }
                }
                withTimeout(5_000L) {
                    session.chat.first { list ->
                        list.any { it.kind == ChatKind.OBJECT_IM && it.text.contains("Invalid link number") }
                    }
                }

                // Muting the object purges existing debug entries and suppresses new ones
                session.muteEntity(doorId, "Door Controller", isObject = true)
                assertTrue(session.scriptDebugState.value.entries.isEmpty())
                assertTrue(session.scriptDebugState.value.groups.isEmpty())

                // Sending another debug message from the muted object must be ignored
                sim.sendChatFromSimulator(
                    sourceId = doorId,
                    ownerId = ownerId,
                    fromName = "Door Controller",
                    message = "Should be suppressed",
                    chatType = ChatType.DEBUG_MSG,
                )
                // Send an unmuted object's message as a synchronization barrier
                val kioskId = UUID.randomUUID()
                sim.sendChatFromSimulator(
                    sourceId = kioskId,
                    ownerId = UUID.randomUUID(),
                    fromName = "Vendor Kiosk",
                    message = "Missing texture asset",
                    chatType = ChatType.DEBUG_MSG,
                )
                val afterMute = withTimeout(5_000L) {
                    session.scriptDebugState.first { it.entries.any { e -> e.objectId == kioskId } }
                }
                assertEquals(1, afterMute.entries.size)
                assertEquals(kioskId, afterMute.entries.first().objectId)

                // Clear object and clear all
                session.clearScriptDebugObject(kioskId)
                assertTrue(session.scriptDebugState.value.entries.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun objectChatRoutesOwnerSayAndObjectChatWithIndependentLocalChatMirroringAndExcludesRlva(): Unit = runBlocking {
        var mirrorObjectChat = false
        MiniDebugSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = noopHttp(),
                scope = scope,
                mirrorScriptDebugToLocalChat = { false },
                mirrorObjectChatToLocalChat = { mirrorObjectChat },
            )
            try {
                session.connect(buildLogin(sim))
                withTimeout(5_000L) {
                    session.state.first { it == ConnectionState.CONNECTED }
                }
                session.setRlvaEnabled(true)

                val hudId = UUID.randomUUID()
                // RLVa OwnerSay command must be intercepted and NOT leak into ScriptDebugStore
                sim.sendChatFromSimulator(
                    sourceId = hudId,
                    ownerId = sim.agent,
                    fromName = "RLV Relay",
                    message = "@version=42",
                    chatType = ChatType.OWNER,
                )

                // Non-RLVa OwnerSay routes to ScriptDebugStore as OWNER_SAY, skipped from local chat when mirrorObjectChat == false
                sim.sendChatFromSimulator(
                    sourceId = hudId,
                    ownerId = sim.agent,
                    fromName = "HUD Controller",
                    message = "Calibration complete",
                    chatType = ChatType.OWNER,
                )

                // Ordinary object chat routes as OBJECT_CHAT
                sim.sendChatFromSimulator(
                    sourceId = hudId,
                    ownerId = sim.agent,
                    fromName = "HUD Controller",
                    message = "Gate opened",
                    chatType = ChatType.NORMAL,
                )

                val state = withTimeout(5_000L) {
                    session.scriptDebugState.first { it.entries.size == 2 }
                }
                assertTrue(state.entries.none { it.message.contains("@version") })
                assertEquals(ScriptDebugMessageKind.OWNER_SAY, state.entries[0].kind)
                assertEquals(ChatType.OWNER, state.entries[0].chatType)
                assertEquals(ScriptDebugMessageKind.OBJECT_CHAT, state.entries[1].kind)
                assertEquals(ChatType.NORMAL, state.entries[1].chatType)
                assertEquals(0, state.groups.single().errorCount)
                assertTrue(
                    "Object chat must not mirror to local chat when mirrorObjectChatToLocalChat is false",
                    session.chat.value.none { it.kind == ChatKind.OBJECT_IM && it.text.contains("Calibration complete") },
                )

                // Enabling mirrorObjectChatToLocalChat duplicates subsequent object chat to local chat
                mirrorObjectChat = true
                sim.sendChatFromSimulator(
                    sourceId = hudId,
                    ownerId = sim.agent,
                    fromName = "HUD Controller",
                    message = "Gate closed",
                    chatType = ChatType.NORMAL,
                )
                val _ = withTimeout(5_000L) {
                    session.scriptDebugState.first { it.entries.size == 3 }
                }
                val _ = withTimeout(5_000L) {
                    session.chat.first { list ->
                        list.any { it.kind == ChatKind.OBJECT_IM && it.text.contains("Gate closed") }
                    }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun sendScriptConsoleCommandDispatchesPositiveAndNegativeChannelsAndEnforcesRlva(): Unit = runBlocking {
        MiniDebugSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = noopHttp(),
                scope = scope,
            )
            try {
                session.connect(buildLogin(sim))
                withTimeout(5_000L) {
                    session.state.first { it == ConnectionState.CONNECTED }
                }

                // Positive channel Say
                assertTrue(session.sendScriptConsoleCommand(channel = 42, text = "reset", chatType = ChatType.NORMAL))
                // Negative channel Shout
                assertTrue(session.sendScriptConsoleCommand(channel = -420, text = "ping", chatType = ChatType.SHOUT))
                // Blank input rejected
                assertFalse(session.sendScriptConsoleCommand(channel = 42, text = "   ", chatType = ChatType.NORMAL))

                sim.chatSignal.awaitCondition(
                    timeoutMs = 5_000L,
                    what = "2 captured script console chats",
                ) { sim.capturedChats.size >= 2 }
                assertEquals(MiniDebugSim.CapturedChat("reset", ChatType.NORMAL, 42), sim.capturedChats[0])
                assertEquals(MiniDebugSim.CapturedChat("ping", ChatType.SHOUT, -420), sim.capturedChats[1])

                val consoleState = session.scriptDebugState.value
                val sent = consoleState.entriesFor(null, ScriptDebugMessageKind.OUTBOUND_COMMAND)
                assertEquals(2, sent.size)
                assertEquals(42, sent[0].channel)
                assertEquals(-420, sent[1].channel)
                assertEquals(listOf("reset"), consoleState.historyForChannel(42))
                assertEquals(listOf("ping"), consoleState.historyForChannel(-420))

                // RLVa @sendchat=n blocks channel 0 console commands
                session.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()
                sim.sendChatFromSimulator(
                    sourceId = collarId,
                    ownerId = sim.agent,
                    fromName = "Collar",
                    message = "@sendchat=n",
                    chatType = ChatType.OWNER,
                )
                val _ = session.rlvaRestrictions.awaitState(
                    timeoutMs = 5_000L,
                    what = "RLVa @sendchat=n restriction",
                ) { !session.rlva.canSendChat(0) }
                assertFalse(session.sendScriptConsoleCommand(channel = 0, text = "blocked hello", chatType = ChatType.NORMAL))
                assertEquals(2, session.scriptDebugState.value.entriesFor(null, ScriptDebugMessageKind.OUTBOUND_COMMAND).size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
