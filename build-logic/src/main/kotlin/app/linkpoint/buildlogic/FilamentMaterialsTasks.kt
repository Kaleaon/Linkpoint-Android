package app.linkpoint.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileType
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.work.ChangeType
import org.gradle.work.DisableCachingByDefault
import org.gradle.work.Incremental
import org.gradle.work.InputChanges
import java.io.File
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path
import javax.inject.Inject

internal sealed interface IncrementalMaterialResolution {
    data class DirtyMaterials(val files: List<File>) : IncrementalMaterialResolution

    data object FullRebuild : IncrementalMaterialResolution
}

internal object FilamentMaterialIncludeResolver {
    private val includeDirectiveRegex = Regex("""^\s*//!include\s+(\S+)\s*$""")

    internal fun parseDirectIncludes(file: File): List<String> {
        val includes = mutableListOf<String>()
        file.useLines(Charsets.UTF_8) { lines ->
            for (line in lines) {
                val match = includeDirectiveRegex.matchEntire(line) ?: continue
                includes += match.groupValues[1].trim('"')
            }
        }
        return includes
    }

    internal fun resolveDirtyMaterials(
        materialsRoot: File,
        changedIncludes: Set<String>,
    ): IncrementalMaterialResolution {
        if (changedIncludes.isEmpty()) {
            return IncrementalMaterialResolution.DirtyMaterials(emptyList())
        }

        val includeDirPath = File(materialsRoot, "include").toPath().normalize()
        val changedIncludePaths =
            try {
                changedIncludes.mapTo(linkedSetOf()) { relPath ->
                    includeDirPath.resolve(relPath).normalize()
                }
            } catch (_: InvalidPathException) {
                return IncrementalMaterialResolution.FullRebuild
            }

        val dirtyMatFiles = sortedSetOf<File>(compareBy { it.absolutePath })
        val headerIncludesCache = mutableMapOf<Path, List<String>>()
        val matFiles =
            materialsRoot
                .listFiles { f -> f.isFile && f.extension == "mat" }
                .orEmpty()
                .sortedBy { it.absolutePath }

        for (matFile in matFiles) {
            val directIncludes =
                try {
                    parseDirectIncludes(matFile)
                } catch (_: IOException) {
                    return IncrementalMaterialResolution.FullRebuild
                }

            val queue = ArrayDeque<String>(directIncludes.size)
            queue.addAll(directIncludes)
            val visited = mutableSetOf<Path>()
            var referencesChangedInclude = false

            while (queue.isNotEmpty()) {
                val includeName = queue.removeFirst()
                if (includeName.isEmpty()) {
                    return IncrementalMaterialResolution.FullRebuild
                }
                val resolvedPath =
                    try {
                        includeDirPath.resolve(includeName).normalize()
                    } catch (_: InvalidPathException) {
                        return IncrementalMaterialResolution.FullRebuild
                    }
                val resolvedFile = resolvedPath.toFile()
                if (!resolvedFile.isFile || !resolvedFile.canRead()) {
                    return IncrementalMaterialResolution.FullRebuild
                }
                if (resolvedPath in changedIncludePaths) {
                    referencesChangedInclude = true
                }
                if (!visited.add(resolvedPath)) {
                    continue
                }
                val nestedIncludes =
                    try {
                        headerIncludesCache.getOrPut(resolvedPath) { parseDirectIncludes(resolvedFile) }
                    } catch (_: IOException) {
                        return IncrementalMaterialResolution.FullRebuild
                    }
                queue.addAll(nestedIncludes)
            }

            if (referencesChangedInclude) {
                dirtyMatFiles += matFile
            }
        }

        return IncrementalMaterialResolution.DirtyMaterials(dirtyMatFiles.toList())
    }
}

