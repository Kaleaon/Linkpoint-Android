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
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.SceneStore
import java.util.UUID

/** Active chat thread selection routed to the contextual Chat detail inspector. */
sealed interface ChatDetailSelection {
    data object Local : ChatDetailSelection

    data object ImList : ChatDetailSelection

    data object GroupList : ChatDetailSelection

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
    ChatDetailSelection.ImList -> "im_list"
    ChatDetailSelection.GroupList -> "group_list"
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
        ChatDetailSelection.ImList,
        ChatDetailSelection.GroupList,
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

/** Composite selection key for Parcel split-pane context, tracking both tab and object owner. */
@Immutable
data class ParcelDetailSelectionKey(
    val tabKey: String,
    val objectOwnerId: UUID?,
)

/** Active subview inside Outfits & Appearance routed to [OutfitsDetailInspector]. */
enum class OutfitsDetailSubView(val subViewId: String) {
    WORN("outfits"),
    SAVED("saved"),
    STARTERS("starters"),
    FAVORITES("favorites"),
    APPEARANCE("appearance"),
    BOM_LAYERS("bom"),
    ;

    companion object {
        fun fromScreenState(
            activeSubView: String,
            showLayerManager: Boolean = false,
        ): OutfitsDetailSubView = when (activeSubView) {
            "favorites" -> FAVORITES

            "appearance" -> APPEARANCE

            "outfits", "saved", "starters" -> if (showLayerManager) {
                BOM_LAYERS
            } else {
                when (activeSubView) {
                    "saved" -> SAVED
                    "starters" -> STARTERS
                    else -> WORN
                }
            }

            else -> APPEARANCE
        }
    }
}

/** Active entity selection routed to [OutfitsDetailInspector]. */
sealed interface OutfitsDetailSelection {
    data class WornWearableItem(
        val itemId: UUID,
        val wearableType: WearableType,
    ) : OutfitsDetailSelection

    data class WornAttachmentItem(
        val attachmentKey: String,
        val itemId: UUID?,
        val localId: Long?,
    ) : OutfitsDetailSelection

    data class SavedOutfit(
        val folderId: UUID,
    ) : OutfitsDetailSelection

    data class StarterOutfit(
        val folderId: UUID,
    ) : OutfitsDetailSelection

    data class FavoriteWearable(
        val linkItemId: UUID,
        val targetItemId: UUID,
    ) : OutfitsDetailSelection

    data class AppearanceSlot(
        val wearableType: WearableType,
        val itemId: UUID?,
    ) : OutfitsDetailSelection

    data class BomChannel(
        val bakedSlot: Int,
    ) : OutfitsDetailSelection
}

/** Returns true when this entity selection belongs to [subView]. */
fun OutfitsDetailSelection.belongsTo(subView: OutfitsDetailSubView): Boolean = when (this) {
    is OutfitsDetailSelection.WornWearableItem,
    is OutfitsDetailSelection.WornAttachmentItem,
    -> subView == OutfitsDetailSubView.WORN

    is OutfitsDetailSelection.SavedOutfit -> subView == OutfitsDetailSubView.SAVED

    is OutfitsDetailSelection.StarterOutfit -> subView == OutfitsDetailSubView.STARTERS

    is OutfitsDetailSelection.FavoriteWearable -> subView == OutfitsDetailSubView.FAVORITES

    is OutfitsDetailSelection.AppearanceSlot -> subView == OutfitsDetailSubView.APPEARANCE

    is OutfitsDetailSelection.BomChannel -> subView == OutfitsDetailSubView.BOM_LAYERS
}

/** Composite selection key for Outfits split-pane context, tracking active subview and entity selection. */
@Immutable
data class OutfitsDetailSelectionKey(
    val subView: OutfitsDetailSubView,
    val selection: OutfitsDetailSelection?,
)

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

    var selectedInventoryItemId: UUID? by mutableStateOf(null)
        private set

    private var inventoryOpenRequestNonce: Long = 0L

    var pendingInventoryOpenRequest: InventoryOpenItemRequest? by mutableStateOf(null)
        private set

    var activeOutfitsSubView: OutfitsDetailSubView by mutableStateOf(OutfitsDetailSubView.WORN)
        private set

    var selectedOutfitsDetail: OutfitsDetailSelection? by mutableStateOf(null)
        private set

    var selectedOutfitFolderId: UUID? by mutableStateOf(null)
        private set

    val selectedOutfitsKey: OutfitsDetailSelectionKey
        get() = OutfitsDetailSelectionKey(
            subView = activeOutfitsSubView,
            selection = selectedOutfitsDetail,
        )

    var selectedObjectLocalId: Long? by mutableStateOf(null)
        private set

    var selectedObjectSnapshot: AreaSearchItem? by mutableStateOf(null)
        private set

    var selectedParcelTabKey: String by mutableStateOf("general")
        private set

    var selectedParcelObjectOwnerId: UUID? by mutableStateOf(null)
        private set

    val selectedParcelKey: ParcelDetailSelectionKey
        get() = ParcelDetailSelectionKey(
            tabKey = selectedParcelTabKey,
            objectOwnerId = selectedParcelObjectOwnerId,
        )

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

