package app.linkpoint.viewer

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
    private fun legacyLocalRun(): Triple<Long, Long, Long> {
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
        return Triple(System.nanoTime() - legacyLocalStartNs, legacyLocalSum, legacyLocalLastId)
    }

    private fun tailLocalRun(): Triple<Long, Long, Long> {
        val tailLocalEntries = ArrayList<ChatEntry>(1_000)
        var tailLocalSum = 0L
        var tailLocalLastId = -1L
        val tailLocalStartNs = System.nanoTime()
        for (seq in 1L..1_000L) {
            val _ = tailLocalEntries.add(chatEntry(seq))
            tailLocalLastId = tailLocalEntries.forEachNewLiveChatEntry(tailLocalLastId) { entry ->
                tailLocalSum += entry.id
            }
        }
        return Triple(System.nanoTime() - tailLocalStartNs, tailLocalSum, tailLocalLastId)
    }

    // 4,000 group chat messages across 16 groups (250 entries per group), legacy full scan.
    private fun legacyGroupRun(groupIds: List<UUID>): Pair<Long, Long> {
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
        return (System.nanoTime() - legacyGroupStartNs) to legacyGroupSum
    }

    private fun tailGroupRun(groupIds: List<UUID>): Pair<Long, Long> {
        val tailBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(250) }
        val tailGroupLast = HashMap<UUID, Long>()
        var tailGroupSum = 0L
        var seq = 1L
        val tailGroupStartNs = System.nanoTime()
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
        return (System.nanoTime() - tailGroupStartNs) to tailGroupSum
    }

    @Test
    fun microbenchmarkBeforeVsAfterLocal1000AndGroup4000() {
        // Warmup both paths briefly.
        val warmupLocal = List(100) { idx -> chatEntry(idx.toLong() + 1L) }
        var warmSum = 0L
        repeat(50) {
            warmSum += warmupLocal.filterNot { it.isHistorical }.filter { it.id > 99L }.sumOf { it.id }
            val _ = warmupLocal.forEachNewLiveChatEntry(99L) { warmSum += it.id }
        }
        assertTrue(warmSum > 0L)

        val groupIds = List(16) { idx -> UUID(10L, idx.toLong() + 1L) }
        repeat(3) {
            val (_, legacyLocalWarmSum, _) = legacyLocalRun()
            val (_, tailLocalWarmSum, _) = tailLocalRun()
            assertEquals(legacyLocalWarmSum, tailLocalWarmSum)
            val (_, legacyGroupWarmSum) = legacyGroupRun(groupIds)
            val (_, tailGroupWarmSum) = tailGroupRun(groupIds)
            assertEquals(legacyGroupWarmSum, tailGroupWarmSum)
        }

        val samples = 30
        val legacyLocalSamples = LongArray(samples)
        val tailLocalSamples = LongArray(samples)
        repeat(samples) { idx ->
            val (legacyNs, legacySum, _) = legacyLocalRun()
            val (tailNs, tailSum, tailLastId) = tailLocalRun()
            assertEquals(legacySum, tailSum)
            assertEquals(1_000L, tailLastId)
            legacyLocalSamples[idx] = legacyNs
            tailLocalSamples[idx] = tailNs
        }

        val legacyGroupSamples = LongArray(samples)
        val tailGroupSamples = LongArray(samples)
        repeat(samples) { idx ->
            val (legacyNs, legacySum) = legacyGroupRun(groupIds)
            val (tailNs, tailSum) = tailGroupRun(groupIds)
            assertEquals(legacySum, tailSum)
            legacyGroupSamples[idx] = legacyNs
            tailGroupSamples[idx] = tailNs
        }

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

        val legacyGroupMedianNs = legacyGroupSamples.sorted()[samples / 2]
        val tailGroupMedianNs = tailGroupSamples.sorted()[samples / 2]
        println(
            "ChatTailScanDelta microbenchmark (median of $samples): " +
                "local1000 legacy=${legacyLocalSamples.sorted()[samples / 2] / 1_000}us " +
                "tail=${tailLocalSamples.sorted()[samples / 2] / 1_000}us; " +
                "group4000 legacy=${legacyGroupMedianNs / 1_000}us tail=${tailGroupMedianNs / 1_000}us",
        )
        assertTrue(
            "Expected tail scan to outperform legacy full scan on 4,000 group messages " +
                "(legacy=${legacyGroupMedianNs}ns, tail=${tailGroupMedianNs}ns)",
            tailGroupMedianNs < legacyGroupMedianNs,
        )
    }
}
