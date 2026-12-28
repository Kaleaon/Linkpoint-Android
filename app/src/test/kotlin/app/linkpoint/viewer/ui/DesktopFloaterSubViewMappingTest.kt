package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ScreenSubViewRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure unit tests for [resolveDesktopFloaterSubViewKey]. */
class DesktopFloaterSubViewMappingTest {

    @Test
    fun mapsAllSeventeenDirectlyHostedTargetsToLiveShellScreenKeys() {
        val expectedMappings = mapOf(
            DesktopFloaterContentTarget.CHAT to ScreenSubViewRegistry.SCREEN_CHAT,
            DesktopFloaterContentTarget.GROUPS to ScreenSubViewRegistry.SCREEN_GROUPS,
            DesktopFloaterContentTarget.NOTICES to ScreenSubViewRegistry.SCREEN_NOTICES,
            DesktopFloaterContentTarget.RADAR to ScreenSubViewRegistry.SCREEN_RADAR,
            DesktopFloaterContentTarget.MAP to ScreenSubViewRegistry.SCREEN_MAP,
            DesktopFloaterContentTarget.TELEPORT to ScreenSubViewRegistry.SCREEN_TELEPORT,
            DesktopFloaterContentTarget.PARCEL to ScreenSubViewRegistry.SCREEN_PARCEL,
            DesktopFloaterContentTarget.OUTFITS to ScreenSubViewRegistry.SCREEN_OUTFITS,
            DesktopFloaterContentTarget.PROFILE to ScreenSubViewRegistry.SCREEN_PROFILE,
            DesktopFloaterContentTarget.OBJECTS to ScreenSubViewRegistry.SCREEN_OBJECTS,
            DesktopFloaterContentTarget.SEARCH to ScreenSubViewRegistry.SCREEN_SEARCH,
            DesktopFloaterContentTarget.TRANSACTIONS to ScreenSubViewRegistry.SCREEN_TRANSACTIONS,
            DesktopFloaterContentTarget.MUTE_LIST to ScreenSubViewRegistry.SCREEN_MUTE_LIST,
            DesktopFloaterContentTarget.CACHE to ScreenSubViewRegistry.SCREEN_CACHE,
            DesktopFloaterContentTarget.DIAGNOSTICS to ScreenSubViewRegistry.SCREEN_DIAGNOSTICS,
            DesktopFloaterContentTarget.OFFLINE_GRID to ScreenSubViewRegistry.SCREEN_OFFLINE_GRID,
            DesktopFloaterContentTarget.GRID_CONSOLE to ScreenSubViewRegistry.SCREEN_GRID_CONSOLE,
        )

        assertEquals(17, expectedMappings.size)
        for ((target, expectedKey) in expectedMappings) {
            val resolved = resolveDesktopFloaterSubViewKey(target)
            assertEquals("Expected $target to map to $expectedKey", expectedKey, resolved)
            assertTrue(
                "Resolved key $resolved for $target must be in ScreenSubViewRegistry.LIVE_SHELL_SCREENS",
                ScreenSubViewRegistry.hasLiveShellConsumer(resolved),
            )
            assertTrue(
                "Resolved key $resolved for $target must have at least 2 sub-view entries",
                ScreenSubViewRegistry.CSUB[resolved].orEmpty().size >= 2,
            )
        }
    }

    @Test
    fun returnsNullForSelfHostedRouterAndNonSubViewTargets() {
        val excludedTargets = setOf(
            DesktopFloaterContentTarget.FRIENDS,
            DesktopFloaterContentTarget.INVENTORY,
            DesktopFloaterContentTarget.SETTINGS,
            DesktopFloaterContentTarget.VOICE,
            DesktopFloaterContentTarget.MORE_FALLBACK,
        )

        for (target in excludedTargets) {
            assertNull(
                "Expected $target to be excluded from generic DesktopFloaterPanelContent SubViewBarHost",
                resolveDesktopFloaterSubViewKey(target),
            )
        }

        val mappedCount = DesktopFloaterContentTarget.entries.count { resolveDesktopFloaterSubViewKey(it) != null }
        assertEquals(DesktopFloaterContentTarget.entries.size - excludedTargets.size, mappedCount)
    }
}
