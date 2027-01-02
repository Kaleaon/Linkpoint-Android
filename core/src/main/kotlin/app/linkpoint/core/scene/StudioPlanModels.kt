package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import java.util.UUID

/** Physics and rendering flags applied to a rezzed prim via `ObjectFlagUpdate`. */
data class StudioPlanFlags(
    val usePhysics: Boolean = false,
    val isTemporary: Boolean = false,
    val isPhantom: Boolean = false,
    val castShadows: Boolean = false,
) {
    fun toUpdateFlags(): Long {
        var flags = 0L
        if (usePhysics) flags = flags or FLAG_USE_PHYSICS
        if (isTemporary) flags = flags or FLAG_TEMPORARY
        if (isPhantom) flags = flags or FLAG_PHANTOM
        if (castShadows) flags = flags or FLAG_CAST_SHADOWS
        return flags
    }

    companion object {
        const val FLAG_USE_PHYSICS: Long = 0x00000001L
        const val FLAG_TEMPORARY: Long = 0x00000010L
        const val FLAG_PHANTOM: Long = 0x00000400L
        const val FLAG_CAST_SHADOWS: Long = 0x00800000L

        fun fromUpdateFlags(updateFlags: Long): StudioPlanFlags = StudioPlanFlags(
            usePhysics = (updateFlags and FLAG_USE_PHYSICS) != 0L,
            isTemporary = (updateFlags and FLAG_TEMPORARY) != 0L,
            isPhantom = (updateFlags and FLAG_PHANTOM) != 0L,
            castShadows = (updateFlags and FLAG_CAST_SHADOWS) != 0L,
        )
    }
}

/** Embedded local texture payload inside a legacy JSON `.pfs` studio plan. */
data class StudioPlanLocalTexture(
    val localTextureId: UUID,
    val name: String,
    val imageBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is StudioPlanLocalTexture &&
        localTextureId == other.localTextureId &&
        name == other.name &&
        imageBytes.contentEquals(other.imageBytes)

    override fun hashCode(): Int {
        var result = localTextureId.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + imageBytes.contentHashCode()
        return result
    }
}

/** Single prim definition inside a legacy JSON `.pfs` studio plan. */
data class StudioPlanPrim(
    val name: String = "Object",
    val description: String = "",
    val preset: PrimPreset = PrimPreset.BOX,
    val params: PrimParams = PrimParams(),
    val positionOffset: Vec3 = Vec3.ZERO,
    val rotation: Quat = Quat.IDENTITY,
    val scale: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    val flags: StudioPlanFlags = StudioPlanFlags(),
    val light: LightParams? = null,
    val lightImage: LightImageParams? = null,
    val flexible: FlexibleParams? = null,
    val textures: TextureEntry? = null,
    val sculpt: SculptInfo? = null,
    val physicsData: ObjectPhysicsData? = null,
    val materialIds: List<UUID> = emptyList(),
)

