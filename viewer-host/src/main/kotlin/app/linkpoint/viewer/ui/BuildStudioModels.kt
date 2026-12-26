package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.toGltfMaterial
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.PriorityQueue
import java.util.UUID

enum class BuildStudioTab(
    val label: String,
    @param:StringRes val labelRes: Int,
) {
    CREATE("Create", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_CREATE)),
    OBJECT("Object", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_OBJECT)),
    PERMISSIONS("Perms", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_PERMISSIONS)),
    SHAPE("Shape", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_SHAPE)),
    TEXTURE("Texture", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_TEXTURE)),
    CONTENTS("Contents", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_CONTENTS)),
    FEATURES("Features", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_FEATURES)),
    ALIGN("Align", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_BUILD_STUDIO_TAB_ALIGN)),
}

enum class BuildEditKind {
    TRANSFORM,
    SHAPE,
    TEXTURE,
    LEGACY_MATERIAL,
    PBR_MATERIAL,
    FEATURES,
    OBJECT_FLAGS,
    OBJECT_SALE,
}

data class BuildLegacyMaterialSnapshot(
    val faces: Map<Int, LegacyMaterial> = emptyMap(),
)

data class BuildPbrMaterialSnapshot(
    val baseMaterialIds: Map<Int, UUID> = emptyMap(),
    val overrides: Map<Int, GltfMaterial> = emptyMap(),
) {
    companion object {
        fun from(
            obj: SimObject?,
            faceOverrides: Map<Int, MaterialOverride>? = null,
            baseMaterialLookup: (UUID) -> GltfMaterial? = { null },
        ): BuildPbrMaterialSnapshot {
            if (obj == null) return BuildPbrMaterialSnapshot()
            val baseIds = LinkedHashMap<Int, UUID>()
            obj.materialIds.forEachIndexed { idx, id ->
                if (id != Llsd.NIL_UUID) {
                    baseIds[idx] = id
                }
            }
            val resolvedOverrides = LinkedHashMap<Int, GltfMaterial>()
            faceOverrides?.forEach { (face, override) ->
                val baseId = baseIds[face]
                val baseMat = baseId?.let(baseMaterialLookup)
                resolvedOverrides[face] = ResolvedPbr.resolve(baseMat, override).toGltfMaterial()
            }
            return BuildPbrMaterialSnapshot(
                baseMaterialIds = baseIds,
                overrides = resolvedOverrides,
            )
        }
    }
}

data class BuildTextureSnapshot(
    val default: FaceAppearance,
    val explicitFaces: Map<Int, FaceAppearance>,
) {
    fun toTextureEntry(): TextureEntry = TextureEntry(default, explicitFaces)

    companion object {
        fun from(te: TextureEntry?): BuildTextureSnapshot {
            val entry = te ?: TextureEntry(
                FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                emptyMap(),
            )
            val faceMap = entry.explicitFaces.associateWith { entry.face(it) }
            return BuildTextureSnapshot(default = entry.default, explicitFaces = faceMap)
        }
    }
}

data class BuildFeaturesSnapshot(
    val light: LightParams?,
    val lightImage: LightImageParams?,
    val flexible: FlexibleParams?,
    val physicsData: ObjectPhysicsData?,
    val reflectionProbe: ReflectionProbeParams? = null,
    val isAnimesh: Boolean = false,
    val physicalMaterial: Int = PhysicalMaterial.WOOD,
) {
    companion object {
        fun from(obj: SimObject): BuildFeaturesSnapshot = BuildFeaturesSnapshot(
            light = obj.light,
            lightImage = obj.lightImage,
            flexible = obj.flexible,
            physicsData = obj.physicsData ?: ObjectPhysicsData(),
            reflectionProbe = obj.reflectionProbe,
            isAnimesh = obj.isAnimesh,
            physicalMaterial = obj.physicalMaterial,
        )
    }
}

data class BuildObjectFlagsSnapshot(
    val physics: Boolean,
    val temporary: Boolean,
    val phantom: Boolean,
    val castShadows: Boolean,
) {
    companion object {
        fun fromUpdateFlags(updateFlags: Long): BuildObjectFlagsSnapshot = BuildObjectFlagsSnapshot(
            physics = (updateFlags and 0x00000001L) != 0L,
            temporary = (updateFlags and 0x00000010L) != 0L,
            phantom = (updateFlags and 0x00000400L) != 0L,
            castShadows = (updateFlags and 0x00800000L) != 0L,
        )
    }
}

data class BuildSaleSnapshot(
    val saleType: Int,
    val salePrice: Int,
)

