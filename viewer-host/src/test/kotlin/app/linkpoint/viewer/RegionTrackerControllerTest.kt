package app.linkpoint.viewer

import app.linkpoint.core.RegionTrackerLookupResult
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.data.RegionTrackerStore
import app.linkpoint.viewer.ui.RegionTrackerSortMode
import app.linkpoint.viewer.ui.RegionTrackerStatus
import app.linkpoint.viewer.ui.TrackRegionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class RegionTrackerControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun serializedRefreshUpdatesOnlineOfflineAndPreservesStateOnYield() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = RegionTrackerStore(tempFolder.newFolder("ctrl_refresh"))
        val connected = AtomicBoolean(true)
        val queriedOrder = ArrayList<String>()
        var mode = "first"

        val controller = RegionTrackerController(
            store = store,
            isConnectedProvider = { connected.get() },
            queryRegionByNameIfIdle = { regionName ->
                queriedOrder += regionName
                when (mode) {
                    "first" -> when (regionName) {
                        "Caledon Oxbridge" -> RegionTrackerLookupResult.Found(
                            MapBlockInfo(1005, 1006, "Caledon Oxbridge", access = 13, regionFlags = 0L, waterHeight = 20, agents = 38, mapImageId = Messages.NULL_UUID),
                        )

                        "Ahern" -> RegionTrackerLookupResult.Found(
                            MapBlockInfo(1000, 1000, "Ahern", access = 254, regionFlags = 0L, waterHeight = 20, agents = 0, mapImageId = Messages.NULL_UUID),
                        )

                        else -> RegionTrackerLookupResult.NotFound
                    }

                    "yield" -> RegionTrackerLookupResult.Yielded

                    else -> RegionTrackerLookupResult.NotFound
                }
            },
            clock = { 10_000L },
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            interRequestDelayMs = 0L,
            yieldRetryDelayMs = 0L,
        )

        controller.bindAccount("agni_${"0123456789abcdef".repeat(4)}")
        assertEquals(TrackRegionResult.ADDED, controller.trackRegion("Caledon Oxbridge", "Friday Jazz Club"))
        assertEquals(TrackRegionResult.ADDED, controller.trackRegion("Ahern", "Building Sandbox"))
        runCurrent()

        controller.refreshAllSerialized()
        val firstState = controller.state.value
        assertEquals(listOf("Caledon Oxbridge", "Ahern"), firstState.items.map { it.entry.regionName })
        assertEquals(RegionTrackerStatus.ONLINE, firstState.items[0].live.status)
        assertEquals(RegionRatingKind.GENERAL, firstState.items[0].live.rating)
        assertEquals(38, firstState.items[0].live.agents)
        assertEquals(RegionTrackerStatus.OFFLINE, firstState.items[1].live.status)
        assertEquals(0, firstState.items[1].live.agents)
        assertNotNull(firstState.lastRefreshedAtMs)

        // Yielding during busy World Map search must preserve prior Online status (no false Offline).
        mode = "yield"
        controller.refreshAllSerialized()
        assertEquals(RegionTrackerStatus.ONLINE, controller.state.value.items[0].live.status)
        assertEquals(38, controller.state.value.items[0].live.agents)

        // A real NotFound clears stale Online status to Offline.
        mode = "missing"
        controller.refreshAllSerialized()
        assertEquals(RegionTrackerStatus.OFFLINE, controller.state.value.items[0].live.status)
        assertEquals(0, controller.state.value.items[0].live.agents)
    }

    @Test
    fun foregroundPollingRunsEvery60SecondsOnlyWhileVisibleAndConnected() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = RegionTrackerStore(tempFolder.newFolder("ctrl_poll"))
        val connected = AtomicBoolean(true)
        val queryCount = AtomicInteger(0)

        val controller = RegionTrackerController(
            store = store,
            isConnectedProvider = { connected.get() },
            queryRegionByNameIfIdle = { regionName ->
                queryCount.incrementAndGet()
                RegionTrackerLookupResult.Found(
                    MapBlockInfo(1001, 1002, regionName, access = 21, regionFlags = 0L, waterHeight = 20, agents = 12, mapImageId = Messages.NULL_UUID),
                )
            },
            clock = { testScheduler.currentTime },
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            pollIntervalMs = 60_000L,
            interRequestDelayMs = 0L,
            yieldRetryDelayMs = 0L,
        )

        controller.bindAccount("agni_${"0123456789abcdef".repeat(4)}")
        val _ = controller.trackRegion("Bellisseria Fairgrounds", "Weekend Shopping")
        runCurrent()

        // Not visible yet -> zero queries.
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(0, queryCount.get())

        // Visible + connected -> immediate poll + one after 60s.
        controller.onTrackerVisibilityChanged(visible = true, isConnected = true)
        runCurrent()
        assertEquals(1, queryCount.get())

        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(2, queryCount.get())

        // Leaving the tab immediately pauses polling.
        controller.onTrackerVisibilityChanged(visible = false, isConnected = true)
        advanceTimeBy(180_000L)
        runCurrent()
        assertEquals(2, queryCount.get())

        // Disconnecting also stops polling.
        connected.set(false)
        controller.onTrackerVisibilityChanged(visible = true, isConnected = false)
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(2, queryCount.get())
    }

    @Test
    fun sortModeAndLabelEditsPersistAcrossAccountRebind() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = tempFolder.newFolder("ctrl_persist")
        val store = RegionTrackerStore(dir)
        val scopeKey = "agni_${"aaaaaaaaaaaaaaaa".repeat(4)}"

        val controller1 = RegionTrackerController(
            store = store,
            isConnectedProvider = { false },
            queryRegionByNameIfIdle = { RegionTrackerLookupResult.Yielded },
            scope = backgroundScope,
            ioDispatcher = dispatcher,
        )
        controller1.bindAccount(scopeKey)
        val _ = controller1.trackRegion("London City", "Gallery")
        controller1.updateLabel("London City", "Art Gallery")
        controller1.setSortMode(RegionTrackerSortMode.REGION_NAME)
        runCurrent()

        val controller2 = RegionTrackerController(
            store = RegionTrackerStore(dir),
            isConnectedProvider = { false },
            queryRegionByNameIfIdle = { RegionTrackerLookupResult.Yielded },
            scope = backgroundScope,
            ioDispatcher = dispatcher,
        )
        controller2.bindAccount(scopeKey)
        controller2.ensureHydrated()
        runCurrent()

        assertEquals(RegionTrackerSortMode.REGION_NAME, controller2.state.value.sortMode)
        assertEquals(1, controller2.state.value.items.size)
        assertEquals("Art Gallery", controller2.state.value.items[0].entry.customLabel)
    }
}
