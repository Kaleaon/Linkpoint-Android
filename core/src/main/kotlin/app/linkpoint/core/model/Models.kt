package app.linkpoint.core.model

import java.util.UUID

enum class ChatKind { LOCAL, IM, OBJECT_IM, SYSTEM }

/** One line of conversation. Everything here came from the grid or the resident; nothing is invented. */
data class ChatEntry(
    val id: Long,
    val kind: ChatKind,
    val fromId: UUID?,
    val fromName: String,
    val text: String,
    /** Local chat: 0 whisper, 1 say, 2 shout. */
    val chatType: Int = 1,
    /** IM conversation key (the IM session id); null for local chat. */
    val sessionId: UUID? = null,
    val outgoing: Boolean = false,
    val timestampMs: Long,
)

data class Friend(val id: UUID, val name: String?, val online: Boolean?, val rightsGiven: Int, val rightsHas: Int)

/** A nearby avatar from the simulator's coarse location list. Positions are region metres; z is quantised to 4 m. */
data class NearbyAvatar(val id: UUID, val name: String?, val x: Int, val y: Int, val z: Int, val distance: Double?)

data class RegionInfo(
    val name: String?,
    val access: Int?,
    val handle: Long,
    val position: FloatArray?,
    /** Region water level in metres, from the region handshake. */
    val waterHeight: Float? = null,
    val terrain: TerrainInfo? = null,
) {
    /** Region grid coordinates (region index, not metres) from the region handle. */
    val gridX: Int get() = ((handle ushr 32) / 256).toInt()
    val gridY: Int get() = ((handle and 0xFFFFFFFFL) / 256).toInt()
}

/** Terrain texturing parameters from the region handshake. */
class TerrainInfo(val detailTextureIds: List<UUID>, val startHeights: FloatArray, val heightRanges: FloatArray)

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, LOGGING_OUT }

sealed class ViewerNotice {
    data class Teleport(val text: String) : ViewerNotice()
    data class Disconnected(val reason: String) : ViewerNotice()
    data class Error(val text: String) : ViewerNotice()
}

data class InventoryFolder(val id: UUID, val parentId: UUID?, val name: String, val typeDefault: Int, val version: Int)

data class InventoryItem(
    val id: UUID, val parentId: UUID, val name: String,
    /** Asset type: 0 texture, 1 sound, 3 landmark, 5 clothing, 6 object, 7 notecard, 10 script, 13 body part, 20 animation, 21 gesture, 49 mesh. */
    val assetType: Int, val invType: Int, val description: String, val assetId: UUID?,
)

/** The resident's inventory as far as it has been fetched: the folder tree from login plus folder contents on demand. */
data class InventoryState(
    val rootId: UUID? = null,
    val folders: Map<UUID, InventoryFolder> = emptyMap(),
    val items: Map<UUID, List<InventoryItem>> = emptyMap(),
    /** Folders whose contents have been fetched. */
    val loaded: Set<UUID> = emptySet(),
) {
    fun children(folder: UUID): List<InventoryFolder> = folders.values.filter { it.parentId == folder }.sortedBy { it.name.lowercase() }
}

data class GroupInfo(val id: UUID, val name: String, val acceptNotices: Boolean)

data class ParcelInfo(
    val localId: Int, val name: String, val description: String, val areaSqm: Int, val ownerId: UUID?,
    val maxPrims: Int?, val totalPrims: Int?, val musicUrl: String, val mediaUrl: String,
    /** The parcel's media settings, or null when it has no media. */
    val media: ParcelMedia? = null,
)

/** A parcel's media: [url] is a stream or page, [mediaId] is the texture the media replaces on objects that use it. */
data class ParcelMedia(
    val url: String, val mediaId: UUID?, val autoScale: Boolean, val type: String, val description: String,
    val width: Int, val height: Int, val loop: Boolean,
) {
    /** True when the type or address says this is sound only (an Internet radio stream) rather than video or a page. */
    val isAudioOnly: Boolean get() = type.startsWith("audio/", true) || url.substringBefore('?').lowercase().let { u -> listOf(".mp3", ".ogg", ".aac", ".m3u", ".pls").any { u.endsWith(it) } }
}

