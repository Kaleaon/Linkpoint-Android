package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.EditHistoryStack
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.util.UUID

internal data class BuildStudioRecompositionObserver(
    val onRootComposition: () -> Unit = {},
    val onActiveTabComposition: (BuildStudioTab) -> Unit = {},
)

internal val LocalBuildStudioRecompositionObserver = staticCompositionLocalOf<BuildStudioRecompositionObserver?> { null }

internal val LocalBuildStudioAssetDisplayNameBuilder =
    staticCompositionLocalOf<suspend (InventoryState) -> Map<UUID, String>> {
        { state ->
            BuildStudioTextureLogic.buildAssetDisplayNameMapOffMainThread(
                state = state,
                dispatcher = Dispatchers.Default,
            )
        }
    }

internal fun BuildStudioTab.needsAssetDisplayNames(): Boolean = this == BuildStudioTab.SHAPE || this == BuildStudioTab.TEXTURE || this == BuildStudioTab.FEATURES

internal class BuildStudioAssetDisplayNameCache(
    private val buildMap: suspend (InventoryState) -> Map<UUID, String> = { state ->
        BuildStudioTextureLogic.buildAssetDisplayNameMapOffMainThread(
            state = state,
            dispatcher = Dispatchers.Default,
        )
    },
) {
    private var cachedState: InventoryState? = null
    private var hasLoaded: Boolean = false
    var assetDisplayNames: Map<UUID, String> by mutableStateOf(emptyMap())
        private set

    suspend fun syncFromInventory(
        inventoryFlow: StateFlow<InventoryState>,
        isCrawlingProvider: () -> Boolean,
    ) {
        inventoryFlow.collectLatest { state ->
            if (hasLoaded && (cachedState === state || cachedState == state)) {
                return@collectLatest
            }
            val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
                queryChanged = false,
                isCrawling = isCrawlingProvider(),
                hasPreviousResult = hasLoaded,
            )
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            val built = buildMap(state)
            cachedState = state
            assetDisplayNames = built
            hasLoaded = true
        }
    }
}

@Composable
internal fun BuildStudioAssetDisplayNameEffect(
    session: ViewerSession,
    cache: BuildStudioAssetDisplayNameCache,
) {
    LaunchedEffect(session, cache) {
        cache.syncFromInventory(
            inventoryFlow = session.inventory,
            isCrawlingProvider = { session.inventoryCrawlProgress.value.isCrawling },
        )
    }
}

@Composable
private fun rememberScopedLinksetMembers(
    session: ViewerSession,
    liveSelectedObject: SimObject?,
): List<SimObject> {
    val liveSelectedObjectId = liveSelectedObject?.localId
    val liveSelectedObjectParentId = liveSelectedObject?.parentId
    val initialMembers = remember(session, liveSelectedObjectId, liveSelectedObjectParentId) {
        if (liveSelectedObject == null) {
            emptyList()
        } else {
            session.scene.linksetMembers(liveSelectedObject)
        }
    }
    val membersFlow = remember(session, liveSelectedObjectId, liveSelectedObjectParentId) {
        if (liveSelectedObject == null) {
            flowOf<Pair<Long?, List<SimObject>>>(null to emptyList())
        } else {
            session.scene.structuralRevision
                .map {
                    val current = session.scene.get(liveSelectedObject.localId) ?: liveSelectedObject
                    liveSelectedObject.localId to session.scene.linksetMembers(current)
                }
                .distinctUntilChanged()
        }
    }
    val collected = membersFlow
        .collectAsStateWithLifecycle(initialValue = liveSelectedObjectId to initialMembers)
        .value
    return if (collected.first == liveSelectedObjectId) {
        collected.second
    } else {
        initialMembers
    }
}

