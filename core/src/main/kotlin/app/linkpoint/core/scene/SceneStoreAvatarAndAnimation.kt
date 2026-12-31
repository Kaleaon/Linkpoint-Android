package app.linkpoint.core.scene

import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.math.abs

internal data class ServerAvatarAnimState(
    val animations: List<UUID>,
    val animationSources: List<UUID>,
    val animationSequences: List<Pair<UUID, Int>>,
    val animationEntries: List<AvatarAnimationSourceEntry>,
)

internal data class LocalPreviewAnimState(
    val animId: UUID,
    val sequenceId: Int,
)

internal fun SceneStore.applyAvatarAppearanceHelper(
    avatarId: UUID,
    textureEntryBytes: ByteArray,
    visualParams: ByteArray,
    appearanceVersion: Int,
    cofVersion: Int,
    hoverHeight: Vec3?,
    authoritative: Boolean,
    enforceMonotonicCofVersion: Boolean,
    attachments: List<Pair<UUID, Int>>?,
    persistedVisualParams: ByteArray?,
): Boolean {
    val parsedTe = runCatching { TextureEntry.parse(textureEntryBytes) }.getOrNull()
    var applied = false
    avatarStates.compute(avatarId) { _, prev ->
        if (enforceMonotonicCofVersion && prev != null && prev.authoritativeAppearanceReceived && cofVersion < prev.cofVersion) {
            applied = false
            return@compute prev
        }
        applied = true
        mergeAvatarAppearanceState(
            avatarId = avatarId,
            prev = prev,
            parsedTe = parsedTe,
            textureEntryBytes = textureEntryBytes,
            visualParams = visualParams,
            appearanceVersion = appearanceVersion,
            cofVersion = cofVersion,
            hoverHeight = hoverHeight,
            authoritative = authoritative,
            attachments = attachments,
            persistedVisualParams = persistedVisualParams,
            authoritativeBakeSequence = authoritativeBakeSequence,
        )
    }
    if (applied) {
        if (authoritative && parsedTe != null) {
            fullIdToLocalId[avatarId]?.let { localId ->
                objects.computeIfPresent(localId) { _, obj ->
                    if (obj.isAvatar && obj.fullId == avatarId) obj.copy(textures = parsedTe) else obj
                }
            }
        }
        _appearanceRevision.update { it + 1L }
        bumpStructuralVersion()
        version++
    }
    return applied
}

internal fun SceneStore.commitPersistedVisualParamsHelper(
    avatarId: UUID,
    persistedVisualParams: ByteArray,
    previewVisualParams: ByteArray,
    expectedAppearanceVersion: Int,
    expectedCofVersion: Int,
    expectedAuthoritativeBakeGeneration: Long?,
): Boolean {
    if (persistedVisualParams.isEmpty() && previewVisualParams.isEmpty()) return true
    var committed = false
    avatarStates.compute(avatarId) { _, prev ->
        if (expectedAuthoritativeBakeGeneration != null &&
            (prev?.authoritativeBakeGeneration ?: 0L) != expectedAuthoritativeBakeGeneration
        ) {
            return@compute prev
        }
        if (expectedAppearanceVersion != Int.MIN_VALUE && prev != null &&
            (prev.appearanceVersion != expectedAppearanceVersion || prev.cofVersion != expectedCofVersion)
        ) {
            return@compute prev
        }
        committed = true
        val base = prev ?: AvatarAppearanceState(
            avatarId = avatarId,
            appearanceVersion = 1,
            cofVersion = 0,
            hoverHeight = Vec3.ZERO,
        )
        base.copy(
            visualParams = if (previewVisualParams.isNotEmpty()) previewVisualParams.copyOf() else base.visualParams,
            persistedVisualParams = if (persistedVisualParams.isNotEmpty()) persistedVisualParams.copyOf() else base.persistedVisualParams,
            revision = base.revision + 1L,
        )
    }
    if (!committed) return false
    _appearanceRevision.update { it + 1L }
    bumpStructuralVersion()
    version++
    return true
}

