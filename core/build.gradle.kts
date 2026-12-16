import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.language.base.plugins.LifecycleBasePlugin
import java.time.Duration

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

val hasTestFixtures = layout.projectDirectory.dir("src/testFixtures").asFile.isDirectory
val hasLiveTest = layout.projectDirectory.dir("src/liveTest").asFile.isDirectory
val hasBenchmarkTest = layout.projectDirectory.dir("src/benchmarkTest").asFile.isDirectory

if (hasTestFixtures) {
    apply(plugin = "java-test-fixtures")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}

val liveTest =
    if (hasLiveTest) {
        sourceSets
            .create("liveTest") {
                compileClasspath += sourceSets.main.get().output
                runtimeClasspath += sourceSets.main.get().output
            }.also { sourceSet ->
                configurations.named(sourceSet.implementationConfigurationName) {
                    extendsFrom(configurations.implementation.get())
                }
                configurations.named(sourceSet.runtimeOnlyConfigurationName) {
                    extendsFrom(configurations.runtimeOnly.get())
                }
                kotlin.target.compilations.getByName("liveTest").associateWith(
                    kotlin.target.compilations.getByName("main"),
                )
            }
    } else {
        null
    }

val benchmarkTest =
    if (hasBenchmarkTest) {
        sourceSets
            .create("benchmarkTest") {
                compileClasspath += sourceSets.main.get().output
                runtimeClasspath += sourceSets.main.get().output
            }.also { sourceSet ->
                configurations.named(sourceSet.implementationConfigurationName) {
                    extendsFrom(configurations.implementation.get())
                }
                configurations.named(sourceSet.runtimeOnlyConfigurationName) {
                    extendsFrom(configurations.runtimeOnly.get())
                }
                kotlin.target.compilations.getByName("benchmarkTest").associateWith(
                    kotlin.target.compilations.getByName("main"),
                )
            }
    } else {
        null
    }

tasks.withType<JavaCompile> { options.release.set(17) }

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    if (hasLiveTest) {
        if (hasTestFixtures) {
            "liveTestImplementation"(testFixtures(project(":core")))
        }
        "liveTestImplementation"(libs.junit)
        "liveTestImplementation"(libs.kotlinx.coroutines.test)
    }
    if (hasBenchmarkTest) {
        if (hasTestFixtures) {
            "benchmarkTestImplementation"(testFixtures(project(":core")))
        }
        "benchmarkTestImplementation"(libs.junit)
        "benchmarkTestImplementation"(libs.kotlinx.coroutines.test)
    }
}

val coreTestMaxParallelForks =
    providers
        .gradleProperty("linkpoint.coreTestMaxParallelForks")
        .map(String::toInt)
        .orNull
        ?.coerceAtLeast(1)
        ?: (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)

tasks.test {
    useJUnit()
    maxHeapSize = "1536m"
    maxParallelForks = coreTestMaxParallelForks
    timeout.set(Duration.ofMinutes(5))
    testLogging {
        events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}

liveTest?.let { liveTestSourceSet ->
    tasks.register<Test>("liveTest") {
        description = "Runs live simulator tests against a real OpenSim or Second Life grid."
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        testClassesDirs = liveTestSourceSet.output.classesDirs
        classpath = liveTestSourceSet.runtimeClasspath
        useJUnit()
        maxHeapSize = "4g"
        // Serial: OpenSim/SL live tests share one simulator and avatar account,
        // so parallel forks collide with LoginFailure.
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(20))
        testLogging {
            events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
            exceptionFormat = TestExceptionFormat.FULL
            showExceptions = true
            showCauses = true
            showStackTraces = true
        }
    }
}

benchmarkTest?.let { benchmarkTestSourceSet ->
    tasks.register<Test>("benchmarkTest") {
        description = "Runs opt-in wall-clock microbenchmark tests for :core in isolation."
        group = LifecycleBasePlugin.VERIFICATION_GROUP
        testClassesDirs = benchmarkTestSourceSet.output.classesDirs
        classpath = benchmarkTestSourceSet.runtimeClasspath
        useJUnit()
        maxHeapSize = "2g"
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(10))
        testLogging {
            events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
            exceptionFormat = TestExceptionFormat.FULL
            showExceptions = true
            showCauses = true
            showStackTraces = true
        }
    }
}
