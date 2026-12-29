package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PoseStandControlCard
import app.linkpoint.viewer.ui.components.SliderNumericInputConfig
import app.linkpoint.viewer.ui.components.SliderNumericInputMode
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
/** True when Body Shape Studio's Sync to Grid action should be enabled. */
internal fun canSyncBodyShapeToGrid(
    hydrated: Boolean,
    isConnected: Boolean,
    syncState: AppearanceSyncState,
): Boolean = hydrated && isConnected && !syncState.isActive

/**
 * Shared reactive Body Shape editor content used both inside [OutfitsAppearanceScreen] and inside
 * the dockable [BodyShapeStudioSheet] half-sheet over [WorldScreen].
 */
@Composable
internal fun BodyShapeStudioContent(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    compactHeader: Boolean = false,
    manageAutoStandLifecycle: Boolean = true,
    onOpenLivePreview: (() -> Unit)? = null,
    saveAndSyncShapeAction: suspend (ByteArray, Boolean, String?) -> Boolean = { params, saveAsNew, newShapeName ->
        host.session.saveAndSyncShape(
            visualParams = params,
            saveAsNew = saveAsNew,
            newShapeName = newShapeName,
        )
    },
    rebakeAction: () -> Unit = { host.session.rebakeAvatarTextures() },
    exportXmlOverride: ((String) -> Unit)? = null,
    importXmlOverride: (((fileName: String, bytes: ByteArray) -> Unit) -> Unit)? = null,
) {
    val selfId = host.session.selfId
    val ctx = LocalContext.current
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val scope = rememberCoroutineScope()
    val appearanceRevision by host.session.scene.appearanceRevision.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val syncState by host.session.appearanceSyncState.collectAsStateWithLifecycle()
    val sessionSaveActive by host.session.appearanceSaveActive.collectAsStateWithLifecycle()
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val isSyncInProgress = syncState.isActive || sessionSaveActive
    val editorState by host.appearanceDraft.state.collectAsStateWithLifecycle()
    val categories = remember { VisualParams.SHAPE_CATEGORIES }
    var selectedCategory by rememberSaveable { mutableStateOf(categories.first()) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var localStatus by remember { mutableStateOf<String?>(null) }
    var syncError by remember { mutableStateOf<String?>(null) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    val wornShapeItem = remember(inv, wornWearables) { host.session.wornShapeInventoryItem(inv) }
    val wornShapeItemId = wornWearables[WearableType.SHAPE]?.lastOrNull()?.itemId ?: wornShapeItem?.id
    val defaultShapeFallback = stringResource(R.string.settings_outfits_default_shape_name)
    val baseShapeName = remember(wornShapeItem, wornWearables, defaultShapeFallback) {
        wornShapeItem?.name?.takeIf { it.isNotBlank() }
            ?: wornWearables[WearableType.SHAPE]?.firstOrNull()?.name?.takeIf { it.isNotBlank() }
            ?: defaultShapeFallback
    }
    val defaultNewShapeName = stringResource(R.string.settings_outfits_edited_shape_name, baseShapeName).take(63)

    val revertedMessage = stringResource(R.string.settings_outfits_appearance_reverted_shape)
    val restoredMessage = stringResource(R.string.settings_outfits_restored_shape_edits)
    val resetMessage = stringResource(R.string.settings_outfits_appearance_reset_local_shape)
    val disconnectedMessage = stringResource(R.string.settings_outfits_appearance_shape_disconnected)
    val undidMessage = stringResource(R.string.settings_outfits_appearance_undid_edit)
    val redidMessage = stringResource(R.string.settings_outfits_appearance_redid_edit)
    val comparingBaselineMessage = stringResource(R.string.settings_outfits_appearance_comparing_baseline)
    val showingCurrentEditsMessage = stringResource(R.string.settings_outfits_appearance_showing_current_edits)

    LaunchedEffect(selfId) {
        host.appearanceDraft.bindSelfId(selfId, host.session.scene.avatarAppearance(selfId))
    }

    if (manageAutoStandLifecycle) {
        DisposableEffect(host) {
            host.onBodyShapeStudioOpened()
            onDispose {
                host.onBodyShapeStudioClosed()
            }
        }
    }

    LaunchedEffect(selfId, appearanceRevision) {
        val latest = host.session.scene.avatarAppearance(selfId)
        host.appearanceDraft.onAppearanceUpdate(selfId, latest)
    }

    var previousSyncState by remember { mutableStateOf(syncState) }
    LaunchedEffect(syncState) {
        val wasActive = previousSyncState.isActive
        previousSyncState = syncState
        if (syncState is AppearanceSyncState.Succeeded || syncState.isActive) {
            syncError = null
        }
        if (syncState is AppearanceSyncState.Idle && !wasActive) {
            return@LaunchedEffect
        }
        val wornShape = host.session.wornWearables.value[WearableType.SHAPE]?.lastOrNull()
        val currentShapeItemId = wornShape?.itemId ?: wornShapeItemId
        host.appearanceDraft.onSyncStateChanged(
            syncState = syncState,
            shapeItemId = currentShapeItemId,
            shapeName = wornShape?.name,
            ownerId = host.session.selfId,
        )
    }

    fun applyParamsToScene(next: ByteArray) {
        applyShapePreviewToScene(host, selfId, next)
    }

    val xmlTransfer = rememberShapeXmlTransferState(
        host = host,
        wornShapeItemId = wornShapeItemId,
        baseShapeName = baseShapeName,
        isSyncInProgress = isSyncInProgress,
        onApplyParamsToScene = ::applyParamsToScene,
        onStatusMessage = { localStatus = it },
        onClearSyncError = { syncError = null },
        exportXmlOverride = exportXmlOverride,
        importXmlOverride = importXmlOverride,
    )

    fun handleUndo() {
        val nextState = host.appearanceDraft.onUndo()
        applyParamsToScene(nextState.previewParams)
        syncError = null
        localStatus = undidMessage
    }

    fun handleRedo() {
        val nextState = host.appearanceDraft.onRedo()
        applyParamsToScene(nextState.previewParams)
        syncError = null
        localStatus = redidMessage
    }

    fun handleToggleCompare() {
        val nextState = host.appearanceDraft.onToggleCompareBaseline()
        applyParamsToScene(nextState.previewParams)
        localStatus = if (nextState.comparingBaseline) comparingBaselineMessage else showingCurrentEditsMessage
    }

    fun handleRevert() {
        val current = host.appearanceDraft.state.value
        val shapeItemId = wornShapeItem?.id ?: wornWearables[WearableType.SHAPE]?.lastOrNull()?.itemId
        val previousWearable = current.activeWearableFor(WearableType.SHAPE, shapeItemId)
            ?: current.activeWearableFor(WearableType.SHAPE)
        val previousParams = current.params.copyOf()
        val wasSlotDirty = current.hasDirtyLayerInSlot(WearableType.SHAPE)
        val nextState = host.appearanceDraft.onRevert()
        val revertedAnyChange = !nextState.params.contentEquals(previousParams) ||
            nextState.draftWearables != current.draftWearables ||
            nextState.dirtySlots != current.dirtySlots
        if (!revertedAnyChange) {
            if (current.comparingBaseline && !nextState.comparingBaseline) {
                applyParamsToScene(nextState.previewParams)
            }
            return
        }
        applyParamsToScene(nextState.previewParams)
        syncError = null
        localStatus = revertedMessage
        val msg = ctx.getString(R.string.settings_outfits_revert_shape_undo)
        val undoLabel = ctx.getString(R.string.shell_undo_action)
        scope.launch {
            val _ = showUndoSnackbar(snack, msg, undoLabel) {
                val restored = host.appearanceDraft.restoreSlotSnapshot(
                    slot = WearableType.SHAPE,
                    previousWearable = previousWearable,
                    previousParams = previousParams,
                    wasSlotDirty = wasSlotDirty,
                    itemId = shapeItemId,
                )
                applyParamsToScene(restored.params)
                localStatus = restoredMessage
            }
        }
    }

    fun handleResetNeutral() {
        val current = host.appearanceDraft.state.value
        val shapeItemId = wornShapeItem?.id ?: wornWearables[WearableType.SHAPE]?.lastOrNull()?.itemId
        val previousWearable = current.activeWearableFor(WearableType.SHAPE, shapeItemId)
            ?: current.activeWearableFor(WearableType.SHAPE)
        val previousParams = current.params.copyOf()
        val wasSlotDirty = current.hasDirtyLayerInSlot(WearableType.SHAPE)
        val nextState = host.appearanceDraft.onResetNeutral(itemId = shapeItemId)
        applyParamsToScene(nextState.previewParams)
        syncError = null
        localStatus = resetMessage
        val msg = ctx.getString(R.string.settings_outfits_reset_shape_undo)
        val undoLabel = ctx.getString(R.string.shell_undo_action)
        scope.launch {
            val _ = showUndoSnackbar(snack, msg, undoLabel) {
                val restored = host.appearanceDraft.restoreSlotSnapshot(
                    slot = WearableType.SHAPE,
                    previousWearable = previousWearable,
                    previousParams = previousParams,
                    wasSlotDirty = wasSlotDirty,
                    itemId = shapeItemId,
                )
                applyParamsToScene(restored.params)
                localStatus = revertedMessage
            }
        }
    }

    fun launchShapeSync(
        saveAsNew: Boolean = false,
        newShapeName: String? = null,
    ) {
        val currentState = host.appearanceDraft.state.value
        if (!canSyncBodyShapeToGrid(currentState.hydrated, isConnected, syncState) || host.session.appearanceSaveActive.value) return
        localStatus = null
        syncError = null
        val paramsToSave = padVisualParams(currentState.params)
        val fallbackFailedMessage = ctx.getString(R.string.settings_outfits_appearance_shape_save_failed)
        host.session.clearAppearanceSyncStatus()
        host.appearanceDraft.onSyncStarted(
            saveAsNew = saveAsNew,
            newShapeName = newShapeName,
        )
        val _ = host.session.launchAppearanceSave(Dispatchers.Main.immediate) {
            var syncedOk = false
            val err = executeShapeSyncAction(
                isConnected = isConnected,
                disconnectedError = disconnectedMessage,
                fallbackError = ctx.getString(R.string.settings_outfits_error_shape_sync_failed),
                context = ctx,
            ) {
                syncedOk =
                    saveAndSyncShapeAction(
                        paramsToSave,
                        saveAsNew,
                        newShapeName,
                    )
                syncedOk
            }
            if (err != null) {
                syncError = err
                host.appearanceDraft.onSyncFinishedWithError()
            } else if (!syncedOk) {
                val failed = host.session.appearanceSyncState.value as? AppearanceSyncState.Failed
                if (failed?.persisted == true) {
                    val syncedWornShape = host.session.wornWearables.value[WearableType.SHAPE]?.lastOrNull()
                    host.appearanceDraft.onSyncStateChanged(
                        syncState = failed,
                        shapeItemId = syncedWornShape?.itemId ?: wornShapeItemId,
                        shapeName = newShapeName?.trim()?.takeIf { it.isNotEmpty() } ?: syncedWornShape?.name,
                        ownerId = host.session.selfId,
                        savedAsNew = saveAsNew,
                    )
                } else {
                    host.appearanceDraft.onSyncFinishedWithError()
                }
                syncError =
                    failed?.formatLocalized(ctx)?.takeIf { it.isNotBlank() }
                        ?: fallbackFailedMessage
            }
        }
    }

    fun handleSyncToGrid() {
        launchShapeSync(saveAsNew = false)
    }

    fun handleRetrySync() {
        val currentSync = host.session.appearanceSyncState.value
        if (currentSync is AppearanceSyncState.Failed && currentSync.persisted) {
            localStatus = null
            syncError = null
            executeRebakeAction(
                isConnected = isConnected,
                disconnectedError = disconnectedMessage,
                fallbackError = ctx.getString(R.string.bom_layer_error_rebake_unavailable),
                context = ctx,
            ) {
                rebakeAction()
            }?.let { syncError = it }
        } else {
            val retryRequest = host.appearanceDraft.state.value.shapeSyncRetryRequest
            launchShapeSync(
                saveAsNew = retryRequest?.saveAsNew ?: false,
                newShapeName = retryRequest?.newShapeName,
            )
        }
    }

    val isMale = editorState.isMale
    val allGrouped = remember(isMale) {
        BodyShapeEditorLogic.groupedSlidersForSlot(WearableType.SHAPE, isMale)
    }
    val sexFilteredCount = remember(allGrouped) { allGrouped.values.sumOf { it.size } }
    val trimmedQuery = searchQuery.trim()
    val grouped = remember(trimmedQuery, selectedCategory, isMale) {
        BodyShapeEditorLogic.visibleGroupedSliders(
            slot = WearableType.SHAPE,
            selectedCategory = selectedCategory,
            query = trimmedQuery,
            isMale = isMale,
        )
    }

    val shapeListState = rememberLazyListState()
    LaunchedEffect(trimmedQuery) {
        // Header + search + category chips fill the first screen; bring the
        // first matching slider into view when a search is entered.
        if (trimmedQuery.isNotEmpty() && grouped.isNotEmpty()) {
            shapeListState.scrollToItem(4)
        }
    }
    val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
    Box(modifier = if (unifiedScroll) modifier.fillMaxWidth() else modifier.fillMaxSize()) {
        LazyColumn(
            state = shapeListState,
            modifier = (if (unifiedScroll) Modifier.fillMaxWidth().heightIn(max = 360.dp) else Modifier.fillMaxSize())
                .testTag("shape_studio_list"),
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = if (compactHeader) LocalLinkpointDensity.current.menuItemVerticalPadding else LocalLinkpointDensity.current.menuItemHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            item(key = "shape_header") {
                if (compactHeader) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_outfits_appearance_live_shape_morphs),
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface,
                        )
                        PoseStandControlCard(
                            host = host,
                            tagPrefix = "shape_studio",
                            showAutoStandToggle = true,
                        )
                        BodyShapeHistoryBar(
                            editorState = editorState,
                            isSyncInProgress = isSyncInProgress,
                            onUndo = ::handleUndo,
                            onRedo = ::handleRedo,
                            onToggleCompare = ::handleToggleCompare,
                        )
                        BodyShapeActionRow(
                            editorState = editorState,
                            isConnected = isConnected,
                            isSyncInProgress = isSyncInProgress,
                            onRevert = ::handleRevert,
                            onResetNeutral = ::handleResetNeutral,
                            onSyncToGrid = ::handleSyncToGrid,
                            onSaveAsNew = { showSaveAsDialog = true },
                            onExportXml = xmlTransfer.onExportXml,
                            onImportXml = xmlTransfer.onImportXml,
                        )
                        BodyShapeStatusBanner(
                            hydrated = editorState.hydrated,
                            isConnected = isConnected,
                            syncState = syncState,
                            localStatus = localStatus,
                            syncError = syncError,
                            xmlError = xmlTransfer.xmlError,
                            onDismissXmlError = xmlTransfer.onDismissError,
                            onRetrySync = ::handleRetrySync,
                            onSaveAsNew = { showSaveAsDialog = true },
                        )
                    }
                } else {
                    ThemedToolPanel(
                        title = stringResource(R.string.settings_outfits_appearance_live_shape_morphs),
                        subtitle = stringResource(R.string.settings_outfits_appearance_live_shape_subtitle),
                        headerActions = if (onOpenLivePreview != null) {
                            {
                                ThemedChip(
                                    label = stringResource(R.string.settings_outfits_appearance_live_3d_preview),
                                    icon = LinkpointIcons.World.Object3d,
                                    active = true,
                                    onClick = onOpenLivePreview,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("shape_open_live_preview"),
                                )
                            }
                        } else {
                            null
                        },
                    ) {
                        PoseStandControlCard(
                            host = host,
                            tagPrefix = "shape_studio",
                            showAutoStandToggle = true,
                        )
                        BodyShapeHistoryBar(
                            editorState = editorState,
                            isSyncInProgress = isSyncInProgress,
                            onUndo = ::handleUndo,
                            onRedo = ::handleRedo,
                            onToggleCompare = ::handleToggleCompare,
                        )
                        BodyShapeActionRow(
                            editorState = editorState,
                            isConnected = isConnected,
                            isSyncInProgress = isSyncInProgress,
                            onRevert = ::handleRevert,
                            onResetNeutral = ::handleResetNeutral,
                            onSyncToGrid = ::handleSyncToGrid,
                            onSaveAsNew = { showSaveAsDialog = true },
                            onExportXml = xmlTransfer.onExportXml,
                            onImportXml = xmlTransfer.onImportXml,
                        )
                        BodyShapeStatusBanner(
                            hydrated = editorState.hydrated,
                            isConnected = isConnected,
                            syncState = syncState,
                            localStatus = localStatus,
                            syncError = syncError,
                            xmlError = xmlTransfer.xmlError,
                            onDismissXmlError = xmlTransfer.onDismissError,
                            onRetrySync = ::handleRetrySync,
                            onSaveAsNew = { showSaveAsDialog = true },
                        )
                    }
                }
            }

            item(key = "shape_search") {
                ThemedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    accessibilityLabel = stringResource(R.string.settings_outfits_appearance_shape_search_label),
                    placeholder = {
                        Text(
                            pluralStringResource(
                                R.plurals.settings_outfits_appearance_shape_search_placeholder,
                                sexFilteredCount,
                                sexFilteredCount,
                            ),
                        )
                    },
                    leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.testTag("shape_slider_search_clear"),
                            ) {
                                Icon(
                                    LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(R.string.settings_outfits_appearance_shape_search_clear_cd),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("shape_slider_search"),
                )
            }

            item(key = "shape_category_chips") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    val categoryEntries = categories.map { category ->
                        val count = allGrouped[category]?.size ?: 0
                        SubViewEntry(
                            id = category,
                            label = "${shapeCategoryLabel(category)} ($count)",
                        )
                    }
                    ThemedSegmentedSubViewBar(
                        entries = categoryEntries,
                        selectedId = if (trimmedQuery.isEmpty()) selectedCategory else "",
                        onSelect = { category ->
                            selectedCategory = category
                            if (searchQuery.isNotEmpty()) searchQuery = ""
                        },
                        hideOnLcars = false,
                        rowTestTag = "shape_category_row",
                        testTagProvider = { entry ->
                            val category = entry.id
                            "shape_cat_chip_$category"
                        },
                    )
                    Text(
                        text = stringResource(BodyShapeEditorLogic.sexFilterCaptionRes(isMale)),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("shape_sex_filter_caption"),
                    )
                }
            }

            if (grouped.isEmpty()) {
                item(key = "shape_no_matches") {
                    LinkpointStateBlock(
                        kind = StateBlockKind.EMPTY,
                        surface = StateBlockSurface.CARD,
                        icon = LinkpointIcons.Status.NoResults,
                        title = stringResource(R.string.settings_outfits_appearance_shape_search_empty_title),
                        message = stringResource(R.string.settings_outfits_appearance_shape_search_empty, trimmedQuery),
                        actionLabel = if (searchQuery.isNotEmpty()) {
                            stringResource(R.string.world_places_clear_search)
                        } else {
                            null
                        },
                        onAction = if (searchQuery.isNotEmpty()) {
                            { searchQuery = "" }
                        } else {
                            null
                        },
                        scrollable = false,
                        primaryActionTestTag = "shape_search_clear_cta",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("shape_no_matches_empty"),
                    )
                }
            } else {
                for ((category, sliders) in grouped) {
                    item(key = "shape_cat_$category") {
                        ThemedSectionTitle("${shapeCategoryLabel(category)} (${sliders.size})")
                    }
                    items(sliders, key = { it.id }) { spec ->
                        val value = VisualParams.readSlider(editorState.params, spec)
                        val isWearableHover = spec.id == VisualParams.PARAM_ID_HOVER
                        val isModified = editorState.isSliderModifiedFromBaseline(spec)
                        ThemedLabeledSlider(
                            label = if (trimmedQuery.isNotEmpty()) "${spec.label} (${shapeCategoryLabel(spec.category)})" else spec.label,
                            value = value,
                            onValueChange = { nextVal ->
                                val nextState = host.appearanceDraft.onSliderChanged(spec, nextVal, itemId = wornShapeItemId)
                                applyShapePreviewToScene(host, selfId, nextState.previewParams, editedSpec = spec)
                            },
                            onValueChangeFinished = {
                                host.appearanceDraft.onSliderDragFinished()
                            },
                            valueRange = 0f..1f,
                            unit = if (isWearableHover) SliderValueUnit.METERS else SliderValueUnit.PERCENT,
                            valueFormatter = if (isWearableHover) {
                                { normalized ->
                                    val meters = (-2.0f + normalized * 4.0f).let {
                                        if (kotlin.math.abs(it) < 0.016f) 0f else it
                                    }
                                    AccessibleControlsDefaults.formatSignedMeters(meters)
                                }
                            } else {
                                null
                            },
                            summary = BodyShapeEditorLogic.sliderSummaryRes(spec)?.let { stringResource(it) },
                            enabled = BodyShapeEditorLogic.canEditBodyShapeSliders(
                                hydrated = editorState.hydrated,
                                isSyncInProgress = isSyncInProgress,
                            ),
                            precisionStep = 0.01f,
                            defaultValue = spec.defaultNormalized,
                            allowDirectInput = true,
                            worldInput = host.worldInput,
                            testTagPrefix = "shape_slider_${spec.id}",
                            sliderModifier = Modifier.testTag("shape_slider_${spec.id}"),
                            numericInputConfig = SliderNumericInputConfig(
                                mode = if (isWearableHover) {
                                    SliderNumericInputMode.SIGNED_METERS_2M
                                } else {
                                    SliderNumericInputMode.INTEGER_0_TO_100
                                },
                                worldInput = host.worldInput,
                                onNumericCommit = { committedVal ->
                                    val nextState = host.appearanceDraft.onSliderCommitted(spec, committedVal, itemId = wornShapeItemId)
                                    applyShapePreviewToScene(host, selfId, nextState.previewParams, editedSpec = spec)
                                },
                            ),
                            onResetToBaseline = if (isModified) {
                                {
                                    val nextState = host.appearanceDraft.onResetSliderToBaseline(spec, itemId = wornShapeItemId)
                                    applyShapePreviewToScene(host, selfId, nextState.previewParams, editedSpec = spec)
                                    localStatus = ctx.getString(
                                        R.string.settings_outfits_appearance_reset_slider_status,
                                        spec.label,
                                    )
                                }
                            } else {
                                null
                            },
                            valueChipTestTag = "shape_value_chip_${spec.id}",
                            numericFieldTestTag = "shape_numeric_input_${spec.id}",
                            resetButtonTestTag = "shape_slider_reset_${spec.id}",
                        )
                    }
                }
            }
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        if (showSaveAsDialog) {
            SaveShapeAsDialog(
                host = host,
                initialName = defaultNewShapeName,
                onDismiss = { showSaveAsDialog = false },
                onSave = { chosenName ->
                    showSaveAsDialog = false
                    launchShapeSync(saveAsNew = true, newShapeName = chosenName)
                },
            )
        }
        xmlTransfer.pendingPreview?.let { preview ->
            ShapeXmlImportPreviewSheet(
                preview = preview,
                onDismiss = xmlTransfer.onDismissPreview,
                onApply = xmlTransfer.onApplyPreview,
            )
        }
    }
}

