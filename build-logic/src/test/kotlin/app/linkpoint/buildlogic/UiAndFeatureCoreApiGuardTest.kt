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

class UiAndFeatureCoreApiGuardTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun violationMessageFlagsDirectAndTransitiveCoreApiExportsOnUiAndFeatureModules() {
        assertTrue(UiAndFeatureCoreApiGuard.isGuardedModulePath(":viewer-theme"))
        assertTrue(UiAndFeatureCoreApiGuard.isGuardedModulePath(":viewer-ui-state"))
        assertTrue(UiAndFeatureCoreApiGuard.isGuardedModulePath(":viewer-ui-components"))
        assertTrue(UiAndFeatureCoreApiGuard.isGuardedModulePath(":viewer-host-ui"))
        assertTrue(UiAndFeatureCoreApiGuard.isGuardedModulePath(":feature-inventory"))
        assertFalse(UiAndFeatureCoreApiGuard.isGuardedModulePath(":viewer-contracts"))
        assertFalse(UiAndFeatureCoreApiGuard.isGuardedModulePath(":app"))

        val directCoreViolation =
            UiAndFeatureCoreApiGuard.violationMessageOrNull(
                projectPath = ":feature-social",
                configurationName = "api",
                dependencyPath = ":core",
            )
        assertNotNull(directCoreViolation)
        assertTrue(directCoreViolation.orEmpty().contains(":feature-social"))
        assertTrue(directCoreViolation.orEmpty().contains(":core"))

        val transitiveContractsViolation =
            UiAndFeatureCoreApiGuard.violationMessageOrNull(
                projectPath = ":viewer-ui-components",
                configurationName = "debugApi",
                dependencyPath = ":viewer-contracts",
            )
        assertNotNull(transitiveContractsViolation)
        assertTrue(transitiveContractsViolation.orEmpty().contains(":viewer-ui-components"))
        assertTrue(transitiveContractsViolation.orEmpty().contains(":viewer-contracts"))

        assertNull(
            UiAndFeatureCoreApiGuard.violationMessageOrNull(
                projectPath = ":viewer-ui-components",
                configurationName = "implementation",
                dependencyPath = ":core",
            ),
        )
        assertNull(
            UiAndFeatureCoreApiGuard.violationMessageOrNull(
                projectPath = ":viewer-contracts",
                configurationName = "api",
                dependencyPath = ":core",
            ),
        )
        assertNull(
            UiAndFeatureCoreApiGuard.violationMessageOrNull(
                projectPath = ":viewer-ui-state",
                configurationName = "testFixturesApi",
                dependencyPath = ":core",
            ),
        )
    }

    @Test
    fun conventionPluginRejectsUiModuleExportingCoreViaApi() {
        val fixture = createFixture(apiDependency = ":core")
        val result = runGradle(fixture).buildAndFail()
        assertTrue(
            "Expected transitive :core ABI export error in output:\n${result.output}",
            result.output.contains("Forbidden transitive :core ABI export: :viewer-ui-components (api) cannot export :core via api()"),
        )
    }

    @Test
    fun conventionPluginRejectsFeatureModuleExportingViewerContractsViaApi() {
        val fixture = createFixture(apiDependency = ":viewer-contracts")
        val result = runGradle(fixture).buildAndFail()
        assertTrue(
            "Expected transitive :core ABI export error in output:\n${result.output}",
            result.output.contains("Forbidden transitive :core ABI export: :viewer-ui-components (api) cannot export :viewer-contracts via api()"),
        )
    }

    @Test
    fun conventionPluginAllowsImplementationDependencyOnCoreAndViewerContracts() {
        val fixture = createFixture(apiDependency = null)
        val result = runGradle(fixture).build()
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))
    }

    private fun createFixture(apiDependency: String?): File {
        val suffix = apiDependency?.removePrefix(":") ?: "allowed"
        val fixture = temporaryFolder.newFolder("core-api-guard-$suffix")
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
        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'core-api-guard-test'
            include ':core', ':viewer-contracts', ':viewer-ui-components'
            """.trimIndent() + "\n",
        )
        File(fixture, "build.gradle").writeText("")

        writeLibraryModule(fixture, "core", extraDependencies = "")
        writeLibraryModule(fixture, "viewer-contracts", extraDependencies = "    api(project(':core'))\n")
        val uiDeps =
            buildString {
                if (apiDependency != null) {
                    appendLine("    api(project('$apiDependency'))")
                } else {
                    appendLine("    implementation(project(':core'))")
                    appendLine("    implementation(project(':viewer-contracts'))")
                }
            }
        writeLibraryModule(fixture, "viewer-ui-components", extraDependencies = uiDeps)
        return fixture
    }

    private fun writeLibraryModule(
        root: File,
        name: String,
        extraDependencies: String,
    ) {
        val moduleDir = File(root, name).apply {
            val _ = mkdirs()
            check(isDirectory)
        }
        File(moduleDir, "build.gradle").writeText(
            """
            plugins {
                id 'linkpoint.android-library'
            }
            configurations {
                api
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
