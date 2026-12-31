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

internal fun SceneStore.detectExternalAoSources(
    avatarFullId: UUID?,
    peekAnimation: (UUID) -> KeyframeAnim? = { null },
    locallyStartedAnimations: Set<UUID> = emptySet(),
): ExternalAoDetectionResult {
    if (avatarFullId == null) return ExternalAoDetectionResult.EMPTY
    val appearance = avatarAppearance(avatarFullId) ?: return ExternalAoDetectionResult.EMPTY
    val activeAnimations = appearance.animations
    if (activeAnimations.isEmpty()) return ExternalAoDetectionResult.EMPTY

    val postureAnimIds = LinkedHashSet<UUID>()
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
        }
    }

    if (postureAnimIds.isEmpty()) {
        return if (pendingAnims.isEmpty()) {
            ExternalAoDetectionResult.EMPTY
        } else {
            ExternalAoDetectionResult(pendingAnimationIds = pendingAnims)
        }
    }

    val primaryPostureAnimId = postureAnimIds.first()
    val animationSources = appearance.animationSources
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

    val matchedHudRoots = LinkedHashMap<Long, ExternalAoSource>()
    val matchedBodyRoots = LinkedHashMap<Long, ExternalAoSource>()
    val matchedServerOverrides = LinkedHashMap<UUID, ExternalAoSource>()
    var hasNonSelfExternalSource = false
    var hasSelfSource = false

    for (sourceId in animationSources) {
        if (sourceId == Messages.NULL_UUID) continue
        if (sourceId == avatarFullId) {
            hasSelfSource = true
            continue
        }
        hasNonSelfExternalSource = true
        if (avatarObj == null) continue

        // 1. Worn HUD attachment root or linked child prim.
        val hudRoot = hudRootsByFullId[sourceId]
            ?: findByFullId(sourceId)?.let { obj ->
                attachmentRoot(obj)?.takeIf { root ->
                    root.parentId == avatarObj.localId && AttachmentPoint.isHud(root.attachmentPoint)
                }
            }
        if (hudRoot != null) {
            matchedHudRoots.putIfAbsent(
                hudRoot.localId,
                ExternalAoSource(
                    kind = ExternalAoConflictKind.HUD,
                    animationId = primaryPostureAnimId,
                    sourceObjectId = sourceId,
                    simObject = hudRoot,
                ),
            )
            continue
        }

        // 2. Worn non-HUD body attachment root or linked child prim.
        val bodyRoot = bodyRootsByFullId[sourceId]
            ?: findByFullId(sourceId)?.let { obj ->
                attachmentRoot(obj)?.takeIf { root ->
                    root.parentId == avatarObj.localId && !AttachmentPoint.isHud(root.attachmentPoint)
                }
            }
        if (bodyRoot != null) {
            matchedBodyRoots.putIfAbsent(
                bodyRoot.localId,
                ExternalAoSource(
                    kind = ExternalAoConflictKind.BODY_ATTACHMENT,
                    animationId = primaryPostureAnimId,
                    sourceObjectId = sourceId,
                    simObject = bodyRoot,
                ),
            )
        }
    }

    // 3. Self-only or empty animationSources (excluding in-world furniture / poseballs / other avatars).
    if (matchedHudRoots.isEmpty() && matchedBodyRoots.isEmpty() && !hasNonSelfExternalSource) {
        val serverSourceId = if (hasSelfSource) avatarFullId else null
        for (animId in postureAnimIds) {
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
