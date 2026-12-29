package app.linkpoint.viewer.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutPackShadedPersistenceTest {
    private val desktop = LpViewport(1440, 900)

    @Test
    fun primaryShadedPanelPersistsAcrossRestartAndReloadFromStore() {
        var stored = emptyMap<String, String>()
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = { stored = it },
            initialViewport = desktop,
        )
        val _ = controller.floatPanel("inventory", LpRect(120, 760, 420, 360))
        val _ = controller.floatPanel("chat", LpRect(20, 760, 400, 300))
        assertTrue(controller.setPanelShaded("inventory", true))
        assertTrue(controller.togglePanelShaded("chat"))

        assertEquals("1", stored["layout.schemaVersion"])
        assertEquals("true", stored["layout.pack.polished.panel.inventory.shaded"])
        assertEquals("true", stored["layout.pack.polished.panel.chat.shaded"])

        val restarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = { stored = it },
            initialViewport = desktop,
        )
        assertTrue(restarted.isPanelShaded("inventory"))
        assertTrue(restarted.isPanelShaded("chat"))
        assertEquals(setOf("inventory", "chat"), restarted.shadedPanels.value)
        assertTrue(restarted.layoutState.value.panels["inventory"]?.shaded == true)
        assertTrue(restarted.layoutState.value.panels["chat"]?.shaded == true)

        val _ = restarted.reloadFromStore(packKey = "polished", paletteKey = "ink")
        assertEquals(setOf("inventory", "chat"), restarted.shadedPanels.value)
        assertTrue(restarted.isPanelShaded("inventory"))
        assertTrue(restarted.isPanelShaded("chat"))
    }

    @Test
    fun switchingPacksIsolatesEachPacksShadedPrimaryPanelsAndDropsSecondaryWindows() {
        var stored = emptyMap<String, String>()
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = { stored = it },
            initialViewport = desktop,
        )
        val _ = controller.floatPanel("inventory", LpRect(100, 120, 420, 360))
        assertTrue(controller.setPanelShaded("inventory", true))
        val secondaryId = requireNotNull(controller.openNewInventoryFloater())
        assertEquals("inventory#2", secondaryId)
        assertTrue(controller.togglePanelShaded(secondaryId))
        assertEquals(setOf("inventory", secondaryId), controller.shadedPanels.value)
        assertNull(stored["layout.pack.polished.panel.inventory#2.shaded"])

        assertTrue(controller.switchPack("lcars").switched)
        assertEquals(emptySet<String>(), controller.shadedPanels.value)
        assertFalse(controller.isPanelShaded("inventory"))
        assertFalse(controller.isPanelShaded(secondaryId))

        val _ = controller.floatPanel("map", LpRect(240, 140, 400, 320))
        assertTrue(controller.togglePanelShaded("map"))
        assertEquals(setOf("map"), controller.shadedPanels.value)

        assertTrue(controller.switchPack("polished").switched)
        assertEquals(setOf("inventory"), controller.shadedPanels.value)
        assertTrue(controller.isPanelShaded("inventory"))
        assertFalse(controller.isPanelShaded("map"))
        assertFalse(controller.isPanelShaded(secondaryId))

        assertTrue(controller.switchPack("lcars").switched)
        assertEquals(setOf("map"), controller.shadedPanels.value)
        assertTrue(controller.isPanelShaded("map"))
        assertFalse(controller.isPanelShaded("inventory"))
    }

    @Test
    fun modelOperationsAndFailOpenDeserializationClearShadedWhenClosedOrDocked() {
        val base = LpLayoutModel.defaultState("polished", desktop)
        val floated = LpLayoutModel.floatPanel(base, "inventory", LpRect(100, 100, 420, 360))
        val shadedState = floated.copy(
            panels = floated.panels + ("inventory" to floated.panels.getValue("inventory").copy(shaded = true)),
        )

        val closed = LpLayoutModel.closePanel(shadedState, "inventory")
        assertFalse(closed.panels.getValue("inventory").shaded)

        val docked = LpLayoutModel.dockPanel(shadedState, "inventory", LpDockSlot.RIGHT)
        assertFalse(docked.panels.getValue("inventory").shaded)

        // projectToViewport uses canonical panelState.shaded even when shadedPanels argument is empty.
        val lowShaded = shadedState.copy(
            panels = shadedState.panels + (
                "inventory" to shadedState.panels.getValue("inventory").copy(
                    floatRectDp = LpRect(100, 760, 420, 360),
                    shaded = true,
                )
                ),
        )
        val projected = LpLayoutModel.projectToViewport(
            canonical = lowShaded,
            viewport = LpViewport(1280, 780),
            shadedPanels = emptySet(),
            headerHeightDp = 26,
        )
        assertEquals(LpRect(100, 780 - 26, 420, 360), projected.panels["inventory"]?.floatRectDp)

        // Fail-open deserialization: missing/malformed/closed/docked all default to false.
        val props = LpLayoutModel.toProperties(shadedState).toMutableMap()
        assertEquals("1", props["layout.schemaVersion"])
        assertEquals("true", props["layout.pack.polished.panel.inventory.shaded"])

        val absent = props.toMutableMap().apply { remove("layout.pack.polished.panel.inventory.shaded") }
        assertFalse(LpLayoutModel.fromPropertiesForPackUnclamped(absent, "polished", desktop).panels.getValue("inventory").shaded)

        val malformed = props.toMutableMap().apply { put("layout.pack.polished.panel.inventory.shaded", "not-a-bool") }
        assertFalse(LpLayoutModel.fromPropertiesForPackUnclamped(malformed, "polished", desktop).panels.getValue("inventory").shaded)

        val closedProps = props.toMutableMap().apply { put("layout.pack.polished.panel.inventory.open", "false") }
        assertFalse(LpLayoutModel.fromPropertiesForPackUnclamped(closedProps, "polished", desktop).panels.getValue("inventory").shaded)

        val dockedProps = props.toMutableMap().apply { put("layout.pack.polished.panel.inventory.slot", LpDockSlot.RIGHT.name) }
        assertFalse(LpLayoutModel.fromPropertiesForPackUnclamped(dockedProps, "polished", desktop).panels.getValue("inventory").shaded)
    }
}
