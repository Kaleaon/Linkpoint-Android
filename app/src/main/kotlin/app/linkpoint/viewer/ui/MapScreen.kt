package app.linkpoint.viewer.ui

import android.content.ClipData
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.MapItemInfo
import app.linkpoint.core.net.MapItemType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.LandmarkAssetParser
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MAP_LABEL_SCRIM_ALPHA
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveCoordinateInputGroup
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.RegionHealthBadge
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import app.linkpoint.viewer.ui.qr.QrPairingSheet
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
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

internal fun Modifier.mapGridSummarySemantics(description: String): Modifier = this.semantics(properties = MapScreenAccessibility.buildMapGridSemantics(description))

/** Visible region-grid bounds covered by the current [WorldMapViewport]. */
internal data class GridBounds(val minX: Int, val maxX: Int, val minY: Int, val maxY: Int)

/** Result of tapping a coordinate on [WorldMapCanvas]. */
internal sealed class MapTapResult {
    data class OnlineRegion(
        val gridX: Int,
        val gridY: Int,
        val localX: Float,
        val localY: Float,
        val regionName: String,
        val access: Int?,
        val regionHandle: Long,
    ) : MapTapResult()

    data class OfflineWater(val gridX: Int, val gridY: Int) : MapTapResult()
}

/**
 * Pure coordinate & pan/zoom viewport model for [WorldMapCanvas].
 * Grid X increases East (right); Grid Y increases North (up).
 */
internal data class WorldMapViewport(
    val centerGridX: Float,
    val centerGridY: Float,
    val tileSizePx: Float = DEFAULT_TILE_SIZE_PX,
) {
    fun screenToGrid(tapX: Float, tapY: Float, widthPx: Float, heightPx: Float): Pair<Float, Float> {
        val safeTile = tileSizePx.coerceAtLeast(1f)
        val worldX = centerGridX + (tapX - widthPx / 2f) / safeTile
        val worldY = centerGridY - (tapY - heightPx / 2f) / safeTile
        return worldX to worldY
    }

    fun gridToScreen(worldX: Float, worldY: Float, widthPx: Float, heightPx: Float): Offset {
        val sx = widthPx / 2f + (worldX - centerGridX) * tileSizePx
        val sy = heightPx / 2f - (worldY - centerGridY) * tileSizePx
        return Offset(sx, sy)
    }

    fun panByPixels(panX: Float, panY: Float): WorldMapViewport {
        val safeTile = tileSizePx.coerceAtLeast(1f)
        return copy(
            centerGridX = (centerGridX - panX / safeTile).coerceIn(0f, 65535f),
            centerGridY = (centerGridY + panY / safeTile).coerceIn(0f, 65535f),
        )
    }

    fun panByRegions(dx: Float, dy: Float): WorldMapViewport = copy(
        centerGridX = (centerGridX + dx).coerceIn(0f, 65535f),
        centerGridY = (centerGridY + dy).coerceIn(0f, 65535f),
    )

    fun zoomBy(
        factor: Float,
        minTileSizePx: Float = MIN_TILE_SIZE_PX,
    ): WorldMapViewport {
        val effectiveMin = minTileSizePx.coerceAtLeast(MIN_TILE_SIZE_PX)
        val effectiveMax = maxOf(MAX_TILE_SIZE_PX, effectiveMin)
        return copy(
            tileSizePx = (tileSizePx * factor).coerceIn(effectiveMin, effectiveMax),
        )
    }

    fun visibleGridBounds(widthPx: Float, heightPx: Float, paddingTiles: Int = 1): GridBounds {
        val safeTile = tileSizePx.coerceAtLeast(1f)
        val halfW = (widthPx / 2f) / safeTile
        val halfH = (heightPx / 2f) / safeTile
        val minX = (floor(centerGridX - halfW).toInt() - paddingTiles).coerceAtLeast(0)
        val maxX = (ceil(centerGridX + halfW).toInt() + paddingTiles).coerceIn(minX, 65535)
        val minY = (floor(centerGridY - halfH).toInt() - paddingTiles).coerceAtLeast(0)
        val maxY = (ceil(centerGridY + halfH).toInt() + paddingTiles).coerceIn(minY, 65535)
        return GridBounds(minX, maxX, minY, maxY)
    }

    /**
     * Intersects [visibleBounds] with a center-anchored square of half-span [maxHalfSpan] around
     * `(floor(centerGridX), floor(centerGridY))` so zooming out on large screens never clips
     * right/top tiles asymmetrically or drops the center region.
     */
    fun renderGridBounds(visibleBounds: GridBounds, maxHalfSpan: Int = MAX_RENDER_HALF_SPAN): GridBounds {
        val centerX = floor(centerGridX).toInt()
        val centerY = floor(centerGridY).toInt()
        val startX = maxOf(visibleBounds.minX, (centerX - maxHalfSpan).coerceAtLeast(0))
        val endX = minOf(visibleBounds.maxX, (centerX + maxHalfSpan).coerceAtMost(65535))
        val startY = maxOf(visibleBounds.minY, (centerY - maxHalfSpan).coerceAtLeast(0))
        val endY = minOf(visibleBounds.maxY, (centerY + maxHalfSpan).coerceAtMost(65535))
        return GridBounds(startX, maxOf(startX, endX), startY, maxOf(startY, endY))
    }

    fun resolveTap(
        tapX: Float,
        tapY: Float,
        widthPx: Float,
        heightPx: Float,
        blocks: Map<Pair<Int, Int>, MapBlockInfo>,
        currentGridX: Int,
        currentGridY: Int,
        currentRegionName: String?,
        currentAccess: Int?,
        context: android.content.Context? = null,
    ): MapTapResult {
        val (worldX, worldY) = screenToGrid(tapX, tapY, widthPx, heightPx)
        val gx = floor(worldX).toInt()
        val gy = floor(worldY).toInt()
        if (gx < 0 || gy < 0) return MapTapResult.OfflineWater(gx, gy)
        val isCurrent = gx == currentGridX && gy == currentGridY
        val block = blocks[gx to gy]
        val isOnline = isCurrent || MapTiles.isBlockOnline(block)
        if (!isOnline) {
            return MapTapResult.OfflineWater(gx, gy)
        }
        val localX = ((worldX - gx) * 256f).coerceIn(1f, 254f)
        val localY = ((worldY - gy) * 256f).coerceIn(1f, 254f)
        val coordsFallback = context?.getString(R.string.world_map_region_coords_fallback, gx, gy) ?: "Region $gx, $gy"
        val name = block?.name?.takeIf { it.isNotBlank() }
            ?: if (isCurrent) {
                currentRegionName?.takeIf { it.isNotBlank() } ?: coordsFallback
            } else {
                coordsFallback
            }
        val access = block?.access ?: if (isCurrent) currentAccess else null
        return MapTapResult.OnlineRegion(
            gridX = gx,
            gridY = gy,
            localX = localX,
            localY = localY,
            regionName = name,
            access = access,
            regionHandle = MapTiles.regionHandle(gx, gy),
        )
    }

    companion object {
        const val MIN_TILE_SIZE_PX = 48f
        const val MIN_TILE_SIZE_DP = 24f
        const val MAX_TILE_SIZE_PX = 280f
        const val DEFAULT_TILE_SIZE_PX = 112f
        const val MAP_BLOCK_DEBOUNCE_MS = 200L
        const val MAX_RENDER_HALF_SPAN = 12

        /** Enforce density-aware minimum tile size (`>= 24.dp` and `>= MIN_TILE_SIZE_PX`). */
        fun minTileSizePxForDensity(density: Float): Float = maxOf(MIN_TILE_SIZE_PX, MIN_TILE_SIZE_DP * density.coerceAtLeast(1f))
    }
}

/** Stable per-region cache key for procedural terrain tiles in [MapTileBitmapLruCache]. */
internal fun localTerrainTileCacheKey(gridX: Int, gridY: Int): String = "$gridX,$gridY"

/** Bounded LRU cache for procedural or decoded map tile bitmaps. */
internal class MapTileBitmapLruCache<V>(val maxEntries: Int = 64) {
    private val map = object : LinkedHashMap<String, V>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: String): V? = map[key]

    @Synchronized
    fun put(key: String, value: V) {
        map[key] = value
    }

    @Synchronized
    fun size(): Int = map.size

    @Synchronized
    fun clear() = map.clear()
}

private class MapUiState(
    initialViewport: WorldMapViewport,
    initialOverlayLayers: WorldMapOverlayLayers,
) {
    var viewport by mutableStateOf(initialViewport)
    var canvasSize by mutableStateOf(IntSize(400, 400))
    var selectedTarget by mutableStateOf<MapTapResult.OnlineRegion?>(null)
    var mapDestinationBeacon by mutableStateOf<MapTapResult.OnlineRegion?>(null)
    var showJumpGridDialog by mutableStateOf(false)
    var coordXInput by mutableStateOf("")
    var coordYInput by mutableStateOf("")
    var coordZInput by mutableStateOf("")
    var searchResults by mutableStateOf<List<MapBlockInfo>>(emptyList())
    var isSearching by mutableStateOf(false)
    var lastSearchQuery by mutableStateOf<String?>(null)
    var searchError by mutableStateOf<String?>(null)
    var activeSearchJob by mutableStateOf<Job?>(null)
    var showBookmarkDialog by mutableStateOf(false)
    var landmarkQrToShare by mutableStateOf<Pair<String, String>?>(null)
    var landmarkToEdit by mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null)
    var landmarkToDelete by mutableStateOf<Pair<InventoryItem, InventoryItem>?>(null)
    var isMutatingLandmark by mutableStateOf(false)
    var overlayLayers by mutableStateOf(initialOverlayLayers)
    var showLegendSheet by mutableStateOf(false)
    var showPanPad by mutableStateOf(false)
    var userTypedSearchQuery by mutableStateOf<String?>(null)
}

