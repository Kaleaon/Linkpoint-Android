package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollAction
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
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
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
}
