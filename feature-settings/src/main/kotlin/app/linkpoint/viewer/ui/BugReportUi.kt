package app.linkpoint.viewer.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.GitHubBugReportBuilder
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.model.SimStatsFreshness
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.diagnostics.BugReportSaveResult
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SegmentedMeter
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.labelRes
import kotlinx.coroutines.launch
import kotlin.io.encoding.Base64

const val GITHUB_ISSUES_REPO_SLUG = "Kaleaon/Linkpoint-Android"

private fun formatReportTime(
    ms: Long,
    locale: java.util.Locale = java.util.Locale.getDefault(),
): String = runCatching {
    LocaleFormatters.formatLocalizedDateTime(ms, locale = locale)
}.getOrDefault("$ms")

/**
 * Automatically displayed on LoginScreen (and at startup) whenever an unacknowledged fatal JVM crash
 * or Android 11+ native/ANR crash was captured from the previous launch. Styled natively across all
 * 8 Linkpoint Layout Packs and 41 Ktheme palettes with a prominent one-tap "Send bug report" button
 * that opens a pre-filled GitHub issue on `Kaleaon/Linkpoint-Android`.
 */
@Composable
fun CrashDetectedDialog(
    host: ViewerHost,
    reportOverride: BugReport? = null,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val crash by host.bugReporter.pendingCrashPrompt.collectAsStateWithLifecycle()
    val endpoint by host.bugReporter.uploadEndpoint.collectAsStateWithLifecycle()
    val uploadingReports by host.bugReporter.uploadingReports.collectAsStateWithLifecycle()
    val report = reportOverride ?: crash ?: return
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val scope = rememberCoroutineScope()
    var notes by remember(report.id) { mutableStateOf(report.userNotes) }
    var showTrace by remember(report.id) { mutableStateOf(false) }
    var saveNotice by remember(report.id) { mutableStateOf<String?>(null) }
    val githubPreview = remember(report, notes) {
        GitHubBugReportBuilder.build(report = report, additionalNotes = notes)
    }

    ThemedDialog(
        title = viewerStringResource("shell_bug_report_previous_crash_title", "Previous Crash Detected"),
        subtitle = "${stringResource(report.severity.labelRes())} · ${formatReportTime(report.timestampMs, locale = activeLocale)}",
        accentColor = cs.error,
        onDismissRequest = { host.bugReporter.dismissCrashPrompt(report.id) },
        scrollableBody = true,
        maxWidth = 520.dp,
        paneTitleText = viewerStringResource("shell_bug_report_previous_crash_pane_title", "Previous crash detected"),
        modifier = Modifier.testTag("crash_detected_dialog"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = report.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = contentCs.onSurface,
        )
        Text(
            text = viewerStringResource("shell_bug_report_linkpoint_crashed_during_your_previous", "Linkpoint crashed during your previous session. Passwords, auth tokens, session IDs, capability URLs, and public IPs were redacted automatically."),
            style = MaterialTheme.typography.bodySmall,
            color = contentCs.onSurfaceVariant,
        )
        ThemedTextField(
            value = notes,
            onValueChange = { notes = it.take(1000) },
            label = { Text(viewerStringResource("shell_bug_report_what_were_you_doing_optional", "What were you doing? (optional)")) },
            maxLines = 3,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("crash_dialog_notes_input"),
        )
        ThemedButton(
            onClick = { showTrace = !showTrace },
            modifier = Modifier
                .heightIn(min = 48.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("crash_dialog_toggle_trace"),
            variant = ThemedButtonVariant.TEXT,
        ) {
            Text(
                stringResource(
                    if (showTrace) ViewerResourceBridge.stringResByName("shell_bug_report_hide_stack_trace", "Hide Sanitized Stack Trace") else ViewerResourceBridge.stringResByName("shell_bug_report_inspect_stack_trace", "Inspect Sanitized Stack Trace"),
                ),
            )
        }
        if (showTrace) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = contentCs.surfaceContainerLowest,
                shape = LocalLinkpointLook.current.tileShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = report.stackTrace.ifBlank { report.message },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    ),
                    color = contentCs.onSurface,
                    modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            }
        }
        val crashHasScene = report.sceneReportMarkdown.isNotBlank()
        val crashHasSnap = !report.snapshotFileName.isNullOrBlank() || !report.snapshotThumbnailDataUri.isNullOrBlank()
        if (crashHasScene || crashHasSnap) {
            val crashAttachments = buildList {
                if (crashHasScene) add("Full 3D Scene (${report.sceneDrawnCount}/${report.sceneObjectCount} objs)")
                if (crashHasSnap) add("Snapshot (${report.snapshotWidthPx}x${report.snapshotHeightPx})")
            }.joinToString(" · ")
            Text(
                text = viewerStringResource("shell_bug_report_included_diagnostics", "Included diagnostics: %1\$s", crashAttachments),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.primary,
                modifier = Modifier.testTag("crash_dialog_attachments_info"),
            )
        }
        if (githubPreview.isTruncated) {
            ThemedInlineStatusBanner(
                message = viewerStringResource("shell_bug_report_long_stack_trace_will_be", "Long stack trace will be trimmed to fit GitHub URL limits; the full sanitized report will also be copied to your clipboard automatically."),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("crash_dialog_truncation_notice"),
            )
        }
        ThemedButton(
            onClick = {
                host.bugReporter.sendBugReportToGitHub(
                    ctx = ctx,
                    report = report,
                    additionalNotes = notes,
                )
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = contentCs.error,
                contentColor = contentCs.onError,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_send_github_cd", "Send bug report to GitHub")) }
                .testTag("crash_dialog_send_github"),
        ) {
            Icon(LinkpointIcons.System.BugReport, contentDescription = null)
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("shell_bug_report_send_bug_report", "Send bug report"), fontWeight = FontWeight.SemiBold)
        }
        if (AutoBugReporter.isValidEndpoint(endpoint)) {
            ThemedButton(
                enabled = !uploadingReports,
                onClick = {
                    if (notes.isNotBlank()) host.bugReporter.updateUserNotes(report.id, notes)
                    scope.launch {
                        val res = host.bugReporter.uploadReportByIdNow(report.id)
                        saveNotice = res.message
                        if (res.uploaded) {
                            host.bugReporter.dismissCrashPrompt(report.id)
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.secondary,
                    contentColor = contentCs.onSecondary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_send_crash_endpoint_cd", "Send crash report to reporting endpoint")) }
                    .testTag("crash_dialog_upload"),
            ) {
                Icon(LinkpointIcons.System.CloudUpload, contentDescription = null)
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    stringResource(
                        if (uploadingReports) ViewerResourceBridge.stringResByName("shell_bug_report_sending_to_endpoint", "Sending Report…") else ViewerResourceBridge.stringResByName("shell_bug_report_send_to_endpoint", "Send Diagnostic Report"),
                    ),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        ThemedButton(
            onClick = {
                val res = host.bugReporter.saveReportToDownloads(
                    ctx = ctx,
                    report = report,
                    additionalNotes = notes,
                    markAsReviewed = false,
                )
                when (res) {
                    is BugReportSaveResult.Saved -> {
                        saveNotice = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_saved_to", "Saved to %1\$s"), res.locationLabel)
                    }

                    is BugReportSaveResult.Failed -> {
                        saveNotice = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_save_failed", "Save failed: %1\$s"), res.reason)
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_save_crash_downloads_cd", "Save crash report to Downloads folder")) }
                .testTag("crash_dialog_save_downloads"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(LinkpointIcons.Action.Download, contentDescription = null)
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("shell_bug_report_save_to_downloads", "Save to Downloads"))
        }
        saveNotice?.let { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("crash_dialog_send_notice"),
            )
        }
        ThemedButton(
            onClick = {
                if (notes.isNotBlank()) host.bugReporter.updateUserNotes(report.id, notes)
                val latest = host.bugReporter.reports.value.firstOrNull { it.id == report.id } ?: report
                host.bugReporter.shareReport(ctx, latest)
                host.bugReporter.dismissCrashPrompt(report.id)
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("crash_dialog_share"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(LinkpointIcons.Action.Share, contentDescription = null)
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(viewerStringResource("shell_bug_report_share", "Share"))
        }
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedButton(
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
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(viewerStringResource("shell_bug_report_copy_markdown", "Copy Markdown"))
            }
            ThemedButton(
                onClick = { host.bugReporter.dismissCrashPrompt(report.id) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_dismiss_crash_prompt_cd", "Dismiss crash report prompt")) }
                    .testTag("crash_dialog_dismiss"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(viewerStringResource("shell_bug_report_not_now", "Not now"))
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
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val pendingCrash by host.bugReporter.pendingCrashPrompt.collectAsStateWithLifecycle()
    val allReports by host.bugReporter.reports.collectAsStateWithLifecycle()
    LaunchedEffect(host.bugReporter) {
        host.bugReporter.ensureReportsHydratedAsync()
    }
    val endpoint by host.bugReporter.uploadEndpoint.collectAsStateWithLifecycle()
    val uploadingReports by host.bugReporter.uploadingReports.collectAsStateWithLifecycle()
    val crashReport = pendingCrash ?: remember(allReports) {
        allReports.firstOrNull {
            (it.severity == BugReportSeverity.FATAL_CRASH || it.severity == BugReportSeverity.NATIVE_OR_ANR) &&
                it.status == BugReportStatus.PENDING
        }
    } ?: return

    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val scope = rememberCoroutineScope()
    var saveNotice by remember(crashReport.id) { mutableStateOf<String?>(null) }

    ThemedToolPanel(
        title = viewerStringResource("shell_bug_report_crash_banner_title", "Crash Detected — Send Bug Report"),
        subtitle = "${stringResource(crashReport.severity.labelRes())} · ${formatReportTime(crashReport.timestampMs, locale = activeLocale)}",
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
            modifier = Modifier
                .linkpointAssertiveAlert(
                    announcement = viewerStringResource("shell_bug_report_crash_announcement", "Crash detected from previous session: %1\$s", crashReport.title),
                )
                .testTag("login_post_crash_alert"),
        )
        Text(
            text = viewerStringResource("shell_bug_report_a_sanitized_crash_report_is", "A sanitized crash report is ready. Send it to the reporting endpoint, GitHub Issues, Downloads, or inspect details."),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedButton(
                onClick = { host.bugReporter.sendBugReportToGitHub(ctx, crashReport) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_send_github_cd", "Send bug report to GitHub")) }
                    .testTag("login_banner_send_bug_report_button"),
            ) {
                Icon(LinkpointIcons.System.BugReport, contentDescription = null)
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(viewerStringResource("shell_bug_report_send_bug_report", "Send bug report"))
            }
            ThemedButton(
                onClick = {
                    when (val res = host.bugReporter.saveReportToDownloads(ctx, crashReport, markAsReviewed = false)) {
                        is BugReportSaveResult.Saved -> saveNotice = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_saved_to", "Saved to %1\$s"), res.locationLabel)
                        is BugReportSaveResult.Failed -> saveNotice = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_save_failed", "Save failed: %1\$s"), res.reason)
                    }
                },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_save_crash_downloads_cd", "Save crash report to Downloads folder")) }
                    .testTag("login_banner_save_downloads_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Action.Download, contentDescription = null)
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(viewerStringResource("shell_bug_report_save", "Save"))
            }
            ThemedButton(
                onClick = { host.bugReporter.reopenCrashPrompt(crashReport.id) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("login_review_crash_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(viewerStringResource("shell_bug_report_details", "Details"))
            }
        }
        if (AutoBugReporter.isValidEndpoint(endpoint)) {
            ThemedButton(
                enabled = !uploadingReports,
                onClick = {
                    scope.launch {
                        val res = host.bugReporter.uploadReportByIdNow(crashReport.id)
                        saveNotice = res.message
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.secondary,
                    contentColor = cs.onSecondary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_send_crash_endpoint_cd", "Send crash report to reporting endpoint")) }
                    .testTag("login_banner_send_endpoint_button"),
            ) {
                Icon(LinkpointIcons.System.CloudUpload, contentDescription = null)
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    stringResource(
                        if (uploadingReports) ViewerResourceBridge.stringResByName("shell_bug_report_sending_to_endpoint", "Sending Report…") else ViewerResourceBridge.stringResByName("shell_bug_report_send_to_endpoint", "Send Diagnostic Report"),
                    ),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        saveNotice?.let { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("crash_banner_save_notice"),
            )
        }
    }
}

/**
 * Matches a diagnostic report's [gridName] against a `SCREEN_DIAGNOSTICS` sub-view profile
 * (`agni` for Main Grid or `aditi` for Beta Grid).
 */
fun matchesDiagnosticsGridProfile(
    gridName: String,
    profileId: String?,
): Boolean {
    val normalizedProfile = profileId?.trim()?.lowercase()
    if (normalizedProfile.isNullOrEmpty()) return true
    val normalizedGrid = gridName.trim().lowercase()
    val isAditi = normalizedGrid.contains("aditi") || normalizedGrid.contains("beta")
    return when (normalizedProfile) {
        "aditi" -> isAditi
        "agni" -> !isAditi
        else -> true
    }
}

/**
 * Full Diagnostics, Mobile `.filamat` Shader Status, and Automatic Bug Reporting console.
 * Adapts to all 6 Linkpoint Layout Packs via [ThemedToolPanel] and [ThemedSectionTitle].
 */
@Composable
fun DiagnosticsAndBugReportsContent(
    host: ViewerHost,
    gridProfileFilter: String? = null,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val scope = rememberCoroutineScope()
    val session = host.session
    val connState by session.state.collectAsStateWithLifecycle()
    val region by session.region.collectAsStateWithLifecycle()
    val caps by session.capabilities.collectAsStateWithLifecycle()
    val simTelemetry by session.simTelemetry.collectAsStateWithLifecycle()
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    // C.17: age must advance even when no new sample arrives, so live flips to stale.
    var telemetryNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        host.bugReporter.ensureReportsHydratedAsync()
        while (true) {
            telemetryNowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(1_000L)
        }
    }
    val clipboard = LocalClipboard.current
    val reports by host.bugReporter.reports.collectAsStateWithLifecycle()
    val autoCapture by host.bugReporter.autoCaptureEnabled.collectAsStateWithLifecycle()
    val autoUpload by host.bugReporter.autoUploadEnabled.collectAsStateWithLifecycle()
    val autoSaveDownloads by host.bugReporter.autoSaveToDownloadsEnabled.collectAsStateWithLifecycle()
    val uploadingReports by host.bugReporter.uploadingReports.collectAsStateWithLifecycle()
    val lastUploadSummary by host.bugReporter.lastUploadSummary.collectAsStateWithLifecycle()
    val lastDownloadsExport by host.bugReporter.lastDownloadsExport.collectAsStateWithLifecycle()
    val savedEndpoint by host.bugReporter.uploadEndpoint.collectAsStateWithLifecycle()
    val cachedViewportSnap by host.lastCapturedSnapshot.collectAsStateWithLifecycle()
    val materialRecords by MobileMaterialCompiler.records.collectAsStateWithLifecycle()

    var endpointDraft by remember(savedEndpoint) { mutableStateOf(savedEndpoint) }
    var manualTitle by remember { mutableStateOf("") }
    var manualNotes by remember { mutableStateOf("") }
    var includeFull3dScene by remember { mutableStateOf(true) }
    var includeSnapshotAttachment by remember { mutableStateOf(true) }
    var pickedSnapshot by remember { mutableStateOf<CapturedSnapshot?>(null) }
    var submittingManualReport by remember { mutableStateOf(false) }
    var severityFilter by remember { mutableStateOf<BugReportSeverity?>(null) }
    var expandedReportId by remember { mutableStateOf<String?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var cacheBytes by remember { mutableLongStateOf(MobileMaterialCompiler.cacheSizeBytes(ctx)) }
    var showClearShaderCacheConfirm by remember { mutableStateOf(false) }
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val pickSnapshotLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val loaded = SnapshotCapture.loadSnapshotFromUri(ctx, uri)
                if (loaded != null) {
                    pickedSnapshot = loaded
                    includeSnapshotAttachment = true
                    statusNotice = ctx.getString(
                        ViewerResourceBridge.stringResByName("shell_bug_report_snapshot_attached_dims", "Attached snapshot (%1\$dx%2\$d) to bug report."),
                        loaded.width,
                        loaded.height,
                    )
                } else {
                    statusNotice = ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_could_not_load_image", "Could not load selected image."))
                }
            }
        }
    }

    val activeSnapshot = pickedSnapshot ?: if (includeSnapshotAttachment) cachedViewportSnap else null
    val networkTelemetry = remember(session, telemetryNowMs) { session.networkTelemetrySnapshot() }
    val assetTelemetry = remember(host, telemetryNowMs) { host.assetPipelineTelemetrySnapshot() }

    val profileReports = remember(reports, gridProfileFilter) {
        reports.filter { matchesDiagnosticsGridProfile(it.gridName, gridProfileFilter) }
    }
    val pendingCount = remember(profileReports) { profileReports.count { it.status == BugReportStatus.PENDING } }
    val sentCount = remember(profileReports) { profileReports.count { it.status == BugReportStatus.SENT } }
    val failedCount = remember(profileReports) { profileReports.count { it.status == BugReportStatus.FAILED } }

    val filteredReports = remember(profileReports, severityFilter) {
        if (severityFilter == null) profileReports else profileReports.filter { it.severity == severityFilter }
    }
    val density = LocalLinkpointLook.current.densityTokens

    val sectionState = DiagnosticsSectionsState(
        host = host,
        ctx = ctx,
        cs = cs,
        extra = extra,
        scope = scope,
        session = session,
        connState = connState,
        region = region,
        caps = caps,
        reports = reports,
        profileReports = profileReports,
        filteredReports = filteredReports,
        pendingCount = pendingCount,
        sentCount = sentCount,
        failedCount = failedCount,
        autoCapture = autoCapture,
        autoUpload = autoUpload,
        autoSaveDownloads = autoSaveDownloads,
        uploadingReports = uploadingReports,
        lastUploadSummary = lastUploadSummary,
        lastDownloadsExport = lastDownloadsExport,
        savedEndpoint = savedEndpoint,
        cachedViewportSnap = cachedViewportSnap,
        activeSnapshot = activeSnapshot,
        density = density,
        customGrids = customGrids,
        gridProfileFilter = gridProfileFilter,
        clipboard = clipboard,
        listSpacing = density.listSpacing,
        cardPadding = density.cardPadding,
        snack = snack,
        pickSnapshot = {
            val _ = pickSnapshotLauncher.safeLaunch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            ) {
                statusNotice = ctx.getString(ViewerResourceBridge.stringResByName("picker_photo_unavailable", "No photo picker app is available on this device."))
            }
        },
        getEndpointDraft = { endpointDraft },
        setEndpointDraft = { endpointDraft = it },
        getManualTitle = { manualTitle },
        setManualTitle = { manualTitle = it },
        getManualNotes = { manualNotes },
        setManualNotes = { manualNotes = it },
        getIncludeFull3dScene = { includeFull3dScene },
        setIncludeFull3dScene = { includeFull3dScene = it },
        getIncludeSnapshotAttachment = { includeSnapshotAttachment },
        setIncludeSnapshotAttachment = { includeSnapshotAttachment = it },
        getPickedSnapshot = { pickedSnapshot },
        setPickedSnapshot = { pickedSnapshot = it },
        getSubmittingManualReport = { submittingManualReport },
        setSubmittingManualReport = { submittingManualReport = it },
        getSeverityFilter = { severityFilter },
        setSeverityFilter = { severityFilter = it },
        getStatusNotice = { statusNotice },
        setStatusNotice = { statusNotice = it },
    )
    DiagnosticsAndBugReportsListHost(
        sectionState = sectionState,
        simTelemetry = simTelemetry,
        networkTelemetry = networkTelemetry,
        assetTelemetry = assetTelemetry,
        telemetryNowMs = telemetryNowMs,
        cacheBytes = cacheBytes,
        materialRecords = materialRecords,
        expandedReportId = expandedReportId,
        onExpandedReportIdChange = { expandedReportId = it },
        hostSnack = hostSnack,
        fallbackSnack = fallbackSnack,
        showClearShaderCacheConfirm = showClearShaderCacheConfirm,
        onShowClearShaderCacheConfirmChange = { showClearShaderCacheConfirm = it },
        onCacheBytesCleared = { cacheBytes = it },
    )
}

fun bugReportDownloadsNotice(ctx: Context, result: BugReportSaveResult): String = when (result) {
    is BugReportSaveResult.Saved -> ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_saved_to", "Saved to %1\$s"), result.locationLabel)
    is BugReportSaveResult.Failed -> ctx.getString(ViewerResourceBridge.stringResByName("shell_bug_report_downloads_export_failed", "Downloads export failed: %1\$s"), result.reason)
}

@Composable
fun MobileFilamatStatusPanel(
    cacheBytes: Long,
    materialRecords: List<MaterialCompileRecord>,
    onClearCache: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedToolPanel(
        title = viewerStringResource("shell_bug_report_mobile_shaders_title", "Mobile Filament Shaders (.filamat)"),
        subtitle = viewerStringResource("shell_bug_report_mobile_shaders_subtitle", "filamat-android %1\$s · Cache %2\$d KB", MobileMaterialCompiler.FILAMENT_VERSION, cacheBytes / 1024),
        accentColor = cs.secondary,
    ) {
        Text(
            viewerStringResource("shell_bug_report_custom_mat_shaders_compile_natively", "Custom .mat shaders compile natively on-device into mobile OpenGL ES .filamat binaries and persist in cache."),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        if (materialRecords.isEmpty()) {
            Text(
                viewerStringResource("shell_bug_report_enter_the_3d_world_tab", "Enter the 3D World tab to initialize Filament and populate live material metrics."),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                for (rec in materialRecords) {
                    val hasError = rec.error != null
                    val shaderState = if (hasError) {
                        viewerStringResource("shell_bug_report_shader_error_detail", "Error: %1\$s", rec.error ?: "")
                    } else {
                        viewerStringResource("shell_bug_report_compiled_ok_state", "Compiled OK")
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(
                                mergeDescendants = true,
                                properties = AccessibleControlsDefaults.buildStatusSemantics(
                                    label = rec.name,
                                    state = shaderState,
                                ),
                            ),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedStatusBadge(
                            label = stringResource(if (hasError) ViewerResourceBridge.stringResByName("shell_bug_report_status_error", "Error") else ViewerResourceBridge.stringResByName("shell_notification_center_ok", "OK")),
                            icon = if (hasError) LinkpointIcons.Status.ErrorOutline else LinkpointIcons.Status.CheckCircle,
                            tone = if (hasError) StatusBadgeTone.ERROR else StatusBadgeTone.POSITIVE,
                            stateDescriptionText = stringResource(
                                if (hasError) ViewerResourceBridge.stringResByName("shell_bug_report_shader_error_state", "Shader error") else ViewerResourceBridge.stringResByName("shell_bug_report_compiled_ok_state", "Compiled OK"),
                            ),
                        )
                        Text(
                            text = rec.name,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                            color = if (hasError) cs.error else cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${rec.source} · ${rec.sizeBytes / 1024} KB · ${rec.compileMs}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasError) cs.error else cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        ThemedButton(
            onClick = onClearCache,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("filamat_clear_cache_button"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(LinkpointIcons.Action.Refresh, contentDescription = null)
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(viewerStringResource("shell_bug_report_clear_mobile_filamat_shader_cache", "Clear Mobile .filamat Shader Cache"))
        }
    }
}

@Composable
fun BugReportCard(
    report: BugReport,
    expanded: Boolean,
    canUpload: Boolean,
    uploadingReports: Boolean,
    snapshotFileProvider: () -> java.io.File?,
    onToggleExpand: () -> Unit,
    onSendGitHub: () -> Unit,
    onSaveToDownloads: () -> Unit,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    onUpload: () -> Unit,
    onDelete: () -> Unit,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val accent = when (report.severity) {
        BugReportSeverity.FATAL_CRASH, BugReportSeverity.NATIVE_OR_ANR -> cs.error
        BugReportSeverity.RENDERER_ERROR, BugReportSeverity.NETWORK_ERROR -> extra.warn
        BugReportSeverity.NON_FATAL_ERROR -> cs.tertiary
        BugReportSeverity.USER_FEEDBACK -> cs.primary
    }
    val hasScene = report.sceneReportMarkdown.isNotBlank()
    val hasSnapshot = !report.snapshotFileName.isNullOrBlank() || !report.snapshotThumbnailDataUri.isNullOrBlank()
    var inspectedDetail by remember(report.id) { mutableStateOf<Pair<String, String>?>(null) }

    inspectedDetail?.let { (detailTitle, detailBody) ->
        ThemedDialog(
            title = detailTitle,
            subtitle = report.title,
            accentColor = accent,
            onDismissRequest = { inspectedDetail = null },
            scrollableBody = true,
            maxWidth = 560.dp,
        ) {
            val contentCs = MaterialTheme.colorScheme
            Text(
                text = detailBody,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                ),
                color = contentCs.onSurface,
            )
        }
    }

    ThemedToolPanel(
        title = report.title,
        subtitle = "${stringResource(report.severity.labelRes())} · ${stringResource(report.status.labelRes())} · x${report.occurrenceCount} · ${formatReportTime(report.timestampMs, locale = activeLocale)}",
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
        if (hasScene || hasSnapshot) {
            val badgeLine = buildList {
                if (hasScene) add("3D Scene (${report.sceneDrawnCount}/${report.sceneObjectCount} objs)")
                if (hasSnapshot) add("Snapshot (${report.snapshotWidthPx}x${report.snapshotHeightPx})")
            }.joinToString(" · ")
            Text(
                text = viewerStringResource("shell_bug_report_includes", "Includes: %1\$s", badgeLine),
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier.testTag("bug_card_attachments_${report.fingerprint}"),
            )
        }
        if (!report.lastUploadError.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = viewerStringResource("shell_bug_report_last_upload_error", "Last upload error: %1\$s", report.lastUploadError.orEmpty()),
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.labelSmall,
                liveRegionMode = LiveRegionMode.Polite,
            )
        }
        if (expanded) {
            Text(
                text = viewerStringResource(
                    "shell_bug_report_device_summary", "Device: %1\$s · Android %2\$s · %3\$s\nRegion: %4\$s · Theme: %5\$s/%6\$s · Materials: %7\$d",
                    report.deviceModel,
                    report.androidVersion,
                    report.abi,
                    report.regionName,
                    report.layoutPack,
                    report.palette,
                    report.materialStatuses.size,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            if (report.userNotes.isNotBlank()) {
                Text(viewerStringResource("shell_bug_report_notes", "Notes: %1\$s", report.userNotes), style = MaterialTheme.typography.bodySmall)
            }
            if (hasSnapshot) {
                val cardPreviewMaxPx = with(LocalDensity.current) { 200.dp.roundToPx().coerceAtLeast(1) }
                var decodedBitmap by remember(report.id, report.snapshotFileName, report.snapshotThumbnailDataUri, expanded, cardPreviewMaxPx) {
                    mutableStateOf<ImageBitmap?>(null)
                }
                var decodeFinished by remember(report.id, report.snapshotFileName, report.snapshotThumbnailDataUri, expanded, cardPreviewMaxPx) {
                    mutableStateOf(false)
                }
                LaunchedEffect(report.id, report.snapshotFileName, report.snapshotThumbnailDataUri, expanded, cardPreviewMaxPx) {
                    decodedBitmap = null
                    decodeFinished = false
                    val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val fromFile = snapshotFileProvider()?.let { file ->
                            BoundedBitmapDecoder.decodeFile(
                                file = file,
                                maxEdgePx = cardPreviewMaxPx,
                            )
                        }
                        val bmp = fromFile ?: report.snapshotThumbnailDataUri
                            ?.substringAfter("base64,", "")
                            ?.takeIf { it.isNotBlank() }
                            ?.let { b64 ->
                                runCatching {
                                    Base64.Mime.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(b64)
                                }.getOrNull()
                            }
                            ?.let { raw ->
                                BoundedBitmapDecoder.decodeByteArray(
                                    bytes = raw,
                                    maxEdgePx = cardPreviewMaxPx,
                                )
                            }
                        bmp?.asImageBitmap()
                    }
                    decodedBitmap = loaded
                    decodeFinished = true
                }
                val previewBmp = decodedBitmap
                if (previewBmp != null || !decodeFinished) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLowest,
                        shape = LocalLinkpointLook.current.tileShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bug_card_snapshot_preview_${report.fingerprint}"),
                    ) {
                        val frostedCs = MaterialTheme.colorScheme
                        if (previewBmp != null) {
                            Image(
                                bitmap = previewBmp,
                                contentDescription = viewerStringResource("shell_bug_report_snapshot_attached_cd", "Snapshot attached to %1\$s", report.title),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .adaptiveViewportMaxHeight(
                                        viewportFraction = 0.32f,
                                        minCapFloor = 120.dp,
                                        fallbackMaxHeight = 200.dp,
                                    )
                                    .padding(LocalLinkpointDensity.current.compactSpacing)
                                    .clip(LocalLinkpointLook.current.tileShape),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 120.dp)
                                    .padding(LocalLinkpointDensity.current.compactSpacing)
                                    .clip(LocalLinkpointLook.current.tileShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Media.CameraSnapshot,
                                    contentDescription = null,
                                    tint = frostedCs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            if (report.stackTrace.isNotBlank()) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLowest,
                    shape = LocalLinkpointLook.current.tileShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = report.stackTrace.take(4000),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                        ),
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                    )
                }
                val stackTraceDetailTitle = viewerStringResource("shell_bug_report_detail_stack_trace", "Stack Trace")
                ThemedButton(
                    onClick = { inspectedDetail = stackTraceDetailTitle to report.stackTrace },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(viewerStringResource("shell_bug_report_inspect_full_stack_trace", "Inspect Full Stack Trace"))
                }
            }
            if (hasScene) {
                Text(
                    text = viewerStringResource("shell_bug_report_full_3d_scene_report_scene", "Full 3D Scene Report (%1\$s scene objs · %2\$s drawn):", report.sceneObjectCount, report.sceneDrawnCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLowest,
                    shape = LocalLinkpointLook.current.tileShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bug_card_scene_preview_${report.fingerprint}"),
                ) {
                    Text(
                        text = report.sceneReportMarkdown.take(12_000),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                        ),
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                    )
                }
                val sceneReportDetailTitle = viewerStringResource("shell_bug_report_detail_3d_scene_report", "3D Scene Report")
                ThemedButton(
                    onClick = { inspectedDetail = sceneReportDetailTitle to report.sceneReportMarkdown },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(viewerStringResource("shell_bug_report_inspect_full_3d_scene_report", "Inspect Full 3D Scene Report"))
                }
            }
            if (report.breadcrumbs.isNotEmpty()) {
                val breadcrumbsHeader = viewerStringResource("shell_bug_report_recent_breadcrumbs", "Recent Breadcrumbs:")
                Text(
                    text = breadcrumbsHeader + "\n" + report.breadcrumbs.takeLast(8).joinToString("\n") {
                        "• [${it.category}] ${it.message}"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                    color = cs.onSurfaceVariant,
                )
            }
        }
        val sendNamedGitHubCd = viewerStringResource("shell_bug_report_send_named_github_cd", "Send bug report %1\$s to GitHub", report.title)
        ThemedButton(
            onClick = onSendGitHub,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { contentDescription = sendNamedGitHubCd }
                .testTag("bug_card_send_github_${report.fingerprint}"),
        ) {
            Icon(LinkpointIcons.System.BugReport, contentDescription = null)
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("shell_bug_report_send_bug_report", "Send bug report"))
        }
        if (canUpload) {
            val sendNamedEndpointCd = viewerStringResource("shell_bug_report_send_named_endpoint_cd", "Send bug report %1\$s to reporting endpoint", report.title)
            ThemedButton(
                enabled = !uploadingReports,
                onClick = onUpload,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.secondary,
                    contentColor = cs.onSecondary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = sendNamedEndpointCd }
                    .testTag("bug_card_send_endpoint_${report.fingerprint}"),
            ) {
                Icon(LinkpointIcons.System.CloudUpload, contentDescription = null)
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    stringResource(
                        if (uploadingReports) ViewerResourceBridge.stringResByName("shell_bug_report_sending_to_endpoint", "Sending Report…") else ViewerResourceBridge.stringResByName("shell_bug_report_send_to_endpoint", "Send Diagnostic Report"),
                    ),
                )
            }
        }
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 4.dp,
            verticalSpacing = 4.dp,
        ) {
            ThemedEntityActionButton(
                actionLabel = stringResource(
                    if (expanded) ViewerResourceBridge.stringResByName("shell_bug_report_hide_details", "Hide Details") else ViewerResourceBridge.stringResByName("shell_bug_report_details", "Details"),
                ),
                entityName = report.title,
                onClick = onToggleExpand,
                style = EntityActionButtonStyle.TEXT,
            )
            ThemedEntityIconButton(
                icon = LinkpointIcons.Action.Download,
                actionLabel = viewerStringResource("shell_bug_report_save_report_downloads_cd", "Save report to Downloads"),
                entityName = report.title,
                onClick = onSaveToDownloads,
                modifier = Modifier.testTag("bug_card_save_downloads_${report.fingerprint}"),
            )
            ThemedEntityIconButton(
                icon = LinkpointIcons.Action.Copy,
                actionLabel = viewerStringResource("shell_bug_report_copy_report_cd", "Copy report"),
                entityName = report.title,
                onClick = onCopy,
            )
            ThemedEntityIconButton(
                icon = LinkpointIcons.Action.Share,
                actionLabel = viewerStringResource("shell_bug_report_share_report_cd", "Share report"),
                entityName = report.title,
                onClick = onShare,
            )
            ThemedEntityIconButton(
                icon = LinkpointIcons.Action.Trash,
                actionLabel = viewerStringResource("shell_bug_report_delete_report_cd", "Delete report"),
                entityName = report.title,
                onClick = onDelete,
                tint = cs.error,
            )
        }
    }
}

fun resolveLivePacketLoss(
    simTelemetry: SimTelemetry,
    circuitPacketLossRatio: Float?,
): Float? = if (simTelemetry.hasLiveSample) {
    simTelemetry.packetLossRatio
} else {
    circuitPacketLossRatio
}

fun formatPacketLoss(
    packetLossRatio: Float?,
    locale: java.util.Locale = java.util.Locale.getDefault(),
): String = packetLossRatio?.let {
    LocaleFormatters.formatDecimal(
        (it * 100f).coerceIn(0f, 100f),
        decimals = 1,
        template = "%s%%",
        locale = locale,
    )
} ?: "—"

fun isPacketLossHealthy(
    isLive: Boolean,
    packetLossRatio: Float?,
): Boolean = isLive && (packetLossRatio?.let { it <= 0.02f } ?: false)

@Composable
fun localizedTelemetryAgeLabel(ageMs: Long?): String {
    if (ageMs == null) return viewerStringResource("diagnostics_telemetry_age_unknown", "age unknown")
    val sec = ageMs / 1_000L
    return when {
        sec < 60L -> viewerStringResource("diagnostics_telemetry_age_seconds", "%1\$ds ago", sec)
        sec < 3_600L -> viewerStringResource("diagnostics_telemetry_age_minutes", "%1\$dm ago", sec / 60L)
        sec < 86_400L -> viewerStringResource("diagnostics_telemetry_age_hours", "%1\$dh ago", sec / 3_600L)
        else -> viewerStringResource("diagnostics_telemetry_age_days", "%1\$dd ago", sec / 86_400L)
    }
}

@Composable
fun LiveSimulatorTelemetryPanel(
    simTelemetry: SimTelemetry,
    circuitPingRttMs: Long?,
    circuitPacketLossRatio: Float?,
    regionName: String?,
    nowMs: Long,
    onCopySnapshot: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val cs = MaterialTheme.colorScheme
    val extra = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens
    val fpsText = simTelemetry.simFps?.let { LocaleFormatters.formatDecimal(it, decimals = 1, locale = activeLocale) } ?: "—"
    val dilationText = simTelemetry.timeDilation?.let { LocaleFormatters.formatDecimal(it, decimals = 2, locale = activeLocale) } ?: "—"
    val liveRtt = simTelemetry.pingRttMs ?: circuitPingRttMs?.takeIf { it >= 0L }
    val pingText = liveRtt?.let { "$it ms" } ?: "—"
    val liveLoss = resolveLivePacketLoss(simTelemetry, circuitPacketLossRatio)
    val lossText = formatPacketLoss(liveLoss, locale = activeLocale)
    // C.17: absent/stale figures never default healthy and never take ok colour;
    // threshold colouring is suspended unless the sample is live.
    val freshness = simTelemetry.freshness(nowMs)
    val isLive = freshness == SimStatsFreshness.LIVE
    val fpsHealthy = isLive && (simTelemetry.simFps?.let { it >= 35f } ?: false)
    val dilationHealthy = isLive && (simTelemetry.timeDilation?.let { it >= 0.85f } ?: false)
    val pingHealthy = isLive && (liveRtt?.let { it <= 250L } ?: false)
    val lossHealthy = isPacketLossHealthy(isLive, liveLoss)
    val mutedAccent = cs.onSurfaceVariant
    val regionLabel = regionName?.takeIf { it.isNotBlank() }
        ?: viewerStringResource("diagnostics_telemetry_region_unknown", "Unknown region")
    val ageMs = simTelemetry.ageMs(nowMs)
    val ageLabel = localizedTelemetryAgeLabel(ageMs)
    val freshnessSubtitle = when (freshness) {
        SimStatsFreshness.LIVE -> viewerStringResource(
            "diagnostics_telemetry_subtitle_live",
            "Live · Updated %1\$s · %2\$s",
            ageLabel,
            regionLabel,
        )

        SimStatsFreshness.STALE -> if (ageMs != null && simTelemetry.updatedAtMs > 0L) {
            viewerStringResource(
                "diagnostics_telemetry_subtitle_stale",
                "Stale (last known) · Updated %1\$s · %2\$s",
                LocaleFormatters.formatLocalizedTime(simTelemetry.updatedAtMs, locale = activeLocale),
                regionLabel,
            )
        } else {
            viewerStringResource(
                "diagnostics_telemetry_subtitle_stale_unknown_age",
                "Stale (last known) · %1\$s · %2\$s",
                ageLabel,
                regionLabel,
            )
        }

        SimStatsFreshness.NO_SAMPLE -> viewerStringResource("diagnostics_telemetry_subtitle_no_sample", "Waiting for simulator telemetry")
    }

    ThemedToolPanel(
        title = viewerStringResource("diagnostics_live_telemetry_title", "Live Simulator Telemetry"),
        subtitle = freshnessSubtitle,
        accentColor = cs.primary,
        modifier = modifier.testTag("diagnostics_live_telemetry_panel"),
    ) {
        if (freshness == SimStatsFreshness.STALE) {
            LinkpointStateBlock(
                kind = StateBlockKind.STALE,
                title = viewerStringResource("diagnostics_telemetry_stale_title", "Telemetry paused"),
                message = viewerStringResource(
                    "diagnostics_telemetry_stale_message",
                    "Showing last known readings from %1\$s (%2\$s). Threshold colors pause until live updates resume.",
                    regionLabel,
                    ageLabel,
                ),
                scrollable = false,
                modifier = Modifier.testTag("diagnostics_telemetry_stale_state"),
            )
        }
        val simFps = simTelemetry.simFps
        val timeDilation = simTelemetry.timeDilation
        val fpsTargetValue = LocaleFormatters.formatDecimal(45.0f, decimals = 1, locale = activeLocale)
        val dilationTargetValue = LocaleFormatters.formatDecimal(1.00f, decimals = 2, locale = activeLocale)
        val pingTargetValue = LocaleFormatters.formatInteger(250, locale = activeLocale)
        val lossTargetValue = LocaleFormatters.formatDecimal(2.0f, decimals = 1, locale = activeLocale)
        val lossPercent = liveLoss?.let { (it * 100f).coerceIn(0f, 100f) }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            TelemetryMetricTile(
                label = viewerStringResource("diagnostics_sim_fps_label", "Sim FPS"),
                value = fpsText,
                valueSuffix = "/ $fpsTargetValue",
                accent = when {
                    !isLive || simFps == null -> mutedAccent
                    simFps < 20f -> cs.error
                    fpsHealthy -> extra.ok
                    else -> extra.warn
                },
                targetCaption = viewerStringResource("diagnostics_sim_fps_target", "Target: %1\$s FPS", fpsTargetValue),
                meterValue = simFps,
                meterMin = 0f,
                meterMax = 45f,
                meterIsLive = isLive,
                meterHigherIsBetter = true,
                meterWarnThreshold = 35f,
                meterCriticalThreshold = 20f,
                meterNominalColor = extra.ok,
                meterContentDescription = viewerStringResource(
                    "diagnostics_sim_fps_meter_cd",
                    "Simulator FPS: %1\$s of %2\$s",
                    fpsText,
                    fpsTargetValue,
                ),
                meterTestTag = "diagnostics_metric_fps_meter",
                modifier = Modifier.weight(1f).testTag("diagnostics_metric_fps"),
            )
            TelemetryMetricTile(
                label = viewerStringResource("diagnostics_time_dilation_label", "Time Dilation"),
                value = dilationText,
                accent = when {
                    !isLive || timeDilation == null -> mutedAccent
                    timeDilation < 0.50f -> cs.error
                    dilationHealthy -> extra.ok
                    else -> extra.warn
                },
                targetCaption = viewerStringResource("diagnostics_time_dilation_target", "Target: %1\$s", dilationTargetValue),
                meterValue = timeDilation,
                meterMin = 0f,
                meterMax = 1f,
                meterIsLive = isLive,
                meterHigherIsBetter = true,
                meterWarnThreshold = 0.85f,
                meterCriticalThreshold = 0.50f,
                meterNominalColor = extra.ok,
                meterContentDescription = viewerStringResource(
                    "diagnostics_time_dilation_meter_cd",
                    "Time dilation: %1\$s, target %2\$s",
                    dilationText,
                    dilationTargetValue,
                ),
                meterTestTag = "diagnostics_metric_dilation_meter",
                modifier = Modifier.weight(1f).testTag("diagnostics_metric_dilation"),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            TelemetryMetricTile(
                label = viewerStringResource("diagnostics_ping_rtt_label", "Ping RTT"),
                value = pingText,
                accent = when {
                    !isLive || liveRtt == null -> mutedAccent
                    liveRtt > 400L -> cs.error
                    pingHealthy -> cs.primary
                    else -> extra.warn
                },
                targetCaption = viewerStringResource("diagnostics_ping_rtt_target", "Target: ≤ %1\$s ms", pingTargetValue),
                meterValue = liveRtt?.toFloat(),
                meterMin = 0f,
                meterMax = 500f,
                meterIsLive = isLive,
                meterHigherIsBetter = false,
                meterWarnThreshold = 250f,
                meterCriticalThreshold = 400f,
                meterNominalColor = cs.primary,
                meterContentDescription = viewerStringResource(
                    "diagnostics_ping_rtt_meter_cd",
                    "Ping RTT: %1\$s, target %2\$s ms or less",
                    pingText,
                    pingTargetValue,
                ),
                meterTestTag = "diagnostics_metric_ping_meter",
                modifier = Modifier.weight(1f).testTag("diagnostics_metric_ping"),
            )
            TelemetryMetricTile(
                label = viewerStringResource("diagnostics_packet_loss_label", "Packet Loss"),
                value = lossText,
                accent = when {
                    !isLive || liveLoss == null -> mutedAccent
                    lossHealthy -> extra.ok
                    else -> cs.error
                },
                targetCaption = viewerStringResource("diagnostics_packet_loss_target", "Target: ≤ %1\$s%%", lossTargetValue),
                meterValue = lossPercent,
                meterMin = 0f,
                meterMax = 10f,
                meterIsLive = isLive,
                meterHigherIsBetter = false,
                meterWarnThreshold = 2f,
                meterCriticalThreshold = 5f,
                meterNominalColor = extra.ok,
                meterContentDescription = viewerStringResource(
                    "diagnostics_packet_loss_meter_cd",
                    "Packet loss: %1\$s, target %2\$s%% or less",
                    lossText,
                    lossTargetValue,
                ),
                meterTestTag = "diagnostics_metric_loss_meter",
                modifier = Modifier.weight(1f).testTag("diagnostics_metric_loss"),
            )
        }
        ThemedButton(
            onClick = {
                val snapshot = simTelemetry.copy(
                    pingRttMs = liveRtt,
                    packetLossRatio = liveLoss ?: simTelemetry.packetLossRatio,
                ).formatSnapshotWithFreshness(regionName, System.currentTimeMillis())
                onCopySnapshot(snapshot)
            },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("diagnostics_copy_telemetry_btn"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Copy,
                contentDescription = null,
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("diagnostics_copy_telemetry", "Copy Telemetry Snapshot"))
        }
    }
}

@Composable
private fun TelemetryMetricTile(
    label: String,
    value: String,
    accent: androidx.compose.ui.graphics.Color,
    targetCaption: String,
    meterValue: Float?,
    meterMin: Float,
    meterMax: Float,
    meterIsLive: Boolean,
    meterHigherIsBetter: Boolean,
    meterWarnThreshold: Float?,
    meterCriticalThreshold: Float?,
    meterNominalColor: androidx.compose.ui.graphics.Color,
    meterContentDescription: String,
    meterTestTag: String,
    modifier: Modifier = Modifier,
    valueSuffix: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = look.monoFontFamily,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (valueSuffix != null) {
                    Text(
                        text = valueSuffix,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = look.monoFontFamily,
                        ),
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            SegmentedMeter(
                value = meterValue,
                min = meterMin,
                max = meterMax,
                segments = 15,
                isLive = meterIsLive,
                higherIsBetter = meterHigherIsBetter,
                warnThreshold = meterWarnThreshold,
                criticalThreshold = meterCriticalThreshold,
                nominalColor = meterNominalColor,
                contentDescription = meterContentDescription,
                modifier = Modifier.testTag(meterTestTag),
            )
            Text(
                text = targetCaption,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

fun captureManualBugReportEvent(
    host: ViewerHost,
    title: String,
    notes: String,
    bundle: ViewerHost.CapturedWorldSceneBundle,
): BugReport? = host.bugReporter.captureEvent(
    severity = BugReportSeverity.USER_FEEDBACK,
    title = title,
    message = notes.ifBlank { title },
    userNotes = notes,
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
