package app.linkpoint.viewer.ui

import android.content.Context
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.annotation.StringRes
import androidx.compose.ui.input.key.Key
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.uistate.R as UiStateR

/**
 * Categorized groups for Android's system Keyboard Shortcuts sheet (`Meta + /`).
 */
enum class DesktopShortcutSheetGroup(@param:StringRes val labelRes: Int) {
    DESKTOP_MENU(UiStateR.string.shell_desktop_shortcut_group_desktop_menu),
    BUILD_MODE(UiStateR.string.shell_desktop_shortcut_group_build_mode),
    FLOATERS_AND_WINDOWS(UiStateR.string.shell_desktop_shortcut_group_floaters_windows),
}

/**
 * Single canonical keyboard shortcut entry shared across:
 * - [buildDesktopMenuItems] dropdown shortcut labels
 * - [buildDesktopFloatersFromLayout] floater shortcut labels
 * - [resolveDesktopShortcutAction] Compose `onPreviewKeyEvent` dispatch
 * - `MainActivity.buildDesktopKeyboardShortcutGroups` Android shortcut sheet
 * - `ControlsSettingsScreen` reserved desktop shortcut conflict detection
 * - `WorldInput.DEFAULT_SL_KEYS` (via [pairedWorldAction] for shared semantic commands)
 */
data class DesktopShortcutEntry(
    val action: DesktopMenuAction?,
    @param:StringRes val labelRes: Int,
    val chord: KeyChord? = null,
    val explicitDisplayLabel: String? = null,
    val floaterId: String? = null,
    val sheetGroup: DesktopShortcutSheetGroup? = null,
    @param:StringRes val sheetLabelRes: Int = labelRes,
    val pairedWorldAction: WorldAction? = null,
    val dispatchInCompose: Boolean = chord != null && action != null && pairedWorldAction == null,
    val reservesChord: Boolean = chord != null,
) {
    init {
        require(!(dispatchInCompose && pairedWorldAction != null)) {
            "World-paired shortcuts must dispatch via WorldInputController, not Compose root key handling."
        }
    }

    val displayLabel: String?
        get() = explicitDisplayLabel ?: chord?.displayLabel()
}

/**
 * Single source of truth for all Linkpoint desktop menu, floater, build-mode, and shell shortcuts.
 */
object DesktopShortcutCatalog {
    /** Canonical Second Life Sit / Stand chord shared by `WorldAction.SIT_OR_STAND` and `DesktopMenuAction.ToggleSit`. */
    val SIT_OR_STAND_CHORD: KeyChord = KeyChord(KeyEvent.KEYCODE_S, shift = true, alt = true)

