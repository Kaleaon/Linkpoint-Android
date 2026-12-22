package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpLayoutState

/**
 * Top-level desktop menu identifiers matching `FMENU` in `linkpoint-design`.
 */
internal enum class DesktopMenuId(
    val label: String,
    val testTagKey: String,
) {
    FILE("File", "file"),
    EDIT("Edit", "edit"),
    VIEW("View", "view"),
    WORLD("World", "world"),
    BUILD("Build", "build"),
    HELP("Help", "help"),
}

/**
 * Actions dispatched by [DesktopMenuBar] items and desktop keyboard shortcuts.
 */
internal sealed interface DesktopMenuAction {
    data object UploadAsset : DesktopMenuAction
    data object TakeSnapshot : DesktopMenuAction
    data object OpenPreferences : DesktopMenuAction
    data object OpenAppearance : DesktopMenuAction
    data object Logout : DesktopMenuAction

    data object Undo : DesktopMenuAction
    data object Redo : DesktopMenuAction
    data object OpenMyProfile : DesktopMenuAction
    data object OpenOutfits : DesktopMenuAction
    data object OpenAo : DesktopMenuAction
    data object OpenGestures : DesktopMenuAction

    data class ToggleFloater(val floaterId: String) : DesktopMenuAction

    data object TeleportHome : DesktopMenuAction
    data object ToggleWorldMap : DesktopMenuAction
    data object ToggleMiniMap : DesktopMenuAction
    data object OpenPlaces : DesktopMenuAction
    data object ToggleFly : DesktopMenuAction
    data object ToggleSit : DesktopMenuAction
    data object OpenEnvironment : DesktopMenuAction
    data object OpenParcel : DesktopMenuAction

    data object ToggleBuildTools : DesktopMenuAction
    data object BuildModeFocus : DesktopMenuAction
    data object BuildModeMove : DesktopMenuAction
    data object BuildModeRotate : DesktopMenuAction
    data object BuildModeStretch : DesktopMenuAction
    data object OpenScriptDebug : DesktopMenuAction
    data object OpenAreaSearch : DesktopMenuAction

    data object ShowKeyboardShortcuts : DesktopMenuAction
    data object OpenDiagnostics : DesktopMenuAction
    data object OpenAvatarHealth : DesktopMenuAction
    data object OpenCache : DesktopMenuAction
    data object OpenAbout : DesktopMenuAction
}

/**
 * Single entry inside a [DesktopMenuBar] dropdown menu.
 */
@Immutable
internal data class DesktopMenuItemSpec(
    val id: String,
    val label: String,
    val shortcutLabel: String? = null,
    val checked: Boolean? = null,
    val isSeparator: Boolean = false,
    val enabled: Boolean = true,
    val action: DesktopMenuAction? = null,
) {
    val isInteractive: Boolean
        get() = !isSeparator && enabled && action != null
}

/**
 * State of one desktop floater entry in the 20-floater `View` menu and taskbar pill strip.
 */
@Immutable
internal data class DesktopFloaterEntry(
    val id: String,
    val title: String,
    val shortcutLabel: String? = null,
    val isOpen: Boolean = false,
    val isMinimized: Boolean = false,
    val isFocused: Boolean = false,
) {
    /** Per linkpoint-design `MenuBar.jsx`, View checkmarks appear for floaters that are open and not minimized. */
    val isVisibleInViewMenu: Boolean
        get() = isOpen && !isMinimized
}

/**
 * Full 12-item `CBTN` desktop dock button palette from `linkpoint-design/docs/react/src/theme/constants.js`.
 */
internal enum class DesktopDockButtonId(
    val id: String,
    val label: String,
    val contentDescription: String,
) {
    FLY("fly", "FLY", "Toggle fly"),
    SIT("sit", "SIT", "Toggle sit or stand"),
    SNAP("snap", "SNAP", "Take snapshot"),
    MINI("mini", "MINI", "Toggle mini-map"),
    INV("inv", "INV", "Toggle inventory"),
    HOME("home", "HOME", "Teleport home"),
    AO("ao", "AO", "Toggle animation override"),
    SUN("sun", "SUN", "Open environment settings"),
    BUILD("build", "BUILD", "Open build tools"),
    MAP("map", "MAP", "Toggle world map"),
    RADAR("radar", "RADAR", "Toggle radar"),
    VOICE("voice", "VOICE", "Toggle voice controls"),
    ;

    companion object {
        /** 8 default `cDock` buttons per `linkpoint-design/docs/react/src/hooks/useAppState.js`. */
        val DEFAULT_DOCK_IDS: List<DesktopDockButtonId> = listOf(
            FLY,
            SIT,
            SNAP,
            MINI,
            INV,
            HOME,
            AO,
            SUN,
        )
    }
}

