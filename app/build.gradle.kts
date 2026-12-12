import java.time.Duration
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent

plugins {
    alias(libs.plugins.android.application)
    // AGP 9 has built-in Kotlin support: applying the
    // org.jetbrains.kotlin.android plugin is a hard error since AGP 9.0
    // (first publish run on the new toolchain, Dec 1, 2026). The Compose
    // compiler plugin below is still applied explicitly.
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.linkpoint.viewer"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.linkpoint.viewer"
        minSdk = 26
        targetSdk = 35
        // The auto-publish workflow (.github/workflows/publish.yml) passes a
        // unique, ever-increasing version on every run so each published APK
        // installs over the previous one:
        //   -PlinkpointVersionCode=<int> -PlinkpointVersionName=<string>
        // Plain local builds keep the defaults below.
        versionCode = (findProperty("linkpointVersionCode") as? String)?.toIntOrNull() ?: 1
        versionName = (findProperty("linkpointVersionName") as? String) ?: "2.0.0"

        fun readDotEnvValue(envFile: java.io.File, key: String): String? {
            if (!envFile.isFile) return null
            return envFile.readLines(Charsets.UTF_8)
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) {
                        null
                    } else {
                        val k = line.substring(0, idx).trim()
                        val v = line.substring(idx + 1).trim()
                            .removeSurrounding("\"")
                            .removeSurrounding("'")
                        k to v
                    }
                }
                .firstOrNull { it.first == key }
                ?.second
        }

        fun escapeBuildConfigString(value: String): String =
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        val dotEnvFile = file("${rootDir}/.env")
        val rawBugReportKey = (
            providers.gradleProperty("bugReportKey").orNull?.takeIf { it.isNotBlank() }
                ?: providers.environmentVariable("BUG_REPORT_KEY").orNull?.takeIf { it.isNotBlank() }
                ?: readDotEnvValue(dotEnvFile, "BUG_REPORT_KEY")?.takeIf { it.isNotBlank() }
                ?: ""
            ).trim()
        val bugReportKey = if (rawBugReportKey == "BUG_REPORT_KEY_DEFAULT_VALUE") "" else rawBugReportKey
        val bugReportEndpoint = (
            providers.gradleProperty("bugReportEndpoint").orNull?.takeIf { it.isNotBlank() }
                ?: providers.environmentVariable("BUG_REPORT_ENDPOINT").orNull?.takeIf { it.isNotBlank() }
                ?: readDotEnvValue(dotEnvFile, "BUG_REPORT_ENDPOINT")?.takeIf { it.isNotBlank() }
                ?: "https://bug-report-endpoint.kalaeon.workers.dev/report"
            ).trim()
        buildConfigField("String", "BUG_REPORT_KEY", escapeBuildConfigString(bugReportKey))
        buildConfigField("String", "BUG_REPORT_ENDPOINT", escapeBuildConfigString(bugReportEndpoint))
    }

    // Release signing is supplied externally via environment variables
    // (RELEASE_KEYSTORE_PATH, RELEASE_STORE_PASSWORD, RELEASE_KEY_ALIAS,
    // RELEASE_KEY_PASSWORD). Local unconfigured release builds remain unsigned
    // (app-release-unsigned.apk). Pass -PrequireReleaseSigning=true in CI
    // publish workflows to fail closed if any signing variable is missing.
    val releaseKeystorePath = providers.environmentVariable("RELEASE_KEYSTORE_PATH").orNull?.takeIf { it.isNotBlank() }
    val releaseStorePassword = providers.environmentVariable("RELEASE_STORE_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    val releaseKeyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orNull?.takeIf { it.isNotBlank() }
    val releaseKeyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull?.takeIf { it.isNotBlank() }
    val requireReleaseSigning = providers.gradleProperty("requireReleaseSigning").orNull.equals("true", ignoreCase = true)

    val missingReleaseSigningVars = buildList {
        if (releaseKeystorePath == null) add("RELEASE_KEYSTORE_PATH")
        if (releaseStorePassword == null) add("RELEASE_STORE_PASSWORD")
        if (releaseKeyAlias == null) add("RELEASE_KEY_ALIAS")
        if (releaseKeyPassword == null) add("RELEASE_KEY_PASSWORD")
    }
    val hasReleaseSigning = missingReleaseSigningVars.isEmpty()

    if (requireReleaseSigning) {
        if (!hasReleaseSigning) {
            throw org.gradle.api.GradleException(
                "Release signing is required (-PrequireReleaseSigning=true), " +
                    "but missing environment variable(s): ${missingReleaseSigningVars.joinToString(", ")}"
            )
        }
        val keystoreFile = rootProject.file(releaseKeystorePath!!)
        if (!keystoreFile.isFile) {
            throw org.gradle.api.GradleException(
                "Release signing is required (-PrequireReleaseSigning=true), " +
                    "but RELEASE_KEYSTORE_PATH does not point to an existing file."
            )
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(releaseKeystorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isPseudoLocalesEnabled = true
            signingConfig = signingConfigs.getByName("debug")
            // Never stamp the live bug-report key into debug/unit-test
            // builds: publish.yml exports the secret into the same Gradle
            // invocation that runs testDebugUnitTest + assembleRelease, so
            // the defaultConfig field alone leaks it into debug BuildConfig
            // (AutoBugReporterTest pins blank-in-debug). Release keeps the
            // resolved key from defaultConfig.
            buildConfigField("String", "BUG_REPORT_KEY", "\"\"")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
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

    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all { test ->
            test.maxHeapSize = "2g"
            test.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
            test.timeout.set(Duration.ofMinutes(5))
            test.testLogging {
                events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
                exceptionFormat = TestExceptionFormat.FULL
                showExceptions = true
                showCauses = true
                showStackTraces = true
            }
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        // androidx.lifecycle 2.9.1 bundles a lint.jar referencing removed Kotlin UAST APIs under AGP 9.5.3.
        disable += "ObsoleteLintCustomCheck"
        informational += "LintBaseline"
        // androidx.lifecycle:lifecycle-runtime 2.9.1 ships a lint.jar referencing a Kotlin PSI
        // API removed in AGP 9.5.3; treat third-party obsolete custom lint checks as informational.
        informational += "ObsoleteLintCustomCheck"
        error += "LintBaselineFixed"
        // AGP 9.5.3 updated Kotlin UAST APIs that androidx.lifecycle:lifecycle-runtime:2.9.1's
        // bundled lint.jar still references (KtLightModifierList#getKotlinOrigin), emitting
        // ObsoleteLintCustomCheck as a warning (promoted to error by warningsAsErrors = true).
        disable += "ObsoleteLintCustomCheck"
        baseline = file("lint-baseline.xml")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.filament.android)
    implementation(libs.filamat.android)
    implementation(libs.stream.webrtc.android)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(testFixtures(project(":core")))
    // Real org.json for JVM unit tests (android.jar's copy is a stub that
    // returns defaults); the app itself uses the platform's org.json.
    testImplementation(libs.org.json)
}

// Kotlin 2.4 removed the legacy android.kotlinOptions String jvmTarget
// (a hard script-compilation error, CI Dec 1, 2026); the compilerOptions
// DSL is the replacement, matching core/ and mockgrid/.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xwarning-level=DEPRECATION:warning")
        // Kotlin 2.5 turned the unused-return-value checker on by default.
        // This codebase deliberately fire-and-forgets runCatching { } and
        // LRU-touch get() calls (~45 sites in core alone); with
        // allWarningsAsErrors that one new diagnostic reds every workflow
        // and every PR branch. The checker was never opted into here, so
        // disable it explicitly and keep warnings-as-errors for the rest.
        freeCompilerArgs.add("-Xreturn-value-checker=disable")
    }
}
