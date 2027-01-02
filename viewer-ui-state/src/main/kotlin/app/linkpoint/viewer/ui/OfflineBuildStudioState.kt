package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AdvisoryLandImpactEstimate
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.OfflineLandImpactEstimator
import app.linkpoint.core.scene.ParcelBudgetEvaluation
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsWorkspaceSettings
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Standalone, in-memory state holder for [OfflineBuildStudioScreen].
 *
 * Owns a local [SceneStore], [BuildGridSettings], selection order, face index, and
 * unified [OfflineSceneHistory]. Never touches any network session or remote simulator.
 */
class OfflineBuildStudioState(
    val scene: SceneStore = SceneStore(),
    val sceneHistory: OfflineSceneHistory = OfflineSceneHistory(),
) {
    enum class SceneChangeKind {
        GEOMETRY,
        TRANSFORM,
        NONE,
    }

    private var nextLocalId: Long = FIRST_LOCAL_ID
    private var nextHistoryEntryId: Long = 1L
    private var onSceneMutatedListener: (() -> Unit)? = null
    private var onSceneReplacedListener: (() -> Unit)? = null
    internal val committedSnapshots = LinkedHashMap<Long, SimObject>()

    fun setOnSceneMutatedListener(listener: (() -> Unit)?) {
        onSceneMutatedListener = listener
    }

    fun setOnSceneReplacedListener(listener: (() -> Unit)?) {
        onSceneReplacedListener = listener
    }

    internal fun markSceneMutated() {
        revision++
        onSceneMutatedListener?.invoke()
    }

    /**
     * Replaces all scene objects with [prims] (for example when restoring an autosaved or imported
     * `.pfs` project), clearing stale metadata/inventory/overrides/legacy materials, restoring
     * optional metadata, per-face PBR overrides, and per-face legacy materials, advancing
     * [nextLocalId] past any restored IDs, and resetting selection.
     */
    fun replaceSceneObjects(
        prims: List<SimObject>,
        clearHistory: Boolean = true,
        notifyMutation: Boolean = false,
        inspectInfoByLocalId: Map<Long, ObjectInspectInfo> = emptyMap(),
        taskInventoryByLocalId: Map<Long, List<TaskInventoryItem>> = emptyMap(),
        faceMaterialOverridesByLocalId: Map<Long, Map<Int, MaterialOverride>> = emptyMap(),
        faceLegacyMaterialsByLocalId: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
        linkOrderByLocalId: Map<Long, Int> = emptyMap(),
        primNameByLocalId: Map<Long, String> = emptyMap(),
        taskAssetTextByAssetId: Map<UUID, String> = emptyMap(),
    ) {
        scene.clear()
        committedSnapshots.clear()
        inspectInfoMap.clear()
        taskInventoryMap.clear()
        taskAssetTextMap.clear()
        linkOrderMap.clear()
        primNameMap.clear()
        taskAssetTextMap.putAll(taskAssetTextByAssetId)
        editableMeshMap.clear()
        activeSubObjectDragBaseline = null
        subObjectEditLocalId = null
        selectedSubObjectIds = emptySet()
        lastEditedMeshLocalId = null
        editedMeshRevision++
        for (prim in prims) {
            scene.putObject(prim)
            committedSnapshots[prim.localId] = prim
            inspectInfoByLocalId[prim.localId]?.let { inspectInfoMap[prim.localId] = it }
            taskInventoryByLocalId[prim.localId]?.takeIf { it.isNotEmpty() }?.let {
                taskInventoryMap[prim.localId] = it
            }
            linkOrderByLocalId[prim.localId]?.takeIf { it > 0 }?.let {
                linkOrderMap[prim.localId] = it
            }
            primNameByLocalId[prim.localId]?.takeIf { it.isNotBlank() }?.let {
                primNameMap[prim.localId] = it
            }
            faceMaterialOverridesByLocalId[prim.localId]?.forEach { (faceIndex, override) ->
                scene.setLocalFaceOverride(prim.localId, faceIndex, override)
            }
            faceLegacyMaterialsByLocalId[prim.localId]?.forEach { (faceIndex, material) ->
                scene.setLocalLegacyMaterial(prim.localId, faceIndex, material)
            }
        }
        val maxId = prims.maxOfOrNull { it.localId } ?: (FIRST_LOCAL_ID - 1L)
        nextLocalId = (maxId + 1L).coerceAtLeast(FIRST_LOCAL_ID)
        val sorted = scene.snapshot().sortedBy { it.localId }
        updateSelectionInternal(
            nextSelectedLocalIds = sorted.firstOrNull()?.let { listOf(it.localId) } ?: emptyList(),
            nextReferenceLocalId = sorted.firstOrNull()?.localId,
            nextSelectedFaceIndex = ALL_FACES_INDEX,
        )
        if (clearHistory) {
            sceneHistory.clear()
            historyRevision++
            editLinkedEnabled = false
            multiSelectEnabled = false
            boxSelectEnabled = false
            copySelectionEnabled = false
        }
        sceneGeometryVersion++
        if (notifyMutation) {
            markSceneMutated()
        } else {
            revision++
        }
        onSceneReplacedListener?.invoke()
    }

    /**
     * Captures the current offline scene as sorted [LocalScenePrim] records including live
     * inspect metadata, staged task inventory, media entries, per-face PBR overrides, and
     * per-face legacy Blinn-Phong materials.
     */
    fun buildLocalScenePrims(): List<LocalScenePrim> = scene.snapshot()
        .sortedBy { it.localId }
        .map { obj ->
            val inspectInfo = inspectInfoMap[obj.localId]
            val resolvedName = inspectInfo?.name?.takeIf { it.isNotBlank() }
                ?: primNameMap[obj.localId]?.takeIf { it.isNotBlank() }
            LocalScenePrimMapper.toLocalScenePrim(
                obj = obj,
                name = resolvedName,
                linkOrder = linkOrderMap[obj.localId] ?: 0,
                inspectInfo = inspectInfo,
                taskInventory = taskInventoryMap[obj.localId].orEmpty(),
                faceMaterialOverrides = scene.overridesFor(obj.localId)?.toMap().orEmpty(),
                faceLegacyMaterials = scene.localLegacyMaterialsFor(obj.localId)?.toMap().orEmpty(),
            )
        }

    /** Captures persisted Build Studio workspace settings for schema v4 `.pfs` export/autosave. */
    fun snapshotWorkspaceSettings(): PfsWorkspaceSettings = PfsWorkspaceSettings(
        gridSettings = gridSettings.sanitized(),
        targetParcelBudget = targetParcelBudget?.takeIf { it > 0 },
        copySelectionKeepTool = copySelectionKeepTool,
        copySelectionCenterCopy = copySelectionCenterCopy,
        copySelectionRotateCopy = copySelectionRotateCopy,
    )

    /**
     * Restores persisted workspace settings (or studio defaults when [settings] is `null`) without
     * firing the scene mutation / autosave listener.
     */
    fun restoreWorkspaceSettings(settings: PfsWorkspaceSettings?) {
        val resolved = (settings ?: PfsWorkspaceSettings()).sanitized()
        gridSettings = resolved.gridSettings
        targetParcelBudget = resolved.targetParcelBudget
        copySelectionKeepTool = resolved.copySelectionKeepTool
        copySelectionCenterCopy = resolved.copySelectionCenterCopy
        copySelectionRotateCopy = resolved.copySelectionRotateCopy
    }

    var revision: Long by mutableLongStateOf(0L)
        internal set

    var sceneGeometryVersion: Int by mutableIntStateOf(0)
        internal set

    var sceneTransformVersion: Int by mutableIntStateOf(0)
        internal set

    var liveTransformVersion: Long by mutableLongStateOf(0L)
        internal set

    var selectedLocalIds: List<Long> by mutableStateOf(emptyList())
        private set

    var editLinkedEnabled: Boolean by mutableStateOf(false)
        private set

    var multiSelectEnabled: Boolean by mutableStateOf(false)
        private set

    var boxSelectEnabled: Boolean by mutableStateOf(false)
        private set

    var copySelectionEnabled: Boolean by mutableStateOf(false)
        private set

    var copySelectionKeepTool: Boolean by mutableStateOf(false)
        private set

    var copySelectionCenterCopy: Boolean by mutableStateOf(true)
        private set

    var copySelectionRotateCopy: Boolean by mutableStateOf(true)
        private set

    var gridSettings: BuildGridSettings by mutableStateOf(BuildGridSettings())
        private set

    var defaultCreationPermissions: DefaultCreationPermissions by mutableStateOf(DefaultCreationPermissions.DEFAULT)
        private set

    fun updateDefaultCreationPermissions(permissions: DefaultCreationPermissions) {
        val sanitized = permissions.sanitized()
        if (defaultCreationPermissions != sanitized) {
            defaultCreationPermissions = sanitized
        }
    }

    var referenceLocalId: Long? by mutableStateOf(null)
        internal set

    var selectedFaceIndex: Int by mutableIntStateOf(ALL_FACES_INDEX)
        internal set

    var historyRevision: Long by mutableLongStateOf(0L)
        internal set

    var targetParcelBudget: Int? by mutableStateOf(null)
        private set

    internal val inspectInfoMap = ConcurrentHashMap<Long, ObjectInspectInfo>()
    internal val taskInventoryMap = ConcurrentHashMap<Long, List<TaskInventoryItem>>()
    internal val taskAssetTextMap = ConcurrentHashMap<UUID, String>()
    internal val linkOrderMap = ConcurrentHashMap<Long, Int>()
    internal val primNameMap = ConcurrentHashMap<Long, String>()
    internal val editableMeshMap = ConcurrentHashMap<Long, EditableStudioMesh>()
    internal var activeSubObjectDragBaseline: Pair<Long, EditableStudioMesh>? = null

    var subObjectEditLocalId: Long? by mutableStateOf(null)
        internal set

    internal var _subObjectEditMode by mutableStateOf(SubObjectEditMode.VERTEX)

    val subObjectEditMode: SubObjectEditMode
        get() = _subObjectEditMode

    var selectedSubObjectIds: Set<Int> by mutableStateOf(emptySet())
        internal set

    var editedMeshRevision: Long by mutableLongStateOf(0L)
        internal set

    var lastEditedMeshLocalId: Long? by mutableStateOf(null)
        internal set

    val isSubObjectEditActive: Boolean
        get() {
            val _ = editedMeshRevision
            val activeId = subObjectEditLocalId ?: return false
            return activeId in selectedLocalIds && editableMeshMap.containsKey(activeId) && scene.get(activeId) != null
        }

    fun editableMeshFor(localId: Long): EditableStudioMesh? {
        val _ = editedMeshRevision
        return editableMeshMap[localId]
    }

    /** Thread-safe non-Compose lookup for background render/export threads. */
    fun peekEditableMesh(localId: Long): EditableStudioMesh? = editableMeshMap[localId]

    fun hasEditableMesh(localId: Long): Boolean {
        val _ = editedMeshRevision
        return editableMeshMap.containsKey(localId)
    }

    fun editableMeshSnapshot(): Map<Long, EditableStudioMesh> = LinkedHashMap(editableMeshMap)

    fun activeEditableMesh(): EditableStudioMesh? {
        val id = subObjectEditLocalId ?: return null
        return editableMeshFor(id)
    }

    fun activeSubObjectCentroidLocal(): Vec3? {
        val mesh = activeEditableMesh() ?: return null
        return mesh.selectionCentroid(subObjectEditMode, selectedSubObjectIds)
    }

    fun activeSubObjectCentroidWorld(): Vec3? = computeActiveSubObjectCentroidWorld()

    /**
     * Converts an unrigged prim or mesh into an [EditableStudioMesh], recording a reversible
     * [OfflineSceneEditKind.SUB_OBJECT_MESH] history entry. Rejects locked prims, rigged meshes,
     * and foliage.
     */
    fun convertToEditableMesh(
        localId: Long,
        resolvedMesh: PrimMesh? = null,
        isRiggedMesh: Boolean = false,
        detail: Int = 24,
        enterEditMode: Boolean = true,
    ): ConvertEditableMeshResult = convertToEditableMeshImpl(
        localId = localId,
        resolvedMesh = resolvedMesh,
        isRiggedMesh = isRiggedMesh,
        detail = detail,
        enterEditMode = enterEditMode,
    )

    fun enterSubObjectEditMode(localId: Long): Boolean = enterSubObjectEditModeImpl(localId)

    fun exitSubObjectEditMode() {
        exitSubObjectEditModeImpl()
    }

    fun setSubObjectEditMode(mode: SubObjectEditMode) {
        setSubObjectEditModeImpl(mode)
    }

    fun selectSubObjectElement(
        elementId: Int?,
        additive: Boolean = false,
    ) {
        selectSubObjectElementImpl(elementId = elementId, additive = additive)
    }

    fun clearSubObjectSelection() {
        selectedSubObjectIds = emptySet()
    }

    /**
     * Applies an object-local cumulative translation [localDelta] (relative to the start of the
     * current drag) to [selectedSubObjectIds] in [subObjectEditMode]. During live drags
     * (`isFinal == false`), only [editedMeshRevision] and [lastEditedMeshLocalId] update so the
     * renderer rebuilds only the edited prim; when `isFinal == true`, a single reversible
     * [OfflineSceneEditKind.SUB_OBJECT_MESH] history entry is recorded.
     */
    fun applySubObjectTranslation(
        localDelta: Vec3,
        isFinal: Boolean,
    ): Boolean = applySubObjectTranslationImpl(localDelta = localDelta, isFinal = isFinal)

    /** Restores the pre-drag [EditableStudioMesh] snapshot if a sub-object gizmo drag is cancelled. */
    fun cancelSubObjectTranslation() {
        cancelSubObjectTranslationImpl()
    }

    fun inspectInfoFor(localId: Long): ObjectInspectInfo? {
        val _ = revision
        val prim = scene.get(localId) ?: return null
        return inspectInfoMap[localId] ?: defaultInspectInfo(prim)
    }

    fun taskInventoryFor(localId: Long): List<TaskInventoryItem> {
        val _ = revision
        return taskInventoryMap[localId].orEmpty()
    }

    fun taskAssetTextFor(assetId: UUID?): String? {
        val _ = revision
        return assetId?.let { taskAssetTextMap[it] }
    }

    fun taskAssetTextsSnapshot(): Map<UUID, String> {
        val _ = revision
        return taskAssetTextMap.toMap()
    }

    /**
     * Returns `true` if any [TaskInventoryItem] in [taskInventoryMap] other than the item
     * identified by ([excludingLocalId], [excludingItemId]) references [assetId].
     */
    internal fun isTaskAssetShared(
        assetId: UUID,
        excludingLocalId: Long,
        excludingItemId: UUID,
    ): Boolean {
        for ((localId, items) in taskInventoryMap) {
            for (item in items) {
                if (item.assetId == assetId && (localId != excludingLocalId || item.itemId != excludingItemId)) {
                    return true
                }
            }
        }
        return false
    }

    fun linkOrderFor(localId: Long): Int {
        val _ = revision
        return linkOrderMap[localId] ?: 0
    }

    fun primNameFor(localId: Long): String? {
        val _ = revision
        return primNameMap[localId]
    }

    fun allocateLocalId(): Long = nextLocalId++

    fun snapshotOverrides(localIds: Collection<Long>): Map<Long, Map<Int, MaterialOverride>> {
        val out = LinkedHashMap<Long, Map<Int, MaterialOverride>>(localIds.size)
        for (id in localIds) {
            out[id] = scene.overridesFor(id)?.toMap().orEmpty()
        }
        return out
    }

    fun snapshotLegacyMaterials(localIds: Collection<Long>): Map<Long, Map<Int, LegacyMaterial>> {
        val out = LinkedHashMap<Long, Map<Int, LegacyMaterial>>(localIds.size)
        for (id in localIds) {
            out[id] = scene.localLegacyMaterialsFor(id)?.toMap().orEmpty()
        }
        return out
    }

    fun commitMutation(
        kind: OfflineSceneEditKind,
        affectedLocalIds: Collection<Long>,
        label: String? = null,
        beforeObjectsOverride: Map<Long, SimObject>? = null,
        beforeOverridesOverride: Map<Long, Map<Int, MaterialOverride>>? = null,
        beforeLegacyMaterialsOverride: Map<Long, Map<Int, LegacyMaterial>>? = null,
        mutate: () -> Unit,
    ): Boolean = commitMutationImpl(
        kind = kind,
        affectedLocalIds = affectedLocalIds,
        label = label,
        beforeObjectsOverride = beforeObjectsOverride,
        beforeOverridesOverride = beforeOverridesOverride,
        beforeLegacyMaterialsOverride = beforeLegacyMaterialsOverride,
        mutate = mutate,
    )

    /**
     * Triggers an explicit Compose and 3D viewport geometry/material refresh for edits that
     * mutate scene overrides or textures outside direct state setters.
     */
    fun notifySceneVersionChanged() {
        sceneGeometryVersion++
        markSceneMutated()
    }

    fun setInspectInfoInternal(localId: Long, info: ObjectInspectInfo) {
        inspectInfoMap[localId] = info
    }

    fun setTaskInventoryInternal(localId: Long, items: List<TaskInventoryItem>) {
        taskInventoryMap[localId] = items
    }

    fun setTaskAssetTextInternal(assetId: UUID, text: String?) {
        if (text == null) {
            val _ = taskAssetTextMap.remove(assetId)
        } else {
            taskAssetTextMap[assetId] = text
        }
    }

    fun setLinkOrderInternal(localId: Long, linkOrder: Int) {
        if (linkOrder > 0) {
            linkOrderMap[localId] = linkOrder
        } else {
            val _ = linkOrderMap.remove(localId)
        }
    }

    fun setPrimNameInternal(localId: Long, name: String?) {
        val cleaned = name?.takeIf { it.isNotBlank() }
        if (cleaned != null) {
            primNameMap[localId] = cleaned
        } else {
            val _ = primNameMap.remove(localId)
        }
    }

    internal fun setEditableMeshInternal(localId: Long, mesh: EditableStudioMesh?) {
        if (mesh != null) {
            editableMeshMap[localId] = mesh
        } else {
            val _ = editableMeshMap.remove(localId)
        }
    }

    fun updateSelectionInternal(
        nextSelectedLocalIds: List<Long>,
        nextReferenceLocalId: Long? = referenceLocalId,
        nextSelectedFaceIndex: Int = selectedFaceIndex,
    ) {
        selectedLocalIds = nextSelectedLocalIds
        referenceLocalId = nextReferenceLocalId
        selectedFaceIndex = nextSelectedFaceIndex
        val activeEditId = subObjectEditLocalId
        if (activeEditId != null && (activeEditId !in nextSelectedLocalIds || !editableMeshMap.containsKey(activeEditId))) {
            exitSubObjectEditMode()
        }
    }

    fun createPrimFromPreset(
        preset: PrimPreset,
        position: Vec3? = null,
        scale: Vec3 = DEFAULT_PRIM_SCALE,
    ): SimObject = createPrimFromPresetImpl(preset = preset, position = position, scale = scale)

    fun createFoliage(
        pcode: Int,
        speciesId: Int,
        position: Vec3? = null,
        scale: Vec3? = null,
    ): SimObject = createFoliageImpl(
        pcode = pcode,
        speciesId = speciesId,
        position = position,
        scale = scale,
    )

    val primarySelectedId: Long?
        get() = selectedLocalIds.lastOrNull()

    val canUndo: Boolean
        get() {
            // Read historyRevision so Compose observes undo/redo availability changes.
            val _ = historyRevision
            return sceneHistory.canUndo
        }

    val canRedo: Boolean
        get() {
            val _ = historyRevision
            return sceneHistory.canRedo
        }

    val nextUndoEntry: OfflineSceneHistoryEntry?
        get() {
            val _ = historyRevision
            return sceneHistory.current
        }

    val nextRedoEntry: OfflineSceneHistoryEntry?
        get() {
            val _ = historyRevision
            return sceneHistory.nextRedo
        }

    fun primsSnapshot(): List<SimObject> {
        val _ = revision
        return scene.snapshot().sortedBy { it.localId }
    }

    fun primarySelectedPrim(): SimObject? {
        val _ = revision
        val id = primarySelectedId ?: return null
        return scene.get(id)
    }

    fun promotedSelectedRoots(): List<SimObject> {
        val _ = revision
        return PrimAlignSolver.promoteLinksetRoots(scene, selectedLocalIds)
    }

    fun referenceCandidates(): List<BuildReferenceCandidate> {
        val _ = revision
        return primsSnapshot().map { prim ->
            BuildReferenceCandidate(
                localId = prim.localId,
                label = "#${prim.localId}",
            )
        }
    }

    fun advisoryLandImpactEstimate(): AdvisoryLandImpactEstimate {
        val _ = revision
        val objects = scene.snapshot()
        val scriptCountsByLocalId = LinkedHashMap<Long, Int>(objects.size)
        for (prim in objects) {
            val scriptCount = taskInventoryMap[prim.localId].orEmpty().count { it.assetType == SCRIPT_ASSET_TYPE }
            if (scriptCount > 0) {
                scriptCountsByLocalId[prim.localId] = scriptCount
            }
        }
        return OfflineLandImpactEstimator.estimateScene(
            objects = objects,
            scriptCountsByLocalId = scriptCountsByLocalId,
            hasPbrOverride = { prim -> !scene.overridesFor(prim.localId).isNullOrEmpty() },
            hasLegacyMaterialOverride = { prim -> !scene.localLegacyMaterialsFor(prim.localId).isNullOrEmpty() },
        )
    }

    fun parcelBudgetEvaluation(): ParcelBudgetEvaluation? = OfflineLandImpactEstimator.evaluateBudget(
        estimate = advisoryLandImpactEstimate(),
        targetBudget = targetParcelBudget,
    )

    fun updateTargetParcelBudget(budget: Int?) {
        val normalized = budget?.takeIf { it > 0 }
        if (targetParcelBudget != normalized) {
            targetParcelBudget = normalized
            markSceneMutated()
        }
    }

    fun applyParcelBudgetPreset(preset: ParcelBudgetPreset) {
        updateTargetParcelBudget(preset.landImpactAllowance)
    }

    fun clearTargetParcelBudget() {
        updateTargetParcelBudget(null)
    }

    fun createPrim(
        preset: OfflinePrimShapePreset = OfflinePrimShapePreset.BOX,
        position: Vec3? = null,
        scale: Vec3 = DEFAULT_PRIM_SCALE,
    ): SimObject = createPrimImpl(preset = preset, position = position, scale = scale)

    fun selectPrim(localId: Long) {
        if (scene.get(localId) == null) return
        updateSelectionInternal(
            nextSelectedLocalIds = listOf(localId),
            nextSelectedFaceIndex = ALL_FACES_INDEX,
        )
    }

    fun selectFace(faceIndex: Int) {
        val normalized = if (faceIndex < 0) ALL_FACES_INDEX else faceIndex
        if (selectedFaceIndex != normalized) {
            selectedFaceIndex = normalized
        }
    }

    fun toggleSelectPrim(localId: Long) {
        if (scene.get(localId) == null) return
        val nextIds = if (localId in selectedLocalIds) {
            selectedLocalIds.filterNot { it == localId }
        } else {
            selectedLocalIds + localId
        }
        val nextFaceIndex = if (nextIds.size == 1) ALL_FACES_INDEX else selectedFaceIndex
        updateSelectionInternal(
            nextSelectedLocalIds = nextIds,
            nextSelectedFaceIndex = nextFaceIndex,
        )
    }

    fun selectAll() {
        val allIds = primsSnapshot().map { it.localId }
        updateSelectionInternal(nextSelectedLocalIds = allIds)
    }

    fun clearSelection() {
        updateSelectionInternal(nextSelectedLocalIds = emptyList())
    }

    /**
     * Toggles Edit Linked mode. Mutually exclusive with [multiSelectEnabled] because
     * multi-select operates on linkset roots. Disabling Edit Linked promotes any selected
     * child prim back to its linkset root to match live Build Studio.
     */
    fun toggleEditLinked(enabled: Boolean) {
        editLinkedEnabled = enabled
        if (enabled) {
            multiSelectEnabled = false
            boxSelectEnabled = false
            copySelectionEnabled = false
            if (selectedLocalIds.size > 1) {
                primarySelectedId?.let { primaryId ->
                    updateSelectionInternal(
                        nextSelectedLocalIds = listOf(primaryId),
                        nextSelectedFaceIndex = ALL_FACES_INDEX,
                    )
                }
            }
        } else {
            promoteSelectedChildrenToRoots()
        }
    }

    /**
     * Toggles Multi-Select mode. Mutually exclusive with [editLinkedEnabled]. Enabling
     * Multi-Select promotes any selected child prims to their linkset roots.
     */
    fun toggleMultiSelect(enabled: Boolean) {
        multiSelectEnabled = enabled
        if (enabled) {
            editLinkedEnabled = false
            promoteSelectedChildrenToRoots()
        }
    }

    /**
     * Toggles Box Select marquee mode. Mutually exclusive with [editLinkedEnabled] and
     * [copySelectionEnabled]. Enabling Box Select promotes any selected child prims to roots.
     */
    fun toggleBoxSelect(enabled: Boolean) {
        boxSelectEnabled = enabled
        if (enabled) {
            editLinkedEnabled = false
            copySelectionEnabled = false
            promoteSelectedChildrenToRoots()
        }
    }

    /**
     * Toggles tap-to-rez Copy Selection mode. Mutually exclusive with [editLinkedEnabled] and
     * [boxSelectEnabled]. Enabling Copy Selection promotes any selected child prims to roots.
     */
    fun toggleCopySelection(enabled: Boolean) {
        copySelectionEnabled = enabled
        if (enabled) {
            editLinkedEnabled = false
            boxSelectEnabled = false
            promoteSelectedChildrenToRoots()
        }
    }

    fun toggleCopySelectionKeepTool(enabled: Boolean) {
        if (copySelectionKeepTool != enabled) {
            copySelectionKeepTool = enabled
            markSceneMutated()
        }
    }

    fun toggleCopySelectionCenterCopy(enabled: Boolean) {
        if (copySelectionCenterCopy != enabled) {
            copySelectionCenterCopy = enabled
            markSceneMutated()
        }
    }

    fun toggleCopySelectionRotateCopy(enabled: Boolean) {
        if (copySelectionRotateCopy != enabled) {
            copySelectionRotateCopy = enabled
            markSceneMutated()
        }
    }

    /**
     * Applies a marquee drag selection batch of [candidateLocalIds], promoting children to
     * linkset roots, skipping avatars/missing IDs, and capping at 255 objects.
     */
    fun applyMarqueeSelection(candidateLocalIds: List<Long>): List<Long> {
        val resolved = LinkedHashSet<Long>()
        if (multiSelectEnabled) {
            for (existingId in selectedLocalIds) {
                val obj = scene.get(existingId) ?: continue
                if (obj.isAvatar) continue
                val root = scene.linksetRoot(obj) ?: obj
                val _ = resolved.add(root.localId)
                if (resolved.size >= 255) break
            }
        }
        for (rawId in candidateLocalIds) {
            if (resolved.size >= 255) break
            val obj = scene.get(rawId) ?: continue
            if (obj.isAvatar) continue
            val root = scene.linksetRoot(obj) ?: obj
            val _ = resolved.add(root.localId)
        }
        val next = resolved.toList()
        if (next.isNotEmpty()) {
            updateSelectionInternal(
                nextSelectedLocalIds = next,
                nextSelectedFaceIndex = ALL_FACES_INDEX,
            )
        }
        return next
    }

    /**
     * Handles a 3D viewport ray-pick hit according to [editLinkedEnabled] and [multiSelectEnabled]:
     * - When [editLinkedEnabled] is off (or [multiSelectEnabled] is on), child prim picks promote
     *   to their linkset root.
     * - When [multiSelectEnabled] is on, tapping toggles root membership in [selectedLocalIds].
     * - Otherwise tapping replaces [selectedLocalIds] with the resolved target.
     */
    fun handleViewportPick(localId: Long) {
        val picked = scene.get(localId) ?: return
        val target = if (editLinkedEnabled && !multiSelectEnabled) {
            picked
        } else {
            scene.linksetRoot(picked) ?: picked
        }
        if (multiSelectEnabled) {
            toggleSelectPrim(target.localId)
        } else {
            selectPrim(target.localId)
        }
    }

    /**
     * Returns whether [localId] or its linkset root is locked via [ObjectPermissionsLogic.isObjectLocked].
     */
    fun isPrimLocked(localId: Long): Boolean {
        val _ = revision
        val obj = scene.get(localId) ?: return false
        val ownInfo = inspectInfoFor(obj.localId)
        if (ObjectPermissionsLogic.isObjectLocked(ownInfo?.ownerMask ?: 0L)) {
            return true
        }
        if (obj.parentId != 0L) {
            val root = scene.linksetRoot(obj)
            if (root != null && root.localId != obj.localId) {
                val rootInfo = inspectInfoFor(root.localId)
                if (ObjectPermissionsLogic.isObjectLocked(rootInfo?.ownerMask ?: 0L)) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Returns whether [localId] contains an LSL script in its offline task inventory or has the
     * simulator scripted update flag set.
     */
    fun isPrimScripted(localId: Long): Boolean {
        val _ = revision
        val hasInventoryScript = taskInventoryMap[localId].orEmpty().any { it.assetType == SCRIPT_ASSET_TYPE }
        if (hasInventoryScript) return true
        val obj = scene.get(localId) ?: return false
        return (obj.updateFlags and FLAG_SCRIPTED_MASK) != 0L
    }

    /**
     * Resolves the distinct prim IDs targeted by the 3D gizmo for the current selection and modes,
     * mirroring `ViewportGizmoController.resolveBuildTargetObjectsLocked`.
     */
    fun resolveGizmoTargetLocalIds(
        editLinked: Boolean = editLinkedEnabled,
        multiSelect: Boolean = multiSelectEnabled,
    ): List<Long> {
        val _ = revision
        if (selectedLocalIds.isEmpty()) return emptyList()
        val resolved = LinkedHashSet<Long>(selectedLocalIds.size)
        for (id in selectedLocalIds) {
            val obj = scene.get(id) ?: continue
            if (obj.isAvatar) continue
            val target = if (editLinked && !multiSelect) {
                obj
            } else {
                scene.linksetRoot(obj) ?: obj
            }
            val _ = resolved.add(target.localId)
        }
        return resolved.toList()
    }

    /**
     * Returns `true` when any resolved 3D gizmo target (or its linkset root) is locked.
     */
    fun isSelectionLockedForGizmo(
        editLinked: Boolean = editLinkedEnabled,
        multiSelect: Boolean = multiSelectEnabled,
    ): Boolean {
        val _ = revision
        val targetIds = resolveGizmoTargetLocalIds(editLinked = editLinked, multiSelect = multiSelect)
        return targetIds.any { isPrimLocked(it) }
    }

    private fun promoteSelectedChildrenToRoots() {
        if (selectedLocalIds.isEmpty()) return
        val promoted = LinkedHashSet<Long>(selectedLocalIds.size)
        for (id in selectedLocalIds) {
            val obj = scene.get(id) ?: continue
            val root = scene.linksetRoot(obj) ?: obj
            val _ = promoted.add(root.localId)
        }
        val nextIds = promoted.toList()
        if (nextIds != selectedLocalIds) {
            updateSelectionInternal(
                nextSelectedLocalIds = nextIds,
                nextSelectedFaceIndex = ALL_FACES_INDEX,
            )
        }
    }

    fun deleteSelectedPrims(): Int = deleteSelectedPrimsWithResult().deletedCount

    fun deleteSelectedPrimsWithResult(): OfflineDeleteSelectionResult = deleteSelectedPrimsWithResultImpl()

    fun updateGridSettings(next: BuildGridSettings) {
        val sanitized = next.sanitized()
        if (gridSettings != sanitized) {
            gridSettings = sanitized
            markSceneMutated()
        }
    }

    fun selectCoordinateFrame(frame: BuildCoordinateFrame) {
        if (gridSettings.frame != frame) {
            gridSettings = gridSettings.copy(frame = frame)
            markSceneMutated()
        }
    }

    fun toggleSnap(enabled: Boolean) {
        if (gridSettings.snapEnabled != enabled) {
            gridSettings = gridSettings.copy(snapEnabled = enabled)
            markSceneMutated()
        }
    }

    fun selectReferenceLocalId(localId: Long?) {
        val resolved = localId?.takeIf { scene.get(it) != null }
        if (referenceLocalId != resolved) {
            referenceLocalId = resolved
        }
    }

    fun clampPositionForPrim(prim: SimObject, position: Vec3): Vec3 = clampOfflinePositionForPrim(prim = prim, position = position)

    fun updateFaceAppearance(
        localId: Long,
        faceIndex: Int = selectedFaceIndex,
        transform: (FaceAppearance) -> FaceAppearance,
    ): SimObject? = updateFaceAppearanceImpl(
        localId = localId,
        faceIndex = faceIndex,
        transform = transform,
    )

    /**
     * Bridges live and final [app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks.onBuildTransformApply]
     * updates into the local [scene], refreshing numeric inspector fields and 3D transforms live while
     * recording a single reversible [OfflineSceneHistoryEntry] when [isFinal] is true.
     */
    fun applyGizmoTransformUpdates(
        updates: List<GizmoBuildTransformUpdate>,
        isFinal: Boolean,
        beforePositions: Map<Long, Vec3>,
    ) {
        applyGizmoTransformUpdatesImpl(
            updates = updates,
            isFinal = isFinal,
            beforePositions = beforePositions,
        )
    }

    /**
     * Resynchronizes live transform state after a cancelled gizmo gesture, restoring any
     * uncommitted transforms from [committedSnapshots] and bumping [liveTransformVersion] so the
     * Object tab reverts to pre-drag coordinates without triggering a full-screen revision bump.
     */
    fun onGizmoTransformCancelled() {
        onGizmoTransformCancelledImpl()
    }

    /**
     * Computes a camera focus target and bounding radius for the current selection, falling back to
     * all prims in the scene or [DEFAULT_SPAWN_ORIGIN] when the scene is empty.
     */
    fun computeFocusTargetAndRadius(useSelectionOnly: Boolean = true): Pair<Vec3, Float> = computeFocusTargetAndRadiusImpl(useSelectionOnly = useSelectionOnly)

    /**
     * Computes a camera focus target and bounding radius for a single prim [localId] (resolving
     * world transform for child prims), falling back to [computeFocusTargetAndRadius] if missing.
     */
    fun computeFocusTargetAndRadiusFor(localId: Long): Pair<Vec3, Float> = computeFocusTargetAndRadiusForImpl(localId = localId)

    fun undo(): OfflineSceneHistoryEntry? {
        val entry = sceneHistory.undo() ?: return null
        applySceneTransitionImpl(
            targetObjects = entry.beforeObjects,
            previousObjects = entry.afterObjects,
            targetOverrides = entry.beforeOverrides,
            previousOverrides = entry.afterOverrides,
            targetLegacyMaterials = entry.beforeLegacyMaterials,
            previousLegacyMaterials = entry.afterLegacyMaterials,
            targetInspectInfo = entry.beforeInspectInfo,
            targetTaskInventory = entry.beforeTaskInventory,
            targetLinkOrder = entry.beforeLinkOrder,
            targetPrimNames = entry.beforePrimNames,
            targetTaskAssetTexts = entry.beforeTaskAssetTexts,
            targetEditableMeshes = entry.beforeEditableMeshes,
            targetSelectedLocalIds = entry.beforeSelectedLocalIds,
            targetReferenceLocalId = entry.beforeReferenceLocalId,
            targetSelectedFaceIndex = entry.beforeSelectedFaceIndex,
        )
        return entry
    }

    fun redo(): OfflineSceneHistoryEntry? {
        val entry = sceneHistory.redo() ?: return null
        applySceneTransitionImpl(
            targetObjects = entry.afterObjects,
            previousObjects = entry.beforeObjects,
            targetOverrides = entry.afterOverrides,
            previousOverrides = entry.beforeOverrides,
            targetLegacyMaterials = entry.afterLegacyMaterials,
            previousLegacyMaterials = entry.beforeLegacyMaterials,
            targetInspectInfo = entry.afterInspectInfo,
            targetTaskInventory = entry.afterTaskInventory,
            targetLinkOrder = entry.afterLinkOrder,
            targetPrimNames = entry.afterPrimNames,
            targetTaskAssetTexts = entry.afterTaskAssetTexts,
            targetEditableMeshes = entry.afterEditableMeshes,
            targetSelectedLocalIds = entry.afterSelectedLocalIds,
            targetReferenceLocalId = entry.afterReferenceLocalId,
            targetSelectedFaceIndex = entry.afterSelectedFaceIndex,
        )
        return entry
    }

    /**
     * Undoes [entryId] only if it is currently the top undo entry, preventing double-undo or
     * out-of-order restores when a delete snackbar Undo action is tapped after header Undo or
     * subsequent scene edits.
     */
    fun undoIfTopEntry(entryId: Long): OfflineSceneHistoryEntry? {
        if (sceneHistory.current?.id != entryId) return null
        return undo()
    }

    internal fun recordSingleObjectEdit(
        kind: OfflineSceneEditKind,
        before: SimObject,
        after: SimObject,
    ) {
        recordHistoryEntry(
            kind = kind,
            beforeObjects = mapOf(before.localId to before),
            afterObjects = mapOf(after.localId to after),
            beforeSelectedLocalIds = selectedLocalIds,
            afterSelectedLocalIds = selectedLocalIds,
            beforeReferenceLocalId = referenceLocalId,
            afterReferenceLocalId = referenceLocalId,
            beforeSelectedFaceIndex = selectedFaceIndex,
            afterSelectedFaceIndex = selectedFaceIndex,
        )
    }

    internal fun recordHistoryEntry(
        kind: OfflineSceneEditKind,
        beforeObjects: Map<Long, SimObject>,
        afterObjects: Map<Long, SimObject>,
        beforeSelectedLocalIds: List<Long>,
        afterSelectedLocalIds: List<Long>,
        beforeReferenceLocalId: Long?,
        afterReferenceLocalId: Long?,
        beforeSelectedFaceIndex: Int,
        afterSelectedFaceIndex: Int,
        label: String? = null,
        beforeOverrides: Map<Long, Map<Int, MaterialOverride>> = emptyMap(),
        afterOverrides: Map<Long, Map<Int, MaterialOverride>> = emptyMap(),
        beforeLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
        afterLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
        beforeInspectInfo: Map<Long, ObjectInspectInfo?> = emptyMap(),
        afterInspectInfo: Map<Long, ObjectInspectInfo?> = emptyMap(),
        beforeTaskInventory: Map<Long, List<TaskInventoryItem>> = emptyMap(),
        afterTaskInventory: Map<Long, List<TaskInventoryItem>> = emptyMap(),
        beforeLinkOrder: Map<Long, Int> = emptyMap(),
        afterLinkOrder: Map<Long, Int> = emptyMap(),
        beforePrimNames: Map<Long, String?> = emptyMap(),
        afterPrimNames: Map<Long, String?> = emptyMap(),
        beforeTaskAssetTexts: Map<UUID, String?> = emptyMap(),
        afterTaskAssetTexts: Map<UUID, String?> = emptyMap(),
        beforeEditableMeshes: Map<Long, EditableStudioMesh?> = emptyMap(),
        afterEditableMeshes: Map<Long, EditableStudioMesh?> = emptyMap(),
    ) {
        sceneHistory.record(
            OfflineSceneHistoryEntry(
                id = nextHistoryEntryId++,
                kind = kind,
                beforeObjects = beforeObjects,
                afterObjects = afterObjects,
                beforeSelectedLocalIds = beforeSelectedLocalIds,
                afterSelectedLocalIds = afterSelectedLocalIds,
                beforeReferenceLocalId = beforeReferenceLocalId,
                afterReferenceLocalId = afterReferenceLocalId,
                beforeSelectedFaceIndex = beforeSelectedFaceIndex,
                afterSelectedFaceIndex = afterSelectedFaceIndex,
                label = label,
                beforeOverrides = beforeOverrides,
                afterOverrides = afterOverrides,
                beforeLegacyMaterials = beforeLegacyMaterials,
                afterLegacyMaterials = afterLegacyMaterials,
                beforeInspectInfo = beforeInspectInfo,
                afterInspectInfo = afterInspectInfo,
                beforeTaskInventory = beforeTaskInventory,
                afterTaskInventory = afterTaskInventory,
                beforeLinkOrder = beforeLinkOrder,
                afterLinkOrder = afterLinkOrder,
                beforePrimNames = beforePrimNames,
                afterPrimNames = afterPrimNames,
                beforeTaskAssetTexts = beforeTaskAssetTexts,
                afterTaskAssetTexts = afterTaskAssetTexts,
                beforeEditableMeshes = beforeEditableMeshes,
                afterEditableMeshes = afterEditableMeshes,
            ),
        )
        historyRevision++
    }

    internal fun createInitialInspectInfo(
        prim: SimObject,
        permissions: CategoryDefaultPermissions = defaultCreationPermissions.objects,
    ): ObjectInspectInfo {
        val clean = permissions.sanitized()
        return ObjectInspectInfo(
            objectId = prim.fullId ?: UUID(0L, prim.localId),
            baseMask = InventoryPermissions.PERM_ALL,
            ownerMask = InventoryPermissions.PERM_ALL,
            groupMask = clean.groupMask,
            everyoneMask = clean.everyoneMask,
            nextOwnerMask = clean.nextOwnerMask,
            name = primNameMap[prim.localId]?.takeIf { it.isNotBlank() } ?: "Object #${prim.localId}",
            description = "",
        )
    }

    private fun defaultInspectInfo(prim: SimObject): ObjectInspectInfo = ObjectInspectInfo(
        objectId = prim.fullId ?: UUID(0L, prim.localId),
        baseMask = InventoryPermissions.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_ALL,
        nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        name = primNameMap[prim.localId].orEmpty().ifBlank { "Object #${prim.localId}" },
        description = "",
    )

    companion object {
        private const val SCRIPT_ASSET_TYPE: Int = 10
        private const val FLAG_SCRIPTED_MASK: Long = 0x00000004L
        const val FIRST_LOCAL_ID: Long = 1001L
        const val ALL_FACES_INDEX: Int = -1
        const val DEFAULT_ORIGIN_X: Float = 128f
        const val DEFAULT_ORIGIN_Y: Float = 128f
        const val DEFAULT_ORIGIN_Z: Float = 25f
        const val DEFAULT_SPAWN_SPACING: Float = 1.0f
        const val DEFAULT_EMPTY_FOCUS_RADIUS: Float = 1.25f
        const val MIN_PRIM_FOCUS_RADIUS: Float = 0.6f
        val DEFAULT_SPAWN_ORIGIN: Vec3 = Vec3(DEFAULT_ORIGIN_X, DEFAULT_ORIGIN_Y, DEFAULT_ORIGIN_Z)
        val DEFAULT_PRIM_SCALE: Vec3 = Vec3(0.5f, 0.5f, 0.5f)
        val DEFAULT_TREE_SCALE: Vec3 = Vec3(4.0f, 4.0f, 6.0f)
        val DEFAULT_GRASS_SCALE: Vec3 = Vec3(10.0f, 10.0f, 1.5f)

        fun computePrimFocusRadius(prim: SimObject): Float {
            val hx = max(prim.scale.x * 0.5f, 0.1f)
            val hy = max(prim.scale.y * 0.5f, 0.1f)
            val hz = max(prim.scale.z * 0.5f, 0.1f)
            return sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(MIN_PRIM_FOCUS_RADIUS)
        }

        fun defaultFaceAppearance(): FaceAppearance = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
    }
}
