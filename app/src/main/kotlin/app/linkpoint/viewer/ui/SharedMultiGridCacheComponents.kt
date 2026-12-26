package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheSummary
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.calibrateThemedButtonColors
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens

/** Computes a clamped `0f..1f` share ratio for a cached grid entry relative to total reclaimable grid bytes. */
internal fun computeCachedGridShareRatio(
    reclaimableBytes: Long,
    totalReclaimableBytes: Long,
): Float = if (totalReclaimableBytes > 0L) {
    (reclaimableBytes.coerceAtLeast(0L).toFloat() / totalReclaimableBytes.toFloat()).coerceIn(0f, 1f)
} else {
    0f
}

/**
 * Shared dual-action cache purge row separating active-grid clearing from all-grids clearing.
 * Consumed by both Settings (`CacheSettingsSection`) and `OfflineGridScreen`'s Cache sub-view.
 */
@Composable
internal fun SharedCachePurgeActionRow(
    enabled: Boolean,
    onClearCurrentGrid: () -> Unit,
    onClearAllGrids: () -> Unit,
    modifier: Modifier = Modifier,
    clearCurrentGridTestTag: String = "settings_cache_clear_current_grid",
    clearAllGridsTestTag: String = "settings_cache_clear_all",
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val stateTokens = rememberThemedControlStateTokens()
    val destructiveColors = calibrateThemedButtonColors(
        colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
        variant = ThemedButtonVariant.OUTLINED,
        look = look,
        colorScheme = cs,
        stateTokens = stateTokens,
    )
    val destructiveBorder = look.borderStroke(
        color = if (enabled) cs.error else stateTokens.buttonOutlinedDisabledBorderColor,
        width = look.controlBorderWidth,
    )
    val stackVertically = LocalDensity.current.fontScale >= 1.5f
    val clearCurrentButton: @Composable (Modifier) -> Unit = { buttonModifier ->
        ThemedButton(
            onClick = onClearCurrentGrid,
            enabled = enabled,
            colors = destructiveColors,
            border = destructiveBorder,
            modifier =
            buttonModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag(clearCurrentGridTestTag),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(Icons.Filled.DeleteSweep, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.settings_cache_settings_clear_current_grid))
        }
    }
    val clearAllButton: @Composable (Modifier) -> Unit = { buttonModifier ->
        ThemedButton(
            onClick = onClearAllGrids,
            enabled = enabled,
            colors = destructiveColors,
            border = destructiveBorder,
            modifier =
            buttonModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag(clearAllGridsTestTag),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(Icons.Filled.DeleteSweep, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.settings_cache_settings_clear_all_grids))
        }
    }
    if (stackVertically) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            clearCurrentButton(Modifier.fillMaxWidth())
            clearAllButton(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            clearCurrentButton(Modifier.weight(1f))
            clearAllButton(Modifier.weight(1f))
        }
    }
}

/**
 * Shared per-grid storage row displaying reclaimable cache size alongside a share bar, an optional
 * active badge, a separate preserved-data note when `entry.preservedBytes > 0L`, and a 48dp Clear button.
 */
