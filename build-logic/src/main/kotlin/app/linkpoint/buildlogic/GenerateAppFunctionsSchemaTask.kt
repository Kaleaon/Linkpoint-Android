package app.linkpoint.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

@CacheableTask
abstract class GenerateAppFunctionsSchemaTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:Classpath
    abstract val generatorClasspath: ConfigurableFileCollection

    @get:Input
    abstract val mainClassName: Property<String>

    @get:Input
    abstract val assetFileName: Property<String>

    @get:OutputDirectory
    abstract val outputAssetsDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val outDir = outputAssetsDir.get().asFile
        outDir.mkdirs()
        val outFile = outDir.resolve(assetFileName.get())
        val result =
            execOperations.javaexec { spec ->
                spec.classpath(generatorClasspath)
                spec.mainClass.set(mainClassName.get())
                spec.args(outFile.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (result.exitValue != 0 || !outFile.isFile || outFile.length() == 0L) {
            throw GradleException(
                "AppFunctions XML schema generation failed (exit code ${result.exitValue}) for '${outFile.absolutePath}'.",
            )
        }
    }
}