@Composable
fun MapScreen(host: ViewerHost) {
    val context = LocalContext.current
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val worldMapLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canOpenWorldMap()
    }
    val hideLocation = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    if (worldMapLocked) {
        RlvaLockedScreenPlaceholder(
            title = stringResource(R.string.world_rlva_world_map_locked_title),
            message = stringResource(R.string.world_rlva_world_map_locked_message),
            onEmergencyClear = {
                host.session.rlva.clearAll()
                host.session.setRlvaEnabled(rlvaEnabled)
            },
            onDisableRlva = { host.setRlvaEnabled(false) },
        )
        return
    }
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val region by host.session.region.collectAsStateWithLifecycle()
    val teleportHistory by host.session.teleportHistory.collectAsStateWithLifecycle()
    val mapServerUrl by host.session.mapServerUrl.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val mapBlocksFetchedAtMs by host.session.mapBlocksFetchedAtMs.collectAsStateWithLifecycle()
    val mapBlocksLoading by host.session.mapBlocksLoading.collectAsStateWithLifecycle()
    val mapItems by host.session.mapItems.collectAsStateWithLifecycle()
    val resolvedLandmarks by host.session.resolvedLandmarks.collectAsStateWithLifecycle()
    val favoriteLandmarks by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val allLandmarks by host.session.allLandmarks.collectAsStateWithLifecycle()
    val inventoryState by host.session.inventory.collectAsStateWithLifecycle()
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
    val trackedFriend by host.session.trackedFriendLocation.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val clipboard = LocalClipboard.current
    var destination by rememberSaveable { mutableStateOf("") }
    val r = region
    if (r == null || r.handle == 0L) {
        LinkpointStateBlock(
            message = stringResource(R.string.world_map_waiting_region_data),
            kind = StateBlockKind.LOADING,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }
    if (hideLocation) {
        RlvaLockedScreenPlaceholder(
            title = stringResource(R.string.world_rlva_location_locked_title),
            message = stringResource(R.string.world_rlva_location_locked_message),
            onEmergencyClear = {
                host.session.rlva.clearAll()
                host.session.setRlvaEnabled(rlvaEnabled)
            },
            onDisableRlva = { host.setRlvaEnabled(false) },
        )
        return
    }

    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val density = LocalDensity.current
    val minTileSizePx = remember(density) { WorldMapViewport.minTileSizePxForDensity(density.density) }
    val defaultTileSizePx = maxOf(WorldMapViewport.DEFAULT_TILE_SIZE_PX, minTileSizePx)
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeMapSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_MAP] ?: "world"
    val isMiniMap = activeMapSubView == "mini"
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val tierDefaults = remember(host.deviceTier) { DeviceTierDefaults.forTier(host.deviceTier) }
    val tileBitmapCache = remember(activeGridCacheKey, tierDefaults.worldMapTileBitmapCacheEntries) {
        MapTileBitmapLruCache<ImageBitmap>(maxEntries = tierDefaults.worldMapTileBitmapCacheEntries)
    }
    LaunchedEffect(host, tileBitmapCache) {
        host.mapTileCacheTrimSignal.drop(1).collect {
            tileBitmapCache.clear()
        }
    }

    val uiState = remember(r.handle, host.prefs) {
        MapUiState(
            initialViewport = WorldMapViewport(
                centerGridX = r.gridX + 0.5f,
                centerGridY = r.gridY + 0.5f,
                tileSizePx = defaultTileSizePx,
            ),
            initialOverlayLayers = WorldMapOverlayLayers.fromPrefs(host.prefs),
        )
    }
    var worldZoomLevel by rememberSaveable { mutableStateOf(1) }
    var activeInspectorTab by rememberSaveable { mutableStateOf("sim_info") }
    var isInspectorExpanded by rememberSaveable { mutableStateOf(false) }
    var jumpGridXInput by rememberSaveable { mutableStateOf("") }
    var jumpGridYInput by rememberSaveable { mutableStateOf("") }
    var bookmarkNameInput by rememberSaveable { mutableStateOf("") }
    var bookmarkPinToFavorites by rememberSaveable { mutableStateOf(true) }
    with(uiState) {
        LaunchedEffect(minTileSizePx) {
            if (viewport.tileSizePx < minTileSizePx) {
                viewport = viewport.copy(tileSizePx = minTileSizePx)
            }
        }
        val landmarkUpdatedMsg = stringResource(R.string.world_places_landmark_updated)
        val landmarkUpdateFailedMsg = stringResource(R.string.world_places_landmark_update_failed)
        val landmarkDeletedMsg = stringResource(R.string.world_places_landmark_deleted)
        val landmarkDeleteFailedMsg = stringResource(R.string.world_places_landmark_delete_failed)
        val landmarkUnresolvedMsg = stringResource(R.string.world_places_landmark_unresolved)
        val landmarkReadOnlyMsg = stringResource(R.string.world_places_landmark_readonly)

        val tileSpan = MapTiles.tileSpan(worldZoomLevel)
        val effectiveViewport = remember(viewport, tileSpan) {
            if (tileSpan == 1) viewport else viewport.copy(tileSizePx = viewport.tileSizePx / tileSpan.toFloat())
        }

        val applyWorldZoom: (Float) -> Unit = { factor ->
            if (factor.isFinite() && factor > 0f) {
                val effectiveMax = maxOf(WorldMapViewport.MAX_TILE_SIZE_PX, minTileSizePx)
                val proposed = viewport.tileSizePx * factor
                when {
                    proposed < minTileSizePx && worldZoomLevel < 4 -> {
                        worldZoomLevel += 1
                        viewport = viewport.copy(
                            tileSizePx = (proposed * 2f).coerceIn(minTileSizePx, effectiveMax),
                        )
                    }

                    proposed > effectiveMax && worldZoomLevel > 1 -> {
                        worldZoomLevel -= 1
                        viewport = viewport.copy(
                            tileSizePx = (proposed / 2f).coerceIn(minTileSizePx, effectiveMax),
                        )
                    }

                    else -> {
                        viewport = viewport.zoomBy(factor, minTileSizePx = minTileSizePx)
                    }
                }
            }
        }

        val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        val defaultLocale = Locale.getDefault()
        val displayLandmarks = remember(
            resolvedLandmarks,
            favoriteLandmarks,
            allLandmarks,
            inventoryState,
            activeLocaleTags,
            defaultLocale,
        ) {
            WorldMapLandmarksLogic.buildDisplayList(
                resolved = resolvedLandmarks,
                favorites = favoriteLandmarks,
                allLandmarks = allLandmarks,
                inv = inventoryState,
                locale = defaultLocale,
            )
        }

        LaunchedEffect(Unit) {
            host.session.loadPlacesFolders()
        }
        LaunchedEffect(favoriteLandmarks, allLandmarks) {
            host.session.resolveLandmarksForMap()
        }

        val syncSelectedCoords: (Float, Float, Float) -> Unit = { x, y, z ->
            coordXInput = x.roundToInt().coerceIn(
                MapScreenAccessibility.MIN_OVERRIDE_XY.toInt(),
                MapScreenAccessibility.MAX_OVERRIDE_XY.toInt(),
            ).toString()
            coordYInput = y.roundToInt().coerceIn(
                MapScreenAccessibility.MIN_OVERRIDE_XY.toInt(),
                MapScreenAccessibility.MAX_OVERRIDE_XY.toInt(),
            ).toString()
            coordZInput = z.roundToInt().coerceIn(
                MapScreenAccessibility.MIN_OVERRIDE_Z.toInt(),
                MapScreenAccessibility.MAX_OVERRIDE_Z.toInt(),
            ).toString()
        }

        fun selectSearchResult(
            block: MapBlockInfo,
            preserveDestination: SlurlDestination? = null,
        ) {
            destination = applyMapSearchSelection(
                uiState = uiState,
                block = block,
                currentRegion = r,
                agentZ = host.session.agentPosition.value?.z,
                preserveDestination = preserveDestination,
                syncSelectedCoords = syncSelectedCoords,
            )
        }

        fun triggerRegionSearch(
            rawQuery: String,
            autoSelectFirst: Boolean,
            preserveDestination: SlurlDestination? = null,
        ) {
            launchMapRegionSearch(
                host = host,
                context = context,
                uiState = uiState,
                scope = scope,
                disconnectedMsg = disconnectedMsg,
                rawQuery = rawQuery,
                autoSelectFirst = autoSelectFirst,
                preserveDestination = preserveDestination,
                onSelect = ::selectSearchResult,
            )
        }

        LaunchedEffect(userTypedSearchQuery) {
            val raw = userTypedSearchQuery?.trim().orEmpty()
            val regionToken = raw.substringBefore('/').trim()
            if (regionToken.length >= 2) {
                delay(350L)
                triggerRegionSearch(regionToken, false)
            } else if (raw.isEmpty() && userTypedSearchQuery != null) {
                searchResults = emptyList()
                lastSearchQuery = null
                searchError = null
            }
        }

        val pendingMapDest by host.pendingMapDestination.collectAsStateWithLifecycle()
        LaunchedEffect(pendingMapDest) {
            val target = pendingMapDest ?: return@LaunchedEffect
            destination = target.toCoordinatePath()
            syncSelectedCoords(target.x.toFloat(), target.y.toFloat(), target.z.toFloat())
            host.consumePendingMapDestination()
            if (target.region.isNotBlank()) {
                triggerRegionSearch(target.region, true, preserveDestination = target)
            }
        }

        val pendingMapQuery by host.pendingMapRegionQuery.collectAsStateWithLifecycle()
        LaunchedEffect(pendingMapQuery) {
            val pending = host.consumePendingMapRegionQuery()
            if (!pending.isNullOrBlank()) {
                destination = pending
                triggerRegionSearch(pending, true)
            }
        }

        LaunchedEffect(trackedFriend?.friendId, trackedFriend?.status, trackedFriend?.updatedAtMs) {
            val loc = trackedFriend
            if (loc != null && loc.status == TrackedFriendLocation.Status.LOCATED) {
                viewport = MapScreenAccessibility.centerViewportOnTrackedFriend(viewport, loc)
            }
        }

        val visibleBounds = remember(effectiveViewport, canvasSize, tileSpan) {
            effectiveViewport.visibleGridBounds(
                widthPx = canvasSize.width.toFloat().coerceAtLeast(1f),
                heightPx = canvasSize.height.toFloat().coerceAtLeast(1f),
                paddingTiles = tileSpan,
            )
        }

        // Debounced, chunked grid-wide MapBlockRequest query (>= 200 ms) as the resident pans or zooms.
        LaunchedEffect(visibleBounds) {
            delay(WorldMapViewport.MAP_BLOCK_DEBOUNCE_MS)
            val _ = host.session.requestMapBlocksForViewport(
                minX = visibleBounds.minX,
                maxX = visibleBounds.maxX,
                minY = visibleBounds.minY,
                maxY = visibleBounds.maxY,
                centerX = viewport.centerGridX,
                centerY = viewport.centerGridY,
            )
        }

        // Persisted World Map overlay layer toggles & legend sheet visibility.
        val updateOverlayLayers: ((WorldMapOverlayLayers) -> WorldMapOverlayLayers) -> Unit = { transform ->
            val next = transform(overlayLayers)
            overlayLayers = next
            WorldMapOverlayLayers.saveToPrefs(host.prefs, next)
        }
        val activeMapItemTypes = remember(overlayLayers) { overlayLayers.activeMapItemTypes() }

        // Load detailed sim info (agent dots, telehubs, infohubs, land sales, events) for selected/current region.
        val inspectedRegionHandle = selectedTarget?.regionHandle ?: r.handle
        LaunchedEffect(inspectedRegionHandle, activeMapItemTypes) {
            if (activeMapItemTypes.isNotEmpty()) {
                val _ = host.session.requestRegionMapItems(
                    regionHandle = inspectedRegionHandle,
                    itemTypes = activeMapItemTypes,
                )
            }
        }
        val sharedTerrainTile: ImageBitmap? = if (mapServerUrl == null) {
            host.terrainTileBitmap.collectAsStateWithLifecycle().value
        } else {
            null
        }
        val localTerrainTile = remember(r.gridX, r.gridY, mapServerUrl, sharedTerrainTile) {
            if (mapServerUrl == null) {
                val cacheKey = localTerrainTileCacheKey(r.gridX, r.gridY)
                if (sharedTerrainTile != null) {
                    tileBitmapCache.put(cacheKey, sharedTerrainTile)
                    sharedTerrainTile
                } else {
                    tileBitmapCache.get(cacheKey)
                }
            } else {
                null
            }
        }

        val latestMapBlocks by rememberUpdatedState(mapBlocks)
        val latestRegion by rememberUpdatedState(r)
        val onSelectTile: (MapTapResult) -> Unit = remember(host, scope, snack) {
            { hit ->
                when (hit) {
                    is MapTapResult.OnlineRegion -> {
                        selectedTarget = hit
                        val curRegion = latestRegion
                        val hitBlock = latestMapBlocks[hit.gridX to hit.gridY]
                        val landingZ = MapScreenAccessibility.resolveLandingAltitude(
                            isSameRegion = hit.gridX == curRegion.gridX && hit.gridY == curRegion.gridY,
                            agentZ = host.session.agentPosition.value?.z,
                            targetWaterHeight = hitBlock?.waterHeight,
                        )
                        syncSelectedCoords(hit.localX, hit.localY, landingZ)
                        destination = "${hit.regionName}/${hit.localX.toInt()}/${hit.localY.toInt()}/${landingZ.toInt()}"
                    }

                    is MapTapResult.OfflineWater -> {
                        selectedTarget = null
                        scope.launch {
                            snack.showSnackbar(context.getString(R.string.world_map_offline_water_unavailable, hit.gridX, hit.gridY))
                        }
                    }
                }
            }
        }

        val parsedDestination = remember(destination) { SlurlParser.parse(destination) }
        val openBookmarkDialog: () -> Unit = {
            bookmarkNameInput = buildMapBookmarkDefaultName(
                context = context,
                region = r,
                agentPosition = host.session.agentPosition.value,
                parcelName = host.session.parcel.value?.name,
            )
            bookmarkPinToFavorites = true
            showBookmarkDialog = true
        }
        val triggerTeleport: () -> Unit = {
            scope.launch {
                val dest = SlurlParser.parse(destination)
                if (dest == null) {
                    snack.showSnackbar(context.getString(R.string.world_map_enter_valid_destination))
                    return@launch
                }
                handleMapTeleportRequest(
                    session = host.session,
                    dest = dest,
                    disconnectedMessage = disconnectedMsg,
                    fallbackErrorMessage = context.getString(R.string.world_map_teleport_failed),
                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    errorMapper = { err ->
                        err.toUserFacingError(
                            context = context,
                            fallbackResId = R.string.world_map_teleport_failed,
                        )
                    },
                )
            }
        }

        val worldMapCanvas: @Composable (Modifier, Boolean, Boolean, Float) -> Unit =
            { mod, compactPortrait, showFloatingSearch, reservedBottomDp ->
                WorldMapCanvasPanel(
                    host = host,
                    uiState = uiState,
                    modifier = mod,
                    r = r,
                    mapServerUrl = mapServerUrl,
                    mapBlocks = mapBlocks,
                    mapBlocksLoading = mapBlocksLoading,
                    mapItems = mapItems,
                    trackedFriend = trackedFriend,
                    defaultTileSizePx = defaultTileSizePx,
                    worldZoomLevel = worldZoomLevel,
                    onWorldZoomLevelChange = { worldZoomLevel = it },
                    onJumpGridXInputChange = { jumpGridXInput = it },
                    onJumpGridYInputChange = { jumpGridYInput = it },
                    tileSpan = tileSpan,
                    effectiveViewport = effectiveViewport,
                    applyWorldZoom = applyWorldZoom,
                    displayLandmarks = displayLandmarks,
                    visibleBounds = visibleBounds,
                    updateOverlayLayers = updateOverlayLayers,
                    localTerrainTile = localTerrainTile,
                    latestMapBlocks = latestMapBlocks,
                    latestRegion = latestRegion,
                    tierDefaults = tierDefaults,
                    onDestinationChange = { destination = it },
                    onSelectTile = onSelectTile,
                    snack = snack,
                    isCompactPortrait = compactPortrait,
                    showFloatingSearch = showFloatingSearch,
                    reservedBottomDp = reservedBottomDp,
                    isConnected = isConnected,
                    destination = destination,
                    parsedDestination = parsedDestination,
                    onUserSearchInputChange = { updated ->
                        destination = updated
                        userTypedSearchQuery = updated
                    },
                    onTriggerRegionSearch = { query, autoSelect, preserve ->
                        triggerRegionSearch(query, autoSelect, preserve)
                    },
                    onSelectSearchResult = { block ->
                        selectSearchResult(block, null)
                        searchResults = emptyList()
                        lastSearchQuery = null
                        userTypedSearchQuery = null
                    },
                )
            }

        val activeInspectorSheet: @Composable (Modifier, Boolean, Dp) -> Unit =
            { mod, compactPortrait, expandedMaxHeight ->
                MapInspectorSheet(
                    host = host,
                    context = context,
                    uiState = uiState,
                    modifier = mod,
                    isConnected = isConnected,
                    disconnectedMsg = disconnectedMsg,
                    r = r,
                    teleportHistory = teleportHistory,
                    mapBlocks = mapBlocks,
                    mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                    mapItems = mapItems,
                    inventoryState = inventoryState,
                    activeBeacon = activeBeacon,
                    trackedFriend = trackedFriend,
                    scope = scope,
                    snack = snack,
                    clipboard = clipboard,
                    destination = destination,
                    onDestinationChange = { destination = it },
                    parsedDestination = parsedDestination,
                    triggerTeleport = triggerTeleport,
                    triggerRegionSearch = ::triggerRegionSearch,
                    selectSearchResult = ::selectSearchResult,
                    minTileSizePx = minTileSizePx,
                    onWorldZoomLevelChange = { worldZoomLevel = it },
                    activeInspectorTab = activeInspectorTab,
                    onActiveInspectorTabChange = { activeInspectorTab = it },
                    landmarkUnresolvedMsg = landmarkUnresolvedMsg,
                    landmarkReadOnlyMsg = landmarkReadOnlyMsg,
                    displayLandmarks = displayLandmarks,
                    syncSelectedCoords = syncSelectedCoords,
                    activeMapItemTypes = activeMapItemTypes,
                    onBookmarkNameInputChange = { bookmarkNameInput = it },
                    onBookmarkPinToFavoritesChange = { bookmarkPinToFavorites = it },
                    isCompactPortrait = compactPortrait,
                    isExpanded = if (compactPortrait) isInspectorExpanded else true,
                    onExpandedChange = { isInspectorExpanded = it },
                    expandedMaxHeight = expandedMaxHeight,
                )
            }

        val windowLayoutClass = LocalWindowLayoutClass.current
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val availW = maxWidth
            val availH = maxHeight
            val useTwoPaneMap = windowLayoutClass.supportsTwoPaneForContainer(availW)
            if (isMiniMap) {
                Box(Modifier.fillMaxSize()) {
                    worldMapCanvas(Modifier.fillMaxSize(), !useTwoPaneMap, false, 0f)
                    MiniMapView(
                        availW = availW,
                        region = r,
                        mapServerUrl = mapServerUrl,
                        localTerrainTile = localTerrainTile,
                        mapTileLoader = host.mapTileLoader,
                        isConnected = isConnected,
                        agentPositionFlow = host.session.agentPosition,
                        nearbyFlow = host.session.nearby,
                        snack = snack,
                        onRecenter = {
                            viewport = WorldMapViewport(
                                centerGridX = r.gridX + 0.5f,
                                centerGridY = r.gridY + 0.5f,
                                tileSizePx = defaultTileSizePx,
                            )
                            selectedTarget = null
                        },
                        onTeleportHome = {
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                            ) {
                                host.session.teleportHome()
                            }
                        },
                        onBookmark = openBookmarkDialog,
                        modifier = Modifier
                            .align(if (useTwoPaneMap) Alignment.TopEnd else Alignment.BottomCenter)
                            .padding(PaddingValues(12.dp).withShellOverlayBottom())
                            .safeBottomBarPadding(),
                    )
                }
            } else if (useTwoPaneMap) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .padding(PaddingValues(12.dp).withShellOverlayBottom())
                        .testTag("map_world_view"),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                ) {
                    worldMapCanvas(Modifier.weight(1.15f).fillMaxHeight(), false, false, 0f)
                    activeInspectorSheet(Modifier.weight(0.85f).fillMaxHeight(), false, Dp.Unspecified)
                }
            } else {
                val expandedMaxHeight = MapScreenAccessibility.computeExpandedInspectorMaxHeightDp(availH.value).dp
                Column(
                    Modifier
                        .fillMaxSize()
                        .imePadding()
                        .testTag("map_world_view"),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        worldMapCanvas(Modifier.fillMaxSize(), true, true, 68f)
                        activeInspectorSheet(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth(),
                            true,
                            expandedMaxHeight,
                        )
                        LinkpointSnackbarHost(
                            hostState = snack,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(horizontal = 12.dp, vertical = 72.dp),
                        )
                    }
                    MapPortraitActionFooter(
                        isConnected = isConnected,
                        canTeleport = isConnected && destination.isNotBlank(),
                        onTeleport = triggerTeleport,
                        onBookmark = openBookmarkDialog,
                    )
                }
            }
        }

        if (showBookmarkDialog) {
            MapBookmarkDialog(
                host = host,
                isConnected = isConnected,
                disconnectedMsg = disconnectedMsg,
                scope = scope,
                snack = snack,
                bookmarkNameInput = bookmarkNameInput,
                onBookmarkNameInputChange = { bookmarkNameInput = it },
                bookmarkPinToFavorites = bookmarkPinToFavorites,
                onBookmarkPinToFavoritesChange = { bookmarkPinToFavorites = it },
                onDismiss = { showBookmarkDialog = false },
            )
        }

        MapScreenDialogs(
            host = host,
            context = context,
            uiState = uiState,
            isConnected = isConnected,
            disconnectedMsg = disconnectedMsg,
            scope = scope,
            snack = snack,
            clipboard = clipboard,
            jumpGridXInput = jumpGridXInput,
            onJumpGridXInputChange = { jumpGridXInput = it },
            jumpGridYInput = jumpGridYInput,
            onJumpGridYInputChange = { jumpGridYInput = it },
            landmarkUpdatedMsg = landmarkUpdatedMsg,
            landmarkUpdateFailedMsg = landmarkUpdateFailedMsg,
            landmarkDeletedMsg = landmarkDeletedMsg,
            landmarkDeleteFailedMsg = landmarkDeleteFailedMsg,
        )
    }
}

private fun buildMapBookmarkDefaultName(
    context: android.content.Context,
    region: RegionInfo,
    agentPosition: Vec3?,
    parcelName: String?,
): String {
    val px = (agentPosition?.x ?: 128f).toInt()
    val py = (agentPosition?.y ?: 128f).toInt()
    val pz = (agentPosition?.z ?: 30f).toInt()
    val simName = region.name?.takeIf { it.isNotBlank() }
        ?: context.getString(R.string.world_map_region_generic_fallback)
    val cleanParcel = parcelName?.takeIf { it.isNotBlank() }
    return if (cleanParcel != null) {
        "$cleanParcel, $simName ($px, $py, $pz)"
    } else {
        "$simName ($px, $py, $pz)"
    }
}

private fun applyMapSearchSelection(
    uiState: MapUiState,
    block: MapBlockInfo,
    currentRegion: RegionInfo,
    agentZ: Float?,
    preserveDestination: SlurlDestination?,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
): String {
    val baseTarget = MapScreenAccessibility.searchResultToTarget(block)
    uiState.viewport = MapScreenAccessibility.centerViewportOnBlock(uiState.viewport, block)
    return if (preserveDestination != null) {
        val targetX = preserveDestination.x.toFloat().coerceIn(
            MapScreenAccessibility.MIN_OVERRIDE_XY,
            MapScreenAccessibility.MAX_OVERRIDE_XY,
        )
        val targetY = preserveDestination.y.toFloat().coerceIn(
            MapScreenAccessibility.MIN_OVERRIDE_XY,
            MapScreenAccessibility.MAX_OVERRIDE_XY,
        )
        val targetZ = preserveDestination.z.toFloat().coerceIn(
            MapScreenAccessibility.MIN_OVERRIDE_Z,
            MapScreenAccessibility.MAX_OVERRIDE_Z,
        )
        uiState.selectedTarget = baseTarget.copy(localX = targetX, localY = targetY)
        syncSelectedCoords(targetX, targetY, targetZ)
        preserveDestination.toCoordinatePath()
    } else {
        uiState.selectedTarget = baseTarget
        val landingZ = MapScreenAccessibility.resolveLandingAltitude(
            isSameRegion = block.x == currentRegion.gridX && block.y == currentRegion.gridY,
            agentZ = agentZ,
            targetWaterHeight = block.waterHeight,
        )
        syncSelectedCoords(baseTarget.localX, baseTarget.localY, landingZ)
        "${block.name}/${baseTarget.localX.toInt()}/${baseTarget.localY.toInt()}/${landingZ.toInt()}"
    }
}

