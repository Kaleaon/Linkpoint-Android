package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.DiagnosticPickHit
import app.linkpoint.core.diagnostics.DrawnFaceDiagnostics
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticLabel
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneObjectCategory
import app.linkpoint.core.diagnostics.SceneObjectDiagnostics
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.diagnostics.BugReportExporter
import app.linkpoint.viewer.diagnostics.BugReportSaveResult
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class DiagnosticsTab(val label: String) {
    OBJECTS("Objects"),
    LAYERS("Layers"),
    INSPECT("Inspect"),
}

private enum class ObjectSortMode(val label: String) {
    SUSPECTS("Suspects"),
    CLOSEST("Closest"),
    LARGEST("Largest"),
}

private enum class ObjectCategoryFilter(val label: String) {
    ALL("All In-Sight"),
    SUSPECTS("Suspects"),
    ATTACHMENTS("Attachments"),
    CULLED_OR_FILTERED("Filtered/Culled"),
}

private val diagExportTimeFmt: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

@Composable
fun WorldDiagnosticsPanel(
    host: ViewerHost,
    renderer: WorldRenderEngine,
    filter: RenderDebugFilter,
    snapshot: SceneDiagnosticsSnapshot?,
    activeTab: DiagnosticsTab,
    onTabChange: (DiagnosticsTab) -> Unit,
    pickHits: List<DiagnosticPickHit>,
    selectedHitIndex: Int,
    inspectedObject: SceneObjectDiagnostics?,
    diagnosticPickMode: Boolean,
    onToggleDiagnosticPickMode: () -> Unit,
    onSelectPickHit: (Int) -> Unit,
    onInspectObject: (SceneObjectDiagnostics) -> Unit,
    onRefreshSnapshot: (SceneDiagnosticsSnapshot) -> Unit,
    onUpdateFilter: ((RenderDebugFilter) -> RenderDebugFilter) -> Unit,
    onResetFilters: () -> Unit,
    onFocusTarget: (Vec3) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()

    var searchQuery by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(ObjectSortMode.SUSPECTS) }
    var categoryFilter by remember { mutableStateOf(ObjectCategoryFilter.ALL) }
    var exporting by remember { mutableStateOf(false) }
    var showBugReportComposer by remember { mutableStateOf(false) }
    var bugSummaryDraft by remember { mutableStateOf("") }
    var includeFullScene by remember { mutableStateOf(true) }
    var includeLiveSnapshot by remember { mutableStateOf(true) }
    var sendingBugReport by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var pendingSafExport by remember { mutableStateOf<BugReportSaveResult.NeedsDocumentPicker?>(null) }

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(BugReportExporter.MARKDOWN_MIME_TYPE),
    ) { uri ->
        val pending = pendingSafExport
        pendingSafExport = null
        if (uri != null && pending != null) {
            statusNotice = when (val res = BugReportExporter.writeToDocumentUri(ctx, uri, pending.content, pending.suggestedFileName)) {
                is BugReportSaveResult.Saved -> "Exported ${res.locationLabel}"
                is BugReportSaveResult.Failed -> "Export failed: ${res.reason}"
                is BugReportSaveResult.NeedsDocumentPicker -> null
            }
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText(label, BugReportSanitizer.sanitize(text)).apply {
            description.extras = PersistableBundle().apply {
                putBoolean(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        ClipDescription.EXTRA_IS_SENSITIVE
                    } else {
                        "android.content.extra.IS_SENSITIVE"
                    },
                    true,
                )
            }
        }
        cm?.setPrimaryClip(clip)
    }

    fun runSelfDiagnosticAndExport() {
        if (exporting) return
        exporting = true
        scope.launch {
            try {
                statusNotice = "Capturing full 3D scene..."
                val initial = renderer.captureSceneDiagnostics(
                    includeMeshIntegrityCheck = true,
                    includeAllRegionObjects = true,
                )
                onRefreshSnapshot(initial)
                val finalSnap = if (initial.missingNameRequests.isNotEmpty()) {
                    statusNotice = "Resolving names for ${initial.missingNameRequests.size} scene objects..."
                    host.resolveNamesForObjects(initial.missingNameRequests, maxRequests = 500, timeoutMs = 1500L)
                    renderer.captureSceneDiagnostics(
                        includeMeshIntegrityCheck = true,
                        includeAllRegionObjects = true,
                    ).also(onRefreshSnapshot)
                } else {
                    initial
                }
                val markdown = SceneDiagnosticsFormatter.toFullSceneMarkdown(finalSnap)
                val ts = runCatching { diagExportTimeFmt.format(Instant.ofEpochMilli(finalSnap.timestampMs)) }.getOrDefault("now")
                val fileName = BugReportExporter.sanitizeFileName("linkpoint-scene-diag-$ts.md", "md")
                val suspectCount = finalSnap.objects.count { obj -> obj.labels.any { it.isSuspect } }
                when (val res = BugReportExporter.saveMarkdownToDownloads(ctx, fileName, markdown)) {
                    is BugReportSaveResult.Saved -> {
                        performHaptic(HapticEffect.CONFIRM)
                        statusNotice = "Saved full 3D scene ${res.locationLabel} (${finalSnap.inSightTotalCount} scene objs, $suspectCount suspects)"
                    }

                    is BugReportSaveResult.NeedsDocumentPicker -> {
                        pendingSafExport = res
                        createDocLauncher.launch(res.suggestedFileName)
                        statusNotice = "Choose folder to save (${finalSnap.inSightTotalCount} scene objs, $suspectCount suspects)"
                    }

                    is BugReportSaveResult.Failed -> {
                        copyToClipboard("Linkpoint 3D Diagnostics", markdown)
                        performHaptic(HapticEffect.REJECT)
                        statusNotice = "Save failed (${res.reason}); copied full 3D scene Markdown to clipboard."
                    }
                }
            } finally {
                exporting = false
            }
        }
    }

    fun sendWorldSceneBugReport(target: String) {
        if (sendingBugReport) return
        sendingBugReport = true
        scope.launch {
            try {
                statusNotice = "Capturing full 3D scene & viewport snapshot..."
                val bundle = host.captureFullSceneForBugReport(
                    includeScene = includeFullScene,
                    includeSnapshot = includeLiveSnapshot,
                    resolveMissingNames = true,
                )
                val regionLabel = host.session.region.value?.name ?: "3D World"
                val cleanTitle = bugSummaryDraft.trim().ifBlank {
                    "3D Scene Report ($regionLabel: ${bundle.sceneDrawnCount}/${bundle.sceneObjectCount} objs)"
                }
                val cleanNotes = bugSummaryDraft.trim()
                val summaryDesc = buildString {
                    append("Captured from 3D Diagnostics in $regionLabel")
                    if (includeFullScene) {
                        append(" · ${bundle.sceneObjectCount} scene objects (${bundle.sceneDrawnCount} drawn)")
                    }
                    bundle.snapshot?.let { snap ->
                        append(" · Snapshot ${snap.width}x${snap.height}")
                    }
                }
                when (target) {
                    "endpoint" -> {
                        val created = host.bugReporter.captureEvent(
                            severity = BugReportSeverity.USER_FEEDBACK,
                            title = cleanTitle,
                            message = summaryDesc,
                            userNotes = cleanNotes,
                            sceneReportMarkdown = bundle.sceneReportMarkdown,
                            sceneObjectCount = bundle.sceneObjectCount,
                            sceneDrawnCount = bundle.sceneDrawnCount,
                            snapshotJpegBytes = bundle.snapshot?.jpegBytes,
                            snapshotWidthPx = bundle.snapshot?.width ?: 0,
                            snapshotHeightPx = bundle.snapshot?.height ?: 0,
                            snapshotMimeType = bundle.snapshot?.mimeType,
                            snapshotThumbnailDataUri = bundle.snapshot?.thumbnailDataUri,
                        )
                        if (created == null) {
                            performHaptic(HapticEffect.REJECT)
                            statusNotice = "Could not create bug report."
                        } else {
                            val res = host.bugReporter.uploadReportByIdNow(created.id)
                            performHaptic(if (res.uploaded) HapticEffect.CONFIRM else HapticEffect.REJECT)
                            statusNotice = res.message
                        }
                    }

                    "github" -> {
                        val payload = host.bugReporter.createAndSendManualBugReportToGitHub(
                            ctx = ctx,
                            summary = cleanTitle,
                            notes = cleanNotes.ifBlank { summaryDesc },
                            sceneReportMarkdown = bundle.sceneReportMarkdown,
                            sceneObjectCount = bundle.sceneObjectCount,
                            sceneDrawnCount = bundle.sceneDrawnCount,
                            snapshotJpegBytes = bundle.snapshot?.jpegBytes,
                            snapshotWidthPx = bundle.snapshot?.width ?: 0,
                            snapshotHeightPx = bundle.snapshot?.height ?: 0,
                            snapshotMimeType = bundle.snapshot?.mimeType,
                            snapshotThumbnailDataUri = bundle.snapshot?.thumbnailDataUri,
                        )
                        performHaptic(HapticEffect.CONFIRM)
                        statusNotice = buildString {
                            append("Opened GitHub issue")
                            if (payload.isTruncated) append(" (full 3D scene copied to clipboard)")
                            if (bundle.snapshot != null) append(" · Snapshot saved locally for Share")
                        }
                    }

                    "downloads" -> {
                        val (_, res) = host.bugReporter.createAndSaveManualReportToDownloads(
                            ctx = ctx,
                            summary = cleanTitle,
                            notes = cleanNotes.ifBlank { summaryDesc },
                            sceneReportMarkdown = bundle.sceneReportMarkdown,
                            sceneObjectCount = bundle.sceneObjectCount,
                            sceneDrawnCount = bundle.sceneDrawnCount,
                            snapshotJpegBytes = bundle.snapshot?.jpegBytes,
                            snapshotWidthPx = bundle.snapshot?.width ?: 0,
                            snapshotHeightPx = bundle.snapshot?.height ?: 0,
                            snapshotMimeType = bundle.snapshot?.mimeType,
                            snapshotThumbnailDataUri = bundle.snapshot?.thumbnailDataUri,
                        )
                        when (res) {
                            is BugReportSaveResult.Saved -> {
                                performHaptic(HapticEffect.CONFIRM)
                                statusNotice = "Saved ${res.locationLabel}"
                            }

                            is BugReportSaveResult.NeedsDocumentPicker -> {
                                pendingSafExport = res
                                createDocLauncher.launch(res.suggestedFileName)
                                statusNotice = "Choose folder to save 3D scene bug report."
                            }

                            is BugReportSaveResult.Failed -> {
                                performHaptic(HapticEffect.REJECT)
                                statusNotice = "Downloads export failed: ${res.reason}"
                            }
                        }
                    }
                }
                bugSummaryDraft = ""
            } finally {
                sendingBugReport = false
            }
        }
    }

    val subtitle = if (snapshot != null) {
        val suspects = snapshot.objects.count { obj -> obj.labels.any { it.isSuspect } }
        "Drawn ${snapshot.drawnCount} · In-Sight ${snapshot.inSightTotalCount} · $suspects suspects"
    } else {
        "Developer 3D Render Diagnostics"
    }

    val filteredObjects = remember(snapshot, searchQuery, sortMode, categoryFilter) {
        val raw = snapshot?.objects.orEmpty()
        val q = searchQuery.trim().lowercase(Locale.US)
        val filtered = raw.filter { obj ->
            val catOk = when (categoryFilter) {
                ObjectCategoryFilter.ALL -> true

                ObjectCategoryFilter.SUSPECTS -> obj.labels.any { it.isSuspect }

                ObjectCategoryFilter.ATTACHMENTS ->
                    obj.category == SceneObjectCategory.SELF_ATTACHMENT ||
                        obj.category == SceneObjectCategory.OTHER_ATTACHMENT

                ObjectCategoryFilter.CULLED_OR_FILTERED -> obj.renderState != "DRAWN"
            }
            if (!catOk) return@filter false
            if (q.isEmpty()) return@filter true
            obj.displayName.lowercase(Locale.US).contains(q) ||
                obj.localId.toString().contains(q) ||
                (obj.fullId?.lowercase(Locale.US)?.contains(q) == true) ||
                obj.labels.any { it.tag.lowercase(Locale.US).contains(q) || it.title.lowercase(Locale.US).contains(q) } ||
                obj.faces.any { it.shaderPath.lowercase(Locale.US).contains(q) }
        }
        when (sortMode) {
            ObjectSortMode.SUSPECTS -> filtered.sortedWith(compareByDescending<SceneObjectDiagnostics> { it.suspectScore }.thenByDescending { it.screenFillPercent })
            ObjectSortMode.CLOSEST -> filtered.sortedBy { it.distanceMeters }
            ObjectSortMode.LARGEST -> filtered.sortedByDescending { maxOf(it.scale.x, it.scale.y, it.scale.z, it.boundingRadius) }
        }
    }

    ThemedToolPanel(
        title = "3D Diagnostics",
        subtitle = subtitle,
        accentColor = cs.tertiary,
        onClose = onClose,
        modifier = modifier.testTag("world_diagnostics_panel"),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .testTag(if (activeTab == DiagnosticsTab.OBJECTS) "diag_objects_list" else "diag_scroll_container"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "diag_actions") {
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = 6.dp,
                    verticalSpacing = 6.dp,
                ) {
                    ThemedHudChip(
                        label = if (diagnosticPickMode) "Cancel Tap" else "Tap to Inspect",
                        icon = Icons.Filled.TouchApp,
                        checked = diagnosticPickMode,
                        accent = cs.primary,
                        onClick = onToggleDiagnosticPickMode,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_tap_inspect_button"),
                    )
                    ThemedHudChip(
                        label = if (exporting) "Diagnosing..." else "Self-Diag & Export",
                        icon = Icons.Filled.BugReport,
                        enabled = !exporting,
                        accent = cs.tertiary,
                        onClick = { if (!exporting) runSelfDiagnosticAndExport() },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_self_diag_export_button"),
                    )
                    ThemedHudChip(
                        label = if (showBugReportComposer) "Hide Bug Form" else "Send Bug Report",
                        icon = Icons.Filled.CloudUpload,
                        checked = showBugReportComposer,
                        accent = cs.primary,
                        onClick = { showBugReportComposer = !showBugReportComposer },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("diag_send_scene_bug_report_button"),
                    )
                    ThemedHudChip(
                        label = "Refresh",
                        icon = Icons.Filled.Refresh,
                        onClick = { onRefreshSnapshot(renderer.captureSceneDiagnostics(includeMeshIntegrityCheck = true)) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_refresh_button"),
                    )
                    if (filter.hasActiveOverrides) {
                        ThemedHudChip(
                            label = "Restore All",
                            icon = Icons.Filled.RestartAlt,
                            active = true,
                            accent = cs.error,
                            onClick = {
                                onResetFilters()
                                statusNotice = "Restored all hidden layers and objects."
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_restore_all_button"),
                        )
                    }
                }
            }

            if (showBugReportComposer) {
                item(key = "diag_bug_composer") {
                    Surface(
                        color = cs.surfaceContainerLow,
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().testTag("diag_bug_composer_card"),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.world_world_diagnostics_send_3d_scene_snapshot_bug),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                            )
                            ThemedTextField(
                                value = bugSummaryDraft,
                                onValueChange = { bugSummaryDraft = it.take(300) },
                                label = { Text(stringResource(R.string.world_world_diagnostics_issue_summary_notes_optional)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .worldTextInputFocus(host.worldInput)
                                    .testTag("diag_bug_summary_input"),
                            )
                            ThemedFlowActionRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalSpacing = 6.dp,
                                verticalSpacing = 6.dp,
                            ) {
                                ThemedChip(
                                    selected = includeFullScene,
                                    onClick = { includeFullScene = !includeFullScene },
                                    label = { Text(stringResource(R.string.world_world_diagnostics_full_3d_scene)) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_bug_include_scene_chip"),
                                )
                                ThemedChip(
                                    selected = includeLiveSnapshot,
                                    onClick = { includeLiveSnapshot = !includeLiveSnapshot },
                                    label = { Text(stringResource(R.string.world_world_diagnostics_live_snapshot)) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_bug_include_snapshot_chip"),
                                )
                            }
                            ThemedFlowActionRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalSpacing = 6.dp,
                                verticalSpacing = 6.dp,
                            ) {
                                ThemedButton(
                                    enabled = !sendingBugReport && (includeFullScene || includeLiveSnapshot || bugSummaryDraft.isNotBlank()),
                                    onClick = { sendWorldSceneBugReport("endpoint") },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics { contentDescription = "Send full 3D scene and snapshot bug report to endpoint" }
                                        .testTag("diag_bug_send_endpoint_button"),
                                ) {
                                    Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (sendingBugReport) "Sending..." else "Send Report")
                                }
                                ThemedButton(
                                    enabled = !sendingBugReport && (includeFullScene || includeLiveSnapshot || bugSummaryDraft.isNotBlank()),
                                    onClick = { sendWorldSceneBugReport("github") },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics { contentDescription = "Open GitHub bug issue with full 3D scene" }
                                        .testTag("diag_bug_send_github_button"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Icon(Icons.Filled.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.world_world_diagnostics_github))
                                }
                                ThemedButton(
                                    enabled = !sendingBugReport && (includeFullScene || includeLiveSnapshot || bugSummaryDraft.isNotBlank()),
                                    onClick = { sendWorldSceneBugReport("downloads") },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .semantics { contentDescription = "Save 3D scene report and snapshot to Downloads" }
                                        .testTag("diag_bug_save_downloads_button"),
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.world_world_diagnostics_save_md_jpg))
                                }
                            }
                        }
                    }
                }
            }

            val notice = statusNotice
            if (!notice.isNullOrBlank()) {
                item(key = "diag_status") {
                    Surface(
                        color = cs.secondaryContainer,
                        contentColor = cs.onSecondaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth().linkpointPoliteStatus(notice).testTag("diag_status_banner"),
                    ) {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            item(key = "diag_tabs") {
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalSpacing = 6.dp,
                    verticalSpacing = 6.dp,
                ) {
                    for (tab in DiagnosticsTab.entries) {
                        ThemedHudChip(
                            label = tab.label,
                            selected = activeTab == tab,
                            role = Role.Tab,
                            onClick = { onTabChange(tab) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_tab_${tab.name.lowercase()}"),
                        )
                    }
                }
            }

            when (activeTab) {
                DiagnosticsTab.OBJECTS -> {
                    item(key = "diag_objects_controls") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                label = { Text(stringResource(R.string.world_world_diagnostics_search_objects_shaders_labels)) },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (searchQuery.isNotEmpty()) {
                                        IconButton(
                                            onClick = { searchQuery = "" },
                                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                        ) {
                                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                                        }
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .worldTextInputFocus(host.worldInput)
                                    .testTag("diag_objects_search"),
                            )
                            ThemedFlowActionRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalSpacing = 6.dp,
                                verticalSpacing = 6.dp,
                            ) {
                                for (mode in ObjectSortMode.entries) {
                                    ThemedChip(
                                        selected = sortMode == mode,
                                        onClick = { sortMode = mode },
                                        label = { Text(stringResource(R.string.world_world_diagnostics_sort, mode.label)) },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_sort_${mode.name.lowercase()}"),
                                    )
                                }
                            }
                            ThemedFlowActionRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalSpacing = 6.dp,
                                verticalSpacing = 6.dp,
                            ) {
                                for (cf in ObjectCategoryFilter.entries) {
                                    ThemedChip(
                                        selected = categoryFilter == cf,
                                        onClick = { categoryFilter = cf },
                                        label = { Text(cf.label) },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_filter_${cf.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                    }

                    if (filteredObjects.isEmpty()) {
                        item(key = "diag_objects_empty") {
                            Text(
                                text = if (snapshot == null) "Tap Refresh or Self-Diag & Export to scan the scene." else "No objects match this filter.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    } else {
                        items(filteredObjects.take(120), key = { it.localId }) { obj ->
                            DiagnosticObjectCard(
                                obj = obj,
                                filter = filter,
                                onUpdateFilter = onUpdateFilter,
                                onInspectObject = onInspectObject,
                            )
                        }
                    }
                }

                DiagnosticsTab.LAYERS -> {
                    item(key = "diag_layers") {
                        LayersTabContent(
                            host = host,
                            snapshot = snapshot,
                            filter = filter,
                            onUpdateFilter = onUpdateFilter,
                        )
                    }
                }

                DiagnosticsTab.INSPECT -> {
                    item(key = "diag_inspect") {
                        InspectTabContent(
                            snapshot = snapshot,
                            filter = filter,
                            pickHits = pickHits,
                            selectedHitIndex = selectedHitIndex,
                            inspectedObject = inspectedObject,
                            onSelectPickHit = onSelectPickHit,
                            onUpdateFilter = onUpdateFilter,
                            onFocusTarget = onFocusTarget,
                            onCopyMarkdown = { target ->
                                val singleSnap = (snapshot ?: renderer.captureSceneDiagnostics(includeMeshIntegrityCheck = true))
                                    .copy(objects = listOf(target))
                                copyToClipboard("Linkpoint Object Diagnostic", SceneDiagnosticsFormatter.toMarkdown(singleSnap, maxDetailedObjects = 1))
                                statusNotice = "Copied diagnostic details for ${target.displayName}"
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnosticObjectCard(
    obj: SceneObjectDiagnostics,
    filter: RenderDebugFilter,
    onUpdateFilter: ((RenderDebugFilter) -> RenderDebugFilter) -> Unit,
    onInspectObject: (SceneObjectDiagnostics) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isHidden = obj.localId in filter.hiddenLocalIds
    val isIsolated = filter.isolatedLocalId == obj.localId
    val hasSuspect = obj.labels.any { it.isSuspect }
    Surface(
        color = cs.surfaceContainerLow,
        border = BorderStroke(1.dp, if (hasSuspect) cs.error.copy(alpha = 0.6f) else cs.outlineVariant),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().testTag("diag_object_row_${obj.localId}"),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = obj.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "#${obj.localId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            Text(
                text = buildString {
                    append(obj.category.label)
                    obj.attachmentPointName?.let { append(" [$it]") }
                    append(" · ${obj.renderState}")
                    append(" · ${String.format(Locale.US, "%.2fm", obj.distanceMeters)}")
                    append(" · Fill ${String.format(Locale.US, "%.0f%%", obj.screenFillPercent)}")
                    append(" · Scale (${String.format(Locale.US, "%.1f, %.1f, %.1f", obj.scale.x, obj.scale.y, obj.scale.z)})")
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            val visibleLabels = obj.labels.take(4)
            if (visibleLabels.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (lbl in visibleLabels) {
                        DiagnosticLabelPill(lbl)
                    }
                }
            }
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                ThemedEntityActionButton(
                    actionLabel = if (isHidden) "Show" else "Hide",
                    entityName = obj.displayName,
                    onClick = {
                        onUpdateFilter { cur ->
                            val nextHidden = if (isHidden) cur.hiddenLocalIds - obj.localId else cur.hiddenLocalIds + obj.localId
                            cur.copy(hiddenLocalIds = nextHidden)
                        }
                    },
                    style = EntityActionButtonStyle.OUTLINED,
                    icon = if (isHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                    modifier = Modifier.testTag("diag_toggle_hide_${obj.localId}"),
                )
                ThemedEntityActionButton(
                    actionLabel = if (isIsolated) "Unisolate" else "Isolate",
                    entityName = obj.displayName,
                    onClick = {
                        onUpdateFilter { cur ->
                            cur.copy(isolatedLocalId = if (isIsolated) null else obj.localId)
                        }
                    },
                    style = EntityActionButtonStyle.OUTLINED,
                    modifier = Modifier.testTag("diag_toggle_isolate_${obj.localId}"),
                )
                ThemedEntityActionButton(
                    actionLabel = stringResource(R.string.world_world_diagnostics_inspect),
                    entityName = obj.displayName,
                    onClick = { onInspectObject(obj) },
                    style = EntityActionButtonStyle.TEXT,
                    modifier = Modifier.testTag("diag_open_inspect_${obj.localId}"),
                )
            }
        }
    }
}

@Composable
private fun LayersTabContent(
    host: ViewerHost,
    snapshot: SceneDiagnosticsSnapshot?,
    filter: RenderDebugFilter,
    onUpdateFilter: ((RenderDebugFilter) -> RenderDebugFilter) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val telemetry = snapshot?.pipelineTelemetry
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diag_layers_list"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (telemetry != null) {
            Surface(
                color = cs.surfaceContainerLow,
                border = BorderStroke(1.dp, cs.outlineVariant),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .testTag("diag_pipeline_telemetry_card"),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.world_world_diagnostics_pipeline, telemetry.backendLabel),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = buildString {
                            append("Post-process: ")
                            append(if (telemetry.postProcessingEnabled) "ON (${telemetry.toneMapping})" else "OFF")
                            append(" · Bloom: ")
                            if (telemetry.bloomEnabled) {
                                append(String.format(Locale.US, "%.2f (L%d, clamp %.1f)", telemetry.bloomStrength, telemetry.bloomLevels, telemetry.bloomHighlightClamp))
                            } else {
                                append("OFF")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = buildString {
                            append("View Fog: ")
                            append(if (telemetry.viewFogEnabled) "ON" else "OFF")
                            append(" · DynRes: ")
                            append(if (telemetry.dynamicResolutionEnabled) "ON (${telemetry.maxRenderScalePercent}%)" else "OFF")
                            append(" · Aurora: ")
                            append(if (telemetry.auroraSkyActive) "ON" else "OFF")
                            append(" · Rays: ")
                            append(if (telemetry.godRaysActive) String.format(Locale.US, "%.2f", telemetry.godRaysStrength) else "OFF")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }

        ThemedSectionTitle("Self & Avatars")
        ThemedSwitchRow(
            title = "Hide Self in Mouselook",
            summary = "Automatically hides your own body & worn attachments in first-person Mouselook",
            checked = filter.hideSelfInMouselook,
            onCheckedChange = { next ->
                host.setHideSelfInMouselook(next)
                onUpdateFilter { it.copy(hideSelfInMouselook = next) }
            },
            modifier = Modifier.testTag("diag_layer_hide_self_mouselook"),
        )
        ThemedSwitchRow(
            title = "Show Self Avatar",
            checked = filter.showSelfAvatar,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showSelfAvatar = next) } },
            modifier = Modifier.testTag("diag_layer_self_avatar"),
        )
        ThemedSwitchRow(
            title = "Show Self Attachments",
            checked = filter.showSelfAttachments,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showSelfAttachments = next) } },
            modifier = Modifier.testTag("diag_layer_self_attachments"),
        )
        ThemedSwitchRow(
            title = "Show Other Avatars",
            checked = filter.showOtherAvatars,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showOtherAvatars = next) } },
            modifier = Modifier.testTag("diag_layer_other_avatars"),
        )
        ThemedSwitchRow(
            title = "Show Other Attachments",
            checked = filter.showOtherAttachments,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showOtherAttachments = next) } },
            modifier = Modifier.testTag("diag_layer_other_attachments"),
        )

        ThemedSectionTitle("World Geometry & Effects", modifier = Modifier.padding(top = 6.dp))
        ThemedSwitchRow(
            title = "Show LLMesh Objects",
            checked = filter.showMeshes,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showMeshes = next) } },
            modifier = Modifier.testTag("diag_layer_meshes"),
        )
        ThemedSwitchRow(
            title = "Show Sculpt Prims",
            checked = filter.showSculpts,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showSculpts = next) } },
            modifier = Modifier.testTag("diag_layer_sculpts"),
        )
        ThemedSwitchRow(
            title = "Show Procedural Prims",
            checked = filter.showPrims,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showPrims = next) } },
            modifier = Modifier.testTag("diag_layer_prims"),
        )
        ThemedSwitchRow(
            title = "Show Particle Emitters",
            checked = filter.showParticles,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showParticles = next) } },
            modifier = Modifier.testTag("diag_layer_particles"),
        )
        ThemedSwitchRow(
            title = "Show Terrain",
            checked = filter.showTerrain,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showTerrain = next) } },
            modifier = Modifier.testTag("diag_layer_terrain"),
        )
        ThemedSwitchRow(
            title = "Show Water & Water Prims",
            checked = filter.showWater,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showWater = next) } },
            modifier = Modifier.testTag("diag_layer_water"),
        )
        ThemedSwitchRow(
            title = "Show Sky Dome",
            checked = filter.showSky,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showSky = next) } },
            modifier = Modifier.testTag("diag_layer_sky"),
        )

        ThemedSectionTitle("Filament Post-Processing & Passes", modifier = Modifier.padding(top = 6.dp))
        ThemedSwitchRow(
            title = "Show Clouds & Stars",
            summary = "Isolates procedural sky clouds and starfield dome overlays",
            checked = filter.showCloudsAndStars,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showCloudsAndStars = next) } },
            modifier = Modifier.testTag("diag_layer_clouds_stars"),
        )
        ThemedSwitchRow(
            title = "Show Sky Aurora Curtains",
            summary = "Toggles additive twilight and night sky aurora overlay",
            checked = filter.showSkyAurora,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showSkyAurora = next) } },
            modifier = Modifier.testTag("diag_layer_sky_aurora"),
        )
        ThemedSwitchRow(
            title = "Show Crepuscular God Rays",
            summary = "Toggles radial sun and moon light shafts pass",
            checked = filter.showGodRays,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showGodRays = next) } },
            modifier = Modifier.testTag("diag_layer_god_rays"),
        )
        ThemedSwitchRow(
            title = "Filament Bloom & Post-Process",
            summary = "Toggles HDR bloom and Filament post-processing stage",
            checked = filter.showFilamentBloom,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showFilamentBloom = next) } },
            modifier = Modifier.testTag("diag_layer_filament_bloom"),
        )
        ThemedSwitchRow(
            title = "Filament View Fog (Experimental)",
            summary = "Off by default on Z-up worlds; enables flat distance-only Filament fog",
            checked = filter.showFilamentViewFog,
            onCheckedChange = { next -> onUpdateFilter { it.copy(showFilamentViewFog = next) } },
            modifier = Modifier.testTag("diag_layer_filament_view_fog"),
        )
        ThemedSwitchRow(
            title = "Dynamic Resolution Scaling",
            summary = "Allows adaptive viewport scaling under GPU load",
            checked = filter.enableDynamicResolution,
            onCheckedChange = { next -> onUpdateFilter { it.copy(enableDynamicResolution = next) } },
            modifier = Modifier.testTag("diag_layer_dynamic_resolution"),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InspectTabContent(
    snapshot: SceneDiagnosticsSnapshot?,
    filter: RenderDebugFilter,
    pickHits: List<DiagnosticPickHit>,
    selectedHitIndex: Int,
    inspectedObject: SceneObjectDiagnostics?,
    onSelectPickHit: (Int) -> Unit,
    onUpdateFilter: ((RenderDebugFilter) -> RenderDebugFilter) -> Unit,
    onFocusTarget: (Vec3) -> Unit,
    onCopyMarkdown: (SceneObjectDiagnostics) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val target = inspectedObject
        ?: pickHits.getOrNull(selectedHitIndex)?.obj
        ?: snapshot?.objects?.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diag_inspect_content"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (pickHits.isNotEmpty()) {
            ThemedSectionTitle("Multi-Hit Raycast (${pickHits.size})")
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                pickHits.forEachIndexed { idx, hit ->
                    ThemedChip(
                        selected = idx == selectedHitIndex,
                        onClick = { onSelectPickHit(idx) },
                        label = { Text("#${idx + 1} · ${String.format(Locale.US, "%.2fm", hit.hitDistanceMeters)} (${hit.hitSource})") },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("diag_hit_chip_$idx"),
                    )
                }
            }
        }

        if (target == null) {
            Text(
                text = stringResource(R.string.world_world_diagnostics_tap_an_object_on_screen),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            return@Column
        }

        val isHidden = target.localId in filter.hiddenLocalIds
        val isIsolated = filter.isolatedLocalId == target.localId

        Text(
            text = target.displayName,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.world_world_diagnostics_localid_fullid, target.localId, target.fullId ?: "—", target.category.label, target.renderState),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )

        if (target.labels.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (lbl in target.labels) {
                    DiagnosticLabelPill(lbl)
                }
            }
        }

        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            ThemedEntityActionButton(
                actionLabel = if (isHidden) "Show" else "Hide",
                entityName = target.displayName,
                onClick = {
                    onUpdateFilter { cur ->
                        val next = if (isHidden) cur.hiddenLocalIds - target.localId else cur.hiddenLocalIds + target.localId
                        cur.copy(hiddenLocalIds = next)
                    }
                },
                style = EntityActionButtonStyle.FILLED,
                icon = if (isHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                modifier = Modifier.testTag("diag_inspect_hide_button"),
            )
            ThemedEntityActionButton(
                actionLabel = if (isIsolated) "Unisolate" else "Isolate",
                entityName = target.displayName,
                onClick = {
                    onUpdateFilter { cur -> cur.copy(isolatedLocalId = if (isIsolated) null else target.localId) }
                },
                style = EntityActionButtonStyle.OUTLINED,
                modifier = Modifier.testTag("diag_inspect_isolate_button"),
            )
            ThemedEntityActionButton(
                actionLabel = stringResource(R.string.world_world_diagnostics_focus),
                entityName = target.displayName,
                onClick = { onFocusTarget(target.worldPos) },
                style = EntityActionButtonStyle.OUTLINED,
                icon = Icons.Filled.CenterFocusStrong,
                modifier = Modifier.testTag("diag_inspect_focus_button"),
            )
            ThemedEntityActionButton(
                actionLabel = stringResource(R.string.world_world_diagnostics_copy),
                entityName = target.displayName,
                onClick = { onCopyMarkdown(target) },
                style = EntityActionButtonStyle.OUTLINED,
                icon = Icons.Filled.ContentCopy,
                modifier = Modifier.testTag("diag_inspect_copy_button"),
            )
        }

        Surface(
            color = cs.surfaceContainerLow,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    stringResource(R.string.world_world_diagnostics_distance_fill_camera_inside, String.format(Locale.US, "%.2fm", target.distanceMeters), String.format(Locale.US, "%.1f%%", target.screenFillPercent), target.cameraInsideBounds),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(R.string.world_world_diagnostics_pos_scale_radius, String.format(Locale.US, "%.2f, %.2f, %.2f", target.worldPos.x, target.worldPos.y, target.worldPos.z), String.format(Locale.US, "%.2f, %.2f, %.2f", target.scale.x, target.scale.y, target.scale.z), String.format(Locale.US, "%.2fm", target.boundingRadius)),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(R.string.world_world_diagnostics_geometry_lod_skinning_asset, target.geometryKind, target.lod ?: "—", target.skinningMode, target.assetId ?: "—"),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (target.attachmentPointName != null || target.ownerName != null) {
                    Text(
                        stringResource(R.string.world_world_diagnostics_attachment_owner, target.attachmentPointName ?: "—", target.ownerName ?: "—", target.ownerAvatarId ?: "—"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                target.meshAnomalySummary?.let { anomaly ->
                    Text(
                        stringResource(R.string.world_world_diagnostics_mesh_warning, anomaly),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.error,
                    )
                }
                target.hoverText?.takeIf { it.isNotBlank() }?.let { hover ->
                    Text(
                        stringResource(R.string.world_world_diagnostics_hover_text, hover.replace('\n', ' ').take(120)),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }

        if (target.faces.isNotEmpty()) {
            ThemedSectionTitle("Faces & Shaders (${target.faces.size})")
            for (face in target.faces.take(24)) {
                FaceDiagnosticCard(face)
            }
        }
    }
}

@Composable
private fun DiagnosticLabelPill(label: SceneDiagnosticLabel) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = if (label.isSuspect) cs.errorContainer else cs.surfaceContainerHighest,
        contentColor = if (label.isSuspect) cs.onErrorContainer else cs.onSurfaceVariant,
        shape = MaterialTheme.shapes.extraSmall,
        border = if (label.isSuspect) BorderStroke(1.dp, cs.error.copy(alpha = 0.7f)) else null,
        modifier = Modifier.semantics(
            mergeDescendants = true,
            properties = AccessibleControlsDefaults.buildStatusSemantics(
                label = label.tag,
                state = if (label.isSuspect) "Suspect" else "Normal",
            ),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (label.isSuspect) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                )
            }
            Text(
                text = label.tag,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun FaceDiagnosticCard(face: DrawnFaceDiagnostics) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainerLow,
        border = BorderStroke(0.75.dp, cs.outlineVariant),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Face ${face.faceIndex} · ${face.shaderPath}" + (if (face.hidden) " (hidden)" else ""),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
            Text(
                text = stringResource(R.string.world_world_diagnostics_rgba_fb_glow_bom, String.format(Locale.US, "%.2f, %.2f, %.2f, %.2f", face.colorR, face.colorG, face.colorB, face.alpha), face.fullbright, String.format(Locale.US, "%.2f", face.glow), face.isBom),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.world_world_diagnostics_tex_pbr_alpha, face.textureId ?: "none", face.textureState, face.pbrAlphaMode ?: "none"),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}
