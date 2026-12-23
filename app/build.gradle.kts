import com.sun.management.OperatingSystemMXBean
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.gradle.process.CommandLineArgumentProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.management.ManagementFactory
import java.math.BigDecimal
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Duration

plugins {
    alias(libs.plugins.android.application)
    // AGP 9 has built-in Kotlin support: applying the
    // org.jetbrains.kotlin.android plugin is a hard error since AGP 9.0
    // (first publish run on the new toolchain, Dec 1, 2026). The Compose
    // compiler plugin below is still applied explicitly.
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

apply(from = rootProject.file("gradle/signing.gradle.kts"))

val hasLocalTestSuites =
    rootProject.layout.projectDirectory.dir("app/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("world/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("core/src/test").asFile.isDirectory ||
        rootProject.layout.projectDirectory.dir("mockgrid").asFile.isDirectory
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites

if (!isImportBuild) {
    apply(plugin = libs.plugins.roborazzi.get().pluginId)
    extensions.configure<io.github.takahirom.roborazzi.RoborazziExtension> {
        outputDir.set(layout.projectDirectory.dir("src/test/snapshots"))
    }
}
val hasCoreTestFixtures =
    !isImportBuild && rootProject.layout.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory
val hasWorldTestFixtures =
    !isImportBuild && rootProject.layout.projectDirectory.dir("world/src/testFixtures").asFile.isDirectory
val hasAppTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory
val hasAppBenchmarkTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/benchmarkTest/kotlin").asFile.isDirectory
val hasAndroidTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/androidTest").asFile.isDirectory
val hasAnyUnitTestSources = hasAppTestSources || hasAppBenchmarkTestSources
val nativeTexcompTestSource = layout.projectDirectory.file("src/test/cpp/linkpoint_texcomp_test.cpp")
val hasNativeTexcompTestSource =
    !isImportBuild && nativeTexcompTestSource.asFile.isFile
val nativeJ2kTestSource = layout.projectDirectory.file("src/test/cpp/linkpoint_j2k_test.cpp")
val nativeJ2kCorpusDir = rootProject.layout.projectDirectory.dir("core/src/test/resources/j2k")
val hasNativeJ2kTestSource =
    !isImportBuild && nativeJ2kTestSource.asFile.isFile && nativeJ2kCorpusDir.asFile.isDirectory
val nativeVorbisTestSource = layout.projectDirectory.file("src/test/cpp/linkpoint_vorbis_test.cpp")
val hasNativeVorbisTestSource =
    !isImportBuild && nativeVorbisTestSource.asFile.isFile
val filamentMaterialsSourceDir = rootProject.layout.projectDirectory.dir("materials")
val compileMaterialsScript = rootProject.layout.projectDirectory.file("tools/compile_materials.sh")
val setupFilamentMatcScript = rootProject.layout.projectDirectory.file("tools/ci/setup_filament_matc.sh")
val matcSha256Manifest = rootProject.layout.projectDirectory.file("tools/ci/filament_matc.sha256")
val hasFilamentMaterialSources =
    filamentMaterialsSourceDir.asFile.isDirectory &&
        compileMaterialsScript.asFile.isFile &&
        matcSha256Manifest.asFile.isFile

@org.gradle.api.tasks.CacheableTask
abstract class CompileFilamentMaterialsTask
@javax.inject.Inject
constructor(
    private val execOperations: org.gradle.process.ExecOperations,
) : org.gradle.api.DefaultTask() {
    @get:org.gradle.work.Incremental
    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val materialsDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val compileScript: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.Optional
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val setupScript: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val matcManifestFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.Input
    abstract val filamentVersion: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val autoInstallMatc: org.gradle.api.provider.Property<Boolean>

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputDir: org.gradle.api.file.DirectoryProperty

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
            throw org.gradle.api.GradleException(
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
                execOperations.exec {
                    commandLine("bash", setupFile.absolutePath)
                    environment("FILAMENT_INSTALL_DIR", installDir)
                    isIgnoreExitValue = true
                }
            if (installResult.exitValue == 0 && cachedMatc.isFile && cachedMatc.canExecute()) {
                return cachedMatc
            }
            throw org.gradle.api.GradleException(
                "Automatic Filament 'matc' (v$version) setup via '${setupFile.absolutePath}' failed " +
                    "(exit code ${installResult.exitValue}). " +
                    "Verify network access or pre-install matc and set MATC=/path/to/filament/bin/$exeName.",
            )
        }

        throw org.gradle.api.GradleException(
            "Filament 'matc' binary (v$version) was not found in MATC, PATH, or cached at '${cachedMatc.absolutePath}'.\n" +
                "To install the pinned matc toolchain:\n" +
                "  - Linux: run `./tools/ci/setup_filament_matc.sh`\n" +
                "  - macOS/Windows/Linux: download Filament v$version from " +
                "https://github.com/google/filament/releases/tag/v$version and set MATC=/path/to/filament/bin/$exeName " +
                "or add it to PATH.",
        )
    }

    @org.gradle.api.tasks.TaskAction
    fun compile(inputChanges: org.gradle.work.InputChanges) {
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

                for (change in inputChanges.getFileChanges(materialsDir)) {
                    if (change.fileType == org.gradle.api.file.FileType.DIRECTORY) continue
                    val normalizedPath = change.normalizedPath
                    val file = change.file
                    when {
                        '/' !in normalizedPath && file.extension == "mat" -> {
                            if (change.changeType == org.gradle.work.ChangeType.REMOVED) {
                                File(out, "${file.nameWithoutExtension}.filamat").delete()
                            } else {
                                dirtyMatFiles += file
                            }
                        }

                        normalizedPath.startsWith("include/") -> {
                            changedIncludes += normalizedPath.removePrefix("include/")
                        }
                    }
                }

                if (changedIncludes.isNotEmpty()) {
                    val includeDirectiveRegex = Regex("""^\s*//!include\s+(\S+)\s*$""")
                    materialsRoot
                        .listFiles { f -> f.isFile && f.extension == "mat" }
                        .orEmpty()
                        .forEach { matFile ->
                            val referencesChangedInclude =
                                matFile.useLines { lines ->
                                    lines.any { line ->
                                        val match = includeDirectiveRegex.matchEntire(line)
                                        match != null && match.groupValues[1].trim('"') in changedIncludes
                                    }
                                }
                            if (referencesChangedInclude) {
                                dirtyMatFiles += matFile
                            }
                        }
                }

                if (dirtyMatFiles.isEmpty()) {
                    return
                }
                dirtyMatFiles.toList()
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
            execOperations.exec {
                commandLine(command)
                environment("MATC", matcBinary.absolutePath)
                environment("SRC_DIR", materialsRoot.absolutePath)
                environment("OUT_DIR", out.absolutePath)
                isIgnoreExitValue = true
            }
        if (result.exitValue != 0) {
            throw org.gradle.api.GradleException(
                "Filament material compilation failed (exit code ${result.exitValue}) using '${matcBinary.absolutePath}'.",
            )
        }
    }
}

@org.gradle.work.DisableCachingByDefault(because = "Copies locally compiled .filamat files into variant assets.")
abstract class StageFilamentMaterialsAssetsTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val compiledMaterialsDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputAssetsDir: org.gradle.api.file.DirectoryProperty

    @org.gradle.api.tasks.TaskAction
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

val compileFilamentMaterials =
    if (hasFilamentMaterialSources) {
        tasks.register<CompileFilamentMaterialsTask>("compileFilamentMaterials") {
            group = "build"
            description = "Compiles Filament .mat shader sources into mobile .filamat bundles using pinned matc."
            materialsDir.set(filamentMaterialsSourceDir)
            compileScript.set(compileMaterialsScript)
            if (setupFilamentMatcScript.asFile.isFile) {
                setupScript.set(setupFilamentMatcScript)
            }
            matcManifestFile.set(matcSha256Manifest)
            filamentVersion.set(libs.versions.filament)
            autoInstallMatc.set(
                providers
                    .gradleProperty("linkpoint.autoInstallMatc")
                    .map { it.equals("true", ignoreCase = true) }
                    .orElse(true),
            )
            outputDir.set(layout.buildDirectory.dir("generated/assets/materials"))
        }
    } else {
        null
    }

class GeneratedMaterialsDirArgProvider(
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val materialsDir: Provider<java.io.File>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dlinkpoint.generated.materials.dir=${materialsDir.get().absolutePath}",
    )
}

@org.gradle.api.tasks.CacheableTask
abstract class GenerateAppFunctionsSchemaTask
@javax.inject.Inject
constructor(
    private val execOperations: org.gradle.process.ExecOperations,
) : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.Classpath
    abstract val generatorClasspath: org.gradle.api.file.ConfigurableFileCollection

    @get:org.gradle.api.tasks.Input
    abstract val mainClassName: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val assetFileName: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputAssetsDir: org.gradle.api.file.DirectoryProperty

    @org.gradle.api.tasks.TaskAction
    fun generate() {
        val outDir = outputAssetsDir.get().asFile
        outDir.mkdirs()
        val outFile = outDir.resolve(assetFileName.get())
        val result =
            execOperations.javaexec {
                classpath(generatorClasspath)
                mainClass.set(mainClassName.get())
                args(outFile.absolutePath)
                isIgnoreExitValue = true
            }
        if (result.exitValue != 0 || !outFile.isFile || outFile.length() == 0L) {
            throw org.gradle.api.GradleException(
                "AppFunctions XML schema generation failed (exit code ${result.exitValue}) for '${outFile.absolutePath}'.",
            )
        }
    }
}

@org.gradle.work.DisableCachingByDefault(because = "Copies locally generated AppFunctions XML schema into variant assets.")
abstract class StageAppFunctionsSchemaAssetsTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val generatedSchemaDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.Input
    abstract val assetFileName: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.OutputDirectory
    abstract val outputAssetsDir: org.gradle.api.file.DirectoryProperty

    @org.gradle.api.tasks.TaskAction
    fun stage() {
        val fileName = assetFileName.get()
        val srcFile = generatedSchemaDir.get().asFile.resolve(fileName)
        if (!srcFile.isFile || srcFile.length() == 0L) {
            throw org.gradle.api.GradleException(
                "Generated AppFunctions XML schema asset is missing or empty at '${srcFile.absolutePath}'.",
            )
        }
        val dstDir = outputAssetsDir.get().asFile
        dstDir.deleteRecursively()
        dstDir.mkdirs()
        srcFile.copyTo(dstDir.resolve(fileName), overwrite = true)
    }
}

val appFunctionsGeneratorClasspath =
    configurations.create("appFunctionsGeneratorClasspath") {
        isCanBeConsumed = false
        isCanBeResolved = true
    }

val generateAppFunctionsSchema =
    tasks.register<GenerateAppFunctionsSchemaTask>("generateAppFunctionsSchema") {
        group = "build"
        description = "Generates Android 17 platform AppFunctions XML schema asset from McpCatalog.TOOLS."
        generatorClasspath.from(appFunctionsGeneratorClasspath)
        mainClassName.set("app.linkpoint.core.mcp.McpAppFunctionsSchemaGeneratorCli")
        assetFileName.set("app_functions_v2.xml")
        outputAssetsDir.set(layout.buildDirectory.dir("generated/assets/appFunctionsSchema"))
    }

val robolectricSdk =
    if (hasAnyUnitTestSources) {
        configurations.create("robolectricSdk") {
            isCanBeConsumed = false
            isCanBeResolved = true
        }
    } else {
        null
    }

val prepareRobolectricDependencies =
    robolectricSdk?.let { sdkConfig ->
        tasks.register<Sync>("prepareRobolectricDependencies") {
            from(sdkConfig)
            into(layout.buildDirectory.dir("robolectric-deps"))
        }
    }

class RobolectricOfflineArgProvider(
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val dependencyDir: Provider<java.io.File>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Drobolectric.offline=true",
        "-Drobolectric.dependency.dir=${dependencyDir.get().absolutePath}",
    )
}

class BenchmarkReportDirArgProvider(
    @get:Internal
    val reportDir: Provider<Directory>,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dlinkpoint.benchmark.reportDir=${reportDir.get().asFile.absolutePath}",
    )
}

