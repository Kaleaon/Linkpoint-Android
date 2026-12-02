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
    /** Standard SL ParcelFlags bitmask (fly, scripts, build, push, voice, access/ban lists). */
    val parcelFlags: Long = 0L,
    val groupId: UUID? = null,
    val salePrice: Int = 0,
    val passPrice: Int = 0,
    val passHours: Float = 0f,
    val landingType: Int = 0,
)

/** Official Second Life ParcelFlags bits (llparcel.h). */
object ParcelFlags {
    const val ALLOW_FLY = 0x00000001L
    const val ALLOW_OTHER_SCRIPTS = 0x00000002L
    const val FOR_SALE = 0x00000008L
    const val ALLOW_LANDMARK = 0x00000010L
    const val ALLOW_TERRAFORM = 0x00000020L
    const val ALLOW_DAMAGE = 0x00000040L
    const val CREATE_OBJECTS = 0x00000080L
    const val USE_ACCESS_GROUP = 0x00000100L
    const val USE_ACCESS_LIST = 0x00000200L
    const val USE_BAN_LIST = 0x00000400L
    const val SHOW_DIRECTORY = 0x00002000L
    const val ALLOW_DEED_TO_GROUP = 0x00008000L
    const val RESTRICT_PUSHOBJECT = 0x00200000L
    const val ALLOW_ALL_OBJECT_ENTRY = 0x00800000L
    const val ALLOW_GROUP_OBJECT_ENTRY = 0x01000000L
    const val ALLOW_GROUP_SCRIPTS = 0x02000000L
    const val CREATE_GROUP_OBJECTS = 0x04000000L
    const val ALLOW_VOICE_CHAT = 0x08000000L
    const val USE_ESTATE_VOICE_CHAN = 0x10000000L
}

/** One entry in a parcel's Allowed Residents (flags=1) or Banned Residents (flags=2) list. */
data class ParcelAccessEntry(
    val agentId: UUID,
    val time: Int = 0,
    val flags: Long = 0L,
    val name: String = "",
)

/** Official Second Life `ModifyLand` (Low 124) terrain brush operations. */
enum class TerraformAction(val code: Int, val label: String) {
    FLATTEN(0, "Flatten"),
    RAISE(1, "Raise"),
    LOWER(2, "Lower"),
    SMOOTH(3, "Smooth"),
    NOISE(4, "Roughen"),
    REVERT(5, "Revert"),
}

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

/** Something another resident or scripted object asked of us that needs an explicit answer. */
sealed class PendingOffer {
    abstract val id: UUID
    abstract val fromName: String
    abstract val text: String
    data class Lure(override val id: UUID, override val fromName: String, override val text: String) : PendingOffer()
    data class Friend(override val id: UUID, override val fromName: String, override val text: String) : PendingOffer()

    /**
     * An incoming inventory offer from another resident (`dialog = 4`, [isTaskOffer] = false)
     * or a scripted in-world object (`dialog = 9`, [isTaskOffer] = true).
     */
    data class InventoryOffer(
        override val id: UUID,
        override val fromName: String,
        override val text: String,
        val fromId: UUID,
        val assetType: Int = -1,
        val objectId: UUID? = null,
        val isTaskOffer: Boolean = false,
        val fromGroup: Boolean = false,
    ) : PendingOffer() {
        val assetTypeLabel: String get() = assetTypeLabelFor(assetType)
    }

    /**
     * An incoming group invitation (`dialog = 3`). [membershipFee] is the enrollment fee in `L$`
     * decoded from the binary bucket (`0` when free to join).
     */
    data class GroupInvitation(
        override val id: UUID,
        override val fromName: String,
        override val text: String,
        val groupId: UUID,
        val groupName: String,
        val membershipFee: Int = 0,
        val roleId: UUID? = null,
        val useOfflineCap: Boolean = false,
    ) : PendingOffer()

    companion object {
        fun assetTypeLabelFor(assetType: Int): String = when (assetType) {
            0 -> "Texture"
            1 -> "Sound"
            2 -> "Calling Card"
            3 -> "Landmark"
            5 -> "Clothing"
            6 -> "Object"
            7 -> "Notecard"
            8 -> "Folder"
            10 -> "Script"
            13 -> "Body Part"
            20 -> "Animation"
            21 -> "Gesture"
            49 -> "Mesh"
            56 -> "Settings"
            57 -> "Material"
            else -> "Item"
        }
    }
}

/** One line in a group chat session (`IM_SESSION_SEND` / `ChatterBox`), kept separate from 1-to-1 resident IMs. */
data class GroupChatEntry(
    val id: Long,
    val groupId: UUID,
    val fromId: UUID?,
    val fromName: String,
    val text: String,
    val outgoing: Boolean = false,
    val timestampMs: Long,
)

enum class NoticeAttachmentState { AVAILABLE, ACCEPTED, DECLINED }

