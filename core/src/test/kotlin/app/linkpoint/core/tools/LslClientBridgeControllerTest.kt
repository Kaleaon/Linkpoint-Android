package app.linkpoint.core.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LslClientBridgeControllerTest {

    private val agentId = UUID.fromString("12345678-9abc-def0-1234-56789abcdef0")
    private val otherOwnerId = UUID.fromString("fedcba98-7654-3210-fedc-ba9876543210")
    private val bridgeObjectId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

    @Test
    fun deriveBridgeChannelIsDeterministicAndStrictlyNegative() {
        val channel1 = LslClientBridgeController.deriveBridgeChannel(agentId)
        val channel2 = LslClientBridgeController.deriveBridgeChannel(agentId)
        assertEquals(channel1, channel2)
        // First 7 hex digits of "12345678-..." are 0x1234567 = 19088743 -> -19088743.
        assertEquals(-0x1234567, channel1)
        assertTrue("Bridge channel must be strictly negative", channel1 < 0)
        assertNotEquals(0, channel1)
    }

    @Test
    fun deriveBridgeChannelNeverReturnsZeroEvenForZeroPrefixUuid() {
        val zeroPrefixUuid = UUID.fromString("00000000-1111-2222-3333-444444444444")
        val channel = LslClientBridgeController.deriveBridgeChannel(zeroPrefixUuid)
        assertTrue("Bridge channel must never be 0", channel < 0)
        assertEquals(-1, channel)
    }

    @Test
    fun handshakeConnectsOnOwnerVerifiedFirestormFrameAndFiltersFromChat() {
        var nowMs = 1_000L
        val sent = mutableListOf<Pair<Int, String>>()
        val controller = LslClientBridgeController(
            clock = { nowMs },
            commandThrottleMs = 250L,
            onSendCommand = { ch, msg -> sent += ch to msg },
        )

        controller.onSessionConnected(agentId)
        assertEquals(LslBridgeConnectionState.CONNECTING, controller.status.value.connectionState)
        assertEquals(1, sent.size)
        val expectedChannel = LslClientBridgeController.deriveBridgeChannel(agentId)
        assertEquals(expectedChannel, sent[0].first)
        assertTrue("Probe must never use channel 0", sent[0].first < 0)
        assertTrue(sent[0].second.endsWith("|lslBridgeVersion"))

        val filtered = controller.handleOwnerSay(
            sourceId = bridgeObjectId,
            fromName = "#Firestorm LSL Bridge v2.27",
            ownerId = agentId,
            message = "<bridgeURL>https://simhost.example/cap/123</bridgeURL><bridgeAuth>ok</bridgeAuth><bridgeVer>2.27</bridgeVer>",
        )
        assertTrue("Bridge protocol frame must be filtered from local chat", filtered)
        val snap = controller.status.value
        assertEquals(LslBridgeConnectionState.CONNECTED, snap.connectionState)
        assertEquals(bridgeObjectId, snap.bridgeObjectId)
        assertEquals("#Firestorm LSL Bridge v2.27", snap.bridgeObjectName)
        assertEquals("2.27", snap.bridgeVersion)
        assertNull(snap.unavailableReason)
    }

    @Test
    fun nonOwnerSpoofedBridgeFrameIsRejectedWithoutChangingState() {
        val controller = LslClientBridgeController()
        controller.onSessionConnected(agentId)
        assertEquals(LslBridgeConnectionState.CONNECTING, controller.status.value.connectionState)

        val acceptedFromOther = controller.handleOwnerSay(
            sourceId = bridgeObjectId,
            fromName = "#Firestorm LSL Bridge v2.27",
            ownerId = otherOwnerId,
            message = "<bridgeVer>2.27</bridgeVer>",
        )
        assertFalse("Non-owner spoof must not be accepted as bridge traffic", acceptedFromOther)
        assertEquals(LslBridgeConnectionState.CONNECTING, controller.status.value.connectionState)
        assertNull(controller.status.value.bridgeObjectId)

        val acceptedFromNullOwner = controller.handleOwnerSay(
            sourceId = bridgeObjectId,
            fromName = "#Firestorm LSL Bridge v2.27",
            ownerId = UUID(0L, 0L),
            message = "<bridgeMoveLock>1</bridgeMoveLock>",
        )
        assertFalse("Null-owner spoof must not be accepted", acceptedFromNullOwner)
        assertFalse(controller.status.value.moveLockActive)
    }

    @Test
    fun malformedOwnerPayloadIsFilteredSafelyWithoutCorruptingState() {
        val controller = LslClientBridgeController()
        controller.onSessionConnected(agentId)

        val filteredTruncated = controller.handleOwnerSay(
            sourceId = bridgeObjectId,
            fromName = "#Firestorm LSL Bridge v2.27",
            ownerId = agentId,
            message = "<bridgeVer>2.27",
        )
        assertTrue("Malformed owner bridge frame should still be suppressed from chat", filteredTruncated)
        assertEquals(LslBridgeConnectionState.CONNECTING, controller.status.value.connectionState)

        val filteredBadMoveLock = controller.handleOwnerSay(
            sourceId = bridgeObjectId,
            fromName = "#Firestorm LSL Bridge v2.27",
            ownerId = agentId,
            message = "<bridgeMoveLock>invalid_value</bridgeMoveLock>",
        )
        assertTrue(filteredBadMoveLock)
        assertEquals(LslBridgeConnectionState.CONNECTING, controller.status.value.connectionState)
        assertFalse(controller.status.value.moveLockActive)
    }

    @Test
    fun normalOwnerSayChatPassesThroughUnfiltered() {
        val controller = LslClientBridgeController()
        controller.onSessionConnected(agentId)

        val filtered = controller.handleOwnerSay(
            sourceId = bridgeObjectId,
            fromName = "My HUD",
            ownerId = agentId,
            message = "Welcome back! <status>ready</status>",
        )
        assertFalse("Ordinary llOwnerSay chat must not be swallowed", filtered)
    }

    @Test
    fun flightAssistBoostsAboveCeilingAndRespectsLandingSitAndRlva() {
        var nowMs = 1_000L
        val sent = mutableListOf<Pair<Int, String>>()
        val controller = LslClientBridgeController(
            clock = { nowMs },
            commandThrottleMs = 200L,
            onSendCommand = { ch, msg -> sent += ch to msg },
        )

        controller.onSessionConnected(agentId)
        val _ = controller.handleOwnerSay(bridgeObjectId, "#Firestorm LSL Bridge v2.27", agentId, "<bridgeVer>2.27</bridgeVer>")
        sent.clear()

        controller.setFlightAssistEnabled(true)
        // Below 180m: normal flight does not trigger bridge boost yet.
        controller.onFlightStateChanged(isFlying = true, isSeated = false, rlvaCanFly = true, altitudeMeters = 50f)
        assertFalse(controller.status.value.flightAssistBoostActive)
        assertTrue(sent.isEmpty())

        // Climb above simulator ceiling (250m -> 1500m -> 4096m): boost engages on negative channel.
        nowMs += 300L
        controller.onAltitudeChanged(altitudeMeters = 250f, isFlying = true, isSeated = false, rlvaCanFly = true)
        assertTrue(controller.status.value.flightAssistBoostActive)
        assertEquals(1, sent.size)
        assertTrue(sent[0].first < 0)
        assertTrue(sent[0].second.contains("|lslFlightAssist|1.00"))

        // Still flying at 1500m: deduplicated (no duplicate spam).
        nowMs += 300L
        controller.onAltitudeChanged(altitudeMeters = 1500f, isFlying = true, isSeated = false, rlvaCanFly = true)
        assertEquals(1, sent.size)
        assertTrue(controller.status.value.flightAssistBoostActive)

        // RLVa restricts flight: boost must immediately turn off.
        nowMs += 300L
        controller.onFlightStateChanged(isFlying = true, isSeated = false, rlvaCanFly = false, altitudeMeters = 1500f)
        assertFalse(controller.status.value.flightAssistBoostActive)
        assertEquals(2, sent.size)
        assertTrue(sent[1].second.endsWith("|lslFlightAssist|0"))

        // RLVa allows again, boost re-engages, then landing (isFlying=false) turns it off cleanly.
        nowMs += 300L
        controller.onFlightStateChanged(isFlying = true, isSeated = false, rlvaCanFly = true, altitudeMeters = 1500f)
        assertTrue(controller.status.value.flightAssistBoostActive)
        nowMs += 300L
        controller.onFlightStateChanged(isFlying = false, isSeated = false, rlvaCanFly = true, altitudeMeters = 1500f)
        assertFalse(controller.status.value.flightAssistBoostActive)
        assertTrue(sent.last().second.endsWith("|lslFlightAssist|0"))

        // Sitting must never allow boost.
        nowMs += 300L
        controller.onFlightStateChanged(isFlying = true, isSeated = true, rlvaCanFly = true, altitudeMeters = 1500f)
        assertFalse(controller.status.value.flightAssistBoostActive)
    }

    @Test
    fun moveLockSendsNegativeChannelCommandsSupportsAutoReleaseAndThrottling() {
        var nowMs = 1_000L
        val sent = mutableListOf<Pair<Int, String>>()
        val controller = LslClientBridgeController(
            clock = { nowMs },
            commandThrottleMs = 250L,
            onSendCommand = { ch, msg -> sent += ch to msg },
        )

        controller.onSessionConnected(agentId)
        val _ = controller.handleOwnerSay(bridgeObjectId, "#Firestorm LSL Bridge v2.27", agentId, "<bridgeVer>2.27</bridgeVer>")
        sent.clear()

        // Enable MoveLock -> sends lslMoveLock|1 on negative channel.
        controller.setMoveLockEnabled(true)
        assertTrue(controller.status.value.moveLockActive)
        assertEquals(1, sent.size)
        assertTrue(sent[0].first < 0)
        assertTrue(sent[0].second.endsWith("|lslMoveLock|1"))

        // Rapid movement spam within throttle window is throttled (no simulator chat flood).
        nowMs += 50L
        controller.onIntentionalMovementChanged(isMoving = true, isSeated = false)
        assertEquals("Rapid command within throttle window must be suppressed", 1, sent.size)
        assertTrue(controller.status.value.moveLockTemporarilyReleased)

        // After throttle window elapses, flushing sends the coalesced unlock command.
        nowMs += 300L
        controller.flushPendingCommands()
        assertEquals(2, sent.size)
        assertTrue(sent[1].second.endsWith("|lslMoveLock|0"))
        assertFalse(controller.status.value.moveLockActive)

        // Stopping movement re-locks after throttle window.
        nowMs += 300L
        controller.onIntentionalMovementChanged(isMoving = false, isSeated = false)
        assertEquals(3, sent.size)
        assertTrue(sent[2].second.endsWith("|lslMoveLock|1"))
        assertTrue(controller.status.value.moveLockActive)
        assertFalse(controller.status.value.moveLockTemporarilyReleased)

        // Toggling MoveLock off unlocks cleanly.
        nowMs += 300L
        controller.setMoveLockEnabled(false)
        assertEquals(4, sent.size)
        assertTrue(sent[3].second.endsWith("|lslMoveLock|0"))
        assertFalse(controller.status.value.moveLockEnabled)
        assertFalse(controller.status.value.moveLockActive)
    }

    @Test
    fun noScriptParcelDegradesGracefullyAndRecoversWhenScriptsReEnabled() {
        var nowMs = 1_000L
        val sent = mutableListOf<Pair<Int, String>>()
        val controller = LslClientBridgeController(
            clock = { nowMs },
            commandThrottleMs = 200L,
            onSendCommand = { ch, msg -> sent += ch to msg },
        )

        controller.onSessionConnected(agentId, parcelAllowsScripts = true)
        val _ = controller.handleOwnerSay(bridgeObjectId, "#Firestorm LSL Bridge v2.27", agentId, "<bridgeVer>2.27</bridgeVer>")
        assertEquals(LslBridgeConnectionState.CONNECTED, controller.status.value.connectionState)
        sent.clear()

        // Enter no-script parcel -> UNAVAILABLE with NO_SCRIPT_PARCEL, no commands sent.
        controller.onParcelScriptsChanged(allowsScripts = false)
        assertEquals(LslBridgeConnectionState.UNAVAILABLE, controller.status.value.connectionState)
        assertEquals(LslBridgeUnavailableReason.NO_SCRIPT_PARCEL, controller.status.value.unavailableReason)
        assertTrue(controller.status.value.isNoScriptParcel)

        nowMs += 500L
        controller.setFlightAssistEnabled(true)
        controller.onFlightStateChanged(isFlying = true, isSeated = false, rlvaCanFly = true, altitudeMeters = 500f)
        assertTrue("No commands may be sent in no-script parcel", sent.isEmpty())
        assertFalse(controller.status.value.flightAssistBoostActive)

        // Leave no-script parcel -> automatically re-probes bridge.
        nowMs += 500L
        controller.onParcelScriptsChanged(allowsScripts = true)
        assertEquals(LslBridgeConnectionState.CONNECTING, controller.status.value.connectionState)
        assertEquals(1, sent.size)
        assertTrue(sent[0].second.endsWith("|lslBridgeVersion"))
    }

    @Test
    fun syncLocomotionStateReleasesMoveLockOnSitWhenNotFlyingAndReEngagesOnStandUp() {
        var nowMs = 1_000L
        val sent = mutableListOf<Pair<Int, String>>()
        val controller = LslClientBridgeController(
            clock = { nowMs },
            commandThrottleMs = 200L,
            onSendCommand = { ch, msg -> sent += ch to msg },
        )

        controller.onSessionConnected(agentId)
        val _ = controller.handleOwnerSay(bridgeObjectId, "#Firestorm LSL Bridge v2.27", agentId, "<bridgeVer>2.27</bridgeVer>")
        sent.clear()

        controller.setMoveLockEnabled(true)
        assertTrue(controller.status.value.moveLockActive)
        assertEquals(1, sent.size)
        assertTrue(sent[0].second.endsWith("|lslMoveLock|1"))

        // Sit on an object while NOT flying -> must release MoveLock immediately on negative channel.
        nowMs += 300L
        controller.syncLocomotionState(
            isFlying = false,
            isSeated = true,
            isMovingIntentionally = false,
            rlvaCanFly = true,
            altitudeMeters = 25f,
        )
        assertFalse(controller.status.value.moveLockActive)
        assertFalse(controller.status.value.moveLockTemporarilyReleased)
        assertEquals(2, sent.size)
        assertTrue(sent[1].first < 0)
        assertTrue(sent[1].second.endsWith("|lslMoveLock|0"))

        // Even if intentional movement toggles while seated, MoveLock must stay released.
        nowMs += 300L
        controller.syncLocomotionState(
            isFlying = false,
            isSeated = true,
            isMovingIntentionally = true,
            rlvaCanFly = true,
            altitudeMeters = 25f,
        )
        assertFalse(controller.status.value.moveLockActive)
        assertFalse(controller.status.value.moveLockTemporarilyReleased)
        assertEquals(2, sent.size)

        // Stand up with no directional movement held -> MoveLock re-engages immediately.
        nowMs += 300L
        controller.syncLocomotionState(
            isFlying = false,
            isSeated = false,
            isMovingIntentionally = false,
            rlvaCanFly = true,
            altitudeMeters = 25f,
        )
        assertTrue(controller.status.value.moveLockActive)
        assertFalse(controller.status.value.moveLockTemporarilyReleased)
        assertEquals(3, sent.size)
        assertTrue(sent[2].first < 0)
        assertTrue(sent[2].second.endsWith("|lslMoveLock|1"))
    }

    @Test
    fun syncLocomotionStateEvaluatesFlightAssistAndMoveLockTogetherWithoutShortCircuiting() {
        var nowMs = 1_000L
        val sent = mutableListOf<Pair<Int, String>>()
        val controller = LslClientBridgeController(
            clock = { nowMs },
            commandThrottleMs = 200L,
            onSendCommand = { ch, msg -> sent += ch to msg },
        )

        controller.onSessionConnected(agentId)
        val _ = controller.handleOwnerSay(bridgeObjectId, "#Firestorm LSL Bridge v2.27", agentId, "<bridgeVer>2.27</bridgeVer>")
        sent.clear()

        controller.updateConfig(
            LslBridgeConfig(
                enabled = true,
                flightAssistEnabled = true,
                moveLockEnabled = true,
                moveLockAutoRelease = true,
            ),
        )
        assertTrue(controller.status.value.moveLockActive)
        sent.clear()

        // Start flying at 300m with intentional movement held -> Flight Assist activates AND MoveLock releases.
        nowMs += 300L
        controller.syncLocomotionState(
            isFlying = true,
            isSeated = false,
            isMovingIntentionally = true,
            rlvaCanFly = true,
            altitudeMeters = 300f,
        )
        assertTrue(controller.status.value.flightAssistBoostActive)
        assertFalse(controller.status.value.moveLockActive)
        assertTrue(controller.status.value.moveLockTemporarilyReleased)
        assertTrue(sent.any { it.second.contains("|lslFlightAssist|") })
        assertTrue(sent.any { it.second.endsWith("|lslMoveLock|0") })
        sent.clear()

        // Altitude update while still moving must NOT re-engage MoveLock.
        nowMs += 300L
        controller.syncLocomotionState(
            isFlying = true,
            isSeated = false,
            isMovingIntentionally = true,
            rlvaCanFly = true,
            altitudeMeters = 350f,
        )
        assertTrue(controller.status.value.flightAssistBoostActive)
        assertFalse(controller.status.value.moveLockActive)
        assertTrue(sent.isEmpty())

        // Stopping movement re-engages MoveLock while keeping Flight Assist active.
        nowMs += 300L
        controller.syncLocomotionState(
            isFlying = true,
            isSeated = false,
            isMovingIntentionally = false,
            rlvaCanFly = true,
            altitudeMeters = 350f,
        )
        assertTrue(controller.status.value.flightAssistBoostActive)
        assertTrue(controller.status.value.moveLockActive)
        assertFalse(controller.status.value.moveLockTemporarilyReleased)
        assertEquals(1, sent.size)
        assertTrue(sent[0].second.endsWith("|lslMoveLock|1"))
        sent.clear()

        // Altitude update reporting seated=true via legacy onAltitudeChanged still evaluates MoveLock
        // and does not prevent subsequent unseated re-lock.
        nowMs += 300L
        controller.onAltitudeChanged(altitudeMeters = 351f, isFlying = false, isSeated = true, rlvaCanFly = true)
        assertFalse(controller.status.value.flightAssistBoostActive)
        assertFalse(controller.status.value.moveLockActive)
        assertTrue(sent.any { it.second.endsWith("|lslFlightAssist|0") })
        assertTrue(sent.any { it.second.endsWith("|lslMoveLock|0") })
        sent.clear()

        nowMs += 300L
        controller.onIntentionalMovementChanged(isMoving = false, isSeated = false)
        assertTrue(controller.status.value.moveLockActive)
        assertEquals(1, sent.size)
        assertTrue(sent[0].second.endsWith("|lslMoveLock|1"))
    }

    @Test
    fun throttledSitTransitionFlushesMoveLockWithoutMarkingTemporarilyReleased() {
        var nowMs = 1_000L
        val sent = mutableListOf<Pair<Int, String>>()
        val controller = LslClientBridgeController(
            clock = { nowMs },
            commandThrottleMs = 250L,
            onSendCommand = { ch, msg -> sent += ch to msg },
        )

        controller.onSessionConnected(agentId)
        val _ = controller.handleOwnerSay(bridgeObjectId, "#Firestorm LSL Bridge v2.27", agentId, "<bridgeVer>2.27</bridgeVer>")
        sent.clear()

        controller.setMoveLockEnabled(true)
        assertEquals(1, sent.size)
        assertTrue(controller.status.value.moveLockActive)

        // Sit within the throttle window: command is queued for trailing flush.
        nowMs += 50L
        controller.syncLocomotionState(
            isFlying = false,
            isSeated = true,
            isMovingIntentionally = false,
            rlvaCanFly = true,
            altitudeMeters = 25f,
        )
        assertEquals(1, sent.size)

        nowMs += 300L
        controller.flushPendingCommands()
        assertEquals(2, sent.size)
        assertTrue(sent[1].second.endsWith("|lslMoveLock|0"))
        assertFalse(controller.status.value.moveLockActive)
        assertFalse(controller.status.value.moveLockTemporarilyReleased)
    }
}
