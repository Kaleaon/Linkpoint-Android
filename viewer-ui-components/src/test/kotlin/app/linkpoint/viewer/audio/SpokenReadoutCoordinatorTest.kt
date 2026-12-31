package app.linkpoint.viewer.audio

import android.app.NotificationManager
import android.media.AudioManager
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.viewer.AlertBackgroundChannel
import app.linkpoint.viewer.AlertClassification
import app.linkpoint.viewer.AlertPriority
import app.linkpoint.viewer.PrivacyShieldRedactedSpokenStrings
import app.linkpoint.viewer.RadarAlertStrings
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.ui.SystemDialogMoment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID

class SpokenReadoutCoordinatorTest {

    private data class SpokenUtterance(
        val utteranceId: String,
        val text: String,
        val localeTag: String?,
        val volume: Float,
        val speechRate: Float,
        val onDone: (String) -> Unit,
        val onError: (String, Int) -> Unit,
    )

    private class FakeTtsEngine(
        var initStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.READY,
        var supportedLanguageTags: Set<String> = setOf("en", "es", "fr", "ja"),
        var speakResult: Boolean = true,
    ) : SpokenReadoutTtsEngine {
        val spoken = mutableListOf<SpokenUtterance>()
        var initCalls = 0
        var stopCount = 0
        var shutdownCount = 0
        var refreshStatusOverride: SpokenReadoutEngineStatus? = null
        val refreshedLocales = mutableListOf<Locale?>()

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            initCalls++
            onReady(initStatus)
        }

        override fun refreshLocale(locale: Locale?): SpokenReadoutEngineStatus? {
            refreshedLocales += locale
            val next = refreshStatusOverride ?: return null
            initStatus = next
            return next
        }

        override fun isLanguageAvailable(localeTag: String): Boolean {
            val normalized = localeTag.trim().lowercase(Locale.ROOT)
            val lang = Locale.forLanguageTag(localeTag).language.lowercase(Locale.ROOT)
            return normalized in supportedLanguageTags || lang in supportedLanguageTags
        }

        override fun speak(
            utteranceId: String,
            text: String,
            localeTag: String?,
            volume: Float,
            speechRate: Float,
            onDone: (String) -> Unit,
            onError: (String, Int) -> Unit,
        ): Boolean {
            if (initStatus != SpokenReadoutEngineStatus.READY || !speakResult) {
                return false
            }
            spoken += SpokenUtterance(
                utteranceId = utteranceId,
                text = text,
                localeTag = localeTag,
                volume = volume,
                speechRate = speechRate,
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

        override fun shutdown() {
            shutdownCount++
        }
    }

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var spokenRequestCount = 0
        var spokenAbandonCount = 0
        var mediaRequestCount = 0
        var mediaAbandonCount = 0
        var nextSpokenResult: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        private val activeSpokenCallbacks = LinkedHashMap<Long, (Int) -> Unit>()

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus(token: Long) = Unit

        override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            spokenRequestCount++
            if (nextSpokenResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                val _ = activeSpokenCallbacks.put(token, onFocusChange)
            }
            return nextSpokenResult
        }

