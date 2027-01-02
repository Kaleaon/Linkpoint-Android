import app.linkpoint.buildlogic.BenchmarkNativeJ2kTask
import app.linkpoint.buildlogic.BenchmarkNativeOcclusionTask
import app.linkpoint.buildlogic.BenchmarkNativeTexcompTask
import app.linkpoint.buildlogic.BenchmarkNativeVorbisTask
import app.linkpoint.buildlogic.BenchmarkReportDirArgProvider
import app.linkpoint.buildlogic.CcacheExecutableValueSource
import app.linkpoint.buildlogic.CompileFilamentMaterialsTask
import app.linkpoint.buildlogic.CompileNativeOpenJpegHostTask
import app.linkpoint.buildlogic.CompileNativeVorbisHostTask
import app.linkpoint.buildlogic.CompilerVersionValueSource
import app.linkpoint.buildlogic.DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY
import app.linkpoint.buildlogic.DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE
import app.linkpoint.buildlogic.DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS
import app.linkpoint.buildlogic.DEFAULT_JVM_UNIT_TEST_FORK_EVERY
import app.linkpoint.buildlogic.DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS
import app.linkpoint.buildlogic.DEFAULT_PURE_JVM_UNIT_TEST_MAX_HEAP_SIZE
import app.linkpoint.buildlogic.DiscoveredTestClassKeysValueSource
import app.linkpoint.buildlogic.GenerateAppFunctionsSchemaTask
import app.linkpoint.buildlogic.GenerateDesignTokensTask
import app.linkpoint.buildlogic.RobolectricOfflineArgProvider
import app.linkpoint.buildlogic.RobolectricTestClassPartitionSpec
import app.linkpoint.buildlogic.StageAppFunctionsSchemaAssetsTask
import app.linkpoint.buildlogic.StageFilamentMaterialsAssetsTask
import app.linkpoint.buildlogic.StampManifestBugReportKeyTask
import app.linkpoint.buildlogic.StampReleaseManifestTask
import app.linkpoint.buildlogic.SyncDesignContractsTask
import app.linkpoint.buildlogic.TestNativeJ2kTask
import app.linkpoint.buildlogic.TestNativeOcclusionTask
import app.linkpoint.buildlogic.TestNativeTexcompTask
import app.linkpoint.buildlogic.TestNativeVorbisTask
import app.linkpoint.buildlogic.TestSkinContractsVerifierTask
import app.linkpoint.buildlogic.VerifyDesignTokensParityTask
import app.linkpoint.buildlogic.attachUnitTestPartitionSafeguard
import app.linkpoint.buildlogic.configureAdaptiveMaxParallelForks
import app.linkpoint.buildlogic.configureRoborazziOnlyFiltering
import app.linkpoint.buildlogic.configureTestSharding
import app.linkpoint.buildlogic.configureTestWorkerIsolation
import app.linkpoint.buildlogic.configureUnitTestMethodTimeoutWatchdog
import app.linkpoint.buildlogic.createSharedRobolectricDependenciesConfiguration
import app.linkpoint.buildlogic.isImportBuild
import app.linkpoint.buildlogic.registerPureJvmUnitTestTask
import app.linkpoint.buildlogic.resolveConfiguredExcludeRoborazzi
import app.linkpoint.buildlogic.resolveConfiguredMaxTestForks
import app.linkpoint.buildlogic.resolveConfiguredRoborazziOnly
import app.linkpoint.buildlogic.resolveConfiguredTestForkEvery
import app.linkpoint.buildlogic.resolveConfiguredTestShard
import app.linkpoint.buildlogic.resolveConfiguredUnitTestMethodTimeoutSeconds
import app.linkpoint.buildlogic.resolveConfiguredUnitTestTimeoutMinutes
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
    id("linkpoint.build-logic")
    id("linkpoint.android-signing")
    id("linkpoint.lint-limiter")
    id("linkpoint.kotlin-compile-limiter")
    id("linkpoint.robolectric-test-limiter")
    id("linkpoint.verification-dependencies")
    id("linkpoint.git-hooks")
    id("linkpoint.spotless")
    alias(libs.plugins.android.application)
    // AGP 9 has built-in Kotlin support: applying the
    // org.jetbrains.kotlin.android plugin is a hard error since AGP 9.0
    // (first publish run on the new toolchain, Dec 1, 2026). The Compose
    // compiler plugin below is still applied explicitly.
    alias(libs.plugins.kotlin.compose)
}

val disableCcache =
    providers
        .gradleProperty("linkpoint.disableCcache")
        .map { it.trim().equals("true", ignoreCase = true) }
        .orElse(false)
        .get()
val pathCcacheProvider =
    providers.of(CcacheExecutableValueSource::class) {
        parameters.pathEnv.set(providers.environmentVariable("PATH").orElse(""))
        parameters.osName.set(providers.systemProperty("os.name").orElse(""))
    }
val resolvedCcachePathProvider =
    if (disableCcache) {
        providers.provider { "" }
    } else {
        providers
            .gradleProperty("linkpoint.ccachePath")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .orElse(
                providers
                    .environmentVariable("LINKPOINT_CCACHE_BIN")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() },
            )
            .orElse(
                pathCcacheProvider
                    .map { it.trim() }
                    .filter { it.isNotEmpty() },
            )
            .orElse("")
    }
val isImportBuild = isImportBuild(project)

if (!isImportBuild) {
    apply(plugin = libs.plugins.roborazzi.get().pluginId)
    extensions.configure<io.github.takahirom.roborazzi.RoborazziExtension> {
        outputDir.set(layout.projectDirectory.dir("src/test/snapshots"))
    }
}
val rootProjectDir = isolated.rootProject.projectDirectory
val hasCoreTestFixtures =
    !isImportBuild && rootProjectDir.dir("core/src/testFixtures").asFile.isDirectory
