package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.IdentityHashMap
import java.util.UUID
import app.linkpoint.viewer.uistate.R as UiStateR

/** Basic parametric prim shape presets for offline prototyping. */
enum class OfflinePrimShapePreset(
    val pathCurve: Int,
    val profileCurve: Int,
    @param:StringRes val labelRes: Int,
    val testTagSuffix: String,
) {
    BOX(0x10, 1, UiStateR.string.offline_build_shape_box, "box"),
    CYLINDER(0x10, 0, UiStateR.string.offline_build_shape_cylinder, "cylinder"),
    SPHERE(0x20, 5, UiStateR.string.offline_build_shape_sphere, "sphere"),
    PRISM(0x10, 3, UiStateR.string.offline_build_shape_prism, "prism"),
    TORUS(0x20, 0, UiStateR.string.offline_build_shape_torus, "torus"),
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
data class OfflineDeleteSelectionResult(
    val deletedCount: Int,
    val skippedLockedCount: Int,
)

/** Outcome of attempting to convert a prim or unrigged mesh into an [EditableStudioMesh]. */
sealed class ConvertEditableMeshResult {
    data class Converted(
        val localId: Long,
        val mesh: EditableStudioMesh,
    ) : ConvertEditableMeshResult()

    data class AlreadyEditable(
        val localId: Long,
        val mesh: EditableStudioMesh,
    ) : ConvertEditableMeshResult()

    data object MissingPrim : ConvertEditableMeshResult()

    data object Locked : ConvertEditableMeshResult()

    data object RiggedUnsupported : ConvertEditableMeshResult()

    data class UnsupportedGeometry(
        val reason: String = "",
        @param:StringRes val reasonRes: Int? = null,
    ) : ConvertEditableMeshResult()
}

/** Category of a reversible edit recorded in [OfflineSceneHistory]. */
enum class OfflineSceneEditKind(
    @param:StringRes val labelRes: Int,
) {
    CREATE(UiStateR.string.offline_build_edit_kind_create),
    DELETE(UiStateR.string.offline_build_edit_kind_delete),
    POSITION(UiStateR.string.offline_build_edit_kind_position),
    ROTATION(UiStateR.string.offline_build_edit_kind_rotation),
    SCALE(UiStateR.string.offline_build_edit_kind_scale),
    PRIM_PARAMS(UiStateR.string.offline_build_edit_kind_prim_params),
    TEXTURE(UiStateR.string.world_build_edit_kind_texture),
    LEGACY_MATERIAL(UiStateR.string.world_build_edit_kind_legacy_material),
    ALIGN(UiStateR.string.world_build_align_edit_kind),
    LINK(UiStateR.string.world_build_edit_kind_transform),
    OBJECT_FLAGS(UiStateR.string.world_build_edit_kind_object_flags),
    OBJECT_SALE(UiStateR.string.world_build_edit_kind_object_sale),
    PERMISSIONS(ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_PERMISSIONS)),
    FEATURES(UiStateR.string.world_build_edit_kind_features),
    PBR(UiStateR.string.world_build_edit_kind_texture),
    MEDIA(UiStateR.string.world_build_edit_kind_texture),
    CONTENTS(ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_CONTENTS)),
    METADATA(ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_OBJECT)),
    SUB_OBJECT_MESH(UiStateR.string.offline_build_edit_kind_sub_object_mesh),
}

/**
 * Snapshot of a single reversible offline scene mutation, capturing affected [SimObject] states,
 * per-face PBR [MaterialOverride]s, local metadata, staged contents, and editor selection state
 * before and after the edit.
 */
data class OfflineSceneHistoryEntry(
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
    val beforeLinkOrder: Map<Long, Int> = emptyMap(),
    val afterLinkOrder: Map<Long, Int> = emptyMap(),
    val beforePrimNames: Map<Long, String?> = emptyMap(),
    val afterPrimNames: Map<Long, String?> = emptyMap(),
    val beforeEditableMeshes: Map<Long, EditableStudioMesh?> = emptyMap(),
    val afterEditableMeshes: Map<Long, EditableStudioMesh?> = emptyMap(),
    val beforeTaskAssetTexts: Map<UUID, String?> = emptyMap(),
    val afterTaskAssetTexts: Map<UUID, String?> = emptyMap(),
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
                afterTaskInventory.keys +
                beforeLinkOrder.keys +
                afterLinkOrder.keys +
                beforePrimNames.keys +
                afterPrimNames.keys +
                beforeEditableMeshes.keys +
                afterEditableMeshes.keys
            ).size
}

/**
 * Bounded pure-Kotlin undo/redo stack for unified offline scene edits in [OfflineBuildStudioState].
 */
