package app.linkpoint.viewer.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.R
import java.util.UUID

/**
 * Constants and pure-Kotlin action dispatch for Lumiya-style WebRTC voice call notifications:
 * - High-priority incoming call notifications on a dedicated voice call channel with Accept/Reject actions.
 * - Ongoing active-call notification actions (Mute/Unmute, Hang Up) and tap-to-open Voice UI.
 */
object VoiceCallNotifications {
    const val CHANNEL_INCOMING_CALL = "voice_incoming_call"
    const val CHANNEL_ACTIVE_CALL = "voice_active_call"
    const val CHANNEL_MISSED_CALL = "voice_missed_call"

    /** Dedicated ID well outside ViewerService (1) and message notifications (2000..3023). */
    const val NOTIFICATION_ID_INCOMING_CALL = 4101
    const val NOTIFICATION_ID_MISSED_CALL_BASE = 4200

    const val ACTION_ACCEPT_INCOMING_CALL = "app.linkpoint.viewer.action.VOICE_ACCEPT_CALL"
    const val ACTION_REJECT_INCOMING_CALL = "app.linkpoint.viewer.action.VOICE_REJECT_CALL"
    const val ACTION_CALL_BACK_MISSED_CALL = "app.linkpoint.viewer.action.VOICE_CALL_BACK"
    const val ACTION_TOGGLE_MUTE = "app.linkpoint.viewer.action.VOICE_TOGGLE_MUTE"
    const val ACTION_HANG_UP = "app.linkpoint.viewer.action.VOICE_HANG_UP"
    const val ACTION_OPEN_VOICE_UI = "app.linkpoint.viewer.action.VOICE_OPEN_UI"

    const val EXTRA_CALL_ID = "voice_call_id"
    const val EXTRA_OPEN_VOICE_UI = "open_voice_ui"
    const val EXTRA_VOICE_SESSION_ID = "voice_session_id"
    const val EXTRA_VOICE_CALLER_ID = "voice_caller_id"
    const val EXTRA_VOICE_CALL_LABEL = "voice_call_label"
    const val EXTRA_VOICE_IS_GROUP_CALL = "voice_is_group_call"

    private const val REQUEST_CODE_OPEN_VOICE_UI = 4100
    private const val REQUEST_CODE_ACCEPT_CALL = 4102
    private const val REQUEST_CODE_REJECT_CALL = 4103
    private const val REQUEST_CODE_TOGGLE_MUTE = 4104
    private const val REQUEST_CODE_HANG_UP = 4105
    private const val REQUEST_CODE_CALL_BACK_BASE = 4200

