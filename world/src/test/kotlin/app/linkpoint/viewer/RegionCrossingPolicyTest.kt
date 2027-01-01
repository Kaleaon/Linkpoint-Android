package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.benchmark.CanonicalWorkloads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Behavioral unit tests for [RegionCrossingPolicy] verifying `crossingBudgetMs` validation,
 * handoff budget pass/fail boundaries, non-positive budget rejection, and mode-scoped progress
 * file naming for both PSS soak and thermal stability suites.
 */
class RegionCrossingPolicyTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolvesPositiveCrossingBudgetFromCanonicalRegionCrossingTier() {
        val regionCrossingTier = CanonicalWorkloads.tierById(CanonicalWorkloads.REGION_CROSSING_ID)
        val budgetMs = RegionCrossingPolicy.resolveCrossingBudgetMs(regionCrossingTier)
        assertEquals(12_000L, budgetMs)
    }

    @Test
    fun rejectsNonBorderCrossingTierWithZeroCrossingBudget() {
        val teleportChurnTier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID)
        val error = assertThrows(IllegalArgumentException::class.java) {
            val _ = RegionCrossingPolicy.resolveCrossingBudgetMs(teleportChurnTier)
        }
        assertTrue(
            "Expected tier id in error message, got: ${error.message}",
            error.message?.contains(CanonicalWorkloads.TELEPORT_CHURN_ID) == true,
        )
    }

    @Test
    fun handoffDurationPassesAtZeroUnderAndExactBudgetBoundary() {
        val tier = CanonicalWorkloads.tierById(CanonicalWorkloads.REGION_CROSSING_ID)

        val zeroEval = RegionCrossingPolicy.evaluateHandoffDuration(
            elapsedMs = 0L,
            tier = tier,
            backendName = "filament",
            targetRegionName = "Soak Region 01",
            contextLabel = "cycle 1",
        )
        assertTrue(zeroEval.withinBudget)
        assertEquals(0L, zeroEval.elapsedMs)
        assertEquals(12_000L, zeroEval.budgetMs)
        assertNull(zeroEval.failureMessage)

        val underBudgetEval = RegionCrossingPolicy.evaluateHandoffDuration(
            elapsedMs = 4_250L,
            tier = tier,
            backendName = "gles",
            targetRegionName = "Soak Region 02",
            contextLabel = "before elevated",
        )
        assertTrue(underBudgetEval.withinBudget)
        assertEquals(4_250L, underBudgetEval.elapsedMs)
        assertEquals(12_000L, underBudgetEval.budgetMs)
        assertNull(underBudgetEval.failureMessage)

        val exactBoundaryEval = RegionCrossingPolicy.evaluateHandoffDuration(
            elapsedMs = 12_000L,
            tier = tier,
            backendName = "filament-vulkan",
            targetRegionName = "Soak Region 01",
            contextLabel = "before recovery",
        )
        assertTrue(exactBoundaryEval.withinBudget)
        assertEquals(12_000L, exactBoundaryEval.elapsedMs)
        assertEquals(12_000L, exactBoundaryEval.budgetMs)
        assertNull(exactBoundaryEval.failureMessage)
    }

    @Test
    fun handoffDurationFailsWhenExceedingBudgetWithDiagnosticDetails() {
        val tier = CanonicalWorkloads.tierById(CanonicalWorkloads.REGION_CROSSING_ID)

        val oneMsOver = RegionCrossingPolicy.evaluateHandoffDuration(
            elapsedMs = 12_001L,
            tier = tier,
            backendName = "filament",
            targetRegionName = "Soak Region 02",
            contextLabel = "before throttling",
        )
        assertFalse(oneMsOver.withinBudget)
        assertEquals(12_001L, oneMsOver.elapsedMs)
        assertEquals(12_000L, oneMsOver.budgetMs)
        val message = oneMsOver.failureMessage
        assertNotNull(message)
        assertTrue("Expected backend in failure message: $message", message!!.contains("filament"))
        assertTrue("Expected target region in failure message: $message", message.contains("Soak Region 02"))
        assertTrue("Expected context label in failure message: $message", message.contains("before throttling"))
        assertTrue("Expected elapsed ms in failure message: $message", message.contains("12001ms"))
        assertTrue("Expected budget ms in failure message: $message", message.contains("12000ms"))
    }

    @Test
    fun rejectsNonPositiveExplicitHandoffBudget() {
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = RegionCrossingPolicy.evaluateHandoffDuration(
                elapsedMs = 500L,
                budgetMs = 0L,
                backendName = "filament",
                targetRegionName = "Soak Region 01",
            )
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = RegionCrossingPolicy.evaluateHandoffDuration(
                elapsedMs = 500L,
                budgetMs = -100L,
                backendName = "filament",
                targetRegionName = "Soak Region 01",
            )
        }
    }

    @Test
    fun resolvesModeScopedProgressFileNamesForBothSuites() {
        assertEquals(
            "multi-teleport-soak-progress-filament.txt",
            RegionCrossingPolicy.pssSoakProgressFileName(backendName = "filament", useRegionCrossing = false),
        )
        assertEquals(
            "region-crossing-soak-progress-filament.txt",
            RegionCrossingPolicy.pssSoakProgressFileName(backendName = "filament", useRegionCrossing = true),
        )
        assertEquals(
            "region-crossing-soak-progress-gles.txt",
            RegionCrossingPolicy.pssSoakProgressFileName(backendName = "gles", useRegionCrossing = true),
        )

        val teleportThermalFile = RegionCrossingPolicy.thermalStabilityProgressFileName(
            backendName = "filament",
            useRegionCrossing = false,
        )
        val crossingThermalFile = RegionCrossingPolicy.thermalStabilityProgressFileName(
            backendName = "filament",
            useRegionCrossing = true,
        )
        assertEquals("thermal-stability-progress-filament.txt", teleportThermalFile)
        assertEquals("thermal-stability-region-crossing-progress-filament.txt", crossingThermalFile)
        assertTrue(teleportThermalFile.startsWith("thermal-stability-") && teleportThermalFile.endsWith(".txt"))
        assertTrue(crossingThermalFile.startsWith("thermal-stability-") && crossingThermalFile.endsWith(".txt"))
        assertFalse(teleportThermalFile == crossingThermalFile)

        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = RegionCrossingPolicy.pssSoakProgressFileName(backendName = "  ", useRegionCrossing = true)
        }
        val _ = assertThrows(IllegalArgumentException::class.java) {
            val _ = RegionCrossingPolicy.thermalStabilityProgressFileName(backendName = "", useRegionCrossing = false)
        }
    }
}
