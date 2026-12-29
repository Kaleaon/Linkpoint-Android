package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelUpdateFlags
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.data.BuiltInHostCuePreset
import app.linkpoint.viewer.data.HostCueMacro
import app.linkpoint.viewer.data.PerformanceDeckConfig
import app.linkpoint.viewer.data.PerformanceDeckStore
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Structured foreground-notification state for an active DJ/host live set.
 * Deliberately excludes parcel and region names to preserve Privacy Shield rules.
 */
data class LiveSetNotificationState(
    val active: Boolean = false,
    val totalTipsLinden: Int = 0,
    val tipCount: Int = 0,
    val trackTitle: String? = null,
)

/**
 * On-demand localized string and locale resolver for [ViewerHostPerformanceDeckController].
 * Implementations resolve against the active app locale on each call so live language switches
 * take effect immediately.
 */
interface PerformanceDeckStringResolver {
    fun residentFallback(): String
    fun defaultTrackTemplate(): String
    fun defaultThankYouTemplate(): String
    fun defaultCueLabel(preset: BuiltInHostCuePreset): String
    fun defaultCueMessage(preset: BuiltInHostCuePreset): String
    fun activeLocale(): Locale

    companion object {
        val DefaultFallback: PerformanceDeckStringResolver = object : PerformanceDeckStringResolver {
            override fun residentFallback(): String = ViewerHostStringKey.PERFORMANCE_DECK_RESIDENT_FALLBACK.fallbackText
            override fun defaultTrackTemplate(): String = PerformanceDeckConfig.LEGACY_DEFAULT_TRACK_TEMPLATE
            override fun defaultThankYouTemplate(): String = PerformanceDeckConfig.LEGACY_DEFAULT_THANK_YOU_TEMPLATE
            override fun defaultCueLabel(preset: BuiltInHostCuePreset): String = preset.legacyDefaultLabel
            override fun defaultCueMessage(preset: BuiltInHostCuePreset): String = preset.legacyDefaultMessage
            override fun activeLocale(): Locale = LocaleFormatters.defaultLocale()
        }

        fun forContext(context: Context): PerformanceDeckStringResolver = object : PerformanceDeckStringResolver {
            private fun localizedContext(): Context = LocalizedContextProvider.wrap(context)

            override fun residentFallback(): String = ViewerHostBridge.getString(
                localizedContext(),
                ViewerHostStringKey.PERFORMANCE_DECK_RESIDENT_FALLBACK,
            )

            override fun defaultTrackTemplate(): String = ViewerHostBridge.getString(
                localizedContext(),
                ViewerHostStringKey.PERFORMANCE_DECK_DEFAULT_TRACK_TEMPLATE,
            )

            override fun defaultThankYouTemplate(): String = ViewerHostBridge.getString(
                localizedContext(),
                ViewerHostStringKey.PERFORMANCE_DECK_DEFAULT_THANK_YOU_TEMPLATE,
            )

            override fun defaultCueLabel(preset: BuiltInHostCuePreset): String = ViewerHostBridge.getString(
                localizedContext(),
                preset.labelStringKey(),
            )

            override fun defaultCueMessage(preset: BuiltInHostCuePreset): String = ViewerHostBridge.getString(
                localizedContext(),
                preset.messageStringKey(),
            )

            override fun activeLocale(): Locale = localizedContext().resources.configuration.locales.get(0)
                ?: LocaleFormatters.defaultLocale()
        }
    }
}

internal fun BuiltInHostCuePreset.labelStringKey(): ViewerHostStringKey = when (this) {
    BuiltInHostCuePreset.WELCOME -> ViewerHostStringKey.PERFORMANCE_DECK_CUE_WELCOME_LABEL
    BuiltInHostCuePreset.REQUESTS -> ViewerHostStringKey.PERFORMANCE_DECK_CUE_REQUESTS_LABEL
    BuiltInHostCuePreset.TIP_JAR -> ViewerHostStringKey.PERFORMANCE_DECK_CUE_TIPJAR_LABEL
    BuiltInHostCuePreset.NEXT_DJ -> ViewerHostStringKey.PERFORMANCE_DECK_CUE_NEXT_DJ_LABEL
}

internal fun BuiltInHostCuePreset.messageStringKey(): ViewerHostStringKey = when (this) {
    BuiltInHostCuePreset.WELCOME -> ViewerHostStringKey.PERFORMANCE_DECK_CUE_WELCOME_MESSAGE
    BuiltInHostCuePreset.REQUESTS -> ViewerHostStringKey.PERFORMANCE_DECK_CUE_REQUESTS_MESSAGE
    BuiltInHostCuePreset.TIP_JAR -> ViewerHostStringKey.PERFORMANCE_DECK_CUE_TIPJAR_MESSAGE
    BuiltInHostCuePreset.NEXT_DJ -> ViewerHostStringKey.PERFORMANCE_DECK_CUE_NEXT_DJ_MESSAGE
}