        override fun abandonSpokenReadoutFocus(token: Long) {
            if (activeSpokenCallbacks.remove(token) != null) {
                spokenAbandonCount++
            }
        }

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            mediaRequestCount++
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonMediaFocus(token: Long) {
            mediaAbandonCount++
        }
    }

    private class FakePolicyBridge(
        var mode: Int = AudioManager.MODE_NORMAL,
        var ringer: Int = AudioManager.RINGER_MODE_NORMAL,
        var interruptionFilter: Int = NotificationManager.INTERRUPTION_FILTER_ALL,
        var soundEffects: Boolean = true,
    ) : SystemAudioPolicyGate.PolicyBridge {
        override fun getAudioMode(): Int = mode
        override fun getRingerMode(): Int = ringer
        override fun getCurrentInterruptionFilter(): Int = interruptionFilter
        override fun isSoundEffectsEnabled(): Boolean = soundEffects
    }

    private fun classification(
        priority: AlertPriority,
        effect: UiSoundEffect = UiSoundEffect.CHAT_MESSAGE,
        respectDoNotDisturb: Boolean = true,
    ): AlertClassification = AlertClassification(
        soundEffect = effect,
        priority = priority,
        backgroundChannel = AlertBackgroundChannel.LOCAL_CHAT,
        respectDoNotDisturb = respectDoNotDisturb,
    )

    private fun enabledSettings(
        headsetOnly: Boolean = false,
        localChat: Boolean = true,
        privateIm: Boolean = true,
        groupChat: Boolean = true,
        radarAlerts: Boolean = true,
        scriptDialogs: Boolean = true,
        masterMuted: Boolean = false,
    ): AudioSettings = AudioSettings(
        masterMuted = masterMuted,
        spokenReadoutEnabled = true,
        spokenReadoutVolume = 0.85f,
        spokenReadoutRate = 1.15f,
        spokenReadoutHeadsetOnly = headsetOnly,
        spokenReadoutLocalChat = localChat,
        spokenReadoutPrivateIm = privateIm,
        spokenReadoutGroupChat = groupChat,
        spokenReadoutRadarAlerts = radarAlerts,
        spokenReadoutScriptDialogs = scriptDialogs,
    )

    private fun createCoordinator(
        tts: FakeTtsEngine = FakeTtsEngine(),
        focusBridge: FakeFocusBridge = FakeFocusBridge(),
        settings: () -> AudioSettings = { enabledSettings() },
        policyGate: SystemAudioPolicyGate? = null,
        voiceActive: () -> Boolean = { false },
        dnd: () -> Boolean = { false },
        mutedIds: () -> Set<UUID> = { emptySet() },
        privacyShield: () -> Boolean = { false },
        headsetConnected: () -> Boolean = { true },
        translations: () -> Map<Long, MessageTranslationState> = { emptyMap() },
        detectedLanguages: () -> Map<String, String> = { emptyMap() },
        redactedSpokenStrings: () -> PrivacyShieldRedactedSpokenStrings =
            { PrivacyShieldRedactedSpokenStrings() },
        clockMs: () -> Long = { 10_000L },
    ): Triple<SpokenReadoutCoordinator, FakeTtsEngine, AppAudioFocusCoordinator> {
        val focus = AppAudioFocusCoordinator(focusBridge)
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = focus,
            settingsProvider = settings,
            policyGate = policyGate,
            isVoiceOrRingingActive = voiceActive,
            isDoNotDisturb = dnd,
            mutedIdsProvider = mutedIds,
            isPrivacyShieldActive = privacyShield,
            isHeadsetConnected = headsetConnected,
            translationStatesProvider = translations,
            detectedLanguagesProvider = detectedLanguages,
            radarStringsProvider = { RadarAlertStrings() },
            redactedSpokenStringsProvider = redactedSpokenStrings,
            clockMs = clockMs,
        )
        return Triple(coordinator, tts, focus)
    }

    @Test
    fun priorityQueueOrdersCriticalAndHighBeforeNormalAndLow() {
        val tts = FakeTtsEngine()
        val (coordinator, _, _) = createCoordinator(tts = tts)

        // First item starts speaking immediately so subsequent items queue up.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Alice",
                    text = "First local",
                    timestampMs = 1_000L,
                ),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertEquals(1, tts.spoken.size)

        // Queue a LOW local chat, NORMAL group chat, HIGH private IM, and CRITICAL script dialog.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 2L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Bob",
                    text = "Low local",
                    timestampMs = 1_100L,
                ),
                classification = classification(AlertPriority.LOW),
            ),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.GroupChat(
                entry = GroupChatEntry(
                    id = 3L,
                    groupId = UUID.randomUUID(),
                    fromId = UUID.randomUUID(),
                    fromName = "Cara",
                    text = "Group hello",
                    timestampMs = 1_200L,
                ),
                classification = classification(AlertPriority.NORMAL, UiSoundEffect.IM_RECEIVED),
            ),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 4L,
                    kind = ChatKind.IM,
                    fromId = UUID.randomUUID(),
                    fromName = "Dana",
                    text = "Urgent IM",
                    timestampMs = 1_300L,
                ),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.ScriptDialogAlert(
                dialog = ScriptDialog(
                    objectId = UUID.randomUUID(),
                    objectName = "Teleporter",
                    ownerName = "Eve Resident",
                    message = "Choose destination",
                    channel = 42,
                    imageId = UUID.randomUUID(),
                    buttons = listOf("Lobby", "Roof"),
                ),
                classification = classification(AlertPriority.CRITICAL, UiSoundEffect.ALERT, respectDoNotDisturb = false),
            ),
        )

        tts.completeLatest()
        assertTrue(tts.spoken[1].text.contains("Teleporter"))
        tts.completeLatest()
        assertTrue(tts.spoken[2].text.contains("Dana"))
        tts.completeLatest()
        assertTrue(tts.spoken[3].text.contains("Cara"))
        tts.completeLatest()
        assertTrue(tts.spoken[4].text.contains("Bob"))
        tts.completeLatest()
        assertFalse(coordinator.state.value.isSpeaking)
    }

    @Test
    fun rapidConsecutiveMessagesFromSameSenderAreCoalesced() {
        val tts = FakeTtsEngine()
        var clock = 10_000L
        val (coordinator, _, _) = createCoordinator(tts = tts, clockMs = { clock })

        // Occupy the active utterance slot.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Host", text = "Intro", timestampMs = clock),
                classification = classification(AlertPriority.NORMAL),
            ),
        )

        val senderId = UUID.randomUUID()
        clock += 500L
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 2L, kind = ChatKind.LOCAL, fromId = senderId, fromName = "Alex", text = "Hey", timestampMs = clock),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        clock += 1_000L
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 3L, kind = ChatKind.LOCAL, fromId = senderId, fromName = "Alex", text = "Are you coming?", timestampMs = clock),
                classification = classification(AlertPriority.NORMAL),
            ),
        )

        assertEquals(1, coordinator.state.value.queueDepth)
        tts.completeLatest()
        assertTrue(tts.spoken[1].text.contains("Hey"))
        assertTrue(tts.spoken[1].text.contains("Are you coming?"))
    }

    @Test
    fun burstLoadCapsQueueDepthAndDropsStaleLowPriorityLocalChat() {
        val tts = FakeTtsEngine()
        var clock = 10_000L
        val (coordinator, _, _) = createCoordinator(tts = tts, clockMs = { clock })

        // Active utterance.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Lead", text = "Active", timestampMs = clock),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )

        // Enqueue 12 distinct local chat messages -> bounded to DEFAULT_MAX_QUEUE_DEPTH.
        for (i in 1..12) {
            clock += 100L
            coordinator.onAlertEvent(
                SpokenAlertEvent.Chat(
                    entry = ChatEntry(
                        id = (100 + i).toLong(),
                        kind = ChatKind.LOCAL,
                        fromId = UUID.randomUUID(),
                        fromName = "User$i",
                        text = "Message $i",
                        timestampMs = clock,
                    ),
                    classification = classification(AlertPriority.LOW),
                ),
            )
        }
        assertTrue(coordinator.state.value.queueDepth <= SpokenReadoutCoordinator.DEFAULT_MAX_QUEUE_DEPTH)

        // Advance clock past stale TTL so low-priority local chat expires before playback.
        clock += SpokenReadoutCoordinator.DEFAULT_STALE_LOW_PRIORITY_AGE_MS + 1_000L
        tts.completeLatest()
        assertEquals(1, tts.spoken.size)
        assertFalse(coordinator.state.value.isSpeaking)
    }

    @Test
    fun longUtterancesAreTruncatedCleanly() {
        val longText = "word ".repeat(100)
        val truncated = SpokenReadoutFormatter.truncate(longText, maxChars = 80)
        assertTrue(truncated.length <= 80)
        assertTrue(truncated.endsWith("…"))
    }

    @Test
    fun privacyShieldRedactsSenderNamesAndMessageBodies() {
        val tts = FakeTtsEngine()
        val (coordinator, _, _) = createCoordinator(
            tts = tts,
            privacyShield = { true },
        )

        // Private IMs are suppressed completely under Privacy Shield.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 10L,
                    kind = ChatKind.IM,
                    fromId = UUID.randomUUID(),
                    fromName = "SecretSender",
                    text = "My secret password is 1234",
                    timestampMs = 5_000L,
                ),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertEquals(0, tts.spoken.size)

        // Local chat is redacted to a generic notice with no sender name or message body.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 11L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "SecretSender",
                    text = "My secret password is 1234",
                    timestampMs = 5_500L,
                ),
                classification = classification(AlertPriority.NORMAL, UiSoundEffect.CHAT_MESSAGE),
            ),
        )
        assertEquals(1, tts.spoken.size)
        assertFalse(tts.spoken[0].text.contains("SecretSender"))
        assertFalse(tts.spoken[0].text.contains("password"))
        assertEquals("New local message", tts.spoken[0].text)
    }

    @Test
    fun privacyShieldSpokenRedactionUsesLocalizedStringsProvider() {
        val tts = FakeTtsEngine()
        val (coordinator, _, _) = createCoordinator(
            tts = tts,
            privacyShield = { true },
            redactedSpokenStrings = {
                PrivacyShieldRedactedSpokenStrings(localMessage = "Mensaje local nuevo")
            },
        )

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 12L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "SecretSender",
                    text = "My secret password is 1234",
                    timestampMs = 6_000L,
                ),
                classification = classification(AlertPriority.NORMAL, UiSoundEffect.CHAT_MESSAGE),
            ),
        )
        assertEquals(1, tts.spoken.size)
        assertEquals("Mensaje local nuevo", tts.spoken[0].text)
    }

    @Test
    fun headsetOnlyGateBlocksSpeakerOutputAndAllowsHeadsetOutput() {
        val tts = FakeTtsEngine()
        var headsetConnected = false
        val (coordinator, _, _) = createCoordinator(
            tts = tts,
            settings = { enabledSettings(headsetOnly = true) },
            headsetConnected = { headsetConnected },
        )

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Sam", text = "Blocked", timestampMs = 1_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertEquals(0, tts.spoken.size)

        headsetConnected = true
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 2L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Sam", text = "Allowed", timestampMs = 2_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertEquals(1, tts.spoken.size)
        assertTrue(tts.spoken[0].text.contains("Allowed"))
    }

    @Test
    fun dictationListeningStopsSpeechImmediatelyAndSuppressesUntilIdle() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val (coordinator, _, focus) = createCoordinator(tts = tts, focusBridge = focusBridge)

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Mia", text = "Speaking now", timestampMs = 1_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertTrue(coordinator.state.value.isSpeaking)
        assertTrue(focus.isSpokenReadoutFocusActive)

        coordinator.onDictationStateChanged(listening = true)
        assertFalse(coordinator.state.value.isSpeaking)
        assertTrue(coordinator.state.value.isSuppressedByDictation)
        assertEquals(1, tts.stopCount)
        assertFalse(focus.isSpokenReadoutFocusActive)

        // Incoming alerts while dictating are suppressed.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 2L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Mia", text = "During dictation", timestampMs = 2_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertEquals(1, tts.spoken.size)

        // Once dictation returns to idle, new alerts speak again.
        coordinator.onDictationStateChanged(listening = false)
        assertFalse(coordinator.state.value.isSuppressedByDictation)
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 3L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Mia", text = "After dictation", timestampMs = 3_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertEquals(2, tts.spoken.size)
    }

    @Test
    fun voiceOrRingtonePreemptsSpokenReadoutImmediatelyAndRestoresMediaAfterNormalFinish() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        var voiceActive = false
        val (coordinator, _, focus) = createCoordinator(
            tts = tts,
            focusBridge = focusBridge,
            voiceActive = { voiceActive },
        )

        // Parcel media is playing.
        assertEquals(MediaFocusState.GAINED, focus.setMediaPlaybackWanted(true))

        // Spoken readout starts -> parcel media ducks.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Kai", text = "Hello", timestampMs = 1_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertEquals(MediaFocusState.DUCKED, focus.mediaFocusState.value)

        // Utterance finishes -> parcel media restores to GAINED.
        tts.completeLatest()
        assertEquals(MediaFocusState.GAINED, focus.mediaFocusState.value)

        // Start another utterance, then voice becomes active -> stops immediately.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 2L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Kai", text = "Second", timestampMs = 2_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertTrue(coordinator.state.value.isSpeaking)
        voiceActive = true
        coordinator.onVoiceOrRingtoneBecameActive()
        assertFalse(coordinator.state.value.isSpeaking)
        assertTrue(tts.stopCount >= 1)
    }

    @Test
    fun scriptDialogAndTextBoxPromptsAreFormattedConciselyWithChoices() {
        val tts = FakeTtsEngine()
        val (coordinator, _, _) = createCoordinator(tts = tts)

        val dialogMoment = SystemDialogMoment.ScriptDialogPrompt(
            dialog = ScriptDialog(
                objectId = UUID.randomUUID(),
                objectName = "Security Terminal",
                ownerName = "Admin Bot",
                message = "Select access level",
                channel = 99,
                imageId = UUID.randomUUID(),
                buttons = listOf("Guest", "Member", "Admin"),
            ),
        )
        coordinator.enqueueScriptDialog(dialogMoment.dialog)
        assertEquals(1, tts.spoken.size)
        assertTrue(tts.spoken[0].text.contains("Security Terminal"))
        assertTrue(tts.spoken[0].text.contains("Select access level"))
        assertTrue(tts.spoken[0].text.contains("Guest"))
        assertTrue(tts.spoken[0].text.contains("Member"))
        assertTrue(tts.spoken[0].text.contains("Admin"))
        tts.completeLatest()

        val textBoxDialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "Tip Jar",
            ownerName = "DJ Nova",
            message = "Enter your song request",
            channel = 100,
            imageId = UUID.randomUUID(),
            buttons = listOf("!!llTextBox!!"),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.ScriptDialogAlert(
                dialog = textBoxDialog,
                classification = classification(AlertPriority.HIGH, UiSoundEffect.ALERT),
            ),
        )
        assertEquals(2, tts.spoken.size)
        assertTrue(tts.spoken[1].text.contains("Tip Jar"))
        assertTrue(tts.spoken[1].text.contains("Enter your song request"))
        assertFalse(tts.spoken[1].text.contains("!!llTextBox!!"))
    }

    @Test
    fun translationAndDetectedLanguageRouteTextAndLocaleToTts() {
        val tts = FakeTtsEngine(supportedLanguageTags = setOf("en", "es", "fr"))
        val peerId = UUID.randomUUID()
        val translations = mutableMapOf<Long, MessageTranslationState>(
            101L to MessageTranslationState.Translated(
                translatedText = "Hola desde el mundo",
                sourceLanguage = "en",
                targetLanguage = "es",
            ),
        )
        val detectedLanguages = mutableMapOf(
            ChatTranslationController.imConversationId(peerId.toString()) to "fr",
            ChatTranslationController.LOCAL_CONVERSATION_ID to "zh", // unsupported by fake TTS
        )
        val (coordinator, _, _) = createCoordinator(
            tts = tts,
            translations = { translations },
            detectedLanguages = { detectedLanguages },
        )

        // 1. Translated message speaks translatedText in targetLanguage ("es").
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 101L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Liam",
                    text = "Hello from the world",
                    timestampMs = 1_000L,
                ),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertTrue(tts.spoken[0].text.contains("Hola desde el mundo"))
        assertEquals("es", tts.spoken[0].localeTag)
        tts.completeLatest()

        // 2. Untranslated IM uses conversationDetectedLanguages[imConversationId] ("fr").
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 102L,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "Chloe",
                    text = "Bonjour tout le monde",
                    timestampMs = 2_000L,
                ),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertTrue(tts.spoken[1].text.contains("Bonjour tout le monde"))
        assertEquals("fr", tts.spoken[1].localeTag)
        tts.completeLatest()

        // 3. Unsupported detected language ("zh") falls back to default locale (null tag) and records missing tag.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 103L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Mei",
                    text = "Ni hao",
                    timestampMs = 3_000L,
                ),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertNull(tts.spoken[2].localeTag)
        assertNotNull(coordinator.state.value.lastMissingLocaleTag)
    }

    @Test
    fun skipAndMuteControlsAdvanceAndSuppressReadout() {
        val tts = FakeTtsEngine()
        val (coordinator, _, _) = createCoordinator(tts = tts)

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "A", text = "First", timestampMs = 1_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 2L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "B", text = "Second", timestampMs = 1_100L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )

        // Skip advances immediately to "B: Second".
        coordinator.skipCurrent()
        assertEquals(2, tts.spoken.size)
        assertTrue(tts.spoken[1].text.contains("Second"))

        // Mute stops current speech and blocks new speech until unmuted.
        assertTrue(coordinator.toggleMuted())
        assertTrue(coordinator.state.value.isMuted)
        assertFalse(coordinator.state.value.isSpeaking)
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 3L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "C", text = "Muted", timestampMs = 2_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertEquals(2, tts.spoken.size)

        assertFalse(coordinator.toggleMuted())
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 4L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "C", text = "Unmuted", timestampMs = 3_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertEquals(3, tts.spoken.size)
    }

    @Test
    fun unavailableTtsDegradesGracefullyWithoutThrowing() {
        val tts = FakeTtsEngine(initStatus = SpokenReadoutEngineStatus.UNAVAILABLE)
        val (coordinator, _, _) = createCoordinator(tts = tts)

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Zoe", text = "Hello", timestampMs = 1_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertEquals(SpokenReadoutEngineStatus.UNAVAILABLE, coordinator.state.value.engineStatus)
        assertTrue(coordinator.state.value.isEngineDegraded)
        assertEquals(0, tts.spoken.size)
        assertFalse(coordinator.state.value.isSpeaking)
    }

    @Test
    fun conferenceChatAndRadarPresenceEventsAreSpokenWhenChannelsEnabled() {
        val tts = FakeTtsEngine()
        val (coordinator, _, _) = createCoordinator(tts = tts)

        coordinator.onAlertEvent(
            SpokenAlertEvent.ConferenceChat(
                entry = ConferenceChatEntry(
                    id = 10L,
                    sessionId = UUID.randomUUID(),
                    fromId = UUID.randomUUID(),
                    fromName = "Nora",
                    text = "Conference starting",
                    timestampMs = 1_000L,
                ),
                classification = classification(AlertPriority.NORMAL, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertTrue(tts.spoken[0].text.contains("Conference starting"))
        tts.completeLatest()

        coordinator.onAlertEvent(
            SpokenAlertEvent.RadarPresence(
                event = RadarPresenceEvent(
                    avatarId = UUID.randomUUID(),
                    displayName = "Orion",
                    zone = RadarPresenceZone.CHAT_RANGE,
                    transition = RadarPresenceTransition.ENTER,
                    distanceMeters = 12.0,
                    timestampMs = 2_000L,
                ),
                classification = classification(AlertPriority.LOW, UiSoundEffect.ALERT),
            ),
        )
        assertEquals(2, tts.spoken.size)
        assertTrue(tts.spoken[1].text.contains("Orion"))
    }

    @Test
    fun formatScriptDialogUsesLocalizedDialogStringsWithoutAlteringObjectOrButtons() {
        val spanishStrings = SpokenReadoutDialogStrings(
            defaultObjectName = "Objeto con script",
            textReplyRequested = "Se solicita respuesta de texto.",
            choicesInline = { choices -> "Opciones: $choices." },
            choicesOverflow = { count, preview -> "$count opciones, incluidas $preview." },
            dialogHeader = { obj -> "Diálogo de $obj." },
        )

        val inlineDialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "Security Terminal",
            ownerName = "Admin Bot",
            message = "Select access level",
            channel = 99,
            imageId = UUID.randomUUID(),
            buttons = listOf("Guest", "Admin"),
        )
        assertEquals(
            "Diálogo de Security Terminal. Select access level. Opciones: Guest, Admin.",
            SpokenReadoutFormatter.formatScriptDialog(inlineDialog, strings = spanishStrings),
        )

        val overflowDialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "",
            ownerName = "Admin Bot",
            message = "Pick a color",
            channel = 99,
            imageId = UUID.randomUUID(),
            buttons = listOf("Red", "Green", "Blue", "Yellow", "Purple"),
        )
        assertEquals(
            "Diálogo de Objeto con script. Pick a color. 5 opciones, incluidas Red, Green, Blue.",
            SpokenReadoutFormatter.formatScriptDialog(overflowDialog, strings = spanishStrings),
        )

        val textBoxDialog = ScriptDialog(
            objectId = UUID.randomUUID(),
            objectName = "Tip Jar",
            ownerName = "DJ Nova",
            message = "Enter note",
            channel = 100,
            imageId = UUID.randomUUID(),
            buttons = listOf("!!llTextBox!!"),
        )
        assertEquals(
            "Diálogo de Tip Jar. Enter note. Se solicita respuesta de texto.",
            SpokenReadoutFormatter.formatScriptDialog(textBoxDialog, strings = spanishStrings),
        )
    }

    @Test
    fun refreshLocaleUpdatesEngineStatusAndDrainsQueuedUtterancesWhenLanguageBecomesReady() {
        val tts = FakeTtsEngine(initStatus = SpokenReadoutEngineStatus.LANGUAGE_MISSING)
        val (coordinator, _, _) = createCoordinator(tts = tts)

        coordinator.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.PRIVATE_IM,
                priority = AlertPriority.HIGH,
                rawText = "Hola mundo",
                senderName = "Alicia",
            ),
        )
        assertEquals(SpokenReadoutEngineStatus.LANGUAGE_MISSING, coordinator.state.value.engineStatus)
        assertEquals(0, tts.spoken.size)
        assertEquals(1, coordinator.state.value.queueDepth)

        tts.refreshStatusOverride = SpokenReadoutEngineStatus.READY
        coordinator.refreshLocale(Locale.forLanguageTag("es"))
        assertEquals(SpokenReadoutEngineStatus.READY, coordinator.state.value.engineStatus)
        assertEquals(listOf(Locale.forLanguageTag("es")), tts.refreshedLocales)
        assertEquals(1, tts.spoken.size)
        assertEquals("Alicia: Hola mundo", tts.spoken.single().text)
    }

    @Test
    fun systemAudioPolicyGateAllowsSpokenReadoutBypassesSoundEffectsAndBlocksCallSilentDnd() {
        val bridge = FakePolicyBridge()
        val gate = SystemAudioPolicyGate(bridge)
        assertTrue(gate.allowsSpokenReadout())

        // Touch sound effects disabled must not block spoken readout.
        bridge.soundEffects = false
        assertTrue(gate.allowsSpokenReadout())

        // External cellular, VoIP, and ringtone modes block spoken readout.
        bridge.mode = AudioManager.MODE_IN_CALL
        assertFalse(gate.allowsSpokenReadout())
        bridge.mode = AudioManager.MODE_IN_COMMUNICATION
        assertFalse(gate.allowsSpokenReadout())
        bridge.mode = AudioManager.MODE_RINGTONE
        assertFalse(gate.allowsSpokenReadout())
        bridge.mode = AudioManager.MODE_NORMAL
        assertTrue(gate.allowsSpokenReadout())

        // Silent and Vibrate ringer modes block spoken readout.
        bridge.ringer = AudioManager.RINGER_MODE_SILENT
        assertFalse(gate.allowsSpokenReadout())
        bridge.ringer = AudioManager.RINGER_MODE_VIBRATE
        assertFalse(gate.allowsSpokenReadout())
        bridge.ringer = AudioManager.RINGER_MODE_NORMAL
        assertTrue(gate.allowsSpokenReadout())

        // OS Do Not Disturb interruption filters block spoken readout.
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        assertFalse(gate.allowsSpokenReadout())
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE
        assertFalse(gate.allowsSpokenReadout())
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALARMS
        assertFalse(gate.allowsSpokenReadout())
        bridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL
        assertTrue(gate.allowsSpokenReadout())
    }

    @Test
    fun osCallSilentAndDndSuppressSpokenReadoutEnqueueAndDrain() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val policyBridge = FakePolicyBridge()
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val (coordinator, _, focus) = createCoordinator(
            tts = tts,
            focusBridge = focusBridge,
            policyGate = policyGate,
        )

        // External call suppresses enqueueing.
        policyBridge.mode = AudioManager.MODE_IN_CALL
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Alex", text = "During call", timestampMs = 1_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertEquals(0, tts.spoken.size)
        assertFalse(focus.isSpokenReadoutFocusActive)

        // Silent ringer mode suppresses enqueueing.
        policyBridge.mode = AudioManager.MODE_NORMAL
        policyBridge.ringer = AudioManager.RINGER_MODE_SILENT
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 2L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Alex", text = "During silent", timestampMs = 2_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertEquals(0, tts.spoken.size)

        // OS Do Not Disturb suppresses enqueueing.
        policyBridge.ringer = AudioManager.RINGER_MODE_NORMAL
        policyBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 3L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Alex", text = "During DND", timestampMs = 3_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertEquals(0, tts.spoken.size)

        // Restoring normal policy allows playback; even with touch sound effects disabled.
        policyBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL
        policyBridge.soundEffects = false
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 4L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Alex", text = "First allowed", timestampMs = 4_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 5L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Bob", text = "Queued second", timestampMs = 4_100L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertEquals(1, tts.spoken.size)
        assertEquals(1, coordinator.state.value.queueDepth)

        // Policy becomes blocked before the first utterance completes -> drainNext aborts and abandons focus.
        policyBridge.ringer = AudioManager.RINGER_MODE_SILENT
        tts.completeLatest()
        assertEquals(1, tts.spoken.size)
        assertFalse(coordinator.state.value.isSpeaking)
        assertFalse(focus.isSpokenReadoutFocusActive)
    }

    @Test
    fun observerShutdownPolicyNotificationDoesNotRewarmIdleCache() {
        val bridge = SystemAudioPolicyGate.AndroidPolicyBridge(
            audioModeProvider = { AudioManager.MODE_NORMAL },
            ringerModeProvider = { AudioManager.RINGER_MODE_NORMAL },
            interruptionFilterProvider = { NotificationManager.INTERRUPTION_FILTER_ALL },
            soundEffectsEnabledProvider = { true },
            refreshExecutor = java.util.concurrent.Executor { it.run() },
            sdkInt = 34,
        )
        val gate = SystemAudioPolicyGate(bridge)
        val (coordinator, _, _) = createCoordinator(policyGate = gate)
        gate.startObserving()
        gate.warmUpAsync()
        assertTrue(gate.policyState.value.isCacheWarm)

        gate.stopObserving()
        assertFalse(gate.policyState.value.isCacheWarm)
        coordinator.onSystemAudioPolicyChanged()
        assertFalse(gate.isObserving)
        assertFalse(gate.policyState.value.isCacheWarm)

        // A real observer restart still refreshes normally.
        gate.startObserving()
        gate.warmUpAsync()
        assertTrue(gate.policyState.value.isCacheWarm)
        gate.stopObserving()
    }

    @Test
    fun midUtteranceOsPolicyChangeStopsActiveSpeechAndReleasesFocus() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val policyBridge = FakePolicyBridge()
        val policyGate = SystemAudioPolicyGate(policyBridge)
        val (coordinator, _, focus) = createCoordinator(
            tts = tts,
            focusBridge = focusBridge,
            policyGate = policyGate,
        )

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Mia", text = "Active speech", timestampMs = 1_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertTrue(coordinator.state.value.isSpeaking)
        assertTrue(focus.isSpokenReadoutFocusActive)

        // Policy notification while still allowed must not interrupt active speech.
        coordinator.onSystemAudioPolicyChanged()
        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(0, tts.stopCount)
        assertTrue(focus.isSpokenReadoutFocusActive)

        // OS switches to external call mode mid-utterance -> stops TTS and abandons focus immediately.
        policyBridge.mode = AudioManager.MODE_IN_COMMUNICATION
        coordinator.onSystemAudioPolicyChanged()
        assertFalse(coordinator.state.value.isSpeaking)
        assertEquals(1, tts.stopCount)
        assertFalse(focus.isSpokenReadoutFocusActive)
    }

    @Test
    fun noisyOutputHeadsetDisconnectStopsSpeechClearsQueueAndReleasesFocusWhenHeadsetOnly() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val (coordinator, _, focus) = createCoordinator(
            tts = tts,
            focusBridge = focusBridge,
            settings = { enabledSettings(headsetOnly = true) },
            headsetConnected = { true },
        )

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Sam", text = "Active headset readout", timestampMs = 1_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 2L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Dana", text = "Queued headset readout", timestampMs = 1_100L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(1, coordinator.state.value.queueDepth)
        assertTrue(focus.isSpokenReadoutFocusActive)

        coordinator.onAudioBecomingNoisy()
        assertFalse(coordinator.state.value.isSpeaking)
        assertEquals(0, coordinator.state.value.queueDepth)
        assertEquals(1, tts.stopCount)
        assertFalse(focus.isSpokenReadoutFocusActive)
    }

    @Test
    fun noisyOutputDoesNotInterruptIntentionalSpeakerPlaybackWhenHeadsetOnlyIsFalse() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val (coordinator, _, focus) = createCoordinator(
            tts = tts,
            focusBridge = focusBridge,
            settings = { enabledSettings(headsetOnly = false) },
            headsetConnected = { false },
        )

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Sam", text = "Speaker readout", timestampMs = 1_000L),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 2L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Dana", text = "Queued speaker readout", timestampMs = 1_100L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(1, coordinator.state.value.queueDepth)
        assertTrue(focus.isSpokenReadoutFocusActive)

        coordinator.onAudioBecomingNoisy()
        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(1, coordinator.state.value.queueDepth)
        assertEquals(0, tts.stopCount)
        assertTrue(focus.isSpokenReadoutFocusActive)
    }

    @Test
    fun vipImSpokenReadoutBypassesSlBusyAndAndroidDndWhileStillRespectingCallsAndSilentVibrateRinger() {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
        val policyBridge = FakePolicyBridge(
            interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY,
        )
        val policyGate = SystemAudioPolicyGate(policyBridge)
        var slBusy = true
        val (coordinator, _, focus) = createCoordinator(
            tts = tts,
            focusBridge = focusBridge,
            policyGate = policyGate,
            dnd = { slBusy },
        )

        // Non-VIP IM is suppressed under SL Busy + Android OS DND.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 1L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Regular", text = "Blocked under DND", timestampMs = 1_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED, respectDoNotDisturb = true),
            ),
        )
        assertEquals(0, tts.spoken.size)

        // VIP IM (respectDoNotDisturb = false) speaks through both SL Busy and Android OS DND.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 2L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Partner VIP", text = "Urgent VIP ping", timestampMs = 2_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED, respectDoNotDisturb = false),
            ),
        )
        assertEquals(1, tts.spoken.size)
        assertTrue(tts.spoken[0].text.contains("Urgent VIP ping"))
        assertTrue(coordinator.state.value.isSpeaking)
        assertTrue(focus.isSpokenReadoutFocusActive)

        // Policy callback while still in OS DND must not interrupt active VIP spoken readout.
        policyBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_NONE
        coordinator.onSystemAudioPolicyChanged()
        assertTrue(coordinator.state.value.isSpeaking)
        assertEquals(0, tts.stopCount)

        // Switching to OS Silent ringer mode stops active VIP spoken readout immediately.
        policyBridge.ringer = AudioManager.RINGER_MODE_SILENT
        coordinator.onSystemAudioPolicyChanged()
        assertFalse(coordinator.state.value.isSpeaking)
        assertEquals(1, tts.stopCount)
        assertFalse(focus.isSpokenReadoutFocusActive)

        // Silent, Vibrate, and active call modes block new VIP spoken readouts even with respectDoNotDisturb = false.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 3L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Partner VIP", text = "During silent", timestampMs = 3_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED, respectDoNotDisturb = false),
            ),
        )
        policyBridge.ringer = AudioManager.RINGER_MODE_VIBRATE
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 4L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Partner VIP", text = "During vibrate", timestampMs = 4_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED, respectDoNotDisturb = false),
            ),
        )
        policyBridge.ringer = AudioManager.RINGER_MODE_NORMAL
        policyBridge.mode = AudioManager.MODE_IN_CALL
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 5L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Partner VIP", text = "During call", timestampMs = 5_000L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED, respectDoNotDisturb = false),
            ),
        )
        assertEquals(1, tts.spoken.size)

        // Mixed queue when OS DND activates: non-VIP queued item is skipped while queued VIP IM still drains and speaks.
        policyBridge.mode = AudioManager.MODE_NORMAL
        policyBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_ALL
        slBusy = false
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 6L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Nearby", text = "First local", timestampMs = 6_000L),
                classification = classification(AlertPriority.NORMAL, UiSoundEffect.CHAT_MESSAGE, respectDoNotDisturb = true),
            ),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 7L, kind = ChatKind.LOCAL, fromId = UUID.randomUUID(), fromName = "Nearby 2", text = "Queued non-VIP", timestampMs = 6_100L),
                classification = classification(AlertPriority.NORMAL, UiSoundEffect.CHAT_MESSAGE, respectDoNotDisturb = true),
            ),
        )
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(id = 8L, kind = ChatKind.IM, fromId = UUID.randomUUID(), fromName = "Partner VIP", text = "Queued VIP", timestampMs = 6_200L),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED, respectDoNotDisturb = false),
            ),
        )
        assertEquals(2, tts.spoken.size)
        assertEquals(2, coordinator.state.value.queueDepth)

        // OS DND turns on while non-VIP local chat is speaking -> active non-VIP stops, queued non-VIP is skipped, queued VIP speaks.
        policyBridge.interruptionFilter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        coordinator.onSystemAudioPolicyChanged()
        assertEquals(3, tts.spoken.size)
        assertTrue(tts.spoken[2].text.contains("Queued VIP"))
    }

    @Test
    fun explicitBriefingUsesConfiguredVolumeEvenWhenLiveReadoutIsDisabled() {
        val tts = FakeTtsEngine()
        val disabledSettings = AudioSettings(
            spokenReadoutEnabled = false,
            spokenReadoutVolume = 0.72f,
            spokenReadoutHeadsetOnly = true,
        )
        assertEquals(0f, disabledSettings.effectiveSpokenReadoutVolume, 0.0001f)
        assertEquals(0.72f, disabledSettings.effectiveExplicitBriefingVolume, 0.0001f)

        val (coordinator, _, _) = createCoordinator(
            tts = tts,
            settings = { disabledSettings },
            headsetConnected = { false },
        )

        // Regular live readout remains disabled when spokenReadoutEnabled is false.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Alice",
                    text = "Live chat",
                    timestampMs = 1_000L,
                ),
                classification = classification(AlertPriority.NORMAL),
            ),
        )
        assertTrue(tts.spoken.isEmpty())

        // Explicit briefing plays at spokenReadoutVolume instead of 0f.
        val accepted = coordinator.enqueueBriefingItem(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.HIGH,
                rawText = "Briefing update",
                isExplicitBriefing = true,
            ),
        )
        assertTrue(accepted)
        assertEquals(1, tts.spoken.size)
        assertEquals(0.72f, tts.spoken.single().volume, 0.0001f)
    }

    @Test
    fun preRedactedExplicitBriefingPreservesPrivacyNoticeWhileLiveAndUnredactedStillRedact() {
        val tts = FakeTtsEngine()
        val (coordinator, _, _) = createCoordinator(
            tts = tts,
            privacyShield = { true },
        )

        // Pre-redacted explicit briefing keeps normalized rawText without sender metadata.
        assertTrue(
            coordinator.enqueueBriefingItem(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.LOCAL_CHAT,
                    priority = AlertPriority.HIGH,
                    rawText = "  Privacy Shield is active.   Private messages are hidden. ",
                    senderName = "ShouldBeStripped",
                    isExplicitBriefing = true,
                    preRedacted = true,
                ),
            ),
        )
        assertEquals(1, tts.spoken.size)
        assertEquals("Privacy Shield is active. Private messages are hidden.", tts.spoken[0].text)
        assertNull(tts.spoken[0].localeTag)
        tts.completeLatest()

        // Unredacted explicit briefing (preRedacted = false) still goes through PrivacyShieldPolicy.
        assertTrue(
            coordinator.enqueueBriefingItem(
                SpokenReadoutItem(
                    channel = SpokenReadoutChannel.LOCAL_CHAT,
                    priority = AlertPriority.HIGH,
                    rawText = "Secret local content",
                    senderName = "SecretSender",
                    isExplicitBriefing = true,
                    preRedacted = false,
                ),
            ),
        )
        assertEquals(2, tts.spoken.size)
        assertEquals("New local message", tts.spoken[1].text)
        tts.completeLatest()

        // Live readout with preRedacted = true is NOT exempt from PrivacyShieldPolicy.
        coordinator.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Secret live content",
                senderName = "SecretSender",
                isExplicitBriefing = false,
                preRedacted = true,
            ),
        )
        assertEquals(3, tts.spoken.size)
        assertEquals("New local message", tts.spoken[2].text)
    }

    @Test
    fun onInterruptedFiresForSkipMuteClearReleaseInitFailureAndDrainAbortPaths() {
        // 1. skipCurrent invokes onInterrupted for the active utterance.
        val skipTts = FakeTtsEngine()
        val (skipCoord, _, _) = createCoordinator(tts = skipTts)
        var skipInterrupted = 0
        skipCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "First",
                onInterrupted = { skipInterrupted++ },
            ),
        )
        skipCoord.skipCurrent()
        assertEquals(1, skipInterrupted)

        // 2. setMuted(true) invokes onInterrupted for both active and queued utterances.
        val muteTts = FakeTtsEngine()
        val (muteCoord, _, _) = createCoordinator(tts = muteTts)
        var muteActiveInterrupted = 0
        var muteQueuedInterrupted = 0
        muteCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Active",
                onInterrupted = { muteActiveInterrupted++ },
            ),
        )
        muteCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Queued",
                onInterrupted = { muteQueuedInterrupted++ },
            ),
        )
        muteCoord.setMuted(true)
        assertEquals(1, muteActiveInterrupted)
        assertEquals(1, muteQueuedInterrupted)

        // 3. clearQueue (stopAndClearInternal) invokes onInterrupted for active and queued utterances.
        val clearTts = FakeTtsEngine()
        val (clearCoord, _, _) = createCoordinator(tts = clearTts)
        var clearActiveInterrupted = 0
        var clearQueuedInterrupted = 0
        clearCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Active",
                onInterrupted = { clearActiveInterrupted++ },
            ),
        )
        clearCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Queued",
                onInterrupted = { clearQueuedInterrupted++ },
            ),
        )
        clearCoord.clearQueue()
        assertEquals(1, clearActiveInterrupted)
        assertEquals(1, clearQueuedInterrupted)

        // 4. release invokes onInterrupted for active and queued utterances.
        val releaseTts = FakeTtsEngine()
        val (releaseCoord, _, _) = createCoordinator(tts = releaseTts)
        var releaseActiveInterrupted = 0
        var releaseQueuedInterrupted = 0
        releaseCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Active",
                onInterrupted = { releaseActiveInterrupted++ },
            ),
        )
        releaseCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Queued",
                onInterrupted = { releaseQueuedInterrupted++ },
            ),
        )
        releaseCoord.release()
        assertEquals(1, releaseActiveInterrupted)
        assertEquals(1, releaseQueuedInterrupted)

        // 5. ensureEngineInitialized non-READY (UNAVAILABLE and LANGUAGE_MISSING) invokes onInterrupted.
        val unavailTts = FakeTtsEngine(initStatus = SpokenReadoutEngineStatus.UNAVAILABLE)
        val (unavailCoord, _, _) = createCoordinator(tts = unavailTts)
        var unavailInterrupted = 0
        val _ = unavailCoord.enqueueBriefingItem(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.HIGH,
                rawText = "Briefing",
                onInterrupted = { unavailInterrupted++ },
            ),
        )
        assertEquals(1, unavailInterrupted)

        val missingLangTts = FakeTtsEngine(initStatus = SpokenReadoutEngineStatus.LANGUAGE_MISSING)
        val (missingLangCoord, _, _) = createCoordinator(tts = missingLangTts)
        var missingLangInterrupted = 0
        val _ = missingLangCoord.enqueueBriefingItem(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.HIGH,
                rawText = "Briefing",
                onInterrupted = { missingLangInterrupted++ },
            ),
        )
        assertEquals(1, missingLangInterrupted)

        // 6. drainNext DND-dropped path invokes onInterrupted.
        val dndTts = FakeTtsEngine()
        var slDnd = false
        val (dndCoord, _, _) = createCoordinator(tts = dndTts, dnd = { slDnd })
        var dndDroppedInterrupted = 0
        dndCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Active",
                respectDoNotDisturb = false,
            ),
        )
        dndCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.NORMAL,
                rawText = "Will be dropped by DND",
                respectDoNotDisturb = true,
                onInterrupted = { dndDroppedInterrupted++ },
            ),
        )
        slDnd = true
        dndTts.completeLatest()
        assertEquals(1, dndDroppedInterrupted)

        // 7. drainNext focus-denied path invokes onInterrupted.
        val deniedBridge = FakeFocusBridge().apply {
            nextSpokenResult = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        }
        val (deniedCoord, _, _) = createCoordinator(focusBridge = deniedBridge)
        var focusDeniedInterrupted = 0
        deniedCoord.enqueue(
            SpokenReadoutItem(
                channel = SpokenReadoutChannel.LOCAL_CHAT,
                priority = AlertPriority.HIGH,
                rawText = "Denied",
                onInterrupted = { focusDeniedInterrupted++ },
            ),
        )
        assertEquals(1, focusDeniedInterrupted)
    }
}
