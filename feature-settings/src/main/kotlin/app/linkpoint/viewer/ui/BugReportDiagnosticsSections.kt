package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.labelRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.linkpoint.feature.settings.R as FeatureSettingsR

class DiagnosticsSectionsState(
    val host: ViewerHost,
    val ctx: android.content.Context,
    val cs: ColorScheme,
    val extra: LinkpointColors,
    val scope: CoroutineScope,
    val session: ViewerSession,
    val connState: ConnectionState,
    val region: RegionInfo?,
    val caps: Map<String, String>,
    val reports: List<BugReport>,
    val profileReports: List<BugReport>,
    val filteredReports: List<BugReport>,
    val pendingCount: Int,
    val sentCount: Int,
    val failedCount: Int,
    val autoCapture: Boolean,
    val autoUpload: Boolean,
    val autoSaveDownloads: Boolean,
    val uploadingReports: Boolean,
    val lastUploadSummary: String?,
    val lastDownloadsExport: String?,
    val savedEndpoint: String,
    val cachedViewportSnap: CapturedSnapshot?,
    val activeSnapshot: CapturedSnapshot?,
    val density: app.linkpoint.viewer.theme.ResolvedDensityTokens,
    val customGrids: List<app.linkpoint.core.login.Grid>,
    val gridProfileFilter: String?,
    val clipboard: androidx.compose.ui.platform.Clipboard,
    val listSpacing: androidx.compose.ui.unit.Dp,
    val cardPadding: androidx.compose.ui.unit.Dp,
    val snack: SnackbarHostState,
    val pickSnapshot: () -> Unit,
    val getEndpointDraft: () -> String,
    val setEndpointDraft: (String) -> Unit,
    val getManualTitle: () -> String,
    val setManualTitle: (String) -> Unit,
    val getManualNotes: () -> String,
    val setManualNotes: (String) -> Unit,
    val getIncludeFull3dScene: () -> Boolean,
    val setIncludeFull3dScene: (Boolean) -> Unit,
    val getIncludeSnapshotAttachment: () -> Boolean,
    val setIncludeSnapshotAttachment: (Boolean) -> Unit,
    val getPickedSnapshot: () -> CapturedSnapshot?,
    val setPickedSnapshot: (CapturedSnapshot?) -> Unit,
    val getSubmittingManualReport: () -> Boolean,
    val setSubmittingManualReport: (Boolean) -> Unit,
    val getSeverityFilter: () -> BugReportSeverity?,
    val setSeverityFilter: (BugReportSeverity?) -> Unit,
    val getStatusNotice: () -> String?,
    val setStatusNotice: (String?) -> Unit,
) {
    var endpointDraft: String
        get() = getEndpointDraft()
        set(value) = setEndpointDraft(value)
    var manualTitle: String
        get() = getManualTitle()
        set(value) = setManualTitle(value)
    var manualNotes: String
        get() = getManualNotes()
        set(value) = setManualNotes(value)
    var includeFull3dScene: Boolean
        get() = getIncludeFull3dScene()
        set(value) = setIncludeFull3dScene(value)
    var includeSnapshotAttachment: Boolean
        get() = getIncludeSnapshotAttachment()
        set(value) = setIncludeSnapshotAttachment(value)
    var pickedSnapshot: CapturedSnapshot?
        get() = getPickedSnapshot()
        set(value) = setPickedSnapshot(value)
    var submittingManualReport: Boolean
        get() = getSubmittingManualReport()
        set(value) = setSubmittingManualReport(value)
    var severityFilter: BugReportSeverity?
        get() = getSeverityFilter()
        set(value) = setSeverityFilter(value)
    var statusNotice: String?
        get() = getStatusNotice()
        set(value) = setStatusNotice(value)
}

