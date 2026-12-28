package app.linkpoint.core

import org.junit.Rule

/**
 * Shared JUnit 4 base class that enforces per-method unit test timeouts using [TestTimeoutRule].
 *
 * Subclasses automatically inherit [unitTestTimeoutRule], which reads the Gradle-forwarded
 * `linkpoint.unitTestMethodTimeoutSeconds` system property (30s JVM default, 60s Android default)
 * and fails stalled test methods with [org.junit.runners.model.TestTimedOutException] and
 * stuck-thread diagnostics.
 *
 * For test classes that already extend another superclass or need a custom per-class ceiling,
 * declare `@get:Rule val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()` or
 * `TestTimeoutRule.seconds(...)` directly.
 */
abstract class TimedUnitTest {
    @get:Rule
    val unitTestTimeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()
}
