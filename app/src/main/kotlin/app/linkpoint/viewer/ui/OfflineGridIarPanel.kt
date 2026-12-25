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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.audioToggleable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.UUID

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
        inspectionJob = scope.launch {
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
            inspectionJob = null
            iarWorking = false
            result.fold(
                onSuccess = { (fileName, parsed) ->
                    inspectedFileName = fileName
                    inspectedIar = parsed
                    selectedFolderIds = parsed.topLevelFolders().mapTo(LinkedHashSet()) { it.id }
                    iarNotice = null
                },
                onFailure = { err ->
                    iarNotice = formatIarImportError(ctx, err)
                },
            )
        }
    }

    OfflineGridIarPanelContent(
        inspectedFileName = inspectedFileName,
        inspectedIar = inspectedIar,
        selectedFolderIds = selectedFolderIds,
        iarWorking = iarWorking,
        iarNotice = iarNotice,
        serverRunning = localStatus is LocalGridStatus.Hosting,
        onToggleFolder = { folderId ->
            selectedFolderIds = if (folderId in selectedFolderIds) {
                selectedFolderIds - folderId
            } else {
                selectedFolderIds + folderId
            }
        },
        onInspectIarClick = {
            val _ = inspectIarLauncher.safeLaunch(
                arrayOf("application/gzip", "application/x-gzip", "application/octet-stream", "*/*"),
            ) {
                iarNotice = ctx.getString(R.string.picker_file_unavailable)
            }
        },
        onImportSelectedClick = {
            val parsed = inspectedIar ?: return@OfflineGridIarPanelContent
            iarWorking = true
            iarNotice = null
            val chosen = selectedFolderIds.takeIf { it.isNotEmpty() }
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    try {
                        Result.success(importer(parsed, chosen))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
                iarWorking = false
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
                    },
                    onFailure = { err ->
                        iarNotice = formatIarImportError(ctx, err)
                    },
                )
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
                        color = cs.primary,
                    )
                    inspectedIar.creatorName?.takeIf { it.isNotBlank() }?.let { creator ->
                        Text(
                            text = stringResource(R.string.offline_grid_iar_creator, creator),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    val topFolders = inspectedIar.topLevelFolders()
                    if (topFolders.isEmpty() && inspectedIar.items.isEmpty()) {
                        Text(
                            text = stringResource(R.string.offline_grid_iar_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else if (topFolders.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.offline_grid_iar_select_folders),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                        for (folder in topFolders.take(8)) {
                            val checked = folder.id in selectedFolderIds
                            val itemCount = inspectedIar.itemsInFolder(folder.id).size
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .audioToggleable(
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
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedButton(
                enabled = !iarWorking,
                onClick = onInspectIarClick,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_grid_iar_inspect_button"),
                variant = if (inspectedIar == null) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                selected = inspectedIar != null,
            ) {
                Icon(LinkpointIcons.Inventory.FolderArchive, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(density.listSpacing))
                Text(
                    text = stringResource(R.string.offline_grid_iar_inspect_btn),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (inspectedIar != null) {
                ThemedButton(
                    enabled = serverRunning && !iarWorking && (selectedFolderIds.isNotEmpty() || inspectedIar.folders.isEmpty()),
                    onClick = onImportSelectedClick,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_grid_iar_import_button"),
                ) {
                    Icon(LinkpointIcons.Action.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(density.listSpacing))
                    Text(
                        text = stringResource(R.string.offline_grid_iar_import_btn),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        iarNotice?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier.testTag("offline_grid_iar_notice"),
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
