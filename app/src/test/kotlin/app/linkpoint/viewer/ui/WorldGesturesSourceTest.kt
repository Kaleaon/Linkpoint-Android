package app.linkpoint.viewer.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guardrails for the in-world Gestures button in the 3D view: a theme-matched HUD chip in
 * WorldScreen opens a theme-matched quick-play sheet, so gestures are usable without
 * leaving the 3D view for the Gestures Manager under More.
 */
class WorldGesturesSourceTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun worldScreenHasThemedGesturesChipOpeningGesturesTool() {
        val world = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")

        assertTrue("ActiveWorldTool must include GESTURES", world.contains("GESTURES"))
        assertTrue(
            "3D HUD cockpit must expose a Gestures chip",
            world.contains("label = \"Gestures\""),
        )
        assertTrue(
            "Gestures chip must carry the world_gestures_chip testTag",
            world.contains("testTag(\"world_gestures_chip\")"),
        )
        assertTrue(
            "Gestures chip must toggle the GESTURES tool",
            world.contains("activeTool == ActiveWorldTool.GESTURES"),
        )
        assertTrue(
            "GESTURES tool must render the quick-play sheet",
            world.contains("ActiveWorldTool.GESTURES -> WorldGesturesSheet("),
        )

        // The chip must be a ThemedHudChip (the same theme-adapted pill/tile used by the
        // rest of the cockpit) — not a raw Material button that would ignore the style.
        val chipIdx = world.indexOf("testTag(\"world_gestures_chip\")")
        val chipBlockStart = world.lastIndexOf("ThemedHudChip(", chipIdx)
        assertTrue("Gestures chip must be a ThemedHudChip", chipBlockStart >= 0 && chipIdx - chipBlockStart < 700)
    }

    @Test
    fun gesturesSheetIsThemeMatchedAndPlaysRealGestures() {
        val sheet = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldGesturesSheet.kt")

        assertTrue("Sheet must use the themed panel chrome", sheet.contains("ThemedToolPanel("))
        assertTrue("Sheet must expose the world_gestures_sheet testTag", sheet.contains("testTag(\"world_gestures_sheet\")"))
        assertTrue("Active gestures must play in one tap", sheet.contains("host.session.playGesture(g)"))
        assertTrue("Inventory gestures must play in one tap", sheet.contains("host.session.playGestureItem(item)"))
        assertTrue("Inventory gestures must be activatable", sheet.contains("host.session.activateGesture(item)"))
        assertTrue("Gestures must be deactivatable", sheet.contains("host.session.deactivateGesture("))
        assertTrue(
            "Sheet must auto-fetch the Gestures system folder like the Gestures Manager",
            sheet.contains("fetchInventoryFolder(gestureFolder)"),
        )

        // Theme-matched means palette/layout driven only: no hardcoded colours in the sheet.
        assertFalse("Sheet must not hardcode colours", sheet.contains("Color(0x"))
        assertFalse("Sheet must not hardcode colours", sheet.contains("Color.Red"))
        assertFalse("Sheet must not hardcode colours", sheet.contains("Color.Black"))
        assertFalse("Sheet must not hardcode colours", sheet.contains("Color.White"))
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
