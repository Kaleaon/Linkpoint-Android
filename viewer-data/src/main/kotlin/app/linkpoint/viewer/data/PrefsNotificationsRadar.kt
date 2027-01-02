package app.linkpoint.viewer.data

import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordHighlightStyle

// Notification toggles, LSL preprocessor flags, radar alerts, channel tones, and keyword alert preferences.

var Prefs.notifyPrivateIm: Boolean
    get() {
        migrateLegacyNotificationPrefsIfNeeded()
        return sp.getBoolean(Prefs.KEY_NOTIFY_PRIVATE_IM, true)
    }
    set(v) {
        migrateLegacyNotificationPrefsIfNeeded()
        editPrefs { putBoolean(Prefs.KEY_NOTIFY_PRIVATE_IM, v) }
    }

/** Post breakthrough notifications on the VIP Friend IMs channel while backgrounded. */
var Prefs.notifyVipFriendIm: Boolean
    get() = sp.getBoolean("notify_vip_friend_im", true)
    set(v) = editPrefs { putBoolean("notify_vip_friend_im", v) }

/** Post notifications for incoming group chat while backgrounded. */
var Prefs.notifyGroupChat: Boolean
    get() {
        migrateLegacyNotificationPrefsIfNeeded()
        return sp.getBoolean(Prefs.KEY_NOTIFY_GROUP_CHAT, true)
    }
    set(v) {
        migrateLegacyNotificationPrefsIfNeeded()
        editPrefs { putBoolean(Prefs.KEY_NOTIFY_GROUP_CHAT, v) }
    }

/** Post notifications for nearby local chat while backgrounded (off: local chat is chatty). */
var Prefs.notifyLocalChat: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_LOCAL_CHAT, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_LOCAL_CHAT, v) }

/** Duplicate incoming `CHAT_TYPE_DEBUG_MSG` (`chatType == 6`) script errors into local chat as well as the Script Debug console. */
var Prefs.scriptDebugMirrorToLocalChat: Boolean
    get() = sp.getBoolean(Prefs.KEY_SCRIPT_DEBUG_MIRROR_LOCAL_CHAT, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_SCRIPT_DEBUG_MIRROR_LOCAL_CHAT, v) }

/** Duplicate incoming non-debug object chat (`llOwnerSay`, `llSay`, etc.) into local chat as well as the Script & LSL Console. */
var Prefs.scriptDebugMirrorObjectChat: Boolean
    get() = sp.getBoolean(Prefs.KEY_SCRIPT_DEBUG_MIRROR_OBJECT_CHAT, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_SCRIPT_DEBUG_MIRROR_OBJECT_CHAT, v) }

/** Clear stored script debug entries automatically when closing the Script Debug console sheet. */
var Prefs.scriptDebugClearOnClose: Boolean
    get() = sp.getBoolean(Prefs.KEY_SCRIPT_DEBUG_CLEAR_ON_CLOSE, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_SCRIPT_DEBUG_CLEAR_ON_CLOSE, v) }

/** Persistent one-tap LSL channel command macros shown in the Script & LSL Console. */
var Prefs.lslChannelMacros: List<LslChannelMacro>
    get() = LslChannelMacro.decodeJson(sp.getString(Prefs.KEY_SCRIPT_DEBUG_LSL_MACROS, null))
    set(v) = editPrefs { putString(Prefs.KEY_SCRIPT_DEBUG_LSL_MACROS, LslChannelMacro.encodeJson(v)) }

/** Post notifications for incoming inventory offers while backgrounded. */
var Prefs.notifyInventoryOffers: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_INVENTORY_OFFERS, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_INVENTORY_OFFERS, v) }

/** Post notifications on the dedicated L$ Sales & Tips channel for incoming L$ payments while backgrounded. */
var Prefs.notifyLindenSales: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_LINDEN_SALES, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_LINDEN_SALES, v) }

/**
 * Resolves the unified L$ minimum threshold shared by foreground payment chimes
 * ([Prefs.KEY_UI_SOUND_MONEY_THRESHOLD]) and background L$ Sales & Tips notifications
 * ([Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD]).
 *
 * When upgrading from older builds where both keys were stored independently, selects the
 * non-default value if only one key was customized.
 */
