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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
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
 * Automatically displayed at startup whenever an unreviewed fatal JVM crash or Android 11+
 * native/ANR crash was captured from the previous launch. Styled natively for all 6 Layout Packs.
 */
@Composable
fun CrashDetectedDialog(host: ViewerHost) {
    val crash by host.bugReporter.pendingCrashPrompt.collectAsState()
    val endpoint by host.bugReporter.uploadEndpoint.collectAsState()
    val report = crash ?: return
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var notes by remember(report.id) { mutableStateOf(report.userNotes) }
    var showTrace by remember(report.id) { mutableStateOf(false) }

    Dialog(onDismissRequest = { host.bugReporter.markReviewed(report.id, dismiss = true) }) {
        ThemedToolPanel(
            title = "Crash Report Captured",
            subtitle = "${report.severity.label} · ${formatReportTime(report.timestampMs)}",
            accentColor = cs.error,
            onClose = { host.bugReporter.markReviewed(report.id, dismiss = true) },
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .testTag("crash_detected_dialog"),
        ) {
            Text(
                text = report.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = cs.onSurface,
            )
            Text(
                text = "Linkpoint automatically captured and sanitized this crash (credentials, tokens, and IPs are redacted).",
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
                modifier = Modifier.testTag("crash_dialog_toggle_trace"),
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        if (notes.isNotBlank()) host.bugReporter.updateUserNotes(report.id, notes)
                        val latest = host.bugReporter.reports.value.firstOrNull { it.id == report.id } ?: report
                        host.bugReporter.shareReport(ctx, latest)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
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
                            host.bugReporter.markReviewed(report.id)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.secondary,
                            contentColor = cs.onSecondary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("crash_dialog_upload"),
                    ) {
                        Icon(Icons.Filled.CloudUpload, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Send")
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
                        host.bugReporter.markReviewed(report.id)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("crash_dialog_copy"),
                ) {
                    Text("Copy Markdown")
                }
                TextButton(
                    onClick = { host.bugReporter.markReviewed(report.id, dismiss = true) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("crash_dialog_dismiss"),
                ) {
                    Text("Dismiss")
                }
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

            item(key = "bug_reporting_settings") {
                ThemedToolPanel(
                    title = "Automatic Bug Reporting",
                    subtitle = "${reports.size} captured · Credentials & IPs redacted",
                    accentColor = cs.primary,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = autoCapture,
                            onCheckedChange = { host.bugReporter.setAutoCaptureEnabled(it) },
                            modifier = Modifier.testTag("bug_auto_capture_switch"),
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
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = autoUpload,
                            onCheckedChange = { host.bugReporter.setAutoUploadEnabled(it) },
                            modifier = Modifier.testTag("bug_auto_upload_switch"),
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
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("bug_save_endpoint"),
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
                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("bug_test_capture"),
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
                    subtitle = "Auto-attaches breadcrumbs, device info & shader status",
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
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("manual_bug_submit"),
                    ) {
                        Text("Create Bug Report")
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
                            modifier = Modifier.testTag("bug_clear_all"),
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
                        modifier = Modifier.testTag("bug_filter_all"),
                    )
                    for (sev in BugReportSeverity.entries) {
                        val count = reports.count { it.severity == sev }
                        if (count > 0) {
                            ThemedHudChip(
                                label = "${sev.label} ($count)",
                                active = severityFilter == sev,
                                onClick = { severityFilter = if (severityFilter == sev) null else sev },
                                modifier = Modifier.testTag("bug_filter_${sev.name.lowercase()}"),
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(
                onClick = onToggleExpand,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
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
