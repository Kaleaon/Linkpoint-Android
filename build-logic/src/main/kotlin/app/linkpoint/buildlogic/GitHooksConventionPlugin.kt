package app.linkpoint.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project

const val GIT_HOOKS_INSTALLED_CONFIGURATION_NAME = "gitHooksInstalledElements"
private const val GIT_HOOKS_CONSUMER_CONFIGURATION_NAME = "gitHooksInstalled"

/**
 * Isolated convention plugin (`linkpoint.git-hooks`) that wires local `:installGitHooks`
 * execution into subproject `preBuild` (Android) or `compileKotlin` (Kotlin JVM) tasks
 * via a consumable root configuration instead of root-to-subproject `findProject` traversal.
 */
class GitHooksConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val isImportBuild = isImportBuild(target)
        val hasGitHooksDir =
            target.isolated.rootProject.projectDirectory
                .dir(".githooks")
                .asFile
                .isDirectory
        if (isImportBuild || !hasGitHooksDir) {
            return
        }

        val gitHooksConfiguration =
            target.configurations.findByName(GIT_HOOKS_CONSUMER_CONFIGURATION_NAME)
                ?: target.configurations
                    .create(GIT_HOOKS_CONSUMER_CONFIGURATION_NAME) { config ->
                        config.isCanBeConsumed = false
                        config.isCanBeResolved = true
                    }.also { config ->
                        val _ =
                            target.dependencies.add(
                                config.name,
                                target.dependencies.project(
                                    mapOf(
                                        "path" to ":",
                                        "configuration" to GIT_HOOKS_INSTALLED_CONFIGURATION_NAME,
                                    ),
                                ),
                            )
                    }

        val wireTaskDependency: (String) -> Unit = { taskName ->
            target.tasks.matching { it.name == taskName }.configureEach { task ->
                val _ = task.dependsOn(gitHooksConfiguration)
            }
        }

        target.pluginManager.withPlugin("com.android.application") {
            wireTaskDependency("preBuild")
        }
        target.pluginManager.withPlugin("com.android.library") {
            wireTaskDependency("preBuild")
        }
        target.pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
            wireTaskDependency("compileKotlin")
        }
    }
}
