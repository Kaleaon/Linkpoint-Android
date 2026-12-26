package app.linkpoint.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import org.gradle.workers.WorkAction
import org.gradle.workers.WorkParameters
import org.gradle.workers.WorkerExecutor
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject

abstract class CcacheExecutableValueSource : ValueSource<String, CcacheExecutableValueSource.Parameters> {
    interface Parameters : ValueSourceParameters {
        val pathEnv: Property<String>
        val osName: Property<String>
    }

    override fun obtain(): String {
        val pathEnv = parameters.pathEnv.orNull.orEmpty()
        if (pathEnv.isBlank()) return ""
        val isWindows = parameters.osName.orNull?.lowercase()?.contains("win") == true
        val candidateNames = if (isWindows) listOf("ccache.exe", "ccache") else listOf("ccache")
        for (dirEntry in pathEnv.split(File.pathSeparatorChar)) {
            val trimmed = dirEntry.trim()
            if (trimmed.isEmpty()) continue
            val dir = File(trimmed)
            if (!dir.isDirectory) continue
            for (name in candidateNames) {
                val candidate = File(dir, name)
                if (candidate.isFile && candidate.canExecute()) {
                    return candidate.absolutePath
                }
            }
        }
        return ""
    }
}

abstract class CompilerVersionValueSource
@Inject
constructor(
    private val execOperations: ExecOperations,
) : ValueSource<String, CompilerVersionValueSource.Parameters> {
    interface Parameters : ValueSourceParameters {
        val executable: Property<String>
    }

    override fun obtain(): String {
        val executable = parameters.executable.orNull?.trim().orEmpty()
        if (executable.isEmpty()) return "unknown"
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        return try {
            execOperations.exec { spec ->
                spec.commandLine(executable, "--version")
                spec.isIgnoreExitValue = true
                spec.standardOutput = stdout
                spec.errorOutput = stderr
            }
            val output = stdout.toString(Charsets.UTF_8).ifBlank { stderr.toString(Charsets.UTF_8) }
            output
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
                ?: "unknown"
        } catch (_: Exception) {
            "unavailable"
        }
    }
}

interface CompileVorbisObjectParams : WorkParameters {
    val ccacheExecutable: Property<String>
    val cCompiler: Property<String>
    val optimizationFlag: Property<String>
    val extraFlags: ListProperty<String>
    val includeDirs: ListProperty<String>
    val sourceFile: RegularFileProperty
    val objectFile: RegularFileProperty
}

abstract class CompileVorbisObjectWorkAction
@Inject
constructor(
    private val execOperations: ExecOperations,
) : WorkAction<CompileVorbisObjectParams> {
    override fun execute() {
        val ccache = parameters.ccacheExecutable.orNull?.trim().orEmpty()
        val cc = parameters.cCompiler.get()
        val optFlag = parameters.optimizationFlag.get()
        val cFile = parameters.sourceFile.get().asFile
        val objFile = parameters.objectFile.get().asFile
        objFile.parentFile?.mkdirs()
        objFile.delete()
        val cmd = mutableListOf<String>()
        if (ccache.isNotEmpty()) {
            cmd.add(ccache)
        }
        cmd.add(cc)
        cmd.add(optFlag)
        cmd.add("-fvisibility=hidden")
        parameters.extraFlags.orNull.orEmpty().forEach { cmd.add(it) }
        cmd.add("-c")
        parameters.includeDirs.get().forEach { cmd.add("-I$it") }
        cmd.add(cFile.absolutePath)
        cmd.add("-o")
        cmd.add(objFile.absolutePath)
        val cResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(cmd)
                    spec.isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw GradleException(
                    "C compiler '$cc' was not found on PATH or could not be executed. " +
                        "Install a host C compiler (cc) or set the CC environment variable.",
                    e,
                )
            }
        if (cResult.exitValue != 0) {
            throw GradleException(
                "Failed to compile ${cFile.name} with '$cc' (exit code ${cResult.exitValue}).",
            )
        }
    }
}

