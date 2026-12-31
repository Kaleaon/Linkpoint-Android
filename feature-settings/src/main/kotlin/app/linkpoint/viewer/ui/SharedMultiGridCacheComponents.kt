package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheSummary
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.CapacitySegmentedMeter
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.calibrateThemedButtonColors
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

/** Computes a clamped `0f..1f` share ratio for a cached grid entry relative to total reclaimable grid bytes. */
fun computeCachedGridShareRatio(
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
fun SharedCachePurgeActionRow(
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
    AdaptiveCompactActionRow(
        modifier = modifier.fillMaxWidth(),
        spacing = densityTokens.listSpacing,
        primaryAction = { actionModifier ->
            ThemedButton(
                onClick = onClearCurrentGrid,
                enabled = enabled,
                colors = destructiveColors,
                border = destructiveBorder,
                modifier = actionModifier.testTag(clearCurrentGridTestTag),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.ClearList, contentDescription = null)
                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                Text(stringResource(FeatureSettingsR.string.settings_cache_settings_clear_current_grid))
            }
        },
        secondaryAction = { actionModifier ->
            ThemedButton(
                onClick = onClearAllGrids,
                enabled = enabled,
                colors = destructiveColors,
                border = destructiveBorder,
                modifier = actionModifier.testTag(clearAllGridsTestTag),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.ClearList, contentDescription = null)
                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                Text(stringResource(FeatureSettingsR.string.settings_cache_settings_clear_all_grids))
            }
        },
    )
}

/**
 * Shared per-grid storage row displaying reclaimable cache size alongside a share bar, an optional
 * active badge, a separate preserved-data note when `entry.preservedBytes > 0L`, and a 48dp Clear button.
 */
@Composable
fun SharedCachedGridRow(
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
                        text = stringResource(FeatureSettingsR.string.settings_cache_cached_grids_active_badge),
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
                CapacitySegmentedMeter(
                    ratio = shareRatio.takeIf { it.isFinite() },
                    segments = 10,
                    isLive = shareRatio.isFinite(),
                    nominalColor = barColor,
                    height = 8.dp,
                    contentDescription = stringResource(FeatureSettingsR.string.settings_cache_grid_share_cd, gridLabel),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_cache_grid_meter_${entry.gridKey}"),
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
                        FeatureSettingsR.string.settings_cache_cached_grids_preserved_label,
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
            Text(viewerStringResource("settings_cache_settings_clear", "Clear"))
        }
    }
}

/**
 * Session-aware modal confirmation dialog shown when clearing an active grid's cache (or all
 * grids) while connected. Displays the preserved-data summary, an amber-bordered live-session
 * warning callout, and stacked "Clear & Relog Now", "Clear Only", and "Cancel" actions.
 */
