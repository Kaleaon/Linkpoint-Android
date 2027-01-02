package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FloorplanDocument
import app.linkpoint.core.scene.FloorplanEditorTool
import app.linkpoint.core.scene.FloorplanOpeningKind
import app.linkpoint.core.scene.FloorplanPoint
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.edgeDragGestureExclusion
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasMaxHeight
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.viewportBoundedHeightIn
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

private const val DEFAULT_PIXELS_PER_METER = 22f
private const val MIN_PIXELS_PER_METER = 6f
private const val MAX_PIXELS_PER_METER = 96f
private const val FLOORPLAN_CANVAS_COMPACT_HEIGHT_FRACTION = 0.45f
private val FLOORPLAN_CANVAS_COMPACT_MIN_HEIGHT = 140.dp
private val FLOORPLAN_CANVAS_PORTRAIT_MIN_HEIGHT = 260.dp
private val FLOORPLAN_CANVAS_PORTRAIT_MAX_HEIGHT = 320.dp

/**
 * Interactive 2D touch-first architectural floorplan canvas with pan, pinch-zoom, meter grid
 * aligned to [BuildGridSettings], snapped wall drawing, opening indicators, and dimension labels.
 */
@Composable
fun FloorplanCanvas(
    document: FloorplanDocument,
    activeTool: FloorplanEditorTool,
    gridSettings: BuildGridSettings,
    chainAnchor: FloorplanPoint?,
    onCanvasTapMeters: (FloorplanPoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)

    var pixelsPerMeter by rememberSaveable { mutableFloatStateOf(DEFAULT_PIXELS_PER_METER) }
    var panOffsetPx by rememberSaveable(stateSaver = FloorplanOffsetSaver) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var isCanvasCaptured by remember { mutableStateOf(false) }

    val latestTool by rememberUpdatedState(activeTool)
    val latestOnTap by rememberUpdatedState(onCanvasTapMeters)
    val currentPerformUiAudio by rememberUpdatedState(LocalUiAudioFeedback.current)

    val gridStepMeters = gridSettings.effectiveLinearStepMeters.coerceIn(0.1f, 5f)
    val gridStepLabel = LocaleFormatters.formatTrimmedDecimal(gridStepMeters.toDouble(), maxDecimals = 2)
    val canvasCd = viewerStringResource(
        "world_build_floorplan_canvas_cd",
        "2D floorplan drawing canvas",
    )
    val activeToolLabel = when (activeTool) {
        FloorplanEditorTool.DRAW_WALL -> viewerStringResource("world_build_floorplan_tool_wall", "Wall")
        FloorplanEditorTool.ADD_DOORWAY -> viewerStringResource("world_build_floorplan_tool_door", "Doorway")
        FloorplanEditorTool.ADD_WINDOW -> viewerStringResource("world_build_floorplan_tool_window", "Window")
        FloorplanEditorTool.ERASE -> viewerStringResource("world_build_floorplan_tool_erase", "Erase")
        FloorplanEditorTool.PAN -> viewerStringResource("world_build_floorplan_tool_pan", "Pan")
    }
    val wallCount = document.walls.size
    val canvasState = viewerPluralStringResource(
        "world_build_floorplan_canvas_state",
        "%1\$s tool, %2\$d wall, grid %3\$sm",
        "%1\$s tool, %2\$d walls, grid %3\$sm",
        wallCount,
        activeToolLabel,
        wallCount,
        gridStepLabel,
    )

    val surfaceColor = cs.surfaceContainerLowest
    val minorGridColor = cs.surfaceContainerHigh
    val majorGridColor = look.wireframeInactiveBorderColor(cs)
    val axisColor = cs.primary
    val slabFillColor = cs.surfaceContainerLow
    val wallColor = cs.onSurface
    val vertexColor = cs.primary
    val anchorColor = cs.tertiary
    val doorColor = cs.tertiary
    val windowColor = cs.secondary
    val drawMetrics = rememberFloorplanCanvasDrawMetrics(look)
    val baseLabelStyle = MaterialTheme.typography.labelSmall
    val labelStyle = remember(baseLabelStyle, cs.onSurfaceVariant) {
        baseLabelStyle.copy(color = cs.onSurfaceVariant)
    }
    val wallLengthLabels = remember(document.walls, activeLocale, labelStyle, textMeasurer) {
        val measuredByLabel = HashMap<String, TextLayoutResult>()
        document.walls.map { wall ->
            val len = wall.lengthMeters
            if (len >= 0.05f) {
                val label = "${LocaleFormatters.formatTrimmedDecimal(len.toDouble(), maxDecimals = 1, locale = activeLocale)}m"
                measuredByLabel.getOrPut(label) {
                    textMeasurer.measure(label, style = labelStyle)
                }
            } else {
                null
            }
        }
    }

    val ambientLayout = LocalWindowLayoutClass.current
    val effectiveWindowHeightDp = if (ambientLayout != WindowLayoutClass.DEFAULT) {
        ambientLayout.heightDp.dp
    } else {
        currentLinkpointWindowClass().heightDp.dp
    }
    val compactCanvasMaxHeight = resolveViewportBoundedCanvasMaxHeight(
        windowHeightDp = effectiveWindowHeightDp,
        compactHeightFraction = FLOORPLAN_CANVAS_COMPACT_HEIGHT_FRACTION,
        minHeight = FLOORPLAN_CANVAS_COMPACT_MIN_HEIGHT,
    )

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .viewportBoundedHeightIn(
                availableMaxHeight = compactCanvasMaxHeight,
                minHeight = FLOORPLAN_CANVAS_PORTRAIT_MIN_HEIGHT,
                maxHeight = FLOORPLAN_CANVAS_PORTRAIT_MAX_HEIGHT,
            )
            .testTag("floorplan_canvas"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(surfaceColor)
                .clipToBounds()
                .onSizeChanged { canvasSize = it },
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .edgeDragGestureExclusion()
                    .linkpointDpadCapture(
                        shape = LocalLinkpointLook.current.cardShape,
                        baseStateDescription = canvasState,
                        onCaptureChanged = { isCanvasCaptured = it },
                        onCapturedKeyEvent = { event ->
                            when (classifyKeypadZoomKey(event.key, event.type)) {
                                KeypadZoomAction.ZOOM_IN -> {
                                    pixelsPerMeter = (pixelsPerMeter * 1.25f)
                                        .coerceIn(MIN_PIXELS_PER_METER, MAX_PIXELS_PER_METER)
                                    return@linkpointDpadCapture true
                                }

                                KeypadZoomAction.ZOOM_OUT -> {
                                    pixelsPerMeter = (pixelsPerMeter / 1.25f)
                                        .coerceIn(MIN_PIXELS_PER_METER, MAX_PIXELS_PER_METER)
                                    return@linkpointDpadCapture true
                                }

                                null -> Unit
                            }
                            if (classifyKeypadCanvasActionKey(event.key, event.type) == KeypadCanvasAction.PRIMARY_ACTIVATE) {
                                return@linkpointDpadCapture if (latestTool != FloorplanEditorTool.PAN) {
                                    val metersX = -panOffsetPx.x / pixelsPerMeter
                                    val metersY = panOffsetPx.y / pixelsPerMeter
                                    latestOnTap(FloorplanPoint(metersX, metersY))
                                    true
                                } else {
                                    false
                                }
                            }
                            if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                            val panStepPx = pixelsPerMeter * gridStepMeters
                            when (event.key) {
                                Key.DirectionUp -> {
                                    panOffsetPx += Offset(0f, panStepPx)
                                    true
                                }

                                Key.DirectionDown -> {
                                    panOffsetPx += Offset(0f, -panStepPx)
                                    true
                                }

                                Key.DirectionLeft -> {
                                    panOffsetPx += Offset(panStepPx, 0f)
                                    true
                                }

                                Key.DirectionRight -> {
                                    panOffsetPx += Offset(-panStepPx, 0f)
                                    true
                                }

                                Key.Zero, Key.R -> {
                                    pixelsPerMeter = DEFAULT_PIXELS_PER_METER
                                    panOffsetPx = Offset.Zero
                                    true
                                }

                                else -> false
                            }
                        },
                    )
                    .semantics {
                        contentDescription = canvasCd
                        stateDescription = canvasState
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val isZooming = zoom != 1f
                            if (isZooming || latestTool == FloorplanEditorTool.PAN) {
                                val updated = applyFloorplanTransformGesture(
                                    currentPixelsPerMeter = pixelsPerMeter,
                                    currentPanOffsetPx = panOffsetPx,
                                    canvasSize = canvasSize,
                                    centroid = centroid,
                                    pan = pan,
                                    zoom = zoom,
                                )
                                pixelsPerMeter = updated.pixelsPerMeter
                                panOffsetPx = updated.panOffsetPx
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { tapOffset ->
                            if (latestTool == FloorplanEditorTool.PAN) return@detectTapGestures
                            if (canvasSize.width <= 0 || canvasSize.height <= 0) return@detectTapGestures
                            val centerX = canvasSize.width * 0.5f + panOffsetPx.x
                            val centerY = canvasSize.height * 0.5f + panOffsetPx.y
                            val metersX = (tapOffset.x - centerX) / pixelsPerMeter
                            val metersY = (centerY - tapOffset.y) / pixelsPerMeter
                            currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                            latestOnTap(FloorplanPoint(metersX, metersY))
                        }
                    },
            ) {
                val originX = size.width * 0.5f + panOffsetPx.x
                val originY = size.height * 0.5f + panOffsetPx.y

                fun toScreen(pt: FloorplanPoint): Offset = Offset(
                    x = originX + pt.x * pixelsPerMeter,
                    y = originY - pt.y * pixelsPerMeter,
                )

                // 1. Meter grid lines.
                val minMeterX = floor((-originX) / pixelsPerMeter / gridStepMeters).toInt()
                val maxMeterX = ceil((size.width - originX) / pixelsPerMeter / gridStepMeters).toInt()
                val minMeterY = floor((originY - size.height) / pixelsPerMeter / gridStepMeters).toInt()
                val maxMeterY = ceil(originY / pixelsPerMeter / gridStepMeters).toInt()

                val drawMinor = gridStepMeters * pixelsPerMeter >= 10f
                for (ix in minMeterX..maxMeterX) {
                    val mx = ix * gridStepMeters
                    val isMajor = abs(mx - round(mx)) < 0.001f
                    if (!isMajor && !drawMinor) continue
                    val sx = originX + mx * pixelsPerMeter
                    drawLine(
                        color = if (ix == 0) {
                            axisColor
                        } else if (isMajor) {
                            majorGridColor
                        } else {
                            minorGridColor
                        },
                        start = Offset(sx, 0f),
                        end = Offset(sx, size.height),
                        strokeWidth = if (ix == 0) drawMetrics.axisStrokePx else drawMetrics.gridStrokePx,
                    )
                }
                for (iy in minMeterY..maxMeterY) {
                    val my = iy * gridStepMeters
                    val isMajor = abs(my - round(my)) < 0.001f
                    if (!isMajor && !drawMinor) continue
                    val sy = originY - my * pixelsPerMeter
                    drawLine(
                        color = if (iy == 0) {
                            axisColor
                        } else if (isMajor) {
                            majorGridColor
                        } else {
                            minorGridColor
                        },
                        start = Offset(0f, sy),
                        end = Offset(size.width, sy),
                        strokeWidth = if (iy == 0) drawMetrics.axisStrokePx else drawMetrics.gridStrokePx,
                    )
                }

                // 2. Floor slab footprint preview.
                if (document.slabs.includeFloor && document.walls.isNotEmpty()) {
                    var minX = Float.POSITIVE_INFINITY
                    var maxX = Float.NEGATIVE_INFINITY
                    var minY = Float.POSITIVE_INFINITY
                    var maxY = Float.NEGATIVE_INFINITY
                    for (w in document.walls) {
                        minX = min(minX, min(w.start.x, w.end.x))
                        maxX = max(maxX, max(w.start.x, w.end.x))
                        minY = min(minY, min(w.start.y, w.end.y))
                        maxY = max(maxY, max(w.start.y, w.end.y))
                    }
                    val topLeft = toScreen(FloorplanPoint(minX, maxY))
                    val bottomRight = toScreen(FloorplanPoint(maxX, minY))
                    drawRect(
                        color = slabFillColor,
                        topLeft = topLeft,
                        size = Size(
                            width = (bottomRight.x - topLeft.x).coerceAtLeast(1f),
                            height = (bottomRight.y - topLeft.y).coerceAtLeast(1f),
                        ),
                    )
                }

                // 3. Walls, openings, vertices, and dimension labels.
                for (wallIndex in document.walls.indices) {
                    val wall = document.walls[wallIndex]
                    val pStart = toScreen(wall.start)
                    val pEnd = toScreen(wall.end)
                    val thicknessPx = ((wall.thicknessMeters ?: document.defaultWallThicknessMeters) * pixelsPerMeter)
                        .coerceIn(4f, 18f)

                    drawLine(
                        color = wallColor,
                        start = pStart,
                        end = pEnd,
                        strokeWidth = thicknessPx,
                        cap = StrokeCap.Square,
                    )

                    val len = wall.lengthMeters
                    if (len >= 0.05f) {
                        val dirX = (wall.end.x - wall.start.x) / len
                        val dirY = (wall.end.y - wall.start.y) / len

                        for (opening in wall.openings) {
                            val halfW = opening.widthMeters * 0.5f
                            val oStartDist = (opening.offsetMeters - halfW).coerceIn(0f, len)
                            val oEndDist = (opening.offsetMeters + halfW).coerceIn(0f, len)
                            val oStart = toScreen(
                                FloorplanPoint(
                                    wall.start.x + dirX * oStartDist,
                                    wall.start.y + dirY * oStartDist,
                                ),
                            )
                            val oEnd = toScreen(
                                FloorplanPoint(
                                    wall.start.x + dirX * oEndDist,
                                    wall.start.y + dirY * oEndDist,
                                ),
                            )
                            drawLine(
                                color = surfaceColor,
                                start = oStart,
                                end = oEnd,
                                strokeWidth = thicknessPx + drawMetrics.openingCutoutMarginPx,
                                cap = StrokeCap.Butt,
                            )
                            val accentColor = when (opening.kind) {
                                FloorplanOpeningKind.DOORWAY -> doorColor
                                FloorplanOpeningKind.WINDOW -> windowColor
                            }
                            drawLine(
                                color = accentColor,
                                start = oStart,
                                end = oEnd,
                                strokeWidth = if (opening.kind == FloorplanOpeningKind.WINDOW) {
                                    drawMetrics.windowStrokePx
                                } else {
                                    drawMetrics.doorwayStrokePx
                                },
                                cap = StrokeCap.Round,
                            )
                        }

                        val screenLen = hypot(pEnd.x - pStart.x, pEnd.y - pStart.y)
                        val measured = wallLengthLabels[wallIndex]
                        if (screenLen >= 28f && measured != null) {
                            val midX = (pStart.x + pEnd.x) * 0.5f - measured.size.width * 0.5f
                            val midY = (pStart.y + pEnd.y) * 0.5f - measured.size.height - 4f
                            if (midX in 0f..(size.width - measured.size.width) &&
                                midY in 0f..(size.height - measured.size.height)
                            ) {
                                drawText(
                                    textLayoutResult = measured,
                                    topLeft = Offset(midX, midY),
                                )
                            }
                        }
                    }

                    drawCircle(color = vertexColor, radius = 4.5f, center = pStart)
                    drawCircle(color = vertexColor, radius = 4.5f, center = pEnd)
                }

                // 4. Active wall chain anchor highlight.
                if (chainAnchor != null) {
                    val anchorScreen = toScreen(chainAnchor)
                    drawCircle(
                        color = anchorColor,
                        radius = 8f,
                        center = anchorScreen,
                        style = drawMetrics.chainAnchorStroke,
                    )
                    drawCircle(
                        color = anchorColor,
                        radius = 3.5f,
                        center = anchorScreen,
                    )
                }

                // 5. High-contrast center reticle crosshair while D-pad capture is active.
                if (isCanvasCaptured) {
                    val reticleCenter = Offset(size.width * 0.5f, size.height * 0.5f)
                    drawLine(
                        color = surfaceColor,
                        start = Offset(reticleCenter.x - drawMetrics.reticleArmLengthPx, reticleCenter.y),
                        end = Offset(reticleCenter.x + drawMetrics.reticleArmLengthPx, reticleCenter.y),
                        strokeWidth = drawMetrics.reticleHaloStrokePx,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = surfaceColor,
                        start = Offset(reticleCenter.x, reticleCenter.y - drawMetrics.reticleArmLengthPx),
                        end = Offset(reticleCenter.x, reticleCenter.y + drawMetrics.reticleArmLengthPx),
                        strokeWidth = drawMetrics.reticleHaloStrokePx,
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = surfaceColor,
                        radius = drawMetrics.reticleRingRadiusPx,
                        center = reticleCenter,
                        style = drawMetrics.reticleHaloStroke,
                    )
                    drawLine(
                        color = anchorColor,
                        start = Offset(reticleCenter.x - drawMetrics.reticleArmLengthPx, reticleCenter.y),
                        end = Offset(reticleCenter.x + drawMetrics.reticleArmLengthPx, reticleCenter.y),
                        strokeWidth = drawMetrics.reticleStrokePx,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = anchorColor,
                        start = Offset(reticleCenter.x, reticleCenter.y - drawMetrics.reticleArmLengthPx),
                        end = Offset(reticleCenter.x, reticleCenter.y + drawMetrics.reticleArmLengthPx),
                        strokeWidth = drawMetrics.reticleStrokePx,
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = anchorColor,
                        radius = drawMetrics.reticleRingRadiusPx,
                        center = reticleCenter,
                        style = drawMetrics.reticleStroke,
                    )
                }
            }

            // Top-left grid step badge.
            val badgeCs = MaterialTheme.colorScheme
            val gridLabel = viewerStringResource(
                "world_build_floorplan_grid_badge",
                "Grid %1\$sm",
                gridStepLabel,
            )
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                containerColor = badgeCs.surfaceContainerHigh,
                contentColor = badgeCs.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(density.listSpacing)
                    .testTag("floorplan_grid_badge"),
            ) {
                Text(
                    text = gridLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(density.listSpacing),
                )
            }

            // Bottom-right zoom & reset controls with 48dp minimum touch targets.
            FloorplanViewportControls(
                onZoomOut = {
                    pixelsPerMeter = (pixelsPerMeter / 1.25f)
                        .coerceIn(MIN_PIXELS_PER_METER, MAX_PIXELS_PER_METER)
                },
                onZoomIn = {
                    pixelsPerMeter = (pixelsPerMeter * 1.25f)
                        .coerceIn(MIN_PIXELS_PER_METER, MAX_PIXELS_PER_METER)
                },
                onResetView = {
                    pixelsPerMeter = DEFAULT_PIXELS_PER_METER
                    panOffsetPx = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(density.listSpacing),
            )
        }
    }
}

