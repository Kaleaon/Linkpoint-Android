package app.linkpoint.viewer.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class SheetHostDismissActionTest {
    @Test
    fun delayedHostCallbacksCannotDismissAfterMovableContentChangesOwner() {
        var modalOwnsSlot = true
        var dismissals = 0
        var blockedNotifications = 0
        val modalDismiss = sheetHostDismissAction(true, { modalOwnsSlot }) { dismissals++ }
        val dialogDismiss = sheetHostDismissAction(false, { modalOwnsSlot }) { dismissals++ }
        val dialogBlocked = sheetHostDismissAction(false, { modalOwnsSlot }) { blockedNotifications++ }

        // A mounted but inactive destination is not authorized to dismiss.
        dialogDismiss()
        dialogBlocked()
        assertEquals(0, dismissals)
        assertEquals(0, blockedNotifications)
        modalDismiss()
        assertEquals(1, dismissals)

        // Delayed callbacks from the outgoing Material sheet are ignored.
        modalOwnsSlot = false
        modalDismiss()
        assertEquals(1, dismissals)
        dialogDismiss()
        dialogBlocked()
        assertEquals(2, dismissals)
        assertEquals(1, blockedNotifications)

        // Reverse the transfer without rebuilding stale callbacks.
        modalOwnsSlot = true
        dialogDismiss()
        dialogBlocked()
        assertEquals(2, dismissals)
        assertEquals(1, blockedNotifications)
        modalDismiss()
        assertEquals(3, dismissals)
    }
}
