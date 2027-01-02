package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewBarWidthPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * **Outfits & Appearance Editor**:
 * - Tab 0 (`outfits` / `WORN`): **Worn** (Active Outfit Hero Card + grouped Body & Shape, Clothing & Layers, Attachments & Worn HUDs)
 * - Tab 1 (`saved` / `SAVED`): **Saved** (Active Outfit Hero Card + Saved Outfits grid/list with Wear, Add, Expand, Pin, Rename, Delete)
 * - Tab 2 (`starters` / `STARTERS`): **Starters** (Read-only Library Starter Avatars picker with category filters, search, Grid/List toggle, and one-tap Wear)
 * - Tab 3 (`appearance` / `APP`): **Appearance** (Body Shape, Skin, Hair, Eyes, worn Clothing/BoM layers, and Live 3D Preview launcher to [BodyShapeStudioSheet])
 */
@Composable
fun OutfitsAppearanceScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_OUTFITS] ?: "outfits"
    val outfitsGridModes by host.subViews.outfitsGridModes.collectAsStateWithLifecycle()
    val pendingWearableEdit by host.pendingWearableEdit.collectAsStateWithLifecycle()
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    var showLayerManager by rememberSaveable { mutableStateOf(false) }
    val splitSelection = LocalNonWorldSplitSelection.current
    val isSplitDetailPaneActive = splitSelection?.isSplitDetailPaneActive == true
    val canReportMainShellWidthPolicy = !LocalEmbeddedInFloater.current && !LocalInSplitCockpitPane.current
    val isLayerManagerActive = showLayerManager && (
        activeSubView == "outfits" ||
            activeSubView == "saved" ||
            activeSubView == "starters"
        )
    val isOutfitsGridMode = outfitsGridModes[activeSubView] ?: true
    val reportedWidthPolicy = if (inventoryLocked) {
        SubViewBarWidthPolicy.READING
    } else if (
        isLayerManagerActive ||
        ((activeSubView == "saved" || activeSubView == "starters") && isOutfitsGridMode)
    ) {
        SubViewBarWidthPolicy.WIDE_GRID
    } else {
        SubViewBarWidthPolicy.READING
    }
    if (canReportMainShellWidthPolicy) {
        DisposableEffect(host, reportedWidthPolicy) {
            host.subViews.setActiveWidthPolicy(
                ScreenSubViewRegistry.SCREEN_OUTFITS,
                reportedWidthPolicy,
            )
            onDispose {
                host.subViews.clearActiveWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS)
            }
        }
    }
    val resolvedDetailSubView = OutfitsDetailSubView.fromScreenState(
        activeSubView = activeSubView,
        showLayerManager = showLayerManager,
    )

    LaunchedEffect(splitSelection, isSplitDetailPaneActive, resolvedDetailSubView) {
        if (isSplitDetailPaneActive) {
            splitSelection.selectOutfitsSubView(resolvedDetailSubView)
        }
    }

    LaunchedEffect(pendingWearableEdit) {
        if (pendingWearableEdit != null) {
            showLayerManager = false
        }
    }

    if (inventoryLocked) {
        OutfitsRlvaLockedPlaceholder(
            host = host,
            title = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_outfits", "Outfits")),
            testTag = "outfits_rlva_locked",
            modifier = modifier,
        )
        return
    }

    val contentWidthPolicy = if (
        isLayerManagerActive ||
        activeSubView == "saved" ||
        activeSubView == "starters"
    ) {
        PanelContentWidthPolicy.WIDE_GRID
    } else {
        PanelContentWidthPolicy.READING
    }
    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize(),
        widthPolicy = contentWidthPolicy,
        contentPadding = PaddingValues(),
        contentModifier = Modifier.testTag("outfits_screen_content"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            when (activeSubView) {
                "favorites" -> FavoriteWearablesTab(host = host)

                "outfits", "saved", "starters" -> if (showLayerManager) {
                    PredictiveBackContentHost(
                        enabled = true,
                        onBack = { showLayerManager = false },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        BomLayerManagerTab(
                            host = host,
                            onBackToOutfits = { showLayerManager = false },
                        )
                    }
                } else {
                    OutfitsAndWornTab(
                        host = host,
                        subView = when (activeSubView) {
                            "saved" -> OutfitsSubViewMode.SAVED
                            "starters" -> OutfitsSubViewMode.STARTERS
                            else -> OutfitsSubViewMode.WORN
                        },
                        onOpenLayerManager = { showLayerManager = true },
                    )
                }

                else -> AppearanceEditorTab(
                    host = host,
                )
            }
        }
    }
}

