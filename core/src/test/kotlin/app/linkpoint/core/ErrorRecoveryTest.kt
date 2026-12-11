package app.linkpoint.core

import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.PermanentFailureException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ErrorRecoveryTest {

    @Test
    fun testTelemetrySanitization() {
        val raw = mapOf(
            "username" to "ResidentOne",
            "password" to "Secret123",
            "token" to "auth-token-xyz",
            "mfaHash" to "hash-value",
            "publicVal" to "hello"
        )

        val sanitized = ErrorRecoveryManager.sanitizeMap(raw)

        assertEquals("ResidentOne", sanitized["username"])
        assertEquals("[REDACTED]", sanitized["password"])
        assertEquals("[REDACTED]", sanitized["token"])
        assertEquals("[REDACTED]", sanitized["mfaHash"])
        assertEquals("hello", sanitized["publicVal"])
    }

    @Test
    fun testNetworkStatusLogging() = runTest {
        val monitor = BasicNetworkMonitor(true)
        val manager = ErrorRecoveryManager(monitor, backgroundScope)

        assertTrue(manager.isOnline.value)

        manager.setOnlineStatus(false)
        testScheduler.advanceUntilIdle()
        assertFalse(manager.isOnline.value)
        val logs = manager.telemetryLogs.value
        assertTrue("Expected NET_DISCONNECTED log, got: $logs", logs.any { it.code == "NET_DISCONNECTED" })

        manager.setOnlineStatus(true)
        testScheduler.advanceUntilIdle()
        assertTrue(manager.isOnline.value)
        assertTrue("Expected NET_RESTORED log", manager.telemetryLogs.value.any { it.code == "NET_RESTORED" })
    }

    @Test
    fun testExponentialBackoffAndMaxRetriesExhaustion() = runTest {
        val monitor = BasicNetworkMonitor(true)
        val manager = ErrorRecoveryManager(monitor, backgroundScope)
        val attempts = AtomicInteger(0)

        manager.enqueueRetry("api", "FAIL_OP", "Always failing task", maxRetries = 3) {
            attempts.incrementAndGet()
            throw RuntimeException("Backend failure")
        }

        testScheduler.advanceUntilIdle()
        println("ATTEMPTS RESULT: ${attempts.get()}")
        assertEquals(3, attempts.get())
        val activeError = manager.activeError.value
        assertNotNull(activeError)
        assertEquals("FAIL_OP", activeError?.code)
        assertEquals(3, activeError?.attempts)
    }

    @Test
    fun testPermanentFailureStopsAfterOneAttemptWithoutActiveError() = runTest {
        val monitor = BasicNetworkMonitor(true)
        val manager = ErrorRecoveryManager(monitor, backgroundScope)
        val attempts = AtomicInteger(0)

        manager.enqueueRetry("caps", "CAPS_FETCH", "Refresh region capabilities", maxRetries = 3) {
            attempts.incrementAndGet()
            throw app.linkpoint.core.net.CapabilityGoneException(404, "Seed capability")
        }

        testScheduler.advanceUntilIdle()
        assertEquals(1, attempts.get())
        assertNull("permanent failures must not file the active-error/bug-report path", manager.activeError.value)
        assertTrue(manager.telemetryLogs.value.any { it.code == "CAPS_FETCH_GONE" })
    }

    @Test
    fun testAutoRecoveryOnNetworkRestored() = runTest {
        val monitor = BasicNetworkMonitor(false)
        val manager = ErrorRecoveryManager(monitor, backgroundScope)

        val executed = AtomicInteger(0)
        manager.enqueueRetry("net", "SYNC_DATA", "Syncing chat history") {
            executed.incrementAndGet()
        }

        testScheduler.advanceUntilIdle()
        assertEquals(0, executed.get())

        // Reconnect network
        manager.setOnlineStatus(true)
        testScheduler.advanceUntilIdle()

        assertEquals(1, executed.get())
    }

    @Test
    fun testPermanentHttp4xxFailsFastWithoutRetrying() = runTest {
        val monitor = BasicNetworkMonitor(true)
        val manager = ErrorRecoveryManager(monitor, backgroundScope)
        val attempts404 = AtomicInteger(0)
        val attempts410 = AtomicInteger(0)

        manager.enqueueRetry("caps", "CAPS_FETCH", "Refresh region capabilities", maxRetries = 3) {
            attempts404.incrementAndGet()
            throw HttpStatusException(404, "Seed capability answered HTTP 404")
        }
        manager.enqueueRetry("caps", "CAPS_GONE", "Refresh gone cap", maxRetries = 3, reportErrorOnFailure = false) {
            attempts410.incrementAndGet()
            throw HttpStatusException(410, "Cap gone")
        }

        testScheduler.advanceUntilIdle()
        assertEquals("HTTP 404 must fail fast on attempt 1", 1, attempts404.get())
        assertEquals("HTTP 410 must fail fast on attempt 1", 1, attempts410.get())
        assertTrue(manager.telemetryLogs.value.any { it.code == "CAPS_FETCH_GONE" })
        assertTrue(manager.telemetryLogs.value.none { it.code == "CAPS_FETCH_EXHAUSTED" })
        assertNull("Permanent HTTP 4xx must not raise activeError", manager.activeError.value)
    }

    @Test
    fun testTransientHttpStatusesStillRetryAndRecover() = runTest {
        val monitor = BasicNetworkMonitor(true)
        val manager = ErrorRecoveryManager(monitor, backgroundScope)
        val attempts = AtomicInteger(0)

        manager.enqueueRetry("caps", "CAPS_TRANSIENT", "Transient cap fetch", maxRetries = 3) {
            when (attempts.incrementAndGet()) {
                1 -> throw HttpStatusException(429, "Rate limited")
                2 -> throw HttpStatusException(503, "Service unavailable")
                else -> Unit
            }
        }

        testScheduler.advanceUntilIdle()
        assertEquals(3, attempts.get())
        assertNull(manager.activeError.value)
        assertTrue(manager.telemetryLogs.value.any { it.code == "CAPS_TRANSIENT_SUCCESS" })
    }

    @Test
    fun testPermanentFailureAndSilentExhaustionReporting() = runTest {
        val monitor = BasicNetworkMonitor(true)
        val manager = ErrorRecoveryManager(monitor, backgroundScope)
        val permanentAttempts = AtomicInteger(0)
        val silentAttempts = AtomicInteger(0)

        manager.enqueueRetry(
            category = "caps",
            code = "CAPS_PERM",
            description = "Permanent failure check",
            maxRetries = 3,
        ) {
            permanentAttempts.incrementAndGet()
            throw PermanentFailureException("Session evicted")
        }

        manager.enqueueRetry(
            category = "session",
            code = "CIRCUIT_TIMEOUT",
            description = "Reconnecting to region simulator",
            maxRetries = 2,
            reportErrorOnFailure = false,
        ) {
            silentAttempts.incrementAndGet()
            throw RuntimeException("No reply from simulator")
        }

        testScheduler.advanceUntilIdle()
        assertEquals(1, permanentAttempts.get())
        assertEquals(2, silentAttempts.get())
        assertNull("reportErrorOnFailure=false and permanent failures must not set activeError", manager.activeError.value)
        assertTrue(manager.telemetryLogs.value.any { it.code == "CAPS_PERM_GONE" })
        assertTrue(manager.telemetryLogs.value.any { it.code == "CIRCUIT_TIMEOUT_EXHAUSTED" })
    }
}

