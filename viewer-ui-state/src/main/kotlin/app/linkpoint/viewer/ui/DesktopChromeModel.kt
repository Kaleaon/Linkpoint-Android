package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpLayoutState
import app.linkpoint.viewer.layout.LpPanelDef
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.UiInteractionSound

/**
 * Top-level desktop menu identifiers matching `FMENU` in `linkpoint-design`.
 */
enum class DesktopMenuId(
    @param:StringRes val labelRes: Int,
    val testTagKey: String,
) {
    FILE(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_FILE), "file"),
    EDIT(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_EDIT), "edit"),
    VIEW(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_VIEW), "view"),
    WORLD(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_WORLD), "world"),
    AVATAR(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_AVATAR), "avatar"),
    BUILD(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_BUILD), "build"),
    HELP(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_HELP), "help"),
}

/**
 * Actions dispatched by [DesktopMenuBar] items and desktop keyboard shortcuts.
 */
sealed interface DesktopMenuAction {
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

    data object ForceAppearanceRebake : DesktopMenuAction
    data object ResetSkeleton : DesktopMenuAction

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
data class DesktopMenuItemSpec(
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
data class DesktopFloaterEntry(
    val id: String,
    @param:StringRes val titleRes: Int,
    val shortcutLabel: String? = null,
    val isOpen: Boolean = false,
    val isMinimized: Boolean = false,
    val isFocused: Boolean = false,
    val unreadCount: Int = 0,
    val canClose: Boolean = true,
    val canMinimise: Boolean = true,
) {
    /** Per linkpoint-design `MenuBar.jsx`, View checkmarks appear for floaters that are open and not minimized. */
    val isVisibleInViewMenu: Boolean
        get() = isOpen && !isMinimized

    /** Whether toggling this floater can hide it (either by closing or by minimising). */
    val canDismiss: Boolean
        get() = canClose || canMinimise
}

/**
 * Full 12-item `CBTN` desktop dock button palette from `linkpoint-design/docs/react/src/theme/constants.js`.
 */
enum class DesktopDockButtonId(
    val id: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val contentDescriptionRes: Int,
    val icon: ImageVector,
) {
    FLY(
        id = "fly",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_FLY),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_FLY_CD),
        icon = LinkpointIcons.Avatar.Fly,
    ),
    SIT(
        id = "sit",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_SIT),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_SIT_CD),
        icon = LinkpointIcons.Avatar.Sit,
    ),
    SNAP(
        id = "snap",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_SNAP),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_SNAP_CD),
        icon = LinkpointIcons.Media.CameraSnapshot,
    ),
    MINI(
        id = "mini",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_MINI),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_MINI_CD),
        icon = LinkpointIcons.Nav.WorldMap,
    ),
    INV(
        id = "inv",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_INV),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_INV_CD),
        icon = LinkpointIcons.Inventory.Object,
    ),
    HOME(
        id = "home",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_HOME),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_HOME_CD),
        icon = LinkpointIcons.World.ParcelHome,
    ),
    AO(
        id = "ao",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_AO),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_AO_CD),
        icon = LinkpointIcons.Avatar.Stand,
    ),
    SUN(
        id = "sun",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_SUN),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_SUN_CD),
        icon = LinkpointIcons.World.EnvironmentSun,
    ),
    BUILD(
        id = "build",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_BUILD),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_BUILD_CD),
        icon = LinkpointIcons.World.BuildTools,
    ),
    MAP(
        id = "map",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_MAP),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_MAP_CD),
        icon = LinkpointIcons.Nav.WorldMap,
    ),
    RADAR(
        id = "radar",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_RADAR),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_RADAR_CD),
        icon = LinkpointIcons.Nav.Radar,
    ),
    VOICE(
        id = "voice",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_VOICE),
        contentDescriptionRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_DOCK_VOICE_CD),
        icon = LinkpointIcons.Media.VoiceMic,
    ),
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
data class DesktopDockButtonState(
    val id: DesktopDockButtonId,
    val active: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * Shared blocking predicate combining shell-level modal state and active world overlay state
 * (`host.worldInput.overlayOpen`) for desktop shortcut resolution and persistent pane cycling.
 */
fun hasBlockingDesktopShortcutOverlay(
    hasOpenShellModal: Boolean,
    hasOpenWorldOverlay: Boolean,
): Boolean = hasOpenShellModal || hasOpenWorldOverlay

/**
 * Live gating state controlling whether global desktop shortcuts and persistent pane cycling
 * (`Ctrl+Shift+K`) are suppressed.
 */
@Immutable
data class DesktopShortcutGatingState(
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
 * (`Ctrl+Shift+K`) and global desktop shortcuts.
 */
sealed interface ShellPreviewShortcutOutcome {
    data object CyclePersistentSidePane : ShellPreviewShortcutOutcome

    data class DispatchDesktopAction(val action: DesktopMenuAction) : ShellPreviewShortcutOutcome
}

/**
 * Desktop menu bar, floater pill, quick-chat, camera HUD, and dock button state & callbacks
 * carried inside [ShellChromeState].
 */
@Immutable
data class DesktopChromeState(
    val enabled: Boolean = false,
    val floaters: List<DesktopFloaterEntry> = defaultDesktopFloaters(),
    val dockButtons: List<DesktopDockButtonState> = defaultDesktopDockButtons(),
    val camHudActive: Boolean = false,
    val canUndoBuild: Boolean = false,
    val canRedoBuild: Boolean = false,
    val isConnected: Boolean = true,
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
    val onFocusTopFloater: () -> Unit = {},
    val onReturnFocusToViewport: () -> Unit = {},
)

/**
 * Enumerates all canonical desktop floater definitions (non-`world_3d`, non-`bridgeExtra` entries
 * from [LpLayoutModel.REGISTRY]) followed by any open secondary inventory panels
 * (`inventory#2`..`inventory#4`) present in [layoutState], ordered by instance number.
 */
fun resolveDesktopFloaterDefinitions(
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
fun resolveFocusedDesktopFloaterId(layoutState: LpLayoutState?): String? {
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
 * Maps a desktop floater ID to its unread badge count from [destinationBadges], clamping negative
 * counts to `0`.
 */
fun resolveDesktopFloaterBadgeCount(
    floaterId: String,
    destinationBadges: Map<NavDestination, Int>,
): Int {
    val destination = when (floaterId) {
        "chat" -> NavDestination.CHAT
        "friends" -> NavDestination.FRIENDS
        "groups", "notices" -> NavDestination.GROUPS
        else -> return 0
    }
    return (destinationBadges[destination] ?: 0).coerceAtLeast(0)
}

/**
 * Builds the desktop floater entries from [LpLayoutModel.REGISTRY] (all non-`world_3d`
 * design panels) plus any open secondary inventory panels (`inventory#2`..`inventory#4`)
 * merged with live [LpLayoutState.panels] open/minimized flags and `stackIndex`-derived focus state.
 */
fun buildDesktopFloatersFromLayout(
    layoutState: LpLayoutState? = null,
    destinationBadges: Map<NavDestination, Int> = emptyMap(),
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
            unreadCount = resolveDesktopFloaterBadgeCount(def.id, destinationBadges),
            canClose = def.canClose,
            canMinimise = def.canMinimise,
        )
    }
}

@StringRes
fun desktopFloaterTitleRes(floaterId: String): Int = when (floaterId) {
    "radar" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_RADAR)
    "map" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_MAP)
    "teleport" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_TELEPORT)
    "parcel" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_PARCEL)
    "objects" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_OBJECTS)
    "chat" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_CHAT)
    "friends" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_FRIENDS)
    "groups" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_GROUPS)
    "notices" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_NOTICES)
    "mute_list" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_MUTE_LIST)
    "inventory" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_INVENTORY)
    "outfits" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_OUTFITS)
    "profile" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_PROFILE)
    "transactions" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_TRANSACTIONS)
    "search" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_SEARCH)
    "settings" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_SETTINGS)
    "cache" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_CACHE)
    "diagnostics" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_DIAGNOSTICS)
    "offline_grid" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_OFFLINE_GRID)
    "grid_console" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_FLOATER_GRID_CONSOLE)
    else -> 0
}

