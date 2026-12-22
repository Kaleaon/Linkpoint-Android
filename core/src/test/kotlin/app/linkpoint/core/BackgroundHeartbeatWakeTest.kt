package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class BackgroundHeartbeatWakeTest {

    private fun login(port: Int, agent: UUID, seed: String = "") = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = seed,
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun eventQueueWakeBackoffInterruptsRetryDelayWithoutAdvancingVirtualTime() = runTest {
        val pollCalls = AtomicInteger(0)
        val firstFailureRecorded = CompletableDeferred<Unit>()
        val secondPollSucceeded = CompletableDeferred<Unit>()
        val http = FakeHttp { _, _ ->
            val attempt = pollCalls.incrementAndGet()
            if (attempt == 1) {
                throw IOException("simulated transient failure")
            }
            val _ = secondPollSucceeded.complete(Unit)
            // Return 404 on the resumed poll so EventQueue.run() exits cleanly after proving the retry fired.
            HttpResponse(404, ByteArray(0))
        }
        val eq = EventQueue(
            http = http,
            url = "https://sim/eventqueue",
            baseBackoffMs = 60_000L,
            maxTransientFailures = 5,
            clock = { testScheduler.currentTime },
        )
        val eqScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val job = eqScope.launch {
                val _ = eq.run(
                    scope = this,
                    onEvent = {},
                    onTransientFailure = { _, _ ->
                        val _ = firstFailureRecorded.complete(Unit)
                    },
                )
            }
            runCurrent()
            assertTrue("Expected first EventQueue poll to fail and enter backoff", firstFailureRecorded.isCompleted)
            assertEquals(1, pollCalls.get())
            assertFalse(secondPollSucceeded.isCompleted)
            assertEquals(0L, testScheduler.currentTime)

            // Waking backoff must retry immediately with zero virtual-time advancement.
            eq.wakeBackoff()
            runCurrent()
            assertTrue("Expected wakeBackoff() to interrupt 60s retry delay", secondPollSucceeded.isCompleted)
            assertEquals(0L, testScheduler.currentTime)
            assertTrue(pollCalls.get() >= 2)
            job.cancel()
        } finally {
            eqScope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun onBackgroundHeartbeatWakesCircuitsAgentUpdateWatchdogAndBackedOffEventQueueWithoutAdvancingVirtualTime(): Unit = runBlocking {
        val rootSim = FakeSim("RootHeartbeatSim")
        val childSim = FakeSim("ChildHeartbeatSim")
        val scheduler = TestCoroutineScheduler()
        val dispatcher = UnconfinedTestDispatcher(scheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val fakeMono = AtomicLong(1_000L)
        val eqAttempts = AtomicInteger(0)
        val firstEqFailure = CompletableDeferred<Unit>()
        val secondEqAttempt = CompletableDeferred<Unit>()

        val http = FakeHttp { url, _ ->
            when (url) {
                "https://sim/seed" -> HttpResponse(
                    200,
                    "<llsd><map><key>EventQueueGet</key><string>https://sim/eq</string></map></llsd>".toByteArray(),
                )

                "https://sim/eq" -> {
                    val attempt = eqAttempts.incrementAndGet()
                    if (attempt == 1) {
                        val _ = firstEqFailure.complete(Unit)
                        throw IOException("simulated transient eq failure")
                    }
                    val _ = secondEqAttempt.complete(Unit)
                    // Throw again so the EventQueue enters backoff instead of spinning in a tight loop on UnconfinedTestDispatcher.
                    throw IOException("park after retry")
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        var rootCircuit: Circuit? = null
        val childCircuits = CopyOnWriteArrayList<Circuit>()
        val session = createTestViewerSession(
            http = http,
            scope = sc,
            circuitFactory = { s, h, p ->
                Circuit(
                    scope = s,
                    remote = InetSocketAddress(InetAddress.getByName(h), p),
                    resendIntervalMs = 60_000L,
                    ackIntervalMs = 200L,
                    monotonicClock = fakeMono::get,
                    pingIntervalMs = 5_000L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    maintenanceDispatcher = dispatcher,
                ).also { c ->
                    if (p == rootSim.socket.localPort) {
                        rootCircuit = c
                    } else if (p == childSim.socket.localPort) {
                        childCircuits += c
                    }
                }
            },
            monotonicClock = fakeMono::get,
            eventQueueBaseBackoffMs = 60_000L,
            backgroundPauseDelayMs = 10_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )

        try {
            // While DISCONNECTED, onBackgroundHeartbeat() must be a safe no-op.
            assertEquals(ConnectionState.DISCONNECTED, session.state.value)
            session.onBackgroundHeartbeat()
            assertEquals(0L, session.agentUpdateLoopWakeCount.value)
            assertEquals(0L, session.watchdogWakeCount.value)

            withTimeout(5_000L) {
                session.connect(login(rootSim.socket.localPort, rootSim.agent, seed = "https://sim/seed"))
            }
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val childHandle = (256_256L shl 32) or 256_000L
            session.enableChild("127.0.0.1", childSim.socket.localPort, circuitCode = 99, handle = childHandle)
            val root = requireNotNull(rootCircuit)
            val child = childCircuits.single()

            // Wait for the initial EventQueue poll failure so EventQueue.run() is suspended in its 60s retry backoff.
            withTimeout(5_000L) { firstEqFailure.await() }
            assertEquals(1, eqAttempts.get())
            assertFalse(secondEqAttempt.isCompleted)

            // Snapshot virtual time and wake counts before firing the background heartbeat.
            val virtualTimeBefore = scheduler.currentTime
            val rootWakesBefore = root.maintenanceWakeCount
            val childWakesBefore = child.maintenanceWakeCount
            val agentWakesBefore = session.agentUpdateLoopWakeCount.value
            val watchdogWakesBefore = session.watchdogWakeCount.value

            session.onBackgroundHeartbeat()

            // All four background loops must wake immediately with zero virtual-time advance.
            assertEquals(
                "Virtual time must not advance during onBackgroundHeartbeat()",
                virtualTimeBefore,
                scheduler.currentTime,
            )
            withTimeout(5_000L) { secondEqAttempt.await() }
            assertTrue(
                "Expected root Circuit.maintenanceLoop() to wake on background heartbeat",
                root.maintenanceWakeCount > rootWakesBefore,
            )
            assertTrue(
                "Expected child Circuit.maintenanceLoop() to wake on background heartbeat",
                child.maintenanceWakeCount > childWakesBefore,
            )
            assertTrue(
                "Expected ViewerSession.agentUpdateLoop() to wake on background heartbeat",
                session.agentUpdateLoopWakeCount.value > agentWakesBefore,
            )
            assertTrue(
                "Expected ViewerSession.watchdog() to wake on background heartbeat",
                session.watchdogWakeCount.value > watchdogWakesBefore,
            )
            assertTrue(
                "Expected backed-off EventQueue.run() to retry on background heartbeat",
                secondEqAttempt.isCompleted,
            )
        } finally {
            sc.cancel()
            rootSim.close()
            childSim.close()
        }
    }
}