fun Prefs.resolveUnifiedLindenSalesThreshold(): Int {
    val hasAudioKey = sp.contains(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD)
    val hasSalesKey = sp.contains(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD)
    if (!hasAudioKey && !hasSalesKey) {
        return Prefs.DEFAULT_UI_SOUND_MONEY_THRESHOLD
    }
    if (hasAudioKey && !hasSalesKey) {
        return sp.getInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, Prefs.DEFAULT_UI_SOUND_MONEY_THRESHOLD)
            .coerceAtLeast(0)
    }
    if (!hasAudioKey && hasSalesKey) {
        return sp.getInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, Prefs.LEGACY_DEFAULT_LINDEN_SALES_MIN_THRESHOLD)
            .coerceAtLeast(0)
    }
    val audioVal = sp.getInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, Prefs.DEFAULT_UI_SOUND_MONEY_THRESHOLD)
        .coerceAtLeast(0)
    val salesVal = sp.getInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, Prefs.LEGACY_DEFAULT_LINDEN_SALES_MIN_THRESHOLD)
        .coerceAtLeast(0)
    if (audioVal == salesVal) return audioVal
    val audioCustomized = audioVal != Prefs.DEFAULT_UI_SOUND_MONEY_THRESHOLD
    val salesCustomized = salesVal != Prefs.LEGACY_DEFAULT_LINDEN_SALES_MIN_THRESHOLD
    return when {
        salesCustomized && !audioCustomized -> salesVal
        audioCustomized && !salesCustomized -> audioVal
        !audioCustomized && !salesCustomized -> Prefs.DEFAULT_UI_SOUND_MONEY_THRESHOLD
        else -> salesVal
    }
}

/**
 * Synchronizes [Prefs.KEY_UI_SOUND_MONEY_THRESHOLD] and [Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD]
 * on startup or after backup restore when only one key exists or their values diverge.
 */
fun Prefs.migrateUnifiedLindenSalesThresholdIfNeeded(): Int {
    val hasAudioKey = sp.contains(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD)
    val hasSalesKey = sp.contains(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD)
    val resolved = resolveUnifiedLindenSalesThreshold()
    if (!hasAudioKey && !hasSalesKey) return resolved
    val needsWrite = !hasAudioKey || !hasSalesKey ||
        sp.getInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, -1) != resolved ||
        sp.getInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, -1) != resolved
    if (needsWrite) {
        writeUnifiedLindenSalesThreshold(resolved)
    }
    return resolved
}

internal fun Prefs.writeUnifiedLindenSalesThreshold(value: Int) {
    val normalized = value.coerceAtLeast(0)
    editPrefs {
        putInt(Prefs.KEY_UI_SOUND_MONEY_THRESHOLD, normalized)
        putInt(Prefs.KEY_LINDEN_SALES_MIN_THRESHOLD, normalized)
    }
}

/** Minimum L$ amount required for incoming L$ Sales & Tips alerts and payment chimes (`0` = all sales). */
var Prefs.lindenSalesMinThreshold: Int
    get() = resolveUnifiedLindenSalesThreshold()
    set(v) = writeUnifiedLindenSalesThreshold(v)

/** Post notifications for world alerts (lures, friend requests, script dialogs, alerts) while backgrounded. */
var Prefs.notifyWorldAlerts: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_WORLD_ALERTS, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_WORLD_ALERTS, v) }

/** Post Android background notifications for radar presence transitions (off by default to reduce noise). */
var Prefs.notifyRadarAlerts: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_RADAR_ALERTS, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_RADAR_ALERTS, v) }

/** Play foreground chimes and post background/PiP notifications for pending MCP approvals. */
var Prefs.notifyMcpApprovals: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_MCP_APPROVALS, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_MCP_APPROVALS, v) }

/** Play foreground chimes and post background notifications for scheduled event reminders. */
var Prefs.notifyEventReminders: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_EVENT_REMINDERS, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_EVENT_REMINDERS, v) }

/** Post offline reminder notifications for scheduled group notices when not connected. */
var Prefs.notifyScheduledGroupNotices: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_SCHEDULED_GROUP_NOTICES, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_SCHEDULED_GROUP_NOTICES, v) }

/** Emit radar presence alerts when avatars enter or leave 20m Say chat range. */
var Prefs.radarAlertChatRange: Boolean
    get() = sp.getBoolean(Prefs.KEY_RADAR_ALERT_CHAT_RANGE, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_RADAR_ALERT_CHAT_RANGE, v) }

/** Emit radar presence alerts when avatars enter or leave active draw distance. */
var Prefs.radarAlertDrawDistance: Boolean
    get() = sp.getBoolean(Prefs.KEY_RADAR_ALERT_DRAW_DISTANCE, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_RADAR_ALERT_DRAW_DISTANCE, v) }

/** Emit radar presence alerts when avatars arrive in or depart from the current region. */
var Prefs.radarAlertRegion: Boolean
    get() = sp.getBoolean(Prefs.KEY_RADAR_ALERT_REGION, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_RADAR_ALERT_REGION, v) }

/** Log radar presence alerts as system notices in Local Chat. */
var Prefs.radarAlertLocalChat: Boolean
    get() = sp.getBoolean(Prefs.KEY_RADAR_ALERT_LOCAL_CHAT, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_RADAR_ALERT_LOCAL_CHAT, v) }

/** Show non-modal floating toasts for foreground radar presence alerts. */
var Prefs.radarAlertToast: Boolean
    get() = sp.getBoolean(Prefs.KEY_RADAR_ALERT_TOAST, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_RADAR_ALERT_TOAST, v) }

