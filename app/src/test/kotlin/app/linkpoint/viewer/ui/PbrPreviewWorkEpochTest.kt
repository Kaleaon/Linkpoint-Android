package app.linkpoint.viewer.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class PbrPreviewWorkEpochTest {
    @Test
    fun invalidatedWorkerCannotRepopulateTrimmedPreviewAndNextInteractionCanPublish() = runTest {
        val epoch = PbrPreviewWorkEpoch()
        val worker = StandardTestDispatcher(testScheduler)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val published = mutableListOf<String>()
        val discarded = mutableListOf<String>()
        val oldToken = epoch.current
        val old = launch {
            epoch.produceIfCurrent(
                token = oldToken,
                dispatcher = worker,
                produce = {
                    started.complete(Unit)
                    finish.await()
                    "old buffer"
                },
                discard = { discarded.add(it) },
                publish = { published.add(it) },
            )
        }
        runCurrent()
        assertTrue(started.isCompleted)
        epoch.invalidate()
        finish.complete(Unit)
        old.join()
        assertEquals(emptyList<String>(), published)
        assertEquals(listOf("old buffer"), discarded)
        epoch.produceIfCurrent(
            token = epoch.current,
            dispatcher = worker,
            produce = { "new buffer" },
            discard = { discarded.add(it) },
            publish = { published.add(it) },
        )
        assertEquals(listOf("new buffer"), published)
        assertEquals(listOf("old buffer"), discarded)
    }

    @Test
    fun staleTokenNeverStartsProducer() = runTest {
        val epoch = PbrPreviewWorkEpoch()
        val stale = epoch.current
        epoch.invalidate()
        var started = false
        epoch.produceIfCurrent(
            token = stale,
            dispatcher = StandardTestDispatcher(testScheduler),
            produce = {
                started = true
                "buffer"
            },
            publish = {},
        )
        assertFalse(started)
    }

    @Test
    fun cancellationAfterProductionDiscardsUnpublishedBuffer() = runTest {
        val epoch = PbrPreviewWorkEpoch()
        val worker = StandardTestDispatcher(testScheduler)
        val published = mutableListOf<String>()
        val discarded = mutableListOf<String>()
        // Run only the worker dispatch, then cancel before Main receives its result.
        val deferredMain = object : CoroutineDispatcher() {
            private val pending = ArrayDeque<Runnable>()

            override fun dispatch(context: CoroutineContext, block: Runnable) {
                pending.addLast(block)
            }

            fun runNext() {
                pending.removeFirst().run()
            }
        }
        val job = launch(deferredMain) {
            epoch.produceIfCurrent(
                token = epoch.current,
                dispatcher = worker,
                produce = { "owned buffer" },
                discard = { discarded.add(it) },
                publish = { published.add(it) },
            )
        }
        deferredMain.runNext()
        runCurrent()
        job.cancel()
        deferredMain.runNext()
        job.join()
        assertTrue(published.isEmpty())
        assertEquals(listOf("owned buffer"), discarded)
    }
}
