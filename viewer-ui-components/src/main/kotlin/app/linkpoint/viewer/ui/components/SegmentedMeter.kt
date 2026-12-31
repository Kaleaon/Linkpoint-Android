package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.buildChamferedRectPath
import kotlin.math.roundToInt

/**
 * Semantic health tone resolved for active ticks in [SegmentedMeter].
 */
enum class SegmentedMeterTone {
    NOMINAL,
    WARNING,
    CRITICAL,
    MUTED,
}

/**
 * Pure, JVM-testable visual state resolved for [SegmentedMeter].
 */
@Immutable
data class SegmentedMeterState(
    val filledSegments: Int,
    val normalizedProgress: Float,
    val clampedValue: Float?,
    val tone: SegmentedMeterTone,
)

/**
 * Resolves discrete segment fill count, normalized progress, and semantic tone for [SegmentedMeter].
 *
 * Enforces C.17 freshness semantics: when [isLive] is `false` or [value] is `null` / non-finite,
 * the returned [SegmentedMeterState.tone] is always [SegmentedMeterTone.MUTED] so stale or absent
 * metrics never display nominal, warning, or critical alert colors.
 */
fun resolveSegmentedMeterState(
    value: Float?,
    min: Float = 0f,
    max: Float = 100f,
    segments: Int = 15,
    isLive: Boolean = true,
    higherIsBetter: Boolean = true,
    warnThreshold: Float? = null,
    criticalThreshold: Float? = null,
): SegmentedMeterState {
    val safeSegments = segments.coerceAtLeast(1)
    val safeMax = if (max > min) max else min + 1f
    val clamped = value?.takeIf { it.isFinite() }?.coerceIn(min, safeMax)
    val progress = if (clamped != null) {
        ((clamped - min) / (safeMax - min)).coerceIn(0f, 1f)
    } else {
        0f
    }
    val filled = if (clamped != null) {
        (progress * safeSegments).roundToInt().coerceIn(0, safeSegments)
    } else {
        0
    }
    val tone = when {
        !isLive || clamped == null -> SegmentedMeterTone.MUTED

        higherIsBetter -> when {
            criticalThreshold != null && clamped < criticalThreshold -> SegmentedMeterTone.CRITICAL
            warnThreshold != null && clamped < warnThreshold -> SegmentedMeterTone.WARNING
            else -> SegmentedMeterTone.NOMINAL
        }

        else -> when {
            criticalThreshold != null && clamped >= criticalThreshold -> SegmentedMeterTone.CRITICAL
            warnThreshold != null && clamped >= warnThreshold -> SegmentedMeterTone.WARNING
            else -> SegmentedMeterTone.NOMINAL
        }
    }
    return SegmentedMeterState(
        filledSegments = filled,
        normalizedProgress = progress,
        clampedValue = clamped,
        tone = tone,
    )
}

/**
 * Corner geometry resolved for discrete segments in [SegmentedMeter].
 */
enum class SegmentedMeterCornerStyle {
    CHAMFER,
    SHARP,
    ROUNDED,
}

/**
 * Pure, JVM-testable segment corner geometry resolved from [LayoutPack] and [CornerProfile].
 */
@Immutable
data class SegmentedMeterGeometry(
    val cornerStyle: SegmentedMeterCornerStyle,
    val cornerSizeDp: Dp,
    val chamferMode: ChamferMode = ChamferMode.NONE,
)

/**
 * Resolves the discrete block corner radius from the active layout pack's [CornerProfile].
 */
fun resolveSegmentedMeterCornerRadiusDp(
    cornerProfile: CornerProfile,
    height: Dp,
    sharpCornerRadius: Dp = 0.dp,
): Dp = when (cornerProfile) {
    CornerProfile.SHARP -> sharpCornerRadius.coerceIn(0.dp, height / 2f)
    CornerProfile.ROUNDED -> 2.dp
    CornerProfile.PILLED -> height / 2f
}

/**
 * Resolves segment corner geometry for [SegmentedMeter], prioritizing [CardStyle.CHAMFER]
 * and [LayoutPack.collapsesToZeroCornerRadius] before falling back to [CornerProfile].
 */
