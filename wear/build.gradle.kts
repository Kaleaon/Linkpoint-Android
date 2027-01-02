import app.linkpoint.buildlogic.DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY
import app.linkpoint.buildlogic.DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE
import app.linkpoint.buildlogic.DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS
import app.linkpoint.buildlogic.RobolectricOfflineArgProvider
import app.linkpoint.buildlogic.StampReleaseManifestTask
import app.linkpoint.buildlogic.configureAdaptiveMaxParallelForks
import app.linkpoint.buildlogic.configureTestWorkerIsolation
import app.linkpoint.buildlogic.configureUnitTestMethodTimeoutWatchdog
import app.linkpoint.buildlogic.createSharedRobolectricDependenciesConfiguration
import app.linkpoint.buildlogic.isImportBuild
import app.linkpoint.buildlogic.resolveConfiguredMaxTestForks
import app.linkpoint.buildlogic.resolveConfiguredTestForkEvery
import app.linkpoint.buildlogic.resolveConfiguredUnitTestMethodTimeoutSeconds
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
    id("linkpoint.build-logic")
    id("linkpoint.android-signing")
    id("linkpoint.lint-limiter")
    id("linkpoint.robolectric-test-limiter")
    id("linkpoint.verification-dependencies")
    id("linkpoint.git-hooks")
    id("linkpoint.spotless")
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val isImportBuild = isImportBuild(project)
if (!isImportBuild) {
    apply(plugin = libs.plugins.roborazzi.get().pluginId)
    extensions.configure<io.github.takahirom.roborazzi.RoborazziExtension> {
        outputDir.set(layout.projectDirectory.dir("src/test/snapshots"))
    }
}

val hasWearUnitTestSources = layout.projectDirectory.dir("src/test").asFile.isDirectory
val hasCoreTestFixtures =
    isolated.rootProject.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasComposeTestSupport =
    !isImportBuild && isolated.rootProject.projectDirectory.file("compose-test-support/build.gradle.kts").asFile.isFile

val sharedRobolectricDependencies =
    if (hasWearUnitTestSources) {
        createSharedRobolectricDependenciesConfiguration(project)
    } else {
        null
    }

