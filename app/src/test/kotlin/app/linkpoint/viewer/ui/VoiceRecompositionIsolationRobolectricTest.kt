package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.poser.rememberWorldLiveFacePuppeteerBinding
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class VoiceRecompositionIsolationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setVoiceFlows(
        voice: VoiceController,
        state: VoiceSessionState = VoiceSessionState.CONNECTED,
        participants: Map<UUID, VoiceParticipant> = emptyMap(),
        micMuted: Boolean = true,
    ) {
        fun <T> setFlow(name: String, value: T) {
            val field = VoiceController::class.java.getDeclaredField(name)
            field.isAccessible = true
            (field.get(voice) as MutableStateFlow<T>).value = value
        }
        setFlow("_state", state)
        setFlow("_microphoneMuted", micMuted)
        setFlow("_participants", participants)
        setFlow("_activeSpeakerCount", participants.values.count { it.speaking })
    }

    @Test
    fun headerActionIconsIgnoresLevelTicksAndUpdatesOnSpeakerCountChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val voice = host.session.voice
        val peerId = UUID(301, 1)

        setVoiceFlows(
            voice = voice,
            participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = 0.25f, speaking = true)),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Row(Modifier.width(420.dp)) {
                    HeaderActionIcons(
                        balance = "L$100",
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        host = host,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val snapshotApplies = AtomicInteger(0)
        val handle = Snapshot.registerApplyObserver { _, _ -> snapshotApplies.incrementAndGet() }
        try {
            // Continuous float level ticks with speaking unchanged must not trigger Compose state writes.
            for (level in listOf(0.35f, 0.55f, 0.72f, 0.44f, 0.88f)) {
                setVoiceFlows(
                    voice = voice,
                    participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = level, speaking = true)),
                )
                composeRule.waitForIdle()
            }
            assertEquals(
                "HeaderActionIcons must not recompose on level-only ticks",
                0,
                snapshotApplies.get(),
            )

            // Flipping speaking boolean changes activeSpeakerCount (1 -> 0) and triggers an update.
            setVoiceFlows(
                voice = voice,
                participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = 0.0f, speaking = false)),
            )
            composeRule.waitForIdle()
            assertTrue(
                "HeaderActionIcons should update when activeSpeakerCount changes",
                snapshotApplies.get() > 0,
            )
        } finally {
            handle.dispose()
        }
    }

    @Test
    fun voiceCockpitPillIgnoresLevelTicksAndUpdatesOnSpeakerCountChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val voice = host.session.voice
        val peerId = UUID(302, 1)

        setVoiceFlows(
            voice = voice,
            participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = 0.30f, speaking = true)),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceCockpitPill(
                    host = host,
                    onOpenControls = {},
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("voice_cockpit_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("voice_cockpit_pill").assertTextContains("Live (1)", substring = true)

        val snapshotApplies = AtomicInteger(0)
        val handle = Snapshot.registerApplyObserver { _, _ -> snapshotApplies.incrementAndGet() }
        try {
            for (level in listOf(0.45f, 0.65f, 0.85f, 0.50f)) {
                setVoiceFlows(
                    voice = voice,
                    participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = level, speaking = true)),
                )
                composeRule.waitForIdle()
            }
            assertEquals(
                "VoiceCockpitPill must not recompose on level-only ticks",
                0,
                snapshotApplies.get(),
            )

            setVoiceFlows(
                voice = voice,
                participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = 0.0f, speaking = false)),
            )
            composeRule.waitForIdle()
            assertTrue(
                "VoiceCockpitPill should update when activeSpeakerCount changes",
                snapshotApplies.get() > 0,
            )
        } finally {
            handle.dispose()
        }
    }

    @Test
    fun chatVoiceBarIgnoresLevelTicksAndUpdatesOnSpeakerCountChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val voice = host.session.voice
        val peerId = UUID(303, 1)

        // Start quiet (mic muted, peer not speaking) so VoiceActivityMeter infinite transition is idle.
        setVoiceFlows(
            voice = voice,
            micMuted = true,
            participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = 0.05f, speaking = false)),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(360.dp)) {
                    ChatVoiceBar(
                        host = host,
                        activeSubView = "local",
                        onOpenControls = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_voice_bar").assertIsDisplayed()

        val snapshotApplies = AtomicInteger(0)
        val handle = Snapshot.registerApplyObserver { _, _ -> snapshotApplies.incrementAndGet() }
        try {
            for (level in listOf(0.08f, 0.12f, 0.04f, 0.10f)) {
                setVoiceFlows(
                    voice = voice,
                    micMuted = true,
                    participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = level, speaking = false)),
                )
                composeRule.waitForIdle()
            }
            assertEquals(
                "ChatVoiceBar must not recompose on level-only ticks",
                0,
                snapshotApplies.get(),
            )

            setVoiceFlows(
                voice = voice,
                micMuted = true,
                participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = 0.7f, speaking = true)),
            )
            composeRule.waitForIdle()
            assertTrue(
                "ChatVoiceBar should update when activeSpeakerCount changes",
                snapshotApplies.get() > 0,
            )
        } finally {
            handle.dispose()
        }
    }

    @Test
    fun liveFacePuppeteerBindingUpdatesLipSyncWithoutRecomposingSyncHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val voice = host.session.voice
        val renderer = FakeWorldRenderEngine()
        val peerId = UUID(304, 1)

        setVoiceFlows(
            voice = voice,
            participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = 0.20f, speaking = true)),
        )

        val syncHostRecompositions = AtomicInteger(0)

        @Composable
        fun SyncHost() {
            syncHostRecompositions.incrementAndGet()
            val _ = rememberWorldLiveFacePuppeteerBinding(
                host = host,
                renderer = renderer,
                freezeFrameEnabled = false,
                isLifecycleResumed = true,
                connectionState = ConnectionState.CONNECTED,
                snackbarHost = null,
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SyncHost()
            }
        }
        composeRule.waitForIdle()

        val initialCount = syncHostRecompositions.get()
        val initialOverride = renderer.voiceLipSyncOverrides[peerId]

        for (level in listOf(0.40f, 0.65f, 0.90f)) {
            setVoiceFlows(
                voice = voice,
                participants = mapOf(peerId to VoiceParticipant(agentId = peerId, level = level, speaking = true)),
            )
            composeRule.waitForIdle()
        }

        assertEquals(
            "SyncHost calling rememberWorldLiveFacePuppeteerBinding must not recompose on voice participant ticks",
            initialCount,
            syncHostRecompositions.get(),
        )
        val updatedOverride = renderer.voiceLipSyncOverrides[peerId]
        assertTrue(
            "renderer.voiceLipSyncOverrides must still receive mapped participant lip-sync updates",
            updatedOverride != null,
        )
        assertNotEquals(
            "Lip-sync override should reflect the updated voice level",
            initialOverride,
            updatedOverride,
        )
    }

    @Test
    fun voiceControlsSheetRendersAndUpdatesParticipantsWithoutCrashingOnLevelTicks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val voice = host.session.voice
        val peer1 = UUID(305, 1)
        val peer2 = UUID(305, 2)

        setVoiceFlows(
            voice = voice,
            participants = mapOf(
                peer1 to VoiceParticipant(agentId = peer1, level = 0.2f, speaking = true),
                peer2 to VoiceParticipant(agentId = peer2, level = 0.0f, speaking = false),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(360.dp).fillMaxSize()) {
                    VoiceControlsSheet(host = host, onClose = {})
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("voice_controls_sheet").assertIsDisplayed()

        // Continuous level updates keep the sheet intact and responsive.
        for (level in listOf(0.4f, 0.7f, 0.9f)) {
            setVoiceFlows(
                voice = voice,
                participants = mapOf(
                    peer1 to VoiceParticipant(agentId = peer1, level = level, speaking = true),
                    peer2 to VoiceParticipant(agentId = peer2, level = 0.05f, speaking = false),
                ),
            )
            composeRule.waitForIdle()
        }
        val _ = composeRule.onNodeWithTag("voice_controls_sheet").assertIsDisplayed()
    }
}
