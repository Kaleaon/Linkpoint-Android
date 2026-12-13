package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Behavioral unit tests for [MoreRouteStack] and contract tests guarding tool consolidation
 * across MoreScreens, Root, AppearancePicker, OutfitsAppearanceScreen, InfoScreens, and AreaSearchPanel.
 */
class MoreNavigationAndConsolidationTest {

    private enum class Route {
        SETTINGS,
        DEVELOPER_SETTINGS,
        DIAGNOSTICS,
        CONTROLS,
    }

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun multiHopMoreToSettingsToDeveloperToDiagnosticsStepsBackInOrder() {
        var stack = emptyList<Route>()
        stack = MoreRouteStack.push(stack, Route.SETTINGS)
        stack = MoreRouteStack.push(stack, Route.DEVELOPER_SETTINGS)
        stack = MoreRouteStack.push(stack, Route.DIAGNOSTICS)
        assertEquals(listOf(Route.SETTINGS, Route.DEVELOPER_SETTINGS, Route.DIAGNOSTICS), stack)

        val step1 = MoreRouteStack.stepBack(stack, returnTab = null)
        assertEquals(listOf(Route.SETTINGS, Route.DEVELOPER_SETTINGS), step1.stack)
        assertNull(step1.restoredTab)

        val step2 = MoreRouteStack.stepBack(step1.stack, returnTab = null)
        assertEquals(listOf(Route.SETTINGS), step2.stack)
        assertNull(step2.restoredTab)

        val step3 = MoreRouteStack.stepBack(step2.stack, returnTab = null)
        assertTrue(step3.stack.isEmpty())
        assertNull(step3.restoredTab)
    }

    @Test
    fun crossTabJumpFromWorldRestoresWorldWhenLeavingRootOfMoreStack() {
        var stack = listOf(Route.SETTINGS)
        stack = MoreRouteStack.push(stack, Route.DEVELOPER_SETTINGS)

        val backToSettings = MoreRouteStack.stepBack(stack, returnTab = Tab.WORLD)
        assertEquals(listOf(Route.SETTINGS), backToSettings.stack)
        assertNull("Intermediate Back must stay on Settings, not jump to World", backToSettings.restoredTab)

        val backToWorld = MoreRouteStack.stepBack(backToSettings.stack, returnTab = Tab.WORLD)
        assertTrue(backToWorld.stack.isEmpty())
        assertEquals(Tab.WORLD, backToWorld.restoredTab)
    }

    @Test
    fun pushAvoidsDuplicateConsecutiveEntriesAndEncodeDecodeRoundTrips() {
        val stack = MoreRouteStack.push(listOf(Route.SETTINGS), Route.SETTINGS)
        assertEquals(listOf(Route.SETTINGS), stack)

        val multi = listOf(Route.SETTINGS, Route.CONTROLS, Route.DIAGNOSTICS)
        val encoded = MoreRouteStack.encode(multi)
        assertEquals(listOf("SETTINGS", "CONTROLS", "DIAGNOSTICS"), encoded)

        val decoded = MoreRouteStack.decode(encoded + "UNKNOWN_REMOVED_ROUTE", Route.entries)
        assertEquals(multi, decoded)

        val emptyStep = MoreRouteStack.stepBack(emptyList<Route>(), returnTab = Tab.WORLD)
        assertTrue(emptyStep.stack.isEmpty())
        assertNull(emptyStep.restoredTab)
    }

    @Test
    fun settingsScreenUsesCompactAppearanceLauncherAndRemovesDuplicatedDeveloperToggles() {
        val moreSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/MoreScreens.kt")
        val pickerSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/AppearancePicker.kt")
        val rootSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")

        assertTrue("SettingsScreen must use compact AppearanceStudioLauncherCard", moreSrc.contains("AppearanceStudioLauncherCard("))
        assertTrue("SettingsScreen must open AppearanceBottomSheet", moreSrc.contains("AppearanceBottomSheet("))
        assertFalse("SettingsScreen must not embed inline AppearanceSettingsPanel", moreSrc.contains("AppearanceSettingsPanel("))
        assertTrue("AppearanceStudioLauncherCard must expose launcher testTag", pickerSrc.contains("settings_open_appearance_studio"))

        assertTrue("SettingsScreen must keep settings_open_developer_settings", moreSrc.contains("settings_open_developer_settings"))
        assertFalse("SettingsScreen must not duplicate crash capture toggle", moreSrc.contains("settings_bug_capture_toggle"))
        assertFalse("SettingsScreen must not duplicate 3D scene inspector toggle", moreSrc.contains("settings_developer_mode_toggle"))
        assertFalse("SettingsScreen must not duplicate hide-self-in-mouselook toggle", moreSrc.contains("settings_hide_self_mouselook_toggle"))
        assertFalse("SettingsScreen must not duplicate bug reports button", moreSrc.contains("settings_open_bug_reports"))

        assertTrue("MoreScreen must use saveable backStack instead of single-slot returnScreen", moreSrc.contains("var backStack by rememberSaveable("))
        assertFalse("MoreScreen must not retain single-slot returnScreen", moreSrc.contains("returnScreen"))
        assertTrue("MoreScreen must expose return tab chip", moreSrc.contains("more_return_tab_chip"))
        assertTrue("Root must track returnTab for World -> Graphics Settings return", rootSrc.contains("var returnTab by rememberSaveable"))
        assertTrue("Root onOpenGraphicsSettings must store Tab.WORLD", rootSrc.contains("returnTab = Tab.WORLD"))
    }

