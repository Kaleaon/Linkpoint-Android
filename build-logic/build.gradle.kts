import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-gradle-plugin`
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(17)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}

dependencies {
    compileOnly("com.android.tools.build:gradle-api:${libs.versions.agp.get()}")
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
    testImplementation(libs.junit)
    testImplementation(gradleTestKit())
}

gradlePlugin {
    plugins {
        register("linkpointBuildLogic") {
            id = "linkpoint.build-logic"
            implementationClass = "app.linkpoint.buildlogic.LinkpointBuildLogicPlugin"
        }
        register("linkpointLintLimiter") {
            id = "linkpoint.lint-limiter"
            implementationClass = "app.linkpoint.buildlogic.LintLimiterPlugin"
        }
        register("linkpointKotlinCompileLimiter") {
            id = "linkpoint.kotlin-compile-limiter"
            implementationClass = "app.linkpoint.buildlogic.KotlinCompileLimiterPlugin"
        }
        register("linkpointRobolectricTestLimiter") {
            id = "linkpoint.robolectric-test-limiter"
            implementationClass = "app.linkpoint.buildlogic.RobolectricTestLimiterPlugin"
        }
        register("linkpointAndroidLibrary") {
            id = "linkpoint.android-library"
            implementationClass = "app.linkpoint.buildlogic.AndroidLibraryConventionPlugin"
        }
        register("linkpointVerificationDependencies") {
            id = "linkpoint.verification-dependencies"
            implementationClass = "app.linkpoint.buildlogic.VerificationDependenciesPlugin"
        }
        register("linkpointAndroidSigning") {
            id = "linkpoint.android-signing"
            implementationClass = "app.linkpoint.buildlogic.AndroidSigningPlugin"
        }
        register("linkpointGitHooks") {
            id = "linkpoint.git-hooks"
            implementationClass = "app.linkpoint.buildlogic.GitHooksConventionPlugin"
        }
    }
}
