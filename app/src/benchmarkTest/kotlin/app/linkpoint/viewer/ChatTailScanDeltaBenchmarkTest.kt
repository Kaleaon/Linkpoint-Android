package app.linkpoint.viewer

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupChatEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Timed before-vs-after microbenchmark for the chat tail-scan delta helpers,
 * moved out of the default unit tests (wall-clock guardrail): the untimed
 * legacy-vs-tail equivalence assertions stay in [ChatTailScanDeltaTest].
 *
 * Run explicitly via `./gradlew :app:benchmarkTest`.
 */
class ChatTailScanDeltaBenchmarkTest {

    private fun chatEntry(id: Long) = ChatEntry(
        id = id,
        kind = ChatKind.LOCAL,
        fromId = UUID(1L, id),
        fromName = "Resident $id",
        text = "Message $id",
        sessionId = null,
        timestampMs = 1_700_000_000_000L + kotlin.math.abs(id),
        isHistorical = id < 0L,
    )

    private fun groupEntry(id: Long, groupId: UUID) = GroupChatEntry(
        id = id,
        groupId = groupId,
        fromId = UUID(2L, id),
        fromName = "Member $id",
        text = "Group msg $id",
        timestampMs = 1_700_000_000_000L + kotlin.math.abs(id),
        isHistorical = id < 0L,
    )

    // 1,000 local chat messages (capped at 1,000 retained entries), legacy full scan.
    private fun runLegacyLocal1000(): Pair<Long, Long> {
        val localEntries = ArrayList<ChatEntry>(1_000)
        var legacyLocalSum = 0L
        var legacyLocalLastId = -1L
        for (seq in 1L..1_000L) {
            val _ = localEntries.add(chatEntry(seq))
            val live = localEntries.filterNot { it.isHistorical }
            val fresh = live.filter { it.id > legacyLocalLastId }
            live.maxOfOrNull { it.id }?.let { legacyLocalLastId = maxOf(legacyLocalLastId, it) }
            for (entry in fresh) {
                legacyLocalSum += entry.id
            }
        }
        return legacyLocalSum to legacyLocalLastId
    }

    private fun runTailLocal1000(): Pair<Long, Long> {
        val tailLocalEntries = ArrayList<ChatEntry>(1_000)
        var tailLocalSum = 0L
        var tailLocalLastId = -1L
        for (seq in 1L..1_000L) {
            val _ = tailLocalEntries.add(chatEntry(seq))
            tailLocalLastId = tailLocalEntries.forEachNewLiveChatEntry(tailLocalLastId) { entry ->
                tailLocalSum += entry.id
            }
        }
        return tailLocalSum to tailLocalLastId
    }