val hasWorldTestFixtures =
    !isImportBuild && rootProjectDir.dir("world/src/testFixtures").asFile.isDirectory
val hasViewerUiStateTestFixtures =
    !isImportBuild && rootProjectDir.dir("viewer-ui-state/src/testFixtures").asFile.isDirectory
val hasViewerDataTestFixtures =
    !isImportBuild && rootProjectDir.dir("viewer-data/src/testFixtures").asFile.isDirectory
val hasViewerHostTestFixtures =
    !isImportBuild && rootProjectDir.dir("viewer-host/src/testFixtures").asFile.isDirectory
val hasComposeTestSupport =
    !isImportBuild && rootProjectDir.file("compose-test-support/build.gradle.kts").asFile.isFile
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
val nativeOcclusionTestSource = layout.projectDirectory.file("src/test/cpp/linkpoint_occlusion_test.cpp")
val hasNativeOcclusionTestSource =
    !isImportBuild && nativeOcclusionTestSource.asFile.isFile
val nativeJ2kTestSource = layout.projectDirectory.file("src/test/cpp/linkpoint_j2k_test.cpp")
val nativeJ2kCorpusDir = rootProjectDir.dir("core/src/test/resources/j2k")
val hasNativeJ2kTestSource =
    !isImportBuild && nativeJ2kTestSource.asFile.isFile && nativeJ2kCorpusDir.asFile.isDirectory
val nativeVorbisTestSource = layout.projectDirectory.file("src/test/cpp/linkpoint_vorbis_test.cpp")
val hasNativeVorbisTestSource =
    !isImportBuild && nativeVorbisTestSource.asFile.isFile
val filamentMaterialsSourceDir = rootProjectDir.dir("materials")
val compileMaterialsScript = rootProjectDir.file("tools/compile_materials.sh")
val setupFilamentMatcScript = rootProjectDir.file("tools/ci/setup_filament_matc.sh")
val matcSha256Manifest = rootProjectDir.file("tools/ci/filament_matc.sha256")
val hasFilamentMaterialSources =
    filamentMaterialsSourceDir.asFile.isDirectory &&
        compileMaterialsScript.asFile.isFile &&
        matcSha256Manifest.asFile.isFile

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

