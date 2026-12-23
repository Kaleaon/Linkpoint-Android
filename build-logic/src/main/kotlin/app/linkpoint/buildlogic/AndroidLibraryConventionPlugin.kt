package app.linkpoint.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidExtension
import java.time.Duration

/**
 * Shared Android library convention plugin for Linkpoint lightweight non-Compose Android library
 * modules.
 *
 * Applies `linkpoint.build-logic`, `linkpoint.lint-limiter`, and `com.android.library` (relying on
 * AGP 9 built-in Kotlin; intentionally omitting `linkpoint.kotlin-compile-limiter`,
 * `org.jetbrains.kotlin.android`, and `org.jetbrains.kotlin.plugin.compose` so lightweight library
 * modules compile concurrently with `:world` and `:app` without Compose IR overhead), and
 * configures common SDK, Java/Kotlin compiler, strict Android Lint, `import-build` gating,
 * Robolectric offline staging, and unit-test defaults.
 */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("linkpoint.build-logic")
        target.pluginManager.apply("linkpoint.lint-limiter")
        target.pluginManager.apply("com.android.library")

        val hasLocalTestSuites =
            target.rootProject.layout.projectDirectory
                .dir("app/src/test")
                .asFile
                .isDirectory ||
                target.rootProject.layout.projectDirectory
                    .dir("viewer-contracts/src/test")
                    .asFile
                    .isDirectory ||
                target.rootProject.layout.projectDirectory
                    .dir("world/src/test")
                    .asFile
                    .isDirectory ||
                target.rootProject.layout.projectDirectory
                    .dir("viewer-data/src/test")
                    .asFile
                    .isDirectory ||
                target.rootProject.layout.projectDirectory
                    .dir("media-audio/src/test")
                    .asFile
                    .isDirectory ||
                target.rootProject.layout.projectDirectory
                    .dir("core/src/test")
                    .asFile
                    .isDirectory ||
                target.rootProject.layout.projectDirectory
                    .dir("mockgrid")
                    .asFile
                    .isDirectory
        val isImportBuild =
            target.providers
                .gradleProperty("linkpoint.importBuild")
                .orNull
                ?.toBoolean() == true ||
                !hasLocalTestSuites
        val hasModuleTestSources =
            !isImportBuild &&
                target.layout.projectDirectory
                    .dir("src/test")
                    .asFile
                    .isDirectory

        val camelModuleName = toCamelCase(target.name)
        val pascalModuleName = camelModuleName.replaceFirstChar { it.uppercaseChar() }

        val robolectricSdkConfig =
            if (hasModuleTestSources) {
                target.configurations.create("${camelModuleName}RobolectricSdk") { config ->
                    config.isCanBeConsumed = false
                    config.isCanBeResolved = true
                }
            } else {
                null
            }

        val prepareRobolectricDependencies =
            robolectricSdkConfig?.let { sdkConfig ->
                target.tasks.register(
                    "prepare${pascalModuleName}RobolectricDependencies",
                    Sync::class.java,
                ) { sync ->
                    sync.from(sdkConfig)
                    sync.into(target.layout.buildDirectory.dir("robolectric-deps"))
                }
            }

        val defaultMaxForksCap = 2
        val configuredMaxParallelForks =
            resolveConfiguredMaxTestForks(
                providers = target.providers,
                moduleProp = "linkpoint.${camelModuleName}TestMaxParallelForks",
                globalProp = "linkpoint.maxTestForks",
            )
        val unitTestTimeoutMinutes =
            resolveConfiguredUnitTestTimeoutMinutes(
                providers = target.providers,
                defaultMinutes = 10L,
            )
        val testMaxHeapSize =
            target.providers
                .gradleProperty("linkpoint.${camelModuleName}TestMaxHeapSize")
                .orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: target.providers
                    .gradleProperty("linkpoint.appTestMaxHeapSize")
                    .orNull
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                ?: "1536m"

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
                unitTests.isIncludeAndroidResources = true
                unitTests.all { test ->
                    test.enabled = hasModuleTestSources
                    test.maxHeapSize = testMaxHeapSize
                    test.forkEvery = 300
                    test.timeout.set(Duration.ofMinutes(unitTestTimeoutMinutes))
                    configureAdaptiveMaxParallelForks(
                        test,
                        configuredMaxParallelForks,
                        defaultMaxForksCap,
                    )
                    test.jvmArgs(
                        "-XX:MaxMetaspaceSize=1024m",
                        "-XX:+UseG1GC",
                        "-XX:SoftRefLRUPolicyMSPerMB=50",
                    )
                    prepareRobolectricDependencies?.let { robolectricTask ->
                        test.dependsOn(robolectricTask)
                        test.jvmArgumentProviders.add(
                            RobolectricOfflineArgProvider(
                                robolectricTask.map { it.destinationDir },
                            ),
                        )
                    }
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
    }

    private companion object {
        fun toCamelCase(moduleName: String): String = moduleName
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
