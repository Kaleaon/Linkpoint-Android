package app.linkpoint.viewer.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.viewer.AsyncBroadcastReceiverRunner
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.data.NotificationToneUriValidator
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Constants and pure-Kotlin action dispatch for Lumiya-style WebRTC voice call notifications:
 * - High-priority incoming call `CallStyle` notifications on a dedicated ringtone channel (`voice_incoming_call_v2`)
 *   with `FLAG_INSISTENT` looping audio and Accept/Decline actions.
 * - Ongoing active-call notification actions (Mute/Unmute, Hang Up) and tap-to-open Voice UI.
 */
object VoiceCallNotifications {
    private const val TAG = "VoiceCallNotifications"

    const val LEGACY_CHANNEL_INCOMING_CALL = "voice_incoming_call"
    internal const val VIP_INCOMING_CALL_CHANNEL_PREFIX = "voice_vip_incoming_call"
    const val DEFAULT_INCOMING_CALL_CHANNEL_REVISION = Prefs.DEFAULT_INCOMING_VOICE_CALL_CHANNEL_REVISION
    const val CHANNEL_INCOMING_CALL = "voice_incoming_call_v2"
    const val CHANNEL_VIP_INCOMING_CALL = "voice_vip_incoming_call_v2"
    const val CHANNEL_ACTIVE_CALL = "voice_active_call"
    const val CHANNEL_MISSED_CALL = "voice_missed_call"
    internal const val LEGACY_CHANNEL_MISSED_CALL = CHANNEL_MISSED_CALL
    internal const val VIP_MISSED_CALL_CHANNEL_PREFIX = "voice_vip_missed_call"
    const val CHANNEL_VIP_MISSED_CALL = "voice_vip_missed_call_v1"
    const val DEFAULT_MISSED_CALL_CHANNEL_REVISION = Prefs.DEFAULT_MISSED_VOICE_CALL_CHANNEL_REVISION