fun defaultDesktopFloaters(): List<DesktopFloaterEntry> = buildDesktopFloatersFromLayout()

fun defaultDesktopDockButtons(
    activeIds: Set<DesktopDockButtonId> = emptySet(),
    isConnected: Boolean = true,
): List<DesktopDockButtonState> = DesktopDockButtonId.DEFAULT_DOCK_IDS.map { id ->
    val requiresConnection = when (id) {
        DesktopDockButtonId.HOME,
        DesktopDockButtonId.FLY,
        DesktopDockButtonId.SIT,
        -> true

        else -> false
    }
    DesktopDockButtonState(
        id = id,
        active = id in activeIds,
        enabled = if (requiresConnection) isConnected else true,
    )
}

fun resolveDesktopDockActiveIds(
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
    val voiceActive = desktopModeEnabled && desktopFloaters.any { it.id == "voice" && it.isVisibleInViewMenu }
    if (voiceActive) add(DesktopDockButtonId.VOICE)
}

fun resolveDesktopDockAction(buttonId: DesktopDockButtonId): DesktopMenuAction = when (buttonId) {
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
 * Builds the 7 `FMENU` dropdown item lists with a dynamically populated 20-floater `View` menu.
 */
fun buildDesktopMenuItems(
    menuId: DesktopMenuId,
    floaters: List<DesktopFloaterEntry>,
    canUndo: Boolean = true,
    canRedo: Boolean = true,
    isConnected: Boolean = true,
): List<DesktopMenuItemSpec> = when (menuId) {
    DesktopMenuId.FILE -> listOf(
        desktopMenuItem(id = "file_upload", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_FILE_UPLOAD), action = DesktopMenuAction.UploadAsset),
        desktopMenuItem(id = "file_snapshot", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_FILE_SNAPSHOT), action = DesktopMenuAction.TakeSnapshot),
        DesktopMenuItemSpec(id = "file_sep_1", isSeparator = true),
        desktopMenuItem(id = "file_preferences", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_FILE_PREFERENCES), action = DesktopMenuAction.OpenPreferences),
        desktopMenuItem(id = "file_appearance", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_FILE_APPEARANCE), action = DesktopMenuAction.OpenAppearance),
        DesktopMenuItemSpec(id = "file_sep_2", isSeparator = true),
        desktopMenuItem(id = "file_logout", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_FILE_LOGOUT), action = DesktopMenuAction.Logout),
    )

    DesktopMenuId.EDIT -> listOf(
        desktopMenuItem(
            id = "edit_undo",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_UNDO),
            action = DesktopMenuAction.Undo,
            enabled = canUndo,
        ),
        desktopMenuItem(
            id = "edit_redo",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_REDO),
            action = DesktopMenuAction.Redo,
            enabled = canRedo,
        ),
        DesktopMenuItemSpec(id = "edit_sep_1", isSeparator = true),
        desktopMenuItem(id = "edit_profile", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_PROFILE), action = DesktopMenuAction.OpenMyProfile),
        desktopMenuItem(id = "edit_outfits", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_OUTFITS), action = DesktopMenuAction.OpenOutfits),
        desktopMenuItem(id = "edit_ao", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_AO), action = DesktopMenuAction.OpenAo),
        desktopMenuItem(id = "edit_gestures", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_EDIT_GESTURES), action = DesktopMenuAction.OpenGestures),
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
        desktopMenuItem(
            id = "world_teleport_home",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_TELEPORT_HOME),
            action = DesktopMenuAction.TeleportHome,
            enabled = isConnected,
        ),
        desktopMenuItem(id = "world_map", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_MAP), action = DesktopMenuAction.ToggleWorldMap),
        desktopMenuItem(id = "world_minimap", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_MINIMAP), action = DesktopMenuAction.ToggleMiniMap),
        desktopMenuItem(id = "world_places", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_PLACES), action = DesktopMenuAction.OpenPlaces),
        DesktopMenuItemSpec(id = "world_sep_1", isSeparator = true),
        desktopMenuItem(
            id = "world_fly",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_FLY),
            action = DesktopMenuAction.ToggleFly,
            enabled = isConnected,
        ),
        desktopMenuItem(
            id = "world_sit",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_SIT),
            action = DesktopMenuAction.ToggleSit,
            enabled = isConnected,
        ),
        DesktopMenuItemSpec(id = "world_sep_2", isSeparator = true),
        desktopMenuItem(id = "world_environment", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_ENVIRONMENT), action = DesktopMenuAction.OpenEnvironment),
        desktopMenuItem(id = "world_parcel", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_WORLD_PARCEL), action = DesktopMenuAction.OpenParcel),
    )

    DesktopMenuId.AVATAR -> listOf(
        desktopMenuItem(
            id = "avatar_appearance",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_AVATAR_APPEARANCE),
            action = DesktopMenuAction.OpenOutfits,
        ),
        desktopMenuItem(
            id = "avatar_force_rebake",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_AVATAR_FORCE_REBAKE),
            action = DesktopMenuAction.ForceAppearanceRebake,
            enabled = isConnected,
        ),
        desktopMenuItem(
            id = "avatar_reset_skeleton",
            labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_AVATAR_RESET_SKELETON),
            action = DesktopMenuAction.ResetSkeleton,
            enabled = isConnected,
        ),
    )

    DesktopMenuId.BUILD -> listOf(
        desktopMenuItem(id = "build_tools", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_TOOLS), action = DesktopMenuAction.ToggleBuildTools),
        DesktopMenuItemSpec(id = "build_sep_1", isSeparator = true),
        desktopMenuItem(id = "build_focus", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_FOCUS), action = DesktopMenuAction.BuildModeFocus),
        desktopMenuItem(id = "build_move", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_MOVE), action = DesktopMenuAction.BuildModeMove),
        desktopMenuItem(id = "build_rotate", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_ROTATE), action = DesktopMenuAction.BuildModeRotate),
        desktopMenuItem(id = "build_stretch", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_STRETCH), action = DesktopMenuAction.BuildModeStretch),
        DesktopMenuItemSpec(id = "build_sep_2", isSeparator = true),
        desktopMenuItem(id = "build_script_debug", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_SCRIPT_DEBUG), action = DesktopMenuAction.OpenScriptDebug),
        desktopMenuItem(id = "build_area_search", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_BUILD_AREA_SEARCH), action = DesktopMenuAction.OpenAreaSearch),
    )

    DesktopMenuId.HELP -> listOf(
        desktopMenuItem(id = "help_shortcuts", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_HELP_SHORTCUTS), action = DesktopMenuAction.ShowKeyboardShortcuts),
        desktopMenuItem(id = "help_diagnostics", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_HELP_DIAGNOSTICS), action = DesktopMenuAction.OpenDiagnostics),
        desktopMenuItem(id = "help_avatar_health", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_HELP_AVATAR_HEALTH), action = DesktopMenuAction.OpenAvatarHealth),
        desktopMenuItem(id = "help_cache", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_HELP_CACHE), action = DesktopMenuAction.OpenCache),
        DesktopMenuItemSpec(id = "help_sep_1", isSeparator = true),
        desktopMenuItem(id = "help_about", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_MENU_ITEM_HELP_ABOUT), action = DesktopMenuAction.OpenAbout),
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
data class DesktopMenuNavigationState(
    val focusedMenuIndex: Int = 0,
    val openMenu: DesktopMenuId? = null,
    val activeItemIndex: Int = -1,
    val restoreFocusToMenuIndex: Int? = null,
)

