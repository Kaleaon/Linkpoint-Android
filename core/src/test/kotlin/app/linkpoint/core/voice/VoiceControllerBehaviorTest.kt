package app.linkpoint.core.voice

import app.linkpoint.core.FakeHttp
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Behavioral unit tests for [VoiceController]:
 * - Hold-to-Talk & Toggle Push-to-Talk transitions
 * - Moderator self-mute resetting active PTT state without auto-unmuting on moderator lift
 * - Per-speaker volume persistence across mixer reopen & participant rejoin
 * - Multiagent call preservation across region crossings and switching back to spatial voice
 */
class VoiceControllerBehaviorTest {

    private class FakeDataChannel : VoiceDataChannel {
        override var listener: VoiceDataChannelListener? = null
        override var isOpen: Boolean = false
        val sent = CopyOnWriteArrayList<String>()
        override fun send(text: String): Boolean {
            if (!isOpen) return false
            sent += text
            return true
        }
        override fun close() {
            isOpen = false
        }
        fun open() {
            isOpen = true
            listener?.onOpen()
        }
        fun incoming(text: String) = listener?.onMessage(text)
    }

    private class FakePeer : VoicePeerConnection {
        override var listener: VoicePeerListener? = null
        val channel = FakeDataChannel()

        @Volatile var micEnabled: Boolean? = null

        @Volatile var focusSuspended: Boolean = false

        @Volatile var reacquireSucceeds: Boolean = true
        var closed = false
        override fun createDataChannel(label: String): VoiceDataChannel = channel
        override fun addMicrophoneTrack(): Boolean = true
        override suspend fun createOffer(iceRestart: Boolean): String = OFFER_SDP
        override suspend fun setLocalDescription(sdp: String) = Unit
        override fun updateIceServers(iceServers: List<IceServerConfig>) = Unit
        override suspend fun setRemoteDescription(sdp: String) = Unit
        override fun setMicrophoneEnabled(enabled: Boolean) {
            if (enabled && focusSuspended) {
                if (reacquireSucceeds) {
                    focusSuspended = false
                    listener?.onAudioFocusSuspendedChanged(false)
                    micEnabled = true
                } else {
                    micEnabled = false
                    listener?.onAudioFocusSuspendedChanged(true)
                }
                return
            }
            micEnabled = enabled
        }
        fun simulateFocusSuspended(suspended: Boolean) {
            focusSuspended = suspended
            if (suspended) {
                micEnabled = false
            }
            listener?.onAudioFocusSuspendedChanged(suspended)
        }
        override fun close() {
            closed = true
        }
    }

    private class FakeEngine : VoiceEngine {
        val peers = CopyOnWriteArrayList<FakePeer>()
        override fun createPeerConnection(iceServers: List<IceServerConfig>): VoicePeerConnection {
            val peer = FakePeer()
            peers += peer
            return peer
        }
    }

    private val caps = mapOf(
        "ProvisionVoiceAccountRequest" to "https://sim/provision",
        "ParcelVoiceInfoRequest" to "https://sim/parcelvoice",
        "VoiceSignalingRequest" to "https://sim/signaling",
    )

    private val parcelReply = mapOf(
        "parcel_local_id" to 42,
        "region_name" to "Test Region",
        "voice_credentials" to mapOf(
            "channel_uri" to "sip:spatial-channel",
            "channel_credentials" to "spatial-cred",
            "voice_server_type" to "webrtc",
        ),
    )

    private val answerReply = mapOf(
        "viewer_session" to "vs-123",
        "jsep" to mapOf("type" to "answer", "sdp" to ANSWER_SDP),
        "ice_servers" to listOf(mapOf("urls" to listOf("stun:server.example:3478"))),
    )

    private fun fakeHttp(provisionBodies: CopyOnWriteArrayList<String> = CopyOnWriteArrayList()) = FakeHttp { url, body ->
        when {
            url == "https://sim/parcelvoice" -> HttpResponse(200, Llsd.toXml(parcelReply).toByteArray())

            url == "https://sim/provision" && body.contains("logout") -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())

            url == "https://sim/provision" -> {
                provisionBodies += body
                HttpResponse(200, Llsd.toXml(answerReply).toByteArray())
            }

            url == "https://sim/signaling" -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun newScope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun waitUntil(timeoutMs: Long = 1_500L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            delay(10)
        }
        assertTrue("Condition was not met within ${timeoutMs}ms", predicate())
    }

