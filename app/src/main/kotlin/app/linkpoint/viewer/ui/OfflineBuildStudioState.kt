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
import java.util.UUID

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

/**
 * Standalone, in-memory state holder for [OfflineBuildStudioScreen].
 *
 * Owns a local [SceneStore], [BuildGridSettings], selection order, face index, and
 * [BuildBatchPositionHistory]. Never touches any network session or remote simulator.
 */
internal class OfflineBuildStudioState(
    val scene: SceneStore = SceneStore(),
    val batchPositionHistory: BuildBatchPositionHistory = BuildBatchPositionHistory(),
) {
    private var nextLocalId: Long = FIRST_LOCAL_ID

    var revision: Long by mutableLongStateOf(0L)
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

    val canUndoBatch: Boolean
        get() {
            // Read historyRevision so Compose observes undo/redo availability changes.
            val _ = historyRevision
            return batchPositionHistory.canUndo
        }

    val canRedoBatch: Boolean
        get() {
            val _ = historyRevision
            return batchPositionHistory.canRedo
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
        scene.putObject(prim)
        selectedLocalIds = listOf(localId)
        selectedFaceIndex = ALL_FACES_INDEX
        if (referenceLocalId == null) {
            referenceLocalId = localId
        }
        revision++
        return prim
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
        var removed = 0
        val toDelete = selectedLocalIds.toList()
        for (id in toDelete) {
            if (scene.removeObjectLocal(id)) {
                removed++
            }
        }
        if (removed > 0) {
            val remaining = scene.snapshot().sortedBy { it.localId }
            selectedLocalIds = remaining.lastOrNull()?.let { listOf(it.localId) } ?: emptyList()
            if (referenceLocalId != null && scene.get(referenceLocalId!!) == null) {
                referenceLocalId = remaining.firstOrNull()?.localId
            }
            selectedFaceIndex = ALL_FACES_INDEX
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
        revision++
        return scene.get(localId)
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
        revision++
        return scene.get(localId)
    }

    fun updateRotationEuler(localId: Long, eulerDegrees: Vec3): SimObject? {
        if (scene.get(localId) == null) return null
        val snappedDeg = BuildTransformGridSolver.snapRotationDegrees(eulerDegrees, gridSettings)
        val nextQuat = Quat.fromEulerDegrees(snappedDeg)
        scene.updateObjectLocal(localId) { it.copy(rotation = nextQuat) }
        revision++
        return scene.get(localId)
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
        revision++
        return scene.get(localId)
    }

    fun updateShapePreset(localId: Long, preset: OfflinePrimShapePreset): SimObject? {
        if (scene.get(localId) == null) return null
        scene.updateObjectLocal(localId) { prim ->
            val holeBits = prim.params.profileCurve and 0xF0
            prim.copy(
                params = prim.params.copy(
                    pathCurve = preset.pathCurve,
                    profileCurve = holeBits or preset.profileCurve,
                ),
            )
        }
        revision++
        return scene.get(localId)
    }

    fun updatePrimParams(localId: Long, transform: (PrimParams) -> PrimParams): SimObject? {
        if (scene.get(localId) == null) return null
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
        revision++
        return scene.get(localId)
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
        revision++
        return scene.get(localId)
    }

    /**
     * Executes [PrimAlignSolver.solve] directly on the local [scene], applies the resulting root
     * positions immediately, and records a [BuildBatchPositionTransition] in [batchPositionHistory].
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
        val beforeMap = LinkedHashMap<Long, Vec3>(result.moves.size)
        val afterMap = LinkedHashMap<Long, Vec3>(result.moves.size)
        for (move in result.moves) {
            beforeMap[move.localId] = move.previousPosition
            afterMap[move.localId] = move.targetPosition
            scene.updateObjectLocal(move.localId) { it.copy(position = move.targetPosition) }
        }
        batchPositionHistory.record(
            BuildBatchPositionTransition(
                label = label,
                beforePositions = beforeMap,
                afterPositions = afterMap,
            ),
        )
        historyRevision++
        revision++
        return result
    }

    fun undoBatchAlign(): BuildBatchPositionTransition? {
        val transition = batchPositionHistory.undo() ?: return null
        for ((id, pos) in transition.beforePositions) {
            scene.updateObjectLocal(id) { it.copy(position = pos) }
        }
        historyRevision++
        revision++
        return transition
    }

    fun redoBatchAlign(): BuildBatchPositionTransition? {
        val transition = batchPositionHistory.redo() ?: return null
        for ((id, pos) in transition.afterPositions) {
            scene.updateObjectLocal(id) { it.copy(position = pos) }
        }
        historyRevision++
        revision++
        return transition
    }

    companion object {
        const val FIRST_LOCAL_ID: Long = 1001L
        const val ALL_FACES_INDEX: Int = -1
        const val DEFAULT_ORIGIN_X: Float = 128f
        const val DEFAULT_ORIGIN_Y: Float = 128f
        const val DEFAULT_ORIGIN_Z: Float = 25f
        const val DEFAULT_SPAWN_SPACING: Float = 1.0f
        val DEFAULT_PRIM_SCALE: Vec3 = Vec3(0.5f, 0.5f, 0.5f)

        fun defaultFaceAppearance(): FaceAppearance = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
    }
}