@Composable
private fun rememberFloorplanCanvasDrawMetrics(look: ResolvedLook): FloorplanCanvasDrawMetrics {
    val localDensity = LocalDensity.current
    val gridStrokeWidth = resolveThemedCanvasStrokeWidth(look, 1.dp)
    val axisStrokeWidth = resolveThemedCanvasStrokeWidth(look, 1.5.dp)
    val doorwayStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.5.dp)
    val windowStrokeWidth = resolveThemedCanvasStrokeWidth(look, 4.dp)
    val chainAnchorStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.5.dp)
    val reticleStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.dp)
    val reticleHaloStrokeWidth = reticleStrokeWidth + 2.dp
    return remember(
        localDensity,
        gridStrokeWidth,
        axisStrokeWidth,
        doorwayStrokeWidth,
        windowStrokeWidth,
        chainAnchorStrokeWidth,
        reticleStrokeWidth,
        reticleHaloStrokeWidth,
    ) {
        with(localDensity) {
            val reticleHaloStrokePx = reticleHaloStrokeWidth.toPx()
            val reticleStrokePx = reticleStrokeWidth.toPx()
            FloorplanCanvasDrawMetrics(
                gridStrokePx = gridStrokeWidth.toPx(),
                axisStrokePx = axisStrokeWidth.toPx(),
                openingCutoutMarginPx = 2.dp.toPx(),
                doorwayStrokePx = doorwayStrokeWidth.toPx(),
                windowStrokePx = windowStrokeWidth.toPx(),
                chainAnchorStroke = Stroke(width = chainAnchorStrokeWidth.toPx()),
                reticleArmLengthPx = 12.dp.toPx(),
                reticleRingRadiusPx = 5.dp.toPx(),
                reticleHaloStrokePx = reticleHaloStrokePx,
                reticleStrokePx = reticleStrokePx,
                reticleHaloStroke = Stroke(width = reticleHaloStrokePx),
                reticleStroke = Stroke(width = reticleStrokePx),
            )
        }
    }
}

