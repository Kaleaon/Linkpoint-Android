package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * Immutable Compose wrapper around a [Set] of speaker [UUID]s so strong skipping compares
 * speaker sets by structural equality instead of unstable `kotlin.collections.Set` reference
 * identity.
 */
@Immutable
data class SpeakerIdSet(
    val ids: Set<UUID> = emptySet(),
) {
    fun isEmpty(): Boolean = ids.isEmpty()

    operator fun contains(id: UUID): Boolean = id in ids

    companion object {
        val EMPTY: SpeakerIdSet = SpeakerIdSet(emptySet())

        fun of(ids: Set<UUID>): SpeakerIdSet = if (ids.isEmpty()) EMPTY else SpeakerIdSet(ids)
    }
}

/**
 * Extracts the set of speaker UUIDs currently represented as captioned voice blips on the
 * sound radar, lazily allocating a [LinkedHashSet] only when at least one matching blip exists.
 */
internal fun extractCaptionedRadarSpeakerIds(
    radarBlips: List<SoundRadarBlip>,
): Set<UUID> {
    var ids: LinkedHashSet<UUID>? = null
    for (blip in radarBlips) {
        if (blip.kind == SoundRadarBlipKind.VOICE && !blip.captionText.isNullOrBlank()) {
            val id = blip.sourceId ?: continue
            val target = ids ?: LinkedHashSet<UUID>().also { ids = it }
            val _ = target.add(id)
        }
    }
    return ids ?: emptySet()
}

/**
 * Merges two [SpeakerIdSet] instances without allocating when either set is empty.
 */
internal fun mergeSpeakerIdSets(
    first: SpeakerIdSet,
    second: SpeakerIdSet,
): SpeakerIdSet {
    if (first.isEmpty()) return second
    if (second.isEmpty()) return first
    val merged = LinkedHashSet<UUID>(first.ids.size + second.ids.size)
    val _ = merged.addAll(first.ids)
    val _ = merged.addAll(second.ids)
    return SpeakerIdSet(merged)
}

/**
 * Feature-gates collection of [projectedWorldLabelsFlow] (up to 30 Hz) and [radarBlipsFlow]
 * (10 Hz) for the live captions overlay, emitting a new [SpeakerIdSet] only when the set of
 * spatially positioned speakers actually changes.
 */
@Composable
internal fun rememberPositionedVoiceSpeakerIds(
    projectedWorldLabelsFlow: StateFlow<List<ProjectedWorldLabel>>,
    radarBlipsFlow: StateFlow<List<SoundRadarBlip>>,
    showVoiceCaptionBubbles: Boolean,
    showEdgeVoiceCaptionPills: Boolean,
): SpeakerIdSet {
    if (!showVoiceCaptionBubbles && !showEdgeVoiceCaptionPills) {
        return SpeakerIdSet.EMPTY
    }
    val initialSpeakerIds = remember(
        projectedWorldLabelsFlow,
        radarBlipsFlow,
        showVoiceCaptionBubbles,
        showEdgeVoiceCaptionPills,
    ) {
        val bubbleIds = if (showVoiceCaptionBubbles) {
            SpeakerIdSet.of(extractOnScreenVoiceSpeakerIds(projectedWorldLabelsFlow.value))
        } else {
            SpeakerIdSet.EMPTY
        }
        val edgePillIds = if (showEdgeVoiceCaptionPills) {
            SpeakerIdSet.of(extractCaptionedRadarSpeakerIds(radarBlipsFlow.value))
        } else {
            SpeakerIdSet.EMPTY
        }
        mergeSpeakerIdSets(bubbleIds, edgePillIds)
    }
    val speakerIdsFlow: Flow<SpeakerIdSet> = remember(
        projectedWorldLabelsFlow,
        radarBlipsFlow,
        showVoiceCaptionBubbles,
        showEdgeVoiceCaptionPills,
    ) {
        when {
            showVoiceCaptionBubbles && showEdgeVoiceCaptionPills ->
                combine(
                    projectedWorldLabelsFlow
                        .map { labels -> SpeakerIdSet.of(extractOnScreenVoiceSpeakerIds(labels)) }
                        .distinctUntilChanged(),
                    radarBlipsFlow
                        .map { blips -> SpeakerIdSet.of(extractCaptionedRadarSpeakerIds(blips)) }
                        .distinctUntilChanged(),
                ) { bubbleIds, edgePillIds ->
                    mergeSpeakerIdSets(bubbleIds, edgePillIds)
                }.distinctUntilChanged()

            showVoiceCaptionBubbles ->
                projectedWorldLabelsFlow
                    .map { labels -> SpeakerIdSet.of(extractOnScreenVoiceSpeakerIds(labels)) }
                    .distinctUntilChanged()

            else ->
                radarBlipsFlow
                    .map { blips -> SpeakerIdSet.of(extractCaptionedRadarSpeakerIds(blips)) }
                    .distinctUntilChanged()
        }
    }
    return speakerIdsFlow.collectAsStateWithLifecycle(initialValue = initialSpeakerIds).value
}
