package app.linkpoint.buildlogic

import com.diffplug.gradle.spotless.SpotlessExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension

/**
 * Per-project Spotless convention plugin (`linkpoint.spotless`) compatible with Gradle Project
 * Isolation.
 *
 * Scopes Spotless strictly to files inside the applying project's own directory (`src/**/*.kt` and
 * `*.gradle.kts` for subprojects; root `*.gradle.kts` and `tools/**/*.kts` for the root project)
 * and wires root `:spotlessCheck` / `:spotlessApply` to the `build-logic` included build.
 *
 * Preserves `linkpoint.importBuild` gating, `-Plinkpoint.enableSpotless=false` opt-out (without
 * reading `spotlessRatchetFrom` when disabled so configuration-cache entries stay reusable), and
 * `spotlessRatchetFrom` ratcheting (default `origin/main`, disabled when `none`).
 */
class SpotlessConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val isImportBuild = isImportBuild(target)
        val enableSpotless =
            !isImportBuild &&
                target.providers
                    .gradleProperty("linkpoint.enableSpotless")
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .map { it.equals("true", ignoreCase = true) }
                    .orElse(true)
                    .get()

        if (!enableSpotless) {
            return
        }

        target.pluginManager.apply("com.diffplug.spotless")

        val ktlintVersion =
            target.extensions
                .getByType(VersionCatalogsExtension::class.java)
                .named("libs")
                .findVersion("ktlint")
                .get()
                .requiredVersion

        val hasGitRepo =
            target.isolated.rootProject.projectDirectory
                .file(".git")
                .asFile
                .exists()
        val isRootProject = target.path == ":"

        target.extensions.configure(SpotlessExtension::class.java) { spotless ->
            if (hasGitRepo) {
                val spotlessRatchetFrom =
                    target.providers
                        .gradleProperty("spotlessRatchetFrom")
                        .map(String::trim)
                        .filter(String::isNotEmpty)
                        .orElse("origin/main")
                        .get()
                if (!spotlessRatchetFrom.equals("none", ignoreCase = true)) {
                    spotless.ratchetFrom(spotlessRatchetFrom)
                }
            }
            if (isRootProject) {
                spotless.kotlinGradle { gradle ->
                    gradle.target("*.gradle.kts", "tools/**/*.kts")
                    gradle.targetExclude("**/build/**")
                    val _ = gradle.ktlint(ktlintVersion)
                }
            } else {
                spotless.kotlin { kotlin ->
                    kotlin.target("src/**/*.kt")
                    kotlin.targetExclude("**/build/**", "**/GeneratedCanonical*.kt")
                    val _ = kotlin.ktlint(ktlintVersion)
                }
                spotless.kotlinGradle { gradle ->
                    gradle.target("*.gradle.kts")
                    gradle.targetExclude("**/build/**")
                    val _ = gradle.ktlint(ktlintVersion)
                }
            }
        }

        if (isRootProject && target.gradle.includedBuilds.any { it.name == "build-logic" }) {
            val buildLogic = target.gradle.includedBuild("build-logic")
            target.tasks.matching { it.name == "spotlessCheck" }.configureEach { task ->
                val _ = task.dependsOn(buildLogic.task(":spotlessCheck"))
            }
            target.tasks.matching { it.name == "spotlessApply" }.configureEach { task ->
                val _ = task.dependsOn(buildLogic.task(":spotlessApply"))
            }
        }
    }
}
