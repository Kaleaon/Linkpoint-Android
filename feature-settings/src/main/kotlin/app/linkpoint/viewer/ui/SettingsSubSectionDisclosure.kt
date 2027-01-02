package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Provides the active Settings search query to nested sub-panels so collapsed
 * [app.linkpoint.viewer.ui.components.ThemedAccordionSection] sub-sections can
 * auto-expand when their controls match the search query.
 */
val LocalSettingsSearchQuery = compositionLocalOf { "" }

enum class SettingsSubSectionArea(val contractKey: String) {
    GRAPHICS("graphics"),
    HUD_OVERLAY("hudOverlay"),
    CONTROLS("controls"),
    DEVELOPER("developer"),
    CHAT_AND_PRIVACY("chatAndPrivacy"),
}

/**
 * Canonical cross-platform sub-section IDs mirrored from
 * `Kaleaon/linkpoint-design/docs/declutter-contracts.v1.json` (`settingsPanels.subSections`).
 */
object SettingsSubSectionIds {
    // Graphics
    const val GRAPHICS_SAVED_PRESETS = "graphics_saved_presets"
    const val GRAPHICS_GENERAL_RENDER_ENGINE = "graphics_general_render_engine"
    const val GRAPHICS_GENERAL_DRAW_DISTANCE = "graphics_general_draw_distance"
    const val GRAPHICS_MESH_LOD_COMPLEXITY = "graphics_mesh_lod_complexity"
    const val GRAPHICS_MESH_AVATAR_QUALITY = "graphics_mesh_avatar_quality"
    const val GRAPHICS_MESH_STREAMING_SKINNING = "graphics_mesh_streaming_skinning"
    const val GRAPHICS_LIGHTING_SKY_SHADOWS = "graphics_lighting_sky_shadows"
    const val GRAPHICS_LIGHTING_POST_PROCESSING = "graphics_lighting_post_processing"
    const val GRAPHICS_LIGHTING_AA_SSAO_SSR = "graphics_lighting_aa_ssao_ssr"
    const val GRAPHICS_LIGHTING_AURORA_SHADERS = "graphics_lighting_aurora_shaders"
    const val GRAPHICS_HARDWARE_MEMORY_TEXTURES = "graphics_hardware_memory_textures"
    const val GRAPHICS_HARDWARE_OPENXR_STEREO = "graphics_hardware_openxr_stereo"

    // HUD Overlay
    const val HUD_SCALE_AND_PADDING = "hud_scale_and_padding"
    const val HUD_CLUSTER_SCALES = "hud_cluster_scales"
    const val HUD_CLUSTER_VISIBILITY = "hud_cluster_visibility"

    // Controls
    const val CONTROLS_HARDWARE_INPUT = "controls_hardware_input"
    const val CONTROLS_DOUBLE_TAP_LAND = "controls_double_tap_land"
    const val CONTROLS_ACTION_WHEEL = "controls_action_wheel"
    const val CONTROLS_SENSITIVITY_AXES = "controls_sensitivity_axes"

    // Developer
    const val DEV_OVERVIEW = "dev_overview"
    const val DEV_3D_HUD = "dev_3d_hud"
    const val DEV_KEYPAD_MODE = "dev_keypad_mode"
    const val DEV_BEACONS_HIGHLIGHTS = "dev_beacons_highlights"
    const val DEV_RENDER_METADATA = "dev_render_metadata"
    const val DEV_PERF_MONITOR = "dev_perf_monitor"
    const val DEV_FILE_LOG_EXPORT = "dev_file_log_export"

    // Chat and Privacy
    const val CHAT_PRIVACY_COLOR_VISION = "chat_privacy_color_vision"
    const val CHAT_PRIVACY_ANTI_SPAM = "chat_privacy_anti_spam"
    const val CHAT_PRIVACY_LOOKAT = "chat_privacy_lookat"
}

data class SettingsSubSectionAreaDefaults(
    val defaultExpandedSections: List<String>,
    val defaultCollapsedSections: List<String>,
    val showActiveOverrideBadges: Boolean = true,
    val autoExpandOnSearchQuery: Boolean = true,
    val manualToggleOverridesSearchAutoExpand: Boolean = true,
) {
    val allSections: Set<String>
        get() = (defaultExpandedSections + defaultCollapsedSections).toSet()
}

