package app.linkpoint.core.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

/**
 * Filter categories displayed in the in-app Command Palette sheet.
 */
enum class CommandPaletteCategory {
    ALL,
    ROUTINES,
    CAMERA_AND_SKY,
    NAVIGATION,
    SOCIAL,
    SETTINGS,
}

/**
 * Input widget kind for an editable parameter chip in the Command Palette.
 */
enum class CommandSlotKind {
    CHOICE,
    TEXT,
    BOOLEAN,
    NUMBER,
}

/**
 * Selectable option for a [CommandSlotKind.CHOICE] parameter chip.
 */
data class CommandSlotOption(
    val value: String,
    val label: String,
)

/**
 * Schema metadata describing an editable parameter chip for a command entry.
 */
data class CommandSlotSpec(
    val key: String,
    val label: String,
    val required: Boolean = false,
    val kind: CommandSlotKind = CommandSlotKind.TEXT,
    val options: List<CommandSlotOption> = emptyList(),
    val defaultValue: String? = null,
    val placeholder: String? = null,
)

/**
 * Platform-neutral descriptor for a core `DesktopShortcutCatalog` action indexed by
 * [CommandPaletteRegistry].
 */
data class CommandShortcutDescriptor(
    val actionId: String,
    val title: String,
    val description: String,
    val category: CommandPaletteCategory,
    val shortcutLabel: String? = null,
    val keywords: List<String> = emptyList(),
)

/**
 * Execution target kind for a [CommandPaletteEntry].
 */
sealed interface CommandEntryKind {
    data class McpTool(val tool: McpToolDefinition) : CommandEntryKind

    data class Routine(val routine: QuickRoutine) : CommandEntryKind

    data class Shortcut(
        val actionId: String,
        val shortcutLabel: String? = null,
    ) : CommandEntryKind
}

/**
 * Single searchable action in the Command Palette registry.
 */
data class CommandPaletteEntry(
    val id: String,
    val title: String,
    val description: String,
    val category: CommandPaletteCategory,
    val kind: CommandEntryKind,
    val keywords: List<String> = emptyList(),
    val slots: List<CommandSlotSpec> = emptyList(),
    val requireConfirmationFloor: Boolean = false,
    val shortcutLabel: String? = null,
) {
    val mcpToolName: String?
        get() = (kind as? CommandEntryKind.McpTool)?.tool?.name
}

/**
 * Ranked match produced by [CommandPaletteMatcher.search].
 */
data class CommandPaletteMatch(
    val entry: CommandPaletteEntry,
    val score: Int,
    val extractedArgs: Map<String, String> = emptyMap(),
    val matchedSynonyms: List<String> = emptyList(),
)

/**
 * Pure-JVM MRU history tracker for the Command Palette's Recent section (capped at [maxEntries]).
 */
object CommandPaletteHistory {
    const val MAX_RECENT: Int = 5

    fun record(
        current: List<String>,
        commandId: String,
        maxEntries: Int = MAX_RECENT,
    ): List<String> {
        val clean = commandId.trim()
        if (clean.isEmpty() || maxEntries <= 0) return current.take(maxEntries.coerceAtLeast(0))
        return buildList(maxEntries) {
            add(clean)
            for (existing in current) {
                if (size >= maxEntries) break
                if (existing != clean) add(existing)
            }
        }
    }
}

/**
 * Pure-JVM registry indexing all 42 [McpCatalog.TOOLS], all built-in and custom [QuickRoutine]
 * workflows, and core `DesktopShortcutCatalog` actions with stable semantic IDs.
 */
object CommandPaletteRegistry {
    const val CLIENT_NAME: String = "Command Palette"

