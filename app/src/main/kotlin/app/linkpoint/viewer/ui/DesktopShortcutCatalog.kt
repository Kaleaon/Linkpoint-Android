package app.linkpoint.viewer.ui

import android.content.Context
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.annotation.StringRes
import androidx.compose.ui.input.key.Key
import app.linkpoint.viewer.R
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction

/**
 * Categorized groups for Android's system Keyboard Shortcuts sheet (`Meta + /`).
 */
internal enum class DesktopShortcutSheetGroup(@StringRes val labelRes: Int) {
    DESKTOP_MENU(R.string.shell_desktop_shortcut_group_desktop_menu),
    BUILD_MODE(R.string.shell_desktop_shortcut_group_build_mode),
    FLOATERS_AND_WINDOWS(R.string.shell_desktop_shortcut_group_floaters_windows),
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
internal data class DesktopShortcutEntry(
    val action: DesktopMenuAction?,
    val label: String,
    val chord: KeyChord? = null,
    val explicitDisplayLabel: String? = null,
    val floaterId: String? = null,
    val sheetGroup: DesktopShortcutSheetGroup? = null,
    val sheetLabel: String = label,
    @StringRes val sheetLabelRes: Int? = null,
    val dispatchInCompose: Boolean = chord != null && action != null,
    val reservesChord: Boolean = chord != null,
    val pairedWorldAction: WorldAction? = null,
) {
    val displayLabel: String?
        get() = explicitDisplayLabel ?: chord?.displayLabel()
}

/**
 * Single source of truth for all Linkpoint desktop menu, floater, build-mode, and shell shortcuts.
 */
internal object DesktopShortcutCatalog {
    /** Canonical Second Life Sit / Stand chord shared by `WorldAction.SIT_OR_STAND` and `DesktopMenuAction.ToggleSit`. */
    val SIT_OR_STAND_CHORD: KeyChord = KeyChord(KeyEvent.KEYCODE_S, shift = true, alt = true)

