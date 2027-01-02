package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.env.Env
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.edgeDragGestureExclusion
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal enum class EepTextureSlot(
    val tagPrefix: String,
    @param:StringRes val labelRes: Int,
    val isWaterSlot: Boolean = false,
) {
    SUN("eep_tex_sun", FeatureWorldToolsR.string.world_eep_texture_sun_disc),
    MOON("eep_tex_moon", FeatureWorldToolsR.string.world_eep_texture_moon_disc),
    CLOUD("eep_tex_cloud", FeatureWorldToolsR.string.world_eep_texture_cloud_noise),
    BLOOM("eep_tex_bloom", FeatureWorldToolsR.string.world_eep_texture_bloom),
    RAINBOW("eep_tex_rainbow", FeatureWorldToolsR.string.world_eep_texture_rainbow),
    HALO("eep_tex_halo", FeatureWorldToolsR.string.world_eep_texture_halo),
    WATER_NORMAL("eep_tex_water_normal", FeatureWorldToolsR.string.world_eep_texture_water_normal, isWaterSlot = true),
    ;

    fun currentId(draft: EepDraftState): UUID? = when (this) {
        SUN -> draft.sunId
        MOON -> draft.moonId
        CLOUD -> draft.cloudId
        BLOOM -> draft.bloomId
        RAINBOW -> draft.rainbowId
        HALO -> draft.haloId
        WATER_NORMAL -> draft.waterNormalMap
    }

    fun isDefault(draft: EepDraftState): Boolean = when (this) {
        SUN -> draft.sunId == null
        MOON -> draft.moonId == Env.DEFAULT_MOON
        CLOUD -> draft.cloudId == Env.DEFAULT_CLOUD_NOISE
        BLOOM -> draft.bloomId == Env.DEFAULT_BLOOM
        RAINBOW -> draft.rainbowId == Env.DEFAULT_RAINBOW
        HALO -> draft.haloId == Env.DEFAULT_HALO
        WATER_NORMAL -> draft.waterNormalMap == Env.DEFAULT_WATER_NORMAL
    }

    fun applyTexture(draft: EepDraftState, assetId: UUID): EepDraftState = when (this) {
        SUN -> draft.copy(sunId = assetId).syncSkySliderEdit()
        MOON -> draft.copy(moonId = assetId).syncSkySliderEdit()
        CLOUD -> draft.copy(cloudId = assetId).syncSkySliderEdit()
        BLOOM -> draft.copy(bloomId = assetId).syncSkySliderEdit()
        RAINBOW -> draft.copy(rainbowId = assetId).syncSkySliderEdit()
        HALO -> draft.copy(haloId = assetId).syncSkySliderEdit()
        WATER_NORMAL -> draft.copy(waterNormalMap = assetId).syncWaterSliderEdit()
    }

    fun resetToDefault(draft: EepDraftState): EepDraftState = when (this) {
        SUN -> draft.copy(sunId = null).syncSkySliderEdit()
        MOON -> draft.copy(moonId = Env.DEFAULT_MOON).syncSkySliderEdit()
        CLOUD -> draft.copy(cloudId = Env.DEFAULT_CLOUD_NOISE).syncSkySliderEdit()
        BLOOM -> draft.copy(bloomId = Env.DEFAULT_BLOOM).syncSkySliderEdit()
        RAINBOW -> draft.copy(rainbowId = Env.DEFAULT_RAINBOW).syncSkySliderEdit()
        HALO -> draft.copy(haloId = Env.DEFAULT_HALO).syncSkySliderEdit()
        WATER_NORMAL -> draft.copy(waterNormalMap = Env.DEFAULT_WATER_NORMAL).syncWaterSliderEdit()
    }
}

/**
 * Horizontal scrollable 5-track EEP Day Cycle track selector (Water, Ground, Sky 2..4 with
 * altitude thresholds) matching the approved EEP Environment Studio mockup and enforcing
 * 48 dp minimum touch target height.
 */
