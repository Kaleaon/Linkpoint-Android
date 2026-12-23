package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale
import kotlin.math.roundToInt

internal object MapScreenAccessibility {
    const val CENTER_BADGE_LABEL = "YOU"

    fun formatMapGridDescription(regionName: String?, gridX: Int, gridY: Int): String {
        val label = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: "$gridX, $gridY"
        return "5 by 5 region map centered on current region $label"
    }

    /** Localized grid description; English resource matches [formatMapGridDescription]. */
    @Composable
    fun localizedMapGridDescription(regionName: String?, gridX: Int, gridY: Int): String {
        val label = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: "$gridX, $gridY"
        return stringResource(R.string.world_map_grid_description, label)
    }

    /** Localized tile description; English resources match [formatTileContentDescription]. */
    @Composable
    fun localizedTileContentDescription(
        regionName: String?,
        gridX: Int,
        gridY: Int,
        isCurrent: Boolean,
        isOnline: Boolean,
    ): String {
        if (!isOnline) {
            return stringResource(R.string.world_map_tile_offline_water, gridX, gridY)
        }
        val cleanName = regionName?.trim()?.takeIf { it.isNotEmpty() }
        val base = if (cleanName != null) {
            stringResource(R.string.world_map_tile_named, cleanName, gridX, gridY)
        } else {
            stringResource(R.string.world_map_tile_unnamed, gridX, gridY)
        }
        return if (isCurrent) stringResource(R.string.world_map_tile_current_region, base) else base
    }

    fun buildMapGridSemantics(description: String): SemanticsPropertyReceiver.() -> Unit = {
        paneTitle = description
    }

    /** Compute integer zoom percentage relative to [WorldMapViewport.DEFAULT_TILE_SIZE_PX]. */
    fun formatWorldMapZoomPercent(tileSizePx: Float): Int = ((tileSizePx / WorldMapViewport.DEFAULT_TILE_SIZE_PX) * 100f).roundToInt().coerceAtLeast(1)

    /**
     * Modal D-pad/keyboard dispatcher for `world_map_canvas`.
     *
     * When [isNavigationActive] is `false`, directional keys return `false` so D-pad focus moves
     * freely to neighboring controls without trapping. Pressing Center/Enter/Space activates
     * modal navigation mode and displays the center reticle. While active, arrow keys pan, zoom
     * keys scale, Center/Enter selects the center pin or region, and Back/Escape exits.
     */
    fun handleWorldMapKeyEvent(
        key: Key,
        type: KeyEventType,
        isNavigationActive: Boolean,
        onActivateNavigation: () -> Unit,
        onDeactivateNavigation: () -> Unit,
        onPanNorth: () -> Unit,
        onPanSouth: () -> Unit,
        onPanEast: () -> Unit,
        onPanWest: () -> Unit,
        onZoomIn: () -> Unit,
        onZoomOut: () -> Unit,
        onSelectCenter: () -> Unit,
    ): Boolean {
        if (type != KeyEventType.KeyDown) return false
        if (!isNavigationActive) {
            return when (key) {
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                    onActivateNavigation()
                    true
                }

                else -> false
            }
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

            Key.Plus, Key.Equals, Key.NumPadAdd, Key.ZoomIn, Key.PageUp -> {
                onZoomIn()
                true
            }

            Key.Minus, Key.NumPadSubtract, Key.ZoomOut, Key.PageDown -> {
                onZoomOut()
                true
            }

            Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                onSelectCenter()
                true
            }

            Key.Back, Key.Escape -> {
                onDeactivateNavigation()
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
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = canvasDescription
        stateDescription = canvasState
        customActions = listOf(
            CustomAccessibilityAction(panNorthLabel) {
                onPanNorth()
                true
            },
            CustomAccessibilityAction(panSouthLabel) {
                onPanSouth()
                true
            },
            CustomAccessibilityAction(panEastLabel) {
                onPanEast()
                true
            },
            CustomAccessibilityAction(panWestLabel) {
                onPanWest()
                true
            },
            CustomAccessibilityAction(zoomInLabel) {
                onZoomIn()
                true
            },
            CustomAccessibilityAction(zoomOutLabel) {
                onZoomOut()
                true
            },
            CustomAccessibilityAction(recenterLabel) {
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
    ): String {
        if (!isOnline) {
            return "Offline water tile at $gridX, $gridY"
        }
        val cleanName = regionName?.trim()?.takeIf { it.isNotEmpty() }
        val base = if (cleanName != null) {
            "$cleanName, grid $gridX, $gridY"
        } else {
            "Region at grid $gridX, $gridY"
        }
        return if (isCurrent) "$base, current region" else base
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
        return UiText.PluralResource(R.plurals.world_map_resident_count, safe, safe)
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

    /**
     * Compute a bounded max height (dp) for the expanded portrait inspector sheet so the selected
     * map marker and floating search bar remain visible above the sheet.
     */
    fun computeExpandedInspectorMaxHeightDp(availHeightDp: Float): Float {
        val safeAvail = availHeightDp.coerceAtLeast(240f)
        return (safeAvail * 0.50f).coerceIn(136f, 420f)
    }
}
