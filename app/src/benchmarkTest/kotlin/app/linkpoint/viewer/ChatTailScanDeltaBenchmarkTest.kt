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

    private fun measureLocalPass(legacy: Boolean): Long {
        val entries = ArrayList<ChatEntry>(1_000)
        var sum = 0L
        var lastId = -1L
        val startNs = System.nanoTime()
        for (seq in 1L..1_000L) {
            val _ = entries.add(chatEntry(seq))
            if (legacy) {
                val live = entries.filterNot { it.isHistorical }
                val fresh = live.filter { it.id > lastId }
                live.maxOfOrNull { it.id }?.let { lastId = maxOf(lastId, it) }
                for (entry in fresh) {
                    sum += entry.id
                }
            } else {
                lastId = entries.forEachNewLiveChatEntry(lastId) { entry -> sum += entry.id }
            }
        }
        val elapsedNs = System.nanoTime() - startNs
        assertEquals(500_500L, sum)
        assertEquals(1_000L, lastId)
        return elapsedNs
    }

    private fun measureGroupPass(legacy: Boolean): Long {
        val groupIds = List(16) { idx -> UUID(10L, idx.toLong() + 1L) }
        val buckets = groupIds.associateWith { ArrayList<GroupChatEntry>(250) }
        val lastIds = HashMap<UUID, Long>()
        var sum = 0L
        var seq = 1L
        val startNs = System.nanoTime()
        repeat(250) {
            for (target in groupIds) {
                val _ = buckets.getValue(target).add(groupEntry(seq++, target))
                for ((gid, list) in buckets) {
                    val prev = lastIds[gid] ?: -1L
                    if (legacy) {
                        val live = list.filterNot { it.isHistorical }
                        if (live.isEmpty()) continue
                        val fresh = live.filter { it.id > prev }
                        lastIds[gid] = maxOf(prev, live.maxOf { it.id })
                        for (entry in fresh) {
                            sum += entry.id
                        }
                    } else {
                        if (list.latestLiveGroupChatId() == null) continue
                        lastIds[gid] = list.forEachNewLiveGroupChatEntry(prev) { entry -> sum += entry.id }
                    }
                }
            }
        }
        val elapsedNs = System.nanoTime() - startNs
        assertEquals(8_002_000L, sum)
        for ((index, gid) in groupIds.withIndex()) {
            assertEquals(3_985L + index, lastIds.getValue(gid))
        }
        return elapsedNs
    }

    @Test
    fun microbenchmarkBeforeVsAfterLocal1000AndGroup4000() {
        // Isolate optimized-path samples before legacy allocation-heavy phases.
        // Recreate the full retained history and watermark state for every pass.
        repeat(10) {
            val _ = measureLocalPass(legacy = false)
            val _ = measureGroupPass(legacy = false)
        }
        val sampleCount = 30
        val localTail = LongArray(sampleCount) { measureLocalPass(legacy = false) }
        val groupTail = LongArray(sampleCount) { measureGroupPass(legacy = false) }
        repeat(5) {
            val _ = measureLocalPass(legacy = true)
            val _ = measureGroupPass(legacy = true)
        }
        val localLegacy = LongArray(sampleCount) { measureLocalPass(legacy = true) }
        val groupLegacy = LongArray(sampleCount) { measureGroupPass(legacy = true) }

        // Preserve the four named main distributions while isolating optimized samples
        // from the allocation-heavy reference phases.
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "local1000_legacy",
            samplesNanos = localLegacy,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "local1000_tail",
            samplesNanos = localTail,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "group4000_legacy",
            samplesNanos = groupLegacy,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatTailScanDeltaBenchmarkTest",
            metric = "group4000_tail",
            samplesNanos = groupTail,
            unit = "ms",
        )

        fun medianNanos(values: LongArray): Double {
            val sorted = values.sortedArray()
            val middle = sorted.size / 2
            return (sorted[middle - 1].toDouble() + sorted[middle].toDouble()) / 2.0
        }

        val legacyLocalMedianNs = medianNanos(localLegacy)
        val tailLocalMedianNs = medianNanos(localTail)
        val legacyGroupMedianNs = medianNanos(groupLegacy)
        val tailGroupMedianNs = medianNanos(groupTail)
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
