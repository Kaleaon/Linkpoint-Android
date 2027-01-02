import app.linkpoint.buildlogic.DEFAULT_JVM_UNIT_TEST_FORK_EVERY
import app.linkpoint.buildlogic.DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE
import app.linkpoint.buildlogic.DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS
import app.linkpoint.buildlogic.configureAdaptiveMaxParallelForks
import app.linkpoint.buildlogic.configureTestWorkerIsolation
import app.linkpoint.buildlogic.configureUnitTestMethodTimeoutWatchdog
import app.linkpoint.buildlogic.isImportBuild
import app.linkpoint.buildlogic.resolveConfiguredMaxTestForks
import app.linkpoint.buildlogic.resolveConfiguredTestForkEvery
import app.linkpoint.buildlogic.resolveConfiguredUnitTestMethodTimeoutSeconds
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
    id("linkpoint.build-logic")
    id("linkpoint.git-hooks")
    id("linkpoint.spotless")
    id("java-library")
    alias(libs.plugins.kotlin.jvm)
}

val isImportBuild = isImportBuild(project)
val hasUnitTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}

dependencies {
    api(libs.junit)
    if (hasUnitTestSources) {
        testImplementation(libs.junit)
    }
}

val testSupportTestDefaultMaxForksCap = 2
val configuredTestSupportTestMaxParallelForks =
    resolveConfiguredMaxTestForks(providers, "linkpoint.testSupportTestMaxParallelForks")
val configuredTestSupportTestForkEvery =
    resolveConfiguredTestForkEvery(
        providers = providers,
        moduleProp = "linkpoint.testSupportTestForkEvery",
        defaultForkEvery = DEFAULT_JVM_UNIT_TEST_FORK_EVERY,
    )
val testSupportUnitTestMethodTimeoutSeconds =
    resolveConfiguredUnitTestMethodTimeoutSeconds(
        providers = providers,
        defaultSeconds = DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
    )
val testSupportTestMaxHeapSize =
    providers
        .gradleProperty("linkpoint.testSupportTestMaxHeapSize")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "512m"

tasks.withType<Test>().configureEach {
    configureTestWorkerIsolation(
        test = this,
        forkEvery = configuredTestSupportTestForkEvery,
        maxMetaspaceSize = DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE,
    )
}

tasks.test {
    enabled = hasUnitTestSources
    useJUnit()
    maxHeapSize = testSupportTestMaxHeapSize
    configureAdaptiveMaxParallelForks(
        this,
        configuredTestSupportTestMaxParallelForks,
        testSupportTestDefaultMaxForksCap,
    )
    timeout.set(Duration.ofMinutes(5))
    configureUnitTestMethodTimeoutWatchdog(
        test = this,
        thresholdSeconds = testSupportUnitTestMethodTimeoutSeconds,
    )
    testLogging {
        events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}
