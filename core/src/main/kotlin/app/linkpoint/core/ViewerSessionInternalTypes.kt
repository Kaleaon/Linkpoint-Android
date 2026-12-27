package app.linkpoint.core

import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CompletableDeferred
import java.util.UUID

/** Protocol-level stage of the active teleport, for diagnosing exactly where a timeout stalled. */
internal enum class TeleportProtocolStage {
    IDLE,
    AWAITING_TELEPORT_START,
    AWAITING_TELEPORT_FINISH,
    AWAITING_DESTINATION_HANDSHAKE,
}

internal data class TrackedOutfitsLinkTarget(
    val item: InventoryItem?,
    val inTrash: Boolean,
)

internal enum class GroupSessionTransport {
    UDP_FALLBACK,
    CHAT_SESSION_REQUEST_STARTING,
    CHAT_SESSION_REQUEST_READY,
    UDP_FALLBACK_AFTER_CAP_FAILURE,
}

internal data class PendingInventoryCreation(
    val callbackId: Long,
    val transactionId: UUID,
    val syntheticItemId: UUID,
    val folderId: UUID,
    val deferred: CompletableDeferred<InventoryItem>? = null,
)

internal data class PreparedRlvaSharedFolder(
    val inventory: InventoryState,
    val allowedEntries: List<Pair<String, InventoryItem>>,
    val wearablesReady: Boolean,
)

internal data class AgentLanguageRequest(
    val generation: Long,
    val capUrl: String,
    val payload: ByteArray,
)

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