@Composable
private fun OutfitsAndWornTab(
    host: ViewerHost,
    subView: OutfitsSubViewMode,
    onOpenLayerManager: () -> Unit,
) {
    LocalOutfitsRecompositionObserver.current?.onOutfitsTabComposed()
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    if (inventoryLocked) {
        OutfitsRlvaLockedPlaceholder(
            host = host,
            title = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_outfits", "Outfits")),
            testTag = "outfits_rlva_locked",
        )
        return
    }
    val outfitsSnapshot by host.session.outfitsInventorySnapshot.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var savingInPlace by remember { mutableStateOf(false) }
    var equippingStarterFolderId by remember { mutableStateOf<UUID?>(null) }
    var starterBannerDismissed by rememberSaveable { mutableStateOf(false) }
    val sessionBusyOutfitId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val busyOutfitId = equippingStarterFolderId ?: sessionBusyOutfitId
    val isOutfitMutationBusy = isSessionOutfitMutationBusy || busyOutfitId != null
    var status by remember { mutableStateOf<OutfitStatusMessage?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var currentCategoryIdRaw by rememberSaveable { mutableStateOf<String?>(null) }
    var showSaveOutfit by remember { mutableStateOf(false) }
    var candidateThumbnail by remember { mutableStateOf<Bitmap?>(null) }
    var confirmStripAction by remember { mutableStateOf<QuickStripAction?>(null) }
    var detachAllIncludeHuds by remember { mutableStateOf(false) }
    var editTagsTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var renameTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var deleteTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var saveToOutfitTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var moveFolderTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var expandedOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var loadingOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var failedOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var attemptedPrefetchOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var prefetchJob by remember { mutableStateOf<Job?>(null) }
    var prefetchInFlight by remember { mutableStateOf(false) }
    var prefetchGeneration by remember { mutableIntStateOf(0) }

    val ctx = LocalContext.current
    val cofId = outfitsSnapshot.cofId
    val myOutfitsId = outfitsSnapshot.myOutfitsId
    val activeBaseOutfitId = outfitsSnapshot.activeBaseOutfitId
    val currentCategoryId = remember(currentCategoryIdRaw, outfitsSnapshot.outfitCategoryFolders) {
        resolveEffectiveOutfitCategoryId(currentCategoryIdRaw, outfitsSnapshot)
    }
    val breadcrumbTrail = remember(currentCategoryId, outfitsSnapshot.outfitCategoryFolders, myOutfitsId) {
        outfitsSnapshot.breadcrumbTrail(currentCategoryId)
    }
    val loadContentsFailedMsg = stringResource(ViewerResourceBridge.stringResByName("outfits_load_contents_failed", "Could not load outfit contents."))
    val updateInPlaceFallbackMsg = stringResource(FeatureInventoryR.string.outfits_update_in_place_fallback_success)
    val removeAllClothesFallbackMsg = stringResource(FeatureInventoryR.string.outfits_remove_all_clothes_fallback_success)
    val detachAllFallbackMsg = stringResource(FeatureInventoryR.string.outfits_detach_all_fallback_success)

    LaunchedEffect(
        isConnected,
        cofId,
        myOutfitsId,
        outfitsSnapshot.cofLoaded,
        outfitsSnapshot.myOutfitsLoaded,
    ) {
        if (!isConnected) return@LaunchedEffect
        loading = true
        try {
            val fetchError =
                fetchOutfitScreenFolders(
                    cofId = cofId,
                    myOutfitsId = myOutfitsId,
                    loadedFolders = outfitsSnapshot.loadedFolderIds,
                    fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_error_load_outfit_folders", "Could not load outfit folders.")),
                    context = ctx,
                    fetchFolders = host.session::fetchInventoryFolders,
                )
            if (fetchError != null) status = OutfitStatusMessage(fetchError, isError = true)
        } finally {
            loading = false
        }
    }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            failedOutfitIds = emptySet()
            attemptedPrefetchOutfitIds = emptySet()
        } else {
            prefetchGeneration++
            prefetchJob?.cancel()
            prefetchJob = null
            prefetchInFlight = false
        }
    }

    LaunchedEffect(isConnected, expandedOutfitIds, outfitsSnapshot.loadedOutfitFolderIds) {
        val loadedOutfitFolders = outfitsSnapshot.loadedOutfitFolderIds
        val clearedFailed = failedOutfitIds.filter { it in loadedOutfitFolders || it !in expandedOutfitIds }
        if (clearedFailed.isNotEmpty()) {
            failedOutfitIds = failedOutfitIds - clearedFailed.toSet()
        }
        if (!isConnected) return@LaunchedEffect
        val toReload =
            selectExpandedOutfitFoldersToReload(
                expandedOutfitIds = expandedOutfitIds,
                loadedFolders = loadedOutfitFolders,
                loadingOutfitIds = loadingOutfitIds,
                failedOutfitIds = failedOutfitIds,
            )
        if (toReload.isEmpty()) return@LaunchedEffect
        loadingOutfitIds = loadingOutfitIds + toReload
        scope.launch {
            try {
                val err =
                    executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                        host.session.fetchInventoryFolders(toReload)
                    }
                if (err != null) {
                    failedOutfitIds = failedOutfitIds + toReload
                    status = OutfitStatusMessage(err, isError = true)
                }
            } finally {
                loadingOutfitIds = loadingOutfitIds - toReload.toSet()
            }
        }
    }

    LaunchedEffect(
        isConnected,
        outfitsSnapshot.myOutfitsLoaded,
        outfitsSnapshot.savedOutfitFolders,
        outfitsSnapshot.loadedOutfitFolderIds,
        attemptedPrefetchOutfitIds,
        prefetchInFlight,
    ) {
        if (!isConnected || !outfitsSnapshot.myOutfitsLoaded || prefetchInFlight) return@LaunchedEffect
        val toPrefetch =
            selectSavedOutfitFoldersToPrefetch(
                savedOutfitIds = outfitsSnapshot.savedOutfitFolders.map { it.id },
                loadedFolders = outfitsSnapshot.loadedOutfitFolderIds,
                loadingOutfitIds = loadingOutfitIds,
                failedOutfitIds = failedOutfitIds,
                attemptedPrefetchIds = attemptedPrefetchOutfitIds,
            )
        if (toPrefetch.isEmpty()) return@LaunchedEffect
        val generation = prefetchGeneration + 1
        prefetchGeneration = generation
        prefetchInFlight = true
        prefetchJob =
            scope.launch {
                try {
                    if (isActive) {
                        val loadedNow = host.session.inventory.value.loaded
                        val batchToFetch =
                            toPrefetch.filter { folderId ->
                                folderId !in loadedNow &&
                                    folderId !in loadingOutfitIds &&
                                    folderId !in failedOutfitIds
                            }
                        if (batchToFetch.isNotEmpty()) {
                            val batchSet = batchToFetch.toSet()
                            attemptedPrefetchOutfitIds = attemptedPrefetchOutfitIds + batchSet
                            loadingOutfitIds = loadingOutfitIds + batchSet
                            try {
                                val _ = executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                                    host.session.fetchInventoryFolders(batchToFetch)
                                }
                            } finally {
                                loadingOutfitIds = loadingOutfitIds - batchSet
                            }
                        }
                    }
                } finally {
                    if (prefetchGeneration == generation) {
                        prefetchJob = null
                        prefetchInFlight = false
                    }
                }
            }
    }

    val onRebakeAction: () -> Unit = {
        executeRebakeAction(
            isConnected = isConnected,
            disconnectedError = ctx.getString(FeatureInventoryR.string.settings_outfits_error_not_connected_grid),
            fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("bom_layer_error_rebake_unavailable", "Rebake unavailable")),
            context = ctx,
        ) { host.session.rebakeAvatarTextures() }?.let { status = OutfitStatusMessage(it, isError = true) }
    }

    val heroHeader: @Composable () -> Unit = {
        OutfitsHeroHeaderSection(
            host = host,
            outfitsSnapshot = outfitsSnapshot,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
            canSaveInPlace = activeBaseOutfitId != null && !outfitsSnapshot.activeBaseOutfitProtected && isConnected && !savingInPlace && !isOutfitMutationBusy,
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            loading = loading,
            status = status,
            onRefresh = {
                attemptedPrefetchOutfitIds = emptySet()
                scope.launch {
                    loading = true
                    val toRefreshExpanded = expandedOutfitIds.filter { it !in loadingOutfitIds }.toSet()
                    val categoryFolderIds = breadcrumbTrail.map { it.folder.id }.ifEmpty { listOfNotNull(currentCategoryId) }
                    failedOutfitIds = failedOutfitIds - toRefreshExpanded
                    loadingOutfitIds = loadingOutfitIds + toRefreshExpanded
                    try {
                        val fetchError =
                            fetchOutfitScreenFolders(
                                cofId = cofId,
                                myOutfitsId = myOutfitsId,
                                loadedFolders = null,
                                expandedOutfitIds = toRefreshExpanded,
                                categoryFolderIds = categoryFolderIds,
                                fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_error_refresh_outfit_folders", "Could not refresh outfit folders.")),
                                context = ctx,
                                fetchFolders = host.session::fetchInventoryFolders,
                            )
                        if (fetchError != null) {
                            failedOutfitIds = failedOutfitIds + toRefreshExpanded
                            status = OutfitStatusMessage(fetchError, isError = true)
                        }
                    } finally {
                        loadingOutfitIds = loadingOutfitIds - toRefreshExpanded
                        loading = false
                    }
                }
            },
            onSaveAs = {
                scope.launch {
                    candidateThumbnail = runCatchingCancellable { host.captureOutfitCandidateBitmap() }.getOrNull()
                    showSaveOutfit = true
                }
            },
            onDetachAll = { defaultIncludeHuds ->
                detachAllIncludeHuds = defaultIncludeHuds
                confirmStripAction = QuickStripAction.DETACH_ALL_ATTACHMENTS
            },
            onResetSkeleton = {
                host.requestAvatarSkeletonReset()
                status = OutfitStatusMessage(
                    text = ctx.getString(FeatureInventoryR.string.settings_outfits_hero_reset_skeleton_status),
                    isError = false,
                )
            },
            onSaveInPlace = {
                val targetId = activeBaseOutfitId ?: return@OutfitsHeroHeaderSection
                scope.launch {
                    savingInPlace = true
                    try {
                        val res = host.session.updateCurrentOutfitInPlace(targetId)
                        status =
                            OutfitStatusMessage(
                                text = InventoryActionLogic.formatOutfitActionResult(ctx, res) { ok ->
                                    ok.formatLocalizedDetail(ctx, updateInPlaceFallbackMsg)
                                },
                                isError = !res.isSuccess,
                            )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        status =
                            OutfitStatusMessage(
                                text = e.toUserFacingError(ctx, fallbackResId = ViewerResourceBridge.stringResByName("world_lsl_script_editor_status_save_failed", "Save failed")),
                                isError = true,
                            )
                    } finally {
                        savingInPlace = false
                    }
                }
            },
            onOpenDockedSwitcher = {
                host.requestAppNavigation(
                    tab = "WORLD",
                    clearMoreScreen = true,
                    worldTool = "OUTFITS",
                )
            },
            onOpenLayerManager = onOpenLayerManager,
            onRebake = onRebakeAction,
            onStatus = { status = it },
        )
    }

    val hasStarterOutfits =
        outfitsSnapshot.starterOutfitsRootId != null || outfitsSnapshot.starterOutfitFolders.isNotEmpty()
    val showStarterOnboardingBanner =
        outfitsSnapshot.savedOutfitFolders.isEmpty() && hasStarterOutfits && !starterBannerDismissed
    val onOpenStartersSubView: () -> Unit = {
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")
    }

    when (subView) {
        OutfitsSubViewMode.STARTERS -> OutfitsStartersSubView(
            host = host,
            outfitsSnapshot = outfitsSnapshot,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
            busyOutfitId = busyOutfitId,
            status = status,
            onStatus = { status = it },
            onWearStarter = { folder ->
                if (!isConnected || isOutfitMutationBusy) return@OutfitsStartersSubView
                equippingStarterFolderId = folder.id
                scope.launch {
                    try {
                        status = ctx.executeOutfitWearAction(folder.name, replace = true) {
                            host.session.wearOutfitFolderResult(folder.id, replace = true)
                        }
                    } finally {
                        if (equippingStarterFolderId == folder.id) {
                            equippingStarterFolderId = null
                        }
                    }
                }
            },
        )

        OutfitsSubViewMode.SAVED -> OutfitsSavedSubView(
            host = host,
            outfitsSnapshot = outfitsSnapshot,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
            busyOutfitId = busyOutfitId,
            searchQuery = searchQuery,
            loading = loading,
            actionScope = scope,
            expandedOutfitIds = expandedOutfitIds,
            loadingOutfitIds = loadingOutfitIds,
            failedOutfitIds = failedOutfitIds,
            onExpandedOutfitIdsChange = { transform -> expandedOutfitIds = transform(expandedOutfitIds) },
            onLoadingOutfitIdsChange = { transform -> loadingOutfitIds = transform(loadingOutfitIds) },
            onFailedOutfitIdsChange = { transform -> failedOutfitIds = transform(failedOutfitIds) },
            currentCategoryId = currentCategoryId,
            breadcrumbTrail = breadcrumbTrail,
            onCurrentCategoryIdRawChange = { currentCategoryIdRaw = it },
            onEditTags = { editTagsTarget = it },
            onRename = { renameTarget = it },
            onDelete = { deleteTarget = it },
            onStatus = { status = it },
            showStarterOnboardingBanner = showStarterOnboardingBanner,
            onOpenStartersSubView = onOpenStartersSubView,
            onDismissStarterBanner = { starterBannerDismissed = true },
            heroHeader = heroHeader,
            onCreateFolder = { showCreateFolderDialog = true },
            onSaveToThisOutfit = { saveToOutfitTarget = it },
            onMoveToFolder = { moveFolderTarget = it },
        )

        OutfitsSubViewMode.WORN -> OutfitsWornSubView(
            host = host,
            outfitsSnapshot = outfitsSnapshot,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
            searchQuery = searchQuery,
            loading = loading,
            onStatus = { status = it },
            onRequestRemoveAllClothes = { confirmStripAction = QuickStripAction.REMOVE_ALL_CLOTHES },
            onRebakeAction = onRebakeAction,
            showStarterOnboardingBanner = showStarterOnboardingBanner,
            onOpenStartersSubView = onOpenStartersSubView,
            onDismissStarterBanner = { starterBannerDismissed = true },
            heroHeader = heroHeader,
        )
    }

    SaveOutfitDialogHost(
        visible = showSaveOutfit,
        host = host,
        candidateThumbnail = candidateThumbnail,
        scope = scope,
        confirmEnabled = isConnected && !isOutfitMutationBusy,
        onDismiss = {
            showSaveOutfit = false
            candidateThumbnail = null
        },
        onStatus = { status = it },
    )

    OutfitsAndWornFolderActionDialogs(
        host = host,
        ctx = ctx,
        scope = scope,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        editTagsTarget = editTagsTarget,
        onDismissEditTags = { editTagsTarget = null },
        renameTarget = renameTarget,
        onDismissRename = { renameTarget = null },
        deleteTarget = deleteTarget,
        onDismissDelete = { deleteTarget = null },
        onStatus = { status = it },
        outfitsSnapshot = outfitsSnapshot,
        currentCategoryId = currentCategoryId,
        breadcrumbTrail = breadcrumbTrail,
        saveToOutfitTarget = saveToOutfitTarget,
        onDismissSaveToOutfit = { saveToOutfitTarget = null },
        showCreateFolderDialog = showCreateFolderDialog,
        onDismissCreateFolder = { showCreateFolderDialog = false },
        moveFolderTarget = moveFolderTarget,
        onDismissMoveFolder = { moveFolderTarget = null },
    )

    val pendingStrip = confirmStripAction
    if (pendingStrip != null) {
        val isClothes = pendingStrip == QuickStripAction.REMOVE_ALL_CLOTHES
        val canConfirmStrip = isConnected && !isOutfitMutationBusy
        ThemedDialog(
            title =
            stringResource(
                if (isClothes) {
                    FeatureInventoryR.string.outfits_remove_all_clothes_confirm_title
                } else {
                    FeatureInventoryR.string.outfits_detach_all_confirm_title
                },
            ),
            onDismissRequest = { confirmStripAction = null },
            confirmButton = {
                ThemedButton(
                    enabled = canConfirmStrip,
                    onClick = {
                        if (!isConnected || isOutfitMutationBusy) return@ThemedButton
                        confirmStripAction = null
                        val res =
                            if (isClothes) {
                                host.session.removeAllClothesResult()
                            } else {
                                host.session.detachAllAttachmentsResult(includeHuds = detachAllIncludeHuds)
                            }
                        val fallback = if (isClothes) removeAllClothesFallbackMsg else detachAllFallbackMsg
                        status =
                            OutfitStatusMessage(
                                text = InventoryActionLogic.formatOutfitActionResult(ctx, res) { ok ->
                                    ok.formatLocalizedDetail(ctx, fallback)
                                },
                                isError = !res.isSuccess,
                            )
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("quick_strip_confirm_button"),
                ) {
                    Text(
                        stringResource(
                            if (isClothes) FeatureInventoryR.string.outfits_remove_all_clothes else FeatureInventoryR.string.outfits_detach_all,
                        ),
                    )
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { confirmStripAction = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) { Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel"))) }
            },
        ) {
            if (isClothes) {
                Text(stringResource(FeatureInventoryR.string.outfits_remove_all_clothes_confirm_body))
            } else {
                val densityTokens = LocalLinkpointLook.current.densityTokens
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        stringResource(
                            if (detachAllIncludeHuds) {
                                FeatureInventoryR.string.outfits_detach_all_confirm_body_with_huds
                            } else {
                                FeatureInventoryR.string.outfits_detach_all_confirm_body
                            },
                        ),
                    )
                    ThemedCheckboxRow(
                        title = stringResource(FeatureInventoryR.string.outfits_detach_all_include_huds_label),
                        checked = detachAllIncludeHuds,
                        onCheckedChange = { detachAllIncludeHuds = it },
                        modifier = Modifier.testTag("outfits_detach_all_include_huds_checkbox"),
                    )
                }
            }
        }
    }
}

