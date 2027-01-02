package app.linkpoint.buildlogic

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SkinContractsV2VerifierTest {
    private val liveV1File = File("../app/src/main/design-tokens/skin-contracts.v1.json")
    private val liveV2File = File("../app/src/main/design-tokens/skin-contracts.v2.json")
    private val liveCanonicalTokensFile = File("../app/src/main/design-tokens/canonical-tokens.json")

    @Suppress("UNCHECKED_CAST")
    private fun cloneLive(): MutableMap<String, Any?> {
        val raw = liveV2File.readText(Charsets.UTF_8)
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
    fun liveSkinContractsV2PassesOfflineVerification() {
        assertTrue("Expected skin-contracts.v2.json at ${liveV2File.absolutePath}", liveV2File.isFile)
        SkinContractsV2Verifier.verify(skinContractsV2File = liveV2File)
    }

    @Test
    fun tamperedPayloadFailsContentHashVerificationOffline() {
        val tempDir = Files.createTempDirectory("skin-v2-tamper-").toFile()
        try {
            val tampered = cloneLive()
            tampered["schemaVersion"] = 2

            @Suppress("UNCHECKED_CAST")
            val metadata = (tampered["metadata"] as Map<String, Any?>).toMutableMap()
            metadata["description"] = "Tampered offline description"
            tampered["metadata"] = metadata
            val file = File(tempDir, "skin-contracts.v2.json")
            writeJson(file, tampered)
            expectFailure("contentHash mismatch") {
                SkinContractsV2Verifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun recomputedContentHashWithoutSourceContentHashFailsVerificationOffline() {
        val tempDir = Files.createTempDirectory("skin-v2-source-hash-").toFile()
        try {
            val tampered = cloneLive()

            @Suppress("UNCHECKED_CAST")
            val metadata = (tampered["metadata"] as Map<String, Any?>).toMutableMap()
            metadata["description"] = "Locally modified description"
            tampered["metadata"] = metadata
            tampered["contentHash"] = SkinContractsVerifier.computeContentHash(tampered)
            val file = File(tempDir, "skin-contracts.v2.json")
            writeJson(file, tampered)
            expectFailure("sourceContentHash mismatch") {
                SkinContractsV2Verifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun removingStargateChevronsFailsVerificationEvenWithRecomputedHashes() {
        val tempDir = Files.createTempDirectory("skin-v2-stargate-").toFile()
        try {
            val invalid = cloneLive()
            val chromeEnums = (invalid["chromeEnums"] as Map<String, Any?>).toMutableMap()
            val progressStyles =
                (chromeEnums["SkinProgressStyle"] as List<Map<String, Any?>>)
                    .filterNot { it["name"] == "STARGATE_CHEVRONS" }
            chromeEnums["SkinProgressStyle"] = progressStyles
            invalid["chromeEnums"] = chromeEnums
            val hash = SkinContractsVerifier.computeContentHash(invalid)
            invalid["contentHash"] = hash
            invalid["sourceContentHash"] = hash
            val file = File(tempDir, "skin-contracts.v2.json")
            writeJson(file, invalid)
            expectFailure("STARGATE_CHEVRONS") {
                SkinContractsV2Verifier.verify(file)
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun upstreamGitRepoVerificationPassesForMatchingCommitAndFailsForDriftedCommit() {
        val tempDir = Files.createTempDirectory("skin-v2-upstream-").toFile()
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
            val upstreamFile = File(mockRepo, "docs/skin-contracts.v2.json")
            writeJson(upstreamFile, upstreamPayload)
            val _ = runGit(mockRepo, "add", "docs/skin-contracts.v2.json")
            val _ = runGit(mockRepo, "commit", "-m", "matching upstream skin-contracts v2")
            val matchingCommit = runGit(mockRepo, "rev-parse", "HEAD")

            val syncedLocal =
                cloneLive().apply {
                    val _ = put("sourceCommit", matchingCommit)
                }
            val syncedFile = File(tempDir, "synced-skin-contracts.v2.json")
            writeJson(syncedFile, syncedLocal)
            SkinContractsV2Verifier.verify(
                skinContractsV2File = syncedFile,
                upstreamDesignRepoDir = mockRepo,
            )

            @Suppress("UNCHECKED_CAST")
            val driftedMetadata = (upstreamPayload["metadata"] as Map<String, Any?>).toMutableMap()
            driftedMetadata["description"] = "Drifted upstream skin-contracts v2"
            val driftedUpstream =
                upstreamPayload.toMutableMap().apply {
                    val _ = put("metadata", driftedMetadata)
                }
            writeJson(upstreamFile, driftedUpstream)
            val _ = runGit(mockRepo, "add", "docs/skin-contracts.v2.json")
            val _ = runGit(mockRepo, "commit", "-m", "drifted upstream skin-contracts v2")
            val driftedCommit = runGit(mockRepo, "rev-parse", "HEAD")

            val driftedLocal =
                cloneLive().apply {
                    val _ = put("sourceCommit", driftedCommit)
                }
            val driftedFile = File(tempDir, "drifted-skin-contracts.v2.json")
            writeJson(driftedFile, driftedLocal)
            expectFailure("upstream provenance mismatch") {
                SkinContractsV2Verifier.verify(
                    skinContractsV2File = driftedFile,
                    upstreamDesignRepoDir = mockRepo,
                )
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun liveContractsPassCrossContractSliderTrackStyleVerification() {
        assertTrue(
            "ORBITAL_HUD must not be in legacyV1V2SliderTrackStyleExceptions",
            "ORBITAL_HUD" !in SkinContractsVerifier.legacyV1V2SliderTrackStyleExceptions,
        )
        SkinContractsVerifier.verify(
            skinContractsFile = liveV1File,
            canonicalTokensFile = liveCanonicalTokensFile,
            skinContractsV2File = liveV2File,
        )
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun driftingOrbitalHudSliderTrackStyleInV2FailsCrossContractVerification() {
        val tempDir = Files.createTempDirectory("skin-v2-orbital-drift-").toFile()
        try {
            val driftedV2 = cloneLive()
            val navChrome =
                (driftedV2["navChrome"] as List<Map<String, Any?>>).map { entry ->
                    if (entry["name"] == "ORBITAL_HUD") {
                        val copy = entry.toMutableMap()
                        val profile = (entry["controlProfile"] as Map<String, Any?>).toMutableMap()
                        profile["sliderTrackStyle"] = "ROUNDED"
                        copy["controlProfile"] = profile
                        copy
                    } else {
                        entry
                    }
                }
            driftedV2["navChrome"] = navChrome
            val hash = SkinContractsVerifier.computeContentHash(driftedV2)
            driftedV2["contentHash"] = hash
            driftedV2["sourceContentHash"] = hash
            val v2File = File(tempDir, "skin-contracts.v2.json")
            writeJson(v2File, driftedV2)
            expectFailure("navChrome 'ORBITAL_HUD' sliderTrackStyle mismatch") {
                SkinContractsVerifier.verify(
                    skinContractsFile = liveV1File,
                    canonicalTokensFile = liveCanonicalTokensFile,
                    skinContractsV2File = v2File,
                )
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    @Suppress("UNCHECKED_CAST")
    fun driftingOrbitalHudSliderTrackStyleInV1FailsCrossContractVerification() {
        val tempDir = Files.createTempDirectory("skin-v1-orbital-drift-").toFile()
        try {
            val driftedV1 = JsonSlurper().parseText(liveV1File.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            val navChrome =
                (driftedV1["navChrome"] as List<Map<String, Any?>>).map { entry ->
                    if (entry["name"] == "ORBITAL_HUD") {
                        entry.toMutableMap().apply { put("sliderTrackStyle", "ROUNDED") }
                    } else {
                        entry
                    }
                }
            driftedV1["navChrome"] = navChrome
            val hash = SkinContractsVerifier.computeContentHash(driftedV1)
            driftedV1["contentHash"] = hash
            driftedV1["sourceContentHash"] = hash
            val v1File = File(tempDir, "skin-contracts.v1.json")
            writeJson(v1File, driftedV1)
            expectFailure("navChrome 'ORBITAL_HUD' sliderTrackStyle mismatch") {
                SkinContractsVerifier.verify(
                    skinContractsFile = v1File,
                    canonicalTokensFile = liveCanonicalTokensFile,
                    skinContractsV2File = liveV2File,
                )
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
