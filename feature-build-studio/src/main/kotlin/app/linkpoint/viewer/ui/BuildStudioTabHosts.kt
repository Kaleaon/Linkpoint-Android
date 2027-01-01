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
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

data class BuildStudioRecompositionObserver(
    val onRootComposition: () -> Unit = {},
    val onActiveTabComposition: (BuildStudioTab) -> Unit = {},
)

val LocalBuildStudioRecompositionObserver = staticCompositionLocalOf<BuildStudioRecompositionObserver?> { null }

val LocalBuildStudioAssetDisplayNameBuilder =
    staticCompositionLocalOf<suspend (InventoryState) -> Map<UUID, String>> {
        { state ->
            BuildStudioTextureLogic.buildAssetDisplayNameMapOffMainThread(
                state = state,
                dispatcher = Dispatchers.Default,
            )
        }
    }

fun BuildStudioTab.needsAssetDisplayNames(): Boolean = this == BuildStudioTab.SHAPE || this == BuildStudioTab.TEXTURE || this == BuildStudioTab.FEATURES

class BuildStudioAssetDisplayNameCache(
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
fun BuildStudioAssetDisplayNameEffect(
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
fun BuildStudioEditLinkedBarHost(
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
                        onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_delink_requested), false)
                    }
                },
                onRequestVisiblePartProperties = requestPartProperties,
                host = host,
            )
        }
    }
}

@Composable
fun BuildStudioCreateTabHost(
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
    onOpenFloorplanEditor: () -> Unit = {},
    gridSettings: BuildGridSettings,
    onUpdateGridSettings: ((BuildGridSettings) -> BuildGridSettings) -> Unit,
    defaultCreationPermissions: app.linkpoint.core.model.DefaultCreationPermissions,
    onUpdateDefaultCreationPermissions: ((app.linkpoint.core.model.DefaultCreationPermissions) -> app.linkpoint.core.model.DefaultCreationPermissions) -> Unit,
    foliageSelection: FoliageRezzerSelectionState,
    selectionModes: BuildStudioSelectionModes,
    rezPlatformSizeMeters: Float = 5f,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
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
        onOpenFloorplanEditor = onOpenFloorplanEditor,
        gridSettings = gridSettings,
        onUpdateGridSettings = onUpdateGridSettings,
        defaultCreationPermissions = defaultCreationPermissions,
        onUpdateDefaultCreationPermissions = onUpdateDefaultCreationPermissions,
        foliageSelection = foliageSelection,
        selectionModes = selectionModes,
        rezPlatformSizeMeters = rezPlatformSizeMeters,
        sectionState = sectionState,
        onStatus = onStatus,
    )
}

@Composable
fun BuildStudioObjectTabHost(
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
    selectedReferenceLocalId: Long? = null,
    onSelectReferenceLocalId: ((Long) -> Unit)? = null,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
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
        selectedReferenceLocalId = selectedReferenceLocalId,
        onSelectReferenceLocalId = onSelectReferenceLocalId,
        sectionState = sectionState,
    )
}

@Composable
fun BuildStudioPermissionsTabHost(
    session: ViewerSession,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    isConnected: Boolean,
    onOpenGroupPicker: () -> Unit,
    onOpenDeedConfirm: () -> Unit,
    onOpenBulkContentPermissions: () -> Unit,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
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
        sectionState = sectionState,
        onStatus = onStatus,
    )
}

@Composable
fun BuildStudioShapeTabHost(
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
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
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
        sectionState = sectionState,
        onStatus = onStatus,
        host = host,
    )
}

@Composable
fun BuildStudioTextureTabHost(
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
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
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
        sectionState = sectionState,
    )
}

@Composable
fun BuildStudioFeaturesTabHost(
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
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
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
        sectionState = sectionState,
    )
}

internal fun shouldAutoRequestTaskInventory(
    isConnected: Boolean,
    isLiveSession: Boolean,
    selectedTaskInventoryMissing: Boolean,
    alreadyLoading: Boolean,
    hasRequestedForSelection: Boolean,
): Boolean {
    if (!isConnected || !isLiveSession || alreadyLoading) {
        return false
    }
    return selectedTaskInventoryMissing || !hasRequestedForSelection
}

@Composable
fun BuildStudioContentsTabHost(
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
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
    onStatus: (String, Boolean) -> Unit,
) {
    LocalBuildStudioRecompositionObserver.current?.onActiveTabComposition?.invoke(BuildStudioTab.CONTENTS)
    val session = host.session
    val objId = selectedObject.fullId
    val taskInventories by session.taskInventories.collectAsStateWithLifecycle()
    val taskInventoryStates by session.taskInventoryStates.collectAsStateWithLifecycle()
    val scriptStatusMap by session.scriptRunningStates.collectAsStateWithLifecycle()

    val selectedTaskInventoryMissing = objId != null && taskInventories[objId] == null && taskInventoryStates[objId] == null
    var hasRequestedForSelection by remember(selectedObject.localId, isConnected, backend.isLiveSession) {
        mutableStateOf(false)
    }
    LaunchedEffect(
        selectedObject.localId,
        isConnected,
        backend.isLiveSession,
        selectedTaskInventoryMissing,
    ) {
        val alreadyLoading = objId != null && taskInventoryStates[objId] is TaskInventoryLoadState.Loading
        if (
            shouldAutoRequestTaskInventory(
                isConnected = isConnected,
                isLiveSession = backend.isLiveSession,
                selectedTaskInventoryMissing = selectedTaskInventoryMissing,
                alreadyLoading = alreadyLoading,
                hasRequestedForSelection = hasRequestedForSelection,
            )
        ) {
            hasRequestedForSelection = true
            val _ = backend.requestTaskInventory(selectedObject.localId)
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
        sectionState = sectionState,
        onStatus = onStatus,
    )
}

@Composable
fun BuildStudioAlignTabHost(
    session: ViewerSession,
    effectiveSelectedIds: List<Long>,
    rootLocalId: Long?,
    isConnected: Boolean,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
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
        sectionState = sectionState,
        onExecuteAlign = onExecuteAlign,
    )
}

@Composable
fun BuildStudioGroupDeedDialogsHost(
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
fun BuildStudioAddItemDialogHost(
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
fun BuildStudioScopedBulkContentPermissionsHost(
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
    LaunchedEffect(selectedObject.localId, linksetMembers) {
        val effectiveMembers = linksetMembers.ifEmpty { listOf(selectedObject) }
        for (prim in effectiveMembers) {
            val fullId = prim.fullId ?: continue
            val cached = session.objectProperties.value[fullId]
            val hasVerified = cached != null &&
                cached.ownerMask != 0L &&
                (
                    cached.ownerId?.let { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L } == true ||
                        cached.groupId?.let { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L } == true
                    )
            if (!hasVerified) {
                session.requestObjectProperties(localId = prim.localId, fullId = fullId)
            }
        }
    }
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
