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
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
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
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerStringResource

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
@ReadOnlyComposable
fun gridHealthStatusLabel(status: GridHealthStatus?): String = when (status) {
    GridHealthStatus.ONLINE -> viewerStringResource("shell_help_grid_health_online", "Online")
    GridHealthStatus.DEGRADED -> viewerStringResource("shell_help_grid_health_degraded", "Degraded")
    GridHealthStatus.UNREACHABLE -> viewerStringResource("shell_help_grid_health_offline", "Offline")
    GridHealthStatus.LOCAL, null -> viewerStringResource("shell_help_grid_health_unknown", "Checking")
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
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val itemSpacing = LocalLinkpointDensity.current.itemSpacing

    ThemedToolPanel(
        title = viewerStringResource("shell_help_multi_grid_health_title", "Multi-Grid Health"),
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
                Text(viewerStringResource("shell_help_multi_grid_health_refresh_all", "Refresh All"))
            }
        },
    ) {
        if (grids.isEmpty()) {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                surface = StateBlockSurface.INLINE,
                icon = LinkpointIcons.World.PublicGlobe,
                title = viewerStringResource("shell_help_multi_grid_health_empty_title", "No saved grids"),
                message = viewerStringResource(
                    "shell_help_multi_grid_health_empty_message",
                    "Add an online grid on the login screen to monitor its status here.",
                ),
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
                        shape = MaterialTheme.shapes.small,
                        border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("help_multi_grid_health_row_${grid.key}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(density.cardPadding),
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
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            val latencyMs = result?.latencyMs
                            if (latencyMs != null) {
                                Text(
                                    text = viewerStringResource(
                                        "shell_help_grid_health_latency_ms",
                                        "%1\$d ms",
                                        latencyMs,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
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
    copiedNotice: String? = null,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val itemSpacing = LocalLinkpointDensity.current.itemSpacing
    var showResetConfirm by remember { mutableStateOf(false) }

    ThemedToolPanel(
        title = viewerStringResource("shell_help_hypergrid_passport_title", "Hypergrid Passport"),
        subtitle = viewerStringResource(
            "shell_help_hypergrid_passport_subtitle",
            "Cross-grid destinations visited on this account",
        ),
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
                    Text(viewerStringResource("shell_help_hypergrid_passport_reset", "Reset Passport"))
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
                title = viewerStringResource("shell_help_hypergrid_passport_empty_title", "No passport stamps yet"),
                message = viewerStringResource(
                    "shell_help_hypergrid_passport_empty_message",
                    "Complete a Hypergrid hop to another OpenSim grid to record a stamp here.",
                ),
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("help_hypergrid_passport_empty"),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                for (entry in entries) {
                    val targetSummary = "${entry.regionName} (${entry.gridHost})"
                    ThemedSurface(
                        shape = MaterialTheme.shapes.small,
                        border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("help_hypergrid_passport_entry_${entry.id}"),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(density.cardPadding),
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
                                        color = cs.onSurfaceVariant,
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
                                            viewerStringResource(
                                                "shell_help_hypergrid_passport_unpin_cd",
                                                "Unpin %1\$s",
                                                targetSummary,
                                            )
                                        } else {
                                            viewerStringResource(
                                                "shell_help_hypergrid_passport_pin_cd",
                                                "Pin %1\$s",
                                                targetSummary,
                                            )
                                        },
                                        tint = if (entry.pinned) cs.primary else cs.onSurfaceVariant,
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
                                        contentDescription = viewerStringResource(
                                            "shell_help_hypergrid_passport_remove_cd",
                                            "Remove %1\$s",
                                            targetSummary,
                                        ),
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                Text(
                                    text = viewerStringResource(
                                        "shell_help_hypergrid_passport_visits",
                                        "Visits: %1\$d",
                                        entry.visitCount,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                                if (entry.pinned) {
                                    ThemedStatusBadge(
                                        label = viewerStringResource(
                                            "shell_help_hypergrid_passport_pinned_badge",
                                            "Pinned",
                                        ),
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
                                    Text(viewerStringResource("shell_help_hypergrid_passport_hop_back", "Hop Back"))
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
                                    Text(viewerStringResource("shell_help_hypergrid_passport_copy_hop", "Copy hop://"))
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
            title = viewerStringResource(
                "shell_help_hypergrid_passport_reset_confirm_title",
                "Reset Hypergrid Passport?",
            ),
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
                    Text(viewerStringResource("shell_help_hypergrid_passport_reset_confirm_action", "Reset"))
                }
            },
        ) {
            Text(
                text = viewerStringResource(
                    "shell_help_hypergrid_passport_reset_confirm_message",
                    "Remove all recorded Hypergrid passport stamps for this account?",
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
