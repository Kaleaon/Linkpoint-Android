package app.linkpoint.buildlogic

import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.LibraryBuildFeatures
import com.android.build.api.dsl.LibraryDefaultConfig
import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.dsl.Lint
import com.android.build.api.dsl.TestOptions
import com.android.build.api.dsl.UnitTestOptions
import org.gradle.api.Action
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.artifacts.VersionConstraint
import org.gradle.testkit.runner.GradleRunner
import org.jetbrains.kotlin.compose.compiler.gradle.ComposeCompilerGradlePluginExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmCompilerOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy
import java.util.Optional
import org.gradle.api.tasks.testing.Test as GradleTestTask

class AndroidLibraryConventionPluginTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun pureJvmAndRobolectricLibraryConventionsConfigureExpectedTestSettings() {
        val fixture = createFixture(extraArgs = emptyList())
        val result = runProbe(fixture)
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))

        val pureJvm = parseReport(File(fixture, "pure-jvm-lib/build/probe.txt"))
        assertEquals("true", pureJvm["hasKotlinCompileLimiterPlugin"])
        assertEquals("false", pureJvm["includeAndroidResources"])
        assertEquals("512m", pureJvm["maxHeapSize"])
        assertEquals("150", pureJvm["forkEvery"])
        assertTrue("Expected 512m metaspace in ${pureJvm["jvmArgs"]}", pureJvm["jvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=512m"))
        assertFalse("Unexpected 1024m metaspace in ${pureJvm["jvmArgs"]}", pureJvm["jvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=1024m"))
        assertEquals("false", pureJvm["hasRobolectricOfflineProvider"])
        assertEquals("false", pureJvm["hasSharedRobolectricConfig"])
        assertEquals("false", pureJvm["hasRobolectricLimiterPlugin"])
        assertEquals("false", pureJvm["hasPureJvmTask"])

        val robolectric = parseReport(File(fixture, "robolectric-lib/build/probe.txt"))
        assertEquals("true", robolectric["hasKotlinCompileLimiterPlugin"])
        assertEquals("true", robolectric["includeAndroidResources"])
        assertEquals("1536m", robolectric["maxHeapSize"])
        assertEquals("300", robolectric["forkEvery"])
        assertTrue("Expected 1024m metaspace in ${robolectric["jvmArgs"]}", robolectric["jvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=1024m"))
        assertFalse("Unexpected leftover 512m metaspace in ${robolectric["jvmArgs"]}", robolectric["jvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=512m"))
        assertEquals("true", robolectric["hasRobolectricOfflineProvider"])
        assertEquals("true", robolectric["hasSharedRobolectricConfig"])
        assertEquals("true", robolectric["hasRobolectricLimiterPlugin"])
        assertEquals("true", robolectric["hasPureJvmTask"])
        assertEquals("512m", robolectric["pureJvmMaxHeapSize"])
        assertEquals("150", robolectric["pureJvmForkEvery"])
        assertTrue(
            "Expected 512m metaspace on pure-JVM task in ${robolectric["pureJvmJvmArgs"]}",
            robolectric["pureJvmJvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=512m"),
        )
        assertFalse(
            "Unexpected 1024m metaspace on pure-JVM task in ${robolectric["pureJvmJvmArgs"]}",
            robolectric["pureJvmJvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=1024m"),
        )
        assertEquals("false", robolectric["pureJvmHasRobolectricOfflineProvider"])
        assertEquals("true", robolectric["debugTestDependsOnPureJvmTask"])

        val pureJvmCompose = parseReport(File(fixture, "pure-jvm-compose-lib/build/probe.txt"))
        assertEquals("true", pureJvmCompose["composeEnabled"])
        assertEquals("true", pureJvmCompose["hasComposePlugin"])
        assertEquals("true", pureJvmCompose["hasKotlinCompileLimiterPlugin"])
        assertEquals("false", pureJvmCompose["includeAndroidResources"])
        assertEquals("512m", pureJvmCompose["maxHeapSize"])
        assertEquals("150", pureJvmCompose["forkEvery"])
        assertTrue(
            "Expected 512m metaspace in ${pureJvmCompose["jvmArgs"]}",
            pureJvmCompose["jvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=512m"),
        )
        assertFalse(
            "Unexpected 1024m metaspace in ${pureJvmCompose["jvmArgs"]}",
            pureJvmCompose["jvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=1024m"),
        )
        assertEquals("false", pureJvmCompose["hasRobolectricOfflineProvider"])
        assertEquals("false", pureJvmCompose["hasSharedRobolectricConfig"])
        assertEquals("false", pureJvmCompose["hasRobolectricLimiterPlugin"])
        assertEquals("false", pureJvmCompose["hasPureJvmTask"])
        assertEquals("core.conf,viewer-data.conf", pureJvmCompose["stabilityConfigFiles"])

        val robolectricCompose = parseReport(File(fixture, "robolectric-compose-lib/build/probe.txt"))
        assertEquals("true", robolectricCompose["composeEnabled"])
        assertEquals("true", robolectricCompose["hasComposePlugin"])
        assertEquals("true", robolectricCompose["hasKotlinCompileLimiterPlugin"])
        assertEquals("true", robolectricCompose["includeAndroidResources"])
        assertEquals("1536m", robolectricCompose["maxHeapSize"])
        assertEquals("300", robolectricCompose["forkEvery"])
        assertTrue(
            "Expected 1024m metaspace in ${robolectricCompose["jvmArgs"]}",
            robolectricCompose["jvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=1024m"),
        )
        assertFalse(
            "Unexpected leftover 512m metaspace in ${robolectricCompose["jvmArgs"]}",
            robolectricCompose["jvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=512m"),
        )
        assertEquals("true", robolectricCompose["hasRobolectricOfflineProvider"])
        assertEquals("true", robolectricCompose["hasSharedRobolectricConfig"])
        assertEquals("true", robolectricCompose["hasRobolectricLimiterPlugin"])
        assertEquals("true", robolectricCompose["hasPureJvmTask"])
        assertEquals("512m", robolectricCompose["pureJvmMaxHeapSize"])
        assertEquals("150", robolectricCompose["pureJvmForkEvery"])
        assertTrue(
            "Expected 512m metaspace on pure-JVM task in ${robolectricCompose["pureJvmJvmArgs"]}",
            robolectricCompose["pureJvmJvmArgs"].orEmpty().contains("-XX:MaxMetaspaceSize=512m"),
        )
        assertEquals("false", robolectricCompose["pureJvmHasRobolectricOfflineProvider"])
        assertEquals("true", robolectricCompose["debugTestDependsOnPureJvmTask"])
        assertEquals("core.conf,world.conf", robolectricCompose["stabilityConfigFiles"])
    }

    @Test
    fun appTestMaxHeapSizeAppliesOnlyToRobolectricLibraryWhileModulePropertyOverridesPureJvm() {
        val fixture = createFixture(extraArgs = emptyList())
        val result =
            runProbe(
                fixture,
                extraArgs =
                listOf(
                    "-Plinkpoint.appTestMaxHeapSize=1280m",
                    "-Plinkpoint.pureJvmLibTestMaxHeapSize=768m",
                    "-Plinkpoint.pureJvmComposeLibTestMaxHeapSize=640m",
                ),
            )
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))

        val pureJvm = parseReport(File(fixture, "pure-jvm-lib/build/probe.txt"))
        assertEquals("768m", pureJvm["maxHeapSize"])

        val robolectric = parseReport(File(fixture, "robolectric-lib/build/probe.txt"))
        assertEquals("1280m", robolectric["maxHeapSize"])

        val pureJvmCompose = parseReport(File(fixture, "pure-jvm-compose-lib/build/probe.txt"))
        assertEquals("640m", pureJvmCompose["maxHeapSize"])

        val robolectricCompose = parseReport(File(fixture, "robolectric-compose-lib/build/probe.txt"))
        assertEquals("1280m", robolectricCompose["maxHeapSize"])
    }

    private fun createFixture(extraArgs: List<String>): File {
        val _ = extraArgs
        val fixture = temporaryFolder.newFolder("android-lib-convention-fixture")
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
            "linkpoint.robolectric-test-limiter" to RobolectricTestLimiterPlugin::class.java,
            "linkpoint.verification-dependencies" to NoOpPlugin::class.java,
            "linkpoint.git-hooks" to NoOpPlugin::class.java,
            "linkpoint.spotless" to NoOpPlugin::class.java,
            "linkpoint.android-library" to AndroidLibraryConventionPlugin::class.java,
            "linkpoint.android-compose-library" to AndroidComposeLibraryConventionPlugin::class.java,
            "linkpoint.android-library-robolectric" to AndroidLibraryRobolectricConventionPlugin::class.java,
        ).forEach { (id, type) ->
            File(pluginDescriptors, "$id.properties").writeText("implementation-class=${type.name}\n")
        }

        // Create a local test suite marker so isImportBuild(project) evaluates to false.
        check(File(fixture, "viewer-contracts/src/test").mkdirs())
        val gradleDir = File(fixture, "gradle").apply { check(mkdirs()) }
        File(gradleDir, "libs.versions.toml").writeText(
            """
            [versions]
            activityCompose = "1.10.1"
            lifecycle = "2.9.0"
            """.trimIndent() + "\n",
        )
        val stabilityDir = File(fixture, "config/compose-stability").apply { check(mkdirs()) }
        listOf(
            "core.conf",
            "world.conf",
            "viewer-contracts.conf",
            "viewer-data.conf",
            "media-audio.conf",
            "viewer-host.conf",
            "viewer-theme.conf",
            "viewer-ui-state.conf",
        ).forEach { name ->
            File(stabilityDir, name).writeText("// Empty stability config for TestKit fixture.\n")
        }
        val robolectricCacheDir = File(fixture, "build/shared-robolectric").apply { check(mkdirs()) }

        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'android-library-convention-test'
            include ':core', ':viewer-data', ':world', ':pure-jvm-lib', ':robolectric-lib', ':pure-jvm-compose-lib', ':robolectric-compose-lib'
            """.trimIndent() + "\n",
        )
        listOf("core", "viewer-data", "world").forEach { stub ->
            val stubDir = File(fixture, stub).apply { check(mkdirs()) }
            File(stubDir, "build.gradle").writeText("// Empty stub upstream module.\n")
        }
        File(fixture, "build.gradle").writeText(
            """
            configurations {
                sharedRobolectricDependenciesElements {
                    canBeConsumed = true
                    canBeResolved = false
                }
            }
            artifacts {
                sharedRobolectricDependenciesElements file('${robolectricCacheDir.absolutePath.replace("\\", "/")}')
            }
            tasks.register('probeAll') {
                dependsOn(
                    ':pure-jvm-lib:probeConfig',
                    ':robolectric-lib:probeConfig',
                    ':pure-jvm-compose-lib:probeConfig',
                    ':robolectric-compose-lib:probeConfig',
                )
            }
            """.trimIndent() + "\n",
        )

        writeModule(fixture, "pure-jvm-lib", applyCompose = false, applyRobolectric = false)
        writeModule(fixture, "robolectric-lib", applyCompose = false, applyRobolectric = true)
        writeModule(
            fixture,
            "pure-jvm-compose-lib",
            applyCompose = true,
            applyRobolectric = false,
            projectDeps = listOf("implementation project(':core')", "implementation project(':viewer-data')"),
        )
        writeModule(
            fixture,
            "robolectric-compose-lib",
            applyCompose = true,
            applyRobolectric = true,
            projectDeps = listOf("implementation project(':core')", "api project(':world')"),
        )
        return fixture
    }

    private fun writeModule(
        root: File,
        name: String,
        applyCompose: Boolean,
        applyRobolectric: Boolean,
        projectDeps: List<String> = emptyList(),
    ) {
        val moduleDir = File(root, name).apply { check(mkdirs()) }
        check(File(moduleDir, "src/test/kotlin").mkdirs())
        val basePlugin =
            if (applyCompose) {
                "    id 'linkpoint.android-compose-library'\n"
            } else {
                "    id 'linkpoint.android-library'\n"
            }
        val robolectricLine =
            if (applyRobolectric) {
                "    id 'linkpoint.android-library-robolectric'\n"
            } else {
                ""
            }
        val depsBlock =
            if (projectDeps.isEmpty()) {
                ""
            } else {
                "dependencies {\n" + projectDeps.joinToString("\n") { "    $it" } + "\n}\n"
            }
        File(moduleDir, "build.gradle").writeText(
            """
            plugins {
            $basePlugin$robolectricLine}
            ${depsBlock}tasks.register('probeConfig') {
                def outFile = layout.buildDirectory.file('probe.txt')
                def testTask = tasks.named('testDebugUnitTest', Test)
                def pureJvmTask = tasks.names.contains('testDebugJvmUnitTest') ? tasks.named('testDebugJvmUnitTest', Test) : null
                def fakeState = project.extensions.getByName('fakeAndroidLibraryState')
                def includeRes = fakeState.includeAndroidResources
                def composeEnabled = fakeState.composeEnabled
                def hasSharedConfig = configurations.findByName('sharedRobolectricDependencies') != null
                def hasLimiterPlugin = pluginManager.hasPlugin('linkpoint.robolectric-test-limiter')
                def hasComposePlugin = pluginManager.hasPlugin('org.jetbrains.kotlin.plugin.compose')
                def hasKotlinCompileLimiterPlugin = pluginManager.hasPlugin('linkpoint.kotlin-compile-limiter')
                def stabilityConfigFiles = hasComposePlugin
                    ? project.extensions.getByName('composeCompiler').stabilityConfigurationFiles.get().collect { it.asFile.name }.join(',')
                    : ''
                outputs.file(outFile)
                doLast {
                    def t = testTask.get()
                    def providers = t.jvmArgumentProviders.collect { it.class.simpleName }
                    def depNames = t.taskDependencies.getDependencies(t).collect { it.name }
                    def lines = [
                        "composeEnabled=" + composeEnabled.get(),
                        "hasComposePlugin=" + hasComposePlugin,
                        "hasKotlinCompileLimiterPlugin=" + hasKotlinCompileLimiterPlugin,
                        "includeAndroidResources=" + includeRes.get(),
                        "maxHeapSize=" + t.maxHeapSize,
                        "forkEvery=" + t.forkEvery,
                        "jvmArgs=" + t.jvmArgs.join(','),
                        "hasRobolectricOfflineProvider=" + providers.contains('RobolectricOfflineArgProvider'),
                        "hasSharedRobolectricConfig=" + hasSharedConfig,
                        "hasRobolectricLimiterPlugin=" + hasLimiterPlugin,
                        "stabilityConfigFiles=" + stabilityConfigFiles,
                        "hasPureJvmTask=" + (pureJvmTask != null),
                        "debugTestDependsOnPureJvmTask=" + depNames.contains('testDebugJvmUnitTest'),
                    ]
                    if (pureJvmTask != null) {
                        def jt = pureJvmTask.get()
                        def jProviders = jt.jvmArgumentProviders.collect { it.class.simpleName }
                        lines += [
                            "pureJvmMaxHeapSize=" + jt.maxHeapSize,
                            "pureJvmForkEvery=" + jt.forkEvery,
                            "pureJvmJvmArgs=" + jt.jvmArgs.join(','),
                            "pureJvmHasRobolectricOfflineProvider=" + jProviders.contains('RobolectricOfflineArgProvider'),
                        ]
                    }
                    def target = outFile.get().asFile
                    target.parentFile.mkdirs()
                    target.text = lines.join('\n') + '\n'
                }
            }
            """.trimIndent() + "\n",
        )
    }

    private fun runProbe(
        fixture: File,
        extraArgs: List<String> = emptyList(),
    ) = GradleRunner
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
                "probeAll",
                "--offline",
                "--no-configuration-cache",
                "-Plinkpoint.enableSpotless=false",
                "-Dorg.gradle.jvmargs=-Xmx384m",
                "--console=plain",
            ) + extraArgs,
        ).build()

    private fun parseReport(file: File): Map<String, String> = file
        .readLines()
        .filter { '=' in it }
        .associate { line ->
            val idx = line.indexOf('=')
            line.substring(0, idx) to line.substring(idx + 1)
        }
}

class NoOpPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        // No-op stub for orthogonal plugins in isolated TestKit tests.
    }
}

class FakeComposeCompilerPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val _ =
            target.extensions.create(
                "composeCompiler",
                ComposeCompilerGradlePluginExtension::class.java,
            )
    }
}

class FakeAndroidLibraryState(
    project: Project,
) {
    val includeAndroidResources = project.objects.property(Boolean::class.java).convention(false)
    val composeEnabled = project.objects.property(Boolean::class.java).convention(false)
}

class FakeAndroidLibraryPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        val state = FakeAndroidLibraryState(target)
        target.extensions.add("fakeAndroidLibraryState", state)
        target.configurations.maybeCreate("api")
        target.configurations.maybeCreate("implementation")

        val testTask = target.tasks.register("testDebugUnitTest", GradleTestTask::class.java)

        val unitTestsProxy =
            Proxy.newProxyInstance(
                UnitTestOptions::class.java.classLoader,
                arrayOf(UnitTestOptions::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "setIncludeAndroidResources" -> {
                        state.includeAndroidResources.set(args!![0] as Boolean)
                        null
                    }

                    "isIncludeAndroidResources" -> state.includeAndroidResources.get()

                    "all" -> {
                        val callback = args!![0]
                        testTask.configure { task -> invokeCallback(callback, task) }
                        null
                    }

                    else -> defaultReturnValue(method.returnType)
                }
            } as UnitTestOptions

        val testOptionsProxy =
            Proxy.newProxyInstance(
                TestOptions::class.java.classLoader,
                arrayOf(TestOptions::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "getUnitTests" -> unitTestsProxy

                    "unitTests" -> {
                        invokeCallback(args!![0], unitTestsProxy)
                        null
                    }

                    else -> defaultReturnValue(method.returnType)
                }
            } as TestOptions

        val lintInformational = mutableSetOf<String>()
        val lintError = mutableSetOf<String>()
        val lintProxy =
            Proxy.newProxyInstance(
                Lint::class.java.classLoader,
                arrayOf(Lint::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "getInformational" -> lintInformational
                    "getError" -> lintError
                    else -> defaultReturnValue(method.returnType)
                }
            } as Lint

        val defaultConfigProxy =
            Proxy.newProxyInstance(
                LibraryDefaultConfig::class.java.classLoader,
                arrayOf(LibraryDefaultConfig::class.java),
            ) { _, method, _ -> defaultReturnValue(method.returnType) } as LibraryDefaultConfig

        val buildFeaturesProxy =
            Proxy.newProxyInstance(
                LibraryBuildFeatures::class.java.classLoader,
                arrayOf(LibraryBuildFeatures::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "setCompose" -> {
                        state.composeEnabled.set((args!![0] as Boolean?) == true)
                        null
                    }

                    "getCompose" -> state.composeEnabled.get()

                    else -> defaultReturnValue(method.returnType)
                }
            } as LibraryBuildFeatures

        val libraryExtensionProxy =
            Proxy.newProxyInstance(
                LibraryExtension::class.java.classLoader,
                arrayOf(LibraryExtension::class.java, CommonExtension::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "getTestOptions" -> testOptionsProxy

                    "testOptions" -> {
                        invokeCallback(args!![0], testOptionsProxy)
                        null
                    }

                    "defaultConfig" -> {
                        invokeCallback(args!![0], defaultConfigProxy)
                        null
                    }

                    "lint" -> {
                        invokeCallback(args!![0], lintProxy)
                        null
                    }

                    "buildFeatures" -> {
                        invokeCallback(args!![0], buildFeaturesProxy)
                        null
                    }

                    "compileOptions" -> null

                    else -> defaultReturnValue(method.returnType)
                }
            } as LibraryExtension

        target.extensions.add(LibraryExtension::class.java, "android", libraryExtensionProxy)

        val freeArgs = target.objects.listProperty(String::class.java)
        val jvmTargetProp = target.objects.property(org.jetbrains.kotlin.gradle.dsl.JvmTarget::class.java)
        val warningsProp = target.objects.property(Boolean::class.java)
        val compilerOptionsProxy =
            Proxy.newProxyInstance(
                KotlinJvmCompilerOptions::class.java.classLoader,
                arrayOf(KotlinJvmCompilerOptions::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "getJvmTarget" -> jvmTargetProp
                    "getAllWarningsAsErrors" -> warningsProp
                    "getFreeCompilerArgs" -> freeArgs
                    else -> defaultReturnValue(method.returnType)
                }
            } as KotlinJvmCompilerOptions

        val kotlinExtensionProxy =
            Proxy.newProxyInstance(
                KotlinAndroidExtension::class.java.classLoader,
                arrayOf(KotlinAndroidExtension::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "getCompilerOptions" -> compilerOptionsProxy
                    else -> defaultReturnValue(method.returnType)
                }
            } as KotlinAndroidExtension

        target.extensions.add(KotlinAndroidExtension::class.java, "kotlin", kotlinExtensionProxy)

        if (target.extensions.findByType(VersionCatalogsExtension::class.java) == null) {
            val versions = mapOf("activityCompose" to "1.10.1", "lifecycle" to "2.9.0")
            val catalogProxy =
                Proxy.newProxyInstance(
                    VersionCatalog::class.java.classLoader,
                    arrayOf(VersionCatalog::class.java),
                ) { _, method, args ->
                    when (method.name) {
                        "findVersion" -> {
                            val alias = args!![0] as String
                            val v = versions[alias] ?: "1.0.0"
                            val constraint =
                                Proxy.newProxyInstance(
                                    VersionConstraint::class.java.classLoader,
                                    arrayOf(VersionConstraint::class.java),
                                ) { _, cMethod, _ ->
                                    if (cMethod.name == "getRequiredVersion") v else defaultReturnValue(cMethod.returnType)
                                } as VersionConstraint
                            Optional.of(constraint)
                        }

                        else -> defaultReturnValue(method.returnType)
                    }
                } as VersionCatalog
            val catalogsExtProxy =
                Proxy.newProxyInstance(
                    VersionCatalogsExtension::class.java.classLoader,
                    arrayOf(VersionCatalogsExtension::class.java),
                ) { _, method, _ ->
                    when (method.name) {
                        "named" -> catalogProxy
                        else -> defaultReturnValue(method.returnType)
                    }
                } as VersionCatalogsExtension
            target.extensions.add(VersionCatalogsExtension::class.java, "versionCatalogs", catalogsExtProxy)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun invokeCallback(
        callback: Any?,
        receiver: Any,
    ) {
        when (callback) {
            is Action<*> -> (callback as Action<Any>).execute(receiver)

            is Function1<*, *> -> {
                val _ = (callback as Function1<Any, Any?>).invoke(receiver)
            }
        }
    }

    private fun defaultReturnValue(type: Class<*>): Any? = when (type) {
        Boolean::class.javaPrimitiveType -> false
        Int::class.javaPrimitiveType -> 0
        Long::class.javaPrimitiveType -> 0L
        Double::class.javaPrimitiveType -> 0.0
        Float::class.javaPrimitiveType -> 0f
        else -> null
    }
}
