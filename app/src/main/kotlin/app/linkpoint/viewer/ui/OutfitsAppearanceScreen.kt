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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SaveAs
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID
import androidx.compose.foundation.lazy.grid.items as gridItems

/**
 * **Outfits & Appearance Editor**:
 * - Tab 0 (`outfits` / `WORN`): **Worn** (Active Outfit Hero Card + grouped Body & Shape, Clothing & Layers, Attachments & Worn HUDs)
 * - Tab 1 (`saved` / `SAVED`): **Saved** (Active Outfit Hero Card + Saved Outfits grid/list with Wear, Add, Expand, Pin, Rename, Delete)
 * - Tab 2 (`appearance` / `APP`): **Appearance** (Body Shape, Skin, Hair, Eyes, worn Clothing/BoM layers, and Live 3D Preview launcher to [BodyShapeStudioSheet])
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OutfitsAppearanceScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_OUTFITS] ?: "outfits"
    val pendingWearableEdit by host.pendingWearableEdit.collectAsStateWithLifecycle()
    var showLayerManager by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(pendingWearableEdit) {
        if (pendingWearableEdit != null) {
            showLayerManager = false
        }
    }

    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize(),
        maxWidth = 840.dp,
        contentPadding = PaddingValues(0.dp),
        contentModifier = Modifier.testTag("outfits_screen_content"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            when (activeSubView) {
                "outfits", "saved" -> if (showLayerManager) {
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
                        subView = if (activeSubView == "saved") OutfitsSubViewMode.SAVED else OutfitsSubViewMode.WORN,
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

private enum class OutfitsSubViewMode {
    WORN,
    SAVED,
}

private enum class QuickStripAction {
    REMOVE_ALL_CLOTHES,
    DETACH_ALL_ATTACHMENTS,
}

internal interface OutfitsRecompositionObserver {
    fun onOutfitsTabComposed() {}
    fun onHeroHeaderComposed() {}
    fun onWornSubViewComposed() {}
    fun onSavedSubViewComposed() {}
}

internal val LocalOutfitsRecompositionObserver =
    staticCompositionLocalOf<OutfitsRecompositionObserver?> { null }

@Composable
private fun OutfitsAndWornTab(
    host: ViewerHost,
    subView: OutfitsSubViewMode,
    onOpenLayerManager: () -> Unit,
) {
    LocalOutfitsRecompositionObserver.current?.onOutfitsTabComposed()
    val outfitsSnapshot by host.session.outfitsInventorySnapshot.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var savingInPlace by remember { mutableStateOf(false) }
    val busyOutfitId by host.session.activeOutfitOperationFolderId.collectAsStateWithLifecycle()
    val isSessionOutfitMutationBusy by host.session.isOutfitMutationBusy.collectAsStateWithLifecycle()
    val isOutfitMutationBusy = isSessionOutfitMutationBusy || busyOutfitId != null
    var status by remember { mutableStateOf<OutfitStatusMessage?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showSaveOutfit by remember { mutableStateOf(false) }
    var candidateThumbnail by remember { mutableStateOf<Bitmap?>(null) }
    var confirmStripAction by remember { mutableStateOf<QuickStripAction?>(null) }
    var editTagsTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var renameTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var deleteTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var expandedOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var loadingOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }
    var failedOutfitIds by remember { mutableStateOf<Set<UUID>>(emptySet()) }

    val ctx = LocalContext.current
    val cofId = outfitsSnapshot.cofId
    val myOutfitsId = outfitsSnapshot.myOutfitsId
    val activeBaseOutfitId = outfitsSnapshot.activeBaseOutfitId
    val loadContentsFailedMsg = stringResource(R.string.outfits_load_contents_failed)
    val updateInPlaceFallbackMsg = stringResource(R.string.outfits_update_in_place_fallback_success)
    val removeAllClothesFallbackMsg = stringResource(R.string.outfits_remove_all_clothes_fallback_success)
    val detachAllFallbackMsg = stringResource(R.string.outfits_detach_all_fallback_success)

    LaunchedEffect(
        cofId,
        myOutfitsId,
        outfitsSnapshot.cofLoaded,
        outfitsSnapshot.myOutfitsLoaded,
    ) {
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
                scope.launch {
                    loading = true
                    val toRefreshExpanded = expandedOutfitIds.filter { it !in loadingOutfitIds }.toSet()
                    failedOutfitIds = failedOutfitIds - toRefreshExpanded
                    loadingOutfitIds = loadingOutfitIds + toRefreshExpanded
                    try {
                        val fetchError =
                            fetchOutfitScreenFolders(
                                cofId = cofId,
                                myOutfitsId = myOutfitsId,
                                loadedFolders = null,
                                expandedOutfitIds = toRefreshExpanded,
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
            onDetachAll = { confirmStripAction = QuickStripAction.DETACH_ALL_ATTACHMENTS },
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

    if (subView == OutfitsSubViewMode.SAVED) {
        OutfitsSavedSubView(
            host = host,
            outfitsSnapshot = outfitsSnapshot,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
            busyOutfitId = busyOutfitId,
            searchQuery = searchQuery,
            loading = loading,
            expandedOutfitIds = expandedOutfitIds,
            loadingOutfitIds = loadingOutfitIds,
            failedOutfitIds = failedOutfitIds,
            onExpandedOutfitIdsChange = { expandedOutfitIds = it },
            onLoadingOutfitIdsChange = { loadingOutfitIds = it },
            onFailedOutfitIdsChange = { failedOutfitIds = it },
            onEditTags = { editTagsTarget = it },
            onRename = { renameTarget = it },
            onDelete = { deleteTarget = it },
            onStatus = { status = it },
            heroHeader = heroHeader,
        )
    } else {
        OutfitsWornSubView(
            host = host,
            outfitsSnapshot = outfitsSnapshot,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
            searchQuery = searchQuery,
            loading = loading,
            onStatus = { status = it },
            onRequestRemoveAllClothes = { confirmStripAction = QuickStripAction.REMOVE_ALL_CLOTHES },
            onRebakeAction = onRebakeAction,
            heroHeader = heroHeader,
        )
    }

    SaveOutfitDialogHost(
        visible = showSaveOutfit,
        host = host,
        candidateThumbnail = candidateThumbnail,
        scope = scope,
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
                                host.session.detachAllAttachmentsResult(includeHuds = false)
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
            Text(
                stringResource(
                    if (isClothes) {
                        R.string.outfits_remove_all_clothes_confirm_body
                    } else {
                        R.string.outfits_detach_all_confirm_body
                    },
                ),
            )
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
    onDetachAll: () -> Unit,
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
    val wornAttachments =
        remember(
            outfitsSnapshot.cofItems,
            wornWearableItemIds,
            wornAttachmentIds,
            selfSceneObjects,
            localAttachmentProps,
            meObj,
            attachmentFallbackLabel,
            selfAttachmentRevision,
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
    val hasDetachableAttachments =
        remember(wornAttachments, wornAttachmentIds, selfAttachmentRevision) {
            hasDetachableBodyAttachments(
                wornAttachments = wornAttachments,
                wornAttachmentIds = wornAttachmentIds,
                resolveTrackedPointId = host.session::resolveAttachmentPointId,
            )
        }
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
        onDetachAll = onDetachAll,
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
    expandedOutfitIds: Set<UUID>,
    loadingOutfitIds: Set<UUID>,
    failedOutfitIds: Set<UUID>,
    onExpandedOutfitIdsChange: (Set<UUID>) -> Unit,
    onLoadingOutfitIdsChange: (Set<UUID>) -> Unit,
    onFailedOutfitIdsChange: (Set<UUID>) -> Unit,
    onEditTags: (app.linkpoint.core.model.InventoryFolder) -> Unit,
    onRename: (app.linkpoint.core.model.InventoryFolder) -> Unit,
    onDelete: (app.linkpoint.core.model.InventoryFolder) -> Unit,
    onStatus: (OutfitStatusMessage) -> Unit,
    heroHeader: @Composable () -> Unit,
) {
    LocalOutfitsRecompositionObserver.current?.onSavedSubViewComposed()
    val pinnedIds by host.pinnedOutfitIds.collectAsStateWithLifecycle()
    val thumbnailRevision by host.outfitThumbnailRevision.collectAsStateWithLifecycle()
    val outfitTagsByFolder by host.outfitTagsByFolder.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val splitSelection = LocalNonWorldSplitSelection.current
    var selectedTag by remember { mutableStateOf<OutfitTag?>(null) }
    var changeThumbnailTarget by remember { mutableStateOf<app.linkpoint.core.model.InventoryFolder?>(null) }
    var gridViewMode by rememberSaveable { mutableStateOf(true) }
    val loadContentsFailedMsg = stringResource(R.string.outfits_load_contents_failed)

    val myOutfitsId = outfitsSnapshot.myOutfitsId
    val activeBaseOutfitId = outfitsSnapshot.activeBaseOutfitId
    val outfitFolders = outfitsSnapshot.savedOutfitFolders
    val availableOutfitTags = remember(outfitFolders, outfitTagsByFolder) {
        collectDistinctOutfitTags(outfitFolders.map { outfitTagsByFolder[it.id].orEmpty() })
    }
    val effectiveSelectedTag = remember(selectedTag, availableOutfitTags) {
        selectedTag?.takeIf { sel -> availableOutfitTags.any { it.matchesTag(sel) } }
    }
    val filteredOutfitFolders =
        remember(
            outfitFolders,
            outfitsSnapshot.outfitFolderItems,
            searchQuery,
            pinnedIds,
            outfitTagsByFolder,
            effectiveSelectedTag,
        ) {
            OutfitLookbookStore.sortOutfitsWithPinnedFirst(
                InventoryActionLogic.filterSavedOutfits(
                    folders = outfitFolders,
                    state = host.session.inventory.value,
                    query = searchQuery,
                    tagsByFolderId = outfitTagsByFolder,
                    selectedTag = effectiveSelectedTag,
                ),
                pinnedIds,
            )
        }
    val isSearchActive = searchQuery.isNotBlank() || effectiveSelectedTag != null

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
            scope.launch {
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
                        onExpandedOutfitIdsChange(expandedOutfitIds - folder.id)
                        onFailedOutfitIdsChange(failedOutfitIds - folder.id)
                    } else {
                        onExpandedOutfitIdsChange(expandedOutfitIds + folder.id)
                        onFailedOutfitIdsChange(failedOutfitIds - folder.id)
                        if (folder.id !in outfitsSnapshot.loadedOutfitFolderIds && folder.id !in loadingOutfitIds) {
                            onLoadingOutfitIdsChange(loadingOutfitIds + folder.id)
                            scope.launch {
                                try {
                                    val err =
                                        executeInventoryFolderFetch(loadContentsFailedMsg, context = ctx) {
                                            host.session.fetchInventoryFolders(listOf(folder.id))
                                        }
                                    if (err != null) {
                                        onFailedOutfitIdsChange(failedOutfitIds + folder.id)
                                        onStatus(OutfitStatusMessage(err, isError = true))
                                    }
                                } finally {
                                    onLoadingOutfitIdsChange(loadingOutfitIds - folder.id)
                                }
                            }
                        }
                    }
                },
                onTogglePin = { val _ = host.togglePinnedOutfit(folder.id) },
                onRefreshThumbnail = { changeThumbnailTarget = folder },
                onWear = {
                    if (!isConnected || isOutfitMutationBusy) return@OutfitsSavedLookbookCardItem
                    scope.launch {
                        onStatus(
                            ctx.executeOutfitWearAction(folder.name, replace = true) {
                                host.session.wearOutfitFolderResult(folder.id, replace = true)
                            },
                        )
                    }
                },
                onAdd = {
                    if (!isConnected || isOutfitMutationBusy) return@OutfitsSavedLookbookCardItem
                    scope.launch {
                        onStatus(
                            ctx.executeOutfitWearAction(folder.name, replace = false) {
                                host.session.wearOutfitFolderResult(folder.id, replace = false)
                            },
                        )
                    }
                },
                onRemove = {
                    if (!isConnected || isOutfitMutationBusy) return@OutfitsSavedLookbookCardItem
                    scope.launch {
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
                onDelete = { onDelete(folder) },
                onFindOriginalItem = { contentItem ->
                    val resolvedName = host.session.inventory.value.resolveItem(contentItem).name.ifBlank { contentItem.name }
                    host.requestInventoryReveal(contentItem.id, fallbackName = resolvedName)
                },
                onEditWearableItem = { worn ->
                    host.requestWearableEdit(worn.wearableType, worn.itemId)
                },
                compactMode = compactMode,
                modifier = cardModifier,
            )
        }

    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val effectiveMaxWidth = effectiveResponsiveMaxWidth(maxWidth = 840.dp, lookMeasure = look.measure)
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
            contentPadding = densityTokens.screenContentPadding,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            outfitsReconnectingBannerItem(isConnected)
            item(key = "outfits_header", span = { GridItemSpan(maxLineSpan) }) {
                heroHeader()
            }
            item(key = "sec_saved_outfits", span = { GridItemSpan(maxLineSpan) }) {
                val savedTitle =
                    if (isSearchActive) {
                        "Saved Outfits (${filteredOutfitFolders.size}/${outfitFolders.size})"
                    } else {
                        "Saved Outfits (${outfitFolders.size})"
                    }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ThemedSectionTitle(savedTitle, modifier = Modifier.weight(1f))
                    ThemedHudChip(
                        label = stringResource(
                            if (gridViewMode) R.string.outfits_view_mode_list else R.string.outfits_view_mode_grid,
                        ),
                        icon = if (gridViewMode) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                        accessibilityLabel = stringResource(R.string.outfits_view_mode_toggle_cd),
                        onClick = { gridViewMode = !gridViewMode },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_view_mode_toggle"),
                    )
                }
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
            if (filteredOutfitFolders.isEmpty() && !loading) {
                item(key = "no_saved_outfits", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        when {
                            myOutfitsId == null -> stringResource(R.string.settings_outfits_no_my_outfits_folder)
                            isSearchActive && outfitFolders.isNotEmpty() -> stringResource(R.string.outfits_no_matching_saved)
                            else -> stringResource(R.string.settings_outfits_no_saved_folders)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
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
private fun OutfitsSavedLookbookCardItem(
    host: ViewerHost,
    outfitsSnapshot: OutfitsInventorySnapshot,
    folder: app.linkpoint.core.model.InventoryFolder,
    isActiveOutfit: Boolean,
    isPinned: Boolean,
    isExpanded: Boolean,
    isLoadingContents: Boolean,
    isOutfitSwapBusy: Boolean,
    isThisOutfitBusy: Boolean,
    thumbnailRevision: Long,
    isConnected: Boolean,
    onWearItem: (InventoryItem, Boolean) -> Unit,
    onTakeOffOrDetachItem: (InventoryItem) -> Unit,
    onRemoveItemFromOutfit: (InventoryItem) -> Unit,
    onToggleExpand: () -> Unit,
    onTogglePin: () -> Unit,
    onRefreshThumbnail: () -> Unit,
    onWear: () -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onRename: () -> Unit,
    onEditTags: () -> Unit,
    tags: List<OutfitTag>,
    onDelete: () -> Unit,
    onFindOriginalItem: (InventoryItem) -> Unit,
    onEditWearableItem: (WornWearable) -> Unit,
    compactMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val wornWearables = if (isExpanded) {
        host.session.wornWearables.collectAsStateWithLifecycle().value
    } else {
        emptyMap()
    }
    val wornAttachmentIds = if (isExpanded) {
        host.session.wornAttachmentIds.collectAsStateWithLifecycle().value
    } else {
        emptySet()
    }
    val invSnapshot = remember(outfitsSnapshot) { host.session.inventory.value }
    SavedOutfitLookbookCard(
        host = host,
        inv = invSnapshot,
        folder = folder,
        isActiveOutfit = isActiveOutfit,
        isPinned = isPinned,
        isExpanded = isExpanded,
        isLoadingContents = isLoadingContents,
        isOutfitSwapBusy = isOutfitSwapBusy,
        isThisOutfitBusy = isThisOutfitBusy,
        thumbnailRevision = thumbnailRevision,
        wornWearables = wornWearables,
        wornAttachmentIds = wornAttachmentIds,
        isConnected = isConnected,
        onWearItem = onWearItem,
        onTakeOffOrDetachItem = onTakeOffOrDetachItem,
        onRemoveItemFromOutfit = onRemoveItemFromOutfit,
        onToggleExpand = onToggleExpand,
        onTogglePin = onTogglePin,
        onRefreshThumbnail = onRefreshThumbnail,
        onWear = onWear,
        onAdd = onAdd,
        onRemove = onRemove,
        onRename = onRename,
        onEditTags = onEditTags,
        tags = tags,
        onDelete = onDelete,
        onFindOriginalItem = onFindOriginalItem,
        onEditWearableItem = onEditWearableItem,
        compactMode = compactMode,
        modifier = modifier,
    )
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
    heroHeader: @Composable () -> Unit,
) {
    LocalOutfitsRecompositionObserver.current?.onWornSubViewComposed()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val selfAttachmentRevision by host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()
    val rendererSelfComplexity by host.selfAvatarComplexity.collectAsStateWithLifecycle()
    val maxAvatarComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val initialLocalProps = remember(host) { host.filterLocalAttachmentObjectProperties() }
    val localAttachmentProps by host.localAttachmentObjectProperties.collectAsStateWithLifecycle(initialValue = initialLocalProps)
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    var sortWornByArc by rememberSaveable { mutableStateOf(false) }
    var diagnosticsExpanded by rememberSaveable { mutableStateOf(false) }
    var actionSheetAttachmentKey by remember { mutableStateOf<String?>(null) }
    var attachPickerItem by remember { mutableStateOf<InventoryItem?>(null) }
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
    val wornAttachments =
        remember(
            wornItems,
            wornWearableItemIds,
            wornAttachmentIds,
            selfSceneObjects,
            localAttachmentProps,
            meObj,
            attachmentFallbackLabel,
            selfAttachmentRevision,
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
            )
        }
    val totalCurrentlyWorn = wornWearablesList.size + wornAttachments.size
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
        ) {
            val filtered = filterMergedWornAttachments(wornAttachments, searchQuery) { entry ->
                resolveMergedWornAttachmentLabel(
                    entry = entry,
                    scene = host.session.scene,
                    fallback = attachmentFallbackLabel,
                    resolveTrackedPointId = host.session::resolveAttachmentPointId,
                    ownerLocalId = meObj?.localId,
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
    val effectiveMaxWidth = effectiveResponsiveMaxWidth(maxWidth = 840.dp, lookMeasure = look.measure)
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
            contentPadding = densityTokens.screenContentPadding,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            outfitsReconnectingBannerItem(isConnected)
            item(key = "outfits_header", span = { GridItemSpan(maxLineSpan) }) {
                heroHeader()
            }
            item(key = "sec_currently_worn", span = { GridItemSpan(maxLineSpan) }) {
                CurrentlyWornHeaderSection(
                    isSearchActive = isSearchActive,
                    filteredCurrentlyWornCount = filteredCurrentlyWornCount,
                    totalCurrentlyWorn = totalCurrentlyWorn,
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
                ) {
                    wornGroups.attachmentsAndHuds.forEach { entry ->
                        val fallbackLabel = attachmentFallbackLabel
                        val resolvedSlotLabel =
                            remember(entry, fallbackLabel, selfAttachmentRevision, meObj) {
                                resolveMergedWornAttachmentLabel(
                                    entry = entry,
                                    scene = host.session.scene,
                                    fallback = fallbackLabel,
                                    resolveTrackedPointId = host.session::resolveAttachmentPointId,
                                    ownerLocalId = meObj?.localId,
                                )
                            }
                        val resolvedPointName = if (resolvedSlotLabel != fallbackLabel) resolvedSlotLabel.lowercase() else ""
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

            item(key = "sec_appearance_diagnostics", span = { GridItemSpan(maxLineSpan) }) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.surfaceContainerLow,
                    borderColor = cs.outlineVariant.copy(alpha = 0.45f),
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
                            .padding(horizontal = 12.dp, vertical = 10.dp)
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
                            imageVector = if (diagnosticsExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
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
        val sheetSlotLabel = remember(activeSheetAttachment, attachmentFallbackLabel, selfAttachmentRevision, meObj) {
            resolveMergedWornAttachmentLabel(
                entry = activeSheetAttachment,
                scene = host.session.scene,
                fallback = attachmentFallbackLabel,
                resolveTrackedPointId = host.session::resolveAttachmentPointId,
                ownerLocalId = meObj?.localId,
            )
        }
        val sheetPointName = if (sheetSlotLabel != attachmentFallbackLabel) sheetSlotLabel.lowercase() else ""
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
        WornAttachmentActionSheet(
            entry = activeSheetAttachment,
            slotLabel = sheetSlotLabel,
            fallbackSlotLabel = attachmentFallbackLabel,
            liveLocalId = liveLocalId,
            isConnected = isConnected,
            isOutfitMutationBusy = isOutfitMutationBusy,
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
        DropHudConfirmDialog(
            hudName = hudEntry.name,
            confirmTestTag = "outfits_drop_hud_confirm",
            cancelTestTag = "outfits_drop_hud_cancel",
            onConfirm = {
                pendingDropHudTarget = null
                onDropWornAttachment(hudEntry, hudPointName)
            },
            onDismiss = { pendingDropHudTarget = null },
        )
    }

    attachPickerItem?.let { pendingAttach ->
        AttachmentPointPickerDialog(
            itemName = pendingAttach.name,
            onDismiss = { attachPickerItem = null },
            onSelect = { encodedPt, ptName, add ->
                val invNow = host.session.inventory.value
                val isLibraryItem = invNow.isLibraryItem(invNow.resolveItem(pendingAttach))
                val result = host.session.attachInventoryItemResult(pendingAttach, encodedPt)
                val message = InventoryActionLogic.formatOutfitActionResult(ctx, result) { ok ->
                    ok.detail?.takeIf { isLibraryItem && it.isNotBlank() }
                        ?: formatAttachToPointMessage(ctx, add, pendingAttach.name, ptName)
                }
                onStatus(OutfitStatusMessage(text = message, isError = !result.isSuccess))
                attachPickerItem = null
            },
        )
    }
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
        val canConfirmDelete = isConnected && !isOutfitMutationBusy
        ThemedDialog(
            title = stringResource(R.string.settings_outfits_appearance_delete, pendingDelete.name),
            onDismissRequest = onDismissDelete,
            confirmButton = {
                ThemedButton(
                    enabled = canConfirmDelete,
                    onClick = {
                        if (!isConnected || isOutfitMutationBusy) return@ThemedButton
                        val target = pendingDelete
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
            Text(stringResource(R.string.settings_outfits_appearance_removes_this_outfit_folder_and))
        }
    }
}

@Composable
private fun CurrentlyWornHeaderSection(
    isSearchActive: Boolean,
    filteredCurrentlyWornCount: Int,
    totalCurrentlyWorn: Int,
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
        SelfAvatarComplexitySummaryCard(
            report = selfComplexity,
            maxAvatarComplexity = maxAvatarComplexity,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            ThemedHudChip(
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
            ThemedHudChip(
                label = stringResource(R.string.outfits_remove_all_clothes),
                icon = Icons.Filled.Checkroom,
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
private fun ActiveOutfitHeroCard(
    host: ViewerHost,
    activeOutfitTitle: String,
    totalCurrentlyWorn: Int,
    wornHudCount: Int,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    hasDetachableAttachments: Boolean,
    canSaveInPlace: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    loading: Boolean,
    status: OutfitStatusMessage?,
    syncState: AppearanceSyncState,
    onRefresh: () -> Unit,
    onSaveAs: () -> Unit,
    onDetachAll: () -> Unit,
    onResetSkeleton: () -> Unit,
    onSaveInPlace: () -> Unit,
    onOpenDockedSwitcher: () -> Unit,
    onOpenLayerManager: () -> Unit,
    onRebake: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("outfits_active_hero_card"),
        accentBarColor = cs.primary,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = MaterialTheme.shapes.extraSmall,
                            containerColor = cs.primaryContainer,
                            modifier = Modifier.testTag("outfits_hero_active_badge"),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_outfits_hero_active_badge),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = cs.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Text(
                            text = activeOutfitTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("outfits_hero_title"),
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.settings_outfits_hero_worn_count,
                                totalCurrentlyWorn,
                                totalCurrentlyWorn,
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("outfits_hero_worn_count"),
                        )
                        Text(
                            text = pluralStringResource(R.plurals.settings_outfits_hero_hud_count, wornHudCount, wornHudCount),
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = if (wornHudCount > 0) cs.primary else cs.onSurfaceVariant,
                            modifier = Modifier.testTag("outfits_hero_hud_count"),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onRefresh,
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minWidth = 48.dp,
                            minHeight = 48.dp,
                        ).testTag("outfits_refresh_button"),
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.world_outfits_refresh_cd),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedHudChip(
                    label = stringResource(R.string.outfits_save_as),
                    icon = Icons.Filled.SaveAs,
                    active = true,
                    enabled = isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(R.string.outfits_save_as_cd),
                    onClick = onSaveAs,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_save_as_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.outfits_detach_all),
                    icon = Icons.Filled.RemoveCircleOutline,
                    enabled = isConnected && hasDetachableAttachments && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(R.string.outfits_detach_all),
                    onClick = onDetachAll,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_detach_all_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.settings_outfits_hero_reset_skeleton),
                    icon = Icons.Filled.AccessibilityNew,
                    enabled = isConnected && !isOutfitMutationBusy,
                    accessibilityLabel = stringResource(R.string.settings_outfits_hero_reset_skeleton_cd),
                    onClick = onResetSkeleton,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_reset_skeleton_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.outfits_save_in_place),
                    icon = Icons.Filled.Save,
                    enabled = canSaveInPlace,
                    accessibilityLabel = stringResource(R.string.outfits_save_in_place_cd),
                    onClick = onSaveInPlace,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_save_in_place_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.outfits_open_docked_switcher),
                    icon = Icons.Filled.ViewInAr,
                    accessibilityLabel = stringResource(R.string.outfits_open_docked_switcher_cd),
                    onClick = onOpenDockedSwitcher,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_open_docked_switcher_button"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.bom_layer_cat_bom),
                    icon = Icons.Filled.Layers,
                    accessibilityLabel = stringResource(R.string.bom_layer_open_manager_cd),
                    onClick = onOpenLayerManager,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("outfits_tab_layers"),
                )
            }

            ThemedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.outfits_search_placeholder)) },
                leadingIcon = {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon =
                if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier =
                            Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("outfits_search_clear"),
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.outfits_search_clear_cd),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth().worldTextInputFocus(host.worldInput).testTag("outfits_search_field"),
            )
            if (loading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier.linkpointPoliteStatus(
                        stringResource(R.string.settings_outfits_appearance_syncing_outfit_folders),
                        mergeDescendants = true,
                    ),
                ) {
                    CrystalLoader(modifier = Modifier.size(16.dp), variant = CrystalLoaderVariant.Inline)
                    Text(
                        stringResource(R.string.settings_outfits_appearance_syncing_outfit_folders),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            status?.let { message ->
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (message.isError) cs.error else cs.primary,
                    modifier = Modifier
                        .then(
                            if (message.isError) {
                                Modifier.linkpointAssertiveAlert()
                            } else {
                                Modifier.linkpointPoliteStatus()
                            },
                        ).testTag("outfits_status_banner"),
                )
            }
            AppearanceSyncStatusBanner(
                syncState = syncState,
                onRebake = onRebake,
            )
        }
    }
}

@Composable
private fun WornGroupPanel(
    title: String,
    count: Int,
    testTag: String,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLowest,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(densityTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "$title ($count)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("${testTag}_header"),
                )
            }
            content()
        }
    }
}

@Composable
private fun WornAttachmentRowCard(
    entry: MergedWornAttachment,
    resolvedSlotLabel: String,
    matchedComplexity: AttachmentComplexity?,
    maxAvatarComplexity: Int,
    isHud: Boolean = false,
    liveLocalId: Long? = null,
    canTouch: Boolean = false,
    onTouch: (Long) -> Unit = {},
    canDetach: Boolean,
    onDetach: () -> Unit,
    onOpenActions: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val attachmentActionsLabel = stringResource(R.string.outfits_attachment_actions_cd)
    val touchLabel = stringResource(R.string.outfits_worn_attachment_touch)
    val showInlineTouch = isHud && liveLocalId != null
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = MaterialTheme.shapes.small,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant.copy(alpha = 0.4f),
        modifier = Modifier
            .audioClickable(
                role = Role.Button,
                onClickLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                    attachmentActionsLabel,
                    entry.name,
                ),
                onClick = onOpenActions,
            )
            .testTag("cof_attachment_row_${entry.testTagId}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = entry.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isHud) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = MaterialTheme.shapes.extraSmall,
                                containerColor = cs.secondaryContainer,
                                modifier = Modifier.testTag("cof_attachment_hud_badge_${entry.testTagId}"),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_outfits_hud_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = resolvedSlotLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("cof_attachment_slot_${entry.testTagId}"),
                    )
                }
                if (matchedComplexity != null) {
                    val isHeavy = isHeavyAttachmentComplexity(
                        score = matchedComplexity.score,
                        maxAvatarComplexity = maxAvatarComplexity,
                    )
                    Text(
                        text = stringResource(
                            R.string.outfits_arc_item_badge,
                            formatArcInteger(matchedComplexity.score),
                        ),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = if (isHeavy) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isHeavy) cs.secondary else cs.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.testTag("cof_attachment_arc_${entry.testTagId}"),
                    )
                }
                if (!showInlineTouch) {
                    ThemedHudChip(
                        label = stringResource(R.string.social_info_detach),
                        icon = Icons.Filled.RemoveCircleOutline,
                        enabled = canDetach,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            stringResource(R.string.social_info_detach),
                            entry.name,
                        ),
                        onClick = onDetach,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("cof_detach_${entry.testTagId}"),
                    )
                }
                ThemedEntityIconButton(
                    icon = Icons.Filled.MoreVert,
                    actionLabel = attachmentActionsLabel,
                    entityName = entry.name,
                    iconSize = 20.dp,
                    onClick = onOpenActions,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("cof_attachment_more_${entry.testTagId}"),
                )
            }
            if (showInlineTouch) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    ThemedHudChip(
                        label = touchLabel,
                        icon = Icons.Filled.TouchApp,
                        active = true,
                        enabled = canTouch,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            touchLabel,
                            entry.name,
                        ),
                        onClick = { onTouch(liveLocalId) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("cof_attachment_touch_${entry.testTagId}"),
                    )
                    ThemedHudChip(
                        label = stringResource(R.string.social_info_detach),
                        icon = Icons.Filled.RemoveCircleOutline,
                        enabled = canDetach,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            stringResource(R.string.social_info_detach),
                            entry.name,
                        ),
                        onClick = onDetach,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("cof_detach_${entry.testTagId}"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WornAttachmentActionSheet(
    entry: MergedWornAttachment,
    slotLabel: String,
    fallbackSlotLabel: String,
    liveLocalId: Long?,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    onDismiss: () -> Unit,
    onTouch: (Long) -> Unit,
    onEditInBuildStudio: (Long) -> Unit,
    onAttachTo: (InventoryItem) -> Unit,
    onFindOriginal: (UUID) -> Unit,
    onTakeOff: () -> Unit,
    onDrop: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val subtitle = if (slotLabel != fallbackSlotLabel) {
        stringResource(R.string.outfits_worn_attachment_sheet_subtitle, slotLabel)
    } else {
        slotLabel
    }
    val canMutate = isConnected && !isOutfitMutationBusy
    val canActInScene = canMutate && liveLocalId != null
    val sceneUnavailableText = stringResource(R.string.outfits_worn_attachment_scene_unavailable)
    val touchLabel = stringResource(R.string.outfits_worn_attachment_touch)
    val editLabel = stringResource(R.string.outfits_worn_attachment_edit)
    val attachToLabel = stringResource(R.string.outfits_worn_attachment_attach_to)
    val findOriginalLabel = stringResource(R.string.inventory_action_find_original)
    val takeOffLabel = stringResource(R.string.social_info_take_off)
    val revealItemId = resolveWornAttachmentRevealItemId(entry)
    val inventoryItem = entry.inventoryItem
    val canDetach = canMutate && (entry.detachItemId != null || liveLocalId != null || entry.localId != null)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = entry.name,
        subtitle = subtitle,
        modifier = Modifier.testTag("worn_attachment_action_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
        ) {
            SafeListItem(
                headlineContent = { Text(touchLabel) },
                supportingContent = {
                    Text(
                        if (liveLocalId != null) {
                            stringResource(R.string.outfits_worn_attachment_touch_desc)
                        } else {
                            sceneUnavailableText
                        },
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Filled.TouchApp,
                        contentDescription = null,
                        tint = if (canActInScene) cs.primary else cs.onSurfaceVariant,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .alpha(if (canActInScene) 1f else 0.5f)
                    .semantics(mergeDescendants = true) {
                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(touchLabel, entry.name)
                    }
                    .audioClickable(enabled = canActInScene, role = Role.Button) {
                        liveLocalId?.let(onTouch)
                    }
                    .testTag("worn_attachment_action_touch"),
            )
            SafeListItem(
                headlineContent = { Text(editLabel) },
                supportingContent = {
                    Text(
                        if (liveLocalId != null) {
                            stringResource(R.string.outfits_worn_attachment_edit_desc)
                        } else {
                            sceneUnavailableText
                        },
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        tint = if (canActInScene) cs.primary else cs.onSurfaceVariant,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .alpha(if (canActInScene) 1f else 0.5f)
                    .semantics(mergeDescendants = true) {
                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(editLabel, entry.name)
                    }
                    .audioClickable(enabled = canActInScene, role = Role.Button) {
                        liveLocalId?.let(onEditInBuildStudio)
                    }
                    .testTag("worn_attachment_action_edit"),
            )
            if (inventoryItem != null) {
                SafeListItem(
                    headlineContent = { Text(attachToLabel) },
                    supportingContent = {
                        Text(stringResource(R.string.outfits_worn_attachment_attach_to_desc))
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Filled.SwapHoriz,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .alpha(if (canMutate) 1f else 0.5f)
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                AccessibleControlsDefaults.formatEntityActionLabel(attachToLabel, entry.name)
                        }
                        .audioClickable(enabled = canMutate, role = Role.Button) {
                            onAttachTo(inventoryItem)
                        }
                        .testTag("worn_attachment_action_attach_to"),
                )
            }
            if (revealItemId != null) {
                SafeListItem(
                    headlineContent = { Text(findOriginalLabel) },
                    supportingContent = {
                        Text(stringResource(R.string.outfits_worn_attachment_find_original_desc))
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Filled.MyLocation,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription =
                                AccessibleControlsDefaults.formatEntityActionLabel(findOriginalLabel, entry.name)
                        }
                        .audioClickable(role = Role.Button) {
                            onFindOriginal(revealItemId)
                        }
                        .testTag("cof_find_original_${entry.testTagId}"),
                )
            }
            if (onDrop != null && !entry.isTemporary) {
                val dropLabel = stringResource(R.string.world_hud_action_drop)
                SafeListItem(
                    headlineContent = { Text(dropLabel) },
                    supportingContent = {
                        Text(
                            if (liveLocalId != null) {
                                stringResource(R.string.world_action_drop_desc)
                            } else {
                                sceneUnavailableText
                            },
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Filled.ArrowDownward,
                            contentDescription = null,
                            tint = if (canActInScene) cs.primary else cs.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .alpha(if (canActInScene) 1f else 0.5f)
                        .semantics(mergeDescendants = true) {
                            contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(dropLabel, entry.name)
                        }
                        .audioClickable(enabled = canActInScene, role = Role.Button, onClick = onDrop)
                        .testTag("worn_attachment_action_drop"),
                )
            }
            SafeListItem(
                headlineContent = {
                    Text(
                        text = takeOffLabel,
                        color = if (canDetach) cs.error else cs.onSurfaceVariant,
                    )
                },
                supportingContent = {
                    Text(stringResource(R.string.outfits_worn_attachment_take_off_desc))
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Filled.RemoveCircleOutline,
                        contentDescription = null,
                        tint = if (canDetach) cs.error else cs.onSurfaceVariant,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .alpha(if (canDetach) 1f else 0.5f)
                    .semantics(mergeDescendants = true) {
                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(takeOffLabel, entry.name)
                    }
                    .audioClickable(enabled = canDetach, role = Role.Button, onClick = onTakeOff)
                    .testTag("worn_attachment_action_take_off"),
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
        borderColor = cs.outlineVariant.copy(alpha = 0.4f),
    ) {
        AdaptiveContentActionRow(
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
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
                    icon = Icons.Filled.Edit,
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
                    icon = Icons.Filled.MyLocation,
                    actionLabel = findOriginalActionLabel,
                    entityName = label,
                    iconSize = 18.dp,
                    onClick = onFindOriginal,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("worn_find_original_${worn.wearableType.name.lowercase()}_${worn.itemId}"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.social_info_take_off),
                    icon = Icons.Filled.RemoveCircleOutline,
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
                if (!outcome.baked && outcome.errorMessage != null) {
                    onError(outcome.errorMessage)
                }
            } else {
                if (outcome.errorMessage != null) {
                    onError(outcome.errorMessage)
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
            if (outcome.errorMessage != null) {
                onError(outcome.errorMessage)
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
            if (outcome.errorMessage != null) {
                onError(outcome.errorMessage)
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
    LaunchedEffect(selectedSlot, wornItemId, wornAssetId, loadRetryNonce) {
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
