plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

tasks.register<Exec>("installGitHooks") {
    group = "build setup"
    description = "Configures git core.hooksPath to .githooks and ensures gradlew, hook, and CI guardrail scripts are executable."
    workingDir = layout.projectDirectory.asFile
    val gradlewFile = layout.projectDirectory.file("gradlew").asFile
    val preCommitFile = layout.projectDirectory.file(".githooks/pre-commit").asFile
    val checkPinnedActionsFile = layout.projectDirectory.file("tools/ci/check_pinned_actions.sh").asFile
    doFirst {
        if (gradlewFile.exists()) gradlewFile.setExecutable(true)
        if (preCommitFile.exists()) preCommitFile.setExecutable(true)
        if (checkPinnedActionsFile.exists()) checkPinnedActionsFile.setExecutable(true)
    }
    commandLine("git", "config", "core.hooksPath", ".githooks")
}

