package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.chatLogsEnabled
import app.linkpoint.viewer.data.loadRecentPeople
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SessionPersistenceScopeRobolectricTest {
    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    private val openSimGrid = Grid(
        key = "custom_osgrid_test",
        label = "Test OpenSim Grid",
        loginUrl = "https://login.opensim.example:8002/",
    )

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
        clearAppStorage()
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
        clearAppStorage()
    }

    private fun clearAppStorage() {
        File(app.filesDir, "chat_logs").deleteRecursively()
        File(app.filesDir, "offline_outbox").deleteRecursively()
    }

    private fun createHost(
        prefsName: String,
        scopeDispatcher: TestDispatcher,
        ioDispatcher: TestDispatcher,
    ): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        prefs.chatLogsEnabled = true
        prefs.saveCustomGrids(listOf(openSimGrid))
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            scopeDispatcher = scopeDispatcher,
            persistenceIoDispatcher = ioDispatcher,
        )
        createdHosts += host
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        // _recentPeople lives on the socialState delegate (no ViewerSession
        // backing field); fall back to it for decomposed session flows.
        val flow = try {
            val field = ViewerSession::class.java.getDeclaredField(fieldName)
            field.isAccessible = true
            field.get(session) as MutableStateFlow<T>
        } catch (_: NoSuchFieldException) {
            val socialField = ViewerSession::class.java.getDeclaredField("socialState")
            socialField.isAccessible = true
            val socialState = socialField.get(session)
            val field = socialState.javaClass.getDeclaredField(fieldName)
            field.isAccessible = true
            field.get(socialState) as MutableStateFlow<T>
        }
        flow.value = value
    }

    private fun setSessionField(
        session: ViewerSession,
        fieldName: String,
        value: Any?,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(session, value)
    }

    private fun setHostField(
        host: ViewerHost,
        fieldName: String,
        value: Any?,
    ) {
        val field = ViewerHost::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(host, value)
    }

    private fun simulateConnectedSession(
        host: ViewerHost,
        grid: Grid,
        residentName: String,
        selfId: UUID,
    ): SessionPersistenceScope {
        setHostField(host, "activeSessionGridKey", grid.key)
        setHostField(host, "activeSessionResidentName", residentName)
        val scope = host.beginSessionPersistenceScope(
            gridKey = grid.key,
            residentName = residentName,
            selfId = selfId,
        )
        setSessionField(host.session, "agentIdBacking", selfId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        return scope
    }

    @Test
    fun delayedIoCollectorsDoNotBleedAcrossDisconnectAndSelectActiveGrid() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("delayed_io_disconnect_bleed", scopeDispatcher, ioDispatcher)

        // Let initial collector subscriptions register (including initial empty groupNotices emission).
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val imSessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val noticeId = UUID.randomUUID()

        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        // Emit live chat, 1-to-1 IM, group chat, and group notice on Agni,
        // intentionally NOT advancing ioScheduler to simulate delayed Dispatchers.IO execution.
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = peerId,
                    fromName = "Agni Neighbor",
                    text = "Secret Agni local chat",
                    timestampMs = 1_700_000_001_000L,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Agni Friend",
                    text = "Secret Agni IM",
                    sessionId = imSessionId,
                    outgoing = false,
                    timestampMs = 1_700_000_002_000L,
                    peerName = "Agni Friend",
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 3L,
                        groupId = groupId,
                        fromId = peerId,
                        fromName = "Agni Member",
                        text = "Secret Agni group chat",
                        timestampMs = 1_700_000_003_000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = noticeId,
                    groupId = groupId,
                    groupName = "Agni Builders",
                    senderName = "Agni Officer",
                    subject = "Agni Meeting",
                    body = "Do not leak to OpenSim",
                    timestampMs = 1_700_000_004_000L,
                ),
            ),
        )

        // Disconnect unexpectedly (retaining _chat / _groupChat / _groupNotices) and pick OpenSim on LoginScreen.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        host.prefs.rememberedName = "Bob OpenSim"
        host.selectActiveGrid(openSimGrid.key)
        assertNull(host.connectedPersistenceScope())
        assertFalse(host.isPersistenceScopeActive(agniScope))

        // Now flush all delayed IO collector work.
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val openSimAccountKey = host.prefs.canonicalAccountScope(openSimGrid.key, "Bob OpenSim")
        assertTrue(
            "Expected zero ChatLogStore writes for OpenSim after disconnect + selectActiveGrid",
            host.chatLogStore.loadRecentByChannel(openSimAccountKey).isEmpty(),
        )
        assertTrue(
            "Expected zero OfflineOutboxStore IM peer writes for OpenSim after disconnect + selectActiveGrid",
            host.offlineOutboxStore.loadImPeers(openSimAccountKey).isEmpty(),
        )

        // Now connect on OpenSim (new epoch) and emit a new message.
        // Retained Agni entries (IDs 1..3 and noticeId) must NOT be replayed into OpenSim!
        val bobId = UUID.randomUUID()
        val openSimScope = simulateConnectedSession(host, openSimGrid, "Bob OpenSim", bobId)
        assertTrue(openSimScope.epoch > agniScope.epoch)
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        setSessionFlow(
            host.session,
            "_chat",
            host.session.chat.value + ChatEntry(
                id = 4L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "OpenSim Neighbor",
                text = "Hello OpenSim",
                timestampMs = 1_700_000_010_000L,
            ),
        )
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val openSimLogs = host.chatLogStore.loadRecentByChannel(openSimAccountKey)
        val localMessages = openSimLogs[ChatLogStore.CHANNEL_LOCAL].orEmpty().map { it.message }
        assertEquals(listOf("Hello OpenSim"), localMessages)
        assertTrue(openSimLogs["im_$imSessionId"].isNullOrEmpty())
        assertTrue(openSimLogs["group_$groupId"].isNullOrEmpty())
        assertTrue(host.offlineOutboxStore.loadImPeers(openSimAccountKey).isEmpty())
    }

    @Test
    fun switchToSavedAccountIsolatesInFlightChatGroupChatAndGroupNoticesAcrossGrids() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("switch_saved_account_isolation", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val imSessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        // Queue in-flight emissions from Agni without advancing IO dispatcher yet.
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 10L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Alice Peer",
                    text = "In-flight Agni IM during account switch",
                    sessionId = imSessionId,
                    outgoing = false,
                    timestampMs = 1_700_000_020_000L,
                    peerName = "Alice Peer",
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 11L,
                        groupId = groupId,
                        fromId = peerId,
                        fromName = "Alice Groupie",
                        text = "In-flight Agni group chat during account switch",
                        timestampMs = 1_700_000_021_000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = UUID.randomUUID(),
                    groupId = groupId,
                    groupName = "Agni Guild",
                    senderName = "Guild Leader",
                    subject = "In-flight Agni notice",
                    body = "Must never land in OpenSim",
                    timestampMs = 1_700_000_022_000L,
                ),
            ),
        )

        val targetProfile = SavedAccountProfile(
            gridKey = openSimGrid.key,
            gridLabel = openSimGrid.label,
            residentName = "Bob OpenSim",
            startLocation = "last",
            lastLoginMs = 1_700_000_000_000L,
        )
        host.switchToSavedAccount(targetProfile)

        // Scope must already be invalidated synchronously before session.logout() finishes,
        // even though prefs.gridKey was updated immediately for UI callers.
        assertNull(host.connectedPersistenceScope())
        assertFalse(host.isPersistenceScopeActive(agniScope))
        assertEquals(openSimGrid.key, host.prefs.gridKey)

        // Flush delayed IO collectors while logout completes.
        ioScheduler.runCurrent()
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val bobAccountKey = host.prefs.canonicalAccountScope(openSimGrid.key, "Bob OpenSim")
        assertTrue(host.chatLogStore.loadRecentByChannel(bobAccountKey).isEmpty())
        assertTrue(host.offlineOutboxStore.loadImPeers(bobAccountKey).isEmpty())
    }

    @Test
    fun connectedSessionPersistsChatImPeersGroupChatAndGroupNoticesOnAgniAndOpenSim() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("connected_multi_grid_persistence", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        // --- Session 1: Agni ---
        val agniSelfId = UUID.randomUUID()
        val agniPeerId = UUID.randomUUID()
        val agniImSession = UUID.randomUUID()
        val agniGroupId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", agniSelfId)
        assertNotNull(host.connectedPersistenceScope())
        assertEquals(agniScope, host.connectedPersistenceScope())
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 100L,
                    kind = ChatKind.LOCAL,
                    fromId = agniPeerId,
                    fromName = "Agni Local",
                    text = "Hello on Agni",
                    timestampMs = 1_700_000_100_000L,
                ),
                ChatEntry(
                    id = 101L,
                    kind = ChatKind.IM,
                    fromId = agniPeerId,
                    fromName = "Agni Buddy",
                    text = "DM on Agni",
                    sessionId = agniImSession,
                    outgoing = false,
                    timestampMs = 1_700_000_101_000L,
                    peerName = "Agni Buddy",
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                agniGroupId to listOf(
                    GroupChatEntry(
                        id = 102L,
                        groupId = agniGroupId,
                        fromId = agniPeerId,
                        fromName = "Agni Member",
                        text = "Group hello on Agni",
                        timestampMs = 1_700_000_102_000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = UUID.randomUUID(),
                    groupId = agniGroupId,
                    groupName = "Agni Club",
                    senderName = "Agni Mod",
                    subject = "Agni Event",
                    body = "Starts at noon",
                    timestampMs = 1_700_000_103_000L,
                ),
            ),
        )
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val agniLogs = host.chatLogStore.loadRecentByChannel(agniScope.accountKey)
        assertEquals(listOf("Hello on Agni"), agniLogs[ChatLogStore.CHANNEL_LOCAL].orEmpty().map { it.message })
        assertEquals(listOf("DM on Agni"), agniLogs["im_$agniImSession"].orEmpty().map { it.message })
        val agniGroupMessages = agniLogs["group_$agniGroupId"].orEmpty().map { it.message }
        assertTrue(agniGroupMessages.contains("Group hello on Agni"))
        assertTrue(agniGroupMessages.any { it.contains("[Notice] Agni Event") })
        val agniPeers = host.offlineOutboxStore.loadImPeers(agniScope.accountKey)
        assertEquals(1, agniPeers.size)
        assertEquals(agniPeerId.toString(), agniPeers.single().peerId)

        // --- Disconnect Agni and connect Session 2: Custom OpenSim Grid ---
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(host.session, "_chat", emptyList<ChatEntry>())
        setSessionFlow(host.session, "_groupChat", emptyMap<UUID, List<GroupChatEntry>>())
        setSessionFlow(host.session, "_groupNotices", emptyList<GroupNotice>())
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val osSelfId = UUID.randomUUID()
        val osPeerId = UUID.randomUUID()
        val osImSession = UUID.randomUUID()
        val osGroupId = UUID.randomUUID()
        val osScope = simulateConnectedSession(host, openSimGrid, "Bob OpenSim", osSelfId)
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 200L,
                    kind = ChatKind.LOCAL,
                    fromId = osPeerId,
                    fromName = "OS Local",
                    text = "Hello on OpenSim",
                    timestampMs = 1_700_000_200_000L,
                ),
                ChatEntry(
                    id = 201L,
                    kind = ChatKind.IM,
                    fromId = osPeerId,
                    fromName = "OS Buddy",
                    text = "DM on OpenSim",
                    sessionId = osImSession,
                    outgoing = false,
                    timestampMs = 1_700_000_201_000L,
                    peerName = "OS Buddy",
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                osGroupId to listOf(
                    GroupChatEntry(
                        id = 202L,
                        groupId = osGroupId,
                        fromId = osPeerId,
                        fromName = "OS Member",
                        text = "Group hello on OpenSim",
                        timestampMs = 1_700_000_202_000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = UUID.randomUUID(),
                    groupId = osGroupId,
                    groupName = "OS Club",
                    senderName = "OS Mod",
                    subject = "OS Event",
                    body = "Starts at 5pm",
                    timestampMs = 1_700_000_203_000L,
                ),
            ),
        )
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val osLogs = host.chatLogStore.loadRecentByChannel(osScope.accountKey)
        assertEquals(listOf("Hello on OpenSim"), osLogs[ChatLogStore.CHANNEL_LOCAL].orEmpty().map { it.message })
        assertEquals(listOf("DM on OpenSim"), osLogs["im_$osImSession"].orEmpty().map { it.message })
        val osGroupMessages = osLogs["group_$osGroupId"].orEmpty().map { it.message }
        assertTrue(osGroupMessages.contains("Group hello on OpenSim"))
        assertTrue(osGroupMessages.any { it.contains("[Notice] OS Event") })
        val osPeers = host.offlineOutboxStore.loadImPeers(osScope.accountKey)
        assertEquals(1, osPeers.size)
        assertEquals(osPeerId.toString(), osPeers.single().peerId)

        // Verify strict isolation: Agni logs still have no OpenSim entries.
        val agniLogsAfter = host.chatLogStore.loadRecentByChannel(agniScope.accountKey)
        assertEquals(listOf("Hello on Agni"), agniLogsAfter[ChatLogStore.CHANNEL_LOCAL].orEmpty().map { it.message })
        assertTrue(agniLogsAfter["im_$osImSession"].isNullOrEmpty())
    }

    @Test
    fun recentPeopleAndPaymentNoticesDropEmissionsWhenDisconnectedOrInvalidated() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("recent_people_and_payment_guards", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        scopeScheduler.runCurrent()

        // Disconnect and switch LoginScreen grid to OpenSim.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        host.prefs.rememberedName = "Bob OpenSim"
        host.selectActiveGrid(openSimGrid.key)
        scopeScheduler.runCurrent()

        val openSimAccountKey = host.prefs.canonicalAccountScope(openSimGrid.key, "Bob OpenSim")
        val agniPerson = RecentPerson(
            id = UUID.randomUUID(),
            name = "Agni Stranger",
            source = RecentInteractionSource.LOCAL_CHAT,
            lastSeenAtMs = 1_700_000_300_000L,
        )
        val agniPayment = PaymentNotice(
            id = 500L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Agni Merchant",
            isResident = true,
            amount = 250,
            description = "Agni purchase",
            timestampMs = 1_700_000_301_000L,
        )
        setSessionFlow(host.session, "_recentPeople", listOf(agniPerson))
        setSessionFlow(host.session, "_paymentNotices", listOf(agniPayment))
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        assertTrue(host.prefs.loadRecentPeople(openSimAccountKey).isEmpty())
        assertTrue(host.prefs.loadRecentPeople(agniScope.accountKey).isEmpty())
        assertNull(host.connectedPersistenceScope())
    }

    @Test
    fun localChatHistoryHydrationAbortsWhenScopeInvalidatedBeforeIoRuns() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("hydration_scope_guard", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val agniAccountKey = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Agni")
        host.chatLogStore.append(
            agniAccountKey,
            ChatLogRecord(
                timestampMs = 1_700_000_400_000L,
                channelKey = ChatLogStore.CHANNEL_LOCAL,
                channelLabel = "Local Chat",
                senderName = "Past Friend",
                message = "Historical Agni message",
                outgoing = false,
            ),
        )

        // Connect on Agni: session.state.collect launches launchLocalChatHistoryHydration on ioDispatcher.
        val aliceId = UUID.randomUUID()
        val _ = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        scopeScheduler.runCurrent()

        // Before ioDispatcher executes hydration, invalidate the scope (simulating disconnect/switch).
        host.invalidateSessionPersistenceScope()
        ioScheduler.runCurrent()

        assertTrue(
            "Hydration must abort when SessionPersistenceScope is invalidated before IO runs",
            host.session.chat.value.isEmpty(),
        )
    }

    @Test
    fun midBatchEpochChangeStopsRemainingWritesAndAdvancesCursors() {
        val tracker = SessionPersistenceScopeTracker()
        val scope1 = tracker.beginSession(
            gridKey = Grid.AGNI.key,
            residentName = "Alice Agni",
            accountKey = "agni_alice",
            legacyAccountKey = "agni_Alice Agni",
            selfId = UUID.randomUUID(),
        )
        val chatLogStore = ChatLogStore(File(app.filesDir, "chat_logs_unit"))
        val outboxStore = OfflineOutboxStore(File(app.filesDir, "offline_outbox_unit"))

        var checks = 0
        val entries = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Sender 1",
                text = "First message",
                timestampMs = 1_700_000_500_000L,
            ),
            ChatEntry(
                id = 2L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Sender 2",
                text = "Second message after epoch change",
                timestampMs = 1_700_000_501_000L,
            ),
        )

        val newWatermark = persistChatEntriesBatch(
            entries = entries,
            lastRecordedChatId = Long.MIN_VALUE,
            chatLogsEnabled = true,
            resolveConnectedScope = { tracker.currentOrNull() },
            isScopeActive = { captured ->
                checks++
                // Allow entry 1's two checks (loop entry + pre-append), then bump epoch before entry 2.
                if (checks == 3) {
                    val _ = tracker.beginSession(
                        gridKey = openSimGrid.key,
                        residentName = "Bob OpenSim",
                        accountKey = "opensim_bob",
                        legacyAccountKey = "opensim_Bob OpenSim",
                        selfId = UUID.randomUUID(),
                    )
                }
                tracker.isActive(captured)
            },
            knownName = { null },
            fallbackSelfId = { scope1.selfId },
            offlineOutboxStore = outboxStore,
            chatLogStore = chatLogStore,
        )

        assertEquals(2L, newWatermark)
        val agniMessages = chatLogStore.loadRecentByChannel("agni_alice")[ChatLogStore.CHANNEL_LOCAL]
            .orEmpty()
            .map { it.message }
        assertEquals(listOf("First message"), agniMessages)
        assertTrue(chatLogStore.loadRecentByChannel("opensim_bob").isEmpty())
    }
}