private fun launchMapRegionSearch(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    scope: CoroutineScope,
    disconnectedMsg: String,
    rawQuery: String,
    autoSelectFirst: Boolean,
    preserveDestination: SlurlDestination?,
    onSelect: (MapBlockInfo, SlurlDestination?) -> Unit,
) {
    val query = rawQuery.trim()
    if (query.isEmpty()) {
        uiState.searchResults = emptyList()
        uiState.lastSearchQuery = null
        uiState.searchError = null
        return
    }
    uiState.activeSearchJob?.cancel()
    uiState.activeSearchJob = scope.launch {
        uiState.isSearching = true
        uiState.searchError = null
        uiState.lastSearchQuery = query
        try {
            var found: List<MapBlockInfo> = emptyList()
            val dispatched = runConnectedSessionAction(
                session = host.session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = { uiState.searchError = it },
            ) {
                found = host.session.searchRegionsByName(query, timeoutMs = 8_000L)
            }
            if (dispatched) {
                uiState.searchResults = found
                if (autoSelectFirst && found.isNotEmpty()) {
                    val chosen = preserveDestination?.let { dest ->
                        found.firstOrNull { it.name.equals(dest.region, ignoreCase = true) }
                    } ?: found.first()
                    onSelect(chosen, preserveDestination)
                }
            } else {
                uiState.searchResults = emptyList()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            uiState.searchError = e.toUserFacingError(context, fallbackResId = R.string.world_map_region_search_failed)
            uiState.searchResults = emptyList()
        } finally {
            uiState.isSearching = false
        }
    }
}

internal suspend fun handleMapTeleportRequest(
    session: app.linkpoint.core.ViewerSession,
    dest: SlurlDestination,
    disconnectedMessage: String,
    fallbackErrorMessage: String,
    onDisconnected: (String) -> Unit,
    errorMapper: (Throwable) -> String = { fallbackErrorMessage },
    performTeleport: suspend (SlurlDestination) -> Unit = { target ->
        session.teleport(
            target.region,
            target.x.toFloat(),
            target.y.toFloat(),
            target.z.toFloat(),
        )
    },
) {
    try {
        val _ = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onDisconnected,
        ) {
            performTeleport(dest)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (session.teleportSession.value == null) {
            val reason = errorMapper(e).takeIf { it.isNotBlank() } ?: fallbackErrorMessage
            val attempt = session.startTeleportSession(
                dest.region,
                TeleportPresentationMode.BANNER_REMOTE,
            ).attemptId
            session.failTeleportSession(
                reason = reason,
                attemptId = attempt,
            )
        }
    }
}

@Composable
internal fun MapPortraitActionFooter(
    isConnected: Boolean,
    canTeleport: Boolean,
    onTeleport: () -> Unit,
    onBookmark: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        modifier = modifier
            .fillMaxWidth()
            .testTag("map_portrait_footer"),
        shape = RectangleShape,
        containerColor = cs.surfaceContainer,
        borderColor = cs.outlineVariant,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shellOverlayBottomPadding()
                .safeBottomBarPadding()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                enabled = canTeleport,
                onClick = onTeleport,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_teleport_button"),
            ) {
                Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.world_map_landmarks_teleport),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                enabled = isConnected,
                onClick = onBookmark,
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_create_landmark_button"),
            ) {
                Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.world_map_bookmark),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MapInspectorSheet(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    modifier: Modifier,
    isConnected: Boolean,
    disconnectedMsg: String,
    r: RegionInfo,
    teleportHistory: TeleportHistoryState,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    inventoryState: InventoryState,
    activeBeacon: WorldBeacon?,
    trackedFriend: TrackedFriendLocation?,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    clipboard: androidx.compose.ui.platform.Clipboard,
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    triggerTeleport: () -> Unit,
    triggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit,
    selectSearchResult: (MapBlockInfo, SlurlDestination?) -> Unit,
    minTileSizePx: Float,
    onWorldZoomLevelChange: (Int) -> Unit,
    activeInspectorTab: String,
    onActiveInspectorTabChange: (String) -> Unit,
    landmarkUnresolvedMsg: String,
    landmarkReadOnlyMsg: String,
    displayLandmarks: List<ResolvedLandmark>,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
    activeMapItemTypes: List<Int>,
    onBookmarkNameInputChange: (String) -> Unit,
    onBookmarkPinToFavoritesChange: (Boolean) -> Unit,
    isCompactPortrait: Boolean = false,
    isExpanded: Boolean = true,
    onExpandedChange: (Boolean) -> Unit = {},
    expandedMaxHeight: Dp = Dp.Unspecified,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val mod = modifier
    with(uiState) {
        val sel = selectedTarget
        val selIsSameRegion = sel != null && sel.gridX == r.gridX && sel.gridY == r.gridY
        val selBlock = sel?.let { mapBlocks[it.gridX to it.gridY] }
        val defaultSelectedZ = remember(sel, selIsSameRegion, selBlock?.waterHeight) {
            if (sel != null) {
                MapScreenAccessibility.resolveLandingAltitude(
                    isSameRegion = selIsSameRegion,
                    agentZ = snapshotAgentZ(host),
                    targetWaterHeight = selBlock?.waterHeight,
                )
            } else {
                SlurlParser.DEFAULT_Z.toFloat()
            }
        }
        val resolvedX = if (sel != null) {
            MapScreenAccessibility.parseCoordinateOverride(coordXInput, sel.localX, isZ = false)
        } else {
            SlurlParser.DEFAULT_X.toFloat()
        }
        val resolvedY = if (sel != null) {
            MapScreenAccessibility.parseCoordinateOverride(coordYInput, sel.localY, isZ = false)
        } else {
            SlurlParser.DEFAULT_Y.toFloat()
        }
        val resolvedZ = if (sel != null) {
            MapScreenAccessibility.parseCoordinateOverride(coordZInput, defaultSelectedZ, isZ = true)
        } else {
            defaultSelectedZ
        }
        val headerTitle = sel?.regionName ?: (r.name ?: "—")

        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            modifier = mod,
            shape = layout.topSheetShape(),
            containerColor = cs.surfaceContainerLow,
            borderColor = cs.outlineVariant,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = if (isCompactPortrait) 4.dp else 10.dp),
                verticalArrangement = Arrangement.spacedBy(if (isCompactPortrait) 6.dp else 10.dp),
            ) {
                if (isCompactPortrait) {
                    MapInspectorPeekHandle(
                        headerTitle = headerTitle,
                        selectedTarget = sel,
                        region = r,
                        agentPositionFlow = host.session.agentPosition,
                        resolvedX = resolvedX,
                        resolvedY = resolvedY,
                        resolvedZ = resolvedZ,
                        isExpanded = isExpanded,
                        onExpandedChange = onExpandedChange,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(32.dp)
                            .height(4.dp)
                            .clip(layout.dragHandleShape())
                            .background(cs.outline.copy(alpha = 0.6f)),
                    )
                }

                if (!isCompactPortrait || isExpanded) {
                    if (!isConnected) {
                        SimulatorReconnectingBanner(testTag = "map_reconnecting_banner")
                    }

                    val scrollModifier = if (isCompactPortrait && expandedMaxHeight != Dp.Unspecified) {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = expandedMaxHeight)
                            .verticalScroll(rememberScrollState())
                            .testTag("map_inspector_scroll")
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .testTag("map_inspector_scroll")
                    }
                    Column(
                        modifier = scrollModifier,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MapInspectorTeleportHeader(
                            host = host,
                            context = context,
                            uiState = uiState,
                            isConnected = isConnected,
                            disconnectedMsg = disconnectedMsg,
                            r = r,
                            mapBlocks = mapBlocks,
                            trackedFriend = trackedFriend,
                            scope = scope,
                            snack = snack,
                            clipboard = clipboard,
                            destination = destination,
                            onDestinationChange = onDestinationChange,
                            parsedDestination = parsedDestination,
                            triggerTeleport = triggerTeleport,
                            triggerRegionSearch = triggerRegionSearch,
                            sel = sel,
                            resolvedX = resolvedX,
                            resolvedY = resolvedY,
                            resolvedZ = resolvedZ,
                            headerTitle = headerTitle,
                            isCompactPortrait = isCompactPortrait,
                        )
                        MapInspectorSearchAndSelectionSection(
                            host = host,
                            context = context,
                            uiState = uiState,
                            isConnected = isConnected,
                            disconnectedMsg = disconnectedMsg,
                            scope = scope,
                            snack = snack,
                            selectSearchResult = selectSearchResult,
                            onDestinationChange = onDestinationChange,
                            sel = sel,
                            selIsSameRegion = selIsSameRegion,
                            defaultSelectedZ = defaultSelectedZ,
                            resolvedX = resolvedX,
                            resolvedY = resolvedY,
                            resolvedZ = resolvedZ,
                            showInlineSearchResults = !isCompactPortrait,
                        )
                        MapInspectorTabsSection(
                            host = host,
                            context = context,
                            uiState = uiState,
                            isConnected = isConnected,
                            disconnectedMsg = disconnectedMsg,
                            r = r,
                            mapBlocks = mapBlocks,
                            mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                            mapItems = mapItems,
                            inventoryState = inventoryState,
                            activeBeacon = activeBeacon,
                            scope = scope,
                            snack = snack,
                            clipboard = clipboard,
                            onDestinationChange = onDestinationChange,
                            minTileSizePx = minTileSizePx,
                            onWorldZoomLevelChange = onWorldZoomLevelChange,
                            activeInspectorTab = activeInspectorTab,
                            onActiveInspectorTabChange = onActiveInspectorTabChange,
                            landmarkUnresolvedMsg = landmarkUnresolvedMsg,
                            landmarkReadOnlyMsg = landmarkReadOnlyMsg,
                            displayLandmarks = displayLandmarks,
                            syncSelectedCoords = syncSelectedCoords,
                            activeMapItemTypes = activeMapItemTypes,
                            sel = sel,
                        )
                        MapInspectorQuickActionsSection(
                            host = host,
                            uiState = uiState,
                            isConnected = isConnected,
                            disconnectedMsg = disconnectedMsg,
                            r = r,
                            teleportHistory = teleportHistory,
                            scope = scope,
                            snack = snack,
                            onBookmarkNameInputChange = onBookmarkNameInputChange,
                            onBookmarkPinToFavoritesChange = onBookmarkPinToFavoritesChange,
                            showBookmarkButton = !isCompactPortrait,
                            showSnackbarHost = !isCompactPortrait,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MapInspectorPeekHandle(
    headerTitle: String,
    selectedTarget: MapTapResult.OnlineRegion?,
    region: RegionInfo,
    agentPositionFlow: StateFlow<Vec3?>,
    resolvedX: Float,
    resolvedY: Float,
    resolvedZ: Float,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val density = LocalDensity.current
    val dragThresholdPx = with(density) { 24.dp.toPx() }
    var dragDeltaPx by remember { mutableFloatStateOf(0f) }
    val sheetLabel = stringResource(R.string.world_map_tab_sim_info)
    val toggleCd = if (isExpanded) {
        stringResource(R.string.settings_panel_collapse_cd, sheetLabel)
    } else {
        stringResource(R.string.settings_panel_expand_cd, sheetLabel)
    }
    val stateLabel = if (isExpanded) {
        stringResource(R.string.a11y_state_expanded)
    } else {
        stringResource(R.string.a11y_state_collapsed)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = toggleCd
                stateDescription = stateLabel
            }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta -> dragDeltaPx += delta },
                onDragStarted = { dragDeltaPx = 0f },
                onDragStopped = { velocity ->
                    when {
                        dragDeltaPx <= -dragThresholdPx || velocity < -400f -> onExpandedChange(true)
                        dragDeltaPx >= dragThresholdPx || velocity > 400f -> onExpandedChange(false)
                    }
                    dragDeltaPx = 0f
                },
            )
            .audioClickable(role = Role.Button) { onExpandedChange(!isExpanded) }
            .padding(vertical = 4.dp)
            .testTag("map_inspector_handle"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(width = 32.dp, height = 4.dp)
                .clip(layout.dragHandleShape())
                .background(cs.outline.copy(alpha = 0.6f)),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = headerTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.linkpointHeading(),
                )
                MapInspectorSubtitle(
                    selectedTarget = selectedTarget,
                    region = region,
                    agentPositionFlow = agentPositionFlow,
                    resolvedX = resolvedX,
                    resolvedY = resolvedY,
                    resolvedZ = resolvedZ,
                )
            }
            Icon(
                imageVector = if (isExpanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun WorldMapCanvasPanel(
    host: ViewerHost,
    uiState: MapUiState,
    modifier: Modifier,
    r: RegionInfo,
    mapServerUrl: String?,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksLoading: Boolean,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    trackedFriend: TrackedFriendLocation?,
    defaultTileSizePx: Float,
    worldZoomLevel: Int,
    onWorldZoomLevelChange: (Int) -> Unit,
    onJumpGridXInputChange: (String) -> Unit,
    onJumpGridYInputChange: (String) -> Unit,
    tileSpan: Int,
    effectiveViewport: WorldMapViewport,
    applyWorldZoom: (Float) -> Unit,
    displayLandmarks: List<ResolvedLandmark>,
    visibleBounds: GridBounds,
    updateOverlayLayers: ((WorldMapOverlayLayers) -> WorldMapOverlayLayers) -> Unit,
    localTerrainTile: ImageBitmap?,
    latestMapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    latestRegion: RegionInfo,
    tierDefaults: DeviceTierDefaults,
    onDestinationChange: (String) -> Unit,
    onSelectTile: (MapTapResult) -> Unit,
    snack: SnackbarHostState,
    isCompactPortrait: Boolean = false,
    showFloatingSearch: Boolean = false,
    reservedBottomDp: Float = 0f,
    isConnected: Boolean = true,
    destination: String = "",
    parsedDestination: SlurlDestination? = null,
    onUserSearchInputChange: (String) -> Unit = {},
    onTriggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit = { _, _, _ -> },
    onSelectSearchResult: (MapBlockInfo) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val mod = modifier
    with(uiState) {
        val latestViewport by rememberUpdatedState(effectiveViewport)
        val latestTileSpan by rememberUpdatedState(tileSpan)
        val latestApplyWorldZoom by rememberUpdatedState(applyWorldZoom)
        val activeAccountScope = remember(host.prefs.gridKey, host.session.selfName) { host.activeAccountKey() }
        val journalRevision by host.snapshotJournalStore.revision.collectAsStateWithLifecycle()
        val photoMemoryPins by produceState<List<WorldMapPhotoMemoryPin>>(
            initialValue = emptyList(),
            key1 = activeAccountScope,
            key2 = journalRevision,
        ) {
            value = withContext(Dispatchers.IO) {
                WorldMapPhotoMemoryLogic.groupByRegion(
                    host.snapshotJournalStore.loadGeoTaggedEntries(activeAccountScope),
                )
            }
        }
        var selectedPhotoMemoryPin by remember { mutableStateOf<WorldMapPhotoMemoryPin?>(null) }
        val latestPhotoMemoryPins by rememberUpdatedState(photoMemoryPins)
        val latestShowPhotoMemories by rememberUpdatedState(overlayLayers.showPhotoMemories)
        val photoPinHitRadiusPx = with(LocalDensity.current) { 28.dp.toPx() }
        val mapClipboard = LocalClipboard.current
        val mapContext = LocalContext.current
        val mapScope = rememberCoroutineScope()
        val mapDisconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
        val accessibilityEnabled = remember(mapContext) {
            val am = mapContext.getSystemService(AccessibilityManager::class.java)
            am != null && (am.isEnabled || am.isTouchExplorationEnabled)
        }
        val inputModeManager = LocalInputModeManager.current
        var canvasHasKeyboardFocus by remember { mutableStateOf(false) }
        var canvasDirectlyFocused by remember { mutableStateOf(false) }
        var mapNavigationActive by remember { mutableStateOf(false) }
        BackHandler(enabled = mapNavigationActive) { mapNavigationActive = false }
        val showDirectionalPanBar = MapScreenAccessibility.shouldShowDirectionalPanBar(
            accessibilityEnabled = accessibilityEnabled,
            keyboardNavigationActive = inputModeManager.inputMode == InputMode.Keyboard || canvasHasKeyboardFocus,
            panPadToggleEnabled = showPanPad,
        )
        val currentRegionLabel = r.name?.trim()?.takeIf { it.isNotEmpty() } ?: "${r.gridX}, ${r.gridY}"
        val zoomPercent = MapScreenAccessibility.formatWorldMapZoomPercent(effectiveViewport.tileSizePx)
        val worldMapCanvasCd = stringResource(R.string.world_map_canvas_cd)
        val baseCanvasState = stringResource(
            R.string.world_map_canvas_state,
            currentRegionLabel,
            zoomPercent,
        )
        val worldMapCanvasState = if (mapNavigationActive) {
            stringResource(R.string.world_map_navigation_mode_active_state, baseCanvasState)
        } else {
            baseCanvasState
        }
        val panNorthLabel = stringResource(R.string.world_map_action_pan_north)
        val panSouthLabel = stringResource(R.string.world_map_action_pan_south)
        val panEastLabel = stringResource(R.string.world_map_action_pan_east)
        val panWestLabel = stringResource(R.string.world_map_action_pan_west)
        val zoomInLabel = stringResource(R.string.world_map_action_zoom_in)
        val zoomOutLabel = stringResource(R.string.world_map_action_zoom_out)
        val recenterLabel = stringResource(R.string.world_map_action_recenter)
        val mapCanvasSemantics = MapScreenAccessibility.buildWorldMapCanvasSemantics(
            canvasDescription = worldMapCanvasCd,
            canvasState = worldMapCanvasState,
            panNorthLabel = panNorthLabel,
            panSouthLabel = panSouthLabel,
            panEastLabel = panEastLabel,
            panWestLabel = panWestLabel,
            zoomInLabel = zoomInLabel,
            zoomOutLabel = zoomOutLabel,
            recenterLabel = recenterLabel,
            onPanNorth = { viewport = viewport.panByRegions(0f, tileSpan.toFloat()) },
            onPanSouth = { viewport = viewport.panByRegions(0f, -tileSpan.toFloat()) },
            onPanEast = { viewport = viewport.panByRegions(tileSpan.toFloat(), 0f) },
            onPanWest = { viewport = viewport.panByRegions(-tileSpan.toFloat(), 0f) },
            onZoomIn = { applyWorldZoom(1.25f) },
            onZoomOut = { applyWorldZoom(0.8f) },
            onRecenter = {
                onWorldZoomLevelChange(1)
                viewport = WorldMapViewport(
                    centerGridX = r.gridX + 0.5f,
                    centerGridY = r.gridY + 0.5f,
                    tileSizePx = defaultTileSizePx,
                )
                selectedTarget = null
            },
        )
        val chromeModifier = if (isCompactPortrait) {
            Modifier
        } else {
            Modifier
                .clip(MaterialTheme.shapes.medium)
                .border(1.dp, cs.outlineVariant, MaterialTheme.shapes.medium)
        }

        BoxWithConstraints(
            modifier = mod
                .then(chromeModifier)
                .background(Color(MapTiles.WATER_COLOR))
                .clipToBounds()
                .onFocusChanged { focusState ->
                    canvasHasKeyboardFocus = focusState.hasFocus
                    canvasDirectlyFocused = focusState.isFocused
                    if (!focusState.isFocused) {
                        mapNavigationActive = false
                    }
                }
                .linkpointFocusable()
                .onKeyEvent { event ->
                    if (!canvasDirectlyFocused) return@onKeyEvent false
                    MapScreenAccessibility.handleWorldMapKeyEvent(
                        key = event.key,
                        type = event.type,
                        isNavigationActive = mapNavigationActive,
                        onActivateNavigation = { mapNavigationActive = true },
                        onDeactivateNavigation = { mapNavigationActive = false },
                        onPanNorth = { viewport = viewport.panByRegions(0f, latestTileSpan.toFloat()) },
                        onPanSouth = { viewport = viewport.panByRegions(0f, -latestTileSpan.toFloat()) },
                        onPanEast = { viewport = viewport.panByRegions(latestTileSpan.toFloat(), 0f) },
                        onPanWest = { viewport = viewport.panByRegions(-latestTileSpan.toFloat(), 0f) },
                        onZoomIn = { latestApplyWorldZoom(1.25f) },
                        onZoomOut = { latestApplyWorldZoom(0.8f) },
                        onSelectCenter = {
                            val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                            val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                            val currentEffectiveViewport = if (latestTileSpan == 1) {
                                viewport
                            } else {
                                viewport.copy(tileSizePx = viewport.tileSizePx / latestTileSpan.toFloat())
                            }
                            selectWorldMapPoint(
                                xPx = w / 2f,
                                yPx = h / 2f,
                                widthPx = w,
                                heightPx = h,
                                showPhotoMemories = latestShowPhotoMemories,
                                viewport = currentEffectiveViewport,
                                photoMemoryPins = latestPhotoMemoryPins,
                                photoPinHitRadiusPx = photoPinHitRadiusPx,
                                blocks = latestMapBlocks,
                                currentRegion = latestRegion,
                                onSelectPhotoPin = { selectedPhotoMemoryPin = it },
                                onSelectTile = onSelectTile,
                            )
                        },
                    )
                }
                .semantics(properties = mapCanvasSemantics)
                .testTag("world_map_canvas")
                .onSizeChanged { canvasSize = it }
                .pointerInput(r.handle) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val span = latestTileSpan.toFloat()
                        viewport = viewport.panByPixels(pan.x * span, pan.y * span)
                        if (zoom != 1f) {
                            latestApplyWorldZoom(zoom)
                        }
                    }
                }
                .pointerInput(r.handle) {
                    detectTapGestures { offset ->
                        selectWorldMapPoint(
                            xPx = offset.x,
                            yPx = offset.y,
                            widthPx = size.width.toFloat(),
                            heightPx = size.height.toFloat(),
                            showPhotoMemories = latestShowPhotoMemories,
                            viewport = latestViewport,
                            photoMemoryPins = latestPhotoMemoryPins,
                            photoPinHitRadiusPx = photoPinHitRadiusPx,
                            blocks = latestMapBlocks,
                            currentRegion = latestRegion,
                            onSelectPhotoPin = { selectedPhotoMemoryPin = it },
                            onSelectTile = onSelectTile,
                        )
                    }
                },
        ) {
            // 1. Static/viewport-keyed tile layer isolated from live movement and radar emissions
            WorldMapTileLayer(
                viewport = effectiveViewport,
                canvasSize = canvasSize,
                region = r,
                mapBlocks = mapBlocks,
                mapServerUrl = mapServerUrl,
                localTerrainTile = localTerrainTile,
                mapTileLoader = host.mapTileLoader,
                onSelectTile = onSelectTile,
                worldZoomLevel = worldZoomLevel,
                tileSpan = tileSpan,
                displayTileSizePx = viewport.tileSizePx,
                maxHalfSpan = tierDefaults.worldMapRenderHalfSpan,
            )

            // 2. Live avatar radar dots, remote MapItem markers, YOU reticle, tracked friend beacon, and YOU badge
            WorldMapLiveOverlay(
                viewport = effectiveViewport,
                canvasSize = canvasSize,
                region = r,
                trackedFriend = trackedFriend,
                agentPositionFlow = host.session.agentPosition,
                nearbyFlow = host.session.nearby,
                mapItems = mapItems,
                displayTileSizePx = viewport.tileSizePx,
                overlayLayers = overlayLayers,
                photoMemoryPins = photoMemoryPins,
                onSelectPhotoMemoryPin = { selectedPhotoMemoryPin = it },
            )

            // Live Friend Beacon Pin when a friend has been located via FindAgent
            trackedFriend?.takeIf { it.status == TrackedFriendLocation.Status.LOCATED }?.let { friendLoc ->
                val beaconPt = effectiveViewport.gridToScreen(
                    friendLoc.gridX + friendLoc.localX / 256f,
                    friendLoc.gridY + friendLoc.localY / 256f,
                    canvasSize.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat().coerceAtLeast(1f),
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .offset { IntOffset((beaconPt.x - 40f).roundToInt(), (beaconPt.y - 46f).roundToInt()) }
                        .testTag("map_friend_beacon"),
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = MaterialTheme.shapes.extraSmall,
                        containerColor = cs.tertiaryContainer,
                        contentColor = cs.onTertiaryContainer,
                        borderColor = cs.tertiary,
                    ) {
                        Text(
                            text = friendLoc.friendName?.takeIf { it.isNotBlank() } ?: "—",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = CircleShape,
                        containerColor = cs.tertiaryContainer,
                        contentColor = cs.onTertiaryContainer,
                        borderColor = cs.tertiary,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Person,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // Interactive Landmark Pins for resolved user landmarks in the visible viewport
            val visibleLandmarks = remember(displayLandmarks, visibleBounds) {
                WorldMapLandmarksLogic.visibleLandmarkPins(displayLandmarks, visibleBounds)
            }
            for (lm in visibleLandmarks) {
                val lmGridX = lm.gridX ?: continue
                val lmGridY = lm.gridY ?: continue
                val lmPt = effectiveViewport.gridToScreen(
                    lmGridX + (lm.localX / 256f).coerceIn(0f, 1f),
                    lmGridY + (lm.localY / 256f).coerceIn(0f, 1f),
                    canvasSize.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat().coerceAtLeast(1f),
                )
                val lmFallbackRegionName = stringResource(R.string.world_map_region_coords_fallback, lmGridX, lmGridY)
                ThemedClickableSurface(
                    onClick = {
                        val blk = mapBlocks[lmGridX to lmGridY]
                        val regionName = lm.regionName?.takeIf { it.isNotBlank() }
                            ?: blk?.name?.takeIf { it.isNotBlank() }
                            ?: lmFallbackRegionName
                        val handle = lm.regionHandle ?: MapTiles.regionHandle(lmGridX, lmGridY)
                        selectedTarget = MapTapResult.OnlineRegion(
                            gridX = lmGridX,
                            gridY = lmGridY,
                            localX = lm.localX,
                            localY = lm.localY,
                            regionName = regionName,
                            access = blk?.access,
                            regionHandle = handle,
                        )
                        onDestinationChange("$regionName/${lm.localX.toInt()}/${lm.localY.toInt()}/${lm.localZ.toInt()}")
                    },
                    shape = CircleShape,
                    color = if (lm.isFavorite) cs.tertiaryContainer else cs.secondaryContainer,
                    contentColor = if (lm.isFavorite) cs.onTertiaryContainer else cs.onSecondaryContainer,
                    borderColor = if (lm.isFavorite) cs.tertiary else cs.secondary,
                    modifier = Modifier
                        .offset { IntOffset((lmPt.x - 14f).roundToInt(), (lmPt.y - 14f).roundToInt()) }
                        .size(28.dp)
                        .testTag("map_landmark_pin_${lm.itemId}"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (lm.isFavorite) Icons.Filled.Star else Icons.Filled.Place,
                            contentDescription = lm.name,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            // Highlighted Destination Pin when an online region is tapped
            selectedTarget?.let { target ->
                val pinPt = effectiveViewport.gridToScreen(
                    target.gridX + target.localX / 256f,
                    target.gridY + target.localY / 256f,
                    canvasSize.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat().coerceAtLeast(1f),
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .offset { IntOffset((pinPt.x - 40f).roundToInt(), (pinPt.y - 46f).roundToInt()) }
                        .testTag("map_destination_pin"),
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = MaterialTheme.shapes.extraSmall,
                        containerColor = cs.surfaceContainerHigh,
                        borderColor = cs.primary,
                    ) {
                        Text(
                            text = target.regionName,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = CircleShape,
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.LocationOn,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            val resolvedZoomStackLayout = MapScreenAccessibility.resolveZoomStackLayout(
                availableCanvasHeightDp = maxHeight.value,
                reservedBottomDp = reservedBottomDp,
            )
            val zoomStackLayout = when {
                resolvedZoomStackLayout == MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 &&
                    maxWidth < 224.dp -> MapScreenAccessibility.MapZoomStackLayout.VERTICAL

                resolvedZoomStackLayout == MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 &&
                    maxWidth < 300.dp -> MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL

                else -> resolvedZoomStackLayout
            }
            val floatingSearchEndInset = when (zoomStackLayout) {
                MapScreenAccessibility.MapZoomStackLayout.VERTICAL -> 64.dp
                MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 -> 112.dp
                MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> 8.dp
            }
            val floatingSearchTopInset = when (zoomStackLayout) {
                MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> 62.dp
                else -> 8.dp
            }
            val placeFloatingSearchAndHudSideBySide =
                maxHeight < 220.dp && (maxWidth - 8.dp - floatingSearchEndInset) >= 340.dp

            // 2.5. Floating Top-Left Search Overlay (compact portrait) + Grid Coordinate HUD
            val gridHudChip: @Composable (Modifier) -> Unit = { chipModifier ->
                ThemedSurface(
                    modifier = chipModifier.testTag("map_grid_hud"),
                    role = ThemedSurfaceRole.CARD,
                    shape = MaterialTheme.shapes.medium,
                    containerColor = cs.surfaceContainer.copy(alpha = 0.92f),
                    borderColor = cs.outlineVariant,
                ) {
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .minimumInteractiveComponentSize()
                                .audioClickable(role = Role.Button) {
                                    onJumpGridXInputChange(floor(viewport.centerGridX).toInt().toString())
                                    onJumpGridYInputChange(floor(viewport.centerGridY).toInt().toString())
                                    showJumpGridDialog = true
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                                .testTag("map_jump_grid_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.world_map_hud_coords,
                                    floor(viewport.centerGridX).toInt(),
                                    floor(viewport.centerGridY).toInt(),
                                    worldZoomLevel,
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (mapBlocksLoading) {
                            CrystalLoader(
                                size = 24.dp,
                                variant = CrystalLoaderVariant.Inline,
                                bounded = false,
                            )
                        } else {
                            ThemedIconButton(
                                onClick = {
                                    val _ = host.session.requestMapBlocksForViewport(
                                        minX = visibleBounds.minX,
                                        maxX = visibleBounds.maxX,
                                        minY = visibleBounds.minY,
                                        maxY = visibleBounds.maxY,
                                        centerX = viewport.centerGridX,
                                        centerY = viewport.centerGridY,
                                        forceRefresh = true,
                                    )
                                },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("map_refresh_blocks_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = stringResource(R.string.world_map_refresh),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        ThemedIconButton(
                            onClick = { showPanPad = !showPanPad },
                            checked = showPanPad,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("map_pan_pad_toggle"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.OpenWith,
                                contentDescription = stringResource(R.string.enum_movement_control_style_dpad),
                                tint = if (showPanPad) cs.primary else cs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            if (isCompactPortrait && showFloatingSearch) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(
                            top = floatingSearchTopInset,
                            start = 8.dp,
                            end = floatingSearchEndInset,
                        ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (placeFloatingSearchAndHudSideBySide) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            WorldMapFloatingSearchBar(
                                destination = destination,
                                onDestinationChange = onUserSearchInputChange,
                                parsedDestination = parsedDestination,
                                isConnected = isConnected,
                                isSearching = isSearching,
                                onFind = { onTriggerRegionSearch(destination, false, null) },
                                onImeSearch = {
                                    val query = parsedDestination?.region?.takeIf { it.isNotBlank() } ?: destination
                                    onTriggerRegionSearch(query, true, parsedDestination)
                                },
                                modifier = Modifier.weight(1f),
                                inputModifier = Modifier.worldTextInputFocus(host.worldInput),
                            )
                            gridHudChip(Modifier)
                        }
                    } else {
                        WorldMapFloatingSearchBar(
                            destination = destination,
                            onDestinationChange = onUserSearchInputChange,
                            parsedDestination = parsedDestination,
                            isConnected = isConnected,
                            isSearching = isSearching,
                            onFind = { onTriggerRegionSearch(destination, false, null) },
                            onImeSearch = {
                                val query = parsedDestination?.region?.takeIf { it.isNotBlank() } ?: destination
                                onTriggerRegionSearch(query, true, parsedDestination)
                            },
                            inputModifier = Modifier.worldTextInputFocus(host.worldInput),
                        )
                        gridHudChip(Modifier)
                    }
                    WorldMapFloatingSearchResultsOverlay(
                        isSearching = isSearching,
                        searchError = searchError,
                        searchResults = searchResults,
                        lastSearchQuery = lastSearchQuery,
                        selectedTarget = selectedTarget,
                        onSelectResult = onSelectSearchResult,
                    )
                }
            } else {
                gridHudChip(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                )
            }

            // 3. Adaptive Top-Right Zoom, Recenter & Layers Pill (48.dp touch targets)
            WorldMapAdaptiveZoomStack(
                layout = zoomStackLayout,
                showLegendSheet = showLegendSheet,
                onZoomIn = { applyWorldZoom(1.25f) },
                onZoomOut = { applyWorldZoom(0.8f) },
                onRecenter = {
                    onWorldZoomLevelChange(1)
                    viewport = WorldMapViewport(
                        centerGridX = r.gridX + 0.5f,
                        centerGridY = r.gridY + 0.5f,
                        tileSizePx = defaultTileSizePx,
                    )
                    selectedTarget = null
                },
                onToggleLegend = { showLegendSheet = true },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (isCompactPortrait) 8.dp else 10.dp),
            )

            if (showLegendSheet) {
                WorldMapLegendSheet(
                    layers = overlayLayers,
                    onUpdateLayers = updateOverlayLayers,
                    onReset = { updateOverlayLayers { WorldMapOverlayLayers.DEFAULT } },
                    onDismiss = { showLegendSheet = false },
                )
            }
            selectedPhotoMemoryPin?.let { pin ->
                WorldMapPhotoMemorySheet(
                    pin = pin,
                    accountScope = activeAccountScope,
                    journalStore = host.snapshotJournalStore,
                    onTeleport = { entry ->
                        dispatchPhotoMemoryTeleport(
                            session = host.session,
                            pin = pin,
                            entry = entry,
                            disconnectedMessage = mapDisconnectedMsg,
                            rejectedMessage = mapContext.getString(R.string.world_map_photo_memory_teleport_rejected),
                            scope = mapScope,
                            snack = snack,
                            onTeleportStarted = { selectedPhotoMemoryPin = null },
                        )
                    },
                    onCopySlurl = { slurl ->
                        copyPhotoMemorySlurl(
                            slurl = slurl,
                            clipLabel = mapContext.getString(R.string.world_map_photo_memory_slurl_label),
                            copiedMessage = mapContext.getString(R.string.world_map_copied_slurl, slurl),
                            clipboard = mapClipboard,
                            scope = mapScope,
                            snack = snack,
                        )
                    },
                    onRemoveEntry = { entry ->
                        mapScope.launch {
                            val _ = withContext(Dispatchers.IO) {
                                host.snapshotJournalStore.removeEntry(activeAccountScope, entry.id)
                            }
                            val remaining = pin.entries.filterNot { it.id == entry.id }
                            selectedPhotoMemoryPin = if (remaining.isEmpty()) null else pin.copy(entries = remaining)
                        }
                    },
                    onDismiss = { selectedPhotoMemoryPin = null },
                )
            }

            // 4. Accessible Directional Pan Step Controls (shown only for TalkBack, keyboard, or pan-pad toggle)
            if (showDirectionalPanBar) {
                WorldMapDirectionalPanBar(
                    onPanWest = { viewport = viewport.panByRegions(-tileSpan.toFloat(), 0f) },
                    onPanNorth = { viewport = viewport.panByRegions(0f, tileSpan.toFloat()) },
                    onPanSouth = { viewport = viewport.panByRegions(0f, -tileSpan.toFloat()) },
                    onPanEast = { viewport = viewport.panByRegions(tileSpan.toFloat(), 0f) },
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(
                            start = 8.dp,
                            end = 8.dp,
                            top = 8.dp,
                            bottom = if (reservedBottomDp > 0f) (reservedBottomDp + 8f).dp else 8.dp,
                        ),
                )
            }

            if (mapNavigationActive) {
                WorldMapReticleOverlay(modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

internal fun selectWorldMapPoint(
    xPx: Float,
    yPx: Float,
    widthPx: Float,
    heightPx: Float,
    showPhotoMemories: Boolean,
    viewport: WorldMapViewport,
    photoMemoryPins: List<WorldMapPhotoMemoryPin>,
    photoPinHitRadiusPx: Float,
    blocks: Map<Pair<Int, Int>, MapBlockInfo>,
    currentRegion: RegionInfo,
    onSelectPhotoPin: (WorldMapPhotoMemoryPin) -> Unit,
    onSelectTile: (MapTapResult) -> Unit,
) {
    if (showPhotoMemories) {
        val hitPin = WorldMapPhotoMemoryLogic.hitTestPin(
            tapX = xPx,
            tapY = yPx,
            widthPx = widthPx,
            heightPx = heightPx,
            viewport = viewport,
            pins = photoMemoryPins,
            hitRadiusPx = photoPinHitRadiusPx,
        )
        if (hitPin != null) {
            onSelectPhotoPin(hitPin)
            return
        }
    }
    val hit = viewport.resolveTap(
        tapX = xPx,
        tapY = yPx,
        widthPx = widthPx,
        heightPx = heightPx,
        blocks = blocks,
        currentGridX = currentRegion.gridX,
        currentGridY = currentRegion.gridY,
        currentRegionName = currentRegion.name,
        currentAccess = currentRegion.access,
    )
    onSelectTile(hit)
}

@Composable
internal fun WorldMapReticleOverlay(
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val reticleCd = stringResource(R.string.world_map_reticle_cd)
    Canvas(
        modifier = modifier
            .size(44.dp)
            .semantics { contentDescription = reticleCd }
            .testTag("world_map_reticle"),
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outerRadius = size.minDimension * 0.32f
        val armStart = outerRadius + 3.dp.toPx()
        val armEnd = size.minDimension * 0.48f
        val haloColor = cs.scrim.copy(alpha = 0.72f)
        val reticleColor = cs.primary
        val haloStroke = 4.dp.toPx()
        val lineStroke = 2.dp.toPx()

        drawCircle(
            color = haloColor,
            radius = outerRadius,
            center = Offset(cx, cy),
            style = Stroke(width = haloStroke),
        )
        drawCircle(
            color = reticleColor,
            radius = outerRadius,
            center = Offset(cx, cy),
            style = Stroke(width = lineStroke),
        )

        val arms = listOf(
            Offset(cx, cy - armEnd) to Offset(cx, cy - armStart),
            Offset(cx, cy + armStart) to Offset(cx, cy + armEnd),
            Offset(cx - armEnd, cy) to Offset(cx - armStart, cy),
            Offset(cx + armStart, cy) to Offset(cx + armEnd, cy),
        )
        for ((start, end) in arms) {
            drawLine(
                color = haloColor,
                start = start,
                end = end,
                strokeWidth = haloStroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = reticleColor,
                start = start,
                end = end,
                strokeWidth = lineStroke,
                cap = StrokeCap.Round,
            )
        }
        drawCircle(color = haloColor, radius = 3.dp.toPx(), center = Offset(cx, cy))
        drawCircle(color = reticleColor, radius = 1.8.dp.toPx(), center = Offset(cx, cy))
    }
}

@Composable
internal fun WorldMapFloatingSearchBar(
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    isConnected: Boolean,
    isSearching: Boolean,
    onFind: () -> Unit,
    onImeSearch: () -> Unit,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val destinationError = if (destination.isNotBlank() && parsedDestination == null) {
        stringResource(R.string.world_map_destination_invalid)
    } else {
        null
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainer.copy(alpha = 0.95f),
        borderColor = cs.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("map_floating_search_bar"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ThemedTextField(
                value = destination,
                onValueChange = onDestinationChange,
                modifier = Modifier
                    .weight(1f)
                    .then(inputModifier)
                    .linkpointFieldError(destinationError)
                    .testTag("map_destination_input"),
                accessibilityLabel = stringResource(R.string.world_map_teleport_to_region_or_slurl),
                placeholder = {
                    Text(
                        text = stringResource(R.string.world_map_teleport_to_region_or_slurl),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                isError = destinationError != null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (destination.isNotBlank()) onImeSearch()
                    },
                ),
                singleLine = true,
            )
            ThemedIconButton(
                enabled = isConnected && destination.isNotBlank() && !isSearching,
                onClick = onFind,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_find_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = stringResource(R.string.world_map_find),
                    tint = if (isConnected && destination.isNotBlank() && !isSearching) {
                        cs.primary
                    } else {
                        cs.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
internal fun WorldMapFloatingSearchResultsOverlay(
    isSearching: Boolean,
    searchError: String?,
    searchResults: List<MapBlockInfo>,
    lastSearchQuery: String?,
    selectedTarget: MapTapResult.OnlineRegion?,
    onSelectResult: (MapBlockInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    when {
        isSearching -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = MaterialTheme.shapes.small,
                containerColor = cs.surfaceContainer.copy(alpha = 0.96f),
                borderColor = cs.outlineVariant,
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("map_search_loading"),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SkeletonCardList(
                        count = 2,
                        contentDescription = stringResource(R.string.world_map_searching_regions),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(R.string.world_map_searching_regions),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }

        searchError != null -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = MaterialTheme.shapes.small,
                containerColor = cs.surfaceContainer.copy(alpha = 0.96f),
                borderColor = cs.error,
                modifier = modifier.fillMaxWidth(),
            ) {
                ThemedInlineStatusText(
                    text = searchError,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("map_search_error"),
                )
            }
        }

        searchResults.isNotEmpty() -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = MaterialTheme.shapes.small,
                containerColor = cs.surfaceContainer.copy(alpha = 0.97f),
                borderColor = cs.outlineVariant,
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("map_search_results_list"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                ) {
                    searchResults.forEachIndexed { idx, block ->
                        val isSelected = selectedTarget != null &&
                            selectedTarget.gridX == block.x &&
                            selectedTarget.gridY == block.y
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .background(
                                    if (isSelected) cs.subtleContainerTint(ContainerTone.PRIMARY, alpha = 0.16f) else Color.Transparent,
                                )
                                .audioSelectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = { onSelectResult(block) },
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .testTag("map_search_result_${block.x}_${block.y}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = block.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSelected) cs.primary else cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${localizedRegionRatingLabel(MapTiles.ratingKind(block.access))} · ${MapScreenAccessibility.formatResidentCount(block.agents).asString()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val nowMs = System.currentTimeMillis()
                                RegionHealthBadge(
                                    block = block,
                                    fetchedAtMs = nowMs,
                                    nowMs = nowMs,
                                    testTag = "map_search_result_health_${block.x}_${block.y}",
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = stringResource(R.string.world_map_selected_region_cd),
                                        tint = cs.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                        if (idx < searchResults.lastIndex) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                    }
                }
            }
        }

        lastSearchQuery != null -> {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = MaterialTheme.shapes.small,
                containerColor = cs.surfaceContainer.copy(alpha = 0.96f),
                borderColor = cs.outlineVariant,
                modifier = modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.world_map_no_regions_found, lastSearchQuery),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("map_search_no_results"),
                )
            }
        }
    }
}

@Composable
internal fun WorldMapAdaptiveZoomStack(
    layout: MapScreenAccessibility.MapZoomStackLayout,
    showLegendSheet: Boolean,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onRecenter: () -> Unit,
    onToggleLegend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val zoomInButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onZoomIn,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_zoom_in"),
        ) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.world_map_action_zoom_in))
        }
    }
    val zoomOutButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onZoomOut,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_zoom_out"),
        ) {
            Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.world_map_action_zoom_out))
        }
    }
    val recenterButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onRecenter,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_recenter"),
        ) {
            Icon(Icons.Filled.MyLocation, contentDescription = stringResource(R.string.world_map_recenter_cd), tint = cs.primary)
        }
    }
    val legendButton: @Composable () -> Unit = {
        ThemedIconButton(
            onClick = onToggleLegend,
            checked = showLegendSheet,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("map_legend_button"),
        ) {
            Icon(
                imageVector = Icons.Filled.Layers,
                contentDescription = stringResource(R.string.world_map_legend_button_cd),
                tint = if (showLegendSheet) cs.primary else cs.onSurface,
            )
        }
    }

    ThemedSurface(
        modifier = modifier.testTag("map_zoom_stack"),
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainer.copy(alpha = 0.94f),
        borderColor = cs.outlineVariant,
    ) {
        when (layout) {
            MapScreenAccessibility.MapZoomStackLayout.VERTICAL -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    zoomInButton()
                    ThemedHorizontalDivider(modifier = Modifier.width(36.dp))
                    zoomOutButton()
                    ThemedHorizontalDivider(modifier = Modifier.width(36.dp))
                    recenterButton()
                    ThemedHorizontalDivider(modifier = Modifier.width(36.dp))
                    legendButton()
                }
            }

            MapScreenAccessibility.MapZoomStackLayout.GRID_2X2 -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        zoomInButton()
                        zoomOutButton()
                    }
                    ThemedHorizontalDivider(modifier = Modifier.width(84.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        recenterButton()
                        legendButton()
                    }
                }
            }

            MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    zoomInButton()
                    zoomOutButton()
                    recenterButton()
                    legendButton()
                }
            }
        }
    }
}

@Composable
internal fun WorldMapDirectionalPanBar(
    onPanWest: () -> Unit,
    onPanNorth: () -> Unit,
    onPanSouth: () -> Unit,
    onPanEast: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = modifier.testTag("map_pan_bar"),
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainer.copy(alpha = 0.90f),
        borderColor = cs.outlineVariant,
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedIconButton(
                onClick = onPanWest,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_west"),
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.world_map_pan_west_cd))
            }
            ThemedIconButton(
                onClick = onPanNorth,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_north"),
            ) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.world_map_pan_north_cd))
            }
            ThemedIconButton(
                onClick = onPanSouth,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_south"),
            ) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.world_map_pan_south_cd))
            }
            ThemedIconButton(
                onClick = onPanEast,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_pan_east"),
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.world_map_pan_east_cd))
            }
        }
    }
}

