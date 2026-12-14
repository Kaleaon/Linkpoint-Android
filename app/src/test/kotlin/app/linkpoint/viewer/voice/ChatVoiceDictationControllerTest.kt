package app.linkpoint.viewer.voice

import android.speech.SpeechRecognizer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatVoiceDictationControllerTest {

    private class FakeSpeechRecognizerClient(
        var throwOnStart: Boolean = false,
    ) : SpeechRecognizerClient {
        var activeCallback: SpeechRecognitionCallback? = null
        var startCalls = 0
        var stopCalls = 0
        var cancelCalls = 0
        var destroyCalls = 0
        var lastLanguageTag: String? = null

        override fun setCallback(callback: SpeechRecognitionCallback?) {
            this.activeCallback = callback
        }

        override fun startListening(languageTag: String?) {
            startCalls++
            lastLanguageTag = languageTag
            if (throwOnStart) {
                throw IllegalStateException("Recognizer failed to start")
            }
        }

        override fun stopListening() {
            stopCalls++
        }

        override fun cancel() {
            cancelCalls++
        }

        override fun destroy() {
            destroyCalls++
        }
    }

    private class FakeVoiceMicCoordinator(
        var sessionActive: Boolean = false,
        var muted: Boolean = true,
    ) : VoiceMicCoordinator {
        val muteCalls = mutableListOf<Boolean>()

        override fun isVoiceSessionActive(): Boolean = sessionActive

        override fun isVoiceMicLive(): Boolean = sessionActive && !muted

        override fun setVoiceMicMuted(muted: Boolean) {
            this.muted = muted
            muteCalls += muted
        }
    }

    private class StubLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle = registry
    }

    @Test
    fun stateTransitionsFromIdleThroughListeningPartialAndFinalResult() {
        val client = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { client })

        assertEquals(DictationState.Idle, controller.state.value)

        controller.startListening("en-US")
        assertEquals(1, client.startCalls)
        assertEquals("en-US", client.lastLanguageTag)
        assertEquals(
            DictationState.Listening(partialText = "", voiceMicTemporarilyMuted = false),
            controller.state.value,
        )

        client.activeCallback?.onReadyForSpeech()
        client.activeCallback?.onPartialResults("Hello ")
        assertEquals(
            DictationState.Listening(partialText = "Hello", voiceMicTemporarilyMuted = false),
            controller.state.value,
        )

        client.activeCallback?.onPartialResults("Hello everyone")
        assertEquals(
            DictationState.Listening(partialText = "Hello everyone", voiceMicTemporarilyMuted = false),
            controller.state.value,
        )

        client.activeCallback?.onResults("Hello everyone in local chat")
        val result = controller.state.value as DictationState.Result
        assertEquals("Hello everyone in local chat", result.finalText)
        assertTrue(result.sequence > 0L)

        controller.acknowledgeOutcome()
        assertEquals(DictationState.Idle, controller.state.value)
    }

    @Test
    fun repeatedIdenticalResultsIncrementSequenceForStateFlowDelivery() {
        val client = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { client })

        controller.startListening()
        client.activeCallback?.onResults("hello")
        val first = controller.state.value as DictationState.Result

        controller.startListening()
        client.activeCallback?.onResults("hello")
        val second = controller.state.value as DictationState.Result

        assertEquals("hello", first.finalText)
        assertEquals("hello", second.finalText)
        assertTrue(second.sequence > first.sequence)
    }

    @Test
    fun errorRecoveryAllowsRestartingDictationCleanly() {
        val client = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { client })

        controller.startListening()
        client.activeCallback?.onError(SpeechRecognizer.ERROR_NO_MATCH)

        val err = controller.state.value as DictationState.Error
        assertEquals(SpeechRecognizer.ERROR_NO_MATCH, err.errorCode)
        assertTrue(err.recoverable)
        assertTrue(err.message.isNotBlank())

        // Can start listening again directly from Error state
        controller.startListening()
        assertTrue(controller.state.value is DictationState.Listening)
        client.activeCallback?.onResults("Recovered phrase")
        val recovered = controller.state.value as DictationState.Result
        assertEquals("Recovered phrase", recovered.finalText)
    }

    @Test
    fun insufficientPermissionsErrorIsMarkedNonRecoverable() {
        val client = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { client })

        controller.startListening()
        client.activeCallback?.onError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)

        val err = controller.state.value as DictationState.Error
        assertEquals(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, err.errorCode)
        assertFalse(err.recoverable)
    }

    @Test
    fun stopListeningDelegatesAndCancelResetsToIdle() {
        val client = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { client })

        controller.startListening()
        controller.stopListening()
        assertEquals(1, client.stopCalls)
        assertTrue(controller.state.value is DictationState.Listening)

        controller.cancel()
        assertEquals(1, client.cancelCalls)
        assertEquals(DictationState.Idle, controller.state.value)
    }

    @Test
    fun liveSpatialVoiceMicIsTemporarilyMutedAndRestoredOnResult() {
        val client = FakeSpeechRecognizerClient()
        val voiceMic = FakeVoiceMicCoordinator(sessionActive = true, muted = false)
        val controller = ChatVoiceDictationController(
            clientFactory = { client },
            voiceMicCoordinator = voiceMic,
        )

        controller.startListening()
        assertTrue("Spatial voice mic must be muted during dictation", voiceMic.muted)
        assertEquals(listOf(true), voiceMic.muteCalls)
        assertEquals(
            DictationState.Listening(partialText = "", voiceMicTemporarilyMuted = true),
            controller.state.value,
        )

        client.activeCallback?.onResults("Testing dictation")
        assertFalse("Spatial voice mic must be restored after dictation result", voiceMic.muted)
        assertEquals(listOf(true, false), voiceMic.muteCalls)
    }

    @Test
    fun liveSpatialVoiceMicIsRestoredOnErrorAndStartFailure() {
        val client = FakeSpeechRecognizerClient()
        val voiceMic = FakeVoiceMicCoordinator(sessionActive = true, muted = false)
        val controller = ChatVoiceDictationController(
            clientFactory = { client },
            voiceMicCoordinator = voiceMic,
        )

        controller.startListening()
        assertTrue(voiceMic.muted)
        client.activeCallback?.onError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        assertFalse("Voice mic must be restored on recognition error", voiceMic.muted)

        client.throwOnStart = true
        controller.startListening()
        assertTrue(controller.state.value is DictationState.Error)
        assertFalse("Voice mic must be restored if startListening throws", voiceMic.muted)
    }

    @Test
    fun alreadyMutedOrDisconnectedSpatialVoiceIsNotUnmutedAfterDictation() {
        val client = FakeSpeechRecognizerClient()
        val mutedVoiceMic = FakeVoiceMicCoordinator(sessionActive = true, muted = true)
        val controller = ChatVoiceDictationController(
            clientFactory = { client },
            voiceMicCoordinator = mutedVoiceMic,
        )

        controller.startListening()
        assertEquals(emptyList<Boolean>(), mutedVoiceMic.muteCalls)
        assertEquals(
            DictationState.Listening(partialText = "", voiceMicTemporarilyMuted = false),
            controller.state.value,
        )

        client.activeCallback?.onResults("Done")
        assertTrue("Already-muted voice mic must remain muted", mutedVoiceMic.muted)
        assertEquals(emptyList<Boolean>(), mutedVoiceMic.muteCalls)
    }

    @Test
    fun voiceMicNotUnmutedIfVoiceSessionDisconnectedMidDictation() {
        val client = FakeSpeechRecognizerClient()
        val voiceMic = FakeVoiceMicCoordinator(sessionActive = true, muted = false)
        val controller = ChatVoiceDictationController(
            clientFactory = { client },
            voiceMicCoordinator = voiceMic,
        )

        controller.startListening()
        assertEquals(listOf(true), voiceMic.muteCalls)

        // Spatial voice session disconnects while user is dictating
        voiceMic.sessionActive = false
        client.activeCallback?.onResults("Finished after disconnect")

        // Must NOT attempt to unmute a disconnected voice session
        assertEquals(listOf(true), voiceMic.muteCalls)
    }

    @Test
    fun lifecycleOnStopCancelsAndRestoresVoiceMicAndOnDestroyReleasesClient() {
        val client = FakeSpeechRecognizerClient()
        val voiceMic = FakeVoiceMicCoordinator(sessionActive = true, muted = false)
        val controller = ChatVoiceDictationController(
            clientFactory = { client },
            voiceMicCoordinator = voiceMic,
        )
        val owner = StubLifecycleOwner()

        controller.startListening()
        assertTrue(voiceMic.muted)

        controller.onStop(owner)
        assertEquals(DictationState.Idle, controller.state.value)
        assertEquals(1, client.cancelCalls)
        assertFalse("Lifecycle onStop must restore temporarily muted voice mic", voiceMic.muted)

        controller.onDestroy(owner)
        assertEquals(1, client.destroyCalls)
    }

    @Test
    fun lateCallbacksAfterCancelAreIgnoredAndKeepStateIdle() {
        val client = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { client })

        controller.startListening()
        controller.cancel()
        assertEquals(DictationState.Idle, controller.state.value)

        client.activeCallback?.onReadyForSpeech()
        assertEquals("Late onReadyForSpeech after cancel must stay Idle", DictationState.Idle, controller.state.value)

        client.activeCallback?.onPartialResults("stale partial")
        assertEquals("Late onPartialResults after cancel must stay Idle", DictationState.Idle, controller.state.value)

        client.activeCallback?.onResults("stale final transcript")
        assertEquals("Late onResults after cancel must stay Idle", DictationState.Idle, controller.state.value)

        client.activeCallback?.onError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals("Late onError after cancel must stay Idle", DictationState.Idle, controller.state.value)

        client.activeCallback?.onError(SpeechRecognizer.ERROR_CLIENT)
        assertEquals("Late ERROR_CLIENT after cancel must stay Idle", DictationState.Idle, controller.state.value)
    }

    @Test
    fun trailingErrorOrCallbacksAfterOnResultsDoNotClobberCompletedResult() {
        val client = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(clientFactory = { client })

        controller.startListening()
        client.activeCallback?.onResults("Hello world")
        val completed = controller.state.value as DictationState.Result
        assertEquals("Hello world", completed.finalText)

        client.activeCallback?.onError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals(
            "Trailing onError after onResults must not clobber completed Result",
            completed,
            controller.state.value,
        )

        client.activeCallback?.onReadyForSpeech()
        assertEquals(completed, controller.state.value)

        client.activeCallback?.onResults("Duplicate transcript")
        assertEquals(
            "Duplicate onResults after completion must be ignored",
            completed,
            controller.state.value,
        )
    }

    @Test
    fun secondStopListeningEscalatesToCancelAndResetsForNextSession() {
        val client = FakeSpeechRecognizerClient()
        val voiceMic = FakeVoiceMicCoordinator(sessionActive = true, muted = false)
        val controller = ChatVoiceDictationController(
            clientFactory = { client },
            voiceMicCoordinator = voiceMic,
        )

        controller.startListening()
        assertTrue(voiceMic.muted)

        // First stopListening delegates to recognizer
        controller.stopListening()
        assertEquals(1, client.stopCalls)
        assertEquals(0, client.cancelCalls)
        assertTrue(controller.state.value is DictationState.Listening)

        // Second stopListening while still listening escalates to cancel()
        controller.stopListening()
        assertEquals(1, client.stopCalls)
        assertEquals(1, client.cancelCalls)
        assertEquals(DictationState.Idle, controller.state.value)
        assertFalse("Escalated cancel must restore temporarily muted voice mic", voiceMic.muted)

        // Subsequent session starts with stopRequested reset, so first stop delegates cleanly again
        controller.startListening()
        controller.stopListening()
        assertEquals(2, client.stopCalls)
        assertEquals(1, client.cancelCalls)
        assertTrue(controller.state.value is DictationState.Listening)

        client.activeCallback?.onResults("Completed after stop")
        assertTrue(controller.state.value is DictationState.Result)
    }

    private class FakePlatformSpeechRecognizer(
        var throwOnStart: Boolean = false,
        var throwOnCancel: Boolean = false,
        var throwOnDestroy: Boolean = false,
    ) : PlatformSpeechRecognizer {
        var activeListener: PlatformRecognitionListener? = null
        var lastAssignedNonNullListener: PlatformRecognitionListener? = null
        val startedLanguageTags = mutableListOf<String>()
        var stopCalls = 0
        var cancelCalls = 0
        var destroyCalls = 0

        override fun setListener(listener: PlatformRecognitionListener?) {
            activeListener = listener
            if (listener != null) {
                lastAssignedNonNullListener = listener
            }
        }

        override fun startListening(languageTag: String) {
            startedLanguageTags += languageTag
            if (throwOnStart) {
                throw IllegalStateException("Platform recognizer failed to start")
            }
        }

        override fun stopListening() {
            stopCalls++
        }

        override fun cancel() {
            cancelCalls++
            if (throwOnCancel) {
                throw IllegalStateException("Platform recognizer failed to cancel")
            }
        }

        override fun destroy() {
            destroyCalls++
            if (throwOnDestroy) {
                throw IllegalStateException("Platform recognizer failed to destroy")
            }
        }
    }

    private class FakePlatformRecognizerProvider(
        var onDeviceAvailable: Boolean = true,
        var standardAvailable: Boolean = true,
        var throwOnCreateStandard: Boolean = false,
        private val onDeviceFactory: () -> FakePlatformSpeechRecognizer = { FakePlatformSpeechRecognizer() },
        private val standardFactory: () -> FakePlatformSpeechRecognizer = { FakePlatformSpeechRecognizer() },
    ) : PlatformRecognizerProvider {
        val createdOnDevice = mutableListOf<FakePlatformSpeechRecognizer>()
        val createdStandard = mutableListOf<FakePlatformSpeechRecognizer>()

        override fun isOnDeviceRecognitionAvailable(): Boolean = onDeviceAvailable

        override fun isStandardRecognitionAvailable(): Boolean = standardAvailable

        override fun createOnDeviceRecognizer(): PlatformSpeechRecognizer? {
            if (!onDeviceAvailable) return null
            val instance = onDeviceFactory()
            createdOnDevice += instance
            return instance
        }

        override fun createStandardRecognizer(): PlatformSpeechRecognizer {
            if (throwOnCreateStandard) {
                throw IllegalStateException("Failed to create standard recognizer")
            }
            val instance = standardFactory()
            createdStandard += instance
            return instance
        }
    }

    private class RecordingSpeechRecognitionCallback : SpeechRecognitionCallback {
        var readyCalls = 0
        val partials = mutableListOf<String>()
        val results = mutableListOf<String>()
        val errors = mutableListOf<Int>()

        override fun onReadyForSpeech() {
            readyCalls++
        }

        override fun onPartialResults(text: String) {
            partials += text
        }

        override fun onResults(text: String) {
            results += text
        }

        override fun onError(errorCode: Int) {
            errors += errorCode
        }
    }

    @Test
    fun onDeviceLanguageNotSupportedFallsBackToStandardRecognizerAndDeliversResults() {
        val provider = FakePlatformRecognizerProvider()
        val client = AndroidSpeechRecognizerClient(provider = provider, defaultLocaleProvider = { "ja-JP" })
        val callback = RecordingSpeechRecognitionCallback()
        client.setCallback(callback)

        client.startListening("ja-JP")
        assertEquals(1, provider.createdOnDevice.size)
        assertEquals(0, provider.createdStandard.size)
        val onDevice = provider.createdOnDevice.single()
        assertEquals(listOf("ja-JP"), onDevice.startedLanguageTags)

        onDevice.activeListener?.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)

        assertEquals(1, onDevice.cancelCalls)
        assertEquals(1, onDevice.destroyCalls)
        assertEquals(null, onDevice.activeListener)
        assertEquals(emptyList<Int>(), callback.errors)
        assertEquals(1, provider.createdStandard.size)

        val standard = provider.createdStandard.single()
        assertEquals(listOf("ja-JP"), standard.startedLanguageTags)

        standard.activeListener?.onReadyForSpeech()
        standard.activeListener?.onPartialResults(listOf("konnichiwa"))
        standard.activeListener?.onResults(listOf("konnichiwa sekai"))

        assertEquals(1, callback.readyCalls)
        assertEquals(listOf("konnichiwa"), callback.partials)
        assertEquals(listOf("konnichiwa sekai"), callback.results)
        assertEquals(emptyList<Int>(), callback.errors)
    }

    @Test
    fun onDeviceLanguageUnavailableFallsBackEvenWhenTeardownThrows() {
        val provider = FakePlatformRecognizerProvider(
            onDeviceFactory = { FakePlatformSpeechRecognizer(throwOnCancel = true, throwOnDestroy = true) },
        )
        val client = AndroidSpeechRecognizerClient(provider = provider, defaultLocaleProvider = { "ko-KR" })
        val callback = RecordingSpeechRecognitionCallback()
        client.setCallback(callback)

        client.startListening()
        val onDevice = provider.createdOnDevice.single()
        assertEquals(listOf("ko-KR"), onDevice.startedLanguageTags)

        onDevice.activeListener?.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)

        assertEquals(1, onDevice.cancelCalls)
        assertEquals(1, onDevice.destroyCalls)
        assertEquals(1, provider.createdStandard.size)
        val standard = provider.createdStandard.single()
        assertEquals(listOf("ko-KR"), standard.startedLanguageTags)

        standard.activeListener?.onResults(listOf("annyeong"))
        assertEquals(listOf("annyeong"), callback.results)
        assertEquals(emptyList<Int>(), callback.errors)
    }

    @Test
    fun subsequentStartListeningForFailingLocaleSkipsOnDeviceRecognizer() {
        val provider = FakePlatformRecognizerProvider()
        val client = AndroidSpeechRecognizerClient(provider = provider, defaultLocaleProvider = { "de-DE" })
        val callback = RecordingSpeechRecognitionCallback()
        client.setCallback(callback)

        client.startListening("de-DE")
        provider.createdOnDevice.single().activeListener?.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        provider.createdStandard.single().activeListener?.onResults(listOf("hallo"))
        assertEquals(listOf("hallo"), callback.results)

        // Reuse standard recognizer directly on next session for the same locale
        client.startListening("de-DE")
        assertEquals(1, provider.createdOnDevice.size)
        assertEquals(1, provider.createdStandard.size)
        assertEquals(listOf("de-DE", "de-DE"), provider.createdStandard.single().startedLanguageTags)
        provider.createdStandard.single().activeListener?.onResults(listOf("guten tag"))

        // Even after destroy(), the remembered failing locale skips on-device creation
        client.destroy()
        client.startListening("de-DE")
        assertEquals(1, provider.createdOnDevice.size)
        assertEquals(2, provider.createdStandard.size)
        assertEquals(listOf("de-DE"), provider.createdStandard.last().startedLanguageTags)
    }

    @Test
    fun fallbackRetriesAtMostOncePerStartListeningSession() {
        val provider = FakePlatformRecognizerProvider()
        val client = AndroidSpeechRecognizerClient(provider = provider, defaultLocaleProvider = { "ar-SA" })
        val callback = RecordingSpeechRecognitionCallback()
        client.setCallback(callback)

        client.startListening("ar-SA")
        provider.createdOnDevice.single().activeListener?.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        assertEquals(1, provider.createdStandard.size)
        assertEquals(emptyList<Int>(), callback.errors)

        // Standard recognizer also fails with language error -> must forward directly without retrying again
        provider.createdStandard.single().activeListener?.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        assertEquals(1, provider.createdStandard.size)
        assertEquals(listOf(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE), callback.errors)
    }

    @Test
    fun unavailableStandardRecognitionForwardsLanguageErrorWithoutSwitching() {
        val provider = FakePlatformRecognizerProvider(
            onDeviceAvailable = true,
            standardAvailable = false,
        )
        val client = AndroidSpeechRecognizerClient(provider = provider, defaultLocaleProvider = { "fr-FR" })
        val callback = RecordingSpeechRecognitionCallback()
        client.setCallback(callback)

        client.startListening("fr-FR")
        val onDevice = provider.createdOnDevice.single()
        onDevice.activeListener?.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)

        assertEquals(0, provider.createdStandard.size)
        assertEquals(0, onDevice.destroyCalls)
        assertEquals(listOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED), callback.errors)
    }

    @Test
    fun standardCreationOrStartFailureForwardsOriginalLanguageError() {
        val createFailProvider = FakePlatformRecognizerProvider(throwOnCreateStandard = true)
        val createFailClient = AndroidSpeechRecognizerClient(provider = createFailProvider)
        val createFailCallback = RecordingSpeechRecognitionCallback()
        createFailClient.setCallback(createFailCallback)

        createFailClient.startListening("pt-BR")
        val onDevice1 = createFailProvider.createdOnDevice.single()
        onDevice1.activeListener?.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)

        assertEquals(1, onDevice1.destroyCalls)
        assertEquals(listOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED), createFailCallback.errors)

        val startFailProvider = FakePlatformRecognizerProvider(
            standardFactory = { FakePlatformSpeechRecognizer(throwOnStart = true) },
        )
        val startFailClient = AndroidSpeechRecognizerClient(provider = startFailProvider)
        val startFailCallback = RecordingSpeechRecognitionCallback()
        startFailClient.setCallback(startFailCallback)

        startFailClient.startListening("pt-BR")
        startFailProvider.createdOnDevice.single().activeListener?.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)

        assertEquals(1, startFailProvider.createdStandard.size)
        assertEquals(1, startFailProvider.createdStandard.single().destroyCalls)
        assertEquals(listOf(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE), startFailCallback.errors)
    }

    @Test
    fun nonLanguageErrorsOnDeviceAreForwardedWithoutFallback() {
        val provider = FakePlatformRecognizerProvider()
        val client = AndroidSpeechRecognizerClient(provider = provider)
        val callback = RecordingSpeechRecognitionCallback()
        client.setCallback(callback)

        client.startListening("en-US")
        val onDevice = provider.createdOnDevice.single()
        onDevice.activeListener?.onError(SpeechRecognizer.ERROR_NO_MATCH)

        assertEquals(0, provider.createdStandard.size)
        assertEquals(0, onDevice.destroyCalls)
        assertEquals(listOf(SpeechRecognizer.ERROR_NO_MATCH), callback.errors)

        client.startListening("en-US")
        onDevice.activeListener?.onError(SpeechRecognizer.ERROR_NETWORK)
        assertEquals(0, provider.createdStandard.size)
        assertEquals(listOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_NETWORK), callback.errors)
    }

    @Test
    fun lateCallbacksFromDestroyedOnDeviceRecognizerAreIgnored() {
        val provider = FakePlatformRecognizerProvider()
        val client = AndroidSpeechRecognizerClient(provider = provider)
        val callback = RecordingSpeechRecognitionCallback()
        client.setCallback(callback)

        client.startListening("zh-CN")
        val onDevice = provider.createdOnDevice.single()
        val staleListener = onDevice.lastAssignedNonNullListener!!

        staleListener.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        assertEquals(1, provider.createdStandard.size)

        // Simulate queued callbacks arriving from the destroyed on-device instance
        staleListener.onReadyForSpeech()
        staleListener.onPartialResults(listOf("stale partial"))
        staleListener.onResults(listOf("stale result"))
        staleListener.onError(SpeechRecognizer.ERROR_CLIENT)

        assertEquals(0, callback.readyCalls)
        assertEquals(emptyList<String>(), callback.partials)
        assertEquals(emptyList<String>(), callback.results)
        assertEquals(emptyList<Int>(), callback.errors)

        // Active standard recognizer continues working normally
        provider.createdStandard.single().activeListener?.onResults(listOf("fresh result"))
        assertEquals(listOf("fresh result"), callback.results)
    }

    @Test
    fun cancelAndDestroyResetActiveStateAndIgnoreLateCallbacks() {
        val provider = FakePlatformRecognizerProvider()
        val client = AndroidSpeechRecognizerClient(provider = provider)
        val callback = RecordingSpeechRecognitionCallback()
        client.setCallback(callback)

        client.startListening("it-IT")
        val onDevice = provider.createdOnDevice.single()
        val onDeviceListener = onDevice.lastAssignedNonNullListener!!

        client.cancel()
        assertEquals(1, onDevice.cancelCalls)

        // After cancel(), a trailing language error must not restart dictation via fallback
        onDeviceListener.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        assertEquals(0, provider.createdStandard.size)
        assertEquals(listOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED), callback.errors)

        client.destroy()
        assertEquals(2, onDevice.cancelCalls)
        assertEquals(1, onDevice.destroyCalls)

        // Late callbacks after destroy() must be completely ignored
        onDeviceListener.onReadyForSpeech()
        onDeviceListener.onPartialResults(listOf("after destroy"))
        onDeviceListener.onResults(listOf("after destroy"))
        onDeviceListener.onError(SpeechRecognizer.ERROR_CLIENT)
        assertEquals(0, callback.readyCalls)
        assertEquals(emptyList<String>(), callback.partials)
        assertEquals(emptyList<String>(), callback.results)
        assertEquals(listOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED), callback.errors)
    }

    @Test
    fun controllerKeepsListeningAndVoiceMicMutedAcrossOnDeviceFallback() {
        val provider = FakePlatformRecognizerProvider()
        val voiceMic = FakeVoiceMicCoordinator(sessionActive = true, muted = false)
        val controller = ChatVoiceDictationController(
            clientFactory = { AndroidSpeechRecognizerClient(provider = provider) },
            voiceMicCoordinator = voiceMic,
        )

        controller.startListening("es-ES")
        assertTrue(controller.state.value is DictationState.Listening)
        assertTrue(voiceMic.muted)

        provider.createdOnDevice.single().activeListener?.onError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)

        // Controller stays in Listening with spatial voice mic still muted while standard recognizer runs
        assertEquals(
            DictationState.Listening(partialText = "", voiceMicTemporarilyMuted = true),
            controller.state.value,
        )
        assertTrue(voiceMic.muted)
        assertEquals(listOf(true), voiceMic.muteCalls)

        val standard = provider.createdStandard.single()
        standard.activeListener?.onPartialResults(listOf("hola"))
        assertEquals(
            DictationState.Listening(partialText = "hola", voiceMicTemporarilyMuted = true),
            controller.state.value,
        )

        standard.activeListener?.onResults(listOf("hola mundo"))
        val result = controller.state.value as DictationState.Result
        assertEquals("hola mundo", result.finalText)
        assertFalse(voiceMic.muted)
        assertEquals(listOf(true, false), voiceMic.muteCalls)
    }
}
