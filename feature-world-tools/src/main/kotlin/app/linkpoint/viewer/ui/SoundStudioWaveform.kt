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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.currentScaledControlLabelMaxLines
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

    val latestStart by rememberUpdatedState(trimStartFraction)
    val latestEnd by rememberUpdatedState(trimEndFraction)
    val latestOnStart by rememberUpdatedState(onTrimStartChange)
    val latestOnEnd by rememberUpdatedState(onTrimEndChange)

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
                        .heightIn(min = 104.dp, max = 104.dp),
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

                    PhysicalCanvasOverlayBox(modifier = Modifier.fillMaxSize()) {
                        var startDragFraction by remember(trimStartFraction) { mutableFloatStateOf(trimStartFraction) }
                        val startOffsetX = ((trackWidthPx * trimStartFraction) - handleTouchWidthPx / 2f)
                            .roundToInt()
                            .coerceIn(0, (trackWidthPx - handleTouchWidthPx).roundToInt().coerceAtLeast(0))
                        Box(
                            modifier = Modifier
                                .absoluteOffset { IntOffset(startOffsetX, 0) }
                                .width(48.dp)
                                .fillMaxHeight()
                                .semantics { contentDescription = startHandleDesc }
                                .pointerInput(enabled, trackWidthPx, minSpanFraction) {
                                    if (!enabled) return@pointerInput
                                    detectHorizontalDragGestures(
                                        onDragStart = { startDragFraction = latestStart },
                                        onHorizontalDrag = { change, dragAmount ->
                                            change.consume()
                                            val delta = dragAmount / trackWidthPx
                                            startDragFraction = (startDragFraction + delta)
                                                .coerceIn(0f, (latestEnd - minSpanFraction).coerceAtLeast(0f))
                                            latestOnStart(startDragFraction)
                                        },
                                    )
                                }
                                .testTag("mic_studio_trim_start_handle"),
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

                        var endDragFraction by remember(trimEndFraction) { mutableFloatStateOf(trimEndFraction) }
                        val endOffsetX = ((trackWidthPx * trimEndFraction) - handleTouchWidthPx / 2f)
                            .roundToInt()
                            .coerceIn(0, (trackWidthPx - handleTouchWidthPx).roundToInt().coerceAtLeast(0))
                        Box(
                            modifier = Modifier
                                .absoluteOffset { IntOffset(endOffsetX, 0) }
                                .width(48.dp)
                                .fillMaxHeight()
                                .semantics { contentDescription = endHandleDesc }
                                .pointerInput(enabled, trackWidthPx, minSpanFraction) {
                                    if (!enabled) return@pointerInput
                                    detectHorizontalDragGestures(
                                        onDragStart = { endDragFraction = latestEnd },
                                        onHorizontalDrag = { change, dragAmount ->
                                            change.consume()
                                            val delta = dragAmount / trackWidthPx
                                            endDragFraction = (endDragFraction + delta)
                                                .coerceIn((latestStart + minSpanFraction).coerceAtMost(1f), 1f)
                                            latestOnEnd(endDragFraction)
                                        },
                                    )
                                }
                                .testTag("mic_studio_trim_end_handle"),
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
                }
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