android {
    namespace = "app.linkpoint.viewer"
    compileSdk = 37
    ndkVersion = "28.2.13676358"

    fun readDotEnvValue(
        dotEnvText: String?,
        key: String,
    ): String? {
        if (dotEnvText.isNullOrEmpty()) return null
        return dotEnvText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) {
                    null
                } else {
                    val k = line.substring(0, idx).trim()
                    val v =
                        line
                            .substring(idx + 1)
                            .trim()
                            .removeSurrounding("\"")
                            .removeSurrounding("'")
                    k to v
                }
            }.firstOrNull { it.first == key }
            ?.second
    }

    fun escapeBuildConfigString(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    val dotEnvText =
        providers.fileContents(rootProject.layout.projectDirectory.file(".env")).asText.orNull
            ?: providers.fileContents(layout.projectDirectory.file(".env")).asText.orNull

    defaultConfig {
        applicationId = "app.linkpoint.viewer"
        minSdk = 29
        targetSdk = 37
        // Keep defaultConfig version fields static so BuildConfig stays stable
        // and Gradle configuration/compilation caches are reused across CI runs.
        // Per-run release versions are injected lazily into release variant
        // outputs via androidComponents below.
        versionCode = 1
        versionName = "2.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val bugReportEndpoint =
            (
                providers.gradleProperty("bugReportEndpoint").orNull?.takeIf { it.isNotBlank() }
                    ?: providers.environmentVariable("BUG_REPORT_ENDPOINT").orNull?.takeIf { it.isNotBlank() }
                    ?: readDotEnvValue(dotEnvText, "BUG_REPORT_ENDPOINT")?.takeIf { it.isNotBlank() }
                    ?: "https://bug-report-endpoint.kalaeon.workers.dev/report"
                ).trim()
        buildConfigField("String", "BUG_REPORT_ENDPOINT", escapeBuildConfigString(bugReportEndpoint))

        val ccachePath =
            (
                providers.gradleProperty("linkpoint.ccachePath").orNull?.takeIf { it.isNotBlank() }
                    ?: providers.environmentVariable("CCACHE_PATH").orNull?.takeIf { it.isNotBlank() }
                )?.trim()
        if (!ccachePath.isNullOrEmpty()) {
            externalNativeBuild {
                cmake {
                    arguments +=
                        listOf(
                            "-DCMAKE_C_COMPILER_LAUNCHER=$ccachePath",
                            "-DCMAKE_CXX_COMPILER_LAUNCHER=$ccachePath",
                        )
                }
            }
        }
    }

    val hasDebugSigning = project.extra["linkpointHasDebugSigning"] as Boolean
    val debugKeystoreFile = project.extra["linkpointDebugKeystoreFile"] as File?
    val debugKeystorePassword = project.extra["linkpointDebugKeystorePassword"] as String?
    val debugKeyAlias = project.extra["linkpointDebugKeyAlias"] as String?
    val debugKeyPassword = project.extra["linkpointDebugKeyPassword"] as String?

    val hasReleaseSigning = project.extra["linkpointHasReleaseSigning"] as Boolean
    val releaseKeystoreFile = project.extra["linkpointReleaseKeystoreFile"] as File?
    val releaseStorePassword = project.extra["linkpointReleaseStorePassword"] as String?
    val releaseKeyAlias = project.extra["linkpointReleaseKeyAlias"] as String?
    val releaseKeyPassword = project.extra["linkpointReleaseKeyPassword"] as String?

    signingConfigs {
        if (hasDebugSigning) {
            getByName("debug") {
                storeFile = debugKeystoreFile
                storePassword = debugKeystorePassword
                keyAlias = debugKeyAlias
                keyPassword = debugKeyPassword
            }
        }
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    val supportedNdkAbis = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
    val rawDebugAbis = providers.gradleProperty("linkpoint.debugAbis").orNull
    val explicitDebugAbis =
        if (rawDebugAbis == null) {
            null
        } else {
            val parsed =
                rawDebugAbis
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            if (parsed.isEmpty()) {
                throw org.gradle.api.GradleException(
                    "linkpoint.debugAbis must specify at least one supported ABI " +
                        "(${supportedNdkAbis.sorted().joinToString(", ")}).",
                )
            }
            val invalid = parsed.filterNot { it in supportedNdkAbis }
            if (invalid.isNotEmpty()) {
                throw org.gradle.api.GradleException(
                    "Unsupported ABI(s) in linkpoint.debugAbis: ${invalid.joinToString(", ")}. " +
                        "Supported ABIs: ${supportedNdkAbis.sorted().joinToString(", ")}.",
                )
            }
            parsed
        }
    val injectedBuildAbi =
        providers
            .gradleProperty("android.injected.build.abi")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    val debugAbis =
        explicitDebugAbis
            ?: if (injectedBuildAbi == null) {
                listOf("arm64-v8a", "x86_64")
            } else {
                emptyList()
            }
    val rawBenchmarkAbis = providers.gradleProperty("linkpoint.benchmarkAbis").orNull
    val explicitBenchmarkAbis =
        if (rawBenchmarkAbis == null) {
            null
        } else {
            val parsed =
                rawBenchmarkAbis
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            if (parsed.isEmpty()) {
                throw org.gradle.api.GradleException(
                    "linkpoint.benchmarkAbis must specify at least one supported ABI " +
                        "(${supportedNdkAbis.sorted().joinToString(", ")}).",
                )
            }
            val invalid = parsed.filterNot { it in supportedNdkAbis }
            if (invalid.isNotEmpty()) {
                throw org.gradle.api.GradleException(
                    "Unsupported ABI(s) in linkpoint.benchmarkAbis: ${invalid.joinToString(", ")}. " +
                        "Supported ABIs: ${supportedNdkAbis.sorted().joinToString(", ")}.",
                )
            }
            parsed
        }
    val benchmarkAbis =
        explicitBenchmarkAbis
            ?: if (injectedBuildAbi == null) {
                listOf("arm64-v8a", "x86_64")
            } else {
                emptyList()
            }

    buildTypes {
        debug {
            // Debug / AI Studio builds carry the ingest key when it is
            // explicitly configured (-PdebugBugReportKey, BUG_REPORT_KEY env,
            // or .env) via post-compile manifest metadata (androidComponents
            // below) so emulator bug reports upload without mutating
            // BuildConfig or invalidating compilation caches. CI verify never
            // passes the secret, so CI-built debug artifacts stay blank, and
            // AutoBugReporter's test-runtime guard blocks remote uploads from
            // unit tests even when a key is configured locally.
            isPseudoLocalesEnabled = true
            if (debugAbis.isNotEmpty()) {
                ndk {
                    // Restrict debug/import native CMake (OpenJPEG, texcomp, voice APM) builds
                    // to modern 64-bit device & emulator ABIs by default instead of compiling
                    // all 4 NDK ABIs. Override with -Plinkpoint.debugAbis=<abi1,abi2>; Android
                    // Studio single-ABI deploys (android.injected.build.abi) pass through untouched.
                    //noinspection ChromeOsAbiSupport
                    abiFilters += debugAbis
                }
            }
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            // BUG_REPORT_KEY is stamped post-compile into merged manifest
            // metadata via androidComponents below so release BuildConfig and
            // Kotlin compilation outputs hit FROM-CACHE across verify/publish.
            // Joe's directive (Dec 15, 2026): do NOT minify the shipped
            // app. R8 kept stripping components the app needs at startup
            // (#577 Room WorkDatabase_Impl; 2.0.484 ML Kit registrars),
            // killing release builds before splash. Keep rules are not
            // the fix; minification stays off.
            isMinifyEnabled = false
            isShrinkResources = false
            ndk {
                // Release APKs intentionally ship ARM ABIs only (verified by
                // tools/ci/verify_apk_native_alignment.py); ChromeOS runs ARM
                // binaries via binary translation.
                //noinspection ChromeOsAbiSupport
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
                debugSymbolLevel = "FULL"
            }
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        if (!isImportBuild) {
            create("benchmark") {
                initWith(getByName("release"))
                signingConfig = signingConfigs.getByName("debug")
                matchingFallbacks += listOf("release")
                isDebuggable = false
                // Respect the repository no-R8 build policy (Dec 15, 2026 directive).
                isMinifyEnabled = false
                isShrinkResources = false
                ndk {
                    // Override release ARM-only ABIs so benchmark builds target
                    // arm64-v8a physical devices and x86_64 managed emulators by
                    // default; Android Studio single-ABI deploys
                    // (android.injected.build.abi) pass through untouched.
                    abiFilters.clear()
                    if (benchmarkAbis.isNotEmpty()) {
                        //noinspection ChromeOsAbiSupport
                        abiFilters += benchmarkAbis
                    }
                    // Override debugSymbolLevel = "FULL" inherited from release so
                    // benchmark builds skip full native symbol extraction.
                    debugSymbolLevel = "NONE"
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        generateLocaleConfig = true
    }
    packaging {
        dex {
            // Compress unminified classes*.dex inside the APK (saves ~69 MiB
            // while keeping isMinifyEnabled = false per the no-R8 policy).
            useLegacyPackaging = true
        }
        jniLibs {
            // Keep native .so libraries uncompressed for 16 KB ELF page alignment
            // (enforced by tools/ci/verify_apk_native_alignment.py).
            useLegacyPackaging = false
        }
        resources {
            excludes +=
                setOf(
                    "/META-INF/{AL2.0,LGPL2.1}",
                    "META-INF/LICENSE*",
                    "META-INF/NOTICE*",
                    "META-INF/DEPENDENCIES",
                    "META-INF/*.txt",
                    "META-INF/com.android.tools/**",
                    "DebugProbesKt.bin",
                )
        }
    }
    bundle {
        language {
            // Keep all language resources packaged so the in-app language picker works
            // offline without Play Core dynamic language splits.
            enableSplit = false
        }
    }
    sourceSets {
        if (hasAppBenchmarkTestSources) {
            getByName("test") {
                kotlin.directories.add("src/benchmarkTest/kotlin")
            }
        }
    }

    fun resolveConfiguredMaxTestForks(moduleProp: String): Int? {
        val raw =
            providers.gradleProperty(moduleProp).orNull
                ?: providers.gradleProperty("linkpoint.maxTestForks").orNull
                ?: return null
        val trimmed = raw.trim()
        val parsed =
            trimmed.toIntOrNull()
                ?: throw org.gradle.api.GradleException(
                    "Invalid integer value '$raw' for $moduleProp / linkpoint.maxTestForks.",
                )
        if (parsed < 1) {
            throw org.gradle.api.GradleException(
                "$moduleProp / linkpoint.maxTestForks must be >= 1, got $parsed.",
            )
        }
        return parsed
    }

    fun resolveConfiguredUnitTestTimeoutMinutes(defaultMinutes: Long = 15L): Long {
        val raw =
            providers.gradleProperty("linkpoint.unitTestTimeoutMinutes").orNull
                ?: return defaultMinutes
        val trimmed = raw.trim()
        val parsed =
            trimmed.toLongOrNull()
                ?: throw org.gradle.api.GradleException(
                    "Invalid integer value '$raw' for linkpoint.unitTestTimeoutMinutes.",
                )
        if (parsed < 1L) {
            throw org.gradle.api.GradleException(
                "linkpoint.unitTestTimeoutMinutes must be >= 1, got $parsed.",
            )
        }
        return parsed
    }

    // Keep Robolectric unit test workers inside an 8 GB container memory budget
    // alongside the Gradle (-Xmx5120m) and Kotlin (-Xmx4g) daemons. On <= 10 GiB
    // containers, two parallel -Xmx2g Robolectric workers exceeded 5.4 GiB RSS
    // alone (6.81 GiB container cgroup peak with swap thrashing). Default to 1
    // worker fork on memory-constrained hosts (evaluated at execution time so
    // host CPU/RAM values are not baked into the configuration cache), cap
    // larger hosts at defaultCap (2), and allow explicit override via
    // -Plinkpoint.appTestMaxParallelForks=<N> or -Plinkpoint.maxTestForks=<N>.
    // Metaspace cap raised 512m -> 1024m and forkEvery=100 added 2026-12-20
    // after both CI executors died with OutOfMemoryError: Metaspace at 4,889
    // tests / 797 app test files (Robolectric sandbox classloaders are cached
    // for the life of each fork). After standardizing Robolectric @Config
    // defaults in app/src/test/resources/robolectric.properties (<= 20 distinct
    // @Config combinations, enforced by RobolectricConfigGuardrailTest),
    // forkEvery was raised 100 -> 300 on 2026-12-21 (3 worker forks for 843 app
    // test files / 7,119 tests; verified via verify_gradle_memory_budget.py +
    // jstat: 3.78 GiB testDebugUnitTest peak RSS / 0 MiB swap, 492.6 MiB peak
    // worker Metaspace used / 504.3 MiB committed vs 1024m cap, 5.83 GiB
    // overall peak RSS across compile+test+lint vs 7.20 GiB budget). Heap stays
    // 1536m (no heap OOM observed).
    val appTestDefaultMaxForksCap = 2
    val configuredAppTestMaxParallelForks = resolveConfiguredMaxTestForks("linkpoint.appTestMaxParallelForks")
    val appUnitTestTimeoutMinutes = resolveConfiguredUnitTestTimeoutMinutes()
    val appTestMaxHeapSize =
        providers
            .gradleProperty("linkpoint.appTestMaxHeapSize")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "1536m"

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.enabled = hasAppTestSources
            test.exclude("**/*BenchmarkTest.class")
            test.maxHeapSize = appTestMaxHeapSize
            test.forkEvery = 300
            test.timeout.set(Duration.ofMinutes(appUnitTestTimeoutMinutes))
            val defaultCap = appTestDefaultMaxForksCap
            if (configuredAppTestMaxParallelForks != null) {
                test.maxParallelForks = configuredAppTestMaxParallelForks
            } else {
                test.doFirst(
                    org.gradle.api.Action<Task> {
                        val containerTotalMemoryBytes =
                            (ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean)
                                ?.totalMemorySize
                                ?: 0L
                        val isMemoryConstrainedHost =
                            containerTotalMemoryBytes in 1L..(10L * 1024L * 1024L * 1024L)
                        (this as Test).maxParallelForks =
                            if (isMemoryConstrainedHost) {
                                1
                            } else {
                                (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, defaultCap)
                            }
                    },
                )
            }
            test.jvmArgs(
                "-XX:MaxMetaspaceSize=1024m",
                "-XX:+UseG1GC",
                "-XX:SoftRefLRUPolicyMSPerMB=50",
            )
            prepareRobolectricDependencies?.let { robolectricTask ->
                test.dependsOn(robolectricTask)
                test.jvmArgumentProviders.add(
                    RobolectricOfflineArgProvider(
                        robolectricTask.map { it.destinationDir },
                    ),
                )
            }
            test.testLogging {
                events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
                exceptionFormat = TestExceptionFormat.FULL
                showExceptions = true
                showCauses = true
                showStackTraces = true
            }
        }
        if (hasAndroidTestSources) {
            managedDevices {
                localDevices {
                    create("pixel6Api34Atd") {
                        device = "Pixel 6"
                        apiLevel = 34
                        systemImageSource = "aosp-atd"
                        // Explicit ABI: without it the AGP 9.5 managed-device setup
                        // task queries an unset testedAbi provider and dies with
                        // MissingValueException before the emulator even starts
                        // (Publish #588-#590), blocking every release.
                        testedAbi = "x86_64"
                    }
                }
            }
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        // Exclude unit/instrumentation test sources from Android Lint (test code is
        // validated by Kotlin compilation, unit tests, and Spotless), aligning
        // :app:lintDebug scope with :app:lintRelease and reducing lint time and memory.
        ignoreTestSources = true
        // Release APKs intentionally ship ARM ABIs only (arm64-v8a, armeabi-v7a),
        // enforced by tools/ci/verify_apk_native_alignment.py.
        informational += "ChromeOsAbiSupport"
        informational += "LintBaseline"
        informational += "ObsoleteLintCustomCheck"
        error += "LintBaselineFixed"
    }
}

if (isImportBuild) {
    tasks.matching { it.name.startsWith("lint") }.configureEach {
        enabled = false
    }
}

abstract class LintAnalysisLimiter : BuildService<BuildServiceParameters.None>

val lintAnalysisLimiter =
    gradle.sharedServices.registrations.findByName("appLintAnalysisLimiter")?.service
        ?: gradle.sharedServices.registerIfAbsent("appLintAnalysisLimiter", LintAnalysisLimiter::class.java) {
            maxParallelUsages.set(1)
        }

tasks.matching { it.name.startsWith("lintAnalyze") || it.name.startsWith("lintReport") }.configureEach {
    usesService(lintAnalysisLimiter)
}

// Serialize :app Kotlin compilations (debug / benchmark / release / unit-test /
// androidTest variants). Publish #635 instrumentation ran compileDebugKotlin and
// compileBenchmarkKotlin in parallel (org.gradle.parallel=true) and both died with
// Kotlin daemon OutOfMemoryError: Java heap space at -Xmx4g, while the same
// compileDebugKotlin alone in the unit job succeeded. One compile at a time keeps
// the daemon heap budget in gradle.properties valid without raising it.
abstract class KotlinCompileLimiter : BuildService<BuildServiceParameters.None>

val kotlinCompileLimiter =
    gradle.sharedServices.registrations.findByName("appKotlinCompileLimiter")?.service
        ?: gradle.sharedServices.registerIfAbsent("appKotlinCompileLimiter", KotlinCompileLimiter::class.java) {
            maxParallelUsages.set(1)
        }

tasks.matching { it.name.startsWith("compile") && it.name.endsWith("Kotlin") }.configureEach {
    usesService(kotlinCompileLimiter)
}

abstract class StampReleaseManifestTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val updatedManifest: RegularFileProperty

    @get:Input
    abstract val versionCode: Property<Int>

    @get:Input
    abstract val versionName: Property<String>

    @TaskAction
    fun stamp() {
        val code = versionCode.get()
        val name = versionName.get()
        var manifest = mergedManifest.get().asFile.readText(Charsets.UTF_8)
        manifest =
            manifest.replace(
                Regex("android:versionCode=\"[^\"]*\""),
                "android:versionCode=\"$code\"",
            )
        manifest =
            manifest.replace(
                Regex("android:versionName=\"[^\"]*\""),
                Regex.escapeReplacement("android:versionName=\"$name\""),
            )
        val outFile = updatedManifest.get().asFile
        outFile.parentFile?.mkdirs()
        outFile.writeText(manifest, Charsets.UTF_8)
    }
}

@org.gradle.work.DisableCachingByDefault(
    because = "Stamps optional BUG_REPORT_KEY secret into the merged manifest; outputs must not enter shared Gradle build caches.",
)
abstract class StampManifestBugReportKeyTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val updatedManifest: RegularFileProperty

    @get:Input
    abstract val bugReportKey: Property<String>

    @TaskAction
    fun stamp() {
        val key = normalizeBugReportKey(bugReportKey.get())
        var manifest = mergedManifest.get().asFile.readText(Charsets.UTF_8)
        manifest =
            manifest.replace(
                Regex(
                    """\s*<meta-data\b[^>]*android:name="app\.linkpoint\.viewer\.BUG_REPORT_KEY"[^>]*/>""",
                ),
                "",
            )
        if (key.isNotEmpty()) {
            val closingTag = "</application>"
            val insertIdx = manifest.lastIndexOf(closingTag)
            check(insertIdx >= 0) {
                "Merged manifest is missing $closingTag closing tag"
            }
            val escapedKey = escapeXmlAttribute(key)
            val metaDataElement =
                "\n        <meta-data\n" +
                    "            android:name=\"app.linkpoint.viewer.BUG_REPORT_KEY\"\n" +
                    "            android:value=\"$escapedKey\" />\n    "
            manifest =
                buildString(manifest.length + metaDataElement.length) {
                    append(manifest, 0, insertIdx)
                    append(metaDataElement)
                    append(manifest, insertIdx, manifest.length)
                }
        }
        val outFile = updatedManifest.get().asFile
        outFile.parentFile?.mkdirs()
        outFile.writeText(manifest, Charsets.UTF_8)
    }

    companion object {
        fun readDotEnvValue(
            dotEnvText: String?,
            key: String,
        ): String? {
            if (dotEnvText.isNullOrEmpty()) return null
            return dotEnvText
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) {
                        null
                    } else {
                        val k = line.substring(0, idx).trim()
                        val v =
                            line
                                .substring(idx + 1)
                                .trim()
                                .removeSurrounding("\"")
                                .removeSurrounding("'")
                        k to v
                    }
                }.firstOrNull { it.first == key }
                ?.second
        }

        fun normalizeBugReportKey(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            return if (trimmed == "BUG_REPORT_KEY_DEFAULT_VALUE") "" else trimmed
        }

        fun escapeXmlAttribute(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    '\r' -> append("&#13;")
                    '\n' -> append("&#10;")
                    '\t' -> append("&#9;")
                    else -> append(ch)
                }
            }
        }
    }
}

