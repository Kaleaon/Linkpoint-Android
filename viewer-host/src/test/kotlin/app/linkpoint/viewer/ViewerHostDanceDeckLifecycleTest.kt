package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestSignal
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.tools.DanceBarInterval
import app.linkpoint.core.tools.DanceDeckState
import app.linkpoint.core.tools.DanceSyncMessageType
import app.linkpoint.core.tools.DanceSyncRole
import app.linkpoint.core.tools.DanceSyncWireMessage
import app.linkpoint.core.tools.SyncedGroupDanceCoordinator
import app.linkpoint.core.tools.SyncedGroupDanceState
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostDanceDeckLifecycleTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class CapturingUdpSim : AutoCloseable {
        private val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 50
        }
        private val running = AtomicBoolean(true)
        val agentAnimations = CopyOnWriteArrayList<List<Pair<UUID, Boolean>>>()
        val packetSignal = TestSignal()
        val port: Int get() = socket.localPort

        private val readerThread = thread(isDaemon = true, name = "dance-deck-lifecycle-udp-capture") {
            val buf = ByteArray(4096)
            while (running.get()) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }
                val packet = runCatching { PacketCodec.decode(dp.data, dp.length) }.getOrNull() ?: continue
                if (packet.messageId == Msg.AgentAnimation) {
                    val r = WireReader(packet.body)
                    val _ = r.uuid() // AgentID
                    val _ = r.uuid() // SessionID
                    val count = r.u8()
                    val updates = List(count) {
                        val animId = r.uuid()
                        val start = r.u8() != 0
                        animId to start
                    }
                    val _ = agentAnimations.add(updates)
                    packetSignal.signal()
                }
            }
        }

        override fun close() {
            running.set(false)
            socket.close()
            readerThread.join(500)
        }
    }

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.logoutJob?.cancel()
            host.close()
        }
        createdHosts.clear()
        ViewerService.isRunning = false
        ViewerService.stopPending = false
    }

    private fun createHost(
        name: String,
        scopeDispatcher: kotlinx.coroutines.CoroutineDispatcher? = null,
    ): ViewerHost {
        val sp = app.getSharedPreferences(
            "dance_deck_lifecycle_${name}_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        val host = if (scopeDispatcher != null) {
            ViewerHost(app = app, prefs = prefs, scopeDispatcher = scopeDispatcher)
        } else {
            ViewerHost(app = app, prefs = prefs)
        }
        createdHosts += host
        return host
    }

    private fun makeDanceItem(
        name: String = "Grid Dance",
        itemId: UUID = UUID.randomUUID(),
        assetId: UUID = UUID.randomUUID(),
    ): InventoryItem = InventoryItem(
        id = itemId,
        parentId = UUID.randomUUID(),
        name = name,
        assetType = 20,
        invType = 19,
        description = "",
        assetId = assetId,
    )

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun manualTickerJobOf(controller: ViewerHostDanceDeckController): Job? {
        val field = ViewerHostDanceDeckController::class.java.getDeclaredField("manualTickerJob")
        field.isAccessible = true
        return field.get(controller) as Job?
    }

    private fun lastProcessedChatEntryIdOf(controller: ViewerHostDanceDeckController): Long {
        val field = ViewerHostDanceDeckController::class.java.getDeclaredField("lastProcessedChatEntryId")
        field.isAccessible = true
        return field.getLong(controller)
    }

    private suspend fun attachConnectedCircuit(
        host: ViewerHost,
        sim: CapturingUdpSim,
        circuitScope: CoroutineScope,
        regionHandle: Long = 0x1000_0000_0000_0001L,
        agentId: UUID = UUID.randomUUID(),
        sessionId: UUID = UUID.randomUUID(),
    ): Circuit {
        val circuit = Circuit(
            scope = circuitScope,
            remote = InetSocketAddress("127.0.0.1", sim.port),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()
        host.session.javaClass.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
            set(host.session, agentId)
        }
        host.session.javaClass.getDeclaredField("sessionIdBacking").apply {
            isAccessible = true
            set(host.session, sessionId)
        }
        host.session.javaClass.getDeclaredField("circuit").apply {
            isAccessible = true
            set(host.session, circuit)
        }
        setSessionFlow(host.session, "_region", RegionInfo(name = "DanceSim", access = 13, handle = regionHandle))
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        withTimeout(10_000L) {
            val _ = host.bugReporter.breadcrumbRevision.first {
                host.bugReporter.recentBreadcrumbs().lastOrNull { crumb ->
                    crumb.category == "session"
                }?.message == "Connection state -> CONNECTED"
            }
        }
        return circuit
    }

    private suspend fun awaitCondition(
        host: ViewerHost,
        sim: CapturingUdpSim? = null,
        what: () -> String,
        timeoutMs: Long = 10_000L,
        predicate: () -> Boolean,
    ) {
        val flows = buildList {
            add(host.danceDeckState)
            add(host.syncedGroupDanceState)
            add(host.session.state)
            add(host.session.chat)
            if (sim != null) {
                add(sim.packetSignal.version)
            }
        }
        try {
            withTimeout(timeoutMs) {
                merge(*flows.toTypedArray()).first { predicate() }
            }
        } catch (_: TimeoutCancellationException) {
            assertTrue("Timed out after ${timeoutMs}ms waiting for ${what()}", predicate())
        }
    }

    @Test
    fun controllerReset_clearsDeckSyncTickerAndChatSyncCursor() {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val host = createHost("controller_reset_unit", scopeDispatcher = dispatcher)
        val controller = host.danceDeckController
        scheduler.runCurrent()

        val dance1 = makeDanceItem("Club Groove")
        val dance2 = makeDanceItem("Neon Bounce")
        controller.addDance(dance1)
        controller.addDance(dance2)
        controller.setBarInterval(DanceBarInterval.BEATS_16)
        controller.togglePlayback()
        controller.startSyncedGroupDance()

        // Establish a manual tap tempo so manualTickerJob is active.
        var tapNow = 10_000L
        val _ = controller.parcelBeatHub.recordTapTempo(tapNow)
        tapNow += 500L
        val _ = controller.parcelBeatHub.recordTapTempo(tapNow)
        controller.recordTapTempo()
        scheduler.runCurrent()
        val tickerBeforeReset = manualTickerJobOf(controller)
        assertNotNull("Expected active manual ticker job before reset", tickerBeforeReset)
        assertTrue(tickerBeforeReset!!.isActive)

        // Advance the chat sync cursor via an incoming live chat entry.
        val hostPeerId = UUID.randomUUID()
        val invitePayload = SyncedGroupDanceCoordinator.encodeWireMessage(
            DanceSyncWireMessage(
                type = DanceSyncMessageType.INVITE,
                sessionId = "sess-before",
                parcelId = "",
                bpm = 124f,
                intervalBeats = 8,
                barEpochMs = 1_000L,
                danceIndex = 0,
                danceAssetId = dance1.assetId,
                danceName = dance1.name,
            ),
        )
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 50L,
                    kind = ChatKind.IM,
                    fromId = hostPeerId,
                    fromName = "Host Peer",
                    text = invitePayload,
                    outgoing = false,
                    timestampMs = 1_000L,
                ),
            ),
        )
        scheduler.runCurrent()
        assertEquals(50L, lastProcessedChatEntryIdOf(controller))

        // Reset the controller.
        controller.reset()
        scheduler.runCurrent()

        assertEquals(DanceDeckState(), controller.danceDeckState.value)
        assertEquals(SyncedGroupDanceState(), controller.syncedGroupDanceState.value)
        assertNull(manualTickerJobOf(controller))
        assertTrue("manualTickerJob must be cancelled on reset", tickerBeforeReset.isCancelled)
        assertEquals(0L, lastProcessedChatEntryIdOf(controller))

        // A new session starting with chat entry id=1 must be processed after cursor reset.
        val newHostId = UUID.randomUUID()
        val newInvitePayload = SyncedGroupDanceCoordinator.encodeWireMessage(
            DanceSyncWireMessage(
                type = DanceSyncMessageType.INVITE,
                sessionId = "sess-after",
                parcelId = "",
                bpm = 128f,
                intervalBeats = 8,
                barEpochMs = 2_000L,
                danceIndex = 0,
                danceAssetId = null,
                danceName = "Fresh Dance",
            ),
        )
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.IM,
                    fromId = newHostId,
                    fromName = "New Grid Host",
                    text = newInvitePayload,
                    outgoing = false,
                    timestampMs = 2_000L,
                ),
            ),
        )
        scheduler.runCurrent()
        assertEquals(1L, lastProcessedChatEntryIdOf(controller))
        assertEquals("sess-after", controller.syncedGroupDanceState.value.pendingInvite?.sessionId)
    }

    @Test
    fun clearAccountScopedState_clearsDanceDeckQueueAndSyncState() {
        val host = createHost("clear_account_scoped")
        host.danceDeck.addDance(makeDanceItem("Grid A Waltz"))
        host.danceDeck.togglePlayback()
        host.danceDeck.startSyncedGroupDance()

        assertEquals(1, host.danceDeckState.value.queue.size)
        assertEquals(DanceSyncRole.HOST, host.syncedGroupDanceState.value.role)

        host.clearAccountScopedState()

        assertTrue(host.danceDeckState.value.queue.isEmpty())
        assertEquals(-1, host.danceDeckState.value.activeIndex)
        assertFalse(host.danceDeckState.value.isPlaying)
        assertEquals(DanceSyncRole.IDLE, host.syncedGroupDanceState.value.role)
    }

    @Test
    fun logout_clearsDanceDeckQueueAndSyncState() {
        val host = createHost("logout_clears_dance_deck")
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        host.activeSessionGridKey = Grid.AGNI.key
        host.activeSessionResidentName = "Alice Resident"
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)

        host.danceDeck.addDance(makeDanceItem("Logout Dance"))
        host.danceDeck.togglePlayback()
        host.danceDeck.startSyncedGroupDance()
        assertEquals(1, host.danceDeckState.value.queue.size)

        host.logout()

        assertTrue(host.danceDeckState.value.queue.isEmpty())
        assertEquals(-1, host.danceDeckState.value.activeIndex)
        assertFalse(host.danceDeckState.value.isPlaying)
        assertEquals(DanceSyncRole.IDLE, host.syncedGroupDanceState.value.role)
    }

    @Test
    fun sessionChangedTeardown_clearsDanceDeckQueue() {
        val host = createHost("session_changed_teardown")
        host.danceDeck.addDance(makeDanceItem("Old Account Dance"))
        host.danceDeck.togglePlayback()
        assertEquals(1, host.danceDeckState.value.queue.size)

        // Mirrors ViewerHostLoginLifecycleExtensions.kt sessionChanged branch.
        host.clearSessionTransientStateImpl(userInitiated = false, clearTransientUserStores = true)

        assertTrue(host.danceDeckState.value.queue.isEmpty())
        assertEquals(-1, host.danceDeckState.value.activeIndex)
        assertFalse(host.danceDeckState.value.isPlaying)
    }

    @Test
    fun enterWorld_clearsDanceDeckQueue() {
        val host = createHost("enter_world_clears_dance_deck")
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Linden Dancer"
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)

        host.danceDeck.addDance(makeDanceItem("Agni Club Dance"))
        host.danceDeck.togglePlayback()
        assertEquals(1, host.danceDeckState.value.queue.size)

        host.enterWorld(Grid.MY_WORLD, "World Dancer")

        assertTrue(host.danceDeckState.value.queue.isEmpty())
        assertEquals(-1, host.danceDeckState.value.activeIndex)
        assertFalse(host.danceDeckState.value.isPlaying)
    }

    @Test
    fun removeSavedAccount_clearsDanceDeckOnlyWhenRemovingActiveAccount() {
        val host = createHost("remove_saved_account")
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Active Dancer"
        val activeProfile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Active Dancer",
        )
        val otherProfile = SavedAccountProfile(
            gridKey = Grid.ADITI.key,
            gridLabel = Grid.ADITI.label,
            residentName = "Other Dancer",
        )

        host.danceDeck.addDance(makeDanceItem("Active Account Dance"))
        assertEquals(1, host.danceDeckState.value.queue.size)

        // Removing an unrelated account must not erase the active account's Dance Deck.
        host.removeSavedAccount(otherProfile)
        assertEquals(1, host.danceDeckState.value.queue.size)

        // Removing the currently active account must clear the Dance Deck.
        host.removeSavedAccount(activeProfile)
        assertTrue(host.danceDeckState.value.queue.isEmpty())
        assertEquals(-1, host.danceDeckState.value.activeIndex)
    }

    @Test
    fun transientDisconnectAndSameSessionReconnect_stopsPlaybackWithoutClearingQueue() = runBlocking {
        val host = createHost("transient_disconnect_preserves_queue")
        val circuitScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dance1 = makeDanceItem("Same Session Dance 1")
        val dance2 = makeDanceItem("Same Session Dance 2")

        CapturingUdpSim().use { sim ->
            val circuit = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0x1111_0000L)
            try {
                host.danceDeck.addDance(dance1)
                host.danceDeck.addDance(dance2)
                host.danceDeck.togglePlayback()
                assertTrue(host.danceDeckState.value.isPlaying)
                assertEquals(dance1.assetId, host.danceDeckState.value.activePlayingAssetId)
                awaitCondition(host, sim, { "initial dance start packet" }) {
                    sim.agentAnimations.any { it == listOf(dance1.assetId!! to true) }
                }

                // Transient drop to RECONNECTING stops playback via deck.stop() while retaining queue.
                setSessionFlow(host.session, "_state", ConnectionState.RECONNECTING)
                awaitCondition(host, sim, { "RECONNECTING stops dance playback" }) {
                    !host.danceDeckState.value.isPlaying &&
                        host.danceDeckState.value.activePlayingAssetId == null
                }
                assertEquals(2, host.danceDeckState.value.queue.size)
                assertEquals(0, host.danceDeckState.value.activeIndex)

                // Reconnecting to the same session preserves the queue so user can resume.
                setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
                awaitCondition(host, sim, { "reconnected state observed" }) {
                    host.session.state.value == ConnectionState.CONNECTED
                }
                assertEquals(2, host.danceDeckState.value.queue.size)
                assertEquals(listOf(dance1.assetId, dance2.assetId), host.danceDeckState.value.queue.map { it.assetId })
            } finally {
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @Test
    fun gridSwitch_clearsQueueAndEmitsZeroPreviousGridAgentAnimationsOnNewGrid() = runBlocking {
        val host = createHost("grid_switch_no_stale_animations")
        val circuitScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val gridADanceAssetId = UUID.randomUUID()
        val gridADance = makeDanceItem(name = "Grid A Salsa", assetId = gridADanceAssetId)

        CapturingUdpSim().use { simA ->
            val circuitA = attachConnectedCircuit(host, simA, circuitScope, regionHandle = 0x2222_0000L)
            try {
                host.danceDeck.addDance(gridADance)
                host.danceDeck.togglePlayback()
                awaitCondition(host, simA, { "Grid A dance start packet" }) {
                    simA.agentAnimations.any { it == listOf(gridADanceAssetId to true) }
                }

                // Disconnect from Grid A and switch active grid cache to Grid B (ADITI).
                setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
                awaitCondition(host, simA, { "Grid A disconnect clears dance deck" }) {
                    host.danceDeckState.value.queue.isEmpty()
                }
                host.selectActiveGrid(Grid.ADITI.key)
                withTimeout(10_000L) {
                    host.awaitGridCacheIdle()
                }
                assertTrue(host.danceDeckState.value.queue.isEmpty())
                assertEquals(-1, host.danceDeckState.value.activeIndex)
            } finally {
                circuitA.close()
            }
        }

        // Connect to Grid B and attempt to start playback or play the old UUID directly.
        CapturingUdpSim().use { simB ->
            val circuitB = attachConnectedCircuit(host, simB, circuitScope, regionHandle = 0x3333_0000L)
            try {
                host.danceDeck.togglePlayback()
                host.danceDeck.playDanceNow(gridADanceAssetId)

                // Queue and play a Grid B dance to fence the UDP pipeline and prove Grid B circuit works.
                val gridBDanceAssetId = UUID.randomUUID()
                host.danceDeck.addDance(makeDanceItem(name = "Grid B Tango", assetId = gridBDanceAssetId))
                host.danceDeck.playDanceNow(gridBDanceAssetId)
                awaitCondition(host, simB, { "Grid B dance start packet" }) {
                    simB.agentAnimations.any { it == listOf(gridBDanceAssetId to true) }
                }

                val leakedGridAUpdates = simB.agentAnimations.flatten().filter { it.first == gridADanceAssetId }
                assertTrue(
                    "Starting playback on Grid B must transmit zero AgentAnimation updates for Grid A UUIDs, got $leakedGridAUpdates",
                    leakedGridAUpdates.isEmpty(),
                )
            } finally {
                circuitB.close()
                circuitScope.cancel()
            }
        }
    }
}
