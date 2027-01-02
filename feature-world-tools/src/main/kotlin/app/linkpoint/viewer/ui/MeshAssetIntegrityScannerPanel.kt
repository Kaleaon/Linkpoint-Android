package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.world.labelRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

const val MESH_SCAN_PAGE_SIZE = 25

private enum class MeshScanFilter(val label: String, @param:StringRes val labelRes: Int) {
    ALL("All", labelRes = FeatureWorldToolsR.string.enum_mesh_scan_filter_all),
    FLAGGED("Flagged", labelRes = FeatureWorldToolsR.string.enum_mesh_scan_filter_flagged),
    REVERSED_NORMALS("Reversed Normals", labelRes = FeatureWorldToolsR.string.enum_mesh_scan_filter_reversed_normals),
    INVERTED_UVS("Inverted UVs", labelRes = FeatureWorldToolsR.string.enum_mesh_scan_filter_inverted_uvs),
    NEGATIVE_SCALE("Negative Scale", labelRes = FeatureWorldToolsR.string.enum_mesh_scan_filter_negative_scale),
}

@Composable
fun MeshAssetIntegrityScannerPanel(
    host: ViewerHost,
    onStatusNotice: (String) -> Unit = {},
) {
    MeshAssetIntegrityScannerPanelContent(
        host = host,
        onStatusNotice = onStatusNotice,
    )
}

