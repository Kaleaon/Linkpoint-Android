package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthProbeResult
import app.linkpoint.core.login.GridHealthStatus
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.model.HypergridPassportEntry
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

fun isHypergridPassportEligible(
    grid: Grid,
    platform: GridPlatform,
): Boolean {
    if (grid.kind != DestinationKind.LINDEN_GRID) return false
    if (GridInfoClient.isSecondLifeGrid(grid)) return false
    if (platform == GridPlatform.SECOND_LIFE) return false
    return true
}

fun gridHealthBadgeTone(status: GridHealthStatus?): StatusBadgeTone = when (status) {
    GridHealthStatus.ONLINE -> StatusBadgeTone.POSITIVE
    GridHealthStatus.DEGRADED -> StatusBadgeTone.WARNING
    GridHealthStatus.UNREACHABLE -> StatusBadgeTone.ERROR
    GridHealthStatus.LOCAL, null -> StatusBadgeTone.NEUTRAL
}

@Composable
fun gridHealthStatusLabel(status: GridHealthStatus?): String = when (status) {
    GridHealthStatus.ONLINE -> stringResource(FeatureSettingsR.string.shell_help_grid_health_online)
    GridHealthStatus.DEGRADED -> stringResource(FeatureSettingsR.string.shell_help_grid_health_degraded)
    GridHealthStatus.UNREACHABLE -> stringResource(FeatureSettingsR.string.shell_help_grid_health_offline)
    GridHealthStatus.LOCAL, null -> stringResource(FeatureSettingsR.string.shell_help_grid_health_unknown)
}

fun gridHealthStatusIcon(status: GridHealthStatus?): ImageVector = when (status) {
    GridHealthStatus.ONLINE -> LinkpointIcons.Status.Confirm
    GridHealthStatus.DEGRADED -> LinkpointIcons.Status.WarningAmber
    GridHealthStatus.UNREACHABLE -> LinkpointIcons.Status.OfflineDisconnected
    GridHealthStatus.LOCAL, null -> LinkpointIcons.World.PublicGlobe
}

@Composable
fun LoginGridHealthDot(
    result: GridHealthProbeResult?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val dotColor = when (result?.status) {
        GridHealthStatus.ONLINE -> lp.ok
        GridHealthStatus.DEGRADED -> lp.warn
        GridHealthStatus.UNREACHABLE -> cs.error
        GridHealthStatus.LOCAL, null -> cs.outline
    }
    Box(
        modifier = modifier
            .size(8.dp)
            .clip(look.hudStatusIndicatorShape)
            .background(dotColor),
    )
}