@Composable
internal fun BodyShapeHistoryBar(
    editorState: BodyShapeEditorState,
    isSyncInProgress: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleCompare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val undoStateDesc = if (editorState.canUndo) {
        val count = editorState.undoStack.size + if (editorState.dragStartSnapshot != null) 1 else 0
        stringResource(R.string.settings_outfits_appearance_undo_available_state, count)
    } else {
        stringResource(R.string.settings_outfits_appearance_undo_unavailable_state)
    }
    val redoStateDesc = if (editorState.canRedo) {
        stringResource(R.string.settings_outfits_appearance_redo_available_state, editorState.redoStack.size)
    } else {
        stringResource(R.string.settings_outfits_appearance_redo_unavailable_state)
    }
    val compareStateDesc = if (editorState.comparingBaseline) {
        stringResource(R.string.settings_outfits_appearance_compare_active_state)
    } else {
        stringResource(R.string.settings_outfits_appearance_compare_inactive_state)
    }

    ThemedFlowActionRow(
        modifier = modifier.testTag("shape_history_bar"),
        horizontalSpacing = 8.dp,
        verticalSpacing = 6.dp,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedButton(
            onClick = onUndo,
            variant = ThemedButtonVariant.OUTLINED,
            enabled = editorState.canUndo && !isSyncInProgress,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { stateDescription = undoStateDesc }
                .testTag("shape_undo"),
        ) {
            Icon(LinkpointIcons.Action.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
            Text(text = stringResource(R.string.settings_outfits_appearance_undo))
        }
        ThemedButton(
            onClick = onRedo,
            variant = ThemedButtonVariant.OUTLINED,
            enabled = editorState.canRedo && !isSyncInProgress,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { stateDescription = redoStateDesc }
                .testTag("shape_redo"),
        ) {
            Icon(LinkpointIcons.Action.Redo, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
            Text(text = stringResource(R.string.settings_outfits_appearance_redo))
        }
        ThemedButton(
            onClick = onToggleCompare,
            variant = if (editorState.comparingBaseline) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
            enabled = editorState.canCompare && !isSyncInProgress,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { stateDescription = compareStateDesc }
                .testTag("shape_compare"),
        ) {
            Icon(LinkpointIcons.Action.Compare, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
            Text(text = stringResource(R.string.settings_outfits_appearance_compare))
        }
    }
}

@Composable
private fun BodyShapeActionRow(
    editorState: BodyShapeEditorState,
    isConnected: Boolean,
    isSyncInProgress: Boolean,
    onRevert: () -> Unit,
    onResetNeutral: () -> Unit,
    onSyncToGrid: () -> Unit,
    onSaveAsNew: () -> Unit,
    onExportXml: () -> Unit,
    onImportXml: () -> Unit,
) {
    val canPersist = editorState.hydrated && isConnected && !isSyncInProgress
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedFlowActionRow(
            horizontalSpacing = 8.dp,
            verticalSpacing = 6.dp,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = onRevert,
                variant = ThemedButtonVariant.OUTLINED,
                enabled = editorState.canRevert && !isSyncInProgress,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_revert"),
            ) {
                Text(text = stringResource(R.string.settings_outfits_appearance_revert))
            }
            ThemedButton(
                onClick = onResetNeutral,
                variant = ThemedButtonVariant.OUTLINED,
                enabled = editorState.hydrated && !isSyncInProgress,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_reset_defaults"),
            ) {
                Text(text = stringResource(R.string.settings_outfits_appearance_reset_neutral))
            }
        }
        ThemedFlowActionRow(
            horizontalSpacing = 8.dp,
            verticalSpacing = 6.dp,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = onSyncToGrid,
                enabled = canPersist,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_sync_grid"),
            ) {
                if (isSyncInProgress) {
                    CrystalLoader(
                        modifier = Modifier.size(16.dp),
                        variant = CrystalLoaderVariant.Inline,
                        bounded = true,
                    )
                } else {
                    Icon(LinkpointIcons.Status.CloudSynced, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.size(LocalLinkpointDensity.current.compactSpacing))
                Text(text = stringResource(R.string.settings_outfits_appearance_sync_to_grid))
            }
            ThemedButton(
                onClick = onSaveAsNew,
                variant = ThemedButtonVariant.OUTLINED,
                enabled = canPersist,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.compactSpacing),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("shape_save_as_new"),
            ) {
                Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(LocalLinkpointDensity.current.compactSpacing))
                Text(text = stringResource(R.string.settings_outfits_appearance_save_as_new_shape))
            }
        }
        AdaptiveCardActionBar(
            actions = listOf(
                AdaptiveCardButtonAction(
                    label = stringResource(R.string.settings_outfits_appearance_xml_export),
                    onClick = onExportXml,
                    enabled = editorState.hydrated && !isSyncInProgress,
                    variant = ThemedButtonVariant.OUTLINED,
                    icon = LinkpointIcons.Action.Download,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 0.dp),
                    testTag = "shape_export_xml",
                ),
                AdaptiveCardButtonAction(
                    label = stringResource(R.string.settings_outfits_appearance_xml_import),
                    onClick = onImportXml,
                    enabled = editorState.hydrated && !isSyncInProgress,
                    variant = ThemedButtonVariant.OUTLINED,
                    icon = LinkpointIcons.Action.UploadFile,
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 0.dp),
                    testTag = "shape_import_xml",
                ),
            ),
            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        )
    }
}

