package app.linkpoint.viewer.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.LinkAnnotation
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class KeywordAlertsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linkifiedMessageTextHighlightsKeywordsWithoutBreakingSlurlOrWebLinks() {
        val message = "Meet for the auction at secondlife://Sandbox/128/128/24 or https://example.com/auction-info"
        val matcher = KeywordAlertMatcher.compile(
            KeywordAlertConfig(
                enabled = true,
                rawKeywords = "auction",
                wholeWordsOnly = true,
                watchLocalChat = true,
            ),
        )
        val highlightColor = Color(0xFFFFB300)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LinkifiedMessageText(
                    messageId = "msg-1",
                    rawText = message,
                    onLinkClick = {},
                    keywordMatcher = matcher,
                    keywordScope = KeywordAlertScope.LOCAL_CHAT,
                    keywordHighlightColor = highlightColor,
                    modifier = Modifier.testTag("keyword_linkified_text"),
                )
            }
        }

        val node = composeRule.onNodeWithTag("keyword_linkified_text", useUnmergedTree = true)
            .fetchSemanticsNode()
            .children
            .first { SemanticsProperties.Text in it.config }
        val annotated = node.config[SemanticsProperties.Text].single()

        // Both SLURL and web URL remain clickable LinkAnnotation.Clickable spans
        val linkAnnotations = annotated.getLinkAnnotations(0, annotated.length)
        assertEquals(2, linkAnnotations.size)
        assertTrue(linkAnnotations.all { it.item is LinkAnnotation.Clickable })

        val slurlRange = message.indexOf("secondlife://Sandbox/128/128/24").let { it until (it + "secondlife://Sandbox/128/128/24".length) }
        val webRange = message.indexOf("https://example.com/auction-info").let { it until (it + "https://example.com/auction-info".length) }
        assertTrue(linkAnnotations.any { it.start == slurlRange.first && it.end == slurlRange.last + 1 })
        assertTrue(linkAnnotations.any { it.start == webRange.first && it.end == webRange.last + 1 })

        // The plain-text "auction" keyword is highlighted with the highlight color, while the URL's "auction" is untouched
        val keywordStart = message.indexOf("auction")
        val keywordEnd = keywordStart + "auction".length
        val highlightSpans = annotated.spanStyles.filter { it.item.background == highlightColor.copy(alpha = 0.14f) }
        assertEquals(1, highlightSpans.size)
        assertEquals(keywordStart, highlightSpans.single().start)
        assertEquals(keywordEnd, highlightSpans.single().end)
    }

    @Test
    fun keywordAlertsSettingsPanelUpdatesPrefsAndViewerHostConfig() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app)
        app.host.setKeywordAlertsEnabled(false)
        app.host.setKeywordAlertsList("")
        app.host.setKeywordAlertsIncludeAvatarName(true)
        app.host.setKeywordAlertsWholeWords(true)
        app.host.setKeywordAlertsWatchLocal(true)
        app.host.setKeywordAlertsWatchPrivateIm(true)
        app.host.setKeywordAlertsWatchGroup(true)
        app.host.setKeywordAlertsHighlightStyle(KeywordHighlightStyle.AMBER)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    KeywordAlertsSettingsPanel(
                        host = app.host,
                        presetGroup = PaletteFamily.CONSOLE_AMBER,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_keyword_alerts_enabled_toggle").performScrollTo().performClick()
        val inputNode = composeRule.onNodeWithTag("settings_keyword_alerts_input").performScrollTo()
        inputNode.performTextInput("raid, auction")
        val _ = composeRule.onNodeWithTag("settings_keyword_alerts_avatar_name_toggle").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("settings_keyword_alerts_whole_words_toggle").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("settings_keyword_scope_local").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("settings_keyword_highlight_primary").performScrollTo().performClick()
        composeRule.waitForIdle()

        val config = app.host.keywordAlertConfig.value
        assertTrue(config.enabled)
        assertEquals("raid, auction", config.rawKeywords)
        assertFalse(config.includeAvatarName)
        assertFalse(config.wholeWordsOnly)
        assertFalse(config.watchLocalChat)
        assertEquals(KeywordHighlightStyle.PRIMARY, config.highlightStyle)

        assertTrue(prefs.keywordAlertsEnabled)
        assertEquals("raid, auction", prefs.keywordAlertsList)
        assertFalse(prefs.keywordAlertsIncludeAvatarName)
        assertFalse(prefs.keywordAlertsWholeWords)
        assertFalse(prefs.keywordAlertsWatchLocal)
        assertEquals(KeywordHighlightStyle.PRIMARY, prefs.keywordAlertsHighlightStyle)
    }

    @Test
    fun soundScreenKeywordAlertsRowUpdatesPrefsAndViewerHostConfig() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app)
        app.host.setKeywordAlertsEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NotificationAlertsAndTonesPanel(host = app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("sound_notif_keyword_alerts_switch").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(app.host.keywordAlertConfig.value.enabled)
        assertTrue(prefs.keywordAlertsEnabled)
    }

    @Test
    @Config(
        sdk = [35],
        application = TestLinkpointApp::class,
        shadows = [ShadowPreviewRingtoneManager::class, ShadowPreviewRingtone::class],
    )
    fun keywordAlertsTonePreviewRoutesThroughViewerHostPolicyAndStopsOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val previousRingerMode = audioManager.ringerMode
        val wasInForeground = app.host.appInForeground.value

        app.host.setKeywordAlertsEnabled(true)
        app.host.setNotificationTone(BackgroundNotificationChannel.KEYWORD_ALERTS, null)
        if (!wasInForeground) {
            app.host.onActivityStarted()
        }

        var showPanel by mutableStateOf(true)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showPanel) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            KeywordAlertsSettingsPanel(
                                host = app.host,
                                presetGroup = PaletteFamily.CONSOLE_AMBER,
                            )
                        }
                    }
                }
            }

            // Blocked by OS Silent ringer mode policy -> preview must be suppressed.
            audioManager.ringerMode = AudioManager.RINGER_MODE_SILENT
            app.host.systemAudioPolicyGate.invalidateCachedState()
            app.host.systemAudioPolicyGate.warmUpAsync()
            val _ = composeRule.onNodeWithTag("settings_keyword_alerts_preview_tone")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertFalse(
                "Keyword alert preview must be suppressed when OS ringer mode is Silent",
                app.host.notificationTonePreview.isPreviewing.value,
            )

            // Permitted under normal ringer mode -> delegates to ViewerHost.notificationTonePreview.
            audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
            app.host.systemAudioPolicyGate.invalidateCachedState()
            app.host.systemAudioPolicyGate.warmUpAsync()
            composeRule.waitUntil(timeoutMillis = 2_000L) {
                app.host.systemAudioPolicyGate.allowsTonePreview()
            }
            val _ = composeRule.onNodeWithTag("settings_keyword_alerts_preview_tone")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()
            assertTrue(
                "Keyword alert preview must start via ViewerHost.notificationTonePreview when policy allows",
                app.host.notificationTonePreview.isPreviewing.value,
            )

            // Disposing the panel stops the active preview cleanly.
            showPanel = false
            composeRule.waitForIdle()
            assertFalse(
                "Disposing KeywordAlertsSettingsPanel must stop ViewerHost.notificationTonePreview",
                app.host.notificationTonePreview.isPreviewing.value,
            )
        } finally {
            app.host.stopNotificationTonePreview()
            audioManager.ringerMode = previousRingerMode
            app.host.systemAudioPolicyGate.invalidateCachedState()
            app.host.systemAudioPolicyGate.warmUpAsync()
            if (!wasInForeground) {
                app.host.onActivityStopped()
            }
        }
    }

    @Implements(RingtoneManager::class)
    class ShadowPreviewRingtoneManager {
        companion object {
            @JvmStatic
            @Implementation
            fun getRingtone(
                @Suppress("UNUSED_PARAMETER") context: Context,
                @Suppress("UNUSED_PARAMETER") ringtoneUri: Uri,
            ): Ringtone = Shadow.newInstanceOf(Ringtone::class.java)
        }
    }

    @Implements(Ringtone::class)
    class ShadowPreviewRingtone {
        private var playing: Boolean = false

        @Implementation
        fun setAudioAttributes(@Suppress("UNUSED_PARAMETER") attributes: AudioAttributes) = Unit

        @Implementation
        fun play() {
            playing = true
        }

        @Implementation
        fun stop() {
            playing = false
        }

        @Implementation
        fun isPlaying(): Boolean = playing
    }
}
