package app.linkpoint.viewer.voice

import android.speech.SpeechRecognizer
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.chat.AdHocTranslationOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.TimeZone
import java.util.UUID

class VoiceLiveCaptionControllerTest {

    private class FakeRecognizerClient : VoiceCaptionRecognizerClient {
        var startCount = 0
        var stopCount = 0
        var releaseCount = 0
        var activeRingBuffer: VoiceCaptionPcmRingBuffer? = null
        var callback: VoiceCaptionRecognizerCallback? = null
        var lastLanguageTagOverride: String? = null

        override fun start(ringBuffer: VoiceCaptionPcmRingBuffer, callback: VoiceCaptionRecognizerCallback) {
            startCount++
            activeRingBuffer = ringBuffer
            this.callback = callback
            lastLanguageTagOverride = null
        }

        override fun start(
            ringBuffer: VoiceCaptionPcmRingBuffer,
            callback: VoiceCaptionRecognizerCallback,
            languageTagOverride: String?,
        ) {
            startCount++
            activeRingBuffer = ringBuffer
            this.callback = callback
            lastLanguageTagOverride = languageTagOverride
        }

        override fun stop() {
            stopCount++
        }

        override fun release() {
            releaseCount++
        }
    }

    @Test
    fun unsupportedApiBelow33GatesToggleAudioTapAndRecognizer() {
        val recognizer = FakeRecognizerClient()
        var tapEnabled = false
        var tapSink: VoiceRemoteAudioSink? = null

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { false },
            recognizerClient = recognizer,
            setAudioTap = { enabled, sink ->
                tapEnabled = enabled
                tapSink = sink
            },
            resolveSpeakerName = { null },
            initialEnabled = true,
        )

        assertFalse(controller.state.value.supported)
        assertFalse(controller.state.value.enabled)
        assertFalse(controller.state.value.active)

