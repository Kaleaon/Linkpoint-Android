import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-gradle-plugin`
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.spotless) apply false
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

val repoRootDir = layout.projectDirectory.dir("..")
val hasLocalTestSuites =
    listOf(
        "app/src/test",
        "viewer-contracts/src/test",
        "world/src/test",
        "viewer-data/src/test",
        "media-audio/src/test",
        "viewer-host/src/test",
        "viewer-theme/src/test",
        "viewer-ui-state/src/test",
        "viewer-ui-components/src/test",
        "viewer-host-ui/src/test",
        "feature-build-studio/src/test",
        "feature-settings/src/test",
        "feature-inventory/src/test",
        "feature-social/src/test",
        "feature-world-tools/src/test",
        "wear-contract/src/test",
        "core/src/test",
        "mockgrid",
    ).any { repoRootDir.dir(it).asFile.isDirectory }
val isImportBuild =
    providers.gradleProperty("linkpoint.importBuild").orNull?.toBoolean() == true ||
        !hasLocalTestSuites
val hasUnitTestSources =
    !isImportBuild && layout.projectDirectory.dir("src/test").asFile.isDirectory

dependencies {
    compileOnly("com.android.tools.build:gradle-api:${libs.versions.agp.get()}")
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
    compileOnly("org.jetbrains.kotlin:compose-compiler-gradle-plugin:${libs.versions.kotlin.get()}")
    compileOnly("com.diffplug.spotless:spotless-plugin-gradle:${libs.versions.spotless.get()}")
    if (hasUnitTestSources) {
        testImplementation(libs.junit)
        testImplementation(gradleTestKit())
        testImplementation("com.android.tools.build:gradle-api:${libs.versions.agp.get()}")
        testImplementation("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
        testImplementation("org.jetbrains.kotlin:compose-compiler-gradle-plugin:${libs.versions.kotlin.get()}")
    }
}

tasks.test {
    enabled = hasUnitTestSources
}

val enableSpotless =
    !isImportBuild &&
        providers
            .gradleProperty("linkpoint.enableSpotless")
            .map(String::trim)
            .filter(String::isNotEmpty)
            .map { it.equals("true", ignoreCase = true) }
            .orElse(true)
            .get()

if (enableSpotless) {
    apply(plugin = libs.plugins.spotless.get().pluginId)

    val ktlintVersion = libs.versions.ktlint.get()
    extensions.configure<com.diffplug.gradle.spotless.SpotlessExtension> {
        if (repoRootDir.file(".git").asFile.exists()) {
            val spotlessRatchetFrom =
                providers
                    .gradleProperty("spotlessRatchetFrom")
                    .map(String::trim)
                    .filter(String::isNotEmpty)
                    .orElse("origin/main")
                    .get()
            if (!spotlessRatchetFrom.equals("none", ignoreCase = true)) {
                ratchetFrom(spotlessRatchetFrom)
            }
        }
        kotlin {
            target("src/**/*.kt")
            targetExclude("**/build/**", "**/GeneratedCanonical*.kt")
            ktlint(ktlintVersion)
        }
        kotlinGradle {
            target("*.gradle.kts")
            targetExclude("**/build/**")
            ktlint(ktlintVersion)
        }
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
        register("linkpointRobolectricTestLimiter") {
            id = "linkpoint.robolectric-test-limiter"
            implementationClass = "app.linkpoint.buildlogic.RobolectricTestLimiterPlugin"
        }
        register("linkpointAndroidLibrary") {
            id = "linkpoint.android-library"
            implementationClass = "app.linkpoint.buildlogic.AndroidLibraryConventionPlugin"
        }
        register("linkpointAndroidLibraryRobolectric") {
            id = "linkpoint.android-library-robolectric"
            implementationClass = "app.linkpoint.buildlogic.AndroidLibraryRobolectricConventionPlugin"
        }
        register("linkpointAndroidComposeLibrary") {
            id = "linkpoint.android-compose-library"
            implementationClass = "app.linkpoint.buildlogic.AndroidComposeLibraryConventionPlugin"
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
        register("linkpointSpotless") {
            id = "linkpoint.spotless"
            implementationClass = "app.linkpoint.buildlogic.SpotlessConventionPlugin"
        }
    }
}
