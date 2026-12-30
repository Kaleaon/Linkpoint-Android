package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import java.util.UUID
import kotlin.math.sqrt

internal const val CROWD_PRIORITY_ALWAYS_RENDER: Int = 0
internal const val CROWD_PRIORITY_FRIEND: Int = 1
internal const val CROWD_PRIORITY_STANDARD: Int = 2

internal data class CrowdRankEntry(
    val localId: Long,
    val effectiveDistanceMeters: Float,
    val priorityTier: Int = CROWD_PRIORITY_STANDARD,
)

internal val CROWD_RANK_COMPARATOR: Comparator<CrowdRankEntry> =
    compareBy<CrowdRankEntry> { it.priorityTier }
        .thenBy { it.effectiveDistanceMeters }
        .thenBy { it.localId }

internal fun resolveMaxAvatarDistanceSq(maxAvatarDistanceMeters: Float?): Float? = maxAvatarDistanceMeters
    ?.takeIf { it.isFinite() && it >= 0f }
    ?.let { it * it }

internal fun resolveEffectiveAvatarMaxSkinDistanceMeters(
    maxSkinDistanceMeters: Float,
    maxAvatarDistanceMeters: Float?,
    isAvatarDistanceExempt: Boolean,
): Float {
    if (isAvatarDistanceExempt) return maxSkinDistanceMeters
    val avatarLimit = maxAvatarDistanceMeters?.takeIf { it.isFinite() && it >= 0f } ?: return maxSkinDistanceMeters
    return minOf(maxSkinDistanceMeters, avatarLimit)
}

internal fun SharedAvatarPoseCoordinator.resolveCrowdDemotedAvatars(
    avatars: List<SimObject>,
    scene: SceneStore,
    nowNanos: Long,
    ownAvatarId: UUID?,
    cameraPos: Vec3?,
    maxNonImpostorAvatars: Int,
    maxAvatarDistanceMeters: Float? = null,
    isolatedLocalId: Long? = null,
    avatarVisibilityFilter: AvatarVisibilityFilter? = null,
) {
    crowdDemotedAvatarIds.clear()
    if (maxNonImpostorAvatars <= 0 || maxNonImpostorAvatars == RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS) {
        return
    }
    if (forceJellyDollNonSelf) return

    avatarRankScratch.clear()
    val guard = griefGuard
    val visibilityFilter = avatarVisibilityFilter ?: AvatarVisibilityFilter(
        renderFriendsOnly = false,
        friendAvatarIds = friendAvatarIds,
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        ownAvatarId = ownAvatarId,
    )
    for (av in avatars) {
        if (visibilityFilter.isSelfAvatar(av)) continue
        if (!visibilityFilter.isAvatarVisible(av)) continue
        val override = av.fullId?.let { avatarOverrides[it] } ?: AvatarRenderOverride.AUTO
        val alreadyQuarantined = av.fullId != null && guard?.isAvatarQuarantined(av.fullId) == true
        if (alreadyQuarantined || override == AvatarRenderOverride.ALWAYS_JELLYDOLL) continue
        val existing = states[av.localId]
        if (existing?.baseJellyDolled == true) continue
        val pos = scene.interpolatedWorldTransform(av, nowNanos)?.first ?: av.position
        val camDistSq = distanceSquared(pos, cameraPos)
        if (cameraPos != null && !visibilityFilter.isAvatarVisible(av, distanceSq = camDistSq)) {
            continue
        }
        val isFriendExempt = alwaysShowFriends && av.fullId != null && av.fullId in friendAvatarIds
        val priorityTier = when {
            override == AvatarRenderOverride.ALWAYS_RENDER -> CROWD_PRIORITY_ALWAYS_RENDER
            isFriendExempt -> CROWD_PRIORITY_FRIEND
            else -> CROWD_PRIORITY_STANDARD
        }
        val dist = sqrt(camDistSq)
        val hysteresis = if (existing?.crowdCapJellyDolled == true) SharedAvatarPoseCoordinator.CROWD_HYSTERESIS_METERS else 0f
        avatarRankScratch += CrowdRankEntry(
            localId = av.localId,
            effectiveDistanceMeters = dist + hysteresis,
            priorityTier = priorityTier,
        )
    }
    if (avatarRankScratch.size <= maxNonImpostorAvatars) return
    avatarRankScratch.sortWith(CROWD_RANK_COMPARATOR)
    for (i in maxNonImpostorAvatars until avatarRankScratch.size) {
        crowdDemotedAvatarIds += avatarRankScratch[i].localId
    }
}