/**
 * Visual state for one button in the [DesktopTaskbar] dock strip.
 */
@Immutable
internal data class DesktopDockButtonState(
    val id: DesktopDockButtonId,
    val active: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * Desktop menu bar, floater pill, quick-chat, camera HUD, and dock button state & callbacks
 * carried inside [ShellChromeState].
 */
@Immutable
internal data class DesktopChromeState(
    val enabled: Boolean = false,
    val floaters: List<DesktopFloaterEntry> = defaultDesktopFloaters(),
    val dockButtons: List<DesktopDockButtonState> = defaultDesktopDockButtons(),
    val camHudActive: Boolean = false,
    val clockText: String = "—",
    val onToggleFloater: (String) -> Unit = {},
    val onFloaterPillClick: (String) -> Unit = {},
    val onMenuAction: (DesktopMenuAction) -> Unit = {},
    val onSendNearbyChat: (String) -> Unit = {},
    val onToggleCamHud: () -> Unit = {},
    val onDockButtonClick: (DesktopDockButtonId) -> Unit = {},
)

private val FLOATER_SHORTCUT_LABELS: Map<String, String> = mapOf(
    "chat" to "Ctrl+H",
    "radar" to "Ctrl+Shift+R",
    "map" to "Ctrl+M",
    "teleport" to "Ctrl+T",
    "parcel" to "Ctrl+Alt+P",
    "objects" to "Ctrl+Shift+O",
    "friends" to "Ctrl+Shift+F",
    "groups" to "Ctrl+Shift+G",
    "inventory" to "Ctrl+I",
    "outfits" to "Ctrl+O",
    "profile" to "Ctrl+Shift+P",
    "search" to "Ctrl+F",
    "settings" to "Ctrl+P",
    "diagnostics" to "Ctrl+Shift+1",
)

private fun formatFloaterTitle(rawTitle: String): String = rawTitle
    .lowercase()
    .split(' ')
    .joinToString(" ") { word ->
        word.replaceFirstChar { ch -> ch.titlecaseChar() }
    }

/**
 * Builds the 20 desktop floater entries from [LpLayoutModel.REGISTRY] (all non-`world_3d`
 * design panels) merged with live [LpLayoutState.panels] open/minimized flags.
 */
internal fun buildDesktopFloatersFromLayout(
    layoutState: LpLayoutState? = null,
    focusedFloaterId: String? = null,
): List<DesktopFloaterEntry> {
    val definitions = LpLayoutModel.REGISTRY.filter { !it.bridgeExtra && it.id != "world_3d" }
    return definitions.map { def ->
        val panelState = layoutState?.panels?.get(def.id)
        val isOpen = panelState?.open ?: def.defaultOpen
        val isMinimized = panelState?.minimised ?: false
        DesktopFloaterEntry(
            id = def.id,
            title = formatFloaterTitle(def.title),
            shortcutLabel = FLOATER_SHORTCUT_LABELS[def.id],
            isOpen = isOpen,
            isMinimized = isMinimized,
            isFocused = isOpen && !isMinimized && focusedFloaterId == def.id,
        )
    }
}

internal fun defaultDesktopFloaters(): List<DesktopFloaterEntry> = buildDesktopFloatersFromLayout()

internal fun defaultDesktopDockButtons(
    activeIds: Set<DesktopDockButtonId> = emptySet(),
): List<DesktopDockButtonState> = DesktopDockButtonId.DEFAULT_DOCK_IDS.map { id ->
    DesktopDockButtonState(
        id = id,
        active = id in activeIds,
    )
}

/**
 * Builds the 6 `FMENU` dropdown item lists with a dynamically populated 20-floater `View` menu.
 */
internal fun buildDesktopMenuItems(
    menuId: DesktopMenuId,
    floaters: List<DesktopFloaterEntry>,
): List<DesktopMenuItemSpec> = when (menuId) {
    DesktopMenuId.FILE -> listOf(
        DesktopMenuItemSpec(
            id = "file_upload",
            label = "Upload Asset...",
            shortcutLabel = "Ctrl+U",
            action = DesktopMenuAction.UploadAsset,
        ),
        DesktopMenuItemSpec(
            id = "file_snapshot",
            label = "Take Snapshot",
            shortcutLabel = "Ctrl+Shift+S",
            action = DesktopMenuAction.TakeSnapshot,
        ),
        DesktopMenuItemSpec(id = "file_sep_1", label = "", isSeparator = true),
        DesktopMenuItemSpec(
            id = "file_preferences",
            label = "Preferences...",
            shortcutLabel = "Ctrl+P",
            action = DesktopMenuAction.OpenPreferences,
        ),
        DesktopMenuItemSpec(
            id = "file_appearance",
            label = "Theme Studio...",
            shortcutLabel = "Ctrl+Shift+T",
            action = DesktopMenuAction.OpenAppearance,
        ),
        DesktopMenuItemSpec(id = "file_sep_2", label = "", isSeparator = true),
        DesktopMenuItemSpec(
            id = "file_logout",
            label = "Log Out",
            shortcutLabel = "Ctrl+Q",
            action = DesktopMenuAction.Logout,
        ),
    )

    DesktopMenuId.EDIT -> listOf(
        DesktopMenuItemSpec(
            id = "edit_undo",
            label = "Undo",
            shortcutLabel = "Ctrl+Z",
            action = DesktopMenuAction.Undo,
        ),
        DesktopMenuItemSpec(
            id = "edit_redo",
            label = "Redo",
            shortcutLabel = "Ctrl+Y",
            action = DesktopMenuAction.Redo,
        ),
        DesktopMenuItemSpec(id = "edit_sep_1", label = "", isSeparator = true),
        DesktopMenuItemSpec(
            id = "edit_profile",
            label = "My Profile",
            shortcutLabel = "Ctrl+Shift+P",
            action = DesktopMenuAction.OpenMyProfile,
        ),
        DesktopMenuItemSpec(
            id = "edit_outfits",
            label = "Outfits & Appearance",
            shortcutLabel = "Ctrl+O",
            action = DesktopMenuAction.OpenOutfits,
        ),
        DesktopMenuItemSpec(
            id = "edit_ao",
            label = "Animation Override (AO)",
            action = DesktopMenuAction.OpenAo,
        ),
        DesktopMenuItemSpec(
            id = "edit_gestures",
            label = "Gestures",
            shortcutLabel = "Ctrl+G",
            action = DesktopMenuAction.OpenGestures,
        ),
    )

    DesktopMenuId.VIEW -> floaters.map { floater ->
        DesktopMenuItemSpec(
            id = "view_floater_${floater.id}",
            label = floater.title,
            shortcutLabel = floater.shortcutLabel,
            checked = floater.isVisibleInViewMenu,
            action = DesktopMenuAction.ToggleFloater(floater.id),
        )
    }

    DesktopMenuId.WORLD -> listOf(
        DesktopMenuItemSpec(
            id = "world_teleport_home",
            label = "Teleport Home",
            shortcutLabel = "Ctrl+Shift+H",
            action = DesktopMenuAction.TeleportHome,
        ),
        DesktopMenuItemSpec(
            id = "world_map",
            label = "World Map",
            shortcutLabel = "Ctrl+M",
            action = DesktopMenuAction.ToggleWorldMap,
        ),
        DesktopMenuItemSpec(
            id = "world_minimap",
            label = "Mini-Map",
            shortcutLabel = "Ctrl+Shift+M",
            action = DesktopMenuAction.ToggleMiniMap,
        ),
        DesktopMenuItemSpec(
            id = "world_places",
            label = "Places & Landmarks",
            shortcutLabel = "Ctrl+L",
            action = DesktopMenuAction.OpenPlaces,
        ),
        DesktopMenuItemSpec(id = "world_sep_1", label = "", isSeparator = true),
        DesktopMenuItemSpec(
            id = "world_fly",
            label = "Fly / Stop Flying",
            shortcutLabel = "Home",
            action = DesktopMenuAction.ToggleFly,
        ),
        DesktopMenuItemSpec(
            id = "world_sit",
            label = "Sit / Stand",
            shortcutLabel = "Alt+Shift+S",
            action = DesktopMenuAction.ToggleSit,
        ),
        DesktopMenuItemSpec(id = "world_sep_2", label = "", isSeparator = true),
        DesktopMenuItemSpec(
            id = "world_environment",
            label = "Environment (EEP)",
            action = DesktopMenuAction.OpenEnvironment,
        ),
        DesktopMenuItemSpec(
            id = "world_parcel",
            label = "About Land / Parcel",
            shortcutLabel = "Ctrl+Alt+P",
            action = DesktopMenuAction.OpenParcel,
        ),
    )

    DesktopMenuId.BUILD -> listOf(
        DesktopMenuItemSpec(
            id = "build_tools",
            label = "Build Tools",
            shortcutLabel = "Ctrl+B",
            action = DesktopMenuAction.ToggleBuildTools,
        ),
        DesktopMenuItemSpec(id = "build_sep_1", label = "", isSeparator = true),
        DesktopMenuItemSpec(
            id = "build_focus",
            label = "Focus / Select",
            shortcutLabel = "Ctrl+1",
            action = DesktopMenuAction.BuildModeFocus,
        ),
        DesktopMenuItemSpec(
            id = "build_move",
            label = "Move",
            shortcutLabel = "Ctrl+2",
            action = DesktopMenuAction.BuildModeMove,
        ),
        DesktopMenuItemSpec(
            id = "build_rotate",
            label = "Rotate",
            shortcutLabel = "Ctrl+3",
            action = DesktopMenuAction.BuildModeRotate,
        ),
        DesktopMenuItemSpec(
            id = "build_stretch",
            label = "Stretch",
            shortcutLabel = "Ctrl+4",
            action = DesktopMenuAction.BuildModeStretch,
        ),
        DesktopMenuItemSpec(id = "build_sep_2", label = "", isSeparator = true),
        DesktopMenuItemSpec(
            id = "build_script_debug",
            label = "Script Debug Console",
            action = DesktopMenuAction.OpenScriptDebug,
        ),
        DesktopMenuItemSpec(
            id = "build_area_search",
            label = "Area Search",
            action = DesktopMenuAction.OpenAreaSearch,
        ),
    )

    DesktopMenuId.HELP -> listOf(
        DesktopMenuItemSpec(
            id = "help_shortcuts",
            label = "Keyboard Shortcuts",
            shortcutLabel = "Meta+/",
            action = DesktopMenuAction.ShowKeyboardShortcuts,
        ),
        DesktopMenuItemSpec(
            id = "help_diagnostics",
            label = "Diagnostics & Stats",
            shortcutLabel = "Ctrl+Shift+1",
            action = DesktopMenuAction.OpenDiagnostics,
        ),
        DesktopMenuItemSpec(
            id = "help_avatar_health",
            label = "Avatar Health",
            action = DesktopMenuAction.OpenAvatarHealth,
        ),
        DesktopMenuItemSpec(
            id = "help_cache",
            label = "Cache & Storage",
            action = DesktopMenuAction.OpenCache,
        ),
        DesktopMenuItemSpec(id = "help_sep_1", label = "", isSeparator = true),
        DesktopMenuItemSpec(
            id = "help_about",
            label = "About Linkpoint",
            action = DesktopMenuAction.OpenAbout,
        ),
    )
}

/**
 * Pure-Kotlin WAI-ARIA menubar navigation state aligned with
 * `linkpoint-design/docs/react/src/hooks/useMenuNavigation.js`.
 */
@Immutable
internal data class DesktopMenuNavigationState(
    val focusedMenuIndex: Int = 0,
    val openMenu: DesktopMenuId? = null,
    val activeItemIndex: Int = -1,
    val restoreFocusToMenuIndex: Int? = null,
)

internal data class DesktopMenuKeyResult(
    val state: DesktopMenuNavigationState,
    val consumed: Boolean,
    val invokedAction: DesktopMenuAction? = null,
)

/**
 * Pure state reducer for WAI-ARIA desktop menubar keyboard navigation
 * (Left, Right, Up, Down, Home, End, Enter, Space, Escape, and focus restoration).
 */
internal object DesktopMenuNavigationReducer {
    private val menus: List<DesktopMenuId> = DesktopMenuId.entries

    fun openMenu(
        menuIndex: Int,
        floaters: List<DesktopFloaterEntry>,
        focusLast: Boolean = false,
    ): DesktopMenuNavigationState {
        val safeIndex = menuIndex.floorMod(menus.size)
        val menuId = menus[safeIndex]
        val items = buildDesktopMenuItems(menuId, floaters)
        val targetItem = if (focusLast) {
            lastInteractiveIndex(items)
        } else {
            firstInteractiveIndex(items)
        }
        return DesktopMenuNavigationState(
            focusedMenuIndex = safeIndex,
            openMenu = menuId,
            activeItemIndex = targetItem,
            restoreFocusToMenuIndex = null,
        )
    }

    fun closeMenu(
        state: DesktopMenuNavigationState,
        restoreFocus: Boolean = true,
    ): DesktopMenuNavigationState = state.copy(
        openMenu = null,
        activeItemIndex = -1,
        restoreFocusToMenuIndex = if (restoreFocus) state.focusedMenuIndex else null,
    )

    fun clearFocusRestoration(state: DesktopMenuNavigationState): DesktopMenuNavigationState = if (state.restoreFocusToMenuIndex == null) state else state.copy(restoreFocusToMenuIndex = null)

    fun onKeyDown(
        state: DesktopMenuNavigationState,
        key: Key,
        floaters: List<DesktopFloaterEntry>,
    ): DesktopMenuKeyResult {
        val openMenu = state.openMenu
        return if (openMenu == null) {
            handleHeaderKeyDown(state, key, floaters)
        } else {
            handleDropdownKeyDown(state, openMenu, key, floaters)
        }
    }

    private fun handleHeaderKeyDown(
        state: DesktopMenuNavigationState,
        key: Key,
        floaters: List<DesktopFloaterEntry>,
    ): DesktopMenuKeyResult = when (key) {
        Key.DirectionRight -> DesktopMenuKeyResult(
            state = state.copy(
                focusedMenuIndex = (state.focusedMenuIndex + 1).floorMod(menus.size),
                restoreFocusToMenuIndex = null,
            ),
            consumed = true,
        )

        Key.DirectionLeft -> DesktopMenuKeyResult(
            state = state.copy(
                focusedMenuIndex = (state.focusedMenuIndex - 1).floorMod(menus.size),
                restoreFocusToMenuIndex = null,
            ),
            consumed = true,
        )

        Key.MoveHome -> DesktopMenuKeyResult(
            state = state.copy(focusedMenuIndex = 0, restoreFocusToMenuIndex = null),
            consumed = true,
        )

        Key.MoveEnd -> DesktopMenuKeyResult(
            state = state.copy(focusedMenuIndex = menus.lastIndex, restoreFocusToMenuIndex = null),
            consumed = true,
        )

        Key.DirectionDown, Key.Enter, Key.NumPadEnter, Key.Spacebar -> DesktopMenuKeyResult(
            state = openMenu(state.focusedMenuIndex, floaters, focusLast = false),
            consumed = true,
        )

        Key.DirectionUp -> DesktopMenuKeyResult(
            state = openMenu(state.focusedMenuIndex, floaters, focusLast = true),
            consumed = true,
        )

        Key.Escape -> DesktopMenuKeyResult(
            state = closeMenu(state, restoreFocus = true),
            consumed = true,
        )

        else -> DesktopMenuKeyResult(state = state, consumed = false)
    }

    private fun handleDropdownKeyDown(
        state: DesktopMenuNavigationState,
        openMenu: DesktopMenuId,
        key: Key,
        floaters: List<DesktopFloaterEntry>,
    ): DesktopMenuKeyResult {
        val items = buildDesktopMenuItems(openMenu, floaters)
        return when (key) {
            Key.DirectionRight -> DesktopMenuKeyResult(
                state = openMenu(state.focusedMenuIndex + 1, floaters, focusLast = false),
                consumed = true,
            )

            Key.DirectionLeft -> DesktopMenuKeyResult(
                state = openMenu(state.focusedMenuIndex - 1, floaters, focusLast = false),
                consumed = true,
            )

            Key.DirectionDown -> DesktopMenuKeyResult(
                state = state.copy(activeItemIndex = nextInteractiveIndex(items, state.activeItemIndex, step = 1)),
                consumed = true,
            )

            Key.DirectionUp -> DesktopMenuKeyResult(
                state = state.copy(activeItemIndex = nextInteractiveIndex(items, state.activeItemIndex, step = -1)),
                consumed = true,
            )

            Key.MoveHome -> DesktopMenuKeyResult(
                state = state.copy(activeItemIndex = firstInteractiveIndex(items)),
                consumed = true,
            )

            Key.MoveEnd -> DesktopMenuKeyResult(
                state = state.copy(activeItemIndex = lastInteractiveIndex(items)),
                consumed = true,
            )

            Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                val item = items.getOrNull(state.activeItemIndex)?.takeIf { it.isInteractive }
                if (item != null) {
                    DesktopMenuKeyResult(
                        state = closeMenu(state, restoreFocus = true),
                        consumed = true,
                        invokedAction = item.action,
                    )
                } else {
                    DesktopMenuKeyResult(state = state, consumed = true)
                }
            }

            Key.Escape -> DesktopMenuKeyResult(
                state = closeMenu(state, restoreFocus = true),
                consumed = true,
            )

            else -> DesktopMenuKeyResult(state = state, consumed = false)
        }
    }

    private fun firstInteractiveIndex(items: List<DesktopMenuItemSpec>): Int = items.indexOfFirst { it.isInteractive }

    private fun lastInteractiveIndex(items: List<DesktopMenuItemSpec>): Int = items.indexOfLast { it.isInteractive }

    private fun nextInteractiveIndex(
        items: List<DesktopMenuItemSpec>,
        currentIndex: Int,
        step: Int,
    ): Int {
        if (items.none { it.isInteractive }) return -1
        val size = items.size
        var probe = if (currentIndex in items.indices) {
            (currentIndex + step).floorMod(size)
        } else if (step > 0) {
            0
        } else {
            size - 1
        }
        repeat(size) {
            if (items[probe].isInteractive) return probe
            probe = (probe + step).floorMod(size)
        }
        return -1
    }

    private fun Int.floorMod(modulus: Int): Int {
        val rem = this % modulus
        return if (rem < 0) rem + modulus else rem
    }
}

