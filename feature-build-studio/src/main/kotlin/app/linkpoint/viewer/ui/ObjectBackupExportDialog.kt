package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.InWorldColladaExportCoordinator
import app.linkpoint.core.scene.InWorldColladaExportOptions
import app.linkpoint.core.scene.InWorldColladaExportOutcome
import app.linkpoint.core.scene.InWorldColladaExportPhase
import app.linkpoint.core.scene.InWorldColladaExportProgress
import app.linkpoint.core.scene.InWorldColladaOutputFormat
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.OxpCodecException
import app.linkpoint.core.scene.OxpExportAuditReport
import app.linkpoint.core.scene.OxpExportCoordinator
import app.linkpoint.core.scene.OxpExportOutcome
import app.linkpoint.core.scene.OxpExportPhase
import app.linkpoint.core.scene.OxpExportProgress
import app.linkpoint.core.scene.OxpExportSession
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.ViewerSessionOxpExportAdapter
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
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
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/** Encodes compact Bundle-safe metadata for SAF `.oxp` backup exports across Activity recreation. */
fun encodeObjectBackupExportMetadata(
    targetLocalId: Long,
    includeContents: Boolean,
): String = "$targetLocalId:$includeContents"

/** Decodes compact SAF `.oxp` backup export metadata, returning `null` if missing or malformed. */
fun decodeObjectBackupExportMetadata(metadata: String?): Pair<Long, Boolean>? {
    val raw = metadata?.takeIf { it.isNotBlank() } ?: return null
    val separator = raw.indexOf(':')
    if (separator <= 0 || separator >= raw.lastIndex) return null
    val localId = raw.substring(0, separator).toLongOrNull() ?: return null
    val includeContents = when (raw.substring(separator + 1)) {
        "true" -> true
        "false" -> false
        else -> return null
    }
    return localId to includeContents
}

/** Encodes compact Bundle-safe metadata for SAF COLLADA `.dae`/`.zip` exports across Activity recreation. */
fun encodeColladaBackupExportMetadata(
    targetLocalId: Long,
    options: InWorldColladaExportOptions,
): String = listOf(
    targetLocalId.toString(),
    options.outputFormat.name,
    options.faceLimitPolicy.name,
    options.centerLinksetAtRoot.toString(),
    options.includePermittedTextures.toString(),
).joinToString(":")

/** Decodes compact SAF COLLADA export metadata, returning `null` if missing or malformed. */
fun decodeColladaBackupExportMetadata(metadata: String?): Pair<Long, InWorldColladaExportOptions>? {
    val raw = metadata?.takeIf { it.isNotBlank() } ?: return null
    val parts = raw.split(':')
    if (parts.size != 5) return null
    val localId = parts[0].toLongOrNull() ?: return null
    val outputFormat = InWorldColladaOutputFormat.entries.firstOrNull { it.name == parts[1] } ?: return null
    val faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.entries.firstOrNull { it.name == parts[2] } ?: return null
    val centerAtRoot = parts[3].toBooleanStrictOrNull() ?: return null
    val includeTextures = parts[4].toBooleanStrictOrNull() ?: return null
    return localId to InWorldColladaExportOptions(
        outputFormat = outputFormat,
        faceLimitPolicy = faceLimitPolicy,
        centerLinksetAtRoot = centerAtRoot,
        includePermittedTextures = includeTextures,
    )
}

/**
 * Mobile modal dialog for auditing linkset export permissions and saving a Firestorm-compatible
 * `.oxp` v2 backup archive via Android Storage Access Framework.
 */
