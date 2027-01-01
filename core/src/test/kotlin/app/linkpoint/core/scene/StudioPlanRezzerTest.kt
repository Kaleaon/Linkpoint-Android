package app.linkpoint.core.scene

import app.linkpoint.core.image.DecodedLocalTextureRgba
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.LocalTexturePngCodec
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelGroupPowers
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PfsReadLimits
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class StudioPlanRezzerTest {

    private class FakeStudioPlanRezSession(
        initialState: ConnectionState = ConnectionState.CONNECTED,
        initialParcel: ParcelInfo? = defaultParcel(),
        override val selfId: UUID? = SELF_ID,
        initialActiveGroupId: UUID? = null,
        initialGroups: List<GroupInfo> = emptyList(),
        override var rlvaAllowsRez: Boolean = true,
        override var rlvaAllowsEdit: Boolean = true,
    ) : StudioPlanRezSession {
        override val state = MutableStateFlow(initialState)
        override val parcel = MutableStateFlow(initialParcel)
        override val region = MutableStateFlow<RegionInfo?>(
            RegionInfo(name = "Sandbox Region", access = 21, handle = 0x10002000L),
        )
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        override val activeGroupId = MutableStateFlow(initialActiveGroupId)
        override val groups = MutableStateFlow(initialGroups)
        override val localTextures = LocalTextureRegistry()
        override val localMeshes = LocalMeshRegistry(maxEntries = 8, maxTotalBytes = 1024L * 1024L)
        override val taskInventories = MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>(emptyMap())
        override val capabilities = MutableStateFlow(
            mapOf(
                StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
                StudioPlanRezSession.CAP_RENDER_MATERIALS to "https://cap.invalid/RenderMaterials",
                StudioPlanRezSession.CAP_OBJECT_MEDIA to "https://cap.invalid/ObjectMedia",
            ),
        )
        override val scene = SceneStore()
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        val callLog: MutableList<String> = Collections.synchronizedList(ArrayList())
        val detailedEvents = ArrayList<String>()
        val sentTransforms = ArrayList<Pair<Long, Vec3?>>()
        val sentTransformDetails = ArrayList<SentTransform>()
        val sentRenames = ArrayList<Triple<Long, String, String>>()
        val sentFlagCalls = ArrayList<Pair<Long, StudioPlanFlags>>()
        val sentTextureEntries = ArrayList<Pair<Long, TextureEntry>>()
        val sentLinkCalls = ArrayList<List<Long>>()
        val sentDelinkCalls = ArrayList<List<Long>>()
        val sentDeleteCalls = ArrayList<Long>()
        val sentAddFlags = ArrayList<Long>()
        val inspectedLocalIds = ArrayList<Long>()
        val deselectedLocalIds = ArrayList<Long>()
        val appliedFaceMaterials = ArrayList<Triple<UUID, Int, UUID>>()
        val committedPbrOverrides = ArrayList<Triple<UUID, List<Int>, GltfMaterial>>()
        val fetchedBasePbrMaterialIds = ArrayList<UUID>()
        val gridPbrMaterials = LinkedHashMap<UUID, GltfMaterial?>()
        var defaultGridPbrMaterial: GltfMaterial? = GltfMaterial()
        var onFetchBasePbrMaterial: (suspend (UUID) -> GltfMaterial?)? = null
        val committedLegacyMaterials = ArrayList<Triple<Long, List<Int>, LegacyMaterial?>>()
        val committedLegacyMaterialBatches = ArrayList<List<LegacyMaterialPutEntry>>()
        val committedObjectMedia = ArrayList<Triple<Long, List<Int>, MediaEntry?>>()
        val committedObjectMediaBatches = ArrayList<Pair<Long, Map<Int, MediaEntry?>>>()
        private val pendingMaterialApplies = ArrayList<Triple<UUID, Int, UUID>>()
        private val pendingMaterialModifies = ArrayList<Triple<UUID, Int, GltfMaterial>>()
        var flushedMaterialBatches: Int = 0
        var flushedApplyBatches: Int = 0
        var flushedOverrideBatches: Int = 0
        val flushedPbrBatchDetails = ArrayList<Pair<Int, Int>>()
        var commitPbrOverrideResult: Boolean = true
        var commitLegacyMaterialResult: Boolean = true
        var updateObjectMediaResult: Boolean = true
        var onFlushMaterialUpdates: (suspend (batchIndex: Int, applyCount: Int, modifyCount: Int) -> Boolean)? = null
        var onCommitLegacyBatch: (suspend (batchIndex: Int, entries: List<LegacyMaterialPutEntry>) -> Boolean)? = null
        var onUpdateObjectMediaMap: (suspend (Long, Map<Int, MediaEntry?>) -> Boolean)? = null
        var nextLocalId: Long = 1001L
        var uploadFeePerTexture: Int = 10
        var uploadFeePerMaterial: Int = 10
        var onQuoteTexture: (suspend (String) -> Unit)? = null
        var onQuoteMaterial: (suspend (String) -> Unit)? = null
        var onUploadTexture: (suspend (String, ByteArray) -> Unit)? = null
        var onUploadMaterial: (suspend (String, ByteArray) -> Unit)? = null
        var onRezPrim: ((Int, Long) -> Unit)? = null
        var onInspectObject: ((Long) -> Unit)? = null
        var autoEmitObjectUpdate: Boolean = true
        var autoUpdateSceneOnDelink: Boolean = true
        var onDelink: ((List<Long>) -> Unit)? = null
        var autoApplyLinkToScene: Boolean = true
        var onLink: ((List<Long>) -> Unit)? = null
        var echoCreateSelected: Boolean = true
        var rezTargetOverride: Vec3? = null
        private var rezCount = 0
        private val uploadSeq = AtomicInteger(0)

        override suspend fun requestTextureUploadQuote(
            name: String,
            description: String,
        ): AssetUploadQuote {
            callLog += "quote:$name"
            onQuoteTexture?.invoke(name)
            return AssetUploadQuote(
                assetType = "texture",
                inventoryType = "texture",
                assetTypeCode = 0,
                invTypeCode = 0,
                folderId = UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = 581632,
                uploaderUrl = "https://example.invalid/upload",
                uploadPrice = uploadFeePerTexture,
            )
        }

        override suspend fun uploadTexture(
            name: String,
            imageBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult {
            callLog += "upload:$name"
            onUploadTexture?.invoke(name, imageBytes)
            val seq = uploadSeq.incrementAndGet()
            return UploadedAssetResult(
                assetId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-${String.format(Locale.ROOT, "%012d", seq)}"),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun requestMaterialUploadQuote(
            name: String,
            description: String,
        ): AssetUploadQuote {
            callLog += "quoteMat:$name"
            onQuoteMaterial?.invoke(name)
            return AssetUploadQuote(
                assetType = "material",
                inventoryType = "material",
                assetTypeCode = 57,
                invTypeCode = 26,
                folderId = UUID.randomUUID(),
                name = name,
                description = description,
                nextOwnerMask = 581632,
                uploaderUrl = "https://example.invalid/upload-material",
                uploadPrice = uploadFeePerMaterial,
            )
        }

        override suspend fun uploadMaterialAsset(
            name: String,
            gltfMaterialBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult {
            callLog += "uploadMat:$name"
            onUploadMaterial?.invoke(name, gltfMaterialBytes)
            val seq = uploadSeq.incrementAndGet()
            return UploadedAssetResult(
                assetId = UUID.fromString("bbbbbbbb-cccc-4ddd-8eee-${String.format(Locale.ROOT, "%012d", seq)}"),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun fetchBasePbrMaterial(assetId: UUID): GltfMaterial? {
            fetchedBasePbrMaterialIds += assetId
            onFetchBasePbrMaterial?.let { return it(assetId) }
            if (gridPbrMaterials.containsKey(assetId)) return gridPbrMaterials[assetId]
            return defaultGridPbrMaterial
        }

        override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean {
            callLog += "matFace:$objectId:$side:$assetId"
            appliedFaceMaterials += Triple(objectId, side, assetId)
            pendingMaterialApplies += Triple(objectId, side, assetId)
            return true
        }

        override fun queueFaceMaterialModify(objectId: UUID, side: Int, material: GltfMaterial): Boolean {
            callLog += "pbrOverride:$objectId:[$side]"
            committedPbrOverrides += Triple(objectId, listOf(side), material)
            pendingMaterialModifies += Triple(objectId, side, material)
            return true
        }

        val sentLightImages = ArrayList<Pair<Long, LightImageParams?>>()
        var flushMaterialUpdatesResult: Boolean = true

        override suspend fun flushMaterialUpdates(): Boolean {
            val batchIndex = flushedMaterialBatches
            callLog += "matFlush"
            flushedMaterialBatches += 1
            val applyBatch = pendingMaterialApplies.toList()
            val modifyBatch = pendingMaterialModifies.toList()
            pendingMaterialApplies.clear()
            pendingMaterialModifies.clear()
            if (applyBatch.isNotEmpty()) flushedApplyBatches += 1
            if (modifyBatch.isNotEmpty()) flushedOverrideBatches += 1
            flushedPbrBatchDetails += applyBatch.size to modifyBatch.size
            val ok = onFlushMaterialUpdates?.invoke(batchIndex, applyBatch.size, modifyBatch.size)
                ?: (flushMaterialUpdatesResult && (modifyBatch.isEmpty() || commitPbrOverrideResult))
            if (ok && applyBatch.isNotEmpty()) {
                val byObject = LinkedHashMap<UUID, ArrayList<Pair<Int, UUID>>>()
                for ((objectId, side, assetId) in applyBatch) {
                    byObject.getOrPut(objectId) { ArrayList() } += side to assetId
                }
                for ((objectId, faceUpdates) in byObject) {
                    val liveObj = scene.findByFullId(objectId) ?: continue
                    scene.updateObjectLocal(liveObj.localId) { obj ->
                        obj.copy(materialIds = applyMaterialIdUpdates(obj.materialIds, faceUpdates))
                    }
                    for ((side, _) in faceUpdates) {
                        scene.setLocalFaceOverride(liveObj.localId, side, null)
                    }
                }
            }
            if (ok && modifyBatch.isNotEmpty()) {
                for ((objectId, side, material) in modifyBatch) {
                    val liveObj = scene.findByFullId(objectId) ?: continue
                    val override = MaterialOverride(
                        baseColor = material.baseColor.copyOf(),
                        emissive = material.emissive.copyOf(),
                        metallicFactor = material.metallicFactor,
                        roughnessFactor = material.roughnessFactor,
                        alphaMode = material.alphaMode,
                        alphaCutoff = material.alphaCutoff,
                        doubleSided = material.doubleSided,
                        textures = WIRE_OVERRIDE_TEXTURE_SLOTS.map { slot -> material.textures[slot] },
                        ior = material.ior,
                        specularFactor = material.specularFactor,
                        specularColorFactor = material.specularColorFactor.copyOf(),
                    )
                    scene.setLocalFaceOverride(liveObj.localId, side, override)
                }
            }
            return ok
        }

        override suspend fun commitFacesMaterialEdit(
            objectId: UUID,
            sides: Collection<Int>,
            material: GltfMaterial,
        ): Boolean {
            val sideList = sides.toList()
            callLog += "pbrOverride:$objectId:$sideList"
            committedPbrOverrides += Triple(objectId, sideList, material)
            if (!commitPbrOverrideResult) return false
            val liveObj = scene.findByFullId(objectId)
            if (liveObj != null) {
                val override = MaterialOverride(
                    baseColor = material.baseColor.copyOf(),
                    emissive = material.emissive.copyOf(),
                    metallicFactor = material.metallicFactor,
                    roughnessFactor = material.roughnessFactor,
                    alphaMode = material.alphaMode,
                    alphaCutoff = material.alphaCutoff,
                    doubleSided = material.doubleSided,
                    textures = WIRE_OVERRIDE_TEXTURE_SLOTS.map { slot -> material.textures[slot] },
                    ior = material.ior,
                    specularFactor = material.specularFactor,
                    specularColorFactor = material.specularColorFactor.copyOf(),
                )
                for (side in sideList) {
                    scene.setLocalFaceOverride(liveObj.localId, side, override)
                }
            }
            return true
        }

        override suspend fun commitLegacyFaceMaterials(
            localId: Long,
            faceIndices: Collection<Int>,
            material: LegacyMaterial?,
            legacyMaterialFetcher: LegacyMaterialFetcher?,
        ): Boolean {
            val faces = faceIndices.toList()
            callLog += "legacyMat:$localId:$faces:${material != null}"
            committedLegacyMaterials += Triple(localId, faces, material)
            if (!commitLegacyMaterialResult) return false
            for (face in faces) {
                scene.setLocalLegacyMaterial(localId, face, material)
            }
            return true
        }

        override suspend fun commitLegacyFaceMaterialsBatch(
            entries: List<LegacyMaterialPutEntry>,
            legacyMaterialFetcher: LegacyMaterialFetcher?,
        ): Boolean {
            val batchIndex = committedLegacyMaterialBatches.size
            callLog += "legacyMat:batch:${entries.size}"
            committedLegacyMaterialBatches += entries.toList()
            val grouped = LinkedHashMap<Pair<Long, LegacyMaterial?>, MutableList<Int>>()
            for (entry in entries) {
                grouped.getOrPut(entry.localId to entry.material) { ArrayList() } += entry.face
            }
            for ((key, faces) in grouped) {
                committedLegacyMaterials += Triple(key.first, faces, key.second)
            }
            val ok = onCommitLegacyBatch?.invoke(batchIndex, entries) ?: commitLegacyMaterialResult
            if (!ok) return false
            for (entry in entries) {
                scene.setLocalLegacyMaterial(entry.localId, entry.face, entry.material)
            }
            return true
        }

        override suspend fun updateObjectMedia(
            localId: Long,
            faceIndices: List<Int>,
            entry: MediaEntry?,
        ): Result<List<MediaEntry?>> {
            callLog += "media:$localId:$faceIndices:${entry != null}"
            committedObjectMedia += Triple(localId, faceIndices.toList(), entry)
            if (!updateObjectMediaResult) {
                return Result.failure(IllegalStateException("ObjectMedia failed"))
            }
            val current = scene.get(localId)?.mediaEntries?.toMutableList() ?: mutableListOf()
            val maxFace = faceIndices.maxOrNull() ?: -1
            while (current.size <= maxFace) {
                val _ = current.add(null)
            }
            for (face in faceIndices) {
                if (face >= 0) current[face] = entry
            }
            scene.updateObjectLocal(localId) { it.copy(mediaEntries = current) }
            return Result.success(current)
        }

        override suspend fun updateObjectMedia(
            localId: Long,
            faceEntries: Map<Int, MediaEntry?>,
        ): Result<List<MediaEntry?>> {
            callLog += "mediaBatch:$localId:${faceEntries.keys.sorted()}"
            committedObjectMediaBatches += localId to faceEntries.toMap()
            val clearedFaces = ArrayList<Int>()
            for ((face, entry) in faceEntries.entries.sortedBy { it.key }) {
                if (entry != null) {
                    committedObjectMedia += Triple(localId, listOf(face), entry)
                } else {
                    clearedFaces += face
                }
            }
            if (clearedFaces.isNotEmpty()) {
                committedObjectMedia += Triple(localId, clearedFaces, null)
            }
            val ok = onUpdateObjectMediaMap?.invoke(localId, faceEntries) ?: updateObjectMediaResult
            if (!ok) {
                return Result.failure(IllegalStateException("ObjectMedia failed"))
            }
            val current = scene.get(localId)?.mediaEntries?.toMutableList() ?: mutableListOf()
            val maxFace = faceEntries.keys.maxOrNull() ?: -1
            while (current.size <= maxFace) {
                val _ = current.add(null)
            }
            for ((face, entry) in faceEntries) {
                if (face >= 0) current[face] = entry
            }
            scene.updateObjectLocal(localId) { it.copy(mediaEntries = current) }
            return Result.success(current)
        }

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? {
            rezCount += 1
            val assigned = nextLocalId++
            sentAddFlags += addFlags
            callLog += "rezPrim:${preset.name}->$assigned"
            val target = rezTargetOverride ?: agentPosition.value ?: Vec3(128f, 128f, 25f)
            if (autoEmitObjectUpdate) {
                emitSimObject(
                    localId = assigned,
                    position = target,
                    updateFlags = if (echoCreateSelected) addFlags else 0L,
                    params = PrimParams(pathCurve = preset.pathCurve, profileCurve = preset.profileCurve),
                )
            }
            onRezPrim?.invoke(rezCount, assigned)
            return target
        }

        override fun inspectObject(localId: Long) {
            inspectedLocalIds += localId
            onInspectObject?.invoke(localId)
        }

        override fun deselectObject(localId: Long) {
            deselectedLocalIds += localId
            detailedEvents += "deselect:$localId"
        }

        fun emitSimObject(
            localId: Long,
            fullId: UUID = UUID(0x1234, localId),
            parent: Long = 0L,
            state: Int = 0,
            updateFlags: Long = SimObject.FLAGS_CREATE_SELECTED,
            position: Vec3 = Vec3(128f, 128f, 25f),
            params: PrimParams = PrimParams(),
        ) {
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = localId,
                            fullId = fullId,
                            parent = parent,
                            state = state,
                            updateFlags = updateFlags,
                            position = position,
                            params = params,
                        ),
                    ),
                ),
            )
        }

        fun emitObjectOwnerProperty(fullId: UUID, ownerId: UUID) {
            objectProperties.value = objectProperties.value + (
                fullId to ObjectPropertiesInfo(
                    objectId = fullId,
                    ownerId = ownerId,
                )
                )
        }

        override fun updateObjectShape(localId: Long, params: PrimParams) {
            callLog += "shape:$localId"
        }

        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {
            callLog += "transform:$localId"
            sentTransforms += localId to position
            sentTransformDetails += SentTransform(localId, position, rotationXyz, scale)
            detailedEvents += "transform:$localId"
            scene.updateObjectLocal(localId) { obj ->
                obj.copy(
                    position = position ?: obj.position,
                    rotation = rotationXyz?.let { Quat.fromPacked(it.x, it.y, it.z) } ?: obj.rotation,
                    scale = scale ?: obj.scale,
                )
            }
        }

        var populateObjectPropertiesOnRename: Boolean = true

        override fun renameObject(localId: Long, name: String, description: String) {
            callLog += "rename:$localId:$name"
            sentRenames += Triple(localId, name, description)
            if (!populateObjectPropertiesOnRename) return
            val fullId = scene.get(localId)?.fullId ?: return
            val existing = objectProperties.value[fullId]
            objectProperties.value = objectProperties.value + (
                fullId to (
                    existing?.copy(name = name, description = description)
                        ?: ObjectPropertiesInfo(objectId = fullId, name = name, description = description)
                    )
                )
        }

        override fun updateObjectFlags(
            localId: Long,
            usePhysics: Boolean,
            isTemporary: Boolean,
            isPhantom: Boolean,
            castShadows: Boolean,
        ) {
            callLog += "flags:$localId"
            sentFlagCalls += localId to StudioPlanFlags(
                usePhysics = usePhysics,
                isTemporary = isTemporary,
                isPhantom = isPhantom,
                castShadows = castShadows,
            )
            detailedEvents += "flags:$localId:phys=$usePhysics:temp=$isTemporary:phantom=$isPhantom:shadows=$castShadows"
            scene.updateObjectLocal(localId) { obj ->
                var flags = obj.updateFlags
                flags = if (usePhysics) (flags or 0x00000001L) else (flags and 0x00000001L.inv())
                flags = if (isTemporary) (flags or 0x00000010L) else (flags and 0x00000010L.inv())
                flags = if (isPhantom) (flags or 0x00000400L) else (flags and 0x00000400L.inv())
                flags = if (castShadows) (flags or 0x00800000L) else (flags and 0x00800000L.inv())
                obj.copy(updateFlags = flags)
            }
        }

        override fun updateObjectLight(localId: Long, params: LightParams?) {
            callLog += "light:$localId"
        }

        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) {
            callLog += "lightImage:$localId"
            sentLightImages += localId to params
        }

        val sentSculpts = ArrayList<Pair<Long, SculptInfo?>>()

        override fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) {
            callLog += "sculpt:$localId:${sculpt?.assetId}:${sculpt?.type}"
            sentSculpts += localId to sculpt
            scene.updateObjectLocal(localId) { it.copy(sculpt = sculpt) }
        }

        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {
            callLog += "flexible:$localId"
        }

        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {
            callLog += "textures:$localId"
            sentTextureEntries += localId to textureEntry
        }

        val sentPhysicsUpdates = ArrayList<Pair<Long, ObjectPhysicsData>>()

        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {
            callLog += "physics:$localId:${physics.physicsShapeType}"
            sentPhysicsUpdates += localId to physics
            scene.updateObjectLocal(localId) { it.copy(physicsData = physics) }
        }

        override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) {
            callLog += "probe:$localId:${params != null}"
        }

        override fun updateObjectAnimesh(localId: Long, enabled: Boolean) {
            callLog += "animesh:$localId:$enabled"
        }

        override fun updateObjectClickAction(localId: Long, clickAction: Int) {
            callLog += "clickAction:$localId:$clickAction"
        }

        override fun updateObjectMaterial(localId: Long, material: Int) {
            val normalized = material and PhysicalMaterial.MASK
            callLog += "material:$localId:$normalized"
            scene.updateObjectLocal(localId) { it.copy(physicalMaterial = normalized) }
        }

        override fun linkObjects(localIds: List<Long>) {
            callLog += "link:${localIds.joinToString(",")}"
            detailedEvents += "link:${localIds.joinToString(",")}"
            sentLinkCalls += localIds
            if (autoApplyLinkToScene && localIds.size >= 2) {
                val rootId = localIds.first()
                val root = scene.get(rootId) ?: return
                val (rootPos, rootRot) = scene.worldTransform(root) ?: (root.position to root.rotation)
                val rootRotInv = rootRot.normalized().inverse()
                for (childId in localIds.drop(1)) {
                    val child = scene.get(childId) ?: continue
                    val (childWorldPos, childWorldRot) = scene.worldTransform(child) ?: (child.position to child.rotation)
                    val localPos = rootRotInv.rotate(childWorldPos - rootPos)
                    val localRot = (rootRotInv * childWorldRot.normalized()).normalized()
                    scene.updateObjectLocal(childId) { obj ->
                        obj.copy(
                            parentId = rootId,
                            position = localPos,
                            rotation = localRot,
                        )
                    }
                }
            }
            onLink?.invoke(localIds)
        }

        override fun delinkObjects(localIds: List<Long>) {
            callLog += "delink:${localIds.joinToString(",")}"
            detailedEvents += "delink:${localIds.joinToString(",")}"
            sentDelinkCalls += localIds
            if (autoUpdateSceneOnDelink) {
                for (id in localIds) {
                    val existing = scene.get(id) ?: continue
                    emitSimObject(
                        localId = existing.localId,
                        fullId = existing.fullId ?: UUID(0x1234, existing.localId),
                        parent = 0L,
                        updateFlags = existing.updateFlags,
                        position = existing.position,
                        params = existing.params,
                    )
                }
            }
            onDelink?.invoke(localIds)
        }

        override fun deleteObject(localId: Long) {
            callLog += "delete:$localId"
            detailedEvents += "delete:$localId"
            sentDeleteCalls += localId
        }
    }

    private data class SentTransform(
        val localId: Long,
        val position: Vec3?,
        val rotationXyz: Vec3?,
        val scale: Vec3?,
    )

    @Test
    fun codecRoundTripsBinaryPfsZipArchiveWithFullPrimProperties() {
        val localTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000042")
        val matId = UUID.fromString("99999999-8888-4777-8666-555555555555")
        val material = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.4f, 0.2f, 1f),
            metallicFactor = 0.7f,
            roughnessFactor = 0.3f,
            textures = mapOf(TextureSlot.BASE_COLOR to localTexId),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-bench-1", projectName = "Bench Set"),
            regionName = "Bench Set",
            prims = listOf(
                LocalScenePrim(
                    localId = 10L,
                    name = "Seat",
                    x = 128f,
                    y = 128f,
                    z = 25.5f,
                    sx = 2f,
                    sy = 0.6f,
                    sz = 0.1f,
                    parentId = 20L,
                    linkOrder = 1,
                    rotation = Quat.fromEulerDegrees(0f, 0f, 45f),
                    params = PrimParams(profileHollow = 0.25f),
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 0.9f, 0.8f, 1f), 2f, 1f, 0.1f),
                        faces = mapOf(1 to FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)),
                    ),
                    materialIds = listOf(matId),
                    light = LightParams.DEFAULT,
                    flexible = FlexibleParams(softness = 3, wind = 0.5f),
                    physicsData = ObjectPhysicsData(
                        physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
                        density = 800f,
                        friction = 0.7f,
                        restitution = 0.2f,
                        gravityMultiplier = 1f,
                    ),
                    reflectionProbe = ReflectionProbeParams(ambiance = 0.4f, clipDistance = 12f, isBox = true),
                    isAnimesh = true,
                    clickAction = ClickAction.SIT,
                    updateFlags = StudioPlanFlags(isPhantom = true, castShadows = true).toUpdateFlags(),
                    text = "Welcome Seat",
                ),
                LocalScenePrim(
                    localId = 20L,
                    name = "Base",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 0.5f,
                    parentId = 0L,
                    linkOrder = 0,
                    params = PrimParams(
                        pathCurve = PrimPreset.CYLINDER.pathCurve,
                        profileCurve = PrimPreset.CYLINDER.profileCurve,
                    ),
                ),
            ),
            pbrMaterials = mapOf(matId to material),
            assets = mapOf(
                localTexId to PfsBundledAsset(
                    id = localTexId,
                    extension = "png",
                    bytes = byteArrayOf(1, 2, 3, 4),
                    kind = PfsAssetKind.TEXTURE,
                ),
            ),
        )

        val zipBytes = ByteArrayOutputStream().also { out ->
            val _ = PrimforgeProjectCodec.write(project, out)
        }.toByteArray()

        val decoded = StudioPlanCodec.readProject(ByteArrayInputStream(zipBytes))
        assertEquals("proj-bench-1", decoded.manifest.projectId)
        assertEquals("Bench Set", decoded.manifest.projectName)
        assertEquals(2, decoded.prims.size)
        assertEquals(1, decoded.rootPrimIndex())
        assertEquals("Seat", decoded.prims[0].name)
        assertEquals(0.25f, decoded.prims[0].params.profileHollow, 1e-6f)
        assertEquals(listOf(matId), decoded.prims[0].materialIds)
        assertEquals(ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL, decoded.prims[0].physicsData?.physicsShapeType)
        assertEquals(true, decoded.prims[0].reflectionProbe?.isBox)
        assertTrue(decoded.prims[0].isAnimesh)
        assertEquals(ClickAction.SIT, decoded.prims[0].clickAction)
        assertEquals("Welcome Seat", decoded.prims[0].text)
        assertEquals(listOf(localTexId), decoded.referencedUploadableTextureIds())
        assertEquals(listOf(matId), decoded.referencedUploadableMaterialIds())
        assertNotNull(decoded.pbrMaterials[matId])
    }

    @Test
    fun preflightBlocksWhenParcelDeniesCreateOrLacksPrimCapacity() {
        val plan = StudioPlan(
            name = "Tower",
            prims = List(5) { StudioPlanPrim(name = "Block $it") },
        )

        val deniedParcel = defaultParcel(
            ownerId = OTHER_ID,
            parcelFlags = 0L,
            maxPrims = 100,
            totalPrims = 10,
        )
        val denied = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = deniedParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertFalse(denied.canRez)
        assertTrue(denied.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val fullParcel = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 97,
        )
        val full = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = fullParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertFalse(full.canRez)
        assertEquals(3, full.remainingPrims)
        assertTrue(
            full.blockers.contains(
                StudioPlanPreflightBlocker.InsufficientPrimCapacity(required = 5, available = 3),
            ),
        )

        val groupId = UUID.randomUUID()
        val groupParcel = defaultParcel(
            ownerId = groupId,
            groupId = groupId,
            ownerIsGroup = true,
            parcelFlags = 0L,
            maxPrims = 100,
            totalPrims = 50,
        )
        val groupAllowed = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = groupParcel,
            selfId = SELF_ID,
            activeGroupId = groupId,
            groups = listOf(GroupInfo(id = groupId, name = "Builders", acceptNotices = true, powers = ParcelGroupPowers.LAND_ALLOW_CREATE)),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertTrue(groupAllowed.canRez)
        assertEquals(50, groupAllowed.remainingPrims)
    }

    @Test
    fun missingAnchorFailsClosedInsteadOfFabricatingRegionCentre() = runTest {
        val session = FakeStudioPlanRezSession()
        session.agentPosition.value = null
        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "Unanchored",
            prims = listOf(StudioPlanPrim(name = "Block")),
        )
        val project = plan.toPrimforgeProject()

        // No override, no manifest anchor, no agent position: no plan at all,
        // never a fabricated Vec3(128, 128, 30) region-centre anchor.
        assertNull(coordinator.planTrustedReconciliation(project = project, manifest = null))

        val preflight = coordinator.evaluatePreflight(project, manifest = null)
        assertFalse(preflight.canRez)
        assertTrue(StudioPlanPreflightBlocker.AnchorUnavailable in preflight.blockers)

        val outcome = coordinator.rezPlan(plan = plan, uploadLocalTextures = true)
        assertTrue("Expected Blocked, got $outcome", outcome is StudioPlanRezOutcome.Blocked)
        val blocked = outcome as StudioPlanRezOutcome.Blocked
        assertTrue(StudioPlanPreflightBlocker.AnchorUnavailable in blocked.preflight.blockers)
        assertTrue("Expected no uploads or rez calls, got ${session.callLog}", session.callLog.isEmpty())

        // An explicit override or a persisted manifest anchor each resolve the anchor.
        val overridePlan = coordinator.planTrustedReconciliation(
            project = project,
            manifest = null,
            anchorOverride = Vec3(10f, 20f, 30f),
        )
        assertNotNull(overridePlan)
        assertEquals(Vec3(10f, 20f, 30f), overridePlan!!.anchorPosition)

        val manifest = StudioBuildSyncManifest(
            accountScope = "acct",
            projectId = project.manifest.projectId,
            projectName = project.manifest.projectName,
            regionId = "region",
            anchorPosition = listOf(40f, 50f, 60f),
        )
        val manifestPlan = coordinator.planTrustedReconciliation(project = project, manifest = manifest)
        assertNotNull(manifestPlan)
        assertEquals(Vec3(40f, 50f, 60f), manifestPlan!!.anchorPosition)
        assertTrue(coordinator.evaluateTrustedPreflight(project, manifest = manifest).canRez)
    }

    @Test
    fun preflightPreservesAllBlockersAndAttachesAdvisoryLandImpactAndOfflineBudget() {
        val complexPlan = StudioPlan(
            name = "Twisted Arch",
            prims = List(4) { idx ->
                StudioPlanPrim(
                    name = "Torus $idx",
                    preset = PrimPreset.TORUS,
                    params = PrimParams(
                        pathCurve = 0x20,
                        profileCurve = 0,
                        profileHollow = 0.5f,
                        twist = 0.9f,
                    ),
                    scale = Vec3(2f, 2f, 2f),
                )
            },
        )
        val expectedEstimate = OfflineLandImpactEstimator.estimateStudioPlan(complexPlan)
        assertFalse(expectedEstimate.usesMeshAccounting)
        assertEquals(complexPlan.prims.size, expectedEstimate.landImpact)

        // Disconnected + RLVa restricted + null parcel: preserves blockers and still returns advisory LI + budget.
        val offlineResult = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.DISCONNECTED,
            parcel = null,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = false,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = complexPlan,
            targetParcelBudget = 3,
        )
        assertFalse(offlineResult.canRez)
        assertTrue(StudioPlanPreflightBlocker.NotConnected in offlineResult.blockers)
        assertTrue(StudioPlanPreflightBlocker.RlvaRezRestricted in offlineResult.blockers)
        assertTrue(StudioPlanPreflightBlocker.ParcelUnavailable in offlineResult.blockers)
        assertEquals(expectedEstimate, offlineResult.advisoryLandImpact)
        assertTrue(offlineResult.offlineBudgetEvaluation!!.isOverBudget)
        assertTrue(offlineResult.hasAdvisoryLandImpactWarning)
        assertFalse(offlineResult.exceedsConnectedRemainingCapacity)

        // Empty plan still emits EmptyPlan blocker with zero advisory Land Impact.
        val emptyResult = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = defaultParcel(ownerId = SELF_ID, parcelFlags = ParcelFlags.CREATE_OBJECTS, maxPrims = 100, totalPrims = 10),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = StudioPlan(name = "Empty", prims = emptyList()),
            targetParcelBudget = 117,
        )
        assertFalse(emptyResult.canRez)
        assertTrue(StudioPlanPreflightBlocker.EmptyPlan in emptyResult.blockers)
        assertEquals(0, emptyResult.advisoryLandImpact.landImpact)
        assertFalse(emptyResult.hasAdvisoryLandImpactWarning)

        // Connected parcel has enough raw prim slots (10 >= 4) so canRez is true,
        // but mesh-accounted advisory Land Impact exceeds remaining parcel capacity (> 10),
        // surfacing an advisory warning without replacing connected capacity checks.
        val meshProjectBase = complexPlan.toPrimforgeProject()
        val meshProject = meshProjectBase.copy(
            prims = meshProjectBase.prims.mapIndexed { idx, prim ->
                if (idx == 0) prim.copy(materialIds = listOf(UUID(1L, 1L))) else prim
            },
        )
        val meshExpectedEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(meshProject)
        assertTrue(meshExpectedEstimate.usesMeshAccounting)
        assertTrue(meshExpectedEstimate.landImpact > 10)
        val tightParcel = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 90,
        )
        val connectedWarning = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = tightParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = meshProject,
        )
        assertTrue(connectedWarning.canRez)
        assertEquals(10, connectedWarning.remainingPrims)
        assertEquals(meshExpectedEstimate, connectedWarning.advisoryLandImpact)
        assertTrue(connectedWarning.exceedsConnectedRemainingCapacity)
        assertTrue(connectedWarning.hasAdvisoryLandImpactWarning)
    }

    @Test
    fun preflightEvaluatesMultiLinksetScriptsAndPbrOverridesAccurately() {
        val torusParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0,
            profileHollow = 0.6f,
            twist = 0.9f,
        )
        val parentUuid = UUID(0x55L, 0x66L)
        val scriptsAndNotecard = List(8) { idx ->
            TaskInventoryItem(
                itemId = UUID(10L, idx.toLong()),
                parentId = parentUuid,
                assetId = UUID(11L, idx.toLong()),
                name = "worker_$idx.lsl",
                description = "",
                assetType = 10,
                invType = 10,
            )
        } + TaskInventoryItem(
            itemId = UUID(12L, 1L),
            parentId = parentUuid,
            assetId = UUID(13L, 1L),
            name = "notes",
            description = "",
            assetType = 7,
            invType = 7,
        )

        val legacyTorusRoot = LocalScenePrim(
            localId = 10L,
            name = "Legacy Torus",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 2f,
            sy = 2f,
            sz = 2f,
            parentId = 0L,
            params = torusParams,
        )
        val legacyChild = LocalScenePrim(
            localId = 11L,
            name = "Legacy Child",
            x = 1f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 10L,
        )
        val scriptedPbrRoot = LocalScenePrim(
            localId = 20L,
            name = "Scripted PBR Controller",
            x = 3f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 0L,
            taskInventory = scriptsAndNotecard,
            faceMaterialOverrides = mapOf(0 to MaterialOverride(metallicFactor = 0.6f)),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "MultiLinksetScriptedPbr"),
            prims = listOf(legacyTorusRoot, legacyChild, scriptedPbrRoot),
        )

        // Legacy linkset (2 LI) + scripted PBR-overridden box (serverWeight = 0.5 + 8 * 0.25 = 2.5 -> 3 LI) = 5 LI.
        val tightParcel = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 96,
        )
        val overCapacityAndBudget = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = tightParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = project,
            targetParcelBudget = 4,
        )
        assertTrue(overCapacityAndBudget.canRez)
        assertEquals(3, overCapacityAndBudget.advisoryLandImpact.primCount)
        assertEquals(5, overCapacityAndBudget.advisoryLandImpact.landImpact)
        assertTrue(overCapacityAndBudget.advisoryLandImpact.usesMeshAccounting)
        assertTrue(overCapacityAndBudget.exceedsConnectedRemainingCapacity)
        assertEquals(true, overCapacityAndBudget.offlineBudgetEvaluation?.isOverBudget)
        assertEquals(1, overCapacityAndBudget.offlineBudgetEvaluation?.overBudgetBy)
        assertTrue(overCapacityAndBudget.hasAdvisoryLandImpactWarning)

        // With 5 remaining prims and budget 5, neither warning fires because the separate legacy torus
        // linkset is not pooled into mesh accounting with the PBR-overridden linkset.
        val sufficientParcel = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 95,
        )
        val withinCapacityAndBudget = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = sufficientParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = project,
            targetParcelBudget = 5,
        )
        assertTrue(withinCapacityAndBudget.canRez)
        assertEquals(5, withinCapacityAndBudget.advisoryLandImpact.landImpact)
        assertFalse(withinCapacityAndBudget.exceedsConnectedRemainingCapacity)
        assertEquals(false, withinCapacityAndBudget.offlineBudgetEvaluation?.isOverBudget)
        assertFalse(withinCapacityAndBudget.hasAdvisoryLandImpactWarning)
    }

    @Test
    fun preflightRequiresActiveMatchingGroupOnGroupOnlyParcels() {
        val plan = StudioPlan(
            name = "Gazebo",
            prims = listOf(StudioPlanPrim(name = "Roof")),
        )
        val parcelGroupId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val otherGroupId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val memberGroups = listOf(
            GroupInfo(
                id = parcelGroupId,
                name = "Builders",
                acceptNotices = true,
                powers = ParcelGroupPowers.LAND_ALLOW_CREATE,
            ),
            GroupInfo(
                id = otherGroupId,
                name = "Visitors",
                acceptNotices = true,
                powers = 0L,
            ),
        )

        val setToGroupParcel = defaultParcel(
            ownerId = OTHER_ID,
            groupId = parcelGroupId,
            ownerIsGroup = false,
            parcelFlags = ParcelFlags.CREATE_GROUP_OBJECTS,
        )
        val noActiveGroup = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = setToGroupParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = memberGroups,
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertFalse(noActiveGroup.canRez)
        assertFalse(noActiveGroup.canCreateObjects)
        assertTrue(noActiveGroup.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val wrongActiveGroup = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = setToGroupParcel,
            selfId = SELF_ID,
            activeGroupId = otherGroupId,
            groups = memberGroups,
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertFalse(wrongActiveGroup.canRez)
        assertTrue(wrongActiveGroup.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val activeGroupMatchesSetParcel = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = setToGroupParcel,
            selfId = SELF_ID,
            activeGroupId = parcelGroupId,
            groups = memberGroups,
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertTrue(activeGroupMatchesSetParcel.canRez)
        assertTrue(activeGroupMatchesSetParcel.canCreateObjects)

        val groupOwnedParcel = defaultParcel(
            ownerId = parcelGroupId,
            groupId = parcelGroupId,
            ownerIsGroup = true,
            parcelFlags = 0L,
        )
        val inactiveOnGroupOwned = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = groupOwnedParcel,
            selfId = SELF_ID,
            activeGroupId = otherGroupId,
            groups = memberGroups,
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertFalse(inactiveOnGroupOwned.canRez)
        assertTrue(inactiveOnGroupOwned.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val nullActiveOnGroupOwned = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = groupOwnedParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = memberGroups,
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertFalse(nullActiveOnGroupOwned.canRez)
        assertTrue(nullActiveOnGroupOwned.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))
    }

    @Test
    fun preflightRejectsNilUuidParcelGroupEvenWhenActiveGroupIsNilUuid() {
        val plan = StudioPlan(
            name = "NilGroupCheck",
            prims = listOf(StudioPlanPrim(name = "Cube")),
        )
        val nilUuid = UUID(0L, 0L)
        val nilGroups = listOf(
            GroupInfo(
                id = nilUuid,
                name = "None",
                acceptNotices = false,
                powers = ParcelGroupPowers.LAND_ALLOW_CREATE,
            ),
        )

        val nilFlagParcel = defaultParcel(
            ownerId = OTHER_ID,
            groupId = nilUuid,
            ownerIsGroup = false,
            parcelFlags = ParcelFlags.CREATE_GROUP_OBJECTS,
        )
        val deniedFlagParcel = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = nilFlagParcel,
            selfId = SELF_ID,
            activeGroupId = nilUuid,
            groups = nilGroups,
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertFalse(deniedFlagParcel.canRez)
        assertTrue(deniedFlagParcel.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val nilOwnerParcel = defaultParcel(
            ownerId = nilUuid,
            groupId = nilUuid,
            ownerIsGroup = true,
            parcelFlags = 0L,
        )
        val deniedOwnerParcel = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = nilOwnerParcel,
            selfId = SELF_ID,
            activeGroupId = nilUuid,
            groups = nilGroups,
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            plan = plan,
        )
        assertFalse(deniedOwnerParcel.canRez)
        assertTrue(deniedOwnerParcel.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))
    }

    @Test
    fun rezPlanBlocksBeforePaidTextureUploadsWhenParcelGroupIsInactive() = runTest {
        val parcelGroupId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val session = FakeStudioPlanRezSession(
            initialParcel = defaultParcel(
                ownerId = OTHER_ID,
                groupId = parcelGroupId,
                ownerIsGroup = false,
                parcelFlags = ParcelFlags.CREATE_GROUP_OBJECTS,
            ),
            initialActiveGroupId = null,
            initialGroups = listOf(
                GroupInfo(
                    id = parcelGroupId,
                    name = "Builders",
                    acceptNotices = true,
                    powers = ParcelGroupPowers.LAND_ALLOW_CREATE,
                ),
            ),
        )
        val (registered, _) = session.localTextures.register(
            displayName = "Plaster",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4),
            hasAlpha = false,
            pngBytes = byteArrayOf(1, 2, 3),
        )
        val plan = StudioPlan(
            name = "TexturedBox",
            prims = listOf(
                StudioPlanPrim(
                    name = "Wall",
                    textures = TextureEntry(
                        default = FaceAppearance(registered.id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
        )

        val coordinator = StudioPlanRezCoordinator(session)
        val outcome = coordinator.rezPlan(plan = plan, uploadLocalTextures = true)

        assertTrue("Expected Blocked, got $outcome", outcome is StudioPlanRezOutcome.Blocked)
        val blocked = outcome as StudioPlanRezOutcome.Blocked
        assertTrue(blocked.preflight.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))
        assertTrue("Expected no texture uploads or rez calls, got ${session.callLog}", session.callLog.isEmpty())
    }

    @Test
    fun preflightAndRezPlanBlockWithRlvaEditRestrictedWhenEditLockedUnderAllowedRez() = runTest {
        val plan = StudioPlan(
            name = "LockedEditBuild",
            prims = listOf(StudioPlanPrim(name = "Wall")),
        )
        val directPreflight = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = defaultParcel(ownerId = SELF_ID, parcelFlags = ParcelFlags.CREATE_OBJECTS, maxPrims = 100, totalPrims = 10),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = false,
            anchorAvailable = true,
            plan = plan,
        )
        assertFalse(directPreflight.canRez)
        assertTrue(StudioPlanPreflightBlocker.RlvaEditRestricted in directPreflight.blockers)
        assertFalse(StudioPlanPreflightBlocker.RlvaRezRestricted in directPreflight.blockers)

        val session = FakeStudioPlanRezSession(
            rlvaAllowsRez = true,
            rlvaAllowsEdit = false,
        )
        val coordinator = StudioPlanRezCoordinator(session)
        val coordinatorPreflight = coordinator.evaluatePreflight(plan)
        assertFalse(coordinatorPreflight.canRez)
        assertTrue(StudioPlanPreflightBlocker.RlvaEditRestricted in coordinatorPreflight.blockers)

        val outcome = coordinator.rezPlan(plan = plan, uploadLocalTextures = true)
        assertTrue("Expected Blocked, got $outcome", outcome is StudioPlanRezOutcome.Blocked)
        val blocked = outcome as StudioPlanRezOutcome.Blocked
        assertTrue(StudioPlanPreflightBlocker.RlvaEditRestricted in blocked.preflight.blockers)
        assertTrue("Expected no uploads or rez calls when @edit=n blocks preflight, got ${session.callLog}", session.callLog.isEmpty())
    }

    @Test
    fun streamsPrimsSequentiallyAndLinksWithRootPrimFirst() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "Lamp",
            rootIndex = 1,
            prims = listOf(
                StudioPlanPrim(
                    name = "Shade",
                    preset = PrimPreset.CYLINDER,
                    light = LightParams.DEFAULT,
                    textures = TextureEntry(
                        default = FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
                StudioPlanPrim(
                    name = "Base",
                    preset = PrimPreset.BOX,
                    flexible = FlexibleParams(),
                ),
                StudioPlanPrim(
                    name = "Finial",
                    preset = PrimPreset.SPHERE,
                ),
            ),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(3, completed.rezzedCount)
        assertTrue(completed.linked)
        assertEquals(listOf(1001L, 1002L, 1003L), completed.localIds)

        assertEquals(
            listOf(
                "rezPrim:CYLINDER->1001",
                "shape:1001",
                "transform:1001",
                "rename:1001:Shade",
                "flags:1001",
                "light:1001",
                "textures:1001",
                "rezPrim:BOX->1002",
                "shape:1002",
                "transform:1002",
                "rename:1002:Base",
                "flags:1002",
                "flexible:1002",
                "rezPrim:SPHERE->1003",
                "shape:1003",
                "transform:1003",
                "rename:1003:Finial",
                "flags:1003",
                "link:1002,1001,1003",
            ),
            session.callLog,
        )
        assertEquals(listOf(listOf(1002L, 1001L, 1003L)), session.sentLinkCalls)
    }

    @Test
    fun uploadsAndPromotesLocalTexturesAndNeverSendsSyntheticLocalUuids() = runTest {
        val session = FakeStudioPlanRezSession()
        val (registered, _) = session.localTextures.register(
            displayName = "Brick",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4),
            hasAlpha = false,
            pngBytes = byteArrayOf(10, 20, 30),
        )
        val unuploadedLocalId = UUID.fromString("4c504c54-4c54-4000-8000-000000000099")
        assertTrue(LocalTextureRegistry.isLocalTextureId(registered.id))
        assertTrue(LocalTextureRegistry.isLocalTextureId(unuploadedLocalId))

        val plan = StudioPlan(
            name = "Wall",
            prims = listOf(
                StudioPlanPrim(
                    name = "BrickWall",
                    textures = TextureEntry(
                        default = FaceAppearance(registered.id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = mapOf(
                            2 to FaceAppearance(unuploadedLocalId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        ),
                    ),
                ),
            ),
        )

        val coordinator = StudioPlanRezCoordinator(session)
        val quoteSummary = coordinator.quoteLocalTextureUploads(plan)
        assertEquals(10, quoteSummary.totalUploadPrice)
        assertEquals(listOf(unuploadedLocalId), quoteSummary.missingPayloadIds)

        // Missing payload + upload requested fails closed: no upload fee, no prim,
        // and the resolvable texture is not promoted/consumed either.
        val outcome = coordinator.rezPlan(
            plan = plan,
            uploadLocalTextures = true,
            prequotedUploads = quoteSummary.quotesByLocalId,
        )
        assertTrue("Expected Failed, got $outcome", outcome is StudioPlanRezOutcome.Failed)
        val failed = outcome as StudioPlanRezOutcome.Failed
        assertEquals(0, failed.rezzedCount)
        assertEquals(emptyList<Long>(), failed.localIds)
        assertEquals(
            StudioPlanRezFailureReason.MissingBundledAssetPayload(
                missingTextureIds = listOf(unuploadedLocalId),
                missingMaterialIds = emptyList(),
            ),
            failed.failureReason,
        )
        assertTrue(
            "Expected no upload or rez calls, got ${session.callLog}",
            session.callLog.none { it.startsWith("upload:") || it.startsWith("rezPrim:") },
        )
        assertTrue(session.sentTextureEntries.isEmpty())
        assertNotNull(session.localTextures.get(registered.id))

        // Same plan without the unresolvable face uploads, promotes, and rezzes.
        val resolvablePlan = plan.copy(
            prims = listOf(
                plan.prims.single().copy(
                    textures = TextureEntry(
                        default = FaceAppearance(registered.id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = mapOf(
                            2 to FaceAppearance(registered.id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        ),
                    ),
                ),
            ),
        )
        val retryOutcome = coordinator.rezPlan(
            plan = resolvablePlan,
            uploadLocalTextures = true,
            prequotedUploads = quoteSummary.quotesByLocalId,
            approvedUploadFeeLinden = quoteSummary.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $retryOutcome", retryOutcome is StudioPlanRezOutcome.Completed)
        val completed = retryOutcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.uploadedTexturesCount)
        assertEquals(1, session.sentTextureEntries.size)

        val (_, sentTe) = session.sentTextureEntries.single()
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(sentTe))
        assertFalse(LocalTextureRegistry.isLocalTextureId(sentTe.default.textureId))
        assertFalse(LocalTextureRegistry.isLocalTextureId(sentTe.face(2).textureId))
        assertEquals(sentTe.default.textureId, sentTe.face(2).textureId)
        assertNull(session.localTextures.get(registered.id))
    }

    @Test
    fun skippingLocalTextureUploadSanitizesAllSyntheticUuidsToNil() = runTest {
        val session = FakeStudioPlanRezSession()
        val unuploadedLocalId = UUID.fromString("4c504c54-4c54-4000-8000-000000000077")
        val plan = StudioPlan(
            name = "DraftBox",
            prims = listOf(
                StudioPlanPrim(
                    name = "Draft",
                    textures = TextureEntry(
                        default = FaceAppearance(unuploadedLocalId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
        )

        val coordinator = StudioPlanRezCoordinator(session)
        val outcome = coordinator.rezPlan(plan = plan, uploadLocalTextures = false)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val (_, sentTe) = session.sentTextureEntries.single()
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(sentTe))
        assertEquals(Llsd.NIL_UUID, sentTe.default.textureId)
    }

    @Test
    fun missingBundledMaterialPayloadFailsClosedBeforeUploadOrRez() = runTest {
        val session = FakeStudioPlanRezSession()
        val matId = UUID.fromString("12345678-1111-4222-8333-555555555555")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-missing-mat", projectName = "Missing Material"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Altar",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(matId),
                ),
            ),
            assets = mapOf(
                matId to PfsBundledAsset(
                    id = matId,
                    extension = "gltf",
                    bytes = ByteArray(0),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val coordinator = StudioPlanRezCoordinator(session)
        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(listOf(matId), quote.missingMaterialPayloadIds)

        val outcome = coordinator.rezOrReconcileTrustedProject(project = project, uploadBundledAssets = true)
        assertTrue("Expected Failed, got $outcome", outcome is StudioPlanRezOutcome.Failed)
        val failed = outcome as StudioPlanRezOutcome.Failed
        assertEquals(0, failed.rezzedCount)
        assertEquals(
            StudioPlanRezFailureReason.MissingBundledAssetPayload(
                missingTextureIds = emptyList(),
                missingMaterialIds = listOf(matId),
            ),
            failed.failureReason,
        )
        assertTrue(
            "Expected no upload or rez calls, got ${session.callLog}",
            session.callLog.none {
                it.startsWith("upload:") || it.startsWith("uploadMat:") || it.startsWith("rezPrim:")
            },
        )

        // Explicit opt-out still rezzes (sanitized), it is the user's choice.
        val optOutOutcome = coordinator.rezOrReconcileTrustedProject(project = project, uploadBundledAssets = false)
        assertTrue("Expected Completed, got $optOutOutcome", optOutOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, (optOutOutcome as StudioPlanRezOutcome.Completed).rezzedCount)
    }

    @Test
    fun cancellationMidStreamHaltsFurtherPacketsAndReportsPartialCount() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val secondPrimReached = CompletableDeferred<Unit>()
        session.onRezPrim = { count, assigned ->
            if (count == 1) {
                session.emitSimObject(assigned)
            } else {
                val _ = secondPrimReached.complete(Unit)
            }
        }
        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 30_000L)
        val plan = StudioPlan(
            name = "Bridge",
            prims = List(4) { StudioPlanPrim(name = "Span $it") },
        )

        var outcome: StudioPlanRezOutcome? = null
        val job: Job = launch {
            outcome = coordinator.rezPlan(plan)
        }

        secondPrimReached.await()
        job.cancel()
        job.join()

        assertTrue("Expected Cancelled, got $outcome", outcome is StudioPlanRezOutcome.Cancelled)
        val cancelled = outcome as StudioPlanRezOutcome.Cancelled
        assertEquals(1, cancelled.rezzedCount)
        assertEquals(listOf(1001L), cancelled.localIds)
        assertTrue(session.sentLinkCalls.isEmpty())
        assertFalse(session.callLog.any { it.startsWith("rezPrim:BOX->1003") })
    }

    @Test
    fun disconnectMidStreamHaltsImmediatelyAndReportsPartialCount() = runTest {
        val session = FakeStudioPlanRezSession()
        session.onRezPrim = { count, _ ->
            if (count == 2) {
                session.state.value = ConnectionState.DISCONNECTED
            }
        }
        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "Fence",
            prims = List(5) { StudioPlanPrim(name = "Post $it") },
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Interrupted, got $outcome", outcome is StudioPlanRezOutcome.Interrupted)
        val interrupted = outcome as StudioPlanRezOutcome.Interrupted
        assertEquals(2, interrupted.rezzedCount)
        assertEquals(listOf(1001L, 1002L), interrupted.localIds)
        assertEquals(
            StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim("Post 1"),
            interrupted.interruptionReason,
        )
        assertTrue(session.sentLinkCalls.isEmpty())
    }

    @Test
    fun codecEmitsTypedParseExceptionsForAllInvalidPayloads() {
        val emptyErr = runCatching { StudioPlanCodec.parse("   ") }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.EmptyFile, emptyErr?.failure)

        val badJsonErr = runCatching { StudioPlanCodec.parse("{not-json") }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.InvalidJson, badJsonErr?.failure)

        val badVersionErr = runCatching {
            StudioPlanCodec.parse("""{"version":99,"name":"Future","prims":[]}""")
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(
            StudioPlanParseFailure.UnsupportedSchemaVersion(
                version = 99,
                expectedVersion = StudioPlanCodec.CURRENT_SCHEMA_VERSION,
            ),
            badVersionErr?.failure,
        )

        val badRootErr = runCatching {
            StudioPlanCodec.parse("""{"version":1,"name":"Out","rootIndex":3,"prims":[{"name":"Only"}]}""")
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(
            StudioPlanParseFailure.RootIndexOutOfRange(rootIndex = 3, primCount = 1),
            badRootErr?.failure,
        )

        val badTexErr = runCatching {
            StudioPlanCodec.parse(
                """{"version":1,"name":"Tex","prims":[],"localTextures":[{"localTextureId":"not-a-uuid"}]}""",
            )
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.InvalidLocalTextureId, badTexErr?.failure)
    }

    @Test
    fun rezPlanEmitsTypedFailureReasonWhenObjectUpdateTimesOut() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 50L)
        val plan = StudioPlan(
            name = "TimeoutBox",
            prims = listOf(StudioPlanPrim(name = "StuckPrim")),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Failed, got $outcome", outcome is StudioPlanRezOutcome.Failed)
        val failed = outcome as StudioPlanRezOutcome.Failed
        assertEquals(0, failed.rezzedCount)
        assertEquals(StudioPlanRezFailureReason.ObjectUpdateTimedOut("StuckPrim"), failed.failureReason)
    }

    @Test
    fun bystanderChildAttachmentAndDistantPrimsDoNotHijackRezPlan() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val otherResidentLocalId = 2001L
        val otherResidentFullId = UUID(0x5555, otherResidentLocalId)
        val childLocalId = 2002L
        val attachmentLocalId = 2003L
        val distantLocalId = 2004L
        val realLocalId = 2005L

        val rezStarted = CompletableDeferred<Unit>()
        session.onRezPrim = { _, _ ->
            // Stream decoys first: another resident's prim, a child prim, an attachment, and a distant prim.
            session.emitSimObject(
                localId = otherResidentLocalId,
                fullId = otherResidentFullId,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
            session.scene.applyObjectOwner(otherResidentFullId, OTHER_ID)
            session.emitSimObject(
                localId = childLocalId,
                parent = 999L,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
            session.emitSimObject(
                localId = attachmentLocalId,
                state = 0x10,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
            session.emitSimObject(
                localId = distantLocalId,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = Vec3(target.x + 12f, target.y, target.z),
            )
            val _ = rezStarted.complete(Unit)
        }

        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 5_000L)
        val plan = StudioPlan(
            name = "SandboxBuild",
            prims = listOf(StudioPlanPrim(name = "MyBox", preset = PrimPreset.BOX)),
        )

        var outcome: StudioPlanRezOutcome? = null
        val job = launch {
            outcome = coordinator.rezPlan(plan)
        }

        rezStarted.await()
        assertTrue(session.scene.get(attachmentLocalId)!!.attachmentPoint != 0)
        // None of the decoys should have been mutated.
        assertFalse(session.callLog.any { it.startsWith("shape:") })

        // Now stream the real rezzed prim near rezTarget with FLAGS_CREATE_SELECTED.
        session.emitSimObject(
            localId = realLocalId,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = Vec3(target.x + 0.5f, target.y, target.z),
            params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
        )
        job.join()

        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(listOf(realLocalId), completed.localIds)
        assertTrue(session.callLog.contains("rename:$realLocalId:MyBox"))
        assertFalse(session.callLog.any { it.contains(":$otherResidentLocalId") })
        assertFalse(session.callLog.any { it.contains(":$childLocalId") })
        assertFalse(session.callLog.any { it.contains(":$attachmentLocalId") })
        assertFalse(session.callLog.any { it.contains(":$distantLocalId") })
        assertEquals(listOf(realLocalId), session.deselectedLocalIds)
    }

    @Test
    fun createSelectedRootPrimNearTargetMatchesImmediatelyWithoutInspect() = runTest {
        val session = FakeStudioPlanRezSession()
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "FastBuild",
            prims = listOf(StudioPlanPrim(name = "QuickBox", preset = PrimPreset.BOX)),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(listOf(1001L), completed.localIds)
        assertEquals(listOf(SimObject.FLAGS_CREATE_SELECTED), session.sentAddFlags)
        assertTrue("Expected zero inspectObject calls, got ${session.inspectedLocalIds}", session.inspectedLocalIds.isEmpty())
        assertEquals(listOf(1001L), session.deselectedLocalIds)
    }

    @Test
    fun fallbackInspectsNearbyRootPrimsAndMatchesOnlyOnceOwnerAndShapeConfirmed() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val otherCylinderId = 3001L
        val otherCylinderFullId = UUID(0x7777, otherCylinderId)
        val selfBoxId = 3002L
        val selfBoxFullId = UUID(0x7777, selfBoxId)
        val selfCylinderId = 3003L
        val selfCylinderFullId = UUID(0x7777, selfCylinderId)

        val inspectedAll = CompletableDeferred<Unit>()
        session.onInspectObject = { localId ->
            if (localId == otherCylinderId) {
                session.emitObjectOwnerProperty(otherCylinderFullId, OTHER_ID)
            } else if (localId == selfBoxId) {
                session.emitObjectOwnerProperty(selfBoxFullId, SELF_ID)
            }
            if (
                otherCylinderId in session.inspectedLocalIds &&
                selfBoxId in session.inspectedLocalIds &&
                selfCylinderId in session.inspectedLocalIds
            ) {
                val _ = inspectedAll.complete(Unit)
            }
        }
        session.onRezPrim = { _, _ ->
            // Simulator omits FLAGS_CREATE_SELECTED on all three nearby unseen root prims.
            session.emitSimObject(
                localId = otherCylinderId,
                fullId = otherCylinderFullId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.CYLINDER.pathCurve, profileCurve = PrimPreset.CYLINDER.profileCurve),
            )
            session.emitSimObject(
                localId = selfBoxId,
                fullId = selfBoxFullId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
            )
            session.emitSimObject(
                localId = selfCylinderId,
                fullId = selfCylinderFullId,
                updateFlags = 0L,
                position = Vec3(target.x + 1.0f, target.y, target.z),
                params = PrimParams(pathCurve = PrimPreset.CYLINDER.pathCurve, profileCurve = PrimPreset.CYLINDER.profileCurve),
            )
        }

        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 5_000L)
        val plan = StudioPlan(
            name = "OpenSimFallback",
            prims = listOf(StudioPlanPrim(name = "Pillar", preset = PrimPreset.CYLINDER)),
        )

        var outcome: StudioPlanRezOutcome? = null
        val job = launch {
            outcome = coordinator.rezPlan(plan)
        }

        inspectedAll.await()
        // Before selfCylinderId's owner is confirmed, no prim should have been mutated yet.
        assertFalse(session.callLog.any { it.startsWith("shape:") })
        // Each nearby unseen root prim should be inspected at most once.
        assertEquals(3, session.inspectedLocalIds.size)
        assertEquals(setOf(otherCylinderId, selfBoxId, selfCylinderId), session.inspectedLocalIds.toSet())

        // Confirm ownership via ObjectProperties for selfCylinderId.
        session.emitObjectOwnerProperty(selfCylinderFullId, SELF_ID)
        job.join()

        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(listOf(selfCylinderId), completed.localIds)
        assertTrue(session.callLog.contains("rename:$selfCylinderId:Pillar"))
        assertFalse(session.callLog.any { it.contains(":$otherCylinderId") })
        assertFalse(session.callLog.any { it.contains(":$selfBoxId") })
        assertEquals(listOf(selfCylinderId), session.deselectedLocalIds)
    }

    @Test
    fun fallbackMatchesWhenSceneStoreApplyObjectOwnerConfirmsOwnership() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val realId = 4001L
        val realFullId = UUID(0x8888, realId)
        val inspected = CompletableDeferred<Unit>()
        session.onInspectObject = { localId ->
            if (localId == realId) {
                val _ = inspected.complete(Unit)
            }
        }
        session.onRezPrim = { _, _ ->
            session.emitSimObject(
                localId = realId,
                fullId = realFullId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.SPHERE.pathCurve, profileCurve = PrimPreset.SPHERE.profileCurve),
            )
        }

        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 5_000L)
        val plan = StudioPlan(
            name = "ApplyOwnerFallback",
            prims = listOf(StudioPlanPrim(name = "Orb", preset = PrimPreset.SPHERE)),
        )

        var outcome: StudioPlanRezOutcome? = null
        val job = launch {
            outcome = coordinator.rezPlan(plan)
        }

        inspected.await()
        session.scene.applyObjectOwner(realFullId, SELF_ID)
        job.join()

        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(listOf(realId), completed.localIds)
        assertEquals(listOf(realId), session.inspectedLocalIds)
        assertEquals(listOf(realId), session.deselectedLocalIds)
    }

    @Test
    fun unrelatedOrUnownedPrimsTimeOutWithZeroMutations() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val unownedId = 5001L
        val otherOwnerId = 5002L
        val otherOwnerFullId = UUID(0x9999, otherOwnerId)
        val childId = 5003L
        val attachmentId = 5004L

        session.onRezPrim = { _, _ ->
            session.emitSimObject(
                localId = unownedId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
            )
            session.emitSimObject(
                localId = otherOwnerId,
                fullId = otherOwnerFullId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
            )
            session.emitObjectOwnerProperty(otherOwnerFullId, OTHER_ID)
            session.emitSimObject(
                localId = childId,
                parent = 777L,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
            session.emitSimObject(
                localId = attachmentId,
                state = 0x10,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
        }

        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 50L)
        val plan = StudioPlan(
            name = "DroppedRez",
            prims = listOf(
                StudioPlanPrim(name = "TargetPrim", preset = PrimPreset.BOX),
                StudioPlanPrim(name = "SecondPrim", preset = PrimPreset.BOX),
            ),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Failed, got $outcome", outcome is StudioPlanRezOutcome.Failed)
        val failed = outcome as StudioPlanRezOutcome.Failed
        assertEquals(0, failed.rezzedCount)
        assertTrue(failed.localIds.isEmpty())
        assertEquals(StudioPlanRezFailureReason.ObjectUpdateTimedOut("TargetPrim"), failed.failureReason)
        assertEquals(listOf("rezPrim:BOX->1001"), session.callLog)
        assertTrue(session.sentLinkCalls.isEmpty())
        assertTrue(session.deselectedLocalIds.isEmpty())
    }

    @Test
    fun readProjectEnforcesPfsReadLimitsAndLegacyJsonFallback() {
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-limit", projectName = "Too Many Prims"),
            prims = List(4) { idx ->
                LocalScenePrim(localId = (idx + 1).toLong(), name = "P$idx", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f)
            },
        )
        val zipBytes = ByteArrayOutputStream().also { PrimforgeProjectCodec.write(project, it) }.toByteArray()
        val limitErr = runCatching {
            StudioPlanCodec.readProject(ByteArrayInputStream(zipBytes), limits = PfsReadLimits(maxPrims = 2))
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.InvalidArchive, limitErr?.failure)

        val legacyJson = """{"version":1,"name":"Legacy Bench","prims":[{"name":"Plank"}]}"""
        val legacyProject = StudioPlanCodec.readProject(ByteArrayInputStream(legacyJson.toByteArray(Charsets.UTF_8)))
        assertEquals("Legacy Bench", legacyProject.manifest.projectName)
        assertEquals(1, legacyProject.prims.size)
        assertEquals("Plank", legacyProject.prims[0].name)
    }

    @Test
    fun preflightCompatibilitySummaryDeterministicallyWarnsForNonWireProperties() {
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-compat", projectName = "FX Fountain"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Sign",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    text = "Click to sit",
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "Waterfall",
                    x = 128f,
                    y = 129f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 2f,
                    textureAnim = TextureAnimParams(mode = 1, face = 0, sizeX = 1, sizeY = 1, start = 0f, length = 1f, rate = 2f),
                    particles = ParticleParams(
                        partFlags = 0L,
                        pattern = 1,
                        maxAge = 0f,
                        startAge = 0f,
                        innerAngle = 0f,
                        outerAngle = 0.5f,
                        burstRate = 0.1f,
                        burstRadius = 0.2f,
                        burstSpeedMin = 0.5f,
                        burstSpeedMax = 1.0f,
                        burstPartCount = 4,
                        angularVelocity = Vec3.ZERO,
                        partAcceleration = Vec3(0f, 0f, -1f),
                        textureId = Llsd.NIL_UUID,
                        targetId = Llsd.NIL_UUID,
                        dataFlags = 0L,
                        partMaxAge = 2f,
                        startColor = floatArrayOf(1f, 1f, 1f, 1f),
                        endColor = floatArrayOf(1f, 1f, 1f, 0f),
                        startScaleX = 0.2f,
                        startScaleY = 0.2f,
                        endScaleX = 0.4f,
                        endScaleY = 0.4f,
                    ),
                ),
            ),
        )

        val summary = evaluateProjectCompatibility(project)
        assertTrue(summary.hasWarnings)
        assertEquals(
            listOf(
                StudioPlanCompatibilityWarningKind.HOVER_TEXT,
                StudioPlanCompatibilityWarningKind.PARTICLES,
                StudioPlanCompatibilityWarningKind.TEXTURE_ANIMATION,
            ),
            summary.warnings.map { it.kind },
        )
        assertEquals(listOf("Sign"), summary.warnings[0].affectedPrimNames)
        assertEquals(listOf("Waterfall"), summary.warnings[1].affectedPrimNames)
        assertEquals(listOf("Waterfall"), summary.warnings[2].affectedPrimNames)
    }

    @Test
    fun rezzingPrimforgeProjectAppliesPbrMaterialsPhysicsProbesAnimeshAndClickActions() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_builder",
        )
        val matId = UUID.fromString("12345678-1111-4222-8333-444444444444")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-pbr", projectName = "PBR Shrine"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Altar",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 2f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(matId),
                    physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL),
                    reflectionProbe = ReflectionProbeParams(ambiance = 0.5f, clipDistance = 8f, isBox = true),
                    isAnimesh = true,
                    clickAction = ClickAction.SIT,
                ),
            ),
            pbrMaterials = mapOf(matId to GltfMaterial(metallicFactor = 0.9f, roughnessFactor = 0.2f)),
        )

        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(10, quote.totalUploadPrice)
        assertEquals(1, quote.materialQuotesByLocalId.size)

        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            uploadBundledAssets = true,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.rezzedCount)
        assertEquals(1, completed.uploadedMaterialsCount)
        assertTrue(session.callLog.any { it.startsWith("uploadMat:") })
        assertTrue(session.callLog.any { it == "physics:1001:${ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL}" })
        assertTrue(session.callLog.any { it == "probe:1001:true" })
        assertTrue(session.callLog.any { it == "animesh:1001:true" })
        assertTrue(session.callLog.any { it == "clickAction:1001:${ClickAction.SIT}" })
        assertEquals(1, session.appliedFaceMaterials.size)
        assertEquals(1, session.flushedMaterialBatches)

        val savedManifest = coordinator.loadTrustedManifest(project)
        assertNotNull(savedManifest)
        assertEquals(1, savedManifest!!.prims.size)
        assertEquals(true, savedManifest.prims[1L]?.isLinksetRoot)
    }

    @Test
    fun midRezDisconnectPersistsManifestAndRetryResumesWithoutDuplicates() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_builder",
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-resume", projectName = "Three Prims"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Root", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 0L),
                LocalScenePrim(localId = 2L, name = "Left", x = 1f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L),
                LocalScenePrim(localId = 3L, name = "Right", x = -1f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L),
            ),
        )

        // Disconnect after 1st prim is confirmed, before 2nd prim starts.
        session.onRezPrim = { count, _ ->
            if (count == 2) {
                session.state.value = ConnectionState.DISCONNECTED
            }
        }
        val firstOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Interrupted, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Interrupted)
        val manifestAfterDisconnect = coordinator.loadTrustedManifest(project)
        assertEquals(2, manifestAfterDisconnect?.prims?.size)
        assertTrue(
            "Prim 1 completed property apply before disconnect",
            manifestAfterDisconnect?.prims?.get(1L)?.lastSyncedPropertyHash?.isNotEmpty() == true,
        )
        assertEquals(
            "Prim 2 disconnected before applyPrimProperties so lastSyncedPropertyHash must remain empty",
            "",
            manifestAfterDisconnect?.prims?.get(2L)?.lastSyncedPropertyHash,
        )

        // Reconnect and retry -> prim 1 is skipped, prim 2 is updated in place (properties applied),
        // only prim 3 is rezzed, then all 3 are linked.
        session.onRezPrim = null
        session.state.value = ConnectionState.CONNECTED
        val rezCallsBeforeResume = session.callLog.count { it.startsWith("rezPrim:") }
        assertEquals(2, rezCallsBeforeResume)

        val resumeOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $resumeOutcome", resumeOutcome is StudioPlanRezOutcome.Completed)
        val completed = resumeOutcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.rezzedCount)
        assertEquals(1, completed.updatedCount)
        assertEquals(1, completed.skippedCount)
        assertTrue(completed.linked)
        assertEquals(3, session.callLog.count { it.startsWith("rezPrim:") })
        assertTrue(session.callLog.any { it == "rename:1002:Left" })
        assertEquals(listOf(listOf(1001L, 1002L, 1003L)), session.sentLinkCalls)
        assertTrue(
            "Prim 2 should now have a populated lastSyncedPropertyHash",
            coordinator.loadTrustedManifest(project)?.prims?.get(2L)?.lastSyncedPropertyHash?.isNotEmpty() == true,
        )
    }

    @Test
    fun editingPreviouslyRezzedProjectUpdatesChangedPrimsInPlaceAndFlagsRemoteDriftAsConflict() = runTest {
        val session = FakeStudioPlanRezSession()
        val tempDir = Files.createTempDirectory("sync-manifest-test").toFile()
        val manifestStore = FileStudioBuildSyncManifestStore(tempDir)
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_builder",
        )
        val primA = LocalScenePrim(localId = 1L, name = "Wall A", x = 128f, y = 128f, z = 25f, sx = 2f, sy = 0.2f, sz = 3f, parentId = 0L)
        val primB = LocalScenePrim(localId = 2L, name = "Wall B", x = 2f, y = 0f, z = 0f, sx = 2f, sy = 0.2f, sz = 3f, parentId = 1L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-reconcile", projectName = "Studio Room"),
            prims = listOf(primA, primB),
        )

        val first = coordinator.rezOrReconcileTrustedProject(initialProject)
        assertTrue(first is StudioPlanRezOutcome.Completed)
        assertEquals(2, session.callLog.count { it.startsWith("rezPrim:") })

        // Edit only primB locally -> primA skipped, primB updated in place, zero new rezPrim calls.
        val editedProject = initialProject.copy(
            prims = listOf(
                primA,
                primB.copy(sz = 4.5f, clickAction = ClickAction.OPEN),
            ),
        )
        val updateOutcome = coordinator.rezOrReconcileTrustedProject(editedProject)
        assertTrue("Expected Completed, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        val updated = updateOutcome as StudioPlanRezOutcome.Completed
        assertEquals(0, updated.rezzedCount)
        assertEquals(1, updated.updatedCount)
        assertEquals(1, updated.skippedCount)
        assertEquals(2, session.callLog.count { it.startsWith("rezPrim:") })
        assertTrue(session.callLog.any { it == "clickAction:1002:${ClickAction.OPEN}" })

        // Simulate remote edit to live primA in SceneStore -> moving the linkset root shifts
        // both root primA and linked child primB in world space, so both report ConflictDetected!
        val liveA = session.scene.get(1001L)!!
        session.emitSimObject(
            localId = liveA.localId,
            fullId = liveA.fullId!!,
            position = Vec3(140f, 140f, 30f),
        )
        val conflictOutcome = coordinator.rezOrReconcileTrustedProject(editedProject)
        assertTrue("Expected ConflictDetected, got $conflictOutcome", conflictOutcome is StudioPlanRezOutcome.ConflictDetected)
        val conflict = conflictOutcome as StudioPlanRezOutcome.ConflictDetected
        assertEquals(listOf(1L, 2L), conflict.conflicts.map { it.prim.localId })

        // Explicit OVERWRITE_REMOTE restores both root and linked child back to their target transforms.
        val overwriteOutcome = coordinator.rezOrReconcileTrustedProject(
            project = editedProject,
            conflictResolution = StudioBuildConflictResolution.OVERWRITE_REMOTE,
        )
        assertTrue("Expected Completed, got $overwriteOutcome", overwriteOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(2, (overwriteOutcome as StudioPlanRezOutcome.Completed).updatedCount)

        // Account scope isolation: a different account sees no manifest.
        assertTrue(manifestStore.listForAccount("agni_other").isEmpty())
        assertEquals(1, manifestStore.listForAccount("agni_builder").size)
        val _ = tempDir.deleteRecursively()
    }

    private class RecordingManifestStore(
        private val delegate: StudioBuildSyncManifestStore,
    ) : StudioBuildSyncManifestStore by delegate {
        val saveThreads: MutableList<String> = Collections.synchronizedList(ArrayList())
        val savedManifests: MutableList<StudioBuildSyncManifest> = Collections.synchronizedList(ArrayList())

        override fun save(manifest: StudioBuildSyncManifest) {
            saveThreads += Thread.currentThread().name
            savedManifests += manifest
            delegate.save(manifest)
        }
    }

    private fun buildMultiAssetProject(
        projectId: String,
        textureCount: Int,
        materialCount: Int,
    ): Triple<PrimforgeProject, List<UUID>, List<UUID>> {
        val texIds = (0 until textureCount).map { idx ->
            UUID.fromString("10000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", idx + 1)}")
        }
        val matIds = (0 until materialCount).map { idx ->
            UUID.fromString("20000000-0000-4000-8000-${String.format(Locale.ROOT, "%012d", idx + 1)}")
        }
        val assets = LinkedHashMap<UUID, PfsBundledAsset>()
        for ((idx, texId) in texIds.withIndex()) {
            assets[texId] = PfsBundledAsset(
                id = texId,
                extension = "j2k",
                bytes = validTestJ2c(idx + 1),
                kind = PfsAssetKind.TEXTURE,
            )
        }
        val pbrMaterials = LinkedHashMap<UUID, GltfMaterial>()
        for ((idx, matId) in matIds.withIndex()) {
            val baseTex = texIds.getOrNull(idx)
            pbrMaterials[matId] = GltfMaterial(
                textures = if (baseTex != null) mapOf(TextureSlot.BASE_COLOR to baseTex) else emptyMap(),
                metallicFactor = 0.5f,
                roughnessFactor = 0.4f,
            )
        }
        val faces = LinkedHashMap<Int, FaceAppearance>()
        for ((idx, texId) in texIds.withIndex()) {
            faces[idx] = FaceAppearance(
                textureId = texId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            )
        }
        val prim = LocalScenePrim(
            localId = 1L,
            name = "MultiAssetRoot",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 2f,
            sy = 2f,
            sz = 2f,
            parentId = 0L,
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = texIds.firstOrNull() ?: FaceAppearance.BLANK_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = faces,
            ),
            materialIds = matIds,
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = projectId, projectName = "Multi-Asset Build"),
            prims = listOf(prim),
            assets = assets,
            pbrMaterials = pbrMaterials,
        )
        return Triple(project, texIds, matIds)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun quoteAndUploadRunBoundedParallelRespectingConcurrencyLimitAndPhaseBarrier() = runTest {
        val session = FakeStudioPlanRezSession()
        val recordingStore = RecordingManifestStore(InMemoryStudioBuildSyncManifestStore())
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = recordingStore,
            accountScope = "agni_builder",
        )
        val (project, texIds, matIds) = buildMultiAssetProject(
            projectId = "proj-bounded-parallel",
            textureCount = 8,
            materialCount = 4,
        )

        val quoteInFlight = AtomicInteger(0)
        val maxQuoteInFlight = AtomicInteger(0)
        session.onQuoteTexture = {
            val cur = quoteInFlight.incrementAndGet()
            maxQuoteInFlight.accumulateAndGet(cur, ::maxOf)
            try {
                delay(100L)
            } finally {
                quoteInFlight.decrementAndGet()
            }
        }
        session.onQuoteMaterial = {
            val cur = quoteInFlight.incrementAndGet()
            maxQuoteInFlight.accumulateAndGet(cur, ::maxOf)
            try {
                delay(100L)
            } finally {
                quoteInFlight.decrementAndGet()
            }
        }

        val quoteStart = testScheduler.currentTime
        val quoteSummary = coordinator.quoteAssetUploads(project)
        val quoteElapsed = testScheduler.currentTime - quoteStart

        assertEquals(8, quoteSummary.quotesByLocalId.size)
        assertEquals(4, quoteSummary.materialQuotesByLocalId.size)
        assertEquals(texIds, quoteSummary.quotesByLocalId.keys.toList())
        assertEquals(matIds, quoteSummary.materialQuotesByLocalId.keys.toList())
        assertEquals(120, quoteSummary.totalUploadPrice)
        assertEquals(4, maxQuoteInFlight.get())
        // 12 quotes at concurrency 4 -> 3 waves * 100ms = 300ms (vs 1200ms sequential).
        assertEquals(300L, quoteElapsed)

        val uploadInFlight = AtomicInteger(0)
        val maxUploadInFlight = AtomicInteger(0)
        val completedTextures = AtomicInteger(0)
        val materialSawAllTexturesCompleted = Collections.synchronizedList(ArrayList<Boolean>())
        val uploadedMaterialJson = Collections.synchronizedList(ArrayList<String>())

        session.onUploadTexture = { _, _ ->
            val cur = uploadInFlight.incrementAndGet()
            maxUploadInFlight.accumulateAndGet(cur, ::maxOf)
            try {
                delay(100L)
                completedTextures.incrementAndGet()
            } finally {
                uploadInFlight.decrementAndGet()
            }
        }
        session.onUploadMaterial = { _, bytes ->
            val cur = uploadInFlight.incrementAndGet()
            maxUploadInFlight.accumulateAndGet(cur, ::maxOf)
            materialSawAllTexturesCompleted += (completedTextures.get() == 8)
            uploadedMaterialJson += bytes.decodeToString()
            try {
                delay(100L)
            } finally {
                uploadInFlight.decrementAndGet()
            }
        }

        val progressEvents = ArrayList<StudioPlanRezProgress>()
        val uploadStart = testScheduler.currentTime
        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quoteSummary.quotesByLocalId,
            prequotedMaterialUploads = quoteSummary.materialQuotesByLocalId,
            approvedUploadFeeLinden = quoteSummary.totalUploadPrice,
            onProgress = { progressEvents += it },
        )
        val uploadElapsed = testScheduler.currentTime - uploadStart

        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(8, completed.uploadedTexturesCount)
        assertEquals(4, completed.uploadedMaterialsCount)
        assertEquals(1, completed.rezzedCount)
        assertEquals(4, maxUploadInFlight.get())
        // Phase 1 (8 / 4 = 200ms) + Phase 2 (4 / 4 = 100ms) = 300ms (vs 1200ms sequential).
        assertEquals(300L, uploadElapsed)
        // Strict Phase 1 -> Phase 2 barrier: every material upload saw all 8 textures completed.
        assertEquals(4, materialSawAllTexturesCompleted.size)
        assertTrue(materialSawAllTexturesCompleted.all { it })
        // Promoted texture UUIDs were rewritten into uploaded glTF material bytes.
        val manifest = coordinator.loadTrustedManifest(project)!!
        val promotedTextures = manifest.promotedTextureUuids()
        assertEquals(8, promotedTextures.size)
        assertEquals(4, manifest.promotedMaterialUuids().size)
        for (idx in 0 until 4) {
            val expectedServerTex = promotedTextures.getValue(texIds[idx]).toString()
            assertTrue(
                "Expected promoted texture UUID $expectedServerTex in uploaded material payload",
                uploadedMaterialJson.any { it.contains(expectedServerTex) },
            )
        }
        // Coalesced manifest saves: 1 after Phase 1 + 1 after Phase 2 + 1 immediate Phase 3 prim save
        // + 1 Phase 3.25 per-chunk live-hash save + 1 Phase 3.25 final synced-hash promotion = 5 (not 15).
        assertEquals(5, recordingStore.savedManifests.size)
        // Monotonic progress steps across concurrent uploads.
        assertTrue(progressEvents.isNotEmpty())
        for (i in 1 until progressEvents.size) {
            assertTrue(
                "Progress step regressed at index $i: ${progressEvents[i - 1].currentStep} -> ${progressEvents[i].currentStep}",
                progressEvents[i].currentStep >= progressEvents[i - 1].currentStep,
            )
            assertTrue(
                "Uploaded texture count regressed at index $i",
                progressEvents[i].uploadedTexturesCount >= progressEvents[i - 1].uploadedTexturesCount,
            )
            assertTrue(
                "Uploaded material count regressed at index $i",
                progressEvents[i].uploadedMaterialsCount >= progressEvents[i - 1].uploadedMaterialsCount,
            )
        }
    }

    @Test
    fun midPhaseFailurePersistsAlreadyPromotedAssetsOnIoAndRetrySkipsThem() = runTest {
        val session = FakeStudioPlanRezSession()
        val recordingStore = RecordingManifestStore(InMemoryStudioBuildSyncManifestStore())
        val fakeMainExecutor = Executors.newSingleThreadExecutor { Thread(it, "test-main-failure") }
        val fakeMainDispatcher = fakeMainExecutor.asCoroutineDispatcher()
        try {
            val coordinator = StudioPlanRezCoordinator(
                session = session,
                manifestStore = recordingStore,
                accountScope = "agni_builder",
            )
            val (project, texIds, _) = buildMultiAssetProject(
                projectId = "proj-mid-failure",
                textureCount = 6,
                materialCount = 0,
            )

            val uploadedNamesFirstRun = Collections.synchronizedList(ArrayList<String>())
            session.onUploadTexture = { name, bytes ->
                val ordinal = texIds.indexOfFirst { project.assets[it]?.bytes?.contentEquals(bytes) == true } + 1
                if (ordinal == 3) {
                    delay(50L)
                    throw IOException("Simulated capability 503 on $name")
                } else if (ordinal == 1 || ordinal == 2) {
                    delay(10L)
                    uploadedNamesFirstRun += name
                } else {
                    delay(200L)
                    uploadedNamesFirstRun += name
                }
            }

            val quote = coordinator.quoteAssetUploads(project)
            val failedOutcome = withContext(fakeMainDispatcher) {
                coordinator.rezOrReconcileTrustedProject(
                    project = project,
                    uploadBundledAssets = true,
                    prequotedTextureUploads = quote.quotesByLocalId,
                    prequotedMaterialUploads = quote.materialQuotesByLocalId,
                    approvedUploadFeeLinden = quote.totalUploadPrice,
                )
            }
            assertTrue("Expected Failed, got $failedOutcome", failedOutcome is StudioPlanRezOutcome.Failed)

            // Manifest flush in finally must have persisted Tex-1 and Tex-2 off the caller thread.
            assertTrue("Expected at least one manifest save on failure", recordingStore.saveThreads.isNotEmpty())
            assertTrue(
                "Manifest save must never run on caller's Main thread: ${recordingStore.saveThreads}",
                recordingStore.saveThreads.none { it == "test-main-failure" },
            )
            val savedAfterFailure = coordinator.loadTrustedManifest(project)
            assertNotNull(savedAfterFailure)
            val promotedBeforeRetry = savedAfterFailure!!.promotedTextureUuids()
            assertTrue("Expected >= 2 promoted textures persisted, got ${promotedBeforeRetry.size}", promotedBeforeRetry.size >= 2)

            // Retry with healthy session -> already-promoted textures must be skipped (zero duplicate uploads).
            val uploadedNamesRetry = Collections.synchronizedList(ArrayList<String>())
            session.onUploadTexture = { name, _ ->
                uploadedNamesRetry += name
            }
            val retryOutcome = coordinator.rezOrReconcileTrustedProject(
                project = project,
                uploadBundledAssets = true,
                prequotedTextureUploads = quote.quotesByLocalId,
                prequotedMaterialUploads = quote.materialQuotesByLocalId,
                approvedUploadFeeLinden = quote.totalUploadPrice,
            )
            assertTrue("Expected Completed on retry, got $retryOutcome", retryOutcome is StudioPlanRezOutcome.Completed)
            val completed = retryOutcome as StudioPlanRezOutcome.Completed
            assertEquals(6 - promotedBeforeRetry.size, completed.uploadedTexturesCount)
            assertEquals(6 - promotedBeforeRetry.size, uploadedNamesRetry.size)
            assertEquals(6, coordinator.loadTrustedManifest(project)!!.promotedTextureUuids().size)
        } finally {
            fakeMainDispatcher.close()
            fakeMainExecutor.shutdownNow()
        }
    }

    @Test
    fun midPhaseCancellationPersistsAlreadyPromotedAssetsOnIoAndRetrySkipsThem() = runTest {
        val session = FakeStudioPlanRezSession()
        val recordingStore = RecordingManifestStore(InMemoryStudioBuildSyncManifestStore())
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = recordingStore,
            accountScope = "agni_builder",
        )
        val (project, texIds, _) = buildMultiAssetProject(
            projectId = "proj-mid-cancel",
            textureCount = 6,
            materialCount = 0,
        )

        val twoSucceeded = CompletableDeferred<Unit>()
        val succeededCount = AtomicInteger(0)
        val holdOthers = CompletableDeferred<Unit>()
        session.onUploadTexture = { _, bytes ->
            val ordinal = texIds.indexOfFirst { project.assets[it]?.bytes?.contentEquals(bytes) == true } + 1
            if (ordinal == 1 || ordinal == 2) {
                if (succeededCount.incrementAndGet() == 2) {
                    twoSucceeded.complete(Unit)
                }
            } else {
                holdOthers.await()
            }
        }

        val quote = coordinator.quoteAssetUploads(project)
        val outcomeDeferred = CompletableDeferred<StudioPlanRezOutcome>()
        val job: Job = launch {
            outcomeDeferred.complete(
                coordinator.rezOrReconcileTrustedProject(
                    project = project,
                    uploadBundledAssets = true,
                    prequotedTextureUploads = quote.quotesByLocalId,
                    prequotedMaterialUploads = quote.materialQuotesByLocalId,
                    approvedUploadFeeLinden = quote.totalUploadPrice,
                ),
            )
        }
        twoSucceeded.await()
        // Wait briefly so Tex-1 and Tex-2 finish recording into promotedTextureMap before cancellation.
        delay(20L)
        job.cancel()
        val cancelledOutcome = outcomeDeferred.await()
        assertTrue("Expected Cancelled, got $cancelledOutcome", cancelledOutcome is StudioPlanRezOutcome.Cancelled)

        val savedAfterCancel = coordinator.loadTrustedManifest(project)
        assertNotNull("Expected manifest saved in finally on cancellation", savedAfterCancel)
        val promotedCount = savedAfterCancel!!.promotedTextureUuids().size
        assertTrue("Expected at least 2 promoted textures saved, got $promotedCount", promotedCount >= 2)

        // Retry completes remaining textures without re-uploading already-promoted ones.
        session.onUploadTexture = null
        val retryOutcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $retryOutcome", retryOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(6 - promotedCount, (retryOutcome as StudioPlanRezOutcome.Completed).uploadedTexturesCount)
        assertEquals(6, coordinator.loadTrustedManifest(project)!!.promotedTextureUuids().size)
    }

    @Test
    fun fileManifestStoreSaveNeverRunsOnCallerMainDispatcher() = runTest {
        val tempDir = Files.createTempDirectory("sync-manifest-io-dispatcher-test").toFile()
        val fakeMainExecutor = Executors.newSingleThreadExecutor { Thread(it, "test-main-ui-thread") }
        val fakeMainDispatcher = fakeMainExecutor.asCoroutineDispatcher()
        try {
            val fileStore = FileStudioBuildSyncManifestStore(tempDir)
            val recordingStore = RecordingManifestStore(fileStore)
            val session = FakeStudioPlanRezSession()
            val coordinator = StudioPlanRezCoordinator(
                session = session,
                manifestStore = recordingStore,
                accountScope = "agni_builder",
            )
            val (project, _, _) = buildMultiAssetProject(
                projectId = "proj-io-dispatcher",
                textureCount = 4,
                materialCount = 2,
            )

            val quote = coordinator.quoteAssetUploads(project)
            val outcome = withContext(fakeMainDispatcher) {
                coordinator.rezOrReconcileTrustedProject(
                    project = project,
                    uploadBundledAssets = true,
                    prequotedTextureUploads = quote.quotesByLocalId,
                    prequotedMaterialUploads = quote.materialQuotesByLocalId,
                    approvedUploadFeeLinden = quote.totalUploadPrice,
                )
            }
            assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
            // 1 save after Phase 1 + 1 save after Phase 2 + 1 immediate Phase 3 prim save
            // + 1 Phase 3.25 per-chunk live-hash save + 1 Phase 3.25 final synced-hash promotion = 5 saves.
            assertEquals(5, recordingStore.saveThreads.size)
            assertTrue(
                "FileStudioBuildSyncManifestStore.save ran on simulated Main thread: ${recordingStore.saveThreads}",
                recordingStore.saveThreads.none { it == "test-main-ui-thread" },
            )
            val reloaded = coordinator.loadTrustedManifest(project)
            assertNotNull(reloaded)
            assertEquals(4, reloaded!!.promotedTextureUuids().size)
            assertEquals(2, reloaded.promotedMaterialUuids().size)
        } finally {
            fakeMainDispatcher.close()
            fakeMainExecutor.shutdownNow()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun rezPlanPreservesVarregionCoordinatesBeyond256mAndClampsStandardRegion() = runTest {
        val varregionSession = FakeStudioPlanRezSession()
        varregionSession.region.value = RegionInfo(
            name = "Varregion 512",
            access = 21,
            handle = 0x10002000L,
            regionSizeX = 512f,
            regionSizeY = 512f,
        )
        varregionSession.agentPosition.value = Vec3(400f, 350f, 30f)

        val plan = StudioPlan(
            name = "Varregion Build",
            rootIndex = 0,
            prims = listOf(
                StudioPlanPrim(name = "Root", positionOffset = Vec3(0f, 0f, 0f)),
                StudioPlanPrim(name = "Child", positionOffset = Vec3(12f, 25f, 4f)),
            ),
        )

        val varOutcome = StudioPlanRezCoordinator(varregionSession).rezPlan(
            plan = plan,
            anchorOverride = Vec3(400f, 350f, 30f),
        )
        assertTrue("Expected Completed, got $varOutcome", varOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(
            listOf(
                1001L to Vec3(400f, 350f, 30f),
                1002L to Vec3(412f, 375f, 34f),
            ),
            varregionSession.sentTransforms,
        )

        // Standard 256m region still clamps X/Y to 256f while keeping Z within 0f..4096f.
        val standardSession = FakeStudioPlanRezSession()
        val stdOutcome = StudioPlanRezCoordinator(standardSession).rezPlan(
            plan = plan,
            anchorOverride = Vec3(400f, 350f, 30f),
        )
        assertTrue("Expected Completed, got $stdOutcome", stdOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(
            listOf(
                1001L to Vec3(256f, 256f, 30f),
                1002L to Vec3(256f, 256f, 34f),
            ),
            standardSession.sentTransforms,
        )
    }

    @Test
    fun multiPrimPhysicalAndTemporaryBuildDefersFlagsAndDeselectUntilAfterLink() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "Physical Vehicle",
            rootIndex = 0,
            prims = listOf(
                StudioPlanPrim(
                    name = "Chassis",
                    flags = StudioPlanFlags(
                        usePhysics = true,
                        isTemporary = false,
                        isPhantom = true,
                        castShadows = true,
                    ),
                ),
                StudioPlanPrim(
                    name = "Exhaust",
                    flags = StudioPlanFlags(
                        usePhysics = false,
                        isTemporary = true,
                        isPhantom = false,
                        castShadows = false,
                    ),
                ),
            ),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertTrue((outcome as StudioPlanRezOutcome.Completed).linked)

        val linkIdx = session.detailedEvents.indexOf("link:1001,1002")
        assertTrue("Expected linkObjects to be called", linkIdx >= 0)

        val preLinkEvents = session.detailedEvents.subList(0, linkIdx)
        val postLinkEvents = session.detailedEvents.subList(linkIdx + 1, session.detailedEvents.size)

        // Phase 2/3 placement must send usePhysics=false and isTemporary=false while preserving static flags.
        assertTrue(
            "Expected Chassis placement flags with physics=false, phantom=true, shadows=true; got $preLinkEvents",
            preLinkEvents.contains("flags:1001:phys=false:temp=false:phantom=true:shadows=true"),
        )
        assertTrue(
            "Expected Exhaust placement flags with temp=false, phantom=false, shadows=false; got $preLinkEvents",
            preLinkEvents.contains("flags:1002:phys=false:temp=false:phantom=false:shadows=false"),
        )
        assertFalse(
            "No physics=true or temp=true flags may be sent before linking: $preLinkEvents",
            preLinkEvents.any { it.contains("phys=true") || it.contains("temp=true") },
        )
        assertFalse(
            "deselectObject must not run before linking: $preLinkEvents",
            preLinkEvents.any { it.startsWith("deselect:") },
        )

        // Post-link events must apply deferred flags first, then deselect.
        assertEquals(
            listOf(
                "flags:1001:phys=true:temp=false:phantom=true:shadows=true",
                "flags:1002:phys=false:temp=true:phantom=false:shadows=false",
                "deselect:1001",
                "deselect:1002",
            ),
            postLinkEvents,
        )
    }

    @Test
    fun singlePrimPhysicalBuildAppliesFlagsAfterPlacementAndDeselectsLast() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "Temp Crate",
            prims = listOf(
                StudioPlanPrim(
                    name = "Crate",
                    flags = StudioPlanFlags(
                        usePhysics = true,
                        isTemporary = true,
                        isPhantom = false,
                        castShadows = true,
                    ),
                ),
            ),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertFalse((outcome as StudioPlanRezOutcome.Completed).linked)
        assertTrue(session.sentLinkCalls.isEmpty())
        assertEquals(
            listOf(
                "transform:1001",
                "flags:1001:phys=false:temp=false:phantom=false:shadows=true",
                "flags:1001:phys=true:temp=true:phantom=false:shadows=true",
                "deselect:1001",
            ),
            session.detailedEvents,
        )
    }

    @Test
    fun disconnectBeforeLinkingSkipsDeferredFlagFinalization() = runTest {
        val session = FakeStudioPlanRezSession()
        session.onRezPrim = { count, _ ->
            if (count == 1) {
                session.state.value = ConnectionState.DISCONNECTED
            }
        }
        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "Disconnected Physical Build",
            prims = listOf(
                StudioPlanPrim(
                    name = "Root",
                    flags = StudioPlanFlags(usePhysics = true, isTemporary = true),
                ),
                StudioPlanPrim(
                    name = "Child",
                    flags = StudioPlanFlags(usePhysics = true),
                ),
            ),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Interrupted, got $outcome", outcome is StudioPlanRezOutcome.Interrupted)
        assertTrue(session.sentLinkCalls.isEmpty())
        assertFalse(
            "Deferred physics/temporary flags must not run after disconnect",
            session.detailedEvents.any { it.contains("phys=true") || it.contains("temp=true") },
        )
    }

    @Test
    fun fileManifestStoreIsolatesShared128CharPrefixesAndRejectsMismatchedIdentities() {
        val tempDir = Files.createTempDirectory("sync-manifest-hash-test").toFile()
        try {
            val store = FileStudioBuildSyncManifestStore(tempDir)
            val sharedPrefix = "a".repeat(130)
            val accountA = "${sharedPrefix}_account_alpha"
            val accountB = "${sharedPrefix}_account_beta"
            val projectA = "${sharedPrefix}_project_one"
            val projectB = "${sharedPrefix}_project_two"
            val regionA = "${sharedPrefix}_region_north"
            val regionB = "${sharedPrefix}_region_south"

            val manifest1 = StudioBuildSyncManifest(
                accountScope = accountA,
                projectId = projectA,
                projectName = "Alpha One North",
                regionId = regionA,
            )
            val manifest2 = StudioBuildSyncManifest(
                accountScope = accountA,
                projectId = projectB,
                projectName = "Alpha Two South",
                regionId = regionB,
            )
            val manifest3 = StudioBuildSyncManifest(
                accountScope = accountB,
                projectId = projectA,
                projectName = "Beta One North",
                regionId = regionA,
            )
            store.save(manifest1)
            store.save(manifest2)
            store.save(manifest3)

            assertEquals("Alpha One North", store.load(accountA, projectA, regionA)?.projectName)
            assertEquals("Alpha Two South", store.load(accountA, projectB, regionB)?.projectName)
            assertEquals("Beta One North", store.load(accountB, projectA, regionA)?.projectName)
            assertEquals(2, store.listForAccount(accountA).size)
            assertEquals(1, store.listForAccount(accountB).size)

            // Plant a manifest with mismatched identity inside accountA's hashed directory.
            val accountADir = java.io.File(tempDir, FileStudioBuildSyncManifestStore.hashKey(accountA))
            val forgedFile = java.io.File(
                accountADir,
                "${FileStudioBuildSyncManifestStore.hashKey("proj-forged")}__${FileStudioBuildSyncManifestStore.hashKey("region-forged")}.json",
            )
            forgedFile.writeText(
                """{"schemaVersion":1,"accountScope":"wrong_account","projectId":"wrong_project","projectName":"Forged","regionId":"wrong_region"}""",
                Charsets.UTF_8,
            )
            assertEquals(null, store.load(accountA, "proj-forged", "region-forged"))
            assertFalse(store.listForAccount(accountA).any { it.projectName == "Forged" })
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun multiRootProjectLinksEachRootOnlyWithOwnChildrenAndResumesUnlinkedLinksets() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_multiroot",
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-multi-root", projectName = "Compound"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Root A", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 0L),
                LocalScenePrim(localId = 2L, name = "Child A1", x = 1f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f, parentId = 1L),
                LocalScenePrim(localId = 3L, name = "Root B", x = 132f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 0L),
                LocalScenePrim(localId = 4L, name = "Child B1", x = 1f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f, parentId = 3L),
                LocalScenePrim(localId = 5L, name = "Child B2", x = 2f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f, parentId = 3L),
                LocalScenePrim(localId = 6L, name = "Standalone C", x = 136f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f, parentId = 0L),
            ),
        )

        // Simulate first run where ObjectLink was not yet processed by the simulator (parentId remains 0L).
        session.autoApplyLinkToScene = false
        val first = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $first", first is StudioPlanRezOutcome.Completed)
        val completed = first as StudioPlanRezOutcome.Completed
        assertFalse("Sending ObjectLink without confirmation is not linked", completed.linked)
        assertEquals(2, completed.unconfirmedLinksetCount)
        assertTrue(completed.hasLinksetWarnings)
        assertEquals(
            listOf(
                listOf(1001L, 1002L),
                listOf(1003L, 1004L, 1005L),
            ),
            session.sentLinkCalls,
        )

        // Resume run with zero newly rezzed prims while live children still have parentId = 0L
        // (simulating prior disconnect before linking) must still link both unlinked linksets.
        session.sentLinkCalls.clear()
        session.autoApplyLinkToScene = true
        val resumeUnlinked = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $resumeUnlinked", resumeUnlinked is StudioPlanRezOutcome.Completed)
        val resumedCompleted = resumeUnlinked as StudioPlanRezOutcome.Completed
        assertEquals(0, resumedCompleted.rezzedCount)
        assertTrue("Resume must link unlinked linksets even with 0 newly rezzed prims", resumedCompleted.linked)
        assertFalse(resumedCompleted.hasLinksetWarnings)
        assertEquals(
            listOf(
                listOf(1001L, 1002L),
                listOf(1003L, 1004L, 1005L),
            ),
            session.sentLinkCalls,
        )

        // Once children report parentId == rootLiveId in SceneStore, re-running skips linking.
        assertEquals(1001L, session.scene.get(1002L)?.parentId)
        assertEquals(1003L, session.scene.get(1004L)?.parentId)
        assertEquals(1003L, session.scene.get(1005L)?.parentId)
        session.sentLinkCalls.clear()
        val alreadyLinked = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $alreadyLinked", alreadyLinked is StudioPlanRezOutcome.Completed)
        assertFalse((alreadyLinked as StudioPlanRezOutcome.Completed).linked)
        assertTrue(session.sentLinkCalls.isEmpty())
    }

    @Test
    fun inPlaceUpdateClearsRemovedProjectorAndPbrMaterialAndChecksFlushResult() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_clear_props",
        )
        val spotlightTex = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val matId = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")
        val initialPrim = LocalScenePrim(
            localId = 1L,
            name = "Lamp",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            lightImage = LightImageParams(texture = spotlightTex, fov = 1.2f, focus = 0f, ambiance = 0f),
            materialIds = listOf(matId),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-clear-props", projectName = "Lamp"),
            prims = listOf(initialPrim),
        )

        // First run with flushMaterialUpdates() returning false must NOT persist lastSyncedPropertyHash.
        session.flushMaterialUpdatesResult = false
        val failedFlushOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $failedFlushOutcome", failedFlushOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(
            "Failed material flush must leave lastSyncedPropertyHash empty so next run retries",
            "",
            coordinator.loadTrustedManifest(project)?.prims?.get(1L)?.lastSyncedPropertyHash,
        )

        // Retry with flushMaterialUpdates() returning true applies properties in place and records synced hash.
        session.flushMaterialUpdatesResult = true
        val retryOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $retryOutcome", retryOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, (retryOutcome as StudioPlanRezOutcome.Completed).updatedCount)
        assertTrue(
            "Successful material flush should record lastSyncedPropertyHash",
            coordinator.loadTrustedManifest(project)?.prims?.get(1L)?.lastSyncedPropertyHash?.isNotEmpty() == true,
        )

        // Now remove the projector and clear face 0's PBR material to NIL_UUID.
        session.sentLightImages.clear()
        session.appliedFaceMaterials.clear()
        val clearedProject = project.copy(
            prims = listOf(
                initialPrim.copy(
                    lightImage = null,
                    materialIds = listOf(app.linkpoint.core.llsd.Llsd.NIL_UUID),
                ),
            ),
        )
        val clearOutcome = coordinator.rezOrReconcileTrustedProject(clearedProject)
        assertTrue("Expected Completed, got $clearOutcome", clearOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, (clearOutcome as StudioPlanRezOutcome.Completed).updatedCount)
        assertTrue(
            "Expected updateObjectLightImage(1001, null) to clear removed projector; got ${session.sentLightImages}",
            session.sentLightImages.any { it.first == 1001L && it.second == null },
        )
        assertTrue(
            "Expected queueFaceMaterialApply(..., 0, NIL_UUID) to clear removed PBR material; got ${session.appliedFaceMaterials}",
            session.appliedFaceMaterials.any { it.second == 0 && it.third == app.linkpoint.core.llsd.Llsd.NIL_UUID },
        )
    }

    private fun testLocalPrim(
        localId: Long,
        name: String,
        parentId: Long = 0L,
    ): LocalScenePrim = LocalScenePrim(
        localId = localId,
        name = name,
        x = if (parentId == 0L) 128f else 0f,
        y = if (parentId == 0L) 128f else 0f,
        z = if (parentId == 0L) 25f else 0f,
        sx = 1f,
        sy = 1f,
        sz = 1f,
        parentId = parentId,
    )

    @Test
    fun preflightBlocksLinksetOver255PrimsAndAllowsMultipleSmallerLinksets() {
        val oversizedPrims = (1..256).map { idx ->
            testLocalPrim(
                localId = idx.toLong(),
                name = "Prim $idx",
                parentId = if (idx == 1) 0L else 1L,
            ).let { prim -> if (idx == 256) prim.copy(x = 256f) else prim }
        }
        val oversizedProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-oversized", projectName = "Oversized Linkset"),
            prims = oversizedPrims,
        )
        val blocked = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = defaultParcel(maxPrims = 1000, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = oversizedProject,
        )
        assertFalse("Expected oversized linkset to block preflight", blocked.canRez)
        assertTrue(
            "Expected LinksetLimitExceeded(256, 255), got ${blocked.blockers}",
            blocked.blockers.contains(StudioPlanPreflightBlocker.LinksetLimitExceeded(primCount = 256, maxPrims = 255)),
        )

        // An already-blocked oversized group must not enter the quadratic distance check.
        assertTrue(blocked.blockers.none { it is StudioPlanPreflightBlocker.LinksetDistanceExceeded })

        // Two independent 150-prim linksets (300 prims total) stay under 255 per linkset and pass.
        val twoLinksets = buildList {
            for (idx in 1..150) {
                add(testLocalPrim(localId = idx.toLong(), name = "A$idx", parentId = if (idx == 1) 0L else 1L))
            }
            for (idx in 151..300) {
                add(testLocalPrim(localId = idx.toLong(), name = "B$idx", parentId = if (idx == 151) 0L else 151L))
            }
        }
        val splitProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-split", projectName = "Two Linksets"),
            prims = twoLinksets,
        )
        val allowed = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = defaultParcel(maxPrims = 1000, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = splitProject,
        )
        assertTrue("Expected two 150-prim linksets to pass preflight, got ${allowed.blockers}", allowed.canRez)
    }

    @Test
    fun preflightBlocksLinksetExceeding54mAndAllowsValidOrUnlinkedBuilds() {
        // Linked child placed 56 m from root in region coordinates -> blocked with LinksetDistanceExceeded.
        val wideProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-wide-linkset", projectName = "Wide Linkset"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Root",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "Far Child",
                    x = 184f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 1L,
                ),
            ),
        )
        val blocked = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = defaultParcel(maxPrims = 1000, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = wideProject,
        )
        assertFalse("Expected >54m linkset to block preflight", blocked.canRez)
        val distanceBlocker = blocked.blockers.filterIsInstance<StudioPlanPreflightBlocker.LinksetDistanceExceeded>()
            .singleOrNull()
        assertNotNull("Expected LinksetDistanceExceeded blocker, got ${blocked.blockers}", distanceBlocker)
        assertEquals(56f, distanceBlocker!!.maxDistanceMeters, 1e-3f)
        assertEquals(LinksetRules.MAX_LINK_DISTANCE_METERS, distanceBlocker.maxAllowedMeters, 0f)

        // Parent-local project with two children at -30 m and +30 m from root (60 m span) -> blocked.
        val oppositeChildrenProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-wide-children", projectName = "Wide Children"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Root",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "West Wing",
                    x = -30f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 1L,
                ),
                LocalScenePrim(
                    localId = 3L,
                    name = "East Wing",
                    x = 30f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 1L,
                ),
            ),
        )
        val oppositeBlocked = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = defaultParcel(maxPrims = 1000, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = oppositeChildrenProject,
        )
        assertFalse("Expected 60m child-to-child span to block preflight", oppositeBlocked.canRez)
        val oppositeBlocker = oppositeBlocked.blockers
            .filterIsInstance<StudioPlanPreflightBlocker.LinksetDistanceExceeded>()
            .singleOrNull()
        assertNotNull("Expected LinksetDistanceExceeded blocker, got ${oppositeBlocked.blockers}", oppositeBlocker)
        assertEquals(60f, oppositeBlocker!!.maxDistanceMeters, 1e-3f)

        // Two UNLINKED prims 100 m apart are separate objects and must pass preflight.
        val unlinkedFarProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-unlinked-far", projectName = "Unlinked Far"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Pillar A",
                    x = 50f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "Pillar B",
                    x = 150f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                ),
            ),
        )
        val unlinkedAllowed = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = defaultParcel(maxPrims = 1000, totalPrims = 0),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = unlinkedFarProject,
        )
        assertTrue("Expected unlinked prims >54m apart to pass preflight, got ${unlinkedAllowed.blockers}", unlinkedAllowed.canRez)
    }

    @Test
    fun planReconciliationSurfacesRemovedManifestPrimsWithSceneMetadata() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_removed_plan",
        )
        val prim1 = testLocalPrim(localId = 1L, name = "Root", parentId = 0L)
        val prim2 = testLocalPrim(localId = 2L, name = "Trim A", parentId = 1L)
        val prim3 = testLocalPrim(localId = 3L, name = "Trim B", parentId = 1L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-removed-plan", projectName = "Deck"),
            prims = listOf(prim1, prim2, prim3),
        )
        val first = coordinator.rezOrReconcileTrustedProject(initialProject)
        assertTrue("Expected Completed, got $first", first is StudioPlanRezOutcome.Completed)

        // Simulate prim 2 live & linked to prim 1 (1001), while prim 3 is already absent from SceneStore.
        val live2 = session.scene.get(1002L)!!
        session.emitSimObject(
            localId = live2.localId,
            fullId = live2.fullId!!,
            parent = 1001L,
            position = live2.position,
            params = live2.params,
        )
        // Remove prim 3 from SceneStore via KillObject.
        val killPayload = java.nio.ByteBuffer.allocate(5).order(java.nio.ByteOrder.LITTLE_ENDIAN).put(1.toByte()).putInt(1003).array()
        val _ = session.scene.process(Received(Msg.KillObject, killPayload))

        val shrunkProject = initialProject.copy(prims = listOf(prim1))
        val plan = coordinator.planTrustedReconciliation(shrunkProject)!!
        assertEquals(2, plan.removedCount)
        assertEquals(1, plan.liveRemovedCount)
        assertTrue(plan.hasRemovals)

        val removed2 = plan.removedItems.first { it.localPrimId == 2L }
        assertTrue(removed2.isLiveInScene)
        assertEquals(1002L, removed2.existingLocalId)
        assertEquals(1001L, removed2.liveParentId)

        val removed3 = plan.removedItems.first { it.localPrimId == 3L }
        assertFalse(removed3.isLiveInScene)
        assertNull(removed3.existingLocalId)
    }

    @Test
    fun reconcileRemovedPrimsDefaultsToUntrackOnlyAndPrunesManifest() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_untrack_only",
        )
        val prim1 = testLocalPrim(localId = 1L, name = "Root", parentId = 0L)
        val prim2 = testLocalPrim(localId = 2L, name = "Decorative", parentId = 1L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-untrack", projectName = "Porch"),
            prims = listOf(prim1, prim2),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)

        session.sentDelinkCalls.clear()
        session.sentDeleteCalls.clear()

        val shrunkProject = initialProject.copy(prims = listOf(prim1))
        val outcome = coordinator.rezOrReconcileTrustedProject(shrunkProject)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.deletedCount)
        assertEquals(1, completed.untrackedCount)
        assertTrue("UNTRACK_ONLY must never call deleteObject", session.sentDeleteCalls.isEmpty())
        assertTrue("UNTRACK_ONLY must never call delinkObjects for removed prims", session.sentDelinkCalls.isEmpty())

        val persisted = coordinator.loadTrustedManifest(shrunkProject)
        assertNotNull(persisted)
        assertEquals(setOf(1L), persisted!!.prims.keys)
    }

    @Test
    fun reconcileRemovedPrimsWithDeleteRemoteDelinksBeforeDeletingAndSkipsMissing() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_delete_remote",
        )
        val prim1 = testLocalPrim(localId = 1L, name = "Root", parentId = 0L)
        val prim2 = testLocalPrim(localId = 2L, name = "Linked Trim", parentId = 1L)
        val prim3 = testLocalPrim(localId = 3L, name = "Already Gone", parentId = 1L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-delete-remote", projectName = "Gazebo"),
            prims = listOf(prim1, prim2, prim3),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)

        // Mark prim 2 as currently linked to root 1001 in SceneStore, and remove prim 3 from SceneStore.
        val live2 = session.scene.get(1002L)!!
        session.emitSimObject(
            localId = live2.localId,
            fullId = live2.fullId!!,
            parent = 1001L,
            position = live2.position,
            params = live2.params,
        )
        val killPayload = java.nio.ByteBuffer.allocate(5).order(java.nio.ByteOrder.LITTLE_ENDIAN).put(1.toByte()).putInt(1003).array()
        val _ = session.scene.process(Received(Msg.KillObject, killPayload))

        session.detailedEvents.clear()
        session.sentDelinkCalls.clear()
        session.sentDeleteCalls.clear()

        val shrunkProject = initialProject.copy(prims = listOf(prim1))
        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = shrunkProject,
            deletionPolicy = StudioBuildDeletionPolicy.DELETE_REMOTE,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.deletedCount)
        assertEquals(1, completed.untrackedCount)
        assertEquals(listOf(listOf(1002L)), session.sentDelinkCalls)
        assertEquals(listOf(1002L), session.sentDeleteCalls)
        val delinkIdx = session.detailedEvents.indexOf("delink:1002")
        val deleteIdx = session.detailedEvents.indexOf("delete:1002")
        assertTrue("Expected delink before delete, events=${session.detailedEvents}", delinkIdx >= 0 && deleteIdx > delinkIdx)

        val persisted = coordinator.loadTrustedManifest(shrunkProject)
        assertNotNull(persisted)
        assertEquals(setOf(1L), persisted!!.prims.keys)
    }

    @Test
    fun reconcileRemovedPrimsWithDeleteRemoteRefusesDeleteWhileStillLinkedInScene() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_delete_guard",
        )
        val prim1 = testLocalPrim(localId = 1L, name = "Root", parentId = 0L)
        val prim2 = testLocalPrim(localId = 2L, name = "Stuck Child", parentId = 1L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-delete-guard", projectName = "Guard"),
            prims = listOf(prim1, prim2),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)

        val live2 = session.scene.get(1002L)!!
        session.emitSimObject(
            localId = live2.localId,
            fullId = live2.fullId!!,
            parent = 1001L,
            position = live2.position,
            params = live2.params,
        )
        // Simulator does not confirm delink (SceneStore still shows parentId == 1001L).
        session.autoUpdateSceneOnDelink = false
        session.sentDelinkCalls.clear()
        session.sentDeleteCalls.clear()

        val shrunkProject = initialProject.copy(prims = listOf(prim1))
        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = shrunkProject,
            deletionPolicy = StudioBuildDeletionPolicy.DELETE_REMOTE,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(listOf(listOf(1002L)), session.sentDelinkCalls)
        assertTrue("Must NOT call deleteObject while SceneStore still shows prim linked", session.sentDeleteCalls.isEmpty())
        assertEquals(0, completed.deletedCount)
    }

    @Test
    fun deleteRemoteDoesNotDelinkOrDeleteReusedLocalIdAfterReconcilePlan() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_reused_before_delete",
        )
        val root = testLocalPrim(1L, "Root")
        val removed = testLocalPrim(2L, "Removed", parentId = 1L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-reused-before-delete", projectName = "Guard"),
            prims = listOf(root, removed),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(project) is StudioPlanRezOutcome.Completed)
        val replacement = UUID.randomUUID()
        session.onRezPrim = { _, _ ->
            val killPayload = java.nio.ByteBuffer.allocate(5).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .put(1.toByte()).putInt(1002).array()
            val _ = session.scene.process(Received(Msg.KillObject, killPayload))
            session.emitSimObject(localId = 1002L, fullId = replacement, parent = 1001L)
        }
        session.sentDelinkCalls.clear()
        session.sentDeleteCalls.clear()
        val shrunk = project.copy(prims = listOf(root, testLocalPrim(3L, "New prim")))
        val result = coordinator.rezOrReconcileTrustedProject(shrunk, deletionPolicy = StudioBuildDeletionPolicy.DELETE_REMOTE)
        assertTrue("Expected Completed, got $result", result is StudioPlanRezOutcome.Completed)
        assertEquals(0, (result as StudioPlanRezOutcome.Completed).deletedCount)
        assertTrue(session.sentDelinkCalls.none { 1002L in it })
        assertTrue(session.sentDeleteCalls.isEmpty())
        assertEquals(replacement, session.scene.get(1002L)?.fullId)
        assertTrue(coordinator.loadTrustedManifest(shrunk)!!.prims.containsKey(2L))
    }

    @Test
    fun deleteRemoteUntracksPreDeletedPrimWhenRecycledLocalIdHoldsUnrelatedFullId() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_recycled_predeleted",
        )
        val root = testLocalPrim(1L, "Root")
        val removed = testLocalPrim(2L, "Removed", parentId = 1L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-recycled-predeleted", projectName = "Recycled"),
            prims = listOf(root, removed),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(project) is StudioPlanRezOutcome.Completed)

        // Prim 2 is deleted in-world before sync, and the simulator recycles localId 1002 for an unrelated object.
        val killPayload = java.nio.ByteBuffer.allocate(5).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put(1.toByte()).putInt(1002).array()
        val _ = session.scene.process(Received(Msg.KillObject, killPayload))
        val unrelatedFullId = UUID.randomUUID()
        session.emitSimObject(localId = 1002L, fullId = unrelatedFullId, parent = 0L)

        session.sentDelinkCalls.clear()
        session.sentDeleteCalls.clear()
        val shrunk = project.copy(prims = listOf(root))
        val result = coordinator.rezOrReconcileTrustedProject(shrunk, deletionPolicy = StudioBuildDeletionPolicy.DELETE_REMOTE)
        assertTrue("Expected Completed, got $result", result is StudioPlanRezOutcome.Completed)
        val completed = result as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.deletedCount)
        assertEquals(1, completed.untrackedCount)
        assertTrue("Must NOT delink unrelated occupant at recycled localId", session.sentDelinkCalls.none { 1002L in it })
        assertTrue("Must NOT delete unrelated occupant at recycled localId", session.sentDeleteCalls.isEmpty())
        assertEquals(unrelatedFullId, session.scene.get(1002L)?.fullId)

        val persisted = coordinator.loadTrustedManifest(shrunk)
        assertNotNull(persisted)
        assertEquals(setOf(1L), persisted!!.prims.keys)

        val followUpPlan = coordinator.planTrustedReconciliation(shrunk)!!
        assertTrue("Follow-up reconcile must not re-emit untracked prim", followUpPlan.removedItems.isEmpty())
    }

    @Test
    fun deleteRemoteKeepsManifestEntryWhenRecycledLocalIdOccupantHasNullFullId() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_recycled_null_fullid",
        )
        val root = testLocalPrim(1L, "Root")
        val removed = testLocalPrim(2L, "Removed", parentId = 1L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-recycled-null-fullid", projectName = "Unhydrated"),
            prims = listOf(root, removed),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(project) is StudioPlanRezOutcome.Completed)

        // Prim 2 is deleted in-world before sync, and an unhydrated occupant holds localId 1002 with fullId == null.
        val killPayload = java.nio.ByteBuffer.allocate(5).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .put(1.toByte()).putInt(1002).array()
        val _ = session.scene.process(Received(Msg.KillObject, killPayload))
        session.scene.putObject(SimObject(localId = 1002L, fullId = null))
        assertNotNull(session.scene.get(1002L))
        assertNull(session.scene.get(1002L)?.fullId)

        session.sentDelinkCalls.clear()
        session.sentDeleteCalls.clear()
        val shrunk = project.copy(prims = listOf(root))
        val result = coordinator.rezOrReconcileTrustedProject(shrunk, deletionPolicy = StudioBuildDeletionPolicy.DELETE_REMOTE)
        assertTrue("Expected Completed, got $result", result is StudioPlanRezOutcome.Completed)
        val completed = result as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.deletedCount)
        assertEquals(0, completed.untrackedCount)
        assertTrue("Must NOT delink unhydrated occupant at localId 1002", session.sentDelinkCalls.none { 1002L in it })
        assertTrue("Must NOT delete unhydrated occupant at localId 1002", session.sentDeleteCalls.isEmpty())

        val persisted = coordinator.loadTrustedManifest(shrunk)
        assertNotNull(persisted)
        assertTrue("Manifest entry must remain tracked while occupant fullId is null", persisted!!.prims.containsKey(2L))
    }

    @Test
    fun deleteRemoteDoesNotDeleteReusedLocalIdAfterDelink() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_reused_after_delink",
        )
        val root = testLocalPrim(1L, "Root")
        val removed = testLocalPrim(2L, "Removed", parentId = 1L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-reused-after-delink", projectName = "Guard"),
            prims = listOf(root, removed),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(project) is StudioPlanRezOutcome.Completed)
        val live = session.scene.get(1002L)!!
        session.emitSimObject(localId = live.localId, fullId = live.fullId!!, parent = 1001L)
        val replacement = UUID.randomUUID()
        session.onDelink = {
            val killPayload = java.nio.ByteBuffer.allocate(5).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .put(1.toByte()).putInt(1002).array()
            val _ = session.scene.process(Received(Msg.KillObject, killPayload))
            session.emitSimObject(localId = 1002L, fullId = replacement)
        }
        session.sentDelinkCalls.clear()
        session.sentDeleteCalls.clear()
        val shrunk = project.copy(prims = listOf(root))
        val result = coordinator.rezOrReconcileTrustedProject(shrunk, deletionPolicy = StudioBuildDeletionPolicy.DELETE_REMOTE)
        assertTrue("Expected Completed, got $result", result is StudioPlanRezOutcome.Completed)
        assertEquals(0, (result as StudioPlanRezOutcome.Completed).deletedCount)
        assertEquals(listOf(listOf(1002L)), session.sentDelinkCalls)
        assertTrue(session.sentDeleteCalls.isEmpty())
        assertEquals(replacement, session.scene.get(1002L)?.fullId)
        assertTrue(coordinator.loadTrustedManifest(shrunk)!!.prims.containsKey(2L))
    }

    @Test
    fun phase4DelinksDetachedAndReparentedPrimsBeforeLinking() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_delink",
        )
        val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
        val door = testLocalPrim(localId = 2L, name = "Door", parentId = 1L)
        val lamp = testLocalPrim(localId = 3L, name = "Lamp", parentId = 1L)
        val rootB = testLocalPrim(localId = 4L, name = "Root B", parentId = 0L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase4-delink", projectName = "House"),
            prims = listOf(rootA, door, lamp, rootB),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)

        // Simulate current live linkset where door (1002) and lamp (1003) are both children of rootA (1001).
        for (liveId in listOf(1002L, 1003L)) {
            val live = session.scene.get(liveId)!!
            session.emitSimObject(
                localId = live.localId,
                fullId = live.fullId!!,
                parent = 1001L,
                position = live.position,
                params = live.params,
            )
        }

        // Now detach door (parentId = 0L) and re-parent lamp under rootB (parentId = 4L).
        session.detailedEvents.clear()
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()

        val updatedProject = initialProject.copy(
            prims = listOf(
                rootA,
                door.copy(parentId = 0L),
                lamp.copy(parentId = 4L),
                rootB,
            ),
        )
        val outcome = coordinator.rezOrReconcileTrustedProject(updatedProject)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertTrue("Expected re-linking for rootB + lamp", completed.linked)
        assertEquals(listOf(listOf(1002L, 1003L)), session.sentDelinkCalls)
        assertEquals(listOf(listOf(1004L, 1003L)), session.sentLinkCalls)
        val delinkIdx = session.detailedEvents.indexOf("delink:1002,1003")
        val linkIdx = session.detailedEvents.indexOf("link:1004,1003")
        assertTrue(
            "Expected delinkObjects before linkObjects, events=${session.detailedEvents}",
            delinkIdx >= 0 && linkIdx > delinkIdx,
        )
    }

    @Test
    fun phase4AwaitsDelayedDelinkBeforeLinkAndPersistsPostLinkHashWithZeroDrift() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 500L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_async_confirm",
        )
        val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
        val door = testLocalPrim(localId = 2L, name = "Door", parentId = 1L)
        val lamp = testLocalPrim(localId = 3L, name = "Lamp", parentId = 1L)
        val rootB = LocalScenePrim(
            localId = 4L,
            name = "Root B",
            x = 132f,
            y = 128f,
            z = 26f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 0L,
            rotation = Quat.fromEulerDegrees(0f, 0f, 45f),
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase4-async", projectName = "Async House"),
            prims = listOf(rootA, door, lamp, rootB),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)

        // Detach door (parentId = 0L) and re-parent lamp under rotated rootB with deferred physics flag.
        session.autoUpdateSceneOnDelink = false
        session.autoApplyLinkToScene = false
        session.detailedEvents.clear()
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()

        session.onDelink = { ids ->
            val _ = launch {
                delay(20L)
                for (id in ids) {
                    val existing = session.scene.get(id) ?: continue
                    val (worldPos, worldRot) = session.scene.worldTransform(existing)
                        ?: (existing.position to existing.rotation)
                    session.scene.updateObjectLocal(id) { obj ->
                        obj.copy(
                            parentId = 0L,
                            position = worldPos,
                            rotation = worldRot,
                        )
                    }
                }
                session.detailedEvents += "sim:delink-confirmed:${ids.joinToString(",")}"
            }
        }
        session.onLink = { ids ->
            val _ = launch {
                delay(20L)
                val rootId = ids.first()
                val root = session.scene.get(rootId)!!
                val (rootPos, rootRot) = session.scene.worldTransform(root) ?: (root.position to root.rotation)
                val rootRotInv = rootRot.normalized().inverse()
                for (childId in ids.drop(1)) {
                    val child = session.scene.get(childId) ?: continue
                    val (childWorldPos, childWorldRot) = session.scene.worldTransform(child)
                        ?: (child.position to child.rotation)
                    val localPos = rootRotInv.rotate(childWorldPos - rootPos)
                    val localRot = (rootRotInv * childWorldRot.normalized()).normalized()
                    session.scene.updateObjectLocal(childId) { obj ->
                        obj.copy(
                            parentId = rootId,
                            position = localPos,
                            rotation = localRot,
                        )
                    }
                }
                session.detailedEvents += "sim:link-confirmed:${ids.joinToString(",")}"
            }
        }

        val updatedProject = initialProject.copy(
            prims = listOf(
                rootA,
                door.copy(parentId = 0L),
                lamp.copy(parentId = 4L, updateFlags = 0x00000001L),
                rootB,
            ),
        )
        val outcome = coordinator.rezOrReconcileTrustedProject(updatedProject)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertTrue(completed.linked)
        assertEquals(listOf(listOf(1002L, 1003L)), session.sentDelinkCalls)
        assertEquals(listOf(listOf(1004L, 1003L)), session.sentLinkCalls)

        val delinkIdx = session.detailedEvents.indexOf("delink:1002,1003")
        val delinkConfirmedIdx = session.detailedEvents.indexOf("sim:delink-confirmed:1002,1003")
        val linkIdx = session.detailedEvents.indexOf("link:1004,1003")
        val linkConfirmedIdx = session.detailedEvents.indexOf("sim:link-confirmed:1004,1003")
        val phase5FlagIdx = session.detailedEvents.indexOfFirst { it.startsWith("flags:1003:phys=true") }
        assertTrue(
            "Expected strict delink -> delink-confirmed -> link -> link-confirmed -> phase5-flags ordering, events=${session.detailedEvents}",
            delinkIdx >= 0 &&
                delinkConfirmedIdx > delinkIdx &&
                linkIdx > delinkConfirmedIdx &&
                linkConfirmedIdx > linkIdx &&
                phase5FlagIdx > linkConfirmedIdx,
        )

        // Immediate re-plan must classify every prim as SKIP_UNCHANGED (zero false remote drift).
        val replan = coordinator.planTrustedReconciliation(updatedProject)!!
        assertEquals(
            listOf(
                StudioBuildReconcileActionKind.SKIP_UNCHANGED,
                StudioBuildReconcileActionKind.SKIP_UNCHANGED,
                StudioBuildReconcileActionKind.SKIP_UNCHANGED,
                StudioBuildReconcileActionKind.SKIP_UNCHANGED,
            ),
            replan.items.map { it.kind },
        )
    }

    @Test
    fun phase4DetachedOnlyPrimRefreshesManifestHashAfterDelayedDelink() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 500L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_detach_only",
        )
        val root = LocalScenePrim(
            localId = 1L,
            name = "Root",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 0L,
            rotation = Quat.fromEulerDegrees(0f, 0f, 30f),
        )
        val child = LocalScenePrim(
            localId = 2L,
            name = "Detaching Child",
            x = 130f,
            y = 129f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 1L,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase4-detach-only", projectName = "Detach Only"),
            prims = listOf(root, child),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)

        session.autoUpdateSceneOnDelink = false
        session.autoApplyLinkToScene = false
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        session.onDelink = { ids ->
            val _ = launch {
                delay(15L)
                for (id in ids) {
                    val existing = session.scene.get(id) ?: continue
                    val (worldPos, worldRot) = session.scene.worldTransform(existing)
                        ?: (existing.position to existing.rotation)
                    // Simulate simulator reporting detached world transform (with slight sim quantization).
                    session.scene.updateObjectLocal(id) { obj ->
                        obj.copy(
                            parentId = 0L,
                            position = worldPos + Vec3(0.01f, 0f, 0f),
                            rotation = worldRot,
                        )
                    }
                }
            }
        }

        val detachedProject = initialProject.copy(
            prims = listOf(root, child.copy(parentId = 0L)),
        )
        val outcome = coordinator.rezOrReconcileTrustedProject(detachedProject)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertFalse(completed.linked)
        assertEquals(listOf(listOf(1002L)), session.sentDelinkCalls)
        assertTrue(session.sentLinkCalls.isEmpty())

        // Detached prim's persisted hash must reflect post-delink SceneStore state with zero drift.
        val replan = coordinator.planTrustedReconciliation(detachedProject)!!
        assertEquals(
            listOf(
                StudioBuildReconcileActionKind.SKIP_UNCHANGED,
                StudioBuildReconcileActionKind.SKIP_UNCHANGED,
            ),
            replan.items.map { it.kind },
        )
    }

    @Test
    fun phase4SkipsLinkAndPreservesHashWhenDelinkTimesOut() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_delink_timeout",
        )
        val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
        val lamp = testLocalPrim(localId = 2L, name = "Lamp", parentId = 1L)
        val rootB = testLocalPrim(localId = 3L, name = "Root B", parentId = 0L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase4-timeout", projectName = "Timeout House"),
            prims = listOf(rootA, lamp, rootB),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)

        val preSyncLampHash = coordinator.loadTrustedManifest(initialProject)!!.prims[2L]!!.lastLivePropertyHash

        // Simulator drops ObjectDelink; SceneStore keeps lamp (1002) parented to rootA (1001).
        session.autoUpdateSceneOnDelink = false
        session.autoApplyLinkToScene = false
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()

        val updatedProject = initialProject.copy(
            prims = listOf(rootA, lamp.copy(parentId = 3L), rootB),
        )
        val outcome = coordinator.rezOrReconcileTrustedProject(updatedProject)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertFalse("Must not mark linked when linkObjects was skipped", completed.linked)
        assertEquals(listOf(listOf(1002L)), session.sentDelinkCalls)
        assertTrue(
            "Must skip linkObjects for groups with members still parented to another root",
            session.sentLinkCalls.isEmpty(),
        )
        assertEquals(
            preSyncLampHash,
            coordinator.loadTrustedManifest(updatedProject)!!.prims[2L]!!.lastLivePropertyHash,
        )
    }

    @Test
    fun phase4MissingOrReplacedMemberDoesNotConfirmDelinkOrReceiveLink() = runTest {
        for (replace in listOf(false, true)) {
            val session = FakeStudioPlanRezSession()
            val coordinator = StudioPlanRezCoordinator(
                session = session,
                rezObjectTimeoutMs = 50L,
                manifestStore = InMemoryStudioBuildSyncManifestStore(),
                accountScope = "agni_phase4_missing_member",
            )
            val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
            val lamp = testLocalPrim(localId = 2L, name = "Lamp", parentId = 1L)
            val rootB = testLocalPrim(localId = 3L, name = "Root B", parentId = 0L)
            val project = PrimforgeProject(
                manifest = PfsManifest(projectId = "proj-phase4-missing", projectName = "Missing member"),
                prims = listOf(rootA, lamp, rootB),
            )
            assertTrue(coordinator.rezOrReconcileTrustedProject(project) is StudioPlanRezOutcome.Completed)
            val oldHash = coordinator.loadTrustedManifest(project)!!.prims[2L]!!.lastLivePropertyHash
            session.autoUpdateSceneOnDelink = false
            session.sentLinkCalls.clear()
            session.onDelink = {
                val _ = session.scene.removeObjectLocal(1002L)
                if (replace) {
                    session.emitSimObject(localId = 1002L, fullId = UUID.randomUUID())
                }
            }
            val updated = project.copy(prims = listOf(rootA, lamp.copy(parentId = 3L), rootB))
            val result = coordinator.rezOrReconcileTrustedProject(updated) as StudioPlanRezOutcome.Completed
            assertFalse(result.linked)
            assertTrue(session.sentLinkCalls.isEmpty())
            assertEquals(oldHash, coordinator.loadTrustedManifest(updated)!!.prims[2L]!!.lastLivePropertyHash)
        }
    }

    @Test
    fun phase4MissingRootCannotConfirmLink() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoApplyLinkToScene = false
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_phase4_missing_root",
        )
        val root = testLocalPrim(localId = 1L, name = "Root", parentId = 0L)
        val child = testLocalPrim(localId = 2L, name = "Child", parentId = 1L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase4-missing-root", projectName = "Missing root"),
            prims = listOf(root, child),
        )
        session.onLink = {
            val childId = requireNotNull(session.scene.get(1002L)?.fullId)
            val _ = session.scene.removeObjectLocal(1001L)
            session.emitSimObject(localId = 1002L, fullId = childId, parent = 1001L)
        }
        val result = coordinator.rezOrReconcileProject(project) as StudioPlanRezOutcome.Completed
        assertFalse(result.linked)
        assertEquals(listOf(listOf(1001L, 1002L)), session.sentLinkCalls)
    }

    @Test
    fun phase4ReturnsInterruptedWhenDisconnectedDuringDelinkOrLinkConfirmation() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 500L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_disconnect",
        )
        val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
        val lamp = testLocalPrim(localId = 2L, name = "Lamp", parentId = 1L)
        val rootB = testLocalPrim(localId = 3L, name = "Root B", parentId = 0L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase4-disconnect", projectName = "Disconnect House"),
            prims = listOf(rootA, lamp, rootB),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)
        val preSyncHashes = coordinator.loadTrustedManifest(initialProject)!!.prims.mapValues { it.value.lastLivePropertyHash }

        val updatedProject = initialProject.copy(
            prims = listOf(rootA, lamp.copy(parentId = 3L), rootB),
        )

        // 1. Disconnect while awaiting delink confirmation.
        session.autoUpdateSceneOnDelink = false
        session.autoApplyLinkToScene = false
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        session.onDelink = {
            val _ = launch {
                delay(10L)
                session.state.value = ConnectionState.DISCONNECTED
            }
        }
        val delinkDisconnect = coordinator.rezOrReconcileTrustedProject(updatedProject)
        assertTrue("Expected Interrupted on delink disconnect, got $delinkDisconnect", delinkDisconnect is StudioPlanRezOutcome.Interrupted)
        assertTrue("Must not call linkObjects after disconnect during delink wait", session.sentLinkCalls.isEmpty())
        assertEquals(
            preSyncHashes,
            coordinator.loadTrustedManifest(updatedProject)!!.prims.mapValues { it.value.lastLivePropertyHash },
        )

        // 2. Reconnect, confirm delink, then disconnect while awaiting link confirmation.
        session.state.value = ConnectionState.CONNECTED
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        session.onDelink = { ids ->
            val _ = launch {
                delay(10L)
                for (id in ids) {
                    val existing = session.scene.get(id) ?: continue
                    val (worldPos, worldRot) = session.scene.worldTransform(existing)
                        ?: (existing.position to existing.rotation)
                    session.scene.updateObjectLocal(id) { obj ->
                        obj.copy(parentId = 0L, position = worldPos, rotation = worldRot)
                    }
                }
            }
        }
        session.onLink = {
            val _ = launch {
                delay(10L)
                session.state.value = ConnectionState.DISCONNECTED
            }
        }
        val linkDisconnect = coordinator.rezOrReconcileTrustedProject(updatedProject)
        assertTrue("Expected Interrupted on link disconnect, got $linkDisconnect", linkDisconnect is StudioPlanRezOutcome.Interrupted)
        assertEquals(listOf(listOf(1003L, 1002L)), session.sentLinkCalls)
        assertEquals(
            preSyncHashes,
            coordinator.loadTrustedManifest(updatedProject)!!.prims.mapValues { it.value.lastLivePropertyHash },
        )
    }

    @Test
    fun inPlaceUpdateAndOverwriteSendParentRelativeChildTransformsWithRootFirstOrdering() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_linked_transforms",
        )
        val anchor = Vec3.ZERO
        // Intentionally list child BEFORE root in project.prims to verify Phase 3 root-first ordering.
        // Linked child stores parent-local offset and rotation matching LocalScenePrimMapper:
        // root at (128, 128, 25) rot +90 deg Z; world child (130, 128, 26) rot +45 deg Z
        // -> local pos = inv(+90 deg Z).rotate((2, 0, 1)) = (0, -2, 1), local rot = -45 deg Z.
        val initialRootRot = Quat.fromEulerDegrees(0f, 0f, 90f)
        val initialChildLocalRot = Quat.fromEulerDegrees(0f, 0f, -45f)
        val initialChild = LocalScenePrim(
            localId = 2L,
            name = "Arm",
            x = 0f,
            y = -2f,
            z = 1f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 2f,
            parentId = 1L,
            rotation = initialChildLocalRot,
        )
        val initialRoot = LocalScenePrim(
            localId = 1L,
            name = "Torso",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 0L,
            rotation = initialRootRot,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-linked-xform", projectName = "Rotated Linkset"),
            prims = listOf(initialChild, initialRoot),
        )

        val firstOutcome = coordinator.rezOrReconcileTrustedProject(
            project = initialProject,
            anchorOverride = anchor,
            relativeToRoot = false,
        )
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        val rootLiveId = coordinator.loadTrustedManifest(initialProject)!!.prims[1L]!!.lastGridLocalId!!
        val childLiveId = coordinator.loadTrustedManifest(initialProject)!!.prims[2L]!!.lastGridLocalId!!
        assertEquals(rootLiveId, session.scene.get(childLiveId)?.parentId)
        val (initialChildWorldPos, initialChildWorldRot) = session.scene.interpolatedWorldTransform(
            session.scene.get(childLiveId)!!,
        )!!
        assertVec3Equals(Vec3(130f, 128f, 26f), initialChildWorldPos, 1e-3f)
        assertQuatEquivalent(Quat.fromEulerDegrees(0f, 0f, 45f), initialChildWorldRot, 1e-3f)

        // Update both root (move + rotate) and child (move + rotate) in place.
        // Updated root at (131, 130, 26) rot +90 deg Z; target world child (131, 134, 28) rot +180 deg Z
        // -> parent-local offset = inv(+90 deg Z).rotate((0, 4, 2)) = (4, 0, 2), local rot = +90 deg Z.
        session.sentTransformDetails.clear()
        val updatedRootRot = Quat.fromEulerDegrees(0f, 0f, 90f)
        val updatedChildLocalRot = Quat.fromEulerDegrees(0f, 0f, 90f)
        val updatedChildWorldRot = Quat.fromEulerDegrees(0f, 0f, 180f)
        val updatedProject = initialProject.copy(
            prims = listOf(
                initialChild.copy(x = 4f, y = 0f, z = 2f, rotation = updatedChildLocalRot),
                initialRoot.copy(x = 131f, y = 130f, z = 26f, rotation = updatedRootRot),
            ),
        )
        val updateOutcome = coordinator.rezOrReconcileTrustedProject(
            project = updatedProject,
            anchorOverride = anchor,
            relativeToRoot = false,
        )
        assertTrue("Expected Completed, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        val updated = updateOutcome as StudioPlanRezOutcome.Completed
        assertEquals(2, updated.updatedCount)

        // Root must be updated BEFORE child even though child appears first in project.prims.
        assertEquals(listOf(rootLiveId, childLiveId), session.sentTransformDetails.map { it.localId })

        // Child transform sent over wire must be parent-relative (not region-space) and must not
        // double-invert parent rotation: local pos (4, 0, 2) and local rot +90 deg Z.
        val childSent = session.sentTransformDetails[1]
        assertVec3Equals(Vec3(4f, 0f, 2f), childSent.position!!, 1e-3f)
        val childSentRot = Quat.fromPacked(
            childSent.rotationXyz!!.x,
            childSent.rotationXyz.y,
            childSent.rotationXyz.z,
        )
        assertQuatEquivalent(updatedChildLocalRot, childSentRot, 1e-3f)

        // Composing back via SceneStore.interpolatedWorldTransform must yield exact target world transform.
        val liveChild = session.scene.get(childLiveId)!!
        val (worldPos, worldRot) = session.scene.interpolatedWorldTransform(liveChild)!!
        assertVec3Equals(Vec3(131f, 134f, 28f), worldPos, 1e-3f)
        assertQuatEquivalent(updatedChildWorldRot, worldRot, 1e-3f)

        // Immediate re-plan must report SKIP_UNCHANGED for both prims.
        val postUpdatePlan = coordinator.planTrustedReconciliation(
            project = updatedProject,
            anchorOverride = anchor,
            relativeToRoot = false,
        )!!
        assertEquals(
            listOf(StudioBuildReconcileActionKind.SKIP_UNCHANGED, StudioBuildReconcileActionKind.SKIP_UNCHANGED),
            postUpdatePlan.items.map { it.kind },
        )

        // Now simulate remote drift on the child and recover via OVERWRITE_REMOTE.
        session.scene.updateObjectLocal(childLiveId) { it.copy(position = Vec3(9f, -3f, 5f)) }
        session.sentTransformDetails.clear()
        val overwriteOutcome = coordinator.rezOrReconcileTrustedProject(
            project = updatedProject,
            anchorOverride = anchor,
            conflictResolution = StudioBuildConflictResolution.OVERWRITE_REMOTE,
            relativeToRoot = false,
        )
        assertTrue("Expected Completed, got $overwriteOutcome", overwriteOutcome is StudioPlanRezOutcome.Completed)
        val liveChildAfterOverwrite = session.scene.get(childLiveId)!!
        val (restoredPos, restoredRot) = session.scene.interpolatedWorldTransform(liveChildAfterOverwrite)!!
        assertVec3Equals(Vec3(131f, 134f, 28f), restoredPos, 1e-3f)
        assertQuatEquivalent(updatedChildWorldRot, restoredRot, 1e-3f)
    }

    @Test
    fun linkedPhysicalTemporaryPbrBuildPersistsPostPhase5HashAndSkipsUnchangedOnReplan() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_post_phase5",
        )
        val matId = UUID.fromString("aaaaaaaa-1234-4567-89ab-000000000001")
        val rootFlags = StudioPlanFlags(
            usePhysics = true,
            isTemporary = true,
            isPhantom = false,
            castShadows = true,
        ).toUpdateFlags()
        val childFlags = StudioPlanFlags(
            usePhysics = true,
            isTemporary = false,
            isPhantom = true,
            castShadows = false,
        ).toUpdateFlags()
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-post-phase5", projectName = "Physical PBR Linkset"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Hull",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 2f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                    rotation = Quat.fromEulerDegrees(0f, 0f, 30f),
                    updateFlags = rootFlags,
                    materialIds = listOf(matId, Llsd.NIL_UUID),
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "Wing",
                    x = 2f,
                    y = 1f,
                    z = 1f,
                    sx = 1f,
                    sy = 2f,
                    sz = 0.2f,
                    parentId = 1L,
                    rotation = Quat.fromEulerDegrees(15f, 0f, 30f),
                    updateFlags = childFlags,
                    materialIds = listOf(Llsd.NIL_UUID, matId, Llsd.NIL_UUID),
                ),
            ),
            pbrMaterials = mapOf(matId to GltfMaterial(metallicFactor = 0.8f, roughnessFactor = 0.25f)),
        )

        val quote = coordinator.quoteAssetUploads(project)
        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertTrue(completed.linked)
        assertEquals(2, completed.rezzedCount)

        // Verify post-Phase-5 flags and optimistic materialIds are reflected in SceneStore and manifest hashes.
        val liveRoot = session.scene.get(1001L)!!
        val liveChild = session.scene.get(1002L)!!
        assertEquals(1001L, liveChild.parentId)
        assertTrue((liveRoot.updateFlags and 0x00000001L) != 0L)
        assertTrue((liveRoot.updateFlags and 0x00000010L) != 0L)
        assertTrue((liveChild.updateFlags and 0x00000001L) != 0L)
        assertTrue(liveRoot.materialIds.isNotEmpty())
        assertEquals(2, liveChild.materialIds.size)

        // Immediate re-plan must classify every prim as SKIP_UNCHANGED (zero false drift).
        val replan = coordinator.planTrustedReconciliation(project = project)!!
        assertEquals(
            listOf(StudioBuildReconcileActionKind.SKIP_UNCHANGED, StudioBuildReconcileActionKind.SKIP_UNCHANGED),
            replan.items.map { it.kind },
        )

        // Trailing NIL_UUID differences in SceneStore.materialIds must NOT cause false drift.
        session.scene.updateObjectLocal(1001L) { it.copy(materialIds = it.materialIds + Llsd.NIL_UUID) }
        val replanWithTrailingNil = coordinator.planTrustedReconciliation(project = project)!!
        assertEquals(
            listOf(StudioBuildReconcileActionKind.SKIP_UNCHANGED, StudioBuildReconcileActionKind.SKIP_UNCHANGED),
            replanWithTrailingNil.items.map { it.kind },
        )

        // Remotely modifying the linked child must still trigger CONFLICT_REMOTE_DRIFT on the child only.
        session.scene.updateObjectLocal(1002L) { it.copy(position = it.position + Vec3(0.5f, 0f, 0f)) }
        val driftPlan = coordinator.planTrustedReconciliation(project = project)!!
        assertEquals(StudioBuildReconcileActionKind.SKIP_UNCHANGED, driftPlan.items[0].kind)
        assertEquals(StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT, driftPlan.items[1].kind)
    }

    @Test
    fun legacyStudioPlanWithRotatedRootConvertsChildrenToParentLocalAndRezzesExactWorldTransforms() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_legacy_rotated",
        )
        val rootRot = Quat.fromEulerDegrees(0f, 0f, 90f)
        val childRot = Quat.fromEulerDegrees(0f, 0f, 135f)
        val plan = StudioPlan(
            name = "Rotated Arch",
            rootIndex = 0,
            prims = listOf(
                StudioPlanPrim(
                    name = "Base",
                    positionOffset = Vec3(1f, 2f, 0f),
                    rotation = rootRot,
                    scale = Vec3(2f, 1f, 1f),
                ),
                StudioPlanPrim(
                    name = "Pillar",
                    positionOffset = Vec3(1f, 5f, 2f),
                    rotation = childRot,
                    scale = Vec3(0.5f, 0.5f, 3f),
                ),
            ),
        )

        val project = plan.toPrimforgeProject()
        assertEquals(2, project.prims.size)
        val projectRoot = project.prims[0]
        val projectChild = project.prims[1]
        assertEquals(0L, projectRoot.parentId)
        assertEquals(projectRoot.localId, projectChild.parentId)
        // World delta = (0, 3, 2); inv(+90 deg Z).rotate((0, 3, 2)) = (3, 0, 2); local rot = +45 deg Z.
        assertVec3Equals(Vec3(3f, 0f, 2f), Vec3(projectChild.x, projectChild.y, projectChild.z), 1e-3f)
        assertQuatEquivalent(Quat.fromEulerDegrees(0f, 0f, 45f), projectChild.rotation, 1e-3f)

        val anchor = Vec3(100f, 110f, 25f)
        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            anchorOverride = anchor,
            relativeToRoot = false,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertTrue(completed.linked)
        assertEquals(2, completed.rezzedCount)

        val manifest = coordinator.loadTrustedManifest(project)!!
        val liveRoot = session.scene.get(manifest.prims[projectRoot.localId]!!.lastGridLocalId!!)!!
        val liveChild = session.scene.get(manifest.prims[projectChild.localId]!!.lastGridLocalId!!)!!
        assertEquals(liveRoot.localId, liveChild.parentId)

        val (rootWorldPos, rootWorldRot) = session.scene.worldTransform(liveRoot)!!
        val (childWorldPos, childWorldRot) = session.scene.worldTransform(liveChild)!!
        assertVec3Equals(Vec3(101f, 112f, 25f), rootWorldPos, 1e-3f)
        assertQuatEquivalent(rootRot, rootWorldRot, 1e-3f)
        assertVec3Equals(Vec3(101f, 115f, 27f), childWorldPos, 1e-3f)
        assertQuatEquivalent(childRot, childWorldRot, 1e-3f)

        val replan = coordinator.planTrustedReconciliation(
            project = project,
            anchorOverride = anchor,
            relativeToRoot = false,
        )!!
        assertEquals(
            listOf(StudioBuildReconcileActionKind.SKIP_UNCHANGED, StudioBuildReconcileActionKind.SKIP_UNCHANGED),
            replan.items.map { it.kind },
        )
    }

    @Test
    fun parentLocalMappedLinksetRezzesAtExactWorldTransformsRelativeToAnchorWithZeroDrift() = runTest {
        val offlineScene = SceneStore()
        val rootWorldPos = Vec3(128f, 128f, 25f)
        val rootWorldRot = Quat.fromEulerDegrees(0f, 0f, 90f)
        val childWorldPos = Vec3(128f, 132f, 27f)
        val childWorldRot = Quat.fromEulerDegrees(0f, 0f, 135f)
        val invRootRot = rootWorldRot.inverse().normalized()
        val childLocalPos = invRootRot.rotate(childWorldPos - rootWorldPos)
        val childLocalRot = (invRootRot * childWorldRot).normalized()

        val offlineRoot = SimObject(
            localId = 10L,
            fullId = UUID(0x1010, 10L),
            parentId = 0L,
            position = rootWorldPos,
            rotation = rootWorldRot,
            scale = Vec3(1f, 1f, 1f),
        )
        val offlineChild = SimObject(
            localId = 11L,
            fullId = UUID(0x1010, 11L),
            parentId = 10L,
            position = childLocalPos,
            rotation = childLocalRot,
            scale = Vec3(0.5f, 0.5f, 2f),
        )
        offlineScene.putObject(offlineRoot)
        offlineScene.putObject(offlineChild)

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-mapped-linkset", projectName = "Mapped Linkset"),
            prims = listOf(
                LocalScenePrimMapper.toLocalScenePrim(offlineRoot, name = "Root", linkOrder = 0),
                LocalScenePrimMapper.toLocalScenePrim(offlineChild, name = "Child", linkOrder = 1),
            ),
        )

        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_mapped_linkset",
        )

        val anchor = Vec3(90f, 100f, 30f)
        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            anchorOverride = anchor,
            relativeToRoot = true,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertTrue(completed.linked)
        assertEquals(2, completed.rezzedCount)

        val manifest = coordinator.loadTrustedManifest(project)!!
        val liveRoot = session.scene.get(manifest.prims[10L]!!.lastGridLocalId!!)!!
        val liveChild = session.scene.get(manifest.prims[11L]!!.lastGridLocalId!!)!!
        assertEquals(liveRoot.localId, liveChild.parentId)

        val (liveRootPos, liveRootRot) = session.scene.worldTransform(liveRoot)!!
        val (liveChildPos, liveChildRot) = session.scene.worldTransform(liveChild)!!
        val expectedChildPos = anchor + (childWorldPos - rootWorldPos)
        assertVec3Equals(anchor, liveRootPos, 1e-3f)
        assertQuatEquivalent(rootWorldRot, liveRootRot, 1e-3f)
        assertVec3Equals(expectedChildPos, liveChildPos, 1e-3f)
        assertQuatEquivalent(childWorldRot, liveChildRot, 1e-3f)

        val replan = coordinator.planTrustedReconciliation(
            project = project,
            anchorOverride = anchor,
            relativeToRoot = true,
        )!!
        assertEquals(
            listOf(StudioBuildReconcileActionKind.SKIP_UNCHANGED, StudioBuildReconcileActionKind.SKIP_UNCHANGED),
            replan.items.map { it.kind },
        )
    }

    private fun registerTestLocalTexture(
        registry: LocalTextureRegistry,
        name: String,
        pngBytes: ByteArray = byteArrayOf(1, 2, 3),
    ): UUID = registry.register(
        displayName = name,
        width = 4,
        height = 4,
        rgbaBottomUp = ByteArray(4 * 4 * 4),
        hasAlpha = false,
        pngBytes = pngBytes,
    ).first.id

    @Test
    fun referencedUploadableTextureIdsCollectsLegacyMapsAndExcludesLegacyOnlyWhenDisabled() {
        val diffuseTexId = UUID.fromString("aaaaaaaa-0001-4000-8000-000000000001")
        val bundledNormId = UUID.fromString("aaaaaaaa-0002-4000-8000-000000000002")
        val localSpecId = registerTestLocalTexture(LocalTextureRegistry(), "LegacySpec", byteArrayOf(1, 2, 3))
        val sharedTexId = UUID.fromString("aaaaaaaa-0003-4000-8000-000000000003")
        val gridOnlyNormId = UUID.fromString("aaaaaaaa-0004-4000-8000-000000000004")

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-legacy-tex-ids", projectName = "Legacy Tex"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "MatPrim",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = diffuseTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = mapOf(
                            1 to FaceAppearance(
                                textureId = sharedTexId,
                                color = floatArrayOf(1f, 1f, 1f, 1f),
                                repeatU = 1f,
                                repeatV = 1f,
                                glow = 0f,
                            ),
                        ),
                    ),
                    faceLegacyMaterials = linkedMapOf(
                        0 to LegacyMaterial(normMap = bundledNormId, specMap = localSpecId),
                        1 to LegacyMaterial(normMap = sharedTexId, specMap = gridOnlyNormId),
                    ),
                ),
            ),
            assets = linkedMapOf(
                diffuseTexId to PfsBundledAsset(diffuseTexId, "png", byteArrayOf(1, 2), PfsAssetKind.TEXTURE),
                bundledNormId to PfsBundledAsset(bundledNormId, "png", byteArrayOf(3, 4), PfsAssetKind.TEXTURE),
                sharedTexId to PfsBundledAsset(sharedTexId, "png", byteArrayOf(5, 6), PfsAssetKind.TEXTURE),
            ),
        )

        assertEquals(
            listOf(diffuseTexId, sharedTexId, bundledNormId, localSpecId),
            project.referencedUploadableTextureIds(includeLegacyMaterials = true),
        )
        assertEquals(
            listOf(diffuseTexId, sharedTexId),
            project.referencedUploadableTextureIds(includeLegacyMaterials = false),
        )
    }

    @Test
    fun quoteAndRezPromotesLegacyTexturesAndCommitsRemappedGroupedMaterials() = runTest {
        val session = FakeStudioPlanRezSession()
        val localSpecId = registerTestLocalTexture(session.localTextures, "SpecMap", byteArrayOf(9, 8, 7))
        val bundledNormId = UUID.fromString("bbbbbbbb-0001-4000-8000-000000000001")
        val diffuseId = UUID.fromString("bbbbbbbb-0002-4000-8000-000000000002")

        val sharedLegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = bundledNormId,
            specMap = localSpecId,
            specColorR = 0.8f,
            specColorG = 0.6f,
            specColorB = 0.4f,
            specExp = 90,
            envIntensity = 40,
        )
        val distinctLegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.NONE,
            normMap = bundledNormId,
            specMap = null,
            specExp = 32,
        )

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-legacy-rez", projectName = "Legacy Build"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 10L,
                    name = "Pillar",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = diffuseId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = emptyMap(),
                    ),
                    faceLegacyMaterials = linkedMapOf(
                        0 to sharedLegacyMat,
                        2 to sharedLegacyMat,
                        3 to distinctLegacyMat,
                    ),
                ),
            ),
            assets = linkedMapOf(
                diffuseId to PfsBundledAsset(diffuseId, "png", validTestPng(1), PfsAssetKind.TEXTURE),
                bundledNormId to PfsBundledAsset(bundledNormId, "png", validTestPng(2), PfsAssetKind.TEXTURE),
            ),
        )

        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_legacy_rez",
        )

        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(setOf(diffuseId, bundledNormId, localSpecId), quote.quotesByLocalId.keys)
        assertEquals(30, quote.totalUploadPrice)

        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)

        val manifest = coordinator.loadTrustedManifest(project)!!
        val promotedNorm = manifest.promotedTextureUuids()[bundledNormId]
        val promotedSpec = manifest.promotedTextureUuids()[localSpecId]
        assertNotNull(promotedNorm)
        assertNotNull(promotedSpec)
        assertFalse(LocalTextureRegistry.isLocalTextureId(promotedSpec!!))

        assertEquals(2, session.committedLegacyMaterials.size)
        val firstCommit = session.committedLegacyMaterials[0]
        assertEquals(listOf(0, 2), firstCommit.second)
        assertEquals(
            sharedLegacyMat.copy(normMap = promotedNorm, specMap = promotedSpec),
            firstCommit.third,
        )
        val secondCommit = session.committedLegacyMaterials[1]
        assertEquals(listOf(3), secondCommit.second)
        assertEquals(
            distinctLegacyMat.copy(normMap = promotedNorm, specMap = null),
            secondCommit.third,
        )

        // Legacy material commits happen after updateObjectTextureEntry.
        val texIdx = session.callLog.indexOfFirst { it.startsWith("textures:") }
        val legacyIdx = session.callLog.indexOfFirst { it.startsWith("legacyMat:") }
        assertTrue("Expected updateObjectTextureEntry before legacyMat commit", texIdx in 0 until legacyIdx)

        // Manifest records non-empty synced property hash on success.
        assertTrue(manifest.prims[10L]!!.lastSyncedPropertyHash.isNotEmpty())
    }

    @Test
    fun inPlaceUpdateClearsRemovedLegacyMaterialsAndHashDetectsLegacyMaterialEdits() = runTest {
        val session = FakeStudioPlanRezSession()
        val normA = UUID.fromString("cccccccc-0001-4000-8000-000000000001")
        val normB = UUID.fromString("cccccccc-0002-4000-8000-000000000002")

        val initialPrim = LocalScenePrim(
            localId = 1L,
            name = "Wall",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            faceLegacyMaterials = linkedMapOf(
                0 to LegacyMaterial(normMap = normA, specExp = 51),
                1 to LegacyMaterial(normMap = normA, specExp = 75),
            ),
        )
        val editedPrim = initialPrim.copy(
            faceLegacyMaterials = linkedMapOf(
                0 to LegacyMaterial(normMap = normB, specExp = 90),
            ),
        )

        val hash1 = computeProjectPrimHash(initialPrim, Vec3(128f, 128f, 25f))
        val hash2 = computeProjectPrimHash(editedPrim, Vec3(128f, 128f, 25f))
        assertTrue("Editing only faceLegacyMaterials must change computeProjectPrimHash", hash1 != hash2)

        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_legacy_update",
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-legacy-update", projectName = "Wall"),
            regionName = "Sandbox Region",
            prims = listOf(initialPrim),
        )
        val firstOutcome = coordinator.rezOrReconcileTrustedProject(project = initialProject)
        assertTrue(firstOutcome is StudioPlanRezOutcome.Completed)

        val liveLocalId = coordinator.loadTrustedManifest(initialProject)!!.prims[1L]!!.lastGridLocalId!!
        // Simulate simulator having populated legacy materialIds on faces 0 and 1 in live TextureEntry.
        val fakeMatId0 = UUID.fromString("dddddddd-0001-4000-8000-000000000001")
        val fakeMatId1 = UUID.fromString("dddddddd-0002-4000-8000-000000000002")
        val liveTe = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                materialId = FaceAppearance.NULL_ID,
            ),
            faces = mapOf(
                0 to FaceAppearance(
                    textureId = FaceAppearance.BLANK_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                    materialId = fakeMatId0,
                ),
                1 to FaceAppearance(
                    textureId = FaceAppearance.BLANK_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                    materialId = fakeMatId1,
                ),
            ),
        )
        session.scene.updateObjectLocal(liveLocalId) { it.copy(textures = liveTe) }
        // Update manifest live hash so reconciliation sees local edit (UPDATE_IN_PLACE) rather than remote drift.
        val updatedManifest = coordinator.loadTrustedManifest(initialProject)!!
        val liveObjAfterTe = session.scene.get(liveLocalId)!!
        val livePropsAfterTe = liveObjAfterTe.fullId?.let { session.objectProperties.value[it] }
        manifestStore.save(
            updatedManifest.copy(
                prims = updatedManifest.prims + (
                    1L to updatedManifest.prims[1L]!!.copy(
                        lastLivePropertyHash = computeLiveObjectHash(liveObjAfterTe, session.scene, livePropsAfterTe),
                    )
                    ),
            ),
        )

        val editedProject = initialProject.copy(prims = listOf(editedPrim))
        val plan = coordinator.planTrustedReconciliation(editedProject)!!
        assertEquals(listOf(StudioBuildReconcileActionKind.UPDATE_IN_PLACE), plan.items.map { it.kind })

        session.committedLegacyMaterials.clear()
        val updateOutcome = coordinator.rezOrReconcileTrustedProject(project = editedProject)
        assertTrue(updateOutcome is StudioPlanRezOutcome.Completed)

        assertEquals(2, session.committedLegacyMaterials.size)
        assertEquals(
            Triple(liveLocalId, listOf(1), null),
            session.committedLegacyMaterials[0],
        )
        assertEquals(
            Triple(liveLocalId, listOf(0), LegacyMaterial(normMap = normB, specExp = 90)),
            session.committedLegacyMaterials[1],
        )
    }

    @Test
    fun failedLegacyMaterialCommitLeavesLastSyncedPropertyHashEmptyForRetry() = runTest {
        val session = FakeStudioPlanRezSession()
        session.commitLegacyMaterialResult = false
        val normId = UUID.fromString("eeeeeeee-0001-4000-8000-000000000001")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-legacy-fail", projectName = "RetryBuild"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "RetryPrim",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    faceLegacyMaterials = mapOf(0 to LegacyMaterial(normMap = normId)),
                ),
            ),
        )
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_legacy_fail",
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(project = project)
        assertTrue(outcome is StudioPlanRezOutcome.Completed)
        val manifest = coordinator.loadTrustedManifest(project)!!
        assertEquals("", manifest.prims[1L]!!.lastSyncedPropertyHash)

        // Subsequent reconciliation schedules UPDATE_IN_PLACE to retry the failed legacy commit.
        val retryPlan = coordinator.planTrustedReconciliation(project)!!
        assertEquals(listOf(StudioBuildReconcileActionKind.UPDATE_IN_PLACE), retryPlan.items.map { it.kind })
    }

    @Test
    fun unsupportedLegacyMaterialsWarnsInPreflightSkipsLegacyOnlyQuotesAndMakesZeroCommits() = runTest {
        val session = FakeStudioPlanRezSession()
        session.capabilities.value = session.capabilities.value - StudioPlanRezSession.CAP_RENDER_MATERIALS
        val diffuseId = UUID.fromString("ffffffff-0001-4000-8000-000000000001")
        val legacyOnlyNormId = UUID.fromString("ffffffff-0002-4000-8000-000000000002")
        val legacyOnlySpecId = registerTestLocalTexture(session.localTextures, "SpecOnly", byteArrayOf(7, 8))

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-legacy-unsupported", projectName = "OldRegion"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "LegacyBox",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = diffuseId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = emptyMap(),
                    ),
                    faceLegacyMaterials = mapOf(
                        0 to LegacyMaterial(normMap = legacyOnlyNormId, specMap = legacyOnlySpecId),
                    ),
                ),
            ),
            assets = linkedMapOf(
                diffuseId to PfsBundledAsset(diffuseId, "png", validTestPng(1), PfsAssetKind.TEXTURE),
                legacyOnlyNormId to PfsBundledAsset(legacyOnlyNormId, "png", validTestPng(2), PfsAssetKind.TEXTURE),
            ),
        )

        val coordinator = StudioPlanRezCoordinator(session = session)
        val preflight = coordinator.evaluatePreflight(project)
        assertTrue(preflight.canRez)
        assertEquals(
            listOf(StudioPlanCompatibilityWarningKind.MISSING_RENDER_MATERIALS_CAPABILITY),
            preflight.compatibility.warnings.map { it.kind },
        )
        assertEquals(listOf("LegacyBox"), preflight.compatibility.warnings.single().affectedPrimNames)

        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(setOf(diffuseId), quote.quotesByLocalId.keys)
        assertEquals(10, quote.totalUploadPrice)

        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue(outcome is StudioPlanRezOutcome.Completed)
        assertTrue("Expected zero commitLegacyFaceMaterials calls", session.committedLegacyMaterials.isEmpty())
    }

    @Test
    fun phase4ReportsUnconfirmedLinksetAndNotLinkedWhenObjectLinkTimesOut() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoApplyLinkToScene = false
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_link_timeout",
        )
        val root = testLocalPrim(localId = 1L, name = "Root", parentId = 0L)
        val child = testLocalPrim(localId = 2L, name = "Child", parentId = 1L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase4-link-timeout", projectName = "Unconfirmed Link"),
            prims = listOf(root, child),
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertFalse("Must not report linked=true when ObjectLink confirmation times out", completed.linked)
        assertEquals(1, completed.unconfirmedLinksetCount)
        assertEquals(0, completed.skippedLinksetCount)
        assertEquals(0, completed.unconfirmedDelinkCount)
        assertTrue("Expected hasLinksetWarnings=true", completed.hasLinksetWarnings)
        assertEquals(listOf(listOf(1001L, 1002L)), session.sentLinkCalls)
    }

    @Test
    fun phase4ReportsSkippedLinksetAndUnconfirmedDelinkCountsAfterDelinkTimeout() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_skipped_counts",
        )
        val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
        val lamp = testLocalPrim(localId = 2L, name = "Lamp", parentId = 1L)
        val rootB = testLocalPrim(localId = 3L, name = "Root B", parentId = 0L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase4-skipped-counts", projectName = "Skipped Linkset"),
            prims = listOf(rootA, lamp, rootB),
        )
        val firstOutcome = coordinator.rezOrReconcileTrustedProject(initialProject)
        assertTrue(firstOutcome is StudioPlanRezOutcome.Completed)
        assertTrue((firstOutcome as StudioPlanRezOutcome.Completed).linked)
        assertFalse(firstOutcome.hasLinksetWarnings)

        session.autoUpdateSceneOnDelink = false
        session.autoApplyLinkToScene = false
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()

        val updatedProject = initialProject.copy(
            prims = listOf(rootA, lamp.copy(parentId = 3L), rootB),
        )
        val outcome = coordinator.rezOrReconcileTrustedProject(updatedProject)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertFalse("Must report linked=false when linkset was skipped", completed.linked)
        assertEquals(1, completed.unconfirmedDelinkCount)
        assertEquals(1, completed.skippedLinksetCount)
        assertEquals(0, completed.unconfirmedLinksetCount)
        assertTrue("Expected hasLinksetWarnings=true", completed.hasLinksetWarnings)
        assertTrue("Expected skipped linkset not to invoke linkObjects", session.sentLinkCalls.isEmpty())
    }

    @Test
    fun phase4PartialMultiLinksetConfirmationReportsNotLinkedAndRefreshesConfirmedHashes() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_partial_multi_linkset",
        )
        val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
        val childA = testLocalPrim(localId = 2L, name = "Child A", parentId = 1L)
        val rootB = testLocalPrim(localId = 3L, name = "Root B", parentId = 0L)
        val childB = testLocalPrim(localId = 4L, name = "Child B", parentId = 3L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase4-partial", projectName = "Two Linksets"),
            prims = listOf(rootA, childA, rootB, childB),
        )

        // Confirm only the first linkset (rootA + childA) and drop confirmation for the second (rootB + childB).
        session.autoApplyLinkToScene = false
        session.onLink = { ids ->
            if (ids.first() == 1001L) {
                for (childId in ids.drop(1)) {
                    session.scene.updateObjectLocal(childId) { obj ->
                        obj.copy(parentId = 1001L)
                    }
                }
            }
        }

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertFalse("Must report linked=false when one of two linksets failed to confirm", completed.linked)
        assertEquals(1, completed.unconfirmedLinksetCount)
        assertEquals(0, completed.skippedLinksetCount)
        assertEquals(0, completed.unconfirmedDelinkCount)
        assertTrue("Expected hasLinksetWarnings=true", completed.hasLinksetWarnings)
        assertEquals(2, session.sentLinkCalls.size)

        // Confirmed linkset (rootA + childA) should be linked in scene and recorded in manifest;
        // unconfirmed linkset (rootB + childB) stays unlinked in scene.
        val manifest = coordinator.loadTrustedManifest(project)!!
        val liveChildA = session.scene.get(manifest.prims[2L]!!.lastGridLocalId!!)!!
        val liveChildB = session.scene.get(manifest.prims[4L]!!.lastGridLocalId!!)!!
        assertEquals(manifest.prims[1L]!!.lastGridLocalId!!, liveChildA.parentId)
        assertEquals(0L, liveChildB.parentId)

        // Reconciling again should see rootA/childA as SKIP_UNCHANGED because their confirmed hashes were refreshed.
        val replan = coordinator.planTrustedReconciliation(project)!!
        val kindByPrimId = replan.items.associate { it.prim.localId to it.kind }
        assertEquals(StudioBuildReconcileActionKind.SKIP_UNCHANGED, kindByPrimId[1L])
        assertEquals(StudioBuildReconcileActionKind.SKIP_UNCHANGED, kindByPrimId[2L])
    }

    @Test
    fun buildLinksetGroupsSortsChildrenByLinkOrderWithStableTiesAndRootFirst() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 500L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_link_order",
        )
        val root = testLocalPrim(localId = 10L, name = "Root", parentId = 0L).copy(linkOrder = 99)
        val childOrder3 = testLocalPrim(localId = 11L, name = "Child Order 3", parentId = 10L).copy(linkOrder = 3)
        val childOrder2First = testLocalPrim(localId = 12L, name = "Child Order 2 First", parentId = 10L).copy(linkOrder = 2)
        val childOrder1 = testLocalPrim(localId = 13L, name = "Child Order 1", parentId = 10L).copy(linkOrder = 1)
        val childOrder2Second = testLocalPrim(localId = 14L, name = "Child Order 2 Second", parentId = 10L).copy(linkOrder = 2)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-link-order", projectName = "Ordered Linkset"),
            prims = listOf(root, childOrder3, childOrder2First, childOrder1, childOrder2Second),
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertTrue(completed.linked)
        assertFalse(completed.hasLinksetWarnings)

        val manifest = coordinator.loadTrustedManifest(project)!!
        val rootLive = manifest.prims[10L]!!.lastGridLocalId!!
        val order1Live = manifest.prims[13L]!!.lastGridLocalId!!
        val order2FirstLive = manifest.prims[12L]!!.lastGridLocalId!!
        val order2SecondLive = manifest.prims[14L]!!.lastGridLocalId!!
        val order3Live = manifest.prims[11L]!!.lastGridLocalId!!
        assertEquals(
            listOf(listOf(rootLive, order1Live, order2FirstLive, order2SecondLive, order3Live)),
            session.sentLinkCalls,
        )
    }

    @Test
    fun buildLinksetGroupsPreservesInputOrderWhenAllLinkOrdersAreZero() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 500L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_link_order_legacy",
        )
        val root = testLocalPrim(localId = 20L, name = "Root", parentId = 0L)
        val childA = testLocalPrim(localId = 21L, name = "Child A", parentId = 20L)
        val childB = testLocalPrim(localId = 22L, name = "Child B", parentId = 20L)
        val childC = testLocalPrim(localId = 23L, name = "Child C", parentId = 20L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-link-order-legacy", projectName = "Legacy Order"),
            prims = listOf(root, childA, childB, childC),
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val manifest = coordinator.loadTrustedManifest(project)!!
        val expectedIds = listOf(20L, 21L, 22L, 23L).map { manifest.prims[it]!!.lastGridLocalId!! }
        assertEquals(listOf(expectedIds), session.sentLinkCalls)
    }

    @Test
    fun quoteAssetUploadsIncludesTexturesReferencedOnlyInPbrOverridesAndLegacyMaterials() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session = session)
        val overrideTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000101")
        val normTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000102")
        val specTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000103")
        val pngBytes = validTestPng(1)

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "quote-surface-maps", projectName = "Surface Maps"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "RichPrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    faceMaterialOverrides = mapOf(
                        0 to MaterialOverride(textures = listOf(overrideTexId)),
                    ),
                    faceLegacyMaterials = mapOf(
                        1 to LegacyMaterial(normMap = normTexId, specMap = specTexId),
                    ),
                ),
            ),
            assets = mapOf(
                overrideTexId to PfsBundledAsset(overrideTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                normTexId to PfsBundledAsset(normTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                specTexId to PfsBundledAsset(specTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )

        assertEquals(
            listOf(overrideTexId, normTexId, specTexId),
            project.referencedUploadableTextureIds(),
        )
        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(setOf(overrideTexId, normTexId, specTexId), quote.quotesByLocalId.keys)
        assertTrue(quote.missingPayloadIds.isEmpty())
        assertEquals(30, quote.totalUploadPrice)
    }

    @Test
    fun rezzingProjectAppliesDescriptionBasePbrBeforeOverridesLegacyMaterialsAndMediaWithPromotedTextures() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_rich",
        )
        val baseMatId = UUID.fromString("12345678-1234-4123-8123-000000000001")
        val overrideLocalTex = UUID.fromString("4c504c54-4c54-4000-8000-000000000201")
        val normLocalTex = UUID.fromString("4c504c54-4c54-4000-8000-000000000202")
        val specLocalTex = UUID.fromString("4c504c54-4c54-4000-8000-000000000203")
        val pngBytes = validTestPng(2)
        val mediaEntry = MediaEntry(
            homeUrl = "https://example.invalid/kiosk",
            currentUrl = "https://example.invalid/kiosk",
            autoPlay = true,
            widthPx = 1024,
            heightPx = 512,
        )
        val longDescription = "A".repeat(140)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "rich-props-proj", projectName = "Rich Props"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Kiosk",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(baseMatId),
                    inspectInfo = ObjectPropertiesInfo(
                        objectId = UUID(0L, 1L),
                        name = "Kiosk",
                        description = longDescription,
                    ),
                    faceMaterialOverrides = mapOf(
                        0 to MaterialOverride(
                            metallicFactor = 0.25f,
                            roughnessFactor = 0.6f,
                            textures = listOf(overrideLocalTex),
                        ),
                    ),
                    faceLegacyMaterials = mapOf(
                        2 to LegacyMaterial(
                            normMap = normLocalTex,
                            specMap = specLocalTex,
                            specExp = 96,
                            envIntensity = 40,
                        ),
                    ),
                    mediaEntries = listOf(null, mediaEntry),
                ),
            ),
            pbrMaterials = mapOf(
                baseMatId to GltfMaterial(metallicFactor = 1f, roughnessFactor = 1f),
            ),
            assets = mapOf(
                overrideLocalTex to PfsBundledAsset(overrideLocalTex, "png", pngBytes, PfsAssetKind.TEXTURE),
                normLocalTex to PfsBundledAsset(normLocalTex, "png", pngBytes, PfsAssetKind.TEXTURE),
                specLocalTex to PfsBundledAsset(specLocalTex, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )

        val quote = coordinator.quoteAssetUploads(project)
        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(3, completed.uploadedTexturesCount)
        assertEquals(1, completed.uploadedMaterialsCount)

        // Description truncated to 127 chars and sent via renameObject.
        assertEquals(1, session.sentRenames.size)
        assertEquals("Kiosk", session.sentRenames.first().second)
        assertEquals("A".repeat(127), session.sentRenames.first().third)

        // Base PBR material flush occurred before PBR override commit.
        val flushIdx = session.callLog.indexOfFirst { it == "matFlush" }
        val overrideIdx = session.callLog.indexOfFirst { it.startsWith("pbrOverride:") }
        assertTrue("Expected matFlush before pbrOverride, log=${session.callLog}", flushIdx in 0 until overrideIdx)

        // Promoted texture UUIDs were substituted into PBR override and legacy material.
        val manifest = requireNotNull(coordinator.loadTrustedManifest(project))
        val promotedTextures = manifest.promotedTextureUuids()
        val promotedOverrideTex = requireNotNull(promotedTextures[overrideLocalTex])
        val promotedNormTex = requireNotNull(promotedTextures[normLocalTex])
        val promotedSpecTex = requireNotNull(promotedTextures[specLocalTex])

        assertEquals(1, session.committedPbrOverrides.size)
        val (_, overrideSides, committedOverrideMat) = session.committedPbrOverrides.first()
        assertEquals(listOf(0), overrideSides)
        assertEquals(0.25f, committedOverrideMat.metallicFactor, 1e-4f)
        assertEquals(0.6f, committedOverrideMat.roughnessFactor, 1e-4f)
        assertEquals(promotedOverrideTex, committedOverrideMat.textures[TextureSlot.BASE_COLOR])
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(committedOverrideMat))

        assertEquals(1, session.committedLegacyMaterials.size)
        val (_, legacyFaces, committedLegacyMat) = session.committedLegacyMaterials.first()
        assertEquals(listOf(2), legacyFaces)
        assertEquals(promotedNormTex, committedLegacyMat?.normMap)
        assertEquals(promotedSpecTex, committedLegacyMat?.specMap)
        assertEquals(96, committedLegacyMat?.specExp)
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(committedLegacyMat!!))

        assertEquals(1, session.committedObjectMedia.size)
        val (_, mediaFaces, committedMedia) = session.committedObjectMedia.first()
        assertEquals(listOf(1), mediaFaces)
        assertEquals(mediaEntry, committedMedia)

        // Subsequent unchanged plan should return SKIP_UNCHANGED.
        val replanUnchanged = requireNotNull(coordinator.planTrustedReconciliation(project))
        assertEquals(listOf(StudioBuildReconcileActionKind.SKIP_UNCHANGED), replanUnchanged.items.map { it.kind })

        // Editing description, PBR override, legacy material, or media offline triggers UPDATE_IN_PLACE.
        val editedDescProject = project.copy(
            prims = listOf(
                project.prims.first().copy(
                    inspectInfo = project.prims.first().inspectInfo?.copy(description = "Updated description"),
                ),
            ),
        )
        assertEquals(
            listOf(StudioBuildReconcileActionKind.UPDATE_IN_PLACE),
            coordinator.planTrustedReconciliation(editedDescProject)!!.items.map { it.kind },
        )

        // Removing override, legacy material, and media triggers UPDATE_IN_PLACE and clears them on wire.
        val clearedProject = project.copy(
            prims = listOf(
                project.prims.first().copy(
                    materialIds = emptyList(),
                    faceMaterialOverrides = emptyMap(),
                    faceLegacyMaterials = emptyMap(),
                    mediaEntries = emptyList(),
                ),
            ),
        )
        val clearPlan = requireNotNull(coordinator.planTrustedReconciliation(clearedProject))
        assertEquals(listOf(StudioBuildReconcileActionKind.UPDATE_IN_PLACE), clearPlan.items.map { it.kind })

        session.appliedFaceMaterials.clear()
        session.committedLegacyMaterials.clear()
        session.committedObjectMedia.clear()

        val clearOutcome = coordinator.rezOrReconcileTrustedProject(project = clearedProject)
        assertTrue("Expected Completed, got $clearOutcome", clearOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, (clearOutcome as StudioPlanRezOutcome.Completed).updatedCount)
        assertTrue(
            "Expected NIL_UUID face material apply to clear removed override/base",
            session.appliedFaceMaterials.any { it.second == 0 && it.third == Llsd.NIL_UUID },
        )
        assertTrue(
            "Expected null legacy material commit to clear removed legacy face",
            session.committedLegacyMaterials.any { it.second == listOf(2) && it.third == null },
        )
        assertTrue(
            "Expected null media commit to clear removed media face",
            session.committedObjectMedia.any { it.second == listOf(1) && it.third == null },
        )
    }

    @Test
    fun unresolvedLocalTextureUuidsInOverridesAndLegacyMaterialsAreNeverSentOverWire() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session = session)
        val unresolvedOverrideTex = UUID.fromString("4c504c54-4c54-4000-8000-000000000301")
        val unresolvedNormTex = UUID.fromString("4c504c54-4c54-4000-8000-000000000302")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "no-upload-local", projectName = "No Upload Local"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "SafePrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    faceMaterialOverrides = mapOf(
                        0 to MaterialOverride(
                            roughnessFactor = 0.4f,
                            textures = listOf(unresolvedOverrideTex),
                        ),
                    ),
                    faceLegacyMaterials = mapOf(
                        0 to LegacyMaterial(normMap = unresolvedNormTex, specExp = 70),
                    ),
                ),
            ),
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            uploadBundledAssets = false,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, session.committedPbrOverrides.size)
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(session.committedPbrOverrides.first().third))
        assertNull(session.committedPbrOverrides.first().third.textures[TextureSlot.BASE_COLOR])
        assertEquals(1, session.committedLegacyMaterials.size)
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(session.committedLegacyMaterials.first().third!!))
        assertNull(session.committedLegacyMaterials.first().third?.normMap)
    }

    @Test
    fun legacyV1ManifestTriggersOneTimeInPlaceReconciliationWithoutFalseDriftOrDuplication() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_v1_upgrade",
        )
        val existingFullId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val existingLocalId = 777L
        val anchor = Vec3(128f, 128f, 25f)
        session.emitSimObject(localId = existingLocalId, fullId = existingFullId, position = anchor)
        val liveObj = requireNotNull(session.scene.get(existingLocalId))
        val legacyV1LiveHash = computeLiveObjectHashV1(liveObj, session.scene)

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "v1-upgrade-proj", projectName = "V1 Upgrade"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "V1Prim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    inspectInfo = ObjectPropertiesInfo(
                        objectId = UUID(0L, 1L),
                        name = "V1Prim",
                        description = "Migrated description",
                    ),
                ),
            ),
        )
        val regionId = canonicalRegionIdentity(session.region.value)
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = "agni_v1_upgrade",
                projectId = project.manifest.projectId,
                projectName = project.manifest.projectName,
                regionId = regionId,
                anchorPosition = listOf(anchor.x, anchor.y, anchor.z),
                prims = mapOf(
                    1L to StudioBuildSyncPrimRecord(
                        localPrimId = 1L,
                        gridFullId = existingFullId.toString(),
                        lastGridLocalId = existingLocalId,
                        lastSyncedPropertyHash = "legacy-v1-project-hash",
                        lastLivePropertyHash = legacyV1LiveHash,
                        isLinksetRoot = true,
                    ),
                ),
            ),
        )

        val plan = requireNotNull(coordinator.planTrustedReconciliation(project, anchorOverride = anchor))
        assertEquals(listOf(StudioBuildReconcileActionKind.UPDATE_IN_PLACE), plan.items.map { it.kind })

        val outcome = coordinator.rezOrReconcileTrustedProject(project = project, anchorOverride = anchor)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.rezzedCount)
        assertEquals(1, completed.updatedCount)
        assertEquals("Migrated description", session.sentRenames.last().third)
    }

    @Test
    fun evaluateProjectCompatibilityEmitsStagedContentsAndMissingCapabilityWarnings() {
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "compat-new", projectName = "Compat New"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "ScriptedPrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    taskInventory = listOf(
                        TaskInventoryItem(
                            itemId = UUID.randomUUID(),
                            parentId = UUID(0L, 1L),
                            assetId = UUID.randomUUID(),
                            name = "Main.lsl",
                            description = "",
                            assetType = 10,
                            invType = 10,
                        ),
                    ),
                    faceMaterialOverrides = mapOf(0 to MaterialOverride(metallicFactor = 0.5f)),
                    faceLegacyMaterials = mapOf(0 to LegacyMaterial(specExp = 80)),
                    mediaEntries = listOf(MediaEntry(homeUrl = "https://example.invalid")),
                ),
            ),
        )

        val defaultCapsSummary = evaluateProjectCompatibility(project)
        assertEquals(
            listOf(StudioPlanCompatibilityWarningKind.STAGED_CONTENTS),
            defaultCapsSummary.warnings.map { it.kind },
        )

        val missingCapsSummary = evaluateProjectCompatibility(
            project = project,
            hasModifyMaterialParamsCapability = false,
            hasRenderMaterialsCapability = false,
            hasObjectMediaCapability = false,
        )
        assertEquals(
            listOf(
                StudioPlanCompatibilityWarningKind.STAGED_CONTENTS,
                StudioPlanCompatibilityWarningKind.MISSING_MODIFY_MATERIAL_PARAMS_CAPABILITY,
                StudioPlanCompatibilityWarningKind.MISSING_RENDER_MATERIALS_CAPABILITY,
                StudioPlanCompatibilityWarningKind.MISSING_OBJECT_MEDIA_CAPABILITY,
            ),
            missingCapsSummary.warnings.map { it.kind },
        )
    }

    @Test
    fun uploadBundledAssetsFalseSanitizesUnpromotedBundledTexturesSpotlightsAndMaterials() = runTest {
        val bundledDefaultTex = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val bundledFace0Tex = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val bundledSpotlightTex = UUID.fromString("30000000-0000-4000-8000-000000000003")
        val bundledOverrideTex = UUID.fromString("30000000-0000-4000-8000-000000000004")
        val bundledLegacyNormTex = UUID.fromString("30000000-0000-4000-8000-000000000005")
        val gridFace1Tex = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val gridLegacySpecTex = UUID.fromString("40000000-0000-4000-8000-000000000002")
        val bundledPbrMatId = UUID.fromString("50000000-0000-4000-8000-000000000001")
        val bundledRawAssetMatId = UUID.fromString("50000000-0000-4000-8000-000000000002")
        val gridMatId = UUID.fromString("60000000-0000-4000-8000-000000000001")

        val prim = LocalScenePrim(
            localId = 1L,
            name = "BundledSanitizePrim",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = bundledDefaultTex,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = mapOf(
                    0 to FaceAppearance(
                        textureId = bundledFace0Tex,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 2f,
                        repeatV = 2f,
                        glow = 0f,
                    ),
                    1 to FaceAppearance(
                        textureId = gridFace1Tex,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                ),
            ),
            lightImage = LightImageParams(
                texture = bundledSpotlightTex,
                fov = 1.2f,
                focus = 0.5f,
                ambiance = 0.1f,
            ),
            materialIds = listOf(bundledPbrMatId, bundledRawAssetMatId, gridMatId),
            faceMaterialOverrides = mapOf(
                0 to MaterialOverride(
                    roughnessFactor = 0.35f,
                    textures = listOf(bundledOverrideTex),
                ),
            ),
            faceLegacyMaterials = mapOf(
                0 to LegacyMaterial(
                    normMap = bundledLegacyNormTex,
                    specMap = gridLegacySpecTex,
                    specExp = 64,
                ),
            ),
        )

        val rawMatJson = GltfMaterial(metallicFactor = 0.25f).toGltfJson()
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-sanitize-bundled", projectName = "Sanitize Bundled"),
            prims = listOf(prim),
            pbrMaterials = mapOf(bundledPbrMatId to GltfMaterial(roughnessFactor = 0.4f)),
            assets = mapOf(
                bundledDefaultTex to PfsBundledAsset(bundledDefaultTex, "png", validTestPng(1), PfsAssetKind.TEXTURE),
                bundledFace0Tex to PfsBundledAsset(bundledFace0Tex, "png", validTestPng(2), PfsAssetKind.TEXTURE),
                bundledSpotlightTex to PfsBundledAsset(bundledSpotlightTex, "png", validTestPng(3), PfsAssetKind.TEXTURE),
                bundledOverrideTex to PfsBundledAsset(bundledOverrideTex, "png", validTestPng(4), PfsAssetKind.TEXTURE),
                bundledLegacyNormTex to PfsBundledAsset(bundledLegacyNormTex, "png", validTestPng(5), PfsAssetKind.TEXTURE),
                bundledRawAssetMatId to PfsBundledAsset(
                    id = bundledRawAssetMatId,
                    extension = "gltf",
                    bytes = rawMatJson.toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session = session)
        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            uploadBundledAssets = false,
            anchorOverride = Vec3(128f, 128f, 25f),
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.uploadedTexturesCount)
        assertEquals(0, completed.uploadedMaterialsCount)

        // Face textures: unpromoted bundled UUIDs stripped to NIL_UUID, genuine grid UUID preserved.
        assertEquals(1, session.sentTextureEntries.size)
        val sentTe = session.sentTextureEntries.single().second
        assertEquals(Llsd.NIL_UUID, sentTe.default.textureId)
        assertEquals(Llsd.NIL_UUID, sentTe.face(0).textureId)
        assertEquals(gridFace1Tex, sentTe.face(1).textureId)

        // Spotlight: unpromoted bundled spotlight texture becomes NIL_UUID so no spotlight packet is sent on new rez.
        assertTrue("Unpromoted bundled spotlight must not be sent", session.sentLightImages.isEmpty())

        // Materials: unpromoted bundled PBR and raw asset materials skipped; genuine grid material applied.
        assertEquals(1, session.appliedFaceMaterials.size)
        val (_, appliedFace, appliedMatId) = session.appliedFaceMaterials.single()
        assertEquals(2, appliedFace)
        assertEquals(gridMatId, appliedMatId)

        // PBR overrides & legacy materials: unpromoted bundled textures stripped, genuine grid texture preserved.
        assertEquals(1, session.committedPbrOverrides.size)
        assertNull(
            "Unpromoted bundled override texture must be stripped",
            session.committedPbrOverrides.single().third.textures[TextureSlot.BASE_COLOR],
        )
        assertEquals(1, session.committedLegacyMaterials.size)
        val committedLegacy = requireNotNull(session.committedLegacyMaterials.single().third)
        assertNull("Unpromoted bundled legacy normal map must be stripped", committedLegacy.normMap)
        assertEquals(gridLegacySpecTex, committedLegacy.specMap)
    }

    @Test
    fun inPlaceUpdateWithUploadBundledAssetsFalsePreservesLiveFaceMaterialsAndClearsBundledSpotlight() = runTest {
        val bundledSpotlightTex = UUID.fromString("31000000-0000-4000-8000-000000000001")
        val bundledPbrMatId = UUID.fromString("51000000-0000-4000-8000-000000000001")
        val existingLiveMat0 = UUID.fromString("61000000-0000-4000-8000-000000000001")
        val existingLiveMat1 = UUID.fromString("61000000-0000-4000-8000-000000000002")

        val session = FakeStudioPlanRezSession()
        val liveLocalId = 2001L
        val liveFullId = UUID(0x2001, liveLocalId)
        session.emitSimObject(
            localId = liveLocalId,
            fullId = liveFullId,
            position = Vec3(128f, 128f, 25f),
        )
        session.scene.updateObjectLocal(liveLocalId) { obj ->
            obj.copy(materialIds = listOf(existingLiveMat0, existingLiveMat1))
        }

        val liveHash = computeLiveObjectHash(session.scene.get(liveLocalId)!!, session.scene)
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val projectId = "proj-inplace-bundled-mat"
        val prim = LocalScenePrim(
            localId = 1L,
            name = "UpdatedPrim",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            lightImage = LightImageParams(
                texture = bundledSpotlightTex,
                fov = 1.0f,
                focus = 0.0f,
                ambiance = 0.0f,
            ),
            materialIds = listOf(bundledPbrMatId, Llsd.NIL_UUID),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = projectId, projectName = "InPlace Bundled"),
            prims = listOf(prim),
            pbrMaterials = mapOf(bundledPbrMatId to GltfMaterial(roughnessFactor = 0.3f)),
            assets = mapOf(
                bundledSpotlightTex to PfsBundledAsset(bundledSpotlightTex, "png", validTestPng(1), PfsAssetKind.TEXTURE),
            ),
        )
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_inplace_sanitize",
        )
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = "agni_inplace_sanitize",
                projectId = projectId,
                projectName = "InPlace Bundled",
                regionId = canonicalRegionIdentity(session.region.value),
                regionName = "Sandbox Region",
                anchorPosition = listOf(128f, 128f, 25f),
                prims = mapOf(
                    1L to StudioBuildSyncPrimRecord(
                        localPrimId = 1L,
                        gridFullId = liveFullId.toString(),
                        lastGridLocalId = liveLocalId,
                        lastSyncedPropertyHash = "stale-hash",
                        lastLivePropertyHash = liveHash,
                        isLinksetRoot = true,
                    ),
                ),
            ),
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            uploadBundledAssets = false,
            anchorOverride = Vec3(128f, 128f, 25f),
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.updatedCount)

        // Face 0 (unpromoted bundled material) is skipped so existing live material is preserved;
        // Face 1 (explicit NIL_UUID) is cleared.
        assertEquals(listOf(Triple(liveFullId, 1, Llsd.NIL_UUID)), session.appliedFaceMaterials)
        assertEquals(existingLiveMat0, session.scene.get(liveLocalId)!!.materialIds[0])

        // Spotlight on in-place update is cleared to null instead of sending the unpromoted bundled UUID.
        assertEquals(listOf(liveLocalId to null), session.sentLightImages)
    }

    @Test
    fun rawProjectAssetsGltfUploadRewritesPromotedAndStripsLocalOrUnpromotedBundledTextures() = runTest {
        val promotedBundledTex = UUID.fromString("32000000-0000-4000-8000-000000000001")
        val unpromotedBundledTex = UUID.fromString("32000000-0000-4000-8000-000000000002")
        val syntheticLocalTex = LocalTextureRegistry().register(
            displayName = "Synthetic",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4) { 0xFF.toByte() },
            hasAlpha = false,
            pngBytes = byteArrayOf(1, 2, 3),
        ).first.id
        val gridEmissiveTex = UUID.fromString("42000000-0000-4000-8000-000000000001")
        val rawAssetMatId = UUID.fromString("52000000-0000-4000-8000-000000000001")

        val rawGltfJson = GltfMaterial(
            textures = mapOf(
                TextureSlot.BASE_COLOR to promotedBundledTex,
                TextureSlot.NORMAL to unpromotedBundledTex,
                TextureSlot.METALLIC_ROUGHNESS to syntheticLocalTex,
                TextureSlot.EMISSIVE to gridEmissiveTex,
            ),
            specularTextureId = unpromotedBundledTex,
            specularColorTextureId = syntheticLocalTex,
        ).toGltfJson()

        val prim = LocalScenePrim(
            localId = 1L,
            name = "RawGltfPrim",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            // Reference promotedBundledTex on the prim so Phase 1 uploads and promotes it;
            // unpromotedBundledTex and syntheticLocalTex remain unpromoted.
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = promotedBundledTex,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
            materialIds = listOf(rawAssetMatId),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-raw-gltf", projectName = "Raw glTF Rewrite"),
            prims = listOf(prim),
            // Deliberately empty pbrMaterials so resolveMaterialBytesForUpload takes the project.assets path.
            pbrMaterials = emptyMap(),
            assets = mapOf(
                promotedBundledTex to PfsBundledAsset(promotedBundledTex, "png", validTestPng(1), PfsAssetKind.TEXTURE),
                unpromotedBundledTex to PfsBundledAsset(unpromotedBundledTex, "png", validTestPng(2), PfsAssetKind.TEXTURE),
                rawAssetMatId to PfsBundledAsset(
                    id = rawAssetMatId,
                    extension = "gltf",
                    bytes = rawGltfJson.toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val session = FakeStudioPlanRezSession()
        val uploadedMaterialPayloads = ArrayList<ByteArray>()
        session.onUploadMaterial = { _, bytes -> uploadedMaterialPayloads += bytes }

        // With asset-only GLTF_MATERIAL texture discovery, missing syntheticLocalTex fails closed before Phase 1.
        val coordinator = StudioPlanRezCoordinator(session = session)
        val missingOutcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            uploadBundledAssets = true,
            anchorOverride = Vec3(128f, 128f, 25f),
        )
        assertTrue("Expected MissingBundledAssetPayload, got $missingOutcome", missingOutcome is StudioPlanRezOutcome.Failed)
        val missingReason = (missingOutcome as StudioPlanRezOutcome.Failed).failureReason as StudioPlanRezFailureReason.MissingBundledAssetPayload
        assertEquals(listOf(syntheticLocalTex), missingReason.missingTextureIds)
        assertTrue(uploadedMaterialPayloads.isEmpty())

        // Once the synthetic local texture is registered in session.localTextures, Phase 1 promotes all three
        // asset-referenced textures and Phase 2 rewrites them without leaking local or bundled UUIDs.
        val registeredLocalTex = registerTestLocalTexture(session.localTextures, "Synthetic", byteArrayOf(1, 2, 3))
        val validRawGltfJson = GltfMaterial(
            textures = mapOf(
                TextureSlot.BASE_COLOR to promotedBundledTex,
                TextureSlot.NORMAL to unpromotedBundledTex,
                TextureSlot.METALLIC_ROUGHNESS to registeredLocalTex,
                TextureSlot.EMISSIVE to gridEmissiveTex,
            ),
            specularTextureId = unpromotedBundledTex,
            specularColorTextureId = registeredLocalTex,
        ).toGltfJson()
        val validProject = project.copy(
            assets = project.assets + (
                rawAssetMatId to PfsBundledAsset(
                    id = rawAssetMatId,
                    extension = "gltf",
                    bytes = validRawGltfJson.toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                )
                ),
        )
        val quote = coordinator.quoteAssetUploads(validProject)
        val outcome = coordinator.rezOrReconcileProject(
            project = validProject,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
            anchorOverride = Vec3(128f, 128f, 25f),
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(3, completed.uploadedTexturesCount)
        assertEquals(1, completed.uploadedMaterialsCount)
        assertEquals(1, uploadedMaterialPayloads.size)

        val uploadedMat = GltfMaterial.parseGltf(String(uploadedMaterialPayloads.single(), Charsets.UTF_8))
        val promotedBase = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-000000000001")
        val promotedNormal = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-000000000002")
        val promotedMr = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-000000000003")
        assertEquals(promotedBase, uploadedMat.textures[TextureSlot.BASE_COLOR])
        assertEquals(promotedNormal, uploadedMat.textures[TextureSlot.NORMAL])
        assertEquals(promotedMr, uploadedMat.textures[TextureSlot.METALLIC_ROUGHNESS])
        assertEquals(gridEmissiveTex, uploadedMat.textures[TextureSlot.EMISSIVE])
        assertEquals(promotedNormal, uploadedMat.specularTextureId)
        assertEquals(promotedMr, uploadedMat.specularColorTextureId)
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(uploadedMat))
    }

    @Test
    fun malformedRawProjectAssetsGltfFailsClosedWithoutUploading() = runTest {
        val rawAssetMatId = UUID.fromString("53000000-0000-4000-8000-000000000001")
        val prim = LocalScenePrim(
            localId = 1L,
            name = "BadRawGltfPrim",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(rawAssetMatId),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-bad-raw-gltf", projectName = "Bad Raw glTF"),
            prims = listOf(prim),
            pbrMaterials = emptyMap(),
            assets = mapOf(
                rawAssetMatId to PfsBundledAsset(
                    id = rawAssetMatId,
                    extension = "gltf",
                    bytes = "{not-valid-gltf".toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val session = FakeStudioPlanRezSession()
        var uploadMaterialCalls = 0
        session.onUploadMaterial = { _, _ -> uploadMaterialCalls += 1 }

        val coordinator = StudioPlanRezCoordinator(session = session)
        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = project,
            uploadBundledAssets = true,
            anchorOverride = Vec3(128f, 128f, 25f),
        )
        assertTrue("Expected Failed outcome for malformed raw glTF, got $outcome", outcome is StudioPlanRezOutcome.Failed)
        assertEquals(0, uploadMaterialCalls)
    }

    @Test
    fun quoteAssetUploadsRejectsMalformedGltfMaterialsWithoutQuotingAndKeepsValidMaterialsQuotable() = runTest {
        val malformedJsonMatId = UUID.fromString("53000000-0000-4000-8000-000000000011")
        val invalidUtf8MatId = UUID.fromString("53000000-0000-4000-8000-000000000012")
        val emptyMaterialsArrayMatId = UUID.fromString("53000000-0000-4000-8000-000000000013")
        val missingMaterialsFieldMatId = UUID.fromString("53000000-0000-4000-8000-000000000014")
        val validPbrMatId = UUID.fromString("53000000-0000-4000-8000-000000000015")
        val validRawGltfMatId = UUID.fromString("53000000-0000-4000-8000-000000000016")
        val validRawGltfJson = GltfMaterial().toGltfJson()

        val prim = LocalScenePrim(
            localId = 1L,
            name = "MixedGltfQuotePrim",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(
                malformedJsonMatId,
                invalidUtf8MatId,
                emptyMaterialsArrayMatId,
                missingMaterialsFieldMatId,
                validPbrMatId,
                validRawGltfMatId,
            ),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-quote-gltf-validation", projectName = "Quote glTF Validation"),
            prims = listOf(prim),
            pbrMaterials = mapOf(validPbrMatId to GltfMaterial()),
            assets = mapOf(
                malformedJsonMatId to PfsBundledAsset(
                    id = malformedJsonMatId,
                    extension = "gltf",
                    bytes = "{not-valid-gltf".toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
                invalidUtf8MatId to PfsBundledAsset(
                    id = invalidUtf8MatId,
                    extension = "gltf",
                    bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0xFD.toByte()),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
                emptyMaterialsArrayMatId to PfsBundledAsset(
                    id = emptyMaterialsArrayMatId,
                    extension = "gltf",
                    bytes = """{"asset":{"version":"2.0"},"materials":[]}""".toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
                missingMaterialsFieldMatId to PfsBundledAsset(
                    id = missingMaterialsFieldMatId,
                    extension = "gltf",
                    bytes = """{"asset":{"version":"2.0"}}""".toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
                validRawGltfMatId to PfsBundledAsset(
                    id = validRawGltfMatId,
                    extension = "gltf",
                    bytes = validRawGltfJson.toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val session = FakeStudioPlanRezSession()
        val quotedMaterialNames = Collections.synchronizedList(ArrayList<String>())
        session.onQuoteMaterial = { name ->
            val _ = quotedMaterialNames.add(name)
        }

        val coordinator = StudioPlanRezCoordinator(session = session)
        val quote = coordinator.quoteAssetUploads(project)

        assertEquals(
            listOf(
                malformedJsonMatId,
                invalidUtf8MatId,
                emptyMaterialsArrayMatId,
                missingMaterialsFieldMatId,
            ),
            quote.missingMaterialPayloadIds,
        )
        assertEquals(setOf(validPbrMatId, validRawGltfMatId), quote.materialQuotesByLocalId.keys)
        assertEquals(2, quotedMaterialNames.size)
        assertEquals(
            setOf(
                "Material ${validPbrMatId.toString().take(8)}",
                "Material ${validRawGltfMatId.toString().take(8)}",
            ),
            quotedMaterialNames.toSet(),
        )
        assertTrue(
            "Expected no quoteMat calls for malformed materials, got ${session.callLog}",
            session.callLog.filter { it.startsWith("quoteMat:") }.size == 2,
        )
    }

    @Test
    fun quoteAssetUploadsSkipsAlreadyPromotedMalformedMaterialWithoutFlaggingMissing() = runTest {
        val promotedMalformedMatId = UUID.fromString("53000000-0000-4000-8000-000000000021")
        val promotedServerMatId = UUID.fromString("63000000-0000-4000-8000-000000000021")
        val prim = LocalScenePrim(
            localId = 1L,
            name = "PromotedMalformedMatPrim",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(promotedMalformedMatId),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-promoted-malformed-mat", projectName = "Promoted Malformed"),
            prims = listOf(prim),
            assets = mapOf(
                promotedMalformedMatId to PfsBundledAsset(
                    id = promotedMalformedMatId,
                    extension = "gltf",
                    bytes = "{not-valid-gltf".toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val session = FakeStudioPlanRezSession()
        val provenance = StudioBuildManifestProvenance.VerifiedToken("test-token")
        val manifest = StudioBuildSyncManifest(
            accountScope = "test-account",
            projectId = project.manifest.projectId,
            projectName = project.manifest.projectName,
            regionId = canonicalRegionIdentity(session.region.value),
            provenanceToken = "test-token",
            promotedMaterials = mapOf(promotedMalformedMatId.toString() to promotedServerMatId.toString()),
        )

        val coordinator = StudioPlanRezCoordinator(session = session)
        val quote = coordinator.quoteAssetUploads(
            project = project,
            manifest = manifest,
            provenance = provenance,
        )

        assertTrue(quote.missingMaterialPayloadIds.isEmpty())
        assertTrue(quote.materialQuotesByLocalId.isEmpty())
        assertTrue(session.callLog.none { it.startsWith("quoteMat:") })
    }

    @Test
    fun uploadBundledAssetsFalseSanitizesNewestRichSurfaceTextureRoutesAndBoundFallback() = runTest {
        val session = FakeStudioPlanRezSession()
        val blocked = UUID.fromString("31000000-0000-4000-8000-000000000011")
        val blockedFallback = UUID.fromString("31000000-0000-4000-8000-000000000012")
        val genuine = UUID.fromString("41000000-0000-4000-8000-000000000011")
        val (entry, _) = session.localTextures.register(
            displayName = "Fallback Preview",
            width = 16,
            height = 16,
            rgbaBottomUp = ByteArray(16 * 16 * 4) { 0xff.toByte() },
            hasAlpha = false,
            pngBytes = byteArrayOf(1),
        )
        // Fake rez session allocates the next local ID; a preexisting preview binding can name a
        // now-disallowed imported ordinary UUID (e.g. during reconciliation without uploads).
        assertTrue(session.localTextures.bindFace(session.nextLocalId, -1, entry.id, blockedFallback))
        val prim = LocalScenePrim(
            localId = 1L,
            name = "Bundled rich surfaces",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            textures = TextureEntry(FaceAppearance(blocked, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f), emptyMap()),
            faceMaterialOverrides = mapOf(0 to MaterialOverride(textures = listOf(blocked, genuine), roughnessFactor = 0.4f)),
            faceLegacyMaterials = mapOf(1 to LegacyMaterial(normMap = blockedFallback, specMap = genuine, specExp = 70)),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "rich-bundled-no-upload", projectName = "Bundled Rich Surfaces"),
            prims = listOf(prim),
            assets = mapOf(
                blocked to PfsBundledAsset(blocked, "png", validTestPng(1), PfsAssetKind.TEXTURE),
                blockedFallback to PfsBundledAsset(blockedFallback, "png", validTestPng(2), PfsAssetKind.TEXTURE),
            ),
        )
        val outcome = StudioPlanRezCoordinator(session).rezOrReconcileTrustedProject(project, uploadBundledAssets = false)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals(Llsd.NIL_UUID, session.sentTextureEntries.single().second.default.textureId)
        val pbr = session.committedPbrOverrides.single().third
        assertNull("Unpromoted bundled PBR override UUID must not reach the simulator", pbr.textures[TextureSlot.BASE_COLOR])
        assertEquals(genuine, pbr.textures[TextureSlot.NORMAL])
        assertEquals(0.4f, pbr.roughnessFactor, 0.0001f)
        val legacy = requireNotNull(session.committedLegacyMaterials.single().third)
        assertNull("Unpromoted bundled legacy map must not reach the simulator", legacy.normMap)
        assertEquals(genuine, legacy.specMap)
        assertEquals(70, legacy.specExp)
    }

    @Test
    fun planQuoteAndUploadIncludeTransmissionThicknessAndAssetOnlyGltfTextures() = runTest {
        val session = FakeStudioPlanRezSession()
        val uploadedMaterialPayloads = LinkedHashMap<String, String>()
        session.onUploadMaterial = { name, bytes ->
            uploadedMaterialPayloads[name] = String(bytes, Charsets.UTF_8)
        }
        val coordinator = StudioPlanRezCoordinator(session = session)

        val pbrMatId = UUID.fromString("cccc0001-0001-4000-8000-000000000001")
        val assetOnlyMatId = UUID.fromString("cccc0002-0002-4000-8000-000000000002")
        val transmissionTexId = UUID.fromString("cccccccc-1001-4000-8000-000000000001")
        val thicknessTexId = UUID.fromString("cccccccc-1002-4000-8000-000000000002")
        val assetOnlyTexId = UUID.fromString("cccccccc-1003-4000-8000-000000000003")
        val pngBytes = validTestPng(3)

        val pbrMat = GltfMaterial(
            transmissionFactor = 0.7f,
            transmissionTextureId = transmissionTexId,
            thicknessFactor = 0.3f,
            thicknessTextureId = thicknessTexId,
        )
        val assetOnlyMat = GltfMaterial(
            textures = mapOf(TextureSlot.BASE_COLOR to assetOnlyTexId),
            transmissionFactor = 0.5f,
            transmissionTextureId = assetOnlyTexId,
        )

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ext-pbr-upload", projectName = "Extended PBR"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "GlassPrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(pbrMatId, assetOnlyMatId),
                ),
            ),
            pbrMaterials = mapOf(pbrMatId to pbrMat),
            assets = mapOf(
                transmissionTexId to PfsBundledAsset(transmissionTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                thicknessTexId to PfsBundledAsset(thicknessTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                assetOnlyTexId to PfsBundledAsset(assetOnlyTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                assetOnlyMatId to PfsBundledAsset(
                    id = assetOnlyMatId,
                    extension = "gltf",
                    bytes = assetOnlyMat.toGltfJson().toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val plan = project.planAssetUploads()
        assertEquals(listOf(transmissionTexId, thicknessTexId, assetOnlyTexId), plan.textureIds)
        assertEquals(listOf(pbrMatId, assetOnlyMatId), plan.materialIds)
        assertTrue(assetOnlyMatId in plan.resolvedPbrMaterials)

        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(setOf(transmissionTexId, thicknessTexId, assetOnlyTexId), quote.quotesByLocalId.keys)
        assertEquals(setOf(pbrMatId, assetOnlyMatId), quote.materialQuotesByLocalId.keys)
        assertEquals(50, quote.totalUploadPrice)

        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(3, completed.uploadedTexturesCount)
        assertEquals(2, completed.uploadedMaterialsCount)

        val parsedPbrUpload = GltfMaterial.parseGltf(
            requireNotNull(uploadedMaterialPayloads["Material ${pbrMatId.toString().take(8)}"]),
        )
        assertNotNull("Promoted transmissionTextureId must survive upload", parsedPbrUpload.transmissionTextureId)
        assertNotNull("Promoted thicknessTextureId must survive upload", parsedPbrUpload.thicknessTextureId)
        assertNotEquals(transmissionTexId, parsedPbrUpload.transmissionTextureId)
        assertNotEquals(thicknessTexId, parsedPbrUpload.thicknessTextureId)

        val parsedAssetOnlyUpload = GltfMaterial.parseGltf(
            requireNotNull(uploadedMaterialPayloads["Material ${assetOnlyMatId.toString().take(8)}"]),
        )
        assertNotNull("Promoted asset-only baseColor must survive upload", parsedAssetOnlyUpload.textures[TextureSlot.BASE_COLOR])
        assertNotNull("Promoted asset-only transmissionTextureId must survive upload", parsedAssetOnlyUpload.transmissionTextureId)
        assertEquals(
            parsedAssetOnlyUpload.textures[TextureSlot.BASE_COLOR],
            parsedAssetOnlyUpload.transmissionTextureId,
        )
        assertNotEquals(assetOnlyTexId, parsedAssetOnlyUpload.transmissionTextureId)
    }

    @Test
    fun missingModifyMaterialParamsExcludesPbrQuotesAndUploadsWhileKeepingSharedTextures() = runTest {
        val session = FakeStudioPlanRezSession()
        session.capabilities.value = session.capabilities.value - StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS
        val coordinator = StudioPlanRezCoordinator(session = session)

        val pbrMatId = UUID.fromString("dddddddd-0001-4000-8000-000000000001")
        val pbrOnlyTexId = UUID.fromString("dddddddd-1001-4000-8000-000000000001")
        val overrideOnlyTexId = UUID.fromString("dddddddd-1002-4000-8000-000000000002")
        val sharedFaceTexId = UUID.fromString("dddddddd-1003-4000-8000-000000000003")
        val sharedSpotlightTexId = UUID.fromString("dddddddd-1004-4000-8000-000000000004")
        val pngBytes = validTestPng(4)

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-no-pbr-cap", projectName = "No PBR Cap"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "HybridPrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(sharedFaceTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                    lightImage = LightImageParams(texture = sharedSpotlightTexId, fov = 1f, focus = 0f, ambiance = 0f),
                    materialIds = listOf(pbrMatId),
                    faceMaterialOverrides = mapOf(
                        0 to MaterialOverride(textures = listOf(overrideOnlyTexId)),
                    ),
                ),
            ),
            pbrMaterials = mapOf(
                pbrMatId to GltfMaterial(
                    textures = mapOf(TextureSlot.BASE_COLOR to sharedFaceTexId),
                    transmissionTextureId = pbrOnlyTexId,
                    thicknessTextureId = sharedSpotlightTexId,
                ),
            ),
            assets = mapOf(
                pbrOnlyTexId to PfsBundledAsset(pbrOnlyTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                overrideOnlyTexId to PfsBundledAsset(overrideOnlyTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                sharedFaceTexId to PfsBundledAsset(sharedFaceTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                sharedSpotlightTexId to PfsBundledAsset(sharedSpotlightTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )

        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(setOf(sharedFaceTexId, sharedSpotlightTexId), quote.quotesByLocalId.keys)
        assertTrue("PBR materials must not be quoted without ModifyMaterialParams", quote.materialQuotesByLocalId.isEmpty())
        assertEquals(20, quote.totalUploadPrice)

        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(2, completed.uploadedTexturesCount)
        assertEquals(0, completed.uploadedMaterialsCount)
        assertTrue(session.callLog.none { it.startsWith("uploadMat:") })
        assertTrue(session.appliedFaceMaterials.isEmpty())
        assertTrue(session.committedPbrOverrides.isEmpty())
    }

    @Test
    fun faceOverridePreservesAllExtendedPbrFieldsIncludingAssetOnlyBaseMaterial() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session = session)

        val assetOnlyMatId = UUID.fromString("eeeeeeee-0001-4000-8000-000000000001")
        val clearcoatNormalTexId = UUID.fromString("eeeeeeee-1000-4000-8000-000000000000")
        val transTexId = UUID.fromString("eeeeeeee-1001-4000-8000-000000000001")
        val thickTexId = UUID.fromString("eeeeeeee-1002-4000-8000-000000000002")
        val transXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 2f, rotation = 0.5f)
        val thickXform = TextureTransform(offsetU = 0.3f, offsetV = 0.4f, scaleU = 1.5f, scaleV = 0.5f, rotation = 0.25f)

        val baseMat = GltfMaterial(
            textures = mapOf(TextureSlot.CLEARCOAT_NORMAL to clearcoatNormalTexId),
            clearcoatFactor = 0.85f,
            clearcoatRoughnessFactor = 0.2f,
            clearcoatNormalScale = 0.6f,
            sheenColorFactor = floatArrayOf(0.8f, 0.4f, 0.2f),
            sheenRoughnessFactor = 0.45f,
            anisotropyStrength = 0.7f,
            anisotropyRotation = 0.9f,
            unlit = true,
            transmissionFactor = 0.75f,
            transmissionTextureId = transTexId,
            transmissionTextureTransform = transXform,
            thicknessFactor = 0.5f,
            thicknessTextureId = thickTexId,
            thicknessTextureTransform = thickXform,
            attenuationDistance = 3.0f,
            attenuationColor = floatArrayOf(0.2f, 0.5f, 0.8f),
        )

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ext-override", projectName = "Ext Override"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "FacetPrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(assetOnlyMatId),
                    faceMaterialOverrides = mapOf(0 to MaterialOverride(roughnessFactor = 0.33f)),
                ),
            ),
            assets = mapOf(
                assetOnlyMatId to PfsBundledAsset(
                    id = assetOnlyMatId,
                    extension = "gltf",
                    bytes = baseMat.toGltfJson().toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val outcome = coordinator.rezOrReconcileProject(project = project, uploadBundledAssets = false)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val committed = session.committedPbrOverrides.single().third
        val roundTripped = GltfMaterial.parseGltf(committed.toGltfJson())

        assertEquals(0.33f, roundTripped.roughnessFactor, 1e-5f)
        assertEquals(0.85f, roundTripped.clearcoatFactor, 1e-5f)
        assertEquals(0.2f, roundTripped.clearcoatRoughnessFactor, 1e-5f)
        assertEquals(0.6f, roundTripped.clearcoatNormalScale, 1e-5f)
        assertArrayEquals(floatArrayOf(0.8f, 0.4f, 0.2f), roundTripped.sheenColorFactor, 1e-5f)
        assertEquals(0.45f, roundTripped.sheenRoughnessFactor, 1e-5f)
        assertEquals(0.7f, roundTripped.anisotropyStrength, 1e-5f)
        assertEquals(0.9f, roundTripped.anisotropyRotation, 1e-5f)
        assertTrue(roundTripped.unlit)
        assertEquals(0.75f, roundTripped.transmissionFactor, 1e-5f)
        assertEquals(transTexId, roundTripped.transmissionTextureId)
        assertEquals(transXform, roundTripped.transmissionTextureTransform)
        assertEquals(0.5f, roundTripped.thicknessFactor, 1e-5f)
        assertEquals(thickTexId, roundTripped.thicknessTextureId)
        assertEquals(thickXform, roundTripped.thicknessTextureTransform)
        assertEquals(3.0f, roundTripped.attenuationDistance, 1e-5f)
        assertArrayEquals(floatArrayOf(0.2f, 0.5f, 0.8f), roundTripped.attenuationColor, 1e-5f)
    }

    @Test
    fun inPlaceUpdateClearingPhysicsResetsToDefaultWithoutReconciliationDrift() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_physics_reset",
        )
        val customPhysics = ObjectPhysicsData(
            physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
            density = 2500f,
            friction = 0.9f,
            restitution = 0.2f,
            gravityMultiplier = 1.5f,
        )
        val v1Prim = LocalScenePrim(
            localId = 1L,
            name = "Crate",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            physicsData = customPhysics,
        )
        val v1Project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phys-reset", projectName = "Physics Reset"),
            prims = listOf(v1Prim),
        )

        val rezOutcome = coordinator.rezOrReconcileTrustedProject(project = v1Project, uploadBundledAssets = false)
        assertTrue("Expected Completed, got $rezOutcome", rezOutcome is StudioPlanRezOutcome.Completed)
        val rezzedLocalId = (rezOutcome as StudioPlanRezOutcome.Completed).localIds.single()
        assertEquals(customPhysics, session.sentPhysicsUpdates.last().second)

        // Second sync clears physicsData to null -> must reset simulator physics to ObjectPhysicsData.DEFAULT.
        val v2Project = v1Project.copy(prims = listOf(v1Prim.copy(physicsData = null)))
        session.sentPhysicsUpdates.clear()
        val updateOutcome = coordinator.rezOrReconcileTrustedProject(project = v2Project, uploadBundledAssets = false)
        assertTrue("Expected Completed, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, (updateOutcome as StudioPlanRezOutcome.Completed).updatedCount)
        assertEquals(listOf(rezzedLocalId to ObjectPhysicsData.DEFAULT), session.sentPhysicsUpdates)

        // Third reconciliation with null physicsData vs live ObjectPhysicsData.DEFAULT -> SKIP_UNCHANGED.
        val savedManifest = requireNotNull(coordinator.loadTrustedManifest(v2Project))
        val plan = requireNotNull(coordinator.planTrustedReconciliation(project = v2Project, manifest = savedManifest))
        assertEquals(StudioBuildReconcileActionKind.SKIP_UNCHANGED, plan.items.single().kind)
    }

    @Test
    fun syncAppliesPhysicalMaterialDetectsRemoteDriftAndReconcilesLegacyV2Manifests() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_phys_mat",
        )
        val anchor = Vec3(128f, 128f, 25f)
        val metalPrim = LocalScenePrim(
            localId = 1L,
            name = "MetalFrame",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            physicalMaterial = 0xF0 or PhysicalMaterial.METAL,
        )
        val woodPrim = LocalScenePrim(
            localId = 2L,
            name = "WoodDefault",
            x = 2f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            physicalMaterial = PhysicalMaterial.WOOD,
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "phys-mat-sync", projectName = "PhysMat"),
            prims = listOf(metalPrim, woodPrim),
        )
        val firstOutcome = coordinator.rezOrReconcileTrustedProject(project, anchorOverride = anchor)
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        val metalLocalId = requireNotNull(session.scene.objects.values.firstOrNull { it.physicalMaterial == PhysicalMaterial.METAL }?.localId)
        val woodLocalId = requireNotNull(session.scene.objects.values.firstOrNull { it.localId != metalLocalId }?.localId)
        assertTrue(session.callLog.contains("material:$metalLocalId:${PhysicalMaterial.METAL}"))
        assertFalse(session.callLog.any { it.startsWith("material:$woodLocalId:") })

        // In-place update resetting metal back to wood sends updateObjectMaterial(WOOD).
        session.callLog.clear()
        val updatedProject = project.copy(prims = listOf(metalPrim.copy(physicalMaterial = PhysicalMaterial.WOOD), woodPrim))
        val secondOutcome = coordinator.rezOrReconcileTrustedProject(updatedProject, anchorOverride = anchor)
        assertTrue("Expected Completed, got $secondOutcome", secondOutcome is StudioPlanRezOutcome.Completed)
        assertTrue(session.callLog.contains("material:$metalLocalId:${PhysicalMaterial.WOOD}"))
        assertEquals(PhysicalMaterial.WOOD, session.scene.get(metalLocalId)?.physicalMaterial)

        // Remote live physicalMaterial edit triggers CONFLICT_REMOTE_DRIFT.
        session.scene.updateObjectLocal(metalLocalId) { it.copy(physicalMaterial = PhysicalMaterial.RUBBER) }
        val driftPlan = requireNotNull(coordinator.planTrustedReconciliation(updatedProject, anchorOverride = anchor))
        val metalItem = driftPlan.items.first { it.prim.localId == 1L }
        assertEquals(StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT, metalItem.kind)

        // Legacy v2 live hash on disk reconciles cleanly via UPDATE_IN_PLACE without false drift.
        val regionId = canonicalRegionIdentity(session.region.value)
        val existingManifest = requireNotNull(manifestStore.load("agni_phys_mat", "phys-mat-sync", regionId))
        val metalLive = requireNotNull(session.scene.get(metalLocalId))
        val metalLiveProps = metalLive.fullId?.let { session.objectProperties.value[it] }
        val legacyV2LiveHash = computeLiveObjectHashV2(metalLive, session.scene, metalLiveProps)
        val metalRecord = existingManifest.prims.getValue(1L)
        manifestStore.save(
            existingManifest.copy(
                prims = existingManifest.prims + (
                    1L to metalRecord.copy(
                        lastSyncedPropertyHash = "legacy-v2-project-hash",
                        lastLivePropertyHash = legacyV2LiveHash,
                    )
                    ),
            ),
        )
        val v2Plan = requireNotNull(coordinator.planTrustedReconciliation(updatedProject, anchorOverride = anchor))
        assertEquals(StudioBuildReconcileActionKind.UPDATE_IN_PLACE, v2Plan.items.first { it.prim.localId == 1L }.kind)
    }

    @Test
    fun untrustedExternalImportWithSpoofedProjectIdCannotBindOrModifyExistingBuildOrClobberManifest() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "acct")

        val victimProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-victim-1", projectName = "Victim House"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Victim Wall",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 2f,
                    sy = 2f,
                    sz = 2f,
                ),
            ),
        )
        val initialOutcome = coordinator.rezOrReconcileProject(victimProject)
        assertTrue("Expected Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val victimManifest = requireNotNull(coordinator.findMatchingManifest(victimProject))
        assertTrue("Manifest must have a generated provenance token", victimManifest.provenanceToken.isNotBlank())
        val victimLiveLocalId = requireNotNull(victimManifest.prims[1L]?.lastGridLocalId)
        val victimOriginalPosition = requireNotNull(session.scene.objects[victimLiveLocalId]).position

        // Crafted external .pfs with spoofed projectId and localId attempting to move/rename victim's live prim.
        val craftedProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-victim-1", projectName = "Crafted Spoof"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Hijacked Wall",
                    x = 140f,
                    y = 140f,
                    z = 40f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
        )

        // Default UntrustedExternal provenance must NOT bind to victim's manifest.
        assertNull(coordinator.loadManifest(craftedProject))
        val untrustedPlan = requireNotNull(coordinator.planReconciliation(craftedProject))
        assertEquals(0, untrustedPlan.updateCount)
        assertEquals(listOf(StudioBuildReconcileActionKind.REZ_NEW), untrustedPlan.items.map { it.kind })

        // Rezzing the untrusted import isolates it as a new build without modifying victim's live prim or manifest.
        val craftedOutcome = coordinator.rezOrReconcileProject(craftedProject)
        assertTrue("Expected Completed, got $craftedOutcome", craftedOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(victimOriginalPosition, session.scene.objects[victimLiveLocalId]?.position)
        val preservedVictimManifest = requireNotNull(coordinator.findMatchingManifest(victimProject))
        assertEquals(victimManifest.provenanceToken, preservedVictimManifest.provenanceToken)
        assertEquals(victimLiveLocalId, preservedVictimManifest.prims[1L]?.lastGridLocalId)
    }

    @Test
    fun rezOrReconcileProjectFailsClosedWhenInPlaceUpdatesAreNotApproved() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "acct")

        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-approval-gate", projectName = "Approval Gate"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Column", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 3f),
            ),
        )
        assertTrue(coordinator.rezOrReconcileProject(initialProject) is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(initialProject))
        val verifiedProvenance = StudioBuildManifestProvenance.VerifiedToken(manifest.provenanceToken)

        val editedProject = initialProject.copy(
            prims = listOf(initialProject.prims.single().copy(name = "Renamed Column", sz = 4f)),
        )
        session.sentRenames.clear()
        session.sentTransforms.clear()

        // Even with a verified provenance token, omitting approveInPlaceUpdates = true must fail closed.
        val blocked = coordinator.rezOrReconcileProject(
            project = editedProject,
            manifestProvenance = verifiedProvenance,
        )
        assertTrue("Expected Blocked, got $blocked", blocked is StudioPlanRezOutcome.Blocked)
        val blockers = (blocked as StudioPlanRezOutcome.Blocked).preflight.blockers
        assertTrue(
            "Expected InPlaceUpdateApprovalRequired(1) in $blockers",
            StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(1) in blockers,
        )
        assertTrue("Unapproved in-place update must not send transforms", session.sentTransforms.isEmpty())
        assertTrue("Unapproved in-place update must not send renames", session.sentRenames.isEmpty())

        // With explicit approval, the in-place update proceeds.
        val approved = coordinator.rezOrReconcileProject(
            project = editedProject,
            manifestProvenance = verifiedProvenance,
            approveInPlaceUpdates = true,
        )
        assertTrue("Expected Completed, got $approved", approved is StudioPlanRezOutcome.Completed)
        assertTrue(session.sentRenames.any { it.second == "Renamed Column" })
    }

    @Test
    fun rezOrReconcileProjectBlocksPreUploadWhenPromotedTextureTriggersInPlaceUpdate() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "acct")
        val bundledTexId = UUID.fromString("61000000-0000-4000-8000-000000000001")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-upload-approval-tex", projectName = "Upload Approval Tex"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Textured Column",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 3f,
                    textures = TextureEntry(
                        default = FaceAppearance(bundledTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                bundledTexId to PfsBundledAsset(bundledTexId, "png", validTestPng(1), PfsAssetKind.TEXTURE),
            ),
        )

        // Initial sync without uploading bundled assets leaves bundledTexId unpromoted in the manifest.
        val initialOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = false,
        )
        assertTrue("Expected Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(project))
        val verifiedProvenance = StudioBuildManifestProvenance.VerifiedToken(manifest.provenanceToken)
        assertTrue(manifest.promotedTextures.isEmpty())

        var textureUploads = 0
        session.onUploadTexture = { _, _ -> textureUploads += 1 }
        session.sentTextureEntries.clear()
        session.sentTransforms.clear()
        session.sentRenames.clear()

        val quote = coordinator.quoteAssetUploads(project, provenance = verifiedProvenance)
        assertEquals(1, quote.quotesByLocalId.size)

        // Re-running with uploadBundledAssets = true and approveInPlaceUpdates = false must block
        // before Phase 1 spends any L$ upload fees or mutates the live prim.
        val blocked = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
            manifestProvenance = verifiedProvenance,
            approveInPlaceUpdates = false,
        )
        assertTrue("Expected Blocked, got $blocked", blocked is StudioPlanRezOutcome.Blocked)
        val blockers = (blocked as StudioPlanRezOutcome.Blocked).preflight.blockers
        assertTrue(
            "Expected InPlaceUpdateApprovalRequired(1) in $blockers",
            StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(1) in blockers,
        )
        assertEquals("Pre-upload block must spend zero texture uploads", 0, textureUploads)
        assertTrue("Pre-upload block must not send texture edits", session.sentTextureEntries.isEmpty())
        assertTrue("Pre-upload block must not send transforms", session.sentTransforms.isEmpty())
        assertTrue("Pre-upload block must not send renames", session.sentRenames.isEmpty())

        // Retrying with explicit in-place update approval uploads the texture and updates the prim.
        val approved = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
            manifestProvenance = verifiedProvenance,
            approveInPlaceUpdates = true,
        )
        assertTrue("Expected Completed, got $approved", approved is StudioPlanRezOutcome.Completed)
        val completed = approved as StudioPlanRezOutcome.Completed
        assertEquals(1, textureUploads)
        assertEquals(1, completed.uploadedTexturesCount)
        assertEquals(1, completed.updatedCount)
        assertTrue(session.sentTextureEntries.isNotEmpty())
    }

    @Test
    fun rezOrReconcileProjectBlocksPreUploadWhenPromotedMaterialTriggersInPlaceUpdate() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "acct")
        val bundledMatId = UUID.fromString("62000000-0000-4000-8000-000000000001")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-upload-approval-mat", projectName = "Upload Approval Mat"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "PBR Pillar",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 3f,
                    materialIds = listOf(bundledMatId),
                ),
            ),
            pbrMaterials = mapOf(bundledMatId to GltfMaterial()),
        )

        val initialOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = false,
        )
        assertTrue("Expected Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(project))
        val verifiedProvenance = StudioBuildManifestProvenance.VerifiedToken(manifest.provenanceToken)

        var materialUploads = 0
        session.onUploadMaterial = { _, _ -> materialUploads += 1 }
        session.appliedFaceMaterials.clear()

        val quote = coordinator.quoteAssetUploads(project, provenance = verifiedProvenance)
        assertEquals(1, quote.materialQuotesByLocalId.size)

        val blocked = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
            manifestProvenance = verifiedProvenance,
            approveInPlaceUpdates = false,
        )
        assertTrue("Expected Blocked, got $blocked", blocked is StudioPlanRezOutcome.Blocked)
        val blockers = (blocked as StudioPlanRezOutcome.Blocked).preflight.blockers
        assertTrue(
            "Expected InPlaceUpdateApprovalRequired(1) in $blockers",
            StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(1) in blockers,
        )
        assertEquals("Pre-upload block must spend zero material uploads", 0, materialUploads)
        assertTrue("Pre-upload block must not apply face materials", session.appliedFaceMaterials.isEmpty())

        val approved = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
            manifestProvenance = verifiedProvenance,
            approveInPlaceUpdates = true,
        )
        assertTrue("Expected Completed, got $approved", approved is StudioPlanRezOutcome.Completed)
        val completed = approved as StudioPlanRezOutcome.Completed
        assertEquals(1, materialUploads)
        assertEquals(1, completed.uploadedMaterialsCount)
        assertEquals(1, completed.updatedCount)
        assertTrue(session.appliedFaceMaterials.isNotEmpty())
    }

    @Test
    fun rezOrReconcileProjectDoesNotBlockFreshBuildWithQueuedUploadsWhenInPlaceUpdatesNotApproved() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "acct")
        val bundledTexId = UUID.fromString("63000000-0000-4000-8000-000000000001")
        val bundledMatId = UUID.fromString("63000000-0000-4000-8000-000000000002")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-fresh-upload-no-approval", projectName = "Fresh Upload"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Fresh Prim",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(bundledTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                    materialIds = listOf(bundledMatId),
                ),
            ),
            pbrMaterials = mapOf(bundledMatId to GltfMaterial()),
            assets = mapOf(
                bundledTexId to PfsBundledAsset(bundledTexId, "png", validTestPng(1), PfsAssetKind.TEXTURE),
            ),
        )

        val quote = coordinator.quoteAssetUploads(project)
        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
            approveInPlaceUpdates = false,
        )
        assertTrue("Expected Completed for fresh build, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.uploadedTexturesCount)
        assertEquals(1, completed.uploadedMaterialsCount)
        assertEquals(1, completed.rezzedCount)
        assertEquals(0, completed.updatedCount)
    }

    @Test
    fun rezOrReconcileProjectBlocksPostUploadReplanDefenseInDepthBeforePhase3() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "acct")
        val bundledTexId = UUID.fromString("64000000-0000-4000-8000-000000000001")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-post-upload-guard", projectName = "Post Upload Guard"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Late Streamed Prim",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 2f,
                    textures = TextureEntry(
                        default = FaceAppearance(bundledTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                bundledTexId to PfsBundledAsset(bundledTexId, "png", validTestPng(1), PfsAssetKind.TEXTURE),
            ),
        )

        val initialOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = false,
        )
        assertTrue("Expected Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(project))
        val verifiedProvenance = StudioBuildManifestProvenance.VerifiedToken(manifest.provenanceToken)
        val liveLocalId = requireNotNull(manifest.prims[1L]?.lastGridLocalId)
        val savedLiveObj = requireNotNull(session.scene.get(liveLocalId))

        // Simulate the existing live object not yet streamed into SceneStore before Phase 1,
        // so both initialPlan and pre-upload predictedPlan classify it as REZ_NEW (updateCount == 0).
        val _ = session.scene.removeObjectLocal(liveLocalId)

        var textureUploads = 0
        session.onUploadTexture = { _, _ ->
            textureUploads += 1
            // While Phase 1 upload is in flight, the simulator streams the live object back into SceneStore.
            session.scene.objects[liveLocalId] = savedLiveObj
        }
        session.sentTextureEntries.clear()
        session.sentTransforms.clear()
        session.sentRenames.clear()

        val quote = coordinator.quoteAssetUploads(project, provenance = verifiedProvenance)
        val blocked = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
            manifestProvenance = verifiedProvenance,
            approveInPlaceUpdates = false,
        )
        assertTrue("Expected Blocked after post-upload replan, got $blocked", blocked is StudioPlanRezOutcome.Blocked)
        val blockers = (blocked as StudioPlanRezOutcome.Blocked).preflight.blockers
        assertTrue(
            "Expected InPlaceUpdateApprovalRequired(1) in $blockers",
            StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(1) in blockers,
        )
        assertEquals(1, textureUploads)
        assertTrue("Post-upload block must stop before Phase 3 texture edits", session.sentTextureEntries.isEmpty())
        assertTrue("Post-upload block must stop before Phase 3 transforms", session.sentTransforms.isEmpty())
        assertTrue("Post-upload block must stop before Phase 3 renames", session.sentRenames.isEmpty())

        // The promoted texture UUID was already persisted before replanning, so an approved retry
        // completes the in-place update without re-uploading or spending additional L$.
        session.onUploadTexture = { _, _ -> textureUploads += 1 }
        val retry = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            manifestProvenance = verifiedProvenance,
            approveInPlaceUpdates = true,
        )
        assertTrue("Expected Completed on approved retry, got $retry", retry is StudioPlanRezOutcome.Completed)
        val completed = retry as StudioPlanRezOutcome.Completed
        assertEquals("Approved retry must reuse persisted promoted texture without re-uploading", 1, textureUploads)
        assertEquals(0, completed.uploadedTexturesCount)
        assertEquals(1, completed.updatedCount)
        assertTrue(session.sentTextureEntries.isNotEmpty())
    }

    @Test
    fun wrongProvenanceTokenIsRejectedByLoadManifestAndPlanReconciliation() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "acct")

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-token-check", projectName = "Token Check"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Cube", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        assertTrue(coordinator.rezOrReconcileProject(project) is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(project))
        val wrongProvenance = StudioBuildManifestProvenance.VerifiedToken("0".repeat(64))
        val rightProvenance = StudioBuildManifestProvenance.VerifiedToken(manifest.provenanceToken)

        assertNull(coordinator.loadManifest(project, provenance = wrongProvenance))
        assertEquals(
            listOf(StudioBuildReconcileActionKind.REZ_NEW),
            requireNotNull(coordinator.planReconciliation(project, provenance = wrongProvenance)).items.map { it.kind },
        )
        assertNotNull(coordinator.loadManifest(project, provenance = rightProvenance))
        assertEquals(
            listOf(StudioBuildReconcileActionKind.SKIP_UNCHANGED),
            requireNotNull(coordinator.planReconciliation(project, provenance = rightProvenance)).items.map { it.kind },
        )
    }

    @Test
    fun legacyJsonExceedingMaxPrimsThrowsTypedPrimLimitExceeded() {
        val primsJson = (1..5).joinToString(",") { idx -> """{"name":"Prim $idx"}""" }
        val legacyJson = """{"version":1,"name":"Oversized Legacy","prims":[$primsJson]}"""

        val readErr = runCatching {
            StudioPlanCodec.readProject(
                ByteArrayInputStream(legacyJson.toByteArray(Charsets.UTF_8)),
                limits = PfsReadLimits(maxPrims = 3),
            )
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.PrimLimitExceeded(primCount = 5, maxPrims = 3), readErr?.failure)

        val parseErr = runCatching {
            StudioPlanCodec.parse(legacyJson, maxPrims = 3)
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.PrimLimitExceeded(primCount = 5, maxPrims = 3), parseErr?.failure)
    }

    private fun StudioPlanRezCoordinator.trustedProvenance(project: PrimforgeProject): StudioBuildManifestProvenance {
        val token = findMatchingManifest(project)?.provenanceToken?.takeIf { it.isNotBlank() }
        return if (token != null) {
            StudioBuildManifestProvenance.VerifiedToken(token)
        } else {
            StudioBuildManifestProvenance.UserConfirmedBinding
        }
    }

    private fun StudioPlanRezCoordinator.loadTrustedManifest(project: PrimforgeProject): StudioBuildSyncManifest? = loadManifest(project, provenance = trustedProvenance(project))

    private fun StudioPlanRezCoordinator.evaluateTrustedPreflight(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest? = null,
        anchorOverride: Vec3? = null,
    ): StudioPlanPreflightResult = evaluatePreflight(
        project = project,
        manifest = manifest,
        provenance = if (manifest != null) {
            manifest.provenanceToken.takeIf { it.isNotBlank() }
                ?.let { StudioBuildManifestProvenance.VerifiedToken(it) }
                ?: StudioBuildManifestProvenance.UserConfirmedBinding
        } else {
            trustedProvenance(project)
        },
        anchorOverride = anchorOverride,
    )

    private fun StudioPlanRezCoordinator.planTrustedReconciliation(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest? = null,
        anchorOverride: Vec3? = null,
        promotedTextures: Map<UUID, UUID>? = null,
        promotedMaterials: Map<UUID, UUID>? = null,
        relativeToRoot: Boolean = true,
    ): StudioBuildReconcilePlan? = planReconciliation(
        project = project,
        manifest = manifest,
        provenance = if (manifest != null) {
            manifest.provenanceToken.takeIf { it.isNotBlank() }
                ?.let { StudioBuildManifestProvenance.VerifiedToken(it) }
                ?: StudioBuildManifestProvenance.UserConfirmedBinding
        } else {
            trustedProvenance(project)
        },
        anchorOverride = anchorOverride,
        promotedTextures = promotedTextures,
        promotedMaterials = promotedMaterials,
        relativeToRoot = relativeToRoot,
    )

    private suspend fun StudioPlanRezCoordinator.rezOrReconcileTrustedProject(
        project: PrimforgeProject,
        uploadBundledAssets: Boolean = true,
        prequotedTextureUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        prequotedMaterialUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        approvedUploadFeeLinden: Int? = null,
        anchorOverride: Vec3? = null,
        conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        deletionPolicy: StudioBuildDeletionPolicy = StudioBuildDeletionPolicy.UNTRACK_ONLY,
        relativeToRoot: Boolean = true,
        approveInPlaceUpdates: Boolean = true,
        onProgress: (StudioPlanRezProgress) -> Unit = {},
    ): StudioPlanRezOutcome = rezOrReconcileProject(
        project = project,
        uploadBundledAssets = uploadBundledAssets,
        prequotedTextureUploads = prequotedTextureUploads,
        prequotedMaterialUploads = prequotedMaterialUploads,
        approvedUploadFeeLinden = approvedUploadFeeLinden,
        anchorOverride = anchorOverride,
        conflictResolution = conflictResolution,
        deletionPolicy = deletionPolicy,
        relativeToRoot = relativeToRoot,
        manifestProvenance = trustedProvenance(project),
        approveInPlaceUpdates = approveInPlaceUpdates,
        onProgress = onProgress,
    )

    @Test
    fun consolidatesConfiguredAndClearedMediaFacesIntoSingleObjectMediaCallPerPrim() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_media_batch",
        )
        val initialEntries = List(6) { idx ->
            MediaEntry(homeUrl = "https://initial-$idx.example.org", widthPx = 512, heightPx = 512)
        }
        val initialPrim = LocalScenePrim(
            localId = 1L,
            name = "MediaWall",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            mediaEntries = initialEntries,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-media-batch", projectName = "MediaWall"),
            prims = listOf(initialPrim),
        )
        val firstOutcome = coordinator.rezOrReconcileTrustedProject(initialProject)
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        assertEquals("Initial rez should send 1 consolidated ObjectMedia call", 1, session.committedObjectMediaBatches.size)
        assertEquals(6, session.committedObjectMediaBatches.single().second.size)

        // Update in-place: 4 distinct configured faces + 2 cleared faces -> 1 ObjectMedia call instead of 5.
        val updatedEntries = listOf(
            MediaEntry(homeUrl = "https://updated-0.example.org", widthPx = 1024, heightPx = 512),
            MediaEntry(homeUrl = "https://updated-1.example.org", widthPx = 1024, heightPx = 512),
            MediaEntry(homeUrl = "https://updated-2.example.org", widthPx = 1024, heightPx = 512),
            MediaEntry(homeUrl = "https://updated-3.example.org", widthPx = 1024, heightPx = 512),
            null,
            null,
        )
        val updatedProject = initialProject.copy(
            prims = listOf(initialPrim.copy(mediaEntries = updatedEntries)),
        )
        session.committedObjectMediaBatches.clear()
        val updateOutcome = coordinator.rezOrReconcileTrustedProject(updatedProject)
        assertTrue("Expected Completed, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(
            "Updating 4 configured faces and 2 cleared faces must execute exactly 1 ObjectMedia call",
            1,
            session.committedObjectMediaBatches.size,
        )
        val (_, sentMap) = session.committedObjectMediaBatches.single()
        assertEquals(6, sentMap.size)
        for (face in 0..3) {
            assertEquals(updatedEntries[face], sentMap[face])
        }
        assertNull(sentMap[4])
        assertNull(sentMap[5])
    }

    @Test
    fun fiftyPrimMultiFacePlanBatchesMaterialsAcrossPrimsBeforeLinking() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_fifty_prim_batch",
        )
        val project = buildFiftyPrimMultiFaceProject(includeMedia = false)

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(50, completed.rezzedCount)
        assertTrue("Expected linkset to be linked", completed.linked)

        // 50 prims * 6 faces = 300 updates each -> at most 2 chunks of 255 each.
        assertEquals("Expected 2 base PBR Apply POSTs (255 + 45)", 2, session.flushedApplyBatches)
        assertEquals("Expected 2 override PBR Modify POSTs (255 + 45)", 2, session.flushedOverrideBatches)
        assertEquals("Expected 2 legacy RenderMaterials PUTs (255 + 45)", 2, session.committedLegacyMaterialBatches.size)
        assertEquals(listOf(255 to 0, 45 to 0, 0 to 255, 0 to 45), session.flushedPbrBatchDetails)
        assertEquals(listOf(255, 45), session.committedLegacyMaterialBatches.map { it.size })

        // Verify strict ordering: all base PBR Apply flushes before any PBR override, and all
        // material batches before Phase 4 linking.
        val firstOverrideIdx = session.callLog.indexOfFirst { it.startsWith("pbrOverride:") }
        val flushIndices = session.callLog.mapIndexedNotNull { idx, entry -> if (entry == "matFlush") idx else null }
        assertEquals(4, flushIndices.size)
        assertTrue(
            "Both base PBR Apply flushes must complete before queuing any PBR overrides",
            flushIndices[1] < firstOverrideIdx,
        )
        val lastMaterialIdx = maxOf(
            flushIndices.last(),
            session.callLog.indexOfLast { it.startsWith("legacyMat:batch:") },
        )
        val linkIdx = session.callLog.indexOfFirst { it.startsWith("link:") }
        assertTrue(
            "All cross-prim material batches must flush before Phase 4 linking",
            lastMaterialIdx in 0 until linkIdx,
        )

        val manifest = requireNotNull(coordinator.loadTrustedManifest(project))
        assertEquals(50, manifest.prims.size)
        for (prim in project.prims) {
            val hash = manifest.prims[prim.localId]?.lastSyncedPropertyHash.orEmpty()
            assertTrue("Expected non-empty synced hash for prim ${prim.localId}", hash.isNotEmpty())
        }
    }

    @Test
    fun partialBatchFailureLeavesFailedBatchPrimsEmptyAndPreservesEarlierBatchHashes() = runTest {
        // Case 1: 2nd PBR Apply batch fails (chunk 1 = prims 1..42 + faces 0..2 of prim 43; chunk 2 = faces 3..5 of prim 43 + prims 44..50).
        val pbrSession = FakeStudioPlanRezSession()
        pbrSession.onFlushMaterialUpdates = { batchIndex, _, _ -> batchIndex != 1 }
        val pbrManifestStore = InMemoryStudioBuildSyncManifestStore()
        val pbrCoordinator = StudioPlanRezCoordinator(
            session = pbrSession,
            manifestStore = pbrManifestStore,
            accountScope = "agni_partial_pbr_fail",
        )
        val project = buildFiftyPrimMultiFaceProject(includeMedia = false)
        val pbrOutcome = pbrCoordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $pbrOutcome", pbrOutcome is StudioPlanRezOutcome.Completed)

        val pbrManifest = requireNotNull(pbrCoordinator.loadTrustedManifest(project))
        for (primId in 1L..42L) {
            assertTrue(
                "Prim $primId was only in successful batch 1 and should retain synced hash",
                pbrManifest.prims[primId]!!.lastSyncedPropertyHash.isNotEmpty(),
            )
        }
        for (primId in 43L..50L) {
            assertEquals(
                "Prim $primId belonged to failed PBR batch 2 and must record empty synced hash",
                "",
                pbrManifest.prims[primId]!!.lastSyncedPropertyHash,
            )
        }

        // Case 2: 2nd Legacy RenderMaterials PUT batch fails.
        val legacySession = FakeStudioPlanRezSession()
        legacySession.onCommitLegacyBatch = { batchIndex, _ -> batchIndex != 1 }
        val legacyManifestStore = InMemoryStudioBuildSyncManifestStore()
        val legacyCoordinator = StudioPlanRezCoordinator(
            session = legacySession,
            manifestStore = legacyManifestStore,
            accountScope = "agni_partial_legacy_fail",
        )
        val legacyOutcome = legacyCoordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $legacyOutcome", legacyOutcome is StudioPlanRezOutcome.Completed)

        val legacyManifest = requireNotNull(legacyCoordinator.loadTrustedManifest(project))
        for (primId in 1L..42L) {
            assertTrue(
                "Prim $primId was only in successful legacy batch 1 and should retain synced hash",
                legacyManifest.prims[primId]!!.lastSyncedPropertyHash.isNotEmpty(),
            )
        }
        for (primId in 43L..50L) {
            assertEquals(
                "Prim $primId belonged to failed legacy batch 2 and must record empty synced hash",
                "",
                legacyManifest.prims[primId]!!.lastSyncedPropertyHash,
            )
        }
    }

    @Test
    fun disconnectBeforeMaterialBatchFlushesReturnsInterruptedAndRetryResumesWithoutDuplicatingPrims() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_disconnect_before_flush",
        )
        val baseMatId = UUID.fromString("aaaaaaaa-1111-4111-8111-000000000001")
        val normTexId = UUID.fromString("bbbbbbbb-2222-4222-8222-000000000001")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-disconnect-flush", projectName = "DisconnectFlush"),
            prims = (1L..3L).map { id ->
                LocalScenePrim(
                    localId = id,
                    parentId = if (id == 1L) 0L else 1L,
                    name = "Prim$id",
                    x = 128f + id,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(baseMatId),
                    faceMaterialOverrides = mapOf(0 to MaterialOverride(metallicFactor = 0.5f)),
                    faceLegacyMaterials = mapOf(0 to LegacyMaterial(normMap = normTexId, specExp = 64)),
                )
            },
        )

        // Drop connection during Phase 3.25 after the base PBR Apply batch flushes so PBR override
        // and legacy RenderMaterials batches are interrupted before finalization.
        session.onFlushMaterialUpdates = { batchIndex, _, _ ->
            if (batchIndex == 0) {
                session.state.value = ConnectionState.DISCONNECTED
            }
            true
        }

        val firstOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Interrupted on disconnect before final batch flushes, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Interrupted)
        assertEquals(3, session.callLog.count { it.startsWith("rezPrim:") })

        val manifestAfterDisconnect = requireNotNull(coordinator.loadTrustedManifest(project))
        assertEquals(3, manifestAfterDisconnect.prims.size)
        for (id in 1L..3L) {
            val record = requireNotNull(manifestAfterDisconnect.prims[id])
            assertTrue("Expected persisted gridFullId for prim $id", record.gridFullId.isNotEmpty())
            assertEquals("Expected empty lastSyncedPropertyHash before final flushes complete", "", record.lastSyncedPropertyHash)
        }

        // Reconnect and retry: must reconcile all 3 prims in-place with zero new rezPrim calls.
        session.state.value = ConnectionState.CONNECTED
        session.onFlushMaterialUpdates = null
        val retryOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed on retry, got $retryOutcome", retryOutcome is StudioPlanRezOutcome.Completed)
        val retryCompleted = retryOutcome as StudioPlanRezOutcome.Completed
        assertEquals("Retry must not duplicate already-rezzed prims", 0, retryCompleted.rezzedCount)
        assertEquals("Retry must reconcile all 3 prims in-place", 3, retryCompleted.updatedCount)
        assertEquals(3, session.callLog.count { it.startsWith("rezPrim:") })

        val manifestAfterRetry = requireNotNull(coordinator.loadTrustedManifest(project))
        for (id in 1L..3L) {
            assertTrue(
                "Expected non-empty synced hash for prim $id after retry",
                manifestAfterRetry.prims[id]!!.lastSyncedPropertyHash.isNotEmpty(),
            )
        }
    }

    @Test
    fun processDeathMidPhase3ResumesMaterialBuildWithZeroDuplicatePrims() = runTest {
        val session = FakeStudioPlanRezSession()
        val initialStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_process_death_phase3"
        val regionId = canonicalRegionIdentity(session.region.value)
        val project = buildFiftyPrimMultiFaceProject(includeMedia = false)

        val coordinator1 = StudioPlanRezCoordinator(
            session = session,
            manifestStore = initialStore,
            accountScope = accountScope,
        )

        var capturedDiskManifest: StudioBuildSyncManifest? = null
        val firstOutcome = coordinator1.rezOrReconcileTrustedProject(
            project = project,
            onProgress = { progress ->
                // Right before prim 26 is rezzed, prims 1..25 have finished Phase 3 and must
                // already be persisted on disk WITHOUT relying on the finally block.
                if (progress.phase == StudioPlanRezPhase.REZZING_PRIMS &&
                    progress.rezzedPrimsCount == 25 &&
                    capturedDiskManifest == null
                ) {
                    capturedDiskManifest = initialStore.load(accountScope, project.manifest.projectId, regionId)
                    throw CancellationException("Simulated Android process death mid-Phase 3")
                }
            },
        )
        assertTrue("Expected Cancelled on simulated process death, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Cancelled)
        assertEquals(25, session.callLog.count { it.startsWith("rezPrim:") })

        // Verify the snapshot captured BEFORE finally ran already has all 25 confirmed prims with empty synced hashes.
        val diskManifest = requireNotNull(capturedDiskManifest) {
            "Expected manifest to be persisted on disk mid-Phase 3 before finally"
        }
        assertEquals(25, diskManifest.prims.size)
        for (primId in 1L..25L) {
            val record = requireNotNull(diskManifest.prims[primId]) { "Missing persisted record for prim $primId" }
            assertTrue("Expected confirmed gridFullId for prim $primId", record.gridFullId.isNotEmpty())
            assertEquals("Expected empty lastSyncedPropertyHash before Phase 3.25 flush", "", record.lastSyncedPropertyHash)
        }

        // Seed a fresh manifest store with ONLY the pre-finally disk snapshot and resume with a fresh coordinator.
        val resumedStore = InMemoryStudioBuildSyncManifestStore()
        resumedStore.save(diskManifest)
        val coordinator2 = StudioPlanRezCoordinator(
            session = session,
            manifestStore = resumedStore,
            accountScope = accountScope,
        )

        val resumePlan = requireNotNull(coordinator2.planTrustedReconciliation(project))
        assertEquals("Expected zero remote drift conflicts on resume", 0, resumePlan.conflictedItems.size)
        assertEquals("Expected prims 1..25 to update in place", 25, resumePlan.updateCount)
        assertEquals("Expected only prims 26..50 to rez", 25, resumePlan.newCount)

        val resumedOutcome = coordinator2.rezOrReconcileTrustedProject(
            project = project,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        )
        assertTrue("Expected Completed on resume, got $resumedOutcome", resumedOutcome is StudioPlanRezOutcome.Completed)
        val completed = resumedOutcome as StudioPlanRezOutcome.Completed
        assertEquals("Resume must rez only the 25 remaining prims", 25, completed.rezzedCount)
        assertEquals("Resume must update the 25 already-rezzed prims in place", 25, completed.updatedCount)
        assertEquals("Total rezPrim calls across crash and resume must equal 50 (zero duplicates)", 50, session.callLog.count { it.startsWith("rezPrim:") })

        val finalManifest = requireNotNull(coordinator2.loadTrustedManifest(project))
        assertEquals(50, finalManifest.prims.size)
        for (primId in 1L..50L) {
            assertTrue(
                "Expected non-empty synced hash for prim $primId after resumed completion",
                finalManifest.prims[primId]!!.lastSyncedPropertyHash.isNotEmpty(),
            )
        }
    }

    @Test
    fun processDeathMidPhase3ForMaterialBuildResumesWithoutDuplicatePrims() = runTest {
        val session = FakeStudioPlanRezSession()
        val firstRunStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_process_death_phase3"
        val regionId = canonicalRegionIdentity(session.region.value)
        val project = buildFiftyPrimMultiFaceProject(includeMedia = false)
        val firstCoordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = firstRunStore,
            accountScope = accountScope,
        )

        var survivingManifest: StudioBuildSyncManifest? = null
        val firstOutcome = firstCoordinator.rezOrReconcileTrustedProject(
            project = project,
            onProgress = { progress ->
                if (progress.phase == StudioPlanRezPhase.REZZING_PRIMS &&
                    progress.rezzedPrimsCount == 25 &&
                    survivingManifest == null
                ) {
                    // Inspect disk state directly mid-Phase 3 before `finally` can execute.
                    val onDisk = requireNotNull(
                        firstRunStore.load(accountScope, project.manifest.projectId, regionId),
                    )
                    assertEquals(
                        "All 25 already-rezzed material prims must be persisted before prim 26 rezzes",
                        25,
                        onDisk.prims.size,
                    )
                    for (id in 1L..25L) {
                        val record = requireNotNull(onDisk.prims[id])
                        assertTrue("Expected confirmed gridFullId for prim $id", record.gridFullId.isNotEmpty())
                        assertEquals(
                            "Pending material prim $id must persist empty lastSyncedPropertyHash",
                            "",
                            record.lastSyncedPropertyHash,
                        )
                    }
                    survivingManifest = onDisk
                    // Halt the first coordinator before prim 26 rezzes; any `finally` write goes to
                    // `firstRunStore`, never to `survivingStore`.
                    throw CancellationException("Simulated process death mid-Phase 3")
                }
            },
        )
        assertTrue("Expected first run to stop mid-Phase 3, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Cancelled)
        assertEquals(25, session.callLog.count { it.startsWith("rezPrim:") })

        // Simulate fresh app process booting with only the manifest captured before process death.
        val survivingStore = InMemoryStudioBuildSyncManifestStore()
        survivingStore.save(requireNotNull(survivingManifest))
        val resumedCoordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = survivingStore,
            accountScope = accountScope,
        )

        val resumePlan = requireNotNull(resumedCoordinator.planTrustedReconciliation(project))
        assertFalse("Resuming after Phase 3 process death must not report remote drift", resumePlan.hasConflicts)
        assertEquals(25, resumePlan.updateCount)
        assertEquals(25, resumePlan.newCount)

        val resumeOutcome = resumedCoordinator.rezOrReconcileTrustedProject(
            project = project,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        )
        assertTrue("Expected Completed on resume, got $resumeOutcome", resumeOutcome is StudioPlanRezOutcome.Completed)
        val completed = resumeOutcome as StudioPlanRezOutcome.Completed
        assertEquals("Prims 1..25 must be updated in place", 25, completed.updatedCount)
        assertEquals("Only prims 26..50 must be newly rezzed", 25, completed.rezzedCount)
        assertEquals("Total rezPrim calls across both runs must be exactly 50 (zero duplicates)", 50, session.callLog.count { it.startsWith("rezPrim:") })

        val finalManifest = requireNotNull(resumedCoordinator.loadTrustedManifest(project))
        assertEquals(50, finalManifest.prims.size)
        for (id in 1L..50L) {
            assertTrue(
                "Expected promoted lastSyncedPropertyHash for prim $id after resume",
                finalManifest.prims[id]!!.lastSyncedPropertyHash.isNotEmpty(),
            )
        }
    }

    @Test
    fun processDeathMidPhase325ResumesWithoutFalseRemoteDriftOrDuplicates() = runTest {
        val session = FakeStudioPlanRezSession()
        val initialStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_process_death_phase325"
        val regionId = canonicalRegionIdentity(session.region.value)
        val project = buildFiftyPrimMultiFaceProject(includeMedia = false)

        val coordinator1 = StudioPlanRezCoordinator(
            session = session,
            manifestStore = initialStore,
            accountScope = accountScope,
        )

        // Let the first PBR Apply batch (batchIndex == 0, 255 faces across prims 1..43) flush and
        // persist its refreshed lastLivePropertyHash via onChunkFlushed, then simulate process death
        // before batchIndex == 1 mutates the scene (and without letting finally affect resumedStore).
        var capturedDiskManifest: StudioBuildSyncManifest? = null
        session.onFlushMaterialUpdates = { batchIndex, _, _ ->
            if (batchIndex == 1 && capturedDiskManifest == null) {
                capturedDiskManifest = initialStore.load(accountScope, project.manifest.projectId, regionId)
                throw CancellationException("Simulated Android process death mid-Phase 3.25")
            }
            true
        }

        val firstOutcome = coordinator1.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Cancelled on simulated process death, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Cancelled)
        assertEquals(50, session.callLog.count { it.startsWith("rezPrim:") })
        assertEquals("Expected only the first PBR Apply batch to have committed", 1, session.flushedApplyBatches - 1)

        val diskManifest = requireNotNull(capturedDiskManifest) {
            "Expected manifest snapshot to be persisted after first PBR Apply batch before finally"
        }
        assertEquals(50, diskManifest.prims.size)
        for (primId in 1L..50L) {
            val record = requireNotNull(diskManifest.prims[primId])
            assertTrue("Expected confirmed gridFullId for prim $primId", record.gridFullId.isNotEmpty())
            assertEquals("Expected empty lastSyncedPropertyHash mid-Phase 3.25", "", record.lastSyncedPropertyHash)
        }

        // Resume with a fresh coordinator using ONLY the pre-finally disk snapshot.
        session.onFlushMaterialUpdates = null
        val resumedStore = InMemoryStudioBuildSyncManifestStore()
        resumedStore.save(diskManifest)
        val coordinator2 = StudioPlanRezCoordinator(
            session = session,
            manifestStore = resumedStore,
            accountScope = accountScope,
        )

        val resumePlan = requireNotNull(coordinator2.planTrustedReconciliation(project))
        assertEquals("Expected zero false CONFLICT_REMOTE_DRIFT after first PBR Apply chunk", 0, resumePlan.conflictedItems.size)
        assertEquals("Expected zero REZ_NEW prims on resume", 0, resumePlan.newCount)
        assertEquals("Expected all 50 prims classified as UPDATE_IN_PLACE", 50, resumePlan.updateCount)

        val resumedOutcome = coordinator2.rezOrReconcileTrustedProject(
            project = project,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        )
        assertTrue("Expected Completed on resume without conflicts, got $resumedOutcome", resumedOutcome is StudioPlanRezOutcome.Completed)
        val completed = resumedOutcome as StudioPlanRezOutcome.Completed
        assertEquals("Resume must not rez any duplicate prims", 0, completed.rezzedCount)
        assertEquals("Resume must update all 50 prims in place", 50, completed.updatedCount)
        assertEquals("Total rezPrim calls must remain 50", 50, session.callLog.count { it.startsWith("rezPrim:") })

        val finalManifest = requireNotNull(coordinator2.loadTrustedManifest(project))
        assertEquals(50, finalManifest.prims.size)
        for (primId in 1L..50L) {
            val record = requireNotNull(finalManifest.prims[primId])
            assertTrue("Expected non-empty synced hash for prim $primId after resume", record.lastSyncedPropertyHash.isNotEmpty())
            val liveObj = requireNotNull(session.scene.get(requireNotNull(record.lastGridLocalId)))
            assertEquals("Expected all 6 faces to have PBR base materials applied", 6, liveObj.materialIds.size)
            assertEquals("Expected all 6 faces to have PBR overrides applied", 6, session.scene.overridesFor(liveObj.localId)?.size)
            assertEquals("Expected all 6 faces to have legacy materials applied", 6, session.scene.localLegacyMaterialsFor(liveObj.localId)?.size)
        }
    }

    @Test
    fun processDeathMidPhase325BetweenMaterialBatchesResumesWithoutFalseRemoteDrift() = runTest {
        val session = FakeStudioPlanRezSession()
        val firstRunStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_process_death_phase325"
        val regionId = canonicalRegionIdentity(session.region.value)
        val project = buildFiftyPrimMultiFaceProject(includeMedia = false)
        val firstCoordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = firstRunStore,
            accountScope = accountScope,
        )

        var survivingManifest: StudioBuildSyncManifest? = null
        // Let batch 0 (first 255 base PBR Apply entries covering prims 1..43) succeed and flush to
        // disk via the per-chunk callback, then simulate abrupt process death right before batch 1.
        session.onFlushMaterialUpdates = { batchIndex, _, _ ->
            if (batchIndex == 1 && survivingManifest == null) {
                val onDisk = requireNotNull(
                    firstRunStore.load(accountScope, project.manifest.projectId, regionId),
                )
                assertEquals(50, onDisk.prims.size)
                for (id in 1L..50L) {
                    assertEquals(
                        "Prim $id must still have empty lastSyncedPropertyHash mid-Phase 3.25",
                        "",
                        onDisk.prims[id]!!.lastSyncedPropertyHash,
                    )
                }
                survivingManifest = onDisk
                session.state.value = ConnectionState.DISCONNECTED
                false
            } else {
                true
            }
        }

        val firstOutcome = firstCoordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected first run to stop mid-Phase 3.25, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Interrupted)
        assertEquals(50, session.callLog.count { it.startsWith("rezPrim:") })

        // Boot a fresh coordinator using only the manifest snapshot written after batch 0 (no `finally`).
        val survivingStore = InMemoryStudioBuildSyncManifestStore()
        survivingStore.save(requireNotNull(survivingManifest))
        session.state.value = ConnectionState.CONNECTED
        session.onFlushMaterialUpdates = null
        val resumedCoordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = survivingStore,
            accountScope = accountScope,
        )

        val resumePlan = requireNotNull(resumedCoordinator.planTrustedReconciliation(project))
        assertFalse(
            "Batch 0 live hash refresh must prevent false CONFLICT_REMOTE_DRIFT on resume",
            resumePlan.hasConflicts,
        )
        assertEquals(50, resumePlan.updateCount)
        assertEquals(0, resumePlan.newCount)

        val resumeOutcome = resumedCoordinator.rezOrReconcileTrustedProject(
            project = project,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        )
        assertTrue("Expected Completed on resume without drift conflict, got $resumeOutcome", resumeOutcome is StudioPlanRezOutcome.Completed)
        val completed = resumeOutcome as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.rezzedCount)
        assertEquals(50, completed.updatedCount)
        assertEquals(50, session.callLog.count { it.startsWith("rezPrim:") })
        assertTrue("Expected legacy material batches to complete on resume", session.committedLegacyMaterialBatches.isNotEmpty())

        val finalManifest = requireNotNull(resumedCoordinator.loadTrustedManifest(project))
        for (id in 1L..50L) {
            assertTrue(
                "Expected promoted lastSyncedPropertyHash for prim $id after resume",
                finalManifest.prims[id]!!.lastSyncedPropertyHash.isNotEmpty(),
            )
            val liveLocalId = requireNotNull(finalManifest.prims[id]!!.lastGridLocalId)
            assertEquals(6, session.scene.overridesFor(liveLocalId).orEmpty().size)
            assertEquals(6, session.scene.localLegacyMaterialsFor(liveLocalId).orEmpty().size)
        }
    }

    @Test
    fun processDeathDuringMediaSuspendAndInPlaceMaterialUpdatePersistsImmediately() = runTest {
        val session = FakeStudioPlanRezSession()
        val initialStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_process_death_media_and_update"
        val regionId = canonicalRegionIdentity(session.region.value)
        val baseMatId = UUID.fromString("aaaaaaaa-1111-4111-8111-000000000099")
        val mediaEntry = MediaEntry(currentUrl = "https://example.invalid/media", homeUrl = "https://example.invalid/media")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-media-kill", projectName = "MediaKill"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    parentId = 0L,
                    name = "MediaMaterialPrim",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(baseMatId),
                    mediaEntries = listOf(mediaEntry),
                ),
            ),
        )

        // Case 1: Process death while suspended in updateObjectMedia during initial rez.
        var provisionalSnapshot: StudioBuildSyncManifest? = null
        session.onUpdateObjectMediaMap = { _, _ ->
            provisionalSnapshot = initialStore.load(accountScope, project.manifest.projectId, regionId)
            throw CancellationException("Simulated process death during updateObjectMedia")
        }
        val coordinator1 = StudioPlanRezCoordinator(session = session, manifestStore = initialStore, accountScope = accountScope)
        val killOutcome = coordinator1.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Cancelled, got $killOutcome", killOutcome is StudioPlanRezOutcome.Cancelled)
        val provisional = requireNotNull(provisionalSnapshot) {
            "Expected provisional manifest record persisted before updateObjectMedia suspended"
        }
        val provisionalRecord = requireNotNull(provisional.prims[1L])
        assertTrue("Expected confirmed gridFullId in provisional record", provisionalRecord.gridFullId.isNotEmpty())
        assertEquals("", provisionalRecord.lastSyncedPropertyHash)

        // Resume from the pre-finally provisional snapshot: must update in place with zero duplicates and zero drift.
        session.onUpdateObjectMediaMap = null
        val resumedStore = InMemoryStudioBuildSyncManifestStore()
        resumedStore.save(provisional)
        val coordinator2 = StudioPlanRezCoordinator(session = session, manifestStore = resumedStore, accountScope = accountScope)
        val resumedOutcome = coordinator2.rezOrReconcileTrustedProject(
            project = project,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        )
        assertTrue("Expected Completed, got $resumedOutcome", resumedOutcome is StudioPlanRezOutcome.Completed)
        val resumedCompleted = resumedOutcome as StudioPlanRezOutcome.Completed
        assertEquals(0, resumedCompleted.rezzedCount)
        assertEquals(1, resumedCompleted.updatedCount)
        assertEquals(1, session.callLog.count { it.startsWith("rezPrim:") })

        // Case 2: In-place update of a material prim must persist empty syncedHash immediately in Phase 3
        // before Phase 3.25 flushes materials.
        val updatedProject = project.copy(
            prims = listOf(
                project.prims.single().copy(
                    materialIds = listOf(UUID.fromString("aaaaaaaa-1111-4111-8111-000000000100")),
                ),
            ),
        )
        var inPlaceMidPhase3Snapshot: StudioBuildSyncManifest? = null
        session.onFlushMaterialUpdates = { _, _, _ ->
            if (inPlaceMidPhase3Snapshot == null) {
                inPlaceMidPhase3Snapshot = resumedStore.load(accountScope, updatedProject.manifest.projectId, regionId)
            }
            true
        }
        val updateOutcome = coordinator2.rezOrReconcileTrustedProject(
            project = updatedProject,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        )
        assertTrue("Expected Completed on in-place material update, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        val beforeFlush = requireNotNull(inPlaceMidPhase3Snapshot)
        assertEquals(
            "In-place update of material prim must persist empty syncedHash before Phase 3.25 flush",
            "",
            beforeFlush.prims[1L]?.lastSyncedPropertyHash,
        )
        val afterFlush = requireNotNull(coordinator2.loadTrustedManifest(updatedProject))
        assertTrue(
            "Synced hash must be promoted after Phase 3.25 flush succeeds",
            afterFlush.prims[1L]!!.lastSyncedPropertyHash.isNotEmpty(),
        )
    }

    @Test
    fun provisionalManifestPersistedBeforeObjectMediaSuspensionAndInPlaceMaterialUpdates() = runTest {
        val session = FakeStudioPlanRezSession()
        val firstRunStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_provisional_media_persist"
        val regionId = canonicalRegionIdentity(session.region.value)
        val baseMatId = UUID.fromString("aaaaaaaa-3333-4333-8333-000000000001")
        val prim1 = LocalScenePrim(
            localId = 1L,
            parentId = 0L,
            name = "MediaPrim1",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            materialIds = listOf(baseMatId),
            mediaEntries = listOf(MediaEntry(homeUrl = "https://prim-1.example.org", widthPx = 512, heightPx = 512)),
        )
        val prim2 = prim1.copy(
            localId = 2L,
            parentId = 1L,
            name = "MediaPrim2",
            x = 130f,
            mediaEntries = listOf(MediaEntry(homeUrl = "https://prim-2.example.org", widthPx = 512, heightPx = 512)),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-provisional-media", projectName = "ProvisionalMedia"),
            prims = listOf(prim1, prim2),
        )
        val firstCoordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = firstRunStore,
            accountScope = accountScope,
        )

        var survivingManifestMidMedia: StudioBuildSyncManifest? = null
        session.onUpdateObjectMediaMap = { _, _ ->
            if (survivingManifestMidMedia == null) {
                // Before ObjectMedia completes, the provisional record for prim 1 must already be on disk.
                val onDisk = requireNotNull(
                    firstRunStore.load(accountScope, project.manifest.projectId, regionId),
                )
                val record = requireNotNull(onDisk.prims[1L])
                assertTrue("Expected provisional gridFullId on disk before ObjectMedia finishes", record.gridFullId.isNotEmpty())
                assertEquals("", record.lastSyncedPropertyHash)
                assertNull("Provisional record must leave lastLivePropertyHash null until apply finishes", record.lastLivePropertyHash)
                survivingManifestMidMedia = onDisk
                session.state.value = ConnectionState.DISCONNECTED
                false
            } else {
                true
            }
        }

        val firstOutcome = firstCoordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected first run to stop after prim 1 ObjectMedia failure/disconnect, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Interrupted)
        assertEquals(1, session.callLog.count { it.startsWith("rezPrim:") })

        // Resume from the provisional manifest snapshot captured during ObjectMedia suspension.
        val survivingStore = InMemoryStudioBuildSyncManifestStore()
        survivingStore.save(requireNotNull(survivingManifestMidMedia))
        session.state.value = ConnectionState.CONNECTED
        session.onUpdateObjectMediaMap = null
        val resumedCoordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = survivingStore,
            accountScope = accountScope,
        )
        val resumeOutcome = resumedCoordinator.rezOrReconcileTrustedProject(
            project = project,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        )
        assertTrue("Expected Completed on resume from provisional record, got $resumeOutcome", resumeOutcome is StudioPlanRezOutcome.Completed)
        val completed = resumeOutcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.updatedCount)
        assertEquals(1, completed.rezzedCount)
        assertEquals(2, session.callLog.count { it.startsWith("rezPrim:") })

        // Now modify both prims locally and verify the in-place update branch persists prim 1
        // immediately with empty lastSyncedPropertyHash before prim 2 begins updating.
        val updatedProject = project.copy(
            prims = listOf(
                prim1.copy(sx = 2f),
                prim2.copy(sx = 2f),
            ),
        )
        var sawInPlacePrim1Persisted = false
        val updateOutcome = resumedCoordinator.rezOrReconcileTrustedProject(
            project = updatedProject,
            onProgress = { progress ->
                if (progress.phase == StudioPlanRezPhase.UPDATING_PRIMS &&
                    progress.updatedPrimsCount == 1 &&
                    !sawInPlacePrim1Persisted
                ) {
                    val onDisk = requireNotNull(
                        survivingStore.load(accountScope, updatedProject.manifest.projectId, regionId),
                    )
                    assertEquals(
                        "In-place updated material prim 1 must persist empty lastSyncedPropertyHash before prim 2 updates",
                        "",
                        onDisk.prims[1L]!!.lastSyncedPropertyHash,
                    )
                    sawInPlacePrim1Persisted = true
                }
            },
        )
        assertTrue("Expected Completed on in-place update, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        assertTrue("Expected to observe immediate in-place persistence for prim 1 before prim 2", sawInPlacePrim1Persisted)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun benchmarkFiftyPrimMultiFaceRezCutsHttpCallsAndSimulatedRttOverNinetyPercent() = runTest {
        val simulatedRttMs = 150L
        val project = buildFiftyPrimMultiFaceProject(includeMedia = true)

        // Serial pre-optimization baseline for 50 prims x (1 base PBR flush + 6 PBR override POSTs
        // + 6 distinct legacy PUTs + 4 media POSTs) = 850 sequential HTTP capability requests.
        val serialMaterialHttpCalls = 50 + (50 * 6) + (50 * 6) // 650 material HTTP calls
        val serialMediaHttpCalls = 50 * 4 // 200 media HTTP calls
        val serialTotalHttpCalls = serialMaterialHttpCalls + serialMediaHttpCalls // 850 total HTTP calls
        val serialSimulatedElapsedMs = serialTotalHttpCalls * simulatedRttMs // 127,500 ms

        val session = FakeStudioPlanRezSession()
        val httpCallCount = AtomicInteger(0)
        session.onFlushMaterialUpdates = { _, _, _ ->
            val _ = httpCallCount.incrementAndGet()
            delay(simulatedRttMs)
            true
        }
        session.onCommitLegacyBatch = { _, _ ->
            val _ = httpCallCount.incrementAndGet()
            delay(simulatedRttMs)
            true
        }
        session.onUpdateObjectMediaMap = { _, _ ->
            val _ = httpCallCount.incrementAndGet()
            delay(simulatedRttMs)
            true
        }

        val coordinator = StudioPlanRezCoordinator(session = session)
        val startVirtualMs = testScheduler.currentTime
        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        val batchedSimulatedElapsedMs = testScheduler.currentTime - startVirtualMs

        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)

        val batchedMaterialHttpCalls =
            session.flushedApplyBatches + session.flushedOverrideBatches + session.committedLegacyMaterialBatches.size
        val batchedMediaHttpCalls = session.committedObjectMediaBatches.size
        val batchedTotalHttpCalls = httpCallCount.get()

        assertTrue(
            "Material sync must use <= 6 HTTP requests (got $batchedMaterialHttpCalls vs serial $serialMaterialHttpCalls)",
            batchedMaterialHttpCalls <= 6,
        )
        assertEquals(
            "Media sync must use 1 ObjectMedia POST per prim (50 total vs serial $serialMediaHttpCalls)",
            50,
            batchedMediaHttpCalls,
        )
        assertEquals(batchedMaterialHttpCalls + batchedMediaHttpCalls, batchedTotalHttpCalls)

        val httpReductionRatio = 1.0 - (batchedTotalHttpCalls.toDouble() / serialTotalHttpCalls.toDouble())
        val rttReductionRatio = 1.0 - (batchedSimulatedElapsedMs.toDouble() / serialSimulatedElapsedMs.toDouble())
        assertTrue(
            "Expected >90% total HTTP call reduction (batched=$batchedTotalHttpCalls, serial=$serialTotalHttpCalls, reduction=${"%.2f".format(Locale.ROOT, httpReductionRatio * 100)}%)",
            httpReductionRatio > 0.90,
        )
        assertTrue(
            "Expected >90% simulated RTT reduction (batched=${batchedSimulatedElapsedMs}ms, serial=${serialSimulatedElapsedMs}ms, reduction=${"%.2f".format(Locale.ROOT, rttReductionRatio * 100)}%)",
            rttReductionRatio > 0.90,
        )
    }

    private fun buildFiftyPrimMultiFaceProject(includeMedia: Boolean): PrimforgeProject {
        val baseMaterials = List(6) { face ->
            UUID.fromString("aaaaaaaa-0000-4000-8000-${String.format(Locale.ROOT, "%012d", face + 1)}")
        }
        val legacyNormMaps = List(6) { face ->
            UUID.fromString("bbbbbbbb-0000-4000-8000-${String.format(Locale.ROOT, "%012d", face + 1)}")
        }
        val prims = (1..50).map { index ->
            val overrides = (0 until 6).associateWith { face ->
                MaterialOverride(
                    metallicFactor = 0.1f * (face + 1),
                    roughnessFactor = 0.2f + 0.05f * face,
                )
            }
            val legacy = (0 until 6).associateWith { face ->
                LegacyMaterial(
                    normMap = legacyNormMaps[face],
                    specExp = 40 + face * 10,
                )
            }
            val media = if (includeMedia) {
                List(4) { face ->
                    MediaEntry(
                        homeUrl = "https://prim-$index-face-$face.example.org",
                        widthPx = 512,
                        heightPx = 512,
                    )
                }
            } else {
                emptyList()
            }
            LocalScenePrim(
                localId = index.toLong(),
                parentId = if (index == 1) 0L else 1L,
                name = "Prim-$index",
                x = 128f + (index % 10),
                y = 128f + (index / 10),
                z = 25f,
                sx = 0.5f,
                sy = 0.5f,
                sz = 0.5f,
                materialIds = baseMaterials,
                faceMaterialOverrides = overrides,
                faceLegacyMaterials = legacy,
                mediaEntries = media,
            )
        }
        return PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-50-prim-bench", projectName = "FiftyPrimBuild"),
            regionName = "Sandbox Region",
            prims = prims,
        )
    }

    @Test
    fun rezWithDescriptionWhenObjectPropertiesEmptyRecordsMatchingBaselineAndResyncSkipsUnchanged() = runTest {
        val session = FakeStudioPlanRezSession().apply {
            populateObjectPropertiesOnRename = false
        }
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "agni_desc_seed")
        val anchor = Vec3(128f, 128f, 25f)

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-desc-seed", projectName = "Described Build"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Signpost",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 2f,
                    inspectInfo = ObjectPropertiesInfo(
                        objectId = UUID(0L, 0L),
                        name = "Signpost",
                        description = "Welcome to the workshop",
                    ),
                ),
            ),
        )

        val firstOutcome = coordinator.rezOrReconcileProject(project, anchorOverride = anchor)
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(project))
        val record = requireNotNull(manifest.prims[1L])
        val liveLocalId = requireNotNull(record.lastGridLocalId)
        val liveObj = requireNotNull(session.scene.get(liveLocalId))
        val fullId = requireNotNull(liveObj.fullId)

        // Simulator ObjectProperties arrives later with the applied name and description.
        val simProps = ObjectPropertiesInfo(
            objectId = fullId,
            name = "Signpost",
            description = "Welcome to the workshop",
            ownerId = SELF_ID,
            ownerMask = 0x7FFFFFFFL,
        )
        session.objectProperties.value = mapOf(fullId to simProps)

        // Recorded baseline must match the hash computed once simulator ObjectProperties arrives.
        assertEquals(computeLiveObjectHash(liveObj, session.scene, simProps), record.lastLivePropertyHash)

        // Re-syncing must classify the untouched prim as SKIP_UNCHANGED, never CONFLICT_REMOTE_DRIFT.
        val plan = requireNotNull(coordinator.planTrustedReconciliation(project, anchorOverride = anchor))
        assertEquals(StudioBuildReconcileActionKind.SKIP_UNCHANGED, plan.items.single().kind)
    }

    @Test
    fun remoteLiveRenameTriggersConflictRemoteDriftAndLegacyV3ManifestStillSkipsUnchanged() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "agni_rename_drift")
        val anchor = Vec3(128f, 128f, 25f)

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-rename-drift", projectName = "Rename Drift Build"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Original Chair",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    inspectInfo = ObjectPropertiesInfo(
                        objectId = UUID(0L, 0L),
                        name = "Original Chair",
                        description = "Oak finish",
                    ),
                ),
            ),
        )

        val firstOutcome = coordinator.rezOrReconcileProject(project, anchorOverride = anchor)
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(project))
        val record = requireNotNull(manifest.prims[1L])
        val liveLocalId = requireNotNull(record.lastGridLocalId)
        val liveObj = requireNotNull(session.scene.get(liveLocalId))
        val fullId = requireNotNull(liveObj.fullId)

        // Changing ONLY the live prim name in session.objectProperties must trigger CONFLICT_REMOTE_DRIFT.
        val renamedProps = requireNotNull(session.objectProperties.value[fullId]).copy(name = "Renamed In-World")
        session.objectProperties.value = session.objectProperties.value + (fullId to renamedProps)
        val driftPlan = requireNotNull(coordinator.planTrustedReconciliation(project, anchorOverride = anchor))
        assertEquals(StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT, driftPlan.items.single().kind)

        // Restore original name and persist legacy v3 live hash: unchanged live prim still classifies as SKIP_UNCHANGED.
        val originalProps = renamedProps.copy(name = "Original Chair")
        session.objectProperties.value = session.objectProperties.value + (fullId to originalProps)
        val legacyV3Hash = computeLiveObjectHashV3(liveObj, session.scene, originalProps)
        manifestStore.save(
            manifest.copy(
                prims = manifest.prims + (1L to record.copy(lastLivePropertyHash = legacyV3Hash)),
            ),
        )
        val v3Plan = requireNotNull(coordinator.planTrustedReconciliation(project, anchorOverride = anchor))
        assertEquals(StudioBuildReconcileActionKind.SKIP_UNCHANGED, v3Plan.items.single().kind)
    }

    @Test
    fun livePrimEditDuringPhase1OrPhase2UploadPausesBeforePhase3AndPersistsPromotedAssets() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "agni_post_upload_conflict")
        val anchor = Vec3(128f, 128f, 25f)

        val basePrim = LocalScenePrim(
            localId = 1L,
            name = "Gallery Wall",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 4f,
            sy = 0.2f,
            sz = 3f,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-post-upload", projectName = "Gallery"),
            prims = listOf(basePrim),
        )
        val firstOutcome = coordinator.rezOrReconcileProject(initialProject, anchorOverride = anchor)
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        val initialManifest = requireNotNull(coordinator.findMatchingManifest(initialProject))
        val liveLocalId = requireNotNull(initialManifest.prims[1L]?.lastGridLocalId)

        // Phase 1 texture upload: simulate a remote live edit happening while the texture uploads.
        val localTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000077")
        val texProject = initialProject.copy(
            prims = listOf(
                basePrim.copy(
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                localTexId to PfsBundledAsset(
                    id = localTexId,
                    kind = PfsAssetKind.TEXTURE,
                    extension = "png",
                    bytes = validTestPng(5),
                ),
            ),
        )
        val phase1Quote = coordinator.quoteAssetUploads(texProject)
        session.callLog.clear()
        session.onUploadTexture = { _, _ ->
            session.scene.updateObjectLocal(liveLocalId) { it.copy(scale = Vec3(5f, 0.2f, 3f)) }
        }
        val phase1Outcome = coordinator.rezOrReconcileTrustedProject(
            project = texProject,
            uploadBundledAssets = true,
            prequotedTextureUploads = phase1Quote.quotesByLocalId,
            prequotedMaterialUploads = phase1Quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = phase1Quote.totalUploadPrice,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
            anchorOverride = anchor,
        )
        assertTrue("Expected ConflictDetected after Phase 1 upload drift, got $phase1Outcome", phase1Outcome is StudioPlanRezOutcome.ConflictDetected)
        val phase1Conflict = phase1Outcome as StudioPlanRezOutcome.ConflictDetected
        assertEquals(1, phase1Conflict.conflicts.size)
        assertEquals(1L, phase1Conflict.conflicts.single().prim.localId)
        // Zero Phase 3 mutations occurred.
        assertFalse(session.callLog.any { it.startsWith("transform:") || it.startsWith("shape:") || it.startsWith("rename:") })
        // Promoted texture UUID mapping is persisted on disk so retries do not re-upload.
        val afterPhase1Manifest = requireNotNull(coordinator.findMatchingManifest(texProject))
        assertTrue(afterPhase1Manifest.promotedTextures.containsKey(localTexId.toString()))

        // Restore live scale, reset manifest live hash to clean state, and test Phase 2 material upload drift.
        session.onUploadTexture = null
        session.scene.updateObjectLocal(liveLocalId) { it.copy(scale = Vec3(4f, 0.2f, 3f)) }
        val localMatId = UUID.fromString("99999999-8888-4777-8666-555555550077")
        val matProject = texProject.copy(
            prims = listOf(
                basePrim.copy(
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                    materialIds = listOf(localMatId),
                ),
            ),
            pbrMaterials = mapOf(
                localMatId to GltfMaterial(
                    baseColor = floatArrayOf(0.8f, 0.2f, 0.2f, 1f),
                    metallicFactor = 0.2f,
                    roughnessFactor = 0.6f,
                ),
            ),
        )
        val phase2Quote = coordinator.quoteAssetUploads(matProject)
        session.callLog.clear()
        session.onUploadMaterial = { _, _ ->
            session.scene.updateObjectLocal(liveLocalId) { it.copy(scale = Vec3(6f, 0.2f, 3f)) }
        }
        val phase2Outcome = coordinator.rezOrReconcileTrustedProject(
            project = matProject,
            uploadBundledAssets = true,
            prequotedTextureUploads = phase2Quote.quotesByLocalId,
            prequotedMaterialUploads = phase2Quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = phase2Quote.totalUploadPrice,
            conflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
            anchorOverride = anchor,
        )
        assertTrue("Expected ConflictDetected after Phase 2 upload drift, got $phase2Outcome", phase2Outcome is StudioPlanRezOutcome.ConflictDetected)
        // Zero Phase 3 mutations occurred.
        assertFalse(session.callLog.any { it.startsWith("transform:") || it.startsWith("shape:") || it.startsWith("rename:") })
        // Promoted material UUID mapping is persisted on disk so retries do not re-upload.
        val afterPhase2Manifest = requireNotNull(coordinator.findMatchingManifest(matProject))
        assertTrue(afterPhase2Manifest.promotedMaterials.containsKey(localMatId.toString()))
    }

    @Test
    fun missingGridBasePbrMaterialSkipsOverrideAndLeavesManifestPrimUnsynced() = runTest {
        val gridMatId = UUID.fromString("aaaaaaaa-9999-4999-8999-000000000001")
        val session = FakeStudioPlanRezSession().apply {
            defaultGridPbrMaterial = null
        }
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_missing_grid_pbr",
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-missing-grid-pbr", projectName = "Missing Grid PBR"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "OverriddenGridMatPrim",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(gridMatId),
                    faceMaterialOverrides = mapOf(0 to MaterialOverride(roughnessFactor = 0.2f)),
                ),
            ),
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals(listOf(gridMatId), session.fetchedBasePbrMaterialIds)
        assertTrue(
            "Must not commit default-white PBR override when grid base material fetch returns null",
            session.committedPbrOverrides.isEmpty(),
        )
        val manifest = requireNotNull(coordinator.loadTrustedManifest(project))
        val primRecord = requireNotNull(manifest.prims[1L])
        assertEquals(
            "Prim with skipped PBR override must not be recorded as synced in the manifest",
            "",
            primRecord.lastSyncedPropertyHash,
        )
    }

    @Test
    fun unreferencedPbrMaterialsAreExcludedFromPlanQuotesAndUploads() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session = session)
        val pngBytes = validTestPng(21)

        val (localOrphanEntry, _) = session.localTextures.register(
            displayName = "OrphanLocalTex",
            width = 16,
            height = 16,
            rgbaBottomUp = ByteArray(16 * 16 * 4) { 0xff.toByte() },
            hasAlpha = false,
            pngBytes = pngBytes,
        )
        val localOrphanTexId = localOrphanEntry.id
        val bundledOrphanTexId = UUID.fromString("eeeeeeee-1001-4000-8000-000000000001")
        val bundledOrphanSpecTexId = UUID.fromString("eeeeeeee-1002-4000-8000-000000000002")
        val orphanMatId = UUID.fromString("eeeeeeee-0001-4000-8000-000000000001")
        val orphanMat = GltfMaterial(
            textures = mapOf(
                TextureSlot.BASE_COLOR to localOrphanTexId,
                TextureSlot.NORMAL to bundledOrphanTexId,
            ),
            specularTextureId = bundledOrphanSpecTexId,
        )

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-orphan-pbr-only", projectName = "Orphan PBR Only"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "PlainPrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
            pbrMaterials = mapOf(orphanMatId to orphanMat),
            assets = mapOf(
                bundledOrphanTexId to PfsBundledAsset(bundledOrphanTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                bundledOrphanSpecTexId to PfsBundledAsset(bundledOrphanSpecTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )

        val plan = project.planAssetUploads()
        assertTrue("Expected empty textureIds, got ${plan.textureIds}", plan.textureIds.isEmpty())
        assertTrue("Expected empty materialIds, got ${plan.materialIds}", plan.materialIds.isEmpty())
        assertTrue(
            "Expected empty resolvedPbrMaterials, got ${plan.resolvedPbrMaterials}",
            plan.resolvedPbrMaterials.isEmpty(),
        )
        assertTrue(project.referencedUploadableTextureIds().isEmpty())
        assertTrue(project.referencedUploadableMaterialIds().isEmpty())
        assertEquals(mapOf(orphanMatId to orphanMat), project.pbrMaterials)

        val quote = coordinator.quoteAssetUploads(project)
        assertTrue(quote.quotesByLocalId.isEmpty())
        assertTrue(quote.materialQuotesByLocalId.isEmpty())
        assertEquals(0, quote.totalUploadPrice)

        val outcome = coordinator.rezOrReconcileProject(project = project, uploadBundledAssets = true)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.uploadedTexturesCount)
        assertEquals(0, completed.uploadedMaterialsCount)
        assertFalse(session.callLog.any { it.startsWith("upload:") || it.startsWith("uploadMat:") })
    }

    @Test
    fun orphanedPbrMaterialExcludesUnusedTexturesWhileKeepingSharedAndLiveMaterialTextures() = runTest {
        val session = FakeStudioPlanRezSession()
        val uploadedTextures = Collections.synchronizedList(ArrayList<String>())
        val uploadedMaterials = Collections.synchronizedList(ArrayList<String>())
        session.onUploadTexture = { name, _ -> val _ = uploadedTextures.add(name) }
        session.onUploadMaterial = { name, _ -> val _ = uploadedMaterials.add(name) }
        val coordinator = StudioPlanRezCoordinator(session = session)
        val pngBytes = validTestPng(22)

        val (sharedFaceEntry, _) = session.localTextures.register(
            displayName = "SharedFaceTex",
            width = 16,
            height = 16,
            rgbaBottomUp = ByteArray(16 * 16 * 4) { 0xff.toByte() },
            hasAlpha = false,
            pngBytes = pngBytes,
        )
        val sharedFaceTexId = sharedFaceEntry.id
        val orphanOnlyTexId = UUID.fromString("f0000001-1001-4000-8000-000000000001")
        val livePbrTexId = UUID.fromString("f0000002-1002-4000-8000-000000000002")
        val liveAssetOnlyTexId = UUID.fromString("f0000003-1003-4000-8000-000000000003")
        val spotlightTexId = UUID.fromString("f0000004-1004-4000-8000-000000000004")
        val legacyNormTexId = UUID.fromString("f0000005-1005-4000-8000-000000000005")

        val orphanMatId = UUID.fromString("e0000001-0001-4000-8000-000000000001")
        val liveMatId = UUID.fromString("e0000002-0002-4000-8000-000000000002")
        val liveAssetOnlyMatId = UUID.fromString("e0000003-0003-4000-8000-000000000003")

        val orphanMat = GltfMaterial(
            textures = mapOf(
                TextureSlot.BASE_COLOR to sharedFaceTexId,
                TextureSlot.NORMAL to orphanOnlyTexId,
            ),
        )
        val liveMat = GltfMaterial(
            textures = mapOf(TextureSlot.BASE_COLOR to livePbrTexId),
            transmissionFactor = 0.4f,
            transmissionTextureId = livePbrTexId,
        )
        val liveAssetOnlyMat = GltfMaterial(
            thicknessFactor = 0.25f,
            thicknessTextureId = liveAssetOnlyTexId,
        )

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-shared-and-orphan-pbr", projectName = "Shared + Orphan PBR"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "ActivePrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(sharedFaceTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                    lightImage = LightImageParams(
                        texture = spotlightTexId,
                        fov = 1f,
                        focus = 0f,
                        ambiance = 0f,
                    ),
                    materialIds = listOf(liveMatId, liveAssetOnlyMatId),
                    faceLegacyMaterials = mapOf(
                        0 to LegacyMaterial(normMap = legacyNormTexId),
                    ),
                ),
            ),
            pbrMaterials = mapOf(
                orphanMatId to orphanMat,
                liveMatId to liveMat,
            ),
            assets = mapOf(
                orphanOnlyTexId to PfsBundledAsset(orphanOnlyTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                livePbrTexId to PfsBundledAsset(livePbrTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                liveAssetOnlyTexId to PfsBundledAsset(liveAssetOnlyTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                spotlightTexId to PfsBundledAsset(spotlightTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                legacyNormTexId to PfsBundledAsset(legacyNormTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                liveAssetOnlyMatId to PfsBundledAsset(
                    id = liveAssetOnlyMatId,
                    extension = "gltf",
                    bytes = liveAssetOnlyMat.toGltfJson().toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val plan = project.planAssetUploads()
        assertEquals(
            listOf(sharedFaceTexId, spotlightTexId, legacyNormTexId, livePbrTexId, liveAssetOnlyTexId),
            plan.textureIds,
        )
        assertEquals(listOf(liveMatId, liveAssetOnlyMatId), plan.materialIds)
        assertEquals(setOf(liveMatId, liveAssetOnlyMatId), plan.resolvedPbrMaterials.keys)
        assertFalse(orphanMatId in plan.resolvedPbrMaterials)
        assertFalse(orphanOnlyTexId in plan.textureIds)
        assertEquals(plan.textureIds, project.referencedUploadableTextureIds())

        val noPbrPlan = project.planAssetUploads(includePbrMaterials = false)
        assertEquals(listOf(sharedFaceTexId, spotlightTexId, legacyNormTexId), noPbrPlan.textureIds)
        assertTrue(noPbrPlan.materialIds.isEmpty())
        assertTrue(noPbrPlan.resolvedPbrMaterials.isEmpty())

        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(
            setOf(sharedFaceTexId, spotlightTexId, legacyNormTexId, livePbrTexId, liveAssetOnlyTexId),
            quote.quotesByLocalId.keys,
        )
        assertEquals(setOf(liveMatId, liveAssetOnlyMatId), quote.materialQuotesByLocalId.keys)
        assertEquals(70, quote.totalUploadPrice)

        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(5, completed.uploadedTexturesCount)
        assertEquals(2, completed.uploadedMaterialsCount)
        assertFalse(uploadedTextures.any { it.contains(orphanOnlyTexId.toString().take(8)) })
        assertFalse(uploadedMaterials.any { it.contains(orphanMatId.toString().take(8)) })
        assertTrue(orphanMatId in project.pbrMaterials)
    }

    @Test
    fun planAssetUploadsResolvesReferencedAssetOnlyAndPrefersProjectPbrMaterialInOrder() {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val assetOnlyTexId = UUID.fromString("eeeeeeee-0001-4000-8000-000000000001")
        val assetOnlySpecularColorTexId = UUID.fromString("eeeeeeee-0002-4000-8000-000000000002")
        val pbrPreferredTexId = UUID.fromString("eeeeeeee-0003-4000-8000-000000000003")
        val shadowedAssetTexId = UUID.fromString("eeeeeeee-0004-4000-8000-000000000004")
        val unreferencedAssetMatTexId = UUID.fromString("eeeeeeee-0005-4000-8000-000000000005")
        val assetOnlyMatId = UUID.fromString("eeeeeeee-0006-4000-8000-000000000006")
        val dualMatId = UUID.fromString("eeeeeeee-0007-4000-8000-000000000007")
        val unreferencedAssetMatId = UUID.fromString("eeeeeeee-0008-4000-8000-000000000008")

        val assetOnlyMat = GltfMaterial(
            textures = mapOf(TextureSlot.BASE_COLOR to assetOnlyTexId),
            specularColorTextureId = assetOnlySpecularColorTexId,
        )
        val pbrPreferredMat = GltfMaterial(
            textures = mapOf(TextureSlot.BASE_COLOR to pbrPreferredTexId),
        )
        val shadowedAssetMat = GltfMaterial(
            textures = mapOf(TextureSlot.BASE_COLOR to shadowedAssetTexId),
        )
        val unreferencedAssetMat = GltfMaterial(
            textures = mapOf(TextureSlot.BASE_COLOR to unreferencedAssetMatTexId),
        )

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-asset-only-pbr", projectName = "Asset-Only PBR"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "FirstPrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(assetOnlyMatId, Llsd.NIL_UUID, dualMatId, assetOnlyMatId),
                ),
            ),
            pbrMaterials = linkedMapOf(dualMatId to pbrPreferredMat),
            assets = linkedMapOf(
                assetOnlyTexId to PfsBundledAsset(assetOnlyTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                assetOnlySpecularColorTexId to PfsBundledAsset(assetOnlySpecularColorTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                pbrPreferredTexId to PfsBundledAsset(pbrPreferredTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                shadowedAssetTexId to PfsBundledAsset(shadowedAssetTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                unreferencedAssetMatTexId to PfsBundledAsset(unreferencedAssetMatTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
                assetOnlyMatId to PfsBundledAsset(
                    id = assetOnlyMatId,
                    extension = "gltf",
                    bytes = assetOnlyMat.toGltfJson().toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
                dualMatId to PfsBundledAsset(
                    id = dualMatId,
                    extension = "gltf",
                    bytes = shadowedAssetMat.toGltfJson().toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
                unreferencedAssetMatId to PfsBundledAsset(
                    id = unreferencedAssetMatId,
                    extension = "gltf",
                    bytes = unreferencedAssetMat.toGltfJson().toByteArray(Charsets.UTF_8),
                    kind = PfsAssetKind.GLTF_MATERIAL,
                ),
            ),
        )

        val plan = project.planAssetUploads()
        assertEquals(listOf(assetOnlyMatId, dualMatId), plan.materialIds)
        assertEquals(listOf(assetOnlyMatId, dualMatId), plan.resolvedPbrMaterials.keys.toList())
        assertEquals(pbrPreferredMat, plan.resolvedPbrMaterials[dualMatId])
        assertEquals(
            listOf(assetOnlyTexId, assetOnlySpecularColorTexId, pbrPreferredTexId),
            plan.textureIds,
        )
    }

    @Test
    fun bundledPngTextureIsTranscodedToValidJ2cWithTopDownRowOrientation() = runTest {
        val session = FakeStudioPlanRezSession()
        val uploadedBytes = ArrayList<ByteArray>()
        session.onUploadTexture = { _, bytes -> uploadedBytes += bytes }
        val coordinator = StudioPlanRezCoordinator(session = session)
        val texId = UUID.fromString("eeeeeeee-0001-4000-8000-000000000001")

        // Build a 4x4 bottom-up RGBA8 image where bottom row (y=0) is red and top row (y=3) is blue.
        val rgbaBottomUp = ByteArray(4 * 4 * 4)
        for (y in 0 until 4) {
            for (x in 0 until 4) {
                val i = (y * 4 + x) * 4
                rgbaBottomUp[i] = if (y == 0) 255.toByte() else 0
                rgbaBottomUp[i + 1] = 0
                rgbaBottomUp[i + 2] = if (y == 3) 255.toByte() else 0
                rgbaBottomUp[i + 3] = 255.toByte()
            }
        }
        val pngBytes = MinimalRgbaPngCodec.encodePng(rgbaBottomUp, width = 4, height = 4)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-png-transcode", projectName = "PNG Transcode"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "TexturedBox",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                texId to PfsBundledAsset(texId, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )

        val quote = coordinator.quoteAssetUploads(project)
        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, uploadedBytes.size)
        val uploaded = uploadedBytes.single()
        assertTrue("Expected .j2c SOC marker", MeshUploadEncoder.isJpeg2000Codestream(uploaded))
        val meta = requireNotNull(J2kHeader.probe(uploaded))
        assertEquals(4, meta.width)
        assertEquals(4, meta.height)

        // J2kDecoder.decode returns top-down RGBA8: row 0 must be the top row (blue), row 3 must be bottom (red).
        val decoded = J2kDecoder.decode(uploaded)
        assertEquals(4, decoded.width)
        assertEquals(4, decoded.height)
        assertEquals(0, decoded.data[0].toInt() and 0xFF)
        assertEquals(255, decoded.data[2].toInt() and 0xFF)
        val bottomRowIdx = (3 * 4) * 4
        assertEquals(255, decoded.data[bottomRowIdx].toInt() and 0xFF)
        assertEquals(0, decoded.data[bottomRowIdx + 2].toInt() and 0xFF)
    }

    @Test
    fun bundledValidJ2cTextureIsPassedThroughWithoutReencoding() = runTest {
        val session = FakeStudioPlanRezSession()
        val uploadedBytes = ArrayList<ByteArray>()
        session.onUploadTexture = { _, bytes -> uploadedBytes += bytes }
        val coordinator = StudioPlanRezCoordinator(session = session)
        val texId = UUID.fromString("eeeeeeee-0002-4000-8000-000000000002")
        val originalJ2c = validTestJ2c(7)

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-j2c-passthrough", projectName = "J2C Passthrough"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "J2cBox",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                texId to PfsBundledAsset(texId, "j2k", originalJ2c, PfsAssetKind.TEXTURE),
            ),
        )

        val quote = coordinator.quoteAssetUploads(project)
        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, uploadedBytes.size)
        assertArrayEquals(originalJ2c, uploadedBytes.single())
    }

    @Test
    fun bundledJp2TextureExtractsInnerJp2cCodestreamSlice() = runTest {
        val session = FakeStudioPlanRezSession()
        val uploadedBytes = ArrayList<ByteArray>()
        session.onUploadTexture = { _, bytes -> uploadedBytes += bytes }
        val coordinator = StudioPlanRezCoordinator(session = session)
        val texId = UUID.fromString("eeeeeeee-0003-4000-8000-000000000003")
        val innerJ2c = validTestJ2c(9)
        val jp2Bytes = wrapInJp2Container(innerJ2c)

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-jp2-extract", projectName = "JP2 Extract"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Jp2Box",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                texId to PfsBundledAsset(texId, "jp2", jp2Bytes, PfsAssetKind.TEXTURE),
            ),
        )

        val quote = coordinator.quoteAssetUploads(project)
        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, uploadedBytes.size)
        assertArrayEquals(innerJ2c, uploadedBytes.single())
        assertTrue(MeshUploadEncoder.isJpeg2000Codestream(uploadedBytes.single()))
        assertNotNull(J2kHeader.probe(uploadedBytes.single()))
    }

    @Test
    fun localTextureEntryEncodesDirectlyFromTextureDataWhenPngBytesEmpty() = runTest {
        val session = FakeStudioPlanRezSession()
        val uploadedBytes = ArrayList<ByteArray>()
        session.onUploadTexture = { _, bytes -> uploadedBytes += bytes }
        val rgbaBottomUp = ByteArray(4 * 4 * 4)
        for (y in 0 until 4) {
            for (x in 0 until 4) {
                val i = (y * 4 + x) * 4
                rgbaBottomUp[i] = if (y == 0) 200.toByte() else 10
                rgbaBottomUp[i + 1] = if (y == 3) 220.toByte() else 20
                rgbaBottomUp[i + 2] = 30
                rgbaBottomUp[i + 3] = 255.toByte()
            }
        }
        val (registered, _) = session.localTextures.register(
            displayName = "BitmapOnlyLocal",
            width = 4,
            height = 4,
            rgbaBottomUp = rgbaBottomUp,
            hasAlpha = false,
            pngBytes = ByteArray(0),
        )
        val coordinator = StudioPlanRezCoordinator(session = session)
        val plan = StudioPlan(
            name = "BitmapOnlyPlan",
            prims = listOf(
                StudioPlanPrim(
                    name = "Wall",
                    textures = TextureEntry(
                        default = FaceAppearance(registered.id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
        )

        val quote = coordinator.quoteLocalTextureUploads(plan)
        assertEquals(setOf(registered.id), quote.quotesByLocalId.keys)
        assertTrue(quote.missingPayloadIds.isEmpty())

        val outcome = coordinator.rezPlan(
            plan = plan,
            uploadLocalTextures = true,
            prequotedUploads = quote.quotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, uploadedBytes.size)
        val uploaded = uploadedBytes.single()
        assertTrue(MeshUploadEncoder.isJpeg2000Codestream(uploaded))
        assertNotNull(J2kHeader.probe(uploaded))

        val decoded = J2kDecoder.decode(uploaded)
        assertEquals(4, decoded.width)
        assertEquals(4, decoded.height)
        // Top row in decoded J2K must match y=3 (green=220), bottom row must match y=0 (red=200).
        assertEquals(220, decoded.data[1].toInt() and 0xFF)
        assertEquals(200, decoded.data[(3 * 4) * 4].toInt() and 0xFF)
    }

    @Test
    fun corruptAndUnsupportedBundledTexturesAreRejectedBeforeQuoting() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session = session)
        val corruptTexId = UUID.fromString("eeeeeeee-0004-4000-8000-000000000004")
        val tgaTexId = UUID.fromString("eeeeeeee-0005-4000-8000-000000000005")

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-corrupt-tex", projectName = "Corrupt Textures"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "CorruptBox",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(corruptTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = mapOf(
                            0 to FaceAppearance(tgaTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                corruptTexId to PfsBundledAsset(corruptTexId, "png", byteArrayOf(0x00, 0x01, 0x02, 0x03), PfsAssetKind.TEXTURE),
                tgaTexId to PfsBundledAsset(tgaTexId, "tga", byteArrayOf(0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 4, 0, 4, 0, 32, 8), PfsAssetKind.TEXTURE),
            ),
        )

        val quote = coordinator.quoteAssetUploads(project)
        assertTrue("Corrupt/unsupported textures must not be quoted", quote.quotesByLocalId.isEmpty())
        assertEquals(0, quote.totalUploadPrice)
        assertEquals(listOf(corruptTexId, tgaTexId), quote.missingPayloadIds)
        assertTrue("No quote RPC should have been made, got ${session.callLog}", session.callLog.isEmpty())

        val outcome = coordinator.rezOrReconcileProject(project = project, uploadBundledAssets = true)
        assertTrue("Expected Failed, got $outcome", outcome is StudioPlanRezOutcome.Failed)
        val failed = outcome as StudioPlanRezOutcome.Failed
        val reason = failed.failureReason as StudioPlanRezFailureReason.MissingBundledAssetPayload
        assertEquals(listOf(corruptTexId, tgaTexId), reason.missingTextureIds)
        assertTrue("No upload RPC should have been made, got ${session.callLog}", session.callLog.isEmpty())
    }

    @Test
    fun quoteFollowedByRezTranscodesBundledTextureOnlyOnce() = runTest {
        val session = FakeStudioPlanRezSession()
        val decodeCount = AtomicInteger(0)
        val countingCodec = object : LocalTexturePngCodec {
            override fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray = MinimalRgbaPngCodec.encodePng(rgbaBottomUp, width, height)

            override fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba? {
                decodeCount.incrementAndGet()
                return MinimalRgbaPngCodec.decodePng(pngBytes, maxDimension)
            }
        }
        val coordinator = StudioPlanRezCoordinator(session = session, pngCodec = countingCodec)
        val texId = UUID.fromString("eeeeeeee-0006-4000-8000-000000000006")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-single-transcode", projectName = "Single Transcode"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "CachedBox",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                texId to PfsBundledAsset(texId, "png", validTestPng(11), PfsAssetKind.TEXTURE),
            ),
        )

        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(setOf(texId), quote.quotesByLocalId.keys)
        assertEquals(1, decodeCount.get())

        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals("Expected transcoding to run once across quote and rez", 1, decodeCount.get())
    }

    @Test
    fun rezOrReconcileProjectFailsClosedWhenUploadQuotesOrFeeApprovalMissing() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session = session)
        val texId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000091")
        val matId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000092")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-fee-guard", projectName = "Fee Guard"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "GuardedPrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                    materialIds = listOf(matId),
                ),
            ),
            pbrMaterials = mapOf(matId to GltfMaterial(metallicFactor = 0.4f, roughnessFactor = 0.5f)),
            assets = mapOf(
                texId to PfsBundledAsset(id = texId, extension = "png", bytes = validTestPng(91), kind = PfsAssetKind.TEXTURE),
            ),
        )

        // 1. Missing quotes -> Blocked(UploadFeeQuoteRequired) with zero upload/rez calls.
        val missingQuoteOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 100,
        )
        assertTrue("Expected Blocked for missing quotes, got $missingQuoteOutcome", missingQuoteOutcome is StudioPlanRezOutcome.Blocked)
        assertTrue(
            StudioPlanPreflightBlocker.UploadFeeQuoteRequired(unquotedAssetCount = 2) in
                (missingQuoteOutcome as StudioPlanRezOutcome.Blocked).preflight.blockers,
        )
        assertTrue("Expected zero upload or rez calls, got ${session.callLog}", session.callLog.isEmpty())

        // 2. Quoted (L$20 total) but approvedUploadFeeLinden == null -> Blocked(UploadFeeApprovalRequired).
        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(20, quote.totalUploadPrice)
        session.callLog.clear()
        val unapprovedOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = null,
        )
        assertTrue("Expected Blocked for unapproved fee, got $unapprovedOutcome", unapprovedOutcome is StudioPlanRezOutcome.Blocked)
        assertTrue(
            StudioPlanPreflightBlocker.UploadFeeApprovalRequired(quotedUploadFeeLinden = 20, approvedUploadFeeLinden = null) in
                (unapprovedOutcome as StudioPlanRezOutcome.Blocked).preflight.blockers,
        )
        assertTrue("Expected zero upload or rez calls, got ${session.callLog}", session.callLog.isEmpty())

        // 3. Quoted (L$20 total) but approvedUploadFeeLinden == 10 (< 20) -> Blocked(UploadFeeApprovalRequired).
        val underCapOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = 10,
        )
        assertTrue("Expected Blocked for insufficient fee cap, got $underCapOutcome", underCapOutcome is StudioPlanRezOutcome.Blocked)
        assertTrue(
            StudioPlanPreflightBlocker.UploadFeeApprovalRequired(quotedUploadFeeLinden = 20, approvedUploadFeeLinden = 10) in
                (underCapOutcome as StudioPlanRezOutcome.Blocked).preflight.blockers,
        )
        assertTrue("Expected zero upload or rez calls, got ${session.callLog}", session.callLog.isEmpty())

        // 4. Quoted (L$20 total) with approvedUploadFeeLinden == 20 -> Completed.
        val approvedOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            prequotedMaterialUploads = quote.materialQuotesByLocalId,
            approvedUploadFeeLinden = 20,
        )
        assertTrue("Expected Completed with approved fee, got $approvedOutcome", approvedOutcome is StudioPlanRezOutcome.Completed)
        val completed = approvedOutcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.uploadedTexturesCount)
        assertEquals(1, completed.uploadedMaterialsCount)
    }

    @Test
    fun rezOrReconcileProjectAllowsFreeZeroLindenQuotesWithoutExplicitFeeApproval() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session = session)
        val texId = UUID.fromString("cccccccc-0000-4000-8000-000000000093")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-free-upload", projectName = "Free Upload"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "FreePrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                texId to PfsBundledAsset(id = texId, extension = "png", bytes = validTestPng(93), kind = PfsAssetKind.TEXTURE),
            ),
        )
        val freeQuote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "texture",
            assetTypeCode = 0,
            invTypeCode = 0,
            folderId = UUID.randomUUID(),
            name = "FreeTex",
            description = "",
            nextOwnerMask = 581632,
            uploaderUrl = "https://sim.example/upload/free",
            uploadPrice = 0,
        )
        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = mapOf(texId to freeQuote),
            approvedUploadFeeLinden = null,
        )
        assertTrue("Expected Completed for L$0 quote without paid approval, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, (outcome as StudioPlanRezOutcome.Completed).uploadedTexturesCount)
    }

    private fun validTestPng(seed: Int = 1): ByteArray {
        val rgba = ByteArray(4 * 4 * 4) { idx ->
            when (idx % 4) {
                0 -> ((seed * 37 + idx) and 0xFF).toByte()
                1 -> ((seed * 73 + idx) and 0xFF).toByte()
                2 -> ((seed * 19 + idx) and 0xFF).toByte()
                else -> 0xFF.toByte()
            }
        }
        return MinimalRgbaPngCodec.encodePng(rgba, width = 4, height = 4)
    }

    private fun validTestJ2c(seed: Int = 1): ByteArray {
        val rgba = ByteArray(4 * 4 * 4) { idx ->
            when (idx % 4) {
                0 -> ((seed * 41 + idx) and 0xFF).toByte()
                1 -> ((seed * 59 + idx) and 0xFF).toByte()
                2 -> ((seed * 23 + idx) and 0xFF).toByte()
                else -> 0xFF.toByte()
            }
        }
        return J2kEncoder.encode(width = 4, height = 4, components = 4, pixels = rgba).bytes
    }

    private fun wrapInJp2Container(codestream: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        // JP2 Signature box (12 bytes): length=12, type="jP  ", content=0D 0A 87 0A
        out.write(
            byteArrayOf(
                0x00, 0x00, 0x00, 0x0C,
                0x6A, 0x50, 0x20, 0x20,
                0x0D, 0x0A, 0x87.toByte(), 0x0A,
            ),
        )
        // jp2c box: length = 8 + codestream.size, type = "jp2c"
        val boxLen = 8 + codestream.size
        out.write(
            byteArrayOf(
                ((boxLen ushr 24) and 0xFF).toByte(),
                ((boxLen ushr 16) and 0xFF).toByte(),
                ((boxLen ushr 8) and 0xFF).toByte(),
                (boxLen and 0xFF).toByte(),
                0x6A,
                0x70,
                0x32,
                0x63,
            ),
        )
        out.write(codestream)
        return out.toByteArray()
    }

    private fun assertVec3Equals(expected: Vec3, actual: Vec3, eps: Float) {
        assertEquals("x mismatch: expected=$expected actual=$actual", expected.x, actual.x, eps)
        assertEquals("y mismatch: expected=$expected actual=$actual", expected.y, actual.y, eps)
        assertEquals("z mismatch: expected=$expected actual=$actual", expected.z, actual.z, eps)
    }

    private fun assertQuatEquivalent(expected: Quat, actual: Quat, eps: Float) {
        val dot = kotlin.math.abs(expected.normalized().dot(actual.normalized()))
        assertTrue("Quat mismatch: expected=$expected actual=$actual (|dot|=$dot)", dot >= 1f - eps)
    }

    @Test
    fun gridBasePbrMaterialFetchFailureSkipsOverrideAndRetriesOnNextReconciliation() = runTest {
        val gridMatId = UUID.fromString("aaaaaaaa-9999-4999-8999-000000000001")
        val albedoTex = UUID.fromString("bbbbbbbb-9999-4999-8999-000000000001")
        val normalTex = UUID.fromString("bbbbbbbb-9999-4999-8999-000000000002")
        val gridBaseMaterial = GltfMaterial(
            baseColor = floatArrayOf(0.4f, 0.5f, 0.6f, 1f),
            metallicFactor = 0.85f,
            roughnessFactor = 0.9f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to albedoTex,
                TextureSlot.NORMAL to normalTex,
            ),
        )

        val session = FakeStudioPlanRezSession().apply {
            gridPbrMaterials[gridMatId] = null
        }
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_grid_pbr_retry",
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-grid-pbr-retry", projectName = "GridPbrRetry"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "GridMatPrim",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(gridMatId),
                    faceMaterialOverrides = mapOf(
                        0 to MaterialOverride(roughnessFactor = 0.2f),
                    ),
                ),
            ),
        )

        // Pass 1: grid base material fails to load -> no default-white override queued, manifest left unsynced.
        val firstOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        assertTrue("Must not queue destructive override when grid base material is unavailable", session.committedPbrOverrides.isEmpty())
        val manifestAfterFailure = requireNotNull(coordinator.loadTrustedManifest(project))
        assertEquals(
            "Prim must not be marked synced when grid base material fetch failed",
            "",
            manifestAfterFailure.prims[1L]?.lastSyncedPropertyHash,
        )

        // Pass 2: grid base material becomes available -> reconciles in-place, merges override, and marks synced.
        session.gridPbrMaterials[gridMatId] = gridBaseMaterial
        val secondOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $secondOutcome", secondOutcome is StudioPlanRezOutcome.Completed)
        val completed = secondOutcome as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.rezzedCount)
        assertEquals(1, completed.updatedCount)
        assertEquals(1, session.committedPbrOverrides.size)

        val merged = session.committedPbrOverrides.single().third
        assertEquals(0.2f, merged.roughnessFactor, 1e-5f)
        assertEquals(0.85f, merged.metallicFactor, 1e-5f)
        assertEquals(albedoTex, merged.textures[TextureSlot.BASE_COLOR])
        assertEquals(normalTex, merged.textures[TextureSlot.NORMAL])

        val manifestAfterRetry = requireNotNull(coordinator.loadTrustedManifest(project))
        assertTrue(
            "Prim should be recorded as synced once grid base material override succeeds",
            manifestAfterRetry.prims[1L]?.lastSyncedPropertyHash.orEmpty().isNotEmpty(),
        )
    }

    @Test
    fun quoteAndRezTranscodeTexturesOnInjectedTranscodeDispatcher() = runTest {
        val workerName = "studio-transcode-test-worker"
        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, workerName).apply { isDaemon = true }
        }.asCoroutineDispatcher()
        try {
            val uploadedBytes = Collections.synchronizedList(ArrayList<ByteArray>())
            val session = FakeStudioPlanRezSession().apply {
                onUploadTexture = { _, bytes -> val _ = uploadedBytes.add(bytes) }
            }
            val decodeThreads = Collections.synchronizedList(ArrayList<String>())
            val threadTrackingCodec = object : LocalTexturePngCodec {
                override fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray = MinimalRgbaPngCodec.encodePng(rgbaBottomUp, width, height)

                override fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba? {
                    val _ = decodeThreads.add(Thread.currentThread().name)
                    return MinimalRgbaPngCodec.decodePng(pngBytes, maxDimension)
                }
            }
            val coordinator = StudioPlanRezCoordinator(
                session = session,
                pngCodec = threadTrackingCodec,
                transcodeDispatcher = dispatcher,
            )
            val texId = UUID.fromString("eeeeeeee-0007-4000-8000-000000000007")
            val project = PrimforgeProject(
                manifest = PfsManifest(projectId = "proj-transcode-dispatcher", projectName = "Transcode Dispatcher"),
                prims = listOf(
                    LocalScenePrim(
                        localId = 1L,
                        name = "OffloadedBox",
                        x = 0f,
                        y = 0f,
                        z = 0f,
                        sx = 1f,
                        sy = 1f,
                        sz = 1f,
                        textures = TextureEntry(
                            default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            faces = emptyMap(),
                        ),
                    ),
                ),
                assets = mapOf(
                    texId to PfsBundledAsset(texId, "png", validTestPng(17), PfsAssetKind.TEXTURE),
                ),
            )

            assertNotEquals(workerName, Thread.currentThread().name)

            val quote = coordinator.quoteAssetUploads(project)
            assertEquals(setOf(texId), quote.quotesByLocalId.keys)
            assertEquals(listOf(workerName), decodeThreads.toList())

            coordinator.clearTranscodedCache()

            val outcome = coordinator.rezOrReconcileProject(
                project = project,
                uploadBundledAssets = true,
                prequotedTextureUploads = quote.quotesByLocalId,
                approvedUploadFeeLinden = quote.totalUploadPrice,
            )
            assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
            assertEquals(listOf(workerName, workerName), decodeThreads.toList())
            assertEquals(1, uploadedBytes.size)
            assertNotNull(J2kHeader.probe(uploadedBytes.single()))
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun cancelingQuoteStopsSubsequentTextureTranscodes() = runTest {
        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "studio-cancel-quote-worker").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val firstDecodeEntered = CompletableDeferred<Unit>()
        val allowFirstDecodeFinish = CountDownLatch(1)
        try {
            val session = FakeStudioPlanRezSession()
            val decodeCount = AtomicInteger(0)
            val blockingCodec = object : LocalTexturePngCodec {
                override fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray = MinimalRgbaPngCodec.encodePng(rgbaBottomUp, width, height)

                override fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba? {
                    if (decodeCount.incrementAndGet() == 1) {
                        val _ = firstDecodeEntered.complete(Unit)
                        val _ = allowFirstDecodeFinish.await(5L, TimeUnit.SECONDS)
                    }
                    return MinimalRgbaPngCodec.decodePng(pngBytes, maxDimension)
                }
            }
            val coordinator = StudioPlanRezCoordinator(
                session = session,
                pngCodec = blockingCodec,
                transcodeDispatcher = dispatcher,
            )
            val tex1 = UUID.fromString("eeeeeeee-0008-4000-8000-000000000001")
            val tex2 = UUID.fromString("eeeeeeee-0008-4000-8000-000000000002")
            val tex3 = UUID.fromString("eeeeeeee-0008-4000-8000-000000000003")
            val project = PrimforgeProject(
                manifest = PfsManifest(projectId = "proj-cancel-quote", projectName = "Cancel Quote"),
                prims = listOf(
                    LocalScenePrim(
                        localId = 1L,
                        name = "MultiTexBox",
                        x = 0f,
                        y = 0f,
                        z = 0f,
                        sx = 1f,
                        sy = 1f,
                        sz = 1f,
                        textures = TextureEntry(
                            default = FaceAppearance(tex1, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            faces = mapOf(
                                1 to FaceAppearance(tex2, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                                2 to FaceAppearance(tex3, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            ),
                        ),
                    ),
                ),
                assets = mapOf(
                    tex1 to PfsBundledAsset(tex1, "png", validTestPng(21), PfsAssetKind.TEXTURE),
                    tex2 to PfsBundledAsset(tex2, "png", validTestPng(22), PfsAssetKind.TEXTURE),
                    tex3 to PfsBundledAsset(tex3, "png", validTestPng(23), PfsAssetKind.TEXTURE),
                ),
            )

            val job = launch {
                val _ = coordinator.quoteAssetUploads(project)
            }
            firstDecodeEntered.await()
            job.cancel()
            allowFirstDecodeFinish.countDown()
            job.join()

            assertTrue("Quote job should be cancelled", job.isCancelled)
            assertEquals("Remaining textures must not be transcoded after cancellation", 1, decodeCount.get())
            assertTrue("No quote RPC should have run after cancellation", session.callLog.isEmpty())
        } finally {
            allowFirstDecodeFinish.countDown()
            dispatcher.close()
        }
    }

    @Test
    fun cancelingRezStopsSubsequentTextureTranscodes() = runTest {
        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "studio-cancel-rez-worker").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val firstDecodeEntered = CompletableDeferred<Unit>()
        val allowFirstDecodeFinish = CountDownLatch(1)
        try {
            val session = FakeStudioPlanRezSession()
            val decodeCount = AtomicInteger(0)
            val blockingCodec = object : LocalTexturePngCodec {
                override fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray = MinimalRgbaPngCodec.encodePng(rgbaBottomUp, width, height)

                override fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba? {
                    if (decodeCount.incrementAndGet() == 1) {
                        val _ = firstDecodeEntered.complete(Unit)
                        val _ = allowFirstDecodeFinish.await(5L, TimeUnit.SECONDS)
                    }
                    return MinimalRgbaPngCodec.decodePng(pngBytes, maxDimension)
                }
            }
            val coordinator = StudioPlanRezCoordinator(
                session = session,
                pngCodec = blockingCodec,
                transcodeDispatcher = dispatcher,
            )
            val tex1 = UUID.fromString("eeeeeeee-0009-4000-8000-000000000001")
            val tex2 = UUID.fromString("eeeeeeee-0009-4000-8000-000000000002")
            val tex3 = UUID.fromString("eeeeeeee-0009-4000-8000-000000000003")
            val project = PrimforgeProject(
                manifest = PfsManifest(projectId = "proj-cancel-rez", projectName = "Cancel Rez"),
                prims = listOf(
                    LocalScenePrim(
                        localId = 1L,
                        name = "MultiTexRezBox",
                        x = 0f,
                        y = 0f,
                        z = 0f,
                        sx = 1f,
                        sy = 1f,
                        sz = 1f,
                        textures = TextureEntry(
                            default = FaceAppearance(tex1, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            faces = mapOf(
                                1 to FaceAppearance(tex2, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                                2 to FaceAppearance(tex3, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            ),
                        ),
                    ),
                ),
                assets = mapOf(
                    tex1 to PfsBundledAsset(tex1, "png", validTestPng(31), PfsAssetKind.TEXTURE),
                    tex2 to PfsBundledAsset(tex2, "png", validTestPng(32), PfsAssetKind.TEXTURE),
                    tex3 to PfsBundledAsset(tex3, "png", validTestPng(33), PfsAssetKind.TEXTURE),
                ),
            )

            val job = launch {
                val _ = coordinator.rezOrReconcileProject(
                    project = project,
                    uploadBundledAssets = true,
                )
            }
            firstDecodeEntered.await()
            job.cancel()
            allowFirstDecodeFinish.countDown()
            job.join()

            assertTrue("Rez job should be cancelled", job.isCancelled)
            assertEquals("Remaining textures must not be transcoded after cancellation", 1, decodeCount.get())
            assertTrue("No upload RPC should have run after cancellation", session.callLog.isEmpty())
        } finally {
            allowFirstDecodeFinish.countDown()
            dispatcher.close()
        }
    }

    @Test
    fun clearTranscodedCacheEvictsCachedTextureAndSubsequentRezRetranscodesCleanly() = runTest {
        val uploadedBytes = Collections.synchronizedList(ArrayList<ByteArray>())
        val session = FakeStudioPlanRezSession().apply {
            onUploadTexture = { _, bytes -> val _ = uploadedBytes.add(bytes) }
        }
        val decodeCount = AtomicInteger(0)
        val countingCodec = object : LocalTexturePngCodec {
            override fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray = MinimalRgbaPngCodec.encodePng(rgbaBottomUp, width, height)

            override fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba? {
                val _ = decodeCount.incrementAndGet()
                return MinimalRgbaPngCodec.decodePng(pngBytes, maxDimension)
            }
        }
        val coordinator = StudioPlanRezCoordinator(session = session, pngCodec = countingCodec)
        val texId = UUID.fromString("eeeeeeee-000a-4000-8000-00000000000a")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-clear-cache", projectName = "Clear Cache"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "EvictableBox",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                texId to PfsBundledAsset(texId, "png", validTestPng(41), PfsAssetKind.TEXTURE),
            ),
        )

        val quote = coordinator.quoteAssetUploads(project)
        assertEquals(1, decodeCount.get())

        coordinator.clearTranscodedCache()

        val outcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = quote.quotesByLocalId,
            approvedUploadFeeLinden = quote.totalUploadPrice,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        assertEquals("Expected re-transcoding after clearTranscodedCache()", 2, decodeCount.get())
        assertEquals(1, uploadedBytes.size)
        assertNotNull(J2kHeader.probe(uploadedBytes.single()))
    }

    @Test
    fun offlineRootMoveCompensatesUnchangedChildWithoutDelinkingAndRefreshesPhase5Hash() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_root_move_comp",
        )
        val rootInitial = LocalScenePrim(
            localId = 1L,
            name = "Root",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
        )
        val childInitial = LocalScenePrim(
            localId = 2L,
            name = "Child",
            x = 2f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 1L,
            linkOrder = 1,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-root-move", projectName = "RootMove"),
            prims = listOf(rootInitial, childInitial),
        )

        val initialOutcome = coordinator.rezOrReconcileTrustedProject(
            project = initialProject,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected initial Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val initialManifest = requireNotNull(coordinator.loadTrustedManifest(initialProject))
        val rootLiveId = requireNotNull(initialManifest.prims[1L]?.lastGridLocalId)
        val childLiveId = requireNotNull(initialManifest.prims[2L]?.lastGridLocalId)
        assertEquals(rootLiveId, session.scene.get(childLiveId)?.parentId)

        // Move only the root offline; child's local offset adjusts so its world pose stays (130, 128, 25).
        val movedProject = initialProject.copy(
            prims = listOf(
                rootInitial.copy(x = 135f, y = 130f, z = 26f),
                childInitial.copy(x = -5f, y = -2f, z = -1f),
            ),
        )
        val planBeforeSync = requireNotNull(
            coordinator.planTrustedReconciliation(
                project = movedProject,
                anchorOverride = Vec3.ZERO,
                relativeToRoot = false,
            ),
        )
        assertEquals(
            StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
            planBeforeSync.items.first { it.prim.localId == 1L }.kind,
        )
        assertEquals(
            StudioBuildReconcileActionKind.SKIP_UNCHANGED,
            planBeforeSync.items.first { it.prim.localId == 2L }.kind,
        )

        session.callLog.clear()
        session.sentTransformDetails.clear()
        session.sentRenames.clear()
        session.sentFlagCalls.clear()
        session.sentTextureEntries.clear()
        session.sentLinkCalls.clear()
        session.sentDelinkCalls.clear()

        val updateOutcome = coordinator.rezOrReconcileTrustedProject(
            project = movedProject,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected update Completed, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        val completed = updateOutcome as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.rezzedCount)
        assertEquals(1, completed.updatedCount)
        assertEquals(1, completed.skippedCount)
        assertTrue("Intact linkset must not delink on root move", session.sentDelinkCalls.isEmpty())
        assertTrue("Intact linkset must not relink on root move", session.sentLinkCalls.isEmpty())

        val childTransformCalls = session.sentTransformDetails.filter { it.localId == childLiveId }
        assertEquals("Expected one transform-only compensation call for child", 1, childTransformCalls.size)
        assertNull("Compensation must be transform-only without resending scale", childTransformCalls.single().scale)
        assertFalse("Must not resend shape for skipped child", session.callLog.contains("shape:$childLiveId"))
        assertTrue("Must not resend rename for skipped child", session.sentRenames.none { it.first == childLiveId })
        assertTrue("Must not resend flags for skipped child", session.sentFlagCalls.none { it.first == childLiveId })
        assertTrue("Must not resend textures for skipped child", session.sentTextureEntries.none { it.first == childLiveId })

        val liveChild = requireNotNull(session.scene.get(childLiveId))
        assertEquals("Child must remain linked to root", rootLiveId, liveChild.parentId)
        val (childWorldPos, _) = requireNotNull(session.scene.worldTransform(liveChild))
        assertEquals(130f, childWorldPos.x, 1e-3f)
        assertEquals(128f, childWorldPos.y, 1e-3f)
        assertEquals(25f, childWorldPos.z, 1e-3f)

        val secondPlan = requireNotNull(
            coordinator.planTrustedReconciliation(
                project = movedProject,
                anchorOverride = Vec3.ZERO,
                relativeToRoot = false,
            ),
        )
        assertFalse("Second sync must report zero remote drift conflicts", secondPlan.hasConflicts)
        assertEquals(2, secondPlan.unchangedCount)
        assertTrue(secondPlan.items.all { it.kind == StudioBuildReconcileActionKind.SKIP_UNCHANGED })
    }

    @Test
    fun offlineRootRotationCompensatesUnchangedChildAndAvoidsDriftOnNextSync() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_root_rot_comp",
        )
        val rootInitial = LocalScenePrim(
            localId = 1L,
            name = "Root",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
        )
        val childInitial = LocalScenePrim(
            localId = 2L,
            name = "Child",
            x = 2f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 1L,
            linkOrder = 1,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-root-rot", projectName = "RootRot"),
            prims = listOf(rootInitial, childInitial),
        )

        val initialOutcome = coordinator.rezOrReconcileTrustedProject(
            project = initialProject,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected initial Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val initialManifest = requireNotNull(coordinator.loadTrustedManifest(initialProject))
        val rootLiveId = requireNotNull(initialManifest.prims[1L]?.lastGridLocalId)
        val childLiveId = requireNotNull(initialManifest.prims[2L]?.lastGridLocalId)

        // Rotate only the root 90 degrees around Z; child's local offset/rotation adjust so its world pose stays (130, 128, 25), IDENTITY.
        val rootRot90 = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), (Math.PI / 2.0).toFloat())
        val rootRot90Inv = rootRot90.normalized().inverse()
        val childLocalOffsetAfterRot = rootRot90Inv.rotate(Vec3(2f, 0f, 0f))
        val rotatedProject = initialProject.copy(
            prims = listOf(
                rootInitial.copy(rotation = rootRot90),
                childInitial.copy(
                    x = childLocalOffsetAfterRot.x,
                    y = childLocalOffsetAfterRot.y,
                    z = childLocalOffsetAfterRot.z,
                    rotation = rootRot90Inv,
                ),
            ),
        )

        session.callLog.clear()
        session.sentTransformDetails.clear()
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()

        val updateOutcome = coordinator.rezOrReconcileTrustedProject(
            project = rotatedProject,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected update Completed, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        assertTrue("Intact linkset must not delink on root rotation", session.sentDelinkCalls.isEmpty())
        assertTrue("Intact linkset must not relink on root rotation", session.sentLinkCalls.isEmpty())

        val liveChild = requireNotNull(session.scene.get(childLiveId))
        assertEquals(rootLiveId, liveChild.parentId)
        val (childWorldPos, childWorldRot) = requireNotNull(session.scene.worldTransform(liveChild))
        assertEquals(130f, childWorldPos.x, 1e-3f)
        assertEquals(128f, childWorldPos.y, 1e-3f)
        assertEquals(25f, childWorldPos.z, 1e-3f)
        assertTrue(
            "Expected child world rotation to remain IDENTITY, got $childWorldRot",
            kotlin.math.abs(childWorldRot.w) > 0.999f,
        )

        val secondPlan = requireNotNull(
            coordinator.planTrustedReconciliation(
                project = rotatedProject,
                anchorOverride = Vec3.ZERO,
                relativeToRoot = false,
            ),
        )
        assertFalse("Second sync after root rotation must report zero drift", secondPlan.hasConflicts)
        assertTrue(secondPlan.items.all { it.kind == StudioBuildReconcileActionKind.SKIP_UNCHANGED })
    }

    @Test
    fun rootChildRoleSwapUpdatesLiveRootBeforeLiveChildAndPreservesTargetWorldPoses() = runTest {
        val session = FakeStudioPlanRezSession().apply {
            autoUpdateSceneOnDelink = false
            onDelink = { ids ->
                for (id in ids) {
                    val existing = scene.get(id) ?: continue
                    val (worldPos, worldRot) = scene.worldTransform(existing) ?: (existing.position to existing.rotation)
                    scene.updateObjectLocal(id) { obj ->
                        obj.copy(
                            parentId = 0L,
                            position = worldPos,
                            rotation = worldRot,
                        )
                    }
                }
            }
        }
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_root_child_swap",
        )
        val prim1 = LocalScenePrim(
            localId = 1L,
            name = "Prim1",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 0L,
        )
        val prim2 = LocalScenePrim(
            localId = 2L,
            name = "Prim2",
            x = 2f,
            y = 0f,
            z = 0f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            parentId = 1L,
            linkOrder = 1,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-swap", projectName = "Swap"),
            prims = listOf(prim1, prim2),
        )

        val initialOutcome = coordinator.rezOrReconcileTrustedProject(
            project = initialProject,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected initial Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val initialManifest = requireNotNull(coordinator.loadTrustedManifest(initialProject))
        val prim1LiveId = requireNotNull(initialManifest.prims[1L]?.lastGridLocalId)
        val prim2LiveId = requireNotNull(initialManifest.prims[2L]?.lastGridLocalId)

        // Swap roles in project.prims with promoted child (prim2) listed FIRST, and move both prims:
        // prim2 world = (132, 129, 25), prim1 local = (-3, -2, 0) -> world = (129, 127, 25).
        val swappedProject = initialProject.copy(
            prims = listOf(
                prim2.copy(parentId = 0L, linkOrder = 0, x = 132f, y = 129f, z = 25f),
                prim1.copy(parentId = 2L, linkOrder = 1, x = -3f, y = -2f, z = 0f),
            ),
        )

        session.sentTransformDetails.clear()
        val swapOutcome = coordinator.rezOrReconcileTrustedProject(
            project = swappedProject,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected swap Completed, got $swapOutcome", swapOutcome is StudioPlanRezOutcome.Completed)

        val prim1Idx = session.sentTransformDetails.indexOfFirst { it.localId == prim1LiveId }
        val prim2Idx = session.sentTransformDetails.indexOfFirst { it.localId == prim2LiveId }
        assertTrue("Live root must be transformed before live child on swap", prim1Idx in 0 until prim2Idx)

        val livePrim1 = requireNotNull(session.scene.get(prim1LiveId))
        val livePrim2 = requireNotNull(session.scene.get(prim2LiveId))
        assertEquals(0L, livePrim2.parentId)
        assertEquals(prim2LiveId, livePrim1.parentId)

        val (p1WorldPos, _) = requireNotNull(session.scene.worldTransform(livePrim1))
        val (p2WorldPos, _) = requireNotNull(session.scene.worldTransform(livePrim2))
        assertEquals(129f, p1WorldPos.x, 1e-3f)
        assertEquals(127f, p1WorldPos.y, 1e-3f)
        assertEquals(25f, p1WorldPos.z, 1e-3f)
        assertEquals(132f, p2WorldPos.x, 1e-3f)
        assertEquals(129f, p2WorldPos.y, 1e-3f)
        assertEquals(25f, p2WorldPos.z, 1e-3f)

        val secondPlan = requireNotNull(
            coordinator.planTrustedReconciliation(
                project = swappedProject,
                anchorOverride = Vec3.ZERO,
                relativeToRoot = false,
            ),
        )
        assertFalse("Second sync after swap must report zero drift", secondPlan.hasConflicts)
        assertTrue(secondPlan.items.all { it.kind == StudioBuildReconcileActionKind.SKIP_UNCHANGED })
    }

    @Test
    fun rootMoveUnderSkipConflictsCompensatesUnchangedChildWithoutOverwritingConflictedSibling() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_skip_conflicts_comp",
        )
        val rootPrim = LocalScenePrim(
            localId = 1L,
            name = "Root",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
        )
        val unchangedChild = LocalScenePrim(
            localId = 2L,
            name = "UnchangedChild",
            x = 2f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 1L,
            linkOrder = 1,
        )
        val conflictedChild = LocalScenePrim(
            localId = 3L,
            name = "ConflictedChild",
            x = 0f,
            y = 2f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 1L,
            linkOrder = 2,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-skip-conflicts", projectName = "SkipConflicts"),
            prims = listOf(rootPrim, unchangedChild, conflictedChild),
        )

        val initialOutcome = coordinator.rezOrReconcileTrustedProject(
            project = initialProject,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected initial Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val initialManifest = requireNotNull(coordinator.loadTrustedManifest(initialProject))
        val unchangedChildLiveId = requireNotNull(initialManifest.prims[2L]?.lastGridLocalId)
        val conflictedChildLiveId = requireNotNull(initialManifest.prims[3L]?.lastGridLocalId)
        val conflictedFullId = requireNotNull(session.scene.get(conflictedChildLiveId)?.fullId)

        // Simulate remote edit on conflictedChild (remote rename).
        session.objectProperties.value = session.objectProperties.value + (
            conflictedFullId to ObjectPropertiesInfo(
                objectId = conflictedFullId,
                name = "RemoteEditedChild",
                description = "edited in-world",
            )
            )

        // Move root offline (+6 in X) while keeping children at their original world poses.
        val movedProject = initialProject.copy(
            prims = listOf(
                rootPrim.copy(x = 134f, y = 128f, z = 25f),
                unchangedChild.copy(x = -4f, y = 0f, z = 0f),
                conflictedChild.copy(x = -6f, y = 2f, z = 0f),
            ),
        )

        session.callLog.clear()
        session.sentTransformDetails.clear()
        session.sentRenames.clear()

        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = movedProject,
            conflictResolution = StudioBuildConflictResolution.SKIP_CONFLICTS,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)

        // Unchanged child was compensated and stayed at its target world pose.
        val (unchangedWorldPos, _) = requireNotNull(
            session.scene.worldTransform(requireNotNull(session.scene.get(unchangedChildLiveId))),
        )
        assertEquals(130f, unchangedWorldPos.x, 1e-3f)
        assertEquals(128f, unchangedWorldPos.y, 1e-3f)
        assertEquals(25f, unchangedWorldPos.z, 1e-3f)

        // Conflicted child was NOT overwritten or transformed.
        assertTrue(
            "Conflicted child must not receive transform under SKIP_CONFLICTS",
            session.sentTransformDetails.none { it.localId == conflictedChildLiveId },
        )
        assertTrue(
            "Conflicted child must not be renamed under SKIP_CONFLICTS",
            session.sentRenames.none { it.first == conflictedChildLiveId },
        )
        assertEquals("RemoteEditedChild", session.objectProperties.value[conflictedFullId]?.name)
    }

    @Test
    fun conflictedRootOverwriteRemoteCompensatesUnchangedChild() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_overwrite_root_comp",
        )
        val rootPrim = LocalScenePrim(
            localId = 1L,
            name = "Root",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
        )
        val childPrim = LocalScenePrim(
            localId = 2L,
            name = "Child",
            x = 2f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 1L,
            linkOrder = 1,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-overwrite-root", projectName = "OverwriteRoot"),
            prims = listOf(rootPrim, childPrim),
        )

        val initialOutcome = coordinator.rezOrReconcileTrustedProject(
            project = initialProject,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected initial Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val initialManifest = requireNotNull(coordinator.loadTrustedManifest(initialProject))
        val rootLiveId = requireNotNull(initialManifest.prims[1L]?.lastGridLocalId)
        val childLiveId = requireNotNull(initialManifest.prims[2L]?.lastGridLocalId)
        val rootFullId = requireNotNull(session.scene.get(rootLiveId)?.fullId)

        // Simulate remote drift on root (remote rename) while also moving root offline (+5 X, +1 Y).
        session.objectProperties.value = session.objectProperties.value + (
            rootFullId to ObjectPropertiesInfo(
                objectId = rootFullId,
                name = "RemoteRenamedRoot",
            )
            )
        val movedProject = initialProject.copy(
            prims = listOf(
                rootPrim.copy(x = 133f, y = 129f, z = 25f),
                childPrim.copy(x = -3f, y = -1f, z = 0f),
            ),
        )
        val planBeforeSync = requireNotNull(
            coordinator.planTrustedReconciliation(
                project = movedProject,
                anchorOverride = Vec3.ZERO,
                relativeToRoot = false,
            ),
        )
        assertEquals(
            StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT,
            planBeforeSync.items.first { it.prim.localId == 1L }.kind,
        )
        assertEquals(
            StudioBuildReconcileActionKind.SKIP_UNCHANGED,
            planBeforeSync.items.first { it.prim.localId == 2L }.kind,
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(
            project = movedProject,
            conflictResolution = StudioBuildConflictResolution.OVERWRITE_REMOTE,
            anchorOverride = Vec3.ZERO,
            relativeToRoot = false,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)

        val (childWorldPos, _) = requireNotNull(
            session.scene.worldTransform(requireNotNull(session.scene.get(childLiveId))),
        )
        assertEquals(130f, childWorldPos.x, 1e-3f)
        assertEquals(128f, childWorldPos.y, 1e-3f)
        assertEquals(25f, childWorldPos.z, 1e-3f)

        val secondPlan = requireNotNull(
            coordinator.planTrustedReconciliation(
                project = movedProject,
                anchorOverride = Vec3.ZERO,
                relativeToRoot = false,
            ),
        )
        assertFalse("Second sync must report zero drift", secondPlan.hasConflicts)
        assertTrue(secondPlan.items.all { it.kind == StudioBuildReconcileActionKind.SKIP_UNCHANGED })
    }

    @Test
    fun failedBasePbrFetchReportsMaterialWarningCountAndClearsOnRetry() = runTest {
        val gridMatId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-111111111111")
        val session = FakeStudioPlanRezSession()
        session.gridPbrMaterials[gridMatId] = null
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_pbr_fetch_warning_count",
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-pbr-fetch-warning", projectName = "PBR Fetch Warning"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "PbrPanel",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(gridMatId),
                    faceMaterialOverrides = mapOf(
                        0 to MaterialOverride(roughnessFactor = 0.25f),
                    ),
                ),
            ),
        )

        val firstOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        val firstCompleted = firstOutcome as StudioPlanRezOutcome.Completed
        assertEquals(1, firstCompleted.failedMaterialPrimCount)
        assertEquals(0, firstCompleted.failedMediaPrimCount)
        assertTrue(firstCompleted.hasMaterialOrMediaWarnings)
        assertTrue(firstCompleted.hasWarnings)
        assertFalse(firstCompleted.hasLinksetWarnings)

        // Retry with base material available clears warnings.
        session.gridPbrMaterials[gridMatId] = GltfMaterial(metallicFactor = 0.7f, roughnessFactor = 0.5f)
        val secondOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $secondOutcome", secondOutcome is StudioPlanRezOutcome.Completed)
        val secondCompleted = secondOutcome as StudioPlanRezOutcome.Completed
        assertEquals(0, secondCompleted.failedMaterialPrimCount)
        assertEquals(0, secondCompleted.failedMediaPrimCount)
        assertFalse(secondCompleted.hasMaterialOrMediaWarnings)
        assertFalse(secondCompleted.hasWarnings)
    }

    @Test
    fun failedObjectMediaUpdateReportsMediaWarningCount() = runTest {
        val session = FakeStudioPlanRezSession()
        session.updateObjectMediaResult = false
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_media_warning_count",
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-media-warning", projectName = "Media Warning"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "MediaBoard",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 2f,
                    sy = 0.1f,
                    sz = 1f,
                    mediaEntries = listOf(
                        MediaEntry(
                            currentUrl = "https://example.invalid/board",
                            homeUrl = "https://example.invalid/board",
                        ),
                    ),
                ),
            ),
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.failedMaterialPrimCount)
        assertEquals(1, completed.failedMediaPrimCount)
        assertTrue(completed.hasMaterialOrMediaWarnings)
        assertTrue(completed.hasWarnings)
        assertFalse(completed.hasLinksetWarnings)
    }

    @Test
    fun failedFlushPendingMaterialsReportsDistinctFailedMaterialPrimCount() = runTest {
        val pbrSession = FakeStudioPlanRezSession()
        pbrSession.onFlushMaterialUpdates = { batchIndex, _, _ -> batchIndex != 1 }
        val pbrCoordinator = StudioPlanRezCoordinator(
            session = pbrSession,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_flush_pbr_warning_count",
        )
        val project = buildFiftyPrimMultiFaceProject(includeMedia = false)
        val pbrOutcome = pbrCoordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $pbrOutcome", pbrOutcome is StudioPlanRezOutcome.Completed)
        val pbrCompleted = pbrOutcome as StudioPlanRezOutcome.Completed
        // Batch 2 holds faces 3..5 of prim 43 plus prims 44..50 -> 8 distinct prims.
        assertEquals(8, pbrCompleted.failedMaterialPrimCount)
        assertEquals(0, pbrCompleted.failedMediaPrimCount)
        assertTrue(pbrCompleted.hasMaterialOrMediaWarnings)
        assertTrue(pbrCompleted.hasWarnings)
        assertFalse(pbrCompleted.hasLinksetWarnings)

        val legacySession = FakeStudioPlanRezSession()
        legacySession.onCommitLegacyBatch = { batchIndex, _ -> batchIndex != 1 }
        val legacyCoordinator = StudioPlanRezCoordinator(
            session = legacySession,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_flush_legacy_warning_count",
        )
        val legacyOutcome = legacyCoordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $legacyOutcome", legacyOutcome is StudioPlanRezOutcome.Completed)
        val legacyCompleted = legacyOutcome as StudioPlanRezOutcome.Completed
        assertEquals(8, legacyCompleted.failedMaterialPrimCount)
        assertEquals(0, legacyCompleted.failedMediaPrimCount)
        assertTrue(legacyCompleted.hasMaterialOrMediaWarnings)
        assertTrue(legacyCompleted.hasWarnings)
    }

    @Test
    fun multipleMaterialAndMediaFailuresOnSamePrimDeduplicatePerPrim() = runTest {
        val gridMatA = UUID.fromString("aaaaaaaa-1111-4ccc-8ddd-222222222222")
        val gridMatB = UUID.fromString("bbbbbbbb-2222-4ccc-8ddd-333333333333")
        val session = FakeStudioPlanRezSession()
        session.gridPbrMaterials[gridMatA] = null
        session.gridPbrMaterials[gridMatB] = null
        session.flushMaterialUpdatesResult = false
        session.commitLegacyMaterialResult = false
        session.updateObjectMediaResult = false

        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = InMemoryStudioBuildSyncManifestStore(),
            accountScope = "agni_dedup_failures",
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-dedup-failures", projectName = "Dedup Failures"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "MultiFailPrim",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(gridMatA, gridMatB),
                    faceMaterialOverrides = mapOf(
                        0 to MaterialOverride(roughnessFactor = 0.2f),
                        1 to MaterialOverride(roughnessFactor = 0.4f),
                    ),
                    faceLegacyMaterials = mapOf(
                        0 to LegacyMaterial(specExp = 64),
                        1 to LegacyMaterial(specExp = 128),
                    ),
                    mediaEntries = listOf(
                        MediaEntry(
                            currentUrl = "https://example.invalid/face0",
                            homeUrl = "https://example.invalid/face0",
                        ),
                        MediaEntry(
                            currentUrl = "https://example.invalid/face1",
                            homeUrl = "https://example.invalid/face1",
                        ),
                    ),
                ),
            ),
        )

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.failedMaterialPrimCount)
        assertEquals(1, completed.failedMediaPrimCount)
        assertTrue(completed.hasMaterialOrMediaWarnings)
        assertTrue(completed.hasWarnings)
        assertFalse(completed.hasLinksetWarnings)
    }

    @Test
    fun rezzingAndUpdatingGridSculptAppliesUpdatesClearsAndGuardsMeshAndUnresolvedAssets() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "agni_sculpt_sync")
        val anchor = Vec3(128f, 128f, 25f)

        val gridSculptA = UUID.fromString("11111111-2222-4333-8444-555555555551")
        val gridSculptB = UUID.fromString("11111111-2222-4333-8444-555555555552")
        val meshAssetId = UUID.fromString("11111111-2222-4333-8444-555555555553")
        val bundledSculptId = UUID.fromString("11111111-2222-4333-8444-555555555554")
        val (localSculptEntry, _) = session.localTextures.register(
            displayName = "LocalSculpt",
            width = 1,
            height = 1,
            rgbaBottomUp = byteArrayOf(1, 2, 3, 4),
            hasAlpha = false,
            pngBytes = byteArrayOf(1),
        )
        val localSculptId = localSculptEntry.id

        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-sculpt-sync", projectName = "Sculpt Sync Build"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "GridSculpt",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = gridSculptA, type = 1),
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "MeshPrim",
                    x = 130f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = meshAssetId, type = 5),
                ),
                LocalScenePrim(
                    localId = 3L,
                    name = "LocalSculptPrim",
                    x = 132f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = localSculptId, type = 1),
                ),
                LocalScenePrim(
                    localId = 4L,
                    name = "BundledSculptPrim",
                    x = 134f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = bundledSculptId, type = 1),
                ),
            ),
            assets = mapOf(
                bundledSculptId to PfsBundledAsset(
                    id = bundledSculptId,
                    extension = "sculpt",
                    bytes = byteArrayOf(9, 8, 7),
                    kind = PfsAssetKind.SCULPT,
                ),
            ),
        )

        val rezOutcome = coordinator.rezOrReconcileProject(initialProject, anchorOverride = anchor)
        assertTrue("Expected Completed, got $rezOutcome", rezOutcome is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(initialProject))
        val sculptLiveLocalId = requireNotNull(manifest.prims[1L]?.lastGridLocalId)
        val meshLiveLocalId = requireNotNull(manifest.prims[2L]?.lastGridLocalId)

        // Only the grid-hosted SculptKind.SCULPT prim should invoke updateObjectSculpt on initial rez.
        assertEquals(
            listOf(sculptLiveLocalId to SculptInfo(assetId = gridSculptA, type = 1)),
            session.sentSculpts,
        )

        // Changing sculpt asset ID / type offline triggers UPDATE_IN_PLACE and sends updated sculpt.
        val updatedSculptProject = initialProject.copy(
            prims = initialProject.prims.map { p ->
                if (p.localId == 1L) p.copy(sculpt = SculptInfo(assetId = gridSculptB, type = 2)) else p
            },
        )
        val updatePlan = requireNotNull(coordinator.planTrustedReconciliation(updatedSculptProject, anchorOverride = anchor))
        assertEquals(
            StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
            updatePlan.items.first { it.prim.localId == 1L }.kind,
        )
        session.sentSculpts.clear()
        val updateOutcome = coordinator.rezOrReconcileTrustedProject(
            updatedSculptProject,
            anchorOverride = anchor,
            approveInPlaceUpdates = true,
        )
        assertTrue("Expected Completed, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(
            listOf(sculptLiveLocalId to SculptInfo(assetId = gridSculptB, type = 2)),
            session.sentSculpts,
        )

        // Clearing sculpt offline calls updateObjectSculpt(localId, null), updates manifest hash,
        // and does NOT clear sculpt extra-params on a live SculptKind.MESH object.
        session.scene.updateObjectLocal(meshLiveLocalId) {
            it.copy(sculpt = SculptInfo(assetId = meshAssetId, type = 5))
        }
        val manifestBeforeClear = requireNotNull(coordinator.findMatchingManifest(updatedSculptProject))
        val meshRecordBeforeClear = requireNotNull(manifestBeforeClear.prims[2L])
        val meshLiveObj = requireNotNull(session.scene.get(meshLiveLocalId))
        val meshLiveProps = meshLiveObj.fullId?.let { session.objectProperties.value[it] }
        manifestStore.save(
            manifestBeforeClear.copy(
                prims = manifestBeforeClear.prims + (
                    2L to meshRecordBeforeClear.copy(
                        lastLivePropertyHash = computeLiveObjectHash(meshLiveObj, session.scene, meshLiveProps),
                    )
                    ),
            ),
        )
        val clearedProject = updatedSculptProject.copy(
            prims = updatedSculptProject.prims.map { p ->
                when (p.localId) {
                    1L, 2L -> p.copy(sculpt = null)
                    else -> p
                }
            },
        )
        session.sentSculpts.clear()
        val clearOutcome = coordinator.rezOrReconcileTrustedProject(
            clearedProject,
            anchorOverride = anchor,
            approveInPlaceUpdates = true,
        )
        assertTrue("Expected Completed, got $clearOutcome", clearOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(
            listOf(sculptLiveLocalId to null),
            session.sentSculpts,
        )
        assertNull(session.scene.get(sculptLiveLocalId)?.sculpt)
        assertEquals(SculptKind.MESH, session.scene.get(meshLiveLocalId)?.sculpt?.kind)
        val manifestAfterClear = requireNotNull(coordinator.findMatchingManifest(clearedProject))
        assertNotEquals(
            manifestBeforeClear.prims[1L]?.lastSyncedPropertyHash,
            manifestAfterClear.prims[1L]?.lastSyncedPropertyHash,
        )
    }

    @Test
    fun inPlaceUpdateWithNullTexturesSendsDefaultBlankTextureEntryBeforePersistingHash() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "agni_tex_clear")
        val anchor = Vec3(128f, 128f, 25f)
        val customTexId = UUID.fromString("77777777-1111-4111-8111-111111111111")

        val texturedProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-tex-clear", projectName = "Texture Clear Build"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "PaintedWall",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = customTexId,
                            color = floatArrayOf(0.8f, 0.2f, 0.2f, 1f),
                            repeatU = 2f,
                            repeatV = 3f,
                            glow = 0.25f,
                        ),
                        faces = mapOf(
                            0 to FaceAppearance(
                                textureId = customTexId,
                                color = floatArrayOf(0.1f, 0.9f, 0.1f, 1f),
                                repeatU = 4f,
                                repeatV = 4f,
                                glow = 0.5f,
                            ),
                        ),
                    ),
                ),
            ),
        )

        val rezOutcome = coordinator.rezOrReconcileProject(texturedProject, anchorOverride = anchor)
        assertTrue("Expected Completed, got $rezOutcome", rezOutcome is StudioPlanRezOutcome.Completed)
        val manifestBefore = requireNotNull(coordinator.findMatchingManifest(texturedProject))
        val liveLocalId = requireNotNull(manifestBefore.prims[1L]?.lastGridLocalId)

        val clearedProject = texturedProject.copy(
            prims = listOf(texturedProject.prims.single().copy(textures = null)),
        )
        session.sentTextureEntries.clear()
        val updateOutcome = coordinator.rezOrReconcileTrustedProject(
            clearedProject,
            anchorOverride = anchor,
            approveInPlaceUpdates = true,
        )
        assertTrue("Expected Completed, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, session.sentTextureEntries.size)
        val (sentLocalId, sentTe) = session.sentTextureEntries.single()
        assertEquals(liveLocalId, sentLocalId)
        assertEquals(FaceAppearance.BLANK_ID, sentTe.default.textureId)
        assertArrayEquals(floatArrayOf(1f, 1f, 1f, 1f), sentTe.default.color, 1e-6f)
        assertEquals(1f, sentTe.default.repeatU, 1e-6f)
        assertEquals(1f, sentTe.default.repeatV, 1e-6f)
        assertEquals(0f, sentTe.default.glow, 1e-6f)
        assertTrue(sentTe.explicitFaces.isEmpty())

        val manifestAfter = requireNotNull(coordinator.findMatchingManifest(clearedProject))
        assertNotEquals(
            manifestBefore.prims[1L]?.lastSyncedPropertyHash,
            manifestAfter.prims[1L]?.lastSyncedPropertyHash,
        )
        assertTrue(manifestAfter.prims[1L]?.lastSyncedPropertyHash.orEmpty().isNotEmpty())
    }

    @Test
    fun remoteLiveSculptDriftTriggersConflictAndLegacyV4HashStillSkipsUnchanged() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "agni_sculpt_drift")
        val anchor = Vec3(128f, 128f, 25f)
        val sculptUuidA = UUID.fromString("88888888-1111-4111-8111-111111111111")
        val sculptUuidB = UUID.fromString("88888888-2222-4222-8222-222222222222")

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-sculpt-drift", projectName = "Sculpt Drift Build"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "SculptedVase",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = sculptUuidA, type = 1),
                ),
            ),
        )

        val firstOutcome = coordinator.rezOrReconcileProject(project, anchorOverride = anchor)
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(project))
        val record = requireNotNull(manifest.prims[1L])
        val liveLocalId = requireNotNull(record.lastGridLocalId)

        // Remote sculpt change on grid must trigger CONFLICT_REMOTE_DRIFT.
        session.scene.updateObjectLocal(liveLocalId) {
            it.copy(sculpt = SculptInfo(assetId = sculptUuidB, type = 2))
        }
        val driftPlan = requireNotNull(coordinator.planTrustedReconciliation(project, anchorOverride = anchor))
        assertEquals(StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT, driftPlan.items.single().kind)

        // Restore live sculpt and persist legacy v4 live hash: unchanged prim classifies as SKIP_UNCHANGED.
        session.scene.updateObjectLocal(liveLocalId) {
            it.copy(sculpt = SculptInfo(assetId = sculptUuidA, type = 1))
        }
        val restoredObj = requireNotNull(session.scene.get(liveLocalId))
        val liveProps = restoredObj.fullId?.let { session.objectProperties.value[it] }
        val legacyV4Hash = computeLiveObjectHashV4(restoredObj, session.scene, liveProps)
        manifestStore.save(
            manifest.copy(
                prims = manifest.prims + (1L to record.copy(lastLivePropertyHash = legacyV4Hash)),
            ),
        )
        val v4Plan = requireNotNull(coordinator.planTrustedReconciliation(project, anchorOverride = anchor))
        assertEquals(StudioBuildReconcileActionKind.SKIP_UNCHANGED, v4Plan.items.single().kind)
    }

    @Test
    fun evaluateProjectCompatibilityAllowsGridSculptsAndWarnsOnlyOnNonWireSyncableSculpts() {
        val localTextures = LocalTextureRegistry()
        val gridSculptId = UUID.fromString("99999999-1111-4111-8111-111111111111")
        val meshId = UUID.fromString("99999999-2222-4222-8222-222222222222")
        val bundledSculptId = UUID.fromString("99999999-3333-4333-8333-333333333333")
        val (localSculptEntry, _) = localTextures.register(
            displayName = "LocalSculpt",
            width = 1,
            height = 1,
            rgbaBottomUp = byteArrayOf(1, 2, 3, 4),
            hasAlpha = false,
            pngBytes = byteArrayOf(1),
        )
        val localSculptId = localSculptEntry.id

        val gridOnlyProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "compat-grid-sculpt", projectName = "Grid Sculpt"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "GridSculpt",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = gridSculptId, type = 1),
                ),
            ),
        )
        val gridSummary = evaluateProjectCompatibility(gridOnlyProject)
        assertFalse(gridSummary.hasWarnings)

        val mixedProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "compat-mixed-sculpt", projectName = "Mixed Sculpt"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "GridSculpt",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = gridSculptId, type = 1),
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "MeshAsset",
                    x = 1f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = meshId, type = 5),
                ),
                LocalScenePrim(
                    localId = 3L,
                    name = "NilSculpt",
                    x = 2f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = Llsd.NIL_UUID, type = 1),
                ),
                LocalScenePrim(
                    localId = 4L,
                    name = "LocalSculpt",
                    x = 3f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = localSculptId, type = 1),
                ),
                LocalScenePrim(
                    localId = 5L,
                    name = "BundledSculpt",
                    x = 4f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    sculpt = SculptInfo(assetId = bundledSculptId, type = 1),
                ),
            ),
            assets = mapOf(
                bundledSculptId to PfsBundledAsset(
                    id = bundledSculptId,
                    extension = "sculpt",
                    bytes = byteArrayOf(1, 2, 3),
                    kind = PfsAssetKind.SCULPT,
                ),
            ),
        )
        val mixedSummary = evaluateProjectCompatibility(mixedProject)
        assertEquals(
            listOf(StudioPlanCompatibilityWarningKind.SCULPT_ASSET),
            mixedSummary.warnings.map { it.kind },
        )
        assertEquals(
            listOf("MeshAsset", "NilSculpt", "LocalSculpt", "BundledSculpt"),
            mixedSummary.warnings.single().affectedPrimNames,
        )
    }

    @Test
    fun externalRezInterruptedAfterTexturesAndPrimsReturnsVerifiedTokenAndResumesWithoutDuplicates() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_external_resume"
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = accountScope,
        )

        val tex1 = UUID.fromString("4c504c54-4c54-4000-8000-000000000101")
        val tex2 = UUID.fromString("4c504c54-4c54-4000-8000-000000000102")
        val pngBytes = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0x42.toByte() }, width = 4, height = 4)
        val isolatedId = "isolated-ext-${UUID.randomUUID()}"
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = isolatedId, projectName = "External Pavilion"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "RootFloor",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 2f,
                    sy = 2f,
                    sz = 0.5f,
                    textures = TextureEntry(
                        default = FaceAppearance(tex1, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
                LocalScenePrim(
                    localId = 2L,
                    parentId = 1L,
                    name = "PillarA",
                    x = 1f,
                    y = 0f,
                    z = 1f,
                    sx = 0.5f,
                    sy = 0.5f,
                    sz = 2f,
                    textures = TextureEntry(
                        default = FaceAppearance(tex2, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
                LocalScenePrim(localId = 3L, parentId = 1L, name = "PillarB", x = -1f, y = 0f, z = 1f, sx = 0.5f, sy = 0.5f, sz = 2f),
                LocalScenePrim(localId = 4L, parentId = 1L, name = "RoofA", x = 0f, y = 1f, z = 2f, sx = 2f, sy = 2f, sz = 0.5f),
                LocalScenePrim(localId = 5L, parentId = 1L, name = "RoofB", x = 0f, y = -1f, z = 2f, sx = 2f, sy = 2f, sz = 0.5f),
            ),
            assets = mapOf(
                tex1 to PfsBundledAsset(tex1, "png", pngBytes, PfsAssetKind.TEXTURE),
                tex2 to PfsBundledAsset(tex2, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )

        val initialQuote = coordinator.quoteAssetUploads(project, provenance = StudioBuildManifestProvenance.UntrustedExternal)
        assertEquals(20, initialQuote.totalUploadPrice)
        assertEquals(2, initialQuote.quotesByLocalId.size)

        // Disconnect after 3 prims have been rezzed and persisted.
        var rezInvocation = 0
        session.onRezPrim = { _, _ ->
            rezInvocation += 1
            if (rezInvocation == 3) {
                session.state.value = ConnectionState.DISCONNECTED
            }
        }

        val interruptedOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            prequotedTextureUploads = initialQuote.quotesByLocalId,
            approvedUploadFeeLinden = initialQuote.totalUploadPrice,
            manifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        )
        assertTrue("Expected Interrupted outcome, got $interruptedOutcome", interruptedOutcome is StudioPlanRezOutcome.Interrupted)
        val interrupted = interruptedOutcome as StudioPlanRezOutcome.Interrupted
        assertEquals(3, interrupted.rezzedCount)
        val persistedRef = interrupted.persistedManifest
        assertNotNull("Interrupted outcome must return persistedManifest ref", persistedRef)
        assertEquals(isolatedId, persistedRef!!.projectId)
        assertTrue("provenanceToken must be non-blank", persistedRef.provenanceToken.isNotBlank())
        assertFalse(
            "toString() must redact raw provenanceToken",
            persistedRef.toString().contains(persistedRef.provenanceToken),
        )
        assertFalse(
            "Outcome toString() must redact raw provenanceToken",
            interrupted.toString().contains(persistedRef.provenanceToken),
        )

        val uploadsBeforeResume = session.callLog.count { it.startsWith("upload:") }
        assertEquals(2, uploadsBeforeResume)

        // Reconnect and quote/resume with VerifiedToken.
        session.state.value = ConnectionState.CONNECTED
        session.onRezPrim = null
        val verifiedProvenance = StudioBuildManifestProvenance.VerifiedToken(persistedRef.provenanceToken)
        val resumeQuote = coordinator.quoteAssetUploads(project, provenance = verifiedProvenance)
        assertEquals(0, resumeQuote.totalUploadPrice)
        assertTrue(resumeQuote.quotesByLocalId.isEmpty())

        val resumeOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = true,
            approveInPlaceUpdates = true,
            prequotedTextureUploads = resumeQuote.quotesByLocalId,
            approvedUploadFeeLinden = null,
            manifestProvenance = verifiedProvenance,
        )
        assertTrue("Expected Completed outcome on resume, got $resumeOutcome", resumeOutcome is StudioPlanRezOutcome.Completed)
        val completed = resumeOutcome as StudioPlanRezOutcome.Completed
        assertEquals(0, completed.uploadedTexturesCount)
        assertEquals(2, completed.rezzedCount)
        assertEquals(3, completed.skippedCount + completed.updatedCount)
        assertTrue(completed.linked)
        assertEquals(isolatedId, completed.persistedManifest?.projectId)
        assertEquals(persistedRef.provenanceToken, completed.persistedManifest?.provenanceToken)
        assertEquals(
            "Must not re-upload already promoted textures",
            2,
            session.callLog.count { it.startsWith("upload:") },
        )
        assertEquals(
            "Must not mint a new random persistProjectId on verified resume",
            1,
            manifestStore.listForAccount(accountScope).size,
        )
    }

    @Test
    fun cancelledAndFailedOutcomesReturnPersistedManifestAndUntrustedForgedIdRemainsIsolated() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_forged_and_outcomes"
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = accountScope,
            rezObjectTimeoutMs = 50L,
        )

        // 1) Missing bundled asset fails closed before writing any manifest snapshot -> persistedManifest is null.
        val missingTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000199")
        val missingAssetProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-missing-payload", projectName = "Missing Payload"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "MissingTexPrim",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(missingTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
        )
        val missingOutcome = coordinator.rezOrReconcileProject(
            project = missingAssetProject,
            uploadBundledAssets = true,
            manifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        )
        assertTrue("Expected Failed outcome, got $missingOutcome", missingOutcome is StudioPlanRezOutcome.Failed)
        assertNull((missingOutcome as StudioPlanRezOutcome.Failed).persistedManifest)

        // 2) Failed outcome after rezzing prim 1 (prim 2 times out) returns persistedManifest.
        val failProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-fail-partial", projectName = "Partial Fail"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "FirstPrim", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
                LocalScenePrim(localId = 2L, parentId = 1L, name = "TimeoutPrim", x = 1f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        session.autoEmitObjectUpdate = false
        session.onRezPrim = { count, assigned ->
            if (count == 1) {
                session.emitSimObject(localId = assigned)
            }
        }
        val failedOutcome = coordinator.rezOrReconcileProject(
            project = failProject,
            uploadBundledAssets = false,
            manifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        )
        assertTrue("Expected Failed outcome, got $failedOutcome", failedOutcome is StudioPlanRezOutcome.Failed)
        val failed = failedOutcome as StudioPlanRezOutcome.Failed
        assertEquals(1, failed.rezzedCount)
        assertEquals("proj-fail-partial", failed.persistedManifest?.projectId)
        assertTrue(failed.persistedManifest?.provenanceToken?.isNotBlank() == true)

        // 3) Cancelled outcome after rezzing prim 1 returns persistedManifest.
        val cancelSession = FakeStudioPlanRezSession().apply {
            autoEmitObjectUpdate = false
        }
        val prim1Rezzed = CompletableDeferred<Unit>()
        cancelSession.onRezPrim = { count, assigned ->
            if (count == 1) {
                cancelSession.emitSimObject(localId = assigned)
                val _ = prim1Rezzed.complete(Unit)
            }
        }
        val cancelProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-cancel-partial", projectName = "Partial Cancel"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "SavedPrim", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
                LocalScenePrim(localId = 2L, parentId = 1L, name = "PendingPrim", x = 1f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        val cancelCoordinator = StudioPlanRezCoordinator(
            session = cancelSession,
            manifestStore = manifestStore,
            accountScope = accountScope,
            rezObjectTimeoutMs = 30_000L,
        )
        var cancelledOutcome: StudioPlanRezOutcome? = null
        val job = launch {
            cancelledOutcome = cancelCoordinator.rezOrReconcileProject(
                project = cancelProject,
                uploadBundledAssets = false,
                manifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
            )
        }
        prim1Rezzed.await()
        delay(20L)
        job.cancel()
        job.join()
        assertTrue("Expected Cancelled outcome, got $cancelledOutcome", cancelledOutcome is StudioPlanRezOutcome.Cancelled)
        val cancelled = cancelledOutcome as StudioPlanRezOutcome.Cancelled
        assertEquals(1, cancelled.rezzedCount)
        assertEquals("proj-cancel-partial", cancelled.persistedManifest?.projectId)
        assertTrue(cancelled.persistedManifest?.provenanceToken?.isNotBlank() == true)

        // 4) Untrusted external .pfs with a forged projectId matching an existing manifest still isolates.
        session.autoEmitObjectUpdate = true
        session.onRezPrim = null
        val victimManifestBefore = requireNotNull(
            manifestStore.load(accountScope, "proj-fail-partial", canonicalRegionIdentity(session.region.value)),
        )
        val forgedProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-fail-partial", projectName = "Forged External"),
            regionName = "Sandbox Region",
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "ForgedPrim", x = 5f, y = 5f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        val forgedOutcome = coordinator.rezOrReconcileProject(
            project = forgedProject,
            uploadBundledAssets = false,
            manifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        )
        assertTrue("Expected Completed outcome for isolated forged copy, got $forgedOutcome", forgedOutcome is StudioPlanRezOutcome.Completed)
        val forgedCompleted = forgedOutcome as StudioPlanRezOutcome.Completed
        assertNotEquals("proj-fail-partial", forgedCompleted.persistedManifest?.projectId)
        val victimManifestAfter = requireNotNull(
            manifestStore.load(accountScope, "proj-fail-partial", canonicalRegionIdentity(session.region.value)),
        )
        assertEquals(victimManifestBefore.provenanceToken, victimManifestAfter.provenanceToken)
        assertEquals(victimManifestBefore.prims, victimManifestAfter.prims)
    }

    @Test
    fun preflightAllowsRezWithinSimWidePoolOrBonusCapacity() {
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "PoolTest"),
            prims = List(10) { idx ->
                LocalScenePrim(
                    localId = idx.toLong() + 1L,
                    name = "Block $idx",
                    x = idx.toFloat(),
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                )
            },
        )
        // Base parcel is over its own maxPrims (120 > 100), but sim-wide pool has 50 remaining.
        val simWideParcel = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 120,
        ).copy(
            simWideMaxPrims = 500,
            simWideTotalPrims = 450,
        )
        val pooledResult = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = simWideParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = project,
        )
        assertTrue(pooledResult.canRez)
        assertEquals(50, pooledResult.remainingPrims)
        assertFalse(pooledResult.exceedsConnectedRemainingCapacity)

        // Bonus-prim region (2.0x) without sim-wide fields yields 100 * 2.0 - 120 = 80 remaining.
        val bonusParcel = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 120,
        ).copy(parcelPrimBonus = 2.0f)
        val bonusResult = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = bonusParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = project,
        )
        assertTrue(bonusResult.canRez)
        assertEquals(80, bonusResult.remainingPrims)
        assertFalse(bonusResult.exceedsConnectedRemainingCapacity)
    }

    @Test
    fun preflightReconciliationUsesDeltaLandImpactForInPlaceUpdates() {
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "ExistingBuild"),
            prims = List(10) { idx ->
                LocalScenePrim(
                    localId = idx.toLong() + 1L,
                    name = "Wall $idx",
                    x = idx.toFloat(),
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                )
            },
        )
        val nearlyFullParcel = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 99, // Only 1 remaining prim
        )
        // Reconciling with 0 new prims must not trigger exceedsConnectedRemainingCapacity from already-live prims.
        val zeroNewPrimsResult = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = nearlyFullParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = project,
            requiredNewPrims = 0,
        )
        assertTrue(zeroNewPrimsResult.canRez)
        assertEquals(10, zeroNewPrimsResult.advisoryLandImpact.landImpact)
        assertEquals(0, zeroNewPrimsResult.deltaAdvisoryLandImpact)
        assertFalse(zeroNewPrimsResult.exceedsConnectedRemainingCapacity)

        // When an in-place edit increases project LI above existing live LI by more than remaining capacity, warn.
        val increasedLiResult = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = nearlyFullParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            rlvaAllowsEdit = true,
            anchorAvailable = true,
            project = project,
            requiredNewPrims = 0,
            existingLiveLandImpact = 6,
        )
        assertTrue(increasedLiResult.canRez)
        assertEquals(4, increasedLiResult.deltaAdvisoryLandImpact)
        assertTrue(increasedLiResult.exceedsConnectedRemainingCapacity)
    }

    @Test
    fun coordinatorPreflightComputesDeltaLandImpactAgainstLiveReconciledScene() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "tester@grid",
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "LiveBuild"),
            prims = List(4) { idx ->
                LocalScenePrim(
                    localId = idx.toLong() + 1L,
                    name = "Post $idx",
                    x = idx.toFloat(),
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                )
            },
        )
        val rezOutcome = coordinator.rezOrReconcileTrustedProject(project = project)
        assertTrue(rezOutcome is StudioPlanRezOutcome.Completed)

        // Tighten parcel so only 1 prim remains (less than full 4-prim build LI, but >= 0 net delta).
        session.parcel.value = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 99,
        )
        val manifest = coordinator.findMatchingManifest(project)!!
        val provenance = StudioBuildManifestProvenance.VerifiedToken(manifest.provenanceToken)
        val preflight = coordinator.evaluatePreflight(project = project, manifest = manifest, provenance = provenance)
        assertTrue(preflight.canRez)
        assertEquals(0, preflight.requiredPrims)
        assertEquals(4, preflight.advisoryLandImpact.landImpact)
        assertEquals(0, preflight.deltaAdvisoryLandImpact)
        assertFalse(preflight.exceedsConnectedRemainingCapacity)
    }

    @Test
    fun phase5SkipsDeferredFlagsWhenLocalIdIsRecycledToDifferentUuid() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase5_recycled_uuid",
        )
        val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
            .copy(updateFlags = StudioPlanFlags.FLAG_USE_PHYSICS)
        val childA = testLocalPrim(localId = 2L, name = "Child A", parentId = 1L)
        val rootB = testLocalPrim(localId = 3L, name = "Root B", parentId = 0L)
        val childB = testLocalPrim(localId = 4L, name = "Child B", parentId = 3L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase5-recycled-uuid", projectName = "Recycled UUID"),
            prims = listOf(rootA, childA, rootB, childB),
        )

        val recycledFullId = UUID.fromString("99999999-9999-4999-8999-999999999999")
        session.autoApplyLinkToScene = false
        session.onLink = { ids ->
            val rootLiveId = ids.first()
            for (childId in ids.drop(1)) {
                session.scene.updateObjectLocal(childId) { obj -> obj.copy(parentId = rootLiveId) }
            }
            if (rootLiveId == 1003L) {
                // Recycle localId 1001L to an unrelated object UUID before Phase 5 executes.
                session.scene.updateObjectLocal(1001L) { obj -> obj.copy(fullId = recycledFullId) }
            }
        }

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertTrue("Both linksets confirmed in Phase 4", completed.linked)
        assertFalse("No linkset warnings expected", completed.hasLinksetWarnings)
        assertEquals(1, completed.skippedFlagFinalizationCount)
        assertTrue("Expected hasFlagFinalizationWarnings=true", completed.hasFlagFinalizationWarnings)
        assertTrue("Expected hasWarnings=true", completed.hasWarnings)
        assertTrue(
            "Must not call updateObjectFlags with usePhysics=true on recycled localId 1001L",
            session.sentFlagCalls.none { (id, flags) -> id == 1001L && flags.usePhysics },
        )
        val manifest = coordinator.loadTrustedManifest(project)!!
        assertEquals(
            "Expected lastSyncedPropertyHash cleared for skipped prim so reconcile retries deferred flags",
            "",
            manifest.prims[1L]!!.lastSyncedPropertyHash,
        )
    }

    @Test
    fun phase5FailsClosedAndSkipsDeferredFlagsWhenLiveFullIdIsZero() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase5_zero_uuid",
        )
        val prim = testLocalPrim(localId = 1L, name = "ZeroUuidPhys", parentId = 0L)
            .copy(updateFlags = StudioPlanFlags.FLAG_USE_PHYSICS or StudioPlanFlags.FLAG_TEMPORARY)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase5-zero-uuid", projectName = "Zero UUID"),
            prims = listOf(prim),
        )

        session.onRezPrim = { _, localId ->
            session.scene.updateObjectLocal(localId) { obj -> obj.copy(fullId = UUID(0L, 0L)) }
        }

        val outcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.skippedFlagFinalizationCount)
        assertTrue(completed.hasFlagFinalizationWarnings)
        assertTrue(completed.hasWarnings)
        assertTrue(
            "Must not enable physics or temporary flags when fullId is zero",
            session.sentFlagCalls.none { (_, flags) -> flags.usePhysics || flags.isTemporary },
        )
        val manifest = coordinator.loadTrustedManifest(project)!!
        assertEquals("", manifest.prims[1L]!!.lastSyncedPropertyHash)
    }

    @Test
    fun phase5SkipsDeferredFlagsOnUnconfirmedLinksetTimeoutAndRetriesOnReconcile() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoApplyLinkToScene = false
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase5_unconfirmed_linkset",
        )
        val root = testLocalPrim(localId = 1L, name = "PhysRoot", parentId = 0L)
            .copy(updateFlags = StudioPlanFlags.FLAG_USE_PHYSICS)
        val child = testLocalPrim(localId = 2L, name = "TempChild", parentId = 1L)
            .copy(updateFlags = StudioPlanFlags.FLAG_TEMPORARY)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase5-unconfirmed-link", projectName = "Unconfirmed Phys Link"),
            prims = listOf(root, child),
        )

        val firstOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $firstOutcome", firstOutcome is StudioPlanRezOutcome.Completed)
        val firstCompleted = firstOutcome as StudioPlanRezOutcome.Completed
        assertFalse(firstCompleted.linked)
        assertEquals(1, firstCompleted.unconfirmedLinksetCount)
        assertEquals(2, firstCompleted.skippedFlagFinalizationCount)
        assertTrue(firstCompleted.hasLinksetWarnings)
        assertTrue(firstCompleted.hasFlagFinalizationWarnings)
        assertTrue(firstCompleted.hasWarnings)
        assertTrue(
            "Must not apply physics or temporary flags on unconfirmed linkset members",
            session.sentFlagCalls.none { (_, flags) -> flags.usePhysics || flags.isTemporary },
        )

        val manifestAfterFirst = coordinator.loadTrustedManifest(project)!!
        assertEquals("", manifestAfterFirst.prims[1L]!!.lastSyncedPropertyHash)
        assertEquals("", manifestAfterFirst.prims[2L]!!.lastSyncedPropertyHash)

        // Follow-up reconcile after simulator linking recovers should retry and apply deferred flags.
        session.autoApplyLinkToScene = true
        session.sentFlagCalls.clear()
        val secondOutcome = coordinator.rezOrReconcileTrustedProject(project)
        assertTrue("Expected Completed, got $secondOutcome", secondOutcome is StudioPlanRezOutcome.Completed)
        val secondCompleted = secondOutcome as StudioPlanRezOutcome.Completed
        assertTrue(secondCompleted.linked)
        assertEquals(0, secondCompleted.skippedFlagFinalizationCount)
        assertFalse(secondCompleted.hasFlagFinalizationWarnings)
        assertFalse(secondCompleted.hasWarnings)
        assertTrue(
            "Expected root physics flag finalized on follow-up reconcile",
            session.sentFlagCalls.any { (id, flags) -> id == 1001L && flags.usePhysics },
        )
        assertTrue(
            "Expected child temporary flag finalized on follow-up reconcile",
            session.sentFlagCalls.any { (id, flags) -> id == 1002L && flags.isTemporary },
        )
    }

    @Test
    fun phase5SkipsDeferredFlagsOnUnconfirmedDelinkTimeout() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase5_unconfirmed_delink",
        )
        val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
        val lamp = testLocalPrim(localId = 2L, name = "Lamp", parentId = 1L)
        val rootB = testLocalPrim(localId = 3L, name = "Root B", parentId = 0L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase5-unconfirmed-delink", projectName = "Unconfirmed Delink"),
            prims = listOf(rootA, lamp, rootB),
        )
        val firstOutcome = coordinator.rezOrReconcileTrustedProject(initialProject)
        assertTrue(firstOutcome is StudioPlanRezOutcome.Completed)
        assertTrue((firstOutcome as StudioPlanRezOutcome.Completed).linked)

        session.autoUpdateSceneOnDelink = false
        session.autoApplyLinkToScene = false
        session.sentFlagCalls.clear()

        // Detach lamp from rootA (and re-parent to rootB) while also enabling physics.
        val updatedProject = initialProject.copy(
            prims = listOf(
                rootA,
                lamp.copy(parentId = 3L, updateFlags = StudioPlanFlags.FLAG_USE_PHYSICS),
                rootB,
            ),
        )
        val outcome = coordinator.rezOrReconcileTrustedProject(updatedProject)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.unconfirmedDelinkCount)
        assertEquals(1, completed.skippedFlagFinalizationCount)
        assertTrue(completed.hasLinksetWarnings)
        assertTrue(completed.hasFlagFinalizationWarnings)
        assertTrue(completed.hasWarnings)
        assertTrue(
            "Must not enable physics on prim with unconfirmed delink",
            session.sentFlagCalls.none { (id, flags) -> id == 1002L && flags.usePhysics },
        )
        val manifest = coordinator.loadTrustedManifest(updatedProject)!!
        assertEquals("", manifest.prims[2L]!!.lastSyncedPropertyHash)
    }

    @Test
    fun phase5AppliesDeferredFlagsForValidSinglePrimAndConfirmedLinkset() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase5_valid_flags",
        )

        // Single-prim build with both physics and temporary flags.
        val singlePrim = testLocalPrim(localId = 1L, name = "SinglePhysTemp", parentId = 0L)
            .copy(updateFlags = StudioPlanFlags.FLAG_USE_PHYSICS or StudioPlanFlags.FLAG_TEMPORARY)
        val singleProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase5-single-valid", projectName = "Single Valid"),
            prims = listOf(singlePrim),
        )
        val singleOutcome = coordinator.rezOrReconcileTrustedProject(singleProject)
        assertTrue(singleOutcome is StudioPlanRezOutcome.Completed)
        val singleCompleted = singleOutcome as StudioPlanRezOutcome.Completed
        assertEquals(0, singleCompleted.skippedFlagFinalizationCount)
        assertFalse(singleCompleted.hasFlagFinalizationWarnings)
        assertFalse(singleCompleted.hasWarnings)
        assertTrue(
            "Expected updateObjectFlags with physics & temporary for single prim",
            session.sentFlagCalls.any { (id, flags) -> id == 1001L && flags.usePhysics && flags.isTemporary },
        )

        // Confirmed 2-prim linkset with deferred flags.
        session.sentFlagCalls.clear()
        val root = testLocalPrim(localId = 10L, name = "Root", parentId = 0L)
            .copy(updateFlags = StudioPlanFlags.FLAG_USE_PHYSICS)
        val child = testLocalPrim(localId = 11L, name = "Child", parentId = 10L)
            .copy(updateFlags = StudioPlanFlags.FLAG_TEMPORARY)
        val linksetProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-phase5-linkset-valid", projectName = "Linkset Valid"),
            prims = listOf(root, child),
        )
        val linksetOutcome = coordinator.rezOrReconcileTrustedProject(linksetProject)
        assertTrue(linksetOutcome is StudioPlanRezOutcome.Completed)
        val linksetCompleted = linksetOutcome as StudioPlanRezOutcome.Completed
        assertTrue(linksetCompleted.linked)
        assertEquals(0, linksetCompleted.skippedFlagFinalizationCount)
        assertFalse(linksetCompleted.hasFlagFinalizationWarnings)
        assertFalse(linksetCompleted.hasWarnings)
        assertTrue(
            "Expected root physics flag finalized for confirmed linkset",
            session.sentFlagCalls.any { (id, flags) -> id == 1002L && flags.usePhysics },
        )
        assertTrue(
            "Expected child temporary flag finalized for confirmed linkset",
            session.sentFlagCalls.any { (id, flags) -> id == 1003L && flags.isTemporary },
        )
    }

    @Test
    fun preflightOmitsRlvaRezRestrictedForUpdateOnlyAndDeleteOnlyWhileBlockingNewRezzes() = runTest {
        val primA = testLocalPrim(localId = 1L, name = "Wall A", parentId = 0L)
        val primB = testLocalPrim(localId = 2L, name = "Wall B", parentId = 0L)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-rlva-update", projectName = "RLVa Update"),
            prims = listOf(primA, primB),
        )
        val parcel = defaultParcel(ownerId = SELF_ID, parcelFlags = ParcelFlags.CREATE_OBJECTS, maxPrims = 100, totalPrims = 10)

        val updateOnlyPreflight = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = parcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = false,
            rlvaAllowsEdit = true,
            project = project,
            requiredNewPrims = 0,
            anchorAvailable = true,
        )
        assertTrue("Update-only preflight must allow reconciliation under @rez=n when @edit=y", updateOnlyPreflight.canRez)
        assertFalse(StudioPlanPreflightBlocker.RlvaRezRestricted in updateOnlyPreflight.blockers)

        val newRezPreflight = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = parcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = false,
            rlvaAllowsEdit = true,
            project = project,
            requiredNewPrims = 1,
            anchorAvailable = true,
        )
        assertFalse("Fresh or mixed rez must still block under @rez=n", newRezPreflight.canRez)
        assertTrue(StudioPlanPreflightBlocker.RlvaRezRestricted in newRezPreflight.blockers)

        val editRestrictedPreflight = evaluateStudioProjectPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = parcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = false,
            rlvaAllowsEdit = false,
            project = project,
            requiredNewPrims = 0,
            anchorAvailable = true,
        )
        assertFalse(editRestrictedPreflight.canRez)
        assertTrue(StudioPlanPreflightBlocker.RlvaEditRestricted in editRestrictedPreflight.blockers)
        assertFalse(StudioPlanPreflightBlocker.RlvaRezRestricted in editRestrictedPreflight.blockers)

        // End-to-end: rez initially under @rez=y, then run update-only and delete-only under @rez=n.
        val session = FakeStudioPlanRezSession(rlvaAllowsRez = true, rlvaAllowsEdit = true)
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "agni_rlva_update_only",
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(project) is StudioPlanRezOutcome.Completed)

        session.rlvaAllowsRez = false
        val updatedProject = project.copy(prims = listOf(primA.copy(name = "Wall A Edited"), primB))
        val updateOutcome = coordinator.rezOrReconcileTrustedProject(updatedProject, approveInPlaceUpdates = true)
        assertTrue("Expected Completed for update-only under @rez=n, got $updateOutcome", updateOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, (updateOutcome as StudioPlanRezOutcome.Completed).updatedCount)

        val deleteOnlyProject = updatedProject.copy(prims = listOf(primA.copy(name = "Wall A Edited")))
        val deleteOutcome = coordinator.rezOrReconcileTrustedProject(
            deleteOnlyProject,
            deletionPolicy = StudioBuildDeletionPolicy.DELETE_REMOTE,
            approveInPlaceUpdates = true,
        )
        assertTrue("Expected Completed for delete-only under @rez=n, got $deleteOutcome", deleteOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(1, (deleteOutcome as StudioPlanRezOutcome.Completed).deletedCount)
    }

    @Test
    fun evaluatePreflightAndRezOrReconcilePassLocalMeshRegistryForAccurateEstimates() = runTest {
        val session = FakeStudioPlanRezSession()
        val decoded = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false))
        val entry = session.localMeshes.register(
            displayName = "DetailedColumn",
            sourceFileName = "column.dae",
            sourceBytes = ByteArray(128),
            decodedLods = decoded,
            lodTriangleCounts = mapOf(
                MeshLodTier.HIGH to 12_000,
                MeshLodTier.MEDIUM to 6_000,
                MeshLodTier.LOW to 2_000,
                MeshLodTier.LOWEST to 500,
            ),
        ).first

        val meshPrim = testLocalPrim(localId = 1L, name = "Column", parentId = 0L).copy(
            sx = 4f,
            sy = 4f,
            sz = 4f,
            sculpt = SculptInfo(assetId = entry.id, type = LocalMeshRegistry.SCULPT_TYPE_MESH),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-local-mesh-preflight", projectName = "Mesh Preflight"),
            prims = listOf(meshPrim),
        )

        val expectedWithRegistry = OfflineLandImpactEstimator.estimatePrimforgeProject(
            project = project,
            localMeshRegistry = session.localMeshes,
        )
        val fallbackWithoutRegistry = OfflineLandImpactEstimator.estimatePrimforgeProject(
            project = project,
            localMeshRegistry = null,
        )
        assertFalse("Expected real LOD metrics to clear uncertain mesh flag", expectedWithRegistry.hasUncertainMeshEstimate)
        assertTrue("Expected fallback estimate to be uncertain", fallbackWithoutRegistry.hasUncertainMeshEstimate)
        assertNotEquals(
            "Mesh registry estimate should differ from coarse fallback",
            fallbackWithoutRegistry.landImpact,
            expectedWithRegistry.landImpact,
        )

        // Default constructor uses session.localMeshes.
        val coordinator = StudioPlanRezCoordinator(session = session)
        val preflight = coordinator.evaluatePreflight(project = project)
        assertEquals(expectedWithRegistry.landImpact, preflight.advisoryLandImpact.landImpact)
        assertFalse(preflight.advisoryLandImpact.hasUncertainMeshEstimate)

        // rezOrReconcileProject anchor-unavailable path passes localMeshRegistry.
        session.agentPosition.value = null
        val noAnchorOutcome = coordinator.rezOrReconcileTrustedProject(project = project)
        assertTrue("Expected Blocked when anchor unavailable", noAnchorOutcome is StudioPlanRezOutcome.Blocked)
        val noAnchorPreflight = (noAnchorOutcome as StudioPlanRezOutcome.Blocked).preflight
        assertEquals(expectedWithRegistry.landImpact, noAnchorPreflight.advisoryLandImpact.landImpact)
        assertFalse(noAnchorPreflight.advisoryLandImpact.hasUncertainMeshEstimate)

        // rezOrReconcileProject main preflight path passes localMeshRegistry.
        session.agentPosition.value = Vec3(128f, 128f, 25f)
        session.rlvaAllowsRez = false
        val blockedOutcome = coordinator.rezOrReconcileTrustedProject(project = project)
        assertTrue("Expected Blocked when RLVa disallows rez", blockedOutcome is StudioPlanRezOutcome.Blocked)
        val blockedPreflight = (blockedOutcome as StudioPlanRezOutcome.Blocked).preflight
        assertEquals(expectedWithRegistry.landImpact, blockedPreflight.advisoryLandImpact.landImpact)
        assertFalse(blockedPreflight.advisoryLandImpact.hasUncertainMeshEstimate)
    }

    @Test
    fun swappingChildLinkOrderRequiresApprovalIncludesPhase4InTotalStepsDelinksRelinksAndStabilizes() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 500L,
            manifestStore = manifestStore,
            accountScope = "agni_link_order_swap",
        )
        val root = testLocalPrim(localId = 1L, name = "Root", parentId = 0L)
        val childA = testLocalPrim(localId = 2L, name = "Child A", parentId = 1L).copy(linkOrder = 1)
        val childB = testLocalPrim(localId = 3L, name = "Child B", parentId = 1L).copy(linkOrder = 2)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-order-swap", projectName = "Order Swap"),
            prims = listOf(root, childA, childB),
        )
        val initialOutcome = coordinator.rezOrReconcileTrustedProject(initialProject)
        assertTrue("Expected initial Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val initialManifest = coordinator.loadTrustedManifest(initialProject)!!
        assertEquals(1L, initialManifest.prims[2L]?.lastSyncedLinksetRootProjectId)
        assertEquals(1, initialManifest.prims[2L]?.lastSyncedLinkOrderIndex)
        assertEquals(1L, initialManifest.prims[3L]?.lastSyncedLinksetRootProjectId)
        assertEquals(2, initialManifest.prims[3L]?.lastSyncedLinkOrderIndex)

        val swappedProject = initialProject.copy(
            prims = listOf(root, childA.copy(linkOrder = 2), childB.copy(linkOrder = 1)),
        )

        // Without in-place update approval, swapping child linkOrder must block.
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        val blockedOutcome = coordinator.rezOrReconcileTrustedProject(
            swappedProject,
            approveInPlaceUpdates = false,
        )
        assertTrue("Expected Blocked without approval, got $blockedOutcome", blockedOutcome is StudioPlanRezOutcome.Blocked)
        val blocked = blockedOutcome as StudioPlanRezOutcome.Blocked
        assertTrue(
            "Expected InPlaceUpdateApprovalRequired(2), got ${blocked.preflight.blockers}",
            blocked.preflight.blockers.any { it is StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired && it.updateCount == 2 },
        )
        assertTrue(session.sentDelinkCalls.isEmpty())
        assertTrue(session.sentLinkCalls.isEmpty())

        // With approval, Phase 4 is included in totalSteps, children are delinked and relinked in new order.
        val progressEvents = ArrayList<StudioPlanRezProgress>()
        val swappedOutcome = coordinator.rezOrReconcileTrustedProject(
            swappedProject,
            approveInPlaceUpdates = true,
            onProgress = { progressEvents += it },
        )
        assertTrue("Expected Completed, got $swappedOutcome", swappedOutcome is StudioPlanRezOutcome.Completed)
        val completed = swappedOutcome as StudioPlanRezOutcome.Completed
        assertTrue(completed.linked)
        assertEquals(2, completed.updatedCount)
        assertEquals(1, completed.skippedCount)
        assertTrue(
            "Expected Phase 4 (LINKING) in progress events: $progressEvents",
            progressEvents.any { it.phase == StudioPlanRezPhase.LINKING },
        )
        assertTrue(
            "Expected totalSteps == 3 (2 prim updates + 1 Phase 4 link step), got ${progressEvents.map { it.totalSteps }}",
            progressEvents.isNotEmpty() && progressEvents.all { it.totalSteps == 3 },
        )
        assertEquals(listOf(listOf(1002L, 1003L)), session.sentDelinkCalls)
        assertEquals(listOf(listOf(1001L, 1003L, 1002L)), session.sentLinkCalls)

        val updatedManifest = coordinator.loadTrustedManifest(swappedProject)!!
        assertEquals(2, updatedManifest.prims[2L]?.lastSyncedLinkOrderIndex)
        assertEquals(1, updatedManifest.prims[3L]?.lastSyncedLinkOrderIndex)

        // Second run immediately after confirmed sync classifies all prims SKIP_UNCHANGED with zero delink/link calls.
        val secondPlan = coordinator.planTrustedReconciliation(swappedProject)!!
        assertTrue(
            "Expected all prims SKIP_UNCHANGED, got ${secondPlan.items.map { it.prim.localId to it.kind }}",
            secondPlan.items.all { it.kind == StudioBuildReconcileActionKind.SKIP_UNCHANGED },
        )
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        val secondOutcome = coordinator.rezOrReconcileTrustedProject(swappedProject, approveInPlaceUpdates = false)
        assertTrue("Expected Completed on second run, got $secondOutcome", secondOutcome is StudioPlanRezOutcome.Completed)
        assertTrue(session.sentDelinkCalls.isEmpty())
        assertTrue(session.sentLinkCalls.isEmpty())
    }

    @Test
    fun linksetOnlyReparentOrDetachBlocksWithoutInPlaceApprovalAndStabilizesAfterSync() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 500L,
            manifestStore = manifestStore,
            accountScope = "agni_reparent_approval",
        )
        val rootA = testLocalPrim(localId = 1L, name = "Root A", parentId = 0L)
        val door = testLocalPrim(localId = 2L, name = "Door", parentId = 1L)
        val lamp = testLocalPrim(localId = 3L, name = "Lamp", parentId = 1L)
        val rootB = testLocalPrim(localId = 4L, name = "Root B", parentId = 0L)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-reparent-approval", projectName = "Reparent Approval"),
            prims = listOf(rootA, door, lamp, rootB),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)

        // Detach door and reparent lamp under rootB with no transform or appearance edits.
        val reparentedProject = initialProject.copy(
            prims = listOf(rootA, door.copy(parentId = 0L), lamp.copy(parentId = 4L), rootB),
        )
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        val blockedOutcome = coordinator.rezOrReconcileTrustedProject(
            reparentedProject,
            approveInPlaceUpdates = false,
        )
        assertTrue("Expected Blocked without approval, got $blockedOutcome", blockedOutcome is StudioPlanRezOutcome.Blocked)
        val blocked = blockedOutcome as StudioPlanRezOutcome.Blocked
        assertTrue(
            blocked.preflight.blockers.any { it is StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired && it.updateCount == 2 },
        )
        assertTrue(session.sentDelinkCalls.isEmpty())
        assertTrue(session.sentLinkCalls.isEmpty())

        // Approve and sync, then confirm second run is SKIP_UNCHANGED with zero delink/link calls.
        val approvedOutcome = coordinator.rezOrReconcileTrustedProject(
            reparentedProject,
            approveInPlaceUpdates = true,
        )
        assertTrue("Expected Completed, got $approvedOutcome", approvedOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(listOf(listOf(1002L, 1003L)), session.sentDelinkCalls)
        assertEquals(listOf(listOf(1004L, 1003L)), session.sentLinkCalls)

        val secondPlan = coordinator.planTrustedReconciliation(reparentedProject)!!
        assertTrue(secondPlan.items.all { it.kind == StudioBuildReconcileActionKind.SKIP_UNCHANGED })
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        assertTrue(coordinator.rezOrReconcileTrustedProject(reparentedProject, approveInPlaceUpdates = false) is StudioPlanRezOutcome.Completed)
        assertTrue(session.sentDelinkCalls.isEmpty())
        assertTrue(session.sentLinkCalls.isEmpty())
    }

    @Test
    fun unconfirmedPhase4DelinkOrRelinkPreservesManifestTopologyAndRetriesOnNextRun() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            rezObjectTimeoutMs = 50L,
            manifestStore = manifestStore,
            accountScope = "agni_phase4_unconfirmed_order",
        )
        val root = testLocalPrim(localId = 1L, name = "Root", parentId = 0L)
        val childA = testLocalPrim(localId = 2L, name = "Child A", parentId = 1L).copy(linkOrder = 1)
        val childB = testLocalPrim(localId = 3L, name = "Child B", parentId = 1L).copy(linkOrder = 2)
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-unconfirmed-order", projectName = "Unconfirmed Order"),
            prims = listOf(root, childA, childB),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(initialProject) is StudioPlanRezOutcome.Completed)
        val initialManifest = coordinator.loadTrustedManifest(initialProject)!!
        val priorHashA = initialManifest.prims[2L]!!.lastSyncedPropertyHash
        val priorHashB = initialManifest.prims[3L]!!.lastSyncedPropertyHash

        val swappedProject = initialProject.copy(
            prims = listOf(root, childA.copy(linkOrder = 2), childB.copy(linkOrder = 1)),
        )

        // 1. Unconfirmed delink must NOT call linkObjects and must NOT overwrite manifest topology.
        session.autoUpdateSceneOnDelink = false
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        val unconfirmedDelink = coordinator.rezOrReconcileTrustedProject(swappedProject) as StudioPlanRezOutcome.Completed
        assertEquals(2, unconfirmedDelink.unconfirmedDelinkCount)
        assertTrue("Must not call linkObjects when delink was unconfirmed", session.sentLinkCalls.isEmpty())
        val manifestAfterFailedDelink = coordinator.loadTrustedManifest(swappedProject)!!
        assertEquals(1, manifestAfterFailedDelink.prims[2L]?.lastSyncedLinkOrderIndex)
        assertEquals(2, manifestAfterFailedDelink.prims[3L]?.lastSyncedLinkOrderIndex)
        assertEquals(priorHashA, manifestAfterFailedDelink.prims[2L]?.lastSyncedPropertyHash)
        assertEquals(priorHashB, manifestAfterFailedDelink.prims[3L]?.lastSyncedPropertyHash)

        // 2. Confirmed delink followed by unconfirmed relink must still preserve prior manifest topology.
        session.autoUpdateSceneOnDelink = false
        session.autoApplyLinkToScene = false
        session.onDelink = { ids ->
            for (id in ids) {
                val existing = session.scene.get(id) ?: continue
                val (worldPos, worldRot) = session.scene.worldTransform(existing)
                    ?: (existing.position to existing.rotation)
                session.scene.updateObjectLocal(id) { obj ->
                    obj.copy(parentId = 0L, position = worldPos, rotation = worldRot)
                }
            }
        }
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        val unconfirmedRelink = coordinator.rezOrReconcileTrustedProject(swappedProject) as StudioPlanRezOutcome.Completed
        assertEquals(0, unconfirmedRelink.unconfirmedDelinkCount)
        assertEquals(1, unconfirmedRelink.unconfirmedLinksetCount)
        assertEquals(listOf(listOf(1002L, 1003L)), session.sentDelinkCalls)
        assertEquals(listOf(listOf(1001L, 1003L, 1002L)), session.sentLinkCalls)
        val manifestAfterFailedRelink = coordinator.loadTrustedManifest(swappedProject)!!
        assertEquals(1, manifestAfterFailedRelink.prims[2L]?.lastSyncedLinkOrderIndex)
        assertEquals(2, manifestAfterFailedRelink.prims[3L]?.lastSyncedLinkOrderIndex)
        assertEquals(priorHashA, manifestAfterFailedRelink.prims[2L]?.lastSyncedPropertyHash)
        assertEquals(priorHashB, manifestAfterFailedRelink.prims[3L]?.lastSyncedPropertyHash)

        // 3. Retry with confirmation enabled completes relink in target order and commits manifest topology.
        session.onDelink = null
        session.autoApplyLinkToScene = true
        session.sentDelinkCalls.clear()
        session.sentLinkCalls.clear()
        val retryOutcome = coordinator.rezOrReconcileTrustedProject(swappedProject) as StudioPlanRezOutcome.Completed
        assertTrue(retryOutcome.linked)
        assertFalse(retryOutcome.hasLinksetWarnings)
        assertEquals(listOf(listOf(1001L, 1003L, 1002L)), session.sentLinkCalls)
        val finalManifest = coordinator.loadTrustedManifest(swappedProject)!!
        assertEquals(2, finalManifest.prims[2L]?.lastSyncedLinkOrderIndex)
        assertEquals(1, finalManifest.prims[3L]?.lastSyncedLinkOrderIndex)

        val stablePlan = coordinator.planTrustedReconciliation(swappedProject)!!
        assertTrue(stablePlan.items.all { it.kind == StudioBuildReconcileActionKind.SKIP_UNCHANGED })
    }

    @Test
    fun estimateExistingLiveLandImpactUsesLiveOverridesMeshGeometryCachedScriptsAndDeleteRemote() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = "tester@grid",
        )

        // 1. Live PBR override on a twisted torus switches live accounting to mesh accounting.
        val torusParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0,
            profileHollow = 0.5f,
            twist = 0.9f,
        )
        val torusPrim = testLocalPrim(localId = 1L, name = "Torus", parentId = 0L).copy(
            params = torusParams,
            sx = 2f,
            sy = 2f,
            sz = 2f,
        )
        val removedPrim = testLocalPrim(localId = 2L, name = "RemovedPost", parentId = 0L).copy(
            x = 2f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-live-inputs", projectName = "Live Inputs"),
            prims = listOf(torusPrim, removedPrim),
        )
        val rezOutcome = coordinator.rezOrReconcileTrustedProject(initialProject)
        assertTrue(rezOutcome is StudioPlanRezOutcome.Completed)

        val manifest = coordinator.loadTrustedManifest(initialProject)!!
        val provenance = StudioBuildManifestProvenance.VerifiedToken(manifest.provenanceToken)
        val liveTorusLocalId = manifest.prims[1L]!!.lastGridLocalId!!
        val liveTorusFullId = manifest.prims[1L]!!.gridFullUuidOrNull()!!
        session.scene.updateObjectLocal(liveTorusLocalId) { obj -> obj.copy(params = torusParams) }

        // Apply a live PBR override on the torus in SceneStore (not in project prim's materialIds).
        val updatedTorusProject = initialProject.copy(
            prims = listOf(
                torusPrim.copy(materialIds = listOf(UUID(1L, 1L))),
                removedPrim,
            ),
        )
        val preflightBeforeOverride = coordinator.evaluatePreflight(
            project = updatedTorusProject,
            manifest = manifest,
            provenance = provenance,
        )
        session.scene.applyOverride(
            OverridePayload(
                localId = liveTorusLocalId.toInt(),
                faces = listOf(0 to MaterialOverride(roughnessFactor = 0.4f)),
            ),
        )
        val preflightWithLiveOverride = coordinator.evaluatePreflight(
            project = updatedTorusProject,
            manifest = manifest,
            provenance = provenance,
        )
        assertTrue(
            "Expected live PBR override to raise existing live LI and reduce delta LI " +
                "(before=${preflightBeforeOverride.deltaAdvisoryLandImpact}, after=${preflightWithLiveOverride.deltaAdvisoryLandImpact})",
            preflightWithLiveOverride.deltaAdvisoryLandImpact < preflightBeforeOverride.deltaAdvisoryLandImpact,
        )
        assertEquals(0, preflightWithLiveOverride.deltaAdvisoryLandImpact)

        // 2. Cached live scripts in session.taskInventories are counted, while uncached new project scripts are not.
        val scriptsInProject = List(8) { idx ->
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = liveTorusFullId,
                assetId = UUID.randomUUID(),
                name = "Script $idx",
                description = "",
                assetType = 10,
                invType = 10,
            )
        }
        val scriptedBoxProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-live-scripts", projectName = "Live Scripts"),
            prims = listOf(
                testLocalPrim(localId = 10L, name = "ScriptedBox", parentId = 0L)
                    .copy(materialIds = listOf(UUID(2L, 2L))),
            ),
        )
        assertTrue(coordinator.rezOrReconcileTrustedProject(scriptedBoxProject) is StudioPlanRezOutcome.Completed)
        val scriptManifest = coordinator.loadTrustedManifest(scriptedBoxProject)!!
        val scriptProvenance = StudioBuildManifestProvenance.VerifiedToken(scriptManifest.provenanceToken)
        val liveScriptBoxFullId = scriptManifest.prims[10L]!!.gridFullUuidOrNull()!!
        val projectWithNewScripts = scriptedBoxProject.copy(
            prims = listOf(
                scriptedBoxProject.prims.single().copy(taskInventory = scriptsInProject),
            ),
        )
        // Uncached live task inventory => 0 live scripts, so new project scripts produce positive delta LI.
        val preflightUncachedScripts = coordinator.evaluatePreflight(
            project = projectWithNewScripts,
            manifest = scriptManifest,
            provenance = scriptProvenance,
        )
        assertTrue(
            "Expected positive delta LI when project adds scripts not cached in live taskInventories",
            preflightUncachedScripts.deltaAdvisoryLandImpact > 0,
        )
        // Once live taskInventories caches the same scripts, delta LI drops to 0.
        session.taskInventories.value = mapOf(liveScriptBoxFullId to scriptsInProject)
        val preflightCachedScripts = coordinator.evaluatePreflight(
            project = projectWithNewScripts,
            manifest = scriptManifest,
            provenance = scriptProvenance,
        )
        assertEquals(0, preflightCachedScripts.deltaAdvisoryLandImpact)

        // 3. Live mesh geometry in localMeshRegistry is used when estimating existing live mesh objects.
        val meshEntry = session.localMeshes.register(
            displayName = "LiveStatue",
            sourceFileName = "statue.dae",
            sourceBytes = ByteArray(128),
            decodedLods = mapOf("high_lod" to LlMesh.Decoded("high_lod", emptyList(), false)),
            lodTriangleCounts = mapOf(
                MeshLodTier.HIGH to 12_000,
                MeshLodTier.MEDIUM to 6_000,
                MeshLodTier.LOW to 2_000,
                MeshLodTier.LOWEST to 500,
            ),
        ).first
        val liveMeshLocalId = 7777L
        val liveMeshFullId = UUID.randomUUID()
        session.scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = liveMeshLocalId,
                        fullId = liveMeshFullId,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(4f, 4f, 4f),
                    ),
                ),
            ),
        )
        session.scene.updateObjectLocal(liveMeshLocalId) { obj ->
            obj.copy(sculpt = SculptInfo(assetId = meshEntry.id, type = LocalMeshRegistry.SCULPT_TYPE_MESH))
        }
        val meshProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-live-mesh", projectName = "Live Mesh"),
            prims = listOf(
                testLocalPrim(localId = 1L, name = "Statue", parentId = 0L).copy(
                    sx = 4f,
                    sy = 4f,
                    sz = 4f,
                    sculpt = SculptInfo(assetId = meshEntry.id, type = LocalMeshRegistry.SCULPT_TYPE_MESH),
                ),
            ),
        )
        val meshManifest = StudioBuildSyncManifest(
            accountScope = "tester@grid",
            projectId = meshProject.manifest.projectId,
            projectName = meshProject.manifest.projectName,
            regionId = canonicalRegionIdentity(session.region.value),
            anchorPosition = listOf(128f, 128f, 25f),
            provenanceToken = "tok-live-mesh",
            prims = mapOf(
                1L to StudioBuildSyncPrimRecord(
                    localPrimId = 1L,
                    gridFullId = liveMeshFullId.toString(),
                    lastGridLocalId = liveMeshLocalId,
                    lastSyncedPropertyHash = "hash-live-mesh",
                ),
            ),
        )
        val liveMeshPreflight = coordinator.evaluatePreflight(
            project = meshProject,
            manifest = meshManifest,
            provenance = StudioBuildManifestProvenance.VerifiedToken("tok-live-mesh"),
        )
        assertEquals(
            "Live mesh with matching registry geometry should produce 0 delta LI",
            0,
            liveMeshPreflight.deltaAdvisoryLandImpact,
        )

        // 4. DELETE_REMOTE includes live removedItems in existing live LI; UNTRACK_ONLY excludes them.
        val replacedProject = PrimforgeProject(
            manifest = initialProject.manifest,
            prims = listOf(
                torusPrim.copy(materialIds = listOf(UUID(1L, 1L))),
                testLocalPrim(localId = 3L, name = "NewPostA", parentId = 0L).copy(x = 3f),
                testLocalPrim(localId = 4L, name = "NewPostB", parentId = 0L).copy(x = 4f),
            ),
        )
        val untrackPreflight = coordinator.evaluatePreflight(
            project = replacedProject,
            manifest = manifest,
            provenance = provenance,
            deletionPolicy = StudioBuildDeletionPolicy.UNTRACK_ONLY,
        )
        val deleteRemotePreflight = coordinator.evaluatePreflight(
            project = replacedProject,
            manifest = manifest,
            provenance = provenance,
            deletionPolicy = StudioBuildDeletionPolicy.DELETE_REMOTE,
        )
        assertEquals(
            "DELETE_REMOTE should credit the 1 live removed prim against delta LI",
            untrackPreflight.deltaAdvisoryLandImpact - 1,
            deleteRemotePreflight.deltaAdvisoryLandImpact,
        )
    }

    @Test
    fun planPredictedReconciliationPredictsInPlaceUpdatesForUnpromotedTextureAndMaterialWithoutSideEffects() = runTest {
        val session = FakeStudioPlanRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val coordinator = StudioPlanRezCoordinator(session, manifestStore = manifestStore, accountScope = "acct")
        val bundledTexId = UUID.fromString("65000000-0000-4000-8000-000000000001")
        val bundledMatId = UUID.fromString("65000000-0000-4000-8000-000000000002")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-predicted-reconcile", projectName = "Predicted Reconcile"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Textured Wall",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 3f,
                    textures = TextureEntry(
                        default = FaceAppearance(bundledTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "PBR Pillar",
                    x = 130f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 3f,
                    materialIds = listOf(bundledMatId),
                ),
            ),
            pbrMaterials = mapOf(bundledMatId to GltfMaterial()),
            assets = mapOf(
                bundledTexId to PfsBundledAsset(bundledTexId, "png", validTestPng(1), PfsAssetKind.TEXTURE),
            ),
        )

        val initialOutcome = coordinator.rezOrReconcileProject(
            project = project,
            uploadBundledAssets = false,
        )
        assertTrue("Expected Completed, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(coordinator.findMatchingManifest(project))
        val verifiedProvenance = StudioBuildManifestProvenance.VerifiedToken(manifest.provenanceToken)

        var quoteCalls = 0
        var uploadCalls = 0
        session.onQuoteTexture = { quoteCalls += 1 }
        session.onQuoteMaterial = { quoteCalls += 1 }
        session.onUploadTexture = { _, _ -> uploadCalls += 1 }
        session.onUploadMaterial = { _, _ -> uploadCalls += 1 }

        // With uploadBundledAssets = false, geometry is unchanged so updateCount is 0.
        val withoutUploads = requireNotNull(
            coordinator.planPredictedReconciliation(
                project = project,
                manifest = manifest,
                provenance = verifiedProvenance,
                uploadBundledAssets = false,
            ),
        )
        assertEquals(0, withoutUploads.updateCount)

        // With uploadBundledAssets = true and full capabilities, both texture and PBR prims predict UPDATE_IN_PLACE.
        val withUploads = requireNotNull(
            coordinator.planPredictedReconciliation(
                project = project,
                manifest = manifest,
                provenance = verifiedProvenance,
                uploadBundledAssets = true,
            ),
        )
        assertEquals(2, withUploads.updateCount)

        // Removing CAP_MODIFY_MATERIAL_PARAMS excludes the PBR material from predicted promotion.
        session.capabilities.value = session.capabilities.value - StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS
        val withoutPbrCap = requireNotNull(
            coordinator.planPredictedReconciliation(
                project = project,
                manifest = manifest,
                provenance = verifiedProvenance,
                uploadBundledAssets = true,
            ),
        )
        assertEquals(1, withoutPbrCap.updateCount)

        // Pure and deterministic: zero network calls and manifest unchanged.
        assertEquals(0, quoteCalls)
        assertEquals(0, uploadCalls)
        assertEquals(manifest, coordinator.findMatchingManifest(project))
    }

    companion object {
        private val SELF_ID: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
        private val OTHER_ID: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")

        private fun defaultParcel(
            ownerId: UUID? = SELF_ID,
            groupId: UUID? = null,
            ownerIsGroup: Boolean = false,
            parcelFlags: Long = ParcelFlags.CREATE_OBJECTS,
            maxPrims: Int? = 200,
            totalPrims: Int? = 20,
        ): ParcelInfo = ParcelInfo(
            localId = 1,
            name = "Sandbox Parcel",
            description = "",
            areaSqm = 1024,
            ownerId = ownerId,
            maxPrims = maxPrims,
            totalPrims = totalPrims,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = parcelFlags,
            groupId = groupId,
            ownerIsGroup = ownerIsGroup,
        )
    }
}
