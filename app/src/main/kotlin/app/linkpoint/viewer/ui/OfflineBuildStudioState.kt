package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AdvisoryLandImpactEstimate
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.AlignResult
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.BuildTransformGridSolver
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrameBasis
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.LocalScenePrimMapper
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.OfflineLandImpactEstimator
import app.linkpoint.core.scene.ParcelBudgetEvaluation
import app.linkpoint.core.scene.ParcelBudgetPreset
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.viewer.R
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.sqrt

/** Basic parametric prim shape presets for offline prototyping. */
internal enum class OfflinePrimShapePreset(
    val pathCurve: Int,
    val profileCurve: Int,
    @param:StringRes val labelRes: Int,
    val testTagSuffix: String,
) {
    BOX(0x10, 1, R.string.offline_build_shape_box, "box"),
    CYLINDER(0x10, 0, R.string.offline_build_shape_cylinder, "cylinder"),
    SPHERE(0x20, 5, R.string.offline_build_shape_sphere, "sphere"),
    PRISM(0x10, 3, R.string.offline_build_shape_prism, "prism"),
    TORUS(0x20, 0, R.string.offline_build_shape_torus, "torus"),
    ;

    companion object {
        fun fromParams(params: PrimParams): OfflinePrimShapePreset {
            val baseProfile = params.profileCurve and 0x0F
            return entries.firstOrNull {
                it.pathCurve == params.pathCurve && it.profileCurve == baseProfile
            } ?: BOX
        }
    }
}

/** Outcome of deleting the current selection in [OfflineBuildStudioState]. */
internal data class OfflineDeleteSelectionResult(
    val deletedCount: Int,
    val skippedLockedCount: Int,
)

/** Category of a reversible edit recorded in [OfflineSceneHistory]. */
internal enum class OfflineSceneEditKind(
    @param:StringRes val labelRes: Int,
) {
    CREATE(R.string.offline_build_edit_kind_create),
    DELETE(R.string.offline_build_edit_kind_delete),
    POSITION(R.string.offline_build_edit_kind_position),
    NUDGE(R.string.offline_build_edit_kind_nudge),
    ROTATION(R.string.offline_build_edit_kind_rotation),
    SCALE(R.string.offline_build_edit_kind_scale),
    SHAPE_PRESET(R.string.world_build_edit_kind_shape),
    PRIM_PARAMS(R.string.offline_build_edit_kind_prim_params),
    TEXTURE(R.string.world_build_edit_kind_texture),
    LEGACY_MATERIAL(R.string.world_build_edit_kind_legacy_material),
    ALIGN(R.string.world_build_align_edit_kind),
    LINK(R.string.world_build_edit_kind_transform),
    OBJECT_FLAGS(R.string.world_build_edit_kind_object_flags),
    OBJECT_SALE(R.string.world_build_edit_kind_object_sale),
    PERMISSIONS(R.string.enum_build_studio_tab_permissions),
    FEATURES(R.string.world_build_edit_kind_features),
    PBR(R.string.world_build_edit_kind_texture),
    MEDIA(R.string.world_build_edit_kind_texture),
    CONTENTS(R.string.enum_build_studio_tab_contents),
    METADATA(R.string.enum_build_studio_tab_object),
}

/**
 * Snapshot of a single reversible offline scene mutation, capturing affected [SimObject] states,
 * per-face PBR [MaterialOverride]s, local metadata, staged contents, and editor selection state
 * before and after the edit.
 */
