package app.linkpoint.viewer.data

import app.linkpoint.core.scene.HudLayout
import app.linkpoint.viewer.audio.SoundRadarMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Viewport orientation profile for persisted 2D HUD cluster coordinates.
 *
 * [PORTRAIT] applies whenever viewport height is greater than or equal to width (including
 * square or unspecified dimensions). [LANDSCAPE] applies when viewport width exceeds height.
 */
enum class Hud2dLayoutOrientation(
    val key: String,
) {
    PORTRAIT("portrait"),
    LANDSCAPE("landscape"),
    ;

    companion object {
        val DEFAULT: Hud2dLayoutOrientation = PORTRAIT

        fun fromViewport(
            viewportWidthDp: Float,
            viewportHeightDp: Float,
        ): Hud2dLayoutOrientation = if (
            viewportWidthDp.isFinite() &&
            viewportHeightDp.isFinite() &&
            viewportWidthDp > viewportHeightDp
        ) {
            LANDSCAPE
        } else {
            PORTRAIT
        }

        fun fromKey(key: String?): Hud2dLayoutOrientation = entries.firstOrNull {
            it.key.equals(key?.trim(), ignoreCase = true) ||
                it.name.equals(key?.trim(), ignoreCase = true)
        } ?: DEFAULT
    }
}

/**
 * Identifiers for the ten independently positionable 2D World HUD clusters (six primary clusters
 * plus four promoted bounded secondary overlays).
 */
enum class Hud2dClusterId(
    val key: String,
) {
    TOP_ESSENTIALS("top_essentials"),
    MOVEMENT_PAD("movement_pad"),
    ACTION_CLUSTER("action_cluster"),
    CHAT_BAR("chat_bar"),
    MINIMAP("minimap"),
    PERF_LAG("perf_lag"),
    DESKTOP_CAMERA_HUD("desktop_camera_hud"),
    MACRO_STRIP("macro_strip"),
    VOICE_CAPTIONS("voice_captions"),
    HOP_ITINERARY("hop_itinerary"),
    ;

    companion object {
        fun fromKey(key: String?): Hud2dClusterId? = entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) }
    }
}

/**
 * Normalized `[0f, 1f]` safe-area grid coordinate for a 2D HUD cluster.
 *
 * `x = 0f` aligns with the safe-area start edge, `x = 0.5f` centers horizontally, and `x = 1f`
 * aligns with the safe-area end edge. `y = 0f` aligns with the safe-area top edge and `y = 1f`
 * aligns with the safe-area bottom edge.
 */
data class Hud2dClusterPosition(
    val x: Float,
    val y: Float,
) {
    val isFinite: Boolean
        get() = x.isFinite() && y.isFinite()

    fun clamped(): Hud2dClusterPosition = Hud2dClusterPosition(
        x = if (x.isFinite()) x.coerceIn(0f, 1f) else 0f,
        y = if (y.isFinite()) y.coerceIn(0f, 1f) else 0f,
    )

    fun snapped(
        columns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
        rows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
    ): Hud2dClusterPosition {
        val safeCols = columns.coerceAtLeast(1)
        val safeRows = rows.coerceAtLeast(1)
        val clamped = clamped()
        val col = (clamped.x * safeCols).roundToInt().coerceIn(0, safeCols)
        val row = (clamped.y * safeRows).roundToInt().coerceIn(0, safeRows)
        return Hud2dClusterPosition(
            x = col.toFloat() / safeCols.toFloat(),
            y = row.toFloat() / safeRows.toFloat(),
        )
    }

    fun cellIndices(
        columns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
        rows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
    ): Pair<Int, Int> {
        val safeCols = columns.coerceAtLeast(1)
        val safeRows = rows.coerceAtLeast(1)
        val clamped = clamped()
        return (clamped.x * safeCols).roundToInt().coerceIn(0, safeCols) to
            (clamped.y * safeRows).roundToInt().coerceIn(0, safeRows)
    }

    fun nudged(
        dxCells: Int,
        dyCells: Int,
        columns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
        rows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
    ): Hud2dClusterPosition {
        val safeCols = columns.coerceAtLeast(1)
        val safeRows = rows.coerceAtLeast(1)
        val (col, row) = cellIndices(safeCols, safeRows)
        val nextCol = (col + dxCells).coerceIn(0, safeCols)
        val nextRow = (row + dyCells).coerceIn(0, safeRows)
        return Hud2dClusterPosition(
            x = nextCol.toFloat() / safeCols.toFloat(),
            y = nextRow.toFloat() / safeRows.toFloat(),
        )
    }
}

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
 * One-handed thumb-arc HUD docking mode for compact portrait phones.
 *
 * When active (`LEFT_THUMB` or `RIGHT_THUMB`) on a flat compact portrait phone, primary movement,
 * Cam/Fly/3D-HUD actions, top utilities, and interactive banners dock into the chosen lower thumb
 * arc while leaving the upper viewport unobstructed. Automatically suspended on landscape phones,
 * tablets, foldables in book/tabletop posture, and desktop floaters.
 */