private data class FloorplanCanvasDrawMetrics(
    val gridStrokePx: Float,
    val axisStrokePx: Float,
    val openingCutoutMarginPx: Float,
    val doorwayStrokePx: Float,
    val windowStrokePx: Float,
    val chainAnchorStroke: Stroke,
    val reticleArmLengthPx: Float,
    val reticleRingRadiusPx: Float,
    val reticleHaloStrokePx: Float,
    val reticleStrokePx: Float,
    val reticleHaloStroke: Stroke,
    val reticleStroke: Stroke,
)

@Composable
private fun FloorplanViewportControls(
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit,
    onResetView: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedFlowActionRow(
        horizontalSpacing = density.listSpacing,
        verticalSpacing = density.listSpacing,
        modifier = modifier,
    ) {
        ThemedChip(
            label = "-",
            icon = LinkpointIcons.Action.Decrease,
            contentDescription = viewerStringResource(
                "world_build_floorplan_zoom_out_cd",
                "Zoom out floorplan",
            ),
            onClick = onZoomOut,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("floorplan_zoom_out"),
        )
        ThemedChip(
            label = "+",
            icon = LinkpointIcons.Action.Add,
            contentDescription = viewerStringResource(
                "world_build_floorplan_zoom_in_cd",
                "Zoom in floorplan",
            ),
            onClick = onZoomIn,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("floorplan_zoom_in"),
        )
        ThemedChip(
            label = viewerStringResource("world_build_floorplan_reset_view", "Fit"),
            icon = LinkpointIcons.Action.Refresh,
            onClick = onResetView,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("floorplan_reset_view"),
        )
    }
}

