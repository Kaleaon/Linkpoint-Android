package app.linkpoint.viewer.layout

import android.content.SharedPreferences
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.layoutPackOverrides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class LayoutTestSharedPreferences : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = value
            }
        }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) {
                removals += key
            } else {
                removals -= key
                staged[key] = values.toSet()
            }
        }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            removals -= key
            staged[key] = value
        }
        override fun remove(key: String): SharedPreferences.Editor = apply {
            staged.remove(key)
            removals += key
        }
        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
            staged.clear()
            removals.clear()
        }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clearAll) data.clear()
            for (k in removals) data.remove(k)
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class LayoutPackStateControllerTest {

    @Test
    fun switchPackPersistsMergeSavePerPackAndRestoresAcrossRestart() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val viewport = LpViewport(1280, 800)

        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = viewport,
        )

        // Customize HUD panels in "polished": open inventory and close radar.
        controller.setPanelVisible("inventory", true)
        controller.setPanelVisible("radar", false)
        assertTrue(controller.layoutState.value.panels["inventory"]?.open == true)
        assertFalse(controller.layoutState.value.panels["radar"]?.open == true)

        // Switch to "lcars": should load lcars defaults (radar open, inventory closed).
        val toLcars = controller.switchPack("lcars", "ink")
        assertTrue(toLcars.switched)
        assertEquals("lcars", controller.layoutState.value.packKey)
        assertTrue(controller.layoutState.value.panels["radar"]?.open == true)
        assertFalse(controller.layoutState.value.panels["inventory"]?.open == true)

        // Customize "lcars": open map and close friends.
        controller.setPanelVisible("map", true)
        controller.setPanelVisible("friends", false)

        // Switch back to "polished": polished's overrides must be restored intact.
        val backToPolished = controller.switchPack("polished", "ink")
        assertTrue(backToPolished.switched)
        assertEquals("polished", controller.layoutState.value.packKey)
        assertTrue(controller.layoutState.value.panels["inventory"]?.open == true)
        assertFalse(controller.layoutState.value.panels["radar"]?.open == true)
        assertFalse(controller.layoutState.value.panels["map"]?.open == true)

        // Simulate app restart with fresh Prefs and fresh LayoutPackStateController.
        val restartedPrefs = Prefs(sp)
        val restarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { restartedPrefs.layoutPackOverrides },
            saveOverrides = { restartedPrefs.layoutPackOverrides = it },
            initialViewport = viewport,
        )
        assertTrue(restarted.layoutState.value.panels["inventory"]?.open == true)
        assertFalse(restarted.layoutState.value.panels["radar"]?.open == true)

        // Switching to "lcars" after restart restores lcars' persisted panel overrides.
        restarted.switchPack("lcars", "ink")
        assertTrue(restarted.layoutState.value.panels["map"]?.open == true)
        assertFalse(restarted.layoutState.value.panels["friends"]?.open == true)
    }

    @Test
    fun zenAndPaletteCarryAcrossSwitchAndPersist() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val viewport = LpViewport(1280, 800)

        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "amber",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = viewport,
        )

        controller.setZen(true)
        assertTrue(controller.layoutState.value.zen)

        val outcome = controller.switchPack("terminal", "amber")
        assertTrue(outcome.switched)
        assertEquals("terminal", controller.layoutState.value.packKey)
        assertEquals("amber", controller.layoutState.value.paletteKey)
        assertTrue(controller.layoutState.value.zen)
        assertTrue(outcome.note.contains("applies when Zen is off"))

        // Verify persisted map carries zen=true and paletteKey=amber.
        assertEquals("true", Prefs(sp).layoutPackOverrides["layout.zen"])
        assertEquals("amber", Prefs(sp).layoutPackOverrides["layout.paletteKey"])

        // Simulate cold restart and verify Zen mode is restored without being overwritten.
        val restartedPrefs = Prefs(sp)
        val restarted = LayoutPackStateController(
            initialPackKey = "terminal",
            initialPaletteKey = "amber",
            loadOverrides = { restartedPrefs.layoutPackOverrides },
            saveOverrides = { restartedPrefs.layoutPackOverrides = it },
            initialViewport = viewport,
        )
        assertTrue(restarted.layoutState.value.zen)

        // Verify settings backup export/import + reloadFromStore preserves layout.zen=true.
        val backup = restartedPrefs.exportSettingsBackup(appVersion = "test")
        val targetSp = LayoutTestSharedPreferences()
        val targetPrefs = Prefs(targetSp)
        val _ = targetPrefs.importSettingsBackup(
            document = backup,
            selectedCategories = setOf(app.linkpoint.viewer.data.SettingsCategory.APPEARANCE_UI),
            syncActiveGridCacheKey = false,
        )
        val restoredController = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { targetPrefs.layoutPackOverrides },
            saveOverrides = { targetPrefs.layoutPackOverrides = it },
            initialViewport = viewport,
        )
        val reloaded = restoredController.reloadFromStore("terminal", "amber")
        assertTrue(reloaded.zen)
        assertTrue(restoredController.layoutState.value.zen)
    }

    @Test
    fun nonBridgePacksPersistIsolatedOverridesWithoutMutatingPolished() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val viewport = LpViewport(1280, 800)

        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = viewport,
        )

        // Leave polished with default open panels (inventory closed, friends open, radar open).
        assertFalse(controller.layoutState.value.panels["inventory"]?.open == true)
        assertTrue(controller.layoutState.value.panels["friends"]?.open == true)

        // Switch to orbital and open inventory.
        val toOrbital = controller.switchPack("orbital", "ink")
        assertTrue(toOrbital.switched)
        assertEquals("orbital", controller.layoutState.value.packKey)
        controller.setPanelVisible("inventory", true)
        assertTrue(controller.layoutState.value.panels["inventory"]?.open == true)

        // Switch to winamp and close friends.
        val toWinamp = controller.switchPack("winamp", "ink")
        assertTrue(toWinamp.switched)
        assertEquals("winamp", controller.layoutState.value.packKey)
        assertFalse(controller.layoutState.value.panels["inventory"]?.open == true)
        controller.setPanelVisible("friends", false)
        assertFalse(controller.layoutState.value.panels["friends"]?.open == true)

        // Switch to compact and open map.
        val toCompact = controller.switchPack("compact", "ink")
        assertTrue(toCompact.switched)
        assertEquals("compact", controller.layoutState.value.packKey)
        controller.setPanelVisible("map", true)

        // Switch to stargate and close radar.
        val toStargate = controller.switchPack("stargate", "ink")
        assertTrue(toStargate.switched)
        assertEquals("stargate", controller.layoutState.value.packKey)
        controller.setPanelVisible("radar", false)

        // Verify orbital restores open inventory without affecting winamp or polished.
        val backToOrbital = controller.switchPack("orbital", "ink")
        assertTrue(backToOrbital.switched)
        assertEquals("orbital", controller.layoutState.value.packKey)
        assertTrue(controller.layoutState.value.panels["inventory"]?.open == true)
        assertTrue(controller.layoutState.value.panels["friends"]?.open == true)
        assertFalse(controller.layoutState.value.panels["map"]?.open == true)

        // Verify polished overrides remain untouched.
        val backToPolished = controller.switchPack("polished", "ink")
        assertTrue(backToPolished.switched)
        assertEquals("polished", controller.layoutState.value.packKey)
        assertFalse(controller.layoutState.value.panels["inventory"]?.open == true)
        assertTrue(controller.layoutState.value.panels["friends"]?.open == true)
        assertTrue(controller.layoutState.value.panels["radar"]?.open == true)
        assertFalse(controller.layoutState.value.panels["map"]?.open == true)

        val stored = Prefs(sp).layoutPackOverrides
        assertEquals("true", stored["layout.pack.orbital.panel.inventory.open"])
        assertEquals("false", stored["layout.pack.winamp.panel.friends.open"])
        assertEquals("true", stored["layout.pack.compact.panel.map.open"])
        assertEquals("false", stored["layout.pack.stargate.panel.radar.open"])
        assertEquals("false", stored["layout.pack.polished.panel.inventory.open"])
        assertEquals("true", stored["layout.pack.polished.panel.friends.open"])
    }

    @Test
    fun canonicalAliasResolvesToTargetPackNamespaceAndRestoresAcrossRestart() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val viewport = LpViewport(1280, 800)

        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = viewport,
        )

        val outcome = controller.switchPack("modern_glass", "ink")
        assertTrue(outcome.switched)
        assertEquals("liquid_glass", controller.layoutState.value.packKey)
        assertFalse("Canonical alias must not report unknown fallback", outcome.note.contains("unknown pack"))

        controller.setPanelVisible("inventory", true)
        assertEquals("true", Prefs(sp).layoutPackOverrides["layout.pack.liquid_glass.panel.inventory.open"])

        val restarted = LayoutPackStateController(
            initialPackKey = "modern_glass",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
            initialViewport = viewport,
        )
        assertEquals("liquid_glass", restarted.layoutState.value.packKey)
        assertTrue(restarted.layoutState.value.panels["inventory"]?.open == true)
    }

    @Test
    fun floatingWindowApisEnforceMinSizeClampViewportPersistAndTrackZOrder() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = LpViewport(1440, 900),
        )

        // Minimum size enforcement (216x96dp) and viewport clamping.
        val tinyRect = LpRect(xDp = 1400, yDp = 880, widthDp = 100, heightDp = 40)
        controller.floatPanel("inventory", tinyRect)
        val invRect = controller.layoutState.value.panels["inventory"]?.floatRectDp
        assertEquals(LpRect(xDp = 1440 - 216, yDp = 900 - 96, widthDp = 216, heightDp = 96), invRect)
        assertEquals(LpDockSlot.FLOATING, controller.layoutState.value.panels["inventory"]?.slot)

        // Float map and verify z-order raises above inventory, then focus inventory to raise it back.
        controller.floatPanel("map", LpRect(200, 120, 460, 380))
        val mapStackBefore = controller.layoutState.value.panels["map"]!!.stackIndex
        val invStackBefore = controller.layoutState.value.panels["inventory"]!!.stackIndex
        assertTrue("Newly floated map should be above inventory", mapStackBefore > invStackBefore)

        controller.focusPanel("inventory")
        val invStackAfter = controller.layoutState.value.panels["inventory"]!!.stackIndex
        assertTrue("Focusing inventory should raise stackIndex above map", invStackAfter > mapStackBefore)

        // Viewport resize re-clamps floating rectangles inside the smaller bounds.
        controller.updateViewport(LpViewport(1000, 700))
        val clampedInv = controller.layoutState.value.panels["inventory"]!!.floatRectDp!!
        assertTrue(clampedInv.xDp + clampedInv.widthDp <= 1000)
        assertTrue(clampedInv.yDp + clampedInv.heightDp <= 700)

        // Minimise keeps floatRectDp saved; unminimise restores and focuses.
        controller.minimisePanel("map")
        assertTrue(controller.layoutState.value.panels["map"]?.minimised == true)
        assertEquals(LpRect(200, 120, 460, 380), controller.layoutState.value.panels["map"]?.floatRectDp)
        controller.unminimisePanel("map")
        assertFalse(controller.layoutState.value.panels["map"]?.minimised == true)
        assertTrue(
            controller.layoutState.value.panels["map"]!!.stackIndex >
                controller.layoutState.value.panels["inventory"]!!.stackIndex,
        )

        // Shade toggles independently of minimised and clears on close/dock.
        assertTrue(controller.togglePanelShaded("map"))
        assertTrue(controller.isPanelShaded("map"))
        assertFalse(controller.togglePanelShaded("map"))
        assertFalse(controller.isPanelShaded("map"))
        assertTrue(controller.setPanelShaded("map", true))
        controller.closePanel("map")
        assertFalse(controller.layoutState.value.panels["map"]?.open == true)
        assertFalse(controller.isPanelShaded("map"))

        // Dock discards floating rect cleanly.
        controller.dockPanel("inventory", LpDockSlot.RIGHT)
        assertEquals(LpDockSlot.RIGHT, controller.layoutState.value.panels["inventory"]?.slot)
        assertEquals(null, controller.layoutState.value.panels["inventory"]?.floatRectDp)

        // Persistence across restart for a floating panel.
        controller.floatPanel("radar", LpRect(120, 80, 360, 320))
        val restarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
            initialViewport = LpViewport(1000, 700),
        )
        assertEquals(LpDockSlot.FLOATING, restarted.layoutState.value.panels["radar"]?.slot)
        assertEquals(LpRect(120, 80, 360, 320), restarted.layoutState.value.panels["radar"]?.floatRectDp)
    }

    @Test
    fun openNewInventoryFloaterSpawnsUpToCapCleansUpOnCloseAndIsNotPersisted() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = LpViewport(1280, 800),
        )

        // Ensure primary inventory starts closed.
        controller.closePanel(LpLayoutModel.INVENTORY_PANEL_ID)
        assertFalse(controller.layoutState.value.panels[LpLayoutModel.INVENTORY_PANEL_ID]?.open == true)

        // First call floats primary "inventory".
        assertEquals(LpLayoutModel.INVENTORY_PANEL_ID, controller.openNewInventoryFloater())
        assertEquals(LpLayoutModel.secondaryInventoryPanelId(2), controller.openNewInventoryFloater())
        assertEquals(LpLayoutModel.secondaryInventoryPanelId(3), controller.openNewInventoryFloater())
        assertEquals(LpLayoutModel.secondaryInventoryPanelId(4), controller.openNewInventoryFloater())
        // 5th call hits MAX_INVENTORY_FLOATERS = 4 cap and returns null.
        assertEquals(null, controller.openNewInventoryFloater())

        val openIds = LpLayoutModel.openInventoryFloaterIds(controller.layoutState.value)
        assertEquals(
            listOf("inventory", "inventory#2", "inventory#3", "inventory#4"),
            openIds,
        )

        // Unmoved primary and secondary inventory floaters leave floatRectDp as null so
        // DesktopFloatersHost.resolveDesktopFloaterRect owns default quadrant and offset placement.
        assertEquals(null, controller.layoutState.value.panels["inventory"]?.floatRectDp)
        assertEquals(null, controller.layoutState.value.panels["inventory#2"]?.floatRectDp)
        assertEquals(null, controller.layoutState.value.panels["inventory#3"]?.floatRectDp)
        assertEquals(null, controller.layoutState.value.panels["inventory#4"]?.floatRectDp)

        // Secondary panels must never be serialized into layout properties or persisted overrides.
        val props = LpLayoutModel.toProperties(controller.layoutState.value)
        assertFalse(props.keys.any { it.contains("inventory#") })
        assertFalse(prefs.layoutPackOverrides.contains("inventory#"))

        // Closing a secondary floater removes it completely from panels, leaving primary intact.
        controller.closePanel("inventory#2")
        assertFalse(controller.layoutState.value.panels.containsKey("inventory#2"))
        assertTrue(controller.layoutState.value.panels["inventory"]?.open == true)

        // Closing all inventory floaters closes primary and removes all secondaries.
        controller.closeAllInventoryFloaters()
        assertFalse(controller.layoutState.value.panels["inventory"]?.open == true)
        assertTrue(controller.layoutState.value.panels.keys.none { LpLayoutModel.isSecondaryInventoryPanelId(it) })
    }

    @Test
    fun openNewInventoryFloaterSpawnsSecondaryWhenPrimaryIsOpenInDefaultRightSlot() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = LpViewport(1280, 800),
        )

        // Open primary inventory in its default RIGHT dock slot.
        controller.closePanel(LpLayoutModel.INVENTORY_PANEL_ID)
        val openedState = controller.setPanelVisible(LpLayoutModel.INVENTORY_PANEL_ID, true)
        val primaryPanel = openedState.panels[LpLayoutModel.INVENTORY_PANEL_ID]
        assertTrue(primaryPanel?.open == true)
        assertEquals(LpDockSlot.RIGHT, primaryPanel?.slot)
        assertEquals(
            listOf(LpLayoutModel.INVENTORY_PANEL_ID),
            LpLayoutModel.openInventoryFloaterIds(controller.layoutState.value),
        )

        // First call spawns inventory#2 immediately rather than re-floating primary inventory.
        assertEquals(LpLayoutModel.secondaryInventoryPanelId(2), controller.openNewInventoryFloater())
        assertEquals(
            listOf("inventory", "inventory#2"),
            LpLayoutModel.openInventoryFloaterIds(controller.layoutState.value),
        )
        assertEquals(LpDockSlot.RIGHT, controller.layoutState.value.panels["inventory"]?.slot)
        assertEquals(LpDockSlot.FLOATING, controller.layoutState.value.panels["inventory#2"]?.slot)

        // Remaining calls still honor MAX_INVENTORY_FLOATERS = 4 and never persist secondary panels.
        assertEquals(LpLayoutModel.secondaryInventoryPanelId(3), controller.openNewInventoryFloater())
        assertEquals(LpLayoutModel.secondaryInventoryPanelId(4), controller.openNewInventoryFloater())
        assertEquals(null, controller.openNewInventoryFloater())
        assertEquals(
            listOf("inventory", "inventory#2", "inventory#3", "inventory#4"),
            LpLayoutModel.openInventoryFloaterIds(controller.layoutState.value),
        )
        assertFalse(prefs.layoutPackOverrides.keys.any { it.contains("inventory#") })
    }

    @Test
    fun shadedClampAndEnforceFloaterRectUseHeaderHeightWhilePreservingUnshadedHeight() {
        val viewport = LpViewport(1280, 820)
        val lowerRect = LpRect(xDp = 120, yDp = 794, widthDp = 420, heightDp = 440)

        // LpLayoutModel.clampFloatRect clamps yDp against effectiveHeightDp while keeping heightDp intact.
        val clampedModel = LpLayoutModel.clampFloatRect(lowerRect, viewport, effectiveHeightDp = 26)
        assertEquals(LpRect(xDp = 120, yDp = 794, widthDp = 420, heightDp = 440), clampedModel)

        val pastBottomModel = LpLayoutModel.clampFloatRect(
            lowerRect.copy(yDp = 815),
            viewport,
            effectiveHeightDp = 26,
        )
        assertEquals(794, pastBottomModel.yDp)
        assertEquals(440, pastBottomModel.heightDp)

        // enforceFloaterRect with shaded=true allows yDp down to viewport.height - headerHeightDp
        // while enforcing MIN_FLOATER_HEIGHT_DP on the stored unshaded height.
        val shadedShort = LayoutPackStateController.enforceFloaterRect(
            rect = LpRect(xDp = 120, yDp = 805, widthDp = 300, heightDp = 40),
            viewport = viewport,
            shaded = true,
            headerHeightDp = 28,
        )
        assertEquals(820 - 28, shadedShort.yDp)
        assertEquals(LayoutPackStateController.MIN_FLOATER_HEIGHT_DP, shadedShort.heightDp)

        // Very small viewports never produce negative vertical bounds.
        val tinyViewport = LpViewport(widthDp = 300, heightDp = 20)
        val tinyClamped = LayoutPackStateController.enforceFloaterRect(
            rect = LpRect(xDp = 40, yDp = 100, widthDp = 240, heightDp = 200),
            viewport = tinyViewport,
            shaded = true,
            headerHeightDp = 28,
        )
        assertEquals(0, tinyClamped.yDp)
        assertEquals(20, tinyClamped.heightDp)
    }

    @Test
    fun shadedFloaterPersistsInLowerWorkspaceSurvivesViewportUpdateAndReclampsOnUnshade() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = LpViewport(1280, 820),
        )

        val _ = controller.floatPanel("inventory", LpRect(100, 100, 420, 440))
        assertTrue(controller.togglePanelShaded("inventory"))

        // Dragging shaded floater into the lower workspace (past unshaded ceiling 820 - 440 = 380).
        val _ = controller.floatPanel("inventory", LpRect(100, 760, 420, 440), headerHeightDp = 26)
        assertEquals(
            LpRect(100, 760, 420, 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )

        // Shrinking viewport preserves lower-workspace placement up to viewport.height - headerHeightDp.
        val _ = controller.updateViewport(LpViewport(1280, 780), headerHeightDp = 26)
        assertEquals(
            LpRect(100, 780 - 26, 420, 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )

        // Unshading via togglePanelShaded shifts the expanded window upward inside the safe viewport.
        assertFalse(controller.togglePanelShaded("inventory"))
        assertEquals(
            LpRect(100, 780 - 440, 420, 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )

        // Unshading via setPanelShaded(false) also re-clamps upward.
        assertTrue(controller.setPanelShaded("inventory", true))
        val _ = controller.floatPanel("inventory", LpRect(100, 700, 420, 440), headerHeightDp = 26)
        assertEquals(700, controller.layoutState.value.panels["inventory"]?.floatRectDp?.yDp)
        assertFalse(controller.setPanelShaded("inventory", false))
        assertEquals(
            LpRect(100, 780 - 440, 420, 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )
    }

    @Test
    fun transientFloatPanelUpdatesInMemoryWithoutPersistingUntilCommit() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        var loadCount = 0
        var saveCount = 0
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = {
                loadCount += 1
                prefs.layoutPackOverrides
            },
            saveOverrides = {
                saveCount += 1
                prefs.layoutPackOverrides = it
            },
            initialViewport = LpViewport(1440, 900),
        )

        // Establish initial floated panel on the persisted path, then reset counters.
        controller.floatPanel("friends", LpRect(40, 40, 320, 260))
        loadCount = 0
        saveCount = 0

        // Repeated transient updates modify layoutState in memory with zero persistence I/O.
        for (step in 1..10) {
            val expected = LpRect(40 + step * 5, 40 + step * 3, 320 + step * 2, 260 + step)
            controller.floatPanel("friends", expected, persist = false)
            assertEquals(expected, controller.layoutState.value.panels["friends"]?.floatRectDp)
            assertEquals("Transient floatPanel must not read overrides", 0, loadCount)
            assertEquals("Transient floatPanel must not write overrides", 0, saveCount)
        }

        // Clamping and minimum-size rules still apply on transient steps without persistence I/O.
        controller.floatPanel("friends", LpRect(1400, 880, 100, 40), persist = false)
        val finalClamped = LpRect(
            xDp = 1440 - LayoutPackStateController.MIN_FLOATER_WIDTH_DP,
            yDp = 900 - LayoutPackStateController.MIN_FLOATER_HEIGHT_DP,
            widthDp = LayoutPackStateController.MIN_FLOATER_WIDTH_DP,
            heightDp = LayoutPackStateController.MIN_FLOATER_HEIGHT_DP,
        )
        assertEquals(finalClamped, controller.layoutState.value.panels["friends"]?.floatRectDp)
        assertEquals(0, loadCount)
        assertEquals(0, saveCount)

        // commitLayoutState persists once with the final rectangle.
        controller.commitLayoutState()
        assertEquals(1, loadCount)
        assertEquals(1, saveCount)

        // Subsequent commitLayoutState when clean is a no-op.
        controller.commitLayoutState()
        assertEquals(1, loadCount)
        assertEquals(1, saveCount)

        // Restarting from Prefs restores the committed final rectangle.
        val restarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
            initialViewport = LpViewport(1440, 900),
        )
        assertEquals(finalClamped, restarted.layoutState.value.panels["friends"]?.floatRectDp)
    }

    @Test
    fun commitLayoutStateIsNoOpWhenCleanAndClearedBySwitchPackReloadViewportAndPersistedUpdate() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        var loadCount = 0
        var saveCount = 0
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = {
                loadCount += 1
                prefs.layoutPackOverrides
            },
            saveOverrides = {
                saveCount += 1
                prefs.layoutPackOverrides = it
            },
            initialViewport = LpViewport(1440, 900),
        )

        // Clean commit is a no-op.
        loadCount = 0
        saveCount = 0
        controller.commitLayoutState()
        assertEquals(0, loadCount)
        assertEquals(0, saveCount)

        // Establish a persisted lcars override so we can verify other packs are never clobbered.
        controller.switchPack("lcars", "ink")
        controller.floatPanel("map", LpRect(150, 90, 420, 320))
        controller.switchPack("polished", "ink")

        // Dirty transient edit in polished, then switchPack to lcars: polished's edit persists safely.
        val polishedTransientRect = LpRect(220, 140, 340, 280)
        controller.floatPanel("friends", polishedTransientRect, persist = false)
        controller.switchPack("lcars", "ink")
        assertEquals(LpRect(150, 90, 420, 320), controller.layoutState.value.panels["map"]?.floatRectDp)

        // Dirty flag was cleared by switchPack, so commitLayoutState is a no-op.
        loadCount = 0
        saveCount = 0
        controller.commitLayoutState()
        assertEquals(0, loadCount)
        assertEquals(0, saveCount)

        // Switching back to polished confirms its dirty transient rect was preserved without clobbering lcars.
        controller.switchPack("polished", "ink")
        assertEquals(polishedTransientRect, controller.layoutState.value.panels["friends"]?.floatRectDp)

        // Dirty transient edit followed by reloadFromStore discards transient edit and clears dirty flag.
        controller.floatPanel("friends", LpRect(500, 300, 340, 280), persist = false)
        controller.reloadFromStore("polished", "ink")
        assertEquals(polishedTransientRect, controller.layoutState.value.panels["friends"]?.floatRectDp)
        loadCount = 0
        saveCount = 0
        controller.commitLayoutState()
        assertEquals(0, loadCount)
        assertEquals(0, saveCount)

        // Dirty transient edit followed by viewport shrink that re-clamps must NOT persist or clear dirty flag.
        loadCount = 0
        saveCount = 0
        controller.floatPanel("friends", LpRect(1050, 580, 340, 280), persist = false)
        controller.updateViewport(LpViewport(1000, 600))
        val clampedByViewport = controller.layoutState.value.panels["friends"]!!.floatRectDp!!
        assertTrue(clampedByViewport.xDp + clampedByViewport.widthDp <= 1000)
        assertTrue(clampedByViewport.yDp + clampedByViewport.heightDp <= 600)
        assertEquals("updateViewport must not read overrides once measured", 0, loadCount)
        assertEquals("updateViewport must not write overrides on transient clamp", 0, saveCount)
        controller.commitLayoutState()
        assertEquals("Dirty transient drag must remain pending until commitLayoutState", 1, loadCount)
        assertEquals("commitLayoutState must flush pending transient drag once", 1, saveCount)
        assertEquals(
            "1050",
            Prefs(sp).layoutPackOverrides["layout.pack.polished.panel.friends.floatXdp"],
        )
        controller.commitLayoutState()
        assertEquals(1, loadCount)
        assertEquals(1, saveCount)

        // Dirty transient edit followed by a persisted updateState (even a no-op focus) flushes and clears dirty flag.
        val beforeFocusRect = LpRect(100, 100, 340, 280)
        controller.floatPanel("friends", beforeFocusRect, persist = false)
        loadCount = 0
        saveCount = 0
        controller.focusPanel("friends")
        assertEquals(1, saveCount)
        controller.commitLayoutState()
        assertEquals(1, saveCount)
        assertEquals(
            "100",
            Prefs(sp).layoutPackOverrides["layout.pack.polished.panel.friends.floatXdp"],
        )
    }

    @Test
    fun coldStartWithoutInitialViewportRestoresDesktopFloatersAndRightDockOnFirstUpdateViewport() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val desktopViewport = LpViewport(1440, 828)

        // Author and persist a desktop layout with multiple floaters and a RIGHT-docked radar panel.
        val author = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = desktopViewport,
        )
        val savedInventoryRect = LpRect(xDp = 920, yDp = 340, widthDp = 440, heightDp = 380)
        val savedMapRect = LpRect(xDp = 180, yDp = 90, widthDp = 480, heightDp = 360)
        author.floatPanel("inventory", savedInventoryRect)
        author.floatPanel("map", savedMapRect)
        author.dockPanel("radar", LpDockSlot.RIGHT)
        val savedRadarWidth = author.layoutState.value.panels["radar"]!!.widthDp
        val persistedBeforeRestart = Prefs(sp).layoutPackOverrides

        // Cold start without initialViewport (matches ViewerHost construction).
        var saveCount = 0
        val coldStarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = {
                saveCount += 1
                Prefs(sp).layoutPackOverrides = it
            },
        )

        // First measured viewport arrives from DesktopFloatersHost.
        val restored = coldStarted.updateViewport(desktopViewport)
        assertEquals("Cold-start viewport measurement must not overwrite stored overrides", 0, saveCount)
        assertEquals(persistedBeforeRestart, Prefs(sp).layoutPackOverrides)
        assertEquals(LpDockSlot.FLOATING, restored.panels["inventory"]?.slot)
        assertEquals(savedInventoryRect, restored.panels["inventory"]?.floatRectDp)
        assertEquals(LpDockSlot.FLOATING, restored.panels["map"]?.slot)
        assertEquals(savedMapRect, restored.panels["map"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, restored.panels["radar"]?.slot)
        assertEquals(savedRadarWidth, restored.panels["radar"]?.widthDp)
    }

    @Test
    fun transientShrinkAndExpandRestoresCanonicalDesktopRectsWithZeroSaves() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        var saveCount = 0
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = {
                saveCount += 1
                prefs.layoutPackOverrides = it
            },
            initialViewport = LpViewport(1440, 900),
        )

        val inventoryRect = LpRect(xDp = 900, yDp = 420, widthDp = 460, heightDp = 380)
        val mapRect = LpRect(xDp = 160, yDp = 120, widthDp = 500, heightDp = 360)
        controller.floatPanel("inventory", inventoryRect)
        controller.floatPanel("map", mapRect)
        val persistedBeforeShrink = Prefs(sp).layoutPackOverrides
        saveCount = 0

        // Shrink to narrow phone viewport: visible rects clamp inside 412x915 with zero writes.
        val shrunk = controller.updateViewport(LpViewport(412, 915))
        assertEquals(0, saveCount)
        assertEquals(persistedBeforeShrink, Prefs(sp).layoutPackOverrides)
        val shrunkInv = shrunk.panels["inventory"]!!.floatRectDp!!
        val shrunkMap = shrunk.panels["map"]!!.floatRectDp!!
        assertTrue(shrunkInv.xDp + shrunkInv.widthDp <= 412)
        assertTrue(shrunkInv.yDp + shrunkInv.heightDp <= 915)
        assertTrue(shrunkMap.xDp + shrunkMap.widthDp <= 412)
        assertTrue(shrunkMap.yDp + shrunkMap.heightDp <= 915)

        // Expand back to 1440x900: exact original desktop rects return with zero writes.
        val expanded = controller.updateViewport(LpViewport(1440, 900))
        assertEquals(0, saveCount)
        assertEquals(inventoryRect, expanded.panels["inventory"]?.floatRectDp)
        assertEquals(mapRect, expanded.panels["map"]?.floatRectDp)
    }

    @Test
    fun movingOneFloaterWhileShrunkPersistsEditedPanelWhilePreservingOtherCanonicalRects() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = LpViewport(1440, 900),
        )

        val canonicalInventoryRect = LpRect(xDp = 900, yDp = 420, widthDp = 440, heightDp = 360)
        val initialMapRect = LpRect(xDp = 160, yDp = 120, widthDp = 480, heightDp = 360)
        controller.floatPanel("inventory", canonicalInventoryRect)
        controller.floatPanel("map", initialMapRect)

        // Temporarily shrink viewport.
        controller.updateViewport(LpViewport(412, 915))

        // Deliberately move only the map floater while shrunk, then commit.
        val editedMapRect = LpRect(xDp = 24, yDp = 48, widthDp = 300, heightDp = 260)
        controller.floatPanel("map", editedMapRect, persist = false)
        controller.commitLayoutState()

        // Persisted overrides must hold map's new rect and inventory's canonical desktop rect.
        val stored = Prefs(sp).layoutPackOverrides
        assertEquals("24", stored["layout.pack.polished.panel.map.floatXdp"])
        assertEquals("48", stored["layout.pack.polished.panel.map.floatYdp"])
        assertEquals("300", stored["layout.pack.polished.panel.map.floatWidthDp"])
        assertEquals("260", stored["layout.pack.polished.panel.map.floatHeightDp"])
        assertEquals("900", stored["layout.pack.polished.panel.inventory.floatXdp"])
        assertEquals("420", stored["layout.pack.polished.panel.inventory.floatYdp"])
        assertEquals("440", stored["layout.pack.polished.panel.inventory.floatWidthDp"])
        assertEquals("360", stored["layout.pack.polished.panel.inventory.floatHeightDp"])

        // Expanding back restores inventory's canonical desktop rect while keeping map's edited rect.
        val expanded = controller.updateViewport(LpViewport(1440, 900))
        assertEquals(canonicalInventoryRect, expanded.panels["inventory"]?.floatRectDp)
        assertEquals(editedMapRect, expanded.panels["map"]?.floatRectDp)
    }

    @Test
    fun unshadingPanelWhileShrunkDoesNotCorruptOtherPanelsCanonicalRects() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = LpViewport(1440, 900),
        )

        val untouchedMapRect = LpRect(xDp = 900, yDp = 380, widthDp = 460, heightDp = 360)
        controller.floatPanel("map", untouchedMapRect)
        controller.floatPanel("inventory", LpRect(100, 100, 420, 440))
        assertTrue(controller.togglePanelShaded("inventory"))
        controller.floatPanel("inventory", LpRect(100, 760, 420, 440), headerHeightDp = 26)

        // Shrink viewport so map is transiently clamped and shaded inventory is near bottom.
        controller.updateViewport(LpViewport(600, 780), headerHeightDp = 26)
        assertTrue(controller.layoutState.value.panels["map"]!!.floatRectDp!!.xDp + 460 <= 600)

        // Unshading inventory shifts inventory upward without corrupting map's canonical rect.
        assertFalse(controller.togglePanelShaded("inventory"))
        assertEquals(
            LpRect(100, 780 - 440, 420, 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )
        assertEquals(
            "900",
            Prefs(sp).layoutPackOverrides["layout.pack.polished.panel.map.floatXdp"],
        )

        // Expanding back restores map to its exact canonical desktop rect.
        val expanded = controller.updateViewport(LpViewport(1440, 900))
        assertEquals(untouchedMapRect, expanded.panels["map"]?.floatRectDp)
    }

    @Test
    fun failedImmediatePersistenceDoesNotPublishAnUnsavedLayout() {
        var overrides = emptyMap<String, String>()
        var failSave = false
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { overrides },
            saveOverrides = {
                check(!failSave) { "simulated storage failure" }
                overrides = it
            },
            initialViewport = LpViewport(1440, 900),
        )
        val original = LpRect(40, 40, 320, 260)
        controller.floatPanel("friends", original)
        val saved = overrides
        val previousState = controller.layoutState.value
        val requested = LpRect(150, 120, 320, 260)

        failSave = true
        assertTrue(runCatching { controller.floatPanel("friends", requested) }.isFailure)
        assertEquals(previousState, controller.layoutState.value)
        assertEquals(saved, overrides)

        failSave = false
        controller.floatPanel("friends", requested)
        assertEquals(requested, controller.layoutState.value.panels["friends"]?.floatRectDp)
        assertEquals("150", overrides["layout.pack.polished.panel.friends.floatXdp"])
    }

    @Test
    fun failedImmediatePersistenceRetainsPendingTransientRectForCommit() {
        var overrides = emptyMap<String, String>()
        var failSave = false
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { overrides },
            saveOverrides = {
                check(!failSave) { "simulated storage failure" }
                overrides = it
            },
            initialViewport = LpViewport(1440, 900),
        )
        controller.floatPanel("friends", LpRect(40, 40, 320, 260))
        val pending = LpRect(100, 80, 320, 260)
        controller.floatPanel("friends", pending, persist = false)
        val pendingState = controller.layoutState.value

        failSave = true
        assertTrue(runCatching { controller.floatPanel("friends", LpRect(150, 120, 320, 260)) }.isFailure)
        assertEquals(pendingState, controller.layoutState.value)

        failSave = false
        controller.commitLayoutState()
        assertEquals("100", overrides["layout.pack.polished.panel.friends.floatXdp"])
    }

    @Test
    fun failedUpdateStatePersistencePreservesStateAndCanonicalFloatRects() {
        var overrides = emptyMap<String, String>()
        var failSave = false
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { overrides },
            saveOverrides = {
                check(!failSave) { "simulated storage failure" }
                overrides = it
            },
            initialViewport = LpViewport(1440, 900),
        )
        val canonicalRect = LpRect(900, 420, 440, 360)
        controller.floatPanel("friends", canonicalRect)
        controller.updateViewport(LpViewport(412, 915))
        val stateBeforeFailure = controller.layoutState.value
        val savedBeforeFailure = overrides

        failSave = true
        assertTrue(runCatching { controller.dockPanel("friends", LpDockSlot.RIGHT) }.isFailure)
        assertEquals(stateBeforeFailure, controller.layoutState.value)
        assertEquals(savedBeforeFailure, overrides)

        // Canonical desktop rect must remain intact after failed dockPanel persistence.
        val expanded = controller.updateViewport(LpViewport(1440, 900))
        assertEquals(canonicalRect, expanded.panels["friends"]?.floatRectDp)

        failSave = false
        controller.dockPanel("friends", LpDockSlot.RIGHT)
        assertEquals(LpDockSlot.RIGHT, controller.layoutState.value.panels["friends"]?.slot)
        assertEquals("RIGHT", overrides["layout.pack.polished.panel.friends.slot"])
    }

    @Test
    fun preMeasurementUpdateStatePreservesSavedDesktopFloatersAndRightDock() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val desktop = LpViewport(1440, 900)

        val author = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = desktop,
        )
        val savedInventoryRect = LpRect(xDp = 920, yDp = 340, widthDp = 440, heightDp = 380)
        val savedMapRect = LpRect(xDp = 180, yDp = 90, widthDp = 480, heightDp = 360)
        author.floatPanel("inventory", savedInventoryRect)
        author.floatPanel("map", savedMapRect)
        author.dockPanel("radar", LpDockSlot.RIGHT)
        val savedRadarWidth = author.layoutState.value.panels["radar"]!!.widthDp

        // Cold-start without initialViewport (matches ViewerHost startup).
        val coldStarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
        )

        // Persisted mutations before DesktopFloatersHost measures the viewport.
        coldStarted.updatePalette("amber")
        coldStarted.setZen(true)
        coldStarted.setPanelVisible("blacklist", true)

        val stored = Prefs(sp).layoutPackOverrides
        assertEquals("920", stored["layout.pack.polished.panel.inventory.floatXdp"])
        assertEquals("340", stored["layout.pack.polished.panel.inventory.floatYdp"])
        assertEquals("440", stored["layout.pack.polished.panel.inventory.floatWidthDp"])
        assertEquals("380", stored["layout.pack.polished.panel.inventory.floatHeightDp"])
        assertEquals("180", stored["layout.pack.polished.panel.map.floatXdp"])
        assertEquals("90", stored["layout.pack.polished.panel.map.floatYdp"])
        assertEquals("RIGHT", stored["layout.pack.polished.panel.radar.slot"])
        assertEquals(savedRadarWidth.toString(), stored["layout.pack.polished.panel.radar.widthDp"])
        assertEquals("true", stored["layout.pack.polished.panel.blacklist.open"])
        assertEquals("FLOATING", stored["layout.pack.polished.panel.blacklist.slot"])
        assertEquals("480", stored["layout.pack.polished.panel.blacklist.widthDp"])
        assertEquals("360", stored["layout.pack.polished.panel.blacklist.heightDp"])
        assertEquals(null, stored["layout.pack.polished.panel.blacklist.floatXdp"])
        assertEquals(null, stored["layout.pack.polished.panel.blacklist.floatYdp"])
        assertEquals(null, stored["layout.pack.polished.panel.blacklist.floatWidthDp"])
        assertEquals(null, stored["layout.pack.polished.panel.blacklist.floatHeightDp"])

        // When the desktop viewport later arrives, exact desktop geometry and settings appear.
        val restored = coldStarted.updateViewport(desktop)
        assertEquals("amber", restored.paletteKey)
        assertTrue(restored.zen)
        assertTrue(restored.panels["blacklist"]?.open == true)
        assertEquals(null, restored.panels["blacklist"]?.floatRectDp)
        assertEquals(480, restored.panels["blacklist"]?.widthDp)
        assertEquals(360, restored.panels["blacklist"]?.heightDp)
        assertEquals(
            LpRect(xDp = 480, yDp = 270, widthDp = 480, heightDp = 360),
            LpLayoutModel.panelRect(restored.copy(zen = false), LpLayoutModel.def("blacklist")!!),
        )
        assertEquals(LpDockSlot.FLOATING, restored.panels["inventory"]?.slot)
        assertEquals(savedInventoryRect, restored.panels["inventory"]?.floatRectDp)
        assertEquals(LpDockSlot.FLOATING, restored.panels["map"]?.slot)
        assertEquals(savedMapRect, restored.panels["map"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, restored.panels["radar"]?.slot)
        assertEquals(savedRadarWidth, restored.panels["radar"]?.widthDp)
    }

    @Test
    fun switchPackWhileUnmeasuredAndInNarrowViewportPreservesBothPacksDesktopGeometry() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val desktop = LpViewport(1440, 900)
        val narrow = LpViewport(600, 800)

        val author = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = desktop,
        )
        val polishedInventoryRect = LpRect(xDp = 920, yDp = 340, widthDp = 440, heightDp = 380)
        author.floatPanel("inventory", polishedInventoryRect)
        author.dockPanel("radar", LpDockSlot.RIGHT)
        val polishedRadarWidth = author.layoutState.value.panels["radar"]!!.widthDp

        author.switchPack("lcars", "ink")
        val lcarsMapRect = LpRect(xDp = 860, yDp = 260, widthDp = 480, heightDp = 360)
        author.floatPanel("map", lcarsMapRect)
        author.dockPanel("objects", LpDockSlot.RIGHT)
        val lcarsObjectsWidth = author.layoutState.value.panels["objects"]!!.widthDp
        author.switchPack("polished", "ink")

        // 1. Switch packs on cold start before viewport measurement (unmeasured 412x915).
        val unmeasured = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
        )
        val switchedUnmeasured = unmeasured.switchPack("lcars", "ink")
        assertTrue(switchedUnmeasured.switched)
        assertEquals(LpDockSlot.FLOATING, switchedUnmeasured.state.panels["objects"]?.slot)
        assertTrue(switchedUnmeasured.state.panels["map"]!!.floatRectDp!!.xDp + switchedUnmeasured.state.panels["map"]!!.floatRectDp!!.widthDp <= 412)

        val expandedAfterUnmeasured = unmeasured.updateViewport(desktop)
        assertEquals(lcarsMapRect, expandedAfterUnmeasured.panels["map"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, expandedAfterUnmeasured.panels["objects"]?.slot)
        assertEquals(lcarsObjectsWidth, expandedAfterUnmeasured.panels["objects"]?.widthDp)

        val backToPolishedDesktop = unmeasured.switchPack("polished", "ink")
        assertEquals(polishedInventoryRect, backToPolishedDesktop.state.panels["inventory"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, backToPolishedDesktop.state.panels["radar"]?.slot)
        assertEquals(polishedRadarWidth, backToPolishedDesktop.state.panels["radar"]?.widthDp)

        // 2. Shrink desktop window below 720dp, switch packs, and expand back to 1440x900.
        unmeasured.updateViewport(narrow)
        val switchedNarrow = unmeasured.switchPack("lcars", "ink")
        assertTrue(switchedNarrow.switched)
        assertEquals(LpDockSlot.FLOATING, switchedNarrow.state.panels["objects"]?.slot)
        assertTrue(switchedNarrow.state.panels["map"]!!.floatRectDp!!.xDp + switchedNarrow.state.panels["map"]!!.floatRectDp!!.widthDp <= narrow.width)

        val expandedAfterNarrow = unmeasured.updateViewport(desktop)
        assertEquals(lcarsMapRect, expandedAfterNarrow.panels["map"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, expandedAfterNarrow.panels["objects"]?.slot)
        assertEquals(lcarsObjectsWidth, expandedAfterNarrow.panels["objects"]?.widthDp)

        val finalPolished = unmeasured.switchPack("polished", "ink")
        assertEquals(polishedInventoryRect, finalPolished.state.panels["inventory"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, finalPolished.state.panels["radar"]?.slot)
        assertEquals(polishedRadarWidth, finalPolished.state.panels["radar"]?.widthDp)
    }

    @Test
    fun reloadFromStoreBeforeMeasurementAndInNarrowViewportPreservesDesktopGeometryOnSubsequentSave() {
        val backupSp = LayoutTestSharedPreferences()
        val backupPrefs = Prefs(backupSp)
        val desktop = LpViewport(1440, 900)
        val narrow = LpViewport(600, 800)

        val author = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { backupPrefs.layoutPackOverrides },
            saveOverrides = { backupPrefs.layoutPackOverrides = it },
            initialViewport = desktop,
        )
        val savedInventoryRect = LpRect(xDp = 920, yDp = 340, widthDp = 440, heightDp = 380)
        author.floatPanel("inventory", savedInventoryRect)
        author.dockPanel("radar", LpDockSlot.RIGHT)
        val savedRadarWidth = author.layoutState.value.panels["radar"]!!.widthDp
        val backupOverrides = Prefs(backupSp).layoutPackOverrides

        // 1. Restore backup before viewport measurement, then perform a persisted mutation.
        val sp = LayoutTestSharedPreferences()
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
        )
        Prefs(sp).layoutPackOverrides = backupOverrides
        controller.reloadFromStore("polished", "ink")
        controller.updatePalette("amber")

        val expanded1 = controller.updateViewport(desktop)
        assertEquals("amber", expanded1.paletteKey)
        assertEquals(savedInventoryRect, expanded1.panels["inventory"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, expanded1.panels["radar"]?.slot)
        assertEquals(savedRadarWidth, expanded1.panels["radar"]?.widthDp)

        // 2. Restore backup while in a narrow (< 720dp) viewport, then perform a persisted mutation.
        controller.updateViewport(narrow)
        Prefs(sp).layoutPackOverrides = backupOverrides
        val reloadedNarrow = controller.reloadFromStore("polished", "ink")
        assertEquals(LpDockSlot.FLOATING, reloadedNarrow.panels["radar"]?.slot)
        controller.setPanelVisible("blacklist", true)

        val storedAfterNarrowSave = Prefs(sp).layoutPackOverrides
        assertEquals("920", storedAfterNarrowSave["layout.pack.polished.panel.inventory.floatXdp"])
        assertEquals("RIGHT", storedAfterNarrowSave["layout.pack.polished.panel.radar.slot"])
        assertEquals("60", storedAfterNarrowSave["layout.pack.polished.panel.blacklist.floatXdp"])
        assertEquals("220", storedAfterNarrowSave["layout.pack.polished.panel.blacklist.floatYdp"])
        assertEquals("480", storedAfterNarrowSave["layout.pack.polished.panel.blacklist.floatWidthDp"])
        assertEquals("360", storedAfterNarrowSave["layout.pack.polished.panel.blacklist.floatHeightDp"])

        val expanded2 = controller.updateViewport(desktop)
        assertTrue(expanded2.panels["blacklist"]?.open == true)
        assertEquals(
            LpRect(xDp = 60, yDp = 220, widthDp = 480, heightDp = 360),
            expanded2.panels["blacklist"]?.floatRectDp,
        )
        assertEquals(savedInventoryRect, expanded2.panels["inventory"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, expanded2.panels["radar"]?.slot)
        assertEquals(savedRadarWidth, expanded2.panels["radar"]?.widthDp)
    }

    @Test
    fun movingOneFloaterInNarrowViewportPreservesUntouchedDesktopFloaterAndRightDock() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val desktop = LpViewport(1440, 900)
        val narrow = LpViewport(600, 800)

        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = desktop,
        )
        val canonicalInventoryRect = LpRect(xDp = 900, yDp = 420, widthDp = 440, heightDp = 360)
        val initialMapRect = LpRect(xDp = 160, yDp = 120, widthDp = 480, heightDp = 360)
        controller.floatPanel("inventory", canonicalInventoryRect)
        controller.floatPanel("map", initialMapRect)
        controller.dockPanel("radar", LpDockSlot.RIGHT)
        val savedRadarWidth = controller.layoutState.value.panels["radar"]!!.widthDp

        // Narrow below 720dp so radar is transiently demoted to FLOATING and inventory clamps.
        val shrunk = controller.updateViewport(narrow)
        assertEquals(LpDockSlot.FLOATING, shrunk.panels["radar"]?.slot)

        // Move only map while narrow.
        val editedMapRect = LpRect(xDp = 24, yDp = 48, widthDp = 300, heightDp = 260)
        controller.floatPanel("map", editedMapRect)

        val stored = Prefs(sp).layoutPackOverrides
        assertEquals("24", stored["layout.pack.polished.panel.map.floatXdp"])
        assertEquals("48", stored["layout.pack.polished.panel.map.floatYdp"])
        assertEquals("900", stored["layout.pack.polished.panel.inventory.floatXdp"])
        assertEquals("420", stored["layout.pack.polished.panel.inventory.floatYdp"])
        assertEquals("RIGHT", stored["layout.pack.polished.panel.radar.slot"])
        assertEquals(savedRadarWidth.toString(), stored["layout.pack.polished.panel.radar.widthDp"])

        val expanded = controller.updateViewport(desktop)
        assertEquals(editedMapRect, expanded.panels["map"]?.floatRectDp)
        assertEquals(canonicalInventoryRect, expanded.panels["inventory"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, expanded.panels["radar"]?.slot)
        assertEquals(savedRadarWidth, expanded.panels["radar"]?.widthDp)
    }

    @Test
    fun coldStartDesktopMeasurementCentersAllFloatingDefaultPanelsAndPersistsDesktopRect() {
        val sp = LayoutTestSharedPreferences()
        val desktop = LpViewport(1440, 900)
        val expectedCentered = LpRect(xDp = 480, yDp = 270, widthDp = 480, heightDp = 360)

        var saveCount = 0
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = {
                saveCount += 1
                Prefs(sp).layoutPackOverrides = it
            },
        )

        // Authoritative desktop measurement is transient and does not write to storage.
        controller.updateViewport(desktop)
        assertEquals(0, saveCount)

        // Opening blacklist via setPanelVisible centers at 480x360 inside 1440x900 and persists it.
        val afterBlacklist = controller.setPanelVisible("blacklist", true)
        assertEquals(expectedCentered, afterBlacklist.panels["blacklist"]?.floatRectDp)
        val stored = Prefs(sp).layoutPackOverrides
        assertEquals("480", stored["layout.pack.polished.panel.blacklist.floatXdp"])
        assertEquals("270", stored["layout.pack.polished.panel.blacklist.floatYdp"])
        assertEquals("480", stored["layout.pack.polished.panel.blacklist.floatWidthDp"])
        assertEquals("360", stored["layout.pack.polished.panel.blacklist.floatHeightDp"])

        // Every floating-default panel in REGISTRY opened via updateState { openPanel } centers in 1440x900.
        val floatingDefaultIds = LpLayoutModel.REGISTRY
            .filter { it.defaultSlot == LpDockSlot.FLOATING }
            .map { it.id }
        assertTrue(floatingDefaultIds.size >= 17)
        for (panelId in floatingDefaultIds) {
            if (panelId == "blacklist") continue
            val opened = controller.updateState { LpLayoutModel.openPanel(it, panelId) }
            assertEquals(
                "Expected $panelId to center inside 1440x900 desktop viewport",
                expectedCentered,
                opened.panels[panelId]?.floatRectDp,
            )
        }
    }

    @Test
    fun preMeasurementOpenFloatingDefaultPanelDefersFloatRectUntilDesktopMeasured() {
        val sp = LayoutTestSharedPreferences()
        val desktop = LpViewport(1440, 900)
        var saveCount = 0
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = {
                saveCount += 1
                Prefs(sp).layoutPackOverrides = it
            },
        )

        // Open floating-default panels before initial viewport measurement.
        controller.setPanelVisible("blacklist", true)
        controller.updateState { LpLayoutModel.openPanel(it, "search") }

        val storedBeforeMeasure = Prefs(sp).layoutPackOverrides
        for (panelId in listOf("blacklist", "search")) {
            assertEquals("true", storedBeforeMeasure["layout.pack.polished.panel.$panelId.open"])
            assertEquals("FLOATING", storedBeforeMeasure["layout.pack.polished.panel.$panelId.slot"])
            assertEquals("480", storedBeforeMeasure["layout.pack.polished.panel.$panelId.widthDp"])
            assertEquals("360", storedBeforeMeasure["layout.pack.polished.panel.$panelId.heightDp"])
            assertEquals(null, storedBeforeMeasure["layout.pack.polished.panel.$panelId.floatXdp"])
            assertEquals(null, storedBeforeMeasure["layout.pack.polished.panel.$panelId.floatYdp"])
            assertEquals(null, storedBeforeMeasure["layout.pack.polished.panel.$panelId.floatWidthDp"])
            assertEquals(null, storedBeforeMeasure["layout.pack.polished.panel.$panelId.floatHeightDp"])
        }

        // Measuring desktop viewport performs zero saves and allows desktop default placement.
        val savesBeforeViewport = saveCount
        val measured = controller.updateViewport(desktop)
        assertEquals(savesBeforeViewport, saveCount)
        for (panelId in listOf("blacklist", "search")) {
            assertTrue(measured.panels[panelId]?.open == true)
            assertEquals(null, measured.panels[panelId]?.floatRectDp)
            assertEquals(480, measured.panels[panelId]?.widthDp)
            assertEquals(360, measured.panels[panelId]?.heightDp)
            assertEquals(
                LpRect(xDp = 480, yDp = 270, widthDp = 480, heightDp = 360),
                LpLayoutModel.panelRect(measured, LpLayoutModel.def(panelId)!!),
            )
        }
    }

    @Test
    fun shrinkToNarrowAndExpandBackPreservesCanonicalDesktopFloatersAndRightDock() {
        val sp = LayoutTestSharedPreferences()
        val desktop = LpViewport(1440, 900)
        val narrow = LpViewport(600, 800)

        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
        )
        controller.updateViewport(desktop)

        val savedInventoryRect = LpRect(xDp = 920, yDp = 340, widthDp = 440, heightDp = 380)
        controller.floatPanel("inventory", savedInventoryRect)
        controller.dockPanel("radar", LpDockSlot.RIGHT)
        val savedRadarWidth = controller.layoutState.value.panels["radar"]!!.widthDp

        // Shrink to 600x800: radar demotes to FLOATING in projection and inventory clamps transiently.
        val shrunk = controller.updateViewport(narrow)
        assertEquals(LpDockSlot.FLOATING, shrunk.panels["radar"]?.slot)
        assertTrue(shrunk.panels["inventory"]!!.floatRectDp!!.xDp + shrunk.panels["inventory"]!!.floatRectDp!!.widthDp <= narrow.width)

        // Open a floating-default panel while narrow: computes against 600x800 (not 412x915).
        val afterOpenNarrow = controller.setPanelVisible("blacklist", true)
        assertEquals(
            LpRect(xDp = 60, yDp = 220, widthDp = 480, heightDp = 360),
            afterOpenNarrow.panels["blacklist"]?.floatRectDp,
        )

        // Expand back to 1440x900: untouched desktop floater and right-docked panel restore exactly.
        val expanded = controller.updateViewport(desktop)
        assertEquals(savedInventoryRect, expanded.panels["inventory"]?.floatRectDp)
        assertEquals(LpDockSlot.RIGHT, expanded.panels["radar"]?.slot)
        assertEquals(savedRadarWidth, expanded.panels["radar"]?.widthDp)
        assertEquals(
            LpRect(xDp = 60, yDp = 220, widthDp = 480, heightDp = 360),
            expanded.panels["blacklist"]?.floatRectDp,
        )
    }

    @Test
    fun floatPanelWithNullRectDefersFloatRectUntilMovedAndPreservesPriorCustomRect() {
        val sp = LayoutTestSharedPreferences()
        val prefs = Prefs(sp)
        val desktop = LpViewport(1440, 900)

        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { prefs.layoutPackOverrides },
            saveOverrides = { prefs.layoutPackOverrides = it },
            initialViewport = desktop,
        )

        // Opening closed inventory and map with rect = null leaves floatRectDp as null and writes no float*Dp keys.
        controller.floatPanel("inventory")
        controller.floatPanel("map")

        for (panelId in listOf("inventory", "map")) {
            val panel = controller.layoutState.value.panels[panelId]
            assertTrue("$panelId should be open", panel?.open == true)
            assertEquals(LpDockSlot.FLOATING, panel?.slot)
            assertEquals(null, panel?.floatRectDp)
            val stored = Prefs(sp).layoutPackOverrides
            assertEquals("true", stored["layout.pack.polished.panel.$panelId.open"])
            assertEquals("FLOATING", stored["layout.pack.polished.panel.$panelId.slot"])
            assertEquals(null, stored["layout.pack.polished.panel.$panelId.floatXdp"])
            assertEquals(null, stored["layout.pack.polished.panel.$panelId.floatYdp"])
            assertEquals(null, stored["layout.pack.polished.panel.$panelId.floatWidthDp"])
            assertEquals(null, stored["layout.pack.polished.panel.$panelId.floatHeightDp"])
        }

        // Restarting preserves null floatRectDp so desktop quadrant defaults continue to apply.
        val restarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
        )
        val measuredAfterRestart = restarted.updateViewport(desktop)
        assertEquals(null, measuredAfterRestart.panels["inventory"]?.floatRectDp)
        assertEquals(null, measuredAfterRestart.panels["map"]?.floatRectDp)

        // Explicit custom rect is preserved across close + reopen with rect = null.
        val customInventoryRect = LpRect(xDp = 240, yDp = 160, widthDp = 440, heightDp = 380)
        restarted.floatPanel("inventory", customInventoryRect)
        restarted.closePanel("inventory")
        assertEquals(customInventoryRect, restarted.layoutState.value.panels["inventory"]?.prevFloatRectDp)

        val reopened = restarted.floatPanel("inventory")
        assertEquals(customInventoryRect, reopened.panels["inventory"]?.floatRectDp)
    }

    @Test
    fun preMeasurementFloatPanelAndOpenNewInventoryFloaterDoNotClampToPhoneViewport() {
        val sp = LayoutTestSharedPreferences()
        val desktop = LpViewport(1440, 900)
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
        )

        // Open map and primary/secondary inventory before updateViewport arrives.
        controller.floatPanel("map")
        assertEquals(LpLayoutModel.INVENTORY_PANEL_ID, controller.openNewInventoryFloater())
        assertEquals(LpLayoutModel.secondaryInventoryPanelId(2), controller.openNewInventoryFloater())

        val storedBeforeMeasure = Prefs(sp).layoutPackOverrides
        for (panelId in listOf("map", "inventory")) {
            assertEquals("true", storedBeforeMeasure["layout.pack.polished.panel.$panelId.open"])
            assertEquals("FLOATING", storedBeforeMeasure["layout.pack.polished.panel.$panelId.slot"])
            assertEquals(null, storedBeforeMeasure["layout.pack.polished.panel.$panelId.floatXdp"])
            assertEquals(null, storedBeforeMeasure["layout.pack.polished.panel.$panelId.floatYdp"])
            assertEquals(null, storedBeforeMeasure["layout.pack.polished.panel.$panelId.floatWidthDp"])
            assertEquals(null, storedBeforeMeasure["layout.pack.polished.panel.$panelId.floatHeightDp"])
        }
        assertFalse(storedBeforeMeasure.keys.any { it.contains("inventory#") })

        // Explicit desktop rect floated before updateViewport is never clamped to DEFAULT_PHONE_VIEWPORT (412x915).
        val desktopFriendsRect = LpRect(xDp = 900, yDp = 320, widthDp = 440, heightDp = 380)
        controller.floatPanel("friends", desktopFriendsRect)
        val storedWithFriends = Prefs(sp).layoutPackOverrides
        assertEquals("900", storedWithFriends["layout.pack.polished.panel.friends.floatXdp"])
        assertEquals("320", storedWithFriends["layout.pack.polished.panel.friends.floatYdp"])
        assertEquals("440", storedWithFriends["layout.pack.polished.panel.friends.floatWidthDp"])
        assertEquals("380", storedWithFriends["layout.pack.polished.panel.friends.floatHeightDp"])

        // Once desktop viewport is measured, untouched floaters remain null and explicit rect restores in full.
        val measured = controller.updateViewport(desktop)
        assertEquals(null, measured.panels["map"]?.floatRectDp)
        assertEquals(null, measured.panels["inventory"]?.floatRectDp)
        assertEquals(null, measured.panels["inventory#2"]?.floatRectDp)
        assertEquals(desktopFriendsRect, measured.panels["friends"]?.floatRectDp)
    }

    @Test
    fun resetPanelFloatRectClearsSavedRectToNullAndSurvivesRestart() {
        val sp = LayoutTestSharedPreferences()
        val desktop = LpViewport(1440, 900)
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
            initialViewport = desktop,
        )

        val customRect = LpRect(xDp = 180, yDp = 140, widthDp = 460, heightDp = 390)
        controller.floatPanel("inventory", customRect)
        assertEquals("180", Prefs(sp).layoutPackOverrides["layout.pack.polished.panel.inventory.floatXdp"])

        val afterReset = controller.resetPanelFloatRect("inventory")
        assertTrue(afterReset.panels["inventory"]?.open == true)
        assertEquals(LpDockSlot.FLOATING, afterReset.panels["inventory"]?.slot)
        assertEquals(null, afterReset.panels["inventory"]?.floatRectDp)

        val storedAfterReset = Prefs(sp).layoutPackOverrides
        assertEquals(null, storedAfterReset["layout.pack.polished.panel.inventory.floatXdp"])
        assertEquals(null, storedAfterReset["layout.pack.polished.panel.inventory.floatYdp"])
        assertEquals(null, storedAfterReset["layout.pack.polished.panel.inventory.floatWidthDp"])
        assertEquals(null, storedAfterReset["layout.pack.polished.panel.inventory.floatHeightDp"])

        val restarted = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { Prefs(sp).layoutPackOverrides },
            saveOverrides = { Prefs(sp).layoutPackOverrides = it },
        )
        val measuredAfterRestart = restarted.updateViewport(desktop)
        assertTrue(measuredAfterRestart.panels["inventory"]?.open == true)
        assertEquals(LpDockSlot.FLOATING, measuredAfterRestart.panels["inventory"]?.slot)
        assertEquals(null, measuredAfterRestart.panels["inventory"]?.floatRectDp)
    }
}
