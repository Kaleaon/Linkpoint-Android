package app.linkpoint.viewer.ui.components

import android.os.Build
import app.linkpoint.core.model.MeanCollisionType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.SpatialTargetSource
import app.linkpoint.viewer.SpatialWayfindingTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI

class WayfindingHapticEngineTest {

    private class FakeBackend(
        override val sdkInt: Int = Build.VERSION_CODES.TIRAMISU,
        var systemHapticsEnabled: Boolean = true,
        var phoneVibrator: Boolean = true,
        var phoneAmplitudeControl: Boolean = true,
        var primitivesSupported: Boolean = true,
    ) : WorldHapticBackend {
        val compositions = mutableListOf<List<PrimitiveStep>>()
        val waveforms = mutableListOf<WaveformPattern>()
        val oneShots = mutableListOf<OneShotPulse>()
        var cancelCount: Int = 0

        override fun isSystemHapticsEnabled(): Boolean = systemHapticsEnabled

        override fun hasPhoneVibrator(): Boolean = phoneVibrator

        override fun hasPhoneAmplitudeControl(): Boolean = phoneAmplitudeControl

        override fun arePhonePrimitivesSupported(primitives: List<HapticPrimitive>): Boolean = primitivesSupported

        override fun playPhoneComposition(steps: List<PrimitiveStep>): Boolean {
            compositions += steps
            return true
        }

        override fun playPhoneWaveform(pattern: WaveformPattern): Boolean {
            waveforms += pattern
            return true
        }

        override fun playPhoneOneShot(pulse: OneShotPulse): Boolean {
            oneShots += pulse
            return true
        }

        override fun cancelPhone() {
            cancelCount++
        }

        override fun queryGamepadVibratorIds(deviceId: Int): IntArray = IntArray(0)

        override fun playGamepadRumble(
            deviceId: Int,
            vibratorIds: IntArray,
            rumble: GamepadRumblePattern,
        ): Boolean = false

        override fun cancelGamepad(deviceId: Int) = Unit
    }

    @Test
    fun bearingLockHysteresisEntersAt12DegreesAndRearmsOnlyPast18Degrees() {
        val tracker = WayfindingHapticTracker()
        val agent = Vec3(100f, 100f, 25f)
        // Target due East (+X) at 20 meters -> target yaw = 0 rad.
        val target = SpatialWayfindingTarget(
            id = "beacon:east",
            label = "Plaza Fountain",
            position = Vec3(120f, 100f, 25f),
            source = SpatialTargetSource.BEACON,
        )

        // 25° off -> no lock detent, within 30° so proximity pulse fires.
        val step25 = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(25.0).toFloat(),
            target = target,
            nowMs = 1_000L,
            dispatchEnabled = true,
        )
        assertFalse(step25.state.isBearingLocked)
        assertTrue(step25.events.none { it is WorldHapticEvent.BearingLockDetent })
        assertTrue(step25.events.any { it is WorldHapticEvent.ProximityPulse })

