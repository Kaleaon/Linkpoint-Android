package app.linkpoint.buildlogic

import org.gradle.testkit.runner.GradleRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.tools.ToolProvider

class RobolectricTestPartitionTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun compiledClassClassifierPartitionsPureJvmAndRobolectricTestsDeterministically() {
        val srcDir = temporaryFolder.newFolder("src")
        val outDir = temporaryFolder.newFolder("classes")

        val sources =
            listOf(
                writeSource(
                    srcDir,
                    "org/junit/runner/RunWith.java",
                    """
                    package org.junit.runner;
                    import java.lang.annotation.Retention;
                    import java.lang.annotation.RetentionPolicy;
                    @Retention(RetentionPolicy.RUNTIME)
                    public @interface RunWith {
                        Class<?> value();
                    }
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "org/junit/runners/Parameterized.java",
                    """
                    package org.junit.runners;
                    public class Parameterized {}
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "org/robolectric/RobolectricTestRunner.java",
                    """
                    package org.robolectric;
                    public class RobolectricTestRunner {}
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "org/robolectric/ParameterizedRobolectricTestRunner.java",
                    """
                    package org.robolectric;
                    public class ParameterizedRobolectricTestRunner {}
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "org/robolectric/annotation/Config.java",
                    """
                    package org.robolectric.annotation;
                    import java.lang.annotation.Retention;
                    import java.lang.annotation.RetentionPolicy;
                    @Retention(RetentionPolicy.RUNTIME)
                    public @interface Config {
                        int[] sdk() default {};
                    }
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "androidx/test/ext/junit/runners/AndroidJUnit4.java",
                    """
                    package androidx.test.ext.junit.runners;
                    public class AndroidJUnit4 {}
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "app/linkpoint/sample/PlainJvmTest.java",
                    """
                    package app.linkpoint.sample;
                    public class PlainJvmTest {
                        public static class NestedHelper {}
                    }
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "app/linkpoint/sample/ParameterizedJvmTest.java",
                    """
                    package app.linkpoint.sample;
                    import org.junit.runner.RunWith;
                    import org.junit.runners.Parameterized;
                    @RunWith(Parameterized.class)
                    public class ParameterizedJvmTest {}
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "app/linkpoint/sample/SampleRobolectricTest.java",
                    """
                    package app.linkpoint.sample;
                    import org.junit.runner.RunWith;
                    import org.robolectric.RobolectricTestRunner;
                    @RunWith(RobolectricTestRunner.class)
                    public class SampleRobolectricTest {
                        public static class NestedState {}
                    }
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "app/linkpoint/sample/ParamRobolectricTest.java",
                    """
                    package app.linkpoint.sample;
                    import org.junit.runner.RunWith;
                    import org.robolectric.ParameterizedRobolectricTestRunner;
                    @RunWith(ParameterizedRobolectricTestRunner.class)
                    public class ParamRobolectricTest {}
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "app/linkpoint/sample/AndroidJUnit4RobolectricTest.java",
                    """
                    package app.linkpoint.sample;
                    import androidx.test.ext.junit.runners.AndroidJUnit4;
                    import org.junit.runner.RunWith;
                    @RunWith(AndroidJUnit4.class)
                    public class AndroidJUnit4RobolectricTest {}
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "app/linkpoint/sample/ConfigOnlyRobolectricTest.java",
                    """
                    package app.linkpoint.sample;
                    import org.robolectric.annotation.Config;
                    @Config(sdk = {35})
                    public class ConfigOnlyRobolectricTest {}
                    """.trimIndent(),
                ),
                writeSource(
                    srcDir,
                    "app/linkpoint/sample/SampleBenchmarkTest.java",
                    """
                    package app.linkpoint.sample;
                    public class SampleBenchmarkTest {}
                    """.trimIndent(),
                ),
            )

        val compiler = ToolProvider.getSystemJavaCompiler()
        val exitCode =
            compiler.run(
                null,
                null,
                null,
                *(listOf("-d", outDir.absolutePath) + sources.map(File::getAbsolutePath)).toTypedArray(),
            )
        assertEquals("Expected javac to compile synthetic test classes cleanly", 0, exitCode)

        val sampleDir = File(outDir, "app/linkpoint/sample")
        assertFalse(isRobolectricTestClassFile(File(sampleDir, "PlainJvmTest.class")))
        assertFalse(isRobolectricTestClassFile(File(sampleDir, "PlainJvmTest\$NestedHelper.class")))
        assertFalse(isRobolectricTestClassFile(File(sampleDir, "ParameterizedJvmTest.class")))

        assertTrue(isRobolectricTestClassFile(File(sampleDir, "SampleRobolectricTest.class")))
        assertTrue(isRobolectricTestClassFile(File(sampleDir, "SampleRobolectricTest\$NestedState.class")))
        assertTrue(isRobolectricTestClassFile(File(sampleDir, "ParamRobolectricTest.class")))
        assertTrue(isRobolectricTestClassFile(File(sampleDir, "AndroidJUnit4RobolectricTest.class")))
        assertTrue(isRobolectricTestClassFile(File(sampleDir, "ConfigOnlyRobolectricTest.class")))

        val report = verifyUnitTestPartition(listOf(sampleDir))
        assertEquals(emptyList<String>(), report.skippedClasses)
        assertEquals(emptyList<String>(), report.duplicateClasses)
        assertEquals(
            setOf(
                "PlainJvmTest.class",
                "PlainJvmTest\$NestedHelper.class",
                "ParameterizedJvmTest.class",
            ),
            report.pureJvmClasses.toSet(),
        )
        assertEquals(
            setOf(
                "SampleRobolectricTest.class",
                "SampleRobolectricTest\$NestedState.class",
                "ParamRobolectricTest.class",
                "AndroidJUnit4RobolectricTest.class",
                "ConfigOnlyRobolectricTest.class",
            ),
            report.robolectricClasses.toSet(),
        )
    }

    @Test
    fun robolectricTestLimiterTaskNameFilterExcludesPureJvmTasks() {
        assertTrue(RobolectricTestLimiterPlugin.isRobolectricLimitedTestTaskName("testDebugUnitTest"))
        assertTrue(RobolectricTestLimiterPlugin.isRobolectricLimitedTestTaskName("testReleaseUnitTest"))
        assertTrue(RobolectricTestLimiterPlugin.isRobolectricLimitedTestTaskName("benchmarkTest"))
        assertFalse(RobolectricTestLimiterPlugin.isRobolectricLimitedTestTaskName("testDebugJvmUnitTest"))
        assertFalse(RobolectricTestLimiterPlugin.isRobolectricLimitedTestTaskName("testReleaseJvmUnitTest"))
    }

    @Test
    fun robolectricTestLimiterSerializesRobolectricTasksWithoutBlockingPureJvmTasks() {
        val fixture = temporaryFolder.newFolder("limiter-fixture")
        val descriptors = temporaryFolder.newFolder("limiter-descriptors")
        val pluginDescriptors =
            File(descriptors, "META-INF/gradle-plugins").apply {
                check(mkdirs())
            }
        File(pluginDescriptors, "linkpoint.robolectric-test-limiter.properties").writeText(
            "implementation-class=${RobolectricTestLimiterPlugin::class.java.name}\n",
        )

        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'robolectric-limiter-selectivity'
            include ':modA', ':modB'
            """.trimIndent() + "\n",
        )
        File(fixture, "build.gradle").writeText(
            """
            tasks.register('runPureJvm') {
                dependsOn ':modA:testDebugJvmUnitTest', ':modB:testDebugJvmUnitTest'
            }
            tasks.register('runRobolectric') {
                dependsOn ':modA:testDebugUnitTest', ':modB:testDebugUnitTest'
            }
            """.trimIndent() + "\n",
        )

        writeTimedModule(fixture, "modA")
        writeTimedModule(fixture, "modB")

        val classpath =
            listOf(
                File(RobolectricTestLimiterPlugin::class.java.protectionDomain.codeSource.location.toURI()),
                descriptors,
            ).distinct()

        val pureJvmResult =
            GradleRunner
                .create()
                .withProjectDir(fixture)
                .withPluginClasspath(classpath)
                .withArguments(
                    "runPureJvm",
                    "--offline",
                    "--parallel",
                    "--max-workers=4",
                    "-Dorg.gradle.jvmargs=-Xmx384m",
                    "-Plinkpoint.maxConcurrentTestModules=1",
                    "--rerun-tasks",
                    "--console=plain",
                ).build()
        assertTrue(pureJvmResult.output, pureJvmResult.output.contains("BUILD SUCCESSFUL"))

        val pureSpanA = readSpan(fixture, "modA", "testDebugJvmUnitTest")
        val pureSpanB = readSpan(fixture, "modB", "testDebugJvmUnitTest")
        assertTrue(
            "Pure-JVM test tasks must run concurrently without claiming appRobolectricTestLimiter " +
                "(modA=$pureSpanA, modB=$pureSpanB)",
            pureSpanA.overlaps(pureSpanB),
        )

        val roboResult =
            GradleRunner
                .create()
                .withProjectDir(fixture)
                .withPluginClasspath(classpath)
                .withArguments(
                    "runRobolectric",
                    "--offline",
                    "--parallel",
                    "--max-workers=4",
                    "-Dorg.gradle.jvmargs=-Xmx384m",
                    "-Plinkpoint.maxConcurrentTestModules=1",
                    "--rerun-tasks",
                    "--console=plain",
                ).build()
        assertTrue(roboResult.output, roboResult.output.contains("BUILD SUCCESSFUL"))

        val roboSpanA = readSpan(fixture, "modA", "testDebugUnitTest")
        val roboSpanB = readSpan(fixture, "modB", "testDebugUnitTest")
        assertFalse(
            "Robolectric test tasks must be serialized by appRobolectricTestLimiter when cap=1 " +
                "(modA=$roboSpanA, modB=$roboSpanB)",
            roboSpanA.overlaps(roboSpanB),
        )
    }

