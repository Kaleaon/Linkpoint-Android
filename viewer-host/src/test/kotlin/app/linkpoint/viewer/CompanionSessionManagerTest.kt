package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.resolveLocalBakedTextureData
import app.linkpoint.core.setLocalBakedTextureEvictionListener
import app.linkpoint.viewer.data.SavedAccountProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class CompanionSessionManagerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val stoppedAlerts = mutableListOf<Triple<String, CompanionDisconnectReason, String?>>()

        override fun onCompanionSessionDetached(accountScope: String) {
            val _ = detachedScopes.add(accountScope)
        }

        override fun onCompanionStateChanged(activeCount: Int) {
            val _ = activeCounts.add(activeCount)
        }

        override fun onCompanionReconnectStopped(
            accountScope: String,
            residentName: String,
            reason: CompanionDisconnectReason,
            detail: String?,
        ) {
            val _ = stoppedAlerts.add(Triple(accountScope, reason, detail))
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

    private fun setSessionKickFlag(session: ViewerSession, kicked: Boolean) {
        val field = ViewerSession::class.java.getDeclaredField("lastDisconnectWasKickBacking")
        field.isAccessible = true
        field.setBoolean(session, kicked)
    }

    private fun readSessionErrorRecoveryManager(session: ViewerSession): ErrorRecoveryManager? {
        val field = ViewerSession::class.java.getDeclaredField("errorRecoveryManager")
        field.isAccessible = true
        return field.get(session) as? ErrorRecoveryManager
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedLegacyBakeEntry(
        session: ViewerSession,
        bakeIndex: Int,
        assetId: UUID,
        hashId: UUID,
    ): Pair<Map<Int, UUID>, Map<Int, UUID>> {
        val appearanceStateField = ViewerSession::class.java.getDeclaredField("appearanceState")
        appearanceStateField.isAccessible = true
        val appearanceState = requireNotNull(appearanceStateField.get(session))
        val cacheField = appearanceState.javaClass.getDeclaredField("legacyBakeCache")
        cacheField.isAccessible = true
        val cache = requireNotNull(cacheField.get(appearanceState))
        val lockField = cache.javaClass.getDeclaredField("lock")
        lockField.isAccessible = true
        val lock = requireNotNull(lockField.get(cache))
        val bakedField = cache.javaClass.getDeclaredField("bakedTextures")
        bakedField.isAccessible = true
        val bakedTextures = bakedField.get(cache) as MutableMap<Int, UUID>
        val hashesField = cache.javaClass.getDeclaredField("bakeCacheHashes")
        hashesField.isAccessible = true
        val bakeCacheHashes = hashesField.get(cache) as MutableMap<Int, UUID>
        val rgbaField = cache.javaClass.getDeclaredField("localBakedRgba")
        rgbaField.isAccessible = true
        val localBakedRgba = rgbaField.get(cache) as MutableMap<UUID, TextureData>
        synchronized(lock) {
            bakedTextures[bakeIndex] = assetId
            bakeCacheHashes[bakeIndex] = hashId
            localBakedRgba[assetId] = TextureData(
                width = 4,
                height = 4,
                hasAlpha = false,
                levels = listOf(ByteArray(4 * 4 * 4) { 255.toByte() }),
                isFullyTransparent = false,
                isPreviewMip = false,
                targetMaxDimension = 4,
                pixelFormat = TexturePixelFormat.RGBA8,
                usage = TextureUsage.SRGB_COLOR,
                isTopDown = true,
            )
        }
        return bakedTextures to bakeCacheHashes
    }

    private fun fakeLoginResult(firstName: String = "Aria", lastName: String = "Trader"): LoginResult = LoginResult(
        agentId = UUID.randomUUID().toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = 9000,
        seedCapability = "https://example.invalid/seed",
        firstName = firstName,
        lastName = lastName,
        regionX = 1000,
        regionY = 1000,
        message = "Welcome",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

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
        rebindActiveTransportAction: suspend (ViewerSession) -> Boolean = { session ->
            session.rebindActiveTransport()
        },
        networkMonitor: NetworkMonitor = BasicNetworkMonitor(initialOnline = true),
        autoReconnectEnabledProvider: () -> Boolean = { true },
        credentialsProvider: (SavedAccountProfile) -> CompanionReconnectCredentials? = { null },
        withWakeLock: suspend (String, suspend () -> ReconnectAttemptResult) -> ReconnectAttemptResult = { _, block -> block() },
        connectAction: suspend (ViewerSession, LoginResult, Grid, Boolean) -> Unit = { session, result, grid, isAutoReconnect ->
            session.connect(result, grid = grid, isAutoReconnect = isAutoReconnect)
        },
        reconnectMaxAttempts: Int = CompanionSessionManager.DEFAULT_RECONNECT_MAX_ATTEMPTS,
        reconnectBaseDelayMs: Long = CompanionSessionManager.DEFAULT_RECONNECT_BASE_DELAY_MS,
        reconnectMaxDelayMs: Long = CompanionSessionManager.DEFAULT_RECONNECT_MAX_DELAY_MS,
        reconnectDelayCalculator: ((attempt: Int) -> Long)? = null,
        monotonicClock: () -> Long = android.os.SystemClock::elapsedRealtime,
        logoutAction: suspend (ViewerSession) -> Unit = { session ->
            session.logout()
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
                networkMonitor = networkMonitor,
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
        rebindActiveTransportAction = rebindActiveTransportAction,
        networkMonitor = networkMonitor,
        autoReconnectEnabledProvider = autoReconnectEnabledProvider,
        credentialsProvider = credentialsProvider,
        withWakeLock = withWakeLock,
        connectAction = connectAction,
        reconnectMaxAttempts = reconnectMaxAttempts,
        reconnectBaseDelayMs = reconnectBaseDelayMs,
        reconnectMaxDelayMs = reconnectMaxDelayMs,
        reconnectDelayCalculator = reconnectDelayCalculator,
        monotonicClock = monotonicClock,
        logoutAction = logoutAction,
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
    fun trimMemoryTrimsLocalMeshesOnRetainedCompanionSessions() = runTest(UnconfinedTestDispatcher()) {
        val sessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            maxCompanionSessionsProvider = { 2 },
            deviceTierProvider = { DeviceTier.CONSTRAINED },
            isAltActivelyViewed = { true },
        )
        val ariaScope = profileAria.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val companionSession = requireNotNull(sessions[ariaScope])
        val _ = companionSession.localMeshes.updateBudget(
            maxEntries = app.linkpoint.core.scene.LocalMeshRegistry.CONSTRAINED_MAX_ENTRIES,
            maxTotalBytes = app.linkpoint.core.scene.LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
        )
        val decoded = mapOf("high_lod" to app.linkpoint.core.scene.LlMesh.Decoded("high_lod", emptyList(), false))
        val tris = mapOf(app.linkpoint.core.scene.MeshLodTier.HIGH to 1)
        for (i in 1..4) {
            val _ = companionSession.localMeshes.register(
                displayName = "AltMesh$i",
                sourceFileName = "alt$i.dae",
                sourceBytes = ByteArray(32),
                decodedLods = decoded,
                lodTriangleCounts = tris,
            )
        }
        assertEquals(4, companionSession.localMeshes.size)

        manager.trimMemory(MemoryTrimTier.NORMAL)
        assertEquals(2, companionSession.localMeshes.size)

        manager.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(0, companionSession.localMeshes.size)

        manager.disconnectAll()
    }

    @Test
    fun trimMemoryTrimsLegacyBakeCacheOnRetainedCompanionSessions() = runTest(UnconfinedTestDispatcher()) {
        val sessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            maxCompanionSessionsProvider = { 2 },
            deviceTierProvider = { DeviceTier.CONSTRAINED },
            isAltActivelyViewed = { true },
        )
        val ariaScope = profileAria.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val companionSession = requireNotNull(sessions[ariaScope])
        val evictedIds = ArrayList<UUID>()
        companionSession.setLocalBakedTextureEvictionListener { id ->
            val _ = evictedIds.add(id)
        }

        for (tier in MemoryTrimTier.entries) {
            evictedIds.clear()
            val assetId = UUID.randomUUID()
            val hashId = UUID.randomUUID()
            val (bakedTextures, bakeCacheHashes) = seedLegacyBakeEntry(
                session = companionSession,
                bakeIndex = BakedTextureLayer.UPPER.bakeIndex,
                assetId = assetId,
                hashId = hashId,
            )
            assertNotNull(companionSession.resolveLocalBakedTextureData(assetId))

            manager.trimMemory(tier)

            assertEquals(1, manager.activeSessionCount())
            assertNull(
                "CompanionSessionManager.trimMemory($tier) must clear retained companion LegacyBakeCache RGBA buffers",
                companionSession.resolveLocalBakedTextureData(assetId),
            )
            assertEquals(listOf(assetId), evictedIds)
            assertEquals(assetId, bakedTextures[BakedTextureLayer.UPPER.bakeIndex])
            assertEquals(hashId, bakeCacheHashes[BakedTextureLayer.UPPER.bakeIndex])
        }

        manager.disconnectAll()
    }

    @Test
    fun enforceSessionLimitDisconnectsExcessNonViewedCompanionsAndDisablesAutoReconnect() = runTest(UnconfinedTestDispatcher()) {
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

        // Within cap: enforceSessionLimit is a no-op.
        manager.enforceSessionLimit()
        assertEquals(2, manager.activeSessionCount())
        assertTrue(listener.detachedScopes.isEmpty())

        // Downgrading cap to 1 retains actively viewed Kai and disconnects excess Aria with auto-reconnect cancelled.
        dynamicCap = 1
        manager.enforceSessionLimit()
        assertEquals(1, manager.activeSessionCount())
        assertEquals(listOf(kaiScope), manager.companionAlts.value.map { it.accountScope })
        assertEquals(listOf(ariaScope), listener.detachedScopes)
        assertFalse(manager.hasActiveAutoReconnect())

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
        assertEquals(CompanionSessionManager.DEFAULT_COMPANION_ERROR_MESSAGE, failedState.errorMessage)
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
    fun rebindActiveTransportFansOutToActiveCompanionsAndReportsFailures() = runTest(UnconfinedTestDispatcher()) {
        val sessions = LinkedHashMap<String, ViewerSession>()
        val rebindCalls = mutableListOf<ViewerSession>()
        var failAria = false
        var throwAria = false

        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            rebindActiveTransportAction = { session ->
                val _ = rebindCalls.add(session)
                val isAria = session === sessions[profileAria.normalizedIdentity()]
                if (isAria && throwAria) {
                    throw IllegalStateException("simulated rebind exception")
                }
                !(isAria && failAria)
            },
        )

        // No active companions -> no-op returns true.
        assertFalse(manager.hasActiveTransportSessions())
        assertTrue(manager.rebindActiveTransport())
        assertTrue(rebindCalls.isEmpty())

        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)

        val ariaSession = requireNotNull(sessions[ariaScope])
        val kaiSession = requireNotNull(sessions[kaiScope])

        setSessionFlow(ariaSession, "_state", ConnectionState.CONNECTED)
        setSessionFlow(kaiSession, "_state", ConnectionState.RECONNECTING)
        assertTrue(manager.hasActiveTransportSessions())

        // Both CONNECTED and RECONNECTING companions rebind successfully.
        assertTrue(manager.rebindActiveTransport())
        assertEquals(setOf(ariaSession, kaiSession), rebindCalls.toSet())

        // Returning false from one companion still rebinds siblings and returns false overall.
        rebindCalls.clear()
        failAria = true
        assertFalse(manager.rebindActiveTransport())
        assertEquals(setOf(ariaSession, kaiSession), rebindCalls.toSet())

        // Throwing from one companion is isolated and returns false overall.
        rebindCalls.clear()
        failAria = false
        throwAria = true
        assertFalse(manager.rebindActiveTransport())
        assertEquals(setOf(ariaSession, kaiSession), rebindCalls.toSet())

        // Disconnected companions are skipped.
        rebindCalls.clear()
        throwAria = false
        manager.disconnectCompanion(ariaScope)
        setSessionFlow(kaiSession, "_state", ConnectionState.DISCONNECTED)
        manager.disconnectCompanion(kaiScope)
        assertFalse(manager.hasActiveTransportSessions())
        assertTrue(manager.rebindActiveTransport())
        assertTrue(rebindCalls.isEmpty())
    }

    @Test
    fun headlessCompanionSessionAttachesIsolatedErrorRecoveryManagerPerSession() = runTest(UnconfinedTestDispatcher()) {
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val sessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            networkMonitor = monitor,
        )

        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)

        val ariaRecovery = readSessionErrorRecoveryManager(requireNotNull(sessions[profileAria.normalizedIdentity()]))
        val kaiRecovery = readSessionErrorRecoveryManager(requireNotNull(sessions[profileKai.normalizedIdentity()]))

        assertNotNull("Headless companion session must attach an isolated ErrorRecoveryManager", ariaRecovery)
        assertNotNull("Second headless companion session must attach its own ErrorRecoveryManager", kaiRecovery)
        assertTrue("Each companion session must own a distinct ErrorRecoveryManager", ariaRecovery !== kaiRecovery)
        assertTrue(ariaRecovery!!.networkMonitor === monitor)
        assertTrue(ariaRecovery.isOnline.value)

        monitor.setOnlineStatus(false)
        assertFalse(ariaRecovery.isOnline.value)
        assertFalse(kaiRecovery!!.isOnline.value)

        manager.disconnectAll()
    }

    @Test
    fun unexpectedDisconnectAfterConnectedRunsBoundedBackoffWithEphemeralCredentialsAndPreservesInbox() = runTest(StandardTestDispatcher()) {
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val sessions = LinkedHashMap<String, ViewerSession>()
        val listener = RecordingListener()
        var credFetchCount = 0
        var wakeLockActiveDuringLogin = false
        var wakeLockHeldCount = 0
        var loginCalls = 0

        val manager = createManager(
            testScope = this,
            listener = listener,
            createdSessions = sessions,
            networkMonitor = monitor,
            credentialsProvider = {
                credFetchCount += 1
                CompanionReconnectCredentials(
                    grid = Grid.AGNI,
                    password = "ephemeral-secret-$credFetchCount",
                    mfaHash = "mfa-hash",
                    tosAccepted = true,
                )
            },
            withWakeLock = { reason, block ->
                assertEquals(CompanionSessionManager.COMPANION_AUTO_RECONNECT_WAKE_LOCK_REASON, reason)
                wakeLockHeldCount += 1
                try {
                    block()
                } finally {
                    wakeLockHeldCount -= 1
                }
            },
            loginAction = { _, _, _, _, _ ->
                loginCalls += 1
                if (loginCalls == 1) {
                    fakeLoginResult()
                } else if (loginCalls == 2) {
                    wakeLockActiveDuringLogin = wakeLockHeldCount == 1
                    throw IllegalStateException("Region restarting")
                } else {
                    wakeLockActiveDuringLogin = wakeLockHeldCount == 1
                    fakeLoginResult()
                }
            },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
            completePendingPauseAction = {},
        )

        val ariaScope = profileAria.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "initial-secret", "", true)
        runCurrent()

        val ariaSession = requireNotNull(sessions[ariaScope])
        assertEquals(ConnectionState.CONNECTED, manager.companionAlts.value.single().connectionState)
        assertEquals(1, loginCalls)

        // Seed an inbox item that must survive automatic reconnect in place.
        val peerId = UUID.randomUUID()
        setSessionFlow(
            ariaSession,
            "_chat",
            listOf(
                ChatEntry(
                    id = 501L,
                    fromId = peerId,
                    fromName = "Luna.Sterling",
                    text = "Keep this IM across reconnect",
                    kind = ChatKind.IM,
                    timestampMs = 1_700_000_050_000L,
                ),
            ),
        )
        runCurrent()
        assertEquals(1, manager.companionAlts.value.single().items.size)

        // Simulate failed handover/watchdog escalation: CONNECTED -> RECONNECTING -> DISCONNECTED.
        setSessionFlow(ariaSession, "_state", ConnectionState.RECONNECTING)
        runCurrent()
        setSessionFlow(ariaSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()

        // Companion enters Scheduled backoff (2_000ms), keeps activeSessionCount() == 1, and holds zero wake locks during backoff.
        assertTrue(manager.hasActiveAutoReconnect())
        assertEquals(1, manager.activeSessionCount())
        assertEquals(ConnectionState.RECONNECTING, manager.effectiveConnectionState())
        assertEquals(
            AutoReconnectState.Scheduled(1, 10, 2_000L, scheduledDeadlineElapsedMs = 2_000L),
            manager.companionAutoReconnectState.value,
        )
        assertEquals(0, wakeLockHeldCount)

        // Advance past 2s backoff -> attempt 1 fails transiently -> schedules 4s backoff.
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(2, loginCalls)
        assertTrue(wakeLockActiveDuringLogin)
        assertEquals(0, wakeLockHeldCount)
        assertEquals(
            AutoReconnectState.Scheduled(2, 10, 4_000L, scheduledDeadlineElapsedMs = 4_000L),
            manager.companionAutoReconnectState.value,
        )
        assertTrue(manager.hasActiveAutoReconnect())

        // Advance past 4s backoff -> attempt 2 succeeds -> CONNECTED with inbox intact.
        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(3, loginCalls)
        assertTrue(wakeLockActiveDuringLogin)
        assertEquals(0, wakeLockHeldCount)
        assertFalse(manager.hasActiveAutoReconnect())
        assertEquals(AutoReconnectState.Idle, manager.companionAutoReconnectState.value)
        val recovered = manager.companionAlts.value.single()
        assertEquals(ConnectionState.CONNECTED, recovered.connectionState)
        assertNull(recovered.errorMessage)
        assertEquals(1, recovered.items.size)
        assertEquals(peerId, recovered.selectedReplyPeerId)
        assertTrue("Credentials must be fetched ephemerally per attempt", credFetchCount >= 3)
        assertTrue(listener.stoppedAlerts.isEmpty())

        manager.disconnectAll()
    }

    @Test
    fun automaticReconnectRejectsChangedEndpointAndNewPrimaryCanonicalAccount() = runTest(StandardTestDispatcher()) {
        val original = Grid(key = "custom-test", label = "Original", loginUrl = "https://original.example/login")
        val profile = profileAria.copy(gridKey = original.key, gridLabel = original.label)
        var resolvedGrid = original
        var primaryScope = "unrelated"
        var loginCalls = 0
        val sessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            primaryScope = { primaryScope },
            createdSessions = sessions,
            credentialsProvider = {
                CompanionReconnectCredentials(resolvedGrid, "fixture-secret", "", true)
            },
            loginAction = { _, _, _, _, _ ->
                loginCalls++
                fakeLoginResult()
            },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
            completePendingPauseAction = {},
            reconnectDelayCalculator = { 1_000L },
        )
        val accountScope = profile.normalizedIdentity()
        assertTrue(manager.startCompanion(profile, original, "fixture-initial", "", true) is CompanionStartResult.Started)
        runCurrent()
        val companion = requireNotNull(sessions[accountScope])
        assertEquals(1, loginCalls)

        setSessionFlow(companion, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        assertTrue(manager.hasActiveAutoReconnect())
        // Same alias now points to a different endpoint. No stored credentials may be sent there.
        resolvedGrid = original.copy(loginUrl = "https://replacement.example/login")
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, loginCalls)
        assertFalse(manager.hasActiveAutoReconnect())

        // Reconnect to the unchanged endpoint explicitly, then reserve the same resident
        // as primary with another accepted spelling while backoff runs.
        resolvedGrid = original
        assertTrue(manager.reconnectCompanion(profile, original, "fixture-initial", "", true) is CompanionStartResult.Started)
        runCurrent()
        assertEquals(2, loginCalls)
        setSessionFlow(companion, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        assertTrue(manager.hasActiveAutoReconnect())
        primaryScope = companionCanonicalAccountScope(original, "aria trader")
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, loginCalls)
        assertFalse(manager.hasActiveAutoReconnect())
        assertEquals(CompanionStartResult.MatchesPrimaryAccount, manager.reconnectCompanion(profile, original, "fixture", "", true))

        manager.disconnectCompanionForPrimaryAccount(primaryScope)
        assertTrue(manager.companionAlts.value.isEmpty())
    }

    @Test
    fun automaticReconnectRejectsTransportPolicyChangedInsideWakeLock() = runTest(StandardTestDispatcher()) {
        var grid = Grid(key = "custom-test", label = "Grid", loginUrl = "https://grid.example/login")
        val original = grid
        val profile = profileAria.copy(gridKey = original.key, gridLabel = original.label)
        val sessions = LinkedHashMap<String, ViewerSession>()
        var loginCalls = 0
        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            credentialsProvider = { CompanionReconnectCredentials(grid, "fixture", "", true) },
            withWakeLock = { _, block ->
                grid = original.copy(allowInsecureTls = true)
                block()
            },
            loginAction = { _, _, _, _, _ ->
                loginCalls++
                fakeLoginResult()
            },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
            completePendingPauseAction = {},
            reconnectDelayCalculator = { 1_000L },
        )
        assertTrue(manager.startCompanion(profile, original, "fixture", "", true) is CompanionStartResult.Started)
        runCurrent()
        val companion = requireNotNull(sessions[profile.normalizedIdentity()])
        setSessionFlow(companion, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        assertTrue(manager.hasActiveAutoReconnect())
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, loginCalls)
        assertFalse(manager.hasActiveAutoReconnect())
        manager.disconnectAll()
    }

    @Test
    fun companionAutoReconnectPausesOfflineAndResumesOnNetworkRestoreOrWake() = runTest(StandardTestDispatcher()) {
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val sessions = LinkedHashMap<String, ViewerSession>()
        var loginCalls = 0
        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            networkMonitor = monitor,
            credentialsProvider = {
                CompanionReconnectCredentials(Grid.AGNI, "secret", "", true)
            },
            loginAction = { _, _, _, _, _ ->
                loginCalls += 1
                fakeLoginResult()
            },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
            completePendingPauseAction = {},
        )

        val ariaScope = profileAria.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        runCurrent()
        val ariaSession = requireNotNull(sessions[ariaScope])

        // Go offline before disconnect -> controller pauses in WaitingForNetwork.
        monitor.setOnlineStatus(false)
        setSessionFlow(ariaSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        assertEquals(AutoReconnectState.WaitingForNetwork(1, 10), manager.companionAutoReconnectState.value)
        assertTrue(manager.hasActiveAutoReconnect())
        assertEquals(1, loginCalls)

        // Restore connectivity -> enters Scheduled(2_000ms), then wake early via wakeScheduledAutoReconnects().
        monitor.setOnlineStatus(true)
        runCurrent()
        assertEquals(
            AutoReconnectState.Scheduled(1, 10, 2_000L, scheduledDeadlineElapsedMs = 2_000L),
            manager.companionAutoReconnectState.value,
        )

        manager.wakeScheduledAutoReconnects()
        runCurrent()
        assertEquals(2, loginCalls)
        assertEquals(ConnectionState.CONNECTED, manager.companionAlts.value.single().connectionState)
        assertFalse(manager.hasActiveAutoReconnect())

        manager.disconnectAll()
    }

    @Test
    fun permanentLoginFailuresAbortImmediatelyAndNotifyListenerWhileExhaustionNotifiesAfterCap() = runTest(StandardTestDispatcher()) {
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val sessions = LinkedHashMap<String, ViewerSession>()
        val listener = RecordingListener()
        var failureToThrow: Throwable? = null

        val manager = createManager(
            testScope = this,
            listener = listener,
            createdSessions = sessions,
            networkMonitor = monitor,
            credentialsProvider = {
                CompanionReconnectCredentials(Grid.AGNI, "secret", "", true)
            },
            loginAction = { _, _, _, _, _ ->
                failureToThrow?.let { throw it }
                fakeLoginResult()
            },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
            completePendingPauseAction = {},
            reconnectMaxAttempts = 2,
            reconnectDelayCalculator = { 1_000L },
        )

        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)
        runCurrent()

        val ariaSession = requireNotNull(sessions[ariaScope])
        val kaiSession = requireNotNull(sessions[kaiScope])

        // 1. MFA challenge aborts immediately on first attempt and notifies MFA_REQUIRED.
        failureToThrow = LoginFailure(
            reason = "mfa_challenge",
            code = "mfa_required",
            mfaRequired = true,
            message = "Enter authenticator code",
        )
        setSessionFlow(ariaSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(ConnectionState.DISCONNECTED, manager.companionAlts.value.first { it.accountScope == ariaScope }.connectionState)
        assertFalse(manager.hasActiveAutoReconnect())
        assertEquals(1, listener.stoppedAlerts.size)
        assertEquals(ariaScope, listener.stoppedAlerts[0].first)
        assertEquals(CompanionDisconnectReason.MFA_REQUIRED, listener.stoppedAlerts[0].second)

        // 2. Transient errors retry up to maxAttempts (2) then notify RETRY_EXHAUSTED.
        failureToThrow = IllegalStateException("Grid unreachable")
        setSessionFlow(kaiSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(manager.hasActiveAutoReconnect())
        advanceTimeBy(1_000L)
        runCurrent()
        assertFalse(manager.hasActiveAutoReconnect())
        assertEquals(0, manager.activeSessionCount())
        assertEquals(2, listener.stoppedAlerts.size)
        assertEquals(kaiScope, listener.stoppedAlerts[1].first)
        assertEquals(CompanionDisconnectReason.RETRY_EXHAUSTED, listener.stoppedAlerts[1].second)

        manager.disconnectAll()
    }

    @Test
    fun kickDisabledAutoReconnectMissingPasswordAndCancellationStopRetriesImmediately() = runTest(StandardTestDispatcher()) {
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val sessions = LinkedHashMap<String, ViewerSession>()
        val listener = RecordingListener()
        var autoReconnectEnabled = true
        var savedPassword = "secret"
        var loginCalls = 0

        val manager = createManager(
            testScope = this,
            listener = listener,
            createdSessions = sessions,
            networkMonitor = monitor,
            autoReconnectEnabledProvider = { autoReconnectEnabled },
            credentialsProvider = {
                CompanionReconnectCredentials(Grid.AGNI, savedPassword, "", true)
            },
            loginAction = { _, _, _, _, _ ->
                loginCalls += 1
                fakeLoginResult()
            },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
            completePendingPauseAction = {},
            reconnectDelayCalculator = { 5_000L },
        )

        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)
        runCurrent()
        val ariaSession = requireNotNull(sessions[ariaScope])
        val kaiSession = requireNotNull(sessions[kaiScope])

        // Simulator kick must NOT start auto-reconnect and must notify KICKED.
        setSessionKickFlag(ariaSession, true)
        setSessionFlow(ariaSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        assertFalse(manager.hasActiveAutoReconnect())
        assertEquals(1, listener.stoppedAlerts.size)
        assertEquals(CompanionDisconnectReason.KICKED, listener.stoppedAlerts.single().second)

        // Unexpected disconnect on Kai starts Scheduled backoff; cancelling auto-reconnect halts immediately.
        setSessionFlow(kaiSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        assertTrue(manager.hasActiveAutoReconnect())
        autoReconnectEnabled = false
        manager.cancelAllAutoReconnects()
        runCurrent()
        assertFalse(manager.hasActiveAutoReconnect())
        assertEquals(0, manager.activeSessionCount())

        // Reconnect Kai manually while auto-reconnect is re-enabled, then clear password -> disconnect does not schedule retries.
        autoReconnectEnabled = true
        val _ = manager.reconnectCompanion(profileKai, Grid.AGNI, "secret", "", true)
        runCurrent()
        assertEquals(ConnectionState.CONNECTED, manager.companionAlts.value.first { it.accountScope == kaiScope }.connectionState)
        savedPassword = ""
        val callsBeforeDisconnect = loginCalls
        setSessionFlow(kaiSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        advanceTimeBy(10_000L)
        runCurrent()
        assertFalse(manager.hasActiveAutoReconnect())
        assertEquals(callsBeforeDisconnect, loginCalls)

        manager.disconnectAll()
    }

    @Test
    fun resolveEffectiveAutoReconnectStatePicksEarliestScheduledDelay() {
        assertEquals(
            AutoReconnectState.Scheduled(1, 10, 2_000L),
            resolveEffectiveAutoReconnectState(
                listOf(
                    AutoReconnectState.Scheduled(3, 10, 8_000L),
                    AutoReconnectState.Scheduled(1, 10, 2_000L),
                    AutoReconnectState.Attempting(2, 10),
                ),
            ),
        )
        assertEquals(
            AutoReconnectState.Attempting(2, 10),
            resolveEffectiveAutoReconnectState(
                listOf(
                    AutoReconnectState.WaitingForNetwork(1, 10),
                    AutoReconnectState.Attempting(2, 10),
                    AutoReconnectState.Idle,
                ),
            ),
        )
        assertEquals(
            AutoReconnectState.WaitingForNetwork(1, 10),
            resolveEffectiveAutoReconnectState(
                listOf(
                    AutoReconnectState.Exhausted(10),
                    AutoReconnectState.WaitingForNetwork(1, 10),
                ),
            ),
        )
        assertEquals(
            AutoReconnectState.Idle,
            resolveEffectiveAutoReconnectState(
                listOf(AutoReconnectState.Idle, AutoReconnectState.Exhausted(10)),
            ),
        )
        // Monotonic scheduledDeadlineElapsedMs takes precedence over smaller initial delayMs.
        val earlierDeadlineLargerDelay = AutoReconnectState.Scheduled(
            attempt = 3,
            maxAttempts = 10,
            delayMs = 30_000L,
            scheduledDeadlineElapsedMs = 130_000L,
        )
        val laterDeadlineSmallerDelay = AutoReconnectState.Scheduled(
            attempt = 1,
            maxAttempts = 10,
            delayMs = 10_000L,
            scheduledDeadlineElapsedMs = 135_000L,
        )
        assertEquals(
            earlierDeadlineLargerDelay,
            resolveEffectiveAutoReconnectState(
                listOf(laterDeadlineSmallerDelay, earlierDeadlineLargerDelay),
            ),
        )
        val sameDeadlineSmallerDelay = AutoReconnectState.Scheduled(
            attempt = 2,
            maxAttempts = 10,
            delayMs = 10_000L,
            scheduledDeadlineElapsedMs = 130_000L,
        )
        assertEquals(
            sameDeadlineSmallerDelay,
            resolveEffectiveAutoReconnectState(
                listOf(earlierDeadlineLargerDelay, sameDeadlineSmallerDelay),
            ),
        )
    }

    @Test
    fun wakeScheduledAutoReconnectsAndAwaitWakesOnlyDueCompanionWhileNonAwaitingWakesAll() = runTest(StandardTestDispatcher()) {
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val sessions = LinkedHashMap<String, ViewerSession>()
        val elapsed = java.util.concurrent.atomic.AtomicLong(100_000L)
        val loginCallsByAccount = LinkedHashMap<String, Int>()
        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()

        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            networkMonitor = monitor,
            credentialsProvider = {
                CompanionReconnectCredentials(Grid.AGNI, "secret", "", true)
            },
            loginAction = { _, profile, _, _, _ ->
                val scope = profile.normalizedIdentity()
                loginCallsByAccount[scope] = (loginCallsByAccount[scope] ?: 0) + 1
                fakeLoginResult()
            },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
            completePendingPauseAction = {},
            reconnectDelayCalculator = { 20_000L },
            monotonicClock = elapsed::get,
        )

        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)
        runCurrent()
        assertEquals(1, loginCallsByAccount[ariaScope])
        assertEquals(1, loginCallsByAccount[kaiScope])

        val ariaSession = requireNotNull(sessions[ariaScope])
        val kaiSession = requireNotNull(sessions[kaiScope])

        // Disconnect Aria at t=100_000ms (deadline = 120_000ms) and Kai at t=110_000ms (deadline = 130_000ms).
        setSessionFlow(ariaSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        elapsed.set(110_000L)
        setSessionFlow(kaiSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()

        val earliestScheduled = manager.companionAutoReconnectState.value as AutoReconnectState.Scheduled
        assertEquals(120_000L, earliestScheduled.scheduledDeadlineElapsedMs)

        // Before either deadline elapses (t=115_000ms), alarm wake must return false and keep both Scheduled.
        elapsed.set(115_000L)
        assertFalse(manager.wakeScheduledAutoReconnectsAndAwait(timeoutMs = 3_500L))
        runCurrent()
        assertEquals(1, loginCallsByAccount[ariaScope])
        assertEquals(1, loginCallsByAccount[kaiScope])

        // At Aria's deadline (t=120_000ms), only Aria wakes and reconnects; Kai remains Scheduled at 130_000ms.
        elapsed.set(120_000L)
        assertTrue(manager.wakeScheduledAutoReconnectsAndAwait(timeoutMs = 3_500L))
        runCurrent()
        assertEquals(2, loginCallsByAccount[ariaScope])
        assertEquals(1, loginCallsByAccount[kaiScope])
        assertEquals(
            ConnectionState.CONNECTED,
            manager.companionAlts.value.first { it.accountScope == ariaScope }.connectionState,
        )
        assertEquals(
            ConnectionState.RECONNECTING,
            manager.companionAlts.value.first { it.accountScope == kaiScope }.connectionState,
        )
        val remainingScheduled = manager.companionAutoReconnectState.value as AutoReconnectState.Scheduled
        assertEquals(130_000L, remainingScheduled.scheduledDeadlineElapsedMs)

        // Non-awaiting wakeScheduledAutoReconnects() (Doze exit / foreground) still wakes Kai immediately.
        elapsed.set(122_000L)
        manager.wakeScheduledAutoReconnects()
        runCurrent()
        assertEquals(2, loginCallsByAccount[kaiScope])
        assertEquals(
            ConnectionState.CONNECTED,
            manager.companionAlts.value.first { it.accountScope == kaiScope }.connectionState,
        )
        assertFalse(manager.hasActiveAutoReconnect())

        manager.disconnectAll()
    }

    @Test
    fun connectedCompanionPauseTransitionsNotifyStateChanged() = runTest(UnconfinedTestDispatcher()) {
        val listener = RecordingListener()
        val createdSessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            listener = listener,
            createdSessions = createdSessions,
            // Defer pause so we can observe an explicit post-connect pause transition.
            completePendingPauseAction = { },
            loginAction = { _, _, _, _, _ -> fakeLoginResult() },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
        )

        val result = manager.startCompanion(
            profile = profileAria,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue(result is CompanionStartResult.Started)
        runCurrent()

        val scopeKey = (result as CompanionStartResult.Started).accountScope
        val session = createdSessions.getValue(scopeKey)
        assertTrue(manager.areAllConnectedSessionsPaused())

        val countAfterConnect = listener.activeCounts.size
        setSessionFlow(session, "_agentPaused", false)
        runCurrent()

        assertFalse(manager.areAllConnectedSessionsPaused())
        assertEquals(countAfterConnect + 1, listener.activeCounts.size)
        assertEquals(1, listener.activeCounts.last())

        setSessionFlow(session, "_agentPaused", true)
        runCurrent()

        assertTrue(manager.areAllConnectedSessionsPaused())
        assertEquals(countAfterConnect + 2, listener.activeCounts.size)
        assertEquals(1, listener.activeCounts.last())

        // Disconnect and verify subsequent pause resets while disconnected do not emit spurious updates.
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        val countAfterDisconnect = listener.activeCounts.size

        setSessionFlow(session, "_agentPaused", false)
        runCurrent()
        assertEquals(countAfterDisconnect, listener.activeCounts.size)
    }

    @Test
    fun disconnectAllLogsOutCompanionsConcurrentlyAndCancelsAutoReconnect() = runTest(StandardTestDispatcher()) {
        val listener = RecordingListener()
        val createdSessions = LinkedHashMap<String, ViewerSession>()
        val ariaLogoutStarted = CompletableDeferred<Unit>()
        val kaiLogoutStarted = CompletableDeferred<Unit>()
        val releaseLogouts = CompletableDeferred<Unit>()
        val manager = createManager(
            testScope = this,
            listener = listener,
            createdSessions = createdSessions,
            loginAction = { _, profile, _, _, _ ->
                val parts = profile.residentName.split(".")
                fakeLoginResult(firstName = parts[0], lastName = parts[1])
            },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
            logoutAction = { session ->
                when (session) {
                    createdSessions.values.elementAt(0) -> {
                        val _ = ariaLogoutStarted.complete(Unit)
                    }

                    createdSessions.values.elementAt(1) -> {
                        val _ = kaiLogoutStarted.complete(Unit)
                    }
                }
                releaseLogouts.await()
                setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
            },
        )

        val first = manager.startCompanion(
            profile = profileAria,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        val second = manager.startCompanion(
            profile = profileKai,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue(first is CompanionStartResult.Started)
        assertTrue(second is CompanionStartResult.Started)
        runCurrent()
        assertEquals(2, manager.activeSessionCount())

        val disconnectJob = launch {
            manager.disconnectAll()
        }
        runCurrent()

        // Both companions must be detached immediately and enter logoutAction concurrently
        // before either logout completes.
        assertFalse(manager.hasActiveCompanionSessions())
        assertFalse(manager.hasActiveAutoReconnect())
        assertEquals(0, manager.activeSessionCount())
        assertEquals(
            setOf(
                (first as CompanionStartResult.Started).accountScope,
                (second as CompanionStartResult.Started).accountScope,
            ),
            listener.detachedScopes.toSet(),
        )
        assertTrue("First companion logout must start concurrently", ariaLogoutStarted.isCompleted)
        assertTrue("Second companion logout must start concurrently before first finishes", kaiLogoutStarted.isCompleted)
        assertFalse("disconnectAll() must await concurrent companion logouts", disconnectJob.isCompleted)

        val _ = releaseLogouts.complete(Unit)
        runCurrent()
        assertTrue("disconnectAll() must complete once concurrent logouts finish", disconnectJob.isCompleted)
    }

    @Test
    fun normalizedIdentityStaticHelperMatchesProfileAndPrimaryCollisionChecks() = runTest(UnconfinedTestDispatcher()) {
        val staticScope = SavedAccountProfile.normalizedIdentity("  ${Grid.AGNI.key.uppercase()} ", "  aria.trader  ")
        assertEquals(profileAria.normalizedIdentity(), staticScope)

        var activePrimary = ""
        val manager = createManager(
            testScope = this,
            primaryScope = { activePrimary },
        )

        // When primary is idle (""), any saved account can start as a companion.
        val startedWhileIdle = manager.startCompanion(
            profile = profileAria,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertTrue(startedWhileIdle is CompanionStartResult.Started)
        manager.disconnectCompanion(staticScope)

        // When primary scope is populated via the static helper, collision checks reject start/reconnect.
        activePrimary = SavedAccountProfile.normalizedIdentity(Grid.AGNI.key, "Aria.Trader")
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
            CompanionStartResult.MatchesPrimaryAccount,
            manager.reconnectCompanion(
                profile = profileAria,
                grid = Grid.AGNI,
                password = "secret",
                mfaHash = "",
                tosAccepted = true,
            ),
        )
    }

    @Test
    fun disconnectCompanionAwaitsLogoutAndCleansUpOnCancellation() = runTest(UnconfinedTestDispatcher()) {
        val createdSessions = LinkedHashMap<String, ViewerSession>()
        val manager = createManager(
            testScope = this,
            createdSessions = createdSessions,
            loginAction = { _, _, _, _, _ -> fakeLoginResult() },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
        )

        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()
        assertTrue(manager.startCompanion(profileAria, Grid.AGNI, "secret", "", tosAccepted = true) is CompanionStartResult.Started)
        assertTrue(manager.startCompanion(profileKai, Grid.AGNI, "secret", "", tosAccepted = true) is CompanionStartResult.Started)
        runCurrent()

        val ariaSession = requireNotNull(createdSessions[ariaScope])
        val kaiSession = requireNotNull(createdSessions[kaiScope])
        assertEquals(ConnectionState.CONNECTED, ariaSession.state.value)
        assertEquals(ConnectionState.CONNECTED, kaiSession.state.value)

        // Case 1: disconnectCompanion suspends until logoutDone completes.
        val kaiDisconnectJob = launch { manager.disconnectCompanion(kaiScope) }
        runCurrent()
        assertFalse(manager.isMonitoring(kaiScope))
        assertEquals(ConnectionState.LOGGING_OUT, kaiSession.state.value)
        assertTrue("disconnectCompanion should still be awaiting session.logout()", kaiDisconnectJob.isActive)

        val kaiLogoutDone = readSessionLogoutDone(kaiSession)
        assertNotNull(kaiLogoutDone)
        val _ = kaiLogoutDone!!.complete(Unit)
        kaiDisconnectJob.join()
        assertEquals(ConnectionState.DISCONNECTED, kaiSession.state.value)

        // Case 2: Canceling while awaiting logout rethrows CancellationException cleanly.
        val ariaDisconnectJob = launch { manager.disconnectCompanion(ariaScope) }
        runCurrent()
        assertFalse(manager.isMonitoring(ariaScope))
        assertEquals(ConnectionState.LOGGING_OUT, ariaSession.state.value)
        assertTrue(ariaDisconnectJob.isActive)

        ariaDisconnectJob.cancelAndJoin()
        assertTrue(ariaDisconnectJob.isCancelled)
    }

    @Test
    fun wakeScheduledAutoReconnectsAndAwaitRefreshesAggregateStateSynchronouslyWithoutRunCurrent() = runTest(StandardTestDispatcher()) {
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val sessions = LinkedHashMap<String, ViewerSession>()
        val elapsed = java.util.concurrent.atomic.AtomicLong(100_000L)
        val ariaScope = profileAria.normalizedIdentity()
        val kaiScope = profileKai.normalizedIdentity()

        val manager = createManager(
            testScope = this,
            createdSessions = sessions,
            networkMonitor = monitor,
            credentialsProvider = {
                CompanionReconnectCredentials(Grid.AGNI, "secret", "", true)
            },
            loginAction = { _, _, _, _, _ -> fakeLoginResult() },
            connectAction = { session, _, _, _ ->
                setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            },
            completePendingPauseAction = {},
            reconnectDelayCalculator = { 20_000L },
            monotonicClock = elapsed::get,
        )

        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val _ = manager.startCompanion(profileKai, Grid.AGNI, "secret", "", true)
        runCurrent()

        val ariaSession = requireNotNull(sessions[ariaScope])
        val kaiSession = requireNotNull(sessions[kaiScope])

        // Disconnect Aria at t=100_000ms (deadline = 120_000ms) and Kai at t=110_000ms (deadline = 130_000ms).
        setSessionFlow(ariaSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()
        elapsed.set(110_000L)
        setSessionFlow(kaiSession, "_state", ConnectionState.DISCONNECTED)
        runCurrent()

        val initialScheduled = manager.companionAutoReconnectState.value as AutoReconnectState.Scheduled
        assertEquals(120_000L, initialScheduled.scheduledDeadlineElapsedMs)

        // At Aria's deadline, wakeScheduledAutoReconnectsAndAwait() must publish Kai's 130_000ms
        // deadline synchronously before returning (without a trailing runCurrent()).
        elapsed.set(120_000L)
        assertTrue(manager.wakeScheduledAutoReconnectsAndAwait(timeoutMs = 3_500L))
        val afterFirstWake = manager.companionAutoReconnectState.value as AutoReconnectState.Scheduled
        assertEquals(130_000L, afterFirstWake.scheduledDeadlineElapsedMs)

        // At Kai's deadline, waking Kai must clear the Scheduled aggregate state synchronously
        // before returning (without a trailing runCurrent()).
        elapsed.set(130_000L)
        assertTrue(manager.wakeScheduledAutoReconnectsAndAwait(timeoutMs = 3_500L))
        assertFalse(manager.companionAutoReconnectState.value is AutoReconnectState.Scheduled)

        manager.disconnectAll()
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

    @Test
    fun delayedAggressiveTrimCannotDisconnectReplacementForSameAccount() = runTest(StandardTestDispatcher()) {
        val listener = RecordingListener()
        val manager = createManager(
            testScope = this,
            listener = listener,
            deviceTierProvider = { DeviceTier.CONSTRAINED },
        )
        val account = profileAria.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        val original = manager.sessionFor(account)
        assertNotNull(original)

        manager.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, manager.activeSessionCount())
        manager.disconnectCompanion(account)
        val replacement = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)
        assertTrue(replacement is CompanionStartResult.Started)
        val replacementSession = manager.sessionFor(account)
        assertNotNull(replacementSession)
        assertFalse(original === replacementSession)

        runCurrent()
        assertTrue(manager.sessionFor(account) === replacementSession)
        assertEquals(1, manager.activeSessionCount())
        assertEquals(listOf(account), listener.detachedScopes)
        manager.disconnectAll()
    }

    @Test
    fun delayedAggressiveTrimRechecksViewedAccountAndCurrentTier() = runTest(StandardTestDispatcher()) {
        val listener = RecordingListener()
        var viewedScope: String? = null
        var tier = DeviceTier.CONSTRAINED
        val manager = createManager(
            testScope = this,
            listener = listener,
            isAltActivelyViewed = { it == viewedScope },
            maxCompanionSessionsProvider = { DeviceTierDefaults.forTier(tier).maxCompanionSessions },
            deviceTierProvider = { tier },
        )
        val account = profileAria.normalizedIdentity()
        val _ = manager.startCompanion(profileAria, Grid.AGNI, "secret", "", true)

        manager.trimMemory(MemoryTrimTier.AGGRESSIVE)
        viewedScope = account
        runCurrent()
        assertEquals(1, manager.activeSessionCount())

        viewedScope = null
        manager.trimMemory(MemoryTrimTier.AGGRESSIVE)
        tier = DeviceTier.STANDARD
        runCurrent()
        assertEquals(1, manager.activeSessionCount())
        assertTrue(listener.detachedScopes.isEmpty())

        tier = DeviceTier.CONSTRAINED
        manager.trimMemory(MemoryTrimTier.AGGRESSIVE)
        runCurrent()
        assertEquals(0, manager.activeSessionCount())
        assertEquals(listOf(account), listener.detachedScopes)
    }

    @Test
    fun startCompanionRegistersSessionAttachesObserversAndLaunchesLogin() = runTest(UnconfinedTestDispatcher()) {
        val ariaScope = profileAria.normalizedIdentity()
        val sessions = LinkedHashMap<String, ViewerSession>()
        val attached = mutableListOf<Triple<String, String, ViewerSession>>()
        val deliveredIms = mutableListOf<ChatEntry>()
        val observedActiveCountsDuringCallbacks = mutableListOf<Int>()
        val loginProfiles = mutableListOf<Pair<Grid, SavedAccountProfile>>()
        lateinit var manager: CompanionSessionManager
        val listener = object : CompanionEventListener {
            override fun onCompanionStateChanged(activeCount: Int) {
                val _ = observedActiveCountsDuringCallbacks.add(manager.activeSessionCount())
                if (activeCount > 0) {
                    assertNotNull(manager.sessionFor(ariaScope))
                    assertEquals(profileAria, manager.profileFor(ariaScope))
                }
            }

            override fun onCompanionSessionAttached(
                accountScope: String,
                residentName: String,
                session: ViewerSession,
            ) {
                val _ = attached.add(Triple(accountScope, residentName, session))
                assertEquals(1, manager.activeSessionCount())
                assertTrue(manager.sessionFor(accountScope) === session)
                assertEquals(profileAria, manager.profileFor(accountScope))
            }

            override fun onCompanionIncomingIm(
                accountScope: String,
                residentName: String,
                entry: ChatEntry,
            ) {
                val _ = deliveredIms.add(entry)
            }
        }
        manager = createManager(
            testScope = this,
            listener = listener,
            createdSessions = sessions,
            loginAction = { grid, profile, _, _, _ ->
                val _ = loginProfiles.add(grid to profile)
                kotlinx.coroutines.awaitCancellation()
            },
        )

        val result = manager.startCompanion(
            profile = profileAria,
            grid = Grid.AGNI,
            password = "secret",
            mfaHash = "",
            tosAccepted = true,
        )
        assertEquals(CompanionStartResult.Started(ariaScope), result)
        assertEquals(1, manager.activeSessionCount())
        val createdSession = requireNotNull(sessions[ariaScope])
        assertTrue(manager.sessionFor(ariaScope) === createdSession)
        assertEquals(1, attached.size)
        assertEquals(ariaScope, attached.single().first)
        assertEquals(profileAria.residentName, attached.single().second)
        assertTrue(attached.single().third === createdSession)
        assertEquals(listOf(Grid.AGNI to profileAria), loginProfiles)
        assertTrue(observedActiveCountsDuringCallbacks.contains(1))

        val incoming = ChatEntry(
            id = 901L,
            fromId = UUID.randomUUID(),
            fromName = "Observer.Check",
            text = "Ping after attach",
            kind = ChatKind.IM,
            timestampMs = 1_700_000_123_000L,
        )
        setSessionFlow(createdSession, "_chat", listOf(incoming))
        assertEquals(listOf(incoming), deliveredIms)

        manager.disconnectAll()
    }

    @Test
    fun concurrentStartAndDisconnectCompanionCompleteWithoutDeadlock() {
        val managerScope = CoroutineScope(SupervisorJob())
        val ariaScope = profileAria.normalizedIdentity()
        val networkMonitor = BasicNetworkMonitor(initialOnline = true)
        lateinit var manager: CompanionSessionManager
        val listener = object : CompanionEventListener {
            override fun onCompanionStateChanged(activeCount: Int) {
                val _ = manager.activeSessionCount()
                val _ = manager.sessionFor(ariaScope)
                val _ = manager.profileFor(ariaScope)
            }

            override fun onCompanionSessionAttached(
                accountScope: String,
                residentName: String,
                session: ViewerSession,
            ) {
                val _ = manager.activeSessionCount()
                val _ = manager.sessionFor(accountScope)
                val _ = manager.profileFor(accountScope)
            }

            override fun onCompanionSessionDetached(accountScope: String) {
                val _ = manager.activeSessionCount()
                val _ = manager.sessionFor(accountScope)
            }
        }
        manager = CompanionSessionManager(
            parentScope = managerScope,
            activePrimaryAccountScope = { "secondlife|primary.resident" },
            endpointPolicyForGrid = { EndpointPolicy.forGrid(allowsLocal = false) },
            sessionFactory = { _, _, policy, sessionScope ->
                CompanionSessionManager.createHeadlessCompanionSession(
                    http = UrlConnectionHttp(endpointPolicy = policy),
                    eventQueueHttp = UrlConnectionHttp(endpointPolicy = policy),
                    scope = sessionScope,
                    endpointPolicy = policy,
                    networkMonitor = networkMonitor,
                )
            },
            loginAction = { _, _, _, _, _ -> kotlinx.coroutines.awaitCancellation() },
            listener = listener,
            clock = { 1_700_000_000_000L },
            networkMonitor = networkMonitor,
            monotonicClock = { System.nanoTime() / 1_000_000L },
            logoutAction = { },
        )

        val iterations = 100
        val startGate = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)

        val starter = Thread {
            try {
                assertTrue(startGate.await(5, TimeUnit.SECONDS))
                repeat(iterations) {
                    val result = manager.startCompanion(
                        profile = profileAria,
                        grid = Grid.AGNI,
                        password = "secret",
                        mfaHash = "",
                        tosAccepted = true,
                    )
                    assertTrue(
                        result is CompanionStartResult.Started || result is CompanionStartResult.AlreadyActive,
                    )
                }
            } catch (t: Throwable) {
                val _ = failure.compareAndSet(null, t)
            }
        }

        val disconnector = Thread {
            try {
                assertTrue(startGate.await(5, TimeUnit.SECONDS))
                repeat(iterations) {
                    runBlocking {
                        manager.disconnectCompanion(ariaScope)
                    }
                }
            } catch (t: Throwable) {
                val _ = failure.compareAndSet(null, t)
            }
        }

        try {
            starter.start()
            disconnector.start()
            startGate.countDown()

            starter.join(10_000L)
            disconnector.join(10_000L)
            assertFalse("starter thread deadlocked during concurrent start/disconnect", starter.isAlive)
            assertFalse("disconnector thread deadlocked during concurrent start/disconnect", disconnector.isAlive)
            failure.get()?.let { throw it }

            runBlocking {
                manager.disconnectAll()
            }
            assertEquals(0, manager.activeSessionCount())
        } finally {
            managerScope.cancel()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun readSessionLogoutDone(session: ViewerSession): CompletableDeferred<Unit>? {
        val worldStateField = ViewerSession::class.java.getDeclaredField("worldState")
        worldStateField.isAccessible = true
        val worldState = worldStateField.get(session) ?: return null
        val logoutDoneField = worldState.javaClass.getDeclaredField("logoutDone")
        logoutDoneField.isAccessible = true
        return logoutDoneField.get(worldState) as? CompletableDeferred<Unit>
    }
}