internal fun SceneStore.withAuthoritativeBakeGenerationHelper(
    avatarId: UUID,
    generation: Long,
    publish: () -> Unit,
): Boolean {
    var accepted = false
    avatarStates.compute(avatarId) { _, prev ->
        if ((prev?.authoritativeBakeGeneration ?: 0L) == generation) {
            publish()
            accepted = true
        }
        prev
    }
    return accepted
}

internal class LegacyBakedTexturePublication(
    val textures: TextureEntry,
    val textureEntryBytes: ByteArray,
)

internal fun SceneStore.publishLegacyBakedTextureEntryHelper(
    avatarId: UUID,
    generation: Long,
    publish: () -> LegacyBakedTexturePublication?,
): Boolean {
    var accepted = false
    var appliedTe: TextureEntry? = null
    avatarStates.compute(avatarId) { _, prev ->
        if ((prev?.authoritativeBakeGeneration ?: 0L) != generation) {
            return@compute prev
        }
        val publication = publish()
        accepted = true
        if (publication == null || publication.textureEntryBytes.isEmpty()) {
            return@compute prev
        }
        appliedTe = publication.textures
        val base = prev ?: AvatarAppearanceState(avatarId)
        base.copy(
            textures = publication.textures,
            textureEntryBytes = publication.textureEntryBytes.copyOf(),
            revision = base.revision + 1L,
        )
    }
    appliedTe?.let { parsedTe ->
        fullIdToLocalId[avatarId]?.let { localId ->
            objects.computeIfPresent(localId) { _, obj ->
                if (obj.isAvatar && obj.fullId == avatarId) obj.copy(textures = parsedTe) else obj
            }
        }
        _appearanceRevision.update { it + 1L }
        bumpStructuralVersion()
        version++
    }
    return accepted
}

internal fun SceneStore.publishLegacyBakedTexturesHelper(
    avatarId: UUID,
    generation: Long,
    publish: () -> ByteArray,
): Boolean = publishLegacyBakedTextureEntryHelper(avatarId, generation) {
    val teBytes = publish()
    val parsedTe = teBytes.takeIf { it.isNotEmpty() }
        ?.let { runCatching { TextureEntry.parse(it) }.getOrNull() }
        ?: return@publishLegacyBakedTextureEntryHelper null
    LegacyBakedTexturePublication(parsedTe, teBytes)
}

internal fun SceneStore.setAvatarHoverHeightHelper(avatarId: UUID, hoverZMeters: Float) {
    val clamped = if (hoverZMeters.isFinite()) hoverZMeters.coerceIn(-2.0f, 2.0f) else 0f
    var changed = false
    avatarStates.compute(avatarId) { _, prev ->
        val current = prev ?: AvatarAppearanceState(avatarId)
        if (prev != null && abs(current.hoverHeight.z - clamped) < 1e-4f) {
            current
        } else {
            changed = true
            current.copy(
                hoverHeight = Vec3(current.hoverHeight.x, current.hoverHeight.y, clamped),
                revision = current.revision + 1L,
            )
        }
    }
    if (changed) {
        _appearanceRevision.update { it + 1L }
    }
    bumpStructuralVersion()
    version++
}

internal fun SceneStore.applyAvatarAnimationHelper(
    avatarId: UUID,
    animations: List<UUID>,
    animationSources: List<UUID>,
    animationSequences: List<Pair<UUID, Int>>,
    timestampMs: Long,
    recordHistory: Boolean,
) {
    val cleanSources = animationSources.filter { it != app.linkpoint.core.net.Messages.NULL_UUID }.distinct()
    val resolvedSequences = if (animationSequences.isNotEmpty() || animations.isEmpty()) {
        animationSequences.toList()
    } else {
        animations.mapIndexed { index, id -> id to index }
    }
    val pairedEntries = animations.mapIndexed { index, animId ->
        val seqId = resolvedSequences.getOrNull(index)?.second ?: index
        val sourceId = animationSources.getOrNull(index)
            ?.takeIf { it != app.linkpoint.core.net.Messages.NULL_UUID }
        AvatarAnimationSourceEntry(
            animationId = animId,
            sequenceId = seqId,
            sourceObjectId = sourceId,
        )
    }
    val serverState = ServerAvatarAnimState(
        animations = animations.toList(),
        animationSources = cleanSources,
        animationSequences = resolvedSequences,
        animationEntries = pairedEntries,
    )
    serverAvatarAnimations[avatarId] = serverState
    if (recordHistory) {
        updateRecentAvatarAnimations(avatarId, pairedEntries, timestampMs)
    }
    recomputeAvatarAnimationState(avatarId, serverState)
}

