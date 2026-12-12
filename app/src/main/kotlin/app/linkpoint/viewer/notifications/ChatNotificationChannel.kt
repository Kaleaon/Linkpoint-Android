package app.linkpoint.viewer.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.viewer.R

/**
 * Dedicated Android notification channels for background chat delivery, modeled on
 * Lumiya's `OreoNotificationChannelManager.java`.
 *
 * Separating `localChat`, `groupChat`, and `privateIM` allows residents to customize
 * sounds, vibration, and muting independently per channel in Android system settings.
 */
enum class ChatNotificationChannel(
    val channelId: String,
    val groupKey: String,
    val summaryNotificationId: Int,
    val defaultImportance: Int,
    val showBadge: Boolean,
    @param:StringRes val nameResId: Int,
    @param:StringRes val descriptionResId: Int,
    val fallbackName: String,
    val fallbackDescription: String,
) {
    LOCAL_CHAT(
        channelId = "localChat",
        groupKey = "app.linkpoint.viewer.notif.group.localChat",
        summaryNotificationId = 3001,
        defaultImportance = NotificationManager.IMPORTANCE_LOW,
        showBadge = false,
        nameResId = R.string.notif_channel_local_chat_name,
        descriptionResId = R.string.notif_channel_local_chat_desc,
        fallbackName = "Local Chat",
        fallbackDescription = "Nearby local chat and in-world object messages",
    ),
    GROUP_CHAT(
        channelId = "groupChat",
        groupKey = "app.linkpoint.viewer.notif.group.groupChat",
        summaryNotificationId = 3002,
        defaultImportance = NotificationManager.IMPORTANCE_DEFAULT,
        showBadge = true,
        nameResId = R.string.notif_channel_group_chat_name,
        descriptionResId = R.string.notif_channel_group_chat_desc,
        fallbackName = "Group Chat & Notices",
        fallbackDescription = "Group chat conversations and group notices",
    ),
    PRIVATE_IM(
        channelId = "privateIM",
        groupKey = "app.linkpoint.viewer.notif.group.privateIM",
        summaryNotificationId = 3003,
        defaultImportance = NotificationManager.IMPORTANCE_HIGH,
        showBadge = true,
        nameResId = R.string.notif_channel_private_im_name,
        descriptionResId = R.string.notif_channel_private_im_desc,
        fallbackName = "Private Instant Messages",
        fallbackDescription = "Direct instant messages from residents",
    ),
    ;

    companion object {
        fun byChannelId(channelId: String?): ChatNotificationChannel? =
            entries.firstOrNull { it.channelId == channelId }
    }
}

/** Pure specification of an Android notification channel for testing and registration. */
data class ChatNotificationChannelSpec(
    val channel: ChatNotificationChannel,
    val channelId: String,
    val name: String,
    val description: String,
    val importance: Int,
    val showBadge: Boolean,
    val enableVibration: Boolean,
)

/**
 * Creates and maintains Linkpoint's dedicated chat notification channels (`localChat`,
 * `groupChat`, `privateIM`) on Android 8+ (API 26+).
 */
object ChatNotificationChannelManager {

    /** Returns deterministic channel specifications using fallback strings (safe for JVM tests). */
    fun defaultSpecs(): List<ChatNotificationChannelSpec> =
        ChatNotificationChannel.entries.map { ch ->
            ChatNotificationChannelSpec(
                channel = ch,
                channelId = ch.channelId,
                name = ch.fallbackName,
                description = ch.fallbackDescription,
                importance = ch.defaultImportance,
                showBadge = ch.showBadge,
                enableVibration = ch.defaultImportance >= NotificationManager.IMPORTANCE_DEFAULT,
            )
        }

    /** Resolves localized channel specifications from [context] resources. */
    fun resolveSpecs(context: Context): List<ChatNotificationChannelSpec> =
        ChatNotificationChannel.entries.map { ch ->
            val name = runCatching { context.getString(ch.nameResId) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: ch.fallbackName
            val desc = runCatching { context.getString(ch.descriptionResId) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: ch.fallbackDescription
            ChatNotificationChannelSpec(
                channel = ch,
                channelId = ch.channelId,
                name = name,
                description = desc,
                importance = ch.defaultImportance,
                showBadge = ch.showBadge,
                enableVibration = ch.defaultImportance >= NotificationManager.IMPORTANCE_DEFAULT,
            )
        }

    /** Idempotently registers all chat notification channels with Android's [NotificationManager]. */
    fun ensureChannels(
        context: Context,
        notificationManager: NotificationManager? = context.getSystemService(NotificationManager::class.java),
    ) {
        val nm = notificationManager ?: return
        val channels = resolveSpecs(context).map { spec ->
            NotificationChannel(spec.channelId, spec.name, spec.importance).apply {
                description = spec.description
                setShowBadge(spec.showBadge)
                enableVibration(spec.enableVibration)
            }
        }
        val _ = runCatching { nm.createNotificationChannels(channels) }
    }
}