@Composable
internal fun BuildStudioEditLinkedBarHost(
    host: ViewerHost,
    session: ViewerSession,
    backend: BuildMutationBackend,
    liveSelectedObject: SimObject,
    isConnected: Boolean,
    rlvaAllowsEdit: Boolean,
    editLinkedEnabled: Boolean,
    onToggleEditLinked: (Boolean) -> Unit,
    onSelectObject: (SimObject) -> Unit,
    onFocusCamera: (CameraFocusTarget) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val linksetMembers = rememberScopedLinksetMembers(session, liveSelectedObject)
    if (linksetMembers.size >= 2) {
        val resources = LocalContext.current.resources
        val propsMap by session.objectProperties.collectAsStateWithLifecycle()
        val knownNames by session.knownNames.collectAsStateWithLifecycle()
        val knownGroupNames by session.knownGroupNames.collectAsStateWithLifecycle()
        val rootLocalId = linksetMembers.first().localId
        var outlinerExpanded by remember(rootLocalId) { mutableStateOf(false) }

        val outlinerParts = remember(linksetMembers, propsMap, knownNames, knownGroupNames) {
            buildLiveOutlinerParts(
                members = linksetMembers,
                propsMap = propsMap,
                propsLookup = { localId, fullId -> session.objectPropertiesFor(localId, fullId) },
                knownNames = knownNames,
                knownGroupNames = knownGroupNames,
            )
        }
        val activePartName = outlinerParts
            .firstOrNull { it.localId == liveSelectedObject.localId }
            ?.name
            ?: "#${liveSelectedObject.localId}"
        val requestPartProperties = rememberLinksetPartsPropertyLoader(
            session = session,
            isConnected = isConnected,
            objectKey = rootLocalId,
        )

        BuildStudioEditLinkedBar(
            liveSelectedObject = liveSelectedObject,
            linksetMembers = linksetMembers,
            editLinkedEnabled = editLinkedEnabled,
            onToggleEditLinked = onToggleEditLinked,
            onSelectObject = onSelectObject,
            activePartName = activePartName,
            outlinerExpanded = outlinerExpanded,
            onToggleOutlinerExpanded = { outlinerExpanded = !outlinerExpanded },
        ) {
            BuildStudioLinksetOutliner(
                outlinerKey = rootLocalId,
                parts = outlinerParts,
                selectedLocalIds = setOf(liveSelectedObject.localId),
                canDelink = isConnected && rlvaAllowsEdit,
                onSelectPart = { part ->
                    val action = resolveOutlinerSelectionAction(
                        part = part,
                        editLinkedEnabled = editLinkedEnabled,
                        multiSelectEnabled = false,
                    )
                    if (action.enableEditLinked) {
                        onToggleEditLinked(true)
                    }
                    val targetObj = linksetMembers.firstOrNull { it.localId == action.targetLocalId }
                    if (targetObj != null) {
                        onSelectObject(targetObj)
                    }
                },
                onFocusPart = { part ->
                    val targetObj = linksetMembers.firstOrNull { it.localId == part.localId }
                    if (targetObj != null) {
                        val worldPos = session.scene.worldTransform(targetObj)?.first ?: targetObj.position
                        onFocusCamera(
                            CameraFocusTarget(
                                fallbackPosition = worldPos,
                                localId = targetObj.localId,
                                fullId = part.fullId,
                                displayName = part.name,
                            ),
                        )
                    }
                },
                onDelinkPart = { part ->
                    if (backend.delinkObjects(listOf(part.localId)) { onStatus(it, true) }) {
                        onStatus(resources.getString(R.string.world_build_studio_status_delink_requested), false)
                    }
                },
                onRequestVisiblePartProperties = requestPartProperties,
                host = host,
            )
        }
    }
}