@Composable
private fun MapInspectorTeleportHeader(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    r: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    trackedFriend: TrackedFriendLocation?,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    clipboard: androidx.compose.ui.platform.Clipboard,
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    triggerTeleport: () -> Unit,
    triggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit,
    sel: MapTapResult.OnlineRegion?,
    resolvedX: Float,
    resolvedY: Float,
    resolvedZ: Float,
    headerTitle: String,
    isCompactPortrait: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    with(uiState) {
        if (!isCompactPortrait) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.linkpointHeading(),
                    )
                    MapInspectorSubtitle(
                        selectedTarget = sel,
                        region = r,
                        agentPositionFlow = host.session.agentPosition,
                        resolvedX = resolvedX,
                        resolvedY = resolvedY,
                        resolvedZ = resolvedZ,
                    )
                }
                Spacer(Modifier.width(8.dp))
                ThemedButton(
                    onClick = host::openPlacesDrawer,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_open_places_button"),
                ) {
                    Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_map_places))
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = host::openPlacesDrawer,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_open_places_button"),
                ) {
                    Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_map_places))
                }
            }
        }

        // Tracked Friend Beacon Status & One-Tap Teleport Card (FindAgent)
        trackedFriend?.let { friendLoc ->
            val friendDisplayName = friendLoc.friendName?.takeIf { it.isNotBlank() } ?: "—"
            val friendRegionName = mapBlocks[friendLoc.gridX to friendLoc.gridY]?.name?.takeIf { it.isNotBlank() }
                ?: if (friendLoc.gridX == r.gridX && friendLoc.gridY == r.gridY) {
                    r.name?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                ?: stringResource(R.string.world_map_region_coords_fallback, friendLoc.gridX, friendLoc.gridY)
            val isUnavailable = friendLoc.status == TrackedFriendLocation.Status.UNAVAILABLE
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = MaterialTheme.shapes.small,
                containerColor = if (isUnavailable) cs.subtleContainerTint(ContainerTone.ERROR) else cs.subtleContainerTint(ContainerTone.TERTIARY),
                borderColor = if (isUnavailable) cs.error else cs.tertiary,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(
                        if (isUnavailable) "map_friend_tracking_unavailable" else "map_friend_tracking_card",
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = friendDisplayName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isUnavailable) cs.onErrorContainer else cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val statusText = when (friendLoc.status) {
                                TrackedFriendLocation.Status.SEARCHING -> stringResource(
                                    R.string.world_map_friend_locating,
                                    friendDisplayName,
                                )

                                TrackedFriendLocation.Status.UNAVAILABLE -> stringResource(
                                    R.string.world_map_friend_unavailable,
                                    friendDisplayName,
                                )

                                TrackedFriendLocation.Status.LOCATED -> "$friendRegionName (${friendLoc.localX.toInt()}, ${friendLoc.localY.toInt()}) · grid ${friendLoc.gridX}, ${friendLoc.gridY}"
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isUnavailable) cs.onErrorContainer else cs.onSurfaceVariant,
                            )
                        }
                        ThemedIconButton(
                            onClick = { host.session.clearTrackedFriendLocation() },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("map_friend_tracking_dismiss"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.world_map_friend_dismiss),
                            )
                        }
                    }
                    if (friendLoc.status == TrackedFriendLocation.Status.SEARCHING) {
                        SkeletonDetail(
                            contentDescription = stringResource(R.string.world_map_searching_regions),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (friendLoc.status == TrackedFriendLocation.Status.LOCATED) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemedButton(
                                enabled = isConnected,
                                onClick = {
                                    val friendBlock = mapBlocks[friendLoc.gridX to friendLoc.gridY]
                                    val tz = MapScreenAccessibility.resolveLandingAltitude(
                                        isSameRegion = friendLoc.gridX == r.gridX && friendLoc.gridY == r.gridY,
                                        agentZ = host.session.agentPosition.value?.z,
                                        targetWaterHeight = friendBlock?.waterHeight,
                                    )
                                    val label = "$friendRegionName (${friendLoc.localX.toInt()}, ${friendLoc.localY.toInt()}, ${tz.toInt()})"
                                    if (runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                        ) {
                                            host.session.teleportByRegionHandle(
                                                regionHandle = friendLoc.regionHandle,
                                                x = friendLoc.localX,
                                                y = friendLoc.localY,
                                                z = tz,
                                                destinationLabel = label,
                                            )
                                        }
                                    ) {
                                        scope.launch { snack.showSnackbar(context.getString(R.string.world_map_teleporting_to_friend, friendDisplayName, label)) }
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("map_friend_teleport_button"),
                            ) {
                                Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.world_map_friend_teleport, friendDisplayName),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedButton(
                                enabled = isConnected,
                                onClick = {
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                    ) {
                                        host.session.findFriendOnMap(friendLoc.friendId)
                                    }
                                },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("map_friend_refresh_button"),
                            ) {
                                Icon(
                                    Icons.Filled.Refresh,
                                    contentDescription = stringResource(R.string.world_map_friend_refresh),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Compact SLurl Destination Bar + Find + Go + Copy SLurl + Show/Scan QR
        var showSlurlQrSheet by rememberSaveable { mutableStateOf(false) }
        val launchMapQrScanner = rememberQrScannerLauncher(
            onPayloadScanned = { payload ->
                when (payload) {
                    is PairingPayload.Slurl -> {
                        val dest = payload.destination ?: SlurlParser.parseUrl(payload.rawUrl)
                        onDestinationChange(dest?.toCoordinatePath() ?: payload.rawUrl)
                        scope.launch {
                            snack.showSnackbar(
                                context.getString(R.string.world_map_scanned_slurl, dest?.toDisplayLabel() ?: payload.rawUrl),
                            )
                        }
                    }

                    else -> {
                        scope.launch {
                            snack.showSnackbar(context.getString(R.string.world_map_scan_qr_prompt))
                        }
                    }
                }
            },
            onScanError = { message ->
                scope.launch { snack.showSnackbar(message) }
            },
        )
        if (!isCompactPortrait) {
            val destinationError = if (destination.isNotBlank() && parsedDestination == null) {
                stringResource(R.string.world_map_destination_invalid)
            } else {
                null
            }
            MapDestinationBar(
                destination = destination,
                onDestinationChange = onDestinationChange,
                parsedDestination = parsedDestination,
                destinationError = destinationError,
                isConnected = isConnected,
                isSearching = isSearching,
                onCopySlurl = {
                    val slurlToCopy = destination.trim().ifBlank {
                        val pos = host.session.agentPosition.value
                        val sx = pos?.x?.toInt() ?: 128
                        val sy = pos?.y?.toInt() ?: 128
                        val sz = pos?.z?.toInt() ?: 30
                        "${r.name ?: context.getString(R.string.world_map_region_generic_fallback)}/$sx/$sy/$sz"
                    }
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipData.newPlainText("SLurl", slurlToCopy).toClipEntry(),
                        )
                        snack.showSnackbar(context.getString(R.string.world_map_copied_slurl, slurlToCopy))
                    }
                },
                onFind = { triggerRegionSearch(destination, false, null) },
                onTeleport = triggerTeleport,
                inputModifier = Modifier.worldTextInputFocus(host.worldInput),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = { showSlurlQrSheet = true },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_show_qr_button"),
            ) {
                Icon(Icons.Filled.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.qr_action_show))
            }
            ThemedButton(
                onClick = launchMapQrScanner,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_scan_qr_button"),
            ) {
                Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.qr_action_scan))
            }
        }

        if (showSlurlQrSheet) {
            val qrRegion = parsedDestination?.region ?: sel?.regionName
                ?: (r.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.world_map_region_generic_fallback))
            val qrX = parsedDestination?.x ?: resolvedX.toInt()
            val qrY = parsedDestination?.y ?: resolvedY.toInt()
            val qrGridHost = parsedDestination?.gridHost
            MapSlurlQrSheet(
                agentPositionFlow = host.session.agentPosition,
                qrRegion = qrRegion,
                qrX = qrX,
                qrY = qrY,
                parsedZ = parsedDestination?.z,
                fallbackZ = resolvedZ.toInt(),
                qrGridHost = qrGridHost,
                onCopySlurl = { slurl ->
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                        )
                        snack.showSnackbar(context.getString(R.string.world_map_copied_slurl, slurl))
                    }
                },
                onDismiss = { showSlurlQrSheet = false },
                onScanQrClick = launchMapQrScanner,
            )
        }
    }
}

