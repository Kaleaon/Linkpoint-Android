package app.linkpoint.viewer.audio

import android.content.Context
import app.linkpoint.core.chat.ChatDigestBullet
import app.linkpoint.core.chat.ChatDigestResult
import app.linkpoint.viewer.AlertPriority
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.PrivacyShieldRedactedSpokenStrings
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Localized copy for [CommuteBriefingController] so pure JVM tests stay deterministic without Context. */
data class CommuteBriefingStrings(
    val title: String = "Spoken Briefing",
    val readingGroupDigest: String = "Reading unread group digest",
    val readingPrivateImDigest: String = "Reading unread IM digest",
    val readingLocalChatDigest: String = "Reading unread local chat digest",
    val readingRedactedDigest: String = "Privacy Shield active · Redacted briefing",
    val pausedSubtitle: String = "Briefing paused",
    val noUpdatesAnnouncement: String = "You are all caught up. No unread chat summaries right now.",
    val privacyHiddenAnnouncement: String = "Privacy Shield is active. Private messages are hidden.",
    val redactedSpokenStrings: PrivacyShieldRedactedSpokenStrings = PrivacyShieldRedactedSpokenStrings(),
    val redactedResidentName: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
    val redactedSummaryNotice: String = DEFAULT_REDACTED_SUMMARY_NOTICE,
) {
    companion object {
        const val DEFAULT_REDACTED_SUMMARY_NOTICE: String =
            "Unread chat summary hidden while resident names are restricted"

        fun fromContext(context: Context): CommuteBriefingStrings {
            val localized = LocalizedContextProvider.wrap(context)
            return CommuteBriefingStrings(
                title = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.AUTO_MEDIA_COMMUTE_BRIEFING)),
                readingGroupDigest = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_READING_GROUP)),
                readingPrivateImDigest = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_READING_IM)),
                readingLocalChatDigest = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_READING_LOCAL)),
                readingRedactedDigest = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_READING_REDACTED)),
                pausedSubtitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_PAUSED)),
                noUpdatesAnnouncement = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_NO_UPDATES)),
                privacyHiddenAnnouncement = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.AUTO_MEDIA_COMMUTE_BRIEFING_PRIVACY_HIDDEN)),
                redactedSpokenStrings = PrivacyShieldRedactedSpokenStrings.fromContext(context),
                redactedResidentName = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.CHAT_AI_RESIDENT_FALLBACK)),
            )
        }
    }
}

/** Observable state of the Android Auto spoken catch-up briefing queue. */
data class CommuteBriefingState(
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val activeSubtitle: String? = null,
    val currentIndex: Int = 0,
    val totalItems: Int = 0,
)

/** Single prepared spoken segment inside a commute briefing queue. */
data class CommuteBriefingEntry(
    val threadKey: String,
    val channel: SpokenReadoutChannel,
    val spokenText: String,
    val nowPlayingSubtitle: String,
    val preRedacted: Boolean = false,
)

/**
 * Pure-Kotlin briefing playback coordinator bridging [ChatIntelligenceController] catch-up digests
 * to [SpokenReadoutCoordinator] for hands-free Android Auto playback.
 *
 * - Runs on `TransientFocusLane.SPOKEN_READOUT` so active parcel radio ducks cleanly and resumes
 *   normal volume when paused, stopped, or finished.
 * - Enforces [PrivacyShieldPolicy.redactSpokenReadout] (suppressing private IM content completely
 *   and speaking only redacted category announcements) and omits region hints whenever
 *   [isHideLocationActive] is true.
 * - Supports play, pause, resume, and stop without disturbing underlying radio playback.
 */
