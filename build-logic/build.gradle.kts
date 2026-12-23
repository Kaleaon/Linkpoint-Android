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
    }
}
