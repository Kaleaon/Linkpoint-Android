package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.BulkContentPermissionsResult
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.PathfindingLinkset
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.model.PathfindingWalkability
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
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
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PlanarAlignResult
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ProceduralArrayInstance
import app.linkpoint.core.scene.ProceduralArrayMode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** Phase of a procedural array batch creation run. */
enum class ProceduralArrayCreatePhase {
    REZZING,
    LINKING,
    COMPLETED,
    CANCELLED,
    FAILED,
}

/** Live progress snapshot emitted during [BuildMutationBackend.createProceduralArray]. */
data class ProceduralArrayCreateProgress(
    val createdCount: Int,
    val totalCount: Int,
    val phase: ProceduralArrayCreatePhase,
    val createdLocalIds: List<Long> = emptyList(),
)

/** Request payload for batch procedural array creation in live or offline Build Studio. */
data class ProceduralArrayCreateRequest(
    val mode: ProceduralArrayMode,
    val instances: List<ProceduralArrayInstance>,
    val sourceLocalId: Long? = null,
    val preset: PrimPreset = PrimPreset.BOX,
    val autoLink: Boolean = true,
    val label: String = "Array (${instances.size})",
)

/** Outcome of [BuildMutationBackend.createProceduralArray]. */
data class ProceduralArrayCreateResult(
    val createdLocalIds: List<Long>,
    val linked: Boolean = false,
    val cancelled: Boolean = false,
    val errorMessage: String? = null,
    @param:StringRes val errorMessageRes: Int? = null,
) {
    val succeeded: Boolean
        get() = createdLocalIds.isNotEmpty() && !cancelled && errorMessage == null && errorMessageRes == null
}

/** Outcome of [BuildMutationBackend.deployTaskScript]. */
data class ParticleScriptDeployResult(
    val success: Boolean,
    val errorMessage: String? = null,
    val deployedItem: TaskInventoryItem? = null,
)

/**
 * Backend-agnostic transform delta for batch position/rotation/scale updates.
 * Avoids leaking protocol-layer wire types into Build Studio UI composables or offline backends.
 */
data class BuildTransformUpdate(
    val localId: Long,
    val position: Vec3? = null,
    val rotation: Quat? = null,
    val scale: Vec3? = null,
)

/**
 * Unified mutation and scene-query contract shared by all Build Studio tabs across live simulator
 * sessions ([LiveSessionBuildBackend]) and offline sandbox sessions ([OfflineSceneBuildBackend]).
 *
 * UI composables depend only on this interface and its explicit capability flags rather than
 * checking `ViewerSession.isConnected()` or invoking `runConnectedSessionAction` directly.
 */
interface BuildMutationBackend {
    /** Backing [SceneStore] for geometry, transform, material override, and linkset queries. */
    val scene: SceneStore

    /** Scene mutation counter backed by [SceneStore.version]. */
    val sceneVersion: Long
        get() = scene.version

    /** Convenience lookup for a scene object by localId. */
    fun getObject(localId: Long): SimObject? = scene.get(localId)

    /** Convenience lookup for world-space transform (position, rotation) of [obj]. */
    fun worldTransform(obj: SimObject): Pair<Vec3, Quat>? = scene.worldTransform(obj)

    /** True when connected to a live simulator session; false in offline sandbox mode. */
    val isLiveSession: Boolean

    /** True when mutations are currently permitted by the backend (e.g. connected live session or offline sandbox). */
    val canMutate: Boolean

    /** True when simulator-side LSL script execution (run/stop/reset/recompile) is supported. */
    val supportsLiveScriptExecution: Boolean

    /** True when setting object group and deeding objects to a group is supported. */
    val supportsGroupDeed: Boolean

    /** True when server-computed land impact / streaming / physics cost queries are supported. */
    val supportsServerLandImpact: Boolean

    /** True when copying items between agent inventory and task inventory is supported. */
    val supportsServerInventory: Boolean

    /** Current agent UUID in live sessions, or null in offline mode. */
    val selfId: UUID?

    /** Current active group UUID in live sessions, or null in offline mode. */
    val activeGroupId: UUID?

