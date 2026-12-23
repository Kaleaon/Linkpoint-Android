package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.AlignResult
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.BuildTransformGridSolver
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrameBasis
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import java.util.UUID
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

/** Sub-tabs hosted inside [OfflineBuildStudioScreen]. */
internal enum class OfflineBuildStudioTab {
    OBJECT,
    TEXTURE,
    ALIGN,
}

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
    ALIGN(R.string.world_build_align_edit_kind),
}

/**
 * Snapshot of a single reversible offline scene mutation, capturing affected [SimObject] states
 * and editor selection/reference state before and after the edit.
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
) {
    val affectedPrimCount: Int
        get() = (beforeObjects.keys + afterObjects.keys).size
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
        if (entry.beforeObjects == entry.afterObjects) {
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
    private var nextLocalId: Long = FIRST_LOCAL_ID
    private var nextHistoryEntryId: Long = 1L
    private val committedSnapshots = LinkedHashMap<Long, SimObject>()

    var revision: Long by mutableLongStateOf(0L)
        private set

    var sceneGeometryVersion: Int by mutableIntStateOf(0)
        private set

    var sceneTransformVersion: Int by mutableIntStateOf(0)
        private set

    var selectedLocalIds: List<Long> by mutableStateOf(emptyList())
        private set

    var gridSettings: BuildGridSettings by mutableStateOf(BuildGridSettings())
        private set

    var referenceLocalId: Long? by mutableStateOf(null)
        private set

    var selectedFaceIndex: Int by mutableIntStateOf(ALL_FACES_INDEX)
        private set

    var historyRevision: Long by mutableLongStateOf(0L)
        private set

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
        revision++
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

    fun deleteSelectedPrims(): Int {
        if (selectedLocalIds.isEmpty()) return 0
        val beforeSelected = selectedLocalIds
        val beforeReference = referenceLocalId
        val beforeFaceIndex = selectedFaceIndex
        val beforeSnapshot = scene.snapshot().associateBy { it.localId }
        var removed = 0
        val toDelete = selectedLocalIds.toList()
        for (id in toDelete) {
            if (scene.removeObjectLocal(id)) {
                removed++
            }
        }
        if (removed > 0) {
            val remaining = scene.snapshot().sortedBy { it.localId }
            val remainingIds = remaining.mapTo(HashSet(remaining.size)) { it.localId }
            val removedObjects = LinkedHashMap<Long, SimObject>()
            for ((id, obj) in beforeSnapshot) {
                if (id !in remainingIds) {
                    removedObjects[id] = obj
                    val _ = committedSnapshots.remove(id)
                }
            }
            selectedLocalIds = remaining.lastOrNull()?.let { listOf(it.localId) } ?: emptyList()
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
            )
            sceneGeometryVersion++
            revision++
        }
        return removed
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

    fun updatePosition(localId: Long, targetPosition: Vec3): SimObject? {
        val current = scene.get(localId) ?: return null
        val basis = resolveActiveFrameBasis(current)
        val snapped = BuildTransformGridSolver.snapPositionInFrame(
            worldPosition = targetPosition,
            basis = basis,
            settings = gridSettings,
        )
        val clamped = Vec3(
            x = snapped.x.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_X),
            y = snapped.y.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_Y),
            z = snapped.z.coerceIn(0f, PrimAlignSolver.DEFAULT_MAX_REGION_Z),
        )
        scene.updateObjectLocal(localId) { it.copy(position = clamped) }
        val updated = scene.get(localId)
        if (updated != null && updated != current) {
            committedSnapshots[localId] = updated
            recordSingleObjectEdit(OfflineSceneEditKind.POSITION, current, updated)
        }
        sceneTransformVersion++
        revision++
        return updated
    }

    fun nudgePosition(localId: Long, axis: TransformAxis, direction: Int): SimObject? {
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
        val clamped = Vec3(
            x = nudged.x.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_X),
            y = nudged.y.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_Y),
            z = nudged.z.coerceIn(0f, PrimAlignSolver.DEFAULT_MAX_REGION_Z),
        )
        scene.updateObjectLocal(localId) { it.copy(position = clamped) }
        val updated = scene.get(localId)
        if (updated != null && updated != current) {
            committedSnapshots[localId] = updated
            recordSingleObjectEdit(OfflineSceneEditKind.NUDGE, current, updated)
        }
        sceneTransformVersion++
        revision++
        return updated
    }

    fun updateRotationEuler(localId: Long, eulerDegrees: Vec3): SimObject? {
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
        revision++
        return updated
    }

    fun updateScale(localId: Long, targetScale: Vec3): SimObject? {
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
        revision++
        return updated
    }

    fun updateShapePreset(localId: Long, preset: OfflinePrimShapePreset): SimObject? {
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
        revision++
        return updated
    }

    fun updatePrimParams(localId: Long, transform: (PrimParams) -> PrimParams): SimObject? {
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
        revision++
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
        revision++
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
            isMovable = { true },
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
            revision++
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

        for (update in updates) {
            val existing = scene.get(update.localId) ?: continue
            val baseline = committedSnapshots[update.localId]
                ?: beforePositions[update.localId]?.let { existing.copy(position = it) }
                ?: existing
            val nextPosition = update.position?.let { pos ->
                Vec3(
                    x = pos.x.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_X),
                    y = pos.y.coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_Y),
                    z = pos.z.coerceIn(0f, PrimAlignSolver.DEFAULT_MAX_REGION_Z),
                )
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

        if (isFinal && beforeMap != afterMap) {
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
        revision++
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
            val hx = max(prim.scale.x * 0.5f, 0.1f)
            val hy = max(prim.scale.y * 0.5f, 0.1f)
            val hz = max(prim.scale.z * 0.5f, 0.1f)
            minX = minOf(minX, prim.position.x - hx)
            minY = minOf(minY, prim.position.y - hy)
            minZ = minOf(minZ, prim.position.z - hz)
            maxX = maxOf(maxX, prim.position.x + hx)
            maxY = maxOf(maxY, prim.position.y + hy)
            maxZ = maxOf(maxZ, prim.position.z + hz)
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
            ),
        )
        historyRevision++
    }

    private fun applySceneTransition(
        targetObjects: Map<Long, SimObject>,
        previousObjects: Map<Long, SimObject>,
        targetSelectedLocalIds: List<Long>,
        targetReferenceLocalId: Long?,
        targetSelectedFaceIndex: Int,
    ) {
        for (id in previousObjects.keys) {
            if (id !in targetObjects) {
                val _ = scene.removeObjectLocal(id)
                val _ = committedSnapshots.remove(id)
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
        selectedLocalIds = targetSelectedLocalIds.filter { scene.get(it) != null }
        referenceLocalId = targetReferenceLocalId?.takeIf { scene.get(it) != null }
            ?: scene.snapshot().minByOrNull { it.localId }?.localId
        selectedFaceIndex = targetSelectedFaceIndex
        historyRevision++
        sceneGeometryVersion++
        revision++
    }

    companion object {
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
