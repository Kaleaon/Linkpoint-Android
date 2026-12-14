import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
    `java-test-fixtures`
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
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

tasks.withType<JavaCompile> { options.release.set(17) }

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

val liveTestPatterns = listOf("**/*LiveTest.class", "**/OpenSimLive*Test.class")

val coreTestMaxParallelForks =
    providers
        .gradleProperty("linkpoint.coreTestMaxParallelForks")
        .map(String::toInt)
        .orNull
        ?.coerceAtLeast(1)
        ?: (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)

tasks.test {
    useJUnit()
    exclude(liveTestPatterns)
    maxHeapSize = "1536m"
    maxParallelForks = coreTestMaxParallelForks
    timeout.set(Duration.ofMinutes(20))
    testLogging {
        events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}

tasks.register<Test>("liveTest") {
    description = "Runs live OpenSim and Second Life integration tests serially."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnit()
    include(liveTestPatterns)
    maxHeapSize = "4g"
    // Serial: OpenSim live tests share one simulator and avatar account;
    // parallel forks log in concurrently and fail with LoginFailure.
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