@CacheableTask
abstract class CompileFilamentMaterialsTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:Incremental
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val materialsDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val compileScript: RegularFileProperty

    @get:Internal
    abstract val setupScript: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val matcManifestFile: RegularFileProperty

    @get:Input
    abstract val filamentVersion: Property<String>

    @get:Internal
    abstract val autoInstallMatc: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    private fun resolveMatcExecutable(version: String): File {
        val osName = System.getProperty("os.name").lowercase()
        val isWindows = osName.contains("win")
        val isLinux = osName.contains("linux")
        val exeName = if (isWindows) "matc.exe" else "matc"

        val envMatc = System.getenv("MATC")?.trim()?.takeIf { it.isNotEmpty() }
        if (envMatc != null) {
            val candidate = File(envMatc)
            if (candidate.isFile && candidate.canExecute()) {
                return candidate
            }
            throw GradleException(
                "MATC environment variable points to '$envMatc', which does not exist or is not executable. " +
                    "Install Filament v$version tools (on Linux run ./tools/ci/setup_filament_matc.sh) or unset MATC.",
            )
        }

        val pathEnv = System.getenv("PATH").orEmpty()
        for (dir in pathEnv.split(File.pathSeparatorChar)) {
            if (dir.isBlank()) continue
            val candidate = File(dir, exeName)
            if (candidate.isFile && candidate.canExecute()) {
                return candidate
            }
        }

        val installDir =
            System.getenv("FILAMENT_INSTALL_DIR")?.trim()?.takeIf { it.isNotEmpty() }
                ?: run {
                    val tempRoot = System.getenv("RUNNER_TEMP")?.trim()?.takeIf { it.isNotEmpty() } ?: "/tmp"
                    "$tempRoot/filament-$version"
                }
        val cachedMatc = File(installDir, "filament/bin/$exeName")
        val cachedStamp = File(installDir, ".filament-version")
        val cachedVersionMatches =
            cachedStamp.isFile && cachedStamp.readText(Charsets.UTF_8).trim() == version
        val setupFile = setupScript.orNull?.asFile
        val canAutoInstall =
            isLinux && autoInstallMatc.getOrElse(true) && setupFile != null && setupFile.isFile
        if (cachedMatc.isFile && cachedMatc.canExecute() && (cachedVersionMatches || !canAutoInstall)) {
            return cachedMatc
        }

        if (canAutoInstall) {
            logger.lifecycle(
                "Filament 'matc' (v$version) not found locally; installing SHA-256 verified toolchain via ${setupFile.name} into $installDir...",
            )
            val installResult =
                execOperations.exec { spec ->
                    spec.commandLine("bash", setupFile.absolutePath)
                    spec.environment("FILAMENT_INSTALL_DIR", installDir)
                    spec.isIgnoreExitValue = true
                }
            if (installResult.exitValue == 0 && cachedMatc.isFile && cachedMatc.canExecute()) {
                return cachedMatc
            }
            throw GradleException(
                "Automatic Filament 'matc' (v$version) setup via '${setupFile.absolutePath}' failed " +
                    "(exit code ${installResult.exitValue}). " +
                    "Verify network access or pre-install matc and set MATC=/path/to/filament/bin/$exeName.",
            )
        }

        throw GradleException(
            "Filament 'matc' binary (v$version) was not found in MATC, PATH, or cached at '${cachedMatc.absolutePath}'.\n" +
                "To install the pinned matc toolchain:\n" +
                "  - Linux: run `./tools/ci/setup_filament_matc.sh`\n" +
                "  - macOS/Windows/Linux: download Filament v$version from " +
                "https://github.com/google/filament/releases/tag/v$version and set MATC=/path/to/filament/bin/$exeName " +
                "or add it to PATH.",
        )
    }

    @TaskAction
    fun compile(inputChanges: InputChanges) {
        val materialsRoot = materialsDir.get().asFile
        val out = outputDir.get().asFile
        out.mkdirs()

        val targetMatFiles: List<File>? =
            if (!inputChanges.isIncremental) {
                out.listFiles { f -> f.isFile && f.extension == "filamat" }?.forEach { it.delete() }
                null
            } else {
                val dirtyMatFiles = sortedSetOf<File>(compareBy { it.absolutePath })
                val changedIncludes = linkedSetOf<String>()
                var hasRemovedInclude = false

                for (change in inputChanges.getFileChanges(materialsDir)) {
                    if (change.fileType == FileType.DIRECTORY) continue
                    val normalizedPath = change.normalizedPath
                    val file = change.file
                    when {
                        '/' !in normalizedPath && file.extension == "mat" -> {
                            if (change.changeType == ChangeType.REMOVED) {
                                File(out, "${file.nameWithoutExtension}.filamat").delete()
                            } else {
                                dirtyMatFiles += file
                            }
                        }

                        normalizedPath.startsWith("include/") -> {
                            if (change.changeType == ChangeType.REMOVED) {
                                hasRemovedInclude = true
                            }
                            changedIncludes += normalizedPath.removePrefix("include/")
                        }
                    }
                }

                var requiresFullRebuild = hasRemovedInclude
                if (!requiresFullRebuild && changedIncludes.isNotEmpty()) {
                    when (
                        val resolution =
                            FilamentMaterialIncludeResolver.resolveDirtyMaterials(
                                materialsRoot = materialsRoot,
                                changedIncludes = changedIncludes,
                            )
                    ) {
                        IncrementalMaterialResolution.FullRebuild -> {
                            requiresFullRebuild = true
                        }

                        is IncrementalMaterialResolution.DirtyMaterials -> {
                            dirtyMatFiles += resolution.files
                        }
                    }
                }

                if (requiresFullRebuild) {
                    null
                } else {
                    if (dirtyMatFiles.isEmpty()) {
                        return
                    }
                    dirtyMatFiles.toList()
                }
            }

        val version = filamentVersion.get()
        val matcBinary = resolveMatcExecutable(version)
        val script = compileScript.get().asFile
        val command =
            if (targetMatFiles == null) {
                listOf("bash", script.absolutePath)
            } else {
                listOf("bash", script.absolutePath) + targetMatFiles.map { it.absolutePath }
            }

        val result =
            execOperations.exec { spec ->
                spec.commandLine(command)
                spec.environment("MATC", matcBinary.absolutePath)
                spec.environment("SRC_DIR", materialsRoot.absolutePath)
                spec.environment("OUT_DIR", out.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (result.exitValue != 0) {
            throw GradleException(
                "Filament material compilation failed (exit code ${result.exitValue}) using '${matcBinary.absolutePath}'.",
            )
        }
    }
}

@DisableCachingByDefault(because = "Copies locally compiled .filamat files into variant assets.")
abstract class StageFilamentMaterialsAssetsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val compiledMaterialsDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputAssetsDir: DirectoryProperty

    @TaskAction
    fun stage() {
        val srcDir = compiledMaterialsDir.get().asFile
        val dstMaterialsDir = outputAssetsDir.get().asFile.resolve("materials")
        dstMaterialsDir.deleteRecursively()
        dstMaterialsDir.mkdirs()
        srcDir
            .listFiles { f -> f.isFile && f.extension == "filamat" }
            .orEmpty()
            .sortedBy { it.name }
            .forEach { srcFile ->
                srcFile.copyTo(dstMaterialsDir.resolve(srcFile.name), overwrite = true)
            }
    }
}
