package app.linkpoint.core.scene

import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.ExternalAoConflictKind
import java.util.UUID

/**
 * Core skeleton posture joints used to distinguish full-body attachment AOs (e.g., mesh avatars,
 * collar AOs) from Bento-only accessories (heads, hands, wings, tails).
 */
val CORE_POSTURE_JOINTS: Set<String> = setOf(
    "mPelvis",
    "mTorso",
    "mChest",
    "mHipLeft",
    "mHipRight",
    "mKneeLeft",
    "mKneeRight",
)

/**
 * Returns `true` when [anim] contains at least one keyframed track targeting a core body posture
 * joint ([CORE_POSTURE_JOINTS]). Bento-only facial, finger, wing, or tail clips return `false`.
 */
fun animatesCorePostureJoints(anim: KeyframeAnim): Boolean = anim.joints.any { track ->
    track.name in CORE_POSTURE_JOINTS && (track.rotations.isNotEmpty() || track.positions.isNotEmpty())
}

/**
 * One classified external Animation Overrider source currently driving an avatar.
 */
data class ExternalAoSource(
    val kind: ExternalAoConflictKind,
    val animationId: UUID,
    val sourceObjectId: UUID? = null,
    val simObject: SimObject? = null,
)

/**
 * Aggregated result of scanning an avatar's active animations and independent `animationSources`
 * list for external AOs.
 *
 * [pendingAnimationIds] lists active non-built-in, non-locally-started animation UUIDs that were
 * not yet decoded in cache during the non-blocking `peekAnimation` check, so the caller can
 * trigger asynchronous decode and re-evaluate upon completion.
 */
data class ExternalAoDetectionResult(
    val sources: List<ExternalAoSource> = emptyList(),
    val pendingAnimationIds: Set<UUID> = emptySet(),
) {
    /** Highest-priority detected external AO source (`HUD` > `BODY_ATTACHMENT` > `SERVER_OVERRIDE`). */
    val primarySource: ExternalAoSource?
        get() = sources.firstOrNull { it.kind == ExternalAoConflictKind.HUD }
            ?: sources.firstOrNull { it.kind == ExternalAoConflictKind.BODY_ATTACHMENT }
            ?: sources.firstOrNull { it.kind == ExternalAoConflictKind.SERVER_OVERRIDE }

    companion object {
        val EMPTY = ExternalAoDetectionResult()
    }
}

internal data class AvatarAnimationSourceCorrelation(
    /** Non-null sources newly added in the same `AvatarAnimation` update as this animation. */
    val correlatedSources: Set<UUID>,
    /** Whether this animation arrived when the avatar already had prior `AvatarAnimation` state. */
    val arrivedAfterPriorPacket: Boolean,
)

internal data class AvatarAnimationCorrelationState(
    val activeAnimations: Set<UUID> = emptySet(),
    val activeSources: Set<UUID> = emptySet(),
    val byAnimation: Map<UUID, AvatarAnimationSourceCorrelation> = emptyMap(),
)

internal fun SceneStore.updateAvatarAnimationCorrelations(
    avatarId: UUID,
    animations: List<UUID>,
    cleanSources: List<UUID>,
) {
    val currentAnims = LinkedHashSet<UUID>(animations.size)
    for (animId in animations) {
        if (animId != Messages.NULL_UUID) {
            val _ = currentAnims.add(animId)
        }
    }
    val currentSources = LinkedHashSet<UUID>(cleanSources.size)
    for (sourceId in cleanSources) {
        if (sourceId != Messages.NULL_UUID) {
            val _ = currentSources.add(sourceId)
        }
    }
    if (currentAnims.isEmpty() && currentSources.isEmpty()) {
        val _ = avatarAnimationCorrelations.remove(avatarId)
        return
    }
    avatarAnimationCorrelations.compute(avatarId) { _, prev ->
        val hadPrior = prev != null
        val prevAnims = prev?.activeAnimations ?: emptySet()
        val prevSources = prev?.activeSources ?: emptySet()
        val addedSources = LinkedHashSet<UUID>()
        for (sourceId in currentSources) {
            if (sourceId !in prevSources) {
                val _ = addedSources.add(sourceId)
            }
        }
        val nextByAnim = LinkedHashMap<UUID, AvatarAnimationSourceCorrelation>(currentAnims.size)
        for (animId in currentAnims) {
            val existing = prev?.byAnimation?.get(animId)
            if (existing != null && animId in prevAnims) {
                val stillActive = if (existing.correlatedSources.isEmpty()) {
                    emptySet()
                } else {
                    existing.correlatedSources.filterTo(LinkedHashSet()) { it in currentSources }
                }
                nextByAnim[animId] = existing.copy(correlatedSources = stillActive)
            } else {
                nextByAnim[animId] = AvatarAnimationSourceCorrelation(
                    correlatedSources = if (addedSources.isEmpty()) emptySet() else LinkedHashSet(addedSources),
                    arrivedAfterPriorPacket = hadPrior,
                )
            }
        }
        AvatarAnimationCorrelationState(
            activeAnimations = currentAnims,
            activeSources = currentSources,
            byAnimation = nextByAnim,
        )
    }
}