private fun listSortedShardCFiles(
    dir: File,
    prefix: String,
): List<File> {
    val shards =
        dir
            .listFiles { file ->
                file.isFile && file.name.startsWith(prefix) && file.name.endsWith(".c")
            }
            ?.sortedBy { it.name }
            .orEmpty()
    if (shards.isEmpty()) {
        throw GradleException("No C shards matching '$prefix*.c' found in ${dir.absolutePath}.")
    }
    return shards
}

private fun listSortedObjectFiles(dir: File): List<File> {
    val objects =
        dir
            .listFiles { file -> file.isFile && file.name.endsWith(".o") }
            ?.sortedBy { it.name }
            .orEmpty()
    if (objects.isEmpty()) {
        throw GradleException("No compiled object files (*.o) found in ${dir.absolutePath}.")
    }
    return objects
}

@CacheableTask
abstract class CompileNativeOpenJpegHostTask
@Inject
constructor(
    private val workerExecutor: WorkerExecutor,
) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val openjpegDir: DirectoryProperty

    @get:Internal
    abstract val ccacheExecutable: Property<String>

    @get:Input
    abstract val cCompilerExecutable: Property<String>

    @get:Input
    abstract val cCompilerVersion: Property<String>

    @get:Input
    abstract val optimizationFlag: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:OutputDirectory
    abstract val objectFilesDir: DirectoryProperty

    @TaskAction
    fun compileOpenJpeg() {
        val opjDir = openjpegDir.get().asFile
        val ccache = ccacheExecutable.orNull?.trim().orEmpty()
        val cc = cCompilerExecutable.get()
        val optFlag = optimizationFlag.get()
        val outDir = objectFilesDir.get().asFile
        outDir.mkdirs()
        outDir.listFiles { file -> file.isFile && file.name.endsWith(".o") }?.forEach { it.delete() }

        val shardFiles = listSortedShardCFiles(opjDir, "openjp2_amalgam_")
        val workQueue = workerExecutor.noIsolation()
        for (cFile in shardFiles) {
            val objFile = outDir.resolve("${cFile.nameWithoutExtension}.o")
            workQueue.submit(CompileVorbisObjectWorkAction::class.java) { params ->
                params.ccacheExecutable.set(ccache)
                params.cCompiler.set(cc)
                params.optimizationFlag.set(optFlag)
                params.extraFlags.set(listOf("-DOPJ_STATIC"))
                params.includeDirs.set(listOf(opjDir.absolutePath))
                params.sourceFile.set(cFile)
                params.objectFile.set(objFile)
            }
        }
        workQueue.await()
    }
}

@CacheableTask
abstract class CompileNativeVorbisHostTask
@Inject
constructor(
    private val workerExecutor: WorkerExecutor,
) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val oggDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val vorbisDir: DirectoryProperty

    @get:Internal
    abstract val ccacheExecutable: Property<String>

    @get:Input
    abstract val cCompilerExecutable: Property<String>

    @get:Input
    abstract val cCompilerVersion: Property<String>

    @get:Input
    abstract val optimizationFlag: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:OutputFile
    abstract val oggObjectFile: RegularFileProperty

    @get:OutputDirectory
    abstract val vorbisObjectFilesDir: DirectoryProperty

    @TaskAction
    fun compileVorbis() {
        val ogg = oggDir.get().asFile
        val vorbis = vorbisDir.get().asFile
        val ccache = ccacheExecutable.orNull?.trim().orEmpty()
        val cc = cCompilerExecutable.get()
        val optFlag = optimizationFlag.get()
        val oggObj = oggObjectFile.get().asFile
        val vorbisObjDir = vorbisObjectFilesDir.get().asFile
        oggObj.parentFile?.mkdirs()
        vorbisObjDir.mkdirs()
        vorbisObjDir.listFiles { file -> file.isFile && file.name.endsWith(".o") }?.forEach { it.delete() }

        val vorbisShards = listSortedShardCFiles(vorbis, "vorbis_amalgam_")
        val workQueue = workerExecutor.noIsolation()
        workQueue.submit(CompileVorbisObjectWorkAction::class.java) { params ->
            params.ccacheExecutable.set(ccache)
            params.cCompiler.set(cc)
            params.optimizationFlag.set(optFlag)
            params.extraFlags.set(emptyList())
            params.includeDirs.set(listOf(ogg.absolutePath))
            params.sourceFile.set(ogg.resolve("ogg_amalgam.c"))
            params.objectFile.set(oggObj)
        }
        for (shard in vorbisShards) {
            val objFile = vorbisObjDir.resolve("${shard.nameWithoutExtension}.o")
            workQueue.submit(CompileVorbisObjectWorkAction::class.java) { params ->
                params.ccacheExecutable.set(ccache)
                params.cCompiler.set(cc)
                params.optimizationFlag.set(optFlag)
                params.extraFlags.set(emptyList())
                params.includeDirs.set(listOf(ogg.absolutePath, vorbis.absolutePath))
                params.sourceFile.set(shard)
                params.objectFile.set(objFile)
            }
        }
        workQueue.await()
    }
}

