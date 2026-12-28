package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.attachmentOccupancySnapshot
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.OutfitCategoryFolderNode
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornItemBlockedAction
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import androidx.compose.foundation.lazy.grid.items as gridItems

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
    val pendingWearableEdit by host.pendingWearableEdit.collectAsStateWithLifecycle()
    val inventoryLocked = rememberRlvaInventoryLocked(host)
    var showLayerManager by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(pendingWearableEdit) {
        if (pendingWearableEdit != null) {
            showLayerManager = false
        }
    }

    if (inventoryLocked) {
        OutfitsRlvaLockedPlaceholder(
            host = host,
            title = stringResource(R.string.settings_outfits_appearance_outfits),
            testTag = "outfits_rlva_locked",
            modifier = modifier,
        )
        return
    }

    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize(),
        maxWidth = 840.dp,
        respectLookMeasure = false,
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: inner outfits and layer manager views own scroll insets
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
            title = stringResource(R.string.settings_outfits_appearance_outfits),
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
    val loadContentsFailedMsg = stringResource(R.string.outfits_load_contents_failed)
    val updateInPlaceFallbackMsg = stringResource(R.string.outfits_update_in_place_fallback_success)
    val removeAllClothesFallbackMsg = stringResource(R.string.outfits_remove_all_clothes_fallback_success)
    val detachAllFallbackMsg = stringResource(R.string.outfits_detach_all_fallback_success)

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
                    fallbackError = ctx.getString(R.string.settings_outfits_error_load_outfit_folders),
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
                    for (folderId in toPrefetch) {
                        if (!isActive) break
                        if (
                            folderId in host.session.inventory.value.loaded ||
                            folderId in loadingOutfitIds ||
                            folderId in failedOutfitIds
                        ) {
                            continue
                        }
                        attemptedPrefetchOutfitIds = attemptedPrefetchOutfitIds + folderId
                        loadingOutfitIds = loadingOutfitIds + folderId
                        try {
                            val _ = executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                                host.session.fetchInventoryFolders(listOf(folderId))
                            }
                        } finally {
                            loadingOutfitIds = loadingOutfitIds - folderId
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
            disconnectedError = ctx.getString(R.string.settings_outfits_error_not_connected_grid),
            fallbackError = ctx.getString(R.string.bom_layer_error_rebake_unavailable),
            context = ctx,
        ) { host.session.rebakeAvatarTextures() }?.let { status = OutfitStatusMessage(it, isError = true) }
    }

    val heroHeader: @Composable () -> Unit = {
        OutfitsHeroHeaderSection(
            host = host,
            outfitsSnapshot = outfitsSnapshot,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
            canSaveInPlace = activeBaseOutfitId != null && isConnected && !savingInPlace && !isOutfitMutationBusy,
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
                                fallbackError = ctx.getString(R.string.settings_outfits_error_refresh_outfit_folders),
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
                    candidateThumbnail = runCatching { host.captureOutfitCandidateBitmap() }.getOrNull()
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
                    text = ctx.getString(R.string.settings_outfits_hero_reset_skeleton_status),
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
                                    ok.detail?.takeIf { it.isNotBlank() } ?: updateInPlaceFallbackMsg
                                },
                                isError = !res.isSuccess,
                            )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        status =
                            OutfitStatusMessage(
                                text = e.toUserFacingError(ctx, fallbackResId = R.string.world_lsl_script_editor_status_save_failed),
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
    )

    val pendingStrip = confirmStripAction
    if (pendingStrip != null) {
        val isClothes = pendingStrip == QuickStripAction.REMOVE_ALL_CLOTHES
        val canConfirmStrip = isConnected && !isOutfitMutationBusy
        ThemedDialog(
            title =
            stringResource(
                if (isClothes) {
                    R.string.outfits_remove_all_clothes_confirm_title
                } else {
                    R.string.outfits_detach_all_confirm_title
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
                                    ok.detail?.takeIf { it.isNotBlank() } ?: fallback
                                },
                                isError = !res.isSuccess,
                            )
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("quick_strip_confirm_button"),
                ) {
                    Text(
                        stringResource(
                            if (isClothes) R.string.outfits_remove_all_clothes else R.string.outfits_detach_all,
                        ),
                    )
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { confirmStripAction = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) { Text(stringResource(R.string.settings_cache_settings_cancel)) }
            },
        ) {
            if (isClothes) {
                Text(stringResource(R.string.outfits_remove_all_clothes_confirm_body))
            } else {
                val densityTokens = LocalLinkpointLook.current.densityTokens
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        stringResource(
                            if (detachAllIncludeHuds) {
                                R.string.outfits_detach_all_confirm_body_with_huds
                            } else {
                                R.string.outfits_detach_all_confirm_body
                            },
                        ),
                    )
                    ThemedCheckboxRow(
                        title = stringResource(R.string.outfits_detach_all_include_huds_label),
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
) {
    LocalOutfitsRecompositionObserver.current?.onHeroHeaderComposed()
    val syncState by host.session.appearanceSyncState.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val initialLocalProps = remember(host) { host.filterLocalAttachmentObjectProperties() }
    val localAttachmentProps by host.localAttachmentObjectProperties.collectAsStateWithLifecycle(initialValue = initialLocalProps)
    val attachmentFallbackLabel = stringResource(R.string.settings_outfits_appearance_attachment)
    val customLookFallback = stringResource(R.string.settings_outfits_hero_custom_look)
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
                pointFallbackNameFormatter = { ptLabel -> ctx.getString(R.string.world_attachment_point_fallback, ptLabel) },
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
    )
}

