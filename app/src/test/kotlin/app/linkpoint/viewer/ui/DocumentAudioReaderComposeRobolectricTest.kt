package app.linkpoint.viewer.ui

import android.media.AudioManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.DocumentAudioDocument
import app.linkpoint.viewer.audio.DocumentAudioPlaybackStatus
import app.linkpoint.viewer.audio.DocumentAudioReaderController
import app.linkpoint.viewer.audio.DocumentAudioReaderState
import app.linkpoint.viewer.audio.DocumentAudioSourceKind
import app.linkpoint.viewer.audio.SpokenReadoutEngineStatus
import app.linkpoint.viewer.audio.SpokenReadoutTtsEngine
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class DocumentAudioReaderComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        testScope.cancel()
    }

    private data class RecordedSpeech(
        val text: String,
        val localeTag: String?,
        val speechRate: Float,
    )

    private class FakeTtsEngine(
        var initStatus: SpokenReadoutEngineStatus = SpokenReadoutEngineStatus.READY,
        var supportedLanguages: Set<String> = setOf("en", "es"),
    ) : SpokenReadoutTtsEngine {
        val spoken = mutableListOf<RecordedSpeech>()

        override fun initialize(onReady: (SpokenReadoutEngineStatus) -> Unit) {
            onReady(initStatus)
        }

        override fun isLanguageAvailable(localeTag: String): Boolean {
            val lang = Locale.forLanguageTag(localeTag).language.lowercase(Locale.ROOT)
            return lang in supportedLanguages
        }

        override fun speak(
            utteranceId: String,
            text: String,
            localeTag: String?,
            volume: Float,
            speechRate: Float,
            onDone: (String) -> Unit,
            onError: (String, Int) -> Unit,
        ): Boolean {
            if (initStatus != SpokenReadoutEngineStatus.READY) return false
            val _ = spoken.add(RecordedSpeech(text = text, localeTag = localeTag, speechRate = speechRate))
            return true
        }

        override fun stop() = Unit
        override fun shutdown() = Unit
    }

    private class GrantingFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonVoiceFocus(token: Long) = Unit

        override fun requestSpokenReadoutFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonSpokenReadoutFocus(token: Long) = Unit

        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED

        override fun abandonMediaFocus(token: Long) = Unit
    }

    private fun createController(
        engine: FakeTtsEngine = FakeTtsEngine(),
        translationsProvider: () -> Map<String, MessageTranslationState> = { emptyMap() },
    ): DocumentAudioReaderController = DocumentAudioReaderController(
        engine = engine,
        audioFocusCoordinator = AppAudioFocusCoordinator(GrantingFocusBridge()),
        settingsProvider = { AudioSettings(spokenReadoutEnabled = false) },
        scope = testScope,
        contentTranslationStatesProvider = translationsProvider,
        splitDispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun notecardReaderControlBarHighlightsParagraphsCyclesSpeedAndEnforcesTouchTargets() {
        val engine = FakeTtsEngine()
        val controller = createController(engine)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "nc-audio-1",
                    title = "Grid Event Handbook",
                    loading = false,
                    error = null,
                    body = "Welcome to the annual festival.\n\nPlease respect parcel boundaries.\n\nEnjoy the live music.",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                    documentAudioReader = controller,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("document_audio_control_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("document_audio_play_pause_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("document_audio_prev_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("document_audio_next_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("document_audio_stop_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("document_audio_speed_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("1.0x")

        // Tap Play -> starts reading paragraph 1 of 3 and highlights paragraph 0.
        val _ = composeRule.onNodeWithTag("document_audio_play_pause_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("document_audio_status_label")
            .assertTextContains("Paragraph 1 of 3")
        val _ = composeRule.onNodeWithTag("notecard_paragraph_active_0", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Tap Next Paragraph -> advances to paragraph 2 of 3 and highlights paragraph 1.
        val _ = composeRule.onNodeWithTag("document_audio_next_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("document_audio_status_label")
            .assertTextContains("Paragraph 2 of 3")
        val _ = composeRule.onNodeWithTag("notecard_paragraph_active_1", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Cycle speed -> 1.25x.
        val _ = composeRule.onNodeWithTag("document_audio_speed_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("document_audio_speed_button")
            .assertTextContains("1.25x")
        assertEquals(1.25f, engine.spoken.last().speechRate, 0.001f)

        // Stop returns to idle.
        val _ = composeRule.onNodeWithTag("document_audio_stop_button").performClick()
        composeRule.waitForIdle()
        assertEquals(DocumentAudioPlaybackStatus.IDLE, controller.state.value.status)
    }

    @Test
    fun notecardReaderDisplaysDegradedNoticeWhenTtsEngineIsUnavailable() {
        val engine = FakeTtsEngine(initStatus = SpokenReadoutEngineStatus.UNAVAILABLE)
        val controller = createController(engine)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "nc-degraded",
                    title = "Degraded Notice Card",
                    loading = false,
                    error = null,
                    body = "First paragraph.",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                    documentAudioReader = controller,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("document_audio_play_pause_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("document_audio_degraded_notice")
            .assertIsDisplayed()
            .assertTextContains("No on-device Text-to-Speech engine is available", substring = true)
    }

    @Test
    fun notecardReaderPlaysTranslatedTextWithBcp47Locale() {
        val engine = FakeTtsEngine(supportedLanguages = setOf("en", "es"))
        val contentKey = "notecard:nc-es-1"
        val translations = mapOf(
            contentKey to MessageTranslationState.Translated(
                translatedText = "Hola vecinos.\n\nBienvenidos.",
                sourceLanguage = "en",
                targetLanguage = "es",
            ),
        )
        val controller = createController(engine, translationsProvider = { translations })

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                NotecardReaderBottomSheet(
                    notecardKey = "nc-es-1",
                    title = "Greeting",
                    loading = false,
                    error = null,
                    body = "Hello neighbors.\n\nWelcome.",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                    documentAudioReader = controller,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("document_audio_play_pause_button").performClick()
        composeRule.waitForIdle()
        assertTrue(engine.spoken.isNotEmpty())
        assertEquals("Hola vecinos.", engine.spoken.last().text)
        assertEquals("es", engine.spoken.last().localeTag)
    }

    @Test
    fun groupNoticeCardShowsListenActionWith48DpTargetAndInlineStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val noticeId = UUID.fromString("50000000-0000-0000-0000-000000000001")
        val notice = GroupNotice(
            id = noticeId,
            groupId = UUID.fromString("50000000-0000-0000-0000-000000000002"),
            groupName = "Builders Guild",
            senderName = "Alice Builder",
            subject = "Weekly Build Contest",
            body = "Submissions close Friday at noon SLT.\n\nPrizes will be awarded at the main stage.",
            timestampMs = 1_700_000_000_000L,
            hasAttachment = false,
            attachmentAssetType = 0,
            attachmentName = "",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GroupNoticeCard(
                        notice = notice,
                        host = app.host,
                        exportScope = testScope,
                        showGroupName = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val listenBtn = composeRule.onNodeWithTag("notice_listen_$noticeId")
        val _ = listenBtn
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Listen")

        val _ = listenBtn.performClick()
        composeRule.waitForIdle()
        assertEquals("group_notice:$noticeId", app.host.documentAudioReader.state.value.documentId)
        app.host.documentAudioReader.stop()
    }

    @Test
    fun miniPlayerBarDisplaysTitleProgressAndEnforces48DpTargets() {
        var playPauseClicks = 0
        var nextClicks = 0
        var closeClicks = 0

        val activeState = DocumentAudioReaderState(
            documentId = "nc-mini",
            title = "Autumn Market Event Guide",
            sourceKind = DocumentAudioSourceKind.NOTECARD,
            status = DocumentAudioPlaybackStatus.PLAYING,
            engineStatus = SpokenReadoutEngineStatus.READY,
            paragraphs = listOf("Para 1", "Para 2", "Para 3"),
            currentParagraphIndex = 1,
            playbackRate = 1.25f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DocumentAudioMiniPlayerBar(
                    state = activeState,
                    onPlayPause = { playPauseClicks++ },
                    onNextParagraph = { nextClicks++ },
                    onClose = { closeClicks++ },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("document_audio_mini_player_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("document_audio_mini_title")
            .assertTextContains("Autumn Market Event Guide")
        val _ = composeRule.onNodeWithTag("document_audio_mini_progress")
            .assertTextContains("Paragraph 2 of 3")

        val _ = composeRule.onNodeWithTag("document_audio_mini_play_pause")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("document_audio_mini_next")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("document_audio_mini_close")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, playPauseClicks)
        assertEquals(1, nextClicks)
        assertEquals(1, closeClicks)
    }
}