enum class MediaState { STOPPED, PLAYING, PAUSED }

/** What the simulator has told us about playback of the parcel media (ParcelMediaCommandMessage). */
data class MediaPlayback(val state: MediaState = MediaState.STOPPED, val timeSeconds: Float = 0f, val loop: Boolean = false)

data class AvatarProfile(val id: UUID, val about: String, val bornOn: String, val partnerId: UUID?, val profileUrl: String, val flags: Long)

/** Something another resident asked of us that needs an answer. */
sealed class PendingOffer {
    abstract val id: UUID
    abstract val fromName: String
    abstract val text: String
    data class Lure(override val id: UUID, override val fromName: String, override val text: String) : PendingOffer()
    data class Friend(override val id: UUID, override val fromName: String, override val text: String) : PendingOffer()
}

/**
 * A script dialog an object is showing us (llDialog), or a text box (llTextBox) when one of
 * the button labels is [TEXT_BOX_MARKER] — the behaviour follows the official viewer's
 * dialog handling, as in React-Linkpoint's interactions layer: the typed text is sent back
 * as the label of the marker button. Nothing here is invented: an instance exists only
 * because the simulator sent the ScriptDialog message.
 */
data class ScriptDialog(
    val objectId: UUID,
    val objectName: String,
    /** The object owner's name, first and last joined as the simulator sent them. */
    val ownerName: String,
    val message: String,
    /** The chat channel the script listens on; the reply is addressed to it. */
    val channel: Int,
    val imageId: UUID,
    /** Button labels in wire order, including the text-box marker when present. */
    val buttons: List<String>,
    /** The owner's agent id when the simulator sent the OwnerData block, else null. */
    val ownerId: UUID? = null,
    val receivedAt: Long = 0,
) {
    /** Index of the text-box marker button, or -1 for an ordinary button dialog. */
    val textBoxIndex: Int get() = buttons.indexOf(TEXT_BOX_MARKER)
    val isTextBox: Boolean get() = textBoxIndex >= 0
    /** Labels offered as buttons; the text-box marker is a prompt for typed text, not a choice. */
    val visibleButtons: List<String> get() =
        if (isTextBox) buttons.filterIndexed { i, _ -> i != textBoxIndex } else buttons

    companion object {
        /** The button label a script uses (llTextBox) to ask for typed text instead of a choice. */
        const val TEXT_BOX_MARKER = "!!llTextBox!!"
        /**
         * Longest reply label in UTF-8 bytes: a ScriptDialogReply label is a Variable 1
         * field, and the wire writer adds a NUL terminator inside the same 255-byte budget.
         */
        const val MAX_REPLY_BYTES = 254
    }
}

enum class TeleportPhase {
    INITIATING,
    CONTACTING,
    PREPARING,
    ARRIVING,
    COMPLETED,
    FAILED,
    CANCELLED;

    val wireName: String get() = name.lowercase()
}

/** Active teleport session state for mobile modal overlay and visual progress indicators. */
data class TeleportSessionState(
    val active: Boolean = true,
    val destination: String,
    val regionName: String? = null,
    val phase: TeleportPhase = TeleportPhase.INITIATING,
    val stepPercent: Int = 10,
    val statusText: String = "",
    val error: String? = null,
    val startedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    /**
     * Monotonic id of the teleport attempt this state belongs to, stamped by
     * [ViewerSession.startTeleportSession] (session 236, all-effects audit).
     * Async failures carry the attempt id they belong to and only mark the
     * session FAILED when it still matches — a stale attempt's failure can
     * no longer clobber a newer retry's session. 0 = unstamped (legacy).
     */
    val attemptId: Long = 0,
)