@Composable
internal fun EepTrackSelectorStrip(
    draft: EepDraftState,
    onSelectTrack: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = listOf(
        stringResource(FeatureWorldToolsR.string.world_eep_track_water),
        stringResource(FeatureWorldToolsR.string.world_eep_track_ground),
        stringResource(FeatureWorldToolsR.string.world_eep_track_altitude_chip, 2, draft.trackAltitude2.roundToInt()),
        stringResource(FeatureWorldToolsR.string.world_eep_track_altitude_chip, 3, draft.trackAltitude3.roundToInt()),
        stringResource(FeatureWorldToolsR.string.world_eep_track_altitude_chip, 4, draft.trackAltitude4.roundToInt()),
    )
    ThemedSegmentedSelector(
        options = labels.mapIndexed { idx, label ->
            ThemedSegmentedOption(
                value = idx,
                label = label,
                testTag = "eep_track_$idx",
            )
        },
        selectedValue = draft.selectedTrack,
        onSelect = onSelectTrack,
        modifier = modifier,
        role = Role.Tab,
        scrollable = true,
        compact = true,
        minTouchTargetHeight = 48.dp,
        containerTestTag = "eep_track_selector",
    )
}

internal data class EepDayCycleTrackFill(
    val flatFillColor: Color?,
    val gradientStops: List<Color>,
)

internal fun resolveEepDayCycleTrackFill(
    colorScheme: ColorScheme,
    useFlatWireframeChrome: Boolean = false,
): EepDayCycleTrackFill = if (useFlatWireframeChrome) {
    val opaqueFill = colorScheme.surfaceContainerLowest.copy(alpha = 1f)
    EepDayCycleTrackFill(
        flatFillColor = opaqueFill,
        gradientStops = listOf(opaqueFill, opaqueFill),
    )
} else {
    EepDayCycleTrackFill(
        flatFillColor = null,
        gradientStops = listOf(
            colorScheme.surfaceContainerLowest,
            colorScheme.surfaceContainerHighest,
            colorScheme.surfaceContainerLowest,
        ),
    )
}

/**
 * Interactive multi-keyframe horizontal timeline card with play/pause transport, time readout,
 * tappable & draggable diamond keyframe markers (up to 20 per track), playhead indicator,
 * time axis ticks, and Add Key / Load Asset / Delete buttons.
 */