fun resolveSegmentedMeterGeometry(
    layout: LayoutPack,
    cornerProfile: CornerProfile,
    height: Dp,
): SegmentedMeterGeometry = when {
    layout.look.card == CardStyle.CHAMFER -> SegmentedMeterGeometry(
        cornerStyle = SegmentedMeterCornerStyle.CHAMFER,
        cornerSizeDp = layout.cornerSmall.coerceIn(2.dp, 4.dp),
        chamferMode = layout.chamferMode,
    )

    layout.collapsesToZeroCornerRadius -> SegmentedMeterGeometry(
        cornerStyle = SegmentedMeterCornerStyle.SHARP,
        cornerSizeDp = 0.dp,
    )

    cornerProfile == CornerProfile.SHARP -> {
        val microRadius = resolveSegmentedMeterCornerRadiusDp(
            cornerProfile = cornerProfile,
            height = height,
            sharpCornerRadius = layout.cornerSmall.coerceAtMost(2.dp),
        )
        if (microRadius <= 0.dp) {
            SegmentedMeterGeometry(
                cornerStyle = SegmentedMeterCornerStyle.SHARP,
                cornerSizeDp = 0.dp,
            )
        } else {
            SegmentedMeterGeometry(
                cornerStyle = SegmentedMeterCornerStyle.ROUNDED,
                cornerSizeDp = microRadius,
            )
        }
    }

    else -> SegmentedMeterGeometry(
        cornerStyle = SegmentedMeterCornerStyle.ROUNDED,
        cornerSizeDp = resolveSegmentedMeterCornerRadiusDp(cornerProfile, height),
    )
}

/**
 * Resolves the horizontal start x-coordinate for logical segment [logicalIndex] within a
 * [segments]-block [SegmentedMeter], mirroring placement right-to-left when [isRtl] is `true`.
 */
fun resolveSegmentedMeterSegmentLeftPx(
    logicalIndex: Int,
    segments: Int,
    blockWidthPx: Float,
    gapPx: Float,
    isRtl: Boolean,
): Float {
    val safeSegments = segments.coerceAtLeast(1)
    val safeIndex = logicalIndex.coerceIn(0, safeSegments - 1)
    val visualIndex = if (isRtl) safeSegments - 1 - safeIndex else safeIndex
    return visualIndex * (blockWidthPx + gapPx)
}

/**
 * Reusable discrete segmented health meter that renders [segments] equal-width blocks,
 * adapts block corner geometry to [LocalLinkpointLayout.current] and [LocalLinkpointLook.current],
 * shifts active ticks across nominal/warning/error colors when live (or muted neutral when
 * stale/offline), and exposes Compose accessibility [progressBarRangeInfo] and
 * [contentDescription] semantics.
 */
@Composable
fun SegmentedMeter(
    value: Float?,
    modifier: Modifier = Modifier,
    min: Float = 0f,
    max: Float = 100f,
    segments: Int = 15,
    isLive: Boolean = true,
    higherIsBetter: Boolean = true,
    warnThreshold: Float? = null,
    criticalThreshold: Float? = null,
    nominalColor: Color = LocalLinkpoint.current.ok,
    warnColor: Color = LocalLinkpoint.current.warn,
    errorColor: Color = MaterialTheme.colorScheme.error,
    mutedColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    inactiveColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    height: Dp = 8.dp,
    segmentGap: Dp = 2.dp,
    contentDescription: String? = null,
    stateDescription: String? = null,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val safeSegments = segments.coerceAtLeast(1)
    val safeMax = if (max > min) max else min + 1f
    val state = resolveSegmentedMeterState(
        value = value,
        min = min,
        max = safeMax,
        segments = safeSegments,
        isLive = isLive,
        higherIsBetter = higherIsBetter,
        warnThreshold = warnThreshold,
        criticalThreshold = criticalThreshold,
    )
    val activeColor = when (state.tone) {
        SegmentedMeterTone.NOMINAL -> nominalColor
        SegmentedMeterTone.WARNING -> warnColor
        SegmentedMeterTone.CRITICAL -> errorColor
        SegmentedMeterTone.MUTED -> mutedColor
    }
    val geometry = remember(layout, look.cornerProfile, height) {
        resolveSegmentedMeterGeometry(layout, look.cornerProfile, height)
    }
    val segmentPath = remember { Path() }
    val rangeInfo = ProgressBarRangeInfo(
        current = state.clampedValue ?: min,
        range = min..safeMax,
        steps = safeSegments,
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = rangeInfo
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
                if (!stateDescription.isNullOrBlank()) {
                    this.stateDescription = stateDescription
                }
            },
    ) {
        val isRtl = layoutDirection == LayoutDirection.Rtl
        val gapPx = segmentGap.toPx()
        val totalGapPx = gapPx * (safeSegments - 1)
        val blockWidth = ((size.width - totalGapPx) / safeSegments).coerceAtLeast(1f)
        val blockHeight = size.height
        when (geometry.cornerStyle) {
            SegmentedMeterCornerStyle.CHAMFER -> {
                val cutPx = geometry.cornerSizeDp.toPx().coerceAtMost(minOf(blockWidth, blockHeight) * 0.25f)
                for (i in 0 until safeSegments) {
                    val left = resolveSegmentedMeterSegmentLeftPx(
                        logicalIndex = i,
                        segments = safeSegments,
                        blockWidthPx = blockWidth,
                        gapPx = gapPx,
                        isRtl = isRtl,
                    )
                    val fill = if (i < state.filledSegments) activeColor else inactiveColor
                    buildChamferedRectPath(
                        path = segmentPath,
                        left = left,
                        top = 0f,
                        width = blockWidth,
                        height = blockHeight,
                        cutPx = cutPx,
                        chamferMode = geometry.chamferMode,
                        layoutDirection = layoutDirection,
                    )
                    drawPath(
                        path = segmentPath,
                        color = fill,
                    )
                }
            }

            SegmentedMeterCornerStyle.SHARP -> {
                for (i in 0 until safeSegments) {
                    val left = resolveSegmentedMeterSegmentLeftPx(
                        logicalIndex = i,
                        segments = safeSegments,
                        blockWidthPx = blockWidth,
                        gapPx = gapPx,
                        isRtl = isRtl,
                    )
                    val fill = if (i < state.filledSegments) activeColor else inactiveColor
                    drawRect(
                        color = fill,
                        topLeft = Offset(left, 0f),
                        size = Size(blockWidth, blockHeight),
                    )
                }
            }

            SegmentedMeterCornerStyle.ROUNDED -> {
                val radiusPx = geometry.cornerSizeDp.toPx().coerceAtMost(minOf(blockWidth, blockHeight) / 2f)
                val cornerRadius = CornerRadius(radiusPx, radiusPx)
                for (i in 0 until safeSegments) {
                    val left = resolveSegmentedMeterSegmentLeftPx(
                        logicalIndex = i,
                        segments = safeSegments,
                        blockWidthPx = blockWidth,
                        gapPx = gapPx,
                        isRtl = isRtl,
                    )
                    val fill = if (i < state.filledSegments) activeColor else inactiveColor
                    drawRoundRect(
                        color = fill,
                        topLeft = Offset(left, 0f),
                        size = Size(blockWidth, blockHeight),
                        cornerRadius = cornerRadius,
                    )
                }
            }
        }
    }
}