        controller.setEnabled(true)
        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)

        assertFalse(controller.state.value.enabled)
        assertFalse(controller.state.value.active)
        assertFalse(tapEnabled)
        assertNull(tapSink)
        assertEquals(0, recognizer.startCount)
    }

    @Test
    fun lifecycleStartsTapAndRecognizerOnlyWhenEnabledAndConnected() {
        val recognizer = FakeRecognizerClient()
        var tapEnabled = false
        var tapSink: VoiceRemoteAudioSink? = null

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { enabled, sink ->
                tapEnabled = enabled
                tapSink = sink
            },
            resolveSpeakerName = { null },
            initialEnabled = false,
        )

        // Connected while opted out -> stays inactive.
        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        assertFalse(tapEnabled)
        assertEquals(0, recognizer.startCount)
        assertFalse(controller.state.value.active)

        // Opt in mid-call -> starts tap and recognizer, feeds PCM into ring buffer.
        controller.setEnabled(true)
        assertTrue(tapEnabled)
        assertNotNull(tapSink)
        assertEquals(1, recognizer.startCount)
        assertTrue(controller.state.value.active)
        assertFalse(controller.ringBuffer.isClosed)

        val pcm = ByteBuffer.allocate(320).order(ByteOrder.LITTLE_ENDIAN)
        repeat(160) { pcm.putShort(1234) }
        pcm.flip()
        tapSink?.onRemoteAudioData(pcm, 16, 16_000, 1, 160, 0L)
        assertEquals(320, controller.ringBuffer.availableBytes)

        // Disconnecting voice stops tap, closes ring buffer, stops recognizer.
        controller.onVoiceSessionStateChanged(VoiceSessionState.CLOSED)
        assertFalse(tapEnabled)
        assertNull(tapSink)
        assertTrue(controller.ringBuffer.isClosed)
        assertEquals(1, recognizer.stopCount)
        assertFalse(controller.state.value.active)
    }

    @Test
    fun attributesPartialAndFinalCaptionsToHighestEnergyRemoteSpeaker() {
        val recognizer = FakeRecognizerClient()
        val localId = UUID.randomUUID()
        val aliceId = UUID.randomUUID()
        val bobId = UUID.randomUUID()
        val names = mapOf(
            localId to "Local Resident",
            aliceId to "Alice Linden",
            bobId to "Bob Builder",
        )
        var nowMs = 1_000L

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { names[it] },
            localAgentIdProvider = { localId },
            initialEnabled = true,
            speakerHoldWindowMs = 2_500L,
            clockMs = { nowMs },
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        // Local user has highest level, Alice is louder than Bob -> Alice wins (local ignored).
        controller.onParticipantsUpdated(
            mapOf(
                localId to VoiceParticipant(agentId = localId, level = 0.99f, speaking = true),
                aliceId to VoiceParticipant(agentId = aliceId, level = 0.72f, speaking = true),
                bobId to VoiceParticipant(agentId = bobId, level = 0.35f, speaking = true),
            ),
        )

        recognizer.callback?.onPartialCaption("hello from")
        val partialState = controller.state.value
        assertEquals("Alice Linden", partialState.partialSegment?.speakerName)
        assertEquals("hello from", partialState.partialSegment?.text)
        assertFalse(partialState.partialSegment?.isFinal ?: true)
        assertEquals(1, partialState.visibleLines(2).size)

        // Speech energy drops just before ASR finalizes -> hold window retains Alice.
        nowMs += 800L
        controller.onParticipantsUpdated(
            mapOf(
                aliceId to VoiceParticipant(agentId = aliceId, level = 0.0f, speaking = false),
                bobId to VoiceParticipant(agentId = bobId, level = 0.0f, speaking = false),
            ),
        )
        recognizer.callback?.onFinalCaption("hello from the welcome hub")

        val afterFirstFinal = controller.state.value
        assertNull(afterFirstFinal.partialSegment)
        assertEquals(1, afterFirstFinal.segments.size)
        assertEquals("Alice Linden", afterFirstFinal.segments[0].speakerName)
        assertEquals("hello from the welcome hub", afterFirstFinal.segments[0].text)
        assertTrue(afterFirstFinal.segments[0].isFinal)

        // Bob starts speaking next.
        nowMs += 500L
        controller.onParticipantsUpdated(
            mapOf(
                aliceId to VoiceParticipant(agentId = aliceId, level = 0.0f, speaking = false),
                bobId to VoiceParticipant(agentId = bobId, level = 0.85f, speaking = true),
            ),
        )
        recognizer.callback?.onPartialCaption("welcome aboard")

        val visible = controller.state.value.visibleLines(maxLines = 2)
        assertEquals(2, visible.size)
        assertEquals("Alice Linden", visible[0].speakerName)
        assertEquals("Bob Builder", visible[1].speakerName)
        assertFalse(visible[1].isFinal)

        val transcript = controller.state.value.formatTranscript { "12:00:00" }
        assertEquals(
            "[12:00:00] Alice Linden: hello from the welcome hub\n[12:00:00] Bob Builder: welcome aboard",
            transcript,
        )
    }

    @Test
    fun recoverableErrorClearsPartialWhileFatalErrorSurfacesTypedError() {
        val recognizer = FakeRecognizerClient()
        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { null },
            initialEnabled = true,
        )
        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        recognizer.callback?.onPartialCaption("testing")
        assertNotNull(controller.state.value.partialSegment)

        recognizer.callback?.onRecognizerError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, recoverable = true)
        assertNull(controller.state.value.partialSegment)
        assertNull(controller.state.value.error)

        recognizer.callback?.onRecognizerError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, recoverable = false)
        assertEquals(VoiceCaptionError.LANGUAGE_UNAVAILABLE, controller.state.value.error)

        controller.clearTranscript()
        assertNull(controller.state.value.error)
        assertTrue(controller.state.value.segments.isEmpty())
    }

    @Test
    fun mapErrorCoversAllVoiceCaptionErrorVariants() {
        assertEquals(
            VoiceCaptionError.LANGUAGE_UNAVAILABLE,
            VoiceLiveCaptionController.mapError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED),
        )
        assertEquals(
            VoiceCaptionError.LANGUAGE_UNAVAILABLE,
            VoiceLiveCaptionController.mapError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE),
        )
        assertEquals(
            VoiceCaptionError.RECOGNIZER_BUSY,
            VoiceLiveCaptionController.mapError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY),
        )
        assertEquals(
            VoiceCaptionError.AUDIO_INTERRUPTED,
            VoiceLiveCaptionController.mapError(SpeechRecognizer.ERROR_AUDIO),
        )
        assertEquals(
            VoiceCaptionError.UNAVAILABLE,
            VoiceLiveCaptionController.mapError(SpeechRecognizer.ERROR_CLIENT),
        )
    }

    @Test
    fun refreshLocaleRestartsActivePipelinePreservingSegmentsAndNoOpsWhenIdle() {
        val recognizer = FakeRecognizerClient()
        var tapEnabled = false
        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { enabled, _ -> tapEnabled = enabled },
            resolveSpeakerName = { "Alice Linden" },
            initialEnabled = false,
        )

        // Idle and disabled -> safe no-op.
        controller.refreshLocale()
        assertEquals(0, recognizer.startCount)
        assertEquals(0, recognizer.stopCount)
        assertFalse(tapEnabled)

        // Enabled but disconnected -> still a safe no-op.
        controller.setEnabled(true)
        controller.refreshLocale()
        assertEquals(0, recognizer.startCount)
        assertEquals(0, recognizer.stopCount)
        assertFalse(tapEnabled)

        // Active mid-call with finalized transcript, partial caption, and error.
        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        assertEquals(1, recognizer.startCount)
        assertTrue(tapEnabled)
        recognizer.callback?.onFinalCaption("Hello from the welcome hub")
        recognizer.callback?.onPartialCaption("Switching language")
        recognizer.callback?.onRecognizerError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, recoverable = false)
        assertEquals(1, controller.state.value.segments.size)
        assertEquals(VoiceCaptionError.LANGUAGE_UNAVAILABLE, controller.state.value.error)

        // Locale refresh restarts recognizer, preserves finalized segments, and clears stale partial/error.
        controller.refreshLocale()
        assertEquals(1, recognizer.stopCount)
        assertEquals(2, recognizer.startCount)
        assertTrue(tapEnabled)
        assertTrue(controller.state.value.active)
        assertFalse(controller.ringBuffer.isClosed)
        assertEquals(1, controller.state.value.segments.size)
        assertEquals("Hello from the welcome hub", controller.state.value.segments[0].text)
        assertNull(controller.state.value.partialSegment)
        assertNull(controller.state.value.error)

        // Disconnected again -> refreshLocale is a safe no-op.
        controller.onVoiceSessionStateChanged(VoiceSessionState.CLOSED)
        assertEquals(2, recognizer.stopCount)
        assertFalse(tapEnabled)
        controller.refreshLocale()
        assertEquals(2, recognizer.stopCount)
        assertEquals(2, recognizer.startCount)
        assertFalse(tapEnabled)
    }

    @Test
    fun formatCaptionTimestampZeroPadsAndTracksDefaultTimeZone() {
        val previousZone = TimeZone.getDefault()
        try {
            val epochMs = Instant.parse("2026-06-15T04:07:09Z").toEpochMilli()

            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals("04:07:09", VoiceCaptionState.formatCaptionTimestamp(epochMs))

            TimeZone.setDefault(TimeZone.getTimeZone("GMT-05:00"))
            assertEquals("23:07:09", VoiceCaptionState.formatCaptionTimestamp(epochMs))
        } finally {
            TimeZone.setDefault(previousZone)
        }
    }

    @Test
    fun spokenLanguageTagPassesOverrideToRecognizerAndRestartsCleanly() {
        val recognizer = FakeRecognizerClient()
        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { "Alice Linden" },
            initialEnabled = true,
            initialSpokenLanguageTag = "ja",
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        assertEquals(1, recognizer.startCount)
        assertEquals("ja", recognizer.lastLanguageTagOverride)
        assertEquals("ja", controller.state.value.spokenLanguageTag)

        recognizer.callback?.onFinalCaption("おはようございます")
        assertEquals(1, controller.state.value.segments.size)

        // Changing spoken language restarts recognizer cleanly while preserving finalized segments.
        controller.setSpokenLanguageTag("es")
        assertEquals(1, recognizer.stopCount)
        assertEquals(2, recognizer.startCount)
        assertEquals("es", recognizer.lastLanguageTagOverride)
        assertEquals("es", controller.state.value.spokenLanguageTag)
        assertEquals(1, controller.state.value.segments.size)

        // Resetting to null reverts to default app locale without override.
        controller.setSpokenLanguageTag(null)
        assertEquals(2, recognizer.stopCount)
        assertEquals(3, recognizer.startCount)
        assertNull(recognizer.lastLanguageTagOverride)
        assertNull(controller.state.value.spokenLanguageTag)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun finalizedCaptionTranslatesAsynchronouslyAndPatchesSegmentWithoutDroppingPartial() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val recognizer = FakeRecognizerClient()
        val gate = CompletableDeferred<AdHocTranslationOutcome>()

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { "Alice Linden" },
            initialEnabled = true,
            initialTranslationEnabled = true,
            initialSpokenLanguageTag = "ja",
            translationScope = this,
            translationDispatcher = dispatcher,
            translateAdHoc = { _, _ -> gate.await() },
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        recognizer.callback?.onFinalCaption("こんにちは")

        // Immediately stored with TRANSLATING status.
        val before = controller.state.value.segments.single()
        assertEquals("こんにちは", before.text)
        assertNull(before.translatedText)
        assertEquals(VoiceCaptionTranslationStatus.TRANSLATING, before.translationStatus)

        // A new live partial arrives while translation is still in flight.
        recognizer.callback?.onPartialCaption("お元気ですか")
        assertEquals("お元気ですか", controller.state.value.partialSegment?.text)

        // Translation completes and patches segment by ID without dropping the live partial.
        gate.complete(
            AdHocTranslationOutcome(
                result = TranslationResult.Translated(
                    translatedText = "Hello",
                    sourceLanguage = "ja",
                    targetLanguage = "en",
                ),
                isMeteredConnection = false,
                wifiOnlyEnabled = true,
                isLowStorage = false,
            ),
        )
        advanceUntilIdle()

        val after = controller.state.value
        val seg = after.segments.single()
        assertEquals(before.id, seg.id)
        assertEquals("こんにちは", seg.text)
        assertEquals("Hello", seg.translatedText)
        assertEquals("ja", seg.sourceLanguage)
        assertEquals("en", seg.targetLanguage)
        assertEquals(VoiceCaptionTranslationStatus.TRANSLATED, seg.translationStatus)
        assertEquals("お元気ですか", after.partialSegment?.text)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun modelDownloadRequiredSurfacesGovernancePromptConfirmRetriesAndLowStorageCannotBypass() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val recognizer = FakeRecognizerClient()
        val recordedAllowMetered = mutableListOf<Boolean>()
        var lowStorageMode = false

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { "Alice Linden" },
            initialEnabled = true,
            initialTranslationEnabled = true,
            translationScope = this,
            translationDispatcher = dispatcher,
            translateAdHoc = { _, allowMetered ->
                recordedAllowMetered += allowMetered
                if (!allowMetered || lowStorageMode) {
                    AdHocTranslationOutcome(
                        result = TranslationResult.ModelDownloadRequired(
                            sourceLanguage = "ja",
                            targetLanguage = "en",
                            estimatedSizeMb = 30,
                        ),
                        isMeteredConnection = true,
                        wifiOnlyEnabled = true,
                        isLowStorage = lowStorageMode,
                    )
                } else {
                    AdHocTranslationOutcome(
                        result = TranslationResult.Translated(
                            translatedText = "Welcome",
                            sourceLanguage = "ja",
                            targetLanguage = "en",
                        ),
                        isMeteredConnection = true,
                        wifiOnlyEnabled = true,
                        isLowStorage = false,
                    )
                }
            },
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        recognizer.callback?.onFinalCaption("ようこそ")
        advanceUntilIdle()

        val prompt = controller.state.value.pendingModelDownload
        assertNotNull(prompt)
        assertEquals("ja", prompt?.sourceLanguage)
        assertEquals("en", prompt?.targetLanguage)
        assertEquals(30, prompt?.estimatedSizeMb)
        assertTrue(prompt?.isMeteredConnection == true)
        assertTrue(prompt?.wifiOnlyEnabled == true)
        assertFalse(prompt?.isLowStorage == true)
        assertEquals("ようこそ", controller.state.value.segments.single().text)
        assertEquals(
            VoiceCaptionTranslationStatus.MODEL_DOWNLOAD_REQUIRED,
            controller.state.value.segments.single().translationStatus,
        )

        // Confirming metered download retries with allowMeteredDownload = true.
        controller.confirmPendingModelDownload()
        advanceUntilIdle()

        assertEquals(listOf(false, true), recordedAllowMetered)
        assertNull(controller.state.value.pendingModelDownload)
        assertEquals("Welcome", controller.state.value.segments.single().translatedText)
        assertEquals(
            VoiceCaptionTranslationStatus.TRANSLATED,
            controller.state.value.segments.single().translationStatus,
        )

        // Low-storage block cannot be bypassed via confirmPendingModelDownload.
        lowStorageMode = true
        recognizer.callback?.onFinalCaption("ありがとう")
        advanceUntilIdle()

        val lowStoragePrompt = controller.state.value.pendingModelDownload
        assertNotNull(lowStoragePrompt)
        assertTrue(lowStoragePrompt?.isLowStorage == true)
        val callsBeforeConfirm = recordedAllowMetered.size
        controller.confirmPendingModelDownload()
        advanceUntilIdle()

        assertEquals(callsBeforeConfirm, recordedAllowMetered.size)
        assertNull(controller.state.value.pendingModelDownload)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun inFlightTranslationsCancelledOnClearDisconnectReleaseAndDisable() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val recognizer = FakeRecognizerClient()
        var activeGate = CompletableDeferred<AdHocTranslationOutcome>()
        var cancelledCount = 0

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { "Alice Linden" },
            initialEnabled = true,
            initialTranslationEnabled = true,
            translationScope = this,
            translationDispatcher = dispatcher,
            translateAdHoc = { _, _ ->
                try {
                    activeGate.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    cancelledCount++
                    throw e
                }
            },
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)

        // 1. Cancelled on clearTranscript
        recognizer.callback?.onFinalCaption("First line")
        advanceUntilIdle()
        controller.clearTranscript()
        advanceUntilIdle()
        assertEquals(1, cancelledCount)
        assertTrue(controller.state.value.segments.isEmpty())

        // 2. Cancelled on setTranslationEnabled(false)
        activeGate = CompletableDeferred()
        recognizer.callback?.onFinalCaption("Second line")
        advanceUntilIdle()
        controller.setTranslationEnabled(false)
        advanceUntilIdle()
        assertEquals(2, cancelledCount)
        assertEquals(
            VoiceCaptionTranslationStatus.NONE,
            controller.state.value.segments.single().translationStatus,
        )

        // 3. Cancelled on resetForDisconnect
        controller.setTranslationEnabled(true)
        activeGate = CompletableDeferred()
        recognizer.callback?.onFinalCaption("Third line")
        advanceUntilIdle()
        controller.resetForDisconnect()
        advanceUntilIdle()
        assertEquals(3, cancelledCount)
        assertTrue(controller.state.value.segments.isEmpty())

        // 4. Cancelled on release
        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        activeGate = CompletableDeferred()
        recognizer.callback?.onFinalCaption("Fourth line")
        advanceUntilIdle()
        controller.release()
        advanceUntilIdle()
        assertEquals(4, cancelledCount)
    }

    @Test
    fun formatTranscriptOutputsBilingualForTranslatedAndSingleLanguageForUntranslated() {
        val state = VoiceCaptionState(
            supported = true,
            enabled = true,
            translationEnabled = true,
            segments = listOf(
                VoiceCaptionSegment(
                    id = 1L,
                    speakerId = UUID.randomUUID(),
                    speakerName = "Alice Linden",
                    text = "おはようございます",
                    timestampMs = 1_000L,
                    isFinal = true,
                    translatedText = "Good morning",
                    sourceLanguage = "ja",
                    targetLanguage = "en",
                    translationStatus = VoiceCaptionTranslationStatus.TRANSLATED,
                ),
                VoiceCaptionSegment(
                    id = 2L,
                    speakerId = UUID.randomUUID(),
                    speakerName = "Bob Builder",
                    text = "Welcome to the sandbox",
                    timestampMs = 2_000L,
                    isFinal = true,
                ),
            ),
        )

        val transcript = state.formatTranscript { "12:00:00" }
        assertEquals(
            "[12:00:00] Alice Linden [JA->EN]: Good morning (おはようございます)\n" +
                "[12:00:00] Bob Builder: Welcome to the sandbox",
            transcript,
        )
    }

    @Test
    fun formatTranscriptUsesProvidedLocaleForTimestampsAndLanguagePairs() {
        val timestampMs = 1_700_000_000_000L
        val state = VoiceCaptionState(
            supported = true,
            enabled = true,
            translationEnabled = true,
            segments = listOf(
                VoiceCaptionSegment(
                    id = 1L,
                    speakerId = UUID.randomUUID(),
                    speakerName = "Alice Linden",
                    text = "Ciao",
                    timestampMs = timestampMs,
                    isFinal = true,
                    translatedText = "Merhaba",
                    sourceLanguage = "it",
                    targetLanguage = "tr",
                    translationStatus = VoiceCaptionTranslationStatus.TRANSLATED,
                ),
            ),
        )

        val usExpectedTime = VoiceCaptionState.formatCaptionTimestamp(timestampMs, java.util.Locale.US)
        val arEgLocale = java.util.Locale.forLanguageTag("ar-EG")
        val arEgExpectedTime = VoiceCaptionState.formatCaptionTimestamp(timestampMs, arEgLocale)
        val trLocale = java.util.Locale.forLanguageTag("tr-TR")
        val trExpectedTime = VoiceCaptionState.formatCaptionTimestamp(timestampMs, trLocale)

        val usTranscript = state.formatTranscript(locale = java.util.Locale.US)
        val arEgTranscript = state.formatTranscript(locale = arEgLocale)
        val trTranscript = state.formatTranscript(locale = trLocale)

        assertEquals("[$usExpectedTime] Alice Linden [IT->TR]: Merhaba (Ciao)", usTranscript)
        assertEquals("[$arEgExpectedTime] Alice Linden [IT->TR]: Merhaba (Ciao)", arEgTranscript)
        assertEquals("[$trExpectedTime] Alice Linden [İT->TR]: Merhaba (Ciao)", trTranscript)
    }

    @Test
    fun verticalOffsetFractionInitializesUpdatesAndSanitizesOutOfRangeValues() {
        val recognizer = FakeRecognizerClient()
        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { null },
            initialVerticalOffsetFraction = -0.45f,
        )
        assertEquals(-0.45f, controller.state.value.verticalOffsetFraction, 0.0001f)

        controller.setVerticalOffsetFraction(-1f)
        assertEquals(-1f, controller.state.value.verticalOffsetFraction, 0.0001f)

        controller.setVerticalOffsetFraction(Float.NaN)
        assertEquals(0f, controller.state.value.verticalOffsetFraction, 0.0001f)

        controller.setVerticalOffsetFraction(2.5f)
        assertEquals(0f, controller.state.value.verticalOffsetFraction, 0.0001f)

        controller.setVerticalOffsetFraction(-1.5f)
        assertEquals(0f, controller.state.value.verticalOffsetFraction, 0.0001f)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun updateMaxStoredSegmentsBoundsRetainedHistoryCancelsEvictedTranslationsAndKeepsPartial() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val recognizer = FakeRecognizerClient()
        val gates = mutableMapOf<String, CompletableDeferred<AdHocTranslationOutcome>>()
        val cancelledTexts = mutableListOf<String>()

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { "Alice Linden" },
            initialEnabled = true,
            maxStoredSegments = 6,
            initialTranslationEnabled = true,
            translationScope = this,
            translationDispatcher = dispatcher,
            translateAdHoc = { text, _ ->
                val gate = gates.getOrPut(text) { CompletableDeferred() }
                try {
                    gate.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    cancelledTexts += text
                    throw e
                }
            },
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        for (idx in 1..5) {
            recognizer.callback?.onFinalCaption("Line $idx")
        }
        recognizer.callback?.onPartialCaption("Live partial")
        advanceUntilIdle()

        assertEquals(5, controller.state.value.segments.size)
        assertEquals("Live partial", controller.state.value.partialSegment?.text)

        controller.updateMaxStoredSegments(2)
        advanceUntilIdle()

        assertEquals(2, controller.maxStoredSegments)
        assertEquals(listOf("Line 4", "Line 5"), controller.state.value.segments.map { it.text })
        assertEquals("Live partial", controller.state.value.partialSegment?.text)
        assertEquals(setOf("Line 1", "Line 2", "Line 3"), cancelledTexts.toSet())

        // Retained segment translations still complete cleanly.
        gates.getValue("Line 5").complete(
            AdHocTranslationOutcome(
                result = TranslationResult.Translated(
                    translatedText = "Translated 5",
                    sourceLanguage = "es",
                    targetLanguage = "en",
                ),
                isMeteredConnection = false,
                wifiOnlyEnabled = false,
                isLowStorage = false,
            ),
        )
        advanceUntilIdle()
        assertEquals("Translated 5", controller.state.value.segments.last().translatedText)

        // Subsequent finalized captions enforce the updated cap and cancel evicted jobs.
        recognizer.callback?.onFinalCaption("Line 6")
        advanceUntilIdle()
        assertEquals(listOf("Line 5", "Line 6"), controller.state.value.segments.map { it.text })
        assertTrue("Line 4" in cancelledTexts)

        controller.release()
        advanceUntilIdle()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun trimMemoryBoundsHistoryPreservesActivePartialAndClearsInactiveTranscriptOnAggressive() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val recognizer = FakeRecognizerClient()
        val cancelledTexts = mutableListOf<String>()

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { "Alice Linden" },
            initialEnabled = true,
            maxStoredSegments = 8,
            initialTranslationEnabled = true,
            translationScope = this,
            translationDispatcher = dispatcher,
            translateAdHoc = { text, _ ->
                try {
                    CompletableDeferred<AdHocTranslationOutcome>().await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    cancelledTexts += text
                    throw e
                }
            },
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        for (idx in 1..8) {
            recognizer.callback?.onFinalCaption("Line $idx")
        }
        recognizer.callback?.onPartialCaption("Still speaking")
        advanceUntilIdle()

        // MODERATE leaves active caption history and partial intact.
        controller.trimMemory(MemoryTrimTier.MODERATE)
        advanceUntilIdle()
        assertEquals(8, controller.state.value.segments.size)
        assertEquals("Still speaking", controller.state.value.partialSegment?.text)
        assertTrue(cancelledTexts.isEmpty())

        // NORMAL trims retained history to half of maxStoredSegments while preserving active partial.
        controller.trimMemory(MemoryTrimTier.NORMAL)
        advanceUntilIdle()
        assertEquals(listOf("Line 5", "Line 6", "Line 7", "Line 8"), controller.state.value.segments.map { it.text })
        assertEquals("Still speaking", controller.state.value.partialSegment?.text)
        assertEquals(setOf("Line 1", "Line 2", "Line 3", "Line 4"), cancelledTexts.toSet())

        // AGGRESSIVE while active trims further but preserves active partial.
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        advanceUntilIdle()
        assertEquals(listOf("Line 7", "Line 8"), controller.state.value.segments.map { it.text })
        assertEquals("Still speaking", controller.state.value.partialSegment?.text)
        assertTrue("Line 5" in cancelledTexts && "Line 6" in cancelledTexts)

        // Disconnect voice (pipeline becomes inactive, finalized segments remain until trim).
        controller.onVoiceSessionStateChanged(VoiceSessionState.CLOSED)
        assertFalse(controller.state.value.active)
        assertEquals(2, controller.state.value.segments.size)

        // AGGRESSIVE when inactive clears retained transcripts and cancels remaining translations.
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        advanceUntilIdle()
        assertTrue(controller.state.value.segments.isEmpty())
        assertNull(controller.state.value.partialSegment)
        assertTrue(controller.state.value.activeCaptionsBySpeaker.isEmpty())
        assertEquals(0, controller.ringBuffer.availableBytes)
        assertTrue("Line 7" in cancelledTexts && "Line 8" in cancelledTexts)
    }

    @Test
    fun clearTranscriptReturnsSnapshotAndRestoreRebuildsSegmentsAndSpeakerMap() {
        val recognizer = FakeRecognizerClient()
        val aliceId = UUID.randomUUID()
        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { if (it == aliceId) "Alice Linden" else null },
            initialEnabled = true,
            clockMs = { 5_000L },
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        controller.onParticipantsUpdated(
            mapOf(aliceId to VoiceParticipant(agentId = aliceId, level = 0.8f, speaking = true)),
        )
        recognizer.callback?.onFinalCaption("First line")
        recognizer.callback?.onFinalCaption("Second line")
        recognizer.callback?.onPartialCaption("Live partial")

        val snapshot = controller.clearTranscript()
        assertFalse(snapshot.isEmpty)
        assertEquals(listOf("First line", "Second line"), snapshot.segments.map { it.text })
        assertEquals("Live partial", snapshot.partialSegment?.text)
        assertTrue(controller.state.value.segments.isEmpty())
        assertNull(controller.state.value.partialSegment)
        assertTrue(controller.state.value.activeCaptionsBySpeaker.isEmpty())

        // Restore the most recent clear exactly once.
        assertTrue(controller.restoreTranscript(snapshot))
        assertEquals(listOf("First line", "Second line"), controller.state.value.segments.map { it.text })
        assertEquals("Live partial", controller.state.value.partialSegment?.text)
        assertEquals("Live partial", controller.state.value.activeCaptionsBySpeaker[aliceId]?.text)
        assertFalse(controller.restoreTranscript(snapshot))

        // Even a later empty clear must invalidate the previous non-empty snapshot.
        val nextSnapshot = controller.clearTranscript()
        val emptySnapshot = controller.clearTranscript()
        assertTrue(emptySnapshot.isEmpty)
        assertFalse(controller.restoreTranscript(emptySnapshot))
        assertFalse(controller.restoreTranscript(nextSnapshot))
        assertTrue(controller.state.value.segments.isEmpty())
    }

    @Test
    fun restoreTranscriptPrependsSavedSegmentsBeforeNewerCaptionsAndHonorsLimit() {
        val recognizer = FakeRecognizerClient()
        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { "Alice Linden" },
            initialEnabled = true,
            maxStoredSegments = 3,
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        recognizer.callback?.onFinalCaption("Old 1")
        recognizer.callback?.onFinalCaption("Old 2")
        recognizer.callback?.onPartialCaption("Old partial")

        val snapshot = controller.clearTranscript()
        assertTrue(controller.state.value.segments.isEmpty())

        // Newer live speech arrives before Undo is tapped.
        recognizer.callback?.onFinalCaption("New 1")
        recognizer.callback?.onFinalCaption("New 2")
        recognizer.callback?.onPartialCaption("New live partial")

        controller.restoreTranscript(snapshot)
        // Limit is 3, so oldest restored line ("Old 1") is trimmed while "Old 2" + newer lines stay.
        assertEquals(
            listOf("Old 2", "New 1", "New 2"),
            controller.state.value.segments.map { it.text },
        )
        // Active live partial caption is preserved rather than overwritten by the older partial.
        assertEquals("New live partial", controller.state.value.partialSegment?.text)

        // A consumed snapshot cannot restore a second time.
        assertFalse(controller.restoreTranscript(snapshot))
        assertEquals(
            listOf("Old 2", "New 1", "New 2"),
            controller.state.value.segments.map { it.text },
        )
    }

    @Test
    fun transcriptUndoCannotCrossControllersOrDisconnectAndReconnect() {
        fun makeController(recognizer: FakeRecognizerClient) = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { null },
            initialEnabled = true,
        )
        val firstRecognizer = FakeRecognizerClient()
        val secondRecognizer = FakeRecognizerClient()
        val first = makeController(firstRecognizer)
        val second = makeController(secondRecognizer)
        first.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        second.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        firstRecognizer.callback?.onFinalCaption("Private first session")
        secondRecognizer.callback?.onFinalCaption("Second controller")
        val firstSnapshot = first.clearTranscript()
        val secondSnapshot = second.clearTranscript()

        assertFalse(second.restoreTranscript(firstSnapshot))
        assertTrue(second.state.value.segments.isEmpty())
        assertTrue(second.restoreTranscript(secondSnapshot))
        assertEquals(listOf("Second controller"), second.state.value.segments.map { it.text })

        first.resetForDisconnect()
        first.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        firstRecognizer.callback?.onFinalCaption("New session")
        assertFalse(first.restoreTranscript(firstSnapshot))
        assertEquals(listOf("New session"), first.state.value.segments.map { it.text })

        val beforeRelease = first.clearTranscript()
        first.release()
        assertFalse(first.restoreTranscript(beforeRelease))
        assertTrue(first.state.value.segments.isEmpty())
        second.release()
    }

    @Test
    fun formatTranscriptRedactsPreviouslyCapturedSpeakersWithPerAvatarExceptions() {
        val aliceId = UUID.randomUUID()
        val bobId = UUID.randomUUID()
        val state = VoiceCaptionState(
            supported = true,
            enabled = true,
            segments = listOf(
                VoiceCaptionSegment(
                    id = 1L,
                    speakerId = aliceId,
                    speakerName = "Alice Linden",
                    text = "Secret meeting point",
                    timestampMs = 1_000L,
                    isFinal = true,
                ),
                VoiceCaptionSegment(
                    id = 2L,
                    speakerId = bobId,
                    speakerName = "Bob Builder",
                    text = "Hola equipo",
                    timestampMs = 2_000L,
                    isFinal = true,
                    translatedText = "Hello team",
                    sourceLanguage = "es",
                    targetLanguage = "en",
                ),
            ),
            partialSegment = VoiceCaptionSegment(
                id = 3L,
                speakerId = aliceId,
                speakerName = "Alice Linden",
                text = "Still talking",
                timestampMs = 3_000L,
                isFinal = false,
            ),
        )

        val transcript = state.formatTranscript(
            locale = java.util.Locale.US,
            resolveSpeakerLabel = { seg ->
                if (seg.speakerId == bobId) seg.speakerName else "Speaker"
            },
            formatTimestamp = { "12:00:00" },
        )

        assertEquals(
            "[12:00:00] Speaker: Secret meeting point\n" +
                "[12:00:00] Bob Builder [ES->EN]: Hello team (Hola equipo)\n" +
                "[12:00:00] Speaker: Still talking",
            transcript,
        )
        assertFalse(transcript.contains("Alice Linden"))
    }

    @Test
    fun speakerHoldWindowReResolvesRedactedSpeakerLabelWithoutUuidFallback() {
        val recognizer = FakeRecognizerClient()
        val aliceId = UUID.randomUUID()
        var redactNames = false
        var nowMs = 1_000L

        val controller = VoiceLiveCaptionController(
            isSupportedProvider = { true },
            recognizerClient = recognizer,
            setAudioTap = { _, _ -> },
            resolveSpeakerName = { id ->
                if (redactNames) {
                    "Speaker"
                } else if (id == aliceId) {
                    "Alice Linden"
                } else {
                    null
                }
            },
            initialEnabled = true,
            speakerHoldWindowMs = 2_500L,
            clockMs = { nowMs },
        )

        controller.onVoiceSessionStateChanged(VoiceSessionState.CONNECTED)
        controller.onParticipantsUpdated(
            mapOf(
                aliceId to VoiceParticipant(
                    agentId = aliceId,
                    speaking = true,
                    level = 0.8f,
                ),
            ),
        )
        recognizer.callback?.onFinalCaption("Before restriction")
        assertEquals("Alice Linden", controller.state.value.segments.single().speakerName)

        // Alice stops speaking, but remains within the 2.5s hold window while restriction activates.
        controller.onParticipantsUpdated(
            mapOf(
                aliceId to VoiceParticipant(
                    agentId = aliceId,
                    speaking = false,
                    level = 0.0f,
                ),
            ),
        )
        redactNames = true
        nowMs = 2_000L
        recognizer.callback?.onFinalCaption("After restriction")

        val secondSegment = controller.state.value.segments[1]
        assertEquals(aliceId, secondSegment.speakerId)
        assertEquals("Speaker", secondSegment.speakerName)
        assertFalse(secondSegment.speakerName.contains(aliceId.toString().take(8)))
        controller.release()
    }
}