/** Play a subtle foreground chime for radar presence alerts. */
var Prefs.radarAlertSound: Boolean
    get() = sp.getBoolean(Prefs.KEY_RADAR_ALERT_SOUND, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_RADAR_ALERT_SOUND, v) }

/** Emit a radar alert when a resident arrives whose account age is at or below [radarAlertYoungAvatarMaxDays]. */
var Prefs.radarAlertYoungAvatarEnabled: Boolean
    get() = sp.getBoolean(Prefs.KEY_RADAR_ALERT_YOUNG_AVATAR_ENABLED, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_RADAR_ALERT_YOUNG_AVATAR_ENABLED, v) }

/** Maximum account age in days that triggers young-avatar radar alerts and red card highlights. */
var Prefs.radarAlertYoungAvatarMaxDays: Int
    get() = sp.getInt(
        Prefs.KEY_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS,
        Prefs.DEFAULT_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS,
    ).coerceIn(
        Prefs.MIN_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS,
        Prefs.MAX_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS,
    )
    set(v) = editPrefs {
        putInt(
            Prefs.KEY_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS,
            v.coerceIn(
                Prefs.MIN_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS,
                Prefs.MAX_RADAR_ALERT_YOUNG_AVATAR_MAX_DAYS,
            ),
        )
    }

/** Show non-modal floating toasts when friends come online or go offline. */
var Prefs.friendPresenceToast: Boolean
    get() = sp.getBoolean(Prefs.KEY_FRIEND_PRESENCE_TOAST, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_FRIEND_PRESENCE_TOAST, v) }

/** Post friend online and offline presence notices as system messages in Local Chat. */
var Prefs.friendPresenceLocalChat: Boolean
    get() = sp.getBoolean(Prefs.KEY_FRIEND_PRESENCE_LOCAL_CHAT, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_FRIEND_PRESENCE_LOCAL_CHAT, v) }

/** Play a foreground chime when a friend comes online. */
var Prefs.friendPresenceSound: Boolean
    get() = sp.getBoolean(Prefs.KEY_FRIEND_PRESENCE_SOUND, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_FRIEND_PRESENCE_SOUND, v) }

/** Record strictly local per-grid friend online hours for the meetup availability heatmap. */
var Prefs.friendPresenceHistoryEnabled: Boolean
    get() = sp.getBoolean(Prefs.KEY_FRIEND_PRESENCE_HISTORY_ENABLED, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_FRIEND_PRESENCE_HISTORY_ENABLED, v) }

/** Non-critical simulator and object alerts muted via "Don't show this again". */
var Prefs.ignoredSimulatorAlerts: List<IgnoredAlertRecord>
    get() = IgnoredAlertRecord.decodeJson(sp.getString(Prefs.KEY_IGNORED_SIMULATOR_ALERTS, null))
    set(v) = editPrefs {
        if (v.isEmpty()) {
            remove(Prefs.KEY_IGNORED_SIMULATOR_ALERTS)
        } else {
            putString(Prefs.KEY_IGNORED_SIMULATOR_ALERTS, IgnoredAlertRecord.encodeJson(v))
        }
    }

/** Play looping ringtone in-app and post CallStyle alerts when backgrounded for incoming voice calls. */
var Prefs.notifyIncomingVoiceCalls: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_INCOMING_VOICE_CALLS, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_INCOMING_VOICE_CALLS, v) }

/** Post background missed voice call notifications with a Call Back action. */
var Prefs.notifyMissedVoiceCalls: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_MISSED_VOICE_CALLS, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_MISSED_VOICE_CALLS, v) }

/** Post background notifications when a downloaded app update is ready to install. */
var Prefs.notifyAppUpdates: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_APP_UPDATES, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_APP_UPDATES, v) }

/** Whether Android 13+ POST_NOTIFICATIONS runtime permission has already been requested once. */
var Prefs.notificationPermissionRequested: Boolean
    get() = sp.getBoolean("notification_permission_requested", false)
    set(v) = editPrefs { putBoolean("notification_permission_requested", v) }

/** Whether Android RECORD_AUDIO runtime permission has already been requested once. */
var Prefs.microphonePermissionRequested: Boolean
    get() = sp.getBoolean("microphone_permission_requested", false)
    set(v) = editPrefs { putBoolean("microphone_permission_requested", v) }

/** Whether Android CAMERA runtime permission has already been requested once. */
var Prefs.cameraPermissionRequested: Boolean
    get() = sp.getBoolean("camera_permission_requested", false)
    set(v) = editPrefs { putBoolean("camera_permission_requested", v) }

/**
 * Tri-state notification tone selection for [channelId]:
 * `null` for system default, [Prefs.NOTIFICATION_TONE_SILENT] for silent, or a custom URI string.
 */
