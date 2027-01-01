package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.viewer.RlvaNearbyFilter
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ViewerHost
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Outcome of attempting to focus the 3D camera on a nearby local chat speaker. */
sealed class LookAtLastChatterResult {
    abstract val message: String

    data class Focused(
        val target: CameraFocusTarget,
        val displayName: String,
        override val message: String,
    ) : LookAtLastChatterResult()

    data class RlvaRestricted(
        override val message: String,
    ) : LookAtLastChatterResult()

    data class NoRecentChatter(
        override val message: String,
    ) : LookAtLastChatterResult()

    data class SpeakerNotNearby(
        val speakerName: String,
        override val message: String,
    ) : LookAtLastChatterResult()
}

/**
 * Returns the most recent incoming non-self resident [ChatEntry] in local chat (`ChatKind.LOCAL`),
 * skipping outgoing lines, object chat (`ChatKind.OBJECT_IM`), system notices (`ChatKind.SYSTEM`),
 * IMs (`ChatKind.IM`), and entries without a valid sender UUID.
 */
fun findLastLocalChatter(
    chat: List<ChatEntry>,
    selfId: UUID?,
): ChatEntry? = chat.lastOrNull { entry ->
    entry.kind == ChatKind.LOCAL &&
        !entry.outgoing &&
        entry.fromId != null &&
        entry.fromId != Messages.NULL_UUID &&
        entry.fromId != selfId
}

/**
 * Focuses the 3D camera on a specific nearby resident [residentId] if RLVa allows nearby lookup
 * and the resident is currently present in [session.nearby].
 */
fun focusCameraOnNearbyResident(
    session: ViewerSession,
    residentId: UUID,
    fallbackName: String,
    rlvaEnabled: Boolean = session.rlva.enabled,
    context: Context? = null,
    onFocusCameraTarget: (CameraFocusTarget) -> Unit,
): LookAtLastChatterResult {
    val privacy = RlvaPrivacyRedactor.resolve(rlvaEnabled, session.rlva)
    val canShowNearby = RlvaNearbyFilter.canShowNearby(rlvaEnabled, session.rlva)
    if (privacy.hideNames || !canShowNearby) {
        return LookAtLastChatterResult.RlvaRestricted(
            message = context?.getString(UiComponentsR.string.world_chat_error_resident_lookup_rlva)
                ?: "Resident lookup is restricted by RLVa",
        )
    }
    val match = session.nearby.value.firstOrNull { it.id == residentId }
    val resolvedName = match?.name?.takeIf { it.isNotBlank() }
        ?: fallbackName.ifBlank { "Resident" }
    if (match == null) {
        return LookAtLastChatterResult.SpeakerNotNearby(
            speakerName = resolvedName,
            message = context?.getString(UiComponentsR.string.world_chat_status_speaker_not_nearby, resolvedName)
                ?: "$resolvedName is no longer nearby",
        )
    }
    val target = buildResidentCameraFocusTarget(
        scene = session.scene,
        residentId = match.id,
        fallbackX = match.x.toFloat(),
        fallbackY = match.y.toFloat(),
        fallbackZ = match.z.toFloat(),
        displayName = resolvedName,
    )
    onFocusCameraTarget(target)
    return LookAtLastChatterResult.Focused(
        target = target,
        displayName = resolvedName,
        message = context?.getString(UiComponentsR.string.world_chat_status_looking_at, resolvedName)
            ?: "Looking at $resolvedName",
    )
}

/**
 * Resolves the latest incoming non-self resident speaker in local chat and focuses the 3D camera
 * on them when RLVa permits nearby lookup and the speaker is still in [session.nearby].
 */
fun focusCameraOnLastLocalChatter(
    session: ViewerSession,
    rlvaEnabled: Boolean = session.rlva.enabled,
    context: Context? = null,
    onFocusCameraTarget: (CameraFocusTarget) -> Unit,
): LookAtLastChatterResult {
    val privacy = RlvaPrivacyRedactor.resolve(rlvaEnabled, session.rlva)
    val canShowNearby = RlvaNearbyFilter.canShowNearby(rlvaEnabled, session.rlva)
    if (privacy.hideNames || !canShowNearby) {
        return LookAtLastChatterResult.RlvaRestricted(
            message = context?.getString(UiComponentsR.string.world_chat_error_resident_lookup_rlva)
                ?: "Resident lookup is restricted by RLVa",
        )
    }
    val lastEntry = findLastLocalChatter(chat = session.chat.value, selfId = session.selfId)
        ?: return LookAtLastChatterResult.NoRecentChatter(
            message = context?.getString(UiComponentsR.string.world_chat_status_no_recent_chatter)
                ?: "No recent local chatter to look at",
        )
    val speakerId = lastEntry.fromId
        ?: return LookAtLastChatterResult.NoRecentChatter(
            message = context?.getString(UiComponentsR.string.world_chat_status_no_recent_chatter)
                ?: "No recent local chatter to look at",
        )
    return focusCameraOnNearbyResident(
        session = session,
        residentId = speakerId,
        fallbackName = lastEntry.fromName,
        rlvaEnabled = rlvaEnabled,
        context = context,
        onFocusCameraTarget = onFocusCameraTarget,
    )
}

/** Convenience overload for UI hosts that write directly to [ViewerHost.focusCameraTarget]. */
fun focusCameraOnLastLocalChatter(
    host: ViewerHost,
    context: Context? = null,
): LookAtLastChatterResult = focusCameraOnLastLocalChatter(
    session = host.session,
    rlvaEnabled = host.rlvaEnabled.value,
    context = context,
    onFocusCameraTarget = { host.focusCameraTarget.value = it },
)

/** Convenience overload for UI hosts focusing a specific nearby resident from a message action. */
fun focusCameraOnNearbyResident(
    host: ViewerHost,
    residentId: UUID,
    fallbackName: String,
    context: Context? = null,
): LookAtLastChatterResult = focusCameraOnNearbyResident(
    session = host.session,
    residentId = residentId,
    fallbackName = fallbackName,
    rlvaEnabled = host.rlvaEnabled.value,
    context = context,
    onFocusCameraTarget = { host.focusCameraTarget.value = it },
)
