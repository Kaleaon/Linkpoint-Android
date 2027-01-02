package app.linkpoint.viewer.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.keywordAlertsEnabled
import app.linkpoint.viewer.data.keywordAlertsHighlightStyle
import app.linkpoint.viewer.data.keywordAlertsIncludeAvatarName
import app.linkpoint.viewer.data.keywordAlertsList
import app.linkpoint.viewer.data.keywordAlertsWatchLocal
import app.linkpoint.viewer.data.keywordAlertsWholeWords
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeywordAlertsUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

        val containerNode = composeRule.onNodeWithTag("keyword_linkified_text", useUnmergedTree = true)
            .fetchSemanticsNode()
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertEquals(
            app.getString(FeatureSocialR.string.chat_keyword_alert_state_a11y),
            containerNode.config[SemanticsProperties.StateDescription],
        )
        assertTrue(
            containerNode.config[SemanticsActions.CustomActions].any {
                it.label == app.getString(R.string.chat_link_open_copy_menu_a11y)
            },
        )

        val node = containerNode.children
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

        // The plain-text "auction" keyword has contrast-verified highlight styling, while the URL's "auction" is untouched
        val keywordStart = message.indexOf("auction")
        val keywordEnd = keywordStart + "auction".length
        val highlightSpans = annotated.spanStyles.filter {
            it.item.background != Color.Unspecified &&
                it.item.fontWeight == FontWeight.Bold &&
                it.item.textDecoration == TextDecoration.Underline
        }
        assertEquals(1, highlightSpans.size)
        val span = highlightSpans.single()
        assertEquals(keywordStart, span.start)
        assertEquals(keywordEnd, span.end)
        assertEquals(1f, span.item.background.alpha, 0.0001f)
        assertTrue(
            "Inline keyword span must meet WCAG AA 4.5:1 contrast",
            ColorContrast.contrastRatio(span.item.color, span.item.background) >= ColorContrast.WCAG_AA_TEXT,
        )
    }

    @Test
    fun transcriptListDisplaysKeywordBadgeAndStateDescriptionWithoutHidingLinks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val matcher = KeywordAlertMatcher.compile(
            KeywordAlertConfig(
                enabled = true,
                rawKeywords = "auction",
                wholeWordsOnly = true,
                watchLocalChat = true,
            ),
        )
        val matchedMsg = TranscriptMessage(
            id = 42L,
            timestampMs = 1_700_000_000_000L,
            outgoing = false,
            senderHeader = "Aria Vance",
            bodyText = "Live auction at secondlife://Sandbox/128/128/24",
            senderId = UUID.randomUUID(),
            actionSenderName = "Aria Vance",
            isObject = false,
            isHistorical = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TranscriptList(
                    messages = listOf(matchedMsg),
                    emptyMessage = "Empty",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "chat_message_row_",
                    keywordMatcher = matcher,
                    keywordScope = KeywordAlertScope.LOCAL_CHAT,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("chat_keyword_alert_badge_42", useUnmergedTree = true).assertIsDisplayed()
        val rowNode = composeRule.onNodeWithTag("chat_message_row_42", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(
            app.getString(FeatureSocialR.string.chat_keyword_alert_state_a11y),
            rowNode.config[SemanticsProperties.StateDescription],
        )
        // Verify child Text with LinkAnnotation remains individually reachable (not merged away).
        val descendantText = findDescendantAnnotatedText(rowNode)
        assertNotNull("Expected descendant annotated text inside message bubble", descendantText)
        val links = descendantText!!.getLinkAnnotations(0, descendantText.length)
        assertEquals(1, links.size)
        assertTrue(links.single().item is LinkAnnotation.Clickable)
    }

    @Test
    fun conferenceChatDisplaysKeywordBadgeAndStateDescription() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setKeywordAlertsEnabled(true)
        app.host.setKeywordAlertsList("auction")
        app.host.setKeywordAlertsWatchPrivateIm(true)

        val sessionId = UUID.randomUUID()
        val senderId = UUID.randomUUID()
        val conference = ConferenceSession(
            sessionId = sessionId,
            title = "Event Crew",
            participantIds = setOf(senderId),
            participantNames = mapOf(senderId to "Aria Vance"),
        )
        val entry = ConferenceChatEntry(
            id = 77L,
            sessionId = sessionId,
            fromId = senderId,
            fromName = "Aria Vance",
            text = "The auction starts now!",
            timestampMs = 1_700_000_000_000L,
            outgoing = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ConferenceConversationView(
                    host = app.host,
                    conference = conference,
                    entries = listOf(entry),
                    mutedIds = emptySet(),
                    knownNames = mapOf(senderId to "Aria Vance"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("conference_keyword_alert_badge_77", useUnmergedTree = true).assertIsDisplayed()
        val cardNode = composeRule.onNodeWithTag("conference_message_row_77", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(
            app.getString(FeatureSocialR.string.chat_keyword_alert_state_a11y),
            cardNode.config[SemanticsProperties.StateDescription],
        )
    }

    @Test
    fun keywordAlertsSettingsPanelDisplaysPreviewBadgeAndWrapsToneButtonsAt200PercentScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setKeywordAlertsEnabled(true)
        app.host.setKeywordAlertsList("Kalea, music")
        app.host.setKeywordAlertsHighlightStyle(KeywordHighlightStyle.AMBER)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(180.dp)) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            KeywordAlertsSettingsPanel(
                                host = app.host,
                                presetGroup = PaletteFamily.CONSOLE_AMBER,
                            )
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_keyword_alerts_preview_badge", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val previewBubble = composeRule.onNodeWithTag("settings_keyword_alerts_preview_bubble", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertEquals(
            app.getString(FeatureSocialR.string.chat_keyword_alert_state_a11y),
            previewBubble.config[SemanticsProperties.StateDescription],
        )

        val _ = composeRule.onNodeWithTag("settings_keyword_alerts_os_settings").performScrollTo()

        val chooseBounds = composeRule.onNodeWithTag("settings_keyword_alerts_choose_tone").getUnclippedBoundsInRoot()
        val previewBounds = composeRule.onNodeWithTag("settings_keyword_alerts_preview_tone").getUnclippedBoundsInRoot()
        val osBounds = composeRule.onNodeWithTag("settings_keyword_alerts_os_settings").getUnclippedBoundsInRoot()

        // All three buttons must meet >= 48dp touch target height and stay within the 180dp viewport.
        for ((name, bounds) in listOf("chooseTone" to chooseBounds, "previewTone" to previewBounds, "osSettings" to osBounds)) {
            val height = bounds.bottom - bounds.top
            assertTrue("$name height ($height) must be >= 48.dp", height >= 48.dp)
            assertTrue("$name right (${bounds.right}) must fit within 180.dp viewport", bounds.right <= 180.dp)
        }

        // At 200% font scale on a narrow viewport, FlowRow must wrap onto at least two rows.
        assertTrue(
            "Expected FlowRow to wrap tone buttons onto multiple lines at 200% font scale " +
                "(choose=$chooseBounds, preview=$previewBounds, os=$osBounds)",
            osBounds.top > chooseBounds.top || previewBounds.top > chooseBounds.top,
        )
    }

    private fun findDescendantAnnotatedText(
        node: androidx.compose.ui.semantics.SemanticsNode,
    ): androidx.compose.ui.text.AnnotatedString? {
        if (SemanticsProperties.Text in node.config) {
            return node.config[SemanticsProperties.Text].firstOrNull()
        }
        for (child in node.children) {
            val found = findDescendantAnnotatedText(child)
            if (found != null) return found
        }
        return null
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
        composeRule.mainClock.advanceTimeBy(400L)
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
    fun keywordAlertsSettingsPanelBuffersRapidTypingCoalescesWritesAndUpdatesPreviewImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app)
        app.host.setKeywordAlertsEnabled(true)
        app.host.setKeywordAlertsList("")
        app.host.setKeywordAlertsNegativeList("")
        app.host.setKeywordAlertsIncludeAvatarName(false)
        app.host.setKeywordAlertsWholeWords(true)

        val persistedKeywordUpdates = mutableListOf<String>()
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
            if (key != null && key.contains("keyword_alerts_list")) {
                persistedKeywordUpdates += sp.getString(key, "").orEmpty()
            }
        }
        val rawPrefs = app.getSharedPreferences("linkpoint", Context.MODE_PRIVATE)
        rawPrefs.registerOnSharedPreferenceChangeListener(listener)

        try {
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
            composeRule.waitForIdle()

            val input = composeRule.onNodeWithTag("settings_keyword_alerts_input").performScrollTo()
            composeRule.mainClock.autoAdvance = false
            try {
                for (ch in listOf("K", "a", "l", "e", "a")) {
                    input.performTextInput(ch)
                    composeRule.mainClock.advanceTimeBy(40L)
                }
                composeRule.mainClock.advanceTimeByFrame()

                // Local draft preserves every character and drives live preview before debounce elapses.
                val editableText = input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
                assertEquals("Kalea", editableText)
                assertEquals("", app.host.keywordAlertConfig.value.rawKeywords)
                assertTrue(
                    "Rapid keystrokes must not persist before debounce window elapses",
                    persistedKeywordUpdates.isEmpty(),
                )
                val _ = composeRule.onNodeWithTag("settings_keyword_alerts_preview_badge", useUnmergedTree = true)
                    .assertExists()

                // Advance past the debounce window -> single coalesced persistence write.
                composeRule.mainClock.advanceTimeBy(400L)
                composeRule.mainClock.advanceTimeByFrame()
            } finally {
                composeRule.mainClock.autoAdvance = true
            }
            composeRule.waitForIdle()

            assertEquals("Kalea", app.host.keywordAlertConfig.value.rawKeywords)
            assertEquals("Kalea", prefs.keywordAlertsList)
            assertEquals(listOf("Kalea"), persistedKeywordUpdates)
        } finally {
            rawPrefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    @Test
    fun keywordAlertsSettingsPanelFlushesPendingDraftsOnBlurAndDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setKeywordAlertsEnabled(true)
        app.host.setKeywordAlertsList("")
        app.host.setKeywordAlertsNegativeList("")

        var showPanel by mutableStateOf(true)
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
        composeRule.waitForIdle()

        val positiveInput = composeRule.onNodeWithTag("settings_keyword_alerts_input").performScrollTo()
        val negativeInput = composeRule.onNodeWithTag("settings_keyword_alerts_negative_input").performScrollTo()

        composeRule.mainClock.autoAdvance = false
        try {
            positiveInput.performTextInput("auction")
            composeRule.mainClock.advanceTimeBy(50L)
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals("", app.host.keywordAlertConfig.value.rawKeywords)

            // Focusing the negative field blurs the positive field and flushes immediately.
            val _ = negativeInput.performClick()
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals("auction", app.host.keywordAlertConfig.value.rawKeywords)

            // Typing in negative field does not persist immediately, then disposing flushes immediately.
            negativeInput.performTextInput("spam")
            composeRule.mainClock.advanceTimeBy(50L)
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals("", app.host.keywordAlertConfig.value.rawNegativeKeywords)

            showPanel = false
            composeRule.mainClock.advanceTimeByFrame()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitForIdle()

        assertEquals("auction", app.host.keywordAlertConfig.value.rawKeywords)
        assertEquals("spam", app.host.keywordAlertConfig.value.rawNegativeKeywords)
    }

    @Test
    fun keywordAlertsSettingsPanelAccountScopeResetClearsUnsavedDrafts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setKeywordAlertsEnabled(true)
        app.host.setKeywordAlertsList("saved")
        app.host.setKeywordAlertsNegativeList("muted")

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
        composeRule.waitForIdle()

        val positiveInput = composeRule.onNodeWithTag("settings_keyword_alerts_input").performScrollTo()
        val negativeInput = composeRule.onNodeWithTag("settings_keyword_alerts_negative_input").performScrollTo()
        positiveInput.performTextClearance()
        positiveInput.performTextInput("unsaved_keyword")
        negativeInput.performTextClearance()
        negativeInput.performTextInput("unsaved_negative")

        val _ = composeRule.onNodeWithTag("keyword_alerts_account_scope_reset")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("confirm_destructive_confirm")
            .assertIsDisplayed()
            .performClick()
        composeRule.mainClock.advanceTimeBy(450L)
        composeRule.waitForIdle()

        assertEquals("", app.host.keywordAlertConfig.value.rawKeywords)
        assertEquals("", app.host.keywordAlertConfig.value.rawNegativeKeywords)
        assertEquals(
            "",
            composeRule.onNodeWithTag("settings_keyword_alerts_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text,
        )
        assertEquals(
            "",
            composeRule.onNodeWithTag("settings_keyword_alerts_negative_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text,
        )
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
    @Config(shadows = [ShadowPreviewRingtoneManager::class, ShadowPreviewRingtone::class])
    fun keywordAlertsTonePreviewRoutesThroughViewerHostPolicyAndStopsOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val audioManager = app.getSystemService(AudioManager::class.java)!!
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
