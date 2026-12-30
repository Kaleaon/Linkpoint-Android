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
import app.linkpoint.core.scene.BuildTransformGridSolver
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.OfflineLandImpactEstimator
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParcelBudgetEvaluation
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimMesh
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsWorkspaceSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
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
    private val committedSnapshots = LinkedHashMap<Long, SimObject>()

    fun setOnSceneMutatedListener(listener: (() -> Unit)?) {
        onSceneMutatedListener = listener
    }

    private fun markSceneMutated() {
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
        selectedLocalIds = sorted.firstOrNull()?.let { listOf(it.localId) } ?: emptyList()
        referenceLocalId = sorted.firstOrNull()?.localId
        selectedFaceIndex = ALL_FACES_INDEX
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
        private set

    var sceneGeometryVersion: Int by mutableIntStateOf(0)
        private set

    var sceneTransformVersion: Int by mutableIntStateOf(0)
        private set

    var liveTransformVersion: Long by mutableLongStateOf(0L)
        private set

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
        private set

    var selectedFaceIndex: Int by mutableIntStateOf(ALL_FACES_INDEX)
        private set

    var historyRevision: Long by mutableLongStateOf(0L)
        private set

    var targetParcelBudget: Int? by mutableStateOf(null)
        private set

    private val inspectInfoMap = ConcurrentHashMap<Long, ObjectInspectInfo>()
    private val taskInventoryMap = ConcurrentHashMap<Long, List<TaskInventoryItem>>()
    private val taskAssetTextMap = ConcurrentHashMap<UUID, String>()
    private val linkOrderMap = ConcurrentHashMap<Long, Int>()
    private val primNameMap = ConcurrentHashMap<Long, String>()
    private val editableMeshMap = ConcurrentHashMap<Long, EditableStudioMesh>()
    private var activeSubObjectDragBaseline: Pair<Long, EditableStudioMesh>? = null

    var subObjectEditLocalId: Long? by mutableStateOf(null)
        private set

    private var _subObjectEditMode by mutableStateOf(SubObjectEditMode.VERTEX)

    val subObjectEditMode: SubObjectEditMode
        get() = _subObjectEditMode

    var selectedSubObjectIds: Set<Int> by mutableStateOf(emptySet())
        private set

    var editedMeshRevision: Long by mutableLongStateOf(0L)
        private set

    var lastEditedMeshLocalId: Long? by mutableStateOf(null)
        private set

    val isSubObjectEditActive: Boolean
        get() {
            val _ = editedMeshRevision
            val activeId = subObjectEditLocalId ?: return false
            return editableMeshMap.containsKey(activeId) && scene.get(activeId) != null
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

    fun activeSubObjectCentroidWorld(): Vec3? {
        val localId = subObjectEditLocalId ?: return null
        val localCentroid = activeSubObjectCentroidLocal() ?: return null
        val prim = scene.get(localId) ?: return null
        val (worldPos, worldRot) = scene.worldTransform(prim) ?: (prim.position to prim.rotation)
        val scaled = Vec3(
            localCentroid.x * prim.scale.x,
            localCentroid.y * prim.scale.y,
            localCentroid.z * prim.scale.z,
        )
        return worldPos + worldRot.rotate(scaled)
    }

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
    ): ConvertEditableMeshResult {
        val prim = scene.get(localId) ?: return ConvertEditableMeshResult.MissingPrim
        if (isPrimLocked(localId)) return ConvertEditableMeshResult.Locked
        editableMeshMap[localId]?.let { existing ->
            if (enterEditMode) {
                subObjectEditLocalId = localId
                selectedSubObjectIds = emptySet()
            }
            return ConvertEditableMeshResult.AlreadyEditable(localId, existing)
        }
        if (isRiggedMesh || prim.isAnimesh || (resolvedMesh != null && EditableStudioMesh.isRigged(resolvedMesh))) {
            return ConvertEditableMeshResult.RiggedUnsupported
        }
        if (PCode.isFoliage(prim.pcode)) {
            return ConvertEditableMeshResult.UnsupportedGeometry(
                reasonRes = ViewerResourceBridge.stringResByName(
                    "offline_build_sub_object_unsupported_foliage",
                    "Foliage objects cannot be converted to editable meshes.",
                ),
            )
        }
        val editable = try {
            when {
                resolvedMesh != null -> EditableStudioMesh.fromMesh(resolvedMesh, weldCoincidentVertices = false)

                prim.sculpt != null -> {
                    return ConvertEditableMeshResult.UnsupportedGeometry(
                        reasonRes = ViewerResourceBridge.stringResByName(
                            "offline_build_sub_object_unsupported_loading",
                            "Mesh or sculpt geometry must finish loading before converting to an editable mesh.",
                        ),
                    )
                }

                else -> EditableStudioMesh.fromPrim(prim.params, detail = detail)
            }
        } catch (e: IllegalArgumentException) {
            return ConvertEditableMeshResult.UnsupportedGeometry(
                reason = e.message.orEmpty(),
                reasonRes = if (e.message.isNullOrBlank()) {
                    ViewerResourceBridge.stringResByName(
                        "offline_build_sub_object_unsupported_geometry",
                        "Unsupported mesh geometry",
                    )
                } else {
                    null
                },
            )
        }
        editableMeshMap[localId] = editable
        recordHistoryEntry(
            kind = OfflineSceneEditKind.SUB_OBJECT_MESH,
            beforeObjects = mapOf(localId to prim),
            afterObjects = mapOf(localId to prim),
            beforeSelectedLocalIds = selectedLocalIds,
            afterSelectedLocalIds = selectedLocalIds,
            beforeReferenceLocalId = referenceLocalId,
            afterReferenceLocalId = referenceLocalId,
            beforeSelectedFaceIndex = selectedFaceIndex,
            afterSelectedFaceIndex = selectedFaceIndex,
            beforeEditableMeshes = mapOf(localId to null),
            afterEditableMeshes = mapOf(localId to editable),
        )
        lastEditedMeshLocalId = localId
        editedMeshRevision++
        sceneGeometryVersion++
        if (enterEditMode) {
            subObjectEditLocalId = localId
            selectedSubObjectIds = emptySet()
        }
        markSceneMutated()
        return ConvertEditableMeshResult.Converted(localId, editable)
    }

    fun enterSubObjectEditMode(localId: Long): Boolean {
        if (isPrimLocked(localId)) return false
        if (scene.get(localId) == null || !editableMeshMap.containsKey(localId)) return false
        activeSubObjectDragBaseline = null
        subObjectEditLocalId = localId
        selectedSubObjectIds = emptySet()
        return true
    }

    fun exitSubObjectEditMode() {
        if (activeSubObjectDragBaseline != null) {
            cancelSubObjectTranslation()
        }
        subObjectEditLocalId = null
        selectedSubObjectIds = emptySet()
    }

    fun setSubObjectEditMode(mode: SubObjectEditMode) {
        if (subObjectEditMode != mode) {
            if (activeSubObjectDragBaseline != null) {
                cancelSubObjectTranslation()
            }
            _subObjectEditMode = mode
            selectedSubObjectIds = emptySet()
        }
    }

    fun selectSubObjectElement(
        elementId: Int?,
        additive: Boolean = false,
    ) {
        if (elementId == null) {
            selectedSubObjectIds = emptySet()
            return
        }
        val mesh = activeEditableMesh() ?: return
        val maxExclusive = when (subObjectEditMode) {
            SubObjectEditMode.VERTEX -> mesh.vertexCount
            SubObjectEditMode.EDGE -> mesh.edgeCount
            SubObjectEditMode.TRIANGLE -> mesh.triangleCount
        }
        if (elementId !in 0 until maxExclusive) return
        selectedSubObjectIds = if (additive) {
            if (elementId in selectedSubObjectIds) {
                selectedSubObjectIds - elementId
            } else {
                selectedSubObjectIds + elementId
            }
        } else {
            setOf(elementId)
        }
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
    ): Boolean {
        val localId = subObjectEditLocalId ?: return false
        if (isPrimLocked(localId)) return false
        val currentMesh = editableMeshMap[localId] ?: return false
        if (selectedSubObjectIds.isEmpty()) return false
        if (!localDelta.x.isFinite() || !localDelta.y.isFinite() || !localDelta.z.isFinite()) return false

        val baseline = activeSubObjectDragBaseline?.takeIf { it.first == localId }?.second
            ?: currentMesh.also { activeSubObjectDragBaseline = localId to it }

        val nextMesh = when (subObjectEditMode) {
            SubObjectEditMode.VERTEX -> baseline.translateVertices(selectedSubObjectIds, localDelta)
            SubObjectEditMode.EDGE -> baseline.translateEdges(selectedSubObjectIds, localDelta)
            SubObjectEditMode.TRIANGLE -> baseline.translateTriangles(selectedSubObjectIds, localDelta)
        }
        editableMeshMap[localId] = nextMesh
        lastEditedMeshLocalId = localId
        editedMeshRevision++

        if (isFinal) {
            activeSubObjectDragBaseline = null
            if (nextMesh !== baseline) {
                val prim = scene.get(localId)
                recordHistoryEntry(
                    kind = OfflineSceneEditKind.SUB_OBJECT_MESH,
                    beforeObjects = prim?.let { mapOf(localId to it) }.orEmpty(),
                    afterObjects = prim?.let { mapOf(localId to it) }.orEmpty(),
                    beforeSelectedLocalIds = selectedLocalIds,
                    afterSelectedLocalIds = selectedLocalIds,
                    beforeReferenceLocalId = referenceLocalId,
                    afterReferenceLocalId = referenceLocalId,
                    beforeSelectedFaceIndex = selectedFaceIndex,
                    afterSelectedFaceIndex = selectedFaceIndex,
                    beforeEditableMeshes = mapOf(localId to baseline),
                    afterEditableMeshes = mapOf(localId to nextMesh),
                )
                markSceneMutated()
            }
        }
        return true
    }

    /** Restores the pre-drag [EditableStudioMesh] snapshot if a sub-object gizmo drag is cancelled. */
    fun cancelSubObjectTranslation() {
        val (localId, baseline) = activeSubObjectDragBaseline ?: return
        activeSubObjectDragBaseline = null
        editableMeshMap[localId] = baseline
        lastEditedMeshLocalId = localId
        editedMeshRevision++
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
    ): Boolean {
        val idList = LinkedHashSet<Long>(affectedLocalIds).toList()
        if (kind != OfflineSceneEditKind.PERMISSIONS && kind != OfflineSceneEditKind.CREATE) {
            if (idList.any { isPrimLocked(it) }) {
                return false
            }
        }
        val beforeObjects = beforeObjectsOverride ?: idList.mapNotNull { id ->
            scene.get(id)?.let { id to it }
        }.toMap()
        val beforeOverrides = beforeOverridesOverride ?: snapshotOverrides(idList)
        val beforeLegacyMaterials = beforeLegacyMaterialsOverride ?: snapshotLegacyMaterials(idList)
        val beforeInspect = idList.associateWith { inspectInfoMap[it] }
        val beforeContents = idList.associateWith { taskInventoryMap[it].orEmpty() }
        val beforeAllAssetTexts = taskAssetTextMap.toMap()
        val beforeLinkOrder = idList.associateWith { linkOrderMap[it] ?: 0 }
        val beforePrimNames = idList.associateWith { primNameMap[it] }
        val beforeEditableMeshes = idList.associateWith { editableMeshMap[it] }
        val beforeSelected = selectedLocalIds
        val beforeReference = referenceLocalId
        val beforeFace = selectedFaceIndex

        mutate()

        val allIds = LinkedHashSet<Long>(idList)
        allIds.addAll(beforeObjects.keys)
        val afterObjects = allIds.mapNotNull { id ->
            scene.get(id)?.let { id to it }
        }.toMap()
        val deletedIds = beforeObjects.keys.filter { it !in afterObjects }
        for (id in deletedIds) {
            val _ = inspectInfoMap.remove(id)
            val _ = taskInventoryMap.remove(id)
            val _ = linkOrderMap.remove(id)
            val _ = primNameMap.remove(id)
            val _ = editableMeshMap.remove(id)
            if (subObjectEditLocalId == id) {
                subObjectEditLocalId = null
                selectedSubObjectIds = emptySet()
            }
        }
        val afterOverrides = snapshotOverrides(allIds)
        val afterLegacyMaterials = snapshotLegacyMaterials(allIds)
        val afterInspect = allIds.associateWith { inspectInfoMap[it] }
        val afterContents = allIds.associateWith { taskInventoryMap[it].orEmpty() }
        val beforeTaskAssetTexts = LinkedHashMap<UUID, String?>()
        val afterTaskAssetTexts = LinkedHashMap<UUID, String?>()
        val allAssetKeys = LinkedHashSet<UUID>(beforeAllAssetTexts.keys.size + taskAssetTextMap.size)
        allAssetKeys.addAll(beforeAllAssetTexts.keys)
        allAssetKeys.addAll(taskAssetTextMap.keys)
        for (assetId in allAssetKeys) {
            val beforeText = beforeAllAssetTexts[assetId]
            val afterText = taskAssetTextMap[assetId]
            if (beforeText != afterText) {
                beforeTaskAssetTexts[assetId] = beforeText
                afterTaskAssetTexts[assetId] = afterText
            }
        }
        val afterLinkOrder = allIds.associateWith { linkOrderMap[it] ?: 0 }
        val afterPrimNames = allIds.associateWith { primNameMap[it] }
        val afterEditableMeshes = allIds.associateWith { editableMeshMap[it] }

        val changed =
            beforeObjects != afterObjects ||
                beforeOverrides != afterOverrides ||
                beforeLegacyMaterials != afterLegacyMaterials ||
                beforeInspect != afterInspect ||
                beforeContents != afterContents ||
                beforeTaskAssetTexts != afterTaskAssetTexts ||
                beforeLinkOrder != afterLinkOrder ||
                beforePrimNames != afterPrimNames ||
                beforeEditableMeshes != afterEditableMeshes
        if (!changed) return false

        for (id in deletedIds) {
            val _ = committedSnapshots.remove(id)
        }
        for ((id, obj) in afterObjects) {
            committedSnapshots[id] = obj
        }

        recordHistoryEntry(
            kind = kind,
            beforeObjects = beforeObjects,
            afterObjects = afterObjects,
            beforeSelectedLocalIds = beforeSelected,
            afterSelectedLocalIds = selectedLocalIds,
            beforeReferenceLocalId = beforeReference,
            afterReferenceLocalId = referenceLocalId,
            beforeSelectedFaceIndex = beforeFace,
            afterSelectedFaceIndex = selectedFaceIndex,
            label = label,
            beforeOverrides = beforeOverrides,
            afterOverrides = afterOverrides,
            beforeLegacyMaterials = beforeLegacyMaterials,
            afterLegacyMaterials = afterLegacyMaterials,
            beforeInspectInfo = beforeInspect,
            afterInspectInfo = afterInspect,
            beforeTaskInventory = beforeContents,
            afterTaskInventory = afterContents,
            beforeLinkOrder = beforeLinkOrder,
            afterLinkOrder = afterLinkOrder,
            beforePrimNames = beforePrimNames,
            afterPrimNames = afterPrimNames,
            beforeTaskAssetTexts = beforeTaskAssetTexts,
            afterTaskAssetTexts = afterTaskAssetTexts,
            beforeEditableMeshes = beforeEditableMeshes,
            afterEditableMeshes = afterEditableMeshes,
        )
        when (
            classifySceneChange(
                beforeObjects,
                afterObjects,
                beforeOverrides,
                afterOverrides,
                beforeLegacyMaterials,
                afterLegacyMaterials,
            )
        ) {
            SceneChangeKind.GEOMETRY -> sceneGeometryVersion++
            SceneChangeKind.TRANSFORM -> sceneTransformVersion++
            SceneChangeKind.NONE -> Unit
        }
        markSceneMutated()
        return true
    }

    /**
     * Triggers an explicit Compose and 3D viewport geometry/material refresh for edits that
     * mutate scene overrides or textures outside direct state setters.
     */
    fun notifySceneVersionChanged() {
        sceneGeometryVersion++
        markSceneMutated()
    }

    private fun classifySceneChange(
        beforeObjects: Map<Long, SimObject>,
        afterObjects: Map<Long, SimObject>,
        beforeOverrides: Map<Long, Map<Int, MaterialOverride>>,
        afterOverrides: Map<Long, Map<Int, MaterialOverride>>,
        beforeLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
        afterLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
    ): SceneChangeKind {
        if (beforeObjects.keys != afterObjects.keys) {
            return SceneChangeKind.GEOMETRY
        }
        val overrideIds = beforeOverrides.keys + afterOverrides.keys
        if (overrideIds.any { id -> beforeOverrides[id].orEmpty() != afterOverrides[id].orEmpty() }) {
            return SceneChangeKind.GEOMETRY
        }
        val legacyMaterialIds = beforeLegacyMaterials.keys + afterLegacyMaterials.keys
        if (legacyMaterialIds.any { id -> beforeLegacyMaterials[id].orEmpty() != afterLegacyMaterials[id].orEmpty() }) {
            return SceneChangeKind.GEOMETRY
        }
        var transformChanged = false
        for ((id, afterObj) in afterObjects) {
            val beforeObj = beforeObjects[id] ?: return SceneChangeKind.GEOMETRY
            if (beforeObj == afterObj) continue
            val geometryChanged =
                beforeObj.params != afterObj.params ||
                    beforeObj.sculpt != afterObj.sculpt ||
                    beforeObj.textures != afterObj.textures ||
                    beforeObj.materialIds != afterObj.materialIds ||
                    beforeObj.mediaEntries != afterObj.mediaEntries ||
                    beforeObj.parentId != afterObj.parentId ||
                    beforeObj.light != afterObj.light ||
                    beforeObj.lightImage != afterObj.lightImage ||
                    beforeObj.hasFlexible != afterObj.hasFlexible ||
                    beforeObj.flexible != afterObj.flexible ||
                    beforeObj.reflectionProbe != afterObj.reflectionProbe ||
                    beforeObj.isAnimesh != afterObj.isAnimesh ||
                    beforeObj.updateFlags != afterObj.updateFlags
            if (geometryChanged) {
                return SceneChangeKind.GEOMETRY
            }
            if (
                beforeObj.position != afterObj.position ||
                beforeObj.rotation != afterObj.rotation ||
                beforeObj.scale != afterObj.scale
            ) {
                transformChanged = true
            }
        }
        return if (transformChanged) SceneChangeKind.TRANSFORM else SceneChangeKind.NONE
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

    fun updateSelectionInternal(
        nextSelectedLocalIds: List<Long>,
        nextReferenceLocalId: Long? = referenceLocalId,
        nextSelectedFaceIndex: Int = selectedFaceIndex,
    ) {
        selectedLocalIds = nextSelectedLocalIds
        referenceLocalId = nextReferenceLocalId
        selectedFaceIndex = nextSelectedFaceIndex
        if (subObjectEditLocalId != null && subObjectEditLocalId !in nextSelectedLocalIds) {
            exitSubObjectEditMode()
        }
    }

    fun createPrimFromPreset(
        preset: PrimPreset,
        position: Vec3? = null,
        scale: Vec3 = DEFAULT_PRIM_SCALE,
    ): SimObject {
        val localId = nextLocalId++
        val index = (localId - FIRST_LOCAL_ID).toInt()
        val rawPosition = position ?: Vec3(
            x = DEFAULT_ORIGIN_X + (index % 8) * DEFAULT_SPAWN_SPACING,
            y = DEFAULT_ORIGIN_Y + (index / 8) * DEFAULT_SPAWN_SPACING,
            z = DEFAULT_ORIGIN_Z,
        )
        val finalPosition = if (gridSettings.snapEnabled) {
            BuildTransformGridSolver.snapVec3(rawPosition, gridSettings)
        } else {
            rawPosition
        }
        val finalScale = BuildTransformGridSolver.snapSize(scale, gridSettings)
        val prim = SimObject(
            localId = localId,
            fullId = UUID(0L, localId),
            position = finalPosition,
            scale = finalScale,
            rotation = Quat.IDENTITY,
            params = PrimParams(
                pathCurve = preset.pathCurve,
                profileCurve = preset.profileCurve,
                pathScaleX = (200 - preset.pathScaleX) * 0.01f,
                pathScaleY = (200 - preset.pathScaleY) * 0.01f,
            ),
            textures = TextureEntry(
                default = defaultFaceAppearance(),
                faces = emptyMap(),
            ),
        )
        val beforeSelected = selectedLocalIds
        val beforeReference = referenceLocalId
        val beforeFaceIndex = selectedFaceIndex
        scene.putObject(prim)
        val storedPrim = scene.get(localId) ?: prim
        committedSnapshots[localId] = storedPrim
        val createdInspectInfo = createInitialInspectInfo(storedPrim)
        inspectInfoMap[localId] = createdInspectInfo
        selectedLocalIds = listOf(localId)
        selectedFaceIndex = ALL_FACES_INDEX
        if (referenceLocalId == null) {
            referenceLocalId = localId
        }
        recordHistoryEntry(
            kind = OfflineSceneEditKind.CREATE,
            beforeObjects = emptyMap(),
            afterObjects = mapOf(localId to storedPrim),
            beforeSelectedLocalIds = beforeSelected,
            afterSelectedLocalIds = selectedLocalIds,
            beforeReferenceLocalId = beforeReference,
            afterReferenceLocalId = referenceLocalId,
            beforeSelectedFaceIndex = beforeFaceIndex,
            afterSelectedFaceIndex = selectedFaceIndex,
            label = preset.label,
            beforeInspectInfo = mapOf(localId to null),
            afterInspectInfo = mapOf(localId to createdInspectInfo),
        )
        sceneGeometryVersion++
        markSceneMutated()
        return storedPrim
    }

    fun createFoliage(
        pcode: Int,
        speciesId: Int,
        position: Vec3? = null,
        scale: Vec3? = null,
    ): SimObject {
        require(PCode.isFoliage(pcode)) { "Expected foliage PCode (TREE/NEW_TREE/GRASS), got $pcode" }
        val isGrass = PCode.isGrass(pcode)
        val wirePcode = if (isGrass) PCode.GRASS else PCode.TREE
        val resolvedSpecies = FoliageMeshGenerator.normalizedSpeciesId(wirePcode, speciesId)
        val speciesLabel = if (isGrass) {
            FoliageMeshGenerator.grassSpecies(resolvedSpecies).name
        } else {
            FoliageMeshGenerator.treeSpecies(resolvedSpecies).name
        }
        val localId = nextLocalId++
        val index = (localId - FIRST_LOCAL_ID).toInt()
        val rawPosition = position ?: Vec3(
            x = DEFAULT_ORIGIN_X + (index % 8) * DEFAULT_SPAWN_SPACING,
            y = DEFAULT_ORIGIN_Y + (index / 8) * DEFAULT_SPAWN_SPACING,
            z = DEFAULT_ORIGIN_Z,
        )
        val finalPosition = if (gridSettings.snapEnabled) {
            BuildTransformGridSolver.snapVec3(rawPosition, gridSettings)
        } else {
            rawPosition
        }
        val defaultScale = if (isGrass) DEFAULT_GRASS_SCALE else DEFAULT_TREE_SCALE
        val finalScale = BuildTransformGridSolver.snapSize(scale ?: defaultScale, gridSettings)
        val foliage = SimObject(
            localId = localId,
            fullId = UUID(0L, localId),
            pcode = wirePcode,
            treeSpecies = resolvedSpecies,
            position = finalPosition,
            scale = finalScale,
            rotation = Quat.IDENTITY,
        )
        val beforeSelected = selectedLocalIds
        val beforeReference = referenceLocalId
        val beforeFaceIndex = selectedFaceIndex
        scene.putObject(foliage)
        val storedObj = scene.get(localId) ?: foliage
        committedSnapshots[localId] = storedObj
        val createdInspectInfo = createInitialInspectInfo(storedObj)
        inspectInfoMap[localId] = createdInspectInfo
        selectedLocalIds = listOf(localId)
        selectedFaceIndex = ALL_FACES_INDEX
        if (referenceLocalId == null) {
            referenceLocalId = localId
        }
        recordHistoryEntry(
            kind = OfflineSceneEditKind.CREATE,
            beforeObjects = emptyMap(),
            afterObjects = mapOf(localId to storedObj),
            beforeSelectedLocalIds = beforeSelected,
            afterSelectedLocalIds = selectedLocalIds,
            beforeReferenceLocalId = beforeReference,
            afterReferenceLocalId = referenceLocalId,
            beforeSelectedFaceIndex = beforeFaceIndex,
            afterSelectedFaceIndex = selectedFaceIndex,
            label = speciesLabel,
            beforeInspectInfo = mapOf(localId to null),
            afterInspectInfo = mapOf(localId to createdInspectInfo),
        )
        sceneGeometryVersion++
        markSceneMutated()
        return storedObj
    }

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
    ): SimObject {
        val localId = nextLocalId++
        val index = (localId - FIRST_LOCAL_ID).toInt()
        val rawPosition = position ?: Vec3(
            x = DEFAULT_ORIGIN_X + (index % 8) * DEFAULT_SPAWN_SPACING,
            y = DEFAULT_ORIGIN_Y + (index / 8) * DEFAULT_SPAWN_SPACING,
            z = DEFAULT_ORIGIN_Z,
        )
        val finalPosition = if (gridSettings.snapEnabled) {
            BuildTransformGridSolver.snapVec3(rawPosition, gridSettings)
        } else {
            rawPosition
        }
        val finalScale = BuildTransformGridSolver.snapSize(scale, gridSettings)
        val prim = SimObject(
            localId = localId,
            fullId = UUID(0L, localId),
            position = finalPosition,
            scale = finalScale,
            rotation = Quat.IDENTITY,
            params = PrimParams(
                pathCurve = preset.pathCurve,
                profileCurve = preset.profileCurve,
            ),
            textures = TextureEntry(
                default = defaultFaceAppearance(),
                faces = emptyMap(),
            ),
        )
        val beforeSelected = selectedLocalIds
        val beforeReference = referenceLocalId
        val beforeFaceIndex = selectedFaceIndex
        scene.putObject(prim)
        val storedPrim = scene.get(localId) ?: prim
        committedSnapshots[localId] = storedPrim
        val createdInspectInfo = createInitialInspectInfo(storedPrim)
        inspectInfoMap[localId] = createdInspectInfo
        selectedLocalIds = listOf(localId)
        selectedFaceIndex = ALL_FACES_INDEX
        if (referenceLocalId == null) {
            referenceLocalId = localId
        }
        recordHistoryEntry(
            kind = OfflineSceneEditKind.CREATE,
            beforeObjects = emptyMap(),
            afterObjects = mapOf(localId to storedPrim),
            beforeSelectedLocalIds = beforeSelected,
            afterSelectedLocalIds = selectedLocalIds,
            beforeReferenceLocalId = beforeReference,
            afterReferenceLocalId = referenceLocalId,
            beforeSelectedFaceIndex = beforeFaceIndex,
            afterSelectedFaceIndex = selectedFaceIndex,
            beforeInspectInfo = mapOf(localId to null),
            afterInspectInfo = mapOf(localId to createdInspectInfo),
        )
        sceneGeometryVersion++
        markSceneMutated()
        return storedPrim
    }

    fun selectPrim(localId: Long) {
        if (scene.get(localId) == null) return
        selectedLocalIds = listOf(localId)
        selectedFaceIndex = ALL_FACES_INDEX
        if (subObjectEditLocalId != null && subObjectEditLocalId != localId) {
            exitSubObjectEditMode()
        }
    }

    fun selectFace(faceIndex: Int) {
        val normalized = if (faceIndex < 0) ALL_FACES_INDEX else faceIndex
        if (selectedFaceIndex != normalized) {
            selectedFaceIndex = normalized
        }
    }

    fun toggleSelectPrim(localId: Long) {
        if (scene.get(localId) == null) return
        selectedLocalIds = if (localId in selectedLocalIds) {
            selectedLocalIds.filterNot { it == localId }
        } else {
            selectedLocalIds + localId
        }
        if (subObjectEditLocalId != null && subObjectEditLocalId !in selectedLocalIds) {
            exitSubObjectEditMode()
        }
        if (selectedLocalIds.size == 1) {
            selectedFaceIndex = ALL_FACES_INDEX
        }
    }

    fun selectAll() {
        val allIds = primsSnapshot().map { it.localId }
        selectedLocalIds = allIds
    }

    fun clearSelection() {
        selectedLocalIds = emptyList()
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
                    selectedLocalIds = listOf(primaryId)
                    selectedFaceIndex = ALL_FACES_INDEX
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
            selectedLocalIds = next
            selectedFaceIndex = ALL_FACES_INDEX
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
            selectedLocalIds = nextIds
            selectedFaceIndex = ALL_FACES_INDEX
        }
    }

    fun deleteSelectedPrims(): Int = deleteSelectedPrimsWithResult().deletedCount

    fun deleteSelectedPrimsWithResult(): OfflineDeleteSelectionResult {
        if (selectedLocalIds.isEmpty()) return OfflineDeleteSelectionResult(deletedCount = 0, skippedLockedCount = 0)
        val beforeSelected = selectedLocalIds
        val beforeReference = referenceLocalId
        val beforeFaceIndex = selectedFaceIndex
        val beforeSnapshot = scene.snapshot().associateBy { it.localId }
        val toDeleteSet = LinkedHashSet<Long>()
        var skippedLockedCount = 0
        for (seedId in selectedLocalIds.distinct()) {
            if (seedId !in beforeSnapshot) continue
            val descendants = LinksetRules.collectTransitiveDescendants(
                seedIds = listOf(seedId),
                objects = beforeSnapshot.values,
                includeSeeds = true,
            )
            if (descendants.any { isPrimLocked(it) }) {
                skippedLockedCount++
                continue
            }
            val _ = toDeleteSet.addAll(descendants)
        }
        if (toDeleteSet.isEmpty()) {
            return OfflineDeleteSelectionResult(deletedCount = 0, skippedLockedCount = skippedLockedCount)
        }
        val beforeOverridesAll = snapshotOverrides(beforeSnapshot.keys)
        val beforeLegacyMaterialsAll = snapshotLegacyMaterials(beforeSnapshot.keys)
        var removed = 0
        for (id in toDeleteSet) {
            if (scene.removeObjectLocal(id)) {
                removed++
            }
        }
        if (removed > 0) {
            val remaining = scene.snapshot().sortedBy { it.localId }
            val remainingIds = remaining.mapTo(HashSet(remaining.size)) { it.localId }
            val removedObjects = LinkedHashMap<Long, SimObject>()
            val removedOverrides = LinkedHashMap<Long, Map<Int, MaterialOverride>>()
            val removedLegacyMaterials = LinkedHashMap<Long, Map<Int, LegacyMaterial>>()
            val removedInspectInfo = LinkedHashMap<Long, ObjectInspectInfo?>()
            val removedTaskInventory = LinkedHashMap<Long, List<TaskInventoryItem>>()
            val removedLinkOrder = LinkedHashMap<Long, Int>()
            val removedPrimNames = LinkedHashMap<Long, String?>()
            val removedEditableMeshes = LinkedHashMap<Long, EditableStudioMesh?>()
            for ((id, obj) in beforeSnapshot) {
                if (id !in remainingIds) {
                    removedObjects[id] = obj
                    removedOverrides[id] = beforeOverridesAll[id].orEmpty()
                    removedLegacyMaterials[id] = beforeLegacyMaterialsAll[id].orEmpty()
                    removedInspectInfo[id] = inspectInfoMap.remove(id)
                    removedTaskInventory[id] = taskInventoryMap.remove(id).orEmpty()
                    removedLinkOrder[id] = linkOrderMap.remove(id) ?: 0
                    removedPrimNames[id] = primNameMap.remove(id)
                    removedEditableMeshes[id] = editableMeshMap.remove(id)
                    val _ = committedSnapshots.remove(id)
                }
            }
            if (subObjectEditLocalId != null && subObjectEditLocalId in removedObjects) {
                exitSubObjectEditMode()
            }
            val remainingSelected = beforeSelected.filter { it in remainingIds }
            selectedLocalIds = remainingSelected.ifEmpty {
                remaining.lastOrNull()?.let { listOf(it.localId) } ?: emptyList()
            }
            if (referenceLocalId != null && scene.get(referenceLocalId!!) == null) {
                referenceLocalId = remaining.firstOrNull()?.localId
            }
            selectedFaceIndex = ALL_FACES_INDEX
            recordHistoryEntry(
                kind = OfflineSceneEditKind.DELETE,
                beforeObjects = removedObjects,
                afterObjects = emptyMap(),
                beforeSelectedLocalIds = beforeSelected,
                afterSelectedLocalIds = selectedLocalIds,
                beforeReferenceLocalId = beforeReference,
                afterReferenceLocalId = referenceLocalId,
                beforeSelectedFaceIndex = beforeFaceIndex,
                afterSelectedFaceIndex = selectedFaceIndex,
                beforeOverrides = removedOverrides,
                afterOverrides = emptyMap(),
                beforeLegacyMaterials = removedLegacyMaterials,
                afterLegacyMaterials = emptyMap(),
                beforeInspectInfo = removedInspectInfo,
                afterInspectInfo = removedObjects.keys.associateWith { null },
                beforeTaskInventory = removedTaskInventory,
                afterTaskInventory = removedObjects.keys.associateWith { emptyList() },
                beforeLinkOrder = removedLinkOrder,
                afterLinkOrder = removedObjects.keys.associateWith { 0 },
                beforePrimNames = removedPrimNames,
                afterPrimNames = removedObjects.keys.associateWith { null },
                beforeEditableMeshes = removedEditableMeshes,
                afterEditableMeshes = removedObjects.keys.associateWith { null },
            )
            sceneGeometryVersion++
            markSceneMutated()
            return OfflineDeleteSelectionResult(
                deletedCount = removedObjects.size,
                skippedLockedCount = skippedLockedCount,
            )
        }
        return OfflineDeleteSelectionResult(deletedCount = 0, skippedLockedCount = skippedLockedCount)
    }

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

    fun clampPositionForPrim(prim: SimObject, position: Vec3): Vec3 {
        val safeX = sanitizeCoordinate(position.x, prim.position.x)
        val safeY = sanitizeCoordinate(position.y, prim.position.y)
        val safeZ = sanitizeCoordinate(position.z, prim.position.z)
        return if (prim.parentId != 0L) {
            val maxOffset = LinksetRules.MAX_LINK_DISTANCE_METERS
            Vec3(
                x = safeX.coerceIn(-maxOffset, maxOffset),
                y = safeY.coerceIn(-maxOffset, maxOffset),
                z = safeZ.coerceIn(-maxOffset, maxOffset),
            )
        } else {
            Vec3(
                x = safeX.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_X),
                y = safeY.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_Y),
                z = safeZ.coerceIn(0f, PrimAlignSolver.DEFAULT_MAX_REGION_Z),
            )
        }
    }

    private fun sanitizeCoordinate(value: Float, fallback: Float): Float = when {
        value.isFinite() -> value
        fallback.isFinite() -> fallback
        else -> 0f
    }

    fun updateFaceAppearance(
        localId: Long,
        faceIndex: Int = selectedFaceIndex,
        transform: (FaceAppearance) -> FaceAppearance,
    ): SimObject? {
        if (isPrimLocked(localId)) return null
        val current = scene.get(localId) ?: return null
        val baseEntry = current.textures ?: TextureEntry(defaultFaceAppearance(), emptyMap())
        val faceCount = current.resolvedFaceCount()
        val nextEntry = if (faceIndex < 0) {
            val newDefault = transform(baseEntry.default)
            val updatedExplicit = LinkedHashMap<Int, FaceAppearance>()
            val targetIndices = BuildStudioTextureContracts.resolveTargetFaces(faceIndex, faceCount).toSet() +
                baseEntry.explicitFaces
            for (idx in targetIndices) {
                val updated = transform(baseEntry.face(idx))
                if (updated != newDefault) {
                    updatedExplicit[idx] = updated
                }
            }
            TextureEntry(newDefault, updatedExplicit)
        } else {
            val clampedIdx = faceIndex.coerceIn(0, (faceCount - 1).coerceAtLeast(0))
            baseEntry.withFace(clampedIdx, transform(baseEntry.face(clampedIdx)))
        }
        scene.updateObjectLocal(localId) { it.copy(textures = nextEntry) }
        val updated = scene.get(localId)
        if (updated != null && updated != current) {
            committedSnapshots[localId] = updated
            recordSingleObjectEdit(OfflineSceneEditKind.TEXTURE, current, updated)
        }
        sceneGeometryVersion++
        markSceneMutated()
        return updated
    }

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
        if (updates.isEmpty()) return
        val beforeMap = LinkedHashMap<Long, SimObject>(updates.size)
        val afterMap = LinkedHashMap<Long, SimObject>(updates.size)
        var rotationChanged = false
        var scaleChanged = false
        var appliedAny = false

        for (update in updates) {
            val existing = scene.get(update.localId) ?: continue
            if (isPrimLocked(existing.localId)) continue
            val baseline = committedSnapshots[update.localId]
                ?: beforePositions[update.localId]?.let { existing.copy(position = it) }
                ?: existing
            val nextPosition = update.position?.let { pos ->
                clampPositionForPrim(existing, pos)
            } ?: existing.position
            val nextRotation = update.rotation ?: existing.rotation
            val nextScale = update.scale ?: existing.scale
            scene.updateObjectLocal(update.localId) {
                it.copy(
                    position = nextPosition,
                    rotation = nextRotation,
                    scale = nextScale,
                )
            }
            appliedAny = true
            val updated = scene.get(update.localId) ?: continue
            if (isFinal) {
                beforeMap[update.localId] = baseline
                afterMap[update.localId] = updated
                if (updated.rotation != baseline.rotation) {
                    rotationChanged = true
                }
                if (updated.scale != baseline.scale) {
                    scaleChanged = true
                }
            }
        }

        if (!appliedAny) return

        if (isFinal) {
            if (beforeMap != afterMap) {
                for ((id, obj) in afterMap) {
                    committedSnapshots[id] = obj
                }
                val kind = when {
                    rotationChanged -> OfflineSceneEditKind.ROTATION
                    scaleChanged -> OfflineSceneEditKind.SCALE
                    else -> OfflineSceneEditKind.POSITION
                }
                recordHistoryEntry(
                    kind = kind,
                    beforeObjects = beforeMap,
                    afterObjects = afterMap,
                    beforeSelectedLocalIds = selectedLocalIds,
                    afterSelectedLocalIds = selectedLocalIds,
                    beforeReferenceLocalId = referenceLocalId,
                    afterReferenceLocalId = referenceLocalId,
                    beforeSelectedFaceIndex = selectedFaceIndex,
                    afterSelectedFaceIndex = selectedFaceIndex,
                )
            }
            sceneTransformVersion++
            liveTransformVersion++
            if (beforeMap != afterMap) {
                markSceneMutated()
            } else {
                revision++
            }
        } else {
            liveTransformVersion++
        }
    }

    /**
     * Resynchronizes live transform state after a cancelled gizmo gesture, restoring any
     * uncommitted transforms from [committedSnapshots] and bumping [liveTransformVersion] so the
     * Object tab reverts to pre-drag coordinates without triggering a full-screen revision bump.
     */
    fun onGizmoTransformCancelled() {
        for ((localId, baseline) in committedSnapshots) {
            val current = scene.get(localId) ?: continue
            if (
                current.position != baseline.position ||
                current.rotation != baseline.rotation ||
                current.scale != baseline.scale
            ) {
                scene.updateObjectLocal(localId) {
                    it.copy(
                        position = baseline.position,
                        rotation = baseline.rotation,
                        scale = baseline.scale,
                    )
                }
            }
        }
        liveTransformVersion++
    }

    /**
     * Computes a camera focus target and bounding radius for the current selection, falling back to
     * all prims in the scene or [DEFAULT_SPAWN_ORIGIN] when the scene is empty.
     */
    fun computeFocusTargetAndRadius(useSelectionOnly: Boolean = true): Pair<Vec3, Float> {
        val targets = if (useSelectionOnly && selectedLocalIds.isNotEmpty()) {
            selectedLocalIds.mapNotNull { scene.get(it) }
        } else {
            emptyList()
        }.ifEmpty {
            primsSnapshot()
        }
        return computeFocusBoundsFor(targets)
    }

    /**
     * Computes a camera focus target and bounding radius for a single prim [localId] (resolving
     * world transform for child prims), falling back to [computeFocusTargetAndRadius] if missing.
     */
    fun computeFocusTargetAndRadiusFor(localId: Long): Pair<Vec3, Float> {
        val prim = scene.get(localId) ?: return computeFocusTargetAndRadius(useSelectionOnly = true)
        return computeFocusBoundsFor(listOf(prim))
    }

    private fun computeFocusBoundsFor(targets: List<SimObject>): Pair<Vec3, Float> {
        if (targets.isEmpty()) {
            return DEFAULT_SPAWN_ORIGIN to DEFAULT_EMPTY_FOCUS_RADIUS
        }
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (prim in targets) {
            val worldPos = scene.worldTransform(prim)?.first ?: prim.position
            val hx = max(prim.scale.x * 0.5f, 0.1f)
            val hy = max(prim.scale.y * 0.5f, 0.1f)
            val hz = max(prim.scale.z * 0.5f, 0.1f)
            minX = minOf(minX, worldPos.x - hx)
            minY = minOf(minY, worldPos.y - hy)
            minZ = minOf(minZ, worldPos.z - hz)
            maxX = maxOf(maxX, worldPos.x + hx)
            maxY = maxOf(maxY, worldPos.y + hy)
            maxZ = maxOf(maxZ, worldPos.z + hz)
        }
        val center = Vec3(
            x = (minX + maxX) * 0.5f,
            y = (minY + maxY) * 0.5f,
            z = (minZ + maxZ) * 0.5f,
        )
        val dx = (maxX - minX) * 0.5f
        val dy = (maxY - minY) * 0.5f
        val dz = (maxZ - minZ) * 0.5f
        val radius = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(MIN_PRIM_FOCUS_RADIUS)
        return center to radius
    }

    fun undo(): OfflineSceneHistoryEntry? {
        val entry = sceneHistory.undo() ?: return null
        applySceneTransition(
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
        applySceneTransition(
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

    private fun recordSingleObjectEdit(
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

    private fun recordHistoryEntry(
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

    private fun applySceneTransition(
        targetObjects: Map<Long, SimObject>,
        previousObjects: Map<Long, SimObject>,
        targetOverrides: Map<Long, Map<Int, MaterialOverride>>,
        previousOverrides: Map<Long, Map<Int, MaterialOverride>>,
        targetLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>>,
        previousLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>>,
        targetInspectInfo: Map<Long, ObjectInspectInfo?>,
        targetTaskInventory: Map<Long, List<TaskInventoryItem>>,
        targetLinkOrder: Map<Long, Int>,
        targetPrimNames: Map<Long, String?>,
        targetTaskAssetTexts: Map<UUID, String?> = emptyMap(),
        targetEditableMeshes: Map<Long, EditableStudioMesh?> = emptyMap(),
        targetSelectedLocalIds: List<Long>,
        targetReferenceLocalId: Long?,
        targetSelectedFaceIndex: Int,
    ) {
        for (id in previousObjects.keys) {
            if (id !in targetObjects) {
                val _ = scene.removeObjectLocal(id)
                val _ = committedSnapshots.remove(id)
                val _ = inspectInfoMap.remove(id)
                val _ = taskInventoryMap.remove(id)
                val _ = linkOrderMap.remove(id)
                val _ = primNameMap.remove(id)
            }
        }
        for ((id, obj) in targetObjects) {
            if (scene.get(id) != null) {
                scene.updateObjectLocal(id) { obj }
            } else {
                scene.putObject(obj)
            }
            committedSnapshots[id] = obj
        }
        val overrideIds = targetOverrides.keys + previousOverrides.keys
        for (id in overrideIds) {
            val prevFaces = previousOverrides[id].orEmpty()
            val targetFaces = targetOverrides[id].orEmpty()
            val allFaces = prevFaces.keys + targetFaces.keys
            for (face in allFaces) {
                scene.setLocalFaceOverride(id, face, targetFaces[face])
            }
        }
        val legacyMaterialIds = targetLegacyMaterials.keys + previousLegacyMaterials.keys
        for (id in legacyMaterialIds) {
            val prevFaces = previousLegacyMaterials[id].orEmpty()
            val targetFaces = targetLegacyMaterials[id].orEmpty()
            val allFaces = prevFaces.keys + targetFaces.keys
            for (face in allFaces) {
                scene.setLocalLegacyMaterial(id, face, targetFaces[face])
            }
        }
        for ((id, info) in targetInspectInfo) {
            if (info == null) {
                val _ = inspectInfoMap.remove(id)
            } else {
                inspectInfoMap[id] = info
            }
        }
        for ((id, items) in targetTaskInventory) {
            if (items.isEmpty()) {
                val _ = taskInventoryMap.remove(id)
            } else {
                taskInventoryMap[id] = items
            }
        }
        for ((id, order) in targetLinkOrder) {
            setLinkOrderInternal(id, order)
        }
        for ((id, name) in targetPrimNames) {
            setPrimNameInternal(id, name)
        }
        for ((assetId, text) in targetTaskAssetTexts) {
            setTaskAssetTextInternal(assetId, text)
        }
        activeSubObjectDragBaseline = null
        if (targetEditableMeshes.isNotEmpty()) {
            for ((id, mesh) in targetEditableMeshes) {
                if (mesh == null) {
                    val _ = editableMeshMap.remove(id)
                } else {
                    editableMeshMap[id] = mesh
                }
            }
            lastEditedMeshLocalId = if (targetEditableMeshes.size == 1) targetEditableMeshes.keys.first() else null
            editedMeshRevision++
        }
        if (subObjectEditLocalId != null && editableMeshMap[subObjectEditLocalId] == null) {
            subObjectEditLocalId = null
            selectedSubObjectIds = emptySet()
        }
        selectedLocalIds = targetSelectedLocalIds.filter { scene.get(it) != null }
        referenceLocalId = targetReferenceLocalId?.takeIf { scene.get(it) != null }
            ?: scene.snapshot().minByOrNull { it.localId }?.localId
        selectedFaceIndex = targetSelectedFaceIndex
        historyRevision++
        sceneGeometryVersion++
        markSceneMutated()
    }

    private fun createInitialInspectInfo(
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
