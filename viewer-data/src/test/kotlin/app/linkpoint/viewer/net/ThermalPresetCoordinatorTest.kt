package app.linkpoint.viewer.net

import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class ThermalPresetCoordinatorTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(10)

    private fun telemetry(
        thermalPressure: String = "NONE",
        thermalHeadroom: Float? = 0.25f,
        thermalHeadroomTier: String = "NORMAL",
        gpuOverloaded: Boolean = false,
    ): ThermalGovernorTelemetry = ThermalGovernorTelemetry(
        budgetTier = "FULL",
        emaFrameTimeMs = 16.0f,
        targetFrameTimeMs = 16.7f,
        thermalPressure = thermalPressure,
        thermalHeadroom = thermalHeadroom,
        thermalHeadroomTier = thermalHeadroomTier,
        effectiveBatterySaver = false,
        androidGameMode = "STANDARD",
        preferPowerEfficiency = false,
        gpuOverloaded = gpuOverloaded,
    )

    @Test
    fun `detectPressureReason recognizes ThermalPressure, ThermalHeadroomTier, and legacy PowerManager labels`() {
        assertEquals(ThermalStepDownReason.NONE, ThermalPresetCoordinator.detectPressureReason(null))
        assertEquals(
            ThermalStepDownReason.NONE,
            ThermalPresetCoordinator.detectPressureReason(telemetry(thermalPressure = "NONE", thermalHeadroomTier = "NORMAL")),
        )
        assertEquals(
            ThermalStepDownReason.NONE,
            ThermalPresetCoordinator.detectPressureReason(telemetry(thermalPressure = "LIGHT", thermalHeadroomTier = "NORMAL")),
        )
        assertEquals(
            ThermalStepDownReason.NONE,
            ThermalPresetCoordinator.detectPressureReason(telemetry(thermalPressure = "NORMAL", thermalHeadroomTier = "NORMAL")),
        )
        assertEquals(
            ThermalStepDownReason.GPU_OVERLOAD,
            ThermalPresetCoordinator.detectPressureReason(
                telemetry(thermalPressure = "NONE", thermalHeadroomTier = "NORMAL", gpuOverloaded = true),
            ),
        )

        for (pressure in listOf("ELEVATED", "THROTTLING", "MODERATE", "SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")) {
            assertEquals(
                ThermalStepDownReason.THERMAL_PRESSURE,
                ThermalPresetCoordinator.detectPressureReason(
                    telemetry(thermalPressure = pressure, thermalHeadroomTier = "NORMAL", gpuOverloaded = false),
                ),
            )
            assertEquals(
                ThermalStepDownReason.THERMAL_AND_GPU,
                ThermalPresetCoordinator.detectPressureReason(
                    telemetry(thermalPressure = pressure, thermalHeadroomTier = "NORMAL", gpuOverloaded = true),
                ),
            )
        }

        for (tier in listOf("PRE_THROTTLE", "THROTTLED")) {
            assertEquals(
                ThermalStepDownReason.THERMAL_PRESSURE,
                ThermalPresetCoordinator.detectPressureReason(
                    telemetry(thermalPressure = "", thermalHeadroomTier = tier, gpuOverloaded = false),
                ),
            )
            assertEquals(
                ThermalStepDownReason.THERMAL_AND_GPU,
                ThermalPresetCoordinator.detectPressureReason(
                    telemetry(thermalPressure = "", thermalHeadroomTier = tier, gpuOverloaded = true),
                ),
            )
        }
    }

    @Test
    fun `classifyHealthLevel maps ThermalPressure, ThermalHeadroomTier, and critical headroom threshold`() {
        assertEquals(
            ThermalHealthLevel.COOL,
            ThermalPresetCoordinator.classifyHealthLevel(telemetry(thermalPressure = "NONE", thermalHeadroomTier = "NORMAL")),
        )
        assertEquals(
            ThermalHealthLevel.WARM,
            ThermalPresetCoordinator.classifyHealthLevel(
                telemetry(thermalPressure = "ELEVATED", thermalHeadroom = 0.82f, thermalHeadroomTier = "PRE_THROTTLE"),
            ),
        )
        assertEquals(
            ThermalHealthLevel.HOT,
            ThermalPresetCoordinator.classifyHealthLevel(
                telemetry(thermalPressure = "THROTTLING", thermalHeadroom = 0.99f, thermalHeadroomTier = "THROTTLED"),
            ),
        )
        assertEquals(
            ThermalHealthLevel.CRITICAL,
            ThermalPresetCoordinator.classifyHealthLevel(
                telemetry(thermalPressure = "THROTTLING", thermalHeadroom = 1.0f, thermalHeadroomTier = "THROTTLED"),
            ),
        )
        assertEquals(
            ThermalHealthLevel.CRITICAL,
            ThermalPresetCoordinator.classifyHealthLevel(
                telemetry(thermalPressure = "", thermalHeadroom = 1.05f, thermalHeadroomTier = "THROTTLED"),
            ),
        )
    }

    @Test
    fun `evaluate holds STRICT preset across 45s cooldown on COOL samples with zero oscillations`() {
        val coordinator = ThermalPresetCoordinator()
        val cool = telemetry(thermalPressure = "NONE", thermalHeadroom = 0.20f, thermalHeadroomTier = "NORMAL")
        val elevated = telemetry(thermalPressure = "ELEVATED", thermalHeadroom = 0.82f, thermalHeadroomTier = "PRE_THROTTLE")
        val throttling = telemetry(thermalPressure = "THROTTLING", thermalHeadroom = 0.96f, thermalHeadroomTier = "THROTTLED")

        val baseline = coordinator.evaluate(
            telemetry = cool,
            nowMs = 100_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertEquals(false, baseline.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.BALANCED, baseline.effectivePreset)

        // Brief spike (< 15,000 ms) must not step down.
        val spikeStart = coordinator.evaluate(
            telemetry = elevated,
            nowMs = 110_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        val spikeBeforeHold = coordinator.evaluate(
            telemetry = throttling,
            nowMs = 124_999L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertEquals(false, spikeStart.thermalStepDownActive)
        assertEquals(false, spikeBeforeHold.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.BALANCED, spikeBeforeHold.effectivePreset)

        // Sustained pressure (>= 15,000 ms) steps down to STRICT.
        val steppedDown = coordinator.evaluate(
            telemetry = throttling,
            nowMs = 125_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertEquals(true, steppedDown.thermalStepDownActive)
        assertEquals(true, steppedDown.effectiveSaverActive)
        assertEquals(CellularDataSaverPreset.STRICT, steppedDown.effectivePreset)

        // COOL recovery samples must hold STRICT for the full 45,000 ms cooldown window.
        val coolStart = coordinator.evaluate(
            telemetry = cool,
            nowMs = 130_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        val coolMid = coordinator.evaluate(
            telemetry = cool,
            nowMs = 155_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        val coolBeforeExpiry = coordinator.evaluate(
            telemetry = cool,
            nowMs = 174_999L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertEquals(true, coolStart.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.STRICT, coolStart.effectivePreset)
        assertEquals(ThermalHealthLevel.COOL, coolStart.healthLevel)
        assertEquals(true, coolMid.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.STRICT, coolMid.effectivePreset)
        assertEquals(true, coolBeforeExpiry.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.STRICT, coolBeforeExpiry.effectivePreset)

        // At exactly 45,000 ms of COOL recovery, restore userPreset cleanly.
        val recovered = coordinator.evaluate(
            telemetry = cool,
            nowMs = 175_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = false,
            userPreset = CellularDataSaverPreset.BALANCED,
        )
        assertEquals(false, recovered.thermalStepDownActive)
        assertEquals(false, recovered.effectiveSaverActive)
        assertEquals(CellularDataSaverPreset.BALANCED, recovered.effectivePreset)
        assertEquals(ThermalStepDownReason.NONE, recovered.reason)
    }

    @Test
    fun `evaluate holds ULTRA during cooldown when userSaverActive is true and clears latch on disable`() {
        val coordinator = ThermalPresetCoordinator()
        val cool = telemetry(thermalPressure = "NONE", thermalHeadroom = 0.20f, thermalHeadroomTier = "NORMAL")
        val throttling = telemetry(thermalPressure = "THROTTLING", thermalHeadroom = 0.96f, thermalHeadroomTier = "THROTTLED")

        val _ = coordinator.evaluate(
            telemetry = throttling,
            nowMs = 200_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.STRICT,
        )
        val steppedDown = coordinator.evaluate(
            telemetry = throttling,
            nowMs = 215_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.STRICT,
        )
        assertEquals(true, steppedDown.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.ULTRA, steppedDown.effectivePreset)

        val cooling = coordinator.evaluate(
            telemetry = cool,
            nowMs = 240_000L,
            thermalCoordinationEnabled = true,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.STRICT,
        )
        assertEquals(true, cooling.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.ULTRA, cooling.effectivePreset)

        val disabled = coordinator.evaluate(
            telemetry = throttling,
            nowMs = 245_000L,
            thermalCoordinationEnabled = false,
            userSaverActive = true,
            userPreset = CellularDataSaverPreset.STRICT,
        )
        assertEquals(false, disabled.thermalStepDownActive)
        assertEquals(CellularDataSaverPreset.STRICT, disabled.effectivePreset)
    }
}