    fun openVoiceUiPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_VOICE_UI
            putExtra(EXTRA_OPEN_VOICE_UI, true)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE_OPEN_VOICE_UI,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    fun acceptIncomingCallPendingIntent(
        context: Context,
        callId: String? = null,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_ACCEPT_INCOMING_CALL
            if (callId != null) putExtra(EXTRA_CALL_ID, callId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE_ACCEPT_CALL,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    fun actionBroadcastPendingIntent(
        context: Context,
        action: String,
        callId: String? = null,
    ): PendingIntent {
        val requestCode = when (action) {
            ACTION_ACCEPT_INCOMING_CALL -> REQUEST_CODE_ACCEPT_CALL
            ACTION_REJECT_INCOMING_CALL -> REQUEST_CODE_REJECT_CALL
            ACTION_TOGGLE_MUTE -> REQUEST_CODE_TOGGLE_MUTE
            ACTION_HANG_UP -> REQUEST_CODE_HANG_UP
            else -> REQUEST_CODE_OPEN_VOICE_UI
        }
        val intent = Intent(context, VoiceCallActionReceiver::class.java).apply {
            this.action = action
            if (callId != null) putExtra(EXTRA_CALL_ID, callId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    fun ensureChannels(context: Context, nm: NotificationManager) {
        val incoming = NotificationChannel(
            CHANNEL_INCOMING_CALL,
            context.getString(R.string.voice_incoming_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val active = NotificationChannel(
            CHANNEL_ACTIVE_CALL,
            context.getString(R.string.voice_active_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val missed = NotificationChannel(
            CHANNEL_MISSED_CALL,
            context.getString(R.string.voice_missed_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(incoming)
        nm.createNotificationChannel(active)
        nm.createNotificationChannel(missed)
    }

    fun canPostNotifications(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED

    fun buildIncomingCallNotification(context: Context, call: IncomingVoiceCall): Notification {
        val displayTitle = when {
            call.isGroupCall && call.sessionName.isNotBlank() -> call.sessionName
            call.callerName.isNotBlank() && call.callerName != "—" -> call.callerName
            call.sessionName.isNotBlank() -> call.sessionName
            else -> context.getString(R.string.voice_incoming_call_title)
        }
        val subtitle = if (call.isGroupCall) {
            val caller = call.callerName.takeIf { it.isNotBlank() && it != "—" }
            if (caller != null) {
                "${context.getString(R.string.voice_incoming_group_call_title)} · $caller"
            } else {
                context.getString(R.string.voice_incoming_group_call_title)
            }
        } else {
            context.getString(R.string.voice_incoming_call_title)
        }
        val acceptPending = acceptIncomingCallPendingIntent(
            context = context,
            callId = call.callId,
        )
        val rejectPending = actionBroadcastPendingIntent(
            context = context,
            action = ACTION_REJECT_INCOMING_CALL,
            callId = call.callId,
        )
        return NotificationCompat.Builder(context, CHANNEL_INCOMING_CALL)
            .setContentTitle(displayTitle)
            .setContentText(subtitle)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openVoiceUiPendingIntent(context))
            .addAction(
                android.R.drawable.ic_menu_call,
                context.getString(R.string.voice_action_accept),
                acceptPending,
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.voice_action_reject),
                rejectPending,
            )
            .build()
    }

    fun showIncomingCall(context: Context, call: IncomingVoiceCall): Boolean {
        if (!canPostNotifications(context)) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannels(context, nm)
        val notification = buildIncomingCallNotification(context, call)
        return runCatching {
            nm.notify(NOTIFICATION_ID_INCOMING_CALL, notification)
            true
        }.getOrDefault(false)
    }

    fun dismissIncomingCall(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val _ = runCatching { nm.cancel(NOTIFICATION_ID_INCOMING_CALL) }
    }

    /** Deterministic notification ID for a missed voice call keyed by session ID. */
    fun missedCallNotificationId(sessionKey: String): Int = NOTIFICATION_ID_MISSED_CALL_BASE + ((sessionKey.hashCode() and 0x7FFF) % 1000)

    /** Builds a MainActivity PendingIntent that starts a return call for a missed voice call. */
    fun callBackMissedCallPendingIntent(
        context: Context,
        call: IncomingVoiceCall,
    ): PendingIntent {
        val sessionKey = call.sessionId.toString()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_CALL_BACK_MISSED_CALL
            putExtra(EXTRA_VOICE_SESSION_ID, sessionKey)
            call.callerId?.let { putExtra(EXTRA_VOICE_CALLER_ID, it.toString()) }
            putExtra(EXTRA_VOICE_CALL_LABEL, call.label)
            putExtra(EXTRA_VOICE_IS_GROUP_CALL, call.isGroupCall)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val requestCode = REQUEST_CODE_CALL_BACK_BASE + ((sessionKey.hashCode() and 0x7FFF) % 1000)
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** Builds a dismissible, non-ongoing missed-call notification with a Call Back action. */
    fun buildMissedCallNotification(context: Context, call: IncomingVoiceCall): Notification {
        val displayTitle = when {
            call.isGroupCall && call.sessionName.isNotBlank() -> call.sessionName
            call.callerName.isNotBlank() && call.callerName != "—" -> call.callerName
            call.sessionName.isNotBlank() -> call.sessionName
            else -> context.getString(R.string.voice_missed_call_title)
        }
        val title = context.getString(
            if (call.isGroupCall) R.string.voice_missed_group_call_title else R.string.voice_missed_call_title,
        )
        val contentText = if (call.isGroupCall) {
            val caller = call.callerName.takeIf { it.isNotBlank() && it != "—" }
            if (caller != null) "$displayTitle · $caller" else displayTitle
        } else {
            displayTitle
        }
        return NotificationCompat.Builder(context, CHANNEL_MISSED_CALL)
            .setContentTitle(title)
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(openVoiceUiPendingIntent(context))
            .addAction(
                android.R.drawable.ic_menu_call,
                context.getString(R.string.voice_action_call_back),
                callBackMissedCallPendingIntent(context, call),
            )
            .build()
    }

    /** Posts a dismissible missed-call notification when OS notifications are permitted. */
    fun showMissedCall(context: Context, call: IncomingVoiceCall): Boolean {
        if (!canPostNotifications(context)) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!runCatching { nm.areNotificationsEnabled() }.getOrDefault(true)) return false
        ensureChannels(context, nm)
        val notification = buildMissedCallNotification(context, call)
        return runCatching {
            nm.notify(missedCallNotificationId(call.sessionId.toString()), notification)
            true
        }.getOrDefault(false)
    }

    /** Cancels a posted missed-call notification for [sessionId]. */
    fun dismissMissedCall(context: Context, sessionId: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val _ = runCatching { nm.cancel(missedCallNotificationId(sessionId)) }
    }

    /** Pure parser for Call Back intent extras so callback routing is deterministically unit-testable. */
    internal fun parseCallBackRequest(
        sessionIdRaw: String?,
        callerIdRaw: String?,
        labelRaw: String?,
        isGroupCall: Boolean,
    ): MissedVoiceCallCallbackRequest? {
        val sessionId = sessionIdRaw?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return null
        val callerId = callerIdRaw?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val label = labelRaw?.trim()?.takeIf { it.isNotEmpty() } ?: "Voice Call"
        return MissedVoiceCallCallbackRequest(
            sessionId = sessionId,
            callerId = callerId,
            label = label,
            isGroupCall = isGroupCall,
        )
    }
}

/** Parsed callback request extracted from a missed-call notification Call Back intent. */
internal data class MissedVoiceCallCallbackRequest(
    val sessionId: UUID,
    val callerId: UUID?,
    val label: String,
    val isGroupCall: Boolean,
)

/**
 * Pure-Kotlin dispatcher for voice notification action broadcasts so Accept, Reject, Mute, and
 * Hang Up flows can be verified deterministically in JVM unit tests.
 */
internal class VoiceCallActionDispatcher(
    private val onAccept: (callId: String?) -> Unit,
    private val onReject: (callId: String?) -> Unit,
    private val onToggleMute: () -> Unit,
    private val onHangUp: () -> Unit,
    private val onDismissIncomingNotification: () -> Unit,
) {
    fun dispatch(action: String?, callId: String?): Boolean = when (action) {
        VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL -> {
            onDismissIncomingNotification()
            onAccept(callId)
            true
        }

        VoiceCallNotifications.ACTION_REJECT_INCOMING_CALL -> {
            onDismissIncomingNotification()
            onReject(callId)
            true
        }

        VoiceCallNotifications.ACTION_TOGGLE_MUTE -> {
            onToggleMute()
            true
        }

        VoiceCallNotifications.ACTION_HANG_UP -> {
            onHangUp()
            true
        }

        else -> false
    }
}
