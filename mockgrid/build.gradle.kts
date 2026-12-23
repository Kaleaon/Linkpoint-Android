import app.linkpoint.buildlogic.configureAdaptiveMaxParallelForks
import app.linkpoint.buildlogic.resolveConfiguredMaxTestForks
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
    id("linkpoint.build-logic")
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile> { options.release.set(17) }

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
        freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
}

val hasCoreTestFixtures = rootProject.layout.projectDirectory.dir("core/src/testFixtures").asFile.isDirectory

dependencies {
    if (hasCoreTestFixtures) {
        implementation(testFixtures(project(":core")))
    }
    implementation(project(":core"))
    testImplementation(libs.junit)
}

application { mainClass.set("MockGridMainKt") }

tasks.register<JavaExec>("runOar") {
    group = "application"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("OarBuilderMainKt")
}

val mockgridTestDefaultMaxForksCap = 2
val configuredMockgridTestMaxParallelForks =
    resolveConfiguredMaxTestForks(providers, "linkpoint.mockgridTestMaxParallelForks")
val mockgridTestMaxHeapSize =
    providers
        .gradleProperty("linkpoint.mockgridTestMaxHeapSize")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "768m"

tasks.withType<Test>().configureEach {
    jvmArgs(
        "-XX:MaxMetaspaceSize=512m",
        "-XX:+UseG1GC",
        "-XX:SoftRefLRUPolicyMSPerMB=50",
    )
}

tasks.test {
    useJUnit()
    maxHeapSize = mockgridTestMaxHeapSize
    configureAdaptiveMaxParallelForks(this, configuredMockgridTestMaxParallelForks, mockgridTestDefaultMaxForksCap)
    timeout.set(Duration.ofMinutes(5))
    testLogging {
        events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}
