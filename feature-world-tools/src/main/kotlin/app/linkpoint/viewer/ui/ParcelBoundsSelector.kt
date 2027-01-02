package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.ParcelBoundaryOpResult
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelOverlayFlags
import app.linkpoint.core.model.ParcelOverlayGrid
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.edgeDragGestureExclusion
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

// Uses ResidentPicker.kt helpers (resolveResidentDisplayName falls back to "Loading resident...").

private const val PARCEL_GRID_ZOOM_STEP = 0.5f
const val PARCEL_GRID_COMPACT_HEIGHT_FRACTION = 0.55f
val PARCEL_GRID_COMPACT_MIN_HEIGHT = 140.dp

fun parcelCanvasPointToRegionMeters(
    point: Offset,
    canvasWidth: Float,
    canvasHeight: Float,
    viewWest: Float,
    viewSouth: Float,
    visibleSpan: Float,
): Pair<Float, Float> {
    if (canvasWidth <= 0f || canvasHeight <= 0f) return 0f to 0f
    val rx = (viewWest + (point.x / canvasWidth) * visibleSpan)
        .coerceIn(0f, ParcelSelectionBounds.REGION_SIZE_METERS)
    val ry = (viewSouth + (1f - point.y / canvasHeight) * visibleSpan)
        .coerceIn(0f, ParcelSelectionBounds.REGION_SIZE_METERS)
    return rx to ry
}