    @Test
    fun outfitsInventoryAndAreaSearchConsolidateDuplicateToolsAndRemoveDeadScreens() {
        val rootSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")
        val outfitsSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitsAppearanceScreen.kt")
        val outfitDialogsSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/OutfitBomDialogs.kt")
        val infoSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt")
        val inventoryDialogsSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/InventoryDialogs.kt")
        val areaSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchPanel.kt")
        val moreSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/MoreScreens.kt")

        assertTrue("Unified shell must keep Outfits tab tag", rootSrc.contains("outfits_tab_outfits"))
        assertTrue("Unified shell must keep Appearance tab tag", rootSrc.contains("outfits_tab_appearance"))
        assertFalse("Unified shell must remove redundant Body Shape tab tag", rootSrc.contains("outfits_tab_shape"))
        assertFalse("Unified shell must remove redundant Body Shape Studio tab tag", rootSrc.contains("outfits_tab_shape_studio"))
        assertFalse("OutfitsAppearanceScreen must remove BodyShapeSlidersTab", outfitsSrc.contains("fun BodyShapeSlidersTab"))
        assertFalse("OutfitsAppearanceScreen must remove BodyShapeStudioTab", outfitsSrc.contains("fun BodyShapeStudioTab"))
        assertFalse("OutfitsAppearanceScreen must remove Wear & Rez tab", outfitsSrc.contains("outfits_tab_wear"))
        assertFalse("OutfitsAppearanceScreen must remove Upload tab", outfitsSrc.contains("outfits_tab_upload"))
        assertFalse("OutfitsAppearanceScreen must remove InventoryWearAndRezTab", outfitsSrc.contains("InventoryWearAndRezTab"))
        assertFalse("OutfitsAppearanceScreen must remove TextureUploadTab", outfitsSrc.contains("TextureUploadTab"))

        assertTrue(
            "InventoryScreen must support modal AttachmentPoints slot attachment",
            infoSrc.contains("inventory_sheet_attach_slot") &&
                infoSrc.contains("AttachmentPointPickerDialog(") &&
                outfitDialogsSrc.contains("AttachmentPoints.ALL"),
        )
        assertFalse("InventoryScreen must remove duplicate Give to resident row", infoSrc.contains("inventory_sheet_give_to_resident"))
        assertFalse("InventoryScreen must remove duplicate Item Properties row", infoSrc.contains("inventory_sheet_item_properties"))
        assertFalse("InventoryScreen must remove ItemPropertiesDialog", infoSrc.contains("fun ItemPropertiesDialog"))
        assertFalse("InventoryScreen must remove GiveInventoryItemDialog", infoSrc.contains("fun GiveInventoryItemDialog"))
        assertTrue(
            "InventoryDialogs must provide UUID copy controls, directory search, and UUID fallback",
            inventoryDialogsSrc.contains("inventory_properties_copy_item_uuid") &&
                inventoryDialogsSrc.contains("inventory_properties_copy_asset_uuid") &&
                inventoryDialogsSrc.contains("searchPeople(") &&
                inventoryDialogsSrc.contains("parseFallbackUuid("),
        )
        assertTrue("InventoryScreen must support detach", infoSrc.contains("detachInventoryItem") && infoSrc.contains("inventory_sheet_detach_item"))
        assertTrue("InventoryScreen must support rez", infoSrc.contains("rezInventoryItem") && infoSrc.contains("inventory_sheet_rez_item"))
        assertTrue("InventoryScreen must retain asset upload", infoSrc.contains("inventory_upload_asset"))

        assertFalse("MoreScreens must remove MoreScreen.OBJECTS", moreSrc.contains("MoreScreen.OBJECTS"))
        assertFalse("InfoScreens must delete ParcelScreen", infoSrc.contains("fun ParcelScreen("))
        assertFalse("InfoScreens must delete ObjectsScreen", infoSrc.contains("fun ObjectsScreen("))

        assertTrue("AreaSearchPanel must support sitOn", areaSrc.contains("session.sitOn(") && areaSrc.contains("area_search_sit_"))
        assertTrue("AreaSearchPanel must support standUp", areaSrc.contains("session.standUp()") && areaSrc.contains("area_search_stand_"))
        assertTrue("AreaSearchPanel must open ObjectDetailsDialog", areaSrc.contains("ObjectDetailsDialog(") && areaSrc.contains("area_search_inspect_"))
    }
}
