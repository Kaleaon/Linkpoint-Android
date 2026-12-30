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

    @Test
    fun resetPanelFloatRectClearsShadedAcrossRestartAndKeepsSecondaryWindowsUnpersisted() {
        var stored = emptyMap<String, String>()
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = { stored = it },
            initialViewport = desktop,
        )
        val _ = controller.floatPanel("inventory", LpRect(120, 760, 420, 360))
        assertTrue(controller.setPanelShaded("inventory", true))
        val secondaryId = requireNotNull(controller.openNewInventoryFloater())
        assertEquals("inventory#2", secondaryId)
        assertTrue(controller.setPanelShaded(secondaryId, true))

        val _ = controller.resetPanelFloatRect("inventory")
        assertFalse(controller.isPanelShaded("inventory"))
        assertFalse(controller.layoutState.value.panels["inventory"]?.shaded == true)
        assertNull(controller.layoutState.value.panels["inventory"]?.floatRectDp)
        assertEquals("false", stored["layout.pack.polished.panel.inventory.shaded"])

        val _ = controller.resetPanelFloatRect(secondaryId)
        assertFalse(controller.isPanelShaded(secondaryId))
        assertFalse(controller.layoutState.value.panels[secondaryId]?.shaded == true)
        assertNull(controller.layoutState.value.panels[secondaryId]?.floatRectDp)
        assertNull(stored["layout.pack.polished.panel.$secondaryId.shaded"])

        val restarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = { stored = it },
            initialViewport = desktop,
        )
        assertFalse(restarted.isPanelShaded("inventory"))
        assertFalse(restarted.layoutState.value.panels["inventory"]?.shaded == true)
        assertNull(restarted.layoutState.value.panels["inventory"]?.floatRectDp)
    }

    @Test
    fun openNewInventoryFloaterReopensUnshadedAndClampedToFullHeight() {
        val viewport = LpViewport(1280, 836)
        var stored = emptyMap<String, String>()
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = { stored = it },
            initialViewport = viewport,
        )
        val _ = controller.updateViewport(viewport, headerHeightDp = 48)
        val _ = controller.floatPanel("inventory", LpRect(120, 780, 420, 440), headerHeightDp = 48)
        assertTrue(controller.setPanelShaded("inventory", true))
        val _ = controller.floatPanel("inventory", LpRect(120, 780, 420, 440), headerHeightDp = 48)
        assertEquals(780, controller.layoutState.value.panels["inventory"]?.floatRectDp?.yDp)

        val _ = controller.closePanel("inventory")
        val reopenedId = controller.openNewInventoryFloater()
        assertEquals("inventory", reopenedId)
        assertFalse(controller.isPanelShaded("inventory"))
        assertFalse(controller.layoutState.value.panels["inventory"]?.shaded == true)
        assertEquals(
            LpRect(120, viewport.height - 440, 420, 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )
        assertEquals("false", stored["layout.pack.polished.panel.inventory.shaded"])

        val secondaryId = requireNotNull(controller.openNewInventoryFloater())
        assertEquals("inventory#2", secondaryId)
        assertFalse(controller.isPanelShaded(secondaryId))
        assertNull(stored["layout.pack.polished.panel.$secondaryId.shaded"])
    }

    @Test
    fun applyPackMovePanelAndFromPropertiesPreserveBottomParkedShadedY() {
        val viewport = LpViewport(1280, 836)
        val headerHeightDp = 48
        val parkedRect = LpRect(120, 780, 420, 440)
        val base = LpLayoutModel.defaultState("polished", viewport)
        val shadedFloated = LpLayoutModel.floatPanel(
            state = base,
            id = "inventory",
            rect = parkedRect,
            effectiveHeightDp = headerHeightDp,
        ).let { state ->
            state.copy(
                panels = state.panels + ("inventory" to state.panels.getValue("inventory").copy(shaded = true)),
            )
        }

        val moved = LpLayoutModel.movePanel(
            state = shadedFloated,
            id = "inventory",
            slot = LpDockSlot.FLOATING,
            stackIndex = 5,
            headerHeightDp = headerHeightDp,
        )
        assertTrue(moved.panels.getValue("inventory").shaded)
        assertEquals(parkedRect, moved.panels.getValue("inventory").floatRectDp)

        val applied = LpLayoutModel.applyPack(
            state = shadedFloated,
            packKey = "lcars",
            headerHeightDp = headerHeightDp,
        )
        assertTrue(applied.panels.getValue("inventory").shaded)
        assertEquals(parkedRect, applied.panels.getValue("inventory").floatRectDp)

        val props = LpLayoutModel.toProperties(shadedFloated)
        val loadedFromProps = LpLayoutModel.fromProperties(
            map = props,
            viewport = viewport,
            headerHeightDp = headerHeightDp,
        )
        assertTrue(loadedFromProps.panels.getValue("inventory").shaded)
        assertEquals(parkedRect, loadedFromProps.panels.getValue("inventory").floatRectDp)

        val loadedForPack = LpLayoutModel.fromPropertiesForPack(
            map = props,
            packKey = "polished",
            viewport = viewport,
            headerHeightDp = headerHeightDp,
        )
        assertTrue(loadedForPack.panels.getValue("inventory").shaded)
        assertEquals(parkedRect, loadedForPack.panels.getValue("inventory").floatRectDp)

        // Guard non-positive headerHeightDp values via coerceAtLeast(1) without throwing.
        val nonPositiveHeader = LpLayoutModel.applyPack(
            state = shadedFloated,
            packKey = "win95",
            headerHeightDp = 0,
        )
        assertEquals(parkedRect, nonPositiveHeader.panels.getValue("inventory").floatRectDp)

        // Unshaded panels continue clamping against full heightDp.
        val unshadedProps = props.toMutableMap().apply {
            put("layout.pack.polished.panel.inventory.shaded", "false")
        }
        val loadedUnshaded = LpLayoutModel.fromPropertiesForPack(
            map = unshadedProps,
            packKey = "polished",
            viewport = viewport,
            headerHeightDp = headerHeightDp,
        )
        assertFalse(loadedUnshaded.panels.getValue("inventory").shaded)
        assertEquals(
            LpRect(120, viewport.height - 440, 420, 440),
            loadedUnshaded.panels.getValue("inventory").floatRectDp,
        )
    }

    @Test
    fun shadingDefaultOpenDockedPanelsPromotesToFloatingWithoutSyntheticRectAndPersists() {
        var stored = emptyMap<String, String>()
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = { stored = it },
            initialViewport = desktop,
        )
        val geometry = LpLayoutModel.geometryFor("polished")
        val expectedW = geometry.floatingDefaultWidthDp.coerceAtLeast(LayoutPackStateController.MIN_FLOATER_WIDTH_DP)
        val expectedH = geometry.floatingDefaultHeightDp.coerceAtLeast(LayoutPackStateController.MIN_FLOATER_HEIGHT_DP)

        // Default-open panels start in docked slots with null floatRectDp.
        assertEquals(LpDockSlot.BOTTOM, controller.layoutState.value.panels["chat"]?.slot)
        assertEquals(LpDockSlot.LEFT, controller.layoutState.value.panels["friends"]?.slot)
        assertEquals(LpDockSlot.RIGHT, controller.layoutState.value.panels["radar"]?.slot)

        // First togglePanelShaded / setPanelShaded(true) promotes to FLOATING and keeps floatRectDp == null.
        assertTrue(controller.togglePanelShaded("chat"))
        assertTrue(controller.setPanelShaded("friends", true))
        assertTrue(controller.togglePanelShaded("radar"))
        assertEquals(setOf("chat", "friends", "radar"), controller.shadedPanels.value)

        for (panelId in listOf("chat", "friends", "radar")) {
            val panel = requireNotNull(controller.layoutState.value.panels[panelId])
            assertTrue("$panelId should remain open", panel.open)
            assertEquals("$panelId should promote to FLOATING", LpDockSlot.FLOATING, panel.slot)
            assertTrue("$panelId should be shaded", panel.shaded)
            assertNull("$panelId must keep floatRectDp == null when unmoved", panel.floatRectDp)
            assertNull("$panelId must clear prevSlot", panel.prevSlot)
            assertNull("$panelId must clear prevFloatRectDp", panel.prevFloatRectDp)
            assertEquals("$panelId widthDp should use pack floating default", expectedW, panel.widthDp)
            assertEquals("$panelId heightDp should use pack floating default", expectedH, panel.heightDp)
            assertEquals("FLOATING", stored["layout.pack.polished.panel.$panelId.slot"])
            assertEquals("true", stored["layout.pack.polished.panel.$panelId.shaded"])
            assertNull(stored["layout.pack.polished.panel.$panelId.floatXdp"])
        }

        // Restart and reloadFromStore restore shaded == true, FLOATING slot, and floatRectDp == null.
        val restarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = { stored = it },
            initialViewport = desktop,
        )
        assertEquals(setOf("chat", "friends", "radar"), restarted.shadedPanels.value)
        for (panelId in listOf("chat", "friends", "radar")) {
            val panel = requireNotNull(restarted.layoutState.value.panels[panelId])
            assertTrue(panel.shaded)
            assertEquals(LpDockSlot.FLOATING, panel.slot)
            assertNull(panel.floatRectDp)
        }

        val _ = restarted.reloadFromStore(packKey = "polished", paletteKey = "ink")
        assertEquals(setOf("chat", "friends", "radar"), restarted.shadedPanels.value)
        for (panelId in listOf("chat", "friends", "radar")) {
            val panel = requireNotNull(restarted.layoutState.value.panels[panelId])
            assertTrue(panel.shaded)
            assertEquals(LpDockSlot.FLOATING, panel.slot)
            assertNull(panel.floatRectDp)
        }

        // Second togglePanelShaded unshades, removes from shadedPanels, and preserves floatRectDp == null.
        assertFalse(restarted.togglePanelShaded("chat"))
        assertEquals(setOf("friends", "radar"), restarted.shadedPanels.value)
        val unshadedChat = requireNotNull(restarted.layoutState.value.panels["chat"])
        assertFalse(unshadedChat.shaded)
        assertEquals(LpDockSlot.FLOATING, unshadedChat.slot)
        assertNull(unshadedChat.floatRectDp)

        // dockPanel on a previously shaded default panel moves it to the dock slot and clears shaded.
        val _ = restarted.dockPanel("radar", LpDockSlot.RIGHT)
        val dockedRadar = requireNotNull(restarted.layoutState.value.panels["radar"])
        assertEquals(LpDockSlot.RIGHT, dockedRadar.slot)
        assertFalse(dockedRadar.shaded)
        assertFalse(restarted.isPanelShaded("radar"))
    }

    @Test
    fun shadingRejectsWorld3dClosedPanelsAndUnshadingNonFloatingPanelsWithoutMutatingSlot() {
        var stored = emptyMap<String, String>()
        var writes = 0
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { stored },
            saveOverrides = {
                stored = it
                writes++
            },
            initialViewport = desktop,
        )

        // world_3d and closed panels cannot be shaded and do not mutate state.
        assertFalse(controller.setPanelShaded("world_3d", true))
        assertFalse(controller.togglePanelShaded("world_3d"))
        assertEquals(LpDockSlot.BASE, controller.layoutState.value.panels["world_3d"]?.slot)

        assertFalse(controller.setPanelShaded("inventory", true))
        assertFalse(controller.togglePanelShaded("map"))
        assertFalse(controller.layoutState.value.panels["inventory"]?.open == true)
        assertFalse(controller.layoutState.value.panels["map"]?.open == true)

        // Unshading a non-floating default-open panel returns false without changing its docked slot.
        assertFalse(controller.setPanelShaded("friends", false))
        assertEquals(LpDockSlot.LEFT, controller.layoutState.value.panels["friends"]?.slot)
        assertFalse(controller.isPanelShaded("friends"))
        assertEquals(0, writes)

        // Opening a docked panel in another mode and then shading promotes it to FLOATING without a synthetic rect.
        val _ = controller.setPanelVisible("inventory", true)
        assertEquals(LpDockSlot.RIGHT, controller.layoutState.value.panels["inventory"]?.slot)
        assertTrue(controller.togglePanelShaded("inventory"))
        val shadedInventory = requireNotNull(controller.layoutState.value.panels["inventory"])
        assertEquals(LpDockSlot.FLOATING, shadedInventory.slot)
        assertTrue(shadedInventory.shaded)
        assertNull(shadedInventory.floatRectDp)
        assertTrue(controller.isPanelShaded("inventory"))
    }
}