internal fun SharedAvatarPoseCoordinator.resolveMorphCapDemotedAvatars(
    avatars: List<SimObject>,
    scene: SceneStore,
    nowNanos: Long,
    ownAvatarId: UUID?,
    cameraPos: Vec3?,
    frustumCuller: FrustumCuller?,
    maxSkinDistanceMeters: Float,
    maxMorphedRemoteAvatars: Int,
    avatarMorphMaxDistanceMeters: Float,
    gpuMorphTargetsSupported: Boolean = false,
    maxAvatarDistanceMeters: Float? = null,
    isolatedLocalId: Long? = null,
    avatarVisibilityFilter: AvatarVisibilityFilter? = null,
) {
    morphCapDemotedAvatarIds.clear()
    if (gpuMorphTargetsSupported ||
        maxMorphedRemoteAvatars < 0 ||
        maxMorphedRemoteAvatars == RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS
    ) {
        return
    }
    val visibilityFilter = avatarVisibilityFilter ?: AvatarVisibilityFilter(
        renderFriendsOnly = false,
        friendAvatarIds = friendAvatarIds,
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = isolatedLocalId,
        ownAvatarId = ownAvatarId,
    )
    if (maxMorphedRemoteAvatars == 0) {
        for (av in avatars) {
            if (!visibilityFilter.isSelfAvatar(av) && visibilityFilter.isAvatarVisible(av)) {
                morphCapDemotedAvatarIds += av.localId
            }
        }
        return
    }

    morphRankScratch.clear()
    val guard = griefGuard
    val maxSkinDistSq = maxSkinDistanceMeters * maxSkinDistanceMeters
    for (av in avatars) {
        if (visibilityFilter.isSelfAvatar(av)) continue
        if (!visibilityFilter.isAvatarVisible(av)) continue
        if (forceJellyDollNonSelf) continue
        if (av.localId in crowdDemotedAvatarIds) continue
        val override = av.fullId?.let { avatarOverrides[it] } ?: AvatarRenderOverride.AUTO
        val alreadyQuarantined = av.fullId != null && guard?.isAvatarQuarantined(av.fullId) == true
        if (alreadyQuarantined || override == AvatarRenderOverride.ALWAYS_JELLYDOLL) continue
        val existing = states[av.localId]
        if (existing?.jellyDolled == true || existing?.baseJellyDolled == true) continue

        val pos = scene.interpolatedWorldTransform(av, nowNanos)?.first ?: av.position
        if (frustumCuller != null) {
            val avatarRadius = (av.scale.z.coerceIn(0.8f, 4.0f) * 1.25f).coerceAtLeast(1.8f)
            if (!frustumCuller.intersectsSphere(pos.x, pos.y, pos.z, avatarRadius)) continue
        }
        val camDistSq = distanceSquared(pos, cameraPos)
        if (cameraPos != null && camDistSq > maxSkinDistSq) continue
        if (cameraPos != null && !visibilityFilter.isAvatarVisible(av, distanceSq = camDistSq)) continue
        val dist = if (cameraPos != null) sqrt(camDistSq) else 0f
        val currentlyMorphed = existing != null && existing.vertexMorphEligible && !existing.cachedBodyMorphWeights.isNeutral
        if (cameraPos != null && !RenderTierPolicy.allowsAvatarVertexMorphAtDistance(
                distanceMeters = dist,
                isSelf = false,
                currentlyMorphed = currentlyMorphed,
                maxDistanceMeters = avatarMorphMaxDistanceMeters,
            )
        ) {
            continue
        }

        // Only avatars with non-neutral vertex morphs compete for dedicated morph slots.
        val hasNonNeutralMorph = if (existing != null) {
            val vpBytes = scene.avatarAppearance(av.fullId)?.visualParams ?: SharedAvatarPoseCoordinator.EMPTY_BYTES
            if (vpBytes !== existing.cachedVisualParams &&
                (vpBytes.contentHashCode() != existing.cachedParamsHash || !vpBytes.contentEquals(existing.cachedVisualParams))
            ) {
                !VisualParams.decode(vpBytes).vertexMorphs.isNeutral
            } else {
                !existing.shapeMorph.vertexMorphs.isNeutral
            }
        } else {
            val vpBytes = scene.avatarAppearance(av.fullId)?.visualParams ?: SharedAvatarPoseCoordinator.EMPTY_BYTES
            vpBytes.isNotEmpty() && !VisualParams.decode(vpBytes).vertexMorphs.isNeutral
        }
        if (!hasNonNeutralMorph) continue

        val isFriendExempt = alwaysShowFriends && av.fullId != null && av.fullId in friendAvatarIds
        val priorityTier = when {
            override == AvatarRenderOverride.ALWAYS_RENDER -> CROWD_PRIORITY_ALWAYS_RENDER
            isFriendExempt -> CROWD_PRIORITY_FRIEND
            else -> CROWD_PRIORITY_STANDARD
        }
        val hysteresis = if (!currentlyMorphed) SharedAvatarPoseCoordinator.CROWD_HYSTERESIS_METERS else 0f
        morphRankScratch += CrowdRankEntry(
            localId = av.localId,
            effectiveDistanceMeters = dist + hysteresis,
            priorityTier = priorityTier,
        )
    }
    if (morphRankScratch.size <= maxMorphedRemoteAvatars) return
    morphRankScratch.sortWith(CROWD_RANK_COMPARATOR)
    for (i in maxMorphedRemoteAvatars until morphRankScratch.size) {
        morphCapDemotedAvatarIds += morphRankScratch[i].localId
    }
}