internal fun SceneStore.pruneStoppedAvatarAnimationCorrelation(avatarId: UUID, animationId: UUID) {
    avatarAnimationCorrelations.computeIfPresent(avatarId) { _, prev ->
        if (animationId !in prev.activeAnimations && animationId !in prev.byAnimation) {
            prev
        } else {
            val keptAnims = prev.activeAnimations.filterNotTo(LinkedHashSet()) { it == animationId }
            if (keptAnims.isEmpty()) {
                null
            } else {
                val keptByAnim = LinkedHashMap<UUID, AvatarAnimationSourceCorrelation>(prev.byAnimation.size)
                for ((id, corr) in prev.byAnimation) {
                    if (id != animationId) {
                        keptByAnim[id] = corr
                    }
                }
                prev.copy(
                    activeAnimations = keptAnims,
                    byAnimation = keptByAnim,
                )
            }
        }
    }
}

internal fun SceneStore.detectExternalAoSources(
    avatarFullId: UUID?,
    peekAnimation: (UUID) -> KeyframeAnim? = { null },
    locallyStartedAnimations: Set<UUID> = emptySet(),
    activeWorldSourceIds: Set<UUID>? = null,
): ExternalAoDetectionResult {
    if (avatarFullId == null) return ExternalAoDetectionResult.EMPTY
    val appearance = avatarAppearance(avatarFullId) ?: return ExternalAoDetectionResult.EMPTY
    val activeAnimations = appearance.animations
    if (activeAnimations.isEmpty()) return ExternalAoDetectionResult.EMPTY

    val postureAnimIds = LinkedHashSet<UUID>()
    val nonPostureAnimIds = LinkedHashSet<UUID>()
    val pendingAnims = LinkedHashSet<UUID>()
    val inspectedAnims = HashSet<UUID>(activeAnimations.size)

    for (animId in activeAnimations) {
        if (animId == Messages.NULL_UUID) continue
        if (!inspectedAnims.add(animId)) continue
        if (AvatarAnimations.isBuiltIn(animId) || animId in locallyStartedAnimations) continue

        val decoded = peekAnimation(animId)
        if (decoded == null) {
            val _ = pendingAnims.add(animId)
        } else if (animatesCorePostureJoints(decoded)) {
            val _ = postureAnimIds.add(animId)
        } else {
            val _ = nonPostureAnimIds.add(animId)
        }
    }

    if (postureAnimIds.isEmpty()) {
        return if (pendingAnims.isEmpty()) {
            ExternalAoDetectionResult.EMPTY
        } else {
            ExternalAoDetectionResult(pendingAnimationIds = pendingAnims)
        }
    }

    val animationSources = appearance.animationSources
    val activeSourceSet = LinkedHashSet<UUID>(animationSources.size)
    var hasSelfSource = false
    for (sourceId in animationSources) {
        if (sourceId == Messages.NULL_UUID) continue
        val _ = activeSourceSet.add(sourceId)
        if (sourceId == avatarFullId) {
            hasSelfSource = true
        }
    }

    val worldSourceIds = activeWorldSourceIds ?: activeWorldAnimationSources(avatarFullId)
        .mapTo(HashSet()) { it.sourceId }

    val avatarObj = findByFullId(avatarFullId)
    val hudRootsByFullId = HashMap<UUID, SimObject>()
    val bodyRootsByFullId = HashMap<UUID, SimObject>()
    if (avatarObj != null) {
        for (root in wornHudCandidates(avatarObj.localId)) {
            root.fullId?.let { hudRootsByFullId[it] = root }
        }
        for (child in wornBodyAttachmentRoots(avatarObj.localId)) {
            child.fullId?.let { bodyRootsByFullId[it] = child }
        }
    }

    fun resolveHudRoot(sourceId: UUID): SimObject? {
        if (avatarObj == null) return null
        return hudRootsByFullId[sourceId]
            ?: findByFullId(sourceId)?.let { obj ->
                attachmentRoot(obj)?.takeIf { root ->
                    root.parentId == avatarObj.localId && AttachmentPoint.isHud(root.attachmentPoint)
                }
            }
    }

    fun resolveBodyRoot(sourceId: UUID): SimObject? {
        if (avatarObj == null) return null
        return bodyRootsByFullId[sourceId]
            ?: findByFullId(sourceId)?.let { obj ->
                attachmentRoot(obj)?.takeIf { root ->
                    root.parentId == avatarObj.localId && !AttachmentPoint.isHud(root.attachmentPoint)
                }
            }
    }

    val correlationState = avatarAnimationCorrelations[avatarFullId]
    val nonPostureAccountedSources = HashSet<UUID>()
    if (correlationState != null) {
        for (animId in nonPostureAnimIds) {
            correlationState.byAnimation[animId]?.correlatedSources?.let(nonPostureAccountedSources::addAll)
        }
        for (animId in pendingAnims) {
            correlationState.byAnimation[animId]?.correlatedSources?.let(nonPostureAccountedSources::addAll)
        }
    }

    val matchedHudRoots = LinkedHashMap<Long, ExternalAoSource>()
    val matchedBodyRoots = LinkedHashMap<Long, ExternalAoSource>()
    val matchedServerOverrides = LinkedHashMap<UUID, ExternalAoSource>()

    fun matchAttachmentSources(animId: UUID, candidateSources: Collection<UUID>): Boolean {
        var matchedAny = false
        for (sourceId in candidateSources) {
            if (sourceId == Messages.NULL_UUID || sourceId == avatarFullId || sourceId in worldSourceIds) continue
            val hudRoot = resolveHudRoot(sourceId)
            if (hudRoot != null) {
                matchedAny = true
                matchedHudRoots.putIfAbsent(
                    hudRoot.localId,
                    ExternalAoSource(
                        kind = ExternalAoConflictKind.HUD,
                        animationId = animId,
                        sourceObjectId = sourceId,
                        simObject = hudRoot,
                    ),
                )
                continue
            }
            val bodyRoot = resolveBodyRoot(sourceId)
            if (bodyRoot != null) {
                matchedAny = true
                matchedBodyRoots.putIfAbsent(
                    bodyRoot.localId,
                    ExternalAoSource(
                        kind = ExternalAoConflictKind.BODY_ATTACHMENT,
                        animationId = animId,
                        sourceObjectId = sourceId,
                        simObject = bodyRoot,
                    ),
                )
            }
        }
        return matchedAny
    }

    for (animId in postureAnimIds) {
        val correlation = correlationState?.byAnimation?.get(animId)
        val correlatedSources = if (correlation != null) {
            correlation.correlatedSources.filter { it in activeSourceSet }
        } else {
            activeSourceSet.toList()
        }

        // If this posture animation arrived alongside an in-world source (furniture/poseball),
        // attribute it to the in-world source rather than worn attachments or SERVER_OVERRIDE.
        if (correlatedSources.any { it in worldSourceIds }) {
            continue
        }

        // 1. Correlated worn HUD or body attachments added alongside this posture animation.
        if (matchAttachmentSources(animId, correlatedSources)) {
            continue
        }

        // 2. Self-source correlated directly with this posture animation -> SERVER_OVERRIDE.
        if (avatarFullId in correlatedSources) {
            matchedServerOverrides.putIfAbsent(
                animId,
                ExternalAoSource(
                    kind = ExternalAoConflictKind.SERVER_OVERRIDE,
                    animationId = animId,
                    sourceObjectId = avatarFullId,
                    simObject = null,
                ),
            )
            continue
        }

        // 3. No newly correlated source: if an in-world seat/poseball is active (e.g. chair
        // switching poses), exclude previously active Bento attachments from taking blame.
        if (worldSourceIds.isNotEmpty()) {
            continue
        }

        // 4. If an active worn attachment is not accounted for by any active non-posture or
        // pending animation (e.g. a genuine HUD/body AO cycling to its next stand clip),
        // attribute the posture animation to that attachment.
        val unexplainedAttachmentSources = activeSourceSet.filter { sourceId ->
            sourceId != avatarFullId &&
                sourceId !in worldSourceIds &&
                sourceId !in nonPostureAccountedSources
        }
        if (matchAttachmentSources(animId, unexplainedAttachmentSources)) {
            continue
        }

        // 5. No correlated attachment or in-world source -> SERVER_OVERRIDE (even if unrelated
        // Bento attachments remain present in animationSources).
        val serverSourceId = if (hasSelfSource) avatarFullId else null
        matchedServerOverrides.putIfAbsent(
            animId,
            ExternalAoSource(
                kind = ExternalAoConflictKind.SERVER_OVERRIDE,
                animationId = animId,
                sourceObjectId = serverSourceId,
                simObject = null,
            ),
        )
    }

    if (matchedHudRoots.isEmpty() && matchedBodyRoots.isEmpty() && matchedServerOverrides.isEmpty() && pendingAnims.isEmpty()) {
        return ExternalAoDetectionResult.EMPTY
    }

    val combined = ArrayList<ExternalAoSource>(
        matchedHudRoots.size + matchedBodyRoots.size + matchedServerOverrides.size,
    )
    combined.addAll(matchedHudRoots.values)
    combined.addAll(matchedBodyRoots.values)
    combined.addAll(matchedServerOverrides.values)
    return ExternalAoDetectionResult(
        sources = combined,
        pendingAnimationIds = pendingAnims,
    )
}