    /** Status message reported when a live session is disconnected. */
    val disconnectedMessage: String

    /** Returns the latest [ObjectInspectInfo] for [localId], if available. */
    fun inspectInfoFor(localId: Long): ObjectInspectInfo?

    /** Returns the current task inventory / contents list for [localId]. */
    fun taskInventoryFor(localId: Long): List<TaskInventoryItem>

    /** Returns true if the current user can move [obj] (modify permission in live mode; unlocked offline). */
    fun isObjectMovable(obj: SimObject): Boolean

    /**
     * Returns true if [localId] (or its linkset root in offline mode) is locked against edits.
     * Live backends evaluate permissions via [app.linkpoint.core.model.ObjectPermissionsLogic] and
     * default to `false`.
     */
    fun isObjectLocked(localId: Long): Boolean = false

    // ---- Prim creation & lifecycle ----

    fun rezPrim(
        preset: PrimPreset,
        onError: (String) -> Unit = {},
    ): Boolean

    fun rezPlatform(
        widthMeters: Float = 5f,
        onError: (String) -> Unit = {},
    ): Boolean = false

    fun rezFoliage(
        pcode: Int,
        speciesId: Int?,
        onError: (String) -> Unit = {},
    ): Boolean

    fun duplicateObject(
        localId: Long,
        onError: (String) -> Unit = {},
    ): Boolean

    fun duplicateObjects(
        localIds: List<Long>,
        onError: (String) -> Unit = {},
    ): Boolean = localIds.firstOrNull()?.let { duplicateObject(it, onError) } ?: false

    fun duplicateObjectsOnRay(
        localIds: List<Long>,
        rayStart: Vec3,
        rayEnd: Vec3,
        rayTargetId: UUID? = null,
        surfaceNormal: Vec3? = null,
        bypassRaycast: Boolean = false,
        rayEndIsIntersection: Boolean = false,
        copyCenters: Boolean = false,
        copyRotates: Boolean = false,
        dupFlags: Long = 0L,
        onError: (String) -> Unit = {},
    ): Boolean = false

    fun deleteObject(
        localId: Long,
        onError: (String) -> Unit = {},
    ): Boolean

    fun linkObjects(
        localIds: List<Long>,
        onError: (String) -> Unit = {},
    ): Boolean

    fun delinkObjects(
        localIds: List<Long>,
        onError: (String) -> Unit = {},
    ): Boolean

    /**
     * Creates a batch of parametric prim instances in [request], cloning [request.sourceLocalId]
     * when provided or rezzing [request.preset] otherwise, and optionally linking them root-first.
     */
    suspend fun createProceduralArray(
        request: ProceduralArrayCreateRequest,
        onProgress: (ProceduralArrayCreateProgress) -> Unit = {},
        onError: (String) -> Unit = {},
    ): ProceduralArrayCreateResult = ProceduralArrayCreateResult(
        createdLocalIds = emptyList(),
        errorMessage = disconnectedMessage,
    )

    // ---- Transforms & alignment ----

    fun editObjectTransform(
        localId: Long,
        position: Vec3? = null,
        rotation: Quat? = null,
        scale: Vec3? = null,
        onError: (String) -> Unit = {},
    ): Boolean

    fun editObjectTransformsBatch(
        updates: List<BuildTransformUpdate>,
        label: String? = null,
        onError: (String) -> Unit = {},
    ): Boolean

    fun applyAlign(
        selectedLocalIds: List<Long>,
        mode: AlignMode,
        axis: AlignAxis,
        edge: AlignEdge,
        anchorToLastRoot: Boolean,
        label: String = "${mode.name} ${axis.name} ${edge.name}",
        onError: (String) -> Unit = {},
    ): AlignResult?

    fun applyGeometrySnapAlign(
        root: SimObject,
        sourceTarget: GeometrySnapTarget,
        destinationTarget: GeometrySnapTarget,
        faceNormalMode: FaceNormalAlignMode = FaceNormalAlignMode.NONE,
        label: String = "Geometry Snap Align",
        onError: (String) -> Unit = {},
    ): GeometrySnapAlignMove?

