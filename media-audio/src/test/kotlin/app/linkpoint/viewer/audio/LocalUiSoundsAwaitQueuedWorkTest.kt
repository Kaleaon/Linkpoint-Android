package app.linkpoint.viewer.audio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class LocalUiSoundsAwaitQueuedWorkTest {

    @Test
    fun awaitQueuedAudioWorkCompletesAfterQueuedStopWorkRuns() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = Files.createTempDirectory("local_ui_sounds_await_test").toFile()
        try {
            val scope = TestScope(dispatcher)
            val stopExecuted = CompletableDeferred<Unit>()
            val fakePool = object : UiSoundPoolHandle {
                private var listener: ((Int, Int) -> Unit)? = null
                override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) {
                    this.listener = listener
                }

                override fun load(path: String): Int {
                    listener?.invoke(1, 0)
                    return 1
                }

                override fun unload(sampleId: Int): Boolean = true
                override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int = 42
                override fun stop(streamId: Int) {
                    val _ = stopExecuted.complete(Unit)
                }

                override fun release() = Unit
            }

            val sounds = LocalUiSounds(
                scope = scope,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true)),
                cacheDir = dir,
                poolFactory = { fakePool },
                clockMs = { 1_000L },
                ioDispatcher = dispatcher,
                synthesizer = { ShortArray(16) },
            )

            sounds.play(UiSoundEffect.IM_RECEIVED)
            scope.advanceUntilIdle()
            sounds.stop()

            var barrierCompleted = false
            val barrierJob = launch(dispatcher) {
                sounds.awaitQueuedAudioWork()
                barrierCompleted = true
            }
            assertFalse(barrierCompleted)

            advanceUntilIdle()
            scope.advanceUntilIdle()
            assertTrue(stopExecuted.isCompleted)
            assertTrue(barrierCompleted)
            assertTrue(barrierJob.isCompleted)
            sounds.release()
            scope.advanceUntilIdle()
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun awaitQueuedAudioWorkCompletesAfterScopeCancellation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = Files.createTempDirectory("local_ui_sounds_await_cancel_test").toFile()
        try {
            val scope = TestScope(dispatcher)
            val sounds = LocalUiSounds(
                scope = scope,
                settings = MutableStateFlow(AudioSettings(uiSoundsOn = true)),
                cacheDir = dir,
                poolFactory = object : () -> UiSoundPoolHandle {
                    override fun invoke(): UiSoundPoolHandle = object : UiSoundPoolHandle {
                        override fun setOnLoadCompleteListener(listener: (sampleId: Int, status: Int) -> Unit) = Unit
                        override fun load(path: String): Int = 1
                        override fun unload(sampleId: Int): Boolean = true
                        override fun play(sampleId: Int, leftVolume: Float, rightVolume: Float): Int = 1
                        override fun stop(streamId: Int) = Unit
                        override fun release() = Unit
                    }
                },
                clockMs = { 1_000L },
                ioDispatcher = dispatcher,
                synthesizer = { ShortArray(16) },
            )

            scope.cancel()

            var barrierCompleted = false
            val barrierJob = launch(dispatcher) {
                sounds.awaitQueuedAudioWork()
                barrierCompleted = true
            }

            advanceUntilIdle()
            assertTrue(barrierCompleted)
            assertTrue(barrierJob.isCompleted)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }
}