val sharedRobolectricDependencies =
    if (hasAnyUnitTestSources) {
        createSharedRobolectricDependenciesConfiguration(project)
    } else {
        null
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
val recognizedInjectedAbis =
    injectedBuildAbi
        ?.split(",")
        ?.map { it.trim() }
        ?.filter { it in supportedNdkAbis }
        ?.distinct()
        .orEmpty()
val debugAbis =
    explicitDebugAbis
        ?: if (injectedBuildAbi == null) {
            listOf("arm64-v8a")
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
            listOf("arm64-v8a")
        } else {
            emptyList()
        }

val skipNativeBuild =
    providers
        .gradleProperty("linkpoint.skipNativeBuild")
        .map { it.equals("true", ignoreCase = true) }
        .orElse(false)
        .get()

if (skipNativeBuild) {
    val blockedSkipNativeTaskPattern =
        Regex(
            """^(?:assemble|bundle(?!.*ClassesTo(?:Compile|Runtime)Jar$)|package(?!(?:.*Resources$|.*UnitTestForUnitTest$))|connected|externalNativeBuild|configureCMake|buildCMake|build$)|Atd.*AndroidTest|merge.*JniLib|merge.*NativeLibs|merge.*NativeDebugMetadata""",
        )
    tasks.configureEach {
        if (blockedSkipNativeTaskPattern.containsMatchIn(name)) {
            val blockedTaskPath = path
            doFirst {
                throw org.gradle.api.GradleException(
                    "linkpoint.skipNativeBuild=true cannot be used with packaging, JNI, or device-test task(s): " +
                        "$blockedTaskPath. Omit -Plinkpoint.skipNativeBuild=true so native .so libraries are compiled and packaged.",
                )
            }
        }
    }
}

val skipFilamentMaterials =
    providers
        .gradleProperty("linkpoint.skipFilamentMaterials")
        .map { it.equals("true", ignoreCase = true) }
        .orElse(false)
        .get()

if (skipFilamentMaterials) {
    val blockedSkipFilamentMaterialsTaskPattern =
        Regex(
            """^(?:assemble|bundle(?!.*ClassesTo(?:Compile|Runtime)Jar$)|package(?!(?:.*Resources$|.*UnitTestForUnitTest$))|connected|build$)|Atd.*AndroidTest""",
        )
    tasks.configureEach {
        if (blockedSkipFilamentMaterialsTaskPattern.containsMatchIn(name)) {
            val blockedTaskPath = path
            doFirst {
                throw org.gradle.api.GradleException(
                    "linkpoint.skipFilamentMaterials=true cannot be used with packaging, bundle, APK, or device-test task(s): " +
                        "$blockedTaskPath. Omit -Plinkpoint.skipFilamentMaterials=true so Filament .filamat materials are compiled and staged.",
                )
            }
        }
    }
}

android {
    namespace = "app.linkpoint.viewer"
    compileSdk = 37
    if (!skipNativeBuild) {
        ndkVersion = "28.2.13676358"
    }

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
        providers.fileContents(rootProjectDir.file(".env")).asText.orNull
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

        val flickrConsumerKey =
            (
                providers.gradleProperty("flickrConsumerKey").orNull?.takeIf { it.isNotBlank() }
                    ?: providers.environmentVariable("FLICKR_CONSUMER_KEY").orNull?.takeIf { it.isNotBlank() }
                    ?: readDotEnvValue(dotEnvText, "FLICKR_CONSUMER_KEY")?.takeIf { it.isNotBlank() }
                    ?: ""
                ).trim()
        val flickrConsumerSecret =
            (
                providers.gradleProperty("flickrConsumerSecret").orNull?.takeIf { it.isNotBlank() }
                    ?: providers.environmentVariable("FLICKR_CONSUMER_SECRET").orNull?.takeIf { it.isNotBlank() }
                    ?: readDotEnvValue(dotEnvText, "FLICKR_CONSUMER_SECRET")?.takeIf { it.isNotBlank() }
                    ?: ""
                ).trim()
        buildConfigField("String", "FLICKR_CONSUMER_KEY", escapeBuildConfigString(flickrConsumerKey))
        buildConfigField("String", "FLICKR_CONSUMER_SECRET", escapeBuildConfigString(flickrConsumerSecret))

        if (!skipNativeBuild) {
            val ccachePath = resolvedCcachePathProvider.orNull?.trim().orEmpty()
            if (ccachePath.isNotEmpty()) {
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
    }

    signingConfigs {
        linkpointSigning.debug?.let { debugSigning ->
            getByName("debug") {
                storeFile = debugSigning.storeFile
                storePassword = debugSigning.storePassword
                keyAlias = debugSigning.keyAlias
                keyPassword = debugSigning.keyPassword
            }
        }
        linkpointSigning.release?.let { releaseSigning ->
            create("release") {
                storeFile = releaseSigning.storeFile
                storePassword = releaseSigning.storePassword
                keyAlias = releaseSigning.keyAlias
                keyPassword = releaseSigning.keyPassword
            }
        }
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
                    // to arm64-v8a by default instead of compiling multiple NDK ABIs.
                    // Override with -Plinkpoint.debugAbis=<abi1,abi2> (for example
                    // -Plinkpoint.debugAbis=x86_64 for emulator runs); Android Studio
                    // single-ABI deploys (android.injected.build.abi) pass through untouched.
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
            if (linkpointSigning.hasReleaseSigning) {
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
                    // Override release ARM-only ABIs so benchmark builds default to
                    // arm64-v8a (matching debugAbis); pass -Plinkpoint.benchmarkAbis=x86_64
                    // for managed emulators, while Android Studio single-ABI deploys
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

    if (!skipNativeBuild) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
            }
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
    val configuredAppTestMaxParallelForks =
        resolveConfiguredMaxTestForks(providers, "linkpoint.appTestMaxParallelForks")
    val configuredAppTestForkEvery =
        resolveConfiguredTestForkEvery(
            providers = providers,
            moduleProp = "linkpoint.appTestForkEvery",
            defaultForkEvery = DEFAULT_ANDROID_UNIT_TEST_FORK_EVERY,
        )
    val appUnitTestTimeoutMinutes = resolveConfiguredUnitTestTimeoutMinutes(providers, defaultMinutes = 15L)
    val appUnitTestMethodTimeoutSeconds =
        resolveConfiguredUnitTestMethodTimeoutSeconds(
            providers = providers,
            defaultSeconds = DEFAULT_ANDROID_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
        )
    val appTestMaxHeapSize =
        providers
            .gradleProperty("linkpoint.appTestMaxHeapSize")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "1536m"
    val configuredAppTestShard = resolveConfiguredTestShard(providers)
    val appTestShardTimingManifestRegularFile = rootProjectDir.file("tools/ci/app_test_shard_timings.json")
    val appTestShardTimingManifestFile = appTestShardTimingManifestRegularFile.asFile
    val appTestShardTimingManifestContent =
        if (configuredAppTestShard != null) {
            providers.fileContents(appTestShardTimingManifestRegularFile).asText.orNull
        } else {
            null
        }
    val appKnownTestClassKeys =
        if (configuredAppTestShard != null && hasAppTestSources) {
            providers
                .of(DiscoveredTestClassKeysValueSource::class) {
                    parameters.testSourceDir.set(layout.projectDirectory.dir("src/test/kotlin"))
                }.get()
        } else {
            emptyList()
        }
    val appRoborazziOnly = resolveConfiguredRoborazziOnly(providers)
    val appExcludeRoborazzi = resolveConfiguredExcludeRoborazzi(providers)
    val configuredAppJvmTestForkEvery =
        resolveConfiguredTestForkEvery(
            providers = providers,
            moduleProp = "linkpoint.appJvmTestForkEvery",
            defaultForkEvery = DEFAULT_JVM_UNIT_TEST_FORK_EVERY,
        )
    val appJvmTestMaxHeapSize =
        providers
            .gradleProperty("linkpoint.appJvmTestMaxHeapSize")
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: DEFAULT_PURE_JVM_UNIT_TEST_MAX_HEAP_SIZE
    val appJvmUnitTestMethodTimeoutSeconds =
        resolveConfiguredUnitTestMethodTimeoutSeconds(
            providers = providers,
            defaultSeconds = DEFAULT_JVM_UNIT_TEST_METHOD_TIMEOUT_SECONDS,
        )
    val appPureJvmUnitTest =
        registerPureJvmUnitTestTask(
            project = project,
            enabled = hasAppTestSources && !appRoborazziOnly,
            maxHeapSize = appJvmTestMaxHeapSize,
            configuredMaxParallelForks = configuredAppTestMaxParallelForks,
            defaultMaxForksCap = appTestDefaultMaxForksCap,
            forkEvery = configuredAppJvmTestForkEvery,
            timeoutMinutes = appUnitTestTimeoutMinutes,
            methodTimeoutSeconds = appJvmUnitTestMethodTimeoutSeconds,
        ) { jvmTest ->
            configureRoborazziOnlyFiltering(
                test = jvmTest,
                roborazziOnly = appRoborazziOnly,
                excludeRoborazzi = appExcludeRoborazzi,
            )
            configureTestSharding(
                test = jvmTest,
                shard = configuredAppTestShard,
                timingManifestFile = appTestShardTimingManifestFile,
                timingManifestContent = appTestShardTimingManifestContent,
                knownTestClassKeys = appKnownTestClassKeys,
                roborazziOnly = appRoborazziOnly,
                excludeRoborazzi = appExcludeRoborazzi,
            )
        }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.enabled = hasAppTestSources
            test.exclude("**/*BenchmarkTest.class")
            configureRoborazziOnlyFiltering(
                test = test,
                roborazziOnly = appRoborazziOnly,
                excludeRoborazzi = appExcludeRoborazzi,
            )
            configureTestSharding(
                test = test,
                shard = configuredAppTestShard,
                timingManifestFile = appTestShardTimingManifestFile,
                timingManifestContent = appTestShardTimingManifestContent,
                knownTestClassKeys = appKnownTestClassKeys,
                roborazziOnly = appRoborazziOnly,
                excludeRoborazzi = appExcludeRoborazzi,
            )
            test.maxHeapSize = appTestMaxHeapSize
            test.timeout.set(Duration.ofMinutes(appUnitTestTimeoutMinutes))
            configureUnitTestMethodTimeoutWatchdog(
                test = test,
                thresholdSeconds = appUnitTestMethodTimeoutSeconds,
            )
            configureAdaptiveMaxParallelForks(test, configuredAppTestMaxParallelForks, appTestDefaultMaxForksCap)
            configureTestWorkerIsolation(
                test = test,
                forkEvery = configuredAppTestForkEvery,
                maxMetaspaceSize = DEFAULT_ANDROID_UNIT_TEST_MAX_METASPACE_SIZE,
            )
            sharedRobolectricDependencies?.let { robolectricDeps ->
                test.jvmArgumentProviders.add(
                    RobolectricOfflineArgProvider(robolectricDeps),
                )
            }
            if (test.name == "testDebugUnitTest") {
                test.exclude(RobolectricTestClassPartitionSpec(includeRobolectric = true))
                test.inputs.property("linkpoint.unitTestPartition", "robolectric")
                attachUnitTestPartitionSafeguard(test)
                test.dependsOn(appPureJvmUnitTest)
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
            // Isolate every instrumentation @Test in its own AndroidJUnitRunner process so a
            // native or OOM crash (e.g. SwiftShader status -1) fails only that test instead of
            // aborting the remaining suite. Intentionally omit clearPackageData so
            // additionalTestOutputDir report files remain intact across isolated test processes.
            execution = "ANDROIDX_TEST_ORCHESTRATOR"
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
        .fileContents(rootProjectDir.file(".env"))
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
    if (compileFilamentMaterials != null && !skipFilamentMaterials) {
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

    fun jniLibExcludesForSelectedAbis(selectedAbis: Collection<String>): List<String> {
        if (selectedAbis.isEmpty()) return emptyList()
        val unselectedAbis = (supportedNdkAbis - selectedAbis.toSet()).sorted()
        return unselectedAbis.flatMap { abi ->
            listOf(
                "**/$abi/*.so",
                "lib/$abi/**",
            )
        }
    }

    val debugJniLibExcludes =
        jniLibExcludesForSelectedAbis(
            debugAbis.ifEmpty { recognizedInjectedAbis },
        )
    val benchmarkJniLibExcludes =
        jniLibExcludesForSelectedAbis(
            benchmarkAbis.ifEmpty { recognizedInjectedAbis },
        )

    onVariants(selector().withBuildType("debug")) { variant ->
        if (debugJniLibExcludes.isNotEmpty()) {
            variant.packaging.jniLibs.excludes.addAll(debugJniLibExcludes)
        }
    }
    if (!isImportBuild) {
        onVariants { variant ->
            if (variant.buildType == "benchmark" && benchmarkJniLibExcludes.isNotEmpty()) {
                variant.packaging.jniLibs.excludes.addAll(benchmarkJniLibExcludes)
            }
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":viewer-contracts"))
    implementation(project(":world"))
    implementation(project(":viewer-data"))
    implementation(project(":media-audio"))
    implementation(project(":viewer-host"))
    implementation(project(":viewer-theme"))
    implementation(project(":viewer-ui-state"))
    implementation(project(":viewer-ui-components"))
    implementation(project(":viewer-host-ui"))
    implementation(project(":feature-build-studio"))
    implementation(project(":feature-settings"))
    implementation(project(":feature-inventory"))
    implementation(project(":feature-social"))
    implementation(project(":feature-world-tools"))
    add("appFunctionsGeneratorClasspath", project(path = ":core", configuration = "mcpSchemaRuntimeElements"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.tracing)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.window)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.session)
    implementation(libs.okhttp)
    implementation(libs.mediapipe.tasks.vision)
    implementation(libs.camerax.core)
    implementation(libs.camerax.camera2)
    implementation(libs.camerax.lifecycle)
    implementation(libs.camerax.view)
    implementation(libs.play.services.code.scanner)
    implementation(libs.play.services.wearable)
    if (hasAnyUnitTestSources) {
        testImplementation(libs.junit)
        testImplementation(libs.coil)
        testImplementation(libs.kotlinx.coroutines.test)
        if (hasCoreTestFixtures) {
            testImplementation(testFixtures(project(":core")))
        }
        if (hasWorldTestFixtures) {
            testImplementation(testFixtures(project(":world")))
        }
        if (hasViewerUiStateTestFixtures) {
            testImplementation(testFixtures(project(":viewer-ui-state")))
        }
        if (hasViewerDataTestFixtures) {
            testImplementation(testFixtures(project(":viewer-data")))
        }
        if (hasViewerHostTestFixtures) {
            testImplementation(testFixtures(project(":viewer-host")))
        }
        if (hasComposeTestSupport) {
            testImplementation(project(":compose-test-support"))
        }
        testImplementation(platform(libs.compose.bom))
        testImplementation(libs.robolectric)
        testImplementation(libs.roborazzi)
        testImplementation(libs.roborazzi.compose)
        testImplementation(libs.roborazzi.junit.rule)
        testImplementation(libs.androidx.test.core.ktx)
        testImplementation(libs.androidx.test.ext.junit)
        testImplementation(libs.compose.ui.test.junit4)
        testImplementation(libs.filament.android)
        testImplementation(libs.androidx.appsearch)
        testImplementation(libs.androidx.biometric)
        testImplementation(libs.androidx.work.runtime) {
            isTransitive = false
        }
    }
    if (hasAnyUnitTestSources || hasAndroidTestSources) {
        debugImplementation(platform(libs.compose.bom))
        debugImplementation(libs.compose.ui.test.manifest)
    }
    if (hasAndroidTestSources) {
        androidTestImplementation(platform(libs.compose.bom))
        androidTestImplementation(libs.junit)
        androidTestImplementation(libs.kotlinx.coroutines.test)
        if (hasCoreTestFixtures) {
            androidTestImplementation(testFixtures(project(":core")))
        }
        if (hasWorldTestFixtures) {
            androidTestImplementation(testFixtures(project(":world")))
        }
        androidTestImplementation(libs.androidx.test.core.ktx)
        androidTestImplementation(libs.androidx.test.ext.junit)
        androidTestImplementation(libs.androidx.test.runner)
        androidTestImplementation(libs.androidx.test.rules)
        androidTestUtil(libs.androidx.test.orchestrator)
        androidTestImplementation(libs.compose.ui.test.junit4)
        androidTestImplementation(libs.filament.android)
        androidTestImplementation(libs.stream.webrtc.android)
        androidTestImplementation(libs.play.services.mlkit.language.id)
        androidTestImplementation(libs.mlkit.translate)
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
    stabilityConfigurationFiles.addAll(
        isolated.rootProject.projectDirectory.file("config/compose-stability/core.conf"),
        isolated.rootProject.projectDirectory.file("config/compose-stability/world.conf"),
        isolated.rootProject.projectDirectory.file("config/compose-stability/viewer-contracts.conf"),
        isolated.rootProject.projectDirectory.file("config/compose-stability/viewer-data.conf"),
        isolated.rootProject.projectDirectory.file("config/compose-stability/media-audio.conf"),
        isolated.rootProject.projectDirectory.file("config/compose-stability/viewer-host.conf"),
        isolated.rootProject.projectDirectory.file("config/compose-stability/viewer-theme.conf"),
        isolated.rootProject.projectDirectory.file("config/compose-stability/viewer-ui-state.conf"),
    )
    if (providers.gradleProperty("linkpoint.composeMetrics").orNull?.toBoolean() == true) {
        val composeCompilerOut = layout.buildDirectory.dir("compose_compiler")
        reportsDestination.set(composeCompilerOut)
        metricsDestination.set(composeCompilerOut)
    }
}

val canonicalTokensSnapshot = layout.projectDirectory.file("src/main/design-tokens/canonical-tokens.json")
val skinContractsSnapshot = layout.projectDirectory.file("src/main/design-tokens/skin-contracts.v1.json")
val skinContractsV2Snapshot = layout.projectDirectory.file("src/main/design-tokens/skin-contracts.v2.json")
val iconRegistrySnapshot = layout.projectDirectory.file("src/main/design-tokens/icon-registry.v1.json")
val screenCatalogSnapshot = layout.projectDirectory.file("src/test/resources/screen-catalog.json")
val navigationTaxonomySnapshot =
    layout.projectDirectory.file("src/test/resources/navigation/navigation-taxonomy.v1.json")
val declutterContractsSnapshot =
    layout.projectDirectory.file("src/test/resources/navigation/declutter-contracts.v1.json")
val generatedLayoutPacksKt =
    isolated.rootProject.projectDirectory.file(
        "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/GeneratedCanonicalLayoutPacks.kt",
    )
val generatedLayoutPackShardsDir =
    isolated.rootProject.projectDirectory.dir(
        "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/layouts",
    )
val generatedMotionTokensKt =
    isolated.rootProject.projectDirectory.file(
        "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/GeneratedCanonicalMotionTokens.kt",
    )
val generatedPalettesKt =
    isolated.rootProject.projectDirectory.file(
        "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/GeneratedCanonicalPalettes.kt",
    )
val generatedPaletteShardsDir =
    isolated.rootProject.projectDirectory.dir(
        "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/palettes",
    )
val generatedIconsKt =
    isolated.rootProject.projectDirectory.file(
        "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/LinkpointIcons.kt",
    )
val generatedWearTokensKt =
    isolated.rootProject.projectDirectory.file(
        "wear/src/main/kotlin/app/linkpoint/wear/ui/GeneratedWearDesignTokens.kt",
    )
val generatedWearPaletteShardsDir =
    isolated.rootProject.projectDirectory.dir(
        "wear/src/main/kotlin/app/linkpoint/wear/ui/palettes",
    )
val generatedDensityAndBevelTokensKt =
    isolated.rootProject.projectDirectory.file(
        "viewer-theme/src/main/kotlin/app/linkpoint/viewer/theme/GeneratedCanonicalDensityAndBevelTokens.kt",
    )

val generateDesignTokens =
    if (!isImportBuild) {
        tasks.register<GenerateDesignTokensTask>("generateDesignTokens") {
            group = "design tokens"
            description =
                "Generates immutable Kotlin canonical layout pack, palette, density/bevel, icon, and Wear token catalogs " +
                "from canonical-tokens.json and icon-registry.v1.json."
            snapshotFile.set(canonicalTokensSnapshot)
            iconRegistryFile.set(iconRegistrySnapshot)
            layoutPacksOutputFile.set(generatedLayoutPacksKt)
            layoutPackShardsOutputDir.set(generatedLayoutPackShardsDir)
            motionTokensOutputFile.set(generatedMotionTokensKt)
            palettesOutputFile.set(generatedPalettesKt)
            paletteShardsOutputDir.set(generatedPaletteShardsDir)
            iconsOutputFile.set(generatedIconsKt)
            wearTokensOutputFile.set(generatedWearTokensKt)
            wearPaletteShardsOutputDir.set(generatedWearPaletteShardsDir)
            densityAndBevelOutputFile.set(generatedDensityAndBevelTokensKt)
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
                "and icon-registry.v1.json (including RTL mirroring rules), and validates all seven design " +
                "contract snapshots offline or against linkpoint.designRepoDir."
            snapshotFile.set(canonicalTokensSnapshot)
            skinContractsFile.set(skinContractsSnapshot)
            skinContractsV2File.set(skinContractsV2Snapshot)
            iconRegistryFile.set(iconRegistrySnapshot)
            screenCatalogFile.set(screenCatalogSnapshot)
            navigationTaxonomyFile.set(navigationTaxonomySnapshot)
            declutterContractsFile.set(declutterContractsSnapshot)
            layoutPacksFile.set(generatedLayoutPacksKt)
            layoutPackShardsDir.set(generatedLayoutPackShardsDir)
            motionTokensFile.set(generatedMotionTokensKt)
            palettesFile.set(generatedPalettesKt)
            paletteShardsDir.set(generatedPaletteShardsDir)
            iconsFile.set(generatedIconsKt)
            wearTokensFile.set(generatedWearTokensKt)
            wearPaletteShardsDir.set(generatedWearPaletteShardsDir)
            densityAndBevelTokensFile.set(generatedDensityAndBevelTokensKt)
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

val syncDesignContracts =
    if (!isImportBuild) {
        tasks.register<SyncDesignContractsTask>("syncDesignContracts") {
            group = "design tokens"
            description =
                "Validates that linkpoint.designRepoDir is clean and merged into origin/main, syncs all seven " +
                "Android design contract snapshots with matching provenance hashes, regenerates Kotlin catalogs, " +
                "and verifies design token parity."
            designRepoDir.set(
                providers
                    .gradleProperty("linkpoint.designRepoDir")
                    .orElse(providers.environmentVariable("LINKPOINT_DESIGN_REPO_DIR")),
            )
            canonicalTokensFile.set(canonicalTokensSnapshot)
            skinContractsFile.set(skinContractsSnapshot)
            skinContractsV2File.set(skinContractsV2Snapshot)
            iconRegistryFile.set(iconRegistrySnapshot)
            screenCatalogFile.set(screenCatalogSnapshot)
            navigationTaxonomyFile.set(navigationTaxonomySnapshot)
            declutterContractsFile.set(declutterContractsSnapshot)
            generateDesignTokens?.let { finalizedBy(it) }
            verifyDesignTokensParity?.let { finalizedBy(it) }
        }
    } else {
        null
    }

generateDesignTokens?.configure {
    syncDesignContracts?.let { mustRunAfter(it) }
}
verifyDesignTokensParity?.configure {
    syncDesignContracts?.let { mustRunAfter(it) }
}

if (!isImportBuild) {
    tasks.register<TestSkinContractsVerifierTask>("testSkinContractsVerifier") {
        group = "verification"
        description =
            "Runs self-tests for SkinContractsVerifier and IconRegistryCodegen covering exact chrome enum sets " +
            "and offline/upstream sourceContentHash provenance."
        snapshotFile.set(canonicalTokensSnapshot)
        skinContractsFile.set(skinContractsSnapshot)
        skinContractsV2File.set(skinContractsV2Snapshot)
        iconRegistryFile.set(iconRegistrySnapshot)
        screenCatalogFile.set(screenCatalogSnapshot)
        navigationTaxonomyFile.set(navigationTaxonomySnapshot)
        upstreamDesignRepoDir.set(providers.gradleProperty("linkpoint.upstreamDesignRepoDir"))
        verifyUpstreamRemote.set(
            providers.gradleProperty("linkpoint.verifyUpstreamRemote").map { it.equals("true", ignoreCase = true) },
        )
        resultFile.set(layout.buildDirectory.file("reports/skin-contracts-verifier-test.txt"))
    }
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
                ccacheExecutable.set(resolvedCcachePathProvider)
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

    val testNativeOcclusion =
        if (hasNativeOcclusionTestSource) {
            tasks.register<TestNativeOcclusionTask>("testNativeOcclusion") {
                group = "verification"
                description = "Compiles and runs host C++17 tests for linkpoint_occlusion using CXX or c++."
                headerFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_occlusion.h"))
                sourceFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_occlusion.cpp"))
                testSourceFile.set(nativeOcclusionTestSource)
                ccacheExecutable.set(resolvedCcachePathProvider)
                compilerExecutable.set(hostCxxCompilerProvider)
                compilerVersion.set(hostCxxCompilerVersionProvider)
                hostOsName.set(hostOsNameProvider)
                hostOsArch.set(hostOsArchProvider)
                outputDir.set(layout.buildDirectory.dir("native-tests/occlusion"))
                resultFile.set(layout.buildDirectory.file("native-tests/occlusion/test-passed.txt"))
            }
        } else {
            null
        }

    val nativeJ2kBenchmarkSource = layout.projectDirectory.file("src/test/cpp/linkpoint_j2k_benchmark.cpp")
    val nativeVorbisBenchmarkSource = layout.projectDirectory.file("src/test/cpp/linkpoint_vorbis_benchmark.cpp")

    val compileNativeOpenJpegHost =
        if (hasNativeJ2kTestSource || (nativeJ2kBenchmarkSource.asFile.isFile && nativeJ2kCorpusDir.asFile.isDirectory)) {
            tasks.register<CompileNativeOpenJpegHostTask>("compileNativeOpenJpegHost") {
                group = "verification"
                description = "Compiles host OpenJPEG sharded C objects (-O3) for linkpoint_j2k tests and benchmarks using CC or cc."
                openjpegDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/openjpeg"))
                ccacheExecutable.set(resolvedCcachePathProvider)
                cCompilerExecutable.set(hostCCompilerProvider)
                cCompilerVersion.set(hostCCompilerVersionProvider)
                optimizationFlag.set("-O3")
                hostOsName.set(hostOsNameProvider)
                hostOsArch.set(hostOsArchProvider)
                objectFilesDir.set(layout.buildDirectory.dir("native-tests/j2k-obj"))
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
                openjpegObjectFilesDir.set(compileNativeOpenJpegHost.flatMap { it.objectFilesDir })
                corpusDir.set(nativeJ2kCorpusDir)
                ccacheExecutable.set(resolvedCcachePathProvider)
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
        if (hasNativeVorbisTestSource || nativeVorbisBenchmarkSource.asFile.isFile) {
            tasks.register<CompileNativeVorbisHostTask>("compileNativeVorbisHost") {
                group = "verification"
                description = "Compiles host libogg/libvorbisenc sharded C objects (-O3) for linkpoint_vorbis tests and benchmarks using CC or cc."
                oggDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/ogg"))
                vorbisDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/vorbis"))
                ccacheExecutable.set(resolvedCcachePathProvider)
                cCompilerExecutable.set(hostCCompilerProvider)
                cCompilerVersion.set(hostCCompilerVersionProvider)
                optimizationFlag.set("-O3")
                hostOsName.set(hostOsNameProvider)
                hostOsArch.set(hostOsArchProvider)
                oggObjectFile.set(layout.buildDirectory.file("native-tests/vorbis-obj/ogg_amalgam.o"))
                vorbisObjectFilesDir.set(layout.buildDirectory.dir("native-tests/vorbis-obj/vorbis-shards"))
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
                vorbisObjectFilesDir.set(compileNativeVorbisHost.flatMap { it.vorbisObjectFilesDir })
                ccacheExecutable.set(resolvedCcachePathProvider)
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
        testNativeOcclusion?.let { dependsOn(it) }
        testNativeJ2k?.let { dependsOn(it) }
        testNativeVorbis?.let { dependsOn(it) }
    }

    // Capture the Directory, not the Kotlin build-script instance, in this retained provider.
    val reportRootDir = rootProjectDir
    val nativeBenchmarkReportDir =
        providers
            .gradleProperty("linkpoint.benchmark.reportDir")
            .map { reportRootDir.dir(it) }
            .orElse(layout.buildDirectory.dir("reports/benchmarks"))
    val nativeBenchmarkJsonHeader = layout.projectDirectory.file("src/test/cpp/linkpoint_native_benchmark_json.h")
    val nativeTexcompBenchmarkSource = layout.projectDirectory.file("src/test/cpp/linkpoint_texcomp_benchmark.cpp")
    val nativeOcclusionBenchmarkSource = layout.projectDirectory.file("src/test/cpp/linkpoint_occlusion_benchmark.cpp")

    if (nativeTexcompBenchmarkSource.asFile.isFile) {
        tasks.register<BenchmarkNativeTexcompTask>("benchmarkNativeTexcomp") {
            group = "verification"
            description = "Compiles (-O3) and runs host C++17 benchmarks for linkpoint_texcomp, emitting schema v1 JSON."
            headerFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_texcomp.h"))
            sourceFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_texcomp.cpp"))
            benchmarkHeaderFile.set(nativeBenchmarkJsonHeader)
            benchmarkSourceFile.set(nativeTexcompBenchmarkSource)
            ccacheExecutable.set(resolvedCcachePathProvider)
            compilerExecutable.set(hostCxxCompilerProvider)
            compilerVersion.set(hostCxxCompilerVersionProvider)
            hostOsName.set(hostOsNameProvider)
            hostOsArch.set(hostOsArchProvider)
            outputDir.set(layout.buildDirectory.dir("native-benchmarks/texcomp"))
            reportFile.set(nativeBenchmarkReportDir.map { it.file("NativeTexcompBenchmark.json") })
            outputs.upToDateWhen { false }
            mustRunAfter(tasks.matching { it.name == "benchmarkTest" })
        }
    }

    if (nativeOcclusionBenchmarkSource.asFile.isFile) {
        tasks.register<BenchmarkNativeOcclusionTask>("benchmarkNativeOcclusion") {
            group = "verification"
            description = "Compiles (-O3) and runs host C++17 benchmarks for linkpoint_occlusion, emitting schema v1 JSON."
            headerFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_occlusion.h"))
            sourceFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_occlusion.cpp"))
            benchmarkHeaderFile.set(nativeBenchmarkJsonHeader)
            benchmarkSourceFile.set(nativeOcclusionBenchmarkSource)
            ccacheExecutable.set(resolvedCcachePathProvider)
            compilerExecutable.set(hostCxxCompilerProvider)
            compilerVersion.set(hostCxxCompilerVersionProvider)
            hostOsName.set(hostOsNameProvider)
            hostOsArch.set(hostOsArchProvider)
            outputDir.set(layout.buildDirectory.dir("native-benchmarks/occlusion"))
            reportFile.set(nativeBenchmarkReportDir.map { it.file("NativeOcclusionBenchmark.json") })
            outputs.upToDateWhen { false }
            mustRunAfter(tasks.matching { it.name == "benchmarkTest" })
        }
    }

    if (nativeJ2kBenchmarkSource.asFile.isFile && nativeJ2kCorpusDir.asFile.isDirectory && compileNativeOpenJpegHost != null) {
        tasks.register<BenchmarkNativeJ2kTask>("benchmarkNativeJ2k") {
            group = "verification"
            description = "Compiles (-O3) and runs host C++17 OpenJPEG benchmarks for linkpoint_j2k, emitting schema v1 JSON."
            headerFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_j2k.h"))
            sourceFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_j2k.cpp"))
            benchmarkHeaderFile.set(nativeBenchmarkJsonHeader)
            benchmarkSourceFile.set(nativeJ2kBenchmarkSource)
            openjpegDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/openjpeg"))
            openjpegObjectFilesDir.set(compileNativeOpenJpegHost.flatMap { it.objectFilesDir })
            corpusDir.set(nativeJ2kCorpusDir)
            ccacheExecutable.set(resolvedCcachePathProvider)
            cxxCompilerExecutable.set(hostCxxCompilerProvider)
            cxxCompilerVersion.set(hostCxxCompilerVersionProvider)
            hostOsName.set(hostOsNameProvider)
            hostOsArch.set(hostOsArchProvider)
            outputDir.set(layout.buildDirectory.dir("native-benchmarks/j2k"))
            reportFile.set(nativeBenchmarkReportDir.map { it.file("NativeJ2kBenchmark.json") })
            outputs.upToDateWhen { false }
            mustRunAfter(tasks.matching { it.name == "benchmarkTest" })
        }
    }

    if (nativeVorbisBenchmarkSource.asFile.isFile && compileNativeVorbisHost != null) {
        tasks.register<BenchmarkNativeVorbisTask>("benchmarkNativeVorbis") {
            group = "verification"
            description = "Compiles (-O3) and runs host C++17 Vorbis benchmarks for linkpoint_vorbis, emitting schema v1 JSON."
            headerFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_vorbis.h"))
            sourceFile.set(layout.projectDirectory.file("src/main/cpp/linkpoint_vorbis.cpp"))
            benchmarkHeaderFile.set(nativeBenchmarkJsonHeader)
            benchmarkSourceFile.set(nativeVorbisBenchmarkSource)
            oggDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/ogg"))
            vorbisDir.set(layout.projectDirectory.dir("src/main/cpp/third_party/vorbis"))
            oggObjectFile.set(compileNativeVorbisHost.flatMap { it.oggObjectFile })
            vorbisObjectFilesDir.set(compileNativeVorbisHost.flatMap { it.vorbisObjectFilesDir })
            ccacheExecutable.set(resolvedCcachePathProvider)
            cxxCompilerExecutable.set(hostCxxCompilerProvider)
            cxxCompilerVersion.set(hostCxxCompilerVersionProvider)
            hostOsName.set(hostOsNameProvider)
            hostOsArch.set(hostOsArchProvider)
            outputDir.set(layout.buildDirectory.dir("native-benchmarks/vorbis"))
            reportFile.set(nativeBenchmarkReportDir.map { it.file("NativeVorbisBenchmark.json") })
            outputs.upToDateWhen { false }
            mustRunAfter(tasks.matching { it.name == "benchmarkTest" })
        }
    }
}

if (hasAppBenchmarkTestSources) {
    // Capture the Directory, not the Kotlin build-script instance, in this retained provider.
    val reportRootDir = rootProjectDir
    val appBenchmarkReportDir =
        providers
            .gradleProperty("linkpoint.benchmark.reportDir")
            .map { reportRootDir.dir(it) }
            .orElse(layout.buildDirectory.dir("reports/benchmarks"))
    val kotlinJvmFactory =
        plugins.findPlugin(org.jetbrains.kotlin.gradle.plugin.KotlinBaseApiPlugin::class.java)
            ?: throw org.gradle.api.GradleException(
                "AGP built-in Kotlin (KotlinBaseApiPlugin) is required to register :app:compileBenchmarkTestKotlin.",
            )
    val compileBenchmarkTestKotlin =
        kotlinJvmFactory.registerKotlinJvmCompileTask("compileBenchmarkTestKotlin", "app_benchmarkTest")
    compileBenchmarkTestKotlin.configure {
        group = "build"
        description = "Compiles isolated :app microbenchmark Kotlin sources (app/src/benchmarkTest/kotlin)."
        sourceSetName.set("benchmarkTest")
        multiPlatformEnabled.set(false)
        source(layout.projectDirectory.dir("src/benchmarkTest/kotlin"))
        destinationDirectory.set(layout.buildDirectory.dir("classes/kotlin/benchmarkTest"))
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            allWarningsAsErrors.set(true)
            freeCompilerArgs.add("-Xreturn-value-checker=check")
        }
        // Mirror :app debug main classes, compile classpath (including mockable android.jar),
        // friendPaths (for internal visibility into :app main), and Compose compiler plugin
        // configuration from compileDebugUnitTestKotlin without depending on compileDebugUnitTestKotlin.
        val unitTestCompile =
            tasks.named("compileDebugUnitTestKotlin", org.jetbrains.kotlin.gradle.tasks.KotlinCompile::class.java).get()
        libraries.from(unitTestCompile.libraries)
        friendPaths.from(unitTestCompile.friendPaths)
        pluginClasspath.from(unitTestCompile.pluginClasspath)
        pluginOptions.addAll(unitTestCompile.pluginOptions)
    }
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
        val compiledBenchmarkClasses = compileBenchmarkTestKotlin.flatMap { it.destinationDirectory }
        val unitTestCompile =
            tasks.named("compileDebugUnitTestKotlin", org.jetbrains.kotlin.gradle.tasks.KotlinCompile::class.java).get()
        val benchmarkRuntimeClasses =
            configurations
                .named("debugUnitTestRuntimeClasspath")
                .map { cfg ->
                    cfg.incoming
                        .artifactView {
                            attributes {
                                attribute(
                                    org.gradle.api.attributes.Attribute.of("artifactType", String::class.java),
                                    "android-classes-jar",
                                )
                            }
                        }.files
                }
        val mockableAndroidJar =
            tasks
                .named("createMockableJar")
                .get()
                .dependsOn
                .filterIsInstance<org.gradle.api.file.FileCollection>()
        testClassesDirs = files(compiledBenchmarkClasses)
        classpath =
            files(
                compiledBenchmarkClasses,
                unitTestCompile.friendPaths,
                benchmarkRuntimeClasses,
                mockableAndroidJar,
            )
        sharedRobolectricDependencies?.let { robolectricDeps ->
            jvmArgumentProviders.add(
                RobolectricOfflineArgProvider(robolectricDeps),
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