data class BuildObjectSnapshot(
    val position: Vec3,
    val rotationEulerDeg: Vec3,
    val scale: Vec3,
    val params: PrimParams,
    val texture: BuildTextureSnapshot,
    val features: BuildFeaturesSnapshot,
    val flags: BuildObjectFlagsSnapshot,
    val sale: BuildSaleSnapshot,
    val kind: BuildEditKind,
    val legacyMaterial: BuildLegacyMaterialSnapshot = BuildLegacyMaterialSnapshot(),
    val pbrMaterial: BuildPbrMaterialSnapshot = BuildPbrMaterialSnapshot(),
    val sculpt: SculptInfo? = null,
)

fun replayBuildSnapshotToSimulator(
    backend: BuildMutationBackend,
    localId: Long,
    replayKind: BuildEditKind,
    from: BuildObjectSnapshot,
    target: BuildObjectSnapshot,
    onDisconnected: (String) -> Unit,
): Boolean {
    if (!backend.canMutate) {
        onDisconnected(backend.disconnectedMessage)
        return false
    }
    return when (replayKind) {
        BuildEditKind.TRANSFORM -> {
            val rotQuat = Quat.fromEulerDegrees(
                xDeg = target.rotationEulerDeg.x,
                yDeg = target.rotationEulerDeg.y,
                zDeg = target.rotationEulerDeg.z,
            )
            val sent = backend.editObjectTransform(
                localId = localId,
                position = target.position,
                rotation = rotQuat,
                scale = target.scale,
                onError = onDisconnected,
            )
            if (sent && from.texture != target.texture) {
                backend.updateObjectTextureEntry(localId, target.texture.toTextureEntry(), onError = onDisconnected)
            }
            sent
        }

        BuildEditKind.SHAPE -> {
            var ok = true
            if (from.params != target.params || from.sculpt == target.sculpt) {
                ok = ok && backend.updateObjectShape(localId, target.params, onError = onDisconnected)
            }
            if (from.sculpt != target.sculpt) {
                ok = ok && backend.updateObjectSculpt(localId, target.sculpt, onError = onDisconnected)
            }
            ok
        }

        BuildEditKind.TEXTURE -> {
            backend.updateObjectTextureEntry(localId, target.texture.toTextureEntry(), onError = onDisconnected)
        }

        BuildEditKind.LEGACY_MATERIAL,
        BuildEditKind.PBR_MATERIAL,
        -> {
            if (from.texture != target.texture) {
                backend.updateObjectTextureEntry(localId, target.texture.toTextureEntry(), onError = onDisconnected)
            } else {
                true
            }
        }

        BuildEditKind.OBJECT_FLAGS -> {
            backend.updateObjectFlags(
                localId = localId,
                usePhysics = target.flags.physics,
                isTemporary = target.flags.temporary,
                isPhantom = target.flags.phantom,
                castShadows = target.flags.castShadows,
                onError = onDisconnected,
            )
        }

        BuildEditKind.OBJECT_SALE -> {
            backend.updateObjectSale(
                localId = localId,
                saleType = target.sale.saleType,
                salePrice = target.sale.salePrice,
                onError = onDisconnected,
            )
        }

        BuildEditKind.FEATURES -> {
            var ok = true
            if (from.features.light != target.features.light) {
                ok = ok && backend.updateObjectLight(localId, target.features.light, onError = onDisconnected)
            }
            if (from.features.lightImage != target.features.lightImage) {
                ok = ok && backend.updateObjectLightImage(localId, target.features.lightImage, onError = onDisconnected)
            }
            if (from.features.flexible != target.features.flexible) {
                ok = ok && backend.updateObjectFlexible(localId, target.features.flexible, onError = onDisconnected)
            }
            if (from.features.physicsData != target.features.physicsData) {
                ok = ok && backend.updateObjectPhysics(
                    localId,
                    target.features.physicsData ?: ObjectPhysicsData(),
                    onError = onDisconnected,
                )
            }
            if (from.features.reflectionProbe != target.features.reflectionProbe) {
                ok = ok && backend.updateObjectReflectionProbe(localId, target.features.reflectionProbe, onError = onDisconnected)
            }
            if (from.features.isAnimesh != target.features.isAnimesh) {
                ok = ok && backend.updateObjectAnimesh(localId, target.features.isAnimesh, onError = onDisconnected)
            }
            if (from.features.physicalMaterial != target.features.physicalMaterial) {
                ok = ok && backend.updateObjectMaterial(localId, target.features.physicalMaterial, onError = onDisconnected)
            }
            ok
        }
    }
}