fun Prefs.notificationToneUri(channelId: String): String? = Prefs.normalizeNotificationToneUri(sp.getString("${Prefs.KEY_NOTIFY_TONE_PREFIX}$channelId", null))

/**
 * Persists a tri-state notification tone selection for [channelId]:
 * clears back to system default when `null`/blank, persists [Prefs.NOTIFICATION_TONE_SILENT] for silent,
 * or stores a custom URI string.
 */
fun Prefs.setNotificationToneUri(channelId: String, uri: String?) {
    val clean = Prefs.normalizeNotificationToneUri(uri)
    if (clean != null) SafReadGrantOwnership.process.retainForOtherConsumer(clean)
    editPrefs {
        if (clean == null) {
            remove("${Prefs.KEY_NOTIFY_TONE_PREFIX}$channelId")
        } else {
            putString("${Prefs.KEY_NOTIFY_TONE_PREFIX}$channelId", clean)
        }
    }
}

/** Active Android NotificationChannel revision counter (>= 1) for [channelId], incremented on tone changes. */
fun Prefs.notificationChannelRevision(channelId: String): Int = sp.getInt("${Prefs.KEY_NOTIFY_REVISION_PREFIX}$channelId", 1).coerceAtLeast(1)

/** Persists the active Android NotificationChannel revision counter (>= 1) for [channelId]. */
fun Prefs.setNotificationChannelRevision(channelId: String, revision: Int) {
    editPrefs { putInt("${Prefs.KEY_NOTIFY_REVISION_PREFIX}$channelId", revision.coerceAtLeast(1)) }
}

/** Per-account notification channel revision map (`channelId -> revision >= 1`) stored under [Prefs.KEY_ACCOUNT_NOTIFY_REVISION_PREFIX]. */
fun Prefs.accountNotificationChannelRevisions(accountScope: String): Map<String, Int> {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    if (safeScope.isEmpty()) return emptyMap()
    val raw = sp.getString("${Prefs.KEY_ACCOUNT_NOTIFY_REVISION_PREFIX}$safeScope", null).orEmpty()
    if (raw.isBlank()) return emptyMap()
    val out = LinkedHashMap<String, Int>()
    for (entry in raw.split(',')) {
        val idx = entry.indexOf('=')
        if (idx <= 0) continue
        val channelId = entry.substring(0, idx).trim()
        val rev = entry.substring(idx + 1).trim().toIntOrNull()?.coerceAtLeast(1) ?: continue
        if (channelId.isNotEmpty()) {
            out[channelId] = rev
        }
    }
    return out
}

/** Active Android NotificationChannel revision counter (>= 1) for [channelId] within [accountScope]. */
fun Prefs.accountNotificationChannelRevision(accountScope: String, channelId: String): Int = accountNotificationChannelRevisions(accountScope)[channelId.trim()] ?: 1

/** Persists the active Android NotificationChannel revision counter (>= 1) for [channelId] within [accountScope]. */
fun Prefs.setAccountNotificationChannelRevision(accountScope: String, channelId: String, revision: Int) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    val cleanChannel = channelId.trim()
    if (safeScope.isEmpty() || cleanChannel.isEmpty()) return
    val updated = LinkedHashMap(accountNotificationChannelRevisions(accountScope))
    updated[cleanChannel] = revision.coerceAtLeast(1)
    val encoded = updated.entries.joinToString(",") { "${it.key}=${it.value}" }
    editPrefs { putString("${Prefs.KEY_ACCOUNT_NOTIFY_REVISION_PREFIX}$safeScope", encoded) }
}

/**
 * Device-local set of superseded Android `NotificationChannel` IDs awaiting deferred deletion
 * once `NotificationManager.getActiveNotifications()` shows no active alert or bubble using them.
 * Excluded from Auto Backup and manual settings exports via [PrefsKeyRegistry.EXCLUDED_EXACT_KEYS].
 */
fun Prefs.retiredNotificationChannelIds(): Set<String> = sp.getStringSet(Prefs.KEY_RETIRED_NOTIFICATION_CHANNELS, emptySet())
    ?.asSequence()
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.toSet()
    .orEmpty()

/** Replaces the device-local queue of retired Android `NotificationChannel` IDs. */
fun Prefs.setRetiredNotificationChannelIds(channelIds: Set<String>) {
    val cleaned = channelIds.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toCollection(LinkedHashSet())
    editPrefs {
        if (cleaned.isEmpty()) {
            remove(Prefs.KEY_RETIRED_NOTIFICATION_CHANNELS)
        } else {
            putStringSet(Prefs.KEY_RETIRED_NOTIFICATION_CHANNELS, cleaned)
        }
    }
}

/**
 * Device-local set of retired Android `NotificationChannelGroup` IDs awaiting deferred deletion
 * once no active notification references any channel belonging to that group.
 * Excluded from Auto Backup and manual settings exports via [PrefsKeyRegistry.EXCLUDED_EXACT_KEYS].
 */
