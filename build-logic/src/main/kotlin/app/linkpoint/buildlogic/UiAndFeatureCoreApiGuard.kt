package app.linkpoint.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency

/**
 * Prevents UI (`:viewer-theme`, `:viewer-ui-state`, `:viewer-ui-components`, `:viewer-host-ui`)
 * and feature (`:feature-*`) modules from exporting `:core` (directly or transitively via
 * `:viewer-contracts`) on their public `api` compile ABI.
 *
 * Uses [ProjectDependency.getPath] only so the check remains compatible with Gradle Configuration
 * Cache and Isolated Projects.
 */
internal object UiAndFeatureCoreApiGuard {
    private val GUARDED_UI_MODULES: Set<String> =
        setOf(
            ":viewer-theme",
            ":viewer-ui-state",
            ":viewer-ui-components",
            ":viewer-host-ui",
        )

    private val FORBIDDEN_CORE_API_EXPORTS: Set<String> =
        setOf(
            ":core",
            ":viewer-contracts",
        )

    fun isGuardedModulePath(projectPath: String): Boolean = projectPath in GUARDED_UI_MODULES || FeatureModuleBoundaryGuard.isFeatureModulePath(projectPath)

    fun isProductionApiConfiguration(configurationName: String): Boolean = configurationName == "api" ||
        (configurationName.endsWith("Api") && !configurationName.startsWith("test"))

    fun violationMessageOrNull(
        projectPath: String,
        configurationName: String,
        dependencyPath: String,
    ): String? {
        if (!isGuardedModulePath(projectPath)) return null
        if (!isProductionApiConfiguration(configurationName)) return null
        if (dependencyPath !in FORBIDDEN_CORE_API_EXPORTS) return null
        return "Forbidden transitive :core ABI export: $projectPath ($configurationName) " +
            "cannot export $dependencyPath via api(). Use implementation(project(\"$dependencyPath\")) " +
            "so :core does not leak onto downstream compile classpaths."
    }

    fun install(target: Project) {
        val projectPath = target.path
        if (!isGuardedModulePath(projectPath)) return
        target.configurations.configureEach { configuration ->
            val configurationName = configuration.name
            if (!isProductionApiConfiguration(configurationName)) return@configureEach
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
