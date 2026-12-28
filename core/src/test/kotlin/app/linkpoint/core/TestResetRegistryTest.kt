package app.linkpoint.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class TestResetRegistryTest {

    @After
    fun tearDown() {
        TestResetRegistry.clearAllForTesting()
    }

    @Test
    fun drainRunsTransientHooksOnceInLifoOrderAndIsolatesFailures() {
        val events = mutableListOf<String>()
        TestResetRegistry.register { events += "first" }
        TestResetRegistry.register {
            events += "failing"
            throw IllegalStateException("boom")
        }
        TestResetRegistry.register { events += "last" }

        TestResetRegistry.drain()
        assertEquals(listOf("last", "failing", "first"), events)

        events.clear()
        TestResetRegistry.drain()
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun drainRunsPersistentHooksAcrossMultipleDrainsUntilUnregistered() {
        var count = 0
        TestResetRegistry.registerPersistent("singleton_a") { count++ }

        TestResetRegistry.drain()
        TestResetRegistry.drain()
        assertEquals(2, count)

        TestResetRegistry.unregisterPersistent("singleton_a")
        TestResetRegistry.drain()
        assertEquals(2, count)
    }
}
