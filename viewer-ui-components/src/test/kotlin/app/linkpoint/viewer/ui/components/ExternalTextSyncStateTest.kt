package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ExternalTextSyncStateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun ignoresDelayedInFlightEchoesDuringRapidTyping() {
        val state = ExternalTextSyncState(lastObservedExternalText = "")
        state.recordDispatch("h")
        state.recordDispatch("he")
        state.recordDispatch("hel")

        assertFalse(state.reconcileExternalText(externalText = "h", currentLocalText = "hel"))
        assertFalse(state.reconcileExternalText(externalText = "he", currentLocalText = "hel"))
        assertFalse(state.reconcileExternalText(externalText = "hel", currentLocalText = "hel"))
        assertTrue(state.pendingDispatches.isEmpty())
    }

    @Test
    fun ignoresBlankDraftPruneEchoWhilePreservingLocalWhitespace() {
        val state = ExternalTextSyncState(lastObservedExternalText = "hi")
        state.recordDispatch("   ")

        assertFalse(state.reconcileExternalText(externalText = "", currentLocalText = "   "))
        assertTrue(state.pendingDispatches.isEmpty())
    }

    @Test
    fun acceptsGenuineExternalEditAndClearAndClearsPendingQueue() {
        val state = ExternalTextSyncState(lastObservedExternalText = "hi")
        state.recordDispatch("hi!")

        assertTrue(state.reconcileExternalText(externalText = "from full chat", currentLocalText = "hi!"))
        assertTrue(state.pendingDispatches.isEmpty())
        assertEquals("from full chat", state.lastObservedExternalText)

        assertTrue(state.reconcileExternalText(externalText = "", currentLocalText = "from full chat"))
        assertEquals("", state.lastObservedExternalText)
    }

    @Test
    fun conflatedFinalEchoConsumesEarlierPendingEntriesSoLaterExternalRevertApplies() {
        val state = ExternalTextSyncState(lastObservedExternalText = "")
        state.recordDispatch("a")
        state.recordDispatch("ab")
        state.recordDispatch("abc")

        // StateFlow conflates directly to "abc"
        assertFalse(state.reconcileExternalText(externalText = "abc", currentLocalText = "abc"))
        assertTrue(state.pendingDispatches.isEmpty())

        // Later genuine external edit back to "a" must not be mistaken for a stale echo
        assertTrue(state.reconcileExternalText(externalText = "a", currentLocalText = "abc"))
    }
}
