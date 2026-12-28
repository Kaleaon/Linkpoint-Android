package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.SceneStore
import java.util.UUID

/** Active chat thread selection routed to the contextual Chat detail inspector. */
sealed interface ChatDetailSelection {
    data object Local : ChatDetailSelection

    /** User is browsing the IM/conference inbox list with no active thread selected. */
    data object BrowsingImList : ChatDetailSelection

    /** User is browsing the Group chat list with no active group thread selected. */
    data object BrowsingGroupList : ChatDetailSelection

    data class Im(
        val peerId: UUID,
        val peerName: String,
    ) : ChatDetailSelection

    data class Conference(
        val sessionId: UUID,
        val name: String,
    ) : ChatDetailSelection

    data class Group(
        val groupId: UUID,
        val groupName: String,
    ) : ChatDetailSelection
}

/** Stable per-thread storage key for scoping composer drafts to the active [ChatDetailSelection]. */
fun ChatDetailSelection.draftStorageKey(): String = when (this) {
    ChatDetailSelection.Local -> "local"
    ChatDetailSelection.BrowsingImList -> "browsing:im"
    ChatDetailSelection.BrowsingGroupList -> "browsing:group"
    is ChatDetailSelection.Im -> "im:$peerId"
    is ChatDetailSelection.Conference -> "conference:$sessionId"
    is ChatDetailSelection.Group -> "group:$groupId"
}

/** Default maximum number of recent messages displayed by [ChatDetailInspector]. */
const val DEFAULT_CHAT_DETAIL_MESSAGE_LIMIT = 8

/** Lightweight, immutable display model for a message rendered in [ChatDetailInspector]. */
@Immutable
data class ChatDetailMessage(
    val fromName: String,
    val text: String,
    val timestampMs: Long,
)

/**
 * Resolves up to [maxMessages] most recent messages in chronological order for [selection] across
 * local/IM [chat], [conferenceChat], and [groupChat] streams.
 *
 * One-to-one IM threads derive their session key via [Messages.imSessionId] when [selfId] is
 * available, falling back safely to [ChatDetailSelection.Im.peerId] when disconnected.
 */
fun selectChatDetailMessages(
    selection: ChatDetailSelection,
    chat: List<ChatEntry>,
    conferenceChat: Map<UUID, List<ConferenceChatEntry>>,
    groupChat: Map<UUID, List<GroupChatEntry>>,
    selfId: UUID?,
    maxMessages: Int = DEFAULT_CHAT_DETAIL_MESSAGE_LIMIT,
): List<ChatDetailMessage> {
    if (maxMessages <= 0) return emptyList()
    return when (selection) {
        ChatDetailSelection.BrowsingImList,
        ChatDetailSelection.BrowsingGroupList,
        -> emptyList()

        ChatDetailSelection.Local ->
            chat
                .asSequence()
                .filter { it.kind == ChatKind.LOCAL || it.kind == ChatKind.OBJECT_IM }
                .toList()
                .takeLast(maxMessages)
                .map { entry ->
                    ChatDetailMessage(
                        fromName = entry.fromName,
                        text = entry.text,
                        timestampMs = entry.timestampMs,
                    )
                }

        is ChatDetailSelection.Im -> {
            val expectedSessionId = selfId?.let { Messages.imSessionId(it, selection.peerId) }
                ?: selection.peerId
            chat
                .asSequence()
                .filter { it.kind == ChatKind.IM && it.sessionId == expectedSessionId }
                .toList()
                .takeLast(maxMessages)
                .map { entry ->
                    ChatDetailMessage(
                        fromName = entry.fromName,
                        text = entry.text,
                        timestampMs = entry.timestampMs,
                    )
                }
        }

        is ChatDetailSelection.Conference -> conferenceChat[selection.sessionId]
            .orEmpty()
            .takeLast(maxMessages)
            .map { entry ->
                ChatDetailMessage(
                    fromName = entry.fromName,
                    text = entry.text,
                    timestampMs = entry.timestampMs,
                )
            }

        is ChatDetailSelection.Group -> groupChat[selection.groupId]
            .orEmpty()
            .takeLast(maxMessages)
            .map { entry ->
                ChatDetailMessage(
                    fromName = entry.fromName,
                    text = entry.text,
                    timestampMs = entry.timestampMs,
                )
            }
    }
}

