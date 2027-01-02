package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.linkpoint.core.audio.SoundChunkPlan
import app.linkpoint.core.audio.StagedWavSoundChunk
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.currentScaledControlLabelMaxLines
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import java.util.Locale
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Multi-chunk export payload emitted by [MicSoundRecorderDialog] when the trimmed audio exceeds
 * Second Life's 30.0-second single-clip limit.
 */
data class SoundStudioMultiChunkExport(
    val baseName: String,
    val chunks: List<StagedWavSoundChunk>,
    val includeLslScript: Boolean,
    val lslScriptSource: String,
    val lslScriptName: String,
    val loopPlayback: Boolean,
)

internal fun formatStudioTimestamp(
    seconds: Float,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String {
    val safeSec = if (seconds.isFinite()) seconds.coerceAtLeast(0f) else 0f
    val mins = (safeSec / 60f).toInt()
    val remSec = safeSec - (mins * 60f)
    return LocaleFormatters.isolateLtr(
        LocaleFormatters.format("%d:%04.1f", mins, remSec, locale = locale),
        locale = locale,
    )
}

internal fun computeTrimStepFraction(
    totalDurationSec: Float,
    minSpanFraction: Float,
): Float {
    if (!totalDurationSec.isFinite() || totalDurationSec <= 0f) return 0.05f
    val floorStep = maxOf(minSpanFraction, 0.02f).coerceAtMost(0.5f)
    return (0.25f / totalDurationSec).coerceIn(floorStep, 0.5f)
}

internal fun clampTrimStartFraction(
    target: Float,
    trimEndFraction: Float,
    minSpanFraction: Float,
): Float {
    val maxStart = (trimEndFraction - minSpanFraction).coerceAtLeast(0f)
    if (!target.isFinite()) return 0f
    return target.coerceIn(0f, maxStart)
}

internal fun clampTrimEndFraction(
    target: Float,
    trimStartFraction: Float,
    minSpanFraction: Float,
): Float {
    val minEnd = (trimStartFraction + minSpanFraction).coerceAtMost(1f)
    if (!target.isFinite()) return 1f
    return target.coerceIn(minEnd, 1f)
}

@Composable
internal fun SoundStudioWaveformScrubber(
    waveformPeaks: FloatArray,
    totalDurationSec: Float,
    trimStartFraction: Float,
    trimEndFraction: Float,
    playbackProgress: Float,
    isPlaying: Boolean,
    chunkPlans: List<SoundChunkPlan>,
    enabled: Boolean,
    onTrimStartChange: (Float) -> Unit,
    onTrimEndChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val look = LocalLinkpointLook.current
    val startSec = totalDurationSec * trimStartFraction
    val endSec = totalDurationSec * trimEndFraction
    val selectedSec = (endSec - startSec).coerceAtLeast(0f)
    val minSpanFraction = if (totalDurationSec > 0.2f) (0.1f / totalDurationSec).coerceIn(0.01f, 0.2f) else 0.05f
    val stepFraction = computeTrimStepFraction(totalDurationSec, minSpanFraction)
    val maxStartFraction = (trimEndFraction - minSpanFraction).coerceAtLeast(0f)
    val minEndFraction = (trimStartFraction + minSpanFraction).coerceAtMost(1f)
    val startTimestamp = formatStudioTimestamp(startSec)
    val endTimestamp = formatStudioTimestamp(endSec)

    val latestStart by rememberUpdatedState(trimStartFraction)
    val latestEnd by rememberUpdatedState(trimEndFraction)
    val latestOnStart by rememberUpdatedState(onTrimStartChange)
    val latestOnEnd by rememberUpdatedState(onTrimEndChange)
    val latestStepFraction by rememberUpdatedState(stepFraction)
    val latestMinSpanFraction by rememberUpdatedState(minSpanFraction)
    val latestEnabled by rememberUpdatedState(enabled)

    val densityTokens = LocalLinkpointDensity.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${formatStudioTimestamp(startSec)} - ${formatStudioTimestamp(endSec)}",
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("mic_studio_trim_range"),
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.upload_mic_studio_selected_duration, selectedSec),
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                modifier = Modifier.testTag("mic_studio_selected_duration"),
            )
        }

        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.tileShape,
            enabled = enabled,
            containerColor = cs.surfaceContainerLowest,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("mic_studio_waveform"),
        ) {
            val surfaceCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                if (chunkPlans.size > 1) {
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mic_studio_chunk_strip"),
                    ) {
                        chunkPlans.forEach { plan ->
                            Text(
                                text = stringResource(
                                    FeatureWorldToolsR.string.upload_mic_studio_chunk_label,
                                    plan.index + 1,
                                    plan.durationSec,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = surfaceCs.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp, max = 64.dp),
                ) {
                    val trackWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                    val handleTouchWidthPx = with(density) { 48.dp.toPx() }
                    val highContrast = LocalHighContrastEnabled.current || look.highContrast
                    val activeBarColor = ColorContrast.resolveNonTextAccent(
                        candidate = surfaceCs.primary,
                        backdrop = surfaceCs.surfaceContainerLowest,
                        highContrast = highContrast,
                    )
                    val inactiveBarColor = ColorContrast.resolveNonTextAccent(
                        candidate = surfaceCs.onSurfaceVariant,
                        backdrop = surfaceCs.surfaceContainerLowest,
                        preferredTintWeight = 0.35f,
                        highContrast = highContrast,
                    )
                    val selectionFillColor = surfaceCs.themedSurfaceTint(tint = surfaceCs.primary, alpha = 0.08f)
                    val dividerColor = surfaceCs.secondary
                    val playheadColor = surfaceCs.inverseSurface
                    val chunkDividerStrokeWidth = resolveThemedCanvasStrokeWidth(look, 1.5.dp)
                    val playheadStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.dp)
                    val chunkDividerDashEffect = remember {
                        PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    }

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val width = size.width
                        val height = size.height
                        val selLeft = width * trimStartFraction.coerceIn(0f, 1f)
                        val selRight = width * trimEndFraction.coerceIn(trimStartFraction, 1f)

                        drawRect(
                            color = selectionFillColor,
                            topLeft = Offset(selLeft, 0f),
                            size = Size((selRight - selLeft).coerceAtLeast(0f), height),
                        )

                        val barCount = waveformPeaks.size.coerceAtLeast(1)
                        val slotWidth = width / barCount.toFloat()
                        val barWidth = (slotWidth * 0.58f).coerceIn(2.dp.toPx(), 5.dp.toPx())
                        val minBarHeight = 6.dp.toPx()
                        val maxBarHeight = height * 0.86f
                        val centerY = height / 2f

                        for (i in 0 until barCount) {
                            val peak = if (waveformPeaks.isEmpty()) 0.15f else waveformPeaks[i].coerceIn(0f, 1f)
                            val barCenterX = (i + 0.5f) * slotWidth
                            val frac = barCenterX / width
                            val inSelection = frac in trimStartFraction..trimEndFraction
                            val barH = (minBarHeight + peak * (maxBarHeight - minBarHeight)).coerceAtMost(maxBarHeight)
                            drawRect(
                                color = if (inSelection) activeBarColor else inactiveBarColor,
                                topLeft = Offset(barCenterX - barWidth / 2f, centerY - barH / 2f),
                                size = Size(barWidth, barH),
                            )
                        }

                        if (chunkPlans.size > 1) {
                            val chunkDividerStrokePx = chunkDividerStrokeWidth.toPx()
                            val selWidth = (selRight - selLeft).coerceAtLeast(0f)
                            for (idx in 1 until chunkPlans.size) {
                                val boundaryFrac = idx.toFloat() / chunkPlans.size.toFloat()
                                val x = selLeft + selWidth * boundaryFrac
                                drawLine(
                                    color = dividerColor,
                                    start = Offset(x, 0f),
                                    end = Offset(x, height),
                                    strokeWidth = chunkDividerStrokePx,
                                    pathEffect = chunkDividerDashEffect,
                                )
                            }
                        }

                        if (isPlaying || playbackProgress > 0f) {
                            val playX = selLeft + (selRight - selLeft) * playbackProgress.coerceIn(0f, 1f)
                            drawLine(
                                color = playheadColor,
                                start = Offset(playX, 0f),
                                end = Offset(playX, height),
                                strokeWidth = playheadStrokeWidth.toPx(),
                            )
                            drawCircle(
                                color = playheadColor,
                                radius = 4.dp.toPx(),
                                center = Offset(playX, 4.dp.toPx()),
                            )
                        }
                    }

                    val startHandleDesc = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_start_a11y)
                    val endHandleDesc = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_end_a11y)
                    val startDecDesc = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_start_dec_a11y)
                    val startIncDesc = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_start_inc_a11y)
                    val startResetDesc = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_start_reset_a11y)
                    val endDecDesc = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_end_dec_a11y)
                    val endIncDesc = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_end_inc_a11y)
                    val endResetDesc = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_end_reset_a11y)

                    PhysicalCanvasOverlayBox(modifier = Modifier.fillMaxSize()) {
                        SoundStudioTrimHandle(
                            fraction = trimStartFraction,
                            minFraction = 0f,
                            maxFraction = maxStartFraction,
                            resetFraction = 0f,
                            trackWidthPx = trackWidthPx,
                            handleTouchWidthPx = handleTouchWidthPx,
                            minSpanFraction = minSpanFraction,
                            enabled = enabled,
                            formattedTimestamp = startTimestamp,
                            contentDescription = startHandleDesc,
                            stepBackwardLabel = startDecDesc,
                            stepForwardLabel = startIncDesc,
                            resetLabel = startResetDesc,
                            testTag = "mic_studio_trim_start_handle",
                            latestFraction = { latestStart },
                            latestEnabled = { latestEnabled },
                            latestStepFraction = { latestStepFraction },
                            clampTarget = { target ->
                                clampTrimStartFraction(target, latestEnd, latestMinSpanFraction)
                            },
                            onFractionChange = { next -> latestOnStart(next) },
                        )

                        SoundStudioTrimHandle(
                            fraction = trimEndFraction,
                            minFraction = minEndFraction,
                            maxFraction = 1f,
                            resetFraction = 1f,
                            trackWidthPx = trackWidthPx,
                            handleTouchWidthPx = handleTouchWidthPx,
                            minSpanFraction = minSpanFraction,
                            enabled = enabled,
                            formattedTimestamp = endTimestamp,
                            contentDescription = endHandleDesc,
                            stepBackwardLabel = endDecDesc,
                            stepForwardLabel = endIncDesc,
                            resetLabel = endResetDesc,
                            testTag = "mic_studio_trim_end_handle",
                            latestFraction = { latestEnd },
                            latestEnabled = { latestEnabled },
                            latestStepFraction = { latestStepFraction },
                            clampTarget = { target ->
                                clampTrimEndFraction(target, latestStart, latestMinSpanFraction)
                            },
                            onFractionChange = { next -> latestOnEnd(next) },
                        )
                    }
                }
            }
        }

        SoundStudioTrimSteppersRow(
            trimStartFraction = trimStartFraction,
            trimEndFraction = trimEndFraction,
            maxStartFraction = maxStartFraction,
            minEndFraction = minEndFraction,
            stepFraction = stepFraction,
            enabled = enabled,
            onTrimStartChange = { target ->
                onTrimStartChange(clampTrimStartFraction(target, trimEndFraction, minSpanFraction))
            },
            onTrimEndChange = { target ->
                onTrimEndChange(clampTrimEndFraction(target, trimStartFraction, minSpanFraction))
            },
        )
    }
}