fun Prefs.retiredNotificationChannelGroupIds(): Set<String> = sp.getStringSet(Prefs.KEY_RETIRED_NOTIFICATION_CHANNEL_GROUPS, emptySet())
    ?.asSequence()
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.toSet()
    .orEmpty()

/** Replaces the device-local queue of retired Android `NotificationChannelGroup` IDs. */
fun Prefs.setRetiredNotificationChannelGroupIds(groupIds: Set<String>) {
    val cleaned = groupIds.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toCollection(LinkedHashSet())
    editPrefs {
        if (cleaned.isEmpty()) {
            remove(Prefs.KEY_RETIRED_NOTIFICATION_CHANNEL_GROUPS)
        } else {
            putStringSet(Prefs.KEY_RETIRED_NOTIFICATION_CHANNEL_GROUPS, cleaned)
        }
    }
}

/**
 * Device-local one-shot flag set by [LinkpointBackupAgent] when Auto Backup restores settings,
 * allowing [app.linkpoint.viewer.ViewerHost] to run [app.linkpoint.viewer.NotificationChannelSoundReconciler]
 * once on next startup if restore-time reconciliation could not complete.
 * Excluded from Auto Backup and manual settings exports via [PrefsKeyRegistry.EXCLUDED_EXACT_KEYS].
 */
var Prefs.pendingNotificationChannelRestoreReconcile: Boolean
    get() = sp.getBoolean(Prefs.KEY_PENDING_NOTIFY_CHANNEL_RESTORE_RECONCILE, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_PENDING_NOTIFY_CHANNEL_RESTORE_RECONCILE, v) }

@android.annotation.SuppressLint("ApplySharedPref")
internal fun Prefs.setPendingNotificationChannelRestoreReconcileSync(pending: Boolean) {
    editPrefs(commit = true) { putBoolean(Prefs.KEY_PENDING_NOTIFY_CHANNEL_RESTORE_RECONCILE, pending) }
}

/**
 * Device-local set of logical notification channel IDs whose prior OS `NotificationChannel`
 * had `canBypassDnd() == true` before [app.linkpoint.viewer.NotificationChannelSoundReconciler]
 * rotated them. Excluded from Auto Backup and manual settings exports via
 * [PrefsKeyRegistry.EXCLUDED_EXACT_KEYS].
 */
fun Prefs.dndOverrideLostChannelIds(): Set<String> = sp.getStringSet(Prefs.KEY_DND_OVERRIDE_LOST_CHANNELS, emptySet())
    ?.asSequence()
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.toCollection(LinkedHashSet())
    .orEmpty()

/** Replaces the device-local set of channel IDs needing a Do Not Disturb override re-enable prompt. */
fun Prefs.setDndOverrideLostChannelIds(channelIds: Set<String>) {
    val cleaned = channelIds.asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toCollection(LinkedHashSet())
    editPrefs {
        if (cleaned.isEmpty()) {
            remove(Prefs.KEY_DND_OVERRIDE_LOST_CHANNELS)
        } else {
            putStringSet(Prefs.KEY_DND_OVERRIDE_LOST_CHANNELS, cleaned)
        }
    }
}

/** Whether the one-time legacy `RADAR_ALERTS` `IMPORTANCE_LOW` -> `IMPORTANCE_DEFAULT` migration has completed. */
var Prefs.notifyRadarImportanceMigrated: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_RADAR_IMPORTANCE_MIGRATED, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_RADAR_IMPORTANCE_MIGRATED, v) }

/**
 * Tri-state incoming voice call ringtone URI (`null` = system default `TYPE_RINGTONE`,
 * [Prefs.NOTIFICATION_TONE_SILENT] = silent, or custom URI string).
 * Stored under `notify_tone_voice_incoming_call` so settings backup/restore covers it via
 * [Prefs.KEY_NOTIFY_TONE_PREFIX].
 */
var Prefs.incomingVoiceCallRingtoneUri: String?
    get() = notificationToneUri(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID)
    set(v) = setNotificationToneUri(Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID, v)

/**
 * Device-local active Android `NotificationChannel` revision counter for incoming voice calls
 * (`voice_incoming_call_v<revision>`), defaulting to `2` to match `voice_incoming_call_v2`.
 * Stored under `notify_channel_rev_voice_incoming_call` and excluded from backup via
 * [Prefs.KEY_NOTIFY_REVISION_PREFIX].
 */
var Prefs.incomingVoiceCallChannelRevision: Int
    get() = sp.getInt(
        "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID}",
        Prefs.DEFAULT_INCOMING_VOICE_CALL_CHANNEL_REVISION,
    ).coerceAtLeast(Prefs.DEFAULT_INCOMING_VOICE_CALL_CHANNEL_REVISION)
    set(v) {
        editPrefs {
            putInt(
                "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID}",
                v.coerceAtLeast(Prefs.DEFAULT_INCOMING_VOICE_CALL_CHANNEL_REVISION),
            )
        }
    }