android {
    namespace = "app.linkpoint.wear"
    compileSdk = 37

    defaultConfig {
        // Must match :app's applicationId so the Wearable Data Layer pairs phone & watch.
        applicationId = "app.linkpoint.viewer"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "2.0.0"
    }

    signingConfigs {
        linkpointSigning.debug?.let { debugSigning ->
            getByName("debug") {
                storeFile = debugSigning.storeFile
                storePassword = debugSigning.storePassword
                keyAlias = debugSigning.keyAlias
                keyPassword = debugSigning.keyPassword
            }
        }
        linkpointSigning.release?.let { releaseSigning ->
            create("release") {
                storeFile = releaseSigning.storeFile
                storePassword = releaseSigning.storePassword
                keyAlias = releaseSigning.keyAlias
                keyPassword = releaseSigning.keyPassword
            }
        }
    }

    buildTypes {
        debug {
            isPseudoLocalesEnabled = true
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            // Respect repository no-R8 build policy (Dec 15, 2026 directive).
            isMinifyEnabled = false
            isShrinkResources = false
            ndk {
                // Release APKs intentionally ship ARM ABIs only; ChromeOS runs ARM
                // binaries via binary translation.
                //noinspection ChromeOsAbiSupport
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
            if (linkpointSigning.hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        generateLocaleConfig = true
    }

    bundle {
        language {
            // Keep all Tier-1 language resources packaged so phone-synced per-app locales work
            // offline without Play Core dynamic language splits.
            enableSplit = false
        }
    }

    packaging {
        dex {
            // Compress unminified classes*.dex inside the APK while keeping
            // isMinifyEnabled = false per the repository no-R8 policy.
            useLegacyPackaging = true
        }
        resources {
            excludes +=
                setOf(
                    "/META-INF/{AL2.0,LGPL2.1}",
                    "META-INF/LICENSE*",
                    "META-INF/NOTICE*",
                    "META-INF/DEPENDENCIES",
                    "META-INF/*.txt",
                    "DebugProbesKt.bin",
                )
        }
    }

    // Keep Robolectric unit test workers inside an 8 GB container memory budget
    // alongside the Gradle and Kotlin daemons. Default to 1 worker fork on
    // memory-constrained hosts (<= 10 GiB, evaluated at execution time so host
    // CPU/RAM values are not baked into the configuration cache), cap larger
    // hosts at defaultCap (2), and allow explicit override via
    // -Plinkpoint.wearTestMaxParallelForks=<N> or -Plinkpoint.maxTestForks=<N>.
    val wearTestDefaultMaxForksCap = 2
    val configuredWearTestMaxParallelForks =
        resolveConfiguredMaxTestForks(
            providers = providers,
            moduleProp = "linkpoint.wearTestMaxParallelForks",
            globalProp = "linkpoint.maxTestForks",
        )
    val wearTestMaxHeapSize =
        providers
            .gradleProperty("linkpoint.wearTestMaxHeapSize")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "1536m"

    val configuredWearTestForkEvery =
        resolveConfiguredTestForkEvery(
            providers = providers,
            moduleProp = "linkpoint.wearTestForkEvery",
            defaultForkEvery = DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY,
        )
    val wearUnitTestMethodTimeoutSeconds =
        resolveConfiguredUnitTestMethodTimeoutSeconds(
            providers = providers,
            defaultSeconds = DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
        )

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.enabled = hasWearUnitTestSources
            test.maxHeapSize = wearTestMaxHeapSize
            test.timeout.set(Duration.ofMinutes(5))
            configureUnitTestMethodTimeoutWatchdog(
                test = test,
                thresholdSeconds = wearUnitTestMethodTimeoutSeconds,
            )
            configureAdaptiveMaxParallelForks(test, configuredWearTestMaxParallelForks, wearTestDefaultMaxForksCap)
            configureTestWorkerIsolation(
                test = test,
                forkEvery = configuredWearTestForkEvery,
                maxMetaspaceSize = DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE,
            )
            sharedRobolectricDependencies?.let { robolectricDeps ->
                test.jvmArgumentProviders.add(
                    RobolectricOfflineArgProvider(robolectricDeps),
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

val explicitWearVersionCode =
    providers
        .environmentVariable("LINKPOINT_WEAR_VERSION_CODE")
        .filter { it.isNotBlank() }
        .orElse(providers.gradleProperty("linkpointWearVersionCode").filter { it.isNotBlank() })
        .map(StampReleaseManifestTask::parseExplicitWearVersionCode)
val derivedWearVersionCode =
    providers
        .environmentVariable("LINKPOINT_VERSION_CODE")
        .filter { it.isNotBlank() }
        .orElse(providers.gradleProperty("linkpointVersionCode").filter { it.isNotBlank() })
        .map(StampReleaseManifestTask::deriveWearVersionCode)
val releaseVersionCode =
    explicitWearVersionCode
        .orElse(derivedWearVersionCode)
        .orElse(1)
val releaseVersionName =
    providers
        .environmentVariable("LINKPOINT_VERSION_NAME")
        .orElse(providers.gradleProperty("linkpointVersionName"))
        .orElse("2.0.0")

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val taskName = "stamp${variant.name.replaceFirstChar { it.uppercaseChar() }}ManifestVersion"
        val stampTask =
            tasks.register<StampReleaseManifestTask>(taskName) {
                versionCode.set(releaseVersionCode)
                versionName.set(releaseVersionName)
            }
        variant.artifacts
            .use(stampTask)
            .wiredWithFiles(
                StampReleaseManifestTask::mergedManifest,
                StampReleaseManifestTask::updatedManifest,
            ).toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
    }
}

dependencies {
    // Lightweight shared Wear Data Layer contract and PresenceStatus only (no :core, Filament, WebRTC, or native libs).
    implementation(project(":wear-contract"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.play.services.wearable)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.navigation)
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.protolayout.material3)
    implementation(libs.wear.protolayout.expression)
    implementation(libs.wear.complications.data.source.ktx)

    if (hasWearUnitTestSources) {
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        if (hasComposeTestSupport) {
            testImplementation(project(":compose-test-support"))
        }
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
        testImplementation(platform(libs.compose.bom))
        testImplementation(libs.robolectric)
        testImplementation(libs.roborazzi)
        testImplementation(libs.roborazzi.compose)
        testImplementation(libs.roborazzi.junit.rule)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        testImplementation(libs.compose.ui.test.junit4)
        debugImplementation(platform(libs.compose.bom))
        debugImplementation(libs.compose.ui.test.manifest)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(
        isolated.rootProject.projectDirectory.file("config/compose-stability/core.conf"),
    )
    if (providers.gradleProperty("linkpoint.composeMetrics").orNull?.toBoolean() == true) {
        val composeCompilerOut = layout.buildDirectory.dir("compose_compiler")
        reportsDestination.set(composeCompilerOut)
        metricsDestination.set(composeCompilerOut)
    }
}
