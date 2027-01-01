package app.linkpoint.viewer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets

class VisualSnapshotTestSupportTest {

    private fun sampleDirtyEvaluation(): LayoutInvariantBaselineEvaluation {
        val violation = LayoutInvariantViolation(
            screenId = "login",
            screenDisplayName = "Login",
            configName = "tablet_1024dp_light",
            rule = LayoutInvariantRule.COLLAPSED_NODE,
            nodeDescriptor = "tag='login_name_input'",
            detail = "width=0dp",
            cellLabel = "Login @ tablet_1024dp_light",
        )
        return LayoutInvariantBaseline.evaluate(
            configName = "tablet_1024dp_light",
            observedViolations = listOf(violation),
            baselineEntries = emptySet(),
        )
    }

    private inline fun withRecordModeProperty(value: String?, block: () -> Unit) {
        val key = VisualSnapshotTestSupport.ROBORAZZI_RECORD_SYSTEM_PROPERTY
        val previous = System.getProperty(key)
        try {
            if (value == null) {
                val _ = System.clearProperty(key)
            } else {
                val _ = System.setProperty(key, value)
            }
            block()
        } finally {
            if (previous == null) {
                val _ = System.clearProperty(key)
            } else {
                val _ = System.setProperty(key, previous)
            }
        }
    }

    @Test(timeout = 10_000L)
    fun isRoborazziRecordModeReflectsSystemProperty() {
        withRecordModeProperty(null) {
            assertFalse(VisualSnapshotTestSupport.isRoborazziRecordMode())
        }
        withRecordModeProperty("false") {
            assertFalse(VisualSnapshotTestSupport.isRoborazziRecordMode())
        }
        withRecordModeProperty("true") {
            assertTrue(VisualSnapshotTestSupport.isRoborazziRecordMode())
        }
        withRecordModeProperty("TRUE") {
            assertTrue(VisualSnapshotTestSupport.isRoborazziRecordMode())
        }
    }

    @Test(timeout = 10_000L)
    fun enforceLayoutInvariantEvaluationFailsClosedOutsideRecordMode() {
        val evaluation = sampleDirtyEvaluation()
        assertFalse(evaluation.isClean)

        withRecordModeProperty(null) {
            val collected = mutableListOf<String>()
            VisualSnapshotTestSupport.enforceLayoutInvariantEvaluation(
                evaluation = evaluation,
                collectFailures = collected,
            )
            assertEquals(1, collected.size)
            assertTrue(collected.single().contains("login_name_input"))

            try {
                VisualSnapshotTestSupport.enforceLayoutInvariantEvaluation(evaluation = evaluation)
                fail("Expected AssertionError when not in Roborazzi record mode")
            } catch (expected: AssertionError) {
                assertTrue(expected.message.orEmpty().contains("login_name_input"))
            }
        }
    }

    @Test(timeout = 10_000L)
    fun enforceLayoutInvariantEvaluationLogsWarningAndContinuesInRecordMode() {
        val evaluation = sampleDirtyEvaluation()
        assertFalse(evaluation.isClean)

        withRecordModeProperty("true") {
            val originalErr = System.err
            val captured = ByteArrayOutputStream()
            try {
                System.setErr(PrintStream(captured, true, StandardCharsets.UTF_8))
                val collected = mutableListOf<String>()
                VisualSnapshotTestSupport.enforceLayoutInvariantEvaluation(
                    evaluation = evaluation,
                    collectFailures = collected,
                )
                assertTrue("Expected no collected failures in record mode", collected.isEmpty())

                // Direct mode (collectFailures == null) must also not throw in record mode.
                VisualSnapshotTestSupport.enforceLayoutInvariantEvaluation(evaluation = evaluation)
            } finally {
                System.setErr(originalErr)
            }
            val stderrText = captured.toString(StandardCharsets.UTF_8)
            assertTrue(
                "Expected record-mode warning in stderr, got: $stderrText",
                stderrText.contains("WARNING") &&
                    stderrText.contains("roborazzi.test.record=true") &&
                    stderrText.contains("login_name_input"),
            )
        }
    }
}