/**
 * Tri-state missed voice call notification tone URI (`null` = system default `TYPE_NOTIFICATION`,
 * [Prefs.NOTIFICATION_TONE_SILENT] = silent, or custom URI string).
 * Stored under `notify_tone_voice_missed_call` so settings backup/restore covers it via
 * [Prefs.KEY_NOTIFY_TONE_PREFIX].
 */
var Prefs.missedVoiceCallToneUri: String?
    get() = notificationToneUri(Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID)
    set(v) = setNotificationToneUri(Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID, v)

/**
 * Device-local active Android `NotificationChannel` revision counter for missed voice calls
 * (`voice_missed_call_v<revision>`), defaulting to `1`.
 * Stored under `notify_channel_rev_voice_missed_call` and excluded from backup via
 * [Prefs.KEY_NOTIFY_REVISION_PREFIX].
 */
var Prefs.missedVoiceCallChannelRevision: Int
    get() = sp.getInt(
        "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID}",
        Prefs.DEFAULT_MISSED_VOICE_CALL_CHANNEL_REVISION,
    ).coerceAtLeast(Prefs.DEFAULT_MISSED_VOICE_CALL_CHANNEL_REVISION)
    set(v) {
        editPrefs {
            putInt(
                "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID}",
                v.coerceAtLeast(Prefs.DEFAULT_MISSED_VOICE_CALL_CHANNEL_REVISION),
            )
        }
    }

/**
 * Tri-state app update notification tone URI (`null` = system default `TYPE_NOTIFICATION`,
 * [Prefs.NOTIFICATION_TONE_SILENT] = silent, or custom URI string).
 * Stored under `notify_tone_app_updates` so settings backup/restore covers it via
 * [Prefs.KEY_NOTIFY_TONE_PREFIX].
 */
var Prefs.appUpdatesToneUri: String?
    get() = notificationToneUri(Prefs.APP_UPDATES_TONE_CHANNEL_ID)
    set(v) = setNotificationToneUri(Prefs.APP_UPDATES_TONE_CHANNEL_ID, v)

/**
 * Device-local active Android `NotificationChannel` revision counter for app updates
 * (`app_updates_v<revision>`), defaulting to `1`.
 * Stored under `notify_channel_rev_app_updates` and excluded from backup via
 * [Prefs.KEY_NOTIFY_REVISION_PREFIX].
 */
var Prefs.appUpdatesChannelRevision: Int
    get() = sp.getInt(
        "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.APP_UPDATES_TONE_CHANNEL_ID}",
        Prefs.DEFAULT_APP_UPDATES_CHANNEL_REVISION,
    ).coerceAtLeast(Prefs.DEFAULT_APP_UPDATES_CHANNEL_REVISION)
    set(v) {
        editPrefs {
            putInt(
                "${Prefs.KEY_NOTIFY_REVISION_PREFIX}${Prefs.APP_UPDATES_TONE_CHANNEL_ID}",
                v.coerceAtLeast(Prefs.DEFAULT_APP_UPDATES_CHANNEL_REVISION),
            )
        }
    }

/** Publish Android Conversation Shortcuts and BubbleMetadata for Private IM and Group Chat notifications (API 30+). */
var Prefs.notifyChatBubbles: Boolean
    get() = sp.getBoolean(Prefs.KEY_NOTIFY_CHAT_BUBBLES, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_NOTIFY_CHAT_BUBBLES, v) }

/** Master toggle for custom chat keyword highlighting, chimes, and background bypass alerts, scoped to [accountScope]. */
fun Prefs.keywordAlertsEnabledForAccount(accountScope: String): Boolean = readAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_ENABLED_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_ENABLED,
    accountScope = accountScope,
    defaultValue = false,
)

fun Prefs.setKeywordAlertsEnabledForAccount(accountScope: String, value: Boolean) = writeAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_ENABLED_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_ENABLED,
    accountScope = accountScope,
    value = value,
)

/** Master toggle for custom chat keyword highlighting, chimes, and background bypass alerts. */
var Prefs.keywordAlertsEnabled: Boolean
    get() = keywordAlertsEnabledForAccount(defaultAccountScope())
    set(v) = setKeywordAlertsEnabledForAccount(defaultAccountScope(), v)

/** Comma- or newline-separated custom chat alert keywords, scoped to [accountScope]. */
fun Prefs.keywordAlertsListForAccount(accountScope: String): String = readAccountScopedString(
    prefix = Prefs.KEY_KEYWORD_ALERTS_LIST_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_LIST,
    accountScope = accountScope,
    defaultValue = "",
).orEmpty()

