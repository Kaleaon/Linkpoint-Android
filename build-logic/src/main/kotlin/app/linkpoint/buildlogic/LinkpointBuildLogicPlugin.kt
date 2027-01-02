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
 * across modules (`maxParallelUsages` set via `-Plinkpoint.maxConcurrentLibraryLintModules=<N>`,
 * default `1`) so library lint workers share a dynamic pool without static slot skew while
 * staying within the 7.20 GiB container memory budget documented in `gradle.properties`.
 */
abstract class LibraryLintAnalysisLimiter : BuildService<BuildServiceParameters.None>

/**
 * Shared [BuildService] capping concurrent Kotlin compilation tasks across Android modules
 * (default `maxParallelUsages = 1`, overridable via `-Plinkpoint.maxConcurrentKotlinCompileModules=<N>`)
 * so library modules share a dynamic pool without static slot skew while staying within the
 * Kotlin daemon heap and 7.20 GiB container memory budget.
 */
abstract class KotlinCompileLimiter : BuildService<BuildServiceParameters.None>

/**
 * Shared [BuildService] serializing `:app` Kotlin compilation tasks against each other
 * (`maxParallelUsages = 1`) so `:app:compileDebugKotlin` and `:app:compileDebugUnitTestKotlin`
 * never overlap at any configured concurrency setting.
 */
abstract class AppExclusiveKotlinCompileLimiter : BuildService<BuildServiceParameters.None>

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
 * Applications/test modules serialize via `appLintAnalysisLimiter` (`maxParallelUsages = 1`).
 * Android library modules share one dynamic `libraryLintAnalysisLimiter` pool whose
 * `maxParallelUsages` equals `resolveConfiguredMaxConcurrentLibraryLintModules(providers)`.
 * Main `:app` lint also acquires `libraryLintAnalysisLimiter`, guaranteeing strict mutual
 * exclusion with library lint at the default local concurrency (`1`) while CI runs `:app`
 * lint and library lint in separate parallel jobs (`app-lint-*` / `lib-lint-*`).
 *
 * Gradle schedules all declared BuildService requirements before task execution;
 * no cross-project task access, blocking task actions, or failure-sensitive locks.
 */
class LintLimiterPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val registerLibraryLimiter = {
            val maxConcurrentLibraryLintModules =
                resolveConfiguredMaxConcurrentLibraryLintModules(target.providers)
            target.gradle.sharedServices.registerIfAbsent(
                LIBRARY_LINT_ANALYSIS_LIMITER_NAME,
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
                    APP_LINT_ANALYSIS_LIMITER_NAME,
                    LintAnalysisLimiter::class.java,
                ) { spec ->
                    spec.maxParallelUsages.set(1)
                }
            val libraryLimiter = if (target.path == ":app") {
                registerLibraryLimiter()
            } else {
                null
            }
            target.tasks
                .matching { isLintTaskName(it.name) }
                .configureEach { task ->
                    task.usesService(appLimiter)
                    if (libraryLimiter != null) {
                        task.usesService(libraryLimiter)
                    }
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
        const val APP_LINT_ANALYSIS_LIMITER_NAME = "appLintAnalysisLimiter"
        const val LIBRARY_LINT_ANALYSIS_LIMITER_NAME = "libraryLintAnalysisLimiter"

        fun isLintTaskName(name: String): Boolean = name.startsWith("lintAnalyze") ||
            name.startsWith("lintReport") ||
            name.startsWith("lintVitalAnalyze") ||
            name.startsWith("lintVitalReport")
    }
}

/**
 * Registers the shared dynamic `appKotlinCompileLimiter` pool (default `maxParallelUsages = 1`,
 * overridable via `-Plinkpoint.maxConcurrentKotlinCompileModules=<N>`) and attaches it to
 * all `compile*Kotlin` tasks in the target project.
 *
 * `:app` Kotlin compile tasks additionally acquire `appExclusiveKotlinCompileLimiter`
 * (`maxParallelUsages = 1`), guaranteeing `:app` Kotlin compile tasks never overlap with each
 * other at any concurrency setting and remain mutually exclusive with library Kotlin compile
 * tasks at the default local cap (`1`), while allowing up to `N` library modules to share the
 * dynamic pool without static slot skew in CI (`lib-compile-debug` / `app-compile-debug`).
 */
class KotlinCompileLimiterPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val maxConcurrentKotlinCompileModules =
            resolveConfiguredMaxConcurrentKotlinCompileModules(target.providers)
        val sharedServices = target.gradle.sharedServices
        val limiter =
            sharedServices.registerIfAbsent(
                APP_KOTLIN_COMPILE_LIMITER_NAME,
                KotlinCompileLimiter::class.java,
            ) { spec ->
                spec.maxParallelUsages.set(maxConcurrentKotlinCompileModules)
            }
        val appExclusiveLimiter =
            if (target.path == ":app") {
                sharedServices.registerIfAbsent(
                    APP_EXCLUSIVE_KOTLIN_COMPILE_LIMITER_NAME,
                    AppExclusiveKotlinCompileLimiter::class.java,
                ) { spec ->
                    spec.maxParallelUsages.set(1)
                }
            } else {
                null
            }
        target.tasks
            .matching { isKotlinCompileTaskName(it.name) }
            .configureEach { task ->
                task.usesService(limiter)
                if (appExclusiveLimiter != null) {
                    task.usesService(appExclusiveLimiter)
                }
            }
    }

    internal companion object {
        const val APP_KOTLIN_COMPILE_LIMITER_NAME = "appKotlinCompileLimiter"
        const val APP_EXCLUSIVE_KOTLIN_COMPILE_LIMITER_NAME = "appExclusiveKotlinCompileLimiter"

        fun isKotlinCompileTaskName(name: String): Boolean = name.startsWith("compile") && name.endsWith("Kotlin")
    }
}

/**
 * Registers the shared `appRobolectricTestLimiter` service (default `maxParallelUsages = 1`,
 * overridable via `-Plinkpoint.maxConcurrentTestModules=<N>`) and attaches it to Robolectric
 * [Test] tasks in the target project while excluding lightweight pure-JVM unit-test tasks
 * (`test*JvmUnitTest`).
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
            .matching { isRobolectricLimitedTestTaskName(it.name) }
            .configureEach { task ->
                task.usesService(limiter)
            }
    }

    internal companion object {
        fun isRobolectricLimitedTestTaskName(taskName: String): Boolean = !isPureJvmUnitTestTaskName(taskName)
    }
}