@Composable
private fun BodyShapeStatusBanner(
    hydrated: Boolean,
    isConnected: Boolean,
    syncState: AppearanceSyncState,
    localStatus: String?,
    syncError: String?,
    xmlError: String?,
    onDismissXmlError: () -> Unit,
    onRetrySync: () -> Unit,
    onSaveAsNew: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (!hydrated) {
        val hydratingText = stringResource(R.string.settings_outfits_appearance_hydrating_shape)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            modifier = Modifier
                .testTag("shape_hydrating_status")
                .linkpointPoliteStatus(hydratingText, mergeDescendants = true),
        ) {
            CrystalLoader(
                modifier = Modifier.size(16.dp),
                variant = CrystalLoaderVariant.Inline,
                bounded = true,
            )
            Text(
                text = hydratingText,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
        }
    }
    val failedSyncMessage = (syncState as? AppearanceSyncState.Failed)?.formatLocalized()
    val activeError = syncError ?: failedSyncMessage
    when {
        syncState is AppearanceSyncState.Uploading || syncState is AppearanceSyncState.Baking -> {
            val progressText = if (syncState is AppearanceSyncState.Uploading) {
                stringResource(R.string.settings_outfits_appearance_shape_uploading)
            } else {
                stringResource(R.string.settings_outfits_appearance_shape_baking)
            }
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLow,
                borderColor = cs.outlineVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shape_sync_progress_banner"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding)
                        .linkpointPoliteStatus(progressText, mergeDescendants = true),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    CrystalLoader(
                        modifier = Modifier.size(16.dp),
                        variant = CrystalLoaderVariant.Inline,
                        bounded = true,
                    )
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.primary,
                    )
                }
            }
        }

        syncState is AppearanceSyncState.Failed || activeError != null -> {
            val errorText = activeError ?: failedSyncMessage.orEmpty()
            val requiresSaveAsNew = (syncState as? AppearanceSyncState.Failed)?.requiresSaveAsNew == true
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.themedSubtleContainerTint(ContainerTone.ERROR),
                borderColor = cs.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shape_sync_error_banner"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        LinkpointIcons.Status.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = cs.error,
                    )
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onErrorContainer,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointPoliteStatus(),
                    )
                    if (requiresSaveAsNew) {
                        ThemedButton(
                            onClick = onSaveAsNew,
                            enabled = hydrated && isConnected,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_error_save_as_new"),
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_save_as_new_shape))
                        }
                    } else {
                        ThemedButton(
                            onClick = onRetrySync,
                            enabled = hydrated && isConnected,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_sync_retry_button"),
                        ) {
                            Text(stringResource(R.string.settings_outfits_appearance_retry))
                        }
                    }
                }
            }
        }

        !isConnected -> {
            val disconnectedMessage = stringResource(R.string.settings_outfits_appearance_shape_disconnected)
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.themedSubtleContainerTint(ContainerTone.ERROR),
                borderColor = cs.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shape_disconnected_banner"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        LinkpointIcons.Status.ErrorOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = cs.error,
                    )
                    Text(
                        text = disconnectedMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onErrorContainer,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointPoliteStatus(),
                    )
                }
            }
        }

        syncState is AppearanceSyncState.Succeeded -> {
            val successMessage = syncState.formatLocalized()
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainerLow,
                borderColor = cs.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shape_sync_success_banner"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .linkpointPoliteStatus(successMessage, mergeDescendants = true),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        LinkpointIcons.Status.CloudSynced,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = cs.primary,
                    )
                    Text(
                        text = successMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                    )
                }
            }
        }
    }
    xmlError?.let { errorText ->
        ThemedSurface(
            shape = MaterialTheme.shapes.small,
            containerColor = cs.themedSubtleContainerTint(ContainerTone.ERROR),
            borderColor = cs.error,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("shape_xml_error_banner"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = LocalLinkpointDensity.current.listSpacing,
                        end = LocalLinkpointDensity.current.microSpacing,
                        top = LocalLinkpointDensity.current.microSpacing,
                        bottom = LocalLinkpointDensity.current.microSpacing,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    LinkpointIcons.Status.ErrorOutline,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = cs.error,
                )
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onErrorContainer,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointPoliteStatus(),
                )
                ThemedIconButton(
                    onClick = onDismissXmlError,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("shape_xml_error_dismiss"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.settings_outfits_appearance_xml_import_dismiss_error_cd),
                        tint = cs.onErrorContainer,
                    )
                }
            }
        }
    }
    localStatus?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.labelMedium,
            color = cs.primary,
            modifier = Modifier.linkpointPoliteStatus(),
        )
    }
}

