package app.linkpoint.core.tools

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * A flat, disjoint group of alternate resident accounts belonging to the same person.
 *
 * Invariants enforced by [ContactSets]:
 * - Every resident UUID belongs to at most one [AltIdentityGroup] (making cycles impossible).
 * - [primaryResidentId] is always a canonical lowercase UUID present in [memberIds].
 * - Every persisted group has at least 2 distinct valid resident UUIDs and at most
 *   [ContactSets.MAX_MEMBERS_PER_ALT_GROUP] members.
 */
@Serializable
data class AltIdentityGroup(
    val id: String,
    val label: String = "",
    /** Canonical lowercase UUID string of the primary resident for this alt group. */
    val primaryResidentId: String,
    /** Canonical lowercase UUID strings of all linked residents (including [primaryResidentId]). */
    val memberIds: List<String> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

internal object ContactSetIdentityReducer {
    const val MAX_ALT_GROUPS = 256
    const val MAX_MEMBERS_PER_ALT_GROUP = 16
    const val MAX_ALT_GROUP_LABEL_LENGTH = 48
    const val MAX_NOTES = 2000
    const val MAX_NOTE_LENGTH = 500

    fun sanitizeLabel(raw: String?): String = raw.orEmpty()
        .replace('\n', ' ')
        .replace('\r', ' ')
        .trim()
        .take(MAX_ALT_GROUP_LABEL_LENGTH)

    fun sanitizeNote(raw: String?): String = raw.orEmpty()
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .trim()
        .take(MAX_NOTE_LENGTH)

    fun sanitizeAltGroups(
        rawGroups: List<AltIdentityGroup>,
        now: Long,
    ): List<AltIdentityGroup> {
        val seenGroupIds = HashSet<String>()
        val assignedMembers = HashSet<String>()
        val result = ArrayList<AltIdentityGroup>()
        for (group in rawGroups) {
            if (result.size >= MAX_ALT_GROUPS) break
            val cleanId = group.id.trim().take(64)
            if (cleanId.isEmpty() || !seenGroupIds.add(cleanId)) continue

            val cleanMembers = LinkedHashSet<String>()
            val normalizedPrimary = ContactSets.normalizeUuid(group.primaryResidentId)
            if (normalizedPrimary != null && normalizedPrimary !in assignedMembers) {
                cleanMembers.add(normalizedPrimary)
            }
            for (rawMember in group.memberIds) {
                if (cleanMembers.size >= MAX_MEMBERS_PER_ALT_GROUP) break
                val normalized = ContactSets.normalizeUuid(rawMember) ?: continue
                if (normalized in assignedMembers) continue
                cleanMembers.add(normalized)
            }
            if (cleanMembers.size < 2) continue
            assignedMembers.addAll(cleanMembers)
            val resolvedPrimary = if (normalizedPrimary != null && normalizedPrimary in cleanMembers) {
                normalizedPrimary
            } else {
                cleanMembers.first()
            }
            result.add(
                AltIdentityGroup(
                    id = cleanId,
                    label = sanitizeLabel(group.label),
                    primaryResidentId = resolvedPrimary,
                    memberIds = cleanMembers.toList(),
                    createdAt = if (group.createdAt > 0L) group.createdAt else now,
                    updatedAt = if (group.updatedAt > 0L) group.updatedAt else now,
                ),
            )
        }
        return result
    }

    fun sanitizeNotes(rawNotes: Map<String, String>): Map<String, String> {
        val sanitized = LinkedHashMap<String, String>()
        for ((rawId, rawNote) in rawNotes) {
            if (sanitized.size >= MAX_NOTES) break
            val normalizedId = ContactSets.normalizeUuid(rawId) ?: continue
            val cleanNote = sanitizeNote(rawNote)
            if (cleanNote.isEmpty()) continue
            sanitized[normalizedId] = cleanNote
        }
        return sanitized
    }

    fun altGroupFor(
        state: ContactSetState,
        residentId: UUID?,
    ): AltIdentityGroup? {
        val key = ContactSets.normalizeUuid(residentId) ?: return null
        return state.altGroups.firstOrNull { key in it.memberIds }
    }

    fun linkedAltsFor(
        state: ContactSetState,
        residentId: UUID?,
    ): List<UUID> {
        val key = ContactSets.normalizeUuid(residentId) ?: return emptyList()
        val group = state.altGroups.firstOrNull { key in it.memberIds } ?: return emptyList()
        return group.memberIds.mapNotNull { memberKey ->
            if (memberKey == key) return@mapNotNull null
            runCatching { UUID.fromString(memberKey) }.getOrNull()
        }
    }

    fun ownNoteFor(
        state: ContactSetState,
        residentId: UUID?,
    ): String? {
        val key = ContactSets.normalizeUuid(residentId) ?: return null
        return state.notes[key]?.takeIf { it.isNotBlank() }
    }

    fun resolvedNoteFor(
        state: ContactSetState,
        residentId: UUID?,
    ): String? {
        val key = ContactSets.normalizeUuid(residentId) ?: return null
        val own = state.notes[key]?.takeIf { it.isNotBlank() }
        if (own != null) return own
        val group = state.altGroups.firstOrNull { key in it.memberIds } ?: return null
        val primaryNote = state.notes[group.primaryResidentId]?.takeIf { it.isNotBlank() }
        if (primaryNote != null) return primaryNote
        for (memberKey in group.memberIds) {
            if (memberKey == key || memberKey == group.primaryResidentId) continue
            val memberNote = state.notes[memberKey]?.takeIf { it.isNotBlank() }
            if (memberNote != null) return memberNote
        }
        return null
    }

    fun linkAlt(
        state: ContactSetState,
        residentId: UUID,
        altId: UUID,
        label: String? = null,
        id: String = UUID.randomUUID().toString(),
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        val primaryKey = ContactSets.normalizeUuid(residentId) ?: return state
        val altKey = ContactSets.normalizeUuid(altId) ?: return state
        if (primaryKey == altKey) return state

        val cleanLabel = sanitizeLabel(label)
        val groupAIdx = state.altGroups.indexOfFirst { primaryKey in it.memberIds }
        val groupBIdx = state.altGroups.indexOfFirst { altKey in it.memberIds }

        return when {
            groupAIdx < 0 && groupBIdx < 0 -> {
                if (state.altGroups.size >= MAX_ALT_GROUPS) return state
                val cleanId = id.trim().take(64).ifEmpty { UUID.randomUUID().toString() }
                if (state.altGroups.any { it.id == cleanId }) return state
                val created = AltIdentityGroup(
                    id = cleanId,
                    label = cleanLabel,
                    primaryResidentId = primaryKey,
                    memberIds = listOf(primaryKey, altKey),
                    createdAt = now,
                    updatedAt = now,
                )
                state.copy(altGroups = state.altGroups + created)
            }

            groupAIdx >= 0 && groupBIdx < 0 -> {
                val current = state.altGroups[groupAIdx]
                if (altKey in current.memberIds || current.memberIds.size >= MAX_MEMBERS_PER_ALT_GROUP) {
                    return state
                }
                val updated = current.copy(
                    label = cleanLabel.ifEmpty { current.label },
                    memberIds = current.memberIds + altKey,
                    updatedAt = now,
                )
                val next = state.altGroups.toMutableList().apply { this[groupAIdx] = updated }
                state.copy(altGroups = next)
            }

            groupAIdx < 0 && groupBIdx >= 0 -> {
                val current = state.altGroups[groupBIdx]
                if (primaryKey in current.memberIds || current.memberIds.size >= MAX_MEMBERS_PER_ALT_GROUP) {
                    return state
                }
                val updated = current.copy(
                    label = cleanLabel.ifEmpty { current.label },
                    memberIds = current.memberIds + primaryKey,
                    updatedAt = now,
                )
                val next = state.altGroups.toMutableList().apply { this[groupBIdx] = updated }
                state.copy(altGroups = next)
            }

            groupAIdx == groupBIdx -> {
                val current = state.altGroups[groupAIdx]
                if (cleanLabel.isEmpty() || cleanLabel == current.label) return state
                val updated = current.copy(label = cleanLabel, updatedAt = now)
                val next = state.altGroups.toMutableList().apply { this[groupAIdx] = updated }
                state.copy(altGroups = next)
            }

            else -> {
                // Merge two distinct disjoint groups into groupA without creating cycles.
                val groupA = state.altGroups[groupAIdx]
                val groupB = state.altGroups[groupBIdx]
                val mergedMembers = LinkedHashSet<String>(groupA.memberIds.size + groupB.memberIds.size).apply {
                    addAll(groupA.memberIds)
                    for (m in groupB.memberIds) {
                        if (size >= MAX_MEMBERS_PER_ALT_GROUP) break
                        add(m)
                    }
                }.toList()
                val mergedLabel = cleanLabel.ifEmpty { groupA.label.ifEmpty { groupB.label } }
                val merged = groupA.copy(
                    label = mergedLabel,
                    memberIds = mergedMembers,
                    updatedAt = now,
                )
                val next = ArrayList<AltIdentityGroup>(state.altGroups.size - 1)
                for (i in state.altGroups.indices) {
                    when (i) {
                        groupAIdx -> next.add(merged)
                        groupBIdx -> continue
                        else -> next.add(state.altGroups[i])
                    }
                }
                state.copy(altGroups = next)
            }
        }
    }

    fun unlinkAlt(
        state: ContactSetState,
        residentId: UUID,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        val key = ContactSets.normalizeUuid(residentId) ?: return state
        val idx = state.altGroups.indexOfFirst { key in it.memberIds }
        if (idx < 0) return state
        val current = state.altGroups[idx]
        val remaining = current.memberIds.filterNot { it == key }
        val next = state.altGroups.toMutableList()
        if (remaining.size < 2) {
            next.removeAt(idx)
        } else {
            val nextPrimary = if (current.primaryResidentId == key) remaining.first() else current.primaryResidentId
            next[idx] = current.copy(
                primaryResidentId = nextPrimary,
                memberIds = remaining,
                updatedAt = now,
            )
        }
        return state.copy(altGroups = next)
    }

    fun restoreAltGroup(
        state: ContactSetState,
        priorGroup: AltIdentityGroup,
        unlinkedResidentId: UUID,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        val unlinkedKey = ContactSets.normalizeUuid(unlinkedResidentId) ?: return state
        if (priorGroup.memberIds.size < 2 ||
            unlinkedKey !in priorGroup.memberIds ||
            priorGroup.primaryResidentId !in priorGroup.memberIds
        ) {
            return state
        }
        // Abort if the unlinked resident has already been linked into any alt group during the undo window.
        if (state.altGroups.any { unlinkedKey in it.memberIds }) {
            return state
        }

        val expectedRemaining = priorGroup.memberIds.filterNot { it == unlinkedKey }
        val restored = priorGroup.copy(updatedAt = now)
        if (expectedRemaining.size < 2) {
            // Prior 2-member group was deleted on unlink; restore only if none of its members or id were reused.
            if (state.altGroups.size >= MAX_ALT_GROUPS) return state
            if (state.altGroups.any { it.id == priorGroup.id }) return state
            val memberSet = priorGroup.memberIds.toHashSet()
            if (state.altGroups.any { group -> group.memberIds.any { it in memberSet } }) {
                return state
            }
            return state.copy(altGroups = state.altGroups + restored)
        }

        // Prior 3+-member group remained after unlink; restore only if that group was not otherwise modified.
        val idx = state.altGroups.indexOfFirst { it.id == priorGroup.id }
        if (idx < 0) return state
        val current = state.altGroups[idx]
        val expectedPrimaryAfterUnlink = if (priorGroup.primaryResidentId == unlinkedKey) {
            expectedRemaining.first()
        } else {
            priorGroup.primaryResidentId
        }
        if (current.memberIds != expectedRemaining ||
            current.label != priorGroup.label ||
            current.primaryResidentId != expectedPrimaryAfterUnlink
        ) {
            return state
        }
        val memberSet = priorGroup.memberIds.toHashSet()
        val hasConflictInOtherGroup = state.altGroups.withIndex().any { (otherIdx, group) ->
            otherIdx != idx && group.memberIds.any { it in memberSet }
        }
        if (hasConflictInOtherGroup) return state
        val next = state.altGroups.toMutableList().apply { this[idx] = restored }
        return state.copy(altGroups = next)
    }

    fun setAltGroupPrimary(
        state: ContactSetState,
        groupId: String,
        primaryResidentId: UUID,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        val key = ContactSets.normalizeUuid(primaryResidentId) ?: return state
        val idx = state.altGroups.indexOfFirst { it.id == groupId }
        if (idx < 0) return state
        val current = state.altGroups[idx]
        if (key !in current.memberIds || current.primaryResidentId == key) return state
        val next = state.altGroups.toMutableList().apply {
            this[idx] = current.copy(primaryResidentId = key, updatedAt = now)
        }
        return state.copy(altGroups = next)
    }

    fun setAltGroupLabel(
        state: ContactSetState,
        groupId: String,
        label: String?,
        now: Long = System.currentTimeMillis(),
    ): ContactSetState {
        val idx = state.altGroups.indexOfFirst { it.id == groupId }
        if (idx < 0) return state
        val current = state.altGroups[idx]
        val clean = sanitizeLabel(label)
        if (current.label == clean) return state
        val next = state.altGroups.toMutableList().apply {
            this[idx] = current.copy(label = clean, updatedAt = now)
        }
        return state.copy(altGroups = next)
    }

    fun setNote(
        state: ContactSetState,
        residentId: UUID,
        note: String?,
    ): ContactSetState {
        val key = ContactSets.normalizeUuid(residentId) ?: return state
        val clean = sanitizeNote(note)
        if (clean.isEmpty()) {
            if (key !in state.notes) return state
            val next = LinkedHashMap(state.notes).apply { remove(key) }
            return state.copy(notes = next)
        }
        if (key !in state.notes && state.notes.size >= MAX_NOTES) return state
        if (state.notes[key] == clean) return state
        val next = LinkedHashMap(state.notes).apply { put(key, clean) }
        return state.copy(notes = next)
    }
}
