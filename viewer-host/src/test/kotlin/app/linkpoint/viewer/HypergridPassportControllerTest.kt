package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.HypergridPassportReducer
import app.linkpoint.viewer.data.HypergridPassportStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HypergridPassportControllerTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun controllerPersistsArrivalsPinsRemovesAndIsolatesAccounts() = runBlocking {
        val root = tempFolder.newFolder("passport_ctrl")
        val store = HypergridPassportStore(root)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val controller = HypergridPassportController(
                store = store,
                clock = { 1_000L },
                scope = scope,
            )
            val aliceScope = "osgrid_${"a".repeat(64)}"
            val bobScope = "osgrid_${"b".repeat(64)}"
            controller.bindAccount(aliceScope)
            controller.ensureHydrated()

            controller.recordCrossGridArrival(
                gridHost = "grid.kitely.com:8002",
                regionName = "Kitely Welcome Center",
                x = 128,
                y = 128,
                z = 24,
            )

            val expectedId = HypergridPassportReducer.canonicalEntryId("grid.kitely.com:8002", "Kitely Welcome Center")
            assertEquals(1, controller.state.value.entries.size)
            assertEquals(expectedId, controller.state.value.entries.first().id)

            controller.togglePin(expectedId)
            assertTrue(controller.state.value.entries.first().pinned)

            // Wait briefly for async persistence to flush
            delay(150L)

            // Switch to another account and verify isolation
            controller.bindAccount(bobScope)
            controller.ensureHydrated()
            assertTrue(controller.state.value.entries.isEmpty())

            // Re-bind Alice on a fresh controller to verify disk persistence
            val controller2 = HypergridPassportController(
                store = store,
                clock = { 2_000L },
                scope = scope,
            )
            controller2.bindAccount(aliceScope)
            controller2.ensureHydrated()
            val deadline = System.currentTimeMillis() + 2_000L
            while (controller2.state.value.entries.isEmpty() && System.currentTimeMillis() < deadline) {
                delay(20L)
            }
            assertEquals(1, controller2.state.value.entries.size)
            assertTrue(controller2.state.value.entries.first().pinned)

            controller2.removeEntry(expectedId)
            assertFalse(controller2.state.value.entries.any { it.id == expectedId })
        } finally {
            scope.cancel()
        }
    }
}