@Composable
internal fun BuildStudioCreateTabHost(
    backend: BuildMutationBackend,
    selectedObject: SimObject?,
    rlvaAllowsRez: Boolean,
    rlvaAllowsEdit: Boolean,
    multiSelectEnabled: Boolean,
    canLink: Boolean,
    effectiveSelectedIds: List<Long>,
    rootLocalId: Long?,
    onToggleMultiSelect: (Boolean) -> Unit,
    onClearMultiSelect: () -> Unit,
    onLinkSelected: () -> Unit,
    onRequestDelete: () -> Unit,
    onOpenRezStudioPlan: () -> Unit,
    onOpenImportOxp: () -> Unit,
    gridSettings: BuildGridSettings,
    onUpdateGridSettings: ((BuildGridSettings) -> BuildGridSettings) -> Unit,
    defaultCreationPermissions: app.linkpoint.core.model.DefaultCreationPermissions,
    onUpdateDefaultCreationPermissions: ((app.linkpoint.core.model.DefaultCreationPermissions) -> app.linkpoint.core.model.DefaultCreationPermissions) -> Unit,
    foliageSelection: FoliageRezzerSelectionState,
    selectionModes: BuildStudioSelectionModes,
    onStatus: (String, Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.CREATE)
    BuildStudioCreateTab(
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
        onUpdateGridSettings = onUpdateGridSettings,
        defaultCreationPermissions = defaultCreationPermissions,
        onUpdateDefaultCreationPermissions = onUpdateDefaultCreationPermissions,
        foliageSelection = foliageSelection,
        selectionModes = selectionModes,
        onStatus = onStatus,
    )
}

@Composable
internal fun BuildStudioObjectTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    liveSelectedObject: SimObject?,
    effectiveSelectedIds: List<Long>,
    inspectInfo: ObjectInspectInfo?,
    gridSettings: BuildGridSettings,
    posSizeDecimals: Int,
    rotDecimals: Int,
    isChildPrim: Boolean,
    isObjectLocked: Boolean,
    transformFields: BuildStudioTransformFields,
    extendedFields: BuildStudioExtendedFields,
    onSelectTab: (BuildStudioTab) -> Unit,
    onRecordEditTransition: (
        BuildEditKind,
        (BuildObjectSnapshot) -> BuildObjectSnapshot,
        (BuildObjectSnapshot) -> BuildObjectSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost,
    rlvaAllowsEdit: Boolean,
    onBufferedMetadataDirtyChange: (Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.OBJECT)
    val propsMap by session.objectProperties.collectAsStateWithLifecycle()
    BuildStudioObjectTab(
        backend = backend,
        selectedObject = selectedObject,
        liveSelectedObject = liveSelectedObject,
        effectiveSelectedIds = effectiveSelectedIds,
        propsMap = propsMap,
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

@Composable
internal fun BuildStudioPermissionsTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    isConnected: Boolean,
    onOpenGroupPicker: () -> Unit,
    onOpenDeedConfirm: () -> Unit,
    onOpenBulkContentPermissions: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.PERMISSIONS)
    val groups by session.groups.collectAsStateWithLifecycle()
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    BuildStudioPermissionsTab(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        groups = groups,
        knownNames = knownNames,
        isConnected = isConnected,
        onOpenGroupPicker = onOpenGroupPicker,
        onOpenDeedConfirm = onOpenDeedConfirm,
        onOpenBulkContentPermissions = onOpenBulkContentPermissions,
        onStatus = onStatus,
    )
}

@Composable
internal fun BuildStudioShapeTabHost(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    shapeParams: PrimParams,
    onShapeParamsChange: (PrimParams) -> Unit,
    sculptInfo: SculptInfo?,
    onSculptInfoChange: (SculptInfo?) -> Unit,
    shapeClipboard: BuildShapeClipboard?,
    onShapeClipboardChange: (BuildShapeClipboard) -> Unit,
    canModifyObject: Boolean,
    readOnlyMsg: String,
    assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    historyRevision: Int,
    onOpenAssetPicker: (Int, String, (UUID, String) -> Unit) -> Unit,
    onRecordShapeEdit: (PrimParams, SculptInfo?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.SHAPE)
    BuildStudioShapeTab(
        backend = backend,
        selectedObject = selectedObject,
        shapeParams = shapeParams,
        onShapeParamsChange = onShapeParamsChange,
        sculptInfo = sculptInfo,
        onSculptInfoChange = onSculptInfoChange,
        shapeClipboard = shapeClipboard,
        onShapeClipboardChange = onShapeClipboardChange,
        canModifyObject = canModifyObject,
        readOnlyMsg = readOnlyMsg,
        assetDisplayNames = assetDisplayNameCache.assetDisplayNames,
        historyRevision = historyRevision,
        onOpenAssetPicker = onOpenAssetPicker,
        onRecordShapeEdit = onRecordShapeEdit,
        onStatus = onStatus,
        host = host,
    )
}

