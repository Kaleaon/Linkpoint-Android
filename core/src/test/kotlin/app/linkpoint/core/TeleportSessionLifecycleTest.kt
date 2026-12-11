package app.linkpoint.core

import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.*
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class TeleportSessionLifecycleTest {

    private class DummyHttp : Http {
        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
            return HttpResponse(200, ByteArray(0))
        }
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
            return HttpResponse(200, ByteArray(0))
        }
    }

    @Test
    fun manualTeleportLifecycleTransitionsThroughAllPhases() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ViewerSession(DummyHttp(), scope)

        assertNull(session.teleportSession.value)

        // 1. Initiating
        session.startTeleportSession("Ahern")
        var current = session.teleportSession.value
        assertNotNull(current)
        assertEquals("Ahern", current?.destination)
        assertEquals(TeleportPhase.INITIATING, current?.phase)
        assertEquals(15, current?.stepPercent)
        assertTrue(current?.statusText?.contains("Ahern") == true)

        // 2. Contacting (TeleportStart)
        session.updateTeleportProgress(TeleportPhase.CONTACTING, 40, "Contacting destination region...")
        current = session.teleportSession.value
        assertEquals(TeleportPhase.CONTACTING, current?.phase)
        assertEquals(40, current?.stepPercent)

        // 3. Preparing (TeleportProgress)
        session.updateTeleportProgress(TeleportPhase.PREPARING, 65, "Preparing avatar transfer...")
        current = session.teleportSession.value
        assertEquals(TeleportPhase.PREPARING, current?.phase)
        assertEquals(65, current?.stepPercent)

        // 4. Arriving (TeleportFinish)
        session.updateTeleportProgress(TeleportPhase.ARRIVING, 90, "Arriving at destination...")
        current = session.teleportSession.value
        assertEquals(TeleportPhase.ARRIVING, current?.phase)
        assertEquals(90, current?.stepPercent)

        // 5. Completed
        session.completeTeleportSession("Ahern")
        current = session.teleportSession.value
        assertEquals(TeleportPhase.COMPLETED, current?.phase)
        assertEquals(100, current?.stepPercent)
        assertEquals("Arrived at destination", current?.statusText)

        scope.cancel()
    }

    @Test
    fun teleportFailureTransitionsToFailedStateWithError() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ViewerSession(DummyHttp(), scope)

        session.startTeleportSession("Full Region")
        session.failTeleportSession("Target region is full")

        val current = session.teleportSession.value
        assertNotNull(current)
        assertEquals(TeleportPhase.FAILED, current?.phase)
        assertEquals("Target region is full", current?.error)
        assertTrue(current?.statusText?.contains("Target region is full") == true)

        // Cancel resets session
        session.cancelTeleportSession()
        assertNull(session.teleportSession.value)

        scope.cancel()
    }

    /**
     * Session 236: retrying while disconnected fails synchronously and deterministically.
     * Before the fix, retryTeleport() launched an async teleport() that threw at
     * requireConnected() before doing any work, and the async catch failed the freshly-started
     * INITIATING session before the caller could observe it — a flake (once in the session
     * 203 full run under ~94% CPU contention). Now no coroutine is launched, so the state
     * right after the call — and after a delay, proving no async work can flip it later —
     * is deterministically FAILED with the requireConnected() reason. The connected restart
     * path (INITIATING set, async work launched) is covered by the socket suite
     * (RegionSwitchTest, excluded in this sandbox).
     */
    @Test
    fun retryTeleportOnDisconnectedSessionFailsSynchronously() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ViewerSession(DummyHttp(), scope)

        session.startTeleportSession("Retry Target")
        session.failTeleportSession("Connection lost")
        assertEquals(TeleportPhase.FAILED, session.teleportSession.value?.phase)

        session.retryTeleport()
        val retried = session.teleportSession.value
        assertNotNull(retried)
        assertEquals("Retry Target", retried?.destination)
        assertEquals(TeleportPhase.FAILED, retried?.phase)
        assertEquals("Not connected to Second Life", retried?.error)

        // No async work was launched: the state must not move after the call returns.
        delay(300)
        val later = session.teleportSession.value
        assertEquals(TeleportPhase.FAILED, later?.phase)
        assertEquals("Not connected to Second Life", later?.error)

        scope.cancel()
    }

    /**
     * Session 236: a stale attempt's failure must not clobber a newer attempt's session.
     * Retrying while an earlier lookup is still in flight used to let the old attempt's
     * catch fail the new session; the attempt epoch makes that a no-op, while the current
     * attempt's failure still lands.
     */
    @Test
    fun staleAttemptFailureDoesNotClobberNewerSession() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ViewerSession(DummyHttp(), scope)

        val first = session.startTeleportSession("First Target")
        val second = session.startTeleportSession("Second Target")
        assertTrue(second.attemptId > first.attemptId)

        session.failTeleportSession("stale lookup failed", attemptId = first.attemptId)
        val kept = session.teleportSession.value
        assertNotNull(kept)
        assertEquals("Second Target", kept?.destination)
        assertEquals(TeleportPhase.INITIATING, kept?.phase)
        assertNull(kept?.error)

        session.failTeleportSession("current lookup failed", attemptId = second.attemptId)
        val failed = session.teleportSession.value
        assertEquals("Second Target", failed?.destination)
        assertEquals(TeleportPhase.FAILED, failed?.phase)
        assertEquals("current lookup failed", failed?.error)

        scope.cancel()
    }

    /**
     * Session 236: a guarded failure must not resurrect a session teardown() already
     * cleared (cancelTeleportSession nulls it) — the guard returns early on a null
     * session instead of fabricating a FAILED state. The unguarded path keeps its
     * legacy fabricate-on-null behaviour for message handlers.
     */
    @Test
    fun guardedFailureDoesNotResurrectClearedSession() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ViewerSession(DummyHttp(), scope)

        val started = session.startTeleportSession("Gone Target")
        session.cancelTeleportSession()
        assertNull(session.teleportSession.value)

        session.failTeleportSession("late lookup failure", attemptId = started.attemptId)
        assertNull(session.teleportSession.value)

        scope.cancel()
    }

    @Test
    fun silentLocalTeleportCompletesImmediatelyWithoutDelayAndHoverHeightClampsAndUpdatesScene() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ViewerSession(DummyHttp(), scope)
        try {
            val silent = session.startTeleportSession("Ahern", TeleportPresentationMode.SILENT_LOCAL)
            assertEquals(TeleportPresentationMode.SILENT_LOCAL, silent.presentationMode)
            session.completeTeleportSession("Ahern")
            delay(40)
            assertNull("SILENT_LOCAL teleport session clears immediately on arrival", session.teleportSession.value)

            val avatarId = UUID.randomUUID()
            val initialVer = session.scene.version
            val initialStructuralVer = session.scene.structuralVersion
            session.scene.setAvatarHoverHeight(avatarId, 1.25f)
            assertTrue(session.scene.version > initialVer)
            assertTrue(session.scene.structuralVersion > initialStructuralVer)
            val clampedHigh = session.scene.avatarAppearance(avatarId)?.hoverHeight?.z
            assertNotNull(clampedHigh)
            assertEquals(0.5f, clampedHigh!!, 1e-4f)

            session.scene.setAvatarHoverHeight(avatarId, -1.25f)
            val clampedLow = session.scene.avatarAppearance(avatarId)?.hoverHeight?.z
            assertEquals(-0.5f, clampedLow!!, 1e-4f)

            // Calling setLocalHoverHeight while disconnected stores override safely without throwing.
            session.setLocalHoverHeight(0.25f, syncToGrid = true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun recentTeleportFilterMatchesRegionCoordsAndDeduplicatesNearbySpots() {
        val ahernPlaza = TeleportHistoryEntry("Ahern", 100L, 128f, 128f, 30f, 1_000L)
        val ahernNearbyDup = TeleportHistoryEntry("Ahern", 100L, 128.5f, 128.4f, 30f, 2_000L)
        val ahernSkyPlatform = TeleportHistoryEntry("Ahern", 100L, 128f, 128f, 450f, 3_000L)
        val daBoom = TeleportHistoryEntry("Da Boom", 200L, 64f, 96f, 25f, 4_000L)

        val merged = TeleportHistoryFilter.mergeRecent(
            incoming = listOf(daBoom, ahernNearbyDup),
            existing = listOf(ahernSkyPlatform, ahernPlaza),
        )
        assertEquals(3, merged.size)
        assertEquals(daBoom, merged[0])
        assertEquals(ahernSkyPlatform, merged[1])
        assertEquals(ahernNearbyDup, merged[2])

        assertEquals(merged, TeleportHistoryFilter.filter(merged, "  "))
        assertEquals(listOf(ahernSkyPlatform, ahernNearbyDup), TeleportHistoryFilter.filter(merged, "ahern"))
        assertEquals(listOf(ahernSkyPlatform), TeleportHistoryFilter.filter(merged, "ahern 450"))
        assertEquals(listOf(daBoom), TeleportHistoryFilter.filter(merged, "64/96/25"))
        assertTrue(TeleportHistoryFilter.filter(merged, "nonexistent").isEmpty())
    }
}
