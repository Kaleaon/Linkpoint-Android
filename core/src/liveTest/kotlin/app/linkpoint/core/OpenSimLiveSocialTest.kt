package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.*
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Two avatars on a REAL OpenSim: radar, instant messages, friend requests and teleport offers. Needs the second account
 * (OPENSIM_USER2 / OPENSIM_PASSWORD2, created by `tools/opensim/live.py`); skipped without it.
 */
class OpenSimLiveSocialTest {
    private val url: String? = System.getenv("OPENSIM_LOGIN_URL")
    private val user1 = System.getenv("OPENSIM_USER") ?: "Linky Tester"
    private val pass1 = System.getenv("OPENSIM_PASSWORD") ?: "testpass1"
    private val user2 = System.getenv("OPENSIM_USER2")
    private val pass2 = System.getenv("OPENSIM_PASSWORD2")
    private val home = "Test Isle"
    private val neighbour = "Neighbour Isle"

    private suspend fun <T> eventually(timeoutMs: Long = 45_000, what: String, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(100)
        }
        throw AssertionError("timed out waiting for $what")
    }

    private class Who(val name: String, val scope: CoroutineScope, val s: ViewerSession, val loginNanos: Long)

    private suspend fun enter(name: String, pw: String, start: String = "uri:$home&128&128&40"): Who {
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val s = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        val end = System.currentTimeMillis() + 120_000
        var loginStartNs: Long
        while (true) {
            loginStartNs = System.nanoTime()
            try {
                s.connect(LoginClient.login(http, LoginRequest(Grid("opensim-local", "Local OpenSim", url!!), name, pw, start = start, deviceId = "live-social-$name")))
                break
            } catch (e: LoginFailure) {
                if (!e.message.contains("already logged in") || System.currentTimeMillis() > end) throw e
                delay(3000)
            }
        }
        eventually(what = "$name: region handshake") { s.region.value?.takeIf { !it.name.isNullOrEmpty() } }
        val loginNanos = (System.nanoTime() - loginStartNs).coerceAtLeast(1L)
        return Who(name, scope, s, loginNanos)
    }

    private suspend fun Who.leave() {
        val leftNonHomeRegion = s.region.value?.name?.let { it != home } ?: false
        val _ = runCatching { s.logout() }
        scope.cancel()
        // OpenSim 0.9.3.0 finishes presence/child-agent teardown asynchronously after LogoutReply.
        delay(if (leftNonHomeRegion) 2_000L else 1_000L)
    }

    /** Both avatars in the home region; always logged out afterwards, recording live-latency metrics. */
    private fun pair(
        testName: String,
        body: suspend (Who, Who, LiveLatencyRecorder) -> Any?,
    ): Unit = runBlocking {
        assumeTrue("OPENSIM_LOGIN_URL not set", !url.isNullOrBlank())
        assumeTrue("second account not configured (OPENSIM_USER2)", !user2.isNullOrBlank() && !pass2.isNullOrBlank())
        val recorder = LiveLatencyRecorder(suite = "OpenSimLiveSocialTest", testName = testName)
        val a = enter(user1, pass1)
        val b =
            try {
                enter(user2!!, pass2!!)
            } catch (e: Throwable) {
                a.leave()
                throw e
            }
        recorder.recordOperationNanos(
            "social_pair_login",
            (a.loginNanos + b.loginNanos).coerceAtLeast(1L),
            recorder.budgets.loginMs * 2,
        )
        try {
            val _ = body(a, b, recorder)
            recorder.recordCircuit(a.s.currentCircuit)
        } finally {
            b.leave()
            a.leave()
            val _ = recorder.writeReportIfNeeded()
        }
        val _ = recorder.finishAndEnforce()
    }

    @Test fun theOtherAvatarShowsUpOnTheRadarWithItsName() = pair("theOtherAvatarShowsUpOnTheRadarWithItsName") { a, b, recorder ->
        val seen =
            recorder.measure("radar_presence", recorder.budgets.objectStreamingMs) {
                eventually(what = "${b.name} on ${a.name}'s radar") { a.s.nearby.value.firstOrNull { it.id == b.s.selfId } }
            }
        println("LIVE radar: sees the other avatar, distance=${seen.distance?.let { "%.1f".format(it) }}, name known=${seen.name != null}")
        val named =
            recorder.measure("radar_name_resolve", recorder.budgets.objectStreamingMs) {
                eventually(what = "radar name resolved") { a.s.nearby.value.firstOrNull { it.id == b.s.selfId && it.name != null } }
            }
        assertEquals(b.name, named.name)
        // and the other way round
        val _ =
            recorder.measure("radar_reciprocal", recorder.budgets.objectStreamingMs) {
                eventually(what = "${a.name} on ${b.name}'s radar") { b.s.nearby.value.firstOrNull { it.id == a.s.selfId } }
            }
    }

    @Test fun instantMessagesTravelBothWays() = pair("instantMessagesTravelBothWays") { a, b, recorder ->
        val got =
            recorder.measure("im_send_a_to_b", recorder.budgets.chatEchoMs) {
                a.s.sendInstantMessage(b.s.selfId!!, "hello from A ${System.nanoTime()}")
                eventually(what = "IM arriving at B") { b.s.chat.value.firstOrNull { it.kind == ChatKind.IM && it.text.startsWith("hello from A") } }
            }
        assertEquals(a.name, got.fromName)
        val _ =
            recorder.measure("im_reply_b_to_a", recorder.budgets.chatEchoMs) {
                b.s.sendInstantMessage(a.s.selfId!!, "reply from B")
                eventually(what = "IM reply arriving at A") { a.s.chat.value.firstOrNull { it.kind == ChatKind.IM && it.text == "reply from B" && !it.outgoing } }
            }
        println("LIVE IM exchanged both ways")
    }

    @Test fun aFriendRequestIsOfferedAcceptedAndBothSidesBecomeFriends() = pair("aFriendRequestIsOfferedAcceptedAndBothSidesBecomeFriends") { a, b, recorder ->
        val offer =
            recorder.measure("friend_offer_delivery", recorder.budgets.chatEchoMs) {
                a.s.sendFriendRequest(b.s.selfId!!, "friends?")
                eventually(what = "friend offer arriving at B") { b.s.offers.value.filterIsInstance<PendingOffer.Friend>().firstOrNull() }
            }
        assertEquals(a.name, offer.fromName)
        val _ =
            recorder.measure("friend_accept_sync", recorder.budgets.chatEchoMs) {
                b.s.acceptOffer(offer)
                assertTrue(b.s.offers.value.isEmpty())
                val _ = eventually(what = "A told the request was accepted") { a.s.chat.value.firstOrNull { it.text.contains("accepted your friendship") } }
                eventually(what = "B in A's friend list") { a.s.friends.value.firstOrNull { it.id == b.s.selfId } }
            }
        println("LIVE friendship formed; A's friends=${a.s.friends.value.size}")
    }

    @Test fun aTeleportOfferBringsTheOtherAvatarOverTheRegionBorder() = pair("aTeleportOfferBringsTheOtherAvatarOverTheRegionBorder") { a, b, recorder ->
        assumeTrue("OPENSIM_NEIGHBOUR not set", System.getenv("OPENSIM_NEIGHBOUR") == neighbour)
        val _ =
            recorder.measure("teleport_to_neighbour", recorder.budgets.interRegionTeleportMs) {
                b.s.teleport(neighbour, 128f, 128f, 40f)
                eventually(60_000, "B arrives in $neighbour") { b.s.region.value?.takeIf { it.name == neighbour } }
            }
        val lure =
            recorder.measure("teleport_offer_delivery", recorder.budgets.chatEchoMs) {
                a.s.offerTeleport(b.s.selfId!!, "come to the home region")
                eventually(what = "lure arriving at B") { b.s.offers.value.filterIsInstance<PendingOffer.Lure>().firstOrNull() }
            }
        assertEquals(a.name, lure.fromName)
        val _ =
            recorder.measure("teleport_offer_arrival", recorder.budgets.interRegionTeleportMs) {
                b.s.acceptOffer(lure)
                val _ = eventually(60_000, "B teleported to A in $home") { b.s.region.value?.takeIf { it.name == home } }
                eventually(what = "A sees B again") { a.s.nearby.value.firstOrNull { it.id == b.s.selfId } }
            }
        println("LIVE teleport offer accepted: B crossed to A's region")
    }

    @Test fun anotherResidentsProfileIsAnswered() = pair("anotherResidentsProfileIsAnswered") { a, b, recorder ->
        assumeTrue("profile service not enabled", System.getenv("OPENSIM_PROFILES") == "1")
        val p =
            recorder.measure("profile_request", recorder.budgets.inventoryFetchMs) {
                a.s.requestProfile(b.s.selfId!!)
            }
        println("LIVE other avatar's profile answered=${p != null}")
        assertNotNull(p)
        assertEquals(b.s.selfId, p!!.id)
    }
}