@Composable
internal fun BuildStudioTextureTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    swatchSession: BuildStudioMaterialSwatchSession,
    selectedObject: SimObject,
    effectiveSelectedIds: List<Long>,
    isTextureTabActive: Boolean,
    initialFaceIndex: Int,
    extendedFields: BuildStudioExtendedFields,
    historyRevision: Int,
    copiedFace: CopiedFaceParameters?,
    onCopiedFaceChange: (CopiedFaceParameters?) -> Unit,
    assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    canModifyObject: Boolean,
    readOnlyMsg: String,
    onOpenAssetPicker: (Int, String, (UUID, String) -> Unit) -> Unit,
    onRecordTextureEdit: (BuildTextureSnapshot, BuildTextureSnapshot) -> Unit,
    onRecordLegacyMaterialEdit: (
        BuildTextureSnapshot,
        BuildTextureSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildLegacyMaterialSnapshot,
    ) -> Unit,
    onRecordPbrMaterialEdit: (
        BuildTextureSnapshot,
        BuildTextureSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildLegacyMaterialSnapshot,
        BuildPbrMaterialSnapshot,
        BuildPbrMaterialSnapshot,
    ) -> Unit,
    onStartFaceDropper: (() -> Unit)?,
    onStatus: (String, Boolean) -> Unit,
    onClose: () -> Unit,
    materialEnv: BuildMaterialEnvironment,
    colorSampler: BuildStudioColorSamplerState,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.TEXTURE)
    val capabilities by session.capabilities.collectAsStateWithLifecycle()
    BuildStudioTextureTab(
        backend = backend,
        swatchSession = swatchSession,
        selectedObject = selectedObject,
        effectiveSelectedIds = effectiveSelectedIds,
        isTextureTabActive = isTextureTabActive,
        initialFaceIndex = initialFaceIndex,
        extendedFields = extendedFields,
        historyRevision = historyRevision,
        copiedFace = copiedFace,
        onCopiedFaceChange = onCopiedFaceChange,
        capabilities = capabilities,
        assetDisplayNames = assetDisplayNameCache.assetDisplayNames,
        canModifyObject = canModifyObject,
        readOnlyMsg = readOnlyMsg,
        onOpenAssetPicker = onOpenAssetPicker,
        onRecordTextureEdit = onRecordTextureEdit,
        onRecordLegacyMaterialEdit = onRecordLegacyMaterialEdit,
        onRecordPbrMaterialEdit = onRecordPbrMaterialEdit,
        onStartFaceDropper = onStartFaceDropper,
        onStatus = onStatus,
        onClose = onClose,
        materialEnv = materialEnv,
        colorSampler = colorSampler,
    )
}

@Composable
internal fun BuildStudioFeaturesTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    rlvaAllowsEdit: Boolean,
    onOpenAssetPicker: (Int, String, (UUID, String) -> Unit) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost,
    onRecordFeatureEdit: (BuildFeaturesSnapshot, BuildFeaturesSnapshot) -> Unit,
    colorSampler: BuildStudioColorSamplerState,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.FEATURES)
    val capabilities by session.capabilities.collectAsStateWithLifecycle()
    BuildStudioFeaturesTab(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        assetDisplayNames = assetDisplayNameCache.assetDisplayNames,
        capabilities = capabilities,
        rlvaAllowsEdit = rlvaAllowsEdit,
        onOpenAssetPicker = onOpenAssetPicker,
        onStatus = onStatus,
        host = host,
        onRecordFeatureEdit = onRecordFeatureEdit,
        colorSampler = colorSampler,
    )
}

