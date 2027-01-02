package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.duplicateObjects
import app.linkpoint.core.duplicateObjectsOnRay
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.BulkContentPermissionsResult
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PathfindingLinkset
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.model.PathfindingWalkability
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Messages
import app.linkpoint.core.rezFoliage
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.AlignResult
import app.linkpoint.core.scene.FaceNormalAlignMode
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GeometrySnapAlignMove
import app.linkpoint.core.scene.GeometrySnapTarget
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PlanarAlignResult
import app.linkpoint.core.scene.PlanarTextureAlignSolver
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.RezzedPrimCorrelator
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.ViewerSessionStudioPlanAdapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Live simulator [BuildMutationBackend] backed by [ViewerSession].
 *
 * Centralizes all [runConnectedSessionAction] and [ViewerSession.isConnected] guards so that
 * Build Studio tab composables never depend directly on [ViewerSession].
 */
class LiveSessionBuildBackend(
    private val session: ViewerSession,
    override val disconnectedMessage: String = DEFAULT_DISCONNECTED_MESSAGE,
    private val legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    private val taskPermissionError: (IllegalArgumentException) -> String = { DEFAULT_TASK_PERMISSION_ERROR_MESSAGE },
    private val formatPathfindingError: ((Throwable) -> String)? = null,
    private val formatScriptDeployError: ((Throwable) -> String)? = null,
    private val scriptDeployMissingPrimMessage: String = DEFAULT_SCRIPT_DEPLOY_MISSING_PRIM_MESSAGE,
    private val scriptDeployInventoryTimeoutMessage: String = DEFAULT_SCRIPT_DEPLOY_INVENTORY_TIMEOUT_MESSAGE,
    private val scriptDeployCompileFailedMessage: String = DEFAULT_SCRIPT_DEPLOY_COMPILE_FAILED_MESSAGE,
    private val scriptDeployFailedMessage: String = DEFAULT_SCRIPT_DEPLOY_FAILED_MESSAGE,
) : BuildMutationBackend {

    override val scene: SceneStore
        get() = session.scene

    override val isLiveSession: Boolean = true

    override val canMutate: Boolean
        get() = session.isConnected()

    override val supportsLiveScriptExecution: Boolean = true

    override val supportsGroupDeed: Boolean = true

    override val supportsServerLandImpact: Boolean = true

    override val supportsServerInventory: Boolean = true

    override val selfId: UUID?
        get() = session.selfId

    override val activeGroupId: UUID?
        get() = session.activeGroupId.value

    override fun inspectInfoFor(localId: Long): ObjectInspectInfo? {
        val fullId = session.scene.get(localId)?.fullId ?: return null
        return session.objectProperties.value[fullId]
    }

    override fun taskInventoryFor(localId: Long): List<TaskInventoryItem> {
        val fullId = session.scene.get(localId)?.fullId ?: return emptyList()
        return session.taskInventories.value[fullId].orEmpty()
    }

    override fun isObjectMovable(obj: SimObject): Boolean {
        val info = obj.fullId?.let { session.objectProperties.value[it] }
        if (ObjectPermissionsLogic.isObjectLocked(info?.ownerMask ?: 0L)) {
            return false
        }
        return ObjectPermissionsLogic.canModifyObject(
            info,
            session.selfId,
            session.activeGroupId.value,
        )
    }

    override fun rezPrim(
        preset: PrimPreset,
        onError: (String) -> Unit,
    ): Boolean {
        var rezzed = false
        val executed = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            rezzed = session.rezPrim(preset)
        }
        return executed && rezzed
    }

    override fun rezPlatform(
        widthMeters: Float,
        onError: (String) -> Unit,
    ): Boolean {
        var rezzed = false
        val executed = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            rezzed = session.rezPlatform(widthMeters) != null
        }
        return executed && rezzed
    }

    override fun rezFoliage(
        pcode: Int,
        speciesId: Int?,
        onError: (String) -> Unit,
    ): Boolean {
        var rezzed = false
        val executed = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            rezzed = session.rezFoliage(pcode = pcode, speciesId = speciesId)
        }
        return executed && rezzed
    }

    override fun duplicateObject(
        localId: Long,
        onError: (String) -> Unit,
    ): Boolean = duplicateObjects(listOf(localId), onError)

    override fun duplicateObjects(
        localIds: List<Long>,
        onError: (String) -> Unit,
    ): Boolean {
        val distinct = localIds.distinct().take(255)
        if (distinct.isEmpty()) return false
        var duplicated = false
        val executed = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            duplicated = session.duplicateObjects(distinct)
        }
        return executed && duplicated
    }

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
    ): Boolean {
        val distinct = localIds.distinct().take(255)
        if (distinct.isEmpty()) return false
        var duplicated = false
        val executed = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            duplicated = session.duplicateObjectsOnRay(
                localIds = distinct,
                rayStart = rayStart,
                rayEnd = rayEnd,
                rayTargetId = rayTargetId ?: UUID(0, 0),
                bypassRaycast = bypassRaycast,
                rayEndIsIntersection = rayEndIsIntersection,
                copyCenters = copyCenters,
                copyRotates = copyRotates,
                dupFlags = dupFlags,
            )
        }
        return executed && duplicated
    }

    override fun deleteObject(
        localId: Long,
        onError: (String) -> Unit,
    ): Boolean {
        var deleted = false
        val executed = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            deleted = session.deleteObject(localId)
        }
        return executed && deleted
    }

    override fun linkObjects(
        localIds: List<Long>,
        onError: (String) -> Unit,
    ): Boolean {
        val distinct = localIds.distinct()
        if (distinct.size < 2) return false
        // In Second Life, the last selected object becomes the linkset root; ObjectLink expects root first.
        val ordered = listOf(distinct.last()) + distinct.dropLast(1)
        return runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            session.linkObjects(ordered)
        }
    }

    override fun delinkObjects(
        localIds: List<Long>,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.delinkObjects(localIds)
    }

    override suspend fun createProceduralArray(
        request: ProceduralArrayCreateRequest,
        onProgress: (ProceduralArrayCreateProgress) -> Unit,
        onError: (String) -> Unit,
    ): ProceduralArrayCreateResult {
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return ProceduralArrayCreateResult(
                createdLocalIds = emptyList(),
                errorMessage = disconnectedMessage,
            )
        }
        if (!session.rlva.canRez()) {
            onError(DEFAULT_RLVA_REZ_RESTRICTED_MESSAGE)
            return ProceduralArrayCreateResult(
                createdLocalIds = emptyList(),
                errorMessage = DEFAULT_RLVA_REZ_RESTRICTED_MESSAGE,
            )
        }
        val instances = request.instances
        if (instances.isEmpty()) {
            return ProceduralArrayCreateResult(createdLocalIds = emptyList())
        }
        val sourceObj = request.sourceLocalId?.let { session.scene.get(it) }?.takeIf { !it.isAvatar }
        if (sourceObj != null && !isObjectMovable(sourceObj)) {
            val msg = "Source object is locked or cannot be modified."
            onError(msg)
            return ProceduralArrayCreateResult(createdLocalIds = emptyList(), errorMessage = msg)
        }

        val rezSession = ViewerSessionStudioPlanAdapter(session = session)
        val correlator = RezzedPrimCorrelator(session = rezSession)
        val createdIds = ArrayList<Long>(instances.size)
        val total = instances.size
        val rezPreset = sourceObj?.let { inferPrimPresetForLiveArray(it.params) } ?: request.preset

        for (instance in instances) {
            currentCoroutineContext().ensureActive()
            if (!session.isConnected()) {
                onError(disconnectedMessage)
                onProgress(
                    ProceduralArrayCreateProgress(
                        createdCount = createdIds.size,
                        totalCount = total,
                        phase = ProceduralArrayCreatePhase.FAILED,
                        createdLocalIds = createdIds.toList(),
                    ),
                )
                return ProceduralArrayCreateResult(
                    createdLocalIds = createdIds,
                    errorMessage = disconnectedMessage,
                )
            }
            val knownIds = session.scene.snapshot().mapTo(HashSet()) { it.localId }
            val rezTarget = correlator.rezPrim(preset = rezPreset, addFlags = SimObject.FLAGS_CREATE_SELECTED)
            if (rezTarget == null) {
                val msg = "Unable to rez prim ${createdIds.size + 1} of $total."
                onError(msg)
                onProgress(
                    ProceduralArrayCreateProgress(
                        createdCount = createdIds.size,
                        totalCount = total,
                        phase = ProceduralArrayCreatePhase.FAILED,
                        createdLocalIds = createdIds.toList(),
                    ),
                )
                return ProceduralArrayCreateResult(createdLocalIds = createdIds, errorMessage = msg)
            }
            val matched = correlator.awaitNextRezzedPrim(
                knownLocalIds = knownIds,
                rezTarget = rezTarget,
                preset = rezPreset,
            )
            if (matched == null) {
                val msg = "Timed out waiting for prim ${createdIds.size + 1} of $total."
                onError(msg)
                onProgress(
                    ProceduralArrayCreateProgress(
                        createdCount = createdIds.size,
                        totalCount = total,
                        phase = ProceduralArrayCreatePhase.FAILED,
                        createdLocalIds = createdIds.toList(),
                    ),
                )
                return ProceduralArrayCreateResult(createdLocalIds = createdIds, errorMessage = msg)
            }
            correlator.deselectIfNeeded(matched)
            val localId = matched.localId
            val _ = createdIds.add(localId)

            session.editObjectTransform(
                localId = localId,
                position = instance.position,
                rotationXyz = instance.rotation.toPackedXyz(),
                scale = instance.scale,
            )
            if (sourceObj != null) {
                session.updateObjectShape(localId, sourceObj.params)
                sourceObj.sculpt?.let { session.updateObjectSculpt(localId, it) }
                sourceObj.textures?.let { session.updateObjectTextureEntry(localId, it) }
                sourceObj.light?.let { session.updateObjectLight(localId, it) }
                sourceObj.lightImage?.let { session.updateObjectLightImage(localId, it) }
                sourceObj.flexible?.let { session.updateObjectFlexible(localId, it) }
                sourceObj.reflectionProbe?.let { session.updateObjectReflectionProbe(localId, it) }
                session.updateObjectMaterial(localId, sourceObj.physicalMaterial)
            }
            onProgress(
                ProceduralArrayCreateProgress(
                    createdCount = createdIds.size,
                    totalCount = total,
                    phase = ProceduralArrayCreatePhase.REZZING,
                    createdLocalIds = createdIds.toList(),
                ),
            )
        }

        currentCoroutineContext().ensureActive()
        val maxSpan = LinksetRules.maxLinkDistanceMeters(instances.map { it.position })
        var linked = false
        if (request.autoLink &&
            createdIds.size in 2..LinksetRules.MAX_LINKSET_PRIMS &&
            maxSpan.isFinite() &&
            maxSpan <= LinksetRules.MAX_LINK_DISTANCE_METERS
        ) {
            onProgress(
                ProceduralArrayCreateProgress(
                    createdCount = createdIds.size,
                    totalCount = total,
                    phase = ProceduralArrayCreatePhase.LINKING,
                    createdLocalIds = createdIds.toList(),
                ),
            )
            // ObjectLink expects root first; createdIds[0] becomes the linkset root.
            session.linkObjects(createdIds)
            linked = true
        }
        onProgress(
            ProceduralArrayCreateProgress(
                createdCount = createdIds.size,
                totalCount = total,
                phase = ProceduralArrayCreatePhase.COMPLETED,
                createdLocalIds = createdIds.toList(),
            ),
        )
        return ProceduralArrayCreateResult(
            createdLocalIds = createdIds,
            linked = linked,
        )
    }

    private fun inferPrimPresetForLiveArray(params: PrimParams): PrimPreset {
        val baseProfile = params.profileCurve and 0x0F
        return PrimPreset.entries.firstOrNull {
            it.pathCurve == params.pathCurve && it.profileCurve == baseProfile
        } ?: PrimPreset.BOX
    }

    override fun editObjectTransform(
        localId: Long,
        position: Vec3?,
        rotation: Quat?,
        scale: Vec3?,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.editObjectTransform(
            localId = localId,
            position = position,
            rotationXyz = rotation?.toPackedXyz(),
            scale = scale,
        )
    }

    override fun editObjectTransformsBatch(
        updates: List<BuildTransformUpdate>,
        label: String?,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        val wireUpdates = updates.map { u ->
            Messages.ObjectTransformUpdate(
                localId = u.localId,
                position = u.position,
                rotationXyz = u.rotation?.toPackedXyz(),
                scale = u.scale,
            )
        }
        session.editObjectTransformsBatch(wireUpdates)
    }

    override fun applyAlign(
        selectedLocalIds: List<Long>,
        mode: AlignMode,
        axis: AlignAxis,
        edge: AlignEdge,
        anchorToLastRoot: Boolean,
        label: String,
        onError: (String) -> Unit,
    ): AlignResult? {
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return null
        }
        val result = PrimAlignSolver.solve(
            scene = session.scene,
            selectedLocalIds = selectedLocalIds,
            mode = mode,
            axis = axis,
            edge = edge,
            anchorToLastRoot = anchorToLastRoot,
            isMovable = ::isObjectMovable,
        )
        if (result.moves.isEmpty()) return result
        val updates = result.moves.map { move ->
            BuildTransformUpdate(localId = move.localId, position = move.targetPosition)
        }
        val sent = editObjectTransformsBatch(updates = updates, label = label, onError = onError)
        return if (sent) result else null
    }

    override fun applyGeometrySnapAlign(
        root: SimObject,
        sourceTarget: GeometrySnapTarget,
        destinationTarget: GeometrySnapTarget,
        faceNormalMode: FaceNormalAlignMode,
        label: String,
        onError: (String) -> Unit,
    ): GeometrySnapAlignMove? {
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return null
        }
        val move = PrimAlignSolver.solveGeometrySnapAlign(
            root = root,
            sourceTarget = sourceTarget,
            destinationTarget = destinationTarget,
            faceNormalMode = faceNormalMode,
            isMovable = ::isObjectMovable,
        ) ?: return null
        val sent = editObjectTransform(
            localId = move.localId,
            position = move.targetPosition,
            rotation = move.targetRotation,
            onError = onError,
        )
        return if (sent) move else null
    }

    override fun updateObjectShape(
        localId: Long,
        params: PrimParams,
        onError: (String) -> Unit,
    ): Boolean {
        val existing = session.scene.get(localId)
        if (existing?.sculpt?.kind == SculptKind.MESH || (existing != null && PCode.isFoliage(existing.pcode))) {
            return false
        }
        return runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            session.updateObjectShape(localId, params)
        }
    }

    override fun updateObjectSculpt(
        localId: Long,
        sculpt: SculptInfo?,
        onError: (String) -> Unit,
    ): Boolean {
        val existing = session.scene.get(localId)
        if (sculpt?.kind == SculptKind.MESH || existing?.sculpt?.kind == SculptKind.MESH || (existing != null && PCode.isFoliage(existing.pcode))) {
            return false
        }
        return runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            session.updateObjectSculpt(localId, sculpt)
        }
    }

    override fun updateObjectTextureEntry(
        localId: Long,
        textureEntry: TextureEntry,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectTextureEntry(localId, textureEntry)
    }

    override fun applyPlanarTextureAlign(
        selectedLocalIds: List<Long>,
        faceIndex: Int,
        forcePlanarOnTargets: Boolean,
        onError: (String) -> Unit,
    ): PlanarAlignResult? {
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return null
        }
        val result = PlanarTextureAlignSolver.solve(
            scene = session.scene,
            selectedLocalIds = selectedLocalIds,
            faceIndex = faceIndex,
            forcePlanarOnTargets = forcePlanarOnTargets,
        )
        if (result.updates.isEmpty()) return result
        val sent = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            for (update in result.updates) {
                session.updateObjectTextureEntry(update.localId, update.updatedTextureEntry)
            }
        }
        return if (sent) result else null
    }

    override suspend fun commitLegacyMaterialEdit(
        localId: Long,
        faceIndices: Collection<Int>,
        material: LegacyMaterial?,
        onError: (String) -> Unit,
    ): Boolean {
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return false
        }
        if (material != null && LocalTextureRegistry.containsSyntheticUuid(material)) {
            onError(SYNTHETIC_LOCAL_TEXTURE_ERROR_MESSAGE)
            return false
        }
        if (session.capabilities.value[BuildStudioTextureContracts.RENDER_MATERIALS_CAP].isNullOrBlank()) {
            onError(MISSING_RENDER_MATERIALS_CAP_MESSAGE)
            return false
        }
        val ok = session.commitLegacyFaceMaterials(
            localId = localId,
            faceIndices = faceIndices,
            material = material,
            legacyMaterialFetcher = legacyMaterialFetcher,
        )
        if (!ok) {
            onError(LEGACY_MATERIAL_COMMIT_FAILED_MESSAGE)
        }
        return ok
    }

    override suspend fun applyBaseMaterial(
        localId: Long,
        objectId: UUID,
        faceIndices: Collection<Int>,
        materialId: UUID,
        onError: (String) -> Unit,
    ): Boolean {
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return false
        }
        var queued = false
        for (side in faceIndices) {
            if (session.queueFaceMaterialApply(objectId, side, materialId)) {
                queued = true
            }
        }
        if (!queued) return false
        return session.flushMaterialUpdates()
    }

    override suspend fun commitFacesMaterialEdit(
        localId: Long,
        objectId: UUID,
        faceIndices: Collection<Int>,
        material: GltfMaterial,
        onError: (String) -> Unit,
    ): Boolean {
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return false
        }
        return session.commitFacesMaterialEdit(objectId, faceIndices, material)
    }

    override suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
        onError: (String) -> Unit,
    ): Result<Unit> {
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return Result.failure(IllegalStateException(disconnectedMessage))
        }
        return session.updateObjectMedia(
            localId = localId,
            faceIndices = faceIndices,
            entry = entry,
        ).map { }
    }

    override fun updateObjectLight(
        localId: Long,
        light: LightParams?,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectLight(localId, light)
    }

    override fun updateObjectLightImage(
        localId: Long,
        lightImage: LightImageParams?,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectLightImage(localId, lightImage)
    }

    override fun updateObjectFlexible(
        localId: Long,
        flexible: FlexibleParams?,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectFlexible(localId, flexible)
    }

    override suspend fun requestObjectPhysicsData(objectId: UUID): ObjectPhysicsData? {
        if (!session.isConnected()) return null
        return session.requestObjectPhysicsData(objectId)
    }

    override fun updateObjectPhysics(
        localId: Long,
        data: ObjectPhysicsData,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectPhysics(localId, data)
    }

    override fun updateObjectReflectionProbe(
        localId: Long,
        probe: ReflectionProbeParams?,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectReflectionProbe(localId, probe)
    }

    override fun updateObjectAnimesh(
        localId: Long,
        enabled: Boolean,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectAnimesh(localId, enabled)
    }

    override val supportsPathfinding: Boolean
        get() {
            val caps = session.capabilities.value
            return !caps[Caps.CAP_RETRIEVE_NAV_MESH_SRC].isNullOrBlank() &&
                !caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES].isNullOrBlank()
        }

    override suspend fun requestObjectPathfinding(objectId: UUID): PathfindingLinkset? {
        if (!session.isConnected()) return null
        return session.fetchObjectPathfindingProperties(objectId)
    }

    override suspend fun requestPathfindingCanModifyNavMesh(): Boolean {
        if (!session.isConnected()) return false
        return session.fetchPathfindingAgentState()
    }

    override suspend fun updateObjectPathfinding(
        objectId: UUID,
        useType: PathfindingLinksetUseType,
        walkability: PathfindingWalkability?,
        onError: (String) -> Unit,
    ): Boolean {
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return false
        }
        val result = session.updatePathfindingLinkset(objectId, useType, walkability)
        result.exceptionOrNull()?.let { err ->
            onError(formatPathfindingError?.invoke(err).orEmpty())
        }
        return result.isSuccess
    }

    override fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectFlags(
            localId = localId,
            usePhysics = usePhysics,
            isTemporary = isTemporary,
            isPhantom = isPhantom,
            castShadows = castShadows,
        )
    }

    override fun updateObjectClickAction(
        localId: Long,
        clickAction: Int,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectClickAction(localId, clickAction)
    }

    override fun updateObjectMaterial(
        localId: Long,
        material: Int,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectMaterial(localId, material)
    }

    override fun updateObjectSale(
        localId: Long,
        saleType: Int,
        salePrice: Int,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.updateObjectSale(localId, saleType, salePrice)
    }

    override fun renameObject(
        localId: Long,
        name: String,
        description: String,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.renameObject(localId, name, description)
    }

    override fun setObjectPermissionMask(
        localId: Long,
        field: Int,
        newMask: Long,
        previousMask: Long,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.setObjectPermissionMask(
            localId = localId,
            field = field,
            newMask = newMask,
            previousMask = previousMask,
        )
    }

    override fun setObjectGroup(
        localId: Long,
        groupId: UUID,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.setObjectGroup(localId, groupId)
    }

    override fun deedObjectToGroup(
        localId: Long,
        groupId: UUID,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.deedObjectToGroup(localId, groupId)
    }

    override fun requestTaskInventory(
        localId: Long,
        onError: (String) -> Unit,
    ): Boolean = runConnectedSessionAction(
        session = session,
        disconnectedMessage = disconnectedMessage,
        onDisconnected = onError,
    ) {
        session.requestTaskInventory(localId)
    }

    private inline fun runConnectedTaskAction(
        noinline onError: (String) -> Unit,
        action: () -> Unit,
    ): Boolean {
        var succeeded = false
        val executed = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = onError,
        ) {
            try {
                action()
                succeeded = true
            } catch (e: IllegalArgumentException) {
                onError(taskPermissionError(e))
            }
        }
        return executed && succeeded
    }

    override fun createTaskScript(
        localId: Long,
        name: String,
        onError: (String) -> Unit,
    ): Boolean = runConnectedTaskAction(onError = onError) {
        session.createTaskScript(localId, name = name)
    }

    override suspend fun deployTaskScript(
        localId: Long,
        objectId: UUID?,
        name: String,
        source: String,
        particles: ParticleParams?,
        onError: (String) -> Unit,
    ): ParticleScriptDeployResult {
        if (!canMutate) {
            onError(disconnectedMessage)
            return ParticleScriptDeployResult(success = false, errorMessage = disconnectedMessage)
        }
        val targetObjectId = objectId ?: scene.get(localId)?.fullId
        if (targetObjectId == null) {
            val msg = scriptDeployMissingPrimMessage
            onError(msg)
            return ParticleScriptDeployResult(success = false, errorMessage = msg)
        }
        val existingIds = session.taskInventories.value[targetObjectId]
            ?.map { it.itemId }
            ?.toSet()
            .orEmpty()
        var createError: String? = null
        val created = createTaskScript(localId = localId, name = name) { err ->
            createError = err
            onError(err)
        }
        if (!created) {
            return ParticleScriptDeployResult(
                success = false,
                errorMessage = createError ?: disconnectedMessage,
            )
        }
        return try {
            val newScript = withTimeoutOrNull(6_000L) {
                session.taskInventories
                    .mapNotNull { inventories ->
                        val items = inventories[targetObjectId].orEmpty()
                        val candidates = items.filter { it.isScript && it.itemId !in existingIds }
                        candidates.firstOrNull { it.name == name } ?: candidates.lastOrNull()
                    }
                    .firstOrNull()
            }
            if (newScript == null) {
                val msg = scriptDeployInventoryTimeoutMessage
                onError(msg)
                return ParticleScriptDeployResult(success = false, errorMessage = msg)
            }
            val compileResult = session.saveTaskScript(
                taskId = targetObjectId,
                itemId = newScript.itemId,
                source = source,
                target = ScriptTarget.MONO,
                running = true,
            )
            if (!compileResult.success) {
                val msg = compileResult.errors.joinToString("\n").ifBlank {
                    scriptDeployCompileFailedMessage
                }
                onError(msg)
                ParticleScriptDeployResult(success = false, errorMessage = msg)
            } else {
                val updatedItem = session.taskInventories.value[targetObjectId]
                    ?.firstOrNull { it.itemId == newScript.itemId }
                    ?: newScript
                ParticleScriptDeployResult(success = true, deployedItem = updatedItem)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = formatScriptDeployError?.invoke(e)?.takeIf { it.isNotBlank() }
                ?: scriptDeployFailedMessage
            onError(msg)
            ParticleScriptDeployResult(success = false, errorMessage = msg)
        }
    }

    override suspend fun readTaskScriptSource(item: TaskInventoryItem): String? {
        if (!item.isScript) return null
        val assetId = item.assetId ?: return null
        if (assetId.mostSignificantBits == 0L && assetId.leastSignificantBits == 0L) return null
        return try {
            session.fetchAssetText(assetId, assetType = 10)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun updateExistingTaskScript(
        localId: Long,
        objectId: UUID?,
        itemId: UUID,
        source: String,
        onError: (String) -> Unit,
    ): ParticleScriptDeployResult {
        if (!canMutate) {
            onError(disconnectedMessage)
            return ParticleScriptDeployResult(success = false, errorMessage = disconnectedMessage)
        }
        val targetObjectId = objectId ?: scene.get(localId)?.fullId
        if (targetObjectId == null) {
            val msg = scriptDeployMissingPrimMessage
            onError(msg)
            return ParticleScriptDeployResult(success = false, errorMessage = msg)
        }
        return try {
            val compileResult = session.saveTaskScript(
                taskId = targetObjectId,
                itemId = itemId,
                source = source,
                target = ScriptTarget.MONO,
                running = true,
            )
            if (!compileResult.success) {
                val msg = compileResult.errors.joinToString("\n").ifBlank {
                    scriptDeployCompileFailedMessage
                }
                onError(msg)
                ParticleScriptDeployResult(success = false, errorMessage = msg)
            } else {
                val updatedItem = session.taskInventories.value[targetObjectId]
                    ?.firstOrNull { it.itemId == itemId }
                ParticleScriptDeployResult(success = true, deployedItem = updatedItem)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = formatScriptDeployError?.invoke(e)?.takeIf { it.isNotBlank() }
                ?: scriptDeployFailedMessage
            onError(msg)
            ParticleScriptDeployResult(success = false, errorMessage = msg)
        }
    }

    override fun createTaskNotecard(
        localId: Long,
        name: String,
        onError: (String) -> Unit,
    ): Boolean {
        // Creating a notecard directly inside task inventory is staged locally in offline mode;
        // live sessions copy existing notecards from agent inventory.
        onError(disconnectedMessage)
        return false
    }

    override fun removeTaskInventoryItem(
        localId: Long,
        objectId: UUID,
        itemId: UUID,
        onError: (String) -> Unit,
    ): Boolean = runConnectedTaskAction(onError = onError) {
        session.removeTaskInventoryItem(localId, objectId, itemId)
    }

    override fun setScriptRunning(
        objectId: UUID,
        itemId: UUID,
        running: Boolean,
        onError: (String) -> Unit,
    ): Boolean {
        var dispatched = false
        val executed = runConnectedTaskAction(onError = onError) {
            dispatched = session.setScriptRunning(objectId, itemId, running)
        }
        return executed && dispatched
    }

    override fun resetScript(
        objectId: UUID,
        itemId: UUID,
        onError: (String) -> Unit,
    ): Boolean {
        var dispatched = false
        val executed = runConnectedTaskAction(onError = onError) {
            dispatched = session.resetScript(objectId, itemId)
        }
        return executed && dispatched
    }

    override fun copyInventoryToTask(
        localId: Long,
        item: InventoryItem,
        onError: (String) -> Unit,
    ): Boolean = runConnectedTaskAction(onError = onError) {
        session.copyInventoryToTask(localId, item)
    }

    override fun updateTaskInventoryItemPermissions(
        localId: Long,
        objectId: UUID,
        item: TaskInventoryItem,
        desiredNextOwnerMask: Long,
        onError: (String) -> Unit,
    ): Boolean = runConnectedTaskAction(onError = onError) {
        session.updateTaskInventoryItemPermissions(localId, objectId, item, desiredNextOwnerMask)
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
        if (!session.isConnected()) {
            onError(disconnectedMessage)
            return null
        }
        return try {
            session.bulkUpdateTaskInventoryPermissions(
                selectedLocalId = selectedLocalId,
                includeLinkset = includeLinkset,
                assetTypes = assetTypes,
                desiredNextOwnerMask = desiredNextOwnerMask,
                shareWithGroup = shareWithGroup,
                allowEveryoneCopy = allowEveryoneCopy,
                onProgress = onProgress,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalArgumentException) {
            // Raw exception text must not reach the UI (UiErrorMapping guardrail).
            onError(DEFAULT_TASK_PERMISSION_ERROR_MESSAGE)
            null
        } catch (_: IllegalStateException) {
            onError(disconnectedMessage)
            null
        }
    }

    companion object {
        const val DEFAULT_DISCONNECTED_MESSAGE: String = "Not connected to a simulator"
        const val DEFAULT_RLVA_REZ_RESTRICTED_MESSAGE: String = "Rezzing objects is blocked by RLVa restrictions."
        const val DEFAULT_TASK_PERMISSION_ERROR_MESSAGE: String = "You do not have modify permission for this object."
        const val SYNTHETIC_LOCAL_TEXTURE_ERROR_MESSAGE: String =
            "Local preview textures cannot be saved to simulator materials. Upload the texture first."
        const val MISSING_RENDER_MATERIALS_CAP_MESSAGE: String =
            "This region does not advertise the RenderMaterials capability."
        const val LEGACY_MATERIAL_COMMIT_FAILED_MESSAGE: String =
            "Failed to apply legacy material to simulator."
        const val DEFAULT_SCRIPT_DEPLOY_MISSING_PRIM_MESSAGE: String =
            "Selected prim is no longer available."
        const val DEFAULT_SCRIPT_DEPLOY_INVENTORY_TIMEOUT_MESSAGE: String =
            "Script created, but prim contents did not refresh in time."
        const val DEFAULT_SCRIPT_DEPLOY_COMPILE_FAILED_MESSAGE: String =
            "Script failed to compile on the simulator."
        const val DEFAULT_SCRIPT_DEPLOY_FAILED_MESSAGE: String =
            "Failed to deploy particle script."
    }
}