enum class OneHandedHudMode(
    val key: String,
) {
    OFF("off"),
    LEFT_THUMB("left_thumb"),
    RIGHT_THUMB("right_thumb"),
    ;

    val isActive: Boolean
        get() = this != OFF

    fun swapped(): OneHandedHudMode = when (this) {
        LEFT_THUMB -> RIGHT_THUMB
        RIGHT_THUMB -> LEFT_THUMB
        OFF -> OFF
    }

    companion object {
        val DEFAULT: OneHandedHudMode = OFF

        fun fromKey(key: String?): OneHandedHudMode = entries.firstOrNull {
            it.key.equals(key?.trim(), ignoreCase = true) ||
                it.name.equals(key?.trim(), ignoreCase = true)
        } ?: DEFAULT
    }
}

/**
 * Curated grid subdivision presets for 2D World HUD cluster snapping and directional nudging.
 */
enum class Hud2dGridDensity(
    val key: String,
    val columns: Int,
    val rows: Int,
) {
    COARSE(
        key = "coarse_4x4",
        columns = 4,
        rows = 4,
    ),
    STANDARD(
        key = "standard_6x6",
        columns = 6,
        rows = 6,
    ),
    FINE(
        key = "fine_8x8",
        columns = 8,
        rows = 8,
    ),
    ULTRA_FINE(
        key = "ultra_fine_12x12",
        columns = 12,
        rows = 12,
    ),
    ;

    companion object {
        val DEFAULT: Hud2dGridDensity = STANDARD

        fun fromKey(key: String?): Hud2dGridDensity {
            val normalized = key?.trim() ?: return DEFAULT
            return entries.firstOrNull {
                it.key.equals(normalized, ignoreCase = true) ||
                    it.name.equals(normalized, ignoreCase = true)
            } ?: DEFAULT
        }
    }
}

/**
 * Persisted HUD overlay scaling, edge-padding, and custom 2D HUD cluster grid coordinates
 * applied consistently to:
 * - Worn Second Life 3D HUD attachments via [globalScale] (Filament + OpenGL ES renderers, ray picking, and TalkBack bounds).
 * - 2D World cockpit HUD overlay insets and customizable drag-to-snap grid positions (bounded safely to protect touch targets and layout gutters).
 * - Independent per-cluster 2D HUD scale factors (`0.75f..1.40f`) for all six 2D cockpit clusters.
 * - One-handed thumb-arc HUD docking mode ([oneHandedMode]) for compact portrait phones.
 */