@Composable
private fun SharedSessionAwareCacheClearDialog(
    title: String,
    message: String,
    onConfirmAndRelog: () -> Unit,
    onConfirmOnly: () -> Unit,
    onDismiss: () -> Unit,
    confirmAndRelogTestTag: String,
    confirmOnlyTestTag: String,
    dismissTestTag: String,
    liveSessionNoticeTestTag: String = "settings_cache_live_session_notice",
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val stateTokens = rememberThemedControlStateTokens()
    val relogLabel = viewerStringResource("settings_cache_clear_and_relog_now", "Clear & Relog Now")
    val clearOnlyLabel = viewerStringResource("settings_cache_clear_only", "Clear Only")
    val dismissLabel = viewerStringResource("settings_cache_settings_cancel", "Cancel")
    val destructiveContent = ColorContrast.bestOnColor(
        container = cs.error,
        preferred = cs.onError,
        alternate = cs.onSurface,
        minRatio = look.textFloor,
    )
    val destructiveOutlinedColors = calibrateThemedButtonColors(
        colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
        variant = ThemedButtonVariant.OUTLINED,
        look = look,
        colorScheme = cs,
        stateTokens = stateTokens,
    )
    val destructiveOutlinedBorder = look.borderStroke(
        color = cs.error,
        width = look.controlBorderWidth,
    )
    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        softKeyLeft = SoftKeyAction(
            label = relogLabel,
            onInvoke = onConfirmAndRelog,
        ),
        softKeyRight = SoftKeyAction(
            label = dismissLabel,
            allowDuringTextInput = true,
            onInvoke = onDismiss,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = contentCs.onSurfaceVariant,
        )
        ThemedSurface(
            containerColor = contentCs.themedSurfaceTint(lp.warn, alpha = 0.14f),
            border = look.borderStroke(color = lp.warn, width = look.controlBorderWidth),
            contentPadding = PaddingValues(densityTokens.sectionSpacing),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(liveSessionNoticeTestTag),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = lp.warn,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(20.dp),
                )
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_cache_live_session_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = onConfirmAndRelog,
                variant = ThemedButtonVariant.PRIMARY,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.error,
                    contentColor = destructiveContent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(confirmAndRelogTestTag),
            ) {
                Text(relogLabel)
            }
            ThemedButton(
                onClick = onConfirmOnly,
                variant = ThemedButtonVariant.OUTLINED,
                colors = destructiveOutlinedColors,
                border = destructiveOutlinedBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(confirmOnlyTestTag),
            ) {
                Text(clearOnlyLabel)
            }
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(dismissTestTag),
            ) {
                Text(dismissLabel)
            }
        }
    }
}

/**
 * Confirmation dialog for clearing only the active grid's reclaimable cache files.
 * Preserved user data (`PRESERVED_ON_MANUAL_CLEAR`) is never deleted.
 */
@Composable
fun SharedClearCurrentGridDialog(
    activeGridLabel: String,
    reclaimableBytes: Long,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isSessionConnected: Boolean = false,
    onConfirmAndRelog: (() -> Unit)? = null,
    confirmTestTag: String = "settings_cache_clear_current_grid_confirm",
    confirmAndRelogTestTag: String = "${confirmTestTag}_and_relog",
    dismissTestTag: String = "confirm_destructive_dismiss",
) {
    val title = stringResource(FeatureSettingsR.string.settings_cache_settings_clear_current_grid_title, activeGridLabel)
    val message = viewerStringResource(
        "settings_cache_settings_clear_current_grid_body",
        "This deletes cached sounds, streaming segments, textures, meshes, glTF PBR assets, animations, downloads, and snapshot thumbnails for %1\$s (%2\$s). Travel Journal entries, World Map photo pins, and other grids remain preserved.",
        activeGridLabel,
        AssetCacheManager.formatBytes(reclaimableBytes),
    )
    if (isSessionConnected && onConfirmAndRelog != null) {
        SharedSessionAwareCacheClearDialog(
            title = title,
            message = message,
            onConfirmAndRelog = onConfirmAndRelog,
            onConfirmOnly = onConfirm,
            onDismiss = onDismiss,
            confirmAndRelogTestTag = confirmAndRelogTestTag,
            confirmOnlyTestTag = confirmTestTag,
            dismissTestTag = dismissTestTag,
        )
    } else {
        ConfirmDestructiveDialog(
            title = title,
            message = message,
            confirmLabel = stringResource(FeatureSettingsR.string.settings_cache_settings_clear_grid_confirm),
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            confirmTestTag = confirmTestTag,
            dismissTestTag = dismissTestTag,
        )
    }
}

/**
 * Confirmation dialog for clearing reclaimable caches across all cached grids and shared caches.
 * Preserved user data (`PRESERVED_ON_MANUAL_CLEAR`) is never deleted.
 */
