package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpLayoutPackDescriptors
import app.linkpoint.viewer.layout.LpNavModel
import app.linkpoint.viewer.theme.NavChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetroAdaptiveGridsAndChromeLogicTest {

    @Test
    fun inventoryLayoutModeFromPrefValueUsesFallbackWhenUnsetAndRespectsExplicitList() {
        assertEquals(
            InventoryLayoutMode.GRID,
            InventoryLayoutMode.fromPrefValue(null, defaultMode = InventoryLayoutMode.GRID),
        )
        assertEquals(
            InventoryLayoutMode.LIST,
            InventoryLayoutMode.fromPrefValue(null, defaultMode = InventoryLayoutMode.LIST),
        )
        assertEquals(
            InventoryLayoutMode.LIST,
            InventoryLayoutMode.fromPrefValue("list", defaultMode = InventoryLayoutMode.GRID),
        )
        assertEquals(
            InventoryLayoutMode.GRID,
            InventoryLayoutMode.fromPrefValue("grid", defaultMode = InventoryLayoutMode.LIST),
        )
        assertEquals(
            InventoryLayoutMode.GRID,
            InventoryLayoutMode.fromPrefValue("unknown", defaultMode = InventoryLayoutMode.GRID),
        )
    }

    @Test
    fun layoutPackDescriptorsIdentifyTileNavPacksAndAliases() {
        assertEquals(LpNavModel.TILES, LpLayoutPackDescriptors.descriptorForKey("metro").navModel)
        assertTrue(LpLayoutPackDescriptors.isTileNavPack("metro"))
        assertTrue(LpLayoutPackDescriptors.isTileNavPack("tiles"))
        assertTrue(LpLayoutPackDescriptors.isTileNavPack("windows-phone-metro"))
        assertFalse(LpLayoutPackDescriptors.isTileNavPack("polished"))
        assertFalse(LpLayoutPackDescriptors.isTileNavPack("lcars"))
        assertFalse(LpLayoutPackDescriptors.isTileNavPack("unknown_pack"))
    }

    @Test
    fun placesTileViewAndDrawerMaxWidthResolvePackDefaultsAndTabletExpansion() {
        assertTrue(resolvePlacesTileView(prefOverride = null, defaultTileView = true))
        assertFalse(resolvePlacesTileView(prefOverride = null, defaultTileView = false))
        assertFalse(resolvePlacesTileView(prefOverride = "list", defaultTileView = true))
        assertTrue(resolvePlacesTileView(prefOverride = "grid", defaultTileView = false))

        assertEquals(420.dp, resolvePlacesDrawerMaxWidth(windowWidthDp = 411.dp, isTileViewActive = true))
        assertEquals(420.dp, resolvePlacesDrawerMaxWidth(windowWidthDp = 840.dp, isTileViewActive = false))
        assertEquals(720.dp, resolvePlacesDrawerMaxWidth(windowWidthDp = 600.dp, isTileViewActive = true))
        assertEquals(720.dp, resolvePlacesDrawerMaxWidth(windowWidthDp = 1024.dp, isTileViewActive = true))
    }

    @Test
    fun worldChatBarTopPivotChromeBranchTargetsMetroOnly() {
        assertTrue(worldChatBarUsesTopPivotChrome(NavChrome.TOP_PIVOT))
        assertEquals(3.dp, worldChatBarTopPivotAccentHeight(NavChrome.TOP_PIVOT))

        for (chrome in NavChrome.entries) {
            if (chrome == NavChrome.TOP_PIVOT) continue
            assertFalse("Sibling chrome $chrome must not use TOP_PIVOT branch", worldChatBarUsesTopPivotChrome(chrome))
            assertEquals("Sibling chrome $chrome must have 0.dp top-pivot accent", 0.dp, worldChatBarTopPivotAccentHeight(chrome))
        }
    }

    @Test
    fun radarTopPivotChromeBranchTunesHeadingConeAndLeavesSiblingPacksUnchanged() {
        assertTrue(radarDrawsTopPivotCardinalTicks(NavChrome.TOP_PIVOT))
        assertFalse(radarDrawsTopPivotCardinalTicks(NavChrome.BOTTOM_DOCK))
        assertFalse(radarDrawsTopPivotCardinalTicks(NavChrome.PIP_BOY))

        assertEquals(0.28f, radarHeadingConeAlpha(NavChrome.TOP_PIVOT), 0.0001f)
        assertEquals(0.30f, radarHeadingConeAlpha(NavChrome.PIP_BOY, crtEnabled = true), 0.0001f)
        assertEquals(0.22f, radarHeadingConeAlpha(NavChrome.PIP_BOY, crtEnabled = false), 0.0001f)
        assertEquals(0.26f, radarHeadingConeAlpha(NavChrome.STARGATE_COMMAND), 0.0001f)
        assertEquals(0.18f, radarHeadingConeAlpha(NavChrome.LIQUID_GLASS), 0.0001f)
        assertEquals(0.26f, radarHeadingConeAlpha(NavChrome.M3_EXPRESSIVE), 0.0001f)
        assertEquals(0.25f, radarHeadingConeAlpha(NavChrome.LEFT_RAIL), 0.0001f)
        assertEquals(0.22f, radarHeadingConeAlpha(NavChrome.BOTTOM_DOCK), 0.0001f)
    }
}