@Composable
fun ParcelBoundsSelectorSection(
    host: ViewerHost,
    parcel: ParcelInfo,
    onFeedback: (AsyncActionFeedback) -> Unit,
    initialSelection: ParcelSelectionBounds? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val estateCovenant by host.session.estateCovenant.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val parcelOverlay by host.session.parcelOverlay.collectAsStateWithLifecycle()
    val inspectedParcel by host.session.inspectedParcel.collectAsStateWithLifecycle()
    val terrainTileBitmap by host.terrainTileBitmap.collectAsStateWithLifecycle()
    val terrainTile = remember(terrainTileBitmap) { terrainTileBitmap?.asImageBitmap() }
    val rlvaLandEditBlockReason = remember(rlvaEnabled, rlvaRestrictions) {
        host.session.rlvaLandEditBlockReason(rlvaEnabled = rlvaEnabled)
    }
    val canDivideOrJoin = remember(parcel, groups, estateCovenant, host.session.selfId) {
        host.session.canDivideOrJoinParcel(parcel)
    }

    var zoom by remember { mutableFloatStateOf(1f) }
    var centerX by remember { mutableFloatStateOf(128f) }
    var centerY by remember { mutableFloatStateOf(128f) }
    var dragMode by remember { mutableStateOf(ParcelGridDragMode.SELECT) }
    var selectedBounds by remember { mutableStateOf(initialSelection) }
    var pendingAction by remember { mutableStateOf<ParcelBoundaryAction?>(null) }
    var inFlightAction by remember { mutableStateOf<ParcelBoundaryAction?>(null) }
    val opInFlight = inFlightAction != null

    val visibleSpan = ParcelSelectionBounds.REGION_SIZE_METERS / zoom
    val halfSpan = visibleSpan * 0.5f
    val clampedCenterX = centerX.coerceIn(halfSpan, ParcelSelectionBounds.REGION_SIZE_METERS - halfSpan)
    val clampedCenterY = centerY.coerceIn(halfSpan, ParcelSelectionBounds.REGION_SIZE_METERS - halfSpan)
    val viewWest = clampedCenterX - halfSpan
    val viewSouth = clampedCenterY - halfSpan
    val viewNorth = clampedCenterY + halfSpan

    fun executeBoundaryAction(
        action: ParcelBoundaryAction,
        bounds: ParcelSelectionBounds,
    ) {
        val revBefore = host.session.parcelPropertiesRevision.value
        val inspectedRevBefore = host.session.inspectedParcelPropertiesRevision.value
        val result = when (action) {
            ParcelBoundaryAction.SUBDIVIDE ->
                host.session.divideParcel(bounds.west, bounds.south, bounds.east, bounds.north)

            ParcelBoundaryAction.JOIN ->
                host.session.joinParcel(bounds.west, bounds.south, bounds.east, bounds.north)
        }
        when (result) {
            ParcelBoundaryOpResult.Disconnected,
            ParcelBoundaryOpResult.InvalidBounds,
            ParcelBoundaryOpResult.NotAuthorized,
            is ParcelBoundaryOpResult.BlockedByRlva,
            -> onFeedback(
                AsyncActionFeedback.Error(
                    parcelBoundaryOpErrorMessage(ctx, result),
                ),
            )

            is ParcelBoundaryOpResult.Sent -> {
                inFlightAction = action
                onFeedback(
                    AsyncActionFeedback.Running(
                        ctx.getString(
                            if (action == ParcelBoundaryAction.SUBDIVIDE) {
                                FeatureWorldToolsR.string.settings_parcel_bounds_subdividing
                            } else {
                                FeatureWorldToolsR.string.settings_parcel_bounds_joining
                            },
                        ),
                    ),
                )
                scope.launch {
                    try {
                        val outcome = withTimeoutOrNull(5_000L) {
                            val revDeferred = async {
                                val _ = host.session.parcelPropertiesRevision.first { it > revBefore }
                                null as String?
                            }
                            val inspectedRevDeferred = async {
                                val _ = host.session.inspectedParcelPropertiesRevision.first { it > inspectedRevBefore }
                                null as String?
                            }
                            val alertDeferred = async {
                                host.session.liveNotifications
                                    .first { it.kind == NotificationKind.SIMULATOR_ALERT && it.body.isNotBlank() }
                                    .body
                            }
                            try {
                                select<Pair<Boolean, String?>> {
                                    revDeferred.onAwait { true to null }
                                    inspectedRevDeferred.onAwait { true to null }
                                    alertDeferred.onAwait { alertBody -> false to alertBody }
                                }
                            } finally {
                                revDeferred.cancel()
                                inspectedRevDeferred.cancel()
                                alertDeferred.cancel()
                            }
                        }
                        when {
                            outcome == null -> {
                                onFeedback(AsyncActionFeedback.Error(ctx.getString(FeatureWorldToolsR.string.settings_parcel_bounds_timeout)))
                            }

                            !outcome.first && !outcome.second.isNullOrBlank() -> {
                                selectedBounds = null
                                onFeedback(AsyncActionFeedback.Error(outcome.second!!))
                            }

                            else -> {
                                selectedBounds = null
                                onFeedback(
                                    AsyncActionFeedback.Success(
                                        ctx.getString(
                                            if (action == ParcelBoundaryAction.SUBDIVIDE) {
                                                FeatureWorldToolsR.string.settings_parcel_bounds_subdivide_confirmed
                                            } else {
                                                FeatureWorldToolsR.string.settings_parcel_bounds_join_confirmed
                                            },
                                        ),
                                    ),
                                )
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } finally {
                        inFlightAction = null
                    }
                }
            }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_bounds_selector_section"),
    ) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "parcel_bounds_reconnecting_banner")
        }

        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_title))
        Text(
            text = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )

        ParcelBoundsStatusBanner(
            ctx = ctx,
            rlvaLandEditBlockReason = rlvaLandEditBlockReason,
            isConnected = isConnected,
            canDivideOrJoin = canDivideOrJoin,
        )

        // Interaction mode & zoom/reset controls (all >= 48dp touch targets)
        AdaptiveActionButtonGroup(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { itemModifier ->
            ThemedButton(
                onClick = { dragMode = ParcelGridDragMode.SELECT },
                variant = if (dragMode == ParcelGridDragMode.SELECT) {
                    ThemedButtonVariant.PRIMARY
                } else {
                    ThemedButtonVariant.OUTLINED
                },
                selected = dragMode == ParcelGridDragMode.SELECT,
                semanticsRole = Role.RadioButton,
                modifier = itemModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_grid_mode_select"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_select_mode))
            }
            ThemedButton(
                onClick = { dragMode = ParcelGridDragMode.PAN },
                variant = if (dragMode == ParcelGridDragMode.PAN) {
                    ThemedButtonVariant.PRIMARY
                } else {
                    ThemedButtonVariant.OUTLINED
                },
                selected = dragMode == ParcelGridDragMode.PAN,
                semanticsRole = Role.RadioButton,
                modifier = itemModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_grid_mode_pan"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_pan_mode))
            }
        }

        val zoomBarSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        ThemedFlowActionRow(
            horizontalSpacing = zoomBarSpacing,
            verticalSpacing = zoomBarSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedFlowActionRow(
                horizontalSpacing = zoomBarSpacing,
                verticalSpacing = zoomBarSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
                fillMaxWidth = false,
            ) {
                ThemedButton(
                    onClick = { zoom = (zoom - PARCEL_GRID_ZOOM_STEP).coerceAtLeast(PARCEL_GRID_MIN_ZOOM) },
                    enabled = zoom > PARCEL_GRID_MIN_ZOOM,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("parcel_grid_zoom_out"),
                ) {
                    Icon(LinkpointIcons.Action.Decrease, contentDescription = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_zoom_out))
                }
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.settings_parcel_bounds_zoom_level,
                        LocaleFormatters.formatDecimal(zoom, decimals = 1),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing)
                        .testTag("parcel_grid_zoom_label"),
                )
                ThemedButton(
                    onClick = { zoom = (zoom + PARCEL_GRID_ZOOM_STEP).coerceAtMost(PARCEL_GRID_MAX_ZOOM) },
                    enabled = zoom < PARCEL_GRID_MAX_ZOOM,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("parcel_grid_zoom_in"),
                ) {
                    Icon(LinkpointIcons.Action.Add, contentDescription = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_zoom_in))
                }
            }
            ThemedButton(
                onClick = {
                    zoom = 1f
                    centerX = 128f
                    centerY = 128f
                    selectedBounds = null
                    dragMode = ParcelGridDragMode.SELECT
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("parcel_grid_reset"),
            ) {
                Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_reset))
            }
        }

        // 256m x 256m interactive 2D parcel grid canvas
        val lp = LocalLinkpoint.current
        val selfColor = cs.primary.copy(alpha = 0.28f)
        val groupColor = cs.tertiary.copy(alpha = 0.28f)
        val otherColor = cs.secondary.copy(alpha = 0.24f)
        val forSaleColor = lp.warn.copy(alpha = 0.30f)
        val auctionColor = lp.info.copy(alpha = 0.30f)
        val borderColor = cs.onSurface.copy(alpha = 0.85f)
        val gridLineColor = cs.outlineVariant.copy(alpha = 0.35f)
        val selectionFill = cs.primary.copy(alpha = 0.35f)
        val selectionStroke = cs.primary
        val avatarColor = cs.error
        val avatarHalo = cs.surface

        val zoomIn: () -> Unit = {
            zoom = (zoom + PARCEL_GRID_ZOOM_STEP).coerceAtMost(PARCEL_GRID_MAX_ZOOM)
        }
        val zoomOut: () -> Unit = {
            zoom = (zoom - PARCEL_GRID_ZOOM_STEP).coerceAtLeast(PARCEL_GRID_MIN_ZOOM)
        }
        val resetGrid: () -> Unit = {
            zoom = 1f
            centerX = 128f
            centerY = 128f
            selectedBounds = null
            dragMode = ParcelGridDragMode.SELECT
        }
        val panBy: (Float, Float) -> Unit = { dx, dy ->
            val (nextX, nextY) = ParcelGridAccessibility.panCenter(
                centerX = clampedCenterX,
                centerY = clampedCenterY,
                deltaX = dx,
                deltaY = dy,
                zoom = zoom,
            )
            centerX = nextX
            centerY = nextY
        }
        val moveGrid: (Float, Float) -> Unit = { dirX, dirY ->
            if (dragMode == ParcelGridDragMode.PAN) {
                panBy(
                    dirX * ParcelGridAccessibility.KEYBOARD_PAN_STEP_METERS,
                    dirY * ParcelGridAccessibility.KEYBOARD_PAN_STEP_METERS,
                )
            } else {
                selectedBounds = ParcelGridAccessibility.nudgeOrInitSelection(
                    current = selectedBounds,
                    centerX = clampedCenterX,
                    centerY = clampedCenterY,
                    deltaX = dirX * ParcelGridAccessibility.KEYBOARD_SELECT_STEP_METERS,
                    deltaY = dirY * ParcelGridAccessibility.KEYBOARD_SELECT_STEP_METERS,
                )
            }
        }
        val confirmOrSelectAtCenter: () -> Unit = {
            val targetBounds = selectedBounds ?: ParcelGridAccessibility.selectCenteredAt(
                centerX = clampedCenterX,
                centerY = clampedCenterY,
            ).also { selectedBounds = it }
            if (isConnected) {
                val _ = host.session.requestParcelProperties(
                    west = targetBounds.west,
                    south = targetBounds.south,
                    east = targetBounds.east,
                    north = targetBounds.north,
                    snapSelection = false,
                    intent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
                )
            }
        }

        val gridCanvasDescription = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_title)
        val modeLabel = stringResource(
            if (dragMode == ParcelGridDragMode.PAN) {
                FeatureWorldToolsR.string.settings_parcel_bounds_pan_mode
            } else {
                FeatureWorldToolsR.string.settings_parcel_bounds_select_mode
            },
        )
        val zoomText = stringResource(
            FeatureWorldToolsR.string.settings_parcel_bounds_zoom_level,
            LocaleFormatters.formatDecimal(zoom, decimals = 1),
        )
        val selectionStateText = selectedBounds?.let { sel ->
            stringResource(
                FeatureWorldToolsR.string.settings_parcel_bounds_coords,
                sel.west.toInt(),
                sel.south.toInt(),
                sel.east.toInt(),
                sel.north.toInt(),
            )
        } ?: stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_no_selection)
        val gridCanvasState = "$modeLabel · $zoomText · $selectionStateText"
        val panNorthLabel = stringResource(FeatureWorldToolsR.string.world_map_action_pan_north)
        val panSouthLabel = stringResource(FeatureWorldToolsR.string.world_map_action_pan_south)
        val panEastLabel = stringResource(FeatureWorldToolsR.string.world_map_action_pan_east)
        val panWestLabel = stringResource(FeatureWorldToolsR.string.world_map_action_pan_west)
        val zoomInLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_zoom_in)
        val zoomOutLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_zoom_out)
        val selectActionLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_select_mode)
        val resetActionLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_reset)

        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerHigh,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .viewportBoundedAspectRatio(
                    ratio = 1f,
                    compactHeightFraction = PARCEL_GRID_COMPACT_HEIGHT_FRACTION,
                    minHeight = PARCEL_GRID_COMPACT_MIN_HEIGHT,
                )
                .clip(LocalLinkpointLook.current.cardShape),
        ) {
            Box(Modifier.fillMaxSize()) {
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .edgeDragGestureExclusion()
                        .testTag("parcel_grid_canvas")
                        .linkpointDpadCapture(
                            shape = MaterialTheme.shapes.medium,
                            baseStateDescription = gridCanvasState,
                            onCapturedKeyEvent = { event ->
                                ParcelGridAccessibility.handleParcelGridKeyEvent(
                                    key = event.key,
                                    type = event.type,
                                    onMoveNorth = { moveGrid(0f, 1f) },
                                    onMoveSouth = { moveGrid(0f, -1f) },
                                    onMoveEast = { moveGrid(1f, 0f) },
                                    onMoveWest = { moveGrid(-1f, 0f) },
                                    onZoomIn = zoomIn,
                                    onZoomOut = zoomOut,
                                    onConfirm = confirmOrSelectAtCenter,
                                    onReset = resetGrid,
                                )
                            },
                        )
                        .semantics(
                            properties = ParcelGridAccessibility.buildParcelGridCanvasSemantics(
                                canvasDescription = gridCanvasDescription,
                                canvasState = gridCanvasState,
                                panNorthLabel = panNorthLabel,
                                panSouthLabel = panSouthLabel,
                                panEastLabel = panEastLabel,
                                panWestLabel = panWestLabel,
                                zoomInLabel = zoomInLabel,
                                zoomOutLabel = zoomOutLabel,
                                selectLabel = selectActionLabel,
                                resetLabel = resetActionLabel,
                                onPanNorth = { panBy(0f, ParcelGridAccessibility.KEYBOARD_PAN_STEP_METERS) },
                                onPanSouth = { panBy(0f, -ParcelGridAccessibility.KEYBOARD_PAN_STEP_METERS) },
                                onPanEast = { panBy(ParcelGridAccessibility.KEYBOARD_PAN_STEP_METERS, 0f) },
                                onPanWest = { panBy(-ParcelGridAccessibility.KEYBOARD_PAN_STEP_METERS, 0f) },
                                onZoomIn = zoomIn,
                                onZoomOut = zoomOut,
                                onSelect = confirmOrSelectAtCenter,
                                onReset = resetGrid,
                                performUiAudio = rememberUiAudioPerformer(),
                            ),
                        )
                        .pointerInput(dragMode, zoom, clampedCenterX, clampedCenterY, isConnected) {
                            var anchorMeters: Pair<Float, Float>? = null
                            detectDragGestures(
                                onDragStart = { startOffset ->
                                    if (dragMode == ParcelGridDragMode.SELECT) {
                                        val start = parcelCanvasPointToRegionMeters(
                                            point = startOffset,
                                            canvasWidth = size.width.toFloat(),
                                            canvasHeight = size.height.toFloat(),
                                            viewWest = viewWest,
                                            viewSouth = viewSouth,
                                            visibleSpan = visibleSpan,
                                        )
                                        anchorMeters = start
                                        selectedBounds = ParcelSelectionBounds.fromDragPoints(
                                            start.first,
                                            start.second,
                                            start.first,
                                            start.second,
                                        )
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    if (dragMode == ParcelGridDragMode.PAN) {
                                        if (size.width > 0 && size.height > 0) {
                                            val dxMeters = -(dragAmount.x / size.width.toFloat()) * visibleSpan
                                            val dyMeters = (dragAmount.y / size.height.toFloat()) * visibleSpan
                                            centerX = (centerX + dxMeters)
                                                .coerceIn(halfSpan, ParcelSelectionBounds.REGION_SIZE_METERS - halfSpan)
                                            centerY = (centerY + dyMeters)
                                                .coerceIn(halfSpan, ParcelSelectionBounds.REGION_SIZE_METERS - halfSpan)
                                        }
                                    } else {
                                        val anchor = anchorMeters ?: return@detectDragGestures
                                        val current = parcelCanvasPointToRegionMeters(
                                            point = change.position,
                                            canvasWidth = size.width.toFloat(),
                                            canvasHeight = size.height.toFloat(),
                                            viewWest = viewWest,
                                            viewSouth = viewSouth,
                                            visibleSpan = visibleSpan,
                                        )
                                        selectedBounds = ParcelSelectionBounds.fromDragPoints(
                                            anchor.first,
                                            anchor.second,
                                            current.first,
                                            current.second,
                                        )
                                    }
                                },
                                onDragEnd = {
                                    anchorMeters = null
                                    val finalBounds = selectedBounds
                                    if (dragMode == ParcelGridDragMode.SELECT && isConnected && finalBounds != null) {
                                        val _ = host.session.requestParcelProperties(
                                            west = finalBounds.west,
                                            south = finalBounds.south,
                                            east = finalBounds.east,
                                            north = finalBounds.north,
                                            snapSelection = false,
                                            intent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
                                        )
                                    }
                                },
                                onDragCancel = {
                                    anchorMeters = null
                                },
                            )
                        },
                ) {
                    drawParcelBoundsGrid(
                        terrainTile = terrainTile,
                        viewWest = viewWest,
                        viewSouth = viewSouth,
                        viewNorth = viewNorth,
                        visibleSpan = visibleSpan,
                        zoom = zoom,
                        parcelOverlay = parcelOverlay,
                        selectedBounds = selectedBounds,
                        gridLineColor = gridLineColor,
                        selfColor = selfColor,
                        groupColor = groupColor,
                        otherColor = otherColor,
                        forSaleColor = forSaleColor,
                        auctionColor = auctionColor,
                        borderColor = borderColor,
                        selectionFill = selectionFill,
                        selectionStroke = selectionStroke,
                    )
                }

                // 5. Avatar position marker in a dedicated draw-phase overlay so movement does not recompose the grid
                ParcelBoundsAvatarMarkerOverlay(
                    agentPositionFlow = host.session.agentPosition,
                    viewWest = viewWest,
                    viewSouth = viewSouth,
                    visibleSpan = visibleSpan,
                    avatarHalo = avatarHalo,
                    avatarColor = avatarColor,
                    modifier = Modifier.fillMaxSize(),
                )

                // North indicator badge
                ParcelBoundsNorthBadge(
                    cs = cs,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }
        }

        // Compact legend row
        ParcelBoundsLegendRow(cs = cs)

        // Selected bounds and area readout
        ParcelBoundsSelectionSummaryCard(
            selectedBounds = selectedBounds,
            inspectedParcel = inspectedParcel,
        )

        // Subdivide & Join action buttons (all >= 48dp)
        val actionsEnabled = isConnected && canDivideOrJoin && rlvaLandEditBlockReason == null && selectedBounds != null && !opInFlight
        ParcelBoundaryActionButtons(
            actionsEnabled = actionsEnabled,
            inFlightAction = inFlightAction,
            onSubdivide = { pendingAction = ParcelBoundaryAction.SUBDIVIDE },
            onJoin = { pendingAction = ParcelBoundaryAction.JOIN },
        )

        val region by host.session.region.collectAsStateWithLifecycle()
        val terrainTargetParcel = inspectedParcel ?: parcel
        val canTerraformSelection = remember(
            terrainTargetParcel,
            region,
            groups,
            estateCovenant,
            rlvaEnabled,
            rlvaRestrictions,
            host.session.selfId,
        ) {
            rlvaLandEditBlockReason == null &&
                host.session.canTerraformCurrentParcel(parcel = terrainTargetParcel, region = region)
        }
        var selectedTerrainAction by remember { mutableStateOf(app.linkpoint.core.model.TerraformAction.FLATTEN) }
        var terrainBrushSize by remember { androidx.compose.runtime.mutableIntStateOf(1) }
        var pendingTerrainApply by remember {
            mutableStateOf<Pair<app.linkpoint.core.model.TerraformAction, ParcelSelectionBounds>?>(null)
        }

        ParcelSelectionTerrainPanel(
            selectedAction = selectedTerrainAction,
            onSelectAction = { selectedTerrainAction = it },
            brushSize = terrainBrushSize,
            onSelectBrushSize = { terrainBrushSize = it },
            selectedBounds = selectedBounds,
            region = region,
            isConnected = isConnected,
            canTerraform = canTerraformSelection,
            rlvaLandEditBlockReason = rlvaLandEditBlockReason,
            onApply = {
                val bounds = selectedBounds ?: return@ParcelSelectionTerrainPanel
                if (selectedTerrainAction == app.linkpoint.core.model.TerraformAction.REVERT ||
                    bounds.areaSqm > PARCEL_TERRAIN_CONFIRM_AREA_THRESHOLD_SQM
                ) {
                    pendingTerrainApply = selectedTerrainAction to bounds
                } else {
                    onFeedback(
                        applyParcelSelectionTerrain(
                            ctx = ctx,
                            host = host,
                            action = selectedTerrainAction,
                            bounds = bounds,
                            brushSize = terrainBrushSize,
                            targetParcel = terrainTargetParcel,
                            region = region,
                            isConnected = isConnected,
                        ),
                    )
                }
            },
            onUndo = { onFeedback(undoParcelSelectionTerrain(ctx = ctx, host = host)) },
        )

        val terrainConfirm = pendingTerrainApply
        if (terrainConfirm != null) {
            val (terrainAction, terrainBounds) = terrainConfirm
            val formattedArea = BuyLandModalDefaults.formatWholeNumber(terrainBounds.areaSqm)
            val actionLabel = stringResource(terrainAction.labelRes())
            val isRevert = terrainAction == app.linkpoint.core.model.TerraformAction.REVERT
            ConfirmDestructiveDialog(
                title = if (isRevert) {
                    stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_terrain_confirm_revert_title)
                } else {
                    stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_terrain_confirm_apply_title, actionLabel)
                },
                message = if (isRevert) {
                    stringResource(
                        FeatureWorldToolsR.string.settings_parcel_bounds_terrain_confirm_revert_message,
                        formattedArea,
                        terrainBounds.west.toInt(),
                        terrainBounds.south.toInt(),
                        terrainBounds.east.toInt(),
                        terrainBounds.north.toInt(),
                    )
                } else {
                    stringResource(
                        FeatureWorldToolsR.string.settings_parcel_bounds_terrain_confirm_apply_message,
                        actionLabel,
                        formattedArea,
                        terrainBounds.west.toInt(),
                        terrainBounds.south.toInt(),
                        terrainBounds.east.toInt(),
                        terrainBounds.north.toInt(),
                    )
                },
                confirmLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_terrain_apply, actionLabel),
                onConfirm = {
                    pendingTerrainApply = null
                    onFeedback(
                        applyParcelSelectionTerrain(
                            ctx = ctx,
                            host = host,
                            action = terrainAction,
                            bounds = terrainBounds,
                            brushSize = terrainBrushSize,
                            targetParcel = terrainTargetParcel,
                            region = region,
                            isConnected = isConnected,
                        ),
                    )
                },
                onDismiss = { pendingTerrainApply = null },
                confirmTestTag = "parcel_confirm_terrain_apply",
            )
        }
    }

    val actionToConfirm = pendingAction
    val boundsToConfirm = selectedBounds
    if (actionToConfirm != null && boundsToConfirm != null) {
        val formattedArea = BuyLandModalDefaults.formatWholeNumber(boundsToConfirm.areaSqm)
        val isSubdivide = actionToConfirm == ParcelBoundaryAction.SUBDIVIDE
        ConfirmDestructiveDialog(
            title = stringResource(
                if (isSubdivide) {
                    FeatureWorldToolsR.string.settings_parcel_bounds_confirm_subdivide_title
                } else {
                    FeatureWorldToolsR.string.settings_parcel_bounds_confirm_join_title
                },
            ),
            message = stringResource(
                if (isSubdivide) {
                    FeatureWorldToolsR.string.settings_parcel_bounds_confirm_subdivide_message
                } else {
                    FeatureWorldToolsR.string.settings_parcel_bounds_confirm_join_message
                },
                formattedArea,
                boundsToConfirm.west.toInt(),
                boundsToConfirm.south.toInt(),
                boundsToConfirm.east.toInt(),
                boundsToConfirm.north.toInt(),
            ),
            confirmLabel = stringResource(
                if (isSubdivide) {
                    FeatureWorldToolsR.string.settings_parcel_bounds_subdivide
                } else {
                    FeatureWorldToolsR.string.settings_parcel_bounds_join
                },
            ),
            onConfirm = {
                pendingAction = null
                executeBoundaryAction(actionToConfirm, boundsToConfirm)
            },
            onDismiss = { pendingAction = null },
            confirmTestTag = if (isSubdivide) "parcel_confirm_subdivide" else "parcel_confirm_join",
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawParcelBoundsGrid(
    terrainTile: androidx.compose.ui.graphics.ImageBitmap?,
    viewWest: Float,
    viewSouth: Float,
    viewNorth: Float,
    visibleSpan: Float,
    zoom: Float,
    parcelOverlay: ParcelOverlayGrid,
    selectedBounds: ParcelSelectionBounds?,
    gridLineColor: Color,
    selfColor: Color,
    groupColor: Color,
    otherColor: Color,
    forSaleColor: Color,
    auctionColor: Color,
    borderColor: Color,
    selectionFill: Color,
    selectionStroke: Color,
) {
    val canvasW = size.width
    val canvasH = size.height
    if (canvasW <= 0f || canvasH <= 0f) return

    // 1. Terrain tile background
    if (terrainTile != null && terrainTile.width > 0 && terrainTile.height > 0) {
        val srcLeft = ((viewWest / ParcelSelectionBounds.REGION_SIZE_METERS) * terrainTile.width)
            .roundToInt().coerceIn(0, terrainTile.width - 1)
        val srcTop = (((ParcelSelectionBounds.REGION_SIZE_METERS - viewNorth) / ParcelSelectionBounds.REGION_SIZE_METERS) * terrainTile.height)
            .roundToInt().coerceIn(0, terrainTile.height - 1)
        val srcW = ((visibleSpan / ParcelSelectionBounds.REGION_SIZE_METERS) * terrainTile.width)
            .roundToInt().coerceIn(1, terrainTile.width - srcLeft)
        val srcH = ((visibleSpan / ParcelSelectionBounds.REGION_SIZE_METERS) * terrainTile.height)
            .roundToInt().coerceIn(1, terrainTile.height - srcTop)
        drawImage(
            image = terrainTile,
            srcOffset = IntOffset(srcLeft, srcTop),
            srcSize = IntSize(srcW, srcH),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(canvasW.roundToInt().coerceAtLeast(1), canvasH.roundToInt().coerceAtLeast(1)),
        )
    }

    fun regionXToPx(rx: Float): Float = ((rx - viewWest) / visibleSpan) * canvasW
    fun regionYToPx(ry: Float): Float = (1f - (ry - viewSouth) / visibleSpan) * canvasH

    // 2. Subtle 16m reference grid lines (or 4m lines when zoomed in >= 2x)
    val gridStep = if (zoom >= 2f) 4f else 16f
    var gx = 0f
    while (gx <= ParcelSelectionBounds.REGION_SIZE_METERS) {
        val xPx = regionXToPx(gx)
        if (xPx in 0f..canvasW) {
            drawLine(gridLineColor, Offset(xPx, 0f), Offset(xPx, canvasH), strokeWidth = 1f)
        }
        val yPx = regionYToPx(gx)
        if (yPx in 0f..canvasH) {
            drawLine(gridLineColor, Offset(0f, yPx), Offset(canvasW, yPx), strokeWidth = 1f)
        }
        gx += gridStep
    }

    // 3. Live 64x64 ParcelOverlay cells and borders
    if (parcelOverlay.hasAnyData) {
        val minCellX = (viewWest / ParcelSelectionBounds.GRID_STEP_METERS)
            .toInt().coerceIn(0, ParcelOverlayGrid.GRID_SIZE - 1)
        val maxCellX = ((viewWest + visibleSpan) / ParcelSelectionBounds.GRID_STEP_METERS)
            .toInt().coerceIn(0, ParcelOverlayGrid.GRID_SIZE - 1)
        val minCellY = (viewSouth / ParcelSelectionBounds.GRID_STEP_METERS)
            .toInt().coerceIn(0, ParcelOverlayGrid.GRID_SIZE - 1)
        val maxCellY = ((viewSouth + visibleSpan) / ParcelSelectionBounds.GRID_STEP_METERS)
            .toInt().coerceIn(0, ParcelOverlayGrid.GRID_SIZE - 1)

        for (cy in minCellY..maxCellY) {
            val cellSouthY = cy * ParcelSelectionBounds.GRID_STEP_METERS
            val cellNorthY = cellSouthY + ParcelSelectionBounds.GRID_STEP_METERS
            val topPx = regionYToPx(cellNorthY)
            val bottomPx = regionYToPx(cellSouthY)
            val cellH = (bottomPx - topPx).coerceAtLeast(1f)
            for (cx in minCellX..maxCellX) {
                val cellWestX = cx * ParcelSelectionBounds.GRID_STEP_METERS
                val cellEastX = cellWestX + ParcelSelectionBounds.GRID_STEP_METERS
                val leftPx = regionXToPx(cellWestX)
                val rightPx = regionXToPx(cellEastX)
                val cellW = (rightPx - leftPx).coerceAtLeast(1f)

                val tint = when (parcelOverlay.ownershipAt(cx, cy)) {
                    ParcelOverlayFlags.OWNERSHIP_SELF -> selfColor
                    ParcelOverlayFlags.OWNERSHIP_GROUP -> groupColor
                    ParcelOverlayFlags.OWNERSHIP_OWNED -> otherColor
                    ParcelOverlayFlags.OWNERSHIP_FOR_SALE -> forSaleColor
                    ParcelOverlayFlags.OWNERSHIP_AUCTION -> auctionColor
                    else -> null
                }
                if (tint != null) {
                    drawRect(
                        color = tint,
                        topLeft = Offset(leftPx, topPx),
                        size = Size(cellW, cellH),
                    )
                }
                if (parcelOverlay.hasWestBorder(cx, cy)) {
                    drawLine(
                        color = borderColor,
                        start = Offset(leftPx, topPx),
                        end = Offset(leftPx, bottomPx),
                        strokeWidth = 2f,
                    )
                }
                if (parcelOverlay.hasSouthBorder(cx, cy)) {
                    drawLine(
                        color = borderColor,
                        start = Offset(leftPx, bottomPx),
                        end = Offset(rightPx, bottomPx),
                        strokeWidth = 2f,
                    )
                }
            }
        }
    }

    // 4. Selected 4m-snapped rectangle
    if (selectedBounds != null) {
        val left = regionXToPx(selectedBounds.west)
        val right = regionXToPx(selectedBounds.east)
        val top = regionYToPx(selectedBounds.north)
        val bottom = regionYToPx(selectedBounds.south)
        drawRect(
            color = selectionFill,
            topLeft = Offset(left, top),
            size = Size((right - left).coerceAtLeast(2f), (bottom - top).coerceAtLeast(2f)),
        )
        drawRect(
            color = selectionStroke,
            topLeft = Offset(left, top),
            size = Size((right - left).coerceAtLeast(2f), (bottom - top).coerceAtLeast(2f)),
            style = Stroke(width = 2.5.dp.toPx()),
        )
    }
}

private fun parcelBoundaryOpErrorMessage(
    ctx: android.content.Context,
    result: ParcelBoundaryOpResult,
): String = when (result) {
    ParcelBoundaryOpResult.Disconnected -> ctx.getString(UiComponentsR.string.shell_reconnecting_action_unavailable)
    ParcelBoundaryOpResult.InvalidBounds -> ctx.getString(FeatureWorldToolsR.string.settings_parcel_bounds_invalid)
    ParcelBoundaryOpResult.NotAuthorized -> ctx.getString(FeatureWorldToolsR.string.settings_parcel_bounds_unauthorized)
    is ParcelBoundaryOpResult.BlockedByRlva -> result.reason.formatLocalized(ctx)
    is ParcelBoundaryOpResult.Sent -> ""
}

@Composable
private fun ParcelBoundsStatusBanner(
    ctx: android.content.Context,
    rlvaLandEditBlockReason: app.linkpoint.core.model.SessionNoticeReason?,
    isConnected: Boolean,
    canDivideOrJoin: Boolean,
) {
    if (rlvaLandEditBlockReason != null) {
        ThemedInlineStatusBanner(
            message = rlvaLandEditBlockReason.formatLocalized(ctx),
            tone = StatusBadgeTone.WARNING,
            icon = null,
            liveRegionMode = null,
            modifier = Modifier.testTag("parcel_bounds_rlva_lock_notice"),
        )
    } else if (isConnected && !canDivideOrJoin) {
        ThemedInlineStatusBanner(
            message = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_unauthorized),
            tone = StatusBadgeTone.NEUTRAL,
            icon = null,
            liveRegionMode = null,
            modifier = Modifier.testTag("parcel_bounds_unauthorized_notice"),
        )
    }
}

@Composable
private fun ParcelBoundaryActionButtons(
    actionsEnabled: Boolean,
    inFlightAction: ParcelBoundaryAction?,
    onSubdivide: () -> Unit,
    onJoin: () -> Unit,
) {
    AdaptiveActionButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { itemModifier ->
        ThemedButton(
            onClick = onSubdivide,
            enabled = actionsEnabled,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_subdivide_btn"),
        ) {
            if (inFlightAction == ParcelBoundaryAction.SUBDIVIDE) {
                CrystalLoader(
                    modifier = Modifier.size(16.dp).testTag("parcel_subdivide_progress"),
                    variant = CrystalLoaderVariant.Inline,
                    bounded = true,
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            }
            Text(stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_subdivide))
        }
        ThemedButton(
            onClick = onJoin,
            enabled = actionsEnabled,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_join_btn"),
        ) {
            if (inFlightAction == ParcelBoundaryAction.JOIN) {
                CrystalLoader(
                    modifier = Modifier.size(16.dp).testTag("parcel_join_progress"),
                    variant = CrystalLoaderVariant.Inline,
                    bounded = true,
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            }
            Text(stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_join))
        }
    }
}

@Composable
private fun ParcelBoundsNorthBadge(
    cs: androidx.compose.material3.ColorScheme,
    modifier: Modifier = Modifier,
) {
    val northBadgeStyle = resolveParcelNorthBadgeStyle(
        colorScheme = cs,
        look = LocalLinkpointLook.current,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        useDefaultBorder = northBadgeStyle.useDefaultBorder,
        modifier = modifier.padding(LocalLinkpointDensity.current.compactSpacing),
        shape = northBadgeStyle.shape,
        containerColor = northBadgeStyle.containerColor,
    ) {
        Text(
            text = stringResource(FeatureWorldToolsR.string.world_map_mini_north),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = cs.inverseOnSurface,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
        )
    }
}

@Composable
private fun ParcelBoundsLegendRow(
    cs: androidx.compose.material3.ColorScheme,
) {
    ThemedFlowActionRow(
        modifier = Modifier.testTag("parcel_bounds_legend_row"),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing,
        verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        ParcelLegendDot(color = cs.primary, label = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_legend_self))
        ParcelLegendDot(color = cs.tertiary, label = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_legend_group))
        ParcelLegendDot(color = cs.secondary, label = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_legend_other))
        ParcelLegendDot(color = cs.error, label = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_legend_avatar))
    }
}

