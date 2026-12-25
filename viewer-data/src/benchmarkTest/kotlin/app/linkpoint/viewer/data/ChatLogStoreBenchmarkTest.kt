package app.linkpoint.viewer.data

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

/**
 * Deterministic JVM benchmark for [ChatLogStore] covering transcript appends with rolling
 * segments, windowed UI queries (unfiltered and filtered), and per-channel hydration tail reads.
 */
class ChatLogStoreBenchmarkTest {

    @Test
    fun benchmarkTranscriptAppendsAndWindowedQueries() {
        val tempDir = Files.createTempDirectory("chat-log-store-bench").toFile()
        try {
            val accountKey = "grid_main/resident_bench"
            val store = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 4L * 1024L * 1024L,
                maxSegmentBytes = 32L * 1024L,
                maxGlobalLogBytes = 8L * 1024L * 1024L,
            )

            val imChannels = Array(6) { idx -> "im_${UUID(0x1100L, (idx + 1).toLong())}" }
            val groupChannels = Array(4) { idx -> "group_${UUID(0x2200L, (idx + 1).toLong())}" }
            val sampleMessages = arrayOf(
                "Heading over to the sandbox plaza for the mesh build review",
                "Anyone have the landmark for the new PBR gallery region?",
                "Testing the new terrain lighting and water reflections right now",
                "Teleporting to the group meeting in two minutes",
                "Check out the texture atlas update on the main pavilion",
                "Sound and voice spatialization feel super crisp today",
            )

            // Seed multi-segment transcript history (~1,200 lines across ~4 rolling segments).
            val seedCount = 1_200
            var timestamp = 1_700_000_000_000L
            for (i in 0 until seedCount) {
                timestamp += 1_000L
                val (channelKey, channelLabel) = when (i % 10) {
                    0, 1, 2, 3 -> ChatLogStore.CHANNEL_LOCAL to "Local"

                    4, 5, 6 -> {
                        val idx = i % imChannels.size
                        imChannels[idx] to "IM · Peer $idx"
                    }

                    else -> {
                        val idx = i % groupChannels.size
                        groupChannels[idx] to "Group · Builders $idx"
                    }
                }
                store.append(
                    accountKey = accountKey,
                    record = ChatLogRecord(
                        timestampMs = timestamp,
                        channelKey = channelKey,
                        channelLabel = channelLabel,
                        senderName = "Resident ${i % 16}",
                        message = "${sampleMessages[i % sampleMessages.size]} #$i",
                        outgoing = i % 5 == 0,
                    ),
                )
            }

            val warmupIterations = 8
            val sampleCount = 35
            var sink = 0L

            // Warmup & benchmark windowed queries (unfiltered + filtered search).
            repeat(warmupIterations) {
                val w1 = store.loadWindow(accountKey = accountKey, limit = 100)
                val w2 = store.loadWindow(accountKey = accountKey, query = "landmark", limit = 50)
                val recent = store.loadRecentByChannel(accountKey = accountKey, maxPerChannel = 40, maxThreads = 10)
                sink += w1.records.size + w2.records.size + recent.size
            }

            val windowUnfilteredSamples = LongArray(sampleCount)
            val windowBatch = 4
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var localSink = 0L
                for (b in 0 until windowBatch) {
                    val window = store.loadWindow(accountKey = accountKey, limit = 100)
                    localSink += window.records.size.toLong() + window.totalStoredCount.toLong()
                }
                windowUnfilteredSamples[s] = (System.nanoTime() - start) / windowBatch
                sink = sink xor localSink
            }

            val windowFilteredSamples = LongArray(sampleCount)
            val queries = arrayOf("landmark", "gallery", "terrain", "pavilion")
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var localSink = 0L
                for (b in 0 until windowBatch) {
                    val window = store.loadWindow(
                        accountKey = accountKey,
                        query = queries[(s + b) % queries.size],
                        limit = 50,
                    )
                    localSink += window.records.size.toLong() + window.totalMatchingCount.toLong()
                }
                windowFilteredSamples[s] = (System.nanoTime() - start) / windowBatch
                sink = sink xor localSink
            }

            val recentByChannelSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                val recent = store.loadRecentByChannel(
                    accountKey = accountKey,
                    maxPerChannel = 40,
                    maxThreads = 10,
                )
                recentByChannelSamples[s] = System.nanoTime() - start
                sink = sink xor recent.size.toLong()
            }

            // Benchmark append throughput in a dedicated account directory so segment growth is bounded.
            val appendAccountKey = "grid_main/resident_append_bench"
            val appendBatch = 25
            val appendSamples = LongArray(sampleCount)
            repeat(warmupIterations) { w ->
                timestamp += 1_000L
                store.append(
                    accountKey = appendAccountKey,
                    record = ChatLogRecord(
                        timestampMs = timestamp,
                        channelKey = ChatLogStore.CHANNEL_LOCAL,
                        channelLabel = "Local",
                        senderName = "Resident Warmup",
                        message = "Warmup line $w",
                        outgoing = false,
                    ),
                )
            }
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                for (b in 0 until appendBatch) {
                    timestamp += 1_000L
                    store.append(
                        accountKey = appendAccountKey,
                        record = ChatLogRecord(
                            timestampMs = timestamp,
                            channelKey = if (b % 2 == 0) ChatLogStore.CHANNEL_LOCAL else imChannels[b % imChannels.size],
                            channelLabel = if (b % 2 == 0) "Local" else "IM · Peer ${b % imChannels.size}",
                            senderName = "Resident ${b % 8}",
                            message = "${sampleMessages[b % sampleMessages.size]} sample=$s.$b",
                            outgoing = b % 3 == 0,
                        ),
                    )
                }
                appendSamples[s] = System.nanoTime() - start
                sink = sink xor store.appendCount.value
            }

            val blackhole = BenchmarkBlackhole()
            blackhole.consume(sink)
            val _ = blackhole.flush()
            assertTrue(blackhole.consumedCount > 0L)

            BenchmarkReporter.recordNanos(
                suite = "ChatLogStoreBenchmarkTest",
                metric = "append_25_records",
                samplesNanos = appendSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "ChatLogStoreBenchmarkTest",
                metric = "load_window_unfiltered_1200_records",
                samplesNanos = windowUnfilteredSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "ChatLogStoreBenchmarkTest",
                metric = "load_window_filtered_1200_records",
                samplesNanos = windowFilteredSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "ChatLogStoreBenchmarkTest",
                metric = "load_recent_by_channel_1200_records",
                samplesNanos = recentByChannelSamples,
                unit = "ms",
            )
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