/** One-shot request from [InventoryDetailInspector] asking [InventoryScreen] to open an item. */
data class InventoryOpenItemRequest(
    val itemId: UUID,
    val nonce: Long,
)

/** Active mute or blocked-sound selection routed to the contextual Mute List detail inspector. */
sealed interface MuteDetailSelection {
    data class Mute(
        val id: UUID,
        val name: String,
        val type: MuteType,
    ) : MuteDetailSelection

    data class Sound(
        val id: UUID,
        val isPermanent: Boolean,
    ) : MuteDetailSelection
}

/**
 * Shared, typed split selection state holder coordinating primary list screens and contextual
 * detail inspectors inside [NonWorldSplitHost].
 *
 * Primary screens check [isSplitDetailPaneActive] before publishing selections so single-pane
 * phone layouts (`< 600.dp`) and non-split windows preserve existing modal detail sheet behavior
 * unchanged, while wide horizontal, foldable, and portrait-stacked splits route taps directly to
 * the visible detail inspector.
 */
@Stable
class NonWorldSplitSelectionState {
    /**
     * True when [NonWorldSplitHost] is currently rendering any secondary pane (either a contextual
     * detail inspector or [PersistentRadarMapPane]).
     */
    var isSplitSecondaryPaneVisible: Boolean by mutableStateOf(false)

    /**
     * True when hosted inside a visible wide or foldable [NonWorldSplitHost] whose active
     * destination routes selections to a contextual detail inspector.
     */
    var isSplitDetailPaneActive: Boolean by mutableStateOf(false)

    var selectedChatThread: ChatDetailSelection by mutableStateOf(ChatDetailSelection.Local)
        private set

    /**
     * True while the primary [ChatScreen] is rendering the full Local Chat transcript and composer,
     * signalling [ChatDetailInspector] not to render a duplicate Local Chat transcript or composer.
     */
    var isPrimaryLocalChatActive: Boolean by mutableStateOf(false)

    /**
     * True while the primary [GroupsChat] pane is rendering an open Group chat transcript and
     * composer, signalling [ChatDetailInspector] not to duplicate them side-by-side.
     */
    var isPrimaryGroupChatActive: Boolean by mutableStateOf(false)

    var selectedInventoryItemId: UUID? by mutableStateOf(null)
        private set

    private var inventoryOpenRequestNonce: Long = 0L

    var pendingInventoryOpenRequest: InventoryOpenItemRequest? by mutableStateOf(null)
        private set

    var selectedOutfitFolderId: UUID? by mutableStateOf(null)
        private set

    var selectedObjectLocalId: Long? by mutableStateOf(null)
        private set

    var selectedObjectSnapshot: AreaSearchItem? by mutableStateOf(null)
        private set

    var selectedParcelTabKey: String by mutableStateOf("general")
        private set

    var selectedParcelObjectOwnerId: UUID? by mutableStateOf(null)
        private set

    var selectedTransactionId: Long? by mutableStateOf(null)
        private set

    var selectedMuteEntry: MuteDetailSelection? by mutableStateOf(null)
        private set

    var selectedRadarAvatarId: UUID? by mutableStateOf(null)
        private set

    /** True while the currently selected split-pane detail target is hydrating metadata. */
    var isDetailHydrating: Boolean by mutableStateOf(false)
        private set

    fun selectChatThread(thread: ChatDetailSelection) {
        selectedChatThread = thread
    }

    fun selectInventoryItem(item: InventoryItem) {
        selectedInventoryItemId = item.id
    }

    fun selectInventoryItemId(itemId: UUID?) {
        selectedInventoryItemId = itemId
    }

    fun requestOpenInventoryItem(itemId: UUID) {
        inventoryOpenRequestNonce += 1L
        pendingInventoryOpenRequest = InventoryOpenItemRequest(
            itemId = itemId,
            nonce = inventoryOpenRequestNonce,
        )
    }

    fun consumeInventoryOpenRequest(request: InventoryOpenItemRequest) {
        if (pendingInventoryOpenRequest == request) {
            pendingInventoryOpenRequest = null
        }
    }

    fun selectOutfitFolder(folderId: UUID?) {
        selectedOutfitFolderId = folderId
    }

    fun selectObject(item: AreaSearchItem) {
        selectedObjectLocalId = item.localId
        selectedObjectSnapshot = item
    }

