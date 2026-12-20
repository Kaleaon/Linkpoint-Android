package app.linkpoint.viewer.ui

import java.util.UUID

/**
 * Mirror c731: nearby-chat sender display under the existing RLVa
 * `@shownames` gate. Callers pass the same decision radar/people/
 * action-sheet already consume (`rlvaEnabled && !rlva.canShowNames()`
 * inverted to [canShowNames]); this policy never re-derives the gate
 * from raw restrictions.
 *
 * Pure display transform only: stored transcripts, ids, and message
 * bodies are never rewritten, so lifting the restriction restores
 * names on the next render with no data migration. Self and object
 * senders are exempt; every other resident collapses to the caller's
 * localized fallback while names are hidden.
 */
internal object NearbyChatNamePolicy {

    fun displaySender(
        name: String?,
        senderId: UUID?,
        selfId: UUID?,
        isObject: Boolean,
        canShowNames: Boolean,
        localizedFallback: String,
    ): String {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isEmpty()) return localizedFallback
        if (senderId != null && senderId == selfId) return trimmed
        if (isObject) return trimmed
        return if (canShowNames) trimmed else localizedFallback
    }

    /**
     * Inline-link attribution: absent (null) while hidden for other
     * residents, so no fake fallback-named link is rendered. Self,
     * object, and shown senders keep their name; blank names are null.
     */
    fun inlineLinkSender(
        name: String?,
        senderId: UUID?,
        selfId: UUID?,
        isObject: Boolean,
        canShowNames: Boolean,
    ): String? {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (senderId != null && senderId == selfId) return trimmed
        if (isObject) return trimmed
        return if (canShowNames) trimmed else null
    }

    /** Mention completion is suppressed entirely while names are hidden. */
    fun <T> mentionCandidates(
        candidates: List<T>,
        canShowNames: Boolean,
    ): List<T> = if (canShowNames) candidates else emptyList()
}
