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
        val expectedVisibleOrder = NavigationLayoutSettings.DEFAULT.visibleDestinationOrder()
            .mapNotNull(NavDestination::fromRouteName)
            .filter { it in NavDestination.ALL_ITEMS }
        assertEquals(
            expectedVisibleOrder.filterNot { it in projection.pivotItems },
            projection.overflowItems,
        )
    }

    @Test
    fun allFourPresetsProjectExpectedWideDestinationsAndEnforceRecoveryFloors() {
        for (preset in NavigationLayoutPreset.entries) {
            val settings = preset.toSettings()
            val projection = settings.toProjection()
            val expectedWide = settings.wideDestinationOrder()
                .mapNotNull(NavDestination::fromRouteName)
                .filter { it in NavDestination.ALL_ITEMS }

            assertEquals(6, projection.wideItems.size)
            assertEquals(expectedWide, projection.wideItems)
            if (preset == NavigationLayoutPreset.DEFAULT) {
                assertEquals(NavDestination.PRIMARY_ITEMS, projection.wideItems)
            }
            assertTrue(NavDestination.WORLD in projection.compactItems)
            assertTrue(NavDestination.MORE in projection.compactItems)
            assertTrue(NavDestination.WORLD in projection.wideItems)
            assertTrue(NavDestination.MORE in projection.wideItems)
            assertTrue(NavDestination.WORLD in projection.pivotItems)
            assertTrue(NavDestination.MORE in projection.overflowItems)
        }

        val socialProjection = NavigationLayoutPreset.SOCIAL.toSettings().toProjection()
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.GROUPS,
                NavDestination.WORLD,
                NavDestination.MAP,
                NavDestination.MORE,
            ),
            socialProjection.wideItems,
        )

        val builderProjection = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        assertEquals(
            listOf(
                NavDestination.WORLD,
                NavDestination.INVENTORY,
                NavDestination.OBJECTS,
                NavDestination.PARCEL,
                NavDestination.CHAT,
                NavDestination.MORE,
            ),
            builderProjection.wideItems,
        )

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
        assertEquals(explorerProjection.compactItems, explorerProjection.wideItems)
        assertEquals(NavDestination.WORLD, explorerProjection.wideItems.first())
    }

    @Test
    fun wideItemsStayAtSixSlotsAcrossHideCompactSlotChangeAndSwapEdits() {
        // Hiding off-rail Outfits keeps wideItems equal to PRIMARY_ITEMS (6 items).
        val hiddenOutfits = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_OUTFITS, true)
            .toProjection()
        assertEquals(NavDestination.PRIMARY_ITEMS, hiddenOutfits.wideItems)
        assertFalse(NavDestination.OUTFITS in hiddenOutfits.overflowItems)

        // Changing compactPrimarySlots to 5 or 4 leaves wideItems unchanged at 6 items.
        val fiveCompactSlots = NavigationLayoutSettings.DEFAULT.withCompactPrimarySlots(5).toProjection()
        assertEquals(5, fiveCompactSlots.compactItems.size)
        assertEquals(NavDestination.PRIMARY_ITEMS, fiveCompactSlots.wideItems)

        val fourCompactSlots = NavigationLayoutSettings.DEFAULT.withCompactPrimarySlots(4).toProjection()
        assertEquals(4, fourCompactSlots.compactItems.size)
        assertEquals(NavDestination.PRIMARY_ITEMS, fourCompactSlots.wideItems)

        // Swapping chat and friends updates order inside the 6-item wideItems without adding secondaries.
        val swappedChatFriends = NavigationLayoutSettings.DEFAULT
            .swap(NavigationLayoutSettings.KEY_CHAT, NavigationLayoutSettings.KEY_FRIENDS)
            .toProjection()
        assertEquals(
            listOf(
                NavDestination.FRIENDS,
                NavDestination.CHAT,
                NavDestination.MAP,
                NavDestination.WORLD,
                NavDestination.INVENTORY,
                NavDestination.MORE,
            ),
            swappedChatFriends.wideItems,
        )

        // Hiding an on-rail tab promotes the next visible destination into the 6th slot.
        val hiddenInventory = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_INVENTORY, true)
            .toProjection()
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.MAP,
                NavDestination.WORLD,
                NavDestination.GROUPS,
                NavDestination.MORE,
            ),
            hiddenInventory.wideItems,
        )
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
    fun resolveRenderedNavChromeModeCoversAllFourModesAndFallbackCombinations() {
        // Start rail always takes precedence regardless of chrome, ultra-compact, or PSP pivot suppression.
        for (chrome in NavChrome.entries) {
            assertEquals(
                RenderedNavChromeMode.START_RAIL,
                resolveRenderedNavChromeMode(
                    effectiveNavChrome = chrome,
                    useStartRail = true,
                    isUltraCompact = false,
                    suppressPspPivotStrip = false,
                ),
            )
            assertEquals(
                RenderedNavChromeMode.START_RAIL,
                resolveRenderedNavChromeMode(
                    effectiveNavChrome = chrome,
                    useStartRail = true,
                    isUltraCompact = true,
                    suppressPspPivotStrip = true,
                ),
            )
        }

        // Standard compact TOP_PIVOT uses PIVOT_ONLY; ultra-compact TOP_PIVOT falls back to COMPACT_BAR.
        assertEquals(
            RenderedNavChromeMode.PIVOT_ONLY,
            resolveRenderedNavChromeMode(
                effectiveNavChrome = NavChrome.TOP_PIVOT,
                useStartRail = false,
                isUltraCompact = false,
                suppressPspPivotStrip = false,
            ),
        )
        assertEquals(
            RenderedNavChromeMode.COMPACT_BAR,
            resolveRenderedNavChromeMode(
                effectiveNavChrome = NavChrome.TOP_PIVOT,
                useStartRail = false,
                isUltraCompact = true,
                suppressPspPivotStrip = false,
            ),
        )

        // Standard compact PSP_XMB renders dual strips; compact-height or tabletop suppresses the pivot strip.
        assertEquals(
            RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT,
            resolveRenderedNavChromeMode(
                effectiveNavChrome = NavChrome.PSP_XMB,
                useStartRail = false,
                isUltraCompact = false,
                suppressPspPivotStrip = false,
            ),
        )
        assertEquals(
            RenderedNavChromeMode.COMPACT_BAR,
            resolveRenderedNavChromeMode(
                effectiveNavChrome = NavChrome.PSP_XMB,
                useStartRail = false,
                isUltraCompact = false,
                suppressPspPivotStrip = true,
            ),
        )
        assertEquals(
            RenderedNavChromeMode.COMPACT_BAR,
            resolveRenderedNavChromeMode(
                effectiveNavChrome = NavChrome.PSP_XMB,
                useStartRail = false,
                isUltraCompact = true,
                suppressPspPivotStrip = true,
            ),
        )

        // All other compact chromes resolve to COMPACT_BAR.
        for (chrome in NavChrome.entries) {
            if (chrome != NavChrome.TOP_PIVOT && chrome != NavChrome.PSP_XMB) {
                assertEquals(
                    RenderedNavChromeMode.COMPACT_BAR,
                    resolveRenderedNavChromeMode(
                        effectiveNavChrome = chrome,
                        useStartRail = false,
                        isUltraCompact = false,
                        suppressPspPivotStrip = false,
                    ),
                )
            }
        }
    }

    @Test
    fun resolveVisibleNavDestinationsSelectsItemsForEveryRenderedNavChromeMode() {
        val projection = NavigationLayoutSettings.DEFAULT.toProjection(compactGroupsSlot = "MAP")

        assertEquals(
            projection.wideItems,
            resolveVisibleNavDestinations(
                navLayout = projection,
                chromeMode = RenderedNavChromeMode.START_RAIL,
            ),
        )
        assertEquals(
            projection.compactItems,
            resolveVisibleNavDestinations(
                navLayout = projection,
                chromeMode = RenderedNavChromeMode.COMPACT_BAR,
            ),
        )
        assertEquals(
            projection.pivotItems,
            resolveVisibleNavDestinations(
                navLayout = projection,
                chromeMode = RenderedNavChromeMode.PIVOT_ONLY,
            ),
        )

        val dualVisible = resolveVisibleNavDestinations(
            navLayout = projection,
            chromeMode = RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT,
        )
        assertEquals((projection.pivotItems + projection.compactItems).distinct(), dualVisible)
        assertEquals(dualVisible.size, dualVisible.toSet().size)
        assertTrue(NavDestination.RADAR in dualVisible)
        assertTrue(NavDestination.GROUPS in dualVisible)
        assertTrue(NavDestination.MORE in dualVisible)
    }

    @Test
    fun resolveVisibleNavDestinationsExposesDisplacedPrimariesForUltraCompactAndPspPresets() {
        val builderProjection = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        val explorerProjection = NavigationLayoutPreset.EXPLORER.toSettings().toProjection()
        val fourSlotProjection = NavigationLayoutSettings.DEFAULT.copy(compactPrimarySlots = 4).toProjection()

        // Ultra-compact Metro and compact-height/tabletop PSP XMB use COMPACT_BAR: displaced primaries are absent.
        val builderCompactVisible = resolveVisibleNavDestinations(builderProjection, RenderedNavChromeMode.COMPACT_BAR)
        assertFalse(NavDestination.FRIENDS in builderCompactVisible)
        assertFalse(NavDestination.MAP in builderCompactVisible)

        val explorerCompactVisible = resolveVisibleNavDestinations(explorerProjection, RenderedNavChromeMode.COMPACT_BAR)
        assertFalse(NavDestination.FRIENDS in explorerCompactVisible)
        assertTrue(NavDestination.MAP in explorerCompactVisible)

        val fourSlotCompactVisible = resolveVisibleNavDestinations(fourSlotProjection, RenderedNavChromeMode.COMPACT_BAR)
        assertFalse(NavDestination.INVENTORY in fourSlotCompactVisible)
        assertFalse(NavDestination.MAP in fourSlotCompactVisible)

        // Standard compact PSP XMB uses DUAL_PIVOT_AND_COMPACT: bottom-bar Map is visible alongside pivot items.
        val defaultDualVisible = resolveVisibleNavDestinations(
            NavigationLayoutSettings.DEFAULT.toProjection(),
            RenderedNavChromeMode.DUAL_PIVOT_AND_COMPACT,
        )
        assertTrue(NavDestination.MAP in defaultDualVisible)
        assertTrue(NavDestination.FRIENDS in defaultDualVisible)
        assertTrue(NavDestination.INVENTORY in defaultDualVisible)
    }

    @Test
    fun workflowPresetsProjectPromotedDestinationsIntoPivotItemsAndKeepMoreInOverflow() {
        val social = NavigationLayoutPreset.SOCIAL.toSettings().toProjection()
        assertEquals(NavDestination.GROUPS, social.pivotItems[2])
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.GROUPS,
                NavDestination.RADAR,
                NavDestination.WORLD,
                NavDestination.OUTFITS,
            ),
            social.pivotItems,
        )
        assertFalse(NavDestination.MORE in social.pivotItems)
        assertTrue(NavDestination.MORE in social.overflowItems)
        val socialVisible = NavigationLayoutPreset.SOCIAL.toSettings().visibleDestinationOrder()
            .mapNotNull(NavDestination::fromRouteName)
            .filter { it in NavDestination.ALL_ITEMS }
        assertEquals(socialVisible.filterNot { it in social.pivotItems }, social.overflowItems)

        val builder = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        assertTrue(NavDestination.OBJECTS in builder.pivotItems)
        assertTrue(NavDestination.PARCEL in builder.pivotItems)
        assertTrue(builder.pivotItems.indexOf(NavDestination.OBJECTS) < builder.pivotItems.indexOf(NavDestination.CHAT))
        assertTrue(builder.pivotItems.indexOf(NavDestination.PARCEL) < builder.pivotItems.indexOf(NavDestination.CHAT))
        assertFalse(NavDestination.MORE in builder.pivotItems)
        assertTrue(NavDestination.MORE in builder.overflowItems)
        val builderVisible = NavigationLayoutPreset.BUILDER.toSettings().visibleDestinationOrder()
            .mapNotNull(NavDestination::fromRouteName)
            .filter { it in NavDestination.ALL_ITEMS }
        assertEquals(builderVisible.filterNot { it in builder.pivotItems }, builder.overflowItems)

        val explorer = NavigationLayoutPreset.EXPLORER.toSettings().toProjection()
        assertEquals(NavDestination.MAP, explorer.pivotItems[1])
        assertEquals(
            listOf(
                NavDestination.WORLD,
                NavDestination.MAP,
                NavDestination.CHAT,
                NavDestination.INVENTORY,
                NavDestination.FRIENDS,
                NavDestination.GROUPS,
            ),
            explorer.pivotItems,
        )
        assertFalse(NavDestination.MORE in explorer.pivotItems)
        assertTrue(NavDestination.MORE in explorer.overflowItems)
        val explorerVisible = NavigationLayoutPreset.EXPLORER.toSettings().visibleDestinationOrder()
            .mapNotNull(NavDestination::fromRouteName)
            .filter { it in NavDestination.ALL_ITEMS }
        assertEquals(explorerVisible.filterNot { it in explorer.pivotItems }, explorer.overflowItems)
    }

    @Test
    fun customOrderHiddenTabsAndCompactPrimarySlotsBoundPivotItemsWhileRetainingWorld() {
        val mapFirstHiddenInventory = NavigationLayoutSettings.DEFAULT
            .swap(NavigationLayoutSettings.KEY_CHAT, NavigationLayoutSettings.KEY_MAP)
            .withHidden(NavigationLayoutSettings.KEY_INVENTORY, true)
            .withCompactPrimarySlots(4)
            .toProjection()
        assertEquals(4, mapFirstHiddenInventory.pivotItems.size)
        assertEquals(NavDestination.MAP, mapFirstHiddenInventory.pivotItems.first())
        assertFalse(NavDestination.INVENTORY in mapFirstHiddenInventory.pivotItems)
        assertTrue(NavDestination.WORLD in mapFirstHiddenInventory.pivotItems)
        assertFalse(NavDestination.MORE in mapFirstHiddenInventory.pivotItems)
        assertTrue(NavDestination.MORE in mapFirstHiddenInventory.overflowItems)

        val socialFourSlots = NavigationLayoutPreset.SOCIAL.toSettings()
            .withCompactPrimarySlots(4)
            .toProjection()
        assertEquals(4, socialFourSlots.pivotItems.size)
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.GROUPS,
                NavDestination.WORLD,
            ),
            socialFourSlots.pivotItems,
        )
        assertTrue(NavDestination.RADAR in socialFourSlots.overflowItems)
        assertTrue(NavDestination.MORE in socialFourSlots.overflowItems)

        val socialFiveSlots = NavigationLayoutPreset.SOCIAL.toSettings()
            .withCompactPrimarySlots(5)
            .toProjection()
        assertEquals(5, socialFiveSlots.pivotItems.size)
        assertEquals(NavDestination.GROUPS, socialFiveSlots.pivotItems[2])
        assertTrue(NavDestination.WORLD in socialFiveSlots.pivotItems)
        assertFalse(NavDestination.MORE in socialFiveSlots.pivotItems)
        assertTrue(NavDestination.MORE in socialFiveSlots.overflowItems)
    }

    @Test
    fun movingWorldToEndOfDestinationOrderRetainsWorldInPivotItemsWithoutDuplicates() {
        val worldLastOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER
            .filterNot { it == NavigationLayoutSettings.KEY_WORLD } + NavigationLayoutSettings.KEY_WORLD
        val projection = NavigationLayoutSettings(
            destinationOrder = worldLastOrder,
            compactPrimarySlots = 5,
        ).toProjection()

        assertEquals(5, projection.pivotItems.size)
        assertEquals(projection.pivotItems.distinct(), projection.pivotItems)
        assertEquals(NavDestination.WORLD, projection.pivotItems.last())
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.RADAR,
                NavDestination.MAP,
                NavDestination.WORLD,
            ),
            projection.pivotItems,
        )
        assertFalse(NavDestination.MORE in projection.pivotItems)
        assertTrue(NavDestination.INVENTORY in projection.overflowItems)
        assertTrue(NavDestination.MORE in projection.overflowItems)
        val expectedVisible = NavigationLayoutSettings(
            destinationOrder = worldLastOrder,
            compactPrimarySlots = 5,
        ).visibleDestinationOrder()
            .mapNotNull(NavDestination::fromRouteName)
            .filter { it in NavDestination.ALL_ITEMS }
        assertEquals(expectedVisible.filterNot { it in projection.pivotItems }, projection.overflowItems)
    }
}
