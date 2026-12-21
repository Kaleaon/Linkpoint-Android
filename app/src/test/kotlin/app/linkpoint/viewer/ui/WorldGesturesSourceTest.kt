package app.linkpoint.viewer.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guardrails for the in-world Gestures entry in the 3D view: a single theme-matched chip in
 * the World Tools sheet's Avatar & Appearance category opens the quick-play sheet, which
 * links through to the canonical Gestures Manager under More instead of duplicating it
 * (declutter, #2444), backed by theme-matched chrome across every NavChrome style.
 */
class WorldGesturesSourceTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun worldScreenHasThemedGesturesChipOpeningQuickPlaySheet() {
        val world = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")

        assertTrue(
            "Gestures chip must carry the world_gestures_chip testTag",
            world.contains("testTag(\"world_gestures_chip\")"),
        )
        assertTrue(
            "Gestures chip must open the in-world quick-play sheet tool",
            world.contains("onSelectTool(ActiveWorldTool.GESTURES)"),
        )
        assertTrue(
            "Quick-play sheet must be hosted as a modal world tool",
            world.contains("ActiveWorldTool.GESTURES -> WorldGesturesSheet("),
        )
        assertTrue(
            "Sheet must link through to the canonical MoreScreen GESTURES destination",
            world.contains("onOpenMoreDestination(\"GESTURES\")"),
        )
        assertTrue(
            "World Tools sheet must keep a single Gestures entry (no duplicate More pill)",
            !world.contains("world_tools_more_gestures"),
        )
    }

    @Test
    fun quickPlaySheetUsesLocalizedStringsAndManagerLink() {
        val sheet = readAppSource(
            "src/main/kotlin/app/linkpoint/viewer/ui/WorldGesturesSheet.kt",
        )

        assertTrue(
            "Sheet must carry the world_gestures_sheet testTag",
            sheet.contains("testTag(\"world_gestures_sheet\")"),
        )
        assertTrue(
            "Sheet must expose the manager link",
            sheet.contains("testTag(\"world_gestures_open_manager\")") &&
                sheet.contains("R.string.world_gestures_open_manager"),
        )
        for (key in listOf(
            "world_gestures_title",
            "world_gestures_active_section",
            "world_gestures_inventory_section",
            "world_gestures_play_cd",
            "world_gestures_activate_cd",
            "world_gestures_deactivate_cd",
        )) {
            assertTrue("Sheet must resolve R.string.$key", sheet.contains("R.string.$key"))
        }
    }

    @Test
    fun themedChromeCoversEveryNavChromeStyle() {
        val chrome = readAppSource(
            "src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedToolChrome.kt",
        )
        // ThemedHudChip + ThemedToolPanel are the theming contract for the Gestures button
        // and sheet: each of the 8 layout styles must be handled explicitly.
        for (style in listOf(
            "TOP_PIVOT",
            "LCARS_SPLIT_FRAME",
            "BOTTOM_TERMINAL",
            "BOTTOM_EDITORIAL",
            "LEFT_RAIL",
            "ORBITAL_HUD",
            "COMPACT_DOCK",
            "BOTTOM_DOCK",
        )) {
            assertTrue("Themed chrome must handle NavChrome.$style", chrome.contains("NavChrome.$style"))
        }
    }
}