private val MAP_DESTINATION_BAR_SINGLE_ROW_MIN_WIDTH = 420.dp
private const val MAP_DESTINATION_BAR_STACK_FONT_SCALE = 1.3f

@Composable
internal fun MapDestinationBar(
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    destinationError: String?,
    isConnected: Boolean,
    isSearching: Boolean,
    onCopySlurl: () -> Unit,
    onFind: () -> Unit,
    onTeleport: () -> Unit,
    modifier: Modifier = Modifier,
    inputModifier: Modifier = Modifier,
) {
    val fontScale = LocalDensity.current.fontScale
    val destinationField: @Composable (Modifier) -> Unit = { fieldModifier ->
        ThemedTextField(
            value = destination,
            onValueChange = onDestinationChange,
            modifier = fieldModifier
                .then(inputModifier)
                .linkpointFieldError(destinationError)
                .testTag("map_destination_input"),
            label = { Text(stringResource(R.string.world_map_teleport_to_region_or_slurl)) },
            placeholder = { Text(stringResource(R.string.world_map_region_128_128_30_or)) },
            isError = destinationError != null,
            supportingText = if (destination.isNotBlank()) {
                {
                    Text(
                        text = parsedDestination?.let {
                            stringResource(R.string.world_map_destination_label, it.toDisplayLabel())
                        } ?: destinationError.orEmpty(),
                    )
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(
                onGo = { if (destination.isNotBlank()) onTeleport() },
            ),
            singleLine = true,
            trailingIcon = {
                ThemedIconButton(
                    onClick = onCopySlurl,
                    modifier = Modifier.testTag("map_copy_slurl"),
                ) {
                    Icon(
                        Icons.Filled.ContentCopy,
                        contentDescription = stringResource(R.string.world_places_action_copy_slurl),
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        )
    }
    val findButton: @Composable () -> Unit = {
        ThemedButton(
            enabled = isConnected && destination.isNotBlank() && !isSearching,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("map_find_button"),
            onClick = onFind,
        ) { Text(stringResource(R.string.world_map_find)) }
    }
    val goButton: @Composable () -> Unit = {
        ThemedButton(
            enabled = isConnected && destination.isNotBlank(),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("map_teleport_button"),
            onClick = onTeleport,
        ) { Text(stringResource(R.string.world_map_go)) }
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val stackActions =
            maxWidth < MAP_DESTINATION_BAR_SINGLE_ROW_MIN_WIDTH ||
                fontScale >= MAP_DESTINATION_BAR_STACK_FONT_SCALE
        if (stackActions) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                destinationField(Modifier.fillMaxWidth())
                ThemedFlowActionRow(
                    horizontalSpacing = 6.dp,
                    verticalSpacing = 6.dp,
                ) {
                    findButton()
                    goButton()
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                destinationField(Modifier.weight(1f))
                findButton()
                goButton()
            }
        }
    }
}

@Composable
private fun MapInspectorSearchAndSelectionSection(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    selectSearchResult: (MapBlockInfo, SlurlDestination?) -> Unit,
    onDestinationChange: (String) -> Unit,
    sel: MapTapResult.OnlineRegion?,
    selIsSameRegion: Boolean,
    defaultSelectedZ: Float,
    resolvedX: Float,
    resolvedY: Float,
    resolvedZ: Float,
    showInlineSearchResults: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    with(uiState) {
        // Live Region Search Results (Find)
        if (!showInlineSearchResults) {
            // Compact portrait renders live search results in WorldMapFloatingSearchResultsOverlay.
        } else if (isSearching) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("map_search_loading"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SkeletonCardList(
                    count = 2,
                    contentDescription = stringResource(R.string.world_map_searching_regions),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.world_map_searching_regions),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        } else if (searchError != null) {
            ThemedInlineStatusText(
                text = searchError!!,
                style = MaterialTheme.typography.labelSmall,
                color = cs.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("map_search_error"),
            )
        } else if (searchResults.isNotEmpty()) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = MaterialTheme.shapes.small,
                containerColor = cs.surfaceContainer,
                borderColor = cs.outlineVariant.copy(alpha = 0.6f),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("map_search_results_list"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 196.dp)
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                ) {
                    searchResults.forEachIndexed { idx, block ->
                        val isSelected = sel != null && sel.gridX == block.x && sel.gridY == block.y
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .background(
                                    if (isSelected) cs.subtleContainerTint(ContainerTone.PRIMARY, alpha = 0.16f) else Color.Transparent,
                                )
                                .audioSelectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = { selectSearchResult(block, null) },
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .testTag("map_search_result_${block.x}_${block.y}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = block.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSelected) cs.primary else cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${localizedRegionRatingLabel(MapTiles.ratingKind(block.access))} · ${MapScreenAccessibility.formatResidentCount(block.agents).asString()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val nowMs = System.currentTimeMillis()
                                RegionHealthBadge(
                                    block = block,
                                    fetchedAtMs = nowMs,
                                    nowMs = nowMs,
                                    testTag = "map_search_result_health_${block.x}_${block.y}",
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = stringResource(R.string.world_map_selected_region_cd),
                                        tint = cs.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                        if (idx < searchResults.lastIndex) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                    }
                }
            }
        } else if (lastSearchQuery != null) {
            Text(
                text = stringResource(R.string.world_map_no_regions_found, lastSearchQuery!!),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("map_search_no_results"),
            )
        }

        // Editable X / Y / Z Coordinate Overrides + Selected Region Teleport CTA
        if (sel != null) {
            val updateDestinationFromOverrides: (String, String, String) -> Unit = { rawX, rawY, rawZ ->
                val nx = MapScreenAccessibility.parseCoordinateOverride(rawX, sel.localX, isZ = false)
                val ny = MapScreenAccessibility.parseCoordinateOverride(rawY, sel.localY, isZ = false)
                val nz = MapScreenAccessibility.parseCoordinateOverride(rawZ, defaultSelectedZ, isZ = true)
                onDestinationChange("${sel.regionName}/${nx.toInt()}/${ny.toInt()}/${nz.toInt()}")
            }
            val invalidCoordError = stringResource(R.string.world_map_invalid_coordinate_error)
            val coordXError =
                if (coordXInput.isNotBlank() &&
                    MapScreenAccessibility.parseCoordinateOverrideOrNull(coordXInput, isZ = false) == null
                ) {
                    invalidCoordError
                } else {
                    null
                }
            val coordYError =
                if (coordYInput.isNotBlank() &&
                    MapScreenAccessibility.parseCoordinateOverrideOrNull(coordYInput, isZ = false) == null
                ) {
                    invalidCoordError
                } else {
                    null
                }
            val coordZError =
                if (coordZInput.isNotBlank() &&
                    MapScreenAccessibility.parseCoordinateOverrideOrNull(coordZInput, isZ = true) == null
                ) {
                    invalidCoordError
                } else {
                    null
                }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AdaptiveCoordinateInputGroup(
                    spacing = 8.dp,
                    xField = { fieldModifier ->
                        ThemedTextField(
                            value = coordXInput,
                            onValueChange = { next ->
                                coordXInput = next
                                updateDestinationFromOverrides(next, coordYInput, coordZInput)
                            },
                            label = { Text(stringResource(R.string.world_map_coord_x)) },
                            isError = coordXError != null,
                            errorMessage = coordXError,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = fieldModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("map_coord_x_input"),
                        )
                    },
                    yField = { fieldModifier ->
                        ThemedTextField(
                            value = coordYInput,
                            onValueChange = { next ->
                                coordYInput = next
                                updateDestinationFromOverrides(coordXInput, next, coordZInput)
                            },
                            label = { Text(stringResource(R.string.world_map_coord_y)) },
                            isError = coordYError != null,
                            errorMessage = coordYError,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Next,
                            ),
                            modifier = fieldModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("map_coord_y_input"),
                        )
                    },
                    zField = { fieldModifier ->
                        ThemedTextField(
                            value = coordZInput,
                            onValueChange = { next ->
                                coordZInput = next
                                updateDestinationFromOverrides(coordXInput, coordYInput, next)
                            },
                            label = { Text(stringResource(R.string.world_map_coord_z)) },
                            isError = coordZError != null,
                            errorMessage = coordZError,
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Done,
                            ),
                            modifier = fieldModifier
                                .worldTextInputFocus(host.worldInput)
                                .testTag("map_coord_z_input"),
                        )
                    },
                )
                Text(
                    text = if (selIsSameRegion) {
                        stringResource(R.string.world_map_same_region_altitude_hint, defaultSelectedZ.toInt())
                    } else {
                        stringResource(R.string.world_map_ground_default_hint, defaultSelectedZ.toInt())
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("map_altitude_hint"),
                )
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    val tx = resolvedX
                    val ty = resolvedY
                    val tz = resolvedZ
                    val label = "${sel.regionName} (${tx.toInt()}, ${ty.toInt()}, ${tz.toInt()})"
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                        ) {
                            host.session.teleportByRegionHandle(
                                regionHandle = sel.regionHandle,
                                x = tx,
                                y = ty,
                                z = tz,
                                destinationLabel = label,
                            )
                        }
                    ) {
                        scope.launch { snack.showSnackbar(context.getString(R.string.world_map_teleporting_to, label)) }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_selected_teleport_button"),
            ) {
                Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_map_teleport_to, sel.regionName))
            }
        }
    }
}