@Composable
fun DiagnosticsSessionCard(state: DiagnosticsSectionsState) {
    with(state) {
        val context = LocalContext.current
        val appVersion = remember(context) { app.linkpoint.viewer.AppVersion.read(context) }
        val activeGrid = remember(host.prefs.gridKey, customGrids) {
            app.linkpoint.core.login.Grid.byKey(host.prefs.gridKey, customGrids)
        }
        val systemInfoCopiedMsg = stringResource(FeatureSettingsR.string.diagnostics_system_info_copied)
        val systemInfoClipLabel = stringResource(FeatureSettingsR.string.shell_bug_report_system_info_clipboard_label)
        val profileLabel = when (gridProfileFilter?.lowercase()) {
            "aditi" -> stringResource(FeatureSettingsR.string.shell_bug_report_grid_aditi_label)
            "agni" -> stringResource(FeatureSettingsR.string.shell_bug_report_grid_agni_label)
            else -> null
        }
        ThemedToolPanel(
            title = if (profileLabel != null) {
                stringResource(FeatureSettingsR.string.shell_bug_report_session_diag_profile_title, profileLabel)
            } else {
                stringResource(FeatureSettingsR.string.shell_bug_report_session_diag_title)
            },
            subtitle = "${stringResource(connState.labelRes())} · ${region?.name ?: stringResource(FeatureSettingsR.string.shell_bug_report_no_region)}",
            modifier = Modifier.testTag(
                if (gridProfileFilter != null) {
                    "diagnostics_profile_${gridProfileFilter.lowercase()}"
                } else {
                    "diagnostics_session_panel"
                },
            ),
        ) {
            if (profileLabel != null) {
                Text(
                    text = viewerPluralStringResource(
                        "shell_bug_report_env_profile_matches",
                        "Environment Profile: %1\$s · %2\$d matching report",
                        "Environment Profile: %1\$s · %2\$d matching reports",
                        profileReports.size,
                        profileLabel,
                        profileReports.size,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                )
            }
            Text(viewerStringResource("shell_bug_report_viewer", "Viewer: %1\$s %2\$s (%3\$s)", app.linkpoint.core.ViewerIdentity.CHANNEL, appVersion.versionName, appVersion.versionCode), style = MaterialTheme.typography.bodySmall)
            Text(viewerStringResource("shell_bug_report_circuit", "Circuit: %1\$s", session.currentCircuit?.remote ?: "—"), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(FeatureSettingsR.string.shell_bug_report_region_handle, region?.name ?: "—", region?.handle ?: "—"), style = MaterialTheme.typography.bodySmall)
            val capsSummary = if (caps.isEmpty()) {
                stringResource(FeatureSettingsR.string.shell_bug_report_none_loaded)
            } else {
                caps.keys.sorted().take(10).joinToString()
            }
            Text(
                stringResource(FeatureSettingsR.string.shell_bug_report_capabilities, caps.size, capsSummary),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            ThemedButton(
                onClick = {
                    val formatted = SystemInfoFormatter.format(
                        SystemInfoSnapshot(
                            viewerChannel = app.linkpoint.core.ViewerIdentity.CHANNEL,
                            versionName = appVersion.versionName,
                            versionCode = appVersion.versionCode,
                            gridLabel = activeGrid.label,
                            connectionState = connState.name,
                            regionName = region?.name,
                            regionHandle = region?.handle,
                            circuitRemote = session.currentCircuit?.remote?.toString(),
                            capabilityCount = caps.size,
                            androidRelease = android.os.Build.VERSION.RELEASE ?: "—",
                            androidSdkInt = android.os.Build.VERSION.SDK_INT,
                        ),
                    )
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipData.newPlainText(systemInfoClipLabel, formatted).toClipEntry(),
                        )
                        statusNotice = systemInfoCopiedMsg
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("diagnostics_copy_system_info_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Copy,
                    contentDescription = null,
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(FeatureSettingsR.string.diagnostics_copy_system_info))
            }
        }
    }
}

@Composable
fun BugReportingSettingsCard(state: DiagnosticsSectionsState) {
    with(state) {
        ThemedToolPanel(
            title = stringResource(FeatureSettingsR.string.shell_bug_report_auto_reporting_title),
            subtitle = viewerPluralStringResource(
                "shell_bug_report_auto_reporting_subtitle",
                "%1\$d captured · %2\$d pending · %3\$d sent · %4\$d failed",
                "%1\$d captured · %2\$d pending · %3\$d sent · %4\$d failed",
                profileReports.size,
                profileReports.size,
                pendingCount,
                sentCount,
                failedCount,
            ),
            accentColor = cs.primary,
        ) {
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.shell_bug_report_auto_capture_title),
                summary = stringResource(FeatureSettingsR.string.shell_bug_report_auto_capture_summary),
                checked = autoCapture,
                onCheckedChange = { host.bugReporter.setAutoCaptureEnabled(it) },
                modifier = Modifier.testTag("bug_auto_capture_switch"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.shell_bug_report_auto_save_title),
                summary = stringResource(FeatureSettingsR.string.shell_bug_report_auto_save_summary),
                checked = autoSaveDownloads,
                onCheckedChange = { host.bugReporter.setAutoSaveToDownloadsEnabled(it) },
                modifier = Modifier.testTag("bug_auto_save_downloads_switch"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.shell_bug_report_auto_upload_title),
                summary = stringResource(FeatureSettingsR.string.shell_bug_report_auto_upload_summary),
                checked = autoUpload,
                onCheckedChange = { host.bugReporter.setAutoUploadEnabled(it) },
                modifier = Modifier.testTag("bug_auto_upload_switch"),
            )
            Text(
                text = stringResource(
                    if (host.bugReporter.hasConfiguredAppKey) {
                        FeatureSettingsR.string.shell_bug_report_ingest_key_configured
                    } else {
                        FeatureSettingsR.string.shell_bug_report_ingest_key_not_configured
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            val isInvalidEndpoint =
                endpointDraft.isNotBlank() && !AutoBugReporter.isValidEndpoint(endpointDraft)
            val endpointError =
                if (isInvalidEndpoint) {
                    stringResource(FeatureSettingsR.string.shell_bug_report_endpoint_must_be_a_valid)
                } else {
                    null
                }
            ThemedTextField(
                value = endpointDraft,
                onValueChange = { endpointDraft = it },
                label = { Text(stringResource(FeatureSettingsR.string.shell_bug_report_bug_collector_https_endpoint)) },
                placeholder = { Text(AutoBugReporter.DEFAULT_ENDPOINT) },
                singleLine = true,
                isError = isInvalidEndpoint,
                errorMessage = endpointError,
                supportingText = {
                    if (endpointError != null) {
                        Text(
                            text = endpointError,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bug_endpoint_input"),
            )
            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = density.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = {
                        if (endpointDraft.isBlank() || AutoBugReporter.isValidEndpoint(endpointDraft)) {
                            host.bugReporter.setUploadEndpoint(endpointDraft)
                            statusNotice = ctx.getString(if (endpointDraft.isBlank()) FeatureSettingsR.string.shell_bug_report_endpoint_cleared else FeatureSettingsR.string.shell_bug_report_endpoint_saved)
                        }
                    },
                    modifier = itemModifier
                        .heightIn(min = 48.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("bug_save_endpoint"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(FeatureSettingsR.string.shell_bug_report_save_endpoint))
                }
                ThemedButton(
                    onClick = {
                        host.bugReporter.captureEvent(
                            severity = BugReportSeverity.NON_FATAL_ERROR,
                            title = ctx.getString(FeatureSettingsR.string.shell_bug_report_diagnostic_test_title),
                            message = ctx.getString(FeatureSettingsR.string.shell_bug_report_diagnostic_test_message),
                            details = "test_token=secret12345 user=pilot@example.com host=10.24.0.8",
                        )
                        statusNotice = ctx.getString(FeatureSettingsR.string.shell_bug_report_captured_test)
                    },
                    modifier = itemModifier
                        .heightIn(min = 48.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("bug_test_capture"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.System.DebugConsole, contentDescription = null)
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureSettingsR.string.shell_bug_report_test_capture))
                }
            }
            if (AutoBugReporter.isValidEndpoint(savedEndpoint)) {
                ThemedButton(
                    enabled = !uploadingReports && (pendingCount + failedCount) > 0,
                    onClick = {
                        host.bugReporter.uploadPendingReportsAsync()
                        val totalPending = pendingCount + failedCount
                        statusNotice = ctx.resources.getQuantityString(
                            ViewerResourceBridge.pluralResByName("shell_bug_report_sending_pending", "Sending %1\$d pending report to reporting endpoint…", "Sending %1\$d pending reports to reporting endpoint…"),
                            totalPending,
                            totalPending,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = ctx.getString(FeatureSettingsR.string.shell_bug_report_send_pending_now_cd) }
                        .testTag("bug_upload_pending_now"),
                ) {
                    Icon(LinkpointIcons.System.CloudUpload, contentDescription = null)
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(
                        if (uploadingReports) {
                            stringResource(FeatureSettingsR.string.shell_bug_report_sending_reports)
                        } else {
                            stringResource(FeatureSettingsR.string.shell_bug_report_send_pending_now, pendingCount + failedCount)
                        },
                    )
                }
            }
            lastUploadSummary?.let { summaryText ->
                Text(
                    text = stringResource(FeatureSettingsR.string.shell_bug_report_reporting, summaryText),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
            lastDownloadsExport?.let { exportText ->
                Text(
                    text = viewerStringResource("shell_bug_report_downloads", "Downloads: %1\$s", exportText),
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.ok,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
            statusNotice?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.ok,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
        }
    }
}

@Composable
fun ManualBugReportCard(state: DiagnosticsSectionsState) {
    with(state) {
        val manualPreviewMaxPx = with(LocalDensity.current) { 180.dp.roundToPx().coerceAtLeast(1) }
        var activePreviewBitmap by remember(activeSnapshot, includeSnapshotAttachment, manualPreviewMaxPx) {
            mutableStateOf<ImageBitmap?>(null)
        }
        LaunchedEffect(activeSnapshot, includeSnapshotAttachment, manualPreviewMaxPx) {
            activePreviewBitmap = null
            val snapshot = activeSnapshot
            if (!includeSnapshotAttachment || snapshot == null) return@LaunchedEffect
            activePreviewBitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                BoundedBitmapDecoder.decodeByteArray(
                    bytes = snapshot.jpegBytes,
                    maxEdgePx = manualPreviewMaxPx,
                )?.asImageBitmap()
            }
        }
        ThemedToolPanel(
            title = stringResource(FeatureSettingsR.string.shell_bug_report_manual_title),
            subtitle = stringResource(FeatureSettingsR.string.shell_bug_report_manual_subtitle),
            widthPolicy = PanelContentWidthPolicy.READING,
        ) {
            ThemedTextField(
                value = manualTitle,
                onValueChange = { manualTitle = it.take(120) },
                label = { Text(stringResource(FeatureSettingsR.string.shell_bug_report_short_summary)) },
                singleLine = true,
                modifier = Modifier
                    .widthIn(max = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH)
                    .fillMaxWidth()
                    .testTag("manual_bug_title"),
            )
            ThemedTextField(
                value = manualNotes,
                onValueChange = { manualNotes = it.take(1500) },
                label = { Text(stringResource(FeatureSettingsR.string.shell_bug_report_steps_to_reproduce_what_happened)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .widthIn(max = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH)
                    .fillMaxWidth()
                    .testTag("manual_bug_notes"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.shell_bug_report_attach_scene_title),
                summary = stringResource(FeatureSettingsR.string.shell_bug_report_attach_scene_summary),
                checked = includeFull3dScene,
                onCheckedChange = { includeFull3dScene = it },
                modifier = Modifier.testTag("manual_bug_include_scene_switch"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.shell_bug_report_attach_snapshot_title),
                summary = if (activeSnapshot != null) {
                    viewerStringResource(
                        "shell_bug_report_snapshot_attached_summary",
                        "%1\$s (%2\$dx%3\$d JPEG)",
                        stringResource(activeSnapshot.source.labelRes()),
                        activeSnapshot.width,
                        activeSnapshot.height,
                    )
                } else {
                    stringResource(FeatureSettingsR.string.shell_bug_report_snapshot_empty_summary)
                },
                checked = includeSnapshotAttachment,
                onCheckedChange = { includeSnapshotAttachment = it },
                modifier = Modifier.testTag("manual_bug_include_snapshot_switch"),
            )
            val snapshotActions = buildList {
                add(
                    AdaptiveCardButtonAction(
                        label = stringResource(
                            if (pickedSnapshot != null) FeatureSettingsR.string.shell_bug_report_replace_snapshot else FeatureSettingsR.string.shell_bug_report_pick_snapshot,
                        ),
                        onClick = {
                            pickSnapshot()
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        icon = LinkpointIcons.Media.CameraSnapshot,
                        modifier = Modifier.semantics { contentDescription = ctx.getString(FeatureSettingsR.string.shell_bug_report_pick_snapshot_cd) },
                        testTag = "manual_bug_pick_snapshot",
                    ),
                )
                if (pickedSnapshot != null) {
                    add(
                        AdaptiveCardButtonAction(
                            label = stringResource(FeatureSettingsR.string.shell_bug_report_clear),
                            onClick = { pickedSnapshot = null },
                            variant = ThemedButtonVariant.OUTLINED,
                            icon = LinkpointIcons.Action.ClearInput,
                            weight = null,
                            modifier = Modifier.semantics { contentDescription = ctx.getString(FeatureSettingsR.string.shell_bug_report_clear_snapshot_cd) },
                            testTag = "manual_bug_clear_snapshot",
                        ),
                    )
                }
            }
            AdaptiveCardActionBar(
                actions = snapshotActions,
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
            )
            if (includeSnapshotAttachment && activeSnapshot != null) {
                ThemedSurface(
                    containerColor = cs.surfaceContainerLowest,
                    shape = LocalLinkpointLook.current.tileShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_bug_snapshot_preview"),
                ) {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = density.cardPadding,
                            ),
                            vertical = density.cardPadding,
                        ),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                    ) {
                        val snapshotSourceLabel = stringResource(activeSnapshot.source.labelRes())
                        val previewBmp = activePreviewBitmap
                        if (previewBmp != null) {
                            Image(
                                bitmap = previewBmp,
                                contentDescription = viewerStringResource("shell_bug_report_preview_of_cd", "Preview of %1\$s", snapshotSourceLabel),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .adaptiveViewportMaxHeight(
                                        viewportFraction = 0.30f,
                                        minCapFloor = 120.dp,
                                        fallbackMaxHeight = 180.dp,
                                    )
                                    .clip(LocalLinkpointLook.current.tileShape),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp)
                                    .clip(LocalLinkpointLook.current.tileShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Media.CameraSnapshot,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant,
                                )
                            }
                        }
                        Text(
                            text = "$snapshotSourceLabel · ${activeSnapshot.width}x${activeSnapshot.height}",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
            ManualBugReportSubmitActions(state)
            ManualBugReportExportActions(state)
        }
    }
}

@Composable
fun ManualBugReportSubmitActions(state: DiagnosticsSectionsState) {
    with(state) {
        if (AutoBugReporter.isValidEndpoint(savedEndpoint)) {
            ThemedButton(
                enabled = !submittingManualReport && !uploadingReports &&
                    (manualTitle.isNotBlank() || manualNotes.isNotBlank() || includeFull3dScene || (includeSnapshotAttachment && activeSnapshot != null)),
                onClick = {
                    if (submittingManualReport) return@ThemedButton
                    submittingManualReport = true
                    val titleSnap = manualTitle.trim()
                    val notesSnap = manualNotes.trim()
                    val pickedSnap = if (includeSnapshotAttachment) activeSnapshot else null
                    scope.launch {
                        try {
                            val bundle = host.captureFullSceneForBugReport(
                                includeScene = includeFull3dScene,
                                includeSnapshot = includeSnapshotAttachment,
                                resolveMissingNames = true,
                                snapshotOverride = pickedSnap,
                            )
                            val cleanTitle = titleSnap.ifBlank {
                                if (includeFull3dScene) {
                                    ctx.resources.getQuantityString(ViewerResourceBridge.pluralResByName("shell_bug_report_manual_scene_title", "Manual Bug Report (%1\$d scene obj)", "Manual Bug Report (%1\$d scene objs)"), bundle.sceneObjectCount, bundle.sceneObjectCount)
                                } else {
                                    ctx.getString(FeatureSettingsR.string.shell_bug_report_manual_notes_title, notesSnap.take(48).ifBlank { ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_manual_general", "General")) })
                                }
                            }
                            val created = captureManualBugReportEvent(
                                host = host,
                                title = cleanTitle,
                                notes = notesSnap,
                                bundle = bundle,
                            )
                            statusNotice = if (created != null) {
                                host.bugReporter.uploadReportByIdNow(created.id).message
                            } else {
                                ctx.getString(FeatureSettingsR.string.shell_bug_report_could_not_create)
                            }
                            manualTitle = ""
                            manualNotes = ""
                            pickedSnapshot = null
                        } finally {
                            submittingManualReport = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = ctx.getString(FeatureSettingsR.string.shell_bug_report_send_endpoint_cd) }
                    .testTag("manual_bug_send_endpoint"),
            ) {
                Icon(LinkpointIcons.System.CloudUpload, contentDescription = null)
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    stringResource(
                        if (submittingManualReport) FeatureSettingsR.string.shell_bug_report_capturing_and_sending else ViewerResourceBridge.stringResByName("shell_bug_report_send_to_endpoint", "Send Diagnostic Report"),
                    ),
                )
            }
        }
        ThemedButton(
            enabled = !submittingManualReport,
            onClick = {
                if (submittingManualReport) return@ThemedButton
                submittingManualReport = true
                val titleSnap = manualTitle
                val notesSnap = manualNotes
                val pickedSnap = if (includeSnapshotAttachment) activeSnapshot else null
                scope.launch {
                    try {
                        val bundle = host.captureFullSceneForBugReport(
                            includeScene = includeFull3dScene,
                            includeSnapshot = includeSnapshotAttachment,
                            resolveMissingNames = true,
                            snapshotOverride = pickedSnap,
                        )
                        val payload = host.bugReporter.createAndSendManualBugReportToGitHub(
                            ctx = ctx,
                            summary = titleSnap,
                            notes = notesSnap,
                            sceneReportMarkdown = bundle.sceneReportMarkdown,
                            sceneReportJson = bundle.sceneReportJson,
                            sceneObjectCount = bundle.sceneObjectCount,
                            sceneDrawnCount = bundle.sceneDrawnCount,
                            snapshotJpegBytes = bundle.snapshot?.jpegBytes,
                            snapshotWidthPx = bundle.snapshot?.width ?: 0,
                            snapshotHeightPx = bundle.snapshot?.height ?: 0,
                            snapshotMimeType = bundle.snapshot?.mimeType,
                            snapshotThumbnailDataUri = bundle.snapshot?.thumbnailDataUri,
                        )
                        manualTitle = ""
                        manualNotes = ""
                        pickedSnapshot = null
                        statusNotice = if (payload.isTruncated) {
                            ctx.getString(FeatureSettingsR.string.shell_bug_report_opened_github_scene_copied, GITHUB_ISSUES_REPO_SLUG)
                        } else {
                            ctx.getString(FeatureSettingsR.string.shell_bug_report_opened_github_prefilled, GITHUB_ISSUES_REPO_SLUG)
                        }
                    } finally {
                        submittingManualReport = false
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { contentDescription = ctx.getString(FeatureSettingsR.string.shell_bug_report_send_github_cd) }
                .testTag("manual_bug_send_github"),
        ) {
            Icon(LinkpointIcons.System.DebugConsole, contentDescription = null)
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(stringResource(FeatureSettingsR.string.shell_bug_report_send_bug_report))
        }
    }
}

@Composable
fun ManualBugReportExportActions(state: DiagnosticsSectionsState) {
    with(state) {
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = density.listSpacing,
        ) { itemModifier ->
            ThemedButton(
                enabled = !submittingManualReport,
                onClick = {
                    if (submittingManualReport) return@ThemedButton
                    submittingManualReport = true
                    val titleSnap = manualTitle
                    val notesSnap = manualNotes
                    val pickedSnap = if (includeSnapshotAttachment) activeSnapshot else null
                    scope.launch {
                        try {
                            val bundle = host.captureFullSceneForBugReport(
                                includeScene = includeFull3dScene,
                                includeSnapshot = includeSnapshotAttachment,
                                resolveMissingNames = true,
                                snapshotOverride = pickedSnap,
                            )
                            val (_, result) = host.bugReporter.createAndSaveManualReportToDownloads(
                                ctx = ctx,
                                summary = titleSnap,
                                notes = notesSnap,
                                sceneReportMarkdown = bundle.sceneReportMarkdown,
                                sceneReportJson = bundle.sceneReportJson,
                                sceneObjectCount = bundle.sceneObjectCount,
                                sceneDrawnCount = bundle.sceneDrawnCount,
                                snapshotJpegBytes = bundle.snapshot?.jpegBytes,
                                snapshotWidthPx = bundle.snapshot?.width ?: 0,
                                snapshotHeightPx = bundle.snapshot?.height ?: 0,
                                snapshotMimeType = bundle.snapshot?.mimeType,
                                snapshotThumbnailDataUri = bundle.snapshot?.thumbnailDataUri,
                            )
                            manualTitle = ""
                            manualNotes = ""
                            pickedSnapshot = null
                            statusNotice = bugReportDownloadsNotice(ctx, result)
                        } finally {
                            submittingManualReport = false
                        }
                    }
                },
                modifier = itemModifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = ctx.getString(FeatureSettingsR.string.shell_bug_report_save_manual_downloads_cd) }
                    .testTag("manual_bug_save_downloads"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.Download, contentDescription = null)
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(FeatureSettingsR.string.shell_bug_report_save_to_downloads))
            }
            ThemedButton(
                enabled = !submittingManualReport &&
                    (manualTitle.isNotBlank() || manualNotes.isNotBlank() || includeFull3dScene || (includeSnapshotAttachment && activeSnapshot != null)),
                onClick = {
                    if (submittingManualReport) return@ThemedButton
                    submittingManualReport = true
                    val titleSnap = manualTitle.trim()
                    val notesSnap = manualNotes.trim()
                    val pickedSnap = if (includeSnapshotAttachment) activeSnapshot else null
                    scope.launch {
                        try {
                            val bundle = host.captureFullSceneForBugReport(
                                includeScene = includeFull3dScene,
                                includeSnapshot = includeSnapshotAttachment,
                                resolveMissingNames = true,
                                snapshotOverride = pickedSnap,
                            )
                            val cleanTitle = titleSnap.ifBlank {
                                if (includeFull3dScene) {
                                    ctx.resources.getQuantityString(ViewerResourceBridge.pluralResByName("shell_bug_report_scene_snapshot_title", "Scene Snapshot (%1\$d obj)", "Scene Snapshot (%1\$d objs)"), bundle.sceneObjectCount, bundle.sceneObjectCount)
                                } else {
                                    ctx.getString(FeatureSettingsR.string.shell_bug_report_saved_notes_title, notesSnap.take(40).ifBlank { ctx.getString(FeatureSettingsR.string.shell_bug_report_saved_title_fallback) })
                                }
                            }
                            val _ = captureManualBugReportEvent(
                                host = host,
                                title = cleanTitle,
                                notes = notesSnap,
                                bundle = bundle,
                            )
                            manualTitle = ""
                            manualNotes = ""
                            pickedSnapshot = null
                            statusNotice = if (includeFull3dScene) {
                                ctx.resources.getQuantityString(ViewerResourceBridge.pluralResByName("shell_bug_report_saved_full_diagnostics", "Bug report saved with full diagnostics (%1\$d scene obj%2\$s).", "Bug report saved with full diagnostics (%1\$d scene objs%2\$s)."), bundle.sceneObjectCount, bundle.sceneObjectCount, if (bundle.snapshot != null) ctx.getString(FeatureSettingsR.string.shell_bug_report_snapshot_suffix) else "")
                            } else {
                                ctx.getString(FeatureSettingsR.string.shell_bug_report_saved_locally, if (bundle.snapshot != null) ctx.getString(FeatureSettingsR.string.shell_bug_report_snapshot_suffix) else "")
                            }
                        } finally {
                            submittingManualReport = false
                        }
                    }
                },
                modifier = itemModifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("manual_bug_submit"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(FeatureSettingsR.string.shell_bug_report_save_snapshot))
            }
        }
    }
}

@Composable
fun BugReportsFilterHeader(state: DiagnosticsSectionsState) {
    with(state) {
        AdaptiveContentActionRow(
            modifier = Modifier.fillMaxWidth(),
            content = { ThemedSectionTitle(stringResource(FeatureSettingsR.string.shell_bug_report_captured_section, filteredReports.size)) },
            actions = {
                if (reports.isNotEmpty()) {
                    ThemedButton(
                        onClick = {
                            statusNotice = bugReportDownloadsNotice(ctx, host.bugReporter.saveAllReportsToDownloads(ctx))
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = ctx.getString(FeatureSettingsR.string.shell_bug_report_save_all_downloads_cd) }
                            .testTag("bug_export_all_downloads"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(LinkpointIcons.Action.Download, contentDescription = null)
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(FeatureSettingsR.string.shell_bug_report_save_all))
                    }
                    ThemedButton(
                        onClick = {
                            scope.launch {
                                val handle = host.bugReporter.clearAllForUndoAsync()
                                if (!handle.stagingSucceeded) {
                                    statusNotice = ctx.getString(FeatureSettingsR.string.shell_bug_report_clear_staging_failed)
                                    return@launch
                                }
                                val clearedCount = handle.clearedCount
                                val msg = ctx.resources.getQuantityString(
                                    ViewerResourceBridge.pluralResByName("shell_bug_report_cleared_undo", "Cleared %1\$d captured report", "Cleared %1\$d captured reports"),
                                    clearedCount,
                                    clearedCount,
                                )
                                val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                                val undone = showUndoSnackbar(snack, msg, undoLabel) {}
                                if (undone) {
                                    if (!host.bugReporter.restoreClearedReportsAsync(handle)) {
                                        statusNotice = ctx.getString(FeatureSettingsR.string.shell_bug_report_restore_staging_failed)
                                    }
                                } else {
                                    host.bugReporter.discardUndoClear(handle)
                                }
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("bug_clear_all"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(stringResource(FeatureSettingsR.string.shell_bug_report_clear_all), color = cs.error)
                    }
                }
            },
        )
        Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            ThemedChip(
                label = stringResource(FeatureSettingsR.string.shell_bug_report_all_count, reports.size),
                selected = severityFilter == null,
                role = Role.RadioButton,
                onClick = { severityFilter = null },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("bug_filter_all"),
            )
            for (sev in BugReportSeverity.entries) {
                val count = reports.count { it.severity == sev }
                if (count > 0) {
                    ThemedChip(
                        label = "${stringResource(sev.labelRes())} ($count)",
                        selected = severityFilter == sev,
                        role = Role.RadioButton,
                        onClick = { severityFilter = if (severityFilter == sev) null else sev },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bug_filter_${sev.name.lowercase()}"),
                    )
                }
            }
        }
    }
}

@Composable
fun DiagnosticsAndBugReportsListHost(
    sectionState: DiagnosticsSectionsState,
    simTelemetry: SimTelemetry,
    networkTelemetry: NetworkTelemetry?,
    assetTelemetry: AssetPipelineTelemetry?,
    telemetryNowMs: Long,
    cacheBytes: Long,
    materialRecords: List<MaterialCompileRecord>,
    expandedReportId: String?,
    onExpandedReportIdChange: (String?) -> Unit,
    hostSnack: SnackbarHostState?,
    fallbackSnack: SnackbarHostState,
    showClearShaderCacheConfirm: Boolean,
    onShowClearShaderCacheConfirmChange: (Boolean) -> Unit,
    onCacheBytesCleared: (Long) -> Unit,
    circuitPingRttMs: Long? = sectionState.session.currentCircuit?.lastPingRttMs,
    circuitPacketLossRatio: Float? = sectionState.session.currentCircuit?.packetLossRatio,
) {
    var pendingDeleteReport by remember { mutableStateOf<BugReport?>(null) }
    with(sectionState) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            ResponsiveLazyColumn(
                modifier = Modifier.fillMaxSize(),
                listModifier = Modifier.testTag("diagnostics_bug_list"),
                widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
                applyShellOverlayBottomPadding = true,
            ) {
                item(key = "live_sim_telemetry") {
                    val telemetryCopiedMsg = stringResource(FeatureSettingsR.string.diagnostics_telemetry_copied)
                    val telemetryClipLabel = stringResource(FeatureSettingsR.string.shell_bug_report_telemetry_clipboard_label)
                    LiveSimulatorTelemetryPanel(
                        simTelemetry = simTelemetry,
                        circuitPingRttMs = circuitPingRttMs,
                        circuitPacketLossRatio = circuitPacketLossRatio,
                        regionName = region?.name,
                        nowMs = telemetryNowMs,
                        onCopySnapshot = { snapshot ->
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipData.newPlainText(telemetryClipLabel, snapshot).toClipEntry(),
                                )
                                statusNotice = telemetryCopiedMsg
                            }
                        },
                    )
                }

                item(key = "diagnostics_subsystem_breakdown") {
                    DiagnosticsTelemetryBreakdownSection(
                        simTelemetry = simTelemetry,
                        networkTelemetry = networkTelemetry,
                        region = region,
                        circuitRemote = session.currentCircuit?.remote?.toString(),
                        nowMs = telemetryNowMs,
                        assetTelemetry = assetTelemetry,
                    )
                }

                item(key = "session_diagnostics") {
                    DiagnosticsSessionCard(sectionState)
                }

                item(key = "mobile_filamat_status") {
                    MobileFilamatStatusPanel(
                        cacheBytes = cacheBytes,
                        materialRecords = materialRecords,
                        onClearCache = { onShowClearShaderCacheConfirmChange(true) },
                    )
                }

                item(key = "mesh_asset_integrity_scanner") {
                    FeatureSettingsHostBridge.host.MeshAssetIntegrityScannerPanel(
                        host = host,
                        onStatusNotice = { statusNotice = it },
                    )
                }

                item(key = "bug_reporting_settings") {
                    BugReportingSettingsCard(sectionState)
                }

                item(key = "manual_bug_report") {
                    ManualBugReportCard(sectionState)
                }

                item(key = "reports_header") {
                    BugReportsFilterHeader(sectionState)
                }

                if (filteredReports.isEmpty()) {
                    item(key = "reports_empty") {
                        Text(
                            stringResource(FeatureSettingsR.string.shell_bug_report_no_bug_reports_captured_yet),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                } else {
                    items(filteredReports, key = { it.id }) { report ->
                        BugReportCard(
                            report = report,
                            expanded = expandedReportId == report.id,
                            canUpload = AutoBugReporter.isValidEndpoint(savedEndpoint),
                            uploadingReports = uploadingReports,
                            snapshotFileProvider = { host.bugReporter.snapshotFileFor(report) },
                            onToggleExpand = {
                                onExpandedReportIdChange(if (expandedReportId == report.id) null else report.id)
                            },
                            onSendGitHub = {
                                val payload = host.bugReporter.sendBugReportToGitHub(ctx, report)
                                statusNotice = if (payload.isTruncated) {
                                    ctx.getString(FeatureSettingsR.string.shell_bug_report_opened_github_fingerprint_copied, report.fingerprint)
                                } else {
                                    ctx.getString(FeatureSettingsR.string.shell_bug_report_opened_github_fingerprint_markdown, report.fingerprint)
                                }
                            },
                            onSaveToDownloads = {
                                statusNotice = bugReportDownloadsNotice(ctx, host.bugReporter.saveReportToDownloads(ctx, report))
                            },
                            onShare = { host.bugReporter.shareReport(ctx, report) },
                            onCopy = {
                                host.bugReporter.copyReportToClipboard(ctx, report)
                                statusNotice = ctx.getString(FeatureSettingsR.string.shell_bug_report_copied_fingerprint, report.fingerprint)
                            },
                            onUpload = {
                                scope.launch {
                                    val res = host.bugReporter.uploadReportByIdNow(report.id)
                                    statusNotice = res.message
                                }
                            },
                            onDelete = { pendingDeleteReport = report },
                        )
                    }
                }
            }
            if (hostSnack == null) {
                LinkpointSnackbarHost(
                    hostState = fallbackSnack,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        if (showClearShaderCacheConfirm) {
            ConfirmDestructiveDialog(
                title = stringResource(FeatureSettingsR.string.shell_bug_report_confirm_clear_shader_cache_title),
                message = stringResource(FeatureSettingsR.string.shell_bug_report_confirm_clear_shader_cache_message),
                confirmLabel = stringResource(FeatureSettingsR.string.shell_bug_report_confirm_clear_shader_cache_action),
                onConfirm = {
                    onShowClearShaderCacheConfirmChange(false)
                    val removed = app.linkpoint.viewer.world.MobileMaterialCompiler.clearCache(ctx)
                    onCacheBytesCleared(app.linkpoint.viewer.world.MobileMaterialCompiler.cacheSizeBytes(ctx))
                    statusNotice =
                        ctx.resources.getQuantityString(
                            ViewerResourceBridge.pluralResByName("shell_bug_report_cleared_filamat_cache", "Cleared %1\$d cached mobile .filamat file. It will recompile on next 3D view load.", "Cleared %1\$d cached mobile .filamat files. They will recompile on next 3D view load."),
                            removed,
                            removed,
                        )
                },
                onDismiss = { onShowClearShaderCacheConfirmChange(false) },
                confirmTestTag = "filamat_clear_cache_confirm",
            )
        }

        pendingDeleteReport?.let { report ->
            ConfirmDestructiveDialog(
                title = stringResource(FeatureSettingsR.string.shell_bug_report_delete_confirm_title),
                message = stringResource(
                    FeatureSettingsR.string.shell_bug_report_delete_confirm_message,
                    report.title,
                ),
                confirmLabel = stringResource(FeatureSettingsR.string.shell_bug_report_delete_confirm_action),
                onConfirm = {
                    pendingDeleteReport = null
                    host.bugReporter.deleteReport(report.id)
                },
                onDismiss = { pendingDeleteReport = null },
                confirmTestTag = "bug_report_delete_confirm",
                dismissTestTag = "bug_report_delete_dismiss",
            )
        }
    }
}
