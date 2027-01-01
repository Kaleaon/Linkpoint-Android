package app.linkpoint.buildlogic

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DeclutterContractsVerifierTest {
    private val liveDeclutterFile = File("../app/src/test/resources/navigation/declutter-contracts.v1.json")

    @Suppress("UNCHECKED_CAST")
    private fun cloneLive(): MutableMap<String, Any?> {
        val raw = liveDeclutterFile.readText(Charsets.UTF_8)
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
    fun liveDeclutterContractsPassesOfflineVerification() {
        assertTrue("Expected declutter-contracts.v1.json at ${liveDeclutterFile.absolutePath}", liveDeclutterFile.isFile)
        DeclutterContractsVerifier.verify(declutterContractsFile = liveDeclutterFile)
    }

    @Test
    fun tamperedPayloadFailsContentHashVerificationOffline() {
        val tempDir = Files.createTempDirectory("declutter-tamper-").toFile()
        try {
            val tampered = cloneLive()
            tampered["description"] = "Tampered offline description"
            val file = File(tempDir, "declutter-contracts.v1.json")
            writeJson(file, tampered)
            expectFailure("contentHash mismatch") {
                DeclutterContractsVerifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun recomputedContentHashWithoutSourceContentHashFailsVerificationOffline() {
        val tempDir = Files.createTempDirectory("declutter-source-hash-").toFile()
        try {
            val tampered = cloneLive()
            tampered["description"] = "Locally modified description"
            tampered["contentHash"] = SkinContractsVerifier.computeContentHash(tampered)
            val file = File(tempDir, "declutter-contracts.v1.json")
            writeJson(file, tampered)
            expectFailure("sourceContentHash mismatch") {
                DeclutterContractsVerifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun removingSltClockFromTabletEssentialsFailsVerificationEvenWithRecomputedHashes() {
        val tempDir = Files.createTempDirectory("declutter-slt-clock-").toFile()
        try {
            val invalid = cloneLive()
            val worldHud = (invalid["worldHud"] as Map<String, Any?>).toMutableMap()
            worldHud["defaultTopEssentialsTablet"] =
                (worldHud["defaultTopEssentialsTablet"] as List<String>).filterNot { it == "SLT_CLOCK" }
            invalid["worldHud"] = worldHud
            val hash = SkinContractsVerifier.computeContentHash(invalid)
            invalid["contentHash"] = hash
            invalid["sourceContentHash"] = hash
            val file = File(tempDir, "declutter-contracts.v1.json")
            writeJson(file, invalid)
            expectFailure("SLT_CLOCK") {
                DeclutterContractsVerifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun upstreamGitRepoVerificationPassesForMatchingCommitAndFailsForDriftedCommit() {
        val tempDir = Files.createTempDirectory("declutter-upstream-").toFile()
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
            val upstreamFile = File(mockRepo, "docs/declutter-contracts.v1.json")
            writeJson(upstreamFile, upstreamPayload)
            val _ = runGit(mockRepo, "add", "docs/declutter-contracts.v1.json")
            val _ = runGit(mockRepo, "commit", "-m", "matching upstream declutter contracts")
            val matchingCommit = runGit(mockRepo, "rev-parse", "HEAD")

            val syncedLocal =
                cloneLive().apply {
                    val _ = put("sourceCommit", matchingCommit)
                }
            val syncedFile = File(tempDir, "synced-declutter-contracts.v1.json")
            writeJson(syncedFile, syncedLocal)
            DeclutterContractsVerifier.verify(
                declutterContractsFile = syncedFile,
                upstreamDesignRepoDir = mockRepo,
            )

            val driftedUpstream =
                upstreamPayload.toMutableMap().apply {
                    val _ = put("description", "Drifted upstream declutter contracts")
                }
            writeJson(upstreamFile, driftedUpstream)
            val _ = runGit(mockRepo, "add", "docs/declutter-contracts.v1.json")
            val _ = runGit(mockRepo, "commit", "-m", "drifted upstream declutter contracts")
            val driftedCommit = runGit(mockRepo, "rev-parse", "HEAD")

            val driftedLocal =
                cloneLive().apply {
                    val _ = put("sourceCommit", driftedCommit)
                }
            val driftedFile = File(tempDir, "drifted-declutter-contracts.v1.json")
            writeJson(driftedFile, driftedLocal)
            expectFailure("upstream provenance mismatch") {
                DeclutterContractsVerifier.verify(
                    declutterContractsFile = driftedFile,
                    upstreamDesignRepoDir = mockRepo,
                )
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