    // 4,000 group chat messages across 16 groups (250 entries per group), legacy full scan.
    private fun runLegacyGroup4000(groupIds: List<UUID>): Long {
        val legacyBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(250) }
        val legacyGroupLast = HashMap<UUID, Long>()
        var legacyGroupSum = 0L
        var seq = 1L
        for (round in 0 until 250) {
            for (g in 0 until 16) {
                val target = groupIds[g]
                val _ = legacyBuckets.getValue(target).add(groupEntry(seq++, target))
                for ((gid, list) in legacyBuckets) {
                    val live = list.filterNot { it.isHistorical }
                    if (live.isEmpty()) continue
                    val prev = legacyGroupLast[gid] ?: -1L
                    val fresh = live.filter { it.id > prev }
                    legacyGroupLast[gid] = maxOf(prev, live.maxOf { it.id })
                    for (entry in fresh) {
                        legacyGroupSum += entry.id
                    }
                }
            }
        }
        return legacyGroupSum
    }

    private fun runTailGroup4000(groupIds: List<UUID>): Long {
        val tailBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(250) }
        val tailGroupLast = HashMap<UUID, Long>()
        var tailGroupSum = 0L
        var seq = 1L
        for (round in 0 until 250) {
            for (g in 0 until 16) {
                val target = groupIds[g]
                val _ = tailBuckets.getValue(target).add(groupEntry(seq++, target))
                for ((gid, list) in tailBuckets) {
                    if (list.latestLiveGroupChatId() == null) continue
                    val prev = tailGroupLast[gid] ?: -1L
                    tailGroupLast[gid] = list.forEachNewLiveGroupChatEntry(prev) { entry ->
                        tailGroupSum += entry.id
                    }
                }
            }
        }
        return tailGroupSum
    }

    @Test
    fun microbenchmarkBeforeVsAfterLocal1000AndGroup4000() {
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        val warmupIterations = 15
        val isolatedSamples = 40
        val comparisonSamples = 30

        // 1. Isolated tail-scan measurements (1,000 local messages & 4,000 group messages).
        // Warm up and measure tail scan in isolation before legacy comparison so
        // legacy full-scan allocations do not perturb isolated tail-scan latency samples.
        repeat(warmupIterations) {
            val (sum, lastId) = runTailLocal1000()
            blackhole.consume(sum)
            blackhole.consume(lastId)
        }

        val isolatedTailLocalSamplesNanos = LongArray(isolatedSamples)
        var isolatedTailLocalSum = 0L
        var isolatedTailLocalLastId = -1L
        for (sample in 0 until isolatedSamples) {
            val startNs = System.nanoTime()
            val (sum, lastId) = runTailLocal1000()
            isolatedTailLocalSamplesNanos[sample] = System.nanoTime() - startNs
            isolatedTailLocalSum = sum
            isolatedTailLocalLastId = lastId
            blackhole.consume(sum)
            blackhole.consume(lastId)
        }

        val groupIds = List(16) { idx -> UUID(10L, idx.toLong() + 1L) }

        repeat(warmupIterations) {
            val sum = runTailGroup4000(groupIds)
            blackhole.consume(sum)
        }

        val isolatedTailGroupSamplesNanos = LongArray(isolatedSamples)
        var isolatedTailGroupSum = 0L
        for (sample in 0 until isolatedSamples) {
            val startNs = System.nanoTime()
            val sum = runTailGroup4000(groupIds)
            isolatedTailGroupSamplesNanos[sample] = System.nanoTime() - startNs
            isolatedTailGroupSum = sum
            blackhole.consume(sum)
        }

        // 2. Paired before-vs-after legacy vs tail-scan comparison (30 samples each).
        val warmupLocal = List(100) { idx -> chatEntry(idx.toLong() + 1L) }
        var warmSum = 0L
        repeat(50) {
            warmSum += warmupLocal.filterNot { it.isHistorical }.filter { it.id > 99L }.sumOf { it.id }
            val _ = warmupLocal.forEachNewLiveChatEntry(99L) { warmSum += it.id }
        }
        assertTrue(warmSum > 0L)

        repeat(3) {
            val (legacyLocalWarmSum, _) = runLegacyLocal1000()
            val (tailLocalWarmSum, _) = runTailLocal1000()
            assertEquals(legacyLocalWarmSum, tailLocalWarmSum)
            val legacyGroupWarmSum = runLegacyGroup4000(groupIds)
            val tailGroupWarmSum = runTailGroup4000(groupIds)
            assertEquals(legacyGroupWarmSum, tailGroupWarmSum)
            blackhole.consume(legacyLocalWarmSum)
            blackhole.consume(tailLocalWarmSum)
            blackhole.consume(legacyGroupWarmSum)
            blackhole.consume(tailGroupWarmSum)
        }

        val legacyLocalSamples = LongArray(comparisonSamples)
        val tailLocalSamples = LongArray(comparisonSamples)
        repeat(comparisonSamples) { idx ->
            val legacyStartNs = System.nanoTime()
            val (legacySum, legacyLastId) = runLegacyLocal1000()
            legacyLocalSamples[idx] = System.nanoTime() - legacyStartNs

            val tailStartNs = System.nanoTime()
            val (tailSum, tailLastId) = runTailLocal1000()
            tailLocalSamples[idx] = System.nanoTime() - tailStartNs

            assertEquals(legacySum, tailSum)
            assertEquals(legacySum, isolatedTailLocalSum)
            assertEquals(1_000L, legacyLastId)
            assertEquals(1_000L, tailLastId)
            assertEquals(1_000L, isolatedTailLocalLastId)
            blackhole.consume(legacySum)
            blackhole.consume(tailSum)
        }

        val legacyGroupSamples = LongArray(comparisonSamples)
        val tailGroupSamples = LongArray(comparisonSamples)
        repeat(comparisonSamples) { idx ->
            val legacyStartNs = System.nanoTime()
            val legacySum = runLegacyGroup4000(groupIds)
            legacyGroupSamples[idx] = System.nanoTime() - legacyStartNs

            val tailStartNs = System.nanoTime()
            val tailSum = runTailGroup4000(groupIds)
            tailGroupSamples[idx] = System.nanoTime() - tailStartNs
            assertEquals(legacySum, tailSum)
            assertEquals(legacySum, isolatedTailGroupSum)
            blackhole.consume(legacySum)
            blackhole.consume(tailSum)
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume tail-scan results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "local_1000_tail_scan",
            samplesNanos = isolatedTailLocalSamplesNanos,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "group_4000_tail_scan",
            samplesNanos = isolatedTailGroupSamplesNanos,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "local1000_legacy",
            samplesNanos = legacyLocalSamples,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "local1000_tail",
            samplesNanos = tailLocalSamples,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "group4000_legacy",
            samplesNanos = legacyGroupSamples,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "group4000_tail",
            samplesNanos = tailGroupSamples,
            unit = "ms",
        )

        val legacyGroupMedianNs = legacyGroupSamples.sorted()[comparisonSamples / 2]
        val tailGroupMedianNs = tailGroupSamples.sorted()[comparisonSamples / 2]
        println(
            "ChatTailScanDelta microbenchmark (median of $comparisonSamples): " +
                "local1000 legacy=${legacyLocalSamples.sorted()[comparisonSamples / 2] / 1_000}us " +
                "tail=${tailLocalSamples.sorted()[comparisonSamples / 2] / 1_000}us; " +
                "group4000 legacy=${legacyGroupMedianNs / 1_000}us tail=${tailGroupMedianNs / 1_000}us",
        )
        assertTrue(
            "Expected tail scan to outperform legacy full scan on 4,000 group messages " +
                "(legacy=${legacyGroupMedianNs}ns, tail=${tailGroupMedianNs}ns)",
            tailGroupMedianNs < legacyGroupMedianNs,
        )
    }
}
