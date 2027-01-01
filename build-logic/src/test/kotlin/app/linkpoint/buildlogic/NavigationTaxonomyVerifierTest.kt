package app.linkpoint.buildlogic

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NavigationTaxonomyVerifierTest {
    private val liveTaxonomyFile = File("../app/src/test/resources/navigation/navigation-taxonomy.v1.json")

    @Suppress("UNCHECKED_CAST")
    private fun cloneLive(): MutableMap<String, Any?> {
        val raw = liveTaxonomyFile.readText(Charsets.UTF_8)
        return JsonSlurper().parseText(raw) as MutableMap<String, Any?>
    }

    private fun writeJson(
        file: File,
        data: Map<String, Any?>,
    ) {
        val _ = file.parentFile?.mkdirs()
        file.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(data)) + "\n", Charsets.UTF_8)
    }

    private fun expectFailure(
        expectedSubstring: String,
        block: () -> Unit,
    ) {
        val failure =
            try {
                block()
                null
            } catch (e: GradleException) {
                e
            }
        assertTrue("Expected GradleException containing '$expectedSubstring', but verification passed.", failure != null)
        assertTrue(
            "Expected failure message to contain '$expectedSubstring', got:\n${failure!!.message}",
            expectedSubstring in failure.message.orEmpty(),
        )
    }

    private fun runGit(
        dir: File,
        vararg args: String,
    ): String {
        val proc =
            ProcessBuilder(listOf("git", "-C", dir.absolutePath) + args.toList())
                .redirectErrorStream(true)
                .start()
        val output = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val code = proc.waitFor()
        check(code == 0) { "git ${args.joinToString(" ")} failed ($code): $output" }
        return output.trim()
    }

    @Test
    fun liveNavigationTaxonomyPassesOfflineVerification() {
        assertTrue("Expected navigation-taxonomy.v1.json at ${liveTaxonomyFile.absolutePath}", liveTaxonomyFile.isFile)
        val upstreamRepoDir =
            (
                System.getProperty("linkpoint.upstreamDesignRepoDir")
                    ?: System.getenv("LINKPOINT_UPSTREAM_DESIGN_REPO_DIR")
                )?.trim()?.takeIf { it.isNotEmpty() }?.let(::File)
        val verifyUpstreamRemote =
            (
                System.getProperty("linkpoint.verifyUpstreamRemote")
                    ?: System.getenv("LINKPOINT_VERIFY_UPSTREAM_REMOTE")
                )?.trim()?.equals("true", ignoreCase = true) == true
        NavigationTaxonomyVerifier.verify(
            navigationTaxonomyFile = liveTaxonomyFile,
            upstreamDesignRepoDir = upstreamRepoDir,
            verifyUpstreamRemote = verifyUpstreamRemote,
        )
    }

    @Test
    fun tamperedPayloadFailsContentHashVerificationOffline() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-tamper-").toFile()
        try {
            val tampered = cloneLive()
            tampered["description"] = "Tampered offline description"
            val file = File(tempDir, "navigation-taxonomy.v1.json")
            writeJson(file, tampered)
            expectFailure("contentHash mismatch") {
                NavigationTaxonomyVerifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun recomputedContentHashWithoutSourceContentHashFailsVerificationOffline() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-source-hash-").toFile()
        try {
            val tampered = cloneLive()
            tampered["description"] = "Locally modified description"
            tampered["contentHash"] = SkinContractsVerifier.computeContentHash(tampered)
            val file = File(tempDir, "navigation-taxonomy.v1.json")
            writeJson(file, tampered)
            expectFailure("sourceContentHash mismatch") {
                NavigationTaxonomyVerifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun compactTabOutsideWideRailFailsVerificationEvenWithRecomputedHashes() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-compact-rail-").toFile()
        try {
            val invalid = cloneLive()
            invalid["compactTabIds"] = listOf("Chat", "Friends", "Radar", "Map", "3D View", "More")
            val hash = SkinContractsVerifier.computeContentHash(invalid)
            invalid["contentHash"] = hash
            invalid["sourceContentHash"] = hash
            val file = File(tempDir, "navigation-taxonomy.v1.json")
            writeJson(file, invalid)
            expectFailure("compactTabIds entry 'Radar' must also be declared in wideRailIds") {
                NavigationTaxonomyVerifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun legacyStringMoreCategoriesAndMissingRequiresDeveloperModeFailVerification() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-schema-").toFile()
        try {
            val legacyCategories = cloneLive()
            legacyCategories["moreCategories"] = listOf("World and Assets", "Social and Grid", "System and Account")
            val catHash = SkinContractsVerifier.computeContentHash(legacyCategories)
            legacyCategories["contentHash"] = catHash
            legacyCategories["sourceContentHash"] = catHash
            val catFile = File(tempDir, "legacy-categories.json")
            writeJson(catFile, legacyCategories)
            expectFailure("moreCategories entry must be a JSON object") {
                NavigationTaxonomyVerifier.verify(catFile)
            }

            val missingDevFlag = cloneLive()

            @Suppress("UNCHECKED_CAST")
            val destinations = (missingDevFlag["moreHubDestinations"] as List<Map<String, Any?>>).mapIndexed { i, entry ->
                if (i == 0) entry.toMutableMap().apply { remove("requiresDeveloperMode") } else entry
            }
            missingDevFlag["moreHubDestinations"] = destinations
            val devHash = SkinContractsVerifier.computeContentHash(missingDevFlag)
            missingDevFlag["contentHash"] = devHash
            missingDevFlag["sourceContentHash"] = devHash
            val devFile = File(tempDir, "missing-dev-mode.json")
            writeJson(devFile, missingDevFlag)
            expectFailure("must declare boolean 'requiresDeveloperMode'") {
                NavigationTaxonomyVerifier.verify(devFile)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun wideRailAndMoreHubOverlapAndUnknownPivotScreenFailVerification() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-overlap-").toFile()
        try {
            val overlapping = cloneLive()
            overlapping["wideRailIds"] = listOf("Chat", "Friends", "Map", "3D View", "Inventory", "More")
            val overlapHash = SkinContractsVerifier.computeContentHash(overlapping)
            overlapping["contentHash"] = overlapHash
            overlapping["sourceContentHash"] = overlapHash
            val overlapFile = File(tempDir, "overlap.json")
            writeJson(overlapFile, overlapping)
            expectFailure("moreHubDestinations entry 'Inventory' must not overlap with wideRailIds") {
                NavigationTaxonomyVerifier.verify(overlapFile)
            }

            val unknownPivot = cloneLive()
            unknownPivot["compactPivotSections"] = listOf(
                mapOf("id" to "3d", "screen" to "3D View"),
                mapOf("id" to "unknown", "screen" to "NonExistent"),
            )
            val pivotHash = SkinContractsVerifier.computeContentHash(unknownPivot)
            unknownPivot["contentHash"] = pivotHash
            unknownPivot["sourceContentHash"] = pivotHash
            val pivotFile = File(tempDir, "unknown-pivot.json")
            writeJson(pivotFile, unknownPivot)
            expectFailure("not in wideRailIds or moreHubDestinations") {
                NavigationTaxonomyVerifier.verify(pivotFile)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun upstreamGitRepoVerificationPassesForMatchingCommitAndFailsForDriftedCommit() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-upstream-").toFile()
        try {
            val mockRepo = File(tempDir, "mock-linkpoint-design").apply { val _ = mkdirs() }
            val _ = runGit(mockRepo, "init")
            val _ = runGit(mockRepo, "config", "user.email", "test@linkpoint.app")
            val _ = runGit(mockRepo, "config", "user.name", "Linkpoint Test")

            val upstreamPayload =
                cloneLive().apply {
                    val _ = remove("sourceCommit")
                    val _ = remove("contentHash")
                    val _ = remove("sourceContentHash")
                }
            val upstreamFile = File(mockRepo, "docs/navigation-taxonomy.v1.json")
            writeJson(upstreamFile, upstreamPayload)
            val _ = runGit(mockRepo, "add", "docs/navigation-taxonomy.v1.json")
            val _ = runGit(mockRepo, "commit", "-m", "matching upstream navigation taxonomy")
            val matchingCommit = runGit(mockRepo, "rev-parse", "HEAD")

            val syncedLocal =
                cloneLive().apply {
                    val _ = put("sourceCommit", matchingCommit)
                }
            val syncedFile = File(tempDir, "synced-navigation-taxonomy.json")
            writeJson(syncedFile, syncedLocal)
            NavigationTaxonomyVerifier.verify(
                navigationTaxonomyFile = syncedFile,
                upstreamDesignRepoDir = mockRepo,
            )

            val driftedUpstream =
                cloneLive().apply {
                    val _ = remove("sourceCommit")
                    val _ = remove("contentHash")
                    val _ = remove("sourceContentHash")
                    val _ = put("description", "Drifted upstream navigation taxonomy")
                }
            writeJson(upstreamFile, driftedUpstream)
            val _ = runGit(mockRepo, "add", "docs/navigation-taxonomy.v1.json")
            val _ = runGit(mockRepo, "commit", "-m", "drifted upstream navigation taxonomy")
            val driftedCommit = runGit(mockRepo, "rev-parse", "HEAD")

            val driftedLocal =
                cloneLive().apply {
                    val _ = put("sourceCommit", driftedCommit)
                }
            val driftedFile = File(tempDir, "drifted-navigation-taxonomy.json")
            writeJson(driftedFile, driftedLocal)
            expectFailure("upstream provenance mismatch") {
                NavigationTaxonomyVerifier.verify(
                    navigationTaxonomyFile = driftedFile,
                    upstreamDesignRepoDir = mockRepo,
                )
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun moreCategoriesRejectsPlainStringAndNonBooleanDefaultExpanded() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-categories-").toFile()
        try {
            val stringCategories = cloneLive()
            stringCategories["moreCategories"] = listOf("World and Assets", "Social and Grid", "System and Account")
            val stringHash = SkinContractsVerifier.computeContentHash(stringCategories)
            stringCategories["contentHash"] = stringHash
            stringCategories["sourceContentHash"] = stringHash
            val stringFile = File(tempDir, "string-categories.json")
            writeJson(stringFile, stringCategories)
            expectFailure("moreCategories entry must be a JSON object") {
                NavigationTaxonomyVerifier.verify(stringFile)
            }

            val badDefaultExpanded = cloneLive()
            badDefaultExpanded["moreCategories"] =
                listOf(
                    mapOf("id" to "World and Assets", "defaultExpanded" to "yes"),
                    mapOf("id" to "Social and Grid", "defaultExpanded" to true),
                    mapOf("id" to "System and Account", "defaultExpanded" to false),
                )
            val badHash = SkinContractsVerifier.computeContentHash(badDefaultExpanded)
            badDefaultExpanded["contentHash"] = badHash
            badDefaultExpanded["sourceContentHash"] = badHash
            val badFile = File(tempDir, "bad-default-expanded.json")
            writeJson(badFile, badDefaultExpanded)
            expectFailure("must declare boolean 'defaultExpanded'") {
                NavigationTaxonomyVerifier.verify(badFile)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun compactPivotSectionsAcceptsMoreHubDestinationAndRejectsUnknownScreen() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-pivots-").toFile()
        try {
            val valid = cloneLive()
            valid["wideRailIds"] = listOf("Chat", "Friends", "Map", "3D View", "More")
            valid["compactTabIds"] = listOf("Chat", "Friends", "Map", "3D View", "More")
            valid["compactPivotSections"] =
                listOf(
                    mapOf("id" to "3d", "screen" to "3D View"),
                    mapOf("id" to "chat", "screen" to "Chat"),
                    mapOf("id" to "people", "screen" to "Friends"),
                    mapOf("id" to "inventory", "screen" to "Inventory"),
                )
            val validHash = SkinContractsVerifier.computeContentHash(valid)
            valid["contentHash"] = validHash
            valid["sourceContentHash"] = validHash
            val validFile = File(tempDir, "valid-pivots.json")
            writeJson(validFile, valid)
            NavigationTaxonomyVerifier.verify(validFile)

            val invalid = cloneLive()
            invalid["compactPivotSections"] =
                listOf(
                    mapOf("id" to "3d", "screen" to "3D View"),
                    mapOf("id" to "unknown", "screen" to "NonExistentScreen"),
                )
            val invalidHash = SkinContractsVerifier.computeContentHash(invalid)
            invalid["contentHash"] = invalidHash
            invalid["sourceContentHash"] = invalidHash
            val invalidFile = File(tempDir, "invalid-pivots.json")
            writeJson(invalidFile, invalid)
            expectFailure("not in wideRailIds or moreHubDestinations") {
                NavigationTaxonomyVerifier.verify(invalidFile)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun moreHubDestinationsRejectsNonBooleanRequiresDeveloperMode() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-dev-mode-").toFile()
        try {
            val invalid = cloneLive()
            val destinations = (invalid["moreHubDestinations"] as List<Map<String, Any?>>).mapIndexed { index, entry ->
                if (index == 0) {
                    entry.toMutableMap().apply { put("requiresDeveloperMode", "true") }
                } else {
                    entry
                }
            }
            invalid["moreHubDestinations"] = destinations
            val hash = SkinContractsVerifier.computeContentHash(invalid)
            invalid["contentHash"] = hash
            invalid["sourceContentHash"] = hash
            val file = File(tempDir, "invalid-dev-mode.json")
            writeJson(file, invalid)
            expectFailure("must declare boolean 'requiresDeveloperMode'") {
                NavigationTaxonomyVerifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun requireDesignHeadToleratesUnrelatedCommitsAndRejectsUnmergedOrStaleContracts() {
        val tempDir = Files.createTempDirectory("nav-taxonomy-freshness-").toFile()
        try {
            val mockRepo = File(tempDir, "mock-linkpoint-design").apply { val _ = mkdirs() }
            val _ = runGit(mockRepo, "init")
            val _ = runGit(mockRepo, "config", "user.email", "test@linkpoint.app")
            val _ = runGit(mockRepo, "config", "user.name", "Linkpoint Test")

            val upstreamPayload =
                cloneLive().apply {
                    val _ = remove("sourceCommit")
                    val _ = remove("contentHash")
                    val _ = remove("sourceContentHash")
                }
            val upstreamFile = File(mockRepo, "docs/navigation-taxonomy.v1.json")
            writeJson(upstreamFile, upstreamPayload)
            val _ = runGit(mockRepo, "add", "docs/navigation-taxonomy.v1.json")
            val _ = runGit(mockRepo, "commit", "-m", "base navigation taxonomy")
            val baseCommit = runGit(mockRepo, "rev-parse", "HEAD")

            File(mockRepo, "README.md").writeText("# Design\n", Charsets.UTF_8)
            val _ = runGit(mockRepo, "add", "README.md")
            val _ = runGit(mockRepo, "commit", "-m", "unrelated readme edit")
            val mainCommit = runGit(mockRepo, "rev-parse", "HEAD")
            val _ = runGit(mockRepo, "update-ref", "refs/remotes/origin/main", mainCommit)

            val syncedFile = File(tempDir, "synced-navigation-taxonomy.json")
            writeJson(syncedFile, cloneLive().apply { val _ = put("sourceCommit", baseCommit) })
            NavigationTaxonomyVerifier.verify(
                navigationTaxonomyFile = syncedFile,
                upstreamDesignRepoDir = mockRepo,
                requireDesignHead = true,
            )

            val _ = runGit(mockRepo, "checkout", "-b", "feature/unmerged-taxonomy")
            val unmergedPayload =
                upstreamPayload.toMutableMap().apply {
                    val _ = put("description", "Unmerged branch taxonomy")
                }
            writeJson(upstreamFile, unmergedPayload)
            val _ = runGit(mockRepo, "add", "docs/navigation-taxonomy.v1.json")
            val _ = runGit(mockRepo, "commit", "-m", "unmerged taxonomy edit")
            val unmergedCommit = runGit(mockRepo, "rev-parse", "HEAD")
            val unmergedHash = SkinContractsVerifier.computeContentHash(unmergedPayload)
            val unmergedFile = File(tempDir, "unmerged-navigation-taxonomy.json")
            writeJson(
                unmergedFile,
                unmergedPayload.toMutableMap().apply {
                    val _ = put("sourceCommit", unmergedCommit)
                    val _ = put("contentHash", unmergedHash)
                    val _ = put("sourceContentHash", unmergedHash)
                },
            )
            expectFailure("not reachable from origin/main") {
                NavigationTaxonomyVerifier.verify(
                    navigationTaxonomyFile = unmergedFile,
                    upstreamDesignRepoDir = mockRepo,
                    requireDesignHead = true,
                )
            }

            val _ = runGit(mockRepo, "checkout", mainCommit)
            val updatedPayload =
                upstreamPayload.toMutableMap().apply {
                    val _ = put("description", "Updated taxonomy on main")
                }
            writeJson(upstreamFile, updatedPayload)
            val _ = runGit(mockRepo, "add", "docs/navigation-taxonomy.v1.json")
            val _ = runGit(mockRepo, "commit", "-m", "update taxonomy on main")
            val advancedMain = runGit(mockRepo, "rev-parse", "HEAD")
            val _ = runGit(mockRepo, "update-ref", "refs/remotes/origin/main", advancedMain)

            expectFailure("stale upstream contract") {
                NavigationTaxonomyVerifier.verify(
                    navigationTaxonomyFile = syncedFile,
                    upstreamDesignRepoDir = mockRepo,
                    requireDesignHead = true,
                )
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