    // ---- Shape parameters ----

    fun updateObjectShape(
        localId: Long,
        params: PrimParams,
        onError: (String) -> Unit = {},
    ): Boolean

    fun updateObjectSculpt(
        localId: Long,
        sculpt: SculptInfo?,
        onError: (String) -> Unit = {},
    ): Boolean

    // ---- Legacy textures & planar texture alignment ----

    fun updateObjectTextureEntry(
        localId: Long,
        textureEntry: TextureEntry,
        onError: (String) -> Unit = {},
    ): Boolean

    fun applyPlanarTextureAlign(
        selectedLocalIds: List<Long>,
        faceIndex: Int,
        forcePlanarOnTargets: Boolean = false,
        onError: (String) -> Unit = {},
    ): PlanarAlignResult?

    // ---- Legacy Blinn-Phong materials (RenderMaterials) ----

    suspend fun commitLegacyMaterialEdit(
        localId: Long,
        faceIndices: Collection<Int>,
        material: LegacyMaterial?,
        onError: (String) -> Unit = {},
    ): Boolean

    // ---- PBR materials & overrides ----

    suspend fun applyBaseMaterial(
        localId: Long,
        objectId: UUID,
        faceIndices: Collection<Int>,
        materialId: UUID,
        onError: (String) -> Unit = {},
    ): Boolean

    suspend fun commitFacesMaterialEdit(
        localId: Long,
        objectId: UUID,
        faceIndices: Collection<Int>,
        material: GltfMaterial,
        onError: (String) -> Unit = {},
    ): Boolean

    // ---- Media on a Prim ----

    suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
        onError: (String) -> Unit = {},
    ): Result<Unit>

    // ---- Features (Light, Projector, Flexi, Physics, Reflection Probe, Animesh) ----

    fun updateObjectLight(
        localId: Long,
        light: LightParams?,
        onError: (String) -> Unit = {},
    ): Boolean

    fun updateObjectLightImage(
        localId: Long,
        lightImage: LightImageParams?,
        onError: (String) -> Unit = {},
    ): Boolean

    fun updateObjectFlexible(
        localId: Long,
        flexible: FlexibleParams?,
        onError: (String) -> Unit = {},
    ): Boolean

    suspend fun requestObjectPhysicsData(objectId: UUID): ObjectPhysicsData?

    fun updateObjectPhysics(
        localId: Long,
        data: ObjectPhysicsData,
        onError: (String) -> Unit = {},
    ): Boolean

    fun updateObjectReflectionProbe(
        localId: Long,
        probe: ReflectionProbeParams?,
        onError: (String) -> Unit = {},
    ): Boolean

    fun updateObjectAnimesh(
        localId: Long,
        enabled: Boolean,
        onError: (String) -> Unit = {},
    ): Boolean

    /**
     * Updates local prim [ParticleParams] directly in backends that own the scene store
     * (offline Build Studio). Live simulator sessions deploy particles via LSL script instead.
     */
    fun updateObjectParticles(
        localId: Long,
        particles: ParticleParams?,
        onError: (String) -> Unit = {},
    ): Boolean = false

    // ---- Pathfinding Linkset ----

    /** True when the backend supports querying and updating Second Life Pathfinding linkset attributes. */
    val supportsPathfinding: Boolean
        get() = false

    suspend fun requestObjectPathfinding(objectId: UUID): PathfindingLinkset? = null

    suspend fun requestPathfindingCanModifyNavMesh(): Boolean = false

    suspend fun updateObjectPathfinding(
        objectId: UUID,
        useType: PathfindingLinksetUseType,
        walkability: PathfindingWalkability? = null,
        onError: (String) -> Unit = {},
    ): Boolean = false

    // ---- Flags, click action, sale, metadata, permissions, group ----

    fun updateObjectFlags(
        localId: Long,
        usePhysics: Boolean,
        isTemporary: Boolean,
        isPhantom: Boolean,
        castShadows: Boolean,
        onError: (String) -> Unit = {},
    ): Boolean

    fun updateObjectClickAction(
        localId: Long,
        clickAction: Int,
        onError: (String) -> Unit = {},
    ): Boolean

    fun updateObjectMaterial(
        localId: Long,
        material: Int,
        onError: (String) -> Unit = {},
    ): Boolean

    fun updateObjectSale(
        localId: Long,
        saleType: Int,
        salePrice: Int,
        onError: (String) -> Unit = {},
    ): Boolean

    fun renameObject(
        localId: Long,
        name: String,
        description: String,
        onError: (String) -> Unit = {},
    ): Boolean

    fun setObjectPermissionMask(
        localId: Long,
        field: Int,
        newMask: Long,
        previousMask: Long,
        onError: (String) -> Unit = {},
    ): Boolean

    fun setObjectGroup(
        localId: Long,
        groupId: UUID,
        onError: (String) -> Unit = {},
    ): Boolean

    fun deedObjectToGroup(
        localId: Long,
        groupId: UUID,
        onError: (String) -> Unit = {},
    ): Boolean

    // ---- Contents / Task Inventory ----

    fun requestTaskInventory(
        localId: Long,
        onError: (String) -> Unit = {},
    ): Boolean

    fun createTaskScript(
        localId: Long,
        name: String = "New Script",
        onError: (String) -> Unit = {},
    ): Boolean

    /**
     * Creates a new task script named [name] inside prim [localId] and uploads/saves [source]
     * as a running Mono LSL script.
     */
    suspend fun deployTaskScript(
        localId: Long,
        objectId: UUID?,
        name: String,
        source: String,
        particles: ParticleParams? = null,
        onError: (String) -> Unit = {},
    ): ParticleScriptDeployResult = ParticleScriptDeployResult(
        success = false,
        errorMessage = disconnectedMessage,
    )

    /**
     * Optional revision counter incremented when offline/in-place task script text changes without
     * changing the item's asset UUID, allowing observers like the Contents tab to re-scan scripts.
     */
    val taskScriptContentRevision: kotlinx.coroutines.flow.StateFlow<Long>?
        get() = null

    /**
     * Reads the UTF-8 source text of an existing task script [item], or returns `null` when
     * unavailable (e.g. disconnected, zero asset UUID, or RLVa-restricted).
     */
    suspend fun readTaskScriptSource(item: TaskInventoryItem): String? = null

    /**
     * Updates an existing task script [itemId] inside prim [localId] with [source] as a running
     * Mono LSL script.
     */
    suspend fun updateExistingTaskScript(
        localId: Long,
        objectId: UUID?,
        itemId: UUID,
        source: String,
        onError: (String) -> Unit = {},
    ): ParticleScriptDeployResult = ParticleScriptDeployResult(
        success = false,
        errorMessage = disconnectedMessage,
    )

    fun createTaskNotecard(
        localId: Long,
        name: String = "New Note",
        onError: (String) -> Unit = {},
    ): Boolean

    fun removeTaskInventoryItem(
        localId: Long,
        objectId: UUID,
        itemId: UUID,
        onError: (String) -> Unit = {},
    ): Boolean

    fun setScriptRunning(
        objectId: UUID,
        itemId: UUID,
        running: Boolean,
        onError: (String) -> Unit = {},
    ): Boolean

    fun resetScript(
        objectId: UUID,
        itemId: UUID,
        onError: (String) -> Unit = {},
    ): Boolean

    fun copyInventoryToTask(
        localId: Long,
        item: InventoryItem,
        onError: (String) -> Unit = {},
    ): Boolean

    fun updateTaskInventoryItemPermissions(
        localId: Long,
        objectId: UUID,
        item: TaskInventoryItem,
        desiredNextOwnerMask: Long,
        onError: (String) -> Unit = {},
    ): Boolean

    suspend fun bulkUpdateTaskInventoryPermissions(
        selectedLocalId: Long,
        includeLinkset: Boolean,
        assetTypes: Set<Int>,
        desiredNextOwnerMask: Long,
        shareWithGroup: Boolean,
        allowEveryoneCopy: Boolean,
        onProgress: (BulkContentPermissionsProgress) -> Unit = {},
        onError: (String) -> Unit = {},
    ): BulkContentPermissionsResult?
}
