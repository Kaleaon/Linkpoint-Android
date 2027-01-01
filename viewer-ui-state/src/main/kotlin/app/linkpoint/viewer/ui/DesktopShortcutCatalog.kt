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

/**
 * Categorized groups for Android's system Keyboard Shortcuts sheet (`Meta + /`).
 */
enum class DesktopShortcutSheetGroup(@param:StringRes val labelRes: Int) {
    DESKTOP_MENU(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_GROUP_DESKTOP_MENU)),
    BUILD_MODE(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_GROUP_BUILD_MODE)),
    FLOATERS_AND_WINDOWS(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_GROUP_FLOATERS_WINDOWS)),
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
    val composeMetaAlias: Boolean = false,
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
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_FOCUS_MENU_BAR),
            chord = KeyChord(KeyEvent.KEYCODE_F10),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_FOCUS_MENU_BAR),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.TakeSnapshot,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_FILE_SNAPSHOT),
            chord = KeyChord(KeyEvent.KEYCODE_S, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_TAKE_SNAPSHOT),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenCommandPalette,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_COMMAND_PALETTE),
            chord = KeyChord(KeyEvent.KEYCODE_K, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_COMMAND_PALETTE),
            composeMetaAlias = true,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenPreferences,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_PREFERENCES),
            chord = KeyChord(KeyEvent.KEYCODE_P, ctrl = true),
            floaterId = "settings",
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_PREFERENCES),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenAppearance,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_THEME_STUDIO),
            chord = KeyChord(KeyEvent.KEYCODE_T, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_THEME_STUDIO),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.UploadAsset,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_UPLOAD_ASSET),
            chord = KeyChord(KeyEvent.KEYCODE_U, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_UPLOAD_ASSET),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.TeleportHome,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_TELEPORT_HOME),
            chord = KeyChord(KeyEvent.KEYCODE_H, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_TELEPORT_HOME),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleWorldMap,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_MAP),
            chord = KeyChord(KeyEvent.KEYCODE_M, ctrl = true),
            floaterId = "map",
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_WORLD_MAP),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleMiniMap,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_MINIMAP),
            chord = KeyChord(KeyEvent.KEYCODE_M, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_MINI_MAP),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenPlaces,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_PLACES),
            chord = KeyChord(KeyEvent.KEYCODE_L, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_PLACES_LANDMARKS),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleSit,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_SIT),
            chord = SIT_OR_STAND_CHORD,
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_SIT_STAND),
            pairedWorldAction = WorldAction.SIT_OR_STAND,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFly,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_FLY),
            chord = KeyChord(KeyEvent.KEYCODE_MOVE_HOME),
            pairedWorldAction = WorldAction.TOGGLE_FLY,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenParcel,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_PARCEL),
            chord = KeyChord(KeyEvent.KEYCODE_P, ctrl = true, alt = true),
            floaterId = "parcel",
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ForceAppearanceRebake,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_AVATAR_FORCE_REBAKE),
            chord = KeyChord(KeyEvent.KEYCODE_R, ctrl = true, alt = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_AVATAR_FORCE_REBAKE),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleShowFriendsOnly,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.AVATAR_RENDER_SETTINGS_SHOW_FRIENDS_ONLY_TITLE),
            chord = KeyChord(KeyEvent.KEYCODE_F, shift = true, ctrl = true, alt = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_SHOW_FRIENDS_ONLY),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.Logout,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_FILE_LOGOUT),
            chord = KeyChord(KeyEvent.KEYCODE_Q, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.Undo,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_UNDO),
            chord = KeyChord(KeyEvent.KEYCODE_Z, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.Redo,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_REDO_ACTION),
            chord = KeyChord(KeyEvent.KEYCODE_Y, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenGestures,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_GESTURES),
            chord = KeyChord(KeyEvent.KEYCODE_G, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ShowKeyboardShortcuts,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_HELP_SHORTCUTS),
            explicitDisplayLabel = "Meta+/",
            dispatchInCompose = false,
            reservesChord = false,
        ),

        // Build Mode shortcuts
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleBuildTools,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_TOOLS),
            chord = KeyChord(KeyEvent.KEYCODE_B, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_TOGGLE_BUILD_TOOLS),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeFocus,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_FOCUS),
            chord = KeyChord(KeyEvent.KEYCODE_1, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_BUILD_FOCUS),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeMove,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_MOVE),
            chord = KeyChord(KeyEvent.KEYCODE_2, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_BUILD_MOVE),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeRotate,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_ROTATE),
            chord = KeyChord(KeyEvent.KEYCODE_3, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_BUILD_ROTATE),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeStretch,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_STRETCH),
            chord = KeyChord(KeyEvent.KEYCODE_4, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_BUILD_STRETCH),
        ),

        // Floaters & Windows shortcuts
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("chat"),
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_NEARBY_CHAT),
            chord = KeyChord(KeyEvent.KEYCODE_H, ctrl = true),
            floaterId = "chat",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_NEARBY_CHAT),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("inventory"),
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY),
            chord = KeyChord(KeyEvent.KEYCODE_I, ctrl = true),
            floaterId = "inventory",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_INVENTORY),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("search"),
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_SPLIT_COCKPIT_PANE_SEARCH),
            chord = KeyChord(KeyEvent.KEYCODE_F, ctrl = true),
            floaterId = "search",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_SEARCH),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenOutfits,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_OUTFITS),
            chord = KeyChord(KeyEvent.KEYCODE_O, ctrl = true),
            floaterId = "outfits",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_OUTFITS_APPEARANCE),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("friends"),
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_FRIENDS),
            chord = KeyChord(KeyEvent.KEYCODE_F, shift = true, ctrl = true),
            floaterId = "friends",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_FRIENDS),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("groups"),
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.MORE_GROUPS_LABEL),
            chord = KeyChord(KeyEvent.KEYCODE_G, shift = true, ctrl = true),
            floaterId = "groups",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_GROUPS),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("radar"),
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_RADAR),
            chord = KeyChord(KeyEvent.KEYCODE_R, shift = true, ctrl = true),
            floaterId = "radar",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_RADAR),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("objects"),
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS),
            chord = KeyChord(KeyEvent.KEYCODE_O, shift = true, ctrl = true),
            floaterId = "objects",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_OBJECTS),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("teleport"),
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.MORE_TELEPORT_LABEL),
            chord = KeyChord(KeyEvent.KEYCODE_T, ctrl = true),
            floaterId = "teleport",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_TELEPORT),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenMyProfile,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_PROFILE),
            chord = KeyChord(KeyEvent.KEYCODE_P, shift = true, ctrl = true),
            floaterId = "profile",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_MY_PROFILE),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenDiagnostics,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_HELP_DIAGNOSTICS),
            chord = KeyChord(KeyEvent.KEYCODE_1, shift = true, ctrl = true),
            floaterId = "diagnostics",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_DIAGNOSTICS_STATS),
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
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_CYCLE_SIDE_PANE),
            chord = KeyChord(KeyEvent.KEYCODE_TAB, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_CYCLE_SIDE_PANE),
            dispatchInCompose = true,
            reservesChord = true,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.CycleWindowOrPaneBackward,
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_CYCLE_WINDOWS_PANES_REVERSE),
            chord = KeyChord(KeyEvent.KEYCODE_TAB, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_SHORTCUT_CYCLE_WINDOWS_PANES_REVERSE),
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

    private val composeDispatchByChord: Map<ComposeShortcutKey, DesktopMenuAction> = buildMap {
        for (entry in ALL) {
            val chord = entry.chord
            val action = entry.action
            if (entry.dispatchInCompose && entry.pairedWorldAction == null && chord != null && action != null) {
                put(
                    ComposeShortcutKey(
                        key = Key(chord.keyCode),
                        ctrl = chord.ctrl,
                        shift = chord.shift,
                        alt = chord.alt,
                    ),
                    action,
                )
                if (entry.composeMetaAlias && chord.ctrl && !chord.shift && !chord.alt) {
                    put(
                        ComposeShortcutKey(
                            key = Key(chord.keyCode),
                            ctrl = false,
                            shift = false,
                            alt = false,
                            meta = true,
                        ),
                        action,
                    )
                }
            }
        }
    }

    fun shortcutLabelFor(action: DesktopMenuAction): String? = byAction[action]?.displayLabel

    fun floaterShortcutLabel(floaterId: String): String? = byFloaterId[floaterId]?.displayLabel

    fun resolveComposeAction(
        key: Key,
        isCtrlPressed: Boolean,
        isShiftPressed: Boolean,
        isAltPressed: Boolean,
        isMetaPressed: Boolean = false,
    ): DesktopMenuAction? = composeDispatchByChord[
        ComposeShortcutKey(
            key = key,
            ctrl = isCtrlPressed,
            shift = isShiftPressed,
            alt = isAltPressed,
            meta = isMetaPressed,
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
        val meta: Boolean = false,
    )
}
