package app.linkpoint.core

import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/**
 * Sends a local/channel chat message and returns a typed [SessionActionResult] so callers can
 * distinguish transmission from RLVa chat locks (`@sendchat`, `@sendchannel`, `@chatshout`,
 * `@chatnormal`, `@chatwhisper`, `@emote`) or empty-message no-ops.
 */
fun ViewerSession.sendChatResult(
    text: String,
    chatType: Int = 1,
    channel: Int = 0,
): SessionActionResult = sendChatResultImpl(text, chatType, channel)

/**
 * Sends a 1:1 instant message and returns a typed [SessionActionResult] so callers can distinguish
 * delivery from RLVa `@sendim` / `@startim` blocks or empty-message no-ops.
 */
fun ViewerSession.sendInstantMessageResult(
    toId: UUID,
    text: String,
    peerName: String? = null,
): SessionActionResult = sendInstantMessageResultImpl(toId, text, peerName)

/**
 * Offers [toId] a teleport to the current location and returns a typed [SessionActionResult]
 * so callers can distinguish dispatched `StartLure` packets from RLVa `@showloc`, `@startim`,
 * or `@sendim` blocks.
 */
fun ViewerSession.offerTeleportResult(
    toId: UUID,
    message: String = "Join me",
    peerName: String? = null,
): SessionActionResult = offerTeleportResultImpl(toId, message, peerName)

/**
 * Requests a teleport from [toId] (`IM_TELEPORT_REQUEST`, dialog = 26) and returns a typed
 * [SessionActionResult] so callers can distinguish dispatched packets from RLVa `@startim` or
 * `@sendim` blocks.
 */
fun ViewerSession.requestTeleportResult(
    toId: UUID,
    message: String = "Could you send me a teleport?",
    peerName: String? = null,
): SessionActionResult = requestTeleportResultImpl(toId, message, peerName)

/**
 * Sends a group chat message (starting the session lazily if needed) and returns a typed
 * [SessionActionResult] indicating whether RLVa `@sendim` / `@startim` / `@recvim` permitted it.
 */
fun ViewerSession.sendGroupChatResult(
    groupId: UUID,
    text: String,
): SessionActionResult = sendGroupChatResultImpl(groupId, text)

/**
 * Initiates a teleport by region name and returns a typed [SessionActionResult] so callers can
 * distinguish initiated teleports from RLVa `@tploc` / seated `@unsit` blocks.
 */
suspend fun ViewerSession.teleportResult(
    regionName: String,
    x: Float = 128f,
    y: Float = 128f,
    z: Float = 30f,
): SessionActionResult = executeTeleportByNameResult(regionName, x, y, z)

/**
 * Initiates Teleport Home and returns a typed [SessionActionResult] so callers can distinguish
 * initiated teleports from seated `@unsit` or `@tplm` / `@tploc` RLVa blocks.
 */
fun ViewerSession.teleportHomeResult(): SessionActionResult = executeTeleportHomeResult()

/**
 * Navigates one step backward in teleport history and returns a typed [SessionActionResult]
 * distinguishing RLVa blocks from an empty back stack.
 */
fun ViewerSession.teleportBackResult(): SessionActionResult = teleportBackResultImpl()

/**
 * Navigates one step forward in teleport history and returns a typed [SessionActionResult]
 * distinguishing RLVa blocks from an empty forward stack.
 */
fun ViewerSession.teleportForwardResult(): SessionActionResult = teleportForwardResultImpl()

/**
 * Teleports to a saved [TeleportHistoryEntry] and returns a typed [SessionActionResult]
 * indicating whether seated `@unsit` / `@tploc` RLVa rules permitted the action.
 */
fun ViewerSession.teleportToHistoryEntryResult(
    entry: TeleportHistoryEntry,
): SessionActionResult = teleportToHistoryEntryResultImpl(entry)

/**
 * Accepts a pending [PendingOffer] and returns a typed [SessionActionResult] indicating whether
 * RLVa rules (`@tplure`, `@tprequest`, seated `@unsit`, conference IM locks) permitted acceptance.
 */
fun ViewerSession.acceptOfferResult(
    offer: PendingOffer,
): SessionActionResult = acceptOfferResultImpl(offer)

/**
 * Renames or updates the description of a modifiable object and returns a typed
 * [SessionActionResult] indicating whether RLVa `@edit` permitted the action.
 */
fun ViewerSession.renameObjectResult(
    localId: Long,
    name: String,
    description: String,
): SessionActionResult = renameObjectResultImpl(localId, name, description)

/**
 * Updates an object's world position, rotation, and/or scale and returns a typed
 * [SessionActionResult] indicating whether RLVa `@edit` permitted the action.
 */
fun ViewerSession.editObjectTransformResult(
    localId: Long,
    position: Vec3? = null,
    rotationXyz: Vec3? = null,
    scale: Vec3? = null,
): SessionActionResult = editObjectTransformResultImpl(localId, position, rotationXyz, scale)

/**
 * Deletes an in-world object and returns a typed [SessionActionResult] indicating whether RLVa
 * `@edit` permitted the action.
 */
fun ViewerSession.deleteObjectResult(
    localId: Long,
): SessionActionResult = deleteObjectResultImpl(localId)

/**
 * Takes an in-world object into inventory and returns a typed [SessionActionResult] indicating
 * whether RLVa `@edit` permitted the action.
 */
fun ViewerSession.takeObjectResult(
    localId: Long,
): SessionActionResult = takeObjectResultImpl(localId)

/**
 * Returns an in-world object to its owner and returns a typed [SessionActionResult] indicating
 * whether RLVa `@edit` permitted the action.
 */
fun ViewerSession.returnObjectResult(
    localId: Long,
): SessionActionResult = returnObjectResultImpl(localId)
