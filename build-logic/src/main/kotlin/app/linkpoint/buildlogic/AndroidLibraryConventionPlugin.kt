package app.linkpoint.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidExtension
import java.time.Duration

/**
 * Shared Android library convention plugin for Linkpoint lightweight non-Compose Android library
 * modules.
 *
 * Applies `linkpoint.build-logic`, `linkpoint.lint-limiter`, `linkpoint.kotlin-compile-limiter`,
 * `linkpoint.verification-dependencies`, `linkpoint.git-hooks`, `linkpoint.spotless`, and
 * `com.android.library` (relying on AGP 9 built-in Kotlin; intentionally omitting
 * `linkpoint.robolectric-test-limiter`, `org.jetbrains.kotlin.android`, and
 * `org.jetbrains.kotlin.plugin.compose` so lightweight library modules execute pure-JVM unit tests
 * concurrently without Compose IR or Robolectric overhead while still participating in the shared
 * Kotlin compile concurrency budget), and configures common SDK, Java/Kotlin compiler, strict
 * Android Lint, `import-build` gating, and pure-JVM unit-test defaults.
 *
 * Modules whose unit tests require Robolectric should opt in by also applying
 * `linkpoint.android-library-robolectric` ([AndroidLibraryRobolectricConventionPlugin]).
 */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("linkpoint.build-logic")
        target.pluginManager.apply("linkpoint.lint-limiter")
        target.pluginManager.apply("linkpoint.kotlin-compile-limiter")
        target.pluginManager.apply("linkpoint.verification-dependencies")
        target.pluginManager.apply("linkpoint.git-hooks")
        target.pluginManager.apply("linkpoint.spotless")
        target.pluginManager.apply("com.android.library")

        val libs =
            target.extensions
                .getByType(VersionCatalogsExtension::class.java)
                .named("libs")
        val activityComposeVersion = libs.findVersion("activityCompose").get().requiredVersion
        val lifecycleVersion = libs.findVersion("lifecycle").get().requiredVersion

        // Align transitive AndroidX artifacts pulled by compose-bom / fragment / core / lifecycle
        // to the exact versions already verified in gradle/verification-metadata.xml.
        target.configurations.configureEach { configuration ->
            configuration.resolutionStrategy.eachDependency { details ->
                when ("${details.requested.group}:${details.requested.name}") {
                    "androidx.activity:activity",
                    "androidx.activity:activity-compose",
                    "androidx.activity:activity-ktx",
                    -> details.useVersion(activityComposeVersion)

                    "androidx.core:core-ktx" -> details.useVersion("1.18.0")

                    "androidx.emoji2:emoji2-views-helper" -> details.useVersion("1.4.0")

                    "androidx.lifecycle:lifecycle-service",
                    "androidx.lifecycle:lifecycle-viewmodel",
                    -> details.useVersion(lifecycleVersion)
                }
            }
        }

        val isImportBuild = isImportBuild(target)
        val hasModuleTestSources =
            !isImportBuild &&
                target.layout.projectDirectory
                    .dir("src/test")
                    .asFile
                    .isDirectory

        val camelModuleName = toCamelCase(target.name)

        val defaultMaxForksCap = 2
        val configuredMaxParallelForks =
            resolveConfiguredMaxTestForks(
                providers = target.providers,
                moduleProp = "linkpoint.${camelModuleName}TestMaxParallelForks",
                globalProp = "linkpoint.maxTestForks",
            )
        val configuredTestForkEvery =
            resolveConfiguredTestForkEvery(
                providers = target.providers,
                moduleProp = "linkpoint.${camelModuleName}TestForkEvery",
                defaultForkEvery = DEFAULT_JVM_UNIT_TEST_FORK_EVERY,
            )
        val unitTestTimeoutMinutes =
            resolveConfiguredUnitTestTimeoutMinutes(
                providers = target.providers,
                defaultMinutes = 10L,
            )
        val unitTestMethodTimeoutSeconds =
            resolveConfiguredUnitTestMethodTimeoutSeconds(
                providers = target.providers,
                defaultSeconds = DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
            )
        val testMaxHeapSize =
            target.providers
                .gradleProperty("linkpoint.${camelModuleName}TestMaxHeapSize")
                .orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "512m"

        target.extensions.configure(LibraryExtension::class.java) { android ->
            android.compileSdk = 37

            android.defaultConfig {
                minSdk = 29
            }

            android.compileOptions {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }

            android.buildFeatures {
                compose = false
                buildConfig = false
            }

            android.testOptions {
                unitTests.isReturnDefaultValues = true
                unitTests.isIncludeAndroidResources = false
                unitTests.all { test ->
                    test.enabled = hasModuleTestSources
                    test.maxHeapSize = testMaxHeapSize
                    test.timeout.set(Duration.ofMinutes(unitTestTimeoutMinutes))
                    configureUnitTestMethodTimeoutWatchdog(
                        test = test,
                        thresholdSeconds = unitTestMethodTimeoutSeconds,
                    )
                    configureAdaptiveMaxParallelForks(
                        test,
                        configuredMaxParallelForks,
                        defaultMaxForksCap,
                    )
                    configureTestWorkerIsolation(
                        test = test,
                        forkEvery = configuredTestForkEvery,
                        maxMetaspaceSize = DEFAULT_JVM_UNIT_TEST_MAX_METASPACE_SIZE,
                    )
                    test.testLogging { logging ->
                        logging.events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
                        logging.exceptionFormat = TestExceptionFormat.FULL
                        logging.showExceptions = true
                        logging.showCauses = true
                        logging.showStackTraces = true
                    }
                }
            }

            android.lint {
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
            target.tasks.matching { it.name.startsWith("lint") }.configureEach { task ->
                task.enabled = false
            }
        }

        target.extensions.configure(KotlinAndroidExtension::class.java) { kotlin ->
            kotlin.compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
            kotlin.compilerOptions.allWarningsAsErrors.set(true)
            kotlin.compilerOptions.freeCompilerArgs.add("-Xreturn-value-checker=check")
        }

        FeatureModuleBoundaryGuard.install(target)
        UiAndFeatureCoreApiGuard.install(target)
    }

    internal companion object {
        internal fun toCamelCase(moduleName: String): String = moduleName
            .split('-', '_')
            .filter { it.isNotEmpty() }
            .mapIndexed { index, part ->
                if (index == 0) {
                    part.replaceFirstChar { it.lowercaseChar() }
                } else {
                    part.replaceFirstChar { it.uppercaseChar() }
                }
            }.joinToString("")
    }
}
