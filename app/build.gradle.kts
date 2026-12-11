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

    fun normalizeBugReportKey(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        return if (trimmed == "BUG_REPORT_KEY_DEFAULT_VALUE") "" else trimmed
    }

    val dotEnvText =
        providers.fileContents(rootProject.layout.projectDirectory.file(".env")).asText.orNull
            ?: providers.fileContents(layout.projectDirectory.file(".env")).asText.orNull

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

        val bugReportEndpoint =
            (
                providers.gradleProperty("bugReportEndpoint").orNull?.takeIf { it.isNotBlank() }
                    ?: providers.environmentVariable("BUG_REPORT_ENDPOINT").orNull?.takeIf { it.isNotBlank() }
                    ?: readDotEnvValue(dotEnvText, "BUG_REPORT_ENDPOINT")?.takeIf { it.isNotBlank() }
                    ?: "https://bug-report-endpoint.kalaeon.workers.dev/report"
                ).trim()
        buildConfigField("String", "BUG_REPORT_ENDPOINT", escapeBuildConfigString(bugReportEndpoint))
    }

    // debug.keystore at the repo root is the project's SHARED debug keystore
    // (standard Android debug credentials: alias androiddebugkey, password
    // "android"). It is committed on purpose — .gitignore carries an explicit
    // !debug.keystore exception — so every build everywhere (CI, AI Studio,
    // local) signs with the SAME key and published APKs can update in place.
    // It is a debug key, not a store key: if Linkpoint ever ships through a
    // store, generate a private release keystore, move signing to secrets,
    // and expect a one-time uninstall for existing installs.
    // Only wire it up when the file is actually present; everywhere else,
    // fall back to the standard debug signing config so a fresh clone builds.
    val debugKeystore = file("$rootDir/debug.keystore")
    signingConfigs {
        if (debugKeystore.exists()) {
            create("debugConfig") {
                storeFile = debugKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        debug {
            val debugBugReportKey =
                normalizeBugReportKey(
                    providers.gradleProperty("debugBugReportKey").orNull,
                )
            buildConfigField("String", "BUG_REPORT_KEY", escapeBuildConfigString(debugBugReportKey))
            isPseudoLocalesEnabled = true
            signingConfig = signingConfigs.findByName("debugConfig")
                ?: signingConfigs.getByName("debug")
        }
        release {
            val releaseBugReportKey =
                normalizeBugReportKey(
                    providers.gradleProperty("bugReportKey").orNull?.takeIf { it.isNotBlank() }
                        ?: providers.environmentVariable("BUG_REPORT_KEY").orNull?.takeIf { it.isNotBlank() }
                        ?: readDotEnvValue(dotEnvText, "BUG_REPORT_KEY")?.takeIf { it.isNotBlank() },
                )
            buildConfigField("String", "BUG_REPORT_KEY", escapeBuildConfigString(releaseBugReportKey))
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the project-local debug keystore when present, else the
            // standard debug key, unless a real keystore is configured
            // (see android-kotlin/README.md).
            signingConfig = signingConfigs.findByName("debugConfig")
                ?: signingConfigs.getByName("debug")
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
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    testOptions { unitTests.isReturnDefaultValues = true }

    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        informational += "LintBaseline"
        informational += "ObsoleteLintCustomCheck"
        error += "LintBaselineFixed"
        baseline = file("lint-baseline.xml")
    }
}

dependencies {
    implementation(project(":core"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    implementation(libs.compose.ui.tooling.preview)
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
    // Real org.json for JVM unit tests (android.jar's copy is a stub that
    // returns defaults); the app itself uses the platform's org.json.
    testImplementation(libs.org.json)
    debugImplementation(libs.compose.ui.tooling)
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