@Composable
internal fun EepDayCycleTimelineCard(
    draft: EepDraftState,
    isPlaying: Boolean,
    working: Boolean,
    envLockedByRlva: Boolean,
    onTogglePlay: () -> Unit,
    onScrub: (Float) -> Unit,
    onSelectKeyframe: (Int) -> Unit,
    onMoveKeyframe: (index: Int, newFraction: Float) -> Unit,
    onAddKeyframe: () -> Unit,
    onLoadAssetToKeyframe: () -> Unit,
    onDeleteKeyframe: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val fractions = draft.trackKeyframeFractions(draft.selectedTrack)
    val selectedIdx = draft.selectedKeyframeIndex
    val timeReadout = formatTimelineReadout(draft.timeOfDayFraction)

    ThemedSurface(
        containerColor = cs.surfaceContainerLow,
        shape = look.tileShape,
        modifier = modifier
            .fillMaxWidth()
            .testTag("eep_day_timeline"),
    ) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedIconButton(
                    onClick = onTogglePlay,
                    enabled = !working && !envLockedByRlva,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("eep_day_play_pause"),
                ) {
                    Icon(
                        imageVector = if (isPlaying) LinkpointIcons.Media.Pause else LinkpointIcons.Media.Play,
                        contentDescription = stringResource(
                            if (isPlaying) {
                                FeatureWorldToolsR.string.world_eep_action_pause_cycle
                            } else {
                                FeatureWorldToolsR.string.world_eep_action_play_cycle
                            },
                        ),
                        tint = if (!working && !envLockedByRlva) cs.primary else cs.onSurfaceVariant,
                    )
                }
                Text(
                    text = timeReadout,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("eep_day_time_readout"),
                )
            }

            // Interactive gradient keyframe track with draggable diamond markers + playhead
            var trackWidthPx by remember { mutableFloatStateOf(1f) }
            var draggingKeyframeIdx by remember(draft.selectedTrack) { mutableIntStateOf(-1) }

            val timelineDescription = stringResource(
                FeatureWorldToolsR.string.world_eep_keyframe_content_description,
                timeReadout,
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .edgeDragGestureExclusion()
                    .semantics { contentDescription = timelineDescription }
                    .onSizeChanged { trackWidthPx = it.width.coerceAtLeast(1).toFloat() }
                    .linkpointDpadCapture(
                        shape = look.tileShape,
                        onCapturedKeyEvent = { event ->
                            when (classifyKeypadCanvasActionKey(event.key, event.type)) {
                                KeypadCanvasAction.PRIMARY_ACTIVATE -> {
                                    onTogglePlay()
                                    return@linkpointDpadCapture true
                                }

                                KeypadCanvasAction.PREVIOUS_ITEM -> {
                                    if (fractions.isEmpty()) return@linkpointDpadCapture false
                                    val prevIdx = if (selectedIdx in fractions.indices) {
                                        (selectedIdx - 1 + fractions.size) % fractions.size
                                    } else {
                                        fractions.lastIndex
                                    }
                                    onSelectKeyframe(prevIdx)
                                    return@linkpointDpadCapture true
                                }

                                KeypadCanvasAction.NEXT_ITEM -> {
                                    if (fractions.isEmpty()) return@linkpointDpadCapture false
                                    val nextIdx = if (selectedIdx in fractions.indices) {
                                        (selectedIdx + 1) % fractions.size
                                    } else {
                                        0
                                    }
                                    onSelectKeyframe(nextIdx)
                                    return@linkpointDpadCapture true
                                }

                                KeypadCanvasAction.NUDGE_BACKWARD -> {
                                    if (selectedIdx !in fractions.indices) return@linkpointDpadCapture false
                                    val nudged = (fractions[selectedIdx] - 0.02f).coerceIn(0f, 1f)
                                    onMoveKeyframe(selectedIdx, nudged)
                                    return@linkpointDpadCapture true
                                }

                                KeypadCanvasAction.NUDGE_FORWARD -> {
                                    if (selectedIdx !in fractions.indices) return@linkpointDpadCapture false
                                    val nudged = (fractions[selectedIdx] + 0.02f).coerceIn(0f, 1f)
                                    onMoveKeyframe(selectedIdx, nudged)
                                    return@linkpointDpadCapture true
                                }

                                null -> Unit
                            }
                            if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                            when (event.key) {
                                Key.DirectionLeft -> {
                                    onScrub((draft.timeOfDayFraction - 0.02f).coerceIn(0f, 1f))
                                    true
                                }

                                Key.DirectionRight -> {
                                    onScrub((draft.timeOfDayFraction + 0.02f).coerceIn(0f, 1f))
                                    true
                                }

                                Key.DirectionUp -> {
                                    if (fractions.isEmpty()) {
                                        false
                                    } else {
                                        val prevIdx = if (selectedIdx in fractions.indices) {
                                            (selectedIdx - 1 + fractions.size) % fractions.size
                                        } else {
                                            fractions.lastIndex
                                        }
                                        onSelectKeyframe(prevIdx)
                                        true
                                    }
                                }

                                Key.DirectionDown -> {
                                    if (fractions.isEmpty()) {
                                        false
                                    } else {
                                        val nextIdx = if (selectedIdx in fractions.indices) {
                                            (selectedIdx + 1) % fractions.size
                                        } else {
                                            0
                                        }
                                        onSelectKeyframe(nextIdx)
                                        true
                                    }
                                }

                                else -> false
                            }
                        },
                    )
                    .pointerInput(fractions, draft.selectedTrack) {
                        detectTapGestures { offset ->
                            val tappedFrac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                            val hitIdx = fractions.withIndex()
                                .minByOrNull { abs(it.value - tappedFrac) }
                                ?.takeIf { abs(it.value - tappedFrac) <= 0.06f }
                                ?.index
                            if (hitIdx != null) {
                                onSelectKeyframe(hitIdx)
                            } else {
                                onScrub(tappedFrac)
                            }
                        }
                    }
                    .pointerInput(fractions, draft.selectedTrack) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val frac = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                                draggingKeyframeIdx = fractions.withIndex()
                                    .minByOrNull { abs(it.value - frac) }
                                    ?.takeIf { abs(it.value - frac) <= 0.07f }
                                    ?.index ?: -1
                            },
                            onDragEnd = { draggingKeyframeIdx = -1 },
                            onDragCancel = { draggingKeyframeIdx = -1 },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val frac = (change.position.x / trackWidthPx).coerceIn(0f, 1f)
                                if (draggingKeyframeIdx in fractions.indices) {
                                    onMoveKeyframe(draggingKeyframeIdx, frac)
                                } else {
                                    onScrub(frac)
                                }
                            },
                        )
                    }
                    .testTag("eep_day_timeline_track"),
            ) {
                val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
                val trackFill = resolveEepDayCycleTrackFill(
                    colorScheme = cs,
                    useFlatWireframeChrome = useFlatWireframeChrome,
                )
                val trackBorderColor = look.wireframeInactiveBorderColor(cs)
                val trackBorderWidth = resolveThemedCanvasStrokeWidth(look, 1.dp)
                val playheadStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.dp)
                val selectedKeyframeStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.dp)
                val unselectedKeyframeStrokeWidth = resolveThemedCanvasStrokeWidth(look, 1.2.dp)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    val barHeight = 16.dp.toPx()
                    val barTop = (size.height - barHeight) / 2f
                    if (trackFill.flatFillColor != null) {
                        drawRect(
                            color = trackFill.flatFillColor,
                            topLeft = Offset(0f, barTop),
                            size = Size(size.width, barHeight),
                        )
                    } else {
                        val trackBrush = Brush.horizontalGradient(
                            colors = trackFill.gradientStops,
                        )
                        drawRect(
                            brush = trackBrush,
                            topLeft = Offset(0f, barTop),
                            size = Size(size.width, barHeight),
                        )
                    }
                    drawRect(
                        color = trackBorderColor,
                        topLeft = Offset(0f, barTop),
                        size = Size(size.width, barHeight),
                        style = Stroke(width = trackBorderWidth.toPx()),
                    )

                    // Playhead line + dot
                    val playX = (draft.timeOfDayFraction.coerceIn(0f, 1f) * size.width)
                        .coerceIn(2.dp.toPx(), size.width - 2.dp.toPx())
                    drawLine(
                        color = cs.primary,
                        start = Offset(playX, barTop - 6.dp.toPx()),
                        end = Offset(playX, barTop + barHeight + 6.dp.toPx()),
                        strokeWidth = playheadStrokeWidth.toPx(),
                    )
                    drawCircle(
                        color = cs.primary,
                        radius = 4.dp.toPx(),
                        center = Offset(playX, barTop - 6.dp.toPx()),
                    )

                    // Diamond keyframe markers
                    val centerY = size.height / 2f
                    val selectedStrokePx = selectedKeyframeStrokeWidth.toPx()
                    val unselectedStrokePx = unselectedKeyframeStrokeWidth.toPx()
                    fractions.forEachIndexed { idx, frac ->
                        val cx = (frac.coerceIn(0f, 1f) * size.width)
                            .coerceIn(8.dp.toPx(), size.width - 8.dp.toPx())
                        val isSel = idx == selectedIdx
                        val half = if (isSel) 8.dp.toPx() else 6.5.dp.toPx()
                        val diamond = Path().apply {
                            moveTo(cx, centerY - half)
                            lineTo(cx + half, centerY)
                            lineTo(cx, centerY + half)
                            lineTo(cx - half, centerY)
                            close()
                        }
                        drawPath(
                            path = diamond,
                            color = if (isSel) cs.primaryContainer else cs.surfaceContainerHigh,
                        )
                        drawPath(
                            path = diamond,
                            color = if (isSel) cs.onPrimaryContainer else cs.outline,
                            style = Stroke(width = if (isSel) selectedStrokePx else unselectedStrokePx),
                        )
                    }
                }
            }

            // Time axis labels
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val isCompact = isCompactActionBarSpace(
                    maxWidth = maxWidth,
                    fontScale = currentEffectiveFontScale(),
                )
                val ticks = if (isCompact) {
                    listOf("00:00", "12:00", "24:00")
                } else {
                    listOf("00:00", "06:00", "12:00", "18:00", "24:00")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ticks.forEach { tick ->
                        Text(
                            text = tick,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (fractions.isEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_eep_keyframe_empty_track),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("eep_empty_track_hint"),
                )
            }

            // Add Key / Load Asset / Delete buttons (min 48 dp touch height)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedButton(
                    onClick = onAddKeyframe,
                    enabled = !working && draft.canAddKeyframeOnSelectedTrack(),
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_keyframe_add"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_eep_action_add_key),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onLoadAssetToKeyframe,
                    enabled = !working && !envLockedByRlva,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_keyframe_load"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_eep_action_load_asset),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onDeleteKeyframe,
                    enabled = !working && draft.canDeleteSelectedKeyframe(),
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_keyframe_delete"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_eep_action_delete_key),
                        color = if (draft.canDeleteSelectedKeyframe()) cs.error else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

internal fun formatTimelineReadout(fraction: Float): String {
    val clamped = fraction.coerceIn(0f, 1f)
    val totalMinutes = (clamped * 24f * 60f).roundToInt() % (24 * 60)
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    val pct = (clamped * 100f).roundToInt()
    return LocaleFormatters.format("%02d:%02d (%d%%)", h, m, pct)
}
