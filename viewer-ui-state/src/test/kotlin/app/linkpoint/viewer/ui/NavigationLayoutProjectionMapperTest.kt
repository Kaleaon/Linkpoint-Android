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
                assertEquals(13, projection.wideItems.size)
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
                NavDestination.RADAR,
                NavDestination.CHAT,
                NavDestination.INVENTORY,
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
}
