package app.linkpoint.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.file.FilePermissions
import org.gradle.api.file.FileTreeElement
import org.gradle.api.file.RelativePath
import org.gradle.api.tasks.util.PatternSet
import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import org.gradle.api.tasks.testing.Test as GradleTestTask

class TestShardPartitionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun projectWithGradleProperties(props: Map<String, String>) = ProjectBuilder.builder()
        .withProjectDir(
            tempFolder.newFolder().also { dir ->
                if (props.isNotEmpty()) {
                    File(dir, "gradle.properties").writeText(
                        props.entries.joinToString("\n") { (k, v) -> "$k=$v" } + "\n",
                    )
                }
            },
        )
        .build()

    private fun resolveAppTestKotlinDir(): File {
        var dir: File? = File(System.getProperty("user.dir")).canonicalFile
        while (dir != null) {
            val candidate = File(dir, "app/src/test/kotlin")
            if (candidate.isDirectory) {
                return candidate
            }
            dir = dir.parentFile
        }
        error("Could not locate app/src/test/kotlin from ${System.getProperty("user.dir")}")
    }

    private fun fakeFileTreeElement(
        relativePath: String,
        isDirectory: Boolean = false,
    ): FileTreeElement = object : FileTreeElement {
        private val parsedPath = RelativePath.parse(!isDirectory, relativePath)

        override fun getFile(): File = File(relativePath)

        override fun isDirectory(): Boolean = isDirectory

        override fun getLastModified(): Long = 0L

        override fun getSize(): Long = 0L

        override fun open(): InputStream = throw UnsupportedOperationException()

        override fun copyTo(output: OutputStream) = throw UnsupportedOperationException()

        override fun copyTo(target: File): Boolean = throw UnsupportedOperationException()

        override fun getName(): String = parsedPath.lastName

        override fun getPath(): String = parsedPath.pathString

        override fun getRelativePath(): RelativePath = parsedPath

        override fun getPermissions(): FilePermissions = throw UnsupportedOperationException()
    }

    @Test
    fun canonicalKeyGroupsNestedAndAnonymousClassesWithOuterClass() {
        val outer = "app/linkpoint/viewer/ui/ExampleTest.class"
        val nested = "app/linkpoint/viewer/ui/ExampleTest\$Nested.class"
        val companion = "app/linkpoint/viewer/ui/ExampleTest\$Companion.class"
        val anonymous = "app/linkpoint/viewer/ui/ExampleTest\$1.class"
        val windowsPath = "app\\linkpoint\\viewer\\ui\\ExampleTest\$Nested.class"

        val expected = "app/linkpoint/viewer/ui/ExampleTest"
        assertEquals(expected, canonicalTestShardKey(outer))
        assertEquals(expected, canonicalTestShardKey(nested))
        assertEquals(expected, canonicalTestShardKey(companion))
        assertEquals(expected, canonicalTestShardKey(anonymous))
        assertEquals(expected, canonicalTestShardKey(windowsPath))

        for (shardCount in listOf(1, 2, 3, 4, 5, 8)) {
            val expectedShard = testShardForClass(outer, shardCount)
            assertEquals(expectedShard, testShardForClass(nested, shardCount))
            assertEquals(expectedShard, testShardForClass(companion, shardCount))
            assertEquals(expectedShard, testShardForClass(anonymous, shardCount))
            assertEquals(expectedShard, testShardForClass(windowsPath, shardCount))
        }
    }

    @Test
    fun allDiscoveredAppTestClassesAssignToExactlyOneShardAcrossValidShardCounts() {
        val appTestDir = resolveAppTestKotlinDir()
        val discoveredClassPaths = appTestDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { file ->
                file.relativeTo(appTestDir).path.replace(File.separatorChar, '/').removeSuffix(".kt") + ".class"
            }
            .sorted()
            .toList()

        assertTrue(
            "Expected to discover app unit test Kotlin files under ${appTestDir.absolutePath}",
            discoveredClassPaths.size >= 500,
        )

        for (shardCount in listOf(1, 2, 3, 4, 5, 8)) {
            val specs = (0 until shardCount).map { shardIndex ->
                TestShardExcludeSpec(shardIndex = shardIndex, shardCount = shardCount)
            }
            val shardCounts = IntArray(shardCount)
            val assignedClasses = mutableListOf<String>()

            for (classPath in discoveredClassPaths) {
                val element = fakeFileTreeElement(classPath)
                val includedInShards = specs.indices.filter { shardIndex ->
                    !specs[shardIndex].isSatisfiedBy(element)
                }
                assertEquals(
                    "Class $classPath must be assigned to exactly one shard for shardCount=$shardCount, " +
                        "got shards=$includedInShards",
                    1,
                    includedInShards.size,
                )
                val assignedShard = includedInShards.single()
                assertEquals(assignedShard, testShardForClass(classPath, shardCount))
                shardCounts[assignedShard]++
                assignedClasses.add(classPath)
            }

            assertEquals(
                "Union of shards must equal all discovered test classes for shardCount=$shardCount",
                discoveredClassPaths,
                assignedClasses,
            )
            if (shardCount == 3) {
                val minShard = shardCounts.min()
                val maxShard = shardCounts.max()
                assertTrue(
                    "Expected balanced 3-shard partition across ${discoveredClassPaths.size} classes, " +
                        "got counts=${shardCounts.toList()}",
                    minShard >= discoveredClassPaths.size / 4 && maxShard <= (discoveredClassPaths.size * 2) / 3,
                )
            }
        }
    }

    @Test
    fun excludeSpecNeverExcludesDirectoriesOrNonClassFiles() {
        val spec = TestShardExcludeSpec(shardIndex = 0, shardCount = 3)
        assertFalse(spec.isSatisfiedBy(fakeFileTreeElement("app/linkpoint/viewer", isDirectory = true)))
        assertFalse(spec.isSatisfiedBy(fakeFileTreeElement("robolectric.properties", isDirectory = false)))
    }

    @Test
    fun resolveConfiguredTestShardValidatesProperties() {
        val unsetProject = projectWithGradleProperties(emptyMap())
        assertNull(resolveConfiguredTestShard(unsetProject.providers))
        assertFalse(resolveConfiguredRoborazziOnly(unsetProject.providers))
        assertFalse(resolveConfiguredExcludeRoborazzi(unsetProject.providers))

        val validProject = projectWithGradleProperties(
            mapOf(
                TEST_SHARD_INDEX_PROPERTY to "1",
                TEST_SHARD_COUNT_PROPERTY to "3",
                ROBORAZZI_ONLY_PROPERTY to "true",
                EXCLUDE_ROBORAZZI_PROPERTY to "true",
            ),
        )
        assertEquals(
            TestShardConfig(index = 1, count = 3),
            resolveConfiguredTestShard(validProject.providers),
        )
        assertTrue(resolveConfiguredRoborazziOnly(validProject.providers))
        assertTrue(resolveConfiguredExcludeRoborazzi(validProject.providers))

        val falseProject = projectWithGradleProperties(
            mapOf(
                ROBORAZZI_ONLY_PROPERTY to " false ",
                EXCLUDE_ROBORAZZI_PROPERTY to "FALSE",
            ),
        )
        assertFalse(resolveConfiguredRoborazziOnly(falseProject.providers))
        assertFalse(resolveConfiguredExcludeRoborazzi(falseProject.providers))

        val invalidBooleanProject = projectWithGradleProperties(
            mapOf(
                ROBORAZZI_ONLY_PROPERTY to "yes",
                EXCLUDE_ROBORAZZI_PROPERTY to "1",
            ),
        )
        try {
            val _ = resolveConfiguredRoborazziOnly(invalidBooleanProject.providers)
            fail("Expected GradleException for invalid $ROBORAZZI_ONLY_PROPERTY value")
        } catch (expected: GradleException) {
            assertTrue(expected.message.orEmpty().contains("Invalid boolean value"))
        }
        try {
            val _ = resolveConfiguredExcludeRoborazzi(invalidBooleanProject.providers)
            fail("Expected GradleException for invalid $EXCLUDE_ROBORAZZI_PROPERTY value")
        } catch (expected: GradleException) {
            assertTrue(expected.message.orEmpty().contains("Invalid boolean value"))
        }

        val partialProject = projectWithGradleProperties(
            mapOf(TEST_SHARD_INDEX_PROPERTY to "0"),
        )
        try {
            val _ = resolveConfiguredTestShard(partialProject.providers)
            fail("Expected GradleException when only $TEST_SHARD_INDEX_PROPERTY is set")
        } catch (expected: GradleException) {
            assertTrue(expected.message.orEmpty().contains("must be set together"))
        }

        val outOfRangeProject = projectWithGradleProperties(
            mapOf(
                TEST_SHARD_INDEX_PROPERTY to "3",
                TEST_SHARD_COUNT_PROPERTY to "3",
            ),
        )
        try {
            val _ = resolveConfiguredTestShard(outOfRangeProject.providers)
            fail("Expected GradleException when shard index >= shard count")
        } catch (expected: GradleException) {
            assertTrue(expected.message.orEmpty().contains("must be in 0 until 3"))
        }
    }

    @Test
    fun configureRoborazziFilteringRejectsMutuallyExclusiveFlags() {
        val project = projectWithGradleProperties(emptyMap())
        val task = project.tasks.register("mutuallyExclusiveTest", GradleTestTask::class.java).get()

        try {
            configureRoborazziOnlyFiltering(
                test = task,
                roborazziOnly = true,
                excludeRoborazzi = true,
            )
            fail("Expected GradleException when both $ROBORAZZI_ONLY_PROPERTY and $EXCLUDE_ROBORAZZI_PROPERTY are true")
        } catch (expected: GradleException) {
            assertTrue(expected.message.orEmpty().contains(ROBORAZZI_ONLY_PROPERTY))
            assertTrue(expected.message.orEmpty().contains(EXCLUDE_ROBORAZZI_PROPERTY))
        }
    }

    @Test
    fun configureRoborazziFilteringPartitionsAppTestsAsExactComplement() {
        val project = projectWithGradleProperties(emptyMap())
        val defaultTask = project.tasks.register("defaultTest", GradleTestTask::class.java).get()
        val roborazziOnlyTask = project.tasks.register("roborazziOnlyTest", GradleTestTask::class.java).get()
        val excludeRoborazziTask = project.tasks.register("excludeRoborazziTest", GradleTestTask::class.java).get()

        configureRoborazziOnlyFiltering(defaultTask, roborazziOnly = false, excludeRoborazzi = false)
        configureRoborazziOnlyFiltering(roborazziOnlyTask, roborazziOnly = true, excludeRoborazzi = false)
        configureRoborazziOnlyFiltering(excludeRoborazziTask, roborazziOnly = false, excludeRoborazzi = true)

        assertEquals(false, defaultTask.inputs.properties[ROBORAZZI_ONLY_PROPERTY])
        assertEquals(false, defaultTask.inputs.properties[EXCLUDE_ROBORAZZI_PROPERTY])
        assertTrue(defaultTask.includes.isEmpty())
        assertTrue(defaultTask.excludes.isEmpty())

        assertEquals(true, roborazziOnlyTask.inputs.properties[ROBORAZZI_ONLY_PROPERTY])
        assertEquals(false, roborazziOnlyTask.inputs.properties[EXCLUDE_ROBORAZZI_PROPERTY])
        assertEquals(ROBORAZZI_TEST_CLASS_PATTERNS.toSet(), roborazziOnlyTask.includes)
        assertTrue(roborazziOnlyTask.excludes.isEmpty())

        assertEquals(false, excludeRoborazziTask.inputs.properties[ROBORAZZI_ONLY_PROPERTY])
        assertEquals(true, excludeRoborazziTask.inputs.properties[EXCLUDE_ROBORAZZI_PROPERTY])
        assertTrue(excludeRoborazziTask.includes.isEmpty())
        assertEquals(ROBORAZZI_TEST_CLASS_PATTERNS.toSet(), excludeRoborazziTask.excludes)

        val appTestDir = resolveAppTestKotlinDir()
        val discoveredClassPaths = appTestDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file ->
                val base = file.relativeTo(appTestDir).path.replace(File.separatorChar, '/').removeSuffix(".kt")
                sequenceOf("$base.class", "$base\$Nested.class")
            }
            .sorted()
            .toList()

        val roborazziOnlySpec = PatternSet().include(roborazziOnlyTask.includes).asSpec
        val excludeRoborazziSpec = PatternSet().exclude(excludeRoborazziTask.excludes).asSpec

        val roborazziSelected = discoveredClassPaths.filter { path ->
            roborazziOnlySpec.isSatisfiedBy(fakeFileTreeElement(path))
        }
        val nonRoborazziSelected = discoveredClassPaths.filter { path ->
            excludeRoborazziSpec.isSatisfiedBy(fakeFileTreeElement(path))
        }

        assertTrue(
            "Expected Roborazzi filter to select snapshot test classes",
            roborazziSelected.size >= 38,
        )
        assertTrue(
            "Expected non-Roborazzi filter to select regular unit test classes",
            nonRoborazziSelected.isNotEmpty(),
        )
        assertTrue(
            "Expected disjoint partition between roborazziOnly and excludeRoborazzi",
            roborazziSelected.intersect(nonRoborazziSelected.toSet()).isEmpty(),
        )
        assertEquals(
            "Expected union of roborazziOnly and excludeRoborazzi to equal all discovered test classes",
            discoveredClassPaths,
            (roborazziSelected + nonRoborazziSelected).sorted(),
        )
        assertTrue(
            roborazziSelected.any { it.endsWith("/CatalogVisualSnapshotCompletenessTest.class") },
        )
        assertTrue(
            roborazziSelected.any { it.endsWith("/CatalogVisualSnapshotCompletenessTest\$Nested.class") },
        )
    }

    @Test
    fun resolveConfiguredMaxConcurrentKotlinCompileModulesValidatesPropertyAndWiresPlugin() {
        val unsetProject = projectWithGradleProperties(emptyMap())
        assertEquals(1, resolveConfiguredMaxConcurrentKotlinCompileModules(unsetProject.providers))
        KotlinCompileLimiterPlugin().apply(unsetProject)
        val defaultRegistration =
            unsetProject.gradle.sharedServices.registrations.getByName("appKotlinCompileLimiter")
        assertEquals(1, defaultRegistration.maxParallelUsages.orNull)

        val validProject = projectWithGradleProperties(
            mapOf("linkpoint.maxConcurrentKotlinCompileModules" to " 2 "),
        )
        assertEquals(2, resolveConfiguredMaxConcurrentKotlinCompileModules(validProject.providers))
        KotlinCompileLimiterPlugin().apply(validProject)
        val configuredRegistration =
            validProject.gradle.sharedServices.registrations.getByName("appKotlinCompileLimiter")
        assertEquals(2, configuredRegistration.maxParallelUsages.orNull)

        val nonIntProject = projectWithGradleProperties(
            mapOf("linkpoint.maxConcurrentKotlinCompileModules" to "two"),
        )
        try {
            val _ = resolveConfiguredMaxConcurrentKotlinCompileModules(nonIntProject.providers)
            fail("Expected GradleException for non-integer linkpoint.maxConcurrentKotlinCompileModules")
        } catch (expected: GradleException) {
            assertTrue(expected.message.orEmpty().contains("Invalid integer value"))
        }

        val zeroProject = projectWithGradleProperties(
            mapOf("linkpoint.maxConcurrentKotlinCompileModules" to "0"),
        )
        try {
            val _ = resolveConfiguredMaxConcurrentKotlinCompileModules(zeroProject.providers)
            fail("Expected GradleException for linkpoint.maxConcurrentKotlinCompileModules < 1")
        } catch (expected: GradleException) {
            assertTrue(expected.message.orEmpty().contains("must be >= 1"))
        }
    }
}
