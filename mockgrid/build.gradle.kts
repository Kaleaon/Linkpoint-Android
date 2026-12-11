plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        // Kotlin 2.5 turned the unused-return-value checker on by default.
        // This codebase deliberately fire-and-forgets runCatching { } and
        // LRU-touch get() calls (~45 sites in core alone); with
        // allWarningsAsErrors that one new diagnostic reds every workflow
        // and every PR branch. The checker was never opted into here, so
        // disable it explicitly and keep warnings-as-errors for the rest.
        freeCompilerArgs.add("-Xreturn-value-checker=disable")
    }
}

dependencies {
    implementation(testFixtures(project(":core")))
    implementation(project(":core"))
}

application { mainClass.set("MockGridMainKt") }

tasks.register<JavaExec>("runOar") {
    group = "application"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("OarBuilderMainKt")
}
