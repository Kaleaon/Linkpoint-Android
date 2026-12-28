package app.linkpoint.viewer.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Before-and-after JVM microbenchmarks comparing:
 * 1. Legacy full-map flatten-and-sort (`groupChat.values.flatten().sortedBy { it.id }`) vs
 *    incremental map-based `ChatAnnouncementCoalescer.ingestGroupChat` on a 16-group, 4,000-entry map.
 * 2. Legacy root-level `chat.collectAsStateWithLifecycle()` + `remember(chat)` cross-tab recomposition vs
 *    `ScopedChatStreamCollector` (`Flow.map(...).distinctUntilChanged()`) on a 1,000-entry chat stream.
 *
 * Run explicitly via `./gradlew :app:benchmarkTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatScreenIncrementalIngestBenchmarkTest {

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

    private fun buildGroupChat4000(): Pair<LinkedHashMap<UUID, List<GroupChatEntry>>, Map<UUID, String>> {
        val groupCount = 16
        val entriesPerGroup = 250
        val groupIds = List(groupCount) { idx -> UUID(10L, idx.toLong() + 1L) }
        val groupNames = groupIds.withIndex().associate { (idx, gid) -> gid to "Group $idx" }
        val senderId = UUID(20L, 1L)
        val buckets = groupIds.associateWith { ArrayList<GroupChatEntry>(entriesPerGroup) }

        var seq = 1L
        for (round in 0 until entriesPerGroup) {
            for (g in 0 until groupCount) {
                val gid = groupIds[g]
                buckets.getValue(gid) += GroupChatEntry(
                    id = seq,
                    groupId = gid,
                    fromId = senderId,
                    fromName = "Resident $g",
                    text = "Group message $seq",
                    outgoing = false,
                    timestampMs = seq * 1_000L,
                )
                seq++
            }
        }
        val map = LinkedHashMap<UUID, List<GroupChatEntry>>(groupCount)
        for (gid in groupIds) {
            map[gid] = buckets.getValue(gid)
        }
        assertEquals(4_000, map.values.sumOf { it.size })
        return map to groupNames
    }

    @Test
    fun ingestGroupChatMapVsLegacyFlattenSortAt4000Entries() {
        val (baseMap, groupNames) = buildGroupChat4000()
        val targetGroupId = baseMap.keys.last()
        val senderId = UUID(20L, 99L)
        var nextId = 4_001L

        val legacyCoalescer = ChatAnnouncementCoalescer(throttleMs = 0L)
        val incrementalCoalescer = ChatAnnouncementCoalescer(throttleMs = 0L)

        // Prime both coalescers with the 4,000-entry baseline
        val _ = legacyCoalescer.ingestGroupChat(baseMap.values.flatten().sortedBy { it.id }, groupNames)
        val _ = incrementalCoalescer.ingestGroupChat(baseMap, groupNames)

        fun nextSnapshot(): Map<UUID, List<GroupChatEntry>> {
            val id = nextId++
            val updated = LinkedHashMap<UUID, List<GroupChatEntry>>(baseMap.size)
            updated.putAll(baseMap)
            updated[targetGroupId] = baseMap.getValue(targetGroupId) + GroupChatEntry(
                id = id,
                groupId = targetGroupId,
                fromId = senderId,
                fromName = "Alice",
                text = "Incoming $id",
                outgoing = false,
                timestampMs = id * 1_000L,
            )
            return updated
        }

        // Functional equivalence warmup across both coalescers before isolated timing phases.
        repeat(25) {
            val snapshot = nextSnapshot()
            val legacyQueued = legacyCoalescer.ingestGroupChat(
                snapshot.values.flatten().sortedBy { it.id },
                groupNames,
            )
            val incrementalQueued = incrementalCoalescer.ingestGroupChat(snapshot, groupNames)
            assertEquals(legacyQueued, incrementalQueued)
            assertEquals(
                legacyCoalescer.flush(nowMs = nextId * 1_000L),
                incrementalCoalescer.flush(nowMs = nextId * 1_000L),
            )
        }

        val samples = 60
        val incrementalBatchesPerSample = 25
        val legacyNanos = LongArray(samples)
        val incrementalNanos = LongArray(samples)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Phase 1: Warm up and time incremental map ingest in isolation before legacy flatten+sort
        // so legacy 4,000-entry allocations do not trigger GC pauses during incremental sampling.
        val incrementalSnapshots = Array(incrementalBatchesPerSample) { nextSnapshot() }
        repeat(200) {
            val snapshot = nextSnapshot()
            val queued = incrementalCoalescer.ingestGroupChat(snapshot, groupNames)
            blackhole.consume(queued)
            val _ = incrementalCoalescer.flush(nowMs = nextId * 1_000L)
        }
        for (i in 0 until samples) {
            for (b in 0 until incrementalBatchesPerSample) {
                incrementalSnapshots[b] = nextSnapshot()
            }
            val nowMs = nextId * 1_000L
            val t1 = System.nanoTime()
            for (b in 0 until incrementalBatchesPerSample) {
                val incrementalQueued = incrementalCoalescer.ingestGroupChat(incrementalSnapshots[b], groupNames)
                blackhole.consume(incrementalQueued)
            }
            incrementalNanos[i] = System.nanoTime() - t1
            val incrementalOut = incrementalCoalescer.flush(nowMs = nowMs)
            assertTrue(
                "Expected incremental coalescer to emit announcement",
                incrementalOut != null && incrementalOut.isNotEmpty(),
            )
        }

        // Phase 2: Time legacy flatten+sort separately for speedup assertion.
        for (i in 0 until samples) {
            val snapshot = nextSnapshot()
            val nowMs = nextId * 1_000L
            val t0 = System.nanoTime()
            val legacyQueued = legacyCoalescer.ingestGroupChat(
                snapshot.values.flatten().sortedBy { it.id },
                groupNames,
            )
            blackhole.consume(legacyQueued)
            legacyNanos[i] = System.nanoTime() - t0
            assertTrue(legacyQueued)
            val _ = legacyCoalescer.flush(nowMs = nowMs)
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume group chat ingest results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        legacyNanos.sort()
        incrementalNanos.sort()
        val legacyMedianUs = legacyNanos[samples / 2] / 1_000.0
        val incrementalMedianUs = incrementalNanos[samples / 2] / (1_000.0 * incrementalBatchesPerSample)
        val speedup = legacyMedianUs / incrementalMedianUs.coerceAtLeast(0.001)

        println(
            "BENCHMARK group_chat_ingest_4000: legacy_flatten_sort=${"%.2f".format(legacyMedianUs)}us " +
                "incremental_map=${"%.2f".format(incrementalMedianUs)}us speedup=${"%.1f".format(speedup)}x",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatScreenIncrementalIngestBenchmarkTest",
            metric = "group_chat_ingest_4000_incremental",
            samplesNanos = incrementalNanos,
            unit = "us/pass",
            scaleDivisor = 1_000.0 * incrementalBatchesPerSample,
        )

        assertTrue(
            "Expected incremental map ingest (${"%.2f".format(incrementalMedianUs)}us) to beat legacy flatten+sort (${"%.2f".format(legacyMedianUs)}us)",
            incrementalMedianUs < legacyMedianUs,
        )
    }

    @Test
    fun scopedChatTabCollectorVsUnscopedRootFilterAt1000Entries() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = startedLifecycleOwner()
        val peerA = UUID(30L, 1L)
        val peerB = UUID(30L, 2L)

        val initial1000 = buildList(1_000) {
            for (i in 1..250) {
                add(
                    ChatEntry(
                        id = i.toLong(),
                        kind = ChatKind.IM,
                        fromId = if (i % 2 == 0) peerA else peerB,
                        fromName = "Resident $i",
                        text = "IM Line $i",
                        sessionId = if (i % 2 == 0) peerA else peerB,
                        timestampMs = i.toLong() * 1_000L,
                    ),
                )
            }
            for (i in 251..1_000) {
                add(
                    ChatEntry(
                        id = i.toLong(),
                        kind = ChatKind.LOCAL,
                        fromId = if (i % 2 == 0) peerA else peerB,
                        fromName = "Resident $i",
                        text = "Local Line $i",
                        sessionId = null,
                        timestampMs = i.toLong() * 1_000L,
                    ),
                )
            }
        }

        val burstCount = 40
        val incomingLocals = List(burstCount) { step ->
            ChatEntry(
                id = 1_001L + step,
                kind = ChatKind.LOCAL,
                fromId = peerA,
                fromName = "Nearby",
                text = "Local burst $step",
                timestampMs = (1_001L + step) * 1_000L,
            )
        }
        var rollingChat = initial1000
        val burstSnapshots = incomingLocals.map { entry ->
            rollingChat = rollingChat + entry
            rollingChat
        }

        fun measureLegacyUnscopedPhase(
            warmupRuns: Int,
            timedRuns: Int,
            blackhole: BenchmarkBlackhole,
        ): Pair<LongArray, Int> {
            val flow = MutableStateFlow(initial1000)
            val frameContext = dispatcher + ImmediateFrameClock
            val recomposer = Recomposer(frameContext)
            val job = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(EmptyApplier, recomposer)
            var rootCompositions = 0
            var imTabCompositions = 0
            var groupTabCompositions = 0
            try {
                advanceUntilIdle()
                Snapshot.sendApplyNotifications()
                composition.setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                        // Legacy: root collects full chat stream, recomposing root + IM tab + Group tab
                        val chat by flow.collectAsStateWithLifecycle()
                        rootCompositions++
                        val imLines = remember(chat) { filterImChatEntries(chat) }
                        imTabCompositions++
                        groupTabCompositions++
                        assertEquals(250, imLines.size)
                    }
                }
                flushCompose()

                fun runSingleBurst(): Pair<Long, Int> {
                    flow.value = initial1000
                    flushCompose()
                    val rootBefore = rootCompositions
                    val imBefore = imTabCompositions
                    val groupBefore = groupTabCompositions

                    val startNs = System.nanoTime()
                    for (snapshot in burstSnapshots) {
                        flow.value = snapshot
                        flushCompose()
                    }
                    val elapsedNs = System.nanoTime() - startNs
                    assertEquals(burstCount, rootCompositions - rootBefore)
                    assertEquals(burstCount, groupTabCompositions - groupBefore)
                    return elapsedNs to (imTabCompositions - imBefore)
                }

                repeat(warmupRuns) {
                    val _ = runSingleBurst()
                }
                val nanos = LongArray(timedRuns)
                var lastRecompositions = 0
                for (r in 0 until timedRuns) {
                    val (elapsedNs, recomp) = runSingleBurst()
                    nanos[r] = elapsedNs
                    lastRecompositions = recomp
                    blackhole.consume(recomp)
                }
                return nanos to lastRecompositions
            } finally {
                composition.dispose()
                recomposer.cancel()
                job.cancel()
            }
        }

        fun measureScopedPhase(
            warmupRuns: Int,
            timedRuns: Int,
            burstsPerSample: Int,
            blackhole: BenchmarkBlackhole,
        ): Pair<LongArray, Int> {
            val flow = MutableStateFlow(initial1000)
            val frameContext = dispatcher + ImmediateFrameClock
            val recomposer = Recomposer(frameContext)
            val job = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(EmptyApplier, recomposer)
            var rootCompositions = 0
            var imTabCompositions = 0
            var groupTabCompositions = 0
            try {
                advanceUntilIdle()
                Snapshot.sendApplyNotifications()
                composition.setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                        rootCompositions++
                        ScopedChatStreamCollector(
                            chatFlow = flow,
                            filter = ::filterImChatEntries,
                        ) { imLines ->
                            imTabCompositions++
                            assertEquals(250, imLines.size)
                        }
                        // Group tab does not collect host.session.chat at all.
                        groupTabCompositions++
                    }
                }
                flushCompose()

                fun runSingleBurst(): Pair<Long, Int> {
                    flow.value = initial1000
                    flushCompose()
                    val imBefore = imTabCompositions

                    val startNs = System.nanoTime()
                    for (snapshot in burstSnapshots) {
                        flow.value = snapshot
                        flushCompose()
                    }
                    val elapsedNs = System.nanoTime() - startNs
                    assertEquals(1, rootCompositions)
                    assertEquals(1, groupTabCompositions)
                    return elapsedNs to (imTabCompositions - imBefore)
                }

                repeat(warmupRuns) {
                    val _ = runSingleBurst()
                }
                val nanos = LongArray(timedRuns)
                var lastRecompositions = 0
                for (r in 0 until timedRuns) {
                    var totalElapsedNs = 0L
                    repeat(burstsPerSample) {
                        val (elapsedNs, recomp) = runSingleBurst()
                        totalElapsedNs += elapsedNs
                        lastRecompositions = recomp
                        blackhole.consume(recomp)
                    }
                    nanos[r] = totalElapsedNs
                }
                return nanos to lastRecompositions
            } finally {
                composition.dispose()
                recomposer.cancel()
                job.cancel()
            }
        }

        try {
            val scopedWarmupRuns = 30
            val legacyWarmupRuns = 15
            val runs = 50
            val scopedBurstsPerSample = 4
            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            // Phase 1: Warmup and time scoped distinct collection in isolation before legacy
            // bursts so C2 compilation settles and legacy recomposition allocations do not
            // trigger GC pauses during scoped tail-latency sampling.
            val (scopedNanos, scopedRecompositions) = measureScopedPhase(
                warmupRuns = scopedWarmupRuns,
                timedRuns = runs,
                burstsPerSample = scopedBurstsPerSample,
                blackhole = blackhole,
            )

            // Phase 2: Legacy unscoped root collection (warmup + timed runs on a single Recomposer)
            val (legacyNanos, legacyRecompositions) = measureLegacyUnscopedPhase(
                warmupRuns = legacyWarmupRuns,
                timedRuns = runs,
                blackhole = blackhole,
            )

            val flushedBlackhole = blackhole.flush()
            assertTrue("Expected blackhole to consume scoped chat collector results", blackhole.consumedCount > 0L)
            assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

            legacyNanos.sort()
            scopedNanos.sort()
            val legacyMedianMs = legacyNanos[runs / 2] / 1_000_000.0
            val scopedMedianMs = scopedNanos[runs / 2] / (1_000_000.0 * scopedBurstsPerSample)

            println(
                "BENCHMARK chat_unrelated_filter_1000: legacy_unscoped=${"%.2f".format(legacyMedianMs)}ms " +
                    "(recompositions=$legacyRecompositions) scoped_distinct=${"%.2f".format(scopedMedianMs)}ms " +
                    "(recompositions=$scopedRecompositions)",
            )
            BenchmarkReporter.recordNanos(
                suite = "ChatScreenIncrementalIngestBenchmarkTest",
                metric = "chat_unrelated_filter_1000_scoped",
                samplesNanos = scopedNanos,
                unit = "ms",
                scaleDivisor = 1_000_000.0 * scopedBurstsPerSample,
            )

            assertEquals("Legacy unscoped root collection recomposes IM tab on every local message", burstCount, legacyRecompositions)
            assertEquals("Scoped collector must cause 0 IM tab recompositions on local messages", 0, scopedRecompositions)
            assertTrue(
                "Expected scoped distinct collection (${"%.2f".format(scopedMedianMs)}ms) to be faster than legacy unscoped recomposition (${"%.2f".format(legacyMedianMs)}ms)",
                scopedMedianMs < legacyMedianMs,
            )
        } finally {
            Dispatchers.resetMain()
        }
    }
}
