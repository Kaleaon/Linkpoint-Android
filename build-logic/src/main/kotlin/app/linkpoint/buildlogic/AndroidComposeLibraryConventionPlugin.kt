package app.linkpoint.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension

/**
 * Shared Android library convention plugin for Linkpoint Compose-enabled UI component and feature
 * library modules.
 *
 * Reuses [AndroidLibraryConventionPlugin] (`linkpoint.android-library`) and
 * [AndroidLibraryRobolectricConventionPlugin] (`linkpoint.android-library-robolectric`) for SDK,
 * Java/Kotlin compiler warnings-as-errors, strict Android Lint, `linkpoint.lint-limiter`,
 * `linkpoint.robolectric-test-limiter`, Spotless, `import-build`, and Robolectric defaults, then
 * enables Compose compilation serialized by `linkpoint.kotlin-compile-limiter` and wires the
 * shared `compose_stability.conf` stability configuration file.
 */
class AndroidComposeLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        target.pluginManager.apply("linkpoint.android-library")
        target.pluginManager.apply("linkpoint.android-library-robolectric")
        target.pluginManager.apply("linkpoint.kotlin-compile-limiter")
        target.pluginManager.apply("org.jetbrains.kotlin.plugin.compose")

        target.extensions.configure(LibraryExtension::class.java) { android ->
            android.buildFeatures {
                compose = true
            }
        }

        target.extensions.configure(ComposeCompilerGradlePluginExtension::class.java) { composeCompiler ->
            composeCompiler.stabilityConfigurationFiles.add(
                target.isolated.rootProject.projectDirectory.file("compose_stability.conf"),
            )
            if (target.providers.gradleProperty("linkpoint.composeMetrics").orNull?.toBoolean() == true) {
                val composeCompilerOut = target.layout.buildDirectory.dir("compose_compiler")
                composeCompiler.reportsDestination.set(composeCompilerOut)
                composeCompiler.metricsDestination.set(composeCompilerOut)
            }
        }
    }
}
