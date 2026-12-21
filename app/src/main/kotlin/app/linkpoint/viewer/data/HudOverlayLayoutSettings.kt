package app.linkpoint.viewer.data

import app.linkpoint.core.scene.HudLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Curated edge-padding presets for repositioning HUD overlays inward from screen edges,
 * notches, curved display bezels, and bottom controls.
 */
enum class HudOverlayPaddingPreset(
    val key: String,
    val horizontalPadding: Float,
    val topPadding: Float,
    val bottomPadding: Float,
) {
    NONE(
        key = "none",
        horizontalPadding = 0f,
        topPadding = 0f,
        bottomPadding = 0f,
    ),
    COMPACT(
        key = "compact",
        horizontalPadding = 0.04f,
        topPadding = 0.06f,
        bottomPadding = 0.08f,
    ),
    COMFORTABLE(
        key = "comfortable",
        horizontalPadding = 0.08f,
        topPadding = 0.12f,
        bottomPadding = 0.16f,
    ),
    SAFE_INSET(
        key = "safe_inset",
        horizontalPadding = 0.14f,
        topPadding = 0.18f,
        bottomPadding = 0.22f,
    ),
    ;

    companion object {
        fun fromKey(key: String?): HudOverlayPaddingPreset? = entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

/**
 * Persisted HUD overlay scaling and edge-padding settings applied consistently to:
 * - Worn Second Life 3D HUD attachments via [globalScale] (Filament + OpenGL ES renderers, ray picking, and TalkBack bounds).
 * - 2D World cockpit HUD overlay insets (bounded safely to protect touch targets and layout gutters).
 * - Independent per-cluster 2D HUD scale factors (`0.75f..1.40f`) for all six 2D cockpit clusters.
 */
data class HudOverlayLayoutSettings(
    val globalScale: Float = DEFAULT_GLOBAL_SCALE,
    val horizontalPadding: Float = DEFAULT_PADDING,
    val topPadding: Float = DEFAULT_PADDING,
    val bottomPadding: Float = DEFAULT_PADDING,
    val topEssentialsScale: Float = DEFAULT_CLUSTER_SCALE,
    val movementPadScale: Float = DEFAULT_CLUSTER_SCALE,
    val actionClusterScale: Float = DEFAULT_CLUSTER_SCALE,
    val chatBarScale: Float = DEFAULT_CLUSTER_SCALE,
    val minimapScale: Float = DEFAULT_CLUSTER_SCALE,
    val perfOverlayScale: Float = DEFAULT_CLUSTER_SCALE,
) {
    /** Returns a copy with all fields validated and clamped within safe bounds. */
    fun normalized(): HudOverlayLayoutSettings = HudOverlayLayoutSettings(
        globalScale = if (globalScale.isFinite()) {
            globalScale.coerceIn(MIN_GLOBAL_SCALE, MAX_GLOBAL_SCALE)
        } else {
            DEFAULT_GLOBAL_SCALE
        },
        horizontalPadding = clampPadding(horizontalPadding),
        topPadding = clampPadding(topPadding),
        bottomPadding = clampPadding(bottomPadding),
        topEssentialsScale = clampClusterScale(topEssentialsScale),
        movementPadScale = clampClusterScale(movementPadScale),
        actionClusterScale = clampClusterScale(actionClusterScale),
        chatBarScale = clampClusterScale(chatBarScale),
        minimapScale = clampClusterScale(minimapScale),
        perfOverlayScale = clampClusterScale(perfOverlayScale),
    )

    val isDefault: Boolean
        get() = abs(globalScale - DEFAULT_GLOBAL_SCALE) < EPSILON &&
            horizontalPadding < EPSILON &&
            topPadding < EPSILON &&
            bottomPadding < EPSILON &&
            abs(topEssentialsScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(movementPadScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(actionClusterScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(chatBarScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(minimapScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(perfOverlayScale - DEFAULT_CLUSTER_SCALE) < EPSILON

    val globalScalePercent: Int
        get() = (normalized().globalScale * 100f).roundToInt()

    val topEssentialsScalePercent: Int
        get() = (normalized().topEssentialsScale * 100f).roundToInt()

    val movementPadScalePercent: Int
        get() = (normalized().movementPadScale * 100f).roundToInt()

    val actionClusterScalePercent: Int
        get() = (normalized().actionClusterScale * 100f).roundToInt()

    val chatBarScalePercent: Int
        get() = (normalized().chatBarScale * 100f).roundToInt()

    val minimapScalePercent: Int
        get() = (normalized().minimapScale * 100f).roundToInt()

    val perfOverlayScalePercent: Int
        get() = (normalized().perfOverlayScale * 100f).roundToInt()

    val horizontalPaddingPercent: Int
        get() = (normalized().horizontalPadding * 100f).roundToInt()

    val topPaddingPercent: Int
        get() = (normalized().topPadding * 100f).roundToInt()

    val bottomPaddingPercent: Int
        get() = (normalized().bottomPadding * 100f).roundToInt()

    /** Extra dp inset applied to 2D WorldScreen cockpit overlays along left/right edges (0..24dp). */
    val overlayExtraHorizontalInsetDp: Int
        get() = (normalized().horizontalPadding * OVERLAY_DP_MULTIPLIER).roundToInt()

    /** Extra dp inset applied to 2D WorldScreen top HUD overlays (0..24dp). */
    val overlayExtraTopInsetDp: Int
        get() = (normalized().topPadding * OVERLAY_DP_MULTIPLIER).roundToInt()

    /** Extra dp inset applied to 2D WorldScreen bottom HUD overlays (0..24dp). */
    val overlayExtraBottomInsetDp: Int
        get() = (normalized().bottomPadding * OVERLAY_DP_MULTIPLIER).roundToInt()

    /** Returns the matching [HudOverlayPaddingPreset], or `null` when custom slider values are active. */
    fun matchingPreset(): HudOverlayPaddingPreset? {
        val n = normalized()
        return HudOverlayPaddingPreset.entries.firstOrNull { preset ->
            abs(n.horizontalPadding - preset.horizontalPadding) <= PRESET_MATCH_TOLERANCE &&
                abs(n.topPadding - preset.topPadding) <= PRESET_MATCH_TOLERANCE &&
                abs(n.bottomPadding - preset.bottomPadding) <= PRESET_MATCH_TOLERANCE
        }
    }

    fun withPreset(preset: HudOverlayPaddingPreset): HudOverlayLayoutSettings = copy(
        horizontalPadding = preset.horizontalPadding,
        topPadding = preset.topPadding,
        bottomPadding = preset.bottomPadding,
    ).normalized()

    companion object {
        const val DEFAULT_GLOBAL_SCALE = 1.0f
        const val MIN_GLOBAL_SCALE = 0.50f
        const val MAX_GLOBAL_SCALE = 1.75f
        const val DEFAULT_CLUSTER_SCALE = 1.0f
        const val MIN_CLUSTER_SCALE = 0.75f
        const val MAX_CLUSTER_SCALE = 1.40f
        const val DEFAULT_PADDING = 0f
        const val MAX_PADDING = 0.30f
        private const val OVERLAY_DP_MULTIPLIER = 80f
        private const val EPSILON = 0.001f
        private const val PRESET_MATCH_TOLERANCE = 0.006f

        val DEFAULT = HudOverlayLayoutSettings()

        fun clampClusterScale(value: Float): Float = if (value.isFinite()) {
            value.coerceIn(MIN_CLUSTER_SCALE, MAX_CLUSTER_SCALE)
        } else {
            DEFAULT_CLUSTER_SCALE
        }

        private fun clampPadding(value: Float): Float = if (value.isFinite()) {
            value.coerceIn(0f, minOf(MAX_PADDING, HudLayout.MAX_EDGE_PADDING))
        } else {
            DEFAULT_PADDING
        }
    }
}

/**
 * Unified persisted visibility model for all six 2D World HUD clusters:
 * 1. Top Essentials Bar (`showTopEssentialsBar`)
 * 2. Movement Pad (`showMovementPad`)
 * 3. Action Cluster (`showActionCluster`)
 * 4. Bottom Chat Bar (`showBottomChatBar`)
 * 5. Mini-Map (`showMiniMap`, backed by legacy `minimap_visible`)
 * 6. Performance / Diagnostics overlays (`performanceMonitorEnabled`, `showRenderStats`,
 *    `showLagMeter`, backed by legacy `performance_monitor_enabled`, `show_render_stats`,
 *    and `show_lag_meter`).
 */
data class HudClusterVisibilitySettings(
    val showTopEssentialsBar: Boolean = DEFAULT_SHOW_TOP_ESSENTIALS_BAR,
    val showMovementPad: Boolean = DEFAULT_SHOW_MOVEMENT_PAD,
    val showActionCluster: Boolean = DEFAULT_SHOW_ACTION_CLUSTER,
    val showBottomChatBar: Boolean = DEFAULT_SHOW_BOTTOM_CHAT_BAR,
    val showMiniMap: Boolean = DEFAULT_SHOW_MINIMAP,
    val performanceMonitorEnabled: Boolean = DEFAULT_PERFORMANCE_MONITOR_ENABLED,
    val showRenderStats: Boolean = DEFAULT_SHOW_RENDER_STATS,
    val showLagMeter: Boolean = DEFAULT_SHOW_LAG_METER,
) {
    /** True when any performance or telemetry overlay (Perf Monitor, Render Stats, or Lag Meter) is enabled. */
    val showPerformanceOverlays: Boolean
        get() = performanceMonitorEnabled || showRenderStats || showLagMeter

    /** True when all four primary 2D HUD clusters are visible. */
    val allPrimaryClustersVisible: Boolean
        get() = showTopEssentialsBar && showMovementPad && showActionCluster && showBottomChatBar

    /** True when at least one primary 2D HUD cluster is hidden. */
    val hasHiddenPrimaryClusters: Boolean
        get() = !allPrimaryClustersVisible

    /** True when every visibility flag matches first-launch defaults. */
    val isDefault: Boolean
        get() = this == DEFAULT

    /** Restores all four primary 2D HUD clusters to visible while preserving opt-in Minimap and Performance toggles. */
    fun withAllPrimaryClustersShown(): HudClusterVisibilitySettings = copy(
        showTopEssentialsBar = true,
        showMovementPad = true,
        showActionCluster = true,
        showBottomChatBar = true,
    )

    companion object {
        const val DEFAULT_SHOW_TOP_ESSENTIALS_BAR = true
        const val DEFAULT_SHOW_MOVEMENT_PAD = true
        const val DEFAULT_SHOW_ACTION_CLUSTER = true
        const val DEFAULT_SHOW_BOTTOM_CHAT_BAR = true
        const val DEFAULT_SHOW_MINIMAP = false
        const val DEFAULT_PERFORMANCE_MONITOR_ENABLED = false
        const val DEFAULT_SHOW_RENDER_STATS = false
        const val DEFAULT_SHOW_LAG_METER = false

        val DEFAULT = HudClusterVisibilitySettings()
    }
}
