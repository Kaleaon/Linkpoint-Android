package app.linkpoint.viewer.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class AreaSearchCoroutineOffloadBenchmarkTest {
    private object EmptyApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) = Unit

        override fun insertBottomUp(index: Int, instance: Unit) = Unit

        override fun remove(index: Int, count: Int) = Unit

        override fun move(from: Int, to: Int, count: Int) = Unit

        override fun onClear() = Unit
    }

    private object ImmediateFrameClock : MonotonicFrameClock {
        private var frameTimeNanos = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            frameTimeNanos += 16_000_000L
            return onFrame(frameTimeNanos)
        }
    }

    private fun startedLifecycleOwner(): LifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.STARTED
        }

        override val lifecycle: Lifecycle
            get() = registry
    }

    private fun TestScope.flushCompose() {
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
    }

    @Test
    fun mainThreadFrameTimeDuringSubMeterMovementAndNameBurstRemainsBelowPointOneMs() = runTest {
        val scene = SceneStore()
        for (i in 1..5_000) {
            scene.putForTest(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID(42L, i.toLong()),
                    pcode = PCode.PRIM,
                    position = Vec3(128f + (i % 64), 128f + ((i / 64) % 64), 30f),
                    text = if (i % 10 == 0) "Lamp $i" else null,
                ),
            )
        }

        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = startedLifecycleOwner()
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val agentPositionFlow = MutableStateFlow<Vec3?>(Vec3(128.00f, 128.00f, 30.00f))
        var knownNames by mutableStateOf<Map<UUID, String>>(emptyMap())
        val searchCompleted = CountDownLatch(1)
        val warmupSearchCompleted = CountDownLatch(2)
        val initialResultsPublished = CompletableDeferred<Unit>()
        val workerThread = AtomicReference<String?>(null)
        val mainThreadName = Thread.currentThread().name
        val mainThreadSearchCalls = AtomicInteger(0)
        val mainThreadSearchNanos = AtomicLong(0L)
        val searchCalls = AtomicInteger(0)
        var latestResults: List<AreaSearchItem> = emptyList()

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    val refPos by rememberQuantizedAgentPosition(agentPositionFlow)
                    val debouncedNames by rememberDebouncedValue(knownNames, AREA_SEARCH_DEBOUNCE_MS)
                    val results by produceState<List<AreaSearchItem>>(
                        initialValue = emptyList(),
                        keys = arrayOf(refPos, debouncedNames),
                    ) {
                        value = withContext(Dispatchers.Default) {
                            val currentThread = Thread.currentThread().name
                            workerThread.set(currentThread)
                            val isMain = currentThread == mainThreadName
                            if (isMain) {
                                mainThreadSearchCalls.incrementAndGet()
                            }
                            searchCalls.incrementAndGet()
                            val startNanos = System.nanoTime()
                            AreaSearchEngine.search(
                                scene = scene,
                                referencePos = refPos,
                                query = AreaSearchQuery(includeObjects = true, includeAvatars = false),
                                nameLookup = { debouncedNames[it] },
                            ).also {
                                if (isMain) {
                                    mainThreadSearchNanos.addAndGet(System.nanoTime() - startNanos)
                                }
                                searchCompleted.countDown()
                                warmupSearchCompleted.countDown()
                            }
                        }
                        initialResultsPublished.complete(Unit)
                    }
                    latestResults = results
                }
            }
            flushCompose()
            assertTrue("Initial background area search must complete", searchCompleted.await(5, TimeUnit.SECONDS))
            initialResultsPublished.await()
            flushCompose()
            assertNotEquals("Area search must run off main/test thread", mainThreadName, workerThread.get())
            assertEquals("Area search must never run on main thread", 0, mainThreadSearchCalls.get())
            assertEquals("Initial background search must return all 5,000 objects", 5_000, latestResults.size)

            // 1. Warm up and measure sub-meter (0.01 m) no-op movement frames independently.
            for (step in 0 until 200) {
                agentPositionFlow.value = Vec3(128.00f + (step % 25) * 0.01f, 128.00f, 30.00f)
                Snapshot.sendApplyNotifications()
                advanceTimeBy(16L)
            }
            flushCompose()
            val searchesBeforeMovement = searchCalls.get()

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            val movementSamples = 50
            val movementFrameTimesNanos = LongArray(movementSamples)
            for (step in 0 until movementSamples) {
                val start = System.nanoTime()
                agentPositionFlow.value = Vec3(128.00f + (step + 1) * 0.01f, 128.00f, 30.00f)
                Snapshot.sendApplyNotifications()
                advanceTimeBy(16L)
                blackhole.consume(latestResults.size)
                movementFrameTimesNanos[step] = System.nanoTime() - start
            }
            assertEquals(
                "Sub-meter movement must not trigger extra area searches",
                searchesBeforeMovement,
                searchCalls.get(),
            )

            // 2. Warm up and measure rapid name-burst recompositions independently.
            val warmupNames = HashMap<UUID, String>()
            for (step in 0 until 150) {
                warmupNames[UUID(99L, step.toLong())] = "Warmup $step"
                knownNames = HashMap(warmupNames)
                Snapshot.sendApplyNotifications()
                advanceTimeBy(16L)
            }
            // Let the warmup's debounced name update settle and finish its background search.
            advanceTimeBy(AREA_SEARCH_DEBOUNCE_MS + 50L)
            flushCompose()
            assertTrue("Warmup background area search must complete", warmupSearchCompleted.await(5, TimeUnit.SECONDS))
            flushCompose()
            val searchesBeforeNameBurst = searchCalls.get()

            val nameBurstSamples = 40
            val nameBurstFrameTimesNanos = LongArray(nameBurstSamples)
            val names = HashMap<UUID, String>()
            for (step in 0 until nameBurstSamples) {
                val start = System.nanoTime()
                names[UUID(42L, (step + 1).toLong())] = "Resolved Lamp ${step + 1}"
                knownNames = HashMap(names)
                Snapshot.sendApplyNotifications()
                advanceTimeBy(16L)
                blackhole.consume(latestResults.size)
                nameBurstFrameTimesNanos[step] = System.nanoTime() - start
            }

            val flushedBlackhole = blackhole.flush()
            assertTrue("Expected blackhole to consume area search frame results", blackhole.consumedCount > 0L)
            assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

            movementFrameTimesNanos.sort()
            nameBurstFrameTimesNanos.sort()
            val movementMedianMs = movementFrameTimesNanos[movementFrameTimesNanos.size / 2] / 1_000_000.0
            val nameBurstMedianMs = nameBurstFrameTimesNanos[nameBurstFrameTimesNanos.size / 2] / 1_000_000.0
            val mainThreadAreaSearchMs = mainThreadSearchNanos.get() / 1_000_000.0

            BenchmarkReporter.recordNanos(
                suite = "AreaSearchCoroutineOffloadBenchmarkTest",
                metric = "sub_meter_movement_frame_latency",
                samplesNanos = movementFrameTimesNanos,
                unit = "us/pass",
                scaleDivisor = 1_000.0,
            )
            BenchmarkReporter.recordNanos(
                suite = "AreaSearchCoroutineOffloadBenchmarkTest",
                metric = "name_burst_recomposition_latency",
                samplesNanos = nameBurstFrameTimesNanos,
                unit = "ms",
            )

            assertEquals("Area search must never run on main thread", 0, mainThreadSearchCalls.get())
            assertTrue(
                "Expected main-thread area search work < 0.1 ms, was %.4f ms".format(mainThreadAreaSearchMs),
                mainThreadAreaSearchMs < 0.1,
            )
            assertEquals(
                "Debounced name burst must not trigger extra searches mid-burst",
                searchesBeforeNameBurst,
                searchCalls.get(),
            )
            assertTrue(
                "Expected median sub-meter movement frame time < 0.5 ms, was %.4f ms".format(movementMedianMs),
                movementMedianMs < 0.5,
            )
            assertTrue(
                "Expected median name-burst recomposition time < 5.0 ms, was %.4f ms".format(nameBurstMedianMs),
                nameBurstMedianMs < 5.0,
            )
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }
}
