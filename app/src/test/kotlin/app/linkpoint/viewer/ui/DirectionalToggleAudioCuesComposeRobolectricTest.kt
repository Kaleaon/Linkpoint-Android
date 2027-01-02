package app.linkpoint.viewer.ui

import android.Manifest
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.WavPcmParser
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.data.ImSnoozePreset
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.CapabilityTechnicalDetailsDisclosure
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DirectionalToggleAudioCuesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun makeSinePcm(durationSec: Int, amplitude: Int = 8_000): ShortArray {
        val sampleCount = WavPcmParser.SL_SAMPLE_RATE_HZ * durationSec
        return ShortArray(sampleCount) { i ->
            (amplitude * sin(2.0 * PI * 440.0 * i / WavPcmParser.SL_SAMPLE_RATE_HZ)).roundToInt().toShort()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun soundStudioChips_emitDirectionalToggleAudioAndExposeCheckboxSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val pcm = makeSinePcm(durationSec = 4)
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    MicSoundRecorderDialog(
                        onRecorded = { _, _ -> },
                        onMultiChunkExport = {},
                        onDismiss = {},
                        initialRecordedPcm = pcm,
                        initialClipName = "test_chime",
                        ioDispatcher = liveIoTestDispatcher(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val tags = listOf(
            "mic_studio_loop_btn",
            "mic_studio_fade_in_chip",
            "mic_studio_fade_out_chip",
            "mic_studio_normalize_chip",
        )
        for (tag in tags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

            captured.clear()
            val _ = node.performClick()
            composeRule.waitForIdle()
            assertEquals("Expected TOGGLE_ON when enabling $tag", listOf(UiInteractionSound.TOGGLE_ON), captured)
            val _ = node.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

            captured.clear()
            val _ = node.performClick()
            composeRule.waitForIdle()
            assertEquals("Expected TOGGLE_OFF when disabling $tag", listOf(UiInteractionSound.TOGGLE_OFF), captured)
            val _ = node.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        }
    }

    @Test
    fun spokenReadoutChannelsAndMute_emitDirectionalToggleAudioAndCheckboxSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousAudio = host.audioSettings.value
        val previousMuted = host.spokenReadout.state.value.isMuted
        val captured = mutableListOf<UiInteractionSound>()

        try {
            host.setAudio { it.copy(spokenReadoutEnabled = true) }
            host.spokenReadout.setMuted(false)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            SpokenReadoutPanel(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val channelTags = listOf(
                "sound_spoken_readout_channel_local_chat",
                "sound_spoken_readout_channel_private_im",
                "sound_spoken_readout_channel_group_chat",
                "sound_spoken_readout_channel_radar_alerts",
                "sound_spoken_readout_channel_script_dialogs",
            )
            for (tag in channelTags) {
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.performScrollTo()
                composeRule.waitForIdle()
                val initialState = node.fetchSemanticsNode().config[SemanticsProperties.ToggleableState]
                val _ = node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))

                val firstExpectedSound = if (initialState == ToggleableState.On) {
                    UiInteractionSound.TOGGLE_OFF
                } else {
                    UiInteractionSound.TOGGLE_ON
                }
                val secondExpectedSound = if (initialState == ToggleableState.On) {
                    UiInteractionSound.TOGGLE_ON
                } else {
                    UiInteractionSound.TOGGLE_OFF
                }

                captured.clear()
                val _ = node.performClick()
                composeRule.waitForIdle()
                assertEquals("Unexpected first toggle sound for $tag", listOf(firstExpectedSound), captured)

                captured.clear()
                val _ = node.performClick()
                composeRule.waitForIdle()
                assertEquals("Unexpected second toggle sound for $tag", listOf(secondExpectedSound), captured)
            }

            val muteNode = composeRule.onNodeWithTag("sound_spoken_readout_mute")
            val _ = muteNode.performScrollTo()
            composeRule.waitForIdle()

            captured.clear()
            val _ = muteNode.performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)

            captured.clear()
            val _ = muteNode.performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)
        } finally {
            host.setAudio { previousAudio }
            host.spokenReadout.setMuted(previousMuted)
        }
    }

    @Test
    fun parcelAudioBarExpandToggle_emitsDirectionalToggleAudio() {
        val captured = mutableListOf<UiInteractionSound>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    ParcelAudioBarContent(
                        audioState = ParcelAudioState(
                            activeMusicUrl = "https://radio.example.com/live",
                            music = StreamStatus.PLAYING,
                            musicMeta = StreamMeta(nowPlaying = "Track", station = "Station"),
                        ),
                        audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f),
                        compact = false,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expandToggle = composeRule.onNodeWithTag("parcel_audio_bar_expand_toggle")
        captured.clear()
        val _ = expandToggle.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)

        captured.clear()
        val _ = expandToggle.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)
    }

    @Test
    fun voiceParticipantMixerRowMuteButtons_emitDirectionalToggleAudio() {
        val speakerId = UUID.fromString("00000000-0000-0000-0000-000000000321")
        var participant by mutableStateOf(
            VoiceParticipant(agentId = speakerId, speaking = true, muted = false, level = 0.6f),
        )
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    ParticipantMixerRow(
                        participant = participant,
                        displayName = "Alex Resident",
                        volume = 0.8f,
                        onVolumeChange = {},
                        onToggleMute = {},
                        canModerate = true,
                        onModeratorToggleMute = { nextMuted ->
                            participant = participant.copy(muted = nextMuted)
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithContentDescription("Mute", substring = true).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)

        captured.clear()
        val _ = composeRule.onNodeWithContentDescription("Unmute", substring = true).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)

        val modTag = requireNotNull(personIdTestTag("voice_moderate_speaker", speakerId))
        captured.clear()
        val _ = composeRule.onNodeWithTag(modTag).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag(modTag).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)
    }

    @Test
    fun sharedMediaMuteButton_emitsDirectionalToggleAudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val entry = MediaEntry(
            homeUrl = "about:blank",
            currentUrl = "about:blank",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ALL,
            permsInteract = ObjectMediaPlayback.PERM_ALL,
        )
        val obj = SimObject(
            localId = 1002L,
            fullId = UUID(0x1002L, 0x2003L),
            mediaEntries = listOf(entry),
        )
        val hit = PickHit(
            obj = obj,
            distance = 4.0f,
            worldPoint = Vec3(128f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3(0.5f, 0.5f, 0f),
            isAvatar = false,
            fullId = obj.fullId,
        )
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    SharedMediaSheet(
                        host = app.host,
                        hit = hit,
                        initialFaceIndex = 0,
                        onFocusCamera = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val muteBtn = composeRule.onNodeWithTag("shared_media_mute")
        captured.clear()
        val _ = muteBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)

        captured.clear()
        val _ = muteBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)
    }

    @Test
    fun chatImInboxPinAndSnoozeActions_emitExpectedAudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerAlice = UUID.randomUUID()
        val sessionAlice = Messages.imSessionId(selfId, peerAlice)
        val nowMs = System.currentTimeMillis()
        val captured = mutableListOf<UiInteractionSound>()

        host.imInboxTriage.bindAccount("agni_audio_triage_${UUID.randomUUID()}")
        host.chatNavigationState.setImInboxFilter(ImInboxFilter.ALL)
        host.chatNavigationState.setImInboxSearchQuery("")
        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    fromName = "Alice Builder",
                    fromId = peerAlice,
                    text = "Hello there",
                    kind = ChatKind.IM,
                    sessionId = sessionAlice,
                    timestampMs = nowMs - 10_000L,
                ),
            ),
        )
        host.imTarget.value = null
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.chatTabTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    ChatScreen(host)
                }
            }
        }
        composeRule.waitForIdle()

        val menuTag = "im_thread_menu_row_$peerAlice"
        val pinTag = "im_thread_pin_row_$peerAlice"
        val snoozeTag = "im_thread_snooze_row_$peerAlice"

        // Pin -> TOGGLE_ON
        val _ = composeRule.onNodeWithTag(menuTag).performClick()
        composeRule.waitForIdle()
        captured.clear()
        val _ = composeRule.onNodeWithTag(pinTag).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)

        // Unpin -> TOGGLE_OFF
        val _ = composeRule.onNodeWithTag(menuTag).performClick()
        composeRule.waitForIdle()
        captured.clear()
        val _ = composeRule.onNodeWithTag(pinTag).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)

        // Open snooze picker -> BUTTON_TAP (followed by DRAWER_OPEN from opening the snooze bottom sheet)
        val _ = composeRule.onNodeWithTag(menuTag).performClick()
        composeRule.waitForIdle()
        captured.clear()
        val _ = composeRule.onNodeWithTag(snoozeTag).performClick()
        composeRule.waitForIdle()
        assertEquals(UiInteractionSound.BUTTON_TAP, captured.firstOrNull())
        assertEquals(
            "Opening snooze picker should not emit toggle cues: $captured",
            emptyList<UiInteractionSound>(),
            captured.filter { it == UiInteractionSound.TOGGLE_ON || it == UiInteractionSound.TOGGLE_OFF },
        )

        // Apply a snooze preset from the open picker (which snoozes the thread and dismisses the sheet),
        // switch to the Snoozed filter so the snoozed thread is visible, then reopen its menu and verify unsnooze -> TOGGLE_OFF
        val firstPresetTag = "im_snooze_preset_${ImSnoozePreset.entries.first().wireKey}"
        val _ = composeRule.onNodeWithTag(firstPresetTag).performClick()
        composeRule.waitForIdle()
        host.chatNavigationState.setImInboxFilter(ImInboxFilter.SNOOZED)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(menuTag).performClick()
        composeRule.waitForIdle()
        captured.clear()
        val _ = composeRule.onNodeWithTag(snoozeTag).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)
    }

    @Test
    fun inlineDisclosureExpanders_emitDirectionalToggleAudio() {
        val peerId = UUID.randomUUID()
        val purchases = listOf(
            MerchantBuyerPurchase(
                notice = PaymentNotice(
                    id = 1L,
                    direction = PaymentDirection.INCOMING,
                    status = PaymentStatus.RECEIVED,
                    targetId = peerId,
                    targetName = "Aria Resident",
                    isResident = true,
                    amount = 250,
                    description = "Holo Jacket",
                    timestampMs = System.currentTimeMillis() - 60_000L,
                ),
                matchedListing = null,
                redeliveryFolderId = null,
                displayDescription = "Holo Jacket",
            ),
        )
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ImMerchantContextBar(
                            peerId = peerId,
                            purchases = purchases,
                            isConnected = true,
                            onRedeliver = {},
                        )
                        ObjectInspectorLinksetPartsCard(
                            objectKey = "test_linkset",
                            parts = emptyList(),
                        )
                        CapabilityTechnicalDetailsDisclosure(
                            missingCapability = "EstateAccessInfo",
                            testTagPrefix = "test_cap_details",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // ImMerchantContextBar starts expanded (true), so first click collapses (TOGGLE_OFF) and second expands (TOGGLE_ON).
        val merchantNode = composeRule.onNodeWithTag("im_merchant_context_toggle")
        val _ = merchantNode.performScrollTo()
        composeRule.waitForIdle()
        captured.clear()
        val _ = merchantNode.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)
        captured.clear()
        val _ = merchantNode.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)

        val collapsedByDefaultExpanders = listOf(
            "object_inspector_linkset_parts_toggle",
            "test_cap_details_toggle",
        )
        for (tag in collapsedByDefaultExpanders) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            composeRule.waitForIdle()

            captured.clear()
            val _ = node.performClick()
            composeRule.waitForIdle()
            assertEquals("Expected TOGGLE_ON on expand for $tag", listOf(UiInteractionSound.TOGGLE_ON), captured)

            captured.clear()
            val _ = node.performClick()
            composeRule.waitForIdle()
            assertEquals("Expected TOGGLE_OFF on collapse for $tag", listOf(UiInteractionSound.TOGGLE_OFF), captured)
        }
    }
}
