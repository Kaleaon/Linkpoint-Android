package app.linkpoint.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency

/**
 * Enforces the flat feature-module dependency boundary: no `:feature-*` subproject may declare a
 * Gradle `project(":feature-*")` dependency on another feature module.
 *
 * Uses [ProjectDependency.getPath] only so the check remains compatible with Gradle Configuration
 * Cache and Isolated Projects.
 */
internal object FeatureModuleBoundaryGuard {
    private const val FEATURE_MODULE_PREFIX = ":feature-"

    fun isFeatureModulePath(projectPath: String): Boolean = projectPath.startsWith(FEATURE_MODULE_PREFIX) && projectPath.length > FEATURE_MODULE_PREFIX.length

    fun violationMessageOrNull(
        projectPath: String,
        configurationName: String,
        dependencyPath: String,
    ): String? {
        if (!isFeatureModulePath(projectPath)) return null
        if (!isFeatureModulePath(dependencyPath)) return null
        if (projectPath == dependencyPath) return null
        return "Forbidden cross-feature Gradle dependency: $projectPath ($configurationName) " +
            "cannot depend on $dependencyPath. Relocate shared contracts/UI into " +
            ":viewer-contracts, :viewer-ui-state, :viewer-ui-components, or :viewer-host-ui, " +
            "or wire cross-feature modals through a Feature*HostBridge installed by :app."
    }

    fun install(target: Project) {
        val projectPath = target.path
        if (!isFeatureModulePath(projectPath)) return
        target.configurations.configureEach { configuration ->
            val configurationName = configuration.name
            configuration.dependencies.withType(ProjectDependency::class.java).configureEach { dependency ->
                val violation =
                    violationMessageOrNull(
                        projectPath = projectPath,
                        configurationName = configurationName,
                        dependencyPath = dependency.path,
                    )
                if (violation != null) {
                    throw GradleException(violation)
                }
            }
        }
    }
}