/**
 * Dockable half-sheet Body Shape Studio overlaid at the bottom of [WorldScreen] so residents can
 * orbit and view live 3D avatar morphs in the upper viewport while adjusting sliders below.
 */
@Composable
fun BodyShapeStudioSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val selfId = host.session.selfId
    DisposableEffect(host) {
        host.onBodyShapeStudioOpened()
        onDispose {
            host.onBodyShapeStudioClosed()
        }
    }
    var localExpanded by rememberSaveable { mutableStateOf(true) }
    val expanded = collapsedOverride?.let { !it } ?: localExpanded
    val toggleExpanded: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localExpanded = !localExpanded
        }
    }
    val draftState by host.appearanceDraft.state.collectAsStateWithLifecycle()
    val syncState by host.session.appearanceSyncState.collectAsStateWithLifecycle()
    val saveActive by host.session.appearanceSaveActive.collectAsStateWithLifecycle()
    val hasUnsavedShapeEdits = !syncState.isActive && !saveActive && draftState.hasDirtyLayerInSlot(WearableType.SHAPE)
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val canDismissNow: () -> Boolean = {
        // Read live state at click time, not the composition snapshot:
        // the discard guard must reflect the draft as it stands when
        // the resident triggers dismiss, even if a recomposition is pending.
        // Active session-scoped saves continue in the background so closing
        // the sheet does not abort the grid upload or prompt to discard.
        when {
            host.session.appearanceSyncState.value.isActive || host.session.appearanceSaveActive.value ->
                true

            host.appearanceDraft.state.value.hasDirtyLayerInSlot(WearableType.SHAPE) -> {
                showDiscardConfirm = true
                false
            }

            else -> true
        }
    }
    val requestClose: () -> Unit = {
        if (canDismissNow()) {
            onClose()
        }
    }
    RegisterDockedToolDismissGuard(canDismissNow)
    val sheetModifier = if (expanded) {
        modifier
            .fillMaxWidth()
            .then(if (embeddedInSheet) Modifier else Modifier.fillMaxHeight(0.55f))
            .testTag("body_shape_studio_sheet")
    } else {
        modifier
            .fillMaxWidth()
            .testTag("body_shape_studio_sheet")
    }

    ThemedToolPanel(
        title = stringResource(R.string.settings_outfits_appearance_body_shape_studio),
        accentColor = cs.primary,
        onClose = requestClose,
        closeTestTag = "shape_sheet_close",
        closeContentDescription = stringResource(R.string.settings_outfits_appearance_close_sheet),
        showBody = expanded,
        headerActions = {
            if (hasUnsavedShapeEdits) {
                StudioUnsavedEditsBadge(testTag = "shape_sheet_unsaved_indicator")
            }
            ThemedToolPanelCollapseButton(
                collapsed = !expanded,
                onToggle = toggleExpanded,
                testTag = "shape_sheet_toggle",
                expandContentDescription = stringResource(R.string.settings_outfits_appearance_expand_sheet),
                collapseContentDescription = stringResource(R.string.settings_outfits_appearance_collapse_sheet),
            )
        },
        embeddedInSheet = embeddedInSheet,
        modifier = sheetModifier,
    ) {
        BodyShapeStudioContent(
            host = host,
            compactHeader = true,
            manageAutoStandLifecycle = false,
            modifier = Modifier.weight(1f),
        )
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.settings_outfits_shape_discard_title),
            message = stringResource(R.string.settings_outfits_shape_discard_body),
            confirmLabel = stringResource(R.string.world_lsl_script_editor_discard_confirm),
            dismissLabel = stringResource(R.string.world_lsl_script_editor_discard_keep),
            onConfirm = {
                showDiscardConfirm = false
                val reverted = host.appearanceDraft.onRevert()
                applyShapePreviewToScene(host, selfId, reverted.previewParams)
                onClose()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "shape_sheet_discard_confirm",
            dismissTestTag = "shape_sheet_discard_cancel",
        )
    }
}

