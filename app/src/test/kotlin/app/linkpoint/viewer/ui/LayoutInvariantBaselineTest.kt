package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LayoutInvariantBaselineTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun formatFailureReportReturnsEmptyStringForCleanEvaluation() {
        val evaluation = LayoutInvariantBaselineEvaluation(
            configName = "compact_phone_360dp",
            newViolations = emptyList(),
            staleBaselineKeys = emptyList(),
            matchedCount = 3,
        )

        assertTrue(evaluation.isClean)
        assertEquals("", evaluation.formatFailureReport())
    }

    @Test
    fun formatFailureReportIncludesOnlyNewViolationsWhenNoStaleKeys() {
        val violation = LayoutInvariantViolation(
            screenId = "inventory",
            screenDisplayName = "Inventory",
            configName = "compact_phone_360dp",
            rule = LayoutInvariantRule.SIBLING_OVERLAP,
            nodeDescriptor = "tag='btn_a' <-> tag='btn_b'",
            detail = "sibling overlap",
            cellLabel = "[screen=inventory, config=compact_phone_360dp]",
        )
        val evaluation = LayoutInvariantBaselineEvaluation(
            configName = "compact_phone_360dp",
            newViolations = listOf(violation),
            staleBaselineKeys = emptyList(),
            matchedCount = 0,
        )

        val report = evaluation.formatFailureReport()
        assertFalse(evaluation.isClean)
        assertTrue(report.contains("Layout invariant baseline ratchet failed for config 'compact_phone_360dp':"))
        assertTrue(report.contains("New unbaselined violations (1):"))
        assertTrue(report.contains(violation.formatMessage()))
        assertTrue(report.contains("baselineKey: ${violation.baselineKey}"))
        assertFalse(report.contains("Stale baseline entries"))
    }

    @Test
    fun formatFailureReportIncludesOnlyStaleKeysWhenNoNewViolations() {
        val staleKey = "chat|compact_phone_360dp|vertical_clipping|text='Send'"
        val evaluation = LayoutInvariantBaselineEvaluation(
            configName = "compact_phone_360dp",
            newViolations = emptyList(),
            staleBaselineKeys = listOf(staleKey),
            matchedCount = 1,
        )

        val report = evaluation.formatFailureReport()
        assertFalse(evaluation.isClean)
        assertTrue(report.contains("Layout invariant baseline ratchet failed for config 'compact_phone_360dp':"))
        assertFalse(report.contains("New unbaselined violations"))
        assertTrue(report.contains("Stale baseline entries that no longer reproduce (1)"))
        assertTrue(report.contains("    - $staleKey"))
    }

    @Test
    fun formatFailureReportIncludesBothSectionsWhenBothFail() {
        val violation = LayoutInvariantViolation(
            screenId = "inventory",
            screenDisplayName = "Inventory",
            configName = "compact_phone_360dp",
            rule = LayoutInvariantRule.SIBLING_OVERLAP,
            nodeDescriptor = "tag='btn_a' <-> tag='btn_b'",
            detail = "sibling overlap",
            cellLabel = "[screen=inventory, config=compact_phone_360dp]",
        )
        val staleKey = "chat|compact_phone_360dp|vertical_clipping|text='Send'"
        val evaluation = LayoutInvariantBaselineEvaluation(
            configName = "compact_phone_360dp",
            newViolations = listOf(violation),
            staleBaselineKeys = listOf(staleKey),
            matchedCount = 0,
        )

        val report = evaluation.formatFailureReport()
        assertFalse(evaluation.isClean)
        assertTrue(report.contains("Layout invariant baseline ratchet failed for config 'compact_phone_360dp':"))
        assertTrue(report.contains("New unbaselined violations (1):"))
        assertTrue(report.contains(violation.formatMessage()))
        assertTrue(report.contains("Stale baseline entries that no longer reproduce (1)"))
        assertTrue(report.contains("    - $staleKey"))
    }
}