    val ALL: List<DesktopShortcutEntry> = listOf(
        // Desktop Menu shortcuts
        DesktopShortcutEntry(
            action = DesktopMenuAction.FocusMenuBar,
            labelRes = UiStateR.string.shell_desktop_shortcut_focus_menu_bar,
            chord = KeyChord(KeyEvent.KEYCODE_F10),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_focus_menu_bar,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.TakeSnapshot,
            labelRes = UiStateR.string.shell_desktop_menu_item_file_snapshot,
            chord = KeyChord(KeyEvent.KEYCODE_S, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_take_snapshot,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenCommandPalette,
            labelRes = UiStateR.string.shell_desktop_shortcut_command_palette,
            chord = KeyChord(KeyEvent.KEYCODE_K, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_command_palette,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenPreferences,
            labelRes = UiStateR.string.shell_desktop_shortcut_preferences,
            chord = KeyChord(KeyEvent.KEYCODE_P, ctrl = true),
            floaterId = "settings",
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_preferences,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenAppearance,
            labelRes = UiStateR.string.shell_desktop_theme_studio,
            chord = KeyChord(KeyEvent.KEYCODE_T, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_theme_studio,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.UploadAsset,
            labelRes = UiStateR.string.shell_desktop_shortcut_upload_asset,
            chord = KeyChord(KeyEvent.KEYCODE_U, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_upload_asset,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.TeleportHome,
            labelRes = UiStateR.string.shell_desktop_menu_item_world_teleport_home,
            chord = KeyChord(KeyEvent.KEYCODE_H, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_teleport_home,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleWorldMap,
            labelRes = UiStateR.string.shell_desktop_menu_item_world_map,
            chord = KeyChord(KeyEvent.KEYCODE_M, ctrl = true),
            floaterId = "map",
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_world_map,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleMiniMap,
            labelRes = UiStateR.string.shell_desktop_menu_item_world_minimap,
            chord = KeyChord(KeyEvent.KEYCODE_M, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_mini_map,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenPlaces,
            labelRes = UiStateR.string.shell_desktop_menu_item_world_places,
            chord = KeyChord(KeyEvent.KEYCODE_L, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_places_landmarks,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleSit,
            labelRes = UiStateR.string.shell_desktop_menu_item_world_sit,
            chord = SIT_OR_STAND_CHORD,
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_sit_stand,
            pairedWorldAction = WorldAction.SIT_OR_STAND,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFly,
            labelRes = UiStateR.string.shell_desktop_menu_item_world_fly,
            chord = KeyChord(KeyEvent.KEYCODE_MOVE_HOME),
            pairedWorldAction = WorldAction.TOGGLE_FLY,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenParcel,
            labelRes = UiStateR.string.shell_desktop_menu_item_world_parcel,
            chord = KeyChord(KeyEvent.KEYCODE_P, ctrl = true, alt = true),
            floaterId = "parcel",
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleShowFriendsOnly,
            labelRes = UiStateR.string.avatar_render_settings_show_friends_only_title,
            chord = KeyChord(KeyEvent.KEYCODE_F, shift = true, ctrl = true, alt = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_show_friends_only,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.Logout,
            labelRes = UiStateR.string.shell_desktop_menu_item_file_logout,
            chord = KeyChord(KeyEvent.KEYCODE_Q, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.Undo,
            labelRes = UiStateR.string.shell_desktop_menu_item_edit_undo,
            chord = KeyChord(KeyEvent.KEYCODE_Z, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.Redo,
            labelRes = UiStateR.string.shell_redo_action,
            chord = KeyChord(KeyEvent.KEYCODE_Y, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenGestures,
            labelRes = UiStateR.string.shell_desktop_menu_item_edit_gestures,
            chord = KeyChord(KeyEvent.KEYCODE_G, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ShowKeyboardShortcuts,
            labelRes = UiStateR.string.shell_desktop_menu_item_help_shortcuts,
            explicitDisplayLabel = "Meta+/",
            dispatchInCompose = false,
            reservesChord = false,
        ),

        // Build Mode shortcuts
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleBuildTools,
            labelRes = UiStateR.string.shell_desktop_menu_item_build_tools,
            chord = KeyChord(KeyEvent.KEYCODE_B, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_toggle_build_tools,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeFocus,
            labelRes = UiStateR.string.shell_desktop_menu_item_build_focus,
            chord = KeyChord(KeyEvent.KEYCODE_1, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_build_focus,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeMove,
            labelRes = UiStateR.string.shell_desktop_menu_item_build_move,
            chord = KeyChord(KeyEvent.KEYCODE_2, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_build_move,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeRotate,
            labelRes = UiStateR.string.shell_desktop_menu_item_build_rotate,
            chord = KeyChord(KeyEvent.KEYCODE_3, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_build_rotate,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeStretch,
            labelRes = UiStateR.string.shell_desktop_menu_item_build_stretch,
            chord = KeyChord(KeyEvent.KEYCODE_4, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_build_stretch,
        ),

        // Floaters & Windows shortcuts
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("chat"),
            labelRes = UiStateR.string.shell_desktop_shortcut_nearby_chat,
            chord = KeyChord(KeyEvent.KEYCODE_H, ctrl = true),
            floaterId = "chat",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_nearby_chat,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("inventory"),
            labelRes = UiStateR.string.tab_inventory,
            chord = KeyChord(KeyEvent.KEYCODE_I, ctrl = true),
            floaterId = "inventory",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_inventory,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("search"),
            labelRes = UiStateR.string.shell_split_cockpit_pane_search,
            chord = KeyChord(KeyEvent.KEYCODE_F, ctrl = true),
            floaterId = "search",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_search,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenOutfits,
            labelRes = UiStateR.string.shell_desktop_menu_item_edit_outfits,
            chord = KeyChord(KeyEvent.KEYCODE_O, ctrl = true),
            floaterId = "outfits",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_outfits_appearance,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("friends"),
            labelRes = UiStateR.string.tab_friends,
            chord = KeyChord(KeyEvent.KEYCODE_F, shift = true, ctrl = true),
            floaterId = "friends",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_friends,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("groups"),
            labelRes = UiStateR.string.more_groups_label,
            chord = KeyChord(KeyEvent.KEYCODE_G, shift = true, ctrl = true),
            floaterId = "groups",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_groups,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("radar"),
            labelRes = UiStateR.string.tab_radar,
            chord = KeyChord(KeyEvent.KEYCODE_R, shift = true, ctrl = true),
            floaterId = "radar",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_radar,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("objects"),
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS),
            chord = KeyChord(KeyEvent.KEYCODE_O, shift = true, ctrl = true),
            floaterId = "objects",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_objects,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("teleport"),
            labelRes = UiStateR.string.more_teleport_label,
            chord = KeyChord(KeyEvent.KEYCODE_T, ctrl = true),
            floaterId = "teleport",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_teleport,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenMyProfile,
            labelRes = UiStateR.string.shell_desktop_menu_item_edit_profile,
            chord = KeyChord(KeyEvent.KEYCODE_P, shift = true, ctrl = true),
            floaterId = "profile",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_my_profile,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenDiagnostics,
            labelRes = UiStateR.string.shell_desktop_menu_item_help_diagnostics,
            chord = KeyChord(KeyEvent.KEYCODE_1, shift = true, ctrl = true),
            floaterId = "diagnostics",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_diagnostics_stats,
        ),
        DesktopShortcutEntry(
            action = null,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_CYCLE_PERSISTENT_SIDE_PANE),
            chord = KeyChord(KeyEvent.KEYCODE_K, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_CYCLE_PERSISTENT_SIDE_PANE),
            dispatchInCompose = false,
            reservesChord = true,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.CycleWindowOrPaneForward,
            labelRes = UiStateR.string.shell_desktop_shortcut_cycle_side_pane,
            chord = KeyChord(KeyEvent.KEYCODE_TAB, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_cycle_side_pane,
            dispatchInCompose = true,
            reservesChord = true,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.CycleWindowOrPaneBackward,
            labelRes = UiStateR.string.shell_desktop_shortcut_cycle_windows_panes_reverse,
            chord = KeyChord(KeyEvent.KEYCODE_TAB, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = UiStateR.string.shell_desktop_shortcut_cycle_windows_panes_reverse,
            dispatchInCompose = true,
            reservesChord = true,
        ),
    )

    private val byAction: Map<DesktopMenuAction, DesktopShortcutEntry> =
        ALL.mapNotNull { entry -> entry.action?.let { it to entry } }.toMap()

    private val byFloaterId: Map<String, DesktopShortcutEntry> =
        ALL.mapNotNull { entry -> entry.floaterId?.let { it to entry } }.toMap()

    private val reservedByChord: Map<KeyChord, DesktopShortcutEntry> =
        ALL.mapNotNull { entry ->
            val chord = entry.chord
            if (entry.reservesChord && chord != null) chord to entry else null
        }.toMap()

    private val composeDispatchByChord: Map<ComposeShortcutKey, DesktopMenuAction> =
        ALL.mapNotNull { entry ->
            val chord = entry.chord
            val action = entry.action
            if (entry.dispatchInCompose && entry.pairedWorldAction == null && chord != null && action != null) {
                ComposeShortcutKey(
                    key = Key(chord.keyCode),
                    ctrl = chord.ctrl,
                    shift = chord.shift,
                    alt = chord.alt,
                ) to action
            } else {
                null
            }
        }.toMap()

    fun shortcutLabelFor(action: DesktopMenuAction): String? = byAction[action]?.displayLabel

    fun floaterShortcutLabel(floaterId: String): String? = byFloaterId[floaterId]?.displayLabel

    fun resolveComposeAction(
        key: Key,
        isCtrlPressed: Boolean,
        isShiftPressed: Boolean,
        isAltPressed: Boolean,
    ): DesktopMenuAction? = composeDispatchByChord[
        ComposeShortcutKey(
            key = key,
            ctrl = isCtrlPressed,
            shift = isShiftPressed,
            alt = isAltPressed,
        ),
    ]

    /**
     * Returns the reserved desktop shortcut entry that conflicts with binding [action] to [chord],
     * or `null` when [chord] does not conflict (including when [action] is the entry's paired world action).
     */
    fun findConflict(action: WorldAction, chord: KeyChord): DesktopShortcutEntry? {
        val entry = reservedByChord[chord] ?: return null
        return entry.takeIf { it.pairedWorldAction != action }
    }

    /**
     * Builds categorized Android keyboard shortcut groups (`Meta + /`) directly from [ALL]
     * using [context] so group headers and shortcut labels follow the active in-app locale.
     */
    fun buildKeyboardShortcutGroups(context: Context): List<KeyboardShortcutGroup> = DesktopShortcutSheetGroup.entries.mapNotNull { group ->
        val items = ALL.mapNotNull { entry ->
            val chord = entry.chord
            if (entry.sheetGroup == group && chord != null) {
                KeyboardShortcutInfo(context.getString(entry.sheetLabelRes), chord.keyCode, chord.toAndroidMetaState())
            } else {
                null
            }
        }
        if (items.isEmpty()) null else KeyboardShortcutGroup(context.getString(group.labelRes), items)
    }

    private data class ComposeShortcutKey(
        val key: Key,
        val ctrl: Boolean,
        val shift: Boolean,
        val alt: Boolean,
    )
}
