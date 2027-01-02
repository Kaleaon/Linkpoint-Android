package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import java.util.Locale
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

object MapScreenAccessibility {
    const val CENTER_BADGE_LABEL = "YOU"

    fun formatMapGridDescription(regionName: String?, gridX: Int, gridY: Int): String {
        val label = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: "$gridX, $gridY"
        return "5 by 5 region map centered on current region $label"
    }

    /** Localized grid description; English resource matches [formatMapGridDescription]. */
    @Composable
    fun localizedMapGridDescription(regionName: String?, gridX: Int, gridY: Int): String {
        val label = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: "$gridX, $gridY"
        return stringResource(FeatureWorldToolsR.string.world_map_grid_description, label)
    }

    /** Localized tile description; English resources match [formatTileContentDescription]. */
    @Composable
    fun localizedTileContentDescription(
        regionName: String?,
        gridX: Int,
        gridY: Int,
        isCurrent: Boolean,
        isOnline: Boolean,
        resolvedAccess: Int? = null,
        residentCount: Int? = null,
    ): String {
        val cleanName = regionName?.trim()?.takeIf { it.isNotEmpty() }
        val ratingKind = MapTiles.ratingKind(resolvedAccess)
        if (!isOnline) {
            if (ratingKind == RegionRatingKind.OFFLINE && cleanName != null) {
                val named = stringResource(FeatureWorldToolsR.string.world_map_tile_named, cleanName, gridX, gridY)
                val offline = stringResource(UiComponentsR.string.world_map_sim_status_offline)
                return "$named, $offline"
            }
            return stringResource(FeatureWorldToolsR.string.world_map_tile_offline_water, gridX, gridY)
        }
        val base = if (cleanName != null) {
            stringResource(FeatureWorldToolsR.string.world_map_tile_named, cleanName, gridX, gridY)
        } else {
            stringResource(FeatureWorldToolsR.string.world_map_tile_unnamed, gridX, gridY)
        }
        val header = if (isCurrent) stringResource(FeatureWorldToolsR.string.world_map_tile_current_region, base) else base
        val ratingLabel = when (ratingKind) {
            RegionRatingKind.GENERAL,
            RegionRatingKind.MODERATE,
            RegionRatingKind.ADULT,
            -> localizedRegionRatingLabel(ratingKind)

            else -> null
        }
        val residentsLabel = residentCount?.let { formatResidentCount(it).asString() }
        return listOfNotNull(header, ratingLabel, residentsLabel).joinToString(", ")
    }

    fun buildMapGridSemantics(description: String): SemanticsPropertyReceiver.() -> Unit = {
        paneTitle = description
    }

    /** Compute integer zoom percentage relative to [WorldMapViewport.DEFAULT_TILE_SIZE_PX]. */
    fun formatWorldMapZoomPercent(tileSizePx: Float): Int = ((tileSizePx / WorldMapViewport.DEFAULT_TILE_SIZE_PX) * 100f).roundToInt().coerceAtLeast(1)