fun Prefs.setKeywordAlertsListForAccount(accountScope: String, value: String) = writeAccountScopedString(
    prefix = Prefs.KEY_KEYWORD_ALERTS_LIST_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_LIST,
    accountScope = accountScope,
    value = value,
)

/** Comma- or newline-separated custom chat alert keywords. */
var Prefs.keywordAlertsList: String
    get() = keywordAlertsListForAccount(defaultAccountScope())
    set(v) = setKeywordAlertsListForAccount(defaultAccountScope(), v)

/** Comma- or newline-separated negative spam keywords that suppress group alerts, scoped to [accountScope]. */
fun Prefs.keywordAlertsNegativeListForAccount(accountScope: String): String = readAccountScopedString(
    prefix = Prefs.KEY_KEYWORD_ALERTS_NEGATIVE_LIST_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_NEGATIVE_LIST,
    accountScope = accountScope,
    defaultValue = "",
).orEmpty()

fun Prefs.setKeywordAlertsNegativeListForAccount(accountScope: String, value: String) = writeAccountScopedString(
    prefix = Prefs.KEY_KEYWORD_ALERTS_NEGATIVE_LIST_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_NEGATIVE_LIST,
    accountScope = accountScope,
    value = value,
)

/** Comma- or newline-separated global negative spam keywords that suppress group alerts. */
var Prefs.keywordAlertsNegativeList: String
    get() = keywordAlertsNegativeListForAccount(defaultAccountScope())
    set(v) = setKeywordAlertsNegativeListForAccount(defaultAccountScope(), v)

/** Automatically match the signed-in resident's avatar name in watched chat channels, scoped to [accountScope]. */
fun Prefs.keywordAlertsIncludeAvatarNameForAccount(accountScope: String): Boolean = readAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_INCLUDE_AVATAR_NAME_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_INCLUDE_AVATAR_NAME,
    accountScope = accountScope,
    defaultValue = true,
)

fun Prefs.setKeywordAlertsIncludeAvatarNameForAccount(accountScope: String, value: Boolean) = writeAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_INCLUDE_AVATAR_NAME_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_INCLUDE_AVATAR_NAME,
    accountScope = accountScope,
    value = value,
)

/** Automatically match the signed-in resident's avatar name in watched chat channels. */
var Prefs.keywordAlertsIncludeAvatarName: Boolean
    get() = keywordAlertsIncludeAvatarNameForAccount(defaultAccountScope())
    set(v) = setKeywordAlertsIncludeAvatarNameForAccount(defaultAccountScope(), v)

/** Restrict keyword matching to whole-word boundaries (punctuation-safe), scoped to [accountScope]. */
fun Prefs.keywordAlertsWholeWordsForAccount(accountScope: String): Boolean = readAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_WHOLE_WORDS_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_WHOLE_WORDS,
    accountScope = accountScope,
    defaultValue = true,
)

fun Prefs.setKeywordAlertsWholeWordsForAccount(accountScope: String, value: Boolean) = writeAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_WHOLE_WORDS_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_WHOLE_WORDS,
    accountScope = accountScope,
    value = value,
)

/** Restrict keyword matching to whole-word boundaries (punctuation-safe). */
var Prefs.keywordAlertsWholeWords: Boolean
    get() = keywordAlertsWholeWordsForAccount(defaultAccountScope())
    set(v) = setKeywordAlertsWholeWordsForAccount(defaultAccountScope(), v)

/** Match keywords in Local Chat, scoped to [accountScope]. */
fun Prefs.keywordAlertsWatchLocalForAccount(accountScope: String): Boolean = readAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_WATCH_LOCAL_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_WATCH_LOCAL,
    accountScope = accountScope,
    defaultValue = true,
)

fun Prefs.setKeywordAlertsWatchLocalForAccount(accountScope: String, value: Boolean) = writeAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_WATCH_LOCAL_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_WATCH_LOCAL,
    accountScope = accountScope,
    value = value,
)

/** Match keywords in Local Chat (including background bypass when notifyLocalChat is off). */
var Prefs.keywordAlertsWatchLocal: Boolean
    get() = keywordAlertsWatchLocalForAccount(defaultAccountScope())
    set(v) = setKeywordAlertsWatchLocalForAccount(defaultAccountScope(), v)

/** Match keywords in Private IMs, Object IMs, and Conference chats, scoped to [accountScope]. */
fun Prefs.keywordAlertsWatchPrivateImForAccount(accountScope: String): Boolean = readAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_WATCH_PRIVATE_IM_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_WATCH_PRIVATE_IM,
    accountScope = accountScope,
    defaultValue = true,
)

fun Prefs.setKeywordAlertsWatchPrivateImForAccount(accountScope: String, value: Boolean) = writeAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_WATCH_PRIVATE_IM_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_WATCH_PRIVATE_IM,
    accountScope = accountScope,
    value = value,
)