val releaseVersionCode =
    providers
        .environmentVariable("LINKPOINT_VERSION_CODE")
        .orElse(providers.gradleProperty("linkpointVersionCode"))
        .map { it.toIntOrNull() ?: 1 }
        .orElse(1)
val releaseVersionName =
    providers
        .environmentVariable("LINKPOINT_VERSION_NAME")
        .orElse(providers.gradleProperty("linkpointVersionName"))
        .orElse("2.0.0")
val dotEnvBugReportKey =
    providers
        .fileContents(rootProject.layout.projectDirectory.file(".env"))
        .asText
        .orElse(providers.fileContents(layout.projectDirectory.file(".env")).asText)
        .map { StampManifestBugReportKeyTask.readDotEnvValue(it, "BUG_REPORT_KEY").orEmpty() }
        .filter { it.isNotBlank() }
val debugBugReportKeyProvider =
    providers
        .gradleProperty("debugBugReportKey")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("BUG_REPORT_KEY").filter { it.isNotBlank() })
        .orElse(dotEnvBugReportKey)
        .orElse("")
        .map(StampManifestBugReportKeyTask::normalizeBugReportKey)
val releaseBugReportKeyProvider =
    providers
        .gradleProperty("bugReportKey")
        .filter { it.isNotBlank() }
        .orElse(providers.environmentVariable("BUG_REPORT_KEY").filter { it.isNotBlank() })
        .orElse(dotEnvBugReportKey)
        .orElse("")
        .map(StampManifestBugReportKeyTask::normalizeBugReportKey)

androidComponents {
    onVariants { variant ->
        val stageTaskName =
            "stage${variant.name.replaceFirstChar { it.uppercaseChar() }}AppFunctionsSchemaAssets"
        val stageTask =
            tasks.register<StageAppFunctionsSchemaAssetsTask>(stageTaskName) {
                generatedSchemaDir.set(generateAppFunctionsSchema.flatMap { it.outputAssetsDir })
                assetFileName.set(generateAppFunctionsSchema.flatMap { it.assetFileName })
            }
        variant.sources.assets?.addGeneratedSourceDirectory(
            stageTask,
            StageAppFunctionsSchemaAssetsTask::outputAssetsDir,
        )
    }
    if (compileFilamentMaterials != null) {
        onVariants { variant ->
            val stageTaskName =
                "stage${variant.name.replaceFirstChar { it.uppercaseChar() }}FilamentMaterialsAssets"
            val stageTask =
                tasks.register<StageFilamentMaterialsAssetsTask>(stageTaskName) {
                    compiledMaterialsDir.set(compileFilamentMaterials.flatMap { it.outputDir })
                }
            variant.sources.assets?.addGeneratedSourceDirectory(
                stageTask,
                StageFilamentMaterialsAssetsTask::outputAssetsDir,
            )
        }
    }
    if (isImportBuild) {
        onVariants(selector().withBuildType("debug")) { variant ->
            // Compress native .so libraries inside import-build debug APKs (~103 MiB
            // smaller) so cloud streaming emulators can download and install
            // app-debug.apk reliably, while keeping release jniLibs uncompressed
            // for 16 KB ELF page alignment.
            variant.packaging.jniLibs.useLegacyPackaging.set(true)
        }
    }
    onVariants(selector().withBuildType("debug")) { variant ->
        val keyTaskName = "stamp${variant.name.replaceFirstChar { it.uppercaseChar() }}ManifestBugReportKey"
        val keyTask =
            tasks.register<StampManifestBugReportKeyTask>(keyTaskName) {
                bugReportKey.set(debugBugReportKeyProvider)
            }
        variant.artifacts
            .use(keyTask)
            .wiredWithFiles(
                StampManifestBugReportKeyTask::mergedManifest,
                StampManifestBugReportKeyTask::updatedManifest,
            ).toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
    }
    onVariants(selector().withBuildType("release")) { variant ->
        // Release ships ARM ABIs only (see release abiFilters above), but
        // abiFilters alone can retain prebuilt x86/x86_64 .so files from
        // dependency AARs (Filament, WebRTC, ML Kit translate): the shipped
        // 2.0.492 APK carried 89.7 MB of x86+x86_64 libs. Exclude them at
        // packaging time for the release variant only, so debug/benchmark
        // x86_64 emulator builds keep their native libraries. Harmless if
        // abiFilters already filtered them (patterns match nothing).
        variant.packaging.jniLibs.excludes.addAll(
            "**/x86/*.so",
            "**/x86_64/*.so",
            "lib/x86/**",
            "lib/x86_64/**",
        )
        val taskName = "stamp${variant.name.replaceFirstChar { it.uppercaseChar() }}ManifestVersion"
        val stampTask =
            tasks.register<StampReleaseManifestTask>(taskName) {
                versionCode.set(releaseVersionCode)
                versionName.set(releaseVersionName)
            }
        variant.artifacts
            .use(stampTask)
            .wiredWithFiles(
                StampReleaseManifestTask::mergedManifest,
                StampReleaseManifestTask::updatedManifest,
            ).toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
        val keyTaskName = "stamp${variant.name.replaceFirstChar { it.uppercaseChar() }}ManifestBugReportKey"
        val keyTask =
            tasks.register<StampManifestBugReportKeyTask>(keyTaskName) {
                bugReportKey.set(releaseBugReportKeyProvider)
            }
        variant.artifacts
            .use(keyTask)
            .wiredWithFiles(
                StampManifestBugReportKeyTask::mergedManifest,
                StampManifestBugReportKeyTask::updatedManifest,
            ).toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":world"))
    add("appFunctionsGeneratorClasspath", project(path = ":core", configuration = "mcpSchemaRuntimeElements"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.tracing)
    implementation(libs.androidx.appsearch)
    implementation(libs.androidx.appsearch.platform.storage)
    implementation(libs.androidx.appsearch.local.storage)
    annotationProcessor(libs.androidx.appsearch.compiler)
    implementation(libs.androidx.core.telecom)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.window)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.filament.android)
    implementation(libs.filamat.android)
    implementation(libs.stream.webrtc.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    implementation(libs.mlkit.language.id)
    implementation(libs.mlkit.translate)
    implementation(libs.mlkit.smart.reply)
    implementation(libs.mlkit.genai.summarization)
    implementation(libs.mlkit.pose.detection)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.zxing.core)
    implementation(libs.play.services.code.scanner)
    implementation(libs.play.services.wearable)
    if (hasAnyUnitTestSources) {
        testImplementation(libs.junit)
        testImplementation(libs.kotlinx.coroutines.test)
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        if (hasWorldTestFixtures) {
            testImplementation(testFixtures(project(":world")))
        }
        testImplementation(platform(libs.compose.bom))
        testImplementation(libs.robolectric)
        testImplementation(libs.roborazzi)
        testImplementation(libs.roborazzi.compose)
        testImplementation(libs.roborazzi.junit.rule)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        testImplementation(libs.compose.ui.test.junit4)
        "robolectricSdk"(libs.robolectric.android.all)
    }
    if (hasAnyUnitTestSources || hasAndroidTestSources) {
        debugImplementation(platform(libs.compose.bom))
        debugImplementation(libs.compose.ui.test.manifest)
    }
    if (hasAndroidTestSources) {
        androidTestImplementation(platform(libs.compose.bom))
        androidTestImplementation(libs.junit)
        androidTestImplementation(libs.kotlinx.coroutines.test)
        androidTestImplementation(libs.androidx.test.core.ktx)
        androidTestImplementation(libs.androidx.test.ext.junit)
        androidTestImplementation(libs.androidx.test.runner)
        androidTestImplementation(libs.androidx.test.rules)
        androidTestImplementation(libs.compose.ui.test.junit4)
        // Expose WorkManager (already pulled in transitively by androidx.glance:glance-appwidget)
        // to androidTest so StartupSmokeInstrumentationTest can verify WorkDatabase_Impl.
        androidTestImplementation(libs.androidx.work.runtime) {
            isTransitive = false
        }
    }
}

// Kotlin 2.4 removed the legacy android.kotlinOptions String jvmTarget
// (a hard script-compilation error, CI Dec 1, 2026); the compilerOptions
// DSL is the replacement, matching core/ and mockgrid/.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(
        rootProject.layout.projectDirectory.file("compose_stability.conf"),
    )
    if (providers.gradleProperty("linkpoint.composeMetrics").orNull?.toBoolean() == true) {
        val composeCompilerOut = layout.buildDirectory.dir("compose_compiler")
        reportsDestination.set(composeCompilerOut)
        metricsDestination.set(composeCompilerOut)
    }
}

internal object DesignTokenCodegen {
    private val baseColorOrder =
        listOf(
            "bg",
            "surf",
            "surf2",
            "ink",
            "ink2",
            "muted",
            "pri",
            "onpri",
            "priC",
            "onpriC",
            "sec",
            "onsec",
            "sec2",
            "bdg",
            "onbdg",
            "info",
            "outv",
            "ok",
            "onok",
            "err",
            "onerr",
            "warn",
            "onwarn",
            "sky1",
            "sky2",
            "gnd",
            "gnd2",
        )

    private val navChromeAliases =
        mapOf(
            "POLISHED" to "BOTTOM_DOCK",
            "ORBITAL" to "ORBITAL_HUD",
            "STARGATE" to "STARGATE_COMMAND",
            "WINAMP" to "WINAMP_CLASSIC",
        )

    private val surfaceTokenOrder =
        listOf(
            "surfaceDim",
            "surfaceContainerLowest",
            "surfaceContainerLow",
            "surfaceContainer",
            "surfaceContainerHigh",
            "surfaceContainerHighest",
            "surfaceBright",
        )

    private fun escapeKotlinString(raw: String): String = raw.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun hexToKotlinLong(hex: String): String {
        val clean = hex.removePrefix("#").uppercase()
        require(clean.length == 6 && clean.all { it in '0'..'9' || it in 'A'..'F' }) {
            "Invalid 6-digit hex color: $hex"
        }
        return "0xFF$clean"
    }

    private fun hexAlphaToKotlinLong(hex: String): String {
        val clean = hex.removePrefix("#").uppercase()
        require(
            (clean.length == 6 || clean.length == 8) &&
                clean.all { it in '0'..'9' || it in 'A'..'F' },
        ) {
            "Invalid hex color: $hex"
        }
        return if (clean.length == 6) {
            "0xFF$clean"
        } else {
            // CSS #RRGGBBAA -> Android ARGB 0xAARRGGBB
            "0x${clean.substring(6, 8)}${clean.substring(0, 6)}"
        }
    }

    private fun formatDp(value: Number): String {
        val d = value.toDouble()
        return if (d == d.toLong().toDouble()) "${d.toLong()}.dp" else "$d.dp"
    }

    private fun formatSp(value: Number): String {
        val d = value.toDouble()
        return if (d == d.toLong().toDouble()) "${d.toLong()}.sp" else "$d.sp"
    }

    private fun formatFloat(value: Number): String {
        val d = value.toDouble()
        return "${d}f"
    }

    private val validShadowPolicies = setOf("NONE", "BEVEL", "ELEVATED")
    private val validDesktopHeaderStyles =
        setOf("STANDARD", "GEOMETRIC_STEPPED", "RULE", "GLASS", "TERMINAL_BAR", "LCARS_ELBOW", "FLAT", "EDITORIAL")
    private val validDesktopCornerStyles = setOf("ROUNDED", "SHARP", "PILL", "QUIET")
    private val validDesktopTextTransforms = setOf("UPPERCASE", "NONE", "LOWERCASE")
    private val validDesktopDockAlignments = setOf("LEFT", "CENTER", "RIGHT")
    private val validDesktopAccentBands = setOf("PRIMARY", "SECONDARY")

    @Suppress("UNCHECKED_CAST")
    private fun StringBuilder.appendDesktopShadow(
        indent: String,
        fieldName: String,
        shadow: Map<String, Any?>,
        ownerLabel: String,
    ) {
        val enabled =
            requireNotNull(shadow["enabled"] as? Boolean) {
                "Missing boolean '$ownerLabel.$fieldName.enabled' in canonical-tokens.json"
            }
        val offsetX =
            formatDp(
                requireNotNull(shadow["offsetXDp"] as? Number) {
                    "Missing number '$ownerLabel.$fieldName.offsetXDp' in canonical-tokens.json"
                },
            )
        val offsetY =
            formatDp(
                requireNotNull(shadow["offsetYDp"] as? Number) {
                    "Missing number '$ownerLabel.$fieldName.offsetYDp' in canonical-tokens.json"
                },
            )
        val blurRadius =
            formatDp(
                requireNotNull(shadow["blurRadiusDp"] as? Number) {
                    "Missing number '$ownerLabel.$fieldName.blurRadiusDp' in canonical-tokens.json"
                },
            )
        val colorHex =
            requireNotNull(shadow["color"] as? String) {
                "Missing string '$ownerLabel.$fieldName.color' in canonical-tokens.json"
            }
        appendLine("$indent$fieldName = DesktopShadowSpec(")
        appendLine("$indent    enabled = $enabled,")
        appendLine("$indent    offsetX = $offsetX,")
        appendLine("$indent    offsetY = $offsetY,")
        appendLine("$indent    blurRadius = $blurRadius,")
        appendLine("$indent    color = Color(${hexAlphaToKotlinLong(colorHex)}),")
        appendLine("$indent),")
    }

