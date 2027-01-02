package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelGroupPowers
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PrimforgeProject
import java.util.UUID

/** Categories of `.pfs` prim properties that SL/OpenSim wire messages or the target region cannot apply. */
enum class StudioPlanCompatibilityWarningKind {
    HOVER_TEXT,
    PARTICLES,
    TEXTURE_ANIMATION,
    SCULPT_ASSET,
    STAGED_CONTENTS,
    MISSING_MODIFY_MATERIAL_PARAMS_CAPABILITY,
    MISSING_RENDER_MATERIALS_CAPABILITY,
    MISSING_OBJECT_MEDIA_CAPABILITY,
    FOLIAGE_UNSUPPORTED_PROPERTIES,
}

/** Deterministic preflight compatibility warning for one non-wire-editable `.pfs` property class. */
data class StudioPlanCompatibilityWarning(
    val kind: StudioPlanCompatibilityWarningKind,
    val affectedPrimCount: Int,
    val affectedPrimNames: List<String>,
)

/** Deterministic preflight compatibility summary computed before rezzing a [PrimforgeProject]. */
data class StudioPlanCompatibilitySummary(
    val warnings: List<StudioPlanCompatibilityWarning> = emptyList(),
) {
    val hasWarnings: Boolean get() = warnings.isNotEmpty()
}

/**
 * Compute a deterministic preflight compatibility summary identifying `.pfs` prim properties
 * that Second Life or OpenSimulator wire messages cannot apply directly without LSL scripts
 * (hover text, particle systems, texture animations), dedicated uploads (mesh, local, bundled,
 * or unresolved sculpt assets; staged task inventory), or region capabilities that the target
 * simulator does not advertise.
 */
fun evaluateProjectCompatibility(
    project: PrimforgeProject,
    hasModifyMaterialParamsCapability: Boolean = true,
    hasRenderMaterialsCapability: Boolean = true,
    hasObjectMediaCapability: Boolean = true,
    promotedTextureIds: Set<UUID> = emptySet(),
): StudioPlanCompatibilitySummary {
    val hoverTextPrims = ArrayList<String>()
    val particlePrims = ArrayList<String>()
    val textureAnimPrims = ArrayList<String>()
    val sculptPrims = ArrayList<String>()
    val stagedContentsPrims = ArrayList<String>()
    val missingPbrCapPrims = ArrayList<String>()
    val missingLegacyMatCapPrims = ArrayList<String>()
    val missingMediaCapPrims = ArrayList<String>()
    val foliageUnsupportedPrims = ArrayList<String>()

    val linkedParentIds = HashSet<Long>()
    for (prim in project.prims) {
        if (prim.parentId != 0L) {
            val _ = linkedParentIds.add(prim.parentId)
        }
    }

    for (prim in project.prims) {
        val label = prim.name.ifBlank { "Prim #${prim.localId}" }
        if (PCode.isFoliage(prim.pcode) && hasUnsupportedFoliageProperties(prim, linkedParentIds)) {
            val _ = foliageUnsupportedPrims.add(label)
        }
        if (!prim.text.isNullOrBlank()) {
            val _ = hoverTextPrims.add(label)
        }
        if (prim.particles != null) {
            val _ = particlePrims.add(label)
        }
        if (prim.textureAnim != null) {
            val _ = textureAnimPrims.add(label)
        }
        val sculpt = prim.sculpt
        if (sculpt != null && !isWireSyncableStudioSculpt(sculpt, project, promotedTextureIds)) {
            val _ = sculptPrims.add(label)
        }
        if (prim.taskInventory.isNotEmpty()) {
            val _ = stagedContentsPrims.add(label)
        }
        if (!hasModifyMaterialParamsCapability &&
            (prim.faceMaterialOverrides.isNotEmpty() || prim.materialIds.any { it != Llsd.NIL_UUID })
        ) {
            val _ = missingPbrCapPrims.add(label)
        }
        if (!hasRenderMaterialsCapability && prim.faceLegacyMaterials.isNotEmpty()) {
            val _ = missingLegacyMatCapPrims.add(label)
        }
        if (!hasObjectMediaCapability && prim.mediaEntries.any { it != null }) {
            val _ = missingMediaCapPrims.add(label)
        }
    }

    val warnings = ArrayList<StudioPlanCompatibilityWarning>()
    if (hoverTextPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.HOVER_TEXT,
            affectedPrimCount = hoverTextPrims.size,
            affectedPrimNames = hoverTextPrims,
        )
    }
    if (particlePrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.PARTICLES,
            affectedPrimCount = particlePrims.size,
            affectedPrimNames = particlePrims,
        )
    }
    if (textureAnimPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.TEXTURE_ANIMATION,
            affectedPrimCount = textureAnimPrims.size,
            affectedPrimNames = textureAnimPrims,
        )
    }
    if (sculptPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.SCULPT_ASSET,
            affectedPrimCount = sculptPrims.size,
            affectedPrimNames = sculptPrims,
        )
    }
    if (stagedContentsPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.STAGED_CONTENTS,
            affectedPrimCount = stagedContentsPrims.size,
            affectedPrimNames = stagedContentsPrims,
        )
    }
    if (missingPbrCapPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.MISSING_MODIFY_MATERIAL_PARAMS_CAPABILITY,
            affectedPrimCount = missingPbrCapPrims.size,
            affectedPrimNames = missingPbrCapPrims,
        )
    }
    if (missingLegacyMatCapPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.MISSING_RENDER_MATERIALS_CAPABILITY,
            affectedPrimCount = missingLegacyMatCapPrims.size,
            affectedPrimNames = missingLegacyMatCapPrims,
        )
    }
    if (missingMediaCapPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.MISSING_OBJECT_MEDIA_CAPABILITY,
            affectedPrimCount = missingMediaCapPrims.size,
            affectedPrimNames = missingMediaCapPrims,
        )
    }
    if (foliageUnsupportedPrims.isNotEmpty()) {
        warnings += StudioPlanCompatibilityWarning(
            kind = StudioPlanCompatibilityWarningKind.FOLIAGE_UNSUPPORTED_PROPERTIES,
            affectedPrimCount = foliageUnsupportedPrims.size,
            affectedPrimNames = foliageUnsupportedPrims,
        )
    }
    return StudioPlanCompatibilitySummary(warnings = warnings)
}

