package app.linkpoint.viewer.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract tests guarding the Lumiya-inspired UX & visual declutter pass across
 * the Top Bar, 3D World HUD, Chat/Inventory chrome, and categorized More hub.
 */
class DeclutterUiContractTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun topBarConsolidatesAccountActionsIntoAccountHubSheet() {
        val root = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")
        val headerFn = root.substringAfter("fun HeaderActionIcons(")
            .substringBefore("@Composable\nprivate fun")

        assertTrue("Top Bar must expose L$ balance pill", headerFn.contains("topbar_balance_pill"))
        assertTrue("Top Bar must expose Theme & Layout button", headerFn.contains("topbar_appearance_button"))
        assertTrue("Top Bar must expose consolidated Account Hub button", headerFn.contains("topbar_account_hub_button"))
        assertTrue("Account Hub must open a themed ModalBottomSheet", headerFn.contains("account_hub_sheet"))

        // Log Out must live inside the Account Hub sheet, never directly beside Theme/Profile in the top bar.
        val sheetStart = headerFn.indexOf("account_hub_sheet")
        val logoutIdx = headerFn.indexOf("topbar_logout_button")
        val myProfileIdx = headerFn.indexOf("topbar_my_profile_button")
        assertTrue("Log Out must be placed inside Account Hub sheet", sheetStart >= 0 && logoutIdx > sheetStart)
        assertTrue("My Profile must be placed inside Account Hub sheet", myProfileIdx > sheetStart)
    }

    @Test
    fun worldHudUsesCompactEssentialsAndExpandableToolsAndCameraClusters() {
        val world = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt")

        assertTrue("World HUD must expose TOOLS_MENU enum state", world.contains("TOOLS_MENU"))
        assertTrue("World HUD must expose Quick Prefs essential chip", world.contains("world_quick_prefs_chip"))
        assertTrue("World HUD must expose AO essential chip", world.contains("world_ao_chip"))
        assertTrue("World HUD must expose Tools drawer toggle chip", world.contains("world_tools_menu_chip"))
        assertTrue("World HUD must render themed World Tools drawer", world.contains("world_tools_drawer"))
        assertTrue("World HUD must expose Lumiya-style expandable Cam toggle", world.contains("world_cam_controls_toggle"))
        assertTrue("World HUD must preserve hover height chip", world.contains("world_hover_chip"))
        assertTrue("World HUD must preserve movement style toggle", world.contains("world_movement_style_toggle"))
        assertTrue("World HUD must gate compact Filament/GLES stats behind showRenderStats", world.contains("else if (showRenderStats)") && world.contains("world_render_stats_overlay"))
        assertTrue("World Tools drawer must expose Stats show/hide toggle chip", world.contains("world_stats_toggle_chip") && world.contains("setShowRenderStats"))
    }

    @Test
    fun chatComposerEmbedsInlineSayShoutToggleAndReclaimsVerticalSpace() {
        val chat = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt")
        val localChatBlock = chat.substringAfter("private fun LocalChat(").substringBefore("private fun Messages(")

        assertTrue("LocalChat must pass leadingControl into Composer", localChatBlock.contains("leadingControl ="))
        assertTrue("Inline Say/Shout pill must keep chat_shout_switch testTag", localChatBlock.contains("chat_shout_switch"))
        assertFalse("LocalChat must not stack a full-height ThemedSwitchRow above Composer", localChatBlock.contains("ThemedSwitchRow"))
    }

    @Test
    fun moreTabRendersProfileCardQuickTilesAndCategorizedSections() {
        val more = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/MoreScreens.kt")

        assertTrue("More tab must keep My Profile card tag", more.contains("more_item_my_profile"))
        assertTrue("More tab must render 2x2 Quick-Access tile grid", more.contains("more_quick_tiles"))
        assertTrue("More tab must group Avatar & Creation section", more.contains("Avatar & Creation"))
        assertTrue("More tab must group World & Social section", more.contains("World & Social"))
        assertTrue("More tab must group Viewer & System section", more.contains("Viewer & System"))
        assertTrue("More tab must keep per-item test tags", more.contains("more_item_\${"))
    }
}