object SettingsSubSectionContract {
    val DEFAULTS_BY_AREA: Map<SettingsSubSectionArea, SettingsSubSectionAreaDefaults> = mapOf(
        SettingsSubSectionArea.GRAPHICS to SettingsSubSectionAreaDefaults(
            defaultExpandedSections = listOf(
                SettingsSubSectionIds.GRAPHICS_GENERAL_RENDER_ENGINE,
                SettingsSubSectionIds.GRAPHICS_MESH_LOD_COMPLEXITY,
                SettingsSubSectionIds.GRAPHICS_LIGHTING_SKY_SHADOWS,
                SettingsSubSectionIds.GRAPHICS_HARDWARE_MEMORY_TEXTURES,
            ),
            defaultCollapsedSections = listOf(
                SettingsSubSectionIds.GRAPHICS_SAVED_PRESETS,
                SettingsSubSectionIds.GRAPHICS_GENERAL_DRAW_DISTANCE,
                SettingsSubSectionIds.GRAPHICS_MESH_AVATAR_QUALITY,
                SettingsSubSectionIds.GRAPHICS_MESH_STREAMING_SKINNING,
                SettingsSubSectionIds.GRAPHICS_LIGHTING_POST_PROCESSING,
                SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR,
                SettingsSubSectionIds.GRAPHICS_LIGHTING_AURORA_SHADERS,
                SettingsSubSectionIds.GRAPHICS_HARDWARE_OPENXR_STEREO,
            ),
        ),
        SettingsSubSectionArea.HUD_OVERLAY to SettingsSubSectionAreaDefaults(
            defaultExpandedSections = emptyList(),
            defaultCollapsedSections = listOf(
                SettingsSubSectionIds.HUD_SCALE_AND_PADDING,
                SettingsSubSectionIds.HUD_CLUSTER_SCALES,
                SettingsSubSectionIds.HUD_CLUSTER_VISIBILITY,
            ),
        ),
        SettingsSubSectionArea.CONTROLS to SettingsSubSectionAreaDefaults(
            defaultExpandedSections = listOf(
                SettingsSubSectionIds.CONTROLS_HARDWARE_INPUT,
            ),
            defaultCollapsedSections = listOf(
                SettingsSubSectionIds.CONTROLS_DOUBLE_TAP_LAND,
                SettingsSubSectionIds.CONTROLS_ACTION_WHEEL,
                SettingsSubSectionIds.CONTROLS_SENSITIVITY_AXES,
            ),
        ),
        SettingsSubSectionArea.DEVELOPER to SettingsSubSectionAreaDefaults(
            defaultExpandedSections = listOf(
                SettingsSubSectionIds.DEV_OVERVIEW,
            ),
            defaultCollapsedSections = listOf(
                SettingsSubSectionIds.DEV_3D_HUD,
                SettingsSubSectionIds.DEV_KEYPAD_MODE,
                SettingsSubSectionIds.DEV_BEACONS_HIGHLIGHTS,
                SettingsSubSectionIds.DEV_RENDER_METADATA,
                SettingsSubSectionIds.DEV_PERF_MONITOR,
                SettingsSubSectionIds.DEV_FILE_LOG_EXPORT,
            ),
        ),
        SettingsSubSectionArea.CHAT_AND_PRIVACY to SettingsSubSectionAreaDefaults(
            defaultExpandedSections = emptyList(),
            defaultCollapsedSections = listOf(
                SettingsSubSectionIds.CHAT_PRIVACY_COLOR_VISION,
                SettingsSubSectionIds.CHAT_PRIVACY_ANTI_SPAM,
                SettingsSubSectionIds.CHAT_PRIVACY_LOOKAT,
            ),
        ),
    )