@Composable
internal fun SharedCachedGridRow(
    entry: GridCacheSummary,
    gridLabel: String,
    shareRatio: Float,
    barColor: Color,
    clearEnabled: Boolean,
    onRequestClearGrid: () -> Unit,
    modifier: Modifier = Modifier,
    rowTestTag: String = "settings_cache_grid_row_${entry.gridKey}",
    activeBadgeTestTag: String = "settings_cache_grid_active_badge_${entry.gridKey}",
    sizeTestTag: String = "settings_cache_grid_size_${entry.gridKey}",
    preservedTestTag: String = "settings_cache_grid_preserved_${entry.gridKey}",
    clearButtonTestTag: String = "settings_cache_clear_grid_${entry.gridKey}",
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .testTag(rowTestTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = gridLabel,
                    style = MaterialTheme.typography.bodyLarge,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (entry.isActive) {
                    Text(
                        text = stringResource(R.string.settings_cache_cached_grids_active_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier.testTag(activeBadgeTestTag),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedLinearTrack(
                    progress = shareRatio,
                    fillColor = barColor,
                    height = 6.dp,
                    contentDescription = stringResource(R.string.settings_cache_grid_share_cd, gridLabel),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = AssetCacheManager.formatBytes(entry.reclaimableBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag(sizeTestTag),
                )
            }
            if (entry.preservedBytes > 0L) {
                Text(
                    text = stringResource(
                        R.string.settings_cache_cached_grids_preserved_label,
                        AssetCacheManager.formatBytes(entry.preservedBytes),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag(preservedTestTag),
                )
            }
        }
        ThemedButton(
            onClick = onRequestClearGrid,
            enabled = clearEnabled,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag(clearButtonTestTag),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(stringResource(R.string.settings_cache_settings_clear))
        }
    }
}

/**
 * Confirmation dialog for clearing only the active grid's reclaimable cache files.
 * Preserved user data (`PRESERVED_ON_MANUAL_CLEAR`) is never deleted.
 */
@Composable
internal fun SharedClearCurrentGridDialog(
    activeGridLabel: String,
    reclaimableBytes: Long,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmTestTag: String = "settings_cache_clear_current_grid_confirm",
    dismissTestTag: String = "confirm_destructive_dismiss",
) {
    ConfirmDestructiveDialog(
        title = stringResource(R.string.settings_cache_settings_clear_current_grid_title, activeGridLabel),
        message = stringResource(
            R.string.settings_cache_settings_clear_current_grid_body,
            activeGridLabel,
            AssetCacheManager.formatBytes(reclaimableBytes),
        ),
        confirmLabel = stringResource(R.string.settings_cache_settings_clear_grid_confirm),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmTestTag = confirmTestTag,
        dismissTestTag = dismissTestTag,
    )
}

/**
 * Confirmation dialog for clearing reclaimable caches across all cached grids and shared caches.
 * Preserved user data (`PRESERVED_ON_MANUAL_CLEAR`) is never deleted.
 */
@Composable
internal fun SharedClearAllGridsDialog(
    totalReclaimableBytes: Long,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmTestTag: String = "settings_cache_clear_all_grids_confirm",
    dismissTestTag: String = "confirm_destructive_dismiss",
) {
    ConfirmDestructiveDialog(
        title = stringResource(R.string.settings_cache_settings_clear_all_grids_title),
        message = stringResource(
            R.string.settings_cache_settings_clear_all_grids_body,
            AssetCacheManager.formatBytes(totalReclaimableBytes),
        ),
        confirmLabel = stringResource(R.string.settings_cache_settings_clear_all),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmTestTag = confirmTestTag,
        dismissTestTag = dismissTestTag,
    )
}

/**
 * Confirmation dialog for clearing a specific cached grid's reclaimable files (active or inactive).
 * Preserved user data (`PRESERVED_ON_MANUAL_CLEAR`) is never deleted.
 */
@Composable
internal fun SharedClearGridDialog(
    target: GridCacheSummary,
    targetLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmTestTag: String = "settings_cache_clear_grid_confirm",
    dismissTestTag: String = "settings_cache_clear_grid_dismiss",
) {
    val formattedSize = AssetCacheManager.formatBytes(target.reclaimableBytes)
    ConfirmDestructiveDialog(
        title = stringResource(R.string.settings_cache_settings_clear_current_grid_title, targetLabel),
        message = if (target.isActive) {
            stringResource(
                R.string.settings_cache_settings_clear_current_grid_body,
                targetLabel,
                formattedSize,
            )
        } else {
            stringResource(
                R.string.settings_cache_cached_grids_clear_inactive_body,
                targetLabel,
                formattedSize,
            )
        },
        confirmLabel = stringResource(R.string.settings_cache_settings_clear_grid_confirm),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmTestTag = confirmTestTag,
        dismissTestTag = dismissTestTag,
    )
}
