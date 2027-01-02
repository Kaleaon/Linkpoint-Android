package app.linkpoint.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.Description
import org.junit.runners.model.MultipleFailureException
import org.junit.runners.model.Statement
import org.junit.runners.model.TestTimedOutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TestTimeoutRuleTest {
    private companion object {
        const val AWAIT_TIMEOUT_MS = 5_000L
    }

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun fastStatementCompletesSuccessfully() {
        val rule = TestTimeoutRule.seconds(5L)
        var executed = false
        val statement =
            rule.apply(
                object : Statement() {
                    override fun evaluate() {
                        executed = true
                    }
                },
                Description.createTestDescription(TestTimeoutRuleTest::class.java, "fastStatementCompletesSuccessfully"),
            )
        statement.evaluate()
        assertTrue("Expected wrapped statement to execute", executed)
    }

    @Test
    fun stalledStatementFailsWithTestTimedOutException() {
        val rule = TestTimeoutRule.millis(200L)
        val neverReleased = CountDownLatch(1)
        val statement =
            rule.apply(
                object : Statement() {
                    override fun evaluate() {
                        val _ = neverReleased.await(AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    }
                },
                Description.createTestDescription(TestTimeoutRuleTest::class.java, "stalledStatementFailsWithTestTimedOutException"),
            )
        try {
            statement.evaluate()
            fail("Expected TestTimeoutRule to interrupt stalled statement")
        } catch (expected: TestTimedOutException) {
            assertTrue(
                "Expected timeout message to mention milliseconds, got: ${expected.message}",
                expected.message.orEmpty().contains("200"),
            )
        }
    }

    @Test
    fun sameThreadWatchdogInterruptsStalledStatementAndClearsInterruptFlag() {
        val rule = TestTimeoutRule.sameThreadMillis(150L)
        val neverReleased = CountDownLatch(1)
        val callingThread = Thread.currentThread()
        var ranOnCallingThread = false
        val statement =
            rule.apply(
                object : Statement() {
                    override fun evaluate() {
                        ranOnCallingThread = Thread.currentThread() === callingThread
                        val _ = neverReleased.await(AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                    }
                },
                Description.createTestDescription(TestTimeoutRuleTest::class.java, "sameThreadWatchdogInterruptsStalledStatement"),
            )
        try {
            statement.evaluate()
            fail("Expected same-thread TestTimeoutRule to interrupt stalled statement")
        } catch (expected: TestTimedOutException) {
            assertTrue(
                "Expected timeout message to mention 150ms, got: ${expected.message}",
                expected.message.orEmpty().contains("150"),
            )
        } catch (expected: MultipleFailureException) {
            assertTrue(
                "Expected TestTimedOutException inside MultipleFailureException, got: ${expected.failures}",
                expected.failures.any { it is TestTimedOutException },
            )
        }
        assertTrue("Expected same-thread watchdog to run statement on calling thread", ranOnCallingThread)
        assertFalse(
            "Expected calling thread interrupt flag to be cleared after timeout",
            Thread.currentThread().isInterrupted,
        )
    }

    @Test
    fun sameThreadWatchdogStillThrowsTimeoutWhenInterruptedExceptionIsSwallowed() {
        val rule = TestTimeoutRule.sameThreadMillis(150L)
        val neverReleased = CountDownLatch(1)
        val statement =
            rule.apply(
                object : Statement() {
                    override fun evaluate() {
                        try {
                            val _ = neverReleased.await(AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                        } catch (_: InterruptedException) {
                            // Intentionally swallow to verify watchdog still fails the test.
                        }
                    }
                },
                Description.createTestDescription(TestTimeoutRuleTest::class.java, "sameThreadSwallowedInterrupt"),
            )
        try {
            statement.evaluate()
            fail("Expected same-thread TestTimeoutRule to fail even when InterruptedException is swallowed")
        } catch (expected: TestTimedOutException) {
            assertTrue(expected.message.orEmpty().contains("150"))
        } catch (expected: MultipleFailureException) {
            assertTrue(expected.failures.any { it is TestTimedOutException })
        }
        assertFalse(Thread.currentThread().isInterrupted)
    }

    @Test
    fun fromSystemPropertyReadsConfiguredOverrideAndIgnoresInvalidValues() {
        val previous = System.getProperty(TestTimeoutRule.TIMEOUT_SECONDS_SYSTEM_PROPERTY)
        try {
            val _ = System.setProperty(TestTimeoutRule.TIMEOUT_SECONDS_SYSTEM_PROPERTY, "12")
            val validRule = TestTimeoutRule.fromSystemProperty(defaultSeconds = 30L)
            validRule
                .apply(
                    object : Statement() {
                        override fun evaluate() = Unit
                    },
                    Description.createTestDescription(TestTimeoutRuleTest::class.java, "validOverride"),
                ).evaluate()

            val _ = System.setProperty(TestTimeoutRule.TIMEOUT_SECONDS_SYSTEM_PROPERTY, "not-a-number")
            val fallbackRule = TestTimeoutRule.fromSystemProperty(defaultSeconds = 5L)
            fallbackRule
                .apply(
                    object : Statement() {
                        override fun evaluate() = Unit
                    },
                    Description.createTestDescription(TestTimeoutRuleTest::class.java, "invalidOverride"),
                ).evaluate()
        } finally {
            if (previous == null) {
                val _ = System.clearProperty(TestTimeoutRule.TIMEOUT_SECONDS_SYSTEM_PROPERTY)
            } else {
                val _ = System.setProperty(TestTimeoutRule.TIMEOUT_SECONDS_SYSTEM_PROPERTY, previous)
            }
        }
    }

    @Test
    fun timedUnitTestBaseClassProvidesEnforcingTimeoutRule() {
        val sample = object : TimedUnitTest() {}
        assertNotNull(sample.unitTestTimeoutRule)
    }
}
