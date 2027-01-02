package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.OutgoingTypingSettings
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.chatTypingSoundOn
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.playTypingAnimation
import app.linkpoint.viewer.data.sendImTypingIndicators
import app.linkpoint.viewer.data.sendLocalTypingIndicators
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ChatTypingSettingsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun typingPrefsDefaultOnPersistAcrossRestartsAndRoundTripThroughSettingsBackup() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val spName = "prefs_chat_typing_${System.currentTimeMillis()}"
        val sp1 = ctx.getSharedPreferences(spName, Context.MODE_PRIVATE)
        val prefs1 = Prefs(sp = sp1, defaultContext = ctx)

        // Defaults match Official SL Viewer / Firestorm defaults (all on)
        assertTrue(prefs1.playTypingAnimation)
        assertTrue(prefs1.sendLocalTypingIndicators)
        assertTrue(prefs1.sendImTypingIndicators)

        prefs1.playTypingAnimation = false
        prefs1.sendLocalTypingIndicators = false
        prefs1.sendImTypingIndicators = false

        // Simulate restart with fresh Prefs instance reading the same SharedPreferences
        val prefsRestarted = Prefs(
            sp = ctx.getSharedPreferences(spName, Context.MODE_PRIVATE),
            defaultContext = ctx,
        )
        assertFalse(prefsRestarted.playTypingAnimation)
        assertFalse(prefsRestarted.sendLocalTypingIndicators)
        assertFalse(prefsRestarted.sendImTypingIndicators)

        // Registry entries belong to CONTROLS_AUDIO
        assertEquals(SettingsCategory.CONTROLS_AUDIO, PrefsKeyRegistry.resolve(Prefs.KEY_PLAY_TYPING_ANIMATION)?.category)
        assertEquals(PrefValueType.BOOLEAN, PrefsKeyRegistry.resolve(Prefs.KEY_PLAY_TYPING_ANIMATION)?.valueType)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, PrefsKeyRegistry.resolve(Prefs.KEY_SEND_LOCAL_TYPING_INDICATORS)?.category)
        assertEquals(PrefValueType.BOOLEAN, PrefsKeyRegistry.resolve(Prefs.KEY_SEND_LOCAL_TYPING_INDICATORS)?.valueType)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, PrefsKeyRegistry.resolve(Prefs.KEY_SEND_IM_TYPING_INDICATORS)?.category)
        assertEquals(PrefValueType.BOOLEAN, PrefsKeyRegistry.resolve(Prefs.KEY_SEND_IM_TYPING_INDICATORS)?.valueType)

        // Backup round-trip restores all three flags
        val dstPrefs = Prefs(
            sp = ctx.getSharedPreferences("${spName}_dst", Context.MODE_PRIVATE),
            defaultContext = ctx,
        )
        val encoded = SettingsBackupCodec.encode(prefsRestarted.exportSettingsBackup(appVersion = "2.5.0"))
        val decoded = SettingsBackupCodec.decode(encoded) as SettingsBackupParseResult.Success
        val _ = dstPrefs.importSettingsBackup(
            document = decoded.document,
            selectedCategories = setOf(SettingsCategory.CONTROLS_AUDIO),
        )
        assertFalse(dstPrefs.playTypingAnimation)
        assertFalse(dstPrefs.sendLocalTypingIndicators)
        assertFalse(dstPrefs.sendImTypingIndicators)
    }

    @Test
    fun settingsScreenTypingTogglesPersistToPrefsAndSyncViewerSession() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        host.openSettingsTargetKey.value = SETTINGS_CHAT_BEHAVIOR_PANEL_KEY
        host.setPlayTypingAnimation(true)
        host.setSendLocalTypingIndicators(true)
        host.setSendImTypingIndicators(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val listNode = composeRule.onNodeWithTag("settings_prefs_section")
        val _ = listNode.performScrollToNode(hasTestTag("settings_play_typing_animation_toggle"))
        composeRule.waitForIdle()

        val playAnimToggle = composeRule.onNodeWithTag("settings_play_typing_animation_toggle")
        val _ = playAnimToggle.performScrollTo()
        composeRule.waitForIdle()
        val _ = playAnimToggle.assertHeightIsAtLeast(48.dp)
        val _ = playAnimToggle.assertIsOn()
        val _ = playAnimToggle.performClick()
        composeRule.waitForIdle()

        assertFalse(host.playTypingAnimation.value)
        assertFalse(host.prefs.playTypingAnimation)
        assertEquals(
            OutgoingTypingSettings(
                playTypingAnimation = false,
                sendLocalTypingIndicators = true,
                sendImTypingIndicators = true,
            ),
            host.session.typingSettings,
        )
        val _ = playAnimToggle.assertIsOff()

        val localTypingToggle = composeRule.onNodeWithTag("settings_send_local_typing_indicators_toggle")
        val _ = localTypingToggle.performScrollTo()
        composeRule.waitForIdle()
        val _ = localTypingToggle.assertHeightIsAtLeast(48.dp)
        val _ = localTypingToggle.assertIsOn()
        val _ = localTypingToggle.performClick()
        composeRule.waitForIdle()

        assertFalse(host.sendLocalTypingIndicators.value)
        assertFalse(host.prefs.sendLocalTypingIndicators)
        assertEquals(
            OutgoingTypingSettings(
                playTypingAnimation = false,
                sendLocalTypingIndicators = false,
                sendImTypingIndicators = true,
            ),
            host.session.typingSettings,
        )
        val _ = localTypingToggle.assertIsOff()

        val imTypingToggle = composeRule.onNodeWithTag("settings_send_im_typing_indicators_toggle")
        val _ = imTypingToggle.performScrollTo()
        composeRule.waitForIdle()
        val _ = imTypingToggle.assertHeightIsAtLeast(48.dp)
        val _ = imTypingToggle.assertIsOn()
        val _ = imTypingToggle.performClick()
        composeRule.waitForIdle()

        assertFalse(host.sendImTypingIndicators.value)
        assertFalse(host.prefs.sendImTypingIndicators)
        assertEquals(
            OutgoingTypingSettings(
                playTypingAnimation = false,
                sendLocalTypingIndicators = false,
                sendImTypingIndicators = false,
            ),
            host.session.typingSettings,
        )
        val _ = imTypingToggle.assertIsOff()
    }

    @Test
    fun chatBehaviorPanelSearchKeywordsMatchTypingAnimationAndIndicator() {
        val chatBehaviorDescriptor = SETTINGS_PANEL_DESCRIPTORS.first { it.key == SETTINGS_CHAT_BEHAVIOR_PANEL_KEY }
        assertTrue("typing" in chatBehaviorDescriptor.keywords)
        assertTrue("animation" in chatBehaviorDescriptor.keywords)
        assertTrue("indicator" in chatBehaviorDescriptor.keywords)
        val controlsDescriptor = SETTINGS_PANEL_DESCRIPTORS.first { it.key == SETTINGS_CONTROLS_PANEL_KEY }
        assertFalse("typing" in controlsDescriptor.keywords)
        assertFalse("animation" in controlsDescriptor.keywords)
        assertFalse("indicator" in controlsDescriptor.keywords)
    }

    @Test
    fun nearbyChatTypingSoundTogglePreviewAndCustomizeSyncSettings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalAudio = host.audioSettings.value
        val originalTarget = host.openSoundTargetKey.value
        var openedSoundCount = 0

        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
            host.openSettingsTargetKey.value = SETTINGS_CHAT_BEHAVIOR_PANEL_KEY
            host.openSoundTargetKey.value = null
            host.setAudio {
                it.copy(
                    uiSoundsOn = true,
                    chatSoundsOn = true,
                    mutedUiSoundEffects = setOf(UiSoundEffect.CHAT_TYPING),
                )
            }

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SettingsScreen(
                        host = host,
                        onOpenSoundNotifications = { openedSoundCount += 1 },
                    )
                }
            }
            composeRule.waitForIdle()

            val listNode = composeRule.onNodeWithTag("settings_prefs_section")
            val _ = listNode.performScrollToNode(hasTestTag("settings_chat_typing_sound_toggle"))
            composeRule.waitForIdle()

            val typingSoundToggle = composeRule.onNodeWithTag("settings_chat_typing_sound_toggle")
            val _ = typingSoundToggle.performScrollTo()
            composeRule.waitForIdle()
            val _ = typingSoundToggle.assertHeightIsAtLeast(48.dp)
            val _ = typingSoundToggle.assertIsOff()

            val _ = typingSoundToggle.performClick()
            composeRule.waitForIdle()
            assertTrue(host.audioSettings.value.chatTypingSoundOn)
            assertTrue(host.prefs.chatTypingSoundOn)
            assertTrue(AudioSettings.load(host.prefs).chatTypingSoundOn)
            val _ = typingSoundToggle.assertIsOn()

            val previewBtn = composeRule.onNodeWithTag("settings_chat_typing_sound_preview_button")
            val _ = previewBtn.performScrollTo().assertIsDisplayed().performClick()
            composeRule.waitForIdle()

            val customizeBtn = composeRule.onNodeWithTag("settings_chat_typing_sound_customize_button")
            val _ = customizeBtn.performScrollTo().assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            assertEquals(SOUND_UI_SOUNDS_PANEL_KEY, host.openSoundTargetKey.value)
            assertEquals(1, openedSoundCount)
        } finally {
            host.openSoundTargetKey.value = originalTarget
            host.setAudio { originalAudio }
        }
    }

    @Test
    fun incomingStartTypingTriggersSoundOnlyForNewUnmutedPeersAndRespectsDndAndRlva() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val originalAudio = host.audioSettings.value
        val originalRlva = session.rlva.enabled
        val originalDnd = session.doNotDisturb.value

        fun chatPacket(
            fromName: String,
            sourceId: UUID,
            chatType: Int,
            sourceType: Int = 1,
            ownerId: UUID = sourceId,
            message: String = "",
        ): Received {
            val w = WireWriter()
            w.str1(fromName)
            w.uuid(sourceId)
            w.uuid(ownerId)
            w.u8(sourceType)
            w.u8(chatType)
            w.u8(1)
            w.vec3(128f, 128f, 25f)
            w.str2(message)
            return Received(Msg.ChatFromSimulator, w.toByteArray())
        }

        fun dispatchPacket(rx: Received) {
            val cls = Class.forName("app.linkpoint.core.ViewerSessionMessageSyncHandlerKt")
            val method = cls.declaredMethods.first {
                it.name.startsWith("onMessage") && it.parameterCount == 4
            }
            method.isAccessible = true
            val _ = method.invoke(null, session, rx, true, null)
        }

        fun waitUntil(timeoutMs: Long = 2_000L, predicate: () -> Boolean) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!predicate() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10L)
            }
        }

        val selfId = UUID.randomUUID()
        val peerA = UUID.randomUUID()
        val mutedPeer = UUID.randomUUID()
        val rlvaPeer = UUID.randomUUID()
        val dndPeer = UUID.randomUUID()

        host.onActivityStarted()
        try {
            val agentIdField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
            agentIdField.isAccessible = true
            agentIdField.set(session, selfId)

            val enabledSettings = AudioSettings(
                uiSoundsOn = true,
                chatSoundsOn = true,
                mutedUiSoundEffects = emptySet(),
            )
            host.setAudio { enabledSettings }
            session.setDoNotDisturb(false)
            host.uiSoundPolicy.resetCooldowns()

            // New peer START_TYPING -> plays CHAT_TYPING (consumes CHAT_TYPING cooldown bucket).
            dispatchPacket(chatPacket("Aria Vance", peerA, ChatType.START_TYPING))
            waitUntil { !host.uiSoundPolicy.canPlay(UiSoundEffect.CHAT_TYPING, enabledSettings) }
            assertFalse(
                "New nearby START_TYPING peer must trigger CHAT_TYPING sound",
                host.uiSoundPolicy.canPlay(UiSoundEffect.CHAT_TYPING, enabledSettings),
            )

            // Refreshing an already-active peer's typing TTL must NOT replay audio.
            host.uiSoundPolicy.resetCooldowns()
            dispatchPacket(chatPacket("Aria Vance", peerA, ChatType.START_TYPING))
            Thread.sleep(50L)
            assertTrue(
                "Refreshing an already-active typing peer must not replay CHAT_TYPING sound",
                host.uiSoundPolicy.canPlay(UiSoundEffect.CHAT_TYPING, enabledSettings),
            )

            // STOP_TYPING must NOT play audio.
            dispatchPacket(chatPacket("Aria Vance", peerA, ChatType.STOP_TYPING))
            Thread.sleep(50L)
            assertTrue(
                "STOP_TYPING must not play CHAT_TYPING sound",
                host.uiSoundPolicy.canPlay(UiSoundEffect.CHAT_TYPING, enabledSettings),
            )

            // Self avatar START_TYPING must NOT play audio.
            dispatchPacket(chatPacket("Self Resident", selfId, ChatType.START_TYPING))
            Thread.sleep(50L)
            assertTrue(
                "Self avatar START_TYPING must be suppressed",
                host.uiSoundPolicy.canPlay(UiSoundEffect.CHAT_TYPING, enabledSettings),
            )

            // Muted sender START_TYPING must NOT play audio.
            val applyMute = ViewerSession::class.java.getDeclaredMethod(
                "applyMuteEntries",
                List::class.java,
                Boolean::class.javaPrimitiveType,
            )
            applyMute.isAccessible = true
            val _ = applyMute.invoke(
                session,
                listOf(MuteEntry(id = mutedPeer, name = "Muted Resident", type = MuteType.AGENT, flags = MuteFlags.TEXT_CHAT)),
                false,
            )
            dispatchPacket(chatPacket("Muted Resident", mutedPeer, ChatType.START_TYPING))
            Thread.sleep(50L)
            assertTrue(
                "Muted sender START_TYPING must be suppressed",
                host.uiSoundPolicy.canPlay(UiSoundEffect.CHAT_TYPING, enabledSettings),
            )

            // Do Not Disturb suppresses typing audio.
            session.setDoNotDisturb(true)
            dispatchPacket(chatPacket("DND Peer", dndPeer, ChatType.START_TYPING))
            Thread.sleep(50L)
            assertTrue(
                "Do Not Disturb must suppress CHAT_TYPING sound",
                host.uiSoundPolicy.canPlay(UiSoundEffect.CHAT_TYPING, enabledSettings),
            )
            session.setDoNotDisturb(false)

            // RLVa @recvchat=n suppresses incoming typing peer and audio.
            session.rlva.enabled = true
            val _ = session.rlva.processCommand(
                objectId = UUID.randomUUID(),
                objectName = "Relay",
                rawMessage = "@recvchat=n",
                ownerId = selfId,
                timestampMs = System.currentTimeMillis(),
                ownerAuthorized = true,
            )
            dispatchPacket(chatPacket("RLVa Peer", rlvaPeer, ChatType.START_TYPING))
            Thread.sleep(50L)
            assertTrue(
                "RLVa @recvchat=n must suppress CHAT_TYPING sound",
                host.uiSoundPolicy.canPlay(UiSoundEffect.CHAT_TYPING, enabledSettings),
            )
        } finally {
            host.onActivityStopped()
            session.rlva.clearAll()
            session.rlva.enabled = originalRlva
            session.setDoNotDisturb(originalDnd)
            host.setAudio { originalAudio }
            host.uiSoundPolicy.resetCooldowns()
        }
    }
}
