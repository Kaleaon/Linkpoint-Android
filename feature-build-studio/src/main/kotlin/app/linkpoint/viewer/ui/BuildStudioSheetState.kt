package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Resources
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.DesktopBuildCommand
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.EditHistoryStack
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.rememberBuildStudioUndoState
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Stable
internal class BuildStudioSheetState(
    val host: ViewerHost,
    val selectedObject: SimObject?,
    val selectedObjectId: Long?,
    val objId: UUID?,
    val resources: Resources,
    val scope: CoroutineScope,
    val performHaptic: (HapticEffect) -> Unit,
    val isConnected: Boolean,
    val showSelectionBeam: Boolean,
    val disconnectedMsg: String,
    val backend: LiveSessionBuildBackend,
    val undoAppliedByKind: Map<BuildEditKind, String>,
    val redoAppliedByKind: Map<BuildEditKind, String>,
    val rlvaAllowsRez: Boolean,
    val rlvaAllowsEdit: Boolean,
    val rlvaAllowsViewNote: Boolean,
    val rlvaAllowsViewScript: Boolean,
    val assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    val liveSelectedObject: SimObject?,
    val isChildPrim: Boolean,
    val inspectInfo: ObjectInspectInfo?,
    val isObjectLocked: Boolean,
    val activeGroupId: UUID?,
    val canModifyObject: Boolean,
    val canMutateContents: Boolean,
    val readOnlyObjectMsg: String,
    val hasUpdateNotecardTaskCap: Boolean,
    val objectCostController: ObjectCostUiController,
    val availableTabs: List<BuildStudioTab>,
    val activeTab: BuildStudioTab,
    val tabScrollState: ScrollState,
    val sectionState: BuildStudioSectionState,
    val shapeClipboard: BuildShapeClipboard?,
    val copyWearFeedback: AsyncActionFeedback,
    val copyingContents: Boolean,
    val editingScript: TaskInventoryItem?,
    val effectiveSelectedIds: List<Long>,
    val canLink: Boolean,
    val rootLocalId: Long?,
    val collapsed: Boolean,
    val toggleCollapsed: () -> Unit,
    val undoState: app.linkpoint.viewer.ui.components.BuildStudioUndoState,
    val activeHistory: EditHistoryStack<BuildObjectSnapshot>?,
    val batchPositionHistory: BuildBatchPositionHistory,
    val baselineObject: SimObject?,
    val initialEuler: Vec3,
    val gridSettings: BuildGridSettings,
    val defaultCreationPermissions: DefaultCreationPermissions,
    val posSizeDecimals: Int,
    val rotDecimals: Int,
    val transformFields: BuildStudioTransformFields,
    val extendedFields: BuildStudioExtendedFields,
    val historyRevision: Int,
    val batchCreationHistory: BuildBatchCreationHistory,
    val undoRedoUi: BuildUndoRedoUiState,
    val hasUnsavedEdits: Boolean,
    val showGroupPickerState: MutableState<Boolean>,
    val showDeedConfirmState: MutableState<Boolean>,
    private val showDeleteConfirmState: MutableState<Boolean>,
    private val showRezStudioPlanWizardState: MutableState<Boolean>,
    private val showFloorplanEditorState: MutableState<Boolean>,
    private val pendingRezStudioPlanProjectState: MutableState<app.linkpoint.core.sim.PrimforgeProject?>,
    private val showOxpImportWizardState: MutableState<Boolean>,
    private val showBackupObjectDialogState: MutableState<Boolean>,
    private val showBulkContentPermissionsState: MutableState<Boolean>,
    private val statusState: MutableState<BuildStudioStatus?>,
    private val activeAssetPickerState: MutableState<AssetPickerRequest?>,
    private val copiedFaceState: MutableState<CopiedFaceParameters?>,
    private val localCopyWearErrorState: MutableState<String?>,
    private val pendingDeleteItemState: MutableState<TaskInventoryItem?>,
    private val editingScriptIdState: MutableState<String?>,
    private val readingNotecardState: MutableState<TaskInventoryItem?>,
    private val notecardBodyState: MutableState<String?>,
    private val notecardEmbeddedItemsState: MutableState<List<NotecardEmbeddedItem>>,
    private val notecardEmbeddedItemsBlockState: MutableState<ByteArray?>,
    private val notecardEmbeddedItemCountState: MutableIntState,
    private val notecardLoadingState: MutableState<Boolean>,
    private val notecardErrorState: MutableState<String?>,
    private val editingNotecardState: MutableState<TaskInventoryItem?>,
    private val editingNotecardInitialBodyState: MutableState<String>,
    private val editingNotecardEmbeddedItemsBlockState: MutableState<ByteArray?>,
    private val editingNotecardEmbeddedItemCountState: MutableIntState,
    private val editingNotecardEmbeddedItemsState: MutableState<List<NotecardEmbeddedItem>>,
    private val notecardReloadNonceState: MutableIntState,
    private val showAddItemDialogState: MutableState<Boolean>,
    private val pendingNoCopyAddItemState: MutableState<InventoryItem?>,
    private val batchHistoryRevisionState: MutableIntState,
    private val lastEditWasBatchState: MutableState<Boolean>,
    private val shapeParamsState: MutableState<PrimParams>,
    private val shapeSculptState: MutableState<SculptInfo?>,
    private val batchCreationRevisionState: MutableIntState,
    private val hasBufferedObjectMetadataEditsState: MutableState<Boolean>,
    private val showDiscardConfirmState: MutableState<Boolean>,
) {
    var showDeleteConfirm by showDeleteConfirmState
    var showRezStudioPlanWizard by showRezStudioPlanWizardState
    var showFloorplanEditor by showFloorplanEditorState
    var pendingRezStudioPlanProject by pendingRezStudioPlanProjectState
    var showOxpImportWizard by showOxpImportWizardState
    var showBackupObjectDialog by showBackupObjectDialogState
    var showBulkContentPermissions by showBulkContentPermissionsState
    var status by statusState
    var activeAssetPicker by activeAssetPickerState
    var copiedFace by copiedFaceState
    var localCopyWearError by localCopyWearErrorState
    var pendingDeleteItem by pendingDeleteItemState
    var editingScriptId by editingScriptIdState
    var readingNotecard by readingNotecardState
    var notecardBody by notecardBodyState
    var notecardEmbeddedItems by notecardEmbeddedItemsState
    var notecardEmbeddedItemsBlock by notecardEmbeddedItemsBlockState
    var notecardEmbeddedItemCount by notecardEmbeddedItemCountState
    var notecardLoading by notecardLoadingState
    var notecardError by notecardErrorState
    var editingNotecard by editingNotecardState
    var editingNotecardInitialBody by editingNotecardInitialBodyState
    var editingNotecardEmbeddedItemsBlock by editingNotecardEmbeddedItemsBlockState
    var editingNotecardEmbeddedItemCount by editingNotecardEmbeddedItemCountState
    var editingNotecardEmbeddedItems by editingNotecardEmbeddedItemsState
    var notecardReloadNonce by notecardReloadNonceState
    var showAddItemDialog by showAddItemDialogState
    var pendingNoCopyAddItem by pendingNoCopyAddItemState
    var batchHistoryRevision by batchHistoryRevisionState
    var lastEditWasBatch by lastEditWasBatchState
    var shapeParams by shapeParamsState
    var shapeSculpt by shapeSculptState
    var batchCreationRevision by batchCreationRevisionState
    var hasBufferedObjectMetadataEdits by hasBufferedObjectMetadataEditsState
    var showDiscardConfirm by showDiscardConfirmState

    fun setStatus(
        message: String,
        isError: Boolean = false,
    ) {
        status = BuildStudioStatus(message = message, isError = isError)
    }

    fun recordEditTransition(
        kind: BuildEditKind,
        beforeTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot = { it },
        afterTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot,
    ) {
        extendedFields.recordTransition(
            history = activeHistory,
            baselineObject = baselineObject,
            initialEuler = initialEuler,
            shapeParams = shapeParams,
            kind = kind,
            sculpt = shapeSculpt,
            beforeTransform = beforeTransform,
            afterTransform = afterTransform,
            onRecorded = { pre, post ->
                if (undoState.isLocalGridSession) {
                    selectedObjectId?.let { id -> undoState.journal.enqueueTransition(scope, id, pre, post) }
                }
            },
        )
        lastEditWasBatch = false
    }

    fun syncPositionFieldsIfSelected(positionsByLocalId: Map<Long, Vec3>) {
        val currentId = selectedObjectId ?: return
        val updatedPos = positionsByLocalId[currentId] ?: return
        transformFields.px = LocaleFormatters.formatDecimal(updatedPos.x, decimals = posSizeDecimals)
        transformFields.py = LocaleFormatters.formatDecimal(updatedPos.y, decimals = posSizeDecimals)
        transformFields.pz = LocaleFormatters.formatDecimal(updatedPos.z, decimals = posSizeDecimals)
    }

    fun applySnapshotToFields(snapshot: BuildObjectSnapshot) {
        transformFields.applySnapshot(
            snapshot = snapshot,
            posSizeDecimals = posSizeDecimals,
            rotDecimals = rotDecimals,
        )
        shapeParams = snapshot.params
        shapeSculpt = snapshot.sculpt
        extendedFields.applyExtended(snapshot)
    }

    fun handleBuildUndo() {
        if (undoRedoUi.preferBatchCreationUndo) {
            replayBuildStudioBatchCreationUndo(
                backend,
                resources,
                batchCreationHistory,
                { performHaptic(HapticEffect.REJECT) },
                { m, e -> setStatus(m, isError = e) },
            ) { batchCreationRevision += 1 }
            return
        }
        if (undoRedoUi.preferBatchUndo) {
            replayBuildStudioBatchHistory(
                isRedo = false,
                backend = backend,
                resources = resources,
                batchPositionHistory = batchPositionHistory,
                onReject = { performHaptic(HapticEffect.REJECT) },
                onStatus = { msg, isError -> setStatus(msg, isError = isError) },
                onApplied = { positions ->
                    syncPositionFieldsIfSelected(positions)
                    batchHistoryRevision += 1
                },
            )
            return
        }
        val obj = selectedObject ?: return
        val history = activeHistory ?: return
        if (!history.canUndo) return
        if (!backend.canMutate) {
            performHaptic(HapticEffect.REJECT)
            setStatus(disconnectedMsg, isError = true)
            return
        }
        val leaving = history.current ?: return
        val target = history.undo() ?: return
        if (leaving.kind == BuildEditKind.LEGACY_MATERIAL) {
            scope.launch {
                val ok = replayBuildLegacyMaterialSnapshot(
                    backend = backend,
                    localId = obj.localId,
                    from = leaving,
                    target = target,
                    onDisconnected = {
                        performHaptic(HapticEffect.REJECT)
                        setStatus(it, isError = true)
                    },
                )
                if (ok) {
                    applySnapshotToFields(target)
                    extendedFields.historyRevision += 1
                    setStatus(undoAppliedByKind.getValue(leaving.kind))
                } else {
                    val _ = history.redo()
                }
            }
            return
        }
        if (leaving.kind == BuildEditKind.PBR_MATERIAL) {
            val objectId = obj.fullId
            if (objectId == null) {
                val _ = history.redo()
                performHaptic(HapticEffect.REJECT)
                setStatus(resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_STATUS_OBJECT_UUID_UNAVAILABLE)), isError = true)
                return
            }
            scope.launch {
                val ok = replayBuildPbrMaterialSnapshot(
                    backend = backend,
                    localId = obj.localId,
                    objectId = objectId,
                    from = leaving,
                    target = target,
                    onDisconnected = {
                        performHaptic(HapticEffect.REJECT)
                        setStatus(it, isError = true)
                    },
                )
                if (ok) {
                    applySnapshotToFields(target)
                    extendedFields.historyRevision += 1
                    setStatus(undoAppliedByKind.getValue(leaving.kind))
                } else {
                    val _ = history.redo()
                }
            }
            return
        }
        if (replayBuildSnapshotToSimulator(
                backend = backend,
                localId = obj.localId,
                replayKind = leaving.kind,
                from = leaving,
                target = target,
                onDisconnected = {
                    performHaptic(HapticEffect.REJECT)
                    setStatus(it, isError = true)
                },
            )
        ) {
            applySnapshotToFields(target)
            extendedFields.historyRevision += 1
            setStatus(undoAppliedByKind.getValue(leaving.kind))
        } else {
            val _ = history.redo()
        }
    }

    fun handleBuildRedo() {
        if (undoRedoUi.preferBatchRedo) {
            replayBuildStudioBatchHistory(
                isRedo = true,
                backend = backend,
                resources = resources,
                batchPositionHistory = batchPositionHistory,
                onReject = { performHaptic(HapticEffect.REJECT) },
                onStatus = { msg, isError -> setStatus(msg, isError = isError) },
                onApplied = { positions ->
                    syncPositionFieldsIfSelected(positions)
                    batchHistoryRevision += 1
                },
            )
            return
        }
        val obj = selectedObject ?: return
        val history = activeHistory ?: return
        if (!history.canRedo) return
        if (!backend.canMutate) {
            performHaptic(HapticEffect.REJECT)
            setStatus(disconnectedMsg, isError = true)
            return
        }
        val from = history.current ?: return
        val target = history.redo() ?: return
        if (target.kind == BuildEditKind.LEGACY_MATERIAL) {
            scope.launch {
                val ok = replayBuildLegacyMaterialSnapshot(
                    backend = backend,
                    localId = obj.localId,
                    from = from,
                    target = target,
                    onDisconnected = {
                        performHaptic(HapticEffect.REJECT)
                        setStatus(it, isError = true)
                    },
                )
                if (ok) {
                    applySnapshotToFields(target)
                    extendedFields.historyRevision += 1
                    setStatus(redoAppliedByKind.getValue(target.kind))
                } else {
                    val _ = history.undo()
                }
            }
            return
        }
        if (target.kind == BuildEditKind.PBR_MATERIAL) {
            val objectId = obj.fullId
            if (objectId == null) {
                val _ = history.undo()
                performHaptic(HapticEffect.REJECT)
                setStatus(resources.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_STUDIO_STATUS_OBJECT_UUID_UNAVAILABLE)), isError = true)
                return
            }
            scope.launch {
                val ok = replayBuildPbrMaterialSnapshot(
                    backend = backend,
                    localId = obj.localId,
                    objectId = objectId,
                    from = from,
                    target = target,
                    onDisconnected = {
                        performHaptic(HapticEffect.REJECT)
                        setStatus(it, isError = true)
                    },
                )
                if (ok) {
                    applySnapshotToFields(target)
                    extendedFields.historyRevision += 1
                    setStatus(redoAppliedByKind.getValue(target.kind))
                } else {
                    val _ = history.undo()
                }
            }
            return
        }
        if (replayBuildSnapshotToSimulator(
                backend = backend,
                localId = obj.localId,
                replayKind = target.kind,
                from = from,
                target = target,
                onDisconnected = {
                    performHaptic(HapticEffect.REJECT)
                    setStatus(it, isError = true)
                },
            )
        ) {
            applySnapshotToFields(target)
            extendedFields.historyRevision += 1
            setStatus(redoAppliedByKind.getValue(target.kind))
        } else {
            val _ = history.undo()
        }
    }

    fun canDismissNow(): Boolean = if (hasUnsavedEdits) {
        showDiscardConfirm = true
        false
    } else {
        true
    }
}

