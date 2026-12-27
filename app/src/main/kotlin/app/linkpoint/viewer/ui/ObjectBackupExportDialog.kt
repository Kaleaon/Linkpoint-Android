package app.linkpoint.viewer.ui

import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.InWorldColladaExportCoordinator
import app.linkpoint.core.scene.InWorldColladaExportOutcome
import app.linkpoint.core.scene.InWorldColladaExportPhase
import app.linkpoint.core.scene.InWorldColladaExportProgress
import app.linkpoint.core.scene.InWorldColladaExportRequest
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.OxpCodecException
import app.linkpoint.core.scene.OxpExportAuditReport
import app.linkpoint.core.scene.OxpExportCoordinator
import app.linkpoint.core.scene.OxpExportOutcome
import app.linkpoint.core.scene.OxpExportPhase
import app.linkpoint.core.scene.OxpExportProgress
import app.linkpoint.core.scene.OxpExportSession
import app.linkpoint.core.scene.ViewerSessionOxpExportAdapter
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Mobile modal dialog for auditing linkset export permissions and exporting either a
 * Firestorm-compatible `.oxp` v2 backup archive or a COLLADA 1.4.1 (`.dae` / 4-LOD `.zip`)
 * bundle via Android Storage Access Framework.
 */
@Composable
fun ObjectBackupExportDialog(
    session: ViewerSession,
    targetLocalId: Long,
    fallbackName: String,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    deviceTierDefaults: DeviceTierDefaults? = null,
) {
    val adapter = remember(session) { ViewerSessionOxpExportAdapter(session) }
    ObjectBackupExportDialog(
        exportSession = adapter,
        targetLocalId = targetLocalId,
        fallbackName = fallbackName,
        onDismiss = onDismiss,
        onStatus = onStatus,
        deviceTierDefaults = deviceTierDefaults,
    )
}

