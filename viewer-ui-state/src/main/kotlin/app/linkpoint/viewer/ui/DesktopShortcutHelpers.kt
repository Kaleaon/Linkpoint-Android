package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType

/**
 * Guards the `Ctrl+Shift+K` / `Cmd+Shift+K` shortcut that cycles [PersistentSidePaneMode] so it
 * never fires while typing in a text field, while a modal dialog/sheet is open, or when the
 * persistent Radar/Map pane is not visible.
 */
fun shouldCyclePersistentPaneOnKeyEvent(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    textInputFocused: Boolean,
    hasOpenModal: Boolean,
    isPersistentRadarMapVisible: Boolean,
    isMetaPressed: Boolean = false,
): Boolean = type == KeyEventType.KeyDown &&
    (isCtrlPressed != isMetaPressed) &&
    isShiftPressed &&
    !isAltPressed &&
    key == Key.K &&
    !textInputFocused &&
    !hasOpenModal &&
    isPersistentRadarMapVisible

/** Maps a shell [NavDestination] to its corresponding `LpLayoutModel` desktop floater panel ID. */
fun NavDestination.toDesktopFloaterPanelId(): String? = when (this) {
    NavDestination.CHAT -> "chat"
    NavDestination.FRIENDS -> "friends"
    NavDestination.RADAR -> "radar"
    NavDestination.GROUPS -> "groups"
    NavDestination.MAP -> "map"
    NavDestination.INVENTORY -> "inventory"
    NavDestination.OUTFITS -> "outfits"
    NavDestination.OBJECTS -> "objects"
    NavDestination.PARCEL -> "parcel"
    NavDestination.TRANSACTIONS -> "transactions"
    NavDestination.MUTE_LIST -> "mute_list"
    NavDestination.WORLD, NavDestination.MORE -> null
}
