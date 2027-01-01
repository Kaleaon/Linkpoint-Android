package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.PendingOffer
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
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class RlvaImEnforcementTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeImSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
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
            circuitCode = 12345,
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
    fun restrictionAndExceptionStorageNeverCollidesAndSynchronizesLifecycle() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val cuffId = UUID.randomUUID()
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val hudId = UUID.randomUUID()

        // Parameterized =n on exception-capable behaviors registers an exception (canonical RLVa alias for =add).
        val _ = rlva.processCommand(collarId, "Collar", "@sendim:$alice=n,recvim:$alice=n,share:$alice=n,tplure:$alice=n,touchhud:$hudId=n")
        assertTrue(rlva.hasException("sendim", alice.toString()))
        assertTrue(rlva.hasException("recvim", alice.toString()))
        assertTrue(rlva.hasException("share", alice.toString()))
        assertTrue(rlva.hasException("tplure", alice.toString()))
        assertTrue(rlva.hasException("touchhud", hudId.toString()))
        assertTrue(rlva.canSendIm(alice))
        assertTrue(rlva.canSendIm(bob))
        assertTrue(rlva.canSendIm())
        assertTrue(rlva.canReceiveIm(alice))
        assertTrue(rlva.canReceiveIm(bob))
        assertTrue(rlva.canReceiveIm())
        assertTrue(rlva.canShare(alice))
        assertTrue(rlva.canShare(bob))
        assertTrue(rlva.canAcceptTeleportLure(alice))
        assertTrue(rlva.canAcceptTeleportLure(bob))
        assertTrue(rlva.canTouchHud(hudId))

        // Under global =n locks, Alice's parameterized =n exceptions allow Alice while Bob is blocked.
        val _ = rlva.processCommand(collarId, "Collar", "@sendim=n,recvim=n,share=n,tplure=n,touchhud=n")
        assertTrue(rlva.canSendIm(alice))
        assertFalse(rlva.canSendIm(bob))
        assertTrue(rlva.canReceiveIm(alice))
        assertFalse(rlva.canReceiveIm(bob))
        assertTrue(rlva.canShare(alice))
        assertFalse(rlva.canShare(bob))
        assertTrue(rlva.canAcceptTeleportLure(alice))
        assertFalse(rlva.canAcceptTeleportLure(bob))
        assertTrue(rlva.canTouchHud(hudId))
        assertTrue("Parameterized @share:<uuid>=n exception must unlock canShareWithAnyResident()", rlva.canShareWithAnyResident())

        // Cross-alias release (=rem clears =n exceptions) revokes Alice's exceptions.
        val _ = rlva.processCommand(collarId, "Collar", "@sendim:$alice=rem,recvim:$alice=rem,share:$alice=rem,tplure:$alice=rem,touchhud:$hudId=rem")
        assertFalse(rlva.hasException("sendim", alice.toString()))
        assertFalse(rlva.canSendIm(alice))
        assertFalse(rlva.canReceiveIm(alice))
        assertFalse(rlva.canShare(alice))
        assertFalse(rlva.canShareWithAnyResident())
        assertFalse(rlva.canAcceptTeleportLure(alice))
        assertFalse(rlva.canTouchHud(hudId))

        // Adding =add exception for Bob allows Bob while Alice stays blocked.
        val _ = rlva.processCommand(cuffId, "Cuff", "@sendim:$bob=add,recvim:$bob=add,share:$bob=add")
        assertTrue(rlva.hasException("sendim", bob.toString()))
        assertTrue(rlva.canSendIm(bob))
        assertFalse(rlva.canSendIm(alice))
        assertFalse(rlva.canSendIm())
        assertTrue(rlva.canReceiveIm(bob))
        assertFalse(rlva.canReceiveIm(alice))
        assertTrue(rlva.canShareWithAnyResident())

        // @getstatus and @getstatusall include both restrictions and exceptions.
        val statusCuff = rlva.processCommand(cuffId, "Cuff", "@getstatus=4444")
        val cuffReply = (statusCuff.single() as RlvaEffect.ReplyOnChannel).message
        assertTrue(cuffReply.contains("sendim:$bob"))
        assertTrue(cuffReply.contains("recvim:$bob"))

        val statusAll = rlva.processCommand(collarId, "Collar", "@getstatusall=4445")
        val allReply = (statusAll.single() as RlvaEffect.ReplyOnChannel).message
        assertTrue(allReply.contains("sendim"))
        assertTrue(allReply.contains("sendim:$bob"))

        // activeRestrictions and activeCount track both restrictions and exceptions.
        assertTrue(rlva.activeRestrictions().any { it.isException && it.behaviour == "sendim" && it.option == bob.toString() })
        assertTrue(rlva.activeCount > 0)

        // @clear:sendim on cuffId removes only sendim exception, leaving recvim exception intact.
        val _ = rlva.processCommand(cuffId, "Cuff", "@clear=sendim")
        assertFalse(rlva.hasException("sendim", bob.toString()))
        assertTrue(rlva.hasException("recvim", bob.toString()))

        // releaseObject removes remaining exceptions for cuffId.
        rlva.releaseObject(cuffId)
        assertFalse(rlva.hasException("recvim", bob.toString()))
        assertFalse(rlva.canShareWithAnyResident())

        // retainObjects removes collarId when omitted.
        assertTrue(rlva.retainObjects(emptySet()))
        assertTrue(rlva.canSendIm())
        assertTrue(rlva.canReceiveIm())
        assertEquals(0, rlva.activeCount)

        // clearAll clears both restrictions and exceptions immediately.
        val _ = rlva.processCommand(collarId, "Collar", "@sendim=n,sendim:$bob=add")
        assertFalse(rlva.canSendIm(alice))
        rlva.clearAll()
        assertTrue(rlva.canSendIm(alice))
        assertEquals(0, rlva.activeCount)
    }

    @Test
    fun safetyOverridesRestoreImAccessImmediately() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()
        val _ = rlva.processCommand(objId, "Collar", "@sendim=n,recvim=n")
        assertFalse(rlva.canSendIm())
        assertFalse(rlva.canReceiveIm())

        // Disabling RLVa restores IM access immediately.
        rlva.enabled = false
        assertTrue(rlva.canSendIm())
        assertTrue(rlva.canReceiveIm())

        // Re-enabling and blocking CHAT_AND_IM category prevents new IM restrictions.
        rlva.enabled = true
        rlva.clearAll()
        rlva.trustPolicy = rlva.trustPolicy.withCategoryAllowed(RlvaCommandCategory.CHAT_AND_IM, false)
        val _ = rlva.processCommand(objId, "Collar", "@sendim=n,recvim=n")
        assertTrue(rlva.canSendIm())
        assertTrue(rlva.canReceiveIm())
    }

    @Test
    fun outgoingImPathsEnforceSendImAndAllowExemptionsLindenAndTypingStop() = runBlocking {
        FakeImSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val blockedPeer = UUID.randomUUID()
                val exemptPeer = UUID.randomUUID()
                val lindenPeer = UUID.randomUUID()
                val groupId = UUID.randomUUID()

                // First start typing while unrestricted so TYPING_STOP cleanup can be verified while restricted.
                session.setImTyping(blockedPeer, true)
                sim.signal.awaitCondition(2_000L, "initial TYPING_START") {
                    sim.sentIms.any { it.dialog == ImDialog.TYPING_START }
                }
                sim.sentIms.clear()

                // Start a conference session while unrestricted so we can test sendConferenceChat under restriction.
                val confId = session.startConferenceSession(listOf(blockedPeer, exemptPeer), title = "Team")
                assertNotNull(confId)
                sim.signal.awaitCondition(2_000L, "SESSION_CONFERENCE_START") {
                    sim.sentIms.any { it.dialog == ImDialog.SESSION_CONFERENCE_START }
                }
                sim.sentIms.clear()

                // Activate @sendim=n with exception for exemptPeer.
                val _ = session.rlva.processCommand(collarId, "Collar", "@sendim=n,sendim:$exemptPeer=add")

                // 1. Outgoing 1:1 IM to blockedPeer is blocked and emits SessionNoticeReason.RlvaImRestricted.
                val noticeDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.first()
                }
                session.sendInstantMessage(blockedPeer, "hello blocked", peerName = "Blocked Resident")
                val notice = noticeDeferred.await() as ViewerNotice.Error
                assertEquals(SessionNoticeReason.RlvaImRestricted, notice.typedReason)
                assertTrue("No IM packet should be sent for blocked peer", sim.sentIms.isEmpty())
                assertTrue("Blocked outgoing IM must not be appended to chat", session.chat.value.none { it.text == "hello blocked" })

                // 2. TYPING_START to blockedPeer is blocked, but TYPING_STOP cleanup is still allowed!
                session.setImTyping(blockedPeer, false)
                sim.signal.awaitCondition(2_000L, "TYPING_STOP cleanup") {
                    sim.sentIms.any { it.dialog == ImDialog.TYPING_STOP }
                }
                sim.sentIms.clear()
                session.setImTyping(blockedPeer, true)
                assertTrue("TYPING_START must be suppressed while restricted", sim.sentIms.none { it.dialog == ImDialog.TYPING_START })

                // 3. Group chat, conference start, and conference send are blocked.
                session.sendGroupChat(groupId, "blocked group msg")
                assertNull(session.startConferenceSession(listOf(blockedPeer, exemptPeer), title = "Blocked Conf"))
                session.sendConferenceChat(confId!!, "blocked conf msg")
                assertTrue("No group/conference packets should be sent", sim.sentIms.isEmpty())

                // 4. Presence auto-reply is silently suppressed for blockedPeer.
                session.updatePresenceConfig(
                    PresenceConfig(
                        status = PresenceStatus.BUSY,
                        busyMessage = "Busy right now",
                        autoResponseEnabled = true,
                        autoResponseMessage = "Busy right now",
                    ),
                )
                session.onInstantMessage(
                    im(
                        from = blockedPeer,
                        fromName = "Blocked Resident",
                        dialog = ImDialog.MESSAGE_FROM_AGENT,
                        message = "ping",
                        sessionId = Messages.imSessionId(sim.agent, blockedPeer),
                        to = sim.agent,
                    ),
                )
                assertTrue("Presence auto-reply must be suppressed when @sendim=n is active", sim.sentIms.none { it.dialog == ImDialog.BUSY_AUTO_RESPONSE })

                // 5. Exempted 1:1 IM sends normally.
                session.sendInstantMessage(exemptPeer, "hello exempt", peerName = "Exempt Resident")
                sim.signal.awaitCondition(2_000L, "exempt IM") {
                    sim.sentIms.any { it.message == "hello exempt" }
                }
                sim.sentIms.clear()

                // 6. Linden Lab staff IM sends normally even under @sendim=n.
                session.sendInstantMessage(lindenPeer, "hello linden", peerName = "Governor Linden")
                sim.signal.awaitCondition(2_000L, "linden IM") {
                    sim.sentIms.any { it.message == "hello linden" }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun incomingImPathsEnforceRecvImWhileDeliveringObjectImsLindenAndOffers() = runTest {
        val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
        val session = createTestViewerSession(http, backgroundScope)
        try {
            session.setRlvaEnabled(true)
            val collarId = UUID.randomUUID()
            val blockedSender = UUID.randomUUID()
            val exemptSender = UUID.randomUUID()
            val lindenSender = UUID.randomUUID()
            val objectId = UUID.randomUUID()
            val groupId = UUID.randomUUID()
            val confId = UUID.randomUUID()
            val selfId = UUID.randomUUID()

            // Restrict all incoming IMs except exemptSender.
            val _ = session.rlva.processCommand(collarId, "Collar", "@recvim=n,recvim:$exemptSender=add")

            // 1. Live 1:1 IM from blockedSender is suppressed.
            session.onInstantMessage(
                im(from = blockedSender, fromName = "Blocked Resident", dialog = ImDialog.MESSAGE_FROM_AGENT, message = "secret live"),
            )
            // 2. Offline 1:1 IM from blockedSender is suppressed.
            session.onInstantMessage(
                im(from = blockedSender, fromName = "Blocked Resident", dialog = ImDialog.MESSAGE_FROM_AGENT, message = "secret offline", offline = 1),
            )
            // 3. Busy auto-response from blockedSender is suppressed.
            session.onInstantMessage(
                im(from = blockedSender, fromName = "Blocked Resident", dialog = ImDialog.BUSY_AUTO_RESPONSE, message = "I am busy"),
            )
            // 4. Typing start from blockedSender is suppressed.
            session.onInstantMessage(
                im(from = blockedSender, fromName = "Blocked Resident", dialog = ImDialog.TYPING_START, message = ""),
            )
            assertFalse(blockedSender in session.typingPeers.value)

            // 5. Group SESSION_SEND and Conference SESSION_INVITE are suppressed.
            session.onInstantMessage(
                im(from = blockedSender, fromName = "Blocked Resident", dialog = ImDialog.SESSION_SEND, sessionId = groupId, message = "blocked group", fromGroup = true),
            )
            session.onInstantMessage(
                im(from = blockedSender, fromName = "Blocked Resident", dialog = ImDialog.SESSION_INVITE, sessionId = confId, message = "join conf", fromGroup = false),
            )
            assertTrue(session.groupChat.value[groupId].orEmpty().isEmpty())
            assertTrue(session.offers.value.none { it is PendingOffer.ConferenceInvitation })

            // 6. Exempted 1:1 IM arrives.
            session.onInstantMessage(
                im(from = exemptSender, fromName = "Exempt Resident", dialog = ImDialog.MESSAGE_FROM_AGENT, message = "allowed exempt"),
            )
            assertTrue(session.chat.value.any { it.kind == ChatKind.IM && it.text == "allowed exempt" })

            // 7. Linden Lab staff IM arrives even under @recvim=n.
            session.onInstantMessage(
                im(from = lindenSender, fromName = "Support Linden", dialog = ImDialog.MESSAGE_FROM_AGENT, message = "linden support"),
            )
            assertTrue(session.chat.value.any { it.kind == ChatKind.IM && it.text == "linden support" })

            // 8. Scripted object IM (MESSAGE_FROM_OBJECT) arrives even under @recvim=n.
            session.onInstantMessage(
                im(from = objectId, fromName = "Rental Box", dialog = ImDialog.MESSAGE_FROM_OBJECT, message = "object notice"),
            )
            assertTrue(session.chat.value.any { it.kind == ChatKind.OBJECT_IM && it.text == "object notice" })

            // 9. Non-IM dialogs (e.g. FRIENDSHIP_OFFERED) are not blocked by @recvim=n.
            session.onInstantMessage(
                im(from = blockedSender, fromName = "Blocked Resident", dialog = ImDialog.FRIENDSHIP_OFFERED, sessionId = UUID.randomUUID(), message = "be friends?"),
            )
            assertTrue(session.offers.value.any { it is PendingOffer.Friend && it.fromAgentId == blockedSender })

            // 10. Parameterized @recvim:<uuid>=n registers an exception under @recvim=n and clears with =rem.
            session.rlva.clearAll()
            val _ = session.rlva.processCommand(collarId, "Collar", "@recvim=n,recvim:$exemptSender=n")
            session.onInstantMessage(
                im(from = blockedSender, fromName = "Blocked Resident", dialog = ImDialog.MESSAGE_FROM_AGENT, message = "n-alias blocked", to = selfId),
            )
            session.onInstantMessage(
                im(from = exemptSender, fromName = "Exempt Resident", dialog = ImDialog.MESSAGE_FROM_AGENT, message = "n-alias allowed", to = selfId),
            )
            assertTrue(session.chat.value.none { it.text == "n-alias blocked" })
            assertTrue(session.chat.value.any { it.text == "n-alias allowed" })

            val _ = session.rlva.processCommand(collarId, "Collar", "@recvim:$exemptSender=rem")
            session.onInstantMessage(
                im(from = exemptSender, fromName = "Exempt Resident", dialog = ImDialog.MESSAGE_FROM_AGENT, message = "after rem blocked", to = selfId),
            )
            assertTrue(session.chat.value.none { it.text == "after rem blocked" })
        } finally {
            session.logout()
        }
    }

    @Test
    fun groupImExceptionsAndDirectionalDenialsResolveGroupNamesAndIsolateConferencesAndLinden() = runBlocking {
        FakeImSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val collarId = UUID.randomUUID()
                val buildersId = UUID.randomUUID()
                val rpId = UUID.randomUUID()
                val peerA = UUID.randomUUID()
                val peerB = UUID.randomUUID()
                val lindenId = UUID.randomUUID()

                // Populate session groups so group names are resolved from ViewerSession._groups.
                session._groups.value = listOf(
                    GroupInfo(id = buildersId, name = "Builders Brewery", acceptNotices = true),
                    GroupInfo(id = rpId, name = "Roleplay Guild", acceptNotices = true),
                )

                // Start a conference while unrestricted so we can verify allgroups never leaks to conferences.
                val confId = session.startConferenceSession(listOf(peerA, peerB), title = "Ad-hoc Team")
                assertNotNull(confId)
                sim.signal.awaitCondition(2_000L, "SESSION_CONFERENCE_START") {
                    sim.sentIms.any { it.dialog == ImDialog.SESSION_CONFERENCE_START }
                }
                sim.sentIms.clear()

                // 1. @sendim=n + @sendim:Builders Brewery=add allows sending to Builders Brewery, blocks Roleplay Guild and conference.
                val _ = session.rlva.processCommand(collarId, "Collar", "@sendim=n,sendim:Builders Brewery=add")
                session.sendGroupChat(rpId, "blocked rp msg")
                session.sendConferenceChat(confId!!, "blocked conf msg")
                assertTrue("Non-exempt group and conference must be blocked", sim.sentIms.isEmpty())

                session.sendGroupChat(buildersId, "hello builders")
                sim.signal.awaitCondition(2_000L, "exempt group send") {
                    sim.sentIms.any { it.dialog == ImDialog.SESSION_SEND && it.sessionId == buildersId && it.message == "hello builders" }
                }
                sim.sentIms.clear()

                // 2. @sendim=n + @sendim:allgroups=add allows any group while still blocking conference and 1:1 IM.
                session.rlva.clearAll()
                val _ = session.rlva.processCommand(collarId, "Collar", "@sendim=n,sendim:allgroups=add")
                session.sendGroupChat(rpId, "hello allgroups rp")
                sim.signal.awaitCondition(2_000L, "allgroups group send") {
                    sim.sentIms.any { it.dialog == ImDialog.SESSION_SEND && it.sessionId == rpId && it.message == "hello allgroups rp" }
                }
                sim.sentIms.clear()
                session.sendConferenceChat(confId, "conf still blocked under allgroups")
                session.sendInstantMessage(peerA, "dm still blocked under allgroups", peerName = "Peer A")
                assertTrue("allgroups exception must not exempt conference or 1:1 IM", sim.sentIms.isEmpty())

                // 3. @sendimto:allgroups=n blocks group sends even when global @sendim=n is off, while leaving 1:1 and conference open.
                session.rlva.clearAll()
                val _ = session.rlva.processCommand(collarId, "Collar", "@sendimto:allgroups=n")
                session.sendGroupChat(buildersId, "denied by sendimto allgroups")
                assertTrue("sendimto:allgroups=n must block group send", sim.sentIms.isEmpty())
                session.sendConferenceChat(confId, "conf open under sendimto allgroups")
                sim.signal.awaitCondition(2_000L, "conference send open") {
                    sim.sentIms.any { it.dialog == ImDialog.SESSION_SEND && it.sessionId == confId && it.message == "conf open under sendimto allgroups" }
                }
                sim.sentIms.clear()

                // 4. @startim=n + @startim:allgroups=add allows starting a new group session, while @startimto:allgroups=n blocks it.
                val newGroupId = UUID.randomUUID()
                session.rlva.clearAll()
                val _ = session.rlva.processCommand(collarId, "Collar", "@startim=n,startim:allgroups=add")
                assertTrue(RlvaImGate.canStartGroupSession(session.rlva, newGroupId, groupName = "New Group"))
                assertFalse(RlvaImGate.canStartIm(session.rlva, peerA, targetName = "Peer A"))
                session.rlva.clearAll()
                val _ = session.rlva.processCommand(collarId, "Collar", "@startimto:allgroups=n")
                assertFalse(RlvaImGate.canStartGroupSession(session.rlva, newGroupId, groupName = "New Group"))
                assertTrue(RlvaImGate.canStartIm(session.rlva, peerA, targetName = "Peer A"))

                // 5. Incoming group messages honor @recvim:<group_name>=add, @recvimfrom:<group_name>=n, conference isolation, and Linden staff exemption.
                session.rlva.clearAll()
                val _ = session.rlva.processCommand(collarId, "Collar", "@recvim=n,recvim:Builders Brewery=add")
                session.onInstantMessage(
                    im(from = peerA, fromName = "Peer A", dialog = ImDialog.SESSION_SEND, sessionId = buildersId, message = "allowed builders recv", fromGroup = true),
                )
                session.onInstantMessage(
                    im(from = peerA, fromName = "Peer A", dialog = ImDialog.SESSION_SEND, sessionId = rpId, message = "blocked rp recv", fromGroup = true),
                )
                session.onInstantMessage(
                    im(from = peerA, fromName = "Peer A", dialog = ImDialog.SESSION_SEND, sessionId = confId, message = "blocked conf recv", fromGroup = false),
                )
                assertTrue(session.groupChat.value[buildersId].orEmpty().any { it.text == "allowed builders recv" })
                assertTrue(session.groupChat.value[rpId].orEmpty().none { it.text == "blocked rp recv" })
                assertTrue(session.conferenceChat.value[confId].orEmpty().none { it.text == "blocked conf recv" })

                // Directional @recvimfrom:Roleplay Guild=n blocks non-Linden in Roleplay Guild while allowing Builders Brewery, conference, and Linden staff.
                session.rlva.clearAll()
                val _ = session.rlva.processCommand(collarId, "Collar", "@recvimfrom:Roleplay Guild=n")
                session.onInstantMessage(
                    im(from = peerA, fromName = "Peer A", dialog = ImDialog.SESSION_SEND, sessionId = rpId, message = "denied rp member", fromGroup = true),
                )
                session.onInstantMessage(
                    im(from = lindenId, fromName = "Governor Linden", dialog = ImDialog.SESSION_SEND, sessionId = rpId, message = "linden in rp", fromGroup = true),
                )
                session.onInstantMessage(
                    im(from = peerA, fromName = "Peer A", dialog = ImDialog.SESSION_SEND, sessionId = buildersId, message = "open builders", fromGroup = true),
                )
                assertTrue(session.groupChat.value[rpId].orEmpty().none { it.text == "denied rp member" })
                assertTrue(session.groupChat.value[rpId].orEmpty().any { it.text == "linden in rp" })
                assertTrue(session.groupChat.value[buildersId].orEmpty().any { it.text == "open builders" })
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
        fromGroup: Boolean = false,
        offline: Int = 0,
    ): Incoming.InstantMessage = Incoming.InstantMessage(
        fromGroup = fromGroup,
        fromAgentId = from,
        toAgentId = to,
        regionId = Messages.NULL_UUID,
        position = floatArrayOf(128f, 128f, 25f),
        offline = offline,
        dialog = dialog,
        sessionId = sessionId,
        timestamp = 0L,
        fromName = fromName,
        message = message,
        binaryBucket = ByteArray(0),
    )
}