    @Test
    fun holdToTalkAndTogglePttTransitionsControlMicrophone() = runBlocking {
        val sc = newScope()
        try {
            val engine = FakeEngine()
            val controller = VoiceController(fakeHttp(), sc) { caps }.also { it.engine = engine }
            controller.joinLocal()
            val peer = engine.peers.last()

            // Enable Hold-to-Talk: microphone starts muted.
            controller.setPttEnabled(true)
            controller.setPttToggleMode(false)
            assertTrue(controller.pttEnabled.value)
            assertFalse(controller.pttToggleMode.value)
            assertFalse(controller.pttActive.value)
            assertTrue(controller.microphoneMuted.value)
            assertEquals(false, peer.micEnabled)

            // Press and hold opens microphone.
            controller.setUserPttState(true)
            assertTrue(controller.pttActive.value)
            assertFalse(controller.microphoneMuted.value)
            assertEquals(true, peer.micEnabled)

            // Release mutes microphone.
            controller.setUserPttState(false)
            assertFalse(controller.pttActive.value)
            assertTrue(controller.microphoneMuted.value)
            assertEquals(false, peer.micEnabled)

            // Toggle mode alternates open and muted on tap.
            controller.setPttToggleMode(true)
            controller.toggleUserPttState()
            assertTrue(controller.pttActive.value)
            assertFalse(controller.microphoneMuted.value)
            assertEquals(true, peer.micEnabled)

            controller.toggleUserPttState()
            assertFalse(controller.pttActive.value)
            assertTrue(controller.microphoneMuted.value)
            assertEquals(false, peer.micEnabled)

            // Switching back from Toggle to Hold releases latched transmission.
            controller.toggleUserPttState()
            assertTrue(controller.pttActive.value)
            controller.setPttToggleMode(false)
            assertFalse(controller.pttActive.value)
            assertTrue(controller.microphoneMuted.value)
            assertEquals(false, peer.micEnabled)
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun moderatorSelfMuteResetsPttAndDoesNotAutoUnmuteWhenLifted() = runBlocking {
        val sc = newScope()
        try {
            val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")
            val engine = FakeEngine()
            val controller = VoiceController(fakeHttp(), sc) { caps }.also {
                it.engine = engine
                it.localAgentId = selfId
            }
            controller.setPttEnabled(true)
            controller.setPttToggleMode(true)
            controller.joinLocal()
            val peer = engine.peers.last()
            peer.channel.open()

            // Self joins and begins transmitting via Toggle PTT.
            peer.channel.incoming("""{"$selfId":{"j":{"p":true}}}""")
            waitUntil { selfId in controller.participants.value }
            controller.toggleUserPttState()
            assertTrue(controller.pttActive.value)
            assertFalse(controller.microphoneMuted.value)
            assertEquals(true, peer.micEnabled)

            // Moderator mutes local user on spatial channel -> cuts mic & resets PTT to false.
            peer.channel.incoming("""{"m":{"$selfId":true}}""")
            waitUntil { !controller.pttActive.value && controller.microphoneMuted.value }
            assertFalse(controller.pttActive.value)
            assertTrue(controller.microphoneMuted.value)
            assertEquals(false, peer.micEnabled)

            // Moderator lifts mute -> mic MUST stay muted until resident engages PTT again.
            peer.channel.incoming("""{"m":{"$selfId":false}}""")
            waitUntil { controller.participants.value[selfId]?.muted == false }
            assertFalse(controller.pttActive.value)
            assertTrue(controller.microphoneMuted.value)
            assertEquals(false, peer.micEnabled)

            // Resident engages PTT again -> mic opens.
            controller.toggleUserPttState()
            assertTrue(controller.pttActive.value)
            assertFalse(controller.microphoneMuted.value)
            assertEquals(true, peer.micEnabled)
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun peerVolumePersistsInitializesFromGainAndReappliesOnRejoin() = runBlocking {
        val sc = newScope()
        try {
            val speakerA = UUID.fromString("22222222-2222-2222-2222-222222222222")
            val speakerB = UUID.fromString("33333333-3333-3333-3333-333333333333")
            val engine = FakeEngine()
            val controller = VoiceController(fakeHttp(), sc) { caps }.also { it.engine = engine }
            controller.joinLocal()
            val peer = engine.peers.last()
            peer.channel.open()

            // Default volume when no override and no server gain.
            assertEquals(0.5f, controller.peerVolumeFor(VoiceParticipant(speakerA)), 0.001f)

            // Server-reported gain normalized against SlData.SET_GAIN_SCALE (220).
            assertEquals(0.5f, controller.peerVolumeFor(VoiceParticipant(speakerB, gain = 110)), 0.001f)
            assertEquals(1.0f, controller.peerVolumeFor(VoiceParticipant(speakerB, gain = 220)), 0.001f)

            // User adjusts speakerA volume to 75%; value persists across mixer queries.
            controller.setPeerVolume(speakerA, 0.75f)
            assertEquals(0.75f, controller.peerVolumeFor(VoiceParticipant(speakerA)), 0.001f)
            assertEquals(0.75f, controller.peerVolumes.value[speakerA]!!, 0.001f)

            // When speakerA joins (or leaves and rejoins), saved volume is automatically re-applied.
            peer.channel.sent.clear()
            peer.channel.incoming("""{"$speakerA":{"j":{"p":true}}}""")
            waitUntil { peer.channel.sent.any { it == SlData.gainFrame(speakerA, 0.75f, initialJoin = true) } }

            // SpeakerA leaves and rejoins -> saved volume is re-applied again.
            peer.channel.incoming("""{"$speakerA":{"l":true}}""")
            waitUntil { speakerA !in controller.participants.value }
            peer.channel.sent.clear()
            peer.channel.incoming("""{"$speakerA":{"j":{"p":true}}}""")
            waitUntil { peer.channel.sent.any { it == SlData.gainFrame(speakerA, 0.75f, initialJoin = true) } }
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun multiagentCallPreservedAcrossRegionCrossingAndSwitchesCleanlyToSpatial() = runBlocking {
        val sc = newScope()
        try {
            val provisionBodies = CopyOnWriteArrayList<String>()
            val engine = FakeEngine()
            val controller = VoiceController(fakeHttp(provisionBodies), sc) { caps }.also { it.engine = engine }

            controller.joinMultiagent("sip:group-call", "group-cred")
            assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
            assertFalse(controller.isSpatialChannel.value)
            assertTrue(provisionBodies.last().contains("multiagent"))
            assertTrue(provisionBodies.last().contains("sip:group-call"))

            // Crossing into a new region preserves the active multiagent call.
            val callPeer = engine.peers.last()
            controller.onRegionEntered(
                seedUrl = "https://new-sim/seed",
                prefetchedFeatures = mapOf("VoiceServerType" to "webrtc"),
                seedAlreadyFetched = true,
            )
            assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
            assertFalse(controller.isSpatialChannel.value)
            assertFalse(callPeer.closed)

            // Switching back to Nearby Spatial leaves the multiagent call and joins local.
            controller.joinLocal()
            assertTrue(callPeer.closed)
            assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
            assertTrue(controller.isSpatialChannel.value)
            assertTrue(provisionBodies.last().contains("local"))
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun externalFocusLossSyncsMuteAndAllowsOneTapAndPttRecovery() = runBlocking {
        val sc = newScope()
        try {
            val engine = FakeEngine()
            val controller = VoiceController(fakeHttp(), sc) { caps }.also { it.engine = engine }
            controller.joinLocal()
            val peer = engine.peers.last()

            // Initially unmuted in open-mic mode.
            assertFalse(controller.microphoneMuted.value)
            assertFalse(controller.audioFocusSuspended.value)
            assertEquals(true, peer.micEnabled)

            // External AUDIOFOCUS_LOSS suspends mic -> UI mute state reflects suspended mic.
            peer.simulateFocusSuspended(true)
            waitUntil { controller.audioFocusSuspended.value && controller.microphoneMuted.value }
            assertTrue(controller.audioFocusSuspended.value)
            assertTrue(controller.microphoneMuted.value)
            assertEquals(false, peer.micEnabled)

            // If Android denies focus re-acquisition, UI stays muted.
            peer.reacquireSucceeds = false
            controller.setMicrophoneMuted(false)
            assertTrue(controller.audioFocusSuspended.value)
            assertTrue(controller.microphoneMuted.value)
            assertEquals(false, peer.micEnabled)

            // Once Android grants focus, tapping unmute recovers mic without rejoining.
            peer.reacquireSucceeds = true
            controller.setMicrophoneMuted(false)
            waitUntil { !controller.audioFocusSuspended.value && !controller.microphoneMuted.value }
            assertFalse(controller.audioFocusSuspended.value)
            assertFalse(controller.microphoneMuted.value)
            assertEquals(true, peer.micEnabled)

            // In PTT mode, external focus loss clears pttActive and pressing PTT recovers focus.
            controller.setPttEnabled(true)
            controller.setUserPttState(true)
            assertTrue(controller.pttActive.value)
            assertFalse(controller.microphoneMuted.value)

            peer.simulateFocusSuspended(true)
            waitUntil { controller.audioFocusSuspended.value && !controller.pttActive.value && controller.microphoneMuted.value }
            assertFalse(controller.pttActive.value)
            assertTrue(controller.microphoneMuted.value)

            controller.setUserPttState(true)
            waitUntil { !controller.audioFocusSuspended.value && controller.pttActive.value && !controller.microphoneMuted.value }
            assertTrue(controller.pttActive.value)
            assertFalse(controller.microphoneMuted.value)
            assertEquals(true, peer.micEnabled)
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun focusRestoreNeverUnmutesManuallyMutedOrModeratorMutedUser() = runBlocking {
        val sc = newScope()
        try {
            val selfId = UUID.fromString("44444444-4444-4444-4444-444444444444")
            val engine = FakeEngine()
            val controller = VoiceController(fakeHttp(), sc) { caps }.also {
                it.engine = engine
                it.localAgentId = selfId
            }
            controller.joinLocal()
            val peer = engine.peers.last()
            peer.channel.open()
            peer.channel.incoming("""{"$selfId":{"j":{"p":true}}}""")
            waitUntil { selfId in controller.participants.value }

            // User manually mutes mic.
            controller.setMicrophoneMuted(true)
            assertTrue(controller.microphoneMuted.value)
            assertEquals(false, peer.micEnabled)

            // Transient focus loss + gain must NOT unmute manually muted user.
            peer.simulateFocusSuspended(true)
            waitUntil { controller.audioFocusSuspended.value }
            peer.simulateFocusSuspended(false)
            waitUntil { !controller.audioFocusSuspended.value }
            assertTrue(controller.microphoneMuted.value)

            // User unmutes, then moderator mutes user.
            controller.setMicrophoneMuted(false)
            assertFalse(controller.microphoneMuted.value)
            peer.channel.incoming("""{"m":{"$selfId":true}}""")
            waitUntil { controller.moderatorMuted.value && controller.microphoneMuted.value }

            // Focus loss + gain must NOT unmute moderator-muted user.
            peer.simulateFocusSuspended(true)
            waitUntil { controller.audioFocusSuspended.value }
            peer.simulateFocusSuspended(false)
            waitUntil { !controller.audioFocusSuspended.value }
            assertTrue(controller.moderatorMuted.value)
            assertTrue(controller.microphoneMuted.value)
        } finally {
            sc.cancel()
        }
    }

    companion object {
        private const val OFFER_SDP = "v=0\r\no=- 1 1 IN IP4 0.0.0.0\r\ns=-\r\nt=0 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\n"
        private const val ANSWER_SDP = "v=0\r\no=- 2 2 IN IP4 0.0.0.0\r\ns=-\r\nt=0 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\n"
    }
}