/** A single incoming resident tip recorded during an active live set. */
data class LiveSetSupporterEntry(
    val noticeId: Long,
    val supporterName: String,
    val amount: Int,
    val timestampMs: Long,
    val thanked: Boolean = false,
)

/** Outcome of a Performance Deck user action (for inline status feedback without raw exceptions). */
sealed class PerformanceDeckFeedback {
    data object TrackAnnounced : PerformanceDeckFeedback()
    data object NoTrackToAnnounce : PerformanceDeckFeedback()
    data class CueSent(
        val label: String,
        val preset: BuiltInHostCuePreset? = null,
    ) : PerformanceDeckFeedback()
    data class SupporterThanked(val supporterName: String) : PerformanceDeckFeedback()
    data object RlvaPublicChatBlocked : PerformanceDeckFeedback()
    data object NotConnected : PerformanceDeckFeedback()
    data class ParcelStreamPushed(val label: String) : PerformanceDeckFeedback()
    data object ParcelNotAuthorized : PerformanceDeckFeedback()
    data object InvalidStreamUrl : PerformanceDeckFeedback()
    data object ParcelPushFailed : PerformanceDeckFeedback()
}

/** Immutable UI snapshot exposed by [ViewerHostPerformanceDeckController]. */
data class PerformanceDeckUiState(
    val isSetActive: Boolean = false,
    val setStartedAtMs: Long? = null,
    val config: PerformanceDeckConfig = PerformanceDeckConfig(),
    val currentTrackTitle: String? = null,
    val currentStation: String? = null,
    val activeStreamUrl: String? = null,
    val lastAnnouncedTrack: String? = null,
    val lastAnnouncedAtMs: Long? = null,
    val totalTipsLinden: Int = 0,
    val tipCount: Int = 0,
    val supporters: List<LiveSetSupporterEntry> = emptyList(),
    val selectedBookmarkId: String? = null,
    val lastFeedback: PerformanceDeckFeedback? = null,
)

/**
 * Cohesive delegate owning DJ booth and club host live-set state, rate-limited Now-Playing
 * announcements, live-set tip tracking, supporter shoutouts, host cue macros, and authorized
 * parcel stream switching for [ViewerHost].
 */
