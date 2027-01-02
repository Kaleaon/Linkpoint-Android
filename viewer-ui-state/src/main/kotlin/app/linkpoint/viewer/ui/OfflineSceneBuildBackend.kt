package app.linkpoint.viewer.ui

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.BulkContentPermissionsResult
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.AlignResult
import app.linkpoint.core.scene.FaceNormalAlignMode
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.GeometrySnapAlignMove
import app.linkpoint.core.scene.GeometrySnapTarget
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PlanarAlignResult
import app.linkpoint.core.scene.PlanarTextureAlignSolver
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransformOverride
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WIRE_OVERRIDE_TEXTURE_SLOTS
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import kotlin.random.Random

/**
 * Typed offline Build Studio error reasons emitted by [OfflineSceneBuildBackend] so UI hosts can
 * map every rejection and notice to localized Android string/plural resources while keeping
 * `:viewer-ui-state` pure-JVM.
 */
sealed interface OfflineBuildError {
    data object SimulatorOnly : OfflineBuildError
    data object GroupDeedUnsupported : OfflineBuildError
    data object ScriptExecutionUnsupported : OfflineBuildError
    data object LockedObject : OfflineBuildError
    data object LocalTextureBaseMaterial : OfflineBuildError

    data class MaxPrimsExceeded(
        val primCount: Int,
        val maxPrims: Int = PrimforgeProjectCodec.MAX_PRIMS,
    ) : OfflineBuildError

    data class LinksetTooManyPrims(
        val primCount: Int,
        val maxPrims: Int = LinksetRules.MAX_LINKSET_PRIMS,
    ) : OfflineBuildError

    data class LinksetSpanExceeded(
        val spanMeters: Float?,
        val maxDistanceMeters: Int = LinksetRules.MAX_LINK_DISTANCE_METERS.toInt(),
    ) : OfflineBuildError

    data class NotecardBodyTooLarge(
        val byteCount: Int,
        val maxBytes: Int = NotecardParser.MAX_NOTECARD_BODY_BYTES,
    ) : OfflineBuildError
}

/**
 * Pure-JVM offline [BuildMutationBackend] backed by [OfflineBuildStudioState] and [SceneStore].
 *
 * Intentionally carries zero `ViewerSession` or network imports so that offline Build Studio
 * editing, solvers, and history undo/redo run identically on the JVM and inside
 * [OfflineBuildStudioScreen].
 */