@Composable
internal fun rememberBuildStudioSheetState(
    host: ViewerHost,
    selectedObject: SimObject?,
    initialTab: BuildStudioTab,
    selectedLocalIds: List<Long>,
    collapsedOverride: Boolean?,
    onToggleCollapsedOverride: (() -> Unit)?,
    externalBatchPositionHistory: BuildBatchPositionHistory?,
    externalTransformSyncRevision: Int,
    externalStatusBanner: Pair<Int, BuildStudioStatus>?,
): BuildStudioSheetState {
    val session = host.session
    val context: Context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val showSelectionBeam by host.showSelectionBeam.collectAsStateWithLifecycle()
    val disconnectedMsg = viewerStringResource("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected.")
    val backend = remember(session, disconnectedMsg, host.legacyMaterials, context) {
        LiveSessionBuildBackend(
            session = session,
            disconnectedMessage = disconnectedMsg,
            legacyMaterialFetcher = host.legacyMaterials,
            taskPermissionError = { it.toUserFacingError(context, ViewerResourceBridge.stringResByName("core_notice_no_modify_object", "You do not have permission to modify this object.")) },
            formatPathfindingError = { err -> err.formatLocalizedPathfindingError(context, ViewerResourceBridge.stringResByName("settings_estate_pathfinding_linkset_update_failed", "Could not update Pathfinding linkset.")) },
            formatScriptDeployError = { err -> err.toUserFacingError(context, BuildStudioR.string.world_build_studio_particles_deploy_failed, logTag = "BuildStudioScriptDeploy") },
            scriptDeployMissingPrimMessage = context.getString(BuildStudioR.string.world_build_studio_particles_deploy_missing_prim),
            scriptDeployInventoryTimeoutMessage = context.getString(BuildStudioR.string.world_build_studio_particles_deploy_inventory_timeout),
            scriptDeployCompileFailedMessage = context.getString(BuildStudioR.string.world_build_studio_particles_deploy_compile_failed),
            scriptDeployFailedMessage = context.getString(BuildStudioR.string.world_build_studio_particles_deploy_failed),
        )
    }
    val (editKindLabels, undoAppliedByKind, redoAppliedByKind) = buildStudioEditKindLabels()
    LocalBuildStudioRecompositionObserver.current?.onRootComposition?.invoke()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsRez = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || session.rlva.canRez() }
    val rlvaAllowsEdit = rememberRlvaAllowsEdit(session, rlvaEnabled, rlvaRestrictions, selectedObject?.localId, selectedObject?.fullId)
    val rlvaAllowsViewNote = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || session.rlva.canViewNote() }
    val rlvaAllowsViewScript = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || session.rlva.canViewScript() }

    val assetDisplayNameBuilder = LocalBuildStudioAssetDisplayNameBuilder.current
    val assetDisplayNameCache = remember(session, assetDisplayNameBuilder) {
        BuildStudioAssetDisplayNameCache(assetDisplayNameBuilder)
    }

    val selectedObjectId = selectedObject?.localId
    val initialLiveSelectedObject = remember(session, selectedObject) {
        selectedObject?.let { session.scene.get(it.localId) ?: it }
    }
    val liveSelectedObjectFlow = remember(session, selectedObject) {
        if (selectedObject == null) {
            flowOf<SimObject?>(null)
        } else {
            session.scene.structuralRevision
                .map { session.scene.get(selectedObject.localId) ?: selectedObject }
                .distinctUntilChanged()
        }
    }
    val collectedLiveSelectedObject = liveSelectedObjectFlow
        .collectAsStateWithLifecycle(initialValue = initialLiveSelectedObject)
        .value
    val liveSelectedObject = when {
        selectedObject == null -> null
        collectedLiveSelectedObject?.localId == selectedObject.localId -> collectedLiveSelectedObject
        else -> initialLiveSelectedObject
    }
    val liveSelectedObjectParentId = liveSelectedObject?.parentId
    val isChildPrim = (liveSelectedObjectParentId ?: 0L) != 0L

    val objId = selectedObject?.fullId
    val initialInspectInfo = remember(session, objId) {
        if (objId != null) session.objectProperties.value[objId] else null
    }
    val inspectInfoFlow = remember(session, objId) {
        if (objId == null) {
            flowOf<Pair<UUID?, ObjectInspectInfo?>>(null to null)
        } else {
            session.objectProperties
                .map { objId to it[objId] }
                .distinctUntilChanged()
        }
    }
    val collectedInspectPair = inspectInfoFlow
        .collectAsStateWithLifecycle(initialValue = objId to initialInspectInfo)
        .value
    val inspectInfo = if (collectedInspectPair.first == objId) {
        collectedInspectPair.second
    } else {
        initialInspectInfo
    }
    val isObjectLocked = ObjectPermissionsLogic.isObjectLocked(inspectInfo?.ownerMask ?: 0L)
    val activeGroupId by session.activeGroupId.collectAsStateWithLifecycle()
    val canModifyObject = remember(inspectInfo, session.selfId, activeGroupId, rlvaAllowsEdit) {
        rlvaAllowsEdit && ObjectPermissionsLogic.canModifyObject(inspectInfo, session.selfId, activeGroupId)
    }
    val canMutateContents = rlvaAllowsEdit && canMutateTaskContents(isConnected, inspectInfo, session.selfId, activeGroupId)
    val readOnlyObjectMsg = viewerStringResource("world_build_studio_features_read_only", "You do not have modify permission for this object.")
    val showDeleteConfirmState = remember(selectedObjectId) { mutableStateOf(false) }
    val showRezStudioPlanWizardState = rememberSaveable { mutableStateOf(false) }
    val showFloorplanEditorState = rememberSaveable { mutableStateOf(false) }
    val pendingRezStudioPlanProjectState = remember { mutableStateOf<app.linkpoint.core.sim.PrimforgeProject?>(null) }
    val showOxpImportWizardState = rememberSaveable { mutableStateOf(false) }
    val showBackupObjectDialogState = rememberSaveable(selectedObjectId) { mutableStateOf(false) }
    val showGroupPickerState = remember(selectedObjectId) { mutableStateOf(false) }
    val showDeedConfirmState = remember(selectedObjectId) { mutableStateOf(false) }
    val showBulkContentPermissionsState = remember(selectedObjectId) { mutableStateOf(false) }
    val initialHasObjectCostCap = remember(session) {
        !session.capabilities.value["GetObjectCost"].isNullOrBlank()
    }
    val hasObjectCostCapFlow = remember(session) {
        session.capabilities
            .map { !it["GetObjectCost"].isNullOrBlank() }
            .distinctUntilChanged()
    }
    val hasObjectCostCap by hasObjectCostCapFlow.collectAsStateWithLifecycle(initialValue = initialHasObjectCostCap)
    val initialHasUpdateNotecardTaskCap = remember(session) {
        !session.capabilities.value["UpdateNotecardTaskInventory"].isNullOrBlank()
    }
    val hasUpdateNotecardTaskCapFlow = remember(session) {
        session.capabilities
            .map { !it["UpdateNotecardTaskInventory"].isNullOrBlank() }
            .distinctUntilChanged()
    }
    val hasUpdateNotecardTaskCap by hasUpdateNotecardTaskCapFlow.collectAsStateWithLifecycle(
        initialValue = initialHasUpdateNotecardTaskCap,
    )
    val objectCostController = rememberObjectCostUiController(
        session = session,
        selectionKey = selectedObjectId,
        targetFullId = objId ?: liveSelectedObject?.fullId,
        cachedCost = liveSelectedObject?.costData,
        isConnected = isConnected,
        hasObjectCostCap = hasObjectCostCap,
    )

    val availableTabs = buildStudioAvailableTabs(selectedObject != null)
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val hasSelectedObject = selectedObject != null
    var lastAppliedInitialTab by remember { mutableStateOf<BuildStudioTab?>(null) }
    var lastHasSelectedObject by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(initialTab, hasSelectedObject) {
        val target = when {
            !hasSelectedObject -> if (initialTab in availableTabs) initialTab else BuildStudioTab.CREATE

            lastAppliedInitialTab != initialTab || lastHasSelectedObject == false ->
                if (initialTab in availableTabs) initialTab else availableTabs.first()

            else -> null
        }
        lastAppliedInitialTab = initialTab
        lastHasSelectedObject = hasSelectedObject
        if (target != null) {
            host.subViews.select(
                app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD,
                target.name.lowercase(),
            )
        }
    }
    val activeBuildId = subViewSelections[app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD]
    val activeTab =
        availableTabs.firstOrNull { it.name.equals(activeBuildId, ignoreCase = true) }
            ?: availableTabs.first()
    val tabScrollState = rememberScrollState()
    val sectionState = rememberBuildStudioSectionState()
    LaunchedEffect(activeTab) {
        tabScrollState.scrollTo(0)
    }
    val statusState = remember { mutableStateOf<BuildStudioStatus?>(null) }
    LaunchedEffect(externalStatusBanner) {
        externalStatusBanner?.let { (_, extStatus) ->
            statusState.value = extStatus
        }
    }
    val activeAssetPickerState = remember { mutableStateOf<AssetPickerRequest?>(null) }
    val copiedFaceState = remember { mutableStateOf<CopiedFaceParameters?>(null) }
    val shapeClipboard by host.buildShapeClipboard.collectAsStateWithLifecycle()
    val unpackProgress by host.unpackProgress.collectAsStateWithLifecycle()
    val localCopyWearErrorState = remember(selectedObjectId) { mutableStateOf<String?>(null) }
    val copyWearFeedback: AsyncActionFeedback = when (val progress = unpackProgress) {
        is UnpackProgressState.Working -> AsyncActionFeedback.Running(progress.stepLabel.asString())

        is UnpackProgressState.Done -> {
            val summaryText = progress.summary.asString()
            val wearWarningText = progress.wearWarning?.asString()
            if (wearWarningText != null) {
                AsyncActionFeedback.Error(viewerStringResource("unpack_done_with_wear_warning", "%1\$s\n%2\$s", summaryText, wearWarningText))
            } else {
                AsyncActionFeedback.Success(summaryText)
            }
        }

        is UnpackProgressState.Unconfirmed -> AsyncActionFeedback.Error(progress.reason.asString())

        is UnpackProgressState.Error -> AsyncActionFeedback.Error(progress.reason.asString())

        UnpackProgressState.Idle -> localCopyWearErrorState.value?.let { AsyncActionFeedback.Error(it) } ?: AsyncActionFeedback.Idle
    }
    val copyingContents = copyWearFeedback is AsyncActionFeedback.Running
    val pendingDeleteItemState = remember { mutableStateOf<TaskInventoryItem?>(null) }
    val editingScriptIdState = rememberSaveable(objId) { mutableStateOf<String?>(null) }
    val editingScriptUuid = remember(editingScriptIdState.value) {
        editingScriptIdState.value?.let { raw -> runCatching { UUID.fromString(raw) }.getOrNull() }
    }
    val initialEditingScript = remember(session, objId, editingScriptUuid) {
        if (objId != null && editingScriptUuid != null) {
            session.taskInventories.value[objId]?.firstOrNull { it.itemId == editingScriptUuid }
        } else {
            null
        }
    }
    val editingScriptFlow = remember(session, objId, editingScriptUuid) {
        if (objId == null || editingScriptUuid == null) {
            flowOf<Pair<Pair<UUID?, UUID?>, TaskInventoryItem?>>((objId to editingScriptUuid) to null)
        } else {
            session.taskInventories
                .map { map -> (objId to editingScriptUuid) to map[objId]?.firstOrNull { it.itemId == editingScriptUuid } }
                .distinctUntilChanged()
        }
    }
    val collectedEditingScriptPair = editingScriptFlow
        .collectAsStateWithLifecycle(initialValue = (objId to editingScriptUuid) to initialEditingScript)
        .value
    val editingScript = if (collectedEditingScriptPair.first == (objId to editingScriptUuid)) {
        collectedEditingScriptPair.second
    } else {
        initialEditingScript
    }
    val readingNotecardState = remember(selectedObjectId, objId) { mutableStateOf<TaskInventoryItem?>(null) }
    val notecardBodyState = remember(selectedObjectId, objId) { mutableStateOf<String?>(null) }
    val notecardEmbeddedItemsState = remember(selectedObjectId, objId) {
        mutableStateOf<List<NotecardEmbeddedItem>>(emptyList())
    }
    val notecardEmbeddedItemsBlockState = remember(selectedObjectId, objId) { mutableStateOf<ByteArray?>(null) }
    val notecardEmbeddedItemCountState = remember(selectedObjectId, objId) { mutableIntStateOf(0) }
    val notecardLoadingState = remember(selectedObjectId, objId) { mutableStateOf(false) }
    val notecardErrorState = remember(selectedObjectId, objId) { mutableStateOf<String?>(null) }
    val editingNotecardState = remember(selectedObjectId, objId) { mutableStateOf<TaskInventoryItem?>(null) }
    val editingNotecardInitialBodyState = remember(selectedObjectId, objId) { mutableStateOf("") }
    val editingNotecardEmbeddedItemsBlockState = remember(selectedObjectId, objId) { mutableStateOf<ByteArray?>(null) }
    val editingNotecardEmbeddedItemCountState = remember(selectedObjectId, objId) { mutableIntStateOf(0) }
    val editingNotecardEmbeddedItemsState = remember(selectedObjectId, objId) {
        mutableStateOf<List<NotecardEmbeddedItem>>(emptyList())
    }
    val notecardLoadFailedMsg = viewerStringResource("world_build_studio_notecard_load_failed", "Could not load notecard.")
    val notecardReloadNonceState = remember(selectedObjectId, objId) { mutableIntStateOf(0) }
    val showAddItemDialogState = remember { mutableStateOf(false) }
    val pendingNoCopyAddItemState = remember { mutableStateOf<InventoryItem?>(null) }

    val readingNotecardItemId = readingNotecardState.value?.itemId
    LaunchedEffect(objId, readingNotecardItemId, notecardReloadNonceState.intValue) {
        val card = readingNotecardState.value ?: return@LaunchedEffect
        val taskId = objId ?: run {
            notecardLoadingState.value = false
            notecardErrorState.value = resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_notecard_object_id_unavailable", "Object ID is unavailable."))
            return@LaunchedEffect
        }
        notecardLoadingState.value = true
        notecardErrorState.value = null
        notecardBodyState.value = null
        notecardEmbeddedItemsState.value = emptyList()
        notecardEmbeddedItemsBlockState.value = null
        notecardEmbeddedItemCountState.intValue = 0
        try {
            val parsed = session.fetchTaskNotecard(taskId, card.itemId, card.ownerId, card.assetId)
            notecardBodyState.value = parsed.bodyText
            notecardEmbeddedItemsState.value = parsed.embeddedItems
            notecardEmbeddedItemsBlockState.value = parsed.embeddedItemsBlock
            notecardEmbeddedItemCountState.intValue = parsed.embeddedItemCount
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notecardErrorState.value = if (e is IllegalStateException && !session.rlva.canViewNote()) {
                resources.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_viewnote_restricted", "Viewing or editing notecards is blocked by RLVa restrictions."))
            } else {
                e.toUserFacingError(context, fallbackMessage = notecardLoadFailedMsg)
            }
        } finally {
            notecardLoadingState.value = false
        }
    }

    val effectiveSelectedIds =
        remember(selectedLocalIds, selectedObjectId) {
            when {
                selectedLocalIds.isNotEmpty() -> selectedLocalIds
                selectedObjectId != null -> listOf(selectedObjectId)
                else -> emptyList()
            }
        }
    val canLink = effectiveSelectedIds.size >= 2
    val rootLocalId = effectiveSelectedIds.lastOrNull() ?: selectedObjectId

    var localCollapsed by rememberSaveable { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed: () -> Unit = {
        if (onToggleCollapsedOverride != null) {
            onToggleCollapsedOverride()
        } else {
            localCollapsed = !localCollapsed
        }
    }
    if (!collapsed && selectedObject != null && activeTab.needsAssetDisplayNames()) {
        BuildStudioAssetDisplayNameEffect(
            session = session,
            cache = assetDisplayNameCache,
        )
    }

    val undoState = rememberBuildStudioUndoState(LocalContext.current, host, selectedObjectId)
    val activeHistory = selectedObjectId?.let { id -> undoState.historyByObject.getOrCreate(id) }
    val batchPositionHistory = remember(externalBatchPositionHistory) { externalBatchPositionHistory ?: BuildBatchPositionHistory() }
    val batchHistoryRevisionState = remember { mutableIntStateOf(0) }
    val lastEditWasBatchState = remember { mutableStateOf(false) }
    val baselineObject = liveSelectedObject ?: selectedObject
    val baselineRotation = baselineObject?.rotation
    val initialEuler = remember(selectedObjectId, baselineRotation) {
        baselineRotation?.toEulerDegrees() ?: Vec3.ZERO
    }
    val gridSettings by host.buildGridSettings.collectAsStateWithLifecycle()
    val defaultCreationPermissions by host.defaultCreationPermissions.collectAsStateWithLifecycle()
    val posSizeDecimals = gridSettings.decimalPrecision
    val rotDecimals = if (gridSettings.decimalPrecision == BuildGridSettings.DEFAULT_DECIMAL_PRECISION) {
        1
    } else {
        gridSettings.decimalPrecision
    }
    val restoredSnapshot = remember(selectedObjectId) { activeHistory?.current }
    val transformFields = remember(selectedObjectId) {
        createBuildStudioTransformFields(
            restoredSnapshot = restoredSnapshot,
            baselineObject = baselineObject,
            initialEuler = initialEuler,
            posSizeDecimals = posSizeDecimals,
            rotDecimals = rotDecimals,
        )
    }
    LaunchedEffect(posSizeDecimals, rotDecimals) {
        transformFields.reformatDecimals(posSizeDecimals = posSizeDecimals, rotDecimals = rotDecimals)
    }
    SyncExternalBuildTransformEffect(selectedObjectId, externalTransformSyncRevision, session.scene::get, transformFields, batchPositionHistory) { canUndo ->
        batchHistoryRevisionState.intValue += 1
        if (canUndo) lastEditWasBatchState.value = true
    }
    val shapeParamsState = remember(selectedObjectId) {
        mutableStateOf(
            initialBuildStudioShapeParams(
                restoredSnapshot = restoredSnapshot,
                baselineObject = baselineObject,
            ),
        )
    }
    val shapeSculptState = remember(selectedObjectId) {
        mutableStateOf(
            initialBuildStudioSculpt(
                restoredSnapshot = restoredSnapshot,
                baselineObject = baselineObject,
            ),
        )
    }
    val extendedFields = remember(selectedObjectId) {
        createBuildStudioExtendedFields(
            restoredSnapshot = restoredSnapshot,
            baselineObject = baselineObject,
            inspectInfo = inspectInfo,
        )
    }
    val inspectSaleType = inspectInfo?.saleType
    val inspectSalePrice = inspectInfo?.salePrice
    LaunchedEffect(selectedObjectId, inspectSaleType, inspectSalePrice) {
        if (inspectInfo != null && activeHistory?.canUndo != true && activeHistory?.canRedo != true) {
            extendedFields.saleType = inspectInfo.saleType
            extendedFields.salePrice = inspectInfo.salePrice.toString()
            extendedFields.lastAppliedSnapshot = extendedFields.lastAppliedSnapshot?.copy(
                sale = BuildSaleSnapshot(
                    saleType = inspectInfo.saleType,
                    salePrice = inspectInfo.salePrice,
                ),
            )
        }
    }
    val historyRevision = extendedFields.historyRevision
    val historyUiState = remember(activeHistory, historyRevision, undoState.hydrationRevision) {
        resolveBuildHistoryUiState(activeHistory)
    }
    val canUndoBuild = historyUiState.canUndo
    val canRedoBuild = historyUiState.canRedo
    val batchCreationHistory = remember { BuildBatchCreationHistory() }
    val batchCreationRevisionState = remember { mutableIntStateOf(0) }
    val canUndoBatchCreation = remember(batchCreationHistory, batchCreationRevisionState.intValue) { batchCreationHistory.canUndo }
    val canUndoBatch = remember(batchPositionHistory, batchHistoryRevisionState.intValue) { batchPositionHistory.canUndo }
    val canRedoBatch = remember(batchPositionHistory, batchHistoryRevisionState.intValue) { batchPositionHistory.canRedo }
    val nextUndoKind = historyUiState.nextUndoKind
    val nextRedoKind = historyUiState.nextRedoKind
    val undoRedoUi = resolveBuildUndoRedoUiState(
        resources = resources,
        activeTab = activeTab,
        hasSelectedObject = selectedObject != null,
        canUndoBuild = canUndoBuild,
        canRedoBuild = canRedoBuild,
        canUndoBatch = canUndoBatch,
        canRedoBatch = canRedoBatch,
        lastEditWasBatch = lastEditWasBatchState.value,
        nextUndoKindLabel = nextUndoKind?.let { editKindLabels.getValue(it) },
        nextRedoKindLabel = nextRedoKind?.let { editKindLabels.getValue(it) },
        canUndoBatchCreation = canUndoBatchCreation,
    )
    LaunchedEffect(host, undoRedoUi.canUndo, undoRedoUi.canRedo) {
        host.reportBuildUndoRedoAvailability(
            canUndo = undoRedoUi.canUndo,
            canRedo = undoRedoUi.canRedo,
        )
    }
    DisposableEffect(host) {
        onDispose {
            host.reportBuildUndoRedoAvailability(canUndo = false, canRedo = false)
        }
    }

    val hasBufferedObjectMetadataEditsState = remember(selectedObjectId) { mutableStateOf(false) }
    val showDiscardConfirmState = remember { mutableStateOf(false) }
    val committedTransformSnapshot = extendedFields.lastAppliedSnapshot
    val hasBufferedTransformEdits = selectedObject != null && hasBufferedBuildTransformEdits(
        fields = transformFields,
        baselinePosition = committedTransformSnapshot?.position ?: baselineObject?.position ?: Vec3.ZERO,
        baselineScale = committedTransformSnapshot?.scale ?: baselineObject?.scale ?: Vec3(0.5f, 0.5f, 0.5f),
        baselineRotationEulerDeg = committedTransformSnapshot?.rotationEulerDeg ?: initialEuler,
        posSizeDecimals = posSizeDecimals,
        rotDecimals = rotDecimals,
    )
    val hasUnsavedEdits = selectedObject != null && (hasBufferedObjectMetadataEditsState.value || hasBufferedTransformEdits)

    val state = remember(
        host,
        selectedObject,
        selectedObjectId,
        objId,
        resources,
        scope,
        performHaptic,
        isConnected,
        showSelectionBeam,
        disconnectedMsg,
        backend,
        undoAppliedByKind,
        redoAppliedByKind,
        rlvaAllowsRez,
        rlvaAllowsEdit,
        rlvaAllowsViewNote,
        rlvaAllowsViewScript,
        assetDisplayNameCache,
        liveSelectedObject,
        isChildPrim,
        inspectInfo,
        isObjectLocked,
        activeGroupId,
        canModifyObject,
        canMutateContents,
        readOnlyObjectMsg,
        hasUpdateNotecardTaskCap,
        objectCostController,
        availableTabs,
        activeTab,
        tabScrollState,
        sectionState,
        shapeClipboard,
        copyWearFeedback,
        copyingContents,
        editingScript,
        effectiveSelectedIds,
        canLink,
        rootLocalId,
        collapsed,
        toggleCollapsed,
        undoState,
        activeHistory,
        batchPositionHistory,
        baselineObject,
        initialEuler,
        gridSettings,
        defaultCreationPermissions,
        posSizeDecimals,
        rotDecimals,
        transformFields,
        extendedFields,
        historyRevision,
        batchCreationHistory,
        undoRedoUi,
        hasUnsavedEdits,
        showGroupPickerState,
        showDeedConfirmState,
        showDeleteConfirmState,
        showRezStudioPlanWizardState,
        showFloorplanEditorState,
        pendingRezStudioPlanProjectState,
        showOxpImportWizardState,
        showBackupObjectDialogState,
        showBulkContentPermissionsState,
        statusState,
        activeAssetPickerState,
        copiedFaceState,
        localCopyWearErrorState,
        pendingDeleteItemState,
        editingScriptIdState,
        readingNotecardState,
        notecardBodyState,
        notecardEmbeddedItemsState,
        notecardEmbeddedItemsBlockState,
        notecardEmbeddedItemCountState,
        notecardLoadingState,
        notecardErrorState,
        editingNotecardState,
        editingNotecardInitialBodyState,
        editingNotecardEmbeddedItemsBlockState,
        editingNotecardEmbeddedItemCountState,
        editingNotecardEmbeddedItemsState,
        notecardReloadNonceState,
        showAddItemDialogState,
        pendingNoCopyAddItemState,
        batchHistoryRevisionState,
        lastEditWasBatchState,
        shapeParamsState,
        shapeSculptState,
        batchCreationRevisionState,
        hasBufferedObjectMetadataEditsState,
        showDiscardConfirmState,
    ) {
        BuildStudioSheetState(
            host = host,
            selectedObject = selectedObject,
            selectedObjectId = selectedObjectId,
            objId = objId,
            resources = resources,
            scope = scope,
            performHaptic = performHaptic,
            isConnected = isConnected,
            showSelectionBeam = showSelectionBeam,
            disconnectedMsg = disconnectedMsg,
            backend = backend,
            undoAppliedByKind = undoAppliedByKind,
            redoAppliedByKind = redoAppliedByKind,
            rlvaAllowsRez = rlvaAllowsRez,
            rlvaAllowsEdit = rlvaAllowsEdit,
            rlvaAllowsViewNote = rlvaAllowsViewNote,
            rlvaAllowsViewScript = rlvaAllowsViewScript,
            assetDisplayNameCache = assetDisplayNameCache,
            liveSelectedObject = liveSelectedObject,
            isChildPrim = isChildPrim,
            inspectInfo = inspectInfo,
            isObjectLocked = isObjectLocked,
            activeGroupId = activeGroupId,
            canModifyObject = canModifyObject,
            canMutateContents = canMutateContents,
            readOnlyObjectMsg = readOnlyObjectMsg,
            hasUpdateNotecardTaskCap = hasUpdateNotecardTaskCap,
            objectCostController = objectCostController,
            availableTabs = availableTabs,
            activeTab = activeTab,
            tabScrollState = tabScrollState,
            sectionState = sectionState,
            shapeClipboard = shapeClipboard,
            copyWearFeedback = copyWearFeedback,
            copyingContents = copyingContents,
            editingScript = editingScript,
            effectiveSelectedIds = effectiveSelectedIds,
            canLink = canLink,
            rootLocalId = rootLocalId,
            collapsed = collapsed,
            toggleCollapsed = toggleCollapsed,
            undoState = undoState,
            activeHistory = activeHistory,
            batchPositionHistory = batchPositionHistory,
            baselineObject = baselineObject,
            initialEuler = initialEuler,
            gridSettings = gridSettings,
            defaultCreationPermissions = defaultCreationPermissions,
            posSizeDecimals = posSizeDecimals,
            rotDecimals = rotDecimals,
            transformFields = transformFields,
            extendedFields = extendedFields,
            historyRevision = historyRevision,
            batchCreationHistory = batchCreationHistory,
            undoRedoUi = undoRedoUi,
            hasUnsavedEdits = hasUnsavedEdits,
            showGroupPickerState = showGroupPickerState,
            showDeedConfirmState = showDeedConfirmState,
            showDeleteConfirmState = showDeleteConfirmState,
            showRezStudioPlanWizardState = showRezStudioPlanWizardState,
            showFloorplanEditorState = showFloorplanEditorState,
            pendingRezStudioPlanProjectState = pendingRezStudioPlanProjectState,
            showOxpImportWizardState = showOxpImportWizardState,
            showBackupObjectDialogState = showBackupObjectDialogState,
            showBulkContentPermissionsState = showBulkContentPermissionsState,
            statusState = statusState,
            activeAssetPickerState = activeAssetPickerState,
            copiedFaceState = copiedFaceState,
            localCopyWearErrorState = localCopyWearErrorState,
            pendingDeleteItemState = pendingDeleteItemState,
            editingScriptIdState = editingScriptIdState,
            readingNotecardState = readingNotecardState,
            notecardBodyState = notecardBodyState,
            notecardEmbeddedItemsState = notecardEmbeddedItemsState,
            notecardEmbeddedItemsBlockState = notecardEmbeddedItemsBlockState,
            notecardEmbeddedItemCountState = notecardEmbeddedItemCountState,
            notecardLoadingState = notecardLoadingState,
            notecardErrorState = notecardErrorState,
            editingNotecardState = editingNotecardState,
            editingNotecardInitialBodyState = editingNotecardInitialBodyState,
            editingNotecardEmbeddedItemsBlockState = editingNotecardEmbeddedItemsBlockState,
            editingNotecardEmbeddedItemCountState = editingNotecardEmbeddedItemCountState,
            editingNotecardEmbeddedItemsState = editingNotecardEmbeddedItemsState,
            notecardReloadNonceState = notecardReloadNonceState,
            showAddItemDialogState = showAddItemDialogState,
            pendingNoCopyAddItemState = pendingNoCopyAddItemState,
            batchHistoryRevisionState = batchHistoryRevisionState,
            lastEditWasBatchState = lastEditWasBatchState,
            shapeParamsState = shapeParamsState,
            shapeSculptState = shapeSculptState,
            batchCreationRevisionState = batchCreationRevisionState,
            hasBufferedObjectMetadataEditsState = hasBufferedObjectMetadataEditsState,
            showDiscardConfirmState = showDiscardConfirmState,
        )
    }

    RegisterBuildStudioDesktopUndoRedoEffect(host = host, state = state)
    RegisterDockedToolDismissGuard(state::canDismissNow)

    return state
}