@Composable
private fun OutfitsSavedSubView(
    host: ViewerHost,
    outfitsSnapshot: OutfitsInventorySnapshot,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    busyOutfitId: UUID?,
    searchQuery: String,
    loading: Boolean,
    actionScope: CoroutineScope,
    expandedOutfitIds: Set<UUID>,
    loadingOutfitIds: Set<UUID>,
    failedOutfitIds: Set<UUID>,
    onExpandedOutfitIdsChange: ((Set<UUID>) -> Set<UUID>) -> Unit,
    onLoadingOutfitIdsChange: ((Set<UUID>) -> Set<UUID>) -> Unit,
    onFailedOutfitIdsChange: ((Set<UUID>) -> Set<UUID>) -> Unit,
    onEditTags: (app.linkpoint.core.model.InventoryFolder) -> Unit,
    onRename: (app.linkpoint.core.model.InventoryFolder) -> Unit,
    onDelete: (app.linkpoint.core.model.InventoryFolder) -> Unit,
    currentCategoryId: UUID?,
    breadcrumbTrail: List<OutfitCategoryFolderNode>,
    onCurrentCategoryIdRawChange: (String?) -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
    showStarterOnboardingBanner: Boolean,
    onOpenStartersSubView: () -> Unit,
    onDismissStarterBanner: () -> Unit,
    heroHeader: @Composable () -> Unit,
) {
    LocalOutfitsRecompositionObserver.current?.onSavedSubViewComposed()
    val pinnedIds by host.pinnedOutfitIds.collectAsStateWithLifecycle()
    val thumbnailRevision by host.outfitThumbnailRevision.collectAsStateWithLifecycle()
    val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
    val outfitColorsByFolder by host.outfitColorsByFolder.collectAsStateWithLifecycle()
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val tryOnHandoff by host.tryOnHandoff.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val splitSelection = LocalNonWorldSplitSelection.current
    var selectedTag by remember { mutableStateOf<OutfitTag?>(null) }
    var selectedColorArgb by rememberSaveable { mutableStateOf<Int?>(null) }
    var showColorMatcher by remember { mutableStateOf(false) }
    var changeThumbnailTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var gridViewMode by rememberSaveable { mutableStateOf(true) }
    val loadContentsFailedMsg = stringResource(R.string.outfits_load_contents_failed)

    val myOutfitsId = outfitsSnapshot.myOutfitsId
    val activeBaseOutfitId = outfitsSnapshot.activeBaseOutfitId
    val outfitFolders = outfitsSnapshot.savedOutfitFolders
    LaunchedEffect(isConnected, currentCategoryId, outfitsSnapshot.loadedOutfitCategoryFolderIds) {
        val catId = currentCategoryId ?: return@LaunchedEffect
        if (isConnected && catId !in outfitsSnapshot.loadedOutfitCategoryFolderIds) {
            val err = executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                host.session.fetchInventoryFolders(listOf(catId))
            }
            if (err != null) onStatus(OutfitStatusMessage(err, isError = true))
        }
    }
    val topLevelCategories = remember(outfitsSnapshot.outfitCategoryFolders, myOutfitsId) {
        outfitsSnapshot.directChildCategories(null)
    }
    val visibleCategories = remember(currentCategoryId, outfitsSnapshot.outfitCategoryFolders, myOutfitsId) {
        outfitsSnapshot.directChildCategories(currentCategoryId)
    }
    val availableOutfitTags = remember(outfitFolders, outfitTagsByFolder) {
        collectDistinctOutfitTags(outfitFolders.map { outfitTagsByFolder[it.id].orEmpty() })
    }
    val effectiveSelectedTag = remember(selectedTag, availableOutfitTags) {
        selectedTag?.takeIf { sel -> availableOutfitTags.any { it.matchesTag(sel) } }
    }
    val isSearchActive = searchQuery.isNotBlank() || effectiveSelectedTag != null || selectedColorArgb != null
    val filteredOutfitFolders =
        remember(
            outfitsSnapshot,
            currentCategoryId,
            isSearchActive,
            searchQuery,
            pinnedIds,
            outfitTagsByFolder,
            effectiveSelectedTag,
            outfitColorsByFolder,
            selectedColorArgb,
        ) {
            val baseFolders = selectVisibleWearableOutfits(outfitsSnapshot, currentCategoryId, isSearchActive)
            val matched = InventoryActionLogic.filterSavedOutfits(
                folders = baseFolders,
                state = host.session.inventory.value,
                query = searchQuery,
                tagsByFolderId = outfitTagsByFolder,
                selectedTag = effectiveSelectedTag,
                dominantColorsByFolderId = outfitColorsByFolder,
                targetColorArgb = selectedColorArgb,
                relativePathsByFolderId = outfitsSnapshot.outfitFolderRelativePaths,
            )
            if (selectedColorArgb != null) matched else OutfitLookbookStore.sortOutfitsWithPinnedFirst(matched, pinnedIds)
        }

    val onWearSavedOutfitItem: (InventoryItem, Boolean) -> Unit = { contentItem, replace ->
        if (!isOutfitMutationBusy && isConnected) {
            val invNow = host.session.inventory.value
            val resolvedName = invNow.resolveItem(contentItem).name.ifBlank { contentItem.name }
            onStatus(
                executeOutfitItemWearAction(
                    context = ctx,
                    itemName = resolvedName,
                    replace = replace,
                ) {
                    host.session.wearItemResult(contentItem, replace = replace)
                },
            )
        }
    }
    val onTakeOffOrDetachSavedOutfitItem: (InventoryItem) -> Unit = { contentItem ->
        if (!isOutfitMutationBusy && isConnected) {
            val itemState = InventoryActionLogic.resolveSavedOutfitItemActions(
                state = host.session.inventory.value,
                item = contentItem,
                wornWearables = host.session.wornWearables.value,
                wornAttachmentIds = host.session.wornAttachmentIds.value,
            )
            onStatus(
                executeOutfitItemTakeOffOrDetachAction(
                    context = ctx,
                    itemName = itemState.resolvedName,
                    isAttachment = itemState.isAttachment,
                ) {
                    host.session.takeOffOrDetachItemResult(contentItem)
                },
            )
        }
    }
    val onRemoveSavedOutfitItem: (InventoryItem) -> Unit = { contentItem ->
        if (!isOutfitMutationBusy && isConnected) {
            val invNow = host.session.inventory.value
            val resolvedName = invNow.resolveItem(contentItem).name.ifBlank { contentItem.name }
            actionScope.launch {
                onStatus(
                    executeOutfitItemRemoveFromOutfitAction(
                        context = ctx,
                        linkItem = contentItem,
                        isConnected = isConnected,
                        successMessage = ctx.getString(R.string.outfits_item_removed_from_outfit, resolvedName),
                        failureMessage = ctx.getString(R.string.outfits_item_remove_from_outfit_failed, resolvedName),
                        removeItem = { itemId ->
                            host.session.removeOutfitItemLinkResult(itemId, folderId = contentItem.parentId)
                        },
                    ),
                )
            }
        }
    }

    val renderSavedOutfitCard: @Composable (app.linkpoint.core.model.InventoryFolder, Boolean, Modifier) -> Unit =
        { folder, compactMode, cardModifier ->
            OutfitsSavedLookbookCardItem(
                host = host,
                outfitsSnapshot = outfitsSnapshot,
                folder = folder,
                isActiveOutfit = folder.id == activeBaseOutfitId,
                isPinned = folder.id in pinnedIds,
                isExpanded = folder.id in expandedOutfitIds,
                isLoadingContents = folder.id in loadingOutfitIds,
                isFailedContents = folder.id in failedOutfitIds,
                onRetryLoadContents = {
                    if (isConnected && folder.id !in loadingOutfitIds) {
                        onFailedOutfitIdsChange { it - folder.id }
                        onLoadingOutfitIdsChange { it + folder.id }
                        actionScope.launch {
                            try {
                                val err =
                                    executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                                        host.session.fetchInventoryFolders(listOf(folder.id))
                                    }
                                if (err != null) {
                                    onFailedOutfitIdsChange { it + folder.id }
                                    onStatus(OutfitStatusMessage(err, isError = true))
                                }
                            } finally {
                                onLoadingOutfitIdsChange { it - folder.id }
                            }
                        }
                    }
                },
                isOutfitSwapBusy = isOutfitMutationBusy,
                isThisOutfitBusy = busyOutfitId == folder.id,
                thumbnailRevision = thumbnailRevision,
                isConnected = isConnected,
                onWearItem = onWearSavedOutfitItem,
                onTakeOffOrDetachItem = onTakeOffOrDetachSavedOutfitItem,
                onRemoveItemFromOutfit = onRemoveSavedOutfitItem,
                onToggleExpand = {
                    if (splitSelection?.isSplitDetailPaneActive == true) {
                        splitSelection.selectOutfitFolder(folder.id)
                    }
                    if (folder.id in expandedOutfitIds) {
                        onExpandedOutfitIdsChange { it - folder.id }
                        onFailedOutfitIdsChange { it - folder.id }
                    } else {
                        onExpandedOutfitIdsChange { it + folder.id }
                        onFailedOutfitIdsChange { it - folder.id }
                        if (isConnected && folder.id !in outfitsSnapshot.loadedOutfitFolderIds && folder.id !in loadingOutfitIds) {
                            onLoadingOutfitIdsChange { it + folder.id }
                            actionScope.launch {
                                try {
                                    val err =
                                        executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                                            host.session.fetchInventoryFolders(listOf(folder.id))
                                        }
                                    if (err != null) {
                                        onFailedOutfitIdsChange { it + folder.id }
                                        onStatus(OutfitStatusMessage(err, isError = true))
                                    }
                                } finally {
                                    onLoadingOutfitIdsChange { it - folder.id }
                                }
                            }
                        }
                    }
                },
                onTogglePin = { val _ = host.togglePinnedOutfit(folder.id) },
                onRefreshThumbnail = { changeThumbnailTarget = folder },
                onWear = {
                    if (!isConnected || isOutfitMutationBusy) return@OutfitsSavedLookbookCardItem
                    actionScope.launch {
                        onStatus(
                            ctx.executeOutfitWearAction(folder.name, replace = true) {
                                val res = host.session.wearOutfitFolderResult(folder.id, replace = true)
                                if (res.isSuccess) {
                                    host.recordOutfitWear(folder.id, fallbackName = folder.name)
                                }
                                res
                            },
                        )
                    }
                },
                onAdd = {
                    if (!isConnected || isOutfitMutationBusy) return@OutfitsSavedLookbookCardItem
                    actionScope.launch {
                        onStatus(
                            ctx.executeOutfitWearAction(folder.name, replace = false) {
                                val res = host.session.wearOutfitFolderResult(folder.id, replace = false)
                                if (res.isSuccess) {
                                    host.recordOutfitWear(folder.id, fallbackName = folder.name)
                                }
                                res
                            },
                        )
                    }
                },
                onRemove = {
                    if (!isConnected || isOutfitMutationBusy) return@OutfitsSavedLookbookCardItem
                    actionScope.launch {
                        onStatus(
                            ctx.executeOutfitRemoveAction(
                                folderName = folder.name,
                                fallbackSuccess = ctx.getString(R.string.outfits_remove_folder_success_fallback, folder.name),
                                fallbackError = ctx.getString(R.string.outfits_remove_folder_failed_fallback, folder.name),
                            ) {
                                host.session.removeOutfitFolderResult(folder.id)
                            },
                        )
                    }
                },
                onRename = { onRename(folder) },
                onEditTags = { onEditTags(folder) },
                tags = outfitTagsByFolder[folder.id].orEmpty(),
                dominantColors = outfitColorsByFolder[folder.id].orEmpty(),
                targetColorArgb = selectedColorArgb,
                onDelete = { onDelete(folder) },
                onFindOriginalItem = { contentItem ->
                    val resolvedName = host.session.inventory.value.resolveItem(contentItem).name.ifBlank { contentItem.name }
                    host.requestInventoryReveal(contentItem.id, fallbackName = resolvedName)
                },
                onEditWearableItem = { worn ->
                    host.requestWearableEdit(worn.wearableType, worn.itemId)
                },
                compactMode = compactMode,
                folderPathSubtitle = if (isSearchActive) outfitsSnapshot.outfitFolderRelativePaths[folder.id] else null,
                modifier = cardModifier,
            )
        }

    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val effectiveMaxWidth = effectiveResponsiveMaxWidth(
        maxWidth = 840.dp,
        lookMeasure = look.measure,
        respectLookMeasure = false,
    )
    PredictiveBackContentHost(
        enabled = currentCategoryId != null,
        onBack = { onCurrentCategoryIdRawChange(outfitsSnapshot.parentCategoryFolderId(currentCategoryId)?.toString()) },
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 156.dp),
                modifier = Modifier
                    .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .testTag("outfits_content_grid"),
                contentPadding = densityTokens.screenContentPadding.withShellOverlayBottom(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                outfitsReconnectingBannerItem(isConnected)
                if (showStarterOnboardingBanner) {
                    item(key = "outfits_starter_onboarding_banner", span = { GridItemSpan(maxLineSpan) }) {
                        OutfitsStarterOnboardingBanner(
                            onChooseStarterAvatar = onOpenStartersSubView,
                            onDismiss = onDismissStarterBanner,
                        )
                    }
                }
                if (tryOnSession != null || tryOnHandoff != null) {
                    item(key = "outfits_try_on_sandbox_banner", span = { GridItemSpan(maxLineSpan) }) {
                        TryOnSandboxBannerHost(
                            host = host,
                            maxWidth = effectiveMaxWidth.takeIf { it != Dp.Unspecified } ?: 560.dp,
                        )
                    }
                }
                item(key = "outfits_header", span = { GridItemSpan(maxLineSpan) }) { heroHeader() }
                if (breadcrumbTrail.isNotEmpty()) {
                    item(key = "outfits_breadcrumb_bar", span = { GridItemSpan(maxLineSpan) }) {
                        OutfitsBreadcrumbBar(
                            breadcrumbTrail = breadcrumbTrail,
                            onNavigateRoot = { onCurrentCategoryIdRawChange(null) },
                            onNavigateUp = { onCurrentCategoryIdRawChange(outfitsSnapshot.parentCategoryFolderId(currentCategoryId)?.toString()) },
                            onNavigateToCategory = { onCurrentCategoryIdRawChange(it.toString()) },
                            testTagPrefix = "outfits",
                        )
                    }
                }
                if (topLevelCategories.isNotEmpty() && !isSearchActive) {
                    item(key = "outfits_category_quick_chips", span = { GridItemSpan(maxLineSpan) }) {
                        OutfitsCategoryQuickChipsRow(
                            topLevelCategories = topLevelCategories,
                            activeTopLevelCategoryId = breadcrumbTrail.firstOrNull()?.folder?.id,
                            onSelectRoot = { onCurrentCategoryIdRawChange(null) },
                            onSelectCategory = { onCurrentCategoryIdRawChange(it.toString()) },
                            testTagPrefix = "outfits",
                        )
                    }
                }
                if (!isSearchActive && visibleCategories.isNotEmpty()) {
                    item(key = "sec_outfit_folders", span = { GridItemSpan(maxLineSpan) }) {
                        ThemedSectionTitle(stringResource(R.string.outfits_folder_tree_folders_section, visibleCategories.size))
                    }
                    gridItems(
                        visibleCategories,
                        key = { "outfit_cat_${it.folder.id}" },
                        span = if (gridViewMode) null else { _ -> GridItemSpan(maxLineSpan) },
                    ) { catNode ->
                        OutfitCategoryFolderCard(
                            node = catNode,
                            onOpenFolder = { onCurrentCategoryIdRawChange(catNode.folder.id.toString()) },
                            testTagPrefix = "outfits",
                        )
                    }
                }
                item(key = "sec_saved_outfits", span = { GridItemSpan(maxLineSpan) }) {
                    val savedTitle = if (isSearchActive) {
                        "Saved Outfits (${filteredOutfitFolders.size}/${outfitFolders.size})"
                    } else {
                        "Saved Outfits (${filteredOutfitFolders.size})"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ThemedSectionTitle(savedTitle, modifier = Modifier.weight(1f))
                        ThemedChip(
                            label = stringResource(
                                if (gridViewMode) R.string.outfits_view_mode_list else R.string.outfits_view_mode_grid,
                            ),
                            icon = if (gridViewMode) Icons.AutoMirrored.Filled.ViewList else LinkpointIcons.Nav.TilesGrid,
                            accessibilityLabel = stringResource(R.string.outfits_view_mode_toggle_cd),
                            onClick = { gridViewMode = !gridViewMode },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_view_mode_toggle"),
                        )
                    }
                }
                item(key = "saved_outfit_color_filters", span = { GridItemSpan(maxLineSpan) }) {
                    OutfitColorSwatchFilterBar(
                        selectedColorArgb = selectedColorArgb,
                        onSelectColorArgb = { selectedColorArgb = it },
                        testTagPrefix = "outfits",
                        onMatchColorClick = { showColorMatcher = true },
                    )
                }
                if (availableOutfitTags.isNotEmpty()) {
                    item(key = "saved_outfit_tag_filters", span = { GridItemSpan(maxLineSpan) }) {
                        OutfitTagFilterChipsRow(
                            availableTags = availableOutfitTags,
                            selectedTag = effectiveSelectedTag,
                            onSelectTag = { selectedTag = it },
                            testTagPrefix = "outfits",
                        )
                    }
                }
                if (filteredOutfitFolders.isEmpty() && (isSearchActive || visibleCategories.isEmpty()) && !loading) {
                    item(key = "no_saved_outfits", span = { GridItemSpan(maxLineSpan) }) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            Text(
                                when {
                                    myOutfitsId == null -> stringResource(R.string.settings_outfits_no_my_outfits_folder)
                                    isSearchActive && outfitFolders.isNotEmpty() -> stringResource(R.string.outfits_no_matching_saved)
                                    currentCategoryId != null -> stringResource(R.string.outfits_folder_tree_empty_folder)
                                    else -> stringResource(R.string.settings_outfits_no_saved_folders)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            if (outfitFolders.isEmpty() && currentCategoryId == null) {
                                ThemedButton(
                                    onClick = onOpenStartersSubView,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("outfits_saved_choose_starter_button"),
                                ) {
                                    Text(stringResource(R.string.outfits_choose_starter_avatar))
                                }
                            }
                        }
                    }
                }
                if (gridViewMode) {
                    gridItems(filteredOutfitFolders, key = { "outfit_${it.id}" }) { folder ->
                        renderSavedOutfitCard(folder, true, Modifier.fillMaxWidth())
                    }
                } else {
                    gridItems(
                        filteredOutfitFolders,
                        key = { "outfit_${it.id}" },
                        span = { GridItemSpan(maxLineSpan) },
                    ) { folder ->
                        renderSavedOutfitCard(folder, false, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }

    OutfitCameraColorMatcherHost(
        host = host,
        visible = showColorMatcher,
        selectedColorArgb = selectedColorArgb,
        onColorSelected = { argb ->
            selectedColorArgb = argb
            showColorMatcher = false
        },
        onDismiss = { showColorMatcher = false },
    )

    val pendingThumbnail = changeThumbnailTarget
    if (pendingThumbnail != null) {
        val latestFolder =
            outfitFolders.firstOrNull { it.id == pendingThumbnail.id }
                ?: host.session.inventory.value.folders[pendingThumbnail.id]
                ?: pendingThumbnail
        ChangeThumbnailSheet(
            host = host,
            target = ChangeThumbnailTarget.OutfitFolder(latestFolder),
            onDismiss = { changeThumbnailTarget = null },
            onStatusMessage = { msg, isErr ->
                onStatus(OutfitStatusMessage(msg, isError = isErr))
            },
        )
    }
}

@Composable
private fun OutfitsWornSubView(
    host: ViewerHost,
    outfitsSnapshot: OutfitsInventorySnapshot,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    searchQuery: String,
    loading: Boolean,
    onStatus: (OutfitStatusMessage) -> Unit,
    onRequestRemoveAllClothes: () -> Unit,
    onRebakeAction: () -> Unit,
    showStarterOnboardingBanner: Boolean,
    onOpenStartersSubView: () -> Unit,
    onDismissStarterBanner: () -> Unit,
    heroHeader: @Composable () -> Unit,
) {
    LocalOutfitsRecompositionObserver.current?.onWornSubViewComposed()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || host.session.rlva.canRez() }
    val rendererSelfComplexity by host.selfAvatarComplexity.collectAsStateWithLifecycle()
    val maxAvatarComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val tryOnHandoff by host.tryOnHandoff.collectAsStateWithLifecycle()
    val initialLocalProps = remember(host) { host.filterLocalAttachmentObjectProperties() }
    val localAttachmentProps by host.localAttachmentObjectProperties.collectAsStateWithLifecycle(initialValue = initialLocalProps)
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var sortWornByArc by rememberSaveable { mutableStateOf(false) }
    var attachmentsViewMode by rememberSaveable { mutableStateOf(WornAttachmentsViewMode.LIST) }
    var diagnosticsExpanded by rememberSaveable { mutableStateOf(false) }
    var actionSheetAttachmentKey by remember { mutableStateOf<String?>(null) }
    var attachPickerItem by remember { mutableStateOf<InventoryItem?>(null) }
    var attachPickerInitialFilter by remember { mutableStateOf(AttachmentPointFilter.ALL) }
    var pendingAttachConflict by remember { mutableStateOf<AttachConflictPreview?>(null) }
    var pendingDropHudTarget by remember { mutableStateOf<Pair<MergedWornAttachment, String>?>(null) }
    val attachmentFallbackLabel = stringResource(R.string.settings_outfits_appearance_attachment)

    val cofId = outfitsSnapshot.cofId
    val wornItems = outfitsSnapshot.cofItems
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
    val selfComplexity =
        remember(rendererSelfComplexity, selfAttachmentRevision, maxAvatarComplexity, localAttachmentProps, selfId) {
            host.resolveSelfAvatarComplexity(
                rendererReport = rendererSelfComplexity,
                localAttachmentProps = localAttachmentProps,
            )
        }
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
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val wornAttachments =
        remember(
            wornItems,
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
                cofItems = wornItems,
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
                pointFallbackNameFormatter = { ptLabel -> ctx.getString(R.string.world_attachment_point_fallback, ptLabel) },
            )
        }
    val totalCurrentlyWorn = wornWearablesList.size + wornAttachments.size
    val occupancySnapshot =
        remember(
            wornItems,
            outfitsSnapshot.linkTargetRevision,
            wornAttachmentIds,
            selfAttachmentRevision,
            meObj,
        ) {
            host.session.attachmentOccupancySnapshot()
        }
    val filteredWornWearables =
        remember(wornWearablesList, searchQuery) {
            InventoryActionLogic.filterWornWearables(wornWearablesList, searchQuery)
        }
    val filteredWornAttachments =
        remember(
            wornAttachments,
            searchQuery,
            attachmentFallbackLabel,
            selfAttachmentRevision,
            meObj,
            sortWornByArc,
            selfComplexity,
            activeLocaleTags,
        ) {
            val filtered = filterMergedWornAttachments(wornAttachments, searchQuery) { entry ->
                resolveMergedWornAttachmentLabel(
                    entry = entry,
                    scene = host.session.scene,
                    fallback = attachmentFallbackLabel,
                    resolveTrackedPointId = host.session::resolveAttachmentPointId,
                    ownerLocalId = meObj?.localId,
                    pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
                )
            }
            if (sortWornByArc) {
                sortMergedWornAttachmentsByArc(filtered, selfComplexity)
            } else {
                filtered
            }
        }
    val wornGroups =
        remember(filteredWornWearables, filteredWornAttachments) {
            partitionWornItems(
                wearables = filteredWornWearables,
                attachments = filteredWornAttachments,
            )
        }
    val filteredCurrentlyWornCount = filteredWornWearables.size + filteredWornAttachments.size
    val hasRemovableClothes =
        remember(wornWearablesList) {
            wornWearablesList.any { !it.isMandatoryBodyPart }
        }
    val isSearchActive = searchQuery.isNotBlank()

    val onTouchWornAttachment: (MergedWornAttachment, Long) -> Unit = { entry, localId ->
        val touched = try {
            host.session.touchObject(
                localId = localId,
                faceIndex = 0,
                position = Vec3.ZERO,
                uv = Vec3.ZERO,
                st = Vec3.ZERO,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        onStatus(
            OutfitStatusMessage(
                text = ctx.getString(
                    if (touched) {
                        R.string.outfits_worn_attachment_touched
                    } else {
                        R.string.outfits_worn_attachment_touch_failed
                    },
                    entry.name,
                ),
                isError = !touched,
            ),
        )
    }
    val onDetachWornAttachment: (MergedWornAttachment, String) -> Unit = { entry, resolvedPointName ->
        val detachId = entry.detachItemId
        val localId = entry.localId
        val res =
            when {
                entry.isTemporary && localId != null -> {
                    host.session.detachWornObjectResult(localId, resolvedPointName)
                }

                detachId != null -> {
                    val pointName =
                        resolvedPointName.ifEmpty {
                            host.session.resolveAttachmentPointName(detachId).orEmpty()
                        }
                    host.session.detachInventoryItemResult(detachId, pointName)
                }

                localId != null -> {
                    host.session.detachWornObjectResult(localId, resolvedPointName)
                }

                else -> null
            }
        if (res != null) {
            onStatus(
                OutfitStatusMessage(
                    text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                        ctx.getString(R.string.outfits_item_detached, entry.name)
                    },
                    isError = !res.isSuccess,
                ),
            )
        }
    }
    val onDropWornAttachment: (MergedWornAttachment, String) -> Unit = { entry, resolvedPointName ->
        val localId = entry.localId ?: resolveLiveWornAttachmentLocalId(
            entry = entry,
            scene = host.session.scene,
            ownerLocalId = meObj?.localId,
        )
        val detachId = entry.detachItemId
        val res =
            when {
                localId != null -> {
                    host.session.dropWornObjectResult(localId, resolvedPointName)
                }

                detachId != null -> {
                    val pointName =
                        resolvedPointName.ifEmpty {
                            host.session.resolveAttachmentPointName(detachId).orEmpty()
                        }
                    host.session.dropInventoryItemResult(detachId, pointName)
                }

                else -> null
            }
        if (res != null) {
            onStatus(
                OutfitStatusMessage(
                    text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                        ctx.getString(R.string.world_hud_status_drop_requested, entry.name)
                    },
                    isError = !res.isSuccess,
                ),
            )
        }
    }

    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val effectiveMaxWidth = effectiveResponsiveMaxWidth(
        maxWidth = 840.dp,
        lookMeasure = look.measure,
        respectLookMeasure = false,
    )
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
            modifier = Modifier
                .then(if (effectiveMaxWidth != Dp.Unspecified) Modifier.widthIn(max = effectiveMaxWidth) else Modifier)
                .fillMaxWidth()
                .fillMaxHeight()
                .testTag("outfits_content_grid"),
            contentPadding = densityTokens.screenContentPadding.withShellOverlayBottom(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            outfitsReconnectingBannerItem(isConnected)
            if (showStarterOnboardingBanner) {
                item(key = "outfits_starter_onboarding_banner", span = { GridItemSpan(maxLineSpan) }) {
                    OutfitsStarterOnboardingBanner(
                        onChooseStarterAvatar = onOpenStartersSubView,
                        onDismiss = onDismissStarterBanner,
                    )
                }
            }
            if (tryOnSession != null || tryOnHandoff != null) {
                item(key = "outfits_try_on_sandbox_banner", span = { GridItemSpan(maxLineSpan) }) {
                    TryOnSandboxBannerHost(
                        host = host,
                        maxWidth = effectiveMaxWidth.takeIf { it != Dp.Unspecified } ?: 560.dp,
                    )
                }
            }
            item(key = "outfits_header", span = { GridItemSpan(maxLineSpan) }) {
                heroHeader()
            }
            item(key = "sec_currently_worn", span = { GridItemSpan(maxLineSpan) }) {
                CurrentlyWornHeaderSection(
                    isSearchActive = isSearchActive,
                    filteredCurrentlyWornCount = filteredCurrentlyWornCount,
                    totalCurrentlyWorn = totalCurrentlyWorn,
                    wornAttachmentCount = occupancySnapshot.totalWorn,
                    maxAttachments = occupancySnapshot.maxAttachments,
                    selfComplexity = selfComplexity,
                    maxAvatarComplexity = maxAvatarComplexity,
                    sortWornByArc = sortWornByArc,
                    canSortByArc = selfComplexity != null && wornAttachments.isNotEmpty(),
                    onToggleSortByArc = { sortWornByArc = !sortWornByArc },
                    canRemoveAllClothes = isConnected && hasRemovableClothes && !isOutfitMutationBusy,
                    onRemoveAllClothes = onRequestRemoveAllClothes,
                )
            }
            if (filteredCurrentlyWornCount == 0 && !loading) {
                item(key = "no_worn_items", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        when {
                            cofId == null -> stringResource(R.string.settings_outfits_no_cof_yet)
                            isSearchActive && totalCurrentlyWorn > 0 -> stringResource(R.string.outfits_no_matching_worn)
                            else -> stringResource(R.string.settings_outfits_no_worn_items)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            item(key = "worn_group_body_shape", span = { GridItemSpan(maxLineSpan) }) {
                WornGroupPanel(
                    title = stringResource(R.string.settings_outfits_group_body_shape),
                    count = wornGroups.bodyAndShape.size,
                    testTag = "worn_group_body_shape",
                ) {
                    wornGroups.bodyAndShape.forEach { worn ->
                        val label = worn.name.ifBlank { stringResource(worn.wearableType.labelRes()) }
                        CurrentlyWornWearableRow(
                            worn = worn,
                            label = label,
                            slotLayers = wornWearables[worn.wearableType].orEmpty(),
                            isConnected = isConnected,
                            isOutfitMutationBusy = isOutfitMutationBusy,
                            onEdit = { host.requestWearableEdit(worn.wearableType, worn.itemId) },
                            onFindOriginal = { host.requestInventoryReveal(worn.itemId, fallbackName = label) },
                            onTakeOff = {
                                val res = host.session.takeOffWearableItemResult(worn.itemId)
                                onStatus(
                                    OutfitStatusMessage(
                                        text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                                            ctx.getString(R.string.outfits_item_took_off, label)
                                        },
                                        isError = !res.isSuccess,
                                    ),
                                )
                            },
                        )
                    }
                }
            }

            item(key = "worn_group_clothing_layers", span = { GridItemSpan(maxLineSpan) }) {
                WornGroupPanel(
                    title = stringResource(R.string.settings_outfits_group_clothing_layers),
                    count = wornGroups.clothingAndLayers.size,
                    testTag = "worn_group_clothing_layers",
                ) {
                    wornGroups.clothingAndLayers.forEach { worn ->
                        val label = worn.name.ifBlank { stringResource(worn.wearableType.labelRes()) }
                        CurrentlyWornWearableRow(
                            worn = worn,
                            label = label,
                            slotLayers = wornWearables[worn.wearableType].orEmpty(),
                            isConnected = isConnected,
                            isOutfitMutationBusy = isOutfitMutationBusy,
                            onEdit = { host.requestWearableEdit(worn.wearableType, worn.itemId) },
                            onFindOriginal = { host.requestInventoryReveal(worn.itemId, fallbackName = label) },
                            onTakeOff = {
                                val res = host.session.takeOffWearableItemResult(worn.itemId)
                                onStatus(
                                    OutfitStatusMessage(
                                        text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                                            ctx.getString(R.string.outfits_item_took_off, label)
                                        },
                                        isError = !res.isSuccess,
                                    ),
                                )
                            },
                        )
                    }
                }
            }

            item(key = "worn_group_attachments_huds", span = { GridItemSpan(maxLineSpan) }) {
                WornGroupPanel(
                    title = stringResource(R.string.settings_outfits_group_attachments_huds),
                    count = wornGroups.attachmentsAndHuds.size,
                    testTag = "worn_group_attachments_huds",
                    headerTrailing = {
                        WornAttachmentsModeToggle(
                            selectedMode = attachmentsViewMode,
                            onSelectMode = { attachmentsViewMode = it },
                        )
                    },
                ) {
                    if (attachmentsViewMode == WornAttachmentsViewMode.SLOTS) {
                        OutfitsWornSlotsContent(
                            host = host,
                            ctx = ctx,
                            occupancySnapshot = occupancySnapshot,
                            wornAttachments = wornAttachments,
                            canMutate = isConnected && !isOutfitMutationBusy,
                            onOpenAttachPickerForFreeSlot = { invItem ->
                                attachPickerInitialFilter = AttachmentPointFilter.FREE_ONLY
                                attachPickerItem = invItem
                            },
                            onInspectAttachmentKey = { key -> actionSheetAttachmentKey = key },
                            onStatus = onStatus,
                        )
                    } else {
                        wornGroups.attachmentsAndHuds.forEach { entry ->
                            val fallbackLabel = attachmentFallbackLabel
                            val resolvedSlotLabel =
                                remember(entry, fallbackLabel, selfAttachmentRevision, meObj, activeLocaleTags) {
                                    resolveMergedWornAttachmentLabel(
                                        entry = entry,
                                        scene = host.session.scene,
                                        fallback = fallbackLabel,
                                        resolveTrackedPointId = host.session::resolveAttachmentPointId,
                                        ownerLocalId = meObj?.localId,
                                        pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
                                    )
                                }
                            val resolvedPointId =
                                remember(entry, selfAttachmentRevision, meObj) {
                                    resolveWornAttachmentPointId(
                                        entry = entry,
                                        scene = host.session.scene,
                                        resolveTrackedPointId = host.session::resolveAttachmentPointId,
                                        ownerLocalId = meObj?.localId,
                                    )
                                }
                            val resolvedPointName =
                                remember(resolvedPointId) {
                                    if (resolvedPointId > 0) {
                                        AttachmentPoints.ALL.firstOrNull { it.first == resolvedPointId }?.second?.lowercase().orEmpty()
                                    } else {
                                        ""
                                    }
                                }
                            val matchedComplexity = remember(entry, selfComplexity) {
                                matchAttachmentComplexity(entry, selfComplexity)
                            }
                            val isHud = remember(entry, selfAttachmentRevision, meObj) {
                                isWornHudAttachment(
                                    entry = entry,
                                    scene = host.session.scene,
                                    resolveTrackedPointId = host.session::resolveAttachmentPointId,
                                    ownerLocalId = meObj?.localId,
                                )
                            }
                            val liveLocalId = remember(entry, selfAttachmentRevision, meObj) {
                                resolveLiveWornAttachmentLocalId(
                                    entry = entry,
                                    scene = host.session.scene,
                                    ownerLocalId = meObj?.localId,
                                )
                            }
                            WornAttachmentRowCard(
                                entry = entry,
                                resolvedSlotLabel = resolvedSlotLabel,
                                matchedComplexity = matchedComplexity,
                                maxAvatarComplexity = maxAvatarComplexity,
                                isHud = isHud,
                                liveLocalId = liveLocalId,
                                canTouch = isConnected && !isOutfitMutationBusy,
                                onTouch = { localId -> onTouchWornAttachment(entry, localId) },
                                canDetach = isConnected && !isOutfitMutationBusy,
                                onDetach = { onDetachWornAttachment(entry, resolvedPointName) },
                                onOpenActions = { actionSheetAttachmentKey = entry.key },
                            )
                        }
                    }
                }
            }

            item(key = "sec_appearance_diagnostics", span = { GridItemSpan(maxLineSpan) }) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.surfaceContainerLow,
                    borderColor = cs.outlineVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .audioClickable(
                                role = Role.Button,
                                onClickLabel = stringResource(if (diagnosticsExpanded) R.string.outfits_diagnostics_collapse_cd else R.string.outfits_diagnostics_expand_cd),
                            ) { diagnosticsExpanded = !diagnosticsExpanded }
                            .linkpointExpandableState(
                                expanded = diagnosticsExpanded,
                                expandedStateLabel = stringResource(R.string.a11y_state_expanded),
                                collapsedStateLabel = stringResource(R.string.a11y_state_collapsed),
                            )
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding)
                            .testTag("outfits_diagnostics_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.HealthAndSafety,
                            contentDescription = null,
                            tint = cs.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.outfits_diagnostics_section_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.outfits_diagnostics_section_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = if (diagnosticsExpanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            if (diagnosticsExpanded) {
                item(key = "bom_status", span = { GridItemSpan(maxLineSpan) }) {
                    BomWearablesStatusCard(
                        host = host,
                        wornItems = wornItems,
                        onRebake = onRebakeAction,
                        showSyncBanner = false,
                    )
                }

                item(key = "avatar_health_shortcut", span = { GridItemSpan(maxLineSpan) }) {
                    ThemedCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.HealthAndSafety,
                                contentDescription = null,
                                tint = cs.primary,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.world_avatar_health_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = cs.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.outfits_avatar_health_card_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            ThemedButton(
                                onClick = {
                                    host.requestAppNavigation(
                                        tab = "WORLD",
                                        clearMoreScreen = true,
                                        worldTool = "AVATAR_HEALTH",
                                    )
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("outfits_open_avatar_health_button"),
                            ) {
                                Text(stringResource(R.string.outfits_avatar_health_open_button))
                            }
                        }
                    }
                }
            }
        }
    }

    val activeSheetAttachment = actionSheetAttachmentKey?.let { key ->
        wornAttachments.firstOrNull { it.key == key }
    }
    if (activeSheetAttachment != null) {
        val sheetSlotLabel = remember(activeSheetAttachment, attachmentFallbackLabel, selfAttachmentRevision, meObj, activeLocaleTags) {
            resolveMergedWornAttachmentLabel(
                entry = activeSheetAttachment,
                scene = host.session.scene,
                fallback = attachmentFallbackLabel,
                resolveTrackedPointId = host.session::resolveAttachmentPointId,
                ownerLocalId = meObj?.localId,
                pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(ctx) },
            )
        }
        val sheetPointId = remember(activeSheetAttachment, selfAttachmentRevision, meObj) {
            resolveWornAttachmentPointId(
                entry = activeSheetAttachment,
                scene = host.session.scene,
                resolveTrackedPointId = host.session::resolveAttachmentPointId,
                ownerLocalId = meObj?.localId,
            )
        }
        val sheetPointName = remember(sheetPointId) {
            if (sheetPointId > 0) {
                AttachmentPoints.ALL.firstOrNull { it.first == sheetPointId }?.second?.lowercase().orEmpty()
            } else {
                ""
            }
        }
        val liveLocalId = remember(activeSheetAttachment, selfAttachmentRevision, meObj) {
            resolveLiveWornAttachmentLocalId(
                entry = activeSheetAttachment,
                scene = host.session.scene,
                ownerLocalId = meObj?.localId,
            )
        }
        val sheetIsHud = remember(activeSheetAttachment, selfAttachmentRevision, meObj) {
            isWornHudAttachment(
                entry = activeSheetAttachment,
                scene = host.session.scene,
                resolveTrackedPointId = host.session::resolveAttachmentPointId,
                ownerLocalId = meObj?.localId,
            )
        }
        // Attach-to entry is not detach-gated: same-point
        // re-attach is allowed, and the picker below gates
        // each destination point individually.
        val attachToBlockReason: String? = null
        WornAttachmentActionSheet(
            entry = activeSheetAttachment,
            slotLabel = sheetSlotLabel,
            fallbackSlotLabel = attachmentFallbackLabel,
            liveLocalId = liveLocalId,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
            rlvaAllowsRez = rlvaAllowsRez,
            attachToBlockReason = attachToBlockReason,
            onDismiss = { actionSheetAttachmentKey = null },
            onTouch = { localId ->
                actionSheetAttachmentKey = null
                onTouchWornAttachment(activeSheetAttachment, localId)
            },
            onEditInBuildStudio = { localId ->
                actionSheetAttachmentKey = null
                host.requestBuildStudioEdit(localId, BuildStudioTab.OBJECT)
            },
            onAttachTo = { invItem ->
                actionSheetAttachmentKey = null
                attachPickerInitialFilter = AttachmentPointFilter.ALL
                attachPickerItem = invItem
            },
            onFindOriginal = { revealId ->
                actionSheetAttachmentKey = null
                host.requestInventoryReveal(revealId, fallbackName = activeSheetAttachment.name)
            },
            onDrop = {
                actionSheetAttachmentKey = null
                if (sheetIsHud) {
                    pendingDropHudTarget = activeSheetAttachment to sheetPointName
                } else {
                    onDropWornAttachment(activeSheetAttachment, sheetPointName)
                }
            },
            onTakeOff = {
                actionSheetAttachmentKey = null
                onDetachWornAttachment(activeSheetAttachment, sheetPointName)
            },
        )
    }

    pendingDropHudTarget?.let { (hudEntry, hudPointName) ->
        val pendingHudLiveLocalId = remember(hudEntry, selfAttachmentRevision, meObj) {
            resolveLiveWornAttachmentLocalId(hudEntry, host.session.scene, meObj?.localId)
        }
        DropHudConfirmDialog(
            hudName = hudEntry.name,
            confirmEnabled = isConnected && !isOutfitMutationBusy && rlvaAllowsRez && !hudEntry.isTemporary && pendingHudLiveLocalId != null,
            confirmTestTag = "outfits_drop_hud_confirm",
            cancelTestTag = "outfits_drop_hud_cancel",
            onConfirm = {
                pendingDropHudTarget = null
                onDropWornAttachment(hudEntry, hudPointName)
            },
            onDismiss = { pendingDropHudTarget = null },
        )
    }

    OutfitsWornAttachPickerAndConflictHost(
        host = host,
        ctx = ctx,
        isConnected = isConnected,
        isOutfitMutationBusy = isOutfitMutationBusy,
        rlvaEnabled = rlvaEnabled,
        rlvaRestrictions = rlvaRestrictions,
        wornAttachmentIds = wornAttachmentIds,
        selfAttachmentRevision = selfAttachmentRevision,
        activeLocaleTags = activeLocaleTags,
        occupancySnapshot = occupancySnapshot,
        attachPickerItem = attachPickerItem,
        attachPickerInitialFilter = attachPickerInitialFilter,
        pendingAttachConflict = pendingAttachConflict,
        onDismissAttachPicker = { attachPickerItem = null },
        onShowAttachPickerForFreeSlot = { invItem ->
            attachPickerInitialFilter = AttachmentPointFilter.FREE_ONLY
            attachPickerItem = invItem
        },
        onSetPendingAttachConflict = { pendingAttachConflict = it },
        onStatus = onStatus,
    )
}

