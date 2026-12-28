package app.linkpoint.viewer.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Supported screen edges for customizable HUD toolbar docks, matching Second Life / Firestorm
 * bottom, left, and right toolbar docks.
 */
enum class HudToolbarDockEdge(
    val key: String,
) {
    BOTTOM("bottom"),
    LEFT("left"),
    RIGHT("right"),
    ;

    companion object {
        fun fromKey(key: String?): HudToolbarDockEdge? = entries.firstOrNull {
            it.key.equals(key?.trim(), ignoreCase = true) ||
                it.name.equals(key?.trim(), ignoreCase = true)
        }
    }
}

/**
 * Per-dock button presentation mode matching Second Life Viewer's `menu_toolbars.xml`.
 */
enum class HudToolbarDisplayMode(
    val key: String,
) {
    ICONS_AND_LABELS("icons_and_labels"),
    ICONS_ONLY("icons_only"),
    ;

    companion object {
        val DEFAULT: HudToolbarDisplayMode = ICONS_AND_LABELS

        fun fromKey(key: String?): HudToolbarDisplayMode = entries.firstOrNull {
            it.key.equals(key?.trim(), ignoreCase = true) ||
                it.name.equals(key?.trim(), ignoreCase = true)
        } ?: DEFAULT
    }
}

/**
 * Logical grouping for curated toolbar actions in the Toybox picker.
 */
enum class HudToolbarActionCategory(
    val key: String,
) {
    CORE("core"),
    TOOLS("tools"),
    SHORTCUTS("shortcuts"),
}

/**
 * Curated, fail-closed allowlist of stable toolbar action IDs.
 *
 * Covers:
 * - Core actions from `WorldCamFlyActionCluster` (`core_*`)
 * - Secondary world tools from `WorldHudTopOverlay` / `ActiveWorldTool` (`tool_*`)
 * - Command palette shortcuts from `CommandPaletteRegistry` (exact shortcut IDs)
 */
object HudToolbarActionIds {
    // Core actions
    const val CORE_POSTURE: String = "core_posture"
    const val CORE_CAM: String = "core_cam"
    const val CORE_SIT: String = "core_sit"
    const val CORE_FLY: String = "core_fly"
    const val CORE_WORN_HUDS: String = "core_worn_huds"

    // Secondary world tools
    const val TOOL_PHOTOTOOLS: String = "tool_phototools"
    const val TOOL_EEP: String = "tool_eep"
    const val TOOL_POSER: String = "tool_poser"
    const val TOOL_PLACES: String = "tool_places"
    const val TOOL_OUTFITS: String = "tool_outfits"
    const val TOOL_AO: String = "tool_ao"
    const val TOOL_GESTURES: String = "tool_gestures"
    const val TOOL_BUILD_STUDIO: String = "tool_build_studio"
    const val TOOL_TERRAIN: String = "tool_terrain"
    const val TOOL_SCRIPT_DEBUG: String = "tool_script_debug"

    // Command palette shortcuts (exact IDs from CommandPaletteRegistry)
    const val SHORTCUT_SNAPSHOT: String = "take_snapshot"
    const val SHORTCUT_WORLD_MAP: String = "toggle_world_map"
    const val SHORTCUT_MINI_MAP: String = "toggle_mini_map"
    const val SHORTCUT_INVENTORY: String = "open_inventory"
    const val SHORTCUT_TELEPORT_HOME: String = "teleport_home"
    const val SHORTCUT_FRIENDS: String = "open_friends"
    const val SHORTCUT_GROUPS: String = "open_groups"
    const val SHORTCUT_RADAR: String = "open_radar"

    val DEFAULT_BOTTOM_BUTTONS: List<String> = listOf(
        CORE_POSTURE,
        CORE_CAM,
        CORE_SIT,
        CORE_FLY,
        CORE_WORN_HUDS,
    )

    val ALL_ORDERED: List<String> = listOf(
        CORE_POSTURE,
        CORE_CAM,
        CORE_SIT,
        CORE_FLY,
        CORE_WORN_HUDS,
        TOOL_PHOTOTOOLS,
        TOOL_EEP,
        TOOL_POSER,
        TOOL_PLACES,
        TOOL_OUTFITS,
        TOOL_AO,
        TOOL_GESTURES,
        TOOL_BUILD_STUDIO,
        TOOL_TERRAIN,
        TOOL_SCRIPT_DEBUG,
        SHORTCUT_SNAPSHOT,
        SHORTCUT_WORLD_MAP,
        SHORTCUT_MINI_MAP,
        SHORTCUT_INVENTORY,
        SHORTCUT_TELEPORT_HOME,
        SHORTCUT_FRIENDS,
        SHORTCUT_GROUPS,
        SHORTCUT_RADAR,
    )

    val ALLOWED_SET: Set<String> = ALL_ORDERED.toSet()

