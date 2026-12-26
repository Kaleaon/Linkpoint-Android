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
        // Routing was extracted from WorldScreen: the chip lives in
        // WorldToolsMenuSheet, the sheet host in WorldOverlaySheetHost.
        val toolsMenu = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldToolsMenuSheet.kt")
        val overlayHost = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldOverlaySheetHost.kt")
        val sheet = readAppSource(
            "src/main/kotlin/app/linkpoint/viewer/ui/WorldGesturesSheet.kt",
        )

        // Routing contract only; row behaviour, the manager link, and localized
        // labels are covered behaviourally by WorldGesturesSheetComposeRobolectricTest.
        assertTrue(
            "Gestures chip must open the in-world quick-play sheet tool",
            toolsMenu.contains("onSelectTool(ActiveWorldTool.GESTURES)"),
        )
        assertTrue(
            "Overlay host must render WorldGesturesSheet for the GESTURES tool",
            "ActiveWorldTool.GESTURES -> WorldGesturesSheet(" in overlayHost,
        )
        assertTrue(
            "Sheet must link through to the canonical MoreScreen GESTURES destination",
            overlayHost.contains("onOpenMoreDestination(\"GESTURES\")"),
        )
        assertTrue(
            "Sheet must expose the localized manager link",
            sheet.contains("world_gestures_open_manager"),
        )
    }

    @Test
    fun themedChromeCoversEveryNavChromeStyle() {
        val chrome = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedToolChrome.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/ThemedHudChrome.kt",
        ).joinToString("\n") { readAppSource(it) }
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
