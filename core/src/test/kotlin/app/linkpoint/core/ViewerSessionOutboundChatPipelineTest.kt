package app.linkpoint.core

import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.chat.LocalChatCommandParser
import app.linkpoint.core.chat.ParsedLocalChat
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.tools.ActiveGesture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ViewerSessionOutboundChatPipelineTest {

    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun login(port: Int, agent: UUID) = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 109,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = "",
        firstName = "Pipeline",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun decodeChatFromViewerPackets(sim: FakeSim): List<ParsedLocalChat> = sim.packets
        .filter { (msgId, _) -> msgId == Msg.ChatFromViewer }
        .map { (_, body) ->
            val r = WireReader(body)
            val _ = r.uuid()
            val _ = r.uuid()
            val msg = r.str2()
            val chatType = r.u8()
            val channel = r.s32()
            ParsedLocalChat(message = msg, chatType = chatType, channel = channel)
        }

    private data class DecodedImPacket(
        val toId: UUID,
        val dialog: Int,
        val sessionIdForIm: UUID,
        val text: String,
    )

    private fun decodeImPackets(sim: FakeSim): List<DecodedImPacket> = sim.packets
        .filter { (msgId, _) -> msgId == Msg.ImprovedInstantMessage }
        .map { (_, body) ->
            val r = WireReader(body)
            val _ = r.uuid() // agentId
            val _ = r.uuid() // sessionId
            val _ = r.bool() // fromGroup
            val toId = r.uuid()
            val _ = r.u32() // parentEstateId
            val _ = r.uuid() // regionId
            val _ = r.vec3() // position
            val _ = r.u8() // offline
            val dialog = r.u8()
            val sessionIdForIm = r.uuid()
            val _ = r.u32() // timestamp
            val _ = r.str1() // fromName
            val text = r.str2()
            DecodedImPacket(toId = toId, dialog = dialog, sessionIdForIm = sessionIdForIm, text = text)
        }

    @Test
    fun channelZeroTransformsRunBeforeGestureMatchingAndBypassNonZeroChannels() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = createTestViewerSession(noHttp, sc)
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.setActiveGesturesForTest(
                    listOf(
                        ActiveGesture(
                            itemId = UUID.randomUUID(),
                            assetId = UUID.randomUUID(),
                            name = "MuWaveGesture",
                            trigger = "/me waves",
                            replaceWith = "/me waves enthusiastically!",
                            steps = emptyList(),
                            loaded = true,
                        ),
                        ActiveGesture(
                            itemId = UUID.randomUUID(),
                            assetId = UUID.randomUUID(),
                            name = "OocBrbGesture",
                            trigger = "((brb))",
                            replaceWith = "((be right back!))",
                            steps = emptyList(),
                            loaded = true,
                        ),
                    ),
                )

                // Channel 0: `:waves` -> `/me waves` -> gesture replaces with `/me waves enthusiastically!`
                session.sendChat(":waves", chatType = LocalChatCommandParser.CHAT_TYPE_SAY, channel = 0)
                // Channel 0: `((brb` -> `((brb))` -> gesture replaces with `((be right back!))`
                session.sendChat("((brb", chatType = LocalChatCommandParser.CHAT_TYPE_SAY, channel = 0)
                // Channel 0 smiley stays untouched
                session.sendChat(":)", chatType = LocalChatCommandParser.CHAT_TYPE_SAY, channel = 0)
                // Non-zero channels bypass MU* pose and OOC transforms
                session.sendChat(":reset ((raw", chatType = LocalChatCommandParser.CHAT_TYPE_SAY, channel = 1)
                session.sendChat(":'s [[raw", chatType = LocalChatCommandParser.CHAT_TYPE_SAY, channel = -42)

                val _ = sim.awaitChat(timeoutMs = 2_000L) { it == ":'s [[raw" }

                assertEquals(
                    listOf(
                        ParsedLocalChat("/me waves enthusiastically!", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
                        ParsedLocalChat("((be right back!))", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
                        ParsedLocalChat(":)", LocalChatCommandParser.CHAT_TYPE_SAY, 0),
                        ParsedLocalChat(":reset ((raw", LocalChatCommandParser.CHAT_TYPE_SAY, 1),
                        ParsedLocalChat(":'s [[raw", LocalChatCommandParser.CHAT_TYPE_SAY, -42),
                    ),
                    decodeChatFromViewerPackets(sim),
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun rlvaPublicChatRestrictionBlocksAllChunksBeforeTransmission() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = createTestViewerSession(noHttp, sc)
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.rlva.enabled = true
                val _ = session.rlva.processCommand(UUID.randomUUID(), "Gag", "@sendchat=n")

                val longPublicChat = (1..260).joinToString(" ") { "blocked$it" }
                session.sendChat(longPublicChat, channel = 0)
                // Non-zero channel still transmits even while channel 0 is restricted
                session.sendChat("sentinel", channel = 7)
                val _ = sim.awaitChat(timeoutMs = 2_000L) { it == "sentinel" }

                assertEquals(
                    listOf(ParsedLocalChat("sentinel", LocalChatCommandParser.CHAT_TYPE_SAY, 7)),
                    decodeChatFromViewerPackets(sim),
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun longLocalChatImAndGroupChatSplitIntoOrderedPacketsAt1023BytesAndRespectLiveToggleUpdates() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = createTestViewerSession(noHttp, sc)
            try {
                session.connect(login(sim.socket.localPort, sim.agent))

                val longRoleplay = buildString {
                    val _ = append(":smiles ")
                    repeat(130) { idx ->
                        if (idx > 0) {
                            val _ = append(' ')
                        }
                        val _ = append("café漢字🎉$idx")
                    }
                    val _ = append(" ((ooc note")
                }
                val expectedChunks = ChatOutboundPipeline.prepareOutbound(longRoleplay, channel = 0)
                assertTrue("Expected multi-part payload (>1023 bytes)", expectedChunks.size >= 2)
                for (chunk in expectedChunks) {
                    assertTrue(chunk.toByteArray(Charsets.UTF_8).size <= ChatOutboundPipeline.MAX_CHAT_UTF8_BYTES)
                }

                // 1. Local chat
                session.sendChat(longRoleplay, channel = 0)
                val _ = sim.awaitChat(timeoutMs = 2_000L) { it == expectedChunks.last() }
                assertEquals(
                    expectedChunks,
                    decodeChatFromViewerPackets(sim).map { it.message },
                )

                // 2. 1-to-1 IM
                val peerId = UUID.randomUUID()
                session.sendInstantMessage(peerId, longRoleplay, peerName = "Peer Resident")
                val _ = sim.awaitPacketMatching(timeoutMs = 2_000L) { (msgId, body) ->
                    if (msgId != Msg.ImprovedInstantMessage) return@awaitPacketMatching false
                    val r = WireReader(body)
                    val _ = r.uuid()
                    val _ = r.uuid()
                    val _ = r.bool()
                    val toId = r.uuid()
                    val _ = r.u32()
                    val _ = r.uuid()
                    val _ = r.vec3()
                    val _ = r.u8()
                    val dialog = r.u8()
                    val _ = r.uuid()
                    val _ = r.u32()
                    val _ = r.str1()
                    val msg = r.str2()
                    toId == peerId && dialog == ImDialog.MESSAGE_FROM_AGENT && msg == expectedChunks.last()
                }
                val peerImPayloads = decodeImPackets(sim)
                    .filter { it.toId == peerId && it.dialog == ImDialog.MESSAGE_FROM_AGENT }
                    .map { it.text }
                assertEquals(expectedChunks, peerImPayloads)

                // 3. Group chat
                val groupId = UUID.randomUUID()
                session.sendGroupChat(groupId, longRoleplay)
                val _ = sim.awaitPacketMatching(timeoutMs = 2_000L) { (msgId, body) ->
                    if (msgId != Msg.ImprovedInstantMessage) return@awaitPacketMatching false
                    val r = WireReader(body)
                    val _ = r.uuid()
                    val _ = r.uuid()
                    val _ = r.bool()
                    val toId = r.uuid()
                    val _ = r.u32()
                    val _ = r.uuid()
                    val _ = r.vec3()
                    val _ = r.u8()
                    val dialog = r.u8()
                    val _ = r.uuid()
                    val _ = r.u32()
                    val _ = r.str1()
                    val msg = r.str2()
                    toId == groupId && dialog == ImDialog.SESSION_SEND && msg == expectedChunks.last()
                }
                val groupPayloads = decodeImPackets(sim)
                    .filter { it.toId == groupId && it.dialog == ImDialog.SESSION_SEND }
                    .map { it.text }
                assertEquals(expectedChunks, groupPayloads)

                // 4. Live option toggle disables MU* pose and OOC closing immediately
                session.updateChatOutboundOptions(
                    ChatOutboundOptions(
                        allowMuPose = false,
                        autoCloseOoc = false,
                        autoSplitLongMessages = true,
                    ),
                )
                session.sendChat(":waves ((raw", channel = 0)
                val _ = sim.awaitChat(timeoutMs = 2_000L) { it == ":waves ((raw" }
                assertEquals(":waves ((raw", decodeChatFromViewerPackets(sim).last().message)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }
}
