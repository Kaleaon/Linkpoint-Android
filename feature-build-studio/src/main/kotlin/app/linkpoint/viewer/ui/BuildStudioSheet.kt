package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.DesktopBuildCommand
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSelectionActionBar
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.ThemedUndoRedoHeaderActions
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.rememberBuildStudioUndoState
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Full Second Life / OpenSim Build Studio panel:
 * - Create / Rez primitives in front of the avatar + Multi-select & Link/Delink
 * - Object transforms (Position, Size, Rotation deg), Quick Permissions, flags, For Sale
 * - Permissions (Group, Everyone, Next Owner) with SL permission mask guardrails
 * - Shape parameters (cuts, hollow, twist, taper, shear, revolutions)
 * - Face Texture & Material parameters (UUID, RGBA tint, repeat U/V, offset U/V, rotation, glow, fullbright)
 * - Contents (Task Inventory: New Script, Add Item, Edit Script, Read Notecard, Remove)
 */
@Composable
fun BuildStudioSheet(
    host: ViewerHost,
    selectedObject: SimObject?,
    modifier: Modifier = Modifier,
    initialFaceIndex: Int = -1,
    initialTab: BuildStudioTab = if (selectedObject == null) BuildStudioTab.CREATE else BuildStudioTab.OBJECT,
    multiSelectEnabled: Boolean = false,
    selectedLocalIds: List<Long> = selectedObject?.let { listOf(it.localId) } ?: emptyList(),
    editLinkedEnabled: Boolean = false,
    onToggleMultiSelect: (Boolean) -> Unit = {},
    onToggleEditLinked: (Boolean) -> Unit = {},
    onSelectObject: (SimObject) -> Unit = {},
    onFocusCamera: (CameraFocusTarget) -> Unit = { host.focusCameraTarget.value = it },
    onSelectTab: (BuildStudioTab) -> Unit = {},
    onLinkSelected: () -> Unit = {},
    onClearMultiSelect: () -> Unit = {},
    onClose: () -> Unit,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    externalBatchPositionHistory: BuildBatchPositionHistory? = null,
    externalTransformSyncRevision: Int = 0,
    onCaptureViewportBitmap: (suspend () -> Bitmap?)? = null,
    onStartFaceDropper: (() -> Unit)? = null,
    externalStatusBanner: Pair<Int, BuildStudioStatus>? = null,
    selectionModes: BuildStudioSelectionModes = BuildStudioSelectionModes(),
    onUpdateArrayGhostPreview: (app.linkpoint.core.scene.ProceduralArrayGhostPreview?) -> Unit = {},
    includePanelChrome: Boolean = true,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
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
            formatPathfindingError = { err ->
                err.formatLocalizedPathfindingError(
                    context = context,
                    fallbackResId = ViewerResourceBridge.stringResByName("settings_estate_pathfinding_linkset_update_failed", "Could not update Pathfinding linkset."),
                )
            },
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
    var showDeleteConfirm by remember(selectedObjectId) { mutableStateOf(false) }
    var showRezStudioPlanWizard by remember { mutableStateOf(false) }
    var showOxpImportWizard by remember { mutableStateOf(false) }
    var showBackupObjectDialog by remember(selectedObjectId) { mutableStateOf(false) }
    val showGroupPickerState = remember(selectedObjectId) { mutableStateOf(false) }
    val showDeedConfirmState = remember(selectedObjectId) { mutableStateOf(false) }
    var showBulkContentPermissions by remember(selectedObjectId) { mutableStateOf(false) }
    val initialHasObjectCostCap = remember(session) {
        !session.capabilities.value["GetObjectCost"].isNullOrBlank()
    }
    val hasObjectCostCapFlow = remember(session) {
        session.capabilities
            .map { !it["GetObjectCost"].isNullOrBlank() }
            .distinctUntilChanged()
    }
    val hasObjectCostCap by hasObjectCostCapFlow.collectAsStateWithLifecycle(initialValue = initialHasObjectCostCap)
    val objectCostController = rememberObjectCostUiController(
        session = session,
        selectionKey = selectedObjectId,
        targetFullId = objId ?: liveSelectedObject?.fullId,
        cachedCost = liveSelectedObject?.costData,
        isConnected = isConnected,
        hasObjectCostCap = hasObjectCostCap,
    )

    val availableTabs =
        if (selectedObject == null) {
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
                BuildStudioTab.ALIGN,
                BuildStudioTab.ARRAY,
            )
        }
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
    LaunchedEffect(activeTab) {
        tabScrollState.scrollTo(0)
    }
    var status by remember { mutableStateOf<BuildStudioStatus?>(null) }

    fun setStatus(
        message: String,
        isError: Boolean = false,
    ) {
        status = BuildStudioStatus(message = message, isError = isError)
    }
    LaunchedEffect(externalStatusBanner) {
        externalStatusBanner?.let { (_, extStatus) ->
            status = extStatus
        }
    }
    var activeAssetPicker by remember { mutableStateOf<AssetPickerRequest?>(null) }
    var copiedFace by remember { mutableStateOf<CopiedFaceParameters?>(null) }
    val shapeClipboard by host.buildShapeClipboard.collectAsStateWithLifecycle()
    val unpackProgress by host.unpackProgress.collectAsStateWithLifecycle()
    var localCopyWearError by remember(selectedObjectId) {
        mutableStateOf<String?>(null)
    }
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

        UnpackProgressState.Idle -> localCopyWearError?.let { AsyncActionFeedback.Error(it) } ?: AsyncActionFeedback.Idle
    }
    val copyingContents = copyWearFeedback is AsyncActionFeedback.Running
    var pendingDeleteItem by remember { mutableStateOf<TaskInventoryItem?>(null) }
    var editingScriptId by rememberSaveable(objId) { mutableStateOf<String?>(null) }
    val editingScriptUuid = remember(editingScriptId) {
        editingScriptId?.let { raw -> runCatching { UUID.fromString(raw) }.getOrNull() }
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
    var readingNotecard by remember(selectedObjectId, objId) { mutableStateOf<TaskInventoryItem?>(null) }
    var notecardBody by remember(selectedObjectId, objId) { mutableStateOf<String?>(null) }
    var notecardEmbeddedItems by remember(selectedObjectId, objId) {
        mutableStateOf<List<NotecardEmbeddedItem>>(emptyList())
    }
    var notecardLoading by remember(selectedObjectId, objId) { mutableStateOf(false) }
    var notecardError by remember(selectedObjectId, objId) { mutableStateOf<String?>(null) }
    val notecardLoadFailedMsg = viewerStringResource("world_build_studio_notecard_load_failed", "Could not load notecard.")
    var notecardReloadNonce by remember(selectedObjectId, objId) { mutableIntStateOf(0) }
    var showAddItemDialog by remember { mutableStateOf(false) }
    var pendingNoCopyAddItem by remember { mutableStateOf<InventoryItem?>(null) }

    val readingNotecardItemId = readingNotecard?.itemId
    LaunchedEffect(objId, readingNotecardItemId, notecardReloadNonce) {
        val card = readingNotecard ?: return@LaunchedEffect
        val taskId = objId ?: run {
            notecardLoading = false
            notecardError = resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_notecard_object_id_unavailable", "Object ID is unavailable."))
            return@LaunchedEffect
        }
        notecardLoading = true
        notecardError = null
        notecardBody = null
        notecardEmbeddedItems = emptyList()
        try {
            val parsed = session.fetchTaskNotecard(taskId, card.itemId, card.ownerId, card.assetId)
            notecardBody = parsed.bodyText
            notecardEmbeddedItems = parsed.embeddedItems
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notecardError = if (e is IllegalStateException && !session.rlva.canViewNote()) {
                resources.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_viewnote_restricted", "Viewing or editing notecards is blocked by RLVa restrictions."))
            } else {
                e.toUserFacingError(context, fallbackMessage = notecardLoadFailedMsg)
            }
        } finally {
            notecardLoading = false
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
    var batchHistoryRevision by remember { mutableIntStateOf(0) }
    var lastEditWasBatch by remember { mutableStateOf(false) }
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
        batchHistoryRevision += 1
        if (canUndo) lastEditWasBatch = true
    }
    var shapeParams by remember(selectedObjectId) {
        mutableStateOf(
            initialBuildStudioShapeParams(
                restoredSnapshot = restoredSnapshot,
                baselineObject = baselineObject,
            ),
        )
    }
    var shapeSculpt by remember(selectedObjectId) {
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
    var batchCreationRevision by remember { mutableIntStateOf(0) }
    val canUndoBatchCreation = remember(batchCreationHistory, batchCreationRevision) { batchCreationHistory.canUndo }
    val canUndoBatch = remember(batchPositionHistory, batchHistoryRevision) { batchPositionHistory.canUndo }
    val canRedoBatch = remember(batchPositionHistory, batchHistoryRevision) { batchPositionHistory.canRedo }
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
        lastEditWasBatch = lastEditWasBatch,
        nextUndoKindLabel = nextUndoKind?.let { editKindLabels.getValue(it) },
        nextRedoKindLabel = nextRedoKind?.let { editKindLabels.getValue(it) },
        canUndoBatchCreation = canUndoBatchCreation,
    )
    val pendingDesktopBuildCommand by host.pendingDesktopBuildCommand.collectAsStateWithLifecycle()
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
            replayBuildStudioBatchCreationUndo(backend, resources, batchCreationHistory, { performHaptic(HapticEffect.REJECT) }, { m, e -> setStatus(m, isError = e) }) { batchCreationRevision += 1 }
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

    LaunchedEffect(pendingDesktopBuildCommand) {
        val req = pendingDesktopBuildCommand ?: return@LaunchedEffect
        when (req.command) {
            DesktopBuildCommand.UNDO -> {
                if (undoRedoUi.canUndo) {
                    handleBuildUndo()
                }
                host.consumeDesktopBuildCommand(req.requestId)
            }

            DesktopBuildCommand.REDO -> {
                if (undoRedoUi.canRedo) {
                    handleBuildRedo()
                }
                host.consumeDesktopBuildCommand(req.requestId)
            }

            else -> Unit
        }
    }

    var hasBufferedObjectMetadataEdits by remember(selectedObjectId) { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val committedTransformSnapshot = extendedFields.lastAppliedSnapshot
    val hasBufferedTransformEdits = selectedObject != null && hasBufferedBuildTransformEdits(
        fields = transformFields,
        baselinePosition = committedTransformSnapshot?.position ?: baselineObject?.position ?: Vec3.ZERO,
        baselineScale = committedTransformSnapshot?.scale ?: baselineObject?.scale ?: Vec3(0.5f, 0.5f, 0.5f),
        baselineRotationEulerDeg = committedTransformSnapshot?.rotationEulerDeg ?: initialEuler,
        posSizeDecimals = posSizeDecimals,
        rotDecimals = rotDecimals,
    )
    val hasUnsavedEdits = selectedObject != null && (hasBufferedObjectMetadataEdits || hasBufferedTransformEdits)
    val canDismissNow: () -> Boolean = {
        if (hasUnsavedEdits) {
            showDiscardConfirm = true
            false
        } else {
            true
        }
    }
    val requestClose: () -> Unit = {
        if (canDismissNow()) {
            onClose()
        }
    }
    RegisterDockedToolDismissGuard(canDismissNow)

    val panelBody: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        if (!includePanelChrome && hasUnsavedEdits) {
            StudioUnsavedEditsBadge(testTag = "build_studio_unsaved_indicator")
        }
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "build_reconnecting_banner")
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("build_studio_tab_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            BuildStudioSheetTabBarContent(
                host = host,
                availableTabs = availableTabs,
                activeTab = activeTab,
                onSelectTab = onSelectTab,
                undoRedoUi = undoRedoUi,
                onUndo = ::handleBuildUndo,
                onRedo = ::handleBuildRedo,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(columnScope = this, state = tabScrollState)
                .testTag("build_studio_tab_body"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (selectedObject != null || multiSelectEnabled || effectiveSelectedIds.isNotEmpty()) {
                BuildStudioSheetSelectionActionBar(
                    host = host,
                    backend = backend,
                    selectedObject = selectedObject,
                    liveSelectedObject = liveSelectedObject,
                    effectiveSelectedIds = effectiveSelectedIds,
                    rootLocalId = rootLocalId,
                    canLink = canLink,
                    isConnected = isConnected,
                    rlvaAllowsEdit = rlvaAllowsEdit,
                    objectCostController = objectCostController,
                    onSelectTab = onSelectTab,
                    onLinkSelected = onLinkSelected,
                    onOpenBackupObject = { showBackupObjectDialog = true },
                    onStatus = ::setStatus,
                )
            }

            // Compact Edit linked toggle, tappable part summary, stepper, and inline linkset outliner
            if (liveSelectedObject != null) {
                BuildStudioEditLinkedBarHost(
                    host = host,
                    session = session,
                    backend = backend,
                    liveSelectedObject = liveSelectedObject,
                    isConnected = isConnected,
                    rlvaAllowsEdit = rlvaAllowsEdit,
                    editLinkedEnabled = editLinkedEnabled,
                    onToggleEditLinked = onToggleEditLinked,
                    onSelectObject = onSelectObject,
                    onFocusCamera = onFocusCamera,
                    onStatus = ::setStatus,
                )
            }
            if (selectedObject != null && !rlvaAllowsEdit) BuildStudioRlvaEditBlockedBanner()
            BuildStudioSheetTabContent(
                host = host,
                backend = backend,
                activeTab = activeTab,
                selectedObject = selectedObject,
                liveSelectedObject = liveSelectedObject,
                inspectInfo = inspectInfo,
                effectiveSelectedIds = effectiveSelectedIds,
                rootLocalId = rootLocalId,
                canLink = canLink,
                isConnected = isConnected,
                rlvaAllowsRez = rlvaAllowsRez,
                rlvaAllowsEdit = rlvaAllowsEdit,
                rlvaAllowsViewNote = rlvaAllowsViewNote,
                rlvaAllowsViewScript = rlvaAllowsViewScript,
                canModifyObject = canModifyObject,
                readOnlyObjectMsg = readOnlyObjectMsg,
                isChildPrim = isChildPrim,
                isObjectLocked = isObjectLocked,
                multiSelectEnabled = multiSelectEnabled,
                initialFaceIndex = initialFaceIndex,
                gridSettings = gridSettings,
                defaultCreationPermissions = defaultCreationPermissions,
                posSizeDecimals = posSizeDecimals,
                rotDecimals = rotDecimals,
                transformFields = transformFields,
                extendedFields = extendedFields,
                shapeParams = shapeParams,
                onShapeParamsChange = { shapeParams = it },
                shapeSculpt = shapeSculpt,
                onSculptInfoChange = { shapeSculpt = it },
                shapeClipboard = shapeClipboard,
                copiedFace = copiedFace,
                onCopiedFaceChange = { copiedFace = it },
                assetDisplayNameCache = assetDisplayNameCache,
                historyRevision = historyRevision,
                copyingContents = copyingContents,
                copyWearFeedback = copyWearFeedback,
                batchPositionHistory = batchPositionHistory,
                batchCreationHistory = batchCreationHistory,
                selectionModes = selectionModes,
                onToggleMultiSelect = onToggleMultiSelect,
                onClearMultiSelect = onClearMultiSelect,
                onLinkSelected = onLinkSelected,
                onSelectObject = onSelectObject,
                onSelectTab = onSelectTab,
                onClose = onClose,
                onStartFaceDropper = onStartFaceDropper,
                onCaptureViewportBitmap = onCaptureViewportBitmap,
                onUpdateArrayGhostPreview = onUpdateArrayGhostPreview,
                onRequestDelete = { showDeleteConfirm = true },
                onOpenRezStudioPlan = { showRezStudioPlanWizard = true },
                onOpenImportOxp = { showOxpImportWizard = true },
                onOpenGroupPicker = { showGroupPickerState.value = true },
                onOpenDeedConfirm = { showDeedConfirmState.value = true },
                onOpenBulkContentPermissions = { showBulkContentPermissions = true },
                onOpenAssetPicker = { assetType, title, onPicked ->
                    activeAssetPicker = AssetPickerRequest(assetType, title, onPicked)
                },
                onClearCopyWearError = { localCopyWearError = null },
                onCopyWearError = { localCopyWearError = it },
                onShowAddItemDialog = { showAddItemDialog = true },
                onEditScriptId = { editingScriptId = it },
                onReadNotecard = { readingNotecard = it },
                onRequestDeleteItem = { pendingDeleteItem = it },
                onBufferedMetadataDirtyChange = { hasBufferedObjectMetadataEdits = it },
                onBatchAlignApplied = { afterMap ->
                    batchHistoryRevision += 1
                    lastEditWasBatch = true
                    syncPositionFieldsIfSelected(afterMap)
                },
                onBatchCreated = { batchCreationRevision += 1 },
                onRejectHaptic = { performHaptic(HapticEffect.REJECT) },
                onRecordEditTransition = ::recordEditTransition,
                onStatus = ::setStatus,
            )
        }

        status?.let { currentStatus ->
            BuildStudioStatusBanner(status = currentStatus)
        }
    }

    BuildStudioSheetPanelHost(
        includePanelChrome = includePanelChrome,
        host = host,
        selectedObject = selectedObject,
        liveSelectedObject = liveSelectedObject,
        inspectInfo = inspectInfo,
        isChildPrim = isChildPrim,
        showSelectionBeam = showSelectionBeam,
        hasUnsavedEdits = hasUnsavedEdits,
        collapsed = collapsed,
        embeddedInSheet = embeddedInSheet,
        onClose = requestClose,
        onToggleCollapsed = toggleCollapsed,
        performHaptic = performHaptic,
        modifier = modifier,
        panelBody = panelBody,
    )

    BuildStudioSheetDialogsHost(
        host = host,
        backend = backend,
        selectedObject = selectedObject,
        liveSelectedObject = liveSelectedObject,
        inspectInfo = inspectInfo,
        objId = objId,
        activeGroupId = activeGroupId,
        isConnected = isConnected,
        isObjectLocked = isObjectLocked,
        rlvaAllowsRez = rlvaAllowsRez,
        canModifyObject = canModifyObject,
        canMutateContents = canMutateContents,
        readOnlyObjectMsg = readOnlyObjectMsg,
        showDeleteConfirm = showDeleteConfirm,
        onDismissDeleteConfirm = { showDeleteConfirm = false },
        showDiscardConfirm = showDiscardConfirm,
        onDismissDiscardConfirm = { showDiscardConfirm = false },
        showRezStudioPlanWizard = showRezStudioPlanWizard,
        onDismissRezStudioPlanWizard = { showRezStudioPlanWizard = false },
        showOxpImportWizard = showOxpImportWizard,
        onDismissOxpImportWizard = { showOxpImportWizard = false },
        showBackupObjectDialog = showBackupObjectDialog,
        onDismissBackupObjectDialog = { showBackupObjectDialog = false },
        showGroupPickerState = showGroupPickerState,
        showDeedConfirmState = showDeedConfirmState,
        activeAssetPicker = activeAssetPicker,
        onDismissAssetPicker = { activeAssetPicker = null },
        pendingDeleteItem = pendingDeleteItem,
        onDismissPendingDeleteItem = { pendingDeleteItem = null },
        editingScript = editingScript,
        onDismissEditingScript = { editingScriptId = null },
        readingNotecard = readingNotecard,
        notecardReloadNonce = notecardReloadNonce,
        notecardLoading = notecardLoading,
        notecardError = notecardError,
        notecardBody = notecardBody,
        notecardEmbeddedItems = notecardEmbeddedItems,
        onDismissNotecard = { readingNotecard = null },
        onRetryNotecard = { notecardReloadNonce++ },
        showAddItemDialog = showAddItemDialog,
        onDismissAddItemDialog = { showAddItemDialog = false },
        onRequestNoCopyMove = { invItem ->
            pendingNoCopyAddItem = invItem
            showAddItemDialog = false
        },
        pendingNoCopyAddItem = pendingNoCopyAddItem,
        onDismissNoCopyAddItem = { pendingNoCopyAddItem = null },
        showBulkContentPermissions = showBulkContentPermissions,
        onDismissBulkContentPermissions = { showBulkContentPermissions = false },
        onClose = onClose,
        onStatus = ::setStatus,
    )
}

@Composable
private fun BuildStudioSheetPanelHost(
    includePanelChrome: Boolean,
    host: ViewerHost,
    selectedObject: SimObject?,
    liveSelectedObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
    isChildPrim: Boolean,
    showSelectionBeam: Boolean,
    hasUnsavedEdits: Boolean,
    collapsed: Boolean,
    embeddedInSheet: Boolean,
    onClose: () -> Unit,
    onToggleCollapsed: () -> Unit,
    performHaptic: (HapticEffect) -> Unit,
    modifier: Modifier,
    panelBody: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (includePanelChrome) {
        ThemedToolPanel(
            title =
            if (selectedObject ==
                null
            ) {
                viewerStringResource("world_build_studio_title", "Build Studio")
            } else {
                inspectInfo?.name?.ifBlank { null }
                    ?: viewerStringResource("world_build_studio_prim_number", "Prim #%1\$d", selectedObject.localId)
            },
            subtitle =
            if (liveSelectedObject == null) {
                viewerStringResource("world_build_studio_create_rez_subtitle", "Create & Rez Primitives")
            } else {
                val formattedX = LocaleFormatters.formatDecimal(liveSelectedObject.position.x, decimals = 1)
                val formattedY = LocaleFormatters.formatDecimal(liveSelectedObject.position.y, decimals = 1)
                val formattedZ = LocaleFormatters.formatDecimal(liveSelectedObject.position.z, decimals = 1)
                if (isChildPrim) {
                    viewerStringResource(
                        "world_build_studio_local_offset_subtitle",
                        "Local Offset %1\$s, %2\$s, %3\$s",
                        formattedX,
                        formattedY,
                        formattedZ,
                    )
                } else {
                    viewerStringResource(
                        "world_build_studio_region_pos_subtitle",
                        "Region Pos %1\$s, %2\$s, %3\$s",
                        formattedX,
                        formattedY,
                        formattedZ,
                    )
                }
            },
            accentColor = cs.primary,
            onClose = onClose,
            showBody = !collapsed,
            headerActions = {
                ThemedChip(
                    selected = showSelectionBeam,
                    onClick = {
                        host.setShowSelectionBeam(!showSelectionBeam)
                        performHaptic(HapticEffect.SELECTION_TICK)
                    },
                    label = {
                        Text(
                            text = if (showSelectionBeam) {
                                viewerStringResource("world_build_studio_beam_on", "Beam On")
                            } else {
                                viewerStringResource("world_build_studio_beam_off", "Beam Off")
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.World.TeleportZap,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_studio_beam_toggle"),
                )
                if (hasUnsavedEdits) {
                    StudioUnsavedEditsBadge(testTag = "build_studio_unsaved_indicator")
                }
                ThemedToolPanelCollapseButton(
                    collapsed = collapsed,
                    onToggle = onToggleCollapsed,
                    testTag = "build_studio_collapse_toggle",
                )
            },
            scrollableBody = false,
            compactBodyHeaderReserve = 180.dp,
            embeddedInSheet = embeddedInSheet,
            applyReadingMeasure = false,
            modifier = modifier.testTag("build_studio_sheet"),
            content = panelBody,
        )
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .testTag("build_studio_sheet"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            content = panelBody,
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BuildStudioSheetTabBarContent(
    host: ViewerHost,
    availableTabs: List<BuildStudioTab>,
    activeTab: BuildStudioTab,
    onSelectTab: (BuildStudioTab) -> Unit,
    undoRedoUi: BuildUndoRedoUiState,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    if (availableTabs.size > 1) {
        val entries =
            availableTabs.mapIndexed { idx, tab ->
                val tabLabel =
                    when (tab) {
                        BuildStudioTab.CREATE -> viewerStringResource("world_build_studio_tab_create", "Create")
                        BuildStudioTab.OBJECT -> viewerStringResource("world_build_studio_tab_object", "Object")
                        BuildStudioTab.PERMISSIONS -> viewerStringResource("world_build_studio_tab_perms", "Perms")
                        BuildStudioTab.SHAPE -> viewerStringResource("world_build_studio_tab_shape", "Shape")
                        BuildStudioTab.TEXTURE -> viewerStringResource("world_build_studio_tab_texture", "Texture")
                        BuildStudioTab.CONTENTS -> viewerStringResource("world_build_studio_tab_contents", "Contents")
                        BuildStudioTab.FEATURES -> viewerStringResource("world_build_studio_tab_features", "Features")
                        BuildStudioTab.ALIGN -> viewerStringResource("world_build_studio_tab_align", "Align")
                        BuildStudioTab.ARRAY -> viewerStringResource("world_build_studio_tab_array", "Array")
                    }
                app.linkpoint.viewer.SubViewEntry(
                    id = tab.name.lowercase(),
                    label = tabLabel,
                    shortLabel = tabLabel.take(3).uppercase(),
                    code = "0${idx + 1}",
                )
            }
        app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar(
            entries = entries,
            selectedId = activeTab.name.lowercase(),
            onSelect = { id ->
                host.subViews.select(app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD, id)
                availableTabs.firstOrNull { it.name.equals(id, ignoreCase = true) }?.let(onSelectTab)
            },
            modifier = Modifier.weight(1f),
            hideOnLcars = false,
            scrollable = true,
            testTagProvider = { entry -> "build_tab_${entry.id}" },
        )
    } else {
        Spacer(modifier = Modifier.weight(1f))
    }
    ThemedUndoRedoHeaderActions(
        canUndo = undoRedoUi.canUndo,
        canRedo = undoRedoUi.canRedo,
        onUndo = onUndo,
        onRedo = onRedo,
        undoTestTag = "build_studio_undo_button",
        redoTestTag = "build_studio_redo_button",
        undoContentDescription = undoRedoUi.undoContentDesc,
        redoContentDescription = undoRedoUi.redoContentDesc,
    )
}

@Composable
private fun BuildStudioSheetSelectionActionBar(
    host: ViewerHost,
    backend: LiveSessionBuildBackend,
    selectedObject: SimObject?,
    liveSelectedObject: SimObject?,
    effectiveSelectedIds: List<Long>,
    rootLocalId: Long?,
    canLink: Boolean,
    isConnected: Boolean,
    rlvaAllowsEdit: Boolean,
    objectCostController: ObjectCostUiController,
    onSelectTab: (BuildStudioTab) -> Unit,
    onLinkSelected: () -> Unit,
    onOpenBackupObject: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val resources = LocalContext.current.resources
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val summaryText =
        if (rootLocalId != null) {
            val count = effectiveSelectedIds.size.coerceAtLeast(1)
            viewerPluralStringResource(
                "world_build_studio_selection_summary",
                "%1\$d prim selected · #%2\$d",
                "%1\$d prims selected · Root #%2\$d",
                count,
                count,
                rootLocalId,
            )
        } else {
            viewerStringResource("world_build_studio_multi_select", "Multi-select")
        }
    val loadedCost =
        (objectCostController.state as? ResourceLoadState.Loaded)?.data
            ?: liveSelectedObject?.costData
    val landImpactLabel = viewerStringResource(
        "world_object_weights_land_impact_short",
        "Land Impact: %1\$s",
        loadedCost?.landImpact?.toString() ?: "—",
    )
    ThemedSelectionActionBar(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier.testTag("build_multiselect_bar"),
        summary = {
            Column(
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selectedObject != null) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = landImpactLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("build_selection_land_impact"),
                        )
                        ThemedButton(
                            onClick = objectCostController::toggleDetails,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("build_weights_more_info"),
                        ) {
                            Text(
                                stringResource(
                                    if (objectCostController.showDetails) {
                                        ViewerResourceBridge.stringResByName("world_object_weights_less_info", "Hide Info")
                                    } else {
                                        ViewerResourceBridge.stringResByName("world_object_weights_more_info", "More Info")
                                    },
                                ),
                            )
                        }
                    }
                }
            }
        },
        actions = {
            if (canLink) {
                ThemedButton(
                    onClick = {
                        host.subViews.select(
                            app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_BUILD,
                            BuildStudioTab.ALIGN.name.lowercase(),
                        )
                        onSelectTab(BuildStudioTab.ALIGN)
                    },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_align"),
                ) {
                    Text(viewerStringResource("world_build_studio_tab_align", "Align"))
                }
            }
            ThemedButton(
                enabled = isConnected && canLink && rlvaAllowsEdit,
                onClick = {
                    if (backend.linkObjects(effectiveSelectedIds) { onStatus(it, true) }) {
                        onLinkSelected()
                        onStatus(
                            resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("world_build_studio_linked_prims", "Linked %1\$d prim (root #%2\$d)", "Linked %1\$d prims (root #%2\$d)"),
                                effectiveSelectedIds.size,
                                effectiveSelectedIds.size,
                                rootLocalId ?: 0L,
                            ),
                            false,
                        )
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_link"),
            ) {
                Text(viewerStringResource("world_build_studio_link", "Link"))
            }
            ThemedButton(
                enabled = isConnected && selectedObject != null && rlvaAllowsEdit,
                onClick = {
                    val ids =
                        if (effectiveSelectedIds.isNotEmpty()) {
                            effectiveSelectedIds
                        } else {
                            listOfNotNull(
                                selectedObject?.localId,
                            )
                        }
                    if (ids.isNotEmpty()) {
                        if (backend.delinkObjects(ids) { onStatus(it, true) }) {
                            onStatus(resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_delink_requested", "Delink requested")), false)
                        }
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_bar_delink"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(viewerStringResource("world_build_studio_delink", "Delink"))
            }
            if (selectedObject != null) {
                ThemedButton(
                    enabled = isConnected,
                    onClick = onOpenBackupObject,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_bar_backup_object"),
                ) {
                    Text(viewerStringResource("world_action_backup_object_chip", "Backup Object"))
                }
            }
        },
    )
    if (selectedObject != null && objectCostController.showDetails) {
        ObjectWeightsBreakdownCard(
            state = objectCostController.state,
            onRefresh = objectCostController.refresh,
            cardTestTag = "build_weights_breakdown_card",
            refreshTestTag = "build_weights_refresh",
        )
    }
}

@Composable
private fun BuildStudioSheetTabContent(
    host: ViewerHost,
    backend: LiveSessionBuildBackend,
    activeTab: BuildStudioTab,
    selectedObject: SimObject?,
    liveSelectedObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
    effectiveSelectedIds: List<Long>,
    rootLocalId: Long?,
    canLink: Boolean,
    isConnected: Boolean,
    rlvaAllowsRez: Boolean,
    rlvaAllowsEdit: Boolean,
    rlvaAllowsViewNote: Boolean,
    rlvaAllowsViewScript: Boolean,
    canModifyObject: Boolean,
    readOnlyObjectMsg: String,
    isChildPrim: Boolean,
    isObjectLocked: Boolean,
    multiSelectEnabled: Boolean,
    initialFaceIndex: Int,
    gridSettings: BuildGridSettings,
    defaultCreationPermissions: app.linkpoint.core.model.DefaultCreationPermissions,
    posSizeDecimals: Int,
    rotDecimals: Int,
    transformFields: BuildStudioTransformFields,
    extendedFields: BuildStudioExtendedFields,
    shapeParams: app.linkpoint.core.scene.PrimParams,
    onShapeParamsChange: (app.linkpoint.core.scene.PrimParams) -> Unit,
    shapeSculpt: app.linkpoint.core.scene.SculptInfo?,
    onSculptInfoChange: (app.linkpoint.core.scene.SculptInfo?) -> Unit,
    shapeClipboard: app.linkpoint.viewer.BuildShapeClipboard?,
    copiedFace: CopiedFaceParameters?,
    onCopiedFaceChange: (CopiedFaceParameters?) -> Unit,
    assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    historyRevision: Int,
    copyingContents: Boolean,
    copyWearFeedback: AsyncActionFeedback,
    batchPositionHistory: BuildBatchPositionHistory,
    batchCreationHistory: BuildBatchCreationHistory,
    selectionModes: BuildStudioSelectionModes,
    onToggleMultiSelect: (Boolean) -> Unit,
    onClearMultiSelect: () -> Unit,
    onLinkSelected: () -> Unit,
    onSelectObject: (SimObject) -> Unit,
    onSelectTab: (BuildStudioTab) -> Unit,
    onClose: () -> Unit,
    onStartFaceDropper: (() -> Unit)?,
    onCaptureViewportBitmap: (suspend () -> Bitmap?)?,
    onUpdateArrayGhostPreview: (app.linkpoint.core.scene.ProceduralArrayGhostPreview?) -> Unit,
    onRequestDelete: () -> Unit,
    onOpenRezStudioPlan: () -> Unit,
    onOpenImportOxp: () -> Unit,
    onOpenGroupPicker: () -> Unit,
    onOpenDeedConfirm: () -> Unit,
    onOpenBulkContentPermissions: () -> Unit,
    onOpenAssetPicker: (Int, String, (UUID, String) -> Unit) -> Unit,
    onClearCopyWearError: () -> Unit,
    onCopyWearError: (String) -> Unit,
    onShowAddItemDialog: () -> Unit,
    onEditScriptId: (String) -> Unit,
    onReadNotecard: (TaskInventoryItem) -> Unit,
    onRequestDeleteItem: (TaskInventoryItem) -> Unit,
    onBufferedMetadataDirtyChange: (Boolean) -> Unit,
    onBatchAlignApplied: (Map<Long, Vec3>) -> Unit,
    onBatchCreated: () -> Unit,
    onRejectHaptic: () -> Unit,
    onRecordEditTransition: (
        kind: BuildEditKind,
        beforeTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot,
        afterTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val session = host.session
    val resources = LocalContext.current.resources
    val foliageSelection = remember { FoliageRezzerSelectionState() }
    when (activeTab) {
        BuildStudioTab.CREATE -> {
            BuildStudioCreateTabHost(
                backend = backend,
                selectedObject = selectedObject,
                rlvaAllowsRez = rlvaAllowsRez,
                rlvaAllowsEdit = rlvaAllowsEdit,
                multiSelectEnabled = multiSelectEnabled,
                canLink = canLink,
                effectiveSelectedIds = effectiveSelectedIds,
                rootLocalId = rootLocalId,
                onToggleMultiSelect = onToggleMultiSelect,
                onClearMultiSelect = onClearMultiSelect,
                onLinkSelected = onLinkSelected,
                onRequestDelete = onRequestDelete,
                onOpenRezStudioPlan = onOpenRezStudioPlan,
                onOpenImportOxp = onOpenImportOxp,
                gridSettings = gridSettings,
                onUpdateGridSettings = host::updateBuildGridSettings,
                defaultCreationPermissions = defaultCreationPermissions,
                onUpdateDefaultCreationPermissions = host::updateDefaultCreationPermissions,
                foliageSelection = foliageSelection,
                selectionModes = selectionModes,
                onStatus = onStatus,
            )
        }

        BuildStudioTab.OBJECT -> {
            if (selectedObject != null) {
                BuildStudioObjectTabHost(
                    session = session,
                    backend = backend,
                    selectedObject = selectedObject,
                    liveSelectedObject = liveSelectedObject,
                    effectiveSelectedIds = effectiveSelectedIds,
                    inspectInfo = inspectInfo,
                    gridSettings = gridSettings,
                    posSizeDecimals = posSizeDecimals,
                    rotDecimals = rotDecimals,
                    isChildPrim = isChildPrim,
                    isObjectLocked = isObjectLocked,
                    transformFields = transformFields,
                    extendedFields = extendedFields,
                    onSelectTab = onSelectTab,
                    onRecordEditTransition = onRecordEditTransition,
                    onStatus = onStatus,
                    host = host,
                    rlvaAllowsEdit = rlvaAllowsEdit,
                    onBufferedMetadataDirtyChange = onBufferedMetadataDirtyChange,
                )
            }
        }

        BuildStudioTab.PERMISSIONS -> {
            if (selectedObject != null) {
                BuildStudioPermissionsTabHost(
                    session = session,
                    backend = backend,
                    selectedObject = selectedObject,
                    inspectInfo = inspectInfo,
                    isConnected = isConnected && rlvaAllowsEdit,
                    onOpenGroupPicker = onOpenGroupPicker,
                    onOpenDeedConfirm = onOpenDeedConfirm,
                    onOpenBulkContentPermissions = onOpenBulkContentPermissions,
                    onStatus = onStatus,
                )
            }
        }

        BuildStudioTab.SHAPE -> {
            if (selectedObject != null) {
                BuildStudioShapeTabHost(
                    backend = backend,
                    selectedObject = liveSelectedObject ?: selectedObject,
                    shapeParams = shapeParams,
                    onShapeParamsChange = onShapeParamsChange,
                    sculptInfo = shapeSculpt,
                    onSculptInfoChange = onSculptInfoChange,
                    shapeClipboard = shapeClipboard,
                    onShapeClipboardChange = { host.buildShapeClipboard.value = it },
                    canModifyObject = canModifyObject,
                    readOnlyMsg = readOnlyObjectMsg,
                    assetDisplayNameCache = assetDisplayNameCache,
                    historyRevision = historyRevision,
                    onOpenAssetPicker = onOpenAssetPicker,
                    onRecordShapeEdit = { nextParams, nextSculpt ->
                        onRecordEditTransition(BuildEditKind.SHAPE, { it }) { base ->
                            base.copy(params = nextParams, sculpt = nextSculpt)
                        }
                    },
                    onStatus = onStatus,
                    host = host,
                )
            }
        }

        BuildStudioTab.TEXTURE -> if (selectedObject != null) {
            BuildStudioTextureTabHost(
                session = session,
                backend = backend,
                swatchSession = host.liveBuildStudioSwatches(),
                selectedObject = selectedObject,
                effectiveSelectedIds = effectiveSelectedIds,
                isTextureTabActive = activeTab == BuildStudioTab.TEXTURE,
                initialFaceIndex = initialFaceIndex,
                extendedFields = extendedFields,
                historyRevision = historyRevision,
                copiedFace = copiedFace,
                onCopiedFaceChange = onCopiedFaceChange,
                assetDisplayNameCache = assetDisplayNameCache,
                canModifyObject = canModifyObject,
                readOnlyMsg = readOnlyObjectMsg,
                onOpenAssetPicker = onOpenAssetPicker,
                onRecordTextureEdit = { prevTex, nextTex ->
                    onRecordEditTransition(
                        BuildEditKind.TEXTURE,
                        { it.copy(texture = prevTex) },
                        { it.copy(texture = nextTex) },
                    )
                },
                onRecordLegacyMaterialEdit = { prevTex, nextTex, prevMat, nextMat ->
                    onRecordEditTransition(
                        BuildEditKind.LEGACY_MATERIAL,
                        { it.copy(texture = prevTex, legacyMaterial = prevMat) },
                        { it.copy(texture = nextTex, legacyMaterial = nextMat) },
                    )
                },
                onRecordPbrMaterialEdit = { prevTex, nextTex, prevLegacy, nextLegacy, prevPbr, nextPbr ->
                    onRecordEditTransition(
                        BuildEditKind.PBR_MATERIAL,
                        {
                            it.copy(
                                texture = prevTex,
                                legacyMaterial = prevLegacy,
                                pbrMaterial = prevPbr,
                            )
                        },
                        {
                            it.copy(
                                texture = nextTex,
                                legacyMaterial = nextLegacy,
                                pbrMaterial = nextPbr,
                            )
                        },
                    )
                },
                onStartFaceDropper = onStartFaceDropper,
                onStatus = onStatus,
                onClose = onClose,
                materialEnv = rememberLiveBuildMaterialEnvironment(host),
                colorSampler = rememberBuildStudioColorSamplerState(
                    onCaptureViewportBitmap = onCaptureViewportBitmap,
                    onStatus = onStatus,
                    host = host,
                ),
            )
        }

        BuildStudioTab.FEATURES -> {
            if (selectedObject != null) {
                val baseObj = liveSelectedObject ?: selectedObject
                val currentFeatures = extendedFields.featuresSnapshot
                val effectiveFeaturesObject = remember(baseObj, currentFeatures) {
                    baseObj.copy(
                        light = currentFeatures.light,
                        lightImage = currentFeatures.lightImage,
                        hasFlexible = currentFeatures.flexible != null,
                        flexible = currentFeatures.flexible,
                        physicsData = currentFeatures.physicsData,
                    )
                }
                BuildStudioFeaturesTabHost(
                    session = session,
                    backend = backend,
                    selectedObject = effectiveFeaturesObject,
                    inspectInfo = inspectInfo,
                    assetDisplayNameCache = assetDisplayNameCache,
                    rlvaAllowsEdit = rlvaAllowsEdit,
                    onOpenAssetPicker = onOpenAssetPicker,
                    onStatus = onStatus,
                    host = host,
                    onRecordFeatureEdit = { beforeFeatures, afterFeatures ->
                        extendedFields.featuresSnapshot = afterFeatures
                        onRecordEditTransition(
                            BuildEditKind.FEATURES,
                            { it.copy(features = beforeFeatures) },
                            { it.copy(features = afterFeatures) },
                        )
                    },
                    colorSampler = rememberBuildStudioColorSamplerState(
                        onCaptureViewportBitmap = onCaptureViewportBitmap,
                        onStatus = onStatus,
                        host = host,
                    ),
                )
            }
        }

        BuildStudioTab.CONTENTS -> {
            if (selectedObject != null) {
                BuildStudioContentsTabHost(
                    host = host,
                    backend = backend,
                    selectedObject = selectedObject,
                    inspectInfo = inspectInfo,
                    isConnected = isConnected,
                    rlvaAllowsEdit = rlvaAllowsEdit,
                    rlvaAllowsViewNote = rlvaAllowsViewNote,
                    rlvaAllowsViewScript = rlvaAllowsViewScript,
                    copyingContents = copyingContents,
                    copyWearFeedback = copyWearFeedback,
                    onClearCopyWearError = onClearCopyWearError,
                    onCopyWearError = onCopyWearError,
                    onShowAddItemDialog = onShowAddItemDialog,
                    onEditScript = {
                        if (!rlvaAllowsViewScript) {
                            onStatus(resources.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_viewscript_restricted", "Viewing or editing scripts is blocked by RLVa restrictions.")), true)
                        } else {
                            onEditScriptId(it.itemId.toString())
                        }
                    },
                    onViewNotecard = {
                        if (!rlvaAllowsViewNote) {
                            onStatus(resources.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_viewnote_restricted", "Viewing or editing notecards is blocked by RLVa restrictions.")), true)
                        } else {
                            onReadNotecard(it)
                        }
                    },
                    onRequestDeleteItem = onRequestDeleteItem,
                    onOpenBulkContentPermissions = onOpenBulkContentPermissions,
                    onStatus = onStatus,
                )
            }
        }

        BuildStudioTab.ALIGN -> {
            BuildStudioAlignTabHost(
                session = session,
                effectiveSelectedIds = effectiveSelectedIds,
                rootLocalId = rootLocalId,
                isConnected = isConnected && rlvaAllowsEdit,
                onExecuteAlign = { mode, axis, edge, anchorToRoot ->
                    executeBuildStudioAlign(
                        backend = backend,
                        resources = resources,
                        effectiveSelectedIds = effectiveSelectedIds,
                        mode = mode,
                        axis = axis,
                        edge = edge,
                        anchorToRoot = anchorToRoot,
                        batchPositionHistory = batchPositionHistory,
                        onReject = onRejectHaptic,
                        onStatus = onStatus,
                        onBatchApplied = onBatchAlignApplied,
                    )
                },
            )
        }

        BuildStudioTab.ARRAY -> BuildStudioArrayTabHost(
            session = session,
            backend = backend,
            selectedObject = liveSelectedObject,
            isConnected = isConnected,
            rlvaAllowsRez = rlvaAllowsRez,
            sourceObjectModifiable = !isObjectLocked && canModifyObject,
            batchCreationHistory = batchCreationHistory,
            onBatchCreated = onBatchCreated,
            onSelectObject = onSelectObject,
            onUpdateArrayGhostPreview = onUpdateArrayGhostPreview,
            onStatus = onStatus,
        )
    }
}
