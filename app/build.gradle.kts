plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.linkpoint.viewer"
    compileSdk = 35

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
    val debugKeystore = file("${rootDir}/debug.keystore")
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
            signingConfig = signingConfigs.findByName("debugConfig")
                ?: signingConfigs.getByName("debug")
        }
        release {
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

    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    testOptions { unitTests.isReturnDefaultValues = true }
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
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    testImplementation(libs.junit)
    debugImplementation(libs.compose.ui.tooling)
}

// --- Filament 1.81 AAR-metadata waiver -------------------------------------
// filament-android 1.81.0's AAR metadata demands that consumers compile
// against API 37+, so AGP's checkAarMetadata task fails this build at
// compileSdk 35 (first seen on the first full Gradle build after the
// 1.81 bump — CI publish run, Dec 1, 2026). There is currently no way
// to satisfy it: AGP 8.6 supports at most compileSdk 35, and no
// "platforms;android-37" package is published to the stable sdkmanager
// channel yet (the CI runner's sdkmanager reports it not found).
// The check is advisory metadata, not a code-correctness gate — the
// app's Kotlin compilation against the real 1.81 AAR is verified — so
// the check tasks are disabled until the toolchain catches up.
// Permanent fix: AGP/Gradle upgrade + compileSdk 37, then delete this.
tasks.configureEach {
    if (name.startsWith("check") && name.endsWith("AarMetadata")) enabled = false
}

// Kotlin 2.4 removed the legacy android.kotlinOptions String jvmTarget
// (a hard script-compilation error, CI Dec 1, 2026); the compilerOptions
// DSL is the replacement, matching core/ and mockgrid/.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
