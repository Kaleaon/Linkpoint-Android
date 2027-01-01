package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.CapacitySegmentedMeter
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlin.math.pow
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

const val CACHE_BUDGET_SLIDER_CURVE = 2.2

/** Maps a total cache budget in MiB (`256 MB .. 100 GB`) to a curved `0f..1f` slider position. */
fun mbToSliderPosition(mb: Int): Float {
    val min = AssetCacheManager.MIN_TOTAL_CACHE_MB.toDouble()
    val max = AssetCacheManager.MAX_TOTAL_CACHE_MB.toDouble()
    val norm = ((mb.toDouble() - min) / (max - min)).coerceIn(0.0, 1.0)
    return norm.pow(1.0 / CACHE_BUDGET_SLIDER_CURVE).toFloat()
}

/** Maps a `0f..1f` curved slider position back to a snapped total cache budget in MiB. */
fun sliderPositionToMb(pos: Float): Int {
    val min = AssetCacheManager.MIN_TOTAL_CACHE_MB.toDouble()
    val max = AssetCacheManager.MAX_TOTAL_CACHE_MB.toDouble()
    val curved = pos.toDouble().coerceIn(0.0, 1.0).pow(CACHE_BUDGET_SLIDER_CURVE)
    val raw = min + curved * (max - min)
    // Snap cleanly to 64 MB steps below 4 GB and 512 MB steps above 4 GB (with 102400 exact top).
    val step = if (raw < 4096.0) 64.0 else 512.0
    return ((raw / step).roundToInt() * step.toInt())
        .coerceIn(AssetCacheManager.MIN_TOTAL_CACHE_MB, AssetCacheManager.MAX_TOTAL_CACHE_MB)
}

/** Computes the clamped `0f..1f` capacity utilization fraction for a given used-bytes and MiB budget. */
fun computeCacheUtilizationFraction(
    usedBytes: Long,
    limitMb: Int,
): Float {
    val safeLimitBytes = (limitMb.toLong().coerceAtLeast(1L)) * AssetCacheManager.BYTES_PER_MIB
    val safeUsed = usedBytes.coerceAtLeast(0L)
    return (safeUsed.toDouble() / safeLimitBytes.toDouble()).toFloat().coerceIn(0f, 1f)
}

/**
 * Shared curved total-cache budget slider (256 MB – 100 GB) used by both Settings
 * (`CacheSettingsSection`) and `OfflineGridScreen`'s Cache sub-view.
 */
@Composable
fun SharedCacheBudgetSlider(
    sliderMb: Int,
    onSliderMbChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    sliderTestTag: String = "settings_cache_budget_slider",
    label: String = stringResource(FeatureSettingsR.string.settings_cache_max_total_limit_label),
    showHeader: Boolean = false,
) {
    ThemedLabeledSlider(
        label = label,
        value = mbToSliderPosition(sliderMb).coerceIn(0f, 1f),
        onValueChange = { pos -> onSliderMbChange(sliderPositionToMb(pos)) },
        onValueChangeFinished = onValueChangeFinished,
        valueFormatter = { pos -> AssetCacheManager.formatMbBudget(sliderPositionToMb(pos)) },
        showHeader = showHeader,
        modifier = modifier,
        sliderModifier = Modifier.testTag(sliderTestTag),
    )
}

/**
 * Visual capacity gauge bar pairing a discrete [CapacitySegmentedMeter] with used/limit summary
 * and accessible progress semantics.
 */
@Composable
fun CacheCapacityGaugeBar(
    usedBytes: Long,
    limitMb: Int,
    modifier: Modifier = Modifier,
    gaugeTestTag: String = "offline_grid_cache_capacity_gauge",
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val fraction = computeCacheUtilizationFraction(usedBytes = usedBytes, limitMb = limitMb)
    val percent = (fraction * 100f).roundToInt().coerceIn(0, 100)
    val formattedUsed = AssetCacheManager.formatBytes(usedBytes.coerceAtLeast(0L))
    val formattedLimit = AssetCacheManager.formatMbBudget(limitMb)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        ThemedAdaptiveKeyValueRow(
            labelWeight = 0.72f,
            valueWeight = 0.28f,
            rowVerticalAlignment = Alignment.CenterVertically,
            stackWidthThreshold = 260.dp,
            label = { labelModifier ->
                Text(
                    text = viewerStringResource(
                        "offline_grid_cache_gauge_summary",
                        "Used %1\$s / %2\$s",
                        formattedUsed,
                        formattedLimit,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = labelModifier,
                )
            },
            value = { valueModifier ->
                Text(
                    text = viewerStringResource("offline_grid_cache_gauge_percent", "%1\$d%%", percent),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    ),
                    color = cs.onSurfaceVariant,
                    modifier = valueModifier,
                )
            },
        )
        CapacitySegmentedMeter(
            ratio = fraction,
            segments = 24,
            height = 10.dp,
            contentDescription = stringResource(FeatureSettingsR.string.offline_grid_cache_gauge_cd),
            stateDescription = stringResource(FeatureSettingsR.string.offline_grid_cache_gauge_state, formattedUsed, formattedLimit, percent),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(gaugeTestTag),
        )
    }
}