    val ALL: List<DesktopShortcutEntry> = listOf(
        // Desktop Menu shortcuts
        DesktopShortcutEntry(
            action = DesktopMenuAction.TakeSnapshot,
            label = "Take Snapshot",
            chord = KeyChord(KeyEvent.KEYCODE_S, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = R.string.shell_desktop_shortcut_take_snapshot,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenPreferences,
            label = "Preferences",
            chord = KeyChord(KeyEvent.KEYCODE_P, ctrl = true),
            floaterId = "settings",
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = R.string.shell_desktop_shortcut_preferences,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenAppearance,
            label = "Theme Studio",
            chord = KeyChord(KeyEvent.KEYCODE_T, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = R.string.shell_desktop_shortcut_theme_studio,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.UploadAsset,
            label = "Upload Asset",
            chord = KeyChord(KeyEvent.KEYCODE_U, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = R.string.shell_desktop_shortcut_upload_asset,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.TeleportHome,
            label = "Teleport Home",
            chord = KeyChord(KeyEvent.KEYCODE_H, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = R.string.shell_desktop_shortcut_teleport_home,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleWorldMap,
            label = "World Map",
            chord = KeyChord(KeyEvent.KEYCODE_M, ctrl = true),
            floaterId = "map",
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = R.string.shell_desktop_shortcut_world_map,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleMiniMap,
            label = "Mini-Map",
            chord = KeyChord(KeyEvent.KEYCODE_M, shift = true, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = R.string.shell_desktop_shortcut_mini_map,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenPlaces,
            label = "Places & Landmarks",
            chord = KeyChord(KeyEvent.KEYCODE_L, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = R.string.shell_desktop_shortcut_places_landmarks,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleSit,
            label = "Sit / Stand",
            chord = SIT_OR_STAND_CHORD,
            sheetGroup = DesktopShortcutSheetGroup.DESKTOP_MENU,
            sheetLabelRes = R.string.shell_desktop_shortcut_sit_stand,
            pairedWorldAction = WorldAction.SIT_OR_STAND,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFly,
            label = "Fly / Stop Flying",
            chord = KeyChord(KeyEvent.KEYCODE_MOVE_HOME),
            dispatchInCompose = false,
            pairedWorldAction = WorldAction.TOGGLE_FLY,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenParcel,
            label = "About Land / Parcel",
            chord = KeyChord(KeyEvent.KEYCODE_P, ctrl = true, alt = true),
            floaterId = "parcel",
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.Logout,
            label = "Log Out",
            chord = KeyChord(KeyEvent.KEYCODE_Q, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.Undo,
            label = "Undo",
            chord = KeyChord(KeyEvent.KEYCODE_Z, ctrl = true),
            dispatchInCompose = false,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.Redo,
            label = "Redo",
            chord = KeyChord(KeyEvent.KEYCODE_Y, ctrl = true),
            dispatchInCompose = false,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenGestures,
            label = "Gestures",
            chord = KeyChord(KeyEvent.KEYCODE_G, ctrl = true),
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ShowKeyboardShortcuts,
            label = "Keyboard Shortcuts",
            explicitDisplayLabel = "Meta+/",
            dispatchInCompose = false,
            reservesChord = false,
        ),

        // Build Mode shortcuts
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleBuildTools,
            label = "Build Tools",
            chord = KeyChord(KeyEvent.KEYCODE_B, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = R.string.shell_desktop_shortcut_toggle_build_tools,
            sheetLabel = "Toggle Build Tools",
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeFocus,
            label = "Focus / Select",
            chord = KeyChord(KeyEvent.KEYCODE_1, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = R.string.shell_desktop_shortcut_build_focus,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeMove,
            label = "Move",
            chord = KeyChord(KeyEvent.KEYCODE_2, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = R.string.shell_desktop_shortcut_build_move,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeRotate,
            label = "Rotate",
            chord = KeyChord(KeyEvent.KEYCODE_3, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = R.string.shell_desktop_shortcut_build_rotate,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.BuildModeStretch,
            label = "Stretch",
            chord = KeyChord(KeyEvent.KEYCODE_4, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.BUILD_MODE,
            sheetLabelRes = R.string.shell_desktop_shortcut_build_stretch,
        ),

        // Floaters & Windows shortcuts
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("chat"),
            label = "Nearby Chat",
            chord = KeyChord(KeyEvent.KEYCODE_H, ctrl = true),
            floaterId = "chat",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_nearby_chat,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("inventory"),
            label = "Inventory",
            chord = KeyChord(KeyEvent.KEYCODE_I, ctrl = true),
            floaterId = "inventory",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_inventory,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("search"),
            label = "Search",
            chord = KeyChord(KeyEvent.KEYCODE_F, ctrl = true),
            floaterId = "search",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_search,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenOutfits,
            label = "Outfits & Appearance",
            chord = KeyChord(KeyEvent.KEYCODE_O, ctrl = true),
            floaterId = "outfits",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_outfits_appearance,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("friends"),
            label = "Friends",
            chord = KeyChord(KeyEvent.KEYCODE_F, shift = true, ctrl = true),
            floaterId = "friends",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_friends,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("groups"),
            label = "Groups",
            chord = KeyChord(KeyEvent.KEYCODE_G, shift = true, ctrl = true),
            floaterId = "groups",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_groups,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("radar"),
            label = "Radar",
            chord = KeyChord(KeyEvent.KEYCODE_R, shift = true, ctrl = true),
            floaterId = "radar",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_radar,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("objects"),
            label = "Objects",
            chord = KeyChord(KeyEvent.KEYCODE_O, shift = true, ctrl = true),
            floaterId = "objects",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_objects,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.ToggleFloater("teleport"),
            label = "Teleport",
            chord = KeyChord(KeyEvent.KEYCODE_T, ctrl = true),
            floaterId = "teleport",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_teleport,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenMyProfile,
            label = "My Profile",
            chord = KeyChord(KeyEvent.KEYCODE_P, shift = true, ctrl = true),
            floaterId = "profile",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_my_profile,
        ),
        DesktopShortcutEntry(
            action = DesktopMenuAction.OpenDiagnostics,
            label = "Diagnostics & Stats",
            chord = KeyChord(KeyEvent.KEYCODE_1, shift = true, ctrl = true),
            floaterId = "diagnostics",
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_diagnostics_stats,
        ),
        DesktopShortcutEntry(
            action = null,
            label = "Cycle Side Pane",
            chord = KeyChord(KeyEvent.KEYCODE_TAB, ctrl = true),
            sheetGroup = DesktopShortcutSheetGroup.FLOATERS_AND_WINDOWS,
            sheetLabelRes = R.string.shell_desktop_shortcut_cycle_side_pane,
            dispatchInCompose = false,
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
            if (entry.dispatchInCompose && chord != null && action != null) {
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
     * Builds categorized Android keyboard shortcut groups (`Meta + /`) directly from [ALL].
     */
    fun buildKeyboardShortcutGroups(context: Context): List<KeyboardShortcutGroup> = DesktopShortcutSheetGroup.entries.mapNotNull { group ->
        val items = ALL.mapNotNull { entry ->
            val chord = entry.chord
            if (entry.sheetGroup == group && chord != null) {
                KeyboardShortcutInfo(
                    entry.sheetLabelRes?.let(context::getString) ?: entry.sheetLabel,
                    chord.keyCode,
                    chord.toAndroidMetaState(),
                )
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
