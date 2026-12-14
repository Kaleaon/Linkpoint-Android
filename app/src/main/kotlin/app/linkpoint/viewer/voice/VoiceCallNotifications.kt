package app.linkpoint.viewer.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.R

/**
 * Constants and pure-Kotlin action dispatch for Lumiya-style WebRTC voice call notifications:
 * - High-priority incoming call `CallStyle` notifications on a dedicated ringtone channel (`voice_incoming_call_v2`)
 *   with `FLAG_INSISTENT` looping audio and Accept/Decline actions.
 * - Ongoing active-call notification actions (Mute/Unmute, Hang Up) and tap-to-open Voice UI.
 */
object VoiceCallNotifications {
    internal const val LEGACY_CHANNEL_INCOMING_CALL = "voice_incoming_call"
    const val CHANNEL_INCOMING_CALL = "voice_incoming_call_v2"
    const val CHANNEL_ACTIVE_CALL = "voice_active_call"

    /** Dedicated ID well outside ViewerService (1) and message notifications (2000..3023). */
    const val NOTIFICATION_ID_INCOMING_CALL = 4101

    const val ACTION_ACCEPT_INCOMING_CALL = "app.linkpoint.viewer.action.VOICE_ACCEPT_CALL"
    const val ACTION_REJECT_INCOMING_CALL = "app.linkpoint.viewer.action.VOICE_REJECT_CALL"
    const val ACTION_TOGGLE_MUTE = "app.linkpoint.viewer.action.VOICE_TOGGLE_MUTE"
    const val ACTION_HANG_UP = "app.linkpoint.viewer.action.VOICE_HANG_UP"
    const val ACTION_OPEN_VOICE_UI = "app.linkpoint.viewer.action.VOICE_OPEN_UI"

    const val EXTRA_CALL_ID = "voice_call_id"
    const val EXTRA_OPEN_VOICE_UI = "open_voice_ui"

    private const val REQUEST_CODE_OPEN_VOICE_UI = 4100
    private const val REQUEST_CODE_ACCEPT_CALL = 4102
    private const val REQUEST_CODE_REJECT_CALL = 4103
    private const val REQUEST_CODE_TOGGLE_MUTE = 4104
    private const val REQUEST_CODE_HANG_UP = 4105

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

    fun buildIncomingChannelSettingsIntent(packageName: String): Intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_INCOMING_CALL)
    }

    fun ensureChannels(context: Context, nm: NotificationManager) {
        val ringtoneAudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val ringtoneUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val incoming = NotificationChannel(
            CHANNEL_INCOMING_CALL,
            context.getString(R.string.voice_incoming_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            setSound(ringtoneUri, ringtoneAudioAttributes)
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
        registerVoiceCallChannels(
            deleteLegacyChannel = { legacyId -> nm.deleteNotificationChannel(legacyId) },
            createIncomingChannel = { nm.createNotificationChannel(incoming) },
            createActiveChannel = { nm.createNotificationChannel(active) },
        )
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
        val caller = Person.Builder()
            .setName(displayTitle)
            .setImportant(true)
            .build()
        val acceptPending = acceptIncomingCallPendingIntent(
            context = context,
            callId = call.callId,
        )
        val rejectPending = actionBroadcastPendingIntent(
            context = context,
            action = ACTION_REJECT_INCOMING_CALL,
            callId = call.callId,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_INCOMING_CALL)
            .setContentTitle(displayTitle)
            .setContentText(subtitle)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openVoiceUiPendingIntent(context))
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, rejectPending, acceptPending))
            .build()
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        return notification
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
}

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

/**
 * Registers the current voice call notification channels (`voice_incoming_call_v2` and
 * `voice_active_call`) and deletes the retired `voice_incoming_call` channel so existing
 * installs receive the updated ringtone audio attributes.
 */
internal fun registerVoiceCallChannels(
    deleteLegacyChannel: (String) -> Unit,
    createIncomingChannel: () -> Unit,
    createActiveChannel: () -> Unit,
) {
    try {
        deleteLegacyChannel(VoiceCallNotifications.LEGACY_CHANNEL_INCOMING_CALL)
    } catch (_: Exception) {
        // Ignore OEM NotificationManager failures when cleaning up the retired legacy channel.
    }
    createIncomingChannel()
    createActiveChannel()
}