@CacheableTask
abstract class TestNativeTexcompTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val headerFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val testSourceFile: RegularFileProperty

    @get:Input
    abstract val compilerExecutable: Property<String>

    @get:Input
    abstract val compilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:Internal
    abstract val outputDir: DirectoryProperty

    @get:OutputFile
    abstract val resultFile: RegularFileProperty

    @TaskAction
    fun runNativeTests() {
        val header = headerFile.get().asFile
        val source = sourceFile.get().asFile
        val testSource = testSourceFile.get().asFile
        val compiler = compilerExecutable.get()
        val outDir = outputDir.get().asFile
        val marker = resultFile.get().asFile
        marker.delete()
        outDir.mkdirs()

        val binaryName =
            if (hostOsName.get().lowercase().contains("win")) {
                "linkpoint_texcomp_test.exe"
            } else {
                "linkpoint_texcomp_test"
            }
        val binary = outDir.resolve(binaryName)
        binary.delete()

        val compileResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(
                        compiler,
                        "-std=c++17",
                        "-O2",
                        "-Wall",
                        "-Wextra",
                        "-I${header.parentFile.absolutePath}",
                        source.absolutePath,
                        testSource.absolutePath,
                        "-o",
                        binary.absolutePath,
                    )
                    spec.isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw GradleException(
                    "C++ compiler '$compiler' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw GradleException(
                "Failed to compile linkpoint_texcomp_test with '$compiler' (exit code ${compileResult.exitValue}).",
            )
        }

        val testResult =
            execOperations.exec { spec ->
                spec.commandLine(binary.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (testResult.exitValue != 0) {
            throw GradleException(
                "linkpoint_texcomp_test failed (exit code ${testResult.exitValue}).",
            )
        }

        marker.parentFile?.mkdirs()
        marker.writeText(
            "PASSED\nos=${hostOsName.get()}\narch=${hostOsArch.get()}\ncompiler=${compilerVersion.get()}\n",
            Charsets.UTF_8,
        )
    }
}

@CacheableTask
abstract class TestNativeOcclusionTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val headerFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val testSourceFile: RegularFileProperty

    @get:Input
    abstract val compilerExecutable: Property<String>

    @get:Input
    abstract val compilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:Internal
    abstract val outputDir: DirectoryProperty

    @get:OutputFile
    abstract val resultFile: RegularFileProperty

    @TaskAction
    fun runNativeTests() {
        val header = headerFile.get().asFile
        val source = sourceFile.get().asFile
        val testSource = testSourceFile.get().asFile
        val compiler = compilerExecutable.get()
        val outDir = outputDir.get().asFile
        val marker = resultFile.get().asFile
        marker.delete()
        outDir.mkdirs()

        val isWindows = hostOsName.get().lowercase().contains("win")
        val binaryName =
            if (isWindows) {
                "linkpoint_occlusion_test.exe"
            } else {
                "linkpoint_occlusion_test"
            }
        val binary = outDir.resolve(binaryName)
        binary.delete()

        val cmd =
            mutableListOf(
                compiler,
                "-std=c++17",
                "-O2",
                "-Wall",
                "-Wextra",
                "-I${header.parentFile.absolutePath}",
                source.absolutePath,
                testSource.absolutePath,
                "-o",
                binary.absolutePath,
            )
        if (!isWindows) {
            cmd.add("-lm")
        }

        val compileResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(cmd)
                    spec.isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw GradleException(
                    "C++ compiler '$compiler' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw GradleException(
                "Failed to compile linkpoint_occlusion_test with '$compiler' (exit code ${compileResult.exitValue}).",
            )
        }

        val testResult =
            execOperations.exec { spec ->
                spec.commandLine(binary.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (testResult.exitValue != 0) {
            throw GradleException(
                "linkpoint_occlusion_test failed (exit code ${testResult.exitValue}).",
            )
        }

        marker.parentFile?.mkdirs()
        marker.writeText(
            "PASSED\nos=${hostOsName.get()}\narch=${hostOsArch.get()}\ncompiler=${compilerVersion.get()}\n",
            Charsets.UTF_8,
        )
    }
}