    private fun writeTimedModule(
        root: File,
        name: String,
    ) {
        val moduleDir = File(root, name).apply { check(mkdirs()) }
        val dummyClassesDir = File(moduleDir, "dummy-classes").apply { check(mkdirs()) }
        File(dummyClassesDir, "Dummy.class").writeBytes(byteArrayOf(0))
        File(moduleDir, "build.gradle").writeText(
            """
            plugins {
                id 'linkpoint.robolectric-test-limiter'
            }
            ['testDebugJvmUnitTest', 'testDebugUnitTest'].each { taskName ->
                tasks.register(taskName, Test) {
                    testClassesDirs = files('dummy-classes')
                    binaryResultsDirectory.set(layout.buildDirectory.dir('test-results/' + taskName + '/binary'))
                    reports.junitXml.outputLocation.set(layout.buildDirectory.dir('test-results/' + taskName))
                    reports.html.outputLocation.set(layout.buildDirectory.dir('reports/tests/' + taskName))
                    def outFile = layout.buildDirectory.file(taskName + '.span')
                    outputs.file(outFile)
                    actions.clear()
                    doLast {
                        long begin = System.nanoTime()
                        Thread.sleep(1500L)
                        long end = System.nanoTime()
                        def target = outFile.get().asFile
                        target.parentFile.mkdirs()
                        target.text = begin + ' ' + end
                    }
                }
            }
            """.trimIndent() + "\n",
        )
    }

    private fun writeSource(
        root: File,
        relPath: String,
        content: String,
    ): File {
        val file = File(root, relPath)
        file.parentFile.mkdirs()
        file.writeText(content + "\n")
        return file
    }

    private data class Span(
        val start: Long,
        val end: Long,
    ) {
        fun overlaps(other: Span): Boolean = maxOf(start, other.start) < minOf(end, other.end)
    }

    private fun readSpan(
        fixture: File,
        module: String,
        taskName: String,
    ): Span {
        val parts = File(fixture, "$module/build/$taskName.span").readText().trim().split(" ").map(String::toLong)
        return Span(parts[0], parts[1])
    }
}
