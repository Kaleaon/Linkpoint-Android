package app.linkpoint.viewer.ui

import android.Manifest
import android.app.Application
import android.media.AudioManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.host.ViewerResourceBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MicSoundRecorderDismissGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.upload_mic_dialog_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }

        override val lifecycle: Lifecycle
            get() = registry
    }

    private class FakeFocusBridge : AppAudioFocusCoordinator.FocusBridge {
        override fun requestVoiceFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonVoiceFocus(token: Long) = Unit
        override fun requestMicCaptureFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonMicCaptureFocus(token: Long) = Unit
        override fun requestTonePreviewFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonTonePreviewFocus(token: Long) = Unit
        override fun requestMediaFocus(token: Long, onFocusChange: (Int) -> Unit): Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        override fun abandonMediaFocus(token: Long) = Unit
    }

    private class BlockingFakeRecorder : MicCaptureAudioHandle {
        val firstChunkCaptured = CountDownLatch(1)
        val stopLatch = CountDownLatch(1)
        val stopped = AtomicBoolean(false)
        val released = AtomicBoolean(false)
        private val readCount = AtomicInteger(0)

        override fun startRecording() = Unit

        override fun read(buffer: ShortArray, offsetInShorts: Int, sizeInShorts: Int): Int {
            if (stopped.get()) return 0
            if (readCount.incrementAndGet() == 1) {
                val count = minOf(sizeInShorts, 1024)
                for (i in 0 until count) {
                    buffer[offsetInShorts + i] = ((i % 32) * 500).toShort()
                }
                firstChunkCaptured.countDown()
                return count
            }
            val _ = stopLatch.await(5, TimeUnit.SECONDS)
            return 0
        }

        override fun stop() {
            stopped.set(true)
            stopLatch.countDown()
        }

        override fun release() {
            released.set(true)
        }
    }

    private class NoOpPlayer : MicPlaybackAudioHandle {
        override fun play() = Unit
        override fun write(audioData: ShortArray, offsetInShorts: Int, sizeInShorts: Int): Int = 0
        override fun stop() = Unit
        override fun release() = Unit
    }

    @Test
    fun dismissDuringActiveRecordingPromptsBeforeDiscarding() {
        val lifecycleOwner = TestLifecycleOwner()
        val coordinator = AppAudioFocusCoordinator(FakeFocusBridge())
        val fakeRecorder = BlockingFakeRecorder()
        val factory = object : MicRecorderAudioFactory {
            override fun createRecorder(sampleRateHz: Int): MicCaptureAudioHandle = fakeRecorder
            override fun createPlayer(sampleRateHz: Int): MicPlaybackAudioHandle = NoOpPlayer()
        }
        var dismissed = false

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                MicSoundRecorderDialog(
                    onRecorded = { _, _ -> },
                    onDismiss = { dismissed = true },
                    audioFocusCoordinator = coordinator,
                    audioFactory = factory,
                    ioDispatcher = liveIoTestDispatcher(),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("mic_record_start_btn").performClick()
        assertTrue(fakeRecorder.firstChunkCaptured.await(5, TimeUnit.SECONDS))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mic_record_cancel_btn").performClick()
        composeRule.waitForIdle()
        assertFalse("Dismiss during active recording must prompt first", dismissed)
        val _ = composeRule.onNodeWithTag("mic_record_discard_confirm_btn").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("mic_record_discard_keep_btn").performClick()
        composeRule.waitForIdle()
        assertFalse(dismissed)
        assertFalse(fakeRecorder.stopped.get())

        val _ = composeRule.onNodeWithTag("mic_record_cancel_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mic_record_discard_confirm_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fakeRecorder.released.get() && dismissed
        }
        assertTrue(fakeRecorder.stopped.get())
        assertTrue(dismissed)
    }

    @Test
    fun wavEncodingBlocksDismissalAndHidesCloseSoftKey() {
        val lifecycleOwner = TestLifecycleOwner()
        val coordinator = AppAudioFocusCoordinator(FakeFocusBridge())
        val softKeyHost = SoftKeyHost()
        val fakeRecorder = BlockingFakeRecorder()
        val factory = object : MicRecorderAudioFactory {
            override fun createRecorder(sampleRateHz: Int): MicCaptureAudioHandle = fakeRecorder
            override fun createPlayer(sampleRateHz: Int): MicPlaybackAudioHandle = NoOpPlayer()
        }
        val encodeStarted = CountDownLatch(1)
        val releaseEncode = CountDownLatch(1)
        var dismissed = false
        var recordedBytes: ByteArray? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides lifecycleOwner,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                MicSoundRecorderDialog(
                    onRecorded = { bytes, _ -> recordedBytes = bytes },
                    onDismiss = { dismissed = true },
                    audioFocusCoordinator = coordinator,
                    audioFactory = factory,
                    ioDispatcher = liveIoTestDispatcher(),
                    wavEncoder = { _ ->
                        encodeStarted.countDown()
                        val _ = releaseEncode.await(5, TimeUnit.SECONDS)
                        byteArrayOf(0x52, 0x49, 0x46, 0x46)
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("mic_record_start_btn").performClick()
        assertTrue(fakeRecorder.firstChunkCaptured.await(5, TimeUnit.SECONDS))
        val _ = composeRule.onNodeWithTag("mic_record_stop_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fakeRecorder.released.get() &&
                composeRule.onAllNodes(hasTestTag("mic_record_use_btn"))
                    .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        assertNotNull(softKeyHost.activeEntry.value?.right)
        val _ = composeRule.onNodeWithTag("mic_record_cancel_btn").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("mic_record_use_btn").performClick()
        assertTrue(encodeStarted.await(5, TimeUnit.SECONDS))
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            softKeyHost.activeEntry.value?.right == null
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mic_record_cancel_btn").assertIsNotEnabled()
        assertNull(
            "Expected no Close right soft key while WAV encoding is active",
            softKeyHost.activeEntry.value?.right,
        )
        assertFalse("Dialog must not dismiss while WAV encoding is active", dismissed)

        releaseEncode.countDown()
        composeRule.waitUntil(timeoutMillis = 5_000L) { recordedBytes != null }
        assertEquals(4, recordedBytes?.size)
    }
}
