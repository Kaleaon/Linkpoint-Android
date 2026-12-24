package app.linkpoint.viewer.data

import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.TextureTransformOverride
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.wireOverrideSlot
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.UUID
import kotlin.io.encoding.Base64

/**
 * Compact 3D vector stored inside an [OutfitAppearanceSnapshot].
 */
data class SnapshotVec3(
    val x: Float,
    val y: Float,
    val z: Float,
) {
    fun toVec3(): Vec3 = Vec3(x, y, z)

    companion object {
        val ZERO = SnapshotVec3(0f, 0f, 0f)

        fun from(v: Vec3): SnapshotVec3 = SnapshotVec3(
            x = if (v.x.isFinite()) v.x else 0f,
            y = if (v.y.isFinite()) v.y else 0f,
            z = if (v.z.isFinite()) v.z else 0f,
        )
    }
}

/**
 * Compact quaternion stored inside an [OutfitAppearanceSnapshot].
 */
data class SnapshotQuat(
    val x: Float,
    val y: Float,
    val z: Float,
    val w: Float,
) {
    fun toQuat(): Quat = Quat(x, y, z, w)

    companion object {
        val IDENTITY = SnapshotQuat(0f, 0f, 0f, 1f)

        fun from(q: Quat): SnapshotQuat = SnapshotQuat(
            x = if (q.x.isFinite()) q.x else 0f,
            y = if (q.y.isFinite()) q.y else 0f,
            z = if (q.z.isFinite()) q.z else 0f,
            w = if (q.w.isFinite()) q.w else 1f,
        )
    }
}

/**
 * Persisted non-HUD attachment (root or child linkset prim) in an [OutfitAppearanceSnapshot].
 */
data class SnapshotAttachment(
    val localId: Long,
    val parentId: Long,
    val fullId: UUID? = null,
    val attachmentPoint: Int = 0,
    val attachItemId: UUID? = null,
    val position: SnapshotVec3 = SnapshotVec3.ZERO,
    val rotation: SnapshotQuat = SnapshotQuat.IDENTITY,
    val scale: SnapshotVec3 = SnapshotVec3(0.5f, 0.5f, 0.5f),
    val sculptAssetId: UUID? = null,
    val sculptType: Int = 0,
    val textureEntryBytes: ByteArray = ByteArray(0),
    val materialIds: List<UUID> = emptyList(),
    val materialOverrides: Map<Int, MaterialOverride> = emptyMap(),
    val primParams: PrimParams = PrimParams(),
    val isAnimesh: Boolean = false,
) {
    val sculptInfo: SculptInfo?
        get() = sculptAssetId?.let { SculptInfo(assetId = it, type = sculptType) }

    override fun equals(other: Any?): Boolean = other is SnapshotAttachment &&
        localId == other.localId &&
        parentId == other.parentId &&
        fullId == other.fullId &&
        attachmentPoint == other.attachmentPoint &&
        attachItemId == other.attachItemId &&
        position == other.position &&
        rotation == other.rotation &&
        scale == other.scale &&
        sculptAssetId == other.sculptAssetId &&
        sculptType == other.sculptType &&
        textureEntryBytes.contentEquals(other.textureEntryBytes) &&
        materialIds == other.materialIds &&
        materialOverridesEquals(materialOverrides, other.materialOverrides) &&
        primParams == other.primParams &&
        isAnimesh == other.isAnimesh

    override fun hashCode(): Int {
        var h = localId.hashCode()
        h = 31 * h + parentId.hashCode()
        h = 31 * h + (fullId?.hashCode() ?: 0)
        h = 31 * h + attachmentPoint
        h = 31 * h + (attachItemId?.hashCode() ?: 0)
        h = 31 * h + position.hashCode()
        h = 31 * h + rotation.hashCode()
        h = 31 * h + scale.hashCode()
        h = 31 * h + (sculptAssetId?.hashCode() ?: 0)
        h = 31 * h + sculptType
        h = 31 * h + textureEntryBytes.contentHashCode()
        h = 31 * h + materialIds.hashCode()
        h = 31 * h + materialOverridesHashCode(materialOverrides)
        h = 31 * h + primParams.hashCode()
        h = 31 * h + isAnimesh.hashCode()
        return h
    }
}

private fun copyMaterialOverride(override: MaterialOverride): MaterialOverride = override.copy(
    baseColor = override.baseColor?.copyOf(),
    emissive = override.emissive?.copyOf(),
    textures = override.textures.toList(),
    transforms = if (override.transforms.isEmpty()) emptyMap() else LinkedHashMap(override.transforms),
    specularColorFactor = override.specularColorFactor?.copyOf(),
)

private fun copyMaterialOverrides(overrides: Map<Int, MaterialOverride>): Map<Int, MaterialOverride> {
    if (overrides.isEmpty()) return emptyMap()
    val copy = LinkedHashMap<Int, MaterialOverride>(overrides.size)
    for ((faceIdx, ov) in overrides) {
        if (faceIdx >= 0) {
            copy[faceIdx] = copyMaterialOverride(ov)
        }
    }
    return copy
}

private fun materialOverrideEquals(a: MaterialOverride, b: MaterialOverride): Boolean = a.baseColor.contentEquals(b.baseColor) &&
    a.emissive.contentEquals(b.emissive) &&
    a.metallicFactor == b.metallicFactor &&
    a.roughnessFactor == b.roughnessFactor &&
    a.alphaMode == b.alphaMode &&
    a.alphaCutoff == b.alphaCutoff &&
    a.doubleSided == b.doubleSided &&
    a.textures == b.textures &&
    a.transforms == b.transforms &&
    a.ior == b.ior &&
    a.specularFactor == b.specularFactor &&
    a.specularColorFactor.contentEquals(b.specularColorFactor)

private fun materialOverridesEquals(
    a: Map<Int, MaterialOverride>,
    b: Map<Int, MaterialOverride>,
): Boolean {
    if (a.size != b.size) return false
    for ((faceIdx, ovA) in a) {
        val ovB = b[faceIdx] ?: return false
        if (!materialOverrideEquals(ovA, ovB)) return false
    }
    return true
}

private fun materialOverrideHashCode(o: MaterialOverride): Int {
    var h = o.baseColor?.contentHashCode() ?: 0
    h = 31 * h + (o.emissive?.contentHashCode() ?: 0)
    h = 31 * h + (o.metallicFactor?.hashCode() ?: 0)
    h = 31 * h + (o.roughnessFactor?.hashCode() ?: 0)
    h = 31 * h + (o.alphaMode?.hashCode() ?: 0)
    h = 31 * h + (o.alphaCutoff?.hashCode() ?: 0)
    h = 31 * h + (o.doubleSided?.hashCode() ?: 0)
    h = 31 * h + o.textures.hashCode()
    h = 31 * h + o.transforms.hashCode()
    h = 31 * h + (o.ior?.hashCode() ?: 0)
    h = 31 * h + (o.specularFactor?.hashCode() ?: 0)
    h = 31 * h + (o.specularColorFactor?.contentHashCode() ?: 0)
    return h
}

