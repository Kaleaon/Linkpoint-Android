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
}
