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

    private companion object {
        const val WARMUP_ITERATIONS = 10
        const val SAMPLE_COUNT = 40
    }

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
        val groupIds = List(16) { idx -> UUID(10L, idx.toLong() + 1L) }

        // Warmup both paths briefly.
        val warmupLocal = List(100) { idx -> chatEntry(idx.toLong() + 1L) }
        var warmSum = 0L
        repeat(50) {
            warmSum += warmupLocal.filterNot { it.isHistorical }.filter { it.id > 99L }.sumOf { it.id }
            val _ = warmupLocal.forEachNewLiveChatEntry(99L) { warmSum += it.id }
        }
        assertTrue(warmSum > 0L)
        repeat(WARMUP_ITERATIONS) {
            blackhole.consume(runTailLocal1000().first)
            blackhole.consume(runTailGroup4000(groupIds))
        }

        // 1. 1,000 local chat messages (capped at 1,000 retained entries).
        val localEntries = ArrayList<ChatEntry>(1_000)
        var legacyLocalSum = 0L
        var legacyLocalLastId = -1L
        val legacyLocalStartNs = System.nanoTime()
        for (seq in 1L..1_000L) {
            val _ = localEntries.add(chatEntry(seq))
            val live = localEntries.filterNot { it.isHistorical }
            val fresh = live.filter { it.id > legacyLocalLastId }
            live.maxOfOrNull { it.id }?.let { legacyLocalLastId = maxOf(legacyLocalLastId, it) }
            for (entry in fresh) {
                legacyLocalSum += entry.id
            }
        }
        val legacyLocalNs = System.nanoTime() - legacyLocalStartNs

        val tailLocalSamplesNs = LongArray(SAMPLE_COUNT)
        var tailLocalSum = 0L
        var tailLocalLastId = -1L
        for (i in 0 until SAMPLE_COUNT) {
            val startNs = System.nanoTime()
            val (sum, lastId) = runTailLocal1000()
            tailLocalSamplesNs[i] = System.nanoTime() - startNs
            tailLocalSum = sum
            tailLocalLastId = lastId
            blackhole.consume(sum)
        }
        val tailLocalMedianNs = tailLocalSamplesNs.sorted()[SAMPLE_COUNT / 2]

        assertEquals(legacyLocalSum, tailLocalSum)
        assertEquals(1_000L, tailLocalLastId)

        // 2. 4,000 group chat messages across 16 groups (250 entries per group).
        val legacyBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(250) }
        val legacyGroupLast = HashMap<UUID, Long>()
        var legacyGroupSum = 0L
        var seq = 1L
        val legacyGroupStartNs = System.nanoTime()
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
        val legacyGroupNs = System.nanoTime() - legacyGroupStartNs

        val tailGroupSamplesNs = LongArray(SAMPLE_COUNT)
        var tailGroupSum = 0L
        for (i in 0 until SAMPLE_COUNT) {
            val startNs = System.nanoTime()
            val sum = runTailGroup4000(groupIds)
            tailGroupSamplesNs[i] = System.nanoTime() - startNs
            tailGroupSum = sum
            blackhole.consume(sum)
        }
        val tailGroupMedianNs = tailGroupSamplesNs.sorted()[SAMPLE_COUNT / 2]

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume benchmark results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "local_1000_tail_scan",
            samplesNanos = tailLocalSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "group_4000_tail_scan",
            samplesNanos = tailGroupSamplesNs,
            unit = "ms",
        )

        assertEquals(legacyGroupSum, tailGroupSum)
        println(
            "ChatTailScanDelta microbenchmark: " +
                "local1000 legacy=${legacyLocalNs / 1_000}us tail=${tailLocalMedianNs / 1_000}us; " +
                "group4000 legacy=${legacyGroupNs / 1_000}us tail=${tailGroupMedianNs / 1_000}us",
        )
        assertTrue(
            "Expected tail scan to outperform legacy full scan on 4,000 group messages " +
                "(legacy=${legacyGroupNs}ns, tail=${tailGroupMedianNs}ns)",
            tailGroupMedianNs < legacyGroupNs,
        )
    }
}
