package app.linkpoint.viewer.ui

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class ChatVoiceBarTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveChatVoiceChannelLabelUsesActiveCallWhenConnectedAndTabFallbacksOtherwise() {
        assertEquals(
            "Builders Guild Call",
            resolveChatVoiceChannelLabel(
                voiceState = VoiceSessionState.CONNECTED,
                activeCallLabel = "Builders Guild Call",
                activeSubView = "local",
                regionName = "Heliotrope",
                imTargetName = "Aria Vale",
                groupTargetName = "Builders Guild",
                spatialLabel = "Spatial Voice",
                directLabel = "Direct Voice",
                groupLabel = "Group Voice",
            ),
        )
        assertEquals(
            "Spatial Voice · Heliotrope",
            resolveChatVoiceChannelLabel(
                voiceState = VoiceSessionState.IDLE,
                activeCallLabel = "Ignored While Idle",
                activeSubView = "local",
                regionName = "Heliotrope",
                imTargetName = "Aria Vale",
                groupTargetName = "Builders Guild",
                spatialLabel = "Spatial Voice",
                directLabel = "Direct Voice",
                groupLabel = "Group Voice",
            ),
        )
        assertEquals(
            "Direct Voice · Aria Vale",
            resolveChatVoiceChannelLabel(
                voiceState = VoiceSessionState.CONNECTED,
                activeCallLabel = null,
                activeSubView = "im",
                regionName = "Heliotrope",
                imTargetName = "Aria Vale",
                groupTargetName = "Builders Guild",
                spatialLabel = "Spatial Voice",
                directLabel = "Direct Voice",
                groupLabel = "Group Voice",
            ),
        )
        assertEquals(
            "Group Voice · Builders Guild",
            resolveChatVoiceChannelLabel(
                voiceState = VoiceSessionState.IDLE,
                activeCallLabel = null,
                activeSubView = "group",
                regionName = "Heliotrope",
                imTargetName = null,
                groupTargetName = "Builders Guild",
                spatialLabel = "Spatial Voice",
                directLabel = "Direct Voice",
                groupLabel = "Group Voice",
            ),
        )
        assertEquals(
            "Spatial Voice",
            resolveChatVoiceChannelLabel(
                voiceState = VoiceSessionState.IDLE,
                activeCallLabel = null,
                activeSubView = "local",
                regionName = null,
                imTargetName = null,
                groupTargetName = null,
                spatialLabel = "Spatial Voice",
                directLabel = "Direct Voice",
                groupLabel = "Group Voice",
            ),
        )
    }

    @Test
    fun modeResolutionAndCycleRespectRestrictions() {
        assertEquals(
            ChatVoiceMode.MUTED,
            resolveChatVoiceMode(pttEnabled = false, micMuted = true, listenOnly = false, moderatorMuted = false),
        )
        assertEquals(
            ChatVoiceMode.SPEAKING,
            resolveChatVoiceMode(pttEnabled = false, micMuted = false, listenOnly = false, moderatorMuted = false),
        )
        assertEquals(
            ChatVoiceMode.PTT_READY,
            resolveChatVoiceMode(pttEnabled = true, micMuted = true, listenOnly = false, moderatorMuted = false),
        )
        assertEquals(
            ChatVoiceMode.MUTED,
            resolveChatVoiceMode(pttEnabled = true, micMuted = false, listenOnly = false, moderatorMuted = true),
        )
        assertEquals(
            ChatVoiceMode.MUTED,
            resolveChatVoiceMode(pttEnabled = false, micMuted = false, listenOnly = true, moderatorMuted = false),
        )

        assertEquals(ChatVoiceMode.SPEAKING, nextChatVoiceMode(ChatVoiceMode.MUTED))
        assertEquals(ChatVoiceMode.PTT_READY, nextChatVoiceMode(ChatVoiceMode.SPEAKING))
        assertEquals(ChatVoiceMode.MUTED, nextChatVoiceMode(ChatVoiceMode.PTT_READY))

        assertTrue(shouldUseChatBarHoldToTalk(pttEnabled = true, pttToggleMode = false, listenOnly = false, moderatorMuted = false))
        assertFalse(shouldUseChatBarHoldToTalk(pttEnabled = true, pttToggleMode = true, listenOnly = false, moderatorMuted = false))
        assertFalse(shouldUseChatBarHoldToTalk(pttEnabled = true, pttToggleMode = false, listenOnly = true, moderatorMuted = false))
        assertFalse(shouldUseChatBarHoldToTalk(pttEnabled = true, pttToggleMode = false, listenOnly = false, moderatorMuted = true))
    }

    @Test
    fun speakingDetectionReflectsLocalAndRemoteParticipantsAndModeration() {
        val remoteId = UUID.randomUUID()
        val speakingRemote = mapOf(
            remoteId to VoiceParticipant(
                agentId = remoteId,
                speaking = true,
                level = 0.8f,
            ),
        )
        assertTrue(
            isChatVoiceSpeaking(
                voiceState = VoiceSessionState.CONNECTED,
                micMuted = true,
                listenOnly = true,
                moderatorMuted = true,
                pttEnabled = false,
                pttActive = false,
                participants = speakingRemote,
            ),
        )
        assertTrue(
            isChatVoiceSpeaking(
                voiceState = VoiceSessionState.IDLE,
                micMuted = false,
                listenOnly = false,
                moderatorMuted = false,
                pttEnabled = true,
                pttActive = true,
                participants = emptyMap(),
            ),
        )
        assertTrue(
            isChatVoiceSpeaking(
                voiceState = VoiceSessionState.CONNECTED,
                micMuted = false,
                listenOnly = false,
                moderatorMuted = false,
                pttEnabled = false,
                pttActive = false,
                participants = emptyMap(),
            ),
        )
        assertFalse(
            isChatVoiceSpeaking(
                voiceState = VoiceSessionState.CONNECTED,
                micMuted = false,
                listenOnly = false,
                moderatorMuted = true,
                pttEnabled = false,
                pttActive = false,
                participants = emptyMap(),
            ),
        )
    }

    @Test
    fun speakingDetectionAcceptsActiveSpeakerCount() {
        assertTrue(
            isChatVoiceSpeaking(
                voiceState = VoiceSessionState.CONNECTED,
                micMuted = true,
                listenOnly = true,
                moderatorMuted = true,
                pttEnabled = false,
                pttActive = false,
                activeSpeakerCount = 2,
            ),
        )
        assertFalse(
            isChatVoiceSpeaking(
                voiceState = VoiceSessionState.CONNECTED,
                micMuted = true,
                listenOnly = false,
                moderatorMuted = false,
                pttEnabled = false,
                pttActive = false,
                activeSpeakerCount = 0,
            ),
        )
        assertTrue(
            isChatVoiceSpeaking(
                voiceState = VoiceSessionState.CONNECTED,
                micMuted = false,
                listenOnly = false,
                moderatorMuted = false,
                pttEnabled = false,
                pttActive = false,
                activeSpeakerCount = 0,
            ),
        )
        assertTrue(
            isChatVoiceSpeaking(
                voiceState = VoiceSessionState.IDLE,
                micMuted = true,
                listenOnly = false,
                moderatorMuted = false,
                pttEnabled = true,
                pttActive = true,
                activeSpeakerCount = 0,
            ),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setVoiceState(
        voice: app.linkpoint.core.voice.VoiceController,
        state: VoiceSessionState,
    ) {
        val field = app.linkpoint.core.voice.VoiceController::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(voice) as kotlinx.coroutines.flow.MutableStateFlow<VoiceSessionState>).value = state
    }

    @Test
    fun chatScreenRendersPersistentChatVoiceBarAcrossLocalImAndGroupTabsOnCompactPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.groupTarget.value = null
        // Declutter slice 2a: the bar only renders while voice is active, so
        // mount ChatScreen in the connected state it is shown in during a call.
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(360.dp).fillMaxSize()) {
                    ChatScreen(host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("chat_voice_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_voice_channel_button").assertTextContains("Spatial Voice", substring = true)

        // Open IM thread with idle voice: ChatVoiceBar is collapsed to maximize transcript height.
        composeRule.runOnUiThread {
            setVoiceState(host.session.voice, VoiceSessionState.IDLE)
            host.imTarget.value = UUID.randomUUID() to "Aria Vale"
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_voice_bar").assertDoesNotExist()

        // Active voice keeps ChatVoiceBar visible above the open IM thread.
        composeRule.runOnUiThread {
            setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_voice_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_voice_channel_button").assertTextContains("Direct Voice · Aria Vale", substring = true)

        // Open Group thread with active voice keeps ChatVoiceBar visible.
        composeRule.runOnUiThread {
            host.groupTarget.value = UUID.randomUUID() to "Builders Guild"
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_voice_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_voice_channel_button").assertTextContains("Group Voice · Builders Guild", substring = true)

        // Returning voice to IDLE hides ChatVoiceBar inside the open Group thread.
        composeRule.runOnUiThread {
            setVoiceState(host.session.voice, VoiceSessionState.IDLE)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_voice_bar").assertDoesNotExist()
    }

    @Test
    fun chatVoiceBarModeButtonCyclesMutedSpeakingAndPttReady() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val host = app.host
        host.setVoicePttEnabled(false)
        host.session.voice.setMicrophoneMuted(true)
        // Mode cycling is gated on an active voice channel; mount the bar
        // in the connected state it is shown in during a call.
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatVoiceBar(
                    host = host,
                    activeSubView = "local",
                    onOpenControls = {},
                )
            }
        }

        val modeButton = composeRule.onNodeWithTag("chat_voice_mode_button")
        val _ = modeButton.assertIsDisplayed()
        val _ = modeButton.assertTextContains("MUTED", substring = true)

        // MUTED -> SPEAKING
        val _ = modeButton.performClick()
        composeRule.waitForIdle()
        assertFalse(host.session.voice.pttEnabled.value)
        assertFalse(host.session.voice.microphoneMuted.value)
        val _ = modeButton.assertTextContains("SPEAKING", substring = true)

        // SPEAKING -> PTT READY
        val _ = modeButton.performClick()
        composeRule.waitForIdle()
        assertTrue(host.session.voice.pttEnabled.value)
        assertTrue(host.session.voice.microphoneMuted.value)
        val _ = modeButton.assertTextContains("PTT READY", substring = true)

        // PTT READY -> MUTED
        val _ = modeButton.performClick()
        composeRule.waitForIdle()
        assertFalse(host.session.voice.pttEnabled.value)
        assertTrue(host.session.voice.microphoneMuted.value)
        val _ = modeButton.assertTextContains("MUTED", substring = true)
        setVoiceState(host.session.voice, VoiceSessionState.IDLE)
    }

    @Test
    fun chatVoiceBarHoldToTalkTransmitsAndReleasesAndMeets48dpTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setVoicePttToggleMode(false)
        host.setVoicePttEnabled(true)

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

        val modeNode = composeRule.onNodeWithTag("chat_voice_mode_button")
        val channelNode = composeRule.onNodeWithTag("chat_voice_channel_button")
        val holdNode = composeRule.onNodeWithTag("chat_voice_hold_to_talk_button")

        val _ = modeNode.assertHeightIsAtLeast(48.dp)
        val _ = channelNode.assertHeightIsAtLeast(48.dp)
        val _ = holdNode.assertHeightIsAtLeast(48.dp)

        assertNotNull(modeNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))
        assertNotNull(modeNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        assertNotNull(channelNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))
        assertNotNull(channelNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        assertNotNull(holdNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))
        assertNotNull(holdNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        assertFalse(host.session.voice.pttActive.value)
        val _ = holdNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue(host.session.voice.pttActive.value)

        val _ = holdNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertFalse(host.session.voice.pttActive.value)
    }

    @Test
    fun chatVoiceBarMuteButtonTogglesMicrophoneWhenNotInPttHoldMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val host = app.host
        host.setVoicePttEnabled(false)
        host.session.voice.setMicrophoneMuted(true)
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatVoiceBar(
                    host = host,
                    activeSubView = "local",
                    onOpenControls = {},
                )
            }
        }

        val muteButton = composeRule.onNodeWithTag("chat_voice_mute_button")
        val _ = muteButton.assertIsDisplayed()
        val _ = muteButton.assertHeightIsAtLeast(48.dp)
        val _ = muteButton.assertTextContains("UNMUTE", substring = true)

        val _ = muteButton.performClick()
        composeRule.waitForIdle()
        assertFalse(host.session.voice.microphoneMuted.value)
        val _ = muteButton.assertTextContains("MUTE", substring = true)

        val _ = muteButton.performClick()
        composeRule.waitForIdle()
        assertTrue(host.session.voice.microphoneMuted.value)
        setVoiceState(host.session.voice, VoiceSessionState.IDLE)
    }

    @Test
    fun chatScreenChannelTapOpensVoiceControlsSheetWithoutLeavingChat() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        // The channel button lives in ChatVoiceBar, which declutter slice 2a
        // only shows while voice is connecting/connected/failed or PTT active.
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatScreen(host)
            }
        }

        val _ = composeRule.onNodeWithTag("chat_voice_channel_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_voice_controls_sheet").assertExists()
        val _ = composeRule.onNodeWithTag("voice_controls_sheet").assertExists()
        val _ = composeRule.onNodeWithTag("chat_voice_bar").assertExists()
        setVoiceState(host.session.voice, VoiceSessionState.IDLE)
    }

    @Test
    fun voiceActivityMeterSupportsReducedMotionStateDescription() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                VoiceActivityMeter(
                    isSpeaking = true,
                    reducedMotion = true,
                )
            }
        }

        val meterNode = composeRule.onNodeWithTag("chat_voice_activity_meter")
        val _ = meterNode.assertIsDisplayed()
        val stateDesc = meterNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
        assertEquals("Voice activity detected", stateDesc)
    }

    @Test
    fun voiceControlLabelStyleHonorsBrutalistMonospaceZeroTrackingAndClampsWideUppercasePacks() {
        val base = TextStyle(fontFamily = FontFamily.SansSerif)

        val brutalistStyle = voiceControlLabelStyle(
            baseStyle = base,
            pack = LayoutPacks.BRUTALIST,
            fontWeight = FontWeight.Bold,
            fallbackLetterSpacing = 0.4.sp,
        )
        assertEquals(FontFamily.Monospace, brutalistStyle.fontFamily)
        assertEquals(0.sp, brutalistStyle.letterSpacing)

        for (widePack in listOf(LayoutPacks.LCARS, LayoutPacks.RULE_RAIL, LayoutPacks.PIP_BOY)) {
            val wideStyle = voiceControlLabelStyle(
                baseStyle = base,
                pack = widePack,
                fontWeight = FontWeight.Bold,
                fallbackLetterSpacing = 0.4.sp,
            )
            assertEquals(widePack.displayFontFamily, wideStyle.fontFamily)
            assertEquals(LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING.sp, wideStyle.letterSpacing)
        }

        val defaultChatBarStyle = voiceControlLabelStyle(
            baseStyle = base,
            pack = LayoutPacks.DEFAULT,
            fontWeight = FontWeight.Bold,
            fallbackLetterSpacing = 0.4.sp,
        )
        assertEquals(FontFamily.SansSerif, defaultChatBarStyle.fontFamily)
        assertEquals(0.4.sp, defaultChatBarStyle.letterSpacing)

        val defaultCockpitStyle = voiceControlLabelStyle(
            baseStyle = base,
            pack = LayoutPacks.DEFAULT,
            fontWeight = FontWeight.SemiBold,
            fallbackLetterSpacing = 0.sp,
        )
        assertEquals(FontFamily.SansSerif, defaultCockpitStyle.fontFamily)
        assertEquals(0.sp, defaultCockpitStyle.letterSpacing)
    }

    private fun assertNodeTextStyle(
        tag: String,
        expectedFontFamily: FontFamily,
        expectedLetterSpacing: androidx.compose.ui.unit.TextUnit,
    ) {
        val node = composeRule.onNodeWithTag(tag)
        val _ = node.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on $tag", action.action?.invoke(layouts) == true)
        assertTrue("Expected non-empty TextLayoutResult on $tag", layouts.isNotEmpty())
        assertEquals("Unexpected fontFamily on $tag", expectedFontFamily, layouts.first().layoutInput.style.fontFamily)
        assertEquals("Unexpected letterSpacing on $tag", expectedLetterSpacing, layouts.first().layoutInput.style.letterSpacing)
    }

    @Test
    fun chatVoiceBarUnderBrutalistUsesMonospaceZeroTrackingOnModeHoldAndMuteControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setVoicePttToggleMode(false)
        host.setVoicePttEnabled(true)
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.BRUTALIST,
                ) {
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

            assertNodeTextStyle("chat_voice_mode_button", FontFamily.Monospace, 0.sp)
            assertNodeTextStyle("chat_voice_hold_to_talk_button", FontFamily.Monospace, 0.sp)

            // Switch out of PTT hold mode to render the MUTE/UNMUTE control and verify its typography.
            composeRule.runOnUiThread {
                host.setVoicePttEnabled(false)
                host.session.voice.setMicrophoneMuted(true)
            }
            composeRule.waitForIdle()

            assertNodeTextStyle("chat_voice_mute_button", FontFamily.Monospace, 0.sp)
        } finally {
            setVoiceState(host.session.voice, VoiceSessionState.IDLE)
        }
    }

    @Test
    fun chatVoiceBarRendersInlineOnWidePaneAndStacksChannelAboveWrappedControlsWhenCompactOrScaled() {
        RuntimeEnvironment.setQualifiers("w600dp-h900dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setVoicePttToggleMode(false)
        host.setVoicePttEnabled(true)
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)

        try {
            var viewportWidth by mutableStateOf(480.dp)
            var testFontScale by mutableFloatStateOf(1.0f)

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = testFontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(Modifier.width(viewportWidth)) {
                            ChatVoiceBar(
                                host = host,
                                activeSubView = "local",
                                onOpenControls = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // 1) Wide viewport (480.dp, 1.0f): mode, channel, and hold-to-talk render inline on one row.
            val wideMode = composeRule.onNodeWithTag("chat_voice_mode_button").assertIsDisplayed().getUnclippedBoundsInRoot()
            val wideChannel = composeRule.onNodeWithTag("chat_voice_channel_button").assertIsDisplayed().getUnclippedBoundsInRoot()
            val wideHold = composeRule.onNodeWithTag("chat_voice_hold_to_talk_button").assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "On 480.dp wide viewport, channel should sit inline to the right of mode button",
                wideChannel.left >= wideMode.right - 1.dp,
            )
            assertTrue(
                "On 480.dp wide viewport, HOLD TO TALK should sit inline to the right of channel",
                wideHold.left >= wideChannel.right - 1.dp,
            )

            // 2) Narrow viewport (320.dp, 1.0f): channel gets full width above wrapping mode + hold controls.
            composeRule.runOnUiThread {
                viewportWidth = 320.dp
                testFontScale = 1.0f
            }
            composeRule.waitForIdle()

            val narrowChannel = composeRule.onNodeWithTag("chat_voice_channel_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val narrowMode = composeRule.onNodeWithTag("chat_voice_mode_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val narrowHoldNode = composeRule.onNodeWithTag("chat_voice_hold_to_talk_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val narrowHold = narrowHoldNode.getUnclippedBoundsInRoot()

            assertTrue(
                "At 320.dp, channel readout must keep wide readable width (${narrowChannel.width})",
                narrowChannel.width >= 260.dp,
            )
            assertTrue(
                "At 320.dp, mode control must stack below channel readout",
                narrowMode.top >= narrowChannel.bottom - 1.dp,
            )
            assertTrue(
                "At 320.dp, HOLD TO TALK must stack below channel readout",
                narrowHold.top >= narrowChannel.bottom - 1.dp,
            )
            assertTrue("Mode button must not clip past 320.dp", narrowMode.right <= 320.dp + 1.dp)
            assertTrue("HOLD TO TALK button must not clip past 320.dp", narrowHold.right <= 320.dp + 1.dp)

            // Verify hold-to-talk pointer behavior still works in compact layout.
            assertFalse(host.session.voice.pttActive.value)
            val _ = narrowHoldNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertTrue(host.session.voice.pttActive.value)
            val _ = narrowHoldNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertFalse(host.session.voice.pttActive.value)

            // 3) Large accessibility font scale (480.dp, 1.3f): also stacks channel above controls.
            composeRule.runOnUiThread {
                viewportWidth = 480.dp
                testFontScale = 1.3f
            }
            composeRule.waitForIdle()

            val scaledChannel = composeRule.onNodeWithTag("chat_voice_channel_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val scaledMode = composeRule.onNodeWithTag("chat_voice_mode_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "At 1.3f font scale, mode control must stack below channel readout",
                scaledMode.top >= scaledChannel.bottom - 1.dp,
            )
        } finally {
            RuntimeEnvironment.setQualifiers("w411dp-h891dp")
            setVoiceState(host.session.voice, VoiceSessionState.IDLE)
        }
    }

    @Test
    fun terminalVoiceModeBadgeUsesControlBorderWhenMutedAndPreservesActiveAccents() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val voice = host.session.voice
        setVoiceState(voice, VoiceSessionState.CONNECTED)
        host.setVoicePttEnabled(false)
        voice.setMicrophoneMuted(true)
        var highContrast by mutableStateOf(false)
        var observedLook: ResolvedLook? = null
        var observedScheme: ColorScheme? = null

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.TERMINAL,
                    highContrastOverride = highContrast,
                ) {
                    observedLook = LocalLinkpointLook.current
                    observedScheme = MaterialTheme.colorScheme
                    ChatVoiceBar(
                        host = host,
                        activeSubView = "local",
                        onOpenControls = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val stdLook = requireNotNull(observedLook)
            val mutedBorder = composeRule.onNodeWithTag("chat_voice_mode_button")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .observedBorders()
                .single()
            assertEquals(stdLook.controlBorder, mutedBorder.color)
            assertEquals(stdLook.controlBorderWidth, mutedBorder.width)

            // High Contrast raises border width to 2.dp while preserving look.controlBorder.
            composeRule.runOnUiThread { highContrast = true }
            composeRule.waitForIdle()
            val hcLook = requireNotNull(observedLook)
            val hcScheme = requireNotNull(observedScheme)
            val hcMutedBorder = composeRule.onNodeWithTag("chat_voice_mode_button")
                .fetchSemanticsNode()
                .observedBorders()
                .single()
            assertEquals(2.dp, hcLook.controlBorderWidth)
            assertEquals(hcLook.controlBorder, hcMutedBorder.color)
            assertEquals(2.dp, hcMutedBorder.width)

            // Active speaking state preserves cs.primary accent border.
            composeRule.runOnUiThread { voice.setMicrophoneMuted(false) }
            composeRule.waitForIdle()
            val speakingBorder = composeRule.onNodeWithTag("chat_voice_mode_button")
                .fetchSemanticsNode()
                .observedBorders()
                .single()
            assertEquals(hcLook.borderStroke(color = hcScheme.primary).brush, androidx.compose.ui.graphics.SolidColor(requireNotNull(speakingBorder.color)))
            assertEquals(2.dp, speakingBorder.width)
        } finally {
            host.setVoicePttEnabled(false)
            voice.setMicrophoneMuted(true)
            setVoiceState(voice, VoiceSessionState.IDLE)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun voiceActivityMeterUsesStaticFallbackWhenDecorativeMotionDisallowed() {
        var capturedView: View? = null
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    VoiceActivityMeter(
                        isSpeaking = true,
                        reducedMotion = false,
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val meterNode = composeRule.onNodeWithTag("chat_voice_activity_meter")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(
            "Active speaking meter must retain stateDescription when decorative motion is disallowed",
            meterNode.config.getOrNull(SemanticsProperties.StateDescription),
        )

        val rootView = requireNotNull(capturedView)
        val initialBitmap = renderTagToBitmap(rootView, "chat_voice_activity_meter")
        try {
            composeRule.mainClock.advanceTimeBy(180L)
            composeRule.mainClock.advanceTimeByFrame()
            val laterBitmap = renderTagToBitmap(rootView, "chat_voice_activity_meter")
            try {
                assertTrue(
                    "VoiceActivityMeter must stay on static bars when LocalDecorativeMotionAllowed is false",
                    initialBitmap.sameAs(laterBitmap),
                )
            } finally {
                laterBitmap.recycle()
            }
        } finally {
            initialBitmap.recycle()
        }
    }

    private fun renderTagToBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }
}
