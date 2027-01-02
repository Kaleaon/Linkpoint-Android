package app.linkpoint.core

import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthProbeCache
import app.linkpoint.core.login.GridHealthProbeResult
import app.linkpoint.core.login.GridHealthStatus
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.login.GridLiveStatusKind
import app.linkpoint.core.model.HypergridPassportReducer
import app.linkpoint.core.model.HypergridPassportSnapshot
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class GridHealthAndHypergridPassportTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeHttp(
        private val onGet: suspend (url: String) -> HttpResponse,
    ) : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = onGet(url)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(405, ByteArray(0))
    }

    @Test
    fun probeBatchBoundsConcurrencyAndIsolatesTimeouts() = runBlocking {
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val grids = (1..8).map { idx ->
            Grid(
                key = "osgrid_$idx",
                label = "OpenSim Grid $idx",
                loginUrl = "https://grid$idx.example.org:8002/",
                gridInfoUrl = "https://grid$idx.example.org:8002/get_grid_info",
            )
        } + Grid(
            key = "offline_world",
            label = "Offline World",
            loginUrl = "",
            kind = DestinationKind.LINKPOINT_WORLD,
        )

        val fakeHttp = FakeHttp { url ->
            val current = inFlight.incrementAndGet()
            peakInFlight.accumulateAndGet(current, ::maxOf)
            try {
                if (url.contains("grid3.example.org")) {
                    delay(1_000L)
                } else {
                    delay(30L)
                }
                HttpResponse(
                    status = 200,
                    body = "<gridinfo><gridname>OpenSim</gridname></gridinfo>".toByteArray(),
                )
            } finally {
                val _ = inFlight.decrementAndGet()
            }
        }

        val results = GridInfoClient.probeBatch(
            grids = grids,
            httpForGrid = { fakeHttp },
            maxConcurrency = 4,
            timeoutMs = 150,
            clockMs = { 10_000L },
        )

        assertTrue("Peak concurrency must be <= 4, was ${peakInFlight.get()}", peakInFlight.get() <= 4)
        assertEquals(8, results.size)
        assertFalse("Offline worlds must be skipped", results.containsKey("offline_world"))
        assertEquals(GridHealthStatus.UNREACHABLE, results["osgrid_3"]?.status)
        assertTrue(results["osgrid_3"]?.info?.error?.contains("timed out") == true)
        for (idx in listOf(1, 2, 4, 5, 6, 7, 8)) {
            assertEquals(
                "Sibling grid osgrid_$idx should still succeed despite timeout on osgrid_3",
                GridHealthStatus.ONLINE,
                results["osgrid_$idx"]?.status,
            )
        }
    }

    @Test
    fun probeCacheRespectsTtlAndInvalidatesOnConfigChange() {
        val cache = GridHealthProbeCache(ttlMs = 60_000L)
        val grid = Grid(
            key = "custom_os",
            label = "Custom OpenSim",
            loginUrl = "https://os.example.org:8002/",
            gridInfoUrl = "https://os.example.org:8002/get_grid_info",
        )
        val probe = GridHealthProbeResult(
            gridKey = grid.key,
            gridLabel = grid.label,
            status = GridHealthStatus.ONLINE,
            latencyMs = 42L,
            info = GridLiveInfo(gridName = grid.label, latencyMs = 42L),
            probedAtMs = 1_000L,
        )
        cache.put(grid, probe)

        assertEquals(probe, cache.getFresh(grid, nowMs = 1_000L))

        // Still fresh at 59.9s
        assertEquals(probe, cache.getFresh(grid, nowMs = 60_999L))

        // Config change invalidates immediately
        val updatedGrid = grid.copy(allowCleartextCaps = true)
        assertNull(cache.getFresh(updatedGrid, nowMs = 2_000L))

        // Expired at 60s
        assertNull(cache.getFresh(grid, nowMs = 61_000L))
    }

    @Test
    fun secondLifeGridsNeverRelaxCleartextPolicyWhileOpenSimOptInIsRespected() = runBlocking {
        val agniCleartext = Grid.AGNI.copy(
            allowCleartextCaps = true,
            statusApiUrl = "http://status.secondlifegrid.net/api/v2/summary.json",
        )
        val aditiCleartext = Grid.ADITI.copy(allowCleartextCaps = true)
        val openSimCleartext = Grid(
            key = "custom_http_os",
            label = "HTTP OpenSim",
            loginUrl = "http://grid.example.org:8002/",
            gridInfoUrl = "http://grid.example.org:8002/get_grid_info",
            allowCleartextCaps = true,
        )
        val openSimDefault = openSimCleartext.copy(allowCleartextCaps = false)

        assertTrue(GridInfoClient.isSecondLifeGrid(agniCleartext))
        assertTrue(GridInfoClient.isSecondLifeGrid(aditiCleartext))
        assertFalse(GridInfoClient.effectiveAllowCleartext(agniCleartext))
        assertFalse(GridInfoClient.effectiveAllowCleartext(aditiCleartext))
        assertTrue(GridInfoClient.effectiveAllowCleartext(openSimCleartext))
        assertFalse(GridInfoClient.effectiveAllowCleartext(openSimDefault))

        var requestCount = 0
        val fakeHttp = FakeHttp {
            requestCount += 1
            HttpResponse(200, "<gridinfo><gridname>HTTP OpenSim</gridname></gridinfo>".toByteArray())
        }

        // Probing AGNI with a cleartext status URL must reject it without invoking HTTP.
        val agniResult = GridInfoClient.probeGrid(fakeHttp, agniCleartext, clockMs = { 5_000L })
        assertEquals(GridHealthStatus.UNREACHABLE, agniResult.status)
        assertNotNull(agniResult.info.error)
        assertEquals(0, requestCount)

        // Probing OpenSim without opt-in must reject cleartext too.
        val openSimRejected = GridInfoClient.probeGrid(fakeHttp, openSimDefault, clockMs = { 5_000L })
        assertEquals(GridHealthStatus.UNREACHABLE, openSimRejected.status)
        assertEquals(0, requestCount)

        // Probing OpenSim with opt-in allows the cleartext grid_info probe.
        val openSimAllowed = GridInfoClient.probeGrid(fakeHttp, openSimCleartext, clockMs = { 5_000L })
        assertEquals(GridHealthStatus.ONLINE, openSimAllowed.status)
        assertEquals(1, requestCount)
    }

    @Test
    fun classifyHealthMapsStatusIndicatorsAccurately() {
        assertEquals(
            GridHealthStatus.ONLINE,
            GridInfoClient.classifyHealth(GridLiveInfo(gridName = "SL", statusIndicator = "none")),
        )
        assertEquals(
            GridHealthStatus.DEGRADED,
            GridInfoClient.classifyHealth(GridLiveInfo(gridName = "SL", statusIndicator = "minor")),
        )
        assertEquals(
            GridHealthStatus.DEGRADED,
            GridInfoClient.classifyHealth(GridLiveInfo(gridName = "SL", statusIndicator = "critical")),
        )
        assertEquals(
            GridHealthStatus.LOCAL,
            GridInfoClient.classifyHealth(GridLiveInfo(gridName = "Local", statusKind = GridLiveStatusKind.CUSTOM_LOCAL)),
        )
        assertEquals(
            GridHealthStatus.UNREACHABLE,
            GridInfoClient.classifyHealth(GridLiveInfo(gridName = "OSGrid", error = "timeout")),
        )
    }

    @Test
    fun passportReducerRecordsVisitsOrdersPinnedAndEvictsLruUnpinnedAtCap() {
        var snapshot = HypergridPassportSnapshot()

        // Pin 3 entries first
        for (i in 1..3) {
            snapshot = HypergridPassportReducer.recordArrival(
                snapshot = snapshot,
                gridHost = "pinned$i.example.org:8002",
                regionName = "Plaza $i",
                x = 128,
                y = 128,
                z = 25,
                nowMs = i.toLong() * 100L,
            )
            val id = HypergridPassportReducer.canonicalEntryId("pinned$i.example.org:8002", "Plaza $i")
            snapshot = HypergridPassportReducer.togglePin(snapshot, id)
        }

        // Add 205 unpinned entries -> total exceeds 200 cap
        for (i in 1..205) {
            snapshot = HypergridPassportReducer.recordArrival(
                snapshot = snapshot,
                gridHost = "grid$i.example.org:8002",
                regionName = "Hub $i",
                x = 100,
                y = 110,
                z = 30,
                nowMs = 1_000L + i.toLong() * 10L,
            )
        }

        assertEquals(HypergridPassportReducer.MAX_ENTRIES, snapshot.entries.size)
        // All 3 pinned entries must survive eviction and appear first.
        for (i in 1..3) {
            val id = HypergridPassportReducer.canonicalEntryId("pinned$i.example.org:8002", "Plaza $i")
            assertTrue("Pinned entry $id must survive eviction", snapshot.entries.any { it.id == id && it.pinned })
        }
        assertTrue(snapshot.entries.take(3).all { it.pinned })

        // Oldest unpinned entries (1..8) must have been evicted; newest (205) must remain.
        assertFalse(snapshot.entries.any { it.regionName == "Hub 1" })
        assertTrue(snapshot.entries.any { it.regionName == "Hub 205" })

        // Repeat arrival increments visitCount and updates coordinates.
        val beforeVisits = snapshot.entries.first { it.regionName == "Hub 205" }.visitCount
        snapshot = HypergridPassportReducer.recordArrival(
            snapshot = snapshot,
            gridHost = "grid205.example.org:8002",
            regionName = "Hub 205",
            x = 200,
            y = 210,
            z = 45,
            nowMs = 99_999L,
        )
        val updated = snapshot.entries.first { it.regionName == "Hub 205" }
        assertEquals(beforeVisits + 1, updated.visitCount)
        assertEquals(200, updated.x)
        assertEquals(210, updated.y)
        assertEquals(45, updated.z)
        assertEquals("hop://grid205.example.org:8002/Hub%20205/200/210/45", updated.toHopUri())
        val slurlDest = updated.toSlurlDestination()
        assertEquals("grid205.example.org:8002", slurlDest.gridHost)
        assertEquals("Hub 205", slurlDest.region)
        assertEquals(200, slurlDest.x)

        // Remove and restore preserves pin state, visit count, and concurrent arrivals
        val pinnedRemoved = snapshot.entries.first { it.regionName == "Plaza 1" }
        assertTrue(pinnedRemoved.pinned)
        snapshot = HypergridPassportReducer.removeEntry(snapshot, pinnedRemoved.id)
        assertFalse(snapshot.entries.any { it.id == pinnedRemoved.id })

        snapshot = HypergridPassportReducer.recordArrival(
            snapshot = snapshot,
            gridHost = "concurrent.example.org:8002",
            regionName = "Concurrent Plaza",
            x = 64,
            y = 64,
            z = 22,
            nowMs = 100_500L,
        )
        snapshot = HypergridPassportReducer.restoreEntry(snapshot, pinnedRemoved)
        val restoredEntry = snapshot.entries.firstOrNull { it.id == pinnedRemoved.id }
        assertEquals(pinnedRemoved, restoredEntry)
        assertTrue(snapshot.entries.any { it.regionName == "Concurrent Plaza" })

        // Remove and clearAll
        snapshot = HypergridPassportReducer.removeEntry(snapshot, updated.id)
        assertFalse(snapshot.entries.any { it.id == updated.id })
        snapshot = HypergridPassportReducer.clearAll()
        assertTrue(snapshot.entries.isEmpty())
    }

    @Test
    fun isSecondLifeGridDetectsTrustedLindenLabHostsAndIgnoresMalformedOrSpoofedUrls() {
        val lindenHosts = listOf(
            "https://login.agni.lindenlab.com/cgi-bin/login.cgi",
            "https://login.aditi.lindenlab.com/cgi-bin/login.cgi",
            "https://simhost-123.agni.secondlife.io:12043/cap/abc",
            "https://secondlife.com/login",
            "https://status.secondlifegrid.net/api/v2/summary.json",
            "http://login.agni.lindenlab.com/cgi-bin/login.cgi",
            "login.agni.lindenlab.com/cgi-bin/login.cgi",
        )
        for ((idx, url) in lindenHosts.withIndex()) {
            val customSl = Grid(
                key = "custom-sl-$idx",
                label = "Custom SL $idx",
                loginUrl = url,
                allowCleartextCaps = true,
                allowInsecureTls = true,
            )
            assertTrue("Expected Linden Lab host to be classified as Second Life: $url", GridInfoClient.isSecondLifeGrid(customSl))
            assertFalse("Expected cleartext to be forced off for Linden Lab host: $url", GridInfoClient.effectiveAllowCleartext(customSl))
        }

        val nonLindenUrls = listOf(
            "",
            "   ",
            "not a valid uri :::://bad",
            "mailto:resident@secondlife.com",
            "https://evilsecondlife.io/login",
            "https://simhost.agni.secondlife.io.evil.example/login",
            "http://grid.opensim.example:8002/",
        )
        for ((idx, url) in nonLindenUrls.withIndex()) {
            val grid = Grid(
                key = "custom-other-$idx",
                label = "Other $idx",
                loginUrl = url,
                allowCleartextCaps = true,
            )
            assertFalse("Expected non-Linden/malformed URL not to match Second Life: '$url'", GridInfoClient.isSecondLifeGrid(grid))
            assertTrue("Expected OpenSim/non-Linden opt-in to remain respected: '$url'", GridInfoClient.effectiveAllowCleartext(grid))
        }
    }
}
