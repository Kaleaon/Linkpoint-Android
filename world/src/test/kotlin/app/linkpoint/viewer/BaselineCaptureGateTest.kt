package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral unit tests for [BaselineCaptureGate] covering both strict PR/release mode
 * (`linkpoint.baselineCaptureMode=false`, default) and nightly baseline capture mode
 * (`linkpoint.baselineCaptureMode=true`).
 */
class BaselineCaptureGateTest {

    private fun sampleMemory(totalPssKb: Int, gpuTextureBytes: Long = 16L * 1024L * 1024L): PssMemorySample = PssMemorySample(
        label = "sample",
        cycleIndex = 0,
        dalvikPssKb = 50_000,
        nativePssKb = (totalPssKb - 100_000).coerceAtLeast(0),
        graphicsPssKb = 50_000,
        totalPssKb = totalPssKb,
        gpuTextureBytes = gpuTextureBytes,
        gpuGeometryBytes = 2L * 1024L * 1024L,
        sharedPoolBytes = 4L * 1024L * 1024L,
        activeDrawnCount = 12,
    )

    private fun passingPlateau(): MemoryPlateauEvaluation = MemoryPlateauEvaluation(
        passed = true,
        totalSamples = 11,
        warmupCycles = 2,
        earlyWindowMedianTotalPssKb = 300_000L,
        lateWindowMedianTotalPssKb = 302_000L,
        medianGrowthKb = 2_000L,
        slopeKbPerCycle = 200.0,
        peakTotalPssKb = 310_000L,
        peakNativeAndGraphicsPssKb = 210_000L,
        violations = emptyList(),
    )

    private fun failingPlateau(): MemoryPlateauEvaluation = passingPlateau().copy(
        passed = false,
        peakTotalPssKb = 539_437L,
        violations = listOf("Peak totalPss (539437KB) exceeded ceiling (532666KB)"),
    )

    private fun trimEval(stageName: String, passed: Boolean, violations: List<String> = emptyList()): MemoryTrimEvaluation {
        val pre = sampleMemory(totalPssKb = 400_000)
        val post = sampleMemory(totalPssKb = if (passed) 380_000 else 400_000, gpuTextureBytes = if (passed) 4L * 1024L * 1024L else 16L * 1024L * 1024L)
        return MemoryTrimEvaluation(
            stageName = stageName,
            passed = passed,
            preTrimSample = pre,
            postTrimSample = post,
            cacheResidencyDeltaBytes = pre.totalTrackedCacheBytes - post.totalTrackedCacheBytes,
            nativeAndGraphicsPssDeltaKb = pre.nativeAndGraphicsPssKb - post.nativeAndGraphicsPssKb,
            totalPssDeltaKb = pre.totalPssKb - post.totalPssKb,
            violations = violations,
        )
    }

    @Test
    fun parseBaselineCaptureModeDefaultsToFalseAndAcceptsTrueCaseInsensitively() {
        assertFalse(BaselineCaptureGate.parseBaselineCaptureMode(null))
        assertFalse(BaselineCaptureGate.parseBaselineCaptureMode(""))
        assertFalse(BaselineCaptureGate.parseBaselineCaptureMode("false"))
        assertFalse(BaselineCaptureGate.parseBaselineCaptureMode("1"))
        assertFalse(BaselineCaptureGate.parseBaselineCaptureMode("yes"))
        assertTrue(BaselineCaptureGate.parseBaselineCaptureMode("true"))
        assertTrue(BaselineCaptureGate.parseBaselineCaptureMode("TRUE"))
        assertTrue(BaselineCaptureGate.parseBaselineCaptureMode("  True  "))
    }

    @Test
    fun pssSoakStrictModeEnforcesPlateauAndTrimAssertions() {
        val decision = BaselineCaptureGate.evaluatePssSoakOutcome(
            backendName = "gles",
            plateauEvaluation = failingPlateau(),
            trimEvaluations = listOf(
                trimEval("TRIM_MEMORY_UI_HIDDEN", passed = true),
                trimEval("TRIM_MEMORY_BACKGROUND", passed = false, violations = listOf("background PSS did not drop")),
                trimEval("onLowMemory", passed = true),
            ),
            uiHiddenTierLabel = "NORMAL",
            baselineCaptureMode = false,
        )

        assertFalse(decision.passed)
        assertTrue(decision.shouldFailTest)
        assertEquals(2, decision.violations.size)
        assertTrue(decision.violations[0].contains("539437KB"))
        assertTrue(decision.violations[1].contains("TRIM_MEMORY_BACKGROUND"))

        var warned = false
        var threw: AssertionError? = null
        try {
            decision.enforceOrReport { warned = true }
        } catch (err: AssertionError) {
            threw = err
        }
        assertFalse(warned)
        assertTrue("Expected AssertionError in strict mode", threw != null)
        assertTrue(threw!!.message.orEmpty().contains("539437KB"))
        assertTrue(threw.message.orEmpty().contains("TRIM_MEMORY_BACKGROUND"))
    }

