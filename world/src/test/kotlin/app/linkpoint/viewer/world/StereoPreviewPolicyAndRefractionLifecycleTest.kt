package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests covering the shared renderer stereo preview gate (`WorldRenderer` and
 * `GlesWorldRenderer`), deferred stereo refraction pass creation, mono-transition target
 * reclamation, and refraction VRAM accounting.
 */
class StereoPreviewPolicyAndRefractionLifecycleTest {

    @Test
    fun rendererStereoGateAllowsStandardAndHighEndUnderNormalHeadroom() {
        assertTrue(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = true,
                viewportWidth = 1920,
                deviceTier = DeviceTier.STANDARD,
                effectiveBatterySaver = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                powerStateThermalThrottling = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertTrue(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = true,
                viewportWidth = 1080,
                deviceTier = DeviceTier.HIGH_END,
                effectiveBatterySaver = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                powerStateThermalThrottling = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            ),
        )
    }

    @Test
    fun rendererStereoGateBlocksConstrainedBatteryThermalConserveAndNarrowViewport() {
        assertFalse(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = false,
                viewportWidth = 1920,
                deviceTier = DeviceTier.HIGH_END,
                effectiveBatterySaver = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = true,
                viewportWidth = 1,
                deviceTier = DeviceTier.HIGH_END,
                effectiveBatterySaver = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = true,
                viewportWidth = 1920,
                deviceTier = DeviceTier.CONSTRAINED,
                effectiveBatterySaver = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = true,
                viewportWidth = 1920,
                deviceTier = DeviceTier.STANDARD,
                effectiveBatterySaver = true,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = true,
                viewportWidth = 1920,
                deviceTier = DeviceTier.STANDARD,
                effectiveBatterySaver = false,
                appliedThermalTier = ThermalHeadroomTier.PRE_THROTTLE,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = true,
                viewportWidth = 1920,
                deviceTier = DeviceTier.STANDARD,
                effectiveBatterySaver = false,
                appliedThermalTier = ThermalHeadroomTier.THROTTLED,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = true,
                viewportWidth = 1920,
                deviceTier = DeviceTier.STANDARD,
                effectiveBatterySaver = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                powerStateThermalThrottling = true,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            shouldAllowStereoPreviewForRenderer(
                stereoPreviewEnabled = true,
                viewportWidth = 1920,
                deviceTier = DeviceTier.HIGH_END,
                effectiveBatterySaver = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            ),
        )
    }

    @Test
    fun preparePassesIfEligibleSkipsEnsureAndResizeWhenRefractionIneligible() {
        var ensureCalls = 0
        var resizeCalls = 0

        val passes = StereoRefractionPassScope.preparePassesIfEligible(
            runStereoRefractionBase = false,
            ensurePasses = {
                ensureCalls++
                "left" to "right"
            },
            needsResize = { _, _ -> true },
            onResize = { _, _ -> resizeCalls++ },
        )

        assertNull(passes)
        assertEquals(0, ensureCalls)
        assertEquals(0, resizeCalls)
    }

    @Test
    fun preparePassesIfEligibleCreatesAndResizesPassesWhenEligible() {
        var ensureCalls = 0
        var resizeCalls = 0

        val passes = StereoRefractionPassScope.preparePassesIfEligible(
            runStereoRefractionBase = true,
            ensurePasses = {
                ensureCalls++
                "left" to "right"
            },
            needsResize = { _, _ -> true },
            onResize = { _, _ -> resizeCalls++ },
        )

        assertNotNull(passes)
        assertEquals("left" to "right", passes)
        assertEquals(1, ensureCalls)
        assertEquals(1, resizeCalls)
    }

    @Test
    fun releaseStereoTargetsUnbindsReleasesBothTargetsAndResetsStateOnMonoTransition() {
        val events = mutableListOf<String>()

        StereoRefractionPassScope.releaseStereoTargets(
            leftReady = true,
            rightReady = true,
            unbindStereoTextures = { events += "unbind" },
            releaseLeft = { events += "releaseLeft" },
            releaseRight = { events += "releaseRight" },
            resetState = { events += "resetState" },
        )

        assertEquals(
            listOf("unbind", "releaseLeft", "releaseRight", "resetState"),
            events,
        )
    }

    @Test
    fun releaseStereoTargetsSkipsUnbindAndReleaseWhenNoTargetsAllocatedButResetsState() {
        val events = mutableListOf<String>()

        StereoRefractionPassScope.releaseStereoTargets(
            leftReady = false,
            rightReady = false,
            unbindStereoTextures = { events += "unbind" },
            releaseLeft = { events += "releaseLeft" },
            releaseRight = { events += "releaseRight" },
            resetState = { events += "resetState" },
        )

        assertEquals(listOf("resetState"), events)
    }

    @Test
    fun estimateRefractionPassBufferBytesIncludesMonoAndReadyStereoEyeTargets() {
        val monoOnly = StereoRefractionPassScope.estimateRefractionPassBufferBytes(
            viewportWidth = 1000,
            viewportHeight = 500,
            monoReady = true,
            leftReady = false,
            rightReady = false,
        )
        assertEquals(500L * 250L * 8L, monoOnly)

        val leftOnly = StereoRefractionPassScope.estimateRefractionPassBufferBytes(
            viewportWidth = 1000,
            viewportHeight = 500,
            monoReady = false,
            leftReady = true,
            rightReady = false,
        )
        assertEquals(250L * 250L * 8L, leftOnly)

        val bothStereo = StereoRefractionPassScope.estimateRefractionPassBufferBytes(
            viewportWidth = 1000,
            viewportHeight = 500,
            monoReady = false,
            leftReady = true,
            rightReady = true,
        )
        assertEquals(250L * 250L * 8L + 250L * 250L * 8L, bothStereo)

        val monoAndBothStereo = StereoRefractionPassScope.estimateRefractionPassBufferBytes(
            viewportWidth = 1000,
            viewportHeight = 500,
            monoReady = true,
            leftReady = true,
            rightReady = true,
        )
        assertEquals(monoOnly + bothStereo, monoAndBothStereo)

        val zeroViewport = StereoRefractionPassScope.estimateRefractionPassBufferBytes(
            viewportWidth = 0,
            viewportHeight = 500,
            monoReady = true,
            leftReady = true,
            rightReady = true,
        )
        assertEquals(0L, zeroViewport)
    }
}