class CommuteBriefingController(
    private val digestStatesProvider: () -> Map<String, ChatDigestUiState>,
    private val spokenReadout: SpokenReadoutCoordinator,
    private val isPrivacyShieldActive: () -> Boolean = { false },
    private val isHideLocationActive: () -> Boolean = { false },
    private val stringsProvider: () -> CommuteBriefingStrings = { CommuteBriefingStrings() },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val sessionEpochProvider: () -> Long = { 0L },
    private val isHideNamesActive: () -> Boolean = { false },
) {
    private val lock = Any()
    private val entries = ArrayList<CommuteBriefingEntry>()
    private var currentIndex: Int = 0
    private var isPaused: Boolean = false
    private var isActive: Boolean = false
    private var isPlaying: Boolean = false
    private var generation: Long = 0L
    private var queueSessionEpoch: Long = Long.MIN_VALUE
    private var queueHideNames: Boolean = false

    private val _state = MutableStateFlow(CommuteBriefingState())
    val state: StateFlow<CommuteBriefingState> = _state.asStateFlow()

    /** Count of currently available digests ready to be spoken (respecting Privacy Shield). */
    fun availableDigestCount(): Int {
        val privacyActive = isPrivacyShieldActive()
        val ready = digestStatesProvider().entries.mapNotNull { (key, uiState) ->
            (uiState as? ChatDigestUiState.Ready)?.let { key to it.digest }
        }
        if (!privacyActive) return ready.size
        return ready.count { (threadKey, _) ->
            channelForThreadKey(threadKey) != SpokenReadoutChannel.PRIVATE_IM
        }
    }

    /**
     * Starts a fresh spoken briefing from [ChatIntelligenceController] digests, or resumes from
     * the paused segment if a briefing is currently paused.
     */
    fun startOrResume(): Boolean {
        val toSpeak: CommuteBriefingEntry
        val capturedGeneration: Long
        synchronized(lock) {
            val currentEpoch = sessionEpochProvider()
            val currentHideNames = isHideNamesActive()
            if (isActive &&
                isPaused &&
                currentIndex in entries.indices &&
                queueSessionEpoch == currentEpoch &&
                queueHideNames == currentHideNames
            ) {
                isPaused = false
                isPlaying = true
                generation += 1L
                capturedGeneration = generation
                toSpeak = entries[currentIndex]
                publishStateLocked(activeSubtitle = toSpeak.nowPlayingSubtitle)
            } else {
                val built = buildBriefingQueue(
                    digestStates = digestStatesProvider(),
                    privacyShieldActive = isPrivacyShieldActive(),
                    hideLocation = isHideLocationActive(),
                    strings = stringsProvider(),
                    hideNames = currentHideNames,
                )
                entries.clear()
                entries.addAll(built)
                queueSessionEpoch = currentEpoch
                queueHideNames = currentHideNames
                currentIndex = 0
                if (entries.isEmpty()) {
                    isActive = false
                    isPlaying = false
                    isPaused = false
                    publishStateLocked(activeSubtitle = null)
                    return false
                }
                isActive = true
                isPlaying = true
                isPaused = false
                generation += 1L
                capturedGeneration = generation
                toSpeak = entries[0]
                publishStateLocked(activeSubtitle = toSpeak.nowPlayingSubtitle)
            }
        }
        spokenReadout.stopBriefingUtterances()
        return speakEntry(toSpeak, capturedGeneration)
    }

    /** Pauses active briefing playback and releases spoken readout focus so radio un-ducks. */
    fun pause() {
        val shouldStop: Boolean
        synchronized(lock) {
            if (!isActive || isPaused) return
            isPaused = true
            isPlaying = false
            generation += 1L
            shouldStop = true
            publishStateLocked(activeSubtitle = stringsProvider().pausedSubtitle)
        }
        if (shouldStop) {
            spokenReadout.stopBriefingUtterances()
        }
    }

    /** Stops the briefing, clears the queue, and releases spoken readout focus. */
    fun stop() {
        val shouldStop: Boolean
        synchronized(lock) {
            shouldStop = isActive || isPlaying || isPaused
            isActive = false
            isPlaying = false
            isPaused = false
            entries.clear()
            currentIndex = 0
            generation += 1L
            publishStateLocked(activeSubtitle = null)
        }
        if (shouldStop) {
            spokenReadout.stopBriefingUtterances()
        }
    }

    private fun speakEntry(entry: CommuteBriefingEntry, expectedGeneration: Long): Boolean {
        val accepted = spokenReadout.enqueueBriefingItem(
            SpokenReadoutItem(
                channel = entry.channel,
                priority = AlertPriority.HIGH,
                rawText = entry.spokenText,
                respectDoNotDisturb = false,
                enqueuedAtMs = clockMs(),
                isExplicitBriefing = true,
                preRedacted = entry.preRedacted,
                onCompleted = { onEntryCompleted(expectedGeneration) },
                onInterrupted = { onEntryInterrupted(expectedGeneration) },
            ),
        )
        if (!accepted) {
            synchronized(lock) {
                if (generation == expectedGeneration) {
                    isActive = false
                    isPlaying = false
                    isPaused = false
                    entries.clear()
                    currentIndex = 0
                    publishStateLocked(activeSubtitle = null)
                }
            }
        }
        return accepted
    }

    private fun onEntryCompleted(expectedGeneration: Long) {
        val nextEntry: CommuteBriefingEntry?
        synchronized(lock) {
            if (generation != expectedGeneration || !isActive || isPaused) return
            if (sessionEpochProvider() != queueSessionEpoch) {
                isActive = false
                isPlaying = false
                isPaused = false
                entries.clear()
                currentIndex = 0
                generation += 1L
                publishStateLocked(activeSubtitle = null)
                return
            }
            currentIndex += 1
            if (currentIndex in entries.indices) {
                nextEntry = entries[currentIndex]
                publishStateLocked(activeSubtitle = nextEntry.nowPlayingSubtitle)
            } else {
                nextEntry = null
                isActive = false
                isPlaying = false
                isPaused = false
                entries.clear()
                currentIndex = 0
                publishStateLocked(activeSubtitle = null)
            }
        }
        if (nextEntry != null) {
            val _ = speakEntry(nextEntry, expectedGeneration)
        }
    }

    private fun onEntryInterrupted(expectedGeneration: Long) {
        synchronized(lock) {
            if (generation != expectedGeneration || !isActive || isPaused) return
            if (sessionEpochProvider() != queueSessionEpoch) {
                isActive = false
                isPlaying = false
                isPaused = false
                entries.clear()
                currentIndex = 0
                generation += 1L
                publishStateLocked(activeSubtitle = null)
                return
            }
            isPaused = true
            isPlaying = false
            publishStateLocked(activeSubtitle = stringsProvider().pausedSubtitle)
        }
    }

    private fun publishStateLocked(activeSubtitle: String?) {
        _state.value = CommuteBriefingState(
            isActive = isActive,
            isPlaying = isPlaying,
            isPaused = isPaused,
            activeSubtitle = activeSubtitle,
            currentIndex = currentIndex,
            totalItems = entries.size,
        )
    }

    companion object {
        const val MAX_BRIEFING_THREADS: Int = 6
        const val MAX_BULLETS_PER_THREAD: Int = 2

        fun channelForThreadKey(threadKey: String): SpokenReadoutChannel = when {
            threadKey.startsWith("im_") || threadKey.startsWith("conference_") -> SpokenReadoutChannel.PRIVATE_IM
            threadKey.startsWith("group_") -> SpokenReadoutChannel.GROUP_CHAT
            threadKey == ChatIntelligenceController.localThreadKey() -> SpokenReadoutChannel.LOCAL_CHAT
            else -> SpokenReadoutChannel.LOCAL_CHAT
        }

        fun buildBriefingQueue(
            digestStates: Map<String, ChatDigestUiState>,
            privacyShieldActive: Boolean,
            hideLocation: Boolean,
            strings: CommuteBriefingStrings = CommuteBriefingStrings(),
            hideNames: Boolean = false,
        ): List<CommuteBriefingEntry> {
            val readyDigests = digestStates.entries
                .mapNotNull { (threadKey, uiState) ->
                    (uiState as? ChatDigestUiState.Ready)?.let { threadKey to it.digest }
                }
                .take(MAX_BRIEFING_THREADS)

            val built = ArrayList<CommuteBriefingEntry>()
            var suppressedPrivateCount = 0

            for ((threadKey, digest) in readyDigests) {
                val channel = channelForThreadKey(threadKey)
                if (privacyShieldActive) {
                    val redacted = PrivacyShieldPolicy.redactSpokenReadout(
                        channel = channel,
                        soundEffect = null,
                        privacyShieldActive = true,
                        redactedLocalMessage = strings.redactedSpokenStrings.localMessage,
                        redactedGroupMessage = strings.redactedSpokenStrings.groupMessage,
                        redactedRadarMessage = strings.redactedSpokenStrings.radarMessage,
                        redactedDialogMessage = strings.redactedSpokenStrings.dialogMessage,
                    )
                    if (redacted == null) {
                        suppressedPrivateCount += 1
                        continue
                    }
                    built += CommuteBriefingEntry(
                        threadKey = threadKey,
                        channel = channel,
                        spokenText = redacted,
                        nowPlayingSubtitle = strings.readingRedactedDigest,
                        preRedacted = true,
                    )
                } else {
                    val spoken = formatDigestForSpeech(
                        digest = digest,
                        hideLocation = hideLocation,
                        hideNames = hideNames,
                        redactedResidentName = strings.redactedResidentName,
                        redactedSummaryNotice = strings.redactedSummaryNotice,
                    )
                    if (spoken.isBlank()) continue
                    val subtitle = when (channel) {
                        SpokenReadoutChannel.GROUP_CHAT -> strings.readingGroupDigest
                        SpokenReadoutChannel.PRIVATE_IM -> strings.readingPrivateImDigest
                        else -> strings.readingLocalChatDigest
                    }
                    built += CommuteBriefingEntry(
                        threadKey = threadKey,
                        channel = channel,
                        spokenText = spoken,
                        nowPlayingSubtitle = subtitle,
                    )
                }
            }

            if (built.isEmpty()) {
                val fallbackText = if (privacyShieldActive && suppressedPrivateCount > 0) {
                    strings.privacyHiddenAnnouncement
                } else if (privacyShieldActive) {
                    PrivacyShieldPolicy.redactSpokenReadout(
                        channel = SpokenReadoutChannel.LOCAL_CHAT,
                        soundEffect = null,
                        privacyShieldActive = true,
                        redactedLocalMessage = strings.privacyHiddenAnnouncement,
                        redactedGroupMessage = strings.redactedSpokenStrings.groupMessage,
                        redactedRadarMessage = strings.redactedSpokenStrings.radarMessage,
                        redactedDialogMessage = strings.redactedSpokenStrings.dialogMessage,
                    ) ?: strings.privacyHiddenAnnouncement
                } else {
                    strings.noUpdatesAnnouncement
                }
                built += CommuteBriefingEntry(
                    threadKey = "briefing_empty",
                    channel = SpokenReadoutChannel.LOCAL_CHAT,
                    spokenText = fallbackText,
                    nowPlayingSubtitle = if (privacyShieldActive) {
                        strings.readingRedactedDigest
                    } else {
                        strings.title
                    },
                    preRedacted = privacyShieldActive,
                )
            }

            return built
        }

        fun formatDigestForSpeech(
            digest: ChatDigestResult,
            hideLocation: Boolean,
            hideNames: Boolean = false,
            redactedResidentName: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME,
            redactedSummaryNotice: String = CommuteBriefingStrings.DEFAULT_REDACTED_SUMMARY_NOTICE,
        ): String {
            val cleanResident = redactedResidentName.trim().ifEmpty {
                PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME
            }
            val cleanNotice = redactedSummaryNotice.trim().ifEmpty {
                CommuteBriefingStrings.DEFAULT_REDACTED_SUMMARY_NOTICE
            }
            return digest.bullets
                .take(MAX_BULLETS_PER_THREAD)
                .mapNotNull { bullet ->
                    formatBullet(
                        bullet = bullet,
                        hideLocation = hideLocation,
                        hideNames = hideNames,
                        redactedResidentName = cleanResident,
                        redactedSummaryNotice = cleanNotice,
                    )
                }
                .let { formatted -> if (hideNames) formatted.distinct() else formatted }
                .joinToString(". ")
        }

        private fun formatBullet(
            bullet: ChatDigestBullet,
            hideLocation: Boolean,
            hideNames: Boolean,
            redactedResidentName: String,
            redactedSummaryNotice: String,
        ): String? {
            fun resolveSender(rawSender: String?): String? {
                val trimmed = rawSender?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                return if (hideNames) redactedResidentName else trimmed
            }

            return when (bullet) {
                is ChatDigestBullet.Mention -> {
                    val sender = resolveSender(bullet.senderName)
                    val snippet = bullet.snippet.trim()
                    if (snippet.isEmpty()) {
                        null
                    } else if (sender != null) {
                        "$sender mentioned you: $snippet"
                    } else {
                        snippet
                    }
                }

                is ChatDigestBullet.TeleportWithRegion -> {
                    val sender = resolveSender(bullet.senderName)
                    val region = if (hideLocation) null else bullet.regionHint.trim().takeIf { it.isNotEmpty() }
                    when {
                        sender != null && region != null -> "$sender shared a teleport to $region"
                        sender != null -> "$sender shared a teleport link"
                        region != null -> "Teleport link shared to $region"
                        else -> "Teleport link shared"
                    }
                }

                is ChatDigestBullet.Teleport -> {
                    val sender = resolveSender(bullet.senderName)
                    if (sender != null) "$sender shared a teleport link" else "Teleport link shared"
                }

                is ChatDigestBullet.Question -> {
                    val sender = resolveSender(bullet.senderName)
                    val snippet = bullet.snippet.trim()
                    if (snippet.isEmpty()) {
                        null
                    } else if (sender != null) {
                        "$sender asked: $snippet"
                    } else {
                        snippet
                    }
                }

                is ChatDigestBullet.SpeakerTurn -> {
                    val sender = resolveSender(bullet.senderName)
                    val snippet = bullet.snippet.trim()
                    if (snippet.isEmpty()) {
                        null
                    } else if (sender != null) {
                        "$sender: $snippet"
                    } else {
                        snippet
                    }
                }

                is ChatDigestBullet.RawText -> {
                    val trimmed = bullet.text.trim()
                    if (trimmed.isEmpty()) {
                        null
                    } else if (hideNames) {
                        redactedSummaryNotice
                    } else {
                        trimmed
                    }
                }
            }
        }
    }
}