class OfflineSceneBuildBackend(
    private val state: OfflineBuildStudioState,
    private val formatError: (OfflineBuildError) -> String = ::formatDefaultError,
) : BuildMutationBackend {

    override val scene: SceneStore
        get() = state.scene

    override val isLiveSession: Boolean = false

    override val canMutate: Boolean = true

    override val supportsLiveScriptExecution: Boolean = false

    override val supportsGroupDeed: Boolean = false

    override val supportsServerLandImpact: Boolean = false

    override val supportsServerInventory: Boolean = false

    override val selfId: UUID? = null

    override val activeGroupId: UUID? = null

    override val disconnectedMessage: String
        get() = formatError(OfflineBuildError.SimulatorOnly)

    override fun inspectInfoFor(localId: Long): ObjectInspectInfo? = state.inspectInfoFor(localId)

    override fun taskInventoryFor(localId: Long): List<TaskInventoryItem> = state.taskInventoryFor(localId)

    override fun isObjectMovable(obj: SimObject): Boolean = !state.isPrimLocked(obj.localId)

    override fun isObjectLocked(localId: Long): Boolean = state.isPrimLocked(localId)

    private fun rejectIfLocked(
        localId: Long,
        onError: (String) -> Unit,
    ): Boolean {
        if (!state.isPrimLocked(localId)) return false
        onError(formatError(OfflineBuildError.LockedObject))
        return true
    }

    private fun rejectIfAnyLocked(
        localIds: Collection<Long>,
        onError: (String) -> Unit,
    ): Boolean {
        if (localIds.none { state.isPrimLocked(it) }) return false
        onError(formatError(OfflineBuildError.LockedObject))
        return true
    }

    override fun rezPrim(
        preset: PrimPreset,
        onError: (String) -> Unit,
    ): Boolean {
        val _ = state.createPrimFromPreset(preset)
        return true
    }

    override fun rezFoliage(
        pcode: Int,
        speciesId: Int?,
        onError: (String) -> Unit,
    ): Boolean {
        if (!PCode.isFoliage(pcode)) return false
        val isGrass = PCode.isGrass(pcode)
        val wirePcode = if (isGrass) PCode.GRASS else PCode.TREE
        val resolvedSpecies = if (speciesId == null) {
            val keys = if (isGrass) {
                FoliageMeshGenerator.GRASS_SPECIES_CATALOG.keys
            } else {
                FoliageMeshGenerator.TREE_SPECIES_CATALOG.keys
            }
            keys.elementAt(Random.nextInt(keys.size))
        } else {
            FoliageMeshGenerator.normalizedSpeciesId(wirePcode, speciesId)
        }
        val _ = state.createFoliage(pcode = wirePcode, speciesId = resolvedSpecies)
        return true
    }

    override fun duplicateObject(
        localId: Long,
        onError: (String) -> Unit,
    ): Boolean {
        val obj = scene.get(localId) ?: return false
        if (obj.isAvatar) return false
        if (obj.parentId != 0L) {
            return cloneDetachedSinglePrimInternal(
                source = obj,
                label = "Duplicate #$localId",
                onError = onError,
            )
        }
        return duplicateObjects(listOf(localId), onError)
    }

    override fun duplicateObjects(
        localIds: List<Long>,
        onError: (String) -> Unit,
    ): Boolean = cloneSelectionInternal(
        localIds = localIds,
        targetPoint = null,
        surfaceNormal = null,
        copyCenters = false,
        copyRotates = false,
        label = if (localIds.size <= 1) "Duplicate #${localIds.firstOrNull() ?: 0L}" else "Duplicate ${localIds.distinct().size} objects",
        onError = onError,
    )

    override fun duplicateObjectsOnRay(
        localIds: List<Long>,
        rayStart: Vec3,
        rayEnd: Vec3,
        rayTargetId: UUID?,
        surfaceNormal: Vec3?,
        bypassRaycast: Boolean,
        rayEndIsIntersection: Boolean,
        copyCenters: Boolean,
        copyRotates: Boolean,
        dupFlags: Long,
        onError: (String) -> Unit,
    ): Boolean = cloneSelectionInternal(
        localIds = localIds,
        targetPoint = rayEnd,
        surfaceNormal = surfaceNormal,
        copyCenters = copyCenters,
        copyRotates = copyRotates,
        label = if (localIds.size <= 1) "Copy #${localIds.firstOrNull() ?: 0L}" else "Copy ${localIds.distinct().size} objects",
        onError = onError,
    )

    private fun cloneDetachedSinglePrimInternal(
        source: SimObject,
        label: String,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.size + 1 > PrimforgeProjectCodec.MAX_PRIMS) {
            onError(formatError(OfflineBuildError.MaxPrimsExceeded(primCount = 1)))
            return false
        }
        val newId = state.allocateLocalId()
        val (worldPos, worldRot) = scene.worldTransform(source) ?: (source.position to source.rotation)
        val nextPos = Vec3(
            x = (worldPos.x + 0.5f).coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_X),
            y = worldPos.y,
            z = worldPos.z,
        )
        val cloned = source.copy(
            localId = newId,
            fullId = UUID(0L, newId),
            parentId = 0L,
            position = nextPos,
            rotation = worldRot,
        )
        return state.commitClonedPrimsInternal(
            clones = listOf(OfflineClonedPrimSpec(sourceLocalId = source.localId, cloned = cloned)),
            nextSelectedLocalIds = listOf(newId),
            label = label,
        )
    }

    private fun cloneSelectionInternal(
        localIds: List<Long>,
        targetPoint: Vec3?,
        surfaceNormal: Vec3?,
        copyCenters: Boolean,
        copyRotates: Boolean,
        label: String,
        onError: (String) -> Unit,
    ): Boolean {
        val snapshot = scene.snapshot()
        val resolvedRoots = LinkedHashSet<Long>()
        for (rawId in localIds) {
            val obj = scene.get(rawId) ?: continue
            if (obj.isAvatar) continue
            val root = scene.linksetRoot(obj) ?: obj
            val _ = resolvedRoots.add(root.localId)
            if (resolvedRoots.size >= 255) break
        }
        if (resolvedRoots.isEmpty()) return false

        // Collect each root and its transitive linkset descendants in topological order (parents before children).
        val orderedSources = ArrayList<SimObject>()
        val seenSources = HashSet<Long>()
        val rootSet = HashSet<Long>(resolvedRoots)
        for (rootId in resolvedRoots) {
            val rootObj = scene.get(rootId) ?: continue
            val descendants = LinksetRules.collectTransitiveDescendants(
                seedIds = listOf(rootId),
                objects = snapshot,
                includeSeeds = true,
            )
            // Add root first, then children sorted by localId so parents are always mapped before children.
            if (seenSources.add(rootObj.localId)) {
                val _ = orderedSources.add(rootObj)
            }
            val queue = ArrayDeque<Long>()
            queue.addLast(rootId)
            while (queue.isNotEmpty()) {
                val parentId = queue.removeFirst()
                val children = snapshot
                    .filter { it.parentId == parentId && it.localId in descendants && it.localId != rootId }
                    .sortedBy { it.localId }
                for (child in children) {
                    if (seenSources.add(child.localId)) {
                        val _ = orderedSources.add(child)
                        queue.addLast(child.localId)
                    }
                }
            }
        }
        if (orderedSources.isEmpty()) return false
        if (scene.size + orderedSources.size > PrimforgeProjectCodec.MAX_PRIMS) {
            onError(formatError(OfflineBuildError.MaxPrimsExceeded(primCount = orderedSources.size)))
            return false
        }

        // Compute world-space bounding box of the entire selection for centering / grounding.
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (src in orderedSources) {
            val (wPos, wRot) = scene.worldTransform(src) ?: (src.position to src.rotation)
            val hx = kotlin.math.abs(src.scale.x) * 0.5f
            val hy = kotlin.math.abs(src.scale.y) * 0.5f
            val hz = kotlin.math.abs(src.scale.z) * 0.5f
            val rx = wRot.rotate(Vec3(hx, 0f, 0f))
            val ry = wRot.rotate(Vec3(0f, hy, 0f))
            val rz = wRot.rotate(Vec3(0f, 0f, hz))
            val extX = kotlin.math.abs(rx.x) + kotlin.math.abs(ry.x) + kotlin.math.abs(rz.x)
            val extY = kotlin.math.abs(rx.y) + kotlin.math.abs(ry.y) + kotlin.math.abs(rz.y)
            val extZ = kotlin.math.abs(rx.z) + kotlin.math.abs(ry.z) + kotlin.math.abs(rz.z)
            minX = minOf(minX, wPos.x - extX)
            minY = minOf(minY, wPos.y - extY)
            minZ = minOf(minZ, wPos.z - extZ)
            maxX = maxOf(maxX, wPos.x + extX)
            maxY = maxOf(maxY, wPos.y + extY)
            maxZ = maxOf(maxZ, wPos.z + extZ)
        }
        val anchor = Vec3(
            x = (minX + maxX) * 0.5f,
            y = (minY + maxY) * 0.5f,
            z = if (copyCenters) (minZ + maxZ) * 0.5f else minZ,
        )
        val alignRotation = if (targetPoint != null && copyRotates && surfaceNormal != null && surfaceNormal.length() > 1e-4f) {
            shortestArcUpToNormal(surfaceNormal.normalized())
        } else {
            Quat.IDENTITY
        }

        val idMap = LinkedHashMap<Long, Long>(orderedSources.size)
        for (src in orderedSources) {
            idMap[src.localId] = state.allocateLocalId()
        }
        val newRootIds = resolvedRoots.mapNotNull { idMap[it] }
        val clones = ArrayList<OfflineClonedPrimSpec>(orderedSources.size)

        for (src in orderedSources) {
            val newId = idMap.getValue(src.localId)
            val isRoot = src.localId in rootSet || src.parentId == 0L || src.parentId !in idMap
            val cloned = if (isRoot) {
                val (worldPos, worldRot) = scene.worldTransform(src) ?: (src.position to src.rotation)
                val nextPos = if (targetPoint != null) {
                    val rel = worldPos - anchor
                    val rotatedRel = alignRotation.rotate(rel)
                    Vec3(
                        x = (targetPoint.x + rotatedRel.x).coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_X),
                        y = (targetPoint.y + rotatedRel.y).coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_Y),
                        z = (targetPoint.z + rotatedRel.z).coerceAtLeast(0f),
                    )
                } else {
                    Vec3(
                        x = (worldPos.x + 0.5f).coerceIn(0f, PrimAlignSolver.DEFAULT_REGION_SIZE_X),
                        y = worldPos.y,
                        z = worldPos.z,
                    )
                }
                val nextRot = if (alignRotation != Quat.IDENTITY) {
                    (alignRotation * worldRot).normalized()
                } else {
                    worldRot
                }
                src.copy(
                    localId = newId,
                    fullId = UUID(0L, newId),
                    parentId = 0L,
                    position = nextPos,
                    rotation = nextRot,
                )
            } else {
                src.copy(
                    localId = newId,
                    fullId = UUID(0L, newId),
                    parentId = idMap.getValue(src.parentId),
                )
            }
            val _ = clones.add(OfflineClonedPrimSpec(sourceLocalId = src.localId, cloned = cloned))
        }

        return state.commitClonedPrimsInternal(
            clones = clones,
            nextSelectedLocalIds = newRootIds,
            label = label,
        )
    }

    private fun shortestArcUpToNormal(normal: Vec3): Quat {
        val up = Vec3(0f, 0f, 1f)
        val dot = up.dot(normal).coerceIn(-1f, 1f)
        if (dot > 0.9999f) return Quat.IDENTITY
        if (dot < -0.9999f) return Quat.fromAxisAngle(Vec3(1f, 0f, 0f), Math.PI.toFloat())
        val axis = up.cross(normal).normalized()
        val angle = kotlin.math.acos(dot.toDouble()).toFloat()
        return Quat.fromAxisAngle(axis, angle).normalized()
    }

    override fun deleteObject(
        localId: Long,
        onError: (String) -> Unit,
    ): Boolean {
        val existing = scene.get(localId) ?: return false
        val affected = LinksetRules.collectTransitiveDescendants(
            seedIds = listOf(existing.localId),
            objects = scene.snapshot(),
            includeSeeds = true,
        ).toList()
        if (rejectIfAnyLocked(affected, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.DELETE,
            affectedLocalIds = affected,
            label = "Delete #$localId",
        ) {
            for (id in affected) {
                val _ = scene.removeObjectLocal(id)
            }
            val remaining = scene.snapshot().sortedBy { it.localId }
            val nextSelected = remaining.lastOrNull()?.let { listOf(it.localId) } ?: emptyList()
            val nextRef = state.referenceLocalId?.takeIf { scene.get(it) != null }
                ?: remaining.firstOrNull()?.localId
            state.updateSelectionInternal(
                nextSelectedLocalIds = nextSelected,
                nextReferenceLocalId = nextRef,
                nextSelectedFaceIndex = OfflineBuildStudioState.ALL_FACES_INDEX,
            )
        }
    }

    override fun linkObjects(
        localIds: List<Long>,
        onError: (String) -> Unit,
    ): Boolean {
        val distinct = LinkedHashSet<Long>(localIds).filter { scene.get(it) != null }
        if (distinct.size < 2) return false
        // In Second Life, the last selected object becomes the linkset root.
        val rootId = distinct.last()
        val snapshot = scene.snapshot()
        val memberIds = LinksetRules.collectLinksetMembers(
            seedIds = distinct,
            objects = snapshot,
        ).toList()
        if (memberIds.size < 2) return false
        if (rejectIfAnyLocked(memberIds, onError)) return false
        if (memberIds.size > LinksetRules.MAX_LINKSET_PRIMS) {
            onError(formatError(OfflineBuildError.LinksetTooManyPrims(primCount = memberIds.size)))
            return false
        }
        val worldById = LinkedHashMap<Long, Pair<Vec3, Quat>>(memberIds.size)
        for (id in memberIds) {
            val obj = scene.get(id) ?: continue
            worldById[id] = scene.worldTransform(obj) ?: (obj.position to obj.rotation)
        }
        val rootWorld = worldById[rootId] ?: return false
        val maxDistance = LinksetRules.maxLinkDistanceMeters(worldById.values.map { it.first })
        if (!maxDistance.isFinite() || maxDistance > LinksetRules.MAX_LINK_DISTANCE_METERS) {
            onError(
                formatError(
                    OfflineBuildError.LinksetSpanExceeded(
                        spanMeters = maxDistance.takeIf { it.isFinite() },
                    ),
                ),
            )
            return false
        }
        val invRootRot = rootWorld.second.inverse().normalized()
        return state.commitMutation(
            kind = OfflineSceneEditKind.LINK,
            affectedLocalIds = memberIds,
            label = "Link ${memberIds.size} prims",
        ) {
            scene.updateObjectLocal(rootId) {
                it.copy(
                    parentId = 0L,
                    position = rootWorld.first,
                    rotation = rootWorld.second,
                )
            }
            state.setLinkOrderInternal(rootId, 1)
            var nextChildLinkOrder = 2
            for (childId in memberIds) {
                if (childId == rootId) continue
                val childWorld = worldById[childId] ?: continue
                val localPos = invRootRot.rotate(childWorld.first - rootWorld.first)
                val localRot = (invRootRot * childWorld.second).normalized()
                scene.updateObjectLocal(childId) {
                    it.copy(
                        parentId = rootId,
                        position = localPos,
                        rotation = localRot,
                    )
                }
                state.setLinkOrderInternal(childId, nextChildLinkOrder++)
            }
        }
    }

    override fun delinkObjects(
        localIds: List<Long>,
        onError: (String) -> Unit,
    ): Boolean {
        val requested = LinkedHashSet<Long>(localIds)
        val snapshot = scene.snapshot()
        // Unlink any requested child prims, plus all transitive descendants of requested prims.
        val closure = LinksetRules.collectTransitiveDescendants(
            seedIds = requested,
            objects = snapshot,
            includeSeeds = true,
        )
        val toUnlink = snapshot.filter { obj ->
            obj.parentId != 0L && obj.localId in closure
        }
        if (toUnlink.isEmpty()) return false
        val unlinkedIds = toUnlink.mapTo(LinkedHashSet(toUnlink.size)) { it.localId }
        val candidateParentIds = toUnlink.mapTo(LinkedHashSet()) { it.parentId }
        val parentsToReset = candidateParentIds.filter { parentId ->
            parentId != 0L &&
                parentId !in unlinkedIds &&
                snapshot.none { obj -> obj.parentId == parentId && obj.localId !in unlinkedIds } &&
                state.linkOrderFor(parentId) > 0
        }
        val affectedIds = LinkedHashSet<Long>(toUnlink.size + parentsToReset.size).apply {
            addAll(unlinkedIds)
            addAll(parentsToReset)
        }.toList()
        if (rejectIfAnyLocked(affectedIds, onError)) return false
        val worldById = toUnlink.associate { obj ->
            obj.localId to (scene.worldTransform(obj) ?: (obj.position to obj.rotation))
        }
        return state.commitMutation(
            kind = OfflineSceneEditKind.LINK,
            affectedLocalIds = affectedIds,
            label = "Unlink ${toUnlink.size} prim(s)",
        ) {
            for (obj in toUnlink) {
                val world = worldById[obj.localId] ?: continue
                scene.updateObjectLocal(obj.localId) {
                    it.copy(
                        parentId = 0L,
                        position = world.first,
                        rotation = world.second,
                    )
                }
                state.setLinkOrderInternal(obj.localId, 0)
            }
            for (parentId in parentsToReset) {
                state.setLinkOrderInternal(parentId, 0)
            }
        }
    }

    override suspend fun createProceduralArray(
        request: ProceduralArrayCreateRequest,
        onProgress: (ProceduralArrayCreateProgress) -> Unit,
        onError: (String) -> Unit,
    ): ProceduralArrayCreateResult {
        val total = request.instances.size
        onProgress(
            ProceduralArrayCreateProgress(
                createdCount = 0,
                totalCount = total,
                phase = ProceduralArrayCreatePhase.REZZING,
            ),
        )
        val result = state.commitProceduralArray(request = request, onError = onError)
        onProgress(
            ProceduralArrayCreateProgress(
                createdCount = result.createdLocalIds.size,
                totalCount = total,
                phase = if (result.succeeded) ProceduralArrayCreatePhase.COMPLETED else ProceduralArrayCreatePhase.FAILED,
                createdLocalIds = result.createdLocalIds,
            ),
        )
        return result
    }

    override fun editObjectTransform(
        localId: Long,
        position: Vec3?,
        rotation: Quat?,
        scale: Vec3?,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        val kind = when {
            scale != null -> OfflineSceneEditKind.SCALE
            rotation != null && position == null -> OfflineSceneEditKind.ROTATION
            else -> OfflineSceneEditKind.POSITION
        }
        return state.commitMutation(
            kind = kind,
            affectedLocalIds = listOf(localId),
        ) {
            scene.updateObjectLocal(localId) { obj ->
                obj.copy(
                    position = position?.let { state.clampPositionForPrim(obj, it) } ?: obj.position,
                    rotation = rotation ?: obj.rotation,
                    scale = scale ?: obj.scale,
                )
            }
        }
    }

    override fun editObjectTransformsBatch(
        updates: List<BuildTransformUpdate>,
        label: String?,
        onError: (String) -> Unit,
    ): Boolean {
        if (updates.isEmpty()) return false
        val affectedIds = updates.map { it.localId }.filter { scene.get(it) != null }
        if (affectedIds.isEmpty()) return false
        if (rejectIfAnyLocked(affectedIds, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.ALIGN,
            affectedLocalIds = affectedIds,
            label = label,
        ) {
            for (u in updates) {
                if (scene.get(u.localId) == null) continue
                scene.updateObjectLocal(u.localId) { obj ->
                    obj.copy(
                        position = u.position?.let { state.clampPositionForPrim(obj, it) } ?: obj.position,
                        rotation = u.rotation ?: obj.rotation,
                        scale = u.scale ?: obj.scale,
                    )
                }
            }
        }
    }

    override fun applyAlign(
        selectedLocalIds: List<Long>,
        mode: AlignMode,
        axis: AlignAxis,
        edge: AlignEdge,
        anchorToLastRoot: Boolean,
        label: String,
        onError: (String) -> Unit,
    ): AlignResult {
        val result = PrimAlignSolver.solve(
            scene = scene,
            selectedLocalIds = selectedLocalIds,
            mode = mode,
            axis = axis,
            edge = edge,
            anchorToLastRoot = anchorToLastRoot,
            isMovable = ::isObjectMovable,
        )
        if (result.moves.isNotEmpty()) {
            val updates = result.moves.map { move ->
                BuildTransformUpdate(localId = move.localId, position = move.targetPosition)
            }
            val _ = editObjectTransformsBatch(updates = updates, label = label, onError = onError)
        }
        return result
    }

    override fun applyGeometrySnapAlign(
        root: SimObject,
        sourceTarget: GeometrySnapTarget,
        destinationTarget: GeometrySnapTarget,
        faceNormalMode: FaceNormalAlignMode,
        label: String,
        onError: (String) -> Unit,
    ): GeometrySnapAlignMove? {
        if (rejectIfLocked(root.localId, onError)) return null
        val move = PrimAlignSolver.solveGeometrySnapAlign(
            root = root,
            sourceTarget = sourceTarget,
            destinationTarget = destinationTarget,
            faceNormalMode = faceNormalMode,
            isMovable = ::isObjectMovable,
        ) ?: return null
        val applied = state.commitMutation(
            kind = OfflineSceneEditKind.ALIGN,
            affectedLocalIds = listOf(move.localId),
            label = label,
        ) {
            scene.updateObjectLocal(move.localId) { obj ->
                obj.copy(
                    position = move.targetPosition,
                    rotation = move.targetRotation,
                )
            }
        }
        return if (applied || (move.targetPosition == move.previousPosition && move.targetRotation == move.previousRotation)) {
            move
        } else {
            null
        }
    }

    override fun updateObjectShape(
        localId: Long,
        params: PrimParams,
        onError: (String) -> Unit,
    ): Boolean {
        val existing = scene.get(localId) ?: return false
        if (existing.sculpt?.kind == SculptKind.MESH || PCode.isFoliage(existing.pcode)) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.PRIM_PARAMS,
            affectedLocalIds = listOf(localId),
        ) {
            scene.updateObjectLocal(localId) { it.copy(params = params) }
        }
    }

    override fun updateObjectSculpt(
        localId: Long,
        sculpt: SculptInfo?,
        onError: (String) -> Unit,
    ): Boolean {
        val existing = scene.get(localId) ?: return false
        if (existing.sculpt?.kind == SculptKind.MESH || sculpt?.kind == SculptKind.MESH || PCode.isFoliage(existing.pcode)) return false
        if (rejectIfLocked(localId, onError)) return false
        val active = sculpt?.takeIf {
            it.kind == SculptKind.SCULPT &&
                (it.assetId.mostSignificantBits != 0L || it.assetId.leastSignificantBits != 0L)
        }
        return state.commitMutation(
            kind = OfflineSceneEditKind.PRIM_PARAMS,
            affectedLocalIds = listOf(localId),
        ) {
            scene.updateObjectLocal(localId) { it.copy(sculpt = active) }
        }
    }

    override fun updateObjectTextureEntry(
        localId: Long,
        textureEntry: TextureEntry,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.TEXTURE,
            affectedLocalIds = listOf(localId),
        ) {
            scene.updateObjectLocal(localId) { it.copy(textures = textureEntry) }
        }
    }

    override fun applyPlanarTextureAlign(
        selectedLocalIds: List<Long>,
        faceIndex: Int,
        forcePlanarOnTargets: Boolean,
        onError: (String) -> Unit,
    ): PlanarAlignResult {
        val result = PlanarTextureAlignSolver.solve(
            scene = scene,
            selectedLocalIds = selectedLocalIds,
            faceIndex = faceIndex,
            forcePlanarOnTargets = forcePlanarOnTargets,
        )
        val unlockedUpdates = result.updates.filterNot { state.isPrimLocked(it.localId) }
        if (unlockedUpdates.size < result.updates.size && unlockedUpdates.isEmpty()) {
            onError(formatError(OfflineBuildError.LockedObject))
            return result.copy(updates = emptyList())
        }
        if (unlockedUpdates.isNotEmpty()) {
            val affectedIds = unlockedUpdates.map { it.localId }
            val _ = state.commitMutation(
                kind = OfflineSceneEditKind.TEXTURE,
                affectedLocalIds = affectedIds,
                label = "Align Planar Faces",
            ) {
                for (update in unlockedUpdates) {
                    scene.updateObjectLocal(update.localId) { it.copy(textures = update.updatedTextureEntry) }
                }
            }
        }
        return if (unlockedUpdates.size == result.updates.size) {
            result
        } else {
            result.copy(updates = unlockedUpdates)
        }
    }

    override suspend fun commitLegacyMaterialEdit(
        localId: Long,
        faceIndices: Collection<Int>,
        material: LegacyMaterial?,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        val validFaces = faceIndices.filter { it >= 0 }.distinct()
        if (validFaces.isEmpty()) return false
        val alreadyMatches = validFaces.all { face ->
            scene.localLegacyMaterialsFor(localId)?.get(face) == material
        }
        if (alreadyMatches) return true
        return state.commitMutation(
            kind = OfflineSceneEditKind.LEGACY_MATERIAL,
            affectedLocalIds = listOf(localId),
            label = "Legacy Material",
        ) {
            for (face in validFaces) {
                scene.setLocalLegacyMaterial(localId, face, material)
            }
        }
    }

    override suspend fun applyBaseMaterial(
        localId: Long,
        objectId: UUID,
        faceIndices: Collection<Int>,
        materialId: UUID,
        onError: (String) -> Unit,
    ): Boolean {
        val obj = scene.get(localId) ?: return false
        if (rejectIfLocked(localId, onError)) return false
        if (LocalTextureRegistry.isLocalTextureId(materialId)) {
            onError(formatError(OfflineBuildError.LocalTextureBaseMaterial))
            return false
        }
        val validFaces = faceIndices.filter { it >= 0 }.distinct()
        if (validFaces.isEmpty()) return false
        val maxFace = validFaces.max()
        val nilUuid = UUID(0L, 0L)
        return state.commitMutation(
            kind = OfflineSceneEditKind.PBR,
            affectedLocalIds = listOf(localId),
            label = "Base PBR Material",
        ) {
            val currentList = obj.materialIds.toMutableList()
            while (currentList.size <= maxFace) {
                val _ = currentList.add(nilUuid)
            }
            for (face in validFaces) {
                currentList[face] = materialId
                if (materialId == nilUuid) {
                    scene.setLocalFaceOverride(localId, face, null)
                }
            }
            scene.updateObjectLocal(localId) { it.copy(materialIds = currentList) }
        }
    }

    override suspend fun commitFacesMaterialEdit(
        localId: Long,
        objectId: UUID,
        faceIndices: Collection<Int>,
        material: GltfMaterial,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        val validFaces = faceIndices.filter { it >= 0 }.distinct()
        if (validFaces.isEmpty()) return false
        val override = material.toMaterialOverride()
        return state.commitMutation(
            kind = OfflineSceneEditKind.PBR,
            affectedLocalIds = listOf(localId),
            label = "PBR Material Override",
        ) {
            for (face in validFaces) {
                scene.setLocalFaceOverride(localId, face, override)
            }
        }
    }

    override suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
        onError: (String) -> Unit,
    ): Result<Unit> {
        val obj = scene.get(localId)
            ?: return Result.failure(IllegalArgumentException("Object #$localId not found"))
        if (rejectIfLocked(localId, onError)) {
            return Result.failure(IllegalStateException(formatError(OfflineBuildError.LockedObject)))
        }
        val validFaces = faceIndices.filter { it >= 0 }.distinct()
        if (validFaces.isEmpty()) {
            return Result.failure(IllegalArgumentException("No faces selected"))
        }
        val maxFace = validFaces.max()
        val _ = state.commitMutation(
            kind = OfflineSceneEditKind.MEDIA,
            affectedLocalIds = listOf(localId),
            label = if (entry == null) "Clear Media" else "Update Media",
        ) {
            val entries = obj.mediaEntries.toMutableList()
            while (entries.size <= maxFace) {
                val _ = entries.add(null)
            }
            for (face in validFaces) {
                entries[face] = entry
            }
            scene.updateObjectLocal(localId) { it.copy(mediaEntries = entries) }
        }
        return Result.success(Unit)
    }

    override fun updateObjectLight(
        localId: Long,
        light: LightParams?,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.FEATURES,
            affectedLocalIds = listOf(localId),
            label = "Point Light",
        ) {
            scene.updateObjectLocal(localId) { it.copy(light = light) }
        }
    }

    override fun updateObjectParticles(
        localId: Long,
        particles: ParticleParams?,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.FEATURES,
            affectedLocalIds = listOf(localId),
            label = "Particles",
        ) {
            scene.updateObjectLocal(localId) { it.copy(particles = particles) }
        }
    }

    override fun updateObjectLightImage(
        localId: Long,
        lightImage: LightImageParams?,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.FEATURES,
            affectedLocalIds = listOf(localId),
            label = "Projector Light",
        ) {
            scene.updateObjectLocal(localId) { it.copy(lightImage = lightImage) }
        }
    }

    override fun updateObjectFlexible(
        localId: Long,
        flexible: FlexibleParams?,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.FEATURES,
            affectedLocalIds = listOf(localId),
            label = "Flexible Path",
        ) {
            scene.updateObjectLocal(localId) {
                it.copy(
                    hasFlexible = flexible != null,
                    flexible = flexible,
                )
            }
        }
    }

    override suspend fun requestObjectPhysicsData(objectId: UUID): ObjectPhysicsData? {
        val obj = scene.snapshot().firstOrNull { it.fullId == objectId } ?: return null
        return obj.physicsData ?: ObjectPhysicsData()
    }

    override fun updateObjectPhysics(
        localId: Long,
        data: ObjectPhysicsData,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.FEATURES,
            affectedLocalIds = listOf(localId),
            label = "Physics",
        ) {
            scene.updateObjectLocal(localId) { it.copy(physicsData = data) }
        }
    }

    override fun updateObjectReflectionProbe(
        localId: Long,
        probe: ReflectionProbeParams?,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.FEATURES,
            affectedLocalIds = listOf(localId),
            label = "Reflection Probe",
        ) {
            scene.updateObjectLocal(localId) { it.copy(reflectionProbe = probe) }
        }
    }

    override fun updateObjectAnimesh(
        localId: Long,
        enabled: Boolean,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.FEATURES,
            affectedLocalIds = listOf(localId),
            label = "Animesh",
        ) {
            scene.updateObjectLocal(localId) { it.copy(isAnimesh = enabled) }
        }
    }

    override fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.OBJECT_FLAGS,
            affectedLocalIds = listOf(localId),
        ) {
            scene.updateObjectLocal(localId) { obj ->
                var flags = obj.updateFlags
                flags = if (usePhysics) (flags or 0x00000001L) else (flags and 0x00000001L.inv())
                flags = if (isTemporary) (flags or 0x00000010L) else (flags and 0x00000010L.inv())
                flags = if (isPhantom) (flags or 0x00000400L) else (flags and 0x00000400L.inv())
                flags = if (castShadows) (flags or 0x00800000L) else (flags and 0x00800000L.inv())
                obj.copy(updateFlags = flags)
            }
        }
    }

    override fun updateObjectClickAction(
        localId: Long,
        clickAction: Int,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.OBJECT_FLAGS,
            affectedLocalIds = listOf(localId),
            label = "Click Action",
        ) {
            scene.updateObjectLocal(localId) { it.copy(clickAction = clickAction) }
        }
    }

    override fun updateObjectMaterial(
        localId: Long,
        material: Int,
        onError: (String) -> Unit,
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        val normalized = material and PhysicalMaterial.MASK
        return state.commitMutation(
            kind = OfflineSceneEditKind.FEATURES,
            affectedLocalIds = listOf(localId),
            label = "Physical Material",
        ) {
            scene.updateObjectLocal(localId) { it.copy(physicalMaterial = normalized) }
        }
    }

    override fun updateObjectSale(
        localId: Long,
        saleType: Int,
        salePrice: Int,
        onError: (String) -> Unit,
    ): Boolean {
        val info = state.inspectInfoFor(localId) ?: return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.OBJECT_SALE,
            affectedLocalIds = listOf(localId),
        ) {
            state.setInspectInfoInternal(
                localId,
                info.copy(saleType = saleType, salePrice = salePrice.coerceAtLeast(0)),
            )
        }
    }

    override fun renameObject(
        localId: Long,
        name: String,
        description: String,
        onError: (String) -> Unit,
    ): Boolean {
        val info = state.inspectInfoFor(localId) ?: return false
        if (rejectIfLocked(localId, onError)) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.METADATA,
            affectedLocalIds = listOf(localId),
            label = "Rename Object",
        ) {
            state.setInspectInfoInternal(
                localId,
                info.copy(name = name, description = description),
            )
        }
    }

    override fun setObjectPermissionMask(
        localId: Long,
        field: Int,
        newMask: Long,
        previousMask: Long,
        onError: (String) -> Unit,
    ): Boolean {
        val info = state.inspectInfoFor(localId) ?: return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.PERMISSIONS,
            affectedLocalIds = listOf(localId),
        ) {
            val updated = when (field) {
                ObjectPermissionsLogic.FIELD_OWNER -> info.copy(ownerMask = newMask)
                ObjectPermissionsLogic.FIELD_GROUP -> info.copy(groupMask = newMask)
                ObjectPermissionsLogic.FIELD_EVERYONE -> info.copy(everyoneMask = newMask)
                ObjectPermissionsLogic.FIELD_NEXT_OWNER -> info.copy(nextOwnerMask = newMask)
                else -> info
            }
            state.setInspectInfoInternal(localId, updated)
        }
    }

    override fun setObjectGroup(
        localId: Long,
        groupId: UUID,
        onError: (String) -> Unit,
    ): Boolean {
        onError(formatError(OfflineBuildError.GroupDeedUnsupported))
        return false
    }

    override fun deedObjectToGroup(
        localId: Long,
        groupId: UUID,
        onError: (String) -> Unit,
    ): Boolean {
        onError(formatError(OfflineBuildError.GroupDeedUnsupported))
        return false
    }

    override fun requestTaskInventory(
        localId: Long,
        onError: (String) -> Unit,
    ): Boolean {
        onError(formatError(OfflineBuildError.SimulatorOnly))
        return false
    }

    override fun createTaskScript(
        localId: Long,
        name: String,
        onError: (String) -> Unit,
    ): Boolean {
        val obj = scene.get(localId) ?: return false
        if (rejectIfLocked(localId, onError)) return false
        val parentUuid = obj.fullId ?: UUID(0L, localId)
        val existing = state.taskInventoryFor(localId)
        val assetId = UUID.randomUUID()
        val scriptDefaults = state.defaultCreationPermissions.scripts.sanitized()
        val item = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = parentUuid,
            assetId = assetId,
            name = name.ifBlank { "New Script" },
            description = "Staged offline script",
            assetType = 10,
            invType = 10,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = scriptDefaults.nextOwnerMask,
            baseMask = InventoryPermissions.PERM_ALL,
            groupMask = scriptDefaults.groupMask,
            everyoneMask = scriptDefaults.everyoneMask,
        )
        return state.commitMutation(
            kind = OfflineSceneEditKind.CONTENTS,
            affectedLocalIds = listOf(localId),
            label = "Stage Script",
        ) {
            state.setTaskInventoryInternal(localId, existing + item)
            state.setTaskAssetTextInternal(assetId, DEFAULT_OFFLINE_LSL_SOURCE)
        }
    }

    override suspend fun deployTaskScript(
        localId: Long,
        objectId: UUID?,
        name: String,
        source: String,
        particles: ParticleParams?,
        onError: (String) -> Unit,
    ): ParticleScriptDeployResult {
        val obj = scene.get(localId)
        if (obj == null) {
            val msg = "Selected prim is no longer available."
            onError(msg)
            return ParticleScriptDeployResult(success = false, errorMessage = msg)
        }
        var capturedError: String? = null
        if (
            rejectIfLocked(localId) { err ->
                capturedError = err
                onError(err)
            }
        ) {
            return ParticleScriptDeployResult(success = false, errorMessage = capturedError)
        }
        val parentUuid = obj.fullId ?: UUID(0L, localId)
        val existing = state.taskInventoryFor(localId)
        val assetId = UUID.randomUUID()
        val scriptDefaults = state.defaultCreationPermissions.scripts.sanitized()
        val item = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = parentUuid,
            assetId = assetId,
            name = name.ifBlank { "New Script" },
            description = "Staged offline script",
            assetType = 10,
            invType = 10,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = scriptDefaults.nextOwnerMask,
            baseMask = InventoryPermissions.PERM_ALL,
            groupMask = scriptDefaults.groupMask,
            everyoneMask = scriptDefaults.everyoneMask,
        )
        val committed = state.commitMutation(
            kind = OfflineSceneEditKind.CONTENTS,
            affectedLocalIds = listOf(localId),
            label = "Deploy Script",
        ) {
            if (particles != null) {
                scene.updateObjectLocal(localId) { it.copy(particles = particles) }
            }
            state.setTaskInventoryInternal(localId, existing + item)
            state.setTaskAssetTextInternal(assetId, source)
        }
        return if (committed) {
            _taskScriptContentRevision.value += 1L
            ParticleScriptDeployResult(success = true, deployedItem = item)
        } else {
            val msg = "Could not deploy script."
            onError(msg)
            ParticleScriptDeployResult(success = false, errorMessage = msg)
        }
    }

    private val _taskScriptContentRevision = MutableStateFlow(0L)
    override val taskScriptContentRevision: StateFlow<Long> = _taskScriptContentRevision

    override suspend fun readTaskScriptSource(item: TaskInventoryItem): String? = if (item.isScript) taskScriptSourceFor(item) else null

    override suspend fun updateExistingTaskScript(
        localId: Long,
        objectId: UUID?,
        itemId: UUID,
        source: String,
        onError: (String) -> Unit,
    ): ParticleScriptDeployResult {
        var capturedError: String? = null
        val saved = updateTaskScriptSource(
            localId = localId,
            itemId = itemId,
            source = source,
            onError = { err ->
                capturedError = err
                onError(err)
            },
        )
        return if (saved) {
            val updatedItem = state.taskInventoryFor(localId).firstOrNull { it.itemId == itemId }
            ParticleScriptDeployResult(success = true, deployedItem = updatedItem)
        } else {
            val msg = capturedError ?: "Could not update script."
            ParticleScriptDeployResult(success = false, errorMessage = msg)
        }
    }

    override fun createTaskNotecard(
        localId: Long,
        name: String,
        onError: (String) -> Unit,
    ): Boolean {
        val obj = scene.get(localId) ?: return false
        if (rejectIfLocked(localId, onError)) return false
        val parentUuid = obj.fullId ?: UUID(0L, localId)
        val existing = state.taskInventoryFor(localId)
        val assetId = UUID.randomUUID()
        val notecardDefaults = state.defaultCreationPermissions.notecards.sanitized()
        val item = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = parentUuid,
            assetId = assetId,
            name = name.ifBlank { "New Note" },
            description = "Staged offline notecard",
            assetType = 7,
            invType = 7,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = notecardDefaults.nextOwnerMask,
            baseMask = InventoryPermissions.PERM_ALL,
            groupMask = notecardDefaults.groupMask,
            everyoneMask = notecardDefaults.everyoneMask,
        )
        return state.commitMutation(
            kind = OfflineSceneEditKind.CONTENTS,
            affectedLocalIds = listOf(localId),
            label = "Stage Notecard",
        ) {
            state.setTaskInventoryInternal(localId, existing + item)
            state.setTaskAssetTextInternal(assetId, "")
        }
    }

    /** Returns the stored UTF-8 LSL source for [item], falling back to [DEFAULT_OFFLINE_LSL_SOURCE]. */
    fun taskScriptSourceFor(item: TaskInventoryItem): String = state.taskAssetTextFor(item.assetId) ?: DEFAULT_OFFLINE_LSL_SOURCE

    /** Returns the stored UTF-8 text payload for notecard [item], or empty string if absent. */
    fun taskNotecardBodyFor(item: TaskInventoryItem): String = state.taskAssetTextFor(item.assetId).orEmpty()

    /**
     * Updates the staged UTF-8 LSL source text for [itemId] on prim [localId], recording a
     * reversible `CONTENTS` history entry. Rejects edits when the prim is locked.
     */
    fun updateTaskScriptSource(
        localId: Long,
        itemId: UUID,
        source: String,
        onError: (String) -> Unit = {},
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        val existing = state.taskInventoryFor(localId)
        val targetIndex = existing.indexOfFirst { it.itemId == itemId && it.isScript }
        if (targetIndex < 0) return false
        val target = existing[targetIndex]
        val existingAssetId = target.assetId
        if (existingAssetId != null && state.taskAssetTextFor(existingAssetId) == source) {
            return true
        }
        val needsNewAssetId = existingAssetId == null ||
            state.isTaskAssetShared(
                assetId = existingAssetId,
                excludingLocalId = localId,
                excludingItemId = itemId,
            )
        val resolvedAssetId = if (needsNewAssetId) UUID.randomUUID() else existingAssetId
        return state.commitMutation(
            kind = OfflineSceneEditKind.CONTENTS,
            affectedLocalIds = listOf(localId),
            label = "Edit Script",
        ) {
            if (needsNewAssetId) {
                val updatedItems = existing.toMutableList()
                updatedItems[targetIndex] = target.copy(assetId = resolvedAssetId)
                state.setTaskInventoryInternal(localId, updatedItems)
            }
            state.setTaskAssetTextInternal(resolvedAssetId, source)
        }.also { committed ->
            if (committed) {
                _taskScriptContentRevision.value += 1L
            }
        }
    }

    /**
     * Updates the staged UTF-8 notecard body text for [itemId] on prim [localId], enforcing
     * [NotecardParser.MAX_NOTECARD_BODY_BYTES] and recording a reversible `CONTENTS` history
     * entry. Rejects edits when the prim is locked.
     */
    fun updateTaskNotecardBody(
        localId: Long,
        itemId: UUID,
        body: String,
        onError: (String) -> Unit = {},
    ): Boolean {
        if (scene.get(localId) == null) return false
        if (rejectIfLocked(localId, onError)) return false
        val byteCount = NotecardParser.utf8ByteCount(body)
        if (byteCount > NotecardParser.MAX_NOTECARD_BODY_BYTES) {
            onError(formatError(OfflineBuildError.NotecardBodyTooLarge(byteCount = byteCount)))
            return false
        }
        val existing = state.taskInventoryFor(localId)
        val targetIndex = existing.indexOfFirst { it.itemId == itemId && it.isNotecard }
        if (targetIndex < 0) return false
        val target = existing[targetIndex]
        val existingAssetId = target.assetId
        if (existingAssetId != null && state.taskAssetTextFor(existingAssetId) == body) {
            return true
        }
        val needsNewAssetId = existingAssetId == null ||
            state.isTaskAssetShared(
                assetId = existingAssetId,
                excludingLocalId = localId,
                excludingItemId = itemId,
            )
        val resolvedAssetId = if (needsNewAssetId) UUID.randomUUID() else existingAssetId
        return state.commitMutation(
            kind = OfflineSceneEditKind.CONTENTS,
            affectedLocalIds = listOf(localId),
            label = "Edit Notecard",
        ) {
            if (needsNewAssetId) {
                val updatedItems = existing.toMutableList()
                updatedItems[targetIndex] = target.copy(assetId = resolvedAssetId)
                state.setTaskInventoryInternal(localId, updatedItems)
            }
            state.setTaskAssetTextInternal(resolvedAssetId, body)
        }
    }

    override fun removeTaskInventoryItem(
        localId: Long,
        objectId: UUID,
        itemId: UUID,
        onError: (String) -> Unit,
    ): Boolean {
        if (rejectIfLocked(localId, onError)) return false
        val existing = state.taskInventoryFor(localId)
        val filtered = existing.filterNot { it.itemId == itemId }
        if (filtered.size == existing.size) return false
        return state.commitMutation(
            kind = OfflineSceneEditKind.CONTENTS,
            affectedLocalIds = listOf(localId),
            label = "Remove Staged Item",
        ) {
            state.setTaskInventoryInternal(localId, filtered)
        }
    }

    override fun setScriptRunning(
        objectId: UUID,
        itemId: UUID,
        running: Boolean,
        onError: (String) -> Unit,
    ): Boolean {
        onError(formatError(OfflineBuildError.ScriptExecutionUnsupported))
        return false
    }

    override fun resetScript(
        objectId: UUID,
        itemId: UUID,
        onError: (String) -> Unit,
    ): Boolean {
        onError(formatError(OfflineBuildError.ScriptExecutionUnsupported))
        return false
    }

    override fun copyInventoryToTask(
        localId: Long,
        item: InventoryItem,
        onError: (String) -> Unit,
    ): Boolean {
        onError(formatError(OfflineBuildError.SimulatorOnly))
        return false
    }

    override fun updateTaskInventoryItemPermissions(
        localId: Long,
        objectId: UUID,
        item: TaskInventoryItem,
        desiredNextOwnerMask: Long,
        onError: (String) -> Unit,
    ): Boolean {
        onError(formatError(OfflineBuildError.SimulatorOnly))
        return false
    }

    override suspend fun bulkUpdateTaskInventoryPermissions(
        selectedLocalId: Long,
        includeLinkset: Boolean,
        assetTypes: Set<Int>,
        desiredNextOwnerMask: Long,
        shareWithGroup: Boolean,
        allowEveryoneCopy: Boolean,
        onProgress: (BulkContentPermissionsProgress) -> Unit,
        onError: (String) -> Unit,
    ): BulkContentPermissionsResult? {
        onError(formatError(OfflineBuildError.SimulatorOnly))
        return null
    }

    companion object {
        const val OFFLINE_SIMULATOR_ONLY_MESSAGE: String =
            "Requires a live simulator connection"
        const val OFFLINE_GROUP_DEED_UNSUPPORTED_MESSAGE: String =
            "Group assignment and deeding require a live simulator connection"
        const val OFFLINE_SCRIPT_EXECUTION_UNSUPPORTED_MESSAGE: String =
            "Script execution, reset, and recompilation require a live simulator connection"
        const val OFFLINE_LOCKED_OBJECT_MESSAGE: String =
            "Object is locked. Unlock it in the Permissions tab before editing."
        const val OFFLINE_LOCAL_TEXTURE_BASE_MATERIAL_MESSAGE: String =
            "Local image textures cannot be assigned as a PBR base material. Use Blank Material or a glTF material UUID."
        const val DEFAULT_OFFLINE_LSL_SOURCE: String =
            "// New LSL Script\ndefault\n{\n    state_entry()\n    {\n        llSay(0, \"Hello, Avatar!\");\n    }\n}\n"

        fun formatDefaultError(error: OfflineBuildError): String = when (error) {
            OfflineBuildError.SimulatorOnly -> OFFLINE_SIMULATOR_ONLY_MESSAGE

            OfflineBuildError.GroupDeedUnsupported -> OFFLINE_GROUP_DEED_UNSUPPORTED_MESSAGE

            OfflineBuildError.ScriptExecutionUnsupported -> OFFLINE_SCRIPT_EXECUTION_UNSUPPORTED_MESSAGE

            OfflineBuildError.LockedObject -> OFFLINE_LOCKED_OBJECT_MESSAGE

            OfflineBuildError.LocalTextureBaseMaterial -> OFFLINE_LOCAL_TEXTURE_BASE_MATERIAL_MESSAGE

            is OfflineBuildError.MaxPrimsExceeded ->
                "Duplicating ${error.primCount} prim(s) would exceed the ${error.maxPrims}-prim offline scene limit."

            is OfflineBuildError.LinksetTooManyPrims ->
                "Cannot link ${error.primCount} prims: Second Life linksets cannot exceed ${error.maxPrims} prims."

            is OfflineBuildError.LinksetSpanExceeded -> {
                val spanLabel = error.spanMeters?.takeIf { it.isFinite() }?.let { LocaleFormatters.formatMeters(it) }
                    ?: "non-finite distance"
                "Cannot link prims: linkset span ($spanLabel) exceeds the ${error.maxDistanceMeters} m Second Life limit."
            }

            is OfflineBuildError.NotecardBodyTooLarge ->
                "Notecard body is ${error.byteCount} bytes, exceeding the ${error.maxBytes}-byte limit."
        }

        fun maxPrimsExceededMessage(primCount: Int): String = formatDefaultError(OfflineBuildError.MaxPrimsExceeded(primCount = primCount))

        fun GltfMaterial.toMaterialOverride(): MaterialOverride {
            val overrideTextures = WIRE_OVERRIDE_TEXTURE_SLOTS.map { slot ->
                textures[slot]
            }
            val overrideTransforms = LinkedHashMap<TextureSlot, TextureTransformOverride>()
            for (slot in WIRE_OVERRIDE_TEXTURE_SLOTS) {
                val xform = transforms[slot] ?: continue
                overrideTransforms[slot] = TextureTransformOverride(
                    offsetU = xform.offsetU,
                    offsetV = xform.offsetV,
                    scaleU = xform.scaleU,
                    scaleV = xform.scaleV,
                    rotation = xform.rotation,
                )
            }
            return MaterialOverride(
                baseColor = baseColor.copyOf(),
                emissive = emissive.copyOf(),
                metallicFactor = metallicFactor,
                roughnessFactor = roughnessFactor,
                alphaMode = alphaMode,
                alphaCutoff = alphaCutoff,
                doubleSided = doubleSided,
                textures = overrideTextures,
                transforms = overrideTransforms,
                ior = ior,
                specularFactor = specularFactor,
                specularColorFactor = specularColorFactor.copyOf(),
            )
        }
    }
}
