package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.viewer.R
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.resolveLocaleCatalogFile
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.DesktopAccentBand
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.resolveDesktopBarForegroundColors
import app.linkpoint.viewer.ui.components.resolveDesktopInlineChatInputBorder
import app.linkpoint.viewer.ui.components.resolveDesktopMenuBarTriggerBorder
import app.linkpoint.viewer.ui.components.resolveDesktopSurfaceForegroundColor
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarBackdropColor
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderColors
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarFocusIndicatorShape
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.sqrt
import app.linkpoint.viewer.uistate.R as UiStateR

class DesktopChromeModelTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun menuGroupsMatchSevenCanonicalFmenuEntriesAndTwentyViewFloaters() {
        assertEquals(
            listOf(
                R.string.shell_desktop_menu_file,
                R.string.shell_desktop_menu_edit,
                R.string.shell_desktop_menu_view,
                R.string.shell_desktop_menu_world,
                R.string.shell_desktop_menu_avatar,
                R.string.shell_desktop_menu_build,
                R.string.shell_desktop_menu_help,
            ),
            DesktopMenuId.entries.map { it.labelRes },
        )

        val floaters = defaultDesktopFloaters()
        assertEquals(20, floaters.size)

        val viewItems = buildDesktopMenuItems(DesktopMenuId.VIEW, floaters)
        assertEquals(20, viewItems.size)
        assertTrue(viewItems.all { it.action is DesktopMenuAction.ToggleFloater })
        assertTrue(viewItems.all { it.labelRes != null && it.labelRes != 0 })
    }

    @Test
    fun staticMenuItemsAndDockButtonsUseStringResourcesAcrossAllLocales() {
        val floaters = defaultDesktopFloaters()
        val staticMenus = listOf(
            DesktopMenuId.FILE,
            DesktopMenuId.EDIT,
            DesktopMenuId.WORLD,
            DesktopMenuId.AVATAR,
            DesktopMenuId.BUILD,
            DesktopMenuId.HELP,
        )
        for (menuId in staticMenus) {
            val interactiveItems = buildDesktopMenuItems(menuId, floaters).filterNot { it.isSeparator }
            assertTrue("Menu $menuId must have interactive items", interactiveItems.isNotEmpty())
            for (item in interactiveItems) {
                assertNotEquals("Menu item ${item.id} must use a valid resource ID", 0, item.labelRes)
            }
        }

        for (btn in DesktopDockButtonId.entries) {
            assertNotEquals("Dock button ${btn.id} must define valid labelRes", 0, btn.labelRes)
            assertNotEquals(
                "Dock button ${btn.id} must define valid contentDescriptionRes",
                0,
                btn.contentDescriptionRes,
            )
        }

        // Verify all 11 strings_shell.xml catalogs define the new desktop menu & dock keys.
        val resDir = listOf(
            File("src/main/res"),
            File("app/src/main/res"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/res from ${File(".").absolutePath}")

        val expectedLocales = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val requiredKeys = listOf(
            "shell_desktop_menu_file",
            "shell_desktop_menu_edit",
            "shell_desktop_menu_view",
            "shell_desktop_menu_world",
            "shell_desktop_menu_avatar",
            "shell_desktop_menu_build",
            "shell_desktop_menu_help",
            "shell_desktop_dock_fly",
            "shell_desktop_dock_fly_cd",
            "shell_desktop_dock_sit",
            "shell_desktop_dock_snap",
            "shell_desktop_dock_mini",
            "shell_desktop_dock_inv",
            "shell_desktop_dock_home",
            "shell_desktop_dock_ao",
            "shell_desktop_dock_sun",
            "shell_desktop_menu_item_file_upload",
            "shell_desktop_menu_item_edit_undo",
            "shell_desktop_menu_item_world_teleport_home",
            "shell_desktop_menu_item_avatar_appearance",
            "shell_desktop_menu_item_avatar_force_rebake",
            "shell_desktop_menu_item_avatar_reset_skeleton",
            "shell_desktop_menu_item_build_tools",
            "shell_desktop_menu_item_help_about",
        )
        for (locale in expectedLocales) {
            val xml = resolveLocaleCatalogFile(resDir, locale, "strings_shell.xml").readText()
            for (key in requiredKeys) {
                assertTrue("Missing $key in $locale/strings_shell.xml", xml.contains("""name="$key""""))
            }
        }
    }

    @Test
    fun staticMenuItemsCarryLocalizedLabelResources() {
        val floaters = defaultDesktopFloaters()
        val staticItems = listOf(
            DesktopMenuId.FILE,
            DesktopMenuId.EDIT,
            DesktopMenuId.WORLD,
            DesktopMenuId.AVATAR,
            DesktopMenuId.BUILD,
            DesktopMenuId.HELP,
        ).flatMap { buildDesktopMenuItems(it, floaters) }
        assertEquals(
            mapOf(
                "file_upload" to R.string.shell_desktop_menu_item_file_upload,
                "file_snapshot" to R.string.shell_desktop_menu_item_file_snapshot,
                "file_preferences" to R.string.shell_desktop_menu_item_file_preferences,
                "file_appearance" to R.string.shell_desktop_menu_item_file_appearance,
                "file_logout" to R.string.shell_desktop_menu_item_file_logout,
                "edit_undo" to R.string.shell_desktop_menu_item_edit_undo,
                "edit_redo" to R.string.shell_desktop_menu_item_edit_redo,
                "edit_profile" to R.string.shell_desktop_menu_item_edit_profile,
                "edit_outfits" to R.string.shell_desktop_menu_item_edit_outfits,
                "edit_ao" to R.string.shell_desktop_menu_item_edit_ao,
                "edit_gestures" to R.string.shell_desktop_menu_item_edit_gestures,
                "world_teleport_home" to R.string.shell_desktop_menu_item_world_teleport_home,
                "world_map" to R.string.shell_desktop_menu_item_world_map,
                "world_minimap" to R.string.shell_desktop_menu_item_world_minimap,
                "world_places" to R.string.shell_desktop_menu_item_world_places,
                "world_fly" to R.string.shell_desktop_menu_item_world_fly,
                "world_sit" to R.string.shell_desktop_menu_item_world_sit,
                "world_environment" to R.string.shell_desktop_menu_item_world_environment,
                "world_parcel" to R.string.shell_desktop_menu_item_world_parcel,
                "avatar_appearance" to R.string.shell_desktop_menu_item_avatar_appearance,
                "avatar_force_rebake" to R.string.shell_desktop_menu_item_avatar_force_rebake,
                "avatar_reset_skeleton" to R.string.shell_desktop_menu_item_avatar_reset_skeleton,
                "build_tools" to R.string.shell_desktop_menu_item_build_tools,
                "build_focus" to R.string.shell_desktop_menu_item_build_focus,
                "build_move" to R.string.shell_desktop_menu_item_build_move,
                "build_rotate" to R.string.shell_desktop_menu_item_build_rotate,
                "build_stretch" to R.string.shell_desktop_menu_item_build_stretch,
                "build_script_debug" to R.string.shell_desktop_menu_item_build_script_debug,
                "build_area_search" to R.string.shell_desktop_menu_item_build_area_search,
                "help_shortcuts" to R.string.shell_desktop_menu_item_help_shortcuts,
                "help_diagnostics" to R.string.shell_desktop_menu_item_help_diagnostics,
                "help_avatar_health" to R.string.shell_desktop_menu_item_help_avatar_health,
                "help_cache" to R.string.shell_desktop_menu_item_help_cache,
                "help_about" to R.string.shell_desktop_menu_item_help_about,
            ),
            staticItems.filter { !it.isSeparator }.associate { it.id to it.labelRes },
        )
        assertTrue(
            staticItems.filter { it.isSeparator }.all { it.labelRes == null },
        )
        val viewItems = buildDesktopMenuItems(DesktopMenuId.VIEW, floaters)
        assertEquals(
            mapOf(
                "view_floater_radar" to R.string.shell_desktop_floater_radar,
                "view_floater_map" to R.string.shell_desktop_floater_map,
                "view_floater_teleport" to R.string.shell_desktop_floater_teleport,
                "view_floater_parcel" to R.string.shell_desktop_floater_parcel,
                "view_floater_objects" to R.string.shell_desktop_floater_objects,
                "view_floater_chat" to R.string.shell_desktop_floater_chat,
                "view_floater_friends" to R.string.shell_desktop_floater_friends,
                "view_floater_groups" to R.string.shell_desktop_floater_groups,
                "view_floater_notices" to R.string.shell_desktop_floater_notices,
                "view_floater_mute_list" to R.string.shell_desktop_floater_mute_list,
                "view_floater_inventory" to R.string.shell_desktop_floater_inventory,
                "view_floater_outfits" to R.string.shell_desktop_floater_outfits,
                "view_floater_profile" to R.string.shell_desktop_floater_profile,
                "view_floater_transactions" to R.string.shell_desktop_floater_transactions,
                "view_floater_search" to R.string.shell_desktop_floater_search,
                "view_floater_settings" to R.string.shell_desktop_floater_settings,
                "view_floater_cache" to R.string.shell_desktop_floater_cache,
                "view_floater_diagnostics" to R.string.shell_desktop_floater_diagnostics,
                "view_floater_offline_grid" to R.string.shell_desktop_floater_offline_grid,
                "view_floater_grid_console" to R.string.shell_desktop_floater_grid_console,
            ),
            viewItems.associate { it.id to it.labelRes },
        )
        assertEquals(
            floaters.map { it.titleRes },
            viewItems.map { it.labelRes },
        )
        assertTrue(floaters.all { it.titleRes != 0 })
    }

    @Test
    fun viewMenuCheckmarkShownOnlyWhenFloaterIsOpenAndNotMinimized() {
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "chat" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                "map" -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        val viewItems = buildDesktopMenuItems(DesktopMenuId.VIEW, floaters).associateBy { it.id }
        assertEquals(true, viewItems["view_floater_inventory"]?.checked)
        assertEquals(false, viewItems["view_floater_chat"]?.checked)
        assertEquals(false, viewItems["view_floater_map"]?.checked)
    }

    @Test
    fun dockPaletteHasTwelveEntriesAndEightCanonicalDefaults() {
        assertEquals(12, DesktopDockButtonId.entries.size)
        assertEquals(
            listOf("fly", "sit", "snap", "mini", "inv", "home", "ao", "sun"),
            DesktopDockButtonId.DEFAULT_DOCK_IDS.map { it.id },
        )
        val defaults = defaultDesktopDockButtons(activeIds = setOf(DesktopDockButtonId.FLY, DesktopDockButtonId.AO))
        assertEquals(8, defaults.size)
        assertTrue(defaults.first { it.id == DesktopDockButtonId.FLY }.active)
        assertTrue(defaults.first { it.id == DesktopDockButtonId.AO }.active)
        assertFalse(defaults.first { it.id == DesktopDockButtonId.SNAP }.active)
    }

    @Test
    fun dockButtonsCarryLocalizedLabelAndContentDescriptionResources() {
        assertEquals(
            mapOf(
                "fly" to (R.string.shell_desktop_dock_fly to R.string.shell_desktop_dock_fly_cd),
                "sit" to (R.string.shell_desktop_dock_sit to R.string.shell_desktop_dock_sit_cd),
                "snap" to (R.string.shell_desktop_dock_snap to R.string.shell_desktop_dock_snap_cd),
                "mini" to (R.string.shell_desktop_dock_mini to R.string.shell_desktop_dock_mini_cd),
                "inv" to (R.string.shell_desktop_dock_inv to R.string.shell_desktop_dock_inv_cd),
                "home" to (R.string.shell_desktop_dock_home to R.string.shell_desktop_dock_home_cd),
                "ao" to (R.string.shell_desktop_dock_ao to R.string.shell_desktop_dock_ao_cd),
                "sun" to (R.string.shell_desktop_dock_sun to R.string.shell_desktop_dock_sun_cd),
                "build" to (R.string.shell_desktop_dock_build to R.string.shell_desktop_dock_build_cd),
                "map" to (R.string.shell_desktop_dock_map to R.string.shell_desktop_dock_map_cd),
                "radar" to (R.string.shell_desktop_dock_radar to R.string.shell_desktop_dock_radar_cd),
                "voice" to (R.string.shell_desktop_dock_voice to R.string.shell_desktop_dock_voice_cd),
            ),
            DesktopDockButtonId.entries.associate { it.id to (it.labelRes to it.contentDescriptionRes) },
        )
    }

    @Test
    fun waiAriaMenuNavigationSupportsAllTraversalKeysAndFocusRestoration() {
        val floaters = defaultDesktopFloaters()
        var nav = DesktopMenuNavigationState()

        // Header Right / Left / End / Home
        var res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionRight, floaters)
        assertTrue(res.consumed)
        nav = res.state
        assertEquals(1, nav.focusedMenuIndex)
        assertNull(nav.openMenu)

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveEnd, floaters)
        nav = res.state
        assertEquals(DesktopMenuId.entries.lastIndex, nav.focusedMenuIndex)

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionRight, floaters)
        nav = res.state
        assertEquals(0, nav.focusedMenuIndex)

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionLeft, floaters)
        nav = res.state
        assertEquals(DesktopMenuId.entries.lastIndex, nav.focusedMenuIndex)

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveHome, floaters)
        nav = res.state
        assertEquals(0, nav.focusedMenuIndex)

        // Down opens File dropdown and focuses item 0
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters)
        nav = res.state
        assertEquals(DesktopMenuId.FILE, nav.openMenu)
        assertEquals(0, nav.activeItemIndex)

        // Down skips separator between index 1 and index 3
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters)
        nav = res.state
        assertEquals(1, nav.activeItemIndex)
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters)
        nav = res.state
        val fileItems = buildDesktopMenuItems(DesktopMenuId.FILE, floaters)
        assertFalse(fileItems[nav.activeItemIndex].isSeparator)
        assertEquals("file_preferences", fileItems[nav.activeItemIndex].id)

        // End / Home inside dropdown
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveEnd, floaters)
        nav = res.state
        assertEquals("file_logout", fileItems[nav.activeItemIndex].id)
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveHome, floaters)
        nav = res.state
        assertEquals("file_upload", fileItems[nav.activeItemIndex].id)

        // Right switches to Edit menu and focuses first item
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionRight, floaters)
        nav = res.state
        assertEquals(DesktopMenuId.EDIT, nav.openMenu)
        assertEquals(1, nav.focusedMenuIndex)
        assertEquals(0, nav.activeItemIndex)

        // Enter invokes action, closes menu without restoring header focus, and requests focus release
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.Enter, floaters)
        assertEquals(DesktopMenuAction.Undo, res.invokedAction)
        assertNull(res.state.openMenu)
        assertNull(res.state.restoreFocusToMenuIndex)
        assertTrue(res.releaseFocus)

        // NumPadEnter and Spacebar behave identically to Enter on interactive items
        for (activationKey in listOf(Key.NumPadEnter, Key.Spacebar)) {
            val reopened = DesktopMenuNavigationReducer.openMenu(1, floaters)
            val activated = DesktopMenuNavigationReducer.onKeyDown(reopened, activationKey, floaters)
            assertEquals(DesktopMenuAction.Undo, activated.invokedAction)
            assertNull(activated.state.openMenu)
            assertNull(activated.state.restoreFocusToMenuIndex)
            assertTrue("Expected releaseFocus=true for $activationKey", activated.releaseFocus)
        }

        // Escape closes menu and restores focus to triggering header without releasing focus
        nav = DesktopMenuNavigationReducer.openMenu(2, floaters)
        assertEquals(DesktopMenuId.VIEW, nav.openMenu)
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.Escape, floaters)
        assertNull(res.state.openMenu)
        assertEquals(2, res.state.restoreFocusToMenuIndex)
        assertFalse(res.releaseFocus)
    }

    @Test
    fun waiAriaMenuNavigationRtlReversesHorizontalArrowsWhilePreservingHomeEndAndVerticalKeys() {
        val floaters = defaultDesktopFloaters()
        val lastMenuIndex = DesktopMenuId.entries.lastIndex
        val lastMenuId = DesktopMenuId.entries[lastMenuIndex]

        // Default isRtl = false preserves LTR direction for both closed headers and open dropdowns.
        val defaultClosedRight = DesktopMenuNavigationReducer.onKeyDown(
            DesktopMenuNavigationState(focusedMenuIndex = 0),
            Key.DirectionRight,
            floaters,
        )
        assertEquals(1, defaultClosedRight.state.focusedMenuIndex)
        val defaultOpenRight = DesktopMenuNavigationReducer.onKeyDown(
            DesktopMenuNavigationReducer.openMenu(0, floaters),
            Key.DirectionRight,
            floaters,
        )
        assertEquals(DesktopMenuId.EDIT, defaultOpenRight.state.openMenu)
        assertEquals(1, defaultOpenRight.state.focusedMenuIndex)

        // Closed header traversal in RTL: DirectionLeft advances logically (+1), DirectionRight retreats (-1).
        var nav = DesktopMenuNavigationState()
        var res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionLeft, floaters, isRtl = true)
        assertTrue(res.consumed)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state
        assertEquals(1, nav.focusedMenuIndex)
        assertNull(nav.openMenu)

        // MoveEnd still targets logical lastIndex (visual end in RTL).
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveEnd, floaters, isRtl = true)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state
        assertEquals(lastMenuIndex, nav.focusedMenuIndex)

        // DirectionLeft at lastIndex wraps to 0.
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionLeft, floaters, isRtl = true)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state
        assertEquals(0, nav.focusedMenuIndex)

        // DirectionRight at 0 wraps to lastIndex, and another DirectionRight retreats to lastIndex - 1.
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionRight, floaters, isRtl = true)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state
        assertEquals(lastMenuIndex, nav.focusedMenuIndex)

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionRight, floaters, isRtl = true)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state
        assertEquals(lastMenuIndex - 1, nav.focusedMenuIndex)

        // MoveHome still targets logical index 0 (visual start in RTL).
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveHome, floaters, isRtl = true)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state
        assertEquals(0, nav.focusedMenuIndex)

        // Vertical keys and MoveHome/MoveEnd inside dropdown are unchanged in RTL.
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters, isRtl = true)
        nav = res.state
        assertEquals(DesktopMenuId.FILE, nav.openMenu)
        assertEquals(0, nav.activeItemIndex)

        val fileItems = buildDesktopMenuItems(DesktopMenuId.FILE, floaters)
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters, isRtl = true)
        nav = res.state
        assertEquals(1, nav.activeItemIndex)
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveEnd, floaters, isRtl = true)
        nav = res.state
        assertEquals("file_logout", fileItems[nav.activeItemIndex].id)
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveHome, floaters, isRtl = true)
        nav = res.state
        assertEquals("file_upload", fileItems[nav.activeItemIndex].id)

        // Open dropdown switching in RTL: DirectionLeft opens next menu (+1), DirectionRight opens previous (-1).
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionLeft, floaters, isRtl = true)
        assertTrue(res.consumed)
        assertEquals(UiInteractionSound.BUTTON_TAP, res.sound)
        nav = res.state
        assertEquals(DesktopMenuId.EDIT, nav.openMenu)
        assertEquals(1, nav.focusedMenuIndex)
        assertEquals(0, nav.activeItemIndex)

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionRight, floaters, isRtl = true)
        assertTrue(res.consumed)
        assertEquals(UiInteractionSound.BUTTON_TAP, res.sound)
        nav = res.state
        assertEquals(DesktopMenuId.FILE, nav.openMenu)
        assertEquals(0, nav.focusedMenuIndex)

        // Wraparound while dropdown is open: DirectionRight from 0 -> lastIndex, DirectionLeft from lastIndex -> 0.
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionRight, floaters, isRtl = true)
        assertEquals(UiInteractionSound.BUTTON_TAP, res.sound)
        nav = res.state
        assertEquals(lastMenuId, nav.openMenu)
        assertEquals(lastMenuIndex, nav.focusedMenuIndex)

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionLeft, floaters, isRtl = true)
        assertEquals(UiInteractionSound.BUTTON_TAP, res.sound)
        nav = res.state
        assertEquals(DesktopMenuId.FILE, nav.openMenu)
        assertEquals(0, nav.focusedMenuIndex)
    }

    @Test
    fun waiAriaMenuNavigation_tabDismissesOpenDropdownAndHoverHelpersSyncMenusAndItems() {
        val floaters = defaultDesktopFloaters()

        // Tab is unconsumed when no dropdown is open (allows normal focus traversal out of menubar).
        val closedState = DesktopMenuNavigationState(focusedMenuIndex = 1, openMenu = null)
        val closedTab = DesktopMenuNavigationReducer.onKeyDown(closedState, Key.Tab, floaters)
        assertFalse(closedTab.consumed)
        assertEquals(closedState, closedTab.state)
        assertFalse(closedTab.releaseFocus)
        assertNull(closedTab.sound)

        // Tab closes an open dropdown without restoring header focus, releases focus, and emits close sound.
        val openView = DesktopMenuNavigationReducer.openMenu(2, floaters)
        val openTab = DesktopMenuNavigationReducer.onKeyDown(openView, Key.Tab, floaters)
        assertTrue(openTab.consumed)
        assertNull(openTab.state.openMenu)
        assertEquals(-1, openTab.state.activeItemIndex)
        assertNull(openTab.state.restoreFocusToMenuIndex)
        assertTrue(openTab.releaseFocus)
        assertEquals(UiInteractionSound.DRAWER_CLOSE, openTab.sound)
        assertNull(openTab.invokedAction)

        // Hovering a header while closed must not open a menu.
        val hoverWhileClosed = DesktopMenuNavigationReducer.onHeaderHover(
            state = closedState,
            menuIndex = 0,
            floaters = floaters,
        )
        assertEquals(closedState, hoverWhileClosed)

        // Hovering a sibling header while open switches menus and skips disabled items.
        val openFile = DesktopMenuNavigationReducer.openMenu(0, floaters)
        val switchedToEdit = DesktopMenuNavigationReducer.onHeaderHover(
            state = openFile,
            menuIndex = 1,
            floaters = floaters,
            canUndo = false,
            canRedo = true,
        )
        assertEquals(DesktopMenuId.EDIT, switchedToEdit.openMenu)
        assertEquals(1, switchedToEdit.focusedMenuIndex)
        val editItemsUndoDisabled = buildDesktopMenuItems(
            DesktopMenuId.EDIT,
            floaters,
            canUndo = false,
            canRedo = true,
        )
        assertEquals("edit_redo", editItemsUndoDisabled[switchedToEdit.activeItemIndex].id)

        // Hovering the already-open header is idempotent and preserves activeItemIndex.
        val editWithSelectionMoved = switchedToEdit.copy(activeItemIndex = 3)
        val rehoveredEdit = DesktopMenuNavigationReducer.onHeaderHover(
            state = editWithSelectionMoved,
            menuIndex = 1,
            floaters = floaters,
            canUndo = false,
            canRedo = true,
        )
        assertEquals(editWithSelectionMoved, rehoveredEdit)

        // Hover-switching onto WORLD while disconnected skips disabled world_teleport_home.
        val switchedToOfflineWorld = DesktopMenuNavigationReducer.onHeaderHover(
            state = openFile,
            menuIndex = DesktopMenuId.WORLD.ordinal,
            floaters = floaters,
            isConnected = false,
        )
        assertEquals(DesktopMenuId.WORLD, switchedToOfflineWorld.openMenu)
        assertEquals(DesktopMenuId.WORLD.ordinal, switchedToOfflineWorld.focusedMenuIndex)
        val offlineWorldItems = buildDesktopMenuItems(
            DesktopMenuId.WORLD,
            floaters,
            isConnected = false,
        )
        assertEquals("world_map", offlineWorldItems[switchedToOfflineWorld.activeItemIndex].id)

        // onItemHover updates activeItemIndex for interactive items only.
        val fileItems = buildDesktopMenuItems(DesktopMenuId.FILE, floaters)
        val snapshotIndex = fileItems.indexOfFirst { it.id == "file_snapshot" }
        val separatorIndex = fileItems.indexOfFirst { it.isSeparator }
        assertTrue(snapshotIndex >= 0)
        assertTrue(separatorIndex >= 0)

        val hoveredInteractive = DesktopMenuNavigationReducer.onItemHover(openFile, snapshotIndex, fileItems)
        assertEquals(snapshotIndex, hoveredInteractive.activeItemIndex)

        val hoveredSeparator = DesktopMenuNavigationReducer.onItemHover(hoveredInteractive, separatorIndex, fileItems)
        assertEquals(hoveredInteractive, hoveredSeparator)

        val hoveredOutOfBounds = DesktopMenuNavigationReducer.onItemHover(hoveredInteractive, 999, fileItems)
        assertEquals(hoveredInteractive, hoveredOutOfBounds)

        val undoIndex = editItemsUndoDisabled.indexOfFirst { it.id == "edit_undo" }
        assertTrue(undoIndex >= 0)
        assertFalse(editItemsUndoDisabled[undoIndex].isInteractive)
        val hoveredDisabled = DesktopMenuNavigationReducer.onItemHover(switchedToEdit, undoIndex, editItemsUndoDisabled)
        assertEquals(switchedToEdit, hoveredDisabled)

        val hoveredWhileClosed = DesktopMenuNavigationReducer.onItemHover(closedState, 0, fileItems)
        assertEquals(closedState, hoveredWhileClosed)

        // findHoveredMenuHeaderIndex resolves matching header screen bounds and ignores misses.
        val headerBounds = listOf(
            Rect(left = 0f, top = 0f, right = 80f, bottom = 48f),
            Rect(left = 84f, top = 0f, right = 160f, bottom = 48f),
            null,
        )
        assertEquals(0, findHoveredMenuHeaderIndex(Offset(40f, 24f), headerBounds))
        assertEquals(1, findHoveredMenuHeaderIndex(Offset(100f, 24f), headerBounds))
        assertNull(findHoveredMenuHeaderIndex(Offset(82f, 24f), headerBounds))
        assertNull(findHoveredMenuHeaderIndex(Offset(200f, 100f), headerBounds))
    }

    @Test
    fun shouldReleaseMenuFocusAfterActionDistinguishesWorldCommandsFromFloatersAndModals() {
        val allClosed = defaultDesktopFloaters().map { it.copy(isOpen = false, isMinimized = false) }
        val onlyInventoryOpen = allClosed.map { if (it.id == "inventory") it.copy(isOpen = true) else it }
        val inventoryAndChatOpen = onlyInventoryOpen.map { if (it.id == "chat") it.copy(isOpen = true) else it }
        val onlyMapOpen = allClosed.map { if (it.id == "map") it.copy(isOpen = true) else it }

        // World commands always release menu focus back to the 3D viewport
        for (worldCommand in listOf(
            DesktopMenuAction.Undo,
            DesktopMenuAction.Redo,
            DesktopMenuAction.ToggleBuildTools,
            DesktopMenuAction.BuildModeFocus,
            DesktopMenuAction.BuildModeMove,
            DesktopMenuAction.BuildModeRotate,
            DesktopMenuAction.BuildModeStretch,
            DesktopMenuAction.TeleportHome,
            DesktopMenuAction.ToggleMiniMap,
            DesktopMenuAction.ToggleFly,
            DesktopMenuAction.ToggleSit,
            DesktopMenuAction.ToggleShowFriendsOnly,
        )) {
            assertTrue(
                "Expected $worldCommand to release menu focus",
                shouldReleaseMenuFocusAfterAction(worldCommand, allClosed, isDesktopFloatersMode = true),
            )
        }

        // Opening a floater does NOT release menu focus to viewport (floater must receive focus)
        assertFalse(
            shouldReleaseMenuFocusAfterAction(
                DesktopMenuAction.ToggleFloater("inventory"),
                allClosed,
                isDesktopFloatersMode = true,
            ),
        )
        assertFalse(
            shouldReleaseMenuFocusAfterAction(
                DesktopMenuAction.ToggleWorldMap,
                allClosed,
                isDesktopFloatersMode = true,
            ),
        )

        // Closing the last visible floater releases focus back to viewport; closing one of two does not
        assertTrue(
            shouldReleaseMenuFocusAfterAction(
                DesktopMenuAction.ToggleFloater("inventory"),
                onlyInventoryOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertFalse(
            shouldReleaseMenuFocusAfterAction(
                DesktopMenuAction.ToggleFloater("inventory"),
                inventoryAndChatOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertTrue(
            shouldReleaseMenuFocusAfterAction(
                DesktopMenuAction.ToggleWorldMap,
                onlyMapOpen,
                isDesktopFloatersMode = true,
            ),
        )

        // Actions that open modals, sheets, floaters, or world tool overlays keep focus on the new target
        for (overlayOrFloaterAction in listOf(
            DesktopMenuAction.UploadAsset,
            DesktopMenuAction.TakeSnapshot,
            DesktopMenuAction.OpenPreferences,
            DesktopMenuAction.OpenCommandPalette,
            DesktopMenuAction.OpenAppearance,
            DesktopMenuAction.OpenMyProfile,
            DesktopMenuAction.OpenOutfits,
            DesktopMenuAction.OpenAo,
            DesktopMenuAction.OpenGestures,
            DesktopMenuAction.OpenPlaces,
            DesktopMenuAction.OpenEnvironment,
            DesktopMenuAction.OpenParcel,
            DesktopMenuAction.OpenVoice,
            DesktopMenuAction.OpenScriptDebug,
            DesktopMenuAction.OpenAreaSearch,
            DesktopMenuAction.ShowKeyboardShortcuts,
            DesktopMenuAction.OpenDiagnostics,
            DesktopMenuAction.OpenAvatarHealth,
            DesktopMenuAction.OpenCache,
            DesktopMenuAction.OpenAbout,
        )) {
            assertFalse(
                "Expected $overlayOrFloaterAction not to release menu focus to viewport",
                shouldReleaseMenuFocusAfterAction(overlayOrFloaterAction, allClosed, isDesktopFloatersMode = true),
            )
        }
    }

    @Test
    fun resolveMenuFocusHandoffClassifiesViewportFloaterAndNoOpActions() {
        val allClosed = defaultDesktopFloaters().map { it.copy(isOpen = false, isMinimized = false) }
        val onlyInventoryOpen = allClosed.map { if (it.id == "inventory") it.copy(isOpen = true) else it }
        val inventoryAndChatOpen = onlyInventoryOpen.map { if (it.id == "chat") it.copy(isOpen = true) else it }
        val onlyMapOpen = allClosed.map { if (it.id == "map") it.copy(isOpen = true) else it }
        val mapAndChatOpen = onlyMapOpen.map { if (it.id == "chat") it.copy(isOpen = true) else it }
        val onlyVoiceOpen = allClosed.map { if (it.id == "voice") it.copy(isOpen = true) else it }
        val voiceAndChatOpen = onlyVoiceOpen.map { if (it.id == "chat") it.copy(isOpen = true) else it }

        for (worldCommand in listOf(
            DesktopMenuAction.Undo,
            DesktopMenuAction.Redo,
            DesktopMenuAction.ToggleBuildTools,
            DesktopMenuAction.BuildModeFocus,
            DesktopMenuAction.BuildModeMove,
            DesktopMenuAction.BuildModeRotate,
            DesktopMenuAction.BuildModeStretch,
            DesktopMenuAction.TeleportHome,
            DesktopMenuAction.ToggleMiniMap,
            DesktopMenuAction.ToggleFly,
            DesktopMenuAction.ToggleSit,
            DesktopMenuAction.ToggleShowFriendsOnly,
            DesktopMenuAction.Logout,
        )) {
            assertEquals(
                "Expected $worldCommand to release menu focus to viewport",
                DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT,
                resolveMenuFocusHandoff(worldCommand, allClosed, isDesktopFloatersMode = true),
            )
        }

        // Opening a closed floater via toggle relies on topVisibleFloaterId change
        assertEquals(
            DesktopMenuFocusHandoff.NONE,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleFloater("inventory"),
                allClosed,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.NONE,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleWorldMap,
                allClosed,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.NONE,
            resolveMenuFocusHandoff(
                DesktopMenuAction.OpenVoice,
                allClosed,
                isDesktopFloatersMode = true,
            ),
        )

        // Closing the last visible floater returns focus to viewport
        assertEquals(
            DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleFloater("inventory"),
                onlyInventoryOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleWorldMap,
                onlyMapOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT,
            resolveMenuFocusHandoff(
                DesktopMenuAction.OpenVoice,
                onlyVoiceOpen,
                isDesktopFloatersMode = true,
            ),
        )

        // Closing one floater while another remains visible hands focus to the remaining top floater
        assertEquals(
            DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleFloater("inventory"),
                inventoryAndChatOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleWorldMap,
                mapAndChatOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER,
            resolveMenuFocusHandoff(
                DesktopMenuAction.OpenVoice,
                voiceAndChatOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.NONE,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleFloater("inventory"),
                inventoryAndChatOpen,
                isDesktopFloatersMode = false,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.NONE,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleWorldMap,
                mapAndChatOpen,
                isDesktopFloatersMode = false,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.NONE,
            resolveMenuFocusHandoff(
                DesktopMenuAction.OpenVoice,
                voiceAndChatOpen,
                isDesktopFloatersMode = false,
            ),
        )

        // Floater-opening Open* actions hand focus to top floater in desktop floaters mode only
        for (floaterOpenAction in listOf(
            DesktopMenuAction.OpenPreferences,
            DesktopMenuAction.OpenMyProfile,
            DesktopMenuAction.OpenPlaces,
            DesktopMenuAction.OpenAreaSearch,
            DesktopMenuAction.OpenDiagnostics,
            DesktopMenuAction.OpenCache,
            DesktopMenuAction.OpenOutfits,
            DesktopMenuAction.OpenParcel,
        )) {
            assertEquals(
                "Expected $floaterOpenAction to focus top floater in desktop floaters mode",
                DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER,
                resolveMenuFocusHandoff(floaterOpenAction, allClosed, isDesktopFloatersMode = true),
            )
            assertEquals(
                "Expected $floaterOpenAction to return NONE outside desktop floaters mode",
                DesktopMenuFocusHandoff.NONE,
                resolveMenuFocusHandoff(floaterOpenAction, allClosed, isDesktopFloatersMode = false),
            )
        }

        // Modal, overlay, and navigation actions keep their existing focus handling
        for (modalOrOverlayAction in listOf(
            DesktopMenuAction.UploadAsset,
            DesktopMenuAction.TakeSnapshot,
            DesktopMenuAction.OpenCommandPalette,
            DesktopMenuAction.OpenAppearance,
            DesktopMenuAction.OpenAo,
            DesktopMenuAction.OpenGestures,
            DesktopMenuAction.OpenEnvironment,
            DesktopMenuAction.OpenScriptDebug,
            DesktopMenuAction.ShowKeyboardShortcuts,
            DesktopMenuAction.OpenAvatarHealth,
            DesktopMenuAction.OpenAbout,
            DesktopMenuAction.CycleWindowOrPaneForward,
            DesktopMenuAction.CycleWindowOrPaneBackward,
            DesktopMenuAction.FocusMenuBar,
        )) {
            assertEquals(
                "Expected $modalOrOverlayAction to return NONE",
                DesktopMenuFocusHandoff.NONE,
                resolveMenuFocusHandoff(modalOrOverlayAction, inventoryAndChatOpen, isDesktopFloatersMode = true),
            )
        }
    }

    @Test
    fun desktopShortcutResolverDispatchesCombosAndRespectsInputAndModalGuards() {
        assertEquals(
            DesktopMenuAction.TakeSnapshot,
            resolveDesktopShortcutAction(
                key = Key.S,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(
            DesktopMenuAction.TeleportHome,
            resolveDesktopShortcutAction(
                key = Key.H,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(
            DesktopMenuAction.ToggleBuildTools,
            resolveDesktopShortcutAction(
                key = Key.B,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(
            DesktopMenuAction.ToggleFloater("inventory"),
            resolveDesktopShortcutAction(
                key = Key.I,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )

        // Guard: must NOT intercept when textInputFocused is true
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.I,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = true,
                hasOpenModal = false,
            ),
        )

        // Guard: must NOT intercept when a modal dialog is open
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.B,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = true,
            ),
        )

        // Guard: ignores KeyUp
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.B,
                type = KeyEventType.KeyUp,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        // World-paired shortcuts (like Alt+Shift+S for Sit/Stand) must dispatch via WorldInputController, not Compose
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.S,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(
            DesktopMenuAction.ToggleFloater("search"),
            resolveDesktopShortcutAction(
                key = Key.F,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
    }

    @Test
    fun worldPairedShortcutsNeverDispatchInCompose() {
        val pairedEntries = DesktopShortcutCatalog.ALL.filter { it.pairedWorldAction != null }
        assertTrue(pairedEntries.any { it.action == DesktopMenuAction.ToggleSit })
        assertTrue(pairedEntries.any { it.action == DesktopMenuAction.ToggleFly })

        for (entry in pairedEntries) {
            assertFalse(
                "World-paired shortcut ${entry.action} must have dispatchInCompose = false",
                entry.dispatchInCompose,
            )
            val chord = requireNotNull(entry.chord) {
                "Expected chord for world-paired shortcut ${entry.action}"
            }
            assertNull(
                DesktopShortcutCatalog.resolveComposeAction(
                    key = Key(chord.keyCode),
                    isCtrlPressed = chord.ctrl,
                    isShiftPressed = chord.shift,
                    isAltPressed = chord.alt,
                ),
            )
            assertNull(
                resolveDesktopShortcutAction(
                    key = Key(chord.keyCode),
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = chord.ctrl,
                    isShiftPressed = chord.shift,
                    isAltPressed = chord.alt,
                    textInputFocused = false,
                    hasOpenModal = false,
                ),
            )
        }

        val toggleSit = requireNotNull(pairedEntries.firstOrNull { it.action == DesktopMenuAction.ToggleSit })
        assertEquals(DesktopShortcutCatalog.SIT_OR_STAND_CHORD, toggleSit.chord)
        assertEquals(DesktopShortcutSheetGroup.DESKTOP_MENU, toggleSit.sheetGroup)
        assertEquals(R.string.shell_desktop_shortcut_sit_stand, toggleSit.sheetLabelRes)

        val futurePairedEntry = DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleSit,
            labelRes = R.string.shell_desktop_menu_item_world_sit,
            chord = app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_K, alt = true),
            pairedWorldAction = app.linkpoint.viewer.input.WorldAction.SIT_ON_GROUND,
        )
        assertFalse(futurePairedEntry.dispatchInCompose)

        var rejectedComposeDispatch = false
        try {
            DesktopShortcutEntry(
                action = DesktopMenuAction.ToggleSit,
                labelRes = R.string.shell_desktop_menu_item_world_sit,
                chord = app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_K, alt = true),
                pairedWorldAction = app.linkpoint.viewer.input.WorldAction.SIT_ON_GROUND,
                dispatchInCompose = true,
            )
        } catch (_: IllegalArgumentException) {
            rejectedComposeDispatch = true
        }
        assertTrue(
            "World-paired DesktopShortcutEntry must reject dispatchInCompose = true",
            rejectedComposeDispatch,
        )
    }

    @Test
    fun desktopShortcutCatalogDrivesMenusFloatersAndConflictDetection() {
        val floaters = defaultDesktopFloaters()
        val fileItems = buildDesktopMenuItems(DesktopMenuId.FILE, floaters).associateBy { it.id }
        val worldItems = buildDesktopMenuItems(DesktopMenuId.WORLD, floaters).associateBy { it.id }
        val viewItems = buildDesktopMenuItems(DesktopMenuId.VIEW, floaters).associateBy { it.id }

        assertEquals("Ctrl+Shift+S", fileItems["file_snapshot"]?.shortcutLabel)
        assertEquals("Alt+Shift+S", worldItems["world_sit"]?.shortcutLabel)
        assertEquals("Home", worldItems["world_fly"]?.shortcutLabel)
        assertEquals("Ctrl+F", viewItems["view_floater_search"]?.shortcutLabel)

        val sitStandChord = DesktopShortcutCatalog.SIT_OR_STAND_CHORD
        assertNull(DesktopShortcutCatalog.findConflict(app.linkpoint.viewer.input.WorldAction.SIT_OR_STAND, sitStandChord))
        assertEquals(
            R.string.shell_desktop_menu_item_world_sit,
            DesktopShortcutCatalog.findConflict(app.linkpoint.viewer.input.WorldAction.SIT_ON_GROUND, sitStandChord)?.labelRes,
        )
        assertEquals(
            R.string.shell_desktop_menu_item_file_snapshot,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.SIT_OR_STAND,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_S, shift = true, ctrl = true),
            )?.labelRes,
        )
        assertEquals(
            R.string.shell_split_cockpit_pane_search,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_F, ctrl = true),
            )?.labelRes,
        )
        assertEquals(
            UiStateR.string.shell_desktop_shortcut_command_palette,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_K, ctrl = true),
            )?.labelRes,
        )
        assertEquals(
            R.string.shell_desktop_shortcut_cycle_persistent_side_pane,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_K, shift = true, ctrl = true),
            )?.labelRes,
        )
        assertEquals(
            R.string.shell_desktop_shortcut_cycle_side_pane,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_TAB, ctrl = true),
            )?.labelRes,
        )
        assertEquals(
            R.string.shell_desktop_shortcut_cycle_windows_panes_reverse,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_TAB, shift = true, ctrl = true),
            )?.labelRes,
        )
        assertEquals(
            R.string.shell_desktop_menu_item_file_logout,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_Q, ctrl = true),
            )?.labelRes,
        )
        assertEquals(
            R.string.shell_desktop_menu_item_edit_undo,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_Z, ctrl = true),
            )?.labelRes,
        )
        assertEquals(
            R.string.shell_desktop_menu_item_edit_gestures,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_G, ctrl = true),
            )?.labelRes,
        )
    }

    @Test
    fun ctrlTabAndCtrlShiftTabResolveInComposeWithoutCapturingPlainTab() {
        assertEquals(
            DesktopMenuAction.CycleWindowOrPaneForward,
            resolveDesktopShortcutAction(
                key = Key.Tab,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(
            DesktopMenuAction.CycleWindowOrPaneBackward,
            resolveDesktopShortcutAction(
                key = Key.Tab,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        // Plain Tab and Shift+Tab must remain free for focus traversal
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.Tab,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.Tab,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        // Suppressed during text input and modal dialogs
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.Tab,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = true,
                hasOpenModal = false,
            ),
        )
        assertNull(
            resolveDesktopShortcutAction(
                key = Key.Tab,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = true,
            ),
        )
    }

    @Test
    fun resolveNextDesktopFloaterToFocusCyclesDeterministicallyAndSkipsMinimized() {
        val base = LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1440, heightDp = 900),
        )
        // Close all non-world panels first
        var state = base.copy(
            panels = base.panels.mapValues { (id, panel) ->
                if (id == "world_3d") panel else panel.copy(open = false, minimised = false, stackIndex = 0)
            },
        )
        // 0 open floaters -> null
        assertNull(resolveNextDesktopFloaterToFocus(state, focusedFloaterId = null, reverse = false))

        // 1 open floater + 1 minimized floater -> null
        state = state.copy(
            panels = state.panels +
                ("chat" to state.panels.getValue("chat").copy(open = true, minimised = false, stackIndex = 1)) +
                ("friends" to state.panels.getValue("friends").copy(open = true, minimised = true, stackIndex = 2)),
        )
        assertNull(resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "chat", reverse = false))

        // 3 open non-minimized floaters (registry order: radar, chat, inventory) + 1 minimized (friends)
        state = state.copy(
            panels = state.panels +
                ("radar" to state.panels.getValue("radar").copy(open = true, minimised = false, stackIndex = 1)) +
                ("chat" to state.panels.getValue("chat").copy(open = true, minimised = false, stackIndex = 3)) +
                ("inventory" to state.panels.getValue("inventory").copy(open = true, minimised = false, stackIndex = 2)),
        )

        // Forward cycling from each position
        assertEquals("chat", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "radar", reverse = false))
        assertEquals("inventory", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "chat", reverse = false))
        assertEquals("radar", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory", reverse = false))

        // Reverse cycling from each position
        assertEquals("inventory", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "radar", reverse = true))
        assertEquals("radar", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "chat", reverse = true))
        assertEquals("chat", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory", reverse = true))

        // Null or minimized focusedFloaterId falls back to highest stackIndex ("chat", stackIndex 3)
        assertEquals("inventory", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = null, reverse = false))
        assertEquals("radar", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "friends", reverse = true))
    }

    @Test
    fun resolveNextDesktopFloaterToFocusMatchesCanonicalFocusOnDefaultStateStackIndexTie() {
        val defaultState = LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1440, heightDp = 900),
        )

        // Default-open floaters (radar, chat, friends) all start at stackIndex = 0;
        // canonical focus resolves to the last tied floater ("friends").
        assertEquals("friends", resolveFocusedDesktopFloaterId(defaultState))

        // Forward cycling wraps from friends -> radar; reverse cycling steps friends -> chat.
        assertEquals(
            "radar",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = null, reverse = false),
        )
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = null, reverse = true),
        )

        // Closed or unknown focusedFloaterId falls back to the same canonical focus ("friends").
        assertEquals(
            "radar",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = "inventory", reverse = false),
        )
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = "unknown", reverse = true),
        )

        // Explicit open non-minimized focusedFloaterId still cycles relative to that ID.
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = "radar", reverse = false),
        )
        assertEquals(
            "friends",
            resolveNextDesktopFloaterToFocus(defaultState, focusedFloaterId = "radar", reverse = true),
        )
    }

    @Test
    fun resolveNextDesktopFloaterToFocusBreaksSecondaryInventoryStackIndexTiesForLastVisibleFloater() {
        val base = LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1440, heightDp = 900),
        )
        val closed = base.panels.mapValues { (id, panel) ->
            if (id == "world_3d") panel else panel.copy(open = false, minimised = false, stackIndex = 0)
        }
        val baseInv = closed.getValue("inventory")
        // Secondary inventory floaters share the highest stackIndex = 4; inventory#4 is last in
        // resolveDesktopFloaterDefinitions order (chat, inventory, inventory#2, inventory#4),
        // while minimized inventory#3 at stackIndex = 4 is ignored.
        val state = base.copy(
            panels = closed +
                ("chat" to closed.getValue("chat").copy(open = true, minimised = false, stackIndex = 1)) +
                ("inventory" to baseInv.copy(open = true, minimised = false, stackIndex = 4)) +
                ("inventory#4" to baseInv.copy(open = true, minimised = false, stackIndex = 4)) +
                ("inventory#2" to baseInv.copy(open = true, minimised = false, stackIndex = 4)) +
                ("inventory#3" to baseInv.copy(open = true, minimised = true, stackIndex = 4)),
        )

        assertEquals("inventory#4", resolveFocusedDesktopFloaterId(state))
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(state, focusedFloaterId = null, reverse = false),
        )
        assertEquals(
            "inventory#2",
            resolveNextDesktopFloaterToFocus(state, focusedFloaterId = null, reverse = true),
        )
        // Minimized focusedFloaterId also falls back to inventory#4.
        assertEquals(
            "chat",
            resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory#3", reverse = false),
        )
        assertEquals(
            "inventory#2",
            resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory#3", reverse = true),
        )
    }

    @Test
    fun persistentSidePaneModePreviousReversesNextOrder() {
        assertEquals(PersistentSidePaneMode.MAP, PersistentSidePaneMode.BOTH.previous())
        assertEquals(PersistentSidePaneMode.BOTH, PersistentSidePaneMode.RADAR.previous())
        assertEquals(PersistentSidePaneMode.RADAR, PersistentSidePaneMode.MAP.previous())
    }

    @Test
    fun menuNavigationReducerEmitsSemanticSoundsAndStaysSilentOnNoOpKeys() {
        val floaters = defaultDesktopFloaters()
        var nav = DesktopMenuNavigationState()

        // No-op keys on header: MoveHome at index 0 and Escape when no menu is open
        val homeNoOp = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveHome, floaters)
        assertTrue(homeNoOp.consumed)
        assertNull(homeNoOp.sound)

        val escapeClosed = DesktopMenuNavigationReducer.onKeyDown(nav, Key.Escape, floaters)
        assertTrue(escapeClosed.consumed)
        assertTrue(escapeClosed.releaseFocus)
        assertNull(escapeClosed.state.restoreFocusToMenuIndex)
        assertNull(escapeClosed.sound)

        // Header Right / End / MoveEnd no-op / Left / Home
        var res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionRight, floaters)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveEnd, floaters)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state

        val endNoOp = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveEnd, floaters)
        assertTrue(endNoOp.consumed)
        assertNull(endNoOp.sound)

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionLeft, floaters)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveHome, floaters)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state

        // Opening a dropdown menu via Down / Up / Enter / NumPadEnter / Spacebar emits BUTTON_TAP
        listOf(Key.DirectionDown, Key.DirectionUp, Key.Enter, Key.NumPadEnter, Key.Spacebar).forEach { openKey ->
            val opened = DesktopMenuNavigationReducer.onKeyDown(nav, openKey, floaters)
            assertTrue("Expected $openKey to be consumed", opened.consumed)
            assertEquals("Expected BUTTON_TAP for $openKey", UiInteractionSound.BUTTON_TAP, opened.sound)
            assertEquals(DesktopMenuId.FILE, opened.state.openMenu)
        }

        // Open File dropdown (active item 0 = first interactive item)
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters)
        assertEquals(UiInteractionSound.BUTTON_TAP, res.sound)
        nav = res.state

        // MoveHome on first item is a no-op -> silent
        val dropdownHomeNoOp = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveHome, floaters)
        assertTrue(dropdownHomeNoOp.consumed)
        assertNull(dropdownHomeNoOp.sound)

        // Down / Up / End / End no-op / Home inside dropdown
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionUp, floaters)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveEnd, floaters)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state

        val dropdownEndNoOp = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveEnd, floaters)
        assertTrue(dropdownEndNoOp.consumed)
        assertNull(dropdownEndNoOp.sound)

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveHome, floaters)
        assertEquals(UiInteractionSound.SELECTION_TICK, res.sound)
        nav = res.state

        // Switching open dropdown menu with Right / Left emits BUTTON_TAP
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionRight, floaters)
        assertEquals(DesktopMenuId.EDIT, res.state.openMenu)
        assertEquals(UiInteractionSound.BUTTON_TAP, res.sound)
        nav = res.state

        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionLeft, floaters)
        assertEquals(DesktopMenuId.FILE, res.state.openMenu)
        assertEquals(UiInteractionSound.BUTTON_TAP, res.sound)
        nav = res.state

        // Enter / Spacebar on an interactive item leaves sound null (resolved via resolveDesktopMenuActionSound)
        // and closes without restoring header focus while signaling focus release.
        val activated = DesktopMenuNavigationReducer.onKeyDown(nav, Key.Enter, floaters)
        assertEquals(DesktopMenuAction.UploadAsset, activated.invokedAction)
        assertNull(activated.sound)
        assertNull(activated.state.restoreFocusToMenuIndex)
        assertTrue(activated.releaseFocus)

        // Escape on an open dropdown emits DRAWER_CLOSE and keeps focus on the menu header
        val escaped = DesktopMenuNavigationReducer.onKeyDown(nav, Key.Escape, floaters)
        assertNull(escaped.state.openMenu)
        assertFalse(escaped.releaseFocus)
        assertEquals(DesktopMenuId.FILE.ordinal, escaped.state.restoreFocusToMenuIndex)
        assertEquals(UiInteractionSound.DRAWER_CLOSE, escaped.sound)

        // Single-item View menu: Down/Up cause no activeItemIndex change -> silent
        val singleFloater = listOf(floaters.first())
        val viewOpen = DesktopMenuNavigationReducer.openMenu(DesktopMenuId.VIEW.ordinal, singleFloater)
        assertNull(DesktopMenuNavigationReducer.onKeyDown(viewOpen, Key.DirectionDown, singleFloater).sound)
        assertNull(DesktopMenuNavigationReducer.onKeyDown(viewOpen, Key.DirectionUp, singleFloater).sound)
    }

    @Test
    fun resolveDesktopFloaterPillSoundCoversFocusedMinimizedAndUnfocusedAcrossModes() {
        val destinationFloaterIds = listOf(
            "chat",
            "radar",
            "map",
            "parcel",
            "objects",
            "friends",
            "groups",
            "inventory",
            "outfits",
            "transactions",
            "mute_list",
        )
        val nonDestinationFloaterIds = defaultDesktopFloaters()
            .map { it.id }
            .filterNot { it in destinationFloaterIds }
        assertTrue(nonDestinationFloaterIds.isNotEmpty())

        for (floaterId in destinationFloaterIds) {
            val focused = DesktopFloaterEntry(id = floaterId, titleRes = R.string.shell_desktop_floater_chat, isOpen = true, isMinimized = false, isFocused = true)
            val minimized = DesktopFloaterEntry(id = floaterId, titleRes = R.string.shell_desktop_floater_chat, isOpen = true, isMinimized = true, isFocused = false)
            val unfocused = DesktopFloaterEntry(id = floaterId, titleRes = R.string.shell_desktop_floater_chat, isOpen = true, isMinimized = false, isFocused = false)

            // Focused pill minimizes in both modes -> DRAWER_CLOSE
            assertEquals(UiInteractionSound.DRAWER_CLOSE, resolveDesktopFloaterPillSound(focused, isDesktopFloatersMode = false))
            assertEquals(UiInteractionSound.DRAWER_CLOSE, resolveDesktopFloaterPillSound(focused, isDesktopFloatersMode = true))

            // Outside floaters mode, unfocused/minimized destination pills route via onSelectDestination -> suppressed (null)
            assertNull(resolveDesktopFloaterPillSound(minimized, isDesktopFloatersMode = false))
            assertNull(resolveDesktopFloaterPillSound(unfocused, isDesktopFloatersMode = false))

            // In desktop floaters mode, minimized -> DRAWER_OPEN and open unfocused -> SELECTION_TICK
            assertEquals(UiInteractionSound.DRAWER_OPEN, resolveDesktopFloaterPillSound(minimized, isDesktopFloatersMode = true))
            assertEquals(UiInteractionSound.SELECTION_TICK, resolveDesktopFloaterPillSound(unfocused, isDesktopFloatersMode = true))
        }

        for (floaterId in nonDestinationFloaterIds) {
            val focused = DesktopFloaterEntry(id = floaterId, titleRes = R.string.shell_desktop_floater_settings, isOpen = true, isMinimized = false, isFocused = true)
            val minimized = DesktopFloaterEntry(id = floaterId, titleRes = R.string.shell_desktop_floater_settings, isOpen = true, isMinimized = true, isFocused = false)
            val unfocused = DesktopFloaterEntry(id = floaterId, titleRes = R.string.shell_desktop_floater_settings, isOpen = true, isMinimized = false, isFocused = false)

            for (floatersMode in listOf(false, true)) {
                assertEquals(UiInteractionSound.DRAWER_CLOSE, resolveDesktopFloaterPillSound(focused, isDesktopFloatersMode = floatersMode))
                assertEquals(UiInteractionSound.DRAWER_OPEN, resolveDesktopFloaterPillSound(minimized, isDesktopFloatersMode = floatersMode))
                assertEquals(UiInteractionSound.SELECTION_TICK, resolveDesktopFloaterPillSound(unfocused, isDesktopFloatersMode = floatersMode))
            }
        }
    }

    @Test
    fun resolveDesktopMenuActionSoundCoversAllActionsAndDeduplicationRules() {
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false)
                "chat" -> floater.copy(isOpen = true, isMinimized = true)
                "settings" -> floater.copy(isOpen = true, isMinimized = false)
                "profile" -> floater.copy(isOpen = false, isMinimized = false)
                else -> floater.copy(isOpen = false, isMinimized = false)
            }
        }

        // Always-suppressed actions: destinations, world tools, and modal/More subscreen triggers
        val alwaysSuppressedActions = listOf(
            DesktopMenuAction.OpenOutfits,
            DesktopMenuAction.ToggleWorldMap,
            DesktopMenuAction.OpenParcel,
            DesktopMenuAction.OpenCommandPalette,
            DesktopMenuAction.TakeSnapshot,
            DesktopMenuAction.OpenAo,
            DesktopMenuAction.OpenEnvironment,
            DesktopMenuAction.ToggleBuildTools,
            DesktopMenuAction.BuildModeFocus,
            DesktopMenuAction.BuildModeMove,
            DesktopMenuAction.BuildModeRotate,
            DesktopMenuAction.BuildModeStretch,
            DesktopMenuAction.OpenScriptDebug,
            DesktopMenuAction.OpenAvatarHealth,
            DesktopMenuAction.OpenAppearance,
            DesktopMenuAction.UploadAsset,
            DesktopMenuAction.OpenAbout,
            DesktopMenuAction.OpenGestures,
            DesktopMenuAction.ShowKeyboardShortcuts,
        )
        for (action in alwaysSuppressedActions) {
            assertTrue("Expected $action suppressed outside floaters mode", shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode = false))
            assertTrue("Expected $action suppressed in floaters mode", shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode = true))
            assertNull(resolveDesktopMenuActionSound(action, floaters, isDesktopFloatersMode = false))
            assertNull(resolveDesktopMenuActionSound(action, floaters, isDesktopFloatersMode = true))
            assertNull(resolveDesktopDropdownItemSound(action, isDesktopFloatersMode = false))
            assertNull(resolveDesktopDropdownItemSound(action, isDesktopFloatersMode = true))
        }

        // Mode-dependent actions: suppressed outside floaters mode (downstream More/worldTool owns audio),
        // emit BUTTON_TAP in desktop floaters mode (opens workspace floater directly).
        val modeDependentActions = listOf(
            DesktopMenuAction.OpenPreferences,
            DesktopMenuAction.OpenMyProfile,
            DesktopMenuAction.OpenPlaces,
            DesktopMenuAction.OpenVoice,
            DesktopMenuAction.OpenAreaSearch,
            DesktopMenuAction.OpenDiagnostics,
            DesktopMenuAction.OpenCache,
        )
        for (action in modeDependentActions) {
            assertTrue("Expected $action suppressed outside floaters mode", shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode = false))
            assertFalse("Expected $action unsuppressed in floaters mode", shouldSuppressDesktopMenuActionSound(action, isDesktopFloatersMode = true))
            assertNull(resolveDesktopMenuActionSound(action, floaters, isDesktopFloatersMode = false))
            assertEquals(
                "Expected BUTTON_TAP for $action in desktop floaters mode",
                UiInteractionSound.BUTTON_TAP,
                resolveDesktopMenuActionSound(action, floaters, isDesktopFloatersMode = true),
            )
            assertNull(resolveDesktopDropdownItemSound(action, isDesktopFloatersMode = false))
            assertEquals(
                "Expected pointer dropdown BUTTON_TAP for $action in desktop floaters mode",
                UiInteractionSound.BUTTON_TAP,
                resolveDesktopDropdownItemSound(action, isDesktopFloatersMode = true),
            )
        }

        // All other non-ToggleFloater actions emit BUTTON_TAP in both modes
        val standardActions = listOf(
            DesktopMenuAction.Logout,
            DesktopMenuAction.Undo,
            DesktopMenuAction.Redo,
            DesktopMenuAction.TeleportHome,
            DesktopMenuAction.ToggleMiniMap,
            DesktopMenuAction.ToggleFly,
            DesktopMenuAction.ToggleSit,
            DesktopMenuAction.CycleWindowOrPaneForward,
            DesktopMenuAction.CycleWindowOrPaneBackward,
        )
        for (action in standardActions) {
            assertEquals(
                "Expected BUTTON_TAP for $action outside desktop floaters mode",
                UiInteractionSound.BUTTON_TAP,
                resolveDesktopMenuActionSound(action, floaters, isDesktopFloatersMode = false),
            )
            assertEquals(
                "Expected BUTTON_TAP for $action in desktop floaters mode",
                UiInteractionSound.BUTTON_TAP,
                resolveDesktopMenuActionSound(action, floaters, isDesktopFloatersMode = true),
            )
            assertEquals(
                "Expected pointer dropdown BUTTON_TAP for $action outside floaters mode",
                UiInteractionSound.BUTTON_TAP,
                resolveDesktopDropdownItemSound(action, isDesktopFloatersMode = false),
            )
            assertEquals(
                "Expected pointer dropdown BUTTON_TAP for $action in floaters mode",
                UiInteractionSound.BUTTON_TAP,
                resolveDesktopDropdownItemSound(action, isDesktopFloatersMode = true),
            )
        }

        // ToggleFloater: closing an open visible floater always emits TOGGLE_OFF
        assertEquals(
            UiInteractionSound.TOGGLE_OFF,
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("inventory"), floaters, isDesktopFloatersMode = false),
        )
        assertEquals(
            UiInteractionSound.TOGGLE_OFF,
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("inventory"), floaters, isDesktopFloatersMode = true),
        )
        assertEquals(
            UiInteractionSound.TOGGLE_OFF,
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("settings"), floaters, isDesktopFloatersMode = false),
        )
        assertEquals(
            UiInteractionSound.TOGGLE_OFF,
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("settings"), floaters, isDesktopFloatersMode = true),
        )

        // ToggleFloater: opening a destination-backed floater (closed or minimized) is null outside desktop floaters mode, TOGGLE_ON in desktop floaters mode
        assertNull(
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("radar"), floaters, isDesktopFloatersMode = false),
        )
        assertEquals(
            UiInteractionSound.TOGGLE_ON,
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("radar"), floaters, isDesktopFloatersMode = true),
        )
        assertNull(
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("chat"), floaters, isDesktopFloatersMode = false),
        )
        assertEquals(
            UiInteractionSound.TOGGLE_ON,
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("chat"), floaters, isDesktopFloatersMode = true),
        )

        // ToggleFloater: opening a non-destination-backed floater emits TOGGLE_ON in both modes
        assertEquals(
            UiInteractionSound.TOGGLE_ON,
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("profile"), floaters, isDesktopFloatersMode = false),
        )
        assertEquals(
            UiInteractionSound.TOGGLE_ON,
            resolveDesktopMenuActionSound(DesktopMenuAction.ToggleFloater("profile"), floaters, isDesktopFloatersMode = true),
        )
    }

    @Test
    fun resolveDesktopMenuItemToggleSoundAppliesModeAwareDeduplication() {
        val destinationBackedFloaterIds = listOf(
            "chat",
            "radar",
            "map",
            "parcel",
            "objects",
            "friends",
            "groups",
            "inventory",
            "outfits",
            "transactions",
            "mute_list",
        )
        val closedFloaters = defaultDesktopFloaters().map { it.copy(isOpen = false, isMinimized = false) }

        for (floaterId in destinationBackedFloaterIds) {
            val action = DesktopMenuAction.ToggleFloater(floaterId)

            // Standard desktop mode: open is suppressed (null so TAB_SWITCH fires once), close emits TOGGLE_OFF
            val standardSound = resolveDesktopMenuItemToggleSound(action, isDesktopFloatersMode = false)
            assertNotNull(
                "Expected open-suppression lambda for $floaterId outside desktop floaters mode",
                standardSound,
            )
            assertNull(
                "Expected suppressed open cue for $floaterId outside desktop floaters mode",
                standardSound!!.invoke(true),
            )
            assertEquals(
                "Expected TOGGLE_OFF on close for $floaterId outside desktop floaters mode",
                UiInteractionSound.TOGGLE_OFF,
                standardSound.invoke(false),
            )
            assertNull(
                "Expected keyboard open cue parity for $floaterId outside desktop floaters mode",
                resolveDesktopMenuActionSound(action, closedFloaters, isDesktopFloatersMode = false),
            )

            // Desktop floaters mode: null delegates to Modifier.audioToggleable defaults (TOGGLE_ON / TOGGLE_OFF)
            assertNull(
                "Expected default audioToggleable cues for $floaterId in desktop floaters mode",
                resolveDesktopMenuItemToggleSound(action, isDesktopFloatersMode = true),
            )
            assertEquals(
                "Expected keyboard TOGGLE_ON parity for $floaterId in desktop floaters mode",
                UiInteractionSound.TOGGLE_ON,
                resolveDesktopMenuActionSound(action, closedFloaters, isDesktopFloatersMode = true),
            )
        }

        // Non-destination-backed floaters use default TOGGLE_ON / TOGGLE_OFF cues in both modes
        val nonDestinationFloaterIds = defaultDesktopFloaters()
            .map { it.id }
            .filterNot { it in destinationBackedFloaterIds }
        assertTrue(nonDestinationFloaterIds.isNotEmpty())
        for (floaterId in nonDestinationFloaterIds) {
            val action = DesktopMenuAction.ToggleFloater(floaterId)
            assertNull(resolveDesktopMenuItemToggleSound(action, isDesktopFloatersMode = false))
            assertNull(resolveDesktopMenuItemToggleSound(action, isDesktopFloatersMode = true))
        }

        // Non-ToggleFloater and null actions return null in both modes
        val nonToggleActions = listOf<DesktopMenuAction?>(
            null,
            DesktopMenuAction.OpenOutfits,
            DesktopMenuAction.ToggleWorldMap,
            DesktopMenuAction.OpenParcel,
            DesktopMenuAction.TakeSnapshot,
        )
        for (action in nonToggleActions) {
            assertNull(resolveDesktopMenuItemToggleSound(action, isDesktopFloatersMode = false))
            assertNull(resolveDesktopMenuItemToggleSound(action, isDesktopFloatersMode = true))
        }
    }

    @Test
    fun resolveDesktopDockButtonSoundCoversAllDockButtonsAcrossBothModes() {
        for (buttonId in DesktopDockButtonId.entries) {
            when (buttonId) {
                DesktopDockButtonId.INV,
                DesktopDockButtonId.RADAR,
                -> {
                    // Standard desktop mode: open suppressed (null), close emits TOGGLE_OFF
                    val standardSound = resolveDesktopDockButtonSound(buttonId, isDesktopFloatersMode = false)
                    assertNotNull("Expected open-suppression lambda for $buttonId outside floaters mode", standardSound)
                    assertNull("Expected suppressed open cue for $buttonId outside floaters mode", standardSound!!.invoke(true))
                    assertEquals(
                        "Expected TOGGLE_OFF on close for $buttonId outside floaters mode",
                        UiInteractionSound.TOGGLE_OFF,
                        standardSound.invoke(false),
                    )

                    // Desktop floaters mode: null delegates to default TOGGLE_ON / TOGGLE_OFF
                    assertNull(
                        "Expected default audioToggleable cues for $buttonId in desktop floaters mode",
                        resolveDesktopDockButtonSound(buttonId, isDesktopFloatersMode = true),
                    )
                }

                DesktopDockButtonId.FLY,
                DesktopDockButtonId.SIT,
                DesktopDockButtonId.MINI,
                -> {
                    // Stateful dock toggles delegate to default Modifier.audioToggleable cues (TOGGLE_ON / TOGGLE_OFF)
                    assertNull(
                        "Expected default audioToggleable cues for $buttonId outside floaters mode",
                        resolveDesktopDockButtonSound(buttonId, isDesktopFloatersMode = false),
                    )
                    assertNull(
                        "Expected default audioToggleable cues for $buttonId in desktop floaters mode",
                        resolveDesktopDockButtonSound(buttonId, isDesktopFloatersMode = true),
                    )
                }

                DesktopDockButtonId.HOME -> {
                    // One-shot dock action emits BUTTON_TAP instead of default TOGGLE_ON
                    for (floatersMode in listOf(false, true)) {
                        val homeSound = resolveDesktopDockButtonSound(buttonId, isDesktopFloatersMode = floatersMode)
                        assertNotNull("Expected BUTTON_TAP lambda for HOME when floatersMode=$floatersMode", homeSound)
                        assertEquals(UiInteractionSound.BUTTON_TAP, homeSound!!.invoke(true))
                        assertEquals(UiInteractionSound.BUTTON_TAP, homeSound.invoke(false))
                    }
                }

                DesktopDockButtonId.SNAP,
                DesktopDockButtonId.AO,
                DesktopDockButtonId.SUN,
                DesktopDockButtonId.BUILD,
                DesktopDockButtonId.MAP,
                DesktopDockButtonId.VOICE,
                -> {
                    // Downstream-owned world-tool and destination actions stay silent in both modes
                    for (floatersMode in listOf(false, true)) {
                        val suppressedSound = resolveDesktopDockButtonSound(buttonId, isDesktopFloatersMode = floatersMode)
                        assertNotNull("Expected suppression lambda for $buttonId when floatersMode=$floatersMode", suppressedSound)
                        assertNull(suppressedSound!!.invoke(true))
                        assertNull(suppressedSound.invoke(false))
                    }
                }
            }
        }
    }

    @Test
    fun dispatchRootPreviewKeyEventEmitsAudioForPaneCycleAndShortcutsAndRespectsGuards() {
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false)
                else -> floater.copy(isOpen = false, isMinimized = false)
            }
        }
        val events = mutableListOf<String>()

        // 1. Ctrl+Shift+K cycles persistent side pane and emits TAB_SWITCH when visible
        val cycled = dispatchRootPreviewKeyEvent(
            key = Key.K,
            type = KeyEventType.KeyDown,
            isCtrlPressed = true,
            isShiftPressed = true,
            isAltPressed = false,
            textInputFocused = false,
            hasOpenModal = false,
            isPersistentRadarMapVisible = true,
            floaters = floaters,
            isDesktopFloatersMode = false,
            performUiAudio = { events += "sound:$it" },
            onCyclePersistentPane = { events += "cycle" },
            onDispatchDesktopMenuAction = { events += "action:$it" },
        )
        assertTrue(cycled)
        assertEquals(listOf("sound:TAB_SWITCH", "cycle"), events)

        // 1b. Ctrl+Shift+K is not consumed and stays silent when persistent side pane is hidden
        events.clear()
        val hiddenCycle = dispatchRootPreviewKeyEvent(
            key = Key.K,
            type = KeyEventType.KeyDown,
            isCtrlPressed = true,
            isShiftPressed = true,
            isAltPressed = false,
            textInputFocused = false,
            hasOpenModal = false,
            isPersistentRadarMapVisible = false,
            floaters = floaters,
            isDesktopFloatersMode = false,
            performUiAudio = { events += "sound:$it" },
            onCyclePersistentPane = { events += "cycle" },
            onDispatchDesktopMenuAction = { events += "action:$it" },
        )
        assertFalse(hiddenCycle)
        assertTrue(events.isEmpty())

        // 1c. Ctrl+K opens Command Palette even when persistent side pane is visible
        events.clear()
        val commandPaletteHandled = dispatchRootPreviewKeyEvent(
            key = Key.K,
            type = KeyEventType.KeyDown,
            isCtrlPressed = true,
            isShiftPressed = false,
            isAltPressed = false,
            textInputFocused = false,
            hasOpenModal = false,
            isPersistentRadarMapVisible = true,
            floaters = floaters,
            isDesktopFloatersMode = false,
            performUiAudio = { events += "sound:$it" },
            onCyclePersistentPane = { events += "cycle" },
            onDispatchDesktopMenuAction = { events += "action:$it" },
        )
        assertTrue(commandPaletteHandled)
        assertEquals(listOf("action:${DesktopMenuAction.OpenCommandPalette}"), events)

        // 1d. Ctrl+Alt+K and Ctrl+Shift+Alt+K are ignored
        events.clear()
        assertFalse(
            dispatchRootPreviewKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                floaters = floaters,
                isDesktopFloatersMode = false,
                performUiAudio = { events += "sound:$it" },
                onCyclePersistentPane = { events += "cycle" },
                onDispatchDesktopMenuAction = { events += "action:$it" },
            ),
        )
        assertFalse(
            dispatchRootPreviewKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                floaters = floaters,
                isDesktopFloatersMode = false,
                performUiAudio = { events += "sound:$it" },
                onCyclePersistentPane = { events += "cycle" },
                onDispatchDesktopMenuAction = { events += "action:$it" },
            ),
        )
        assertTrue(events.isEmpty())

        // 2. World-tool shortcut (Ctrl+B -> ToggleBuildTools) suppresses pre-transition audio
        events.clear()
        val buildHandled = dispatchRootPreviewKeyEvent(
            key = Key.B,
            type = KeyEventType.KeyDown,
            isCtrlPressed = true,
            isShiftPressed = false,
            isAltPressed = false,
            textInputFocused = false,
            hasOpenModal = false,
            isPersistentRadarMapVisible = false,
            floaters = floaters,
            isDesktopFloatersMode = true,
            performUiAudio = { events += "sound:$it" },
            onCyclePersistentPane = { events += "cycle" },
            onDispatchDesktopMenuAction = { events += "action:$it" },
        )
        assertTrue(buildHandled)
        assertEquals(listOf("action:${DesktopMenuAction.ToggleBuildTools}"), events)

        // 2b. Non-suppressed global shortcut (Ctrl+Shift+H -> TeleportHome) emits BUTTON_TAP before dispatch
        events.clear()
        val homeHandled = dispatchRootPreviewKeyEvent(
            key = Key.H,
            type = KeyEventType.KeyDown,
            isCtrlPressed = true,
            isShiftPressed = true,
            isAltPressed = false,
            textInputFocused = false,
            hasOpenModal = false,
            isPersistentRadarMapVisible = false,
            floaters = floaters,
            isDesktopFloatersMode = true,
            performUiAudio = { events += "sound:$it" },
            onCyclePersistentPane = { events += "cycle" },
            onDispatchDesktopMenuAction = { events += "action:$it" },
        )
        assertTrue(homeHandled)
        assertEquals(listOf("sound:BUTTON_TAP", "action:${DesktopMenuAction.TeleportHome}"), events)

        // 3. Destination-backed global shortcut (Ctrl+M -> ToggleWorldMap) does not emit duplicate audio
        events.clear()
        val mapHandled = dispatchRootPreviewKeyEvent(
            key = Key.M,
            type = KeyEventType.KeyDown,
            isCtrlPressed = true,
            isShiftPressed = false,
            isAltPressed = false,
            textInputFocused = false,
            hasOpenModal = false,
            isPersistentRadarMapVisible = false,
            floaters = floaters,
            isDesktopFloatersMode = false,
            performUiAudio = { events += "sound:$it" },
            onCyclePersistentPane = { events += "cycle" },
            onDispatchDesktopMenuAction = { events += "action:$it" },
        )
        assertTrue(mapHandled)
        assertEquals(listOf("action:${DesktopMenuAction.ToggleWorldMap}"), events)

        // 4. Floater toggle shortcut (Ctrl+I -> close open inventory) emits TOGGLE_OFF
        events.clear()
        val invHandled = dispatchRootPreviewKeyEvent(
            key = Key.I,
            type = KeyEventType.KeyDown,
            isCtrlPressed = true,
            isShiftPressed = false,
            isAltPressed = false,
            textInputFocused = false,
            hasOpenModal = false,
            isPersistentRadarMapVisible = false,
            floaters = floaters,
            isDesktopFloatersMode = true,
            performUiAudio = { events += "sound:$it" },
            onCyclePersistentPane = { events += "cycle" },
            onDispatchDesktopMenuAction = { events += "action:$it" },
        )
        assertTrue(invHandled)
        assertEquals(listOf("sound:TOGGLE_OFF", "action:${DesktopMenuAction.ToggleFloater("inventory")}"), events)

        // 5. Guards: textInputFocused and hasOpenModal keep Ctrl+K, Ctrl+Shift+K, and shortcuts silent
        events.clear()
        assertFalse(
            dispatchRootPreviewKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = true,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                floaters = floaters,
                isDesktopFloatersMode = true,
                performUiAudio = { events += "sound:$it" },
                onCyclePersistentPane = { events += "cycle" },
                onDispatchDesktopMenuAction = { events += "action:$it" },
            ),
        )
        assertFalse(
            dispatchRootPreviewKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = true,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                floaters = floaters,
                isDesktopFloatersMode = true,
                performUiAudio = { events += "sound:$it" },
                onCyclePersistentPane = { events += "cycle" },
                onDispatchDesktopMenuAction = { events += "action:$it" },
            ),
        )
        assertFalse(
            dispatchRootPreviewKeyEvent(
                key = Key.B,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = true,
                isPersistentRadarMapVisible = true,
                floaters = floaters,
                isDesktopFloatersMode = true,
                performUiAudio = { events += "sound:$it" },
                onCyclePersistentPane = { events += "cycle" },
                onDispatchDesktopMenuAction = { events += "action:$it" },
            ),
        )
        assertTrue(events.isEmpty())
    }

    @Test
    fun dispatchRootBubbleKeyEventHandlesEscapeTopOverlayDismissalAndPreviewYieldsToChildren() {
        val floaters = defaultDesktopFloaters()
        val events = mutableListOf<String>()

        // 1. Preview dispatcher must NOT consume Escape so focused descendants handle it first
        assertFalse(
            dispatchRootPreviewKeyEvent(
                key = Key.Escape,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                hasOpenWorldOverlay = false,
                isPersistentRadarMapVisible = false,
                floaters = floaters,
                isDesktopFloatersMode = false,
                performUiAudio = { events += "sound:$it" },
                onCyclePersistentPane = { events += "cycle" },
                onDispatchDesktopMenuAction = { events += "action:$it" },
            ),
        )
        assertTrue(events.isEmpty())

        // 2. Bubble dispatcher dismisses active top overlay on unmodified Escape KeyDown and emits DRAWER_CLOSE
        val dismissed = dispatchRootBubbleKeyEvent(
            key = Key.Escape,
            type = KeyEventType.KeyDown,
            isCtrlPressed = false,
            isShiftPressed = false,
            isAltPressed = false,
            textInputFocused = true,
            hasOpenShellModal = false,
            hasOpenWorldOverlay = false,
            isDesktopModeEnabled = false,
            performUiAudio = { events += "sound:$it" },
            onActivateMenuBar = { events += "menu" },
            hasActiveTopOverlay = true,
            onDismissTopOverlay = {
                events += "dismiss_top_overlay"
                true
            },
        )
        assertTrue(dismissed)
        assertEquals(listOf("dismiss_top_overlay", "sound:DRAWER_CLOSE"), events)

        // 3. Auto-repeat Escape is consumed without re-dismissing or re-emitting audio
        events.clear()
        assertTrue(
            dispatchRootBubbleKeyEvent(
                key = Key.Escape,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenShellModal = false,
                hasOpenWorldOverlay = false,
                isDesktopModeEnabled = false,
                performUiAudio = { events += "sound:$it" },
                onActivateMenuBar = { events += "menu" },
                repeatCount = 1,
                hasActiveTopOverlay = true,
                onDismissTopOverlay = {
                    events += "dismiss_top_overlay"
                    true
                },
            ),
        )
        assertTrue(events.isEmpty())

        // 4. Escape yields to blocking modals, world overlays, inactive top overlays, KeyUp, or modifiers
        val suppressedCases = listOf(
            Triple(true, false, true),
            Triple(false, true, true),
            Triple(true, true, true),
            Triple(false, false, false),
        )
        for ((modalOpen, worldOverlayOpen, hasTopOverlay) in suppressedCases) {
            assertFalse(
                dispatchRootBubbleKeyEvent(
                    key = Key.Escape,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = false,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = false,
                    hasOpenShellModal = modalOpen,
                    hasOpenWorldOverlay = worldOverlayOpen,
                    isDesktopModeEnabled = false,
                    performUiAudio = { events += "sound:$it" },
                    onActivateMenuBar = { events += "menu" },
                    hasActiveTopOverlay = hasTopOverlay,
                    onDismissTopOverlay = {
                        events += "dismiss_top_overlay"
                        true
                    },
                ),
            )
        }
        assertFalse(
            dispatchRootBubbleKeyEvent(
                key = Key.Escape,
                type = KeyEventType.KeyUp,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenShellModal = false,
                hasOpenWorldOverlay = false,
                isDesktopModeEnabled = false,
                performUiAudio = { events += "sound:$it" },
                onActivateMenuBar = { events += "menu" },
                hasActiveTopOverlay = true,
                onDismissTopOverlay = {
                    events += "dismiss_top_overlay"
                    true
                },
            ),
        )
        for ((ctrl, shift, alt) in listOf(
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(false, false, true),
        )) {
            assertFalse(
                dispatchRootBubbleKeyEvent(
                    key = Key.Escape,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = ctrl,
                    isShiftPressed = shift,
                    isAltPressed = alt,
                    textInputFocused = false,
                    hasOpenShellModal = false,
                    hasOpenWorldOverlay = false,
                    isDesktopModeEnabled = false,
                    performUiAudio = { events += "sound:$it" },
                    onActivateMenuBar = { events += "menu" },
                    hasActiveTopOverlay = true,
                    onDismissTopOverlay = {
                        events += "dismiss_top_overlay"
                        true
                    },
                ),
            )
        }
        assertTrue(events.isEmpty())
    }

    @Test
    fun allTwentyOneLayoutPacksApplySurfaceTreatmentPolicyAcrossBarsAndBarControls() {
        assertEquals(21, LayoutPacks.ALL.size)

        val frostedKeys = setOf("liquid_glass", "polished", "orbital", "psp_xmb")
        val aquaKeys = setOf("mac_aqua")
        val glossKeys = setOf("frutiger_aero")
        val bevelKeys = setOf("win95", "winamp", "skeuomorph")

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val lp = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, lp, palette.effects, palette.desktopAdaptation)
            val treatment = LookResolver.surfaceTreatmentFor(pack)
            assertEquals("Pack ${pack.key} look treatment must match LookResolver", treatment, look.surfaceTreatment)

            when (pack.key) {
                in frostedKeys -> assertEquals("Pack ${pack.key} must be FROSTED", SurfaceTreatment.FROSTED, treatment)
                in aquaKeys -> assertEquals("Pack ${pack.key} must be AQUA_PORCELAIN", SurfaceTreatment.AQUA_PORCELAIN, treatment)
                in glossKeys -> assertEquals("Pack ${pack.key} must be GLOSS", SurfaceTreatment.GLOSS, treatment)
                in bevelKeys -> assertEquals("Pack ${pack.key} must be BEVEL", SurfaceTreatment.BEVEL, treatment)
                else -> assertEquals("Pack ${pack.key} must be STANDARD", SurfaceTreatment.STANDARD, treatment)
            }

            val isSharpBevel = LookResolver.isSharpBevel(pack)
            val isBevel = treatment == SurfaceTreatment.BEVEL

            for (glassEnabled in listOf(true, false)) {
                val isGlossGlass = treatment == SurfaceTreatment.GLOSS && glassEnabled
                val useFrostedGlass = treatment == SurfaceTreatment.FROSTED && glassEnabled
                val barBorder = if (isGlossGlass) {
                    null
                } else {
                    resolveDesktopBarBorder(look, cs.outlineVariant, isSharpBevel = isSharpBevel)
                }
                val menuBarContainer = resolveDesktopBarContainerColor(
                    colorScheme = cs,
                    isSharpBevel = isSharpBevel,
                    isGlossTreatment = treatment == SurfaceTreatment.GLOSS,
                    isAquaPorcelain = treatment == SurfaceTreatment.AQUA_PORCELAIN,
                    useFrostedGlass = useFrostedGlass,
                )
                val taskbarContainer = resolveDesktopBarContainerColor(
                    colorScheme = cs,
                    isSharpBevel = isSharpBevel,
                    isGlossTreatment = treatment == SurfaceTreatment.GLOSS,
                    isAquaPorcelain = treatment == SurfaceTreatment.AQUA_PORCELAIN,
                    useFrostedGlass = useFrostedGlass,
                )
                if (isSharpBevel) {
                    assertEquals("DesktopMenuBar/${pack.key} sharp bevel must use cs.surface", cs.surface, menuBarContainer)
                    assertEquals("DesktopTaskbar/${pack.key} sharp bevel must use cs.surface", cs.surface, taskbarContainer)
                }
                if (treatment == SurfaceTreatment.AQUA_PORCELAIN) {
                    assertEquals("DesktopMenuBar/${pack.key} Aqua porcelain must use cs.surfaceContainerHigh", cs.surfaceContainerHigh, menuBarContainer)
                    assertEquals("DesktopMenuBar/${pack.key} Aqua porcelain must match DesktopTaskbar", taskbarContainer, menuBarContainer)
                }

                // 1 & 2. DesktopMenuBar and DesktopTaskbar
                for ((barName, barContainer) in listOf("DesktopMenuBar" to menuBarContainer, "DesktopTaskbar" to taskbarContainer)) {
                    val (_, policy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = glassEnabled,
                        shape = RectangleShape,
                        containerColor = barContainer,
                        border = barBorder,
                        useDefaultBorder = false,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        allowSurfaceTreatment = true,
                    )
                    when {
                        treatment == SurfaceTreatment.FROSTED && glassEnabled -> {
                            assertTrue("$barName/${pack.key} must use shader backdrop when glass is on", policy.useShaderBackdrop)
                            assertEquals("$barName/${pack.key} surfaceColor must be Transparent for shader backdrop", Color.Transparent, policy.surfaceColor)
                            assertNull("$barName/${pack.key} must route border to frosted rim to avoid double borders", policy.surfaceBorder)
                        }

                        treatment == SurfaceTreatment.GLOSS && glassEnabled -> {
                            assertTrue("$barName/${pack.key} must use gloss shader backdrop when glass is on", policy.useShaderBackdrop)
                            assertEquals("$barName/${pack.key} surfaceColor must be Transparent for gloss shader", Color.Transparent, policy.surfaceColor)
                            assertNull("$barName/${pack.key} gloss bar must omit duplicate surface border", policy.surfaceBorder)
                        }

                        (treatment == SurfaceTreatment.FROSTED || treatment == SurfaceTreatment.GLOSS) && !glassEnabled -> {
                            assertFalse("$barName/${pack.key} must disable shader backdrop when glass is off", policy.useShaderBackdrop)
                            assertEquals("$barName/${pack.key} must fall back to opaque surface when glass is off", 1f, policy.surfaceColor.alpha, 0.001f)
                            assertNotNull("$barName/${pack.key} must retain hairline border when glass is off", policy.surfaceBorder)
                        }

                        treatment == SurfaceTreatment.AQUA_PORCELAIN -> {
                            assertFalse("$barName/${pack.key} Aqua porcelain must keep native opaque fill", policy.useShaderBackdrop)
                            assertEquals("$barName/${pack.key} Aqua porcelain surface must be opaque", 1f, policy.surfaceColor.alpha, 0.001f)
                            assertNotNull("$barName/${pack.key} Aqua porcelain must keep bar border", policy.surfaceBorder)
                        }

                        isSharpBevel -> {
                            assertFalse("$barName/${pack.key} sharp bevel must not use shader backdrop", policy.useShaderBackdrop)
                            assertNull("$barName/${pack.key} sharp bevel must omit flat border", policy.surfaceBorder)
                        }

                        look.look.card == CardStyle.TONAL && look.panelBorder == null -> {
                            assertFalse("$barName/${pack.key} borderless tonal must not use shader backdrop", policy.useShaderBackdrop)
                            assertNull("$barName/${pack.key} borderless tonal must omit bar border", policy.surfaceBorder)
                        }

                        else -> {
                            assertFalse("$barName/${pack.key} must not use shader backdrop", policy.useShaderBackdrop)
                            assertNotNull("$barName/${pack.key} must retain bar border", policy.surfaceBorder)
                        }
                    }

                    // Verify WCAG 2.2 AA (>= 4.5:1) contrast for resolved bar foreground tokens
                    val fgColors = resolveDesktopBarForegroundColors(
                        surfaceTreatment = treatment,
                        barContainerColor = barContainer,
                        colorScheme = cs,
                        specularHighlight = lp.specularHighlight,
                        isLight = lp.isLight,
                        glassEnabled = glassEnabled,
                    )
                    val opaqueBar = barContainer.copy(alpha = 1f)
                    assertTrue(
                        "$barName/${pack.key} (glass=$glassEnabled) primaryText contrast must be >= 4.5:1",
                        ColorContrast.contrastRatio(fgColors.primaryText, opaqueBar) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "$barName/${pack.key} (glass=$glassEnabled) secondaryText contrast must be >= 4.5:1",
                        ColorContrast.contrastRatio(fgColors.secondaryText, opaqueBar) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "$barName/${pack.key} (glass=$glassEnabled) accentText contrast must be >= 4.5:1",
                        ColorContrast.contrastRatio(fgColors.accentText, opaqueBar) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    assertTrue(
                        "$barName/${pack.key} (glass=$glassEnabled) expandedContent contrast must be >= 4.5:1",
                        ColorContrast.contrastRatio(fgColors.expandedContent, cs.primaryContainer.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
                    )
                }

                // 3. DesktopMenuBarTrigger (idle transparent on non-bevel + expanded opaque on all packs)
                val idleTriggerContainer = if (isBevel) cs.surface else Color.Transparent
                val (_, idleTriggerPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = glassEnabled,
                    role = ThemedSurfaceRole.BADGE,
                    containerColor = idleTriggerContainer,
                    border = resolveDesktopMenuBarTriggerBorder(
                        look = look,
                        expanded = false,
                        expandedColor = cs.primary,
                        idleColor = cs.outlineVariant,
                        isSharpBevel = isSharpBevel,
                        isIdleTransparent = !isBevel,
                    ),
                    useDefaultBorder = false,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    allowSurfaceTreatment = true,
                )
                if (!isBevel) {
                    assertFalse("Idle non-bevel trigger (${pack.key}) must not paint shader backdrop", idleTriggerPolicy.useShaderBackdrop)
                    assertEquals("Idle non-bevel trigger (${pack.key}) must stay Transparent", Color.Transparent, idleTriggerPolicy.surfaceColor)
                    assertNull("Idle non-bevel trigger (${pack.key}) must not draw border", idleTriggerPolicy.surfaceBorder)
                }

                // 4, 5, 6. Expanded trigger, DesktopInlineChatInput, DesktopTaskbarWindowPill, DesktopTaskbarToggleButton
                val activeTaskbarBorderWidth = resolveDesktopTaskbarControlBorderWidth(look, isActive = true)
                val inactiveTaskbarBorderWidth = resolveDesktopTaskbarControlBorderWidth(look, isActive = false)
                val controlCases = listOf(
                    "DesktopMenuBarTrigger(expanded)" to (
                        cs.primaryContainer to resolveDesktopMenuBarTriggerBorder(
                            look = look,
                            expanded = true,
                            expandedColor = cs.primary,
                            idleColor = cs.outlineVariant,
                            isSharpBevel = isSharpBevel,
                        )
                        ),
                    "DesktopInlineChatInput" to (
                        look.inputContainer to resolveDesktopInlineChatInputBorder(
                            look = look,
                            outlineColor = cs.outlineVariant,
                            isSharpBevel = isSharpBevel,
                        )
                        ),
                    "DesktopTaskbarWindowPill(active)" to (cs.primaryContainer to activeTaskbarBorderWidth.takeIf { it > 0.dp }?.let { look.borderStroke(cs.primary, width = it) }),
                    "DesktopTaskbarWindowPill(unfocused)" to (cs.surfaceContainerHigh to inactiveTaskbarBorderWidth.takeIf { it > 0.dp }?.let { look.borderStroke(cs.outlineVariant, width = it) }),
                    "DesktopTaskbarToggleButton(active)" to (cs.primaryContainer to activeTaskbarBorderWidth.takeIf { it > 0.dp }?.let { look.borderStroke(cs.primary, width = it) }),
                    "DesktopTaskbarToggleButton(inactive)" to (cs.surfaceContainerHigh to inactiveTaskbarBorderWidth.takeIf { it > 0.dp }?.let { look.borderStroke(cs.outlineVariant, width = it) }),
                )
                for ((controlName, pair) in controlCases) {
                    val (container, border) = pair
                    val (_, controlPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = glassEnabled,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = container,
                        border = if (isSharpBevel) null else border,
                        useDefaultBorder = false,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        allowSurfaceTreatment = true,
                    )
                    val expectsShader = (treatment == SurfaceTreatment.FROSTED || treatment == SurfaceTreatment.GLOSS) && glassEnabled
                    assertEquals(
                        "$controlName/${pack.key} (glass=$glassEnabled) shader backdrop parity mismatch",
                        expectsShader,
                        controlPolicy.useShaderBackdrop,
                    )
                    if (treatment == SurfaceTreatment.FROSTED && glassEnabled) {
                        assertNull("$controlName/${pack.key} frosted control must not double-draw border", controlPolicy.surfaceBorder)
                    } else if ((treatment == SurfaceTreatment.FROSTED || treatment == SurfaceTreatment.GLOSS) && !glassEnabled) {
                        assertEquals("$controlName/${pack.key} must fall back to opaque when glass is off", 1f, controlPolicy.surfaceColor.alpha, 0.001f)
                        assertNotNull("$controlName/${pack.key} must keep hairline border when glass is off", controlPolicy.surfaceBorder)
                    }

                    val controlFg = resolveDesktopSurfaceForegroundColor(
                        surfaceTreatment = treatment,
                        containerColor = container,
                        colorScheme = cs,
                        specularHighlight = lp.specularHighlight,
                        isLight = lp.isLight,
                        glassEnabled = glassEnabled,
                        preferred = if (container == cs.primaryContainer) cs.onPrimaryContainer else cs.onSurface,
                        alternate = cs.onSurface,
                    )
                    assertTrue(
                        "$controlName/${pack.key} (glass=$glassEnabled) foreground contrast must be >= 4.5:1",
                        ColorContrast.contrastRatio(controlFg, container.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }
    }

    @Test
    fun retroOsSharpBevelDesktopBarsResolveToPrimarySurface() {
        val palette = Palettes.byKey("retro_os")
        val win95Pack = LayoutPacks.WIN95
        val win95Cs = buildLinkpointColorScheme(palette, win95Pack)
        val win95Lp = buildLinkpointExtraColors(palette, win95Pack, win95Cs)

        assertNotEquals(
            "retro_os must distinguish primary surface (#C3C7CB) from surfaceContainer (#D6D3CE)",
            win95Cs.surface,
            win95Cs.surfaceContainer,
        )

        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val isSharpBevel = LookResolver.isSharpBevel(pack)
            assertTrue("Expected ${pack.key} to be sharp bevel", isSharpBevel)

            val menuBarContainer = resolveDesktopBarContainerColor(
                colorScheme = cs,
                isSharpBevel = isSharpBevel,
            )
            val taskbarContainer = resolveDesktopBarContainerColor(
                colorScheme = cs,
                isSharpBevel = isSharpBevel,
            )
            assertEquals("DesktopMenuBar/${pack.key} must use cs.surface", cs.surface, menuBarContainer)
            assertEquals("DesktopTaskbar/${pack.key} must use cs.surface", cs.surface, taskbarContainer)
            assertNotEquals("DesktopMenuBar/${pack.key} must not fall back to cs.surfaceContainer", cs.surfaceContainer, menuBarContainer)
        }

        // Foreground contrast against cs.surface must satisfy WCAG AA (>= 4.5:1)
        val fgColors = resolveDesktopBarForegroundColors(
            surfaceTreatment = LookResolver.surfaceTreatmentFor(win95Pack),
            barContainerColor = win95Cs.surface,
            colorScheme = win95Cs,
            specularHighlight = win95Lp.specularHighlight,
            isLight = win95Lp.isLight,
            glassEnabled = true,
        )
        assertTrue(
            "Retro OS Win95 menu bar primaryText contrast on cs.surface must be >= 4.5:1",
            ColorContrast.contrastRatio(fgColors.primaryText, win95Cs.surface) >= ColorContrast.WCAG_AA_TEXT,
        )
        assertTrue(
            "Retro OS Win95 menu bar secondaryText contrast on cs.surface must be >= 4.5:1",
            ColorContrast.contrastRatio(fgColors.secondaryText, win95Cs.surface) >= ColorContrast.WCAG_AA_TEXT,
        )
        assertTrue(
            "Retro OS Win95 menu bar accentText contrast on cs.surface must be >= 4.5:1",
            ColorContrast.contrastRatio(fgColors.accentText, win95Cs.surface) >= ColorContrast.WCAG_AA_TEXT,
        )

        // Verify non-sharp-bevel branches keep their distinct container tokens
        assertEquals(
            win95Cs.background,
            resolveDesktopBarContainerColor(colorScheme = win95Cs, showLcarsSweep = true),
        )
        assertEquals(
            win95Cs.surfaceContainerHigh,
            resolveDesktopBarContainerColor(colorScheme = win95Cs, isGlossTreatment = true),
        )
        assertEquals(
            win95Cs.surfaceContainerHigh,
            resolveDesktopBarContainerColor(colorScheme = win95Cs, useFrostedGlass = true),
        )
        assertEquals(
            win95Cs.surfaceContainerHigh,
            resolveDesktopBarContainerColor(colorScheme = win95Cs, isAquaPorcelain = true),
        )
        assertEquals(
            win95Cs.surfaceContainer,
            resolveDesktopBarContainerColor(colorScheme = win95Cs),
        )
    }

    @Test
    fun pressEditorialDesktopBarsResolvePaperGroundsBackdropAndHighContrastRules() {
        val press = LayoutPacks.PRESS
        assertEquals(NavChrome.BOTTOM_EDITORIAL, press.navChrome)
        val palettes = listOf(
            Palettes.byKey("material_design_light"),
            Palettes.byKey("material_design_dark"),
        )
        for (palette in palettes) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, press, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, press, cs, highContrast = highContrast)
                val look = LookResolver.resolve(press, cs, lp, highContrast = highContrast)
                val isSharpBevel = LookResolver.isSharpBevel(press)
                assertFalse("Press must not be classified as sharp bevel", isSharpBevel)

                val menuBarContainer = resolveDesktopBarContainerColor(
                    colorScheme = cs,
                    isPressEditorial = true,
                    isMenuBar = true,
                )
                val taskbarContainer = resolveDesktopBarContainerColor(
                    colorScheme = cs,
                    isPressEditorial = true,
                    isMenuBar = false,
                )
                assertEquals("Press DesktopMenuBar must use cs.background", cs.background, menuBarContainer)
                assertEquals("Press DesktopTaskbar must use cs.surface", cs.surface, taskbarContainer)

                val taskbarBackdrop = resolveDesktopTaskbarBackdropColor(
                    colorScheme = cs,
                    surfaceTreatment = look.surfaceTreatment,
                    isSharpBevel = isSharpBevel,
                    glassEnabled = false,
                    isPressEditorial = true,
                )
                assertEquals("Press taskbar backdrop must use cs.surface", cs.surface, taskbarBackdrop)

                val ruleWidth = resolveHighContrastShellRuleWidth(
                    layoutBorderWidth = press.borderWidth,
                    controlBorderWidth = look.controlBorderWidth,
                )
                if (highContrast) {
                    assertTrue(
                        "High Contrast Press desktop bar rule width ($ruleWidth) must be >= 2.dp",
                        ruleWidth >= 2.dp,
                    )
                } else {
                    assertEquals(1.dp, ruleWidth)
                }

                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                val taskbarCases = listOf(
                    Triple(cs.primaryContainer, true, false),
                    Triple(cs.surfaceContainerHigh, false, false),
                    Triple(cs.surfaceContainerLow, false, true),
                )
                for ((container, isActive, isMinimized) in taskbarCases) {
                    val chrome = resolveDesktopTaskbarControlBorderColors(
                        colorScheme = cs,
                        containerColor = container,
                        taskbarBackdrop = taskbarBackdrop,
                        isActive = isActive,
                        isMinimized = isMinimized,
                        highContrast = highContrast,
                    )
                    assertTrue(
                        "Press taskbar control border contrast vs cs.surface must meet $chromeFloor:1 (${palette.key}, hc=$highContrast)",
                        ColorContrast.contrastRatio(chrome.borderColor, taskbarBackdrop) >= chromeFloor - 0.01,
                    )
                    assertTrue(
                        "Press taskbar control border contrast vs pill fill must meet $chromeFloor:1 (${palette.key}, hc=$highContrast)",
                        ColorContrast.contrastRatio(chrome.borderColor, chrome.containerColor) >= chromeFloor - 0.01,
                    )
                }

                val menuFg = resolveDesktopBarForegroundColors(
                    surfaceTreatment = look.surfaceTreatment,
                    barContainerColor = menuBarContainer,
                    colorScheme = cs,
                    specularHighlight = lp.specularHighlight,
                    isLight = lp.isLight,
                    glassEnabled = false,
                    minTextContrast = look.textFloor,
                )
                assertTrue(
                    "Press menu bar primaryText contrast on cs.background must meet ${look.textFloor}:1",
                    ColorContrast.contrastRatio(menuFg.primaryText, menuBarContainer) >= look.textFloor - 0.01,
                )
            }
        }
    }

    @Test
    fun dockActiveIdsDeriveMiniFromMiniMapAndInvFromDesktopFloaters() {
        val openInventoryFloaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val minimizedInventoryFloaters = openInventoryFloaters.map { floater ->
            if (floater.id == "inventory") floater.copy(isMinimized = true, isFocused = false) else floater
        }

        // Desktop floater mode: INV reflects open non-minimized floater even when destination stays WORLD
        val desktopActive = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = true,
            desktopModeEnabled = true,
            desktopFloaters = openInventoryFloaters,
            destination = NavDestination.WORLD,
        )
        assertTrue(DesktopDockButtonId.MINI in desktopActive)
        assertTrue(DesktopDockButtonId.INV in desktopActive)

        // Minimized inventory floater and hidden mini-map clear both active states
        val desktopInactive = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = minimizedInventoryFloaters,
            destination = NavDestination.INVENTORY,
        )
        assertFalse(DesktopDockButtonId.MINI in desktopInactive)
        assertFalse(DesktopDockButtonId.INV in desktopInactive)

        // Non-desktop fallback: INV follows NavDestination.INVENTORY
        val nonDesktopActive = resolveDesktopDockActiveIds(
            isFlying = true,
            isSeated = false,
            isGroundSitting = true,
            aoEnabled = true,
            miniMapVisible = false,
            desktopModeEnabled = false,
            desktopFloaters = minimizedInventoryFloaters,
            destination = NavDestination.INVENTORY,
        )
        assertEquals(
            setOf(
                DesktopDockButtonId.FLY,
                DesktopDockButtonId.SIT,
                DesktopDockButtonId.AO,
                DesktopDockButtonId.INV,
            ),
            nonDesktopActive,
        )

        // Desktop floater mode: VOICE reflects open non-minimized "voice" floater
        val openVoiceFloaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "voice") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val minimizedVoiceFloaters = openVoiceFloaters.map { floater ->
            if (floater.id == "voice") floater.copy(isMinimized = true, isFocused = false) else floater
        }
        val desktopVoiceActive = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = openVoiceFloaters,
            destination = NavDestination.WORLD,
        )
        assertTrue(DesktopDockButtonId.VOICE in desktopVoiceActive)

        val desktopVoiceMinimized = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = minimizedVoiceFloaters,
            destination = NavDestination.WORLD,
        )
        assertFalse(DesktopDockButtonId.VOICE in desktopVoiceMinimized)

        val nonDesktopVoiceActive = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = false,
            desktopFloaters = openVoiceFloaters,
            destination = NavDestination.WORLD,
        )
        assertFalse(DesktopDockButtonId.VOICE in nonDesktopVoiceActive)
    }

    @Test
    fun dockButtonActionsRouteVoiceMiniBuildAndInventoryToDedicatedActions() {
        assertEquals(DesktopMenuAction.OpenVoice, resolveDesktopDockAction(DesktopDockButtonId.VOICE))
        assertEquals(DesktopMenuAction.ToggleMiniMap, resolveDesktopDockAction(DesktopDockButtonId.MINI))
        assertEquals(DesktopMenuAction.ToggleBuildTools, resolveDesktopDockAction(DesktopDockButtonId.BUILD))
        assertEquals(DesktopMenuAction.ToggleFloater("inventory"), resolveDesktopDockAction(DesktopDockButtonId.INV))
    }

    @Test
    fun editMenuDisablesUndoAndRedoWhenBuildHistoryUnavailableAndSkipsInKeyboardNav() {
        val floaters = defaultDesktopFloaters()
        val disabledItems = buildDesktopMenuItems(
            menuId = DesktopMenuId.EDIT,
            floaters = floaters,
            canUndo = false,
            canRedo = false,
        ).associateBy { it.id }
        assertFalse(disabledItems.getValue("edit_undo").isInteractive)
        assertFalse(disabledItems.getValue("edit_redo").isInteractive)
        assertTrue(disabledItems.getValue("edit_profile").isInteractive)

        val opened = DesktopMenuNavigationReducer.openMenu(
            menuIndex = DesktopMenuId.EDIT.ordinal,
            floaters = floaters,
            canUndo = false,
            canRedo = false,
        )
        val editItems = buildDesktopMenuItems(
            menuId = DesktopMenuId.EDIT,
            floaters = floaters,
            canUndo = false,
            canRedo = false,
        )
        assertEquals("edit_profile", editItems[opened.activeItemIndex].id)

        val enabledUndoOnly = buildDesktopMenuItems(
            menuId = DesktopMenuId.EDIT,
            floaters = floaters,
            canUndo = true,
            canRedo = false,
        ).associateBy { it.id }
        assertTrue(enabledUndoOnly.getValue("edit_undo").isInteractive)
        assertFalse(enabledUndoOnly.getValue("edit_redo").isInteractive)
    }

    @Test
    fun desktopShortcutAndPaneCyclingGatingCombinesShellModalWorldOverlayAndTextFocus() {
        assertFalse(hasBlockingDesktopShortcutOverlay(hasOpenShellModal = false, hasOpenWorldOverlay = false))
        assertTrue(hasBlockingDesktopShortcutOverlay(hasOpenShellModal = true, hasOpenWorldOverlay = false))
        assertTrue(hasBlockingDesktopShortcutOverlay(hasOpenShellModal = false, hasOpenWorldOverlay = true))
        assertTrue(hasBlockingDesktopShortcutOverlay(hasOpenShellModal = true, hasOpenWorldOverlay = true))

        val openGating = DesktopShortcutGatingState(
            textInputFocused = false,
            hasOpenShellModal = false,
            hasOpenWorldOverlay = false,
        )
        assertFalse(openGating.hasBlockingOverlay)

        // When no modal, world overlay, or text field is active, Ctrl+Q, Ctrl+Shift+H, Ctrl+M, Ctrl+K, and Ctrl+Shift+K all fire.
        assertEquals(
            ShellPreviewShortcutOutcome.DispatchDesktopAction(DesktopMenuAction.Logout),
            resolveShellPreviewShortcut(
                key = Key.Q,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                gating = openGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertEquals(
            ShellPreviewShortcutOutcome.DispatchDesktopAction(DesktopMenuAction.TeleportHome),
            resolveShellPreviewShortcut(
                key = Key.H,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                gating = openGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertEquals(
            ShellPreviewShortcutOutcome.DispatchDesktopAction(DesktopMenuAction.ToggleWorldMap),
            resolveShellPreviewShortcut(
                key = Key.M,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                gating = openGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertEquals(
            ShellPreviewShortcutOutcome.DispatchDesktopAction(DesktopMenuAction.OpenCommandPalette),
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                gating = openGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertEquals(
            ShellPreviewShortcutOutcome.CyclePersistentSidePane,
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                gating = openGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                gating = openGating,
                isPersistentRadarMapVisible = false,
            ),
        )
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = true,
                gating = openGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = true,
                gating = openGating,
                isPersistentRadarMapVisible = true,
            ),
        )

        val blockedStates = listOf(
            DesktopShortcutGatingState(textInputFocused = true, hasOpenShellModal = false, hasOpenWorldOverlay = false),
            DesktopShortcutGatingState(textInputFocused = false, hasOpenShellModal = true, hasOpenWorldOverlay = false),
            DesktopShortcutGatingState(textInputFocused = false, hasOpenShellModal = false, hasOpenWorldOverlay = true),
            DesktopShortcutGatingState(textInputFocused = false, hasOpenShellModal = true, hasOpenWorldOverlay = true),
            DesktopShortcutGatingState(textInputFocused = true, hasOpenShellModal = true, hasOpenWorldOverlay = true),
        )
        for (blocked in blockedStates) {
            assertNull(
                "Ctrl+Q must be suppressed for $blocked",
                resolveShellPreviewShortcut(
                    key = Key.Q,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    gating = blocked,
                    isPersistentRadarMapVisible = true,
                ),
            )
            assertNull(
                "Ctrl+Shift+H must be suppressed for $blocked",
                resolveShellPreviewShortcut(
                    key = Key.H,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = true,
                    isAltPressed = false,
                    gating = blocked,
                    isPersistentRadarMapVisible = true,
                ),
            )
            assertNull(
                "Ctrl+M must be suppressed for $blocked",
                resolveShellPreviewShortcut(
                    key = Key.M,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    gating = blocked,
                    isPersistentRadarMapVisible = true,
                ),
            )
            assertNull(
                "Ctrl+K must be suppressed for $blocked",
                resolveShellPreviewShortcut(
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    gating = blocked,
                    isPersistentRadarMapVisible = true,
                ),
            )
            assertNull(
                "Ctrl+Shift+K must be suppressed for $blocked",
                resolveShellPreviewShortcut(
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = true,
                    isAltPressed = false,
                    gating = blocked,
                    isPersistentRadarMapVisible = true,
                ),
            )
        }
    }

    @Test
    fun worldInputOverlaySyncKeepsMovementAndDesktopShortcutGatingAligned() {
        val controller = app.linkpoint.viewer.input.WorldInputController(
            app.linkpoint.viewer.input.InputConfig.DEFAULT,
        )
        controller.worldActive = true

        // Opening a world overlay suppresses both 3D movement and desktop shortcuts.
        controller.overlayOpen = true
        assertFalse(controller.dispatchKeyDirect(android.view.KeyEvent.KEYCODE_W, down = true))
        val overlayGating = DesktopShortcutGatingState(
            textInputFocused = controller.textInputFocused,
            hasOpenShellModal = false,
            hasOpenWorldOverlay = controller.overlayOpen,
        )
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.Q,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                gating = overlayGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                gating = overlayGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                gating = overlayGating,
                isPersistentRadarMapVisible = true,
            ),
        )

        // Closing the world overlay (or switching away from the world screen) restores shortcuts.
        controller.overlayOpen = false
        assertTrue(controller.dispatchKeyDirect(android.view.KeyEvent.KEYCODE_W, down = true))
        val restoredGating = DesktopShortcutGatingState(
            textInputFocused = controller.textInputFocused,
            hasOpenShellModal = false,
            hasOpenWorldOverlay = controller.overlayOpen,
        )
        assertEquals(
            ShellPreviewShortcutOutcome.DispatchDesktopAction(DesktopMenuAction.Logout),
            resolveShellPreviewShortcut(
                key = Key.Q,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                gating = restoredGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertEquals(
            ShellPreviewShortcutOutcome.DispatchDesktopAction(DesktopMenuAction.OpenCommandPalette),
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                gating = restoredGating,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertEquals(
            ShellPreviewShortcutOutcome.CyclePersistentSidePane,
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                gating = restoredGating,
                isPersistentRadarMapVisible = true,
            ),
        )
    }

    @Test
    fun hasBlockingShortcutOverlayCombinesShellModalAndWorldOverlay() {
        assertFalse(hasBlockingShortcutOverlay(hasOpenShellModal = false, hasOpenWorldOverlay = false))
        assertTrue(hasBlockingShortcutOverlay(hasOpenShellModal = true, hasOpenWorldOverlay = false))
        assertTrue(hasBlockingShortcutOverlay(hasOpenShellModal = false, hasOpenWorldOverlay = true))
        assertTrue(hasBlockingShortcutOverlay(hasOpenShellModal = true, hasOpenWorldOverlay = true))
    }

    @Test
    fun dispatchRootPreviewKeyEventSuppressesShortcutsAndPaneCycleAcrossModalWorldOverlayAndTextInput() {
        val floaters = defaultDesktopFloaters()
        val chords = listOf(
            Triple(Key.Q, false, "action:${DesktopMenuAction.Logout}"),
            Triple(Key.H, true, "action:${DesktopMenuAction.TeleportHome}"),
            Triple(Key.M, false, "action:${DesktopMenuAction.ToggleWorldMap}"),
            Triple(Key.K, false, "action:${DesktopMenuAction.OpenCommandPalette}"),
            Triple(Key.K, true, "cycle"),
        )

        val blockingCombinations = listOf(
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(true, true, false),
            Triple(false, false, true),
            Triple(false, true, true),
        )

        for ((shellModal, worldOverlay, textFocused) in blockingCombinations) {
            for ((key, shift, _) in chords) {
                val events = mutableListOf<String>()
                val consumed = dispatchRootPreviewKeyEvent(
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = shift,
                    isAltPressed = false,
                    textInputFocused = textFocused,
                    hasOpenModal = shellModal,
                    hasOpenWorldOverlay = worldOverlay,
                    isPersistentRadarMapVisible = true,
                    floaters = floaters,
                    isDesktopFloatersMode = false,
                    performUiAudio = { events += "sound:$it" },
                    onCyclePersistentPane = { events += "cycle" },
                    onDispatchDesktopMenuAction = { events += "action:$it" },
                )
                assertFalse(
                    "Expected $key (shift=$shift) to be suppressed for shellModal=$shellModal, worldOverlay=$worldOverlay, textFocused=$textFocused",
                    consumed,
                )
                assertTrue(
                    "Expected no audio or action events when suppressed, got $events",
                    events.isEmpty(),
                )
            }
        }

        // Restored once shell modal, world overlay, and text input focus are all clear
        for ((key, shift, expectedEvent) in chords) {
            val events = mutableListOf<String>()
            val consumed = dispatchRootPreviewKeyEvent(
                key = key,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = shift,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                hasOpenWorldOverlay = false,
                isPersistentRadarMapVisible = true,
                floaters = floaters,
                isDesktopFloatersMode = false,
                performUiAudio = { events += "sound:$it" },
                onCyclePersistentPane = { events += "cycle" },
                onDispatchDesktopMenuAction = { events += "action:$it" },
            )
            assertTrue("Expected $key (shift=$shift) to fire when all gates are clear", consumed)
            assertTrue("Expected $expectedEvent in $events", expectedEvent in events)
        }
    }

    @Test
    fun desktopChromeFallbackShortcutResolverRespectsLiveModalOverlayAndTextInputGates() {
        var textFocused = false
        var shellModalOpen = false
        var worldOverlayOpen = false
        val state = DesktopChromeState(
            enabled = true,
            onPreviewShortcutKeyEvent = null,
            isTextInputFocused = { textFocused },
            hasOpenModal = { shellModalOpen },
            hasOpenWorldOverlay = { worldOverlayOpen },
        )

        val expectedByChord = listOf(
            Triple(Key.Q, false, DesktopMenuAction.Logout),
            Triple(Key.H, true, DesktopMenuAction.TeleportHome),
            Triple(Key.M, false, DesktopMenuAction.ToggleWorldMap),
            Triple(Key.K, false, DesktopMenuAction.OpenCommandPalette),
        )

        // All gates clear -> shortcuts resolve normally
        for ((key, shift, expected) in expectedByChord) {
            assertEquals(
                expected,
                resolveDesktopChromeFallbackShortcutAction(
                    desktopChrome = state,
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = shift,
                    isAltPressed = false,
                ),
            )
        }

        // Shell modal active -> suppressed
        shellModalOpen = true
        for ((key, shift, _) in expectedByChord) {
            assertNull(
                resolveDesktopChromeFallbackShortcutAction(
                    desktopChrome = state,
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = shift,
                    isAltPressed = false,
                ),
            )
        }

        // World overlay active -> suppressed
        shellModalOpen = false
        worldOverlayOpen = true
        for ((key, shift, _) in expectedByChord) {
            assertNull(
                resolveDesktopChromeFallbackShortcutAction(
                    desktopChrome = state,
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = shift,
                    isAltPressed = false,
                ),
            )
        }

        // Text input focused -> suppressed
        worldOverlayOpen = false
        textFocused = true
        for ((key, shift, _) in expectedByChord) {
            assertNull(
                resolveDesktopChromeFallbackShortcutAction(
                    desktopChrome = state,
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = shift,
                    isAltPressed = false,
                ),
            )
        }

        // Gates cleared -> shortcuts restored
        textFocused = false
        for ((key, shift, expected) in expectedByChord) {
            assertEquals(
                expected,
                resolveDesktopChromeFallbackShortcutAction(
                    desktopChrome = state,
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = shift,
                    isAltPressed = false,
                ),
            )
        }
    }

    @Test
    fun metroTaskbarControlsKeepControlBorderWidthAndRectangleFocusIndicatorAcrossPalettes() {
        val metro = LayoutPacks.METRO
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, metro)
            val lp = buildLinkpointExtraColors(palette, metro, cs)
            val look = LookResolver.resolve(metro, cs, lp, palette.effects, palette.desktopAdaptation)

            assertEquals(
                "METRO/${palette.key} active taskbar border width must equal controlBorderWidth",
                look.controlBorderWidth,
                resolveDesktopTaskbarControlBorderWidth(look, isActive = true),
            )
            assertEquals(
                "METRO/${palette.key} inactive taskbar border width must equal controlBorderWidth",
                look.controlBorderWidth,
                resolveDesktopTaskbarControlBorderWidth(look, isActive = false),
            )
            assertEquals(
                "METRO/${palette.key} taskbar focus indicator must be RectangleShape",
                RectangleShape,
                resolveDesktopTaskbarFocusIndicatorShape(look),
            )
        }
    }

    @Test
    fun sharpRuleTaskbarControlsKeepHairlineControlBorderWidthAcrossRuleRailAndSwiss() {
        for (pack in listOf(LayoutPacks.RULE_RAIL, LayoutPacks.SWISS)) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val lp = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, lp, palette.effects, palette.desktopAdaptation)

                assertEquals(
                    "${pack.key}/${palette.key} controlBorderWidth must be 1.dp hairline",
                    1.dp,
                    look.controlBorderWidth,
                )
                assertEquals(
                    "${pack.key}/${palette.key} active taskbar border width must stay 1.dp controlBorderWidth",
                    look.controlBorderWidth,
                    resolveDesktopTaskbarControlBorderWidth(look, isActive = true),
                )
                assertEquals(
                    "${pack.key}/${palette.key} inactive taskbar border width must stay 1.dp controlBorderWidth",
                    look.controlBorderWidth,
                    resolveDesktopTaskbarControlBorderWidth(look, isActive = false),
                )
                assertEquals(
                    "${pack.key}/${palette.key} taskbar focus indicator must be RectangleShape",
                    RectangleShape,
                    resolveDesktopTaskbarFocusIndicatorShape(look),
                )
            }
        }

        val palette = Palettes.byKey("deco")
        val polishedCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedLp = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, polishedCs)
        val polishedLook = LookResolver.resolve(
            LayoutPacks.POLISHED,
            polishedCs,
            polishedLp,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertEquals(
            "POLISHED active taskbar border width must stay 2.dp",
            2.dp,
            resolveDesktopTaskbarControlBorderWidth(polishedLook, isActive = true),
        )
        assertEquals(
            "POLISHED inactive taskbar border width must stay 1.dp",
            1.dp,
            resolveDesktopTaskbarControlBorderWidth(polishedLook, isActive = false),
        )

        val expressiveCs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val expressiveLp = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE, expressiveCs)
        val expressiveLook = LookResolver.resolve(
            LayoutPacks.M3_EXPRESSIVE,
            expressiveCs,
            expressiveLp,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertEquals(
            "M3_EXPRESSIVE active taskbar border width must stay 0.dp",
            0.dp,
            resolveDesktopTaskbarControlBorderWidth(expressiveLook, isActive = true),
        )
        assertEquals(
            "M3_EXPRESSIVE inactive taskbar border width must stay 0.dp",
            0.dp,
            resolveDesktopTaskbarControlBorderWidth(expressiveLook, isActive = false),
        )
    }

    @Test
    fun resolveDesktopTaskbarWidthCaps_scalesMonotonicallyAndFitsEightDockButtonsAt1000And1024Dp() {
        val sampleWidths = listOf(
            400.dp,
            600.dp,
            720.dp,
            840.dp,
            960.dp,
            1000.dp,
            1023.dp,
            1024.dp,
            1100.dp,
            1200.dp,
            1360.dp,
            1440.dp,
        )
        val capsByWidth = sampleWidths.map { width -> width to resolveDesktopTaskbarWidthCaps(width) }

        // Monotonic non-decreasing progression across all widths (no upward jump below 1024.dp).
        for (i in 1 until capsByWidth.size) {
            val (prevWidth, prev) = capsByWidth[i - 1]
            val (currWidth, curr) = capsByWidth[i]
            assertTrue(
                "chatMinWidth must not decrease from $prevWidth (${prev.chatMinWidth}) to $currWidth (${curr.chatMinWidth})",
                curr.chatMinWidth >= prev.chatMinWidth,
            )
            assertTrue(
                "chatMaxWidth must not decrease from $prevWidth (${prev.chatMaxWidth}) to $currWidth (${curr.chatMaxWidth})",
                curr.chatMaxWidth >= prev.chatMaxWidth,
            )
            assertTrue(
                "dockMaxWidth must not decrease from $prevWidth (${prev.dockMaxWidth}) to $currWidth (${curr.dockMaxWidth})",
                curr.dockMaxWidth >= prev.dockMaxWidth,
            )
            assertTrue(
                "chatMinWidth (${curr.chatMinWidth}) must not exceed chatMaxWidth (${curr.chatMaxWidth}) at $currWidth",
                curr.chatMinWidth <= curr.chatMaxWidth,
            )
        }

        // Mac Aqua inner width (1000.dp) and default 1024.dp must fit all 8 default dock buttons (>= 412.dp)
        // while still reserving at least DESKTOP_FLOATER_PILLS_MIN_WIDTH (120.dp) for floater pills.
        val caps1000 = resolveDesktopTaskbarWidthCaps(1000.dp)
        assertTrue(
            "Expected chatMaxWidth <= 260.dp at 1000.dp (no upward jump below 1024.dp), got ${caps1000.chatMaxWidth}",
            caps1000.chatMaxWidth <= DESKTOP_CHAT_INPUT_MIN_WIDTH,
        )
        assertTrue(
            "Expected dockMaxWidth >= 412.dp at 1000.dp, got ${caps1000.dockMaxWidth}",
            caps1000.dockMaxWidth >= 412.dp,
        )
        assertTrue(
            "Expected at least 120.dp reserved for floater pills at 1000.dp",
            1000.dp - caps1000.chatMaxWidth - caps1000.dockMaxWidth - 120.dp - 48.dp >= DESKTOP_FLOATER_PILLS_MIN_WIDTH,
        )

        val caps1024 = resolveDesktopTaskbarWidthCaps(1024.dp)
        assertEquals(260.dp, caps1024.chatMinWidth)
        assertEquals(260.dp, caps1024.chatMaxWidth)
        assertTrue(
            "Expected dockMaxWidth >= 412.dp at 1024.dp, got ${caps1024.dockMaxWidth}",
            caps1024.dockMaxWidth >= 412.dp,
        )
        assertTrue(
            "Expected at least 120.dp reserved for floater pills at 1024.dp",
            1024.dp - caps1024.chatMaxWidth - caps1024.dockMaxWidth - 120.dp - 48.dp >= DESKTOP_FLOATER_PILLS_MIN_WIDTH,
        )

        // Existing 1440.dp behavior stays intact.
        val caps1440 = resolveDesktopTaskbarWidthCaps(1440.dp)
        assertEquals(340.dp, caps1440.chatMaxWidth)
        assertEquals(702.dp, caps1440.dockMaxWidth)

        // Narrow widths clamp cleanly at 160.dp minimum.
        val capsNarrow = resolveDesktopTaskbarWidthCaps(400.dp)
        assertEquals(160.dp, capsNarrow.dockMaxWidth)
        assertEquals(140.dp, capsNarrow.chatMinWidth)
        assertEquals(160.dp, capsNarrow.chatMaxWidth)

        // Font scale reserve reductions (+21.dp at 1.35f, +30.dp at 1.5f) preserved at 720.dp, 1000.dp, and 1024.dp.
        for (width in listOf(720.dp, 1000.dp, 1024.dp)) {
            val base = resolveDesktopTaskbarWidthCaps(width, fontScale = 1.0f)
            val largeType = resolveDesktopTaskbarWidthCaps(width, fontScale = 1.35f)
            val os15x = resolveDesktopTaskbarWidthCaps(width, fontScale = 1.5f)
            assertEquals(
                "Expected 21.dp dockMaxWidth reduction at 1.35f for $width",
                21f,
                (base.dockMaxWidth - largeType.dockMaxWidth).value,
                0.01f,
            )
            assertEquals(
                "Expected 30.dp dockMaxWidth reduction at 1.5f for $width",
                30f,
                (base.dockMaxWidth - os15x.dockMaxWidth).value,
                0.01f,
            )
        }
    }

    @Test
    fun resolveDesktopTaskbarWidthCaps_deductsLeadingControlReserveMonotonicallyAndShrinksChatBeforeStarvingPills() {
        val sampleWidths = listOf(
            400.dp,
            600.dp,
            720.dp,
            840.dp,
            960.dp,
            1000.dp,
            1023.dp,
            1024.dp,
            1100.dp,
            1200.dp,
            1360.dp,
            1440.dp,
        )
        for (reserve in listOf(56.dp, 80.dp, 124.dp)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                val capsByWidth = sampleWidths.map { width ->
                    width to resolveDesktopTaskbarWidthCaps(
                        taskbarWidth = width,
                        fontScale = scale,
                        leadingControlReserve = reserve,
                    )
                }
                for (i in 1 until capsByWidth.size) {
                    val (prevWidth, prev) = capsByWidth[i - 1]
                    val (currWidth, curr) = capsByWidth[i]
                    assertTrue(
                        "chatMinWidth must not decrease from $prevWidth to $currWidth (reserve=$reserve, scale=$scale)",
                        curr.chatMinWidth >= prev.chatMinWidth,
                    )
                    assertTrue(
                        "chatMaxWidth must not decrease from $prevWidth to $currWidth (reserve=$reserve, scale=$scale)",
                        curr.chatMaxWidth >= prev.chatMaxWidth,
                    )
                    assertTrue(
                        "dockMaxWidth must not decrease from $prevWidth to $currWidth (reserve=$reserve, scale=$scale)",
                        curr.dockMaxWidth >= prev.dockMaxWidth,
                    )
                    assertTrue(
                        "chatMinWidth (${curr.chatMinWidth}) must not exceed chatMaxWidth (${curr.chatMaxWidth}) at $currWidth (reserve=$reserve, scale=$scale)",
                        curr.chatMinWidth <= curr.chatMaxWidth,
                    )
                }
            }
        }

        // Negative or zero reserve must match the default zero-reserve path identically.
        assertEquals(
            resolveDesktopTaskbarWidthCaps(1024.dp, fontScale = 1.0f),
            resolveDesktopTaskbarWidthCaps(1024.dp, fontScale = 1.0f, leadingControlReserve = (-12).dp),
        )

        // At 1024.dp / 1.0x, positive leading reserve deducts from dockMaxWidth while preserving chat and pills reserve.
        val base1024 = resolveDesktopTaskbarWidthCaps(1024.dp, fontScale = 1.0f)
        val aero1024 = resolveDesktopTaskbarWidthCaps(1024.dp, fontScale = 1.0f, leadingControlReserve = 56.dp)
        assertEquals(base1024.chatMaxWidth, aero1024.chatMaxWidth)
        assertEquals(56f, (base1024.dockMaxWidth - aero1024.dockMaxWidth).value, 0.01f)
        assertTrue(
            "Expected at least 120.dp reserved for floater pills at 1024.dp with Frutiger Aero orb",
            1024.dp - 56.dp - aero1024.chatMaxWidth - aero1024.dockMaxWidth - 120.dp - 48.dp >= DESKTOP_FLOATER_PILLS_MIN_WIDTH - 0.01.dp,
        )

        // At 720.dp / 2.0x with Win95 Start button reserve, dockMaxWidth hits its 160.dp floor and chatMaxWidth
        // shrinks down to the 140.dp floor before cutting into the 120.dp floater pills reserve.
        val win95Compact2x = resolveDesktopTaskbarWidthCaps(
            taskbarWidth = 720.dp,
            fontScale = 2.0f,
            leadingControlReserve = 124.dp,
        )
        assertEquals(160.dp, win95Compact2x.dockMaxWidth)
        assertEquals(140.dp, win95Compact2x.chatMaxWidth)
        assertEquals(140.dp, win95Compact2x.chatMinWidth)

        // Win95 trailing system tray reserve is 0.dp for non-Win95 themes and keeps pills + dock visible at 1024.dp.
        assertEquals(
            0.dp,
            resolveDesktopTaskbarTrailingControlReserve(
                isWin95Classic = false,
                fontScale = 1.0f,
                itemSpacing = 8.dp,
                hasUnreadCue = true,
            ),
        )
        val win95Leading = resolveDesktopTaskbarLeadingControlReserve(
            hasCustomLeadingContent = false,
            isFrutigerAero = false,
            isWin95Classic = true,
            fontScale = 1.0f,
            itemSpacing = 8.dp,
        )
        val win95Trailing = resolveDesktopTaskbarTrailingControlReserve(
            isWin95Classic = true,
            fontScale = 1.0f,
            itemSpacing = 8.dp,
            hasUnreadCue = false,
        )
        val win95At1024 = resolveDesktopTaskbarWidthCaps(
            taskbarWidth = 1024.dp,
            fontScale = 1.0f,
            leadingControlReserve = win95Leading,
            trailingControlReserve = win95Trailing,
        )
        assertTrue("Win95 dockMaxWidth at 1024dp must remain above 160dp floor", win95At1024.dockMaxWidth > 160.dp)
        assertTrue(
            "Win95 floater pills reserve at 1024dp must remain >= DESKTOP_FLOATER_PILLS_MIN_WIDTH",
            1024.dp - win95Leading - win95Trailing - win95At1024.chatMaxWidth - win95At1024.dockMaxWidth - 120.dp - 48.dp >=
                DESKTOP_FLOATER_PILLS_MIN_WIDTH - 0.01.dp,
        )
    }

    @Test
    fun resolveDesktopTaskbarLeadingControlReserve_matchesFrutigerAeroWin95AndCustomLeadingContent() {
        assertEquals(
            0.dp,
            resolveDesktopTaskbarLeadingControlReserve(
                hasCustomLeadingContent = false,
                isFrutigerAero = false,
                isWin95Classic = false,
                fontScale = 1.0f,
                itemSpacing = 8.dp,
            ),
        )
        assertEquals(
            56.dp,
            resolveDesktopTaskbarLeadingControlReserve(
                hasCustomLeadingContent = false,
                isFrutigerAero = true,
                isWin95Classic = false,
                fontScale = 2.0f,
                itemSpacing = 8.dp,
            ),
        )
        assertEquals(
            56.dp,
            resolveDesktopTaskbarLeadingControlReserve(
                hasCustomLeadingContent = true,
                isFrutigerAero = false,
                isWin95Classic = false,
                fontScale = 1.0f,
                itemSpacing = 8.dp,
            ),
        )
        val win95Base = resolveDesktopTaskbarLeadingControlReserve(
            hasCustomLeadingContent = false,
            isFrutigerAero = false,
            isWin95Classic = true,
            fontScale = 1.0f,
            itemSpacing = 8.dp,
        )
        val win9515x = resolveDesktopTaskbarLeadingControlReserve(
            hasCustomLeadingContent = false,
            isFrutigerAero = false,
            isWin95Classic = true,
            fontScale = 1.5f,
            itemSpacing = 8.dp,
        )
        val win9520x = resolveDesktopTaskbarLeadingControlReserve(
            hasCustomLeadingContent = false,
            isFrutigerAero = false,
            isWin95Classic = true,
            fontScale = 2.0f,
            itemSpacing = 8.dp,
        )
        assertTrue("Win95 reserve must exceed 48.dp + gap at 1.0x, got $win95Base", win95Base >= 56.dp)
        assertTrue("Win95 reserve must grow from 1.0x ($win95Base) to 1.5x ($win9515x)", win9515x > win95Base)
        assertTrue("Win95 reserve must grow from 1.5x ($win9515x) to 2.0x ($win9520x)", win9520x > win9515x)
    }

    @Test
    fun resolveCapsuleEndcapHorizontalInset_clearsAll30DensityAndHeightCombinationsWithoutClipping() {
        val barHeights = listOf(48.dp, 52.dp, 56.dp, 60.dp, 64.dp)
        val capsulePacks = listOf(LayoutPacks.ORBITAL, LayoutPacks.LIQUID_GLASS)
        val nonCapsulePacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.WIN95,
            LayoutPacks.STARGATE,
        )

        var testedCombinations = 0
        for (densityProfile in DensityProfile.entries) {
            val tokens = LookResolver.densityTokensFor(densityProfile)
            for (barHeight in barHeights) {
                val radius = barHeight.value / 2.0
                for ((verticalPadding, basePadding) in listOf(
                    0.dp to tokens.listSpacing,
                    2.dp to tokens.textButtonHorizontalPadding,
                )) {
                    testedCombinations++
                    val v = verticalPadding.value.toDouble().coerceIn(0.0, radius)
                    val exactClearance = radius - sqrt(v * (2.0 * radius - v))
                    val inset = LookResolver.resolveCapsuleEndcapHorizontalInset(
                        barHeight = barHeight,
                        verticalPadding = verticalPadding,
                    )
                    assertTrue(
                        "Endcap inset $inset must clear exact arc $exactClearance for height=$barHeight v=$verticalPadding",
                        inset.value >= exactClearance - 1e-4,
                    )
                    for (pack in capsulePacks) {
                        val resolved = LookResolver.resolveDesktopCapsuleBarHorizontalPadding(
                            layout = pack.copy(densityProfile = densityProfile),
                            basePadding = basePadding,
                            barHeight = barHeight,
                            verticalPadding = verticalPadding,
                        )
                        assertTrue(
                            "Capsule pack ${pack.key} ($densityProfile, height=$barHeight, v=$verticalPadding) padding $resolved must be >= $exactClearance",
                            resolved.value >= exactClearance - 1e-4,
                        )
                        assertTrue(
                            "Capsule pack ${pack.key} padding $resolved must be >= basePadding $basePadding",
                            resolved >= basePadding,
                        )
                    }
                    for (pack in nonCapsulePacks) {
                        val resolved = LookResolver.resolveDesktopCapsuleBarHorizontalPadding(
                            layout = pack.copy(densityProfile = densityProfile),
                            basePadding = basePadding,
                            barHeight = barHeight,
                            verticalPadding = verticalPadding,
                        )
                        assertEquals(
                            "Non-capsule pack ${pack.key} must retain basePadding",
                            basePadding,
                            resolved,
                        )
                    }
                }
            }
        }
        assertEquals(30, testedCombinations)
        assertEquals(24.dp, LookResolver.resolveCapsuleEndcapHorizontalInset(barHeight = 48.dp, verticalPadding = 0.dp))
        assertEquals(16.dp, LookResolver.resolveCapsuleEndcapHorizontalInset(barHeight = 52.dp, verticalPadding = 2.dp))
        assertEquals(32.dp, LookResolver.resolveCapsuleEndcapHorizontalInset(barHeight = 64.dp, verticalPadding = 0.dp))
    }

    @Test
    fun resolveDesktopTaskbarWidthCaps_accountsForExtraCapsuleHorizontalInsetAt1024Dp() {
        val scenarios = listOf(
            // Orbital at 1024.dp viewport (1000.dp inner width) across Compact/Standard/Comfortable
            Triple(1000.dp, 20.dp, 412.dp),
            Triple(1000.dp, 16.dp, 426.dp),
            Triple(1000.dp, 12.dp, 440.dp),
            // Liquid Glass at 1024.dp viewport (996.dp inner width, Comfortable)
            Triple(996.dp, 12.dp, 440.dp),
        )
        for ((innerWidth, extraInset, minDockNeeded) in scenarios) {
            val caps = resolveDesktopTaskbarWidthCaps(
                taskbarWidth = innerWidth,
                fontScale = 1f,
                extraHorizontalInset = extraInset,
            )
            assertTrue(
                "chatMinWidth (${caps.chatMinWidth}) must not exceed chatMaxWidth (${caps.chatMaxWidth})",
                caps.chatMinWidth <= caps.chatMaxWidth,
            )
            assertTrue(
                "dockMaxWidth (${caps.dockMaxWidth}) must fit 8 dock buttons (>= $minDockNeeded) at innerWidth=$innerWidth extraInset=$extraInset",
                caps.dockMaxWidth >= minDockNeeded,
            )
            val remainingForPills = innerWidth - extraInset - caps.chatMaxWidth - caps.dockMaxWidth - 120.dp - 48.dp
            assertTrue(
                "Remaining floater pills reserve ($remainingForPills) must be >= $DESKTOP_FLOATER_PILLS_MIN_WIDTH at innerWidth=$innerWidth extraInset=$extraInset",
                remainingForPills >= DESKTOP_FLOATER_PILLS_MIN_WIDTH - 0.01.dp,
            )
        }
    }

    @Test
    fun secondaryInventoryFloatersAreEnumeratedFocusedCycledAndExcludedFromViewMenu() {
        val base = LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1440, heightDp = 900),
        )
        var state = base.copy(
            panels = base.panels.mapValues { (id, panel) ->
                if (id == "world_3d") panel else panel.copy(open = false, minimised = false, stackIndex = 0)
            },
        )
        val baseInv = state.panels.getValue("inventory")
        // Insert inventory#4 before inventory#2 to verify deterministic instance-number ordering.
        state = state.copy(
            panels = state.panels +
                ("chat" to state.panels.getValue("chat").copy(open = true, minimised = false, stackIndex = 1)) +
                ("inventory" to baseInv.copy(open = true, minimised = false, stackIndex = 2)) +
                ("inventory#4" to baseInv.copy(open = true, minimised = false, stackIndex = 3)) +
                ("inventory#2" to baseInv.copy(open = true, minimised = false, stackIndex = 5)) +
                ("inventory#3" to baseInv.copy(open = true, minimised = true, stackIndex = 4)),
        )

        // Default (null layoutState) remains 20 canonical entries.
        assertEquals(20, defaultDesktopFloaters().size)

        // Shared enumeration appends open secondary inventory floaters sorted by instance number.
        val defs = resolveDesktopFloaterDefinitions(state)
        assertEquals(23, defs.size)
        assertEquals(listOf("inventory#2", "inventory#3", "inventory#4"), defs.takeLast(3).map { it.id })

        // Focused floater resolves to inventory#2 (highest stackIndex = 5).
        assertEquals("inventory#2", resolveFocusedDesktopFloaterId(state))

        val floaters = buildDesktopFloatersFromLayout(state)
        assertEquals(23, floaters.size)
        val inv2Entry = floaters.first { it.id == "inventory#2" }
        val inv3Entry = floaters.first { it.id == "inventory#3" }
        val inv4Entry = floaters.first { it.id == "inventory#4" }
        assertTrue(inv2Entry.isOpen && !inv2Entry.isMinimized && inv2Entry.isFocused)
        assertTrue(inv3Entry.isOpen && inv3Entry.isMinimized && !inv3Entry.isFocused)
        assertTrue(inv4Entry.isOpen && !inv4Entry.isMinimized && !inv4Entry.isFocused)
        assertFalse(floaters.first { it.id == "chat" }.isFocused)
        assertFalse(floaters.first { it.id == "inventory" }.isFocused)

        // View menu stays strictly at the 20 canonical floaters.
        val viewItems = buildDesktopMenuItems(DesktopMenuId.VIEW, floaters)
        assertEquals(20, viewItems.size)
        assertTrue(viewItems.none { LpLayoutModel.isSecondaryInventoryPanelId(it.id.removePrefix("view_floater_")) })

        // Ctrl+Tab (forward) and Ctrl+Shift+Tab (reverse) visit chat -> inventory -> inventory#2 -> inventory#4,
        // skipping minimized inventory#3.
        assertEquals("inventory", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "chat", reverse = false))
        assertEquals("inventory#2", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory", reverse = false))
        assertEquals("inventory#4", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory#2", reverse = false))
        assertEquals("chat", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory#4", reverse = false))

        assertEquals("inventory#4", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "chat", reverse = true))
        assertEquals("inventory#2", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory#4", reverse = true))
        assertEquals("inventory", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory#2", reverse = true))
        assertEquals("chat", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = "inventory", reverse = true))

        // Null focusedFloaterId falls back to highest stackIndex (inventory#2) and advances to inventory#4.
        assertEquals("inventory#4", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = null, reverse = false))
        assertEquals("inventory", resolveNextDesktopFloaterToFocus(state, focusedFloaterId = null, reverse = true))

        // Minimizing inventory#2 drops focus to inventory#4 (next highest open non-minimized stackIndex = 3).
        val minimizedInv2 = LpLayoutModel.minimisePanel(state, "inventory#2")
        assertEquals("inventory#4", resolveFocusedDesktopFloaterId(minimizedInv2))
    }

    @Test
    fun resolveDesktopDockActiveIdsKeepsInvActiveWhenAnyInventoryFloaterIsVisible() {
        val base = LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1440, heightDp = 900),
        )
        val closedPanels = base.panels.mapValues { (id, panel) ->
            if (id == "world_3d") panel else panel.copy(open = false, minimised = false, stackIndex = 0)
        }
        val invBase = closedPanels.getValue("inventory")

        // Primary inventory minimized, secondary inventory#2 open and visible -> INV stays active.
        val secondaryOnlyVisible = base.copy(
            panels = closedPanels +
                ("inventory" to invBase.copy(open = true, minimised = true, stackIndex = 1)) +
                ("inventory#2" to invBase.copy(open = true, minimised = false, stackIndex = 2)),
        )
        val activeWithSecondary = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = buildDesktopFloatersFromLayout(secondaryOnlyVisible),
            destination = NavDestination.WORLD,
        )
        assertTrue(DesktopDockButtonId.INV in activeWithSecondary)

        // All inventory floaters minimized -> INV clears.
        val allMinimized = LpLayoutModel.minimisePanel(secondaryOnlyVisible, "inventory#2")
        val inactiveWhenAllMinimized = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = buildDesktopFloatersFromLayout(allMinimized),
            destination = NavDestination.WORLD,
        )
        assertFalse(DesktopDockButtonId.INV in inactiveWhenAllMinimized)
    }

    @Test
    fun dispatchDesktopNearbyChatRoutesSlashCommandsPreservesOfflineAndReturnsValidationErrors() = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-desktop-quick-chat-test").toFile()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sentChats = mutableListOf<Triple<String, Int, Int>>()
        val session = ViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            // 1. Disconnected session returns Ignored (clearInput = false) without sending chat.
            val offlineResult = dispatchDesktopNearbyChatResult(
                session = session,
                raw = "/123 hello",
                onSendChat = { text, chatType, channel -> sentChats += Triple(text, chatType, channel) },
            )
            assertEquals(SlashCommandDispatchResult.Ignored, offlineResult)
            assertFalse(offlineResult.clearInput)
            assertTrue(sentChats.isEmpty())

            // Even malformed slash input returns Ignored while disconnected.
            val offlineInvalid = dispatchDesktopNearbyChatResult(
                session = session,
                raw = "/tp",
                onSendChat = { text, chatType, channel -> sentChats += Triple(text, chatType, channel) },
            )
            assertEquals(SlashCommandDispatchResult.Ignored, offlineInvalid)
            assertFalse(offlineInvalid.clearInput)

            LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                server.start()
                val grid = Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                val login = LoginClient.login(http, LoginRequest(grid, "Desktop QuickChat", "local", deviceId = "dev-desktop-qc"))
                session.connect(login)

                // 2. Non-zero channel prefix routes to channel 123 rather than channel 0.
                val channelResult = dispatchDesktopNearbyChatResult(
                    session = session,
                    raw = "/123 hello",
                    onSendChat = { text, chatType, channel -> sentChats += Triple(text, chatType, channel) },
                )
                assertEquals(SlashCommandDispatchResult.ChatSent, channelResult)
                assertTrue(channelResult.clearInput)
                assertEquals(Triple("hello", 1, 123), sentChats.last())

                // 3. /me emote routes through slash parser instead of leaking raw channel-0 say.
                val emoteResult = dispatchDesktopNearbyChatResult(
                    session = session,
                    raw = "/me nods",
                    onSendChat = { text, chatType, channel -> sentChats += Triple(text, chatType, channel) },
                )
                assertEquals(SlashCommandDispatchResult.ChatSent, emoteResult)
                assertTrue(emoteResult.clearInput)
                assertEquals(Triple("/me nods", 1, 0), sentChats.last())

                // 4. Invalid slash command while connected returns Error with clearInput = false.
                val invalidResult = dispatchDesktopNearbyChatResult(
                    session = session,
                    raw = "/tp",
                    onSendChat = { text, chatType, channel -> sentChats += Triple(text, chatType, channel) },
                )
                assertTrue("Expected validation Error for /tp, got $invalidResult", invalidResult is SlashCommandDispatchResult.Error)
                assertFalse("Invalid slash command must preserve draft", invalidResult.clearInput)
                assertTrue((invalidResult as SlashCommandDispatchResult.Error).message.contains("/tp"))

                // 5. Local viewer command returns Status with clearInput = true.
                val statusResult = dispatchDesktopNearbyChatResult(
                    session = session,
                    raw = "/dd 128",
                    onSendChat = { text, chatType, channel -> sentChats += Triple(text, chatType, channel) },
                    onSetDrawDistance = { it },
                )
                assertTrue("Expected Status for /dd 128, got $statusResult", statusResult is SlashCommandDispatchResult.Status)
                assertTrue(statusResult.clearInput)
                assertTrue((statusResult as SlashCommandDispatchResult.Status).message.contains("128"))

                session.logout()
            }
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun undoAndRedoShortcutsDispatchInComposeWhenUnblockedAndRespectGuards() {
        val undoRedoChords = listOf(
            Key.Z to DesktopMenuAction.Undo,
            Key.Y to DesktopMenuAction.Redo,
        )

        for ((key, expectedAction) in undoRedoChords) {
            assertEquals(
                expectedAction,
                resolveDesktopShortcutAction(
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = false,
                    hasOpenModal = false,
                ),
            )
            assertNull(
                "Expected $expectedAction suppressed when textInputFocused=true",
                resolveDesktopShortcutAction(
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = true,
                    hasOpenModal = false,
                ),
            )
            assertNull(
                "Expected $expectedAction suppressed when hasOpenModal=true",
                resolveDesktopShortcutAction(
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = false,
                    hasOpenModal = true,
                ),
            )
            assertNull(
                "Expected $expectedAction ignored on KeyUp",
                resolveDesktopShortcutAction(
                    key = key,
                    type = KeyEventType.KeyUp,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = false,
                    hasOpenModal = false,
                ),
            )
        }
    }

    @Test
    fun resolveDesktopDockActiveIdsTracksMapAndRadarAcrossDesktopAndNonDesktopModes() {
        val allClosed = defaultDesktopFloaters().map {
            it.copy(isOpen = false, isMinimized = false, isFocused = false)
        }
        val mapAndRadarOpen = allClosed.map { floater ->
            if (floater.id == "map" || floater.id == "radar") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = floater.id == "map")
            } else {
                floater
            }
        }
        val mapAndRadarMinimized = mapAndRadarOpen.map { floater ->
            if (floater.id == "map" || floater.id == "radar") {
                floater.copy(isMinimized = true, isFocused = false)
            } else {
                floater
            }
        }

        // Desktop mode: open non-minimized floaters activate MAP and RADAR even when destination is WORLD.
        val desktopOpen = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = mapAndRadarOpen,
            destination = NavDestination.WORLD,
        )
        assertTrue(DesktopDockButtonId.MAP in desktopOpen)
        assertTrue(DesktopDockButtonId.RADAR in desktopOpen)

        // Desktop mode: minimized floaters clear MAP and RADAR even if destination matches.
        val desktopMinimized = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = mapAndRadarMinimized,
            destination = NavDestination.MAP,
        )
        assertFalse(DesktopDockButtonId.MAP in desktopMinimized)
        assertFalse(DesktopDockButtonId.RADAR in desktopMinimized)

        // Desktop mode: closed floaters clear MAP and RADAR.
        val desktopClosed = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = allClosed,
            destination = NavDestination.RADAR,
        )
        assertFalse(DesktopDockButtonId.MAP in desktopClosed)
        assertFalse(DesktopDockButtonId.RADAR in desktopClosed)

        // Non-desktop mode: MAP and RADAR follow destination instead of floater visibility.
        val nonDesktopMap = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = false,
            desktopFloaters = allClosed,
            destination = NavDestination.MAP,
        )
        assertTrue(DesktopDockButtonId.MAP in nonDesktopMap)
        assertFalse(DesktopDockButtonId.RADAR in nonDesktopMap)

        val nonDesktopRadar = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = false,
            desktopFloaters = allClosed,
            destination = NavDestination.RADAR,
        )
        assertFalse(DesktopDockButtonId.MAP in nonDesktopRadar)
        assertTrue(DesktopDockButtonId.RADAR in nonDesktopRadar)

        val nonDesktopWorld = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = false,
            desktopFloaters = mapAndRadarOpen,
            destination = NavDestination.WORLD,
        )
        assertFalse(DesktopDockButtonId.MAP in nonDesktopWorld)
        assertFalse(DesktopDockButtonId.RADAR in nonDesktopWorld)
    }

    @Test
    fun f10ResolvesFocusMenuBarInDesktopModeAndRespectsAllGatingGuards() {
        val entry = requireNotNull(
            DesktopShortcutCatalog.ALL.firstOrNull { it.action == DesktopMenuAction.FocusMenuBar },
        )
        assertEquals(DesktopShortcutSheetGroup.DESKTOP_MENU, entry.sheetGroup)
        assertEquals(android.view.KeyEvent.KEYCODE_F10, entry.chord?.keyCode)
        assertTrue(entry.dispatchInCompose)
        assertTrue(entry.reservesChord)

        val clearGating = DesktopShortcutGatingState()
        assertEquals(
            ShellPreviewShortcutOutcome.DispatchDesktopAction(DesktopMenuAction.FocusMenuBar),
            resolveShellPreviewShortcut(
                key = Key.F10,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isPersistentRadarMapVisible = false,
                isDesktopModeEnabled = true,
            ),
        )

        // Suppressed outside desktop mode
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.F10,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isPersistentRadarMapVisible = false,
                isDesktopModeEnabled = false,
            ),
        )

        // Suppressed when text input focused, shell modal open, or world overlay open
        val blockedGatings = listOf(
            DesktopShortcutGatingState(textInputFocused = true),
            DesktopShortcutGatingState(hasOpenShellModal = true),
            DesktopShortcutGatingState(hasOpenWorldOverlay = true),
        )
        blockedGatings.forEach { gating ->
            assertNull(
                resolveShellPreviewShortcut(
                    key = Key.F10,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = false,
                    isShiftPressed = false,
                    isAltPressed = false,
                    gating = gating,
                    isPersistentRadarMapVisible = false,
                    isDesktopModeEnabled = true,
                ),
            )
        }

        // Suppressed on KeyUp or when modifiers are held
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.F10,
                type = KeyEventType.KeyUp,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isPersistentRadarMapVisible = false,
                isDesktopModeEnabled = true,
            ),
        )
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.F10,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isPersistentRadarMapVisible = false,
                isDesktopModeEnabled = true,
            ),
        )

        // Key.Menu is NEVER intercepted in preview phase (reserved for child context/radial handlers)
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.Menu,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isPersistentRadarMapVisible = false,
                isDesktopModeEnabled = true,
            ),
        )

        // dispatchRootPreviewKeyEvent dispatches FocusMenuBar with SELECTION_TICK in desktop mode
        val dispatched = mutableListOf<DesktopMenuAction>()
        val sounds = mutableListOf<UiInteractionSound>()
        val handled = dispatchRootPreviewKeyEvent(
            key = Key.F10,
            type = KeyEventType.KeyDown,
            isCtrlPressed = false,
            isShiftPressed = false,
            isAltPressed = false,
            textInputFocused = false,
            hasOpenModal = false,
            isPersistentRadarMapVisible = false,
            floaters = defaultDesktopFloaters(),
            isDesktopFloatersMode = true,
            isDesktopModeEnabled = true,
            performUiAudio = { sounds += it },
            onCyclePersistentPane = {},
            onDispatchDesktopMenuAction = { dispatched += it },
        )
        assertTrue(handled)
        assertEquals(listOf(DesktopMenuAction.FocusMenuBar), dispatched)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), sounds)
    }

    @Test
    fun bubbleUpMenuKeyActivatesMenuBarOnlyWhenUnmodifiedInDesktopModeAndUngated() {
        val clearGating = DesktopShortcutGatingState()
        assertTrue(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.Menu,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isDesktopModeEnabled = true,
            ),
        )
        assertFalse(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.Menu,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isDesktopModeEnabled = false,
            ),
        )
        assertFalse(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.Menu,
                type = KeyEventType.KeyUp,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isDesktopModeEnabled = true,
            ),
        )
        assertFalse(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.Menu,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isDesktopModeEnabled = true,
            ),
        )
        assertFalse(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.Menu,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = false,
                gating = clearGating,
                isDesktopModeEnabled = true,
            ),
        )
        assertFalse(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.Menu,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = true,
                gating = clearGating,
                isDesktopModeEnabled = true,
            ),
        )
        assertFalse(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.Menu,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = DesktopShortcutGatingState(textInputFocused = true),
                isDesktopModeEnabled = true,
            ),
        )
        assertFalse(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.Menu,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = DesktopShortcutGatingState(hasOpenShellModal = true),
                isDesktopModeEnabled = true,
            ),
        )
        assertFalse(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.Menu,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = DesktopShortcutGatingState(hasOpenWorldOverlay = true),
                isDesktopModeEnabled = true,
            ),
        )
        assertFalse(
            shouldActivateDesktopMenuBarOnBubbleKeyEvent(
                key = Key.F10,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isDesktopModeEnabled = true,
            ),
        )
    }

    @Test
    fun desktopTaskbarChatControllerHandlesSentStatusErrorAndIgnoredValidation() {
        var nextResult: SlashCommandDispatchResult = SlashCommandDispatchResult.ChatSent
        val feedback = mutableListOf<String>()
        var savedDraft = ""
        val controller = DesktopTaskbarChatController(
            initialDraft = "",
            onDraftChanged = { savedDraft = it },
            onDispatch = { nextResult },
            validateError = { raw ->
                validateSlashCommandError(
                    raw = raw,
                    range = LocalChatRange.SAY,
                    commandLineEnabled = true,
                )
            },
            onSurfaceFeedback = { feedback += it },
        )

        controller.updateDraft("hello")
        controller.submit()
        assertEquals("", controller.draft)
        assertEquals("", savedDraft)
        assertEquals("", controller.statusAnnouncement)
        assertEquals("", controller.errorAnnouncement)
        assertTrue(feedback.isEmpty())

        nextResult = SlashCommandDispatchResult.Status("Draw distance set to 128 m")
        controller.updateDraft("/dd 128")
        controller.submit()
        assertEquals("", controller.draft)
        assertEquals("", savedDraft)
        assertEquals("Draw distance set to 128 m", controller.statusAnnouncement)
        assertEquals("", controller.errorAnnouncement)
        assertEquals(listOf("Draw distance set to 128 m"), feedback)

        nextResult = SlashCommandDispatchResult.Error("No nearby resident matching \"nobody\"", clearInput = false)
        controller.updateDraft("/tp2 nobody")
        controller.submit()
        assertEquals("/tp2 nobody", controller.draft)
        assertEquals("/tp2 nobody", savedDraft)
        assertEquals("No nearby resident matching \"nobody\"", controller.errorAnnouncement)

        controller.updateDraft("/flr")
        assertEquals("", controller.errorAnnouncement)

        nextResult = SlashCommandDispatchResult.Error("Restricted by RLVa", clearInput = true)
        controller.submit()
        assertEquals("", controller.draft)
        assertEquals("", savedDraft)
        assertEquals("Restricted by RLVa", controller.errorAnnouncement)

        nextResult = SlashCommandDispatchResult.Ignored
        controller.updateDraft("hello world")
        controller.submit()
        assertEquals("hello world", controller.draft)
        assertEquals("", controller.errorAnnouncement)

        controller.updateDraft("/gth abc")
        controller.submit()
        assertEquals("/gth abc", controller.draft)
        assertEquals("Usage: /gth <altitude>", controller.errorAnnouncement)
        assertEquals("Usage: /gth <altitude>", feedback.last())
    }

    @Test
    fun desktopTaskbarChatControllerSurfacesOfflineFeedbackAndPreservesDraftOnDisconnectRace() {
        var connected = false
        var nextResult: SlashCommandDispatchResult = SlashCommandDispatchResult.Ignored
        val feedback = mutableListOf<String>()
        var savedDraft = ""
        val offlineMessage = "Offline — reconnect to send."
        val controller = DesktopTaskbarChatController(
            initialDraft = "",
            onDraftChanged = { savedDraft = it },
            onDispatch = { nextResult },
            validateError = { raw ->
                validateSlashCommandError(
                    raw = raw,
                    range = LocalChatRange.SAY,
                    commandLineEnabled = true,
                )
            },
            onSurfaceFeedback = { feedback += it },
            isConnected = { connected },
            offlineMessage = offlineMessage,
        )

        controller.updateDraft("Hello while disconnecting")
        controller.submit()
        assertEquals("Hello while disconnecting", controller.draft)
        assertEquals("Hello while disconnecting", savedDraft)
        assertEquals(offlineMessage, controller.errorAnnouncement)
        assertEquals(listOf(offlineMessage), feedback)

        // After reconnecting, the preserved draft submits and clears both input and error announcement.
        connected = true
        nextResult = SlashCommandDispatchResult.ChatSent
        controller.submit()
        assertEquals("", controller.draft)
        assertEquals("", savedDraft)
        assertEquals("", controller.errorAnnouncement)
    }

    @Test
    fun ctrlZAndCtrlYResolveToUndoAndRedoWhenUnblockedAndReturnNullWhenBlocked() {
        val undoEntry = requireNotNull(
            DesktopShortcutCatalog.ALL.firstOrNull { it.action == DesktopMenuAction.Undo },
        )
        val redoEntry = requireNotNull(
            DesktopShortcutCatalog.ALL.firstOrNull { it.action == DesktopMenuAction.Redo },
        )
        assertTrue(undoEntry.dispatchInCompose)
        assertTrue(redoEntry.dispatchInCompose)

        assertEquals(
            DesktopMenuAction.Undo,
            resolveDesktopShortcutAction(
                key = Key.Z,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(
            DesktopMenuAction.Redo,
            resolveDesktopShortcutAction(
                key = Key.Y,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )

        for (key in listOf(Key.Z, Key.Y)) {
            assertNull(
                resolveDesktopShortcutAction(
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = true,
                    hasOpenModal = false,
                ),
            )
            assertNull(
                resolveDesktopShortcutAction(
                    key = key,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = false,
                    hasOpenModal = true,
                ),
            )
            assertNull(
                resolveDesktopShortcutAction(
                    key = key,
                    type = KeyEventType.KeyUp,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = false,
                    hasOpenModal = false,
                ),
            )
        }
    }

    @Test
    fun resolveDesktopDockActiveIdsTracksMapAndRadarAcrossFloaterAndDestinationStates() {
        val closedFloaters = defaultDesktopFloaters().map { floater ->
            floater.copy(isOpen = false, isMinimized = false, isFocused = false)
        }
        val openMapAndRadar = closedFloaters.map { floater ->
            when (floater.id) {
                "map", "radar" -> floater.copy(isOpen = true, isMinimized = false)
                else -> floater
            }
        }
        val mapMinimizedRadarOpen = openMapAndRadar.map { floater ->
            if (floater.id == "map") floater.copy(isMinimized = true) else floater
        }
        val mapOpenRadarMinimized = openMapAndRadar.map { floater ->
            if (floater.id == "radar") floater.copy(isMinimized = true) else floater
        }
        val minimizedMapAndRadar = closedFloaters.map { floater ->
            when (floater.id) {
                "map", "radar" -> floater.copy(isOpen = true, isMinimized = true)
                else -> floater
            }
        }

        val desktopOpen = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = openMapAndRadar,
            destination = NavDestination.WORLD,
        )
        assertTrue(DesktopDockButtonId.MAP in desktopOpen)
        assertTrue(DesktopDockButtonId.RADAR in desktopOpen)

        val desktopMapMinimized = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = mapMinimizedRadarOpen,
            destination = NavDestination.MAP,
        )
        assertFalse(DesktopDockButtonId.MAP in desktopMapMinimized)
        assertTrue(DesktopDockButtonId.RADAR in desktopMapMinimized)

        val desktopRadarMinimized = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = mapOpenRadarMinimized,
            destination = NavDestination.RADAR,
        )
        assertTrue(DesktopDockButtonId.MAP in desktopRadarMinimized)
        assertFalse(DesktopDockButtonId.RADAR in desktopRadarMinimized)

        val desktopMinimized = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = minimizedMapAndRadar,
            destination = NavDestination.MAP,
        )
        assertFalse(DesktopDockButtonId.MAP in desktopMinimized)
        assertFalse(DesktopDockButtonId.RADAR in desktopMinimized)

        val desktopClosed = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = true,
            desktopFloaters = closedFloaters,
            destination = NavDestination.RADAR,
        )
        assertFalse(DesktopDockButtonId.MAP in desktopClosed)
        assertFalse(DesktopDockButtonId.RADAR in desktopClosed)

        val nonDesktopMap = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = false,
            desktopFloaters = closedFloaters,
            destination = NavDestination.MAP,
        )
        assertTrue(DesktopDockButtonId.MAP in nonDesktopMap)
        assertFalse(DesktopDockButtonId.RADAR in nonDesktopMap)

        val nonDesktopRadar = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = false,
            desktopFloaters = closedFloaters,
            destination = NavDestination.RADAR,
        )
        assertFalse(DesktopDockButtonId.MAP in nonDesktopRadar)
        assertTrue(DesktopDockButtonId.RADAR in nonDesktopRadar)

        val nonDesktopWorld = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = false,
            desktopModeEnabled = false,
            desktopFloaters = openMapAndRadar,
            destination = NavDestination.WORLD,
        )
        assertFalse(DesktopDockButtonId.MAP in nonDesktopWorld)
        assertFalse(DesktopDockButtonId.RADAR in nonDesktopWorld)
    }

    @Test
    fun buildDesktopFloatersAndToggleGuardsRespectDismissibilityFlags() {
        val defaultFloaters = buildDesktopFloatersFromLayout()
        val chatEntry = defaultFloaters.first { it.id == "chat" }
        assertFalse("Chat must remain non-closable permanent chrome", chatEntry.canClose)
        assertTrue("Chat must remain minimisable", chatEntry.canMinimise)
        assertTrue("Chat must be dismissible via minimise", chatEntry.canDismiss)

        val inventoryEntry = defaultFloaters.first { it.id == "inventory" }
        assertTrue(inventoryEntry.canClose)
        assertTrue(inventoryEntry.canMinimise)
        assertTrue(inventoryEntry.canDismiss)

        val allClosed = defaultFloaters.map { it.copy(isOpen = false, isMinimized = false) }
        val onlyChatOpen = allClosed.map { if (it.id == "chat") it.copy(isOpen = true) else it }
        val chatAndInventoryOpen = onlyChatOpen.map { if (it.id == "inventory") it.copy(isOpen = true) else it }
        val onlyChatMinimised = allClosed.map { if (it.id == "chat") it.copy(isOpen = true, isMinimized = true) else it }
        val undismissibleChatOpen = onlyChatOpen.map {
            if (it.id == "chat") it.copy(canClose = false, canMinimise = false) else it
        }
        val undismissibleChatWithInventoryOpen = chatAndInventoryOpen.map {
            if (it.id == "chat") it.copy(canClose = false, canMinimise = false) else it
        }

        // Chat (canClose = false, canMinimise = true) hands off focus and emits TOGGLE_OFF when visible.
        assertEquals(
            DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT,
            resolveMenuFocusHandoff(DesktopMenuAction.ToggleFloater("chat"), onlyChatOpen, isDesktopFloatersMode = true),
        )
        assertEquals(
            DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleFloater("chat"),
                chatAndInventoryOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            UiInteractionSound.TOGGLE_OFF,
            resolveDesktopMenuActionSound(
                DesktopMenuAction.ToggleFloater("chat"),
                onlyChatOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            UiInteractionSound.TOGGLE_ON,
            resolveDesktopMenuActionSound(
                DesktopMenuAction.ToggleFloater("chat"),
                onlyChatMinimised,
                isDesktopFloatersMode = true,
            ),
        )

        // Non-closable, non-minimisable panel suppresses focus handoff and TOGGLE_OFF audio.
        assertFalse(undismissibleChatOpen.first { it.id == "chat" }.canDismiss)
        assertEquals(
            DesktopMenuFocusHandoff.NONE,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleFloater("chat"),
                undismissibleChatOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertEquals(
            DesktopMenuFocusHandoff.NONE,
            resolveMenuFocusHandoff(
                DesktopMenuAction.ToggleFloater("chat"),
                undismissibleChatWithInventoryOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertNull(
            resolveDesktopMenuActionSound(
                DesktopMenuAction.ToggleFloater("chat"),
                undismissibleChatOpen,
                isDesktopFloatersMode = true,
            ),
        )
        assertNull(
            resolveDesktopMenuActionSound(
                DesktopMenuAction.ToggleFloater("chat"),
                undismissibleChatOpen,
                isDesktopFloatersMode = false,
            ),
        )
    }

    @Test
    fun resolveDesktopFloaterBadgeCountAndLayoutBuilderMapCommunicationBadgesAndClampNegatives() {
        val badges = mapOf(
            NavDestination.CHAT to 7,
            NavDestination.FRIENDS to 3,
            NavDestination.GROUPS to 12,
        )
        assertEquals(7, resolveDesktopFloaterBadgeCount("chat", badges))
        assertEquals(3, resolveDesktopFloaterBadgeCount("friends", badges))
        assertEquals(12, resolveDesktopFloaterBadgeCount("groups", badges))
        assertEquals(12, resolveDesktopFloaterBadgeCount("notices", badges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("inventory", badges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("map", badges))

        val negativeBadges = mapOf(
            NavDestination.CHAT to -4,
            NavDestination.FRIENDS to 0,
            NavDestination.GROUPS to -1,
        )
        assertEquals(0, resolveDesktopFloaterBadgeCount("chat", negativeBadges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("friends", negativeBadges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("groups", negativeBadges))
        assertEquals(0, resolveDesktopFloaterBadgeCount("notices", negativeBadges))

        val floaters = buildDesktopFloatersFromLayout(
            layoutState = null,
            destinationBadges = badges,
        ).associateBy { it.id }
        assertEquals(7, floaters["chat"]?.unreadCount)
        assertEquals(3, floaters["friends"]?.unreadCount)
        assertEquals(12, floaters["groups"]?.unreadCount)
        assertEquals(12, floaters["notices"]?.unreadCount)
        assertEquals(0, floaters["inventory"]?.unreadCount)
        assertEquals(0, floaters["radar"]?.unreadCount)
    }

    @Test
    fun defaultDesktopDockButtonsDisableMovementAndHomeOfflineWhileKeepingLocalToolsEnabled() {
        val onlineButtons = defaultDesktopDockButtons(isConnected = true).associateBy { it.id }
        assertTrue(onlineButtons.values.all { it.enabled })

        val offlineButtons = defaultDesktopDockButtons(isConnected = false).associateBy { it.id }
        assertEquals(false, offlineButtons[DesktopDockButtonId.HOME]?.enabled)
        assertEquals(false, offlineButtons[DesktopDockButtonId.FLY]?.enabled)
        assertEquals(false, offlineButtons[DesktopDockButtonId.SIT]?.enabled)

        assertEquals(true, offlineButtons[DesktopDockButtonId.SNAP]?.enabled)
        assertEquals(true, offlineButtons[DesktopDockButtonId.MINI]?.enabled)
        assertEquals(true, offlineButtons[DesktopDockButtonId.INV]?.enabled)
        assertEquals(true, offlineButtons[DesktopDockButtonId.AO]?.enabled)
        assertEquals(true, offlineButtons[DesktopDockButtonId.SUN]?.enabled)
    }

    @Test
    fun worldMenuItemsAndNavigationReducerSkipDisabledActionsWhenDisconnected() {
        val floaters = defaultDesktopFloaters()
        val onlineWorld = buildDesktopMenuItems(
            menuId = DesktopMenuId.WORLD,
            floaters = floaters,
            isConnected = true,
        ).associateBy { it.id }
        assertEquals(true, onlineWorld["world_teleport_home"]?.enabled)
        assertEquals(true, onlineWorld["world_fly"]?.enabled)
        assertEquals(true, onlineWorld["world_sit"]?.enabled)

        val offlineWorldItems = buildDesktopMenuItems(
            menuId = DesktopMenuId.WORLD,
            floaters = floaters,
            isConnected = false,
        )
        val offlineWorld = offlineWorldItems.associateBy { it.id }
        assertEquals(false, offlineWorld["world_teleport_home"]?.enabled)
        assertEquals(false, offlineWorld["world_fly"]?.enabled)
        assertEquals(false, offlineWorld["world_sit"]?.enabled)
        assertEquals(true, offlineWorld["world_map"]?.enabled)
        assertEquals(true, offlineWorld["world_minimap"]?.enabled)
        assertEquals(true, offlineWorld["world_places"]?.enabled)
        assertEquals(true, offlineWorld["world_environment"]?.enabled)
        assertEquals(true, offlineWorld["world_parcel"]?.enabled)

        // Opening World menu offline skips disabled Teleport Home and focuses Map.
        var nav = DesktopMenuNavigationReducer.openMenu(
            menuIndex = DesktopMenuId.WORLD.ordinal,
            floaters = floaters,
            isConnected = false,
        )
        assertEquals(DesktopMenuId.WORLD, nav.openMenu)
        assertEquals("world_map", offlineWorldItems[nav.activeItemIndex].id)

        // Navigating down from Places skips separator + disabled Fly/Sit + separator and lands on Environment.
        nav = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters, isConnected = false).state
        assertEquals("world_minimap", offlineWorldItems[nav.activeItemIndex].id)
        nav = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters, isConnected = false).state
        assertEquals("world_places", offlineWorldItems[nav.activeItemIndex].id)
        nav = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionDown, floaters, isConnected = false).state
        assertEquals("world_environment", offlineWorldItems[nav.activeItemIndex].id)

        // Navigating back up skips disabled Sit/Fly and returns to Places.
        nav = DesktopMenuNavigationReducer.onKeyDown(nav, Key.DirectionUp, floaters, isConnected = false).state
        assertEquals("world_places", offlineWorldItems[nav.activeItemIndex].id)

        // MoveHome skips disabled Teleport Home and focuses Map.
        nav = DesktopMenuNavigationReducer.onKeyDown(nav, Key.MoveHome, floaters, isConnected = false).state
        assertEquals("world_map", offlineWorldItems[nav.activeItemIndex].id)
    }

    @Test
    fun resolveDesktopTaskbarLeadingControlReserve_accountsForLcarsCapAndPreventsOverflow() {
        val lcarsCapWidth = 24.dp
        val reserve = resolveDesktopTaskbarLeadingControlReserve(
            hasCustomLeadingContent = false,
            isFrutigerAero = false,
            isWin95Classic = false,
            fontScale = 1.5f,
            itemSpacing = 8.dp,
            lcarsLeadingCapWidth = lcarsCapWidth,
        )
        assertEquals(32.dp, reserve)

        // Custom leading content takes precedence over LCARS cap
        assertEquals(
            56.dp,
            resolveDesktopTaskbarLeadingControlReserve(
                hasCustomLeadingContent = true,
                isFrutigerAero = false,
                isWin95Classic = false,
                fontScale = 1.0f,
                itemSpacing = 8.dp,
                lcarsLeadingCapWidth = lcarsCapWidth,
            ),
        )

        // Compact desktop width (840.dp) at 2.0x font scale still preserves floor widths for chat & dock
        val compactCaps = resolveDesktopTaskbarWidthCaps(
            taskbarWidth = 840.dp,
            fontScale = 2.0f,
            leadingControlReserve = reserve,
        )
        assertTrue(compactCaps.chatMinWidth >= 140.dp)
        assertTrue(compactCaps.chatMaxWidth >= 140.dp)
        assertTrue(compactCaps.dockMaxWidth >= 160.dp)

        // Standard 1024.dp desktop width at 1.0x retains full chat and dock budgets
        val standardCaps = resolveDesktopTaskbarWidthCaps(
            taskbarWidth = 1024.dp,
            fontScale = 1.0f,
            leadingControlReserve = reserve,
        )
        assertEquals(260.dp, standardCaps.chatMinWidth)
        assertTrue(standardCaps.dockMaxWidth >= 160.dp)
    }

    @Test
    fun resolveLcarsDesktopSweepColors_meetsWcagChromeContrastAcrossPalettesAndHighContrast() {
        for (paletteKey in listOf("lcars_tng", "lcars", "lcars_blue", "lcars_picard", "classic_light")) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)
                for (band in DesktopAccentBand.entries) {
                    val sweepColors = resolveLcarsDesktopSweepColors(
                        colorScheme = cs,
                        surfaceBackground = cs.background,
                        accentBand = band,
                        highContrast = highContrast,
                    )
                    assertTrue(
                        "$paletteKey/$band hc=$highContrast cap contrast",
                        ColorContrast.contrastRatio(sweepColors.capColor, cs.background) >= chromeFloor,
                    )
                    assertTrue(
                        "$paletteKey/$band hc=$highContrast primary sweep contrast",
                        ColorContrast.contrastRatio(sweepColors.primarySweepColor, cs.background) >= chromeFloor,
                    )
                    assertTrue(
                        "$paletteKey/$band hc=$highContrast secondary sweep contrast",
                        ColorContrast.contrastRatio(sweepColors.secondarySweepColor, cs.background) >= chromeFloor,
                    )
                    assertTrue(
                        "$paletteKey/$band hc=$highContrast tertiary sweep contrast",
                        ColorContrast.contrastRatio(sweepColors.tertiarySweepColor, cs.background) >= chromeFloor,
                    )
                }
            }
        }
    }

    @Test
    fun shouldShowDesktopMenuUnreadTrigger_excludesStartButtonPacksAndNonPositiveCounts() {
        val startButtonPacks = setOf(NavChrome.WIN95_CLASSIC, NavChrome.FRUTIGER_AERO)
        val enabledPacks = NavChrome.entries.filter {
            shouldShowDesktopMenuUnreadTrigger(navChrome = it, moreBadgeCount = 3)
        }
        assertEquals(NavChrome.entries.size - startButtonPacks.size, enabledPacks.size)
        for (pack in startButtonPacks) {
            assertFalse("$pack must not duplicate start button badge", shouldShowDesktopMenuUnreadTrigger(pack, 3))
        }
        for (pack in NavChrome.entries) {
            assertFalse("$pack must hide trigger at 0", shouldShowDesktopMenuUnreadTrigger(pack, 0))
            assertFalse("$pack must hide trigger at negative count", shouldShowDesktopMenuUnreadTrigger(pack, -1))
        }
    }

    @Test
    fun resolveDesktopMenuTelemetryLayout_preservesUnreadTriggerByCompactingTelemetryFirst() {
        val wide = resolveDesktopMenuTelemetryLayout(
            menuBarWidth = 1024.dp,
            fontScale = 1.0f,
            hasUnreadTrigger = true,
        )
        assertTrue(wide.showUnreadTrigger)
        assertTrue("Region should narrow when unread trigger reserves width", wide.regionMaxWidth < 180.dp)
        assertFalse("Stargate readout should collapse first when unread trigger is present", wide.stargate.showReadout)

        val compact = resolveDesktopMenuTelemetryLayout(
            menuBarWidth = 640.dp,
            fontScale = 1.0f,
            hasUnreadTrigger = true,
        )
        assertTrue(compact.showUnreadTrigger)
        assertFalse("FPS should collapse at 640dp when unread trigger is active", compact.showFps)
        assertFalse("Clock should collapse at 640dp when unread trigger is active", compact.showClock)

        val narrow = resolveDesktopMenuTelemetryLayout(
            menuBarWidth = 600.dp,
            fontScale = 1.0f,
            hasUnreadTrigger = true,
        )
        assertTrue(narrow.showUnreadTrigger)
        assertFalse("Region should collapse at 600dp when unread trigger is active", narrow.showRegion)
        assertFalse(narrow.showFps)
        assertFalse(narrow.showClock)
        assertFalse(narrow.stargate.showChevronStrip)

        val largeType = resolveDesktopMenuTelemetryLayout(
            menuBarWidth = 1024.dp,
            fontScale = 1.5f,
            hasUnreadTrigger = true,
        )
        assertTrue(largeType.showUnreadTrigger)
        assertFalse("FPS should collapse at 1024dp 1.5x when unread trigger is active", largeType.showFps)
        assertFalse("Clock should collapse at 1024dp 1.5x when unread trigger is active", largeType.showClock)
    }

    @Test
    fun metaKeyShortcutsResolveCmdKAndCmdShiftKAndRespectGuardsAndRejectCombinedModifiers() {
        val clearGating = DesktopShortcutGatingState(
            textInputFocused = false,
            hasOpenShellModal = false,
            hasOpenWorldOverlay = false,
        )

        // Cmd+K resolves to OpenCommandPalette across direct, preview, root dispatch, and fallback paths
        assertEquals(
            DesktopMenuAction.OpenCommandPalette,
            resolveDesktopShortcutAction(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                isMetaPressed = true,
            ),
        )
        assertEquals(
            ShellPreviewShortcutOutcome.DispatchDesktopAction(DesktopMenuAction.OpenCommandPalette),
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                gating = clearGating,
                isPersistentRadarMapVisible = false,
                isMetaPressed = true,
            ),
        )

        val dispatchedActions = mutableListOf<DesktopMenuAction>()
        val sounds = mutableListOf<UiInteractionSound>()
        var paneCycles = 0
        assertTrue(
            dispatchRootPreviewKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                isMetaPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = false,
                floaters = defaultDesktopFloaters(),
                isDesktopFloatersMode = false,
                performUiAudio = { sounds += it },
                onCyclePersistentPane = { paneCycles++ },
                onDispatchDesktopMenuAction = { dispatchedActions += it },
            ),
        )
        assertEquals(listOf(DesktopMenuAction.OpenCommandPalette), dispatchedActions)
        assertEquals(0, paneCycles)

        // Cmd+Shift+K cycles persistent side pane when visible and is ignored when hidden
        assertEquals(
            ShellPreviewShortcutOutcome.CyclePersistentSidePane,
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = false,
                gating = clearGating,
                isPersistentRadarMapVisible = true,
                isMetaPressed = true,
            ),
        )
        assertNull(
            resolveShellPreviewShortcut(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = false,
                gating = clearGating,
                isPersistentRadarMapVisible = false,
                isMetaPressed = true,
            ),
        )
        assertTrue(
            dispatchRootPreviewKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = false,
                isMetaPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                floaters = defaultDesktopFloaters(),
                isDesktopFloatersMode = false,
                performUiAudio = { sounds += it },
                onCyclePersistentPane = { paneCycles++ },
                onDispatchDesktopMenuAction = { dispatchedActions += it },
            ),
        )
        assertEquals(1, paneCycles)
        assertTrue(UiInteractionSound.TAB_SWITCH in sounds)

        // Fallback dropdown resolver dispatches Cmd+K and respects live modal, world overlay, and text input gates
        var textFocused = false
        var shellModalOpen = false
        var worldOverlayOpen = false
        val fallbackChrome = DesktopChromeState(
            enabled = true,
            onPreviewShortcutKeyEvent = null,
            isTextInputFocused = { textFocused },
            hasOpenModal = { shellModalOpen },
            hasOpenWorldOverlay = { worldOverlayOpen },
        )
        assertEquals(
            DesktopMenuAction.OpenCommandPalette,
            resolveDesktopChromeFallbackShortcutAction(
                desktopChrome = fallbackChrome,
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                isMetaPressed = true,
            ),
        )
        for ((text, modal, overlay) in listOf(
            Triple(true, false, false),
            Triple(false, true, false),
            Triple(false, false, true),
        )) {
            textFocused = text
            shellModalOpen = modal
            worldOverlayOpen = overlay
            assertNull(
                resolveDesktopChromeFallbackShortcutAction(
                    desktopChrome = fallbackChrome,
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = false,
                    isShiftPressed = false,
                    isAltPressed = false,
                    isMetaPressed = true,
                ),
            )
            val blockedGating = DesktopShortcutGatingState(
                textInputFocused = text,
                hasOpenShellModal = modal,
                hasOpenWorldOverlay = overlay,
            )
            assertNull(
                resolveShellPreviewShortcut(
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = false,
                    isShiftPressed = false,
                    isAltPressed = false,
                    gating = blockedGating,
                    isPersistentRadarMapVisible = true,
                    isMetaPressed = true,
                ),
            )
            assertNull(
                resolveShellPreviewShortcut(
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = false,
                    isShiftPressed = true,
                    isAltPressed = false,
                    gating = blockedGating,
                    isPersistentRadarMapVisible = true,
                    isMetaPressed = true,
                ),
            )
        }

        // Combined modifiers (Ctrl+Meta, Meta+Alt) must be rejected
        for ((ctrl, shift, alt) in listOf(
            Triple(true, false, false),
            Triple(true, true, false),
            Triple(false, false, true),
            Triple(false, true, true),
        )) {
            assertNull(
                "Expected rejected combined modifier ctrl=$ctrl shift=$shift alt=$alt meta=true",
                resolveShellPreviewShortcut(
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = ctrl,
                    isShiftPressed = shift,
                    isAltPressed = alt,
                    gating = clearGating,
                    isPersistentRadarMapVisible = true,
                    isMetaPressed = true,
                ),
            )
        }

        // Meta+Escape must not dismiss top overlays
        var overlayDismissed = false
        assertFalse(
            dispatchRootBubbleKeyEvent(
                key = Key.Escape,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                isMetaPressed = true,
                textInputFocused = false,
                hasOpenShellModal = false,
                hasOpenWorldOverlay = false,
                isDesktopModeEnabled = true,
                performUiAudio = {},
                onActivateMenuBar = {},
                hasActiveTopOverlay = true,
                onDismissTopOverlay = {
                    overlayDismissed = true
                    true
                },
            ),
        )
        assertFalse(overlayDismissed)

        // System Meta+/ and non-aliased Meta chords remain untouched
        for (unmappedKey in listOf(Key.Slash, Key.I, Key.Q)) {
            assertNull(
                resolveShellPreviewShortcut(
                    key = unmappedKey,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = false,
                    isShiftPressed = false,
                    isAltPressed = false,
                    gating = clearGating,
                    isPersistentRadarMapVisible = true,
                    isMetaPressed = true,
                ),
            )
        }
    }

    @Test
    fun avatarMenuItemsExposeAppearanceAndConnectionGatedRecoveryCommands() {
        val floaters = defaultDesktopFloaters()
        val connectedItems = buildDesktopMenuItems(DesktopMenuId.AVATAR, floaters, isConnected = true)
        assertEquals(
            listOf("avatar_appearance", "avatar_force_rebake", "avatar_reset_skeleton"),
            connectedItems.map { it.id },
        )
        assertEquals(DesktopMenuAction.OpenOutfits, connectedItems[0].action)
        assertTrue(connectedItems[0].enabled)

        val rebakeItem = connectedItems[1]
        assertEquals(DesktopMenuAction.ForceAppearanceRebake, rebakeItem.action)
        assertEquals(R.string.shell_desktop_menu_item_avatar_force_rebake, rebakeItem.labelRes)
        assertEquals("Ctrl+Alt+R", rebakeItem.shortcutLabel)
        assertTrue(rebakeItem.enabled)

        val resetSkeletonItem = connectedItems[2]
        assertEquals(DesktopMenuAction.ResetSkeleton, resetSkeletonItem.action)
        assertEquals(R.string.shell_desktop_menu_item_avatar_reset_skeleton, resetSkeletonItem.labelRes)
        assertNull(resetSkeletonItem.shortcutLabel)
        assertTrue(resetSkeletonItem.enabled)

        val disconnectedItems = buildDesktopMenuItems(DesktopMenuId.AVATAR, floaters, isConnected = false)
        assertTrue("Appearance stays enabled when disconnected", disconnectedItems[0].enabled)
        assertFalse("Force Rebake must be disabled when disconnected", disconnectedItems[1].enabled)
        assertFalse("Reset Skeleton must be disabled when disconnected", disconnectedItems[2].enabled)
    }

    @Test
    fun ctrlAltRRebakeShortcutRegistersInCatalogDispatchesInComposeAndAvoidsConflicts() {
        val rebakeEntry = DesktopShortcutCatalog.ALL.firstOrNull {
            it.action == DesktopMenuAction.ForceAppearanceRebake
        }
        assertNotNull("DesktopShortcutCatalog must register ForceAppearanceRebake", rebakeEntry)
        val entry = rebakeEntry!!
        assertEquals(
            app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_R, ctrl = true, alt = true),
            entry.chord,
        )
        assertEquals("Ctrl+Alt+R", entry.displayLabel)
        assertTrue(entry.reservesChord)
        assertTrue(entry.dispatchInCompose)
        assertEquals(DesktopShortcutSheetGroup.DESKTOP_MENU, entry.sheetGroup)
        assertEquals(R.string.shell_desktop_menu_item_avatar_force_rebake, entry.labelRes)
        assertEquals(R.string.shell_desktop_menu_item_avatar_force_rebake, entry.sheetLabelRes)

        assertEquals(
            DesktopMenuAction.ForceAppearanceRebake,
            resolveDesktopShortcutAction(
                key = Key.R,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertNull(
            "Ctrl+Alt+R must not intercept while text input is focused",
            resolveDesktopShortcutAction(
                key = Key.R,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = true,
                textInputFocused = true,
                hasOpenModal = false,
            ),
        )
        assertNull(
            "Ctrl+Alt+R must not intercept while modal/overlay is open",
            resolveDesktopShortcutAction(
                key = Key.R,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = false,
                isAltPressed = true,
                textInputFocused = false,
                hasOpenModal = true,
            ),
        )
        // Conflict-free with Ctrl+R (WorldAction.TOGGLE_RUN) and Ctrl+Shift+R (Radar)
        assertNull(
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.TOGGLE_RUN,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_R, ctrl = true),
            ),
        )
        assertEquals(
            DesktopMenuAction.ToggleFloater("radar"),
            resolveDesktopShortcutAction(
                key = Key.R,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
            ),
        )
        assertEquals(
            R.string.shell_desktop_menu_item_avatar_force_rebake,
            DesktopShortcutCatalog.findConflict(
                app.linkpoint.viewer.input.WorldAction.TOGGLE_RUN,
                app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_R, ctrl = true, alt = true),
            )?.labelRes,
        )
    }

    @Test
    fun avatarRecoveryActionsReleaseFocusToViewportAndTraverseAllSevenMenus() {
        val floaters = defaultDesktopFloaters()
        assertEquals(
            DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT,
            resolveMenuFocusHandoff(DesktopMenuAction.ForceAppearanceRebake, floaters, isDesktopFloatersMode = true),
        )
        assertEquals(
            DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT,
            resolveMenuFocusHandoff(DesktopMenuAction.ResetSkeleton, floaters, isDesktopFloatersMode = true),
        )
        assertEquals(
            DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT,
            resolveMenuFocusHandoff(DesktopMenuAction.ForceAppearanceRebake, floaters, isDesktopFloatersMode = false),
        )
        assertEquals(
            DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT,
            resolveMenuFocusHandoff(DesktopMenuAction.ResetSkeleton, floaters, isDesktopFloatersMode = false),
        )

        var nav = DesktopMenuNavigationReducer.openMenu(DesktopMenuId.WORLD.ordinal, floaters)
        assertEquals(DesktopMenuId.WORLD, nav.openMenu)
        val rightToAvatar = DesktopMenuNavigationReducer.onKeyDown(
            state = nav,
            key = Key.DirectionRight,
            floaters = floaters,
        )
        assertTrue(rightToAvatar.consumed)
        assertEquals(DesktopMenuId.AVATAR, rightToAvatar.state.openMenu)
        assertEquals(DesktopMenuId.AVATAR.ordinal, rightToAvatar.state.focusedMenuIndex)

        val rightToBuild = DesktopMenuNavigationReducer.onKeyDown(
            state = rightToAvatar.state,
            key = Key.DirectionRight,
            floaters = floaters,
        )
        assertTrue(rightToBuild.consumed)
        assertEquals(DesktopMenuId.BUILD, rightToBuild.state.openMenu)
        assertEquals(DesktopMenuId.BUILD.ordinal, rightToBuild.state.focusedMenuIndex)
    }
}