@CacheableTask
abstract class TestNativeJ2kTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val headerFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val testSourceFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val openjpegDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val openjpegObjectFilesDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val corpusDir: DirectoryProperty

    @get:Input
    abstract val cxxCompilerExecutable: Property<String>

    @get:Input
    abstract val cxxCompilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:Internal
    abstract val outputDir: DirectoryProperty

    @get:OutputFile
    abstract val resultFile: RegularFileProperty

    @TaskAction
    fun runNativeTests() {
        val header = headerFile.get().asFile
        val source = sourceFile.get().asFile
        val testSource = testSourceFile.get().asFile
        val opjDir = openjpegDir.get().asFile
        val opjObjs = listSortedObjectFiles(openjpegObjectFilesDir.get().asFile)
        val corpus = corpusDir.get().asFile
        val cxx = cxxCompilerExecutable.get()
        val outDir = outputDir.get().asFile
        val marker = resultFile.get().asFile
        marker.delete()
        outDir.mkdirs()

        val isWindows = hostOsName.get().lowercase().contains("win")
        val binary = outDir.resolve(if (isWindows) "linkpoint_j2k_test.exe" else "linkpoint_j2k_test")
        binary.delete()

        val linkCmd =
            mutableListOf(
                cxx,
                "-std=c++17",
                "-O2",
                "-Wall",
                "-Wextra",
                "-DOPJ_STATIC",
                "-I${header.parentFile.absolutePath}",
                "-I${opjDir.absolutePath}",
                source.absolutePath,
                testSource.absolutePath,
            )
        opjObjs.forEach { linkCmd.add(it.absolutePath) }
        linkCmd.add("-o")
        linkCmd.add(binary.absolutePath)
        if (!isWindows) {
            linkCmd.add("-lm")
        }

        val compileResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(linkCmd)
                    spec.isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw GradleException(
                    "C++ compiler '$cxx' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw GradleException(
                "Failed to compile linkpoint_j2k_test with '$cxx' (exit code ${compileResult.exitValue}).",
            )
        }

        val testResult =
            execOperations.exec { spec ->
                spec.commandLine(binary.absolutePath, corpus.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (testResult.exitValue != 0) {
            throw GradleException(
                "linkpoint_j2k_test failed (exit code ${testResult.exitValue}).",
            )
        }

        marker.parentFile?.mkdirs()
        marker.writeText(
            "PASSED\nos=${hostOsName.get()}\narch=${hostOsArch.get()}\n" +
                "cxx=${cxxCompilerVersion.get()}\n",
            Charsets.UTF_8,
        )
    }
}

