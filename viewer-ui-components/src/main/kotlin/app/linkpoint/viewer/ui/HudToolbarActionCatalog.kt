package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudToolbarActionCategory
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons

/**
 * Curated descriptor for a single customizable HUD toolbar button in [HudToolbarActionCatalog].
 */
data class HudToolbarActionSpec(
    val id: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val contentDescriptionRes: Int,
    val icon: ImageVector,
    val category: HudToolbarActionCategory,
    val worldTool: ActiveWorldTool? = null,
    val commandPaletteShortcutId: String? = null,
    val keywords: List<String> = emptyList(),
) {
    val isCoreAction: Boolean
        get() = category == HudToolbarActionCategory.CORE
}

/**
 * Live active-state indicators used to highlight toolbar buttons across Bottom, Left, and Right
 * HUD docks.
 */
data class HudToolbarActiveIndicators(
    val activeTool: ActiveWorldTool = ActiveWorldTool.NONE,
    val postureExpanded: Boolean = false,
    val camControlsExpanded: Boolean = false,
    val isSeated: Boolean = false,
    val isFlying: Boolean = false,
    val hasVisibleWornHuds: Boolean = false,
    val miniMapVisible: Boolean = false,
    val aoEnabled: Boolean = false,
    val poserEnabled: Boolean = false,
)

/**
 * Fail-closed catalog of curated HUD toolbar actions mapping every allowlisted
 * [HudToolbarActionIds] key to its localized label, TalkBack description, semantic
 * [LinkpointIcons] vector, category, and dispatch target ([ActiveWorldTool] or
 * `CommandPaletteRegistry` shortcut ID).
 */