    fun clearObjectSelection() {
        selectedObjectLocalId = null
        selectedObjectSnapshot = null
    }

    fun selectParcelContext(
        tabKey: String,
        objectOwnerId: UUID? = selectedParcelObjectOwnerId,
    ) {
        selectedParcelTabKey = tabKey
        selectedParcelObjectOwnerId = objectOwnerId
    }

    fun selectTransaction(noticeId: Long?) {
        selectedTransactionId = noticeId
    }

    fun selectMuteEntry(entry: MuteEntry) {
        selectedMuteEntry = MuteDetailSelection.Mute(
            id = entry.id,
            name = entry.name,
            type = entry.type,
        )
    }

    fun selectBlockedSound(
        soundId: UUID,
        isPermanent: Boolean,
    ) {
        selectedMuteEntry = MuteDetailSelection.Sound(
            id = soundId,
            isPermanent = isPermanent,
        )
    }

    fun clearMuteSelection() {
        selectedMuteEntry = null
    }

    fun selectRadarAvatar(avatarId: UUID?) {
        selectedRadarAvatarId = avatarId
    }

    fun updateDetailHydrating(hydrating: Boolean) {
        isDetailHydrating = hydrating
    }

    /** Clears all destination selections (used on account switch or disconnect). */
    fun clearAll() {
        selectedChatThread = ChatDetailSelection.Local
        isPrimaryLocalChatActive = false
        isPrimaryGroupChatActive = false
        selectedInventoryItemId = null
        pendingInventoryOpenRequest = null
        selectedOutfitFolderId = null
        selectedObjectLocalId = null
        selectedObjectSnapshot = null
        selectedParcelTabKey = "general"
        selectedParcelObjectOwnerId = null
        selectedTransactionId = null
        selectedMuteEntry = null
        selectedRadarAvatarId = null
        isDetailHydrating = false
    }

    /** Clears any selected inventory item or outfit folder that no longer exists in [inventory]. */
    fun pruneStaleInventory(inventory: InventoryState) {
        selectedInventoryItemId?.let { id ->
            if (inventory.findItem(id) == null) {
                selectedInventoryItemId = null
            }
        }
        pendingInventoryOpenRequest?.let { req ->
            if (inventory.findItem(req.itemId) == null) {
                pendingInventoryOpenRequest = null
            }
        }
        selectedOutfitFolderId?.let { folderId ->
            if (folderId !in inventory.folders) {
                selectedOutfitFolderId = null
            }
        }
    }

    /** Clears a selected object if it is no longer present in [scene]. */
    fun pruneStaleObject(scene: SceneStore) {
        val localId = selectedObjectLocalId ?: return
        if (scene.get(localId) == null) {
            clearObjectSelection()
        }
    }

    /** Clears a selected transaction if it is no longer present in [notices]. */
    fun pruneStaleTransaction(notices: List<PaymentNotice>) {
        val id = selectedTransactionId ?: return
        if (notices.none { it.id == id }) {
            selectedTransactionId = null
        }
    }

    /** Clears a selected mute or blocked sound entry if it has been unblocked/removed. */
    fun pruneStaleMute(
        mutes: List<MuteEntry>,
        blacklist: AssetBlacklistSnapshot,
    ) {
        when (val current = selectedMuteEntry) {
            is MuteDetailSelection.Mute -> {
                val stillPresent = mutes.any {
                    it.id == current.id && it.name == current.name && it.type == current.type
                }
                if (!stillPresent) {
                    selectedMuteEntry = null
                }
            }

            is MuteDetailSelection.Sound -> {
                val entries = if (current.isPermanent) {
                    blacklist.permanentEntries
                } else {
                    blacklist.temporaryEntries
                }
                val stillPresent = entries.any {
                    it.type == AssetBlacklistType.SOUND && it.id == current.id
                }
                if (!stillPresent) {
                    selectedMuteEntry = null
                }
            }

            null -> Unit
        }
    }
}

/**
 * CompositionLocal providing the active [NonWorldSplitSelectionState] to primary list screens
 * hosted inside [NonWorldSplitHost]. Returns `null` on single-pane phone layouts.
 */
val LocalNonWorldSplitSelection = compositionLocalOf<NonWorldSplitSelectionState?> { null }
