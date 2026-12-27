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
    implementation(libs.kotlinx.serialization.json)
    if (hasUnitTestSources) {
        testImplementation(libs.junit)
    }
}

val wearContractTestDefaultMaxForksCap = 2
val configuredWearContractTestMaxParallelForks =
    resolveConfiguredMaxTestForks(providers, "linkpoint.wearContractTestMaxParallelForks")
val configuredWearContractTestForkEvery =
    resolveConfiguredTestForkEvery(
        providers = providers,
        moduleProp = "linkpoint.wearContractTestForkEvery",
        defaultForkEvery = DEFAULT_JVM_UNIT_TEST_FORK_EVERY,
    )
val wearContractUnitTestMethodTimeoutSeconds =
    resolveConfiguredUnitTestMethodTimeoutSeconds(
        providers = providers,
        defaultSeconds = DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
    )
val wearContractTestMaxHeapSize =
    providers
        .gradleProperty("linkpoint.wearContractTestMaxHeapSize")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "512m"

tasks.withType<Test>().configureEach {
    configureTestWorkerIsolation(
        test = this,
        forkEvery = configuredWearContractTestForkEvery,
        maxMetaspaceSize = DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE,
    )
}

tasks.test {
    enabled = hasUnitTestSources
    useJUnit()
    maxHeapSize = wearContractTestMaxHeapSize
    configureAdaptiveMaxParallelForks(
        this,
        configuredWearContractTestMaxParallelForks,
        wearContractTestDefaultMaxForksCap,
    )
    timeout.set(Duration.ofMinutes(5))
    configureUnitTestMethodTimeoutWatchdog(
        test = this,
        thresholdSeconds = wearContractUnitTestMethodTimeoutSeconds,
    )
    testLogging {
        events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}