object HudToolbarActionCatalog {
    val entries: List<HudToolbarActionSpec>
        get() = listOf(
            // ---- Core HUD actions (WorldCamFlyActionCluster) ----
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_POSTURE,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_posture", "Posture"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("world_posture_controls_cd", "Posture controls"),
                icon = LinkpointIcons.Avatar.Stand,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("posture", "stand", "jump", "crouch", "sit"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_CAM,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_cam", "Camera"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_cam", "Camera"),
                icon = LinkpointIcons.Media.Video,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("cam", "camera", "orbit", "mouselook"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_SIT,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_sit", "Sit"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_sit", "Sit"),
                icon = LinkpointIcons.Avatar.Sit,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("sit", "stand", "ground"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_FLY,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_fly", "Fly"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_fly", "Fly"),
                icon = LinkpointIcons.Avatar.Fly,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("fly", "flight", "hover"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_WORN_HUDS,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_worn_huds", "Worn HUDs"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_worn_huds", "Worn HUDs"),
                icon = LinkpointIcons.Layout.Layers,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("hud", "huds", "worn", "attachments"),
            ),
            // ---- Secondary world tools (ActiveWorldTool) ----
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_PHOTOTOOLS,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_phototools", "Phototools"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_phototools", "Phototools"),
                icon = LinkpointIcons.System.Sliders,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.PHOTOTOOLS,
                keywords = listOf("photo", "phototools", "dof", "postfx", "tone", "lighting"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_EEP,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_eep", "Environment"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_eep", "Environment"),
                icon = LinkpointIcons.World.EnvironmentSun,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.EEP_EDITOR,
                keywords = listOf("eep", "sky", "water", "environment", "lighting", "sun"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_POSER,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_poser", "Avatar Poser"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_poser", "Avatar Poser"),
                icon = LinkpointIcons.Avatar.Animation,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.POSER,
                keywords = listOf("poser", "pose", "bones", "skeleton"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_PLACES,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_places", "Places"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_places", "Places"),
                icon = LinkpointIcons.World.Compass,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.PLACES,
                keywords = listOf("places", "landmarks", "favorites", "teleport"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_OUTFITS,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_outfits", "Outfits"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_outfits", "Outfits"),
                icon = LinkpointIcons.Avatar.Outfit,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.OUTFITS,
                keywords = listOf("outfits", "clothes", "appearance", "wear"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_AO,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_ao", "Animation Override"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_ao", "Animation Override"),
                icon = LinkpointIcons.Avatar.Stand,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.AO,
                keywords = listOf("ao", "animation", "override"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_GESTURES,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_gestures", "Gestures"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_gestures", "Gestures"),
                icon = LinkpointIcons.Avatar.GestureHand,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.GESTURES,
                keywords = listOf("gestures", "emotes", "triggers"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_BUILD_STUDIO,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_build_studio", "Build Studio"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_build_studio", "Build Studio"),
                icon = LinkpointIcons.World.BuildTools,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.BUILD_STUDIO,
                keywords = listOf("build", "prim", "studio", "edit", "rez"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_TERRAIN,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_terrain", "Terrain"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_terrain", "Terrain"),
                icon = LinkpointIcons.World.GridNetwork,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.TERRAIN_SCULPT,
                keywords = listOf("terrain", "sculpt", "land", "terraform"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_SCRIPT_DEBUG,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_script_debug", "Script Debug"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_script_debug", "Script Debug"),
                icon = LinkpointIcons.Action.CodeScript,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.SCRIPT_DEBUG,
                keywords = listOf("script", "lsl", "debug", "errors"),
            ),
            // ---- Command Palette shortcuts ----
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_SNAPSHOT,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_snapshot", "Snapshot"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_snapshot", "Snapshot"),
                icon = LinkpointIcons.Media.CameraSnapshot,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_SNAPSHOT,
                keywords = listOf("snapshot", "screenshot", "photo", "capture"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_WORLD_MAP,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_world_map", "World Map"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_world_map", "World Map"),
                icon = LinkpointIcons.Nav.WorldMap,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_WORLD_MAP,
                keywords = listOf("world", "map", "region", "teleport"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_MINI_MAP,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_mini_map", "Mini-Map"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_mini_map", "Mini-Map"),
                icon = LinkpointIcons.World.LocationPlace,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_MINI_MAP,
                keywords = listOf("minimap", "mini-map", "radar", "map"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_INVENTORY,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_inventory", "Inventory"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_inventory", "Inventory"),
                icon = LinkpointIcons.Inventory.Folder,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_INVENTORY,
                keywords = listOf("inventory", "items", "folders", "bag"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_TELEPORT_HOME,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_teleport_home", "Teleport Home"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_teleport_home", "Teleport Home"),
                icon = LinkpointIcons.Nav.Home,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_TELEPORT_HOME,
                keywords = listOf("home", "teleport", "tp"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_FRIENDS,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_friends", "Friends"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_friends", "Friends"),
                icon = LinkpointIcons.Avatar.FriendOnline,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_FRIENDS,
                keywords = listOf("friends", "people", "contacts", "im"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_GROUPS,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_groups", "Groups"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_groups", "Groups"),
                icon = LinkpointIcons.Nav.FriendsGroups,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_GROUPS,
                keywords = listOf("groups", "group", "notices"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_RADAR,
                labelRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_radar", "Nearby Radar"),
                contentDescriptionRes = ViewerResourceBridge.stringResByName("hud_toolbar_action_radar", "Nearby Radar"),
                icon = LinkpointIcons.Nav.Radar,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_RADAR,
                keywords = listOf("radar", "nearby", "avatars", "scan"),
            ),
        )

    fun findById(actionId: String): HudToolbarActionSpec? {
        val canonical = HudToolbarActionIds.normalizeId(actionId) ?: return null
        return entries.firstOrNull { it.id == canonical }
    }

    fun isActionActive(
        actionId: String,
        indicators: HudToolbarActiveIndicators,
    ): Boolean {
        val spec = findById(actionId) ?: return false
        return when (spec.id) {
            HudToolbarActionIds.CORE_POSTURE -> indicators.postureExpanded
            HudToolbarActionIds.CORE_CAM -> indicators.camControlsExpanded
            HudToolbarActionIds.CORE_SIT -> indicators.isSeated
            HudToolbarActionIds.CORE_FLY -> indicators.isFlying
            HudToolbarActionIds.CORE_WORN_HUDS -> indicators.hasVisibleWornHuds
            HudToolbarActionIds.TOOL_AO -> indicators.activeTool == ActiveWorldTool.AO || indicators.aoEnabled
            HudToolbarActionIds.TOOL_POSER -> indicators.activeTool == ActiveWorldTool.POSER || indicators.poserEnabled
            HudToolbarActionIds.SHORTCUT_MINI_MAP -> indicators.miniMapVisible
            else -> spec.worldTool != null && indicators.activeTool == spec.worldTool
        }
    }

    fun filterAvailable(
        dockButtons: List<String>,
        query: String,
        labelProvider: (Int) -> String,
    ): List<HudToolbarActionSpec> {
        val activeSet = dockButtons.toSet()
        val trimmed = query.trim().lowercase()
        return entries.filter { spec ->
            if (spec.id in activeSet) return@filter false
            if (trimmed.isEmpty()) return@filter true
            val localizedLabel = labelProvider(spec.labelRes).lowercase()
            localizedLabel.contains(trimmed) ||
                spec.id.contains(trimmed) ||
                spec.keywords.any { it.contains(trimmed) }
        }
    }
}

