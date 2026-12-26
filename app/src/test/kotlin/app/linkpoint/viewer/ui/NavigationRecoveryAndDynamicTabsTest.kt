package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationRecoveryAndDynamicTabsTest {

    @Test
    fun normalizeNavigationConfig_restoresPinnedRecoveryDestinationsWhenOmittedOrHidden() {
        val normalized = normalizeNavigationConfig(
            order = listOf(NavDestination.CHAT, NavDestination.INVENTORY, NavDestination.MAP),
            hidden = setOf(NavDestination.WORLD, NavDestination.MORE, NavDestination.INVENTORY),
        )

        assertFalse(NavDestination.WORLD in normalized.hidden)
        assertFalse(NavDestination.MORE in normalized.hidden)
        assertTrue(NavDestination.INVENTORY in normalized.hidden)
        assertTrue(NavDestination.WORLD in normalized.visibleCompactItems)
        assertTrue(NavDestination.MORE in normalized.visibleCompactItems)
        assertFalse(NavDestination.INVENTORY in normalized.visibleCompactItems)
        assertEquals(NavDestination.ALL_ITEMS.toSet(), normalized.order.toSet())
        assertEquals(NavDestination.ALL_ITEMS.size, normalized.order.size)
    }

    @Test
    fun decodeNavigationConfig_repairsPersistedHiddenRecoveryRoutes() {
        val decoded = decodeNavigationConfig(
            encodedOrder = listOf("MAP", "WORLD", "CHAT", "MORE"),
            encodedHidden = setOf("WORLD", "MORE", "MAP"),
        )

        assertFalse(NavDestination.WORLD in decoded.hidden)
        assertFalse(NavDestination.MORE in decoded.hidden)
        assertTrue(NavDestination.MAP in decoded.hidden)
        assertTrue(NavDestination.WORLD in decoded.visibleCompactItems)
        assertTrue(NavDestination.MORE in decoded.visibleCompactItems)
        assertEquals(NavDestination.WORLD, decoded.visibleCompactItems.first())
    }

    @Test
    fun toggleNavDestinationVisibility_refusesToHidePinnedRecoveryDestinationsButAllowsOtherTabs() {
        val baseline = NavigationBarConfig()

        val afterWorldHide = toggleNavDestinationVisibility(baseline, NavDestination.WORLD)
        assertFalse(NavDestination.WORLD in afterWorldHide.hidden)

        val afterMoreHide = toggleNavDestinationVisibility(baseline, NavDestination.MORE)
        assertFalse(NavDestination.MORE in afterMoreHide.hidden)

        val afterInventoryHide = toggleNavDestinationVisibility(baseline, NavDestination.INVENTORY)
        assertTrue(NavDestination.INVENTORY in afterInventoryHide.hidden)
        assertFalse(NavDestination.INVENTORY in afterInventoryHide.visibleCompactItems)

        val afterInventoryRestore = toggleNavDestinationVisibility(afterInventoryHide, NavDestination.INVENTORY)
        assertFalse(NavDestination.INVENTORY in afterInventoryRestore.hidden)
        assertTrue(NavDestination.INVENTORY in afterInventoryRestore.visibleCompactItems)
    }

    @Test
    fun moveNavDestination_allowsReorderingPinnedRecoveryDestinations() {
        val baseline = NavigationBarConfig()
        val worldIndex = baseline.order.indexOf(NavDestination.WORLD)
        val reordered = moveNavDestination(
            config = baseline,
            fromIndex = worldIndex,
            toIndex = 0,
        )
        assertEquals(NavDestination.WORLD, reordered.order.first())
        assertEquals(NavDestination.WORLD, reordered.visibleCompactItems.first())

        val moreIndex = reordered.order.indexOf(NavDestination.MORE)
        val moreMoved = moveNavDestination(
            config = reordered,
            fromIndex = moreIndex,
            toIndex = 1,
        )
        assertEquals(NavDestination.MORE, moreMoved.order[1])
        assertEquals(listOf(NavDestination.WORLD, NavDestination.MORE), moreMoved.visibleCompactItems.take(2))
    }

    @Test
    fun customizationRows_markPinnedRecoveryDestinationsNonToggleable() {
        val rows = NavigationBarConfig().toCustomizationRows()
        val worldRow = rows.first { it.destination == NavDestination.WORLD }
        val moreRow = rows.first { it.destination == NavDestination.MORE }
        val inventoryRow = rows.first { it.destination == NavDestination.INVENTORY }

        assertTrue(worldRow.isVisible)
        assertFalse(worldRow.canToggleVisibility)
        assertTrue(moreRow.isVisible)
        assertFalse(moreRow.canToggleVisibility)
        assertTrue(inventoryRow.isVisible)
        assertTrue(inventoryRow.canToggleVisibility)
    }

    @Test
    fun compactSelection_projectsHiddenPrimaryDestinationsToMoreAndHandlesCustomVisibleLists() {
        val withoutInventoryAndMap = listOf(
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.WORLD,
            NavDestination.MORE,
        )

        assertEquals(NavDestination.CHAT, NavDestination.CHAT.compactSelection(withoutInventoryAndMap))
        assertEquals(NavDestination.FRIENDS, NavDestination.RADAR.compactSelection(withoutInventoryAndMap))
        assertEquals(NavDestination.MORE, NavDestination.INVENTORY.compactSelection(withoutInventoryAndMap))
        assertEquals(NavDestination.MORE, NavDestination.MAP.compactSelection(withoutInventoryAndMap))
        assertEquals(NavDestination.MORE, NavDestination.OUTFITS.compactSelection(withoutInventoryAndMap))

        val withoutFriends = listOf(NavDestination.WORLD, NavDestination.MORE)
        assertEquals(NavDestination.MORE, NavDestination.RADAR.compactSelection(withoutFriends))
        assertEquals(NavDestination.MORE, NavDestination.FRIENDS.compactSelection(withoutFriends))

        // Defensive fallback if MORE is ever absent from a custom subset
        val noMoreSubset = listOf(NavDestination.WORLD, NavDestination.CHAT)
        assertEquals(NavDestination.WORLD, NavDestination.INVENTORY.compactSelection(noMoreSubset))
    }

    @Test
    fun resolveMetroOverflowDestinations_subtractsActiveVisiblePivotFromAllItems() {
        val defaultOverflow = resolveMetroOverflowDestinations(NavDestination.COMPACT_PIVOT_ITEMS)
        assertFalse(NavDestination.INVENTORY in defaultOverflow)
        assertTrue(NavDestination.MAP in defaultOverflow)
        assertTrue(NavDestination.MORE in defaultOverflow)

        val pivotWithoutInventory = NavDestination.COMPACT_PIVOT_ITEMS.filterNot { it == NavDestination.INVENTORY }
        val customOverflow = resolveMetroOverflowDestinations(pivotWithoutInventory)
        assertTrue(
            "Hidden pivot destination INVENTORY must surface in Metro overflow",
            NavDestination.INVENTORY in customOverflow,
        )
        assertEquals(
            NavDestination.ALL_ITEMS.filterNot { it in pivotWithoutInventory },
            customOverflow,
        )
    }

    @Test
    fun moreHubDynamicResolution_surfacesDisplacedPrimaryTabsAndDeduplicatesWhenVisible() {
        val defaultVisible = NavDestination.COMPACT_ITEMS
        assertNull(resolveMoreScreenSection(MoreScreen.INVENTORY, defaultVisible))
        assertTrue(resolveHiddenPrimaryDestinationsForSection(MoreSection.WORLD_AND_ASSETS, defaultVisible).isEmpty())
        assertTrue(resolveHiddenPrimaryDestinationsForSection(MoreSection.SOCIAL_AND_GRID, defaultVisible).isEmpty())

        val hiddenPrimary = listOf(NavDestination.WORLD, NavDestination.MORE)
        assertEquals(MoreSection.WORLD_AND_ASSETS, resolveMoreScreenSection(MoreScreen.INVENTORY, hiddenPrimary))
        assertTrue(MoreScreen.INVENTORY in resolveMoreSectionScreens(MoreSection.WORLD_AND_ASSETS, hiddenPrimary))
        assertEquals(
            listOf(NavDestination.MAP),
            resolveHiddenPrimaryDestinationsForSection(MoreSection.WORLD_AND_ASSETS, hiddenPrimary),
        )
        assertEquals(
            listOf(NavDestination.CHAT, NavDestination.FRIENDS),
            resolveHiddenPrimaryDestinationsForSection(MoreSection.SOCIAL_AND_GRID, hiddenPrimary),
        )
    }
}
