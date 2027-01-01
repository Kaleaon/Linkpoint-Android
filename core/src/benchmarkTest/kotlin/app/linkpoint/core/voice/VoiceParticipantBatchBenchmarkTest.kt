package app.linkpoint.core.voice

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Deterministic pure-JVM microbenchmark for participant batch updates and [VoiceController.activeSpeakerCount]
 * mirroring across [VoiceChannelSession] and [VoiceController].
 */
class VoiceParticipantBatchBenchmarkTest {
    private class BenchDataChannel : VoiceDataChannel {
        override var listener: VoiceDataChannelListener? = null
        override var isOpen: Boolean = false
        override fun send(text: String): Boolean = isOpen
        override fun close() {
            isOpen = false
        }
        fun open() {
            isOpen = true
            listener?.onOpen()
        }
        fun deliver(text: String) {
            listener?.onMessage(text)
        }
    }

    private class BenchPeerConnection : VoicePeerConnection {
        override var listener: VoicePeerListener? = null
        val channel = BenchDataChannel()
        override fun createDataChannel(label: String): VoiceDataChannel = channel
        override fun addMicrophoneTrack(): Boolean = true
        override suspend fun createOffer(iceRestart: Boolean): String = OFFER_SDP
        override suspend fun setLocalDescription(sdp: String) = Unit
        override fun updateIceServers(iceServers: List<IceServerConfig>) = Unit
        override suspend fun setRemoteDescription(sdp: String) = Unit
        override fun setMicrophoneEnabled(enabled: Boolean) = Unit
        override fun resumeAudioFocus(): Boolean = true
        override fun close() = Unit
    }

    private class BenchEngine : VoiceEngine {
        var lastPeer: BenchPeerConnection? = null
        override fun createPeerConnection(iceServers: List<IceServerConfig>): VoicePeerConnection = BenchPeerConnection().also { lastPeer = it }
    }

    @Test
    fun benchmarkParticipantBatchUpdatesAndActiveSpeakerCount() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val parcelReply = mapOf(
                "parcel_local_id" to 42,
                "region_name" to "Bench Region",
                "voice_credentials" to mapOf(
                    "channel_uri" to "sip:bench-spatial",
                    "channel_credentials" to "bench-cred",
                    "voice_server_type" to "webrtc",
                ),
            )
            val answerReply = mapOf(
                "viewer_session" to "vs-bench",
                "jsep" to mapOf("type" to "answer", "sdp" to ANSWER_SDP),
                "ice_servers" to listOf(mapOf("urls" to listOf("stun:bench.example:3478"))),
            )
            val parcelBytes = Llsd.toXml(parcelReply).toByteArray()
            val answerBytes = Llsd.toXml(answerReply).toByteArray()
            val emptyBytes = Llsd.toXml(emptyMap<String, Any>()).toByteArray()

            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "https://sim/parcelvoice" -> HttpResponse(200, parcelBytes)
                    "https://sim/provision" -> HttpResponse(200, answerBytes)
                    "https://sim/signaling" -> HttpResponse(200, emptyBytes)
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val caps = mapOf(
                "ProvisionVoiceAccountRequest" to "https://sim/provision",
                "ParcelVoiceInfoRequest" to "https://sim/parcelvoice",
                "VoiceSignalingRequest" to "https://sim/signaling",
            )
            val engine = BenchEngine()
            val controller = VoiceController(http, scope) { caps }.also { it.engine = engine }
            controller.joinLocal()
            val peer = requireNotNull(engine.lastPeer) { "Expected BenchPeerConnection after joinLocal" }
            peer.channel.open()

            val peerCount = 24
            val peerIds = Array(peerCount) { idx -> UUID(0x7000L, (idx + 1).toLong()) }
            val joinFrame = buildString {
                append('{')
                for (i in 0 until peerCount) {
                    if (i > 0) append(',')
                    append('"').append(peerIds[i]).append("\":{\"j\":{\"p\":true}}")
                }
                append('}')
            }
            peer.channel.deliver(joinFrame)
            assertEquals("Expected all 24 peers joined", peerCount, controller.participants.value.size)

            // Pre-build 8 deterministic 24-peer level/speaking + mute/gain batch frames.
            val batchFrames = Array(8) { phase ->
                buildString {
                    append('{')
                    for (i in 0 until peerCount) {
                        if (i > 0) append(',')
                        val speaking = ((i + phase) and 3) == 0
                        val power = if (speaking) 80 else 0
                        append('"').append(peerIds[i]).append("\":{\"p\":").append(power)
                            .append(",\"V\":").append(speaking).append('}')
                    }
                    append(",\"m\":{\"").append(peerIds[phase % peerCount]).append("\":").append((phase and 1) == 0).append('}')
                    append(",\"ug\":{\"").append(peerIds[(phase + 1) % peerCount]).append("\":").append(180 + phase * 5).append('}')
                    append('}')
                }
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            fun runParticipantBatches(iterations: Int): Long {
                var acc = 0L
                for (i in 0 until iterations) {
                    peer.channel.deliver(batchFrames[i and 7])
                    acc += controller.activeSpeakerCount.value.toLong() + controller.participants.value.size.toLong()
                }
                return acc
            }

            // Sanity check activeSpeakerCount updates synchronously on batch delivery.
            peer.channel.deliver(batchFrames[0])
            assertEquals("Expected 6 active speakers in 24-peer batch", 6, controller.activeSpeakerCount.value)

            // Warmup JIT
            repeat(12) {
                blackhole.consume(runParticipantBatches(iterations = 24))
            }

            val samples = 35
            val batchSamplesNs = LongArray(samples)
            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val acc = runParticipantBatches(iterations = 100)
                batchSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(acc)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples.toLong())
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordNanos(
                suite = "VoiceParticipantBatchBenchmarkTest",
                metric = "participant_batch_update_24_peers_100_batches",
                samplesNanos = batchSamplesNs,
            )
            controller.leave()
        } finally {
            scope.cancel()
        }
    }

    private companion object {
        const val OFFER_SDP =
            "v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\n"
        const val ANSWER_SDP =
            "v=0\r\no=- 2 1 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\n"
    }
}
