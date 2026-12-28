package app.linkpoint.viewer

import app.linkpoint.core.tools.AltIdentityGroup
import app.linkpoint.core.tools.ContactSets
import java.util.UUID

/** Links [altId] as an alternate account of [residentId] (merging disjoint groups without cycles). */
fun ViewerHost.linkContactAlt(
    residentId: UUID,
    altId: UUID,
    label: String? = null,
) {
    updateContactSetsState { state ->
        ContactSets.linkAlt(state = state, residentId = residentId, altId = altId, label = label)
    }
}

/** Removes [residentId] from its linked alt group (dropping groups with fewer than 2 members). */
fun ViewerHost.unlinkContactAlt(residentId: UUID) {
    updateContactSetsState { state ->
        ContactSets.unlinkAlt(state = state, residentId = residentId)
    }
}

/** Restores [priorGroup] after unlinking [unlinkedResidentId] when no conflicting edits occurred. */
fun ViewerHost.restoreContactAltGroup(
    priorGroup: AltIdentityGroup,
    unlinkedResidentId: UUID,
) {
    updateContactSetsState { state ->
        ContactSets.restoreAltGroup(
            state = state,
            priorGroup = priorGroup,
            unlinkedResidentId = unlinkedResidentId,
        )
    }
}

/** Sets [primaryResidentId] as the primary account for alt group [groupId]. */
fun ViewerHost.setContactAltPrimary(
    groupId: String,
    primaryResidentId: UUID,
) {
    updateContactSetsState { state ->
        ContactSets.setAltGroupPrimary(state = state, groupId = groupId, primaryResidentId = primaryResidentId)
    }
}

/** Saves or clears a bounded offline private note for [residentId] in Contact Sets. */
fun ViewerHost.setContactNote(
    residentId: UUID,
    note: String?,
) {
    updateContactSetsState { state ->
        ContactSets.setNote(state = state, residentId = residentId, note = note)
    }
}