@Composable
private fun OutfitsHeroHeaderSection(
    host: ViewerHost,
    outfitsSnapshot: OutfitsInventorySnapshot,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    canSaveInPlace: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    loading: Boolean,
    status: OutfitStatusMessage?,
    onRefresh: () -> Unit,
    onSaveAs: () -> Unit,
    onDetachAll: (defaultIncludeHuds: Boolean) -> Unit,
    onResetSkeleton: () -> Unit,
    onSaveInPlace: () -> Unit,
    onOpenDockedSwitcher: () -> Unit,
    onOpenLayerManager: () -> Unit,
    onRebake: () -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit = {},
) {
    LocalOutfitsRecompositionObserver.current?.onHeroHeaderComposed()
    val syncState by host.session.appearanceSyncState.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val initialLocalProps = remember(host) { host.filterLocalAttachmentObjectProperties() }
    val localAttachmentProps by host.localAttachmentObjectProperties.collectAsStateWithLifecycle(initialValue = initialLocalProps)
    val attachmentFallbackLabel = stringResource(FeatureInventoryR.string.settings_outfits_appearance_attachment)
    val customLookFallback = stringResource(FeatureInventoryR.string.settings_outfits_hero_custom_look)
    val activeOutfitTitle = outfitsSnapshot.activeOutfitTitle ?: customLookFallback
    val wornWearablesList =
        remember(wornWearables) {
            wornWearables.entries
                .sortedBy { it.key.code }
                .flatMap { it.value }
        }
    val wornWearableItemIds =
        remember(wornWearablesList) {
            wornWearablesList.map { it.itemId }.toSet()
        }
    val selfId = host.session.selfId
    val meObj =
        remember(selfId, selfAttachmentRevision) {
            selfId?.let { host.session.scene.findByFullId(it) }
        }
    val selfSceneObjects =
        remember(meObj, selfAttachmentRevision) {
            meObj?.let {
                host.session.scene.bodyAttachmentsOf(it.localId) +
                    host.session.scene.wornHudCandidates(it.localId)
            }.orEmpty()
        }
    val ctx = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val wornAttachments =
        remember(
            outfitsSnapshot.cofItems,
            outfitsSnapshot.linkTargetRevision,
            wornWearableItemIds,
            wornAttachmentIds,
            selfSceneObjects,
            localAttachmentProps,
            meObj,
            attachmentFallbackLabel,
            selfAttachmentRevision,
            activeLocaleTags,
        ) {
            mergeWornAttachments(
                cofItems = outfitsSnapshot.cofItems,
                inv = host.session.inventory.value,
                wornWearableItemIds = wornWearableItemIds,
                wornAttachmentIds = wornAttachmentIds,
                sceneObjects = selfSceneObjects,
                objectProperties = localAttachmentProps,
                selfLocalId = meObj?.localId,
                attachmentFallbackLabel = attachmentFallbackLabel,
                isWearableItem = host.session::isWearableItem,
                resolveTrackedPointId = host.session::resolveAttachmentPointId,
                pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
                pointFallbackNameFormatter = { ptLabel -> ctx.getString(ViewerResourceBridge.stringResByName("world_attachment_point_fallback", "%1\$s Attachment"), ptLabel) },
            )
        }
    val totalCurrentlyWorn = wornWearablesList.size + wornAttachments.size
    val wornHudCount =
        remember(wornAttachments, selfAttachmentRevision, meObj) {
            countWornHudAttachments(
                wornAttachments = wornAttachments,
                scene = host.session.scene,
                resolveTrackedPointId = host.session::resolveAttachmentPointId,
                ownerLocalId = meObj?.localId,
            )
        }
    val hasDetachableBody =
        remember(wornAttachments, wornAttachmentIds, selfAttachmentRevision) {
            hasDetachableBodyAttachments(
                wornAttachments = wornAttachments,
                wornAttachmentIds = wornAttachmentIds,
                resolveTrackedPointId = host.session::resolveAttachmentPointId,
            )
        }
    val hasDetachableAttachments = hasDetachableBody || wornHudCount > 0
    ActiveOutfitHeroCard(
        host = host,
        activeOutfitTitle = activeOutfitTitle,
        totalCurrentlyWorn = totalCurrentlyWorn,
        wornHudCount = wornHudCount,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        hasDetachableAttachments = hasDetachableAttachments,
        canSaveInPlace = canSaveInPlace,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        loading = loading,
        status = status,
        syncState = syncState,
        onRefresh = onRefresh,
        onSaveAs = onSaveAs,
        onDetachAll = { onDetachAll(!hasDetachableBody && wornHudCount > 0) },
        onResetSkeleton = onResetSkeleton,
        onSaveInPlace = onSaveInPlace,
        onOpenDockedSwitcher = onOpenDockedSwitcher,
        onOpenLayerManager = onOpenLayerManager,
        onRebake = onRebake,
        canCopyList = totalCurrentlyWorn > 0,
        onCopyList = {
            val formatted = formatWornOutfitClipboardList(
                wearables = wornWearablesList,
                attachments = wornAttachments,
                wearableFallbackLabel = { type -> ctx.getString(type.labelRes()) },
            )
            if (formatted.itemCount == 0) {
                onStatus(
                    OutfitStatusMessage(
                        text = ctx.getString(FeatureInventoryR.string.outfits_copy_worn_list_empty),
                        isError = false,
                    ),
                )
            } else {
                val copied = copyPlainTextToClipboard(
                    context = ctx,
                    label = ctx.getString(FeatureInventoryR.string.outfits_clipboard_label_worn),
                    text = formatted.text,
                )
                onStatus(
                    if (copied) {
                        OutfitStatusMessage(
                            text = ctx.resources.getQuantityString(
                                FeatureInventoryR.plurals.outfits_copy_worn_list_status,
                                formatted.itemCount,
                                formatted.itemCount,
                            ),
                            isError = false,
                        )
                    } else {
                        OutfitStatusMessage(
                            text = ctx.getString(FeatureInventoryR.string.outfits_copy_list_failed),
                            isError = true,
                        )
                    },
                )
            }
        },
    )
}

