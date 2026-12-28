package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.CachedNotecardEvent
import app.linkpoint.core.InventoryResetSnapshot
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.SessionInventoryScope
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.tools.ResolvedFavoriteLandmark
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.OfflineInventorySnapshotStore
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitTagFacet
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.chatLogsEnabled
import app.linkpoint.viewer.data.getLastLogoffEpochSec
import app.linkpoint.viewer.data.loadCachedFavoriteLandmarks
import app.linkpoint.viewer.data.loadRecentPeople
import app.linkpoint.viewer.data.saveCustomGrids
import app.linkpoint.viewer.data.setLastLogoffEpochSec
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Shadows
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
        File(app.filesDir, "outfit_lookbook").deleteRecursively()
        File(app.filesDir, OfflineInventorySnapshotStore.DIRECTORY_NAME).deleteRecursively()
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
        // Decomposed session flows live on state delegates (socialState, inventoryState).
        val flow = findFlowField(session, fieldName)
            ?: findDelegateFlowField(session, "socialState", fieldName)
            ?: findDelegateFlowField(session, "inventoryState", fieldName)
            ?: throw NoSuchFieldException(fieldName)
        (flow as MutableStateFlow<T>).value = value
    }

    private fun findFlowField(target: Any, fieldName: String): Any? = try {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.get(target)
    } catch (_: NoSuchFieldException) {
        null
    }

    private fun findDelegateFlowField(session: ViewerSession, delegateFieldName: String, fieldName: String): Any? {
        val delegate = findFlowField(session, delegateFieldName) ?: return null
        return findFlowField(delegate, fieldName)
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

    @Test
    fun teleportHistoryDropsDisconnectedEmissionsAndPersistsWhenConnected() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("teleport_history_scope_guard", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val _ = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        scopeScheduler.runCurrent()

        val agniLanding = TeleportHistoryEntry(
            regionName = "Agni Sandbox",
            regionHandle = 1_099_511_628_032_000L,
            x = 128f,
            y = 128f,
            z = 25f,
            timestampMs = 1_700_000_600_000L,
        )
        setSessionFlow(
            host.session,
            "_teleportHistory",
            TeleportHistoryState(recentLocations = listOf(agniLanding)),
        )
        scopeScheduler.runCurrent()

        assertEquals(
            listOf("Agni Sandbox"),
            host.prefs.loadRecentTeleportLocations(Grid.AGNI.key).map { it.regionName },
        )
        assertTrue(host.prefs.loadRecentTeleportLocations(openSimGrid.key).isEmpty())

        // Disconnect and switch active grid to OpenSim.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        host.prefs.rememberedName = "Bob OpenSim"
        host.selectActiveGrid(openSimGrid.key)
        scopeScheduler.runCurrent()

        // Trailing emission while disconnected must not write to OpenSim or Agni.
        val staleAgniLanding = TeleportHistoryEntry(
            regionName = "Agni Trailing Region",
            regionHandle = 1_099_511_628_032_256L,
            x = 64f,
            y = 64f,
            z = 30f,
            timestampMs = 1_700_000_601_000L,
        )
        setSessionFlow(
            host.session,
            "_teleportHistory",
            TeleportHistoryState(recentLocations = listOf(staleAgniLanding)),
        )
        scopeScheduler.runCurrent()

        assertTrue(
            "Disconnected teleport history emission must not write to OpenSim prefs",
            host.prefs.loadRecentTeleportLocations(openSimGrid.key).isEmpty(),
        )
        assertTrue(host.recentTeleportLocations.value.isEmpty())
        assertEquals(
            listOf("Agni Sandbox"),
            host.prefs.loadRecentTeleportLocations(Grid.AGNI.key).map { it.regionName },
        )

        // Connecting on OpenSim persists OpenSim teleport history to OpenSim only.
        val bobId = UUID.randomUUID()
        val _ = simulateConnectedSession(host, openSimGrid, "Bob OpenSim", bobId)
        scopeScheduler.runCurrent()

        val openSimLanding = TeleportHistoryEntry(
            regionName = "OpenSim Welcome",
            regionHandle = 2_099_511_628_032_000L,
            x = 100f,
            y = 100f,
            z = 22f,
            timestampMs = 1_700_000_602_000L,
        )
        setSessionFlow(
            host.session,
            "_teleportHistory",
            TeleportHistoryState(recentLocations = listOf(openSimLanding)),
        )
        scopeScheduler.runCurrent()

        assertEquals(
            listOf("OpenSim Welcome"),
            host.prefs.loadRecentTeleportLocations(openSimGrid.key).map { it.regionName },
        )
        assertEquals(
            listOf("Agni Sandbox"),
            host.prefs.loadRecentTeleportLocations(Grid.AGNI.key).map { it.regionName },
        )
    }

    @Test
    fun favoriteLandmarksDropsDisconnectedEmissionsAndPersistsWhenConnected() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("favorite_landmarks_scope_guard", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val _ = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        scopeScheduler.runCurrent()

        val agniFavorite = ResolvedFavoriteLandmark(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Agni Home",
            regionName = "Agni Plaza",
            x = 120,
            y = 130,
            z = 25,
        )
        setSessionFlow(
            host.session,
            "_resolvedFavoriteLandmarks",
            ResolvedFavoritesSnapshot(loaded = true, items = listOf(agniFavorite)),
        )
        scopeScheduler.runCurrent()

        assertEquals(
            listOf("Agni Home"),
            host.prefs.loadCachedFavoriteLandmarks(Grid.AGNI.key, "Alice Agni").map { it.name },
        )
        assertTrue(host.prefs.loadCachedFavoriteLandmarks(openSimGrid.key, "Bob OpenSim").isEmpty())

        // Disconnect and switch active grid to OpenSim.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        host.prefs.rememberedName = "Bob OpenSim"
        host.selectActiveGrid(openSimGrid.key)
        scopeScheduler.runCurrent()

        val revisionBefore = host.cachedFavoritesRevision.value
        val staleAgniFavorite = ResolvedFavoriteLandmark(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Trailing Agni Landmark",
            regionName = "Agni Trailing",
            x = 50,
            y = 60,
            z = 22,
        )
        setSessionFlow(
            host.session,
            "_resolvedFavoriteLandmarks",
            ResolvedFavoritesSnapshot(loaded = true, items = listOf(staleAgniFavorite)),
        )
        scopeScheduler.runCurrent()

        assertTrue(
            "Disconnected favorite landmarks emission must not write to OpenSim prefs",
            host.prefs.loadCachedFavoriteLandmarks(openSimGrid.key, "Bob OpenSim").isEmpty(),
        )
        assertEquals(revisionBefore, host.cachedFavoritesRevision.value)
        assertEquals(
            listOf("Agni Home"),
            host.prefs.loadCachedFavoriteLandmarks(Grid.AGNI.key, "Alice Agni").map { it.name },
        )

        // Connecting on OpenSim persists OpenSim favorite landmarks to OpenSim only.
        val bobId = UUID.randomUUID()
        val _ = simulateConnectedSession(host, openSimGrid, "Bob OpenSim", bobId)
        scopeScheduler.runCurrent()

        val openSimFavorite = ResolvedFavoriteLandmark(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "OpenSim Hub",
            regionName = "OS Plaza",
            x = 128,
            y = 128,
            z = 21,
        )
        setSessionFlow(
            host.session,
            "_resolvedFavoriteLandmarks",
            ResolvedFavoritesSnapshot(loaded = true, items = listOf(openSimFavorite)),
        )
        scopeScheduler.runCurrent()

        assertEquals(
            listOf("OpenSim Hub"),
            host.prefs.loadCachedFavoriteLandmarks(openSimGrid.key, "Bob OpenSim").map { it.name },
        )
        assertEquals(
            listOf("Agni Home"),
            host.prefs.loadCachedFavoriteLandmarks(Grid.AGNI.key, "Alice Agni").map { it.name },
        )
    }

    @Test
    fun outfitMetadataSyncDropsWhenDisconnectedOrEpochChangedAndPersistsWhenConnected() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("outfit_metadata_scope_guard", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        scopeScheduler.runCurrent()

        val rootId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val agniOutfitId = UUID.randomUUID()
        val agniInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                myOutfitsId to InventoryFolder(id = myOutfitsId, parentId = rootId, name = "My Outfits", typeDefault = 48, version = 1),
                agniOutfitId to InventoryFolder(id = agniOutfitId, parentId = myOutfitsId, name = "Agni Gala", typeDefault = 47, version = 1),
            ),
            loaded = setOf(myOutfitsId),
        )
        setSessionFlow(host.session, "_inventory", agniInventory)
        scopeScheduler.runCurrent()

        // Wait for the Dispatchers.IO lookbook sync job triggered by the connected collector.
        runBlocking {
            val _ = host.outfitThumbnailRevision.awaitState(timeoutMs = 5_000L, what = "Agni lookbook metadata sync") {
                host.outfitLookbookStore.loadOutfitMetadata(agniScope.accountKey).isNotEmpty()
            }
        }
        assertEquals(
            listOf("Agni Gala"),
            host.outfitLookbookStore.loadOutfitMetadata(agniScope.accountKey).map { it.name },
        )

        // Disconnect and switch active grid to OpenSim.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        host.prefs.rememberedName = "Bob OpenSim"
        host.selectActiveGrid(openSimGrid.key)
        scopeScheduler.runCurrent()

        val openSimAccountKey = host.prefs.canonicalAccountScope(openSimGrid.key, "Bob OpenSim")
        val revisionBefore = host.outfitThumbnailRevision.value

        // Trailing inventory emission while disconnected must not write to OpenSim.
        val staleOutfitId = UUID.randomUUID()
        val trailingAgniInventory = agniInventory.copy(
            folders = agniInventory.folders + (
                staleOutfitId to InventoryFolder(
                    id = staleOutfitId,
                    parentId = myOutfitsId,
                    name = "Trailing Agni Outfit",
                    typeDefault = 47,
                    version = 1,
                )
                ),
        )
        setSessionFlow(host.session, "_inventory", trailingAgniInventory)
        scopeScheduler.runCurrent()

        assertTrue(
            "Disconnected inventory outfit emission must not write to OpenSim lookbook",
            host.outfitLookbookStore.loadOutfitMetadata(openSimAccountKey).isEmpty(),
        )
        assertEquals(revisionBefore, host.outfitThumbnailRevision.value)

        // Calling syncOutfitMetadataAsync with an invalidated scope must abort without updating flows.
        val invalidatedJob = host.syncOutfitMetadataAsync(
            entries = listOf(
                CachedOutfitMetadata(
                    folderId = staleOutfitId,
                    name = "Invalidated Outfit",
                    tags = listOf(OutfitTag(OutfitTagFacet.STYLE, "formal")),
                    dominantColors = listOf(0xFF112233.toInt()),
                    wearCount = 3,
                    lastWornAtMs = 1_700_000_700_000L,
                ),
            ),
            accountScope = agniScope.accountKey,
            persistenceScope = agniScope,
        )
        assertNull(invalidatedJob)
        assertEquals(revisionBefore, host.outfitThumbnailRevision.value)
        assertTrue(host.outfitTagsByFolder.value.isEmpty())
        assertTrue(host.outfitColorsByFolder.value.isEmpty())
        assertTrue(host.outfitWearHistoryByFolder.value.isEmpty())

        // Reconnect on OpenSim (new epoch) and verify stale Agni scope still aborts.
        val bobId = UUID.randomUUID()
        val openSimScope = simulateConnectedSession(host, openSimGrid, "Bob OpenSim", bobId)
        assertTrue(openSimScope.epoch > agniScope.epoch)
        scopeScheduler.runCurrent()

        val staleEpochJob = host.syncOutfitMetadataAsync(
            entries = listOf(
                CachedOutfitMetadata(
                    folderId = staleOutfitId,
                    name = "Stale Epoch Outfit",
                    tags = listOf(OutfitTag(OutfitTagFacet.STYLE, "casual")),
                    dominantColors = listOf(0xFF445566.toInt()),
                    wearCount = 1,
                    lastWornAtMs = 1_700_000_701_000L,
                ),
            ),
            accountScope = agniScope.accountKey,
            persistenceScope = agniScope,
        )
        assertNull(staleEpochJob)
        assertEquals(revisionBefore, host.outfitThumbnailRevision.value)
        assertTrue(host.outfitLookbookStore.loadOutfitMetadata(openSimScope.accountKey).isEmpty())
    }

    @Test
    fun involuntaryDisconnectRecordsLogoffTimestampForClosedSessionEvenWhenPrefsPointElsewhere() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("involuntary_disconnect_logoff_scope", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        scopeScheduler.runCurrent()

        val openSimAccountKey = host.prefs.canonicalAccountScope(openSimGrid.key, "Bob OpenSim")
        val priorBobLogoffSec = 1_700_000_123L
        host.prefs.setLastLogoffEpochSec(openSimAccountKey, priorBobLogoffSec)
        assertNull(host.prefs.getLastLogoffEpochSec(agniScope.accountKey))

        // User changes selected grid and remembered name in preferences while still connected on Agni.
        host.prefs.gridKey = openSimGrid.key
        host.prefs.rememberedName = "Bob OpenSim"

        // Involuntary disconnect occurs (not userInitiatedLogout, no auto-reconnect).
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        scopeScheduler.runCurrent()

        val recordedAgniLogoff = host.prefs.getLastLogoffEpochSec(agniScope.accountKey)
        assertNotNull(
            "Involuntary disconnect must record logoff timestamp for the closed Agni session",
            recordedAgniLogoff,
        )
        assertTrue((recordedAgniLogoff ?: 0L) > 0L)
        assertEquals(
            "Involuntary disconnect on Agni must not overwrite OpenSim account's logoff timestamp",
            priorBobLogoffSec,
            host.prefs.getLastLogoffEpochSec(openSimAccountKey),
        )
        assertNull(host.connectedPersistenceScope())
    }

    private fun sampleInventory(folderName: String): InventoryState {
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                folderId to InventoryFolder(folderId, rootId, folderName, 7, 1),
            ),
            items = mapOf(
                folderId to listOf(
                    InventoryItem(
                        id = itemId,
                        parentId = folderId,
                        name = "$folderName Note",
                        assetType = 7,
                        invType = 7,
                        description = "Scoped test item",
                        assetId = UUID.randomUUID(),
                    ),
                ),
            ),
            loaded = setOf(rootId, folderId),
        )
    }

    private fun pumpUntil(
        scopeScheduler: TestCoroutineScheduler,
        ioScheduler: TestCoroutineScheduler,
        timeoutMs: Long = 5_000L,
        advanceVirtualTime: Boolean = false,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (advanceVirtualTime) {
                scopeScheduler.advanceTimeBy(250L)
                ioScheduler.advanceTimeBy(250L)
            }
            scopeScheduler.runCurrent()
            ioScheduler.runCurrent()
            if (!condition()) {
                Thread.sleep(10L)
            }
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()
        assertTrue("Timed out waiting for async Robolectric work to complete", condition())
    }

    private fun awaitPendingInventorySnapshotWrites(
        host: ViewerHost,
        scopeScheduler: TestCoroutineScheduler,
        ioScheduler: TestCoroutineScheduler,
    ) {
        pumpUntil(scopeScheduler, ioScheduler) {
            synchronized(host.runtime.inventorySnapshotJobsLock) {
                host.runtime.pendingInventorySnapshotJobsByAccount.values.flatten().all { it.isCompleted }
            }
        }
    }

    private fun pinOriginScope(
        host: ViewerHost,
        grid: Grid,
        residentName: String,
        selfId: UUID,
    ): SessionInventoryScope {
        val origin = SessionInventoryScope(
            gridKey = grid.key.trim().lowercase(),
            residentName = residentName,
            agentId = selfId,
            connectionGeneration = 1L,
        )
        setSessionField(host.session, "inventoryOriginScope", origin)
        return origin
    }

    @Test
    fun disconnectedGridSwitchPersistsPriorGridInventoryOnlyToPriorGridStore() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("disconnected_grid_switch_inventory", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        val _ = pinOriginScope(host, Grid.AGNI, "Alice Agni", aliceId)
        val agniInventory = sampleInventory("Agni Private Notes")
        setSessionFlow(host.session, "_inventory", agniInventory)
        scopeScheduler.runCurrent()

        // Disconnect without clearing inventory, then switch grid to OpenSim with Bob in prefs.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        scopeScheduler.runCurrent()
        host.prefs.rememberedName = "Bob OpenSim"
        host.selectActiveGrid(openSimGrid.key)
        pumpUntil(scopeScheduler, ioScheduler) {
            host.runtime.pendingGridCacheJobs.toList().all { it.isCompleted }
        }
        awaitPendingInventorySnapshotWrites(host, scopeScheduler, ioScheduler)

        val openSimAccountKey = host.prefs.canonicalAccountScope(openSimGrid.key, "Bob OpenSim")
        val savedAgni = host.offlineInventorySnapshotStore.loadSnapshot(agniScope.accountKey)
        assertNotNull("Agni inventory must be persisted under Agni's offline store", savedAgni)
        assertTrue(savedAgni!!.folders.any { it.name == "Agni Private Notes" })
        assertNull(
            "Disconnected grid switch must never write Agni inventory into OpenSim's offline store",
            host.offlineInventorySnapshotStore.loadSnapshot(openSimAccountKey),
        )
    }

    @Test
    fun crossGridLoginAndAccountSwitchNeverBleedPriorInventoryIntoIncomingAccount() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("cross_grid_login_account_switch_inventory", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        val _ = pinOriginScope(host, Grid.AGNI, "Alice Agni", aliceId)
        val agniInventory = sampleInventory("Agni Login Reset")
        setSessionFlow(host.session, "_inventory", agniInventory)
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        scopeScheduler.runCurrent()

        // Simulate loginImpl mutating prefs to OpenSim/Bob before clearSessionTransientStateImpl runs.
        host.prefs.gridKey = openSimGrid.key
        host.prefs.rememberedName = "Bob OpenSim"
        host.clearSessionTransientStateImpl(userInitiated = false, clearTransientUserStores = true)
        awaitPendingInventorySnapshotWrites(host, scopeScheduler, ioScheduler)

        val openSimAccountKey = host.prefs.canonicalAccountScope(openSimGrid.key, "Bob OpenSim")
        val savedAgni = host.offlineInventorySnapshotStore.loadSnapshot(agniScope.accountKey)
        assertNotNull("Prior Agni inventory must save under Agni on cross-grid login", savedAgni)
        assertTrue(savedAgni!!.folders.any { it.name == "Agni Login Reset" })
        assertNull(
            "Cross-grid login must never write prior Agni inventory into OpenSim's store",
            host.offlineInventorySnapshotStore.loadSnapshot(openSimAccountKey),
        )

        // Account switch from Agni to OpenSim while disconnected.
        val _ = pinOriginScope(host, Grid.AGNI, "Alice Agni", aliceId)
        setSessionFlow(host.session, "_inventory", sampleInventory("Agni Switch Reset"))
        host.switchToSavedAccount(
            SavedAccountProfile(
                gridKey = openSimGrid.key,
                gridLabel = openSimGrid.label,
                residentName = "Bob OpenSim",
            ),
        )
        pumpUntil(scopeScheduler, ioScheduler) {
            host.runtime.pendingGridCacheJobs.toList().all { it.isCompleted }
        }
        awaitPendingInventorySnapshotWrites(host, scopeScheduler, ioScheduler)

        val savedAgniAfterSwitch = host.offlineInventorySnapshotStore.loadSnapshot(agniScope.accountKey)
        assertNotNull(savedAgniAfterSwitch)
        assertTrue(savedAgniAfterSwitch!!.folders.any { it.name == "Agni Switch Reset" })
        assertNull(
            "Account switch must never write prior Agni inventory into incoming OpenSim account",
            host.offlineInventorySnapshotStore.loadSnapshot(openSimAccountKey),
        )

        // Unverified origin (originScope = null) must drop safely rather than reading mutable prefs.
        val droppedJob = host.handleBeforeInventoryReset(
            InventoryResetSnapshot(
                inventory = sampleInventory("Unverified Orphan Inventory"),
                originScope = null,
            ),
        )
        assertNull("Unverified reset snapshot must be dropped safely", droppedJob)
        assertNull(host.offlineInventorySnapshotStore.loadSnapshot(openSimAccountKey))
    }

    @Test
    fun explicitLogoutPersistsClosingInventoryUnderSignedOutScopeEvenWhenPrefsPointElsewhere() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("explicit_logout_inventory_scope", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        val _ = pinOriginScope(host, Grid.AGNI, "Alice Agni", aliceId)
        setSessionFlow(host.session, "_inventory", sampleInventory("Agni Closing Snapshot"))
        scopeScheduler.runCurrent()

        // Mutate preferences to point at OpenSim with blank rememberedName before explicit logout.
        host.prefs.gridKey = openSimGrid.key
        host.prefs.rememberedName = ""

        host.logout()
        pumpUntil(scopeScheduler, ioScheduler, advanceVirtualTime = true) {
            host.logoutJob?.isCompleted != false
        }
        awaitPendingInventorySnapshotWrites(host, scopeScheduler, ioScheduler)

        val openSimAccountKey = host.prefs.canonicalAccountScope(openSimGrid.key, "Bob OpenSim")
        val savedAgni = host.offlineInventorySnapshotStore.loadSnapshot(agniScope.accountKey)
        assertNotNull("Explicit logout must persist closing inventory under signed-out Agni scope", savedAgni)
        assertTrue(savedAgni!!.folders.any { it.name == "Agni Closing Snapshot" })
        assertNull(host.offlineInventorySnapshotStore.loadSnapshot(openSimAccountKey))
    }

    @Test
    fun notecardCachedCallbackEnforcesLivePersistenceScopeAndOfflineDiskCacheGridMatch() {
        val scopeScheduler = TestCoroutineScheduler()
        val ioScheduler = TestCoroutineScheduler()
        val scopeDispatcher = StandardTestDispatcher(scopeScheduler)
        val ioDispatcher = StandardTestDispatcher(ioScheduler)
        val host = createHost("notecard_cached_scope_guards", scopeDispatcher, ioDispatcher)

        scopeScheduler.runCurrent()
        ioScheduler.runCurrent()

        val aliceId = UUID.randomUUID()
        val agniScope = simulateConnectedSession(host, Grid.AGNI, "Alice Agni", aliceId)
        val agniOrigin = pinOriginScope(host, Grid.AGNI, "Alice Agni", aliceId)
        val openSimOrigin = SessionInventoryScope(
            gridKey = openSimGrid.key,
            residentName = "Bob OpenSim",
            agentId = UUID.randomUUID(),
            connectionGeneration = 1L,
        )
        val openSimAccountKey = host.prefs.canonicalAccountScope(openSimGrid.key, "Bob OpenSim")

        // Ensure active disk cache is on Agni.
        runBlocking {
            host.activateGrid(Grid.AGNI.key)
        }
        assertEquals(GridCacheKey.fromGrid(Grid.AGNI), GridCacheKey.sanitize(host.caches.activeGridKey()))

        // Valid live notecard callback writes to Agni's offline notecard index.
        val validAssetId = UUID.randomUUID()
        val validJob = host.handleNotecardCached(
            CachedNotecardEvent(
                assetId = validAssetId,
                originScope = agniOrigin,
                fromLocalCache = false,
            ),
        )
        assertNotNull(validJob)
        runBlocking { validJob!!.join() }
        assertTrue(
            host.offlineInventorySnapshotStore.loadCachedNotecards(agniScope.accountKey)
                .any { it.assetId == validAssetId.toString() },
        )

        // Live callback with null originScope or mismatched grid originScope must be dropped.
        assertNull(
            host.handleNotecardCached(
                CachedNotecardEvent(UUID.randomUUID(), originScope = null, fromLocalCache = false),
            ),
        )
        assertNull(
            host.handleNotecardCached(
                CachedNotecardEvent(UUID.randomUUID(), originScope = openSimOrigin, fromLocalCache = false),
            ),
        )

        // Disconnect and invalidate persistence scope; live callback must be dropped.
        host.invalidateSessionPersistenceScope()
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        scopeScheduler.runCurrent()
        assertNull(
            host.handleNotecardCached(
                CachedNotecardEvent(UUID.randomUUID(), originScope = agniOrigin, fromLocalCache = false),
            ),
        )
        assertNull(
            host.recordCachedNotecardAsync(
                assetId = UUID.randomUUID(),
                accountScope = agniScope.accountKey,
                persistenceScope = agniScope,
            ),
        )

        // Offline local cache hit when active disk cache grid (Agni) matches target scope (Agni) succeeds.
        setSessionField(host.session, "inventoryOriginScope", null)
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Agni"
        val offlineAgniAssetId = UUID.randomUUID()
        val offlineAgniJob = host.handleNotecardCached(
            CachedNotecardEvent(
                assetId = offlineAgniAssetId,
                originScope = null,
                fromLocalCache = true,
            ),
        )
        assertNotNull("Offline local cache hit must index when disk cache matches target grid", offlineAgniJob)
        runBlocking { offlineAgniJob!!.join() }
        assertTrue(
            host.offlineInventorySnapshotStore.loadCachedNotecards(agniScope.accountKey)
                .any { it.assetId == offlineAgniAssetId.toString() },
        )

        // Offline local cache hit when prefs point to OpenSim while disk cache is still Agni must be dropped.
        host.prefs.gridKey = openSimGrid.key
        host.prefs.rememberedName = "Bob OpenSim"
        val mismatchedOfflineJob = host.handleNotecardCached(
            CachedNotecardEvent(
                assetId = UUID.randomUUID(),
                originScope = null,
                fromLocalCache = true,
            ),
        )
        assertNull(
            "Offline local cache hit must drop when active disk cache grid does not match target account scope",
            mismatchedOfflineJob,
        )
        assertTrue(host.offlineInventorySnapshotStore.loadCachedNotecards(openSimAccountKey).isEmpty())
    }
}