internal data class OfflineSceneHistoryEntry(
    val id: Long,
    val kind: OfflineSceneEditKind,
    val beforeObjects: Map<Long, SimObject>,
    val afterObjects: Map<Long, SimObject>,
    val beforeSelectedLocalIds: List<Long>,
    val afterSelectedLocalIds: List<Long>,
    val beforeReferenceLocalId: Long?,
    val afterReferenceLocalId: Long?,
    val beforeSelectedFaceIndex: Int,
    val afterSelectedFaceIndex: Int,
    val label: String? = null,
    val beforeOverrides: Map<Long, Map<Int, MaterialOverride>> = emptyMap(),
    val afterOverrides: Map<Long, Map<Int, MaterialOverride>> = emptyMap(),
    val beforeLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
    val afterLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
    val beforeInspectInfo: Map<Long, ObjectInspectInfo?> = emptyMap(),
    val afterInspectInfo: Map<Long, ObjectInspectInfo?> = emptyMap(),
    val beforeTaskInventory: Map<Long, List<TaskInventoryItem>> = emptyMap(),
    val afterTaskInventory: Map<Long, List<TaskInventoryItem>> = emptyMap(),
) {
    val affectedPrimCount: Int
        get() = (
            beforeObjects.keys +
                afterObjects.keys +
                beforeOverrides.keys +
                afterOverrides.keys +
                beforeLegacyMaterials.keys +
                afterLegacyMaterials.keys +
                beforeInspectInfo.keys +
                afterInspectInfo.keys +
                beforeTaskInventory.keys +
                afterTaskInventory.keys
            ).size
}

/**
 * Bounded pure-Kotlin undo/redo stack for unified offline scene edits in [OfflineBuildStudioState].
 */
internal class OfflineSceneHistory(
    private val maxCapacity: Int = DEFAULT_CAPACITY,
) {
    init {
        require(maxCapacity >= 1) { "maxCapacity must be >= 1, was $maxCapacity" }
    }

    private val entries = ArrayDeque<OfflineSceneHistoryEntry>(maxCapacity)
    private var cursor: Int = -1

    val canUndo: Boolean
        get() = cursor >= 0

    val canRedo: Boolean
        get() = cursor + 1 < entries.size

    val current: OfflineSceneHistoryEntry?
        get() = entries.getOrNull(cursor)

    val nextRedo: OfflineSceneHistoryEntry?
        get() = entries.getOrNull(cursor + 1)

    fun record(entry: OfflineSceneHistoryEntry) {
        val unchanged =
            entry.beforeObjects == entry.afterObjects &&
                entry.beforeOverrides == entry.afterOverrides &&
                entry.beforeLegacyMaterials == entry.afterLegacyMaterials &&
                entry.beforeInspectInfo == entry.afterInspectInfo &&
                entry.beforeTaskInventory == entry.afterTaskInventory
        if (unchanged) {
            return
        }
        while (entries.size - 1 > cursor) {
            val _ = entries.removeLast()
        }
        entries.addLast(entry)
        cursor = entries.size - 1
        while (entries.size > maxCapacity) {
            val _ = entries.removeFirst()
            cursor = (cursor - 1).coerceAtLeast(0)
        }
    }

    fun undo(): OfflineSceneHistoryEntry? {
        if (!canUndo) return null
        val entry = entries[cursor]
        cursor -= 1
        return entry
    }

    fun redo(): OfflineSceneHistoryEntry? {
        if (!canRedo) return null
        cursor += 1
        return entries[cursor]
    }

    fun clear() {
        entries.clear()
        cursor = -1
    }

    companion object {
        const val DEFAULT_CAPACITY = 50
    }
}

/**
 * Standalone, in-memory state holder for [OfflineBuildStudioScreen].
 *
 * Owns a local [SceneStore], [BuildGridSettings], selection order, face index, and
 * unified [OfflineSceneHistory]. Never touches any network session or remote simulator.
 */
