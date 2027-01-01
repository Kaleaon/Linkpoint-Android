package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.GridCacheSummary
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.sim.LocalGridAccountInfo
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.viewer.CacheOperationState
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.requestFocusSafely
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Dedicated developer screen for hosting the local single-region sandbox backed by
 * [app.linkpoint.viewer.LocalGridRuntime] and [app.linkpoint.viewer.LocalGridService],
 * organized into the five canonical `OFFLINE_GRID` sub-views (`STATUS`, `ACCOUNT`, `OAR`, `ASSETS`, `CACHE`).
 */
@Composable
fun OfflineGridScreen(
    modifier: Modifier = Modifier,
    host: ViewerHost? = null,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val subViewSelections = host?.subViews?.activeSubViews?.collectAsStateWithLifecycle()?.value.orEmpty()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_OFFLINE_GRID] ?: "status"
    val localStatus by LocalGridRuntime.status.collectAsStateWithLifecycle()
    val activeGridCacheKey = host?.activeGridCacheKey?.collectAsStateWithLifecycle()?.value ?: "—"
    val activeGridLabel = host?.activeGridDisplayLabel?.collectAsStateWithLifecycle()?.value ?: activeGridCacheKey
    val sessionState = host?.session?.state?.collectAsStateWithLifecycle()?.value ?: ConnectionState.DISCONNECTED
    val isSessionConnected = sessionState != ConnectionState.DISCONNECTED
    val cacheOverview = host?.cacheOverview?.collectAsStateWithLifecycle()?.value
    val cacheOperationState = host?.cacheOperationState?.collectAsStateWithLifecycle()?.value ?: CacheOperationState.Idle
    val isCacheBusy = cacheOperationState is CacheOperationState.Running
    val customGrids = host?.customGrids?.collectAsStateWithLifecycle()?.value.orEmpty()
    val autoReconnectState = host?.autoReconnectState?.collectAsStateWithLifecycle()?.value ?: AutoReconnectState.Idle
    val statusLabel = when (val st = localStatus) {
        is LocalGridStatus.Hosting -> stringResource(R.string.shell_dest_local_grid_running, st.loginUrl)
        is LocalGridStatus.Starting -> stringResource(R.string.shell_dest_local_grid_starting)
        is LocalGridStatus.Failed -> stringResource(R.string.shell_dest_local_grid_failed, st.message)
        is LocalGridStatus.Stopped -> stringResource(R.string.shell_dest_local_grid_stopped)
    }

    var localAccounts by remember { mutableStateOf<List<LocalGridAccountInfo>>(emptyList()) }

    var oarWorking by remember { mutableStateOf(false) }
    var oarNotice by remember { mutableStateOf<String?>(null) }
    var oarPreview by remember { mutableStateOf(OfflineGridOarPreview()) }

    var scenePrims by remember { mutableStateOf<List<LocalScenePrim>>(emptyList()) }
    var assetQuery by remember { mutableStateOf("") }
    var stagedAssets by remember { mutableStateOf<List<StagedOfflineAsset>>(emptyList()) }
    var pendingClearBucket by remember { mutableStateOf<CacheBucket?>(null) }
    var confirmClearCurrentGrid by remember { mutableStateOf(false) }
    var confirmClearAllGrids by remember { mutableStateOf(false) }
    var pendingClearGrid by remember { mutableStateOf<GridCacheSummary?>(null) }

    val tierDefaults = remember(ctx) { LocalGridRuntime.resolveDeviceTierDefaults(ctx) }

    val importOarLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        oarWorking = true
        oarNotice = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val fileName = resolveDocumentDisplayName(ctx, uri)
                    val imported = ctx.contentResolver.openInputStream(uri)?.use { input ->
                        importOarFromStream(
                            context = ctx,
                            input = input,
                            limits = tierDefaults.oarReadLimits,
                        )
                    } ?: error(ctx.getString(R.string.shell_dest_oar_import_open_failed))
                    Result.success(fileName to imported)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            oarWorking = false
            result.fold(
                onSuccess = { (fileName, imported) ->
                    val updatedPrims = LocalGridRuntime.sceneObjects()
                    scenePrims = updatedPrims
                    oarPreview = OfflineGridOarPreview(
                        fileName = fileName,
                        regionName = imported.regionName?.takeIf { it.isNotBlank() } ?: LocalGridServer.REGION_NAME,
                        gridX = LocalGridServer.REGION_X,
                        gridY = LocalGridServer.REGION_Y,
                        primCount = maxOf(imported.prims.size, updatedPrims.size),
                        assetEntryCount = imported.loadedAssetCount,
                    )
                    oarNotice = formatOarImportNotice(ctx, imported)
                },
                onFailure = { err ->
                    oarNotice = formatOarImportError(ctx, err)
                },
            )
        }
    }

    val exportOarLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/gzip"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        oarWorking = true
        oarNotice = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val fileName = resolveDocumentDisplayName(ctx, uri)
                SafDocumentWriter.writeStream(
                    context = ctx,
                    uri = uri,
                    openErrorMessage = ctx.getString(R.string.shell_dest_oar_open_failed),
                ) { output ->
                    fileName to LocalGridRuntime.exportOar(output)
                }
            }
            oarWorking = false
            result.fold(
                onSuccess = { (fileName, exported) ->
                    oarPreview = oarPreview.copy(
                        fileName = fileName ?: oarPreview.fileName,
                        primCount = exported.primCount,
                    )
                    oarNotice = formatOarExportNotice(ctx, exported)
                },
                onFailure = { err ->
                    oarNotice = ctx.getString(
                        R.string.shell_dest_oar_export_failed,
                        err.toUserFacingError(
                            context = ctx,
                            fallbackResId = R.string.shell_dest_unknown_error,
                            logTag = "LocalGridOar",
                        ),
                    )
                },
            )
        }
    }

    LaunchedEffect(activeSubView, localStatus) {
        when (activeSubView) {
            "status", "account" -> {
                localAccounts = withContext(Dispatchers.IO) {
                    LocalGridRuntime.listAccounts(ctx.filesDir)
                }
            }

            "oar" -> {
                val prims = withContext(Dispatchers.IO) {
                    LocalGridRuntime.sceneObjects()
                }
                scenePrims = prims
                oarPreview = oarPreview.copy(
                    primCount = maxOf(oarPreview.primCount, prims.size),
                )
            }

            "assets" -> {
                scenePrims = withContext(Dispatchers.IO) {
                    LocalGridRuntime.sceneObjects()
                }
            }

            "cache" -> {
                host?.refreshCacheOverview()
            }
        }
    }

    val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (hasShellOverlayBottom) {
                    Modifier.padding(start = LocalLinkpointDensity.current.screenPadding, top = LocalLinkpointDensity.current.cardPadding, end = LocalLinkpointDensity.current.screenPadding)
                } else {
                    Modifier.padding(LocalLinkpointDensity.current.cardPadding)
                },
            )
            .testTag("offline_grid_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        ResponsiveLazyColumn(
            modifier = Modifier.fillMaxSize(),
            listModifier = Modifier.testTag("offline_grid_tab_$activeSubView"),
            maxWidth = 760.dp,
            contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
            applyShellOverlayBottomPadding = true,
        ) {
            when (activeSubView) {
                "account" -> {
                    item(key = "offline_grid_account") {
                        OfflineGridAccountPanel(
                            localStatus = localStatus,
                            localAccounts = localAccounts,
                            onAccountsUpdated = { localAccounts = it },
                        )
                    }
                }

                "oar" -> {
                    item(key = "offline_grid_oar") {
                        OfflineGridOarPanel(
                            oarPreview = oarPreview,
                            statusLabel = statusLabel,
                            oarWorking = oarWorking,
                            oarNotice = oarNotice,
                            onImportOarClick = { val _ = importOarLauncher.safeLaunch(arrayOf("application/gzip", "application/x-gzip", "application/octet-stream", "*/*")) { oarNotice = ctx.getString(R.string.picker_file_unavailable) } },
                            onExportOarClick = { val _ = exportOarLauncher.safeLaunch("linkpoint-local-region.oar") { oarNotice = ctx.getString(R.string.picker_file_unavailable) } },
                        )
                    }
                    item(key = "offline_grid_iar") {
                        OfflineGridIarPanel(localStatus = localStatus)
                    }
                    item(key = "offline_grid_pfs") {
                        OfflineGridPfsProjectPanel(
                            onScenePrimsUpdated = { updated ->
                                scenePrims = updated
                                oarPreview = oarPreview.copy(primCount = maxOf(oarPreview.primCount, updated.size))
                            },
                        )
                    }
                }

                "assets" -> {
                    item(key = "offline_grid_asset_upload_center") {
                        OfflineGridAssetUploadCard(
                            host = host,
                            stagedAssets = stagedAssets,
                            onStageAsset = { title, assetType ->
                                val spec = mapStagedAssetUploadSpec(assetType)
                                stagedAssets = stagedAssets + StagedOfflineAsset(
                                    id = java.util.UUID.randomUUID(),
                                    title = title,
                                    assetType = assetType,
                                    sizeBytes = spec.defaultSizeBytes,
                                )
                            },
                        )
                    }
                    item(key = "offline_grid_assets") {
                        val liveSceneCount = host?.session?.scene?.snapshot()?.size ?: 0
                        val filteredPrims = remember(scenePrims, assetQuery) {
                            val q = assetQuery.trim()
                            if (q.isEmpty()) {
                                scenePrims
                            } else {
                                scenePrims.filter { p ->
                                    p.name.contains(q, ignoreCase = true) ||
                                        p.localId.toString().contains(q)
                                }
                            }
                        }
                        ThemedToolPanel(
                            title = stringResource(R.string.dest_offline_grid_assets_title),
                            subtitle = stringResource(R.string.dest_offline_grid_assets_subtitle),
                            accentColor = cs.primary,
                        ) {
                            AdaptiveCompactEntityHeader(
                                title = {
                                    Text(
                                        text = stringResource(
                                            R.string.dest_offline_grid_assets_scene_count,
                                            maxOf(scenePrims.size, liveSceneCount),
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                },
                                trailing = {
                                    ThemedButton(
                                        onClick = { scenePrims = LocalGridRuntime.sceneObjects() },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                        variant = ThemedButtonVariant.OUTLINED,
                                    ) {
                                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(stringResource(R.string.offline_grid_assets_refresh))
                                    }
                                },
                            )
                            ThemedSearchTextField(
                                value = assetQuery,
                                onValueChange = { assetQuery = it },
                                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                                label = { Text(stringResource(R.string.offline_grid_assets_search)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("offline_grid_assets_filter"),
                            )
                            if (filteredPrims.isEmpty()) {
                                LinkpointStateBlock(
                                    kind = StateBlockKind.EMPTY,
                                    title = stringResource(R.string.dest_offline_grid_assets_title),
                                    message = stringResource(R.string.offline_grid_assets_empty),
                                    icon = LinkpointIcons.Inventory.Object,
                                    modifier = Modifier.fillMaxWidth(),
                                    scrollable = false,
                                )
                            } else {
                                filteredPrims.forEach { prim ->
                                    SafeListItem(
                                        headlineContent = { Text(prim.name, fontWeight = FontWeight.Medium) },
                                        supportingContent = {
                                            Text(
                                                text = stringResource(
                                                    R.string.world_prim_local_scale_summary,
                                                    prim.localId,
                                                    prim.x.roundToInt(),
                                                    prim.y.roundToInt(),
                                                    prim.z.roundToInt(),
                                                    prim.sx.toString(),
                                                    prim.sy.toString(),
                                                    prim.sz.toString(),
                                                ),
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                            )
                                        },
                                    )
                                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                }
                            }
                        }
                    }
                }

                "cache" -> {
                    item(key = "offline_grid_cache_sizing") {
                        OfflineGridCacheSizingCard(
                            host = host,
                            usedBytes = cacheOverview?.enforcedGlobalBytesUsed ?: 0L,
                        )
                    }
                    item(key = "offline_grid_cache") {
                        val useExternal = host?.hasExternalCacheDir == true && cacheOverview?.externalLocation == true
                        val storageLabel = stringResource(
                            if (useExternal) {
                                R.string.dest_offline_grid_cache_external
                            } else {
                                R.string.dest_offline_grid_cache_internal
                            },
                        )
                        ThemedToolPanel(
                            title = stringResource(R.string.dest_offline_grid_cache_title),
                            subtitle = stringResource(R.string.dest_offline_grid_cache_subtitle),
                            accentColor = cs.primary,
                        ) {
                            CacheOperationStatusBanner(state = cacheOperationState)
                            Text(
                                text = stringResource(R.string.dest_offline_grid_cache_location, storageLabel),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = stringResource(R.string.dest_offline_grid_cache_key, activeGridCacheKey),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            val buckets = cacheOverview?.buckets.orEmpty()
                            if (buckets.isEmpty()) {
                                LinkpointStateBlock(
                                    kind = StateBlockKind.EMPTY,
                                    title = stringResource(R.string.dest_offline_grid_cache_title),
                                    message = stringResource(R.string.dest_offline_grid_cache_subtitle),
                                    icon = LinkpointIcons.System.StorageCache,
                                    modifier = Modifier.fillMaxWidth(),
                                    scrollable = false,
                                )
                            } else {
                                buckets.forEach { stat ->
                                    SafeListItem(
                                        headlineContent = { Text(stringResource(stat.bucket.labelRes()), fontWeight = FontWeight.Medium) },
                                        supportingContent = {
                                            Text(
                                                text = pluralStringResource(
                                                    R.plurals.settings_cache_bucket_usage_entries,
                                                    stat.entryCount,
                                                    AssetCacheManager.formatBytes(stat.bytesUsed),
                                                    AssetCacheManager.formatBytes(stat.limitBytes),
                                                    stat.entryCount,
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        },
                                        trailingContent = {
                                            ThemedButton(
                                                enabled = host != null && !isCacheBusy && stat.bytesUsed > 0L,
                                                onClick = { pendingClearBucket = stat.bucket },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("offline_grid_clear_bucket_${stat.bucket.dirName}"),
                                                variant = ThemedButtonVariant.OUTLINED,
                                            ) {
                                                Text(stringResource(R.string.offline_grid_cache_clear_bucket))
                                            }
                                        },
                                    )
                                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                }
                                SharedCachePurgeActionRow(
                                    enabled = host != null && !isCacheBusy,
                                    onClearCurrentGrid = { confirmClearCurrentGrid = true },
                                    onClearAllGrids = { confirmClearAllGrids = true },
                                    clearCurrentGridTestTag = "offline_grid_clear_current_grid_button",
                                    clearAllGridsTestTag = "offline_grid_clear_all_grids_button",
                                )
                            }
                            val gridEntries = cacheOverview?.gridEntries.orEmpty()
                            if (gridEntries.isNotEmpty()) {
                                ThemedHorizontalDivider()
                                ThemedSectionTitle(
                                    title = stringResource(R.string.offline_grid_cached_grids_title),
                                    fillMaxWidth = true,
                                )
                                val totalReclaimableGridBytes = gridEntries.sumOf { it.reclaimableBytes.coerceAtLeast(0L) }
                                gridEntries.forEachIndexed { idx, entry ->
                                    val gridLabel = remember(entry.gridKey, customGrids, host) {
                                        host?.resolveGridDisplayLabel(entry.gridKey) ?: entry.gridKey
                                    }
                                    val shareRatio = computeCachedGridShareRatio(
                                        reclaimableBytes = entry.reclaimableBytes,
                                        totalReclaimableBytes = totalReclaimableGridBytes,
                                    )
                                    val barColor = when {
                                        entry.isActive -> cs.primary
                                        idx % 2 == 1 -> cs.secondary
                                        else -> cs.tertiary
                                    }
                                    SharedCachedGridRow(
                                        entry = entry,
                                        gridLabel = gridLabel,
                                        shareRatio = shareRatio,
                                        barColor = barColor,
                                        clearEnabled = host != null && !isCacheBusy && entry.reclaimableBytes > 0L,
                                        onRequestClearGrid = { pendingClearGrid = entry },
                                        rowTestTag = "offline_grid_cached_grid_row_${entry.gridKey}",
                                        activeBadgeTestTag = "offline_grid_cached_grid_active_badge_${entry.gridKey}",
                                        sizeTestTag = "offline_grid_cached_grid_size_${entry.gridKey}",
                                        preservedTestTag = "offline_grid_cached_grid_preserved_${entry.gridKey}",
                                        clearButtonTestTag = "offline_grid_clear_grid_${entry.gridKey}",
                                    )
                                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                }
                            }
                        }
                    }
                }

                else -> {
                    item(key = "offline_grid_server_hero") {
                        OfflineGridServerHeroCard(
                            localStatus = localStatus,
                            localAccounts = localAccounts,
                            onOpenAccountSetup = {
                                host?.subViews?.select(ScreenSubViewRegistry.SCREEN_OFFLINE_GRID, "account")
                            },
                        )
                    }
                    if (shouldShowOfflineGridRecoveryCard(localStatus, autoReconnectState)) {
                        item(key = "offline_grid_recovery") {
                            OfflineGridRecoveryCard(
                                localStatus = localStatus,
                                autoReconnectState = autoReconnectState,
                                onRetryNow = {
                                    if (autoReconnectState.isActive || autoReconnectState is AutoReconnectState.Exhausted) {
                                        host?.retryAutoReconnectNow()
                                    }
                                    if (localStatus is LocalGridStatus.Stopped || localStatus is LocalGridStatus.Failed) {
                                        val prefs = Prefs(ctx)
                                        applyLocalGridServiceToggle(
                                            context = ctx,
                                            prefs = prefs,
                                            run = true,
                                            shareable = prefs.localGridShareable,
                                        )
                                    }
                                },
                                onCancelRecovery = {
                                    host?.cancelAutoReconnect()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingClearBucket?.let { bucket ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.settings_cache_confirm_clear_bucket_title, stringResource(bucket.labelRes())),
            message = stringResource(R.string.settings_cache_confirm_clear_bucket_message, stringResource(bucket.labelRes())),
            confirmLabel = stringResource(R.string.settings_cache_settings_clear),
            onConfirm = {
                pendingClearBucket = null
                host?.clearCacheBucket(bucket)
            },
            onDismiss = { pendingClearBucket = null },
            confirmTestTag = "offline_grid_clear_bucket_confirm",
            dismissTestTag = "offline_grid_clear_bucket_dismiss",
        )
    }

    if (confirmClearCurrentGrid) {
        SharedClearCurrentGridDialog(
            activeGridLabel = activeGridLabel,
            reclaimableBytes = cacheOverview?.activeGridReclaimableBytes ?: 0L,
            onConfirm = {
                confirmClearCurrentGrid = false
                host?.clearAllCaches()
            },
            onDismiss = { confirmClearCurrentGrid = false },
            isSessionConnected = isSessionConnected,
            onConfirmAndRelog = {
                confirmClearCurrentGrid = false
                host?.clearCachesAndRelog(clearAllGrids = false)
            },
            confirmTestTag = "offline_grid_clear_current_grid_confirm",
            dismissTestTag = "offline_grid_clear_current_grid_dismiss",
        )
    }

    if (confirmClearAllGrids) {
        SharedClearAllGridsDialog(
            totalReclaimableBytes = cacheOverview?.clearAllReclaimableBytes ?: 0L,
            onConfirm = {
                confirmClearAllGrids = false
                host?.clearAllGridCaches()
            },
            onDismiss = { confirmClearAllGrids = false },
            isSessionConnected = isSessionConnected,
            onConfirmAndRelog = {
                confirmClearAllGrids = false
                host?.clearCachesAndRelog(clearAllGrids = true)
            },
            confirmTestTag = "offline_grid_clear_all_grids_confirm",
            dismissTestTag = "offline_grid_clear_all_grids_dismiss",
        )
    }

    pendingClearGrid?.let { target ->
        OfflineGridClearGridDialog(
            target = target,
            host = host,
            customGrids = customGrids,
            isSessionConnected = isSessionConnected,
            onConfirm = {
                pendingClearGrid = null
                host?.clearGridCache(target.gridKey)
            },
            onConfirmAndRelog = {
                pendingClearGrid = null
                host?.clearCachesAndRelog(clearAllGrids = false, targetGridKey = target.gridKey)
            },
            onDismiss = { pendingClearGrid = null },
        )
    }
}

@Composable
private fun OfflineGridAccountPanel(
    localStatus: LocalGridStatus,
    localAccounts: List<LocalGridAccountInfo>,
    onAccountsUpdated: (List<LocalGridAccountInfo>) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val lastNameFocusRequester = remember { FocusRequester() }
    val passwordFocusRequester = remember { FocusRequester() }

    var firstNameInput by remember { mutableStateOf("") }
    var lastNameInput by remember { mutableStateOf("Resident") }
    var passwordInput by remember { mutableStateOf("") }
    var resetTarget by remember { mutableStateOf<LocalGridAccountInfo?>(null) }
    var resetPasswordInput by remember { mutableStateOf("") }
    var accountNotice by remember { mutableStateOf<String?>(null) }

    fun submitCreateAccount() {
        val first = firstNameInput.trim()
        val last = lastNameInput.trim()
        if (first.isBlank() || last.isBlank()) return
        val pwd = passwordInput.ifBlank { null }
        scope.launch {
            val created = withContext(Dispatchers.IO) {
                try {
                    Result.success(LocalGridRuntime.createAccount(ctx.filesDir, first, last, pwd))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            created.fold(
                onSuccess = { acc ->
                    onAccountsUpdated(
                        withContext(Dispatchers.IO) {
                            LocalGridRuntime.listAccounts(ctx.filesDir)
                        },
                    )
                    firstNameInput = ""
                    passwordInput = ""
                    accountNotice = ctx.getString(R.string.shell_dest_account_saved, acc.fullName)
                },
                onFailure = { err ->
                    accountNotice = ctx.getString(
                        R.string.shell_dest_account_create_failed,
                        err.toUserFacingError(
                            context = ctx,
                            fallbackResId = R.string.shell_dest_invalid_input,
                            logTag = "LocalGridAccount",
                        ),
                    )
                },
            )
        }
    }

    ThemedToolPanel(
        title = stringResource(R.string.dest_offline_grid_account_title),
        subtitle = stringResource(R.string.dest_offline_grid_account_subtitle),
        accentColor = cs.primary,
    ) {
        val hosting = localStatus as? LocalGridStatus.Hosting
        Text(
            text = if (hosting != null) {
                stringResource(R.string.dest_offline_grid_account_login_url, hosting.loginUrl)
            } else {
                stringResource(R.string.dest_offline_grid_account_not_running)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (hosting != null) cs.primary else cs.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = firstNameInput,
                onValueChange = { firstNameInput = it },
                label = { Text(stringResource(R.string.offline_grid_first_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(
                    onNext = { val _ = lastNameFocusRequester.requestFocusSafely() },
                ),
                modifier = Modifier.weight(1f).testTag("offline_grid_first_name_input"),
            )
            ThemedTextField(
                value = lastNameInput,
                onValueChange = { lastNameInput = it },
                label = { Text(stringResource(R.string.offline_grid_last_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(
                    onNext = { val _ = passwordFocusRequester.requestFocusSafely() },
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(lastNameFocusRequester)
                    .testTag("offline_grid_last_name_input"),
            )
        }
        ThemedTextField(
            value = passwordInput,
            onValueChange = { passwordInput = it },
            label = { Text(stringResource(R.string.offline_grid_password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                    if (firstNameInput.isNotBlank() && lastNameInput.isNotBlank()) {
                        submitCreateAccount()
                    }
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(passwordFocusRequester)
                .testTag("offline_grid_password_input"),
        )
        ThemedButton(
            enabled = firstNameInput.isNotBlank() && lastNameInput.isNotBlank(),
            onClick = { submitCreateAccount() },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("offline_grid_create_account_button"),
        ) {
            Icon(LinkpointIcons.Avatar.AddFriend, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(stringResource(R.string.offline_grid_create_account_btn))
        }
        accountNotice?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                modifier = Modifier.linkpointPoliteStatus(),
            )
        }
        ThemedHorizontalDivider()
        if (localAccounts.isEmpty()) {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                title = stringResource(R.string.dest_offline_grid_account_title),
                message = stringResource(R.string.offline_grid_accounts_empty),
                icon = LinkpointIcons.Avatar.AddFriend,
                modifier = Modifier.fillMaxWidth(),
                scrollable = false,
            )
        } else {
            localAccounts.forEach { acc ->
                SafeListItem(
                    headlineContent = { Text(acc.fullName, fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        Text(
                            text = if (acc.hasCustomPassword) {
                                stringResource(R.string.world_dest_password_protected_id, acc.id.toString())
                            } else {
                                acc.id.toString()
                            },
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingContent = {
                        ThemedButton(
                            onClick = {
                                resetTarget = acc
                                resetPasswordInput = ""
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.System.AuthKey, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(R.string.offline_grid_reset_password_btn))
                        }
                    },
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            }
        }
        resetTarget?.let { target ->
            fun submitResetPassword() {
                if (resetPasswordInput.isBlank()) return
                val newPwd = resetPasswordInput
                scope.launch {
                    val updated = withContext(Dispatchers.IO) {
                        try {
                            Result.success(
                                LocalGridRuntime.resetPassword(
                                    ctx.filesDir,
                                    target.firstName,
                                    target.lastName,
                                    newPwd,
                                ),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                    updated.fold(
                        onSuccess = { acc ->
                            onAccountsUpdated(
                                withContext(Dispatchers.IO) {
                                    LocalGridRuntime.listAccounts(ctx.filesDir)
                                },
                            )
                            accountNotice = ctx.getString(R.string.shell_dest_password_updated, acc.fullName)
                            resetTarget = null
                            resetPasswordInput = ""
                        },
                        onFailure = { err ->
                            accountNotice = ctx.getString(
                                R.string.shell_dest_password_reset_failed,
                                err.toUserFacingError(
                                    context = ctx,
                                    fallbackResId = R.string.shell_dest_unknown_error,
                                    logTag = "LocalGridAccount",
                                ),
                            )
                        },
                    )
                }
            }
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedSectionTitle(
                        title = "${stringResource(R.string.offline_grid_reset_password_btn)}: ${target.fullName}",
                        fillMaxWidth = true,
                    )
                    ThemedTextField(
                        value = resetPasswordInput,
                        onValueChange = { resetPasswordInput = it },
                        label = { Text(stringResource(R.string.offline_grid_new_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                keyboardController?.hide()
                                focusManager.clearFocus()
                                if (resetPasswordInput.isNotBlank()) {
                                    submitResetPassword()
                                }
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("offline_grid_reset_password_input"),
                    )
                    ThemedFlowActionRow(
                        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    ) {
                        ThemedButton(
                            enabled = resetPasswordInput.isNotBlank(),
                            onClick = { submitResetPassword() },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(stringResource(R.string.offline_grid_reset_password_btn))
                        }
                        ThemedButton(
                            onClick = { resetTarget = null },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(stringResource(R.string.uri_dialog_close))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OfflineGridClearGridDialog(
    target: GridCacheSummary,
    host: ViewerHost?,
    customGrids: List<Any>,
    isSessionConnected: Boolean,
    onConfirm: () -> Unit,
    onConfirmAndRelog: () -> Unit,
    onDismiss: () -> Unit,
) {
    val targetLabel = remember(target.gridKey, customGrids, host) {
        host?.resolveGridDisplayLabel(target.gridKey) ?: target.gridKey
    }
    SharedClearGridDialog(
        target = target,
        targetLabel = targetLabel,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        isSessionConnected = isSessionConnected,
        onConfirmAndRelog = onConfirmAndRelog,
        confirmTestTag = "offline_grid_clear_grid_confirm",
        dismissTestTag = "offline_grid_clear_grid_dismiss",
    )
}
