package app.linkpoint.viewer.ui

import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationRecoveryAndDynamicTabsTest {

    @Test
    fun navigationLayoutSettings_restoresPinnedRecoveryDestinationsWhenOmittedOrHidden() {
        val normalized = NavigationLayoutSettings(
            destinationOrder = listOf("chat", "inventory", "map"),
            hiddenDestinationKeys = setOf("world", "more", "inventory"),
        ).normalized()
        val projection = normalized.toProjection()

        assertFalse(normalized.isHidden(NavigationLayoutSettings.KEY_WORLD))
        assertFalse(normalized.isHidden(NavigationLayoutSettings.KEY_MORE))
        assertTrue(normalized.isHidden(NavigationLayoutSettings.KEY_INVENTORY))
        assertTrue(NavDestination.WORLD in projection.compactItems)
        assertTrue(NavDestination.MORE in projection.compactItems)
        assertFalse(NavDestination.INVENTORY in projection.compactItems)
        assertEquals(NavDestination.ALL_ITEMS.size, normalized.destinationOrder.size)
    }

    @Test
    fun navigationLayoutSettings_repairsPersistedHiddenRecoveryRoutes() {
        val decoded = NavigationLayoutSettings(
            destinationOrder = NavigationLayoutSettings.decodeKeyList("MAP,WORLD,CHAT,MORE"),
            hiddenDestinationKeys = NavigationLayoutSettings.decodeKeyList("WORLD,MORE,MAP").toSet(),
        ).normalized()
        val projection = decoded.toProjection()

        assertFalse(decoded.isHidden(NavigationLayoutSettings.KEY_WORLD))
        assertFalse(decoded.isHidden(NavigationLayoutSettings.KEY_MORE))
        assertTrue(decoded.isHidden(NavigationLayoutSettings.KEY_MAP))
        assertTrue(NavDestination.WORLD in projection.compactItems)
        assertTrue(NavDestination.MORE in projection.compactItems)
        assertEquals(NavDestination.WORLD, projection.compactItems.first())
    }

    @Test
    fun toggleHidden_refusesToHidePinnedRecoveryDestinationsButAllowsOtherTabs() {
        val baseline = NavigationLayoutSettings.DEFAULT

        val afterWorldHide = baseline.toggleHidden(NavigationLayoutSettings.KEY_WORLD)
        assertFalse(afterWorldHide.isHidden(NavigationLayoutSettings.KEY_WORLD))

        val afterMoreHide = baseline.toggleHidden(NavigationLayoutSettings.KEY_MORE)
        assertFalse(afterMoreHide.isHidden(NavigationLayoutSettings.KEY_MORE))

        val afterMapHide = baseline.toggleHidden(NavigationLayoutSettings.KEY_MAP)
        assertTrue(afterMapHide.isHidden(NavigationLayoutSettings.KEY_MAP))
        assertFalse(NavDestination.MAP in afterMapHide.toProjection().compactItems)

        val afterMapRestore = afterMapHide.toggleHidden(NavigationLayoutSettings.KEY_MAP)
        assertFalse(afterMapRestore.isHidden(NavigationLayoutSettings.KEY_MAP))
        assertTrue(NavDestination.MAP in afterMapRestore.toProjection().compactItems)
    }

    @Test
    fun swapAndMoveUp_allowReorderingPinnedRecoveryDestinations() {
        val baseline = NavigationLayoutSettings.DEFAULT
        val worldFirst = baseline.swap(NavigationLayoutSettings.KEY_WORLD, NavigationLayoutSettings.KEY_CHAT)
        assertEquals(NavigationLayoutSettings.KEY_WORLD, worldFirst.destinationOrder.first())
        assertEquals(NavDestination.WORLD, worldFirst.toProjection().compactItems.first())

        val moreSecond = worldFirst.swap(NavigationLayoutSettings.KEY_MORE, NavigationLayoutSettings.KEY_FRIENDS)
        assertEquals(NavigationLayoutSettings.KEY_MORE, moreSecond.destinationOrder[1])
        assertEquals(listOf(NavDestination.WORLD, NavDestination.MORE), moreSecond.toProjection().compactItems.take(2))
    }

    @Test
    fun canHide_marksPinnedRecoveryDestinationsNonToggleable() {
        val baseline = NavigationLayoutSettings.DEFAULT
        assertFalse(baseline.canHide(NavigationLayoutSettings.KEY_WORLD))
        assertFalse(baseline.canHide(NavigationLayoutSettings.KEY_MORE))
        assertTrue(baseline.canHide(NavigationLayoutSettings.KEY_INVENTORY))
        assertTrue(baseline.canHide(NavigationLayoutSettings.KEY_GROUPS))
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
        assertEquals(MoreSection.WORLD_AND_ASSETS, resolveMoreScreenSection(MoreScreen.INVENTORY, defaultVisible))
        assertNull(resolveMoreScreenSection(MoreScreen.INVENTORY, defaultVisible + NavDestination.INVENTORY))
        assertNull(resolveMoreScreenSection(MoreScreen.DIAGNOSTICS, defaultVisible, developerModeEnabled = false))
        assertEquals(
            MoreSection.SYSTEM_AND_ACCOUNT,
            resolveMoreScreenSection(MoreScreen.DIAGNOSTICS, defaultVisible, developerModeEnabled = true),
        )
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
            listOf(NavDestination.CHAT, NavDestination.FRIENDS, NavDestination.RADAR),
            resolveHiddenPrimaryDestinationsForSection(MoreSection.SOCIAL_AND_GRID, hiddenPrimary),
        )
    }

    @Test
    fun moreHubDynamicResolution_surfacesRadarWhenFriendsSwappedAndDeduplicatesWhenRadarVisible() {
        val defaultVisible = NavDestination.COMPACT_ITEMS
        assertTrue(resolveHiddenPrimaryDestinationsForSection(MoreSection.SOCIAL_AND_GRID, defaultVisible).isEmpty())

        val friendsSwappedForGroups = NavDestination.resolveCompactItems(NavDestination.FRIENDS)
        assertEquals(
            listOf(NavDestination.FRIENDS, NavDestination.RADAR),
            resolveHiddenPrimaryDestinationsForSection(MoreSection.SOCIAL_AND_GRID, friendsSwappedForGroups),
        )
        assertTrue(
            resolveHiddenPrimaryDestinationsForSection(MoreSection.WORLD_AND_ASSETS, friendsSwappedForGroups).isEmpty(),
        )

        val radarVisibleFriendsHidden = listOf(
            NavDestination.WORLD,
            NavDestination.MORE,
            NavDestination.RADAR,
        )
        assertEquals(
            listOf(NavDestination.CHAT, NavDestination.FRIENDS),
            resolveHiddenPrimaryDestinationsForSection(MoreSection.SOCIAL_AND_GRID, radarVisibleFriendsHidden),
        )
    }

    @Test
    fun moreHubDynamicResolution_deduplicatesPromotedDestinationsAcrossPresetsCustomAndDesktopEmptyList() {
        val promotableMappings = linkedMapOf(
            MoreScreen.INVENTORY to NavDestination.INVENTORY,
            MoreScreen.GROUPS to NavDestination.GROUPS,
            MoreScreen.OUTFITS to NavDestination.OUTFITS,
            MoreScreen.AREA_SEARCH to NavDestination.OBJECTS,
            MoreScreen.PARCEL to NavDestination.PARCEL,
            MoreScreen.TRANSACTIONS to NavDestination.TRANSACTIONS,
            MoreScreen.BLOCKED to NavDestination.MUTE_LIST,
        )

        // SOCIAL preset promotes GROUPS into primary nav slots.
        val socialCompact = NavigationLayoutPreset.SOCIAL.toSettings().toProjection().compactItems
        assertTrue(NavDestination.GROUPS in socialCompact)
        assertNull(resolveMoreScreenSection(MoreScreen.GROUPS, socialCompact))
        assertFalse(MoreScreen.GROUPS in resolveMoreSectionScreens(MoreSection.SOCIAL_AND_GRID, socialCompact))
        assertEquals(NavDestination.GROUPS, resolvePromotedPrimaryDestinationForMoreItem(MoreScreen.GROUPS, socialCompact))
        assertEquals(MoreSection.WORLD_AND_ASSETS, resolveMoreScreenSection(MoreScreen.OUTFITS, socialCompact))
        assertNull(resolvePromotedPrimaryDestinationForMoreItem(MoreScreen.OUTFITS, socialCompact))

        // BUILDER preset promotes INVENTORY, OBJECTS, and PARCEL into primary nav slots.
        val builderCompact = NavigationLayoutPreset.BUILDER.toSettings().toProjection().compactItems
        assertTrue(NavDestination.INVENTORY in builderCompact)
        assertTrue(NavDestination.OBJECTS in builderCompact)
        assertTrue(NavDestination.PARCEL in builderCompact)
        assertNull(resolveMoreScreenSection(MoreScreen.INVENTORY, builderCompact))
        assertNull(resolveMoreScreenSection(MoreScreen.AREA_SEARCH, builderCompact))
        assertNull(resolveMoreScreenSection(MoreScreen.PARCEL, builderCompact))
        assertEquals(NavDestination.OBJECTS, resolvePromotedPrimaryDestinationForMoreItem(MoreScreen.AREA_SEARCH, builderCompact))
        assertEquals(NavDestination.PARCEL, resolvePromotedPrimaryDestinationForMoreItem(MoreScreen.PARCEL, builderCompact))
        assertEquals(MoreSection.SOCIAL_AND_GRID, resolveMoreScreenSection(MoreScreen.GROUPS, builderCompact))

        // Custom promotion of each individual promotable destination deduplicates that screen and routes it to primary nav.
        for ((screen, dest) in promotableMappings) {
            val customVisible = listOf(NavDestination.WORLD, dest, NavDestination.MORE)
            assertNull("Expected $screen to be deduplicated when $dest is visible", resolveMoreScreenSection(screen, customVisible))
            assertEquals(dest, resolvePromotedPrimaryDestinationForMoreItem(screen, customVisible))
            assertFalse(
                "Expected $screen to be omitted from ${screen.section} when $dest is visible",
                screen in resolveMoreSectionScreens(requireNotNull(screen.section), customVisible),
            )
        }

        // Non-promotable screens are never redirected to a primary destination.
        assertNull(resolvePromotableNavDestination(MoreScreen.SETTINGS))
        assertNull(resolvePromotedPrimaryDestinationForMoreItem(MoreScreen.SETTINGS, NavDestination.ALL_ITEMS))

        // Desktop workspace passes an empty visibleNavDestinations list: all seven tiles remain visible.
        val desktopVisible = resolveVisibleNavDestinations(
            navLayout = NavigationLayoutPreset.BUILDER.toSettings().toProjection(),
            chromeMode = RenderedNavChromeMode.DESKTOP_WORKSPACE,
        )
        assertTrue(desktopVisible.isEmpty())
        for ((screen, _) in promotableMappings) {
            val expectedSection = requireNotNull(screen.section)
            assertEquals(expectedSection, resolveMoreScreenSection(screen, desktopVisible))
            assertTrue(screen in resolveMoreSectionScreens(expectedSection, desktopVisible))
            assertNull(resolvePromotedPrimaryDestinationForMoreItem(screen, desktopVisible))
        }
    }
}