    @Test
    fun pssSoakCaptureModeRecordsViolationsAndLogsWarningWithoutFailingTest() {
        val decision = BaselineCaptureGate.evaluatePssSoakOutcome(
            backendName = "gles",
            plateauEvaluation = failingPlateau(),
            trimEvaluations = listOf(
                trimEval("TRIM_MEMORY_UI_HIDDEN", passed = false, violations = listOf("cache did not drop")),
                trimEval("TRIM_MEMORY_BACKGROUND", passed = true),
                trimEval("onLowMemory", passed = true),
            ),
            uiHiddenTierLabel = "NORMAL",
            baselineCaptureMode = true,
        )

        assertFalse(decision.passed)
        assertFalse(decision.shouldFailTest)
        assertEquals(2, decision.violations.size)
        assertTrue(decision.violations[0].contains("539437KB"))
        assertTrue(decision.violations[1].contains("tier=NORMAL"))

        val warnings = mutableListOf<String>()
        decision.enforceOrReport { warnings += it }
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("539437KB"))
        assertTrue(warnings.single().contains("TRIM_MEMORY_UI_HIDDEN"))
    }

    @Test
    fun thermalStrictModeEnforcesOscillationPacingPhaseTierAndRampAssertions() {
        val decision = BaselineCaptureGate.evaluateThermalStabilityOutcome(
            backendName = "filament",
            oscillationCount = 6,
            maxAllowedOscillations = 4,
            observedTierSequence = listOf("FULL", "BALANCED", "CONSERVE", "BALANCED", "CONSERVE", "BALANCED", "FULL"),
            phaseTierViolations = listOf("[filament] Recovery phase must step up from CONSERVE to FULL (got BALANCED)"),
            pacingFailures = listOf("[filament] Phase nominal exceeded pacing budget: ratio=3.1, limit=2.6"),
            rampViolations = listOf("[filament] governorRamp.sawBalancedToFull was false"),
            baselineCaptureMode = false,
        )

        assertFalse(decision.passed)
        assertTrue(decision.shouldFailTest)
        assertEquals(4, decision.violations.size)

        var threw: AssertionError? = null
        try {
            decision.enforceOrReport { }
        } catch (err: AssertionError) {
            threw = err
        }
        assertTrue("Expected AssertionError in strict mode", threw != null)
        assertTrue(threw!!.message.orEmpty().contains("oscillation count 6"))
        assertTrue(threw.message.orEmpty().contains("Recovery phase"))
        assertTrue(threw.message.orEmpty().contains("pacing budget"))
        assertTrue(threw.message.orEmpty().contains("sawBalancedToFull"))
    }

    @Test
    fun thermalCaptureModePreservesPassedFalseAndViolationsWithoutThrowing() {
        val decision = BaselineCaptureGate.evaluateThermalStabilityOutcome(
            backendName = "gles",
            oscillationCount = 5,
            maxAllowedOscillations = 4,
            observedTierSequence = listOf("FULL", "BALANCED", "CONSERVE", "BALANCED", "CONSERVE", "BALANCED"),
            phaseTierViolations = emptyList(),
            pacingFailures = listOf("[gles] Phase elevated exceeded pacing budget"),
            rampViolations = emptyList(),
            baselineCaptureMode = true,
        )

        assertFalse(decision.passed)
        assertFalse(decision.shouldFailTest)
        assertEquals(2, decision.violations.size)

        val warnings = mutableListOf<String>()
        decision.enforceOrReport { warnings += it }
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("oscillation count 5"))
        assertTrue(warnings.single().contains("elevated exceeded pacing budget"))
    }

    @Test
    fun passingEvaluationsPassCleanlyInBothStrictAndCaptureModes() {
        val pssDecision = BaselineCaptureGate.evaluatePssSoakOutcome(
            backendName = "filament",
            plateauEvaluation = passingPlateau(),
            trimEvaluations = listOf(
                trimEval("TRIM_MEMORY_UI_HIDDEN", passed = true),
                trimEval("TRIM_MEMORY_BACKGROUND", passed = true),
                trimEval("onLowMemory", passed = true),
            ),
            baselineCaptureMode = false,
        )
        assertTrue(pssDecision.passed)
        assertFalse(pssDecision.shouldFailTest)
        assertTrue(pssDecision.violations.isEmpty())

        val thermalDecision = BaselineCaptureGate.evaluateThermalStabilityOutcome(
            backendName = "filament",
            oscillationCount = 4,
            maxAllowedOscillations = 4,
            observedTierSequence = listOf("FULL", "BALANCED", "CONSERVE", "BALANCED", "FULL"),
            phaseTierViolations = emptyList(),
            pacingFailures = emptyList(),
            rampViolations = emptyList(),
            baselineCaptureMode = true,
        )
        assertTrue(thermalDecision.passed)
        assertFalse(thermalDecision.shouldFailTest)
        assertTrue(thermalDecision.violations.isEmpty())
    }
}