        // Enter 12° -> fires BearingLockDetent once.
        val step12 = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(11.5).toFloat(),
            target = target,
            nowMs = 1_100L,
            dispatchEnabled = true,
        )
        assertTrue(step12.state.isBearingLocked)
        assertEquals(1, step12.events.count { it is WorldHapticEvent.BearingLockDetent })

        // Drift to 16° (still <= 18°) -> stays locked, does not re-fire.
        val step16 = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(16.0).toFloat(),
            target = target,
            nowMs = 1_200L,
            dispatchEnabled = true,
        )
        assertTrue(step16.state.isBearingLocked)
        assertTrue(step16.events.none { it is WorldHapticEvent.BearingLockDetent })

        // Drift back to 5° without exiting 18° -> still locked, does not re-fire.
        val step5 = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(5.0).toFloat(),
            target = target,
            nowMs = 1_300L,
            dispatchEnabled = true,
        )
        assertTrue(step5.state.isBearingLocked)
        assertTrue(step5.events.none { it is WorldHapticEvent.BearingLockDetent })

        // Exit past 18° (e.g. 20°) -> unlocks and re-arms.
        val step20 = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(20.0).toFloat(),
            target = target,
            nowMs = 1_400L,
            dispatchEnabled = true,
        )
        assertFalse(step20.state.isBearingLocked)

        // Re-enter at -10° -> fires BearingLockDetent again.
        val stepNeg10 = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(-10.0).toFloat(),
            target = target,
            nowMs = 1_500L,
            dispatchEnabled = true,
        )
        assertTrue(stepNeg10.state.isBearingLocked)
        assertEquals(1, stepNeg10.events.count { it is WorldHapticEvent.BearingLockDetent })
    }

    @Test
    fun proximityPulseIntervalsScaleSmoothlyAndRequire30DegreeAlignment() {
        assertEquals(1_800L, computeProximityIntervalMs(45f))
        assertEquals(1_800L, computeProximityIntervalMs(30f))
        assertEquals(350L, computeProximityIntervalMs(8f))
        assertEquals(350L, computeProximityIntervalMs(4.5f))
        val midInterval = computeProximityIntervalMs(19f)
        assertTrue("Expected mid interval between 900 and 1200 ms, got $midInterval", midInterval in 900L..1_200L)

        val tracker = WayfindingHapticTracker()
        val target = SpatialWayfindingTarget(
            id = "beacon:close",
            label = "Stage",
            position = Vec3(106f, 100f, 25f), // 6 meters away -> 350ms interval
            source = SpatialTargetSource.BEACON,
        )
        val agent = Vec3(100f, 100f, 25f)

        // Outside 30° (45°) -> zero proximity pulses.
        val offAxis = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(45.0).toFloat(),
            target = target,
            nowMs = 1_000L,
            dispatchEnabled = true,
        )
        assertTrue(offAxis.events.isEmpty())

        // Aligned at 20° -> first pulse at t=1000ms.
        val first = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(20.0).toFloat(),
            target = target,
            nowMs = 1_000L,
            dispatchEnabled = true,
        )
        assertEquals(1, first.events.count { it is WorldHapticEvent.ProximityPulse })

        // At t=1200ms (200ms elapsed < 350ms) -> no pulse yet.
        val tooSoon = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(20.0).toFloat(),
            target = target,
            nowMs = 1_200L,
            dispatchEnabled = true,
        )
        assertTrue(tooSoon.events.none { it is WorldHapticEvent.ProximityPulse })

        // At t=1350ms (350ms elapsed) -> second pulse fires.
        val next = tracker.evaluate(
            agentPosition = agent,
            bodyYawRadians = Math.toRadians(20.0).toFloat(),
            target = target,
            nowMs = 1_350L,
            dispatchEnabled = true,
        )
        assertEquals(1, next.events.count { it is WorldHapticEvent.ProximityPulse })
    }

    @Test
    fun arrivalDoubleTapFiresOnceStopsProximityAndRearmsPast8MetersOrTargetChange() {
        val tracker = WayfindingHapticTracker()
        val targetA = SpatialWayfindingTarget(
            id = "beacon:a",
            label = "Target A",
            position = Vec3(110f, 100f, 25f),
            source = SpatialTargetSource.BEACON,
        )

        // Enter within 4 meters (distance = 3m) -> ArrivalConfirm fires, no ProximityPulse.
        val arrived = tracker.evaluate(
            agentPosition = Vec3(107f, 100f, 25f),
            bodyYawRadians = 0f,
            target = targetA,
            nowMs = 1_000L,
            dispatchEnabled = true,
        )
        assertTrue(arrived.state.isArrived)
        assertEquals(listOf(WorldHapticEvent.ArrivalConfirm), arrived.events)

        // Stay within 4 meters -> no repeat ArrivalConfirm and no ProximityPulse.
        val stillHere = tracker.evaluate(
            agentPosition = Vec3(108f, 100f, 25f),
            bodyYawRadians = 0f,
            target = targetA,
            nowMs = 2_000L,
            dispatchEnabled = true,
        )
        assertTrue(stillHere.events.isEmpty())

        // Step back to 6 meters (<= 8m) -> still does not re-arm.
        val stepBack6 = tracker.evaluate(
            agentPosition = Vec3(104f, 100f, 25f),
            bodyYawRadians = 0f,
            target = targetA,
            nowMs = 3_000L,
            dispatchEnabled = true,
        )
        assertTrue(stepBack6.state.isArrived)

        val reEnterWithoutRearm = tracker.evaluate(
            agentPosition = Vec3(107f, 100f, 25f),
            bodyYawRadians = 0f,
            target = targetA,
            nowMs = 4_000L,
            dispatchEnabled = true,
        )
        assertTrue(reEnterWithoutRearm.events.none { it is WorldHapticEvent.ArrivalConfirm })

        // Step back past 8 meters (distance = 10m) -> re-arms arrival.
        val rearm = tracker.evaluate(
            agentPosition = Vec3(100f, 100f, 25f),
            bodyYawRadians = 0f,
            target = targetA,
            nowMs = 5_000L,
            dispatchEnabled = true,
        )
        assertFalse(rearm.state.isArrived)

        // Re-enter within 4m -> ArrivalConfirm fires again.
        val arrivedAgain = tracker.evaluate(
            agentPosition = Vec3(107f, 100f, 25f),
            bodyYawRadians = 0f,
            target = targetA,
            nowMs = 6_000L,
            dispatchEnabled = true,
        )
        assertEquals(listOf(WorldHapticEvent.ArrivalConfirm), arrivedAgain.events)

        // Switching to a new target immediately arms arrival even without leaving 8m.
        val targetB = targetA.copy(id = "beacon:b", label = "Target B")
        val arrivedTargetB = tracker.evaluate(
            agentPosition = Vec3(107f, 100f, 25f),
            bodyYawRadians = 0f,
            target = targetB,
            nowMs = 7_000L,
            dispatchEnabled = true,
        )
        assertEquals(listOf(WorldHapticEvent.ArrivalConfirm), arrivedTargetB.events)
    }

    @Test
    fun wayfindingBurstWindowIsIsolatedFromDiscreteWorldEventsAndMusicBeats() {
        val backend = FakeBackend()
        var nowMs = 10_000L
        val engine = WorldHapticEngine(
            backend = backend,
            settingsProvider = {
                WorldHapticSettings(
                    worldHapticsEnabled = true,
                    musicBeatHapticsEnabled = true,
                    wayfindingHapticsEnabled = true,
                    wayfindingHapticsIntensity = 0.8f,
                )
            },
            clockMs = { nowMs },
        )

        // Fill the isolated wayfinding burst cap (5 events in 1000 ms).
        for (i in 0 until WorldHapticEngine.DEFAULT_MAX_WAYFINDING_BURST_EVENTS) {
            assertEquals(
                "Wayfinding pulse #$i should play",
                WorldHapticDispatchResult.PLAYED_PHONE_COMPOSITION,
                engine.dispatch(WorldHapticEvent.ProximityPulse(closeness = 0.7f)),
            )
            nowMs += 90L
        }

        // 6th wayfinding event inside 1000ms hits THROTTLED_BURST.
        assertEquals(
            WorldHapticDispatchResult.THROTTLED_BURST,
            engine.dispatch(WorldHapticEvent.BearingLockDetent),
        )

        // Discrete world events and music beats must NOT be starved.
        assertEquals(
            WorldHapticDispatchResult.PLAYED_PHONE_COMPOSITION,
            engine.dispatch(WorldHapticEvent.CollisionImpact(magnitude = 4f, type = MeanCollisionType.BUMP)),
        )
        assertEquals(
            WorldHapticDispatchResult.PLAYED_PHONE_COMPOSITION,
            engine.dispatch(WorldHapticEvent.TeleportFinish),
        )
        assertEquals(
            WorldHapticDispatchResult.PLAYED_PHONE_COMPOSITION,
            engine.dispatch(WorldHapticEvent.PaymentConfirmed(amount = 250)),
        )
        assertEquals(
            WorldHapticDispatchResult.PLAYED_PHONE_COMPOSITION,
            engine.dispatch(WorldHapticEvent.MusicBeatPulse(strength = 0.8f)),
        )
    }

    @Test
    fun wayfindingEventsAreSuppressedUnderDndQuietModeBackgroundBatterySaverAndThermal() {
        val backend = FakeBackend()
        var settings = WorldHapticSettings(
            worldHapticsEnabled = false, // Wayfinding operates independently of discrete world haptics
            wayfindingHapticsEnabled = true,
            wayfindingHapticsIntensity = 0.8f,
        )
        var inForeground = true
        var dnd = false
        var batterySaver = false
        var thermal = false
        var nowMs = 1_000L

        val engine = WorldHapticEngine(
            backend = backend,
            settingsProvider = { settings },
            doNotDisturbProvider = { dnd },
            isAppInForeground = { inForeground },
            clockMs = { nowMs },
            batterySaverProvider = { batterySaver },
            thermalThrottlingProvider = { thermal },
        )

        assertTrue(engine.isWayfindingDispatchAllowed())
        assertEquals(
            WorldHapticDispatchResult.PLAYED_PHONE_COMPOSITION,
            engine.dispatch(WorldHapticEvent.BearingLockDetent),
        )

        nowMs += 200L
        dnd = true
        assertFalse(engine.isWayfindingDispatchAllowed())
        assertEquals(
            WorldHapticDispatchResult.SUPPRESSED_DO_NOT_DISTURB,
            engine.dispatch(WorldHapticEvent.ProximityPulse()),
        )
        dnd = false

        settings = settings.copy(quietMode = true)
        assertFalse(engine.isWayfindingDispatchAllowed())
        assertEquals(
            WorldHapticDispatchResult.SUPPRESSED_SETTINGS,
            engine.dispatch(WorldHapticEvent.ProximityPulse()),
        )
        settings = settings.copy(quietMode = false)

        inForeground = false
        assertFalse(engine.isWayfindingDispatchAllowed())
        assertEquals(
            WorldHapticDispatchResult.SUPPRESSED_BACKGROUND,
            engine.dispatch(WorldHapticEvent.ArrivalConfirm),
        )
        inForeground = true

        batterySaver = true
        assertFalse(engine.isWayfindingDispatchAllowed())
        assertEquals(
            WorldHapticDispatchResult.SUPPRESSED_BATTERY_SAVER,
            engine.dispatch(WorldHapticEvent.ProximityPulse()),
        )
        batterySaver = false

        thermal = true
        assertFalse(engine.isWayfindingDispatchAllowed())
        assertEquals(
            WorldHapticDispatchResult.SUPPRESSED_THERMAL,
            engine.dispatch(WorldHapticEvent.ProximityPulse()),
        )
        thermal = false

        // ArrivalConfirm synthesizes a distinct double-tap composition.
        val arrivalPattern = WorldHapticEngine.synthesizePattern(WorldHapticEvent.ArrivalConfirm, 0.8f)
        assertEquals(2, arrivalPattern.primitives.size)
        assertEquals(4, arrivalPattern.waveform.timingsMs.size)
    }

    @Test
    fun targetPriorityResolvesBeaconThenTrackedFriendThenSameRegionTourStopAndRespectsLocationPrivacy() {
        val stop = HopItineraryStop(
            id = "stop-1",
            title = "Sky Gallery",
            regionName = "Ahern",
            x = 180,
            y = 140,
            z = 30,
        )
        val itinerary = HopItinerary(id = "tour-1", name = "Art Walk", stops = listOf(stop))
        val hopState = HopItineraryUiState(
            itineraries = listOf(itinerary),
            activeItineraryId = itinerary.id,
        )
        val beacon = WorldBeacon(label = "Maya Chen", position = Vec3(140f, 120f, 25f))
        val friendId = UUID.randomUUID()

        // 1. Tracked friend beacon takes top priority and carries TRACKED_FRIEND source.
        val friendTarget = resolveSpatialWayfindingTarget(
            activeBeacon = beacon,
            trackedMiniMapAvatarId = friendId,
            hopItineraryState = hopState,
            currentRegionName = "Ahern",
        )
        assertNotNull(friendTarget)
        assertEquals(SpatialTargetSource.TRACKED_FRIEND, friendTarget!!.source)
        assertEquals("friend:$friendId", friendTarget.id)

        // 2. Manual WorldBeacon takes priority over tour stop when no friend is tracked.
        val beaconTarget = resolveSpatialWayfindingTarget(
            activeBeacon = beacon,
            trackedMiniMapAvatarId = null,
            hopItineraryState = hopState,
            currentRegionName = "Ahern",
        )
        assertNotNull(beaconTarget)
        assertEquals(SpatialTargetSource.BEACON, beaconTarget!!.source)

        // 3. Same-region HopItineraryStop is used when no active beacon is set.
        val stopTarget = resolveSpatialWayfindingTarget(
            activeBeacon = null,
            trackedMiniMapAvatarId = null,
            hopItineraryState = hopState,
            currentRegionName = "ahern", // case-insensitive region match
        )
        assertNotNull(stopTarget)
        assertEquals(SpatialTargetSource.TOUR_STOP, stopTarget!!.source)
        assertEquals("Sky Gallery", stopTarget.label)

        // 4. Cross-region tour stop is ignored before teleport arrival.
        val crossRegionTarget = resolveSpatialWayfindingTarget(
            activeBeacon = null,
            trackedMiniMapAvatarId = null,
            hopItineraryState = hopState,
            currentRegionName = "Sandbox Island",
        )
        assertNull(crossRegionTarget)

        // 5. Privacy shield / RLVa hideLocation suppresses all spatial targets.
        val hiddenTarget = resolveSpatialWayfindingTarget(
            activeBeacon = beacon,
            trackedMiniMapAvatarId = friendId,
            hopItineraryState = hopState,
            currentRegionName = "Ahern",
            hideLocation = true,
        )
        assertNull(hiddenTarget)
    }

    @Test
    fun bearingErrorWrapsCorrectlyAcrossPiBoundary() {
        val agent = Vec3(100f, 100f, 25f)
        // Target due West (-X): targetYaw = PI.
        val westTarget = Vec3(80f, 100f, 25f)
        val err = computeHorizontalBearingErrorDegrees(
            agentPosition = agent,
            bodyYawRadians = (-PI + Math.toRadians(5.0)).toFloat(),
            targetPosition = westTarget,
        )
        assertNotNull(err)
        assertEquals(-5f, err!!, 0.25f)
    }
}
