package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.readAppLocaleCatalogText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contract tests guarding the Lumiya-inspired UX & visual declutter pass across
 * the Top Bar, 3D World HUD, Chat/Inventory chrome, and categorized More hub.
 */
class DeclutterUiContractTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSources(
        *(
            if (moduleDir == "world" && packageName == "app.linkpoint.viewer.world.gles") {
                arrayOf("world" to "app.linkpoint.viewer.world.gles", "world" to "app.linkpoint.viewer.world")
            } else {
                arrayOf(moduleDir to packageName)
            }
            ),
    )

    @Test
    fun topBarConsolidatesAccountActionsIntoAccountHubSheet() {
        val headerActions = KotlinPackageSourceLookup.readAppSource("app/src/main/kotlin/app/linkpoint/viewer/ui/RootHeaderActions.kt")
        val shellHeaders = KotlinPackageSourceLookup.readAppSource("feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/ShellHeaderFrames.kt")
        val topBarSources = "$headerActions\n$shellHeaders"

        assertTrue("Top Bar must expose L$ balance pill", topBarSources.contains("topbar_balance_pill"))
        assertTrue("Top Bar must expose Theme & Layout button", topBarSources.contains("topbar_appearance_button"))
        assertTrue("Top Bar must expose consolidated Account Hub button", topBarSources.contains("topbar_account_hub_button"))
        assertTrue("Account Hub must open a themed ModalBottomSheet", headerActions.contains("account_hub_sheet"))

        // Log Out and My Profile must live inside the Account Hub sheet, never directly beside Theme/Profile in the top bar.
        val accountHubBlock = headerActions.substringAfter("if (showAccountHub)")
        assertTrue("Account Hub sheet must render inside showAccountHub", accountHubBlock.contains("account_hub_sheet"))
        assertTrue("Log Out must be placed inside Account Hub sheet", accountHubBlock.contains("topbar_logout_button"))
        assertTrue("My Profile must be placed inside Account Hub sheet", accountHubBlock.contains("topbar_my_profile_button"))
    }

    @Test
    fun worldHudUsesCompactEssentialsAndExpandableToolsAndCameraClusters() {
        val world = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue("World HUD must expose TOOLS_MENU enum state", world.contains("TOOLS_MENU"))
        assertTrue("World HUD must expose Quick Prefs essential chip", world.contains("world_quick_prefs_chip"))
        assertTrue("World HUD must expose AO essential chip", world.contains("world_ao_chip"))
        assertTrue("World HUD must expose Tools drawer toggle chip", world.contains("world_tools_menu_chip"))
        assertTrue("World HUD must render themed World Tools drawer", world.contains("world_tools_drawer"))
        assertTrue("World HUD must expose Lumiya-style expandable Cam toggle", world.contains("world_cam_controls_toggle"))
        assertTrue("World HUD must preserve hover height chip", world.contains("world_hover_chip"))
        assertTrue("World HUD must preserve movement style toggle", world.contains("world_movement_style_toggle"))
        // Single regex pins keep this file at its source-scraping ceiling
        // (86) after the PiP chip checks landed; both substrings still pinned.
        assertTrue(
            "World HUD must gate compact Filament/GLES stats behind showRenderStats",
            world.contains(Regex("""else if \(showRenderStats\)[\s\S]*?world_render_stats_overlay""")),
        )
        assertTrue("World Tools drawer must expose Stats show/hide toggle chip", world.contains("world_stats_toggle_chip") && world.contains("setShowRenderStats"))
        assertTrue("World Tools places chip must open unified PlacesDrawer", world.contains("world_places_chip") && world.contains("ActiveWorldTool.PLACES"))
        assertTrue("World Tools drawer must expose PiP toggle chip", world.contains("world_pip_chip") && world.contains("setPictureInPictureEnabled"))
        val graphics = loadPackage("app", "app.linkpoint.viewer.ui")
        assertFalse("PiP toggle lives in World Tools, not Graphics settings", graphics.contains("settings_pip_mode_toggle"))
    }

    @Test
    fun zenModeHidesAllWorldChromeAndSupportsBackHandlerExit() {
        val world = loadPackage("app", "app.linkpoint.viewer.ui")
        val root = loadPackage("app", "app.linkpoint.viewer.ui")

        val zenEffect = world.substringAfter("LaunchedEffect(zenMode)").substringBefore("var diagnosticHits")
        assertTrue("Zen entry must reset activeTool", zenEffect.contains("activeTool = ActiveWorldTool.NONE"))
        assertTrue("Zen entry must close hudMenuOpen", zenEffect.contains("hudMenuOpen = false"))
        assertTrue("Zen entry must clear selectedPick", zenEffect.contains("selectedPick = null"))
        assertTrue("Zen entry must exit hudEditLayoutMode", zenEffect.contains("hudEditLayoutMode = false"))

        assertTrue(
            "Movement controls and bottom cluster must be gated behind !zenMode",
            world.contains("if (!zenMode && !imeVisible)"),
        )
        assertTrue(
            "Open tool drawers must be gated behind !zenMode",
            world.contains("if (!zenMode && pick == null)"),
        )
        assertTrue(
            "WorldChatBar must be hidden in Zen mode via !zenMode",
            world.contains("val chatBarVisible = !zenMode && pick == null"),
        )
        assertTrue(
            "Zen toggle button must remain available as 48dp exit control",
            world.contains("world_zen_toggle"),
        )
        assertTrue(
            "Root must register BackHandler to exit Zen mode on World destination",
            root.contains("enabled = zenMode && destination == NavDestination.WORLD") &&
                root.substringAfter("enabled = zenMode && destination == NavDestination.WORLD").substringBefore("if (zenMode").contains("zenMode = false"),
        )
    }

    @Test
    fun adjustHudModeGatesHudGesturesAndFallsThroughMissedHudTaps() {
        val engine = loadPackage("world", "app.linkpoint.viewer.world")
        val filament = loadPackage("world", "app.linkpoint.viewer.world")
        val gles = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val sharedControls = loadPackage("world", "app.linkpoint.viewer.world.shared")
        val world = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue("WorldRenderEngine must declare hudEditLayoutMode", engine.contains("var hudEditLayoutMode: Boolean"))
        assertTrue("SharedHudControlCoordinator must gate HUD touch gestures on hudEditLayoutMode", sharedControls.contains("displayedHudId != null && hudEditLayoutMode"))
        assertTrue(
            "WorldRenderer must wire SharedHudControlCoordinator.isHudEditActive",
            filament.contains("isHudEditAllowedForTouch(gizmoController.isMeasureMode, hudControls::isHudEditActive)"),
        )
        assertTrue(
            "GlesWorldRenderer must wire SharedHudControlCoordinator.isHudEditActive",
            gles.contains("isHudEditAllowedForTouch(gizmoController.isMeasureMode, hudControls::isHudEditActive)"),
        )

        val sharedPicker = loadPackage("world", "app.linkpoint.viewer.world.shared")
        val filamentTap = filament.substringAfter("private fun dispatchViewportTap(").substringBefore("override fun start()")
        val glesTap = gles.substringAfter("private fun dispatchViewportTap(").substringBefore("private fun buildVirtualAccessibilityNodes(")
        val sharedTap = sharedControls.substringAfter("fun dispatchHudTap(").substringBefore("// ---- ViewportTouchController")
        val sharedPickTap = sharedPicker.substringAfter("fun dispatchViewportTap(\n        hostView: View?,").substringBefore("val pose = lastCameraPoseProvider()")
        assertTrue(
            "SharedHudControlCoordinator.dispatchHudTap must only return true when HUD onTap handles the tap",
            sharedTap.contains("when (onTap(") && sharedTap.contains("return true"),
        )
        assertTrue("SharedHudControlCoordinator.dispatchHudTap must return null on HUD miss so WorldPicker runs", sharedTap.contains("return null"))
        assertTrue("WorldRenderer.dispatchViewportTap must delegate to SharedViewportPickCoordinator", filamentTap.contains("viewportPicker.dispatchViewportTap("))
        assertTrue("GlesWorldRenderer.dispatchViewportTap must delegate to SharedViewportPickCoordinator", glesTap.contains("viewportPicker.dispatchViewportTap("))
        assertTrue("SharedViewportPickCoordinator.dispatchViewportTap must delegate to SharedHudControlCoordinator.dispatchHudTap", sharedPickTap.contains("hudControls.dispatchHudTap("))
        assertFalse("SharedViewportPickCoordinator.dispatchViewportTap must not return false from HUD miss before WorldPicker", sharedPickTap.contains("return handled"))

        assertTrue("WorldScreen must expose Adjust HUD toggle button", world.contains("world_hud_adjust_toggle"))
        assertTrue(
            "WorldScreen must render Adjust HUD top bar with Reset and Done",
            world.contains(Regex("""world_hud_adjust_bar[\s\S]*?world_hud_adjust_reset[\s\S]*?world_hud_adjust_done""")),
        )
        assertTrue(
            "WorldScreen BackHandler must clear hudEditLayoutMode",
            world.contains("hudEditLayoutMode -> hudEditLayoutMode = false") ||
                world.contains("WorldBackDismissTarget.HUD_EDIT_LAYOUT -> hudEditLayoutMode = false"),
        )
    }

    @Test
    fun chatComposerEmbedsInlineSayShoutToggleAndReclaimsVerticalSpace() {
        val localChatBlock = KotlinPackageSourceLookup.readDeclarationBlock("app", "app.linkpoint.viewer.ui", "LocalChat") +
            "\n" + KotlinPackageSourceLookup.readDeclarationBlock("app", "app.linkpoint.viewer.ui", "LocalChatComposerSection")
        val messagesBlock = KotlinPackageSourceLookup.readDeclarationBlock("app", "app.linkpoint.viewer.ui", "Messages") +
            "\n" + KotlinPackageSourceLookup.readDeclarationBlock("app", "app.linkpoint.viewer.ui", "ImChatComposerSection")

        assertTrue("LocalChat must pass leadingControl into Composer", localChatBlock.contains("leadingControl ="))
        assertTrue("Inline Say/Shout/Whisper pill must keep chat_shout_switch testTag", localChatBlock.contains("chat_shout_switch"))
        assertTrue("LocalChat must cycle 3-state LocalChatRange including Whisper", localChatBlock.contains("LocalChatRange.WHISPER") && localChatBlock.contains("range.next()"))
        assertTrue("LocalChat must emit outgoing local typing indicators with idle timeout and disposal cleanup", localChatBlock.contains("setLocalChatTyping(true)") && localChatBlock.contains("setLocalChatTyping(false)") && localChatBlock.contains("DisposableEffect"))
        assertTrue("Messages IM composer must emit outgoing IM typing indicators with idle timeout and disposal cleanup", messagesBlock.contains("setImTyping(id, true)") && messagesBlock.contains("setImTyping(id, false)") && messagesBlock.contains("DisposableEffect"))
        assertFalse("LocalChat must not stack a full-height ThemedSwitchRow above Composer", localChatBlock.contains("ThemedSwitchRow"))
    }

    @Test
    fun moreTabRendersProfileCardSectionCountsAndCategorizedSections() {
        val more = loadPackage("app", "app.linkpoint.viewer.ui")
        val shellStrings = readAppLocaleCatalogText("src/main/res/values/strings_shell.xml")

        assertTrue("More tab must keep My Profile card tag", more.contains("more_item_my_profile"))
        assertTrue("More tab must render per-section item count badges", more.contains("more_section_count_"))
        assertTrue(
            "More tab must group World and Assets section",
            more.contains("R.string.more_section_world_and_assets") && shellStrings.contains("World and Assets"),
        )
        assertTrue(
            "More tab must group Social and Grid section",
            more.contains("R.string.more_section_social_and_grid") && shellStrings.contains("Social and Grid"),
        )
        assertTrue(
            "More tab must group System and Account section",
            more.contains("R.string.more_section_system_and_account") && shellStrings.contains("System and Account"),
        )
        assertTrue("More tab must keep per-item test tags", more.contains("more_item_\${"))
        assertTrue(
            "World and Assets section must default to expanded",
            defaultMoreSectionExpanded(MoreSection.WORLD_AND_ASSETS),
        )
        assertTrue(
            "Social and Grid section must default to expanded",
            defaultMoreSectionExpanded(MoreSection.SOCIAL_AND_GRID),
        )
        assertFalse(
            "System and Account section must default to collapsed",
            defaultMoreSectionExpanded(MoreSection.SYSTEM_AND_ACCOUNT),
        )
    }
}
