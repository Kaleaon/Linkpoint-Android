package app.linkpoint.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.tasks.testing.Test

/**
 * Shared [BuildService] serializing Android Lint analysis/report tasks across modules
 * to stay within the container memory budget documented in `gradle.properties`.
 */
abstract class LintAnalysisLimiter : BuildService<BuildServiceParameters.None>

/**
 * Shared [BuildService] serializing Kotlin compilation tasks across Android modules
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
 * Registers the shared `appLintAnalysisLimiter` service (maxParallelUsages = 1)
 * and attaches it to all `lintAnalyze*` and `lintReport*` tasks in the target project.
 */
class LintLimiterPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val limiter =
            target.gradle.sharedServices.registerIfAbsent(
                "appLintAnalysisLimiter",
                LintAnalysisLimiter::class.java,
            ) { spec ->
                spec.maxParallelUsages.set(1)
            }
        target.tasks
            .matching { it.name.startsWith("lintAnalyze") || it.name.startsWith("lintReport") }
            .configureEach { task ->
                task.usesService(limiter)
            }
    }
}

/**
 * Registers the shared `appKotlinCompileLimiter` service (maxParallelUsages = 1)
 * and attaches it to all `compile*Kotlin` tasks in the target project.
 */
class KotlinCompileLimiterPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val limiter =
            target.gradle.sharedServices.registerIfAbsent(
                "appKotlinCompileLimiter",
                KotlinCompileLimiter::class.java,
            ) { spec ->
                spec.maxParallelUsages.set(1)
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
