package app.linkpoint.core.voice

import app.linkpoint.core.FakeHttp
import app.linkpoint.core.FakeSim
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** The voice session state machine against a fake engine and fake caps — no network, no sockets. */
class VoiceSessionTest {

    private class FakeDataChannel : VoiceDataChannel {
        override var listener: VoiceDataChannelListener? = null
        private var openState: Boolean = false
        override var isOpen: Boolean
            get() {
                if (closed && throwAfterClose) throw IllegalStateException("DataChannel has been disposed.")
                return openState
            }
            set(value) {
                openState = value
            }
        val sent = CopyOnWriteArrayList<String>()

        @Volatile var closed = false

        @Volatile var throwAfterClose = false
        var onClose: (() -> Unit)? = null
        override fun send(text: String): Boolean {
            if (closed && throwAfterClose) throw IllegalStateException("DataChannel has been disposed.")
            if (!openState) return false
            sent += text
            return true
        }
        override fun close() {
            closed = true
            openState = false
            onClose?.invoke()
        }
        fun open() {
            openState = true
            listener?.onOpen()
        }
        fun incoming(text: String) = listener?.onMessage(text)
    }

    private class FakePeer : VoicePeerConnection {
        override var listener: VoicePeerListener? = null
        val calls = CopyOnWriteArrayList<String>()
        val channel = FakeDataChannel()
        var localSdp: String? = null
        var remoteSdp: String? = null
        var updatedIceServers: List<IceServerConfig>? = null
        var micEnabled: Boolean? = null
        var micCaptureAttached: Boolean = true

        @Volatile var closed = false
        var onClose: (() -> Unit)? = null
        var restartIceCount = 0
        var createOfferIceRestartCount = 0
        val offerIceRestartFlags = CopyOnWriteArrayList<Boolean>()

        /** Hook fired inside createOffer, to gather ICE before the answer exists. */
        var duringOffer: (() -> Unit)? = null

        /** Optional suspending hook inside createOffer for concurrency/failure testing. */
        var suspendOfferHook: (suspend (Boolean) -> String)? = null

        override fun createDataChannel(label: String): VoiceDataChannel {
            calls += "createDataChannel:$label"
            return channel
        }
        override fun addMicrophoneTrack(): Boolean {
            calls += "addMicrophoneTrack"
            return micCaptureAttached
        }
        override suspend fun createOffer(iceRestart: Boolean): String {
            calls += if (iceRestart) "createOffer:iceRestart" else "createOffer"
            offerIceRestartFlags += iceRestart
            if (iceRestart) createOfferIceRestartCount++
            duringOffer?.invoke()
            suspendOfferHook?.let { return it(iceRestart) }
            return if (iceRestart) RESTART_OFFER_SDP else OFFER_SDP
        }
        override suspend fun setLocalDescription(sdp: String) {
            calls += "setLocalDescription"
            localSdp = sdp
        }
        override fun updateIceServers(iceServers: List<IceServerConfig>) {
            calls += "updateIceServers"
            updatedIceServers = iceServers
        }
        override suspend fun setRemoteDescription(sdp: String) {
            calls += "setRemoteDescription"
            remoteSdp = sdp
        }
        override fun setMicrophoneEnabled(enabled: Boolean) {
            micEnabled = enabled
        }
        override fun restartIce() {
            calls += "restartIce"
            restartIceCount++
        }
        override fun close() {
            closed = true
            onClose?.invoke()
        }
        fun iceCandidate(candidate: String) = listener?.onIceCandidate(VoiceCandidate(candidate, "0", 0))
        fun iceComplete() = listener?.onIceGatheringComplete()
        fun iceDisconnected() = listener?.onIceConnectionDisconnected()
        fun iceConnected() = listener?.onIceConnectionConnected()
        fun iceFailed() = listener?.onIceConnectionFailed()
    }

    private class FakeEngine : VoiceEngine {
        val peers = CopyOnWriteArrayList<FakePeer>()
        var lastIceServers: List<IceServerConfig>? = null
        var configure: (FakePeer) -> Unit = {}
        val appliedProcessing = CopyOnWriteArrayList<VoiceProcessingSettings>()
        override fun applyVoiceProcessing(settings: VoiceProcessingSettings) {
            appliedProcessing += settings
        }
        override fun createPeerConnection(iceServers: List<IceServerConfig>): VoicePeerConnection {
            lastIceServers = iceServers
            val peer = FakePeer()
            configure(peer)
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
            "channel_uri" to "sip:channel",
            "channel_credentials" to "cred",
            "voice_server_type" to "webrtc",
        ),
    )

    private val answerReply = mapOf(
        "viewer_session" to "vs-123",
        "jsep" to mapOf("type" to "answer", "sdp" to ANSWER_SDP),
        "ice_servers" to listOf(mapOf("urls" to listOf("stun:server.example:3478"))),
    )

    private val reofferAnswerReply = mapOf(
        "jsep" to mapOf("type" to "answer", "sdp" to REOFFER_ANSWER_SDP),
    )

    private fun ok(map: Map<String, Any?>) = HttpResponse(200, Llsd.toXml(map).toByteArray())

    private fun http(
        parcel: Map<String, Any?> = parcelReply,
        provisionStatus: Int = 200,
        reofferStatus: Int = 200,
        reofferBody: Map<String, Any?>? = reofferAnswerReply,
    ) = FakeHttp { url, body ->
        when {
            url == "https://sim/parcelvoice" -> ok(parcel)

            url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())

            url == "https://sim/provision" -> if (provisionStatus == 200) ok(answerReply) else HttpResponse(provisionStatus, ByteArray(0))

            url == "https://sim/signaling" && body.contains("<key>jsep</key>") ->
                if (reofferStatus == 200 && reofferBody != null) ok(reofferBody) else HttpResponse(reofferStatus, ByteArray(0))

            url == "https://sim/signaling" -> ok(emptyMap())

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun session(http: FakeHttp, engine: FakeEngine, sc: CoroutineScope) = VoiceChannelSession(
        signaling = VoiceSignaling(http),
        caps = { caps },
        engine = engine,
        parentScope = sc,
        gridKey = { "agni" },
        trickleFlushIntervalMs = 20,
        spatialIntervalMs = 20,
    )

    private suspend fun <T> eventually(timeoutMs: Long = 5000, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(25)
        }
        throw AssertionError("condition not met in ${timeoutMs}ms")
    }

    private fun bodies(http: FakeHttp, url: String): List<Map<String, Any?>> = http.requests.filter { it.first == url }.map { Llsd.parseXml(it.second).asLlsdMap()!! }

