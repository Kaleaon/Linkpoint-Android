plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.spotless)
}

spotless {
    if (layout.projectDirectory
            .file(".git")
            .asFile
            .exists()
    ) {
        ratchetFrom("origin/main")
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
        description =
            "Configures git core.hooksPath to .githooks and ensures gradlew, hook, and CI guardrail scripts are executable."
        workingDir = layout.projectDirectory.asFile
        val gitMarker = layout.projectDirectory.file(".git").asFile
        val ciEnv = providers.environmentVariable("CI")
        val gradlewFile = layout.projectDirectory.file("gradlew").asFile
        val gitHooksDir = layout.projectDirectory.dir(".githooks").asFile
        val ciToolsDir = layout.projectDirectory.dir("tools/ci").asFile
        onlyIf { gitMarker.exists() && !ciEnv.isPresent }
        doFirst {
            if (gradlewFile.exists()) gradlewFile.setExecutable(true)
            gitHooksDir.listFiles()?.filter { it.isFile }?.forEach { it.setExecutable(true) }
            ciToolsDir.listFiles()?.filter { it.isFile }?.forEach { it.setExecutable(true) }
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
