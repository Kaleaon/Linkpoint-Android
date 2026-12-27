package app.linkpoint.viewer.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutPackNoOpSwitchTest {
    @Test
    fun samePackSwitchKeepsSecondaryWindowAndItsShadedState() {
        var stored = emptyMap<String, String>()
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = { stored = it },
            initialViewport = LpViewport(1280, 800),
        )
        val _ = controller.setPanelVisible(LpLayoutModel.INVENTORY_PANEL_ID, true)
        val secondaryId = requireNotNull(controller.openNewInventoryFloater())
        assertEquals("inventory#2", secondaryId)
        assertTrue(controller.togglePanelShaded(secondaryId))
        val before = controller.layoutState.value

        assertFalse(controller.switchPack("polished").switched)
        assertEquals(before, controller.layoutState.value)
        assertTrue(secondaryId in controller.shadedPanels.value)
        assertTrue(secondaryId in LpLayoutModel.openInventoryFloaterIds(controller.layoutState.value))

        // A genuine switch still drops secondary windows and their ephemeral shading.
        assertTrue(controller.switchPack("lcars").switched)
        assertFalse(secondaryId in controller.shadedPanels.value)
        assertFalse(secondaryId in LpLayoutModel.openInventoryFloaterIds(controller.layoutState.value))
    }
}