private fun hasUnsupportedFoliageProperties(
    prim: LocalScenePrim,
    linkedParentIds: Set<Long>,
): Boolean {
    if (prim.parentId != 0L || prim.localId in linkedParentIds) return true
    if (prim.params != DEFAULT_FOLIAGE_PRIM_PARAMS) return true
    if (prim.sculpt != null) return true
    if (prim.light != null || prim.lightImage != null) return true
    if (prim.flexible != null) return true
    if (prim.physicsData != null && prim.physicsData != ObjectPhysicsData.DEFAULT) return true
    if (prim.reflectionProbe != null) return true
    if (prim.isAnimesh) return true
    if ((prim.physicalMaterial and PhysicalMaterial.MASK) != PhysicalMaterial.WOOD) return true
    if (prim.clickAction != ClickAction.TOUCH) return true
    if (prim.materialIds.any { it != Llsd.NIL_UUID }) return true
    if (prim.faceMaterialOverrides.isNotEmpty() || prim.faceLegacyMaterials.isNotEmpty()) return true
    if (prim.mediaEntries.any { it != null }) return true
    val flags = StudioPlanFlags.fromUpdateFlags(prim.updateFlags)
    if (flags.usePhysics || flags.isTemporary || flags.isPhantom || flags.castShadows) return true
    val textures = prim.textures
    if (textures != null && hasCustomFoliageTextures(textures)) return true
    return false
}

private fun hasCustomFoliageTextures(textures: TextureEntry): Boolean {
    if (textures.explicitFaces.isNotEmpty()) return true
    val defaultFace = textures.default
    if (defaultFace.hasTexture) return true
    if (defaultFace.glow != 0f || defaultFace.fullbright) return true
    val c = defaultFace.color
    val isDefaultWhite = c.size >= 4 &&
        c[0] == 1f &&
        c[1] == 1f &&
        c[2] == 1f &&
        c[3] == 1f
    return !isDefaultWhite
}

private val DEFAULT_FOLIAGE_PRIM_PARAMS = PrimParams()

/** Reasons why a `.pfs` studio plan cannot be rezzed in the current parcel right now. */
sealed interface StudioPlanPreflightBlocker {
    data object NotConnected : StudioPlanPreflightBlocker

