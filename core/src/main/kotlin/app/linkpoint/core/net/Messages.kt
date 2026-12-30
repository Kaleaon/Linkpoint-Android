package app.linkpoint.core.net

import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/**
 * Unified facade for Second Life / OpenSim UDP packet builders and incoming message decoders.
 *
 * Domain methods live directly on the inherited same-package interfaces so new packet builders
 * can be added to their domain file without growing this facade.
 */
object Messages :
    MessagesAgentBuilders,
    MessagesObjectBuilders,
    MessagesInventoryAndLandBuilders,
    MessagesSocialAndWorldBuilders,
    IncomingMessageDecoder {
    val NULL_UUID: UUID = UUID(0L, 0L)

    /** `ELLPath::LL_PATH_NONE` (`lldir.h`), used by `RequestXfer` for simulator RAW terrain downloads. */
    const val XFER_FILE_PATH_NONE = 0

    /** `ELLPath::LL_PATH_CACHE` (`lldir.h`), used by `RequestXfer` when fetching mute list files. */
    const val XFER_FILE_PATH_CACHE = 4

    /** EOF flag bit in `SendXferPacket.XferID.Packet` (`LLXferManager::encodePacketNum`). */
    const val XFER_EOF_FLAG = 0x80000000L

    /** Default foreground simulator UDP bandwidth cap in kbps (matches sum of [DEFAULT_THROTTLE]). */
    const val DEFAULT_MAX_BANDWIDTH_KBPS = 1_500

    /** Minimum user-configurable foreground simulator UDP bandwidth cap in kbps. */
    const val MIN_MAX_BANDWIDTH_KBPS = 500

    /** Maximum user-configurable foreground simulator UDP bandwidth cap in kbps. */
    const val MAX_MAX_BANDWIDTH_KBPS = 10_000

    /** Canonical foreground UDP bandwidth cap presets in kbps exposed in Connection settings. */
    val BANDWIDTH_CAP_PRESETS_KBPS = listOf(500, 1_500, 3_000, 10_000)

    val DEFAULT_THROTTLE = listOf(150_000f, 170_000f, 34_000f, 34_000f, 446_000f, 446_000f, 220_000f)

    /**
     * Low-bandwidth background throttle (58,000 bits/s aggregate vs. 1,500,000 bits/s foreground)
     * across resend, land, wind, cloud, task, texture, and asset channels. Preserves reliable
     * control, chat, and IM delivery while sharply curbing background terrain/texture/asset traffic.
     */
    val BACKGROUND_THROTTLE = listOf(15_000f, 1_000f, 1_000f, 1_000f, 32_000f, 4_000f, 4_000f)

    /** Destination-is-group flag for `MoneyTransferRequest` (`TRANSACTION_FLAG_DEST_GROUP` in `lltransactionflags.h`). */
    const val TRANSACTION_FLAG_DEST_GROUP = 2

    /** DeRezObject destination codes (`EDeRezDestination` in `llderez.h`). */
    const val DEST_TAKE_COPY = 1
    const val DEST_TAKE_TO_INVENTORY = 4
    const val DEST_TRASH = 6
    const val DEST_RETURN_TO_OWNER = 9

    /** Safe maximum message body size for `MultipleObjectUpdate` batches so UDP packets stay under the 1200-byte SL MTU. */
    const val MAX_MULTI_UPDATE_BODY_BYTES = 1100

    /** Bit flag OR'd into `AttachmentPt` / `AttachmentPoint` to stack instead of replacing existing attachments. */
    const val ATTACHMENT_ADD_FLAG = 0x80

    /** Safe maximum message body size for `RezMultipleAttachmentsFromInv` so UDP packets stay under the 1200-byte SL MTU. */
    const val MAX_MULTI_ATTACH_BODY_BYTES = 1100

    const val TRANSFER_CHANNEL_ASSET = 2
    const val TRANSFER_SOURCE_ASSET = 2
    const val TRANSFER_SOURCE_SIM_INV_ITEM = 3
    const val TRANSFER_STATUS_OK = 0
    const val TRANSFER_STATUS_DONE = 1
    const val TRANSFER_STATUS_SKIP = 2
    const val TRANSFER_STATUS_ABORT = 3
    const val TRANSFER_STATUS_ERROR = -1
    const val TRANSFER_STATUS_UNKNOWN_SOURCE = -2
    const val TRANSFER_STATUS_INSUFFICIENT_PERMISSIONS = -3

    /** Directory query flag requesting agent-owned personal parcels in `PlacesQuery` (Low 29). */
    const val DFQ_AGENT_OWNED: Long = 0x08L

    /** Directory query flag requesting group-owned parcels in `PlacesQuery` (Low 29). */
    const val DFQ_GROUP_OWNED: Long = 0x10L

    data class ParsedInventoryOfferBucket(val assetType: Int, val objectId: UUID?)

    data class ParsedGroupInvitationBucket(val membershipFee: Int, val roleId: UUID?, val useOfflineCap: Boolean)

    data class ParsedGroupNotice(
        val groupId: UUID,
        val subject: String,
        val body: String,
        val hasAttachment: Boolean,
        val attachmentAssetType: Int?,
        val attachmentName: String?,
    )

    /** Single object transform entry for [multipleObjectUpdateBatch]. */
    data class ObjectTransformUpdate(
        val localId: Long,
        val position: Vec3? = null,
        val rotationXyz: Vec3? = null,
        val scale: Vec3? = null,
    )

    /** One attachment entry for `RezMultipleAttachmentsFromInv` (Low 396). */
    data class AttachmentRezItem(
        val itemId: UUID,
        val ownerId: UUID,
        val attachmentPt: Int = ATTACHMENT_ADD_FLAG,
        val itemFlags: Long = 0L,
        val groupMask: Long = 0L,
        val everyoneMask: Long = 0L,
        val nextOwnerMask: Long = 0L,
        val name: String = "",
        val description: String = "",
    )

    internal val INVITE_COLON_GROUP = Regex("""invited you to join (?:(?:a|the)\s+)?group:\s*\r?\n\s*([^\r\n]+)""", RegexOption.IGNORE_CASE)
    internal val INVITE_QUOTED_GROUP = Regex("""invited you to join (?:(?:a|the)\s+group\s+)?["'“]([^"'”\r\n]+)["'”]""", RegexOption.IGNORE_CASE)
    internal val DEFAULT_AVATAR_BOUNDING_SIZE = Vec3(0.45f, 0.6f, 1.75f)
}

/** A BoM sentinel (`IMG_USE_BAKED_*`) names no display texture (snapshot/insignia/profile/map/dialog/parcel media/terrain): mask like the null UUID. Blank/invisible stay real. */
internal fun textureIdOrNull(id: UUID): UUID = if (AvatarTextureSlots.isBomSentinel(id)) Messages.NULL_UUID else id

internal fun agentData(agentId: UUID, sessionId: UUID) = WireWriter().uuid(agentId).uuid(sessionId)

internal fun WireWriter.surfaceInfo(
    faceIndex: Int,
    position: Vec3,
    uv: Vec3,
    st: Vec3,
    normal: Vec3,
    binormal: Vec3,
): WireWriter = u8(1)
    .vec3(uv.x, uv.y, uv.z)
    .vec3(st.x, st.y, st.z)
    .s32(faceIndex)
    .vec3(position.x, position.y, position.z)
    .vec3(normal.x, normal.y, normal.z)
    .vec3(binormal.x, binormal.y, binormal.z)
