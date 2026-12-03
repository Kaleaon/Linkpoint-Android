package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.GitHubBugReportBuilder
import app.linkpoint.core.diagnostics.MeshAssetDiagnosticReport
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.diagnostics.StitchLoopService
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.MobileMaterialCompiler
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val reportTimeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

private fun formatReportTime(ms: Long): String = runCatching {
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(reportTimeFmt)
}.getOrDefault("$ms")

/**
 * Automatically displayed on LoginScreen (and at startup) whenever an unacknowledged fatal JVM crash
 * or Android 11+ native/ANR crash was captured from the previous launch. Styled natively across all
 * 8 Linkpoint Layout Packs and 30 Ktheme palettes with a prominent one-tap "Send bug report" button
 * that opens a pre-filled GitHub issue on `Kaleaon/Linkpoint-Android`.
 */
@Composable
fun CrashDetectedDialog(
    host: ViewerHost,
    reportOverride: BugReport? = null,
) {
    val crash by host.bugReporter.pendingCrashPrompt.collectAsState()
    val endpoint by host.bugReporter.uploadEndpoint.collectAsState()
    val report = reportOverride ?: crash ?: return
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var notes by remember(report.id) { mutableStateOf(report.userNotes) }
    var showTrace by remember(report.id) { mutableStateOf(false) }
    val githubPreview = remember(report, notes) {
        GitHubBugReportBuilder.build(report = report, additionalNotes = notes)
    }

    Dialog(onDismissRequest = { host.bugReporter.dismissCrashPrompt(report.id) }) {
        ThemedToolPanel(
            title = "Previous Crash Detected",
            subtitle = "${report.severity.label} · ${formatReportTime(report.timestampMs)}",
            accentColor = cs.error,
            onClose = { host.bugReporter.dismissCrashPrompt(report.id) },
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .semantics { paneTitle = "Previous crash detected" }
                .testTag("crash_detected_dialog"),
        ) {
            Text(
                text = report.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = cs.onSurface,
            )
            Text(
                text = "Linkpoint crashed during your previous session. Passwords, auth tokens, session IDs, capability URLs, and public IPs were redacted automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(1000) },
                label = { Text("What were you doing? (optional)") },
                maxLines = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("crash_dialog_notes_input"),
            )
            TextButton(
                onClick = { showTrace = !showTrace },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("crash_dialog_toggle_trace"),
            ) {
                Text(if (showTrace) "Hide Sanitized Stack Trace" else "Inspect Sanitized Stack Trace")
            }
            if (showTrace) {
                Surface(
                    color = cs.surfaceContainerLowest,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp),
                ) {
                    Text(
                        text = report.stackTrace.ifBlank { report.message },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        ),
                        color = cs.onSurface,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                    )
                }
            }
            if (githubPreview.isTruncated) {
                Text(
                    text = "Long stack trace will be trimmed to fit GitHub URL limits; the full sanitized report will also be copied to your clipboard automatically.",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.tertiary,
                    modifier = Modifier.testTag("crash_dialog_truncation_notice"),
                )
            }
            Button(
                onClick = {
                    host.bugReporter.sendBugReportToGitHub(
                        ctx = ctx,
                        report = report,
                        additionalNotes = notes,
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = "Send bug report to GitHub" }
                    .testTag("crash_dialog_send_github"),
            ) {
                Icon(Icons.Filled.BugReport, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Send bug report", fontWeight = FontWeight.SemiBold)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        if (notes.isNotBlank()) host.bugReporter.updateUserNotes(report.id, notes)
                        val latest = host.bugReporter.reports.value.firstOrNull { it.id == report.id } ?: report
                        host.bugReporter.shareReport(ctx, latest)
                        host.bugReporter.dismissCrashPrompt(report.id)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("crash_dialog_share"),
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
                if (AutoBugReporter.isValidEndpoint(endpoint)) {
                    Button(
                        onClick = {
                            if (notes.isNotBlank()) host.bugReporter.updateUserNotes(report.id, notes)
                            host.bugReporter.uploadReportNow(report.id)
                            host.bugReporter.dismissCrashPrompt(report.id)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.secondary,
                            contentColor = cs.onSecondary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("crash_dialog_upload"),
                    ) {
                        Icon(Icons.Filled.CloudUpload, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Upload")
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(
                    onClick = {
                        if (notes.isNotBlank()) host.bugReporter.updateUserNotes(report.id, notes)
                        val latest = host.bugReporter.reports.value.firstOrNull { it.id == report.id } ?: report
                        host.bugReporter.copyReportToClipboard(ctx, latest)
                        host.bugReporter.dismissCrashPrompt(report.id)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("crash_dialog_copy"),
                ) {
                    Text("Copy Markdown")
                }
                TextButton(
                    onClick = { host.bugReporter.dismissCrashPrompt(report.id) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = "Dismiss crash report prompt" }
                        .testTag("crash_dialog_dismiss"),
                ) {
                    Text("Not now")
                }
            }
        }
    }
}

/**
 * Post-crash alert banner shown directly on the Login Screen when a crash was captured from a
 * previous run, giving the resident a one-tap "Send Bug Report" button to report the issue to
 * GitHub or re-open the crash details popup.
 */
@Composable
fun PostCrashLoginBanner(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val pendingCrash by host.bugReporter.pendingCrashPrompt.collectAsState()
    val allReports by host.bugReporter.reports.collectAsState()
    val crashReport = pendingCrash ?: remember(allReports) {
        allReports.firstOrNull {
            (it.severity == BugReportSeverity.FATAL_CRASH || it.severity == BugReportSeverity.NATIVE_OR_ANR) &&
                it.status == BugReportStatus.PENDING
        }
    } ?: return

    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme

    ThemedToolPanel(
        title = "Crash Detected — Send Bug Report",
        subtitle = "${crashReport.severity.label} · ${formatReportTime(crashReport.timestampMs)}",
        accentColor = cs.error,
        onClose = { host.bugReporter.dismissCrashPrompt(crashReport.id) },
        modifier = modifier.testTag("login_post_crash_banner"),
    ) {
        Text(
            text = crashReport.title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = cs.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "A sanitized crash report is ready. Send it to GitHub Issues in one tap (the full stack trace is also copied to your clipboard).",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = { host.bugReporter.sendBugReportToGitHub(ctx, crashReport) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = "Send bug report to GitHub" }
                    .testTag("login_banner_send_bug_report_button"),
            ) {
                Icon(Icons.Filled.BugReport, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Send bug report")
            }
            OutlinedButton(
                onClick = { host.bugReporter.reopenCrashPrompt(crashReport.id) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("login_review_crash_button"),
            ) {
                Text("Details")
            }
        }
    }
}

/**
 * Full Diagnostics, Mobile `.filamat` Shader Status, and Automatic Bug Reporting console.
 * Adapts to all 6 Linkpoint Layout Packs via [ThemedToolPanel] and [ThemedSectionTitle].
 */
@Composable
fun DiagnosticsAndBugReportsContent(host: ViewerHost) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val session = host.session
    val connState by session.state.collectAsState()
    val region by session.region.collectAsState()
    val caps by session.capabilities.collectAsState()
    val reports by host.bugReporter.reports.collectAsState()
    val autoCapture by host.bugReporter.autoCaptureEnabled.collectAsState()
    val autoUpload by host.bugReporter.autoUploadEnabled.collectAsState()
    val savedEndpoint by host.bugReporter.uploadEndpoint.collectAsState()
    val materialRecords by MobileMaterialCompiler.records.collectAsState()

    var endpointDraft by remember(savedEndpoint) { mutableStateOf(savedEndpoint) }
    var manualTitle by remember { mutableStateOf("") }
    var manualNotes by remember { mutableStateOf("") }
    var severityFilter by remember { mutableStateOf<BugReportSeverity?>(null) }
    var expandedReportId by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var cacheBytes by remember { mutableStateOf(MobileMaterialCompiler.cacheSizeBytes(ctx)) }

    val filteredReports = remember(reports, severityFilter) {
        if (severityFilter == null) reports else reports.filter { it.severity == severityFilter }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 780.dp)
                .testTag("diagnostics_bug_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "session_diagnostics") {
                ThemedToolPanel(
                    title = "Session Diagnostics",
                    subtitle = "${connState.name} · ${region?.name ?: "No region"}",
                ) {
                    Text("Viewer: ${app.linkpoint.core.ViewerIdentity.IDENTITY}", style = MaterialTheme.typography.bodySmall)
                    Text("Circuit: ${session.currentCircuit?.remote ?: "—"}", style = MaterialTheme.typography.bodySmall)
                    Text("Region: ${region?.name ?: "—"} (handle ${region?.handle ?: "—"})", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Capabilities (${caps.size}): ${if (caps.isEmpty()) "none loaded" else caps.keys.sorted().take(10).joinToString()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            item(key = "stitch_loop_integration") {
                StitchLoopIntegrationPanel(
                    host = host,
                    onStatusNotice = { statusNotice = it },
                )
            }

            item(key = "mobile_filamat_status") {
                ThemedToolPanel(
                    title = "Mobile Filament Shaders (.filamat)",
                    subtitle = "filamat-android ${MobileMaterialCompiler.FILAMENT_VERSION} · Cache ${cacheBytes / 1024} KB",
                    accentColor = cs.secondary,
                ) {
                    Text(
                        "Custom .mat shaders compile natively on-device into mobile OpenGL ES .filamat binaries and persist in cache.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    if (materialRecords.isEmpty()) {
                        Text(
                            "Enter the 3D World tab to initialize Filament and populate live material metrics.",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (rec in materialRecords) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = rec.name,
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                        color = if (rec.error != null) cs.error else cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "${rec.source} · ${rec.sizeBytes / 1024} KB · ${rec.compileMs}ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (rec.error != null) cs.error else cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            val removed = MobileMaterialCompiler.clearCache(ctx)
                            cacheBytes = MobileMaterialCompiler.cacheSizeBytes(ctx)
                            statusNotice = "Cleared $removed cached mobile .filamat file(s). They will recompile on next 3D view load."
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("filamat_clear_cache_button"),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Clear Mobile .filamat Shader Cache")
                    }
                }
            }

            item(key = "mesh_asset_integrity_scanner") {
                MeshAssetIntegrityScannerPanel(
                    host = host,
                    onStatusNotice = { statusNotice = it },
                )
            }

            item(key = "bug_reporting_settings") {
                ThemedToolPanel(
                    title = "Automatic Bug Reporting",
                    subtitle = "${reports.size} captured · Credentials & IPs redacted",
                    accentColor = cs.primary,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = autoCapture,
                            onCheckedChange = { host.bugReporter.setAutoCaptureEnabled(it) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = "Automatic Crash, ANR, and Error Capture" }
                                .testTag("bug_auto_capture_switch"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Automatic Crash, ANR & Error Capture", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Captures uncaught exceptions, Android 11+ native/ANR exits, coroutine failures, and shader errors automatically.",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider(color = cs.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = autoUpload,
                            onCheckedChange = { host.bugReporter.setAutoUploadEnabled(it) },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = "Auto-Upload to Collector Endpoint" }
                                .testTag("bug_auto_upload_switch"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Auto-Upload to Collector Endpoint", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Automatically POSTs sanitized JSON bug reports in the background when an HTTPS endpoint is configured.",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                    OutlinedTextField(
                        value = endpointDraft,
                        onValueChange = { endpointDraft = it },
                        label = { Text("Bug Collector HTTPS Endpoint (optional)") },
                        placeholder = { Text("https://bugs.example.com/ingest") },
                        singleLine = true,
                        isError = endpointDraft.isNotBlank() && !AutoBugReporter.isValidEndpoint(endpointDraft),
                        supportingText = {
                            if (endpointDraft.isNotBlank() && !AutoBugReporter.isValidEndpoint(endpointDraft)) {
                                Text("Endpoint must start with https:// (or http://localhost for local testing).")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bug_endpoint_input"),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (endpointDraft.isBlank() || AutoBugReporter.isValidEndpoint(endpointDraft)) {
                                    host.bugReporter.setUploadEndpoint(endpointDraft)
                                    statusNotice = if (endpointDraft.isBlank()) "Upload endpoint cleared." else "Saved bug collector endpoint."
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("bug_save_endpoint"),
                        ) {
                            Text("Save Endpoint")
                        }
                        OutlinedButton(
                            onClick = {
                                host.bugReporter.captureEvent(
                                    severity = BugReportSeverity.NON_FATAL_ERROR,
                                    title = "Diagnostic test bug report",
                                    message = "Triggered manually from Diagnostics to verify automatic bug capture and sanitization.",
                                    details = "test_token=secret12345 user=pilot@example.com host=10.24.0.8",
                                )
                                statusNotice = "Captured sanitized test bug report."
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("bug_test_capture"),
                        ) {
                            Icon(Icons.Filled.BugReport, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Test Capture")
                        }
                    }
                    statusNotice?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.labelSmall, color = extra.ok)
                    }
                }
            }

            item(key = "manual_bug_report") {
                ThemedToolPanel(
                    title = "Report a Bug",
                    subtitle = "Opens a sanitized, pre-filled GitHub issue on Kaleaon/Linkpoint-Android",
                ) {
                    OutlinedTextField(
                        value = manualTitle,
                        onValueChange = { manualTitle = it.take(120) },
                        label = { Text("Short summary") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("manual_bug_title"),
                    )
                    OutlinedTextField(
                        value = manualNotes,
                        onValueChange = { manualNotes = it.take(1500) },
                        label = { Text("Steps to reproduce & what happened") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().testTag("manual_bug_notes"),
                    )
                    Button(
                        onClick = {
                            val payload = host.bugReporter.createAndSendManualBugReportToGitHub(
                                ctx = ctx,
                                summary = manualTitle,
                                notes = manualNotes,
                            )
                            manualTitle = ""
                            manualNotes = ""
                            statusNotice = if (payload.isTruncated) {
                                "Opened GitHub issue on Kaleaon/Linkpoint-Android (full report copied to clipboard)."
                            } else {
                                "Opened pre-filled GitHub issue on Kaleaon/Linkpoint-Android."
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = "Send bug report to GitHub" }
                            .testTag("manual_bug_send_github"),
                    ) {
                        Icon(Icons.Filled.BugReport, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Send bug report")
                    }
                    OutlinedButton(
                        enabled = manualTitle.isNotBlank(),
                        onClick = {
                            host.bugReporter.captureEvent(
                                severity = BugReportSeverity.USER_FEEDBACK,
                                title = manualTitle.trim(),
                                message = manualNotes.trim().ifBlank { manualTitle.trim() },
                                userNotes = manualNotes.trim(),
                            )
                            manualTitle = ""
                            manualNotes = ""
                            statusNotice = "Bug report saved with full diagnostics snapshot."
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("manual_bug_submit"),
                    ) {
                        Text("Save Local Snapshot")
                    }
                }
            }

            item(key = "reports_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ThemedSectionTitle("Captured Reports (${filteredReports.size})", Modifier.weight(1f))
                    if (reports.isNotEmpty()) {
                        TextButton(
                            onClick = { host.bugReporter.clearAll() },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("bug_clear_all"),
                        ) {
                            Text("Clear All", color = cs.error)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedHudChip(
                        label = "All (${reports.size})",
                        active = severityFilter == null,
                        onClick = { severityFilter = null },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bug_filter_all"),
                    )
                    for (sev in BugReportSeverity.entries) {
                        val count = reports.count { it.severity == sev }
                        if (count > 0) {
                            ThemedHudChip(
                                label = "${sev.label} ($count)",
                                active = severityFilter == sev,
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

            if (filteredReports.isEmpty()) {
                item(key = "reports_empty") {
                    Text(
                        "No bug reports captured yet. Any crash, ANR, shader error, or network failure will appear here automatically.",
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
                        onToggleExpand = {
                            expandedReportId = if (expandedReportId == report.id) null else report.id
                        },
                        onSendGitHub = {
                            val payload = host.bugReporter.sendBugReportToGitHub(ctx, report)
                            statusNotice = if (payload.isTruncated) {
                                "Opened GitHub issue for ${report.fingerprint} (full report copied to clipboard)."
                            } else {
                                "Opened GitHub issue for ${report.fingerprint} (full Markdown copied)."
                            }
                        },
                        onShare = { host.bugReporter.shareReport(ctx, report) },
                        onCopy = {
                            host.bugReporter.copyReportToClipboard(ctx, report)
                            statusNotice = "Copied report ${report.fingerprint} to clipboard."
                        },
                        onUpload = { host.bugReporter.uploadReportNow(report.id) },
                        onDelete = { host.bugReporter.deleteReport(report.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BugReportCard(
    report: BugReport,
    expanded: Boolean,
    canUpload: Boolean,
    onToggleExpand: () -> Unit,
    onSendGitHub: () -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    onUpload: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val accent = when (report.severity) {
        BugReportSeverity.FATAL_CRASH, BugReportSeverity.NATIVE_OR_ANR -> cs.error
        BugReportSeverity.RENDERER_ERROR, BugReportSeverity.NETWORK_ERROR -> extra.warn
        BugReportSeverity.NON_FATAL_ERROR -> cs.tertiary
        BugReportSeverity.USER_FEEDBACK -> cs.primary
    }

    ThemedToolPanel(
        title = report.title,
        subtitle = "${report.severity.label} · ${report.status.label} · x${report.occurrenceCount} · ${formatReportTime(report.timestampMs)}",
        accentColor = accent,
        modifier = Modifier.fillMaxWidth().testTag("bug_report_card_${report.fingerprint}"),
    ) {
        Text(
            text = report.message,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurface,
            maxLines = if (expanded) 20 else 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (!report.lastUploadError.isNullOrBlank()) {
            Text(
                text = "Last upload error: ${report.lastUploadError}",
                style = MaterialTheme.typography.labelSmall,
                color = cs.error,
            )
        }
        if (expanded) {
            Text(
                text = "Device: ${report.deviceModel} · Android ${report.androidVersion} · ${report.abi}\n" +
                    "Region: ${report.regionName} · Theme: ${report.layoutPack}/${report.palette} · Materials: ${report.materialStatuses.size}",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            if (report.userNotes.isNotBlank()) {
                Text("Notes: ${report.userNotes}", style = MaterialTheme.typography.bodySmall)
            }
            if (report.stackTrace.isNotBlank()) {
                Surface(
                    color = cs.surfaceContainerLowest,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
                ) {
                    Text(
                        text = report.stackTrace.take(4000),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        ),
                        modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp),
                    )
                }
            }
            if (report.breadcrumbs.isNotEmpty()) {
                Text(
                    text = "Recent Breadcrumbs:\n" + report.breadcrumbs.takeLast(8).joinToString("\n") {
                        "• [${it.category}] ${it.message}"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = cs.onSurfaceVariant,
                )
            }
        }
        Button(
            onClick = onSendGitHub,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { contentDescription = "Send bug report ${report.title} to GitHub" }
                .testTag("bug_card_send_github_${report.fingerprint}"),
        ) {
            Icon(Icons.Filled.BugReport, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Send bug report")
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(
                onClick = onToggleExpand,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Text(if (expanded) "Hide Details" else "Details")
            }
            Spacer(Modifier.weight(1f))
            if (canUpload && report.status != BugReportStatus.SENT) {
                IconButton(onClick = onUpload, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                    Icon(Icons.Filled.CloudUpload, contentDescription = "Upload report")
                }
            }
            IconButton(onClick = onCopy, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy report")
            }
            IconButton(onClick = onShare, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                Icon(Icons.Filled.Share, contentDescription = "Share report")
            }
            IconButton(onClick = onDelete, modifier = Modifier.defaultMinSize(48.dp, 48.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete report", tint = cs.error)
            }
        }
    }
}

private enum class MeshScanFilter(val label: String) {
    ALL("All"),
    FLAGGED("Flagged"),
    REVERSED_NORMALS("Reversed Normals"),
    INVERTED_UVS("Inverted UVs"),
    NEGATIVE_SCALE("Negative Scale"),
}

@Composable
fun MeshAssetIntegrityScannerPanel(
    host: ViewerHost,
    onStatusNotice: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    var includePrimsAndAvatar by remember { mutableStateOf(true) }
    var scanSummary by remember { mutableStateOf<SceneMeshScanSummary?>(null) }
    var filter by remember { mutableStateOf(MeshScanFilter.ALL) }
    var expandedAssetId by remember { mutableStateOf<String?>(null) }

    val summary = scanSummary
    val subtitle = if (summary == null) {
        "Audit loaded LLMesh, Sculpt, Prim & Avatar geometry for reversed normals, inverted UVs & negative scale"
    } else {
        "${summary.totalAssetsScanned} scanned · ${summary.flaggedCount} flagged · " +
            "Normals: ${summary.reversedNormalsCount} · UVs: ${summary.invertedUvsCount} · Scale: ${summary.negativeScalingCount}"
    }

    ThemedToolPanel(
        title = "3D Asset Metadata & Mesh Integrity Scanner",
        subtitle = subtitle,
        accentColor = if (summary != null && summary.flaggedCount > 0) cs.error else cs.tertiary,
        modifier = Modifier.fillMaxWidth().testTag("mesh_diag_scanner_panel"),
    ) {
        Text(
            text = "Scans loaded 3D meshes, sculpt maps, procedural prims, and rig bind-shape matrices for reversed normals/winding, inverted UV coordinates, and negative scaling.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    val result = host.scanLoaded3DMeshes(includePrimsAndAvatar = includePrimsAndAvatar)
                    scanSummary = result
                    onStatusNotice(
                        "Scanned ${result.totalAssetsScanned} 3D asset(s): ${result.flaggedCount} flagged, ${result.healthyCount} healthy.",
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("mesh_diag_scan_button"),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(if (summary == null) "Scan Loaded 3D Meshes" else "Re-Scan 3D Assets")
            }
            ThemedHudChip(
                label = if (includePrimsAndAvatar) "Prims + Rig: ON" else "Meshes Only",
                active = includePrimsAndAvatar,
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
            Surface(
                color = cs.surfaceContainerLowest,
                border = BorderStroke(1.dp, cs.outlineVariant),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth().testTag("mesh_diag_summary_box"),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Total Scanned: ${summary.totalAssetsScanned}   ·   Healthy: ${summary.healthyCount}   ·   Flagged: ${summary.flaggedCount}",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (summary.flaggedCount > 0) cs.error else extra.ok,
                    )
                    Text(
                        text = "• Reversed Normals / Winding: ${summary.reversedNormalsCount}\n" +
                            "• Inverted UV Coordinates: ${summary.invertedUvsCount}\n" +
                            "• Negative Scaling / Bind-Shape Determinant: ${summary.negativeScalingCount}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = cs.onSurface,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                        label = "${f.label} ($count)",
                        active = filter == f,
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
                    text = "No 3D assets matched the active filter (${filter.label}).",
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val md = MeshAssetDiagnostics.formatMarkdownReport(summary)
                        val created = host.bugReporter.captureEvent(
                            severity = BugReportSeverity.RENDERER_ERROR,
                            title = "3D Mesh Integrity Scan (${summary.flaggedCount} flagged / ${summary.totalAssetsScanned} scanned)",
                            message = "Reversed Normals: ${summary.reversedNormalsCount}, Inverted UVs: ${summary.invertedUvsCount}, Negative Scale: ${summary.negativeScalingCount}",
                            details = md,
                        )
                        if (created != null) {
                            host.bugReporter.copyReportToClipboard(ctx, created)
                            onStatusNotice("Copied 3D mesh diagnostic report (${created.fingerprint}) to clipboard.")
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mesh_diag_copy_button"),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Copy Report")
                }
                Button(
                    onClick = {
                        val md = MeshAssetDiagnostics.formatMarkdownReport(summary)
                        val created = host.bugReporter.captureEvent(
                            severity = BugReportSeverity.RENDERER_ERROR,
                            title = "3D Mesh Integrity Scan: ${summary.flaggedCount} flagged (normals=${summary.reversedNormalsCount}, uvs=${summary.invertedUvsCount}, scale=${summary.negativeScalingCount})",
                            message = "Automated 3D asset metadata audit found ${summary.flaggedCount} flagged asset(s) out of ${summary.totalAssetsScanned} scanned.",
                            details = md,
                        )
                        if (created != null) {
                            host.bugReporter.sendBugReportToGitHub(ctx, created)
                            onStatusNotice("Opened pre-filled GitHub issue with 3D mesh metadata scan.")
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mesh_diag_send_github_button"),
                ) {
                    Icon(Icons.Filled.BugReport, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Send Bug Report")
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

    Surface(
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, borderColor),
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
                Column(Modifier.weight(1f)) {
                    Text(
                        text = report.name,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = if (report.isHealthy) cs.onSurface else cs.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${report.sourceKind.label} · LOD ${report.lod} · ${report.faceReports.size} face(s) · ${report.totalVertices}v / ${report.totalTriangles}t",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = cs.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.heightIn(min = 48.dp).defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text(if (expanded) "Hide" else "Metadata")
                }
            }
            Text(
                text = report.summaryMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (report.isHealthy) extra.ok else cs.error,
            )
            if (expanded) {
                HorizontalDivider(color = cs.outlineVariant)
                Text(
                    text = "Asset ID: ${report.assetId}\n" +
                        "Scale: (${String.format(java.util.Locale.US, "%.3f", report.objectScale.x)}, " +
                        "${String.format(java.util.Locale.US, "%.3f", report.objectScale.y)}, " +
                        "${String.format(java.util.Locale.US, "%.3f", report.objectScale.z)})" +
                        (report.bindShapeDeterminant?.let {
                            " · Bind-Shape Det: ${String.format(java.util.Locale.US, "%.3f", it)}"
                        } ?: "") +
                        (if (report.negativeInverseBindJoints.isNotEmpty()) {
                            "\nNegative Inv-Bind Joints: ${report.negativeInverseBindJoints.joinToString()}"
                        } else "") +
                        (if (report.negativeTextureRepeatFaces.isNotEmpty()) {
                            "\nInverted TextureEntry Repeat Faces: ${report.negativeTextureRepeatFaces.joinToString()}"
                        } else ""),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = cs.onSurface,
                )
                for (f in report.faceReports) {
                    Text(
                        text = "Face ${f.faceIndex}: ${f.vertexCount}v/${f.triangleCount}t (degen=${f.degenerateTriangleCount}) · " +
                            "revNormals=${String.format(java.util.Locale.US, "%.1f%%", f.reversedNormalRatio * 100f)} " +
                            "(mismatch=${f.windingMismatchTriangleCount}, inward=${f.inwardCentroidTriangleCount}) · " +
                            "invUVs=${String.format(java.util.Locale.US, "%.1f%%", f.invertedUvRatio * 100f)} (${f.invertedUvTriangleCount} tris) · " +
                            "UV=[${String.format(java.util.Locale.US, "%.2f", f.uvMin[0])},${String.format(java.util.Locale.US, "%.2f", f.uvMin[1])}].." +
                            "[${String.format(java.util.Locale.US, "%.2f", f.uvMax[0])},${String.format(java.util.Locale.US, "%.2f", f.uvMax[1])}]",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        ),
                        color = if (f.hasReversedNormals || f.hasInvertedUvs) cs.error else cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun StitchLoopIntegrationPanel(
    host: ViewerHost,
    onStatusNotice: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val activeLayout by host.layout.collectAsState()
    val activePalette by host.palette.collectAsState()
    val reports by host.bugReporter.reports.collectAsState()
    var bundle by remember(activeLayout, activePalette, reports.size) {
        mutableStateOf(host.buildStitchLoopBundle())
    }
    var showPayloadPreview by remember { mutableStateOf(false) }

    ThemedToolPanel(
        title = "Google Stitch Loop Integration",
        subtitle = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${StitchLoopService.STITCH_LOOP_URL}",
        accentColor = if (bundle.allPillarsHealthy) cs.primary else extra.warn,
        modifier = Modifier.fillMaxWidth().testTag("stitch_loop_panel"),
    ) {
        Text(
            text = "Connects Linkpoint v${BuildConfig.VERSION_NAME} (${StitchLoopService.GITHUB_REPOSITORY}) with Google Stitch Loop for continuous 4-step optimization (Suggestions → Solutions → Build → Monitor) across crash telemetry, 3D mesh/shader integrity, WCAG contrast, and Ktheme tokens.",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )

        Surface(
            color = cs.surfaceContainerLowest,
            border = BorderStroke(1.dp, cs.outlineVariant),
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth().testTag("stitch_loop_pillars_box"),
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Loop Health Score: ${bundle.overallScorePercent}% · Active Tokens: ${bundle.activeLayoutPack} × ${bundle.activePalette}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = if (bundle.allPillarsHealthy) extra.ok else extra.warn,
                )
                for (ev in bundle.pillarEvaluations) {
                    val badge = if (ev.healthy) "PASS" else "ATTN"
                    Text(
                        text = "• [$badge ${ev.scorePercent}%] ${ev.pillar.label}: ${ev.summary}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (ev.healthy) cs.onSurface else cs.error,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = {
                    val fresh = host.buildStitchLoopBundle()
                    bundle = fresh
                    host.openStitchLoop(ctx, fresh)
                    onStatusNotice("Opened ${StitchLoopService.STITCH_LOOP_URL} and copied v${fresh.appVersion} Loop bundle to clipboard.")
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("stitch_loop_open_button"),
            ) {
                Icon(Icons.Filled.CloudUpload, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Open Stitch Loop")
            }
            OutlinedButton(
                onClick = {
                    bundle = host.buildStitchLoopBundle()
                    onStatusNotice("Refreshed Stitch Loop telemetry bundle (${bundle.overallScorePercent}% health).")
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("stitch_loop_refresh_button"),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Refresh")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = {
                    val fresh = host.buildStitchLoopBundle()
                    bundle = fresh
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(
                        android.content.ClipData.newPlainText(
                            "Stitch Loop JSON",
                            StitchLoopService.toJson(fresh),
                        ),
                    )
                    onStatusNotice("Copied Stitch Loop JSON telemetry bundle (v${fresh.appVersion}) to clipboard.")
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("stitch_loop_copy_json_button"),
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Copy Loop JSON")
            }
            OutlinedButton(
                onClick = {
                    val kthemeJson = host.exportActiveKthemeJson()
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(
                        android.content.ClipData.newPlainText(
                            "Linkpoint Ktheme JSON",
                            kthemeJson,
                        ),
                    )
                    onStatusNotice("Exported active Ktheme JSON (${bundle.activePalette} × ${bundle.activeLayoutPack}) to clipboard for Stitch.")
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("stitch_loop_export_ktheme_button"),
            ) {
                Icon(Icons.Filled.Share, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Export Ktheme")
            }
        }

        TextButton(
            onClick = { showPayloadPreview = !showPayloadPreview },
            modifier = Modifier
                .heightIn(min = 48.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("stitch_loop_toggle_preview"),
        ) {
            Text(if (showPayloadPreview) "Hide Stitch Loop Brief & JSON" else "Inspect Stitch Loop Brief & JSON")
        }

        if (showPayloadPreview) {
            Surface(
                color = cs.surfaceContainerLowest,
                border = BorderStroke(1.dp, cs.outlineVariant),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 200.dp),
            ) {
                Text(
                    text = StitchLoopService.toMarkdown(bundle) + "\n\n" + StitchLoopService.toJson(bundle),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                    ),
                    color = cs.onSurface,
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                )
            }
        }
    }
}