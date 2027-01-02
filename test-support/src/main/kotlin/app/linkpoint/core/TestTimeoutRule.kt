package app.linkpoint.core

import org.junit.rules.TestRule
import org.junit.rules.Timeout
import org.junit.runner.Description
import org.junit.runners.model.MultipleFailureException
import org.junit.runners.model.Statement
import org.junit.runners.model.TestTimedOutException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Reusable JUnit 4 per-test timeout rule with stuck-thread detection enabled
 * (`withLookingForStuckThread(true)`), so concurrency-heavy unit tests interrupt deadlocked threads
 * directly and emit JUnit XML failures instead of stalling until Gradle's task-level timeout kills
 * the worker JVM.
 *
 * On pure JVM tests, delegates directly to JUnit 4's [Timeout] builder with
 * `withLookingForStuckThread(true)`. When running inside Robolectric's sandbox (where Android's
 * PAUSED main [android.os.Looper] requires test execution on the Robolectric main thread), runs
 * the statement on the calling thread with a daemon watchdog timer that interrupts the test thread,
 * captures main-thread and stuck-thread stack traces, clears the interrupt flag for subsequent
 * tests, and fails with [TestTimedOutException].
 *
 * When constructed via [fromSystemProperty], reads the `linkpoint.unitTestMethodTimeoutSeconds`
 * system property (forwarded by `configureUnitTestMethodTimeoutWatchdog`) and falls back to
 * [DEFAULT_TIMEOUT_SECONDS].
 */
class TestTimeoutRule internal constructor(
    private val timeoutValue: Long,
    private val timeUnit: TimeUnit = TimeUnit.SECONDS,
    private val forceSameThreadWatchdog: Boolean = false,
) : TestRule {
    constructor(
        timeoutValue: Long,
        timeUnit: TimeUnit = TimeUnit.SECONDS,
    ) : this(
        timeoutValue = timeoutValue,
        timeUnit = timeUnit,
        forceSameThreadWatchdog = false,
    )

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
    ): Statement {
        if (!forceSameThreadWatchdog && !isRobolectricEnvironment()) {
            return delegate.apply(base, description)
        }
        return sameThreadTimeoutStatement(base)
    }

    private fun sameThreadTimeoutStatement(base: Statement): Statement = object : Statement() {
        override fun evaluate() {
            val testThread = Thread.currentThread()
            val timedOut = AtomicBoolean(false)
            val finished = AtomicBoolean(false)
            val mainStackRef = AtomicReference<Array<StackTraceElement>?>(null)
            val stuckThreadExceptionRef = AtomicReference<Exception?>(null)

            val timeoutMillis = timeUnit.toMillis(timeoutValue).coerceAtLeast(1L)
            val watchdogFuture =
                WATCHDOG_EXECUTOR.scheduleAtFixedRate(
                    {
                        if (finished.get()) {
                            return@scheduleAtFixedRate
                        }
                        if (timedOut.compareAndSet(false, true)) {
                            mainStackRef.set(testThread.stackTrace)
                            stuckThreadExceptionRef.set(findStuckThreadException(testThread))
                        }
                        testThread.interrupt()
                    },
                    timeoutMillis,
                    REINTERRUPT_INTERVAL_MILLIS,
                    TimeUnit.MILLISECONDS,
                )

            try {
                base.evaluate()
            } catch (thrown: Throwable) {
                if (timedOut.get()) {
                    val _ = Thread.interrupted()
                    throw buildTimeoutFailure(
                        mainStack = mainStackRef.get(),
                        stuckThreadException = stuckThreadExceptionRef.get(),
                    )
                }
                throw thrown
            } finally {
                finished.set(true)
                val _ = watchdogFuture.cancel(false)
                if (timedOut.get()) {
                    val _ = Thread.interrupted()
                }
            }

            if (timedOut.get()) {
                val _ = Thread.interrupted()
                throw buildTimeoutFailure(
                    mainStack = mainStackRef.get(),
                    stuckThreadException = stuckThreadExceptionRef.get(),
                )
            }
        }
    }

    private fun buildTimeoutFailure(
        mainStack: Array<StackTraceElement>?,
        stuckThreadException: Exception?,
    ): Throwable {
        val timeoutException = TestTimedOutException(timeoutValue, timeUnit)
        if (mainStack != null && mainStack.isNotEmpty()) {
            timeoutException.stackTrace = mainStack
        }
        if (stuckThreadException != null) {
            return MultipleFailureException(listOf(timeoutException, stuckThreadException))
        }
        return timeoutException
    }

    companion object {
        const val TIMEOUT_SECONDS_SYSTEM_PROPERTY: String = "linkpoint.unitTestMethodTimeoutSeconds"
        const val DEFAULT_TIMEOUT_SECONDS: Long = 30L
        private const val REINTERRUPT_INTERVAL_MILLIS: Long = 250L

        private val WATCHDOG_EXECUTOR: ScheduledExecutorService =
            Executors.newScheduledThreadPool(1) { runnable ->
                Thread(runnable, "linkpoint-test-timeout-watchdog").apply {
                    isDaemon = true
                }
            }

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

        internal fun sameThreadMillis(millis: Long): TestTimeoutRule = TestTimeoutRule(
            timeoutValue = millis,
            timeUnit = TimeUnit.MILLISECONDS,
            forceSameThreadWatchdog = true,
        )

        private fun isRobolectricEnvironment(): Boolean {
            val contextClName = Thread.currentThread().contextClassLoader?.javaClass?.name.orEmpty()
            if (contextClName.contains("robolectric", ignoreCase = true)) {
                return true
            }
            val ownClName = TestTimeoutRule::class.java.classLoader?.javaClass?.name.orEmpty()
            if (ownClName.contains("robolectric", ignoreCase = true)) {
                return true
            }
            return try {
                val buildClass =
                    Class.forName(
                        "android.os.Build",
                        false,
                        Thread.currentThread().contextClassLoader,
                    )
                val fingerprint = buildClass.getField("FINGERPRINT").get(null) as? String
                "robolectric".equals(fingerprint, ignoreCase = true)
            } catch (_: Throwable) {
                false
            }
        }

        private fun findStuckThreadException(mainThread: Thread): Exception? {
            val currentThread = Thread.currentThread()
            val group = mainThread.threadGroup ?: return null
            val activeEstimate = group.activeCount().coerceAtLeast(8)
            val threads = arrayOfNulls<Thread>(activeEstimate * 2)
            val count = group.enumerate(threads, true)
            var stuckThread: Thread? = null
            var stuckStack: Array<StackTraceElement>? = null
            for (index in 0 until count) {
                val candidate = threads[index] ?: continue
                if (candidate === mainThread || candidate === currentThread) {
                    continue
                }
                if (candidate.isDaemon || candidate.state != Thread.State.RUNNABLE) {
                    continue
                }
                val stack = candidate.stackTrace
                if (stack.isNotEmpty()) {
                    stuckThread = candidate
                    stuckStack = stack
                    break
                }
            }
            if (stuckThread == null || stuckStack == null) {
                return null
            }
            return Exception("Appears to be stuck in thread ${stuckThread.name}").apply {
                stackTrace = stuckStack
            }
        }
    }
}