@Composable
fun ObjectBackupExportDialog(
    session: ViewerSession,
    targetLocalId: Long,
    fallbackName: String,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    deviceTierDefaults: DeviceTierDefaults? = null,
    legacyMaterialFetcher: LegacyMaterialFetcher? = null,
) {
    val adapter = remember(session, legacyMaterialFetcher) {
        ViewerSessionOxpExportAdapter(
            session = session,
            legacyMaterialFetcher = legacyMaterialFetcher,
        )
    }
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
fun ObjectBackupExportDialog(
    exportSession: OxpExportSession,
    targetLocalId: Long,
    fallbackName: String,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    deviceTierDefaults: DeviceTierDefaults? = null,
    exportSinkOverride: ((suggestedName: String) -> OutputStream?)? = null,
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
    val colladaCoordinator = remember(exportSession, assetBatchConcurrency) {
        InWorldColladaExportCoordinator(
            session = exportSession,
            assetBatchConcurrency = assetBatchConcurrency,
        )
    }

    var selectedTab by rememberSaveable { mutableStateOf(ObjectExportTab.BACKUP_OXP) }
    var includeContents by rememberSaveable { mutableStateOf(true) }
    var colladaOutputFormat by rememberSaveable { mutableStateOf(InWorldColladaOutputFormat.SINGLE_DAE) }
    var colladaFaceLimitPolicy by rememberSaveable {
        mutableStateOf(PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES)
    }
    var colladaCenterAtRoot by rememberSaveable { mutableStateOf(true) }
    var colladaIncludeTextures by rememberSaveable { mutableStateOf(true) }

    var isAuditing by remember { mutableStateOf(true) }
    var auditReport by remember { mutableStateOf<OxpExportAuditReport?>(null) }
    var auditError by remember { mutableStateOf<String?>(null) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<OxpExportProgress?>(null) }
    var outcome by remember { mutableStateOf<OxpExportOutcome?>(null) }
    var colladaProgress by remember { mutableStateOf<InWorldColladaExportProgress?>(null) }
    var colladaOutcome by remember { mutableStateOf<InWorldColladaExportOutcome?>(null) }
    var writeError by remember { mutableStateOf<String?>(null) }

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

    val runExportToStream: (
        suspend (suspend (OutputStream) -> OxpExportOutcome) -> OxpExportOutcome?,
        (suspend () -> Unit)?,
        Boolean,
    ) -> Unit =
        { withOutputStream, cleanupPartial, exportIncludeContents ->
            if (!isExporting) {
                isExporting = true
                outcome = null
                writeError = null
                val initialAudit = auditReport?.takeIf { exportIncludeContents == includeContents }
                val currentName = initialAudit?.rootName?.ifBlank { fallbackName } ?: fallbackName
                progress = OxpExportProgress(
                    phase = OxpExportPhase.AUDITING_PROPERTIES,
                    currentStep = 0,
                    totalSteps = 1,
                    activeLabel = currentName,
                )
                activeJob = scope.launch {
                    var completed = false
                    try {
                        val currentAudit = initialAudit ?: coordinator.auditLinkset(
                            targetLocalId = targetLocalId,
                            includeContents = exportIncludeContents,
                        ).also { refreshed ->
                            if (exportIncludeContents == includeContents) {
                                auditReport = refreshed
                                auditError = null
                                isAuditing = false
                            }
                        }
                        if (!currentAudit.canExportAnything) {
                            writeError = resources.getString(BuildStudioR.string.world_oxp_backup_open_output_error)
                            return@launch
                        }
                        val result = withContext(Dispatchers.IO) {
                            withOutputStream { rawStream ->
                                BufferedOutputStream(rawStream, 16 * 1024).use { buffered ->
                                    val exportOutcome = coordinator.exportLinkset(
                                        audit = currentAudit,
                                        includeContents = exportIncludeContents,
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
                        }
                        if (result == null) {
                            writeError = resources.getString(BuildStudioR.string.world_oxp_backup_open_output_error)
                        } else if (result is OxpExportOutcome.Completed) {
                            outcome = result
                            val summary = ViewerResourceBridge.getStringByName(
                                context,
                                "world_oxp_backup_completed_summary",
                                "Saved %1\$s, %2\$s, and %3\$s to .oxp archive.",
                                ViewerResourceBridge.getQuantityStringByName(
                                    context,
                                    "world_oxp_fragment_prims",
                                    "%1\$d prim",
                                    "%1\$d prims",
                                    result.writeResult.primCount,
                                    result.writeResult.primCount,
                                ),
                                ViewerResourceBridge.getQuantityStringByName(
                                    context,
                                    "world_oxp_fragment_assets",
                                    "%1\$d asset",
                                    "%1\$d assets",
                                    result.writeResult.assetCount,
                                    result.writeResult.assetCount,
                                ),
                                ViewerResourceBridge.getQuantityStringByName(
                                    context,
                                    "world_oxp_fragment_contents",
                                    "%1\$d content item",
                                    "%1\$d contents",
                                    result.writeResult.contentItemCount,
                                    result.writeResult.contentItemCount,
                                ),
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
                        if (!completed && cleanupPartial != null) {
                            withContext(NonCancellable + Dispatchers.IO) {
                                cleanupPartial()
                            }
                        }
                        progress = null
                        activeJob = null
                        isExporting = false
                    }
                }
            } else if (cleanupPartial != null) {
                val _ = scope.launch {
                    withContext(NonCancellable + Dispatchers.IO) {
                        cleanupPartial()
                    }
                }
            }
        }

    val runColladaExportToStream: (
        InWorldColladaExportOptions,
        suspend (suspend (OutputStream) -> InWorldColladaExportOutcome) -> InWorldColladaExportOutcome?,
        (suspend () -> Unit)?,
    ) -> Unit = { colladaOptions, withOutputStream, cleanupPartial ->
        if (!isExporting) {
            isExporting = true
            outcome = null
            colladaOutcome = null
            writeError = null
            val initialAudit = auditReport
            val currentName = initialAudit?.rootName?.ifBlank { fallbackName } ?: fallbackName
            colladaProgress = InWorldColladaExportProgress(
                phase = InWorldColladaExportPhase.GENERATING_COLLADA,
                currentStep = 0,
                totalSteps = 1,
                activeLabel = currentName,
            )
            activeJob = scope.launch {
                var completed = false
                try {
                    val currentAudit = initialAudit ?: coordinator.auditLinkset(
                        targetLocalId = targetLocalId,
                        includeContents = includeContents,
                    ).also { refreshed ->
                        auditReport = refreshed
                        auditError = null
                        isAuditing = false
                    }
                    if (!currentAudit.canExportAnything) {
                        writeError = resources.getString(BuildStudioR.string.world_oxp_backup_open_output_error)
                        return@launch
                    }
                    val result = withContext(Dispatchers.IO) {
                        withOutputStream { rawStream ->
                            BufferedOutputStream(rawStream, 16 * 1024).use { buffered ->
                                val exportOutcome = colladaCoordinator.exportLinkset(
                                    audit = currentAudit,
                                    options = colladaOptions,
                                    output = buffered,
                                    onProgress = { snapshot -> colladaProgress = snapshot },
                                )
                                if (exportOutcome is InWorldColladaExportOutcome.Completed) {
                                    buffered.flush()
                                    completed = true
                                }
                                exportOutcome
                            }
                        }
                    }
                    if (result == null) {
                        writeError = resources.getString(BuildStudioR.string.world_oxp_backup_open_output_error)
                    } else if (result is InWorldColladaExportOutcome.Completed) {
                        colladaOutcome = result
                        val summary = if (result.isZipPackage) {
                            resources.getQuantityString(
                                BuildStudioR.plurals.world_collada_export_completed_zip_summary,
                                result.primCount,
                                result.primCount,
                                result.triangleCount,
                                result.textureCount,
                            )
                        } else {
                            resources.getQuantityString(
                                BuildStudioR.plurals.world_collada_export_completed_dae_summary,
                                result.primCount,
                                result.primCount,
                                result.triangleCount,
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
                    if (!completed && cleanupPartial != null) {
                        withContext(NonCancellable + Dispatchers.IO) {
                            cleanupPartial()
                        }
                    }
                    colladaProgress = null
                    activeJob = null
                    isExporting = false
                }
            }
        } else if (cleanupPartial != null) {
            val _ = scope.launch {
                withContext(NonCancellable + Dispatchers.IO) {
                    cleanupPartial()
                }
            }
        }
    }

    val currentColladaOptions: () -> InWorldColladaExportOptions = {
        InWorldColladaExportOptions(
            outputFormat = colladaOutputFormat,
            faceLimitPolicy = colladaFaceLimitPolicy,
            centerLinksetAtRoot = colladaCenterAtRoot,
            includePermittedTextures = colladaIncludeTextures,
        )
    }

    val createDocumentLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "application/octet-stream",
    ) { uri, _, metadata ->
        val decoded = decodeObjectBackupExportMetadata(metadata)
        if (decoded == null || decoded.first != targetLocalId) {
            val _ = scope.launch {
                withContext(NonCancellable + Dispatchers.IO) {
                    val _ = SafPendingActionStore.deleteOrphanDocument(context, uri)
                }
                writeError = resources.getString(BuildStudioR.string.world_oxp_backup_open_output_error)
            }
            return@rememberSafPendingCreateDocumentLauncher
        }
        val (_, savedIncludeContents) = decoded
        runExportToStream(
            { writeTo ->
                context.contentResolver.openOutputStream(uri, SafDocumentWriter.WRITE_TRUNCATE_MODE)?.use { raw ->
                    writeTo(raw)
                }
            },
            {
                val _ = SafPendingActionStore.deleteOrphanDocument(context, uri)
            },
            savedIncludeContents,
        )
    }

    val handleColladaDocumentCreated: (Uri, String?) -> Unit = { uri, metadata ->
        val decoded = decodeColladaBackupExportMetadata(metadata)
        if (decoded == null || decoded.first != targetLocalId) {
            val _ = scope.launch {
                withContext(NonCancellable + Dispatchers.IO) {
                    val _ = SafPendingActionStore.deleteOrphanDocument(context, uri)
                }
                writeError = resources.getString(BuildStudioR.string.world_oxp_backup_open_output_error)
            }
        } else {
            val (_, savedOptions) = decoded
            runColladaExportToStream(
                savedOptions,
                { writeTo ->
                    context.contentResolver.openOutputStream(uri, SafDocumentWriter.WRITE_TRUNCATE_MODE)?.use { raw ->
                        writeTo(raw)
                    }
                },
                {
                    val _ = SafPendingActionStore.deleteOrphanDocument(context, uri)
                },
            )
        }
    }

    val createColladaDaeLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "application/xml",
    ) { uri, _, metadata ->
        handleColladaDocumentCreated(uri, metadata)
    }

    val createColladaZipLauncher = rememberSafPendingCreateDocumentLauncher(
        mimeType = "application/zip",
    ) { uri, _, metadata ->
        handleColladaDocumentCreated(uri, metadata)
    }

    val launchExport: () -> Unit = {
        val rawName = (auditReport?.rootName?.ifBlank { fallbackName } ?: fallbackName).trim()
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
                includeContents,
            )
        } else {
            val _ = createDocumentLauncher.launchWithMetadataOnly(
                suggestedFileName = suggestedFileName,
                metadata = encodeObjectBackupExportMetadata(targetLocalId, includeContents),
            ) {
                writeError = resources.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
            }
        }
    }

    val launchColladaExport: () -> Unit = {
        val rawName = (auditReport?.rootName?.ifBlank { fallbackName } ?: fallbackName).trim()
        val colladaOptions = currentColladaOptions()
        val suggestedFileName = InWorldColladaExportCoordinator.suggestedFilename(rawName, colladaOptions)
        if (exportSinkOverride != null) {
            runColladaExportToStream(
                colladaOptions,
                { writeTo ->
                    exportSinkOverride(suggestedFileName)?.use { raw ->
                        writeTo(raw)
                    }
                },
                null,
            )
        } else {
            val launcher = if (colladaOptions.producesZip) createColladaZipLauncher else createColladaDaeLauncher
            val _ = launcher.launchWithMetadataOnly(
                suggestedFileName = suggestedFileName,
                metadata = encodeColladaBackupExportMetadata(targetLocalId, colladaOptions),
            ) {
                writeError = resources.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
            }
        }
    }

    ThemedDialog(
        title = stringResource(BuildStudioR.string.world_oxp_backup_title),
        subtitle = stringResource(BuildStudioR.string.world_oxp_backup_subtitle),
        onDismissRequest = {
            if (!isExporting) onDismiss()
        },
        canDismiss = !isExporting,
        showCloseButton = !isExporting,
        closeTestTag = "oxp_backup_close_icon",
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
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
                    Text(stringResource(BuildStudioR.string.world_oxp_backup_cancel_button))
                }
            } else {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_backup_close_button"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_oxp_backup_close_button))
                }
            }
        },
        confirmButton = if (!isExporting && outcome == null && colladaOutcome == null) {
            {
                if (selectedTab == ObjectExportTab.BACKUP_OXP) {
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
                            text = stringResource(BuildStudioR.string.world_oxp_backup_export_button),
                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.compactSpacing),
                        )
                    }
                } else {
                    ThemedButton(
                        onClick = launchColladaExport,
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = !isAuditing && auditReport?.canExportAnything == true,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("collada_export_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_collada_export_button),
                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.compactSpacing),
                        )
                    }
                }
            }
        } else {
            null
        },
    ) {
        ObjectBackupExportDialogBody(
            isExporting = isExporting,
            progress = progress,
            colladaProgress = colladaProgress,
            outcome = outcome,
            colladaOutcome = colladaOutcome,
            selectedTab = selectedTab,
            onSelectTab = { tab ->
                selectedTab = tab
                writeError = null
            },
            writeError = writeError,
            auditError = auditError,
            isAuditing = isAuditing,
            auditReport = auditReport,
            fallbackName = fallbackName,
            includeContents = includeContents,
            onIncludeContentsChange = { includeContents = it },
            colladaOutputFormat = colladaOutputFormat,
            onColladaOutputFormatChange = { colladaOutputFormat = it },
            colladaFaceLimitPolicy = colladaFaceLimitPolicy,
            onColladaFaceLimitPolicyChange = { colladaFaceLimitPolicy = it },
            colladaCenterAtRoot = colladaCenterAtRoot,
            onColladaCenterAtRootChange = { colladaCenterAtRoot = it },
            colladaIncludeTextures = colladaIncludeTextures,
            onColladaIncludeTexturesChange = { colladaIncludeTextures = it },
        )
    }
}