    val DEFAULT_SHORTCUTS: List<CommandShortcutDescriptor> = listOf(
        CommandShortcutDescriptor(
            actionId = "take_snapshot",
            title = "Take Snapshot",
            description = "Open Phototools to capture a 3D viewport snapshot",
            category = CommandPaletteCategory.CAMERA_AND_SKY,
            shortcutLabel = "Ctrl+Shift+S",
            keywords = listOf("photo", "screenshot", "picture", "camera", "capture"),
        ),
        CommandShortcutDescriptor(
            actionId = "open_preferences",
            title = "Open Preferences",
            description = "Open viewer settings and preferences",
            category = CommandPaletteCategory.SETTINGS,
            shortcutLabel = "Ctrl+P",
            keywords = listOf("settings", "config", "options", "prefs"),
        ),
        CommandShortcutDescriptor(
            actionId = "open_appearance",
            title = "Theme Studio",
            description = "Customize Linkpoint visual theme and layout pack",
            category = CommandPaletteCategory.SETTINGS,
            shortcutLabel = "Ctrl+Shift+T",
            keywords = listOf("theme", "palette", "skin", "layout", "appearance"),
        ),
        CommandShortcutDescriptor(
            actionId = "teleport_home",
            title = "Teleport Home",
            description = "Teleport directly to your saved Home location",
            category = CommandPaletteCategory.NAVIGATION,
            shortcutLabel = "Ctrl+Shift+H",
            keywords = listOf("home", "tp", "teleport", "return"),
        ),
        CommandShortcutDescriptor(
            actionId = "toggle_world_map",
            title = "World Map",
            description = "Open the grid-wide World Map",
            category = CommandPaletteCategory.NAVIGATION,
            shortcutLabel = "Ctrl+M",
            keywords = listOf("map", "world", "region", "teleport", "search"),
        ),
        CommandShortcutDescriptor(
            actionId = "toggle_mini_map",
            title = "Toggle Mini-Map",
            description = "Show or hide the 3D viewport radar mini-map",
            category = CommandPaletteCategory.NAVIGATION,
            shortcutLabel = "Ctrl+Shift+M",
            keywords = listOf("minimap", "radar", "map", "hud"),
        ),
        CommandShortcutDescriptor(
            actionId = "open_places",
            title = "Places & Landmarks",
            description = "Open saved landmarks, favorites, and teleport history",
            category = CommandPaletteCategory.NAVIGATION,
            shortcutLabel = "Ctrl+L",
            keywords = listOf("landmarks", "places", "favorites", "history", "tp"),
        ),
        CommandShortcutDescriptor(
            actionId = "open_inventory",
            title = "Inventory",
            description = "Open your Second Life inventory folders and items",
            category = CommandPaletteCategory.SOCIAL,
            shortcutLabel = "Ctrl+I",
            keywords = listOf("inventory", "inv", "items", "objects", "folders"),
        ),
        CommandShortcutDescriptor(
            actionId = "open_outfits",
            title = "Outfits & Appearance",
            description = "Switch saved avatar outfits and attachments",
            category = CommandPaletteCategory.SOCIAL,
            shortcutLabel = "Ctrl+O",
            keywords = listOf("outfits", "clothes", "wear", "appearance", "avatar"),
        ),
        CommandShortcutDescriptor(
            actionId = "open_friends",
            title = "Friends",
            description = "View online friends and send instant messages",
            category = CommandPaletteCategory.SOCIAL,
            shortcutLabel = "Ctrl+Shift+F",
            keywords = listOf("friends", "contacts", "people", "im", "online"),
        ),
        CommandShortcutDescriptor(
            actionId = "open_groups",
            title = "Groups",
            description = "Open your Second Life groups and group chat",
            category = CommandPaletteCategory.SOCIAL,
            shortcutLabel = "Ctrl+Shift+G",
            keywords = listOf("groups", "group chat", "notices", "tags"),
        ),
        CommandShortcutDescriptor(
            actionId = "open_radar",
            title = "Nearby Radar",
            description = "Inspect nearby residents and distances",
            category = CommandPaletteCategory.SOCIAL,
            shortcutLabel = "Ctrl+Shift+R",
            keywords = listOf("radar", "nearby", "avatars", "people"),
        ),
        CommandShortcutDescriptor(
            actionId = "open_gestures",
            title = "Gestures",
            description = "Trigger avatar gestures and chat animations",
            category = CommandPaletteCategory.SOCIAL,
            shortcutLabel = "Ctrl+G",
            keywords = listOf("gestures", "emotes", "animations", "chat"),
        ),
        CommandShortcutDescriptor(
            actionId = "toggle_build_tools",
            title = "Build Tools",
            description = "Open Build Studio to create or edit objects",
            category = CommandPaletteCategory.SETTINGS,
            shortcutLabel = "Ctrl+B",
            keywords = listOf("build", "prim", "edit", "studio", "create"),
        ),
    )

    fun toolEntryId(toolName: String): String = "tool:$toolName"

    fun routineEntryId(routineId: String): String = "routine:$routineId"

    fun shortcutEntryId(actionId: String): String = "shortcut:$actionId"

    fun buildEntries(
        tools: List<McpToolDefinition> = McpCatalog.TOOLS,
        routines: List<QuickRoutine> = BuiltInRoutines.ALL,
        shortcuts: List<CommandShortcutDescriptor> = DEFAULT_SHORTCUTS,
    ): List<CommandPaletteEntry> {
        val result = ArrayList<CommandPaletteEntry>(tools.size + routines.size + shortcuts.size)

        for (routine in routines) {
            result += CommandPaletteEntry(
                id = routineEntryId(routine.id),
                title = routine.name,
                description = routine.summary,
                category = CommandPaletteCategory.ROUTINES,
                kind = CommandEntryKind.Routine(routine),
                keywords = routineKeywords(routine),
            )
        }

        for (tool in tools) {
            result += CommandPaletteEntry(
                id = toolEntryId(tool.name),
                title = tool.title,
                description = tool.description,
                category = categoryForTool(tool),
                kind = CommandEntryKind.McpTool(tool),
                keywords = toolKeywords(tool),
                slots = CommandSlotExtractor.slotsForTool(tool),
                requireConfirmationFloor = tool.requireConfirmationFloor,
            )
        }

        for (shortcut in shortcuts) {
            result += CommandPaletteEntry(
                id = shortcutEntryId(shortcut.actionId),
                title = shortcut.title,
                description = shortcut.description,
                category = shortcut.category,
                kind = CommandEntryKind.Shortcut(shortcut.actionId, shortcut.shortcutLabel),
                keywords = shortcut.keywords,
                shortcutLabel = shortcut.shortcutLabel,
            )
        }

        return result
    }