    /**
     * No rez anchor could be resolved (no explicit override, no persisted manifest
     * anchor, and no live agent position). Rez fails closed instead of fabricating
     * a region-centre anchor, which is wrong on non-256m regions and silently
     * rezzes away from the user.
     */
    data object AnchorUnavailable : StudioPlanPreflightBlocker
    data object RlvaRezRestricted : StudioPlanPreflightBlocker
    data object RlvaEditRestricted : StudioPlanPreflightBlocker
    data object EmptyPlan : StudioPlanPreflightBlocker
    data object ParcelUnavailable : StudioPlanPreflightBlocker
    data object ParcelCreateDenied : StudioPlanPreflightBlocker
    data class InsufficientPrimCapacity(val required: Int, val available: Int) : StudioPlanPreflightBlocker
    data class LinksetLimitExceeded(
        val primCount: Int,
        val maxPrims: Int = LinksetRules.MAX_LINKSET_PRIMS,
    ) : StudioPlanPreflightBlocker
    data class LinksetDistanceExceeded(
        val maxDistanceMeters: Float,
        val maxAllowedMeters: Float = LinksetRules.MAX_LINK_DISTANCE_METERS,
    ) : StudioPlanPreflightBlocker
    data class InPlaceUpdateApprovalRequired(val updateCount: Int) : StudioPlanPreflightBlocker
    data class UploadFeeQuoteRequired(val unquotedAssetCount: Int) : StudioPlanPreflightBlocker
    data class UploadFeeApprovalRequired(
        val quotedUploadFeeLinden: Int,
        val approvedUploadFeeLinden: Int?,
    ) : StudioPlanPreflightBlocker
}

/** Result of evaluating parcel permissions, prim capacity, wire compatibility, and advisory Land Impact before rezzing. */
data class StudioPlanPreflightResult(
    val parcelName: String?,
    val canCreateObjects: Boolean,
    val remainingPrims: Int?,
    val requiredPrims: Int,
    val blockers: List<StudioPlanPreflightBlocker>,
    val compatibility: StudioPlanCompatibilitySummary = StudioPlanCompatibilitySummary(),
    val advisoryLandImpact: AdvisoryLandImpactEstimate = AdvisoryLandImpactEstimate.EMPTY,
    val offlineBudgetEvaluation: ParcelBudgetEvaluation? = null,
    val deltaAdvisoryLandImpact: Int = advisoryLandImpact.landImpact,
) {
    val canRez: Boolean get() = blockers.isEmpty()

    /** True when connected remaining parcel capacity is known and net required advisory Land Impact exceeds it. */
    val exceedsConnectedRemainingCapacity: Boolean
        get() = remainingPrims != null && deltaAdvisoryLandImpact > remainingPrims

    /** True when either connected remaining capacity or the optional offline target budget is exceeded. */
    val hasAdvisoryLandImpactWarning: Boolean
        get() = exceedsConnectedRemainingCapacity || offlineBudgetEvaluation?.isOverBudget == true
}

/**
 * Evaluates structural Second Life linkset limits (max [LinksetRules.MAX_LINKSET_PRIMS] prims per
 * linkset and max [LinksetRules.MAX_LINK_DISTANCE_METERS] meter span between any two prims in a
 * linkset) independently of live simulator or parcel state.
 */
fun evaluateStructuralLinksetBlockers(
    prims: List<LocalScenePrim>,
): List<StudioPlanPreflightBlocker> {
    if (prims.size < 2) return emptyList()
    val blockers = ArrayList<StudioPlanPreflightBlocker>()
    val primsByLocalId = LinkedHashMap<Long, LocalScenePrim>(prims.size)
    for (prim in prims) {
        primsByLocalId[prim.localId] = prim
    }
    val linkablePrims = prims.filterNot { PCode.isFoliage(it.pcode) }
    val linksetsByRoot = LinksetRules.groupProjectPrimsByLinksetRoot(linkablePrims)
    for (members in linksetsByRoot.values) {
        if (members.size > LinksetRules.MAX_LINKSET_PRIMS) {
            blockers += StudioPlanPreflightBlocker.LinksetLimitExceeded(
                primCount = members.size,
                maxPrims = LinksetRules.MAX_LINKSET_PRIMS,
            )
            // Count blocker is sufficient; skip O(n^2) pairwise span check on oversized imported groups.
            continue
        }
        if (members.size >= 2) {
            val spanMeters = LinksetRules.measureProjectLinksetSpanMeters(
                members = members,
                primsByLocalId = primsByLocalId,
            )
            if (!spanMeters.isFinite() || spanMeters > LinksetRules.MAX_LINK_DISTANCE_METERS) {
                blockers += StudioPlanPreflightBlocker.LinksetDistanceExceeded(
                    maxDistanceMeters = spanMeters,
                    maxAllowedMeters = LinksetRules.MAX_LINK_DISTANCE_METERS,
                )
            }
        }
    }
    return blockers
}