@Composable
fun MeshAssetIntegrityScannerPanelContent(
    host: ViewerHost,
    onStatusNotice: (String) -> Unit = {},
    isConstrainedTier: Boolean? = null,
    scanDispatcher: CoroutineDispatcher = Dispatchers.Default,
    scanMeshes: (Boolean, () -> Boolean) -> SceneMeshScanSummary = { includePrims, isCancelled ->
        host.scanLoaded3DMeshes(includePrimsAndAvatar = includePrims, isCancelled = isCancelled)
    },
    formatMarkdown: (SceneMeshScanSummary) -> String = { summary ->
        MeshAssetDiagnostics.formatMarkdownReport(summary)
    },
    uploadReportById: suspend (String) -> AutoBugReporter.SingleUploadResult = { reportId ->
        host.bugReporter.uploadReportByIdNow(reportId)
    },
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val scope = rememberCoroutineScope()
    val savedEndpoint by host.bugReporter.uploadEndpoint.collectAsStateWithLifecycle()
    val uploadingReports by host.bugReporter.uploadingReports.collectAsStateWithLifecycle()
    val observedDeviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val effectiveIsConstrainedTier = isConstrainedTier ?: (observedDeviceTier == DeviceTier.CONSTRAINED)
    var includePrimsAndAvatar by remember(effectiveIsConstrainedTier) {
        mutableStateOf(!effectiveIsConstrainedTier)
    }
    var scanSummary by remember { mutableStateOf<SceneMeshScanSummary?>(null) }
    var filter by remember { mutableStateOf(MeshScanFilter.ALL) }
    var expandedAssetId by remember { mutableStateOf<String?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var activeScanJob by remember { mutableStateOf<Job?>(null) }
    var scanRequestSeq by remember { mutableLongStateOf(0L) }
    var scanCompletedSeq by remember { mutableLongStateOf(0L) }

    fun clearScanState() {
        scanRequestSeq += 1L
        activeScanJob?.cancel()
        activeScanJob = null
        isScanning = false
        scanSummary = null
        expandedAssetId = null
    }

    DisposableEffect(Unit) {
        onDispose {
            clearScanState()
        }
    }

    LaunchedEffect(host) {
        host.meshScanTrimSignal.drop(1).collect {
            clearScanState()
        }
    }

    fun launchScan(includePrims: Boolean, emitNotice: Boolean) {
        activeScanJob?.cancel()
        val requestSeq = ++scanRequestSeq
        isScanning = true
        activeScanJob = scope.launch {
            try {
                val result = withContext(scanDispatcher) {
                    scanMeshes(includePrims) { !coroutineContext.isActive }
                }
                if (coroutineContext.isActive && scanRequestSeq == requestSeq) {
                    scanSummary = result
                    scanCompletedSeq = requestSeq
                    expandedAssetId = null
                    if (emitNotice) {
                        onStatusNotice(
                            ctx.resources.getQuantityString(
                                FeatureWorldToolsR.plurals.shell_bug_report_mesh_scanned,
                                result.totalAssetsScanned,
                                result.totalAssetsScanned,
                                result.flaggedCount,
                                result.healthyCount,
                            ),
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } finally {
                if (scanRequestSeq == requestSeq) {
                    isScanning = false
                    activeScanJob = null
                }
            }
        }
    }

    val summary = scanSummary
    val subtitle = if (summary == null) {
        stringResource(FeatureWorldToolsR.string.shell_bug_report_mesh_scanner_idle_subtitle)
    } else {
        pluralStringResource(
            FeatureWorldToolsR.plurals.shell_bug_report_mesh_scanner_summary,
            summary.totalAssetsScanned,
            summary.totalAssetsScanned,
            summary.flaggedCount,
            summary.reversedNormalsCount,
            summary.invertedUvsCount,
            summary.negativeScalingCount,
        )
    }

    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.shell_bug_report_mesh_scanner_title),
        subtitle = subtitle,
        accentColor = if (summary != null && summary.flaggedCount > 0) cs.error else cs.tertiary,
        modifier = Modifier.fillMaxWidth().testTag("mesh_diag_scanner_panel"),
    ) {
        Text(
            text = stringResource(FeatureWorldToolsR.string.shell_bug_report_scans_loaded_3d_meshes_sculpt),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        val effectiveFontScale = currentEffectiveFontScale()
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            MovableReflowRowOrColumn(
                useRow = !isCompactActionBarSpace(
                    maxWidth = maxWidth,
                    fontScale = effectiveFontScale,
                ),
                horizontalSpacing = listSpacing,
                verticalSpacing = listSpacing,
                primaryRowModifier = { Modifier.weight(1f) },
                secondaryRowModifier = { Modifier },
                primaryColumnModifier = { Modifier.fillMaxWidth() },
                secondaryColumnModifier = { Modifier.fillMaxWidth() },
                primaryContent = { buttonModifier ->
                    ThemedButton(
                        enabled = !isScanning,
                        onClick = {
                            launchScan(includePrims = includePrimsAndAvatar, emitNotice = true)
                        },
                        modifier = buttonModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mesh_diag_scan_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null)
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            stringResource(
                                when {
                                    isScanning -> FeatureWorldToolsR.string.shell_bug_report_mesh_scanning
                                    summary == null -> FeatureWorldToolsR.string.shell_bug_report_scan_loaded_meshes
                                    else -> FeatureWorldToolsR.string.shell_bug_report_rescan_3d_assets
                                },
                            ),
                        )
                    }
                },
                secondaryContent = { chipModifier ->
                    ThemedChip(
                        label = stringResource(
                            if (includePrimsAndAvatar) FeatureWorldToolsR.string.shell_bug_report_prims_rig_on else FeatureWorldToolsR.string.shell_bug_report_meshes_only,
                        ),
                        checked = includePrimsAndAvatar,
                        onClick = {
                            val nextInclude = !includePrimsAndAvatar
                            includePrimsAndAvatar = nextInclude
                            if (scanSummary != null || isScanning) {
                                launchScan(includePrims = nextInclude, emitNotice = false)
                            }
                        },
                        modifier = chipModifier.testTag("mesh_diag_include_prims_chip"),
                    )
                },
            )
        }

        if (isScanning) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(FeatureWorldToolsR.string.shell_bug_report_mesh_scanning),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mesh_diag_scanning_indicator"),
            )
        }

        if (summary != null) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLowest,
                shape = LocalLinkpointLook.current.tileShape,
                modifier = Modifier.fillMaxWidth().testTag("mesh_diag_summary_box"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.shell_bug_report_total_scanned_healthy_flagged, summary.totalAssetsScanned, summary.healthyCount, summary.flaggedCount),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (summary.flaggedCount > 0) contentCs.error else extra.ok,
                    )
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.shell_bug_report_mesh_anomaly_counts,
                            summary.reversedNormalsCount,
                            summary.invertedUvsCount,
                            summary.negativeScalingCount,
                        ),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = contentCs.onSurface,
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
                    ThemedChip(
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
            var visibleLimit by remember(summary, filter, scanCompletedSeq) {
                mutableIntStateOf(MESH_SCAN_PAGE_SIZE)
            }

            if (visibleReports.isEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.shell_bug_report_no_3d_assets_matched_the, stringResource(filter.labelRes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                val shownCount = minOf(visibleLimit, visibleReports.size)
                val remainingCount = (visibleReports.size - shownCount).coerceAtLeast(0)
                val nextBatchCount = minOf(MESH_SCAN_PAGE_SIZE, remainingCount)

                if (visibleReports.size > MESH_SCAN_PAGE_SIZE) {
                    Text(
                        text = pluralStringResource(
                            FeatureWorldToolsR.plurals.shell_bug_report_mesh_showing_count,
                            visibleReports.size,
                            shownCount,
                            visibleReports.size,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("mesh_diag_pagination_count"),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    for (item in visibleReports.take(shownCount)) {
                        MeshAssetReportRow(
                            report = item,
                            expanded = expandedAssetId == item.assetId,
                            onToggleExpand = {
                                expandedAssetId = if (expandedAssetId == item.assetId) null else item.assetId
                            },
                        )
                    }
                }

                if (remainingCount > 0) {
                    ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                        ThemedButton(
                            onClick = { visibleLimit += MESH_SCAN_PAGE_SIZE },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mesh_diag_show_more_button"),
                        ) {
                            Text(
                                pluralStringResource(
                                    FeatureWorldToolsR.plurals.shell_bug_report_mesh_show_more,
                                    nextBatchCount,
                                    nextBatchCount,
                                ),
                            )
                        }
                        if (remainingCount > MESH_SCAN_PAGE_SIZE) {
                            ThemedButton(
                                onClick = { visibleLimit = visibleReports.size },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mesh_diag_show_all_button"),
                            ) {
                                Text(
                                    stringResource(
                                        FeatureWorldToolsR.string.shell_bug_report_mesh_show_all,
                                        visibleReports.size,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            var capturedScanReport by remember(summary, scanCompletedSeq) { mutableStateOf<BugReport?>(null) }
            var isPreparingReport by remember(summary, scanCompletedSeq) { mutableStateOf(false) }
            suspend fun ensureCapturedScanReport(): BugReport? = capturedScanReport
                ?: withContext(scanDispatcher) {
                    host.bugReporter.captureMeshIntegrityScanReport(summary)
                }?.also { capturedScanReport = it }

            fun reportFailureNotice(t: Throwable) {
                val detail = t.toUserFacingError(
                    context = ctx,
                    fallbackResId = FeatureWorldToolsR.string.shell_bug_report_mesh_upload_error_unknown,
                    logTag = "MeshAssetIntegrityScanner",
                )
                onStatusNotice(
                    ctx.getString(FeatureWorldToolsR.string.shell_bug_report_mesh_upload_failed_fallback, detail),
                )
            }

            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    enabled = !isPreparingReport,
                    onClick = {
                        scope.launch {
                            isPreparingReport = true
                            try {
                                val md = withContext(scanDispatcher) {
                                    formatMarkdown(summary)
                                }
                                host.bugReporter.copyDiagnosticMarkdownToClipboard(
                                    ctx = ctx,
                                    label = ctx.getString(FeatureWorldToolsR.string.shell_bug_report_mesh_scan_clipboard_label),
                                    markdown = md,
                                )
                                onStatusNotice(ctx.getString(FeatureWorldToolsR.string.shell_bug_report_mesh_scan_copied))
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                reportFailureNotice(t)
                            } finally {
                                isPreparingReport = false
                            }
                        }
                    },
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mesh_diag_copy_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Action.Copy, contentDescription = null)
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.shell_bug_report_copy_report))
                }
                ThemedButton(
                    enabled = !isPreparingReport && summary.flaggedCount > 0,
                    onClick = {
                        scope.launch {
                            isPreparingReport = true
                            try {
                                val created = ensureCapturedScanReport()
                                if (created != null) {
                                    host.bugReporter.sendBugReportToGitHub(ctx, created)
                                    onStatusNotice(ctx.getString(FeatureWorldToolsR.string.shell_bug_report_mesh_scan_github_opened))
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                reportFailureNotice(t)
                            } finally {
                                isPreparingReport = false
                            }
                        }
                    },
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mesh_diag_send_github_button"),
                ) {
                    Icon(LinkpointIcons.System.BugReport, contentDescription = null)
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.shell_bug_report_send_bug_report_2))
                }
            }
            if (AutoBugReporter.isValidEndpoint(savedEndpoint)) {
                ThemedButton(
                    enabled = !uploadingReports && !isPreparingReport && summary.flaggedCount > 0,
                    onClick = {
                        scope.launch {
                            isPreparingReport = true
                            try {
                                val created = ensureCapturedScanReport()
                                if (created != null) {
                                    val res = uploadReportById(created.id)
                                    onStatusNotice(res.message)
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                reportFailureNotice(t)
                            } finally {
                                isPreparingReport = false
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
                        .semantics { contentDescription = ctx.getString(FeatureWorldToolsR.string.shell_bug_report_send_mesh_diag_cd) }
                        .testTag("mesh_diag_send_endpoint_button"),
                ) {
                    Icon(LinkpointIcons.System.CloudUpload, contentDescription = null)
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(
                        stringResource(
                            if (uploadingReports) ViewerResourceBridge.stringResByName("shell_bug_report_sending_to_endpoint", "Sending Report…") else ViewerResourceBridge.stringResByName("shell_bug_report_send_to_endpoint", "Send Diagnostic Report"),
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
    val meshStatusLabel = stringResource(
        if (report.isHealthy) FeatureWorldToolsR.string.shell_bug_report_status_healthy else FeatureWorldToolsR.string.shell_bug_report_status_flagged,
    )

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        borderColor = borderColor,
        shape = LocalLinkpointLook.current.tileShape,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mesh_diag_asset_${report.assetId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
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
                                state = meshStatusLabel,
                            ),
                        ),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        ThemedStatusBadge(
                            label = meshStatusLabel,
                            icon = if (report.isHealthy) LinkpointIcons.Status.Confirm else LinkpointIcons.Status.Warning,
                            tone = if (report.isHealthy) StatusBadgeTone.POSITIVE else StatusBadgeTone.ERROR,
                            stateDescriptionText = meshStatusLabel,
                        )
                        Text(
                            text = report.name,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (report.isHealthy) contentCs.onSurface else contentCs.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Text(
                        text = pluralStringResource(
                            ViewerResourceBridge.pluralResByName("shell_bug_report_lod_face_s_v_t", "%1\$s · LOD %2\$s · %3\$d face · %4\$sv / %5\$st", "%1\$s · LOD %2\$s · %3\$d faces · %4\$sv / %5\$st"),
                            report.faceReports.size,
                            stringResource(report.sourceKind.labelRes()),
                            report.lod,
                            report.faceReports.size,
                            report.totalVertices,
                            report.totalTriangles,
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = contentCs.onSurfaceVariant,
                    )
                }
                ThemedEntityActionButton(
                    actionLabel = stringResource(
                        if (expanded) FeatureWorldToolsR.string.shell_bug_report_hide_metadata else FeatureWorldToolsR.string.shell_bug_report_metadata,
                    ),
                    entityName = report.name,
                    onClick = onToggleExpand,
                    style = EntityActionButtonStyle.TEXT,
                )
            }
            Text(
                text = report.summaryMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (report.isHealthy) extra.ok else contentCs.error,
            )
            if (expanded) {
                ThemedHorizontalDivider()
                val bindShapeSuffix = report.bindShapeDeterminant?.let {
                    " · " + stringResource(
                        FeatureWorldToolsR.string.shell_bug_report_mesh_bind_shape_det,
                        LocaleFormatters.formatDecimal(it, decimals = 3),
                    )
                } ?: ""
                val negativeInvBindSuffix = if (report.negativeInverseBindJoints.isNotEmpty()) {
                    "\n" + stringResource(
                        FeatureWorldToolsR.string.shell_bug_report_mesh_negative_inv_bind_joints,
                        report.negativeInverseBindJoints.joinToString(),
                    )
                } else {
                    ""
                }
                val extraMeshDetail = bindShapeSuffix + negativeInvBindSuffix
                val invertedRepeatSuffix = if (report.negativeTextureRepeatFaces.isNotEmpty()) {
                    "\n" + stringResource(
                        FeatureWorldToolsR.string.shell_bug_report_inverted_repeat_faces,
                        report.negativeTextureRepeatFaces.joinToString(),
                    )
                } else {
                    ""
                }
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.shell_bug_report_mesh_asset_detail,
                        report.assetId,
                        LocaleFormatters.formatDecimal(report.objectScale.x, decimals = 3),
                        LocaleFormatters.formatDecimal(report.objectScale.y, decimals = 3),
                        LocaleFormatters.formatDecimal(report.objectScale.z, decimals = 3),
                        extraMeshDetail,
                    ) + invertedRepeatSuffix,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                    color = contentCs.onSurface,
                )
                for (f in report.faceReports) {
                    val faceFlagged = f.hasReversedNormals || f.zeroOrNaNNormalCount > 0 || f.nonFiniteOrExtremeUvCount > 0
                    val faceStatusPrefix = stringResource(
                        if (faceFlagged) FeatureWorldToolsR.string.shell_bug_report_face_flagged_prefix else ViewerResourceBridge.stringResByName("shell_bug_report_face_ok_prefix", "\"[OK] \""),
                    )
                    Text(
                        text = pluralStringResource(
                            FeatureWorldToolsR.plurals.shell_bug_report_mesh_face_detail,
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
                        color = if (faceFlagged) contentCs.error else contentCs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
