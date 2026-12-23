package app.linkpoint.viewer.voice

import app.linkpoint.core.audio.Listener
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.audio.SoundRadarTracker
import app.linkpoint.viewer.audio.SoundRadarVoiceCaption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class VoiceCaptionSpatialStateTest {

    private class FakeRecognizer : VoiceCaptionRecognizerClient {
        var callback: VoiceCaptionRecognizerCallback? = null

        override fun start(ringBuffer: VoiceCaptionPcmRingBuffer, callback: VoiceCaptionRecognizerCallback) {
            this.callback = callback
        }

        override fun start(
            ringBuffer: VoiceCaptionPcmRingBuffer,
            callback: VoiceCaptionRecognizerCallback,
            languageTagOverride: String?,
        ) {
            this.callback = callback
        }

        override fun stop() = Unit
        override fun release() = Unit
    }

    @Test
    fun perSpeakerMapTracksLivePartialOverRecentFinalAndBoundsWindow() {
        var nowTimeMs = 10_000L
        val recognizer = FakeRecognizer()
        val speakerA = UUID.randomUUID()
        val speakerB = UUID.randomUUID()
        val names = mapOf(speakerA to "Aria Vance", speakerB to "Kai Lin")

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { id -> names[id] ?: "Resident" },
            clockMs = { nowTimeMs },
            initialEnabled = true,
            initialLayoutMode = VoiceCaptionLayoutMode.BOTH,
        )
        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)

        // Speaker A finalizes a sentence.
        controller.onParticipantsUpdated(mapOf(speakerA to VoiceParticipant(speakerA, level = 0.8f, speaking = true)))
        recognizer.callback?.onFinalCaption("Meet at the stage")
        assertEquals("Meet at the stage", controller.state.value.activeCaptionsBySpeaker[speakerA]?.text)
        assertTrue(controller.state.value.activeCaptionsBySpeaker[speakerA]?.isFinal == true)

        // Speaker B starts speaking a live partial; both speakers are tracked independently.
        nowTimeMs += 1_000L
        controller.onParticipantsUpdated(mapOf(speakerB to VoiceParticipant(speakerB, level = 0.9f, speaking = true)))
        recognizer.callback?.onPartialCaption("Heading over now")
        val both = controller.state.value.activeSpeakerCaptions(nowMs = nowTimeMs)
        assertEquals(2, both.size)
        assertEquals("Meet at the stage", both[speakerA]?.text)
        assertEquals("Heading over now", both[speakerB]?.text)
        assertFalse(both[speakerB]?.isFinal ?: true)

        // Speaker A starts a new live partial; live partial overrides their recent finalized segment.
        nowTimeMs += 500L
        controller.onParticipantsUpdated(mapOf(speakerA to VoiceParticipant(speakerA, level = 0.95f, speaking = true)))
        recognizer.callback?.onPartialCaption("Grab the spotlight")
        val updated = controller.state.value.activeSpeakerCaptions(nowMs = nowTimeMs)
        assertEquals("Grab the spotlight", updated[speakerA]?.text)
        assertFalse(updated[speakerA]?.isFinal ?: true)

        // After fade window expires, finalized captions are pruned from activeSpeakerCaptions.
        nowTimeMs += 20_000L
        val afterExpiry = controller.state.value.activeSpeakerCaptions(nowMs = nowTimeMs, maxAgeMs = 8_000L)
        assertEquals(1, afterExpiry.size)
        assertTrue(speakerA in afterExpiry)
    }

    @Test
    fun layoutModeIsIndependentFromDisplayModeAndFormattedTextRespectsTranslation() {
        val recognizer = FakeRecognizer()
        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { "Aria" },
            initialEnabled = true,
            initialDisplayMode = VoiceCaptionDisplayMode.BILINGUAL,
            initialLayoutMode = VoiceCaptionLayoutMode.SPATIAL_AND_EDGE,
        )
        assertEquals(VoiceCaptionLayoutMode.SPATIAL_AND_EDGE, controller.state.value.layoutMode)
        assertEquals(VoiceCaptionDisplayMode.BILINGUAL, controller.state.value.displayMode)

        controller.setLayoutMode(VoiceCaptionLayoutMode.BAR_ONLY)
        assertEquals(VoiceCaptionLayoutMode.BAR_ONLY, controller.state.value.layoutMode)
        assertEquals(VoiceCaptionDisplayMode.BILINGUAL, controller.state.value.displayMode)

        val segment = VoiceCaptionSegment(
            id = 1L,
            speakerId = UUID.randomUUID(),
            speakerName = "Aria",
            text = "こんにちは",
            timestampMs = 1_000L,
            isFinal = true,
            translatedText = "Hello",
        )
        assertEquals(
            "Hello",
            segment.formattedCaptionText(
                translationEnabled = true,
                displayMode = VoiceCaptionDisplayMode.TRANSLATED_ONLY,
            ),
        )
        assertEquals(
            "Hello\nこんにちは",
            segment.formattedCaptionText(
                translationEnabled = true,
                displayMode = VoiceCaptionDisplayMode.BILINGUAL,
                compact = false,
            ),
        )
        assertEquals(
            "Hello (こんにちは)",
            segment.formattedCaptionText(
                translationEnabled = true,
                displayMode = VoiceCaptionDisplayMode.BILINGUAL,
                compact = true,
            ),
        )
        assertEquals(
            "こんにちは",
            segment.formattedCaptionText(
                translationEnabled = false,
                displayMode = VoiceCaptionDisplayMode.BILINGUAL,
            ),
        )
    }

    @Test
    fun unpositionedFallbackLinesExcludesPositionedSpeakers() {
        val positionedId = UUID.randomUUID()
        val unpositionedId = UUID.randomUUID()
        val state = VoiceCaptionState(
            supported = true,
            enabled = true,
            active = true,
            layoutMode = VoiceCaptionLayoutMode.SPATIAL_AND_EDGE,
            segments = listOf(
                VoiceCaptionSegment(1L, positionedId, "Aria", "On screen", 1_000L, isFinal = true),
                VoiceCaptionSegment(2L, unpositionedId, "Kai", "No 3D position", 2_000L, isFinal = true),
            ),
        )
        val fallback = state.unpositionedFallbackLines(positionedSpeakerIds = setOf(positionedId))
        assertEquals(1, fallback.size)
        assertEquals(unpositionedId, fallback.single().speakerId)
        assertEquals("No 3D position", fallback.single().text)
    }

    @Test
    fun privacyShieldAndRlvaGateVoiceCaptionBubblesWithoutMutatingSavedPreference() {
        val inactive = PrivacyShieldState(manualEnabled = false)
        assertTrue(inactive.effectiveShowVoiceCaptionBubbles(savedShowVoiceCaptionBubbles = true, rlvaCanReceiveChat = true))
        assertFalse(inactive.effectiveShowVoiceCaptionBubbles(savedShowVoiceCaptionBubbles = false, rlvaCanReceiveChat = true))
        assertFalse(inactive.effectiveShowVoiceCaptionBubbles(savedShowVoiceCaptionBubbles = true, rlvaCanReceiveChat = false))

        val active = PrivacyShieldState(manualEnabled = true)
        assertFalse(active.effectiveShowVoiceCaptionBubbles(savedShowVoiceCaptionBubbles = true, rlvaCanReceiveChat = true))
    }

    @Test
    fun soundRadarTrackerEnrichesVoiceBlipsWithCaptionAndRespectsPrivacyGates() {
        val tracker = SoundRadarTracker()
        val scene = SceneStore()
        val speakerId = UUID.randomUUID()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 10L,
                        fullId = speakerId,
                        position = Vec3(100f, 90f, 30f),
                    ),
                ),
            ),
        )
        val listener = Listener(position = Vec3(100f, 100f, 30f), forward = Vec3(1f, 0f, 0f))
        val participants = mapOf(
            speakerId to VoiceParticipant(agentId = speakerId, level = 0.75f, speaking = true),
        )
        val captions = mapOf(
            speakerId to SoundRadarVoiceCaption(
                text = "Check out the fountain",
                timestampMs = 5_000L,
                isFinal = false,
                speakerName = "Aria Vance",
            ),
        )

        val enriched = tracker.update(
            listener = listener,
            activeSources = emptyList(),
            voiceParticipants = participants,
            scene = scene,
            selfId = null,
            mutedIds = emptySet(),
            nowMs = 5_000L,
            enabled = true,
            resolveSpeakerName = { "Aria Vance" },
            speakerCaptions = captions,
            allowSpeakerNames = true,
            allowVoiceCaptions = true,
        )
        val voiceBlip = enriched.single { it.kind == SoundRadarBlipKind.VOICE }
        assertEquals(speakerId, voiceBlip.sourceId)
        assertEquals("Aria Vance", voiceBlip.label)
        assertEquals("Check out the fountain", voiceBlip.captionText)
        assertTrue(voiceBlip.captionIsLive)

        // When @shownames=n / Privacy Shield blocks names and captions, both are redacted.
        val redacted = tracker.update(
            listener = listener,
            activeSources = emptyList(),
            voiceParticipants = participants,
            scene = scene,
            selfId = null,
            mutedIds = emptySet(),
            nowMs = 5_100L,
            enabled = true,
            resolveSpeakerName = { "Aria Vance" },
            speakerCaptions = captions,
            allowSpeakerNames = false,
            allowVoiceCaptions = false,
        )
        val redactedBlip = redacted.single { it.kind == SoundRadarBlipKind.VOICE }
        assertTrue(redactedBlip.label.isNullOrBlank())
        assertNull(redactedBlip.captionText)
        assertFalse(redactedBlip.captionIsLive)
    }
}