@Composable
fun MultiGridHealthPanel(
    grids: List<Grid>,
    healthByKey: Map<String, GridHealthProbeResult>,
    refreshing: Boolean,
    onRefreshAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val itemSpacing = LocalLinkpointDensity.current.itemSpacing

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.shell_help_multi_grid_health_title),
        modifier = modifier.testTag("help_multi_grid_health_panel"),
        headerActions = {
            ThemedButton(
                onClick = onRefreshAll,
                enabled = !refreshing,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("help_multi_grid_health_refresh_all"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(itemSpacing))
                Text(stringResource(FeatureSettingsR.string.shell_help_multi_grid_health_refresh_all))
            }
        },
    ) {
        if (grids.isEmpty()) {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                surface = StateBlockSurface.INLINE,
                icon = LinkpointIcons.World.PublicGlobe,
                title = stringResource(FeatureSettingsR.string.shell_help_multi_grid_health_empty_title),
                message = stringResource(FeatureSettingsR.string.shell_help_multi_grid_health_empty_message),
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("help_multi_grid_health_empty"),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                for (grid in grids) {
                    val result = healthByKey[grid.key]
                    val statusLabel = gridHealthStatusLabel(result?.status)
                    val detailText = result?.info?.statusDescription?.takeIf { it.isNotBlank() }
                        ?: result?.info?.error?.takeIf { it.isNotBlank() }
                    ThemedSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("help_multi_grid_health_row_${grid.key}"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = LocalLinkpointLook.current,
                                        defaultHorizontal = density.cardPadding,
                                    ),
                                    vertical = density.cardPadding,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                            ) {
                                Text(
                                    text = grid.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (detailText != null) {
                                    Text(
                                        text = detailText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            val latencyMs = result?.latencyMs
                            if (latencyMs != null) {
                                Text(
                                    text = stringResource(FeatureSettingsR.string.shell_help_grid_health_latency_ms, latencyMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    modifier = Modifier.testTag("help_multi_grid_health_latency_${grid.key}"),
                                )
                            }
                            ThemedStatusBadge(
                                label = statusLabel,
                                icon = gridHealthStatusIcon(result?.status),
                                tone = gridHealthBadgeTone(result?.status),
                                stateDescriptionText = "${grid.label}: $statusLabel",
                                modifier = Modifier.testTag("help_multi_grid_health_status_${grid.key}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HypergridPassportPanel(
    entries: List<HypergridPassportEntry>,
    onHopBack: (HypergridPassportEntry) -> Unit,
    onCopyHopUri: (HypergridPassportEntry) -> Unit,
    onTogglePin: (String) -> Unit,
    onRemoveEntry: (String) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
    copiedNotice: String? = null,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val itemSpacing = LocalLinkpointDensity.current.itemSpacing
    var showResetConfirm by remember { mutableStateOf(false) }

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_title),
        subtitle = stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_subtitle),
        modifier = modifier.testTag("help_hypergrid_passport_panel"),
        headerActions = if (entries.isNotEmpty()) {
            {
                ThemedButton(
                    onClick = { showResetConfirm = true },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("help_hypergrid_passport_reset_btn"),
                ) {
                    Text(stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_reset))
                }
            }
        } else {
            null
        },
    ) {
        copiedNotice?.let { notice ->
            ThemedInlineStatusBanner(
                message = notice,
                tone = StatusBadgeTone.PRIMARY,
                icon = null,
                textStyle = MaterialTheme.typography.labelMedium,
                modifier = Modifier.testTag("help_hypergrid_passport_copied_notice"),
            )
        }

        if (entries.isEmpty()) {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                surface = StateBlockSurface.INLINE,
                icon = LinkpointIcons.World.PublicGlobe,
                title = stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_empty_title),
                message = stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_empty_message),
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("help_hypergrid_passport_empty"),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                for (entry in entries) {
                    val targetSummary = "${entry.regionName} (${entry.gridHost})"
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("help_hypergrid_passport_entry_${entry.id}"),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                                ) {
                                    Text(
                                        text = "${entry.regionName} (${entry.x}, ${entry.y}, ${entry.z})",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = entry.gridHost,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { onTogglePin(entry.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("help_hypergrid_passport_pin_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Pin,
                                        contentDescription = if (entry.pinned) {
                                            stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_unpin_cd, targetSummary)
                                        } else {
                                            stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_pin_cd, targetSummary)
                                        },
                                        tint = if (entry.pinned) contentCs.primary else contentCs.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { onRemoveEntry(entry.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("help_hypergrid_passport_remove_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Trash,
                                        contentDescription = stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_remove_cd, targetSummary),
                                        tint = contentCs.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                Text(
                                    text = stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_visits, entry.visitCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                                if (entry.pinned) {
                                    ThemedStatusBadge(
                                        label = stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_pinned_badge),
                                        tone = StatusBadgeTone.PRIMARY,
                                    )
                                }
                            }

                            ThemedFlowActionRow(
                                horizontalSpacing = density.listSpacing,
                                verticalSpacing = density.listSpacing / 2,
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedButton(
                                    onClick = { onHopBack(entry) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("help_hypergrid_passport_hop_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.World.TeleportTakeoff,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(itemSpacing))
                                    Text(stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_hop_back))
                                }
                                ThemedButton(
                                    onClick = { onCopyHopUri(entry) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("help_hypergrid_passport_copy_${entry.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Copy,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(itemSpacing))
                                    Text(stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_copy_hop))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showResetConfirm) {
        ThemedDialog(
            title = stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_reset_confirm_title),
            onDismissRequest = { showResetConfirm = false },
            modifier = Modifier.testTag("help_hypergrid_passport_reset_dialog"),
            dismissButton = {
                ThemedButton(
                    onClick = { showResetConfirm = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("help_hypergrid_passport_reset_cancel_btn"),
                ) {
                    Text(viewerStringResource("action_cancel", "Cancel"))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        showResetConfirm = false
                        onClearAll()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("help_hypergrid_passport_reset_confirm_btn"),
                ) {
                    Text(stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_reset_confirm_action))
                }
            },
        ) {
            Text(
                text = stringResource(FeatureSettingsR.string.shell_help_hypergrid_passport_reset_confirm_message),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