/**
 * Evaluate whether [project] can be rezzed or reconciled in [parcel] under standard Second Life /
 * OpenSim parcel creation permissions (`ParcelFlags.CREATE_OBJECTS`,
 * `ParcelFlags.CREATE_GROUP_OBJECTS`, direct parcel ownership, and
 * `ParcelGroupPowers.LAND_ALLOW_CREATE`) plus remaining prim capacity (`maxPrims - totalPrims`),
 * and attach parametric advisory Land Impact and optional offline target parcel budget evaluation.
 * Group-based creation permissions require the matching parcel group to be active (`activeGroupId`)
 * because `ObjectAdd` sends only the active group tag.
 *
 * When reconciling an existing build, pass [requiredNewPrims] so capacity is checked against
 * only newly-rezzed prims rather than already-live prims being updated in place.
 */
fun evaluateStudioProjectPreflight(
    connectionState: ConnectionState,
    parcel: ParcelInfo?,
    selfId: UUID?,
    activeGroupId: UUID?,
    groups: List<GroupInfo>,
    rlvaAllowsRez: Boolean,
    project: PrimforgeProject,
    requiredNewPrims: Int = project.prims.size,
    isGodlike: Boolean = false,
    targetParcelBudget: Int? = null,
    anchorAvailable: Boolean,
    hasModifyMaterialParamsCapability: Boolean = true,
    hasRenderMaterialsCapability: Boolean = true,
    hasObjectMediaCapability: Boolean = true,
    rlvaAllowsEdit: Boolean,
    promotedTextureIds: Set<UUID> = emptySet(),
    existingLiveLandImpact: Int? = null,
    localMeshRegistry: LocalMeshRegistry? = null,
): StudioPlanPreflightResult {
    val blockers = ArrayList<StudioPlanPreflightBlocker>()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val compatibility = evaluateProjectCompatibility(
        project = project,
        hasModifyMaterialParamsCapability = if (isConnected) hasModifyMaterialParamsCapability else true,
        hasRenderMaterialsCapability = if (isConnected) hasRenderMaterialsCapability else true,
        hasObjectMediaCapability = if (isConnected) hasObjectMediaCapability else true,
        promotedTextureIds = promotedTextureIds,
    )
    val requiredPrims = requiredNewPrims.coerceAtLeast(0)
    val advisoryLandImpact = OfflineLandImpactEstimator.estimatePrimforgeProject(
        project = project,
        localMeshRegistry = localMeshRegistry,
    )
    val deltaAdvisoryLandImpact = computeDeltaAdvisoryLandImpact(
        totalAdvisoryLandImpact = advisoryLandImpact.landImpact,
        totalProjectPrims = project.prims.size,
        requiredNewPrims = requiredPrims,
        existingLiveLandImpact = existingLiveLandImpact,
    )
    val offlineBudgetEvaluation = OfflineLandImpactEstimator.evaluateBudget(
        estimate = advisoryLandImpact,
        targetBudget = targetParcelBudget,
    )

    if (connectionState != ConnectionState.CONNECTED) {
        blockers += StudioPlanPreflightBlocker.NotConnected
    }
    if (!rlvaAllowsRez && requiredPrims > 0) {
        blockers += StudioPlanPreflightBlocker.RlvaRezRestricted
    }
    if (!rlvaAllowsEdit) {
        blockers += StudioPlanPreflightBlocker.RlvaEditRestricted
    }
    if (!anchorAvailable) {
        blockers += StudioPlanPreflightBlocker.AnchorUnavailable
    }
    if (project.prims.isEmpty()) {
        blockers += StudioPlanPreflightBlocker.EmptyPlan
    } else {
        blockers += evaluateStructuralLinksetBlockers(project.prims)
    }

    if (parcel == null || parcel.localId < 0) {
        blockers += StudioPlanPreflightBlocker.ParcelUnavailable
        return StudioPlanPreflightResult(
            parcelName = null,
            canCreateObjects = false,
            remainingPrims = null,
            requiredPrims = requiredPrims,
            blockers = blockers,
            compatibility = compatibility,
            advisoryLandImpact = advisoryLandImpact,
            offlineBudgetEvaluation = offlineBudgetEvaluation,
            deltaAdvisoryLandImpact = deltaAdvisoryLandImpact,
        )
    }

    val canCreate = canCreateObjectsOnParcel(
        parcel = parcel,
        selfId = selfId,
        activeGroupId = activeGroupId,
        groups = groups,
        isGodlike = isGodlike,
    )
    if (!canCreate && requiredPrims > 0) {
        blockers += StudioPlanPreflightBlocker.ParcelCreateDenied
    }

    val remainingPrims = parcel.effectiveRemainingPrims()
    if (remainingPrims != null && requiredPrims > remainingPrims) {
        blockers += StudioPlanPreflightBlocker.InsufficientPrimCapacity(
            required = requiredPrims,
            available = remainingPrims,
        )
    }

    return StudioPlanPreflightResult(
        parcelName = parcel.name.takeIf { it.isNotBlank() },
        canCreateObjects = canCreate,
        remainingPrims = remainingPrims,
        requiredPrims = requiredPrims,
        blockers = blockers,
        compatibility = compatibility,
        advisoryLandImpact = advisoryLandImpact,
        offlineBudgetEvaluation = offlineBudgetEvaluation,
        deltaAdvisoryLandImpact = deltaAdvisoryLandImpact,
    )
}