    internal fun categoryForTool(tool: McpToolDefinition): CommandPaletteCategory = when (tool.name) {
        "set_camera_preset",
        "get_camera_and_weather",
        "set_weather",
        "set_eep_environment",
        "set_cinematic_look",
        -> CommandPaletteCategory.CAMERA_AND_SKY

        "get_nearby_avatars",
        "get_recent_chat",
        "get_social_summary",
        "get_inventory_summary",
        -> CommandPaletteCategory.SOCIAL

        "search_scene_objects",
        "get_avatar_status",
        -> CommandPaletteCategory.NAVIGATION

        else -> when (tool.category) {
            McpToolCategory.CREATIVE -> CommandPaletteCategory.CAMERA_AND_SKY

            McpToolCategory.NAVIGATION -> CommandPaletteCategory.NAVIGATION

            McpToolCategory.SOCIAL -> CommandPaletteCategory.SOCIAL

            McpToolCategory.READ_ONLY,
            McpToolCategory.APP_CONTROL,
            McpToolCategory.TESTING,
            McpToolCategory.WORLD_BUILD,
            -> CommandPaletteCategory.SETTINGS
        }
    }

    private fun routineKeywords(routine: QuickRoutine): List<String> = buildList {
        add("routine")
        add("quick routine")
        add(routine.id.replace('_', ' '))
        for (step in routine.steps) {
            add(step.label.lowercase(Locale.US))
            add(step.toolName.replace('_', ' '))
        }
        when (routine.id) {
            "photo_studio" -> addAll(listOf("photo", "studio", "sunset", "portrait", "camera", "cinematic", "sky"))
            "club_arrival" -> addAll(listOf("club", "party", "dance", "night", "ao", "music"))
            "battery_saver" -> addAll(listOf("battery", "power", "low graphics", "eco", "save"))
            "stealth_away" -> addAll(listOf("stealth", "away", "afk", "brb", "busy"))
            "safety_check" -> addAll(listOf("safety", "rlva", "rlv", "scan", "radar", "stop"))
            "privacy_shield" -> addAll(listOf("privacy", "priv", "shield", "stream", "hide", "mask", "balance"))
            "commute_mode" -> addAll(listOf("commute", "drive", "driving", "spoken", "readout", "audio"))
        }
    }

    private fun toolKeywords(tool: McpToolDefinition): List<String> = buildList {
        add(tool.name)
        add(tool.name.replace('_', ' '))
        add(tool.category.label.lowercase(Locale.US))
        TOOL_SYNONYMS[tool.name]?.let(::addAll)
    }

    internal val TOOL_SYNONYMS: Map<String, List<String>> = mapOf(
        "set_weather" to listOf("weather", "rain", "light rain", "drizzle", "storm", "thunderstorm", "snow", "blizzard", "fog", "mist", "aurora", "northern lights", "clear", "sunny"),
        "set_eep_environment" to listOf("sky", "eep", "windlight", "sunset", "sunrise", "dawn", "dusk", "noon", "midday", "midnight", "water", "environment", "shared", "region sky"),
        "set_cinematic_look" to listOf("cinematic", "look", "filter", "dof", "depth of field", "bokeh", "backdrop", "studio", "photo", "portrait"),
        "set_camera_preset" to listOf("cam", "camera", "preset", "behind", "shoulder", "front", "left", "right", "overhead", "reset camera", "view"),
        "get_camera_and_weather" to listOf("camera", "weather", "look", "poser", "status"),
        "sit_or_stand" to listOf("sit", "stand", "unsit", "chair", "ground sit", "seat"),
        "teleport_to_slurl" to listOf("tp", "teleport", "slurl", "hop", "region", "go to", "travel"),
        "teleport_history_action" to listOf("home", "tp home", "teleport home", "back", "forward", "history", "recent"),
        "walk_to_position" to listOf("walk", "autopilot", "go to", "coordinates", "position"),
        "control_movement" to listOf("move", "fly", "flying", "hover", "forward", "back", "up", "down", "locomotion"),
        "stop_movement" to listOf("stop", "halt", "freeze", "cancel autopilot"),
        "send_local_chat" to listOf("chat", "say", "whisper", "shout", "talk", "local"),
        "send_social_message" to listOf("im", "message", "group chat", "presence", "away", "busy", "online", "afk"),
        "wear_or_detach_inventory" to listOf("wear", "detach", "remove", "take off", "outfit", "clothes", "attach", "attachment"),
        "apply_avatar_pose" to listOf("pose", "poser", "relaxed", "wave", "heroic", "editorial", "reset pose"),
        "select_ao_set" to listOf("ao", "animation overrider", "animations", "walk cycle"),
        "trigger_hud_macro" to listOf("hud", "macro", "tap", "worn hud"),
        "voice_media_control" to listOf("voice", "mic", "mute", "unmute", "speaker", "ptt", "hang up", "audio"),
        "configure_viewer_settings" to listOf("settings", "privacy", "priv", "shield", "graphics", "draw distance", "rlva", "minimap", "spoken readout", "stats", "hover height", "theme", "palette", "layout"),
        "navigate_app" to listOf("navigate", "open", "tab", "screen", "zen", "zen mode", "diagnostics", "mcp"),
        "manage_session" to listOf("login", "logout", "switch alt", "local grid", "session"),
        "search_scene_objects" to listOf("objects", "search objects", "find object", "scene", "prims", "nearby objects"),
        "get_inventory_summary" to listOf("inventory", "inv", "search inventory", "find item", "items", "folders"),
        "get_nearby_avatars" to listOf("radar", "nearby", "avatars", "people", "who is here"),
        "get_recent_chat" to listOf("chat history", "recent chat", "transcript", "scrollback"),
        "get_avatar_status" to listOf("status", "avatar", "position", "region", "rlva"),
        "get_social_summary" to listOf("friends", "groups", "social", "unread"),
        "rez_prim" to listOf("rez", "prim", "box", "cube", "sphere", "ball", "cylinder", "prism", "torus", "build", "create"),
        "rename_object" to listOf("rename", "object name", "build", "edit"),
        "edit_object" to listOf("edit", "transform", "move object", "rotate", "scale", "delete object", "take", "return", "build"),
        "capture_viewport_and_scene" to listOf("capture", "snapshot", "viewport", "scene report"),
        "capture_ui" to listOf("screenshot", "capture ui", "ui screenshot"),
        "run_app_test_suite" to listOf("test", "qa", "suite", "diagnostics"),
        "trigger_bug_report" to listOf("bug", "report", "issue", "feedback"),
    )
}