private fun materialOverridesHashCode(map: Map<Int, MaterialOverride>): Int {
    var h = 0
    for ((faceIdx, ov) in map) {
        h += faceIdx.hashCode() xor materialOverrideHashCode(ov)
    }
    return h
}

/**
 * Distinct asset UUIDs referenced by an [OutfitAppearanceSnapshot], grouped by disk cache kind.
 */
data class OutfitReferencedAssets(
    val meshIds: Set<UUID>,
    val sculptIds: Set<UUID>,
    val textureIds: Set<UUID>,
    val materialIds: Set<UUID>,
    val animationIds: Set<UUID>,
    val auxiliaryPbrTextureIds: Set<UUID> = emptySet(),
)

/**
 * Result of hydrating an [OutfitAppearanceSnapshot] into an isolated offline [SceneStore].
 */
data class HydratedOfflineAvatar(
    val avatarLocalId: Long,
    val avatarFullId: UUID,
    val attachmentLocalIds: List<Long>,
)

/**
 * Per-account offline outfit appearance snapshot captured during a connected session so the
 * Offline Companion Hub 3D dressing room can reconstruct the resident's avatar shape, Bakes on
 * Mesh textures, and worn rigged/static attachments purely from local disk caches.
 */
data class OutfitAppearanceSnapshot(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val folderId: UUID,
    val gridKey: String,
    val capturedAtMs: Long,
    val avatarId: UUID,
    val avatarScale: SnapshotVec3 = SnapshotVec3(0.45f, 0.6f, 1.85f),
    val appearanceVersion: Int = 1,
    val cofVersion: Int = 0,
    val hoverHeight: SnapshotVec3 = SnapshotVec3.ZERO,
    val visualParams: ByteArray = ByteArray(0),
    val persistedVisualParams: ByteArray = visualParams,
    val textureEntryBytes: ByteArray = ByteArray(0),
    val bakedSlotTextures: Map<Int, UUID> = emptyMap(),
    val animations: List<UUID> = emptyList(),
    val attachments: List<SnapshotAttachment> = emptyList(),
    val legacyMaterials: Map<UUID, LegacyMaterial> = emptyMap(),
) {
    /**
     * Collects all distinct non-null mesh, sculpt, texture (BoM baked + attachment faces), glTF
     * material, and animation UUIDs referenced by this snapshot.
     */
    fun referencedAssets(): OutfitReferencedAssets {
        val meshIds = LinkedHashSet<UUID>()
        val sculptIds = LinkedHashSet<UUID>()
        val primaryTextureIds = LinkedHashSet<UUID>()
        val auxOverrideTextureIds = LinkedHashSet<UUID>()
        val materialIds = LinkedHashSet<UUID>()
        val animationIds = LinkedHashSet<UUID>()

        fun addTextureIfConcrete(target: MutableSet<UUID>, id: UUID?) {
            if (id == null ||
                id == FaceAppearance.NULL_ID ||
                id == FaceAppearance.BLANK_ID ||
                AvatarTextureSlots.isUnsetTexture(id) ||
                AvatarTextureSlots.isInvisibleTexture(id) ||
                AvatarTextureSlots.isBomSentinel(id)
            ) {
                return
            }
            val _ = target.add(id)
        }

        val parsedAvatarTe = if (textureEntryBytes.isNotEmpty()) {
            runCatching { TextureEntry.parse(textureEntryBytes) }.getOrNull()
        } else {
            null
        }
        val synthAppearance = AvatarAppearanceState(
            avatarId = avatarId,
            textures = parsedAvatarTe,
            textureEntryBytes = textureEntryBytes,
            visualParams = visualParams,
            appearanceVersion = appearanceVersion,
            cofVersion = cofVersion,
            hoverHeight = hoverHeight.toVec3(),
            authoritativeTexturesReceived = parsedAvatarTe != null,
            authoritativeAppearanceReceived = true,
            persistedVisualParams = persistedVisualParams,
        )
        val localBomOverride: ((Int) -> UUID?)? = if (bakedSlotTextures.isEmpty()) {
            null
        } else {
            { slot -> bakedSlotTextures[slot] }
        }

        for ((_, texId) in bakedSlotTextures) {
            addTextureIfConcrete(primaryTextureIds, texId)
        }
        for (slot in AvatarTextureSlots.BAKED_INDEX_TO_SLOT) {
            addTextureIfConcrete(
                primaryTextureIds,
                AvatarAppearanceResolver.bakedTextureFor(slot, synthAppearance, parsedAvatarTe, localBomOverride),
            )
        }

        for (att in attachments) {
            att.sculptInfo?.let { sculpt ->
                when (sculpt.kind) {
                    SculptKind.MESH -> {
                        val _ = meshIds.add(sculpt.assetId)
                    }

                    SculptKind.SCULPT -> {
                        val _ = sculptIds.add(sculpt.assetId)
                    }

                    SculptKind.NONE -> Unit
                }
            }
            for (matId in att.materialIds) {
                if (matId != FaceAppearance.NULL_ID) {
                    val _ = materialIds.add(matId)
                }
            }
            if (att.textureEntryBytes.isNotEmpty()) {
                val te = runCatching { TextureEntry.parse(att.textureEntryBytes) }.getOrNull()
                if (te != null) {
                    val resolvedDefault = AvatarAppearanceResolver.resolveTexture(
                        id = te.default.textureId,
                        state = synthAppearance,
                        avatarObjectTextures = parsedAvatarTe,
                        localBomOverride = localBomOverride,
                    )
                    addTextureIfConcrete(primaryTextureIds, resolvedDefault.textureId)
                    for (faceIdx in te.explicitFaces) {
                        val resolvedFace = AvatarAppearanceResolver.resolveTexture(
                            id = te.face(faceIdx).textureId,
                            state = synthAppearance,
                            avatarObjectTextures = parsedAvatarTe,
                            localBomOverride = localBomOverride,
                        )
                        addTextureIfConcrete(primaryTextureIds, resolvedFace.textureId)
                    }
                }
            }
            for (override in att.materialOverrides.values) {
                override.textures.forEachIndexed { wireIdx, rawTexId ->
                    val slot = wireOverrideSlot(wireIdx) ?: return@forEachIndexed
                    val resolved = AvatarAppearanceResolver.resolveTexture(
                        id = rawTexId,
                        state = synthAppearance,
                        avatarObjectTextures = parsedAvatarTe,
                        localBomOverride = localBomOverride,
                    )
                    val target = if (slot == TextureSlot.BASE_COLOR) primaryTextureIds else auxOverrideTextureIds
                    addTextureIfConcrete(target, resolved.textureId)
                }
            }
        }

        for (legacyMat in legacyMaterials.values) {
            legacyMat.normMap?.let { rawNormId ->
                val resolved = AvatarAppearanceResolver.resolveTexture(
                    id = rawNormId,
                    state = synthAppearance,
                    avatarObjectTextures = parsedAvatarTe,
                    localBomOverride = localBomOverride,
                )
                addTextureIfConcrete(auxOverrideTextureIds, resolved.textureId)
            }
            legacyMat.specMap?.let { rawSpecId ->
                val resolved = AvatarAppearanceResolver.resolveTexture(
                    id = rawSpecId,
                    state = synthAppearance,
                    avatarObjectTextures = parsedAvatarTe,
                    localBomOverride = localBomOverride,
                )
                addTextureIfConcrete(auxOverrideTextureIds, resolved.textureId)
            }
        }

        val auxiliaryPbrTextureIds = LinkedHashSet<UUID>(auxOverrideTextureIds.size).apply {
            for (texId in auxOverrideTextureIds) {
                if (texId !in primaryTextureIds) {
                    val _ = add(texId)
                }
            }
        }
        val textureIds = LinkedHashSet<UUID>(primaryTextureIds.size + auxiliaryPbrTextureIds.size).apply {
            addAll(primaryTextureIds)
            addAll(auxiliaryPbrTextureIds)
        }

        for (animId in animations) {
            if (animId != FaceAppearance.NULL_ID) {
                val _ = animationIds.add(animId)
            }
        }

        return OutfitReferencedAssets(
            meshIds = meshIds,
            sculptIds = sculptIds,
            textureIds = textureIds,
            materialIds = materialIds,
            animationIds = animationIds,
            auxiliaryPbrTextureIds = auxiliaryPbrTextureIds,
        )
    }

    /**
     * Populates an isolated offline [SceneStore] with the avatar object, its [AvatarAppearanceState],
     * and all persisted worn attachments parented to the avatar.
     */
    fun hydrateIntoScene(scene: SceneStore): HydratedOfflineAvatar {
        val avatarLocalId = OFFLINE_AVATAR_LOCAL_ID
        val parsedAvatarTe = if (textureEntryBytes.isNotEmpty()) {
            runCatching { TextureEntry.parse(textureEntryBytes) }.getOrNull()
        } else {
            null
        }
        val avatarObj = SimObject(
            localId = avatarLocalId,
            fullId = avatarId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = avatarScale.toVec3(),
            textures = parsedAvatarTe,
        )
        scene.putObject(avatarObj)
        val _ = scene.applyAvatarAppearance(
            avatarId = avatarId,
            textureEntryBytes = textureEntryBytes,
            visualParams = visualParams,
            appearanceVersion = appearanceVersion.coerceAtLeast(1),
            cofVersion = cofVersion,
            hoverHeight = hoverHeight.toVec3(),
            authoritative = true,
            enforceMonotonicCofVersion = false,
            persistedVisualParams = persistedVisualParams,
        )

        val localIdRemap = HashMap<Long, Long>(attachments.size + 1)
        localIdRemap[0L] = avatarLocalId
        // Assign deterministic localIds starting above OFFLINE_AVATAR_LOCAL_ID so root and child
        // linkset attachments preserve parent-child links cleanly.
        var nextLocalId = OFFLINE_ATTACHMENT_BASE_LOCAL_ID
        for (att in attachments) {
            localIdRemap[att.localId] = nextLocalId++
        }

        val rootAttachmentSourceIds = attachments.mapTo(HashSet()) { it.localId }
        val insertedIds = ArrayList<Long>(attachments.size)
        for (att in attachments) {
            val mappedLocalId = localIdRemap[att.localId] ?: continue
            val mappedParentId = if (att.parentId in rootAttachmentSourceIds) {
                localIdRemap[att.parentId] ?: avatarLocalId
            } else {
                avatarLocalId
            }
            val parsedTe = if (att.textureEntryBytes.isNotEmpty()) {
                runCatching { TextureEntry.parse(att.textureEntryBytes) }.getOrNull()
            } else {
                null
            }
            val simObj = SimObject(
                localId = mappedLocalId,
                fullId = att.fullId,
                parentId = mappedParentId,
                attachmentPoint = att.attachmentPoint,
                attachItemId = att.attachItemId,
                pcode = PCode.PRIM,
                position = att.position.toVec3(),
                rotation = att.rotation.toQuat(),
                scale = att.scale.toVec3(),
                params = att.primParams,
                textures = parsedTe,
                materialIds = att.materialIds,
                sculpt = att.sculptInfo,
                isAnimesh = att.isAnimesh,
            )
            scene.putObject(simObj)
            if (att.materialOverrides.isNotEmpty()) {
                for ((faceIdx, override) in att.materialOverrides) {
                    if (faceIdx >= 0) {
                        scene.setLocalFaceOverride(mappedLocalId, faceIdx, copyMaterialOverride(override))
                    }
                }
            }
            val _ = insertedIds.add(mappedLocalId)
        }

        return HydratedOfflineAvatar(
            avatarLocalId = avatarLocalId,
            avatarFullId = avatarId,
            attachmentLocalIds = insertedIds,
        )
    }

    override fun equals(other: Any?): Boolean = other is OutfitAppearanceSnapshot &&
        schemaVersion == other.schemaVersion &&
        folderId == other.folderId &&
        gridKey == other.gridKey &&
        capturedAtMs == other.capturedAtMs &&
        avatarId == other.avatarId &&
        avatarScale == other.avatarScale &&
        appearanceVersion == other.appearanceVersion &&
        cofVersion == other.cofVersion &&
        hoverHeight == other.hoverHeight &&
        visualParams.contentEquals(other.visualParams) &&
        persistedVisualParams.contentEquals(other.persistedVisualParams) &&
        textureEntryBytes.contentEquals(other.textureEntryBytes) &&
        bakedSlotTextures == other.bakedSlotTextures &&
        animations == other.animations &&
        attachments == other.attachments &&
        legacyMaterials == other.legacyMaterials

    override fun hashCode(): Int {
        var h = schemaVersion
        h = 31 * h + folderId.hashCode()
        h = 31 * h + gridKey.hashCode()
        h = 31 * h + capturedAtMs.hashCode()
        h = 31 * h + avatarId.hashCode()
        h = 31 * h + avatarScale.hashCode()
        h = 31 * h + appearanceVersion
        h = 31 * h + cofVersion
        h = 31 * h + hoverHeight.hashCode()
        h = 31 * h + visualParams.contentHashCode()
        h = 31 * h + persistedVisualParams.contentHashCode()
        h = 31 * h + textureEntryBytes.contentHashCode()
        h = 31 * h + bakedSlotTextures.hashCode()
        h = 31 * h + animations.hashCode()
        h = 31 * h + attachments.hashCode()
        h = 31 * h + legacyMaterials.hashCode()
        return h
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
        const val OFFLINE_AVATAR_LOCAL_ID: Long = 1_000_001L
        const val OFFLINE_ATTACHMENT_BASE_LOCAL_ID: Long = 1_000_100L
        const val MAX_SNAPSHOT_ATTACHMENTS: Int = 256
        const val MAX_SNAPSHOT_ANIMATIONS: Int = 16
        const val MAX_SNAPSHOT_LEGACY_MATERIALS: Int = 256

        /**
         * Captures a self-contained [OutfitAppearanceSnapshot] for [folderId] from the live
         * connected [scene], including avatar shape parameters, Bakes on Mesh textures, and all
         * non-HUD worn attachments (root + child linkset prims).
         */
        fun captureFromScene(
            folderId: UUID,
            gridKey: String,
            selfAvatar: SimObject,
            appearance: AvatarAppearanceState?,
            scene: SceneStore,
            capturedAtMs: Long = System.currentTimeMillis(),
            legacyMaterialLookup: (UUID) -> LegacyMaterial? = { null },
        ): OutfitAppearanceSnapshot? {
            val avatarFullId = selfAvatar.fullId ?: appearance?.avatarId ?: return null
            val avatarLocalId = selfAvatar.localId

            val teBytes = when {
                appearance != null && appearance.textureEntryBytes.isNotEmpty() -> appearance.textureEntryBytes.copyOf()
                appearance?.textures != null -> runCatching { appearance.textures!!.serialize() }.getOrElse { ByteArray(0) }
                selfAvatar.textures != null -> runCatching { selfAvatar.textures!!.serialize() }.getOrElse { ByteArray(0) }
                else -> ByteArray(0)
            }
            val bakedSlots = LinkedHashMap<Int, UUID>()
            for (slot in AvatarTextureSlots.BAKED_INDEX_TO_SLOT) {
                val resolved = AvatarAppearanceResolver.bakedTextureFor(slot, appearance, selfAvatar.textures)
                if (resolved != null && !AvatarTextureSlots.isUnsetTexture(resolved) && !AvatarTextureSlots.isInvisibleTexture(resolved)) {
                    bakedSlots[slot] = resolved
                }
            }

            val allObjects = scene.snapshot()
            val byLocalId = HashMap<Long, SimObject>(allObjects.size)
            for (obj in allObjects) {
                byLocalId[obj.localId] = obj
            }

            // Collect non-HUD attachment roots parented to selfAvatar, plus their child linkset prims.
            val rootAttachments = ArrayList<SimObject>()
            val rootIds = HashSet<Long>()
            for (obj in allObjects) {
                if (obj.isAvatar) continue
                if (obj.parentId == avatarLocalId && !AttachmentPoint.isHud(obj.attachmentPoint)) {
                    val _ = rootAttachments.add(obj)
                    val _ = rootIds.add(obj.localId)
                }
            }
            val collected = ArrayList<SimObject>(rootAttachments.size * 2)
            collected.addAll(rootAttachments)
            for (obj in allObjects) {
                if (obj.isAvatar || obj.localId in rootIds) continue
                if (obj.parentId in rootIds) {
                    val _ = collected.add(obj)
                }
            }

            val capturedObjects = collected.take(MAX_SNAPSHOT_ATTACHMENTS)
            val legacyMaterials = LinkedHashMap<UUID, LegacyMaterial>()
            fun collectLegacyMaterial(matId: UUID) {
                if (matId == FaceAppearance.NULL_ID) return
                if (matId in legacyMaterials || legacyMaterials.size >= MAX_SNAPSHOT_LEGACY_MATERIALS) return
                legacyMaterialLookup(matId)?.let { legacyMaterials[matId] = it }
            }
            val attachments = capturedObjects
                .map { obj ->
                    obj.textures?.let { te ->
                        collectLegacyMaterial(te.default.materialId)
                        for (faceIdx in te.explicitFaces) {
                            collectLegacyMaterial(te.face(faceIdx).materialId)
                        }
                    }
                    val serializedTe = obj.textures?.let { te ->
                        runCatching { te.serialize() }.getOrElse { ByteArray(0) }
                    } ?: ByteArray(0)
                    SnapshotAttachment(
                        localId = obj.localId,
                        parentId = obj.parentId,
                        fullId = obj.fullId,
                        attachmentPoint = obj.attachmentPoint,
                        attachItemId = obj.attachItemId,
                        position = SnapshotVec3.from(obj.position),
                        rotation = SnapshotQuat.from(obj.rotation),
                        scale = SnapshotVec3.from(obj.scale),
                        sculptAssetId = obj.sculpt?.assetId,
                        sculptType = obj.sculpt?.type ?: 0,
                        textureEntryBytes = serializedTe,
                        materialIds = obj.materialIds,
                        materialOverrides = scene.overridesFor(obj.localId)
                            ?.takeIf { it.isNotEmpty() }
                            ?.let(::copyMaterialOverrides)
                            ?: emptyMap(),
                        primParams = obj.params,
                        isAnimesh = obj.isAnimesh,
                    )
                }

            val visualParams = appearance?.visualParams?.copyOf() ?: ByteArray(0)
            val persistedVisualParams = appearance?.persistedVisualParams?.copyOf() ?: visualParams.copyOf()
            val anims = appearance?.animations.orEmpty()
                .filter { it != FaceAppearance.NULL_ID }
                .distinct()
                .take(MAX_SNAPSHOT_ANIMATIONS)

            return OutfitAppearanceSnapshot(
                schemaVersion = CURRENT_SCHEMA_VERSION,
                folderId = folderId,
                gridKey = gridKey.trim(),
                capturedAtMs = capturedAtMs,
                avatarId = avatarFullId,
                avatarScale = SnapshotVec3.from(selfAvatar.scale),
                appearanceVersion = appearance?.appearanceVersion ?: 1,
                cofVersion = appearance?.cofVersion ?: 0,
                hoverHeight = SnapshotVec3.from(appearance?.hoverHeight ?: Vec3.ZERO),
                visualParams = visualParams,
                persistedVisualParams = persistedVisualParams,
                textureEntryBytes = teBytes,
                bakedSlotTextures = bakedSlots,
                animations = anims,
                attachments = attachments,
                legacyMaterials = legacyMaterials,
            )
        }
    }
}

