import app.linkpoint.buildlogic.InstallGitHooksTask
import app.linkpoint.buildlogic.ResolveVerificationDependenciesTask
import app.linkpoint.buildlogic.SHARED_ROBOLECTRIC_DEPS_TASK_NAME
import org.gradle.api.artifacts.VersionCatalogsExtension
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
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.firebase.crashlytics) apply false
    alias(libs.plugins.firebase.appdistribution) apply false
}

val hasLocalTestSuites =
    layout.projectDirectory.dir("app/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("viewer-contracts/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("world/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("viewer-data/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("media-audio/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("core/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("mockgrid").asFile.isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites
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
    tasks.register<Sync>(SHARED_ROBOLECTRIC_DEPS_TASK_NAME) {
        group = "verification"
        description = "Stages shared Robolectric offline Android SDK dependencies once for all Android modules."
        from(sharedRobolectricSdk)
        into(layout.buildDirectory.dir("robolectric-deps"))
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

if (!isImportBuild) {
    apply(plugin = libs.plugins.spotless.get().pluginId)

    val ktlintVersion =
        the<VersionCatalogsExtension>()
            .named("libs")
            .findVersion("ktlint")
            .get()
            .requiredVersion

    val spotlessTaskRequested =
        gradle.startParameter.taskNames.any { taskName ->
            taskName.contains("spotless", ignoreCase = true) ||
                taskName == "check" ||
                taskName.endsWith(":check")
        }

    extensions.configure<com.diffplug.gradle.spotless.SpotlessExtension> {
        if (spotlessTaskRequested &&
            layout.projectDirectory
                .file(".git")
                .asFile
                .exists()
        ) {
            val spotlessRatchetFrom =
                providers
                    .gradleProperty("spotlessRatchetFrom")
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .orElse("origin/main")
                    .get()
            if (!spotlessRatchetFrom.equals("none", ignoreCase = true)) {
                ratchetFrom(spotlessRatchetFrom)
            }
        }
        kotlin {
            target("**/*.kt")
            targetExclude("**/build/**", "**/GeneratedCanonical*.kt")
            ktlint(ktlintVersion)
        }
        kotlinGradle {
            target("**/*.kts")
            targetExclude("**/build/**")
            ktlint(ktlintVersion)
        }
    }
}

if (!isImportBuild && layout.projectDirectory.dir(".githooks").asFile.isDirectory) {
    val installGitHooks =
        tasks.register<InstallGitHooksTask>("installGitHooks") {
            group = "build setup"
            description =
                "Configures git core.hooksPath and the android-strings and gradle-verification-metadata XML merge drivers, " +
                "and ensures gradlew, hook scripts, and the merge drivers are executable."
            repoDir.set(layout.projectDirectory)
            hookFiles.from(
                layout.projectDirectory.dir(".githooks").asFileTree,
                layout.projectDirectory.file("gradlew"),
                layout.projectDirectory.file("tools/ci/merge_strings_xml.py"),
                layout.projectDirectory.file("tools/ci/merge_verification_metadata_xml.py"),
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
            markerFile.set(layout.buildDirectory.file("git-hooks-installed.marker"))
            val gitMarker = layout.projectDirectory.file(".git").asFile
            val ciEnv = providers.environmentVariable("CI")
            val gitHooksDir = layout.projectDirectory.dir(".githooks").asFile
            onlyIf { gitMarker.exists() && gitHooksDir.isDirectory && !ciEnv.isPresent }
            outputs.upToDateWhen { task ->
                (task as InstallGitHooksTask).checkGitHooksConfigured()
            }
        }

    listOf(
        ":app" to "preBuild",
        ":viewer-contracts" to "preBuild",
        ":world" to "preBuild",
        ":viewer-data" to "preBuild",
        ":media-audio" to "preBuild",
        ":core" to "compileKotlin",
        ":mockgrid" to "compileKotlin",
        ":wear" to "preBuild",
    ).forEach { (projectPath, taskName) ->
        findProject(projectPath)?.let { targetProject ->
            targetProject.tasks.matching { it.name == taskName }.configureEach {
                dependsOn(installGitHooks)
            }
        }
    }
}

val verificationResolutionProjects =
    listOf(":viewer-contracts", ":world", ":viewer-data", ":media-audio", ":app", ":wear", ":macrobenchmark")
verificationResolutionProjects.forEach { projectPath ->
    findProject(projectPath)?.pluginManager?.apply("linkpoint.verification-dependencies")
}