@Composable
private fun MapInspectorTabsSection(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    r: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    inventoryState: InventoryState,
    activeBeacon: WorldBeacon?,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    clipboard: androidx.compose.ui.platform.Clipboard,
    onDestinationChange: (String) -> Unit,
    minTileSizePx: Float,
    onWorldZoomLevelChange: (Int) -> Unit,
    activeInspectorTab: String,
    onActiveInspectorTabChange: (String) -> Unit,
    landmarkUnresolvedMsg: String,
    landmarkReadOnlyMsg: String,
    displayLandmarks: List<ResolvedLandmark>,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
    activeMapItemTypes: List<Int>,
    sel: MapTapResult.OnlineRegion?,
) {
    with(uiState) {
        // Inspector Tabs: Sim Info | Landmarks
        val simInfoTabLabel = stringResource(R.string.world_map_tab_sim_info)
        val landmarksTabLabel = "${stringResource(R.string.world_map_tab_landmarks)} (${displayLandmarks.size})"
        val inspectorTabEntries = remember(simInfoTabLabel, landmarksTabLabel) {
            listOf(
                SubViewEntry(id = "sim_info", label = simInfoTabLabel),
                SubViewEntry(id = "landmarks", label = landmarksTabLabel),
            )
        }
        ThemedSegmentedSubViewBar(
            entries = inspectorTabEntries,
            selectedId = activeInspectorTab,
            onSelect = { id ->
                onActiveInspectorTabChange(id)
                if (id == "landmarks") {
                    host.session.loadPlacesFolders()
                    host.session.resolveLandmarksForMap()
                }
            },
            compact = true,
            hideOnLcars = false,
            testTagProvider = { entry -> "map_inspector_tab_${entry.id}" },
        )

        if (activeInspectorTab == "sim_info") {
            WorldMapSimInfoSection(
                selectedTarget = sel,
                region = r,
                agentPositionFlow = host.session.agentPosition,
                nearbyFlow = host.session.nearby,
                mapBlocks = mapBlocks,
                mapItems = mapItems,
                overlayLayers = overlayLayers,
                activeBeacon = activeBeacon,
                mapDestinationBeacon = mapDestinationBeacon,
                onTeleport = { simInfoSnapshot ->
                    val label = "${simInfoSnapshot.regionName} (${simInfoSnapshot.localX.toInt()}, ${simInfoSnapshot.localY.toInt()}, ${simInfoSnapshot.localZ.toInt()})"
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                        ) {
                            host.session.teleportByRegionHandle(
                                regionHandle = simInfoSnapshot.regionHandle,
                                x = simInfoSnapshot.localX,
                                y = simInfoSnapshot.localY,
                                z = simInfoSnapshot.localZ,
                                destinationLabel = label,
                            )
                        }
                    ) {
                        scope.launch { snack.showSnackbar(context.getString(R.string.world_map_teleporting_to, label)) }
                    }
                },
                onToggleBeacon = { simInfoSnapshot, isBeaconHere ->
                    if (isBeaconHere) {
                        host.setActiveBeacon(null)
                        mapDestinationBeacon = null
                        scope.launch { snack.showSnackbar(context.getString(R.string.world_map_beacon_cleared)) }
                    } else {
                        val targetPin = MapTapResult.OnlineRegion(
                            gridX = simInfoSnapshot.gridX,
                            gridY = simInfoSnapshot.gridY,
                            localX = simInfoSnapshot.localX,
                            localY = simInfoSnapshot.localY,
                            regionName = simInfoSnapshot.regionName,
                            access = simInfoSnapshot.access,
                            regionHandle = simInfoSnapshot.regionHandle,
                        )
                        mapDestinationBeacon = targetPin
                        selectedTarget = targetPin
                        syncSelectedCoords(simInfoSnapshot.localX, simInfoSnapshot.localY, simInfoSnapshot.localZ)
                        if (simInfoSnapshot.isCurrentRegion) {
                            host.setActiveBeacon(
                                WorldBeacon(
                                    label = simInfoSnapshot.regionName,
                                    position = Vec3(
                                        simInfoSnapshot.localX,
                                        simInfoSnapshot.localY,
                                        simInfoSnapshot.localZ,
                                    ),
                                ),
                            )
                        }
                        scope.launch {
                            snack.showSnackbar(context.getString(R.string.world_map_beacon_set_at, simInfoSnapshot.regionName, simInfoSnapshot.localX.toInt(), simInfoSnapshot.localY.toInt()))
                        }
                    }
                },
                onCopySlurl = { simInfoSnapshot ->
                    val slurl = WorldMapSimInfoFormatter.formatSlurl(simInfoSnapshot)
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                        )
                        snack.showSnackbar(context.getString(R.string.world_map_copied_slurl, slurl))
                    }
                },
                onRefreshInfo = { simInfoSnapshot ->
                    val _ = host.session.requestMapBlocksForViewport(
                        minX = simInfoSnapshot.gridX,
                        maxX = simInfoSnapshot.gridX,
                        minY = simInfoSnapshot.gridY,
                        maxY = simInfoSnapshot.gridY,
                        centerX = simInfoSnapshot.gridX + 0.5f,
                        centerY = simInfoSnapshot.gridY + 0.5f,
                        forceRefresh = true,
                    )
                    if (activeMapItemTypes.isNotEmpty()) {
                        val _ = host.session.requestRegionMapItems(
                            regionHandle = simInfoSnapshot.regionHandle,
                            itemTypes = activeMapItemTypes,
                            forceRefresh = true,
                        )
                    }
                },
                onSelectMapItem = { simInfoSnapshot, item ->
                    val hit = MapTapResult.OnlineRegion(
                        gridX = item.gridX,
                        gridY = item.gridY,
                        localX = item.localX,
                        localY = item.localY,
                        regionName = simInfoSnapshot.regionName,
                        access = simInfoSnapshot.access,
                        regionHandle = item.regionHandle,
                    )
                    selectedTarget = hit
                    syncSelectedCoords(hit.localX, hit.localY, simInfoSnapshot.localZ)
                    onDestinationChange("${hit.regionName}/${hit.localX.toInt()}/${hit.localY.toInt()}/${simInfoSnapshot.localZ.toInt()}")
                },
            )
        } else {
            WorldMapLandmarksPanel(
                landmarks = displayLandmarks,
                mapBlocks = mapBlocks,
                mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                onLocateLandmark = { lm: ResolvedLandmark ->
                    val gx = lm.gridX ?: return@WorldMapLandmarksPanel
                    val gy = lm.gridY ?: return@WorldMapLandmarksPanel
                    val blk = mapBlocks[gx to gy]
                    val regionName = lm.regionName?.takeIf { it.isNotBlank() }
                        ?: blk?.name?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.world_map_region_coords_fallback, gx, gy)
                    val handle = lm.regionHandle ?: MapTiles.regionHandle(gx, gy)
                    onWorldZoomLevelChange(1)
                    viewport = viewport.copy(
                        centerGridX = (gx + lm.localX / 256f).coerceIn(0f, 65535f),
                        centerGridY = (gy + lm.localY / 256f).coerceIn(0f, 65535f),
                        tileSizePx = maxOf(viewport.tileSizePx, minTileSizePx),
                    )
                    selectedTarget = MapTapResult.OnlineRegion(
                        gridX = gx,
                        gridY = gy,
                        localX = lm.localX,
                        localY = lm.localY,
                        regionName = regionName,
                        access = blk?.access,
                        regionHandle = handle,
                    )
                    syncSelectedCoords(lm.localX, lm.localY, lm.localZ)
                    onDestinationChange("$regionName/${lm.localX.toInt()}/${lm.localY.toInt()}/${lm.localZ.toInt()}")
                    val _ = host.session.requestMapBlocksForViewport(gx, gx, gy, gy, gx + 0.5f, gy + 0.5f)
                    if (activeMapItemTypes.isNotEmpty()) {
                        val _ = host.session.requestRegionMapItems(
                            regionHandle = handle,
                            itemTypes = activeMapItemTypes,
                        )
                    }
                    onActiveInspectorTabChange("sim_info")
                },
                onTeleportLandmark = { lm: ResolvedLandmark ->
                    when {
                        lm.assetId != null -> {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                ) {
                                    host.session.teleportToLandmark(lm.assetId!!, lm.name)
                                }
                            ) {
                                scope.launch { snack.showSnackbar(context.getString(R.string.world_map_teleporting_to, lm.name)) }
                            }
                        }

                        lm.regionHandle != null -> {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                ) {
                                    host.session.teleportByRegionHandle(
                                        regionHandle = lm.regionHandle!!,
                                        x = lm.localX,
                                        y = lm.localY,
                                        z = lm.localZ,
                                        destinationLabel = lm.name,
                                    )
                                }
                            ) {
                                scope.launch { snack.showSnackbar(context.getString(R.string.world_map_teleporting_to, lm.name)) }
                            }
                        }
                    }
                },
                onRefreshLandmarks = {
                    host.session.loadPlacesFolders()
                    host.session.resolveLandmarksForMap(forceRefresh = true)
                },
                canMutateLandmark = { lm: ResolvedLandmark ->
                    val item = inventoryState.findItem(lm.itemId)
                    isConnected && !isMutatingLandmark && item != null &&
                        PlacesUiLogic.canMutateLandmark(item, inventoryState)
                },
                onShareSlurl = { lm: ResolvedLandmark ->
                    val invItem = inventoryState.findItem(lm.itemId)
                    val blockRegion = if (lm.gridX != null && lm.gridY != null) {
                        mapBlocks[lm.gridX to lm.gridY]?.name?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    val enriched = if (lm.regionName.isNullOrBlank() && blockRegion != null) {
                        lm.copy(regionName = blockRegion)
                    } else {
                        lm
                    }
                    val immediate = PlacesUiLogic.formatLandmarkSlurl(enriched, fallbackItem = null)
                    if (immediate != null) {
                        landmarkQrToShare = immediate
                    } else {
                        scope.launch {
                            val assetData = lm.assetId?.let { id ->
                                try {
                                    host.session.fetchLandmarkAsset(id)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                            }
                            val assetRegion = assetData?.let { data ->
                                val fromBlock = if (data.gridX != null && data.gridY != null) {
                                    mapBlocks[data.gridX to data.gridY]?.name?.takeIf { it.isNotBlank() }
                                } else {
                                    null
                                }
                                fromBlock
                                    ?: r.takeIf { it.handle == data.regionHandle }?.name?.takeIf { it.isNotBlank() }
                                    ?: LandmarkAssetParser.parseLocationHint(lm.name, lm.description)?.regionName
                            }
                            val resolvedPair = if (assetData != null && assetRegion != null) {
                                val sx = assetData.localX.toInt()
                                val sy = assetData.localY.toInt()
                                val sz = assetData.localZ.toInt()
                                PairingPayloadCodec.encodeSlurl(assetRegion, sx, sy, sz)?.let { slurl ->
                                    "$assetRegion ($sx, $sy, $sz)" to slurl
                                }
                            } else {
                                PlacesUiLogic.formatLandmarkSlurl(enriched, fallbackItem = invItem)
                            }
                            if (resolvedPair != null) {
                                landmarkQrToShare = resolvedPair
                            } else {
                                snack.showSnackbar(landmarkUnresolvedMsg)
                            }
                        }
                    }
                },
                onEditLandmark = { lm: ResolvedLandmark ->
                    val item = inventoryState.findItem(lm.itemId)
                    if (item == null || !PlacesUiLogic.canMutateLandmark(item, inventoryState)) {
                        scope.launch { snack.showSnackbar(landmarkReadOnlyMsg) }
                    } else {
                        landmarkToEdit = item to PlacesUiLogic.resolveEditableLandmarkTarget(item, inventoryState)
                    }
                },
                onDeleteLandmark = { lm: ResolvedLandmark ->
                    val item = inventoryState.findItem(lm.itemId)
                    if (item == null || !PlacesUiLogic.canMutateLandmark(item, inventoryState)) {
                        scope.launch { snack.showSnackbar(landmarkReadOnlyMsg) }
                    } else {
                        landmarkToDelete = item to PlacesUiLogic.resolveEditableLandmarkTarget(item, inventoryState)
                    }
                },
            )
        }
    }
}

@Composable
private fun MapInspectorQuickActionsSection(
    host: ViewerHost,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    r: RegionInfo,
    teleportHistory: TeleportHistoryState,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    onBookmarkNameInputChange: (String) -> Unit,
    onBookmarkPinToFavoritesChange: (Boolean) -> Unit,
    showBookmarkButton: Boolean = true,
    showSnackbarHost: Boolean = true,
) {
    val context = LocalContext.current
    with(uiState) {
        // Teleport History (Back / Fwd) + Teleport Home
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedButton(
                enabled = isConnected && teleportHistory.canGoBack,
                onClick = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        host.session.teleportBack()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_teleport_back_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.world_map_back))
            }
            ThemedButton(
                enabled = isConnected && teleportHistory.canGoForward,
                onClick = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        host.session.teleportForward()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_teleport_forward_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.world_map_fwd))
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        host.session.teleportHome()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_teleport_home_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_map_teleport_home))
            }
        }

        // World Anchor Actions: Set Home & Bookmark (Create Landmark)
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    var ok = false
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                        ) {
                            ok = host.session.setHomeHere()
                        }
                    ) {
                        scope.launch {
                            snack.showSnackbar(
                                if (ok) {
                                    context.getString(R.string.world_map_home_set_success)
                                } else {
                                    context.getString(R.string.world_map_home_set_failed)
                                },
                            )
                        }
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_set_home_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(Icons.Filled.PushPin, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_map_set_home))
            }
            if (showBookmarkButton) {
                ThemedButton(
                    enabled = isConnected,
                    onClick = {
                        val pos = host.session.agentPosition.value
                        val px = (pos?.x ?: 128f).toInt()
                        val py = (pos?.y ?: 128f).toInt()
                        val pz = (pos?.z ?: 30f).toInt()
                        val simName = r.name?.takeIf { it.isNotBlank() }
                            ?: context.getString(R.string.world_map_region_generic_fallback)
                        val parcelName = host.session.parcel.value?.name?.takeIf { it.isNotBlank() }
                        onBookmarkNameInputChange(
                            if (parcelName != null) {
                                "$parcelName, $simName ($px, $py, $pz)"
                            } else {
                                "$simName ($px, $py, $pz)"
                            },
                        )
                        onBookmarkPinToFavoritesChange(true)
                        showBookmarkDialog = true
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_create_landmark_button"),
                    variant = ThemedButtonVariant.TONAL,
                ) {
                    Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_map_bookmark))
                }
            }
        }

        if (showSnackbarHost) {
            LinkpointSnackbarHost(snack)
        }
    }
}

