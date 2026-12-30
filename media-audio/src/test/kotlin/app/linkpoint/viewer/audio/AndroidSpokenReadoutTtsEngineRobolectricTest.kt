package app.linkpoint.viewer.audio

import android.app.Application
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class AndroidSpokenReadoutTtsEngineRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        testScope.cancel()
    }

    @Test
    fun unbindShutsDownTextToSpeechWithoutTerminalShutdownAndRebindsOnNextInitialize() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val createdInstances = mutableListOf<TextToSpeech>()
        val engine = AndroidSpokenReadoutTtsEngine(
            appContext = app,
            scope = testScope,
            initDispatcher = Dispatchers.Unconfined,
            effectiveLocaleProvider = { Locale.US },
            ttsFactory = { context, listener ->
                val tts = TextToSpeech(context, listener)
                val _ = createdInstances.add(tts)
                listener.onInit(TextToSpeech.SUCCESS)
                tts
            },
        )

        var firstStatus: SpokenReadoutEngineStatus? = null
        engine.initialize { firstStatus = it }
        assertEquals(1, createdInstances.size)
        assertTrue(
            firstStatus == SpokenReadoutEngineStatus.READY ||
                firstStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING,
        )
        assertFalse(shadowOf(createdInstances[0]).isShutdown)

        // Soft unbind shuts down the first TextToSpeech instance while keeping engine rebindable.
        assertTrue(engine.unbind())
        assertTrue(shadowOf(createdInstances[0]).isShutdown)

        // Next initialize() creates a fresh TextToSpeech binding.
        var secondStatus: SpokenReadoutEngineStatus? = null
        engine.initialize { secondStatus = it }
        assertEquals(2, createdInstances.size)
        assertTrue(
            secondStatus == SpokenReadoutEngineStatus.READY ||
                secondStatus == SpokenReadoutEngineStatus.LANGUAGE_MISSING,
        )
        assertFalse(shadowOf(createdInstances[1]).isShutdown)

        // Terminal shutdown shuts down the active instance and blocks future re-initialization.
        engine.shutdown()
        assertTrue(shadowOf(createdInstances[1]).isShutdown)
        assertFalse(engine.unbind())

        var postShutdownStatus: SpokenReadoutEngineStatus? = null
        engine.initialize { postShutdownStatus = it }
        assertEquals(SpokenReadoutEngineStatus.UNAVAILABLE, postShutdownStatus)
        assertEquals(2, createdInstances.size)
    }

    @Test
    fun stopUtteranceOnlyStopsMatchingActiveUtterance() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val createdInstances = mutableListOf<TextToSpeech>()
        val engine = AndroidSpokenReadoutTtsEngine(
            appContext = app,
            scope = testScope,
            initDispatcher = Dispatchers.Unconfined,
            effectiveLocaleProvider = { Locale.US },
            ttsFactory = { context, listener ->
                val tts = TextToSpeech(context, listener)
                val _ = createdInstances.add(tts)
                listener.onInit(TextToSpeech.SUCCESS)
                tts
            },
        )

        engine.initialize {}
        val shadowTts = shadowOf(createdInstances.single())

        assertTrue(
            engine.speak(
                utteranceId = "doc-1",
                text = "Document paragraph",
                localeTag = "en-US",
                volume = 1f,
                speechRate = 1f,
                onDone = {},
                onError = { _, _ -> },
            ),
        )

        // Stopping an unrelated utterance ID must not stop the active utterance on TextToSpeech.
        engine.stopUtterance("sr-1")
        assertFalse(shadowTts.isStopped)

        // Stopping the matching active utterance ID stops TextToSpeech.
        engine.stopUtterance("doc-1")
        assertTrue(shadowTts.isStopped)

        engine.shutdown()
    }
}