data class DesktopMenuKeyResult(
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
object DesktopMenuNavigationReducer {
    private val menus: List<DesktopMenuId> = DesktopMenuId.entries

    fun openMenu(
        menuIndex: Int,
        floaters: List<DesktopFloaterEntry>,
        focusLast: Boolean = false,
        canUndo: Boolean = true,
        canRedo: Boolean = true,
        isConnected: Boolean = true,
    ): DesktopMenuNavigationState {
        val safeIndex = menuIndex.floorMod(menus.size)
        val menuId = menus[safeIndex]
        val items = buildDesktopMenuItems(
            menuId,
            floaters,
            canUndo = canUndo,
            canRedo = canRedo,
            isConnected = isConnected,
        )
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

    fun onHeaderHover(
        state: DesktopMenuNavigationState,
        menuIndex: Int,
        floaters: List<DesktopFloaterEntry>,
        canUndo: Boolean = true,
        canRedo: Boolean = true,
        isConnected: Boolean = true,
    ): DesktopMenuNavigationState {
        if (state.openMenu == null) return state
        val safeIndex = menuIndex.floorMod(menus.size)
        if (state.openMenu == menus[safeIndex]) return state
        return openMenu(
            menuIndex = safeIndex,
            floaters = floaters,
            focusLast = false,
            canUndo = canUndo,
            canRedo = canRedo,
            isConnected = isConnected,
        )
    }

    fun onItemHover(
        state: DesktopMenuNavigationState,
        itemIndex: Int,
        items: List<DesktopMenuItemSpec>,
    ): DesktopMenuNavigationState {
        if (state.openMenu == null) return state
        val item = items.getOrNull(itemIndex) ?: return state
        if (!item.isInteractive || state.activeItemIndex == itemIndex) return state
        return state.copy(activeItemIndex = itemIndex)
    }

    fun onKeyDown(
        state: DesktopMenuNavigationState,
        key: Key,
        floaters: List<DesktopFloaterEntry>,
        canUndo: Boolean = true,
        canRedo: Boolean = true,
        isConnected: Boolean = true,
        isRtl: Boolean = false,
        isCtrlPressed: Boolean = false,
        isAltPressed: Boolean = false,
        isMetaPressed: Boolean = false,
        isShiftPressed: Boolean = false,
    ): DesktopMenuKeyResult {
        val openMenu = state.openMenu
        val allowShift = openMenu != null && key == Key.Tab
        if (isCtrlPressed || isAltPressed || isMetaPressed || (isShiftPressed && !allowShift)) {
            return DesktopMenuKeyResult(state = state, consumed = false)
        }
        return if (openMenu == null) {
            handleHeaderKeyDown(
                state,
                key,
                floaters,
                canUndo = canUndo,
                canRedo = canRedo,
                isConnected = isConnected,
                isRtl = isRtl,
            )
        } else {
            handleDropdownKeyDown(
                state,
                openMenu,
                key,
                floaters,
                canUndo = canUndo,
                canRedo = canRedo,
                isConnected = isConnected,
                isRtl = isRtl,
            )
        }
    }

    private fun handleHeaderKeyDown(
        state: DesktopMenuNavigationState,
        key: Key,
        floaters: List<DesktopFloaterEntry>,
        canUndo: Boolean,
        canRedo: Boolean,
        isConnected: Boolean,
        isRtl: Boolean,
    ): DesktopMenuKeyResult = when (key) {
        Key.DirectionRight -> {
            val step = if (isRtl) -1 else 1
            val nextFocused = (state.focusedMenuIndex + step).floorMod(menus.size)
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
            val step = if (isRtl) 1 else -1
            val nextFocused = (state.focusedMenuIndex + step).floorMod(menus.size)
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
            state = openMenu(
                state.focusedMenuIndex,
                floaters,
                focusLast = false,
                canUndo = canUndo,
                canRedo = canRedo,
                isConnected = isConnected,
            ),
            consumed = true,
            sound = UiInteractionSound.BUTTON_TAP,
        )

        Key.DirectionUp -> DesktopMenuKeyResult(
            state = openMenu(
                state.focusedMenuIndex,
                floaters,
                focusLast = true,
                canUndo = canUndo,
                canRedo = canRedo,
                isConnected = isConnected,
            ),
            consumed = true,
            sound = UiInteractionSound.BUTTON_TAP,
        )

        Key.Escape -> DesktopMenuKeyResult(
            state = closeMenu(state, restoreFocus = false),
            consumed = true,
            // ui-audio-quiet: Escape closes menu and releases focus without control activation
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
        isConnected: Boolean,
        isRtl: Boolean,
    ): DesktopMenuKeyResult {
        val items = buildDesktopMenuItems(
            openMenu,
            floaters,
            canUndo = canUndo,
            canRedo = canRedo,
            isConnected = isConnected,
        )
        return when (key) {
            Key.DirectionRight -> {
                val step = if (isRtl) -1 else 1
                val nextState = openMenu(
                    state.focusedMenuIndex + step,
                    floaters,
                    focusLast = false,
                    canUndo = canUndo,
                    canRedo = canRedo,
                    isConnected = isConnected,
                )
                DesktopMenuKeyResult(
                    state = nextState,
                    consumed = true,
                    sound = if (nextState.openMenu != state.openMenu) UiInteractionSound.BUTTON_TAP else null,
                )
            }

            Key.DirectionLeft -> {
                val step = if (isRtl) 1 else -1
                val nextState = openMenu(
                    state.focusedMenuIndex + step,
                    floaters,
                    focusLast = false,
                    canUndo = canUndo,
                    canRedo = canRedo,
                    isConnected = isConnected,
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
                        state = closeMenu(state, restoreFocus = false),
                        consumed = true,
                        invokedAction = item.action,
                        releaseFocus = true,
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

            Key.Tab -> DesktopMenuKeyResult(
                state = closeMenu(state, restoreFocus = false),
                consumed = true,
                sound = UiInteractionSound.DRAWER_CLOSE,
                releaseFocus = true,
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
 * Focus handoff policy after invoking a [DesktopMenuAction] from the desktop menu bar.
 */
enum class DesktopMenuFocusHandoff {
    /** Clear menu focus and return focus to the 3D world viewport. */
    RELEASE_TO_VIEWPORT,

    /** Move Compose focus out of the menu bar to the top visible desktop floater (or viewport if none). */
    FOCUS_TOP_FLOATER,

    /** Leave focus management to the target overlay, modal, or existing handler. */
    NONE,
}

/**
 * Classifies how Compose focus should be handed off after invoking [action] from the desktop menu
 * bar, distinguishing world commands (viewport focus), desktop floater actions (top floater focus),
 * and modal/overlay actions (no-op).
 */
fun resolveMenuFocusHandoff(
    action: DesktopMenuAction,
    floaters: List<DesktopFloaterEntry>,
    isDesktopFloatersMode: Boolean,
): DesktopMenuFocusHandoff = when (action) {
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
    DesktopMenuAction.ForceAppearanceRebake,
    DesktopMenuAction.ResetSkeleton,
    DesktopMenuAction.ToggleShowFriendsOnly,
    DesktopMenuAction.Logout,
    -> DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT

    is DesktopMenuAction.ToggleFloater ->
        if (!isDesktopFloatersMode) {
            DesktopMenuFocusHandoff.NONE
        } else if (floaters.any { it.id == action.floaterId && it.isVisibleInViewMenu && it.canDismiss }) {
            if (floaters.any { it.id != action.floaterId && it.isVisibleInViewMenu }) {
                DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER
            } else {
                DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT
            }
        } else {
            DesktopMenuFocusHandoff.NONE
        }

    DesktopMenuAction.ToggleWorldMap ->
        if (!isDesktopFloatersMode) {
            DesktopMenuFocusHandoff.NONE
        } else if (floaters.any { it.id == "map" && it.isVisibleInViewMenu }) {
            if (floaters.any { it.id != "map" && it.isVisibleInViewMenu }) {
                DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER
            } else {
                DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT
            }
        } else {
            DesktopMenuFocusHandoff.NONE
        }

    DesktopMenuAction.OpenVoice ->
        if (!isDesktopFloatersMode) {
            DesktopMenuFocusHandoff.NONE
        } else if (floaters.any { it.id == "voice" && it.isVisibleInViewMenu }) {
            if (floaters.any { it.id != "voice" && it.isVisibleInViewMenu }) {
                DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER
            } else {
                DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT
            }
        } else {
            DesktopMenuFocusHandoff.NONE
        }

    DesktopMenuAction.OpenPreferences,
    DesktopMenuAction.OpenMyProfile,
    DesktopMenuAction.OpenPlaces,
    DesktopMenuAction.OpenAreaSearch,
    DesktopMenuAction.OpenDiagnostics,
    DesktopMenuAction.OpenCache,
    DesktopMenuAction.OpenOutfits,
    DesktopMenuAction.OpenParcel,
    -> if (isDesktopFloatersMode) {
        DesktopMenuFocusHandoff.FOCUS_TOP_FLOATER
    } else {
        DesktopMenuFocusHandoff.NONE
    }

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
    -> DesktopMenuFocusHandoff.NONE
}

/**
 * Returns `true` when invoking [action] from the desktop menu bar should release menu focus
 * back to the 3D world viewport instead of leaving focus for a newly opened/focused floater,
 * modal dialog, or world tool overlay.
 */
fun shouldReleaseMenuFocusAfterAction(
    action: DesktopMenuAction,
    floaters: List<DesktopFloaterEntry>,
    isDesktopFloatersMode: Boolean,
): Boolean = resolveMenuFocusHandoff(
    action = action,
    floaters = floaters,
    isDesktopFloatersMode = isDesktopFloatersMode,
) == DesktopMenuFocusHandoff.RELEASE_TO_VIEWPORT

/**
 * Single blocking predicate combining shell modal state and active world overlay state
 * (`host.worldInput.overlayOpen`) for global desktop shortcuts and `Ctrl+Shift+K` side-pane cycling.
 */
fun hasBlockingShortcutOverlay(
    hasOpenShellModal: Boolean,
    hasOpenWorldOverlay: Boolean,
): Boolean = hasOpenShellModal || hasOpenWorldOverlay

/**
 * Pure-Kotlin resolver mapping hardware keyboard shortcuts to [DesktopMenuAction]s for `Root.kt`.
 *
 * Strictly returns `null` while [textInputFocused] is true or [hasOpenModal] is true so typing
 * in chat fields, modal dialogs, or active world overlays is never intercepted.
 */
fun resolveDesktopShortcutAction(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    textInputFocused: Boolean,
    hasOpenModal: Boolean,
    isDesktopModeEnabled: Boolean = true,
    isMetaPressed: Boolean = false,
): DesktopMenuAction? {
    if (type != KeyEventType.KeyDown || textInputFocused || hasOpenModal) return null
    val action = DesktopShortcutCatalog.resolveComposeAction(
        key = key,
        isCtrlPressed = isCtrlPressed,
        isShiftPressed = isShiftPressed,
        isAltPressed = isAltPressed,
        isMetaPressed = isMetaPressed,
    )
    if (action == DesktopMenuAction.FocusMenuBar && !isDesktopModeEnabled) return null
    return action
}

/**
 * Pure-Kotlin resolver for bubble-up hardware `Menu` (`KEYCODE_MENU`) key events at the
 * desktop shell root (`onKeyEvent`, NOT `onPreviewKeyEvent`) so child context and radial menu
 * handlers keep priority.
 */
fun shouldActivateDesktopMenuBarOnBubbleKeyEvent(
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

fun KeyEvent.isUnmodifiedF10KeyDown(): Boolean = type == KeyEventType.KeyDown &&
    key == Key.F10 &&
    !isCtrlPressed &&
    !isShiftPressed &&
    !isAltPressed

/** Consumes an unmodified F10 down event, but invokes the menu toggle only for its first down. */
fun KeyEvent.consumeUnmodifiedF10KeyDown(onFirstKeyDown: () -> Unit): Boolean {
    if (!isUnmodifiedF10KeyDown()) return false
    if (nativeKeyEvent.repeatCount == 0) onFirstKeyDown()
    return true
}

fun dispatchRootBubbleKeyEvent(
    keyEvent: KeyEvent,
    textInputFocused: Boolean,
    hasOpenShellModal: Boolean,
    hasOpenWorldOverlay: Boolean,
    isDesktopModeEnabled: Boolean,
    performUiAudio: (UiInteractionSound) -> Unit,
    onActivateMenuBar: () -> Unit,
    hasActiveTopOverlay: Boolean = false,
    onDismissTopOverlay: () -> Boolean = { false },
): Boolean = dispatchRootBubbleKeyEvent(
    key = keyEvent.key,
    type = keyEvent.type,
    isCtrlPressed = keyEvent.isCtrlPressed,
    isShiftPressed = keyEvent.isShiftPressed,
    isAltPressed = keyEvent.isAltPressed,
    textInputFocused = textInputFocused,
    hasOpenShellModal = hasOpenShellModal,
    hasOpenWorldOverlay = hasOpenWorldOverlay,
    isDesktopModeEnabled = isDesktopModeEnabled,
    performUiAudio = performUiAudio,
    onActivateMenuBar = onActivateMenuBar,
    isMetaPressed = keyEvent.isMetaPressed,
    repeatCount = keyEvent.nativeKeyEvent.repeatCount,
    hasActiveTopOverlay = hasActiveTopOverlay,
    onDismissTopOverlay = onDismissTopOverlay,
)

/**
 * Pure dispatcher for [Root]'s bubble-up `onKeyEvent` handler covering unhandled `Key.Escape`
 * top-overlay dismissal and hardware `Key.Menu` activation so focused descendants handle `Escape`
 * and context menus first.
 */
fun dispatchRootBubbleKeyEvent(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    textInputFocused: Boolean,
    hasOpenShellModal: Boolean,
    hasOpenWorldOverlay: Boolean,
    isDesktopModeEnabled: Boolean,
    performUiAudio: (UiInteractionSound) -> Unit,
    onActivateMenuBar: () -> Unit,
    isMetaPressed: Boolean = false,
    repeatCount: Int = 0,
    hasActiveTopOverlay: Boolean = false,
    onDismissTopOverlay: () -> Boolean = { false },
): Boolean {
    val gating = DesktopShortcutGatingState(
        textInputFocused = textInputFocused,
        hasOpenShellModal = hasOpenShellModal,
        hasOpenWorldOverlay = hasOpenWorldOverlay,
    )
    if (
        key == Key.Escape &&
        type == KeyEventType.KeyDown &&
        !isCtrlPressed &&
        !isShiftPressed &&
        !isAltPressed &&
        !isMetaPressed &&
        !gating.hasBlockingOverlay &&
        hasActiveTopOverlay
    ) {
        if (repeatCount > 0) return true
        val dismissed = onDismissTopOverlay()
        if (dismissed) {
            performUiAudio(UiInteractionSound.DRAWER_CLOSE)
        }
        return dismissed
    }
    if (!shouldActivateDesktopMenuBarOnBubbleKeyEvent(
            key = key,
            type = type,
            isCtrlPressed = isCtrlPressed,
            isShiftPressed = isShiftPressed,
            isAltPressed = isAltPressed,
            gating = gating,
            isDesktopModeEnabled = isDesktopModeEnabled,
        )
    ) {
        return false
    }
    if (repeatCount == 0) {
        performUiAudio(UiInteractionSound.SELECTION_TICK)
        onActivateMenuBar()
    }
    return true
}

/**
 * Unified shell preview key-event resolver shared by `Root.kt` for persistent pane cycling
 * (`Ctrl+Shift+K`) and global desktop shortcuts, gated on combined shell modal, world overlay, and
 * text-input focus state in [gating].
 */
fun resolveShellPreviewShortcut(
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    gating: DesktopShortcutGatingState,
    isPersistentRadarMapVisible: Boolean,
    isDesktopModeEnabled: Boolean = true,
    isMetaPressed: Boolean = false,
): ShellPreviewShortcutOutcome? {
    val hasBlockingOverlay = gating.hasBlockingOverlay
    if (shouldCyclePersistentPaneOnKeyEvent(
            key = key,
            type = type,
            isCtrlPressed = isCtrlPressed,
            isShiftPressed = isShiftPressed,
            isAltPressed = isAltPressed,
            textInputFocused = gating.textInputFocused,
            hasOpenModal = hasBlockingOverlay,
            isPersistentRadarMapVisible = isPersistentRadarMapVisible,
            isMetaPressed = isMetaPressed,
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
        isMetaPressed = isMetaPressed,
    ) ?: return null
    return ShellPreviewShortcutOutcome.DispatchDesktopAction(action)
}

/**
 * Fallback shortcut resolver for [DesktopMenuButtonsRow] dropdowns when
 * [DesktopChromeState.onPreviewShortcutKeyEvent] is not supplied. Uses both
 * [DesktopChromeState.shortcutGating] and the live gating predicates on [desktopChrome]
 * instead of hardcoding `false`.
 */
fun resolveDesktopChromeFallbackShortcutAction(
    desktopChrome: DesktopChromeState,
    key: Key,
    type: KeyEventType,
    isCtrlPressed: Boolean,
    isShiftPressed: Boolean,
    isAltPressed: Boolean,
    isMetaPressed: Boolean = false,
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
    isMetaPressed = isMetaPressed,
)

/**
 * Resolves the next (or previous, when [reverse] is true) open non-minimized desktop floater
 * panel ID in deterministic [resolveDesktopFloaterDefinitions] order (including open secondary
 * inventory floaters). When [focusedFloaterId] is `null` or does not refer to an open
 * non-minimized floater, falls back to [resolveFocusedDesktopFloaterId]. Returns `null` when
 * fewer than two open non-minimized floaters exist.
 */
fun resolveNextDesktopFloaterToFocus(
    layoutState: LpLayoutState,
    focusedFloaterId: String?,
    reverse: Boolean = false,
): String? {
    val openVisibleIds = resolveDesktopFloaterDefinitions(layoutState).mapNotNull { def ->
        val panel = layoutState.panels[def.id] ?: return@mapNotNull null
        if (!panel.open || panel.minimised) return@mapNotNull null
        def.id
    }
    if (openVisibleIds.size < 2) return null
    val currentId = focusedFloaterId?.takeIf { it in openVisibleIds }
        ?: resolveFocusedDesktopFloaterId(layoutState)
    val currentIndex = openVisibleIds.indexOf(currentId)
    if (currentIndex < 0) return openVisibleIds.first()
    val step = if (reverse) -1 else 1
    val nextIndex = (currentIndex + step + openVisibleIds.size) % openVisibleIds.size
    return openVisibleIds[nextIndex]
}

fun handleDesktopFloatersDestinationSelection(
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