@Composable
private fun SoundStudioTrimHandle(
    fraction: Float,
    minFraction: Float,
    maxFraction: Float,
    resetFraction: Float,
    trackWidthPx: Float,
    handleTouchWidthPx: Float,
    minSpanFraction: Float,
    enabled: Boolean,
    formattedTimestamp: String,
    contentDescription: String,
    stepBackwardLabel: String,
    stepForwardLabel: String,
    resetLabel: String,
    testTag: String,
    latestFraction: () -> Float,
    latestEnabled: () -> Boolean,
    latestStepFraction: () -> Float,
    clampTarget: (Float) -> Float,
    onFractionChange: (Float) -> Unit,
) {
    val surfaceCs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    var dragFraction by remember(fraction) { mutableFloatStateOf(fraction) }
    val offsetX = ((trackWidthPx * fraction) - handleTouchWidthPx / 2f)
        .roundToInt()
        .coerceIn(0, (trackWidthPx - handleTouchWidthPx).roundToInt().coerceAtLeast(0))
    val clampedCurrent = fraction.coerceIn(minFraction, maxFraction)

    val handleActions = listOf(
        audioCustomAccessibilityAction(stepBackwardLabel) {
            if (!latestEnabled()) return@audioCustomAccessibilityAction false
            onFractionChange(clampTarget(latestFraction() - latestStepFraction()))
            true
        },
        audioCustomAccessibilityAction(stepForwardLabel) {
            if (!latestEnabled()) return@audioCustomAccessibilityAction false
            onFractionChange(clampTarget(latestFraction() + latestStepFraction()))
            true
        },
        audioCustomAccessibilityAction(resetLabel) {
            if (!latestEnabled()) return@audioCustomAccessibilityAction false
            onFractionChange(clampTarget(resetFraction))
            true
        },
    )

    Box(
        modifier = Modifier
            .absoluteOffset { IntOffset(offsetX, 0) }
            .width(48.dp)
            .fillMaxHeight()
            .linkpointDpadCapture(
                shape = look.badgeShape,
                enabled = enabled,
                baseStateDescription = formattedTimestamp,
                onCapturedKeyEvent = { event ->
                    if (!latestEnabled() || event.type != KeyEventType.KeyDown) {
                        return@linkpointDpadCapture false
                    }
                    val target = when (event.key) {
                        Key.DirectionLeft -> latestFraction() - latestStepFraction()
                        Key.DirectionRight -> latestFraction() + latestStepFraction()
                        Key.MoveHome -> 0f
                        Key.MoveEnd -> 1f
                        else -> return@linkpointDpadCapture false
                    }
                    onFractionChange(clampTarget(target))
                    true
                },
            )
            .pointerInput(enabled, trackWidthPx, minSpanFraction) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { dragFraction = latestFraction() },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val delta = dragAmount / trackWidthPx
                        dragFraction = clampTarget(dragFraction + delta)
                        onFractionChange(dragFraction)
                    },
                )
            }
            .semantics {
                this.contentDescription = contentDescription
                stateDescription = formattedTimestamp
                if (!enabled) {
                    disabled()
                }
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = clampedCurrent,
                    range = minFraction..maxFraction,
                )
                setProgress { target ->
                    if (!latestEnabled()) return@setProgress false
                    onFractionChange(clampTarget(target))
                    true
                }
                customActions = handleActions
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(surfaceCs.primary),
        )
        Box(
            modifier = Modifier
                .size(width = 14.dp, height = 32.dp)
                .clip(look.badgeShape)
                .background(surfaceCs.primary),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(width = 2.dp, height = 14.dp)
                    .clip(look.badgeShape)
                    .background(surfaceCs.onPrimary),
            )
        }
    }
}

