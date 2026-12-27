package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import app.linkpoint.viewer.world.gles.resolveGlesSoftwareRendererCapabilities
import app.linkpoint.viewer.world.gles.shouldDrawGlesGodRays
import app.linkpoint.viewer.world.gles.shouldRunGlesShaderWarmup
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlesRenderPassPolicyTest {

    @Test
    fun `isGlesOptionalPostAllowed sheds under thermal throttling on STANDARD and HIGH_END even while allowOptionalPostFx is true`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(
                "Optional post should remain enabled on $tier when unthrottled",
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = false,
                    deviceTier = tier,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = false,
                ),
            )
            assertFalse(
                "Optional post must shed on $tier when thermalThrottling is true even with allowOptionalPostFx = true",
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = false,
                    deviceTier = tier,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = true,
                ),
            )
        }
    }

    @Test
    fun `shouldDrawGlesGodRays sheds under thermal throttling on STANDARD and HIGH_END even while allowOptionalPostFx is true`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(
                "God rays should remain enabled on $tier when unthrottled",
                shouldDrawGlesGodRays(
                    allowScreenSpaceOverlays = true,
                    showSky = true,
                    studioOverride = false,
                    showGodRays = true,
                    isolatedLocalId = null,
                    godRaysStrength = 0.25f,
                    batterySaverEnabled = false,
                    deviceTier = tier,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = false,
                ),
            )
            assertFalse(
                "God rays must shed on $tier when thermalThrottling is true even with allowOptionalPostFx = true",
                shouldDrawGlesGodRays(
                    allowScreenSpaceOverlays = true,
                    showSky = true,
                    studioOverride = false,
                    showGodRays = true,
                    isolatedLocalId = null,
                    godRaysStrength = 0.25f,
                    batterySaverEnabled = false,
                    deviceTier = tier,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = true,
                ),
            )
        }
    }

    @Test
    fun `PRE_THROTTLE sheds optional post and god rays even though BALANCED governor keeps allowOptionalPostFx true`() {
        for (deviceTier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val governor = AdaptiveFrameGovernor(deviceTier = deviceTier)
            val balanced = governor.recordFrameTimeNanos(
                frameDurationNanos = 10_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.ELEVATED,
            )
            assertEquals(BudgetTier.BALANCED, balanced.tier)
            assertTrue(
                "BALANCED governor budget keeps allowOptionalPostFx enabled under ELEVATED thermal pressure",
                balanced.allowOptionalPostFx,
            )

            for (thermalTier in listOf(ThermalHeadroomTier.PRE_THROTTLE, ThermalHeadroomTier.THROTTLED)) {
                val thermalThrottling = thermalTier != ThermalHeadroomTier.NORMAL
                assertFalse(
                    "isGlesOptionalPostAllowed must shed on $deviceTier under $thermalTier",
                    isGlesOptionalPostAllowed(
                        batterySaverEnabled = false,
                        deviceTier = deviceTier,
                        allowOptionalPostFx = balanced.allowOptionalPostFx,
                        gpuOverloaded = false,
                        thermalThrottling = thermalThrottling,
                    ),
                )
                assertFalse(
                    "shouldDrawGlesGodRays must shed on $deviceTier under $thermalTier",
                    shouldDrawGlesGodRays(
                        allowScreenSpaceOverlays = true,
                        showSky = true,
                        studioOverride = false,
                        showGodRays = true,
                        isolatedLocalId = null,
                        godRaysStrength = 0.25f,
                        batterySaverEnabled = false,
                        deviceTier = deviceTier,
                        allowOptionalPostFx = balanced.allowOptionalPostFx,
                        gpuOverloaded = false,
                        thermalThrottling = thermalThrottling,
                    ),
                )
            }
        }
    }

    @Test
    fun `shouldRunGlesShaderWarmup approves idle frames and blocks when any single guard is active`() {
        for (budgetTier in listOf(BudgetTier.FULL, BudgetTier.BALANCED)) {
            assertTrue(
                "Warmup should be approved on idle frames with $budgetTier budget",
                shouldRunGlesShaderWarmup(
                    allowShaderWarmup = true,
                    pointerGestureActive = false,
                    capturingCubemap = false,
                    gpuOverloaded = false,
                    thermalThrottling = false,
                    batterySaverEnabled = false,
                    budgetTier = budgetTier,
                ),
            )
        }

        assertFalse(
            "Warmup must be blocked when allowShaderWarmup is false",
            shouldRunGlesShaderWarmup(allowShaderWarmup = false),
        )
        assertFalse(
            "Warmup must be blocked during active pointer gestures",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, pointerGestureActive = true),
        )
        assertFalse(
            "Warmup must be blocked during cubemap capture",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, capturingCubemap = true),
        )
        assertFalse(
            "Warmup must be blocked during GPU overload",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, gpuOverloaded = true),
        )
        for (thermalTier in listOf(ThermalHeadroomTier.PRE_THROTTLE, ThermalHeadroomTier.THROTTLED)) {
            assertFalse(
                "Warmup must be blocked under $thermalTier",
                shouldRunGlesShaderWarmup(
                    allowShaderWarmup = true,
                    thermalThrottling = thermalTier != ThermalHeadroomTier.NORMAL,
                ),
            )
        }
        assertFalse(
            "Warmup must be blocked under Battery Saver",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, batterySaverEnabled = true),
        )
        assertFalse(
            "Warmup must be blocked under CONSERVE budget tier",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, budgetTier = BudgetTier.CONSERVE),
        )
    }

    @Test
    fun `resolveGlesSoftwareRendererCapabilities caps CONSTRAINED hardware GPUs to 1 compile per frame while preserving warmup`() {
        val constrainedHw = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = false,
            maxTextureSize = 4096,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertTrue("CONSTRAINED hardware GPU must keep allowShaderWarmup enabled", constrainedHw.allowShaderWarmup)
        assertEquals(1, constrainedHw.maxShaderCompilesPerFrame)
        assertFalse(constrainedHw.isSoftwareRenderer)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val hw = resolveGlesSoftwareRendererCapabilities(
                isSoftwareRenderer = false,
                maxTextureSize = 4096,
                deviceTier = tier,
            )
            assertTrue("$tier hardware GPU must keep allowShaderWarmup enabled", hw.allowShaderWarmup)
            assertEquals(GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET, hw.maxShaderCompilesPerFrame)
            assertFalse(hw.isSoftwareRenderer)
        }

        for (tier in DeviceTier.entries) {
            val sw = resolveGlesSoftwareRendererCapabilities(
                isSoftwareRenderer = true,
                maxTextureSize = 4096,
                deviceTier = tier,
            )
            assertFalse("Software rasterizer ($tier) must disable allowShaderWarmup", sw.allowShaderWarmup)
            assertEquals(1, sw.maxShaderCompilesPerFrame)
            assertTrue(sw.isSoftwareRenderer)
        }
    }
}
