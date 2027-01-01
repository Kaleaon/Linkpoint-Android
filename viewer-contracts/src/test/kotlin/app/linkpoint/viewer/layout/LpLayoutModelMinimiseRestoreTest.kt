package app.linkpoint.viewer.layout

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LpLayoutModelMinimiseRestoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val vp = LpViewport(1920, 1080)
    private val model = LpLayoutModel

    @Test
    fun closePanelClearsMinimisedAndOpenPanelReopensRestored() {
        var state = model.defaultState("polished", vp)
        state = model.minimisePanel(state, "friends")
        assertTrue(state.panels.getValue("friends").open)
        assertTrue(state.panels.getValue("friends").minimised)

        state = model.closePanel(state, "friends")
        val closed = state.panels.getValue("friends")
        assertFalse(closed.open)
        assertEquals(LpDockSlot.HIDDEN, closed.slot)
        assertFalse("closePanel must clear minimised flag", closed.minimised)

        state = model.openPanel(state, "friends")
        val reopened = state.panels.getValue("friends")
        assertTrue(reopened.open)
        assertEquals(LpDockSlot.LEFT, reopened.slot)
        assertFalse("openPanel must restore panel unminimised", reopened.minimised)
    }

    @Test
    fun openPanelClearsStaleMinimisedFlagLoadedFromProperties() {
        val closed = model.closePanel(model.defaultState("polished", vp), "friends")
        val props = model.toProperties(closed).toMutableMap()
        props["layout.pack.polished.panel.friends.minimised"] = "true"

        val loaded = model.fromProperties(props, vp)
        val staleHidden = loaded.panels.getValue("friends")
        assertFalse(staleHidden.open)
        assertTrue(staleHidden.minimised)

        val reopened = model.openPanel(loaded, "friends").panels.getValue("friends")
        assertTrue(reopened.open)
        assertEquals(LpDockSlot.LEFT, reopened.slot)
        assertFalse("openPanel must heal stale minimised flag on hidden panel", reopened.minimised)
    }

    @Test
    fun openPanelLeavesAlreadyOpenMinimisedPanelUnchanged() {
        val minimised = model.minimisePanel(model.defaultState("polished", vp), "friends")
        assertEquals(minimised, model.openPanel(minimised, "friends"))
    }
}