    val SEARCH_KEYWORDS_BY_SECTION: Map<String, List<String>> = mapOf(
        SettingsSubSectionIds.GRAPHICS_SAVED_PRESETS to listOf("saved", "preset", "presets", "profile", "bookmark"),
        SettingsSubSectionIds.GRAPHICS_GENERAL_RENDER_ENGINE to listOf("render", "engine", "filament", "vulkan", "opengl", "gles", "pbr", "telemetry"),
        SettingsSubSectionIds.GRAPHICS_GENERAL_DRAW_DISTANCE to listOf("draw", "distance", "progressive", "objects", "dynamic", "resolution", "preload", "background"),
        SettingsSubSectionIds.GRAPHICS_MESH_LOD_COMPLEXITY to listOf("lod", "mesh", "detail", "fov", "arc", "complexity", "jellydoll", "impostor", "impostors"),
        SettingsSubSectionIds.GRAPHICS_MESH_AVATAR_QUALITY to listOf("avatar", "quality", "physics", "friends", "attachments", "render"),
        SettingsSubSectionIds.GRAPHICS_MESH_STREAMING_SKINNING to listOf("gpu", "skinning", "bone", "animesh", "progressive", "silhouette", "load-in"),
        SettingsSubSectionIds.GRAPHICS_LIGHTING_SKY_SHADOWS to listOf("sky", "ibl", "atmospheric", "lights", "local", "attached", "shadow", "shadows"),
        SettingsSubSectionIds.GRAPHICS_LIGHTING_POST_PROCESSING to listOf("glow", "bloom", "bounce", "tint", "exposure", "adaptive"),
        SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR to listOf("anti-aliasing", "antialiasing", "aa", "fxaa", "msaa", "ssao", "ambient", "occlusion", "ssr", "reflections"),
        SettingsSubSectionIds.GRAPHICS_LIGHTING_AURORA_SHADERS to listOf("aurora", "shader", "shaders", "god", "rays", "fog", "bloom"),
        SettingsSubSectionIds.GRAPHICS_HARDWARE_MEMORY_TEXTURES to listOf("vram", "memory", "texture", "resolution", "dimension"),
        SettingsSubSectionIds.GRAPHICS_HARDWARE_OPENXR_STEREO to listOf("openxr", "xr", "stereo", "dual-eye", "ipd", "head", "tracking", "imu"),
        SettingsSubSectionIds.HUD_SCALE_AND_PADDING to listOf("hud", "scale", "global", "padding", "horizontal", "top", "bottom"),
        SettingsSubSectionIds.HUD_CLUSTER_SCALES to listOf("hud", "cluster", "scale", "minimap", "movement", "chat", "macro", "toolbar", "radar", "captions"),
        SettingsSubSectionIds.HUD_CLUSTER_VISIBILITY to listOf("hud", "visibility", "cluster", "show", "hide", "minimap", "performance", "camera", "captions", "radar"),
        SettingsSubSectionIds.CONTROLS_HARDWARE_INPUT to listOf("hardware", "keyboard", "gamepad", "controller", "fly", "teleport", "run"),
        SettingsSubSectionIds.CONTROLS_DOUBLE_TAP_LAND to listOf("double-tap", "double", "tap", "land", "map", "teleport"),
        SettingsSubSectionIds.CONTROLS_ACTION_WHEEL to listOf("action", "wheel", "radial", "slots"),
        SettingsSubSectionIds.CONTROLS_SENSITIVITY_AXES to listOf("sensitivity", "deadzone", "axes", "turn", "invert", "camera", "constraints", "mouselook"),
        SettingsSubSectionIds.DEV_OVERVIEW to listOf("developer", "overview", "mcp", "debug", "logging"),
        SettingsSubSectionIds.DEV_3D_HUD to listOf("3d", "diagnostic", "hud", "mouselook"),
        SettingsSubSectionIds.DEV_KEYPAD_MODE to listOf("keypad", "flip", "softkey", "preview"),
        SettingsSubSectionIds.DEV_BEACONS_HIGHLIGHTS to listOf("beacon", "beacons", "wireframe", "physics", "transparent", "highlight", "updates"),
        SettingsSubSectionIds.DEV_RENDER_METADATA to listOf("render", "metadata", "geometry", "rigging", "probes", "textures"),
        SettingsSubSectionIds.DEV_PERF_MONITOR to listOf("performance", "perf", "monitor", "overlay", "texture", "console"),
        SettingsSubSectionIds.DEV_FILE_LOG_EXPORT to listOf("file", "log", "export", "crash", "capture", "bug", "report", "offline", "grid"),
        SettingsSubSectionIds.CHAT_PRIVACY_COLOR_VISION to listOf("color", "colour", "vision", "protanopia", "deuteranopia", "tritanopia", "accessibility"),
        SettingsSubSectionIds.CHAT_PRIVACY_ANTI_SPAM to listOf("anti-spam", "antispam", "spam", "grief", "threshold", "newline", "unblock"),
        SettingsSubSectionIds.CHAT_PRIVACY_LOOKAT to listOf("lookat", "look", "crosshair", "crosshairs", "selection", "beam", "pointat", "privacy", "chatter"),
    )

    private val defaultExpandedSet: Set<String> = DEFAULTS_BY_AREA.values
        .flatMap { it.defaultExpandedSections }
        .toSet()