class OfflineSceneHistory(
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
                entry.beforeTaskInventory == entry.afterTaskInventory &&
                entry.beforeTaskAssetTexts == entry.afterTaskAssetTexts &&
                entry.beforeLinkOrder == entry.afterLinkOrder &&
                entry.beforePrimNames == entry.afterPrimNames &&
                entry.beforeEditableMeshes == entry.afterEditableMeshes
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

private const val SCULPT_TYPE_MESH_BYTE: Int = 5
internal const val DEFAULT_BAKED_MESH_NAME: String = "editable_mesh"

internal fun canonicalBakedMeshName(primName: String?): String = primName?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_BAKED_MESH_NAME

/**
 * Bakes any active [EditableStudioMesh] entries in [editableMeshes] into bundled
 * [PfsAssetKind.MESH] (`.llmesh`) assets and binds each baked prim's `sculpt` slot to the
 * deterministic asset UUID without changing `PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION`.
 */
fun bakeEditableMeshesForProject(
    prims: List<LocalScenePrim>,
    editableMeshes: Map<Long, EditableStudioMesh>,
): Pair<List<LocalScenePrim>, Map<UUID, PfsBundledAsset>> {
    if (editableMeshes.isEmpty()) return prims to emptyMap()
    val bakedAssets = LinkedHashMap<UUID, PfsBundledAsset>()
    val encodedByMesh = IdentityHashMap<EditableStudioMesh, HashMap<String, UUID>>()
    val bakedPrims = prims.map { prim ->
        val editable = editableMeshes[prim.localId] ?: return@map prim
        val meshName = canonicalBakedMeshName(prim.name)
        val byName = encodedByMesh.getOrPut(editable) { HashMap() }
        val assetId = byName.getOrPut(meshName) {
            val llMeshBytes = editable.encodeToLlMesh(name = meshName)
            val id = UUID.nameUUIDFromBytes(llMeshBytes)
            if (id !in bakedAssets) {
                bakedAssets[id] = PfsBundledAsset(
                    id = id,
                    extension = PfsAssetKind.MESH.defaultExtension,
                    bytes = llMeshBytes,
                    kind = PfsAssetKind.MESH,
                )
            }
            id
        }
        prim.copy(sculpt = SculptInfo(assetId = assetId, type = SCULPT_TYPE_MESH_BYTE))
    }
    return bakedPrims to bakedAssets
}

fun sampleOfflineBuildStudioFaceSwatch(
    ctx: Context,
    state: OfflineBuildStudioState,
    swatchSession: BuildStudioMaterialSwatchSession,
    hitObj: SimObject,
    hitFaceIndex: Int,
    baseMaterialLookup: (UUID) -> GltfMaterial?,
): BuildStudioStatus {
    val liveObj = BuildStudioMaterialSwatchLogic.resolveCurrentSwatchPick(state.scene, hitObj)
        ?: return BuildStudioStatus(
            message = ctx.getString(UiStateR.string.world_build_studio_status_object_uuid_unavailable),
            isError = true,
        )
    val sampleFaceIdx = hitFaceIndex.coerceAtLeast(0)
    val objName = state.inspectInfoFor(liveObj.localId)?.name?.takeIf { it.isNotBlank() }
    val label = if (objName != null) {
        ctx.getString(UiStateR.string.world_build_studio_swatch_object_face_label, objName, sampleFaceIdx)
    } else {
        ctx.getString(UiStateR.string.world_build_studio_swatch_default_face_label, sampleFaceIdx)
    }
    val sampled = BuildStudioMaterialSwatchLogic.sampleFaceToSwatch(
        obj = liveObj,
        faceIndex = sampleFaceIdx,
        scene = state.scene,
        label = label,
        sourceObjectName = objName,
        baseMaterialLookup = baseMaterialLookup,
    )
    return when (val addResult = swatchSession.add(sampled)) {
        is SwatchAddResult.Added -> BuildStudioStatus(
            message = ctx.getString(
                UiStateR.string.world_build_studio_swatch_sampled_status,
                addResult.added.label,
            ),
            isError = false,
        )

        is SwatchAddResult.TrayFullAllPinned -> BuildStudioStatus(
            message = ctx.getString(UiStateR.string.world_build_studio_swatch_tray_full_pinned),
            isError = true,
        )
    }
}

internal fun classifyOfflineSceneChange(
    beforeObjects: Map<Long, SimObject>,
    afterObjects: Map<Long, SimObject>,
    beforeOverrides: Map<Long, Map<Int, MaterialOverride>>,
    afterOverrides: Map<Long, Map<Int, MaterialOverride>>,
    beforeLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
    afterLegacyMaterials: Map<Long, Map<Int, LegacyMaterial>> = emptyMap(),
): OfflineBuildStudioState.SceneChangeKind {
    if (beforeObjects.keys != afterObjects.keys) {
        return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
    }
    val overrideIds = beforeOverrides.keys + afterOverrides.keys
    if (overrideIds.any { id -> beforeOverrides[id].orEmpty() != afterOverrides[id].orEmpty() }) {
        return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
    }
    val legacyMaterialIds = beforeLegacyMaterials.keys + afterLegacyMaterials.keys
    if (legacyMaterialIds.any { id -> beforeLegacyMaterials[id].orEmpty() != afterLegacyMaterials[id].orEmpty() }) {
        return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
    }
    var transformChanged = false
    for ((id, afterObj) in afterObjects) {
        val beforeObj = beforeObjects[id] ?: return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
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
            return OfflineBuildStudioState.SceneChangeKind.GEOMETRY
        }
        if (
            beforeObj.position != afterObj.position ||
            beforeObj.rotation != afterObj.rotation ||
            beforeObj.scale != afterObj.scale
        ) {
            transformChanged = true
        }
    }
    return if (transformChanged) {
        OfflineBuildStudioState.SceneChangeKind.TRANSFORM
    } else {
        OfflineBuildStudioState.SceneChangeKind.NONE
    }
}