@Composable
private fun OutfitsAndWornFolderActionDialogs(
    host: ViewerHost,
    ctx: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    editTagsTarget: app.linkpoint.core.model.InventoryFolder?,
    onDismissEditTags: () -> Unit,
    renameTarget: app.linkpoint.core.model.InventoryFolder?,
    onDismissRename: () -> Unit,
    deleteTarget: app.linkpoint.core.model.InventoryFolder?,
    onDismissDelete: () -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
) {
    editTagsTarget?.let { target ->
        val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
        OutfitTagEditorDialog(
            outfitName = target.name,
            initialTags = outfitTagsByFolder[target.id].orEmpty(),
            onSave = { updatedTags ->
                host.saveOutfitTags(
                    folderId = target.id,
                    tags = updatedTags,
                    fallbackName = target.name,
                )
                onDismissEditTags()
            },
            onDismiss = onDismissEditTags,
        )
    }
    val pendingRename = renameTarget
    if (pendingRename != null) {
        val canConfirmRename = isConnected && !isOutfitMutationBusy
        RenameOutfitDialog(
            host = host,
            initialName = pendingRename.name,
            confirmEnabled = canConfirmRename,
            onDismiss = onDismissRename,
            onRename = { newName ->
                if (!isConnected || isOutfitMutationBusy) return@RenameOutfitDialog
                val target = pendingRename
                onDismissRename()
                scope.launch {
                    try {
                        val res = host.session.renameInventoryFolderResult(target.id, newName)
                        onStatus(
                            OutfitStatusMessage(
                                text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                                    ctx.getString(R.string.settings_outfits_status_renamed_outfit, newName)
                                },
                                isError = !res.isSuccess,
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onStatus(
                            OutfitStatusMessage(
                                text = e.toUserFacingError(ctx, fallbackResId = R.string.settings_outfits_error_rename_outfit),
                                isError = true,
                            ),
                        )
                    }
                }
            },
        )
    }

    val pendingDelete = deleteTarget
    if (pendingDelete != null) {
        val inv by host.session.inventory.collectAsStateWithLifecycle()
        val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
        val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
        val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
            inv.activeWornItemIds(
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
            )
        }
        val wornBlockerReason = remember(inv, pendingDelete.id, pendingDelete.name, activeWornItemIds) {
            inv.firstWornDescendantItem(pendingDelete.id, activeWornItemIds)?.let { worn ->
                SessionNoticeReason.AncestorContainsWornItem(
                    folderName = pendingDelete.name,
                    wornItemName = worn.name,
                    action = WornItemBlockedAction.DELETE,
                )
            }
        }
        val canConfirmDelete = isConnected && !isOutfitMutationBusy && wornBlockerReason == null
        ThemedDialog(
            title = stringResource(R.string.settings_outfits_appearance_delete, pendingDelete.name),
            onDismissRequest = onDismissDelete,
            confirmButton = {
                ThemedButton(
                    enabled = canConfirmDelete,
                    onClick = {
                        if (!isConnected || isOutfitMutationBusy) return@ThemedButton
                        val target = pendingDelete
                        val liveInv = host.session.inventory.value
                        val liveBlocker = liveInv.firstWornDescendantItem(
                            folderId = target.id,
                            activeWornItemIds = host.session.activeWornItemIds(liveInv),
                        )
                        if (liveBlocker != null) {
                            onDismissDelete()
                            onStatus(
                                OutfitStatusMessage(
                                    text = SessionNoticeReason.AncestorContainsWornItem(
                                        folderName = target.name,
                                        wornItemName = liveBlocker.name,
                                        action = WornItemBlockedAction.DELETE,
                                    ).toLocalizedMessage(ctx),
                                    isError = true,
                                ),
                            )
                            return@ThemedButton
                        }
                        onDismissDelete()
                        scope.launch {
                            try {
                                val res = host.session.deleteInventoryFolderResult(target.id)
                                if (res is OutfitActionResult.Success) {
                                    host.deleteOutfitLookbookEntry(target.id)
                                }
                                onStatus(
                                    OutfitStatusMessage(
                                        text = InventoryActionLogic.formatOutfitActionResult(ctx, res) {
                                            ctx.getString(R.string.settings_outfits_status_deleted_outfit, target.name)
                                        },
                                        isError = !res.isSuccess,
                                    ),
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                val fallback = ctx.getString(R.string.settings_outfits_error_delete_outfit, target.name)
                                onStatus(
                                    OutfitStatusMessage(
                                        text = e.toUserFacingError(ctx, fallbackMessage = fallback),
                                        isError = true,
                                    ),
                                )
                            }
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("delete_outfit_confirm"),
                ) { Text(stringResource(R.string.settings_outfits_appearance_delete_2)) }
            },
            dismissButton = {
                ThemedButton(
                    onClick = onDismissDelete,
                    variant = ThemedButtonVariant.TEXT,
                ) { Text(stringResource(R.string.settings_cache_settings_cancel)) }
            },
        ) {
            if (wornBlockerReason != null) {
                Text(
                    text = wornBlockerReason.toLocalizedMessage(),
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Text(stringResource(R.string.settings_outfits_appearance_removes_this_outfit_folder_and))
            }
        }
    }
}

@Composable
private fun CurrentlyWornHeaderSection(
    isSearchActive: Boolean,
    filteredCurrentlyWornCount: Int,
    totalCurrentlyWorn: Int,
    wornAttachmentCount: Int,
    maxAttachments: Int = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
    selfComplexity: AvatarComplexityReport?,
    maxAvatarComplexity: Int,
    sortWornByArc: Boolean,
    canSortByArc: Boolean,
    onToggleSortByArc: () -> Unit,
    canRemoveAllClothes: Boolean,
    onRemoveAllClothes: () -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val wornTitle =
        if (isSearchActive) {
            "Currently Worn ($filteredCurrentlyWornCount/$totalCurrentlyWorn)"
        } else {
            "Currently Worn ($totalCurrentlyWorn)"
        }
    Column(verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing)) {
        ThemedSectionTitle(wornTitle)
        AttachmentBudgetMeter(
            wornCount = wornAttachmentCount,
            maxCount = maxAttachments,
        )
        SelfAvatarComplexitySummaryCard(
            report = selfComplexity,
            maxAvatarComplexity = maxAvatarComplexity,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedChip(
                label = stringResource(R.string.outfits_arc_sort),
                icon = Icons.AutoMirrored.Filled.Sort,
                selected = sortWornByArc,
                enabled = canSortByArc,
                accessibilityLabel = stringResource(R.string.outfits_arc_sort_cd),
                onClick = onToggleSortByArc,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfits_sort_by_arc_chip"),
            )
            ThemedChip(
                label = stringResource(R.string.outfits_remove_all_clothes),
                icon = LinkpointIcons.Avatar.Outfit,
                enabled = canRemoveAllClothes,
                onClick = onRemoveAllClothes,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("outfits_remove_all_clothes_button"),
            )
        }
    }
}

@Composable
private fun CurrentlyWornWearableRow(
    worn: WornWearable,
    label: String,
    slotLayers: List<WornWearable>,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    onEdit: () -> Unit,
    onFindOriginal: () -> Unit,
    onTakeOff: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val editActionLabel = stringResource(R.string.social_info_edit)
    val findOriginalActionLabel = stringResource(R.string.inventory_action_find_original)
    val isRequiredBodyPart = worn.isMandatoryBodyPart
    val layerIndex = slotLayers.indexOfFirst { it.itemId == worn.itemId }
    val slotLabel = stringResource(worn.wearableType.labelRes())
    val slotSubtitle =
        when {
            isRequiredBodyPart -> stringResource(R.string.outfits_worn_required_body_part, slotLabel)

            slotLayers.size > 1 && layerIndex >= 0 ->
                stringResource(R.string.outfits_worn_layer, slotLabel, layerIndex + 1)

            else -> slotLabel
        }
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = MaterialTheme.shapes.small,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
    ) {
        AdaptiveContentActionRow(
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            content = {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = slotSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            actions = {
                ThemedEntityIconButton(
                    icon = LinkpointIcons.Action.Edit,
                    actionLabel = editActionLabel,
                    entityName = label,
                    tint = cs.primary,
                    iconSize = 18.dp,
                    onClick = onEdit,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("worn_edit_${worn.wearableType.name.lowercase()}_${worn.itemId}"),
                )
                ThemedEntityIconButton(
                    icon = LinkpointIcons.World.TargetCrosshair,
                    actionLabel = findOriginalActionLabel,
                    entityName = label,
                    iconSize = 18.dp,
                    onClick = onFindOriginal,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("worn_find_original_${worn.wearableType.name.lowercase()}_${worn.itemId}"),
                )
                ThemedChip(
                    label = stringResource(R.string.social_info_take_off),
                    icon = LinkpointIcons.Action.RemoveCircle,
                    enabled = !isRequiredBodyPart && isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel("Take Off", label),
                    onClick = onTakeOff,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("worn_takeoff_${worn.wearableType.name.lowercase()}_${worn.itemId}"),
                )
            },
        )
    }
}

internal fun launchAppearanceTabShapeSync(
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

internal fun launchAppearanceTabWearableInPlaceSave(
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
                    fallbackError = context.getString(R.string.settings_outfits_error_save_wearable),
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
                onStatus(context.getString(R.string.social_outfits_status_saved, displayNameToSave))
            } else {
                onError(context.getString(R.string.social_outfits_error_save_wearable_copy))
            }
        } finally {
            onFinished()
        }
    }
}

internal fun launchAppearanceTabWearableCopySave(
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
                    fallbackError = context.getString(R.string.settings_outfits_error_save_wearable_copy),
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
                onStatus(context.getString(R.string.social_outfits_status_saved_and_wearing, newWorn.name))
            } else {
                onError(context.getString(R.string.social_outfits_error_save_wearable_copy))
            }
        } finally {
            onFinished()
        }
    }
}

@Composable
internal fun AppearanceWearableFetchEffect(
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