const val CAPACITY_METER_WARN_THRESHOLD = 0.7f
const val CAPACITY_METER_CRITICAL_THRESHOLD = 0.9f

/**
 * Pure, JVM-testable state resolver for [CapacitySegmentedMeter], mapping a `0f..1f` capacity
 * utilization ratio with lower-is-better thresholds (`0.7f` warning, `0.9f` critical) and C.17
 * muted state when [isLive] is `false` or [ratio] is `null`/non-finite.
 */
fun resolveCapacitySegmentedMeterState(
    ratio: Float?,
    segments: Int = 24,
    isLive: Boolean = true,
    warnThreshold: Float = CAPACITY_METER_WARN_THRESHOLD,
    criticalThreshold: Float = CAPACITY_METER_CRITICAL_THRESHOLD,
): SegmentedMeterState = resolveSegmentedMeterState(
    value = ratio,
    min = 0f,
    max = 1f,
    segments = segments,
    isLive = isLive,
    higherIsBetter = false,
    warnThreshold = warnThreshold,
    criticalThreshold = criticalThreshold,
)

/**
 * Capacity-oriented wrapper around [SegmentedMeter] for `0f..1f` utilization ratios (parcel prims,
 * cache budgets, per-bucket and per-grid quotas). Uses `higherIsBetter = false` with 70% warning
 * and 90% critical thresholds, and renders in muted neutral when [ratio] is `null` or [isLive] is
 * `false`.
 */
@Composable
fun CapacitySegmentedMeter(
    ratio: Float?,
    modifier: Modifier = Modifier,
    segments: Int = 24,
    isLive: Boolean = true,
    warnThreshold: Float = CAPACITY_METER_WARN_THRESHOLD,
    criticalThreshold: Float = CAPACITY_METER_CRITICAL_THRESHOLD,
    nominalColor: Color = MaterialTheme.colorScheme.primary,
    warnColor: Color = LocalLinkpoint.current.warn,
    errorColor: Color = MaterialTheme.colorScheme.error,
    mutedColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    inactiveColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    height: Dp = 8.dp,
    segmentGap: Dp = 2.dp,
    contentDescription: String? = null,
    stateDescription: String? = null,
) {
    SegmentedMeter(
        value = ratio,
        modifier = modifier,
        min = 0f,
        max = 1f,
        segments = segments,
        isLive = isLive,
        higherIsBetter = false,
        warnThreshold = warnThreshold,
        criticalThreshold = criticalThreshold,
        nominalColor = nominalColor,
        warnColor = warnColor,
        errorColor = errorColor,
        mutedColor = mutedColor,
        inactiveColor = inactiveColor,
        height = height,
        segmentGap = segmentGap,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
    )
}
