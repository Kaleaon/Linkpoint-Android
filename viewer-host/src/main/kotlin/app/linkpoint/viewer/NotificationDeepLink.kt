package app.linkpoint.viewer

import android.content.Intent
import java.util.UUID

/**
 * Structured deep-link payload attached to every background notification [PendingIntent]
 * and parsed by [MainActivity] on launch or `onNewIntent`.
 */
data class NotificationDeepLink(
    val destination: NotificationDestination,
    val targetId: UUID? = null,
    val displayName: String? = null,
    val showNotices: Boolean = false,
    val reconnect: Boolean = false,
    val accountScope: String? = null,
) {
    fun toExtrasMap(): Map<String, String> = buildMap {
        put(EXTRA_DESTINATION, destination.wireValue)
        targetId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
            ?.let { put(EXTRA_TARGET_ID, it.toString()) }
        displayName?.takeIf { it.isNotBlank() }?.let { put(EXTRA_DISPLAY_NAME, it) }
        if (showNotices) put(EXTRA_SHOW_NOTICES, "true")
        if (reconnect) put(EXTRA_RECONNECT, "true")
        accountScope?.trim()?.takeIf { it.isNotEmpty() }?.let { put(EXTRA_ACCOUNT_SCOPE, it) }
    }

    fun applyToIntent(intent: Intent): Intent = intent.apply {
        for ((k, v) in toExtrasMap()) {
            putExtra(k, v)
        }
    }

    companion object {
        const val EXTRA_DESTINATION = "app.linkpoint.extra.NOTIFICATION_DESTINATION"
        const val EXTRA_TARGET_ID = "app.linkpoint.extra.NOTIFICATION_TARGET_ID"
        const val EXTRA_DISPLAY_NAME = "app.linkpoint.extra.NOTIFICATION_DISPLAY_NAME"
        const val EXTRA_SHOW_NOTICES = "app.linkpoint.extra.NOTIFICATION_SHOW_NOTICES"
        const val EXTRA_RECONNECT = "app.linkpoint.extra.NOTIFICATION_RECONNECT"
        const val EXTRA_ACCOUNT_SCOPE = "app.linkpoint.extra.NOTIFICATION_ACCOUNT_SCOPE"

        fun parseFromExtras(
            destination: String?,
            targetId: String?,
            displayName: String?,
            showNotices: String? = null,
            reconnect: String? = null,
            accountScope: String? = null,
        ): NotificationDeepLink? {
            val dest = NotificationDestination.fromWireValue(destination) ?: return null
            val parsedUuid = targetId?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
                runCatching { UUID.fromString(raw) }.getOrNull()
                    ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
            }
            val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }
            val parsedShowNotices = showNotices.equals("true", ignoreCase = true)
            val cleanAccountScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
            return NotificationDeepLink(
                destination = dest,
                targetId = parsedUuid,
                displayName = cleanName,
                showNotices = parsedShowNotices,
                reconnect = reconnect.equals("true", ignoreCase = true),
                accountScope = cleanAccountScope,
            )
        }

        fun parseFromIntent(intent: Intent?): NotificationDeepLink? {
            if (intent == null) return null
            val rawShowNotices = intent.getStringExtra(EXTRA_SHOW_NOTICES)
                ?: if (intent.getBooleanExtra(EXTRA_SHOW_NOTICES, false)) "true" else null
            return parseFromExtras(
                destination = intent.getStringExtra(EXTRA_DESTINATION),
                targetId = intent.getStringExtra(EXTRA_TARGET_ID),
                displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME),
                showNotices = rawShowNotices,
                reconnect = intent.getStringExtra(EXTRA_RECONNECT),
                accountScope = intent.getStringExtra(EXTRA_ACCOUNT_SCOPE),
            )
        }

        fun clearFromIntent(intent: Intent?) {
            if (intent == null) return
            intent.removeExtra(EXTRA_DESTINATION)
            intent.removeExtra(EXTRA_TARGET_ID)
            intent.removeExtra(EXTRA_DISPLAY_NAME)
            intent.removeExtra(EXTRA_SHOW_NOTICES)
            intent.removeExtra(EXTRA_RECONNECT)
            intent.removeExtra(EXTRA_ACCOUNT_SCOPE)
        }
    }
}