    fun selectOutfitsSubView(subView: OutfitsDetailSubView) {
        if (activeOutfitsSubView != subView) {
            activeOutfitsSubView = subView
            val current = selectedOutfitsDetail
            if (current != null && !current.belongsTo(subView)) {
                selectedOutfitsDetail = null
            }
            if (subView != OutfitsDetailSubView.SAVED) {
                selectedOutfitFolderId = null
            }
        }
    }

    fun selectOutfitFolder(folderId: UUID?) {
        selectedOutfitFolderId = folderId
        if (folderId != null) {
            activeOutfitsSubView = OutfitsDetailSubView.SAVED
            selectedOutfitsDetail = OutfitsDetailSelection.SavedOutfit(folderId)
        } else if (selectedOutfitsDetail is OutfitsDetailSelection.SavedOutfit) {
            selectedOutfitsDetail = null
        }
    }

    fun selectStarterOutfitFolder(folderId: UUID?) {
        activeOutfitsSubView = OutfitsDetailSubView.STARTERS
        selectedOutfitFolderId = null
        selectedOutfitsDetail = folderId?.let { OutfitsDetailSelection.StarterOutfit(it) }
    }

    fun selectWornWearable(
        itemId: UUID,
        wearableType: WearableType,
    ) {
        activeOutfitsSubView = OutfitsDetailSubView.WORN
        selectedOutfitFolderId = null
        selectedOutfitsDetail = OutfitsDetailSelection.WornWearableItem(
            itemId = itemId,
            wearableType = wearableType,
        )
    }

    fun selectWornAttachment(
        attachmentKey: String,
        itemId: UUID?,
        localId: Long?,
    ) {
        activeOutfitsSubView = OutfitsDetailSubView.WORN
        selectedOutfitFolderId = null
        selectedOutfitsDetail = OutfitsDetailSelection.WornAttachmentItem(
            attachmentKey = attachmentKey,
            itemId = itemId,
            localId = localId,
        )
    }

    fun selectFavoriteWearable(
        linkItemId: UUID,
        targetItemId: UUID,
    ) {
        activeOutfitsSubView = OutfitsDetailSubView.FAVORITES
        selectedOutfitFolderId = null
        selectedOutfitsDetail = OutfitsDetailSelection.FavoriteWearable(
            linkItemId = linkItemId,
            targetItemId = targetItemId,
        )
    }

    fun selectAppearanceSlot(
        wearableType: WearableType,
        itemId: UUID?,
    ) {
        activeOutfitsSubView = OutfitsDetailSubView.APPEARANCE
        selectedOutfitFolderId = null
        selectedOutfitsDetail = OutfitsDetailSelection.AppearanceSlot(
            wearableType = wearableType,
            itemId = itemId,
        )
    }

    fun selectBomChannel(bakedSlot: Int?) {
        activeOutfitsSubView = OutfitsDetailSubView.BOM_LAYERS
        selectedOutfitFolderId = null
        selectedOutfitsDetail = bakedSlot?.let { OutfitsDetailSelection.BomChannel(it) }
    }

    fun clearOutfitsDetailSelection() {
        selectedOutfitsDetail = null
        selectedOutfitFolderId = null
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
        selectedInventoryItemId = null
        pendingInventoryOpenRequest = null
        activeOutfitsSubView = OutfitsDetailSubView.WORN
        selectedOutfitsDetail = null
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
        when (val detail = selectedOutfitsDetail) {
            is OutfitsDetailSelection.SavedOutfit -> {
                if (detail.folderId !in inventory.folders) {
                    selectedOutfitsDetail = null
                    selectedOutfitFolderId = null
                }
            }

            is OutfitsDetailSelection.StarterOutfit -> {
                if (detail.folderId !in inventory.folders) {
                    selectedOutfitsDetail = null
                }
            }

            is OutfitsDetailSelection.WornWearableItem -> {
                if (inventory.findItem(detail.itemId) == null) {
                    selectedOutfitsDetail = null
                }
            }

            is OutfitsDetailSelection.WornAttachmentItem -> {
                if (detail.itemId != null && detail.localId == null && inventory.findItem(detail.itemId) == null) {
                    selectedOutfitsDetail = null
                }
            }

            is OutfitsDetailSelection.FavoriteWearable -> {
                if (inventory.findItem(detail.linkItemId) == null) {
                    selectedOutfitsDetail = null
                }
            }

            is OutfitsDetailSelection.AppearanceSlot -> {
                if (detail.itemId != null && inventory.findItem(detail.itemId) == null) {
                    selectedOutfitsDetail = detail.copy(itemId = null)
                }
            }

            is OutfitsDetailSelection.BomChannel,
            null,
            -> Unit
        }
    }

    /** Clears a selected object if it is no longer present in [scene]. */
    fun pruneStaleObject(scene: SceneStore) {
        val localId = selectedObjectLocalId ?: return
        val current = scene.get(localId)
        val expected = selectedObjectSnapshot?.fullId
        if (current == null || (expected != null && current.fullId != expected)) {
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

/** Simulator-local IDs may be recycled; an unknown or stale UUID must never authorize a live action. */
fun matchesObjectInspectorIdentity(expected: UUID?, actual: UUID?): Boolean = expected != null && expected != UUID(0L, 0L) && expected == actual
