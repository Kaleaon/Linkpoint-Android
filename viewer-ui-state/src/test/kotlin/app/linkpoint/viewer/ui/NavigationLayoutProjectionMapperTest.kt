package app.linkpoint.viewer.ui

import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.theme.NavChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationLayoutProjectionMapperTest {

    @Test
    fun defaultSettingsToProjectionMatchesCanonicalCompactWideAndPivotItems() {
        val projection = NavigationLayoutSettings.DEFAULT.toProjection()
        val expectedDefaultPivot = listOf(
            NavDestination.CHAT,
            NavDestination.FRIENDS,
            NavDestination.MAP,
            NavDestination.WORLD,
            NavDestination.INVENTORY,
        )

        assertEquals(NavigationLayoutProjection.DEFAULT, projection)
        assertEquals(NavDestination.COMPACT_ITEMS, projection.compactItems)
        assertEquals(5, projection.wideItems.size)
        assertEquals(NavDestination.PRIMARY_ITEMS, projection.wideItems)
        assertEquals(NavDestination.MORE, projection.wideItems.last())
        assertEquals(expectedDefaultPivot, projection.pivotItems)
        assertEquals(
            NavDestination.ALL_ITEMS.filterNot { it in projection.pivotItems },
            projection.overflowItems,
        )
    }

    @Test
    fun unrelatedEditsKeepDefaultPivotItemsStableAndSlotReductionsAreMonotonic() {
        val baseline = NavigationLayoutSettings.DEFAULT.toProjection()

        val hiddenMuteList = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_MUTE_LIST, true)
            .toProjection()
        assertEquals(baseline.pivotItems, hiddenMuteList.pivotItems)
        assertFalse(NavDestination.MUTE_LIST in hiddenMuteList.overflowItems)

        val swappedParcelTransactions = NavigationLayoutSettings.DEFAULT
            .swap(NavigationLayoutSettings.KEY_PARCEL, NavigationLayoutSettings.KEY_TRANSACTIONS)
            .toProjection()
        assertEquals(baseline.pivotItems, swappedParcelTransactions.pivotItems)

        val sixSlots = NavigationLayoutSettings.DEFAULT
            .withCompactPrimarySlots(6)
            .toProjection()
        assertEquals(6, sixSlots.pivotItems.size)
        assertEquals(baseline.pivotItems + NavDestination.GROUPS, sixSlots.pivotItems)
        assertTrue(NavDestination.WORLD in sixSlots.pivotItems)
        assertFalse(NavDestination.MORE in sixSlots.pivotItems)
        assertTrue(NavDestination.MORE in sixSlots.overflowItems)

        val fourSlots = NavigationLayoutSettings.DEFAULT
            .withCompactPrimarySlots(4)
            .toProjection()
        assertEquals(4, fourSlots.pivotItems.size)
        assertEquals(baseline.pivotItems.take(4), fourSlots.pivotItems)
        assertTrue(NavDestination.WORLD in fourSlots.pivotItems)
        assertFalse(NavDestination.MORE in fourSlots.pivotItems)
        assertTrue(NavDestination.MORE in fourSlots.overflowItems)
    }

    @Test
    fun allFourPresetsProjectExpectedWideDestinationsAndEnforceRecoveryFloors() {
        val expectedWideByPreset = mapOf(
            NavigationLayoutPreset.DEFAULT to NavDestination.PRIMARY_ITEMS,
            NavigationLayoutPreset.SOCIAL to listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.GROUPS,
                NavDestination.WORLD,
                NavDestination.MORE,
            ),
            NavigationLayoutPreset.BUILDER to listOf(
                NavDestination.WORLD,
                NavDestination.INVENTORY,
                NavDestination.OBJECTS,
                NavDestination.PARCEL,
                NavDestination.MORE,
            ),
            NavigationLayoutPreset.EXPLORER to listOf(
                NavDestination.WORLD,
                NavDestination.MAP,
                NavDestination.CHAT,
                NavDestination.INVENTORY,
                NavDestination.MORE,
            ),
        )

        for (preset in NavigationLayoutPreset.entries) {
            val settings = preset.toSettings()
            val projection = settings.toProjection()
            val visibleDestinations = settings.visibleDestinationOrder()
                .mapNotNull(NavDestination::fromRouteName)
                .filter { it in NavDestination.ALL_ITEMS }

            assertEquals(5, projection.wideItems.size)
            assertEquals(expectedWideByPreset.getValue(preset), projection.wideItems)
            assertTrue(NavDestination.WORLD in projection.compactItems)
            assertTrue(NavDestination.MORE in projection.compactItems)
            assertTrue(NavDestination.WORLD in projection.wideItems)
            assertTrue(NavDestination.MORE in projection.wideItems)
            assertTrue(NavDestination.WORLD in projection.pivotItems)
            assertTrue(NavDestination.MORE in projection.overflowItems)
            assertEquals(
                visibleDestinations.filterNot { it in projection.pivotItems },
                projection.overflowItems,
            )
        }

        val explorerProjection = NavigationLayoutPreset.EXPLORER.toSettings().toProjection()
        assertEquals(
            listOf(
                NavDestination.WORLD,
                NavDestination.MAP,
                NavDestination.CHAT,
                NavDestination.INVENTORY,
                NavDestination.MORE,
            ),
            explorerProjection.compactItems,
        )
        assertEquals(NavDestination.WORLD, explorerProjection.wideItems.first())
    }

    @Test
    fun customEditsAndCompactSlotChangesKeepFiveSlotWideRailConsistent() {
        // Hiding an off-rail secondary destination leaves DEFAULT wideItems unchanged.
        val hiddenOutfits = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_OUTFITS, true)
            .toProjection()
        assertEquals(5, hiddenOutfits.wideItems.size)
        assertEquals(NavDestination.PRIMARY_ITEMS, hiddenOutfits.wideItems)
        assertFalse(NavDestination.OUTFITS in hiddenOutfits.overflowItems)

        // Changing compactPrimarySlots from 5 to 6 or 4 never alters wideItems.
        val sixSlotCompact = NavigationLayoutSettings.DEFAULT
            .withCompactPrimarySlots(6)
            .toProjection()
        assertEquals(6, sixSlotCompact.compactItems.size)
        assertEquals(NavDestination.PRIMARY_ITEMS, sixSlotCompact.wideItems)

        val fourSlotCompact = NavigationLayoutSettings.DEFAULT
            .withCompactPrimarySlots(4)
            .toProjection()
        assertEquals(4, fourSlotCompact.compactItems.size)
        assertEquals(NavDestination.PRIMARY_ITEMS, fourSlotCompact.wideItems)

        // Swapping Chat and Friends reorders inside the 5-item wide rail without adding secondaries.
        val swappedChatFriends = NavigationLayoutSettings.DEFAULT
            .swap(NavigationLayoutSettings.KEY_CHAT, NavigationLayoutSettings.KEY_FRIENDS)
            .toProjection()
        assertEquals(
            listOf(
                NavDestination.FRIENDS,
                NavDestination.CHAT,
                NavDestination.MAP,
                NavDestination.WORLD,
                NavDestination.MORE,
            ),
            swappedChatFriends.wideItems,
        )

        // Hiding an on-rail tab promotes the next visible destination into the 5th slot.
        val hiddenMap = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_MAP, true)
            .toProjection()
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.WORLD,
                NavDestination.INVENTORY,
                NavDestination.MORE,
            ),
            hiddenMap.wideItems,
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
        assertFalse(NavDestination.RADAR in dualVisible)
        assertTrue(NavDestination.INVENTORY in dualVisible)
        assertTrue(NavDestination.GROUPS in dualVisible)
        assertTrue(NavDestination.MORE in dualVisible)

        assertEquals(
            emptyList<NavDestination>(),
            resolveVisibleNavDestinations(
                navLayout = projection,
                chromeMode = RenderedNavChromeMode.DESKTOP_WORKSPACE,
            ),
        )
    }

    @Test
    fun resolveRenderedNavChromeModeReturnsDesktopWorkspaceWhenDesktopShellActive() {
        for (chrome in NavChrome.entries) {
            assertEquals(
                RenderedNavChromeMode.DESKTOP_WORKSPACE,
                resolveRenderedNavChromeMode(
                    effectiveNavChrome = chrome,
                    useStartRail = true,
                    isUltraCompact = false,
                    suppressPspPivotStrip = false,
                    isDesktopShellActive = true,
                ),
            )
            assertEquals(
                RenderedNavChromeMode.DESKTOP_WORKSPACE,
                resolveRenderedNavChromeMode(
                    effectiveNavChrome = chrome,
                    useStartRail = false,
                    isUltraCompact = true,
                    suppressPspPivotStrip = true,
                    isDesktopShellActive = true,
                ),
            )
        }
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
        assertTrue(NavDestination.INVENTORY in explorerCompactVisible)
        assertFalse(NavDestination.GROUPS in explorerCompactVisible)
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
                NavDestination.WORLD,
                NavDestination.MAP,
            ),
            social.pivotItems,
        )
        assertFalse(NavDestination.MORE in social.pivotItems)
        assertTrue(NavDestination.MORE in social.overflowItems)
        assertEquals(
            NavigationLayoutPreset.SOCIAL.toSettings().visibleDestinationOrder()
                .mapNotNull(NavDestination::fromRouteName)
                .filter { it in NavDestination.ALL_ITEMS }
                .filterNot { it in social.pivotItems },
            social.overflowItems,
        )

        val builder = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        assertTrue(NavDestination.OBJECTS in builder.pivotItems)
        assertTrue(NavDestination.PARCEL in builder.pivotItems)
        assertTrue(builder.pivotItems.indexOf(NavDestination.OBJECTS) < builder.pivotItems.indexOf(NavDestination.CHAT))
        assertTrue(builder.pivotItems.indexOf(NavDestination.PARCEL) < builder.pivotItems.indexOf(NavDestination.CHAT))
        assertFalse(NavDestination.MORE in builder.pivotItems)
        assertTrue(NavDestination.MORE in builder.overflowItems)
        assertEquals(
            NavigationLayoutPreset.BUILDER.toSettings().visibleDestinationOrder()
                .mapNotNull(NavDestination::fromRouteName)
                .filter { it in NavDestination.ALL_ITEMS }
                .filterNot { it in builder.pivotItems },
            builder.overflowItems,
        )

        val explorer = NavigationLayoutPreset.EXPLORER.toSettings().toProjection()
        assertEquals(NavDestination.MAP, explorer.pivotItems[1])
        assertEquals(
            listOf(
                NavDestination.WORLD,
                NavDestination.MAP,
                NavDestination.CHAT,
                NavDestination.INVENTORY,
                NavDestination.FRIENDS,
            ),
            explorer.pivotItems,
        )
        assertFalse(NavDestination.MORE in explorer.pivotItems)
        assertTrue(NavDestination.MORE in explorer.overflowItems)
        assertEquals(
            NavigationLayoutPreset.EXPLORER.toSettings().visibleDestinationOrder()
                .mapNotNull(NavDestination::fromRouteName)
                .filter { it in NavDestination.ALL_ITEMS }
                .filterNot { it in explorer.pivotItems },
            explorer.overflowItems,
        )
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
        assertFalse(NavDestination.RADAR in socialFourSlots.overflowItems)
        assertTrue(NavDestination.MAP in socialFourSlots.overflowItems)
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
                NavDestination.MAP,
                NavDestination.INVENTORY,
                NavDestination.WORLD,
            ),
            projection.pivotItems,
        )
        assertFalse(NavDestination.MORE in projection.pivotItems)
        assertTrue(NavDestination.GROUPS in projection.overflowItems)
        assertTrue(NavDestination.MORE in projection.overflowItems)
        assertEquals(
            worldLastOrder
                .mapNotNull(NavDestination::fromRouteName)
                .filter { it in NavDestination.ALL_ITEMS }
                .filterNot { it in projection.pivotItems },
            projection.overflowItems,
        )
    }

    @Test
    fun wideSelectionForProjectsOnRailOverflowedHiddenRadarAndMissingMoreFallbacks() {
        val defaultProjection = NavigationLayoutSettings.DEFAULT.toProjection()
        // On-rail destinations resolve directly.
        for (dest in NavDestination.PRIMARY_ITEMS) {
            assertEquals(dest, defaultProjection.wideSelectionFor(dest))
        }
        // Overflowed off-rail destinations project onto MORE.
        assertEquals(NavDestination.MORE, defaultProjection.wideSelectionFor(NavDestination.INVENTORY))
        assertEquals(NavDestination.MORE, defaultProjection.wideSelectionFor(NavDestination.GROUPS))
        assertEquals(NavDestination.MORE, defaultProjection.wideSelectionFor(NavDestination.OUTFITS))
        assertEquals(NavDestination.MORE, defaultProjection.wideSelectionFor(NavDestination.OBJECTS))
        assertEquals(NavDestination.MORE, defaultProjection.wideSelectionFor(NavDestination.PARCEL))
        assertEquals(NavDestination.MORE, defaultProjection.wideSelectionFor(NavDestination.TRANSACTIONS))
        assertEquals(NavDestination.MORE, defaultProjection.wideSelectionFor(NavDestination.MUTE_LIST))
        // RADAR projects onto FRIENDS when FRIENDS is visible on the wide rail.
        assertEquals(NavDestination.FRIENDS, defaultProjection.wideSelectionFor(NavDestination.RADAR))

        // Hidden destinations project onto MORE; RADAR falls back to MORE when FRIENDS is hidden.
        val hiddenFriendsAndInventory = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_FRIENDS, true)
            .withHidden(NavigationLayoutSettings.KEY_INVENTORY, true)
            .toProjection()
        assertFalse(NavDestination.FRIENDS in hiddenFriendsAndInventory.wideItems)
        assertFalse(NavDestination.INVENTORY in hiddenFriendsAndInventory.wideItems)
        assertEquals(NavDestination.MORE, hiddenFriendsAndInventory.wideSelectionFor(NavDestination.FRIENDS))
        assertEquals(NavDestination.MORE, hiddenFriendsAndInventory.wideSelectionFor(NavDestination.INVENTORY))
        assertEquals(NavDestination.MORE, hiddenFriendsAndInventory.wideSelectionFor(NavDestination.RADAR))
        assertEquals(NavDestination.GROUPS, hiddenFriendsAndInventory.wideSelectionFor(NavDestination.GROUPS))

        // Custom projection omitting MORE falls back to wideItems.first().
        val withoutMore = NavigationLayoutProjection(
            wideItems = listOf(NavDestination.WORLD, NavDestination.CHAT),
        )
        assertEquals(NavDestination.WORLD, withoutMore.wideSelectionFor(NavDestination.WORLD))
        assertEquals(NavDestination.CHAT, withoutMore.wideSelectionFor(NavDestination.CHAT))
        assertEquals(NavDestination.WORLD, withoutMore.wideSelectionFor(NavDestination.GROUPS))
        assertEquals(NavDestination.WORLD, withoutMore.wideSelectionFor(NavDestination.OUTFITS))
    }

    @Test
    fun pivotSelectionForProjectsDirectItemsHiddenRadarCustomRadarHiddenFriendsAndOverflow() {
        val defaultProjection = NavigationLayoutSettings.DEFAULT.toProjection()
        // Direct pivot items resolve to themselves.
        for (dest in defaultProjection.pivotItems) {
            assertEquals(dest, defaultProjection.pivotSelectionFor(dest))
        }
        // RADAR is excluded from default pivotItems and projects onto visible FRIENDS.
        assertFalse(NavDestination.RADAR in defaultProjection.pivotItems)
        assertTrue(NavDestination.FRIENDS in defaultProjection.pivotItems)
        assertEquals(NavDestination.FRIENDS, defaultProjection.pivotSelectionFor(NavDestination.RADAR))
        // Overflow destinations return null rather than falling back to pivotItems.first().
        for (overflowDest in defaultProjection.overflowItems) {
            assertNull(defaultProjection.pivotSelectionFor(overflowDest))
        }

        // Custom pivotItems explicitly containing RADAR select RADAR directly instead of FRIENDS.
        val customWithRadar = NavigationLayoutProjection(
            pivotItems = listOf(NavDestination.CHAT, NavDestination.FRIENDS, NavDestination.RADAR, NavDestination.WORLD),
        )
        assertEquals(NavDestination.RADAR, customWithRadar.pivotSelectionFor(NavDestination.RADAR))
        assertEquals(NavDestination.FRIENDS, customWithRadar.pivotSelectionFor(NavDestination.FRIENDS))

        // When FRIENDS is hidden from pivotItems, RADAR returns null rather than falling back.
        val hiddenFriends = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_FRIENDS, true)
            .toProjection()
        assertFalse(NavDestination.FRIENDS in hiddenFriends.pivotItems)
        assertNull(hiddenFriends.pivotSelectionFor(NavDestination.RADAR))
        assertNull(hiddenFriends.pivotSelectionFor(NavDestination.FRIENDS))

        // Empty pivotItems returns null for all destinations.
        val emptyPivot = NavigationLayoutProjection(pivotItems = emptyList())
        assertNull(emptyPivot.pivotSelectionFor(NavDestination.RADAR))
        assertNull(emptyPivot.pivotSelectionFor(NavDestination.WORLD))
    }

    @Test
    fun resolveHomeDestinationFollowsFirstVisibleNonMoreTabAndFallsBackToWorld() {
        val defaultProjection = NavigationLayoutPreset.DEFAULT.toSettings().toProjection()
        val socialProjection = NavigationLayoutPreset.SOCIAL.toSettings().toProjection()
        val builderProjection = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        val explorerProjection = NavigationLayoutPreset.EXPLORER.toSettings().toProjection()
        val hiddenChatProjection = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_CHAT, true)
            .toProjection()
        val onlyProtectedVisible = NavigationLayoutSettings(
            destinationOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER,
            hiddenDestinationKeys = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.toSet(),
        ).toProjection()
        val moreOnlySynthetic = NavigationLayoutProjection(
            compactItems = listOf(NavDestination.MORE),
            wideItems = listOf(NavDestination.MORE),
            pivotItems = emptyList(),
            overflowItems = listOf(NavDestination.MORE),
        )

        assertEquals(NavDestination.CHAT, resolveHomeDestination(defaultProjection))
        assertEquals(NavDestination.CHAT, resolveHomeDestination(socialProjection))
        assertEquals(NavDestination.WORLD, resolveHomeDestination(builderProjection))
        assertEquals(NavDestination.WORLD, resolveHomeDestination(explorerProjection))
        assertEquals(NavDestination.FRIENDS, resolveHomeDestination(hiddenChatProjection))
        assertEquals(NavDestination.WORLD, resolveHomeDestination(onlyProtectedVisible))
        assertEquals(NavDestination.WORLD, resolveHomeDestination(moreOnlySynthetic))

        for (mode in RenderedNavChromeMode.entries) {
            assertEquals(NavDestination.CHAT, resolveHomeDestination(defaultProjection, mode))
            assertEquals(NavDestination.FRIENDS, resolveHomeDestination(hiddenChatProjection, mode))
            assertEquals(NavDestination.WORLD, resolveHomeDestination(onlyProtectedVisible, mode))
        }
    }

    @Test
    fun resolveWorldViewportExitDestinationNeverReturnsWorldAndFallsBackToMore() {
        val defaultProjection = NavigationLayoutPreset.DEFAULT.toSettings().toProjection()
        val socialProjection = NavigationLayoutPreset.SOCIAL.toSettings().toProjection()
        val builderProjection = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        val explorerProjection = NavigationLayoutPreset.EXPLORER.toSettings().toProjection()
        val hiddenChatProjection = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_CHAT, true)
            .toProjection()
        val onlyProtectedVisible = NavigationLayoutSettings(
            destinationOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER,
            hiddenDestinationKeys = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.toSet(),
        ).toProjection()

        assertEquals(NavDestination.CHAT, resolveWorldViewportExitDestination(defaultProjection))
        assertEquals(NavDestination.CHAT, resolveWorldViewportExitDestination(socialProjection))
        assertEquals(NavDestination.INVENTORY, resolveWorldViewportExitDestination(builderProjection))
        assertEquals(NavDestination.MAP, resolveWorldViewportExitDestination(explorerProjection))
        assertEquals(NavDestination.FRIENDS, resolveWorldViewportExitDestination(hiddenChatProjection))
        assertEquals(NavDestination.MORE, resolveWorldViewportExitDestination(onlyProtectedVisible))

        for (mode in RenderedNavChromeMode.entries) {
            assertEquals(NavDestination.INVENTORY, resolveWorldViewportExitDestination(builderProjection, mode))
            assertEquals(NavDestination.MAP, resolveWorldViewportExitDestination(explorerProjection, mode))
            assertEquals(NavDestination.FRIENDS, resolveWorldViewportExitDestination(hiddenChatProjection, mode))
            assertEquals(NavDestination.MORE, resolveWorldViewportExitDestination(onlyProtectedVisible, mode))
        }
    }
}