    fun isDefaultExpanded(sectionId: String): Boolean = sectionId in defaultExpandedSet

    fun defaultsFor(area: SettingsSubSectionArea): SettingsSubSectionAreaDefaults = DEFAULTS_BY_AREA.getValue(area)
}

fun matchesSettingsSubSectionSearch(
    searchQuery: String,
    sectionSearchTokens: List<String>,
): Boolean {
    val trimmed = searchQuery.trim()
    if (trimmed.isEmpty()) return false
    val queryTokens = trimmed.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (queryTokens.isEmpty()) return false
    val normalizedSectionTokens = sectionSearchTokens.map { it.lowercase() }
    return queryTokens.all { q ->
        normalizedSectionTokens.any { token -> token.contains(q) }
    }
}

/**
 * Pure contract-driven disclosure resolver for Settings sub-section accordions.
 *
 * Precedence:
 * 1. Explicit user toggle in [manualOverrides] (`manualToggleOverridesSearchAutoExpand = true`).
 * 2. Active Settings [searchQuery] matching [sectionSearchTokens] (`autoExpandOnSearchQuery = true`).
 * 3. Canonical contract default ([defaultExpanded]).
 */
fun resolveSettingsSubSectionExpanded(
    sectionId: String,
    defaultExpanded: Boolean = SettingsSubSectionContract.isDefaultExpanded(sectionId),
    searchQuery: String = "",
    sectionSearchTokens: List<String> = SettingsSubSectionContract.SEARCH_KEYWORDS_BY_SECTION[sectionId].orEmpty(),
    manualOverrides: Map<String, Boolean> = emptyMap(),
): Boolean {
    manualOverrides[sectionId]?.let { return it }
    if (matchesSettingsSubSectionSearch(searchQuery, sectionSearchTokens)) {
        return true
    }
    return defaultExpanded
}

@Stable
class SettingsSubSectionDisclosureState internal constructor(
    private val searchQueryProvider: () -> String,
    private val manualOverridesState: MutableState<Map<String, Boolean>>,
) {
    var manualOverrides: Map<String, Boolean> by manualOverridesState

    fun isExpanded(
        sectionId: String,
        defaultExpanded: Boolean = SettingsSubSectionContract.isDefaultExpanded(sectionId),
        extraSearchTokens: List<String> = emptyList(),
    ): Boolean {
        val baseTokens = SettingsSubSectionContract.SEARCH_KEYWORDS_BY_SECTION[sectionId].orEmpty()
        val combinedTokens = if (extraSearchTokens.isEmpty()) baseTokens else baseTokens + extraSearchTokens
        return resolveSettingsSubSectionExpanded(
            sectionId = sectionId,
            defaultExpanded = defaultExpanded,
            searchQuery = searchQueryProvider(),
            sectionSearchTokens = combinedTokens,
            manualOverrides = manualOverrides,
        )
    }

    fun toggle(
        sectionId: String,
        defaultExpanded: Boolean = SettingsSubSectionContract.isDefaultExpanded(sectionId),
        extraSearchTokens: List<String> = emptyList(),
    ) {
        val currentlyExpanded = isExpanded(
            sectionId = sectionId,
            defaultExpanded = defaultExpanded,
            extraSearchTokens = extraSearchTokens,
        )
        manualOverrides = manualOverrides + (sectionId to !currentlyExpanded)
    }
}

@Composable
fun rememberSettingsSubSectionDisclosureState(
    searchQuery: String = LocalSettingsSearchQuery.current,
): SettingsSubSectionDisclosureState {
    val latestQueryState = remember { mutableStateOf(searchQuery) }
    val manualOverridesState = rememberSaveable(
        stateSaver = listSaver(
            save = { map -> map.entries.map { (k, v) -> "$k=${if (v) "1" else "0"}" } },
            restore = { saved ->
                buildMap {
                    for (entry in saved) {
                        val idx = entry.lastIndexOf('=')
                        if (idx > 0) {
                            this[entry.substring(0, idx)] = entry.substring(idx + 1) == "1"
                        }
                    }
                }
            },
        ),
    ) {
        mutableStateOf(emptyMap<String, Boolean>())
    }
    if (latestQueryState.value != searchQuery) {
        latestQueryState.value = searchQuery
        manualOverridesState.value = emptyMap()
    }
    return remember(latestQueryState, manualOverridesState) {
        SettingsSubSectionDisclosureState(
            searchQueryProvider = { latestQueryState.value },
            manualOverridesState = manualOverridesState,
        )
    }
}
