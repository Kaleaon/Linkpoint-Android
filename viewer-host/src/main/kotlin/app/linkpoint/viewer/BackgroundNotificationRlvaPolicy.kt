package app.linkpoint.viewer

import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notificationToneUri
import java.util.UUID

/** Per-category Android notification channel revision and custom tone URI configuration. */
data class BackgroundNotificationChannelConfig(
    val revision: Int = 1,
    val toneUri: String? = null,
) {
    val normalizedRevision: Int get() = revision.coerceAtLeast(1)
}

/**
 * Builds a [BackgroundNotificationChannelConfig] provider backed by persisted [Prefs] channel
 * revisions and tone URIs so cold-start and background callers stay in sync without initializing
 * [ViewerHost].
 */
fun backgroundNotificationChannelConfigProvider(
    prefs: Prefs,
): (BackgroundNotificationChannel) -> BackgroundNotificationChannelConfig = { channel ->
    BackgroundNotificationChannelConfig(
        revision = prefs.notificationChannelRevision(channel.channelId),
        toneUri = prefs.notificationToneUri(channel.channelId),
    )
}

/**
 * Returns `true` if an incoming 1:1 IM notification may be posted under RLVa `@recvim` rules.
 * Always exempts Linden Lab staff ([MuteListCodec.isLinden]).
 */
internal fun shouldAllowIncomingImNotification(
    senderId: UUID?,
    senderName: String,
    canReceiveIm: (UUID?) -> Boolean,
): Boolean {
    if (senderName.isNotBlank() && MuteListCodec.isLinden(senderName)) return true
    return canReceiveIm(senderId)
}

/**
 * Returns `true` if an incoming group or conference notification may be posted under RLVa
 * `@recvim` rules. Always exempts Linden Lab staff ([MuteListCodec.isLinden]).
 */
internal fun shouldAllowIncomingGroupOrConferenceNotification(
    sessionId: UUID,
    senderId: UUID?,
    senderName: String,
    canReceiveIm: (UUID?) -> Boolean,
): Boolean {
    if (senderName.isNotBlank() && MuteListCodec.isLinden(senderName)) return true
    if (!canReceiveIm(sessionId)) return false
    if (senderId != null && canReceiveIm(null) && !canReceiveIm(senderId)) return false
    return true
}