@Composable
private fun ParcelLegendDot(
    color: Color,
    label: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ParcelBoundsAvatarMarkerOverlay(
    agentPositionFlow: StateFlow<Vec3?>,
    viewWest: Float,
    viewSouth: Float,
    visibleSpan: Float,
    avatarHalo: Color,
    avatarColor: Color,
    modifier: Modifier = Modifier,
) {
    val agentPositionState = agentPositionFlow.collectAsStateWithLifecycle()
    Canvas(modifier = modifier) {
        val canvasW = size.width
        val canvasH = size.height
        if (canvasW <= 0f || canvasH <= 0f) return@Canvas
        val pos = agentPositionState.value ?: return@Canvas
        val avX = ((pos.x.coerceIn(0f, ParcelSelectionBounds.REGION_SIZE_METERS) - viewWest) / visibleSpan) * canvasW
        val avY = (1f - (pos.y.coerceIn(0f, ParcelSelectionBounds.REGION_SIZE_METERS) - viewSouth) / visibleSpan) * canvasH
        if (avX in -12f..(canvasW + 12f) && avY in -12f..(canvasH + 12f)) {
            drawCircle(color = avatarHalo, radius = 7.dp.toPx(), center = Offset(avX, avY))
            drawCircle(color = avatarColor, radius = 4.5.dp.toPx(), center = Offset(avX, avY))
        }
    }
}