/**
 * Replays a [BuildEditKind.LEGACY_MATERIAL] snapshot transition, restoring any changed diffuse
 * [TextureEntry] fields and batching per-face [LegacyMaterial] edits through
 * [BuildMutationBackend.commitLegacyMaterialEdit].
 */
suspend fun replayBuildLegacyMaterialSnapshot(
    backend: BuildMutationBackend,
    localId: Long,
    from: BuildObjectSnapshot,
    target: BuildObjectSnapshot,
    onDisconnected: (String) -> Unit,
): Boolean {
    if (!backend.canMutate) {
        onDisconnected(backend.disconnectedMessage)
        return false
    }
    if (from.texture != target.texture) {
        val teOk = backend.updateObjectTextureEntry(
            localId = localId,
            textureEntry = target.texture.toTextureEntry(),
            onError = onDisconnected,
        )
        if (!teOk) return false
    }
    val allFaces = (from.legacyMaterial.faces.keys + target.legacyMaterial.faces.keys).sorted()
    val grouped = LinkedHashMap<LegacyMaterial?, MutableList<Int>>()
    for (face in allFaces) {
        val prevMat = from.legacyMaterial.faces[face]
        val nextMat = target.legacyMaterial.faces[face]
        if (prevMat != nextMat) {
            val _ = grouped.getOrPut(nextMat) { mutableListOf() }.add(face)
        }
    }
    for ((mat, faces) in grouped) {
        val ok = backend.commitLegacyMaterialEdit(
            localId = localId,
            faceIndices = faces,
            material = mat,
            onError = onDisconnected,
        )
        if (!ok) return false
    }
    return true
}

/**
 * Replays a [BuildEditKind.PBR_MATERIAL] snapshot transition, restoring any changed diffuse
 * [TextureEntry] fields, per-face [LegacyMaterial] edits, per-face glTF PBR base material UUIDs
 * via [BuildMutationBackend.applyBaseMaterial], and per-face [GltfMaterial] overrides via
 * [BuildMutationBackend.commitFacesMaterialEdit].
 */
suspend fun replayBuildPbrMaterialSnapshot(
    backend: BuildMutationBackend,
    localId: Long,
    objectId: UUID,
    from: BuildObjectSnapshot,
    target: BuildObjectSnapshot,
    onDisconnected: (String) -> Unit,
): Boolean {
    if (!backend.canMutate) {
        onDisconnected(backend.disconnectedMessage)
        return false
    }
    if (from.texture != target.texture) {
        val teOk = backend.updateObjectTextureEntry(
            localId = localId,
            textureEntry = target.texture.toTextureEntry(),
            onError = onDisconnected,
        )
        if (!teOk) return false
    }
    if (from.legacyMaterial != target.legacyMaterial) {
        val allLegacyFaces = (from.legacyMaterial.faces.keys + target.legacyMaterial.faces.keys).sorted()
        val groupedLegacy = LinkedHashMap<LegacyMaterial?, MutableList<Int>>()
        for (face in allLegacyFaces) {
            val prevMat = from.legacyMaterial.faces[face]
            val nextMat = target.legacyMaterial.faces[face]
            if (prevMat != nextMat) {
                val _ = groupedLegacy.getOrPut(nextMat) { mutableListOf() }.add(face)
            }
        }
        for ((mat, faces) in groupedLegacy) {
            val ok = backend.commitLegacyMaterialEdit(
                localId = localId,
                faceIndices = faces,
                material = mat,
                onError = onDisconnected,
            )
            if (!ok) return false
        }
    }

    val allPbrFaces = (
        from.pbrMaterial.baseMaterialIds.keys +
            target.pbrMaterial.baseMaterialIds.keys +
            from.pbrMaterial.overrides.keys +
            target.pbrMaterial.overrides.keys
        ).sorted()

    // 1. Replay base material UUIDs for faces whose base UUID changed OR whose override was removed
    //    (re-applying the base material resets a face's override back to BASE_ONLY on the simulator).
    val groupedBase = LinkedHashMap<UUID, MutableList<Int>>()
    for (face in allPbrFaces) {
        val prevBase = from.pbrMaterial.baseMaterialIds[face] ?: Llsd.NIL_UUID
        val nextBase = target.pbrMaterial.baseMaterialIds[face] ?: Llsd.NIL_UUID
        val overrideRemoved = from.pbrMaterial.overrides[face] != null && target.pbrMaterial.overrides[face] == null
        if (prevBase != nextBase || overrideRemoved) {
            val _ = groupedBase.getOrPut(nextBase) { mutableListOf() }.add(face)
        }
    }
    for ((matId, faces) in groupedBase) {
        val ok = backend.applyBaseMaterial(
            localId = localId,
            objectId = objectId,
            faceIndices = faces,
            materialId = matId,
            onError = onDisconnected,
        )
        if (!ok) return false
        if (!backend.isLiveSession) {
            for (face in faces) {
                if (target.pbrMaterial.overrides[face] == null) {
                    backend.scene.setLocalFaceOverride(localId, face, null)
                }
            }
        }
    }

    // 2. Replay per-face PBR overrides for faces whose override changed to a non-null GltfMaterial.
    val groupedOverrides = LinkedHashMap<GltfMaterial, MutableList<Int>>()
    for (face in allPbrFaces) {
        val prevOverride = from.pbrMaterial.overrides[face]
        val nextOverride = target.pbrMaterial.overrides[face]
        val baseChanged = (from.pbrMaterial.baseMaterialIds[face] ?: Llsd.NIL_UUID) !=
            (target.pbrMaterial.baseMaterialIds[face] ?: Llsd.NIL_UUID)
        if (nextOverride != null && (prevOverride != nextOverride || baseChanged)) {
            val _ = groupedOverrides.getOrPut(nextOverride) { mutableListOf() }.add(face)
        }
    }
    for ((overrideMat, faces) in groupedOverrides) {
        val ok = backend.commitFacesMaterialEdit(
            localId = localId,
            objectId = objectId,
            faceIndices = faces,
            material = overrideMat,
            onError = onDisconnected,
        )
        if (!ok) return false
    }

    return true
}