@Composable
internal fun BuildStudioContentsTabHost(
    host: ViewerHost,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    isConnected: Boolean,
    rlvaAllowsEdit: Boolean,
    rlvaAllowsViewNote: Boolean,
    rlvaAllowsViewScript: Boolean,
    copyingContents: Boolean,
    copyWearFeedback: AsyncActionFeedback,
    onClearCopyWearError: () -> Unit,
    onCopyWearError: (String) -> Unit,
    onShowAddItemDialog: () -> Unit,
    onEditScript: (TaskInventoryItem) -> Unit,
    onViewNotecard: (TaskInventoryItem) -> Unit,
    onRequestDeleteItem: (TaskInventoryItem) -> Unit,
    onOpenBulkContentPermissions: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.CONTENTS)
    val session = host.session
    val objId = selectedObject.fullId
    val taskInventories by session.taskInventories.collectAsStateWithLifecycle()
    val taskInventoryStates by session.taskInventoryStates.collectAsStateWithLifecycle()
    val scriptStatusMap by session.scriptRunningStates.collectAsStateWithLifecycle()

    val selectedTaskInventoryMissing = objId != null && taskInventories[objId] == null && taskInventoryStates[objId] == null
    LaunchedEffect(selectedObject.localId, isConnected, selectedTaskInventoryMissing) {
        if (isConnected) {
            val alreadyLoading = objId != null && taskInventoryStates[objId] is TaskInventoryLoadState.Loading
            if (selectedTaskInventoryMissing || !alreadyLoading) {
                val _ = runConnectedSessionAction(session) {
                    session.requestTaskInventory(selectedObject.localId)
                }
            }
        }
    }

    BuildStudioContentsTab(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        items = objId?.let { taskInventories[it] },
        loadState = objId?.let { taskInventoryStates[it] },
        scriptStatusMap = scriptStatusMap,
        host = host,
        rlvaAllowsEdit = rlvaAllowsEdit,
        rlvaAllowsViewNote = rlvaAllowsViewNote,
        rlvaAllowsViewScript = rlvaAllowsViewScript,
        copyingContents = copyingContents,
        copyWearFeedback = copyWearFeedback,
        onClearCopyWearError = onClearCopyWearError,
        onCopyWearError = onCopyWearError,
        onShowAddItemDialog = onShowAddItemDialog,
        onEditScript = onEditScript,
        onViewNotecard = onViewNotecard,
        onRequestDeleteItem = onRequestDeleteItem,
        onOpenBulkContentPermissions = onOpenBulkContentPermissions,
        onStatus = onStatus,
    )
}

@Composable
internal fun BuildStudioAlignTabHost(
    session: ViewerSession,
    effectiveSelectedIds: List<Long>,
    rootLocalId: Long?,
    isConnected: Boolean,
    onExecuteAlign: (AlignMode, AlignAxis, AlignEdge, Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.ALIGN)
    val initialPromotedRoots = remember(session, effectiveSelectedIds) {
        PrimAlignSolver.promoteLinksetRoots(session.scene, effectiveSelectedIds)
    }
    val promotedAlignRootsFlow = remember(session, effectiveSelectedIds) {
        session.scene.structuralRevision
            .map { effectiveSelectedIds to PrimAlignSolver.promoteLinksetRoots(session.scene, effectiveSelectedIds) }
            .distinctUntilChanged()
    }
    val collectedPromotedRoots = promotedAlignRootsFlow
        .collectAsStateWithLifecycle(initialValue = effectiveSelectedIds to initialPromotedRoots)
        .value
    val promotedAlignRoots = if (collectedPromotedRoots.first == effectiveSelectedIds) {
        collectedPromotedRoots.second
    } else {
        initialPromotedRoots
    }
    val alignAnchorRootId = resolveAlignAnchorRootId(promotedAlignRoots, rootLocalId)
    BuildStudioAlignTab(
        promotedRoots = promotedAlignRoots,
        anchorRootId = alignAnchorRootId,
        isConnected = isConnected,
        onExecuteAlign = onExecuteAlign,
    )
}

