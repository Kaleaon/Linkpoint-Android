package app.linkpoint.viewer.net

import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.METERED_TRAFFIC_BACKGROUND_POLL_INTERVAL_MS
import app.linkpoint.viewer.METERED_TRAFFIC_FOREGROUND_POLL_INTERVAL_MS
import app.linkpoint.viewer.runMeteredTrafficPollingScheduler
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.ThermalPressure
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CellularDataSaverTest {

    @Test
    fun `CellularDataSaverPolicy resolves active state across OFF, AUTO_ON_METERED, and ALWAYS_ON`() {
        assertFalse(CellularDataSaverPolicy.isActive(CellularDataSaverMode.OFF, isMeteredNetwork = false))
        assertFalse(CellularDataSaverPolicy.isActive(CellularDataSaverMode.OFF, isMeteredNetwork = true))

        assertFalse(CellularDataSaverPolicy.isActive(CellularDataSaverMode.AUTO_ON_METERED, isMeteredNetwork = false))
        assertTrue(CellularDataSaverPolicy.isActive(CellularDataSaverMode.AUTO_ON_METERED, isMeteredNetwork = true))

        assertTrue(CellularDataSaverPolicy.isActive(CellularDataSaverMode.ALWAYS_ON, isMeteredNetwork = false))
        assertTrue(CellularDataSaverPolicy.isActive(CellularDataSaverMode.ALWAYS_ON, isMeteredNetwork = true))
    }

    @Test
    fun `effectiveMaxTextureDimension clamps to preset when active and restores saved Wi-Fi cap when inactive`() {
        val savedWifiDimension = 1024

        // Metered with BALANCED -> 512px
        assertEquals(
            512,
            CellularDataSaverPolicy.effectiveMaxTextureDimension(
                savedDimension = savedWifiDimension,
                saverActive = true,
                preset = CellularDataSaverPreset.BALANCED,
            ),
        )
        // Metered with STRICT -> 256px
        assertEquals(
            256,
            CellularDataSaverPolicy.effectiveMaxTextureDimension(
                savedDimension = savedWifiDimension,
                saverActive = true,
                preset = CellularDataSaverPreset.STRICT,
            ),
        )
        // Never raises a lower saved Wi-Fi dimension (e.g., 256px stays 256px under BALANCED 512px)
        assertEquals(
            256,
            CellularDataSaverPolicy.effectiveMaxTextureDimension(
                savedDimension = 256,
                saverActive = true,
                preset = CellularDataSaverPreset.BALANCED,
            ),
        )
        // Returning to Wi-Fi restores exact saved Wi-Fi dimension
        assertEquals(
            savedWifiDimension,
            CellularDataSaverPolicy.effectiveMaxTextureDimension(
                savedDimension = savedWifiDimension,
                saverActive = false,
                preset = CellularDataSaverPreset.STRICT,
            ),
        )
    }

    @Test
    fun `effectivePredictivePreloading suspends when saver active and restores saved preference on Wi-Fi`() {
        assertFalse(CellularDataSaverPolicy.effectivePredictivePreloading(savedEnabled = true, saverActive = true))
        assertTrue(CellularDataSaverPolicy.effectivePredictivePreloading(savedEnabled = true, saverActive = false))
        assertFalse(CellularDataSaverPolicy.effectivePredictivePreloading(savedEnabled = false, saverActive = false))
        assertFalse(CellularDataSaverPolicy.effectivePredictivePreloading(savedEnabled = false, saverActive = true))
    }

    @Test
    fun `MeteredSessionTrafficTracker accumulates only metered byte deltas and supports session reset`() {
        var uidTotalBytes: Long? = 10_000_000L
        val tracker = MeteredSessionTrafficTracker(uidBytesProvider = { uidTotalBytes })

        // Baseline on Wi-Fi -> 0 metered bytes
        assertEquals(0L, tracker.sample(isMeteredNow = false))

        // Transfer 5 MB on Wi-Fi -> still 0 metered bytes
        uidTotalBytes = 15_000_000L
        assertEquals(0L, tracker.sample(isMeteredNow = false))

        // Handover to metered cellular at 15 MB baseline -> still 0 until bytes flow while metered
        assertEquals(0L, tracker.sample(isMeteredNow = true))

        // Transfer 2.5 MiB on metered cellular -> counted
        val twoPointFiveMiB = (2.5 * CellularDataSaverPolicy.BYTES_PER_MIB).toLong()
        uidTotalBytes = 15_000_000L + twoPointFiveMiB
        assertEquals(twoPointFiveMiB, tracker.sample(isMeteredNow = true))

        // Switch back to Wi-Fi after another 1 MiB transferred during metered interval -> final metered delta counted
        val oneMiB = CellularDataSaverPolicy.BYTES_PER_MIB
        uidTotalBytes = 15_000_000L + twoPointFiveMiB + oneMiB
        assertEquals(twoPointFiveMiB + oneMiB, tracker.sample(isMeteredNow = false))

        // Transfer 10 MiB on Wi-Fi -> ignored
        uidTotalBytes = 15_000_000L + twoPointFiveMiB + oneMiB + (10L * oneMiB)
        assertEquals(twoPointFiveMiB + oneMiB, tracker.sample(isMeteredNow = false))

        // Budget check: 3.5 MiB < 5 MB budget, >= 3 MB budget
        assertFalse(CellularDataSaverPolicy.isBudgetExceeded(tracker.meteredSessionBytes.value, budgetMb = 5))
        assertTrue(CellularDataSaverPolicy.isBudgetExceeded(tracker.meteredSessionBytes.value, budgetMb = 3))
        assertFalse(CellularDataSaverPolicy.isBudgetExceeded(tracker.meteredSessionBytes.value, budgetMb = 0))

        // Reset clears counter cleanly
        tracker.resetSession(isMeteredNow = true)
        assertEquals(0L, tracker.meteredSessionBytes.value)
    }

    @Test
    fun `MeteredSessionTrafficTracker tolerates UNSUPPORTED null counters without crashing`() {
        val tracker = MeteredSessionTrafficTracker(uidBytesProvider = { null })
        assertEquals(0L, tracker.sample(isMeteredNow = true))
        assertEquals(0L, tracker.sample(isMeteredNow = true))
        tracker.resetSession(isMeteredNow = false)
        assertEquals(0L, tracker.meteredSessionBytes.value)
    }

    @Test
    fun `resolveTrafficPollIntervalMs returns null when unmetered, disconnected, or backgrounded without budget`() {
        // Unmetered -> always null regardless of session, foreground, or budget
        assertNull(
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = false,
                isSessionActive = true,
                isForeground = true,
                budgetMb = 250,
            ),
        )
        assertNull(
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = false,
                isSessionActive = true,
                isForeground = false,
                budgetMb = 250,
            ),
        )

        // Disconnected -> always null even on metered foreground with budget
        assertNull(
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = true,
                isSessionActive = false,
                isForeground = true,
                budgetMb = 250,
            ),
        )
        assertNull(
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = true,
                isSessionActive = false,
                isForeground = false,
                budgetMb = 250,
            ),
        )

        // Backgrounded with no budget (0 or negative) -> null
        assertNull(
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = true,
                isSessionActive = true,
                isForeground = false,
                budgetMb = 0,
            ),
        )
        assertNull(
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = true,
                isSessionActive = true,
                isForeground = false,
                budgetMb = -10,
            ),
        )
    }

    @Test
    fun `resolveTrafficPollIntervalMs returns foreground and background intervals when active and metered`() {
        // Active foreground metered session -> foreground interval even when budget is 0
        assertEquals(
            CellularDataSaverPolicy.DEFAULT_FOREGROUND_POLL_INTERVAL_MS,
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = true,
                isSessionActive = true,
                isForeground = true,
                budgetMb = 0,
            ),
        )
        assertEquals(
            CellularDataSaverPolicy.DEFAULT_FOREGROUND_POLL_INTERVAL_MS,
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = true,
                isSessionActive = true,
                isForeground = true,
                budgetMb = 500,
            ),
        )

        // Active background metered session with budget > 0 -> background interval
        assertEquals(
            CellularDataSaverPolicy.DEFAULT_BACKGROUND_POLL_INTERVAL_MS,
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = true,
                isSessionActive = true,
                isForeground = false,
                budgetMb = 100,
            ),
        )

        // Custom interval overrides are respected
        assertEquals(
            10_000L,
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = true,
                isSessionActive = true,
                isForeground = true,
                budgetMb = 0,
                foregroundIntervalMs = 10_000L,
                backgroundIntervalMs = 45_000L,
            ),
        )
        assertEquals(
            45_000L,
            CellularDataSaverPolicy.resolveTrafficPollIntervalMs(
                isMetered = true,
                isSessionActive = true,
                isForeground = false,
                budgetMb = 100,
                foregroundIntervalMs = 10_000L,
                backgroundIntervalMs = 45_000L,
            ),
        )
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `runMeteredTrafficPollingScheduler gates polling on metered network, active session, foreground, and budget`() = runTest {
        val isMetered = MutableStateFlow(false)
        val connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
        val appInForeground = MutableStateFlow(true)
        val budgetMb = MutableStateFlow(0)
        var samples = 0

        val job = launch {
            runMeteredTrafficPollingScheduler(
                isMetered = isMetered,
                connectionState = connectionState,
                appInForeground = appInForeground,
                budgetMb = budgetMb,
            ) {
                samples++
            }
        }
        runCurrent()

        // 1. Unmetered -> zero samples even after 5 minutes
        advanceTimeBy(300_000L)
        runCurrent()
        assertEquals(0, samples)

        // 2. Metered but disconnected -> samples once on transition, zero periodic wakeups
        isMetered.value = true
        runCurrent()
        assertEquals(1, samples)
        advanceTimeBy(300_000L)
        runCurrent()
        assertEquals(1, samples)

        // 3. Connected in foreground on metered network -> immediate transition sample + 15s polling
        connectionState.value = ConnectionState.CONNECTED
        runCurrent()
        assertEquals(2, samples)

        advanceTimeBy(METERED_TRAFFIC_FOREGROUND_POLL_INTERVAL_MS - 1L)
        runCurrent()
        assertEquals(2, samples)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(3, samples)

        // 4. Backgrounded with no budget -> one final transition sample, then zero periodic wakeups
        appInForeground.value = false
        runCurrent()
        assertEquals(4, samples)

        advanceTimeBy(300_000L)
        runCurrent()
        assertEquals(4, samples)

        // 5. Enabling budget while backgrounded -> transition sample + 60s background polling
        budgetMb.value = 100
        runCurrent()
        assertEquals(5, samples)

        advanceTimeBy(METERED_TRAFFIC_BACKGROUND_POLL_INTERVAL_MS - 1L)
        runCurrent()
        assertEquals(5, samples)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(6, samples)

        // 6. Disconnecting while metered -> one final transition sample, then zero periodic wakeups
        connectionState.value = ConnectionState.DISCONNECTED
        runCurrent()
        assertEquals(7, samples)

        advanceTimeBy(300_000L)
        runCurrent()
        assertEquals(7, samples)

        job.cancel()
    }

    @Test
    fun `resolveRuntime coordinates textures, preloading, mesh concurrency, parcel audio, and voice bitrate without altering Wi-Fi preferences`() {
        val balanced = CellularDataSaverPolicy.resolveRuntime(
            savedMaxTextureDimension = 1024,
            savedPredictivePreloading = true,
            baseMeshMaxConcurrent = 6,
            baseMeshMaxDecodeConcurrent = 4,
            saverActive = true,
            preset = CellularDataSaverPreset.BALANCED,
        )
        assertEquals(512, balanced.maxTextureDimension)
        assertFalse(balanced.predictivePreloadingEnabled)
        assertEquals(4, balanced.meshMaxConcurrent)
        assertEquals(2, balanced.meshMaxDecodeConcurrent)
        assertEquals(2, balanced.textureMaxConcurrent)
        assertEquals(2, balanced.textureMaxAvatarConcurrent)
        assertEquals(1, balanced.textureMaxPreloadConcurrent)
        assertEquals(5, balanced.textureMaxHttpConcurrent)
        assertEquals(1, balanced.textureMaxPreloadDecodeConcurrent)
        assertTrue(balanced.parcelAudioGated)
        assertNull(balanced.maxVoiceBitrateBps)

        val strict = CellularDataSaverPolicy.resolveRuntime(
            savedMaxTextureDimension = 1024,
            savedPredictivePreloading = true,
            baseMeshMaxConcurrent = 6,
            baseMeshMaxDecodeConcurrent = 4,
            saverActive = true,
            preset = CellularDataSaverPreset.STRICT,
        )
        assertEquals(256, strict.maxTextureDimension)
        assertEquals(2, strict.meshMaxConcurrent)
        assertEquals(1, strict.meshMaxDecodeConcurrent)
        assertEquals(1, strict.textureMaxConcurrent)
        assertEquals(1, strict.textureMaxAvatarConcurrent)
        assertEquals(1, strict.textureMaxPreloadConcurrent)
        assertEquals(3, strict.textureMaxHttpConcurrent)
        assertEquals(1, strict.textureMaxPreloadDecodeConcurrent)
        assertTrue(strict.parcelAudioGated)
        assertEquals(24_000, strict.maxVoiceBitrateBps)

        val ultra = CellularDataSaverPolicy.resolveRuntime(
            savedMaxTextureDimension = 1024,
            savedPredictivePreloading = true,
            baseMeshMaxConcurrent = 6,
            baseMeshMaxDecodeConcurrent = 4,
            saverActive = true,
            preset = CellularDataSaverPreset.ULTRA,
        )
        assertEquals(128, ultra.maxTextureDimension)
        assertEquals(1, ultra.meshMaxConcurrent)
        assertEquals(1, ultra.meshMaxDecodeConcurrent)
        assertEquals(1, ultra.textureMaxConcurrent)
        assertEquals(1, ultra.textureMaxAvatarConcurrent)
        assertEquals(1, ultra.textureMaxPreloadConcurrent)
        assertEquals(2, ultra.textureMaxHttpConcurrent)
        assertEquals(1, ultra.textureMaxPreloadDecodeConcurrent)
        assertTrue(ultra.parcelAudioGated)
        assertEquals(16_000, ultra.maxVoiceBitrateBps)

        // When saver is inactive (e.g. returned to Wi-Fi), all saved/base Wi-Fi limits are restored intact.
        val wifiRestored = CellularDataSaverPolicy.resolveRuntime(
            savedMaxTextureDimension = 1024,
            savedPredictivePreloading = true,
            baseMeshMaxConcurrent = 6,
            baseMeshMaxDecodeConcurrent = 4,
            saverActive = false,
            preset = CellularDataSaverPreset.ULTRA,
        )
        assertEquals(1024, wifiRestored.maxTextureDimension)
        assertTrue(wifiRestored.predictivePreloadingEnabled)
        assertEquals(6, wifiRestored.meshMaxConcurrent)
        assertEquals(4, wifiRestored.meshMaxDecodeConcurrent)
        assertEquals(3, wifiRestored.textureMaxConcurrent)
        assertEquals(3, wifiRestored.textureMaxAvatarConcurrent)
        assertEquals(2, wifiRestored.textureMaxPreloadConcurrent)
        assertEquals(8, wifiRestored.textureMaxHttpConcurrent)
        assertEquals(1, wifiRestored.textureMaxPreloadDecodeConcurrent)
        assertFalse(wifiRestored.parcelAudioGated)
        assertNull(wifiRestored.maxVoiceBitrateBps)
    }

    @Test
    fun `MeteredSessionTrafficTracker attributes 8 subsystem buckets, reconciles residual otherBytes, and zeroes all buckets on reset`() {
        val mib = CellularDataSaverPolicy.BYTES_PER_MIB
        var nowMs = 1_000L
        var uidBytes: Long? = 10L * mib
        var counters = MeteredSubsystemCounters(
            texturesBytes = 1L * mib,
            meshesBytes = 1L * mib,
            materialsBytes = 0L,
            sculptsBytes = 0L,
            udpBytes = 1L * mib,
            parcelAudioBytes = 0L,
            voiceBytes = 0L,
        )
        val tracker = MeteredSessionTrafficTracker(
            uidBytesProvider = { uidBytes },
            subsystemCountersProvider = { counters },
            clockMs = { nowMs },
        )

        // Unmetered baseline & Wi-Fi activity must not be attributed.
        assertEquals(0L, tracker.sample(isMeteredNow = false))
        nowMs += 30_000L
        uidBytes = 20L * mib
        counters = counters.copy(texturesBytes = 5L * mib, meshesBytes = 3L * mib)
        assertEquals(0L, tracker.sample(isMeteredNow = false))
        assertEquals(MeteredTrafficBreakdown.EMPTY, tracker.meteredTrafficSnapshot.value.breakdown)

        // Transition onto metered network at 20 MiB baseline.
        assertEquals(0L, tracker.sample(isMeteredNow = true))

        // Metered interval: 10 MiB UID total, with 8.5 MiB attributed across subsystems -> 1.5 MiB residual OTHER.
        nowMs += 60_000L
        uidBytes = 30L * mib
        counters = MeteredSubsystemCounters(
            texturesBytes = 9L * mib, // +4 MiB
            meshesBytes = 5L * mib, // +2 MiB
            materialsBytes = mib / 2, // +0.5 MiB
            sculptsBytes = mib / 2, // +0.5 MiB
            udpBytes = 2L * mib, // +1 MiB
            parcelAudioBytes = mib / 4, // +0.25 MiB
            voiceBytes = mib / 4, // +0.25 MiB
        )
        val total = tracker.sample(isMeteredNow = true, sessionBudgetMb = 100, hourlyBudgetMb = 250)
        assertEquals(10L * mib, total)

        val snapshot = tracker.meteredTrafficSnapshot.value
        assertEquals(10L * mib, snapshot.sessionBytes)
        assertEquals(4L * mib, snapshot.breakdown.texturesBytes)
        assertEquals(2L * mib, snapshot.breakdown.meshesBytes)
        assertEquals(mib / 2, snapshot.breakdown.materialsBytes)
        assertEquals(mib / 2, snapshot.breakdown.sculptsBytes)
        assertEquals(1L * mib, snapshot.breakdown.udpBytes)
        assertEquals(mib / 4, snapshot.breakdown.parcelAudioBytes)
        assertEquals(mib / 4, snapshot.breakdown.voiceBytes)
        assertEquals(mib + (mib / 2), snapshot.breakdown.otherBytes)
        assertEquals(10L * mib, snapshot.breakdown.totalBytes)
        assertEquals(MeteredTrafficSubsystem.TEXTURES, snapshot.breakdown.topSubsystem)

        // Rolling hourly burn rate: 10 MiB in 60s -> 600 MiB/hr (> 250 MB/hr target).
        val mbPerHour = snapshot.forecast.mbPerHour ?: error("Expected non-null burn rate after 60s metered window")
        assertEquals(600.0, mbPerHour, 1.0)
        assertTrue(snapshot.forecast.projectedHourlyExceedsTarget)
        // Remaining session budget: 90 MiB at 10 MiB/min -> ~9 min.
        assertEquals(9, snapshot.forecast.estimatedMinutesToSessionBudget)

        // Session reset zeroes flat counter, all 8 breakdown buckets, and forecast.
        tracker.resetSession(isMeteredNow = true)
        assertEquals(0L, tracker.meteredSessionBytes.value)
        assertEquals(MeteredSessionTrafficSnapshot.EMPTY, tracker.meteredTrafficSnapshot.value)
        for (subsystem in MeteredTrafficSubsystem.entries) {
            assertEquals(0L, tracker.meteredTrafficSnapshot.value.breakdown.bytesFor(subsystem))
        }
    }

    @Test
    fun `ThermalPresetCoordinator enforces opt-in gating and hysteresis without mutating saved user preset`() {
        val coordinator = ThermalPresetCoordinator(
            stepDownHoldMs = 15_000L,
            cooldownHoldMs = 45_000L,
        )
        val coolTelemetry = app.linkpoint.core.diagnostics.ThermalGovernorTelemetry(
            budgetTier = "STANDARD",
            emaFrameTimeMs = 16.0f,
            targetFrameTimeMs = 16.7f,
            thermalPressure = "NORMAL",
            thermalHeadroom = 0.25f,
            thermalHeadroomTier = "COOL",
            effectiveBatterySaver = false,
            androidGameMode = "STANDARD",
            preferPowerEfficiency = false,
            gpuOverloaded = false,
        )
        val hotTelemetry = app.linkpoint.core.diagnostics.ThermalGovernorTelemetry(
            budgetTier = "CONSERVATIVE",
            emaFrameTimeMs = 34.0f,
            targetFrameTimeMs = 16.7f,
            thermalPressure = "SEVERE",
            thermalHeadroom = 0.90f,
            thermalHeadroomTier = "HOT",
            effectiveBatterySaver = false,
            androidGameMode = "STANDARD",
            preferPowerEfficiency = false,
            gpuOverloaded = true,
        )

        // 1. Opt-in disabled -> never steps down even under sustained severe heat + GPU overload.
        val disabled = coordinator.evaluate(
            telemetry = hotTelemetry,
            nowMs = 20_000L,
            thermalCoordinationEnabled = false,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertFalse(disabled.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.BALANCED, disabled.effectivePreset)
        assertEquals(ThermalHealthLevel.HOT, disabled.healthLevel)

        // 2. Brief thermal spike (< 15s) -> does not trigger step-down.
        val spikeStart = coordinator.evaluate(
            telemetry = hotTelemetry,
            nowMs = 100_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertFalse(spikeStart.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.BALANCED, spikeStart.effectivePreset)

        val spikeBeforeHold = coordinator.evaluate(
            telemetry = hotTelemetry,
            nowMs = 114_999L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertFalse(spikeBeforeHold.thermalStepDownActive)

        // 3. Sustained pressure (>= 15s) -> steps down BALANCED -> STRICT.
        val steppedDown = coordinator.evaluate(
            telemetry = hotTelemetry,
            nowMs = 115_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(steppedDown.thermalStepDownActive)
        assertTrue(steppedDown.effectiveSaverActive)
        assertEquals(CellularDataSaverPreset.STRICT, steppedDown.effectivePreset)
        assertEquals(ThermalStepDownReason.THERMAL_AND_GPU, steppedDown.reason)

        // 4. Brief cool dip (< 45s) -> holds step-down without oscillating.
        val briefCool = coordinator.evaluate(
            telemetry = coolTelemetry,
            nowMs = 130_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(briefCool.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.STRICT, briefCool.effectivePreset)
        assertEquals(ThermalHealthLevel.COOL, briefCool.healthLevel)

        // 5. Sustained cool (>= 45s after cool start at 130s -> 175s) -> restores BALANCED.
        val restored = coordinator.evaluate(
            telemetry = coolTelemetry,
            nowMs = 175_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertFalse(restored.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.BALANCED, restored.effectivePreset)
        assertEquals(ThermalStepDownReason.NONE, restored.reason)
    }

    @Test
    fun `ThermalPresetCoordinator handles DevicePowerDisplayMonitor ELEVATED and THROTTLING telemetry and preserves Wi-Fi prefs`() {
        assertEquals(15_000L, ThermalPresetCoordinator.DEFAULT_STEP_DOWN_HOLD_MS)
        assertEquals(45_000L, ThermalPresetCoordinator.DEFAULT_COOLDOWN_HOLD_MS)

        val coordinator = ThermalPresetCoordinator()
        val nominalTelemetry = app.linkpoint.core.diagnostics.ThermalGovernorTelemetry(
            budgetTier = "FULL",
            emaFrameTimeMs = 14.0f,
            targetFrameTimeMs = 16.7f,
            thermalPressure = "NONE",
            thermalHeadroom = 0.25f,
            thermalHeadroomTier = "NORMAL",
            effectiveBatterySaver = false,
            androidGameMode = "STANDARD",
            preferPowerEfficiency = false,
            gpuOverloaded = false,
        )
        val elevatedTelemetry = nominalTelemetry.copy(
            budgetTier = "BALANCED",
            thermalPressure = "ELEVATED",
            thermalHeadroom = 0.82f,
            thermalHeadroomTier = "PRE_THROTTLE",
            preferPowerEfficiency = true,
        )
        val throttlingTelemetry = nominalTelemetry.copy(
            budgetTier = "CONSERVE",
            thermalPressure = "THROTTLING",
            thermalHeadroom = 0.96f,
            thermalHeadroomTier = "THROTTLED",
            preferPowerEfficiency = true,
        )

        assertEquals(ThermalHealthLevel.COOL, ThermalPresetCoordinator.classifyHealthLevel(nominalTelemetry))
        assertEquals(ThermalHealthLevel.WARM, ThermalPresetCoordinator.classifyHealthLevel(elevatedTelemetry))
        assertEquals(ThermalHealthLevel.HOT, ThermalPresetCoordinator.classifyHealthLevel(throttlingTelemetry))

        // Start elevated pressure, then sustain into throttling across 15s hold without user saver active.
        val startElevated = coordinator.evaluate(
            telemetry = elevatedTelemetry,
            nowMs = 10_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertFalse(startElevated.thermalStepDownActive)

        val engagedHot = coordinator.evaluate(
            telemetry = throttlingTelemetry,
            nowMs = 25_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(engagedHot.thermalStepDownActive)
        assertTrue(engagedHot.effectiveSaverActive)
        assertEquals(CellularDataSaverPreset.STRICT, engagedHot.effectivePreset)
        assertEquals(ThermalStepDownReason.THERMAL_PRESSURE, engagedHot.reason)

        val strictRuntime = CellularDataSaverPolicy.resolveRuntime(
            savedMaxTextureDimension = 1024,
            savedPredictivePreloading = true,
            baseMeshMaxConcurrent = 6,
            baseMeshMaxDecodeConcurrent = 3,
            saverActive = engagedHot.effectiveSaverActive,
            preset = engagedHot.effectivePreset,
        )
        assertEquals(256, strictRuntime.maxTextureDimension)
        assertFalse(strictRuntime.predictivePreloadingEnabled)
        assertEquals(2, strictRuntime.meshMaxConcurrent)
        assertEquals(1, strictRuntime.meshMaxDecodeConcurrent)
        assertTrue(strictRuntime.parcelAudioGated)
        assertEquals(24_000, strictRuntime.maxVoiceBitrateBps)

        // With user saver active on STRICT, steps down to ULTRA.
        val ultraState = coordinator.evaluate(
            telemetry = throttlingTelemetry,
            nowMs = 26_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.STRICT,
        )
        assertTrue(ultraState.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.ULTRA, ultraState.effectivePreset)

        // Cool down for < 45s holds step-down; >= 45s restores saved Wi-Fi preferences.
        val coolStart = coordinator.evaluate(
            telemetry = nominalTelemetry,
            nowMs = 30_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(coolStart.thermalStepDownActive)

        val beforeCooldown = coordinator.evaluate(
            telemetry = nominalTelemetry,
            nowMs = 74_999L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(beforeCooldown.thermalStepDownActive)

        val recovered = coordinator.evaluate(
            telemetry = nominalTelemetry,
            nowMs = 75_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertFalse(recovered.thermalStepDownActive)
        assertFalse(recovered.effectiveSaverActive)
        assertEquals(CellularDataSaverPreset.BALANCED, recovered.effectivePreset)

        val restoredWifiRuntime = CellularDataSaverPolicy.resolveRuntime(
            savedMaxTextureDimension = 1024,
            savedPredictivePreloading = true,
            baseMeshMaxConcurrent = 6,
            baseMeshMaxDecodeConcurrent = 3,
            saverActive = recovered.effectiveSaverActive,
            preset = recovered.effectivePreset,
        )
        assertEquals(1024, restoredWifiRuntime.maxTextureDimension)
        assertTrue(restoredWifiRuntime.predictivePreloadingEnabled)
        assertEquals(6, restoredWifiRuntime.meshMaxConcurrent)
        assertEquals(3, restoredWifiRuntime.meshMaxDecodeConcurrent)
        assertFalse(restoredWifiRuntime.parcelAudioGated)
        assertEquals(null, restoredWifiRuntime.maxVoiceBitrateBps)
    }

    @Test
    fun `ThermalPresetCoordinator consumes live SharedFramePacingCoordinator telemetry across NONE, ELEVATED, THROTTLING, and critical headroom`() {
        val pacingCoordinator = SharedFramePacingCoordinator()
        val thermalCoordinator = ThermalPresetCoordinator()

        val noneTelemetry = pacingCoordinator.buildThermalGovernorTelemetry(
            powerState = DevicePowerState(thermalHeadroom = 0.25f),
        )
        val elevatedTelemetry = pacingCoordinator.buildThermalGovernorTelemetry(
            powerState = DevicePowerState(thermalHeadroom = 0.80f),
        )
        val throttlingHotTelemetry = pacingCoordinator.buildThermalGovernorTelemetry(
            powerState = DevicePowerState(thermalHeadroom = 0.95f),
        )
        val throttlingCriticalAtThreshold = pacingCoordinator.buildThermalGovernorTelemetry(
            powerState = DevicePowerState(thermalHeadroom = 1.0f),
        )
        val throttlingCriticalAboveThreshold = pacingCoordinator.buildThermalGovernorTelemetry(
            powerState = DevicePowerState(thermalHeadroom = 1.15f, thermalThrottling = true),
        )

        // Verify live telemetry carries ThermalPressure and ThermalHeadroomTier enum names with gpuOverloaded = false.
        assertEquals(ThermalPressure.NONE.name, noneTelemetry.thermalPressure)
        assertEquals(ThermalHeadroomTier.NORMAL.name, noneTelemetry.thermalHeadroomTier)
        assertFalse(noneTelemetry.gpuOverloaded)

        assertEquals(ThermalPressure.ELEVATED.name, elevatedTelemetry.thermalPressure)
        assertEquals(ThermalHeadroomTier.PRE_THROTTLE.name, elevatedTelemetry.thermalHeadroomTier)
        assertFalse(elevatedTelemetry.gpuOverloaded)

        assertEquals(ThermalPressure.THROTTLING.name, throttlingHotTelemetry.thermalPressure)
        assertEquals(ThermalHeadroomTier.THROTTLED.name, throttlingHotTelemetry.thermalHeadroomTier)
        assertFalse(throttlingHotTelemetry.gpuOverloaded)

        assertEquals(ThermalPressure.THROTTLING.name, throttlingCriticalAtThreshold.thermalPressure)
        assertEquals(ThermalHeadroomTier.THROTTLED.name, throttlingCriticalAtThreshold.thermalHeadroomTier)
        assertEquals(1.0f, throttlingCriticalAtThreshold.thermalHeadroom)

        assertEquals(ThermalHealthLevel.COOL, ThermalPresetCoordinator.classifyHealthLevel(noneTelemetry))
        assertEquals(ThermalHealthLevel.WARM, ThermalPresetCoordinator.classifyHealthLevel(elevatedTelemetry))
        assertEquals(ThermalHealthLevel.HOT, ThermalPresetCoordinator.classifyHealthLevel(throttlingHotTelemetry))
        assertEquals(ThermalHealthLevel.CRITICAL, ThermalPresetCoordinator.classifyHealthLevel(throttlingCriticalAtThreshold))
        assertEquals(ThermalHealthLevel.CRITICAL, ThermalPresetCoordinator.classifyHealthLevel(throttlingCriticalAboveThreshold))

        // Sustained ELEVATED pressure engages THERMAL_PRESSURE after 15s even with gpuOverloaded = false.
        val elevatedStart = thermalCoordinator.evaluate(
            telemetry = elevatedTelemetry,
            nowMs = 1_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertFalse(elevatedStart.thermalStepDownActive)
        assertEquals(ThermalHealthLevel.WARM, elevatedStart.healthLevel)
        assertEquals(ThermalStepDownReason.NONE, elevatedStart.reason)

        val elevatedEngaged = thermalCoordinator.evaluate(
            telemetry = elevatedTelemetry,
            nowMs = 16_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(elevatedEngaged.thermalStepDownActive)
        assertTrue(elevatedEngaged.effectiveSaverActive)
        assertEquals(CellularDataSaverPreset.BALANCED, elevatedEngaged.effectivePreset)
        assertEquals(ThermalStepDownReason.THERMAL_PRESSURE, elevatedEngaged.reason)
        assertEquals(ThermalHealthLevel.WARM, elevatedEngaged.healthLevel)

        // Escalation into THROTTLING (< 1.0f) reaches HOT + STRICT preset.
        val hotEngaged = thermalCoordinator.evaluate(
            telemetry = throttlingHotTelemetry,
            nowMs = 17_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(hotEngaged.thermalStepDownActive)
        assertTrue(hotEngaged.effectiveSaverActive)
        assertEquals(CellularDataSaverPreset.STRICT, hotEngaged.effectivePreset)
        assertEquals(ThermalStepDownReason.THERMAL_PRESSURE, hotEngaged.reason)
        assertEquals(ThermalHealthLevel.HOT, hotEngaged.healthLevel)

        // Escalation into THROTTLING (>= 1.0f) reaches CRITICAL + STRICT preset.
        val criticalEngaged = thermalCoordinator.evaluate(
            telemetry = throttlingCriticalAtThreshold,
            nowMs = 18_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(criticalEngaged.thermalStepDownActive)
        assertTrue(criticalEngaged.effectiveSaverActive)
        assertEquals(CellularDataSaverPreset.STRICT, criticalEngaged.effectivePreset)
        assertEquals(ThermalStepDownReason.THERMAL_PRESSURE, criticalEngaged.reason)
        assertEquals(ThermalHealthLevel.CRITICAL, criticalEngaged.healthLevel)

        // Sustained NONE / NORMAL for 45s clears thermal step-down and restores saved user preset.
        val coolStart = thermalCoordinator.evaluate(
            telemetry = noneTelemetry,
            nowMs = 20_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(coolStart.thermalStepDownActive)
        assertEquals(ThermalHealthLevel.COOL, coolStart.healthLevel)

        val cooledDown = thermalCoordinator.evaluate(
            telemetry = noneTelemetry,
            nowMs = 65_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertFalse(cooledDown.thermalStepDownActive)
        assertFalse(cooledDown.effectiveSaverActive)
        assertEquals(CellularDataSaverPreset.BALANCED, cooledDown.effectivePreset)
        assertEquals(ThermalStepDownReason.NONE, cooledDown.reason)
        assertEquals(ThermalHealthLevel.COOL, cooledDown.healthLevel)
    }

    @Test
    fun `ThermalPresetCoordinator recognizes ThermalHeadroomTier fallback and retains legacy PowerManager aliases`() {
        val base = ThermalGovernorTelemetry(
            budgetTier = "FULL",
            emaFrameTimeMs = 16.0f,
            targetFrameTimeMs = 16.7f,
            thermalPressure = "",
            thermalHeadroom = null,
            thermalHeadroomTier = "",
            effectiveBatterySaver = false,
            androidGameMode = "STANDARD",
            preferPowerEfficiency = false,
            gpuOverloaded = false,
        )

        // ThermalHeadroomTier fallback when thermalPressure is empty or unrecognized.
        assertEquals(
            ThermalHealthLevel.COOL,
            ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalHeadroomTier = "NORMAL")),
        )
        assertEquals(
            ThermalHealthLevel.WARM,
            ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalHeadroomTier = "PRE_THROTTLE")),
        )
        assertEquals(
            ThermalHealthLevel.HOT,
            ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalHeadroomTier = "THROTTLED", thermalHeadroom = 0.92f)),
        )
        assertEquals(
            ThermalHealthLevel.CRITICAL,
            ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalHeadroomTier = "THROTTLED", thermalHeadroom = 1.0f)),
        )
        // Non-finite headroom does not falsely classify as CRITICAL.
        assertEquals(
            ThermalHealthLevel.HOT,
            ThermalPresetCoordinator.classifyHealthLevel(
                base.copy(thermalPressure = "THROTTLING", thermalHeadroomTier = "THROTTLED", thermalHeadroom = Float.NaN),
            ),
        )
        assertEquals(
            ThermalHealthLevel.HOT,
            ThermalPresetCoordinator.classifyHealthLevel(
                base.copy(thermalPressure = "THROTTLING", thermalHeadroomTier = "THROTTLED", thermalHeadroom = Float.POSITIVE_INFINITY),
            ),
        )

        // Legacy Android PowerManager aliases remain supported.
        assertEquals(ThermalHealthLevel.CRITICAL, ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalPressure = "CRITICAL")))
        assertEquals(ThermalHealthLevel.CRITICAL, ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalPressure = "EMERGENCY")))
        assertEquals(ThermalHealthLevel.CRITICAL, ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalPressure = "SHUTDOWN")))
        assertEquals(ThermalHealthLevel.HOT, ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalPressure = "SEVERE")))
        assertEquals(ThermalHealthLevel.WARM, ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalPressure = "MODERATE")))
        assertEquals(ThermalHealthLevel.COOL, ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalPressure = "LIGHT")))
        assertEquals(ThermalHealthLevel.COOL, ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalPressure = "NORMAL")))
        assertEquals(ThermalHealthLevel.UNKNOWN, ThermalPresetCoordinator.classifyHealthLevel(base.copy(thermalPressure = "UNRECOGNIZED")))
        assertEquals(ThermalHealthLevel.UNKNOWN, ThermalPresetCoordinator.classifyHealthLevel(null))

        // PRE_THROTTLE and THROTTLED tiers trigger THERMAL_PRESSURE (and THERMAL_AND_GPU with gpuOverloaded).
        val tierCoordinator = ThermalPresetCoordinator(stepDownHoldMs = 0L)
        val preThrottleState = tierCoordinator.evaluate(
            telemetry = base.copy(thermalHeadroomTier = "PRE_THROTTLE"),
            nowMs = 1_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(preThrottleState.thermalStepDownActive)
        assertEquals(ThermalStepDownReason.THERMAL_PRESSURE, preThrottleState.reason)

        val throttledWithGpuState = tierCoordinator.evaluate(
            telemetry = base.copy(thermalHeadroomTier = "THROTTLED", gpuOverloaded = true),
            nowMs = 2_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertTrue(throttledWithGpuState.thermalStepDownActive)
        assertEquals(ThermalStepDownReason.THERMAL_AND_GPU, throttledWithGpuState.reason)
        assertEquals(CellularDataSaverPreset.STRICT, throttledWithGpuState.effectivePreset)
    }
}