@Composable
private fun RegisterBuildStudioDesktopUndoRedoEffect(
    host: ViewerHost,
    state: BuildStudioSheetState,
) {
    val pendingDesktopBuildCommand by host.pendingDesktopBuildCommand.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDesktopBuildCommand) {
        val req = pendingDesktopBuildCommand ?: return@LaunchedEffect
        when (req.command) {
            DesktopBuildCommand.UNDO -> {
                if (state.undoRedoUi.canUndo) {
                    state.handleBuildUndo()
                }
                host.consumeDesktopBuildCommand(req.requestId)
            }

            DesktopBuildCommand.REDO -> {
                if (state.undoRedoUi.canRedo) {
                    state.handleBuildRedo()
                }
                host.consumeDesktopBuildCommand(req.requestId)
            }

            else -> Unit
        }
    }
}

private fun buildStudioAvailableTabs(hasSelectedObject: Boolean): List<BuildStudioTab> = if (!hasSelectedObject) {
    listOf(BuildStudioTab.CREATE, BuildStudioTab.ARRAY)
} else {
    listOf(
        BuildStudioTab.CREATE,
        BuildStudioTab.OBJECT,
        BuildStudioTab.PERMISSIONS,
        BuildStudioTab.SHAPE,
        BuildStudioTab.TEXTURE,
        BuildStudioTab.CONTENTS,
        BuildStudioTab.FEATURES,
        BuildStudioTab.PARTICLES,
        BuildStudioTab.SOUND,
        BuildStudioTab.ALIGN,
        BuildStudioTab.ARRAY,
        BuildStudioTab.SIT_TARGET,
    )
}
