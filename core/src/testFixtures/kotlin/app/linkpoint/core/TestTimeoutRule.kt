package app.linkpoint.core

import org.junit.rules.TestRule
import org.junit.rules.Timeout
import org.junit.runner.Description
import org.junit.runners.model.Statement
import java.util.concurrent.TimeUnit

/**
 * Reusable JUnit 4 per-test timeout rule built on [Timeout] with stuck-thread detection enabled
 * (`withLookingForStuckThread(true)`), so concurrency-heavy unit tests interrupt deadlocked threads
 * directly and emit JUnit XML failures instead of stalling until Gradle's task-level timeout kills
 * the worker JVM.
 *
 * When constructed with no explicit duration, reads the `linkpoint.unitTestMethodTimeoutSeconds`
 * system property (forwarded by `configureUnitTestMethodTimeoutWatchdog`) and falls back to
 * [DEFAULT_TIMEOUT_SECONDS].
 */
class TestTimeoutRule(
    private val timeoutValue: Long,
    private val timeUnit: TimeUnit = TimeUnit.SECONDS,
) : TestRule {
    init {
        require(timeoutValue > 0L) { "timeoutValue must be > 0, got $timeoutValue." }
    }

    private val delegate: Timeout =
        Timeout
            .builder()
            .withTimeout(timeoutValue, timeUnit)
            .withLookingForStuckThread(true)
            .build()

    override fun apply(
        base: Statement,
        description: Description,
    ): Statement = delegate.apply(base, description)

    companion object {
        const val TIMEOUT_SECONDS_SYSTEM_PROPERTY: String = "linkpoint.unitTestMethodTimeoutSeconds"
        const val DEFAULT_TIMEOUT_SECONDS: Long = 30L

        fun fromSystemProperty(defaultSeconds: Long = DEFAULT_TIMEOUT_SECONDS): TestTimeoutRule {
            val configured =
                System
                    .getProperty(TIMEOUT_SECONDS_SYSTEM_PROPERTY)
                    ?.trim()
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
                    ?: defaultSeconds
            return TestTimeoutRule(timeoutValue = configured, timeUnit = TimeUnit.SECONDS)
        }

        fun seconds(seconds: Long): TestTimeoutRule = TestTimeoutRule(timeoutValue = seconds, timeUnit = TimeUnit.SECONDS)

        fun millis(millis: Long): TestTimeoutRule = TestTimeoutRule(timeoutValue = millis, timeUnit = TimeUnit.MILLISECONDS)
    }
}
