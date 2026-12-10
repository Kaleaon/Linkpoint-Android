package app.linkpoint.core.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Risk category grouping MCP tools in the Agent Control Center and approval prompts. */
enum class McpToolCategory(val label: String) {
    READ_ONLY("Read-Only Inspection"),
    NAVIGATION("Navigation & Camera"),
    SOCIAL("Social & Avatar"),
    CREATIVE("Weather & Photography"),
    WORLD_BUILD("World Building"),
}

/** Per-tool permission state configurable by the user. */
enum class McpToolPermission(val label: String) {
    OFF("Off"),
    ASK("Ask"),
    ALLOW("Allow"),
}

/** Metadata & JSON Schema definition for one exposed MCP tool. */
data class McpToolDefinition(
    val name: String,
    val title: String,
    val description: String,
    val category: McpToolCategory,
    val defaultPermission: McpToolPermission,
    val requireConfirmationFloor: Boolean = false,
    val inputSchema: JsonObject,
)

/** Read-only MCP resource URI advertised to external AI clients. */
data class McpResourceDefinition(
    val uri: String,
    val name: String,
    val description: String,
    val mimeType: String = "application/json",
)

/** Reusable prompt template advertised via MCP `prompts/list` & `prompts/get`. */
data class McpPromptDefinition(
    val name: String,
    val description: String,
    val templateText: String,
)

/** Outcome returned by [McpSessionBridge] for a tool call or resource read. */
data class McpExecutionResult(
    val text: String,
    val isError: Boolean = false,
)

/**
 * Platform-neutral bridge implemented by the Android host (`McpSessionBridgeImpl`) so `:core`'s
 * MCP server remains 100% pure JVM and unit-testable without Android dependencies.
 */
interface McpSessionBridge {
    suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult
    suspend fun readResource(uri: String): McpExecutionResult
    fun onKillSwitchTriggered()
}

/**
 * Authoritative catalog of Linkpoint's Streamable HTTP (`2025-03-26`) MCP tools, resources, and prompts.
 */
object McpCatalog {
    const val PROTOCOL_VERSION = "2025-03-26"
    const val SERVER_NAME = "linkpoint-android"
    const val SERVER_VERSION = "1.0.0"

