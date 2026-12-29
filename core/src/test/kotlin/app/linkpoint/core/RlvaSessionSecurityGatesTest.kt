package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.ServerDmHistoryClient
import app.linkpoint.core.net.ServerDmHistoryPage
import app.linkpoint.core.net.ServerDmMessage
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class RlvaSessionSecurityGatesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeSecuritySim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val sentMessageIds = CopyOnWriteArrayList<Int>()
        val sentIms = CopyOnWriteArrayList<Incoming.InstantMessage>()
        val signal = TestSignal()

        @Volatile var running = true
        private var seq = 0
        private var client: java.net.SocketAddress? = null

        private val thread = Thread {
            val buf = ByteArray(4096)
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
                val _ = sentMessageIds.add(p.messageId)
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        val handle = (256000L shl 32) or 256000L
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64(handle)
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.ImprovedInstantMessage -> {
                        val parsed = Messages.parse(p.messageId, p.body) as? Incoming.InstantMessage
                        if (parsed != null) {
                            val _ = sentIms.add(parsed)
                            signal.signal()
                        }
                    }

                    Msg.StartLure, Msg.ActivateGroup, Msg.GroupTitleUpdate, Msg.LeaveGroupRequest -> {
                        signal.signal()
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agent).uuid(agent).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun send(o: Outgoing, zero: Boolean = false) {
            val c = client ?: return
            val s = ++seq
            val flags = if (o.reliable) PacketFlags.RELIABLE else 0
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, o.id, o.body)
            } else {
                PacketCodec.encode(s, flags, o.id, o.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, c))
        }

        fun loginResult(): LoginResult = LoginResult(
            agentId = agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 23456,
            simIp = "127.0.0.1",
            simPort = socket.localPort,
            seedCapability = "",
            firstName = "Test",
            lastName = "Resident",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = UUID.randomUUID().toString(),
            mfaHash = null,
            raw = emptyMap(),
        )

        override fun close() {
            running = false
            socket.close()
            thread.join(1_000)
        }
    }

    @Test
    fun startGroupSessionAndAcceptConferenceInvitationEnforceStartImAndImLocks() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val groupId = UUID.randomUUID()
                val inviterId = UUID.randomUUID()
                val confId = UUID.randomUUID()
                val peerNew = UUID.randomUUID()
                val peerActive = UUID.randomUUID()

                // Establish an active 1:1 IM thread with peerActive before locking @startim=n.
                session.onInstantMessage(
                    im(
                        from = peerActive,
                        fromName = "Active Peer",
                        dialog = ImDialog.MESSAGE_FROM_AGENT,
                        message = "already chatting",
                        to = sim.agent,
                    ),
                )
                sim.sentIms.clear()

                // Lock @startim=n (without @sendim=n).
                val _ = session.rlva.processCommand(collarId, "Collar", "@startim=n")

                // 1. Starting a new group session is blocked and emits RlvaImRestricted.
                val groupNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.startGroupSession(groupId)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (groupNotice.await() as ViewerNotice.Error).typedReason)
                assertFalse(groupId in session.activeGroupSessions.value)
                assertTrue(sim.sentIms.none { it.dialog == ImDialog.SESSION_GROUP_START })

                // 2. Accepting a conference invitation is blocked while @startim=n is active.
                val invitation = PendingOffer.ConferenceInvitation(
                    id = confId,
                    sessionId = confId,
                    fromName = "Inviter Resident",
                    sessionName = "Squad Chat",
                    text = "Join us",
                    fromId = inviterId,
                )
                val confNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.acceptConferenceInvitation(invitation)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (confNotice.await() as ViewerNotice.Error).typedReason)
                assertFalse(confId in session.conferenceSessions.value)

                // 3. Starting a new 1:1 IM thread with peerNew is blocked, while replying to peerActive succeeds.
                val blockedNew = session.sendInstantMessageResult(peerNew, "first message", peerName = "New Peer")
                assertTrue(blockedNew is SessionActionResult.BlockedByRlva)
                assertTrue(sim.sentIms.none { it.message == "first message" })

                val replyActive = session.sendInstantMessageResult(peerActive, "reply in active thread", peerName = "Active Peer")
                assertTrue(replyActive is SessionActionResult.Executed)
                sim.signal.awaitCondition(2_000L, "active thread reply") {
                    sim.sentIms.any { it.message == "reply in active thread" }
                }

                // 4. Granting exception for groupId and inviterId allows both starts.
                val _ = session.rlva.processCommand(collarId, "Collar", "@startim:$groupId=add,startim:$inviterId=add")
                session.startGroupSession(groupId)
                assertTrue(groupId in session.activeGroupSessions.value)

                session.acceptConferenceInvitation(invitation)
                assertTrue(confId in session.conferenceSessions.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun hydratedLocalAndServerDmHistoryDoNotBypassStartImRestrictions() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val localHistoryPeer = UUID.randomUUID()
                val serverDmPeer = UUID.randomUUID()
                val livePeer = UUID.randomUUID()

                // 1. Hydrate local SQLite IM history (isHistorical = true).
                session.hydrateChatHistory(
                    listOf(
                        ChatEntry(
                            id = -10L,
                            kind = ChatKind.IM,
                            fromId = localHistoryPeer,
                            fromName = "Local History Peer",
                            text = "Previous session local DM",
                            chatType = 1,
                            sessionId = Messages.imSessionId(sim.agent, localHistoryPeer),
                            outgoing = false,
                            timestampMs = 1_700_000_000_000L,
                            peerName = "Local History Peer",
                            isHistorical = true,
                        ),
                    ),
                )

                // 2. Merge server DM history page (isHistorical = true).
                val serverMsgId = "11111111-2222-11eb-8000-000000000001"
                val serverConvId = ServerDmHistoryClient.directConversationId(sim.agent, serverDmPeer)
                session.applyServerDmHistoryPage(
                    me = sim.agent,
                    page = ServerDmHistoryPage(
                        conversationId = serverConvId,
                        residentId = serverDmPeer,
                        messages = listOf(
                            ServerDmMessage(
                                conversationId = serverConvId,
                                msgId = serverMsgId,
                                fromId = serverDmPeer,
                                fromName = "Server DM Peer",
                                message = "Previous session server DM",
                                dialog = 0,
                                createdAtIso = "2026-11-24T18:30:00Z",
                                timestampMs = 1_700_000_100_000L,
                                key = ServerDmHistoryClient.parseTimeUuid(serverMsgId)!!,
                            ),
                        ),
                        nextCursor = null,
                        terminal = true,
                    ),
                )

                assertTrue(session.chat.value.any { it.isHistorical && it.kind == ChatKind.IM && it.fromId == localHistoryPeer })
                assertTrue(session.chat.value.any { it.isHistorical && it.kind == ChatKind.IM && it.fromId == serverDmPeer })

                // 3. Deliver a live IM in the current session (isHistorical = false).
                session.onInstantMessage(
                    im(
                        from = livePeer,
                        fromName = "Live Peer",
                        dialog = ImDialog.MESSAGE_FROM_AGENT,
                        message = "live session hello",
                        to = sim.agent,
                    ),
                )
                sim.sentIms.clear()

                // Global @startim=n blocks peers with only hydrated local or server DM history.
                val _ = session.rlva.processCommand(collarId, "Collar", "@startim=n")

                val localNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val localBlocked = session.sendInstantMessageResult(localHistoryPeer, "attempt local history", peerName = "Local History Peer")
                assertTrue(localBlocked is SessionActionResult.BlockedByRlva)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (localBlocked as SessionActionResult.BlockedByRlva).typedReason)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (localNotice.await() as ViewerNotice.Error).typedReason)

                val serverNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val serverBlocked = session.sendInstantMessageResult(serverDmPeer, "attempt server dm history", peerName = "Server DM Peer")
                assertTrue(serverBlocked is SessionActionResult.BlockedByRlva)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (serverBlocked as SessionActionResult.BlockedByRlva).typedReason)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (serverNotice.await() as ViewerNotice.Error).typedReason)
                assertTrue(sim.sentIms.isEmpty())

                // Live thread reply still succeeds under @startim=n when @sendim* allows it.
                val liveReply = session.sendInstantMessageResult(livePeer, "reply to live peer", peerName = "Live Peer")
                assertTrue(liveReply is SessionActionResult.Executed)
                sim.signal.awaitCondition(2_000L, "live peer reply") {
                    sim.sentIms.any { it.message == "reply to live peer" }
                }

                // Per-peer @startimto:<uuid>=n also blocks peers with only hydrated history.
                sim.sentIms.clear()
                val _ = session.rlva.processCommand(
                    collarId,
                    "Collar",
                    "@startim=y,startimto:$localHistoryPeer=n,startimto:$serverDmPeer=n",
                )

                val localToNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val localToBlocked = session.sendInstantMessageResult(localHistoryPeer, "attempt startimto local", peerName = "Local History Peer")
                assertTrue(localToBlocked is SessionActionResult.BlockedByRlva)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (localToNotice.await() as ViewerNotice.Error).typedReason)

                val serverToNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                val serverToBlocked = session.sendInstantMessageResult(serverDmPeer, "attempt startimto server", peerName = "Server DM Peer")
                assertTrue(serverToBlocked is SessionActionResult.BlockedByRlva)
                assertEquals(SessionNoticeReason.RlvaImRestricted, (serverToNotice.await() as ViewerNotice.Error).typedReason)
                assertTrue(sim.sentIms.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun activateGroupEnforcesSetGroupRestrictionAndAllowsAfterRelease() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val groupId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarId, "Collar", "@setgroup=n")

                val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                assertFalse(session.activateGroup(groupId))
                val notice = noticeDeferred.await() as ViewerNotice.Error
                assertEquals(SessionNoticeReason.RlvaSetGroupRestricted, notice.typedReason)
                assertTrue(notice.text.contains("RLVa", ignoreCase = true))
                assertNull(session.activeGroupId.value)
                assertTrue(sim.sentMessageIds.none { it == Msg.ActivateGroup })

                // Release @setgroup=y and verify activation succeeds.
                val _ = session.rlva.processCommand(collarId, "Collar", "@setgroup=y")
                assertTrue(session.activateGroup(groupId))
                assertEquals(groupId, session.activeGroupId.value)
                sim.signal.awaitCondition(2_000L, "ActivateGroup packet") {
                    sim.sentMessageIds.any { it == Msg.ActivateGroup }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun updateGroupTitleEnforcesSetGroupRestrictionWithoutMutatingCaches() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val groupId = UUID.randomUUID()
                val roleA = UUID.randomUUID()
                val roleB = UUID.randomUUID()

                // Seed local group title and profile caches via session's internal backing maps.
                val titlesBackingField = ViewerSession::class.java.getDeclaredField("groupTitlesBacking").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val titlesBacking = titlesBackingField.get(session) as MutableMap<UUID, List<app.linkpoint.core.model.GroupTitle>>
                titlesBacking[groupId] = listOf(
                    app.linkpoint.core.model.GroupTitle(roleId = roleA, title = "Member", selected = true),
                    app.linkpoint.core.model.GroupTitle(roleId = roleB, title = "Officer", selected = false),
                )
                val titlesFlowField = ViewerSession::class.java.getDeclaredField("_groupTitles").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (titlesFlowField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<Map<UUID, List<app.linkpoint.core.model.GroupTitle>>>).value =
                    titlesBacking.toMap()

                val profilesBackingField = ViewerSession::class.java.getDeclaredField("groupProfilesBacking").apply { isAccessible = true }

                @Suppress("UNCHECKED_CAST")
                val profilesBacking = profilesBackingField.get(session) as MutableMap<UUID, app.linkpoint.core.model.GroupProfile>
                profilesBacking[groupId] = app.linkpoint.core.model.GroupProfile(
                    groupId = groupId,
                    name = "Test Group",
                    charter = "",
                    memberTitle = "Member",
                    memberCount = 5,
                    roleCount = 2,
                    founderId = UUID.randomUUID(),
                    insigniaId = UUID(0L, 0L),
                    openEnrollment = true,
                    membershipFee = 0,
                    showInList = true,
                    maturePublish = false,
                    allowPublish = true,
                    powersMask = 0L,
                )
                val profilesFlowField = ViewerSession::class.java.getDeclaredField("_groupProfiles").apply { isAccessible = true }
                @Suppress("UNCHECKED_CAST")
                (profilesFlowField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<Map<UUID, app.linkpoint.core.model.GroupProfile>>).value =
                    profilesBacking.toMap()

                val _ = session.rlva.processCommand(collarId, "Collar", "@setgroup=n")

                val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.updateGroupTitle(groupId, roleB)
                val notice = noticeDeferred.await() as ViewerNotice.Error
                assertEquals(SessionNoticeReason.RlvaSetGroupRestricted, notice.typedReason)
                assertTrue(sim.sentMessageIds.none { it == Msg.GroupTitleUpdate })
                assertEquals(roleA, session.groupTitles.value[groupId]?.firstOrNull { it.selected }?.roleId)
                assertEquals("Member", session.groupProfiles.value[groupId]?.memberTitle)

                // Release @setgroup=y and verify title update dispatches and updates caches.
                val _ = session.rlva.processCommand(collarId, "Collar", "@setgroup=y")
                session.updateGroupTitle(groupId, roleB)
                sim.signal.awaitCondition(2_000L, "GroupTitleUpdate packet") {
                    sim.sentMessageIds.any { it == Msg.GroupTitleUpdate }
                }
                assertEquals(roleB, session.groupTitles.value[groupId]?.firstOrNull { it.selected }?.roleId)
                assertEquals("Officer", session.groupProfiles.value[groupId]?.memberTitle)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun leaveGroupBlocksActiveGroupUnderSetGroupRestrictionButAllowsLeavingNonActiveGroup() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val activeGroupId = UUID.randomUUID()
                val otherGroupId = UUID.randomUUID()

                assertTrue(session.activateGroup(activeGroupId))
                assertEquals(activeGroupId, session.activeGroupId.value)

                val _ = session.rlva.processCommand(collarId, "Collar", "@setgroup=n")

                // Leaving the currently active group must be blocked with RlvaSetGroupRestricted.
                val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.leaveGroup(activeGroupId)
                val notice = noticeDeferred.await() as ViewerNotice.Error
                assertEquals(SessionNoticeReason.RlvaSetGroupRestricted, notice.typedReason)
                assertTrue(sim.sentMessageIds.none { it == Msg.LeaveGroupRequest })

                // Leaving a non-active group must still be allowed under @setgroup=n.
                session.leaveGroup(otherGroupId)
                sim.signal.awaitCondition(2_000L, "LeaveGroupRequest packet for non-active group") {
                    sim.sentMessageIds.any { it == Msg.LeaveGroupRequest }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun teleportRequestEnforcesTpRequestAndAcceptTpRequestSecRules() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val otherObjId = UUID.randomUUID()
                val ownerId = UUID.randomUUID()
                val strangerId = UUID.randomUUID()
                val lindenId = UUID.randomUUID()

                // Lock @tprequest_sec=n on collar; otherObj's exception must NOT bypass it.
                val _ = session.rlva.processCommand(collarId, "Collar", "@tprequest_sec=n")
                val _ = session.rlva.processCommand(otherObjId, "Other", "@accepttprequest:$ownerId=add")

                session.onInstantMessage(
                    im(
                        from = ownerId,
                        fromName = "Owner Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "TP me please",
                        to = sim.agent,
                    ),
                )
                assertTrue("Cross-object exception must not auto-accept", sim.sentMessageIds.none { it == Msg.StartLure })
                assertTrue("Blocked teleport request must not create offer", session.offers.value.none { it is PendingOffer.TeleportRequest })

                // Linden Lab staff teleport request bypasses @tprequest_sec=n and queues offer.
                session.onInstantMessage(
                    im(
                        from = lindenId,
                        fromName = "Support Linden",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "Staff TP request",
                        to = sim.agent,
                    ),
                )
                assertTrue(session.offers.value.any { it is PendingOffer.TeleportRequest && it.fromId == lindenId })

                // Same-object @accepttprequest:ownerId=add auto-accepts by sending StartLure.
                val _ = session.rlva.processCommand(collarId, "Collar", "@accepttprequest:$ownerId=add")
                session.onInstantMessage(
                    im(
                        from = ownerId,
                        fromName = "Owner Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "TP me now",
                        to = sim.agent,
                    ),
                )
                sim.signal.awaitCondition(2_000L, "StartLure auto-accept") {
                    sim.sentMessageIds.any { it == Msg.StartLure }
                }
                assertTrue("Auto-accepted request should not queue pending offer", session.offers.value.none { it is PendingOffer.TeleportRequest && it.fromId == ownerId })

                // Stranger remains blocked.
                session.onInstantMessage(
                    im(
                        from = strangerId,
                        fromName = "Stranger Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "Can I come?",
                        to = sim.agent,
                    ),
                )
                assertTrue(session.offers.value.none { it is PendingOffer.TeleportRequest && it.fromId == strangerId })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun queuedTeleportRequestEnforcesTpRequestAndSecRulesOnAcceptance() = runBlocking {
        FakeSecuritySim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val otherObjId = UUID.randomUUID()
                val ownerId = UUID.randomUUID()
                val strangerId = UUID.randomUUID()
                val lindenId = UUID.randomUUID()
                val secOwnerId = UUID.randomUUID()

                // Queue teleport requests BEFORE any @tprequest restriction is active.
                session.onInstantMessage(
                    im(
                        from = ownerId,
                        fromName = "Owner Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "TP me please",
                        to = sim.agent,
                    ),
                )
                session.onInstantMessage(
                    im(
                        from = strangerId,
                        fromName = "Stranger Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "Can I come?",
                        to = sim.agent,
                    ),
                )
                session.onInstantMessage(
                    im(
                        from = lindenId,
                        fromName = "Support Linden",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "Staff TP request",
                        to = sim.agent,
                    ),
                )
                session.onInstantMessage(
                    im(
                        from = secOwnerId,
                        fromName = "Sec Owner Resident",
                        dialog = ImDialog.TELEPORT_REQUEST,
                        message = "Queued before sec lock",
                        to = sim.agent,
                    ),
                )

                val ownerOffer = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>().single { it.fromId == ownerId }
                val strangerOffer = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>().single { it.fromId == strangerId }
                val lindenOffer = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>().single { it.fromId == lindenId }
                val secOwnerOffer = session.offers.value.filterIsInstance<PendingOffer.TeleportRequest>().single { it.fromId == secOwnerId }

                // 1. Activate @tprequest=n: accepting queued request from stranger is blocked and stays queued.
                val _ = session.rlva.processCommand(collarId, "Collar", "@tprequest=n")
                val blockedNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.acceptOffer(strangerOffer)
                assertEquals(
                    SessionNoticeReason.RlvaTeleportRequestRestricted,
                    (blockedNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertTrue("Blocked queued request must not send StartLure", sim.sentMessageIds.none { it == Msg.StartLure })
                assertTrue("Blocked queued request must stay in offers", session.offers.value.any { it.id == strangerOffer.id })

                // Blocked offer can still be declined.
                session.declineOffer(strangerOffer)
                assertTrue("Declined request should be removed from offers", session.offers.value.none { it.id == strangerOffer.id })

                // 2. Per-sender exception @tprequest:<ownerId>=add allows accepting queued ownerOffer.
                val _ = session.rlva.processCommand(collarId, "Collar", "@tprequest:$ownerId=add")
                session.acceptOffer(ownerOffer)
                sim.signal.awaitCondition(2_000L, "StartLure for excepted sender") {
                    sim.sentMessageIds.count { it == Msg.StartLure } >= 1
                }
                assertTrue("Accepted request should be removed from offers", session.offers.value.none { it.id == ownerOffer.id })

                // 3. Switch to @tprequest_sec=n: cross-object exception must NOT allow queued secOwnerOffer.
                val _ = session.rlva.processCommand(collarId, "Collar", "@tprequest=y,tprequest_sec=n")
                val _ = session.rlva.processCommand(otherObjId, "Other", "@tprequest:$secOwnerId=add")
                val startLureCountBeforeSec = sim.sentMessageIds.count { it == Msg.StartLure }
                val secBlockedNotice = async(start = CoroutineStart.UNDISPATCHED) { session.notices.first() }
                session.acceptOffer(secOwnerOffer)
                assertEquals(
                    SessionNoticeReason.RlvaTeleportRequestRestricted,
                    (secBlockedNotice.await() as ViewerNotice.Error).typedReason,
                )
                assertEquals(startLureCountBeforeSec, sim.sentMessageIds.count { it == Msg.StartLure })
                assertTrue("Sec-blocked queued request must stay in offers", session.offers.value.any { it.id == secOwnerOffer.id })

                // 4. Linden Lab staff sender bypasses @tprequest_sec=n on acceptance.
                session.acceptOffer(lindenOffer)
                sim.signal.awaitCondition(2_000L, "StartLure for Linden staff") {
                    sim.sentMessageIds.count { it == Msg.StartLure } >= startLureCountBeforeSec + 1
                }
                assertTrue("Accepted Linden request should be removed from offers", session.offers.value.none { it.id == lindenOffer.id })

                // 5. Same-object exception unblocks queued secOwnerOffer.
                val countBeforeSameObj = sim.sentMessageIds.count { it == Msg.StartLure }
                val _ = session.rlva.processCommand(collarId, "Collar", "@tprequest:$secOwnerId=add")
                session.acceptOffer(secOwnerOffer)
                sim.signal.awaitCondition(2_000L, "StartLure after same-object exception") {
                    sim.sentMessageIds.count { it == Msg.StartLure } >= countBeforeSameObj + 1
                }
                assertTrue("Accepted sec-excepted request should be removed from offers", session.offers.value.none { it.id == secOwnerOffer.id })
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun im(
        from: UUID,
        fromName: String,
        dialog: Int,
        message: String,
        sessionId: UUID = UUID.randomUUID(),
        to: UUID = UUID.randomUUID(),
    ): Incoming.InstantMessage = Incoming.InstantMessage(
        fromGroup = false,
        fromAgentId = from,
        toAgentId = to,
        regionId = Messages.NULL_UUID,
        position = floatArrayOf(128f, 128f, 25f),
        offline = 0,
        dialog = dialog,
        sessionId = sessionId,
        timestamp = 0L,
        fromName = fromName,
        message = message,
        binaryBucket = ByteArray(0),
    )
}
