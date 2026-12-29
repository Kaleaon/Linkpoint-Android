package app.linkpoint.core

import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/**
 * Sends a 1:1 instant message and returns a typed [SessionActionResult] so callers can distinguish
 * delivery from RLVa `@sendim` blocks or empty-message no-ops.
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