@CacheableTask
abstract class TestNativeVorbisTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val headerFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val testSourceFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val oggDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val vorbisDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val oggObjectFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val vorbisObjectFilesDir: DirectoryProperty

    @get:Input
    abstract val cxxCompilerExecutable: Property<String>

    @get:Input
    abstract val cxxCompilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:Internal
    abstract val outputDir: DirectoryProperty

    @get:OutputFile
    abstract val resultFile: RegularFileProperty

    @TaskAction
    fun runNativeTests() {
        val header = headerFile.get().asFile
        val source = sourceFile.get().asFile
        val testSource = testSourceFile.get().asFile
        val ogg = oggDir.get().asFile
        val vorbis = vorbisDir.get().asFile
        val oggObj = oggObjectFile.get().asFile
        val vorbisObjs = listSortedObjectFiles(vorbisObjectFilesDir.get().asFile)
        val cxx = cxxCompilerExecutable.get()
        val outDir = outputDir.get().asFile
        val marker = resultFile.get().asFile
        marker.delete()
        outDir.mkdirs()

        val isWindows = hostOsName.get().lowercase().contains("win")
        val binary = outDir.resolve(if (isWindows) "linkpoint_vorbis_test.exe" else "linkpoint_vorbis_test")
        binary.delete()

        val linkCmd =
            mutableListOf(
                cxx,
                "-std=c++17",
                "-O2",
                "-Wall",
                "-Wextra",
                "-I${header.parentFile.absolutePath}",
                "-I${ogg.absolutePath}",
                "-I${vorbis.absolutePath}",
                source.absolutePath,
                testSource.absolutePath,
                oggObj.absolutePath,
            )
        vorbisObjs.forEach { linkCmd.add(it.absolutePath) }
        linkCmd.add("-o")
        linkCmd.add(binary.absolutePath)
        if (!isWindows) {
            linkCmd.add("-lm")
        }

        val compileResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(linkCmd)
                    spec.isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw GradleException(
                    "C++ compiler '$cxx' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw GradleException(
                "Failed to compile linkpoint_vorbis_test with '$cxx' (exit code ${compileResult.exitValue}).",
            )
        }

        val testResult =
            execOperations.exec { spec ->
                spec.commandLine(binary.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (testResult.exitValue != 0) {
            throw GradleException(
                "linkpoint_vorbis_test failed (exit code ${testResult.exitValue}).",
            )
        }

        marker.parentFile?.mkdirs()
        marker.writeText(
            "PASSED\nos=${hostOsName.get()}\narch=${hostOsArch.get()}\n" +
                "cxx=${cxxCompilerVersion.get()}\n",
            Charsets.UTF_8,
        )
    }
}

@DisableCachingByDefault(because = "Benchmarks measure live wall-clock host timings and must not be restored from build cache.")
abstract class BenchmarkNativeTexcompTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val headerFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val benchmarkHeaderFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val benchmarkSourceFile: RegularFileProperty

    @get:Input
    abstract val compilerExecutable: Property<String>

    @get:Input
    abstract val compilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:Internal
    abstract val outputDir: DirectoryProperty

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun runNativeBenchmark() {
        val header = headerFile.get().asFile
        val source = sourceFile.get().asFile
        val benchHeader = benchmarkHeaderFile.get().asFile
        val benchSource = benchmarkSourceFile.get().asFile
        val cxx = compilerExecutable.get()
        val outDir = outputDir.get().asFile
        val report = reportFile.get().asFile
        outDir.mkdirs()
        report.parentFile?.mkdirs()
        report.delete()

        val isWindows = hostOsName.get().lowercase().contains("win")
        val binary = outDir.resolve(if (isWindows) "linkpoint_texcomp_benchmark.exe" else "linkpoint_texcomp_benchmark")
        binary.delete()

        val cmd =
            mutableListOf(
                cxx,
                "-std=c++17",
                "-O3",
                "-Wall",
                "-Wextra",
                "-I${header.parentFile.absolutePath}",
                "-I${benchHeader.parentFile.absolutePath}",
                source.absolutePath,
                benchSource.absolutePath,
                "-o",
                binary.absolutePath,
            )
        if (!isWindows) {
            cmd.add("-lm")
        }

        val compileResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(cmd)
                    spec.isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw GradleException(
                    "C++ compiler '$cxx' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw GradleException(
                "Failed to compile linkpoint_texcomp_benchmark with '$cxx' (exit code ${compileResult.exitValue}).",
            )
        }

        val runResult =
            execOperations.exec { spec ->
                spec.commandLine(binary.absolutePath, report.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (runResult.exitValue != 0) {
            throw GradleException(
                "linkpoint_texcomp_benchmark failed (exit code ${runResult.exitValue}).",
            )
        }
        if (!report.isFile) {
            throw GradleException("linkpoint_texcomp_benchmark did not write report JSON to ${report.absolutePath}.")
        }
    }
}

