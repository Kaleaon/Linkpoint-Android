package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.labelRes
import kotlinx.coroutines.launch

private enum class MeshScanFilter(val label: String, @param:StringRes val labelRes: Int) {
    ALL("All", labelRes = R.string.enum_mesh_scan_filter_all),
    FLAGGED("Flagged", labelRes = R.string.enum_mesh_scan_filter_flagged),
    REVERSED_NORMALS("Reversed Normals", labelRes = R.string.enum_mesh_scan_filter_reversed_normals),
    INVERTED_UVS("Inverted UVs", labelRes = R.string.enum_mesh_scan_filter_inverted_uvs),
    NEGATIVE_SCALE("Negative Scale", labelRes = R.string.enum_mesh_scan_filter_negative_scale),
}

@Composable
fun MeshAssetIntegrityScannerPanel(
    host: ViewerHost,
    onStatusNotice: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val scope = rememberCoroutineScope()
    val savedEndpoint by host.bugReporter.uploadEndpoint.collectAsStateWithLifecycle()
    val uploadingReports by host.bugReporter.uploadingReports.collectAsStateWithLifecycle()
    var includePrimsAndAvatar by remember { mutableStateOf(true) }
    var scanSummary by remember { mutableStateOf<SceneMeshScanSummary?>(null) }
    var filter by remember { mutableStateOf(MeshScanFilter.ALL) }
    var expandedAssetId by remember { mutableStateOf<String?>(null) }

    val summary = scanSummary
    val subtitle = if (summary == null) {
        stringResource(R.string.shell_bug_report_mesh_scanner_idle_subtitle)
    } else {
        pluralStringResource(
            R.plurals.shell_bug_report_mesh_scanner_summary,
            summary.totalAssetsScanned,
            summary.totalAssetsScanned,
            summary.flaggedCount,
            summary.reversedNormalsCount,
            summary.invertedUvsCount,
            summary.negativeScalingCount,
        )
    }

    ThemedToolPanel(
        title = stringResource(R.string.shell_bug_report_mesh_scanner_title),
        subtitle = subtitle,
        accentColor = if (summary != null && summary.flaggedCount > 0) cs.error else cs.tertiary,
        modifier = Modifier.fillMaxWidth().testTag("mesh_diag_scanner_panel"),
    ) {
        Text(
            text = stringResource(R.string.shell_bug_report_scans_loaded_3d_meshes_sculpt),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = {
                    val result = host.scanLoaded3DMeshes(includePrimsAndAvatar = includePrimsAndAvatar)
                    scanSummary = result
                    onStatusNotice(
                        ctx.resources.getQuantityString(
                            R.plurals.shell_bug_report_mesh_scanned,
                            result.totalAssetsScanned,
                            result.totalAssetsScanned,
                            result.flaggedCount,
                            result.healthyCount,
                        ),
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("mesh_diag_scan_button"),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(
                        if (summary == null) R.string.shell_bug_report_scan_loaded_meshes else R.string.shell_bug_report_rescan_3d_assets,
                    ),
                )
            }
            ThemedHudChip(
                label = stringResource(
                    if (includePrimsAndAvatar) R.string.shell_bug_report_prims_rig_on else R.string.shell_bug_report_meshes_only,
                ),
                checked = includePrimsAndAvatar,
                onClick = {
                    includePrimsAndAvatar = !includePrimsAndAvatar
                    if (scanSummary != null) {
                        scanSummary = host.scanLoaded3DMeshes(includePrimsAndAvatar = includePrimsAndAvatar)
                    }
                },
                modifier = Modifier.testTag("mesh_diag_include_prims_chip"),
            )
        }

        if (summary != null) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLowest,
                borderColor = cs.outlineVariant,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().testTag("mesh_diag_summary_box"),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.shell_bug_report_total_scanned_healthy_flagged, summary.totalAssetsScanned, summary.healthyCount, summary.flaggedCount),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (summary.flaggedCount > 0) cs.error else extra.ok,
                    )
                    Text(
                        text = stringResource(
                            R.string.shell_bug_report_mesh_anomaly_counts,
                            summary.reversedNormalsCount,
                            summary.invertedUvsCount,
                            summary.negativeScalingCount,
                        ),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = cs.onSurface,
                    )
                }
            }

            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                for (f in MeshScanFilter.entries) {
                    val count = when (f) {
                        MeshScanFilter.ALL -> summary.reports.size
                        MeshScanFilter.FLAGGED -> summary.flaggedCount
                        MeshScanFilter.REVERSED_NORMALS -> summary.reversedNormalsCount
                        MeshScanFilter.INVERTED_UVS -> summary.invertedUvsCount
                        MeshScanFilter.NEGATIVE_SCALE -> summary.negativeScalingCount
                    }
                    ThemedHudChip(
                        label = "${stringResource(f.labelRes)} ($count)",
                        selected = filter == f,
                        role = Role.RadioButton,
                        onClick = { filter = f },
                        modifier = Modifier.testTag("mesh_diag_filter_${f.name.lowercase()}"),
                    )
                }
            }

            val visibleReports = remember(summary, filter) {
                when (filter) {
                    MeshScanFilter.ALL -> summary.reports
                    MeshScanFilter.FLAGGED -> summary.reports.filter { !it.isHealthy }
                    MeshScanFilter.REVERSED_NORMALS -> summary.reports.filter { it.hasReversedNormals }
                    MeshScanFilter.INVERTED_UVS -> summary.reports.filter { it.hasInvertedUvs }
                    MeshScanFilter.NEGATIVE_SCALE -> summary.reports.filter { it.hasNegativeScaling }
                }
            }

            if (visibleReports.isEmpty()) {
                Text(
                    text = stringResource(R.string.shell_bug_report_no_3d_assets_matched_the, stringResource(filter.labelRes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (item in visibleReports.take(25)) {
                        MeshAssetReportRow(
                            report = item,
                            expanded = expandedAssetId == item.assetId,
                            onToggleExpand = {
                                expandedAssetId = if (expandedAssetId == item.assetId) null else item.assetId
                            },
                        )
                    }
                }
            }

            var capturedScanReport by remember(summary) { mutableStateOf<BugReport?>(null) }
            fun ensureCapturedScanReport(): BugReport? = capturedScanReport
                ?: host.bugReporter.captureMeshIntegrityScanReport(summary)?.also { capturedScanReport = it }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedButton(
                    onClick = {
                        val md = MeshAssetDiagnostics.formatMarkdownReport(summary)
                        host.bugReporter.copyDiagnosticMarkdownToClipboard(
                            ctx = ctx,
                            label = ctx.getString(R.string.shell_bug_report_mesh_scan_clipboard_label),
                            markdown = md,
                        )
                        onStatusNotice(ctx.getString(R.string.shell_bug_report_mesh_scan_copied))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mesh_diag_copy_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.shell_bug_report_copy_report))
                }
                ThemedButton(
                    enabled = summary.flaggedCount > 0,
                    onClick = {
                        val created = ensureCapturedScanReport()
                        if (created != null) {
                            host.bugReporter.sendBugReportToGitHub(ctx, created)
                            onStatusNotice(ctx.getString(R.string.shell_bug_report_mesh_scan_github_opened))
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mesh_diag_send_github_button"),
                ) {
                    Icon(Icons.Filled.BugReport, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.shell_bug_report_send_bug_report_2))
                }
            }
            if (AutoBugReporter.isValidEndpoint(savedEndpoint)) {
                ThemedButton(
                    enabled = !uploadingReports && summary.flaggedCount > 0,
                    onClick = {
                        val created = ensureCapturedScanReport()
                        if (created != null) {
                            scope.launch {
                                val res = host.bugReporter.uploadReportByIdNow(created.id)
                                onStatusNotice(res.message)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.secondary,
                        contentColor = cs.onSecondary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = ctx.getString(R.string.shell_bug_report_send_mesh_diag_cd) }
                        .testTag("mesh_diag_send_endpoint_button"),
                ) {
                    Icon(Icons.Filled.CloudUpload, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(
                            if (uploadingReports) R.string.shell_bug_report_sending_to_endpoint else R.string.shell_bug_report_send_to_endpoint,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MeshAssetReportRow(
    report: MeshAssetDiagnosticReport,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val borderColor = if (report.isHealthy) cs.outlineVariant else cs.error

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        borderColor = borderColor,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mesh_diag_asset_${report.assetId}"),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .semantics(
                            mergeDescendants = true,
                            properties = AccessibleControlsDefaults.buildStatusSemantics(
                                label = report.name,
                                state = if (report.isHealthy) "Healthy" else "Flagged",
                            ),
                        ),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val meshStatusLabel = stringResource(
                            if (report.isHealthy) R.string.shell_bug_report_status_healthy else R.string.shell_bug_report_status_flagged,
                        )
                        ThemedStatusBadge(
                            label = meshStatusLabel,
                            icon = if (report.isHealthy) Icons.Filled.Check else Icons.Filled.Warning,
                            tone = if (report.isHealthy) StatusBadgeTone.POSITIVE else StatusBadgeTone.ERROR,
                            stateDescriptionText = meshStatusLabel,
                        )
                        Text(
                            text = report.name,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (report.isHealthy) cs.onSurface else cs.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Text(
                        text = stringResource(
                            R.string.shell_bug_report_lod_face_s_v_t,
                            stringResource(report.sourceKind.labelRes()),
                            report.lod,
                            report.faceReports.size,
                            report.totalVertices,
                            report.totalTriangles,
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = cs.onSurfaceVariant,
                    )
                }
                ThemedEntityActionButton(
                    actionLabel = stringResource(
                        if (expanded) R.string.shell_bug_report_hide_metadata else R.string.shell_bug_report_metadata,
                    ),
                    entityName = report.name,
                    onClick = onToggleExpand,
                    style = EntityActionButtonStyle.TEXT,
                )
            }
            Text(
                text = report.summaryMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (report.isHealthy) extra.ok else cs.error,
            )
            if (expanded) {
                ThemedHorizontalDivider()
                val extraMeshDetail = (
                    report.bindShapeDeterminant?.let {
                        " · Bind-Shape Det: ${LocaleFormatters.formatDecimal(it, decimals = 3)}"
                    } ?: ""
                    ) +
                    (
                        if (report.negativeInverseBindJoints.isNotEmpty()) {
                            "\nNegative Inv-Bind Joints: ${report.negativeInverseBindJoints.joinToString()}"
                        } else {
                            ""
                        }
                        )
                val invertedRepeatSuffix = if (report.negativeTextureRepeatFaces.isNotEmpty()) {
                    "\n" + stringResource(
                        R.string.shell_bug_report_inverted_repeat_faces,
                        report.negativeTextureRepeatFaces.joinToString(),
                    )
                } else {
                    ""
                }
                Text(
                    text = stringResource(
                        R.string.shell_bug_report_mesh_asset_detail,
                        report.assetId,
                        LocaleFormatters.formatDecimal(report.objectScale.x, decimals = 3),
                        LocaleFormatters.formatDecimal(report.objectScale.y, decimals = 3),
                        LocaleFormatters.formatDecimal(report.objectScale.z, decimals = 3),
                        extraMeshDetail,
                    ) + invertedRepeatSuffix,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                    color = cs.onSurface,
                )
                for (f in report.faceReports) {
                    val faceFlagged = f.hasReversedNormals || f.zeroOrNaNNormalCount > 0 || f.nonFiniteOrExtremeUvCount > 0
                    val faceStatusPrefix = stringResource(
                        if (faceFlagged) R.string.shell_bug_report_face_flagged_prefix else R.string.shell_bug_report_face_ok_prefix,
                    )
                    Text(
                        text = pluralStringResource(
                            R.plurals.shell_bug_report_mesh_face_detail,
                            f.invertedUvTriangleCount,
                            faceStatusPrefix,
                            f.faceIndex,
                            f.vertexCount,
                            f.triangleCount,
                            f.degenerateTriangleCount,
                            LocaleFormatters.formatDecimal(f.reversedNormalRatio * 100f, decimals = 1, template = "%s%%"),
                            f.windingMismatchTriangleCount,
                            f.inwardCentroidTriangleCount,
                            LocaleFormatters.formatDecimal(f.invertedUvRatio * 100f, decimals = 1, template = "%s%%"),
                            f.invertedUvTriangleCount,
                            LocaleFormatters.formatDecimal(f.uvMin[0], decimals = 2),
                            LocaleFormatters.formatDecimal(f.uvMin[1], decimals = 2),
                            LocaleFormatters.formatDecimal(f.uvMax[0], decimals = 2),
                            LocaleFormatters.formatDecimal(f.uvMax[1], decimals = 2),
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                        ),
                        color = if (faceFlagged) cs.error else cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
