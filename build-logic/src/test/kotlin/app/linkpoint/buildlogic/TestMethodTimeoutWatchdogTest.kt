package app.linkpoint.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestResult
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit
import org.gradle.api.tasks.testing.Test as GradleTestTask

class TestMethodTimeoutWatchdogTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun projectWithGradleProperties(props: Map<String, String>) = ProjectBuilder
        .builder()
        .withProjectDir(
            tempFolder.newFolder().also { dir ->
                if (props.isNotEmpty()) {
                    File(dir, "gradle.properties").writeText(
                        props.entries.joinToString("\n") { (k, v) -> "$k=$v" } + "\n",
                    )
                }
            },
        ).build()

    private fun fakeDescriptor(
        className: String?,
        name: String,
        parent: TestDescriptor? = null,
    ): TestDescriptor = object : TestDescriptor {
        override fun getName(): String = name

        override fun getDisplayName(): String = name

        override fun getClassName(): String? = className

        override fun isComposite(): Boolean = parent == null

        override fun getParent(): TestDescriptor? = parent
    }

    private fun fakeResult(type: TestResult.ResultType = TestResult.ResultType.SUCCESS): TestResult = object : TestResult {
        override fun getResultType(): TestResult.ResultType = type

        override fun getException(): Throwable? = null

        override fun getExceptions(): MutableList<Throwable> = mutableListOf()

        override fun getStartTime(): Long = 0L

        override fun getEndTime(): Long = 1L

        override fun getTestCount(): Long = 1L

        override fun getSuccessfulTestCount(): Long = 1L

        override fun getFailedTestCount(): Long = 0L

        override fun getSkippedTestCount(): Long = 0L

        override fun getAssumptionFailure(): org.gradle.api.tasks.testing.TestFailure? = null

        override fun getFailures(): MutableList<org.gradle.api.tasks.testing.TestFailure> = mutableListOf()
    }

    @Test
    fun resolveConfiguredUnitTestMethodTimeoutSecondsUsesDefaultAndValidatesOverrides() {
        val defaultProject = projectWithGradleProperties(emptyMap())
        assertEquals(
            DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
            resolveConfiguredUnitTestMethodTimeoutSeconds(defaultProject.providers),
        )
        assertEquals(
            DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
            resolveConfiguredUnitTestMethodTimeoutSeconds(
                defaultProject.providers,
                defaultSeconds = DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
            ),
        )

        val customProject =
            projectWithGradleProperties(
                mapOf(UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY to " 45 "),
            )
        assertEquals(45L, resolveConfiguredUnitTestMethodTimeoutSeconds(customProject.providers))

        for (bad in listOf("0", "-5", "abc")) {
            val badProject =
                projectWithGradleProperties(
                    mapOf(UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY to bad),
                )
            try {
                val _ = resolveConfiguredUnitTestMethodTimeoutSeconds(badProject.providers)
                fail("Expected GradleException for invalid value '$bad'")
            } catch (_: GradleException) {
                // Expected
            }
        }
    }

    @Test
    fun watchdogListenerLogsStalledTestClassAndMethodOnceAndCleansUp() {
        val listener =
            UnitTestMethodTimeoutWatchdogListener(
                taskPath = ":core:test",
                thresholdMillis = 10_000L,
            )
        val rootSuite = fakeDescriptor(className = null, name = "Gradle Test Run :core:test", parent = null)
        val testDescriptor =
            fakeDescriptor(
                className = "app.linkpoint.core.StalledTest",
                name = "deadlockedMethod",
                parent = rootSuite,
            )
        try {
            listener.beforeSuite(rootSuite)
            listener.beforeTest(testDescriptor)

            val warnings = mutableListOf<String>()
            val farFutureNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(25L)
            listener.checkActiveTests(farFutureNanos) { warnings.add(it) }
            listener.checkActiveTests(farFutureNanos + TimeUnit.SECONDS.toNanos(5L)) { warnings.add(it) }

            assertEquals("Expected stalled test to be warned once", 1, warnings.size)
            assertTrue(warnings[0].contains(":core:test"))
            assertTrue(warnings[0].contains("app.linkpoint.core.StalledTest.deadlockedMethod"))
            assertTrue(warnings[0].contains("without JUnit interruption"))
            assertTrue(warnings[0].contains("threshold=10s"))

            listener.afterTest(testDescriptor, fakeResult())
        } finally {
            listener.afterSuite(rootSuite, fakeResult())
        }
    }

    @Test
    fun configureUnitTestMethodTimeoutWatchdogSetsSystemProperty() {
        val project = projectWithGradleProperties(emptyMap())
        val testTask = project.tasks.register("unitTestSample", GradleTestTask::class.java).get()
        configureUnitTestMethodTimeoutWatchdog(testTask, thresholdSeconds = 42L)
        assertEquals("42", testTask.systemProperties[UNIT_TEST_METHOD_TIMEOUT_SECONDS_PROPERTY])
    }
}
