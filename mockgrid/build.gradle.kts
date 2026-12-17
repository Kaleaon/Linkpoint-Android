import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.time.Duration

plugins {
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

fun resolveMaxTestForks(
    moduleProp: String,
    defaultCap: Int = 2,
): Int {
    val raw =
        providers.gradleProperty(moduleProp).orNull
            ?: providers.gradleProperty("linkpoint.maxTestForks").orNull
    if (raw != null) {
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
    return (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, defaultCap)
}

val mockgridTestMaxParallelForks = resolveMaxTestForks("linkpoint.mockgridTestMaxParallelForks")
val mockgridTestMaxHeapSize =
    providers
        .gradleProperty("linkpoint.mockgridTestMaxHeapSize")
        .orNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: "768m"

tasks.test {
    useJUnit()
    maxHeapSize = mockgridTestMaxHeapSize
    maxParallelForks = mockgridTestMaxParallelForks
    timeout.set(Duration.ofMinutes(5))
    testLogging {
        events(TestLogEvent.FAILED, TestLogEvent.SKIPPED)
        exceptionFormat = TestExceptionFormat.FULL
        showExceptions = true
        showCauses = true
        showStackTraces = true
    }
}