    fun normalizeId(
        raw: String?,
        allowedIds: Set<String> = ALLOWED_SET,
    ): String? {
        val cleaned = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return cleaned.takeIf { it in allowedIds }
    }
}

/**
 * Immutable, versioned, self-normalizing preferences model for customizable HUD toolbar docks
 * (Bottom, Left, Right) and per-dock button display modes (`ICONS_AND_LABELS` or `ICONS_ONLY`).
 */
data class HudToolbarLayoutSettings(
    val version: Int = CURRENT_VERSION,
    val bottomButtons: List<String> = HudToolbarActionIds.DEFAULT_BOTTOM_BUTTONS,
    val leftButtons: List<String> = emptyList(),
    val rightButtons: List<String> = emptyList(),
    val bottomDisplayMode: HudToolbarDisplayMode = HudToolbarDisplayMode.DEFAULT,
    val leftDisplayMode: HudToolbarDisplayMode = HudToolbarDisplayMode.DEFAULT,
    val rightDisplayMode: HudToolbarDisplayMode = HudToolbarDisplayMode.DEFAULT,
) {
    /**
     * Returns a fail-closed, validated copy where unknown action IDs are dropped, duplicate IDs
     * within each dock collapse preserving first occurrence, and each dock is clamped to its
     * bounded capacity so custom rails never crowd out the 3D viewport.
     */
    fun normalized(
        allowedActionIds: Set<String> = HudToolbarActionIds.ALLOWED_SET,
    ): HudToolbarLayoutSettings = HudToolbarLayoutSettings(
        version = CURRENT_VERSION,
        bottomButtons = normalizeDockList(bottomButtons, MAX_BOTTOM_BUTTONS, allowedActionIds),
        leftButtons = normalizeDockList(leftButtons, MAX_SIDE_DOCK_BUTTONS, allowedActionIds),
        rightButtons = normalizeDockList(rightButtons, MAX_SIDE_DOCK_BUTTONS, allowedActionIds),
        bottomDisplayMode = bottomDisplayMode,
        leftDisplayMode = leftDisplayMode,
        rightDisplayMode = rightDisplayMode,
    )

    val isDefault: Boolean
        get() = normalized() == DEFAULT

    fun buttonsFor(edge: HudToolbarDockEdge): List<String> {
        val n = normalized()
        return when (edge) {
            HudToolbarDockEdge.BOTTOM -> n.bottomButtons
            HudToolbarDockEdge.LEFT -> n.leftButtons
            HudToolbarDockEdge.RIGHT -> n.rightButtons
        }
    }

    fun displayModeFor(edge: HudToolbarDockEdge): HudToolbarDisplayMode = when (edge) {
        HudToolbarDockEdge.BOTTOM -> bottomDisplayMode
        HudToolbarDockEdge.LEFT -> leftDisplayMode
        HudToolbarDockEdge.RIGHT -> rightDisplayMode
    }

    fun maxButtonsFor(edge: HudToolbarDockEdge): Int = when (edge) {
        HudToolbarDockEdge.BOTTOM -> MAX_BOTTOM_BUTTONS
        HudToolbarDockEdge.LEFT, HudToolbarDockEdge.RIGHT -> MAX_SIDE_DOCK_BUTTONS
    }

    fun isAtCapacity(edge: HudToolbarDockEdge): Boolean = buttonsFor(edge).size >= maxButtonsFor(edge)

    fun withButtons(
        edge: HudToolbarDockEdge,
        buttons: List<String>,
    ): HudToolbarLayoutSettings {
        val n = normalized()
        return when (edge) {
            HudToolbarDockEdge.BOTTOM -> n.copy(bottomButtons = buttons)
            HudToolbarDockEdge.LEFT -> n.copy(leftButtons = buttons)
            HudToolbarDockEdge.RIGHT -> n.copy(rightButtons = buttons)
        }.normalized()
    }

    fun withDisplayMode(
        edge: HudToolbarDockEdge,
        mode: HudToolbarDisplayMode,
    ): HudToolbarLayoutSettings {
        val n = normalized()
        return when (edge) {
            HudToolbarDockEdge.BOTTOM -> n.copy(bottomDisplayMode = mode)
            HudToolbarDockEdge.LEFT -> n.copy(leftDisplayMode = mode)
            HudToolbarDockEdge.RIGHT -> n.copy(rightDisplayMode = mode)
        }.normalized()
    }

    fun addButton(
        edge: HudToolbarDockEdge,
        actionId: String,
    ): HudToolbarLayoutSettings {
        val n = normalized()
        val canonical = HudToolbarActionIds.normalizeId(actionId) ?: return n
        val current = n.buttonsFor(edge)
        if (canonical in current || current.size >= maxButtonsFor(edge)) return n
        return n.withButtons(edge, current + canonical)
    }

    fun removeButton(
        edge: HudToolbarDockEdge,
        actionId: String,
    ): HudToolbarLayoutSettings {
        val n = normalized()
        val canonical = HudToolbarActionIds.normalizeId(actionId) ?: return n
        val current = n.buttonsFor(edge)
        if (canonical !in current) return n
        return n.withButtons(edge, current.filterNot { it == canonical })
    }

    fun moveButtonUp(
        edge: HudToolbarDockEdge,
        actionId: String,
    ): HudToolbarLayoutSettings {
        val n = normalized()
        val canonical = HudToolbarActionIds.normalizeId(actionId) ?: return n
        val current = n.buttonsFor(edge)
        val index = current.indexOf(canonical)
        if (index <= 0) return n
        val mutable = current.toMutableList()
        val previous = mutable[index - 1]
        mutable[index - 1] = canonical
        mutable[index] = previous
        return n.withButtons(edge, mutable)
    }

    fun moveButtonDown(
        edge: HudToolbarDockEdge,
        actionId: String,
    ): HudToolbarLayoutSettings {
        val n = normalized()
        val canonical = HudToolbarActionIds.normalizeId(actionId) ?: return n
        val current = n.buttonsFor(edge)
        val index = current.indexOf(canonical)
        if (index < 0 || index >= current.lastIndex) return n
        val mutable = current.toMutableList()
        val next = mutable[index + 1]
        mutable[index + 1] = canonical
        mutable[index] = next
        return n.withButtons(edge, mutable)
    }

    /** Serializes this normalized toolbar layout to a versioned JSON payload for SharedPreferences. */
    fun encodeJson(): String {
        val n = normalized()
        val root = buildJsonObject {
            put("version", n.version)
            put("bottom", encodeStringArray(n.bottomButtons))
            put("left", encodeStringArray(n.leftButtons))
            put("right", encodeStringArray(n.rightButtons))
            put("bottomDisplayMode", n.bottomDisplayMode.key)
            put("leftDisplayMode", n.leftDisplayMode.key)
            put("rightDisplayMode", n.rightDisplayMode.key)
        }
        return CODEC_JSON.encodeToString(JsonObject.serializer(), root)
    }

    companion object {
        const val CURRENT_VERSION: Int = 1
        const val MAX_BOTTOM_BUTTONS: Int = 10
        const val MAX_SIDE_DOCK_BUTTONS: Int = 8

        val DEFAULT: HudToolbarLayoutSettings = HudToolbarLayoutSettings().normalized()

        private val CODEC_JSON: Json = Json {
            ignoreUnknownKeys = true
            isLenient = false
        }

        private fun normalizeDockList(
            raw: List<String>,
            maxCount: Int,
            allowedActionIds: Set<String>,
        ): List<String> {
            val seen = LinkedHashSet<String>(raw.size.coerceAtMost(maxCount))
            for (item in raw) {
                val canonical = HudToolbarActionIds.normalizeId(item, allowedActionIds) ?: continue
                if (canonical in seen) continue
                val _ = seen.add(canonical)
                if (seen.size >= maxCount) break
            }
            return seen.toList()
        }

        private fun encodeStringArray(items: List<String>): JsonArray = buildJsonArray {
            for (item in items) {
                add(JsonPrimitive(item))
            }
        }

        /**
         * Decodes a persisted versioned JSON payload, recovering safely to [DEFAULT] on corrupt,
         * blank, or unsupported JSON while stripping unknown or duplicate action IDs.
         */
        fun decodeJson(raw: String?): HudToolbarLayoutSettings {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return DEFAULT
            val root = runCatching { CODEC_JSON.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                ?: return DEFAULT
            val version = root["version"]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
                ?: CURRENT_VERSION
            if (version < 1) return DEFAULT

            val bottom = decodeStringArray(root["bottom"]) ?: HudToolbarActionIds.DEFAULT_BOTTOM_BUTTONS
            val left = decodeStringArray(root["left"]).orEmpty()
            val right = decodeStringArray(root["right"]).orEmpty()

            return HudToolbarLayoutSettings(
                version = CURRENT_VERSION,
                bottomButtons = bottom,
                leftButtons = left,
                rightButtons = right,
                bottomDisplayMode = HudToolbarDisplayMode.fromKey(root.stringField("bottomDisplayMode")),
                leftDisplayMode = HudToolbarDisplayMode.fromKey(root.stringField("leftDisplayMode")),
                rightDisplayMode = HudToolbarDisplayMode.fromKey(root.stringField("rightDisplayMode")),
            ).normalized()
        }

        private fun decodeStringArray(element: kotlinx.serialization.json.JsonElement?): List<String>? {
            val array = element as? JsonArray ?: return null
            return buildList(array.size) {
                for (item in array) {
                    val value = (item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                    add(value)
                }
            }
        }

        private fun JsonObject.stringField(name: String): String? {
            val primitive = this[name] as? JsonPrimitive ?: return null
            if (!primitive.isString) return null
            return primitive.content
        }
    }
}
