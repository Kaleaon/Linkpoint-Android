package app.linkpoint.viewer.audio

import android.media.AudioManager
import app.linkpoint.core.chat.ChatDigestBullet
import app.linkpoint.core.chat.ChatDigestResult
import app.linkpoint.core.chat.ChatDigestTier
import app.linkpoint.viewer.chat.ChatDigestUiState
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.notifications.DirectReplyRequest
import app.linkpoint.viewer.notifications.DirectReplyTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID

class CommuteBriefingControllerTest {

    private data class SpokenRecord(
        val utteranceId: String,
        val text: String,
        val volume: Float,
        val onDone: (String) -> Unit,
        val onError: (String, Int) -> Unit,
    )

    private class FakeTtsEngine(
        var initStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.READY,
    ) : SpokenReadoutTtsEngine {
        val spoken = mutableListOf<SpokenRecord>()
        var stopCount = 0

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            onReady(initStatus)
        }

        override fun refreshLocale(locale: Locale?): SpokenReadoutEngineStatus? = null

        override fun isLanguageAvailable(localeTag: String): Boolean = true

        override fun speak(
            utteranceId: String,
            text: String,
            localeTag: String?,
            volume: Float,
            speechRate: Float,
            onDone: (String) -> Unit,
            onError: (String, Int) -> Unit,
        ): Boolean {
            spoken += SpokenRecord(
                utteranceId = utteranceId,
                text = text,
                volume = volume,
                onDone = onDone,
                onError = onError,
            )
            return true
        }

        fun completeLatest() {
            val latest = spoken.lastOrNull() ?: return
            latest.onDone(latest.utteranceId)
        }

        override fun stop() {
            stopCount++
        }