@Composable
internal fun BuildStudioGroupDeedDialogsHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    showGroupPickerState: MutableState<Boolean>,
    showDeedConfirmState: MutableState<Boolean>,
    onStatus: (String, Boolean) -> Unit,
) {
    val groups by session.groups.collectAsStateWithLifecycle()
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    BuildStudioGroupDeedDialogs(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        groups = groups,
        knownNames = knownNames,
        showGroupPickerState = showGroupPickerState,
        showDeedConfirmState = showDeedConfirmState,
        onStatus = onStatus,
    )
}

@Composable
internal fun BuildStudioAddItemDialogHost(
    host: ViewerHost,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    canMutateContents: Boolean,
    canModifyObject: Boolean,
    readOnlyObjectMsg: String,
    onDismiss: () -> Unit,
    onRequestNoCopyMove: (InventoryItem) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val inventoryState by host.session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by host.session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    BuildStudioAddItemDialog(
        host = host,
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        inventoryState = inventoryState,
        isCrawling = crawlProgress.isCrawling,
        canMutateContents = canMutateContents,
        canModifyObject = canModifyObject,
        readOnlyObjectMsg = readOnlyObjectMsg,
        onDismiss = onDismiss,
        onRequestNoCopyMove = onRequestNoCopyMove,
        onStatus = onStatus,
    )
}

@Composable
internal fun BuildStudioScopedBulkContentPermissionsHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    liveSelectedObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
    canMutate: Boolean,
    readOnlyMessage: String,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val propsMap by session.objectProperties.collectAsStateWithLifecycle()
    val linksetMembers = rememberScopedLinksetMembers(session, liveSelectedObject ?: selectedObject)
    BuildStudioBulkContentPermissionsHost(
        backend = backend,
        selectedObject = selectedObject,
        linksetMembers = linksetMembers,
        inspectInfo = inspectInfo,
        propsMap = propsMap,
        canMutate = canMutate,
        readOnlyMessage = readOnlyMessage,
        onDismiss = onDismiss,
        onStatus = onStatus,
    )
}

internal data class BuildHistoryUiState(
    val canUndo: Boolean,
    val canRedo: Boolean,
    val nextUndoKind: BuildEditKind?,
    val nextRedoKind: BuildEditKind?,
)

internal fun resolveBuildHistoryUiState(
    activeHistory: EditHistoryStack<BuildObjectSnapshot>?,
): BuildHistoryUiState {
    val canUndo = activeHistory?.canUndo == true
    val canRedo = activeHistory?.canRedo == true
    return BuildHistoryUiState(
        canUndo = canUndo,
        canRedo = canRedo,
        nextUndoKind = if (canUndo) activeHistory.current?.kind else null,
        nextRedoKind = activeHistory?.nextRedo?.kind,
    )
}

internal fun createBuildStudioTransformFields(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
    initialEuler: Vec3,
    posSizeDecimals: Int = BuildGridSettings.DEFAULT_DECIMAL_PRECISION,
    rotDecimals: Int = 1,
): BuildStudioTransformFields = BuildStudioTransformFields(
    initialPosition = restoredSnapshot?.position ?: baselineObject?.position ?: Vec3.ZERO,
    initialScale = restoredSnapshot?.scale ?: baselineObject?.scale ?: Vec3(0.5f, 0.5f, 0.5f),
    initialRotation = restoredSnapshot?.rotationEulerDeg ?: initialEuler,
    posSizeDecimals = posSizeDecimals,
    rotDecimals = rotDecimals,
)

internal fun initialBuildStudioShapeParams(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
): PrimParams = restoredSnapshot?.params ?: baselineObject?.params ?: PrimParams()

internal fun initialBuildStudioSculpt(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
): SculptInfo? = if (restoredSnapshot != null) restoredSnapshot.sculpt else baselineObject?.sculpt