/** A received group notice (`IM_GROUP_NOTICE`, dialog = 32) with optional inventory attachment metadata. */
data class GroupNotice(
    val id: UUID,
    val groupId: UUID,
    val groupName: String,
    val senderName: String,
    val subject: String,
    val body: String,
    val timestampMs: Long,
    val hasAttachment: Boolean = false,
    val attachmentAssetType: Int? = null,
    val attachmentName: String? = null,
    val attachmentState: NoticeAttachmentState = NoticeAttachmentState.AVAILABLE,
) {
    val attachmentTypeLabel: String?
        get() = if (hasAttachment) PendingOffer.assetTypeLabelFor(attachmentAssetType ?: -1) else null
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

/** A script runtime permission request (llRequestPermissions / ScriptQuestion Low 188). */
data class ScriptPermissionPrompt(
    val taskId: UUID,
    val itemId: UUID,
    val objectName: String,
    val objectOwner: String,
    val questions: Int,
    val receivedAt: Long = 0L,
) {
    /** Human-readable list of requested LSL permission flags. */
    val permissionLabels: List<String> get() {
        val out = ArrayList<String>()
        if (questions and 0x0002 != 0) out += "Debit L$"
        if (questions and 0x0004 != 0) out += "Take Controls"
        if (questions and 0x0010 != 0) out += "Animate Avatar"
        if (questions and 0x0020 != 0) out += "Attach to Avatar"
        if (questions and 0x0100 != 0) out += "Change Links"
        if (questions and 0x0400 != 0) out += "Track Camera"
        if (questions and 0x0800 != 0) out += "Control Camera"
        if (questions and 0x1000 != 0) out += "Teleport"
        if (questions and 0x4000 != 0) out += "Override Animations"
        if (questions and 0x8000 != 0) out += "Return Objects"
        if (out.isEmpty()) out += "Script Permission (0x${questions.toString(16)})"
        return out
    }
}

/** Standard Second Life attachment point IDs (0 = Default/Last worn, 1..55). */
object AttachmentPoints {
    val ALL: List<Pair<Int, String>> = listOf(
        0 to "Default",
        1 to "Chest",
        2 to "Skull",
        3 to "Left Shoulder",
        4 to "Right Shoulder",
        5 to "Left Hand",
        6 to "Right Hand",
        7 to "Left Foot",
        8 to "Right Foot",
        9 to "Spine",
        10 to "Pelvis",
        11 to "Mouth",
        12 to "Chin",
        13 to "Left Ear",
        14 to "Right Ear",
        15 to "Left Eyeball",
        16 to "Right Eyeball",
        17 to "Nose",
        18 to "Right Upper Arm",
        19 to "Right Forearm",
        20 to "Left Upper Arm",
        21 to "Left Forearm",
        22 to "Right Hip",
        23 to "Right Upper Leg",
        24 to "Right Lower Leg",
        25 to "Left Hip",
        26 to "Left Upper Leg",
        27 to "Left Lower Leg",
        28 to "Stomach",
        29 to "Left Pec",
        30 to "Right Pec",
        31 to "HUD Center 2",
        32 to "HUD Top Right",
        33 to "HUD Top",
        34 to "HUD Top Left",
        35 to "HUD Center",
        36 to "HUD Bottom Left",
        37 to "HUD Bottom",
        38 to "HUD Bottom Right",
        39 to "Neck",
        40 to "Avatar Center",
        41 to "Left Ring Finger",
        42 to "Right Ring Finger",
        43 to "Tail Base",
        44 to "Tail Tip",
        45 to "Left Wing",
        46 to "Right Wing",
        47 to "Jaw",
        48 to "Alt Left Ear",
        49 to "Alt Right Ear",
        50 to "Alt Left Eye",
        51 to "Alt Right Eye",
        52 to "Tongue",
        53 to "Groin",
        54 to "Left Hind Foot",
        55 to "Right Hind Foot",
    )

    fun nameOf(point: Int): String = ALL.firstOrNull { it.first == point }?.second ?: "Point $point"
}

/** Category tabs for Grid Directory Search (Dir*Query / Dir*Reply). */
enum class GridSearchTab(val label: String) {
    PLACES("Places"),
    EVENTS("Events"),
    GROUPS("Groups"),
    PEOPLE("People"),
    CLASSIFIEDS("Classifieds"),
}

data class DirPlaceResult(
    val parcelId: UUID,
    val name: String,
    val forSale: Boolean,
    val auction: Boolean,
    val dwell: Float,
)

data class DirEventResult(
    val ownerId: UUID,
    val name: String,
    val eventId: Long,
    val date: String,
    val unixTime: Long,
    val eventFlags: Long,
)

data class DirGroupResult(
    val groupId: UUID,
    val groupName: String,
    val members: Int,
    val searchOrder: Float,
)

data class DirPeopleResult(
    val agentId: UUID,
    val firstName: String,
    val lastName: String,
    val online: Boolean,
) {
    val fullName: String get() = "$firstName $lastName".trim()
}

data class DirClassifiedResult(
    val classifiedId: UUID,
    val name: String,
    val creationDate: Long,
    val expirationDate: Long,
    val priceForListing: Int,
)

data class GridSearchState(
    val queryId: UUID? = null,
    val tab: GridSearchTab = GridSearchTab.PLACES,
    val query: String = "",
    val searching: Boolean = false,
    val places: List<DirPlaceResult> = emptyList(),
    val events: List<DirEventResult> = emptyList(),
    val groups: List<DirGroupResult> = emptyList(),
    val people: List<DirPeopleResult> = emptyList(),
    val classifieds: List<DirClassifiedResult> = emptyList(),
)


