import app.linkpoint.buildlogic.BenchmarkReportDirArgProvider
import app.linkpoint.buildlogic.RobolectricOfflineArgProvider
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
    id("linkpoint.android-library")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits alias(libs.plugins.kotlin.compose) so audio, voice, and media
    // subsystems compile without Compose IR overhead.
    alias(libs.plugins.kotlin.serialization)
}

val hasLocalTestSuites =
    rootProject.layout.projectDirectory.dir("app/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("viewer-contracts/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("world/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("viewer-data/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("viewer-host/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("core/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("mockgrid").asFile.isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites
val hasCoreTestFixtures =
    !isImportBuild && rootProject.layout.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasMediaAudioTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory
val hasMediaAudioBenchmarkTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/benchmarkTest/kotlin").asFile.isDirectory
val hasAnyMediaAudioUnitTestSources = hasMediaAudioTestSources || hasMediaAudioBenchmarkTestSources

android {
    namespace = "app.linkpoint.viewer.mediaaudio"

    sourceSets {
        if (hasMediaAudioBenchmarkTestSources) {
            getByName("test") {
                kotlin.directories.add("src/benchmarkTest/kotlin")
            }
        }
    }

    testOptions {
        unitTests.all { test ->
            test.exclude("**/*BenchmarkTest.class")
        }
    }
}

dependencies {
    api(project(":core"))
    api(project(":viewer-contracts"))
    implementation(project(":viewer-data"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.tracing)
    implementation(libs.androidx.core.telecom)
    implementation(libs.androidx.lifecycle.common)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.stream.webrtc.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.session)
    if (hasAnyMediaAudioUnitTestSources) {
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
    }
    if (hasMediaAudioTestSources) {
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        "mediaAudioRobolectricSdk"(libs.robolectric.android.all)
    }
}

if (hasMediaAudioBenchmarkTestSources) {
    val rootProjectDir = rootProject.layout.projectDirectory
    val mediaAudioBenchmarkReportDir =
        providers
            .gradleProperty("linkpoint.benchmark.reportDir")
            .map { rootProjectDir.dir(it) }
            .orElse(layout.buildDirectory.dir("reports/benchmarks"))
    val prepareMediaAudioRobolectricDependencies =
        if (hasMediaAudioTestSources) {
            tasks.named<Sync>("prepareMediaAudioRobolectricDependencies")
        } else {
            null
        }
    tasks.register<Test>("benchmarkTest") {
        group = "verification"
        description = "Runs opt-in wall-clock microbenchmark tests for :media-audio in isolation."
        useJUnit()
        include("**/*BenchmarkTest.class")
        maxHeapSize = "2g"
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(10))
        outputs.upToDateWhen { false }
        jvmArgumentProviders.add(BenchmarkReportDirArgProvider(mediaAudioBenchmarkReportDir))
        doFirst {
            val reportDirFile = mediaAudioBenchmarkReportDir.get().asFile
            if (reportDirFile.isDirectory) {
                reportDirFile.listFiles { file -> file.isFile && file.name.endsWith(".json") }?.forEach { it.delete() }
            } else {
                reportDirFile.mkdirs()
            }
        }
        val debugUnitTests = tasks.withType<Test>().matching { it.name == "testDebugUnitTest" }
        testClassesDirs = files(providers.provider { debugUnitTests.map { it.testClassesDirs } })
        classpath = files(providers.provider { debugUnitTests.map { it.classpath } })
        prepareMediaAudioRobolectricDependencies?.let { robolectricTask ->
            dependsOn(robolectricTask)
            jvmArgumentProviders.add(
                RobolectricOfflineArgProvider(
                    robolectricTask.map { it.destinationDir },
                ),
            )
        }
        testLogging {
            events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
            exceptionFormat = TestExceptionFormat.FULL
            showExceptions = true
            showCauses = true
            showStackTraces = true
        }
    }
}