@DisableCachingByDefault(because = "Benchmarks measure live wall-clock host timings and must not be restored from build cache.")
abstract class BenchmarkNativeOcclusionTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val headerFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val benchmarkHeaderFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val benchmarkSourceFile: RegularFileProperty

    @get:Input
    abstract val compilerExecutable: Property<String>

    @get:Input
    abstract val compilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:Internal
    abstract val outputDir: DirectoryProperty

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun runNativeBenchmark() {
        val header = headerFile.get().asFile
        val source = sourceFile.get().asFile
        val benchHeader = benchmarkHeaderFile.get().asFile
        val benchSource = benchmarkSourceFile.get().asFile
        val cxx = compilerExecutable.get()
        val outDir = outputDir.get().asFile
        val report = reportFile.get().asFile
        outDir.mkdirs()
        report.parentFile?.mkdirs()
        report.delete()

        val isWindows = hostOsName.get().lowercase().contains("win")
        val binary = outDir.resolve(if (isWindows) "linkpoint_occlusion_benchmark.exe" else "linkpoint_occlusion_benchmark")
        binary.delete()

        val cmd =
            mutableListOf(
                cxx,
                "-std=c++17",
                "-O3",
                "-Wall",
                "-Wextra",
                "-I${header.parentFile.absolutePath}",
                "-I${benchHeader.parentFile.absolutePath}",
                source.absolutePath,
                benchSource.absolutePath,
                "-o",
                binary.absolutePath,
            )
        if (!isWindows) {
            cmd.add("-lm")
        }

        val compileResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(cmd)
                    spec.isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw GradleException(
                    "C++ compiler '$cxx' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw GradleException(
                "Failed to compile linkpoint_occlusion_benchmark with '$cxx' (exit code ${compileResult.exitValue}).",
            )
        }

        val runResult =
            execOperations.exec { spec ->
                spec.commandLine(binary.absolutePath, report.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (runResult.exitValue != 0) {
            throw GradleException(
                "linkpoint_occlusion_benchmark failed (exit code ${runResult.exitValue}).",
            )
        }
        if (!report.isFile) {
            throw GradleException("linkpoint_occlusion_benchmark did not write report JSON to ${report.absolutePath}.")
        }
    }
}

@DisableCachingByDefault(because = "Benchmarks measure live wall-clock host timings and must not be restored from build cache.")
abstract class BenchmarkNativeJ2kTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val headerFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val benchmarkHeaderFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val benchmarkSourceFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val openjpegDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val openjpegObjectFilesDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val corpusDir: DirectoryProperty

    @get:Input
    abstract val cxxCompilerExecutable: Property<String>

    @get:Input
    abstract val cxxCompilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:Internal
    abstract val outputDir: DirectoryProperty

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun runNativeBenchmark() {
        val header = headerFile.get().asFile
        val source = sourceFile.get().asFile
        val benchHeader = benchmarkHeaderFile.get().asFile
        val benchSource = benchmarkSourceFile.get().asFile
        val opjDir = openjpegDir.get().asFile
        val opjObjs = listSortedObjectFiles(openjpegObjectFilesDir.get().asFile)
        val corpus = corpusDir.get().asFile
        val cxx = cxxCompilerExecutable.get()
        val outDir = outputDir.get().asFile
        val report = reportFile.get().asFile
        outDir.mkdirs()
        report.parentFile?.mkdirs()
        report.delete()

        val isWindows = hostOsName.get().lowercase().contains("win")
        val binary = outDir.resolve(if (isWindows) "linkpoint_j2k_benchmark.exe" else "linkpoint_j2k_benchmark")
        binary.delete()

        val cmd =
            mutableListOf(
                cxx,
                "-std=c++17",
                "-O3",
                "-Wall",
                "-Wextra",
                "-DOPJ_STATIC",
                "-I${header.parentFile.absolutePath}",
                "-I${benchHeader.parentFile.absolutePath}",
                "-I${opjDir.absolutePath}",
                source.absolutePath,
                benchSource.absolutePath,
            )
        opjObjs.forEach { cmd.add(it.absolutePath) }
        cmd.add("-o")
        cmd.add(binary.absolutePath)
        if (!isWindows) {
            cmd.add("-lm")
        }

        val compileResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(cmd)
                    spec.isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw GradleException(
                    "C++ compiler '$cxx' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw GradleException(
                "Failed to compile linkpoint_j2k_benchmark with '$cxx' (exit code ${compileResult.exitValue}).",
            )
        }

        val runResult =
            execOperations.exec { spec ->
                spec.commandLine(binary.absolutePath, corpus.absolutePath, report.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (runResult.exitValue != 0) {
            throw GradleException(
                "linkpoint_j2k_benchmark failed (exit code ${runResult.exitValue}).",
            )
        }
        if (!report.isFile) {
            throw GradleException("linkpoint_j2k_benchmark did not write report JSON to ${report.absolutePath}.")
        }
    }
}

