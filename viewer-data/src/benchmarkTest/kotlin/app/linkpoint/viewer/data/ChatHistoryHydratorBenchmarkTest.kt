package app.linkpoint.viewer.data

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.ServerDmMessage
import app.linkpoint.core.net.TimeUuidKey
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Deterministic JVM benchmark for [ChatHistoryHydrator.hydrate] (including server DM merge and
 * live-entry deduplication) and [ChatHistoryHydrator.resolveNavigationTarget].
 */
class ChatHistoryHydratorBenchmarkTest {

    @Test
    fun benchmarkHydrateAndResolveNavigationTargets() {
        val selfId = UUID(0x1000_0000L, 1L)
        val imPeerCount = 10
        val groupCount = 4
        val messagesPerThread = 40
        val localMessageCount = 160

        val peerIds = Array(imPeerCount) { idx -> UUID(0x2000_0000L, (idx + 1).toLong()) }
        val groupIds = Array(groupCount) { idx -> UUID(0x3000_0000L, (idx + 1).toLong()) }

        val knownNames = HashMap<UUID, String>(imPeerCount)
        val friends = ArrayList<Friend>(imPeerCount)
        for (i in 0 until imPeerCount) {
            val peerId = peerIds[i]
            val name = "Peer Resident $i"
            if (i % 2 == 0) {
                knownNames[peerId] = name
            }
            val _ = friends.add(
                Friend(
                    id = peerId,
                    name = name,
                    online = i % 3 == 0,
                    rightsGiven = 1,
                    rightsHas = 1,
                ),
            )
        }

        val groups = ArrayList<GroupInfo>(groupCount)
        for (g in 0 until groupCount) {
            val _ = groups.add(
                GroupInfo(
                    id = groupIds[g],
                    name = "Builders Guild $g",
                    acceptNotices = true,
                ),
            )
        }

        val recordsByChannel = LinkedHashMap<String, List<ChatLogRecord>>()
        val allRecordsForNav = ArrayList<ChatLogRecord>(localMessageCount + imPeerCount * 4 + groupCount * 4)
        var baseTs = 1_700_000_000_000L

        val localRecords = ArrayList<ChatLogRecord>(localMessageCount)
        for (i in 0 until localMessageCount) {
            baseTs += 500L
            val rec = ChatLogRecord(
                timestampMs = baseTs,
                channelKey = ChatLogStore.CHANNEL_LOCAL,
                channelLabel = "Local",
                senderName = if (i % 4 == 0) "Self Resident" else "Nearby ${i % 12}",
                message = "Local transcript message #$i discussing terrain and mesh builds",
                outgoing = i % 4 == 0,
            )
            val _ = localRecords.add(rec)
            if (i < 40) {
                val _ = allRecordsForNav.add(rec)
            }
        }
        recordsByChannel[ChatLogStore.CHANNEL_LOCAL] = localRecords

        val serverDmByPeer = LinkedHashMap<UUID, List<ServerDmMessage>>(imPeerCount)
        val liveEntries = ArrayList<ChatEntry>(imPeerCount * 4)
        var liveId = 1L

        for (p in 0 until imPeerCount) {
            val peerId = peerIds[p]
            val sessionUuid = Messages.imSessionId(selfId, peerId)
            val channelKey = "im_$sessionUuid"
            val channelLabel = "IM · Peer Resident $p"
            val imRecords = ArrayList<ChatLogRecord>(messagesPerThread)
            val serverMsgs = ArrayList<ServerDmMessage>(messagesPerThread / 2)

            for (m in 0 until messagesPerThread) {
                baseTs += 1_000L
                val outgoing = m % 2 == 0
                val text = "Direct message $m in thread $p about region meeting"
                val rec = ChatLogRecord(
                    timestampMs = baseTs,
                    channelKey = channelKey,
                    channelLabel = channelLabel,
                    senderName = if (outgoing) "Self Resident" else "Peer Resident $p",
                    message = text,
                    outgoing = outgoing,
                )
                val _ = imRecords.add(rec)
                if (m < 8) {
                    val _ = allRecordsForNav.add(rec)
                }

                // Overlap second half of messages with server DM history to exercise deduplication.
                if (m >= messagesPerThread / 2) {
                    val tail = ByteArray(8) { idx -> ((p * 31 + m + idx) and 0xFF).toByte() }
                    val _ = serverMsgs.add(
                        ServerDmMessage(
                            conversationId = sessionUuid.toString(),
                            msgId = "srv_${p}_$m",
                            fromId = if (outgoing) selfId else peerId,
                            fromName = if (outgoing) "Self Resident" else "Peer Resident $p",
                            message = text,
                            dialog = 0,
                            createdAtIso = "2026-01-01T00:00:00Z",
                            timestampMs = baseTs,
                            key = TimeUuidKey(ticks = baseTs * 10_000L, tail = tail),
                        ),
                    )
                }

                // Last 4 messages also present as live entries to exercise live deduplication.
                if (m >= messagesPerThread - 4) {
                    val _ = liveEntries.add(
                        ChatEntry(
                            id = liveId++,
                            kind = ChatKind.IM,
                            fromId = peerId,
                            fromName = if (outgoing) "Self Resident" else "Peer Resident $p",
                            text = text,
                            chatType = 1,
                            sessionId = sessionUuid,
                            outgoing = outgoing,
                            timestampMs = baseTs,
                            peerName = "Peer Resident $p",
                        ),
                    )
                }
            }
            recordsByChannel[channelKey] = imRecords
            serverDmByPeer[peerId] = serverMsgs
        }

        for (g in 0 until groupCount) {
            val groupId = groupIds[g]
            val channelKey = "group_$groupId"
            val channelLabel = "Group · Builders Guild $g"
            val groupRecords = ArrayList<ChatLogRecord>(messagesPerThread)
            for (m in 0 until messagesPerThread) {
                baseTs += 750L
                val rec = ChatLogRecord(
                    timestampMs = baseTs,
                    channelKey = channelKey,
                    channelLabel = channelLabel,
                    senderName = "Member ${m % 10}",
                    message = "Group chat update $m for guild $g",
                    outgoing = m % 6 == 0,
                )
                val _ = groupRecords.add(rec)
                if (m < 8) {
                    val _ = allRecordsForNav.add(rec)
                }
            }
            recordsByChannel[channelKey] = groupRecords
        }

        val warmupIterations = 12
        val sampleCount = 35
        var sink = 0L

        repeat(warmupIterations) {
            val hydrated = ChatHistoryHydrator.hydrate(
                recordsByChannel = recordsByChannel,
                selfId = selfId,
                knownNames = knownNames,
                friends = friends,
                serverDmByPeer = serverDmByPeer,
                liveEntries = liveEntries,
            )
            sink += hydrated.chatEntries.size + hydrated.groupEntries.size
            for (rec in allRecordsForNav) {
                val target = ChatHistoryHydrator.resolveNavigationTarget(
                    record = rec,
                    selfId = selfId,
                    knownNames = knownNames,
                    friends = friends,
                    groups = groups,
                )
                if (target != null) sink++
            }
        }

        val hydrateBatch = 4
        val hydrateSamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until hydrateBatch) {
                val hydrated = ChatHistoryHydrator.hydrate(
                    recordsByChannel = recordsByChannel,
                    selfId = selfId,
                    knownNames = knownNames,
                    friends = friends,
                    serverDmByPeer = serverDmByPeer,
                    liveEntries = liveEntries,
                )
                localSink += hydrated.chatEntries.size.toLong() + hydrated.groupEntries.size.toLong()
            }
            hydrateSamples[s] = (System.nanoTime() - start) / hydrateBatch
            sink = sink xor localSink
        }

        val navBatch = 10
        val navSamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until navBatch) {
                for (rec in allRecordsForNav) {
                    val target = ChatHistoryHydrator.resolveNavigationTarget(
                        record = rec,
                        selfId = selfId,
                        knownNames = knownNames,
                        friends = friends,
                        groups = groups,
                    )
                    if (target != null) localSink++
                }
            }
            navSamples[s] = (System.nanoTime() - start) / navBatch
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = "ChatHistoryHydratorBenchmarkTest",
            metric = "hydrate_local_10_im_4_group_with_server_dedup",
            samplesNanos = hydrateSamples,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "ChatHistoryHydratorBenchmarkTest",
            metric = "resolve_navigation_targets_152_records",
            samplesNanos = navSamples,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
    }
}