data class HudOverlayLayoutSettings(
    val globalScale: Float = DEFAULT_GLOBAL_SCALE,
    val horizontalPadding: Float = DEFAULT_PADDING,
    val topPadding: Float = DEFAULT_PADDING,
    val bottomPadding: Float = DEFAULT_PADDING,
    val clusterPositions: Map<Hud2dClusterId, Hud2dClusterPosition> = emptyMap(),
    val landscapeClusterPositions: Map<Hud2dClusterId, Hud2dClusterPosition> = emptyMap(),
    val topEssentialsScale: Float = DEFAULT_CLUSTER_SCALE,
    val movementPadScale: Float = DEFAULT_CLUSTER_SCALE,
    val actionClusterScale: Float = DEFAULT_CLUSTER_SCALE,
    val chatBarScale: Float = DEFAULT_CLUSTER_SCALE,
    val minimapScale: Float = DEFAULT_CLUSTER_SCALE,
    val perfOverlayScale: Float = DEFAULT_CLUSTER_SCALE,
    val desktopCameraHudScale: Float = DEFAULT_CLUSTER_SCALE,
    val macroStripScale: Float = DEFAULT_CLUSTER_SCALE,
    val voiceCaptionsScale: Float = DEFAULT_CLUSTER_SCALE,
    val hopItineraryScale: Float = DEFAULT_CLUSTER_SCALE,
    val soundRadarScale: Float = DEFAULT_CLUSTER_SCALE,
    val sideToolbarScale: Float = DEFAULT_CLUSTER_SCALE,
    val oneHandedMode: OneHandedHudMode = OneHandedHudMode.DEFAULT,
    val gridDensity: Hud2dGridDensity = Hud2dGridDensity.DEFAULT,
    val snapToGrid: Boolean = DEFAULT_SNAP_TO_GRID,
) {
    val gridColumns: Int
        get() = gridDensity.columns

    val gridRows: Int
        get() = gridDensity.rows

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
        clusterPositions = normalizeClusterPositions(clusterPositions),
        landscapeClusterPositions = normalizeClusterPositions(landscapeClusterPositions),
        topEssentialsScale = clampClusterScale(topEssentialsScale),
        movementPadScale = clampClusterScale(movementPadScale),
        actionClusterScale = clampClusterScale(actionClusterScale),
        chatBarScale = clampClusterScale(chatBarScale),
        minimapScale = clampClusterScale(minimapScale),
        perfOverlayScale = clampClusterScale(perfOverlayScale),
        desktopCameraHudScale = clampClusterScale(desktopCameraHudScale),
        macroStripScale = clampClusterScale(macroStripScale),
        voiceCaptionsScale = clampClusterScale(voiceCaptionsScale),
        hopItineraryScale = clampClusterScale(hopItineraryScale),
        soundRadarScale = clampClusterScale(soundRadarScale),
        sideToolbarScale = clampClusterScale(sideToolbarScale),
        oneHandedMode = oneHandedMode,
        gridDensity = gridDensity,
        snapToGrid = snapToGrid,
    )

    val isDefault: Boolean
        get() = abs(globalScale - DEFAULT_GLOBAL_SCALE) < EPSILON &&
            horizontalPadding < EPSILON &&
            topPadding < EPSILON &&
            bottomPadding < EPSILON &&
            clusterPositions.isEmpty() &&
            landscapeClusterPositions.isEmpty() &&
            abs(topEssentialsScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(movementPadScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(actionClusterScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(chatBarScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(minimapScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(perfOverlayScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(desktopCameraHudScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(macroStripScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(voiceCaptionsScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(hopItineraryScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(soundRadarScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            abs(sideToolbarScale - DEFAULT_CLUSTER_SCALE) < EPSILON &&
            oneHandedMode == OneHandedHudMode.DEFAULT &&
            gridDensity == Hud2dGridDensity.DEFAULT &&
            snapToGrid == DEFAULT_SNAP_TO_GRID

    val hasCustomClusterPositions: Boolean
        get() = clusterPositions.isNotEmpty() || landscapeClusterPositions.isNotEmpty()

    fun clusterPositionsFor(
        orientation: Hud2dLayoutOrientation,
    ): Map<Hud2dClusterId, Hud2dClusterPosition> = when (orientation) {
        Hud2dLayoutOrientation.PORTRAIT -> clusterPositions
        Hud2dLayoutOrientation.LANDSCAPE -> landscapeClusterPositions
    }

    fun clusterPositionFor(
        clusterId: Hud2dClusterId,
        orientation: Hud2dLayoutOrientation,
    ): Hud2dClusterPosition? = clusterPositionsFor(orientation)[clusterId]

    fun hasCustomClusterPositions(
        orientation: Hud2dLayoutOrientation,
    ): Boolean = clusterPositionsFor(orientation).isNotEmpty()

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

    val desktopCameraHudScalePercent: Int
        get() = (normalized().desktopCameraHudScale * 100f).roundToInt()

    val macroStripScalePercent: Int
        get() = (normalized().macroStripScale * 100f).roundToInt()

    val voiceCaptionsScalePercent: Int
        get() = (normalized().voiceCaptionsScale * 100f).roundToInt()

    val hopItineraryScalePercent: Int
        get() = (normalized().hopItineraryScale * 100f).roundToInt()

    val soundRadarScalePercent: Int
        get() = (normalized().soundRadarScale * 100f).roundToInt()

    val sideToolbarScalePercent: Int
        get() = (normalized().sideToolbarScale * 100f).roundToInt()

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

    fun withOneHandedMode(mode: OneHandedHudMode): HudOverlayLayoutSettings = copy(
        oneHandedMode = mode,
    ).normalized()

    fun withSwappedOneHandedHand(): HudOverlayLayoutSettings = copy(
        oneHandedMode = oneHandedMode.swapped(),
    ).normalized()

    fun withGridDensity(density: Hud2dGridDensity): HudOverlayLayoutSettings = copy(
        gridDensity = density,
    ).normalized()

    fun withSnapToGrid(enabled: Boolean): HudOverlayLayoutSettings = copy(
        snapToGrid = enabled,
    ).normalized()

    fun withClusterPositions(
        positions: Map<Hud2dClusterId, Hud2dClusterPosition>,
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ): HudOverlayLayoutSettings = when (orientation) {
        Hud2dLayoutOrientation.PORTRAIT -> copy(clusterPositions = positions).normalized()
        Hud2dLayoutOrientation.LANDSCAPE -> copy(landscapeClusterPositions = positions).normalized()
    }

    fun withClusterPosition(
        clusterId: Hud2dClusterId,
        position: Hud2dClusterPosition,
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ): HudOverlayLayoutSettings {
        if (!position.isFinite) return normalized()
        val updated = LinkedHashMap(clusterPositionsFor(orientation))
        updated[clusterId] = position.clamped()
        return withClusterPositions(updated, orientation)
    }

    fun withoutClusterPosition(
        clusterId: Hud2dClusterId,
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ): HudOverlayLayoutSettings {
        val current = clusterPositionsFor(orientation)
        if (clusterId !in current) return normalized()
        val updated = LinkedHashMap(current)
        updated.remove(clusterId)
        return withClusterPositions(updated, orientation)
    }

    fun withClearedClusterPositions(
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ): HudOverlayLayoutSettings = if (clusterPositionsFor(orientation).isEmpty()) {
        normalized()
    } else {
        withClusterPositions(emptyMap(), orientation)
    }

    companion object {
        const val DEFAULT_GLOBAL_SCALE = 1.0f
        const val MIN_GLOBAL_SCALE = 0.50f
        const val MAX_GLOBAL_SCALE = 1.75f
        const val DEFAULT_CLUSTER_SCALE = 1.0f
        const val MIN_CLUSTER_SCALE = 0.75f
        const val MAX_CLUSTER_SCALE = 1.40f
        const val DEFAULT_PADDING = 0f
        const val MAX_PADDING = 0.30f
        const val DEFAULT_GRID_COLUMNS = 6
        const val DEFAULT_GRID_ROWS = 6
        const val DEFAULT_SNAP_TO_GRID = true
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

        fun normalizeClusterPositions(
            raw: Map<Hud2dClusterId, Hud2dClusterPosition>,
        ): Map<Hud2dClusterId, Hud2dClusterPosition> {
            if (raw.isEmpty()) return emptyMap()
            val cleaned = LinkedHashMap<Hud2dClusterId, Hud2dClusterPosition>(raw.size)
            for (clusterId in Hud2dClusterId.entries) {
                val pos = raw[clusterId] ?: continue
                if (!pos.isFinite) continue
                cleaned[clusterId] = pos.clamped()
            }
            return cleaned
        }

        fun encodeClusterPositions(
            positions: Map<Hud2dClusterId, Hud2dClusterPosition>,
        ): String {
            val cleaned = normalizeClusterPositions(positions)
            if (cleaned.isEmpty()) return ""
            return cleaned.entries.joinToString(separator = ";") { (id, pos) ->
                String.format(Locale.US, "%s=%.4f,%.4f", id.key, pos.x, pos.y)
            }
        }

        fun decodeClusterPositions(raw: String?): Map<Hud2dClusterId, Hud2dClusterPosition> {
            if (raw.isNullOrBlank()) return emptyMap()
            val decoded = LinkedHashMap<Hud2dClusterId, Hud2dClusterPosition>()
            for (entry in raw.split(';')) {
                val trimmed = entry.trim()
                if (trimmed.isEmpty()) continue
                val eqIndex = trimmed.indexOf('=')
                if (eqIndex <= 0 || eqIndex == trimmed.lastIndex) continue
                val clusterId = Hud2dClusterId.fromKey(trimmed.substring(0, eqIndex)) ?: continue
                val coords = trimmed.substring(eqIndex + 1).split(',')
                if (coords.size != 2) continue
                val x = coords[0].trim().toFloatOrNull() ?: continue
                val y = coords[1].trim().toFloatOrNull() ?: continue
                if (!x.isFinite() || !y.isFinite()) continue
                decoded[clusterId] = Hud2dClusterPosition(x, y).clamped()
            }
            return normalizeClusterPositions(decoded)
        }
    }
}

/**
 * Unified persisted visibility model for all 2D World HUD clusters and secondary overlays:
 * 1. Top Essentials Bar (`showTopEssentialsBar`)
 * 2. Movement Pad (`showMovementPad`)
 * 3. Action Cluster (`showActionCluster`)
 * 4. Bottom Chat Bar (`showBottomChatBar`)
 * 5. Mini-Map (`showMiniMap`, backed by legacy `minimap_visible`)
 * 6. Performance / Diagnostics overlays (`performanceOverlaysMasterVisible`, backed by
 *    `hud_show_performance_overlays`, gating `performanceMonitorEnabled`, `showRenderStats`,
 *    `showLagMeter`, backed by legacy `performance_monitor_enabled`, `show_render_stats`,
 *    and `show_lag_meter`)
 * 7. Inline CAM/GFX Strip (`showInlineCamGfxOverlay`)
 * 8. Desktop Camera Controls HUD (`showDesktopCameraHud`, backed by legacy `hud_show_desktop_camera_hud`)
 * 9. HUD Tap Macro Strip (`showMacroStrip`, backed by legacy `hud_macro_strip_visible`)
 * 10. Voice Live Captions (`showVoiceCaptions`, backed by legacy `voice_live_captions_enabled`)
 * 11. Hop Itinerary HUD Pill (`showHopItinerary`, backed by `hud_show_hop_itinerary`)
 * 12. Spatial Sound Radar (`soundRadarMode`, backed by legacy `sound_radar_mode`).
 */
data class HudClusterVisibilitySettings(
    val showTopEssentialsBar: Boolean = DEFAULT_SHOW_TOP_ESSENTIALS_BAR,
    val showMovementPad: Boolean = DEFAULT_SHOW_MOVEMENT_PAD,
    val showActionCluster: Boolean = DEFAULT_SHOW_ACTION_CLUSTER,
    val showBottomChatBar: Boolean = DEFAULT_SHOW_BOTTOM_CHAT_BAR,
    val showMiniMap: Boolean = DEFAULT_SHOW_MINIMAP,
    val performanceOverlaysMasterVisible: Boolean = DEFAULT_PERFORMANCE_OVERLAYS_MASTER_VISIBLE,
    val performanceMonitorEnabled: Boolean = DEFAULT_PERFORMANCE_MONITOR_ENABLED,
    val showRenderStats: Boolean = DEFAULT_SHOW_RENDER_STATS,
    val showLagMeter: Boolean = DEFAULT_SHOW_LAG_METER,
    val showInlineCamGfxOverlay: Boolean = DEFAULT_SHOW_INLINE_CAM_GFX_OVERLAY,
    val showDesktopCameraHud: Boolean = DEFAULT_SHOW_DESKTOP_CAMERA_HUD,
    val showMacroStrip: Boolean = DEFAULT_SHOW_MACRO_STRIP,
    val showVoiceCaptions: Boolean = DEFAULT_SHOW_VOICE_CAPTIONS,
    val showHopItinerary: Boolean = DEFAULT_SHOW_HOP_ITINERARY,
    val soundRadarMode: SoundRadarMode = DEFAULT_SOUND_RADAR_MODE,
) {
    /** True when the Performance Overlays cluster is enabled and at least one telemetry overlay (Perf Monitor, Render Stats, or Lag Meter) is enabled. */
    val showPerformanceOverlays: Boolean
        get() = performanceOverlaysMasterVisible && (performanceMonitorEnabled || showRenderStats || showLagMeter)

    /** True when the full-viewport Sound Radar overlay is enabled (`AUTO_WHEN_MUTED` or `ALWAYS_ON`). */
    val showSoundRadar: Boolean
        get() = soundRadarMode != SoundRadarMode.OFF

    /** True when all four primary 2D HUD clusters are visible. */
    val allPrimaryClustersVisible: Boolean
        get() = showTopEssentialsBar && showMovementPad && showActionCluster && showBottomChatBar

    /** True when at least one primary 2D HUD cluster is hidden. */
    val hasHiddenPrimaryClusters: Boolean
        get() = !allPrimaryClustersVisible

    /** True when every visibility flag matches first-launch defaults. */
    val isDefault: Boolean
        get() = this == DEFAULT

    /** Restores all four primary 2D HUD clusters to visible while preserving opt-in and secondary overlay toggles. */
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
        const val DEFAULT_PERFORMANCE_OVERLAYS_MASTER_VISIBLE = true
        const val DEFAULT_PERFORMANCE_MONITOR_ENABLED = false
        const val DEFAULT_SHOW_RENDER_STATS = false
        const val DEFAULT_SHOW_LAG_METER = false
        const val DEFAULT_SHOW_INLINE_CAM_GFX_OVERLAY = false
        const val DEFAULT_SHOW_DESKTOP_CAMERA_HUD = true
        const val DEFAULT_SHOW_MACRO_STRIP = true
        const val DEFAULT_SHOW_VOICE_CAPTIONS = false
        const val DEFAULT_SHOW_HOP_ITINERARY = true
        val DEFAULT_SOUND_RADAR_MODE = SoundRadarMode.AUTO_WHEN_MUTED

        val DEFAULT = HudClusterVisibilitySettings()
    }
}
