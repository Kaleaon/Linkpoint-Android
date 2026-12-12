package app.linkpoint.viewer.notifications

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.linkpoint.viewer.MainActivity
import java.util.UUID

/** Typed destination for deep-linking from a background chat notification into the app. */
sealed interface ChatDeepLinkTarget {
    data object LocalChat : ChatDeepLinkTarget
    data object MessagesList : ChatDeepLinkTarget
    data object GroupsList : ChatDeepLinkTarget

    data class PrivateIm(
        val peerId: UUID?,
        val sessionId: UUID?,
        val peerName: String,
    ) : ChatDeepLinkTarget

    data class GroupChat(
        val groupId: UUID,
        val groupName: String,
        val showNotices: Boolean = false,
    ) : ChatDeepLinkTarget
}

/**
 * Encodes and parses Android [Intent] / [PendingIntent] deep links for chat notifications.
 *
 * Always uses `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT` for modern Android (SDK 31+/34+)
 * compatibility and deterministic per-target request codes so multiple conversations do not
 * clobber each other's pending intents.
 */
object ChatNotificationDeepLink {
    const val ACTION_OPEN_CHAT_NOTIFICATION = "app.linkpoint.viewer.action.OPEN_CHAT_NOTIFICATION"

    const val EXTRA_CHAT_TYPE = "linkpoint_notif_chat_type"
    const val EXTRA_TARGET_ID = "linkpoint_notif_target_id"
    const val EXTRA_SESSION_ID = "linkpoint_notif_session_id"
    const val EXTRA_TARGET_NAME = "linkpoint_notif_target_name"
    const val EXTRA_SHOW_GROUP_NOTICES = "linkpoint_notif_show_group_notices"
    const val EXTRA_RECONNECT = "linkpoint_notif_reconnect"

    const val TYPE_LOCAL = "local"
    const val TYPE_MESSAGES_LIST = "messages_list"
    const val TYPE_GROUPS_LIST = "groups_list"
    const val TYPE_PRIVATE_IM = "private_im"
    const val TYPE_GROUP_CHAT = "group_chat"

    const val PENDING_INTENT_FLAGS: Int = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

    /** Pure key-value extra map for JVM unit tests and intent construction. */
    fun toExtrasMap(target: ChatDeepLinkTarget): Map<String, Any> = when (target) {
        ChatDeepLinkTarget.LocalChat -> mapOf(
            EXTRA_CHAT_TYPE to TYPE_LOCAL,
        )

        ChatDeepLinkTarget.MessagesList -> mapOf(
            EXTRA_CHAT_TYPE to TYPE_MESSAGES_LIST,
        )

        ChatDeepLinkTarget.GroupsList -> mapOf(
            EXTRA_CHAT_TYPE to TYPE_GROUPS_LIST,
        )

        is ChatDeepLinkTarget.PrivateIm -> buildMap {
            put(EXTRA_CHAT_TYPE, TYPE_PRIVATE_IM)
            target.peerId?.let { put(EXTRA_TARGET_ID, it.toString()) }
            target.sessionId?.let { put(EXTRA_SESSION_ID, it.toString()) }
            if (target.peerName.isNotBlank()) put(EXTRA_TARGET_NAME, target.peerName)
        }

        is ChatDeepLinkTarget.GroupChat -> buildMap {
            put(EXTRA_CHAT_TYPE, TYPE_GROUP_CHAT)
            put(EXTRA_TARGET_ID, target.groupId.toString())
            if (target.groupName.isNotBlank()) put(EXTRA_TARGET_NAME, target.groupName)
            put(EXTRA_SHOW_GROUP_NOTICES, target.showNotices)
        }
    }

    /** Pure parser from raw intent extras into a typed [ChatDeepLinkTarget]. */
    fun parseExtras(
        type: String?,
        targetId: String?,
        sessionId: String?,
        targetName: String?,
        showNotices: Boolean = false,
    ): ChatDeepLinkTarget? = when (type) {
        TYPE_LOCAL -> ChatDeepLinkTarget.LocalChat

        TYPE_MESSAGES_LIST -> ChatDeepLinkTarget.MessagesList

        TYPE_GROUPS_LIST -> ChatDeepLinkTarget.GroupsList

        TYPE_PRIVATE_IM -> {
            val peerUuid = parseUuidOrNull(targetId)
            val sessionUuid = parseUuidOrNull(sessionId)
            if (peerUuid == null && sessionUuid == null) {
                ChatDeepLinkTarget.MessagesList
            } else {
                ChatDeepLinkTarget.PrivateIm(
                    peerId = peerUuid,
                    sessionId = sessionUuid,
                    peerName = targetName.orEmpty().trim(),
                )
            }
        }

        TYPE_GROUP_CHAT -> {
            val groupUuid = parseUuidOrNull(targetId)
            if (groupUuid == null) {
                ChatDeepLinkTarget.GroupsList
            } else {
                ChatDeepLinkTarget.GroupChat(
                    groupId = groupUuid,
                    groupName = targetName.orEmpty().trim(),
                    showNotices = showNotices,
                )
            }
        }

        else -> null
    }

    /** Deterministic positive request code per deep-link target so PendingIntents stay distinct. */
    fun requestCodeFor(target: ChatDeepLinkTarget): Int {
        val key = when (target) {
            ChatDeepLinkTarget.LocalChat -> "local"
            ChatDeepLinkTarget.MessagesList -> "messages_list"
            ChatDeepLinkTarget.GroupsList -> "groups_list"
            is ChatDeepLinkTarget.PrivateIm -> "im:${target.sessionId ?: target.peerId}"
            is ChatDeepLinkTarget.GroupChat -> "group:${target.groupId}:${target.showNotices}"
        }
        return 10_000 + ((key.hashCode() and 0x7FFFFFFF) % 100_000)
    }

    fun createIntent(
        context: Context,
        target: ChatDeepLinkTarget,
        reconnect: Boolean = false,
    ): Intent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_CHAT_NOTIFICATION
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        for ((key, value) in toExtrasMap(target)) {
            when (value) {
                is String -> intent.putExtra(key, value)
                is Boolean -> intent.putExtra(key, value)
            }
        }
        if (reconnect) {
            intent.putExtra(EXTRA_RECONNECT, true)
        }
        return intent
    }

    fun shouldReconnect(intent: Intent?): Boolean = intent?.getBooleanExtra(EXTRA_RECONNECT, false) == true

    fun parseIntent(intent: Intent?): ChatDeepLinkTarget? {
        if (intent == null) return null
        val type = intent.getStringExtra(EXTRA_CHAT_TYPE) ?: return null
        return parseExtras(
            type = type,
            targetId = intent.getStringExtra(EXTRA_TARGET_ID),
            sessionId = intent.getStringExtra(EXTRA_SESSION_ID),
            targetName = intent.getStringExtra(EXTRA_TARGET_NAME),
            showNotices = intent.getBooleanExtra(EXTRA_SHOW_GROUP_NOTICES, false),
        )
    }

    fun createPendingIntent(
        context: Context,
        target: ChatDeepLinkTarget,
        requestCode: Int = requestCodeFor(target),
        reconnect: Boolean = false,
    ): PendingIntent? = PendingIntent.getActivity(
        context,
        requestCode,
        createIntent(context, target, reconnect = reconnect),
        PENDING_INTENT_FLAGS,
    )

    private fun parseUuidOrNull(raw: String?): UUID? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return runCatching { UUID.fromString(trimmed) }.getOrNull()
    }
}
