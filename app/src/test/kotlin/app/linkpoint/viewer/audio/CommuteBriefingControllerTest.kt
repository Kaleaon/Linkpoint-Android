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
        val onDone: (String) -> Unit,
        val onError: (String, Int) -> Unit,
    )

    private class FakeTtsEngine : SpokenReadoutTtsEngine {
        val spoken = mutableListOf<SpokenRecord>()
        var stopCount = 0

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            onReady(SpokenReadoutEngineStatus.READY)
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

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        var spokenRequestCount = 0
        var spokenAbandonCount = 0

        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus(token: Long) = Unit

        override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int {
            spokenRequestCount++
            return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        override fun abandonSpokenReadoutFocus(token: Long) {
            spokenAbandonCount++
        }

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonMediaFocus(token: Long) = Unit
    }

    private fun createEnvironment(
        digests: Map<String, ChatDigestUiState>,
        privacyShieldActive: () -> Boolean = { false },
        hideLocationActive: () -> Boolean = { false },
        masterMuted: () -> Boolean = { false },
    ): Triple<CommuteBriefingController, FakeTtsEngine, AppAudioFocusCoordinator> {
        val tts = FakeTtsEngine()
        val focusBridge = FakeFocusBridge()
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
            isPrivacyShieldActive = privacyShieldActive,
            isHeadsetConnected = { false },
        )
        val controller = CommuteBriefingController(
            digestStatesProvider = { digests },
            spokenReadout = spokenReadout,
            isPrivacyShieldActive = privacyShieldActive,
            isHideLocationActive = hideLocationActive,
            isMasterMuted = masterMuted,
        )
        return Triple(controller, tts, focusCoordinator)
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
    fun masterMuteBlocksBriefingStart() {
        val localKey = ChatIntelligenceController.localThreadKey()
        val digests = linkedMapOf<String, ChatDigestUiState>(
            localKey to digestState(localKey, ChatDigestBullet.RawText("Hello world")),
        )
        val (controller, tts, _) = createEnvironment(
            digests = digests,
            masterMuted = { true },
        )

        assertFalse(controller.startOrResume())
        assertTrue(tts.spoken.isEmpty())
        assertFalse(controller.state.value.isActive)
    }
}