@Composable
fun SharedClearAllGridsDialog(
    totalReclaimableBytes: Long,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isSessionConnected: Boolean = false,
    onConfirmAndRelog: (() -> Unit)? = null,
    confirmTestTag: String = "settings_cache_clear_all_grids_confirm",
    confirmAndRelogTestTag: String = "${confirmTestTag}_and_relog",
    dismissTestTag: String = "confirm_destructive_dismiss",
) {
    val title = stringResource(FeatureSettingsR.string.settings_cache_settings_clear_all_grids_title)
    val message = viewerStringResource(
        "settings_cache_settings_clear_all_grids_body",
        "This deletes cached assets, snapshot thumbnails, per-grid WebView profiles, and reclaimable shared caches across all grids (%1\$s total) and removes any legacy cache files. Travel Journal entries and World Map photo pins remain preserved.",
        AssetCacheManager.formatBytes(totalReclaimableBytes),
    )
    if (isSessionConnected && onConfirmAndRelog != null) {
        SharedSessionAwareCacheClearDialog(
            title = title,
            message = message,
            onConfirmAndRelog = onConfirmAndRelog,
            onConfirmOnly = onConfirm,
            onDismiss = onDismiss,
            confirmAndRelogTestTag = confirmAndRelogTestTag,
            confirmOnlyTestTag = confirmTestTag,
            dismissTestTag = dismissTestTag,
        )
    } else {
        ConfirmDestructiveDialog(
            title = title,
            message = message,
            confirmLabel = stringResource(FeatureSettingsR.string.settings_cache_settings_clear_all),
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            confirmTestTag = confirmTestTag,
            dismissTestTag = dismissTestTag,
        )
    }
}

/**
 * Confirmation dialog for clearing a specific cached grid's reclaimable files (active or inactive).
 * Preserved user data (`PRESERVED_ON_MANUAL_CLEAR`) is never deleted.
 */
@Composable
fun SharedClearGridDialog(
    target: GridCacheSummary,
    targetLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isSessionConnected: Boolean = false,
    onConfirmAndRelog: (() -> Unit)? = null,
    confirmTestTag: String = "settings_cache_clear_grid_confirm",
    confirmAndRelogTestTag: String = "${confirmTestTag}_and_relog",
    dismissTestTag: String = "settings_cache_clear_grid_dismiss",
) {
    val formattedSize = AssetCacheManager.formatBytes(target.reclaimableBytes)
    val title = stringResource(FeatureSettingsR.string.settings_cache_settings_clear_current_grid_title, targetLabel)
    val message = if (target.isActive) {
        viewerStringResource(
            "settings_cache_settings_clear_current_grid_body",
            "This deletes cached sounds, streaming segments, textures, meshes, glTF PBR assets, animations, downloads, and snapshot thumbnails for %1\$s (%2\$s). Travel Journal entries, World Map photo pins, and other grids remain preserved.",
            targetLabel,
            formattedSize,
        )
    } else {
        viewerStringResource(
            "settings_cache_cached_grids_clear_inactive_body",
            "This deletes cached files and snapshot thumbnails stored on disk for %1\$s (%2\$s). Travel Journal entries, World Map photo pins, your active grid, and other cached grids remain intact.",
            targetLabel,
            formattedSize,
        )
    }
    if (isSessionConnected && target.isActive && onConfirmAndRelog != null) {
        SharedSessionAwareCacheClearDialog(
            title = title,
            message = message,
            onConfirmAndRelog = onConfirmAndRelog,
            onConfirmOnly = onConfirm,
            onDismiss = onDismiss,
            confirmAndRelogTestTag = confirmAndRelogTestTag,
            confirmOnlyTestTag = confirmTestTag,
            dismissTestTag = dismissTestTag,
        )
    } else {
        ConfirmDestructiveDialog(
            title = title,
            message = message,
            confirmLabel = stringResource(FeatureSettingsR.string.settings_cache_settings_clear_grid_confirm),
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            confirmTestTag = confirmTestTag,
            dismissTestTag = dismissTestTag,
        )
    }
}
