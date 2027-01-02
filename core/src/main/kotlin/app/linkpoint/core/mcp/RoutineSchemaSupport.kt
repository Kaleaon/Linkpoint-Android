package app.linkpoint.core.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.Locale

/** Supported JSON Schema primitive types used by [McpCatalog.TOOLS] input schemas. */
enum class McpSchemaParamType {
    STRING,
    BOOLEAN,
    INTEGER,
    NUMBER,
}

/**
 * Typed parameter specification extracted from an [McpToolDefinition.inputSchema].
 *
 * Used by both [McpSchemaValidator] (for dry-run validation) and the mobile Routine Studio
 * composer (for generating Material 3 form controls).
 */
data class McpSchemaParamSpec(
    val name: String,
    val type: McpSchemaParamType,
    val required: Boolean,
    val enumOptions: List<String> = emptyList(),
)

/**
 * Pure-JVM catalog helper exposing all routine-eligible MCP tools from [McpCatalog.TOOLS],
 * strictly filtered by [McpAppFunctionsSchema.isToolAllowedInRoutine].
 */
object RoutineToolCatalog {
    /** Returns all routine-eligible MCP tools (excludes `WORLD_BUILD` and `requireConfirmationFloor`). */
    fun routineEligibleTools(
        tools: List<McpToolDefinition> = McpCatalog.TOOLS,
    ): List<McpToolDefinition> = tools.filter(McpAppFunctionsSchema::isToolAllowedInRoutine)

    /** Returns routine-eligible tools grouped by [McpToolCategory] in canonical enum order. */
    fun routineEligibleToolsByCategory(
        tools: List<McpToolDefinition> = McpCatalog.TOOLS,
    ): Map<McpToolCategory, List<McpToolDefinition>> {
        val grouped = routineEligibleTools(tools).groupBy { it.category }
        val ordered = LinkedHashMap<McpToolCategory, List<McpToolDefinition>>()
        for (category in McpToolCategory.entries) {
            val items = grouped[category]
            if (!items.isNullOrEmpty()) {
                ordered[category] = items
            }
        }
        return ordered
    }

    /** Returns all [McpToolCategory] values that contain at least one routine-eligible tool. */
    fun routineEligibleCategories(
        tools: List<McpToolDefinition> = McpCatalog.TOOLS,
    ): List<McpToolCategory> = routineEligibleToolsByCategory(tools).keys.toList()

    /**
     * Searches routine-eligible tools by case-insensitive substring match against name, title,
     * description, and category label, optionally narrowed to [category].
     */
    fun searchRoutineTools(
        query: String,
        category: McpToolCategory? = null,
        tools: List<McpToolDefinition> = McpCatalog.TOOLS,
    ): List<McpToolDefinition> {
        val eligible = routineEligibleTools(tools)
        val byCategory = if (category != null) {
            eligible.filter { it.category == category }
        } else {
            eligible
        }
        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return byCategory
        return byCategory.filter { tool ->
            tool.name.lowercase(Locale.ROOT).contains(needle) ||
                tool.title.lowercase(Locale.ROOT).contains(needle) ||
                tool.description.lowercase(Locale.ROOT).contains(needle) ||
                tool.category.label.lowercase(Locale.ROOT).contains(needle)
        }
    }

