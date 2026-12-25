package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.data.SavedAccountProfile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionSessionManagerTest {

    private val profileAria = SavedAccountProfile(
        gridKey = Grid.AGNI.key,
        gridLabel = Grid.AGNI.label,
        residentName = "Aria.Trader",
        startLocation = "last",
    )

    private val profileKai = SavedAccountProfile(
        gridKey = Grid.AGNI.key,
        gridLabel = Grid.AGNI.label,
        residentName = "Kai.Builder",
        startLocation = "last",
    )

    private val profileNova = SavedAccountProfile(
        gridKey = Grid.AGNI.key,
        gridLabel = Grid.AGNI.label,
        residentName = "Nova.Host",
        startLocation = "last",
    )

    private class RecordingListener : CompanionEventListener {
        val detachedScopes = mutableListOf<String>()
        val activeCounts = mutableListOf<Int>()
        val incomingIms = mutableListOf<Pair<String, ChatEntry>>()
        val payments = mutableListOf<Pair<String, PaymentNotice>>()
        val offers = mutableListOf<Pair<String, PendingOffer.InventoryOffer>>()
        val groupNotices = mutableListOf<Pair<String, GroupNotice>>()

        override fun onCompanionSessionDetached(accountScope: String) {
            val _ = detachedScopes.add(accountScope)
        }

        override fun onCompanionStateChanged(activeCount: Int) {
            val _ = activeCounts.add(activeCount)
        }

        override fun onCompanionIncomingIm(
            accountScope: String,
            residentName: String,
            entry: ChatEntry,
        ) {
            val _ = incomingIms.add(accountScope to entry)
        }

        override fun onCompanionPaymentNotice(
            accountScope: String,
            residentName: String,
            notice: PaymentNotice,
        ) {
            val _ = payments.add(accountScope to notice)
        }

        override fun onCompanionInventoryOffer(
            accountScope: String,
            residentName: String,
            offer: PendingOffer.InventoryOffer,
            timestampMs: Long,
        ) {
            val _ = offers.add(accountScope to offer)
        }

        override fun onCompanionGroupNotice(
            accountScope: String,
            residentName: String,
            notice: GroupNotice,
        ) {
            val _ = groupNotices.add(accountScope to notice)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun createManager(
        testScope: TestScope,
        primaryScope: () -> String = { "secondlife|primary.resident" },
        listener: CompanionEventListener = RecordingListener(),
        createdSessions: MutableMap<String, ViewerSession> = LinkedHashMap(),
        isAltActivelyViewed: (String) -> Boolean = { false },
        maxCompanionSessionsProvider: () -> Int = { CompanionSessionManager.MAX_COMPANION_SESSIONS },
        deviceTierProvider: () -> DeviceTier = { DeviceTier.STANDARD },
        heartbeatAction: suspend (ViewerSession, Long) -> Unit = { session, timeoutMs ->
            session.onBackgroundHeartbeatAndFlush(timeoutMs = timeoutMs)
        },
        completePendingPauseAction: (ViewerSession) -> Unit = { session ->
            session.completePendingBackgroundPause()
        },
        probeAfterHandoverAction: suspend (ViewerSession) -> Unit = { session ->
            session.probeOrReconnectAfterHandover()
        },
        loginAction: suspend (
            grid: Grid,
            profile: SavedAccountProfile,
            password: String,
            mfaHash: String,
            endpointPolicy: EndpointPolicy,
        ) -> LoginResult = { _, _, _, _, _ ->
            kotlinx.coroutines.awaitCancellation()
        },
    ): CompanionSessionManager = CompanionSessionManager(
        parentScope = testScope.backgroundScope,
        activePrimaryAccountScope = primaryScope,
        endpointPolicyForGrid = { EndpointPolicy.forGrid(allowsLocal = false) },
        sessionFactory = { _, accountScope, policy, sessionScope ->
            val session = CompanionSessionManager.createHeadlessCompanionSession(
                http = UrlConnectionHttp(endpointPolicy = policy),
                eventQueueHttp = UrlConnectionHttp(endpointPolicy = policy),
                scope = sessionScope,
                endpointPolicy = policy,
            )
            createdSessions[accountScope] = session
            session
        },
        loginAction = loginAction,
        listener = listener,
        clock = { 1_700_000_000_000L },
        isAltActivelyViewed = isAltActivelyViewed,
        maxCompanionSessionsProvider = maxCompanionSessionsProvider,
        deviceTierProvider = deviceTierProvider,
        heartbeatAction = heartbeatAction,
        completePendingPauseAction = completePendingPauseAction,
        probeAfterHandoverAction = probeAfterHandoverAction,
    )

    @Test
    fun startCompanionRespectsMaxTwoConcurrentAlts() = runTest(UnconfinedTestDispatcher()) {
        val manager = createManager(this)

        val first = manager.startCompanion(
            profile = profileAria,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue(first is CompanionStartResult.Started)
        assertEquals(1, manager.activeSessionCount())

        val duplicate = manager.startCompanion(
            profile = profileAria,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue(duplicate is CompanionStartResult.AlreadyActive)
        assertEquals(1, manager.activeSessionCount())

        val second = manager.startCompanion(
            profile = profileKai,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue(second is CompanionStartResult.Started)
        assertEquals(2, manager.activeSessionCount())

        val third = manager.startCompanion(
            profile = profileNova,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertEquals(CompanionStartResult.LimitReached, third)
        assertEquals(2, manager.activeSessionCount())

        manager.disconnectAll()
    }

    @Test
    fun startCompanionRejectsPrimaryAccountMissingPasswordAndUnacceptedTos() = runTest(UnconfinedTestDispatcher()) {
        val manager = createManager(
            testScope = this,
            primaryScope = { profileAria.normalizedIdentity() },
        )

        assertEquals(
            CompanionStartResult.MatchesPrimaryAccount,
            manager.startCompanion(
                profile = profileAria,
                grid = Grid.AGNI,
                password = "secret",
                mfaHash = "",
                tosAccepted = true,
            ),
        )

        assertEquals(
            CompanionStartResult.MissingSavedPassword,
            manager.startCompanion(
                profile = profileKai,
                grid = Grid.AGNI,
                password = "   ",
                mfaHash = "",
                tosAccepted = true,
            ),
        )

        assertEquals(
            CompanionStartResult.TermsNotAccepted,
            manager.startCompanion(
                profile = profileKai,
                grid = Grid.AGNI,
                password = "secret",
                mfaHash = "",
                tosAccepted = false,
            ),
        )

        assertEquals(0, manager.activeSessionCount())
    }

    @Test
    fun companionInboxItemsStayStrictlyIsolatedAcrossAlts() = runTest(UnconfinedTestDispatcher()) {
        val listener = RecordingListener()
        val sessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            listener = listener,
            createdSessions = sessions,
        )

        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)

        val ariaSession = requireNotNull(sessions[ariaScope])
        val kaiSession = requireNotNull(sessions[kaiScope])

        setSessionFlow(ariaSession, "_state", ConnectionState.CONNECTED)
        setSessionFlow(kaiSession, "_state", ConnectionState.CONNECTED)

        val lunaId = UUID.randomUUID()
        val imForAria = ChatEntry(
            id = 101L,
            fromId = lunaId,
            fromName = "Luna.Sterling",
            text = "Hey Aria, are the new hair packs listed?",
            kind = ChatKind.IM,
            timestampMs = 1_700_000_010_000L,
        )
        val paymentForAria = PaymentNotice(
            id = 501L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Marcus.Vane",
            isResident = true,
            amount = 1500,
            description = "Purchased Cybernetic Wing Pack",
            timestampMs = 1_700_000_020_000L,
        )
        val offerForAria = PendingOffer.InventoryOffer(
            id = UUID.randomUUID(),
            fromName = "Sora.K",
            text = "Sora.K offered 'Mesh Jacket Demo'",
            fromId = UUID.randomUUID(),
            assetType = 6,
        )
        val noticeForKai = GroupNotice(
            id = UUID.randomUUID(),
            groupId = UUID.randomUUID(),
            groupName = "Builders Guild",
            senderName = "Mod.Elena",
            subject = "Region Restart in 10 mins",
            body = "Please save your prims.",
            timestampMs = 1_700_000_030_000L,
        )

        setSessionFlow(ariaSession, "_chat", listOf(imForAria))
        setSessionFlow(ariaSession, "_paymentNotices", listOf(paymentForAria))
        setSessionFlow(ariaSession, "_offers", listOf<PendingOffer>(offerForAria))
        setSessionFlow(kaiSession, "_groupNotices", listOf(noticeForKai))

        val ariaState = manager.companionAlts.value.first { it.accountScope == ariaScope }
        val kaiState = manager.companionAlts.value.first { it.accountScope == kaiScope }

        assertEquals(3, ariaState.items.size)
        assertEquals(3, ariaState.unreadCount)
        assertEquals(lunaId, ariaState.selectedReplyPeerId)
        assertEquals("Luna.Sterling", ariaState.selectedReplyPeerName)
        assertTrue(ariaState.items.any { it is CompanionInboxItem.InstantMessage })
        assertTrue(ariaState.items.any { it is CompanionInboxItem.Payment })
        assertTrue(ariaState.items.any { it is CompanionInboxItem.InventoryOffer })
        assertFalse(ariaState.items.any { it is CompanionInboxItem.GroupNoticeItem })

        assertEquals(1, kaiState.items.size)
        assertEquals(1, kaiState.unreadCount)
        assertTrue(kaiState.items.single() is CompanionInboxItem.GroupNoticeItem)
        assertNull(kaiState.selectedReplyPeerId)

        assertEquals(listOf(ariaScope to imForAria), listener.incomingIms)
        assertEquals(listOf(ariaScope to paymentForAria), listener.payments)
        assertEquals(listOf(ariaScope to offerForAria), listener.offers)
        assertEquals(listOf(kaiScope to noticeForKai), listener.groupNotices)

        manager.markAltRead(ariaScope)
        val ariaAfterRead = manager.companionAlts.value.first { it.accountScope == ariaScope }
        assertEquals(0, ariaAfterRead.unreadCount)

        manager.disconnectAll()
    }

    @Test
    fun disconnectCompanionCleansUpOnlyTargetAlt() = runTest(UnconfinedTestDispatcher()) {
        val listener = RecordingListener()
        val manager = createManager(testScope = this, listener = listener)
        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()

        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)
        assertEquals(2, manager.activeSessionCount())

        manager.disconnectCompanion(ariaScope)

        assertEquals(1, manager.activeSessionCount())
        assertEquals(listOf(kaiScope), manager.companionAlts.value.map { it.accountScope })
        assertEquals(listOf(ariaScope), listener.detachedScopes)

        val third = manager.startCompanion(profileNova, Grid.AGNI, "secret", "", true)
        assertTrue(third is CompanionStartResult.Started)
        assertEquals(2, manager.activeSessionCount())
        assertNotNull(manager.companionAlts.value.firstOrNull { it.accountScope == profileNova.normalizedIdentity() })

        manager.disconnectAll()
    }

    @Test
    fun startCompanionEnforcesConstrainedDeviceTierCapOfOne() = runTest(UnconfinedTestDispatcher()) {
        val manager = createManager(
            testScope = this,
            maxCompanionSessionsProvider = { DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED).maxCompanionSessions },
            deviceTierProvider = { DeviceTier.CONSTRAINED },
        )

        assertEquals(1, manager.maxCompanionSessions())

        val first = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        assertTrue(first is CompanionStartResult.Started)
        assertEquals(1, manager.activeSessionCount())

        val second = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)
        assertEquals(CompanionStartResult.LimitReached, second)
        assertEquals(1, manager.activeSessionCount())

        val clampedManager = createManager(
            testScope = this,
            maxCompanionSessionsProvider = { 99 },
        )
        assertEquals(CompanionSessionManager.MAX_COMPANION_SESSIONS, clampedManager.maxCompanionSessions())

        manager.disconnectAll()
    }

    @Test
    fun boundedDeduplicationSetsEvictOldestIdsAcrossAllInboxCategories() = runTest(UnconfinedTestDispatcher()) {
        val bounded = CompanionSessionManager.BoundedDeduplicationSet<Int>(maxSize = 3)
        assertTrue(bounded.add(1))
        assertTrue(bounded.add(2))
        assertTrue(bounded.add(3))
        assertFalse(bounded.add(2))
        assertEquals(3, bounded.size)

        assertTrue(bounded.add(4))
        assertEquals(3, bounded.size)
        assertFalse(1 in bounded)
        assertTrue(2 in bounded)
        assertTrue(3 in bounded)
        assertTrue(4 in bounded)
        assertTrue(bounded.add(1))
        assertFalse(2 in bounded)

        val listener = RecordingListener()
        val sessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            listener = listener,
            createdSessions = sessions,
        )
        val ariaScope = profileAria.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val ariaSession = requireNotNull(sessions[ariaScope])
        setSessionFlow(ariaSession, "_state", ConnectionState.CONNECTED)

        val cap = CompanionSessionManager.MAX_SEEN_IDS_PER_CATEGORY
        val total = cap + 5

        // IM deduplication bound
        for (i in 1L..total.toLong()) {
            setSessionFlow(
                ariaSession,
                "_chat",
                listOf(
                    ChatEntry(
                        id = i,
                        fromId = UUID(0L, i),
                        fromName = "Peer$i",
                        text = "msg $i",
                        kind = ChatKind.IM,
                        timestampMs = 1_700_000_000_000L + i,
                    ),
                ),
            )
        }
        assertEquals(total, listener.incomingIms.size)
        // Most recent ID is still deduplicated; oldest ID (1L) was evicted and re-accepted.
        setSessionFlow(
            ariaSession,
            "_chat",
            listOf(
                ChatEntry(
                    id = total.toLong(),
                    fromId = UUID(0L, total.toLong()),
                    fromName = "Peer$total",
                    text = "dup latest",
                    kind = ChatKind.IM,
                    timestampMs = 1_700_000_000_000L + total,
                ),
            ),
        )
        assertEquals(total, listener.incomingIms.size)
        setSessionFlow(
            ariaSession,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    fromId = UUID(0L, 1L),
                    fromName = "Peer1",
                    text = "re-seen after eviction",
                    kind = ChatKind.IM,
                    timestampMs = 1_700_000_009_000L,
                ),
            ),
        )
        assertEquals(total + 1, listener.incomingIms.size)

        // Payment deduplication bound
        for (i in 1L..total.toLong()) {
            setSessionFlow(
                ariaSession,
                "_paymentNotices",
                listOf(
                    PaymentNotice(
                        id = i,
                        direction = PaymentDirection.INCOMING,
                        status = PaymentStatus.RECEIVED,
                        targetId = UUID(1L, i),
                        targetName = "Payer$i",
                        isResident = true,
                        amount = 10,
                        description = "pay $i",
                        timestampMs = 1_700_000_000_000L + i,
                    ),
                ),
            )
        }
        assertEquals(total, listener.payments.size)
        setSessionFlow(
            ariaSession,
            "_paymentNotices",
            listOf(
                PaymentNotice(
                    id = 1L,
                    direction = PaymentDirection.INCOMING,
                    status = PaymentStatus.RECEIVED,
                    targetId = UUID(1L, 1L),
                    targetName = "Payer1",
                    isResident = true,
                    amount = 10,
                    description = "re-seen",
                    timestampMs = 1_700_000_009_000L,
                ),
            ),
        )
        assertEquals(total + 1, listener.payments.size)

        // Offer deduplication bound
        val firstOfferId = UUID(2L, 1L)
        for (i in 1L..total.toLong()) {
            setSessionFlow(
                ariaSession,
                "_offers",
                listOf<PendingOffer>(
                    PendingOffer.InventoryOffer(
                        id = UUID(2L, i),
                        fromName = "Sender$i",
                        text = "offer $i",
                        fromId = UUID(3L, i),
                        assetType = 6,
                    ),
                ),
            )
        }
        assertEquals(total, listener.offers.size)
        setSessionFlow(
            ariaSession,
            "_offers",
            listOf<PendingOffer>(
                PendingOffer.InventoryOffer(
                    id = firstOfferId,
                    fromName = "Sender1",
                    text = "offer 1 again",
                    fromId = UUID(3L, 1L),
                    assetType = 6,
                ),
            ),
        )
        assertEquals(total + 1, listener.offers.size)

        // Group notice deduplication bound
        val firstNoticeId = UUID(4L, 1L)
        for (i in 1L..total.toLong()) {
            setSessionFlow(
                ariaSession,
                "_groupNotices",
                listOf(
                    GroupNotice(
                        id = UUID(4L, i),
                        groupId = UUID(5L, 1L),
                        groupName = "Guild",
                        senderName = "Mod",
                        subject = "Notice $i",
                        body = "Body $i",
                        timestampMs = 1_700_000_000_000L + i,
                    ),
                ),
            )
        }
        assertEquals(total, listener.groupNotices.size)
        setSessionFlow(
            ariaSession,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = firstNoticeId,
                    groupId = UUID(5L, 1L),
                    groupName = "Guild",
                    senderName = "Mod",
                    subject = "Notice 1 again",
                    body = "Body 1",
                    timestampMs = 1_700_000_009_000L,
                ),
            ),
        )
        assertEquals(total + 1, listener.groupNotices.size)

        manager.disconnectAll()
    }

    @Test
    fun trimMemoryModerateAndNormalKeepCompanionsConnectedWhileAggressiveDisconnectsNonViewedConstrained() = runTest(UnconfinedTestDispatcher()) {
        val listener = RecordingListener()
        var viewedScope: String? = null
        val manager = createManager(
            testScope = this,
            listener = listener,
            isAltActivelyViewed = { it == viewedScope },
            maxCompanionSessionsProvider = { DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED).maxCompanionSessions },
            deviceTierProvider = { DeviceTier.CONSTRAINED },
        )
        val ariaScope = profileAria.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        assertEquals(1, manager.activeSessionCount())

        manager.trimMemory(MemoryTrimTier.MODERATE)
        assertEquals(1, manager.activeSessionCount())
        assertTrue(listener.detachedScopes.isEmpty())

        manager.trimMemory(MemoryTrimTier.NORMAL)
        assertEquals(1, manager.activeSessionCount())
        assertTrue(listener.detachedScopes.isEmpty())

        // Actively viewed companion on CONSTRAINED stays connected on AGGRESSIVE.
        viewedScope = ariaScope
        manager.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, manager.activeSessionCount())
        assertTrue(listener.detachedScopes.isEmpty())

        // Non-viewed companion on CONSTRAINED disconnects cleanly on AGGRESSIVE.
        viewedScope = null
        manager.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(0, manager.activeSessionCount())
        assertTrue(manager.companionAlts.value.isEmpty())
        assertEquals(listOf(ariaScope), listener.detachedScopes)
        assertEquals(0, listener.activeCounts.last())
    }

    @Test
    fun trimMemoryAggressiveDisconnectsExcessCompanionsWhenCapShrinks() = runTest(UnconfinedTestDispatcher()) {
        val listener = RecordingListener()
        var dynamicCap = 2
        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()
        val manager = createManager(
            testScope = this,
            listener = listener,
            isAltActivelyViewed = { it == kaiScope },
            maxCompanionSessionsProvider = { dynamicCap },
            deviceTierProvider = { DeviceTier.STANDARD },
        )

        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)
        assertEquals(2, manager.activeSessionCount())

        // Within cap on STANDARD, AGGRESSIVE keeps both connected.
        manager.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(2, manager.activeSessionCount())
        assertTrue(listener.detachedScopes.isEmpty())

        // Shrinking cap to 1 disconnects the non-viewed excess companion (Aria) and keeps Kai.
        dynamicCap = 1
        manager.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, manager.activeSessionCount())
        assertEquals(listOf(kaiScope), manager.companionAlts.value.map { it.accountScope })
        assertEquals(listOf(ariaScope), listener.detachedScopes)

        manager.disconnectAll()
    }

    @Test
    fun reconnectCompanionRecoversAfterLoginFailureAndPreservesInbox() = runTest(UnconfinedTestDispatcher()) {
        val sessions = LinkedHashMap<String, ViewerSession>()
        var loginAttempts = 0
        var shouldFailLogin = true
        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            loginAction = { _, _, _, _, _ ->
                loginAttempts += 1
                if (shouldFailLogin) {
                    throw IllegalStateException("Grid temporarily unavailable")
                }
                kotlinx.coroutines.awaitCancellation()
            },
        )
        val ariaScope = profileAria.normalizedIdentity()

        val initial = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        assertTrue(initial is CompanionStartResult.Started)
        assertEquals(1, loginAttempts)

        val failedState = manager.companionAlts.value.single { it.accountScope == ariaScope }
        assertEquals(ConnectionState.DISCONNECTED, failedState.connectionState)
        assertEquals("Grid temporarily unavailable", failedState.errorMessage)
        assertEquals(0, manager.activeSessionCount())

        // Seed an inbox IM on the tracked session to verify history survives reconnect.
        val ariaSession = requireNotNull(sessions[ariaScope])
        val lunaId = UUID.randomUUID()
        setSessionFlow(
            ariaSession,
            "_chat",
            listOf(
                ChatEntry(
                    id = 77L,
                    fromId = lunaId,
                    fromName = "Luna.Sterling",
                    text = "Still there?",
                    kind = ChatKind.IM,
                    timestampMs = 1_700_000_050_000L,
                ),
            ),
        )
        assertEquals(1, manager.companionAlts.value.single().items.size)

        // Retry in place: clears errorMessage, transitions to RECONNECTING, preserves inbox.
        shouldFailLogin = false
        val reconnect = manager.reconnectCompanion(profileAria, Grid.AGNI, "secret", "", true)
        assertEquals(CompanionStartResult.Started(ariaScope), reconnect)
        assertEquals(2, loginAttempts)

        val reconnectingState = manager.companionAlts.value.single { it.accountScope == ariaScope }
        assertEquals(ConnectionState.RECONNECTING, reconnectingState.connectionState)
        assertNull(reconnectingState.errorMessage)
        assertEquals(1, reconnectingState.items.size)
        assertEquals(lunaId, reconnectingState.selectedReplyPeerId)
        assertEquals(1, manager.activeSessionCount())

        // Session reaches CONNECTED while keeping the prior inbox item.
        setSessionFlow(ariaSession, "_state", ConnectionState.CONNECTED)
        val connectedState = manager.companionAlts.value.single { it.accountScope == ariaScope }
        assertEquals(ConnectionState.CONNECTED, connectedState.connectionState)
        assertNull(connectedState.errorMessage)
        assertEquals(1, connectedState.items.size)

        manager.disconnectAll()
    }

    @Test
    fun reconnectCompanionReturnsAlreadyActiveWithoutCancellingLiveJobs() = runTest(UnconfinedTestDispatcher()) {
        val sessions = LinkedHashMap<String, ViewerSession>()
        var loginAttempts = 0
        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            loginAction = { _, _, _, _, _ ->
                loginAttempts += 1
                kotlinx.coroutines.awaitCancellation()
            },
        )
        val ariaScope = profileAria.normalizedIdentity()

        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        assertEquals(1, loginAttempts)

        // CONNECTING -> AlreadyActive without restarting login
        assertEquals(
            CompanionStartResult.AlreadyActive(ariaScope),
            manager.reconnectCompanion(profileAria, Grid.AGNI, "secret", "", true),
        )
        assertEquals(1, loginAttempts)

        // CONNECTED -> AlreadyActive without restarting login
        val ariaSession = requireNotNull(sessions[ariaScope])
        setSessionFlow(ariaSession, "_state", ConnectionState.CONNECTED)
        assertEquals(
            CompanionStartResult.AlreadyActive(ariaScope),
            manager.reconnectCompanion(profileAria, Grid.AGNI, "secret", "", true),
        )
        assertEquals(1, loginAttempts)

        // RECONNECTING -> AlreadyActive without restarting login
        setSessionFlow(ariaSession, "_state", ConnectionState.RECONNECTING)
        assertEquals(
            CompanionStartResult.AlreadyActive(ariaScope),
            manager.reconnectCompanion(profileAria, Grid.AGNI, "secret", "", true),
        )
        assertEquals(1, loginAttempts)

        manager.disconnectAll()
    }

    @Test
    fun reconnectCompanionValidatesCredentialsTosAndPrimaryAccount() = runTest(UnconfinedTestDispatcher()) {
        var primary = "secondlife|primary.resident"
        val manager = createManager(
            testScope = this,
            primaryScope = { primary },
            loginAction = { _, _, _, _, _ ->
                throw IllegalStateException("Auth failed")
            },
        )
        val ariaScope = profileAria.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        assertEquals(ConnectionState.DISCONNECTED, manager.companionAlts.value.single().connectionState)

        assertEquals(
            CompanionStartResult.MissingSavedPassword,
            manager.reconnectCompanion(profileAria, Grid.AGNI, "  ", "", true),
        )
        assertEquals(
            CompanionStartResult.TermsNotAccepted,
            manager.reconnectCompanion(profileAria, Grid.AGNI, "secret", "", false),
        )

        primary = ariaScope
        assertEquals(
            CompanionStartResult.MatchesPrimaryAccount,
            manager.reconnectCompanion(profileAria, Grid.AGNI, "secret", "", true),
        )

        manager.disconnectAll()
    }

    @Test
    fun aggregateConnectionStatePrioritizesConnectedOverReconnectingAndConnecting() = runTest(UnconfinedTestDispatcher()) {
        val sessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
        )
        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()

        assertEquals(ConnectionState.DISCONNECTED, manager.effectiveConnectionState())
        assertFalse(manager.hasReconnectingOrConnectingSessions())
        assertTrue(manager.areAllConnectedSessionsPaused())

        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)
        val ariaSession = requireNotNull(sessions[ariaScope])
        val kaiSession = requireNotNull(sessions[kaiScope])

        assertEquals(ConnectionState.CONNECTING, manager.effectiveConnectionState())
        assertTrue(manager.hasReconnectingOrConnectingSessions())

        // RECONNECTING takes precedence over CONNECTING.
        setSessionFlow(ariaSession, "_state", ConnectionState.RECONNECTING)
        assertEquals(ConnectionState.RECONNECTING, manager.effectiveConnectionState())
        assertTrue(manager.hasReconnectingOrConnectingSessions())

        // CONNECTED takes precedence over RECONNECTING.
        setSessionFlow(kaiSession, "_state", ConnectionState.CONNECTED)
        assertEquals(ConnectionState.CONNECTED, manager.effectiveConnectionState())
        assertTrue(manager.hasReconnectingOrConnectingSessions())

        // areAllConnectedSessionsPaused reflects isAgentPaused on connected companions.
        setSessionFlow(kaiSession, "_agentPaused", false)
        assertFalse(manager.areAllConnectedSessionsPaused())
        setSessionFlow(kaiSession, "_agentPaused", true)
        assertTrue(manager.areAllConnectedSessionsPaused())

        // Both CONNECTED -> no longer reconnecting/connecting.
        setSessionFlow(ariaSession, "_state", ConnectionState.CONNECTED)
        assertFalse(manager.hasReconnectingOrConnectingSessions())

        manager.disconnectAll()
        assertEquals(ConnectionState.DISCONNECTED, manager.effectiveConnectionState())
        assertFalse(manager.hasReconnectingOrConnectingSessions())
    }

    @Test
    fun fanOutHelpersDispatchToActiveCompanionsAndIsolateFailures() = runTest(UnconfinedTestDispatcher()) {
        val sessions = LinkedHashMap<String, ViewerSession>()
        val heartbeatCalls = mutableListOf<Pair<ViewerSession, Long>>()
        val pauseCalls = mutableListOf<ViewerSession>()
        val probeCalls = mutableListOf<ViewerSession>()
        var failAria = false

        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            heartbeatAction = { session, timeoutMs ->
                if (failAria && session === sessions[profileAria.normalizedIdentity()]) {
                    throw IllegalStateException("simulated heartbeat failure")
                }
                val _ = heartbeatCalls.add(session to timeoutMs)
            },
            completePendingPauseAction = { session ->
                val _ = pauseCalls.add(session)
            },
            probeAfterHandoverAction = { session ->
                if (failAria && session === sessions[profileAria.normalizedIdentity()]) {
                    throw IllegalStateException("simulated probe failure")
                }
                val _ = probeCalls.add(session)
            },
        )

        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)

        val ariaSession = requireNotNull(sessions[ariaScope])
        val kaiSession = requireNotNull(sessions[kaiScope])

        // Aria is CONNECTED, Kai is RECONNECTING.
        setSessionFlow(ariaSession, "_state", ConnectionState.CONNECTED)
        setSessionFlow(kaiSession, "_state", ConnectionState.RECONNECTING)

        // completePendingBackgroundPauseForAll targets only CONNECTED companions.
        manager.completePendingBackgroundPauseForAll()
        assertEquals(listOf(ariaSession), pauseCalls)

        // Heartbeat and handover probe fan out to both CONNECTED and RECONNECTING companions.
        manager.onBackgroundHeartbeatAndFlush(timeoutMs = 2_500L)
        assertEquals(setOf(ariaSession, kaiSession), heartbeatCalls.map { it.first }.toSet())
        assertTrue(heartbeatCalls.all { it.second == 2_500L })

        manager.probeOrReconnectAfterHandover()
        assertEquals(setOf(ariaSession, kaiSession), probeCalls.toSet())

        // Per-companion failures do not abort sibling sessions.
        heartbeatCalls.clear()
        probeCalls.clear()
        failAria = true
        manager.onBackgroundHeartbeatAndFlush(timeoutMs = 3_500L)
        assertEquals(listOf(kaiSession to 3_500L), heartbeatCalls)

        manager.probeOrReconnectAfterHandover()
        assertEquals(listOf(kaiSession), probeCalls)

        // Disconnected companions are skipped.
        heartbeatCalls.clear()
        probeCalls.clear()
        failAria = false
        manager.disconnectCompanion(ariaScope)
        setSessionFlow(kaiSession, "_state", ConnectionState.DISCONNECTED)
        // Simulate connect job finished so DISCONNECTED is accepted.
        manager.disconnectCompanion(kaiScope)
        manager.onBackgroundHeartbeatAndFlush(timeoutMs = 3_500L)
        manager.probeOrReconnectAfterHandover()
        assertTrue(heartbeatCalls.isEmpty())
        assertTrue(probeCalls.isEmpty())
    }

    @Test
    fun detachedGenerationCannotDeliverInboxEventAfterStatePublication() = runTest(UnconfinedTestDispatcher()) {
        val ariaScope = profileAria.normalizedIdentity()
        val sessions = LinkedHashMap<String, ViewerSession>()
        lateinit var manager: CompanionSessionManager
        var detachOnNextPublication = false
        var detached = false
        val delivered = mutableListOf<ChatEntry>()
        val listener = object : CompanionEventListener {
            override fun onCompanionStateChanged(activeCount: Int) {
                if (!detachOnNextPublication) return
                detachOnNextPublication = false
                // The collector has accepted a new event but has not yet invoked its event listener.
                // Run detach synchronously until logout suspends, before the collector can continue.
                val _ = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    manager.disconnectCompanion(ariaScope)
                }
            }

            override fun onCompanionSessionDetached(accountScope: String) {
                assertEquals(ariaScope, accountScope)
                assertFalse(manager.isMonitoring(accountScope))
                detached = true
            }

            override fun onCompanionIncomingIm(accountScope: String, residentName: String, entry: ChatEntry) {
                val _ = delivered.add(entry)
            }
        }
        manager = createManager(this, listener = listener, createdSessions = sessions)
        assertTrue(manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true) is CompanionStartResult.Started)
        val oldSession = requireNotNull(sessions[ariaScope])
        val oldEvent = ChatEntry(
            id = 701L,
            fromId = UUID.randomUUID(),
            fromName = "Old session sender",
            text = "Do not deliver after detach",
            kind = ChatKind.IM,
            timestampMs = 1_700_000_000_000L,
        )
        detachOnNextPublication = true
        setSessionFlow(oldSession, "_chat", listOf(oldEvent))
        assertTrue(detached)
        assertTrue(delivered.isEmpty())

        // A new generation of the same account still receives its own live messages.
        assertTrue(manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true) is CompanionStartResult.Started)
        val replacement = requireNotNull(sessions[ariaScope])
        val newEvent = oldEvent.copy(id = 702L, text = "Replacement session")
        setSessionFlow(replacement, "_chat", listOf(newEvent))
        assertEquals(listOf(newEvent), delivered)
        manager.disconnectAll()
    }
}