@Composable
private fun ObjectBackupExportDialogBody(
    isExporting: Boolean,
    progress: OxpExportProgress?,
    colladaProgress: InWorldColladaExportProgress?,
    outcome: OxpExportOutcome?,
    colladaOutcome: InWorldColladaExportOutcome?,
    selectedTab: ObjectExportTab,
    onSelectTab: (ObjectExportTab) -> Unit,
    writeError: String?,
    auditError: String?,
    isAuditing: Boolean,
    auditReport: OxpExportAuditReport?,
    fallbackName: String,
    includeContents: Boolean,
    onIncludeContentsChange: (Boolean) -> Unit,
    colladaOutputFormat: InWorldColladaOutputFormat,
    onColladaOutputFormatChange: (InWorldColladaOutputFormat) -> Unit,
    colladaFaceLimitPolicy: PrimToColladaExporter.FaceLimitPolicy,
    onColladaFaceLimitPolicyChange: (PrimToColladaExporter.FaceLimitPolicy) -> Unit,
    colladaCenterAtRoot: Boolean,
    onColladaCenterAtRootChange: (Boolean) -> Unit,
    colladaIncludeTextures: Boolean,
    onColladaIncludeTexturesChange: (Boolean) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val cardStackSpacing = look.cardStackSpacing
    val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
    val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
    val primaryScrollState = rememberScrollState()
    val secondaryScrollState = rememberScrollState()
    val singleColumnScrollState = rememberScrollState()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
    ) {
        if (isExporting && progress != null) {
            Column(
                modifier = if (isUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
            ) {
                OxpBackupProgressCard(progress = progress)
            }
        } else if (isExporting && colladaProgress != null) {
            Column(
                modifier = if (isUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
            ) {
                ObjectExportColladaProgressCard(progress = colladaProgress)
            }
        } else if (outcome != null) {
            Column(
                modifier = if (isUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
            ) {
                OxpBackupOutcomeSection(outcome = outcome)
            }
        } else if (colladaOutcome != null) {
            Column(
                modifier = if (isUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
            ) {
                ObjectExportColladaOutcomeSection(outcome = colladaOutcome)
            }
        } else {
            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = ObjectExportTab.BACKUP_OXP,
                        label = stringResource(BuildStudioR.string.world_object_export_tab_oxp),
                        testTag = "object_export_tab_oxp",
                    ),
                    ThemedSegmentedOption(
                        value = ObjectExportTab.COLLADA_DAE,
                        label = stringResource(BuildStudioR.string.world_object_export_tab_collada),
                        testTag = "object_export_tab_dae",
                    ),
                ),
                selectedValue = selectedTab,
                onSelect = onSelectTab,
                minTouchTargetHeight = 48.dp,
                containerTestTag = "object_export_format_tabs",
            )
            if (writeError != null) {
                ThemedInlineStatusBanner(
                    message = writeError,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("oxp_backup_write_error"),
                )
            }
            if (auditError != null) {
                ThemedInlineStatusBanner(
                    message = auditError,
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
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CrystalLoader(
                            modifier = Modifier.size(20.dp),
                            variant = CrystalLoaderVariant.Inline,
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_oxp_backup_auditing),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            } else if (auditReport != null) {
                MovableTwoPaneContainer(
                    useTwoPane = twoColumn,
                    layoutKey = Pair(twoColumn, isUnifiedScroll),
                    twoPaneModifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    stackedModifier = if (isUnifiedScroll) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(singleColumnScrollState)
                    },
                    primaryTwoPaneModifier = {
                        Modifier
                            .weight(1f)
                            .verticalScroll(primaryScrollState)
                    },
                    secondaryTwoPaneModifier = {
                        Modifier
                            .weight(1f)
                            .verticalScroll(secondaryScrollState)
                    },
                    horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                    verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                    primaryContent = { paneModifier ->
                        Column(
                            modifier = paneModifier.testTag("object_export_summary_pane"),
                            verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                        ) {
                            if (selectedTab == ObjectExportTab.BACKUP_OXP) {
                                OxpBackupSummaryCard(
                                    report = auditReport,
                                    fallbackName = fallbackName,
                                    includeContents = includeContents,
                                    onIncludeContentsChange = onIncludeContentsChange,
                                )
                                if (auditReport.inventoryLoadFailures.isNotEmpty()) {
                                    val failedPrimNames = auditReport.inventoryLoadFailures.joinToString(", ") { it.primName }
                                    ThemedInlineStatusBanner(
                                        message = stringResource(
                                            BuildStudioR.string.world_oxp_backup_inventory_load_warning,
                                            failedPrimNames,
                                        ),
                                        tone = StatusBadgeTone.WARNING,
                                        modifier = Modifier.testTag("oxp_backup_inventory_warning_banner"),
                                    )
                                }
                                if (!auditReport.canExportAnything) {
                                    ThemedInlineStatusBanner(
                                        message = stringResource(BuildStudioR.string.world_oxp_backup_blocked_banner),
                                        tone = StatusBadgeTone.ERROR,
                                        modifier = Modifier.testTag("oxp_backup_blocked_banner"),
                                    )
                                }
                            } else {
                                ObjectExportColladaSummaryCard(
                                    report = auditReport,
                                    fallbackName = fallbackName,
                                )
                                if (!auditReport.canExportAnything) {
                                    ThemedInlineStatusBanner(
                                        message = stringResource(BuildStudioR.string.world_oxp_backup_blocked_banner),
                                        tone = StatusBadgeTone.ERROR,
                                        modifier = Modifier.testTag("collada_export_blocked_banner"),
                                    )
                                }
                                ObjectExportColladaOptionsCard(
                                    outputFormat = colladaOutputFormat,
                                    onOutputFormatChange = onColladaOutputFormatChange,
                                    faceLimitPolicy = colladaFaceLimitPolicy,
                                    onFaceLimitPolicyChange = onColladaFaceLimitPolicyChange,
                                    centerAtRoot = colladaCenterAtRoot,
                                    onCenterAtRootChange = onColladaCenterAtRootChange,
                                    includePermittedTextures = colladaIncludeTextures,
                                    onIncludePermittedTexturesChange = onColladaIncludeTexturesChange,
                                )
                            }
                        }
                    },
                    secondaryContent = { paneModifier ->
                        Column(
                            modifier = paneModifier.testTag("object_export_audit_pane"),
                            verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                        ) {
                            if (selectedTab == ObjectExportTab.BACKUP_OXP) {
                                OxpBackupAuditChecklist(report = auditReport)
                            } else {
                                ObjectExportColladaAuditChecklist(
                                    report = auditReport,
                                    denyReasonLabel = { reason -> exportDenyReasonLabel(reason) },
                                )
                            }
                        }
                    },
                )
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
    val density = LocalLinkpointLook.current.densityTokens
    val badgeTone = when {
        report.isFullyPermitted -> StatusBadgeTone.POSITIVE
        report.canExportAnything -> StatusBadgeTone.WARNING
        else -> StatusBadgeTone.ERROR
    }
    val badgeLabel = when {
        report.isFullyPermitted -> viewerStringResource("world_oxp_backup_badge_full", "Full Export Permitted")
        report.canExportAnything -> viewerStringResource("world_oxp_backup_badge_partial", "Partial Export (Restricted Excluded)")
        else -> viewerStringResource("world_oxp_backup_badge_blocked", "Export Blocked")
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
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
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
                    color = contentCs.onSurface,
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
                text = viewerStringResource(
                    "world_oxp_backup_summary_counts",
                    "%1\$s · %2\$s · %3\$s permitted",
                    viewerPluralStringResource(
                        "world_oxp_fragment_prims_ratio",
                        "%1\$d/%2\$d prim",
                        "%1\$d/%2\$d prims",
                        report.primEntries.size,
                        report.permittedPrims.size,
                        report.primEntries.size,
                    ),
                    viewerPluralStringResource(
                        "world_oxp_fragment_assets_ratio",
                        "%1\$d/%2\$d asset",
                        "%1\$d/%2\$d assets",
                        report.assetEntries.size,
                        report.permittedAssets.size,
                        report.assetEntries.size,
                    ),
                    viewerPluralStringResource(
                        "world_oxp_fragment_contents_ratio",
                        "%1\$d/%2\$d content item",
                        "%1\$d/%2\$d contents",
                        report.contentEntries.size,
                        report.permittedContents.size,
                        report.contentEntries.size,
                    ),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("oxp_backup_summary_counts"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_oxp_backup_include_contents_title),
                summary = if (report.canExportAnything) {
                    stringResource(BuildStudioR.string.world_oxp_backup_include_contents_summary)
                } else {
                    null
                },
                checked = includeContents,
                onCheckedChange = onIncludeContentsChange,
                modifier = Modifier.testTag("oxp_backup_include_contents_toggle"),
            )
        }
    }
}

@Composable
private fun OxpBackupAuditChecklist(report: OxpExportAuditReport) {
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens

    val blockedRows = buildList<Pair<String, ObjectPermissionsLogic.ExportDenyReason?>> {
        for (prim in report.blockedPrims) {
            add(prim.name to prim.eligibility.denyReason)
        }
        for (asset in report.blockedAssets) {
            add(asset.label to asset.eligibility.denyReason)
        }
        for (content in report.blockedContents) {
            add("${content.primName} / ${content.item.name}" to content.eligibility.denyReason)
        }
    }

    if (blockedRows.isNotEmpty()) {
        ThemedSectionTitle(stringResource(BuildStudioR.string.world_oxp_backup_restricted_section))
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("oxp_backup_restricted_list"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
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
                            tint = contentCs.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = exportDenyReasonLabel(reason),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.error,
                            )
                        }
                    }
                }
            }
        }
    } else if (report.primEntries.isNotEmpty()) {
        ThemedSectionTitle(stringResource(BuildStudioR.string.world_oxp_backup_checklist_section))
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("oxp_backup_permitted_list"),
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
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
                            color = frostedCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_oxp_backup_item_permitted),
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
    val density = LocalLinkpointLook.current.densityTokens
    val phaseText = when (progress.phase) {
        OxpExportPhase.AUDITING_PROPERTIES ->
            stringResource(BuildStudioR.string.world_oxp_backup_phase_auditing, progress.activeLabel)

        OxpExportPhase.FETCHING_INVENTORY ->
            stringResource(BuildStudioR.string.world_oxp_backup_phase_inventory, progress.activeLabel)

        OxpExportPhase.DOWNLOADING_ASSETS ->
            stringResource(
                BuildStudioR.string.world_oxp_backup_phase_downloading,
                progress.downloadedAssetsCount.coerceAtLeast(1),
                progress.totalAssetsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        OxpExportPhase.WRITING_ARCHIVE ->
            stringResource(BuildStudioR.string.world_oxp_backup_phase_writing)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_backup_progress_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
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
                color = contentCs.onSurface,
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
                    message = viewerStringResource(
                        "world_oxp_backup_completed_summary",
                        "Saved %1\$s, %2\$s, and %3\$s to .oxp archive.",
                        viewerPluralStringResource(
                            "world_oxp_fragment_prims",
                            "%1\$d prim",
                            "%1\$d prims",
                            outcome.writeResult.primCount,
                            outcome.writeResult.primCount,
                        ),
                        viewerPluralStringResource(
                            "world_oxp_fragment_assets",
                            "%1\$d asset",
                            "%1\$d assets",
                            outcome.writeResult.assetCount,
                            outcome.writeResult.assetCount,
                        ),
                        viewerPluralStringResource(
                            "world_oxp_fragment_contents",
                            "%1\$d content item",
                            "%1\$d contents",
                            outcome.writeResult.contentItemCount,
                            outcome.writeResult.contentItemCount,
                        ),
                    ),
                    tone = StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("oxp_backup_outcome_banner"),
                )
                if (outcome.skippedAssetsCount > 0 || outcome.skippedContentsCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerStringResource(
                            "world_oxp_backup_completed_with_skips",
                            "Excluded %1\$s and %2\$s.",
                            viewerPluralStringResource(
                                "world_oxp_fragment_restricted_assets",
                                "%1\$d restricted asset",
                                "%1\$d restricted assets",
                                outcome.skippedAssetsCount,
                                outcome.skippedAssetsCount,
                            ),
                            viewerPluralStringResource(
                                "world_oxp_fragment_restricted_contents",
                                "%1\$d restricted content item",
                                "%1\$d restricted content items",
                                outcome.skippedContentsCount,
                                outcome.skippedContentsCount,
                            ),
                        ),
                        tone = StatusBadgeTone.WARNING,
                    )
                }
            }

            is OxpExportOutcome.Blocked -> {
                ThemedInlineStatusBanner(
                    message = stringResource(BuildStudioR.string.world_oxp_backup_blocked_banner),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("oxp_backup_outcome_banner"),
                )
            }

            is OxpExportOutcome.Cancelled -> {
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_oxp_backup_cancelled_summary",
                        "Export cancelled (%1\$d of %2\$d asset downloaded).",
                        "Export cancelled (%1\$d of %2\$d assets downloaded).",
                        outcome.totalAssetsCount,
                        outcome.downloadedAssetsCount,
                        outcome.totalAssetsCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("oxp_backup_outcome_banner"),
                )
            }

            is OxpExportOutcome.Interrupted -> {
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_oxp_backup_interrupted_summary",
                        "Disconnected during export (%1\$d of %2\$d asset downloaded).",
                        "Disconnected during export (%1\$d of %2\$d assets downloaded).",
                        outcome.totalAssetsCount,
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
                        BuildStudioR.string.world_oxp_backup_entry_limit_exceeded_summary,
                        outcome.assetLabel.orEmpty().ifBlank { "—" },
                        maxMb,
                    )
                } else {
                    viewerPluralStringResource(
                        "world_oxp_backup_limit_exceeded_summary",
                        "Export stopped: archive exceeded this device's %1\$d MB limit (%2\$d of %3\$d asset downloaded).",
                        "Export stopped: archive exceeded this device's %1\$d MB limit (%2\$d of %3\$d assets downloaded).",
                        outcome.totalAssetsCount,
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
                        viewerStringResource(
                            "world_oxp_backup_failed_downloads_detail",
                            "%1\$s; %2\$s.",
                            viewerPluralStringResource(
                                "world_oxp_backup_failed_downloads_assets",
                                "%1\$d asset failed to download",
                                "%1\$d assets failed to download",
                                outcome.failedAssetsCount,
                                outcome.failedAssetsCount,
                            ),
                            viewerPluralStringResource(
                                "world_oxp_backup_failed_downloads_contents",
                                "%1\$d content item failed to download",
                                "%1\$d content items failed to download",
                                outcome.failedContentsCount,
                                outcome.failedContentsCount,
                            ),
                        )

                    else -> cause.toUserFacingError(context = context, logTag = "ObjectBackupExportDialog")
                }
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_oxp_backup_failed_summary",
                        "Export failed (%1\$d of %2\$d asset downloaded): %3\$s",
                        "Export failed (%1\$d of %2\$d assets downloaded): %3\$s",
                        outcome.totalAssetsCount,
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
        stringResource(BuildStudioR.string.world_oxp_backup_deny_missing_metadata)

    ObjectPermissionsLogic.ExportDenyReason.NOT_OWNER ->
        stringResource(BuildStudioR.string.world_oxp_backup_deny_not_owner)

    ObjectPermissionsLogic.ExportDenyReason.NOT_CREATOR ->
        viewerStringResource("world_oxp_backup_deny_not_creator", "Created by another resident")

    ObjectPermissionsLogic.ExportDenyReason.MISSING_FULL_PERMISSIONS ->
        stringResource(BuildStudioR.string.world_oxp_backup_deny_missing_full_perms)

    ObjectPermissionsLogic.ExportDenyReason.MISSING_EXPORT_PERMISSION ->
        stringResource(BuildStudioR.string.world_oxp_backup_deny_missing_export_perm)

    ObjectPermissionsLogic.ExportDenyReason.UNSUPPORTED_ASSET_TYPE ->
        stringResource(BuildStudioR.string.world_oxp_backup_deny_unsupported_asset)

    null -> stringResource(BuildStudioR.string.world_oxp_backup_item_permitted)
}
