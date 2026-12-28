package app.linkpoint.core

import java.util.UUID

/**
 * Pure current-outfit link expansion extracted from [ViewerSessionGroupNotecardHandler]:
 * given the COF entries as (entry id, link target id) pairs — target null for non-link
 * entries — widen a set of attachment item ids to include both sides of any COF link
 * it touches. Behaviour is unchanged; the handler still owns session state (COF lookup,
 * inventory snapshot) and delegates the set logic here so it can be unit-tested without
 * a session.
 */
internal fun expandAttachmentItemIdsWithCofLinks(
    itemIds: Set<UUID>,
    cofLinks: List<Pair<UUID, UUID?>>,
): Set<UUID> {
    if (itemIds.isEmpty()) return emptySet()
    val out = LinkedHashSet<UUID>(itemIds)
    for ((entryId, linkTargetId) in cofLinks) {
        if (entryId in itemIds) {
            if (linkTargetId != null) {
                out += linkTargetId
            }
        } else if (linkTargetId != null && linkTargetId in itemIds) {
            out += entryId
        }
    }
    return out
}
