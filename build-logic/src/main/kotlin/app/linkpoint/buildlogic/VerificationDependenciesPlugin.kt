package app.linkpoint.buildlogic

import com.android.build.api.dsl.TestedExtension
import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault

@DisableCachingByDefault(
    because = "Resolves external dependency configurations for Gradle dependency verification.",
)
abstract class ResolveVerificationDependenciesTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val resolvedArtifacts: ConfigurableFileCollection

    @get:Input
    abstract val configurationNames: ListProperty<String>

    @TaskAction
    fun resolve() {
        val fileCount = resolvedArtifacts.files.size
        val configNames = configurationNames.get()
        logger.lifecycle(
            "Resolved {} external verification artifact(s) across {} configuration(s) for {}.",
            fileCount,
            configNames.size,
            path,
        )
        logger.info(
            "Verification configurations for {}: {}",
            path,
            configNames.joinToString(", "),
        )
    }
}

/**
 * Registers the lazy `resolveVerificationDependencies` task on Android projects without
 * `afterEvaluate`, wiring resolvable external dependency configurations via Gradle providers.
 */
class VerificationDependenciesPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        var registered = false
        val registerTask = {
            if (!registered) {
                registered = true
                target.tasks.register(
                    "resolveVerificationDependencies",
                    ResolveVerificationDependenciesTask::class.java,
                ) { task ->
                    task.group = "verification"
                    task.description =
                        "Resolves all resolvable external dependency configurations for Gradle dependency verification " +
                        "without running unit tests, Android Lint analysis, or native C++ builds."
                    val resolvableConfigsProvider =
                        target.provider {
                            val testFixturesEnabled =
                                (target.extensions.findByName("android") as? TestedExtension)
                                    ?.testFixtures
                                    ?.enable == true
                            target.configurations
                                .filter { config ->
                                    config.isCanBeResolved &&
                                        (testFixturesEnabled || !config.name.contains("testFixtures", ignoreCase = true))
                                }.sortedBy { it.name }
                        }
                    task.configurationNames.set(
                        resolvableConfigsProvider.map { configs -> configs.map { it.name } },
                    )
                    task.resolvedArtifacts.from(
                        resolvableConfigsProvider.map { configs ->
                            configs.map { config ->
                                config.incoming
                                    .artifactView { view ->
                                        view.componentFilter { id ->
                                            id is ModuleComponentIdentifier
                                        }
                                    }.files
                            }
                        },
                    )
                    task.outputs.upToDateWhen { false }
                }
            }
        }
        ANDROID_PLUGIN_IDS.forEach { pluginId ->
            target.pluginManager.withPlugin(pluginId) {
                registerTask()
            }
        }
    }

    private companion object {
        val ANDROID_PLUGIN_IDS =
            listOf(
                "com.android.application",
                "com.android.library",
                "com.android.test",
            )
    }
}
