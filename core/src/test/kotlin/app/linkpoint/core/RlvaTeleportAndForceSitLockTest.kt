package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ImDialog
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RlvaTeleportAndForceSitLockTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun fakeSimLogin(sim: FakeSim) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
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
    )

    private fun injectLure(
        sim: FakeSim,
        fromId: UUID,
        fromName: String,
        message: String,
        offline: Int = 0,
    ) {
        sim.inject(
            Outgoing(
                Msg.ImprovedInstantMessage,
                WireWriter()
                    .uuid(fromId)
                    .uuid(UUID(0, 0))
                    .bool(false)
                    .uuid(sim.agent)
                    .u32(0)
                    .uuid(UUID(0, 0))
                    .vec3(0f, 0f, 0f)
                    .u8(offline)
                    .u8(ImDialog.LURE_USER)
                    .uuid(UUID.randomUUID())
                    .u32(0)
                    .str1(fromName)
                    .str2(message)
                    .bin2(ByteArray(0))
                    .u32(0)
                    .toByteArray(),
                true,
            ),
        )
    }

    @Test
    fun canForceUnsitByEnforcesCrossObjectOwnershipAndAllowsSelfOverride() {
        val engine = RlvaEngine(enabled = true)
        val lockerA = UUID.randomUUID()
        val lockerB = UUID.randomUUID()
        val other = UUID.randomUUID()

        assertTrue(engine.canForceUnsitBy(other))
        assertTrue(engine.canForceUnsitBy(null))

        val _ = engine.processCommand(lockerA, "LockerA", "@unsit=n")
        assertTrue("Same object holding @unsit=n may override", engine.canForceUnsitBy(lockerA))
        assertFalse("Different object must be blocked by LockerA's @unsit=n", engine.canForceUnsitBy(other))
        assertFalse("Null issuer must be blocked when any object holds @unsit=n", engine.canForceUnsitBy(null))

        // Second object also locks @unsit=n: neither object alone may override the other's lock.
        val _ = engine.processCommand(lockerB, "LockerB", "@unsit=n")
        assertFalse(engine.canForceUnsitBy(lockerA))
        assertFalse(engine.canForceUnsitBy(lockerB))

        // Clearing LockerB restores LockerA's self-override.
        val _ = engine.processCommand(lockerB, "LockerB", "@unsit=y")
        assertTrue(engine.canForceUnsitBy(lockerA))
        assertFalse(engine.canForceUnsitBy(lockerB))

        // Disabling RLVa allows all force-unsit callers.
        engine.enabled = false
        assertTrue(engine.canForceUnsitBy(other))
        assertTrue(engine.canForceUnsitBy(null))
    }

    @Test
    fun forceCommandsCarrySourceObjectId() {
        val engine = RlvaEngine(enabled = true)
        val issuer = UUID.randomUUID()
        val seat = UUID.randomUUID()

        assertEquals(
            listOf(RlvaEffect.ForceSit(seat, sourceObjectId = issuer)),
            engine.processCommand(issuer, "Relay", "@sit:$seat=force"),
        )
        assertEquals(
            listOf(RlvaEffect.ForceSitGround(sourceObjectId = issuer)),
            engine.processCommand(issuer, "Relay", "@sitground=force"),
        )
        assertEquals(
            listOf(RlvaEffect.ForceUnsit(sourceObjectId = issuer)),
            engine.processCommand(issuer, "Relay", "@unsit=force"),
        )
        val tpEffects = engine.processCommand(issuer, "Relay", "@tpto:256128/256128/30=force")
        assertEquals(1, tpEffects.size)
        val tp = tpEffects.single() as RlvaEffect.ForceTeleport
        assertEquals(issuer, tp.sourceObjectId)
    }

    @Test
    fun acceptTpQueryHelpersSupportGlobalPerSenderAndOverrideTplure() {
        val engine = RlvaEngine(enabled = true)
        val collar = UUID.randomUUID()
        val trusted = UUID.randomUUID()
        val stranger = UUID.randomUUID()

        assertFalse(engine.shouldAutoAcceptTeleportLure(trusted))
        assertTrue(engine.canAcceptTeleportLure(trusted))

        val _ = engine.processCommand(collar, "Collar", "@tplure=n,accepttp:$trusted=add")
        assertTrue(engine.shouldAutoAcceptTeleportLure(trusted))
        assertFalse(engine.shouldAutoAcceptTeleportLure(stranger))
        assertTrue("@accepttp:<uuid> must allow accepting lure even under @tplure=n", engine.canAcceptTeleportLure(trusted))
        assertFalse(engine.canAcceptTeleportLure(stranger))

        // Global @accepttp=add applies to all senders.
        val _ = engine.processCommand(collar, "Collar", "@accepttp=add")
        assertTrue(engine.shouldAutoAcceptTeleportLure(stranger))
        assertTrue(engine.canAcceptTeleportLure(stranger))

        // Disabled RLVa never auto-accepts.
        engine.enabled = false
        assertFalse(engine.shouldAutoAcceptTeleportLure(trusted))
        assertFalse(engine.shouldAutoAcceptTeleportLure(stranger))
    }

    @Test
    fun crossObjectUnsitLockBlocksForceUnsitSitSitGroundAndTptoWhileSameObjectSucceeds() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Cross Lock", "pw", deviceId = "rlva-cross-lock"),
                )
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                val otherSeatId = UUID(0x1234, 2L)
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent for initial bench") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on bench") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                session.setRlvaEnabled(true)
                val lockerId = UUID.randomUUID()
                val intruderId = UUID.randomUUID()
                grid.sendOwnerSay(lockerId, "Locker", "@unsit=n")
                val _ = session.rlvaRestrictions.awaitState(what = "Locker @unsit=n active") {
                    !session.rlva.canUnsit()
                }

                val standUpBefore = grid.standUpCount.get()
                val sitReqsBefore = grid.sitRequestsReceived.size
                val groundSitBefore = grid.sitOnGroundCount.get()
                val tpBefore = grid.packetsReceived.count { it == Msg.TeleportLocationRequest }
                val noticesBefore = notices.value.size

                val regionHandle = session.region.value!!.handle
                val globalX = (regionHandle ushr 32) + 150L
                val globalY = (regionHandle and 0xFFFFFFFFL) + 150L

                // Cross-object force commands from intruderId must all be blocked while seated.
                grid.sendOwnerSay(intruderId, "Intruder", "@unsit=force")
                grid.sendOwnerSay(intruderId, "Intruder", "@sit:$otherSeatId=force")
                grid.sendOwnerSay(intruderId, "Intruder", "@sitground=force")
                grid.sendOwnerSay(intruderId, "Intruder", "@tpto:$globalX/$globalY/35=force")
                // Barrier command ensures all prior owner-say commands were processed.
                grid.sendOwnerSay(intruderId, "Intruder", "@recvchat=n")
                val _ = session.rlvaRestrictions.awaitState(what = "barrier processed") {
                    !session.rlva.canReceiveChat()
                }

                assertEquals("Cross-object @unsit=force must be blocked", standUpBefore, grid.standUpCount.get())
                assertEquals("Cross-object @sit:<uuid>=force while seated must be blocked", sitReqsBefore, grid.sitRequestsReceived.size)
                assertEquals("Cross-object @sitground=force while seated must be blocked", groundSitBefore, grid.sitOnGroundCount.get())
                assertEquals("Cross-object @tpto:...=force while seated must be blocked", tpBefore, grid.packetsReceived.count { it == Msg.TeleportLocationRequest })
                assertTrue("Avatar must remain seated", session.isSeated.value)
                assertEquals("Blocked force commands must not emit manual RLVa error notices", noticesBefore, notices.value.size)

                // Same-object @unsit=force from lockerId succeeds and unparents the avatar.
                grid.sendOwnerSay(lockerId, "Locker", "@unsit=force")
                grid.awaitCondition(timeoutMs = 3_000L, what = "same-object @unsit=force sent") {
                    it.standUpCount.get() > standUpBefore
                }
                val _ = session.scene.awaitSceneValue(what = "avatar unparented by same-object @unsit=force") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                val _ = session.isSeated.awaitState(what = "avatar standing") { !it }

                // While unseated, intruderId's @sit:<uuid>=force succeeds even though lockerId still holds @unsit=n and @sit=n.
                grid.sendOwnerSay(lockerId, "Locker", "@sit=n")
                val _ = session.rlvaRestrictions.awaitState(what = "Locker @sit=n active") { !session.rlva.canSit() }
                grid.sendOwnerSay(intruderId, "Intruder", "@sit:$otherSeatId=force")
                grid.awaitCondition(timeoutMs = 3_000L, what = "unseated @sit=force sent despite @sit=n and @unsit=n") {
                    it.sitRequestsReceived.any { req -> req.first == otherSeatId }
                }
                val _ = session.isSeated.awaitState(what = "avatar seated on otherSeatId") { it }

                // Same-object @tpto:...=force from lockerId succeeds while seated.
                grid.sendOwnerSay(lockerId, "Locker", "@tpto:$globalX/$globalY/35=force")
                grid.awaitCondition(timeoutMs = 3_000L, what = "same-object @tpto=force sent") {
                    it.packetsReceived.count { p -> p == Msg.TeleportLocationRequest } > tpBefore
                }

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun acceptTpAutoAcceptsLureWhileBusyAndFallsThroughWithoutToastWhenSeatedUnderUnsit() = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val notices = session.notices.recordIn(scope)
            try {
                session.connect(fakeSimLogin(sim))
                val _ = session.state.awaitState(what = "CONNECTED") { it == ConnectionState.CONNECTED }

                val collarId = UUID.randomUUID()
                val controllerAvatarId = UUID.randomUUID()
                val otherAvatarId = UUID.randomUUID()

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(
                    collarId,
                    "Collar",
                    "@tplure=n,accepttp:$controllerAvatarId=add",
                )
                session.updatePresenceConfig(
                    PresenceConfig(
                        status = PresenceStatus.BUSY,
                        busyMessage = "Busy right now",
                        busyAutoDeclineTp = true,
                        autoAcceptFriendTp = false,
                    ),
                )

                // 1. @accepttp lure from controllerAvatarId auto-accepts even while Busy and under @tplure=n.
                injectLure(sim, controllerAvatarId, "Controller", "Teleporting you now")
                val _ = sim.awaitState(what = "@accepttp lure sent TeleportLureRequest") {
                    sim.packets.any { it.first == Msg.TeleportLureRequest }
                }
                assertTrue(
                    "Auto-accepted @accepttp lure must not send DENY_LURE while Busy",
                    sim.imsSent.none { it.first == ImDialog.DENY_LURE && it.second == controllerAvatarId },
                )
                assertTrue(
                    "Auto-accepted @accepttp lure must not remain queued in offers",
                    session.offers.value.none { it is PendingOffer.Lure && it.fromAgentId == controllerAvatarId },
                )

                // 2. Non-exempt stranger lure is still auto-declined while Busy.
                injectLure(sim, otherAvatarId, "Stranger", "Random lure")
                val _ = sim.awaitState(what = "stranger lure auto-declined while Busy") {
                    sim.imsSent.any { it.first == ImDialog.DENY_LURE && it.second == otherAvatarId }
                }

                // 3. Seated under @unsit=n: @accepttp lure must NOT auto-accept, must NOT send DENY_LURE,
                //    must NOT emit a manual error toast, and must fall through to pending offers.
                val _ = session.rlva.processCommand(collarId, "Collar", "@unsit=n")
                assertTrue(session.sitOnGround())
                assertTrue(session.isSeated.value)
                val lureCountBeforeSeated = sim.packets.count { it.first == Msg.TeleportLureRequest }
                val noticesBeforeSeated = notices.value.size

                injectLure(sim, controllerAvatarId, "Controller", "Blocked while seated")
                val _ = session.offers.awaitState(what = "seated @accepttp lure queued as pending offer") { list ->
                    list.any { it is PendingOffer.Lure && it.text == "Blocked while seated" }
                }
                assertEquals(
                    "Seated @unsit=n must block @accepttp auto-accept",
                    lureCountBeforeSeated,
                    sim.packets.count { it.first == Msg.TeleportLureRequest },
                )
                assertTrue(
                    "Seated @accepttp lure must not be auto-declined while Busy",
                    sim.imsSent.none { it.first == ImDialog.DENY_LURE && it.second == controllerAvatarId },
                )
                assertEquals(
                    "Seated @accepttp lure must not emit a manual error toast",
                    noticesBeforeSeated,
                    notices.value.filterIsInstance<ViewerNotice.Error>().size,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun fullRegionAutoRetryCancelsWithoutNoticeAndManualRetryEmitsNoticeWhenSeatedUnderUnsit() = runTest {
        val session = createTestViewerSession(
            http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
            scope = backgroundScope,
        ).apply {
            _state.value = ConnectionState.CONNECTED
            fullRegionAutoRetryDelaysMs = listOf(40L, 60L)
            fullRegionAutoRetryTickMs = 15L
        }
        val notices = session.notices.recordIn(backgroundScope)

        session.startTeleportSession("CrowdedRegion")
        session.handleTeleportFailedForTest("region_full")
        runCurrent()
        assertNotNull("Expected autoRetry countdown to be active before seating", session.teleportSession.value?.autoRetry)
        val errorsBeforeAutoRetry = notices.value.filterIsInstance<ViewerNotice.Error>().size

        // Sit down and activate @unsit=n while the auto-retry timer is pending.
        session.setRlvaEnabled(true)
        session._isSeated.value = true
        val collarId = UUID.randomUUID()
        val _ = session.rlva.processCommand(collarId, "Collar", "@unsit=n")

        advanceTimeBy(100L)
        runCurrent()

        val afterAutoRetry = session.teleportSession.value
        assertNotNull(afterAutoRetry)
        assertEquals(TeleportPhase.FAILED, afterAutoRetry!!.phase)
        assertNull("Auto-retry must cancel cleanly when seated under @unsit=n", afterAutoRetry.autoRetry)
        assertEquals(
            "Cancelled auto-retry must not emit manual RLVa error notices",
            errorsBeforeAutoRetry,
            notices.value.filterIsInstance<ViewerNotice.Error>().size,
        )

        // Manual retry while seated under @unsit=n must stay failed and emit RlvaTeleportSeatedRestricted.
        session.retryTeleport()
        runCurrent()
        assertEquals(TeleportPhase.FAILED, session.teleportSession.value?.phase)
        val seatedErrors = notices.value.filterIsInstance<ViewerNotice.Error>()
        assertEquals(errorsBeforeAutoRetry + 1, seatedErrors.size)
        assertEquals(SessionNoticeReason.RlvaTeleportSeatedRestricted, seatedErrors.last().typedReason)
    }

    @Test
    fun failedTeleportLureRetryEnforcesTplureAndAcceptTpInsteadOfTploc() = runBlocking {
        FakeSim("Origin", 1000, 1001).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
                scope = scope,
            )
            try {
                val notices = session.notices.recordIn(scope)
                session.connect(fakeSimLogin(sim))
                val _ = session.region.awaitStateValue(what = "Origin region") { it?.takeIf { r -> r.name == "Origin" } }

                session.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()
                val senderId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarId, "Collar", "@tploc=n")
                assertFalse(session.rlva.canTeleportLocation())
                assertTrue(session.rlva.canAcceptTeleportLure(senderId))

                injectLure(sim, senderId, "Alice Resident", "Come visit!")
                val lure = session.offers.awaitStateValue(what = "pending lure offer") { list ->
                    list.filterIsInstance<PendingOffer.Lure>().firstOrNull { it.fromAgentId == senderId }
                }
                session.acceptOffer(lure)
                assertEquals(senderId, session.preservedFailedTeleportLureSenderId)
                val initialLureRequests = sim.awaitState(what = "initial TeleportLureRequest") {
                    sim.packets.count { it.first == Msg.TeleportLureRequest }.takeIf { it >= 1 }
                }

                // Fail the lure teleport and retry while @tploc=n is active: must be allowed because it is a lure.
                session.handleTeleportFailedForTest("teleport_failed")
                assertEquals(senderId, session.preservedFailedTeleportLureSenderId)
                assertNotNull("Expected preservedFailedTeleportRequest after failure", session.preservedFailedTeleportRequest)
                assertEquals(TeleportPhase.FAILED, session.teleportSession.value?.phase)
                session.retryTeleport()
                val afterFirstRetryRequests = sim.awaitState(what = "first retried TeleportLureRequest under @tploc=n") {
                    sim.packets.count { it.first == Msg.TeleportLureRequest }.takeIf { it > initialLureRequests }
                }
                assertTrue(
                    "Lure retry under @tploc=n must not emit RlvaTeleportLocationRestricted",
                    notices.value.filterIsInstance<ViewerNotice.Error>()
                        .none { it.typedReason == SessionNoticeReason.RlvaTeleportLocationRestricted },
                )

                // Fail the retried lure again and activate @tplure=n: retry must now be blocked with RlvaTeleportLureRestricted.
                session.handleTeleportFailedForTest("teleport_failed")
                val _ = session.rlva.processCommand(collarId, "Collar", "@tplure=n")
                assertFalse(session.rlva.canAcceptTeleportLure(senderId))
                session.retryTeleport()
                assertEquals(TeleportPhase.FAILED, session.teleportSession.value?.phase)
                val blockedError = notices.awaitStateValue(what = "RlvaTeleportLureRestricted notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>()
                        .lastOrNull { it.typedReason == SessionNoticeReason.RlvaTeleportLureRestricted }
                }
                assertEquals(SessionNoticeReason.RlvaTeleportLureRestricted, blockedError.typedReason)
                assertEquals(
                    "Blocked lure retry must not send TeleportLureRequest",
                    afterFirstRetryRequests,
                    sim.packets.count { it.first == Msg.TeleportLureRequest },
                )

                // Grant @accepttp:<senderId>=add: retry must now succeed again.
                val _ = session.rlva.processCommand(collarId, "Collar", "@accepttp:$senderId=add")
                assertTrue(session.rlva.canAcceptTeleportLure(senderId))
                session.retryTeleport()
                val _ = sim.awaitState(what = "retried TeleportLureRequest under @accepttp") {
                    sim.packets.count { it.first == Msg.TeleportLureRequest }.takeIf { it > afterFirstRetryRequests }
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun fourPartTptoBypassesTplocEnforcesUnsitAndFailsCleanlyOnLookupTimeoutOrMissingRegion() = runBlocking {
        FakeSim("Origin", 1000, 1001).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
                scope = scope,
            )
            try {
                session.connect(fakeSimLogin(sim))
                val _ = session.region.awaitStateValue(what = "Origin region") { it?.takeIf { r -> r.name == "Origin" } }

                session.setRlvaEnabled(true)
                val lockerId = UUID.randomUUID()
                val intruderId = UUID.randomUUID()
                val _ = session.rlva.processCommand(lockerId, "Locker", "@tploc=n")
                assertFalse(session.rlva.canTeleportLocation())

                // Same-region 4-part @tpto bypasses @tploc=n and dispatches TeleportLocationRequest.
                val beforeTpCount = sim.packets.count { it.first == Msg.TeleportLocationRequest }
                assertTrue(
                    session.forceTeleportByName(
                        regionName = "Origin",
                        localX = 64f,
                        localY = 96f,
                        localZ = 32f,
                        sourceObjectId = lockerId,
                    ),
                )
                val _ = sim.awaitState(what = "same-region 4-part @tpto TeleportLocationRequest") {
                    sim.packets.count { it.first == Msg.TeleportLocationRequest }.takeIf { it > beforeTpCount }
                }

                // Seated under @unsit=n: foreign object blocked, owning object allowed.
                session._isSeated.value = true
                val _ = session.rlva.processCommand(lockerId, "Locker", "@unsit=n")
                val afterSameRegionCount = sim.packets.count { it.first == Msg.TeleportLocationRequest }
                assertFalse(
                    "Different object must be blocked by @unsit=n during 4-part @tpto",
                    session.forceTeleportByName(
                        regionName = "Origin",
                        localX = 40f,
                        localY = 50f,
                        localZ = 22f,
                        sourceObjectId = intruderId,
                    ),
                )
                assertEquals(
                    afterSameRegionCount,
                    sim.packets.count { it.first == Msg.TeleportLocationRequest },
                )
                assertTrue(
                    "Lock owner must be allowed to override own @unsit=n during 4-part @tpto",
                    session.forceTeleportByName(
                        regionName = "Origin",
                        localX = 40f,
                        localY = 50f,
                        localZ = 22f,
                        sourceObjectId = lockerId,
                    ),
                )
                val _ = session.rlva.processCommand(lockerId, "Locker", "@unsit=y")
                session._isSeated.value = false

                // Region lookup timeout fails cleanly without throwing.
                assertFalse(
                    session.forceTeleportByName(
                        regionName = "UnresponsiveRegion",
                        localX = 128f,
                        localY = 128f,
                        localZ = 25f,
                        sourceObjectId = lockerId,
                        lookupTimeoutMs = 80L,
                    ),
                )
                assertEquals(TeleportPhase.FAILED, session.teleportSession.value?.phase)

                // Empty MapBlockReply (missing region) fails cleanly without throwing.
                val missingRegionJob = scope.launch {
                    sim.awaitState(what = "MapNameRequest for MissingRegion") {
                        Unit.takeIf { sim.packets.any { it.first == Msg.MapNameRequest } }
                    }
                    session.mapReply?.complete(emptyList())
                }
                assertFalse(
                    session.forceTeleportByName(
                        regionName = "MissingRegion",
                        localX = 128f,
                        localY = 128f,
                        localZ = 25f,
                        sourceObjectId = lockerId,
                        lookupTimeoutMs = 2_000L,
                    ),
                )
                missingRegionJob.join()
                assertEquals(TeleportPhase.FAILED, session.teleportSession.value?.phase)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun forceSitSucceedsUnderInteractLockWhileManualSitRemainsBlocked() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Interact ForceSit", "pw", deviceId = "rlva-interact-forcesit"),
                )
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val otherSeatId = UUID(0x1234, 2L)
                session.setRlvaEnabled(true)
                val lockerId = UUID.randomUUID()
                val controllerId = UUID.randomUUID()

                grid.sendOwnerSay(lockerId, "Locker", "@interact=n")
                val _ = session.rlvaRestrictions.awaitState(what = "Locker @interact=n active") {
                    !session.rlva.canInteract() && !session.rlva.canSit()
                }

                // Manual sitOn is blocked under @interact=n.
                assertFalse("Manual sitOn must be blocked under @interact=n", session.sitOn(otherSeatId))
                val blockedNotice = notices.awaitStateValue(what = "manual sitOn emits RlvaSittingRestricted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }
                }
                assertEquals(SessionNoticeReason.RlvaSittingRestricted, blockedNotice.typedReason)
                assertEquals(0, grid.sitRequestsReceived.size)

                val noticesBeforeForce = notices.value.size

                // @sit:<uuid>=force seats the unseated avatar despite @interact=n without emitting error notices.
                grid.sendOwnerSay(controllerId, "Controller", "@sit:$otherSeatId=force")
                grid.awaitCondition(timeoutMs = 3_000L, what = "unseated @sit=force sent despite @interact=n") {
                    it.sitRequestsReceived.any { req -> req.first == otherSeatId }
                }
                val _ = session.isSeated.awaitState(what = "avatar seated on otherSeatId under @interact=n") { it }
                assertEquals(
                    "Forced sit under @interact=n must not emit manual RLVa error notices",
                    noticesBeforeForce,
                    notices.value.size,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }
}
