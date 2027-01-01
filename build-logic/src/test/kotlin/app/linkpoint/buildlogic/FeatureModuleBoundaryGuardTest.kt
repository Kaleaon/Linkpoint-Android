package app.linkpoint.buildlogic

import org.gradle.testkit.runner.GradleRunner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FeatureModuleBoundaryGuardTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun violationMessageFlagsCrossFeatureDependenciesOnly() {
        assertTrue(FeatureModuleBoundaryGuard.isFeatureModulePath(":feature-inventory"))
        assertFalse(FeatureModuleBoundaryGuard.isFeatureModulePath(":feature-"))
        assertFalse(FeatureModuleBoundaryGuard.isFeatureModulePath(":viewer-ui-components"))
        assertFalse(FeatureModuleBoundaryGuard.isFeatureModulePath(":app"))

        val violation =
            FeatureModuleBoundaryGuard.violationMessageOrNull(
                projectPath = ":feature-world-tools",
                configurationName = "implementation",
                dependencyPath = ":feature-settings",
            )
        assertNotNull(violation)
        assertTrue(violation.orEmpty().contains(":feature-world-tools"))
        assertTrue(violation.orEmpty().contains(":feature-settings"))
        assertTrue(violation.orEmpty().contains("implementation"))

        assertNull(
            FeatureModuleBoundaryGuard.violationMessageOrNull(
                projectPath = ":feature-world-tools",
                configurationName = "implementation",
                dependencyPath = ":viewer-host-ui",
            ),
        )
        assertNull(
            FeatureModuleBoundaryGuard.violationMessageOrNull(
                projectPath = ":app",
                configurationName = "implementation",
                dependencyPath = ":feature-world-tools",
            ),
        )
        assertNull(
            FeatureModuleBoundaryGuard.violationMessageOrNull(
                projectPath = ":feature-inventory",
                configurationName = "testImplementation",
                dependencyPath = ":feature-inventory",
            ),
        )
    }

    @Test
    fun conventionPluginRejectsFeatureDependingOnAnotherFeature() {
        val fixture = createFixture(includeCrossFeatureEdge = true)
        val result = runGradle(fixture).buildAndFail()
        assertTrue(
            "Expected cross-feature boundary error in output:\n${result.output}",
            result.output.contains("Forbidden cross-feature Gradle dependency: :feature-alpha (implementation) cannot depend on :feature-beta"),
        )
    }

    @Test
    fun conventionPluginAllowsFeatureDependingOnSharedLowerLayerModules() {
        val fixture = createFixture(includeCrossFeatureEdge = false)
        val result = runGradle(fixture).build()
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))
    }

    private fun createFixture(includeCrossFeatureEdge: Boolean): File {
        val fixture = temporaryFolder.newFolder("feature-boundary-guard-$includeCrossFeatureEdge")
        val descriptors = File(fixture, ".test-descriptors")
        val pluginDescriptors =
            File(descriptors, "META-INF/gradle-plugins").apply {
                check(mkdirs())
            }
        mapOf(
            "com.android.library" to FakeAndroidLibraryPlugin::class.java,
            "org.jetbrains.kotlin.plugin.compose" to FakeComposeCompilerPlugin::class.java,
            "linkpoint.build-logic" to LinkpointBuildLogicPlugin::class.java,
            "linkpoint.lint-limiter" to LintLimiterPlugin::class.java,
            "linkpoint.kotlin-compile-limiter" to KotlinCompileLimiterPlugin::class.java,
            "linkpoint.verification-dependencies" to NoOpPlugin::class.java,
            "linkpoint.git-hooks" to NoOpPlugin::class.java,
            "linkpoint.spotless" to NoOpPlugin::class.java,
            "linkpoint.android-library" to AndroidLibraryConventionPlugin::class.java,
            "linkpoint.android-compose-library" to AndroidComposeLibraryConventionPlugin::class.java,
        ).forEach { (id, type) ->
            File(pluginDescriptors, "$id.properties").writeText("implementation-class=${type.name}\n")
        }

        check(File(fixture, "viewer-contracts/src/test").mkdirs())
        val gradleDir = File(fixture, "gradle").apply { check(mkdirs()) }
        File(gradleDir, "libs.versions.toml").writeText(
            """
            [versions]
            activityCompose = "1.10.1"
            lifecycle = "2.9.0"
            """.trimIndent() + "\n",
        )
        File(fixture, "compose_stability.conf").writeText("// Empty stability config for TestKit fixture.\n")
        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'feature-boundary-guard-test'
            include ':viewer-ui-components', ':feature-alpha', ':feature-beta'
            """.trimIndent() + "\n",
        )
        File(fixture, "build.gradle").writeText("")

        writeLibraryModule(fixture, "viewer-ui-components", extraDependencies = "")
        writeLibraryModule(fixture, "feature-beta", extraDependencies = "")
        val alphaDeps =
            buildString {
                appendLine("    implementation(project(':viewer-ui-components'))")
                if (includeCrossFeatureEdge) {
                    appendLine("    implementation(project(':feature-beta'))")
                }
            }
        writeLibraryModule(fixture, "feature-alpha", extraDependencies = alphaDeps)
        return fixture
    }

    private fun writeLibraryModule(
        root: File,
        name: String,
        extraDependencies: String,
    ) {
        val moduleDir = File(root, name).apply { check(mkdirs()) }
        File(moduleDir, "build.gradle").writeText(
            """
            plugins {
                id 'linkpoint.android-compose-library'
            }
            configurations {
                implementation
            }
            dependencies {
            $extraDependencies}
            """.trimIndent() + "\n",
        )
    }

    private fun runGradle(fixture: File): GradleRunner = GradleRunner
        .create()
        .withProjectDir(fixture)
        .withPluginClasspath(
            (
                listOf(File(fixture, ".test-descriptors")) +
                    System
                        .getProperty("java.class.path")
                        .split(File.pathSeparator)
                        .filter { it.isNotBlank() }
                        .map(::File)
                ).distinct(),
        ).withArguments(
            listOf(
                "help",
                "--offline",
                "--no-configuration-cache",
                "-Plinkpoint.enableSpotless=false",
                "-Dorg.gradle.jvmargs=-Xmx384m",
                "--console=plain",
            ),
        )
}