    val TOOLS: List<McpToolDefinition> = listOf(
        // ---- Read-Only Inspection (Default: ALLOW) ----
        McpToolDefinition(
            name = "get_avatar_status",
            title = "Avatar & Session Status",
            description = "Read connection state, current region, avatar coordinates, active autopilot, poser, and RLVa summary.",
            category = McpToolCategory.READ_ONLY,
            defaultPermission = McpToolPermission.ALLOW,
            inputSchema = emptyObjectSchema(),
        ),
        McpToolDefinition(
            name = "get_nearby_avatars",
            title = "Nearby Avatars Radar",
            description = "List nearby avatars with name, distance in meters, coordinates, and altitude delta.",
            category = McpToolCategory.READ_ONLY,
            defaultPermission = McpToolPermission.ALLOW,
            inputSchema = emptyObjectSchema(),
        ),
        McpToolDefinition(
            name = "search_scene_objects",
            title = "Search Scene Objects",
            description = "Search loaded region root objects by name substring and distance radius.",
            category = McpToolCategory.READ_ONLY,
            defaultPermission = McpToolPermission.ALLOW,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("query", buildJsonObject { put("type", "string") })
                    put("maxDistanceMeters", buildJsonObject { put("type", "number") })
                    put("limit", buildJsonObject { put("type", "integer") })
                })
            },
        ),
        McpToolDefinition(
            name = "get_recent_chat",
            title = "Recent Local & IM Chat",
            description = "Read the latest chat entries from the live viewer scrollback.",
            category = McpToolCategory.READ_ONLY,
            defaultPermission = McpToolPermission.ALLOW,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("limit", buildJsonObject { put("type", "integer") })
                })
            },
        ),
        McpToolDefinition(
            name = "get_inventory_summary",
            title = "Inventory Summary",
            description = "Inspect top-level inventory folders or search loaded items by name.",
            category = McpToolCategory.READ_ONLY,
            defaultPermission = McpToolPermission.ALLOW,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("query", buildJsonObject { put("type", "string") })
                    put("limit", buildJsonObject { put("type", "integer") })
                })
            },
        ),
        McpToolDefinition(
            name = "get_camera_and_weather",
            title = "Weather, Look & Poser State",
            description = "Read active Aurora dynamic weather preset, cinematic look filter, studio backdrop, DoF, and poser state.",
            category = McpToolCategory.READ_ONLY,
            defaultPermission = McpToolPermission.ALLOW,
            inputSchema = emptyObjectSchema(),
        ),

        // ---- Navigation & Camera (Default: ASK) ----
        McpToolDefinition(
            name = "walk_to_position",
            title = "Walk / Autopilot To Position",
            description = "Start autopilot walking/flying to a local region coordinate (x, y, optional z).",
            category = McpToolCategory.NAVIGATION,
            defaultPermission = McpToolPermission.ASK,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("x", buildJsonObject { put("type", "number") })
                    put("y", buildJsonObject { put("type", "number") })
                    put("z", buildJsonObject { put("type", "number") })
                    put("label", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("x")); add(kotlinx.serialization.json.JsonPrimitive("y")) })
            },
        ),
        McpToolDefinition(
            name = "stop_movement",
            title = "Stop Movement",
            description = "Immediately stop avatar autopilot and locomotion.",
            category = McpToolCategory.NAVIGATION,
            defaultPermission = McpToolPermission.ALLOW,
            inputSchema = emptyObjectSchema(),
        ),
        McpToolDefinition(
            name = "teleport_to_slurl",
            title = "Teleport To SLURL / Region",
            description = "Request a teleport to a region name or secondlife:// / hop:// SLURL (respects active RLVa locks).",
            category = McpToolCategory.NAVIGATION,
            defaultPermission = McpToolPermission.ASK,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("destination", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("destination")) })
            },
        ),
        McpToolDefinition(
            name = "sit_or_stand",
            title = "Sit Or Stand",
            description = "Sit on a target object UUID or stand up (respects active RLVa @sit / @unsit locks).",
            category = McpToolCategory.NAVIGATION,
            defaultPermission = McpToolPermission.ASK,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("action", buildJsonObject { put("type", "string") })
                    put("targetUuid", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("action")) })
            },
        ),
        McpToolDefinition(
            name = "set_camera_preset",
            title = "Snap Camera Preset",
            description = "Snap the 3D camera rig to behind, shoulder, front, left, right, overhead, or reset.",
            category = McpToolCategory.NAVIGATION,
            defaultPermission = McpToolPermission.ASK,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("preset", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("preset")) })
            },
        ),

        // ---- Social & Avatar (Default: ASK) ----
        McpToolDefinition(
            name = "send_local_chat",
            title = "Send Local Chat",
            description = "Say, whisper, or shout a message in local chat (capped at 250 chars; respects RLVa @sendchat).",
            category = McpToolCategory.SOCIAL,
            defaultPermission = McpToolPermission.ASK,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("message", buildJsonObject { put("type", "string") })
                    put("channel", buildJsonObject { put("type", "integer") })
                    put("range", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("message")) })
            },
        ),
        McpToolDefinition(
            name = "apply_avatar_pose",
            title = "Apply Avatar Pose Preset",
            description = "Apply a local Black Dragon–inspired pose preset (relaxed, wave, heroic, editorial) or 'reset'.",
            category = McpToolCategory.SOCIAL,
            defaultPermission = McpToolPermission.ASK,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("preset", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("preset")) })
            },
        ),

        // ---- Weather & Photography (Default: ASK) ----
        McpToolDefinition(
            name = "set_weather",
            title = "Set Dynamic Weather",
            description = "Switch Aurora dynamic weather shader preset (clear, light_rain, thunderstorm, gentle_snow, blizzard, misty_fog, northern_lights) and optional intensity.",
            category = McpToolCategory.CREATIVE,
            defaultPermission = McpToolPermission.ASK,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("preset", buildJsonObject { put("type", "string") })
                    put("intensity", buildJsonObject { put("type", "number") })
                })
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("preset")) })
            },
        ),
        McpToolDefinition(
            name = "set_cinematic_look",
            title = "Set Cinematic Look & Studio",
            description = "Adjust Filament look filter, studio portrait backdrop, and Depth of Field focus distance.",
            category = McpToolCategory.CREATIVE,
            defaultPermission = McpToolPermission.ASK,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("filter", buildJsonObject { put("type", "string") })
                    put("backdrop", buildJsonObject { put("type", "string") })
                    put("dofEnabled", buildJsonObject { put("type", "boolean") })
                    put("focusDistanceMeters", buildJsonObject { put("type", "number") })
                })
            },
        ),

        // ---- World Building (Default: OFF, Non-overridable confirmation floor) ----
        McpToolDefinition(
            name = "rez_prim",
            title = "Rez Basic Prim",
            description = "Rez a box, sphere, cylinder, prism, or torus 2m in front of the avatar. Always requires explicit confirmation.",
            category = McpToolCategory.WORLD_BUILD,
            defaultPermission = McpToolPermission.OFF,
            requireConfirmationFloor = true,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("shape", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("shape")) })
            },
        ),
        McpToolDefinition(
            name = "rename_object",
            title = "Rename Scene Object",
            description = "Rename an owned in-world object by localId. Always requires explicit confirmation.",
            category = McpToolCategory.WORLD_BUILD,
            defaultPermission = McpToolPermission.OFF,
            requireConfirmationFloor = true,
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("localId", buildJsonObject { put("type", "integer") })
                    put("name", buildJsonObject { put("type", "string") })
                    put("description", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("localId")); add(kotlinx.serialization.json.JsonPrimitive("name")) })
            },
        ),
    )

    val TOOLS_BY_NAME: Map<String, McpToolDefinition> = TOOLS.associateBy { it.name }

    val RESOURCES: List<McpResourceDefinition> = listOf(
        McpResourceDefinition("linkpoint://session/status", "Session Status", "Connection, region, coordinates, autopilot, and RLVa overview."),
        McpResourceDefinition("linkpoint://region/current", "Current Region & Parcel", "Region name, handle, water height, and parcel details."),
        McpResourceDefinition("linkpoint://scene/nearby-avatars", "Nearby Avatars", "Coarse radar list of avatars in the region."),
        McpResourceDefinition("linkpoint://scene/nearby-objects", "Nearby Scene Objects", "Closest 25 loaded root objects around the avatar."),
        McpResourceDefinition("linkpoint://chat/recent", "Recent Chat", "Latest 25 local/IM chat messages."),
        McpResourceDefinition("linkpoint://rlva/restrictions", "Active RLVa Restrictions", "Current RLVa 3.4+ locks and issuing objects."),
        McpResourceDefinition("linkpoint://weather/current", "Weather & Cinematic Studio", "Active precipitation preset, look filter, backdrop, DoF, and poser state."),
    )

    val PROMPTS: List<McpPromptDefinition> = listOf(
        McpPromptDefinition(
            name = "tour_guide",
            description = "Inspect the current region, nearby avatars, and landmarks to summarize where the user is.",
            templateText = "Read linkpoint://session/status, linkpoint://region/current, and linkpoint://scene/nearby-objects, then give a concise spatial overview and suggest interesting nearby spots.",
        ),
        McpPromptDefinition(
            name = "photo_director",
            description = "Stage a portrait shot by coordinating camera preset, weather, cinematic look filter, and avatar pose.",
            templateText = "Check linkpoint://weather/current and linkpoint://session/status, then propose and apply a cohesive camera preset, weather mood, cinematic look filter, and avatar pose.",
        ),
        McpPromptDefinition(
            name = "safety_check",
            description = "Audit active RLVa locks and nearby avatars.",
            templateText = "Read linkpoint://rlva/restrictions and linkpoint://scene/nearby-avatars and report any active locks or nearby residents.",
        ),
    )

    private fun emptyObjectSchema(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {})
    }
}
