package app.linkpoint.viewer.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutPackUnshadeGeometryTest {
    private val desktop = LpViewport(1440, 900)
    private val shrunk = LpViewport(600, 580)
    private val canonicalInventoryRect = LpRect(900, 420, 460, 360)
    private val shrunkExpandedInventoryRect = LpRect(140, 220, 460, 360)

    private class Store {
        var overrides: Map<String, String> = emptyMap()
        var writes = 0

        fun controller(viewport: LpViewport): LayoutPackStateController = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { overrides },
            saveOverrides = {
                overrides = it
                writes++
            },
            initialViewport = viewport,
        )
    }

    @Test
    fun unshadeInShrunkViewportPreservesOwnDesktopGeometryAndDoesNotWrite() {
        for (useToggle in listOf(true, false)) {
            val store = Store()
            val controller = store.controller(desktop)
            val _ = controller.floatPanel("inventory", canonicalInventoryRect)
            assertTrue(controller.setPanelShaded("inventory", true))
            val saved = store.overrides.toMap()
            val writesBefore = store.writes

            val _ = controller.updateViewport(shrunk, headerHeightDp = 26)
            assertEquals(
                LpRect(140, 420, 460, 360),
                controller.layoutState.value.panels["inventory"]?.floatRectDp,
            )
            if (useToggle) {
                assertFalse(controller.togglePanelShaded("inventory"))
            } else {
                assertFalse(controller.setPanelShaded("inventory", false))
            }
            assertEquals(shrunkExpandedInventoryRect, controller.layoutState.value.panels["inventory"]?.floatRectDp)
            val expanded = controller.updateViewport(desktop)
            assertEquals(
                "Expanding after unshade must restore the same panel's canonical desktop rect",
                canonicalInventoryRect,
                expanded.panels["inventory"]?.floatRectDp,
            )
            controller.commitLayoutState()
            assertEquals(
                "Unshade must persist only shaded=false immediately without leaving a dirty edit",
                writesBefore + 1,
                store.writes,
            )
            assertEquals(
                saved + ("layout.pack.polished.panel.inventory.shaded" to "false"),
                store.overrides,
            )
            val restarted = store.controller(desktop)
            assertEquals(canonicalInventoryRect, restarted.layoutState.value.panels["inventory"]?.floatRectDp)
            assertFalse(restarted.isPanelShaded("inventory"))
        }
    }

    @Test
    fun unshadeDoesNotFlushUnrelatedPendingRectBeforeExplicitCommit() {
        val store = Store()
        val controller = store.controller(desktop)
        val canonicalMapRect = LpRect(650, 100, 420, 400)
        val pendingMapRect = LpRect(30, 30, 420, 400)
        val _ = controller.floatPanel("inventory", canonicalInventoryRect)
        val _ = controller.floatPanel("map", canonicalMapRect)
        assertTrue(controller.togglePanelShaded("inventory"))
        val _ = controller.updateViewport(shrunk, headerHeightDp = 26)

        val saved = store.overrides.toMap()
        val writesBefore = store.writes
        val _ = controller.floatPanel("map", pendingMapRect, persist = false)
        assertFalse(controller.togglePanelShaded("inventory"))
        assertEquals(shrunkExpandedInventoryRect, controller.layoutState.value.panels["inventory"]?.floatRectDp)
        assertEquals("Unshade must leave pending edits dirty for explicit commit", writesBefore, store.writes)
        assertEquals(saved, store.overrides)

        controller.commitLayoutState()
        assertEquals(writesBefore + 1, store.writes)
        val restarted = store.controller(desktop)
        assertEquals(canonicalInventoryRect, restarted.layoutState.value.panels["inventory"]?.floatRectDp)
        assertEquals(pendingMapRect, restarted.layoutState.value.panels["map"]?.floatRectDp)
    }
}