    /**
     * Returns the versioned incoming voice call channel ID (`voice_incoming_call_v<revision>`,
     * or `voice_vip_incoming_call_v<revision>` when [isVipCaller] is `true`).
     */
    fun incomingCallChannelId(
        revision: Int = DEFAULT_INCOMING_CALL_CHANNEL_REVISION,
        isVipCaller: Boolean = false,
    ): String {
        val resolvedRevision = revision.coerceAtLeast(DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val prefix = if (isVipCaller) VIP_INCOMING_CALL_CHANNEL_PREFIX else LEGACY_CHANNEL_INCOMING_CALL
        return "${prefix}_v$resolvedRevision"
    }

    /**
     * Returns the versioned missed voice call channel ID (`voice_missed_call_v<revision>`,
     * or `voice_vip_missed_call_v<revision>` when [isVipCaller] is `true`).
     */
    fun missedCallChannelId(
        revision: Int = DEFAULT_MISSED_CALL_CHANNEL_REVISION,
        isVipCaller: Boolean = false,
    ): String {
        val resolvedRevision = revision.coerceAtLeast(DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        val prefix = if (isVipCaller) VIP_MISSED_CALL_CHANNEL_PREFIX else LEGACY_CHANNEL_MISSED_CALL
        return "${prefix}_v$resolvedRevision"
    }

    /** Dedicated ID well outside ViewerService (1) and message notifications (2000..3023). */
    const val NOTIFICATION_ID_INCOMING_CALL = 4101
    const val NOTIFICATION_ID_MISSED_CALL_BASE = 4200

    const val ACTION_ACCEPT_INCOMING_CALL = "app.linkpoint.viewer.action.VOICE_ACCEPT_CALL"
    const val ACTION_REJECT_INCOMING_CALL = "app.linkpoint.viewer.action.VOICE_REJECT_CALL"
    const val ACTION_CALL_BACK_MISSED_CALL = "app.linkpoint.viewer.action.VOICE_CALL_BACK"
    const val ACTION_TOGGLE_MUTE = "app.linkpoint.viewer.action.VOICE_TOGGLE_MUTE"
    const val ACTION_TOGGLE_SPEAKER = "app.linkpoint.viewer.action.VOICE_TOGGLE_SPEAKER"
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
    private const val REQUEST_CODE_TOGGLE_SPEAKER = 4106
    private const val REQUEST_CODE_CALL_BACK_BASE = 4200

    data class ActiveVoiceCallNotification(
        val call: IncomingVoiceCall,
        val channelRevision: Int,
        val toneUri: String? = null,
        val isVipCaller: Boolean = false,
        val redacted: Boolean = false,
    )

    private val incomingCallLock = Any()
    private var incomingCallGeneration: Long = 0L
    private var pendingIncomingCallId: String? = null

    @Volatile
    var activeIncomingCall: ActiveVoiceCallNotification? = null

    val activeMissedCalls = ConcurrentHashMap<String, ActiveVoiceCallNotification>()

    fun clearTrackedNotificationsForTest() {
        synchronized(incomingCallLock) {
            incomingCallGeneration++
            pendingIncomingCallId = null
            activeIncomingCall = null
        }
        activeMissedCalls.clear()
    }

    fun openVoiceUiIntent(context: Context): Intent = MediaAudioHostBridge.createMainActivityIntent(context).apply {
        action = ACTION_OPEN_VOICE_UI
        putExtra(EXTRA_OPEN_VOICE_UI, true)
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }

    fun openVoiceUiPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_CODE_OPEN_VOICE_UI,
        openVoiceUiIntent(context),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun acceptIncomingCallPendingIntent(
        context: Context,
        callId: String,
    ): PendingIntent {
        val normalizedCallId = callId.trim()
        require(normalizedCallId.isNotEmpty()) { "callId must not be blank" }
        val intent = MediaAudioHostBridge.createVoiceCallAcceptIntent(context).apply {
            action = ACTION_ACCEPT_INCOMING_CALL
            putExtra(EXTRA_CALL_ID, normalizedCallId)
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
            ACTION_TOGGLE_SPEAKER -> REQUEST_CODE_TOGGLE_SPEAKER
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

    fun buildIncomingChannelSettingsIntent(
        packageName: String,
        revision: Int = DEFAULT_INCOMING_CALL_CHANNEL_REVISION,
        isVipCaller: Boolean = false,
    ): Intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        putExtra(Settings.EXTRA_CHANNEL_ID, incomingCallChannelId(revision, isVipCaller = isVipCaller))
    }

    fun buildMissedChannelSettingsIntent(
        packageName: String,
        revision: Int = DEFAULT_MISSED_CALL_CHANNEL_REVISION,
        isVipCaller: Boolean = false,
    ): Intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        putExtra(Settings.EXTRA_CHANNEL_ID, missedCallChannelId(revision, isVipCaller = isVipCaller))
    }

    /**
     * Returns `true` when Android's live incoming voice call `NotificationChannel` (standard or VIP)
     * currently has Override Do Not Disturb enabled (`NotificationChannel.canBypassDnd()`).
     */
    fun canIncomingCallChannelBypassDnd(
        context: Context,
        revision: Int? = null,
        isVipCaller: Boolean = true,
    ): Boolean = runCatching {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return@runCatching false
        val resolvedRevision = (
            revision ?: runCatching { Prefs(context).incomingVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
            ).coerceAtLeast(DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val channel = nm.getNotificationChannel(incomingCallChannelId(resolvedRevision, isVipCaller = isVipCaller))
            ?: return@runCatching false
        channel.canBypassDnd()
    }.getOrDefault(false)

    /**
     * Returns `true` when Android's live missed voice call `NotificationChannel` (standard or VIP)
     * currently has Override Do Not Disturb enabled (`NotificationChannel.canBypassDnd()`).
     */
    fun canMissedCallChannelBypassDnd(
        context: Context,
        revision: Int? = null,
        isVipCaller: Boolean = true,
    ): Boolean = runCatching {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return@runCatching false
        val resolvedRevision = (
            revision ?: runCatching { Prefs(context).missedVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_MISSED_CALL_CHANNEL_REVISION)
            ).coerceAtLeast(DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        val channel = nm.getNotificationChannel(missedCallChannelId(resolvedRevision, isVipCaller = isVipCaller))
            ?: return@runCatching false
        channel.canBypassDnd()
    }.getOrDefault(false)

    /**
     * Returns `true` when the active VIP incoming voice call channel is not blocked
     * (`importance != IMPORTANCE_NONE`) and has user-approved Override Do Not Disturb enabled
     * (`canBypassDnd() == true`).
     */
    fun canVipIncomingCallChannelAlertUnderDnd(
        context: Context,
        revision: Int? = null,
    ): Boolean = runCatching {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return@runCatching false
        val resolvedRevision = (
            revision ?: runCatching { Prefs(context).incomingVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
            ).coerceAtLeast(DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val channel = nm.getNotificationChannel(incomingCallChannelId(resolvedRevision, isVipCaller = true))
            ?: return@runCatching false
        channel.importance != NotificationManager.IMPORTANCE_NONE && channel.canBypassDnd()
    }.getOrDefault(false)

    fun ensureChannels(
        context: Context,
        nm: NotificationManager,
        incomingRevision: Int? = null,
        incomingToneUri: String? = null,
        missedRevision: Int? = null,
        missedToneUri: String? = null,
    ) {
        val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
        val resolvedRevision = (
            incomingRevision ?: runCatching { Prefs(context).incomingVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
            ).coerceAtLeast(DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val resolvedToneUri = if (incomingRevision != null) {
            incomingToneUri
        } else {
            incomingToneUri ?: runCatching { Prefs(context).incomingVoiceCallRingtoneUri }.getOrNull()
        }
        val resolvedMissedRevision = (
            missedRevision ?: runCatching { Prefs(context).missedVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_MISSED_CALL_CHANNEL_REVISION)
            ).coerceAtLeast(DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        val resolvedMissedToneUri = if (missedRevision != null) {
            missedToneUri
        } else {
            missedToneUri ?: runCatching { Prefs(context).missedVoiceCallToneUri }.getOrNull()
        }

        val incomingChannelId = incomingCallChannelId(resolvedRevision)
        val vipIncomingChannelId = incomingCallChannelId(resolvedRevision, isVipCaller = true)
        val missedChannelId = missedCallChannelId(resolvedMissedRevision)
        val vipMissedChannelId = missedCallChannelId(resolvedMissedRevision, isVipCaller = true)
        val existingIncoming = runCatching { nm.getNotificationChannel(incomingChannelId) }.getOrNull()
        val existingVipIncoming = runCatching { nm.getNotificationChannel(vipIncomingChannelId) }.getOrNull()
        val existingMissed = runCatching { nm.getNotificationChannel(missedChannelId) }.getOrNull()
        val existingVipMissed = runCatching { nm.getNotificationChannel(vipMissedChannelId) }.getOrNull()
        val incoming = createIncomingCallChannel(
            localized = localized,
            channelId = incomingChannelId,
            toneUri = resolvedToneUri,
            priorChannel = existingIncoming,
            preserveExistingSound = existingIncoming != null,
        )
        val vipIncomingPrior = existingVipIncoming ?: existingIncoming
        val vipIncoming = createIncomingCallChannel(
            localized = localized,
            channelId = vipIncomingChannelId,
            toneUri = resolvedToneUri,
            priorChannel = vipIncomingPrior,
            preserveExistingSound = vipIncomingPrior != null,
            isVipChannel = true,
        )
        val active = NotificationChannel(
            CHANNEL_ACTIVE_CALL,
            MediaAudioHostBridge.getString(localized, MediaAudioStringKey.VOICE_ACTIVE_CHANNEL),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val missed = createMissedCallChannel(
            localized = localized,
            channelId = missedChannelId,
            toneUri = resolvedMissedToneUri,
            priorChannel = existingMissed,
            preserveExistingSound = existingMissed != null,
        )
        val vipMissedPrior = existingVipMissed ?: existingMissed
        val vipMissed = createMissedCallChannel(
            localized = localized,
            channelId = vipMissedChannelId,
            toneUri = resolvedMissedToneUri,
            priorChannel = vipMissedPrior,
            preserveExistingSound = vipMissedPrior != null,
            isVipChannel = true,
        )
        registerVoiceCallChannels(
            deleteLegacyChannel = { legacyId -> nm.deleteNotificationChannel(legacyId) },
            createIncomingChannel = { nm.createNotificationChannel(incoming) },
            createActiveChannel = { nm.createNotificationChannel(active) },
            createMissedChannel = { nm.createNotificationChannel(missed) },
            deleteLegacyMissedChannel = { legacyId -> nm.deleteNotificationChannel(legacyId) },
            createVipIncomingChannel = { nm.createNotificationChannel(vipIncoming) },
            createVipMissedChannel = { nm.createNotificationChannel(vipMissed) },
        )
        MediaAudioHostBridge.drainRetiredNotificationChannels(
            context = context,
            activeChannelIds = setOf(
                incomingChannelId,
                vipIncomingChannelId,
                missedChannelId,
                vipMissedChannelId,
                CHANNEL_ACTIVE_CALL,
            ),
        )
    }

    /**
     * Rotates the missed voice call Android `NotificationChannel` from [previousRevision] to
     * [newRevision] with [toneUri] and `USAGE_NOTIFICATION`, preserving user OS customizations
     * and enqueuing the superseded channel ID for deferred deletion.
     */
    fun rotateMissedCallChannel(
        context: Context,
        previousRevision: Int,
        newRevision: Int,
        toneUri: String?,
    ): String {
        val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
        val nm = localized.getSystemService(NotificationManager::class.java)
            ?: return missedCallChannelId(newRevision)
        val priorId = missedCallChannelId(previousRevision)
        val nextChannelId = missedCallChannelId(newRevision)
        val priorVipId = missedCallChannelId(previousRevision, isVipCaller = true)
        val nextVipChannelId = missedCallChannelId(newRevision, isVipCaller = true)
        val priorChannel = runCatching {
            nm.getNotificationChannel(priorId) ?: nm.getNotificationChannel(LEGACY_CHANNEL_MISSED_CALL)
        }.getOrNull()
        val priorVipChannel = runCatching { nm.getNotificationChannel(priorVipId) }.getOrNull() ?: priorChannel
        val nextId = rotateMissedCallChannel(
            previousRevision = previousRevision,
            nextRevision = newRevision,
            toneUri = toneUri,
            deleteChannel = { oldId ->
                MediaAudioHostBridge.retireNotificationChannel(
                    context = context,
                    channelId = oldId,
                    protectedChannelId = nextChannelId,
                )
            },
            createChannel = { versionedId, uri ->
                nm.createNotificationChannel(
                    createMissedCallChannel(
                        localized = localized,
                        channelId = versionedId,
                        toneUri = uri,
                        priorChannel = priorChannel,
                    ),
                )
            },
        )
        nm.createNotificationChannel(
            createMissedCallChannel(
                localized = localized,
                channelId = nextVipChannelId,
                toneUri = toneUri,
                priorChannel = priorVipChannel,
                isVipChannel = true,
            ),
        )
        if (priorVipId != nextVipChannelId) {
            MediaAudioHostBridge.retireNotificationChannel(
                context = context,
                channelId = priorVipId,
                protectedChannelId = nextVipChannelId,
            )
        }
        val _ = runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_MISSED_CALL) }
        return nextId
    }

    /**
     * Returns `true` when all existing active missed voice call `NotificationChannel`s (standard
     * and VIP) at [revision] already match the expected notification sound for [expectedToneUri]
     * (or when OS channel inspection is unavailable / neither channel exists yet).
     */
    fun currentMissedCallChannelSoundMatches(
        context: Context,
        revision: Int,
        expectedToneUri: String?,
    ): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return true
        val channels = listOf(
            missedCallChannelId(revision, isVipCaller = false),
            missedCallChannelId(revision, isVipCaller = true),
        ).mapNotNull { id -> runCatching { nm.getNotificationChannel(id) }.getOrNull() }
        if (channels.isEmpty()) return true
        return channels.all { existing ->
            MediaAudioHostBridge.channelSoundMatches(
                existingSound = existing.sound,
                expectedToneUri = expectedToneUri,
                resolveSound = { uri -> resolveMissedCallSoundUri(context, uri) },
            )
        }
    }

    /**
     * Rotates the incoming voice call Android `NotificationChannel` from [previousRevision] to
     * [newRevision] with [toneUri] and `USAGE_NOTIFICATION_RINGTONE`, preserving user OS
     * customizations and enqueuing the superseded channel ID for deferred deletion.
     */
    fun rotateIncomingCallChannel(
        context: Context,
        previousRevision: Int,
        newRevision: Int,
        toneUri: String?,
    ): String {
        val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
        val nm = localized.getSystemService(NotificationManager::class.java)
            ?: return incomingCallChannelId(newRevision)
        val priorId = incomingCallChannelId(previousRevision)
        val nextChannelId = incomingCallChannelId(newRevision)
        val priorVipId = incomingCallChannelId(previousRevision, isVipCaller = true)
        val nextVipChannelId = incomingCallChannelId(newRevision, isVipCaller = true)
        val priorChannel = runCatching { nm.getNotificationChannel(priorId) }.getOrNull()
        val priorVipChannel = runCatching { nm.getNotificationChannel(priorVipId) }.getOrNull() ?: priorChannel
        val nextId = rotateIncomingCallChannel(
            previousRevision = previousRevision,
            nextRevision = newRevision,
            toneUri = toneUri,
            deleteChannel = { oldId ->
                MediaAudioHostBridge.retireNotificationChannel(
                    context = context,
                    channelId = oldId,
                    protectedChannelId = nextChannelId,
                )
            },
            createChannel = { versionedId, uri ->
                nm.createNotificationChannel(
                    createIncomingCallChannel(
                        localized = localized,
                        channelId = versionedId,
                        toneUri = uri,
                        priorChannel = priorChannel,
                    ),
                )
            },
        )
        nm.createNotificationChannel(
            createIncomingCallChannel(
                localized = localized,
                channelId = nextVipChannelId,
                toneUri = toneUri,
                priorChannel = priorVipChannel,
                isVipChannel = true,
            ),
        )
        if (priorVipId != nextVipChannelId) {
            MediaAudioHostBridge.retireNotificationChannel(
                context = context,
                channelId = priorVipId,
                protectedChannelId = nextVipChannelId,
            )
        }
        return nextId
    }

    /**
     * Returns `true` when all existing active incoming voice call `NotificationChannel`s (standard
     * and VIP) at [revision] already match the expected ringtone sound for [expectedToneUri]
     * (or when OS channel inspection is unavailable / neither channel exists yet).
     */
    fun currentIncomingCallChannelSoundMatches(
        context: Context,
        revision: Int,
        expectedToneUri: String?,
    ): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return true
        val channels = listOf(
            incomingCallChannelId(revision, isVipCaller = false),
            incomingCallChannelId(revision, isVipCaller = true),
        ).mapNotNull { id -> runCatching { nm.getNotificationChannel(id) }.getOrNull() }
        if (channels.isEmpty()) return true
        return channels.all { existing ->
            MediaAudioHostBridge.channelSoundMatches(
                existingSound = existing.sound,
                expectedToneUri = expectedToneUri,
                resolveSound = { uri -> resolveIncomingRingtoneSoundUri(context, uri) },
            )
        }
    }

    private fun createIncomingCallChannel(
        localized: Context,
        channelId: String,
        toneUri: String?,
        priorChannel: NotificationChannel?,
        preserveExistingSound: Boolean = false,
        isVipChannel: Boolean = false,
    ): NotificationChannel {
        val ringtoneAudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val importance = priorChannel?.importance ?: NotificationManager.IMPORTANCE_HIGH
        val channelNameKey = if (isVipChannel) {
            MediaAudioStringKey.VOICE_VIP_INCOMING_CHANNEL
        } else {
            MediaAudioStringKey.VOICE_INCOMING_CHANNEL
        }
        return NotificationChannel(
            channelId,
            MediaAudioHostBridge.getString(localized, channelNameKey),
            importance,
        ).apply {
            if (priorChannel != null) {
                val shouldVibrate = priorChannel.shouldVibrate()
                enableVibration(shouldVibrate)
                val pattern = priorChannel.vibrationPattern
                if (shouldVibrate && pattern != null && pattern.isNotEmpty()) {
                    vibrationPattern = pattern.copyOf()
                }
                lightColor = priorChannel.lightColor
                enableLights(priorChannel.shouldShowLights())
                lockscreenVisibility = priorChannel.lockscreenVisibility
                setShowBadge(priorChannel.canShowBadge())
            } else {
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            if (preserveExistingSound && priorChannel != null) {
                setSound(priorChannel.sound, priorChannel.audioAttributes)
            } else if (Prefs.isSilentNotificationTone(toneUri)) {
                setSound(null, null)
            } else {
                setSound(resolveIncomingRingtoneSoundUri(localized, toneUri), ringtoneAudioAttributes)
            }
        }
    }

    internal fun resolveIncomingRingtoneSoundUri(
        context: Context,
        toneUri: String?,
    ): Uri? = NotificationToneUriValidator.resolveSoundUri(
        context = context,
        toneUri = toneUri,
        ringtoneType = RingtoneManager.TYPE_RINGTONE,
        fallbackDefaultUri = Settings.System.DEFAULT_RINGTONE_URI,
    )

    private fun createMissedCallChannel(
        localized: Context,
        channelId: String,
        toneUri: String?,
        priorChannel: NotificationChannel?,
        preserveExistingSound: Boolean = false,
        isVipChannel: Boolean = false,
    ): NotificationChannel {
        val notificationAudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val importance = priorChannel?.importance ?: NotificationManager.IMPORTANCE_DEFAULT
        val channelNameKey = if (isVipChannel) {
            MediaAudioStringKey.VOICE_VIP_MISSED_CHANNEL
        } else {
            MediaAudioStringKey.VOICE_MISSED_CHANNEL
        }
        return NotificationChannel(
            channelId,
            MediaAudioHostBridge.getString(localized, channelNameKey),
            importance,
        ).apply {
            if (priorChannel != null) {
                val shouldVibrate = priorChannel.shouldVibrate()
                enableVibration(shouldVibrate)
                val pattern = priorChannel.vibrationPattern
                if (shouldVibrate && pattern != null && pattern.isNotEmpty()) {
                    vibrationPattern = pattern.copyOf()
                }
                lightColor = priorChannel.lightColor
                enableLights(priorChannel.shouldShowLights())
                lockscreenVisibility = priorChannel.lockscreenVisibility
                setShowBadge(priorChannel.canShowBadge())
            } else {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            if (preserveExistingSound && priorChannel != null) {
                setSound(priorChannel.sound, priorChannel.audioAttributes)
            } else if (Prefs.isSilentNotificationTone(toneUri)) {
                setSound(null, null)
            } else {
                setSound(resolveMissedCallSoundUri(localized, toneUri), notificationAudioAttributes)
            }
        }
    }

    internal fun resolveMissedCallSoundUri(
        context: Context,
        toneUri: String?,
    ): Uri? = NotificationToneUriValidator.resolveSoundUri(
        context = context,
        toneUri = toneUri,
        ringtoneType = RingtoneManager.TYPE_NOTIFICATION,
        fallbackDefaultUri = Settings.System.DEFAULT_NOTIFICATION_URI,
    )

    fun canPostNotifications(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        context.checkSelfPermission(
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED

    fun buildIncomingCallNotification(
        context: Context,
        call: IncomingVoiceCall,
        channelRevision: Int? = null,
        onlyAlertOnce: Boolean = false,
        isVipCaller: Boolean = false,
        hideNames: Boolean? = null,
    ): Notification {
        val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
        val effectiveHideNames = hideNames ?: MediaAudioHostBridge.getNotificationPrivacyPolicy(context).hideNames
        val activeChannelId = incomingCallChannelId(
            revision = channelRevision ?: runCatching { Prefs(context).incomingVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_INCOMING_CALL_CHANNEL_REVISION),
            isVipCaller = isVipCaller,
        )
        val text = formatIncomingCallNotificationText(
            call = call,
            incomingCallTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.VOICE_INCOMING_CALL_TITLE),
            incomingGroupCallTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.VOICE_INCOMING_GROUP_CALL_TITLE),
            hideNames = effectiveHideNames,
        )
        val caller = Person.Builder()
            .setName(text.title)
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
        val builder = NotificationCompat.Builder(localized, activeChannelId)
            .setContentTitle(text.title)
            .setContentText(text.subtitle)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setContentIntent(openVoiceUiPendingIntent(context))
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, rejectPending, acceptPending))
        PrivacyShieldPolicy.resolveNotificationVisibility(shouldRedact = effectiveHideNames)?.let {
            val _ = builder.setVisibility(it)
        }
        val notification = builder.build()
        if (!onlyAlertOnce) {
            notification.flags = notification.flags or Notification.FLAG_INSISTENT
        }
        return notification
    }

    fun showIncomingCall(
        context: Context,
        call: IncomingVoiceCall,
        channelRevision: Int? = null,
        toneUri: String? = null,
        isVipCaller: Boolean = false,
        hideNames: Boolean? = null,
    ): Boolean {
        if (!canPostNotifications(context)) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        val effectiveHideNames = hideNames ?: MediaAudioHostBridge.getNotificationPrivacyPolicy(context).hideNames
        val resolvedRevision = (
            channelRevision ?: runCatching { Prefs(context).incomingVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
            ).coerceAtLeast(DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        val resolvedToneUri = if (channelRevision != null) {
            toneUri
        } else {
            toneUri ?: runCatching { Prefs(context).incomingVoiceCallRingtoneUri }.getOrNull()
        }
        val showGeneration = synchronized(incomingCallLock) {
            val nextGen = ++incomingCallGeneration
            pendingIncomingCallId = call.callId
            nextGen
        }
        ensureChannels(
            context = context,
            nm = nm,
            incomingRevision = resolvedRevision,
            incomingToneUri = resolvedToneUri,
        )
        val stillCurrentBeforePost = synchronized(incomingCallLock) {
            incomingCallGeneration == showGeneration
        }
        if (!stillCurrentBeforePost) {
            return false
        }
        val posted = try {
            routeIncomingCallNotification(
                isServiceAvailable = { MediaAudioHostBridge.isViewerServiceAvailable() },
                buildCallStyle = {
                    buildIncomingCallNotification(
                        context = context,
                        call = call,
                        channelRevision = resolvedRevision,
                        isVipCaller = isVipCaller,
                        hideNames = effectiveHideNames,
                    )
                },
                showInService = { notification -> MediaAudioHostBridge.showIncomingCallInViewerService(notification) },
                buildFallback = {
                    buildIncomingCallFallbackNotification(
                        context = context,
                        call = call,
                        channelRevision = resolvedRevision,
                        isVipCaller = isVipCaller,
                        hideNames = effectiveHideNames,
                    )
                },
                postFallback = { notification ->
                    nm.notify(NOTIFICATION_ID_INCOMING_CALL, notification)
                    true
                },
            )
        } catch (t: Throwable) {
            synchronized(incomingCallLock) {
                if (incomingCallGeneration == showGeneration) {
                    pendingIncomingCallId = null
                }
            }
            throw t
        }
        val shouldCleanUpSupersededPost = synchronized(incomingCallLock) {
            if (incomingCallGeneration == showGeneration) {
                pendingIncomingCallId = null
                if (posted) {
                    activeIncomingCall = ActiveVoiceCallNotification(
                        call = call,
                        channelRevision = resolvedRevision,
                        toneUri = resolvedToneUri,
                        isVipCaller = isVipCaller,
                        redacted = effectiveHideNames,
                    )
                }
                false
            } else {
                posted && activeIncomingCall == null && pendingIncomingCallId == null
            }
        }
        if (shouldCleanUpSupersededPost) {
            val _ = MediaAudioHostBridge.dismissIncomingCallInViewerService()
            val _ = runCatching { nm.cancel(NOTIFICATION_ID_INCOMING_CALL) }
            MediaAudioHostBridge.drainRetiredNotificationChannels(context)
            return false
        }
        return posted
    }

    fun dismissIncomingCall(
        context: Context,
        expectedCallId: String? = null,
    ) {
        val normalizedExpectedCallId = expectedCallId?.trim()?.takeIf { it.isNotEmpty() }
        val shouldDismiss = synchronized(incomingCallLock) {
            val currentCallId = pendingIncomingCallId ?: activeIncomingCall?.call?.callId
            if (normalizedExpectedCallId != null && currentCallId != null && currentCallId != normalizedExpectedCallId) {
                false
            } else {
                incomingCallGeneration++
                pendingIncomingCallId = null
                activeIncomingCall = null
                true
            }
        }
        if (!shouldDismiss) return
        val _ = MediaAudioHostBridge.dismissIncomingCallInViewerService()
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val _ = runCatching { nm.cancel(NOTIFICATION_ID_INCOMING_CALL) }
        MediaAudioHostBridge.drainRetiredNotificationChannels(context)
    }

    /**
     * Builds a `NotificationCompat.CallStyle.forOngoingCall` style for an active voice call
     * so ongoing notifications stay aligned with Jetpack `core-telecom` call presentation.
     */
    fun buildOngoingCallStyle(
        callerName: CharSequence,
        hangUpPending: PendingIntent,
        defaultCallerName: CharSequence = "",
    ): NotificationCompat.CallStyle {
        val resolvedName = callerName.toString().trim().ifEmpty { defaultCallerName.toString().trim() }
        val caller = Person.Builder()
            .setName(resolvedName)
            .setImportant(true)
            .build()
        return NotificationCompat.CallStyle.forOngoingCall(caller, hangUpPending)
    }

    /**
     * Synchronizes incoming-call notification visibility with Telecom call state so answering,
     * rejecting, or disconnecting via Bluetooth headset, Android Auto, or Wear OS dismisses any
     * stale incoming call alert immediately.
     */
    fun syncWithTelecomState(
        context: Context,
        telecomCallActive: Boolean,
        incomingCallPending: Boolean,
    ) {
        if (telecomCallActive || !incomingCallPending) {
            dismissIncomingCall(context)
        }
    }

    /**
     * Builds a standard high-priority incoming-call notification without `CallStyle` for use
     * when [ViewerService] is unavailable so Android 14+ does not reject the alert.
     */
    fun buildIncomingCallFallbackNotification(
        context: Context,
        call: IncomingVoiceCall,
        channelRevision: Int? = null,
        onlyAlertOnce: Boolean = false,
        isVipCaller: Boolean = false,
        hideNames: Boolean? = null,
    ): Notification {
        val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
        val effectiveHideNames = hideNames ?: MediaAudioHostBridge.getNotificationPrivacyPolicy(context).hideNames
        val activeChannelId = incomingCallChannelId(
            revision = channelRevision ?: runCatching { Prefs(context).incomingVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_INCOMING_CALL_CHANNEL_REVISION),
            isVipCaller = isVipCaller,
        )
        val text = formatIncomingCallNotificationText(
            call = call,
            incomingCallTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.VOICE_INCOMING_CALL_TITLE),
            incomingGroupCallTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.VOICE_INCOMING_GROUP_CALL_TITLE),
            hideNames = effectiveHideNames,
        )
        val acceptPending = acceptIncomingCallPendingIntent(
            context = context,
            callId = call.callId,
        )
        val rejectPending = actionBroadcastPendingIntent(
            context = context,
            action = ACTION_REJECT_INCOMING_CALL,
            callId = call.callId,
        )
        val builder = NotificationCompat.Builder(localized, activeChannelId)
            .setContentTitle(text.title)
            .setContentText(text.subtitle)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setContentIntent(openVoiceUiPendingIntent(context))
            .addAction(
                android.R.drawable.ic_menu_call,
                MediaAudioHostBridge.getString(localized, MediaAudioStringKey.SOCIAL_VOICE_CALL_ACCEPT),
                acceptPending,
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                MediaAudioHostBridge.getString(localized, MediaAudioStringKey.SOCIAL_VOICE_CALL_DECLINE),
                rejectPending,
            )
        PrivacyShieldPolicy.resolveNotificationVisibility(shouldRedact = effectiveHideNames)?.let {
            val _ = builder.setVisibility(it)
        }
        val notification = builder.build()
        if (!onlyAlertOnce) {
            notification.flags = notification.flags or Notification.FLAG_INSISTENT
        }
        return notification
    }

    fun routeIncomingCallNotification(
        isServiceAvailable: () -> Boolean,
        buildCallStyle: () -> Notification,
        showInService: (Notification) -> Boolean,
        buildFallback: () -> Notification,
        postFallback: (Notification) -> Boolean,
        logWarning: (String, Throwable?) -> Unit = { message, error ->
            val _ = runCatching {
                if (error != null) Log.w(TAG, message, error) else Log.w(TAG, message)
            }
        },
    ): Boolean {
        if (isServiceAvailable()) {
            val hosted = runCatching {
                showInService(buildCallStyle())
            }.getOrElse { error ->
                logWarning("ViewerService incoming CallStyle promotion failed; falling back", error)
                false
            }
            if (hosted) return true
        }
        return runCatching {
            val posted = postFallback(buildFallback())
            if (!posted) {
                logWarning("Failed to post incoming call notification via ViewerService and fallback", null)
            }
            posted
        }.getOrElse { error ->
            logWarning("Failed to post incoming call notification via ViewerService and fallback", error)
            false
        }
    }

    /** Deterministic notification ID for a missed voice call keyed by session ID. */
    fun missedCallNotificationId(sessionKey: String): Int = NOTIFICATION_ID_MISSED_CALL_BASE + ((sessionKey.hashCode() and 0x7FFF) % 1000)

    /** Builds a non-exported trampoline PendingIntent that starts a return call for a missed voice call. */
    fun callBackMissedCallPendingIntent(
        context: Context,
        call: IncomingVoiceCall,
    ): PendingIntent {
        val sessionKey = call.sessionId.toString()
        val intent = MediaAudioHostBridge.createVoiceCallAcceptIntent(context).apply {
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
    fun buildMissedCallNotification(
        context: Context,
        call: IncomingVoiceCall,
        channelRevision: Int? = null,
        onlyAlertOnce: Boolean = false,
        isVipCaller: Boolean = false,
        hideNames: Boolean? = null,
    ): Notification {
        val localized = MediaAudioHostBridge.wrapLocalizedContext(context)
        val effectiveHideNames = hideNames ?: MediaAudioHostBridge.getNotificationPrivacyPolicy(context).hideNames
        val activeChannelId = missedCallChannelId(
            revision = channelRevision ?: runCatching { Prefs(context).missedVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_MISSED_CALL_CHANNEL_REVISION),
            isVipCaller = isVipCaller,
        )
        val text = formatMissedCallNotificationText(
            call = call,
            missedCallTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.VOICE_MISSED_CALL_TITLE),
            missedGroupCallTitle = MediaAudioHostBridge.getString(localized, MediaAudioStringKey.VOICE_MISSED_GROUP_CALL_TITLE),
            hideNames = effectiveHideNames,
        )
        val builder = NotificationCompat.Builder(localized, activeChannelId)
            .setContentTitle(text.title)
            .setContentText(text.subtitle)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(false)
            .setAutoCancel(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setContentIntent(openVoiceUiPendingIntent(context))
            .addAction(
                android.R.drawable.ic_menu_call,
                MediaAudioHostBridge.getString(localized, MediaAudioStringKey.VOICE_ACTION_CALL_BACK),
                callBackMissedCallPendingIntent(context, call),
            )
        PrivacyShieldPolicy.resolveNotificationVisibility(shouldRedact = effectiveHideNames)?.let {
            val _ = builder.setVisibility(it)
        }
        return builder.build()
    }

    data class VoiceCallNotificationText(
        val title: String,
        val subtitle: String,
    )

    fun formatIncomingCallNotificationText(
        call: IncomingVoiceCall,
        incomingCallTitle: String,
        incomingGroupCallTitle: String,
        hideNames: Boolean = false,
    ): VoiceCallNotificationText {
        if (hideNames) {
            val genericTitle = if (call.isGroupCall) incomingGroupCallTitle else incomingCallTitle
            return VoiceCallNotificationText(title = genericTitle, subtitle = genericTitle)
        }
        val displayTitle = when {
            call.isGroupCall && call.sessionName.isNotBlank() -> call.sessionName
            call.callerName.isNotBlank() && call.callerName != "—" -> call.callerName
            call.sessionName.isNotBlank() -> call.sessionName
            else -> incomingCallTitle
        }
        val subtitle = if (call.isGroupCall) {
            val caller = call.callerName.takeIf { it.isNotBlank() && it != "—" }
            if (caller != null) {
                "$incomingGroupCallTitle · $caller"
            } else {
                incomingGroupCallTitle
            }
        } else {
            incomingCallTitle
        }
        return VoiceCallNotificationText(title = displayTitle, subtitle = subtitle)
    }

    fun formatMissedCallNotificationText(
        call: IncomingVoiceCall,
        missedCallTitle: String,
        missedGroupCallTitle: String,
        hideNames: Boolean = false,
    ): VoiceCallNotificationText {
        val title = if (call.isGroupCall) missedGroupCallTitle else missedCallTitle
        if (hideNames) {
            return VoiceCallNotificationText(title = title, subtitle = title)
        }
        val displayTitle = when {
            call.isGroupCall && call.sessionName.isNotBlank() -> call.sessionName
            call.callerName.isNotBlank() && call.callerName != "—" -> call.callerName
            call.sessionName.isNotBlank() -> call.sessionName
            else -> missedCallTitle
        }
        val contentText = if (call.isGroupCall) {
            val caller = call.callerName.takeIf { it.isNotBlank() && it != "—" }
            if (caller != null) "$displayTitle · $caller" else displayTitle
        } else {
            displayTitle
        }
        return VoiceCallNotificationText(title = title, subtitle = contentText)
    }

    /** Posts a dismissible missed-call notification when OS notifications are permitted. */
    fun showMissedCall(
        context: Context,
        call: IncomingVoiceCall,
        channelRevision: Int? = null,
        toneUri: String? = null,
        isVipCaller: Boolean = false,
        hideNames: Boolean? = null,
    ): Boolean {
        if (!canPostNotifications(context)) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!runCatching { nm.areNotificationsEnabled() }.getOrDefault(true)) return false
        val effectiveHideNames = hideNames ?: MediaAudioHostBridge.getNotificationPrivacyPolicy(context).hideNames
        val resolvedRevision = (
            channelRevision ?: runCatching { Prefs(context).missedVoiceCallChannelRevision }
                .getOrDefault(DEFAULT_MISSED_CALL_CHANNEL_REVISION)
            ).coerceAtLeast(DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        val resolvedToneUri = if (channelRevision != null) {
            toneUri
        } else {
            toneUri ?: runCatching { Prefs(context).missedVoiceCallToneUri }.getOrNull()
        }
        ensureChannels(
            context = context,
            nm = nm,
            missedRevision = resolvedRevision,
            missedToneUri = resolvedToneUri,
        )
        val notification = buildMissedCallNotification(
            context = context,
            call = call,
            channelRevision = resolvedRevision,
            isVipCaller = isVipCaller,
            hideNames = effectiveHideNames,
        )
        val posted = runCatching {
            nm.notify(missedCallNotificationId(call.sessionId.toString()), notification)
            true
        }.getOrDefault(false)
        if (posted) {
            activeMissedCalls[call.sessionId.toString()] = ActiveVoiceCallNotification(
                call = call,
                channelRevision = resolvedRevision,
                toneUri = resolvedToneUri,
                isVipCaller = isVipCaller,
                redacted = effectiveHideNames,
            )
        }
        return posted
    }

    /** Cancels a posted missed-call notification for [sessionId]. */
    fun dismissMissedCall(context: Context, sessionId: String) {
        val _ = activeMissedCalls.remove(sessionId)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val _ = runCatching { nm.cancel(missedCallNotificationId(sessionId)) }
        MediaAudioHostBridge.drainRetiredNotificationChannels(context)
    }

    /**
     * Silently re-posts any currently active incoming-call or missed-call notifications using
     * [LocalizedContextProvider.wrap] with `onlyAlertOnce = true` so active alerts update to the
     * new app locale or privacy policy without ringing, vibrating, or popping a second heads-up
     * banner. Already-redacted missed call notifications remain redacted even after Privacy Shield
     * turns off.
     */
    fun refreshActiveNotifications(
        context: Context,
        hideNames: Boolean? = null,
    ) {
        val (trackedIncoming, trackedIncomingGeneration) = synchronized(incomingCallLock) {
            activeIncomingCall to incomingCallGeneration
        }
        val trackedMissed = activeMissedCalls.entries.toList()
        if (trackedIncoming == null && trackedMissed.isEmpty()) return
        if (!canPostNotifications(context)) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val resolvedHideNames = hideNames ?: MediaAudioHostBridge.getNotificationPrivacyPolicy(context).hideNames
        val activeIds = try {
            nm.activeNotifications?.map { it.id }?.toSet()
        } catch (_: Exception) {
            // Ignore getActiveNotifications() security or binder failures on restricted OEM ROMs.
            return
        } ?: return

        val hostChannels = MediaAudioHostBridge.getVoiceNotificationChannelState(context)
        if (hostChannels != null) {
            ensureChannels(
                context = context,
                nm = nm,
                incomingRevision = hostChannels.incomingRevision,
                incomingToneUri = hostChannels.incomingToneUri,
                missedRevision = hostChannels.missedRevision,
                missedToneUri = hostChannels.missedToneUri,
            )
        } else {
            ensureChannels(context, nm)
        }

        if (trackedIncoming != null) {
            if (NOTIFICATION_ID_INCOMING_CALL !in activeIds) {
                synchronized(incomingCallLock) {
                    if (incomingCallGeneration == trackedIncomingGeneration &&
                        activeIncomingCall?.call?.callId == trackedIncoming.call.callId
                    ) {
                        activeIncomingCall = null
                    }
                }
            } else {
                val stillActive = synchronized(incomingCallLock) {
                    incomingCallGeneration == trackedIncomingGeneration &&
                        activeIncomingCall?.call?.callId == trackedIncoming.call.callId
                }
                if (stillActive) {
                    val posted = routeIncomingCallNotification(
                        isServiceAvailable = { MediaAudioHostBridge.isViewerServiceAvailable() },
                        buildCallStyle = {
                            buildIncomingCallNotification(
                                context = context,
                                call = trackedIncoming.call,
                                channelRevision = trackedIncoming.channelRevision,
                                onlyAlertOnce = true,
                                isVipCaller = trackedIncoming.isVipCaller,
                                hideNames = resolvedHideNames,
                            )
                        },
                        showInService = { notification -> MediaAudioHostBridge.showIncomingCallInViewerService(notification) },
                        buildFallback = {
                            buildIncomingCallFallbackNotification(
                                context = context,
                                call = trackedIncoming.call,
                                channelRevision = trackedIncoming.channelRevision,
                                onlyAlertOnce = true,
                                isVipCaller = trackedIncoming.isVipCaller,
                                hideNames = resolvedHideNames,
                            )
                        },
                        postFallback = { notification ->
                            nm.notify(NOTIFICATION_ID_INCOMING_CALL, notification)
                            true
                        },
                    )
                    if (posted) {
                        val dismissedDuringRefresh = synchronized(incomingCallLock) {
                            if (incomingCallGeneration == trackedIncomingGeneration &&
                                activeIncomingCall?.call?.callId == trackedIncoming.call.callId
                            ) {
                                activeIncomingCall = trackedIncoming.copy(redacted = resolvedHideNames)
                                false
                            } else {
                                incomingCallGeneration != trackedIncomingGeneration &&
                                    activeIncomingCall == null &&
                                    pendingIncomingCallId == null
                            }
                        }
                        if (dismissedDuringRefresh) {
                            val _ = MediaAudioHostBridge.dismissIncomingCallInViewerService()
                            val _ = runCatching { nm.cancel(NOTIFICATION_ID_INCOMING_CALL) }
                        }
                    }
                }
            }
        }

        for ((sessionId, missed) in trackedMissed) {
            val notifId = missedCallNotificationId(sessionId)
            if (notifId !in activeIds) {
                val _ = activeMissedCalls.remove(sessionId)
            } else {
                // One-way redaction for already-posted missed call cards: once redacted, never
                // automatically re-expose plaintext when Privacy Shield turns off.
                val effectiveMissedHideNames = missed.redacted || resolvedHideNames
                if (effectiveMissedHideNames && !missed.redacted) {
                    activeMissedCalls[sessionId] = missed.copy(redacted = true)
                }
                val notification = buildMissedCallNotification(
                    context = context,
                    call = missed.call,
                    channelRevision = missed.channelRevision,
                    onlyAlertOnce = true,
                    isVipCaller = missed.isVipCaller,
                    hideNames = effectiveMissedHideNames,
                )
                val _ = runCatching { nm.notify(notifId, notification) }
            }
        }
    }

    /** Pure parser for Call Back intent extras so callback routing is deterministically unit-testable. */
    fun parseCallBackRequest(
        sessionIdRaw: String?,
        callerIdRaw: String?,
        labelRaw: String?,
        isGroupCall: Boolean,
        defaultLabel: String = "",
    ): MissedVoiceCallCallbackRequest? {
        val sessionId = sessionIdRaw?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return null
        val callerId = callerIdRaw?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        val label = labelRaw?.trim()?.takeIf { it.isNotEmpty() } ?: defaultLabel
        return MissedVoiceCallCallbackRequest(
            sessionId = sessionId,
            callerId = callerId,
            label = label,
            isGroupCall = isGroupCall,
        )
    }
}

/** Parsed callback request extracted from a missed-call notification Call Back intent. */
data class MissedVoiceCallCallbackRequest(
    val sessionId: UUID,
    val callerId: UUID?,
    val label: String,
    val isGroupCall: Boolean,
)

/**
 * Pure-Kotlin dispatcher for voice notification action broadcasts so Accept, Reject, Mute, and
 * Hang Up flows can be verified deterministically in JVM unit tests.
 */
class VoiceCallActionDispatcher(
    private val onAccept: (callId: String) -> Unit,
    private val onReject: (callId: String?) -> Unit,
    private val onToggleMute: () -> Unit,
    private val onHangUp: () -> Unit,
    private val onDismissIncomingNotification: () -> Unit,
    private val onToggleSpeaker: () -> Unit = {},
) {
    fun dispatch(action: String?, callId: String?): Boolean = when (action) {
        VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL -> {
            val normalizedCallId = callId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
            onDismissIncomingNotification()
            onAccept(normalizedCallId)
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

        VoiceCallNotifications.ACTION_TOGGLE_SPEAKER -> {
            onToggleSpeaker()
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
 * Registers the current voice call notification channels (`voice_incoming_call_v2`,
 * `voice_active_call`, and `voice_missed_call`) and deletes the retired `voice_incoming_call`
 * channel so existing installs receive the updated ringtone audio attributes.
 */
fun registerVoiceCallChannels(
    deleteLegacyChannel: (String) -> Unit,
    createIncomingChannel: () -> Unit,
    createActiveChannel: () -> Unit,
    createMissedChannel: () -> Unit = {},
    deleteLegacyMissedChannel: (String) -> Unit = {},
    createVipIncomingChannel: () -> Unit = {},
    createVipMissedChannel: () -> Unit = {},
) {
    try {
        deleteLegacyChannel(VoiceCallNotifications.LEGACY_CHANNEL_INCOMING_CALL)
    } catch (_: Exception) {
        // Ignore OEM NotificationManager failures when cleaning up the retired legacy channel.
    }
    try {
        deleteLegacyMissedChannel(VoiceCallNotifications.LEGACY_CHANNEL_MISSED_CALL)
    } catch (_: Exception) {
        // Ignore OEM NotificationManager failures when cleaning up the retired legacy missed-call channel.
    }
    createIncomingChannel()
    createVipIncomingChannel()
    createActiveChannel()
    createMissedChannel()
    createVipMissedChannel()
}

/**
 * Pure-Kotlin helper rotating the incoming voice call channel ID from [previousRevision] to
 * [nextRevision] with [toneUri], creating the new revision before deleting the superseded ID.
 */
internal fun rotateIncomingCallChannel(
    previousRevision: Int,
    nextRevision: Int,
    toneUri: String?,
    deleteChannel: (String) -> Unit,
    createChannel: (String, String?) -> Unit,
): String {
    val priorId = VoiceCallNotifications.incomingCallChannelId(previousRevision)
    val nextId = VoiceCallNotifications.incomingCallChannelId(nextRevision)
    createChannel(nextId, toneUri)
    if (priorId != nextId) {
        try {
            deleteChannel(priorId)
        } catch (_: Exception) {
            // Ignore OEM NotificationManager failures when deleting prior channel revision.
        }
    }
    return nextId
}

/**
 * Pure-Kotlin helper rotating the missed voice call channel ID from [previousRevision] to
 * [nextRevision] with [toneUri], creating the new revision before deleting the superseded ID.
 */
internal fun rotateMissedCallChannel(
    previousRevision: Int,
    nextRevision: Int,
    toneUri: String?,
    deleteChannel: (String) -> Unit,
    createChannel: (String, String?) -> Unit,
): String {
    val priorId = VoiceCallNotifications.missedCallChannelId(previousRevision)
    val nextId = VoiceCallNotifications.missedCallChannelId(nextRevision)
    createChannel(nextId, toneUri)
    if (priorId != nextId) {
        try {
            deleteChannel(priorId)
        } catch (_: Exception) {
            // Ignore OEM NotificationManager failures when deleting prior channel revision.
        }
    }
    return nextId
}

/**
 * Handles Accept, Reject, Mute/Unmute, and Hang Up actions tapped directly from Linkpoint's
 * incoming and active WebRTC voice call notifications.
 *
 * Validates [Intent] action and call ID synchronously on Main, then uses [goAsync] and a bounded
 * [Dispatchers.IO] coroutine so notification dismissal, retired-channel cleanup, and voice host
 * callbacks never block the Main thread.
 */
class VoiceCallActionReceiver internal constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val timeoutMs: Long,
    private val beginAsync: (VoiceCallActionReceiver) -> (() -> Unit)?,
    private val workHandler: suspend (Context, String, String?) -> Unit,
) : BroadcastReceiver() {

    constructor() : this(
        ioDispatcher = Dispatchers.IO,
        timeoutMs = DEFAULT_TIMEOUT_MS,
        beginAsync = { receiver ->
            val pendingResult: PendingResult? = receiver.goAsync()
            pendingResult?.let { pending -> { pending.finish() } }
        },
        workHandler = ::handleVoiceCallActionWork,
    )

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in SUPPORTED_ACTIONS) return
        val callId = intent.getStringExtra(VoiceCallNotifications.EXTRA_CALL_ID)
        if (action == VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL && callId.isNullOrBlank()) {
            return
        }
        val appContext = context.applicationContext ?: context
        runner.launchBounded(
            dispatcher = ioDispatcher,
            timeoutMs = timeoutMs,
            finishPendingResult = beginAsync(this),
        ) {
            workHandler(appContext, action, callId)
        }
    }

    companion object {
        private val SUPPORTED_ACTIONS = setOf(
            VoiceCallNotifications.ACTION_ACCEPT_INCOMING_CALL,
            VoiceCallNotifications.ACTION_REJECT_INCOMING_CALL,
            VoiceCallNotifications.ACTION_TOGGLE_MUTE,
            VoiceCallNotifications.ACTION_TOGGLE_SPEAKER,
            VoiceCallNotifications.ACTION_HANG_UP,
        )

        internal const val DEFAULT_TIMEOUT_MS: Long = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS

        private val runner = AsyncBroadcastReceiverRunner()

        @VisibleForTesting
        suspend fun awaitPendingWorkForTesting() {
            runner.awaitPendingWorkForTesting()
        }

        internal suspend fun handleVoiceCallActionWork(
            appContext: Context,
            action: String,
            callId: String?,
        ) {
            coroutineContext.ensureActive()
            val callbacks = MediaAudioHostBridge.getVoiceCallActionCallbacks(appContext)
            val dispatcher = VoiceCallActionDispatcher(
                onAccept = { id -> callbacks?.acceptIncomingVoiceCall(id) },
                onReject = { id -> callbacks?.rejectIncomingVoiceCall(id) },
                onToggleMute = { callbacks?.toggleVoiceMute() },
                onHangUp = { callbacks?.hangUpVoiceCall() },
                onDismissIncomingNotification = { VoiceCallNotifications.dismissIncomingCall(appContext) },
                onToggleSpeaker = { callbacks?.toggleVoiceSpeakerphone() },
            )
            val _ = dispatcher.dispatch(action, callId)
        }
    }
}
