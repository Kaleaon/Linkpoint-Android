package app.linkpoint.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.file.FilePermissions
import org.gradle.api.file.FileTreeElement
import org.gradle.api.file.RelativePath
import org.gradle.api.tasks.util.PatternSet
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testkit.runner.GradleRunner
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

    private fun resolveRepoRoot(): File = resolveAppTestKotlinDir().parentFile.parentFile.parentFile.parentFile

    @Test
    fun parseTimingManifestNormalizesKeysMergesNestedAndIgnoresInvalidValues() {
        val json =
            """
            {
              "schemaVersion": 1,
              "source": "unit-test",
              "classTimingsSeconds": {
                "app.linkpoint.viewer.ui.AlphaTest": 1.5,
                "app/linkpoint/viewer/ui/AlphaTest${'$'}Nested.class": 0.5,
                "app/linkpoint/viewer/BetaTest": 2.25,
                "app/linkpoint/viewer/ZeroTest": 0.0,
                "app/linkpoint/viewer/NegativeTest": -3.0,
                "app/linkpoint/viewer/BadNumberTest": "not-a-number"
              }
            }
            """.trimIndent()

        val parsed = parseTestShardTimingManifest(json)
        assertEquals(3, parsed.size)
        assertEquals(2.0, parsed.getValue("app/linkpoint/viewer/ui/AlphaTest"), 1e-6)
        assertEquals(2.25, parsed.getValue("app/linkpoint/viewer/BetaTest"), 1e-6)
        assertEquals(0.0, parsed.getValue("app/linkpoint/viewer/ZeroTest"), 1e-6)
    }

    @Test
    fun weightedLptAllocatorBalancesSkewedWorkloadsWithin15PercentAndFallsBackToHash() {
        val skewedTimings = linkedMapOf<String, Double>()
        // 6 heavy Compose/Robolectric classes + 18 medium + 60 fast classes
        for (i in 0 until 6) {
            val _ = skewedTimings.put("app/linkpoint/viewer/ui/Heavy${i}Test", 12.0 - i * 0.5)
        }
        for (i in 0 until 18) {
            val _ = skewedTimings.put("app/linkpoint/viewer/ui/Medium${i}Test", 3.0 - (i % 5) * 0.2)
        }
        for (i in 0 until 60) {
            val _ = skewedTimings.put("app/linkpoint/viewer/Fast${i}Test", 0.25 + (i % 4) * 0.05)
        }

        val assignments = computeWeightedTestShardAssignments(skewedTimings, shardCount = 3)
        assertEquals(skewedTimings.size, assignments.size)

        // Determinism check: repeated invocation produces identical mapping.
        assertEquals(assignments, computeWeightedTestShardAssignments(skewedTimings, shardCount = 3))

        // Weight balance check: slowest-to-fastest spread must be well under 15%.
        val shardWeights = DoubleArray(3)
        for ((key, weight) in skewedTimings) {
            val shard = assignments.getValue(key)
            assertTrue(shard in 0 until 3)
            shardWeights[shard] += weight
        }
        val minWeight = shardWeights.min()
        val maxWeight = shardWeights.max()
        val spreadRatio = (maxWeight - minWeight) / minWeight
        assertTrue(
            "Expected LPT 3-shard weight spread <= 15%, got weights=${shardWeights.toList()} (spread=${spreadRatio * 100}%)",
            spreadRatio <= 0.15,
        )

        // Nested and anonymous classes inherit their outer class's weighted shard.
        val heavyOuter = "app/linkpoint/viewer/ui/Heavy0Test.class"
        val heavyNested = "app/linkpoint/viewer/ui/Heavy0Test\$Nested.class"
        val heavyAnon = "app/linkpoint/viewer/ui/Heavy0Test\$1.class"
        val expectedHeavyShard = assignments.getValue("app/linkpoint/viewer/ui/Heavy0Test")
        assertEquals(expectedHeavyShard, testShardForClass(heavyOuter, 3, assignments))
        assertEquals(expectedHeavyShard, testShardForClass(heavyNested, 3, assignments))
        assertEquals(expectedHeavyShard, testShardForClass(heavyAnon, 3, assignments))

        // Unknown class absent from timing manifest falls back to FNV1a-64 hash.
        val unknownClass = "app/linkpoint/viewer/ui/BrandNewUnmeasuredTest.class"
        assertEquals(
            testShardForClass(unknownClass, 3),
            testShardForClass(unknownClass, 3, assignments),
        )
    }

    @Test
    fun typeAwareDefaultWeightsDistinguishRobolectricFromPlainJvmAndBalanceUnmeasuredClasses() {
        assertEquals(
            DEFAULT_ROBOLECTRIC_TEST_WEIGHT_SECONDS,
            defaultTestShardWeightSeconds("app/linkpoint/viewer/ui/NewPanelRobolectricTest.class"),
            1e-6,
        )
        assertEquals(
            DEFAULT_ROBOLECTRIC_TEST_WEIGHT_SECONDS,
            defaultTestShardWeightSeconds("app.linkpoint.viewer.NewComposeRobolectricTest\$Nested"),
            1e-6,
        )
        assertEquals(
            DEFAULT_JVM_TEST_WEIGHT_SECONDS,
            defaultTestShardWeightSeconds("app/linkpoint/viewer/PureLogicTest.class"),
            1e-6,
        )
        assertTrue(DEFAULT_ROBOLECTRIC_TEST_WEIGHT_SECONDS > DEFAULT_JVM_TEST_WEIGHT_SECONDS)

        val timings = mapOf("app/linkpoint/viewer/MeasuredTest" to 4.25)
        assertEquals(
            4.25,
            effectiveTestShardWeightSeconds("app/linkpoint/viewer/MeasuredTest.class", timings),
            1e-6,
        )
        assertEquals(
            DEFAULT_ROBOLECTRIC_TEST_WEIGHT_SECONDS,
            effectiveTestShardWeightSeconds("app/linkpoint/viewer/UnmeasuredRobolectricTest.class", timings),
            1e-6,
        )
        assertEquals(
            DEFAULT_JVM_TEST_WEIGHT_SECONDS,
            effectiveTestShardWeightSeconds("app/linkpoint/viewer/UnmeasuredJvmTest.class", timings),
            1e-6,
        )

        // When known unmeasured Robolectric classes are supplied to LPT planning,
        // they are distributed evenly across shards using their type-aware default weight.
        val unmeasuredRobolectric = (0 until 9).map { "app/linkpoint/viewer/ui/NewFeature${it}RobolectricTest" }
        val unmeasuredJvm = (0 until 6).map { "app/linkpoint/viewer/NewLogic${it}Test" }
        val assignments = computeWeightedTestShardAssignments(
            classTimingsSeconds = mapOf("app/linkpoint/viewer/ExistingA" to 3.0),
            shardCount = 3,
            knownTestClassKeys = unmeasuredRobolectric + unmeasuredJvm,
        )
        val shardWeights = DoubleArray(3)
        for (key in listOf("app/linkpoint/viewer/ExistingA") + unmeasuredRobolectric + unmeasuredJvm) {
            val shard = assignments.getValue(key)
            shardWeights[shard] += effectiveTestShardWeightSeconds(key, mapOf("app/linkpoint/viewer/ExistingA" to 3.0))
        }
        val spreadRatio = (shardWeights.max() - shardWeights.min()) / shardWeights.min()
        assertTrue(
            "Expected type-aware LPT spread <= 15% with unmeasured Robolectric tests, " +
                "got weights=${shardWeights.toList()} (spread=${spreadRatio * 100}%)",
            spreadRatio <= 0.15,
        )
    }

    @Test
    fun validateTestShardTimingManifestRejectsExcessiveDriftAndRoborazziEntries() {
        val discovered = (0 until 100).map { "app/linkpoint/viewer/Feature${it}Test" }
        // 5% untracked (5 of 100) is allowed at the ceiling.
        val withinCeilingTimings = discovered.drop(5).associateWith { 1.0 }
        val okReport = validateTestShardTimingManifest(withinCeilingTimings, discovered)
        assertEquals(95, okReport.trackedCount)
        assertEquals(100, okReport.discoveredCount)
        assertEquals(5, okReport.untrackedKeys.size)
        assertEquals(0.05, okReport.untrackedRatio, 1e-9)

        // 6% untracked (6 of 100) exceeds the 5% ceiling and must fail with refresh instructions.
        val overCeilingTimings = discovered.drop(6).associateWith { 1.0 }
        try {
            val _ = validateTestShardTimingManifest(overCeilingTimings, discovered)
            fail("Expected IllegalStateException when untracked non-Roborazzi tests exceed 5%")
        } catch (expected: IllegalStateException) {
            val msg = expected.message.orEmpty()
            assertTrue("Expected drift message, got: $msg", msg.contains("drift exceeded ceiling"))
            assertTrue("Expected refresh workflow hint, got: $msg", msg.contains("app-test-shard-timings-refresh.yml"))
        }

        // Any excluded Roborazzi snapshot entry in the non-Roborazzi manifest must fail.
        val withVisualSnapshot = withinCeilingTimings +
            ("app/linkpoint/viewer/ui/HudVisualSnapshotTest" to 8.5)
        try {
            val _ = validateTestShardTimingManifest(withVisualSnapshot, discovered)
            fail("Expected IllegalStateException when *VisualSnapshotTest appears in non-Roborazzi manifest")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("Roborazzi snapshot class"))
        }

        val withCatalogCompleteness = withinCeilingTimings +
            ("app/linkpoint/viewer/ui/CatalogVisualSnapshotCompletenessTest" to 12.0)
        try {
            val _ = validateTestShardTimingManifest(withCatalogCompleteness, discovered)
            fail("Expected IllegalStateException when CatalogVisualSnapshotCompletenessTest appears in manifest")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("Roborazzi snapshot class"))
        }
    }

    @Test
    fun checkedInTimingManifestProducesDisjointBalancedCoverageAcrossAllValidShardCounts() {
        val manifestFile = File(resolveRepoRoot(), "tools/ci/app_test_shard_timings.json")
        assertTrue(
            "Expected checked-in timing manifest at ${manifestFile.absolutePath}",
            manifestFile.isFile,
        )
        val timings = parseTestShardTimingManifest(manifestFile.readBytes().toString(Charsets.UTF_8))
        assertTrue("Expected timing manifest to contain >= 500 entries, got ${timings.size}", timings.size >= 500)

        val appTestDir = resolveAppTestKotlinDir()
        val discoveredClassPaths = appTestDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { file ->
                file.relativeTo(appTestDir).path.replace(File.separatorChar, '/').removeSuffix(".kt") + ".class"
            }
            .sorted()
            .toList()

        val nonRoborazziTestKeys = discoveredClassPaths
            .map(::canonicalTestShardKey)
            .filter { key ->
                val simpleName = key.substringAfterLast('/')
                simpleName.endsWith("Test") &&
                    !simpleName.endsWith("BenchmarkTest") &&
                    !isRoborazziTestClassKey(key)
            }
        val nonRoborazziTestKeySet = nonRoborazziTestKeys.toSet()

        val _ = validateTestShardTimingManifest(
            classTimingsSeconds = timings,
            discoveredNonRoborazziTestKeys = nonRoborazziTestKeys,
            maxUntrackedRatio = DEFAULT_MAX_UNTRACKED_TEST_SHARD_RATIO,
        )

        for (shardCount in listOf(1, 2, 3, 4, 5, 8)) {
            val weightedAssignments = computeWeightedTestShardAssignments(
                classTimingsSeconds = timings,
                shardCount = shardCount,
                knownTestClassKeys = nonRoborazziTestKeys,
            )
            val specs = (0 until shardCount).map { shardIndex ->
                TestShardExcludeSpec(
                    shardIndex = shardIndex,
                    shardCount = shardCount,
                    weightedAssignments = weightedAssignments,
                )
            }
            val assignedClasses = mutableListOf<String>()
            val shardWeights = DoubleArray(shardCount)

            for (classPath in discoveredClassPaths) {
                val element = fakeFileTreeElement(classPath)
                val includedInShards = specs.indices.filter { shardIndex ->
                    !specs[shardIndex].isSatisfiedBy(element)
                }
                assertEquals(
                    "Class $classPath must map to exactly one weighted shard for shardCount=$shardCount",
                    1,
                    includedInShards.size,
                )
                val assignedShard = includedInShards.single()
                assertEquals(assignedShard, testShardForClass(classPath, shardCount, weightedAssignments))
                val key = canonicalTestShardKey(classPath)
                if (key in nonRoborazziTestKeySet) {
                    shardWeights[assignedShard] += effectiveTestShardWeightSeconds(key, timings)
                }
                assignedClasses.add(classPath)
            }

            assertEquals(
                "Union of weighted shards must equal all discovered :app test classes for shardCount=$shardCount",
                discoveredClassPaths,
                assignedClasses,
            )

            if (shardCount == 3 || shardCount == 4) {
                val minWeight = shardWeights.min()
                val maxWeight = shardWeights.max()
                assertTrue("Expected positive total shard weight", minWeight > 0.0)
                val spreadRatio = (maxWeight - minWeight) / minWeight
                assertTrue(
                    "Expected $shardCount-shard weighted spread <= 15%, got weights=${shardWeights.toList()} (spread=${spreadRatio * 100}%)",
                    spreadRatio <= 0.15,
                )
            }
        }
    }

    @Test
    fun filterTestShardTimingsForRoborazziExcludesOrRetainsSnapshotClassesBeforeLpt() {
        val timings = linkedMapOf(
            "app/linkpoint/viewer/ui/PhoneCatalogVisualSnapshotTest" to 45.0,
            "app/linkpoint/viewer/ui/TabletCatalogVisualSnapshotTest" to 40.0,
            "app/linkpoint/viewer/ui/CatalogVisualSnapshotCompletenessTest" to 12.0,
            "app/linkpoint/viewer/AlphaTest" to 6.0,
            "app/linkpoint/viewer/BetaTest" to 5.0,
            "app/linkpoint/viewer/GammaTest" to 4.0,
            "app/linkpoint/viewer/DeltaTest" to 3.0,
        )

        val unchanged = filterTestShardTimingsForRoborazzi(timings)
        assertEquals(timings, unchanged)

        val nonRoborazzi = filterTestShardTimingsForRoborazzi(
            timings,
            roborazziOnly = false,
            excludeRoborazzi = true,
        )
        assertEquals(
            setOf(
                "app/linkpoint/viewer/AlphaTest",
                "app/linkpoint/viewer/BetaTest",
                "app/linkpoint/viewer/GammaTest",
                "app/linkpoint/viewer/DeltaTest",
            ),
            nonRoborazzi.keys,
        )
        assertTrue(
            "Expected zero Roborazzi keys when excludeRoborazzi=true",
            nonRoborazzi.keys.none { isRoborazziTestClassKey(it) },
        )

        val roborazziOnly = filterTestShardTimingsForRoborazzi(
            timings,
            roborazziOnly = true,
            excludeRoborazzi = false,
        )
        assertEquals(
            setOf(
                "app/linkpoint/viewer/ui/PhoneCatalogVisualSnapshotTest",
                "app/linkpoint/viewer/ui/TabletCatalogVisualSnapshotTest",
                "app/linkpoint/viewer/ui/CatalogVisualSnapshotCompletenessTest",
            ),
            roborazziOnly.keys,
        )
        assertTrue(
            "Expected only Roborazzi keys when roborazziOnly=true",
            roborazziOnly.keys.all { isRoborazziTestClassKey(it) },
        )

        try {
            val _ = filterTestShardTimingsForRoborazzi(
                timings,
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
    fun checkedInTimingManifestExcludesRoborazziWeightsAndBalances4Shards() {
        val manifestFile = File(resolveRepoRoot(), "tools/ci/app_test_shard_timings.json")
        assertTrue(
            "Expected checked-in timing manifest at ${manifestFile.absolutePath}",
            manifestFile.isFile,
        )
        val rawTimings = parseTestShardTimingManifest(manifestFile.readBytes().toString(Charsets.UTF_8))
        val nonRoborazziTimings = filterTestShardTimingsForRoborazzi(
            rawTimings,
            roborazziOnly = false,
            excludeRoborazzi = true,
        )
        assertTrue(
            "Expected zero Roborazzi entries passed to computeWeightedTestShardAssignments",
            nonRoborazziTimings.keys.none { isRoborazziTestClassKey(it) },
        )

        val shardCount = 4
        val weightedAssignments = computeWeightedTestShardAssignments(nonRoborazziTimings, shardCount)
        assertTrue(
            "Expected zero Roborazzi entries in weightedAssignments when excludeRoborazzi=true",
            weightedAssignments.keys.none { isRoborazziTestClassKey(it) },
        )

        val appTestDir = resolveAppTestKotlinDir()
        val excludeRoborazziSpec = PatternSet().exclude(ROBORAZZI_TEST_CLASS_PATTERNS).asSpec
        val nonRoborazziTestClassPaths = appTestDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith("Test.kt") && !it.name.endsWith("BenchmarkTest.kt") }
            .map { file ->
                file.relativeTo(appTestDir).path.replace(File.separatorChar, '/').removeSuffix(".kt") + ".class"
            }
            .filter { path -> excludeRoborazziSpec.isSatisfiedBy(fakeFileTreeElement(path)) }
            .sorted()
            .toList()

        val specs = (0 until shardCount).map { shardIndex ->
            TestShardExcludeSpec(
                shardIndex = shardIndex,
                shardCount = shardCount,
                weightedAssignments = weightedAssignments,
            )
        }
        val assignedClasses = mutableListOf<String>()
        val shardWeights = DoubleArray(shardCount)
        for (classPath in nonRoborazziTestClassPaths) {
            val element = fakeFileTreeElement(classPath)
            val includedInShards = specs.indices.filter { shardIndex ->
                !specs[shardIndex].isSatisfiedBy(element)
            }
            assertEquals(
                "Non-Roborazzi class $classPath must map to exactly one of 4 shards",
                1,
                includedInShards.size,
            )
            val assignedShard = includedInShards.single()
            val key = canonicalTestShardKey(classPath)
            shardWeights[assignedShard] += nonRoborazziTimings[key] ?: 0.0
            assignedClasses.add(classPath)
        }

        assertEquals(
            "Union of 4 non-Roborazzi shards must equal full non-Roborazzi :app test class set",
            nonRoborazziTestClassPaths,
            assignedClasses,
        )
        val minWeight = shardWeights.min()
        val maxWeight = shardWeights.max()
        assertTrue("Expected positive total shard weight", minWeight > 0.0)
        val spreadRatio = (maxWeight - minWeight) / minWeight
        assertTrue(
            "Expected 4-shard non-Roborazzi weighted spread <= 15%, got weights=${shardWeights.toList()} (spread=${spreadRatio * 100}%)",
            spreadRatio <= 0.15,
        )
    }

    @Test
    fun configureTestShardingFiltersExcludedRoborazziWeightsAndRegistersFilterInputs() {
        val project = projectWithGradleProperties(emptyMap())
        // Without pre-LPT filtering, the 100s Roborazzi class would occupy shard 0 by itself
        // and force both 10s non-Roborazzi classes onto shards 1 and 2/3 differently.
        val manifestJson =
            """
            {
              "schemaVersion": 1,
              "classTimingsSeconds": {
                "app/linkpoint/viewer/ui/HugeVisualSnapshotTest": 100.0,
                "app/linkpoint/viewer/AlphaTest": 10.0,
                "app/linkpoint/viewer/BetaTest": 10.0,
                "app/linkpoint/viewer/GammaTest": 10.0,
                "app/linkpoint/viewer/DeltaTest": 10.0
              }
            }
            """.trimIndent()
        val manifestFile = tempFolder.newFile("filtered-timings.json").apply {
            writeText(manifestJson)
        }

        val rawTimings = parseTestShardTimingManifest(manifestJson)
        val unfilteredAssignments = computeWeightedTestShardAssignments(rawTimings, shardCount = 4)
        val filteredAssignments = computeWeightedTestShardAssignments(
            filterTestShardTimingsForRoborazzi(
                rawTimings,
                roborazziOnly = false,
                excludeRoborazzi = true,
            ),
            shardCount = 4,
        )
        val nonRoborazziKeys = listOf(
            "app/linkpoint/viewer/AlphaTest",
            "app/linkpoint/viewer/BetaTest",
            "app/linkpoint/viewer/GammaTest",
            "app/linkpoint/viewer/DeltaTest",
        )
        // Without pre-LPT filtering, HugeVisualSnapshotTest (100s) claims shard 0 alone,
        // leaving non-Roborazzi tests packed unevenly across only shards 1..3.
        assertEquals(0, unfilteredAssignments.getValue("app/linkpoint/viewer/ui/HugeVisualSnapshotTest"))
        assertEquals(setOf(1, 2, 3), nonRoborazziKeys.map { unfilteredAssignments.getValue(it) }.toSet())
        // With pre-LPT filtering, HugeVisualSnapshotTest is excluded before LPT so each of the
        // 4 equal non-Roborazzi classes gets its own shard 0..3.
        assertFalse(filteredAssignments.containsKey("app/linkpoint/viewer/ui/HugeVisualSnapshotTest"))
        assertEquals(setOf(0, 1, 2, 3), nonRoborazziKeys.map { filteredAssignments.getValue(it) }.toSet())

        val excludedTasks = (0 until 4).map { idx ->
            project.tasks.register("excludedShard$idx", GradleTestTask::class.java).get().also { task ->
                configureTestSharding(
                    test = task,
                    shard = TestShardConfig(index = idx, count = 4),
                    timingManifestFile = manifestFile,
                    timingManifestContent = manifestJson,
                    roborazziOnly = false,
                    excludeRoborazzi = true,
                )
            }
        }

        for ((idx, task) in excludedTasks.withIndex()) {
            assertEquals("$idx/4", task.inputs.properties["linkpoint.testShard"])
            assertEquals("weighted-lpt", task.inputs.properties[TEST_SHARD_MODE_PROPERTY])
            assertEquals(false, task.inputs.properties[ROBORAZZI_ONLY_PROPERTY])
            assertEquals(true, task.inputs.properties[EXCLUDE_ROBORAZZI_PROPERTY])
        }

        val roborazziOnlyTask = project.tasks.register("roborazziOnlyShard", GradleTestTask::class.java).get()
        configureTestSharding(
            test = roborazziOnlyTask,
            shard = TestShardConfig(index = 0, count = 2),
            timingManifestFile = manifestFile,
            timingManifestContent = manifestJson,
            roborazziOnly = true,
            excludeRoborazzi = false,
        )
        assertEquals(true, roborazziOnlyTask.inputs.properties[ROBORAZZI_ONLY_PROPERTY])
        assertEquals(false, roborazziOnlyTask.inputs.properties[EXCLUDE_ROBORAZZI_PROPERTY])
        assertEquals("weighted-lpt", roborazziOnlyTask.inputs.properties[TEST_SHARD_MODE_PROPERTY])

        val conflictTask = project.tasks.register("conflictShard", GradleTestTask::class.java).get()
        try {
            configureTestSharding(
                test = conflictTask,
                shard = TestShardConfig(index = 0, count = 4),
                timingManifestFile = manifestFile,
                timingManifestContent = manifestJson,
                roborazziOnly = true,
                excludeRoborazzi = true,
            )
            fail("Expected GradleException when both roborazziOnly and excludeRoborazzi are true")
        } catch (expected: GradleException) {
            assertTrue(expected.message.orEmpty().contains(ROBORAZZI_ONLY_PROPERTY))
            assertTrue(expected.message.orEmpty().contains(EXCLUDE_ROBORAZZI_PROPERTY))
        }
    }

    @Test
    fun configureTestShardingRegistersManifestInputAndModeProperty() {
        val project = projectWithGradleProperties(emptyMap())
        val manifestJson =
            """
            {
              "schemaVersion": 1,
              "classTimingsSeconds": {
                "app/linkpoint/viewer/AlphaTest": 5.0,
                "app/linkpoint/viewer/BetaTest": 4.0,
                "app/linkpoint/viewer/GammaTest": 3.0
              }
            }
            """.trimIndent()
        val manifestFile = tempFolder.newFile("timings.json").apply {
            writeText(manifestJson)
        }
        val weightedTask = project.tasks.register("weightedTest", GradleTestTask::class.java).get()
        configureTestSharding(
            test = weightedTask,
            shard = TestShardConfig(index = 0, count = 3),
            timingManifestFile = manifestFile,
            timingManifestContent = manifestJson,
        )
        assertEquals("0/3", weightedTask.inputs.properties["linkpoint.testShard"])
        assertEquals("weighted-lpt", weightedTask.inputs.properties[TEST_SHARD_MODE_PROPERTY])
        assertTrue(
            "Expected timing manifest file to be registered as a Gradle task input",
            weightedTask.inputs.files.files.contains(manifestFile),
        )

        val fallbackTask = project.tasks.register("fallbackTest", GradleTestTask::class.java).get()
        configureTestSharding(
            test = fallbackTask,
            shard = TestShardConfig(index = 1, count = 3),
            timingManifestFile = null,
            timingManifestContent = null,
        )
        assertEquals("1/3", fallbackTask.inputs.properties["linkpoint.testShard"])
        assertEquals("fnv1a-64", fallbackTask.inputs.properties[TEST_SHARD_MODE_PROPERTY])

        val unshardedTask = project.tasks.register("unshardedTest", GradleTestTask::class.java).get()
        configureTestSharding(test = unshardedTask, shard = null)
        assertEquals("all", unshardedTask.inputs.properties["linkpoint.testShard"])
        assertEquals("unsharded", unshardedTask.inputs.properties[TEST_SHARD_MODE_PROPERTY])
    }

    @Test
    fun configureTestShardingPassesFilteredKnownTestClassKeysToLptAndRegistersDigest() {
        val project = projectWithGradleProperties(emptyMap())
        val manifestJson =
            """
            {
              "schemaVersion": 1,
              "source": "ci-main",
              "provenance": {
                "workflow": "CI",
                "runId": "52564711599",
                "commitSha": "1660a398921660a398921660a398921660a39892"
              },
              "classTimingsSeconds": {
                "app/linkpoint/viewer/TrackedHeavyTest": 10.0,
                "app/linkpoint/viewer/TrackedMediumTest": 9.5
              }
            }
            """.trimIndent()
        val parsed = parseTestShardTimingManifest(manifestJson)
        assertEquals(2, parsed.size)
        assertEquals(10.0, parsed.getValue("app/linkpoint/viewer/TrackedHeavyTest"), 1e-6)

        val knownKeys =
            listOf(
                "app/linkpoint/viewer/TrackedHeavyTest",
                "app/linkpoint/viewer/TrackedMediumTest",
                "app/linkpoint/viewer/UntrackedARobolectricTest",
                "app/linkpoint/viewer/UntrackedBRobolectricTest",
                "app/linkpoint/viewer/UntrackedCRobolectricTest",
                "app/linkpoint/viewer/UntrackedDRobolectricTest",
                "app/linkpoint/viewer/UntrackedEJvmTest",
                "app/linkpoint/viewer/UntrackedFJvmTest",
                "app/linkpoint/viewer/ui/ExcludedVisualSnapshotTest",
            )
        val filteredKeys =
            filterTestShardKeysForRoborazzi(
                classKeys = knownKeys,
                roborazziOnly = false,
                excludeRoborazzi = true,
            )
        assertFalse(filteredKeys.contains("app/linkpoint/viewer/ui/ExcludedVisualSnapshotTest"))
        val expectedAssignments =
            computeWeightedTestShardAssignments(
                classTimingsSeconds = parsed,
                shardCount = 4,
                knownTestClassKeys = filteredKeys,
            )
        // Untracked Robolectric classes (3.0s each) should land on shards 2 and 3 rather than
        // piling onto shards 0 and 1 which already hold the 10.0s / 9.5s tracked classes.
        val untrackedRoboShards =
            listOf(
                "app/linkpoint/viewer/UntrackedARobolectricTest",
                "app/linkpoint/viewer/UntrackedBRobolectricTest",
                "app/linkpoint/viewer/UntrackedCRobolectricTest",
                "app/linkpoint/viewer/UntrackedDRobolectricTest",
            ).map { expectedAssignments.getValue(it) }
        assertTrue(
            "Expected untracked Robolectric classes to pack onto lighter shards 2 and 3, got $untrackedRoboShards",
            untrackedRoboShards.all { it == 2 || it == 3 },
        )

        val task = project.tasks.register("knownKeysShard", GradleTestTask::class.java).get()
        configureTestSharding(
            test = task,
            shard = TestShardConfig(index = 0, count = 4),
            timingManifestContent = manifestJson,
            knownTestClassKeys = knownKeys,
            roborazziOnly = false,
            excludeRoborazzi = true,
        )
        assertEquals("weighted-lpt", task.inputs.properties[TEST_SHARD_MODE_PROPERTY])
        val digestProp = task.inputs.properties[TEST_SHARD_KNOWN_CLASS_KEYS_SHA256_PROPERTY] as? String
        assertTrue(
            "Expected 64-char SHA-256 property for filtered known test class keys, got $digestProp",
            digestProp != null && digestProp.matches(Regex("^[0-9a-f]{64}$")),
        )

        val srcDir = tempFolder.newFolder("known-test-src")
        val pkgDir = File(srcDir, "app/linkpoint/viewer").apply { mkdirs() }
        File(pkgDir, "AlphaTest.kt").writeText("class AlphaTest\n")
        File(pkgDir, "HotBenchmarkTest.kt").writeText("class HotBenchmarkTest\n")
        File(pkgDir, "TestSupportHelper.kt").writeText("object TestSupportHelper\n")
        assertEquals(
            listOf("app/linkpoint/viewer/AlphaTest"),
            discoverKnownTestClassKeys(srcDir),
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
        assertTrue(
            "Expected no static kotlinCompileSlot* BuildServices to be registered",
            validProject.gradle.sharedServices.registrations.names.none { it.startsWith("kotlinCompileSlot") },
        )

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

    @Test
    fun kotlinCompileLimiterDynamicallyBalancesLibrariesWithinConfiguredCap() {
        val fixture = tempFolder.newFolder("kotlin-compile-limiter-dynamic-pool")
        val descriptors = createKotlinCompileLimiterDescriptors("kotlin-compile-limiter-pool-descriptors")

        // :world, :viewer-ui-components, and :viewer-contracts previously hashed into the same
        // static slot at cap=2; with one shared dynamic pool of maxParallelUsages=2, short modules
        // run on the second permit while the long module occupies the first, and peak concurrency
        // never exceeds 2.
        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'kotlin-compile-limiter-dynamic-pool'
            include ':world', ':viewer-ui-components', ':viewer-contracts'
            """.trimIndent() + "\n",
        )
        File(fixture, "build.gradle").writeText(
            """
            tasks.register('compileAllLibraries') {
                dependsOn ':world:compileDebugKotlin',
                    ':viewer-ui-components:compileDebugKotlin',
                    ':viewer-contracts:compileDebugKotlin'
            }
            """.trimIndent() + "\n",
        )

        writeTimedKotlinCompileModule(fixture, "viewer-contracts", listOf("compileDebugKotlin"), 1_500L)
        writeTimedKotlinCompileModule(fixture, "viewer-ui-components", listOf("compileDebugKotlin"), 500L)
        writeTimedKotlinCompileModule(fixture, "world", listOf("compileDebugKotlin"), 500L)

        val result =
            runKotlinCompileLimiterFixture(
                fixture = fixture,
                descriptors = descriptors,
                taskName = "compileAllLibraries",
                extraArgs = listOf("-Plinkpoint.maxConcurrentKotlinCompileModules=2"),
            )
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))

        val worldSpan = readCompileSpan(fixture, "world", "compileDebugKotlin")
        val uiComponentsSpan = readCompileSpan(fixture, "viewer-ui-components", "compileDebugKotlin")
        val contractsSpan = readCompileSpan(fixture, "viewer-contracts", "compileDebugKotlin")
        val allSpans = listOf(worldSpan, uiComponentsSpan, contractsSpan)
        val peakConcurrency = maxConcurrentCompileSpans(allSpans)

        assertEquals(
            "Shared dynamic pool at cap=2 must run 2 library compiles concurrently without exceeding cap=2",
            2,
            peakConcurrency,
        )
    }

    @Test
    fun kotlinCompileLimiterDefaultCapKeepsAppAndLibrariesMutuallyExclusive() {
        val fixture = tempFolder.newFolder("kotlin-compile-limiter-default-exclusive")
        val descriptors = createKotlinCompileLimiterDescriptors("kotlin-compile-limiter-default-descriptors")

        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'kotlin-compile-limiter-default-exclusive'
            include ':app', ':world', ':viewer-data'
            """.trimIndent() + "\n",
        )
        File(fixture, "build.gradle").writeText(
            """
            tasks.register('compileAll') {
                dependsOn ':world:compileDebugKotlin',
                    ':viewer-data:compileDebugKotlin',
                    ':app:compileDebugKotlin',
                    ':app:compileDebugUnitTestKotlin'
            }
            """.trimIndent() + "\n",
        )

        writeTimedKotlinCompileModule(fixture, "world", listOf("compileDebugKotlin"), 350L)
        writeTimedKotlinCompileModule(fixture, "viewer-data", listOf("compileDebugKotlin"), 350L)
        writeTimedKotlinCompileModule(fixture, "app", listOf("compileDebugKotlin", "compileDebugUnitTestKotlin"), 350L)

        val result =
            runKotlinCompileLimiterFixture(
                fixture = fixture,
                descriptors = descriptors,
                taskName = "compileAll",
            )
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))

        val worldSpan = readCompileSpan(fixture, "world", "compileDebugKotlin")
        val dataSpan = readCompileSpan(fixture, "viewer-data", "compileDebugKotlin")
        val appMainSpan = readCompileSpan(fixture, "app", "compileDebugKotlin")
        val appTestSpan = readCompileSpan(fixture, "app", "compileDebugUnitTestKotlin")
        val allSpans = listOf(worldSpan, dataSpan, appMainSpan, appTestSpan)

        assertEquals(
            "Default cap=1 must keep :app and all library Kotlin compile tasks strictly serialized",
            1,
            maxConcurrentCompileSpans(allSpans),
        )
    }

    @Test
    fun kotlinCompileLimiterSerializesAppTasksAtCapTwo() {
        val fixture = tempFolder.newFolder("kotlin-compile-limiter-app-serialized-cap2")
        val descriptors = createKotlinCompileLimiterDescriptors("kotlin-compile-limiter-app-cap2-descriptors")

        File(fixture, "settings.gradle").writeText(
            """
            rootProject.name = 'kotlin-compile-limiter-app-cap2'
            include ':app'
            """.trimIndent() + "\n",
        )
        File(fixture, "build.gradle").writeText(
            """
            tasks.register('compileApp') {
                dependsOn ':app:compileDebugKotlin',
                    ':app:compileDebugUnitTestKotlin'
            }
            """.trimIndent() + "\n",
        )

        writeTimedKotlinCompileModule(fixture, "app", listOf("compileDebugKotlin", "compileDebugUnitTestKotlin"), 400L)

        val result =
            runKotlinCompileLimiterFixture(
                fixture = fixture,
                descriptors = descriptors,
                taskName = "compileApp",
                extraArgs = listOf("-Plinkpoint.maxConcurrentKotlinCompileModules=2"),
            )
        assertTrue(result.output, result.output.contains("BUILD SUCCESSFUL"))

        val appMainSpan = readCompileSpan(fixture, "app", "compileDebugKotlin")
        val appTestSpan = readCompileSpan(fixture, "app", "compileDebugUnitTestKotlin")
        assertFalse(
            "Expected :app:compileDebugKotlin and :app:compileDebugUnitTestKotlin never to overlap at cap=2",
            compileSpansOverlap(appMainSpan, appTestSpan),
        )
    }

    private fun createKotlinCompileLimiterDescriptors(folderName: String): File {
        val descriptors = tempFolder.newFolder(folderName)
        val pluginDescriptors = File(descriptors, "META-INF/gradle-plugins").apply { check(mkdirs()) }
        File(pluginDescriptors, "linkpoint.kotlin-compile-limiter.properties").writeText(
            "implementation-class=${KotlinCompileLimiterPlugin::class.java.name}\n",
        )
        return descriptors
    }

    private fun writeTimedKotlinCompileModule(
        fixture: File,
        name: String,
        tasksToRegister: List<String>,
        durationMs: Long,
    ) {
        val modDir = File(fixture, name).apply { check(mkdirs()) }
        val taskListGroovy = tasksToRegister.joinToString(", ") { "'$it'" }
        File(modDir, "build.gradle").writeText(
            """
            plugins {
                id 'linkpoint.kotlin-compile-limiter'
            }
            abstract class TimedCompileTask extends DefaultTask {
                @Input abstract Property<Long> getDurationMs()
                @OutputFile abstract RegularFileProperty getSpanFile()
                @TaskAction void record() {
                    long begin = System.nanoTime()
                    Thread.sleep(durationMs.get())
                    long end = System.nanoTime()
                    spanFile.get().asFile.parentFile.mkdirs()
                    spanFile.get().asFile.text = begin + ' ' + end
                }
            }
            [$taskListGroovy].each { taskName ->
                tasks.register(taskName, TimedCompileTask) {
                    durationMs.set(${durationMs}L)
                    spanFile.set(layout.buildDirectory.file(taskName + '.txt'))
                }
            }
            """.trimIndent() + "\n",
        )
    }

    private fun runKotlinCompileLimiterFixture(
        fixture: File,
        descriptors: File,
        taskName: String,
        extraArgs: List<String> = emptyList(),
    ) = GradleRunner
        .create()
        .withProjectDir(fixture)
        .withPluginClasspath(
            listOf(
                File(KotlinCompileLimiterPlugin::class.java.protectionDomain.codeSource.location.toURI()),
                descriptors,
            ).distinct(),
        ).withArguments(
            listOf(
                taskName,
                "--offline",
                "--configuration-cache",
                "--parallel",
                "--max-workers=4",
                "-Dorg.gradle.unsafe.isolated-projects=true",
                "-Dorg.gradle.jvmargs=-Xmx384m",
            ) + extraArgs + listOf("--rerun-tasks", "--console=plain"),
        ).build()

    private fun readCompileSpan(
        fixture: File,
        module: String,
        task: String,
    ): Pair<Long, Long> {
        val parts =
            File(fixture, "$module/build/$task.txt")
                .readBytes()
                .toString(Charsets.UTF_8)
                .trim()
                .split(" ")
                .map(String::toLong)
        return parts[0] to parts[1]
    }

    private fun compileSpansOverlap(
        a: Pair<Long, Long>,
        b: Pair<Long, Long>,
    ): Boolean = maxOf(a.first, b.first) < minOf(a.second, b.second)

    private fun maxConcurrentCompileSpans(spans: List<Pair<Long, Long>>): Int {
        val events =
            spans
                .flatMap { listOf(it.first to 1, it.second to -1) }
                .sortedWith(compareBy<Pair<Long, Int>> { it.first }.thenBy { it.second })
        var active = 0
        var peak = 0
        for ((_, delta) in events) {
            active += delta
            if (active > peak) {
                peak = active
            }
        }
        return peak
    }
}