data class BuildTransformErrors(
    val px: String? = null,
    val py: String? = null,
    val pz: String? = null,
    val sx: String? = null,
    val sy: String? = null,
    val sz: String? = null,
    val rx: String? = null,
    val ry: String? = null,
    val rz: String? = null,
)

data class AxisStepOption(
    val step: Float,
    val label: String,
)

val POSITION_SIZE_STEPS = listOf(
    AxisStepOption(0.01f, "0.01m"),
    AxisStepOption(0.05f, "0.05m"),
    AxisStepOption(0.1f, "0.1m"),
    AxisStepOption(1f, "1m"),
)

val ROTATION_STEPS = listOf(
    AxisStepOption(1f, "1°"),
    AxisStepOption(15f, "15°"),
    AxisStepOption(45f, "45°"),
)

val BUILD_SIZE_RANGE = 0.01f..64f

enum class ScaleAxis {
    X,
    Y,
    Z,
}

fun sanitizeScaleAnchor(
    anchor: Vec3,
    range: ClosedFloatingPointRange<Float> = BUILD_SIZE_RANGE,
): Vec3 = Vec3(
    x = anchor.x.takeIf { it.isFinite() && it > 0f }?.coerceIn(range.start, range.endInclusive) ?: range.start,
    y = anchor.y.takeIf { it.isFinite() && it > 0f }?.coerceIn(range.start, range.endInclusive) ?: range.start,
    z = anchor.z.takeIf { it.isFinite() && it > 0f }?.coerceIn(range.start, range.endInclusive) ?: range.start,
)

fun hasTrailingDecimalSeparator(
    raw: String,
    locale: Locale = Locale.getDefault(),
): Boolean {
    val trimmed = raw.filterNot(LocaleFormatters::isDirectionalMark).trim()
    if (trimmed.isEmpty()) return false
    val last = trimmed.last()
    val localeSeparator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
    return last == '.' || last == ',' || last == '\u066B' || last == localeSeparator
}