@DisableCachingByDefault(because = "Benchmarks measure live wall-clock host timings and must not be restored from build cache.")
abstract class BenchmarkNativeVorbisTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val headerFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val benchmarkHeaderFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val benchmarkSourceFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val oggDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val vorbisDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val oggObjectFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val vorbisObjectFilesDir: DirectoryProperty

    @get:Input
    abstract val cxxCompilerExecutable: Property<String>

    @get:Input
    abstract val cxxCompilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:Internal
    abstract val outputDir: DirectoryProperty

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun runNativeBenchmark() {
        val header = headerFile.get().asFile
        val source = sourceFile.get().asFile
        val benchHeader = benchmarkHeaderFile.get().asFile
        val benchSource = benchmarkSourceFile.get().asFile
        val ogg = oggDir.get().asFile
        val vorbis = vorbisDir.get().asFile
        val oggObj = oggObjectFile.get().asFile
        val vorbisObjs = listSortedObjectFiles(vorbisObjectFilesDir.get().asFile)
        val cxx = cxxCompilerExecutable.get()
        val outDir = outputDir.get().asFile
        val report = reportFile.get().asFile
        outDir.mkdirs()
        report.parentFile?.mkdirs()
        report.delete()

        val isWindows = hostOsName.get().lowercase().contains("win")
        val binary = outDir.resolve(if (isWindows) "linkpoint_vorbis_benchmark.exe" else "linkpoint_vorbis_benchmark")
        binary.delete()

        val cmd =
            mutableListOf(
                cxx,
                "-std=c++17",
                "-O3",
                "-Wall",
                "-Wextra",
                "-I${header.parentFile.absolutePath}",
                "-I${benchHeader.parentFile.absolutePath}",
                "-I${ogg.absolutePath}",
                "-I${vorbis.absolutePath}",
                source.absolutePath,
                benchSource.absolutePath,
                oggObj.absolutePath,
            )
        vorbisObjs.forEach { cmd.add(it.absolutePath) }
        cmd.add("-o")
        cmd.add(binary.absolutePath)
        if (!isWindows) {
            cmd.add("-lm")
        }

        val compileResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(cmd)
                    spec.isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw GradleException(
                    "C++ compiler '$cxx' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw GradleException(
                "Failed to compile linkpoint_vorbis_benchmark with '$cxx' (exit code ${compileResult.exitValue}).",
            )
        }

        val runResult =
            execOperations.exec { spec ->
                spec.commandLine(binary.absolutePath, report.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (runResult.exitValue != 0) {
            throw GradleException(
                "linkpoint_vorbis_benchmark failed (exit code ${runResult.exitValue}).",
            )
        }
        if (!report.isFile) {
            throw GradleException("linkpoint_vorbis_benchmark did not write report JSON to ${report.absolutePath}.")
        }
    }
}