/** Legacy JSON `.pfs` studio plan model retained for read-only backward compatibility. */
data class StudioPlan(
    val name: String,
    val prims: List<StudioPlanPrim>,
    val rootIndex: Int = 0,
    val localTextures: List<StudioPlanLocalTexture> = emptyList(),
) {
    /** Distinct synthetic local texture UUIDs referenced across all prim faces and spotlights. */
    fun referencedLocalTextureIds(): List<UUID> {
        val seen = LinkedHashSet<UUID>()
        for (prim in prims) {
            prim.textures?.let { te ->
                if (LocalTextureRegistry.isLocalTextureId(te.default.textureId)) {
                    val _ = seen.add(te.default.textureId)
                }
                for (faceIdx in te.explicitFaces) {
                    val faceTex = te.face(faceIdx).textureId
                    if (LocalTextureRegistry.isLocalTextureId(faceTex)) {
                        val _ = seen.add(faceTex)
                    }
                }
            }
            prim.lightImage?.texture?.let { spotlightTex ->
                if (LocalTextureRegistry.isLocalTextureId(spotlightTex)) {
                    val _ = seen.add(spotlightTex)
                }
            }
        }
        return seen.toList()
    }

    /** Convert this legacy [StudioPlan] into the unified [PrimforgeProject] model. */
    fun toPrimforgeProject(): PrimforgeProject {
        val effectiveRoot = if (prims.isEmpty()) 0 else rootIndex.coerceIn(0, prims.lastIndex)
        val rootLocalId = (effectiveRoot + 1).toLong()
        val rootPrim = prims.getOrNull(effectiveRoot)
        val rootPos = rootPrim?.positionOffset ?: Vec3.ZERO
        val rootRot = rootPrim?.rotation?.normalized() ?: Quat.IDENTITY
        val invRootRot = rootRot.inverse().normalized()
        val convertedPrims = prims.mapIndexed { idx, prim ->
            val localId = (idx + 1).toLong()
            val isChild = prims.size > 1 && idx != effectiveRoot
            val localPos = if (isChild) {
                invRootRot.rotate(prim.positionOffset - rootPos)
            } else {
                prim.positionOffset
            }
            val localRot = if (isChild) {
                (invRootRot * prim.rotation.normalized()).normalized()
            } else {
                prim.rotation.normalized()
            }
            val effectiveParams = if (prim.params == PrimParams() && prim.preset != PrimPreset.BOX) {
                prim.params.copy(
                    pathCurve = prim.preset.pathCurve,
                    profileCurve = prim.preset.profileCurve,
                )
            } else {
                prim.params
            }
            val inspectInfo = prim.description.takeIf { it.isNotBlank() }?.let { desc ->
                ObjectPropertiesInfo(
                    objectId = UUID(0L, localId),
                    name = prim.name.take(63),
                    description = desc.take(127),
                )
            }
            LocalScenePrim(
                localId = localId,
                name = prim.name.take(63),
                x = localPos.x,
                y = localPos.y,
                z = localPos.z,
                sx = prim.scale.x,
                sy = prim.scale.y,
                sz = prim.scale.z,
                parentId = if (isChild) rootLocalId else 0L,
                linkOrder = idx,
                rotation = localRot,
                params = effectiveParams,
                textures = prim.textures,
                materialIds = prim.materialIds,
                light = prim.light,
                lightImage = prim.lightImage,
                flexible = prim.flexible,
                physicsData = prim.physicsData,
                sculpt = prim.sculpt,
                updateFlags = prim.flags.toUpdateFlags(),
                inspectInfo = inspectInfo,
            )
        }
        val bundledAssets = LinkedHashMap<UUID, PfsBundledAsset>(localTextures.size)
        for (tex in localTextures) {
            bundledAssets[tex.localTextureId] = PfsBundledAsset(
                id = tex.localTextureId,
                extension = "png",
                bytes = tex.imageBytes,
                kind = PfsAssetKind.TEXTURE,
            )
        }
        val deterministicId = UUID.nameUUIDFromBytes(
            "legacy-studio-plan:$name:${prims.size}".toByteArray(Charsets.UTF_8),
        ).toString()
        return PrimforgeProject(
            manifest = PfsManifest(
                projectId = deterministicId,
                projectName = name,
            ),
            regionName = name,
            prims = convertedPrims,
            assets = bundledAssets,
        )
    }
}

/** Index of the linkset root prim within [PrimforgeProject.prims]. */
fun PrimforgeProject.rootPrimIndex(): Int {
    if (prims.isEmpty()) return 0
    val explicitRoot = prims.indexOfFirst { it.parentId == 0L }
    return if (explicitRoot >= 0) explicitRoot else 0
}

/** Infer the closest [PrimPreset] matching [params]'s path/profile curves. */
fun inferPrimPreset(params: PrimParams): PrimPreset {
    val profile = params.profileCurve and 0x0F
    return PrimPreset.entries.firstOrNull {
        it.pathCurve == params.pathCurve && it.profileCurve == profile
    } ?: PrimPreset.BOX
}

