package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS
import app.linkpoint.core.ViewerSession.RlvaTouchReach
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/**
 * Answer a button dialog by choosing the button at [buttonIndex] (an index into
 * [ScriptDialog.buttons], wire order). Sends ScriptDialogReply, which the simulator
 * delivers to the script as a listen event on the dialog channel. Returns false —
 * and leaves the dialog queued — when the index names no button, the dialog is a
 * text box (answer it with [answerDialogText]), or the label cannot travel in the
 * reply's Variable 1 field.
 */
internal fun ViewerSession.answerDialogImpl(
    dialog: ScriptDialog,
    buttonIndex: Int,
    recordInMacro: Boolean = true,
): Boolean {
    requireConnected()
    if (dialog.isTextBox) return false
    if (isMuted(dialog.objectId, dialog.objectName) || isMuted(dialog.ownerId, dialog.ownerName)) return false
    val label = dialog.effectiveButtons.getOrNull(buttonIndex) ?: return false
    if (label.toByteArray(Charsets.UTF_8).size > ScriptDialog.MAX_REPLY_BYTES) return false
    circuit!!.send(Messages.scriptDialogReply(agentId, sessionId, dialog.objectId, dialog.channel, buttonIndex, label))
    _dialogs.update { list -> list - dialog }
    recordDialogHistory(dialog, ScriptDialogHistoryOutcome.SELECTED, selectedResponse = label)
    if (recordInMacro) {
        _scriptDialogRecording.value = scriptDialogMacroEngine.recordButtonStep(dialog, label)
    }
    resolveNotificationsByReference(
        referenceId = scriptDialogRefId(dialog),
        status = NotificationStatus.RESOLVED,
        resolutionSummary = "Selected: $label",
        resolutionReason = NotificationResolutionReason.DialogSelected(label),
    )
    return true
}

/**
 * Answer a text-box dialog with the typed [text]: it goes back as the label of the
 * marker button, which is how llTextBox receives it. Empty text (`""`) is valid and
 * encodes as a 1-byte NUL-terminated Variable 1 field (used by scripts to clear
 * hovertext, titles, or filters). Text past [ScriptDialog.MAX_REPLY_BYTES] UTF-8
 * bytes cannot travel in the reply field and returns false, leaving the dialog queued.
 */
internal fun ViewerSession.answerDialogTextImpl(
    dialog: ScriptDialog,
    text: String,
    recordInMacro: Boolean = true,
): Boolean {
    requireConnected()
    if (!dialog.isTextBox) return false
    if (isMuted(dialog.objectId, dialog.objectName) || isMuted(dialog.ownerId, dialog.ownerName)) return false
    if (text.toByteArray(Charsets.UTF_8).size > ScriptDialog.MAX_REPLY_BYTES) return false
    circuit!!.send(Messages.scriptDialogReply(agentId, sessionId, dialog.objectId, dialog.channel, dialog.textBoxIndex, text))
    _dialogs.update { list -> list - dialog }
    recordDialogHistory(dialog, ScriptDialogHistoryOutcome.REPLIED, selectedResponse = text)
    if (recordInMacro) {
        _scriptDialogRecording.value = scriptDialogMacroEngine.recordTextStep(dialog, text)
    }
    resolveNotificationsByReference(
        referenceId = scriptDialogRefId(dialog),
        status = NotificationStatus.RESOLVED,
        resolutionSummary = "Replied",
        resolutionReason = NotificationResolutionReason.DialogReplied,
    )
    return true
}

/** Close a dialog without answering it. Nothing is sent; the script's listen times out on its own. */
internal fun ViewerSession.dismissDialogImpl(dialog: ScriptDialog) {
    _dialogs.update { list -> list - dialog }
    recordDialogHistory(dialog, ScriptDialogHistoryOutcome.DISMISSED)
    resolveNotificationsByReference(
        referenceId = scriptDialogRefId(dialog),
        status = NotificationStatus.DISMISSED,
        resolutionSummary = "Dismissed",
        resolutionReason = NotificationResolutionReason.Dismissed,
    )
}

/**
 * Side-effect-free RLVa touch eligibility and reachability query (`@touchall`, `@touchworld`,
 * `@touchattach*`, `@touchthis`, `@touchhud`, and `@fartouch`).
 */
