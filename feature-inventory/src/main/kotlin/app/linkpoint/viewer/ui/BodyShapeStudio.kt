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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.adaptivePanelListHeight
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.PoseStandControlCard
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.SliderNumericInputConfig
import app.linkpoint.viewer.ui.components.SliderNumericInputMode
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.rememberMovableHeaderSlot
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Number of control items emitted before `sliderItems()` in single-column mode (`shape_controls_slot`). */
private const val SINGLE_COLUMN_CONTROL_ITEM_COUNT = 1

/** True when Body Shape Studio's Sync to Grid action should be enabled. */
fun canSyncBodyShapeToGrid(
    hydrated: Boolean,
    isConnected: Boolean,
    syncState: AppearanceSyncState,
): Boolean = hydrated && isConnected && !syncState.isActive

/**
 * Shared reactive Body Shape editor content used both inside [OutfitsAppearanceScreen] and inside
 * the dockable [BodyShapeStudioSheet] half-sheet over [WorldScreen].
 */
@Composable
fun BodyShapeStudioContent(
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
    var selectedPresetId by rememberSaveable { mutableStateOf<BodyShapePresetId?>(null) }
    var morphFetchJob by remember { mutableStateOf<Job?>(null) }
    var manualSectionOverrides by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    val poseStandState by host.poseStandState.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme

    val wornShapeItem = remember(inv, wornWearables) { host.session.wornShapeInventoryItem(inv) }
    val wornShapeItemId = wornWearables[WearableType.SHAPE]?.lastOrNull()?.itemId ?: wornShapeItem?.id
    val savedShapeItems = remember(inv, wornShapeItemId) {
        BodyShapeEditorLogic.savedShapeInventoryItems(inv, excludeItemId = wornShapeItemId)
    }
    val liveHeightMetrics = remember(editorState.previewParams) {
        VisualParams.computeHeightMetrics(editorState.previewParams)
    }
    val defaultShapeFallback = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_default_shape_name", "My Shape"))
    val baseShapeName = remember(wornShapeItem, wornWearables, defaultShapeFallback) {
        wornShapeItem?.name?.takeIf { it.isNotBlank() }
            ?: wornWearables[WearableType.SHAPE]?.firstOrNull()?.name?.takeIf { it.isNotBlank() }
            ?: defaultShapeFallback
    }
    val defaultNewShapeName = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_edited_shape_name", "%1\$s (Edited)"), baseShapeName).take(63)

    val revertedMessage = stringResource(UiComponentsR.string.settings_outfits_appearance_reverted_shape)
    val restoredMessage = stringResource(UiComponentsR.string.settings_outfits_restored_shape_edits)
    val resetMessage = stringResource(UiComponentsR.string.settings_outfits_appearance_reset_local_shape)
    val disconnectedMessage = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_disconnected", "Disconnected from grid. Reconnect to save and sync your shape."))
    val undidMessage = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_undid_edit", "Undid last shape edit"))
    val redidMessage = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_redid_edit", "Redid shape edit"))
    val comparingBaselineMessage = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_comparing_baseline", "Comparing pre-edit baseline shape"))
    val showingCurrentEditsMessage = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_showing_current_edits", "Showing current shape edits"))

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

    fun handleApplyPreset(presetId: BodyShapePresetId) {
        val current = host.appearanceDraft.state.value
        if (!current.hydrated || isSyncInProgress) return
        val presetParams = BodyShapeEditorLogic.presetParams(presetId, current.isMale)
        val nextState = host.appearanceDraft.onApplyShapePreset(presetParams, itemId = wornShapeItemId)
        selectedPresetId = presetId
        applyParamsToScene(nextState.previewParams)
        syncError = null
        val presetLabel = ctx.getString(bodyShapePresetLabelRes(presetId))
        localStatus = ctx.getString(UiComponentsR.string.settings_outfits_appearance_preset_applied, presetLabel)
    }

    fun launchMorphTargetFetch(itemId: UUID?, assetId: UUID, name: String) {
        morphFetchJob?.cancel()
        host.appearanceDraft.onMorphTargetLoading(itemId = itemId, assetId = assetId, name = name)
        morphFetchJob = scope.launch {
            try {
                val wearable = host.session.fetchWearableAsset(assetId, WearableType.SHAPE)
                val targetParams = VisualParams.projectWearableSlot(
                    base = VisualParams.defaultParams(),
                    wearableType = WearableType.SHAPE,
                    wearable = wearable,
                )
                val nextState = host.appearanceDraft.onMorphTargetLoaded(
                    itemId = itemId,
                    assetId = assetId,
                    name = name,
                    wearable = wearable,
                    targetParams = targetParams,
                )
                applyParamsToScene(nextState.previewParams)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val reason = e.toUserFacingError(
                    context = ctx,
                    fallbackResId = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
                    logTag = "BodyShapeMorph",
                )
                val errorText = ctx.getString(
                    UiComponentsR.string.settings_outfits_appearance_morph_load_failed,
                    name,
                    reason,
                )
                val nextState = host.appearanceDraft.onMorphTargetLoadFailed(
                    itemId = itemId,
                    assetId = assetId,
                    name = name,
                    errorMessage = errorText,
                )
                applyParamsToScene(nextState.previewParams)
            }
        }
    }

    fun handleSelectMorphTarget(item: InventoryItem) {
        val assetId = item.assetId ?: return
        launchMorphTargetFetch(itemId = item.id, assetId = assetId, name = item.name)
    }

    fun handleRetryMorphTarget() {
        val morph = host.appearanceDraft.state.value.morphBlend
        val assetId = morph.targetAssetId ?: return
        val name = morph.targetName ?: return
        launchMorphTargetFetch(itemId = morph.targetItemId, assetId = assetId, name = name)
    }

    fun handleToggleMorphBlend() {
        val current = host.appearanceDraft.state.value
        if (current.morphBlend.active) {
            morphFetchJob?.cancel()
            val nextState = host.appearanceDraft.onCancelMorphBlend()
            applyParamsToScene(nextState.previewParams)
        } else {
            val nextState = host.appearanceDraft.onOpenMorphBlend()
            applyParamsToScene(nextState.previewParams)
        }
    }

    fun handleMorphFactorChanged(blendFactor: Float) {
        val nextState = host.appearanceDraft.onMorphBlendFactorChanged(blendFactor)
        applyParamsToScene(nextState.previewParams)
    }

    fun handleToggleMorphLockGroup(group: ShapeMorphLockGroup) {
        val nextState = host.appearanceDraft.onToggleMorphLockGroup(group)
        applyParamsToScene(nextState.previewParams)
    }

    fun handleConfirmMorphSexMismatch() {
        val nextState = host.appearanceDraft.onConfirmMorphSexMismatch()
        applyParamsToScene(nextState.previewParams)
    }

    fun handleCancelMorphBlend() {
        morphFetchJob?.cancel()
        val nextState = host.appearanceDraft.onCancelMorphBlend()
        applyParamsToScene(nextState.previewParams)
        localStatus = ctx.getString(UiComponentsR.string.settings_outfits_appearance_morph_cancelled)
    }

    fun handleApplyMorphBlend() {
        val beforeMorph = host.appearanceDraft.state.value.morphBlend
        val pct = (beforeMorph.blendFactor * 100f).roundToInt().coerceIn(0, 100)
        val targetName = beforeMorph.targetName.orEmpty()
        val nextState = host.appearanceDraft.onApplyMorphBlend(itemId = wornShapeItemId)
        selectedPresetId = null
        applyParamsToScene(nextState.previewParams)
        syncError = null
        localStatus = ctx.getString(UiComponentsR.string.settings_outfits_appearance_morph_applied, pct, targetName)
    }

    fun handleRevert() {
        val current = host.appearanceDraft.state.value
        val settled = current.onSliderDragFinished()
        val shapeItemId = wornShapeItem?.id ?: wornWearables[WearableType.SHAPE]?.lastOrNull()?.itemId
        val previousWearable = current.activeWearableFor(WearableType.SHAPE, shapeItemId)
            ?: current.activeWearableFor(WearableType.SHAPE)
        val previousParams = current.params.copyOf()
        val wasSlotDirty = current.hasDirtyLayerInSlot(WearableType.SHAPE)
        val previousUndoStack = settled.undoStack
        val previousRedoStack = settled.redoStack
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
        val expectedSlotRevision = nextState.slotRevisionFor(WearableType.SHAPE, shapeItemId)
        applyParamsToScene(nextState.previewParams)
        syncError = null
        localStatus = revertedMessage
        val msg = ctx.getString(UiComponentsR.string.settings_outfits_revert_shape_undo)
        val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
        scope.launch {
            val _ = showUndoSnackbar(snack, msg, undoLabel) {
                val beforeRestore = host.appearanceDraft.state.value
                val restored = host.appearanceDraft.restoreSlotSnapshot(
                    slot = WearableType.SHAPE,
                    previousWearable = previousWearable,
                    previousParams = previousParams,
                    wasSlotDirty = wasSlotDirty,
                    itemId = shapeItemId,
                    expectedSlotRevision = expectedSlotRevision,
                    previousUndoStack = previousUndoStack,
                    previousRedoStack = previousRedoStack,
                )
                if (restored === beforeRestore) return@showUndoSnackbar
                applyParamsToScene(restored.params)
                localStatus = restoredMessage
            }
        }
    }

    fun handleResetNeutral() {
        val current = host.appearanceDraft.state.value
        val settled = current.onSliderDragFinished()
        val shapeItemId = wornShapeItem?.id ?: wornWearables[WearableType.SHAPE]?.lastOrNull()?.itemId
        val previousWearable = current.activeWearableFor(WearableType.SHAPE, shapeItemId)
            ?: current.activeWearableFor(WearableType.SHAPE)
        val previousParams = current.params.copyOf()
        val wasSlotDirty = current.hasDirtyLayerInSlot(WearableType.SHAPE)
        val previousUndoStack = settled.undoStack
        val previousRedoStack = settled.redoStack
        val nextState = host.appearanceDraft.onResetNeutral(itemId = shapeItemId)
        val expectedSlotRevision = nextState.slotRevisionFor(WearableType.SHAPE, shapeItemId)
        applyParamsToScene(nextState.previewParams)
        syncError = null
        localStatus = resetMessage
        val msg = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_reset_shape_undo", "Reset body shape sliders to neutral"))
        val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
        scope.launch {
            val _ = showUndoSnackbar(snack, msg, undoLabel) {
                val beforeRestore = host.appearanceDraft.state.value
                val restored = host.appearanceDraft.restoreSlotSnapshot(
                    slot = WearableType.SHAPE,
                    previousWearable = previousWearable,
                    previousParams = previousParams,
                    wasSlotDirty = wasSlotDirty,
                    itemId = shapeItemId,
                    expectedSlotRevision = expectedSlotRevision,
                    previousUndoStack = previousUndoStack,
                    previousRedoStack = previousRedoStack,
                )
                if (restored === beforeRestore) return@showUndoSnackbar
                applyParamsToScene(restored.params)
                localStatus = restoredMessage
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
        val fallbackFailedMessage = ctx.getString(UiComponentsR.string.settings_outfits_appearance_shape_save_failed)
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
                fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("settings_outfits_error_shape_sync_failed", "Shape sync failed.")),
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
                fallbackError = ctx.getString(ViewerResourceBridge.stringResByName("bom_layer_error_rebake_unavailable", "Rebake unavailable")),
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
    val configuration = LocalConfiguration.current
    val trimmedQuery = searchQuery.trim()
    val grouped = remember(trimmedQuery, selectedCategory, isMale, configuration) {
        BodyShapeEditorLogic.visibleGroupedSliders(
            slot = WearableType.SHAPE,
            selectedCategory = selectedCategory,
            query = trimmedQuery,
            isMale = isMale,
            labelResolver = { visualParamLabel(ctx, it) },
            categoryResolver = { appearanceCategoryLabel(ctx, it) },
        )
    }

    val controlsListState = rememberLazyListState()
    val shapeListState = rememberLazyListState()
    val adaptiveSheetSpec = LocalAdaptiveSheetSpec.current
    val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
    val useTwoColumnLayout = adaptiveSheetSpec.twoColumn && !unifiedScroll
    val searchFocusController = rememberMovableFocusController(useTwoColumnLayout)
    BodyShapeSearchScrollAndFoldEffect(
        trimmedQuery = trimmedQuery,
        hasGroupedResults = grouped.isNotEmpty(),
        useTwoColumnLayout = useTwoColumnLayout,
        shapeListState = shapeListState,
    )
    val listContentPadding = PaddingValues(
        horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
        vertical = if (compactHeader) LocalLinkpointDensity.current.menuItemVerticalPadding else LocalLinkpointDensity.current.menuItemHorizontalPadding,
    )
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val utilitiesExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
        sectionId = AppearanceEditorsDeclutterLogic.SECTION_UTILITIES,
        manualOverrides = manualSectionOverrides,
    )
    val controlsContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            val headerContent: @Composable () -> Unit = {
                BodyShapePrimaryHeaderBar(
                    editorState = editorState,
                    isConnected = isConnected,
                    isSyncInProgress = isSyncInProgress,
                    onUndo = ::handleUndo,
                    onRedo = ::handleRedo,
                    onToggleCompare = ::handleToggleCompare,
                    onSyncToGrid = ::handleSyncToGrid,
                    onRevert = ::handleRevert,
                    onPoseStand = {
                        manualSectionOverrides = manualSectionOverrides + (AppearanceEditorsDeclutterLogic.SECTION_UTILITIES to true)
                    },
                    onResetNeutral = ::handleResetNeutral,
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
                if (editorState.morphBlend.active) {
                    BodyShapeMorphBlenderCard(
                        editorState = editorState,
                        baseShapeName = baseShapeName,
                        savedShapeItems = savedShapeItems,
                        isSyncInProgress = isSyncInProgress,
                        onSelectTarget = ::handleSelectMorphTarget,
                        onRetryTarget = ::handleRetryMorphTarget,
                        onBlendFactorChanged = ::handleMorphFactorChanged,
                        onToggleLockGroup = ::handleToggleMorphLockGroup,
                        onConfirmSexMismatch = ::handleConfirmMorphSexMismatch,
                        onCancel = ::handleCancelMorphBlend,
                        onApply = ::handleApplyMorphBlend,
                    )
                }
                ThemedAccordionSection(
                    title = stringResource(ViewerResourceBridge.stringResByName("world_quick_prefs_section_pose_stand", "Pose Stand")),
                    expanded = utilitiesExpanded,
                    onToggle = {
                        manualSectionOverrides = manualSectionOverrides + (
                            AppearanceEditorsDeclutterLogic.SECTION_UTILITIES to !utilitiesExpanded
                            )
                    },
                    hasActiveOverride = poseStandState.active || editorState.morphBlend.active,
                    modifier = Modifier.testTag("shape_utilities_accordion"),
                ) {
                    PoseStandControlCard(
                        host = host,
                        tagPrefix = "shape_studio",
                        showAutoStandToggle = true,
                        embeddedInAccordion = true,
                    )
                    BodyShapeHeightCalibrationCard(metrics = liveHeightMetrics)
                    BodyShapePresetChipsRow(
                        selectedPresetId = selectedPresetId,
                        enabled = BodyShapeEditorLogic.canEditBodyShapeSliders(editorState.hydrated, isSyncInProgress),
                        onSelectPreset = ::handleApplyPreset,
                    )
                    val blendStateDesc = if (editorState.morphBlend.active) {
                        stringResource(UiComponentsR.string.settings_outfits_appearance_blend_active_state)
                    } else {
                        stringResource(UiComponentsR.string.settings_outfits_appearance_blend_inactive_state)
                    }
                    ThemedButton(
                        onClick = ::handleToggleMorphBlend,
                        variant = if (editorState.morphBlend.active) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                        enabled = editorState.hydrated && !isSyncInProgress,
                        contentPadding = PaddingValues(
                            horizontal = LocalLinkpointDensity.current.listSpacing,
                            vertical = LocalLinkpointDensity.current.compactSpacing,
                        ),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { stateDescription = blendStateDesc }
                            .testTag("shape_blend"),
                    ) {
                        Icon(LinkpointIcons.System.SlidersHorizontal, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                        Text(text = stringResource(UiComponentsR.string.settings_outfits_appearance_blend))
                    }
                }
            }
            if (compactHeader) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_live_shape_morphs", "Live Shape Morphs")),
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                    )
                    headerContent()
                }
            } else {
                ThemedToolPanel(
                    title = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_live_shape_morphs", "Live Shape Morphs")),
                    subtitle = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_live_shape_subtitle", "Updates fitted-mesh collision volumes locally & syncs VisualParams to the grid")),
                    headerActions = if (onOpenLivePreview != null) {
                        {
                            ThemedChip(
                                label = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_live_3d_preview", "Live 3D Preview")),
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
                    headerContent()
                }
            }

            BodyShapeSearchField(
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                sexFilteredCount = sexFilteredCount,
                searchFocusController = searchFocusController,
                worldInput = host.worldInput,
            )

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
                        manualSectionOverrides = manualSectionOverrides - "category_$category"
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
    }
    val sliderItems: LazyListScope.() -> Unit = {
        if (grouped.isEmpty()) {
            item(key = "shape_no_matches") {
                LinkpointStateBlock(
                    kind = StateBlockKind.EMPTY,
                    surface = StateBlockSurface.CARD,
                    icon = LinkpointIcons.Status.NoResults,
                    title = stringResource(UiComponentsR.string.settings_outfits_appearance_shape_search_empty_title),
                    message = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_search_empty", "No shape sliders match \\\"%1\$s\\\"."), trimmedQuery),
                    actionLabel = if (searchQuery.isNotEmpty()) {
                        stringResource(ViewerResourceBridge.stringResByName("world_places_clear_search", "Clear search"))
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
            val accordionGroups = if (trimmedQuery.isEmpty()) {
                val ordered = LinkedHashMap<String, List<ShapeSliderSpec>>()
                allGrouped[selectedCategory]?.let { ordered[selectedCategory] = it }
                for ((cat, list) in allGrouped) {
                    if (cat != selectedCategory) {
                        ordered[cat] = list
                    }
                }
                ordered
            } else {
                grouped
            }
            for ((category, sliders) in accordionGroups) {
                val sectionKey = "category_$category"
                val isCategoryExpanded = AppearanceEditorsDeclutterLogic.isAppearanceSectionExpanded(
                    sectionId = sectionKey,
                    isActiveCategory = category == selectedCategory,
                    hasMatchingSearchResults = sliders.isNotEmpty(),
                    searchQuery = trimmedQuery,
                    manualOverrides = manualSectionOverrides,
                )
                val modifiedCount = sliders.count { editorState.isSliderModifiedFromBaseline(it) }
                item(key = "shape_cat_$category") {
                    ThemedAccordionSection(
                        title = shapeCategoryLabel(category),
                        expanded = isCategoryExpanded,
                        onToggle = {
                            manualSectionOverrides = manualSectionOverrides + (sectionKey to !isCategoryExpanded)
                        },
                        count = sliders.size,
                        activeCount = modifiedCount,
                        activeBadgeText = modifiedCount.takeIf { it > 0 }?.let { count ->
                            val badgeRes = ViewerResourceBridge.pluralResByName(
                                "world_poser_modified_badge_legend",
                                "%1\$d modified",
                                "%1\$d modified",
                            )
                            pluralStringResource(badgeRes, count, count)
                        },
                        countBadgeTestTag = "shape_cat_count_$category",
                        activeBadgeTestTag = "shape_cat_modified_$category",
                        modifier = Modifier.testTag("shape_cat_accordion_$category"),
                    ) {
                        sliders.forEach { spec ->
                            val value = VisualParams.readSlider(editorState.params, spec)
                            val isWearableHover = spec.id == VisualParams.PARAM_ID_HOVER
                            val isHeightAffecting = spec.id in VisualParams.HEIGHT_AFFECTING_PARAM_IDS
                            val isModified = editorState.isSliderModifiedFromBaseline(spec)
                            val localizedLabel = visualParamLabel(spec)
                            val baseSummary = BodyShapeEditorLogic.sliderSummaryRes(spec)?.let { stringResource(it) }
                            val heightSummary = if (isHeightAffecting) {
                                val headsStr = stringResource(
                                    UiComponentsR.string.settings_outfits_appearance_proportion_heads,
                                    liveHeightMetrics.headToBodyRatio,
                                )
                                stringResource(
                                    UiComponentsR.string.settings_outfits_appearance_height_slider_summary,
                                    liveHeightMetrics.formatMetric(),
                                    liveHeightMetrics.formatImperial(),
                                    headsStr,
                                )
                            } else {
                                null
                            }
                            val combinedSummary = listOfNotNull(heightSummary, baseSummary).joinToString(" · ").ifEmpty { null }
                            ThemedLabeledSlider(
                                label = if (trimmedQuery.isNotEmpty()) "$localizedLabel (${shapeCategoryLabel(spec.category)})" else localizedLabel,
                                value = value,
                                onValueChange = { nextVal ->
                                    selectedPresetId = null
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
                                summary = combinedSummary,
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
                                            ViewerResourceBridge.stringResByName("settings_outfits_appearance_reset_slider_status", "Reset %1\$s to baseline"),
                                            localizedLabel,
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
        }
    }
    Box(modifier = if (unifiedScroll) modifier.fillMaxWidth() else modifier.fillMaxSize()) {
        BodyShapeStudioTwoPaneContainer(
            controlsListState = controlsListState,
            shapeListState = shapeListState,
            listContentPadding = listContentPadding,
            listSpacing = listSpacing,
            useTwoColumnLayout = useTwoColumnLayout,
            unifiedScroll = unifiedScroll,
            controlsContent = controlsContent,
            sliderItems = sliderItems,
        )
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
private fun BodyShapeSearchField(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    sexFilteredCount: Int,
    searchFocusController: app.linkpoint.viewer.ui.components.MovableFocusController?,
    worldInput: app.linkpoint.viewer.input.WorldInputController,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .movableFocusPreserving(searchFocusController),
    ) {
        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            accessibilityLabel = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_search_label", "Search shape sliders")),
            placeholder = {
                Text(
                    pluralStringResource(
                        ViewerResourceBridge.pluralResByName("settings_outfits_appearance_shape_search_placeholder", "Search %1\$d shape slider…", "Search %1\$d shape sliders…"),
                        sexFilteredCount,
                        sexFilteredCount,
                    ),
                )
            },
            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    ThemedIconButton(
                        onClick = { onSearchQueryChange("") },
                        modifier = Modifier.testTag("shape_slider_search_clear"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Close,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_search_clear_cd", "Clear search")),
                        )
                    }
                }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(worldInput)
                .testTag("shape_slider_search"),
        )
    }
}

@Composable
private fun BodyShapeSearchScrollAndFoldEffect(
    trimmedQuery: String,
    hasGroupedResults: Boolean,
    useTwoColumnLayout: Boolean,
    shapeListState: androidx.compose.foundation.lazy.LazyListState,
) {
    var lastScrolledQuery by remember { mutableStateOf("") }
    LaunchedEffect(trimmedQuery, useTwoColumnLayout) {
        // Single-column search scrolls past the movable controls item to the first matching
        // category accordion when the query changes; layout-only folds preserve index 0 so
        // focused search controls stay composed and visible.
        if (trimmedQuery.isNotEmpty() && hasGroupedResults) {
            if (useTwoColumnLayout) {
                shapeListState.scrollToItem(0)
            } else if (trimmedQuery != lastScrolledQuery) {
                shapeListState.scrollToItem(SINGLE_COLUMN_CONTROL_ITEM_COUNT)
            }
            lastScrolledQuery = trimmedQuery
        } else {
            lastScrolledQuery = ""
        }
    }
    PreserveScrollTopOnFold(
        folded = !useTwoColumnLayout,
        isAtTop = { shapeListState.firstVisibleItemIndex == 0 && shapeListState.firstVisibleItemScrollOffset == 0 },
        requestScrollToTop = { shapeListState.requestScrollToItem(0) },
    )
}

@Composable
private fun BodyShapeStudioTwoPaneContainer(
    controlsListState: androidx.compose.foundation.lazy.LazyListState,
    shapeListState: androidx.compose.foundation.lazy.LazyListState,
    listContentPadding: PaddingValues,
    listSpacing: androidx.compose.ui.unit.Dp,
    useTwoColumnLayout: Boolean,
    unifiedScroll: Boolean,
    controlsContent: @Composable () -> Unit,
    sliderItems: LazyListScope.() -> Unit,
) {
    val movableControlsSlot = rememberMovableHeaderSlot(transitionKey = useTwoColumnLayout) {
        controlsContent()
    }
    Layout(
        modifier = (if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
            .then(if (useTwoColumnLayout) Modifier.testTag("body_shape_two_column") else Modifier),
        content = {
            if (useTwoColumnLayout) {
                LazyColumn(
                    state = controlsListState,
                    modifier = Modifier.testTag("shape_studio_controls_column"),
                    contentPadding = listContentPadding,
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    item(key = "shape_controls_slot", contentType = "movable_foldable_header") {
                        movableControlsSlot()
                    }
                }
            }
            LazyColumn(
                state = shapeListState,
                modifier = if (unifiedScroll && !useTwoColumnLayout) {
                    Modifier
                        .fillMaxWidth()
                        .adaptivePanelListHeight(fallbackMaxHeight = 360.dp)
                        .testTag("shape_studio_list")
                } else {
                    Modifier.testTag("shape_studio_list")
                },
                contentPadding = listContentPadding,
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                if (!useTwoColumnLayout) {
                    item(key = "shape_controls_slot", contentType = "movable_foldable_header") {
                        movableControlsSlot()
                    }
                }
                sliderItems()
            }
        },
    ) { measurables, constraints ->
        if (useTwoColumnLayout && measurables.size == 2) {
            val spacingPx = listSpacing.roundToPx()
            val totalWidth = constraints.maxWidth
            val availableWidth = (totalWidth - spacingPx).coerceAtLeast(0)
            val controlsWidth = (availableWidth * 0.42f).roundToInt()
            val slidersWidth = (availableWidth - controlsWidth).coerceAtLeast(0)
            // Measure slidersPane FIRST so unfolding from single-column releases
            // movableControlsSlot from shape_studio_list before controlsPane claims it.
            val slidersPlaceable = measurables[1].measure(
                constraints.copy(minWidth = slidersWidth, maxWidth = slidersWidth),
            )
            val controlsPlaceable = measurables[0].measure(
                constraints.copy(minWidth = controlsWidth, maxWidth = controlsWidth),
            )
            val height = maxOf(controlsPlaceable.height, slidersPlaceable.height)
                .coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(totalWidth, height) {
                controlsPlaceable.placeRelative(0, 0)
                slidersPlaceable.placeRelative(controlsWidth + spacingPx, 0)
            }
        } else {
            val slidersPlaceable = measurables.last().measure(constraints)
            layout(slidersPlaceable.width, slidersPlaceable.height) {
                slidersPlaceable.placeRelative(0, 0)
            }
        }
    }
}

@Composable
fun BodyShapeHistoryBar(
    editorState: BodyShapeEditorState,
    isSyncInProgress: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleCompare: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleBlend: (() -> Unit)? = null,
) {
    val undoStateDesc = if (editorState.canUndo) {
        val count = editorState.undoStack.size + if (editorState.dragStartSnapshot != null) 1 else 0
        stringResource(UiComponentsR.string.settings_outfits_appearance_undo_available_state, count)
    } else {
        stringResource(UiComponentsR.string.settings_outfits_appearance_undo_unavailable_state)
    }
    val redoStateDesc = if (editorState.canRedo) {
        stringResource(UiComponentsR.string.settings_outfits_appearance_redo_available_state, editorState.redoStack.size)
    } else {
        stringResource(UiComponentsR.string.settings_outfits_appearance_redo_unavailable_state)
    }
    val compareStateDesc = if (editorState.comparingBaseline) {
        stringResource(UiComponentsR.string.settings_outfits_appearance_compare_active_state)
    } else {
        stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_compare_inactive_state", "Showing current edits"))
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
            Text(text = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_undo", "Undo")))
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
            Text(text = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_redo", "Redo")))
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
            Text(text = stringResource(UiComponentsR.string.settings_outfits_appearance_compare))
        }
        if (onToggleBlend != null) {
            val blendStateDesc = if (editorState.morphBlend.active) {
                stringResource(UiComponentsR.string.settings_outfits_appearance_blend_active_state)
            } else {
                stringResource(UiComponentsR.string.settings_outfits_appearance_blend_inactive_state)
            }
            ThemedButton(
                onClick = onToggleBlend,
                variant = if (editorState.morphBlend.active) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                enabled = editorState.hydrated && !isSyncInProgress,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { stateDescription = blendStateDesc }
                    .testTag("shape_blend"),
            ) {
                Icon(LinkpointIcons.System.SlidersHorizontal, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
                Text(text = stringResource(UiComponentsR.string.settings_outfits_appearance_blend))
            }
        }
    }
}

@Composable
private fun BodyShapePrimaryHeaderBar(
    editorState: BodyShapeEditorState,
    isConnected: Boolean,
    isSyncInProgress: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleCompare: () -> Unit,
    onSyncToGrid: () -> Unit,
    onRevert: () -> Unit,
    onPoseStand: () -> Unit,
    onResetNeutral: () -> Unit,
    onSaveAsNew: () -> Unit,
    onExportXml: () -> Unit,
    onImportXml: () -> Unit,
) {
    val canPersist = editorState.hydrated && isConnected && !isSyncInProgress
    var overflowExpanded by remember { mutableStateOf(false) }
    val undoStateDesc = if (editorState.canUndo) {
        val count = editorState.undoStack.size + if (editorState.dragStartSnapshot != null) 1 else 0
        stringResource(UiComponentsR.string.settings_outfits_appearance_undo_available_state, count)
    } else {
        stringResource(UiComponentsR.string.settings_outfits_appearance_undo_unavailable_state)
    }
    val redoStateDesc = if (editorState.canRedo) {
        stringResource(UiComponentsR.string.settings_outfits_appearance_redo_available_state, editorState.redoStack.size)
    } else {
        stringResource(UiComponentsR.string.settings_outfits_appearance_redo_unavailable_state)
    }
    val compareStateDesc = if (editorState.comparingBaseline) {
        stringResource(UiComponentsR.string.settings_outfits_appearance_compare_active_state)
    } else {
        stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_compare_inactive_state", "Showing current edits"))
    }
    val moreLabel = stringResource(UiComponentsR.string.outfits_action_more)

    ThemedFlowActionRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("shape_history_bar"),
        horizontalSpacing = 8.dp,
        verticalSpacing = 6.dp,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedButton(
            onClick = onUndo,
            variant = ThemedButtonVariant.OUTLINED,
            enabled = editorState.canUndo && !isSyncInProgress,
            contentPadding = PaddingValues(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointDensity.current.compactSpacing,
            ),
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { stateDescription = undoStateDesc }
                .testTag("shape_undo"),
        ) {
            Icon(LinkpointIcons.Action.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_undo", "Undo")),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onRedo,
            variant = ThemedButtonVariant.OUTLINED,
            enabled = editorState.canRedo && !isSyncInProgress,
            contentPadding = PaddingValues(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointDensity.current.compactSpacing,
            ),
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { stateDescription = redoStateDesc }
                .testTag("shape_redo"),
        ) {
            Icon(LinkpointIcons.Action.Redo, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_redo", "Redo")),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onToggleCompare,
            variant = if (editorState.comparingBaseline) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
            enabled = editorState.canCompare && !isSyncInProgress,
            contentPadding = PaddingValues(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointDensity.current.compactSpacing,
            ),
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { stateDescription = compareStateDesc }
                .testTag("shape_compare"),
        ) {
            Icon(LinkpointIcons.Action.Compare, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.size(LocalLinkpointDensity.current.microSpacing))
            Text(
                text = stringResource(UiComponentsR.string.settings_outfits_appearance_compare),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onSyncToGrid,
            enabled = canPersist,
            contentPadding = PaddingValues(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = LocalLinkpointDensity.current.compactSpacing,
            ),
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
            Text(
                text = stringResource(UiComponentsR.string.settings_outfits_appearance_sync_to_grid),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ThemedButton(
            onClick = onRevert,
            variant = ThemedButtonVariant.OUTLINED,
            enabled = editorState.canRevert && !isSyncInProgress,
            contentPadding = PaddingValues(
                horizontal = LocalLinkpointDensity.current.screenPadding,
                vertical = LocalLinkpointDensity.current.compactSpacing,
            ),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("shape_revert"),
        ) {
            Text(
                text = stringResource(UiComponentsR.string.settings_outfits_appearance_revert),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            ThemedIconButton(
                onClick = { overflowExpanded = !overflowExpanded },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics { contentDescription = moreLabel }
                    .linkpointExpandableSemantics(expanded = overflowExpanded)
                    .testTag("shape_header_overflow_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.MoreVertical,
                    contentDescription = null,
                )
            }
            ThemedDropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = { overflowExpanded = false },
                modifier = Modifier.testTag("shape_header_overflow_menu"),
            ) {
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("world_quick_prefs_section_pose_stand", "Pose Stand")),
                        )
                    },
                    leadingIcon = {
                        Icon(LinkpointIcons.Avatar.Stand, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    onClick = {
                        overflowExpanded = false
                        onPoseStand()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shape_overflow_pose_stand"),
                )
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_reset_neutral", "Reset Neutral")),
                        )
                    },
                    leadingIcon = {
                        Icon(LinkpointIcons.Action.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = editorState.hydrated && !isSyncInProgress,
                    onClick = {
                        overflowExpanded = false
                        onResetNeutral()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shape_reset_defaults"),
                )
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_save_as_new_shape", "Save as New Shape")),
                        )
                    },
                    leadingIcon = {
                        Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = canPersist,
                    onClick = {
                        overflowExpanded = false
                        onSaveAsNew()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shape_save_as_new"),
                )
                ThemedHorizontalDivider()
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(UiComponentsR.string.settings_outfits_appearance_xml_export),
                        )
                    },
                    leadingIcon = {
                        Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = editorState.hydrated && !isSyncInProgress,
                    onClick = {
                        overflowExpanded = false
                        onExportXml()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shape_export_xml"),
                )
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(UiComponentsR.string.settings_outfits_appearance_xml_import),
                        )
                    },
                    leadingIcon = {
                        Icon(LinkpointIcons.Action.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    enabled = editorState.hydrated && !isSyncInProgress,
                    onClick = {
                        overflowExpanded = false
                        onImportXml()
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shape_import_xml"),
                )
            }
        }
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
        val hydratingText = stringResource(UiComponentsR.string.settings_outfits_appearance_hydrating_shape)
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
                stringResource(UiComponentsR.string.settings_outfits_appearance_shape_uploading)
            } else {
                stringResource(UiComponentsR.string.settings_outfits_appearance_shape_baking)
            }
            ThemedInlineStatusBanner(
                message = progressText,
                tone = StatusBadgeTone.PRIMARY,
                icon = null,
                leadingContent = {
                    CrystalLoader(
                        modifier = Modifier.size(16.dp),
                        variant = CrystalLoaderVariant.Inline,
                        bounded = true,
                    )
                },
                liveRegionAnnouncement = progressText,
                modifier = Modifier.testTag("shape_sync_progress_banner"),
            )
        }

        syncState is AppearanceSyncState.Failed || activeError != null -> {
            val errorText = activeError ?: failedSyncMessage.orEmpty()
            val requiresSaveAsNew = (syncState as? AppearanceSyncState.Failed)?.requiresSaveAsNew == true
            ThemedInlineStatusBanner(
                message = errorText,
                tone = StatusBadgeTone.ERROR,
                icon = LinkpointIcons.Status.ErrorOutline,
                modifier = Modifier.testTag("shape_sync_error_banner"),
                trailingAction = {
                    if (requiresSaveAsNew) {
                        ThemedButton(
                            onClick = onSaveAsNew,
                            enabled = hydrated && isConnected,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shape_error_save_as_new"),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_save_as_new_shape", "Save as New Shape")))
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
                            Text(stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_retry", "Retry")))
                        }
                    }
                },
            )
        }

        !isConnected -> {
            val disconnectedMessage = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_shape_disconnected", "Disconnected from grid. Reconnect to save and sync your shape."))
            ThemedInlineStatusBanner(
                message = disconnectedMessage,
                tone = StatusBadgeTone.ERROR,
                icon = LinkpointIcons.Status.ErrorOutline,
                modifier = Modifier.testTag("shape_disconnected_banner"),
            )
        }

        syncState is AppearanceSyncState.Succeeded -> {
            val successMessage = syncState.formatLocalized()
            ThemedInlineStatusBanner(
                message = successMessage,
                tone = StatusBadgeTone.PRIMARY,
                icon = LinkpointIcons.Status.CloudSynced,
                textStyle = MaterialTheme.typography.labelMedium,
                liveRegionAnnouncement = successMessage,
                modifier = Modifier.testTag("shape_sync_success_banner"),
            )
        }
    }
    xmlError?.let { errorText ->
        ThemedInlineStatusBanner(
            message = errorText,
            tone = StatusBadgeTone.ERROR,
            icon = LinkpointIcons.Status.ErrorOutline,
            modifier = Modifier.testTag("shape_xml_error_banner"),
            trailingAction = {
                ThemedIconButton(
                    onClick = onDismissXmlError,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("shape_xml_error_dismiss"),
                ) {
                    Icon(
                        LinkpointIcons.Action.Close,
                        contentDescription = stringResource(UiComponentsR.string.settings_outfits_appearance_xml_import_dismiss_error_cd),
                        tint = cs.error,
                    )
                }
            },
        )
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
        title = stringResource(UiComponentsR.string.settings_outfits_appearance_body_shape_studio),
        accentColor = cs.primary,
        onClose = requestClose,
        closeTestTag = "shape_sheet_close",
        closeContentDescription = stringResource(UiComponentsR.string.settings_outfits_appearance_close_sheet),
        showBody = expanded,
        headerActions = {
            if (hasUnsavedShapeEdits) {
                StudioUnsavedEditsBadge(testTag = "shape_sheet_unsaved_indicator")
            }
            ThemedToolPanelCollapseButton(
                collapsed = !expanded,
                onToggle = toggleExpanded,
                testTag = "shape_sheet_toggle",
                expandContentDescription = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_expand_sheet", "Expand shape sheet")),
                collapseContentDescription = stringResource(ViewerResourceBridge.stringResByName("settings_outfits_appearance_collapse_sheet", "Collapse shape sheet")),
            )
        },
        embeddedInSheet = embeddedInSheet,
        modifier = sheetModifier,
    ) {
        val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
        BodyShapeStudioContent(
            host = host,
            compactHeader = true,
            manageAutoStandLifecycle = false,
            modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.weight(1f),
        )
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(UiComponentsR.string.settings_outfits_shape_discard_title),
            message = stringResource(UiComponentsR.string.settings_outfits_shape_discard_body),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_confirm", "Discard")),
            dismissLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_keep", "Keep editing")),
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

/** Localized display label for an appearance category; the category key itself stays the stable English id. */
@Composable
fun shapeCategoryLabel(category: String): String = appearanceCategoryLabelResOrNull(category)?.let { stringResource(it) } ?: category

/** Localized display label for a visual parameter slider; falls back to canonical English [ShapeSliderSpec.label]. */
@Composable
fun visualParamLabel(spec: ShapeSliderSpec): String = visualParamLabelResOrNull(spec.id)?.let { stringResource(it) } ?: spec.label

/** Localized display label for a wearable texture slot; falls back to canonical English [WearableTextureSlotSpec.label]. */
@Composable
fun wearableTextureSlotLabel(slot: WearableTextureSlotSpec): String = wearableTextureSlotLabelResOrNull(slot.teIndex)?.let { stringResource(it) } ?: slot.label
