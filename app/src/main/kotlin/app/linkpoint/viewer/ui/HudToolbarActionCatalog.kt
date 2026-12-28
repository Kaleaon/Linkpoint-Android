package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudToolbarActionCategory
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.theme.LinkpointIcons

/**
 * Curated descriptor for a single customizable HUD toolbar button in [HudToolbarActionCatalog].
 */
internal data class HudToolbarActionSpec(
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
internal data class HudToolbarActiveIndicators(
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
internal object HudToolbarActionCatalog {
    val entries: List<HudToolbarActionSpec>
        get() = listOf(
            // ---- Core HUD actions (WorldCamFlyActionCluster) ----
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_POSTURE,
                labelRes = R.string.hud_toolbar_action_posture,
                contentDescriptionRes = R.string.world_posture_controls_cd,
                icon = LinkpointIcons.Avatar.Stand,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("posture", "stand", "jump", "crouch", "sit"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_CAM,
                labelRes = R.string.hud_toolbar_action_cam,
                contentDescriptionRes = R.string.hud_toolbar_action_cam,
                icon = LinkpointIcons.Media.Video,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("cam", "camera", "orbit", "mouselook"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_SIT,
                labelRes = R.string.hud_toolbar_action_sit,
                contentDescriptionRes = R.string.hud_toolbar_action_sit,
                icon = LinkpointIcons.Avatar.Sit,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("sit", "stand", "ground"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_FLY,
                labelRes = R.string.hud_toolbar_action_fly,
                contentDescriptionRes = R.string.hud_toolbar_action_fly,
                icon = LinkpointIcons.Avatar.Fly,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("fly", "flight", "hover"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.CORE_WORN_HUDS,
                labelRes = R.string.hud_toolbar_action_worn_huds,
                contentDescriptionRes = R.string.hud_toolbar_action_worn_huds,
                icon = LinkpointIcons.Layout.Layers,
                category = HudToolbarActionCategory.CORE,
                keywords = listOf("hud", "huds", "worn", "attachments"),
            ),
            // ---- Secondary world tools (ActiveWorldTool) ----
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_PHOTOTOOLS,
                labelRes = R.string.hud_toolbar_action_phototools,
                contentDescriptionRes = R.string.hud_toolbar_action_phototools,
                icon = LinkpointIcons.System.Sliders,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.PHOTOTOOLS,
                keywords = listOf("photo", "phototools", "dof", "postfx", "tone", "lighting"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_EEP,
                labelRes = R.string.hud_toolbar_action_eep,
                contentDescriptionRes = R.string.hud_toolbar_action_eep,
                icon = LinkpointIcons.World.EnvironmentSun,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.EEP_EDITOR,
                keywords = listOf("eep", "sky", "water", "environment", "lighting", "sun"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_POSER,
                labelRes = R.string.hud_toolbar_action_poser,
                contentDescriptionRes = R.string.hud_toolbar_action_poser,
                icon = LinkpointIcons.Avatar.Animation,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.POSER,
                keywords = listOf("poser", "pose", "bones", "skeleton"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_PLACES,
                labelRes = R.string.hud_toolbar_action_places,
                contentDescriptionRes = R.string.hud_toolbar_action_places,
                icon = LinkpointIcons.World.Compass,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.PLACES,
                keywords = listOf("places", "landmarks", "favorites", "teleport"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_OUTFITS,
                labelRes = R.string.hud_toolbar_action_outfits,
                contentDescriptionRes = R.string.hud_toolbar_action_outfits,
                icon = LinkpointIcons.Avatar.Outfit,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.OUTFITS,
                keywords = listOf("outfits", "clothes", "appearance", "wear"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_AO,
                labelRes = R.string.hud_toolbar_action_ao,
                contentDescriptionRes = R.string.hud_toolbar_action_ao,
                icon = LinkpointIcons.Avatar.Stand,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.AO,
                keywords = listOf("ao", "animation", "override"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_GESTURES,
                labelRes = R.string.hud_toolbar_action_gestures,
                contentDescriptionRes = R.string.hud_toolbar_action_gestures,
                icon = LinkpointIcons.Avatar.GestureHand,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.GESTURES,
                keywords = listOf("gestures", "emotes", "triggers"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_BUILD_STUDIO,
                labelRes = R.string.hud_toolbar_action_build_studio,
                contentDescriptionRes = R.string.hud_toolbar_action_build_studio,
                icon = LinkpointIcons.World.BuildTools,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.BUILD_STUDIO,
                keywords = listOf("build", "prim", "studio", "edit", "rez"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_TERRAIN,
                labelRes = R.string.hud_toolbar_action_terrain,
                contentDescriptionRes = R.string.hud_toolbar_action_terrain,
                icon = LinkpointIcons.World.GridNetwork,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.TERRAIN_SCULPT,
                keywords = listOf("terrain", "sculpt", "land", "terraform"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.TOOL_SCRIPT_DEBUG,
                labelRes = R.string.hud_toolbar_action_script_debug,
                contentDescriptionRes = R.string.hud_toolbar_action_script_debug,
                icon = LinkpointIcons.Action.CodeScript,
                category = HudToolbarActionCategory.TOOLS,
                worldTool = ActiveWorldTool.SCRIPT_DEBUG,
                keywords = listOf("script", "lsl", "debug", "errors"),
            ),
            // ---- Command Palette shortcuts ----
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_SNAPSHOT,
                labelRes = R.string.hud_toolbar_action_snapshot,
                contentDescriptionRes = R.string.hud_toolbar_action_snapshot,
                icon = LinkpointIcons.Media.CameraSnapshot,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_SNAPSHOT,
                keywords = listOf("snapshot", "screenshot", "photo", "capture"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_WORLD_MAP,
                labelRes = R.string.hud_toolbar_action_world_map,
                contentDescriptionRes = R.string.hud_toolbar_action_world_map,
                icon = LinkpointIcons.Nav.WorldMap,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_WORLD_MAP,
                keywords = listOf("world", "map", "region", "teleport"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_MINI_MAP,
                labelRes = R.string.hud_toolbar_action_mini_map,
                contentDescriptionRes = R.string.hud_toolbar_action_mini_map,
                icon = LinkpointIcons.World.LocationPlace,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_MINI_MAP,
                keywords = listOf("minimap", "mini-map", "radar", "map"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_INVENTORY,
                labelRes = R.string.hud_toolbar_action_inventory,
                contentDescriptionRes = R.string.hud_toolbar_action_inventory,
                icon = LinkpointIcons.Inventory.Folder,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_INVENTORY,
                keywords = listOf("inventory", "items", "folders", "bag"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_TELEPORT_HOME,
                labelRes = R.string.hud_toolbar_action_teleport_home,
                contentDescriptionRes = R.string.hud_toolbar_action_teleport_home,
                icon = LinkpointIcons.Nav.Home,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_TELEPORT_HOME,
                keywords = listOf("home", "teleport", "tp"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_FRIENDS,
                labelRes = R.string.hud_toolbar_action_friends,
                contentDescriptionRes = R.string.hud_toolbar_action_friends,
                icon = LinkpointIcons.Avatar.FriendOnline,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_FRIENDS,
                keywords = listOf("friends", "people", "contacts", "im"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_GROUPS,
                labelRes = R.string.hud_toolbar_action_groups,
                contentDescriptionRes = R.string.hud_toolbar_action_groups,
                icon = LinkpointIcons.Nav.FriendsGroups,
                category = HudToolbarActionCategory.SHORTCUTS,
                commandPaletteShortcutId = HudToolbarActionIds.SHORTCUT_GROUPS,
                keywords = listOf("groups", "group", "notices"),
            ),
            HudToolbarActionSpec(
                id = HudToolbarActionIds.SHORTCUT_RADAR,
                labelRes = R.string.hud_toolbar_action_radar,
                contentDescriptionRes = R.string.hud_toolbar_action_radar,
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
internal fun dispatchHudToolbarCatalogAction(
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