/**
 * Pure-Kotlin resolver mapping hardware keyboard shortcuts to [DesktopMenuAction]s for `Root.kt`.
 *
 * Strictly returns `null` while [textInputFocused] is true or [hasOpenModal] is true so typing
 * in chat fields or modal dialogs is never intercepted.
 */
internal fun resolveDesktopShortcutAction(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    textInputFocused: Boolean,
    hasOpenModal: Boolean,
): DesktopMenuAction? {
    if (type != KeyEventType.KeyDown || textInputFocused || hasOpenModal) return null
    if (isAltPressed && isShiftPressed && !isCtrlPressed && key == Key.S) {
        return DesktopMenuAction.ToggleSit
    }
    if (!isCtrlPressed) return null

    if (isAltPressed && !isShiftPressed) {
        return when (key) {
            Key.P -> DesktopMenuAction.OpenParcel
            else -> null
        }
    }

    if (isShiftPressed && !isAltPressed) {
        return when (key) {
            Key.S -> DesktopMenuAction.TakeSnapshot
            Key.H -> DesktopMenuAction.TeleportHome
            Key.M -> DesktopMenuAction.ToggleMiniMap
            Key.T -> DesktopMenuAction.OpenAppearance
            Key.P -> DesktopMenuAction.OpenMyProfile
            Key.F -> DesktopMenuAction.ToggleFloater("friends")
            Key.G -> DesktopMenuAction.ToggleFloater("groups")
            Key.R -> DesktopMenuAction.ToggleFloater("radar")
            Key.O -> DesktopMenuAction.ToggleFloater("objects")
            Key.One -> DesktopMenuAction.OpenDiagnostics
            else -> null
        }
    }

    if (!isShiftPressed && !isAltPressed) {
        return when (key) {
            Key.U -> DesktopMenuAction.UploadAsset
            Key.P -> DesktopMenuAction.OpenPreferences
            Key.Q -> DesktopMenuAction.Logout
            Key.B -> DesktopMenuAction.ToggleBuildTools
            Key.One -> DesktopMenuAction.BuildModeFocus
            Key.Two -> DesktopMenuAction.BuildModeMove
            Key.Three -> DesktopMenuAction.BuildModeRotate
            Key.Four -> DesktopMenuAction.BuildModeStretch
            Key.H -> DesktopMenuAction.ToggleFloater("chat")
            Key.I -> DesktopMenuAction.ToggleFloater("inventory")
            Key.F -> DesktopMenuAction.ToggleFloater("search")
            Key.M -> DesktopMenuAction.ToggleWorldMap
            Key.O -> DesktopMenuAction.OpenOutfits
            Key.T -> DesktopMenuAction.ToggleFloater("teleport")
            Key.L -> DesktopMenuAction.OpenPlaces
            Key.G -> DesktopMenuAction.OpenGestures
            else -> null
        }
    }

    return null
}
