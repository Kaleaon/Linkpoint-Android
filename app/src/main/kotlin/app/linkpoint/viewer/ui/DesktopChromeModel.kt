package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpLayoutState
import app.linkpoint.viewer.layout.LpPanelDef
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.CoroutineScope

/**
 * Top-level desktop menu identifiers matching `FMENU` in `linkpoint-design`.
 */
internal enum class DesktopMenuId(
    @param:StringRes val labelRes: Int,
    val testTagKey: String,
) {
    FILE(R.string.shell_desktop_menu_file, "file"),
    EDIT(R.string.shell_desktop_menu_edit, "edit"),
    VIEW(R.string.shell_desktop_menu_view, "view"),
    WORLD(R.string.shell_desktop_menu_world, "world"),
    BUILD(R.string.shell_desktop_menu_build, "build"),
    HELP(R.string.shell_desktop_menu_help, "help"),
}

/**
 * Actions dispatched by [DesktopMenuBar] items and desktop keyboard shortcuts.
 */
internal sealed interface DesktopMenuAction {
    data object UploadAsset : DesktopMenuAction
    data object TakeSnapshot : DesktopMenuAction
    data object OpenPreferences : DesktopMenuAction
    data object OpenCommandPalette : DesktopMenuAction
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
    data object OpenVoice : DesktopMenuAction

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
    data object ToggleShowFriendsOnly : DesktopMenuAction
    data object OpenCache : DesktopMenuAction
    data object OpenAbout : DesktopMenuAction

    data object CycleWindowOrPaneForward : DesktopMenuAction
    data object CycleWindowOrPaneBackward : DesktopMenuAction
    data object FocusMenuBar : DesktopMenuAction
}

/**
 * Single entry inside a [DesktopMenuBar] dropdown menu.
 */
@Immutable
internal data class DesktopMenuItemSpec(
    val id: String,
    @param:StringRes val labelRes: Int? = null,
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
    @param:StringRes val titleRes: Int,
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
    @param:StringRes val labelRes: Int,
    @param:StringRes val contentDescriptionRes: Int,
) {
    FLY("fly", R.string.shell_desktop_dock_fly, R.string.shell_desktop_dock_fly_cd),
    SIT("sit", R.string.shell_desktop_dock_sit, R.string.shell_desktop_dock_sit_cd),
    SNAP("snap", R.string.shell_desktop_dock_snap, R.string.shell_desktop_dock_snap_cd),
    MINI("mini", R.string.shell_desktop_dock_mini, R.string.shell_desktop_dock_mini_cd),
    INV("inv", R.string.shell_desktop_dock_inv, R.string.shell_desktop_dock_inv_cd),
    HOME("home", R.string.shell_desktop_dock_home, R.string.shell_desktop_dock_home_cd),
    AO("ao", R.string.shell_desktop_dock_ao, R.string.shell_desktop_dock_ao_cd),
    SUN("sun", R.string.shell_desktop_dock_sun, R.string.shell_desktop_dock_sun_cd),
    BUILD("build", R.string.shell_desktop_dock_build, R.string.shell_desktop_dock_build_cd),
    MAP("map", R.string.shell_desktop_dock_map, R.string.shell_desktop_dock_map_cd),
    RADAR("radar", R.string.shell_desktop_dock_radar, R.string.shell_desktop_dock_radar_cd),
    VOICE("voice", R.string.shell_desktop_dock_voice, R.string.shell_desktop_dock_voice_cd),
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
 * Shared blocking predicate combining shell-level modal state and active world overlay state
 * (`host.worldInput.overlayOpen`) for desktop shortcut resolution and persistent pane cycling.
 */
internal fun hasBlockingDesktopShortcutOverlay(
    hasOpenShellModal: Boolean,
    hasOpenWorldOverlay: Boolean,
): Boolean = hasOpenShellModal || hasOpenWorldOverlay

/**
 * Live gating state controlling whether global desktop shortcuts and persistent pane cycling
 * (`Ctrl+K`) are suppressed.
 */
@Immutable
internal data class DesktopShortcutGatingState(
    val textInputFocused: Boolean = false,
    val hasOpenShellModal: Boolean = false,
    val hasOpenWorldOverlay: Boolean = false,
) {
    /**
     * True when any shell-level modal dialog/sheet or active world overlay blocks global
     * desktop shortcuts and persistent pane cycling.
     */
    val hasBlockingOverlay: Boolean
        get() = hasBlockingDesktopShortcutOverlay(
            hasOpenShellModal = hasOpenShellModal,
            hasOpenWorldOverlay = hasOpenWorldOverlay,
        )
}

/**
 * Outcome of resolving a shell-level preview hardware key event across persistent pane cycling
 * (`Ctrl+K`) and global desktop shortcuts.
 */
internal sealed interface ShellPreviewShortcutOutcome {
    data object CyclePersistentSidePane : ShellPreviewShortcutOutcome

    data class DispatchDesktopAction(val action: DesktopMenuAction) : ShellPreviewShortcutOutcome
}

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
    val canUndoBuild: Boolean = false,
    val canRedoBuild: Boolean = false,
    val clockText: String = "—",
    val onToggleFloater: (String) -> Unit = {},
    val onFloaterPillClick: (String) -> Unit = {},
    val onMenuAction: (DesktopMenuAction) -> Unit = {},
    val onSendNearbyChat: (String) -> SlashCommandDispatchResult = { SlashCommandDispatchResult.ChatSent },
    val onToggleCamHud: () -> Unit = {},
    val onDockButtonClick: (DesktopDockButtonId) -> Unit = {},
    val shortcutGating: DesktopShortcutGatingState = DesktopShortcutGatingState(),
    val onPreviewShortcutKeyEvent: ((KeyEvent) -> Boolean)? = null,
    val isTextInputFocused: () -> Boolean = { false },
    val hasOpenModal: () -> Boolean = { false },
    val hasOpenWorldOverlay: () -> Boolean = { false },
    val menuBarActivationNonce: Int = 0,
    val onReleaseMenuFocus: () -> Unit = {},
)