internal fun ViewerSession.queryRlvaTouchReachImpl(
    localId: Long,
    position: Vec3 = Vec3.ZERO,
    rlvaEnabled: Boolean = this@queryRlvaTouchReachImpl.rlva.enabled,
): RlvaTouchReach = worldInteractionRlvaGate.queryTouchReach(localId, position, rlvaEnabled)

private fun ViewerSession.checkTouchAllowed(localId: Long, position: Vec3): Boolean = worldInteractionRlvaGate.checkTouchAllowed(localId, position)

/**
 * Begin a sustained touch grab on an object face (`ObjectGrab`, Low 117). Pair with
 * [updateTouchObject] while dragging and [endTouchObject] on release or cancel.
 */
internal fun ViewerSession.beginTouchObjectImpl(
    localId: Long,
    faceIndex: Int,
    position: Vec3,
    uv: Vec3,
    st: Vec3,
    normal: Vec3 = Vec3.ZERO,
    binormal: Vec3 = Vec3.ZERO,
    nowMs: Long = System.currentTimeMillis(),
): Boolean {
    requireConnected()
    if (!checkTouchAllowed(localId, position)) return false
    val objectId = scene.get(localId)?.fullId ?: Messages.NULL_UUID
    val previous = synchronized(touchGrabLock) {
        val prev = activeTouchGrab
        activeTouchGrab = ActiveTouchGrab(
            localId = localId,
            objectId = objectId,
            lastUpdateMs = nowMs,
            faceIndex = faceIndex,
            position = position,
            uv = uv,
            st = st,
            normal = normal,
            binormal = binormal,
        )
        prev
    }
    val c = circuit!!
    if (previous != null && !isRecycledTouchGrab(previous)) {
        c.send(
            Messages.objectDeGrab(
                agentId,
                sessionId,
                previous.localId,
                previous.faceIndex,
                previous.position,
                previous.uv,
                previous.st,
                previous.normal,
                previous.binormal,
            ),
        )
    }
    c.send(Messages.objectGrab(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal))
    if (objectId != Messages.NULL_UUID) {
        val _ = setPointAtTargetImpl(
            targetId = objectId,
            targetOffset = position,
            pointAtType = app.linkpoint.core.net.PointAtTargetType.GRAB,
        )
    }
    return true
}

/**
 * Stream updated surface coordinates for an active touch grab (`ObjectGrabUpdate`, Low 118),
 * throttled to at most 20 updates/second ([TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS]) to avoid
 * flooding the simulator circuit during drag gestures.
 *
 * Re-checks RLVa touch reach on every update; if the avatar or grabbed object moves out of
 * allowed reach, aborts the grab with [endTouchObject] and emits an RLVa reach notice.
 */
internal fun ViewerSession.updateTouchObjectImpl(
    localId: Long,
    faceIndex: Int,
    position: Vec3,
    uv: Vec3,
    st: Vec3,
    normal: Vec3 = Vec3.ZERO,
    binormal: Vec3 = Vec3.ZERO,
    nowMs: Long = System.currentTimeMillis(),
): Boolean {
    val c = circuit ?: return false
    val currentGrab = synchronized(touchGrabLock) {
        activeTouchGrab?.takeIf { it.localId == localId }
    } ?: return false
    if (isRecycledTouchGrab(currentGrab)) {
        synchronized(touchGrabLock) {
            if (activeTouchGrab === currentGrab) activeTouchGrab = null
        }
        return false
    }
    val reachCheckPos = if (faceIndex >= 0) position else Vec3.ZERO
    if (!checkTouchAllowed(localId, reachCheckPos)) {
        val _ = endTouchObject(
            localId = currentGrab.localId,
            faceIndex = currentGrab.faceIndex,
            position = currentGrab.position,
            uv = currentGrab.uv,
            st = currentGrab.st,
            normal = currentGrab.normal,
            binormal = currentGrab.binormal,
        )
        return false
    }
    val updateInfo = synchronized(touchGrabLock) {
        val current = activeTouchGrab ?: return false
        if (current !== currentGrab) return false
        if (isRecycledTouchGrab(current)) {
            activeTouchGrab = null
            return false
        }
        val elapsedMs = nowMs - current.lastUpdateMs
        if (elapsedMs < TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS) return false
        activeTouchGrab = current.copy(
            lastUpdateMs = nowMs,
            faceIndex = faceIndex,
            position = position,
            uv = uv,
            st = st,
            normal = normal,
            binormal = binormal,
        )
        current.objectId to elapsedMs.coerceAtLeast(0L)
    }
    c.send(
        Messages.objectGrabUpdate(
            agentId = agentId,
            sessionId = sessionId,
            objectId = updateInfo.first,
            faceIndex = faceIndex,
            position = position,
            uv = uv,
            st = st,
            timeSinceLastMs = updateInfo.second,
            normal = normal,
            binormal = binormal,
        ),
    )
    if (updateInfo.first != Messages.NULL_UUID) {
        val _ = setPointAtTargetImpl(
            targetId = updateInfo.first,
            targetOffset = position,
            pointAtType = app.linkpoint.core.net.PointAtTargetType.GRAB,
        )
    }
    return true
}