/**
 * Deterministic slot specification and argument extraction for MCP tools.
 */
object CommandSlotExtractor {
    private val WEATHER_OPTIONS = listOf(
        CommandSlotOption("light_rain", "Rain"),
        CommandSlotOption("clear", "Clear"),
        CommandSlotOption("misty_fog", "Fog"),
        CommandSlotOption("gentle_snow", "Snow"),
        CommandSlotOption("thunderstorm", "Storm"),
        CommandSlotOption("blizzard", "Blizzard"),
        CommandSlotOption("northern_lights", "Aurora"),
    )

    private val EEP_SKY_OPTIONS = listOf(
        CommandSlotOption("sunset", "Sunset"),
        CommandSlotOption("sunrise", "Sunrise"),
        CommandSlotOption("midday", "Midday"),
        CommandSlotOption("midnight", "Midnight"),
        CommandSlotOption("shared", "Shared Region"),
    )

    private val CAMERA_OPTIONS = listOf(
        CommandSlotOption("behind", "Behind"),
        CommandSlotOption("shoulder", "Shoulder"),
        CommandSlotOption("front", "Front"),
        CommandSlotOption("left", "Left"),
        CommandSlotOption("right", "Right"),
        CommandSlotOption("overhead", "Overhead"),
        CommandSlotOption("reset", "Reset"),
    )

    private val SIT_STAND_OPTIONS = listOf(
        CommandSlotOption("sit", "Sit"),
        CommandSlotOption("stand", "Stand"),
    )

    private val TELEPORT_HISTORY_OPTIONS = listOf(
        CommandSlotOption("home", "Home"),
        CommandSlotOption("back", "Back"),
        CommandSlotOption("forward", "Forward"),
        CommandSlotOption("list", "List"),
    )

    private val POSE_OPTIONS = listOf(
        CommandSlotOption("relaxed", "Relaxed"),
        CommandSlotOption("wave", "Wave"),
        CommandSlotOption("heroic", "Heroic"),
        CommandSlotOption("editorial", "Editorial"),
        CommandSlotOption("reset", "Reset"),
    )

    private val MOVEMENT_OPTIONS = listOf(
        CommandSlotOption("fly_on", "Fly On"),
        CommandSlotOption("fly_off", "Fly Off"),
        CommandSlotOption("forward", "Forward"),
        CommandSlotOption("back", "Back"),
        CommandSlotOption("stop", "Stop"),
    )

    private val VOICE_OPTIONS = listOf(
        CommandSlotOption("toggle_mute", "Toggle Mute"),
        CommandSlotOption("toggle_speaker", "Speaker"),
        CommandSlotOption("toggle_master_mute", "Master Mute"),
        CommandSlotOption("hang_up", "Hang Up"),
    )

    private val WEAR_DETACH_OPTIONS = listOf(
        CommandSlotOption("wear_item", "Wear Item"),
        CommandSlotOption("detach_item", "Detach Item"),
        CommandSlotOption("wear_outfit", "Wear Outfit"),
    )