@Composable
private fun SoundStudioTrimSteppersRow(
    trimStartFraction: Float,
    trimEndFraction: Float,
    maxStartFraction: Float,
    minEndFraction: Float,
    stepFraction: Float,
    enabled: Boolean,
    onTrimStartChange: (Float) -> Unit,
    onTrimEndChange: (Float) -> Unit,
) {
    val densityTokens = LocalLinkpointDensity.current
    val canDecreaseStart = enabled && trimStartFraction > 1e-5f
    val canIncreaseStart = enabled && trimStartFraction < maxStartFraction - 1e-5f
    val canDecreaseEnd = enabled && trimEndFraction > minEndFraction + 1e-5f
    val canIncreaseEnd = enabled && trimEndFraction < 1f - 1e-5f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mic_studio_trim_steppers_row"),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SoundStudioTrimStepperGroup(
            label = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_start_label),
            decreaseContentDescription = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_start_dec_a11y),
            increaseContentDescription = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_start_inc_a11y),
            decreaseTestTag = "mic_studio_trim_start_dec",
            increaseTestTag = "mic_studio_trim_start_inc",
            canDecrease = canDecreaseStart,
            canIncrease = canIncreaseStart,
            onDecrease = { onTrimStartChange(trimStartFraction - stepFraction) },
            onIncrease = { onTrimStartChange(trimStartFraction + stepFraction) },
            horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing, Alignment.Start),
            modifier = Modifier.weight(1f),
        )
        SoundStudioTrimStepperGroup(
            label = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_end_label),
            decreaseContentDescription = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_end_dec_a11y),
            increaseContentDescription = stringResource(FeatureWorldToolsR.string.upload_mic_studio_trim_end_inc_a11y),
            decreaseTestTag = "mic_studio_trim_end_dec",
            increaseTestTag = "mic_studio_trim_end_inc",
            canDecrease = canDecreaseEnd,
            canIncrease = canIncreaseEnd,
            onDecrease = { onTrimEndChange(trimEndFraction - stepFraction) },
            onIncrease = { onTrimEndChange(trimEndFraction + stepFraction) },
            horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing, Alignment.End),
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SoundStudioTrimStepperGroup(
    label: String,
    decreaseContentDescription: String,
    increaseContentDescription: String,
    decreaseTestTag: String,
    increaseTestTag: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    horizontalArrangement: Arrangement.Horizontal,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val stateTokens = rememberThemedControlStateTokens()

    Row(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            containerColor = cs.surfaceContainer,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            enabled = canDecrease,
        ) {
            val contentCs = MaterialTheme.colorScheme
            ThemedIconButton(
                onClick = onDecrease,
                enabled = canDecrease,
                modifier = Modifier
                    .defaultMinSize(
                        minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    )
                    .testTag(decreaseTestTag),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Decrease,
                    contentDescription = decreaseContentDescription,
                    tint = if (canDecrease) contentCs.onSurface else stateTokens.iconButtonDisabledContentColor,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            containerColor = cs.surfaceContainer,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            enabled = canIncrease,
        ) {
            val contentCs = MaterialTheme.colorScheme
            ThemedIconButton(
                onClick = onIncrease,
                enabled = canIncrease,
                modifier = Modifier
                    .defaultMinSize(
                        minWidth = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                        minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT,
                    )
                    .testTag(increaseTestTag),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = increaseContentDescription,
                    tint = if (canIncrease) contentCs.onSurface else stateTokens.iconButtonDisabledContentColor,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
internal fun SoundStudioDspChipsRow(
    fadeInEnabled: Boolean,
    fadeOutEnabled: Boolean,
    normalizeEnabled: Boolean,
    enabled: Boolean,
    onToggleFadeIn: () -> Unit,
    onToggleFadeOut: () -> Unit,
    onToggleNormalize: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointDensity.current
    val labelMaxLines = currentScaledControlLabelMaxLines()
    ThemedFlowActionRow(
        modifier = modifier,
        horizontalSpacing = density.compactSpacing,
        verticalSpacing = density.compactSpacing,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedChip(
            onClick = onToggleFadeIn,
            checked = fadeInEnabled,
            enabled = enabled,
            leadingIcon = if (fadeInEnabled) {
                { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
            } else {
                null
            },
            label = {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.upload_mic_studio_fade_in),
                    maxLines = labelMaxLines,
                    softWrap = true,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.testTag("mic_studio_fade_in_chip"),
        )
        ThemedChip(
            onClick = onToggleFadeOut,
            checked = fadeOutEnabled,
            enabled = enabled,
            leadingIcon = if (fadeOutEnabled) {
                { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
            } else {
                null
            },
            label = {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.upload_mic_studio_fade_out),
                    maxLines = labelMaxLines,
                    softWrap = true,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.testTag("mic_studio_fade_out_chip"),
        )
        ThemedChip(
            onClick = onToggleNormalize,
            checked = normalizeEnabled,
            enabled = enabled,
            leadingIcon = if (normalizeEnabled) {
                { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
            } else {
                null
            },
            label = {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.upload_mic_studio_normalize),
                    maxLines = labelMaxLines,
                    softWrap = true,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier.testTag("mic_studio_normalize_chip"),
        )
    }
}

@Composable
internal fun SoundStudioAutoSplitCard(
    chunkPlans: List<SoundChunkPlan>,
    estimatedFeeLinden: Int,
    includeLslScript: Boolean,
    enabled: Boolean,
    onToggleIncludeLsl: (Boolean) -> Unit,
    onPreviewLsl: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val chunkCount = chunkPlans.size
    val avgDurationSec = chunkPlans.firstOrNull()?.durationSec ?: 0f

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        enabled = enabled,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag("mic_studio_autosplit_card"),
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.cardPadding,
                    ),
                    vertical = density.cardPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.upload_mic_studio_autosplit_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = surfaceCs.onSurface,
                    )
                    Text(
                        text = pluralStringResource(
                            FeatureWorldToolsR.plurals.upload_mic_studio_autosplit_summary,
                            chunkCount,
                            chunkCount,
                            avgDurationSec,
                            estimatedFeeLinden,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = surfaceCs.onSurfaceVariant,
                        modifier = Modifier.testTag("mic_studio_autosplit_summary"),
                    )
                }
                Spacer(Modifier.width(density.compactSpacing))
                Icon(
                    imageVector = LinkpointIcons.Action.Cut,
                    contentDescription = null,
                    tint = surfaceCs.secondary,
                    modifier = Modifier.size(20.dp),
                )
            }

            ThemedHorizontalDivider()

            val lslToggleLabel = stringResource(FeatureWorldToolsR.string.upload_mic_studio_lsl_toggle_label)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = lslToggleLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = surfaceCs.onSurface,
                    )
                    ThemedButton(
                        enabled = enabled && includeLslScript,
                        onClick = onPreviewLsl,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mic_studio_preview_lsl_btn"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.upload_mic_studio_preview_lsl))
                    }
                }
                ThemedSwitch(
                    checked = includeLslScript,
                    onCheckedChange = onToggleIncludeLsl,
                    enabled = enabled,
                    modifier = Modifier
                        .semantics { contentDescription = lslToggleLabel }
                        .testTag("mic_studio_lsl_toggle"),
                )
            }
        }
    }
}

