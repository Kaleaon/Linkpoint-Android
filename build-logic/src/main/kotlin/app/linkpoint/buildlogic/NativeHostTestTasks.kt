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
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.workers.WorkAction
import org.gradle.workers.WorkParameters
import org.gradle.workers.WorkerExecutor
import java.io.ByteArrayOutputStream
import javax.inject.Inject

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
    val cCompiler: Property<String>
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
        val cc = parameters.cCompiler.get()
        val cFile = parameters.sourceFile.get().asFile
        val objFile = parameters.objectFile.get().asFile
        objFile.delete()
        val cmd = mutableListOf(cc, "-O2", "-fvisibility=hidden", "-c")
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

@CacheableTask
abstract class CompileNativeOpenJpegHostTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val openjpegDir: DirectoryProperty

    @get:Input
    abstract val cCompilerExecutable: Property<String>

    @get:Input
    abstract val cCompilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:OutputFile
    abstract val objectFile: RegularFileProperty

    @TaskAction
    fun compileOpenJpeg() {
        val opjDir = openjpegDir.get().asFile
        val cc = cCompilerExecutable.get()
        val cFile = opjDir.resolve("openjp2_amalgam.c")
        val objFile = objectFile.get().asFile
        objFile.parentFile?.mkdirs()
        objFile.delete()
        val cResult =
            try {
                execOperations.exec { spec ->
                    spec.commandLine(
                        cc,
                        "-O2",
                        "-DOPJ_STATIC",
                        "-I${opjDir.absolutePath}",
                        "-c",
                        cFile.absolutePath,
                        "-o",
                        objFile.absolutePath,
                    )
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
                "Failed to compile OpenJPEG source '${cFile.name}' with '$cc' (exit code ${cResult.exitValue}).",
            )
        }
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

    @get:Input
    abstract val cCompilerExecutable: Property<String>

    @get:Input
    abstract val cCompilerVersion: Property<String>

    @get:Input
    abstract val hostOsName: Property<String>

    @get:Input
    abstract val hostOsArch: Property<String>

    @get:OutputFile
    abstract val oggObjectFile: RegularFileProperty

    @get:OutputFile
    abstract val vorbisObjectFile: RegularFileProperty

    @TaskAction
    fun compileVorbis() {
        val ogg = oggDir.get().asFile
        val vorbis = vorbisDir.get().asFile
        val cc = cCompilerExecutable.get()
        val oggObj = oggObjectFile.get().asFile
        val vorbisObj = vorbisObjectFile.get().asFile
        oggObj.parentFile?.mkdirs()
        vorbisObj.parentFile?.mkdirs()

        val workQueue = workerExecutor.noIsolation()
        workQueue.submit(CompileVorbisObjectWorkAction::class.java) { params ->
            params.cCompiler.set(cc)
            params.includeDirs.set(listOf(ogg.absolutePath))
            params.sourceFile.set(ogg.resolve("ogg_amalgam.c"))
            params.objectFile.set(oggObj)
        }
        workQueue.submit(CompileVorbisObjectWorkAction::class.java) { params ->
            params.cCompiler.set(cc)
            params.includeDirs.set(listOf(ogg.absolutePath, vorbis.absolutePath))
            params.sourceFile.set(vorbis.resolve("vorbis_amalgam.c"))
            params.objectFile.set(vorbisObj)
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

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val openjpegObjectFile: RegularFileProperty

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
        val opjObj = openjpegObjectFile.get().asFile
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
                opjObj.absolutePath,
                "-o",
                binary.absolutePath,
            )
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

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val vorbisObjectFile: RegularFileProperty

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
        val vorbisObj = vorbisObjectFile.get().asFile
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
                vorbisObj.absolutePath,
                "-o",
                binary.absolutePath,
            )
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

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val openjpegObjectFile: RegularFileProperty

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
        val opjObj = openjpegObjectFile.get().asFile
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
                opjObj.absolutePath,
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

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val vorbisObjectFile: RegularFileProperty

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
        val vorbisObj = vorbisObjectFile.get().asFile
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
                vorbisObj.absolutePath,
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

abstract class BenchmarkNativeVoiceApmTask
@Inject
constructor(
    private val execOperations: ExecOperations,
) : DefaultTask() {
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
    abstract val hostStubsDir: DirectoryProperty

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
        val source = sourceFile.get().asFile
        val benchHeader = benchmarkHeaderFile.get().asFile
        val benchSource = benchmarkSourceFile.get().asFile
        val stubs = hostStubsDir.get().asFile
        val cxx = cxxCompilerExecutable.get()
        val outDir = outputDir.get().asFile
        val report = reportFile.get().asFile
        outDir.mkdirs()
        report.parentFile?.mkdirs()
        report.delete()

        val isWindows = hostOsName.get().lowercase().contains("win")
        val binary = outDir.resolve(if (isWindows) "linkpoint_voice_apm_benchmark.exe" else "linkpoint_voice_apm_benchmark")
        binary.delete()

        val cmd =
            mutableListOf(
                cxx,
                "-std=c++17",
                "-O3",
                "-Wall",
                "-Wextra",
                "-I${stubs.absolutePath}",
                "-I${benchHeader.parentFile.absolutePath}",
                source.absolutePath,
                benchSource.absolutePath,
                "-o",
                binary.absolutePath,
            )
        if (!isWindows) {
            cmd.add("-rdynamic")
            cmd.add("-ldl")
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
                "Failed to compile linkpoint_voice_apm_benchmark with '$cxx' (exit code ${compileResult.exitValue}).",
            )
        }

        val runResult =
            execOperations.exec { spec ->
                spec.commandLine(binary.absolutePath, report.absolutePath)
                spec.isIgnoreExitValue = true
            }
        if (runResult.exitValue != 0) {
            throw GradleException(
                "linkpoint_voice_apm_benchmark failed (exit code ${runResult.exitValue}).",
            )
        }
        if (!report.isFile) {
            throw GradleException("linkpoint_voice_apm_benchmark did not write report JSON to ${report.absolutePath}.")
        }
    }
}
