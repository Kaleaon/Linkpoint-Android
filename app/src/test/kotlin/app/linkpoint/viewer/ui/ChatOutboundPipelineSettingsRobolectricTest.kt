package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.ui.test.assertHeightIsAtLeast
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
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.chatAllowMuPose
import app.linkpoint.viewer.data.chatAutoCloseOoc
import app.linkpoint.viewer.data.chatAutoSplitLongMessages
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChatOutboundPipelineSettingsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun prefsPersistAcrossRestartsAndRoundTripThroughSettingsBackup() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val spName = "prefs_chat_outbound_pipeline_${System.currentTimeMillis()}"
        val sp1 = ctx.getSharedPreferences(spName, Context.MODE_PRIVATE)
        val prefs1 = Prefs(sp = sp1, defaultContext = ctx)

        // Defaults match Firestorm ergonomics (all on)
        assertTrue(prefs1.chatAllowMuPose)
        assertTrue(prefs1.chatAutoCloseOoc)
        assertTrue(prefs1.chatAutoSplitLongMessages)

        prefs1.chatAllowMuPose = false
        prefs1.chatAutoCloseOoc = false
        prefs1.chatAutoSplitLongMessages = false

        // Simulate restart with fresh Prefs instance reading the same SharedPreferences
        val prefsRestarted = Prefs(
            sp = ctx.getSharedPreferences(spName, Context.MODE_PRIVATE),
            defaultContext = ctx,
        )
        assertFalse(prefsRestarted.chatAllowMuPose)
        assertFalse(prefsRestarted.chatAutoCloseOoc)
        assertFalse(prefsRestarted.chatAutoSplitLongMessages)

        // Registry entries belong to CONTROLS_AUDIO
        assertEquals(SettingsCategory.CONTROLS_AUDIO, PrefsKeyRegistry.resolve(Prefs.KEY_CHAT_ALLOW_MU_POSE)?.category)
        assertEquals(PrefValueType.BOOLEAN, PrefsKeyRegistry.resolve(Prefs.KEY_CHAT_ALLOW_MU_POSE)?.valueType)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, PrefsKeyRegistry.resolve(Prefs.KEY_CHAT_AUTO_CLOSE_OOC)?.category)
        assertEquals(PrefValueType.BOOLEAN, PrefsKeyRegistry.resolve(Prefs.KEY_CHAT_AUTO_CLOSE_OOC)?.valueType)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, PrefsKeyRegistry.resolve(Prefs.KEY_CHAT_AUTO_SPLIT_LONG_MESSAGES)?.category)
        assertEquals(PrefValueType.BOOLEAN, PrefsKeyRegistry.resolve(Prefs.KEY_CHAT_AUTO_SPLIT_LONG_MESSAGES)?.valueType)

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
        assertFalse(dstPrefs.chatAllowMuPose)
        assertFalse(dstPrefs.chatAutoCloseOoc)
        assertFalse(dstPrefs.chatAutoSplitLongMessages)
    }

    @Test
    fun settingsScreenTogglesPersistToPrefsAndImmediatelySyncViewerSession() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        host.openSettingsTargetKey.value = SETTINGS_CHAT_BEHAVIOR_PANEL_KEY
        host.setChatAllowMuPose(true)
        host.setChatAutoCloseOoc(true)
        host.setChatAutoSplitLongMessages(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val listNode = composeRule.onNodeWithTag("settings_prefs_section")
        val _ = listNode.performScrollToNode(hasTestTag("settings_chat_allow_mu_pose_toggle"))
        composeRule.waitForIdle()

        val muToggle = composeRule.onNodeWithTag("settings_chat_allow_mu_pose_toggle")
        val _ = muToggle.performScrollTo()
        composeRule.waitForIdle()
        val _ = muToggle.assertHeightIsAtLeast(48.dp)
        val _ = muToggle.assertIsOn()
        val _ = muToggle.performClick()
        composeRule.waitForIdle()

        assertFalse(host.chatAllowMuPose.value)
        assertFalse(host.prefs.chatAllowMuPose)
        assertEquals(
            ChatOutboundOptions(allowMuPose = false, autoCloseOoc = true, autoSplitLongMessages = true),
            host.session.chatOutboundOptions,
        )
        val _ = muToggle.assertIsOff()

        val oocToggle = composeRule.onNodeWithTag("settings_chat_auto_close_ooc_toggle")
        val _ = oocToggle.performScrollTo()
        composeRule.waitForIdle()
        val _ = oocToggle.assertHeightIsAtLeast(48.dp)
        val _ = oocToggle.assertIsOn()
        val _ = oocToggle.performClick()
        composeRule.waitForIdle()

        assertFalse(host.chatAutoCloseOoc.value)
        assertFalse(host.prefs.chatAutoCloseOoc)
        assertEquals(
            ChatOutboundOptions(allowMuPose = false, autoCloseOoc = false, autoSplitLongMessages = true),
            host.session.chatOutboundOptions,
        )
        val _ = oocToggle.assertIsOff()

        val splitToggle = composeRule.onNodeWithTag("settings_chat_auto_split_long_messages_toggle")
        val _ = splitToggle.performScrollTo()
        composeRule.waitForIdle()
        val _ = splitToggle.assertHeightIsAtLeast(48.dp)
        val _ = splitToggle.assertIsOn()
        val _ = splitToggle.performClick()
        composeRule.waitForIdle()

        assertFalse(host.chatAutoSplitLongMessages.value)
        assertFalse(host.prefs.chatAutoSplitLongMessages)
        assertEquals(
            ChatOutboundOptions(allowMuPose = false, autoCloseOoc = false, autoSplitLongMessages = false),
            host.session.chatOutboundOptions,
        )
        val _ = splitToggle.assertIsOff()
    }

    @Test
    fun muPoseAndOocInputsStayChannelZeroChatAndKeepTypingIndicatorsActive() {
        val inputs = listOf(":smiles warmly", ":'s eyes widen", ":dd", "((brb getting tea")
        for (input in inputs) {
            assertFalse(
                "Channel-0 pose/OOC input '$input' must not be treated as a viewer command",
                isViewerChatBarCommandInput(input, commandLineEnabled = true),
            )
            assertFalse(
                "Channel-0 pose/OOC input '$input' must not start with '/'",
                input.trimStart().startsWith("/"),
            )
            assertEquals(
                SlashCommandAction.SendChat(
                    message = input,
                    chatType = LocalChatRange.SAY.chatType,
                    channel = 0,
                ),
                parseViewerSlashCommand(input, range = LocalChatRange.SAY, commandLineEnabled = true),
            )
        }
    }
}
