package app.linkpoint.core

import app.linkpoint.core.sim.LocalGridHttpSocketRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class LocalGridHttpSocketRegistryTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `shutdown drains a registration already in progress and rejects late connections`() {
        val registry = LocalGridHttpSocketRegistry()
        val running = AtomicBoolean(true)
        val checkedRunning = CountDownLatch(1)
        val finishRegistration = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        Socket().use { accepted ->
            Socket().use { late ->
                try {
                    val registration = executor.submit<Boolean> {
                        registry.registerIfRunning(accepted) {
                            val wasRunning = running.get()
                            checkedRunning.countDown()
                            assertTrue(finishRegistration.await(5, TimeUnit.SECONDS))
                            wasRunning
                        }
                    }
                    assertTrue(checkedRunning.await(5, TimeUnit.SECONDS))
                    running.set(false)
                    val draining = executor.submit<List<Socket>> { registry.drain() }
                    finishRegistration.countDown()

                    assertTrue(registration.get(5, TimeUnit.SECONDS))
                    assertEquals(listOf(accepted), draining.get(5, TimeUnit.SECONDS))
                    assertFalse(registry.registerIfRunning(late) { running.get() })
                    assertTrue(registry.drain().isEmpty())
                } finally {
                    finishRegistration.countDown()
                    executor.shutdownNow()
                }
            }
        }
    }

    @Test
    fun `a worker removal racing a singleton drain accounts for the socket exactly once`() {
        val executor = Executors.newFixedThreadPool(2)
        try {
            repeat(64) {
                val registry = LocalGridHttpSocketRegistry()
                Socket().use { accepted ->
                    assertTrue(registry.registerIfRunning(accepted) { true })
                    val race = CountDownLatch(1)
                    val removing = executor.submit<Boolean> {
                        assertTrue(race.await(5, TimeUnit.SECONDS))
                        registry.unregister(accepted)
                    }
                    val draining = executor.submit<List<Socket>> {
                        assertTrue(race.await(5, TimeUnit.SECONDS))
                        registry.drain()
                    }
                    race.countDown()

                    val removed = removing.get(5, TimeUnit.SECONDS)
                    val drained = draining.get(5, TimeUnit.SECONDS)
                    assertEquals(if (removed) emptyList<Socket>() else listOf(accepted), drained)
                    assertTrue(registry.drain().isEmpty())
                }
            }
        } finally {
            executor.shutdownNow()
        }
    }
}