fun launchAppearanceTabShapeSync(
    host: ViewerHost,
    context: Context,
    selfId: UUID?,
    isConnected: Boolean,
    disconnectedMessage: String,
    fallbackError: String,
    paramsToSave: ByteArray,
    itemIdToSave: UUID?,
    activeShapeAtStart: LLWearable?,
    saveAsNew: Boolean,
    newName: String?,
    saveAndSyncShapeAction: suspend (ByteArray, Boolean, String?) -> Boolean,
    onError: (String) -> Unit,
    onFinished: () -> Unit,
) {
    host.appearanceDraft.onSyncStarted(
        saveAsNew = saveAsNew,
        newShapeName = newName,
    )
    val _ = host.session.launchAppearanceSave(Dispatchers.Main.immediate) {
        try {
            val outcome =
                executeShapeSync(
                    isConnected = isConnected,
                    disconnectedError = disconnectedMessage,
                    clearSyncStatus = host.session::clearAppearanceSyncStatus,
                    currentSyncState = { host.session.appearanceSyncState.value },
                    fallbackError = fallbackError,
                    context = context,
                ) {
                    saveAndSyncShapeAction(
                        paramsToSave,
                        saveAsNew,
                        newName,
                    )
                }
            if (outcome.persisted) {
                val syncedWornShape = host.session.wornWearables.value[WearableType.SHAPE]?.lastOrNull()
                val syncedShapeItemId = syncedWornShape?.itemId ?: itemIdToSave
                val resolvedShapeName =
                    newName?.trim()?.takeIf { it.isNotEmpty() }
                        ?: syncedWornShape?.name?.takeIf { it.isNotBlank() }
                val syncedShape =
                    (
                        host.appearanceDraft.state.value.activeWearableFor(WearableType.SHAPE, syncedShapeItemId)
                            ?: activeShapeAtStart
                        )?.let { shape ->
                        if (saveAsNew) {
                            shape.asOwnedEditableCopy(
                                newName = resolvedShapeName,
                                ownerId = selfId ?: WearablePermissions.NULL_UUID,
                            )
                        } else {
                            shape
                        }
                    }
                host.appearanceDraft.onWearableSaved(
                    slot = WearableType.SHAPE,
                    savedWearable = syncedShape,
                    itemId = itemIdToSave,
                    newItemId = syncedShapeItemId,
                )
                val errMsg = outcome.errorMessage
                if (!outcome.baked && errMsg != null) {
                    onError(errMsg)
                }
            } else {
                val errMsg = outcome.errorMessage
                if (errMsg != null) {
                    onError(errMsg)
                }
                host.appearanceDraft.onSyncFinishedWithError()
            }
        } finally {
            onFinished()
        }
    }
}

