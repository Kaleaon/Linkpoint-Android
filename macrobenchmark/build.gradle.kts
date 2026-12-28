plugins {
    id("linkpoint.android-signing")
    id("linkpoint.lint-limiter")
    id("linkpoint.verification-dependencies")
    id("linkpoint.spotless")
    alias(libs.plugins.android.test)
    // AGP 9 has built-in Kotlin support: do NOT apply org.jetbrains.kotlin.android.
}

android {
    namespace = "app.linkpoint.macrobenchmark"
    compileSdk = 37

    defaultConfig {
        minSdk = 29
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
    }

    buildTypes {
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        managedDevices {
            localDevices {
                create("pixel6Api34Atd") {
                    device = "Pixel 6"
                    apiLevel = 34
                    systemImageSource = "aosp-atd"
                    // Explicit ABI required by AGP 9.5 managed-device setup.
                    testedAbi = "x86_64"
                }
            }
        }
    }

    // Keep strict lint settings aligned with :app and :wear. Note: AGP 9.5.3's
    // LintTaskManager.createLintTasks returns early for com.android.test modules
    // (componentType.isForTesting), so AGP does not register :macrobenchmark:lintBenchmark;
    // strict enforcement relies on Kotlin -Werror/-Xreturn-value-checker=check,
    // :macrobenchmark:checkBenchmarkAarMetadata, :macrobenchmark:assembleBenchmark,
    // and repo guardrails, while this block + limiter remain ready if AGP enables lint.
    lint {
        abortOnError = true
        warningsAsErrors = true
        checkReleaseBuilds = true
        informational += "LintBaseline"
        informational += "ObsoleteLintCustomCheck"
        error += "LintBaselineFixed"
    }
}

androidComponents {
    beforeVariants(selector().all()) { variantBuilder ->
        variantBuilder.enable = variantBuilder.buildType == "benchmark"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(testFixtures(project(":core")))
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.junit)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}
