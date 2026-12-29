package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.UUID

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
        val reason: String,
    ) : ConvertEditableMeshResult()
}

/** Category of a reversible edit recorded in [OfflineSceneHistory]. */
enum class OfflineSceneEditKind(
    @param:StringRes val labelRes: Int,
) {
    CREATE(ViewerResourceBridge.stringRes(ViewerHostStringKey.OFFLINE_BUILD_EDIT_KIND_CREATE)),
    DELETE(ViewerResourceBridge.stringRes(ViewerHostStringKey.OFFLINE_BUILD_EDIT_KIND_DELETE)),
    POSITION(ViewerResourceBridge.stringRes(ViewerHostStringKey.OFFLINE_BUILD_EDIT_KIND_POSITION)),
    ROTATION(ViewerResourceBridge.stringRes(ViewerHostStringKey.OFFLINE_BUILD_EDIT_KIND_ROTATION)),
    SCALE(ViewerResourceBridge.stringRes(ViewerHostStringKey.OFFLINE_BUILD_EDIT_KIND_SCALE)),
    PRIM_PARAMS(ViewerResourceBridge.stringRes(ViewerHostStringKey.OFFLINE_BUILD_EDIT_KIND_PRIM_PARAMS)),
    TEXTURE(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_TEXTURE)),
    LEGACY_MATERIAL(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_LEGACY_MATERIAL)),
    ALIGN(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_ALIGN_EDIT_KIND)),
    LINK(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_TRANSFORM)),
    OBJECT_FLAGS(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_OBJECT_FLAGS)),
    OBJECT_SALE(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_OBJECT_SALE)),
    PERMISSIONS(ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_PERMISSIONS)),
    FEATURES(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_FEATURES)),
    PBR(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_TEXTURE)),
    MEDIA(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_BUILD_EDIT_KIND_TEXTURE)),
    CONTENTS(ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_CONTENTS)),
    METADATA(ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_OBJECT)),
    SUB_OBJECT_MESH(ViewerResourceBridge.stringRes(ViewerHostStringKey.OFFLINE_BUILD_EDIT_KIND_SUB_OBJECT_MESH)),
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
    val bakedPrims = prims.map { prim ->
        val editable = editableMeshes[prim.localId] ?: return@map prim
        val meshName = prim.name.takeIf { it.isNotBlank() } ?: "prim_${prim.localId}"
        val llMeshBytes = editable.encodeToLlMesh(name = meshName)
        val assetId = UUID.nameUUIDFromBytes(llMeshBytes)
        bakedAssets[assetId] = PfsBundledAsset(
            id = assetId,
            extension = PfsAssetKind.MESH.defaultExtension,
            bytes = llMeshBytes,
            kind = PfsAssetKind.MESH,
        )
        prim.copy(sculpt = SculptInfo(assetId = assetId, type = SCULPT_TYPE_MESH_BYTE))
    }
    return bakedPrims to bakedAssets
}