fun launchAppearanceTabWearableInPlaceSave(
    host: ViewerHost,
    context: Context,
    selfId: UUID?,
    isConnected: Boolean,
    disconnectedMessage: String,
    slotToSave: WearableType,
    wearableToSave: LLWearable,
    itemIdToSave: UUID?,
    displayNameToSave: String,
    saveWearableInPlaceAction: suspend (WearableType, LLWearable, ByteArray?, UUID?) -> UUID,
    onStatus: (String) -> Unit,
    onError: (String) -> Unit,
    onFailedIntent: (FailedWearableSaveIntent?) -> Unit,
    onFinished: () -> Unit,
) {
    val _ = host.session.launchAppearanceSave(Dispatchers.Main.immediate) {
        try {
            val outcome =
                executeWearableInPlaceSave(
                    isConnected = isConnected,
                    disconnectedError = disconnectedMessage,
                    clearSyncStatus = host.session::clearAppearanceSyncStatus,
                    currentSyncState = { host.session.appearanceSyncState.value },
                    fallbackError = context.getString(FeatureInventoryR.string.settings_outfits_error_save_wearable),
                    context = context,
                ) {
                    val _ =
                        saveWearableInPlaceAction(
                            slotToSave,
                            wearableToSave,
                            null,
                            itemIdToSave,
                        )
                }
            if (outcome.saved) {
                onFailedIntent(null)
                recordAppearanceWearableSaved(
                    host = host,
                    selfId = selfId,
                    slot = slotToSave,
                    savedWearable = wearableToSave,
                    itemId = itemIdToSave,
                )
            } else {
                onFailedIntent(FailedWearableSaveIntent.InPlace(slot = slotToSave, itemId = itemIdToSave))
            }
            val errMsg = outcome.errorMessage
            if (errMsg != null) {
                onError(errMsg)
            } else if (outcome.saved) {
                onStatus(context.getString(FeatureInventoryR.string.social_outfits_status_saved, displayNameToSave))
            } else {
                onError(context.getString(FeatureInventoryR.string.social_outfits_error_save_wearable_copy))
            }
        } finally {
            onFinished()
        }
    }
}