@Composable
private fun MapBookmarkDialog(
    host: ViewerHost,
    isConnected: Boolean,
    disconnectedMsg: String,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    bookmarkNameInput: String,
    onBookmarkNameInputChange: (String) -> Unit,
    bookmarkPinToFavorites: Boolean,
    onBookmarkPinToFavoritesChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    ThemedDialog(
        title = stringResource(R.string.world_map_bookmark_dialog_title),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("map_bookmark_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    val pinned = bookmarkPinToFavorites
                    var id: java.util.UUID? = null
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                        ) {
                            id = host.session.createLandmarkHere(
                                customName = bookmarkNameInput,
                                addToFavorites = pinned,
                            )
                        }
                    ) {
                        onDismiss()
                        scope.launch {
                            snack.showSnackbar(
                                when {
                                    id == null -> context.getString(R.string.world_map_landmark_create_failed)
                                    pinned -> context.getString(R.string.world_map_landmark_saved_pinned)
                                    else -> context.getString(R.string.world_map_landmark_created_inventory)
                                },
                            )
                        }
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_bookmark_save_button"),
            ) {
                Text(stringResource(R.string.world_map_bookmark_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        ThemedTextField(
            value = bookmarkNameInput,
            onValueChange = { onBookmarkNameInputChange(it) },
            label = { Text(stringResource(R.string.world_map_bookmark_name_label)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("map_bookmark_name_input"),
        )
        ThemedSwitchRow(
            title = stringResource(R.string.world_map_bookmark_pin_to_favorites),
            checked = bookmarkPinToFavorites,
            onCheckedChange = { onBookmarkPinToFavoritesChange(it) },
            modifier = Modifier.testTag("map_bookmark_pin_switch"),
        )
    }
}

@Composable
private fun MapScreenDialogs(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    clipboard: androidx.compose.ui.platform.Clipboard,
    jumpGridXInput: String,
    onJumpGridXInputChange: (String) -> Unit,
    jumpGridYInput: String,
    onJumpGridYInputChange: (String) -> Unit,
    landmarkUpdatedMsg: String,
    landmarkUpdateFailedMsg: String,
    landmarkDeletedMsg: String,
    landmarkDeleteFailedMsg: String,
) {
    with(uiState) {
        landmarkToEdit?.let { (displayItem, targetItem) ->
            EditLandmarkDialog(
                initialName = targetItem.name,
                initialDescription = targetItem.description,
                enabled = isConnected && !isMutatingLandmark,
                nameInputModifier = Modifier.worldTextInputFocus(host.worldInput),
                descriptionInputModifier = Modifier.worldTextInputFocus(host.worldInput),
                onDismiss = { landmarkToEdit = null },
                onSave = { newName, newDescription ->
                    val cleanName = PlacesUiLogic.sanitizeLandmarkName(newName)
                    val cleanDesc = PlacesUiLogic.sanitizeLandmarkDescription(newDescription)
                    if (cleanName.isEmpty()) return@EditLandmarkDialog
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        isMutatingLandmark = true
                        landmarkToEdit = null
                        scope.launch {
                            try {
                                if (cleanDesc == targetItem.description) {
                                    host.session.renameInventoryItemAsync(targetItem.id, cleanName)
                                } else {
                                    val _ = host.session.updateInventoryItemPropertiesAsync(
                                        itemId = targetItem.id,
                                        update = InventoryItemPropertiesUpdate(
                                            name = cleanName,
                                            description = cleanDesc,
                                        ),
                                    )
                                }
                                if (displayItem.id != targetItem.id && cleanName != displayItem.name) {
                                    try {
                                        host.session.renameInventoryItemAsync(displayItem.id, cleanName)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        // Link rename is best-effort after target update succeeds.
                                    }
                                }
                                snack.showSnackbar(landmarkUpdatedMsg)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                snack.showSnackbar(
                                    e.toUserFacingError(
                                        context = context,
                                        fallbackMessage = landmarkUpdateFailedMsg,
                                    ),
                                )
                            } finally {
                                isMutatingLandmark = false
                            }
                        }
                    }
                },
            )
        }

        landmarkToDelete?.let { (displayItem, targetItem) ->
            ConfirmDestructiveDialog(
                title = stringResource(R.string.world_places_delete_landmark_title),
                message = stringResource(R.string.world_places_delete_landmark_message, targetItem.name),
                confirmLabel = stringResource(R.string.world_places_action_delete),
                confirmTestTag = "map_delete_landmark_confirm",
                dismissTestTag = "map_delete_landmark_dismiss",
                onDismiss = { landmarkToDelete = null },
                onConfirm = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        isMutatingLandmark = true
                        landmarkToDelete = null
                        scope.launch {
                            try {
                                host.session.trashInventoryItemAsync(targetItem.id)
                                if (displayItem.id != targetItem.id) {
                                    try {
                                        host.session.unpinLandmarkFromFavorites(displayItem.id)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        // Best-effort cleanup of the Favorites link after trashing target.
                                    }
                                }
                                snack.showSnackbar(landmarkDeletedMsg)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                snack.showSnackbar(
                                    e.toUserFacingError(
                                        context = context,
                                        fallbackMessage = landmarkDeleteFailedMsg,
                                    ),
                                )
                            } finally {
                                isMutatingLandmark = false
                            }
                        }
                    }
                },
            )
        }

        landmarkQrToShare?.let { (displayLabel, slurl) ->
            QrPairingSheet(
                title = stringResource(R.string.qr_sheet_title_slurl),
                qrPayload = slurl,
                summaryRows = listOf(
                    QrSummaryRow(stringResource(R.string.qr_summary_destination), displayLabel),
                    QrSummaryRow(stringResource(R.string.qr_summary_slurl), slurl),
                ),
                isSensitive = false,
                copyActionLabel = stringResource(R.string.qr_copy_slurl),
                onCopyClick = {
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                        )
                        snack.showSnackbar(context.getString(R.string.world_map_copied_slurl, slurl))
                    }
                },
                onDismiss = { landmarkQrToShare = null },
            )
        }

        if (showJumpGridDialog) {
            ThemedDialog(
                title = stringResource(R.string.world_map_jump_dialog_title),
                onDismissRequest = { showJumpGridDialog = false },
                modifier = Modifier.testTag("map_jump_grid_dialog"),
                confirmButton = {
                    ThemedButton(
                        onClick = {
                            val gx = jumpGridXInput.toIntOrNull()?.coerceIn(0, 65535)
                            val gy = jumpGridYInput.toIntOrNull()?.coerceIn(0, 65535)
                            if (gx != null && gy != null) {
                                viewport = viewport.copy(
                                    centerGridX = gx + 0.5f,
                                    centerGridY = gy + 0.5f,
                                )
                                selectedTarget = null
                                showJumpGridDialog = false
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("map_jump_grid_confirm_button"),
                    ) {
                        Text(stringResource(R.string.world_map_jump_go))
                    }
                },
                dismissButton = {
                    ThemedButton(
                        onClick = { showJumpGridDialog = false },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ThemedTextField(
                        value = jumpGridXInput,
                        onValueChange = { onJumpGridXInputChange(it.filter { ch -> ch.isDigit() }) },
                        label = { Text(stringResource(R.string.world_map_jump_grid_x)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("map_jump_grid_x_input"),
                    )
                    ThemedTextField(
                        value = jumpGridYInput,
                        onValueChange = { onJumpGridYInputChange(it.filter { ch -> ch.isDigit() }) },
                        label = { Text(stringResource(R.string.world_map_jump_grid_y)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("map_jump_grid_y_input"),
                    )
                }
            }
        }
    }
}

@Immutable
internal data class WorldMapTileSpec(
    val gx: Int,
    val gy: Int,
    val topLeftX: Int,
    val topLeftY: Int,
    val isCurrent: Boolean,
    val block: MapBlockInfo?,
    val isOnline: Boolean,
    val tileUrl: String?,
    val tileRegionName: String?,
    val resolvedAccess: Int?,
)

@Composable
internal fun WorldMapTileLayer(
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    region: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapServerUrl: String?,
    localTerrainTile: ImageBitmap?,
    onSelectTile: (MapTapResult) -> Unit,
    mapTileLoader: MapTileLoader? = null,
    worldZoomLevel: Int = 1,
    tileSpan: Int = 1,
    displayTileSizePx: Float = viewport.tileSizePx,
    maxHalfSpan: Int = WorldMapViewport.MAX_RENDER_HALF_SPAN,
    onComposed: (() -> Unit)? = null,
    tileSlot: (@Composable (WorldMapTileSpec) -> Unit)? = null,
) {
    onComposed?.invoke()
    val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
    val ch = canvasSize.height.toFloat().coerceAtLeast(1f)
    val safeTileSpan = tileSpan.coerceAtLeast(1)
    val safeMaxHalfSpan = maxHalfSpan.coerceAtLeast(1)
    val renderBounds = remember(viewport, cw, ch, safeTileSpan, safeMaxHalfSpan) {
        val visible = viewport.visibleGridBounds(widthPx = cw, heightPx = ch, paddingTiles = safeTileSpan)
        viewport.renderGridBounds(visible, maxHalfSpan = safeMaxHalfSpan * safeTileSpan)
    }
    val alignedStartX = (renderBounds.minX / safeTileSpan) * safeTileSpan
    val alignedEndX = (renderBounds.maxX / safeTileSpan) * safeTileSpan
    val alignedStartY = (renderBounds.minY / safeTileSpan) * safeTileSpan
    val alignedEndY = (renderBounds.maxY / safeTileSpan) * safeTileSpan

    if (tileSlot != null) {
        var gy = alignedStartY
        while (gy <= alignedEndY) {
            var gx = alignedStartX
            while (gx <= alignedEndX) {
                key(gx, gy) {
                    val topLeft = viewport.gridToScreen(gx.toFloat(), (gy + safeTileSpan).toFloat(), cw, ch)
                    val isCurrent = region.gridX in gx until (gx + safeTileSpan) &&
                        region.gridY in gy until (gy + safeTileSpan)
                    val block = if (safeTileSpan == 1) {
                        mapBlocks[gx to gy]
                    } else {
                        mapBlocks.values.firstOrNull {
                            it.x in gx until (gx + safeTileSpan) &&
                                it.y in gy until (gy + safeTileSpan) &&
                                MapTiles.isBlockOnline(it)
                        }
                    }
                    val isOnline = isCurrent || MapTiles.isBlockOnline(block)
                    val tileUrl = if (isOnline || worldZoomLevel > 1) {
                        MapTiles.tileUrl(gx, gy, mapServerUrl, zoomLevel = worldZoomLevel)
                    } else {
                        null
                    }
                    val tileRegionName = block?.name?.takeIf { it.isNotBlank() }
                        ?: if (isCurrent) region.name?.takeIf { it.isNotBlank() } else null
                    val resolvedAccess = block?.access ?: if (isCurrent) region.access else null
                    tileSlot(
                        WorldMapTileSpec(
                            gx = gx,
                            gy = gy,
                            topLeftX = topLeft.x.roundToInt(),
                            topLeftY = topLeft.y.roundToInt(),
                            isCurrent = isCurrent,
                            block = block,
                            isOnline = isOnline,
                            tileUrl = tileUrl,
                            tileRegionName = tileRegionName,
                            resolvedAccess = resolvedAccess,
                        ),
                    )
                }
                gx += safeTileSpan
            }
            gy += safeTileSpan
        }
        return
    }

    val density = LocalDensity.current
    val minTileSizePx = WorldMapViewport.minTileSizePxForDensity(density.density)
    val tileDp = with(density) { displayTileSizePx.coerceAtLeast(minTileSizePx).toDp() }
    val mapGridDescription =
        MapScreenAccessibility.localizedMapGridDescription(region.name, region.gridX, region.gridY)

    // mapGridSummarySemantics keeps TalkBack concise instead of clearing descendant tile semantics
    Box(
        modifier = Modifier
            .fillMaxSize()
            .mapGridSummarySemantics(mapGridDescription),
    ) {
        var gy = alignedStartY
        while (gy <= alignedEndY) {
            var gx = alignedStartX
            while (gx <= alignedEndX) {
                key(gx, gy) {
                    val topLeft = viewport.gridToScreen(gx.toFloat(), (gy + safeTileSpan).toFloat(), cw, ch)
                    val isCurrent = region.gridX in gx until (gx + safeTileSpan) &&
                        region.gridY in gy until (gy + safeTileSpan)
                    val block = if (safeTileSpan == 1) {
                        mapBlocks[gx to gy]
                    } else {
                        mapBlocks.values.firstOrNull {
                            it.x in gx until (gx + safeTileSpan) &&
                                it.y in gy until (gy + safeTileSpan) &&
                                MapTiles.isBlockOnline(it)
                        }
                    }
                    val isOnline = isCurrent || MapTiles.isBlockOnline(block)
                    val tileUrl = if (isOnline || worldZoomLevel > 1) {
                        MapTiles.tileUrl(gx, gy, mapServerUrl, zoomLevel = worldZoomLevel)
                    } else {
                        null
                    }
                    val tileRegionName = block?.name?.takeIf { it.isNotBlank() }
                        ?: if (isCurrent) region.name?.takeIf { it.isNotBlank() } else null
                    val resolvedAccess = block?.access ?: if (isCurrent) region.access else null
                    WorldMapTile(
                        spec = WorldMapTileSpec(
                            gx = gx,
                            gy = gy,
                            topLeftX = topLeft.x.roundToInt(),
                            topLeftY = topLeft.y.roundToInt(),
                            isCurrent = isCurrent,
                            block = block,
                            isOnline = isOnline,
                            tileUrl = tileUrl,
                            tileRegionName = tileRegionName,
                            resolvedAccess = resolvedAccess,
                        ),
                        tileDp = tileDp,
                        tileSizePx = displayTileSizePx,
                        regionHandle = region.handle,
                        regionGridX = region.gridX,
                        regionGridY = region.gridY,
                        worldZoomLevel = worldZoomLevel,
                        tileSpan = safeTileSpan,
                        localTerrainTile = if (isCurrent) localTerrainTile else null,
                        mapTileLoader = mapTileLoader,
                        onSelectTile = onSelectTile,
                    )
                }
                gx += safeTileSpan
            }
            gy += safeTileSpan
        }
    }
}

@Composable
internal fun WorldMapTile(
    spec: WorldMapTileSpec,
    tileDp: Dp,
    tileSizePx: Float,
    regionHandle: Long,
    regionGridX: Int,
    regionGridY: Int,
    worldZoomLevel: Int,
    tileSpan: Int,
    localTerrainTile: ImageBitmap?,
    onSelectTile: (MapTapResult) -> Unit,
    mapTileLoader: MapTileLoader? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val mapPalette = remember(lp) { lp.mapCartographicPalette() }
    val gx = spec.gx
    val gy = spec.gy
    val isCurrent = spec.isCurrent
    val block = spec.block
    val isOnline = spec.isOnline
    val tileUrl = spec.tileUrl
    val tileRegionName = spec.tileRegionName
    val resolvedAccess = spec.resolvedAccess
    val tileDescription = MapScreenAccessibility.localizedTileContentDescription(
        regionName = tileRegionName,
        gridX = gx,
        gridY = gy,
        isCurrent = isCurrent,
        isOnline = isOnline,
    )
    val targetGx = block?.x ?: if (isCurrent) regionGridX else gx
    val targetGy = block?.y ?: if (isCurrent) regionGridY else gy
    val fallbackTileRegionName = stringResource(R.string.world_map_region_coords_fallback, targetGx, targetGy)
    val selectTileCoords: (Float, Float) -> Unit = { localX, localY ->
        if (isOnline) {
            val resolvedName = tileRegionName ?: fallbackTileRegionName
            onSelectTile(
                MapTapResult.OnlineRegion(
                    gridX = targetGx,
                    gridY = targetGy,
                    localX = localX,
                    localY = localY,
                    regionName = resolvedName,
                    access = resolvedAccess,
                    regionHandle = MapScreenAccessibility.regionHandleForGrid(targetGx, targetGy),
                ),
            )
        } else {
            onSelectTile(MapTapResult.OfflineWater(gx, gy))
        }
    }

    Box(
        modifier = Modifier
            .offset { IntOffset(spec.topLeftX, spec.topLeftY) }
            .size(tileDp)
            .border(
                width = if (isCurrent) 2.dp else 0.5.dp,
                color = if (isCurrent) cs.primary else cs.outlineVariant.copy(alpha = 0.3f),
            )
            .pointerInput(gx, gy, isOnline, block, regionHandle, tileSpan) {
                detectTapGestures { offset ->
                    val (localX, localY) = MapScreenAccessibility.tileTapToLocalCoords(
                        tapX = offset.x,
                        tapY = offset.y,
                        tileWidth = size.width.toFloat(),
                        tileHeight = size.height.toFloat(),
                    )
                    selectTileCoords(localX, localY)
                }
            }
            .semantics { contentDescription = tileDescription }
            .themedEnabledState(isOnline)
            .audioClickable(
                enabled = isOnline,
                role = Role.Button,
                onClickLabel = stringResource(R.string.world_map_select_region_center_teleport_action),
            ) {
                selectTileCoords(128f, 128f)
            }
            .testTag("map_tile_${gx}_$gy"),
    ) {
        if (isOnline || (worldZoomLevel > 1 && tileUrl != null)) {
            when {
                tileUrl != null && mapTileLoader != null -> {
                    MapTileImage(
                        tileUrl = tileUrl,
                        mapTileLoader = mapTileLoader,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        fallback = {
                            if (isCurrent && localTerrainTile != null) {
                                Image(
                                    bitmap = localTerrainTile,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(cs.surfaceContainerHigh),
                                )
                            }
                        },
                    )
                }

                isCurrent && localTerrainTile != null -> {
                    Image(
                        bitmap = localTerrainTile,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(cs.surfaceContainerHigh),
                    )
                }
            }
            if (tileSizePx >= 64f && isOnline && !tileRegionName.isNullOrBlank()) {
                Text(
                    text = tileRegionName,
                    style = MaterialTheme.typography.labelSmall,
                    color = mapPalette.overlayInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .background(
                            mapPalette.overlayScrim.copy(alpha = MAP_LABEL_SCRIM_ALPHA),
                            MaterialTheme.shapes.extraSmall,
                        )
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        } else if (tileSizePx >= 96f && (gx + gy) % 2 == 0) {
            Text(
                text = stringResource(R.string.world_map_offline_water),
                style = MaterialTheme.typography.labelSmall,
                color = mapPalette.waterChromeAccent,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(mapPalette.water)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
internal fun WorldMapLiveOverlay(
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    region: RegionInfo,
    trackedFriend: TrackedFriendLocation?,
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>> = emptyMap(),
    displayTileSizePx: Float = viewport.tileSizePx,
    overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    photoMemoryPins: List<WorldMapPhotoMemoryPin> = emptyList(),
    onSelectPhotoMemoryPin: (WorldMapPhotoMemoryPin) -> Unit = {},
    onComposed: (() -> Unit)? = null,
    overlayContent: @Composable (
        agentPosState: State<Vec3?>,
        nearbyState: State<List<NearbyAvatar>>,
    ) -> Unit = { agentPosState, nearbyState ->
        WorldMapLiveOverlayContent(
            viewport = viewport,
            canvasSize = canvasSize,
            region = region,
            trackedFriend = trackedFriend,
            agentPosState = agentPosState,
            nearbyState = nearbyState,
            mapItems = mapItems,
            displayTileSizePx = displayTileSizePx,
            overlayLayers = overlayLayers,
            photoMemoryPins = photoMemoryPins,
            onSelectPhotoMemoryPin = onSelectPhotoMemoryPin,
        )
    },
) {
    onComposed?.invoke()
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    overlayContent(agentPosState, nearbyState)
}

@Composable
private fun WorldMapLiveOverlayContent(
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    region: RegionInfo,
    trackedFriend: TrackedFriendLocation?,
    agentPosState: State<Vec3?>,
    nearbyState: State<List<NearbyAvatar>>,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    displayTileSizePx: Float,
    overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    photoMemoryPins: List<WorldMapPhotoMemoryPin> = emptyList(),
    onSelectPhotoMemoryPin: (WorldMapPhotoMemoryPin) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val mapPalette = remember(lp) { lp.mapCartographicPalette() }
    val pinPalette = rememberWorldMapPinPalette()
    val reticleHalo = pinPalette.halo
    val reticleInk = cs.primary
    val friendBeaconInk = cs.tertiary

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .testTag("map_center_reticle"),
    ) {
        val cw = size.width
        val ch = size.height

        // Nearby avatars rendered as green circles on the current region
        if (overlayLayers.showPeople) {
            for (a in nearbyState.value) {
                val ax = region.gridX + (a.x / 256f).coerceIn(0f, 1f)
                val ay = region.gridY + (a.y / 256f).coerceIn(0f, 1f)
                val pt = viewport.gridToScreen(ax, ay, cw, ch)
                drawWorldMapPin(
                    center = pt,
                    shape = WorldMapPinShape.CIRCLE,
                    fillColor = pinPalette.people,
                    haloColor = reticleHalo,
                    radius = 3.8f,
                )
            }
        }

        // Remote region agent dots, infohubs/telehubs, land-for-sale, and rated event markers from MapItemReply
        for ((_, itemsByType) in mapItems) {
            if (overlayLayers.showPeople) {
                val remoteAgents = itemsByType[MapItemType.AGENT_LOCATIONS].orEmpty()
                for (item in remoteAgents) {
                    if (item.gridX == region.gridX && item.gridY == region.gridY) continue
                    val pt = viewport.gridToScreen(
                        item.gridX + (item.localX / 256f).coerceIn(0f, 1f),
                        item.gridY + (item.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.CIRCLE,
                        fillColor = pinPalette.people,
                        haloColor = reticleHalo,
                        radius = 3.4f,
                    )
                }
            }
            if (overlayLayers.showInfohubs) {
                for (hubType in listOf(MapItemType.TELEHUB, MapItemType.INFOHUB)) {
                    for (hub in itemsByType[hubType].orEmpty()) {
                        val pt = viewport.gridToScreen(
                            hub.gridX + (hub.localX / 256f).coerceIn(0f, 1f),
                            hub.gridY + (hub.localY / 256f).coerceIn(0f, 1f),
                            cw,
                            ch,
                        )
                        drawWorldMapPin(
                            center = pt,
                            shape = WorldMapPinShape.DIAMOND,
                            fillColor = pinPalette.infohub,
                            haloColor = reticleHalo,
                            radius = 5.2f,
                        )
                    }
                }
            }
            if (overlayLayers.showLandForSale) {
                for (landType in listOf(
                    MapItemType.LAND_FOR_SALE,
                    MapItemType.LAND_FOR_SALE_OLD,
                    MapItemType.ADULT_LAND_FOR_SALE,
                )) {
                    for (land in itemsByType[landType].orEmpty()) {
                        val pt = viewport.gridToScreen(
                            land.gridX + (land.localX / 256f).coerceIn(0f, 1f),
                            land.gridY + (land.localY / 256f).coerceIn(0f, 1f),
                            cw,
                            ch,
                        )
                        drawWorldMapPin(
                            center = pt,
                            shape = WorldMapPinShape.SQUARE,
                            fillColor = pinPalette.landForSale,
                            haloColor = reticleHalo,
                            radius = 4.5f,
                        )
                    }
                }
            }
            if (overlayLayers.showGeneralEvents) {
                for (ev in itemsByType[MapItemType.PG_EVENT].orEmpty()) {
                    val pt = viewport.gridToScreen(
                        ev.gridX + (ev.localX / 256f).coerceIn(0f, 1f),
                        ev.gridY + (ev.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.TRIANGLE,
                        fillColor = pinPalette.generalEvent,
                        haloColor = reticleHalo,
                        radius = 5.4f,
                    )
                }
            }
            if (overlayLayers.showModerateEvents) {
                for (ev in itemsByType[MapItemType.MATURE_EVENT].orEmpty()) {
                    val pt = viewport.gridToScreen(
                        ev.gridX + (ev.localX / 256f).coerceIn(0f, 1f),
                        ev.gridY + (ev.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.TRIANGLE,
                        fillColor = pinPalette.moderateEvent,
                        haloColor = reticleHalo,
                        radius = 5.4f,
                    )
                }
            }
            if (overlayLayers.showAdultEvents) {
                for (ev in itemsByType[MapItemType.ADULT_EVENT].orEmpty()) {
                    val pt = viewport.gridToScreen(
                        ev.gridX + (ev.localX / 256f).coerceIn(0f, 1f),
                        ev.gridY + (ev.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.TRIANGLE,
                        fillColor = pinPalette.adultEvent,
                        haloColor = reticleHalo,
                        radius = 5.4f,
                    )
                }
            }
        }

        // Geo-tagged Photo Memories pins grouped per region
        if (overlayLayers.showPhotoMemories && photoMemoryPins.isNotEmpty()) {
            for (pin in photoMemoryPins) {
                val pt = viewport.gridToScreen(
                    pin.gridX + (pin.representativeX / 256f).coerceIn(0f, 1f),
                    pin.gridY + (pin.representativeY / 256f).coerceIn(0f, 1f),
                    cw,
                    ch,
                )
                drawWorldMapPin(
                    center = pt,
                    shape = WorldMapPinShape.STAR,
                    fillColor = pinPalette.photoMemory,
                    haloColor = reticleHalo,
                    radius = 6.2f,
                )
            }
        }

        // Tracked friend live beacon ring
        val locatedFriend = trackedFriend?.takeIf { it.status == TrackedFriendLocation.Status.LOCATED }
        if (locatedFriend != null) {
            val fx = locatedFriend.gridX + (locatedFriend.localX / 256f).coerceIn(0f, 1f)
            val fy = locatedFriend.gridY + (locatedFriend.localY / 256f).coerceIn(0f, 1f)
            val fPt = viewport.gridToScreen(fx, fy, cw, ch)
            val beaconRadius = (displayTileSizePx * 0.16f).coerceIn(10f, 20f)
            drawCircle(friendBeaconInk.copy(alpha = 0.22f), radius = beaconRadius * 1.45f, center = fPt)
            drawCircle(reticleHalo, radius = beaconRadius, center = fPt, style = Stroke(width = 4.5f))
            drawCircle(friendBeaconInk, radius = beaconRadius, center = fPt, style = Stroke(width = 2.5f))
            drawCircle(friendBeaconInk, radius = 4f, center = fPt)
        }

        // Current avatar reticle
        val selfPos = agentPosState.value
        val selfGridX = region.gridX + (selfPos?.x?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
        val selfGridY = region.gridY + (selfPos?.y?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
        val selfPt = viewport.gridToScreen(selfGridX, selfGridY, cw, ch)
        val ringRadius = (displayTileSizePx * 0.14f).coerceIn(8f, 18f)
        val tickOuter = ringRadius * 1.5f
        val tickInner = ringRadius * 0.65f

        drawCircle(reticleHalo, radius = ringRadius, center = selfPt, style = Stroke(width = 4f))
        drawCircle(reticleInk, radius = ringRadius, center = selfPt, style = Stroke(width = 2f))
        drawCircle(reticleInk, radius = 3f, center = selfPt)

        val ticks = listOf(
            Offset(selfPt.x - tickOuter, selfPt.y) to Offset(selfPt.x - tickInner, selfPt.y),
            Offset(selfPt.x + tickInner, selfPt.y) to Offset(selfPt.x + tickOuter, selfPt.y),
            Offset(selfPt.x, selfPt.y - tickOuter) to Offset(selfPt.x, selfPt.y - tickInner),
            Offset(selfPt.x, selfPt.y + tickInner) to Offset(selfPt.x, selfPt.y + tickOuter),
        )
        for ((start, end) in ticks) {
            drawLine(reticleHalo, start, end, strokeWidth = 3.5f, cap = StrokeCap.Round)
            drawLine(reticleInk, start, end, strokeWidth = 1.75f, cap = StrokeCap.Round)
        }
    }

    if (overlayLayers.showPhotoMemories && photoMemoryPins.isNotEmpty()) {
        WorldMapPhotoMemoryPinTargets(
            pins = photoMemoryPins,
            viewport = viewport,
            canvasSize = canvasSize,
            onSelectPin = onSelectPhotoMemoryPin,
        )
    }

    // "YOU" badge anchored below current avatar reticle; reads agentPosState in layout phase only
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        modifier = Modifier
            .offset {
                val badgeSelfPos = agentPosState.value
                val selfGridX = region.gridX + (badgeSelfPos?.x?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
                val selfGridY = region.gridY + (badgeSelfPos?.y?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
                val selfScreen = viewport.gridToScreen(
                    selfGridX,
                    selfGridY,
                    canvasSize.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat().coerceAtLeast(1f),
                )
                IntOffset((selfScreen.x - 18f).roundToInt(), (selfScreen.y + 18f).roundToInt())
            }
            .testTag("map_center_badge"),
        shape = MaterialTheme.shapes.extraSmall,
        containerColor = mapPalette.badgeBackground,
        contentColor = mapPalette.badgeForeground,
        borderColor = mapPalette.badgeForeground,
    ) {
        Text(
            text = stringResource(R.string.world_map_center_badge_you),
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun MapInspectorSubtitle(
    selectedTarget: MapTapResult.OnlineRegion?,
    region: RegionInfo,
    agentPositionFlow: StateFlow<Vec3?>,
    modifier: Modifier = Modifier,
    resolvedX: Float? = null,
    resolvedY: Float? = null,
    resolvedZ: Float? = null,
    onComposed: (() -> Unit)? = null,
    ratingLabel: @Composable (RegionRatingKind) -> String = { localizedRegionRatingLabel(it) },
    content: @Composable (String) -> Unit = { subtitle ->
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    },
) {
    onComposed?.invoke()
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val integerCoords by remember(agentPosState) {
        derivedStateOf {
            agentPosState.value?.let { Triple(it.x.toInt(), it.y.toInt(), it.z.toInt()) }
        }
    }
    val headerSubtitle = if (selectedTarget != null) {
        val sx = (resolvedX ?: selectedTarget.localX).toInt()
        val sy = (resolvedY ?: selectedTarget.localY).toInt()
        val sz = resolvedZ?.toInt() ?: (integerCoords?.third ?: SlurlParser.DEFAULT_Z)
        "${selectedTarget.regionName} ($sx, $sy, $sz) · ${ratingLabel(MapTiles.ratingKind(selectedTarget.access))} · region ${selectedTarget.gridX}, ${selectedTarget.gridY}"
    } else {
        val posText = integerCoords?.let { (ix, iy, iz) -> " ($ix, $iy, $iz)" }.orEmpty()
        "${region.name ?: "—"}$posText · ${ratingLabel(MapTiles.ratingKind(region.access))} · region ${region.gridX}, ${region.gridY}"
    }
    content(headerSubtitle)
}

@Composable
internal fun MiniMapView(
    availW: Dp,
    region: RegionInfo,
    mapServerUrl: String?,
    localTerrainTile: ImageBitmap?,
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    snack: SnackbarHostState,
    onRecenter: () -> Unit,
    onTeleportHome: () -> Unit,
    onBookmark: () -> Unit,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    mapTileLoader: MapTileLoader? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val mapPalette = remember(lp) { lp.mapCartographicPalette() }
    val miniTileUrl = remember(region.gridX, region.gridY, mapServerUrl) {
        MapTiles.tileUrl(region.gridX, region.gridY, mapServerUrl)
    }
    val miniSize = minOf(availW - 64.dp, 200.dp).coerceAtLeast(136.dp)
    val panelTitle = stringResource(R.string.world_map_mini_title, region.name.orEmpty())

    Column(
        modifier = modifier
            .widthIn(max = 320.dp)
            .testTag("map_mini_view"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MiniMapCoordsPanel(
            title = panelTitle,
            agentPositionFlow = agentPositionFlow,
            accentColor = cs.primary,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "map_reconnecting_banner")
            }
            Box(
                modifier = Modifier
                    .size(miniSize)
                    .align(Alignment.CenterHorizontally)
                    .clip(MaterialTheme.shapes.medium)
                    .border(1.dp, cs.outlineVariant, MaterialTheme.shapes.medium)
                    .background(Color(MapTiles.WATER_COLOR))
                    .testTag("map_mini_canvas"),
            ) {
                when {
                    miniTileUrl != null && mapTileLoader != null -> {
                        MapTileImage(
                            tileUrl = miniTileUrl,
                            mapTileLoader = mapTileLoader,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                            fallback = {
                                if (localTerrainTile != null) {
                                    Image(
                                        bitmap = localTerrainTile,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Box(Modifier.fillMaxSize().background(cs.surfaceContainerHigh))
                                }
                            },
                        )
                    }

                    localTerrainTile != null -> {
                        Image(
                            bitmap = localTerrainTile,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    else -> {
                        Box(Modifier.fillMaxSize().background(cs.surfaceContainerHigh))
                    }
                }
                MiniMapRadarCanvas(
                    agentPositionFlow = agentPositionFlow,
                    nearbyFlow = nearbyFlow,
                    modifier = Modifier.fillMaxSize(),
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(6.dp),
                    shape = MaterialTheme.shapes.extraSmall,
                    containerColor = mapPalette.overlayScrim.copy(alpha = MAP_LABEL_SCRIM_ALPHA),
                ) {
                    Text(
                        text = stringResource(R.string.world_map_mini_north),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = mapPalette.overlayInk,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                MiniMapNearbyCountBadge(
                    nearbyFlow = nearbyFlow,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp),
                )
            }
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
            ) {
                ThemedButton(
                    onClick = onRecenter,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_mini_recenter_button"),
                    variant = ThemedButtonVariant.TONAL,
                ) {
                    Icon(Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_map_mini_recenter))
                }
                ThemedButton(
                    enabled = isConnected,
                    onClick = onTeleportHome,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_mini_home_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_map_mini_home))
                }
                ThemedButton(
                    enabled = isConnected,
                    onClick = onBookmark,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_mini_bookmark_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_map_mini_bookmark))
                }
            }
        }
        LinkpointSnackbarHost(snack)
    }
}

@Composable
internal fun MiniMapCoordsPanel(
    title: String,
    agentPositionFlow: StateFlow<Vec3?>,
    accentColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val roundedCoords by remember(agentPosState) {
        derivedStateOf {
            val pos = agentPosState.value
            Triple(
                (pos?.x ?: 128f).roundToInt().coerceIn(0, 255),
                (pos?.y ?: 128f).roundToInt().coerceIn(0, 255),
                (pos?.z ?: 30f).roundToInt(),
            )
        }
    }
    val (posX, posY, posZ) = roundedCoords
    ThemedToolPanel(
        title = title,
        subtitle = stringResource(R.string.world_map_mini_coords, posX, posY, posZ),
        accentColor = accentColor,
        modifier = modifier,
        content = content,
    )
}

@Composable
internal fun MiniMapRadarCanvas(
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val okColor = LocalLinkpoint.current.ok
    val reticleHalo = cs.surface
    val reticleInk = cs.primary
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    Canvas(modifier = modifier) {
        val cw = size.width
        val ch = size.height
        for (a in nearbyState.value) {
            val ax = (a.x / 256f).coerceIn(0f, 1f) * cw
            val ay = (1f - (a.y / 256f).coerceIn(0f, 1f)) * ch
            drawCircle(reticleHalo, radius = 5.5f, center = Offset(ax, ay))
            drawCircle(okColor, radius = 3.8f, center = Offset(ax, ay))
        }
        val selfPos = agentPosState.value
        val sx = ((selfPos?.x ?: 128f).coerceIn(0f, 255f) / 256f) * cw
        val sy = (1f - ((selfPos?.y ?: 128f).coerceIn(0f, 255f) / 256f)) * ch
        val selfPt = Offset(sx, sy)
        drawCircle(reticleHalo, radius = 10f, center = selfPt, style = Stroke(width = 3.5f))
        drawCircle(reticleInk, radius = 10f, center = selfPt, style = Stroke(width = 2f))
        drawCircle(reticleInk, radius = 3f, center = selfPt)
    }
}

@Composable
internal fun MiniMapNearbyCountBadge(
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    modifier: Modifier = Modifier,
    onComposed: (() -> Unit)? = null,
    content: @Composable (Int) -> Unit = { nearbyCount ->
        val cs = MaterialTheme.colorScheme
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            modifier = modifier,
            shape = MaterialTheme.shapes.extraSmall,
            containerColor = cs.surface.copy(alpha = 0.90f),
            borderColor = cs.outlineVariant,
        ) {
            Text(
                text = pluralStringResource(R.plurals.world_map_mini_status, nearbyCount, nearbyCount),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    },
) {
    onComposed?.invoke()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    val nearbyCount by remember(nearbyState) {
        derivedStateOf { nearbyState.value.size }
    }
    content(nearbyCount)
}

@Composable
private fun WorldMapSimInfoSection(
    selectedTarget: MapTapResult.OnlineRegion?,
    region: RegionInfo,
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    activeBeacon: WorldBeacon?,
    mapDestinationBeacon: MapTapResult.OnlineRegion?,
    onTeleport: (WorldMapSimInfoSnapshot) -> Unit,
    onToggleBeacon: (WorldMapSimInfoSnapshot, Boolean) -> Unit,
    onCopySlurl: (WorldMapSimInfoSnapshot) -> Unit,
    onRefreshInfo: (WorldMapSimInfoSnapshot) -> Unit,
    onSelectMapItem: (WorldMapSimInfoSnapshot, MapItemInfo) -> Unit,
) {
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    val integerAgentCoords by remember(agentPosState) {
        derivedStateOf {
            val pos = agentPosState.value
            Triple(
                (pos?.x ?: 128f).toInt(),
                (pos?.y ?: 128f).toInt(),
                (pos?.z ?: 30f).toInt(),
            )
        }
    }
    val nearbyCount by remember(nearbyState) {
        derivedStateOf { nearbyState.value.size }
    }
    val (agentX, agentY, agentZ) = integerAgentCoords
    val simInfoSnapshot = remember(
        selectedTarget,
        region,
        agentX,
        agentY,
        agentZ,
        nearbyCount,
        mapBlocks,
        mapItems,
        overlayLayers,
    ) {
        WorldMapSimInfoFormatter.buildSnapshot(
            selectedTarget = selectedTarget,
            currentRegion = region,
            agentLocalX = agentX.toFloat(),
            agentLocalY = agentY.toFloat(),
            agentLocalZ = agentZ.toFloat(),
            nearbyCount = nearbyCount,
            mapBlocks = mapBlocks,
            mapItemsByRegion = mapItems,
            overlayLayers = overlayLayers,
        )
    }
    val isBeaconHere = (activeBeacon != null && simInfoSnapshot.isCurrentRegion) ||
        (mapDestinationBeacon?.regionHandle == simInfoSnapshot.regionHandle)
    WorldMapSimInfoCard(
        snapshot = simInfoSnapshot,
        isBeaconActive = isBeaconHere,
        onTeleport = { onTeleport(simInfoSnapshot) },
        onToggleBeacon = { onToggleBeacon(simInfoSnapshot, isBeaconHere) },
        onCopySlurl = { onCopySlurl(simInfoSnapshot) },
        onRefreshInfo = { onRefreshInfo(simInfoSnapshot) },
        onSelectMapItem = { item -> onSelectMapItem(simInfoSnapshot, item) },
    )
}

@Composable
private fun MapSlurlQrSheet(
    agentPositionFlow: StateFlow<Vec3?>,
    qrRegion: String,
    qrX: Int,
    qrY: Int,
    parsedZ: Int?,
    fallbackZ: Int,
    qrGridHost: String?,
    onCopySlurl: (String) -> Unit,
    onDismiss: () -> Unit,
    onScanQrClick: () -> Unit,
) {
    val agentPos by agentPositionFlow.collectAsStateWithLifecycle()
    val qrZ = parsedZ ?: (agentPos?.z?.toInt() ?: fallbackZ)
    val canonicalSlurl = PairingPayloadCodec.encodeSlurl(
        regionName = qrRegion,
        x = qrX,
        y = qrY,
        z = qrZ,
        gridHost = qrGridHost,
    )
    QrPairingSheet(
        title = stringResource(R.string.qr_sheet_title_slurl),
        qrPayload = canonicalSlurl,
        summaryRows = listOfNotNull(
            QrSummaryRow(stringResource(R.string.qr_summary_destination), "$qrRegion ($qrX, $qrY, $qrZ)"),
            canonicalSlurl?.let { QrSummaryRow(stringResource(R.string.qr_summary_slurl), it) },
        ),
        isSensitive = false,
        copyActionLabel = stringResource(R.string.qr_copy_slurl),
        onCopyClick = {
            canonicalSlurl?.let(onCopySlurl)
        },
        onDismiss = onDismiss,
        onScanQrClick = onScanQrClick,
    )
}

private fun snapshotAgentZ(host: ViewerHost): Float? = host.session.agentPosition.value?.z

internal fun dispatchPhotoMemoryTeleport(
    session: ViewerSession,
    pin: WorldMapPhotoMemoryPin,
    entry: SnapshotJournalEntry,
    disconnectedMessage: String,
    rejectedMessage: String,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    onTeleportStarted: () -> Unit,
) {
    val tx = (entry.x ?: pin.representativeX).toFloat()
    val ty = (entry.y ?: pin.representativeY).toFloat()
    val tz = (entry.z ?: pin.representativeZ).toFloat()
    val label = "${pin.regionName} (${tx.toInt()}, ${ty.toInt()}, ${tz.toInt()})"
    var teleportStarted = false
    val dispatched = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = { msg ->
            scope.launch {
                snack.currentSnackbarData?.dismiss()
                snack.showSnackbar(msg)
            }
        },
    ) {
        teleportStarted = session.teleportByRegionHandle(
            regionHandle = pin.regionHandle,
            x = tx,
            y = ty,
            z = tz,
            destinationLabel = label,
        )
    }
    if (dispatched) {
        if (teleportStarted) {
            onTeleportStarted()
        } else {
            scope.launch {
                snack.currentSnackbarData?.dismiss()
                snack.showSnackbar(rejectedMessage)
            }
        }
    }
}

internal fun copyPhotoMemorySlurl(
    slurl: String,
    clipLabel: String,
    copiedMessage: String,
    clipboard: Clipboard,
    scope: CoroutineScope,
    snack: SnackbarHostState,
) {
    scope.launch {
        clipboard.setClipEntry(
            ClipData.newPlainText(clipLabel, slurl).toClipEntry(),
        )
        snack.currentSnackbarData?.dismiss()
        snack.showSnackbar(copiedMessage)
    }
}
