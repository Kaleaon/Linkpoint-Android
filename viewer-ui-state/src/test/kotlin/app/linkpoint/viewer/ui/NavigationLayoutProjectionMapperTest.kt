package app.linkpoint.viewer.ui

import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.theme.NavChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationLayoutProjectionMapperTest {

    @Test
    fun defaultSettingsToProjectionMatchesCanonicalCompactWideAndPivotItems() {
        val projection = NavigationLayoutSettings.DEFAULT.toProjection()

        assertEquals(NavDestination.COMPACT_ITEMS, projection.compactItems)
        assertEquals(6, projection.wideItems.size)
        assertEquals(NavDestination.PRIMARY_ITEMS, projection.wideItems)
        assertEquals(NavDestination.MORE, projection.wideItems.last())
        assertEquals(NavDestination.COMPACT_PIVOT_ITEMS, projection.pivotItems)
        assertEquals(
            projection.wideItems.filterNot { it in projection.pivotItems },
            projection.overflowItems,
        )
    }

    @Test
    fun allFourPresetsProjectExpectedWideDestinationsAndEnforceRecoveryFloors() {
        for (preset in NavigationLayoutPreset.entries) {
            val projection = preset.toSettings().toProjection()

            if (preset == NavigationLayoutPreset.DEFAULT) {
                assertEquals(NavDestination.PRIMARY_ITEMS, projection.wideItems)
            } else {
                assertEquals(12, projection.wideItems.size)
                assertEquals(NavDestination.ALL_ITEMS.toSet(), projection.wideItems.toSet())
            }
            assertTrue(NavDestination.WORLD in projection.compactItems)
            assertTrue(NavDestination.MORE in projection.compactItems)
            assertTrue(NavDestination.WORLD in projection.wideItems)
            assertTrue(NavDestination.MORE in projection.wideItems)
            assertTrue(NavDestination.WORLD in projection.pivotItems)
            assertTrue(NavDestination.MORE in projection.overflowItems)
        }

        val explorerProjection = NavigationLayoutPreset.EXPLORER.toSettings().toProjection()
        assertEquals(
            listOf(
                NavDestination.WORLD,
                NavDestination.MAP,
                NavDestination.CHAT,
                NavDestination.INVENTORY,
                NavDestination.FRIENDS,
                NavDestination.MORE,
            ),
            explorerProjection.compactItems,
        )
        assertEquals(NavDestination.WORLD, explorerProjection.wideItems.first())
    }

    @Test
    fun hiddenDestinationsAreRemovedWhileProtectedRecoveryFloorsStayVisible() {
        val hiddenAllNonProtected = NavigationLayoutSettings(
            destinationOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER,
            hiddenDestinationKeys = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.toSet(),
        )
        val projection = hiddenAllNonProtected.toProjection()

        assertEquals(listOf(NavDestination.WORLD, NavDestination.MORE), projection.wideItems)
        assertEquals(listOf(NavDestination.WORLD, NavDestination.MORE), projection.compactItems)
        assertEquals(listOf(NavDestination.WORLD), projection.pivotItems)
        assertEquals(listOf(NavDestination.MORE), projection.overflowItems)

        val hiddenInventoryAndMap = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_INVENTORY, true)
            .withHidden(NavigationLayoutSettings.KEY_MAP, true)
        val partial = hiddenInventoryAndMap.toProjection()

        assertFalse(NavDestination.INVENTORY in partial.compactItems)
        assertFalse(NavDestination.INVENTORY in partial.wideItems)
        assertFalse(NavDestination.INVENTORY in partial.pivotItems)
        assertFalse(NavDestination.MAP in partial.compactItems)
        assertFalse(NavDestination.MAP in partial.wideItems)
        assertTrue(NavDestination.WORLD in partial.compactItems)
        assertTrue(NavDestination.MORE in partial.compactItems)
    }

    @Test
    fun legacyCompactGroupsSlotReconcilesOnlyWhenSettingsAreDefault() {
        val mapSwapped = NavigationLayoutSettings.DEFAULT.toProjection(compactGroupsSlot = "MAP")
        assertEquals(
            NavDestination.resolveCompactItems(NavDestination.MAP),
            mapSwapped.compactItems,
        )
        assertTrue(NavDestination.GROUPS in mapSwapped.compactItems)
        assertFalse(NavDestination.MAP in mapSwapped.compactItems)

        val inventorySwapped = NavigationLayoutSettings.DEFAULT.toProjection(compactGroupsSlot = "INVENTORY")
        assertEquals(
            NavDestination.resolveCompactItems(NavDestination.INVENTORY),
            inventorySwapped.compactItems,
        )

        // Custom settings take precedence over legacy compactGroupsSlot.
        val explorer = NavigationLayoutPreset.EXPLORER.toSettings()
        assertEquals(
            explorer.toProjection(),
            explorer.toProjection(compactGroupsSlot = "MAP"),
        )

        // Invalid legacy slot falls back safely to default compact items.
        assertEquals(
            NavDestination.COMPACT_ITEMS,
            NavigationLayoutSettings.DEFAULT.toProjection(compactGroupsSlot = "WORLD").compactItems,
        )
    }

    @Test
    fun resolveVisibleNavDestinationsSelectsWidePivotOrCompactByChromeAndFormFactor() {
        val projection = NavigationLayoutSettings.DEFAULT.toProjection(compactGroupsSlot = "MAP")

        assertEquals(
            projection.wideItems,
            resolveVisibleNavDestinations(
                navLayout = projection,
                useWideRail = true,
                effectiveNavChrome = NavChrome.TOP_PIVOT,
            ),
        )
        assertEquals(
            projection.wideItems,
            resolveVisibleNavDestinations(
                navLayout = projection,
                useWideRail = true,
                effectiveNavChrome = NavChrome.BOTTOM_DOCK,
            ),
        )
        assertEquals(
            projection.pivotItems,
            resolveVisibleNavDestinations(
                navLayout = projection,
                useWideRail = false,
                effectiveNavChrome = NavChrome.TOP_PIVOT,
            ),
        )
        assertEquals(
            projection.pivotItems,
            resolveVisibleNavDestinations(
                navLayout = projection,
                useWideRail = false,
                effectiveNavChrome = NavChrome.PSP_XMB,
            ),
        )
        assertEquals(
            projection.compactItems,
            resolveVisibleNavDestinations(
                navLayout = projection,
                useWideRail = false,
                effectiveNavChrome = NavChrome.COMPACT_DOCK,
            ),
        )
        assertEquals(
            projection.compactItems,
            resolveVisibleNavDestinations(
                navLayout = projection,
                useWideRail = false,
                effectiveNavChrome = NavChrome.BOTTOM_DOCK,
            ),
        )
    }
}
