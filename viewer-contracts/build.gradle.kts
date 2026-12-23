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
    // Intentionally omits linkpoint.kotlin-compile-limiter and kotlin.compose so this
    // lightweight contract module compiles rapidly and without Compose IR overhead.
    alias(libs.plugins.kotlin.serialization)
}

val hasLocalTestSuites =
    rootProject.layout.projectDirectory.dir("app/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("world/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("viewer-data/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("media-audio/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("core/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("mockgrid").asFile.isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites
val hasCoreTestFixtures =
    !isImportBuild && rootProject.layout.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasViewerContractsTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory

val viewerContractsRobolectricSdk =
    if (hasViewerContractsTestSources) {
        configurations.create("viewerContractsRobolectricSdk") {
            isCanBeConsumed = false
            isCanBeResolved = true
        }
    } else {
        null
    }

val prepareViewerContractsRobolectricDependencies =
    viewerContractsRobolectricSdk?.let { sdkConfig ->
        tasks.register<Sync>("prepareViewerContractsRobolectricDependencies") {
            from(sdkConfig)
            into(layout.buildDirectory.dir("robolectric-deps"))
        }
    }

android {
    namespace = "app.linkpoint.viewer.contracts"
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

    val viewerContractsTestDefaultMaxForksCap = 2
    val configuredViewerContractsTestMaxParallelForks =
        resolveConfiguredMaxTestForks(
            providers = providers,
            moduleProp = "linkpoint.viewerContractsTestMaxParallelForks",
            globalProp = "linkpoint.maxTestForks",
        )
    val viewerContractsUnitTestTimeoutMinutes = resolveConfiguredUnitTestTimeoutMinutes(providers, defaultMinutes = 10L)
    val viewerContractsTestMaxHeapSize =
        providers
            .gradleProperty("linkpoint.viewerContractsTestMaxHeapSize")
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
            test.enabled = hasViewerContractsTestSources
            test.maxHeapSize = viewerContractsTestMaxHeapSize
            test.forkEvery = 300
            test.timeout.set(Duration.ofMinutes(viewerContractsUnitTestTimeoutMinutes))
            configureAdaptiveMaxParallelForks(
                test,
                configuredViewerContractsTestMaxParallelForks,
                viewerContractsTestDefaultMaxForksCap,
            )
            test.jvmArgs(
                "-XX:MaxMetaspaceSize=1024m",
                "-XX:+UseG1GC",
                "-XX:SoftRefLRUPolicyMSPerMB=50",
            )
            prepareViewerContractsRobolectricDependencies?.let { robolectricTask ->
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
    implementation(libs.androidx.core)
    implementation(libs.kotlinx.serialization.json)
    if (hasViewerContractsTestSources) {
        testImplementation(libs.junit)
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        testImplementation(libs.robolectric)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        "viewerContractsRobolectricSdk"(libs.robolectric.android.all)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}