/**
 * ObjectDeGrab addresses a simulator-local ID, not a UUID. Do not send it to a known
 * replacement object, even if a stale renderer still owns the original gesture.
 * A temporarily absent scene entry does not prove recycling and must not suppress teardown.
 */
private fun ViewerSession.isRecycledTouchGrab(grab: ActiveTouchGrab): Boolean = scene.get(grab.localId)?.fullId?.let { it != grab.objectId } == true

/**
 * Release any active touch grab with `ObjectDeGrab` and clear local grab tracking.
 * Invoked during session disconnect/teardown before closing the UDP circuit.
 */
internal fun ViewerSession.releaseActiveTouchGrab() {
    val grab = synchronized(touchGrabLock) {
        val current = activeTouchGrab
        activeTouchGrab = null
        current
    } ?: return
    if (isRecycledTouchGrab(grab)) return
    val c = circuit ?: return
    c.send(
        Messages.objectDeGrab(
            agentId,
            sessionId,
            grab.localId,
            grab.faceIndex,
            grab.position,
            grab.uv,
            grab.st,
            grab.normal,
            grab.binormal,
        ),
    )
    val _ = clearPointAtTargetImpl()
}

/**
 * Release an active touch grab (`ObjectDeGrab`, Low 119). Safe to call on gesture cancel
 * or renderer pause; always clears local grab tracking even if disconnected.
 */
internal fun ViewerSession.endTouchObjectImpl(
    localId: Long,
    faceIndex: Int,
    position: Vec3,
    uv: Vec3,
    st: Vec3,
    normal: Vec3 = Vec3.ZERO,
    binormal: Vec3 = Vec3.ZERO,
): Boolean {
    val grab = synchronized(touchGrabLock) {
        val current = activeTouchGrab?.takeIf { it.localId == localId } ?: return false
        activeTouchGrab = null
        current
    }
    if (isRecycledTouchGrab(grab)) return false
    val c = circuit ?: return false
    c.send(Messages.objectDeGrab(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal))
    val _ = clearPointAtTargetImpl()
    return true
}

/**
 * Touch an object face: ObjectGrab immediately followed by ObjectDeGrab, the
 * pair a tap means (Lumiya's TouchObjectFace). This is the wire half of HUD
 * interaction — the renderer picks the object/face and computes the
 * SurfaceInfo ([position], [uv], [st], [normal], [binormal] — see
 * [Messages.objectGrab]) — and it works for any object, HUD or in-world.
 */
internal fun ViewerSession.touchObjectResultImpl(
    localId: Long,
    faceIndex: Int,
    position: Vec3,
    uv: Vec3,
    st: Vec3,
    normal: Vec3 = Vec3.ZERO,
    binormal: Vec3 = Vec3.ZERO,
): SessionActionResult {
    val c = circuit ?: return SessionActionResult.Skipped("Not connected")
    return when (val decision = worldInteractionRlvaGate.checkTouchAllowedDecision(localId, position)) {
        WorldInteractionRlvaGate.Decision.Allowed -> {
            c.send(Messages.objectGrab(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal))
            c.send(Messages.objectDeGrab(agentId, sessionId, localId, faceIndex, position, uv, st, normal, binormal))
            SessionActionResult.Executed
        }

        is WorldInteractionRlvaGate.Decision.Blocked -> SessionActionResult.BlockedByRlva(
            reason = decision.reason,
            typedReason = decision.typedReason,
        )
    }
}

internal fun ViewerSession.touchObjectImpl(
    localId: Long,
    faceIndex: Int,
    position: Vec3,
    uv: Vec3,
    st: Vec3,
    normal: Vec3 = Vec3.ZERO,
    binormal: Vec3 = Vec3.ZERO,
): Boolean {
    requireConnected()
    return touchObjectResultImpl(localId, faceIndex, position, uv, st, normal, binormal).isExecuted
}