    /**
     * Captured D-pad/keyboard dispatcher for `world_map_canvas` inside `linkpointDpadCapture`.
     *
     * Pass-through navigation, capture entry (`DirectionCenter`/`Enter`/`Spacebar`), capture exit
     * (`Back`/`Escape`/focus loss), `LocalDpadCaptureCoordinator` registration, and
     * `swallowNextExitKeyUp` are owned by `Modifier.linkpointDpadCapture`. While captured, arrow
     * keys pan, zoom keys scale, and Center/Enter/Spacebar selects the center pin or region.
     */
    fun handleWorldMapKeyEvent(
        key: Key,
        type: KeyEventType,
        onPanNorth: () -> Unit,
        onPanSouth: () -> Unit,
        onPanEast: () -> Unit,
        onPanWest: () -> Unit,
        onZoomIn: () -> Unit,
        onZoomOut: () -> Unit,
        onSelectCenter: () -> Unit,
    ): Boolean {
        if (type != KeyEventType.KeyDown) return false
        when (classifyKeypadZoomKey(key, type, includePageKeys = true)) {
            KeypadZoomAction.ZOOM_IN -> {
                onZoomIn()
                return true
            }

            KeypadZoomAction.ZOOM_OUT -> {
                onZoomOut()
                return true
            }

            null -> Unit
        }
        return when (key) {
            Key.DirectionUp -> {
                onPanNorth()
                true
            }

            Key.DirectionDown -> {
                onPanSouth()
                true
            }

            Key.DirectionRight -> {
                onPanEast()
                true
            }

            Key.DirectionLeft -> {
                onPanWest()
                true
            }

            Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                onSelectCenter()
                true
            }

            else -> false
        }
    }

    /** Build non-pointer semantics and custom actions for the interactive world map canvas. */
    fun buildWorldMapCanvasSemantics(
        canvasDescription: String,
        canvasState: String,
        panNorthLabel: String,
        panSouthLabel: String,
        panEastLabel: String,
        panWestLabel: String,
        zoomInLabel: String,
        zoomOutLabel: String,
        recenterLabel: String,
        onPanNorth: () -> Unit,
        onPanSouth: () -> Unit,
        onPanEast: () -> Unit,
        onPanWest: () -> Unit,
        onZoomIn: () -> Unit,
        onZoomOut: () -> Unit,
        onRecenter: () -> Unit,
        performUiAudio: (UiInteractionSound) -> Unit = {},
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = canvasDescription
        stateDescription = canvasState
        customActions = listOf(
            audioCustomAccessibilityAction(panNorthLabel, performUiAudio) {
                onPanNorth()
                true
            },
            audioCustomAccessibilityAction(panSouthLabel, performUiAudio) {
                onPanSouth()
                true
            },
            audioCustomAccessibilityAction(panEastLabel, performUiAudio) {
                onPanEast()
                true
            },
            audioCustomAccessibilityAction(panWestLabel, performUiAudio) {
                onPanWest()
                true
            },
            audioCustomAccessibilityAction(zoomInLabel, performUiAudio) {
                onZoomIn()
                true
            },
            audioCustomAccessibilityAction(zoomOutLabel, performUiAudio) {
                onZoomOut()
                true
            },
            audioCustomAccessibilityAction(recenterLabel, performUiAudio) {
                onRecenter()
                true
            },
        )
    }

    fun formatTileContentDescription(
        regionName: String?,
        gridX: Int,
        gridY: Int,
        isCurrent: Boolean,
        isOnline: Boolean,
        resolvedAccess: Int? = null,
        residentCount: Int? = null,
    ): String {
        val cleanName = regionName?.trim()?.takeIf { it.isNotEmpty() }
        val ratingKind = MapTiles.ratingKind(resolvedAccess)
        if (!isOnline) {
            if (ratingKind == RegionRatingKind.OFFLINE && cleanName != null) {
                return "$cleanName, grid $gridX, $gridY, ${RegionRatingKind.OFFLINE.label}"
            }
            return "Offline water tile at $gridX, $gridY"
        }
        val base = if (cleanName != null) {
            "$cleanName, grid $gridX, $gridY"
        } else {
            "Region at grid $gridX, $gridY"
        }
        val header = if (isCurrent) "$base, current region" else base
        val ratingLabel = when (ratingKind) {
            RegionRatingKind.GENERAL,
            RegionRatingKind.MODERATE,
            RegionRatingKind.ADULT,
            -> ratingKind.label

            else -> null
        }
        val residentsLabel = residentCount?.let { count ->
            val safe = count.coerceAtLeast(0)
            if (safe == 1) "1 resident" else "$safe residents"
        }
        return listOfNotNull(header, ratingLabel, residentsLabel).joinToString(", ")
    }

    /** Convert a tap offset inside a map tile to clamped local region coordinates (1..254). */
    fun tileTapToLocalCoords(
        tapX: Float,
        tapY: Float,
        tileWidth: Float,
        tileHeight: Float,
    ): Pair<Float, Float> {
        val w = tileWidth.coerceAtLeast(1f)
        val h = tileHeight.coerceAtLeast(1f)
        val localX = (tapX / w * 256f).coerceIn(1f, 254f)
        val localY = ((1f - tapY / h) * 256f).coerceIn(1f, 254f)
        return localX to localY
    }

    /** Build a 64-bit Second Life / OpenSim region handle from grid coordinates ([gridX], [gridY]). */
    fun regionHandleForGrid(gridX: Int, gridY: Int): Long = MapTiles.regionHandle(gridX, gridY)

    /** Convert a live region search result [MapBlockInfo] to a selectable [MapTapResult.OnlineRegion]. */
    fun searchResultToTarget(block: MapBlockInfo): MapTapResult.OnlineRegion = MapTapResult.OnlineRegion(
        gridX = block.x,
        gridY = block.y,
        localX = 128f,
        localY = 128f,
        regionName = block.name,
        access = block.access,
        regionHandle = MapTiles.regionHandle(block.x, block.y),
    )

    /** Center [viewport] on [block] while preserving the resident's current zoom level. */
    fun centerViewportOnBlock(viewport: WorldMapViewport, block: MapBlockInfo): WorldMapViewport = viewport.copy(
        centerGridX = (block.x + 0.5f).coerceIn(0f, 65535f),
        centerGridY = (block.y + 0.5f).coerceIn(0f, 65535f),
    )

    /**
     * Center [viewport] on a located friend beacon while preserving current zoom.
     * Leaves [viewport] unchanged when [tracked] is searching or unavailable (e.g. `(0.0, 0.0)`),
     * preventing the map from jumping to grid origin `(0, 0)`.
     */
    fun centerViewportOnTrackedFriend(
        viewport: WorldMapViewport,
        tracked: TrackedFriendLocation?,
    ): WorldMapViewport {
        if (tracked == null || tracked.status != TrackedFriendLocation.Status.LOCATED) {
            return viewport
        }
        return viewport.copy(
            centerGridX = (tracked.gridX + tracked.localX / 256f).coerceIn(0f, 65535f),
            centerGridY = (tracked.gridY + tracked.localY / 256f).coerceIn(0f, 65535f),
        )
    }

    /** Format resident count label for search results (e.g. "1 resident", "18 residents"). */
    fun formatResidentCount(agents: Int): UiText {
        val safe = agents.coerceAtLeast(0)
        return UiText.PluralResource(FeatureWorldToolsR.plurals.world_map_resident_count, safe, safe)
    }

    const val MIN_OVERRIDE_XY = 0f
    const val MAX_OVERRIDE_XY = 255f
    const val MIN_OVERRIDE_Z = 0f
    const val MAX_OVERRIDE_Z = 4096f
    private const val REMOTE_WATER_CLEARANCE_M = 10f

    /**
     * Compute a safe default landing altitude (meters) for map selections and teleports.
     *
     * Same-region targets preserve the resident's current altitude ([agentZ]) when finite so
     * skybox-to-skybox moves within a region keep working. Remote regions never inherit a local
     * skybox height; instead they land at [SlurlParser.DEFAULT_Z] (30 m) or safely above
     * [targetWaterHeight] when the destination region has higher water.
     */
    fun resolveLandingAltitude(
        isSameRegion: Boolean,
        agentZ: Float?,
        targetWaterHeight: Int?,
    ): Float {
        if (isSameRegion && agentZ != null && agentZ.isFinite()) {
            return agentZ.coerceIn(MIN_OVERRIDE_Z, MAX_OVERRIDE_Z)
        }
        val defaultZ = SlurlParser.DEFAULT_Z.toFloat()
        val water = targetWaterHeight?.takeIf { it > 0 }?.toFloat()
        return if (water != null) {
            maxOf(defaultZ, water + REMOTE_WATER_CLEARANCE_M).coerceIn(MIN_OVERRIDE_Z, MAX_OVERRIDE_Z)
        } else {
            defaultZ
        }
    }

    /**
     * Parse and clamp a user-entered coordinate override string using [locale], returning `null`
     * if [raw] is blank or cannot be parsed as a finite decimal number.
     */
    fun parseCoordinateOverrideOrNull(
        raw: String,
        isZ: Boolean,
        locale: Locale = Locale.getDefault(),
    ): Float? {
        val minVal = if (isZ) MIN_OVERRIDE_Z else MIN_OVERRIDE_XY
        val maxVal = if (isZ) MAX_OVERRIDE_Z else MAX_OVERRIDE_XY
        val parsed = LocaleFormatters.parseDecimalFloat(raw, locale) ?: return null
        return parsed.coerceIn(minVal, maxVal)
    }

    /**
     * Parse and clamp a user-entered coordinate override string.
     *
     * Valid finite numbers are clamped to `0..255` for X/Y and `0..4096` for Z. Empty or invalid
     * inputs fall back to [fallback] clamped to the same range.
     */
    fun parseCoordinateOverride(
        raw: String,
        fallback: Float,
        isZ: Boolean,
        locale: Locale = Locale.getDefault(),
    ): Float {
        val minVal = if (isZ) MIN_OVERRIDE_Z else MIN_OVERRIDE_XY
        val maxVal = if (isZ) MAX_OVERRIDE_Z else MAX_OVERRIDE_XY
        val safeFallback = if (fallback.isFinite()) fallback.coerceIn(minVal, maxVal) else minVal
        return parseCoordinateOverrideOrNull(raw, isZ = isZ, locale = locale) ?: safeFallback
    }

    /** Adaptive arrangement for the top-right zoom, recenter, and layers HUD pill. */
    enum class MapZoomStackLayout {
        VERTICAL,
        GRID_2X2,
        HORIZONTAL,
    }

    /**
     * Select a non-clipping layout for the 4-button (48dp each) zoom/recenter/layers stack based on
     * available canvas height above any bottom overlay (such as the collapsed portrait inspector).
     */
    fun resolveZoomStackLayout(
        availableCanvasHeightDp: Float,
        reservedBottomDp: Float = 0f,
    ): MapZoomStackLayout {
        val clearHeight = (availableCanvasHeightDp - reservedBottomDp).coerceAtLeast(0f)
        return when {
            clearHeight >= 224f -> MapZoomStackLayout.VERTICAL
            clearHeight >= 116f -> MapZoomStackLayout.GRID_2X2
            else -> MapZoomStackLayout.HORIZONTAL
        }
    }

    /**
     * Show the 4-button directional pan bar only when accessibility services, keyboard navigation,
     * or the explicit pan-pad toggle is active.
     */
    fun shouldShowDirectionalPanBar(
        accessibilityEnabled: Boolean,
        keyboardNavigationActive: Boolean,
        panPadToggleEnabled: Boolean,
    ): Boolean = accessibilityEnabled || keyboardNavigationActive || panPadToggleEnabled

    private const val COMPACT_PORTRAIT_BOTTOM_CHROME_MIN_HEIGHT_DP = 360f

    /**
     * Returns `true` when compact portrait MapScreen has enough vertical space for the 68dp
     * collapsed bottom inspector reservation and pinned portrait action footer without starving
     * the interactive map canvas, search bar, coordinate HUD, or 48dp zoom controls.
     */
    fun shouldShowPortraitBottomChrome(availHeightDp: Float): Boolean = availHeightDp >= COMPACT_PORTRAIT_BOTTOM_CHROME_MIN_HEIGHT_DP

    /**
     * Compute a bounded max height (dp) for the expanded portrait inspector sheet so the selected
     * map marker and floating search bar remain visible above the sheet.
     */
    fun computeExpandedInspectorMaxHeightDp(availHeightDp: Float): Float {
        val safeAvail = availHeightDp.coerceAtLeast(240f)
        return (safeAvail * 0.50f).coerceIn(136f, 420f)
    }
}

/**
 * Resolves the effective [MapScreenAccessibility.MapZoomStackLayout] when narrow map canvas
 * widths require stepping down from a 2x2 grid.
 */
fun resolveMapZoomStackLayoutForWidth(
    resolvedLayout: MapScreenAccessibility.MapZoomStackLayout,
    availableWidth: Dp,
): MapScreenAccessibility.MapZoomStackLayout = when {
    resolvedLayout == MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 &&
        availableWidth < MAP_ZOOM_VERTICAL_MAX_WIDTH -> MapScreenAccessibility.MapZoomStackLayout.VERTICAL

    resolvedLayout == MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 &&
        availableWidth < MAP_ZOOM_HORIZONTAL_MAX_WIDTH -> MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL

    else -> resolvedLayout
}