internal class OfflineBuildStudioState(
    val scene: SceneStore = SceneStore(),
    val sceneHistory: OfflineSceneHistory = OfflineSceneHistory(),
) {
    internal enum class SceneChangeKind {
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
    ) {
        scene.clear()
        committedSnapshots.clear()
        inspectInfoMap.clear()
        taskInventoryMap.clear()
        for (prim in prims) {
            scene.putObject(prim)
            committedSnapshots[prim.localId] = prim
            inspectInfoByLocalId[prim.localId]?.let { inspectInfoMap[prim.localId] = it }
            taskInventoryByLocalId[prim.localId]?.takeIf { it.isNotEmpty() }?.let {
                taskInventoryMap[prim.localId] = it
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
            LocalScenePrimMapper.toLocalScenePrim(
                obj = obj,
                inspectInfo = inspectInfoMap[obj.localId],
                taskInventory = taskInventoryMap[obj.localId].orEmpty(),
                faceMaterialOverrides = scene.overridesFor(obj.localId)?.toMap().orEmpty(),
                faceLegacyMaterials = scene.localLegacyMaterialsFor(obj.localId)?.toMap().orEmpty(),
            )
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

    var gridSettings: BuildGridSettings by mutableStateOf(BuildGridSettings())
        private set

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

    fun inspectInfoFor(localId: Long): ObjectInspectInfo? {
        val _ = revision
        val prim = scene.get(localId) ?: return null
        return inspectInfoMap[localId] ?: defaultInspectInfo(prim)
    }

    fun taskInventoryFor(localId: Long): List<TaskInventoryItem> {
        val _ = revision
        return taskInventoryMap[localId].orEmpty()
    }

    internal fun allocateLocalId(): Long = nextLocalId++

    internal fun snapshotOverrides(localIds: Collection<Long>): Map<Long, Map<Int, MaterialOverride>> {
        val out = LinkedHashMap<Long, Map<Int, MaterialOverride>>(localIds.size)
        for (id in localIds) {
            out[id] = scene.overridesFor(id)?.toMap().orEmpty()
        }
        return out
    }

    internal fun snapshotLegacyMaterials(localIds: Collection<Long>): Map<Long, Map<Int, LegacyMaterial>> {
        val out = LinkedHashMap<Long, Map<Int, LegacyMaterial>>(localIds.size)
        for (id in localIds) {
            out[id] = scene.localLegacyMaterialsFor(id)?.toMap().orEmpty()
        }
        return out
    }

    internal fun commitMutation(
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
        }
        val afterOverrides = snapshotOverrides(allIds)
        val afterLegacyMaterials = snapshotLegacyMaterials(allIds)
        val afterInspect = allIds.associateWith { inspectInfoMap[it] }
        val afterContents = allIds.associateWith { taskInventoryMap[it].orEmpty() }

        val changed =
            beforeObjects != afterObjects ||
                beforeOverrides != afterOverrides ||
                beforeLegacyMaterials != afterLegacyMaterials ||
                beforeInspect != afterInspect ||
                beforeContents != afterContents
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

    internal fun setInspectInfoInternal(localId: Long, info: ObjectInspectInfo) {
        inspectInfoMap[localId] = info
    }

    internal fun setTaskInventoryInternal(localId: Long, items: List<TaskInventoryItem>) {
        taskInventoryMap[localId] = items
    }

    internal fun updateSelectionInternal(
        nextSelectedLocalIds: List<Long>,
        nextReferenceLocalId: Long? = referenceLocalId,
        nextSelectedFaceIndex: Int = selectedFaceIndex,
    ) {
        selectedLocalIds = nextSelectedLocalIds
        referenceLocalId = nextReferenceLocalId
        selectedFaceIndex = nextSelectedFaceIndex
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
        )
        sceneGeometryVersion++
        markSceneMutated()
        return storedPrim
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
        )
    }

    fun parcelBudgetEvaluation(): ParcelBudgetEvaluation? = OfflineLandImpactEstimator.evaluateBudget(
        estimate = advisoryLandImpactEstimate(),
        targetBudget = targetParcelBudget,
    )

    fun updateTargetParcelBudget(budget: Int?) {
        targetParcelBudget = budget?.takeIf { it > 0 }
    }

    fun applyParcelBudgetPreset(preset: ParcelBudgetPreset) {
        targetParcelBudget = preset.landImpactAllowance
    }

    fun clearTargetParcelBudget() {
        targetParcelBudget = null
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
        )
        sceneGeometryVersion++
        markSceneMutated()
        return storedPrim
    }

    fun selectPrim(localId: Long) {
        if (scene.get(localId) == null) return
        selectedLocalIds = listOf(localId)
        selectedFaceIndex = ALL_FACES_INDEX
    }

    fun toggleSelectPrim(localId: Long) {
        if (scene.get(localId) == null) return
        selectedLocalIds = if (localId in selectedLocalIds) {
            selectedLocalIds.filterNot { it == localId }
        } else {
            selectedLocalIds + localId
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

    internal fun deleteSelectedPrimsWithResult(): OfflineDeleteSelectionResult {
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
            for ((id, obj) in beforeSnapshot) {
                if (id !in remainingIds) {
                    removedObjects[id] = obj
                    removedOverrides[id] = beforeOverridesAll[id].orEmpty()
                    removedLegacyMaterials[id] = beforeLegacyMaterialsAll[id].orEmpty()
                    removedInspectInfo[id] = inspectInfoMap.remove(id)
                    removedTaskInventory[id] = taskInventoryMap.remove(id).orEmpty()
                    val _ = committedSnapshots.remove(id)
                }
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
        gridSettings = next.sanitized()
    }

    fun selectCoordinateFrame(frame: BuildCoordinateFrame) {
        gridSettings = gridSettings.copy(frame = frame)
    }

    fun toggleSnap(enabled: Boolean) {
        gridSettings = gridSettings.copy(snapEnabled = enabled)
    }

    fun selectReferenceLocalId(localId: Long) {
        if (scene.get(localId) != null) {
            referenceLocalId = localId
        }
    }

    fun toggleStretchBothSides(enabled: Boolean) {
        gridSettings = gridSettings.copy(stretchBothSides = enabled)
    }

    fun toggleStretchTextures(enabled: Boolean) {
        gridSettings = gridSettings.copy(stretchTextures = enabled)
    }

    fun selectFace(faceIndex: Int) {
        val prim = primarySelectedPrim()
        val faceCount = prim?.resolvedFaceCount() ?: BuildStudioTextureLogic.DEFAULT_PRIM_FACE_COUNT
        selectedFaceIndex = if (faceIndex < 0) {
            ALL_FACES_INDEX
        } else {
            faceIndex.coerceIn(0, (faceCount - 1).coerceAtLeast(0))
        }
    }

    fun resolveActiveFrameBasis(prim: SimObject): FrameBasis {
        val refObj = referenceLocalId?.let { scene.get(it) }
        return BuildTransformGridSolver.resolveFrameBasis(
            frame = gridSettings.frame,
            objectPosition = prim.position,
            objectRotation = prim.rotation,
            referencePosition = refObj?.position,
            referenceRotation = refObj?.rotation,
        )
    }

    internal fun clampPositionForPrim(prim: SimObject, position: Vec3): Vec3 {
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

    fun updatePosition(localId: Long, targetPosition: Vec3): SimObject? {
        if (isPrimLocked(localId)) return null
        val current = scene.get(localId) ?: return null
        val basis = resolveActiveFrameBasis(current)
        val snapped = BuildTransformGridSolver.snapPositionInFrame(
            worldPosition = targetPosition,
            basis = basis,
            settings = gridSettings,
        )
        val clamped = clampPositionForPrim(current, snapped)
        scene.updateObjectLocal(localId) { it.copy(position = clamped) }
        val updated = scene.get(localId)
        if (updated != null && updated != current) {
            committedSnapshots[localId] = updated
            recordSingleObjectEdit(OfflineSceneEditKind.POSITION, current, updated)
        }
        sceneTransformVersion++
        markSceneMutated()
        return updated
    }

    fun nudgePosition(localId: Long, axis: TransformAxis, direction: Int): SimObject? {
        if (isPrimLocked(localId)) return null
        val current = scene.get(localId) ?: return null
        val basis = resolveActiveFrameBasis(current)
        val nudged = BuildTransformGridSolver.nudgePositionAlongFrameAxis(
            worldPosition = current.position,
            axis = axis,
            direction = direction,
            basis = basis,
            stepMeters = gridSettings.effectiveLinearStepMeters,
            settings = gridSettings,
        )
        val clamped = clampPositionForPrim(current, nudged)
        scene.updateObjectLocal(localId) { it.copy(position = clamped) }
        val updated = scene.get(localId)
        if (updated != null && updated != current) {
            committedSnapshots[localId] = updated
            recordSingleObjectEdit(OfflineSceneEditKind.NUDGE, current, updated)
        }
        sceneTransformVersion++
        markSceneMutated()
        return updated
    }

    fun updateRotationEuler(localId: Long, eulerDegrees: Vec3): SimObject? {
        if (isPrimLocked(localId)) return null
        val current = scene.get(localId) ?: return null
        val snappedDeg = BuildTransformGridSolver.snapRotationDegrees(eulerDegrees, gridSettings)
        val nextQuat = Quat.fromEulerDegrees(snappedDeg)
        scene.updateObjectLocal(localId) { it.copy(rotation = nextQuat) }
        val updated = scene.get(localId)
        if (updated != null && updated != current) {
            committedSnapshots[localId] = updated
            recordSingleObjectEdit(OfflineSceneEditKind.ROTATION, current, updated)
        }
        sceneTransformVersion++
        markSceneMutated()
        return updated
    }

    fun updateScale(localId: Long, targetScale: Vec3): SimObject? {
        if (isPrimLocked(localId)) return null
        val current = scene.get(localId) ?: return null
        val snappedScale = BuildTransformGridSolver.snapSize(targetScale, gridSettings)
        val refObj = referenceLocalId?.let { scene.get(it) }
        val stretchResult = BuildTransformGridSolver.computeStretchTransform(
            currentPosition = current.position,
            currentScale = current.scale,
            targetScale = snappedScale,
            objectRotation = current.rotation,
            frame = gridSettings.frame,
            referenceRotation = refObj?.rotation,
            stretchBothSides = gridSettings.stretchBothSides,
        )
        val nextTextures = if (gridSettings.stretchTextures && current.textures != null) {
            BuildTransformGridSolver.computeStretchedTextureEntry(
                entry = current.textures!!,
                previousScale = current.scale,
                nextScale = stretchResult.scale,
                faceCount = current.resolvedFaceCount(),
            )
        } else {
            current.textures
        }
        scene.updateObjectLocal(localId) {
            it.copy(
                position = stretchResult.position,
                scale = stretchResult.scale,
                textures = nextTextures,
            )
        }
        val updated = scene.get(localId)
        if (updated != null && updated != current) {
            committedSnapshots[localId] = updated
            recordSingleObjectEdit(OfflineSceneEditKind.SCALE, current, updated)
        }
        if (nextTextures != current.textures) {
            sceneGeometryVersion++
        } else {
            sceneTransformVersion++
        }
        markSceneMutated()
        return updated
    }

    fun updateShapePreset(localId: Long, preset: OfflinePrimShapePreset): SimObject? {
        if (isPrimLocked(localId)) return null
        val current = scene.get(localId) ?: return null
        scene.updateObjectLocal(localId) { prim ->
            val holeBits = prim.params.profileCurve and 0xF0
            prim.copy(
                params = prim.params.copy(
                    pathCurve = preset.pathCurve,
                    profileCurve = holeBits or preset.profileCurve,
                ),
            )
        }
        val updated = scene.get(localId)
        if (updated != null && updated != current) {
            committedSnapshots[localId] = updated
            recordSingleObjectEdit(OfflineSceneEditKind.SHAPE_PRESET, current, updated)
        }
        sceneGeometryVersion++
        markSceneMutated()
        return updated
    }

    fun updatePrimParams(localId: Long, transform: (PrimParams) -> PrimParams): SimObject? {
        if (isPrimLocked(localId)) return null
        val current = scene.get(localId) ?: return null
        scene.updateObjectLocal(localId) { prim ->
            val raw = transform(prim.params)
            val begin = raw.pathBegin.coerceIn(0f, 0.95f)
            val end = raw.pathEnd.coerceIn((begin + 0.05f).coerceAtMost(1f), 1f)
            prim.copy(
                params = raw.copy(
                    pathBegin = begin,
                    pathEnd = end,
                    profileHollow = raw.profileHollow.coerceIn(0f, 0.95f),
                    twist = raw.twist.coerceIn(-1f, 1f),
                    taperX = raw.taperX.coerceIn(-1f, 1f),
                    taperY = raw.taperY.coerceIn(-1f, 1f),
                ),
            )
        }
        val updated = scene.get(localId)
        if (updated != null && updated != current) {
            committedSnapshots[localId] = updated
            recordSingleObjectEdit(OfflineSceneEditKind.PRIM_PARAMS, current, updated)
        }
        sceneGeometryVersion++
        markSceneMutated()
        return updated
    }

    fun inspectFaceAppearance(prim: SimObject, faceIndex: Int = selectedFaceIndex): FaceAppearance {
        val entry = prim.textures ?: TextureEntry(defaultFaceAppearance(), emptyMap())
        return if (faceIndex < 0) entry.default else entry.face(faceIndex)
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
            val targetIndices = BuildStudioTextureLogic.resolveTargetFaces(faceIndex, faceCount).toSet() +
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
     * Executes [PrimAlignSolver.solve] directly on the local [scene], applies the resulting root
     * positions immediately, and records an [OfflineSceneEditKind.ALIGN] entry in [sceneHistory].
     */
    fun executeAlign(
        mode: AlignMode,
        axis: AlignAxis,
        edge: AlignEdge,
        anchorToRoot: Boolean,
        label: String = "${mode.name} ${axis.name} ${edge.name}",
    ): AlignResult {
        val result = PrimAlignSolver.solve(
            scene = scene,
            selectedLocalIds = selectedLocalIds,
            mode = mode,
            axis = axis,
            edge = edge,
            anchorToLastRoot = anchorToRoot,
            isMovable = { !isPrimLocked(it.localId) },
        )
        if (result.moves.isEmpty()) return result
        val beforeMap = LinkedHashMap<Long, SimObject>(result.moves.size)
        val afterMap = LinkedHashMap<Long, SimObject>(result.moves.size)
        for (move in result.moves) {
            val beforeObj = scene.get(move.localId) ?: continue
            beforeMap[move.localId] = beforeObj
            scene.updateObjectLocal(move.localId) { it.copy(position = move.targetPosition) }
            scene.get(move.localId)?.let { updatedObj ->
                afterMap[move.localId] = updatedObj
                committedSnapshots[move.localId] = updatedObj
            }
        }
        if (beforeMap != afterMap) {
            recordHistoryEntry(
                kind = OfflineSceneEditKind.ALIGN,
                beforeObjects = beforeMap,
                afterObjects = afterMap,
                beforeSelectedLocalIds = selectedLocalIds,
                afterSelectedLocalIds = selectedLocalIds,
                beforeReferenceLocalId = referenceLocalId,
                afterReferenceLocalId = referenceLocalId,
                beforeSelectedFaceIndex = selectedFaceIndex,
                afterSelectedFaceIndex = selectedFaceIndex,
                label = label,
            )
            sceneTransformVersion++
            markSceneMutated()
        }
        return result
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
        selectedLocalIds = targetSelectedLocalIds.filter { scene.get(it) != null }
        referenceLocalId = targetReferenceLocalId?.takeIf { scene.get(it) != null }
            ?: scene.snapshot().minByOrNull { it.localId }?.localId
        selectedFaceIndex = targetSelectedFaceIndex
        historyRevision++
        sceneGeometryVersion++
        markSceneMutated()
    }

    private fun defaultInspectInfo(prim: SimObject): ObjectInspectInfo = ObjectInspectInfo(
        objectId = prim.fullId ?: UUID(0L, prim.localId),
        baseMask = InventoryPermissions.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_ALL,
        nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        name = "Object #${prim.localId}",
        description = "",
    )

    companion object {
        private const val SCRIPT_ASSET_TYPE: Int = 10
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
