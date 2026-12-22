package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class TeleportFullRegionBackoffTest {

    private fun TestScope.createSession(): ViewerSession = createTestViewerSession(
        http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
        scope = backgroundScope,
    ).apply {
        _state.value = ConnectionState.CONNECTED
        fullRegionAutoRetryDelaysMs = listOf(40L, 60L, 80L)
        fullRegionAutoRetryTickMs = 15L
    }

    @Test
    fun regionFullSchedulesBoundedCountdownAndStopsOnCancel() = runTest {
        val session = createSession()
        val initial = session.startTeleportSession("BusyEventRegion")
        session.handleTeleportFailedForTest("region_full")
        runCurrent()

        val st = session.teleportSession.value
        assertNotNull(st)
        val retry = st!!.autoRetry
        assertNotNull("Expected autoRetry countdown to be active after CODE_REGION_FULL", retry)
        assertEquals(TeleportPhase.FAILED, st.phase)
        assertEquals(TeleportMessages.CODE_REGION_FULL, st.reasonCode)
        assertEquals(1, retry!!.attempt)
        assertEquals(3, retry.maxAttempts)
        assertEquals("BusyEventRegion", st.destination)
        assertEquals(initial.attemptId, st.attemptId)

        session.cancelTeleportAutoRetry()
        runCurrent()
        val afterCancel = session.teleportSession.value
        assertNotNull(afterCancel)
        assertEquals(TeleportPhase.FAILED, afterCancel!!.phase)
        assertNull("Auto-retry countdown must clear immediately on cancelTeleportAutoRetry()", afterCancel.autoRetry)
    }

    @Test
    fun parcelFullSchedulesAutoRetryAndTooManyRequestsStopsImmediately() = runTest {
        val session = createSession()
        session.startTeleportSession("CrowdedParcel")
        session.handleTeleportFailedForTest("parcel_full")
        runCurrent()
        assertNotNull("Expected autoRetry countdown after CODE_PARCEL_FULL", session.teleportSession.value?.autoRetry)

        session.handleTeleportFailedForTest("too_many_requests")
        advanceTimeBy(30L)
        runCurrent()
        val afterThrottle = session.teleportSession.value
        assertNotNull(afterThrottle)
        assertEquals(TeleportMessages.CODE_TOO_MANY_REQUESTS, afterThrottle!!.reasonCode)
        assertNull("Auto-retry must stop immediately on CODE_TOO_MANY_REQUESTS", afterThrottle.autoRetry)
    }

    @Test
    fun rlvaTeleportLockPreventsFullRegionAutoRetry() = runTest {
        val session = createSession()
        session.setRlvaEnabled(true)
        val lockOwner = UUID.randomUUID()
        val _ = session.rlva.processCommand(lockOwner, "Locker", "@tploc=n")

        session.startTeleportSession("LockedRegion")
        session.handleTeleportFailedForTest("region_full")
        advanceTimeBy(30L)
        runCurrent()

        val st = session.teleportSession.value
        assertNotNull(st)
        assertEquals(TeleportPhase.FAILED, st!!.phase)
        assertNull("Auto-retry must not run when RLVa blocks location teleports", st.autoRetry)
    }

    @Test
    fun manualTeleportCancelsPendingAutoRetry() = runTest {
        val session = createSession()
        session.fullRegionAutoRetryDelaysMs = listOf(500L, 1_000L)
        session.startTeleportSession("FullRegionA")
        session.handleTeleportFailedForTest("region_full")
        runCurrent()
        assertNotNull(session.teleportSession.value?.autoRetry)

        val manual = session.startTeleportSession("OpenRegionB")
        runCurrent()
        assertEquals("OpenRegionB", manual.destination)
        assertEquals(TeleportPhase.INITIATING, manual.phase)
        assertNull(manual.autoRetry)
    }

    @Test
    fun disconnectCancelsPendingAutoRetry() = runTest {
        val session = createSession()
        session.fullRegionAutoRetryDelaysMs = listOf(500L)
        session.startTeleportSession("FullRegionC")
        session.handleTeleportFailedForTest("region_full")
        runCurrent()
        assertNotNull(session.teleportSession.value?.autoRetry)

        session._state.value = ConnectionState.DISCONNECTED
        advanceTimeBy(40L)
        runCurrent()
        assertNull(
            "Auto-retry must clear when connection drops",
            session.teleportSession.value?.autoRetry,
        )
    }

    @Test
    fun defaultBackoffScheduleMatchesGuardrailSpec() = runTest {
        val fresh = createTestViewerSession(
            http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
            scope = backgroundScope,
        )
        assertEquals(
            listOf(15_000L, 30_000L, 45_000L, 60_000L, 60_000L),
            fresh.fullRegionAutoRetryDelaysMs,
        )
    }
}