    private val PRIM_SHAPE_OPTIONS = listOf(
        CommandSlotOption("box", "Box"),
        CommandSlotOption("sphere", "Sphere"),
        CommandSlotOption("cylinder", "Cylinder"),
        CommandSlotOption("prism", "Prism"),
        CommandSlotOption("torus", "Torus"),
    )

    private val GRAPHICS_PRESET_OPTIONS = listOf(
        CommandSlotOption("low", "Low"),
        CommandSlotOption("medium", "Medium"),
        CommandSlotOption("high", "High"),
        CommandSlotOption("ultra", "Ultra"),
    )

    private val SLURL_REGEX = Regex("""(?i)\b(?:secondlife|hop)://\S+""")

    fun slotsForTool(tool: McpToolDefinition): List<CommandSlotSpec> = when (tool.name) {
        "set_weather" -> listOf(
            CommandSlotSpec(
                key = "preset",
                label = "Preset",
                required = true,
                kind = CommandSlotKind.CHOICE,
                options = WEATHER_OPTIONS,
                defaultValue = "light_rain",
            ),
        )

        "set_eep_environment" -> listOf(
            CommandSlotSpec(
                key = "preset",
                label = "Sky",
                required = false,
                kind = CommandSlotKind.CHOICE,
                options = EEP_SKY_OPTIONS,
                defaultValue = "sunset",
            ),
        )

        "set_camera_preset" -> listOf(
            CommandSlotSpec(
                key = "preset",
                label = "Camera",
                required = true,
                kind = CommandSlotKind.CHOICE,
                options = CAMERA_OPTIONS,
                defaultValue = "behind",
            ),
        )

        "sit_or_stand" -> listOf(
            CommandSlotSpec(
                key = "action",
                label = "Action",
                required = true,
                kind = CommandSlotKind.CHOICE,
                options = SIT_STAND_OPTIONS,
                defaultValue = "sit",
            ),
        )

        "teleport_to_slurl" -> listOf(
            CommandSlotSpec(
                key = "destination",
                label = "Destination",
                required = true,
                kind = CommandSlotKind.TEXT,
                placeholder = "Region or secondlife://...",
            ),
        )

        "teleport_history_action" -> listOf(
            CommandSlotSpec(
                key = "action",
                label = "Action",
                required = true,
                kind = CommandSlotKind.CHOICE,
                options = TELEPORT_HISTORY_OPTIONS,
                defaultValue = "home",
            ),
        )

        "apply_avatar_pose" -> listOf(
            CommandSlotSpec(
                key = "preset",
                label = "Pose",
                required = true,
                kind = CommandSlotKind.CHOICE,
                options = POSE_OPTIONS,
                defaultValue = "relaxed",
            ),
        )

        "control_movement" -> listOf(
            CommandSlotSpec(
                key = "action",
                label = "Action",
                required = true,
                kind = CommandSlotKind.CHOICE,
                options = MOVEMENT_OPTIONS,
                defaultValue = "fly_on",
            ),
        )

        "voice_media_control" -> listOf(
            CommandSlotSpec(
                key = "action",
                label = "Action",
                required = true,
                kind = CommandSlotKind.CHOICE,
                options = VOICE_OPTIONS,
                defaultValue = "toggle_mute",
            ),
        )

        "search_scene_objects" -> listOf(
            CommandSlotSpec(
                key = "query",
                label = "Query",
                required = false,
                kind = CommandSlotKind.TEXT,
                placeholder = "Object name...",
            ),
        )

        "get_inventory_summary" -> listOf(
            CommandSlotSpec(
                key = "query",
                label = "Search",
                required = false,
                kind = CommandSlotKind.TEXT,
                placeholder = "Item or folder...",
            ),
        )

        "wear_or_detach_inventory" -> listOf(
            CommandSlotSpec(
                key = "action",
                label = "Action",
                required = true,
                kind = CommandSlotKind.CHOICE,
                options = WEAR_DETACH_OPTIONS,
                defaultValue = "wear_item",
            ),
            CommandSlotSpec(
                key = "query",
                label = "Item",
                required = false,
                kind = CommandSlotKind.TEXT,
                placeholder = "Item or outfit name...",
            ),
        )

        "rez_prim" -> listOf(
            CommandSlotSpec(
                key = "shape",
                label = "Shape",
                required = true,
                kind = CommandSlotKind.CHOICE,
                options = PRIM_SHAPE_OPTIONS,
                defaultValue = "box",
            ),
        )

        "send_local_chat" -> listOf(
            CommandSlotSpec(
                key = "message",
                label = "Message",
                required = true,
                kind = CommandSlotKind.TEXT,
                placeholder = "Message to say...",
            ),
        )

        "configure_viewer_settings" -> listOf(
            CommandSlotSpec(
                key = "graphicsPreset",
                label = "Graphics",
                required = false,
                kind = CommandSlotKind.CHOICE,
                options = GRAPHICS_PRESET_OPTIONS,
            ),
            CommandSlotSpec(
                key = "privacyShieldEnabled",
                label = "Privacy Shield",
                required = false,
                kind = CommandSlotKind.CHOICE,
                options = listOf(
                    CommandSlotOption("true", "Privacy On"),
                    CommandSlotOption("false", "Privacy Off"),
                ),
            ),
        )

        else -> emptyList()
    }

