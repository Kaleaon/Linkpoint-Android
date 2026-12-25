package app.linkpoint.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.file.FilePermissions
import org.gradle.api.file.FileTreeElement
import org.gradle.api.file.RelativePath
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

        val validProject = projectWithGradleProperties(
            mapOf(
                TEST_SHARD_INDEX_PROPERTY to "1",
                TEST_SHARD_COUNT_PROPERTY to "3",
                ROBORAZZI_ONLY_PROPERTY to "true",
            ),
        )
        assertEquals(
            TestShardConfig(index = 1, count = 3),
            resolveConfiguredTestShard(validProject.providers),
        )
        assertTrue(resolveConfiguredRoborazziOnly(validProject.providers))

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
}