/** Match keywords in Private IMs, Object IMs, and Conference chats. */
var Prefs.keywordAlertsWatchPrivateIm: Boolean
    get() = keywordAlertsWatchPrivateImForAccount(defaultAccountScope())
    set(v) = setKeywordAlertsWatchPrivateImForAccount(defaultAccountScope(), v)

/** Match keywords in Group Chat messages, scoped to [accountScope]. */
fun Prefs.keywordAlertsWatchGroupForAccount(accountScope: String): Boolean = readAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_WATCH_GROUP_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_WATCH_GROUP,
    accountScope = accountScope,
    defaultValue = true,
)

fun Prefs.setKeywordAlertsWatchGroupForAccount(accountScope: String, value: Boolean) = writeAccountScopedBoolean(
    prefix = Prefs.KEY_KEYWORD_ALERTS_WATCH_GROUP_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_WATCH_GROUP,
    accountScope = accountScope,
    value = value,
)

/** Match keywords in Group Chat messages. */
var Prefs.keywordAlertsWatchGroup: Boolean
    get() = keywordAlertsWatchGroupForAccount(defaultAccountScope())
    set(v) = setKeywordAlertsWatchGroupForAccount(defaultAccountScope(), v)

/** Themed highlight accent token used for matched chat bubbles and inline keyword spans, scoped to [accountScope]. */
fun Prefs.keywordAlertsHighlightStyleForAccount(accountScope: String): KeywordHighlightStyle = KeywordHighlightStyle.fromKey(
    readAccountScopedString(
        prefix = Prefs.KEY_KEYWORD_ALERTS_HIGHLIGHT_STYLE_V1_PREFIX,
        legacyKey = Prefs.KEY_KEYWORD_ALERTS_HIGHLIGHT_STYLE,
        accountScope = accountScope,
        defaultValue = null,
    ),
)

fun Prefs.setKeywordAlertsHighlightStyleForAccount(accountScope: String, value: KeywordHighlightStyle) = writeAccountScopedString(
    prefix = Prefs.KEY_KEYWORD_ALERTS_HIGHLIGHT_STYLE_V1_PREFIX,
    legacyKey = Prefs.KEY_KEYWORD_ALERTS_HIGHLIGHT_STYLE,
    accountScope = accountScope,
    value = value.key,
)

/** Themed highlight accent token used for matched chat bubbles and inline keyword spans. */
var Prefs.keywordAlertsHighlightStyle: KeywordHighlightStyle
    get() = keywordAlertsHighlightStyleForAccount(defaultAccountScope())
    set(v) = setKeywordAlertsHighlightStyleForAccount(defaultAccountScope(), v)

/** Loads the complete [KeywordAlertConfig] snapshot from preferences for [accountScope]. */
fun Prefs.loadKeywordAlertConfig(
    accountScope: String = defaultAccountScope(),
): KeywordAlertConfig = KeywordAlertConfig(
    enabled = keywordAlertsEnabledForAccount(accountScope),
    rawKeywords = keywordAlertsListForAccount(accountScope),
    includeAvatarName = keywordAlertsIncludeAvatarNameForAccount(accountScope),
    wholeWordsOnly = keywordAlertsWholeWordsForAccount(accountScope),
    watchLocalChat = keywordAlertsWatchLocalForAccount(accountScope),
    watchPrivateIm = keywordAlertsWatchPrivateImForAccount(accountScope),
    watchGroupChat = keywordAlertsWatchGroupForAccount(accountScope),
    highlightStyle = keywordAlertsHighlightStyleForAccount(accountScope),
    rawNegativeKeywords = keywordAlertsNegativeListForAccount(accountScope),
)

/** Resets all keyword alert settings for [accountScope] back to defaults. */
fun Prefs.resetKeywordAlertSettingsForAccount(accountScope: String) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    editPrefs {
        remove("${Prefs.KEY_KEYWORD_ALERTS_ENABLED_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_KEYWORD_ALERTS_LIST_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_KEYWORD_ALERTS_NEGATIVE_LIST_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_KEYWORD_ALERTS_INCLUDE_AVATAR_NAME_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_KEYWORD_ALERTS_WHOLE_WORDS_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_KEYWORD_ALERTS_WATCH_LOCAL_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_KEYWORD_ALERTS_WATCH_PRIVATE_IM_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_KEYWORD_ALERTS_WATCH_GROUP_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_KEYWORD_ALERTS_HIGHLIGHT_STYLE_V1_PREFIX}$safeScope")
    }
}

private fun Prefs.migrateLegacyNotificationPrefsIfNeeded() {
    migrateLegacyNotificationPrefs(
        contains = { key -> sp.contains(key) },
        getBoolean = { key, default -> sp.getBoolean(key, default) },
        writeAll = { updates ->
            editPrefs {
                for ((k, v) in updates) {
                    putBoolean(k, v)
                }
            }
        },
    )
}