/** Fee quote summary for bundled/local textures and glTF PBR materials referenced by a project. */
data class StudioPlanTextureQuoteSummary(
    val quotesByLocalId: Map<UUID, AssetUploadQuote>,
    val totalUploadPrice: Int,
    val missingPayloadIds: List<UUID>,
    val materialQuotesByLocalId: Map<UUID, AssetUploadQuote> = emptyMap(),
    val missingMaterialPayloadIds: List<UUID> = emptyList(),
)

/** Per-prim reconciliation classification computed before executing a sync run. */
enum class StudioBuildReconcileActionKind {
    REZ_NEW,
    UPDATE_IN_PLACE,
    SKIP_UNCHANGED,
    CONFLICT_REMOTE_DRIFT,
}

/** Single prim's deterministic reconciliation action. */
data class StudioBuildReconcileItem(
    val prim: LocalScenePrim,
    val kind: StudioBuildReconcileActionKind,
    val existingFullId: UUID? = null,
    val existingLocalId: Long? = null,
    val targetPosition: Vec3,
    val targetRotation: Quat = prim.rotation.normalized(),
    val projectPropertyHash: String,
    val livePropertyHash: String? = null,
    val requiresReplacement: Boolean = false,
)

/** Persisted manifest prim that was removed from the `.pfs` project since the last sync. */
data class StudioBuildRemovedPrimItem(
    val localPrimId: Long,
    val manifestRecord: StudioBuildSyncPrimRecord,
    val existingFullId: UUID? = null,
    val existingLocalId: Long? = null,
    val liveParentId: Long = 0L,
    val isLiveInScene: Boolean = false,
)

/** Deterministic reconciliation diff between a `.pfs` [PrimforgeProject], manifest, and live [SceneStore]. */
data class StudioBuildReconcilePlan(
    val projectId: String,
    val regionId: String,
    val anchorPosition: Vec3,
    val items: List<StudioBuildReconcileItem>,
    val removedItems: List<StudioBuildRemovedPrimItem> = emptyList(),
) {
    val newCount: Int get() = items.count { it.kind == StudioBuildReconcileActionKind.REZ_NEW }
    val updateCount: Int get() = items.count { it.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE }
    val unchangedCount: Int get() = items.count { it.kind == StudioBuildReconcileActionKind.SKIP_UNCHANGED }
    val conflictCount: Int get() = items.count { it.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT }
    val removedCount: Int get() = removedItems.size
    val liveRemovedCount: Int get() = removedItems.count { it.isLiveInScene }
    val hasConflicts: Boolean get() = conflictCount > 0
    val hasRemovals: Boolean get() = removedItems.isNotEmpty()
    val primsToRezCount: Int
        get() = items.count { it.kind == StudioBuildReconcileActionKind.REZ_NEW || it.requiresReplacement }
    val conflictedItems: List<StudioBuildReconcileItem>
        get() = items.filter { it.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT }
}

/** Typed reasons why streaming a `.pfs` project was interrupted by a disconnect. */
sealed interface StudioPlanRezInterruptionReason {
    data class DisconnectedBeforeTextureUpload(val textureIndex: Int, val totalTextures: Int) : StudioPlanRezInterruptionReason
    data class DisconnectedBeforeMaterialUpload(val materialIndex: Int, val totalMaterials: Int) : StudioPlanRezInterruptionReason
    data class DisconnectedAfterRezzingPrims(val rezzedCount: Int, val totalPrims: Int) : StudioPlanRezInterruptionReason
    data class DisconnectedAwaitingObjectUpdate(val primName: String) : StudioPlanRezInterruptionReason
    data class DisconnectedAfterRezzingPrim(val primName: String) : StudioPlanRezInterruptionReason
    data class DisconnectedBeforeLinking(val rezzedCount: Int) : StudioPlanRezInterruptionReason
    data object ConnectionLost : StudioPlanRezInterruptionReason
}