fun computeProportionalScale(
    editedAxis: ScaleAxis,
    newValue: Float,
    anchor: Vec3,
    range: ClosedFloatingPointRange<Float> = BUILD_SIZE_RANGE,
): Vec3 {
    val ax = anchor.x.takeIf { it.isFinite() && it > 0f } ?: range.start
    val ay = anchor.y.takeIf { it.isFinite() && it > 0f } ?: range.start
    val az = anchor.z.takeIf { it.isFinite() && it > 0f } ?: range.start
    if (!newValue.isFinite() || newValue <= 0f) {
        return Vec3(
            x = ax.coerceIn(range.start, range.endInclusive),
            y = ay.coerceIn(range.start, range.endInclusive),
            z = az.coerceIn(range.start, range.endInclusive),
        )
    }
    val editedAnchor = when (editedAxis) {
        ScaleAxis.X -> ax
        ScaleAxis.Y -> ay
        ScaleAxis.Z -> az
    }
    val minAxis = minOf(ax, ay, az)
    val maxAxis = maxOf(ax, ay, az)
    val minFactor = range.start / minAxis
    val maxFactor = range.endInclusive / maxAxis
    if (minFactor > maxFactor) {
        return Vec3(
            x = ax.coerceIn(range.start, range.endInclusive),
            y = ay.coerceIn(range.start, range.endInclusive),
            z = az.coerceIn(range.start, range.endInclusive),
        )
    }
    val factor = (newValue / editedAnchor).coerceIn(minFactor, maxFactor)
    return Vec3(
        x = (ax * factor).coerceIn(range.start, range.endInclusive),
        y = (ay * factor).coerceIn(range.start, range.endInclusive),
        z = (az * factor).coerceIn(range.start, range.endInclusive),
    )
}

fun nudgeAxisDecimal(
    raw: String,
    delta: Float,
    decimals: Int,
    range: ClosedFloatingPointRange<Float>? = null,
): String {
    val current = LocaleFormatters.parseDecimalFloat(raw) ?: 0f
    val unclamped = current + delta
    val next = if (range != null) unclamped.coerceIn(range.start, range.endInclusive) else unclamped
    return LocaleFormatters.formatDecimal(next, decimals = decimals)
}

fun filterAddToTaskInventoryCandidates(
    inventoryState: InventoryState,
    query: String,
    limit: Int = 80,
    locale: Locale = Locale.getDefault(),
    requireTransferable: Boolean = false,
): List<InventoryItem> {
    if (limit <= 0 || inventoryState.items.isEmpty()) return emptyList()
    val q = query.trim()
    val hasQuery = q.isNotEmpty()
    val trashId = inventoryState.trashFolderId()
    val itemComparator = InventoryActionLogic.itemNameComparator(locale = locale)
    val heap = PriorityQueue(limit, itemComparator.reversed())
    var heapSize = 0
    var worst: InventoryItem? = null

    for ((folderId, folderItems) in inventoryState.items.entries) {
        if (folderId == trashId ||
            inventoryState.isFolderInTrash(folderId) ||
            inventoryState.isLibraryFolder(folderId)
        ) {
            continue
        }
        val isKnownPersonalFolder = folderId in inventoryState.folders
        val folderSize = folderItems.size
        for (i in 0 until folderSize) {
            val item = folderItems[i]
            if (item.isLink || !InventoryItem.isTaskDroppableAssetType(item.assetType)) continue
            if (requireTransferable && !item.canOwnerTransfer) continue
            if (!isKnownPersonalFolder || item.parentId != folderId) {
                if (inventoryState.isItemInTrash(item) || inventoryState.isLibraryItem(item)) continue
            }
            val itemName = item.name
            if (hasQuery &&
                !itemName.contains(q, ignoreCase = true) &&
                !InventoryActionLogic.assetTypeLabelEnglish(item.assetType).contains(q, ignoreCase = true)
            ) {
                continue
            }
            if (heapSize < limit) {
                val _ = heap.add(item)
                heapSize++
                if (heapSize == limit) {
                    worst = heap.peek()
                }
            } else {
                val currentWorst = worst ?: continue
                if (itemComparator.compare(item, currentWorst) < 0) {
                    val _ = heap.poll()
                    val _ = heap.add(item)
                    worst = heap.peek()
                }
            }
        }
    }
    if (heapSize == 0) return emptyList()
    val result = ArrayList<InventoryItem>(heapSize)
    val _ = result.addAll(heap)
    if (result.size > 1) {
        result.sortWith(itemComparator)
    }
    return result
}

suspend fun filterAddToTaskInventoryCandidatesOffMainThread(
    inventoryState: InventoryState,
    query: String,
    limit: Int = 80,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    locale: Locale = Locale.getDefault(),
    requireTransferable: Boolean = false,
): List<InventoryItem> = withContext(dispatcher) {
    filterAddToTaskInventoryCandidates(
        inventoryState = inventoryState,
        query = query,
        limit = limit,
        locale = locale,
        requireTransferable = requireTransferable,
    )
}

fun canMutateTaskContents(
    isConnected: Boolean,
    inspectInfo: ObjectInspectInfo?,
    agentId: UUID?,
    activeGroupId: UUID?,
): Boolean = isConnected && ObjectPermissionsLogic.canModifyObject(inspectInfo, agentId, activeGroupId)
