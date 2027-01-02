import app.linkpoint.buildlogic.GIT_HOOKS_INSTALLED_CONFIGURATION_NAME
import app.linkpoint.buildlogic.InstallGitHooksTask
import app.linkpoint.buildlogic.ResolveVerificationDependenciesTask
import app.linkpoint.buildlogic.SHARED_ROBOLECTRIC_DEPS_CONFIGURATION_NAME
import app.linkpoint.buildlogic.SHARED_ROBOLECTRIC_DEPS_TASK_NAME
import app.linkpoint.buildlogic.isImportBuild
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

plugins {
    id("linkpoint.build-logic")
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.spotless) apply false
    id("linkpoint.spotless")
}

val isImportBuild = isImportBuild(project)
val isJvmOnly =
    providers.gradleProperty("linkpoint.jvmOnly").orNull?.toBoolean() == true

if (!isImportBuild && !isJvmOnly) {
    val sharedRobolectricSdk =
        configurations.create("sharedRobolectricSdk") {
            isCanBeConsumed = false
            isCanBeResolved = true
        }
    dependencies {
        sharedRobolectricSdk(libs.robolectric.android.all)
    }
    val prepareSharedRobolectricDependencies =
        tasks.register<Sync>(SHARED_ROBOLECTRIC_DEPS_TASK_NAME) {
            group = "verification"
            description = "Stages shared Robolectric offline Android SDK dependencies once for all Android modules."
            from(sharedRobolectricSdk)
            into(layout.buildDirectory.dir("robolectric-deps"))
        }
    configurations.create(SHARED_ROBOLECTRIC_DEPS_CONFIGURATION_NAME) {
        isCanBeConsumed = true
        isCanBeResolved = false
        outgoing.artifact(prepareSharedRobolectricDependencies.map { it.destinationDir }) {
            builtBy(prepareSharedRobolectricDependencies)
        }
    }
    tasks.register<ResolveVerificationDependenciesTask>("resolveVerificationDependencies") {
        group = "verification"
        description =
            "Resolves shared root external verification dependencies (including Robolectric SDK) " +
            "for Gradle dependency verification."
        configurationNames.set(listOf(sharedRobolectricSdk.name))
        resolvedArtifacts.from(
            sharedRobolectricSdk.incoming
                .artifactView {
                    componentFilter { id ->
                        id is ModuleComponentIdentifier
                    }
                }.files,
        )
        outputs.upToDateWhen { false }
    }
}

if (!isImportBuild && layout.projectDirectory.dir(".githooks").asFile.isDirectory) {
    val installGitHooks =
        tasks.register<InstallGitHooksTask>("installGitHooks") {
            group = "build setup"
            description =
                "Configures git core.hooksPath and the android-strings, gradle-verification-metadata, " +
                "ci-ratchet-allowlist, and helper-timings-json merge drivers, " +
                "and ensures gradlew, hook scripts, and the merge drivers are executable."
            repoDir.set(layout.projectDirectory)
            hookFiles.from(
                layout.projectDirectory.dir(".githooks").asFileTree,
                layout.projectDirectory.file("gradlew"),
                layout.projectDirectory.file("tools/ci/merge_strings_xml.py"),
                layout.projectDirectory.file("tools/ci/merge_verification_metadata_xml.py"),
                layout.projectDirectory.file("tools/ci/merge_ratchet_allowlist.py"),
                layout.projectDirectory.file("tools/ci/merge_helper_timings_json.py"),
            )
            expectedHooksPath.set(".githooks")
            expectedMergeDriverName.set("Android string XML key-level merge driver")
            expectedMergeDriverCommand.set("python3 tools/ci/merge_strings_xml.py %O %A %B %L")
            expectedVerificationMergeDriverName.set(
                "Gradle verification metadata XML component-level merge driver",
            )
            expectedVerificationMergeDriverCommand.set(
                "python3 tools/ci/merge_verification_metadata_xml.py %O %A %B %L",
            )
            expectedRatchetAllowlistMergeDriverName.set(
                "CI ratchet allowlist key-level merge driver",
            )
            expectedRatchetAllowlistMergeDriverCommand.set(
                "python3 tools/ci/merge_ratchet_allowlist.py %O %A %B %L",
            )
            expectedHelperTimingsMergeDriverName.set(
                "Helper test shard timings JSON key-level merge driver",
            )
            expectedHelperTimingsMergeDriverCommand.set(
                "python3 tools/ci/merge_helper_timings_json.py %O %A %B %L",
            )
            markerFile.set(layout.buildDirectory.file("git-hooks-installed.marker"))
            val gitMarker = layout.projectDirectory.file(".git").asFile
            val ciEnv = providers.environmentVariable("CI")
            val gitHooksDir = layout.projectDirectory.dir(".githooks").asFile
            onlyIf { gitMarker.exists() && gitHooksDir.isDirectory && !ciEnv.isPresent }
            outputs.upToDateWhen { task ->
                (task as InstallGitHooksTask).checkGitHooksConfigured()
            }
        }

    configurations.create(GIT_HOOKS_INSTALLED_CONFIGURATION_NAME) {
        isCanBeConsumed = true
        isCanBeResolved = false
        outgoing.artifact(installGitHooks.flatMap { it.markerFile }) {
            builtBy(installGitHooks)
        }
    }
}
