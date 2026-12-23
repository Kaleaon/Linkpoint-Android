package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.viewer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopChromeModelTest {

    @Test
    fun menuGroupsMatchSixCanonicalFmenuEntriesAndTwentyViewFloaters() {
        assertEquals(
            listOf(
                R.string.shell_desktop_menu_file,
                R.string.shell_desktop_menu_edit,
                R.string.shell_desktop_menu_view,
                R.string.tab_world,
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

        // Enter invokes action, closes menu, and requests focus restoration to menu index 1
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.Enter, floaters)
        assertEquals(DesktopMenuAction.Undo, res.invokedAction)
        assertNull(res.state.openMenu)
        assertEquals(1, res.state.restoreFocusToMenuIndex)

        // Escape closes menu and restores focus to triggering header
        nav = DesktopMenuNavigationReducer.openMenu(2, floaters)
        assertEquals(DesktopMenuId.VIEW, nav.openMenu)
        res = DesktopMenuNavigationReducer.onKeyDown(nav, Key.Escape, floaters)
        assertNull(res.state.openMenu)
        assertEquals(2, res.state.restoreFocusToMenuIndex)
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
        assertEquals(
            DesktopMenuAction.ToggleSit,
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
            R.string.shell_desktop_menu_item_sit_toggle,
            DesktopShortcutCatalog.findConflict(app.linkpoint.viewer.input.WorldAction.SIT_ON_GROUND, sitStandChord)?.labelRes,
        )
        assertEquals(
            R.string.shell_desktop_menu_item_take_snapshot,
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
    }
}
