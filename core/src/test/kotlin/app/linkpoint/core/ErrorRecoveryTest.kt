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
            "mfa_hash" to "hash-snake-value",
            "mfa-hash" to "hash-kebab-value",
            "mfa.hash" to "hash-dot-value",
            "session_id" to "sess-snake-123",
            "viewer_session" to "vs-voice-456",
            "seed_capability" to "https://sim.example.com/cap/seed-123",
            "channel_credentials" to "chan-cred-789",
            "turn.credential" to "turn-cred-000",
            "publicVal" to "hello",
            "errorDetail" to "Failed on https://ais.agni.lindenlab.com/agent/11112222-3333-4444-5555-666677778888 with ${'$'}1${'$'}0123456789abcdef0123456789abcdef",
            "region_name" to "Ahern",
            "httpStatus" to 503,
        )

        val sanitized = ErrorRecoveryManager.sanitizeMap(raw)

        assertEquals("ResidentOne", sanitized["username"])
        assertEquals("[REDACTED]", sanitized["password"])
        assertEquals("[REDACTED]", sanitized["token"])
        assertEquals("[REDACTED]", sanitized["mfaHash"])
        assertEquals("[REDACTED]", sanitized["mfa_hash"])
        assertEquals("[REDACTED]", sanitized["mfa-hash"])
        assertEquals("[REDACTED]", sanitized["mfa.hash"])
        assertEquals("[REDACTED]", sanitized["session_id"])
        assertEquals("[REDACTED]", sanitized["viewer_session"])
        assertEquals("[REDACTED]", sanitized["seed_capability"])
        assertEquals("[REDACTED]", sanitized["channel_credentials"])
        assertEquals("[REDACTED]", sanitized["turn.credential"])
        assertEquals("hello", sanitized["publicVal"])
        assertEquals("Ahern", sanitized["region_name"])
        assertEquals("503", sanitized["httpStatus"])
        val sanitizedDetail = sanitized["errorDetail"] ?: ""
        assertFalse("Retained map values must redact AISv3 URLs: $sanitizedDetail", sanitizedDetail.contains("11112222-3333-4444-5555-666677778888"))
        assertFalse("Retained map values must redact MD5 hashes: $sanitizedDetail", sanitizedDetail.contains("0123456789abcdef0123456789abcdef"))
        assertTrue(sanitizedDetail.contains("[REDACTED_CAP_URL]"))
        assertTrue(sanitizedDetail.contains("[REDACTED]"))
    }

    @Test
    fun testLogTelemetrySanitizesMessageAndDetails() = runTest {
        val monitor = BasicNetworkMonitor(true)
        val manager = ErrorRecoveryManager(monitor, backgroundScope)

        val entry = manager.logTelemetry(
            category = "voice",
            code = "VOICE_FAIL",
            message = "Provision failed viewer_session=vs-secret-999 cap=https://sim.agni.lindenlab.com:12043/cap/cap-uuid-888",
            details = mapOf(
                "channel_credentials" to "voice-cred-secret",
                "region_name" to "Sandbox",
                "note" to "hash=${'$'}1${'$'}abcdef0123456789abcdef0123456789",
            ),
        )

        assertFalse(entry.message.contains("vs-secret-999"))
        assertFalse(entry.message.contains("cap-uuid-888"))
        assertTrue(entry.message.contains("[REDACTED]"))
        assertTrue(entry.message.contains("[REDACTED_CAP_URL]"))
        assertEquals("[REDACTED]", entry.details?.get("channel_credentials"))
        assertEquals("Sandbox", entry.details?.get("region_name"))
        assertFalse(entry.details?.get("note").orEmpty().contains("abcdef0123456789abcdef0123456789"))
        assertTrue(entry.details?.get("note").orEmpty().contains("[REDACTED]"))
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