/**
 * `kotlinx.serialization.json` codec for persisting [OutfitAppearanceSnapshot] files under
 * [OutfitLookbookStore].
 */
object OutfitAppearanceSnapshotCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Serializable
    private data class PrimParamsDto(
        val pc: Int,
        val prc: Int,
        val pb: Double,
        val pe: Double,
        val psx: Double,
        val psy: Double,
        val sx: Double,
        val sy: Double,
        val tw: Double,
        val twb: Double,
        val ro: Double,
        val tx: Double,
        val ty: Double,
        val rev: Double,
        val sk: Double,
        val prb: Double,
        val pre: Double,
        val prh: Double,
    )

    @Serializable
    private data class TextureTransformOverrideDto(
        val ou: Double? = null,
        val ov: Double? = null,
        val su: Double? = null,
        val sv: Double? = null,
        val r: Double? = null,
    )

    @Serializable
    private data class MaterialOverrideDto(
        val bc: List<Double>? = null,
        val ec: List<Double>? = null,
        val mf: Double? = null,
        val rf: Double? = null,
        val am: String? = null,
        val ac: Double? = null,
        val ds: Boolean? = null,
        val tex: List<String?>? = null,
        val ti: Map<String, TextureTransformOverrideDto>? = null,
        val ior: Double? = null,
        val sf: Double? = null,
        val sc: List<Double>? = null,
    )

    @Serializable
    private data class AttachmentDto(
        val localId: Long,
        val parentId: Long,
        val fullId: String? = null,
        val attachPt: Int,
        val attachItemId: String? = null,
        val pos: List<Double>,
        val rot: List<Double>,
        val scale: List<Double>,
        val sculptId: String? = null,
        val sculptType: Int? = null,
        val te: String? = null,
        val mats: List<String>? = null,
        val matOverrides: Map<String, MaterialOverrideDto>? = null,
        val prim: PrimParamsDto? = null,
        val animesh: Boolean? = null,
    )

    @Serializable
    private data class LegacyTextureTransformDto(
        val ou: Double? = null,
        val ov: Double? = null,
        val su: Double? = null,
        val sv: Double? = null,
        val r: Double? = null,
    )

    @Serializable
    private data class LegacyMaterialDto(
        val am: String? = null,
        val ac: Int? = null,
        val nm: String? = null,
        val nt: LegacyTextureTransformDto? = null,
        val sm: String? = null,
        val st: LegacyTextureTransformDto? = null,
        val sc: List<Double>? = null,
        val se: Int? = null,
        val ei: Int? = null,
    )

    @Serializable
    private data class SnapshotDto(
        val v: Int,
        val folderId: String,
        val gridKey: String,
        val capturedAtMs: Long,
        val avatarId: String,
        val avatarScale: List<Double>,
        val appearanceVersion: Int,
        val cofVersion: Int,
        val hoverHeight: List<Double>,
        val visualParams: String? = null,
        val persistedVisualParams: String? = null,
        val textureEntry: String? = null,
        val bakedSlots: Map<String, String>? = null,
        val animations: List<String>? = null,
        val attachments: List<AttachmentDto>,
        val legacyMaterials: Map<String, LegacyMaterialDto>? = null,
    )

    fun encode(snapshot: OutfitAppearanceSnapshot): String {
        val dto = SnapshotDto(
            v = snapshot.schemaVersion,
            folderId = snapshot.folderId.toString(),
            gridKey = snapshot.gridKey,
            capturedAtMs = snapshot.capturedAtMs,
            avatarId = snapshot.avatarId.toString(),
            avatarScale = encodeVec3(snapshot.avatarScale),
            appearanceVersion = snapshot.appearanceVersion,
            cofVersion = snapshot.cofVersion,
            hoverHeight = encodeVec3(snapshot.hoverHeight),
            visualParams = snapshot.visualParams
                .takeIf { it.isNotEmpty() }
                ?.let { Base64.Default.encode(it) },
            persistedVisualParams = snapshot.persistedVisualParams
                .takeIf { it.isNotEmpty() && !it.contentEquals(snapshot.visualParams) }
                ?.let { Base64.Default.encode(it) },
            textureEntry = snapshot.textureEntryBytes
                .takeIf { it.isNotEmpty() }
                ?.let { Base64.Default.encode(it) },
            bakedSlots = snapshot.bakedSlotTextures
                .takeIf { it.isNotEmpty() }
                ?.entries
                ?.associateTo(LinkedHashMap()) { (slot, uuid) -> slot.toString() to uuid.toString() },
            animations = snapshot.animations
                .takeIf { it.isNotEmpty() }
                ?.map { it.toString() },
            attachments = snapshot.attachments
                .take(OutfitAppearanceSnapshot.MAX_SNAPSHOT_ATTACHMENTS)
                .map { att ->
                    AttachmentDto(
                        localId = att.localId,
                        parentId = att.parentId,
                        fullId = att.fullId?.toString(),
                        attachPt = att.attachmentPoint,
                        attachItemId = att.attachItemId?.toString(),
                        pos = encodeVec3(att.position),
                        rot = encodeQuat(att.rotation),
                        scale = encodeVec3(att.scale),
                        sculptId = att.sculptAssetId?.toString(),
                        sculptType = if (att.sculptAssetId != null) att.sculptType else null,
                        te = att.textureEntryBytes
                            .takeIf { it.isNotEmpty() }
                            ?.let { Base64.Default.encode(it) },
                        mats = att.materialIds
                            .takeIf { it.isNotEmpty() }
                            ?.map { it.toString() },
                        matOverrides = att.materialOverrides
                            .takeIf { it.isNotEmpty() }
                            ?.entries
                            ?.filter { (faceIdx, _) -> faceIdx >= 0 }
                            ?.associateTo(LinkedHashMap()) { (faceIdx, ov) ->
                                faceIdx.toString() to encodeMaterialOverride(ov)
                            }
                            ?.takeIf { it.isNotEmpty() },
                        prim = if (att.primParams != PrimParams()) encodePrimParams(att.primParams) else null,
                        animesh = if (att.isAnimesh) true else null,
                    )
                },
            legacyMaterials = snapshot.legacyMaterials
                .entries
                .asSequence()
                .filter { (id, _) -> id != FaceAppearance.NULL_ID }
                .take(OutfitAppearanceSnapshot.MAX_SNAPSHOT_LEGACY_MATERIALS)
                .associateTo(LinkedHashMap()) { (id, mat) ->
                    id.toString() to encodeLegacyMaterial(mat)
                }
                .takeIf { it.isNotEmpty() },
        )
        return json.encodeToString(SnapshotDto.serializer(), dto)
    }

    fun decode(raw: String?): OutfitAppearanceSnapshot? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val root = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching null
            val version = root.optInt("v", 0)
            if (version != OutfitAppearanceSnapshot.CURRENT_SCHEMA_VERSION) return@runCatching null
            val folderId = root.reqString("folderId")?.let(UUID::fromString) ?: return@runCatching null
            val avatarId = root.reqString("avatarId")?.let(UUID::fromString) ?: return@runCatching null
            val gridKey = root.optString("gridKey", "").trim()
            val capturedAtMs = root.optLong("capturedAtMs", 0L)
            val avatarScale = decodeVec3(root["avatarScale"] as? JsonArray, SnapshotVec3(0.45f, 0.6f, 1.85f))
            val appearanceVersion = root.optInt("appearanceVersion", 1)
            val cofVersion = root.optInt("cofVersion", 0)
            val hoverHeight = decodeVec3(root["hoverHeight"] as? JsonArray, SnapshotVec3.ZERO)
            val visualParams = decodeBase64(root.optString("visualParams", ""))
            val persistedVisualParams = if ("persistedVisualParams" in root) {
                decodeBase64(root.optString("persistedVisualParams", ""))
            } else {
                visualParams.copyOf()
            }
            val textureEntryBytes = decodeBase64(root.optString("textureEntry", ""))

            val bakedSlots = LinkedHashMap<Int, UUID>()
            (root["bakedSlots"] as? JsonObject)?.let { slotsObj ->
                for ((key, value) in slotsObj) {
                    val slot = key.toIntOrNull() ?: continue
                    val uuidStr = (value as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: continue
                    val uuid = runCatching { UUID.fromString(uuidStr) }.getOrNull() ?: continue
                    bakedSlots[slot] = uuid
                }
            }

            val animations = buildList {
                (root["animations"] as? JsonArray)?.let { animArr ->
                    for (i in 0 until minOf(animArr.size, OutfitAppearanceSnapshot.MAX_SNAPSHOT_ANIMATIONS)) {
                        val uuidStr = (animArr[i] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: continue
                        runCatching { UUID.fromString(uuidStr) }.getOrNull()?.let(::add)
                    }
                }
            }

            val attachments = buildList {
                (root["attachments"] as? JsonArray)?.let { attArr ->
                    val count = minOf(attArr.size, OutfitAppearanceSnapshot.MAX_SNAPSHOT_ATTACHMENTS)
                    for (i in 0 until count) {
                        val o = attArr[i] as? JsonObject ?: continue
                        val localId = o.optLong("localId", 0L)
                        if (localId == 0L) continue
                        val parentId = o.optLong("parentId", 0L)
                        val fullId = o.optString("fullId", "").takeIf { it.isNotEmpty() }?.let {
                            runCatching { UUID.fromString(it) }.getOrNull()
                        }
                        val attachPt = o.optInt("attachPt", 0)
                        val attachItemId = o.optString("attachItemId", "").takeIf { it.isNotEmpty() }?.let {
                            runCatching { UUID.fromString(it) }.getOrNull()
                        }
                        val pos = decodeVec3(o["pos"] as? JsonArray, SnapshotVec3.ZERO)
                        val rot = decodeQuat(o["rot"] as? JsonArray)
                        val scale = decodeVec3(o["scale"] as? JsonArray, SnapshotVec3(0.5f, 0.5f, 0.5f))
                        val sculptId = o.optString("sculptId", "").takeIf { it.isNotEmpty() }?.let {
                            runCatching { UUID.fromString(it) }.getOrNull()
                        }
                        val sculptType = o.optInt("sculptType", 0)
                        val teBytes = decodeBase64(o.optString("te", ""))
                        val mats = buildList {
                            (o["mats"] as? JsonArray)?.let { matArr ->
                                for (mIdx in 0 until matArr.size) {
                                    val uuidStr = (matArr[mIdx] as? JsonPrimitive)
                                        ?.takeIf { it !is JsonNull }
                                        ?.content
                                        ?: continue
                                    runCatching { UUID.fromString(uuidStr) }.getOrNull()?.let(::add)
                                }
                            }
                        }
                        val matOverrides = (o["matOverrides"] as? JsonObject)?.let(::decodeMaterialOverrides) ?: emptyMap()
                        val primParams = (o["prim"] as? JsonObject)?.let(::decodePrimParams) ?: PrimParams()
                        val isAnimesh = o.optBoolean("animesh", false)
                        add(
                            SnapshotAttachment(
                                localId = localId,
                                parentId = parentId,
                                fullId = fullId,
                                attachmentPoint = attachPt,
                                attachItemId = attachItemId,
                                position = pos,
                                rotation = rot,
                                scale = scale,
                                sculptAssetId = sculptId,
                                sculptType = sculptType,
                                textureEntryBytes = teBytes,
                                materialIds = mats,
                                materialOverrides = matOverrides,
                                primParams = primParams,
                                isAnimesh = isAnimesh,
                            ),
                        )
                    }
                }
            }

            val legacyMaterials = (root["legacyMaterials"] as? JsonObject)
                ?.let(::decodeLegacyMaterials)
                ?: emptyMap()

            OutfitAppearanceSnapshot(
                schemaVersion = version,
                folderId = folderId,
                gridKey = gridKey,
                capturedAtMs = capturedAtMs,
                avatarId = avatarId,
                avatarScale = avatarScale,
                appearanceVersion = appearanceVersion,
                cofVersion = cofVersion,
                hoverHeight = hoverHeight,
                visualParams = visualParams,
                persistedVisualParams = persistedVisualParams,
                textureEntryBytes = textureEntryBytes,
                bakedSlotTextures = bakedSlots,
                animations = animations,
                attachments = attachments,
                legacyMaterials = legacyMaterials,
            )
        }.getOrNull()
    }

    private fun decodeBase64(raw: String): ByteArray {
        if (raw.isEmpty()) return ByteArray(0)
        return runCatching { Base64.Default.decode(raw) }.getOrElse { ByteArray(0) }
    }

    private fun encodeVec3(v: SnapshotVec3): List<Double> = listOf(
        v.x.toDouble(),
        v.y.toDouble(),
        v.z.toDouble(),
    )

    private fun decodeVec3(arr: JsonArray?, fallback: SnapshotVec3): SnapshotVec3 {
        if (arr == null || arr.size < 3) return fallback
        val x = arr.optDouble(0, fallback.x.toDouble()).toFloat()
        val y = arr.optDouble(1, fallback.y.toDouble()).toFloat()
        val z = arr.optDouble(2, fallback.z.toDouble()).toFloat()
        return SnapshotVec3(
            x = if (x.isFinite()) x else fallback.x,
            y = if (y.isFinite()) y else fallback.y,
            z = if (z.isFinite()) z else fallback.z,
        )
    }

    private fun encodeQuat(q: SnapshotQuat): List<Double> = listOf(
        q.x.toDouble(),
        q.y.toDouble(),
        q.z.toDouble(),
        q.w.toDouble(),
    )

    private fun decodeQuat(arr: JsonArray?): SnapshotQuat {
        if (arr == null || arr.size < 4) return SnapshotQuat.IDENTITY
        val x = arr.optDouble(0, 0.0).toFloat()
        val y = arr.optDouble(1, 0.0).toFloat()
        val z = arr.optDouble(2, 0.0).toFloat()
        val w = arr.optDouble(3, 1.0).toFloat()
        return SnapshotQuat(
            x = if (x.isFinite()) x else 0f,
            y = if (y.isFinite()) y else 0f,
            z = if (z.isFinite()) z else 0f,
            w = if (w.isFinite()) w else 1f,
        )
    }

    private fun encodePrimParams(p: PrimParams): PrimParamsDto = PrimParamsDto(
        pc = p.pathCurve,
        prc = p.profileCurve,
        pb = p.pathBegin.toDouble(),
        pe = p.pathEnd.toDouble(),
        psx = p.pathScaleX.toDouble(),
        psy = p.pathScaleY.toDouble(),
        sx = p.shearX.toDouble(),
        sy = p.shearY.toDouble(),
        tw = p.twist.toDouble(),
        twb = p.twistBegin.toDouble(),
        ro = p.radiusOffset.toDouble(),
        tx = p.taperX.toDouble(),
        ty = p.taperY.toDouble(),
        rev = p.revolutions.toDouble(),
        sk = p.skew.toDouble(),
        prb = p.profileBegin.toDouble(),
        pre = p.profileEnd.toDouble(),
        prh = p.profileHollow.toDouble(),
    )

    private fun decodePrimParams(o: JsonObject): PrimParams = PrimParams(
        pathCurve = o.optInt("pc", 0x10),
        profileCurve = o.optInt("prc", 1),
        pathBegin = o.optDouble("pb", 0.0).toFloat(),
        pathEnd = o.optDouble("pe", 1.0).toFloat(),
        pathScaleX = o.optDouble("psx", 1.0).toFloat(),
        pathScaleY = o.optDouble("psy", 1.0).toFloat(),
        shearX = o.optDouble("sx", 0.0).toFloat(),
        shearY = o.optDouble("sy", 0.0).toFloat(),
        twist = o.optDouble("tw", 0.0).toFloat(),
        twistBegin = o.optDouble("twb", 0.0).toFloat(),
        radiusOffset = o.optDouble("ro", 0.0).toFloat(),
        taperX = o.optDouble("tx", 0.0).toFloat(),
        taperY = o.optDouble("ty", 0.0).toFloat(),
        revolutions = o.optDouble("rev", 1.0).toFloat(),
        skew = o.optDouble("sk", 0.0).toFloat(),
        profileBegin = o.optDouble("prb", 0.0).toFloat(),
        profileEnd = o.optDouble("pre", 1.0).toFloat(),
        profileHollow = o.optDouble("prh", 0.0).toFloat(),
    )

    private fun encodeMaterialOverride(o: MaterialOverride): MaterialOverrideDto {
        fun encodeFloatArray(arr: FloatArray?, expectedSize: Int): List<Double>? {
            if (arr == null || arr.size < expectedSize) return null
            val out = ArrayList<Double>(expectedSize)
            for (i in 0 until expectedSize) {
                val v = arr[i]
                if (!v.isFinite()) return null
                val _ = out.add(v.toDouble())
            }
            return out
        }

        val encodedTransforms = o.transforms
            .entries
            .mapNotNull { (slot, xform) ->
                if (xform.isEmpty) {
                    null
                } else {
                    val dto = TextureTransformOverrideDto(
                        ou = xform.offsetU?.takeIf { it.isFinite() }?.toDouble(),
                        ov = xform.offsetV?.takeIf { it.isFinite() }?.toDouble(),
                        su = xform.scaleU?.takeIf { it.isFinite() }?.toDouble(),
                        sv = xform.scaleV?.takeIf { it.isFinite() }?.toDouble(),
                        r = xform.rotation?.takeIf { it.isFinite() }?.toDouble(),
                    )
                    if (dto.ou == null && dto.ov == null && dto.su == null && dto.sv == null && dto.r == null) {
                        null
                    } else {
                        slot.name to dto
                    }
                }
            }
            .associateTo(LinkedHashMap()) { it }
            .takeIf { it.isNotEmpty() }

        return MaterialOverrideDto(
            bc = encodeFloatArray(o.baseColor, 4),
            ec = encodeFloatArray(o.emissive, 3),
            mf = o.metallicFactor?.takeIf { it.isFinite() }?.toDouble(),
            rf = o.roughnessFactor?.takeIf { it.isFinite() }?.toDouble(),
            am = o.alphaMode?.name,
            ac = o.alphaCutoff?.takeIf { it.isFinite() }?.toDouble(),
            ds = o.doubleSided,
            tex = o.textures.takeIf { it.isNotEmpty() }?.map { it?.toString() },
            ti = encodedTransforms,
            ior = o.ior?.takeIf { it.isFinite() }?.toDouble(),
            sf = o.specularFactor?.takeIf { it.isFinite() }?.toDouble(),
            sc = encodeFloatArray(o.specularColorFactor, 3),
        )
    }

    private fun decodeMaterialOverrides(obj: JsonObject): Map<Int, MaterialOverride> {
        if (obj.isEmpty()) return emptyMap()
        val result = LinkedHashMap<Int, MaterialOverride>(obj.size)
        for ((key, value) in obj) {
            val faceIdx = key.toIntOrNull()?.takeIf { it >= 0 } ?: continue
            val ovObj = value as? JsonObject ?: continue
            result[faceIdx] = decodeMaterialOverride(ovObj)
        }
        return result
    }

    private fun decodeMaterialOverride(o: JsonObject): MaterialOverride {
        fun decodeFloatArray(key: String, expectedSize: Int): FloatArray? {
            val arr = o[key] as? JsonArray ?: return null
            if (arr.size < expectedSize) return null
            val out = FloatArray(expectedSize)
            for (i in 0 until expectedSize) {
                val d = (arr[i] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull ?: return null
                val f = d.toFloat()
                if (!f.isFinite()) return null
                out[i] = f
            }
            return out
        }

        val alphaMode = (o["am"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { prim ->
            if (prim.isString) {
                when (prim.content) {
                    "OPAQUE" -> AlphaMode.OPAQUE
                    "BLEND" -> AlphaMode.BLEND
                    "MASK" -> AlphaMode.MASK
                    else -> null
                }
            } else {
                when (prim.intOrNull) {
                    0 -> AlphaMode.OPAQUE
                    1 -> AlphaMode.BLEND
                    2 -> AlphaMode.MASK
                    else -> null
                }
            }
        }

        val textures = (o["tex"] as? JsonArray)?.let { texArr ->
            List(texArr.size) { idx ->
                val el = texArr[idx] as? JsonPrimitive
                if (el == null || el is JsonNull || !el.isString) {
                    null
                } else {
                    runCatching { UUID.fromString(el.content) }.getOrNull()
                }
            }
        } ?: emptyList()

        val transforms = LinkedHashMap<TextureSlot, TextureTransformOverride>()
        (o["ti"] as? JsonObject)?.let { tiObj ->
            for ((slotName, value) in tiObj) {
                val slot = runCatching { TextureSlot.valueOf(slotName) }.getOrNull() ?: continue
                val xObj = value as? JsonObject ?: continue
                val xform = TextureTransformOverride(
                    offsetU = xObj.optNullableFloat("ou"),
                    offsetV = xObj.optNullableFloat("ov"),
                    scaleU = xObj.optNullableFloat("su"),
                    scaleV = xObj.optNullableFloat("sv"),
                    rotation = xObj.optNullableFloat("r"),
                )
                if (!xform.isEmpty) {
                    transforms[slot] = xform
                }
            }
        }

        return MaterialOverride(
            baseColor = decodeFloatArray("bc", 4),
            emissive = decodeFloatArray("ec", 3),
            metallicFactor = o.optNullableFloat("mf"),
            roughnessFactor = o.optNullableFloat("rf"),
            alphaMode = alphaMode,
            alphaCutoff = o.optNullableFloat("ac"),
            doubleSided = o.optNullableBoolean("ds"),
            textures = textures,
            transforms = transforms,
            ior = o.optNullableFloat("ior"),
            specularFactor = o.optNullableFloat("sf"),
            specularColorFactor = decodeFloatArray("sc", 3),
        )
    }

    private fun encodeLegacyTransform(t: TextureTransform): LegacyTextureTransformDto? {
        if (t == TextureTransform()) return null
        return LegacyTextureTransformDto(
            ou = t.offsetU.takeIf { it.isFinite() && it != 0f }?.toDouble(),
            ov = t.offsetV.takeIf { it.isFinite() && it != 0f }?.toDouble(),
            su = t.scaleU.takeIf { it.isFinite() && it != 1f }?.toDouble(),
            sv = t.scaleV.takeIf { it.isFinite() && it != 1f }?.toDouble(),
            r = t.rotation.takeIf { it.isFinite() && it != 0f }?.toDouble(),
        )
    }

    private fun decodeLegacyTransform(o: JsonObject?): TextureTransform {
        if (o == null) return TextureTransform()
        return TextureTransform(
            offsetU = o.optNullableFloat("ou") ?: 0f,
            offsetV = o.optNullableFloat("ov") ?: 0f,
            scaleU = o.optNullableFloat("su") ?: 1f,
            scaleV = o.optNullableFloat("sv") ?: 1f,
            rotation = o.optNullableFloat("r") ?: 0f,
        )
    }

    private fun encodeLegacyMaterial(m: LegacyMaterial): LegacyMaterialDto {
        val r = m.specColorR.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val g = m.specColorG.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val b = m.specColorB.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val a = m.specColorA.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        val specColor = if (r == 1f && g == 1f && b == 1f && a == 1f) {
            null
        } else {
            listOf(r.toDouble(), g.toDouble(), b.toDouble(), a.toDouble())
        }
        val cutoff = m.alphaMaskCutoff.coerceIn(0, 255)
        val specExp = m.specExp.coerceIn(0, 255)
        val envIntensity = m.envIntensity.coerceIn(0, 255)
        val normMap = m.normMap?.takeUnless { it == FaceAppearance.NULL_ID }
        val specMap = m.specMap?.takeUnless { it == FaceAppearance.NULL_ID }
        return LegacyMaterialDto(
            am = m.diffuseAlphaMode.name,
            ac = cutoff.takeIf { it != 0 },
            nm = normMap?.toString(),
            nt = encodeLegacyTransform(m.normTransform),
            sm = specMap?.toString(),
            st = encodeLegacyTransform(m.specTransform),
            sc = specColor,
            se = specExp.takeIf { it != LegacyMaterial.DEFAULT_SPEC_EXP },
            ei = envIntensity.takeIf { it != LegacyMaterial.DEFAULT_ENV_INTENSITY },
        )
    }

    private fun decodeLegacyMaterials(obj: JsonObject): Map<UUID, LegacyMaterial> {
        if (obj.isEmpty()) return emptyMap()
        val result = LinkedHashMap<UUID, LegacyMaterial>(
            minOf(obj.size, OutfitAppearanceSnapshot.MAX_SNAPSHOT_LEGACY_MATERIALS),
        )
        for ((key, value) in obj) {
            if (result.size >= OutfitAppearanceSnapshot.MAX_SNAPSHOT_LEGACY_MATERIALS) break
            val id = runCatching { UUID.fromString(key) }.getOrNull() ?: continue
            if (id == FaceAppearance.NULL_ID) continue
            val matObj = value as? JsonObject ?: continue
            result[id] = decodeLegacyMaterial(matObj)
        }
        return result
    }

    private fun decodeLegacyMaterial(o: JsonObject): LegacyMaterial {
        val alphaMode = (o["am"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { prim ->
            if (prim.isString) {
                LegacyAlphaMode.fromLlsd(prim.content)
            } else {
                prim.intOrNull?.let(LegacyAlphaMode::fromWire)
            }
        } ?: LegacyAlphaMode.BLEND
        val cutoff = o.optInt("ac", 0).coerceIn(0, 255)
        val normMap = o.optString("nm", "")
            .takeIf { it.isNotEmpty() }
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?.takeUnless { it == FaceAppearance.NULL_ID }
        val normTransform = decodeLegacyTransform(o["nt"] as? JsonObject)
        val specMap = o.optString("sm", "")
            .takeIf { it.isNotEmpty() }
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?.takeUnless { it == FaceAppearance.NULL_ID }
        val specTransform = decodeLegacyTransform(o["st"] as? JsonObject)
        val scArr = o["sc"] as? JsonArray
        val specColorR = if (scArr != null && scArr.size >= 4) {
            scArr.optDouble(0, 1.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        } else {
            1f
        }
        val specColorG = if (scArr != null && scArr.size >= 4) {
            scArr.optDouble(1, 1.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        } else {
            1f
        }
        val specColorB = if (scArr != null && scArr.size >= 4) {
            scArr.optDouble(2, 1.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        } else {
            1f
        }
        val specColorA = if (scArr != null && scArr.size >= 4) {
            scArr.optDouble(3, 1.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
        } else {
            1f
        }
        val specExp = o.optInt("se", LegacyMaterial.DEFAULT_SPEC_EXP).coerceIn(0, 255)
        val envIntensity = o.optInt("ei", LegacyMaterial.DEFAULT_ENV_INTENSITY).coerceIn(0, 255)
        return LegacyMaterial(
            diffuseAlphaMode = alphaMode,
            alphaMaskCutoff = cutoff,
            normMap = normMap,
            normTransform = normTransform,
            specMap = specMap,
            specTransform = specTransform,
            specColorR = specColorR,
            specColorG = specColorG,
            specColorB = specColorB,
            specColorA = specColorA,
            specExp = specExp,
            envIntensity = envIntensity,
        )
    }

    private fun JsonArray.optDouble(index: Int, default: Double): Double = (this[index] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull ?: default

    private fun JsonObject.optInt(key: String, default: Int): Int = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull ?: default

    private fun JsonObject.optLong(key: String, default: Long): Long = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull ?: default

    private fun JsonObject.optDouble(key: String, default: Double): Double = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull ?: default

    private fun JsonObject.optNullableFloat(key: String): Float? = (this[key] as? JsonPrimitive)
        ?.takeIf { it !is JsonNull }
        ?.doubleOrNull
        ?.toFloat()
        ?.takeIf { it.isFinite() }

    private fun JsonObject.optBoolean(key: String, default: Boolean): Boolean = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull ?: default

    private fun JsonObject.optNullableBoolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull

    private fun JsonObject.optString(key: String, default: String): String = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: default

    private fun JsonObject.reqString(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
}