    /** Extracts ordered [McpSchemaParamSpec] entries from [tool]'s JSON `inputSchema`. */
    fun parametersFor(tool: McpToolDefinition): List<McpSchemaParamSpec> {
        val properties = (tool.inputSchema["properties"] as? JsonObject).orEmpty()
        if (properties.isEmpty()) return emptyList()
        val requiredSet = (tool.inputSchema["required"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.toSet()
            .orEmpty()
        val specs = properties.entries.map { (paramName, rawSchema) ->
            val typeStr = runCatching {
                rawSchema.jsonObject["type"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()?.lowercase(Locale.ROOT) ?: "string"
            val schemaEnum = runCatching {
                (rawSchema.jsonObject["enum"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty()
            }.getOrDefault(emptyList())
            val type = when (typeStr) {
                "boolean" -> McpSchemaParamType.BOOLEAN
                "integer" -> McpSchemaParamType.INTEGER
                "number" -> McpSchemaParamType.NUMBER
                else -> McpSchemaParamType.STRING
            }
            McpSchemaParamSpec(
                name = paramName,
                type = type,
                required = paramName in requiredSet,
                enumOptions = schemaEnum.ifEmpty { curatedPresetsFor(tool.name, paramName) },
            )
        }
        // Required parameters first while preserving schema declaration order within each group.
        return specs.sortedByDescending { it.required }
    }

    /** Extracts ordered [McpSchemaParamSpec] entries for [toolName], or empty if unknown/disallowed. */
    fun parametersForToolName(toolName: String): List<McpSchemaParamSpec> {
        val tool = McpCatalog.TOOLS_BY_NAME[toolName] ?: return emptyList()
        if (!McpAppFunctionsSchema.isToolAllowedInRoutine(tool)) return emptyList()
        return parametersFor(tool)
    }

    private fun curatedPresetsFor(toolName: String, paramName: String): List<String> = when (toolName to paramName) {
        "voice_media_control" to "action" -> listOf(
            "toggle_mute",
            "toggle_speaker",
            "toggle_master_mute",
            "hang_up",
            "ptt_on",
            "ptt_off",
        )

        "sit_or_stand" to "action" -> listOf("sit", "stand")

        "send_local_chat" to "range" -> listOf("say", "whisper", "shout")

        "apply_avatar_pose" to "preset" -> listOf("relaxed", "wave", "heroic", "editorial", "reset")

        "set_cinematic_look" to "filter" -> listOf("none", "golden_film", "cyber_neon", "noir_mono", "pastel_dream")

        "set_cinematic_look" to "backdrop" -> listOf("none", "studio_dark", "studio_light", "warm_glow")

        "set_camera_preset" to "preset" -> listOf("behind", "shoulder", "front", "left", "right", "overhead", "reset")

        "set_weather" to "preset" -> listOf(
            "clear",
            "light_rain",
            "thunderstorm",
            "gentle_snow",
            "blizzard",
            "misty_fog",
            "northern_lights",
        )

        "set_eep_environment" to "mode" -> listOf("preset", "shared", "inventory")

        "control_movement" to "action" -> listOf(
            "forward",
            "back",
            "left",
            "right",
            "up",
            "down",
            "fly_on",
            "fly_off",
            "stop",
        )

        "teleport_history_action" to "action" -> listOf("list", "back", "forward", "home", "teleport_recent")

        "navigate_app" to "tab" -> listOf("CHAT", "PEOPLE", "RADAR", "MAP", "WORLD", "MORE")

        "ui_interact" to "action" -> listOf("tap", "long_press", "swipe", "scroll", "text", "back", "wait_for", "focus")

        "ui_interact" to "direction" -> listOf("up", "down", "left", "right")

        "run_app_test_suite" to "suite" -> listOf(
            "all",
            "navigation",
            "renderer",
            "session",
            "storage",
            "security",
            "networking",
            "teleport_history",
        )

        "send_social_message" to "mode" -> listOf("presence", "im", "group_chat")

        "send_social_message" to "presence" -> listOf("online", "away", "busy")

        "wear_or_detach_inventory" to "action" -> listOf("wear_outfit", "wear_item", "detach_item")

        "configure_viewer_settings" to "renderBackend" -> listOf("filament", "gles")

        "configure_viewer_settings" to "graphicsPreset" -> listOf("low", "medium", "high", "ultra", "recommended")

        "configure_viewer_settings" to "frameRateCap" -> listOf("auto", "24", "30", "45", "60")

        "configure_viewer_settings" to "cellularDataSaverPreset" -> listOf("balanced", "strict", "ultra")

        else -> emptyList()
    }
}

/** Machine-readable validation issue code for [McpSchemaValidator]. */
enum class RoutineStepValidationCode {
    UNKNOWN_TOOL,
    DISALLOWED_TOOL,
    MISSING_REQUIRED_FIELD,
    INVALID_TYPE,
}

/** Single schema validation issue detected for a [QuickRoutineStep]. */
data class RoutineStepValidationIssue(
    val code: RoutineStepValidationCode,
    val fieldName: String? = null,
    val message: String,
)

/** Result of validating a [QuickRoutineStep] against [McpCatalog.TOOLS] and its `inputSchema`. */
data class RoutineStepValidationResult(
    val isValid: Boolean,
    val issues: List<RoutineStepValidationIssue> = emptyList(),
)

/**
 * Pure-JVM validator that checks [QuickRoutineStep] tool eligibility and argument types against
 * the authoritative [McpToolDefinition.inputSchema].
 */
object McpSchemaValidator {
    fun validateStep(step: QuickRoutineStep): RoutineStepValidationResult = validateStepArguments(step.toolName, step.arguments)

    fun validateStepArguments(
        toolName: String,
        arguments: JsonObject,
    ): RoutineStepValidationResult {
        val tool = McpCatalog.TOOLS_BY_NAME[toolName]
            ?: return RoutineStepValidationResult(
                isValid = false,
                issues = listOf(
                    RoutineStepValidationIssue(
                        code = RoutineStepValidationCode.UNKNOWN_TOOL,
                        message = "Unknown MCP tool '$toolName'.",
                    ),
                ),
            )
        if (!McpAppFunctionsSchema.isToolAllowedInRoutine(tool)) {
            return RoutineStepValidationResult(
                isValid = false,
                issues = listOf(
                    RoutineStepValidationIssue(
                        code = RoutineStepValidationCode.DISALLOWED_TOOL,
                        message = "Tool '$toolName' is restricted and not allowed in routines.",
                    ),
                ),
            )
        }

        val specs = RoutineToolCatalog.parametersFor(tool)
        val specByName = specs.associateBy { it.name }
        val issues = mutableListOf<RoutineStepValidationIssue>()

        for (spec in specs) {
            val rawValue = arguments[spec.name]
            if (rawValue == null) {
                if (spec.required) {
                    issues += RoutineStepValidationIssue(
                        code = RoutineStepValidationCode.MISSING_REQUIRED_FIELD,
                        fieldName = spec.name,
                        message = "Missing required parameter '${spec.name}'.",
                    )
                }
                continue
            }
            val typeError = validateElementAgainstType(spec, rawValue)
            if (typeError != null) {
                issues += RoutineStepValidationIssue(
                    code = RoutineStepValidationCode.INVALID_TYPE,
                    fieldName = spec.name,
                    message = typeError,
                )
            }
        }

        // Also reject non-primitive or null values for any declared key if somehow duplicated
        for ((key, value) in arguments) {
            if (key in specByName) continue
            // Unknown extra keys are ignored at runtime by McpSessionBridge, so do not hard-fail,
            // except ensure JSON itself is well-formed (already guaranteed by JsonObject).
            val _ = value
        }

        return RoutineStepValidationResult(
            isValid = issues.isEmpty(),
            issues = issues,
        )
    }

    private fun validateElementAgainstType(
        spec: McpSchemaParamSpec,
        element: JsonElement,
    ): String? {
        val primitive = element as? JsonPrimitive
            ?: return "Parameter '${spec.name}' must be a ${spec.type.name.lowercase(Locale.ROOT)}."
        return when (spec.type) {
            McpSchemaParamType.STRING -> {
                val text = primitive.contentOrNull
                if (!primitive.isString || text == null) {
                    "Parameter '${spec.name}' must be a text string."
                } else if (spec.required && text.isBlank()) {
                    "Required parameter '${spec.name}' cannot be blank."
                } else {
                    null
                }
            }

            McpSchemaParamType.BOOLEAN -> {
                if (primitive.isString || primitive.booleanOrNull == null) {
                    "Parameter '${spec.name}' must be a boolean (true/false)."
                } else {
                    null
                }
            }

            McpSchemaParamType.INTEGER -> {
                if (primitive.isString || (primitive.intOrNull == null && primitive.longOrNull == null)) {
                    "Parameter '${spec.name}' must be an integer."
                } else {
                    null
                }
            }

            McpSchemaParamType.NUMBER -> {
                val num = primitive.doubleOrNull
                if (primitive.isString || num == null || !num.isFinite()) {
                    "Parameter '${spec.name}' must be a finite number."
                } else {
                    null
                }
            }
        }
    }
}

/** Per-step outcome produced by [QuickRoutineRunner.simulate]. */
enum class RoutineSimulationStepOutcome {
    READY,
    NEEDS_APPROVAL,
    WARNING,
    BLOCKED,
}

/** Deterministic dry-run evaluation for a single [QuickRoutineStep]. */
data class RoutineStepSimulationResult(
    val stepIndex: Int,
    val step: QuickRoutineStep,
    val toolCategory: McpToolCategory?,
    val outcome: RoutineSimulationStepOutcome,
    val policyPermission: McpToolPermission?,
    val reason: String,
    val validationIssues: List<RoutineStepValidationIssue> = emptyList(),
)

/**
 * Side-effect-free simulation report returned by [QuickRoutineRunner.simulate].
 *
 * Guaranteed to never invoke [McpSessionBridge.executeTool], mutate avatar state, or alter
 * [McpPolicyController.auditLog].
 */
data class RoutineSimulationReport(
    val routineId: String,
    val routineName: String,
    val killSwitchEngaged: Boolean,
    val steps: List<RoutineStepSimulationResult>,
    val overallOutcome: RoutineSimulationStepOutcome,
    val summary: String,
) {
    val readyCount: Int
        get() = steps.count { it.outcome == RoutineSimulationStepOutcome.READY }

    val approvalCount: Int
        get() = steps.count { it.outcome == RoutineSimulationStepOutcome.NEEDS_APPROVAL }

    val warningCount: Int
        get() = steps.count { it.outcome == RoutineSimulationStepOutcome.WARNING }

    val blockedCount: Int
        get() = steps.count { it.outcome == RoutineSimulationStepOutcome.BLOCKED }

    val canRunCleanly: Boolean
        get() = steps.isNotEmpty() && blockedCount == 0 && !killSwitchEngaged
}
