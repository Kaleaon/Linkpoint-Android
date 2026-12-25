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
        val measuredSamples = 40

        // 1. 1,000 local chat messages (capped at 1,000 retained entries).
        // Warm up and measure tail scan in isolation before legacy comparison so
        // legacy full-scan allocations do not perturb tail-scan latency samples.
        repeat(warmupIterations) {
            val (sum, lastId) = runTailLocal1000()
            blackhole.consume(sum)
            blackhole.consume(lastId)
        }

        val tailLocalSamplesNanos = LongArray(measuredSamples)
        var tailLocalSum = 0L
        var tailLocalLastId = -1L
        for (sample in 0 until measuredSamples) {
            val startNs = System.nanoTime()
            val (sum, lastId) = runTailLocal1000()
            tailLocalSamplesNanos[sample] = System.nanoTime() - startNs
            tailLocalSum = sum
            tailLocalLastId = lastId
            blackhole.consume(sum)
            blackhole.consume(lastId)
        }

        val (legacyLocalSum, legacyLocalLastId) = runLegacyLocal1000()
        assertEquals(legacyLocalSum, tailLocalSum)
        assertEquals(1_000L, legacyLocalLastId)
        assertEquals(1_000L, tailLocalLastId)

        // 2. 4,000 group chat messages across 16 groups (250 entries per group).
        val groupIds = List(16) { idx -> UUID(10L, idx.toLong() + 1L) }

        repeat(warmupIterations) {
            val sum = runTailGroup4000(groupIds)
            blackhole.consume(sum)
        }

        val tailGroupSamplesNanos = LongArray(measuredSamples)
        var tailGroupSum = 0L
        for (sample in 0 until measuredSamples) {
            val startNs = System.nanoTime()
            val sum = runTailGroup4000(groupIds)
            tailGroupSamplesNanos[sample] = System.nanoTime() - startNs
            tailGroupSum = sum
            blackhole.consume(sum)
        }

        val legacyGroupSum = runLegacyGroup4000(groupIds)
        assertEquals(legacyGroupSum, tailGroupSum)

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume tail-scan results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "local_1000_tail_scan",
            samplesNanos = tailLocalSamplesNanos,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "group_4000_tail_scan",
            samplesNanos = tailGroupSamplesNanos,
            unit = "ms",
        )
    }
}
