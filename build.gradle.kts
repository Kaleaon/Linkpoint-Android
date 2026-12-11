plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.spotless)
}

val spotlessRatchetFrom =
    providers
        .gradleProperty("spotlessRatchetFrom")
        .map(String::trim)
        .filter(String::isNotEmpty)
        .orElse("origin/main")

spotless {
    if (layout.projectDirectory
            .file(".git")
            .asFile
            .exists()
    ) {
        ratchetFrom(spotlessRatchetFrom.get())
    }
    kotlin {
        target("**/*.kt")
        targetExclude("**/build/**")
        ktlint(libs.versions.ktlint.get())
    }
    kotlinGradle {
        target("**/*.kts")
        targetExclude("**/build/**")
        ktlint(libs.versions.ktlint.get())
    }
}

val installGitHooks =
    tasks.register<Exec>("installGitHooks") {
        group = "build setup"
        description = "Configures git core.hooksPath to .githooks and ensures gradlew and hook scripts are executable."
        workingDir = layout.projectDirectory.asFile
        val gitMarker = layout.projectDirectory.file(".git").asFile
        val ciEnv = providers.environmentVariable("CI")
        val gradlewFile = layout.projectDirectory.file("gradlew").asFile
        val preCommitFile = layout.projectDirectory.file(".githooks/pre-commit").asFile
        val prePushFile = layout.projectDirectory.file(".githooks/pre-push").asFile
        onlyIf { gitMarker.exists() && !ciEnv.isPresent }
        doFirst {
            if (gradlewFile.exists()) gradlewFile.setExecutable(true)
            if (preCommitFile.exists()) preCommitFile.setExecutable(true)
            if (prePushFile.exists()) prePushFile.setExecutable(true)
        }
        commandLine("git", "config", "core.hooksPath", ".githooks")
    }

listOf(
    ":app" to "preBuild",
    ":core" to "compileKotlin",
    ":mockgrid" to "compileKotlin",
).forEach { (projectPath, taskName) ->
    project(projectPath) {
        tasks.matching { it.name == taskName }.configureEach {
            dependsOn(installGitHooks)
        }
    }
}
