package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CompanionWindowRegistryTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun registerAndUnregisterMultipleDistinctPanes() {
        val registry = CompanionWindowRegistry()
        val chatToken = Any()
        val inventoryToken = Any()

        registry.registerWindow(
            paneKey = "chat",
            token = chatToken,
            bringToFront = { true },
            close = {},
        )
        registry.registerWindow(
            paneKey = "INVENTORY",
            token = inventoryToken,
            bringToFront = { true },
            close = {},
        )

        assertTrue(registry.isPanePoppedOut("CHAT"))
        assertTrue(registry.isPanePoppedOut("inventory"))
        assertFalse(registry.isPanePoppedOut("MAP"))
        assertEquals(setOf("CHAT", "INVENTORY"), registry.openPanes.value)

        // Unregistering with a mismatched token leaves the active entry intact.
        registry.unregisterWindow("CHAT", Any())
        assertTrue(registry.isPanePoppedOut("CHAT"))

        registry.unregisterWindow("CHAT", chatToken)
        assertFalse(registry.isPanePoppedOut("CHAT"))
        assertEquals(setOf("INVENTORY"), registry.openPanes.value)
    }

    @Test
    fun focusExistingBringsOpenWindowToFrontWithoutDuplicateLaunch() {
        val registry = CompanionWindowRegistry()
        var focusCount = 0
        registry.registerWindow(
            paneKey = "INVENTORY",
            token = Any(),
            bringToFront = {
                focusCount += 1
                true
            },
            close = {},
        )

        assertTrue(registry.focusExisting("INVENTORY"))
        assertEquals(1, focusCount)
        assertFalse(registry.focusExisting("CHAT"))
    }

    @Test
    fun dockBackRequestCanBeRequestedAndConsumedByRequestId() {
        val registry = CompanionWindowRegistry()
        val reqId = registry.requestDockBack("inventory")
        val pending = registry.pendingDockBackPane.value
        assertNotNull(pending)
        assertEquals(reqId to "INVENTORY", pending)

        // Consuming a stale ID does not clear the active request.
        registry.consumeDockBack(reqId - 1L)
        assertEquals(reqId to "INVENTORY", registry.pendingDockBackPane.value)

        registry.consumeDockBack(reqId)
        assertNull(registry.pendingDockBackPane.value)
    }

    @Test
    fun closeAllForSessionDisconnectClosesAllRegisteredWindowsAndClearsState() {
        val registry = CompanionWindowRegistry()
        val closedPanes = mutableListOf<String>()

        registry.registerWindow(
            paneKey = "CHAT",
            token = Any(),
            bringToFront = { true },
            close = {
                closedPanes.add("CHAT")
                error("simulated window error")
            },
        )
        registry.registerWindow(
            paneKey = "INVENTORY",
            token = Any(),
            bringToFront = { true },
            close = { closedPanes.add("INVENTORY") },
        )
        val _ = registry.requestDockBack("CHAT")

        registry.closeAllForSessionDisconnect()

        assertEquals(listOf("CHAT", "INVENTORY"), closedPanes)
        assertTrue(registry.openPanes.value.isEmpty())
        assertNull(registry.pendingDockBackPane.value)
        assertFalse(registry.isPanePoppedOut("CHAT"))
        assertFalse(registry.isPanePoppedOut("INVENTORY"))
    }
}