    /**
     * Deterministically extracts argument values from [rawQuery] for [entry].
     */
    fun extract(entry: CommandPaletteEntry, rawQuery: String): Map<String, String> {
        val toolName = entry.mcpToolName ?: return emptyMap()
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val lower = trimmed.lowercase(Locale.US)

        return when (toolName) {
            "set_weather" -> extractWeatherPreset(lower)?.let { mapOf("preset" to it) }.orEmpty()

            "set_eep_environment" -> extractEepSky(lower)

            "set_camera_preset" -> extractCameraPreset(lower)?.let { mapOf("preset" to it) }.orEmpty()

            "sit_or_stand" -> extractSitOrStand(lower)?.let { mapOf("action" to it) }.orEmpty()

            "teleport_to_slurl" -> extractTeleportDestination(trimmed)?.let { mapOf("destination" to it) }.orEmpty()

            "teleport_history_action" -> extractTeleportHistoryAction(lower)?.let { mapOf("action" to it) }.orEmpty()

            "apply_avatar_pose" -> extractPosePreset(lower)?.let { mapOf("preset" to it) }.orEmpty()

            "control_movement" -> extractMovementAction(lower)?.let { mapOf("action" to it) }.orEmpty()

            "voice_media_control" -> extractVoiceAction(lower)?.let { mapOf("action" to it) }.orEmpty()

            "search_scene_objects" -> extractSearchTail(trimmed, listOf("search objects", "find objects", "find object", "search scene", "objects", "object", "find", "search"))
                ?.let { mapOf("query" to it) }.orEmpty()

            "get_inventory_summary" -> extractSearchTail(trimmed, listOf("search inventory", "find inventory", "inventory", "inv", "find", "search"))
                ?.let { mapOf("query" to it) }.orEmpty()

            "wear_or_detach_inventory" -> extractWearOrDetach(trimmed, lower)

            "rez_prim" -> extractPrimShape(lower)?.let { mapOf("shape" to it) }.orEmpty()

            "configure_viewer_settings" -> extractViewerSettings(lower)

            else -> emptyMap()
        }
    }

    /**
     * Converts editable slot values into a schema-aligned [JsonObject] for MCP tool execution.
     */
    fun buildArgumentsJson(
        entry: CommandPaletteEntry,
        slotValues: Map<String, String>,
    ): JsonObject {
        val tool = (entry.kind as? CommandEntryKind.McpTool)?.tool ?: return buildJsonObject {}
        val schemaProps = tool.inputSchema["properties"]?.jsonObject

        // Special handling for set_eep_environment where "shared" maps to mode="shared".
        if (tool.name == "set_eep_environment") {
            val presetVal = slotValues["preset"]?.trim().orEmpty()
            return buildJsonObject {
                if (presetVal.equals("shared", ignoreCase = true) || presetVal.equals("region", ignoreCase = true)) {
                    put("mode", JsonPrimitive("shared"))
                } else if (presetVal.isNotEmpty()) {
                    put("mode", JsonPrimitive("preset"))
                    put("preset", JsonPrimitive(presetVal))
                }
            }
        }

        return buildJsonObject {
            for ((key, rawValue) in slotValues) {
                val clean = rawValue.trim()
                if (clean.isEmpty()) continue
                val expectedType = schemaProps?.get(key)?.jsonObject?.get("type")?.jsonPrimitive?.content
                when (expectedType) {
                    "boolean" -> {
                        clean.lowercase(Locale.US).toBooleanStrictOrNull()?.let { put(key, JsonPrimitive(it)) }
                    }

                    "integer" -> {
                        clean.toLongOrNull()?.let { put(key, JsonPrimitive(it)) }
                    }

                    "number" -> {
                        clean.toDoubleOrNull()?.let { put(key, JsonPrimitive(it)) }
                    }

                    else -> put(key, JsonPrimitive(clean))
                }
            }
        }
    }

    private fun extractWeatherPreset(lower: String): String? = when {
        "thunder" in lower || "storm" in lower -> "thunderstorm"
        "blizzard" in lower -> "blizzard"
        "snow" in lower -> "gentle_snow"
        "fog" in lower || "mist" in lower -> "misty_fog"
        "aurora" in lower || "northern" in lower -> "northern_lights"
        "rain" in lower || "drizzle" in lower -> "light_rain"
        "clear" in lower || "sunny" in lower -> "clear"
        else -> null
    }

    private fun extractEepSky(lower: String): Map<String, String> = when {
        "shared" in lower || "region" in lower -> mapOf("preset" to "shared")
        "sunset" in lower || "dusk" in lower -> mapOf("preset" to "sunset")
        "sunrise" in lower || "dawn" in lower -> mapOf("preset" to "sunrise")
        "midnight" in lower || "night" in lower -> mapOf("preset" to "midnight")
        "midday" in lower || "noon" in lower -> mapOf("preset" to "midday")
        else -> emptyMap()
    }