    @Suppress("UNCHECKED_CAST")
    private fun StringBuilder.appendDesktopAdaptation(
        indent: String,
        da: Map<String, Any?>,
        ownerLabel: String,
    ) {
        val wc =
            requireNotNull(da["windowChrome"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.windowChrome' in canonical-tokens.json"
            }
        val mb =
            requireNotNull(da["menuBar"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.menuBar' in canonical-tokens.json"
            }
        val tb =
            requireNotNull(da["taskbar"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.taskbar' in canonical-tokens.json"
            }
        val ch =
            requireNotNull(da["cameraHud"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.cameraHud' in canonical-tokens.json"
            }
        val sw =
            requireNotNull(da["sweep"] as? Map<String, Any?>) {
                "Missing '$ownerLabel.sweep' in canonical-tokens.json"
            }

        val headerStyle = wc["headerStyle"] as? String
        require(headerStyle in validDesktopHeaderStyles) {
            "Invalid '$ownerLabel.windowChrome.headerStyle'='$headerStyle'"
        }
        val cornerStyle = wc["cornerStyle"] as? String
        require(cornerStyle in validDesktopCornerStyles) {
            "Invalid '$ownerLabel.windowChrome.cornerStyle'='$cornerStyle'"
        }
        val textTransform = mb["textTransform"] as? String
        require(textTransform in validDesktopTextTransforms) {
            "Invalid '$ownerLabel.menuBar.textTransform'='$textTransform'"
        }
        val dockAlignment = tb["dockAlignment"] as? String
        require(dockAlignment in validDesktopDockAlignments) {
            "Invalid '$ownerLabel.taskbar.dockAlignment'='$dockAlignment'"
        }
        val accentBand = sw["accentBand"] as? String
        require(accentBand in validDesktopAccentBands) {
            "Invalid '$ownerLabel.sweep.accentBand'='$accentBand'"
        }

        appendLine("${indent}windowChrome = DesktopWindowChromeTokens(")
        appendLine("$indent    titleBarHeight = ${formatDp(wc["titleBarHeightDp"] as Number)},")
        appendLine("$indent    headerStyle = DesktopHeaderStyle.$headerStyle,")
        appendLine("$indent    cornerStyle = DesktopCornerStyle.$cornerStyle,")
        appendLine("$indent    panelRadius = ${formatDp(wc["panelRadiusDp"] as Number)},")
        appendLine("$indent    controlRadius = ${formatDp(wc["controlRadiusDp"] as Number)},")
        appendLine("$indent    borderWidth = ${formatDp(wc["borderWidthDp"] as Number)},")
        appendDesktopShadow("$indent    ", "shadow", wc["shadow"] as Map<String, Any?>, "$ownerLabel.windowChrome")
        appendLine("$indent),")
        appendLine("${indent}menuBar = DesktopMenuBarTokens(")
        appendLine("$indent    height = ${formatDp(mb["heightDp"] as Number)},")
        appendLine("$indent    fontSize = ${formatSp(mb["fontSizeSp"] as Number)},")
        appendLine("$indent    letterSpacingEm = ${formatFloat(mb["letterSpacingEm"] as Number)},")
        appendLine("$indent    textTransform = DesktopTextTransform.$textTransform,")
        appendLine("$indent    dropdownRadius = ${formatDp(mb["dropdownRadiusDp"] as Number)},")
        appendDesktopShadow(
            "$indent    ",
            "dropdownShadow",
            mb["dropdownShadow"] as Map<String, Any?>,
            "$ownerLabel.menuBar",
        )
        appendLine("$indent),")
        appendLine("${indent}taskbar = DesktopTaskbarTokens(")
        appendLine("$indent    height = ${formatDp(tb["heightDp"] as Number)},")
        appendLine("$indent    buttonRadius = ${formatDp(tb["buttonRadiusDp"] as Number)},")
        appendLine("$indent    dockAlignment = DesktopDockAlignment.$dockAlignment,")
        appendLine("$indent    quickChatBorderRadius = ${formatDp(tb["quickChatBorderRadiusDp"] as Number)},")
        appendLine("$indent),")
        appendLine("${indent}cameraHud = DesktopAdaptationCameraHudTokens(")
        appendLine("$indent    panelRadius = ${formatDp(ch["panelRadiusDp"] as Number)},")
        appendLine("$indent    buttonRadius = ${formatDp(ch["buttonRadiusDp"] as Number)},")
        appendDesktopShadow("$indent    ", "shadow", ch["shadow"] as Map<String, Any?>, "$ownerLabel.cameraHud")
        appendLine("$indent),")
        appendLine("${indent}sweep = DesktopSweepTokens(")
        appendLine("$indent    elbowWidth = ${formatDp(sw["elbowWidthDp"] as Number)},")
        appendLine("$indent    titleCapRadius = ${formatDp(sw["titleCapRadiusDp"] as Number)},")
        appendLine("$indent    accentBand = DesktopAccentBand.$accentBand,")
        appendLine("$indent    showElbowBar = ${sw["showElbowBar"] as Boolean},")
        appendLine("$indent),")
    }

    private val validFontTokens =
        setOf(
            "ANTONIO",
            "NUNITO_SANS",
            "JOST",
            "SOURCE_SERIF_4",
            "SHARE_TECH_MONO",
            "JETBRAINS_MONO",
            "INTER",
            "OPEN_SANS",
            "ROBOTO",
            "SANS_SERIF",
            "SERIF",
            "MONOSPACE",
        )

    @Suppress("UNCHECKED_CAST")
    fun render(
        snapshotFile: java.io.File,
        onWarning: (String) -> Unit = {},
    ): Map<String, String> {
        val parsed = groovy.json.JsonSlurper().parse(snapshotFile) as Map<String, Any?>
        val rawSchemaVersion = parsed["schemaVersion"]
        val schemaVersion =
            when (rawSchemaVersion) {
                is Int -> rawSchemaVersion
                is Long -> rawSchemaVersion.toInt()
                else -> null
            }
        require(schemaVersion == 6) {
            "Unsupported canonical-tokens.json schemaVersion '$rawSchemaVersion' (expected 6). " +
                "Re-export canonical-tokens.json using linkpoint-design/scripts/export-android-tokens.mjs " +
                "(schema v6)."
        }
        val defaultDesktopAdaptation =
            requireNotNull(parsed["desktopAdaptation"] as? Map<String, Any?>) {
                "Missing required top-level 'desktopAdaptation' block in canonical-tokens.json (schema v6)."
            }
        val layouts = parsed["layouts"] as List<Map<String, Any?>>
        val palettes = parsed["palettes"] as List<Map<String, Any?>>
        val layoutAliases = parsed["layoutAliases"] as Map<String, String>
        val paletteAliases = parsed["paletteAliases"] as Map<String, String>

        return mapOf(
            "GeneratedCanonicalLayoutPacks.kt" to
                renderLayoutPacks(layouts, layoutAliases, defaultDesktopAdaptation, onWarning),
            "GeneratedCanonicalPalettes.kt" to renderPalettes(palettes, paletteAliases),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderLayoutPacks(
        layouts: List<Map<String, Any?>>,
        aliases: Map<String, String>,
        defaultDesktopAdaptation: Map<String, Any?>,
        onWarning: (String) -> Unit,
    ): String = buildString {
        appendLine(
            "// AUTO-GENERATED by :app:generateDesignTokens from " +
                "app/src/main/design-tokens/canonical-tokens.json.",
        )
        appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
        appendLine("package app.linkpoint.viewer.theme")
        appendLine()
        appendLine("import androidx.compose.ui.graphics.Color")
        appendLine("import androidx.compose.ui.unit.dp")
        appendLine("import androidx.compose.ui.unit.sp")
        appendLine()
        appendLine("/** Immutable canonical layout packs generated from linkpoint-design layouts.js. */")
        appendLine("object CanonicalLayoutPacks {")
        appendLine("    val DEFAULT_DESKTOP_ADAPTATION = DesktopAdaptation(")
        appendDesktopAdaptation("        ", defaultDesktopAdaptation, "desktopAdaptation")
        appendLine("    )")
        appendLine()
        for (layout in layouts) {
            val constName = layout["constName"] as String
            val androidKey = escapeKotlinString(layout["androidKey"] as String)
            val name = escapeKotlinString(layout["name"] as String)
            val subtitle = escapeKotlinString(layout["subtitle"] as String)
            val rawNavChrome = layout["navChrome"] as String
            val remappedNavChrome = navChromeAliases[rawNavChrome]
            if (remappedNavChrome != null) {
                onWarning(
                    "[generateDesignTokens] Layout '$constName' (androidKey='$androidKey') uses legacy " +
                        "navChrome alias '$rawNavChrome'; remapping to '$remappedNavChrome'. " +
                        "Re-export canonical-tokens.json from linkpoint-design to remove this warning.",
                )
            }
            val navChrome = remappedNavChrome ?: rawNavChrome
            val cornerSmall = formatDp(layout["cornerSmallDp"] as Number)
            val cornerMedium = formatDp(layout["cornerMediumDp"] as Number)
            val cornerLarge = formatDp(layout["cornerLargeDp"] as Number)
            val navRadius = layout["navIndicatorRadiusDp"] as Map<String, Any?>
            val navTopStart = formatDp(navRadius["topStart"] as Number)
            val navTopEnd = formatDp(navRadius["topEnd"] as Number)
            val navBottomEnd = formatDp(navRadius["bottomEnd"] as Number)
            val navBottomStart = formatDp(navRadius["bottomStart"] as Number)
            val borderWidth = formatDp(layout["borderWidthDp"] as Number)
            val useVoidBackground = layout["useVoidBackground"] as Boolean
            val uppercaseHeaders = layout["uppercaseHeaders"] as Boolean
            val displayFontToken = layout["displayFontToken"] as? String
            require(!displayFontToken.isNullOrBlank()) {
                "Missing required 'displayFontToken' on layout '$constName' (androidKey='$androidKey') in " +
                    "canonical-tokens.json. Expected one of ${validFontTokens.joinToString(", ")}. " +
                    "Update linkpoint-design/scripts/export-android-tokens.mjs and re-export canonical-tokens.json."
            }
            require(displayFontToken in validFontTokens) {
                "Invalid 'displayFontToken' '$displayFontToken' on layout '$constName' (androidKey='$androidKey') in " +
                    "canonical-tokens.json; expected one of ${validFontTokens.joinToString(", ")}."
            }
            val bodyFontToken = layout["bodyFontToken"] as? String
            require(!bodyFontToken.isNullOrBlank()) {
                "Missing required 'bodyFontToken' on layout '$constName' (androidKey='$androidKey') in " +
                    "canonical-tokens.json. Expected one of ${validFontTokens.joinToString(", ")}. " +
                    "Update linkpoint-design/scripts/export-android-tokens.mjs and re-export canonical-tokens.json."
            }
            require(bodyFontToken in validFontTokens) {
                "Invalid 'bodyFontToken' '$bodyFontToken' on layout '$constName' (androidKey='$androidKey') in " +
                    "canonical-tokens.json; expected one of ${validFontTokens.joinToString(", ")}."
            }
            val spacingUnit = formatDp(layout["spacingUnitDp"] as Number)
            val headerLetterSpacing = formatFloat(layout["headerLetterSpacing"] as Number)
            val cornerProfile = layout["cornerProfile"] as String
            val densityProfile = layout["densityProfile"] as String
            val motionProfile = layout["motionProfile"] as String
            val rawShadowPolicy = layout["shadowPolicy"] as? String
            require(!rawShadowPolicy.isNullOrBlank()) {
                "Missing required 'shadowPolicy' on layout '$constName' (androidKey='$androidKey') in " +
                    "canonical-tokens.json. Expected one of ${validShadowPolicies.joinToString(", ")}. " +
                    "Update linkpoint-design/scripts/export-android-tokens.mjs to emit 'shadowPolicy' from " +
                    "docs/layout-variations.json and re-export canonical-tokens.json."
            }
            val shadowPolicy = rawShadowPolicy
            require(shadowPolicy in validShadowPolicies) {
                "Invalid 'shadowPolicy' '$shadowPolicy' on layout '$constName' (androidKey='$androidKey') in " +
                    "canonical-tokens.json; expected one of ${validShadowPolicies.joinToString(", ")} " +
                    "(uppercased from linkpoint-design/docs/layout-variations.json)."
            }
            val look = layout["look"] as Map<String, Any?>
            val lookHead = look["head"] as String
            val lookCard = look["card"] as String
            val lookSeg = look["seg"] as String
            val lookChips = look["chips"] as Boolean
            val lookGap = formatDp(look["gapDp"] as Number)
            val lookMeasure = (look["measureDp"] as? Number)?.let { formatDp(it) }

            appendLine("    val $constName = LayoutPack(")
            appendLine("        key = \"$androidKey\",")
            appendLine("        name = \"$name\",")
            appendLine("        subtitle = \"$subtitle\",")
            appendLine("        navChrome = NavChrome.$navChrome,")
            appendLine("        cornerSmall = $cornerSmall,")
            appendLine("        cornerMedium = $cornerMedium,")
            appendLine("        cornerLarge = $cornerLarge,")
            appendLine("        navIndicatorRadius = NavIndicatorRadius(")
            appendLine("            topStart = $navTopStart,")
            appendLine("            topEnd = $navTopEnd,")
            appendLine("            bottomEnd = $navBottomEnd,")
            appendLine("            bottomStart = $navBottomStart,")
            appendLine("        ),")
            appendLine("        borderWidth = $borderWidth,")
            appendLine("        useVoidBackground = $useVoidBackground,")
            appendLine("        uppercaseHeaders = $uppercaseHeaders,")
            appendLine("        displayFontFamily = PackFontRegistry.$displayFontToken,")
            appendLine("        bodyFontFamily = PackFontRegistry.$bodyFontToken,")
            appendLine("        spacingUnit = $spacingUnit,")
            appendLine("        headerLetterSpacing = $headerLetterSpacing,")
            appendLine("        cornerProfile = CornerProfile.$cornerProfile,")
            appendLine("        densityProfile = DensityProfile.$densityProfile,")
            appendLine("        motionProfile = MotionProfile.$motionProfile,")
            appendLine("        shadowPolicy = ShadowPolicy.$shadowPolicy,")
            appendLine("        look = LayoutLook(")
            appendLine("            head = HeadStyle.$lookHead,")
            appendLine("            card = CardStyle.$lookCard,")
            appendLine("            seg = SegStyle.$lookSeg,")
            appendLine("            chips = $lookChips,")
            appendLine("            gap = $lookGap,")
            if (lookMeasure != null) {
                appendLine("            measure = $lookMeasure,")
            }
            appendLine("        ),")
            appendLine("        desktopAdaptation = DEFAULT_DESKTOP_ADAPTATION,")
            appendLine("    )")
            appendLine()
        }
        appendLine("    val ALL: List<LayoutPack> = listOf(")
        for (layout in layouts) {
            appendLine("        ${layout["constName"]},")
        }
        appendLine("    )")
        appendLine()
        appendLine("    val CANONICAL_KEYS: Set<String> = ALL.map { it.key }.toSet()")
        appendLine()
        appendLine("    val ALIASES: Map<String, String> = mapOf(")
        for ((alias, target) in aliases) {
            appendLine("        \"${escapeKotlinString(alias)}\" to \"${escapeKotlinString(target)}\",")
        }
        appendLine("    )")
        appendLine("}")
    }

    @Suppress("UNCHECKED_CAST")
    private fun StringBuilder.appendPaletteEffects(effects: Map<String, Any?>) {
        val shadows = effects["shadows"] as Map<String, Any?>
        appendLine("            effects = PaletteEffects(")
        appendLine("                shadows = ShadowEffect(")
        appendLine("                    enabled = ${shadows["enabled"] as Boolean},")
        appendLine("                    elevation = ${formatFloat(shadows["elevation"] as Number)},")
        appendLine("                    blur = ${formatFloat(shadows["blur"] as Number)},")
        appendLine("                    color = ${hexAlphaToKotlinLong(shadows["color"] as String)},")
        appendLine("                ),")
        val blur = effects["blur"] as? Map<String, Any?>
        if (blur != null) {
            appendLine("                blur = BlurEffect(")
            appendLine("                    enabled = ${blur["enabled"] as Boolean},")
            appendLine("                    radius = ${formatFloat(blur["radius"] as Number)},")
            appendLine("                ),")
        }
        val gradients = effects["gradients"] as? Map<String, Any?>
        if (gradients != null) {
            val stops = gradients["stops"] as List<Map<String, Any?>>
            appendLine("                gradients = GradientEffect(")
            appendLine("                    enabled = ${gradients["enabled"] as Boolean},")
            appendLine("                    angle = ${formatFloat(gradients["angle"] as Number)},")
            appendLine("                    stops = listOf(")
            for (stop in stops) {
                appendLine(
                    "                        GradientStop(" +
                        "offset = ${formatFloat(stop["offset"] as Number)}, " +
                        "color = ${hexToKotlinLong(stop["color"] as String)}),",
                )
            }
            appendLine("                    ),")
            appendLine("                ),")
        }
        val metallic = effects["metallic"] as? Map<String, Any?>
        if (metallic != null) {
            val grad = metallic["gradient"] as Map<String, String>
            appendLine("                metallic = MetallicEffect(")
            appendLine("                    enabled = ${metallic["enabled"] as Boolean},")
            appendLine("                    variant = MetallicVariant.${metallic["variant"] as String},")
            appendLine("                    gradient = MetallicGradient(")
            appendLine("                        base = ${hexToKotlinLong(grad.getValue("base"))},")
            appendLine("                        highlight = ${hexToKotlinLong(grad.getValue("highlight"))},")
            appendLine("                        shadow = ${hexToKotlinLong(grad.getValue("shadow"))},")
            appendLine("                        shimmer = ${hexToKotlinLong(grad.getValue("shimmer"))},")
            appendLine("                    ),")
            appendLine("                    intensity = ${formatFloat(metallic["intensity"] as Number)},")
            appendLine("                ),")
        }
        val overlays = effects["overlays"] as? Map<String, Any?>
        if (overlays != null) {
            appendLine("                overlays = OverlayEffect(")
            appendLine("                    enabled = ${overlays["enabled"] as Boolean},")
            appendLine("                    color = ${hexToKotlinLong(overlays["color"] as String)},")
            appendLine("                    opacity = ${formatFloat(overlays["opacity"] as Number)},")
            appendLine("                    blendMode = \"${escapeKotlinString(overlays["blendMode"] as String)}\",")
            appendLine("                ),")
        }
        val shimmer = effects["shimmer"] as? Map<String, Any?>
        if (shimmer != null) {
            appendLine("                shimmer = ShimmerEffect(")
            appendLine("                    enabled = ${shimmer["enabled"] as Boolean},")
            appendLine("                    speed = ${formatFloat(shimmer["speed"] as Number)},")
            appendLine("                    intensity = ${formatFloat(shimmer["intensity"] as Number)},")
            appendLine("                    angle = ${formatFloat(shimmer["angle"] as Number)},")
            appendLine("                ),")
        }
        appendLine("            ),")
    }

    private fun paletteFactoryName(androidKey: String): String {
        val pascal =
            androidKey
                .split(Regex("[^A-Za-z0-9]+"))
                .filter { it.isNotEmpty() }
                .joinToString("") { part ->
                    part.replaceFirstChar { ch -> ch.uppercaseChar() }
                }
        require(pascal.isNotEmpty()) { "Cannot derive palette factory name from '$androidKey'" }
        return "palette$pascal"
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderPalettes(
        palettes: List<Map<String, Any?>>,
        aliases: Map<String, String>,
    ): String = buildString {
        val factoryNames = LinkedHashMap<String, String>(palettes.size)
        val seenFactoryNames = HashSet<String>(palettes.size)
        for (palette in palettes) {
            val rawKey = palette["androidKey"] as String
            val fnName = paletteFactoryName(rawKey)
            require(seenFactoryNames.add(fnName)) {
                "Duplicate palette factory name '$fnName' for key '$rawKey'"
            }
            factoryNames[rawKey] = fnName
        }

        appendLine(
            "// AUTO-GENERATED by :app:generateDesignTokens from " +
                "app/src/main/design-tokens/canonical-tokens.json.",
        )
        appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
        appendLine("package app.linkpoint.viewer.theme")
        appendLine()
        appendLine("import androidx.compose.ui.graphics.Color")
        appendLine("import androidx.compose.ui.unit.dp")
        appendLine("import androidx.compose.ui.unit.sp")
        appendLine()
        appendLine("/** Immutable canonical colour palettes generated from linkpoint-design palettes.js. */")
        appendLine("object CanonicalPalettes {")
        appendLine("    val ALL: List<PaletteDef> = listOf(")
        for (palette in palettes) {
            val rawKey = palette["androidKey"] as String
            appendLine("        ${factoryNames.getValue(rawKey)}(),")
        }
        appendLine("    )")
        appendLine()
        appendLine("    val CANONICAL_KEYS: Set<String> = ALL.map { it.key }.toSet()")
        appendLine()
        appendLine("    val ALIASES: Map<String, String> = mapOf(")
        for ((alias, target) in aliases) {
            appendLine("        \"${escapeKotlinString(alias)}\" to \"${escapeKotlinString(target)}\",")
        }
        appendLine("    )")
        appendLine()
        appendLine("    val FAMILIES: Map<String, PaletteFamily> = mapOf(")
        for (palette in palettes) {
            val androidKey = escapeKotlinString(palette["androidKey"] as String)
            val family = palette["family"] as String
            appendLine("        \"$androidKey\" to PaletteFamily.$family,")
        }
        appendLine("    )")
        appendLine("}")

        for (palette in palettes) {
            val rawKey = palette["androidKey"] as String
            val fnName = factoryNames.getValue(rawKey)
            val androidKey = escapeKotlinString(rawKey)
            val name = escapeKotlinString(palette["name"] as String)
            val light = palette["light"] as Boolean
            val note = escapeKotlinString(palette["note"] as String)
            val colors = palette["colors"] as Map<String, String>
            val surfaceTokens = palette["surfaceTokens"] as Map<String, String>
            val effects = palette["effects"] as? Map<String, Any?>
            val paletteDesktopAdaptation =
                requireNotNull(palette["desktopAdaptation"] as? Map<String, Any?>) {
                    "Missing required 'desktopAdaptation' block on palette '$androidKey' in canonical-tokens.json."
                }

            appendLine()
            appendLine("private fun $fnName(): PaletteDef =")
            appendLine("        PaletteDef(")
            appendLine("            key = \"$androidKey\",")
            appendLine("            name = \"$name\",")
            appendLine("            light = $light,")
            appendLine("            note = \"$note\",")
            appendLine("            c = mapOf(")
            for (token in baseColorOrder) {
                val hex =
                    requireNotNull(colors[token]) {
                        "Missing color token '$token' in palette '$androidKey'"
                    }
                appendLine("                \"$token\" to ${hexToKotlinLong(hex)},")
            }
            appendLine("            ),")
            for (surfaceToken in surfaceTokenOrder) {
                val hex = surfaceTokens[surfaceToken]
                val expr = if (hex != null) hexToKotlinLong(hex) else "null"
                appendLine("            $surfaceToken = $expr,")
            }
            if (effects != null) {
                appendPaletteEffects(effects)
            }
            appendLine("            desktopAdaptation = DesktopAdaptation(")
            appendDesktopAdaptation("                ", paletteDesktopAdaptation, "palettes.$androidKey.desktopAdaptation")
            appendLine("            ),")
            appendLine("        )")
        }
    }
}

internal object IconRegistryCodegen {
    internal data class ParsedIcon(
        val key: String,
        val semanticRole: String,
        val objectName: String,
        val propertyName: String,
        val materialFamily: String,
        val materialName: String,
        val mirrorInRtl: Boolean,
        val autoMirrored: Boolean,
    )

    private val roleObjectNames =
        mapOf(
            "action" to "Action",
            "avatar" to "Avatar",
            "communication" to "Comms",
            "inventory" to "Inventory",
            "layout" to "Layout",
            "media" to "Media",
            "navigation" to "Nav",
            "status" to "Status",
            "system" to "System",
            "world" to "World",
        )

    private val allowedFamilies = setOf("Filled", "AutoMirrored.Filled")

    private fun toPascalCase(slug: String): String = slug
        .split('_')
        .filter { it.isNotEmpty() }
        .joinToString("") { part ->
            part.replaceFirstChar { ch -> ch.uppercaseChar() }
        }

    @Suppress("UNCHECKED_CAST")
    fun validateAndParse(iconRegistryFile: java.io.File): List<ParsedIcon> {
        if (!iconRegistryFile.isFile) {
            throw org.gradle.api.GradleException(
                "Missing icon registry snapshot '${iconRegistryFile.path}'.",
            )
        }
        val parsed =
            groovy.json.JsonSlurper().parse(iconRegistryFile) as? Map<String, Any?>
                ?: throw org.gradle.api.GradleException(
                    "Invalid JSON root in '${iconRegistryFile.path}' (expected object).",
                )
        val rawSchemaVersion = parsed["schemaVersion"]
        val schemaVersion =
            when (rawSchemaVersion) {
                is Int -> rawSchemaVersion
                is Long -> rawSchemaVersion.toInt()
                else -> null
            }
        if (schemaVersion != 1) {
            throw org.gradle.api.GradleException(
                "Unsupported icon-registry.v1.json schemaVersion '$rawSchemaVersion' (expected 1).",
            )
        }
        val rawIcons =
            parsed["icons"] as? List<Map<String, Any?>>
                ?: throw org.gradle.api.GradleException(
                    "Missing or invalid 'icons' array in icon-registry.v1.json.",
                )
        if (rawIcons.isEmpty()) {
            throw org.gradle.api.GradleException("icon-registry.v1.json 'icons' array must not be empty.")
        }

        val errors = mutableListOf<String>()
        val seenKeys = mutableSetOf<String>()
        val seenProperties = mutableMapOf<Pair<String, String>, String>()
        val result = mutableListOf<ParsedIcon>()

        for ((index, entry) in rawIcons.withIndex()) {
            val key = (entry["key"] as? String)?.trim().orEmpty()
            if (key.isEmpty() || '.' !in key) {
                errors += "icons[$index]: missing or malformed 'key' ('$key')"
                continue
            }
            if (!seenKeys.add(key)) {
                errors += "icons[$index]: duplicate icon key '$key'"
                continue
            }
            val role = (entry["semanticRole"] as? String)?.trim().orEmpty()
            val objectName = roleObjectNames[role]
            if (objectName == null) {
                errors += "icons[$index] ('$key'): unknown semanticRole '$role' (allowed: ${roleObjectNames.keys.sorted()})"
                continue
            }
            val slug = key.substringAfter('.')
            val propertyName = toPascalCase(slug)
            if (propertyName.isEmpty() || !propertyName[0].isLetter()) {
                errors += "icons[$index] ('$key'): derived Kotlin property name '$propertyName' is invalid"
                continue
            }
            val priorKey = seenProperties.put(objectName to propertyName, key)
            if (priorKey != null) {
                errors += "icons[$index] ('$key'): collides with '$priorKey' at LinkpointIcons.$objectName.$propertyName"
                continue
            }

            val strokeGuidance = entry["strokeGuidance"] as? Map<String, Any?>
            val mirrorInRtl = strokeGuidance?.get("mirrorInRtl") as? Boolean
            if (mirrorInRtl == null) {
                errors += "icons[$index] ('$key'): missing boolean strokeGuidance.mirrorInRtl"
                continue
            }

            val androidMaterial = entry["androidMaterial"] as? Map<String, Any?>
            val materialFamily = (androidMaterial?.get("family") as? String)?.trim().orEmpty()
            val materialName = (androidMaterial?.get("name") as? String)?.trim().orEmpty()
            val autoMirrored = androidMaterial?.get("autoMirrored") as? Boolean
            if (materialFamily !in allowedFamilies) {
                errors += "icons[$index] ('$key'): unsupported androidMaterial.family '$materialFamily' (allowed: $allowedFamilies)"
                continue
            }
            if (materialName.isEmpty() || !materialName[0].isLetter()) {
                errors += "icons[$index] ('$key'): missing or invalid androidMaterial.name '$materialName'"
                continue
            }
            if (autoMirrored == null) {
                errors += "icons[$index] ('$key'): missing boolean androidMaterial.autoMirrored"
                continue
            }
            if (mirrorInRtl && (!autoMirrored || materialFamily != "AutoMirrored.Filled")) {
                errors +=
                    "icons[$index] ('$key'): strokeGuidance.mirrorInRtl=true requires " +
                    "androidMaterial.family='AutoMirrored.Filled' and autoMirrored=true " +
                    "(got family='$materialFamily', autoMirrored=$autoMirrored, name='$materialName')"
                continue
            }
            if (!mirrorInRtl && (autoMirrored || materialFamily == "AutoMirrored.Filled")) {
                errors +=
                    "icons[$index] ('$key'): strokeGuidance.mirrorInRtl=false conflicts with " +
                    "androidMaterial.family='$materialFamily', autoMirrored=$autoMirrored"
                continue
            }

            result +=
                ParsedIcon(
                    key = key,
                    semanticRole = role,
                    objectName = objectName,
                    propertyName = propertyName,
                    materialFamily = materialFamily,
                    materialName = materialName,
                    mirrorInRtl = mirrorInRtl,
                    autoMirrored = autoMirrored,
                )
        }

        if (errors.isNotEmpty()) {
            throw org.gradle.api.GradleException(
                "icon-registry.v1.json validation failed:\n" + errors.joinToString("\n") { " - $it" },
            )
        }
        return result
    }

    fun render(iconRegistryFile: java.io.File): String {
        val icons = validateAndParse(iconRegistryFile)
        val imports = sortedSetOf<String>()
        imports += "androidx.compose.material.icons.Icons"
        imports += "androidx.compose.ui.graphics.vector.ImageVector"
        for (icon in icons) {
            val importPkg =
                if (icon.materialFamily == "AutoMirrored.Filled") {
                    "androidx.compose.material.icons.automirrored.filled"
                } else {
                    "androidx.compose.material.icons.filled"
                }
            imports += "$importPkg.${icon.materialName}"
        }

        val grouped =
            icons
                .groupBy { it.objectName }
                .toSortedMap()

        return buildString {
            appendLine(
                "// AUTO-GENERATED by :app:generateDesignTokens from " +
                    "app/src/main/design-tokens/icon-registry.v1.json.",
            )
            appendLine("// Do not edit by hand. Run `./gradlew :app:generateDesignTokens` to regenerate.")
            appendLine("package app.linkpoint.viewer.theme")
            appendLine()
            for (imp in imports) {
                appendLine("import $imp")
            }
            appendLine()
            appendLine(
                "/** Immutable canonical icon registry generated from linkpoint-design icon-registry.v1.json. */",
            )
            appendLine("object LinkpointIcons {")
            appendLine("    const val ICON_COUNT: Int = ${icons.size}")
            appendLine()
            val groupEntries = grouped.entries.toList()
            for ((groupIndex, entry) in groupEntries.withIndex()) {
                val (objectName, groupIcons) = entry
                appendLine("    object $objectName {")
                for (icon in groupIcons.sortedBy { it.propertyName }) {
                    appendLine("        val ${icon.propertyName}: ImageVector")
                    appendLine("            get() = Icons.${icon.materialFamily}.${icon.materialName}")
                }
                appendLine("    }")
                if (groupIndex < groupEntries.lastIndex) {
                    appendLine()
                }
            }
            appendLine("}")
        }
    }
}

abstract class GenerateDesignTokensTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val snapshotFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val iconRegistryFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputFile
    abstract val layoutPacksOutputFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputFile
    abstract val palettesOutputFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputFile
    abstract val iconsOutputFile: org.gradle.api.file.RegularFileProperty

    @org.gradle.api.tasks.TaskAction
    fun generate() {
        val rendered = DesignTokenCodegen.render(snapshotFile.get().asFile) { warning ->
            logger.warn(warning)
        }
        val layoutOut = layoutPacksOutputFile.get().asFile
        layoutOut.parentFile?.mkdirs()
        layoutOut.writeText(rendered.getValue("GeneratedCanonicalLayoutPacks.kt"), Charsets.UTF_8)
        val palettesOut = palettesOutputFile.get().asFile
        palettesOut.parentFile?.mkdirs()
        palettesOut.writeText(rendered.getValue("GeneratedCanonicalPalettes.kt"), Charsets.UTF_8)
        val iconsOut = iconsOutputFile.get().asFile
        iconsOut.parentFile?.mkdirs()
        iconsOut.writeText(IconRegistryCodegen.render(iconRegistryFile.get().asFile), Charsets.UTF_8)
    }
}

internal object SkinContractsVerifier {
    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")
    private val requiredTopLevelKeys =
        listOf(
            "\$schema",
            "schemaVersion",
            "sourceCommit",
            "contentHash",
            "sourceContentHash",
            "metadata",
            "shaders",
            "navChrome",
            "chromeEnums",
            "surfaceTreatments",
            "accessibilityGuardrails",
        )
    private val requiredShaders = listOf("REFRACTIVE_GLASS_AGSL", "FRUTIGER_AERO_GLOSS_AGSL")
    private val requiredSurfaceTreatments = setOf("STANDARD", "BEVEL", "GLOSS", "FROSTED", "AQUA_PORCELAIN")
    private val expectedNavChrome =
        setOf(
            "BOTTOM_DOCK",
            "BOTTOM_EDITORIAL",
            "BOTTOM_TERMINAL",
            "BRUTALIST",
            "COMPACT_DOCK",
            "CYBERPUNK",
            "FRUTIGER_AERO",
            "LCARS_SPLIT_FRAME",
            "LEFT_RAIL",
            "LIQUID_GLASS",
            "M3_EXPRESSIVE",
            "MAC_AQUA",
            "ORBITAL_HUD",
            "PIP_BOY",
            "PSP_XMB",
            "SKEUOMORPH",
            "STARGATE_COMMAND",
            "SWISS_GRID",
            "TOP_PIVOT",
            "WIN95_CLASSIC",
            "WINAMP_CLASSIC",
        )
    private val expectedChromeEnums =
        mapOf(
            "SliderTrackStyle" to
                setOf(
                    "ROUNDED",
                    "SHARP",
                    "HAIRLINE",
                    "TACTILE_GROOVE",
                    "CHAMFERED",
                    "SEGMENTED_BLOCKS",
                    "SEGMENTED_PILLS",
                ),
            "LoginHeaderStyle" to
                setOf(
                    "NONE",
                    "LCARS_ELBOW",
                    "EDITORIAL_RULES",
                    "TERMINAL_BANNER",
                    "ORBITAL_BEACON",
                    "PIP_BOY_CONSOLE",
                    "STARGATE_CHEVRONS",
                    "LIQUID_GLASS_PILL",
                    "M3_EXPRESSIVE_PILL",
                    "WINAMP_DECK",
                    "WIN95_TITLEBAR",
                    "FRUTIGER_AERO_GLOSS",
                    "PSP_XMB_DOT",
                    "MAC_AQUA_TITLEBAR",
                    "SWISS_GRID_RULE",
                    "BRUTALIST_BLOCK",
                    "SKEUOMORPH_BEZEL",
                    "CYBERPUNK_HUD",
                    "DOCK_PILL",
                    "COMPACT_STRIP",
                    "ART_DECO_RULE",
                    "METRO_PIVOT",
                ),
            "PreviewCardChrome" to
                setOf(
                    "STANDARD",
                    "LIQUID_GLASS",
                    "BEVEL_3D",
                    "FRUTIGER_AERO_GLOSS",
                    "SWISS_HAIRLINE",
                    "ART_DECO_STEPPED",
                    "BRUTALIST_FRAME",
                    "SKEUOMORPH_TACTILE",
                    "CYBERPUNK_CHAMFER",
                    "STARGATE_COMMAND",
                    "LCARS_CAP",
                    "MAC_AQUA_PINSTRIPE",
                    "CRT_TERMINAL",
                    "METRO_FLAT",
                    "PSP_XMB_FROSTED",
                ),
        )
    private const val UPSTREAM_DESIGN_RAW_BASE_URL =
        "https://raw.githubusercontent.com/Kaleaon/linkpoint-design"

    private fun escapeJsonString(raw: String): String = buildString(raw.length + 2) {
        append('"')
        for (ch in raw) {
            when (ch) {
                '"' -> append("\\\"")

                '\\' -> append("\\\\")

                '\b' -> append("\\b")

                '\u000C' -> append("\\f")

                '\n' -> append("\\n")

                '\r' -> append("\\r")

                '\t' -> append("\\t")

                else ->
                    if (ch.code < 0x20) {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
            }
        }
        append('"')
    }

    private fun canonicalizeNumber(value: Number): String {
        val bd =
            when (value) {
                is BigDecimal -> value
                is BigInteger -> BigDecimal(value)
                is Int, is Long, is Short, is Byte -> BigDecimal.valueOf(value.toLong())
                else -> BigDecimal(value.toString())
            }.stripTrailingZeros()
        return when {
            bd.compareTo(BigDecimal.ZERO) == 0 -> "0"
            bd.scale() <= 0 -> bd.toBigInteger().toString()
            else -> bd.toPlainString()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun canonicalizeJson(value: Any?): String = when (value) {
        null -> "null"

        is Boolean -> value.toString()

        is Number -> canonicalizeNumber(value)

        is String -> escapeJsonString(value)

        is List<*> -> value.joinToString(prefix = "[", postfix = "]", separator = ",") { canonicalizeJson(it) }

        is Map<*, *> -> {
            val map = value as Map<String, Any?>
            map.keys
                .sorted()
                .joinToString(prefix = "{", postfix = "}", separator = ",") { key ->
                    "${escapeJsonString(key)}:${canonicalizeJson(map[key])}"
                }
        }

        else -> throw org.gradle.api.GradleException("Unsupported JSON value type in skin-contracts.v1.json: ${value::class.java.name}")
    }

    fun computeContentHash(parsed: Map<String, Any?>): String {
        val payload = linkedMapOf<String, Any?>()
        for ((key, value) in parsed) {
            if (key == "sourceCommit" || key == "contentHash" || key == "sourceContentHash") continue
            payload[key] = value
        }
        val canonical = canonicalizeJson(payload)
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        return "sha256:$digest"
    }

    @Suppress("UNCHECKED_CAST")
    private fun loadUpstreamSkinContractsJson(
        sourceCommit: String,
        upstreamDesignRepoDir: File?,
        verifyUpstreamRemote: Boolean,
        errors: MutableList<String>,
    ): Map<String, Any?>? {
        if (upstreamDesignRepoDir != null) {
            if (!upstreamDesignRepoDir.isDirectory) {
                errors += "upstream linkpoint-design checkout directory does not exist: ${upstreamDesignRepoDir.path}"
                return null
            }
            val process =
                try {
                    ProcessBuilder(
                        "git",
                        "-C",
                        upstreamDesignRepoDir.absolutePath,
                        "show",
                        "$sourceCommit:docs/skin-contracts.v1.json",
                    ).redirectErrorStream(false)
                        .start()
                } catch (e: Exception) {
                    errors += "failed to run git show in upstream linkpoint-design checkout '${upstreamDesignRepoDir.path}': ${e.message}"
                    return null
                }
            val stdout = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val stderr = process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val exitCode = process.waitFor()
            if (exitCode != 0) {
                errors +=
                    "upstream linkpoint-design commit '$sourceCommit' does not contain docs/skin-contracts.v1.json " +
                    "in '${upstreamDesignRepoDir.path}' (git exit $exitCode: ${stderr.trim()}). " +
                    "Update linkpoint-design/docs/skin-contracts.v1.json first and sync sourceCommit."
                return null
            }
            return try {
                groovy.json.JsonSlurper().parseText(stdout) as? Map<String, Any?>
            } catch (e: Exception) {
                errors += "failed to parse upstream docs/skin-contracts.v1.json at commit '$sourceCommit': ${e.message}"
                null
            }
        }
        if (verifyUpstreamRemote) {
            val url = "$UPSTREAM_DESIGN_RAW_BASE_URL/$sourceCommit/docs/skin-contracts.v1.json"
            val connection =
                try {
                    URI(url).toURL().openConnection() as HttpURLConnection
                } catch (e: Exception) {
                    errors += "failed to open upstream skin-contracts URL '$url': ${e.message}"
                    return null
                }
            connection.requestMethod = "GET"
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            val statusCode =
                try {
                    connection.responseCode
                } catch (e: Exception) {
                    errors += "failed to fetch upstream skin-contracts at '$url': ${e.message}"
                    connection.disconnect()
                    return null
                }
            val body =
                try {
                    if (statusCode == HttpURLConnection.HTTP_OK) {
                        connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    } else {
                        errors +=
                            "upstream skin-contracts fetch failed with HTTP $statusCode for '$url'. " +
                            "Update linkpoint-design/docs/skin-contracts.v1.json first and sync sourceCommit."
                        null
                    }
                } finally {
                    connection.disconnect()
                }
            if (body == null) return null
            return try {
                groovy.json.JsonSlurper().parseText(body) as? Map<String, Any?>
            } catch (e: Exception) {
                errors += "failed to parse upstream docs/skin-contracts.v1.json from '$url': ${e.message}"
                null
            }
        }
        return null
    }

    @Suppress("UNCHECKED_CAST")
    fun verify(
        skinContractsFile: File,
        canonicalTokensFile: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
    ) {
        val errors = mutableListOf<String>()

        if (!skinContractsFile.isFile) {
            throw org.gradle.api.GradleException(
                "Missing required skin-contracts.v1.json at ${skinContractsFile.path}. " +
                    "Sync docs/skin-contracts.v1.json from linkpoint-design.",
            )
        }

        val parsed =
            try {
                groovy.json.JsonSlurper().parse(skinContractsFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw org.gradle.api.GradleException(
                    "Failed to parse skin-contracts.v1.json at ${skinContractsFile.path}: ${e.message}",
                    e,
                )
            }
                ?: throw org.gradle.api.GradleException("skin-contracts.v1.json root must be a JSON object.")

        for (key in requiredTopLevelKeys) {
            if (!parsed.containsKey(key)) {
                errors += "missing required top-level key '$key'"
            }
        }

        val schemaVersion = (parsed["schemaVersion"] as? Number)?.toInt()
        if (schemaVersion != 1) {
            errors += "schemaVersion must be 1 (found ${parsed["schemaVersion"]})"
        }

        val sourceCommit = parsed["sourceCommit"] as? String
        if (sourceCommit == null || !gitShaRegex.matches(sourceCommit)) {
            errors += "sourceCommit must be a 40-character lowercase hex Git SHA (found '$sourceCommit')"
        }

        val declaredHash = parsed["contentHash"] as? String
        val declaredSourceHash = parsed["sourceContentHash"] as? String
        val hasAllTopLevelKeys = errors.none { it.startsWith("missing required top-level key") }
        val expectedHash = if (hasAllTopLevelKeys) computeContentHash(parsed) else null

        if (declaredHash == null || !contentHashRegex.matches(declaredHash)) {
            errors += "contentHash must match 'sha256:<64 hex chars>' (found '$declaredHash')"
        } else if (expectedHash != null && declaredHash != expectedHash) {
            errors +=
                "contentHash mismatch: declared '$declaredHash' does not match computed '$expectedHash'. " +
                "Do not hand-edit skin-contracts.v1.json without updating linkpoint-design/docs/skin-contracts.v1.json first " +
                "and re-syncing sourceCommit, contentHash, and sourceContentHash."
        }

        if (declaredSourceHash == null || !contentHashRegex.matches(declaredSourceHash)) {
            errors += "sourceContentHash must match 'sha256:<64 hex chars>' (found '$declaredSourceHash')"
        } else if (expectedHash != null && declaredSourceHash != expectedHash) {
            errors +=
                "sourceContentHash mismatch: declared '$declaredSourceHash' does not match computed payload '$expectedHash'. " +
                "Update linkpoint-design/docs/skin-contracts.v1.json first and re-sync sourceCommit, contentHash, and sourceContentHash."
        }

        if (
            (upstreamDesignRepoDir != null || verifyUpstreamRemote) &&
            sourceCommit != null &&
            gitShaRegex.matches(sourceCommit) &&
            declaredSourceHash != null &&
            contentHashRegex.matches(declaredSourceHash)
        ) {
            val upstreamParsed =
                loadUpstreamSkinContractsJson(
                    sourceCommit = sourceCommit,
                    upstreamDesignRepoDir = upstreamDesignRepoDir,
                    verifyUpstreamRemote = verifyUpstreamRemote,
                    errors = errors,
                )
            if (upstreamParsed != null) {
                val upstreamHash = computeContentHash(upstreamParsed)
                if (declaredSourceHash != upstreamHash) {
                    errors +=
                        "upstream provenance mismatch: sourceContentHash '$declaredSourceHash' does not match " +
                        "canonical SHA-256 '$upstreamHash' of linkpoint-design@$sourceCommit docs/skin-contracts.v1.json. " +
                        "Update linkpoint-design/docs/skin-contracts.v1.json first and re-sync Android."
                }
            }
        }

        val canonicalParsed =
            try {
                groovy.json.JsonSlurper().parse(canonicalTokensFile) as? Map<String, Any?>
            } catch (_: Exception) {
                null
            }
        val canonicalSourceCommit = canonicalParsed?.get("sourceCommit") as? String
        if (canonicalSourceCommit == null || !gitShaRegex.matches(canonicalSourceCommit)) {
            errors +=
                "canonical-tokens.json sourceCommit must be a 40-character lowercase hex Git SHA (found '$canonicalSourceCommit')"
        }

        val shaders = parsed["shaders"] as? Map<String, Any?>
        if (shaders == null) {
            errors += "'shaders' must be a JSON object"
        } else {
            for (shaderId in requiredShaders) {
                if (!shaders.containsKey(shaderId)) {
                    errors += "shaders missing required entry '$shaderId'"
                }
            }
        }

        val surfaceTreatments = parsed["surfaceTreatments"] as? List<Map<String, Any?>>
        val looksByTreatment = linkedMapOf<String, Set<String>>()
        if (surfaceTreatments == null) {
            errors += "'surfaceTreatments' must be a JSON array"
        } else {
            for (st in surfaceTreatments) {
                val name = st["name"] as? String
                val looks = (st["webCardLooks"] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
                if (name.isNullOrBlank()) {
                    errors += "surfaceTreatments entry missing 'name'"
                } else {
                    if (looks.isEmpty()) {
                        errors += "surfaceTreatments['$name'] must define non-empty webCardLooks"
                    }
                    if (looksByTreatment.put(name, looks) != null) {
                        errors += "duplicate surfaceTreatments entry '$name'"
                    }
                }
            }
            val missingTreatments = requiredSurfaceTreatments - looksByTreatment.keys
            val unexpectedTreatments = looksByTreatment.keys - requiredSurfaceTreatments
            for (req in missingTreatments.sorted()) {
                errors += "surfaceTreatments missing required entry '$req'"
            }
            if (unexpectedTreatments.isNotEmpty()) {
                errors +=
                    "surfaceTreatments contains unlisted entries ${unexpectedTreatments.sorted()}. " +
                    "Update linkpoint-design/docs/skin-contracts.v1.json first."
            }
        }

        val navChrome = parsed["navChrome"] as? List<Map<String, Any?>>
        if (navChrome == null) {
            errors += "'navChrome' must be a JSON array"
        } else {
            val seenNav = linkedSetOf<String>()
            for (entry in navChrome) {
                val name = entry["name"] as? String
                val treatment = entry["surfaceTreatment"] as? String
                val webCardLook = entry["webCardLook"] as? String
                if (name.isNullOrBlank()) {
                    errors += "navChrome entry missing 'name'"
                    continue
                }
                if (!seenNav.add(name)) {
                    errors += "duplicate navChrome entry '$name'"
                }
                val allowed = looksByTreatment[treatment]
                if (treatment == null || allowed == null) {
                    errors += "navChrome '$name' references unknown surfaceTreatment '$treatment'"
                } else if (webCardLook == null || webCardLook !in allowed) {
                    errors += "navChrome '$name' webCardLook '$webCardLook' is not in surfaceTreatments['$treatment'].webCardLooks ($allowed)"
                }
            }
            val missingNav = expectedNavChrome - seenNav
            val unexpectedNav = seenNav - expectedNavChrome
            if (missingNav.isNotEmpty()) {
                errors += "navChrome missing expected entries: ${missingNav.sorted()}"
            }
            if (unexpectedNav.isNotEmpty()) {
                errors +=
                    "navChrome contains unlisted entries: ${unexpectedNav.sorted()}. " +
                    "Update linkpoint-design/docs/skin-contracts.v1.json first."
            }
        }

        val chromeEnums = parsed["chromeEnums"] as? Map<String, Any?>
        if (chromeEnums == null) {
            errors += "'chromeEnums' must be a JSON object"
        } else {
            val unexpectedEnumGroups = chromeEnums.keys - expectedChromeEnums.keys
            if (unexpectedEnumGroups.isNotEmpty()) {
                errors +=
                    "chromeEnums contains unlisted enum groups: ${unexpectedEnumGroups.sorted()}. " +
                    "Update linkpoint-design/docs/skin-contracts.v1.json first."
            }
            for ((enumName, expectedValues) in expectedChromeEnums) {
                val entries = chromeEnums[enumName] as? List<Map<String, Any?>>
                if (entries == null) {
                    errors += "chromeEnums missing required array '$enumName'"
                } else {
                    val names = linkedSetOf<String>()
                    for (entry in entries) {
                        val name = entry["name"] as? String
                        if (name.isNullOrBlank()) {
                            errors += "chromeEnums.$enumName contains entry without 'name'"
                        } else if (!names.add(name)) {
                            errors += "chromeEnums.$enumName contains duplicate value '$name'"
                        }
                    }
                    val missingValues = expectedValues - names
                    val unexpectedValues = names - expectedValues
                    if (missingValues.isNotEmpty()) {
                        errors += "chromeEnums.$enumName missing expected values: ${missingValues.sorted()}"
                    }
                    if (unexpectedValues.isNotEmpty()) {
                        errors +=
                            "chromeEnums.$enumName contains unlisted values: ${unexpectedValues.sorted()}. " +
                            "Update linkpoint-design/docs/skin-contracts.v1.json first."
                    }
                }
            }
        }

        val a11y = parsed["accessibilityGuardrails"] as? Map<String, Any?>
        if (a11y == null) {
            errors += "'accessibilityGuardrails' must be a JSON object"
        } else {
            val minTouch = (a11y["minTouchTargetDp"] as? Number)?.toDouble() ?: 0.0
            val minChrome = (a11y["minChromeContrastRatio"] as? Number)?.toDouble() ?: 0.0
            val minText = (a11y["minTextContrastRatio"] as? Number)?.toDouble() ?: 0.0
            val semantics = (a11y["requiredSemantics"] as? List<*>)?.filterIsInstance<String>().orEmpty()
            if (minTouch < 48.0) errors += "accessibilityGuardrails.minTouchTargetDp must be >= 48 (found $minTouch)"
            if (minChrome < 3.0) errors += "accessibilityGuardrails.minChromeContrastRatio must be >= 3.0 (found $minChrome)"
            if (minText < 4.5) errors += "accessibilityGuardrails.minTextContrastRatio must be >= 4.5 (found $minText)"
            if (semantics.isEmpty()) errors += "accessibilityGuardrails.requiredSemantics must be non-empty"
        }

        if (errors.isNotEmpty()) {
            throw org.gradle.api.GradleException(
                "skin-contracts.v1.json parity verification failed:\n" +
                    errors.joinToString("\n") { " - $it" } +
                    "\nSync docs/skin-contracts.v1.json from linkpoint-design and re-run `./gradlew :app:verifyDesignTokensParity`.",
            )
        }
    }
}

@org.gradle.api.tasks.CacheableTask
abstract class VerifyDesignTokensParityTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val snapshotFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val skinContractsFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val iconRegistryFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val layoutPacksFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val palettesFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val iconsFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.Input
    @get:org.gradle.api.tasks.Optional
    abstract val upstreamDesignRepoDir: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    @get:org.gradle.api.tasks.Optional
    abstract val verifyUpstreamRemote: org.gradle.api.provider.Property<Boolean>

    @get:org.gradle.api.tasks.OutputFile
    abstract val reportFile: org.gradle.api.file.RegularFileProperty

    @org.gradle.api.tasks.TaskAction
    fun verify() {
        val canonicalSnapshot = snapshotFile.get().asFile
        val expected = DesignTokenCodegen.render(canonicalSnapshot) { warning ->
            logger.warn(warning)
        }
        val expectedIcons = IconRegistryCodegen.render(iconRegistryFile.get().asFile)
        val pairs =
            listOf(
                Triple("GeneratedCanonicalLayoutPacks.kt", layoutPacksFile.get().asFile, expected.getValue("GeneratedCanonicalLayoutPacks.kt")),
                Triple("GeneratedCanonicalPalettes.kt", palettesFile.get().asFile, expected.getValue("GeneratedCanonicalPalettes.kt")),
                Triple("LinkpointIcons.kt", iconsFile.get().asFile, expectedIcons),
            )
        val drifted = mutableListOf<String>()
        for ((fileName, actualFile, expectedContent) in pairs) {
            if (!actualFile.isFile) {
                drifted += "$fileName (missing)"
            } else if (actualFile.readText(Charsets.UTF_8) != expectedContent) {
                drifted += "$fileName (content differs from design-tokens snapshot)"
            }
        }
        if (drifted.isNotEmpty()) {
            throw org.gradle.api.GradleException(
                "Generated design token Kotlin catalogs are out of sync with app/src/main/design-tokens/:\n" +
                    drifted.joinToString("\n") { " - $it" } +
                    "\nRun `./gradlew :app:generateDesignTokens` and commit the updated files.",
            )
        }
        val upstreamDir =
            upstreamDesignRepoDir.orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let(::File)
        SkinContractsVerifier.verify(
            skinContractsFile = skinContractsFile.get().asFile,
            canonicalTokensFile = canonicalSnapshot,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyUpstreamRemote.getOrElse(false),
        )
        val outFile = reportFile.get().asFile
        outFile.parentFile?.mkdirs()
        outFile.writeText("OK\n", Charsets.UTF_8)
    }
}

abstract class TestSkinContractsVerifierTask : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val snapshotFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val skinContractsFile: org.gradle.api.file.RegularFileProperty

    @Suppress("UNCHECKED_CAST")
    @org.gradle.api.tasks.TaskAction
    fun runSelfTests() {
        val canonicalSnapshot = snapshotFile.get().asFile
        val liveSkinContracts = skinContractsFile.get().asFile
        val tempRoot = Files.createTempDirectory("skin-contracts-verifier-test-").toFile()

        fun writeJson(
            file: File,
            data: Map<String, Any?>,
        ) {
            file.parentFile?.mkdirs()
            file.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(data)) + "\n", Charsets.UTF_8)
        }

        fun cloneLive(): MutableMap<String, Any?> {
            val raw = liveSkinContracts.readText(Charsets.UTF_8)
            return groovy.json.JsonSlurper().parseText(raw) as MutableMap<String, Any?>
        }

        fun expectFailure(
            caseName: String,
            expectedSubstring: String,
            block: () -> Unit,
        ) {
            val failure =
                try {
                    block()
                    null
                } catch (e: org.gradle.api.GradleException) {
                    e
                }
            if (failure == null) {
                throw org.gradle.api.GradleException("Expected SkinContractsVerifier failure for '$caseName', but verification passed.")
            }
            if (expectedSubstring !in failure.message.orEmpty()) {
                throw org.gradle.api.GradleException(
                    "Expected failure message for '$caseName' to contain '$expectedSubstring', got:\n${failure.message}",
                )
            }
        }

        fun runGit(
            dir: File,
            vararg args: String,
        ): String {
            val proc =
                ProcessBuilder(listOf("git", "-C", dir.absolutePath) + args.toList())
                    .redirectErrorStream(true)
                    .start()
            val output = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val code = proc.waitFor()
            if (code != 0) {
                throw org.gradle.api.GradleException("git ${args.joinToString(" ")} failed ($code): $output")
            }
            return output.trim()
        }

        try {
            // 1. Live snapshot passes offline verification.
            SkinContractsVerifier.verify(liveSkinContracts, canonicalSnapshot)

            // 2. Adding an unlisted chrome enum value fails even if hashes are recomputed.
            val unlistedMap = cloneLive()
            val chromeEnums = unlistedMap["chromeEnums"] as MutableMap<String, Any?>
            val headers = (chromeEnums["LoginHeaderStyle"] as List<Map<String, Any?>>).toMutableList()
            headers += mapOf("name" to "UNLISTED_LOCAL_HEADER", "description" to "Local-only header.")
            chromeEnums["LoginHeaderStyle"] = headers
            val recomputedUnlisted = SkinContractsVerifier.computeContentHash(unlistedMap)
            unlistedMap["contentHash"] = recomputedUnlisted
            unlistedMap["sourceContentHash"] = recomputedUnlisted
            val unlistedFile = File(tempRoot, "unlisted-enum.json")
            writeJson(unlistedFile, unlistedMap)
            expectFailure("unlisted chrome enum", "UNLISTED_LOCAL_HEADER") {
                SkinContractsVerifier.verify(unlistedFile, canonicalSnapshot)
            }

            // 3. Editing contentHash without matching sourceContentHash fails provenance check.
            val tamperedMap = cloneLive()
            val meta = tamperedMap["metadata"] as MutableMap<String, Any?>
            meta["version"] = "1.0.1"
            tamperedMap["contentHash"] = SkinContractsVerifier.computeContentHash(tamperedMap)
            val tamperedFile = File(tempRoot, "mismatched-source-hash.json")
            writeJson(tamperedFile, tamperedMap)
            expectFailure("mismatched sourceContentHash", "sourceContentHash mismatch") {
                SkinContractsVerifier.verify(tamperedFile, canonicalSnapshot)
            }

            // 4. Cross-repo git verification passes for matching commit and fails for drifted commit.
            val mockUpstreamRepo = File(tempRoot, "mock-linkpoint-design").apply { mkdirs() }
            runGit(mockUpstreamRepo, "init")
            runGit(mockUpstreamRepo, "config", "user.email", "test@linkpoint.app")
            runGit(mockUpstreamRepo, "config", "user.name", "Linkpoint Test")
            val upstreamPayload = cloneLive().apply {
                remove("sourceCommit")
                remove("contentHash")
                remove("sourceContentHash")
            }
            val upstreamContractsFile = File(mockUpstreamRepo, "docs/skin-contracts.v1.json")
            writeJson(upstreamContractsFile, upstreamPayload)
            runGit(mockUpstreamRepo, "add", "docs/skin-contracts.v1.json")
            runGit(mockUpstreamRepo, "commit", "-m", "matching upstream skin contracts")
            val matchingCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val syncedAndroid = cloneLive().apply {
                put("sourceCommit", matchingCommit)
            }
            val syncedAndroidFile = File(tempRoot, "synced-android.json")
            writeJson(syncedAndroidFile, syncedAndroid)
            SkinContractsVerifier.verify(
                skinContractsFile = syncedAndroidFile,
                canonicalTokensFile = canonicalSnapshot,
                upstreamDesignRepoDir = mockUpstreamRepo,
            )

            // Commit a drifted upstream snapshot and verify Android snapshot referencing that commit fails.
            val driftedUpstream = cloneLive().apply {
                remove("sourceCommit")
                remove("contentHash")
                remove("sourceContentHash")
                (get("metadata") as MutableMap<String, Any?>)["version"] = "1.0.9"
            }
            writeJson(upstreamContractsFile, driftedUpstream)
            runGit(mockUpstreamRepo, "add", "docs/skin-contracts.v1.json")
            runGit(mockUpstreamRepo, "commit", "-m", "drifted upstream skin contracts")
            val driftedCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val driftedAndroid = cloneLive().apply {
                put("sourceCommit", driftedCommit)
            }
            val driftedAndroidFile = File(tempRoot, "drifted-android.json")
            writeJson(driftedAndroidFile, driftedAndroid)
            expectFailure("upstream provenance mismatch", "upstream provenance mismatch") {
                SkinContractsVerifier.verify(
                    skinContractsFile = driftedAndroidFile,
                    canonicalTokensFile = canonicalSnapshot,
                    upstreamDesignRepoDir = mockUpstreamRepo,
                )
            }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}

abstract class CompilerVersionValueSource
@javax.inject.Inject
constructor(
    private val execOperations: org.gradle.process.ExecOperations,
) : org.gradle.api.provider.ValueSource<String, CompilerVersionValueSource.Parameters> {
    interface Parameters : org.gradle.api.provider.ValueSourceParameters {
        val executable: org.gradle.api.provider.Property<String>
    }

    override fun obtain(): String {
        val executable = parameters.executable.orNull?.trim().orEmpty()
        if (executable.isEmpty()) return "unknown"
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        return try {
            execOperations.exec {
                commandLine(executable, "--version")
                isIgnoreExitValue = true
                standardOutput = stdout
                errorOutput = stderr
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

interface CompileVorbisObjectParams : org.gradle.workers.WorkParameters {
    val cCompiler: org.gradle.api.provider.Property<String>
    val includeDirs: org.gradle.api.provider.ListProperty<String>
    val sourceFile: org.gradle.api.file.RegularFileProperty
    val objectFile: org.gradle.api.file.RegularFileProperty
}

abstract class CompileVorbisObjectWorkAction
@javax.inject.Inject
constructor(
    private val execOperations: org.gradle.process.ExecOperations,
) : org.gradle.workers.WorkAction<CompileVorbisObjectParams> {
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
                execOperations.exec {
                    commandLine(cmd)
                    isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw org.gradle.api.GradleException(
                    "C compiler '$cc' was not found on PATH or could not be executed. " +
                        "Install a host C compiler (cc) or set the CC environment variable.",
                    e,
                )
            }
        if (cResult.exitValue != 0) {
            throw org.gradle.api.GradleException(
                "Failed to compile ${cFile.name} with '$cc' (exit code ${cResult.exitValue}).",
            )
        }
    }
}

@org.gradle.api.tasks.CacheableTask
abstract class CompileNativeOpenJpegHostTask
@javax.inject.Inject
constructor(
    private val execOperations: org.gradle.process.ExecOperations,
) : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val openjpegDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.Input
    abstract val cCompilerExecutable: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val cCompilerVersion: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsName: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsArch: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.OutputFile
    abstract val objectFile: org.gradle.api.file.RegularFileProperty

    @org.gradle.api.tasks.TaskAction
    fun compileOpenJpeg() {
        val opjDir = openjpegDir.get().asFile
        val cc = cCompilerExecutable.get()
        val cFile = opjDir.resolve("openjp2_amalgam.c")
        val objFile = objectFile.get().asFile
        objFile.parentFile?.mkdirs()
        objFile.delete()
        val cResult =
            try {
                execOperations.exec {
                    commandLine(
                        cc,
                        "-O2",
                        "-DOPJ_STATIC",
                        "-I${opjDir.absolutePath}",
                        "-c",
                        cFile.absolutePath,
                        "-o",
                        objFile.absolutePath,
                    )
                    isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw org.gradle.api.GradleException(
                    "C compiler '$cc' was not found on PATH or could not be executed. " +
                        "Install a host C compiler (cc) or set the CC environment variable.",
                    e,
                )
            }
        if (cResult.exitValue != 0) {
            throw org.gradle.api.GradleException(
                "Failed to compile OpenJPEG source '${cFile.name}' with '$cc' (exit code ${cResult.exitValue}).",
            )
        }
    }
}

@org.gradle.api.tasks.CacheableTask
abstract class CompileNativeVorbisHostTask
@javax.inject.Inject
constructor(
    private val workerExecutor: org.gradle.workers.WorkerExecutor,
) : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val oggDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val vorbisDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.Input
    abstract val cCompilerExecutable: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val cCompilerVersion: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsName: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsArch: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.OutputFile
    abstract val oggObjectFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.OutputFile
    abstract val vorbisObjectFile: org.gradle.api.file.RegularFileProperty

    @org.gradle.api.tasks.TaskAction
    fun compileVorbis() {
        val ogg = oggDir.get().asFile
        val vorbis = vorbisDir.get().asFile
        val cc = cCompilerExecutable.get()
        val oggObj = oggObjectFile.get().asFile
        val vorbisObj = vorbisObjectFile.get().asFile
        oggObj.parentFile?.mkdirs()
        vorbisObj.parentFile?.mkdirs()

        val workQueue = workerExecutor.noIsolation()
        workQueue.submit(CompileVorbisObjectWorkAction::class.java) {
            cCompiler.set(cc)
            includeDirs.set(listOf(ogg.absolutePath))
            sourceFile.set(ogg.resolve("ogg_amalgam.c"))
            objectFile.set(oggObj)
        }
        workQueue.submit(CompileVorbisObjectWorkAction::class.java) {
            cCompiler.set(cc)
            includeDirs.set(listOf(ogg.absolutePath, vorbis.absolutePath))
            sourceFile.set(vorbis.resolve("vorbis_amalgam.c"))
            objectFile.set(vorbisObj)
        }
        workQueue.await()
    }
}

@org.gradle.api.tasks.CacheableTask
abstract class TestNativeTexcompTask
@javax.inject.Inject
constructor(
    private val execOperations: org.gradle.process.ExecOperations,
) : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val headerFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val sourceFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val testSourceFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.Input
    abstract val compilerExecutable: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val compilerVersion: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsName: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsArch: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Internal
    abstract val outputDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.OutputFile
    abstract val resultFile: org.gradle.api.file.RegularFileProperty

    @org.gradle.api.tasks.TaskAction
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
                execOperations.exec {
                    commandLine(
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
                    isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw org.gradle.api.GradleException(
                    "C++ compiler '$compiler' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw org.gradle.api.GradleException(
                "Failed to compile linkpoint_texcomp_test with '$compiler' (exit code ${compileResult.exitValue}).",
            )
        }

        val testResult =
            execOperations.exec {
                commandLine(binary.absolutePath)
                isIgnoreExitValue = true
            }
        if (testResult.exitValue != 0) {
            throw org.gradle.api.GradleException(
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

@org.gradle.api.tasks.CacheableTask
abstract class TestNativeJ2kTask
@javax.inject.Inject
constructor(
    private val execOperations: org.gradle.process.ExecOperations,
) : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val headerFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val sourceFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val testSourceFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val openjpegDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val openjpegObjectFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val corpusDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.Input
    abstract val cxxCompilerExecutable: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val cxxCompilerVersion: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsName: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsArch: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Internal
    abstract val outputDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.OutputFile
    abstract val resultFile: org.gradle.api.file.RegularFileProperty

    @org.gradle.api.tasks.TaskAction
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
                execOperations.exec {
                    commandLine(linkCmd)
                    isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw org.gradle.api.GradleException(
                    "C++ compiler '$cxx' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw org.gradle.api.GradleException(
                "Failed to compile linkpoint_j2k_test with '$cxx' (exit code ${compileResult.exitValue}).",
            )
        }

        val testResult =
            execOperations.exec {
                commandLine(binary.absolutePath, corpus.absolutePath)
                isIgnoreExitValue = true
            }
        if (testResult.exitValue != 0) {
            throw org.gradle.api.GradleException(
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

@org.gradle.api.tasks.CacheableTask
abstract class TestNativeVorbisTask
@javax.inject.Inject
constructor(
    private val execOperations: org.gradle.process.ExecOperations,
) : org.gradle.api.DefaultTask() {
    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val headerFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val sourceFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val testSourceFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val oggDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.InputDirectory
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val vorbisDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val oggObjectFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.InputFile
    @get:org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.RELATIVE)
    abstract val vorbisObjectFile: org.gradle.api.file.RegularFileProperty

    @get:org.gradle.api.tasks.Input
    abstract val cxxCompilerExecutable: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val cxxCompilerVersion: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsName: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Input
    abstract val hostOsArch: org.gradle.api.provider.Property<String>

    @get:org.gradle.api.tasks.Internal
    abstract val outputDir: org.gradle.api.file.DirectoryProperty

    @get:org.gradle.api.tasks.OutputFile
    abstract val resultFile: org.gradle.api.file.RegularFileProperty

    @org.gradle.api.tasks.TaskAction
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
                execOperations.exec {
                    commandLine(linkCmd)
                    isIgnoreExitValue = true
                }
            } catch (e: Exception) {
                throw org.gradle.api.GradleException(
                    "C++ compiler '$cxx' was not found on PATH or could not be executed. " +
                        "Install a host C++17 compiler (c++) or set the CXX environment variable.",
                    e,
                )
            }
        if (compileResult.exitValue != 0) {
            throw org.gradle.api.GradleException(
                "Failed to compile linkpoint_vorbis_test with '$cxx' (exit code ${compileResult.exitValue}).",
            )
        }

        val testResult =
            execOperations.exec {
                commandLine(binary.absolutePath)
                isIgnoreExitValue = true
            }
        if (testResult.exitValue != 0) {
            throw org.gradle.api.GradleException(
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

val canonicalTokensSnapshot = layout.projectDirectory.file("src/main/design-tokens/canonical-tokens.json")
val skinContractsSnapshot = layout.projectDirectory.file("src/main/design-tokens/skin-contracts.v1.json")
val iconRegistrySnapshot = layout.projectDirectory.file("src/main/design-tokens/icon-registry.v1.json")
val generatedLayoutPacksKt =
    layout.projectDirectory.file(
        "src/main/kotlin/app/linkpoint/viewer/theme/GeneratedCanonicalLayoutPacks.kt",
    )
val generatedPalettesKt =
    layout.projectDirectory.file(
        "src/main/kotlin/app/linkpoint/viewer/theme/GeneratedCanonicalPalettes.kt",
    )
val generatedIconsKt =
    layout.projectDirectory.file(
        "src/main/kotlin/app/linkpoint/viewer/theme/LinkpointIcons.kt",
    )

val generateDesignTokens =
    if (!isImportBuild) {
        tasks.register<GenerateDesignTokensTask>("generateDesignTokens") {
            group = "design tokens"
            description =
                "Generates immutable Kotlin canonical layout pack, palette, and icon catalogs " +
                "from canonical-tokens.json and icon-registry.v1.json."
            snapshotFile.set(canonicalTokensSnapshot)
            iconRegistryFile.set(iconRegistrySnapshot)
            layoutPacksOutputFile.set(generatedLayoutPacksKt)
            palettesOutputFile.set(generatedPalettesKt)
            iconsOutputFile.set(generatedIconsKt)
        }
    } else {
        null
    }

val verifyDesignTokensParity =
    if (!isImportBuild) {
        tasks.register<VerifyDesignTokensParityTask>("verifyDesignTokensParity") {
            group = "verification"
            description =
                "Verifies checked-in generated design token Kotlin catalogs match canonical-tokens.json " +
                "and icon-registry.v1.json (including RTL mirroring rules), and validates skin-contracts.v1.json " +
                "exact enum sets, SHA-256 contentHash, and upstream sourceContentHash provenance."
            snapshotFile.set(canonicalTokensSnapshot)
            skinContractsFile.set(skinContractsSnapshot)
            iconRegistryFile.set(iconRegistrySnapshot)
            layoutPacksFile.set(generatedLayoutPacksKt)
            palettesFile.set(generatedPalettesKt)
            iconsFile.set(generatedIconsKt)
            upstreamDesignRepoDir.set(
                providers
                    .gradleProperty("linkpoint.designRepoDir")
                    .orElse(providers.environmentVariable("LINKPOINT_DESIGN_REPO_DIR")),
            )
            verifyUpstreamRemote.set(
                providers
                    .gradleProperty("linkpoint.verifyUpstreamDesign")
                    .orElse(providers.environmentVariable("LINKPOINT_VERIFY_UPSTREAM_DESIGN"))
                    .map { it.equals("true", ignoreCase = true) },
            )
            reportFile.set(layout.buildDirectory.file("reports/design-tokens-parity.txt"))
            outputs.upToDateWhen {
                upstreamDesignRepoDir.orNull.isNullOrBlank() && !verifyUpstreamRemote.getOrElse(false)
            }
            generateDesignTokens?.let { mustRunAfter(it) }
        }
    } else {
        null
    }

if (!isImportBuild) {
    tasks.register<TestSkinContractsVerifierTask>("testSkinContractsVerifier") {
        group = "verification"
        description =
            "Runs self-tests for SkinContractsVerifier covering exact chrome enum sets and upstream sourceContentHash provenance."
        snapshotFile.set(canonicalTokensSnapshot)
        skinContractsFile.set(skinContractsSnapshot)
    }
}

tasks.named("check") {
    verifyDesignTokensParity?.let { dependsOn(it) }
}

if (!isImportBuild) {
    val hostOsNameProvider = providers.systemProperty("os.name").orElse("unknown")
    val hostOsArchProvider = providers.systemProperty("os.arch").orElse("unknown")
    val hostCCompilerProvider =
        providers
            .environmentVariable("CC")
            .map { it.trim().ifEmpty { "cc" } }
            .orElse("cc")
    val hostCxxCompilerProvider =
        providers
            .environmentVariable("CXX")
            .map { it.trim().ifEmpty { "c++" } }
            .orElse("c++")
    val hostCCompilerVersionProvider =
        providers.of(CompilerVersionValueSource::class) {
            parameters.executable.set(hostCCompilerProvider)
        }
    val hostCxxCompilerVersionProvider =
        providers.of(CompilerVersionValueSource::class) {
            parameters.executable.set(hostCxxCompilerProvider)
        }

    val testNativeTexcomp =
        if (hasNativeTexcompTestSource) {
            tasks.register<TestNativeTexcompTask>("testNativeTexcomp") {
                group = "verification"
                description = "Compiles and runs host C++17 tests for linkpoint_texcomp using CXX or c++."
                headerFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_texcomp.h"))
                sourceFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_texcomp.cpp"))
                testSourceFile.set(nativeTexcompTestSource)
                compilerExecutable.set(hostCxxCompilerProvider)
                compilerVersion.set(hostCxxCompilerVersionProvider)
                hostOsName.set(hostOsNameProvider)
                hostOsArch.set(hostOsArchProvider)
                outputDir.set(layout.buildDirectory.dir("native-tests/texcomp"))
                resultFile.set(layout.buildDirectory.file("native-tests/texcomp/test-passed.txt"))
            }
        } else {
            null
        }

    val compileNativeOpenJpegHost =
        if (hasNativeJ2kTestSource) {
            tasks.register<CompileNativeOpenJpegHostTask>("compileNativeOpenJpegHost") {
                group = "verification"
                description = "Compiles host OpenJPEG amalgamated C object for linkpoint_j2k tests using CC or cc."
                openjpegDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/openjpeg"))
                cCompilerExecutable.set(hostCCompilerProvider)
                cCompilerVersion.set(hostCCompilerVersionProvider)
                hostOsName.set(hostOsNameProvider)
                hostOsArch.set(hostOsArchProvider)
                objectFile.set(layout.buildDirectory.file("native-tests/j2k-obj/openjp2_amalgam.o"))
            }
        } else {
            null
        }

    val testNativeJ2k =
        if (hasNativeJ2kTestSource && compileNativeOpenJpegHost != null) {
            tasks.register<TestNativeJ2kTask>("testNativeJ2k") {
                group = "verification"
                description = "Compiles and runs host C++17 OpenJPEG decoder tests for linkpoint_j2k using CC/cc and CXX/c++."
                headerFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_j2k.h"))
                sourceFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_j2k.cpp"))
                testSourceFile.set(nativeJ2kTestSource)
                openjpegDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/openjpeg"))
                openjpegObjectFile.set(compileNativeOpenJpegHost.flatMap { it.objectFile })
                corpusDir.set(nativeJ2kCorpusDir)
                cxxCompilerExecutable.set(hostCxxCompilerProvider)
                cxxCompilerVersion.set(hostCxxCompilerVersionProvider)
                hostOsName.set(hostOsNameProvider)
                hostOsArch.set(hostOsArchProvider)
                outputDir.set(layout.buildDirectory.dir("native-tests/j2k"))
                resultFile.set(layout.buildDirectory.file("native-tests/j2k/test-passed.txt"))
            }
        } else {
            null
        }

    val compileNativeVorbisHost =
        if (hasNativeVorbisTestSource) {
            tasks.register<CompileNativeVorbisHostTask>("compileNativeVorbisHost") {
                group = "verification"
                description = "Compiles host libogg/libvorbisenc amalgamated C objects for linkpoint_vorbis tests using CC or cc."
                oggDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/ogg"))
                vorbisDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/vorbis"))
                cCompilerExecutable.set(hostCCompilerProvider)
                cCompilerVersion.set(hostCCompilerVersionProvider)
                hostOsName.set(hostOsNameProvider)
                hostOsArch.set(hostOsArchProvider)
                oggObjectFile.set(layout.buildDirectory.file("native-tests/vorbis-obj/ogg_amalgam.o"))
                vorbisObjectFile.set(layout.buildDirectory.file("native-tests/vorbis-obj/vorbis_amalgam.o"))
            }
        } else {
            null
        }

    val testNativeVorbis =
        if (hasNativeVorbisTestSource && compileNativeVorbisHost != null) {
            tasks.register<TestNativeVorbisTask>("testNativeVorbis") {
                group = "verification"
                description = "Compiles and runs host C++17 libogg/libvorbisenc tests for linkpoint_vorbis using CC/cc and CXX/c++."
                headerFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_vorbis.h"))
                sourceFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_vorbis.cpp"))
                testSourceFile.set(nativeVorbisTestSource)
                oggDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/ogg"))
                vorbisDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/vorbis"))
                oggObjectFile.set(compileNativeVorbisHost.flatMap { it.oggObjectFile })
                vorbisObjectFile.set(compileNativeVorbisHost.flatMap { it.vorbisObjectFile })
                cxxCompilerExecutable.set(hostCxxCompilerProvider)
                cxxCompilerVersion.set(hostCxxCompilerVersionProvider)
                hostOsName.set(hostOsNameProvider)
                hostOsArch.set(hostOsArchProvider)
                outputDir.set(layout.buildDirectory.dir("native-tests/vorbis"))
                resultFile.set(layout.buildDirectory.file("native-tests/vorbis/test-passed.txt"))
            }
        } else {
            null
        }

    tasks.named("check") {
        testNativeTexcomp?.let { dependsOn(it) }
        testNativeJ2k?.let { dependsOn(it) }
        testNativeVorbis?.let { dependsOn(it) }
    }
}

if (hasAppBenchmarkTestSources) {
    val rootProjectDir = rootProject.layout.projectDirectory
    val appBenchmarkReportDir =
        providers
            .gradleProperty("linkpoint.benchmark.reportDir")
            .map { rootProjectDir.dir(it) }
            .orElse(layout.buildDirectory.dir("reports/benchmarks"))
    tasks.register<Test>("benchmarkTest") {
        group = "verification"
        description = "Runs opt-in wall-clock microbenchmark tests for :app in isolation."
        useJUnit()
        include("**/*BenchmarkTest.class")
        maxHeapSize = "2g"
        maxParallelForks = 1
        timeout.set(Duration.ofMinutes(10))
        outputs.upToDateWhen { false }
        jvmArgumentProviders.add(BenchmarkReportDirArgProvider(appBenchmarkReportDir))
        doFirst {
            val reportDirFile = appBenchmarkReportDir.get().asFile
            if (reportDirFile.isDirectory) {
                reportDirFile.listFiles { file -> file.isFile && file.name.endsWith(".json") }?.forEach { it.delete() }
            } else {
                reportDirFile.mkdirs()
            }
        }
        val debugUnitTests = tasks.withType<Test>().matching { it.name == "testDebugUnitTest" }
        testClassesDirs = files(providers.provider { debugUnitTests.map { it.testClassesDirs } })
        classpath = files(providers.provider { debugUnitTests.map { it.classpath } })
        prepareRobolectricDependencies?.let { robolectricTask ->
            dependsOn(robolectricTask)
            jvmArgumentProviders.add(
                RobolectricOfflineArgProvider(
                    robolectricTask.map { it.destinationDir },
                ),
            )
        }
        testLogging {
            events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
            exceptionFormat = TestExceptionFormat.FULL
            showExceptions = true
            showCauses = true
            showStackTraces = true
        }
    }
}