internal fun createBuildStudioExtendedFields(
    restoredSnapshot: BuildObjectSnapshot?,
    baselineObject: SimObject?,
    inspectInfo: ObjectInspectInfo?,
): BuildStudioExtendedFields {
    val initialFlags =
        restoredSnapshot?.flags ?: BuildObjectFlagsSnapshot.fromUpdateFlags(baselineObject?.updateFlags ?: 0L)
    val initialSaleType = inspectInfo?.saleType ?: restoredSnapshot?.sale?.saleType ?: 0
    val initialSalePrice = inspectInfo?.salePrice ?: restoredSnapshot?.sale?.salePrice ?: 0
    val initialTexture = restoredSnapshot?.texture ?: BuildTextureSnapshot.from(baselineObject?.textures)
    val initialFeatures =
        restoredSnapshot?.features
            ?: baselineObject?.let { BuildFeaturesSnapshot.from(it) }
            ?: BuildFeaturesSnapshot(null, null, null, ObjectPhysicsData())
    val initialSnapshot =
        restoredSnapshot ?: baselineObject?.let { obj ->
            BuildObjectSnapshot(
                position = obj.position,
                rotationEulerDeg = obj.rotation.toEulerDegrees(),
                scale = obj.scale,
                params = obj.params,
                texture = initialTexture,
                features = initialFeatures,
                flags = initialFlags,
                sale = BuildSaleSnapshot(
                    saleType = initialSaleType,
                    salePrice = initialSalePrice,
                ),
                kind = BuildEditKind.TRANSFORM,
                sculpt = obj.sculpt,
            )
        }
    val initialLegacyMaterial = restoredSnapshot?.legacyMaterial ?: BuildLegacyMaterialSnapshot()
    val initialPbrMaterial = restoredSnapshot?.pbrMaterial ?: BuildPbrMaterialSnapshot.from(baselineObject)
    return BuildStudioExtendedFields(
        initialFlags = initialFlags,
        initialSaleType = initialSaleType,
        initialSalePrice = initialSalePrice,
        initialTexture = initialTexture,
        initialFeatures = initialFeatures,
        initialSnapshot = initialSnapshot,
        initialLegacyMaterial = initialLegacyMaterial,
        initialPbrMaterial = initialPbrMaterial,
    )
}

internal fun syncBuildTransformFieldsFromSimObject(
    transformFields: BuildStudioTransformFields,
    obj: SimObject,
) {
    val latestEuler = obj.rotation.toEulerDegrees()
    transformFields.px = LocaleFormatters.formatDecimal(obj.position.x, decimals = 3)
    transformFields.py = LocaleFormatters.formatDecimal(obj.position.y, decimals = 3)
    transformFields.pz = LocaleFormatters.formatDecimal(obj.position.z, decimals = 3)
    transformFields.sx = LocaleFormatters.formatDecimal(obj.scale.x, decimals = 3)
    transformFields.sy = LocaleFormatters.formatDecimal(obj.scale.y, decimals = 3)
    transformFields.sz = LocaleFormatters.formatDecimal(obj.scale.z, decimals = 3)
    transformFields.rx = LocaleFormatters.formatDecimal(latestEuler.x, decimals = 1)
    transformFields.ry = LocaleFormatters.formatDecimal(latestEuler.y, decimals = 1)
    transformFields.rz = LocaleFormatters.formatDecimal(latestEuler.z, decimals = 1)
}

@Composable
internal fun SyncExternalBuildTransformEffect(
    selectedObjectId: Long?,
    externalTransformSyncRevision: Int,
    resolveObject: (Long) -> SimObject?,
    transformFields: BuildStudioTransformFields,
    batchPositionHistory: BuildBatchPositionHistory,
    onSynced: (Boolean) -> Unit,
) {
    LaunchedEffect(selectedObjectId, externalTransformSyncRevision) {
        if (externalTransformSyncRevision > 0) {
            selectedObjectId?.let(resolveObject)?.let { syncBuildTransformFieldsFromSimObject(transformFields, it) }
            onSynced(batchPositionHistory.canUndo)
        }
    }
}
