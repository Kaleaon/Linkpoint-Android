package app.linkpoint.core

import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import java.util.UUID

internal class BudgetEviction {
    var removedGroupSessions: MutableList<UUID>? = null
    var removedConferenceSessions: MutableList<UUID>? = null
    var trimmedGroupEntries: MutableList<Pair<UUID, List<GroupChatEntry>>>? = null
    var trimmedConferenceEntries: MutableList<Pair<UUID, List<ConferenceChatEntry>>>? = null

    fun addRemovedGroupSession(groupId: UUID) {
        val list = removedGroupSessions ?: ArrayList<UUID>(2).also { removedGroupSessions = it }
        val _ = list.add(groupId)
    }

    fun addRemovedConferenceSession(confId: UUID) {
        val list = removedConferenceSessions ?: ArrayList<UUID>(2).also { removedConferenceSessions = it }
        val _ = list.add(confId)
    }

    fun addTrimmedGroupEntries(groupId: UUID, entries: List<GroupChatEntry>) {
        if (entries.isEmpty()) return
        val list = trimmedGroupEntries ?: ArrayList<Pair<UUID, List<GroupChatEntry>>>(2).also { trimmedGroupEntries = it }
        val _ = list.add(groupId to entries)
    }

    fun addTrimmedConferenceEntries(confId: UUID, entries: List<ConferenceChatEntry>) {
        if (entries.isEmpty()) return
        val list = trimmedConferenceEntries ?: ArrayList<Pair<UUID, List<ConferenceChatEntry>>>(2).also { trimmedConferenceEntries = it }
        val _ = list.add(confId to entries)
    }
}