/**
 * Enumerates all canonical desktop floater definitions (non-`world_3d`, non-`bridgeExtra` entries
 * from [LpLayoutModel.REGISTRY]) followed by any open secondary inventory panels
 * (`inventory#2`..`inventory#4`) present in [layoutState], ordered by instance number.
 */
internal fun resolveDesktopFloaterDefinitions(
    layoutState: LpLayoutState? = null,
): List<LpPanelDef> {
    val staticDefs = LpLayoutModel.REGISTRY.filter { !it.bridgeExtra && it.id != "world_3d" }
    if (layoutState == null) return staticDefs
    val secondaryInventoryDefs = layoutState.panels
        .asSequence()
        .filter { (id, panelState) ->
            LpLayoutModel.isSecondaryInventoryPanelId(id) && panelState.open
        }
        .sortedBy { (id, _) -> LpLayoutModel.inventoryInstanceNumber(id) ?: Int.MAX_VALUE }
        .mapNotNull { (id, _) -> LpLayoutModel.def(id) }
        .toList()
    if (secondaryInventoryDefs.isEmpty()) return staticDefs
    return staticDefs + secondaryInventoryDefs
}

/**
 * Resolves the currently focused desktop floater ID from [layoutState] as the open,
 * non-minimized, non-`world_3d` desktop floater (including open secondary inventory windows)
 * with the highest `stackIndex`.
 */
internal fun resolveFocusedDesktopFloaterId(layoutState: LpLayoutState?): String? {
    if (layoutState == null) return null
    var topId: String? = null
    var topStack = Int.MIN_VALUE
    for (def in resolveDesktopFloaterDefinitions(layoutState)) {
        val panelState = layoutState.panels[def.id] ?: continue
        if (!panelState.open || panelState.minimised) continue
        if (panelState.stackIndex >= topStack) {
            topStack = panelState.stackIndex
            topId = def.id
        }
    }
    return topId
}

/**
 * Builds the desktop floater entries from [LpLayoutModel.REGISTRY] (all non-`world_3d`
 * design panels) plus any open secondary inventory panels (`inventory#2`..`inventory#4`)
 * merged with live [LpLayoutState.panels] open/minimized flags and `stackIndex`-derived focus state.
 */
internal fun buildDesktopFloatersFromLayout(
    layoutState: LpLayoutState? = null,
): List<DesktopFloaterEntry> {
    val definitions = resolveDesktopFloaterDefinitions(layoutState)
    val focusedFloaterId = resolveFocusedDesktopFloaterId(layoutState)
    return definitions.map { def ->
        val panelState = layoutState?.panels?.get(def.id)
        val isOpen = panelState?.open ?: def.defaultOpen
        val isMinimized = panelState?.minimised ?: false
        DesktopFloaterEntry(
            id = def.id,
            titleRes = desktopFloaterTitleRes(def.id).takeIf { it != 0 } ?: def.titleRes,
            shortcutLabel = DesktopShortcutCatalog.floaterShortcutLabel(def.id),
            isOpen = isOpen,
            isMinimized = isMinimized,
            isFocused = isOpen && !isMinimized && focusedFloaterId == def.id,
        )
    }
}

