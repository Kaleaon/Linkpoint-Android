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

/**
 * Scripted object pay-price configuration from `PayPriceReply` (Low 162, `llSetPayPrice`),
 * matching Official Viewer `llfloaterpay.cpp` / `llpayinfo.h`.
 */
data class ObjectPayPrice(
    val objectId: UUID,
    val defaultPayPrice: Int,
    val rawButtons: List<Int>,
) {
    /** True unless `DefaultPayPrice == PAY_HIDE` (-1). */
    val allowCustomAmount: Boolean get() = defaultPayPrice != PAY_HIDE

    /** Pre-filled positive custom amount when `DefaultPayPrice > 0`, else null. */
    val suggestedCustomAmount: Int? get() = defaultPayPrice.takeIf { it > 0 }

    /**
     * Resolved quick-pay preset amounts in wire order (`llfloaterpay.cpp` `processPayPriceReply`):
     * slots marked [PAY_HIDE] (-1) or non-positive are omitted; slots marked [PAY_DEFAULT] (-2)
     * resolve to [DEFAULT_BUTTONS] at the same index.
     */
    val visiblePresetButtons: List<Int>
        get() = rawButtons.take(MAX_PAY_BUTTONS).mapIndexedNotNull { index, raw ->
            when {
                raw == PAY_HIDE -> null
                raw == PAY_DEFAULT -> DEFAULT_BUTTONS.getOrNull(index)
                raw > 0 -> raw
                else -> null
            }
        }

    /** True when at least one preset button or custom amount entry is available. */
    val isPayable: Boolean get() = allowCustomAmount || visiblePresetButtons.isNotEmpty()

    companion object {
        const val PAY_HIDE = -1
        const val PAY_DEFAULT = -2
        const val MAX_PAY_BUTTONS = 4
        val DEFAULT_BUTTONS: List<Int> = listOf(1, 5, 10, 20)
    }
}

/** Local pre-flight validation result for an L$ transfer before enabling confirmation or sending packets. */
sealed class PaymentValidationResult {
    data class Valid(val amount: Int) : PaymentValidationResult()
    data object EmptyAmount : PaymentValidationResult()
    data object InvalidAmount : PaymentValidationResult()
    data object BalanceUnavailable : PaymentValidationResult()
    data class InsufficientBalance(val available: Int, val requested: Int) : PaymentValidationResult()
    data object SelfTransferNotAllowed : PaymentValidationResult()
    data object CustomAmountHidden : PaymentValidationResult()
    data object ObjectNotPayable : PaymentValidationResult()
}

object PaymentValidator {
    /** Official Viewer `MoneyTransferRequest` transaction types (`lltransactiontypes.h`). */
    const val TRANS_GIFT = 5001
    const val TRANS_PAY_OBJECT = 5008

    /** Variable 1 UTF-8 budget excluding the trailing NUL byte written by `WireWriter.str1`. */
    const val MAX_DESCRIPTION_BYTES = 254

    /** Parse a strictly positive integer L$ amount (`>= 1`), rejecting zero, negatives, decimals, and overflow. */
    fun parsePositiveAmount(raw: String): Int? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.all(Char::isDigit)) return null
        val value = trimmed.toIntOrNull() ?: return null
        return value.takeIf { it >= 1 }
    }

    /** Validate a proposed L$ payment against the current session balance and optional `PayPriceReply` rules. */
    fun validate(
        amount: Int?,
        rawInputEmpty: Boolean = amount == null,
        currentBalance: Int?,
        isResident: Boolean,
        targetId: UUID,
        selfId: UUID?,
        payPrice: ObjectPayPrice? = null,
        usingCustomInput: Boolean = false,
    ): PaymentValidationResult {
        if (isResident && selfId != null && targetId == selfId) {
            return PaymentValidationResult.SelfTransferNotAllowed
        }
        if (!isResident && payPrice != null) {
            if (!payPrice.isPayable) return PaymentValidationResult.ObjectNotPayable
            if (usingCustomInput && !payPrice.allowCustomAmount) return PaymentValidationResult.CustomAmountHidden
        }
        if (amount == null) {
            return if (rawInputEmpty) PaymentValidationResult.EmptyAmount else PaymentValidationResult.InvalidAmount
        }
        if (amount < 1) return PaymentValidationResult.InvalidAmount
        if (currentBalance == null) return PaymentValidationResult.BalanceUnavailable
        if (amount > currentBalance) return PaymentValidationResult.InsufficientBalance(currentBalance, amount)
        return PaymentValidationResult.Valid(amount)
    }

    /** Truncate a UTF-8 description cleanly on code-point/character boundaries within [maxBytes]. */
    fun sanitizeDescription(description: String, maxBytes: Int = MAX_DESCRIPTION_BYTES): String {
        val trimmed = description.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.toByteArray(Charsets.UTF_8).size <= maxBytes) return trimmed
        val sb = StringBuilder()
        var used = 0
        var i = 0
        while (i < trimmed.length) {
            val cp = trimmed.codePointAt(i)
            val charCount = Character.charCount(cp)
            val chunk = trimmed.substring(i, i + charCount)
            val chunkBytes = chunk.toByteArray(Charsets.UTF_8).size
            if (used + chunkBytes > maxBytes) break
            sb.append(chunk)
            used += chunkBytes
            i += charCount
        }
        return sb.toString()
    }
}

enum class PaymentDirection { OUTGOING, INCOMING, SYSTEM }

enum class PaymentStatus { SENT, CONFIRMED, RECEIVED, FAILED }

/** Session-scoped record of an L$ transfer or simulator `MoneyBalanceReply` payment notice. */
data class PaymentNotice(
    val id: Long,
    val direction: PaymentDirection,
    val status: PaymentStatus,
    val targetId: UUID?,
    val targetName: String,
    val isResident: Boolean,
    val ownerName: String? = null,
    val amount: Int,
    val description: String = "",
    val simulatorMessage: String = "",
    val balanceAfter: Int? = null,
    val timestampMs: Long,
)

/** Outcome of `ViewerSession.submitConfirmedPayment`. */
sealed class PaymentSubmissionResult {
    data class Sent(val notice: PaymentNotice) : PaymentSubmissionResult()
    data class Rejected(val reason: PaymentValidationResult) : PaymentSubmissionResult()
    data object Disconnected : PaymentSubmissionResult()
}