internal fun SceneStore.clearRecentAvatarAnimationsHelper(avatarId: UUID?) {
    if (avatarId == null) {
        recentAvatarAnimations.clear()
    } else {
        val _ = recentAvatarAnimations.remove(avatarId)
    }
    _appearanceRevision.update { it + 1L }
}

internal fun SceneStore.trimRecentAvatarAnimationsHelper() {
    var removedAny = false
    for (avatarId in recentAvatarAnimations.keys.toList()) {
        val _ = recentAvatarAnimations.computeIfPresent(avatarId) { _, current ->
            val activeOnly = current.filter { it.active }
            if (activeOnly.size == current.size) {
                current
            } else {
                removedAny = true
                activeOnly.ifEmpty { null }
            }
        }
    }
    if (removedAny) {
        _appearanceRevision.update { it + 1L }
    }
}

internal fun SceneStore.markAvatarAnimationStoppedHelper(avatarId: UUID, animationId: UUID) {
    if (animationId == app.linkpoint.core.net.Messages.NULL_UUID) return
    var historyChanged = false
    recentAvatarAnimations.computeIfPresent(avatarId) { _, current ->
        var modified = false
        val updated = current.map { entry ->
            if (entry.animationId == animationId && entry.active) {
                modified = true
                entry.copy(active = false)
            } else {
                entry
            }
        }
        if (modified) {
            historyChanged = true
            updated
        } else {
            current
        }
    }
    val updatedServer = serverAvatarAnimations.computeIfPresent(avatarId) { _, prev ->
        if (animationId !in prev.animations) {
            prev
        } else {
            val keptEntries = prev.animationEntries.filterNot { it.animationId == animationId }
            val keptAnims = prev.animations.filterNot { it == animationId }
            val keptSeqs = prev.animationSequences.filterNot { it.first == animationId }
            val keptSources = keptEntries.mapNotNull { it.sourceObjectId }.distinct()
            ServerAvatarAnimState(
                animations = keptAnims,
                animationSources = keptSources,
                animationSequences = keptSeqs,
                animationEntries = keptEntries,
            )
        }
    }
    if (updatedServer != null) {
        recomputeAvatarAnimationState(avatarId, updatedServer)
    }
    if (historyChanged) {
        _appearanceRevision.update { it + 1L }
    }
}

private fun SceneStore.updateRecentAvatarAnimations(
    avatarId: UUID,
    incomingEntries: List<AvatarAnimationSourceEntry>,
    timestampMs: Long,
) {
    val incomingByKey = LinkedHashMap<Pair<UUID, Int>, AvatarAnimationSourceEntry>(incomingEntries.size)
    for (entry in incomingEntries) {
        if (entry.animationId == app.linkpoint.core.net.Messages.NULL_UUID) continue
        incomingByKey[entry.animationId to entry.sequenceId] = entry
    }
    recentAvatarAnimations.compute(avatarId) { _, prev ->
        val existing = prev.orEmpty()
        val matchedKeys = HashSet<Pair<UUID, Int>>(incomingByKey.size)
        val updatedExisting = ArrayList<SceneStore.RecentAnimationEntry>(existing.size)
        for (item in existing) {
            val key = item.animationId to item.sequenceId
            val live = incomingByKey[key]
            if (live != null && matchedKeys.add(key)) {
                updatedExisting += item.copy(
                    sourceObjectId = live.sourceObjectId ?: item.sourceObjectId,
                    active = true,
                )
            } else if (item.active) {
                updatedExisting += item.copy(active = false)
            } else {
                updatedExisting += item
            }
        }
        val newlyStarted = ArrayList<SceneStore.RecentAnimationEntry>()
        for ((key, live) in incomingByKey) {
            if (key !in matchedKeys) {
                newlyStarted += SceneStore.RecentAnimationEntry(
                    animationId = live.animationId,
                    sequenceId = live.sequenceId,
                    sourceObjectId = live.sourceObjectId,
                    startedAtMs = timestampMs,
                    active = true,
                )
            }
        }
        // Keep newest-first ordering (newly started entries first, then prior entries) and bound to 100 entries.
        val combined = ArrayList<SceneStore.RecentAnimationEntry>(newlyStarted.size + updatedExisting.size)
        combined.addAll(newlyStarted.asReversed())
        combined.addAll(updatedExisting)
        if (combined.size <= SceneStore.MAX_RECENT_ANIMATION_HISTORY) {
            combined
        } else {
            combined.subList(0, SceneStore.MAX_RECENT_ANIMATION_HISTORY).toList()
        }
    }
}

