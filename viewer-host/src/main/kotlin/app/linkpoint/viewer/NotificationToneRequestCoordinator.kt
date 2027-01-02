package app.linkpoint.viewer

import android.media.RingtoneManager
import android.provider.Settings
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.accountNotificationChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.setAccountNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Shared coordinator for all notification tone mutation paths across [ViewerHost] (interactive
 * tone pickers) and [ViewerHostSettingsBackupController] (settings backup restore, reset,
 * rollback, and debug-setting sync).
 *
 * Owns per-channel sequence tracking, [toneRotationLock] serialization, per-channel job
 * ordering, latest-wins coalescing, OS channel sound matching, and SAF URI grant cleanup so
 * superseded requests never rotate live Android `NotificationChannel`s or destroy user Do Not
 * Disturb overrides.
 *
 * Invariants:
 * - All `RingtoneManager.getDefaultUri`, `NotificationManager`, and `Prefs` rotation work runs
 *   off the main thread on `host.toneRotationDispatcher`.
 * - [toneRotationLock] is never held across suspending calls or `NotificationManager`/SAF IPC.
 */
internal class NotificationToneRequestCoordinator(
    private val host: ViewerHost,
) {
    private val toneRotationLock = Any()
    private val toneRotationJobs = HashMap<String, Job>()
    private val toneRequestSeq = HashMap<String, Long>()
    private val pendingRetiredAccountScopes = LinkedHashSet<String>()
    private val pendingPreviousAccountToneUris = LinkedHashSet<String>()

    private sealed class ChannelTarget {
        abstract val channelKey: String
        abstract val ringtoneType: Int

        abstract fun optimisticDefaultUriConstant(): String?
        abstract fun readUiToneUri(host: ViewerHost): String?
        abstract fun writeUiToneUri(host: ViewerHost, uri: String?)
        abstract fun readPrefsToneUri(host: ViewerHost): String?
        abstract fun writePrefsToneUri(host: ViewerHost, uri: String?)
        abstract fun readPreviousRevision(host: ViewerHost): Int
        abstract fun writeRevision(host: ViewerHost, newRevision: Int)
        abstract fun currentChannelSoundMatches(host: ViewerHost, revision: Int, expectedToneUri: String?): Boolean
        abstract fun rotateChannel(
            host: ViewerHost,
            previousRevision: Int,
            toneUri: String?,
        ): NotificationChannelRotationCoordinator.ChannelRotationResult

        data class Background(
            val channel: BackgroundNotificationChannel,
        ) : ChannelTarget() {
            override val channelKey: String = channel.channelId
            override val ringtoneType: Int = RingtoneManager.TYPE_NOTIFICATION

            override fun optimisticDefaultUriConstant(): String? = Settings.System.DEFAULT_NOTIFICATION_URI?.toString()

            override fun readUiToneUri(host: ViewerHost): String? = host.notificationToneUris.value[channel]

            override fun writeUiToneUri(host: ViewerHost, uri: String?) {
                host.notificationToneUris.update { it + (channel to uri) }
            }

            override fun readPrefsToneUri(host: ViewerHost): String? = host.prefs.notificationToneUri(channel.channelId)

            override fun writePrefsToneUri(host: ViewerHost, uri: String?) {
                host.prefs.setNotificationToneUri(channel.channelId, uri)
            }

            override fun readPreviousRevision(host: ViewerHost): Int = (
                host.notificationChannelRevisions.value[channel]
                    ?: host.prefs.notificationChannelRevision(channel.channelId)
                ).coerceAtLeast(1)

            override fun writeRevision(host: ViewerHost, newRevision: Int) {
                host.notificationChannelRevisions.update { it + (channel to newRevision) }
            }

            override fun currentChannelSoundMatches(
                host: ViewerHost,
                revision: Int,
                expectedToneUri: String?,
            ): Boolean {
                if (
                    !host.backgroundNotifications.currentChannelSoundMatches(
                        channel = channel,
                        revision = revision,
                        expectedToneUri = expectedToneUri,
                    )
                ) {
                    return false
                }
                if (!channel.isAccountScopedHighSignal) return true
                for (profile in host.savedAccounts.value) {
                    if (!profile.useDistinctNotificationGroup || profile.notificationToneUri != null) continue
                    val accountScope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
                    if (accountScope.isBlank()) continue
                    val accountRevision = host.prefs.accountNotificationChannelRevision(accountScope, channel.channelId)
                        .coerceAtLeast(1)
                    if (
                        !host.backgroundNotifications.currentAccountChannelSoundMatches(
                            accountScope = accountScope,
                            channel = channel,
                            revision = accountRevision,
                            expectedToneUri = expectedToneUri,
                        )
                    ) {
                        return false
                    }
                }
                return true
            }

            override fun rotateChannel(
                host: ViewerHost,
                previousRevision: Int,
                toneUri: String?,
            ): NotificationChannelRotationCoordinator.ChannelRotationResult {
                val result = NotificationChannelRotationCoordinator.rotateBackgroundChannel(
                    context = host.app,
                    prefs = host.prefs,
                    channel = channel,
                    previousRevision = previousRevision,
                    toneUri = toneUri,
                    rotateChannel = host.backgroundNotifications::rotateChannelTone,
                    onDndOverrideLost = host::recordDndOverrideLostChannelIds,
                )
                if (channel.isAccountScopedHighSignal) {
                    for (profile in host.savedAccounts.value) {
                        if (!profile.useDistinctNotificationGroup || profile.notificationToneUri != null) continue
                        val accountScope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
                        if (accountScope.isBlank()) continue
                        val prevAccountRev = host.prefs.accountNotificationChannelRevision(accountScope, channel.channelId)
                            .coerceAtLeast(1)
                        if (
                            host.backgroundNotifications.currentAccountChannelSoundMatches(
                                accountScope = accountScope,
                                channel = channel,
                                revision = prevAccountRev,
                                expectedToneUri = toneUri,
                            )
                        ) {
                            continue
                        }
                        val badge = profile.sanitizedRoleBadge()
                        val displayName = if (badge != null) "${profile.residentName} ($badge)" else profile.residentName
                        val _ = NotificationChannelRotationCoordinator.rotateAccountBackgroundChannel(
                            context = host.app,
                            prefs = host.prefs,
                            accountScope = accountScope,
                            channel = channel,
                            previousRevision = prevAccountRev,
                            toneUri = toneUri,
                            rotateChannel = { scopeKey, ch, prevRev, nextRev, uri ->
                                host.backgroundNotifications.rotateAccountChannelTone(
                                    accountScope = scopeKey,
                                    channel = ch,
                                    previousRevision = prevRev,
                                    newRevision = nextRev,
                                    toneUri = uri,
                                    displayName = displayName,
                                )
                            },
                            persistRevision = { nextRev ->
                                host.prefs.setAccountNotificationChannelRevision(accountScope, channel.channelId, nextRev)
                            },
                            onDndOverrideLost = host::recordDndOverrideLostChannelIds,
                        )
                    }
                }
                return result
            }
        }

        data object IncomingVoiceCall : ChannelTarget() {
            override val channelKey: String = Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID
            override val ringtoneType: Int = RingtoneManager.TYPE_RINGTONE

            override fun optimisticDefaultUriConstant(): String? = Settings.System.DEFAULT_RINGTONE_URI?.toString()

            override fun readUiToneUri(host: ViewerHost): String? = host.incomingVoiceCallRingtoneUri.value

            override fun writeUiToneUri(host: ViewerHost, uri: String?) {
                host.incomingVoiceCallRingtoneUri.value = uri
            }

            override fun readPrefsToneUri(host: ViewerHost): String? = host.prefs.incomingVoiceCallRingtoneUri

            override fun writePrefsToneUri(host: ViewerHost, uri: String?) {
                host.prefs.incomingVoiceCallRingtoneUri = uri
            }

            override fun readPreviousRevision(host: ViewerHost): Int = host.incomingVoiceCallChannelRevision.value
                .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)

            override fun writeRevision(host: ViewerHost, newRevision: Int) {
                host.incomingVoiceCallChannelRevision.value = newRevision
            }

            override fun currentChannelSoundMatches(
                host: ViewerHost,
                revision: Int,
                expectedToneUri: String?,
            ): Boolean = VoiceCallNotifications.currentIncomingCallChannelSoundMatches(
                context = host.app,
                revision = revision,
                expectedToneUri = expectedToneUri,
            )

            override fun rotateChannel(
                host: ViewerHost,
                previousRevision: Int,
                toneUri: String?,
            ): NotificationChannelRotationCoordinator.ChannelRotationResult = NotificationChannelRotationCoordinator.rotateIncomingVoiceCallChannel(
                context = host.app,
                prefs = host.prefs,
                previousRevision = previousRevision,
                toneUri = toneUri,
                onDndOverrideLost = host::recordDndOverrideLostChannelIds,
            )
        }

        data object MissedVoiceCall : ChannelTarget() {
            override val channelKey: String = Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID
            override val ringtoneType: Int = RingtoneManager.TYPE_NOTIFICATION

            override fun optimisticDefaultUriConstant(): String? = Settings.System.DEFAULT_NOTIFICATION_URI?.toString()

            override fun readUiToneUri(host: ViewerHost): String? = host.missedVoiceCallToneUri.value

            override fun writeUiToneUri(host: ViewerHost, uri: String?) {
                host.missedVoiceCallToneUri.value = uri
            }

            override fun readPrefsToneUri(host: ViewerHost): String? = host.prefs.missedVoiceCallToneUri

            override fun writePrefsToneUri(host: ViewerHost, uri: String?) {
                host.prefs.missedVoiceCallToneUri = uri
            }

            override fun readPreviousRevision(host: ViewerHost): Int = host.missedVoiceCallChannelRevision.value
                .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)

            override fun writeRevision(host: ViewerHost, newRevision: Int) {
                host.missedVoiceCallChannelRevision.value = newRevision
            }

            override fun currentChannelSoundMatches(
                host: ViewerHost,
                revision: Int,
                expectedToneUri: String?,
            ): Boolean = VoiceCallNotifications.currentMissedCallChannelSoundMatches(
                context = host.app,
                revision = revision,
                expectedToneUri = expectedToneUri,
            )

            override fun rotateChannel(
                host: ViewerHost,
                previousRevision: Int,
                toneUri: String?,
            ): NotificationChannelRotationCoordinator.ChannelRotationResult = NotificationChannelRotationCoordinator.rotateMissedVoiceCallChannel(
                context = host.app,
                prefs = host.prefs,
                previousRevision = previousRevision,
                toneUri = toneUri,
                onDndOverrideLost = host::recordDndOverrideLostChannelIds,
            )
        }

        data object AppUpdates : ChannelTarget() {
            override val channelKey: String = Prefs.APP_UPDATES_TONE_CHANNEL_ID
            override val ringtoneType: Int = RingtoneManager.TYPE_NOTIFICATION

            override fun optimisticDefaultUriConstant(): String? = Settings.System.DEFAULT_NOTIFICATION_URI?.toString()

            override fun readUiToneUri(host: ViewerHost): String? = host.appUpdatesToneUri.value

            override fun writeUiToneUri(host: ViewerHost, uri: String?) {
                host.appUpdatesToneUri.value = uri
            }

            override fun readPrefsToneUri(host: ViewerHost): String? = host.prefs.appUpdatesToneUri

            override fun writePrefsToneUri(host: ViewerHost, uri: String?) {
                host.prefs.appUpdatesToneUri = uri
            }

            override fun readPreviousRevision(host: ViewerHost): Int = host.appUpdatesChannelRevision.value
                .coerceAtLeast(UpdateNotifications.DEFAULT_CHANNEL_REVISION)

            override fun writeRevision(host: ViewerHost, newRevision: Int) {
                host.appUpdatesChannelRevision.value = newRevision
            }

            override fun currentChannelSoundMatches(
                host: ViewerHost,
                revision: Int,
                expectedToneUri: String?,
            ): Boolean = UpdateNotifications.currentChannelSoundMatches(
                context = host.app,
                revision = revision,
                expectedToneUri = expectedToneUri,
            )

            override fun rotateChannel(
                host: ViewerHost,
                previousRevision: Int,
                toneUri: String?,
            ): NotificationChannelRotationCoordinator.ChannelRotationResult = NotificationChannelRotationCoordinator.rotateAppUpdatesChannel(
                context = host.app,
                prefs = host.prefs,
                previousRevision = previousRevision,
                toneUri = toneUri,
                onDndOverrideLost = host::recordDndOverrideLostChannelIds,
            )
        }
    }

    private val allTargets: List<ChannelTarget> = buildList {
        for (channel in BackgroundNotificationChannel.entries) {
            val _ = add(ChannelTarget.Background(channel))
        }
        val _ = add(ChannelTarget.IncomingVoiceCall)
        val _ = add(ChannelTarget.MissedVoiceCall)
        val _ = add(ChannelTarget.AppUpdates)
    }

    private val targetsByChannelKey: Map<String, ChannelTarget> =
        allTargets.associateBy { it.channelKey }

    fun isLatestToneRequest(channelKey: String, seq: Long): Boolean = synchronized(toneRotationLock) {
        toneRequestSeq[channelKey] == seq
    }

    fun advanceToneRequestSeq(channelKey: String) {
        synchronized(toneRotationLock) {
            val _ = incrementSeqLocked(channelKey)
        }
    }

    fun advanceAllToneRequestSeqs() {
        synchronized(toneRotationLock) {
            for (target in allTargets) {
                val _ = incrementSeqLocked(target.channelKey)
            }
        }
    }

    fun <T> withToneRotationLock(block: () -> T): T = synchronized(toneRotationLock, block)

    fun enqueueToneRotation(
        channelKey: String,
        block: suspend () -> Unit,
    ) {
        val job = synchronized(toneRotationLock) {
            enqueueToneRotationLocked(channelKey, block)
        }
        val _ = job.start()
    }

    suspend fun awaitPendingToneRotations() {
        while (true) {
            val snapshot = synchronized(toneRotationLock) { toneRotationJobs.values.toList() }
            if (snapshot.isEmpty()) return
            for (job in snapshot) {
                job.join()
            }
        }
    }

    /**
     * Returns the logical notification channel key affected by a SharedPreferences debug setting
     * [prefKey], or `null` if [prefKey] does not affect any known notification tone channel.
     */
    fun channelKeyForDebugPrefKey(prefKey: String): String? {
        if (!prefKey.startsWith(Prefs.KEY_NOTIFY_TONE_PREFIX)) return null
        val channelKey = prefKey.removePrefix(Prefs.KEY_NOTIFY_TONE_PREFIX)
        return channelKey.takeIf { it in targetsByChannelKey }
    }

    fun setBackgroundTone(channel: BackgroundNotificationChannel, toneUri: String?) {
        requestInteractiveToneUpdate(
            target = targetsByChannelKey.getValue(channel.channelId),
            rawToneUri = toneUri,
        )
    }

    fun setIncomingVoiceCallRingtone(toneUri: String?) {
        requestInteractiveToneUpdate(
            target = ChannelTarget.IncomingVoiceCall,
            rawToneUri = toneUri,
        )
    }

    fun setMissedVoiceCallTone(toneUri: String?) {
        requestInteractiveToneUpdate(
            target = ChannelTarget.MissedVoiceCall,
            rawToneUri = toneUri,
        )
    }

    fun setAppUpdatesTone(toneUri: String?) {
        requestInteractiveToneUpdate(
            target = ChannelTarget.AppUpdates,
            rawToneUri = toneUri,
        )
    }

    /**
     * Serializes per-account notification channel rotations and group sync onto
     * [ViewerHost.toneRotationDispatcher] with latest-wins coalescing per [accountScope] so
     * [ViewerHost.updateSavedAccountIdentity] never performs `NotificationManager` IPC on the
     * main thread.
     */
    fun enqueueAccountIdentityToneSync(
        accountScope: String,
        updatedProfile: SavedAccountProfile,
        displayName: String,
        previousToneUri: String?,
        toneChanged: Boolean,
    ) {
        val cleanScope = accountScope.trim()
        if (cleanScope.isEmpty()) return
        val seqKey = "account:$cleanScope"
        val job = synchronized(toneRotationLock) {
            val seq = incrementSeqLocked(seqKey)
            enqueueToneRotationLocked(ACCOUNT_RECONCILE_JOB_KEY) {
                if (!isLatestToneRequest(seqKey, seq)) {
                    releaseDiscardedGrants(
                        cleanUri = updatedProfile.notificationToneUri,
                        cleanPreviousHint = null,
                    )
                    return@enqueueToneRotationLocked
                }
                if (updatedProfile.useDistinctNotificationGroup) {
                    reconcileAccountScopedChannels(
                        accountScope = cleanScope,
                        profile = updatedProfile,
                        displayName = displayName,
                    )
                }
                host.syncAccountNotificationGroupsImpl()
                if (toneChanged && previousToneUri != updatedProfile.notificationToneUri) {
                    val _ = host.safUriGrantReleaser.releaseIfUnreferenced(previousToneUri)
                }
            }
        }
        val _ = job.start()
    }

    /**
     * Serializes full per-account Android notification group synchronization, channel sound
     * verification/rotation, retired group cleanup, and unreferenced SAF URI grant release onto
     * [ViewerHost.toneRotationDispatcher] under [toneRotationLock].
     *
     * Superseded calls merge their [candidateRetiredAccountScopes] and [previousAccountToneUris]
     * into the latest queued reconciliation pass so retired groups and replaced SAF grants are
     * never dropped.
     */
    fun reconcileAccountNotificationChannels(
        candidateRetiredAccountScopes: Collection<String> = emptySet(),
        previousAccountToneUris: Collection<String> = emptySet(),
    ) {
        val job = synchronized(toneRotationLock) {
            val seq = incrementSeqLocked(ACCOUNT_RECONCILE_JOB_KEY)
            for (scope in candidateRetiredAccountScopes) {
                val cleanScope = scope.trim()
                if (cleanScope.isNotEmpty()) {
                    val _ = pendingRetiredAccountScopes.add(cleanScope)
                }
            }
            for (uri in previousAccountToneUris) {
                val cleanUri = uri.trim()
                if (cleanUri.isNotEmpty()) {
                    val _ = pendingPreviousAccountToneUris.add(cleanUri)
                }
            }
            enqueueToneRotationLocked(ACCOUNT_RECONCILE_JOB_KEY) {
                if (!isLatestToneRequest(ACCOUNT_RECONCILE_JOB_KEY, seq)) {
                    return@enqueueToneRotationLocked
                }
                val (scopesToRetire, urisToRelease) = synchronized(toneRotationLock) {
                    val scopes = pendingRetiredAccountScopes.toList()
                    pendingRetiredAccountScopes.clear()
                    val uris = pendingPreviousAccountToneUris.toList()
                    pendingPreviousAccountToneUris.clear()
                    scopes to uris
                }
                executeAccountChannelReconciliation(
                    candidateRetiredAccountScopes = scopesToRetire,
                    previousAccountToneUris = urisToRelease,
                )
            }
        }
        val _ = job.start()
    }

    private suspend fun executeAccountChannelReconciliation(
        candidateRetiredAccountScopes: Collection<String>,
        previousAccountToneUris: Collection<String>,
    ) {
        val pendingGlobalChannelJobs = synchronized(toneRotationLock) {
            BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS.mapNotNull { ch ->
                toneRotationJobs[ch.channelId]
            }
        }
        for (globalJob in pendingGlobalChannelJobs) {
            globalJob.join()
        }
        val profiles = host.savedAccounts.value
        val activeDistinctScopes = LinkedHashSet<String>()
        for (profile in profiles) {
            if (!profile.useDistinctNotificationGroup) continue
            val accountScope = host.prefs.canonicalAccountScope(profile.gridKey, profile.residentName).trim()
            if (accountScope.isEmpty()) continue
            val _ = activeDistinctScopes.add(accountScope)
            val badge = profile.sanitizedRoleBadge()
            val displayName = if (badge != null) "${profile.residentName} ($badge)" else profile.residentName
            reconcileAccountScopedChannels(
                accountScope = accountScope,
                profile = profile,
                displayName = displayName,
            )
        }
        host.syncAccountNotificationGroupsImpl()
        for (candidateScope in candidateRetiredAccountScopes) {
            val cleanScope = candidateScope.trim()
            if (cleanScope.isNotEmpty() && cleanScope !in activeDistinctScopes) {
                host.backgroundNotifications.retireAccountNotificationGroup(cleanScope)
            }
        }
        for (previousUri in previousAccountToneUris) {
            val _ = host.safUriGrantReleaser.releaseIfUnreferenced(previousUri)
        }
    }

    private fun reconcileAccountScopedChannels(
        accountScope: String,
        profile: SavedAccountProfile,
        displayName: String,
    ) {
        if (!profile.useDistinctNotificationGroup) return
        val cleanScope = accountScope.trim()
        if (cleanScope.isEmpty()) return
        for (channel in BackgroundNotificationChannel.ACCOUNT_SCOPED_CHANNELS) {
            val prevRevision = host.prefs.accountNotificationChannelRevision(cleanScope, channel.channelId)
                .coerceAtLeast(1)
            val effectiveTone = profile.notificationToneUri
                ?: host.prefs.notificationToneUri(channel.channelId)
            if (
                host.backgroundNotifications.currentAccountChannelSoundMatches(
                    accountScope = cleanScope,
                    channel = channel,
                    revision = prevRevision,
                    expectedToneUri = effectiveTone,
                )
            ) {
                continue
            }
            val _ = NotificationChannelRotationCoordinator.rotateAccountBackgroundChannel(
                context = host.app,
                prefs = host.prefs,
                accountScope = cleanScope,
                channel = channel,
                previousRevision = prevRevision,
                toneUri = effectiveTone,
                rotateChannel = { scopeKey, ch, prevRev, nextRev, uri ->
                    host.backgroundNotifications.rotateAccountChannelTone(
                        accountScope = scopeKey,
                        channel = ch,
                        previousRevision = prevRev,
                        newRevision = nextRev,
                        toneUri = uri,
                        displayName = displayName,
                    )
                },
                persistRevision = { nextRev ->
                    host.prefs.setAccountNotificationChannelRevision(cleanScope, channel.channelId, nextRev)
                },
                onDndOverrideLost = host::recordDndOverrideLostChannelIds,
            )
        }
    }

    /**
     * Captures the currently persisted tone URI in [Prefs] for [targetChannelKey] (or all channels
     * when `null`) before a settings restore, reset, rollback, or debug-setting write mutates
     * [Prefs]. Must be called while holding [toneRotationLock].
     */
    fun snapshotPersistedTones(targetChannelKey: String? = null): Map<String, String?> {
        val targets = if (targetChannelKey != null) {
            listOfNotNull(targetsByChannelKey[targetChannelKey])
        } else {
            allTargets
        }
        return synchronized(toneRotationLock) {
            targets.associate { target -> target.channelKey to target.readPrefsToneUri(host) }
        }
    }

    /**
     * Reconciles UI state and OS notification channels against [Prefs] after a settings backup
     * restore, category reset, rollback, or tone-affecting debug-setting mutation.
     *
     * When [targetChannelKey] is non-null, only that channel is synchronized so unrelated queued
     * tone requests on other channels remain untouched.
     */
    fun syncFromPrefs(
        targetChannelKey: String? = null,
        previousPersistedTones: Map<String, String?>? = null,
    ) {
        val targets = if (targetChannelKey != null) {
            listOfNotNull(targetsByChannelKey[targetChannelKey])
        } else {
            allTargets
        }
        for (target in targets) {
            syncTargetFromPrefs(
                target = target,
                hasPreviousPersistedTone = previousPersistedTones != null && target.channelKey in previousPersistedTones,
                previousPersistedTone = previousPersistedTones?.get(target.channelKey),
            )
        }
    }

    private fun requestInteractiveToneUpdate(
        target: ChannelTarget,
        rawToneUri: String?,
    ) {
        val optimisticUri = normalizeNotificationToneUri(
            toneUri = rawToneUri,
            systemDefaultUri = target.optimisticDefaultUriConstant(),
        )
        val job = synchronized(toneRotationLock) {
            val seq = incrementSeqLocked(target.channelKey)
            target.writeUiToneUri(host, optimisticUri)
            enqueueToneRotationLocked(target.channelKey) {
                executeToneUpdate(
                    target = target,
                    seq = seq,
                    rawTargetToneUri = rawToneUri,
                    isPrefsSync = false,
                    previousToneHint = null,
                )
            }
        }
        val _ = job.start()
    }

    private fun syncTargetFromPrefs(
        target: ChannelTarget,
        hasPreviousPersistedTone: Boolean,
        previousPersistedTone: String?,
    ) {
        val defaultConstant = target.optimisticDefaultUriConstant()
        val jobToStart: Job? = synchronized(toneRotationLock) {
            val previousTone = normalizeNotificationToneUri(
                toneUri = if (hasPreviousPersistedTone) previousPersistedTone else target.readUiToneUri(host),
                systemDefaultUri = defaultConstant,
            )
            val rawTargetTone = target.readPrefsToneUri(host)
            val optimisticNext = normalizeNotificationToneUri(
                toneUri = rawTargetTone,
                systemDefaultUri = defaultConstant,
            )
            target.writeUiToneUri(host, optimisticNext)
            val hasPendingJob = toneRotationJobs.containsKey(target.channelKey)
            if (previousTone != optimisticNext || hasPendingJob) {
                val seq = incrementSeqLocked(target.channelKey)
                enqueueToneRotationLocked(target.channelKey) {
                    executeToneUpdate(
                        target = target,
                        seq = seq,
                        rawTargetToneUri = rawTargetTone,
                        isPrefsSync = true,
                        previousToneHint = previousTone,
                    )
                }
            } else {
                null
            }
        }
        if (jobToStart != null) {
            val _ = jobToStart.start()
        }
    }

    private fun executeToneUpdate(
        target: ChannelTarget,
        seq: Long,
        rawTargetToneUri: String?,
        isPrefsSync: Boolean,
        previousToneHint: String?,
    ) {
        val defaultSystemUri = runCatching {
            RingtoneManager.getDefaultUri(target.ringtoneType)?.toString()
        }.getOrNull()
        val cleanUri = normalizeNotificationToneUri(
            toneUri = rawTargetToneUri,
            systemDefaultUri = defaultSystemUri,
        )
        val cleanPreviousHint = if (isPrefsSync) {
            normalizeNotificationToneUri(
                toneUri = previousToneHint,
                systemDefaultUri = defaultSystemUri,
            )
        } else {
            null
        }

        if (!isLatestToneRequest(target.channelKey, seq)) {
            releaseDiscardedGrants(
                cleanUri = cleanUri,
                cleanPreviousHint = cleanPreviousHint,
            )
            return
        }

        val currentPrefsUri = normalizeNotificationToneUri(
            toneUri = target.readPrefsToneUri(host),
            systemDefaultUri = defaultSystemUri,
        )
        val baselineTone = if (isPrefsSync) cleanPreviousHint else currentPrefsUri
        val previousRevision = target.readPreviousRevision(host)

        if (
            shouldSkipRotationForMatchingChannel(
                target = target,
                previousRevision = previousRevision,
                baselineTone = baselineTone,
                cleanUri = cleanUri,
            )
        ) {
            val applied = synchronized(toneRotationLock) {
                if (toneRequestSeq[target.channelKey] != seq) {
                    false
                } else {
                    if (cleanUri != currentPrefsUri) {
                        target.writePrefsToneUri(host, cleanUri)
                    }
                    target.writeUiToneUri(host, cleanUri)
                    true
                }
            }
            if (applied) {
                releaseReplacedGrants(
                    cleanUri = cleanUri,
                    currentPrefsUri = currentPrefsUri,
                    cleanPreviousHint = cleanPreviousHint,
                )
            } else {
                releaseDiscardedGrants(
                    cleanUri = cleanUri,
                    cleanPreviousHint = cleanPreviousHint,
                )
            }
            return
        }

        val persisted = synchronized(toneRotationLock) {
            if (toneRequestSeq[target.channelKey] != seq) {
                false
            } else {
                target.writePrefsToneUri(host, cleanUri)
                target.writeUiToneUri(host, cleanUri)
                true
            }
        }
        if (!persisted) {
            releaseDiscardedGrants(
                cleanUri = cleanUri,
                cleanPreviousHint = cleanPreviousHint,
            )
            return
        }

        val result = target.rotateChannel(
            host = host,
            previousRevision = previousRevision,
            toneUri = cleanUri,
        )
        target.writeRevision(host, result.newRevision)

        releaseReplacedGrants(
            cleanUri = cleanUri,
            currentPrefsUri = currentPrefsUri,
            cleanPreviousHint = cleanPreviousHint,
        )
    }

    private fun shouldSkipRotationForMatchingChannel(
        target: ChannelTarget,
        previousRevision: Int,
        baselineTone: String?,
        cleanUri: String?,
    ): Boolean = cleanUri == baselineTone &&
        target.currentChannelSoundMatches(host, previousRevision, cleanUri)

    private fun releaseDiscardedGrants(
        cleanUri: String?,
        cleanPreviousHint: String?,
    ) {
        val _ = host.safUriGrantReleaser.releaseIfUnreferenced(cleanUri)
        if (cleanPreviousHint != null && cleanPreviousHint != cleanUri) {
            val _ = host.safUriGrantReleaser.releaseIfUnreferenced(cleanPreviousHint)
        }
    }

    private fun releaseReplacedGrants(
        cleanUri: String?,
        currentPrefsUri: String?,
        cleanPreviousHint: String?,
    ) {
        if (currentPrefsUri != cleanUri) {
            val _ = host.safUriGrantReleaser.releaseIfUnreferenced(currentPrefsUri)
        }
        if (cleanPreviousHint != null && cleanPreviousHint != cleanUri && cleanPreviousHint != currentPrefsUri) {
            val _ = host.safUriGrantReleaser.releaseIfUnreferenced(cleanPreviousHint)
        }
    }

    private fun incrementSeqLocked(channelKey: String): Long {
        val next = (toneRequestSeq[channelKey] ?: 0L) + 1L
        val _ = toneRequestSeq.put(channelKey, next)
        return next
    }

    private fun enqueueToneRotationLocked(
        channelKey: String,
        block: suspend () -> Unit,
    ): Job {
        val previous = toneRotationJobs[channelKey]
        val job = host.scope.launch(
            context = host.toneRotationDispatcher,
            start = CoroutineStart.LAZY,
        ) {
            previous?.join()
            block()
        }
        val _ = toneRotationJobs.put(channelKey, job)
        val _ = job.invokeOnCompletion {
            synchronized(toneRotationLock) {
                if (toneRotationJobs[channelKey] === job) {
                    val _ = toneRotationJobs.remove(channelKey)
                }
            }
        }
        return job
    }

    private companion object {
        private const val ACCOUNT_RECONCILE_JOB_KEY = "account_reconcile"
    }
}
