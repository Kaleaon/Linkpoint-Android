package app.linkpoint.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension

/**
 * Shared Android library convention plugin for Linkpoint Compose-enabled UI component and feature
 * library modules.
 *
 * Reuses [AndroidLibraryConventionPlugin] (`linkpoint.android-library`) for SDK, Java/Kotlin
 * compiler warnings-as-errors, strict Android Lint, `linkpoint.lint-limiter`, Spotless,
 * `import-build`, and pure-JVM unit-test defaults, then enables Compose compilation serialized by
 * `linkpoint.kotlin-compile-limiter` and wires only the per-module Compose stability configuration
 * files under `config/compose-stability/` matching the module's upstream `api`/`implementation`
 * project dependencies.
 *
 * Modules whose unit tests require Robolectric should opt in by also applying
 * `linkpoint.android-library-robolectric` ([AndroidLibraryRobolectricConventionPlugin]).
 */
class AndroidComposeLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("linkpoint.android-library")
        target.pluginManager.apply("linkpoint.kotlin-compile-limiter")
        target.pluginManager.apply("org.jetbrains.kotlin.plugin.compose")

        target.extensions.configure(LibraryExtension::class.java) { android ->
            android.buildFeatures {
                compose = true
            }
        }

        val stabilityConfigDir =
            target.isolated.rootProject.projectDirectory.dir("config/compose-stability")
        val registeredStabilityFiles = linkedSetOf<String>()

        target.extensions.configure(ComposeCompilerGradlePluginExtension::class.java) { composeCompiler ->
            target.configurations
                .matching { cfg -> cfg.name == "api" || cfg.name == "implementation" }
                .configureEach { cfg ->
                    cfg.dependencies
                        .withType(ProjectDependency::class.java)
                        .configureEach { dep ->
                            val configFiles = UPSTREAM_STABILITY_CONFIGS[dep.path].orEmpty()
                            for (fileName in configFiles) {
                                if (registeredStabilityFiles.add(fileName)) {
                                    composeCompiler.stabilityConfigurationFiles.add(
                                        stabilityConfigDir.file(fileName),
                                    )
                                }
                            }
                        }
                }
            if (target.providers.gradleProperty("linkpoint.composeMetrics").orNull?.toBoolean() == true) {
                val composeCompilerOut = target.layout.buildDirectory.dir("compose_compiler")
                composeCompiler.reportsDestination.set(composeCompilerOut)
                composeCompiler.metricsDestination.set(composeCompilerOut)
            }
        }
    }

    private companion object {
        // Maps each upstream project path to its per-module stability file(s) under
        // config/compose-stability/, including transitive `api(...)` model modules so
        // Gradle Isolated Projects stays satisfied without cross-project configuration reads.
        val UPSTREAM_STABILITY_CONFIGS: Map<String, List<String>> =
            mapOf(
                ":core" to listOf("core.conf"),
                ":wear-contract" to listOf("core.conf"),
                ":world" to listOf("world.conf"),
                ":viewer-contracts" to listOf("viewer-contracts.conf", "core.conf"),
                ":viewer-data" to listOf("viewer-data.conf"),
                ":media-audio" to listOf("media-audio.conf"),
                ":viewer-host" to listOf("viewer-host.conf", "viewer-contracts.conf"),
                ":viewer-theme" to listOf("viewer-theme.conf", "viewer-contracts.conf"),
                ":viewer-ui-state" to
                    listOf("viewer-ui-state.conf", "viewer-contracts.conf", "viewer-theme.conf"),
                ":viewer-ui-components" to
                    listOf("viewer-contracts.conf", "viewer-theme.conf", "viewer-ui-state.conf"),
                ":viewer-host-ui" to
                    listOf("viewer-contracts.conf", "viewer-theme.conf", "viewer-ui-state.conf"),
            )
    }
}