private val FloorplanOffsetSaver: Saver<Offset, Any> = listSaver(
    save = { listOf(it.x, it.y) },
    restore = { saved ->
        if (saved.size >= 2 && saved[0].isFinite() && saved[1].isFinite()) {
            Offset(saved[0], saved[1])
        } else {
            Offset.Zero
        }
    },
)

internal data class FloorplanViewportTransform(
    val pixelsPerMeter: Float,
    val panOffsetPx: Offset,
)

internal fun applyFloorplanTransformGesture(
    currentPixelsPerMeter: Float,
    currentPanOffsetPx: Offset,
    canvasSize: IntSize,
    centroid: Offset,
    pan: Offset,
    zoom: Float,
    minPixelsPerMeter: Float = MIN_PIXELS_PER_METER,
    maxPixelsPerMeter: Float = MAX_PIXELS_PER_METER,
): FloorplanViewportTransform {
    val oldScale = currentPixelsPerMeter.coerceIn(minPixelsPerMeter, maxPixelsPerMeter)
    val safeZoom = if (zoom.isFinite() && zoom > 0f) zoom else 1f
    val newScale = (oldScale * safeZoom).coerceIn(minPixelsPerMeter, maxPixelsPerMeter)
    val effectiveZoom = newScale / oldScale
    val newPan = if (canvasSize.width > 0 && canvasSize.height > 0 && effectiveZoom != 1f) {
        val canvasCenter = Offset(canvasSize.width * 0.5f, canvasSize.height * 0.5f)
        val focalFromCenter = centroid - canvasCenter
        (focalFromCenter * (1f - effectiveZoom)) + (currentPanOffsetPx * effectiveZoom) + pan
    } else {
        currentPanOffsetPx + pan
    }
    return FloorplanViewportTransform(
        pixelsPerMeter = newScale,
        panOffsetPx = newPan,
    )
}