    private fun extractCameraPreset(lower: String): String? = when {
        "shoulder" in lower -> "shoulder"
        "behind" in lower -> "behind"
        "front" in lower -> "front"
        "overhead" in lower || "top" in lower -> "overhead"
        "left" in lower -> "left"
        "right" in lower -> "right"
        "reset" in lower -> "reset"
        else -> null
    }

    private fun extractSitOrStand(lower: String): String? = when {
        "stand" in lower || "unsit" in lower -> "stand"
        "sit" in lower -> "sit"
        else -> null
    }

    private fun extractTeleportDestination(trimmed: String): String? {
        SLURL_REGEX.find(trimmed)?.value?.let { return it }
        return extractSearchTail(trimmed, listOf("teleport to", "tp to", "go to", "teleport", "tp"))
    }

    private fun extractTeleportHistoryAction(lower: String): String? = when {
        "home" in lower -> "home"
        "back" in lower -> "back"
        "forward" in lower -> "forward"
        "list" in lower || "history" in lower -> "list"
        else -> null
    }

    private fun extractPosePreset(lower: String): String? = when {
        "relaxed" in lower -> "relaxed"
        "wave" in lower -> "wave"
        "heroic" in lower -> "heroic"
        "editorial" in lower -> "editorial"
        "reset" in lower -> "reset"
        else -> null
    }

    private fun extractMovementAction(lower: String): String? = when {
        "fly off" in lower || "stop flying" in lower || "land" in lower -> "fly_off"
        "fly" in lower -> "fly_on"
        "forward" in lower -> "forward"
        "back" in lower -> "back"
        "stop" in lower -> "stop"
        else -> null
    }

    private fun extractVoiceAction(lower: String): String? = when {
        "master" in lower -> "toggle_master_mute"
        "speaker" in lower -> "toggle_speaker"
        "hang" in lower || "leave" in lower -> "hang_up"
        "mute" in lower || "unmute" in lower -> "toggle_mute"
        else -> null
    }

    private fun extractWearOrDetach(trimmed: String, lower: String): Map<String, String> {
        val action = when {
            "detach" in lower || "remove" in lower || "take off" in lower -> "detach_item"
            "outfit" in lower -> "wear_outfit"
            "wear" in lower || "attach" in lower -> "wear_item"
            else -> null
        } ?: return emptyMap()

        val tail = extractSearchTail(
            trimmed,
            listOf("detach item", "wear outfit", "wear item", "take off", "detach", "remove", "wear", "outfit"),
        )
        return buildMap {
            put("action", action)
            if (tail != null) put("query", tail)
        }
    }

    private fun extractPrimShape(lower: String): String? = when {
        "sphere" in lower || "ball" in lower -> "sphere"
        "cylinder" in lower -> "cylinder"
        "torus" in lower || "ring" in lower -> "torus"
        "prism" in lower -> "prism"
        "box" in lower || "cube" in lower -> "box"
        else -> null
    }

    private fun extractViewerSettings(lower: String): Map<String, String> = buildMap {
        when {
            "privacy off" in lower || "disable privacy" in lower -> put("privacyShieldEnabled", "false")
            "privacy" in lower || "shield" in lower -> put("privacyShieldEnabled", "true")
        }
        when {
            "ultra" in lower -> put("graphicsPreset", "ultra")
            "high" in lower -> put("graphicsPreset", "high")
            "medium" in lower -> put("graphicsPreset", "medium")
            "low" in lower -> put("graphicsPreset", "low")
        }
    }

    private fun extractSearchTail(raw: String, prefixes: List<String>): String? {
        val lower = raw.lowercase(Locale.US)
        for (prefix in prefixes) {
            val idx = lower.indexOf(prefix)
            if (idx >= 0) {
                val after = raw.substring(idx + prefix.length).trim().trimStart(':', '-', ' ')
                if (after.isNotEmpty()) return after
            }
        }
        return null
    }
}

/**
 * Offline deterministic fuzzy matcher and ranker for [CommandPaletteEntry] items.
 */
object CommandPaletteMatcher {
    private val TOKEN_SPLIT = Regex("""[\s_\-/:.,]+""")

