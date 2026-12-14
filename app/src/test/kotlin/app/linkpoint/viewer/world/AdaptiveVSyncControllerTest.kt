package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveVSyncControllerTest {

    @Test
    fun `VSyncMode resolves keys and falls back to ADAPTIVE`() {
        assertEquals(VSyncMode.ADAPTIVE, VSyncMode.byKey("adaptive"))
        assertEquals(VSyncMode.STRICT, VSyncMode.byKey("STRICT"))
        assertEquals(VSyncMode.LOW_LATENCY, VSyncMode.byKey("low_latency"))
        assertEquals(VSyncMode.ADAPTIVE, VSyncMode.byKey("unknown"))
        assertEquals(VSyncMode.ADAPTIVE, VSyncMode.byKey(null))
    }

    @Test
    fun `adaptive mode balances refresh rate and power state across 60Hz 90Hz and 120Hz displays`() {
        val controller = AdaptiveVSyncController()

        // Charging & cool on 120 Hz -> full native 120 Hz low latency
        val charging120 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 120f,
            power = DevicePowerState(isCharging = true, batteryPercent = 85),
        )
        assertEquals(1, charging120.vsyncInterval)
        assertEquals(120f, charging120.targetFps, 0.1f)
        assertEquals(0.06f, charging120.headRoomRatio, 0.001f)
        assertFalse(charging120.fixedSourceCompatibility)

        // Unplugged healthy battery on 120 Hz -> clean 60 FPS integer divisor (interval = 2)
        val battery120 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 120f,
            power = DevicePowerState(isCharging = false, batteryPercent = 75),
        )
        assertEquals(2, battery120.vsyncInterval)
        assertEquals(60f, battery120.targetFps, 0.1f)
        assertTrue(battery120.fixedSourceCompatibility)

        // Unplugged healthy battery on 90 Hz -> hints 60 Hz VRR while avoiding 3:2 pulldown judder
        val battery90Healthy = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 90f,
            power = DevicePowerState(isCharging = false, batteryPercent = 70),
        )
        assertEquals(1, battery90Healthy.vsyncInterval)
        assertEquals(60f, battery90Healthy.surfaceFrameRateHint, 0.1f)

        // Unplugged moderate battery (<= 40%) on 90 Hz -> clean 45 FPS half-divisor
        val battery90Moderate = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 90f,
            power = DevicePowerState(isCharging = false, batteryPercent = 35),
        )
        assertEquals(2, battery90Moderate.vsyncInterval)
        assertEquals(45f, battery90Moderate.targetFps, 0.1f)

        // Unplugged low battery (<= 20%) / OS Power Saver / thermal limit -> clean 30 FPS divisor
        for (constrained in listOf(
            DevicePowerState(isCharging = false, batteryPercent = 15),
            DevicePowerState(isCharging = true, batteryPercent = 80, osPowerSaveMode = true),
            DevicePowerState(isCharging = true, batteryPercent = 90, thermalThrottling = true),
        )) {
            val eco120 = controller.resolve(VSyncMode.ADAPTIVE, 120f, constrained)
            assertEquals(4, eco120.vsyncInterval)
            assertEquals(30f, eco120.targetFps, 0.1f)
            assertTrue(eco120.fixedSourceCompatibility)
        }
    }

    @Test
    fun `in-app Battery Saver caps all V-Sync modes cleanly to 30 FPS`() {
        val controller = AdaptiveVSyncController()
        val power = DevicePowerState(isCharging = true, batteryPercent = 100, appBatterySaver = true)

        for (mode in VSyncMode.entries) {
            val d60 = controller.resolve(mode, 60f, power)
            assertEquals(2, d60.vsyncInterval)
            assertEquals(30f, d60.targetFps, 0.1f)

            val d120 = controller.resolve(mode, 120f, power)
            assertEquals(4, d120.vsyncInterval)
            assertEquals(30f, d120.targetFps, 0.1f)
        }
    }

    @Test
    fun `strict and low latency modes configure distinct headroom and surface compatibility`() {
        val controller = AdaptiveVSyncController()
        val power = DevicePowerState(isCharging = false, batteryPercent = 80)

        val strict = controller.resolve(VSyncMode.STRICT, 60f, power)
        assertEquals(1, strict.vsyncInterval)
        assertEquals(0.15f, strict.headRoomRatio, 0.001f)
        assertEquals(15, strict.historySize)
        assertTrue(strict.fixedSourceCompatibility)

        val lowLat = controller.resolve(VSyncMode.LOW_LATENCY, 120f, power)
        assertEquals(1, lowLat.vsyncInterval)
        assertEquals(0.0f, lowLat.headRoomRatio, 0.001f)
        assertEquals(5, lowLat.historySize)
        assertEquals(0f, lowLat.surfaceFrameRateHint, 0.001f)
        assertFalse(lowLat.fixedSourceCompatibility)
    }

    @Test
    fun `gpu backpressure hysteresis steps down cleanly and recovers after sustained healthy frames`() {
        val controller = AdaptiveVSyncController(stepDownBehindFrames = 4, stepUpHealthyFrames = 6)
        val charging60 = DevicePowerState(isCharging = true, batteryPercent = 90)

        // Single-frame glitch must not flip state.
        assertFalse(controller.recordFrameHealth(gpuFallenBehind = true))
        assertFalse(controller.recordFrameHealth(gpuFallenBehind = false))
        assertFalse(controller.isSteppedDownForLoad)

        // 4 consecutive behind frames trigger tear-free half-vsync step-down (60 -> 30 FPS).
        repeat(3) { assertFalse(controller.recordFrameHealth(gpuFallenBehind = true)) }
        assertTrue(controller.recordFrameHealth(gpuFallenBehind = true))
        assertTrue(controller.isSteppedDownForLoad)

        val stepped = controller.resolve(VSyncMode.ADAPTIVE, 60f, charging60)
        assertEquals(2, stepped.vsyncInterval)
        assertEquals(30f, stepped.targetFps, 0.1f)
        assertTrue(stepped.steppedDownForLoad)
        assertTrue(stepped.fixedSourceCompatibility)

        // 6 consecutive healthy frames restore full 60 FPS low latency.
        repeat(5) { assertFalse(controller.recordFrameHealth(gpuFallenBehind = false)) }
        assertTrue(controller.recordFrameHealth(gpuFallenBehind = false))
        assertFalse(controller.isSteppedDownForLoad)

        val recovered = controller.resolve(VSyncMode.ADAPTIVE, 60f, charging60)
        assertEquals(1, recovered.vsyncInterval)
        assertEquals(60f, recovered.targetFps, 0.1f)
        assertFalse(recovered.steppedDownForLoad)
    }

    @Test
    fun `shouldRenderFrame paces 120Hz adaptive battery to exact 60 FPS and constrained to 30 FPS`() {
        val controller = AdaptiveVSyncController()

        // 120 Hz unplugged battery -> exactly 60 rendered frames per second
        val adaptive60 = controller.resolve(
            VSyncMode.ADAPTIVE,
            120f,
            DevicePowerState(isCharging = false, batteryPercent = 70),
        )
        val vsync120Ns = 1_000_000_000L / 120L
        var last = 0L
        var count60 = 0
        for (tick in 1..120) {
            val t = tick * vsync120Ns
            if (AdaptiveVSyncController.shouldRenderFrame(t, last, adaptive60)) {
                count60++
                last = t
            }
        }
        assertEquals(60, count60)

        // 90 Hz thermal constrained -> exactly 30 rendered frames per second
        val thermal30 = controller.resolve(
            VSyncMode.ADAPTIVE,
            90f,
            DevicePowerState(isCharging = true, thermalThrottling = true),
        )
        val vsync90Ns = 1_000_000_000L / 90L
        last = 0L
        var count30 = 0
        for (tick in 1..90) {
            val t = tick * vsync90Ns
            if (AdaptiveVSyncController.shouldRenderFrame(t, last, thermal30)) {
                count30++
                last = t
            }
        }
        assertEquals(30, count30)

        // Cubemap capture always bypasses frame throttling
        assertTrue(
            AdaptiveVSyncController.shouldRenderFrame(
                frameTimeNanos = 10_000_000L,
                lastRenderedFrameNanos = 1_000_000L,
                decision = thermal30,
                capturingCubemap = true,
            ),
        )
    }

    @Test
    fun `continuous thermal headroom tiers map 0_5f, 0_8f, 0_95f, and NaN accurately`() {
        val controller = AdaptiveVSyncController()

        // < 0.75f (e.g. 0.5f): NORMAL tier, full quality and target refresh rate.
        val cool = DevicePowerState(isCharging = true, batteryPercent = 90, thermalHeadroom = 0.5f)
        assertEquals(ThermalHeadroomTier.NORMAL, cool.thermalTier)
        assertFalse(cool.isThermalPreThrottle)
        assertFalse(cool.isThermalProtectionActive)
        assertFalse(cool.isPowerConstrained)
        val cool120 = controller.resolve(VSyncMode.ADAPTIVE, 120f, cool)
        assertEquals(1, cool120.vsyncInterval)
        assertEquals(120f, cool120.targetFps, 0.1f)

        // 0.75f..<0.90f (e.g. 0.75f, 0.8f): PRE_THROTTLE tier keeps target refresh rate (resolution/post-FX stepped down).
        for (warmValue in listOf(0.75f, 0.8f, 0.89f)) {
            val warm = DevicePowerState(isCharging = true, batteryPercent = 90, thermalHeadroom = warmValue)
            assertEquals("Expected PRE_THROTTLE for headroom=$warmValue", ThermalHeadroomTier.PRE_THROTTLE, warm.thermalTier)
            assertTrue(warm.isThermalPreThrottle)
            assertFalse(warm.isThermalProtectionActive)
            assertFalse(warm.isPowerConstrained)
            val warm120 = controller.resolve(VSyncMode.ADAPTIVE, 120f, warm)
            assertEquals(1, warm120.vsyncInterval)
            assertEquals(120f, warm120.targetFps, 0.1f)
        }

        // >= 0.90f (e.g. 0.90f, 0.95f): THROTTLED tier engages full thermal protection (30 FPS step-down).
        for (hotValue in listOf(0.90f, 0.95f, 1.15f)) {
            val hot = DevicePowerState(isCharging = true, batteryPercent = 90, thermalHeadroom = hotValue)
            assertEquals("Expected THROTTLED for headroom=$hotValue", ThermalHeadroomTier.THROTTLED, hot.thermalTier)
            assertTrue(hot.isThermalProtectionActive)
            assertTrue(hot.isPowerConstrained)
            val hot120 = controller.resolve(VSyncMode.ADAPTIVE, 120f, hot)
            assertEquals(4, hot120.vsyncInterval)
            assertEquals(30f, hot120.targetFps, 0.1f)
            assertTrue(hot120.statusBadge.contains("thermal"))

            val hot60 = controller.resolve(VSyncMode.ADAPTIVE, 60f, hot)
            assertEquals(2, hot60.vsyncInterval)
            assertEquals(30f, hot60.targetFps, 0.1f)
        }

        // NaN, negative, infinite, and null headroom are ignored -> NORMAL tier (unless thermalThrottling is set).
        for (invalid in listOf(Float.NaN, -0.5f, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, null)) {
            val state = DevicePowerState(isCharging = true, batteryPercent = 90, thermalHeadroom = invalid)
            assertEquals("Expected NORMAL for headroom=$invalid", ThermalHeadroomTier.NORMAL, state.thermalTier)
            assertFalse(state.isPowerConstrained)
            val decision = controller.resolve(VSyncMode.ADAPTIVE, 120f, state)
            assertEquals(120f, decision.targetFps, 0.1f)
        }

        // THERMAL_STATUS_MODERATE (thermalThrottling=true) still engages THROTTLED even if headroom is < 0.75f or NaN.
        val moderateWithCoolHeadroom = DevicePowerState(
            isCharging = true,
            batteryPercent = 90,
            thermalThrottling = true,
            thermalHeadroom = 0.5f,
        )
        assertEquals(ThermalHeadroomTier.THROTTLED, moderateWithCoolHeadroom.thermalTier)
        assertEquals(ThermalPressure.THROTTLING, moderateWithCoolHeadroom.thermalPressure)
        assertTrue(moderateWithCoolHeadroom.isThermalProtectionActive)
        assertEquals(30f, controller.resolve(VSyncMode.ADAPTIVE, 60f, moderateWithCoolHeadroom).targetFps, 0.1f)
    }

    @Test
    fun `ThermalPressure maps headroom and status while Strict and Low-Latency keep vsyncInterval 1 under load`() {
        val controller = AdaptiveVSyncController(stepDownBehindFrames = 3, stepUpHealthyFrames = 4)

        assertEquals(ThermalPressure.NONE, DevicePowerState(thermalHeadroom = 0.50f).thermalPressure)
        assertEquals(ThermalPressure.NONE, DevicePowerState(thermalHeadroom = Float.NaN).thermalPressure)
        assertEquals(ThermalPressure.ELEVATED, DevicePowerState(thermalHeadroom = 0.75f).thermalPressure)
        assertEquals(ThermalPressure.ELEVATED, DevicePowerState(thermalHeadroom = 0.85f).thermalPressure)
        assertEquals(ThermalPressure.THROTTLING, DevicePowerState(thermalHeadroom = 0.95f).thermalPressure)
        assertEquals(ThermalPressure.THROTTLING, DevicePowerState(thermalThrottling = true).thermalPressure)

        // Drive GPU overload hysteresis active (as WorldRenderer does across all VSync modes).
        repeat(2) { assertFalse(controller.recordFrameHealth(gpuFallenBehind = true)) }
        assertTrue(controller.recordFrameHealth(gpuFallenBehind = true))
        assertTrue(controller.isSteppedDownForLoad)

        // STRICT and LOW_LATENCY must keep vsyncInterval == 1 even under GPU overload or thermal pressure.
        for (power in listOf(
            DevicePowerState(isCharging = true, batteryPercent = 90, thermalHeadroom = 0.50f),
            DevicePowerState(isCharging = true, batteryPercent = 90, thermalHeadroom = 0.82f),
            DevicePowerState(isCharging = true, batteryPercent = 90, thermalHeadroom = 0.95f),
            DevicePowerState(isCharging = true, batteryPercent = 90, thermalThrottling = true),
        )) {
            val strict = controller.resolve(VSyncMode.STRICT, 120f, power)
            assertEquals(1, strict.vsyncInterval)
            assertEquals(120f, strict.targetFps, 0.1f)
            assertFalse(strict.steppedDownForLoad)

            val lowLat = controller.resolve(VSyncMode.LOW_LATENCY, 120f, power)
            assertEquals(1, lowLat.vsyncInterval)
            assertEquals(120f, lowLat.targetFps, 0.1f)
            assertFalse(lowLat.steppedDownForLoad)
        }

        // ADAPTIVE stays off 30 FPS eco during ELEVATED (stepping only for load) and enters 30 FPS eco on THROTTLING.
        val elevatedPower = DevicePowerState(isCharging = true, batteryPercent = 90, thermalHeadroom = 0.82f)
        val adaptiveElevated = controller.resolve(VSyncMode.ADAPTIVE, 120f, elevatedPower)
        assertEquals(2, adaptiveElevated.vsyncInterval)
        assertEquals(60f, adaptiveElevated.targetFps, 0.1f)

        val throttlingPower = DevicePowerState(isCharging = true, batteryPercent = 90, thermalHeadroom = 0.95f)
        val adaptiveThrottling = controller.resolve(VSyncMode.ADAPTIVE, 120f, throttlingPower)
        assertEquals(4, adaptiveThrottling.vsyncInterval)
        assertEquals(30f, adaptiveThrottling.targetFps, 0.1f)
    }
}