        override fun shutdown() = Unit
    }

    private class FakeFocusBridge(
        var nextSpokenResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
        var onRequestSpoken: (() -> Unit)? = null,
    ) : AppAudioFocusCoordinator.FocusBridge {
        var spokenRequestCount = 0
        var spokenAbandonCount = 0

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus(token: Long) = Unit

        override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            spokenRequestCount++
            onRequestSpoken?.invoke()
            return nextSpokenResult
        }

        override fun abandonSpokenReadoutFocus(token: Long) {
            spokenAbandonCount++
        }

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonMediaFocus(token: Long) = Unit
    }

    private class FakePolicyBridge(
        var mode: Int = AudioManager.MODE_NORMAL,
        var ringer: Int = AudioManager.RINGER_MODE_NORMAL,
        var interruptionFilter: Int = android.app.NotificationManager.INTERRUPTION_FILTER_ALL,
        var soundEffects: Boolean = true,
    ) : SystemAudioPolicyGate.PolicyBridge {
        override fun getAudioMode(): Int = mode
        override fun getRingerMode(): Int = ringer
        override fun getCurrentInterruptionFilter(): Int = interruptionFilter
        override fun isSoundEffectsEnabled(): Boolean = soundEffects
    }

    private data class BriefingEnv(
        val controller: CommuteBriefingController,
        val spokenReadout: SpokenReadoutCoordinator,
        val tts: FakeTtsEngine,
        val focus: AppAudioFocusCoordinator,
        val focusBridge: FakeFocusBridge,
    )

    private fun createFullEnvironment(
        digests: Map<String, ChatDigestUiState>,
        digestStatesProvider: () -> Map<String, ChatDigestUiState> = { digests },
        privacyShieldActive: () -> Boolean = { false },
        hideLocationActive: () -> Boolean = { false },
        hideNamesActive: () -> Boolean = { false },
        stringsProvider: () -> CommuteBriefingStrings = { CommuteBriefingStrings() },
        masterMuted: () -> Boolean = { false },
        tts: FakeTtsEngine = FakeTtsEngine(),
        focusBridge: FakeFocusBridge = FakeFocusBridge(),
        policyGate: SystemAudioPolicyGate? = null,
        sessionEpochProvider: () -> Long = { 0L },
    ): BriefingEnv {
        val focusCoordinator = AppAudioFocusCoordinator(focusBridge)
        val spokenReadout = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = focusCoordinator,
            // Even when automatic spoken readout is disabled, explicit commute briefings play.
            settingsProvider = {
                AudioSettings(
                    masterMuted = masterMuted(),
                    spokenReadoutEnabled = false,
                    spokenReadoutHeadsetOnly = true,
                )
            },
            policyGate = policyGate,
            isPrivacyShieldActive = privacyShieldActive,
            isHeadsetConnected = { false },
        )
        val controller = CommuteBriefingController(
            digestStatesProvider = digestStatesProvider,
            spokenReadout = spokenReadout,
            isPrivacyShieldActive = privacyShieldActive,
            isHideLocationActive = hideLocationActive,
            stringsProvider = stringsProvider,
            sessionEpochProvider = sessionEpochProvider,
            isHideNamesActive = hideNamesActive,
        )
        return BriefingEnv(
            controller = controller,
            spokenReadout = spokenReadout,
            tts = tts,
            focus = focusCoordinator,
            focusBridge = focusBridge,
        )
    }

    private fun createEnvironment(
        digests: Map<String, ChatDigestUiState>,
        privacyShieldActive: () -> Boolean = { false },
        hideLocationActive: () -> Boolean = { false },
        hideNamesActive: () -> Boolean = { false },
        stringsProvider: () -> CommuteBriefingStrings = { CommuteBriefingStrings() },
        masterMuted: () -> Boolean = { false },
    ): Triple<CommuteBriefingController, FakeTtsEngine, AppAudioFocusCoordinator> {
        val env = createFullEnvironment(
            digests = digests,
            privacyShieldActive = privacyShieldActive,
            hideLocationActive = hideLocationActive,
            hideNamesActive = hideNamesActive,
            stringsProvider = stringsProvider,
            masterMuted = masterMuted,
        )
        return Triple(env.controller, env.tts, env.focus)
    }

    private fun digestState(threadKey: String, vararg bullets: ChatDigestBullet): ChatDigestUiState.Ready = ChatDigestUiState.Ready(
        digest = ChatDigestResult(
            threadKey = threadKey,
            bullets = bullets.toList(),
            mentions = emptyList(),
            slurls = emptyList(),
            speakerCount = 1,
            messageCount = bullets.size,
            tier = ChatDigestTier.EXTRACTIVE_FALLBACK,
        ),
        unreadCount = bullets.size,
    )

    @Test
    fun briefingDucksActiveParcelMediaAndRestoresFocusOnPauseResumeAndCompletion() {
        val groupKey = ChatIntelligenceController.groupThreadKey("11111111-1111-1111-1111-111111111111")
        val localKey = ChatIntelligenceController.localThreadKey()
        val digests = linkedMapOf<String, ChatDigestUiState>(
            groupKey to digestState(
                groupKey,
                ChatDigestBullet.Mention(senderName = "Nova", snippet = "Meet at the main stage"),
            ),
            localKey to digestState(
                localKey,
                ChatDigestBullet.Question(senderName = "Kai", snippet = "Ready to roll?"),
            ),
        )
        val (controller, tts, focus) = createEnvironment(digests)

        // Simulate active parcel radio playback holding media focus.
        val _ = focus.setMediaPlaybackWanted(true)
        assertEquals(MediaFocusState.GAINED, focus.mediaFocusState.value)

        // Start briefing -> ducks parcel media on TransientFocusLane.SPOKEN_READOUT.
        assertTrue(controller.startOrResume())
        assertTrue(controller.state.value.isActive)
        assertTrue(controller.state.value.isPlaying)
        assertEquals(MediaFocusState.DUCKED, focus.mediaFocusState.value)
        assertEquals(1, tts.spoken.size)
        assertEquals("Nova mentioned you: Meet at the main stage", tts.spoken[0].text)

        // Pause briefing -> releases spoken focus so parcel radio un-ducks immediately.
        controller.pause()
        assertTrue(controller.state.value.isActive)
        assertFalse(controller.state.value.isPlaying)
        assertTrue(controller.state.value.isPaused)
        assertEquals(MediaFocusState.GAINED, focus.mediaFocusState.value)

        // Resume briefing -> re-ducks radio and re-speaks paused segment.
        assertTrue(controller.startOrResume())
        assertTrue(controller.state.value.isPlaying)
        assertEquals(MediaFocusState.DUCKED, focus.mediaFocusState.value)
        assertEquals(2, tts.spoken.size)

        // Complete segment 1 -> advances automatically to segment 2.
        tts.completeLatest()
        assertEquals(3, tts.spoken.size)
        assertEquals("Kai asked: Ready to roll?", tts.spoken[2].text)
        assertEquals(MediaFocusState.DUCKED, focus.mediaFocusState.value)

        // Complete segment 2 -> briefing finishes cleanly and restores parcel radio focus.
        tts.completeLatest()
        assertFalse(controller.state.value.isActive)
        assertFalse(controller.state.value.isPlaying)
        assertNull(controller.state.value.activeSubtitle)
        assertEquals(MediaFocusState.GAINED, focus.mediaFocusState.value)

        val _ = focus.setMediaPlaybackWanted(false)
    }

    @Test
    fun privacyShieldSuppressesPrivateImContentAndRedactsGroupDigests() {
        val imKey = ChatIntelligenceController.imThreadKey("22222222-2222-2222-2222-222222222222")
        val groupKey = ChatIntelligenceController.groupThreadKey("33333333-3333-3333-3333-333333333333")
        val digests = linkedMapOf<String, ChatDigestUiState>(
            imKey to digestState(
                imKey,
                ChatDigestBullet.SpeakerTurn(senderName = "SecretFriend", snippet = "Top secret private message"),
            ),
            groupKey to digestState(
                groupKey,
                ChatDigestBullet.Mention(senderName = "Alex", snippet = "Meet at SecretSim"),
            ),
        )
        val (controller, tts, _) = createEnvironment(
            digests = digests,
            privacyShieldActive = { true },
        )

        // Private IM digest is excluded from available count when Privacy Shield is active.
        assertEquals(1, controller.availableDigestCount())

        assertTrue(controller.startOrResume())
        assertEquals(1, tts.spoken.size)
        val spokenText = tts.spoken.single().text
        assertEquals("New group message", spokenText)
        assertFalse(spokenText.contains("SecretFriend"))
        assertFalse(spokenText.contains("Top secret"))
        assertFalse(spokenText.contains("Alex"))
        assertFalse(spokenText.contains("SecretSim"))
        assertEquals(
            "Privacy Shield active · Redacted briefing",
            controller.state.value.activeSubtitle,
        )

        tts.completeLatest()
        assertFalse(controller.state.value.isActive)
    }

    @Test
    fun hideLocationOmitsRegionHintFromTeleportBullets() {
        val localKey = ChatIntelligenceController.localThreadKey()
        val digests = linkedMapOf<String, ChatDigestUiState>(
            localKey to digestState(
                localKey,
                ChatDigestBullet.TeleportWithRegion(
                    senderName = "Aria",
                    regionHint = "HiddenParadise",
                    snippet = "secondlife://HiddenParadise/128/128/24",
                ),
            ),
        )
        val (controller, tts, _) = createEnvironment(
            digests = digests,
            hideLocationActive = { true },
        )

        assertTrue(controller.startOrResume())
        assertEquals(1, tts.spoken.size)
        assertEquals("Aria shared a teleport link", tts.spoken.single().text)
        assertFalse(tts.spoken.single().text.contains("HiddenParadise"))
    }

    @Test
    fun voiceCallPreemptionPausesBriefingAndDirectReplyRemainsAvailable() {
        val groupKey = ChatIntelligenceController.groupThreadKey("44444444-4444-4444-4444-444444444444")
        val digests = linkedMapOf<String, ChatDigestUiState>(
            groupKey to digestState(
                groupKey,
                ChatDigestBullet.SpeakerTurn(senderName = "Sam", snippet = "Starting the event now"),
            ),
        )
        val (controller, _, focus) = createEnvironment(digests)

        assertTrue(controller.startOrResume())
        assertTrue(controller.state.value.isPlaying)

        // Direct reply requests remain completely independent and constructible while briefing plays.
        val replyTarget = DirectReplyTarget.GroupChat(
            groupId = UUID.fromString("44444444-4444-4444-4444-444444444444"),
            groupName = "Builders",
        )
        val replyRequest = DirectReplyRequest(
            target = replyTarget,
            replyText = "On my way!",
            notificationId = 1001,
            channelId = "group_chat",
            groupKey = "group_key",
        )
        assertEquals("On my way!", replyRequest.replyText)
        assertEquals("Builders", replyRequest.target.conversationTitle)

        // Voice focus preemption interrupts briefing and transitions it to paused state.
        val voiceOwner = Any()
        val _ = focus.requestVoiceFocus(voiceOwner) {}
        assertTrue(controller.state.value.isActive)
        assertFalse(controller.state.value.isPlaying)
        assertTrue(controller.state.value.isPaused)

        focus.abandonVoiceFocus(voiceOwner)
        controller.stop()
        assertFalse(controller.state.value.isActive)
    }

    @Test
    fun masterMuteDoesNotBlockBriefingStartAndSpeaksAtConfiguredVolume() {
        val localKey = ChatIntelligenceController.localThreadKey()
        val digests = linkedMapOf<String, ChatDigestUiState>(
            localKey to digestState(localKey, ChatDigestBullet.RawText("Hello world")),
        )
        val (controller, tts, _) = createEnvironment(
            digests = digests,
            masterMuted = { true },
        )

        assertTrue(controller.startOrResume())
        assertTrue(controller.state.value.isActive)
        assertTrue(controller.state.value.isPlaying)
        assertEquals(1, tts.spoken.size)
        assertEquals("Hello world", tts.spoken.single().text)
        assertEquals(0.85f, tts.spoken.single().volume, 0.001f)
    }

    @Test
    fun privacyShieldEmptyQueueSpeaksDedicatedPrivacyHiddenAnnouncementVerbatim() {
        val imKey = ChatIntelligenceController.imThreadKey("55555555-5555-5555-5555-555555555555")
        val privateOnlyDigests = linkedMapOf<String, ChatDigestUiState>(
            imKey to digestState(
                imKey,
                ChatDigestBullet.SpeakerTurn(senderName = "SecretFriend", snippet = "Hidden message"),
            ),
        )
        val (controller, tts, _) = createEnvironment(
            digests = privateOnlyDigests,
            privacyShieldActive = { true },
        )

        assertEquals(0, controller.availableDigestCount())
        assertTrue(controller.startOrResume())
        assertEquals(1, tts.spoken.size)
        assertEquals(
            CommuteBriefingStrings().privacyHiddenAnnouncement,
            tts.spoken.single().text,
        )

        val (emptyController, emptyTts, _) = createEnvironment(
            digests = emptyMap(),
            privacyShieldActive = { true },
        )
        assertTrue(emptyController.startOrResume())
        assertEquals(1, emptyTts.spoken.size)
        assertEquals(
            CommuteBriefingStrings().privacyHiddenAnnouncement,
            emptyTts.spoken.single().text,
        )
    }

    @Test
    fun briefingTransitionsOutOfPlayingOnSkipMuteInitFailurePolicyBlockFocusDenialAndSupersededFocus() {
        val localKey = ChatIntelligenceController.localThreadKey()
        val digests = linkedMapOf<String, ChatDigestUiState>(
            localKey to digestState(localKey, ChatDigestBullet.RawText("Briefing segment")),
        )

        // 1. skipCurrent
        val skipEnv = createFullEnvironment(digests)
        assertTrue(skipEnv.controller.startOrResume())
        assertTrue(skipEnv.controller.state.value.isPlaying)
        skipEnv.spokenReadout.skipCurrent()
        assertFalse(skipEnv.controller.state.value.isPlaying)
        assertTrue(skipEnv.controller.state.value.isPaused)

        // 2. setMuted(true)
        val muteEnv = createFullEnvironment(digests)
        assertTrue(muteEnv.controller.startOrResume())
        assertTrue(muteEnv.controller.state.value.isPlaying)
        muteEnv.spokenReadout.setMuted(true)
        assertFalse(muteEnv.controller.state.value.isPlaying)
        assertTrue(muteEnv.controller.state.value.isPaused)

        // 3. TTS init failure (UNAVAILABLE)
        val unavailableEnv = createFullEnvironment(
            digests = digests,
            tts = FakeTtsEngine(initStatus = SpokenReadoutEngineStatus.UNAVAILABLE),
        )
        val _ = unavailableEnv.controller.startOrResume()
        assertFalse(unavailableEnv.controller.state.value.isPlaying)
        assertTrue(unavailableEnv.tts.spoken.isEmpty())

        // 4. Policy block during drainNext (ringer switches to SILENT before segment 2 drains)
        val groupKey = ChatIntelligenceController.groupThreadKey("66666666-6666-6666-6666-666666666666")
        val twoSegmentDigests = linkedMapOf<String, ChatDigestUiState>(
            groupKey to digestState(groupKey, ChatDigestBullet.RawText("Segment one")),
            localKey to digestState(localKey, ChatDigestBullet.RawText("Segment two")),
        )
        val policyBridge = FakePolicyBridge()
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val policyEnv = createFullEnvironment(digests = twoSegmentDigests, policyGate = policyGate)
        assertTrue(policyEnv.controller.startOrResume())
        assertTrue(policyEnv.controller.state.value.isPlaying)
        policyBridge.ringer = AudioManager.RINGER_MODE_SILENT
        policyEnv.tts.completeLatest()
        assertFalse(policyEnv.controller.state.value.isPlaying)

        // 5. Focus denial
        val deniedEnv = createFullEnvironment(
            digests = digests,
            focusBridge = FakeFocusBridge(nextSpokenResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED),
        )
        val _ = deniedEnv.controller.startOrResume()
        assertFalse(deniedEnv.controller.state.value.isPlaying)
        assertTrue(deniedEnv.controller.state.value.isPaused)
        assertTrue(deniedEnv.tts.spoken.isEmpty())

        // 6. Superseded focus acquisition (policy blocks while focus request is in flight)
        val supersededPolicyBridge = FakePolicyBridge()
        val supersededPolicyGate = SystemAudioPolicyGate(supersededPolicyBridge)
        val supersededFocusBridge = FakeFocusBridge(
            onRequestSpoken = {
                supersededPolicyBridge.ringer = AudioManager.RINGER_MODE_SILENT
            },
        )
        val supersededEnv = createFullEnvironment(
            digests = digests,
            focusBridge = supersededFocusBridge,
            policyGate = supersededPolicyGate,
        )
        val _ = supersededEnv.controller.startOrResume()
        assertFalse(supersededEnv.controller.state.value.isPlaying)
        assertTrue(supersededEnv.controller.state.value.isPaused)
        assertTrue(supersededEnv.tts.spoken.isEmpty())
    }

    @Test
    fun sessionEpochIncrementInvalidatesPausedQueueOnStartOrResume() {
        val gridAImKey = ChatIntelligenceController.imThreadKey("77777777-7777-7777-7777-777777777777")
        val gridAGroupKey = ChatIntelligenceController.groupThreadKey("88888888-8888-8888-8888-888888888888")
        val gridBLocalKey = ChatIntelligenceController.localThreadKey()
        var currentDigests: Map<String, ChatDigestUiState> = linkedMapOf(
            gridAImKey to digestState(
                gridAImKey,
                ChatDigestBullet.SpeakerTurn(senderName = "GridAFriend", snippet = "Private Grid A secret"),
            ),
            gridAGroupKey to digestState(
                gridAGroupKey,
                ChatDigestBullet.Mention(senderName = "GridAMod", snippet = "Grid A group update"),
            ),
        )
        var sessionEpoch = 0L
        val env = createFullEnvironment(
            digests = emptyMap(),
            digestStatesProvider = { currentDigests },
            sessionEpochProvider = { sessionEpoch },
        )

        // Start and pause Grid A briefing so cached entries exist while paused.
        assertTrue(env.controller.startOrResume())
        assertEquals(1, env.tts.spoken.size)
        assertEquals("GridAFriend: Private Grid A secret", env.tts.spoken[0].text)
        env.controller.pause()
        assertTrue(env.controller.state.value.isActive)
        assertTrue(env.controller.state.value.isPaused)
        assertEquals(2, env.controller.state.value.totalItems)

        // Simulate synchronous grid switch / session reset before any collector invokes stop().
        currentDigests = linkedMapOf(
            gridBLocalKey to digestState(
                gridBLocalKey,
                ChatDigestBullet.SpeakerTurn(senderName = "GridBHost", snippet = "Welcome to Grid B"),
            ),
        )
        sessionEpoch += 1L

        // startOrResume() must discard stale Grid A entries and rebuild from Grid B digests.
        assertTrue(env.controller.startOrResume())
        assertEquals(2, env.tts.spoken.size)
        assertEquals("GridBHost: Welcome to Grid B", env.tts.spoken[1].text)
        assertEquals(0, env.controller.state.value.currentIndex)
        assertEquals(1, env.controller.state.value.totalItems)

        // Pause again, advance epoch, and clear digests -> speaks empty-briefing announcement.
        env.controller.pause()
        currentDigests = emptyMap()
        sessionEpoch += 1L

        assertTrue(env.controller.startOrResume())
        assertEquals(3, env.tts.spoken.size)
        assertEquals(CommuteBriefingStrings().noUpdatesAnnouncement, env.tts.spoken[2].text)
        assertFalse(env.tts.spoken[2].text.contains("GridA"))
        assertFalse(env.tts.spoken[2].text.contains("GridB"))
    }

    @Test
    fun sessionEpochIncrementStopsAdvancementOnEntryCompletedAndClearsQueueOnInterrupt() {
        val groupKey = ChatIntelligenceController.groupThreadKey("99999999-9999-9999-9999-999999999999")
        val localKey = ChatIntelligenceController.localThreadKey()
        val digests = linkedMapOf<String, ChatDigestUiState>(
            groupKey to digestState(
                groupKey,
                ChatDigestBullet.SpeakerTurn(senderName = "Alpha", snippet = "First grid segment"),
            ),
            localKey to digestState(
                localKey,
                ChatDigestBullet.SpeakerTurn(senderName = "Beta", snippet = "Second grid segment"),
            ),
        )
        var sessionEpoch = 0L
        val env = createFullEnvironment(
            digests = digests,
            sessionEpochProvider = { sessionEpoch },
        )

        // 1. Epoch advances while segment 1 is speaking -> onEntryCompleted() must stop and clear queue.
        assertTrue(env.controller.startOrResume())
        assertEquals(1, env.tts.spoken.size)
        assertEquals(2, env.controller.state.value.totalItems)

        sessionEpoch += 1L
        env.tts.completeLatest()

        assertEquals(1, env.tts.spoken.size)
        assertFalse(env.controller.state.value.isActive)
        assertFalse(env.controller.state.value.isPlaying)
        assertFalse(env.controller.state.value.isPaused)
        assertEquals(0, env.controller.state.value.totalItems)
        assertNull(env.controller.state.value.activeSubtitle)

        // 2. Epoch advances while speaking and utterance is interrupted -> stops instead of pausing stale entries.
        assertTrue(env.controller.startOrResume())
        assertTrue(env.controller.state.value.isPlaying)
        sessionEpoch += 1L
        env.spokenReadout.skipCurrent()

        assertFalse(env.controller.state.value.isActive)
        assertFalse(env.controller.state.value.isPlaying)
        assertFalse(env.controller.state.value.isPaused)
        assertEquals(0, env.controller.state.value.totalItems)
        assertNull(env.controller.state.value.activeSubtitle)
    }

    @Test
    fun hideNamesRedactsAllStructuredBulletSendersAndReplacesRawTextProse() {
        val mentionKey = ChatIntelligenceController.groupThreadKey("aaaa0001-1111-1111-1111-111111111111")
        val teleportRegionKey = ChatIntelligenceController.groupThreadKey("aaaa0002-1111-1111-1111-111111111111")
        val teleportKey = ChatIntelligenceController.imThreadKey("aaaa0003-1111-1111-1111-111111111111")
        val questionKey = ChatIntelligenceController.localThreadKey()
        val rawKey = ChatIntelligenceController.groupThreadKey("aaaa0004-1111-1111-1111-111111111111")
        val digests = linkedMapOf<String, ChatDigestUiState>(
            mentionKey to digestState(
                mentionKey,
                ChatDigestBullet.Mention(senderName = "Nova", snippet = "Meet at the stage"),
                ChatDigestBullet.SpeakerTurn(senderName = "Sam", snippet = "Starting now"),
            ),
            teleportRegionKey to digestState(
                teleportRegionKey,
                ChatDigestBullet.TeleportWithRegion(
                    senderName = "Aria",
                    regionHint = "Sandbox",
                    snippet = "secondlife://Sandbox/128/128/24",
                ),
            ),
            teleportKey to digestState(
                teleportKey,
                ChatDigestBullet.Teleport(senderName = "Lina", snippet = "Teleport link"),
            ),
            questionKey to digestState(
                questionKey,
                ChatDigestBullet.Question(senderName = "Kai", snippet = "Ready to roll?"),
            ),
            rawKey to digestState(
                rawKey,
                ChatDigestBullet.RawText("Alice and Bob discussed the secret party"),
                ChatDigestBullet.RawText("Carol confirmed she is arriving"),
            ),
        )
        val (controller, tts, _) = createEnvironment(
            digests = digests,
            hideNamesActive = { true },
            stringsProvider = { CommuteBriefingStrings(redactedResidentName = "Resident") },
        )

        assertTrue(controller.startOrResume())
        val spokenTexts = mutableListOf<String>()
        while (controller.state.value.isActive) {
            spokenTexts += tts.spoken.last().text
            tts.completeLatest()
        }

        assertEquals(5, spokenTexts.size)
        assertEquals("Resident mentioned you: Meet at the stage. Resident: Starting now", spokenTexts[0])
        assertEquals("Resident shared a teleport to Sandbox", spokenTexts[1])
        assertEquals("Resident shared a teleport link", spokenTexts[2])
        assertEquals("Resident asked: Ready to roll?", spokenTexts[3])
        assertEquals(CommuteBriefingStrings.DEFAULT_REDACTED_SUMMARY_NOTICE, spokenTexts[4])
        for (name in listOf("Nova", "Sam", "Aria", "Lina", "Kai", "Alice", "Bob", "Carol")) {
            assertFalse("Leaked $name in $spokenTexts", spokenTexts.any { it.contains(name) })
        }
    }

    @Test
    fun liftingHideNamesRestoresRealNamesWithoutMutatingCachedDigests() {
        val localKey = ChatIntelligenceController.localThreadKey()
        val digests = linkedMapOf<String, ChatDigestUiState>(
            localKey to digestState(
                localKey,
                ChatDigestBullet.Mention(senderName = "Nova", snippet = "Check in"),
                ChatDigestBullet.RawText("Nova and Kai are online"),
            ),
        )
        var hideNames = true
        val (controller, tts, _) = createEnvironment(
            digests = digests,
            hideNamesActive = { hideNames },
        )

        assertTrue(controller.startOrResume())
        assertEquals(
            "Resident mentioned you: Check in. ${CommuteBriefingStrings.DEFAULT_REDACTED_SUMMARY_NOTICE}",
            tts.spoken.last().text,
        )
        tts.completeLatest()

        hideNames = false
        assertTrue(controller.startOrResume())
        assertEquals("Nova mentioned you: Check in. Nova and Kai are online", tts.spoken.last().text)
    }

    @Test
    fun privacyShieldTakesPrecedenceOverHideNames() {
        val imKey = ChatIntelligenceController.imThreadKey("bbbb0001-1111-1111-1111-111111111111")
        val groupKey = ChatIntelligenceController.groupThreadKey("bbbb0002-1111-1111-1111-111111111111")
        val digests = linkedMapOf<String, ChatDigestUiState>(
            imKey to digestState(
                imKey,
                ChatDigestBullet.SpeakerTurn(senderName = "SecretFriend", snippet = "Private note"),
            ),
            groupKey to digestState(
                groupKey,
                ChatDigestBullet.Mention(senderName = "Alex", snippet = "Group ping"),
            ),
        )
        val (controller, tts, _) = createEnvironment(
            digests = digests,
            privacyShieldActive = { true },
            hideNamesActive = { true },
        )

        assertEquals(1, controller.availableDigestCount())
        assertTrue(controller.startOrResume())
        assertEquals(1, tts.spoken.size)
        assertEquals("New group message", tts.spoken.single().text)
    }
}
