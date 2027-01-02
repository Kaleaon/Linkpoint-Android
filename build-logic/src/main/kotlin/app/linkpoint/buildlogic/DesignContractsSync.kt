package app.linkpoint.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files

object DesignContractsSync {
    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")
    private const val UPSTREAM_DESIGN_TARBALL_BASE_URL =
        "https://codeload.github.com/Kaleaon/linkpoint-design/tar.gz"

    private data class CommandResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
    )

    private fun runCommand(
        workingDir: File,
        vararg args: String,
    ): CommandResult {
        val process =
            try {
                ProcessBuilder(args.toList())
                    .directory(workingDir)
                    .redirectErrorStream(false)
                    .start()
            } catch (e: Exception) {
                throw GradleException("Failed to execute '${args.joinToString(" ")}' in '${workingDir.path}': ${e.message}", e)
            }
        val stdout = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val stderr = process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exitCode = process.waitFor()
        return CommandResult(exitCode = exitCode, stdout = stdout, stderr = stderr)
    }

    /**
     * Verifies that [designRepoDir] is a clean Git checkout whose `HEAD` commit is merged into
     * `origin/main`, returning the resolved 40-character lowercase hex commit SHA.
     */
    fun validateUpstreamCheckout(designRepoDir: File): String {
        if (!designRepoDir.isDirectory) {
            throw GradleException(
                "linkpoint-design checkout directory does not exist: '${designRepoDir.path}'. " +
                    "Pass -Plinkpoint.designRepoDir=<path-to-linkpoint-design>.",
            )
        }

        val statusResult = runCommand(designRepoDir, "git", "-C", designRepoDir.absolutePath, "status", "--porcelain")
        if (statusResult.exitCode != 0) {
            throw GradleException(
                "Failed to inspect git status in '${designRepoDir.path}' " +
                    "(git status --porcelain exit ${statusResult.exitCode}: ${statusResult.stderr.trim()}).",
            )
        }
        if (statusResult.stdout.isNotBlank()) {
            throw GradleException(
                "Refusing to sync from dirty linkpoint-design checkout '${designRepoDir.path}'. " +
                    "Commit, stash, or revert local changes before running :app:syncDesignContracts:\n" +
                    statusResult.stdout.trim(),
            )
        }

        val revParseResult = runCommand(designRepoDir, "git", "-C", designRepoDir.absolutePath, "rev-parse", "HEAD")
        val sourceCommit = revParseResult.stdout.trim()
        if (revParseResult.exitCode != 0 || !gitShaRegex.matches(sourceCommit)) {
            throw GradleException(
                "Failed to resolve HEAD commit SHA in '${designRepoDir.path}' " +
                    "(git rev-parse HEAD exit ${revParseResult.exitCode}: ${revParseResult.stderr.trim()}).",
            )
        }

        val ancestorResult =
            runCommand(
                designRepoDir,
                "git",
                "-C",
                designRepoDir.absolutePath,
                "merge-base",
                "--is-ancestor",
                "HEAD",
                "origin/main",
            )
        if (ancestorResult.exitCode != 0) {
            val details = (ancestorResult.stderr.ifBlank { ancestorResult.stdout }).trim()
            throw GradleException(
                "Refusing to sync unmerged linkpoint-design commit '$sourceCommit' in '${designRepoDir.path}': " +
                    "HEAD is not reachable from origin/main (git merge-base --is-ancestor HEAD origin/main exit " +
                    "${ancestorResult.exitCode}${if (details.isNotBlank()) ": $details" else ""}). " +
                    "Merge your changes into linkpoint-design main first and fetch origin/main before syncing Android.",
            )
        }

        return sourceCommit
    }

    private fun escapeJsonString(raw: String): String = buildString(raw.length + 2) {
        append('"')
        for (ch in raw) {
            when (ch) {
                '"' -> append("\\\"")

                '\\' -> append("\\\\")

                '\b' -> append("\\b")

                '\u000C' -> append("\\f")

                '\n' -> append("\\n")

                '\r' -> append("\\r")

                '\t' -> append("\\t")

                else ->
                    if (ch.code < 0x20) {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
            }
        }
        append('"')
    }

    private fun formatNumber(value: Number): String {
        val bd =
            when (value) {
                is BigDecimal -> value
                is BigInteger -> BigDecimal(value)
                is Int, is Long, is Short, is Byte -> BigDecimal.valueOf(value.toLong())
                else -> BigDecimal(value.toString())
            }.stripTrailingZeros()
        return when {
            bd.compareTo(BigDecimal.ZERO) == 0 -> "0"
            bd.scale() <= 0 -> bd.toBigInteger().toString()
            else -> bd.toPlainString()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun prettyPrintJson(
        value: Any?,
        indentLevel: Int = 0,
    ): String {
        val indent = "  ".repeat(indentLevel)
        val childIndent = "  ".repeat(indentLevel + 1)
        return when (value) {
            null -> "null"

            is Boolean -> value.toString()

            is Number -> formatNumber(value)

            is String -> escapeJsonString(value)

            is List<*> ->
                if (value.isEmpty()) {
                    "[]"
                } else {
                    value.joinToString(
                        separator = ",\n$childIndent",
                        prefix = "[\n$childIndent",
                        postfix = "\n$indent]",
                    ) { prettyPrintJson(it, indentLevel + 1) }
                }

            is Map<*, *> -> {
                val map = value as Map<String, Any?>
                if (map.isEmpty()) {
                    "{}"
                } else {
                    map.entries.joinToString(
                        separator = ",\n$childIndent",
                        prefix = "{\n$childIndent",
                        postfix = "\n$indent}",
                    ) { (k, v) ->
                        "${escapeJsonString(k)}: ${prettyPrintJson(v, indentLevel + 1)}"
                    }
                }
            }

            else -> throw GradleException("Unsupported JSON value type: ${value::class.java.name}")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun copyAndStampContract(
        upstreamFile: File,
        targetFile: File,
        sourceCommit: String,
    ): String {
        if (!upstreamFile.isFile) {
            throw GradleException("Missing upstream design contract file: ${upstreamFile.path}")
        }
        val parsed =
            try {
                JsonSlurper().parse(upstreamFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException("Failed to parse upstream contract '${upstreamFile.path}': ${e.message}", e)
            }
                ?: throw GradleException("Upstream contract '${upstreamFile.path}' root must be a JSON object.")

        val stripped = linkedMapOf<String, Any?>()
        for ((key, value) in parsed) {
            if (key == "sourceCommit" || key == "contentHash" || key == "sourceContentHash") continue
            stripped[key] = value
        }
        val hash = SkinContractsVerifier.computeContentHash(stripped)

        val stamped = linkedMapOf<String, Any?>()
        val headerKeys = listOf("\$schema", "schemaVersion", "id", "description")
        for (headerKey in headerKeys) {
            if (stripped.containsKey(headerKey)) {
                stamped[headerKey] = stripped[headerKey]
            }
        }
        stamped["sourceCommit"] = sourceCommit
        stamped["contentHash"] = hash
        stamped["sourceContentHash"] = hash
        for ((key, value) in stripped) {
            if (key !in stamped) {
                stamped[key] = value
            }
        }

        val _ = targetFile.parentFile?.mkdirs()
        targetFile.writeText(prettyPrintJson(stamped) + "\n", Charsets.UTF_8)
        return hash
    }

    /**
     * Syncs all seven Android design contract snapshots from a validated, clean, merged
     * [designRepoDir] checkout.
     */
    fun syncAll(
        designRepoDir: File,
        canonicalTokensFile: File,
        skinContractsFile: File,
        skinContractsV2File: File,
        iconRegistryFile: File,
        screenCatalogFile: File,
        navigationTaxonomyFile: File,
        declutterContractsFile: File,
    ): String {
        val sourceCommit = validateUpstreamCheckout(designRepoDir)

        val exporterScript = File(designRepoDir, "scripts/export-android-tokens.mjs")
        if (!exporterScript.isFile) {
            throw GradleException(
                "Missing scripts/export-android-tokens.mjs in linkpoint-design checkout '${designRepoDir.path}'.",
            )
        }
        val _ = canonicalTokensFile.parentFile?.mkdirs()
        val exportResult =
            runCommand(
                designRepoDir,
                "node",
                exporterScript.absolutePath,
                "--out",
                canonicalTokensFile.absolutePath,
                "--validate",
                "--source-commit",
                sourceCommit,
            )
        if (exportResult.exitCode != 0) {
            val details = (exportResult.stderr.ifBlank { exportResult.stdout }).trim()
            throw GradleException(
                "Failed to export canonical-tokens.json via scripts/export-android-tokens.mjs " +
                    "(exit ${exportResult.exitCode}):\n$details",
            )
        }

        val _ =
            copyAndStampContract(
                upstreamFile = File(designRepoDir, "docs/skin-contracts.v1.json"),
                targetFile = skinContractsFile,
                sourceCommit = sourceCommit,
            )
        val _ =
            copyAndStampContract(
                upstreamFile = File(designRepoDir, "docs/skin-contracts.v2.json"),
                targetFile = skinContractsV2File,
                sourceCommit = sourceCommit,
            )
        val _ =
            copyAndStampContract(
                upstreamFile = File(designRepoDir, "docs/icon-registry.v1.json"),
                targetFile = iconRegistryFile,
                sourceCommit = sourceCommit,
            )
        val _ =
            copyAndStampContract(
                upstreamFile = File(designRepoDir, "docs/screen-catalog.json"),
                targetFile = screenCatalogFile,
                sourceCommit = sourceCommit,
            )
        val _ =
            copyAndStampContract(
                upstreamFile = File(designRepoDir, "docs/navigation-taxonomy.v1.json"),
                targetFile = navigationTaxonomyFile,
                sourceCommit = sourceCommit,
            )
        val _ =
            copyAndStampContract(
                upstreamFile = File(designRepoDir, "docs/declutter-contracts.v1.json"),
                targetFile = declutterContractsFile,
                sourceCommit = sourceCommit,
            )

        return sourceCommit
    }

    @Suppress("UNCHECKED_CAST")
    internal fun verifyCanonicalTokensProvenance(
        canonicalTokensFile: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
    ) {
        val parsed =
            try {
                JsonSlurper().parse(canonicalTokensFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException(
                    "Failed to parse canonical-tokens.json at ${canonicalTokensFile.path}: ${e.message}",
                    e,
                )
            }
                ?: throw GradleException("canonical-tokens.json root must be a JSON object.")

        val sourceCommit = parsed["sourceCommit"] as? String
        if (sourceCommit == null || !gitShaRegex.matches(sourceCommit)) {
            throw GradleException(
                "canonical-tokens.json sourceCommit must be a 40-character lowercase hex Git SHA (found '$sourceCommit'). " +
                    "Re-export canonical-tokens.json via :app:syncDesignContracts.",
            )
        }
        val declaredContentHash = parsed["contentHash"] as? String
        if (declaredContentHash == null || !contentHashRegex.matches(declaredContentHash)) {
            throw GradleException(
                "canonical-tokens.json contentHash must match 'sha256:<64 hex chars>' (found '$declaredContentHash'). " +
                    "Re-export canonical-tokens.json via :app:syncDesignContracts.",
            )
        }

        if (upstreamDesignRepoDir == null && !verifyUpstreamRemote) {
            return
        }

        val tempRoot = Files.createTempDirectory("linkpoint-upstream-tokens-").toFile()
        try {
            val exportDir = File(tempRoot, "repo").apply { val _ = mkdirs() }
            if (upstreamDesignRepoDir != null) {
                if (!upstreamDesignRepoDir.isDirectory) {
                    throw GradleException(
                        "upstream linkpoint-design checkout directory does not exist: ${upstreamDesignRepoDir.path}",
                    )
                }
                val ancestorResult =
                    runCommand(
                        upstreamDesignRepoDir,
                        "git",
                        "-C",
                        upstreamDesignRepoDir.absolutePath,
                        "merge-base",
                        "--is-ancestor",
                        sourceCommit,
                        "HEAD",
                    )
                if (ancestorResult.exitCode != 0) {
                    val details = (ancestorResult.stderr.ifBlank { ancestorResult.stdout }).trim()
                    throw GradleException(
                        "canonical-tokens.json upstream provenance check failed: commit '$sourceCommit' is not " +
                            "reachable from HEAD in '${upstreamDesignRepoDir.path}' (git merge-base --is-ancestor exit " +
                            "${ancestorResult.exitCode}${if (details.isNotBlank()) ": $details" else ""}). " +
                            "Upstream token edits to Kaleaon/linkpoint-design main first and re-sync via :app:syncDesignContracts.",
                    )
                }

                val archiveFile = File(tempRoot, "upstream.tar")
                val archiveResult =
                    runCommand(
                        upstreamDesignRepoDir,
                        "git",
                        "-C",
                        upstreamDesignRepoDir.absolutePath,
                        "archive",
                        "--format=tar",
                        "-o",
                        archiveFile.absolutePath,
                        sourceCommit,
                    )
                if (archiveResult.exitCode != 0) {
                    throw GradleException(
                        "Failed to archive upstream linkpoint-design@$sourceCommit from '${upstreamDesignRepoDir.path}' " +
                            "(git archive exit ${archiveResult.exitCode}: ${archiveResult.stderr.trim()}).",
                    )
                }
                val untarResult = runCommand(tempRoot, "tar", "-xf", archiveFile.absolutePath, "-C", exportDir.absolutePath)
                if (untarResult.exitCode != 0) {
                    throw GradleException(
                        "Failed to extract upstream linkpoint-design@$sourceCommit archive " +
                            "(tar exit ${untarResult.exitCode}: ${untarResult.stderr.trim()}).",
                    )
                }
            } else {
                val tarGzFile = File(tempRoot, "upstream.tar.gz")
                val url = "$UPSTREAM_DESIGN_TARBALL_BASE_URL/$sourceCommit"
                val connection = URI(url).toURL().openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                try {
                    val statusCode = connection.responseCode
                    if (statusCode != HttpURLConnection.HTTP_OK) {
                        throw GradleException(
                            "canonical-tokens.json upstream fetch failed with HTTP $statusCode for '$url'. " +
                                "Upstream token edits to Kaleaon/linkpoint-design first and re-sync via :app:syncDesignContracts.",
                        )
                    }
                    connection.inputStream.use { input ->
                        tarGzFile.outputStream().use { output -> input.copyTo(output) }
                    }
                } finally {
                    connection.disconnect()
                }
                val untarResult =
                    runCommand(
                        tempRoot,
                        "tar",
                        "-xzf",
                        tarGzFile.absolutePath,
                        "--strip-components=1",
                        "-C",
                        exportDir.absolutePath,
                    )
                if (untarResult.exitCode != 0) {
                    throw GradleException(
                        "Failed to extract upstream linkpoint-design@$sourceCommit tarball " +
                            "(tar exit ${untarResult.exitCode}: ${untarResult.stderr.trim()}).",
                    )
                }
            }

            val exporterScript = File(exportDir, "scripts/export-android-tokens.mjs")
            if (!exporterScript.isFile) {
                throw GradleException(
                    "upstream linkpoint-design@$sourceCommit is missing scripts/export-android-tokens.mjs.",
                )
            }
            val nodeResult =
                runCommand(
                    exportDir,
                    "node",
                    exporterScript.absolutePath,
                    "--source-commit",
                    sourceCommit,
                )
            if (nodeResult.exitCode != 0) {
                throw GradleException(
                    "Failed to run upstream linkpoint-design@$sourceCommit scripts/export-android-tokens.mjs " +
                        "(exit ${nodeResult.exitCode}: ${nodeResult.stderr.trim()}).",
                )
            }

            val upstreamParsed =
                try {
                    JsonSlurper().parseText(nodeResult.stdout) as? Map<String, Any?>
                } catch (e: Exception) {
                    throw GradleException(
                        "Failed to parse upstream export-android-tokens.mjs output at commit '$sourceCommit': ${e.message}",
                        e,
                    )
                }
                    ?: throw GradleException("Upstream export-android-tokens.mjs output must be a JSON object.")

            val upstreamContentHash = upstreamParsed["contentHash"] as? String
            val localCanonicalPayloadHash = SkinContractsVerifier.computeContentHash(parsed)
            val upstreamCanonicalPayloadHash = SkinContractsVerifier.computeContentHash(upstreamParsed)

            if (declaredContentHash != upstreamContentHash || localCanonicalPayloadHash != upstreamCanonicalPayloadHash) {
                throw GradleException(
                    "canonical-tokens.json upstream provenance mismatch against linkpoint-design@$sourceCommit:\n" +
                        " - declared contentHash: $declaredContentHash (upstream export: $upstreamContentHash)\n" +
                        " - canonical payload SHA-256: $localCanonicalPayloadHash (upstream export: $upstreamCanonicalPayloadHash)\n" +
                        "Do not hand-edit app/src/main/design-tokens/canonical-tokens.json locally. " +
                        "Upstream the change to Kaleaon/linkpoint-design first and run :app:syncDesignContracts.",
                )
            }
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }
}

@DisableCachingByDefault(
    because = "Syncs checked-in design contract snapshots directly from an external linkpoint-design checkout.",
)
abstract class SyncDesignContractsTask : DefaultTask() {
    @get:Input
    @get:Optional
    abstract val designRepoDir: Property<String>

    @get:OutputFile
    abstract val canonicalTokensFile: RegularFileProperty

    @get:OutputFile
    abstract val skinContractsFile: RegularFileProperty

    @get:OutputFile
    abstract val skinContractsV2File: RegularFileProperty

    @get:OutputFile
    abstract val iconRegistryFile: RegularFileProperty

    @get:OutputFile
    abstract val screenCatalogFile: RegularFileProperty

    @get:OutputFile
    abstract val navigationTaxonomyFile: RegularFileProperty

    @get:OutputFile
    abstract val declutterContractsFile: RegularFileProperty

    @TaskAction
    fun sync() {
        val repoPath =
            designRepoDir.orNull?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw GradleException(
                    "Missing linkpoint-design checkout path. Pass -Plinkpoint.designRepoDir=<path-to-linkpoint-design> " +
                        "(or set LINKPOINT_DESIGN_REPO_DIR) when running :app:syncDesignContracts.",
                )
        val sourceCommit =
            DesignContractsSync.syncAll(
                designRepoDir = File(repoPath),
                canonicalTokensFile = canonicalTokensFile.get().asFile,
                skinContractsFile = skinContractsFile.get().asFile,
                skinContractsV2File = skinContractsV2File.get().asFile,
                iconRegistryFile = iconRegistryFile.get().asFile,
                screenCatalogFile = screenCatalogFile.get().asFile,
                navigationTaxonomyFile = navigationTaxonomyFile.get().asFile,
                declutterContractsFile = declutterContractsFile.get().asFile,
            )
        logger.lifecycle("Synced all seven Android design contract snapshots from linkpoint-design@$sourceCommit.")
    }
}

@CacheableTask
abstract class VerifyDesignTokensParityTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val snapshotFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val skinContractsFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val skinContractsV2File: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val iconRegistryFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val screenCatalogFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val navigationTaxonomyFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val declutterContractsFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val layoutPacksFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val layoutPackShardsDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val motionTokensFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val palettesFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val paletteShardsDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val iconsFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val wearTokensFile: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val wearPaletteShardsDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val densityAndBevelTokensFile: RegularFileProperty

    @get:Input
    @get:Optional
    abstract val upstreamDesignRepoDir: Property<String>

    @get:Input
    @get:Optional
    abstract val verifyUpstreamRemote: Property<Boolean>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun verify() {
        val canonicalSnapshot = snapshotFile.get().asFile
        val expected =
            DesignTokenCodegen.render(canonicalSnapshot) { warning ->
                logger.warn(warning)
            }
        val expectedIcons = IconRegistryCodegen.render(iconRegistryFile.get().asFile)
        val shardSpecs =
            listOf(
                Triple(
                    DesignTokenCodegen.LAYOUT_PACK_SHARD_DIR_PREFIX,
                    layoutPackShardsDir.get().asFile,
                    "layout pack",
                ),
                Triple(
                    DesignTokenCodegen.PALETTE_SHARD_DIR_PREFIX,
                    paletteShardsDir.get().asFile,
                    "palette",
                ),
                Triple(
                    DesignTokenCodegen.WEAR_PALETTE_SHARD_DIR_PREFIX,
                    wearPaletteShardsDir.get().asFile,
                    "Wear palette",
                ),
            )
        val pairs =
            buildList {
                add(
                    Triple(
                        "GeneratedCanonicalLayoutPacks.kt",
                        layoutPacksFile.get().asFile,
                        expected.getValue("GeneratedCanonicalLayoutPacks.kt"),
                    ),
                )
                add(
                    Triple(
                        "GeneratedCanonicalMotionTokens.kt",
                        motionTokensFile.get().asFile,
                        expected.getValue("GeneratedCanonicalMotionTokens.kt"),
                    ),
                )
                add(
                    Triple(
                        "GeneratedCanonicalPalettes.kt",
                        palettesFile.get().asFile,
                        expected.getValue("GeneratedCanonicalPalettes.kt"),
                    ),
                )
                add(
                    Triple(
                        "LinkpointIcons.kt",
                        iconsFile.get().asFile,
                        expectedIcons,
                    ),
                )
                add(
                    Triple(
                        "GeneratedWearDesignTokens.kt",
                        wearTokensFile.get().asFile,
                        expected.getValue("GeneratedWearDesignTokens.kt"),
                    ),
                )
                add(
                    Triple(
                        "GeneratedCanonicalDensityAndBevelTokens.kt",
                        densityAndBevelTokensFile.get().asFile,
                        expected.getValue("GeneratedCanonicalDensityAndBevelTokens.kt"),
                    ),
                )
                for ((prefix, shardsDir, _) in shardSpecs) {
                    val expectedShardEntries =
                        expected.entries
                            .filter { it.key.startsWith(prefix) }
                            .sortedBy { it.key }
                    for ((relPath, expectedContent) in expectedShardEntries) {
                        val shardName = relPath.removePrefix(prefix)
                        add(Triple(relPath, File(shardsDir, shardName), expectedContent))
                    }
                }
            }
        val drifted = mutableListOf<String>()
        for ((fileName, actualFile, expectedContent) in pairs) {
            if (!actualFile.isFile) {
                drifted += "$fileName (missing)"
            } else if (actualFile.readText(Charsets.UTF_8) != expectedContent) {
                drifted += "$fileName (content differs from design-tokens snapshot)"
            }
        }
        for ((prefix, shardsDir, label) in shardSpecs) {
            val expectedShardNames =
                expected.keys
                    .filter { it.startsWith(prefix) }
                    .map { it.removePrefix(prefix) }
                    .toSet()
            for (existing in shardsDir.listFiles().orEmpty().sortedBy { it.name }) {
                if (existing.isFile && existing.name.endsWith(".kt") && existing.name !in expectedShardNames) {
                    drifted += "$prefix${existing.name} (stale unexpected $label shard)"
                }
            }
        }
        if (drifted.isNotEmpty()) {
            throw GradleException(
                "Generated design token Kotlin catalogs are out of sync with app/src/main/design-tokens/:\n" +
                    drifted.joinToString("\n") { " - $it" } +
                    "\nRun `./gradlew :app:generateDesignTokens` and commit the updated files.",
            )
        }
        val upstreamDir =
            upstreamDesignRepoDir.orNull
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let(::File)
        val verifyRemote = verifyUpstreamRemote.getOrElse(false)
        DesignContractsSync.verifyCanonicalTokensProvenance(
            canonicalTokensFile = canonicalSnapshot,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        SkinContractsVerifier.verify(
            skinContractsFile = skinContractsFile.get().asFile,
            canonicalTokensFile = canonicalSnapshot,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
            skinContractsV2File = skinContractsV2File.get().asFile,
        )
        SkinContractsV2Verifier.verify(
            skinContractsV2File = skinContractsV2File.get().asFile,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        IconRegistryCodegen.verifyProvenance(
            iconRegistryFile = iconRegistryFile.get().asFile,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        ScreenCatalogVerifier.verify(
            screenCatalogFile = screenCatalogFile.get().asFile,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        NavigationTaxonomyVerifier.verify(
            navigationTaxonomyFile = navigationTaxonomyFile.get().asFile,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        DeclutterContractsVerifier.verify(
            declutterContractsFile = declutterContractsFile.get().asFile,
            upstreamDesignRepoDir = upstreamDir,
            verifyUpstreamRemote = verifyRemote,
        )
        val outFile = reportFile.get().asFile
        val _ = outFile.parentFile?.mkdirs()
        outFile.writeText("OK\n", Charsets.UTF_8)
    }
}