@Composable
fun SoundStudioLslPreviewDialog(
    scriptSource: String,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.upload_mic_studio_lsl_preview_title),
        onDismissRequest = onDismiss,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        compactBodyHeaderReserve = 0.dp,
        dismissButton = {
            ThemedButton(
                onClick = onCopy,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("mic_studio_lsl_copy_btn"),
            ) {
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(density.microSpacing))
                Text(stringResource(FeatureWorldToolsR.string.upload_mic_studio_copy_lsl))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("mic_studio_lsl_done_btn"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.upload_mic_studio_lsl_done))
            }
        },
    ) {
        val dialogCs = MaterialTheme.colorScheme
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.tileShape,
            containerColor = dialogCs.surfaceContainerLowest,
            modifier = Modifier
                .fillMaxWidth()
                .adaptiveDialogListHeight(columnScope = this, unifiedScrollMaxHeight = 300.dp)
                .testTag("mic_studio_lsl_preview_dialog"),
        ) {
            val surfaceCs = MaterialTheme.colorScheme
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = density.cardPadding,
                        ),
                        vertical = density.cardPadding,
                    ),
            ) {
                Text(
                    text = scriptSource,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = look.monoFontFamily),
                    color = surfaceCs.primary,
                    modifier = Modifier.testTag("mic_studio_lsl_preview_code"),
                )
            }
        }
    }
}