@StringRes
internal fun desktopFloaterTitleRes(floaterId: String): Int = when (floaterId) {
    "radar" -> R.string.shell_desktop_floater_radar
    "map" -> R.string.shell_desktop_floater_map
    "teleport" -> R.string.shell_desktop_floater_teleport
    "parcel" -> R.string.shell_desktop_floater_parcel
    "objects" -> R.string.shell_desktop_floater_objects
    "chat" -> R.string.shell_desktop_floater_chat
    "friends" -> R.string.shell_desktop_floater_friends
    "groups" -> R.string.shell_desktop_floater_groups
    "notices" -> R.string.shell_desktop_floater_notices
    "mute_list" -> R.string.shell_desktop_floater_mute_list
    "inventory" -> R.string.shell_desktop_floater_inventory
    "outfits" -> R.string.shell_desktop_floater_outfits
    "profile" -> R.string.shell_desktop_floater_profile
    "transactions" -> R.string.shell_desktop_floater_transactions
    "search" -> R.string.shell_desktop_floater_search
    "settings" -> R.string.shell_desktop_floater_settings
    "cache" -> R.string.shell_desktop_floater_cache
    "diagnostics" -> R.string.shell_desktop_floater_diagnostics
    "offline_grid" -> R.string.shell_desktop_floater_offline_grid
    "grid_console" -> R.string.shell_desktop_floater_grid_console
    else -> 0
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

internal fun resolveDesktopDockActiveIds(
    isFlying: Boolean,
    isSeated: Boolean,
    isGroundSitting: Boolean,
    aoEnabled: Boolean,
    miniMapVisible: Boolean,
    desktopModeEnabled: Boolean,
    desktopFloaters: List<DesktopFloaterEntry>,
    destination: NavDestination,
): Set<DesktopDockButtonId> = buildSet {
    if (isFlying) add(DesktopDockButtonId.FLY)
    if (isSeated || isGroundSitting) add(DesktopDockButtonId.SIT)
    if (aoEnabled) add(DesktopDockButtonId.AO)
    if (miniMapVisible) add(DesktopDockButtonId.MINI)
    val inventoryActive = if (desktopModeEnabled) {
        desktopFloaters.any { LpLayoutModel.isInventoryPanelId(it.id) && it.isVisibleInViewMenu }
    } else {
        destination == NavDestination.INVENTORY
    }
    if (inventoryActive) add(DesktopDockButtonId.INV)
    val mapActive = if (desktopModeEnabled) {
        desktopFloaters.any { it.id == "map" && it.isVisibleInViewMenu }
    } else {
        destination == NavDestination.MAP
    }
    if (mapActive) add(DesktopDockButtonId.MAP)
    val radarActive = if (desktopModeEnabled) {
        desktopFloaters.any { it.id == "radar" && it.isVisibleInViewMenu }
    } else {
        destination == NavDestination.RADAR
    }
    if (radarActive) add(DesktopDockButtonId.RADAR)
}

internal fun resolveDesktopDockAction(buttonId: DesktopDockButtonId): DesktopMenuAction = when (buttonId) {
    DesktopDockButtonId.FLY -> DesktopMenuAction.ToggleFly
    DesktopDockButtonId.SIT -> DesktopMenuAction.ToggleSit
    DesktopDockButtonId.SNAP -> DesktopMenuAction.TakeSnapshot
    DesktopDockButtonId.MINI -> DesktopMenuAction.ToggleMiniMap
    DesktopDockButtonId.INV -> DesktopMenuAction.ToggleFloater("inventory")
    DesktopDockButtonId.HOME -> DesktopMenuAction.TeleportHome
    DesktopDockButtonId.AO -> DesktopMenuAction.OpenAo
    DesktopDockButtonId.SUN -> DesktopMenuAction.OpenEnvironment
    DesktopDockButtonId.BUILD -> DesktopMenuAction.ToggleBuildTools
    DesktopDockButtonId.MAP -> DesktopMenuAction.ToggleWorldMap
    DesktopDockButtonId.RADAR -> DesktopMenuAction.ToggleFloater("radar")
    DesktopDockButtonId.VOICE -> DesktopMenuAction.OpenVoice
}

/**
 * Builds the 6 `FMENU` dropdown item lists with a dynamically populated 20-floater `View` menu.
 */
internal fun buildDesktopMenuItems(
    menuId: DesktopMenuId,
    floaters: List<DesktopFloaterEntry>,
    canUndo: Boolean = true,
    canRedo: Boolean = true,
): List<DesktopMenuItemSpec> = when (menuId) {
    DesktopMenuId.FILE -> listOf(
        desktopMenuItem(id = "file_upload", labelRes = R.string.shell_desktop_menu_item_file_upload, action = DesktopMenuAction.UploadAsset),
        desktopMenuItem(id = "file_snapshot", labelRes = R.string.shell_desktop_menu_item_file_snapshot, action = DesktopMenuAction.TakeSnapshot),
        DesktopMenuItemSpec(id = "file_sep_1", isSeparator = true),
        desktopMenuItem(id = "file_preferences", labelRes = R.string.shell_desktop_menu_item_file_preferences, action = DesktopMenuAction.OpenPreferences),
        desktopMenuItem(id = "file_appearance", labelRes = R.string.shell_desktop_menu_item_file_appearance, action = DesktopMenuAction.OpenAppearance),
        DesktopMenuItemSpec(id = "file_sep_2", isSeparator = true),
        desktopMenuItem(id = "file_logout", labelRes = R.string.shell_desktop_menu_item_file_logout, action = DesktopMenuAction.Logout),
    )

    DesktopMenuId.EDIT -> listOf(
        desktopMenuItem(
            id = "edit_undo",
            labelRes = R.string.shell_desktop_menu_item_edit_undo,
            action = DesktopMenuAction.Undo,
            enabled = canUndo,
        ),
        desktopMenuItem(
            id = "edit_redo",
            labelRes = R.string.shell_desktop_menu_item_edit_redo,
            action = DesktopMenuAction.Redo,
            enabled = canRedo,
        ),
        DesktopMenuItemSpec(id = "edit_sep_1", isSeparator = true),
        desktopMenuItem(id = "edit_profile", labelRes = R.string.shell_desktop_menu_item_edit_profile, action = DesktopMenuAction.OpenMyProfile),
        desktopMenuItem(id = "edit_outfits", labelRes = R.string.shell_desktop_menu_item_edit_outfits, action = DesktopMenuAction.OpenOutfits),
        desktopMenuItem(id = "edit_ao", labelRes = R.string.shell_desktop_menu_item_edit_ao, action = DesktopMenuAction.OpenAo),
        desktopMenuItem(id = "edit_gestures", labelRes = R.string.shell_desktop_menu_item_edit_gestures, action = DesktopMenuAction.OpenGestures),
    )

    DesktopMenuId.VIEW ->
        floaters
            .filterNot { LpLayoutModel.isSecondaryInventoryPanelId(it.id) }
            .map { floater ->
                DesktopMenuItemSpec(
                    id = "view_floater_${floater.id}",
                    labelRes = floater.titleRes,
                    shortcutLabel = floater.shortcutLabel,
                    checked = floater.isVisibleInViewMenu,
                    action = DesktopMenuAction.ToggleFloater(floater.id),
                )
            }

    DesktopMenuId.WORLD -> listOf(
        desktopMenuItem(id = "world_teleport_home", labelRes = R.string.shell_desktop_menu_item_world_teleport_home, action = DesktopMenuAction.TeleportHome),
        desktopMenuItem(id = "world_map", labelRes = R.string.shell_desktop_menu_item_world_map, action = DesktopMenuAction.ToggleWorldMap),
        desktopMenuItem(id = "world_minimap", labelRes = R.string.shell_desktop_menu_item_world_minimap, action = DesktopMenuAction.ToggleMiniMap),
        desktopMenuItem(id = "world_places", labelRes = R.string.shell_desktop_menu_item_world_places, action = DesktopMenuAction.OpenPlaces),
        DesktopMenuItemSpec(id = "world_sep_1", isSeparator = true),
        desktopMenuItem(id = "world_fly", labelRes = R.string.shell_desktop_menu_item_world_fly, action = DesktopMenuAction.ToggleFly),
        desktopMenuItem(id = "world_sit", labelRes = R.string.shell_desktop_menu_item_world_sit, action = DesktopMenuAction.ToggleSit),
        DesktopMenuItemSpec(id = "world_sep_2", isSeparator = true),
        desktopMenuItem(id = "world_environment", labelRes = R.string.shell_desktop_menu_item_world_environment, action = DesktopMenuAction.OpenEnvironment),
        desktopMenuItem(id = "world_parcel", labelRes = R.string.shell_desktop_menu_item_world_parcel, action = DesktopMenuAction.OpenParcel),
    )

    DesktopMenuId.BUILD -> listOf(
        desktopMenuItem(id = "build_tools", labelRes = R.string.shell_desktop_menu_item_build_tools, action = DesktopMenuAction.ToggleBuildTools),
        DesktopMenuItemSpec(id = "build_sep_1", isSeparator = true),
        desktopMenuItem(id = "build_focus", labelRes = R.string.shell_desktop_menu_item_build_focus, action = DesktopMenuAction.BuildModeFocus),
        desktopMenuItem(id = "build_move", labelRes = R.string.shell_desktop_menu_item_build_move, action = DesktopMenuAction.BuildModeMove),
        desktopMenuItem(id = "build_rotate", labelRes = R.string.shell_desktop_menu_item_build_rotate, action = DesktopMenuAction.BuildModeRotate),
        desktopMenuItem(id = "build_stretch", labelRes = R.string.shell_desktop_menu_item_build_stretch, action = DesktopMenuAction.BuildModeStretch),
        DesktopMenuItemSpec(id = "build_sep_2", isSeparator = true),
        desktopMenuItem(id = "build_script_debug", labelRes = R.string.shell_desktop_menu_item_build_script_debug, action = DesktopMenuAction.OpenScriptDebug),
        desktopMenuItem(id = "build_area_search", labelRes = R.string.shell_desktop_menu_item_build_area_search, action = DesktopMenuAction.OpenAreaSearch),
    )

    DesktopMenuId.HELP -> listOf(
        desktopMenuItem(id = "help_shortcuts", labelRes = R.string.shell_desktop_menu_item_help_shortcuts, action = DesktopMenuAction.ShowKeyboardShortcuts),
        desktopMenuItem(id = "help_diagnostics", labelRes = R.string.shell_desktop_menu_item_help_diagnostics, action = DesktopMenuAction.OpenDiagnostics),
        desktopMenuItem(id = "help_avatar_health", labelRes = R.string.shell_desktop_menu_item_help_avatar_health, action = DesktopMenuAction.OpenAvatarHealth),
        desktopMenuItem(id = "help_cache", labelRes = R.string.shell_desktop_menu_item_help_cache, action = DesktopMenuAction.OpenCache),
        DesktopMenuItemSpec(id = "help_sep_1", isSeparator = true),
        desktopMenuItem(id = "help_about", labelRes = R.string.shell_desktop_menu_item_help_about, action = DesktopMenuAction.OpenAbout),
    )
}

private fun desktopMenuItem(
    id: String,
    @StringRes labelRes: Int,
    action: DesktopMenuAction,
    enabled: Boolean = true,
): DesktopMenuItemSpec = DesktopMenuItemSpec(
    id = id,
    labelRes = labelRes,
    shortcutLabel = DesktopShortcutCatalog.shortcutLabelFor(action),
    enabled = enabled,
    action = action,
)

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
    val sound: UiInteractionSound? = null,
    val releaseFocus: Boolean = false,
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
        canUndo: Boolean = true,
        canRedo: Boolean = true,
    ): DesktopMenuNavigationState {
        val safeIndex = menuIndex.floorMod(menus.size)
        val menuId = menus[safeIndex]
        val items = buildDesktopMenuItems(menuId, floaters, canUndo = canUndo, canRedo = canRedo)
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
        canUndo: Boolean = true,
        canRedo: Boolean = true,
    ): DesktopMenuKeyResult {
        val openMenu = state.openMenu
        return if (openMenu == null) {
            handleHeaderKeyDown(state, key, floaters, canUndo = canUndo, canRedo = canRedo)
        } else {
            handleDropdownKeyDown(state, openMenu, key, floaters, canUndo = canUndo, canRedo = canRedo)
        }
    }

    private fun handleHeaderKeyDown(
        state: DesktopMenuNavigationState,
        key: Key,
        floaters: List<DesktopFloaterEntry>,
        canUndo: Boolean,
        canRedo: Boolean,
    ): DesktopMenuKeyResult = when (key) {
        Key.DirectionRight -> {
            val nextFocused = (state.focusedMenuIndex + 1).floorMod(menus.size)
            DesktopMenuKeyResult(
                state = state.copy(
                    focusedMenuIndex = nextFocused,
                    restoreFocusToMenuIndex = null,
                ),
                consumed = true,
                sound = if (nextFocused != state.focusedMenuIndex) UiInteractionSound.SELECTION_TICK else null,
            )
        }

        Key.DirectionLeft -> {
            val nextFocused = (state.focusedMenuIndex - 1).floorMod(menus.size)
            DesktopMenuKeyResult(
                state = state.copy(
                    focusedMenuIndex = nextFocused,
                    restoreFocusToMenuIndex = null,
                ),
                consumed = true,
                sound = if (nextFocused != state.focusedMenuIndex) UiInteractionSound.SELECTION_TICK else null,
            )
        }

        Key.MoveHome -> {
            val nextFocused = 0
            DesktopMenuKeyResult(
                state = state.copy(focusedMenuIndex = nextFocused, restoreFocusToMenuIndex = null),
                consumed = true,
                sound = if (nextFocused != state.focusedMenuIndex) UiInteractionSound.SELECTION_TICK else null,
            )
        }

        Key.MoveEnd -> {
            val nextFocused = menus.lastIndex
            DesktopMenuKeyResult(
                state = state.copy(focusedMenuIndex = nextFocused, restoreFocusToMenuIndex = null),
                consumed = true,
                sound = if (nextFocused != state.focusedMenuIndex) UiInteractionSound.SELECTION_TICK else null,
            )
        }

        Key.DirectionDown, Key.Enter, Key.NumPadEnter, Key.Spacebar -> DesktopMenuKeyResult(
            state = openMenu(state.focusedMenuIndex, floaters, focusLast = false, canUndo = canUndo, canRedo = canRedo),
            consumed = true,
            sound = UiInteractionSound.BUTTON_TAP,
        )

        Key.DirectionUp -> DesktopMenuKeyResult(
            state = openMenu(state.focusedMenuIndex, floaters, focusLast = true, canUndo = canUndo, canRedo = canRedo),
            consumed = true,
            sound = UiInteractionSound.BUTTON_TAP,
        )

        Key.Escape -> DesktopMenuKeyResult(
            state = closeMenu(state, restoreFocus = false),
            consumed = true,
            sound = null,
            releaseFocus = true,
        )

        else -> DesktopMenuKeyResult(state = state, consumed = false)
    }

    private fun handleDropdownKeyDown(
        state: DesktopMenuNavigationState,
        openMenu: DesktopMenuId,
        key: Key,
        floaters: List<DesktopFloaterEntry>,
        canUndo: Boolean,
        canRedo: Boolean,
    ): DesktopMenuKeyResult {
        val items = buildDesktopMenuItems(openMenu, floaters, canUndo = canUndo, canRedo = canRedo)
        return when (key) {
            Key.DirectionRight -> {
                val nextState = openMenu(
                    state.focusedMenuIndex + 1,
                    floaters,
                    focusLast = false,
                    canUndo = canUndo,
                    canRedo = canRedo,
                )
                DesktopMenuKeyResult(
                    state = nextState,
                    consumed = true,
                    sound = if (nextState.openMenu != state.openMenu) UiInteractionSound.BUTTON_TAP else null,
                )
            }

            Key.DirectionLeft -> {
                val nextState = openMenu(
                    state.focusedMenuIndex - 1,
                    floaters,
                    focusLast = false,
                    canUndo = canUndo,
                    canRedo = canRedo,
                )
                DesktopMenuKeyResult(
                    state = nextState,
                    consumed = true,
                    sound = if (nextState.openMenu != state.openMenu) UiInteractionSound.BUTTON_TAP else null,
                )
            }

            Key.DirectionDown -> {
                val nextItem = nextInteractiveIndex(items, state.activeItemIndex, step = 1)
                DesktopMenuKeyResult(
                    state = state.copy(activeItemIndex = nextItem),
                    consumed = true,
                    sound = if (nextItem != state.activeItemIndex) UiInteractionSound.SELECTION_TICK else null,
                )
            }

            Key.DirectionUp -> {
                val nextItem = nextInteractiveIndex(items, state.activeItemIndex, step = -1)
                DesktopMenuKeyResult(
                    state = state.copy(activeItemIndex = nextItem),
                    consumed = true,
                    sound = if (nextItem != state.activeItemIndex) UiInteractionSound.SELECTION_TICK else null,
                )
            }

            Key.MoveHome -> {
                val nextItem = firstInteractiveIndex(items)
                DesktopMenuKeyResult(
                    state = state.copy(activeItemIndex = nextItem),
                    consumed = true,
                    sound = if (nextItem != state.activeItemIndex) UiInteractionSound.SELECTION_TICK else null,
                )
            }

            Key.MoveEnd -> {
                val nextItem = lastInteractiveIndex(items)
                DesktopMenuKeyResult(
                    state = state.copy(activeItemIndex = nextItem),
                    consumed = true,
                    sound = if (nextItem != state.activeItemIndex) UiInteractionSound.SELECTION_TICK else null,
                )
            }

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
                sound = UiInteractionSound.DRAWER_CLOSE,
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
 * Single blocking predicate combining shell modal state and active world overlay state
 * (`host.worldInput.overlayOpen`) for global desktop shortcuts and `Ctrl+K` side-pane cycling.
 */
internal fun hasBlockingShortcutOverlay(
    hasOpenShellModal: Boolean,
    hasOpenWorldOverlay: Boolean,
): Boolean = hasOpenShellModal || hasOpenWorldOverlay

/**
 * Pure-Kotlin resolver mapping hardware keyboard shortcuts to [DesktopMenuAction]s for `Root.kt`.
 *
 * Strictly returns `null` while [textInputFocused] is true or [hasOpenModal] is true so typing
 * in chat fields, modal dialogs, or active world overlays is never intercepted.
 */
internal fun resolveDesktopShortcutAction(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    textInputFocused: Boolean,
    hasOpenModal: Boolean,
    isDesktopModeEnabled: Boolean = true,
): DesktopMenuAction? {
    if (type != KeyEventType.KeyDown || textInputFocused || hasOpenModal) return null
    val action = DesktopShortcutCatalog.resolveComposeAction(
        key = key,
        isCtrlPressed = isCtrlPressed,
        isShiftPressed = isShiftPressed,
        isAltPressed = isAltPressed,
    )
    if (action == DesktopMenuAction.FocusMenuBar && !isDesktopModeEnabled) return null
    return action
}

/**
 * Pure-Kotlin resolver for bubble-up hardware `Menu` (`KEYCODE_MENU`) key events at the
 * desktop shell root (`onKeyEvent`, NOT `onPreviewKeyEvent`) so child context and radial menu
 * handlers keep priority.
 */
internal fun shouldActivateDesktopMenuBarOnBubbleKeyEvent(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    gating: DesktopShortcutGatingState,
    isDesktopModeEnabled: Boolean,
): Boolean = isDesktopModeEnabled &&
    type == KeyEventType.KeyDown &&
    key == Key.Menu &&
    !isCtrlPressed &&
    !isShiftPressed &&
    !isAltPressed &&
    !gating.textInputFocused &&
    !gating.hasBlockingOverlay

internal fun KeyEvent.isUnmodifiedF10KeyDown(): Boolean = type == KeyEventType.KeyDown &&
    key == Key.F10 &&
    !isCtrlPressed &&
    !isShiftPressed &&
    !isAltPressed

/** Consumes an unmodified F10 down event, but invokes the menu toggle only for its first down. */
internal fun KeyEvent.consumeUnmodifiedF10KeyDown(onFirstKeyDown: () -> Unit): Boolean {
    if (!isUnmodifiedF10KeyDown()) return false
    if (nativeKeyEvent.repeatCount == 0) onFirstKeyDown()
    return true
}

internal fun dispatchRootBubbleKeyEvent(
    keyEvent: KeyEvent,
    textInputFocused: Boolean,
    hasOpenShellModal: Boolean,
    hasOpenWorldOverlay: Boolean,
    isDesktopModeEnabled: Boolean,
    performUiAudio: (UiInteractionSound) -> Unit,
    onActivateMenuBar: () -> Unit,
): Boolean {
    val gating = DesktopShortcutGatingState(
        textInputFocused = textInputFocused,
        hasOpenShellModal = hasOpenShellModal,
        hasOpenWorldOverlay = hasOpenWorldOverlay,
    )
    if (!shouldActivateDesktopMenuBarOnBubbleKeyEvent(
            key = keyEvent.key,
            type = keyEvent.type,
            isCtrlPressed = keyEvent.isCtrlPressed,
            isShiftPressed = keyEvent.isShiftPressed,
            isAltPressed = keyEvent.isAltPressed,
            gating = gating,
            isDesktopModeEnabled = isDesktopModeEnabled,
        )
    ) {
        return false
    }
    if (keyEvent.nativeKeyEvent.repeatCount == 0) {
        performUiAudio(UiInteractionSound.SELECTION_TICK)
        onActivateMenuBar()
    }
    return true
}

/**
 * Unified shell preview key-event resolver shared by `Root.kt` for persistent pane cycling
 * (`Ctrl+K`) and global desktop shortcuts, gated on combined shell modal, world overlay, and
 * text-input focus state in [gating].
 */
internal fun resolveShellPreviewShortcut(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    gating: DesktopShortcutGatingState,
    isPersistentRadarMapVisible: Boolean,
    isDesktopModeEnabled: Boolean = true,
): ShellPreviewShortcutOutcome? {
    val hasBlockingOverlay = gating.hasBlockingOverlay
    if (shouldCyclePersistentPaneOnKeyEvent(
            key = key,
            type = type,
            isCtrlPressed = isCtrlPressed,
            textInputFocused = gating.textInputFocused,
            hasOpenModal = hasBlockingOverlay,
            isPersistentRadarMapVisible = isPersistentRadarMapVisible,
        )
    ) {
        return ShellPreviewShortcutOutcome.CyclePersistentSidePane
    }
    val action = resolveDesktopShortcutAction(
        key = key,
        type = type,
        isCtrlPressed = isCtrlPressed,
        isShiftPressed = isShiftPressed,
        isAltPressed = isAltPressed,
        textInputFocused = gating.textInputFocused,
        hasOpenModal = hasBlockingOverlay,
        isDesktopModeEnabled = isDesktopModeEnabled,
    ) ?: return null
    return ShellPreviewShortcutOutcome.DispatchDesktopAction(action)
}

/**
 * Fallback shortcut resolver for [DesktopMenuButtonsRow] dropdowns when
 * [DesktopChromeState.onPreviewShortcutKeyEvent] is not supplied. Uses both
 * [DesktopChromeState.shortcutGating] and the live gating predicates on [desktopChrome]
 * instead of hardcoding `false`.
 */
internal fun resolveDesktopChromeFallbackShortcutAction(
    desktopChrome: DesktopChromeState,
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
): DesktopMenuAction? = resolveDesktopShortcutAction(
    key = key,
    type = type,
    isCtrlPressed = isCtrlPressed,
    isShiftPressed = isShiftPressed,
    isAltPressed = isAltPressed,
    textInputFocused = desktopChrome.shortcutGating.textInputFocused || desktopChrome.isTextInputFocused(),
    hasOpenModal = desktopChrome.shortcutGating.hasBlockingOverlay || hasBlockingShortcutOverlay(
        hasOpenShellModal = desktopChrome.hasOpenModal(),
        hasOpenWorldOverlay = desktopChrome.hasOpenWorldOverlay(),
    ),
    isDesktopModeEnabled = desktopChrome.enabled,
)

/**
 * Resolves the next (or previous, when [reverse] is true) open non-minimized desktop floater
 * panel ID in deterministic [resolveDesktopFloaterDefinitions] order (including open secondary
 * inventory floaters). Returns `null` when fewer than two open non-minimized floaters exist.
 */
internal fun resolveNextDesktopFloaterToFocus(
    layoutState: LpLayoutState,
    focusedFloaterId: String?,
    reverse: Boolean = false,
): String? {
    val openVisible = resolveDesktopFloaterDefinitions(layoutState).mapNotNull { def ->
        val panel = layoutState.panels[def.id] ?: return@mapNotNull null
        if (!panel.open || panel.minimised) return@mapNotNull null
        def.id to panel.stackIndex
    }
    if (openVisible.size < 2) return null
    val currentId = focusedFloaterId?.takeIf { id -> openVisible.any { it.first == id } }
        ?: openVisible.maxByOrNull { it.second }?.first
    val currentIndex = openVisible.indexOfFirst { it.first == currentId }
    if (currentIndex < 0) return openVisible.first().first
    val step = if (reverse) -1 else 1
    val nextIndex = (currentIndex + step + openVisible.size) % openVisible.size
    return openVisible[nextIndex].first
}

/**
 * Routes desktop taskbar quick-chat submissions through [dispatchChatOrSlashCommand] with
 * [LocalChatRange.SAY], preserving [SlashCommandDispatchResult.Ignored] when disconnected and
 * surfacing slash-command validation errors as [SlashCommandDispatchResult.Error] with
 * `clearInput = false`.
 */
internal fun dispatchDesktopNearbyChat(
    host: ViewerHost,
    raw: String,
    scope: CoroutineScope? = null,
    context: Context? = null,
): SlashCommandDispatchResult {
    if (host.session.state.value != ConnectionState.CONNECTED) {
        return SlashCommandDispatchResult.Ignored
    }
    val result = dispatchChatOrSlashCommand(
        host = host,
        raw = raw,
        range = LocalChatRange.SAY,
        scope = scope,
        context = context,
    )
    return finalizeDesktopNearbyChatResult(
        result = result,
        raw = raw,
        commandLineEnabled = host.chatBarCommandLineEnabled.value,
        context = context,
    )
}

internal fun dispatchDesktopNearbyChatResult(
    session: ViewerSession,
    raw: String,
    commandLineEnabled: Boolean = true,
    scope: CoroutineScope? = null,
    context: Context? = null,
    onSendChat: (text: String, chatType: Int, channel: Int) -> Unit = { text, chatType, channel ->
        session.sendChat(text = text, chatType = chatType, channel = channel)
    },
    onSetDrawDistance: (Float) -> Float = { WorldRenderOptimization.clampDrawDistance(it) },
): SlashCommandDispatchResult {
    if (session.state.value != ConnectionState.CONNECTED) {
        return SlashCommandDispatchResult.Ignored
    }
    val result = dispatchChatOrSlashCommandResult(
        session = session,
        raw = raw,
        range = LocalChatRange.SAY,
        scope = scope,
        context = context,
        commandLineEnabled = commandLineEnabled,
        onSendChat = onSendChat,
        onSetDrawDistance = onSetDrawDistance,
    )
    return finalizeDesktopNearbyChatResult(
        result = result,
        raw = raw,
        commandLineEnabled = commandLineEnabled,
        context = context,
    )
}

private fun finalizeDesktopNearbyChatResult(
    result: SlashCommandDispatchResult,
    raw: String,
    commandLineEnabled: Boolean,
    context: Context?,
): SlashCommandDispatchResult {
    if (result == SlashCommandDispatchResult.Ignored) {
        val validationError = validateSlashCommandError(
            raw = raw,
            range = LocalChatRange.SAY,
            commandLineEnabled = commandLineEnabled,
            context = context,
        )
        if (validationError != null) {
            return SlashCommandDispatchResult.Error(
                message = validationError,
                clearInput = false,
            )
        }
    }
    return result
}

internal fun handleDesktopFloatersDestinationSelection(
    tapped: NavDestination,
    currentDestination: NavDestination,
    isMoreModalOpen: Boolean,
    performUiAudio: (UiInteractionSound) -> Unit,
    performHaptic: (HapticEffect) -> Unit,
    onPinWorldDestination: () -> Unit,
    onOpenFloater: (String) -> Unit,
    onOpenMoreHubModal: () -> Unit,
    onDismissMoreModal: () -> Unit,
) {
    onPinWorldDestination()
    val floaterPanelId = tapped.toDesktopFloaterPanelId()
    when {
        tapped == NavDestination.MORE -> {
            if (isMoreModalOpen) {
                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                performHaptic(HapticEffect.SELECTION_TICK)
                onDismissMoreModal()
            } else {
                performHaptic(HapticEffect.SELECTION_TICK)
                onOpenMoreHubModal()
            }
        }

        floaterPanelId != null -> {
            performUiAudio(UiInteractionSound.TAB_SWITCH)
            performHaptic(HapticEffect.SELECTION_TICK)
            if (isMoreModalOpen) {
                onDismissMoreModal()
            }
            onOpenFloater(floaterPanelId)
        }

        else -> {
            if (isMoreModalOpen) {
                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                performHaptic(HapticEffect.SELECTION_TICK)
                onDismissMoreModal()
            } else if (currentDestination != NavDestination.WORLD) {
                performUiAudio(UiInteractionSound.TAB_SWITCH)
                performHaptic(HapticEffect.SELECTION_TICK)
            }
        }
    }
}
