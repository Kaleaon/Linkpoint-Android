import app.linkpoint.buildlogic.BenchmarkReportDirArgProvider
import app.linkpoint.buildlogic.RobolectricOfflineArgProvider
import app.linkpoint.buildlogic.createSharedRobolectricDependenciesConfiguration
import app.linkpoint.buildlogic.isImportBuild
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
    id("linkpoint.android-library")
    id("linkpoint.android-library-robolectric")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits alias(libs.plugins.kotlin.compose) and
    // alias(libs.plugins.kotlin.serialization) so audio, voice, and media subsystems
    // compile without Compose or serialization IR overhead.
}

val isImportBuild = isImportBuild(project)
val rootProjectDir = isolated.rootProject.projectDirectory
val hasCoreTestFixtures =
    !isImportBuild && rootProjectDir.dir("core/src/testFixtures").asFile.isDirectory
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
    implementation(project(":core"))
    implementation(project(":viewer-contracts"))
    implementation(project(":viewer-data"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.core.telecom)
    implementation(libs.androidx.lifecycle.common)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    // api: public LinkpointAudioProcessingFactory extends org.webrtc.AudioProcessingFactory,
    // so consumers (app androidTest) need the supertype on their compile classpath.
    api(libs.stream.webrtc.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.session)
    implementation(libs.media3.cast)
    implementation(libs.androidx.mediarouter)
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
    }
}

if (hasMediaAudioBenchmarkTestSources) {
    // Capture the Directory, not the Kotlin build-script instance, in this retained provider.
    val reportRootDir = rootProjectDir
    val mediaAudioBenchmarkReportDir =
        providers
            .gradleProperty("linkpoint.benchmark.reportDir")
            .map { reportRootDir.dir(it) }
            .orElse(layout.buildDirectory.dir("reports/benchmarks"))
    val sharedRobolectricDependencies =
        if (hasAnyMediaAudioUnitTestSources) {
            createSharedRobolectricDependenciesConfiguration(project)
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
        sharedRobolectricDependencies?.let { robolectricDeps ->
            jvmArgumentProviders.add(
                RobolectricOfflineArgProvider(robolectricDeps),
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
