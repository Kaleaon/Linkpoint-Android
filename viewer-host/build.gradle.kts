import app.linkpoint.buildlogic.DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY
import app.linkpoint.buildlogic.DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE
import app.linkpoint.buildlogic.RobolectricOfflineArgProvider
import app.linkpoint.buildlogic.configureAdaptiveMaxParallelForks
import app.linkpoint.buildlogic.configureTestWorkerIsolation
import app.linkpoint.buildlogic.resolveConfiguredMaxTestForks
import app.linkpoint.buildlogic.resolveConfiguredTestForkEvery
import app.linkpoint.buildlogic.resolveConfiguredUnitTestTimeoutMinutes
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
    id("linkpoint.build-logic")
    id("linkpoint.lint-limiter")
    id("linkpoint.kotlin-compile-limiter")
    id("linkpoint.robolectric-test-limiter")
    alias(libs.plugins.android.library)
    // AGP 9 has built-in Kotlin support; do NOT apply org.jetbrains.kotlin.android.
    // Intentionally omits alias(libs.plugins.kotlin.compose) so ViewerHost and non-Compose
    // runtime services compile without Compose IR overhead.
    alias(libs.plugins.kotlin.serialization)
}

val hasLocalTestSuites =
    rootProject.layout.projectDirectory.dir("app/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("viewer-contracts/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("world/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("viewer-data/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("media-audio/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("core/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("mockgrid").asFile.isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites
val hasCoreTestFixtures =
    !isImportBuild && rootProject.layout.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasWorldTestFixtures =
    !isImportBuild && rootProject.layout.projectDirectory.dir("world/src/testFixtures").asFile.isDirectory
val hasViewerHostTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory

val viewerHostRobolectricSdk =
    if (hasViewerHostTestSources) {
        configurations.create("viewerHostRobolectricSdk") {
            isCanBeConsumed = false
            isCanBeResolved = true
        }
    } else {
        null
    }

val prepareViewerHostRobolectricDependencies =
    viewerHostRobolectricSdk?.let { sdkConfig ->
        tasks.register<Sync>("prepareViewerHostRobolectricDependencies") {
            from(sdkConfig)
            into(layout.buildDirectory.dir("robolectric-deps"))
        }
    }

android {
    namespace = "app.linkpoint.viewer.host"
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

    val viewerHostTestDefaultMaxForksCap = 2
    val configuredViewerHostTestMaxParallelForks =
        resolveConfiguredMaxTestForks(
            providers = providers,
            moduleProp = "linkpoint.viewerHostTestMaxParallelForks",
            globalProp = "linkpoint.maxTestForks",
        )
    val viewerHostUnitTestTimeoutMinutes = resolveConfiguredUnitTestTimeoutMinutes(providers, defaultMinutes = 10L)
    val viewerHostTestMaxHeapSize =
        providers
            .gradleProperty("linkpoint.viewerHostTestMaxHeapSize")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: providers
                .gradleProperty("linkpoint.appTestMaxHeapSize")
                .orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            ?: "1536m"

    val configuredViewerHostTestForkEvery =
        resolveConfiguredTestForkEvery(
            providers = providers,
            moduleProp = "linkpoint.viewerHostTestForkEvery",
            defaultForkEvery = DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY,
        )

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.enabled = hasViewerHostTestSources
            test.maxHeapSize = viewerHostTestMaxHeapSize
            test.timeout.set(Duration.ofMinutes(viewerHostUnitTestTimeoutMinutes))
            configureAdaptiveMaxParallelForks(
                test,
                configuredViewerHostTestMaxParallelForks,
                viewerHostTestDefaultMaxForksCap,
            )
            configureTestWorkerIsolation(
                test = test,
                forkEvery = configuredViewerHostTestForkEvery,
                maxMetaspaceSize = DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE,
            )
            prepareViewerHostRobolectricDependencies?.let { robolectricTask ->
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

// Align transitive AndroidX artifacts pulled by fragment/core/lifecycle to the
// exact versions already verified in gradle/verification-metadata.xml (which
// :app resolves via compose-bom / activity-compose).
configurations.configureEach {
    resolutionStrategy.eachDependency {
        when ("${requested.group}:${requested.name}") {
            "androidx.activity:activity",
            "androidx.activity:activity-ktx",
            -> useVersion(libs.versions.activityCompose.get())

            "androidx.core:core-ktx" -> useVersion("1.18.0")

            "androidx.emoji2:emoji2-views-helper" -> useVersion("1.4.0")

            "androidx.lifecycle:lifecycle-viewmodel" -> useVersion(libs.versions.lifecycle.get())
        }
    }
}

dependencies {
    api(project(":core"))
    api(project(":world"))
    api(project(":viewer-data"))
    api(project(":media-audio"))
    implementation(libs.androidx.core)
    implementation(libs.androidx.tracing)
    implementation(libs.androidx.appsearch)
    implementation(libs.androidx.appsearch.platform.storage)
    implementation(libs.androidx.appsearch.local.storage)
    annotationProcessor(libs.androidx.appsearch.compiler)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.window)
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.session)
    implementation(libs.coil)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.mlkit.language.id)
    implementation(libs.mlkit.translate)
    implementation(libs.mlkit.smart.reply)
    implementation(libs.mlkit.genai.summarization)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)
    implementation(libs.play.services.wearable)
    if (hasViewerHostTestSources) {
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        if (hasWorldTestFixtures) {
            testImplementation(testFixtures(project(":world")))
        }
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        "viewerHostRobolectricSdk"(libs.robolectric.android.all)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}