internal fun SceneStore.setLocalPreviewAnimationHelper(avatarId: UUID, animId: UUID) {
    if (animId == app.linkpoint.core.net.Messages.NULL_UUID) return
    val seqId = localPreviewSeqCounter.getAndIncrement()
    localPreviewAnimations[avatarId] = LocalPreviewAnimState(animId, seqId)
    recomputeAvatarAnimationState(avatarId, serverAvatarAnimations[avatarId])
}

internal fun SceneStore.clearLocalPreviewAnimationHelper(avatarId: UUID) {
    val removed = localPreviewAnimations.remove(avatarId) ?: return
    val _ = removed
    recomputeAvatarAnimationState(avatarId, serverAvatarAnimations[avatarId])
}

private fun SceneStore.recomputeAvatarAnimationState(
    avatarId: UUID,
    serverState: ServerAvatarAnimState?,
) {
    val baseAnims = serverState?.animations ?: emptyList()
    val baseSources = serverState?.animationSources ?: emptyList()
    val baseSequences = serverState?.animationSequences ?: emptyList()
    val baseEntries = serverState?.animationEntries ?: emptyList()
    val preview = localPreviewAnimations[avatarId]
    val effectiveAnims: List<UUID>
    val effectiveSequences: List<Pair<UUID, Int>>
    if (preview != null) {
        val previewId = preview.animId
        effectiveAnims = if (previewId in baseAnims) baseAnims else baseAnims + previewId
        effectiveSequences = baseSequences.filterNot { it.first == previewId } + (previewId to preview.sequenceId)
    } else {
        effectiveAnims = baseAnims
        effectiveSequences = baseSequences
    }
    var changed = false
    avatarStates.compute(avatarId) { _, prev ->
        if (prev != null &&
            prev.animations == effectiveAnims &&
            prev.animationSequences == effectiveSequences &&
            prev.animationSources == baseSources &&
            prev.animationEntries == baseEntries
        ) {
            prev
        } else {
            changed = true
            (prev ?: AvatarAppearanceState(avatarId)).copy(
                animations = effectiveAnims,
                animationSources = baseSources,
                animationSequences = effectiveSequences,
                animationEntries = baseEntries,
                revision = (prev?.revision ?: 0L) + 1L,
            )
        }
    }
    if (changed) {
        _appearanceRevision.update { it + 1L }
        bumpStructuralVersion()
        version++
    }
}

internal fun SceneStore.applyObjectAnimationHelper(
    objectId: UUID,
    animations: List<UUID>,
    animationSequences: List<Pair<UUID, Int>>,
) {
    val resolvedSequences = if (animationSequences.isNotEmpty() || animations.isEmpty()) {
        animationSequences.toList()
    } else {
        animations.mapIndexed { index, id -> id to index }
    }
    var changed = false
    objectAnimations.compute(objectId) { _, prev ->
        if (prev != null &&
            prev.animations == animations &&
            prev.animationSequences == resolvedSequences
        ) {
            prev
        } else {
            changed = true
            SceneStore.ObjectAnimationState(
                objectId = objectId,
                animations = animations.toList(),
                animationSequences = resolvedSequences,
                revision = (prev?.revision ?: 0L) + 1L,
            )
        }
    }
    if (changed) {
        version++
    }
}