fun launchAppearanceTabWearableCopySave(
    host: ViewerHost,
    context: Context,
    selfId: UUID?,
    isConnected: Boolean,
    disconnectedMessage: String,
    slotToCopy: WearableType,
    wearableToCopy: LLWearable,
    chosenName: String,
    itemIdToCopy: UUID?,
    saveWearableAsCopyAction: suspend (WearableType, LLWearable, String, ByteArray?, UUID?) -> WornWearable,
    onSelectNewLayer: (WearableType, UUID) -> Unit,
    onStatus: (String) -> Unit,
    onError: (String) -> Unit,
    onFailedIntent: (FailedWearableSaveIntent?) -> Unit,
    onFinished: () -> Unit,
) {
    val _ = host.session.launchAppearanceSave(Dispatchers.Main.immediate) {
        try {
            val outcome =
                executeWearableCopySave(
                    isConnected = isConnected,
                    disconnectedError = disconnectedMessage,
                    clearSyncStatus = host.session::clearAppearanceSyncStatus,
                    currentSyncState = { host.session.appearanceSyncState.value },
                    fallbackError = context.getString(FeatureInventoryR.string.settings_outfits_error_save_wearable_copy),
                    context = context,
                ) {
                    saveWearableAsCopyAction(
                        slotToCopy,
                        wearableToCopy,
                        chosenName,
                        null,
                        itemIdToCopy,
                    )
                }
            val newWorn = outcome.newWorn
            if (newWorn != null) {
                onFailedIntent(null)
                val savedCopy = wearableToCopy.asOwnedEditableCopy(
                    newName = newWorn.name,
                    ownerId = selfId ?: WearablePermissions.NULL_UUID,
                )
                onSelectNewLayer(slotToCopy, newWorn.itemId)
                recordAppearanceWearableSaved(
                    host = host,
                    selfId = selfId,
                    slot = slotToCopy,
                    savedWearable = savedCopy,
                    itemId = itemIdToCopy,
                    newItemId = newWorn.itemId,
                )
            } else if (outcome.persisted) {
                onFailedIntent(null)
            } else {
                onFailedIntent(
                    FailedWearableSaveIntent.Copy(
                        slot = slotToCopy,
                        itemId = itemIdToCopy,
                        chosenName = chosenName,
                    ),
                )
            }
            val errMsg = outcome.errorMessage
            if (errMsg != null) {
                onError(errMsg)
            } else if (newWorn != null) {
                onStatus(context.getString(FeatureInventoryR.string.social_outfits_status_saved_and_wearing, newWorn.name))
            } else {
                onError(context.getString(FeatureInventoryR.string.social_outfits_error_save_wearable_copy))
            }
        } finally {
            onFinished()
        }
    }
}