private fun computeDeltaAdvisoryLandImpact(
    totalAdvisoryLandImpact: Int,
    totalProjectPrims: Int,
    requiredNewPrims: Int,
    existingLiveLandImpact: Int?,
): Int {
    if (totalAdvisoryLandImpact <= 0 || totalProjectPrims <= 0) return 0
    if (existingLiveLandImpact != null) {
        return (totalAdvisoryLandImpact - existingLiveLandImpact.coerceAtLeast(0)).coerceAtLeast(0)
    }
    if (requiredNewPrims <= 0) return 0
    if (requiredNewPrims >= totalProjectPrims) return totalAdvisoryLandImpact
    return ((totalAdvisoryLandImpact.toLong() * requiredNewPrims.toLong() + totalProjectPrims - 1L) / totalProjectPrims.toLong())
        .toInt()
        .coerceIn(0, totalAdvisoryLandImpact)
}

/** Legacy [StudioPlan] overload delegating to [evaluateStudioProjectPreflight]. */
fun evaluateStudioPlanPreflight(
    connectionState: ConnectionState,
    parcel: ParcelInfo?,
    selfId: UUID?,
    activeGroupId: UUID?,
    groups: List<GroupInfo>,
    rlvaAllowsRez: Boolean,
    plan: StudioPlan,
    isGodlike: Boolean = false,
    targetParcelBudget: Int? = null,
    anchorAvailable: Boolean,
    rlvaAllowsEdit: Boolean,
): StudioPlanPreflightResult = evaluateStudioProjectPreflight(
    connectionState = connectionState,
    parcel = parcel,
    selfId = selfId,
    activeGroupId = activeGroupId,
    groups = groups,
    rlvaAllowsRez = rlvaAllowsRez,
    project = plan.toPrimforgeProject(),
    requiredNewPrims = plan.prims.size,
    isGodlike = isGodlike,
    targetParcelBudget = targetParcelBudget,
    anchorAvailable = anchorAvailable,
    rlvaAllowsEdit = rlvaAllowsEdit,
)

private fun isWireSyncableStudioSculpt(
    sculpt: SculptInfo,
    project: PrimforgeProject,
    promotedTextureIds: Set<UUID>,
): Boolean {
    if (sculpt.kind != SculptKind.SCULPT) return false
    val assetId = sculpt.assetId
    if (!assetId.isNonNil()) return false
    if (assetId in promotedTextureIds) return true
    if (LocalTextureRegistry.isLocalTextureId(assetId)) return false
    if (LocalMeshRegistry.isLocalMeshId(assetId)) return false
    if (assetId in project.assets) return false
    return true
}

private fun UUID?.isNonNil(): Boolean = this != null && (mostSignificantBits != 0L || leastSignificantBits != 0L)

internal fun canCreateObjectsOnParcel(
    parcel: ParcelInfo,
    selfId: UUID?,
    activeGroupId: UUID?,
    groups: List<GroupInfo>,
    isGodlike: Boolean,
): Boolean {
    if (isGodlike) return true
    if (selfId.isNonNil() && !parcel.isGroupOwned && parcel.ownerId == selfId) return true
    if ((parcel.parcelFlags and ParcelFlags.CREATE_OBJECTS) != 0L) return true
    if ((parcel.parcelFlags and ParcelFlags.CREATE_GROUP_OBJECTS) != 0L) {
        val parcelGroup = parcel.groupId?.takeIf { it.isNonNil() }
            ?: parcel.ownerId?.takeIf { parcel.isGroupOwned && it.isNonNil() }
        if (parcelGroup != null && parcelGroup == activeGroupId) {
            return true
        }
    }
    if (parcel.isGroupOwned) {
        val ownerGroup = parcel.ownerId
        if (ownerGroup.isNonNil() && ownerGroup == activeGroupId) {
            val owningGroup = groups.firstOrNull { it.id == ownerGroup }
            if (owningGroup != null && (owningGroup.powers and ParcelGroupPowers.LAND_ALLOW_CREATE) != 0L) {
                return true
            }
        }
    }
    return false
}
