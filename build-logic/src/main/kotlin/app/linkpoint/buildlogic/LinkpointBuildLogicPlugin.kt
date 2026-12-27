package app.linkpoint.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.tasks.testing.Test

/**
 * Shared [BuildService] serializing Android Lint analysis/report tasks for application
 * and test modules to stay within the container memory budget documented in `gradle.properties`.
 */
abstract class LintAnalysisLimiter : BuildService<BuildServiceParameters.None>

/**
 * Shared [BuildService] capping concurrent Android library Lint analysis/report tasks
 * (default `maxParallelUsages = 1`, overridable via `-Plinkpoint.maxConcurrentLibraryLintModules=<N>`).
 */
abstract class LibraryLintAnalysisLimiter : BuildService<BuildServiceParameters.None>

/**
 * Shared [BuildService] capping concurrent Kotlin compilation tasks across Android modules
 * (default `maxParallelUsages = 1`, overridable via `-Plinkpoint.maxConcurrentKotlinCompileModules=<N>`)
 * so parallel variant compilations do not exceed the Kotlin daemon heap budget.
 */
abstract class KotlinCompileLimiter : BuildService<BuildServiceParameters.None>

/**
 * Shared [BuildService] capping concurrent Android [Test] tasks (including Robolectric,
 * Roborazzi, and microbenchmark tasks) across modules so parallel worker JVMs do not
 * exceed the 7.20 GiB container memory budget documented in `gradle.properties`.
 */
abstract class RobolectricTestLimiter : BuildService<BuildServiceParameters.None>

/**
 * Lightweight marker plugin that puts compiled `build-logic` task classes and helpers
 * onto a module's buildscript classpath without altering task configuration.
 */
class LinkpointBuildLogicPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        // Intentionally empty: applying this plugin exposes compiled build-logic types
        // on a stable classloader independent of module build.gradle.kts edits.
    }
}

/**
 * Applies a two-tier Android Lint concurrency policy across modules:
 * - Application and test modules (`com.android.application`, `com.android.test`) use the
 *   single-slot `appLintAnalysisLimiter` (`maxParallelUsages = 1`).
 * - Android library modules (`com.android.library`) use `libraryLintAnalysisLimiter` whose
 *   `maxParallelUsages` reads `-Plinkpoint.maxConcurrentLibraryLintModules=<N>` (default `1`).
 * - `:app` lint tasks additionally acquire `libraryLintAnalysisLimiter` so `:app` lint does
 *   not overlap with library lint under the default single-slot limit without inspecting
 *   `rootProject.subprojects`.
 */
class LintLimiterPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val registerLibraryLimiter = {
            val maxConcurrentLibraryLintModules =
                resolveConfiguredMaxConcurrentLibraryLintModules(target.providers)
            target.gradle.sharedServices.registerIfAbsent(
                "libraryLintAnalysisLimiter",
                LibraryLintAnalysisLimiter::class.java,
            ) { spec ->
                spec.maxParallelUsages.set(maxConcurrentLibraryLintModules)
            }
        }

        target.pluginManager.withPlugin("com.android.library") {
            val libraryLimiter = registerLibraryLimiter()
            target.tasks
                .matching { isLintTaskName(it.name) }
                .configureEach { task ->
                    task.usesService(libraryLimiter)
                }
        }

        val configureAppOrTestLimiter: () -> Unit = {
            val appLimiter =
                target.gradle.sharedServices.registerIfAbsent(
                    "appLintAnalysisLimiter",
                    LintAnalysisLimiter::class.java,
                ) { spec ->
                    spec.maxParallelUsages.set(1)
                }
            val libraryLimiter =
                if (target.path == ":app") {
                    registerLibraryLimiter()
                } else {
                    null
                }
            target.tasks
                .matching { isLintTaskName(it.name) }
                .configureEach { task ->
                    task.usesService(appLimiter)
                    libraryLimiter?.let { task.usesService(it) }
                }
        }

        target.pluginManager.withPlugin("com.android.application") {
            configureAppOrTestLimiter()
        }
        target.pluginManager.withPlugin("com.android.test") {
            configureAppOrTestLimiter()
        }
    }

    internal companion object {
        fun isLintTaskName(name: String): Boolean = name.startsWith("lintAnalyze") ||
            name.startsWith("lintReport") ||
            name.startsWith("lintVitalAnalyze") ||
            name.startsWith("lintVitalReport")
    }
}

/**
 * Registers the shared `appKotlinCompileLimiter` service (default `maxParallelUsages = 1`,
 * overridable via `-Plinkpoint.maxConcurrentKotlinCompileModules=<N>`) and attaches it to
 * all `compile*Kotlin` tasks in the target project.
 */
class KotlinCompileLimiterPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val maxConcurrentKotlinCompileModules =
            resolveConfiguredMaxConcurrentKotlinCompileModules(target.providers)
        val limiter =
            target.gradle.sharedServices.registerIfAbsent(
                "appKotlinCompileLimiter",
                KotlinCompileLimiter::class.java,
            ) { spec ->
                spec.maxParallelUsages.set(maxConcurrentKotlinCompileModules)
            }
        target.tasks
            .matching { it.name.startsWith("compile") && it.name.endsWith("Kotlin") }
            .configureEach { task ->
                task.usesService(limiter)
            }
    }
}

/**
 * Registers the shared `appRobolectricTestLimiter` service (default `maxParallelUsages = 1`,
 * overridable via `-Plinkpoint.maxConcurrentTestModules=<N>`) and attaches it to all [Test]
 * tasks in the target project.
 */
class RobolectricTestLimiterPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val maxConcurrentTestModules = resolveConfiguredMaxConcurrentTestModules(target.providers)
        val limiter =
            target.gradle.sharedServices.registerIfAbsent(
                "appRobolectricTestLimiter",
                RobolectricTestLimiter::class.java,
            ) { spec ->
                spec.maxParallelUsages.set(maxConcurrentTestModules)
            }
        target.tasks
            .withType(Test::class.java)
            .configureEach { task ->
                task.usesService(limiter)
            }
    }
}
