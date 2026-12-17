import org.gradle.api.artifacts.VersionCatalogsExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.spotless) apply false
}

val hasLocalTestSuites =
    layout.projectDirectory.dir("app/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("core/src/test").asFile.isDirectory ||
        layout.projectDirectory.dir("mockgrid").asFile.isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites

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

abstract class InstallGitHooksTask
@javax.inject.Inject
constructor(
    private val execOperations: org.gradle.process.ExecOperations,
) : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.Internal
    abstract val repoDir: org.gradle.api.file.DirectoryProperty

    @org.gradle.api.tasks.TaskAction
    fun configureGitHooksAndDrivers() {
        val rootDir = repoDir.get().asFile
        val gradlewFile = File(rootDir, "gradlew")
        val gitHooksDir = File(rootDir, ".githooks")
        val mergeDriverScript = File(rootDir, "tools/ci/merge_strings_xml.py")

        if (gradlewFile.exists()) gradlewFile.setExecutable(true)
        gitHooksDir.listFiles()?.filter { it.isFile }?.forEach { it.setExecutable(true) }
        if (mergeDriverScript.exists()) mergeDriverScript.setExecutable(true)

        listOf(
            listOf("git", "config", "core.hooksPath", ".githooks"),
            listOf(
                "git",
                "config",
                "merge.android-strings.name",
                "Android string XML key-level merge driver",
            ),
            listOf(
                "git",
                "config",
                "merge.android-strings.driver",
                "python3 tools/ci/merge_strings_xml.py %O %A %B %L",
            ),
        ).forEach { cmd ->
            execOperations.exec {
                workingDir = rootDir
                commandLine(cmd)
            }
        }
    }
}

if (!isImportBuild && layout.projectDirectory.dir(".githooks").asFile.isDirectory) {
    val installGitHooks =
        tasks.register<InstallGitHooksTask>("installGitHooks") {
            group = "build setup"
            description =
                "Configures git core.hooksPath and the android-strings XML merge driver, " +
                "and ensures gradlew, hook scripts, and the merge driver are executable."
            repoDir.set(layout.projectDirectory)
            val gitMarker = layout.projectDirectory.file(".git").asFile
            val ciEnv = providers.environmentVariable("CI")
            val gitHooksDir = layout.projectDirectory.dir(".githooks").asFile
            onlyIf { gitMarker.exists() && gitHooksDir.isDirectory && !ciEnv.isPresent }
        }

    listOf(
        ":app" to "preBuild",
        ":core" to "compileKotlin",
        ":mockgrid" to "compileKotlin",
    ).forEach { (projectPath, taskName) ->
        findProject(projectPath)?.let { targetProject ->
            targetProject.tasks.matching { it.name == taskName }.configureEach {
                dependsOn(installGitHooks)
            }
        }
    }
}
