package app.linkpoint.viewer.ui

import android.media.AudioManager
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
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
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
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
import org.robolectric.RuntimeEnvironment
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

    @Test
    fun miniPlayerBarClampsToBookLeadingPaneInLtrAndRtlAndRemainsFullWidthInFlatAndTabletop() {
        RuntimeEnvironment.setQualifiers("w800dp-h900dp-port")
        val activeState = DocumentAudioReaderState(
            documentId = "nc-book-mini",
            title = "Foldable Audio Guide",
            sourceKind = DocumentAudioSourceKind.NOTECARD,
            status = DocumentAudioPlaybackStatus.PLAYING,
            engineStatus = SpokenReadoutEngineStatus.READY,
            paragraphs = listOf("Para 1", "Para 2"),
            currentParagraphIndex = 0,
            playbackRate = 1.0f,
        )
        var activePosture by mutableStateOf(WindowPostureState.FLAT)
        var activeDirection by mutableStateOf(LayoutDirection.Ltr)
        var densityScale = 1f

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            CompositionLocalProvider(
                LocalWindowPosture provides activePosture,
                LocalLayoutDirection provides activeDirection,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    DocumentAudioMiniPlayerBar(
                        state = activeState,
                        onPlayPause = {},
                        onNextParagraph = {},
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(
                left = (390f * densityScale).toInt(),
                top = 0,
                right = (410f * densityScale).toInt(),
                bottom = (900f * densityScale).toInt(),
            ),
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(
                left = 0,
                top = (440f * densityScale).toInt(),
                right = (800f * densityScale).toInt(),
                bottom = (460f * densityScale).toInt(),
            ),
        )

        // BOOK LTR: stays strictly in physical left leading pane [0..390dp].
        composeRule.runOnUiThread {
            activePosture = bookPosture
            activeDirection = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()
        val bookLtrBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "BOOK LTR mini-player ($bookLtrBounds) must stay clear of hinge [390..410dp]",
            bookLtrBounds.left.value >= -1.5f && bookLtrBounds.right.value <= 391.5f,
        )

        // BOOK RTL: mirrors to physical right leading pane [410..800dp].
        composeRule.runOnUiThread {
            activeDirection = LayoutDirection.Rtl
        }
        composeRule.waitForIdle()
        val bookRtlBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "BOOK RTL mini-player ($bookRtlBounds) must mirror to right pane [410..800dp]",
            bookRtlBounds.left.value >= 408.5f && bookRtlBounds.right.value <= 801.5f,
        )

        // FLAT: remains full-width.
        composeRule.runOnUiThread {
            activePosture = WindowPostureState.FLAT
            activeDirection = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()
        val flatBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "FLAT mini-player ($flatBounds) must remain full-width",
            flatBounds.width.value >= 700f,
        )

        // TABLETOP: remains full-width.
        composeRule.runOnUiThread {
            activePosture = tabletopPosture
            activeDirection = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()
        val tabletopBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "TABLETOP mini-player ($tabletopBounds) must remain full-width",
            tabletopBounds.width.value >= 700f,
        )
    }

    @Test
    fun shellScaffoldFrameSubtractsStartRailAndClampsAudioMiniPlayerToBookLeadingPane() {
        RuntimeEnvironment.setQualifiers("w840dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-shell-book",
                title = "Shell BOOK Reader",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Paragraph one.\n\nParagraph two.",
            ),
        )
        try {
            var useStartRail by mutableStateOf(false)
            var activeDirection by mutableStateOf(LayoutDirection.Ltr)
            var densityScale = 1f

            composeRule.setContent {
                densityScale = LocalDensity.current.density
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = (410f * densityScale).toInt(),
                        top = 0,
                        right = (430f * densityScale).toInt(),
                        bottom = (900f * densityScale).toInt(),
                    ),
                )
                CompositionLocalProvider(
                    LocalWindowPosture provides bookPosture,
                    LocalLayoutDirection provides activeDirection,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        val state = ShellChromeState(
                            title = "Welcome Hub",
                            subtitle = "128, 128, 25",
                            balance = "L$1,000",
                            isWide = useStartRail,
                            isCompactHeight = false,
                            viewportWidthDp = 840.dp,
                            splitMode = SplitCockpitMode.BOOK,
                            snack = SnackbarHostState(),
                            host = host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = LocalLinkpointLayout.current,
                            look = LocalLinkpointLook.current,
                            packGeometry = LpLayoutModel.geometryFor(LayoutPacks.DEFAULT.key),
                        )
                        Row(modifier = Modifier.fillMaxSize()) {
                            if (useStartRail) {
                                Box(modifier = Modifier.width(84.dp).fillMaxHeight())
                            }
                            ShellScaffoldFrame(
                                state = state,
                                modifier = Modifier.weight(1f),
                                consumeStartInsetForRail = useStartRail,
                            ) {
                                Text("Shell Content")
                            }
                        }
                    }
                }
            }

            // Without start rail in BOOK LTR: bar stays in [0..410dp].
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
            }
            composeRule.waitForIdle()
            val noRailBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "BOOK LTR mini-player without rail ($noRailBounds) must stay <= 410dp",
                noRailBounds.left.value >= -1.5f && noRailBounds.right.value <= 411.5f,
            )

            // With 84dp docked start rail in BOOK LTR: bar starts after 84dp and stays <= 410dp.
            composeRule.runOnUiThread {
                useStartRail = true
                activeDirection = LayoutDirection.Ltr
            }
            composeRule.waitForIdle()
            val withRailLtrBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "BOOK LTR mini-player with 84dp rail ($withRailLtrBounds) must stay in [84..410dp]",
                withRailLtrBounds.left.value >= 82.5f && withRailLtrBounds.right.value <= 411.5f,
            )

            // With 84dp docked start rail in BOOK RTL: bar stays in [430..756dp].
            composeRule.runOnUiThread {
                activeDirection = LayoutDirection.Rtl
            }
            composeRule.waitForIdle()
            val withRailRtlBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "BOOK RTL mini-player with 84dp rail ($withRailRtlBounds) must stay in [430..756dp]",
                withRailRtlBounds.left.value >= 428.5f && withRailRtlBounds.right.value <= 757.5f,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }

    @Test
    fun miniPlayerBarAppliesConditionalBottomSystemBarPaddingOnlyWhenEnabled() {
        lateinit var hostView: View
        var applyBottomPadding by mutableStateOf(true)
        val viewportHeight = 600.dp
        val activeState = DocumentAudioReaderState(
            documentId = "nc-insets",
            title = "Inset Clearance Guide",
            sourceKind = DocumentAudioSourceKind.NOTECARD,
            status = DocumentAudioPlaybackStatus.PLAYING,
            engineStatus = SpokenReadoutEngineStatus.READY,
            paragraphs = listOf("Para 1", "Para 2"),
            currentParagraphIndex = 0,
            playbackRate = 1.0f,
        )

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier.size(width = 411.dp, height = viewportHeight),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    DocumentAudioMiniPlayerBar(
                        state = activeState,
                        onPlayPause = {},
                        onNextParagraph = {},
                        onClose = {},
                        applyBottomSystemBarPadding = applyBottomPadding,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (48f * density).toInt()))
            .build()
        composeRule.runOnUiThread {
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()

        val paddedBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Enabled bottom system-bar padding must lift mini-player bottom (${paddedBounds.bottom}) above 48.dp navBar",
            paddedBounds.bottom <= viewportHeight - 48.dp + 1.dp,
        )

        composeRule.runOnUiThread {
            applyBottomPadding = false
        }
        composeRule.waitForIdle()

        val unpaddedBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Disabled bottom system-bar padding must not add 48.dp inset (bottom=${unpaddedBounds.bottom})",
            unpaddedBounds.bottom > viewportHeight - 24.dp,
        )
    }

    @Test
    fun shellScaffoldFrameAppliesMiniPlayerNavInsetOnlyWhenNoDockedBarOrSoftKeyBarBelow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-scaffold-insets",
                title = "Scaffold Inset Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Paragraph one.\n\nParagraph two.",
            ),
        )
        try {
            lateinit var hostView: View
            var showDockedBottomBar by mutableStateOf(true)
            var keypadActive by mutableStateOf(false)
            val viewportHeight = 700.dp

            composeRule.setContent {
                hostView = LocalView.current
                CompositionLocalProvider(
                    LocalKeypadMode provides KeypadModeState(
                        developerOverride = if (keypadActive) KeypadModeOverride.FORCE_ON else KeypadModeOverride.AUTO,
                    ),
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        val state = ShellChromeState(
                            title = "Welcome Hub",
                            subtitle = "128, 128, 25",
                            balance = "L$1,000",
                            isWide = false,
                            isCompactHeight = false,
                            viewportWidthDp = 411.dp,
                            snack = SnackbarHostState(),
                            host = host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = LocalLinkpointLayout.current,
                            look = LocalLinkpointLook.current,
                            packGeometry = LpLayoutModel.geometryFor(LayoutPacks.DEFAULT.key),
                        )
                        Box(Modifier.size(width = 411.dp, height = viewportHeight)) {
                            ShellScaffoldFrame(
                                state = state,
                                bottomBar = if (showDockedBottomBar) {
                                    {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .safeBottomBarPadding()
                                                .height(56.dp)
                                                .testTag("test_docked_bottom_bar"),
                                        )
                                    }
                                } else {
                                    null
                                },
                            ) {
                                Text("Shell Content")
                            }
                        }
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
            }
            composeRule.waitForIdle()

            val density = hostView.resources.displayMetrics.density
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (48f * density).toInt()))
                .build()
            composeRule.runOnUiThread {
                val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
            }
            composeRule.waitForIdle()

            // 1. Docked bottom bar visible below mini-player: no extra 48.dp navBar gap between them.
            val miniWithBottomBar = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val dockedBarBounds = composeRule.onNodeWithTag("test_docked_bottom_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val gapAboveBottomBar = dockedBarBounds.top - miniWithBottomBar.bottom
            assertTrue(
                "No extra navBar gap between mini-player and docked bottomBar (gap=$gapAboveBottomBar)",
                gapAboveBottomBar in (-1.dp)..16.dp,
            )

            // 2. SoftKeyBar visible below mini-player (bottomBar = null): no extra 48.dp navBar gap between them.
            composeRule.runOnUiThread {
                showDockedBottomBar = false
                keypadActive = true
            }
            composeRule.waitForIdle()
            val miniWithSoftKey = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val softKeyBounds = composeRule.onNodeWithTag("soft_key_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val gapAboveSoftKey = softKeyBounds.top - miniWithSoftKey.bottom
            assertTrue(
                "No extra navBar gap between mini-player and SoftKeyBar (gap=$gapAboveSoftKey)",
                gapAboveSoftKey in (-1.dp)..16.dp,
            )

            // 3. Neither bottomBar nor SoftKeyBar visible: mini-player itself clears 48.dp navBar.
            composeRule.runOnUiThread {
                keypadActive = false
            }
            composeRule.waitForIdle()
            val miniStandalone = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Standalone mini-player bottom (${miniStandalone.bottom}) must clear 48.dp navBar (max=${viewportHeight - 48.dp})",
                miniStandalone.bottom <= viewportHeight - 48.dp + 1.dp,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }
}