    fun search(
        query: String,
        entries: List<CommandPaletteEntry>,
        category: CommandPaletteCategory = CommandPaletteCategory.ALL,
        recentIds: List<String> = emptyList(),
    ): List<CommandPaletteMatch> {
        val filtered = if (category == CommandPaletteCategory.ALL) {
            entries
        } else {
            entries.filter { it.category == category }
        }

        val trimmed = query.trim()
        val recentRankById = recentIds.withIndex().associate { (idx, id) -> id to (recentIds.size - idx) }

        if (trimmed.isEmpty()) {
            return filtered.map { entry ->
                val recentBoost = (recentRankById[entry.id] ?: 0) * 100
                val kindTie = when (entry.kind) {
                    is CommandEntryKind.Routine -> 20
                    is CommandEntryKind.McpTool -> 10
                    is CommandEntryKind.Shortcut -> 5
                }
                CommandPaletteMatch(
                    entry = entry,
                    score = recentBoost + kindTie,
                )
            }
        }

        val lowerQuery = trimmed.lowercase(Locale.US)
        val queryTokens = lowerQuery.split(TOKEN_SPLIT).filter { it.isNotEmpty() }
        if (queryTokens.isEmpty()) return emptyList()

        val matches = ArrayList<CommandPaletteMatch>(filtered.size)
        for (entry in filtered) {
            val match = scoreEntry(
                entry = entry,
                rawQuery = trimmed,
                lowerQuery = lowerQuery,
                queryTokens = queryTokens,
                recentBoost = (recentRankById[entry.id] ?: 0) * 8,
            )
            if (match != null) {
                matches += match
            }
        }

        matches.sortWith(
            compareByDescending<CommandPaletteMatch> { it.score }
                .thenBy { it.entry.title.lowercase(Locale.US) }
                .thenBy { it.entry.id },
        )
        return matches
    }

    private fun scoreEntry(
        entry: CommandPaletteEntry,
        rawQuery: String,
        lowerQuery: String,
        queryTokens: List<String>,
        recentBoost: Int,
    ): CommandPaletteMatch? {
        val titleLower = entry.title.lowercase(Locale.US)
        val descLower = entry.description.lowercase(Locale.US)
        val idLower = entry.id.lowercase(Locale.US)
        val titleTokens = titleLower.split(TOKEN_SPLIT).filter { it.isNotEmpty() }
        val descTokens = descLower.split(TOKEN_SPLIT).filter { it.isNotEmpty() }
        val keywordLowers = entry.keywords.map { it.lowercase(Locale.US) }

        var score = 0
        val matchedSynonyms = LinkedHashSet<String>()

        // Exact & prefix whole-query matches
        when {
            titleLower == lowerQuery || idLower == lowerQuery || entry.mcpToolName == lowerQuery -> score += 1100

            titleLower.startsWith(lowerQuery) -> score += 950

            keywordLowers.any { it == lowerQuery } -> {
                score += 620
                matchedSynonyms += lowerQuery
            }

            titleLower.contains(lowerQuery) -> score += 450

            keywordLowers.any { it.startsWith(lowerQuery) } -> {
                score += 420
                matchedSynonyms += lowerQuery
            }

            descLower.contains(lowerQuery) -> score += 200
        }

        // Token-by-token scoring
        var matchedTokenCount = 0
        for (qTok in queryTokens) {
            var tokenScore = 0
            when {
                titleTokens.any { it == qTok } -> tokenScore = 220

                titleTokens.any { it.startsWith(qTok) } -> tokenScore = 170

                keywordLowers.any { it == qTok } -> {
                    tokenScore = 190
                    matchedSynonyms += qTok
                }

                keywordLowers.any { it.startsWith(qTok) || it.split(TOKEN_SPLIT).any { kw -> kw.startsWith(qTok) } } -> {
                    tokenScore = 140
                    matchedSynonyms += qTok
                }

                descTokens.any { it.startsWith(qTok) } -> tokenScore = 80

                titleLower.contains(qTok) -> tokenScore = 90

                isSubsequence(qTok, titleLower) -> tokenScore = 45
            }
            if (tokenScore > 0) {
                matchedTokenCount++
                score += tokenScore
            }
        }

        // Subsequence match on full query (for queries like "swr" -> Set Weather or "priv" -> Privacy Shield)
        if (score == 0 && isSubsequence(lowerQuery.replace(" ", ""), titleLower.replace(" ", ""))) {
            score += 90
        }

        // Deterministic slot extraction bonus (e.g. "set weather rain" extracts preset=light_rain)
        val extracted = CommandSlotExtractor.extract(entry, rawQuery)
        if (extracted.isNotEmpty() && score > 0) {
            score += 180 + extracted.size * 40
        }

        // Require all query tokens to match when query is multi-word unless slot extraction matched
        if (queryTokens.size > 1 && matchedTokenCount == 0 && extracted.isEmpty()) {
            return null
        }
        if (score <= 0) return null

        // Full token coverage bonus
        if (matchedTokenCount == queryTokens.size) {
            score += 120
        }

        // Slight preference for routines/tools over duplicate shortcut labels when tied
        val kindBonus = when (entry.kind) {
            is CommandEntryKind.McpTool -> 15
            is CommandEntryKind.Routine -> 20
            is CommandEntryKind.Shortcut -> 0
        }

        return CommandPaletteMatch(
            entry = entry,
            score = score + kindBonus + recentBoost,
            extractedArgs = extracted,
            matchedSynonyms = matchedSynonyms.toList(),
        )
    }

    internal fun isSubsequence(needle: String, haystack: String): Boolean {
        if (needle.isEmpty()) return true
        if (needle.length > haystack.length) return false
        var ni = 0
        var hi = 0
        while (ni < needle.length && hi < haystack.length) {
            if (needle[ni] == haystack[hi]) {
                ni++
            }
            hi++
        }
        return ni == needle.length
    }
}