class ViewerHostPerformanceDeckController(
    private val store: PerformanceDeckStore,
    private val scope: CoroutineScope,
    private val sendChatAction: (text: String, channel: Int) -> Boolean,
    private val canSendChat: (channel: Int) -> Boolean,
    private val canManageParcel: () -> Boolean,
    private val pushParcelMusicUrlAction: (url: String) -> Boolean,
    private val playBookmarkLocallyAction: (StreamBookmark) -> Unit,
    private val parcelNameProvider: () -> String?,
    private val regionNameProvider: () -> String?,
    private val hideLocationProvider: () -> Boolean,
    private val onLiveSetNotificationChanged: (LiveSetNotificationState?) -> Unit = {},
    private val stringResolver: PerformanceDeckStringResolver = PerformanceDeckStringResolver.DefaultFallback,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    constructor(
        store: PerformanceDeckStore,
        scope: CoroutineScope,
        sessionProvider: () -> ViewerSession,
        playBookmarkLocallyAction: (StreamBookmark) -> Unit,
        hideLocationProvider: () -> Boolean,
        onLiveSetNotificationChanged: (LiveSetNotificationState?) -> Unit = {},
        stringResolver: PerformanceDeckStringResolver = PerformanceDeckStringResolver.DefaultFallback,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        clockMs: () -> Long = System::currentTimeMillis,
    ) : this(
        store = store,
        scope = scope,
        sendChatAction = { text, channel ->
            val session = sessionProvider()
            if (session.state.value != ConnectionState.CONNECTED) {
                false
            } else {
                session.sendChat(text = text, chatType = 1, channel = channel)
                true
            }
        },
        canSendChat = { channel ->
            val session = sessionProvider()
            channel != 0 || session.rlva.canSendChat(0)
        },
        canManageParcel = { sessionProvider().canManageParcel() },
        pushParcelMusicUrlAction = { url ->
            val session = sessionProvider()
            val cur = session.parcel.value
            if (session.state.value != ConnectionState.CONNECTED || cur == null || !session.canManageParcel(cur)) {
                false
            } else {
                session.updateParcelProperties(
                    name = cur.name,
                    description = cur.description,
                    musicUrl = url,
                    mediaUrl = cur.mediaUrl,
                    parcelFlags = cur.parcelFlags,
                    updateFlags = ParcelUpdateFlags.MUSIC_URL,
                )
            }
        },
        playBookmarkLocallyAction = playBookmarkLocallyAction,
        parcelNameProvider = { sessionProvider().parcel.value?.name?.takeIf { it.isNotBlank() } },
        regionNameProvider = { sessionProvider().region.value?.name?.takeIf { it.isNotBlank() } },
        hideLocationProvider = hideLocationProvider,
        onLiveSetNotificationChanged = onLiveSetNotificationChanged,
        stringResolver = stringResolver,
        ioDispatcher = ioDispatcher,
        clockMs = clockMs,
    )

    private val lock = Any()
    private var activeAccountKey: String = ""
    private var hydratedAccountKey: String? = null
    private var hydratingAccountKey: String? = null
    private var hydrationJob: Job? = null
    private var openPanelCount: Int = 0
    private var configModifiedSinceBind: Boolean = false
    private val pendingSaveJobs = HashMap<String, Job>()
    private val seenNoticeIdsBeforeOrDuringSet = HashSet<Long>()
    private var latestSessionNoticeIds: Set<Long> = emptySet()
    private var lastPublishedNotificationState: LiveSetNotificationState? = null

    private val _state = MutableStateFlow(PerformanceDeckUiState())
    val state: StateFlow<PerformanceDeckUiState> = _state.asStateFlow()

    /**
     * Binds [accountKey] as the active account without reading disk files, cancelling any
     * in-flight hydration and resetting in-memory live-set state on account switch.
     * Call [ensureHydrated] when opening the Performance Deck UI.
     */
    fun bindAccount(accountKey: String) {
        val normalized = accountKey.trim()
        synchronized(lock) {
            val accountChanged = activeAccountKey != normalized
            activeAccountKey = normalized
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountKey = null
            if (accountChanged || normalized.isEmpty()) {
                hydratedAccountKey = null
                configModifiedSinceBind = false
                seenNoticeIdsBeforeOrDuringSet.clear()
                latestSessionNoticeIds = emptySet()
                // Never carry prior-account stream metadata or bookmark selection into a
                // different account's deck.
                _state.value = PerformanceDeckUiState()
            }
        }
        publishNotificationSummaryIfChanged()
    }

    /**
     * Idempotently hydrates persisted [PerformanceDeckConfig] for the currently bound account off
     * the calling thread. Stale results after an account switch, reset, or trim are discarded.
     */
    fun ensureHydrated() {
        synchronized(lock) {
            ensureHydratedLocked()
        }
    }

    /** Marks the Performance Deck panel as open and triggers asynchronous hydration if needed. */
    fun onPanelOpened() {
        synchronized(lock) {
            openPanelCount += 1
            ensureHydratedLocked()
        }
    }

    /** Marks the Performance Deck panel as closed so aggressive trims may dehydrate idle config. */
    fun onPanelClosed() {
        synchronized(lock) {
            if (openPanelCount > 0) {
                openPanelCount -= 1
            }
        }
    }

    /**
     * Trims idle Performance Deck memory according to [tier] while preserving any active live set
     * state or open panel state, and never deleting persisted files.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        var shouldPublishNotification = false
        synchronized(lock) {
            val cur = _state.value
            if (cur.isSetActive || openPanelCount > 0) {
                return
            }
            if (tier.isAggressive) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = null
                configModifiedSinceBind = false
                _state.value = PerformanceDeckUiState()
                shouldPublishNotification = true
            } else if (cur.lastFeedback != null) {
                _state.value = cur.copy(lastFeedback = null)
            }
        }
        if (shouldPublishNotification) {
            publishNotificationSummaryIfChanged()
        }
    }

    private fun ensureHydratedLocked() {
        val targetKey = activeAccountKey
        if (targetKey.isEmpty()) return
        if (hydratedAccountKey == targetKey) return
        if (hydrationJob?.isActive == true && hydratingAccountKey == targetKey) return
        hydrationJob?.cancel()
        hydratingAccountKey = targetKey
        hydrationJob = scope.launch(ioDispatcher) {
            val loadedConfig = store.load(targetKey)
            var updated = false
            synchronized(lock) {
                if (activeAccountKey != targetKey || hydratingAccountKey != targetKey) return@launch
                hydratedAccountKey = targetKey
                hydratingAccountKey = null
                hydrationJob = null
                if (!configModifiedSinceBind) {
                    _state.value = _state.value.copy(config = loadedConfig)
                    updated = true
                }
            }
            if (updated) {
                publishNotificationSummaryIfChanged()
            }
        }
    }

    /** Resets transient live-set state back to idle defaults (e.g. on logout/account removal). */
    fun reset() {
        synchronized(lock) {
            hydrationJob?.cancel()
            hydrationJob = null
            hydratingAccountKey = null
            hydratedAccountKey = null
            configModifiedSinceBind = false
            activeAccountKey = ""
            seenNoticeIdsBeforeOrDuringSet.clear()
            latestSessionNoticeIds = emptySet()
            _state.value = PerformanceDeckUiState()
        }
        publishNotificationSummaryIfChanged()
    }

    /** Clears persisted and in-memory state for a removed [accountScope]. */
    fun clearAccount(accountScope: String) {
        val normalized = accountScope.trim()
        if (normalized.isEmpty()) return
        val targetScope = PerformanceDeckStore.sanitizeScope(normalized)
        val jobToCancel: Job?
        synchronized(lock) {
            jobToCancel = pendingSaveJobs.remove(targetScope)
            if (activeAccountKey.isNotEmpty() &&
                PerformanceDeckStore.sanitizeScope(activeAccountKey) == targetScope
            ) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = null
                configModifiedSinceBind = false
                activeAccountKey = ""
                seenNoticeIdsBeforeOrDuringSet.clear()
                latestSessionNoticeIds = emptySet()
                _state.value = PerformanceDeckUiState()
            }
            val _ = store.clearAccount(normalized)
        }
        jobToCancel?.cancel()
        publishNotificationSummaryIfChanged()
    }

    /** Clears persisted and in-memory state for all accounts on [gridKey]. */
    fun clearGrid(gridKey: String) {
        val normalized = gridKey.trim()
        if (normalized.isEmpty()) return
        val jobsToCancel = ArrayList<Job>()
        synchronized(lock) {
            val iterator = pendingSaveJobs.entries.iterator()
            while (iterator.hasNext()) {
                val (scopeKey, job) = iterator.next()
                if (PerformanceDeckStore.matchesGrid(scopeKey, normalized)) {
                    val _ = jobsToCancel.add(job)
                    iterator.remove()
                }
            }
            if (PerformanceDeckStore.matchesGrid(activeAccountKey, normalized)) {
                hydrationJob?.cancel()
                hydrationJob = null
                hydratingAccountKey = null
                hydratedAccountKey = null
                configModifiedSinceBind = false
                activeAccountKey = ""
                seenNoticeIdsBeforeOrDuringSet.clear()
                latestSessionNoticeIds = emptySet()
                _state.value = PerformanceDeckUiState()
            }
            val _ = store.clearGrid(normalized)
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
        publishNotificationSummaryIfChanged()
    }

    /** Starts a live DJ/host set, snapshotting existing notice IDs so prior tips are not counted. */
    fun startSet() {
        val now = clockMs()
        synchronized(lock) {
            if (_state.value.isSetActive) return
            seenNoticeIdsBeforeOrDuringSet.clear()
            val _ = seenNoticeIdsBeforeOrDuringSet.addAll(latestSessionNoticeIds)
            _state.value = _state.value.copy(
                isSetActive = true,
                setStartedAtMs = now,
                lastAnnouncedTrack = null,
                lastAnnouncedAtMs = null,
                lastFeedback = null,
            )
        }
        publishNotificationSummaryIfChanged()
    }

    /** Ends the active live set while preserving the final tip summary until explicitly reset. */
    fun endSet() {
        synchronized(lock) {
            if (!_state.value.isSetActive) return
            _state.value = _state.value.copy(
                isSetActive = false,
                setStartedAtMs = null,
            )
        }
        publishNotificationSummaryIfChanged()
    }

    /** Toggles live set active state. */
    fun toggleSetActive() {
        val active = synchronized(lock) { _state.value.isSetActive }
        if (active) endSet() else startSet()
    }

    /** Explicitly resets in-memory live-set tip totals and supporter roll. */
    fun resetTipJar() {
        synchronized(lock) {
            _state.value = _state.value.copy(
                totalTipsLinden = 0,
                tipCount = 0,
                supporters = emptyList(),
                lastFeedback = null,
            )
        }
        publishNotificationSummaryIfChanged()
    }

    /** Updates and persists per-account [PerformanceDeckConfig] (clamping cooldown >= 15s). */
    fun updateConfig(transform: (PerformanceDeckConfig) -> PerformanceDeckConfig) {
        val previousJob: Job?
        val saveJob: Job?
        synchronized(lock) {
            val sanitized = transform(_state.value.config).sanitized()
            _state.value = _state.value.copy(config = sanitized)
            configModifiedSinceBind = true
            val accountToSave = activeAccountKey
            if (accountToSave.isNotEmpty()) {
                hydratedAccountKey = accountToSave
                val scopeKey = PerformanceDeckStore.sanitizeScope(accountToSave)
                previousJob = pendingSaveJobs.remove(scopeKey)
                val expectedEpoch = store.reserveWriteEpoch(accountToSave)
                var createdJob: Job? = null
                createdJob = scope.launch(ioDispatcher, start = CoroutineStart.LAZY) {
                    previousJob?.cancelAndJoin()
                    if (!isActive) return@launch
                    val _ = store.save(accountToSave, sanitized, expectedEpoch = expectedEpoch)
                }
                pendingSaveJobs[scopeKey] = createdJob
                val _ = createdJob.invokeOnCompletion {
                    synchronized(lock) {
                        if (pendingSaveJobs[scopeKey] === createdJob) {
                            val _ = pendingSaveJobs.remove(scopeKey)
                        }
                    }
                }
                saveJob = createdJob
            } else {
                previousJob = null
                saveJob = null
            }
        }
        previousJob?.cancel()
        val _ = saveJob?.start()
        publishNotificationSummaryIfChanged()
    }

    fun setAutoAnnounceEnabled(enabled: Boolean) {
        updateConfig { it.copy(autoAnnounceEnabled = enabled) }
    }

    fun setAnnounceChannel(channel: Int) {
        updateConfig { it.copy(announceChannel = channel) }
    }

    fun setCooldownSeconds(seconds: Int) {
        updateConfig { it.copy(cooldownSeconds = seconds) }
    }

    fun setTrackTemplate(template: String) {
        updateConfig { it.copy(trackTemplate = template) }
    }

    fun setThankYouTemplate(template: String) {
        updateConfig { it.copy(thankYouTemplate = template) }
    }

    fun setShowNotificationSummary(enabled: Boolean) {
        updateConfig { it.copy(showNotificationSummary = enabled) }
    }

    fun updateCueMacro(cueId: String, label: String, message: String) {
        updateConfig { cfg ->
            val updated = cfg.cueMacros.map { existing ->
                if (existing.id == cueId) {
                    existing.copy(label = label, message = message)
                } else {
                    existing
                }
            }
            cfg.copy(cueMacros = updated)
        }
    }

    /**
     * Observes [ParcelAudioState] metadata updates. When a set is active and auto-announce is
     * enabled, broadcasts new non-duplicate track titles obeying the configured cooldown floor
     * (>= 15s) and RLVa chat restrictions.
     */
    fun onParcelAudioStateChanged(audioState: ParcelAudioState) {
        val cleanTrack = audioState.musicMeta.nowPlaying?.trim()?.takeIf { it.isNotEmpty() }
        val cleanStation = audioState.musicMeta.station?.trim()?.takeIf { it.isNotEmpty() }
        val cleanUrl = audioState.activeMusicUrl?.trim()?.takeIf { it.isNotEmpty() }

        var pendingBroadcast: Pair<String, Int>? = null
        val now = clockMs()

        synchronized(lock) {
            if (activeAccountKey.isEmpty()) return
            val prev = _state.value
            val updated = prev.copy(
                currentTrackTitle = cleanTrack,
                currentStation = cleanStation,
                activeStreamUrl = cleanUrl,
            )
            val cfg = updated.config
            val cooldownMs = cfg.cooldownSeconds.coerceAtLeast(PerformanceDeckConfig.MIN_COOLDOWN_SECONDS) * 1000L
            val withinCooldown = updated.lastAnnouncedAtMs != null && (now - updated.lastAnnouncedAtMs) < cooldownMs
            val isDuplicate = cleanTrack != null && cleanTrack == updated.lastAnnouncedTrack

            if (updated.isSetActive &&
                cfg.autoAnnounceEnabled &&
                cleanTrack != null &&
                !isDuplicate &&
                !withinCooldown
            ) {
                if (canSendChat(cfg.announceChannel)) {
                    val formatted = formatTrackAnnouncement(
                        template = cfg.trackTemplate,
                        track = cleanTrack,
                        station = cleanStation,
                        parcelName = parcelNameProvider(),
                        regionName = regionNameProvider(),
                        hideLocation = hideLocationProvider(),
                        defaultTemplate = stringResolver.defaultTrackTemplate(),
                    )
                    if (formatted.isNotBlank()) {
                        pendingBroadcast = formatted to cfg.announceChannel
                        _state.value = updated.copy(
                            lastAnnouncedTrack = cleanTrack,
                            lastAnnouncedAtMs = now,
                        )
                    } else {
                        _state.value = updated
                    }
                } else {
                    _state.value = updated.copy(lastFeedback = PerformanceDeckFeedback.RlvaPublicChatBlocked)
                }
            } else {
                _state.value = updated
            }
        }

        pendingBroadcast?.let { (message, channel) ->
            val sent = sendChatAction(message, channel)
            if (!sent) {
                synchronized(lock) {
                    _state.value = _state.value.copy(lastFeedback = PerformanceDeckFeedback.NotConnected)
                }
            }
        }
        publishNotificationSummaryIfChanged()
    }

    /** Manually announces the currently playing track once via [ViewerSession.sendChat]. */
    fun announceCurrentTrackNow(): Boolean {
        val now = clockMs()
        val message: String
        val channel: Int
        val track: String
        synchronized(lock) {
            val cur = _state.value
            val cleanTrack = cur.currentTrackTitle?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanTrack == null) {
                _state.value = cur.copy(lastFeedback = PerformanceDeckFeedback.NoTrackToAnnounce)
                return false
            }
            channel = cur.config.announceChannel
            if (!canSendChat(channel)) {
                _state.value = cur.copy(lastFeedback = PerformanceDeckFeedback.RlvaPublicChatBlocked)
                return false
            }
            track = cleanTrack
            message = formatTrackAnnouncement(
                template = cur.config.trackTemplate,
                track = cleanTrack,
                station = cur.currentStation,
                parcelName = parcelNameProvider(),
                regionName = regionNameProvider(),
                hideLocation = hideLocationProvider(),
                defaultTemplate = stringResolver.defaultTrackTemplate(),
            )
        }
        if (message.isBlank()) return false
        val sent = sendChatAction(message, channel)
        synchronized(lock) {
            _state.value = if (sent) {
                _state.value.copy(
                    lastAnnouncedTrack = track,
                    lastAnnouncedAtMs = now,
                    lastFeedback = PerformanceDeckFeedback.TrackAnnounced,
                )
            } else {
                _state.value.copy(lastFeedback = PerformanceDeckFeedback.NotConnected)
            }
        }
        return sent
    }

    /** Sends a formatted thank-you shoutout for [noticeId] via [ViewerSession.sendChat]. */
    fun thankSupporter(noticeId: Long): Boolean {
        val supporter: LiveSetSupporterEntry
        val message: String
        val channel: Int
        synchronized(lock) {
            val cur = _state.value
            supporter = cur.supporters.firstOrNull { it.noticeId == noticeId } ?: return false
            channel = cur.config.announceChannel
            if (!canSendChat(channel)) {
                _state.value = cur.copy(lastFeedback = PerformanceDeckFeedback.RlvaPublicChatBlocked)
                return false
            }
            message = formatThankYouMessage(
                template = cur.config.thankYouTemplate,
                supporterName = supporter.supporterName,
                amount = supporter.amount,
                parcelName = parcelNameProvider(),
                regionName = regionNameProvider(),
                hideLocation = hideLocationProvider(),
                defaultTemplate = stringResolver.defaultThankYouTemplate(),
                residentFallback = stringResolver.residentFallback(),
                locale = stringResolver.activeLocale(),
            )
        }
        if (message.isBlank()) return false
        val sent = sendChatAction(message, channel)
        synchronized(lock) {
            _state.value = if (sent) {
                _state.value.copy(
                    supporters = _state.value.supporters.map { entry ->
                        if (entry.noticeId == noticeId) entry.copy(thanked = true) else entry
                    },
                    lastFeedback = PerformanceDeckFeedback.SupporterThanked(supporter.supporterName),
                )
            } else {
                _state.value.copy(lastFeedback = PerformanceDeckFeedback.NotConnected)
            }
        }
        return sent
    }

    /** Sends a configured host cue macro via [ViewerSession.sendChat]. */
    fun triggerCueMacro(cueId: String): Boolean {
        val cue: HostCueMacro
        val channel: Int
        val formatted: String
        val resolvedLabel: String
        synchronized(lock) {
            val cur = _state.value
            cue = cur.config.cueMacros.firstOrNull { it.id == cueId } ?: return false
            channel = cur.config.announceChannel
            if (!canSendChat(channel)) {
                _state.value = cur.copy(lastFeedback = PerformanceDeckFeedback.RlvaPublicChatBlocked)
                return false
            }
            val rawMessage = cue.message.takeIf { it.isNotBlank() }
                ?: cue.preset?.let(stringResolver::defaultCueMessage).orEmpty()
            resolvedLabel = cue.label.takeIf { it.isNotBlank() }
                ?: cue.preset?.let(stringResolver::defaultCueLabel).orEmpty()
            formatted = formatCueMessage(
                message = rawMessage,
                track = cur.currentTrackTitle,
                station = cur.currentStation,
                parcelName = parcelNameProvider(),
                regionName = regionNameProvider(),
                hideLocation = hideLocationProvider(),
            )
        }
        if (formatted.isBlank()) return false
        val sent = sendChatAction(formatted, channel)
        synchronized(lock) {
            _state.value = if (sent) {
                _state.value.copy(
                    lastFeedback = PerformanceDeckFeedback.CueSent(
                        label = resolvedLabel,
                        preset = if (cue.usesDefaultLabel) cue.preset else null,
                    ),
                )
            } else {
                _state.value.copy(lastFeedback = PerformanceDeckFeedback.NotConnected)
            }
        }
        return sent
    }

    /**
     * Observes [ViewerSession.paymentNotices] alongside [LindenLedgerController].
     * Counts incoming resident tips (`INCOMING` + `RECEIVED` + `isResident` + `amount > 0`) that
     * arrive while a live set is active.
     */
    fun onSessionPaymentNoticesChanged(accountKey: String, notices: List<PaymentNotice>) {
        val normalized = accountKey.trim()
        var tipsUpdated = false
        synchronized(lock) {
            if (normalized.isNotEmpty() && activeAccountKey.isNotEmpty() && activeAccountKey != normalized) {
                return
            }
            if (notices.isEmpty()) {
                latestSessionNoticeIds = emptySet()
                seenNoticeIdsBeforeOrDuringSet.clear()
                return
            }
            latestSessionNoticeIds = notices.mapTo(HashSet(notices.size)) { it.id }
            val cur = _state.value
            if (!cur.isSetActive) {
                return
            }
            val newlyReceivedTips = ArrayList<LiveSetSupporterEntry>()
            for (notice in notices) {
                if (!seenNoticeIdsBeforeOrDuringSet.add(notice.id)) continue
                if (isQualifyingLiveSetTip(notice)) {
                    val supporterName = notice.targetName.trim()
                    val _ = newlyReceivedTips.add(
                        LiveSetSupporterEntry(
                            noticeId = notice.id,
                            supporterName = supporterName,
                            amount = notice.amount,
                            timestampMs = notice.timestampMs,
                        ),
                    )
                }
            }
            if (newlyReceivedTips.isNotEmpty()) {
                val addedAmount = newlyReceivedTips.sumOf { it.amount }
                val merged = (newlyReceivedTips.sortedByDescending { it.timestampMs } + cur.supporters)
                    .take(MAX_SUPPORTER_ENTRIES)
                _state.value = cur.copy(
                    totalTipsLinden = cur.totalTipsLinden + addedAmount,
                    tipCount = cur.tipCount + newlyReceivedTips.size,
                    supporters = merged,
                )
                tipsUpdated = true
            }
        }
        if (tipsUpdated) {
            publishNotificationSummaryIfChanged()
        }
    }

    fun selectBookmark(bookmarkId: String?) {
        synchronized(lock) {
            _state.value = _state.value.copy(selectedBookmarkId = bookmarkId)
        }
    }

    /** Plays [bookmark] locally via [ParcelAudioPlayer] without modifying the parcel stream. */
    fun playBookmarkLocally(bookmark: StreamBookmark): Boolean {
        val cleanUrl = bookmark.url.trim()
        if (!isValidParcelStreamUrl(cleanUrl)) {
            synchronized(lock) {
                _state.value = _state.value.copy(lastFeedback = PerformanceDeckFeedback.InvalidStreamUrl)
            }
            return false
        }
        synchronized(lock) {
            _state.value = _state.value.copy(selectedBookmarkId = bookmark.id)
        }
        playBookmarkLocallyAction(bookmark)
        return true
    }

    /**
     * Validates [bookmark]'s URL and pushes it to the active parcel via
     * `ViewerSession.updateParcelProperties` with `ParcelUpdateFlags.MUSIC_URL` when authorized.
     */
    fun pushBookmarkToParcel(bookmark: StreamBookmark): Boolean {
        val cleanUrl = bookmark.url.trim()
        if (!isValidParcelStreamUrl(cleanUrl)) {
            synchronized(lock) {
                _state.value = _state.value.copy(lastFeedback = PerformanceDeckFeedback.InvalidStreamUrl)
            }
            return false
        }
        if (!canManageParcel()) {
            synchronized(lock) {
                _state.value = _state.value.copy(lastFeedback = PerformanceDeckFeedback.ParcelNotAuthorized)
            }
            return false
        }
        val pushed = pushParcelMusicUrlAction(cleanUrl)
        synchronized(lock) {
            _state.value = _state.value.copy(
                selectedBookmarkId = bookmark.id,
                lastFeedback = if (pushed) {
                    PerformanceDeckFeedback.ParcelStreamPushed(bookmark.label)
                } else {
                    PerformanceDeckFeedback.ParcelPushFailed
                },
            )
        }
        return pushed
    }

    /**
     * Returns structured live-set state for [ViewerService]'s foreground notification, or `null`
     * when no set is active or the user disabled notification status.
     * Respects Privacy Shield (`hideLocation`) by never including parcel or region names.
     */
    fun currentNotificationState(): LiveSetNotificationState? {
        val snapshot = synchronized(lock) { _state.value }
        return buildLiveSetNotificationState(snapshot)
    }

    private fun publishNotificationSummaryIfChanged() {
        val nextState = currentNotificationState()
        val changed = synchronized(lock) {
            if (nextState == lastPublishedNotificationState) {
                false
            } else {
                lastPublishedNotificationState = nextState
                true
            }
        }
        if (changed) {
            onLiveSetNotificationChanged(nextState)
        }
    }

    companion object {
        const val MAX_SUPPORTER_ENTRIES: Int = 100

        /** True when [url] passes both [StreamUrlResolver.isPlayableHttpUrl] and [ParcelMediaHttpGuard]. */
        fun isValidParcelStreamUrl(url: String): Boolean {
            val clean = url.trim()
            return StreamUrlResolver.isPlayableHttpUrl(clean) &&
                ParcelMediaHttpGuard.isAllowedParcelMediaUrl(clean)
        }

        /** True when [notice] is an incoming received resident tip with a positive L$ amount. */
        fun isQualifyingLiveSetTip(notice: PaymentNotice): Boolean = notice.direction == PaymentDirection.INCOMING &&
            notice.status == PaymentStatus.RECEIVED &&
            notice.isResident &&
            notice.amount > 0

        fun formatTrackAnnouncement(
            template: String,
            track: String,
            station: String?,
            parcelName: String?,
            regionName: String?,
            hideLocation: Boolean,
            defaultTemplate: String = PerformanceDeckConfig.LEGACY_DEFAULT_TRACK_TEMPLATE,
        ): String {
            val safeTrack = track.trim()
            if (safeTrack.isEmpty()) return ""
            val safeStation = station?.trim().orEmpty()
            val safeParcel = if (hideLocation) "" else parcelName?.trim().orEmpty()
            val safeRegion = if (hideLocation) "" else regionName?.trim().orEmpty()
            var rendered = template.trim().ifEmpty {
                defaultTemplate.trim().ifEmpty { PerformanceDeckConfig.LEGACY_DEFAULT_TRACK_TEMPLATE }
            }
            rendered = rendered.replace("{track}", safeTrack)
            rendered = if (safeStation.isNotEmpty()) {
                rendered.replace("{station}", safeStation)
            } else {
                rendered
                    .replace(" — {station}", "")
                    .replace(" - {station}", "")
                    .replace(" on {station}", "")
                    .replace("{station}", "")
            }
            rendered = rendered.replace("{parcel}", safeParcel)
            rendered = rendered.replace("{region}", safeRegion)
            return rendered.replace(Regex("\\s{2,}"), " ").trim()
        }

        fun formatThankYouMessage(
            template: String,
            supporterName: String,
            amount: Int,
            parcelName: String?,
            regionName: String?,
            hideLocation: Boolean,
            defaultTemplate: String = PerformanceDeckConfig.LEGACY_DEFAULT_THANK_YOU_TEMPLATE,
            residentFallback: String = ViewerHostStringKey.PERFORMANCE_DECK_RESIDENT_FALLBACK.fallbackText,
            locale: Locale = LocaleFormatters.defaultLocale(),
        ): String {
            val safeFallback = residentFallback.trim()
                .ifEmpty { ViewerHostStringKey.PERFORMANCE_DECK_RESIDENT_FALLBACK.fallbackText }
            val safeSupporter = supporterName.trim().ifEmpty { safeFallback }
            val safeParcel = if (hideLocation) "" else parcelName?.trim().orEmpty()
            val safeRegion = if (hideLocation) "" else regionName?.trim().orEmpty()
            val formattedAmount = LocaleFormatters.formatInteger(amount, locale = locale)
            var rendered = template.trim().ifEmpty {
                defaultTemplate.trim().ifEmpty { PerformanceDeckConfig.LEGACY_DEFAULT_THANK_YOU_TEMPLATE }
            }
            rendered = rendered
                .replace("{supporter}", safeSupporter)
                .replace("{amount}", formattedAmount)
                .replace("{parcel}", safeParcel)
                .replace("{region}", safeRegion)
            return rendered.replace(Regex("\\s{2,}"), " ").trim()
        }

        fun formatCueMessage(
            message: String,
            track: String?,
            station: String?,
            parcelName: String?,
            regionName: String?,
            hideLocation: Boolean,
        ): String {
            val safeParcel = if (hideLocation) "" else parcelName?.trim().orEmpty()
            val safeRegion = if (hideLocation) "" else regionName?.trim().orEmpty()
            return message.trim()
                .replace("{track}", track?.trim().orEmpty())
                .replace("{station}", station?.trim().orEmpty())
                .replace("{parcel}", safeParcel)
                .replace("{region}", safeRegion)
                .replace(Regex("\\s{2,}"), " ")
                .trim()
        }

        fun buildLiveSetNotificationState(state: PerformanceDeckUiState): LiveSetNotificationState? {
            if (!state.isSetActive || !state.config.showNotificationSummary) return null
            return LiveSetNotificationState(
                active = true,
                totalTipsLinden = state.totalTipsLinden.coerceAtLeast(0),
                tipCount = state.tipCount.coerceAtLeast(0),
                trackTitle = state.currentTrackTitle?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
    }
}
