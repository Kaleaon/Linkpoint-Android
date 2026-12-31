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
        NavigationTaxonomyVerifier.verify(liveTaxonomyFile)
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