internal fun SharedAvatarPoseCoordinator.resolveCrowdFrozenWorldAnimesh(
    animeshRoots: List<SimObject>,
    scene: SceneStore,
    nowNanos: Long,
    cameraPos: Vec3?,
    maxActiveWorldAnimesh: Int,
) {
    crowdFrozenAnimeshIds.clear()
    val freezeAll = forceJellyDollNonSelf
    val capActive = !freezeAll &&
        maxActiveWorldAnimesh in 1 until RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH
    if (!freezeAll && !capActive) return

    animeshRankScratch.clear()
    for (o in animeshRoots) {
        val attachRoot = scene.attachmentRoot(o)
        val ownerAvatar = attachRoot?.let { scene.get(it.parentId) }?.takeIf { it.isAvatar }
        if (ownerAvatar != null) continue
        if (freezeAll) {
            crowdFrozenAnimeshIds += o.localId
            continue
        }
        val pos = scene.interpolatedWorldTransform(o, nowNanos)?.first ?: o.position
        val dist = sqrt(distanceSquared(pos, cameraPos))
        val existing = animeshStates[o.localId]
        val hysteresis = if (existing?.wasCrowdFrozen == true) SharedAvatarPoseCoordinator.CROWD_HYSTERESIS_METERS else 0f
        animeshRankScratch += CrowdRankEntry(o.localId, dist + hysteresis)
    }
    if (freezeAll || animeshRankScratch.size <= maxActiveWorldAnimesh) return
    animeshRankScratch.sortWith(CROWD_RANK_COMPARATOR)
    for (i in maxActiveWorldAnimesh until animeshRankScratch.size) {
        crowdFrozenAnimeshIds += animeshRankScratch[i].localId
    }
}

internal fun distanceSquared(pos: Vec3, cameraPos: Vec3?): Float {
    if (cameraPos == null) return 0f
    val cx = pos.x - cameraPos.x
    val cy = pos.y - cameraPos.y
    val cz = pos.z - cameraPos.z
    return cx * cx + cy * cy + cz * cz
}

internal fun resolveSkinCadenceNs(
    baseCadenceNs: Long,
    isSelf: Boolean,
    isJellyDolled: Boolean,
    camDistSq: Float,
    batterySaverEnabled: Boolean,
    governorTier: AdaptiveFrameGovernor.BudgetTier,
    secondaryPassOnly: Boolean = false,
): Long {
    if (isSelf) return baseCadenceNs
    val tierMultiplier = nonSelfCadenceMultiplier(batterySaverEnabled, governorTier)
    val secondaryMultiplier = if (secondaryPassOnly) SharedAvatarPoseCoordinator.SECONDARY_PASS_CADENCE_MULTIPLIER else 1L
    return when {
        isJellyDolled -> SharedAvatarPoseCoordinator.JELLYDOLL_SKIN_INTERVAL_NS * tierMultiplier * secondaryMultiplier
        camDistSq > SharedAvatarPoseCoordinator.FAR_CADENCE_DISTANCE_SQ -> baseCadenceNs * 3L * tierMultiplier * secondaryMultiplier
        camDistSq > SharedAvatarPoseCoordinator.MID_CADENCE_DISTANCE_SQ -> baseCadenceNs * 2L * tierMultiplier * secondaryMultiplier
        else -> baseCadenceNs * tierMultiplier * secondaryMultiplier
    }
}

internal fun nonSelfCadenceMultiplier(
    batterySaverEnabled: Boolean,
    governorTier: AdaptiveFrameGovernor.BudgetTier,
): Long = when {
    batterySaverEnabled || governorTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> 3L
    governorTier == AdaptiveFrameGovernor.BudgetTier.BALANCED -> 2L
    else -> 1L
}
