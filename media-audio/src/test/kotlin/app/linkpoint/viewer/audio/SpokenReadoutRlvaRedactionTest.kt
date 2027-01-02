package app.linkpoint.viewer.audio

import android.media.AudioManager
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.AlertBackgroundChannel
import app.linkpoint.viewer.AlertClassification
import app.linkpoint.viewer.AlertPriority
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.RadarAlertStrings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.UUID

class SpokenReadoutRlvaRedactionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class SpokenRecord(
        val utteranceId: String,
        val text: String,
        val onDone: (String) -> Unit,
    )

    private class FakeTtsEngine : SpokenReadoutTtsEngine {
        val spoken = mutableListOf<SpokenRecord>()

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            onReady(SpokenReadoutEngineStatus.READY)
        }

        override fun refreshLocale(locale: Locale?): SpokenReadoutEngineStatus? = SpokenReadoutEngineStatus.READY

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
            spoken += SpokenRecord(utteranceId = utteranceId, text = text, onDone = onDone)
            return true
        }

        fun completeLatest() {
            val latest = spoken.lastOrNull() ?: return
            latest.onDone(latest.utteranceId)
        }

        override fun stop() = Unit

        override fun shutdown() = Unit
    }

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus(token: Long) = Unit

        override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonSpokenReadoutFocus(token: Long) = Unit

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonMediaFocus(token: Long) = Unit
    }

    private fun classification(
        priority: AlertPriority = AlertPriority.NORMAL,
        effect: UiSoundEffect = UiSoundEffect.CHAT_MESSAGE,
    ): AlertClassification = AlertClassification(
        soundEffect = effect,
        priority = priority,
        backgroundChannel = AlertBackgroundChannel.LOCAL_CHAT,
        respectDoNotDisturb = true,
    )

    private fun enabledSettings(): AudioSettings = AudioSettings(
        spokenReadoutEnabled = true,
        spokenReadoutHeadsetOnly = false,
        spokenReadoutLocalChat = true,
        spokenReadoutPrivateIm = true,
        spokenReadoutGroupChat = true,
        spokenReadoutRadarAlerts = true,
        spokenReadoutScriptDialogs = true,
    )

    private fun createCoordinator(
        tts: FakeTtsEngine = FakeTtsEngine(),
        privacyShield: () -> Boolean = { false },
        canShowRadarNames: () -> Boolean = { true },
        canShowRadarLocation: () -> Boolean = { true },
        canShowNameFor: (UUID?) -> Boolean = { canShowRadarNames() },
        redactedResidentNameProvider: () -> String = { PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME },
        clockMs: () -> Long = { 10_000L },
    ): Pair<SpokenReadoutCoordinator, FakeTtsEngine> {
        val coordinator = SpokenReadoutCoordinator(
            engine = tts,
            audioFocusCoordinator = AppAudioFocusCoordinator(FakeFocusBridge()),
            settingsProvider = { enabledSettings() },
            isPrivacyShieldActive = privacyShield,
            isHeadsetConnected = { true },
            radarStringsProvider = { RadarAlertStrings() },
            canShowRadarNames = canShowRadarNames,
            canShowRadarLocation = canShowRadarLocation,
            clockMs = clockMs,
            canShowNameFor = canShowNameFor,
            redactedResidentNameProvider = redactedResidentNameProvider,
        )
        return coordinator to tts
    }

    @Test
    fun showNamesRestrictionRedactsAllChatChannelsAndRadarWithPrivacyShieldOff() {
        val rlva = RlvaEngine().apply {
            enabled = true
            val _ = processCommand(UUID.randomUUID(), "Relay", "@shownames=n")
        }
        val (coordinator, tts) = createCoordinator(
            canShowNameFor = { id -> rlva.canShowNames(id) },
            redactedResidentNameProvider = { "Resident" },
        )

        val aliceId = UUID.randomUUID()
        val bobId = UUID.randomUUID()
        val carolId = UUID.randomUUID()
        val daveId = UUID.randomUUID()
        val eveId = UUID.randomUUID()

        // Local chat
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = aliceId,
                    fromName = "Alice Resident",
                    text = "Hello local",
                    timestampMs = 1_000L,
                ),
                classification = classification(),
            ),
        )
        assertEquals("Resident: Hello local", tts.spoken.last().text)
        tts.completeLatest()

        // Private IM
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = bobId,
                    fromName = "Bob Secret",
                    text = "Private ping",
                    sessionId = bobId,
                    timestampMs = 2_000L,
                ),
                classification = classification(AlertPriority.HIGH, UiSoundEffect.IM_RECEIVED),
            ),
        )
        assertEquals("Resident: Private ping", tts.spoken.last().text)
        tts.completeLatest()

        // Group chat
        coordinator.onAlertEvent(
            SpokenAlertEvent.GroupChat(
                entry = GroupChatEntry(
                    id = 3L,
                    groupId = UUID.randomUUID(),
                    fromId = carolId,
                    fromName = "Carol Groupie",
                    text = "Group update",
                    timestampMs = 3_000L,
                ),
                classification = classification(),
            ),
        )
        assertEquals("Resident: Group update", tts.spoken.last().text)
        tts.completeLatest()

        // Conference chat
        coordinator.onAlertEvent(
            SpokenAlertEvent.ConferenceChat(
                entry = ConferenceChatEntry(
                    id = 4L,
                    sessionId = UUID.randomUUID(),
                    fromId = daveId,
                    fromName = "Dave Conf",
                    text = "Conference note",
                    timestampMs = 4_000L,
                ),
                classification = classification(AlertPriority.HIGH),
            ),
        )
        assertEquals("Resident: Conference note", tts.spoken.last().text)
        tts.completeLatest()

        // Radar presence
        coordinator.onAlertEvent(
            SpokenAlertEvent.RadarPresence(
                event = RadarPresenceEvent(
                    avatarId = eveId,
                    displayName = "Eve Radar",
                    zone = RadarPresenceZone.CHAT_RANGE,
                    transition = RadarPresenceTransition.ENTER,
                    distanceMeters = 12.0,
                    timestampMs = 5_000L,
                ),
                classification = classification(),
            ),
        )
        assertEquals("Someone entered chat range (12m)", tts.spoken.last().text)
        assertFalse(tts.spoken.last().text.contains("Eve"))
    }

    @Test
    fun perAvatarShowNamesExceptionSpeaksExemptedResidentAndRedactsOthers() {
        val exemptId = UUID.randomUUID()
        val hiddenId = UUID.randomUUID()
        val issuerId = UUID.randomUUID()
        val rlva = RlvaEngine().apply {
            enabled = true
            val _ = processCommand(issuerId, "Relay", "@shownames=n,shownames:$exemptId=add")
        }
        val (coordinator, tts) = createCoordinator(
            canShowNameFor = { id -> rlva.canShowNames(id) },
        )

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 10L,
                    kind = ChatKind.LOCAL,
                    fromId = exemptId,
                    fromName = "Trusted Friend",
                    text = "Over here",
                    timestampMs = 1_000L,
                ),
                classification = classification(),
            ),
        )
        assertEquals("Trusted Friend: Over here", tts.spoken.last().text)
        tts.completeLatest()

        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 11L,
                    kind = ChatKind.LOCAL,
                    fromId = hiddenId,
                    fromName = "Hidden Stranger",
                    text = "Secret wave",
                    timestampMs = 2_000L,
                ),
                classification = classification(),
            ),
        )
        assertEquals("Resident: Secret wave", tts.spoken.last().text)
        tts.completeLatest()

        // Radar also honors per-avatar exception
        coordinator.onAlertEvent(
            SpokenAlertEvent.RadarPresence(
                event = RadarPresenceEvent(
                    avatarId = exemptId,
                    displayName = "Trusted Friend",
                    zone = RadarPresenceZone.CHAT_RANGE,
                    transition = RadarPresenceTransition.ENTER,
                    distanceMeters = 8.0,
                    timestampMs = 3_000L,
                ),
                classification = classification(),
            ),
        )
        assertEquals("Trusted Friend entered chat range (8m)", tts.spoken.last().text)
    }

    @Test
    fun objectImScriptDialogAndOutgoingSelfStayUnredactedUnderShowNamesRestriction() {
        val (coordinator, tts) = createCoordinator(
            canShowNameFor = { false },
        )

        // Scripted object IM
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 20L,
                    kind = ChatKind.OBJECT_IM,
                    fromId = UUID.randomUUID(),
                    fromName = "Security Orb",
                    text = "Please leave the parcel",
                    timestampMs = 1_000L,
                ),
                classification = classification(AlertPriority.HIGH),
            ),
        )
        assertEquals("Security Orb: Please leave the parcel", tts.spoken.last().text)
        tts.completeLatest()

        // Outgoing self message
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 21L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "My Avatar",
                    text = "Self echo",
                    outgoing = true,
                    timestampMs = 2_000L,
                ),
                classification = classification(),
            ),
        )
        assertEquals("My Avatar: Self echo", tts.spoken.last().text)
        tts.completeLatest()

        // ScriptDialogAlert
        coordinator.onAlertEvent(
            SpokenAlertEvent.ScriptDialogAlert(
                dialog = ScriptDialog(
                    objectId = UUID.randomUUID(),
                    objectName = "Greeter Terminal",
                    ownerName = "Admin Bot",
                    message = "Welcome aboard",
                    channel = 42,
                    imageId = UUID.randomUUID(),
                    buttons = listOf("Yes", "No"),
                ),
                classification = classification(AlertPriority.CRITICAL, UiSoundEffect.ALERT),
            ),
        )
        assertTrue(tts.spoken.last().text.contains("Greeter Terminal"))
    }

    @Test
    fun coalescingReusesRedactedLabelForSameSenderIdAndNeverMergesAnonymousSenders() {
        var now = 10_000L
        val (coordinator, tts) = createCoordinator(
            canShowNameFor = { false },
            redactedResidentNameProvider = { "Résident" },
            clockMs = { now },
        )

        // Occupy TTS with an active utterance so subsequent items queue and exercise tryCoalesceLocked.
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Blocker",
                    text = "First active",
                    timestampMs = now,
                ),
                classification = classification(),
            ),
        )
        assertEquals(1, tts.spoken.size)
        assertEquals("Résident: First active", tts.spoken[0].text)

        // Two rapid messages from the SAME senderId -> coalesce with the redacted label.
        val sameSenderId = UUID.randomUUID()
        now += 500L
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 2L,
                    kind = ChatKind.LOCAL,
                    fromId = sameSenderId,
                    fromName = "Alice",
                    text = "Part one",
                    timestampMs = now,
                ),
                classification = classification(),
            ),
        )
        now += 500L
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 3L,
                    kind = ChatKind.LOCAL,
                    fromId = sameSenderId,
                    fromName = "Alice",
                    text = "Part two",
                    timestampMs = now,
                ),
                classification = classification(),
            ),
        )

        // Two rapid messages from DIFFERENT senders with null senderId -> must NOT merge!
        now += 500L
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 4L,
                    kind = ChatKind.LOCAL,
                    fromId = null,
                    fromName = "Bob",
                    text = "From Bob",
                    timestampMs = now,
                ),
                classification = classification(),
            ),
        )
        now += 500L
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 5L,
                    kind = ChatKind.LOCAL,
                    fromId = null,
                    fromName = "Carol",
                    text = "From Carol",
                    timestampMs = now,
                ),
                classification = classification(),
            ),
        )

        // Drain queued utterances.
        tts.completeLatest()
        assertEquals("Résident: Part one. Part two", tts.spoken[1].text)
        tts.completeLatest()
        assertEquals("Résident: From Bob", tts.spoken[2].text)
        tts.completeLatest()
        assertEquals("Résident: From Carol", tts.spoken[3].text)
        assertEquals(4, tts.spoken.size)
    }

    @Test
    fun liftingShowNamesRestrictionRestoresRealNamesImmediately() {
        val issuerId = UUID.randomUUID()
        val rlva = RlvaEngine().apply {
            enabled = true
            val _ = processCommand(issuerId, "Relay", "@shownames=n")
        }
        val (coordinator, tts) = createCoordinator(
            canShowNameFor = { id -> rlva.canShowNames(id) },
        )

        val senderId = UUID.randomUUID()
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 30L,
                    kind = ChatKind.LOCAL,
                    fromId = senderId,
                    fromName = "Nova",
                    text = "While restricted",
                    timestampMs = 1_000L,
                ),
                classification = classification(),
            ),
        )
        assertEquals("Resident: While restricted", tts.spoken.last().text)
        tts.completeLatest()

        val _ = rlva.processCommand(issuerId, "Relay", "@shownames=y")
        coordinator.onAlertEvent(
            SpokenAlertEvent.Chat(
                entry = ChatEntry(
                    id = 31L,
                    kind = ChatKind.LOCAL,
                    fromId = senderId,
                    fromName = "Nova",
                    text = "After restriction lifted",
                    timestampMs = 2_000L,
                ),
                classification = classification(),
            ),
        )
        assertEquals("Nova: After restriction lifted", tts.spoken.last().text)
    }
}