/**
 * Dispatches a catalog toolbar action by reusing [ActiveWorldTool] and
 * [dispatchCommandPaletteShortcut] instead of duplicating navigation or tool routing.
 */
fun dispatchHudToolbarCatalogAction(
    actionId: String,
    host: ViewerHost,
    onOpenMoreDestination: (String) -> Unit,
    onOpenWorldMap: () -> Unit,
    onToggleWorldTool: (ActiveWorldTool) -> Unit,
    onToggleCameraControls: () -> Unit = {},
    onToggleFly: () -> Unit = {},
    onToggleSit: () -> Unit = {},
    onOpenHudMenu: () -> Unit = {},
    onTogglePosture: () -> Unit = {},
) {
    val spec = HudToolbarActionCatalog.findById(actionId) ?: return
    when {
        spec.id == HudToolbarActionIds.CORE_POSTURE -> onTogglePosture()

        spec.id == HudToolbarActionIds.CORE_CAM -> onToggleCameraControls()

        spec.id == HudToolbarActionIds.CORE_SIT -> onToggleSit()

        spec.id == HudToolbarActionIds.CORE_FLY -> onToggleFly()

        spec.id == HudToolbarActionIds.CORE_WORN_HUDS -> onOpenHudMenu()

        spec.worldTool != null -> onToggleWorldTool(spec.worldTool)

        spec.commandPaletteShortcutId != null -> dispatchCommandPaletteShortcut(
            actionId = spec.commandPaletteShortcutId,
            host = host,
            onOpenMoreDestination = onOpenMoreDestination,
            onOpenWorldMap = onOpenWorldMap,
            onOpenWorldTool = onToggleWorldTool,
        )
    }
}

/**
 * Dispatches a shortcut entry selected from `CommandPaletteSheet` onto [ViewerHost].
 */
fun dispatchCommandPaletteShortcut(
    actionId: String,
    host: ViewerHost,
    onOpenMoreDestination: (String) -> Unit,
    onOpenWorldMap: () -> Unit,
    onOpenWorldTool: (ActiveWorldTool) -> Unit,
) {
    when (actionId) {
        "take_snapshot" -> onOpenWorldTool(ActiveWorldTool.PHOTOTOOLS)

        "open_preferences" -> onOpenMoreDestination("SETTINGS")

        "open_appearance" -> onOpenMoreDestination("THEME_STUDIO")

        "teleport_home" -> {
            val disconnectedMsg = host.cacheOperationMessage(
                app.linkpoint.viewer.host.ViewerResourceBridge.stringResByName(
                    "shell_reconnecting_action_unavailable",
                    "Reconnecting — action unavailable until connected.",
                ),
            )
            val _ = runConnectedSessionAction(
                session = host.session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { message ->
                    host.session.postErrorNotice(message)
                },
            ) {
                host.session.teleportHome()
            }
        }

        "toggle_world_map" -> onOpenWorldMap()

        "toggle_mini_map" -> host.setMiniMapVisible(!host.miniMapState.value.visible)

        "open_places" -> onOpenWorldTool(ActiveWorldTool.PLACES)

        "open_inventory" -> onOpenMoreDestination("INVENTORY")

        "open_outfits" -> onOpenWorldTool(ActiveWorldTool.OUTFITS)

        "open_friends" -> {
            val _ = host.requestAppNavigation(tab = "PEOPLE")
        }

        "open_groups" -> onOpenMoreDestination("GROUPS")

        "open_radar" -> {
            val _ = host.requestAppNavigation(tab = "RADAR")
        }

        "open_gestures" -> onOpenWorldTool(ActiveWorldTool.GESTURES)

        "toggle_build_tools" -> onOpenWorldTool(ActiveWorldTool.BUILD_STUDIO)
    }
}
