package app.linkpoint.viewer.ui

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.sim.IarImportSummary
import app.linkpoint.core.sim.IarInspectResult
import app.linkpoint.core.sim.IarLimitExceededException
import app.linkpoint.core.sim.IarLimitType
import app.linkpoint.core.sim.IarMalformedPathException
import app.linkpoint.core.sim.IarReadLimits
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridServerNotRunningException
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.mapTrimMemoryLevel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun OfflineGridIarPanel(
    modifier: Modifier = Modifier,
    localStatus: LocalGridStatus = LocalGridStatus.Stopped,
    inspector: (InputStream, IarReadLimits) -> IarInspectResult = LocalGridRuntime::inspectIar,
    importer: (IarInspectResult, Set<UUID>?) -> IarImportSummary = LocalGridRuntime::importParsedIar,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var iarWorking by remember { mutableStateOf(false) }
    var inspectedFileName by remember { mutableStateOf<String?>(null) }
    var inspectedIar by remember { mutableStateOf<IarInspectResult?>(null) }
    var selectedFolderIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var iarNotice by remember { mutableStateOf<String?>(null) }
    var iarNoticeIsError by remember { mutableStateOf(false) }
    var inspectionGeneration by remember { mutableLongStateOf(0L) }
    var inspectionJob by remember { mutableStateOf<Job?>(null) }

    fun releaseInspection() {
        inspectionGeneration++
        if (inspectionJob != null) {
            inspectionJob?.cancel()
            inspectionJob = null
            iarWorking = false
        }
        inspectedIar = null
        selectedFolderIds = emptySet()
        inspectedFileName = null
    }

    DisposableEffect(ctx) {
        val callbackContext = ctx.applicationContext ?: ctx
        val trimCallbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                val tier = mapTrimMemoryLevel(
                    level = level,
                    deviceTier = LocalGridRuntime.resolveDeviceTierDefaults(callbackContext).tier,
                )
                if (tier == MemoryTrimTier.NORMAL || tier == MemoryTrimTier.AGGRESSIVE) {
                    releaseInspection()
                }
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Android ComponentCallbacks")
            override fun onLowMemory() {
                releaseInspection()
            }
        }
        callbackContext.registerComponentCallbacks(trimCallbacks)
        onDispose {
            callbackContext.unregisterComponentCallbacks(trimCallbacks)
            inspectionJob?.cancel()
        }
    }

    val inspectIarLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        releaseInspection()
        val generation = inspectionGeneration
        iarWorking = true
        iarNotice = null
        iarNoticeIsError = false
        inspectionJob = scope.launch {
            try {
                val result = runInterruptible(Dispatchers.IO) {
                    try {
                        val fileName = resolveDocumentDisplayName(ctx, uri)
                        val readLimits = LocalGridRuntime.resolveDeviceTierDefaults(ctx).iarReadLimits
                        val parsed = ctx.contentResolver.openInputStream(uri)?.use { input ->
                            inspector(input, readLimits)
                        } ?: error(ctx.getString(R.string.offline_grid_iar_open_failed))
                        Result.success(fileName to parsed)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
                if (generation != inspectionGeneration) return@launch
                result.fold(
                    onSuccess = { (fileName, parsed) ->
                        inspectedFileName = fileName
                        inspectedIar = parsed
                        selectedFolderIds = parsed.topLevelFolders().mapTo(LinkedHashSet()) { it.id }
                        iarNotice = null
                        iarNoticeIsError = false
                    },
                    onFailure = { err ->
                        iarNotice = formatIarImportError(ctx, err)
                        iarNoticeIsError = true
                    },
                )
            } finally {
                if (generation == inspectionGeneration) {
                    inspectionJob = null
                    iarWorking = false
                }
            }
        }
    }

    OfflineGridIarPanelContent(
        inspectedFileName = inspectedFileName,
        inspectedIar = inspectedIar,
        selectedFolderIds = selectedFolderIds,
        iarWorking = iarWorking,
        iarNotice = iarNotice,
        iarNoticeIsError = iarNoticeIsError,
        serverRunning = localStatus is LocalGridStatus.Hosting,
        onToggleFolder = { folderId ->
            selectedFolderIds = if (folderId in selectedFolderIds) {
                selectedFolderIds - folderId
            } else {
                selectedFolderIds + folderId
            }
        },
        onSelectAllFolders = {
            inspectedIar?.let { parsed ->
                selectedFolderIds = parsed.topLevelFolders().mapTo(LinkedHashSet()) { it.id }
            }
        },
        onSelectNoFolders = {
            selectedFolderIds = emptySet()
        },
        onInspectIarClick = {
            val _ = inspectIarLauncher.safeLaunch(
                arrayOf("application/gzip", "application/x-gzip", "application/octet-stream", "*/*"),
            ) {
                iarNotice = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable)
                iarNoticeIsError = true
            }
        },
        onImportSelectedClick = {
            val parsed = inspectedIar ?: return@OfflineGridIarPanelContent
            iarWorking = true
            iarNotice = null
            iarNoticeIsError = false
            val chosen = selectedFolderIds.takeIf { it.isNotEmpty() }
            scope.launch {
                try {
                    val result = withContext(Dispatchers.IO) {
                        try {
                            Result.success(importer(parsed, chosen))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                    result.fold(
                        onSuccess = { summary ->
                            inspectedIar = null
                            selectedFolderIds = emptySet()
                            inspectedFileName = null
                            iarNotice = ctx.getString(
                                R.string.offline_grid_iar_imported,
                                LocaleFormatters.formatInteger(summary.importedFolderCount),
                                LocaleFormatters.formatInteger(summary.importedItemCount),
                                LocaleFormatters.formatInteger(summary.importedAssetCount),
                            )
                            iarNoticeIsError = false
                        },
                        onFailure = { err ->
                            iarNotice = formatIarImportError(ctx, err)
                            iarNoticeIsError = true
                        },
                    )
                } finally {
                    iarWorking = false
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
internal fun OfflineGridIarPanelContent(
    inspectedFileName: String?,
    inspectedIar: IarInspectResult?,
    selectedFolderIds: Set<UUID>,
    iarWorking: Boolean,
    iarNotice: String?,
    onToggleFolder: (UUID) -> Unit,
    onInspectIarClick: () -> Unit,
    onImportSelectedClick: () -> Unit,
    modifier: Modifier = Modifier,
    serverRunning: Boolean = true,
    iarNoticeIsError: Boolean = false,
    onSelectAllFolders: () -> Unit = {},
    onSelectNoFolders: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    ThemedToolPanel(
        title = stringResource(R.string.dest_offline_grid_iar_title),
        subtitle = stringResource(R.string.dest_offline_grid_iar_subtitle),
        accentColor = cs.primary,
        modifier = modifier.testTag("offline_grid_iar_panel"),
    ) {
        Text(
            text = stringResource(R.string.dest_offline_grid_iar_body),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        if (!serverRunning) {
            Text(
                text = stringResource(R.string.offline_grid_iar_server_required),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("offline_grid_iar_server_required_notice"),
            )
        }
        if (iarWorking) {
            SkeletonDetail(
                contentDescription = stringResource(R.string.offline_grid_iar_working),
                modifier = Modifier.fillMaxWidth().testTag("offline_grid_iar_loading"),
            )
        }
        if (inspectedIar != null) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_grid_iar_preview_card"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    inspectedFileName?.takeIf { it.isNotBlank() }?.let { fileName ->
                        Text(
                            text = fileName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = stringResource(
                            R.string.offline_grid_iar_summary,
                            "${inspectedIar.majorVersion}.${inspectedIar.minorVersion}",
                            LocaleFormatters.formatInteger(inspectedIar.folders.size),
                            LocaleFormatters.formatInteger(inspectedIar.items.size),
                            LocaleFormatters.formatInteger(inspectedIar.assetEntryCount),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.primary,
                    )
                    inspectedIar.creatorName?.takeIf { it.isNotBlank() }?.let { creator ->
                        Text(
                            text = stringResource(R.string.offline_grid_iar_creator, creator),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                    val topFolders = remember(inspectedIar) { inspectedIar.topLevelFolders() }
                    val subtreeCounts = remember(inspectedIar) { inspectedIar.subtreeItemCounts() }
                    if (topFolders.isEmpty() && inspectedIar.items.isEmpty()) {
                        Text(
                            text = stringResource(R.string.offline_grid_iar_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    } else if (topFolders.isNotEmpty()) {
                        val selectedTopFolderCount = topFolders.count { it.id in selectedFolderIds }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.offline_grid_iar_select_folders),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = stringResource(
                                    R.string.offline_grid_iar_selected_count,
                                    LocaleFormatters.formatInteger(selectedTopFolderCount),
                                    LocaleFormatters.formatInteger(topFolders.size),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.primary,
                                modifier = Modifier.testTag("offline_grid_iar_selected_count"),
                            )
                        }
                        AdaptiveCardActionBar(
                            actions = listOf(
                                AdaptiveCardButtonAction(
                                    label = stringResource(R.string.offline_grid_iar_select_all_btn),
                                    onClick = onSelectAllFolders,
                                    enabled = !iarWorking && selectedTopFolderCount < topFolders.size,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    testTag = "offline_grid_iar_select_all_button",
                                ),
                                AdaptiveCardButtonAction(
                                    label = stringResource(R.string.offline_grid_iar_select_none_btn),
                                    onClick = onSelectNoFolders,
                                    enabled = !iarWorking && selectedTopFolderCount > 0,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    testTag = "offline_grid_iar_select_none_button",
                                ),
                            ),
                            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                            horizontalSpacing = density.listSpacing,
                            verticalSpacing = density.listSpacing,
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp)
                                .verticalScroll(rememberScrollState())
                                .testTag("offline_grid_iar_folder_list"),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            for (folder in topFolders) {
                                val checked = folder.id in selectedFolderIds
                                val itemCount = subtreeCounts[folder.id] ?: 0
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .themedAudioToggleable(
                                            drawBorder = false,
                                            value = checked,
                                            enabled = !iarWorking,
                                            role = Role.Checkbox,
                                            onValueChange = { onToggleFolder(folder.id) },
                                        )
                                        .testTag("offline_grid_iar_folder_${folder.id}"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                ) {
                                    SkinCheckboxIndicator(checked = checked, enabled = !iarWorking)
                                    Icon(
                                        imageVector = LinkpointIcons.Inventory.Folder,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = folder.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = LocaleFormatters.formatInteger(itemCount),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentCs.onSurfaceVariant,
                                        modifier = Modifier.testTag("offline_grid_iar_folder_count_${folder.id}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        val iarActions = buildList {
            add(
                AdaptiveCardButtonAction(
                    label = stringResource(R.string.offline_grid_iar_inspect_btn),
                    onClick = onInspectIarClick,
                    enabled = !iarWorking,
                    variant = if (inspectedIar == null) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                    selected = inspectedIar != null,
                    icon = LinkpointIcons.Inventory.FolderArchive,
                    testTag = "offline_grid_iar_inspect_button",
                ),
            )
            if (inspectedIar != null) {
                add(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.offline_grid_iar_import_btn),
                        onClick = onImportSelectedClick,
                        enabled = serverRunning && !iarWorking && (selectedFolderIds.isNotEmpty() || inspectedIar.folders.isEmpty()),
                        icon = LinkpointIcons.Action.UploadFile,
                        testTag = "offline_grid_iar_import_button",
                    ),
                )
            }
        }
        AdaptiveCardActionBar(
            actions = iarActions,
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
        )
        iarNotice?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = if (iarNoticeIsError) cs.error else cs.primary,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("offline_grid_iar_notice"),
            )
        }
    }
}

internal fun formatIarImportError(context: Context, error: Throwable): String {
    val serverNotRunningEx = findLocalGridServerNotRunningException(error)
    val limitEx = findIarLimitExceededException(error)
    val malformedPathEx = findIarMalformedPathException(error)
    val detail = when {
        serverNotRunningEx != null -> context.getString(R.string.offline_grid_iar_server_required)

        limitEx != null -> when (limitEx.limitType) {
            IarLimitType.MAX_ENTRIES -> context.getString(
                R.string.offline_grid_iar_limit_entries,
                LocaleFormatters.formatInteger(limitEx.limitValue.toInt()),
            )

            IarLimitType.MAX_ENTRY_BYTES -> context.getString(
                R.string.offline_grid_iar_limit_entry_size,
                Formatter.formatShortFileSize(context, limitEx.limitValue),
            )

            IarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES -> context.getString(
                R.string.offline_grid_iar_limit_total_size,
                Formatter.formatShortFileSize(context, limitEx.limitValue),
            )

            IarLimitType.MAX_FOLDERS -> context.getString(
                R.string.offline_grid_iar_limit_folders,
                LocaleFormatters.formatInteger(limitEx.limitValue.toInt()),
            )

            IarLimitType.MAX_ITEMS -> context.getString(
                R.string.offline_grid_iar_limit_items,
                LocaleFormatters.formatInteger(limitEx.limitValue.toInt()),
            )

            IarLimitType.MAX_IMPORTED_ASSET_BYTES -> context.getString(
                R.string.offline_grid_iar_limit_imported_asset_bytes,
                Formatter.formatShortFileSize(context, limitEx.limitValue),
            )

            IarLimitType.MAX_IMPORTED_ASSET_COUNT -> context.getString(
                R.string.offline_grid_iar_limit_imported_asset_count,
                LocaleFormatters.formatInteger(limitEx.limitValue.toInt()),
            )
        }

        malformedPathEx != null -> context.getString(R.string.offline_grid_iar_malformed_path)

        else -> error.toUserFacingError(
            context = context,
            fallbackResId = R.string.shell_dest_unknown_error,
            logTag = "LocalGridIar",
        )
    }
    return context.getString(R.string.offline_grid_iar_import_failed, detail)
}

private fun findLocalGridServerNotRunningException(error: Throwable): LocalGridServerNotRunningException? {
    val visited = HashSet<Throwable>()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        if (current is LocalGridServerNotRunningException) return current
        current = current.cause
        depth++
    }
    return null
}

private fun findIarLimitExceededException(error: Throwable): IarLimitExceededException? {
    val visited = HashSet<Throwable>()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        if (current is IarLimitExceededException) return current
        current = current.cause
        depth++
    }
    return null
}

private fun findIarMalformedPathException(error: Throwable): IarMalformedPathException? {
    val visited = HashSet<Throwable>()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        if (current is IarMalformedPathException) return current
        current = current.cause
        depth++
    }
    return null
}
