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
 * One serial slot in the shared Android library Lint analysis/report pool.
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
 * Deterministic library-slot assignment. A slot is a Gradle BuildService with
 * maxParallelUsages=1, so two modules in different slots may still lint in parallel.
 * The pool has a finite upper bound to avoid unbounded registrations for malformed
 * or extreme configuration; this repository has far fewer than 32 library modules.
 */
internal object LibraryLintSlots {
    const val MAX_SLOTS = 32

    fun count(configuredMax: Int): Int = configuredMax.coerceIn(1, MAX_SLOTS)

    fun forProject(
        projectPath: String,
        configuredMax: Int,
    ): Int = Math.floorMod(projectPath.hashCode(), count(configuredMax))

    fun appSlots(): IntRange = 0 until MAX_SLOTS

    fun name(slot: Int): String = if (slot == 0) {
        "libraryLintAnalysisLimiter"
    } else {
        "libraryLintAnalysisLimiter-slot-$slot"
    }
}

/**
 * Applications/test modules serialize via appLintAnalysisLimiter. Each Android
 * library uses a deterministic serial slot, selected from the configured library
 * concurrency pool. Main :app lint also acquires every possible library slot, so
 * it cannot overlap any library task even when the configured cap exceeds one.
 *
 * Gradle schedules all declared BuildService requirements before task execution;
 * no cross-project task access, blocking task actions or failure-sensitive locks.
 */
class LintLimiterPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val registerLibrarySlot = { slot: Int ->
            target.gradle.sharedServices.registerIfAbsent(
                LibraryLintSlots.name(slot),
                LibraryLintAnalysisLimiter::class.java,
            ) { spec ->
                spec.maxParallelUsages.set(1)
            }
        }

        target.pluginManager.withPlugin("com.android.library") {
            val slot = LibraryLintSlots.forProject(
                target.path,
                resolveConfiguredMaxConcurrentLibraryLintModules(target.providers),
            )
            val libraryLimiter = registerLibrarySlot(slot)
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
            val libraryLimiters = if (target.path == ":app") {
                // Claim every possible slot, even if different project property
                // resolution or registration order would otherwise leave a gap.
                LibraryLintSlots.appSlots().map(registerLibrarySlot)
            } else {
                emptyList()
            }
            target.tasks
                .matching { isLintTaskName(it.name) }
                .configureEach { task ->
                    task.usesService(appLimiter)
                    libraryLimiters.forEach { limiter -> task.usesService(limiter) }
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
