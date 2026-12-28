package app.linkpoint.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.testkit.runner.GradleRunner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VerificationDependenciesPluginTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun resolveVerificationDependenciesIncludesLintAndRoborazziResolvableConfigurations() {
        val fixture = temporaryFolder.newFolder("verification-deps-fixture")
        val descriptors = temporaryFolder.newFolder("descriptors")
        val pluginDescriptors =
            File(descriptors, "META-INF/gradle-plugins").apply {
                check(mkdirs())
            }
        mapOf(
            "com.android.application" to FakeVerificationAndroidApplicationPlugin::class.java,
            "linkpoint.verification-dependencies" to VerificationDependenciesPlugin::class.java,
        ).forEach { (id, type) ->
            File(pluginDescriptors, "$id.properties").writeText("implementation-class=${type.name}\n")
        }
        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'verification-deps-test'
            include ':app'
            """.trimIndent(),
        )
        val appDir = File(fixture, "app").apply { check(mkdirs()) }
        File(appDir, "build.gradle").writeText(
            """
            plugins {
                id 'com.android.application'
                id 'linkpoint.verification-dependencies'
            }
            configurations {
                androidLintTool {
                    canBeResolved = true
                    canBeConsumed = false
                }
                lintClassPath {
                    canBeResolved = true
                    canBeConsumed = false
                }
                lintChecks {
                    canBeResolved = true
                    canBeConsumed = false
                }
                debugUnitTestRuntimeClasspath {
                    canBeResolved = true
                    canBeConsumed = false
                }
                debugTestFixturesRuntimeClasspath {
                    canBeResolved = true
                    canBeConsumed = false
                }
                nonResolvableBucket {
                    canBeResolved = false
                    canBeConsumed = false
                }
            }
            """.trimIndent(),
        )

        val classpath =
            listOf(
                File(VerificationDependenciesPlugin::class.java.protectionDomain.codeSource.location.toURI()),
                File(FakeVerificationAndroidApplicationPlugin::class.java.protectionDomain.codeSource.location.toURI()),
                descriptors,
            ).distinct()
        val result =
            GradleRunner
                .create()
                .withProjectDir(fixture)
                .withPluginClasspath(classpath)
                .withArguments(
                    ":app:resolveVerificationDependencies",
                    "--info",
                    "--offline",
                    "--no-configuration-cache",
                    "-Dorg.gradle.jvmargs=-Xmx384m",
                    "--console=plain",
                ).build()

        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))
        val configLine =
            result.output
                .lineSequence()
                .firstOrNull { it.contains("Verification configurations for :app:resolveVerificationDependencies:") }
                ?: error("Expected verification configurations log line in output:\n${result.output}")

        assertTrue("Expected androidLintTool in $configLine", configLine.contains("androidLintTool"))
        assertTrue("Expected lintClassPath in $configLine", configLine.contains("lintClassPath"))
        assertTrue("Expected lintChecks in $configLine", configLine.contains("lintChecks"))
        assertTrue(
            "Expected debugUnitTestRuntimeClasspath in $configLine",
            configLine.contains("debugUnitTestRuntimeClasspath"),
        )
        assertFalse(
            "Expected testFixtures configuration to be excluded when disabled: $configLine",
            configLine.contains("debugTestFixturesRuntimeClasspath"),
        )
        assertFalse(
            "Expected non-resolvable configuration to be excluded: $configLine",
            configLine.contains("nonResolvableBucket"),
        )
    }
}

class FakeVerificationAndroidApplicationPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        // Supplies the com.android.application plugin identity for GradleRunner tests.
    }
}
