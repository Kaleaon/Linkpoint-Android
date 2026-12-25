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
        localFixture: Array<ChatEntry>,
        blackhole: BenchmarkBlackhole,
    ): Triple<Long, Long, Long> {
        val localEntries = ArrayList<ChatEntry>(localFixture.size)
        var legacyLocalSum = 0L
        var legacyLocalLastId = -1L
        val legacyLocalStartNs = System.nanoTime()
        for (i in localFixture.indices) {
            val _ = localEntries.add(localFixture[i])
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
        localFixture: Array<ChatEntry>,
        blackhole: BenchmarkBlackhole,
    ): Triple<Long, Long, Long> {
        val tailLocalEntries = ArrayList<ChatEntry>(localFixture.size)
        var tailLocalSum = 0L
        var tailLocalLastId = -1L
        val tailLocalStartNs = System.nanoTime()
        for (i in localFixture.indices) {
            val _ = tailLocalEntries.add(localFixture[i])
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
        groupFixture: Array<Array<GroupChatEntry>>,
        blackhole: BenchmarkBlackhole,
    ): Pair<Long, Long> {
        val legacyBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(groupFixture.size) }
        val legacyGroupLast = HashMap<UUID, Long>(groupIds.size * 2)
        var legacyGroupSum = 0L
        val legacyGroupStartNs = System.nanoTime()
        for (round in groupFixture.indices) {
            val roundEntries = groupFixture[round]
            for (g in groupIds.indices) {
                val target = groupIds[g]
                val _ = legacyBuckets.getValue(target).add(roundEntries[g])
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
        blackhole.consume(legacyGroupSum)
        return (System.nanoTime() - legacyGroupStartNs) to legacyGroupSum
    }

    private fun tailGroupRun(
        groupIds: List<UUID>,
        groupFixture: Array<Array<GroupChatEntry>>,
        blackhole: BenchmarkBlackhole,
    ): Pair<Long, Long> {
        val tailBuckets = groupIds.associateWith { ArrayList<GroupChatEntry>(groupFixture.size) }
        val tailGroupLast = HashMap<UUID, Long>(groupIds.size * 2)
        var tailGroupSum = 0L
        val tailGroupStartNs = System.nanoTime()
        for (round in groupFixture.indices) {
            val roundEntries = groupFixture[round]
            for (g in groupIds.indices) {
                val target = groupIds[g]
                val _ = tailBuckets.getValue(target).add(roundEntries[g])
                for ((gid, list) in tailBuckets) {
                    if (list.latestLiveGroupChatId() == null) continue
                    val prev = tailGroupLast[gid] ?: -1L
                    tailGroupLast[gid] = list.forEachNewLiveGroupChatEntry(prev) { entry ->
                        tailGroupSum += entry.id
                    }
                }
            }
        }
        blackhole.consume(tailGroupSum)
        return (System.nanoTime() - tailGroupStartNs) to tailGroupSum
    }

    @Test
    fun microbenchmarkBeforeVsAfterLocal1000AndGroup4000() {
        val localFixture = Array(1_000) { idx -> chatEntry(idx.toLong() + 1L) }
        val groupIds = List(16) { idx -> UUID(10L, idx.toLong() + 1L) }
        val groupFixture = Array(250) { round ->
            Array(groupIds.size) { g ->
                val seq = (round * groupIds.size + g + 1).toLong()
                groupEntry(seq, groupIds[g])
            }
        }

        // Warm up both local and group scan paths before collecting timed samples.
        val warmupBlackhole = BenchmarkBlackhole()
        repeat(8) {
            val (_, legacyLocalWarmSum, _) = legacyLocalRun(localFixture, warmupBlackhole)
            val (_, tailLocalWarmSum, _) = tailLocalRun(localFixture, warmupBlackhole)
            assertEquals(legacyLocalWarmSum, tailLocalWarmSum)
            val (_, legacyGroupWarmSum) = legacyGroupRun(groupIds, groupFixture, warmupBlackhole)
            val (_, tailGroupWarmSum) = tailGroupRun(groupIds, groupFixture, warmupBlackhole)
            assertEquals(legacyGroupWarmSum, tailGroupWarmSum)
        }
        assertTrue(warmupBlackhole.consumedCount > 0L)

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        val samples = 30
        val legacyLocalSamples = LongArray(samples)
        val tailLocalSamples = LongArray(samples)
        repeat(samples) { idx ->
            val (legacyNs, legacySum, _) = legacyLocalRun(localFixture, blackhole)
            val (tailNs, tailSum, tailLastId) = tailLocalRun(localFixture, blackhole)
            assertEquals(legacySum, tailSum)
            assertEquals(1_000L, tailLastId)
            legacyLocalSamples[idx] = legacyNs
            tailLocalSamples[idx] = tailNs
        }

        val legacyGroupSamples = LongArray(samples)
        val tailGroupSamples = LongArray(samples)
        repeat(samples) { idx ->
            val (legacyNs, legacySum) = legacyGroupRun(groupIds, groupFixture, blackhole)
            val (tailNs, tailSum) = tailGroupRun(groupIds, groupFixture, blackhole)
            assertEquals(legacySum, tailSum)
            legacyGroupSamples[idx] = legacyNs
            tailGroupSamples[idx] = tailNs
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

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