@Composable
fun AppearanceWearableFetchEffect(
    host: ViewerHost,
    selfId: UUID?,
    selectedSlot: WearableType,
    wornItemId: UUID?,
    wornAssetId: UUID?,
    layerOrder: List<UUID?>,
    loadRetryNonce: Int,
    fetchWornWearableAction: suspend (WearableType, UUID?) -> LLWearable?,
    onClearError: () -> Unit,
) {
    val ctx = LocalContext.current
    LaunchedEffect(selectedSlot, wornItemId, wornAssetId, layerOrder, loadRetryNonce) {
        val currentDraft = host.appearanceDraft.state.value
        if (BodyShapeEditorLogic.shouldSkipWearableFetch(currentDraft, selectedSlot, wornItemId)) {
            if (selectedSlot.allowsMultipleLayers) {
                val prevParams = currentDraft.previewParams
                val nextState = host.appearanceDraft.onActiveLayerSelected(
                    slot = selectedSlot,
                    itemId = wornItemId,
                    layerOrder = layerOrder,
                )
                if (!nextState.previewParams.contentEquals(prevParams)) {
                    applyShapePreviewToScene(
                        host = host,
                        selfId = selfId,
                        nextParams = nextState.previewParams,
                        authoritative = false,
                    )
                }
            }
            return@LaunchedEffect
        }
        host.appearanceDraft.onWearableLoading(selectedSlot, wornItemId)
        onClearError()
        var failureReason: String? = null
        val loaded =
            try {
                fetchWornWearableAction(selectedSlot, wornItemId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failureReason = e.toUserFacingError(ctx)
                null
            }
        if (loaded != null) {
            host.appearanceDraft.onWearableLoaded(
                slot = selectedSlot,
                wearable = loaded,
                itemId = wornItemId,
                layerOrder = if (selectedSlot.allowsMultipleLayers) layerOrder else null,
            )
        } else {
            host.appearanceDraft.onWearableLoadFailed(selectedSlot, failureReason, wornItemId)
        }
    }
}