/** Typed reasons why streaming a `.pfs` project failed while connected. */
sealed interface StudioPlanRezFailureReason {
    /**
     * Bundled-asset upload was requested but referenced texture/material payloads could not be
     * resolved. Rez fails closed before any upload fee or prim, rather than silently dropping
     * the missing assets and rezzing sanitized faces. Turning upload off remains the explicit
     * opt-out that rezzes with sanitized (NIL/original) faces.
     */
    data class MissingBundledAssetPayload(
        val missingTextureIds: List<UUID>,
        val missingMaterialIds: List<UUID>,
    ) : StudioPlanRezFailureReason

    data class RezBlockedBySession(val primName: String) : StudioPlanRezFailureReason
    data class ObjectUpdateTimedOut(val primName: String) : StudioPlanRezFailureReason
    data object UnexpectedError : StudioPlanRezFailureReason
}

/**
 * Identity and provenance token of a [StudioBuildSyncManifest] persisted during a rez run,
 * allowing the originating caller to resume the same session with
 * [StudioBuildManifestProvenance.VerifiedToken] without weakening untrusted external import
 * isolation.
 */
data class StudioPlanPersistedManifestRef(
    val projectId: String,
    val provenanceToken: String,
) {
    override fun toString(): String = "StudioPlanPersistedManifestRef(projectId=$projectId, provenanceToken=<redacted>)"
}

/** Terminal outcome of running [StudioPlanRezCoordinator.rezOrReconcileProject] or [StudioPlanRezCoordinator.rezPlan]. */
sealed interface StudioPlanRezOutcome {
    /** Persisted manifest identity and provenance token when a manifest snapshot exists on disk. */
    val persistedManifest: StudioPlanPersistedManifestRef?
        get() = null

    data class Completed(
        val rezzedCount: Int,
        val linked: Boolean,
        val uploadedTexturesCount: Int,
        val localIds: List<Long>,
        val updatedCount: Int = 0,
        val skippedCount: Int = 0,
        val uploadedMaterialsCount: Int = 0,
        val deletedCount: Int = 0,
        val untrackedCount: Int = 0,
        val unconfirmedDelinkCount: Int = 0,
        val unconfirmedLinksetCount: Int = 0,
        val skippedLinksetCount: Int = 0,
        val failedMaterialPrimCount: Int = 0,
        val failedMediaPrimCount: Int = 0,
        val skippedFlagFinalizationCount: Int = 0,
        override val persistedManifest: StudioPlanPersistedManifestRef? = null,
    ) : StudioPlanRezOutcome {
        val hasLinksetWarnings: Boolean
            get() = unconfirmedDelinkCount > 0 || unconfirmedLinksetCount > 0 || skippedLinksetCount > 0

        val hasMaterialOrMediaWarnings: Boolean
            get() = failedMaterialPrimCount > 0 || failedMediaPrimCount > 0

        val hasFlagFinalizationWarnings: Boolean
            get() = skippedFlagFinalizationCount > 0

        val hasWarnings: Boolean
            get() = hasLinksetWarnings || hasMaterialOrMediaWarnings || hasFlagFinalizationWarnings
    }

    data class ConflictDetected(
        val conflicts: List<StudioBuildReconcileItem>,
        val pendingNewCount: Int,
        val pendingUpdateCount: Int,
        val unchangedCount: Int,
    ) : StudioPlanRezOutcome

    data class Cancelled(
        val rezzedCount: Int,
        val localIds: List<Long>,
        override val persistedManifest: StudioPlanPersistedManifestRef? = null,
    ) : StudioPlanRezOutcome

    data class Interrupted(
        val rezzedCount: Int,
        val localIds: List<Long>,
        val interruptionReason: StudioPlanRezInterruptionReason,
        val cause: Throwable? = null,
        override val persistedManifest: StudioPlanPersistedManifestRef? = null,
    ) : StudioPlanRezOutcome

    data class Blocked(
        val preflight: StudioPlanPreflightResult,
    ) : StudioPlanRezOutcome

    data class Failed(
        val rezzedCount: Int,
        val localIds: List<Long>,
        val failureReason: StudioPlanRezFailureReason,
        val cause: Throwable? = null,
        override val persistedManifest: StudioPlanPersistedManifestRef? = null,
    ) : StudioPlanRezOutcome
}