@Composable
internal fun ObjectBackupExportDialog(
    exportSession: OxpExportSession,
    targetLocalId: Long,
    fallbackName: String,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    deviceTierDefaults: DeviceTierDefaults? = null,
    exportSinkOverride: ((suggestedName: String) -> OutputStream?)? = null,
    initialTab: ObjectExportFormatTab = ObjectExportFormatTab.BACKUP_OXP,
) {
    val context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens
    val resolvedTierDefaults = deviceTierDefaults ?: remember(context) {
        LocalGridRuntime.resolveDeviceTierDefaults(context)
    }
    val assetBatchConcurrency = resolvedTierDefaults.assetBatchConcurrency
    val metadataBatchConcurrency = resolvedTierDefaults.metadataBatchConcurrency
    val coordinator = remember(exportSession, assetBatchConcurrency, metadataBatchConcurrency) {
        OxpExportCoordinator(
            session = exportSession,
            assetBatchConcurrency = assetBatchConcurrency,
            metadataBatchConcurrency = metadataBatchConcurrency,
        )
    }
    val colladaCoordinator = remember(exportSession, assetBatchConcurrency, context.cacheDir) {
        InWorldColladaExportCoordinator(
            session = exportSession,
            assetBatchConcurrency = assetBatchConcurrency,
            tempDirRoot = context.cacheDir,
        )
    }

    var selectedTab by remember { mutableStateOf(initialTab) }
    var includeContents by remember { mutableStateOf(true) }
    var colladaRequest by remember { mutableStateOf(InWorldColladaExportRequest()) }
    var isAuditing by remember { mutableStateOf(true) }
    var auditReport by remember { mutableStateOf<OxpExportAuditReport?>(null) }
    var auditError by remember { mutableStateOf<String?>(null) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<OxpExportProgress?>(null) }
    var colladaProgress by remember { mutableStateOf<InWorldColladaExportProgress?>(null) }
    var outcome by remember { mutableStateOf<OxpExportOutcome?>(null) }
    var colladaOutcome by remember { mutableStateOf<InWorldColladaExportOutcome?>(null) }
    var writeError by remember { mutableStateOf<String?>(null) }

    val activeOutcomePresent = when (selectedTab) {
        ObjectExportFormatTab.BACKUP_OXP -> outcome != null
        ObjectExportFormatTab.COLLADA_DAE -> colladaOutcome != null
    }

    LaunchedEffect(targetLocalId, includeContents) {
        isAuditing = true
        auditError = null
        try {
            auditReport = coordinator.auditLinkset(
                targetLocalId = targetLocalId,
                includeContents = includeContents,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            auditReport = null
            auditError = e.toUserFacingError(context = context, logTag = "ObjectBackupExportDialog")
        } finally {
            isAuditing = false
        }
    }

    val runExportToStream: (suspend (suspend (OutputStream) -> OxpExportOutcome) -> OxpExportOutcome?, (suspend () -> Unit)?) -> Unit =
        { withOutputStream, cleanupPartial ->
            val currentAudit = auditReport
            if (!isExporting && currentAudit != null) {
                isExporting = true
                outcome = null
                writeError = null
                val currentName = currentAudit.rootName.ifBlank { fallbackName }
                progress = OxpExportProgress(
                    phase = OxpExportPhase.AUDITING_PROPERTIES,
                    currentStep = 0,
                    totalSteps = 1,
                    activeLabel = currentName,
                )
                activeJob = scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            var completed = false
                            var openedStream = false
                            try {
                                withOutputStream { rawStream ->
                                    openedStream = true
                                    BufferedOutputStream(rawStream, 16 * 1024).use { buffered ->
                                        val exportOutcome = coordinator.exportLinkset(
                                            audit = currentAudit,
                                            includeContents = includeContents,
                                            output = buffered,
                                            maxTotalExportBytes = resolvedTierDefaults.oxpExportMaxBytes,
                                            maxEntryBytes = resolvedTierDefaults.oxpReadLimits.maxEntryBytes,
                                            onProgress = { snapshot -> progress = snapshot },
                                        )
                                        if (exportOutcome is OxpExportOutcome.Completed) {
                                            buffered.flush()
                                            completed = true
                                        }
                                        exportOutcome
                                    }
                                }
                            } finally {
                                if (openedStream && !completed && cleanupPartial != null) {
                                    withContext(NonCancellable + Dispatchers.IO) {
                                        cleanupPartial()
                                    }
                                }
                            }
                        }
                        if (result == null) {
                            writeError = resources.getString(R.string.world_oxp_backup_open_output_error)
                        } else if (result is OxpExportOutcome.Completed) {
                            outcome = result
                            val summary = resources.getString(
                                R.string.world_oxp_backup_completed_summary,
                                result.writeResult.primCount,
                                result.writeResult.assetCount,
                                result.writeResult.contentItemCount,
                            )
                            onStatus(summary, false)
                        } else if (result is OxpExportOutcome.Failed && result.cause is IOException) {
                            writeError = result.cause.toUserFacingError(
                                context = context,
                                logTag = "ObjectBackupExportDialog",
                            )
                        } else {
                            outcome = result
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        writeError = e.toUserFacingError(context = context, logTag = "ObjectBackupExportDialog")
                    } finally {
                        progress = null
                        activeJob = null
                        isExporting = false
                    }
                }
            }
        }

    val runColladaExportToStream: (
        suspend (suspend (OutputStream) -> InWorldColladaExportOutcome) -> InWorldColladaExportOutcome?,
        (suspend () -> Unit)?,
    ) -> Unit = { withOutputStream, cleanupPartial ->
        val currentAudit = auditReport
        val currentRequest = colladaRequest
        if (!isExporting && currentAudit != null) {
            isExporting = true
            colladaOutcome = null
            writeError = null
            val currentName = currentAudit.rootName.ifBlank { fallbackName }
            colladaProgress = InWorldColladaExportProgress(
                phase = if (currentRequest.includePermittedTextures) {
                    InWorldColladaExportPhase.DOWNLOADING_TEXTURES
                } else {
                    InWorldColladaExportPhase.WRITING_COLLADA
                },
                currentStep = 0,
                totalSteps = 1,
                activeLabel = currentName,
            )
            activeJob = scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        var completed = false
                        var openedStream = false
                        try {
                            withOutputStream { rawStream ->
                                openedStream = true
                                BufferedOutputStream(rawStream, 16 * 1024).use { buffered ->
                                    val exportOutcome = colladaCoordinator.exportLinkset(
                                        audit = currentAudit,
                                        request = currentRequest,
                                        output = buffered,
                                        maxTotalExportBytes = resolvedTierDefaults.oxpExportMaxBytes,
                                        maxEntryBytes = resolvedTierDefaults.oxpReadLimits.maxEntryBytes,
                                        onProgress = { snapshot -> colladaProgress = snapshot },
                                    )
                                    if (exportOutcome is InWorldColladaExportOutcome.Completed) {
                                        buffered.flush()
                                        completed = true
                                    }
                                    exportOutcome
                                }
                            }
                        } finally {
                            if (openedStream && !completed && cleanupPartial != null) {
                                withContext(NonCancellable + Dispatchers.IO) {
                                    cleanupPartial()
                                }
                            }
                        }
                    }
                    if (result == null) {
                        writeError = resources.getString(R.string.world_oxp_backup_open_output_error)
                    } else if (result is InWorldColladaExportOutcome.Completed) {
                        colladaOutcome = result
                        val summary = if (result.summary.isZipArchive) {
                            resources.getString(
                                R.string.world_collada_export_completed_zip_summary,
                                resources.getQuantityString(
                                    R.plurals.world_collada_export_prim_count,
                                    result.summary.primCount,
                                    result.summary.primCount,
                                ),
                                resources.getQuantityString(
                                    R.plurals.world_collada_export_texture_count,
                                    result.summary.textureCount,
                                    result.summary.textureCount,
                                ),
                                resources.getQuantityString(
                                    R.plurals.world_collada_export_file_count,
                                    result.summary.fileCount,
                                    result.summary.fileCount,
                                ),
                            )
                        } else {
                            resources.getString(
                                R.string.world_collada_export_completed_dae_summary,
                                resources.getQuantityString(
                                    R.plurals.world_collada_export_prim_count,
                                    result.summary.primCount,
                                    result.summary.primCount,
                                ),
                                resources.getQuantityString(
                                    R.plurals.world_collada_export_triangle_count,
                                    result.summary.triangleCount,
                                    result.summary.triangleCount,
                                ),
                            )
                        }
                        onStatus(summary, false)
                    } else if (result is InWorldColladaExportOutcome.Failed && result.cause is IOException) {
                        writeError = result.cause.toUserFacingError(
                            context = context,
                            logTag = "ObjectBackupExportDialog",
                        )
                    } else {
                        colladaOutcome = result
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    writeError = e.toUserFacingError(context = context, logTag = "ObjectBackupExportDialog")
                } finally {
                    colladaProgress = null
                    activeJob = null
                    isExporting = false
                }
            }
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runExportToStream(
            { writeTo ->
                context.contentResolver.openOutputStream(uri, SafDocumentWriter.WRITE_TRUNCATE_MODE)?.use { raw ->
                    writeTo(raw)
                }
            },
            {
                val _ = runCatching {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                }
            },
        )
    }

    val createColladaDaeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(InWorldColladaExportCoordinator.MIME_TYPE_DAE),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runColladaExportToStream(
            { writeTo ->
                context.contentResolver.openOutputStream(uri, SafDocumentWriter.WRITE_TRUNCATE_MODE)?.use { raw ->
                    writeTo(raw)
                }
            },
            {
                val _ = runCatching {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                }
            },
        )
    }

    val createColladaZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(InWorldColladaExportCoordinator.MIME_TYPE_ZIP),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runColladaExportToStream(
            { writeTo ->
                context.contentResolver.openOutputStream(uri, SafDocumentWriter.WRITE_TRUNCATE_MODE)?.use { raw ->
                    writeTo(raw)
                }
            },
            {
                val _ = runCatching {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                }
            },
        )
    }

    val launchExport: () -> Unit = {
        val rawName = (auditReport?.rootName?.ifBlank { fallbackName } ?: fallbackName).trim()
        when (selectedTab) {
            ObjectExportFormatTab.BACKUP_OXP -> {
                val safeBase = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "object_backup" }
                val suggestedFileName = if (safeBase.endsWith(".oxp", ignoreCase = true)) safeBase else "$safeBase.oxp"
                if (exportSinkOverride != null) {
                    runExportToStream(
                        { writeTo ->
                            exportSinkOverride(suggestedFileName)?.use { raw ->
                                writeTo(raw)
                            }
                        },
                        null,
                    )
                } else {
                    val _ = createDocumentLauncher.safeLaunch(suggestedFileName) {
                        writeError = resources.getString(R.string.picker_file_unavailable)
                    }
                }
            }

            ObjectExportFormatTab.COLLADA_DAE -> {
                val suggestedFileName = InWorldColladaExportCoordinator.suggestedFileName(rawName, colladaRequest)
                if (exportSinkOverride != null) {
                    runColladaExportToStream(
                        { writeTo ->
                            exportSinkOverride(suggestedFileName)?.use { raw ->
                                writeTo(raw)
                            }
                        },
                        null,
                    )
                } else {
                    val launcher = if (colladaRequest.emitsZipArchive) {
                        createColladaZipLauncher
                    } else {
                        createColladaDaeLauncher
                    }
                    val _ = launcher.safeLaunch(suggestedFileName) {
                        writeError = resources.getString(R.string.picker_file_unavailable)
                    }
                }
            }
        }
    }

    ThemedDialog(
        title = stringResource(R.string.world_oxp_backup_title),
        subtitle = stringResource(R.string.world_oxp_backup_subtitle),
        onDismissRequest = {
            if (!isExporting) onDismiss()
        },
        canDismiss = !isExporting,
        showCloseButton = !isExporting,
        closeTestTag = "oxp_backup_close_icon",
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        modifier = Modifier.testTag("oxp_backup_export_dialog"),
        dismissButton = {
            if (isExporting) {
                ThemedButton(
                    onClick = { activeJob?.cancel() },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_backup_cancel_button"),
                ) {
                    Text(stringResource(R.string.world_oxp_backup_cancel_button))
                }
            } else {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_backup_close_button"),
                ) {
                    Text(stringResource(R.string.world_oxp_backup_close_button))
                }
            }
        },
        confirmButton = if (!isExporting && !activeOutcomePresent) {
            {
                ThemedButton(
                    onClick = launchExport,
                    variant = ThemedButtonVariant.PRIMARY,
                    enabled = !isAuditing && auditReport?.canExportAnything == true,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_backup_export_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.Archive,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(
                            if (selectedTab == ObjectExportFormatTab.COLLADA_DAE) {
                                R.string.world_collada_export_button
                            } else {
                                R.string.world_oxp_backup_export_button
                            },
                        ),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        } else {
            null
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            ObjectExportFormatTabBar(
                selectedTab = selectedTab,
                enabled = !isExporting,
                onSelectTab = { nextTab ->
                    if (!isExporting && nextTab != selectedTab) {
                        selectedTab = nextTab
                        writeError = null
                    }
                },
            )
            if (isExporting && selectedTab == ObjectExportFormatTab.BACKUP_OXP && progress != null) {
                OxpBackupProgressCard(progress = progress!!)
            } else if (isExporting && selectedTab == ObjectExportFormatTab.COLLADA_DAE && colladaProgress != null) {
                ColladaExportProgressCard(progress = colladaProgress!!)
            } else if (selectedTab == ObjectExportFormatTab.BACKUP_OXP && outcome != null) {
                OxpBackupOutcomeSection(outcome = outcome!!)
            } else if (selectedTab == ObjectExportFormatTab.COLLADA_DAE && colladaOutcome != null) {
                ColladaExportOutcomeSection(outcome = colladaOutcome!!)
            } else {
                if (writeError != null) {
                    ThemedInlineStatusBanner(
                        message = writeError!!,
                        tone = StatusBadgeTone.ERROR,
                        modifier = Modifier.testTag("oxp_backup_write_error"),
                    )
                }
                if (auditError != null) {
                    ThemedInlineStatusBanner(
                        message = auditError!!,
                        tone = StatusBadgeTone.ERROR,
                        modifier = Modifier.testTag("oxp_backup_audit_error"),
                    )
                }
                if (isAuditing) {
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("oxp_backup_auditing_card"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(density.cardPadding),
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CrystalLoader(
                                modifier = Modifier.size(20.dp),
                                variant = CrystalLoaderVariant.Inline,
                            )
                            Text(
                                text = stringResource(R.string.world_oxp_backup_auditing),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                } else if (auditReport != null) {
                    val report = auditReport!!
                    when (selectedTab) {
                        ObjectExportFormatTab.BACKUP_OXP -> {
                            OxpBackupSummaryCard(
                                report = report,
                                fallbackName = fallbackName,
                                includeContents = includeContents,
                                onIncludeContentsChange = { includeContents = it },
                            )
                            if (report.inventoryLoadFailures.isNotEmpty()) {
                                val failedPrimNames = report.inventoryLoadFailures.joinToString(", ") { it.primName }
                                ThemedInlineStatusBanner(
                                    message = stringResource(
                                        R.string.world_oxp_backup_inventory_load_warning,
                                        failedPrimNames,
                                    ),
                                    tone = StatusBadgeTone.WARNING,
                                    modifier = Modifier.testTag("oxp_backup_inventory_warning_banner"),
                                )
                            }
                            if (!report.canExportAnything) {
                                ThemedInlineStatusBanner(
                                    message = stringResource(R.string.world_oxp_backup_blocked_banner),
                                    tone = StatusBadgeTone.ERROR,
                                    modifier = Modifier.testTag("oxp_backup_blocked_banner"),
                                )
                            }
                            OxpBackupAuditChecklist(report = report)
                        }

                        ObjectExportFormatTab.COLLADA_DAE -> {
                            ColladaExportSummaryCard(
                                report = report,
                                fallbackName = fallbackName,
                            )
                            ColladaExportOptionsCard(
                                request = colladaRequest,
                                onRequestChange = { colladaRequest = it },
                            )
                            if (!report.canExportAnything) {
                                ThemedInlineStatusBanner(
                                    message = stringResource(R.string.world_oxp_backup_blocked_banner),
                                    tone = StatusBadgeTone.ERROR,
                                    modifier = Modifier.testTag("oxp_backup_blocked_banner"),
                                )
                            }
                            OxpBackupAuditChecklist(
                                report = report,
                                includeContentsInChecklist = false,
                                texturesOnlyAssets = true,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OxpBackupSummaryCard(
    report: OxpExportAuditReport,
    fallbackName: String,
    includeContents: Boolean,
    onIncludeContentsChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val badgeTone = when {
        report.isFullyPermitted -> StatusBadgeTone.POSITIVE
        report.canExportAnything -> StatusBadgeTone.WARNING
        else -> StatusBadgeTone.ERROR
    }
    val badgeLabel = when {
        report.isFullyPermitted -> stringResource(R.string.world_oxp_backup_badge_full)
        report.canExportAnything -> stringResource(R.string.world_oxp_backup_badge_partial)
        else -> stringResource(R.string.world_oxp_backup_badge_blocked)
    }
    val badgeIcon = when {
        report.isFullyPermitted -> LinkpointIcons.System.PermissionsShield
        report.canExportAnything -> LinkpointIcons.Status.Warning
        else -> LinkpointIcons.Action.BlockBan
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_backup_summary_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = report.rootName.ifBlank { fallbackName },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                )
                ThemedStatusBadge(
                    label = badgeLabel,
                    icon = badgeIcon,
                    tone = badgeTone,
                    modifier = Modifier.testTag("oxp_backup_permission_badge"),
                )
            }
            Text(
                text = stringResource(
                    R.string.world_oxp_backup_summary_counts,
                    report.permittedPrims.size,
                    report.primEntries.size,
                    report.permittedAssets.size,
                    report.assetEntries.size,
                    report.permittedContents.size,
                    report.contentEntries.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("oxp_backup_summary_counts"),
            )
            if (report.canExportAnything) {
                ThemedHorizontalDivider()
                ThemedSwitchRow(
                    title = stringResource(R.string.world_oxp_backup_include_contents_title),
                    summary = stringResource(R.string.world_oxp_backup_include_contents_summary),
                    checked = includeContents,
                    onCheckedChange = onIncludeContentsChange,
                    modifier = Modifier.testTag("oxp_backup_include_contents_toggle"),
                )
            }
        }
    }
}

@Composable
private fun OxpBackupAuditChecklist(
    report: OxpExportAuditReport,
    includeContentsInChecklist: Boolean = true,
    texturesOnlyAssets: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens

    val blockedRows = buildList<Pair<String, ObjectPermissionsLogic.ExportDenyReason?>> {
        for (prim in report.blockedPrims) {
            add(prim.name to prim.eligibility.denyReason)
        }
        for (asset in report.blockedAssets) {
            if (!texturesOnlyAssets || asset.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE) {
                add(asset.label to asset.eligibility.denyReason)
            }
        }
        if (includeContentsInChecklist) {
            for (content in report.blockedContents) {
                add("${content.primName} / ${content.item.name}" to content.eligibility.denyReason)
            }
        }
    }

    if (blockedRows.isNotEmpty()) {
        ThemedSectionTitle(stringResource(R.string.world_oxp_backup_restricted_section))
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("oxp_backup_restricted_list"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                for ((idx, entry) in blockedRows.take(12).withIndex()) {
                    val (label, reason) = entry
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {}
                            .testTag("oxp_backup_restricted_item_$idx"),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.BlockBan,
                            contentDescription = null,
                            tint = cs.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = exportDenyReasonLabel(reason),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.error,
                            )
                        }
                    }
                }
            }
        }
    } else if (report.primEntries.isNotEmpty()) {
        ThemedSectionTitle(stringResource(R.string.world_oxp_backup_checklist_section))
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("oxp_backup_permitted_list"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                for (prim in report.permittedPrims.take(8)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            tint = lp.ok,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = prim.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = stringResource(R.string.world_oxp_backup_item_permitted),
                            style = MaterialTheme.typography.labelSmall,
                            color = lp.ok,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OxpBackupProgressCard(progress: OxpExportProgress) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val phaseText = when (progress.phase) {
        OxpExportPhase.AUDITING_PROPERTIES ->
            stringResource(R.string.world_oxp_backup_phase_auditing, progress.activeLabel)

        OxpExportPhase.FETCHING_INVENTORY ->
            stringResource(R.string.world_oxp_backup_phase_inventory, progress.activeLabel)

        OxpExportPhase.DOWNLOADING_ASSETS ->
            stringResource(
                R.string.world_oxp_backup_phase_downloading,
                progress.downloadedAssetsCount.coerceAtLeast(1),
                progress.totalAssetsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        OxpExportPhase.WRITING_ARCHIVE ->
            stringResource(R.string.world_oxp_backup_phase_writing)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_backup_progress_card"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CrystalLoader(
                modifier = Modifier.size(22.dp),
                variant = CrystalLoaderVariant.Inline,
            )
            Text(
                text = phaseText,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun OxpBackupOutcomeSection(outcome: OxpExportOutcome) {
    val context = LocalContext.current
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_backup_outcome_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        when (outcome) {
            is OxpExportOutcome.Completed -> {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.world_oxp_backup_completed_summary,
                        outcome.writeResult.primCount,
                        outcome.writeResult.assetCount,
                        outcome.writeResult.contentItemCount,
                    ),
                    tone = StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("oxp_backup_outcome_banner"),
                )
                if (outcome.skippedAssetsCount > 0 || outcome.skippedContentsCount > 0) {
                    ThemedInlineStatusBanner(
                        message = stringResource(
                            R.string.world_oxp_backup_completed_with_skips,
                            outcome.skippedAssetsCount,
                            outcome.skippedContentsCount,
                        ),
                        tone = StatusBadgeTone.WARNING,
                    )
                }
            }

            is OxpExportOutcome.Blocked -> {
                ThemedInlineStatusBanner(
                    message = stringResource(R.string.world_oxp_backup_blocked_banner),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("oxp_backup_outcome_banner"),
                )
            }

            is OxpExportOutcome.Cancelled -> {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.world_oxp_backup_cancelled_summary,
                        outcome.downloadedAssetsCount,
                        outcome.totalAssetsCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("oxp_backup_outcome_banner"),
                )
            }

            is OxpExportOutcome.Interrupted -> {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.world_oxp_backup_interrupted_summary,
                        outcome.downloadedAssetsCount,
                        outcome.totalAssetsCount,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("oxp_backup_outcome_banner"),
                )
            }

            is OxpExportOutcome.LimitExceeded -> {
                val maxMb = (outcome.maxBytes / (1024L * 1024L)).coerceAtLeast(1L)
                val message = if (outcome.isEntryLimit) {
                    stringResource(
                        R.string.world_oxp_backup_entry_limit_exceeded_summary,
                        outcome.assetLabel.orEmpty().ifBlank { "—" },
                        maxMb,
                    )
                } else {
                    stringResource(
                        R.string.world_oxp_backup_limit_exceeded_summary,
                        maxMb,
                        outcome.downloadedAssetsCount,
                        outcome.totalAssetsCount,
                    )
                }
                ThemedInlineStatusBanner(
                    message = message,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("oxp_backup_outcome_banner"),
                )
            }

            is OxpExportOutcome.Failed -> {
                val cause = outcome.cause
                val detail = when {
                    cause is OxpCodecException -> cause.formatLocalized(context)

                    outcome.failedAssetsCount > 0 || outcome.failedContentsCount > 0 ->
                        stringResource(
                            R.string.world_oxp_backup_failed_downloads_detail,
                            pluralStringResource(
                                R.plurals.world_oxp_backup_failed_downloads_assets,
                                outcome.failedAssetsCount,
                                outcome.failedAssetsCount,
                            ),
                            pluralStringResource(
                                R.plurals.world_oxp_backup_failed_downloads_contents,
                                outcome.failedContentsCount,
                                outcome.failedContentsCount,
                            ),
                        )

                    else -> cause.toUserFacingError(context = context, logTag = "ObjectBackupExportDialog")
                }
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.world_oxp_backup_failed_summary,
                        outcome.downloadedAssetsCount,
                        outcome.totalAssetsCount,
                        detail,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("oxp_backup_outcome_banner"),
                )
            }
        }
    }
}

@Composable
private fun exportDenyReasonLabel(reason: ObjectPermissionsLogic.ExportDenyReason?): String = when (reason) {
    ObjectPermissionsLogic.ExportDenyReason.MISSING_METADATA ->
        stringResource(R.string.world_oxp_backup_deny_missing_metadata)

    ObjectPermissionsLogic.ExportDenyReason.NOT_OWNER ->
        stringResource(R.string.world_oxp_backup_deny_not_owner)

    ObjectPermissionsLogic.ExportDenyReason.NOT_CREATOR ->
        stringResource(R.string.world_oxp_backup_deny_not_creator)

    ObjectPermissionsLogic.ExportDenyReason.MISSING_FULL_PERMISSIONS ->
        stringResource(R.string.world_oxp_backup_deny_missing_full_perms)

    ObjectPermissionsLogic.ExportDenyReason.MISSING_EXPORT_PERMISSION ->
        stringResource(R.string.world_oxp_backup_deny_missing_export_perm)

    ObjectPermissionsLogic.ExportDenyReason.UNSUPPORTED_ASSET_TYPE ->
        stringResource(R.string.world_oxp_backup_deny_unsupported_asset)

    null -> stringResource(R.string.world_oxp_backup_item_permitted)
}
