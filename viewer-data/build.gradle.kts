import app.linkpoint.buildlogic.BenchmarkReportDirArgProvider
import app.linkpoint.buildlogic.RobolectricOfflineArgProvider
import app.linkpoint.buildlogic.configureAdaptiveMaxParallelForks
import app.linkpoint.buildlogic.resolveConfiguredMaxTestForks
import app.linkpoint.buildlogic.resolveConfiguredUnitTestTimeoutMinutes
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
    id("linkpoint.build-logic")
    id("linkpoint.lint-limiter")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits alias(libs.plugins.kotlin.compose) so persistence and cache code
    // compiles without Compose IR overhead.
    alias(libs.plugins.kotlin.serialization)
}

val hasLocalTestSuites =
    rootProject.layout.projectDirectory.dir("app/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("viewer-contracts/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("world/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("media-audio/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("core/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("mockgrid").asFile.isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites
val hasCoreTestFixtures =
    !isImportBuild && rootProject.layout.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasViewerDataTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory
val hasViewerDataBenchmarkTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/benchmarkTest/kotlin").asFile.isDirectory
val hasAnyViewerDataUnitTestSources = hasViewerDataTestSources || hasViewerDataBenchmarkTestSources

val viewerDataRobolectricSdk =
    if (hasViewerDataTestSources) {
        configurations.create("viewerDataRobolectricSdk") {
            isCanBeConsumed = false
            isCanBeResolved = true
        }
    } else {
        null
    }

val prepareViewerDataRobolectricDependencies =
    viewerDataRobolectricSdk?.let { sdkConfig ->
        tasks.register<Sync>("prepareViewerDataRobolectricDependencies") {
            from(sdkConfig)
            into(layout.buildDirectory.dir("robolectric-deps"))
        }
    }

android {
    namespace = "app.linkpoint.viewer.data"
    compileSdk = 37

    defaultConfig {
        minSdk = 29
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = false
        buildConfig = false
    }

    sourceSets {
        if (hasViewerDataBenchmarkTestSources) {
            getByName("test") {
                kotlin.directories.add("src/benchmarkTest/kotlin")
            }
        }
    }
    val viewerDataTestDefaultMaxForksCap = 2
    val configuredViewerDataTestMaxParallelForks =
        resolveConfiguredMaxTestForks(
            providers = providers,
            moduleProp = "linkpoint.viewerDataTestMaxParallelForks",
            globalProp = "linkpoint.maxTestForks",
        )
    val viewerDataUnitTestTimeoutMinutes = resolveConfiguredUnitTestTimeoutMinutes(providers, defaultMinutes = 10L)
    val viewerDataTestMaxHeapSize =
        providers
            .gradleProperty("linkpoint.viewerDataTestMaxHeapSize")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: providers
                .gradleProperty("linkpoint.appTestMaxHeapSize")
                .orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            ?: "1536m"

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.enabled = hasViewerDataTestSources
            test.exclude("**/*BenchmarkTest.class")
            test.maxHeapSize = viewerDataTestMaxHeapSize
            test.forkEvery = 300
            test.timeout.set(Duration.ofMinutes(viewerDataUnitTestTimeoutMinutes))
            configureAdaptiveMaxParallelForks(
                test,
                configuredViewerDataTestMaxParallelForks,
                viewerDataTestDefaultMaxForksCap,
            )
            test.jvmArgs(
                "-XX:MaxMetaspaceSize=1024m",
                "-XX:+UseG1GC",
                "-XX:SoftRefLRUPolicyMSPerMB=50",
            )
            prepareViewerDataRobolectricDependencies?.let { robolectricTask ->
                test.dependsOn(robolectricTask)
                test.jvmArgumentProviders.add(
                    RobolectricOfflineArgProvider(
                        robolectricTask.map { it.destinationDir },
                    ),
                )
            }
            test.testLogging {
                events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
                exceptionFormat = TestExceptionFormat.FULL
                showExceptions = true
                showCauses = true
                showStackTraces = true
            }
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        ignoreTestSources = true
        informational += "LintBaseline"
        informational += "ObsoleteLintCustomCheck"
        error += "LintBaselineFixed"
    }
}

if (isImportBuild) {
    tasks.matching { it.name.startsWith("lint") }.configureEach {
        enabled = false
    }
}

dependencies {
    api(project(":core"))
    api(project(":viewer-contracts"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.tracing)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.coil)
    implementation(libs.coil.network.okhttp)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.datasource.okhttp)
    if (hasAnyViewerDataUnitTestSources) {
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
    }
    if (hasViewerDataTestSources) {
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        "viewerDataRobolectricSdk"(libs.robolectric.android.all)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}

if (hasViewerDataBenchmarkTestSources) {
    val rootProjectDir = rootProject.layout.projectDirectory
    val viewerDataBenchmarkReportDir =
        providers
            .gradleProperty("linkpoint.benchmark.reportDir")
            .map { rootProjectDir.dir(it) }
            .orElse(layout.buildDirectory.dir("reports/benchmarks"))
    tasks.register<Test>("benchmarkTest") {
        group = "verification"
        description = "Runs opt-in wall-clock microbenchmark tests for :viewer-data in isolation."
        useJUnit()
        include("**/*BenchmarkTest.class")
        maxHeapSize = "2g"
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(10))
        outputs.upToDateWhen { false }
        jvmArgumentProviders.add(BenchmarkReportDirArgProvider(viewerDataBenchmarkReportDir))
        doFirst {
            val reportDirFile = viewerDataBenchmarkReportDir.get().asFile
            if (reportDirFile.isDirectory) {
                reportDirFile.listFiles { file -> file.isFile && file.name.endsWith(".json") }?.forEach { it.delete() }
            } else {
                reportDirFile.mkdirs()
            }
        }
        val debugUnitTests = tasks.withType<Test>().matching { it.name == "testDebugUnitTest" }
        testClassesDirs = files(providers.provider { debugUnitTests.map { it.testClassesDirs } })
        classpath = files(providers.provider { debugUnitTests.map { it.classpath } })
        prepareViewerDataRobolectricDependencies?.let { robolectricTask ->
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
