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
    private fun legacyLocalRun(
        entriesInput: Array<ChatEntry>,
        blackhole: BenchmarkBlackhole,
    ): Triple<Long, Long, Long> {
        val localEntries = ArrayList<ChatEntry>(entriesInput.size)
        var legacyLocalSum = 0L
        var legacyLocalLastId = -1L
        val legacyLocalStartNs = System.nanoTime()
        for (entryInput in entriesInput) {
            val _ = localEntries.add(entryInput)
            val live = localEntries.filterNot { it.isHistorical }
            val fresh = live.filter { it.id > legacyLocalLastId }
            live.maxOfOrNull { it.id }?.let { legacyLocalLastId = maxOf(legacyLocalLastId, it) }
            for (entry in fresh) {
                legacyLocalSum += entry.id
            }
        }
        blackhole.consume(legacyLocalSum)
        blackhole.consume(legacyLocalLastId)
        return Triple(System.nanoTime() - legacyLocalStartNs, legacyLocalSum, legacyLocalLastId)
    }

    private fun tailLocalRun(
        entriesInput: Array<ChatEntry>,
        blackhole: BenchmarkBlackhole,
    ): Triple<Long, Long, Long> {
        val tailLocalEntries = ArrayList<ChatEntry>(entriesInput.size)
        var tailLocalSum = 0L
        var tailLocalLastId = -1L
        val tailLocalStartNs = System.nanoTime()
        for (entryInput in entriesInput) {
            val _ = tailLocalEntries.add(entryInput)
            tailLocalLastId = tailLocalEntries.forEachNewLiveChatEntry(tailLocalLastId) { entry ->
                tailLocalSum += entry.id
            }
        }
        blackhole.consume(tailLocalSum)
        blackhole.consume(tailLocalLastId)
        return Triple(System.nanoTime() - tailLocalStartNs, tailLocalSum, tailLocalLastId)
    }

    // 4,000 group chat messages across 16 groups (250 entries per group), legacy full scan.
    private fun legacyGroupRun(
        groupIds: List<UUID>,
        entriesInput: Array<GroupChatEntry>,
        blackhole: BenchmarkBlackhole,
    ): Pair<Long, Long> {
        val legacyBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(250) }
        val legacyGroupLast = HashMap<UUID, Long>(groupIds.size * 2)
        var legacyGroupSum = 0L
        val legacyGroupStartNs = System.nanoTime()
        for (entryInput in entriesInput) {
            val _ = legacyBuckets.getValue(entryInput.groupId).add(entryInput)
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
        blackhole.consume(legacyGroupSum)
        return (System.nanoTime() - legacyGroupStartNs) to legacyGroupSum
    }

    private fun tailGroupRun(
        groupIds: List<UUID>,
        entriesInput: Array<GroupChatEntry>,
        blackhole: BenchmarkBlackhole,
    ): Pair<Long, Long> {
        val tailBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(250) }
        val tailGroupLast = HashMap<UUID, Long>(groupIds.size * 2)
        var tailGroupSum = 0L
        val tailGroupStartNs = System.nanoTime()
        for (entryInput in entriesInput) {
            val _ = tailBuckets.getValue(entryInput.groupId).add(entryInput)
            for ((gid, list) in tailBuckets) {
                if (list.latestLiveGroupChatId() == null) continue
                val prev = tailGroupLast[gid] ?: -1L
                tailGroupLast[gid] = list.forEachNewLiveGroupChatEntry(prev) { entry ->
                    tailGroupSum += entry.id
                }
            }
        }
        blackhole.consume(tailGroupSum)
        return (System.nanoTime() - tailGroupStartNs) to tailGroupSum
    }

    @Test
    fun microbenchmarkBeforeVsAfterLocal1000AndGroup4000() {
        val warmupIterations = 15
        val isolatedSamples = 40
        val samples = 50
        val expectedLocalSum = 1_000L * 1_001L / 2L
        val expectedGroupSum = 4_000L * 4_001L / 2L
        val groupIds = List(16) { idx -> UUID(10L, idx.toLong() + 1L) }
        // Pre-allocate input entries outside timed loops so string/UUID fixture allocations
        // do not trigger Young GC pauses while timing the delta scan helpers.
        val localEntriesInput = Array(1_000) { idx -> chatEntry(idx.toLong() + 1L) }
        val groupEntriesInput = Array(4_000) { idx ->
            groupEntry(idx.toLong() + 1L, groupIds[idx % groupIds.size])
        }

        val warmupBlackhole = BenchmarkBlackhole()
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Measure low-allocation tail-scan paths first with dedicated warmup so temporary
        // list allocations from legacy full-scan loops cannot trigger GC pauses during tail timing.
        repeat(warmupIterations) {
            val (_, warmSum, warmLastId) = tailLocalRun(localEntriesInput, warmupBlackhole)
            assertEquals(expectedLocalSum, warmSum)
            assertEquals(1_000L, warmLastId)
            blackhole.consume(warmSum)
            blackhole.consume(warmLastId)
        }
        val isolatedTailLocalSamplesNanos = LongArray(isolatedSamples)
        repeat(isolatedSamples) { idx ->
            val (tailNs, sum, tailLastId) = tailLocalRun(localEntriesInput, blackhole)
            assertEquals(expectedLocalSum, sum)
            assertEquals(1_000L, tailLastId)
            isolatedTailLocalSamplesNanos[idx] = tailNs
            blackhole.consume(sum)
            blackhole.consume(tailLastId)
        }
        val tailLocalSamples = LongArray(samples)
        var tailLocalSum = 0L
        repeat(samples) { idx ->
            val (tailNs, sum, tailLastId) = tailLocalRun(localEntriesInput, blackhole)
            assertEquals(expectedLocalSum, sum)
            assertEquals(1_000L, tailLastId)
            tailLocalSum = sum
            tailLocalSamples[idx] = tailNs
            blackhole.consume(sum)
            blackhole.consume(tailLastId)
        }

        repeat(warmupIterations) {
            val (_, warmSum) = tailGroupRun(groupIds, groupEntriesInput, warmupBlackhole)
            assertEquals(expectedGroupSum, warmSum)
            blackhole.consume(warmSum)
        }
        val isolatedTailGroupSamplesNanos = LongArray(isolatedSamples)
        repeat(isolatedSamples) { idx ->
            val (tailNs, sum) = tailGroupRun(groupIds, groupEntriesInput, blackhole)
            assertEquals(expectedGroupSum, sum)
            isolatedTailGroupSamplesNanos[idx] = tailNs
            blackhole.consume(sum)
        }
        val tailGroupSamples = LongArray(samples)
        var tailGroupSum = 0L
        repeat(samples) { idx ->
            val (tailNs, sum) = tailGroupRun(groupIds, groupEntriesInput, blackhole)
            assertEquals(expectedGroupSum, sum)
            tailGroupSum = sum
            tailGroupSamples[idx] = tailNs
            blackhole.consume(sum)
        }

        // Measure legacy full-scan paths separately after tail-scan loops complete.
        repeat(warmupIterations) {
            val (_, warmSum, warmLastId) = legacyLocalRun(localEntriesInput, warmupBlackhole)
            assertEquals(expectedLocalSum, warmSum)
            assertEquals(1_000L, warmLastId)
            blackhole.consume(warmSum)
            blackhole.consume(warmLastId)
        }
        val legacyLocalSamples = LongArray(samples)
        repeat(samples) { idx ->
            val (legacyNs, legacySum, legacyLastId) = legacyLocalRun(localEntriesInput, blackhole)
            assertEquals(tailLocalSum, legacySum)
            assertEquals(1_000L, legacyLastId)
            legacyLocalSamples[idx] = legacyNs
            blackhole.consume(legacySum)
            blackhole.consume(legacyLastId)
        }

        repeat(warmupIterations) {
            val (_, warmSum) = legacyGroupRun(groupIds, groupEntriesInput, warmupBlackhole)
            assertEquals(expectedGroupSum, warmSum)
            blackhole.consume(warmSum)
        }
        val legacyGroupSamples = LongArray(samples)
        repeat(samples) { idx ->
            val (legacyNs, legacySum) = legacyGroupRun(groupIds, groupEntriesInput, blackhole)
            assertEquals(tailGroupSum, legacySum)
            legacyGroupSamples[idx] = legacyNs
            blackhole.consume(legacySum)
        }

        assertTrue(warmupBlackhole.consumedCount > 0L)
        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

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

        fun medianNanos(values: LongArray): Double {
            val sorted = values.sortedArray()
            val middle = sorted.size / 2
            return (sorted[middle - 1].toDouble() + sorted[middle].toDouble()) / 2.0
        }

        val legacyLocalMedianNs = medianNanos(legacyLocalSamples)
        val tailLocalMedianNs = medianNanos(tailLocalSamples)
        val legacyGroupMedianNs = medianNanos(legacyGroupSamples)
        val tailGroupMedianNs = medianNanos(tailGroupSamples)
        println(
            "ChatTailScanDelta microbenchmark median: " +
                "local1000 legacy=${legacyLocalMedianNs / 1_000}us tail=${tailLocalMedianNs / 1_000}us; " +
                "group4000 legacy=${legacyGroupMedianNs / 1_000}us tail=${tailGroupMedianNs / 1_000}us",
        )
        assertTrue(
            "Expected tail scan to outperform legacy full scan on 4,000 group messages " +
                "(legacy=${legacyGroupMedianNs}ns, tail=${tailGroupMedianNs}ns)",
            tailGroupMedianNs < legacyGroupMedianNs,
        )
    }
}
