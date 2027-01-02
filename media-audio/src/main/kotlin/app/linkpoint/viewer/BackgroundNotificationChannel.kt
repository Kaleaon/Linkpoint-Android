package app.linkpoint.viewer

import android.app.NotificationManager
import androidx.annotation.StringRes
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey

/**
 * Notification channels for background social/world alerts.
 *
 * Intentionally separate from `ViewerService`'s ongoing `"connection"` channel (ID `1`,
 * `IMPORTANCE_LOW`) so residents can tune private IMs, group chat, local chat, and world alerts
 * independently in Android system notification settings.
 */
enum class BackgroundNotificationChannel(
    val channelId: String,
    val displayName: String,
    val description: String,
    private val displayNameKey: MediaAudioStringKey,
    private val descriptionKey: MediaAudioStringKey,
    val importance: Int,
    val showBadge: Boolean = true,
) {
    PRIVATE_IM(
        channelId = "private_im",
        displayName = "Private IMs",
        description = "Direct instant messages and scripted object IMs while Linkpoint is in the background",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_PRIVATE_IM_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_PRIVATE_IM_DESC,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    VIP_FRIEND_IM(
        channelId = "vip_friend_im",
        displayName = "VIP Friend IMs",
        description = "Direct instant messages from starred VIP friends. Enable Override Do Not Disturb in Android channel settings to break through Do Not Disturb.",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_VIP_FRIEND_IM_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_VIP_FRIEND_IM_DESC,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    GROUP_CHAT(
        channelId = "group_chat",
        displayName = "Group Chat & Notices",
        description = "Incoming group chat messages and group notices while Linkpoint is in the background",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_GROUP_CHAT_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_GROUP_CHAT_DESC,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    ),
    LOCAL_CHAT(
        channelId = "local_chat",
        displayName = "Local Chat",
        description = "Nearby local chat messages while Linkpoint is in the background",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_LOCAL_CHAT_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_LOCAL_CHAT_DESC,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
    ),
    INVENTORY_OFFERS(
        channelId = "inventory_offers",
        displayName = "Inventory Offers",
        description = "Incoming inventory items, objects, and landmark offers while Linkpoint is in the background",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_INVENTORY_OFFERS_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_INVENTORY_OFFERS_DESC,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    LINDEN_SALES(
        channelId = "linden_sales",
        displayName = "L\$ Sales & Tips",
        description = "Incoming L\$ sales, tips, and payouts while Linkpoint is in the background",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_LINDEN_SALES_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_LINDEN_SALES_DESC,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    WORLD_ALERTS(
        channelId = "world_alerts",
        displayName = "World Alerts",
        description = "Teleport lures, friend requests, group invites, script dialogs, and simulator alerts while Linkpoint is in the background",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_WORLD_ALERTS_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_WORLD_ALERTS_DESC,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    RADAR_ALERTS(
        channelId = "radar_alerts",
        displayName = "Radar Presence",
        description = "Avatar arrivals and departures detected by Radar while Linkpoint is in the background",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_RADAR_ALERTS_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_RADAR_ALERTS_DESC,
        importance = NotificationManager.IMPORTANCE_DEFAULT,
        showBadge = false,
    ),
    KEYWORD_ALERTS(
        channelId = "keyword_alerts",
        displayName = "Keyword Alerts",
        description = "High-priority alerts when custom keywords appear in watched chat channels while Linkpoint is in the background",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_KEYWORD_ALERTS_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_KEYWORD_ALERTS_DESC,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    MCP_APPROVALS(
        channelId = "mcp_approvals",
        displayName = "MCP Approvals",
        description = "High-priority prompts to approve, deny, or extend pending MCP agent tool requests while Linkpoint is in the background or Picture-in-Picture",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_MCP_APPROVALS_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_MCP_APPROVALS_DESC,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    EVENT_REMINDERS(
        channelId = "event_reminders",
        displayName = "Event Reminders",
        description = "Scheduled teleport reminders for upcoming Second Life events",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_EVENT_REMINDERS_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_EVENT_REMINDERS_DESC,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    SCHEDULED_GROUP_NOTICES(
        channelId = "scheduled_group_notices",
        displayName = "Scheduled Group Notices",
        description = "Offline reminders for scheduled group notices ready to send after reconnecting",
        displayNameKey = MediaAudioStringKey.NOTIF_CHANNEL_SCHEDULED_GROUP_NOTICES_NAME,
        descriptionKey = MediaAudioStringKey.NOTIF_CHANNEL_SCHEDULED_GROUP_NOTICES_DESC,
        importance = NotificationManager.IMPORTANCE_HIGH,
    ),
    ;

    @get:StringRes
    val displayNameRes: Int
        get() = MediaAudioHostBridge.stringResId(displayNameKey)

    @get:StringRes
    val descriptionRes: Int
        get() = MediaAudioHostBridge.stringResId(descriptionKey)

    /** Versioned Android NotificationChannel ID (e.g. `private_im_v1`) supporting API 26+ sound rotation. */
    fun versionedChannelId(revision: Int): String = "${channelId}_v${revision.coerceAtLeast(1)}"

    /** Whether this channel is registered inside per-account Android NotificationChannelGroups. */
    val isAccountScopedHighSignal: Boolean
        get() = when (this) {
            PRIVATE_IM,
            VIP_FRIEND_IM,
            GROUP_CHAT,
            LOCAL_CHAT,
            INVENTORY_OFFERS,
            LINDEN_SALES,
            WORLD_ALERTS,
            KEYWORD_ALERTS,
            -> true

            RADAR_ALERTS,
            MCP_APPROVALS,
            EVENT_REMINDERS,
            SCHEDULED_GROUP_NOTICES,
            -> false
        }

    /**
     * Versioned per-account Android NotificationChannel ID (e.g. `acct_agni_maya_linden_private_im_v1`)
     * grouped under [accountGroupId] so each avatar has independent sound and mute controls.
     */
    fun accountScopedChannelId(accountScope: String, revision: Int): String = "acct_${sanitizeAccountScopeToken(accountScope)}_${versionedChannelId(revision)}"

    /** Logical per-account channel key used for DND override tracking and revision lookup. */
    fun accountScopedLogicalKey(accountScope: String): String = "acct_${sanitizeAccountScopeToken(accountScope)}_$channelId"

    companion object {
        val ACCOUNT_SCOPED_CHANNELS: List<BackgroundNotificationChannel> = entries.filter { it.isAccountScopedHighSignal }

        private val ACCOUNT_SCOPED_CHANNELS_BY_ID_LENGTH_DESC: List<BackgroundNotificationChannel> =
            ACCOUNT_SCOPED_CHANNELS.sortedByDescending { it.channelId.length }

        /** Parsed components of an `acct_<scope>_<channelId>` logical notification channel key. */
        data class ParsedAccountScopedChannelKey(
            val sanitizedScopeToken: String,
            val channel: BackgroundNotificationChannel,
        )

        /**
         * Parses an account-scoped logical key (`acct_<scope>_<channelId>`) produced by
         * [accountScopedLogicalKey] back into its sanitized account scope token and
         * [BackgroundNotificationChannel], or returns `null` if [logicalKey] is not a valid
         * account-scoped key.
         */
        fun parseAccountScopedLogicalKey(logicalKey: String): ParsedAccountScopedChannelKey? {
            val trimmed = logicalKey.trim()
            if (!trimmed.startsWith(ACCOUNT_SCOPED_KEY_PREFIX)) return null
            val remainder = trimmed.removePrefix(ACCOUNT_SCOPED_KEY_PREFIX)
            for (candidate in ACCOUNT_SCOPED_CHANNELS_BY_ID_LENGTH_DESC) {
                val suffix = "_${candidate.channelId}"
                if (remainder.endsWith(suffix)) {
                    val scopeToken = remainder.removeSuffix(suffix)
                    if (scopeToken.isNotEmpty()) {
                        return ParsedAccountScopedChannelKey(
                            sanitizedScopeToken = scopeToken,
                            channel = candidate,
                        )
                    }
                }
            }
            return null
        }

        private const val ACCOUNT_SCOPED_KEY_PREFIX = "acct_"

        fun sanitizeAccountScopeToken(accountScope: String): String {
            val trimmed = accountScope.trim().lowercase(java.util.Locale.US)
            if (trimmed.isEmpty()) return "default"
            val sb = StringBuilder(trimmed.length.coerceAtMost(48))
            var prevUnderscore = false
            for (ch in trimmed) {
                if (sb.length >= 48) break
                val isSafe = (ch in 'a'..'z') || (ch in '0'..'9')
                if (isSafe) {
                    sb.append(ch)
                    prevUnderscore = false
                } else if (!prevUnderscore && sb.isNotEmpty()) {
                    sb.append('_')
                    prevUnderscore = true
                }
            }
            val cleaned = sb.toString().trimEnd('_')
            return cleaned.ifEmpty { "default" }
        }

        /** Prefix for all deterministic per-account Android NotificationChannelGroup IDs. */
        const val ACCOUNT_GROUP_ID_PREFIX = "acct_group_"

        /** Deterministic Android NotificationChannelGroup ID for [accountScope]. */
        fun accountGroupId(accountScope: String): String = "$ACCOUNT_GROUP_ID_PREFIX${sanitizeAccountScopeToken(accountScope)}"
    }
}
