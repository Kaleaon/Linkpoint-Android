package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

enum class TeleportMessageMode(
    val defaultMessage: String,
    @StringRes val defaultMessageRes: Int,
) {
    OFFER("Join me", ViewerResourceBridge.stringResByName("social_teleport_default_offer_message", "Join me")),
    REQUEST("Could you send me a teleport?", UiComponentsR.string.social_teleport_default_request_message),
}

data class PendingTeleportPrompt(
    val targetId: UUID,
    val recipientName: String,
    val mode: TeleportMessageMode,
    val isFriend: Boolean = false,
)

const val MAX_TELEPORT_MESSAGE_UTF8_BYTES = 254

/**
 * Truncates [text] so its UTF-8 encoding does not exceed [maxBytes] without splitting
 * multi-byte code points or surrogate pairs.
 */
fun truncateTeleportMessageUtf8(
    text: String,
    maxBytes: Int = MAX_TELEPORT_MESSAGE_UTF8_BYTES,
): String {
    if (maxBytes <= 0 || text.isEmpty()) return ""
    var bytes = 0
    var index = 0
    while (index < text.length) {
        val cp = Character.codePointAt(text, index)
        val cpBytes = when {
            cp <= 0x7F -> 1
            cp <= 0x7FF -> 2
            cp <= 0xFFFF -> 3
            else -> 4
        }
        if (bytes + cpBytes > maxBytes) break
        bytes += cpBytes
        index += Character.charCount(cp)
    }
    return if (index == text.length) text else text.substring(0, index)
}

@Composable
fun HostTeleportMessageDialog(
    host: ViewerHost,
    prompt: PendingTeleportPrompt,
    onConfirm: (message: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
    TeleportMessageDialog(
        recipientName = prompt.recipientName,
        mode = prompt.mode,
        isFriend = prompt.isFriend,
        autoAcceptFriendTp = presence.autoAcceptFriendTp,
        onAutoAcceptFriendTpChange = { enabled ->
            host.updateFriendTeleportPolicy(autoAcceptFriendTp = enabled)
        },
        busyExemptFriendsFromTpDecline = presence.busyExemptFriendsFromTpDecline,
        onBusyExemptFriendsFromTpDeclineChange = { enabled ->
            host.updateFriendTeleportPolicy(busyExemptFriendsFromTpDecline = enabled)
        },
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Composable
fun HostTeleportPromptDispatcher(
    host: ViewerHost,
    prompt: PendingTeleportPrompt?,
    onDismiss: () -> Unit,
) {
    prompt?.let { active ->
        HostTeleportMessageDialog(
            host = host,
            prompt = active,
            onConfirm = { msg ->
                onDismiss()
                val _ = runConnectedSessionAction(host.session) {
                    when (active.mode) {
                        TeleportMessageMode.OFFER -> host.session.offerTeleport(active.targetId, msg)
                        TeleportMessageMode.REQUEST -> host.session.requestTeleport(active.targetId, msg)
                    }
                }
            },
            onDismiss = onDismiss,
        )
    }
}