    @Test fun joinLocalConnectsInTheMandatoryOrder() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)

        assertEquals(VoiceSessionState.CONNECTED, s.state.value)
        val peer = engine.peers.single()
        // SLData exists before the offer; the mic track too; provisioned ICE servers apply before remote SDP.
        assertEquals(
            listOf("createDataChannel:SLData", "addMicrophoneTrack", "createOffer", "setLocalDescription", "updateIceServers", "setRemoteDescription"),
            peer.calls,
        )
        // The offer was munged before it was applied locally and before it was provisioned.
        assertTrue(peer.localSdp!!.contains("a=rtpmap:111 opus/48000/2"))
        assertTrue(peer.localSdp!!.contains("stereo=1"))
        // (Line endings normalised: LLSD XML transport does that, as for the real viewer.)
        assertEquals(ANSWER_SDP.replace("\r\n", "\n"), peer.remoteSdp!!.replace("\r\n", "\n"))
        val provision = bodies(http, "https://sim/provision").single()
        assertEquals("local", provision["channel_type"])
        assertEquals(42, provision["parcel_local_id"])
        assertEquals("webrtc", provision["voice_server_type"])
        // The provisioned SDP is the munged offer (compared line-ending-insensitively:
        // LLSD XML transport normalises CRLF, as it does for the real viewer too).
        assertEquals(
            peer.localSdp!!.replace("\r\n", "\n"),
            (provision["jsep"].asLlsdMap()!!["sdp"] as String).replace("\r\n", "\n"),
        )
        // The parcel was asked before provisioning.
        assertEquals("https://sim/parcelvoice", http.requests.first().first)
        assertEquals(42, s.parcelVoice.value!!.parcelLocalId)
        assertEquals(listOf("stun:server.example:3478"), peer.updatedIceServers!!.single().urls)
        // Grid STUN defaults configured the peer connection.
        assertEquals(3, engine.lastIceServers!!.size)
        s.leave()
        sc.cancel()
    }

    @Test fun candidatesGatheredBeforeTheAnswerTrickleOnlyAfterProvisioning() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        engine.configure = { peer -> peer.duringOffer = { peer.iceCandidate("candidate:early") } }
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)

        val trickle = eventually { bodies(http, "https://sim/signaling").firstOrNull() }
        assertEquals("vs-123", trickle["viewer_session"])
        val candidates = trickle["candidates"] as List<*>
        assertEquals("candidate:early", candidates[0].asLlsdMap()!!["candidate"])
        // Provisioning strictly precedes the first trickle.
        val urls = http.requests.map { it.first }
        assertTrue(urls.indexOf("https://sim/provision") < urls.indexOf("https://sim/signaling"))
        s.leave()
        sc.cancel()
    }

    @Test fun gatheringCompletionSendsTheSentinelAlone() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        engine.peers.single().iceComplete()
        val sentinel = eventually {
            bodies(http, "https://sim/signaling").firstOrNull { it["candidate"].asLlsdMap()?.get("completed") == true }
        }
        assertFalse(sentinel.containsKey("candidates"))
        s.leave()
        sc.cancel()
    }

    @Test fun joinFrameFollowsChannelOpenAndPrimarySwapResends() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()
        eventually { channel.sent.firstOrNull { it == "{\"j\":{\"p\":true}}" } }
        s.setPrimary(false)
        eventually { channel.sent.firstOrNull { it == "{\"j\":{\"p\":false}}" } }
        s.leave()
        sc.cancel()
    }

    @Test fun inboundFramesDriveTheParticipantList() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()
        val peerId = UUID(7, 8)
        channel.incoming("{\"$peerId\":{\"j\":{\"p\":true}}}")
        eventually { s.participants.value[peerId] }
        channel.incoming("{\"$peerId\":{\"p\":40.0,\"V\":true}}")
        val p = eventually { s.participants.value[peerId]?.takeIf { it.speaking } }
        assertEquals(0.38f, p.level, 0.001f)
        channel.incoming("{\"m\":{\"$peerId\":true}}")
        eventually { s.participants.value[peerId]?.takeIf { it.muted } }
        channel.incoming("{\"$peerId\":{\"l\":true}}")
        eventually { if (s.participants.value.isEmpty()) Unit else null }
        s.leave()
        sc.cancel()
    }

    @Test fun spatialUpdatesFlowOnTheTicker() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()
        val pos = SlData.GlobalPos(100, 200, 300)
        val heading = SlData.Heading(0, 0, 0, 100)
        s.updateSpatial(pos, heading, pos, heading)
        eventually { channel.sent.firstOrNull { it.startsWith("{\"sp\":") } }
        s.leave()
        sc.cancel()
    }

    @Test fun leaveSendsLogoutAndIsIdempotent() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val peer = engine.peers.single()
        peer.channel.open()
        eventually { peer.channel.sent.firstOrNull { it.contains("\"p\":true") } }
        s.leave()
        assertEquals(VoiceSessionState.CLOSED, s.state.value)
        assertTrue(peer.closed)
        assertTrue(peer.channel.sent.contains("{\"l\":true}"))
        val logouts = bodies(http, "https://sim/provision").filter { it["logout"] == true }
        assertEquals(1, logouts.size)
        assertEquals("vs-123", logouts.single()["viewer_session"])
        val before = http.requests.size
        s.leave()
        assertEquals(before, http.requests.size)
        sc.cancel()
    }

    @Test fun provisionFailureFailsTheSessionAndClosesThePeer() = runBlocking {
        val http = http(provisionStatus = 500)
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        try {
            s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
            fail("join should have thrown")
        } catch (e: VoiceException) {
            // expected
        }
        assertEquals(VoiceSessionState.FAILED, s.state.value)
        assertNotNull(s.failure.value)
        assertTrue(engine.peers.single().closed)
        sc.cancel()
    }

    @Test fun parcelVoiceDisabledFailsBeforeAnyEngineWork() = runBlocking {
        val disabled = parcelReply.toMutableMap()
        disabled["voice_credentials"] = mapOf("channel_uri" to "", "channel_credentials" to "", "voice_server_type" to "webrtc")
        val http = http(parcel = disabled)
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        try {
            s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
            fail("join should have thrown")
        } catch (e: VoiceException) {
            assertTrue(e.message!!.contains("disabled"))
        }
        assertTrue(engine.peers.isEmpty())
        sc.cancel()
    }

    @Test fun aVivoxParcelRefusesTheJoin() = runBlocking {
        val vivox = parcelReply.toMutableMap()
        vivox["voice_credentials"] = mapOf("channel_uri" to "sip:channel", "channel_credentials" to "cred", "voice_server_type" to "vivox")
        val http = http(parcel = vivox)
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        try {
            s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
            fail("join should have thrown")
        } catch (e: VoiceException) {
            // expected
        }
        assertTrue(engine.peers.isEmpty())
        sc.cancel()
    }

    @Test fun theGateRefusesBeforeAnythingIsTouched() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        try {
            s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.Unavailable("vivox region"))
            fail("join should have thrown")
        } catch (e: VoiceException) {
            assertEquals("vivox region", e.message)
        }
        assertEquals(VoiceSessionState.FAILED, s.state.value)
        assertTrue(engine.peers.isEmpty())
        assertTrue(http.requests.isEmpty())
        sc.cancel()
    }

    @Test fun iceFailureTearsTheSessionDownWithALogout() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        engine.peers.single().iceFailed()
        eventually { if (s.state.value == VoiceSessionState.FAILED) Unit else null }
        eventually { bodies(http, "https://sim/provision").firstOrNull { it["logout"] == true } }
        eventually { if (engine.peers.single().closed) Unit else null }
        assertTrue(engine.peers.single().closed)
        sc.cancel()
    }

    @Test fun multiagentProvisioningSkipsTheParcel() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Multiagent("chan-1", "cred-1"), primary = true, availability = VoiceAvailability.WebRtc)
        assertEquals(VoiceSessionState.CONNECTED, s.state.value)
        assertTrue(http.requests.none { it.first == "https://sim/parcelvoice" })
        val provision = bodies(http, "https://sim/provision").single { it["logout"] != true }
        assertEquals("multiagent", provision["channel_type"])
        assertEquals("chan-1", provision["channel"])
        assertEquals("cred-1", provision["credentials"])
        s.leave()
        sc.cancel()
    }

    @Test fun microphoneStateSetBeforeJoinIsAppliedToThePeer() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.setMicrophoneEnabled(false)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        assertEquals(false, engine.peers.single().micEnabled)
        s.leave()
        sc.cancel()
    }

    @Test fun controllerRefusesWithoutAnEngineAndAppliesTheGate() = runBlocking {
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(parcelReply)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(answerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val controller = VoiceController(http, sc) { caps }
        try {
            controller.joinLocal()
            fail("join should have thrown")
        } catch (e: VoiceException) {
            assertTrue(e.message!!.contains("No voice engine"))
        }
        controller.onRegionEntered("https://sim/seed")
        assertEquals(VoiceAvailability.WebRtc, controller.availability.value)

        val engine = FakeEngine()
        controller.engine = engine
        controller.joinLocal()
        eventually { if (controller.state.value == VoiceSessionState.CONNECTED) Unit else null }
        controller.leave()
        assertEquals(VoiceSessionState.IDLE, controller.state.value)
        sc.cancel()
    }

    // ---- U-62 moderation verbs, self-mute, and processing settings ----

    private val modCaps = caps + ("SpatialVoiceModerationRequest" to "https://sim/moderate")

    private fun modHttp() = FakeHttp { url, body ->
        when {
            url == "https://sim/parcelvoice" -> ok(parcelReply)
            url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
            url == "https://sim/provision" -> ok(answerReply)
            url == "https://sim/signaling" -> ok(emptyMap())
            url == "https://sim/moderate" -> ok(emptyMap())
            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun modSession(http: FakeHttp, engine: FakeEngine, sc: CoroutineScope, local: UUID? = null) = VoiceChannelSession(
        signaling = VoiceSignaling(http),
        caps = { modCaps },
        engine = engine,
        parentScope = sc,
        gridKey = { "agni" },
        trickleFlushIntervalMs = 20,
        spatialIntervalMs = 20,
        localAgentId = local,
    )

    @Test fun moderateVerbsPostTheFourOperands() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        val sc = scope()
        val s = modSession(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val target = UUID(21, 22)
        assertTrue(s.moderateMute(target))
        assertTrue(s.moderateUnmute(target))
        assertTrue(s.moderateMuteAll())
        assertTrue(s.moderateUnmuteAll())
        val posts = bodies(http, "https://sim/moderate")
        assertEquals(listOf("mute", "unmute", "mute_all", "unmute_all"), posts.map { it["operand"] })
        assertEquals(target, posts[0]["agent_id"])
        assertEquals(target, posts[1]["agent_id"])
        assertFalse(posts[2].containsKey("agent_id"))
        assertFalse(posts[3].containsKey("agent_id"))
        s.leave()
        sc.cancel()
    }

    @Test fun moderateVerbsFalseWithoutTheCap() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc) // class caps: no moderation cap
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        assertFalse(s.moderateMute(UUID(1, 2)))
        assertFalse(s.moderateMuteAll())
        assertTrue(http.requests.none { it.first == "https://sim/moderate" })
        s.leave()
        sc.cancel()
    }

    @Test fun selfModeratorMuteCutsMicAndEmitsEvent() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        val sc = scope()
        val self = UUID(31, 32)
        val s = modSession(http, engine, sc, local = self)
        val seen = CopyOnWriteArrayList<VoiceEvent>()
        val collector = launch { s.events.collect { seen += it } } // test scope, NOT sc: with sc the subscription races the emission and loses under suite load
        yield() // let the collector subscribe before any frame arrives: the events flow has replay=0
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()
        channel.incoming("{\"$self\":{\"j\":{\"p\":true}}}")
        eventually { s.participants.value[self] }
        channel.incoming("{\"m\":{\"$self\":true}}")
        // The collector runs on the test scope (see above), so this wait
        // is no longer hostage to the shared Default dispatcher — but it
        // keeps the suite's 30 s tolerance for VM load all the same.
        eventually(timeoutMs = 30_000) { seen.firstOrNull { it == VoiceEvent.SelfModeratorMuted(true) } }
        assertEquals(false, engine.peers.single().micEnabled)
        assertTrue(s.participants.value[self]!!.muted)
        channel.incoming("{\"m\":{\"$self\":false}}")
        eventually(timeoutMs = 30_000) { seen.firstOrNull { it == VoiceEvent.SelfModeratorMuted(false) } }
        // Unmute never re-enables the microphone: the user presses push-to-talk again.
        assertEquals(false, engine.peers.single().micEnabled)
        // A repeat of the same value emits no second event.
        channel.incoming("{\"m\":{\"$self\":false}}")
        delay(100)
        assertEquals(1, seen.count { it == VoiceEvent.SelfModeratorMuted(false) })
        collector.cancel()
        s.leave()
        sc.cancel()
    }

    @Test fun moderatorMuteBeforeJoinIsAppliedOnJoin() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        val sc = scope()
        val peer = UUID(41, 42)
        val s = modSession(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()
        channel.incoming("{\"m\":{\"$peer\":true}}")
        delay(100)
        assertNull(s.participants.value[peer]) // no phantom participant
        channel.incoming("{\"$peer\":{\"j\":{\"p\":true}}}")
        val p = eventually { s.participants.value[peer]?.takeIf { it.muted } }
        assertTrue(p.muted)
        s.leave()
        sc.cancel()
    }

    @Test fun selfMuteBeforeJoinFiresOnJoin() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        val sc = scope()
        val self = UUID(51, 52)
        val s = modSession(http, engine, sc, local = self)
        val seen = CopyOnWriteArrayList<VoiceEvent>()
        val collector = launch { s.events.collect { seen += it } } // test scope, NOT sc: with sc the subscription races the emission and loses under suite load
        yield() // let the collector subscribe before any frame arrives: the events flow has replay=0
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()
        // The moderator muted us before our participant frame arrived.
        channel.incoming("{\"m\":{\"$self\":true}}")
        delay(100)
        assertTrue(seen.none { it is VoiceEvent.SelfModeratorMuted })
        channel.incoming("{\"$self\":{\"j\":{\"p\":true}}}")
        // Same test-scope collector as the self-mute test above: 30 s tolerance.
        eventually(timeoutMs = 30_000) { seen.firstOrNull { it == VoiceEvent.SelfModeratorMuted(true) } }
        assertEquals(false, engine.peers.single().micEnabled)
        collector.cancel()
        s.leave()
        sc.cancel()
    }

    @Test fun moderatorMuteOnMultiagentDoesNotCutMic() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        val sc = scope()
        val self = UUID(61, 62)
        val s = modSession(http, engine, sc, local = self)
        val seen = CopyOnWriteArrayList<VoiceEvent>()
        val collector = launch { s.events.collect { seen += it } } // test scope, NOT sc: with sc the subscription races the emission and loses under suite load
        yield() // let the collector subscribe before any frame arrives: the events flow has replay=0
        s.join(VoiceChannelSpec.Multiagent("chan-1", "cred-1"), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()
        channel.incoming("{\"$self\":{\"j\":{\"p\":true}}}")
        eventually { s.participants.value[self] }
        channel.incoming("{\"m\":{\"$self\":true}}")
        eventually { s.participants.value[self]?.takeIf { it.muted } }
        // The proximal-channel rule only: group calls never cut the mic or notify.
        assertEquals(true, engine.peers.single().micEnabled)
        assertTrue(seen.none { it is VoiceEvent.SelfModeratorMuted })
        collector.cancel()
        s.leave()
        sc.cancel()
    }

    @Test fun voiceProcessingSettingsReachTheEngine() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        val sc = scope()
        val s = modSession(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        assertEquals(listOf(VoiceProcessingSettings.DEFAULT), engine.appliedProcessing)
        val custom = VoiceProcessingSettings(echoCancellation = false, noiseSuppressionLevel = 1)
        s.applyVoiceProcessing(custom)
        assertEquals(listOf(VoiceProcessingSettings.DEFAULT, custom), engine.appliedProcessing)
        s.leave()
        sc.cancel()
    }

    // ---- WebRTC voice parity: TURN caching/retry, spatial frames, auto-rejoin, multiagent, reactive mute ----

    private val turnAnswerReply = mapOf(
        "viewer_session" to "vs-turn-1",
        "jsep" to mapOf("type" to "answer", "sdp" to ANSWER_SDP),
        "ice_servers" to listOf(
            mapOf(
                "urls" to listOf("turn:relay.secondlife.io:3478?transport=udp"),
                "username" to "turn-user",
                "credential" to "turn-pass",
            ),
        ),
    )

    private fun parcelReplyFor(localId: Int, channelUri: String, serverType: String = "webrtc"): Map<String, Any?> = mapOf(
        "parcel_local_id" to localId,
        "region_name" to "Test Region",
        "voice_credentials" to mapOf(
            "channel_uri" to channelUri,
            "channel_credentials" to "cred-$localId",
            "voice_server_type" to serverType,
        ),
    )

    @Test fun turnServersAreAppliedAndCachedForSubsequentJoins() = runBlocking {
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(parcelReply)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(turnAnswerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(http, sc) { caps }.apply {
            this.engine = engine
            gridKey = "agni"
        }
        controller.onRegionEntered("https://sim/seed")

        // First join: starts with grid STUN defaults, then applies TURN via updateIceServers.
        controller.joinLocal()
        val firstPeer = engine.peers[0]
        assertEquals(3, engine.lastIceServers!!.size)
        assertEquals("turn:relay.secondlife.io:3478?transport=udp", firstPeer.updatedIceServers!!.single().urls.single())
        assertEquals("turn-user", firstPeer.updatedIceServers!!.single().username)
        assertEquals("turn-pass", firstPeer.updatedIceServers!!.single().credential)

        // Second join: reuses cached TURN servers directly in createPeerConnection.
        controller.leave()
        controller.joinLocal()
        assertEquals(2, engine.peers.size)
        assertEquals("turn:relay.secondlife.io:3478?transport=udp", engine.lastIceServers!!.single().urls.single())
        controller.leave()
        sc.cancel()
    }

    @Test fun iceFailureWithoutCachedTurnRetriesOnceWithProvisionedServers() = runBlocking {
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(parcelReply)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(turnAnswerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(http, sc) { caps }.apply {
            this.engine = engine
            gridKey = "agni"
        }
        controller.onRegionEntered("https://sim/seed")
        controller.joinLocal()
        assertEquals(1, engine.peers.size)
        assertEquals(3, engine.lastIceServers!!.size)

        // First ICE failure triggers a single automatic retry using the cached TURN servers.
        engine.peers[0].iceFailed()
        eventually { if (engine.peers.size == 2 && controller.state.value == VoiceSessionState.CONNECTED) Unit else null }
        assertEquals("turn:relay.secondlife.io:3478?transport=udp", engine.lastIceServers!!.single().urls.single())

        // A second ICE failure does NOT loop infinitely; the session ends FAILED.
        engine.peers[1].iceFailed()
        eventually { if (controller.state.value == VoiceSessionState.FAILED) Unit else null }
        delay(100)
        assertEquals(2, engine.peers.size)
        controller.leave()
        sc.cancel()
    }

    @Test fun spatialFramesSkipUnchangedAndEncodeRegionHandleAndHeadings() = runBlocking {
        val handle = (256_000L shl 32) or 512_000L
        val globalPos = SlData.GlobalPos.fromRegionHandle(handle, 128.5f, 64.25f, 22.0f)
        assertEquals(SlData.GlobalPos(25_612_850, 51_206_425, 2_200), globalPos)

        val east = SlData.Heading.fromYaw(0f)
        assertEquals(SlData.Heading(0, 0, 0, 100), east)
        val north = SlData.Heading.fromYaw((Math.PI / 2.0).toFloat())
        assertEquals(SlData.Heading(0, 0, 71, 71), north)
        val camEast = SlData.Heading.fromForward(1f, 0f, 0f)
        assertEquals(SlData.Heading(0, 0, 0, 100), camEast)

        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()

        s.updateSpatial(globalPos, east, globalPos, camEast)
        eventually { channel.sent.firstOrNull { it.startsWith("{\"sp\":") } }
        val sentAfterFirst = channel.sent.count { it.startsWith("{\"sp\":") }
        // Re-offering identical coordinates must not send duplicate spatial frames.
        s.updateSpatial(globalPos, east, globalPos, camEast)
        delay(80)
        assertEquals(sentAfterFirst, channel.sent.count { it.startsWith("{\"sp\":") })

        // Changing listener position sends a new spatial frame.
        val movedCam = SlData.GlobalPos.fromRegionHandle(handle, 130.0f, 64.25f, 24.0f)
        s.updateSpatial(globalPos, east, movedCam, north)
        eventually { if (channel.sent.count { it.startsWith("{\"sp\":") } > sentAfterFirst) Unit else null }
        s.leave()
        sc.cancel()
    }

    @Test fun regionCrossingAutoRejoinsSpatialVoiceAndPreservesMultiagent() = runBlocking {
        var currentParcel = parcelReplyFor(10, "sip:regionA-parcel10")
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seedA" || url == "https://sim/seedB" ->
                    ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))

                url == "https://sim/parcelvoice" -> ok(currentParcel)

                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())

                url == "https://sim/provision" -> ok(answerReply)

                url == "https://sim/signaling" -> ok(emptyMap())

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(http, sc) { caps }.apply { this.engine = engine }

        // Join spatial voice in region A.
        controller.onRegionEntered("https://sim/seedA")
        controller.joinLocal()
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
        assertEquals(1, engine.peers.size)

        // Cross into region B: old spatial peer closes, then ParcelProperties triggers auto-rejoin.
        currentParcel = parcelReplyFor(20, "sip:regionB-parcel20")
        controller.onRegionEntered("https://sim/seedB")
        assertTrue(engine.peers[0].closed)
        assertEquals(VoiceSessionState.IDLE, controller.state.value)

        controller.refreshParcelVoice()
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
        assertEquals(2, engine.peers.size)
        assertEquals(20, controller.parcelVoice.value!!.parcelLocalId)

        // Now switch to a Multiagent call and cross regions: the Multiagent peer stays untouched!
        controller.joinMultiagent("group-chan", "group-cred")
        val multiPeer = engine.peers.last()
        assertFalse(multiPeer.closed)

        currentParcel = parcelReplyFor(30, "sip:regionC-parcel30")
        controller.onRegionEntered("https://sim/seedA")
        controller.refreshParcelVoice()
        assertFalse(multiPeer.closed)
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
        assertEquals(3, engine.peers.size)
        controller.leave()
        sc.cancel()
    }

    @Test fun parcelChangeSwitchesChannelAndDisabledParcelPausesWhileKeepingRejoinIntent() = runBlocking {
        var currentParcel = parcelReplyFor(1, "sip:parcel-1")
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(currentParcel)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(answerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(http, sc) { caps }.apply { this.engine = engine }
        controller.onRegionEntered("https://sim/seed")
        controller.joinLocal()
        assertEquals(1, engine.peers.size)

        // Same channelUri is a no-op (no reconnect).
        controller.refreshParcelVoice()
        assertEquals(1, engine.peers.size)

        // Different channelUri reconnects to the new parcel channel.
        currentParcel = parcelReplyFor(2, "sip:parcel-2")
        controller.refreshParcelVoice()
        assertEquals(2, engine.peers.size)
        assertTrue(engine.peers[0].closed)
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)

        // Entering a voice-disabled parcel disconnects cleanly while preserving rejoin intent.
        currentParcel = parcelReplyFor(3, "")
        controller.refreshParcelVoice()
        assertTrue(engine.peers[1].closed)
        assertEquals(VoiceSessionState.IDLE, controller.state.value)

        // Returning to a voice-enabled parcel automatically rejoins.
        currentParcel = parcelReplyFor(4, "sip:parcel-4")
        controller.refreshParcelVoice()
        assertEquals(3, engine.peers.size)
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)

        // Explicit user leave() clears rejoin intent so subsequent parcel changes do not auto-join.
        controller.leave()
        currentParcel = parcelReplyFor(5, "sip:parcel-5")
        controller.refreshParcelVoice()
        assertEquals(3, engine.peers.size)
        assertEquals(VoiceSessionState.IDLE, controller.state.value)
        sc.cancel()
    }

    @Test fun reactiveMicrophoneMutedSyncsUserTogglesAndSelfModeratorMute() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        val sc = scope()
        val self = UUID(71, 72)
        val controller = VoiceController(http, sc) { modCaps }.apply {
            this.engine = engine
            this.localAgentId = self
        }
        assertFalse(controller.microphoneMuted.value)

        controller.joinLocal()
        val peer = engine.peers.single()
        peer.channel.open()

        // User mute toggle updates StateFlow and peer.
        controller.setMicrophoneMuted(true)
        assertTrue(controller.microphoneMuted.value)
        assertEquals(false, peer.micEnabled)

        controller.setMicrophoneMuted(false)
        assertFalse(controller.microphoneMuted.value)
        assertEquals(true, peer.micEnabled)

        // Inbound moderator mute sets microphoneMuted + selfModeratorMuted StateFlows to true and cuts mic.
        peer.channel.incoming("{\"$self\":{\"j\":{\"p\":true}}}")
        eventually { controller.participants.value[self] }
        peer.channel.incoming("{\"m\":{\"$self\":true}}")
        eventually { if (controller.microphoneMuted.value && controller.selfModeratorMuted.value) Unit else null }
        assertEquals(false, peer.micEnabled)

        // While moderator-muted, user unmute attempts remain muted.
        controller.setMicrophoneMuted(false)
        assertTrue(controller.microphoneMuted.value)
        assertEquals(false, peer.micEnabled)

        // Inbound moderator unmute clears selfModeratorMuted but NEVER auto-unmutes the local mic.
        peer.channel.incoming("{\"m\":{\"$self\":false}}")
        eventually { if (!controller.selfModeratorMuted.value) Unit else null }
        assertTrue(controller.microphoneMuted.value)
        assertEquals(false, peer.micEnabled)

        // Once moderator unmutes, explicit resident unmute succeeds.
        controller.setMicrophoneMuted(false)
        assertFalse(controller.microphoneMuted.value)
        assertEquals(true, peer.micEnabled)

        controller.leave()
        assertFalse(controller.hasMicrophoneCapture.value)
        assertFalse(controller.selfModeratorMuted.value)
        sc.cancel()
    }

    @Test fun listenOnlyJoinGuardsUnmuteAndRejoinWithCaptureEnablesMic() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        var captureAvailable = false
        engine.configure = { peer -> peer.micCaptureAttached = captureAvailable }
        val sc = scope()
        val controller = VoiceController(http, sc) { modCaps }.apply {
            this.engine = engine
        }

        // Joining without microphone capture forces listen-only muted state.
        controller.joinLocal()
        val listenOnlyPeer = engine.peers.single()
        assertFalse(controller.hasMicrophoneCapture.value)
        assertTrue(controller.microphoneMuted.value)
        assertEquals(false, listenOnlyPeer.micEnabled)

        // Attempting to unmute while listen-only must not flip UI state or enable the missing track.
        controller.setMicrophoneMuted(false)
        assertTrue(controller.microphoneMuted.value)
        assertEquals(false, listenOnlyPeer.micEnabled)

        // After RECORD_AUDIO is granted, leaving + unmuting + rejoining negotiates a live capture track.
        captureAvailable = true
        controller.leave()
        controller.setMicrophoneMuted(false)
        controller.joinLocal()
        val sendRecvPeer = engine.peers.last()
        assertTrue(controller.hasMicrophoneCapture.value)
        assertFalse(controller.microphoneMuted.value)
        assertEquals(true, sendRecvPeer.micEnabled)

        controller.leave()
        assertFalse(controller.hasMicrophoneCapture.value)
        sc.cancel()
    }

    @Test fun multiagentSessionsSkipSpatialFrames() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Multiagent("chan-1", "cred-1"), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()
        eventually { channel.sent.firstOrNull { it == "{\"j\":{\"p\":true}}" } }

        val pos = SlData.GlobalPos(100, 200, 300)
        val heading = SlData.Heading.IDENTITY
        s.updateSpatial(pos, heading, pos, heading)
        delay(80)
        assertTrue(channel.sent.none { it.startsWith("{\"sp\":") })
        s.leave()
        sc.cancel()
    }

    @Test fun controllerAppliesLiveVoiceProcessingUpdatesMidCall() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        val sc = scope()
        var currentSettings = VoiceProcessingSettings.DEFAULT
        val controller = VoiceController(http, sc) { modCaps }.apply {
            this.engine = engine
            this.voiceProcessingSettings = { currentSettings }
        }
        controller.joinLocal()
        assertEquals(listOf(VoiceProcessingSettings.DEFAULT), engine.appliedProcessing)

        val updated = VoiceProcessingSettings(
            echoCancellation = false,
            automaticGainControl = false,
            noiseSuppressionLevel = VoiceProcessingSettings.NS_NONE,
        )
        currentSettings = updated
        controller.applyVoiceProcessing(updated)
        assertEquals(listOf(VoiceProcessingSettings.DEFAULT, updated), engine.appliedProcessing)
        controller.leave()
        sc.cancel()
    }

    @Test fun multiagentSessionSkipsSpatialFrames() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Multiagent("chan-1", "cred-1"), primary = true, availability = VoiceAvailability.WebRtc)
        val channel = engine.peers.single().channel
        channel.open()
        eventually { channel.sent.firstOrNull { it == "{\"j\":{\"p\":true}}" } }

        val pos = SlData.GlobalPos(100, 200, 300)
        val heading = SlData.Heading(0, 0, 0, 100)
        s.updateSpatial(pos, heading, pos, heading)
        delay(100)
        assertTrue(channel.sent.none { it.startsWith("{\"sp\":") })
        s.leave()
        sc.cancel()
    }

    @Test fun listenOnlyGuardsUnmuteUntilMidCallRejoinAttachesMicrophone() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        var allowMic = false
        engine.configure = { peer -> peer.micCaptureAttached = allowMic }
        val sc = scope()
        val controller = VoiceController(http, sc) { modCaps }.apply {
            this.engine = engine
        }

        controller.joinLocal()
        val firstPeer = engine.peers.single()
        assertTrue(controller.listenOnly.value)
        assertTrue(controller.microphoneMuted.value)
        assertEquals(false, firstPeer.micEnabled)

        // Attempting to unmute in listen-only mode must remain muted.
        controller.setMicrophoneMuted(false)
        assertTrue(controller.microphoneMuted.value)
        assertEquals(false, firstPeer.micEnabled)

        // Mid-call RECORD_AUDIO grant rejoins and attaches the microphone track.
        allowMic = true
        assertTrue(controller.rejoinActiveWithMicrophone())
        assertEquals(2, engine.peers.size)
        assertTrue(firstPeer.closed)
        assertFalse(controller.listenOnly.value)
        assertFalse(controller.microphoneMuted.value)
        assertEquals(true, engine.peers[1].micEnabled)

        controller.leave()
        sc.cancel()
    }

    @Test fun selfModeratorMutedFlowTracksStateAndLeavesMicMutedOnUnmute() = runBlocking {
        val http = modHttp()
        val engine = FakeEngine()
        val sc = scope()
        val self = UUID(81, 82)
        val controller = VoiceController(http, sc) { modCaps }.apply {
            this.engine = engine
            this.localAgentId = self
        }
        assertFalse(controller.moderatorMuted.value)

        controller.joinLocal()
        val peer = engine.peers.single()
        peer.channel.open()
        peer.channel.incoming("{\"$self\":{\"j\":{\"p\":true}}}")
        eventually { controller.participants.value[self] }

        peer.channel.incoming("{\"m\":{\"$self\":true}}")
        eventually { if (controller.moderatorMuted.value && controller.microphoneMuted.value) Unit else null }
        assertEquals(false, peer.micEnabled)

        peer.channel.incoming("{\"m\":{\"$self\":false}}")
        eventually { if (!controller.moderatorMuted.value) Unit else null }
        // Moderator unmute clears moderatorMuted but leaves local mic muted until user action.
        assertTrue(controller.microphoneMuted.value)
        assertEquals(false, peer.micEnabled)

        // User can now explicitly unmute.
        controller.setMicrophoneMuted(false)
        assertFalse(controller.microphoneMuted.value)
        assertEquals(true, peer.micEnabled)

        controller.leave()
        assertFalse(controller.moderatorMuted.value)
        sc.cancel()
    }

    @Test fun fiveLevelVoiceApmConfigMapsAllNoiseSuppressionLevels() {
        val none = VoiceApmConfig.fromSettings(
            VoiceProcessingSettings(
                echoCancellation = true,
                automaticGainControl = true,
                noiseSuppressionLevel = VoiceProcessingSettings.NS_NONE,
            ),
        )
        assertFalse(none.noiseSuppressionEnabled)
        assertNull(none.noiseSuppressionLevel)
        assertTrue(none.echoCancellerEnabled)
        assertFalse(none.echoCancellerMobileMode)
        assertFalse(none.gainController1Enabled)
        assertTrue(none.gainController2Enabled)
        assertTrue(none.gainController2AdaptiveDigital)
        assertTrue(none.highPassFilterEnabled)
        assertTrue(none.transientSuppressionEnabled)

        val expected = listOf(
            VoiceProcessingSettings.NS_LOW to VoiceApmConfig.NoiseSuppressionLevel.LOW,
            VoiceProcessingSettings.NS_MODERATE to VoiceApmConfig.NoiseSuppressionLevel.MODERATE,
            VoiceProcessingSettings.NS_HIGH to VoiceApmConfig.NoiseSuppressionLevel.HIGH,
            VoiceProcessingSettings.NS_VERY_HIGH to VoiceApmConfig.NoiseSuppressionLevel.VERY_HIGH,
        )
        for ((settingLevel, expectedLevel) in expected) {
            val cfg = VoiceApmConfig.fromSettings(
                VoiceProcessingSettings(
                    echoCancellation = false,
                    automaticGainControl = false,
                    noiseSuppressionLevel = settingLevel,
                ),
            )
            assertFalse(cfg.echoCancellerEnabled)
            assertFalse(cfg.gainController2Enabled)
            assertTrue(cfg.noiseSuppressionEnabled)
            assertEquals(expectedLevel, cfg.noiseSuppressionLevel)
            assertEquals(VoiceApmConfig.SAMPLE_RATE_HZ, cfg.sampleRateHz)
            assertEquals(VoiceApmConfig.CHANNELS, cfg.channels)
        }
    }

    // ---- Handover ICE restart, bounded re-provision, and involuntary disconnect rejoin persistence ----

    @Test fun iceDisconnectedRestartsIceAndCancelsGraceTimerOnConnected() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = VoiceChannelSession(
            signaling = VoiceSignaling(http),
            caps = { caps },
            engine = engine,
            parentScope = sc,
            gridKey = { "agni" },
            trickleFlushIntervalMs = 20,
            spatialIntervalMs = 20,
            iceDisconnectGraceMs = 250,
        )
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val peer = engine.peers.single()

        peer.iceDisconnected()
        eventually { if (peer.restartIceCount == 1) Unit else null }
        delay(50)
        peer.iceConnected()

        // Wait past the 250 ms grace window — timer must have been cancelled.
        delay(350)
        assertEquals(VoiceSessionState.CONNECTED, s.state.value)
        assertFalse(peer.closed)
        s.leave()
        sc.cancel()
    }

    @Test fun iceDisconnectedPastGraceWindowFallsBackToFailureTeardown() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = VoiceChannelSession(
            signaling = VoiceSignaling(http),
            caps = { caps },
            engine = engine,
            parentScope = sc,
            gridKey = { "agni" },
            trickleFlushIntervalMs = 20,
            spatialIntervalMs = 20,
            iceDisconnectGraceMs = 120,
        )
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val peer = engine.peers.single()

        peer.iceDisconnected()
        eventually { if (s.state.value == VoiceSessionState.FAILED) Unit else null }
        assertEquals(1, peer.restartIceCount)
        assertTrue(peer.closed)
        eventually { bodies(http, "https://sim/provision").firstOrNull { it["logout"] == true } }
        sc.cancel()
    }

    @Test fun networkHandoverRestartsIceAndResumesTrickleFlushing() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val controller = VoiceController(http, sc, capabilities = { caps }).apply {
            this.engine = engine
            gridKey = "agni"
        }
        controller.joinLocal()
        val peer = engine.peers.single()

        // Complete initial ICE gathering so the initial trickle loop exits.
        peer.iceComplete()
        eventually {
            bodies(http, "https://sim/signaling").firstOrNull { it["candidate"].asLlsdMap()?.get("completed") == true }
        }

        // Network handover triggers ICE-restart offer/answer renegotiation and allows post-handover candidates to trickle.
        controller.onNetworkHandover()
        eventually {
            if (peer.restartIceCount == 1 && peer.createOfferIceRestartCount == 1 &&
                peer.remoteSdp?.replace("\r\n", "\n") == REOFFER_ANSWER_SDP.replace("\r\n", "\n")
            ) {
                Unit
            } else {
                null
            }
        }
        val reofferPost = bodies(http, "https://sim/signaling").first { it.containsKey("jsep") }
        assertEquals("vs-123", reofferPost["viewer_session"])
        assertEquals("webrtc", reofferPost["voice_server_type"])
        val reofferSdp = reofferPost["jsep"].asLlsdMap()!!["sdp"] as String
        assertTrue("ICE-restart offer must be Opus-munged", reofferSdp.contains("a=rtpmap:111 opus/48000/2"))
        assertTrue("ICE-restart offer must include SL stereo fmtp", reofferSdp.contains("stereo=1"))

        peer.iceCandidate("candidate:post-handover")
        eventually {
            bodies(http, "https://sim/signaling").firstOrNull { body ->
                (body["candidates"] as? List<*>)?.any {
                    it.asLlsdMap()?.get("candidate") == "candidate:post-handover"
                } == true
            }
        }
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
        controller.leave()
        sc.cancel()
    }

    @Test fun onNetworkHandoverStartsGraceTimerAndBoundsTrickleWithoutGatheringComplete() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val s = VoiceChannelSession(
            signaling = VoiceSignaling(http),
            caps = { caps },
            engine = engine,
            parentScope = sc,
            gridKey = { "agni" },
            trickleFlushIntervalMs = 20,
            spatialIntervalMs = 20,
            iceDisconnectGraceMs = 300,
            iceGatheringTimeoutMs = 90,
        )
        val seenEvents = CopyOnWriteArrayList<VoiceEvent>()
        val collector = launch { s.events.collect { seenEvents += it } }
        yield()

        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val peer = engine.peers.single()
        peer.iceComplete()
        eventually {
            bodies(http, "https://sim/signaling").firstOrNull { it["candidate"].asLlsdMap()?.get("completed") == true }
        }

        // Trigger handover without ever calling peer.iceComplete() or peer.iceConnected().
        s.onNetworkHandover()
        eventually {
            if (peer.createOfferIceRestartCount == 1 &&
                peer.remoteSdp?.replace("\r\n", "\n") == REOFFER_ANSWER_SDP.replace("\r\n", "\n")
            ) {
                Unit
            } else {
                null
            }
        }
        peer.iceCandidate("candidate:timeout-bound")

        // Trickle loop must flush the candidate and emit a second completion sentinel when iceGatheringTimeoutMs elapses.
        eventually {
            val completedCount = bodies(http, "https://sim/signaling").count {
                it["candidate"].asLlsdMap()?.get("completed") == true
            }
            if (completedCount >= 2) Unit else null
        }

        // Because ICE never reconnected before iceDisconnectGraceMs, the grace timer escalates to FAILED.
        eventually { if (s.state.value == VoiceSessionState.FAILED) Unit else null }
        eventually { seenEvents.firstOrNull { it == VoiceEvent.IceConnectionFailed } }
        assertTrue(peer.closed)
        collector.cancel()
        sc.cancel()
    }

    @Test fun concurrentNetworkHandoversSerializeRenegotiationWithoutOverlap() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val inFlightOffers = AtomicInteger(0)
        val overlapDetected = AtomicBoolean(false)
        val firstOfferEntered = CompletableDeferred<Unit>()
        val releaseFirstOffer = CompletableDeferred<Unit>()
        engine.configure = { peer ->
            peer.suspendOfferHook = { iceRestart ->
                if (iceRestart) {
                    if (inFlightOffers.incrementAndGet() > 1) {
                        overlapDetected.set(true)
                    }
                    try {
                        if (!firstOfferEntered.isCompleted) {
                            firstOfferEntered.complete(Unit)
                            releaseFirstOffer.await()
                        }
                        RESTART_OFFER_SDP
                    } finally {
                        inFlightOffers.decrementAndGet()
                    }
                } else {
                    OFFER_SDP
                }
            }
        }
        val sc = scope()
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val peer = engine.peers.single()

        // Fire first handover and wait until it is actively inside createOffer(iceRestart = true).
        s.onNetworkHandover()
        firstOfferEntered.await()

        // Fire multiple concurrent handovers while the first renegotiation is in flight.
        s.onNetworkHandover()
        s.onNetworkHandover()
        s.onNetworkHandover()
        delay(50)
        assertFalse("Concurrent handovers must never overlap createOffer", overlapDetected.get())

        // Release the first offer; the coalesced second renegotiation runs sequentially after it.
        releaseFirstOffer.complete(Unit)
        eventually { if (peer.createOfferIceRestartCount == 2) Unit else null }
        assertFalse("Serialized renegotiations must never overlap", overlapDetected.get())
        assertEquals(VoiceSessionState.CONNECTED, s.state.value)
        s.leave()
        sc.cancel()
    }

    @Test fun rejectedReofferEscalatesToIceConnectionFailedAndReprovisionsWithCachedIceServers() = runBlocking {
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(parcelReply)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(turnAnswerReply)
                url == "https://sim/signaling" && body.contains("<key>jsep</key>") -> HttpResponse(500, ByteArray(0))
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(
            http = http,
            scope = sc,
            capabilities = { caps },
            iceDisconnectGraceMs = 1_000,
            iceRetryBaseBackoffMs = 20,
        ).apply {
            this.engine = engine
            gridKey = "agni"
        }
        val seenEvents = CopyOnWriteArrayList<VoiceEvent>()
        val collector = launch { controller.events.collect { seenEvents += it } }
        yield()

        controller.onRegionEntered("https://sim/seed")
        controller.joinLocal()
        val firstPeer = engine.peers.single()
        val remotePeerId = UUID(91, 92)
        controller.setMicrophoneMuted(true)
        controller.setPeerVolume(remotePeerId, 0.75f)
        assertTrue(controller.microphoneMuted.value)

        // Handover re-offer returns HTTP 500 -> immediate IceConnectionFailed -> automatic re-provision with cached TURN.
        controller.onNetworkHandover()
        eventually { seenEvents.firstOrNull { it == VoiceEvent.IceConnectionFailed } }
        eventually { if (engine.peers.size == 2 && controller.state.value == VoiceSessionState.CONNECTED) Unit else null }
        assertTrue(firstPeer.closed)
        assertEquals("turn:relay.secondlife.io:3478?transport=udp", engine.lastIceServers!!.single().urls.single())

        // Mute state and per-peer volume override survive fallback re-provision.
        val secondPeer = engine.peers[1]
        assertTrue(controller.microphoneMuted.value)
        assertEquals(false, secondPeer.micEnabled)
        assertEquals(0.75f, controller.peerVolumes.value[remotePeerId]!!, 0.001f)
        secondPeer.channel.open()
        secondPeer.channel.incoming("{\"$remotePeerId\":{\"j\":{\"p\":true}}}")
        eventually { secondPeer.channel.sent.firstOrNull { it == SlData.gainFrame(remotePeerId, 0.75f, initialJoin = true) } }

        collector.cancel()
        controller.leave()
        sc.cancel()
    }

    @Test fun handoverGraceTimerExpiryReprovisionsWithCachedIceServers() = runBlocking {
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(parcelReply)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(turnAnswerReply)
                url == "https://sim/signaling" && body.contains("<key>jsep</key>") -> ok(reofferAnswerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(
            http = http,
            scope = sc,
            capabilities = { caps },
            iceDisconnectGraceMs = 100,
            iceRetryBaseBackoffMs = 20,
        ).apply {
            this.engine = engine
            gridKey = "agni"
        }
        val seenEvents = CopyOnWriteArrayList<VoiceEvent>()
        val collector = launch { controller.events.collect { seenEvents += it } }
        yield()

        controller.onRegionEntered("https://sim/seed")
        controller.joinLocal()
        val firstPeer = engine.peers.single()

        // Handover succeeds on signaling, but ICE never reconnects before the 100 ms grace window expires.
        controller.onNetworkHandover()
        eventually { seenEvents.firstOrNull { it == VoiceEvent.IceConnectionFailed } }
        eventually { if (engine.peers.size == 2 && controller.state.value == VoiceSessionState.CONNECTED) Unit else null }
        assertTrue(firstPeer.closed)
        assertEquals("turn:relay.secondlife.io:3478?transport=udp", engine.lastIceServers!!.single().urls.single())

        collector.cancel()
        controller.leave()
        sc.cancel()
    }

    @Test fun resetForGridSwitchPreservesIntentOnSameGridAndClearsOnDifferentGrid() = runBlocking {
        val currentParcel = parcelReplyFor(15, "sip:region-parcel15")
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(currentParcel)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(answerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(http, sc, capabilities = { caps }).apply {
            this.engine = engine
            gridKey = "agni"
        }

        // 1. Spatial voice intent survives involuntary disconnect + same-grid resetForGridSwitch("agni").
        controller.onRegionEntered("https://sim/seed")
        controller.joinLocal()
        assertEquals(1, engine.peers.size)

        controller.onDisconnected(preserveIntent = true)
        eventually { if (engine.peers[0].closed && controller.state.value == VoiceSessionState.IDLE) Unit else null }

        controller.resetForGridSwitch("agni")
        assertEquals("agni", controller.gridKey)
        controller.onRegionEntered("https://sim/seed")
        controller.refreshParcelVoice()
        assertEquals(2, engine.peers.size)
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)

        // 2. Multiagent rejoin intent also survives involuntary disconnect + same-grid resetForGridSwitch("agni").
        controller.joinMultiagent("group-chan-99", "group-cred-99", callLabel = "Builders Call")
        assertEquals(3, engine.peers.size)
        assertEquals("Builders Call", controller.activeCallLabel.value)

        controller.onDisconnected(preserveIntent = true)
        eventually { if (engine.peers[2].closed && controller.state.value == VoiceSessionState.IDLE) Unit else null }

        controller.resetForGridSwitch("agni")
        assertEquals("Builders Call", controller.activeCallLabel.value)
        controller.onRegionEntered("https://sim/seed")
        assertEquals(4, engine.peers.size)
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)

        // 3. Cross-grid resetForGridSwitch("osgrid") clears rejoin intent and active call label immediately.
        controller.onDisconnected(preserveIntent = true)
        eventually { if (engine.peers[3].closed && controller.state.value == VoiceSessionState.IDLE) Unit else null }

        controller.resetForGridSwitch("osgrid")
        assertEquals("osgrid", controller.gridKey)
        assertNull(controller.activeCallLabel.value)
        controller.onRegionEntered("https://sim/seed")
        controller.refreshParcelVoice()
        assertEquals(4, engine.peers.size)
        assertEquals(VoiceSessionState.IDLE, controller.state.value)

        sc.cancel()
    }

    @Test fun eventQueue404ExhaustionPreservesVoiceIntentAndCallMetadataAcrossSameGridReconnect() = runBlocking {
        val eq404Count = AtomicInteger(0)
        val allowEqOk = AtomicBoolean(false)
        val currentParcel = parcelReplyFor(77, "sip:eq404-parcel77")
        val seedCapMap = mapOf(
            "EventQueueGet" to "https://sim/eq",
            "ProvisionVoiceAccountRequest" to "https://sim/provision",
            "ParcelVoiceInfoRequest" to "https://sim/parcelvoice",
            "VoiceSignalingRequest" to "https://sim/signaling",
            "SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc"),
        )
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(seedCapMap)

                url == "https://sim/eq" -> {
                    if (allowEqOk.get()) {
                        delay(500)
                        ok(mapOf("id" to 1, "events" to emptyList<Any>()))
                    } else {
                        eq404Count.incrementAndGet()
                        HttpResponse(404, ByteArray(0))
                    }
                }

                url == "https://sim/parcelvoice" -> ok(currentParcel)

                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())

                url == "https://sim/provision" -> ok(answerReply)

                url == "https://sim/signaling" -> ok(emptyMap())

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val sim = FakeSim("VoiceEq404Sim")
        val viewer = ViewerSession(
            http = http,
            scope = sc,
            eventQueueBaseBackoffMs = 5L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            eventQueueMinHeldPollMs = 0L,
        )
        viewer.voice.engine = engine

        fun makeLogin(seed: String) = LoginResult(
            agentId = sim.agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = "",
            circuitCode = 99,
            simIp = "127.0.0.1",
            simPort = sim.socket.localPort,
            seedCapability = seed,
            firstName = "Test",
            lastName = "Resident",
            regionX = 256000,
            regionY = 256256,
            message = "",
            buddies = emptyList(),
            inventoryRootId = null,
            mfaHash = null,
            raw = emptyMap(),
        )

        try {
            // Connect with EQ temporarily healthy so we can join a multiagent call and populate metadata.
            allowEqOk.set(true)
            viewer.connect(makeLogin("https://sim/seed"), Grid.AGNI)
            eventually { if (viewer.capabilities.value.containsKey("ProvisionVoiceAccountRequest")) Unit else null }
            eventually { if (viewer.voice.availability.value == VoiceAvailability.WebRtc) Unit else null }

            // Start a multiagent call via ViewerSession's active call metadata path.
            val call = ActiveVoiceCall(
                sessionId = UUID.randomUUID(),
                label = "Squad Comms",
                channelInfo = VoiceChannelInfo("sip:squad-chan", "squad-cred"),
                isGroupCall = true,
            )
            // Populate activeMultiagentCall + activeVoiceChannelLabel by joining via reflection-free path:
            // use incoming call invite + acceptIncomingVoiceCall or join via switchToActiveCall after invite.
            viewer.voice.onIncomingCallInvite(
                IncomingVoiceCall(
                    sessionId = call.sessionId,
                    label = call.label,
                    channelInfo = call.channelInfo,
                    isGroupCall = true,
                ),
            )
            assertTrue(viewer.acceptIncomingVoiceCall())
            assertEquals("Squad Comms", viewer.activeVoiceChannelLabel.value)
            assertEquals("Squad Comms", viewer.activeMultiagentCall.value?.label)
            assertEquals(VoiceSessionState.CONNECTED, viewer.voice.state.value)
            assertEquals(1, engine.peers.size)

            // Now simulate EventQueue 404 exhaustion -> involuntary teardown(preserveVoiceIntent = true).
            allowEqOk.set(false)
            eventually(timeoutMs = 10_000) {
                if (viewer.state.value == ConnectionState.DISCONNECTED && eq404Count.get() >= 3) Unit else null
            }

            // Active call metadata must be retained after involuntary EventQueue 404 teardown.
            assertEquals("Squad Comms", viewer.activeVoiceChannelLabel.value)
            assertEquals("Squad Comms", viewer.activeMultiagentCall.value?.label)
            assertEquals(Grid.AGNI.key, viewer.voice.gridKey)

            // Same-grid auto-reconnect must preserve call metadata and automatically rejoin the multiagent call!
            allowEqOk.set(true)
            viewer.connect(makeLogin("https://sim/seed"), Grid.AGNI)
            eventually(timeoutMs = 10_000) {
                if (engine.peers.size == 2 && viewer.voice.state.value == VoiceSessionState.CONNECTED) Unit else null
            }
            assertEquals("Squad Comms", viewer.activeVoiceChannelLabel.value)
            assertEquals("Squad Comms", viewer.activeMultiagentCall.value?.label)

            // Explicit logout clears both metadata flows and voice intent immediately.
            viewer.logout()
            assertNull(viewer.activeVoiceChannelLabel.value)
            assertNull(viewer.activeMultiagentCall.value)
            eventually { if (viewer.voice.state.value == VoiceSessionState.IDLE) Unit else null }

            // Rejoin multiagent call, trigger involuntary EventQueue 404 teardown, then switch grids -> metadata must clear.
            allowEqOk.set(true)
            viewer.connect(makeLogin("https://sim/seed"), Grid.AGNI)
            eventually { if (viewer.capabilities.value.containsKey("ProvisionVoiceAccountRequest")) Unit else null }
            eventually { if (viewer.voice.availability.value == VoiceAvailability.WebRtc) Unit else null }
            viewer.voice.onIncomingCallInvite(
                IncomingVoiceCall(
                    sessionId = call.sessionId,
                    label = call.label,
                    channelInfo = call.channelInfo,
                    isGroupCall = true,
                ),
            )
            assertTrue(viewer.acceptIncomingVoiceCall())
            assertEquals("Squad Comms", viewer.activeVoiceChannelLabel.value)
            assertEquals("Squad Comms", viewer.activeMultiagentCall.value?.label)

            allowEqOk.set(false)
            val eqBeforeSecond404 = eq404Count.get()
            eventually(timeoutMs = 10_000) {
                if (viewer.state.value == ConnectionState.DISCONNECTED && eq404Count.get() >= eqBeforeSecond404 + 3) Unit else null
            }
            assertEquals("Squad Comms", viewer.activeVoiceChannelLabel.value)
            assertEquals("Squad Comms", viewer.activeMultiagentCall.value?.label)

            viewer.setActiveGrid(Grid.OSGRID)
            assertNull(viewer.activeVoiceChannelLabel.value)
            assertNull(viewer.activeMultiagentCall.value)
            assertEquals(Grid.OSGRID.key, viewer.voice.gridKey)
        } finally {
            sim.close()
            sc.cancel()
        }
    }

    @Test fun boundedIceReprovisionRetriesUpToThreeTimesAndStopsWhenOffline() = runBlocking {
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(parcelReply)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(turnAnswerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        var online = true
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(
            http = http,
            scope = sc,
            capabilities = { caps },
            isOnline = { online },
            iceDisconnectGraceMs = 80,
            iceRetryBaseBackoffMs = 30,
        ).apply {
            this.engine = engine
            gridKey = "agni"
        }
        controller.onRegionEntered("https://sim/seed")
        controller.joinLocal()
        assertEquals(1, engine.peers.size)

        // 3 consecutive ICE failures trigger 3 bounded re-provision attempts (total 4 peers).
        for (attempt in 0 until VoiceController.MAX_ICE_REPROVISION_ATTEMPTS) {
            engine.peers[attempt].iceFailed()
            val expectedPeers = attempt + 2
            eventually {
                if (engine.peers.size == expectedPeers && controller.state.value == VoiceSessionState.CONNECTED) Unit else null
            }
        }
        assertEquals(4, engine.peers.size)

        // A 4th consecutive failure exhausts the budget and stops retrying.
        engine.peers[3].iceFailed()
        eventually { if (controller.state.value == VoiceSessionState.FAILED) Unit else null }
        delay(200)
        assertEquals(4, engine.peers.size)

        // When offline, ICE failure does not trigger any re-provision retry.
        controller.joinLocal()
        val offlinePeerIdx = engine.peers.lastIndex
        online = false
        engine.peers[offlinePeerIdx].iceFailed()
        eventually { if (controller.state.value == VoiceSessionState.FAILED) Unit else null }
        delay(150)
        assertEquals(offlinePeerIdx + 1, engine.peers.size)
        controller.leave()
        sc.cancel()
    }

    @Test fun involuntaryDisconnectPreservesSpatialAndMultiagentRejoinIntentWhileExplicitClearsIt() = runBlocking {
        val currentParcel = parcelReplyFor(15, "sip:region-parcel15")
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(currentParcel)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(answerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(http, sc, capabilities = { caps }).apply {
            this.engine = engine
            gridKey = "agni"
        }

        // 1. Spatial voice survives involuntary disconnect and auto-rejoins after reconnect.
        controller.onRegionEntered("https://sim/seed")
        controller.joinLocal()
        assertEquals(1, engine.peers.size)
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)

        controller.onDisconnected(preserveIntent = true)
        eventually { if (engine.peers[0].closed && controller.state.value == VoiceSessionState.IDLE) Unit else null }

        controller.onRegionEntered("https://sim/seed")
        controller.refreshParcelVoice()
        assertEquals(2, engine.peers.size)
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)

        // 2. Multiagent voice survives involuntary disconnect and auto-rejoins on region entry.
        controller.joinMultiagent("group-chan-42", "group-cred-42")
        assertEquals(3, engine.peers.size)
        controller.onDisconnected(preserveIntent = true)
        eventually { if (engine.peers[2].closed && controller.state.value == VoiceSessionState.IDLE) Unit else null }

        controller.onRegionEntered("https://sim/seed")
        assertEquals(4, engine.peers.size)
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
        val lastProvision = bodies(http, "https://sim/provision").last { it["logout"] != true }
        assertEquals("multiagent", lastProvision["channel_type"])
        assertEquals("group-chan-42", lastProvision["channel"])
        assertEquals("group-cred-42", lastProvision["credentials"])

        // 3. Explicit disconnect (logout) clears rejoin intent and leaves voice IDLE after next login.
        controller.onDisconnected(preserveIntent = false)
        eventually { if (engine.peers[3].closed && controller.state.value == VoiceSessionState.IDLE) Unit else null }

        controller.onRegionEntered("https://sim/seed")
        controller.refreshParcelVoice()
        assertEquals(4, engine.peers.size)
        assertEquals(VoiceSessionState.IDLE, controller.state.value)

        // 4. Explicit leave() also clears rejoin intent.
        controller.joinLocal()
        assertEquals(5, engine.peers.size)
        controller.leave()
        controller.onDisconnected(preserveIntent = true)
        controller.onRegionEntered("https://sim/seed")
        controller.refreshParcelVoice()
        assertEquals(5, engine.peers.size)
        assertEquals(VoiceSessionState.IDLE, controller.state.value)
        sc.cancel()
    }

    @Test fun voiceContinuityActiveStaysTrueAcrossTransitionsAndClearsOnLeaveDisabledParcelAndExhaustion() = runBlocking {
        var currentParcel = parcelReplyFor(15, "sip:region-a-parcel15")
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(currentParcel)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(turnAnswerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(
            http = http,
            scope = sc,
            capabilities = { caps },
            iceDisconnectGraceMs = 80,
            iceRetryBaseBackoffMs = 20,
        ).apply {
            this.engine = engine
            gridKey = "agni"
        }

        // Entering a region before joining voice keeps continuity false.
        assertFalse(controller.voiceContinuityActive.value)
        controller.onRegionEntered("https://sim/seed")
        assertFalse(controller.voiceContinuityActive.value)

        // Joining sets voiceContinuityActive to true.
        controller.joinLocal()
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
        assertTrue(controller.voiceContinuityActive.value)

        // Track continuity transitions while crossing regions, switching parcels, and retrying ICE.
        val continuityValues = CopyOnWriteArrayList<Boolean>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            controller.voiceContinuityActive.collect { continuityValues += it }
        }

        // 1. Region crossing tears down old spatial session (transient IDLE) but preserves continuity.
        controller.onRegionEntered("https://sim/seed")
        assertEquals(VoiceSessionState.IDLE, controller.state.value)
        assertTrue("voiceContinuityActive must stay true during region crossing", controller.voiceContinuityActive.value)

        // 2. Parcel channel switch in new region rejoins without dropping continuity.
        currentParcel = parcelReplyFor(22, "sip:region-b-parcel22")
        controller.refreshParcelVoice()
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
        assertTrue(controller.voiceContinuityActive.value)

        // 3. Switching to a different enabled parcel in the same region preserves continuity.
        currentParcel = parcelReplyFor(23, "sip:region-b-parcel23")
        controller.refreshParcelVoice()
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
        assertTrue(controller.voiceContinuityActive.value)

        // 4. ICE reprovision retries keep continuity true across transient FAILED/IDLE/CONNECTING.
        val peerBeforeRetry = engine.peers.lastIndex
        engine.peers[peerBeforeRetry].iceFailed()
        eventually {
            if (engine.peers.size == peerBeforeRetry + 2 && controller.state.value == VoiceSessionState.CONNECTED) {
                Unit
            } else {
                null
            }
        }
        assertTrue("voiceContinuityActive must never dip to false during region/parcel/ICE transitions", continuityValues.all { it })
        collector.cancel()

        // 5. Moving onto a voice-disabled parcel clears continuity immediately.
        currentParcel = parcelReplyFor(24, "")
        controller.refreshParcelVoice()
        assertEquals(VoiceSessionState.IDLE, controller.state.value)
        assertFalse("voiceContinuityActive must clear when parcel voice is disabled", controller.voiceContinuityActive.value)

        // 6. Explicit leave() clears continuity immediately.
        currentParcel = parcelReplyFor(25, "sip:region-b-parcel25")
        controller.refreshParcelVoice()
        assertEquals(VoiceSessionState.CONNECTED, controller.state.value)
        assertTrue(controller.voiceContinuityActive.value)
        controller.leave()
        assertFalse("voiceContinuityActive must clear immediately on leave()", controller.voiceContinuityActive.value)

        // 7. Exhausting MAX_ICE_REPROVISION_ATTEMPTS clears continuity.
        controller.joinLocal()
        assertTrue(controller.voiceContinuityActive.value)
        repeat(VoiceController.MAX_ICE_REPROVISION_ATTEMPTS) {
            val idx = engine.peers.lastIndex
            engine.peers[idx].iceFailed()
            eventually {
                if (engine.peers.size == idx + 2 && controller.state.value == VoiceSessionState.CONNECTED) {
                    Unit
                } else {
                    null
                }
            }
            assertTrue(controller.voiceContinuityActive.value)
        }
        engine.peers.last().iceFailed()
        eventually {
            if (controller.state.value == VoiceSessionState.FAILED && !controller.voiceContinuityActive.value) {
                Unit
            } else {
                null
            }
        }
        assertFalse("voiceContinuityActive must clear after exhausting ICE retries", controller.voiceContinuityActive.value)

        // 8. Explicit disconnect (preserveIntent = false) clears continuity immediately.
        controller.joinLocal()
        assertTrue(controller.voiceContinuityActive.value)
        controller.onDisconnected(preserveIntent = false)
        assertFalse(controller.voiceContinuityActive.value)

        sc.cancel()
    }

    @Test fun offlineIceFailureDefersRecoveryUntilOnlineNetworkHandoverAndClearsOnRegionSwitchOrLeave() = runBlocking {
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))
                url == "https://sim/parcelvoice" -> ok(parcelReply)
                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())
                url == "https://sim/provision" -> ok(turnAnswerReply)
                url == "https://sim/signaling" -> ok(emptyMap())
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        var online = true
        val sc = scope()
        val engine = FakeEngine()
        val controller = VoiceController(
            http = http,
            scope = sc,
            capabilities = { caps },
            isOnline = { online },
            iceDisconnectGraceMs = 80,
            iceRetryBaseBackoffMs = 60,
        ).apply {
            this.engine = engine
            gridKey = "agni"
        }

        controller.onRegionEntered("https://sim/seed")
        controller.joinLocal()
        assertEquals(1, engine.peers.size)
        assertTrue(controller.voiceContinuityActive.value)

        // 1. IceConnectionFailed while offline: no retry scheduled, continuity stays true.
        online = false
        engine.peers[0].iceFailed()
        eventually { if (controller.state.value == VoiceSessionState.FAILED) Unit else null }
        delay(120)
        assertEquals("Offline ICE failure must not spin retries", 1, engine.peers.size)
        assertTrue("voiceContinuityActive must stay true while offline handover recovery is pending", controller.voiceContinuityActive.value)

        // Calling onNetworkHandover() while still offline must do nothing.
        controller.onNetworkHandover()
        delay(80)
        assertEquals(1, engine.peers.size)

        // Coming back online and calling onNetworkHandover() reprovisions the channel to CONNECTED.
        online = true
        controller.onNetworkHandover()
        eventually {
            if (engine.peers.size == 2 && controller.state.value == VoiceSessionState.CONNECTED) {
                Unit
            } else {
                null
            }
        }
        assertTrue(controller.voiceContinuityActive.value)

        // 2. iceRetryJob waking up offline defers recovery instead of dropping the call.
        engine.peers[1].iceFailed()
        // Drop offline during the 60ms retry backoff before iceRetryJob wakes up.
        delay(15)
        online = false
        delay(120)
        assertEquals("Retry job waking up offline must not launch joinInternal", 2, engine.peers.size)
        assertTrue(controller.voiceContinuityActive.value)

        online = true
        controller.onNetworkHandover()
        eventually {
            if (engine.peers.size == 3 && controller.state.value == VoiceSessionState.CONNECTED) {
                Unit
            } else {
                null
            }
        }

        // 3. Explicit leave() clears pending offline recovery so returning online never rejoins.
        online = false
        engine.peers[2].iceFailed()
        eventually { if (controller.state.value == VoiceSessionState.FAILED) Unit else null }
        controller.leave()
        assertFalse(controller.voiceContinuityActive.value)
        online = true
        controller.onNetworkHandover()
        delay(100)
        assertEquals("Pending offline recovery must be cleared by leave()", 3, engine.peers.size)

        // 4. Region switch clears stale pending offline recovery.
        controller.joinLocal()
        assertEquals(4, engine.peers.size)
        online = false
        engine.peers[3].iceFailed()
        eventually { if (controller.state.value == VoiceSessionState.FAILED) Unit else null }
        controller.onRegionEntered("https://sim/seed")
        online = true
        controller.onNetworkHandover()
        delay(100)
        assertEquals("Stale pending offline recovery must not rejoin after region switch", 4, engine.peers.size)

        controller.leave()
        sc.cancel()
    }

    @Test fun slowReofferResetsPostReofferIceDisconnectGraceTimerAfterSetRemoteDescription() = runBlocking {
        val reofferDelayMs = 200L
        val graceMs = 300L
        val http = FakeHttp { url, body ->
            when {
                url == "https://sim/seed" -> ok(mapOf("SimulatorFeatures" to mapOf("VoiceServerType" to "webrtc")))

                url == "https://sim/parcelvoice" -> ok(parcelReply)

                url == "https://sim/provision" && body.contains("logout") -> ok(emptyMap())

                url == "https://sim/provision" -> ok(answerReply)

                url == "https://sim/signaling" && body.contains("<key>jsep</key>") -> {
                    delay(reofferDelayMs)
                    ok(reofferAnswerReply)
                }

                url == "https://sim/signaling" -> ok(emptyMap())

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val engine = FakeEngine()
        val sc = scope()
        val s = VoiceChannelSession(
            signaling = VoiceSignaling(http),
            caps = { caps },
            engine = engine,
            parentScope = sc,
            gridKey = { "agni" },
            trickleFlushIntervalMs = 20,
            spatialIntervalMs = 20,
            iceDisconnectGraceMs = graceMs,
            iceGatheringTimeoutMs = 500,
        )

        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val peer = engine.peers.single()
        peer.iceConnected()

        // Trigger handover where signaling.reoffer takes 200 ms of the 300 ms grace window.
        s.onNetworkHandover()
        eventually {
            if (peer.remoteSdp?.replace("\r\n", "\n") == REOFFER_ANSWER_SDP.replace("\r\n", "\n")) {
                Unit
            } else {
                null
            }
        }

        // Wait 180 ms after setRemoteDescription (~380 ms since onNetworkHandover > 300 ms).
        // Without resetting the grace timer post-reoffer, the session would already have FAILED.
        delay(180)
        assertEquals(
            "Post-reoffer ICE checks must receive the full grace window after setRemoteDescription",
            VoiceSessionState.CONNECTED,
            s.state.value,
        )

        // ICE connects within the fresh post-reoffer grace window -> session stays CONNECTED.
        peer.iceConnected()
        delay(250)
        assertEquals(VoiceSessionState.CONNECTED, s.state.value)

        s.leave()
        sc.cancel()
    }

    @Test fun leaveCancelsBackgroundCoroutinesBeforeClosingPeer() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val events = CopyOnWriteArrayList<String>()
        val restartStarted = CompletableDeferred<Unit>()
        val restartGate = CompletableDeferred<String>()
        engine.configure = { peer ->
            peer.suspendOfferHook = { iceRestart ->
                if (!iceRestart) {
                    OFFER_SDP
                } else {
                    restartStarted.complete(Unit)
                    try {
                        restartGate.await()
                    } finally {
                        events += "restartOfferCancelled"
                    }
                }
            }
            peer.channel.onClose = { events += "channelClosed" }
            peer.onClose = { events += "peerClosed" }
        }
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val peer = engine.peers.single()
        peer.channel.open()
        eventually { peer.channel.sent.firstOrNull { it == "{\"j\":{\"p\":true}}" } }

        // Start a background ICE restart coroutine and wait until it is suspended in createOffer().
        s.onNetworkHandover()
        restartStarted.await()

        s.leave()
        assertEquals(VoiceSessionState.CLOSED, s.state.value)
        assertTrue(peer.channel.closed)
        assertTrue(peer.closed)

        val cancelledIdx = events.indexOf("restartOfferCancelled")
        val channelClosedIdx = events.indexOf("channelClosed")
        val peerClosedIdx = events.indexOf("peerClosed")
        assertTrue("Expected restartOfferCancelled before channelClosed, events=$events", cancelledIdx in 0 until channelClosedIdx)
        assertTrue("Expected channelClosed before peerClosed, events=$events", channelClosedIdx < peerClosedIdx)
        sc.cancel()
    }

    @Test fun iceFailureCancelsBackgroundCoroutinesBeforeClosingPeer() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val events = CopyOnWriteArrayList<String>()
        val restartStarted = CompletableDeferred<Unit>()
        val restartGate = CompletableDeferred<String>()
        engine.configure = { peer ->
            peer.suspendOfferHook = { iceRestart ->
                if (!iceRestart) {
                    OFFER_SDP
                } else {
                    restartStarted.complete(Unit)
                    try {
                        restartGate.await()
                    } finally {
                        events += "restartOfferCancelled"
                    }
                }
            }
            peer.channel.onClose = { events += "channelClosed" }
            peer.onClose = { events += "peerClosed" }
        }
        val s = session(http, engine, sc)
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val peer = engine.peers.single()
        peer.channel.open()

        // Start an in-flight ICE restart coroutine, then trigger ICE failure from the engine callback.
        s.onNetworkHandover()
        restartStarted.await()
        peer.iceFailed()

        eventually { if (peer.closed && s.state.value == VoiceSessionState.FAILED) Unit else null }
        eventually { bodies(http, "https://sim/provision").firstOrNull { it["logout"] == true } }

        val cancelledIdx = events.indexOf("restartOfferCancelled")
        val channelClosedIdx = events.indexOf("channelClosed")
        val peerClosedIdx = events.indexOf("peerClosed")
        assertTrue("Expected restartOfferCancelled before channelClosed, events=$events", cancelledIdx in 0 until channelClosedIdx)
        assertTrue("Expected channelClosed before peerClosed, events=$events", channelClosedIdx < peerClosedIdx)
        sc.cancel()
    }

    @Test fun iceDisconnectGraceTimeoutCompletesTeardownInsideNonCancellable() = runBlocking {
        val http = http()
        val engine = FakeEngine()
        val sc = scope()
        val restartGate = CompletableDeferred<String>()
        engine.configure = { peer ->
            peer.suspendOfferHook = { iceRestart ->
                if (!iceRestart) OFFER_SDP else restartGate.await()
            }
        }
        val s = VoiceChannelSession(
            signaling = VoiceSignaling(http),
            caps = { caps },
            engine = engine,
            parentScope = sc,
            gridKey = { "agni" },
            trickleFlushIntervalMs = 20,
            spatialIntervalMs = 20,
            iceDisconnectGraceMs = 40,
        )
        s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
        val peer = engine.peers.single()

        // Disconnect starts the grace timer; when the grace timer itself calls handleIceFailure(),
        // NonCancellable must keep logout and closePeer() alive after cancelling sibling coroutines.
        peer.iceDisconnected()
        eventually { if (peer.closed && s.state.value == VoiceSessionState.FAILED) Unit else null }
        val logouts = bodies(http, "https://sim/provision").filter { it["logout"] == true }
        assertEquals(1, logouts.size)
        assertTrue(peer.channel.closed)
        assertTrue(peer.closed)
        sc.cancel()
    }

    @Test fun concurrentControlsDuringLeaveAndIceFailureAreSafe() = runBlocking {
        val target = UUID(71, 72)

        // 1. Concurrent controls during leave() with a channel that throws after close().
        run {
            val http = http()
            val engine = FakeEngine()
            val sc = scope()
            val s = session(http, engine, sc)
            s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
            val peer = engine.peers.single()
            peer.channel.throwAfterClose = true
            peer.channel.open()

            val stopHammer = AtomicBoolean(false)
            val errors = CopyOnWriteArrayList<Throwable>()
            val hammer = launch(Dispatchers.Default) {
                var toggle = false
                while (!stopHammer.get()) {
                    try {
                        toggle = !toggle
                        s.setPeerMuted(target, toggle)
                        s.setPeerVolume(target, if (toggle) 0.5f else 0.8f, initialJoin = false)
                        s.setPrimary(toggle)
                        s.setMicrophoneEnabled(toggle)
                    } catch (t: Throwable) {
                        errors += t
                    }
                }
            }
            delay(15)
            s.leave()
            delay(15)
            stopHammer.set(true)
            hammer.join()

            // Calls after teardown must also remain safe.
            s.setPeerMuted(target, true)
            s.setPeerVolume(target, 0.25f, initialJoin = false)
            s.setPrimary(false)

            assertTrue("Unexpected errors during leave(): $errors", errors.isEmpty())
            assertEquals(VoiceSessionState.CLOSED, s.state.value)
            assertTrue(peer.closed)
            sc.cancel()
        }

        // 2. Concurrent controls during handleIceFailure() with a channel that throws after close().
        run {
            val http = http()
            val engine = FakeEngine()
            val sc = scope()
            val s = session(http, engine, sc)
            s.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
            val peer = engine.peers.single()
            peer.channel.throwAfterClose = true
            peer.channel.open()

            val stopHammer = AtomicBoolean(false)
            val errors = CopyOnWriteArrayList<Throwable>()
            val hammer = launch(Dispatchers.Default) {
                var toggle = false
                while (!stopHammer.get()) {
                    try {
                        toggle = !toggle
                        s.setPeerMuted(target, toggle)
                        s.setPeerVolume(target, if (toggle) 0.3f else 0.9f, initialJoin = false)
                        s.setPrimary(toggle)
                    } catch (t: Throwable) {
                        errors += t
                    }
                }
            }
            delay(15)
            peer.iceFailed()
            eventually { if (peer.closed && s.state.value == VoiceSessionState.FAILED) Unit else null }
            delay(15)
            stopHammer.set(true)
            hammer.join()

            assertTrue("Unexpected errors during handleIceFailure(): $errors", errors.isEmpty())
            assertEquals(VoiceSessionState.FAILED, s.state.value)
            assertTrue(peer.closed)
            sc.cancel()
        }
    }
    companion object {
        private const val ANSWER_SDP = "v=0\r\no=- 2 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\n"
        private const val REOFFER_ANSWER_SDP = "v=0\r\no=- 3 3 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/2\r\na=ice-ufrag:newufrag\r\n"
        private const val OFFER_SDP = "v=0\r\no=- 1 1 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n" +
            "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/1\r\na=fmtp:111 minptime=10;useinbandfec=1\r\n" +
            "m=application 9 DTLS/SCTP 5000\r\na=sctp-port:5000\r\n"
        private const val RESTART_OFFER_SDP = "v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n" +
            "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=rtpmap:111 opus/48000/1\r\na=fmtp:111 minptime=10;useinbandfec=1\r\na=ice-ufrag:restart1\r\n" +
            "m=application 9 DTLS/SCTP 5000\r\na=sctp-port:5000\r\n"
    }
}