/** Localized display label for a shape-editor category; the category key itself stays the stable English id. */
@Composable
internal fun shapeCategoryLabel(category: String): String = when (category) {
    "Arms" -> stringResource(R.string.settings_outfits_appearance_shape_category_arms)
    "Body" -> stringResource(R.string.settings_outfits_appearance_shape_category_body)
    "Chin" -> stringResource(R.string.settings_outfits_appearance_shape_category_chin)
    "Ears" -> stringResource(R.string.settings_outfits_appearance_shape_category_ears)
    "Extremities" -> stringResource(R.string.settings_outfits_appearance_shape_category_extremities)
    "Eyes" -> stringResource(R.string.settings_outfits_appearance_shape_category_eyes)
    "Head" -> stringResource(R.string.settings_outfits_appearance_shape_category_head)
    "Legs" -> stringResource(R.string.settings_outfits_appearance_shape_category_legs)
    "Mouth" -> stringResource(R.string.settings_outfits_appearance_shape_category_mouth)
    "Nose" -> stringResource(R.string.settings_outfits_appearance_shape_category_nose)
    "Torso" -> stringResource(R.string.settings_outfits_appearance_shape_category_torso)
    VisualParams.PHYSICS_CAT_BREAST_BOUNCE -> stringResource(R.string.settings_outfits_appearance_physics_cat_breast_bounce)
    VisualParams.PHYSICS_CAT_BREAST_CLEAVAGE_SWAY -> stringResource(R.string.settings_outfits_appearance_physics_cat_breast_cleavage_sway)
    VisualParams.PHYSICS_CAT_BELLY_BOUNCE -> stringResource(R.string.settings_outfits_appearance_physics_cat_belly_bounce)
    VisualParams.PHYSICS_CAT_BUTT_BOUNCE_SWAY -> stringResource(R.string.settings_outfits_appearance_physics_cat_butt_bounce_sway)
    else -> category
}
