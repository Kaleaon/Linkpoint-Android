package app.linkpoint.buildlogic

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest

object SkinContractsVerifier {
    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")
    private val requiredTopLevelKeys =
        listOf(
            "\$schema",
            "schemaVersion",
            "sourceCommit",
            "contentHash",
            "sourceContentHash",
            "metadata",
            "shaders",
            "navChrome",
            "chromeEnums",
            "surfaceTreatments",
            "accessibilityGuardrails",
        )
    private val requiredShaders = listOf("REFRACTIVE_GLASS_AGSL", "FRUTIGER_AERO_GLOSS_AGSL")
    private val requiredSurfaceTreatments = setOf("STANDARD", "BEVEL", "GLOSS", "FROSTED", "AQUA_PORCELAIN")
    internal val legacyV1V2SliderTrackStyleExceptions =
        setOf(
            "PSP_XMB",
            "WIN95_CLASSIC",
        )
    private val expectedNavChrome =
        setOf(
            "BOTTOM_DOCK",
            "BOTTOM_EDITORIAL",
            "BOTTOM_TERMINAL",
            "BRUTALIST",
            "COMPACT_DOCK",
            "CYBERPUNK",
            "FRUTIGER_AERO",
            "LCARS_SPLIT_FRAME",
            "LEFT_RAIL",
            "LIQUID_GLASS",
            "M3_EXPRESSIVE",
            "MAC_AQUA",
            "ORBITAL_HUD",
            "PIP_BOY",
            "PSP_XMB",
            "SKEUOMORPH",
            "STARGATE_COMMAND",
            "SWISS_GRID",
            "TOP_PIVOT",
            "WIN95_CLASSIC",
            "WINAMP_CLASSIC",
        )
    private val expectedChromeEnums =
        mapOf(
            "SliderTrackStyle" to
                setOf(
                    "ROUNDED",
                    "SHARP",
                    "HAIRLINE",
                    "TACTILE_GROOVE",
                    "CHAMFERED",
                    "SEGMENTED_BLOCKS",
                    "SEGMENTED_PILLS",
                ),
            "LoginHeaderStyle" to
                setOf(
                    "NONE",
                    "LCARS_ELBOW",
                    "EDITORIAL_RULES",
                    "TERMINAL_BANNER",
                    "ORBITAL_BEACON",
                    "PIP_BOY_CONSOLE",
                    "STARGATE_CHEVRONS",
                    "LIQUID_GLASS_PILL",
                    "M3_EXPRESSIVE_PILL",
                    "WINAMP_DECK",
                    "WIN95_TITLEBAR",
                    "FRUTIGER_AERO_GLOSS",
                    "PSP_XMB_DOT",
                    "MAC_AQUA_TITLEBAR",
                    "SWISS_GRID_RULE",
                    "BRUTALIST_BLOCK",
                    "SKEUOMORPH_BEZEL",
                    "CYBERPUNK_HUD",
                    "DOCK_PILL",
                    "COMPACT_STRIP",
                    "ART_DECO_RULE",
                    "METRO_PIVOT",
                ),
            "PreviewCardChrome" to
                setOf(
                    "STANDARD",
                    "LIQUID_GLASS",
                    "BEVEL_3D",
                    "FRUTIGER_AERO_GLOSS",
                    "SWISS_HAIRLINE",
                    "ART_DECO_STEPPED",
                    "BRUTALIST_FRAME",
                    "SKEUOMORPH_TACTILE",
                    "CYBERPUNK_CHAMFER",
                    "STARGATE_COMMAND",
                    "LCARS_CAP",
                    "MAC_AQUA_PINSTRIPE",
                    "CRT_TERMINAL",
                    "METRO_FLAT",
                    "PSP_XMB_FROSTED",
                ),
            "PresetGroupHeaderIndicator" to
                setOf(
                    "LCARS_PILL_CAP",
                    "TERMINAL_COLONS",
                    "PIP_BOY_BRACKETS",
                    "STARGATE_CHEVRON",
                    "VERTICAL_RULE",
                    "METRO_BAR",
                    "MAC_AQUA_GEL",
                    "FRUTIGER_AERO_GLOSS",
                    "CYBERPUNK_SLASH",
                    "M3_EXPRESSIVE_PILL",
                    "WINAMP_LED_BAR",
                    "WIN95_BEVEL_SQUARE",
                    "ORBITAL_BEACON",
                    "BRUTALIST_BLOCK",
                    "TACTILE_DOT",
                    "SOFT_BADGE_DOT",
                    "ART_DECO_DIAMOND",
                ),
            "ToolPanelLeadingBadge" to
                setOf(
                    "NONE",
                    "ORBITAL_DOT",
                    "STARGATE_CHEVRON",
                    "WINAMP_BAR",
                    "MAC_AQUA_TRAFFIC_LIGHTS",
                    "M3_PILL",
                    "PSP_DOT",
                    "CYBERPUNK_BRACKET",
                    "ART_DECO_DIAMOND",
                ),
            "SurfaceCornerFrame" to
                setOf(
                    "NONE",
                    "PIP_BOY_BRACKETS",
                    "STARGATE_TACTICAL_FRAME",
                    "CYBERPUNK_CORNER_TICKS",
                    "ART_DECO_STEPPED_FRAME",
                ),
            "WorldChatBarChromeStyle" to
                setOf(
                    "FROSTED_GLASS",
                    "FRUTIGER_AERO_GLOSS",
                    "PSP_XMB_FROSTED",
                    "TOP_PIVOT_ACCENT",
                    "BEVEL_3D",
                    "SKEUOMORPH_BEVEL",
                    "PIP_BOY_BRACKETS",
                    "STARGATE_FRAME",
                    "CYBERPUNK_TICKS",
                    "ART_DECO_STEPPED",
                    "STANDARD",
                ),
            "NearbyChatToastChromeStyle" to
                setOf(
                    "BEVEL_3D",
                    "SKEUOMORPH_BEVEL",
                    "FRUTIGER_AERO_GLOSS",
                    "PSP_XMB_FROSTED",
                    "MAC_AQUA_GEL",
                    "PIP_BOY_BRACKETS",
                    "STARGATE_FRAME",
                    "CYBERPUNK_TICKS",
                    "ART_DECO_STEPPED",
                    "STANDARD",
                ),
            "DialogFooterDividerKind" to
                setOf(
                    "NONE",
                    "EDITORIAL",
                    "BRUTALIST",
                    "SWISS_HAIRLINE",
                    "ART_DECO_RULE",
                    "CYBERPUNK_RULE",
                    "STARGATE_RULE",
                ),
            "SectionTitleDividerKind" to
                setOf(
                    "NONE",
                    "SINGLE",
                    "DOUBLE_EDITORIAL",
                    "ART_DECO_RULE",
                    "STARGATE_TACTICAL_RULE",
                ),
            "SectionTitleLeadingIndicator" to
                setOf(
                    "NONE",
                    "LCARS_PILL_CAP",
                    "CIRCLE_DOT",
                    "STARGATE_CHEVRON",
                    "ART_DECO_DIAMOND",
                    "TERMINAL_PROMPT",
                    "WINAMP_LED_DOT",
                    "M3_EXPRESSIVE_PILL",
                    "CYBERPUNK_CHAMFER",
                    "METRO_BAR",
                ),
            "RadarPerimeterStyle" to
                setOf(
                    "PIP_BOY_SCOPE",
                    "STARGATE_CHEVRONS",
                    "LIQUID_GLASS_HALO",
                    "ORBITAL_DUAL_RING",
                    "M3_SUBTLE_FILL",
                    "RETRO_BEVEL_RING",
                    "GLOSS_SPECULAR_RING",
                    "XMB_SILK_RING",
                    "CYBERPUNK_CHAMFER",
                    "TOP_PIVOT_TICKS",
                    "ART_DECO_PERIMETER",
                    "STANDARD",
                ),
            "SoundRadarReticleStyle" to
                setOf(
                    "STARGATE_CHEVRONS",
                    "PIP_BOY_COMPASS",
                    "CYBERPUNK_OCTAGON",
                    "FRUTIGER_AERO_ORB",
                    "ART_DECO_PERIMETER",
                    "CARDINAL_TICKS",
                ),
            "RadarCrosshairStyle" to
                setOf(
                    "STARGATE_RETICLE",
                    "CYBERPUNK",
                    "TOP_PIVOT_PRIMARY",
                    "ART_DECO",
                    "PIP_BOY_DELEGATED",
                    "STANDARD_OUTLINE",
                ),
            "RadarRingStyle" to
                setOf(
                    "STARGATE_TACTICAL",
                    "CYBERPUNK",
                    "ART_DECO",
                    "PIP_BOY",
                    "STANDARD",
                ),
            "ScreenHeaderDividerStyle" to
                setOf(
                    "NONE",
                    "SINGLE",
                    "DOUBLE_EDITORIAL",
                    "ART_DECO_RULE",
                    "STARGATE_TACTICAL_RULE",
                    "PIP_BOY_TELEMETRY_RULE",
                ),
        )
    private const val UPSTREAM_DESIGN_RAW_BASE_URL =
        "https://raw.githubusercontent.com/Kaleaon/linkpoint-design"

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

    private fun canonicalizeNumber(value: Number): String {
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
    private fun canonicalizeJson(value: Any?): String = when (value) {
        null -> "null"

        is Boolean -> value.toString()

        is Number -> canonicalizeNumber(value)

        is String -> escapeJsonString(value)

        is List<*> -> value.joinToString(prefix = "[", postfix = "]", separator = ",") { canonicalizeJson(it) }

        is Map<*, *> -> {
            val map = value as Map<String, Any?>
            map.keys
                .sorted()
                .joinToString(prefix = "{", postfix = "}", separator = ",") { key ->
                    "${escapeJsonString(key)}:${canonicalizeJson(map[key])}"
                }
        }

        else -> throw GradleException("Unsupported JSON value type in skin-contracts.v1.json: ${value::class.java.name}")
    }

    fun computeContentHash(parsed: Map<String, Any?>): String {
        val payload = linkedMapOf<String, Any?>()
        for ((key, value) in parsed) {
            if (key == "sourceCommit" || key == "contentHash" || key == "sourceContentHash") continue
            payload[key] = value
        }
        val canonical = canonicalizeJson(payload)
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .toHexString()
        return "sha256:$digest"
    }

    private fun resolveUpstreamMainRef(upstreamDesignRepoDir: File): String = try {
        val proc =
            ProcessBuilder(
                "git",
                "-C",
                upstreamDesignRepoDir.absolutePath,
                "rev-parse",
                "--verify",
                "--quiet",
                "refs/remotes/origin/main",
            ).redirectErrorStream(true)
                .start()
        proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (proc.waitFor() == 0) "origin/main" else "HEAD"
    } catch (_: Exception) {
        "HEAD"
    }

    @Suppress("UNCHECKED_CAST")
    private fun gitShowUpstreamJson(
        upstreamDesignRepoDir: File,
        gitRef: String,
        repoRelativePath: String,
        errors: MutableList<String>,
    ): Map<String, Any?>? {
        val process =
            try {
                ProcessBuilder(
                    "git",
                    "-C",
                    upstreamDesignRepoDir.absolutePath,
                    "show",
                    "$gitRef:$repoRelativePath",
                ).redirectErrorStream(false)
                    .start()
            } catch (e: Exception) {
                errors += "failed to run git show in upstream linkpoint-design checkout '${upstreamDesignRepoDir.path}': ${e.message}"
                return null
            }
        val stdout = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val stderr = process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            errors +=
                "upstream linkpoint-design ref '$gitRef' does not contain $repoRelativePath " +
                "in '${upstreamDesignRepoDir.path}' (git exit $exitCode: ${stderr.trim()}). " +
                "Update linkpoint-design/$repoRelativePath first and sync sourceCommit."
            return null
        }
        return try {
            JsonSlurper().parseText(stdout) as? Map<String, Any?>
        } catch (e: Exception) {
            errors += "failed to parse upstream $repoRelativePath at ref '$gitRef': ${e.message}"
            null
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun loadUpstreamDesignJson(
        repoRelativePath: String,
        sourceCommit: String,
        upstreamDesignRepoDir: File?,
        verifyUpstreamRemote: Boolean,
        errors: MutableList<String>,
    ): Map<String, Any?>? {
        if (upstreamDesignRepoDir != null) {
            if (!upstreamDesignRepoDir.isDirectory) {
                errors += "upstream linkpoint-design checkout directory does not exist: ${upstreamDesignRepoDir.path}"
                return null
            }
            val targetRef = resolveUpstreamMainRef(upstreamDesignRepoDir)
            val ancestorProcess =
                try {
                    ProcessBuilder(
                        "git",
                        "-C",
                        upstreamDesignRepoDir.absolutePath,
                        "merge-base",
                        "--is-ancestor",
                        sourceCommit,
                        targetRef,
                    ).redirectErrorStream(true)
                        .start()
                } catch (e: Exception) {
                    errors += "failed to verify git ancestry in upstream linkpoint-design checkout '${upstreamDesignRepoDir.path}': ${e.message}"
                    return null
                }
            val ancestorOutput = ancestorProcess.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val ancestorExit = ancestorProcess.waitFor()
            if (ancestorExit != 0) {
                errors +=
                    "upstream linkpoint-design commit '$sourceCommit' is not reachable from $targetRef in " +
                    "'${upstreamDesignRepoDir.path}' (git merge-base --is-ancestor exit $ancestorExit" +
                    "${if (ancestorOutput.isNotBlank()) ": ${ancestorOutput.trim()}" else ""}). " +
                    "Merge the design PR into linkpoint-design main before syncing Android."
                return null
            }
            return gitShowUpstreamJson(
                upstreamDesignRepoDir = upstreamDesignRepoDir,
                gitRef = sourceCommit,
                repoRelativePath = repoRelativePath,
                errors = errors,
            )
        }
        if (verifyUpstreamRemote) {
            val url = "$UPSTREAM_DESIGN_RAW_BASE_URL/$sourceCommit/$repoRelativePath"
            val connection =
                try {
                    URI(url).toURL().openConnection() as HttpURLConnection
                } catch (e: Exception) {
                    errors += "failed to open upstream design URL '$url': ${e.message}"
                    return null
                }
            connection.requestMethod = "GET"
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            val statusCode =
                try {
                    connection.responseCode
                } catch (e: Exception) {
                    errors += "failed to fetch upstream design contract at '$url': ${e.message}"
                    connection.disconnect()
                    return null
                }
            val body =
                try {
                    if (statusCode == HttpURLConnection.HTTP_OK) {
                        connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    } else {
                        errors +=
                            "upstream design contract fetch failed with HTTP $statusCode for '$url'. " +
                            "Update linkpoint-design/$repoRelativePath first and sync sourceCommit."
                        null
                    }
                } finally {
                    connection.disconnect()
                }
            if (body == null) return null
            return try {
                JsonSlurper().parseText(body) as? Map<String, Any?>
            } catch (e: Exception) {
                errors += "failed to parse upstream $repoRelativePath from '$url': ${e.message}"
                null
            }
        }
        return null
    }

    internal fun verifyUpstreamDesignProvenance(
        repoRelativePath: String,
        sourceCommit: String,
        declaredSourceHash: String,
        upstreamDesignRepoDir: File?,
        verifyUpstreamRemote: Boolean,
        requireDesignHead: Boolean,
        errors: MutableList<String>,
    ) {
        val upstreamParsed =
            loadUpstreamDesignJson(
                repoRelativePath = repoRelativePath,
                sourceCommit = sourceCommit,
                upstreamDesignRepoDir = upstreamDesignRepoDir,
                verifyUpstreamRemote = verifyUpstreamRemote,
                errors = errors,
            )
        if (upstreamParsed != null) {
            val upstreamHash = computeContentHash(upstreamParsed)
            if (declaredSourceHash != upstreamHash) {
                errors +=
                    "upstream provenance mismatch: sourceContentHash '$declaredSourceHash' does not match " +
                    "canonical SHA-256 '$upstreamHash' of linkpoint-design@$sourceCommit $repoRelativePath. " +
                    "Update linkpoint-design/$repoRelativePath first and re-sync Android."
            }
            if (requireDesignHead && upstreamDesignRepoDir != null) {
                val targetRef = resolveUpstreamMainRef(upstreamDesignRepoDir)
                val headParsed =
                    gitShowUpstreamJson(
                        upstreamDesignRepoDir = upstreamDesignRepoDir,
                        gitRef = targetRef,
                        repoRelativePath = repoRelativePath,
                        errors = errors,
                    )
                if (headParsed != null) {
                    val headHash = computeContentHash(headParsed)
                    if (declaredSourceHash != headHash) {
                        errors +=
                            "stale upstream contract: sourceContentHash '$declaredSourceHash' (from $sourceCommit) " +
                            "does not match canonical SHA-256 '$headHash' of linkpoint-design@$targetRef $repoRelativePath. " +
                            "Re-sync $repoRelativePath from linkpoint-design $targetRef."
                    }
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun verify(
        skinContractsFile: File,
        canonicalTokensFile: File,
        skinContractsV2File: File? = null,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
        requireDesignHead: Boolean = false,
    ) {
        val errors = mutableListOf<String>()

        if (!skinContractsFile.isFile) {
            throw GradleException(
                "Missing required skin-contracts.v1.json at ${skinContractsFile.path}. " +
                    "Sync docs/skin-contracts.v1.json from linkpoint-design.",
            )
        }

        val parsed =
            try {
                JsonSlurper().parse(skinContractsFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException(
                    "Failed to parse skin-contracts.v1.json at ${skinContractsFile.path}: ${e.message}",
                    e,
                )
            }
                ?: throw GradleException("skin-contracts.v1.json root must be a JSON object.")

        for (key in requiredTopLevelKeys) {
            if (!parsed.containsKey(key)) {
                errors += "missing required top-level key '$key'"
            }
        }

        val schemaVersion = (parsed["schemaVersion"] as? Number)?.toInt()
        if (schemaVersion != 1) {
            errors += "schemaVersion must be 1 (found ${parsed["schemaVersion"]})"
        }

        val sourceCommit = parsed["sourceCommit"] as? String
        if (sourceCommit == null || !gitShaRegex.matches(sourceCommit)) {
            errors += "sourceCommit must be a 40-character lowercase hex Git SHA (found '$sourceCommit')"
        }

        val declaredHash = parsed["contentHash"] as? String
        val declaredSourceHash = parsed["sourceContentHash"] as? String
        val hasAllTopLevelKeys = errors.none { it.startsWith("missing required top-level key") }
        val expectedHash = if (hasAllTopLevelKeys) computeContentHash(parsed) else null

        if (declaredHash == null || !contentHashRegex.matches(declaredHash)) {
            errors += "contentHash must match 'sha256:<64 hex chars>' (found '$declaredHash')"
        } else if (expectedHash != null && declaredHash != expectedHash) {
            errors +=
                "contentHash mismatch: declared '$declaredHash' does not match computed '$expectedHash'. " +
                "Do not hand-edit skin-contracts.v1.json without updating linkpoint-design/docs/skin-contracts.v1.json first " +
                "and re-syncing sourceCommit, contentHash, and sourceContentHash."
        }

        if (declaredSourceHash == null || !contentHashRegex.matches(declaredSourceHash)) {
            errors += "sourceContentHash must match 'sha256:<64 hex chars>' (found '$declaredSourceHash')"
        } else if (expectedHash != null && declaredSourceHash != expectedHash) {
            errors +=
                "sourceContentHash mismatch: declared '$declaredSourceHash' does not match computed payload '$expectedHash'. " +
                "Update linkpoint-design/docs/skin-contracts.v1.json first and re-sync sourceCommit, contentHash, and sourceContentHash."
        }

        if (
            (upstreamDesignRepoDir != null || verifyUpstreamRemote) &&
            sourceCommit != null &&
            gitShaRegex.matches(sourceCommit) &&
            declaredSourceHash != null &&
            contentHashRegex.matches(declaredSourceHash)
        ) {
            verifyUpstreamDesignProvenance(
                repoRelativePath = "docs/skin-contracts.v1.json",
                sourceCommit = sourceCommit,
                declaredSourceHash = declaredSourceHash,
                upstreamDesignRepoDir = upstreamDesignRepoDir,
                verifyUpstreamRemote = verifyUpstreamRemote,
                requireDesignHead = requireDesignHead,
                errors = errors,
            )
        }

        val canonicalParsed =
            try {
                JsonSlurper().parse(canonicalTokensFile) as? Map<String, Any?>
            } catch (_: Exception) {
                null
            }
        val canonicalSourceCommit = canonicalParsed?.get("sourceCommit") as? String
        if (canonicalSourceCommit == null || !gitShaRegex.matches(canonicalSourceCommit)) {
            errors +=
                "canonical-tokens.json sourceCommit must be a 40-character lowercase hex Git SHA (found '$canonicalSourceCommit')"
        }

        val shaders = parsed["shaders"] as? Map<String, Any?>
        if (shaders == null) {
            errors += "'shaders' must be a JSON object"
        } else {
            for (shaderId in requiredShaders) {
                if (!shaders.containsKey(shaderId)) {
                    errors += "shaders missing required entry '$shaderId'"
                }
            }
        }

        val surfaceTreatments = parsed["surfaceTreatments"] as? List<Map<String, Any?>>
        val looksByTreatment = linkedMapOf<String, Set<String>>()
        if (surfaceTreatments == null) {
            errors += "'surfaceTreatments' must be a JSON array"
        } else {
            for (st in surfaceTreatments) {
                val name = st["name"] as? String
                val looks = (st["webCardLooks"] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
                if (name.isNullOrBlank()) {
                    errors += "surfaceTreatments entry missing 'name'"
                } else {
                    if (looks.isEmpty()) {
                        errors += "surfaceTreatments['$name'] must define non-empty webCardLooks"
                    }
                    if (looksByTreatment.put(name, looks) != null) {
                        errors += "duplicate surfaceTreatments entry '$name'"
                    }
                }
            }
            val missingTreatments = requiredSurfaceTreatments - looksByTreatment.keys
            val unexpectedTreatments = looksByTreatment.keys - requiredSurfaceTreatments
            for (req in missingTreatments.sorted()) {
                errors += "surfaceTreatments missing required entry '$req'"
            }
            if (unexpectedTreatments.isNotEmpty()) {
                errors +=
                    "surfaceTreatments contains unlisted entries ${unexpectedTreatments.sorted()}. " +
                    "Update linkpoint-design/docs/skin-contracts.v1.json first."
            }
        }

        val navChrome = parsed["navChrome"] as? List<Map<String, Any?>>
        val v1SliderTrackStyleByNavChrome = linkedMapOf<String, String>()
        if (navChrome == null) {
            errors += "'navChrome' must be a JSON array"
        } else {
            val seenNav = linkedSetOf<String>()
            for (entry in navChrome) {
                val name = entry["name"] as? String
                val treatment = entry["surfaceTreatment"] as? String
                val webCardLook = entry["webCardLook"] as? String
                val sliderTrackStyle = entry["sliderTrackStyle"] as? String
                if (name.isNullOrBlank()) {
                    errors += "navChrome entry missing 'name'"
                    continue
                }
                if (!seenNav.add(name)) {
                    errors += "duplicate navChrome entry '$name'"
                }
                if (!sliderTrackStyle.isNullOrBlank()) {
                    v1SliderTrackStyleByNavChrome[name] = sliderTrackStyle
                }
                val allowed = looksByTreatment[treatment]
                if (treatment == null || allowed == null) {
                    errors += "navChrome '$name' references unknown surfaceTreatment '$treatment'"
                } else if (webCardLook == null || webCardLook !in allowed) {
                    errors += "navChrome '$name' webCardLook '$webCardLook' is not in surfaceTreatments['$treatment'].webCardLooks ($allowed)"
                }
            }
            val missingNav = expectedNavChrome - seenNav
            val unexpectedNav = seenNav - expectedNavChrome
            if (missingNav.isNotEmpty()) {
                errors += "navChrome missing expected entries: ${missingNav.sorted()}"
            }
            if (unexpectedNav.isNotEmpty()) {
                errors +=
                    "navChrome contains unlisted entries: ${unexpectedNav.sorted()}. " +
                    "Update linkpoint-design/docs/skin-contracts.v1.json first."
            }
        }

        val canonicalLayouts = canonicalParsed?.get("layouts") as? List<Map<String, Any?>>
        val canonicalSliderTrackStyleByNavChrome = linkedMapOf<String, String>()
        if (canonicalLayouts != null) {
            for (layout in canonicalLayouts) {
                val navName = layout["navChrome"] as? String
                val trackStyle = layout["sliderTrackStyle"] as? String
                if (!navName.isNullOrBlank() && !trackStyle.isNullOrBlank()) {
                    canonicalSliderTrackStyleByNavChrome[navName] = trackStyle
                }
            }
            for ((navName, v1Style) in v1SliderTrackStyleByNavChrome) {
                val canonicalStyle = canonicalSliderTrackStyleByNavChrome[navName]
                if (canonicalStyle != null && canonicalStyle != v1Style) {
                    errors +=
                        "navChrome '$navName' sliderTrackStyle mismatch between skin-contracts.v1.json ('$v1Style') " +
                        "and canonical-tokens.json ('$canonicalStyle')"
                }
            }
        }

        if (skinContractsV2File != null && navChrome != null) {
            verifyV1ToV2SliderTrackStyleParity(
                v1NavChrome = navChrome,
                skinContractsV2File = skinContractsV2File,
                canonicalSliderTrackStyleByNavChrome = canonicalSliderTrackStyleByNavChrome,
                errors = errors,
            )
        }

        val chromeEnums = parsed["chromeEnums"] as? Map<String, Any?>
        if (chromeEnums == null) {
            errors += "'chromeEnums' must be a JSON object"
        } else {
            val unexpectedEnumGroups = chromeEnums.keys - expectedChromeEnums.keys
            if (unexpectedEnumGroups.isNotEmpty()) {
                errors +=
                    "chromeEnums contains unlisted enum groups: ${unexpectedEnumGroups.sorted()}. " +
                    "Update linkpoint-design/docs/skin-contracts.v1.json first."
            }
            for ((enumName, expectedValues) in expectedChromeEnums) {
                val entries = chromeEnums[enumName] as? List<Map<String, Any?>>
                if (entries == null) {
                    errors += "chromeEnums missing required array '$enumName'"
                } else {
                    val names = linkedSetOf<String>()
                    for (entry in entries) {
                        val name = entry["name"] as? String
                        if (name.isNullOrBlank()) {
                            errors += "chromeEnums.$enumName contains entry without 'name'"
                        } else if (!names.add(name)) {
                            errors += "chromeEnums.$enumName contains duplicate value '$name'"
                        }
                    }
                    val missingValues = expectedValues - names
                    val unexpectedValues = names - expectedValues
                    if (missingValues.isNotEmpty()) {
                        errors += "chromeEnums.$enumName missing expected values: ${missingValues.sorted()}"
                    }
                    if (unexpectedValues.isNotEmpty()) {
                        errors +=
                            "chromeEnums.$enumName contains unlisted values: ${unexpectedValues.sorted()}. " +
                            "Update linkpoint-design/docs/skin-contracts.v1.json first."
                    }
                }
            }
        }

        val a11y = parsed["accessibilityGuardrails"] as? Map<String, Any?>
        if (a11y == null) {
            errors += "'accessibilityGuardrails' must be a JSON object"
        } else {
            val minTouch = (a11y["minTouchTargetDp"] as? Number)?.toDouble() ?: 0.0
            val minChrome = (a11y["minChromeContrastRatio"] as? Number)?.toDouble() ?: 0.0
            val minText = (a11y["minTextContrastRatio"] as? Number)?.toDouble() ?: 0.0
            val semantics = (a11y["requiredSemantics"] as? List<*>)?.filterIsInstance<String>().orEmpty()
            if (minTouch < 48.0) errors += "accessibilityGuardrails.minTouchTargetDp must be >= 48 (found $minTouch)"
            if (minChrome < 3.0) errors += "accessibilityGuardrails.minChromeContrastRatio must be >= 3.0 (found $minChrome)"
            if (minText < 4.5) errors += "accessibilityGuardrails.minTextContrastRatio must be >= 4.5 (found $minText)"
            if (semantics.isEmpty()) errors += "accessibilityGuardrails.requiredSemantics must be non-empty"
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "skin-contracts.v1.json parity verification failed:\n" +
                    errors.joinToString("\n") { " - $it" } +
                    "\nSync docs/skin-contracts.v1.json from linkpoint-design.",
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun verifyV1ToV2SliderTrackStyleParity(
        v1NavChrome: List<Map<String, Any?>>,
        skinContractsV2File: File,
        canonicalSliderTrackStyleByNavChrome: Map<String, String>,
        errors: MutableList<String>,
    ) {
        if (!skinContractsV2File.isFile) {
            errors += "missing required skin-contracts.v2.json at ${skinContractsV2File.path} for v1-to-v2 sliderTrackStyle parity check"
            return
        }
        val parsedV2 =
            try {
                JsonSlurper().parse(skinContractsV2File) as? Map<String, Any?>
            } catch (e: Exception) {
                errors += "failed to parse skin-contracts.v2.json at ${skinContractsV2File.path}: ${e.message}"
                null
            } ?: return
        val v2NavChrome = parsedV2["navChrome"] as? List<Map<String, Any?>>
        if (v2NavChrome == null) {
            errors += "skin-contracts.v2.json 'navChrome' must be a JSON array"
            return
        }
        val v2SliderTrackByNav = linkedMapOf<String, String?>()
        for (v2Entry in v2NavChrome) {
            val v2Name = v2Entry["name"] as? String ?: continue
            val controlProfile = v2Entry["controlProfile"] as? Map<String, Any?>
            v2SliderTrackByNav[v2Name] = controlProfile?.get("sliderTrackStyle") as? String
        }
        for (v1Entry in v1NavChrome) {
            val name = v1Entry["name"] as? String ?: continue
            if (name in legacyV1V2SliderTrackStyleExceptions) continue
            val v1Style = v1Entry["sliderTrackStyle"] as? String
            val v2Style = v2SliderTrackByNav[name]
            val canonicalStyle = canonicalSliderTrackStyleByNavChrome[name]
            if (v1Style.isNullOrBlank()) {
                errors += "navChrome '$name' missing 'sliderTrackStyle' in skin-contracts.v1.json"
            } else if (v2Style.isNullOrBlank()) {
                errors += "navChrome '$name' missing 'controlProfile.sliderTrackStyle' in skin-contracts.v2.json"
            } else if (v1Style != v2Style) {
                errors +=
                    "navChrome '$name' sliderTrackStyle mismatch between skin-contracts.v1.json ('$v1Style') " +
                    "and skin-contracts.v2.json ('$v2Style'). Align both contracts in linkpoint-design and re-sync."
            }
            if (canonicalStyle != null && !v2Style.isNullOrBlank() && canonicalStyle != v2Style) {
                errors +=
                    "navChrome '$name' sliderTrackStyle mismatch between canonical-tokens.json ('$canonicalStyle') " +
                    "and skin-contracts.v2.json controlProfile.sliderTrackStyle ('$v2Style')"
            }
        }
    }
}

@CacheableTask
abstract class TestSkinContractsVerifierTask : DefaultTask() {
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

    @get:Optional
    @get:Input
    abstract val upstreamDesignRepoDir: Property<String>

    @get:Optional
    @get:Input
    abstract val verifyUpstreamRemote: Property<Boolean>

    @get:OutputFile
    abstract val resultFile: RegularFileProperty

    @Suppress("UNCHECKED_CAST")
    @TaskAction
    fun runSelfTests() {
        val canonicalSnapshot = snapshotFile.get().asFile
        val liveSkinContracts = skinContractsFile.get().asFile
        val liveIconRegistry = iconRegistryFile.get().asFile
        val liveScreenCatalog = screenCatalogFile.get().asFile
        val liveNavigationTaxonomy = navigationTaxonomyFile.get().asFile
        val marker = resultFile.get().asFile
        marker.delete()
        val tempRoot = Files.createTempDirectory("skin-contracts-verifier-test-").toFile()

        fun writeJson(
            file: File,
            data: Map<String, Any?>,
        ) {
            file.parentFile?.mkdirs()
            file.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(data)) + "\n", Charsets.UTF_8)
        }

        fun cloneLive(): MutableMap<String, Any?> {
            val raw = liveSkinContracts.readText(Charsets.UTF_8)
            return JsonSlurper().parseText(raw) as MutableMap<String, Any?>
        }

        fun expectFailure(
            caseName: String,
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
            if (failure == null) {
                throw GradleException("Expected SkinContractsVerifier failure for '$caseName', but verification passed.")
            }
            if (expectedSubstring !in failure.message.orEmpty()) {
                throw GradleException(
                    "Expected failure message for '$caseName' to contain '$expectedSubstring', got:\n${failure.message}",
                )
            }
        }

        fun runGit(
            dir: File,
            vararg args: String,
        ): String {
            val proc =
                ProcessBuilder(listOf("git", "-C", dir.absolutePath) + args.toList())
                    .redirectErrorStream(true)
                    .start()
            val output = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val code = proc.waitFor()
            if (code != 0) {
                throw GradleException("git ${args.joinToString(" ")} failed ($code): $output")
            }
            return output.trim()
        }

        try {
            // 1. Live snapshot passes offline verification (including v1-to-v2 sliderTrackStyle parity).
            verifyV1ToV2SliderTrackStyleSelfTests(liveSkinContracts, skinContractsV2File.get().asFile, canonicalSnapshot, tempRoot)

            // 2. Adding an unlisted chrome enum value fails even if hashes are recomputed.
            val unlistedMap = cloneLive()
            val chromeEnums = unlistedMap["chromeEnums"] as MutableMap<String, Any?>
            val headers = (chromeEnums["LoginHeaderStyle"] as List<Map<String, Any?>>).toMutableList()
            headers += mapOf("name" to "UNLISTED_LOCAL_HEADER", "description" to "Local-only header.")
            chromeEnums["LoginHeaderStyle"] = headers
            val recomputedUnlisted = SkinContractsVerifier.computeContentHash(unlistedMap)
            unlistedMap["contentHash"] = recomputedUnlisted
            unlistedMap["sourceContentHash"] = recomputedUnlisted
            val unlistedFile = File(tempRoot, "unlisted-enum.json")
            writeJson(unlistedFile, unlistedMap)
            expectFailure("unlisted chrome enum", "UNLISTED_LOCAL_HEADER") {
                SkinContractsVerifier.verify(unlistedFile, canonicalSnapshot)
            }

            // 3. Editing contentHash without matching sourceContentHash fails provenance check.
            val tamperedMap = cloneLive()
            val meta = tamperedMap["metadata"] as MutableMap<String, Any?>
            meta["version"] = "1.0.1"
            tamperedMap["contentHash"] = SkinContractsVerifier.computeContentHash(tamperedMap)
            val tamperedFile = File(tempRoot, "mismatched-source-hash.json")
            writeJson(tamperedFile, tamperedMap)
            expectFailure("mismatched sourceContentHash", "sourceContentHash mismatch") {
                SkinContractsVerifier.verify(tamperedFile, canonicalSnapshot)
            }

            // 4. Cross-repo git verification passes for matching commit and fails for drifted commit.
            val mockUpstreamRepo = File(tempRoot, "mock-linkpoint-design").apply { mkdirs() }
            runGit(mockUpstreamRepo, "init")
            runGit(mockUpstreamRepo, "config", "user.email", "test@linkpoint.app")
            runGit(mockUpstreamRepo, "config", "user.name", "Linkpoint Test")
            val upstreamPayload =
                cloneLive().apply {
                    remove("sourceCommit")
                    remove("contentHash")
                    remove("sourceContentHash")
                }
            val upstreamContractsFile = File(mockUpstreamRepo, "docs/skin-contracts.v1.json")
            writeJson(upstreamContractsFile, upstreamPayload)
            runGit(mockUpstreamRepo, "add", "docs/skin-contracts.v1.json")
            runGit(mockUpstreamRepo, "commit", "-m", "matching upstream skin contracts")
            val matchingCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val syncedAndroid =
                cloneLive().apply {
                    put("sourceCommit", matchingCommit)
                }
            val syncedAndroidFile = File(tempRoot, "synced-android.json")
            writeJson(syncedAndroidFile, syncedAndroid)
            SkinContractsVerifier.verify(
                skinContractsFile = syncedAndroidFile,
                canonicalTokensFile = canonicalSnapshot,
                upstreamDesignRepoDir = mockUpstreamRepo,
            )

            // Commit a drifted upstream snapshot and verify Android snapshot referencing that commit fails.
            val driftedUpstream =
                cloneLive().apply {
                    remove("sourceCommit")
                    remove("contentHash")
                    remove("sourceContentHash")
                    (get("metadata") as MutableMap<String, Any?>)["version"] = "1.0.9"
                }
            writeJson(upstreamContractsFile, driftedUpstream)
            runGit(mockUpstreamRepo, "add", "docs/skin-contracts.v1.json")
            runGit(mockUpstreamRepo, "commit", "-m", "drifted upstream skin contracts")
            val driftedCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val driftedAndroid =
                cloneLive().apply {
                    put("sourceCommit", driftedCommit)
                }
            val driftedAndroidFile = File(tempRoot, "drifted-android.json")
            writeJson(driftedAndroidFile, driftedAndroid)
            expectFailure("upstream provenance mismatch", "upstream provenance mismatch") {
                SkinContractsVerifier.verify(
                    skinContractsFile = driftedAndroidFile,
                    canonicalTokensFile = canonicalSnapshot,
                    upstreamDesignRepoDir = mockUpstreamRepo,
                )
            }

            // 5. Icon registry live snapshot passes offline provenance verification.
            IconRegistryCodegen.verifyProvenance(liveIconRegistry)

            // 6. Tampering with an icon entry fails offline on contentHash mismatch.
            val tamperedIconsMap =
                JsonSlurper().parseText(liveIconRegistry.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            val iconList = (tamperedIconsMap["icons"] as List<MutableMap<String, Any?>>).toMutableList()
            iconList[0] = iconList[0].toMutableMap().apply { put("description", "Tampered local icon description") }
            tamperedIconsMap["icons"] = iconList
            val tamperedIconsFile = File(tempRoot, "tampered-icon-registry.json")
            writeJson(tamperedIconsFile, tamperedIconsMap)
            expectFailure("tampered icon registry contentHash", "contentHash mismatch") {
                IconRegistryCodegen.verifyProvenance(tamperedIconsFile)
            }

            // 7. Recomputing contentHash without matching sourceContentHash fails provenance check.
            tamperedIconsMap["contentHash"] = SkinContractsVerifier.computeContentHash(tamperedIconsMap)
            val mismatchedIconSourceFile = File(tempRoot, "mismatched-icon-source-hash.json")
            writeJson(mismatchedIconSourceFile, tamperedIconsMap)
            expectFailure("mismatched icon registry sourceContentHash", "sourceContentHash mismatch") {
                IconRegistryCodegen.verifyProvenance(mismatchedIconSourceFile)
            }

            // 8. Cross-repo git verification for icon-registry.v1.json passes for matching commit and fails for drifted commit.
            val liveIconRegistryClone =
                JsonSlurper().parseText(liveIconRegistry.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            val upstreamIconsPayload =
                liveIconRegistryClone.toMutableMap().apply {
                    remove("sourceCommit")
                    remove("contentHash")
                    remove("sourceContentHash")
                }
            val upstreamIconsFile = File(mockUpstreamRepo, "docs/icon-registry.v1.json")
            writeJson(upstreamIconsFile, upstreamIconsPayload)
            runGit(mockUpstreamRepo, "add", "docs/icon-registry.v1.json")
            runGit(mockUpstreamRepo, "commit", "-m", "matching upstream icon registry")
            val matchingIconsCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val syncedIconsAndroid =
                liveIconRegistryClone.toMutableMap().apply {
                    put("sourceCommit", matchingIconsCommit)
                }
            val syncedIconsAndroidFile = File(tempRoot, "synced-icon-registry.json")
            writeJson(syncedIconsAndroidFile, syncedIconsAndroid)
            IconRegistryCodegen.verifyProvenance(
                iconRegistryFile = syncedIconsAndroidFile,
                upstreamDesignRepoDir = mockUpstreamRepo,
            )

            val driftedUpstreamIcons =
                liveIconRegistryClone.toMutableMap().apply {
                    remove("sourceCommit")
                    remove("contentHash")
                    remove("sourceContentHash")
                    (get("metadata") as MutableMap<String, Any?>)["version"] = "1.0.9"
                }
            writeJson(upstreamIconsFile, driftedUpstreamIcons)
            runGit(mockUpstreamRepo, "add", "docs/icon-registry.v1.json")
            runGit(mockUpstreamRepo, "commit", "-m", "drifted upstream icon registry")
            val driftedIconsCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val driftedIconsAndroid =
                liveIconRegistryClone.toMutableMap().apply {
                    put("sourceCommit", driftedIconsCommit)
                }
            val driftedIconsAndroidFile = File(tempRoot, "drifted-icon-registry.json")
            writeJson(driftedIconsAndroidFile, driftedIconsAndroid)
            expectFailure("icon registry upstream provenance mismatch", "upstream provenance mismatch") {
                IconRegistryCodegen.verifyProvenance(
                    iconRegistryFile = driftedIconsAndroidFile,
                    upstreamDesignRepoDir = mockUpstreamRepo,
                )
            }

            // 9. Screen catalog live snapshot passes offline provenance verification.
            ScreenCatalogVerifier.verify(liveScreenCatalog)

            // 10. Hand-editing screen-catalog.json fails offline on contentHash mismatch.
            val tamperedCatalogMap =
                JsonSlurper().parseText(liveScreenCatalog.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            val overlayList = (tamperedCatalogMap["androidOverlays"] as List<MutableMap<String, Any?>>).toMutableList()
            overlayList[0] = overlayList[0].toMutableMap().apply { put("label", "Tampered Local Overlay") }
            tamperedCatalogMap["androidOverlays"] = overlayList
            val tamperedCatalogFile = File(tempRoot, "tampered-screen-catalog.json")
            writeJson(tamperedCatalogFile, tamperedCatalogMap)
            expectFailure("tampered screen catalog contentHash", "contentHash mismatch") {
                ScreenCatalogVerifier.verify(tamperedCatalogFile)
            }

            // 11. Recomputing contentHash without matching sourceContentHash fails provenance check.
            tamperedCatalogMap["contentHash"] = SkinContractsVerifier.computeContentHash(tamperedCatalogMap)
            val mismatchedCatalogSourceFile = File(tempRoot, "mismatched-catalog-source-hash.json")
            writeJson(mismatchedCatalogSourceFile, tamperedCatalogMap)
            expectFailure("mismatched screen catalog sourceContentHash", "sourceContentHash mismatch") {
                ScreenCatalogVerifier.verify(mismatchedCatalogSourceFile)
            }

            // 12. Cross-repo git verification for screen-catalog.json passes for matching commit and fails for drifted commit.
            val liveCatalogClone =
                JsonSlurper().parseText(liveScreenCatalog.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            val upstreamCatalogPayload =
                liveCatalogClone.toMutableMap().apply {
                    remove("sourceCommit")
                    remove("contentHash")
                    remove("sourceContentHash")
                }
            val upstreamCatalogFile = File(mockUpstreamRepo, "docs/screen-catalog.json")
            writeJson(upstreamCatalogFile, upstreamCatalogPayload)
            runGit(mockUpstreamRepo, "add", "docs/screen-catalog.json")
            runGit(mockUpstreamRepo, "commit", "-m", "matching upstream screen catalog")
            val matchingCatalogCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val syncedCatalogAndroid =
                liveCatalogClone.toMutableMap().apply {
                    put("sourceCommit", matchingCatalogCommit)
                }
            val syncedCatalogAndroidFile = File(tempRoot, "synced-screen-catalog.json")
            writeJson(syncedCatalogAndroidFile, syncedCatalogAndroid)
            ScreenCatalogVerifier.verify(
                screenCatalogFile = syncedCatalogAndroidFile,
                upstreamDesignRepoDir = mockUpstreamRepo,
            )

            val driftedUpstreamCatalog =
                liveCatalogClone.toMutableMap().apply {
                    remove("sourceCommit")
                    remove("contentHash")
                    remove("sourceContentHash")
                    val driftedOverlays = (get("androidOverlays") as List<MutableMap<String, Any?>>).toMutableList()
                    driftedOverlays[0] = driftedOverlays[0].toMutableMap().apply { put("label", "Upstream Changed Overlay") }
                    put("androidOverlays", driftedOverlays)
                }
            writeJson(upstreamCatalogFile, driftedUpstreamCatalog)
            runGit(mockUpstreamRepo, "add", "docs/screen-catalog.json")
            runGit(mockUpstreamRepo, "commit", "-m", "drifted upstream screen catalog")
            val driftedCatalogCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val driftedCatalogAndroid =
                liveCatalogClone.toMutableMap().apply {
                    put("sourceCommit", driftedCatalogCommit)
                }
            val driftedCatalogAndroidFile = File(tempRoot, "drifted-screen-catalog.json")
            writeJson(driftedCatalogAndroidFile, driftedCatalogAndroid)
            expectFailure("screen catalog upstream provenance mismatch", "upstream provenance mismatch") {
                ScreenCatalogVerifier.verify(
                    screenCatalogFile = driftedCatalogAndroidFile,
                    upstreamDesignRepoDir = mockUpstreamRepo,
                )
            }

            // 13. Navigation taxonomy live snapshot passes offline and optional upstream provenance verification.
            val configuredUpstreamDir =
                upstreamDesignRepoDir.orNull
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let(::File)
            val configuredVerifyRemote = verifyUpstreamRemote.getOrElse(false)
            NavigationTaxonomyVerifier.verify(
                navigationTaxonomyFile = liveNavigationTaxonomy,
                upstreamDesignRepoDir = configuredUpstreamDir,
                verifyUpstreamRemote = configuredVerifyRemote,
            )

            // 14. Hand-editing navigation-taxonomy.v1.json fails offline on contentHash mismatch.
            val tamperedTaxonomyMap =
                JsonSlurper().parseText(liveNavigationTaxonomy.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            tamperedTaxonomyMap["description"] = "Tampered local navigation taxonomy description"
            val tamperedTaxonomyFile = File(tempRoot, "tampered-navigation-taxonomy.json")
            writeJson(tamperedTaxonomyFile, tamperedTaxonomyMap)
            expectFailure("tampered navigation taxonomy contentHash", "contentHash mismatch") {
                NavigationTaxonomyVerifier.verify(tamperedTaxonomyFile)
            }

            // 15. Recomputing contentHash without matching sourceContentHash fails provenance check.
            tamperedTaxonomyMap["contentHash"] = SkinContractsVerifier.computeContentHash(tamperedTaxonomyMap)
            val mismatchedTaxonomySourceFile = File(tempRoot, "mismatched-taxonomy-source-hash.json")
            writeJson(mismatchedTaxonomySourceFile, tamperedTaxonomyMap)
            expectFailure("mismatched navigation taxonomy sourceContentHash", "sourceContentHash mismatch") {
                NavigationTaxonomyVerifier.verify(mismatchedTaxonomySourceFile)
            }

            // 16. Cross-repo git verification for navigation-taxonomy.v1.json passes for matching commit and fails for drifted commit.
            val liveTaxonomyClone =
                JsonSlurper().parseText(liveNavigationTaxonomy.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            val upstreamTaxonomyPayload =
                liveTaxonomyClone.toMutableMap().apply {
                    remove("sourceCommit")
                    remove("contentHash")
                    remove("sourceContentHash")
                }
            val upstreamTaxonomyFile = File(mockUpstreamRepo, "docs/navigation-taxonomy.v1.json")
            writeJson(upstreamTaxonomyFile, upstreamTaxonomyPayload)
            runGit(mockUpstreamRepo, "add", "docs/navigation-taxonomy.v1.json")
            runGit(mockUpstreamRepo, "commit", "-m", "matching upstream navigation taxonomy")
            val matchingTaxonomyCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val syncedTaxonomyAndroid =
                liveTaxonomyClone.toMutableMap().apply {
                    put("sourceCommit", matchingTaxonomyCommit)
                }
            val syncedTaxonomyAndroidFile = File(tempRoot, "synced-navigation-taxonomy.json")
            writeJson(syncedTaxonomyAndroidFile, syncedTaxonomyAndroid)
            NavigationTaxonomyVerifier.verify(
                navigationTaxonomyFile = syncedTaxonomyAndroidFile,
                upstreamDesignRepoDir = mockUpstreamRepo,
            )

            val driftedUpstreamTaxonomy =
                liveTaxonomyClone.toMutableMap().apply {
                    remove("sourceCommit")
                    remove("contentHash")
                    remove("sourceContentHash")
                    put("description", "Upstream changed navigation taxonomy")
                }
            writeJson(upstreamTaxonomyFile, driftedUpstreamTaxonomy)
            runGit(mockUpstreamRepo, "add", "docs/navigation-taxonomy.v1.json")
            runGit(mockUpstreamRepo, "commit", "-m", "drifted upstream navigation taxonomy")
            val driftedTaxonomyCommit = runGit(mockUpstreamRepo, "rev-parse", "HEAD")

            val driftedTaxonomyAndroid =
                liveTaxonomyClone.toMutableMap().apply {
                    put("sourceCommit", driftedTaxonomyCommit)
                }
            val driftedTaxonomyAndroidFile = File(tempRoot, "drifted-navigation-taxonomy.json")
            writeJson(driftedTaxonomyAndroidFile, driftedTaxonomyAndroid)
            expectFailure("navigation taxonomy upstream provenance mismatch", "upstream provenance mismatch") {
                NavigationTaxonomyVerifier.verify(
                    navigationTaxonomyFile = driftedTaxonomyAndroidFile,
                    upstreamDesignRepoDir = mockUpstreamRepo,
                )
            }

            // 17. ScreenCatalogVerifier supports optional extendedScreens and rejects overlaps or non-.kt androidSource.
            val catalogWithExtended =
                JsonSlurper().parseText(liveScreenCatalog.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            catalogWithExtended["extendedScreens"] =
                listOf(
                    mapOf(
                        "id" to "SAMPLE_EXTENDED_SCREEN",
                        "label" to "Sample Extended Screen",
                        "androidSource" to "SampleExtendedScreen.kt",
                    ),
                )
            val validExtendedHash = SkinContractsVerifier.computeContentHash(catalogWithExtended)
            catalogWithExtended["contentHash"] = validExtendedHash
            catalogWithExtended["sourceContentHash"] = validExtendedHash
            val validExtendedFile = File(tempRoot, "valid-extended-screen-catalog.json")
            writeJson(validExtendedFile, catalogWithExtended)
            ScreenCatalogVerifier.verify(validExtendedFile)

            val overlappingExtended =
                JsonSlurper().parseText(liveScreenCatalog.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            val firstScreenId = ((overlappingExtended["screens"] as List<Map<String, Any?>>).first()["id"] as String)
            overlappingExtended["extendedScreens"] =
                listOf(
                    mapOf(
                        "id" to firstScreenId,
                        "label" to "Overlapping Screen",
                        "androidSource" to "Overlap.kt",
                    ),
                )
            val overlapHash = SkinContractsVerifier.computeContentHash(overlappingExtended)
            overlappingExtended["contentHash"] = overlapHash
            overlappingExtended["sourceContentHash"] = overlapHash
            val overlapFile = File(tempRoot, "overlap-extended-screen-catalog.json")
            writeJson(overlapFile, overlappingExtended)
            expectFailure("extendedScreens overlapping with screens", "overlaps with screens") {
                ScreenCatalogVerifier.verify(overlapFile)
            }

            // 18. DesignContractsSync rejects dirty working trees and commits not reachable from origin/main.
            val syncMockRepo = File(tempRoot, "mock-sync-linkpoint-design").apply { mkdirs() }
            runGit(syncMockRepo, "init")
            runGit(syncMockRepo, "config", "user.email", "test@linkpoint.app")
            runGit(syncMockRepo, "config", "user.name", "Linkpoint Test")
            val trackedFile = File(syncMockRepo, "README.md")
            trackedFile.writeText("# mock linkpoint-design\n", Charsets.UTF_8)
            runGit(syncMockRepo, "add", "README.md")
            runGit(syncMockRepo, "commit", "-m", "initial main commit")
            val mergedCommit = runGit(syncMockRepo, "rev-parse", "HEAD")
            runGit(syncMockRepo, "update-ref", "refs/remotes/origin/main", mergedCommit)

            // Clean commit reachable from origin/main passes checkout validation.
            val validatedCommit = DesignContractsSync.validateUpstreamCheckout(syncMockRepo)
            if (validatedCommit != mergedCommit) {
                throw GradleException("Expected validated commit '$mergedCommit', got '$validatedCommit'")
            }

            // Dirty working tree fails validation.
            trackedFile.writeText("# dirty edit\n", Charsets.UTF_8)
            expectFailure("dirty linkpoint-design checkout", "dirty linkpoint-design checkout") {
                DesignContractsSync.validateUpstreamCheckout(syncMockRepo)
            }

            // Unmerged local commit not reachable from origin/main fails validation.
            runGit(syncMockRepo, "add", "README.md")
            runGit(syncMockRepo, "commit", "-m", "unmerged local commit")
            expectFailure("unmerged linkpoint-design commit", "not reachable from origin/main") {
                DesignContractsSync.validateUpstreamCheckout(syncMockRepo)
            }

            // 19. Freshness mode tolerates unrelated upstream commits and rejects stale contracts at HEAD.
            val freshRepo = File(tempRoot, "fresh-linkpoint-design").apply { mkdirs() }
            runGit(freshRepo, "init")
            runGit(freshRepo, "config", "user.email", "test@linkpoint.app")
            runGit(freshRepo, "config", "user.name", "Linkpoint Test")
            val freshSkinLive = cloneLive()
            val freshIconLive =
                JsonSlurper().parseText(liveIconRegistry.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            val freshCatalogLive =
                JsonSlurper().parseText(liveScreenCatalog.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            val freshTaxonomyLive =
                JsonSlurper().parseText(liveNavigationTaxonomy.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
            fun stripProvenance(src: Map<String, Any?>): Map<String, Any?> = src.toMutableMap().apply {
                remove("sourceCommit")
                remove("contentHash")
                remove("sourceContentHash")
            }
            writeJson(File(freshRepo, "docs/skin-contracts.v1.json"), stripProvenance(freshSkinLive))
            writeJson(File(freshRepo, "docs/icon-registry.v1.json"), stripProvenance(freshIconLive))
            writeJson(File(freshRepo, "docs/screen-catalog.json"), stripProvenance(freshCatalogLive))
            writeJson(File(freshRepo, "docs/navigation-taxonomy.v1.json"), stripProvenance(freshTaxonomyLive))
            runGit(freshRepo, "add", "docs/")
            runGit(freshRepo, "commit", "-m", "base contracts on main")
            val baseMainCommit = runGit(freshRepo, "rev-parse", "HEAD")

            // Add an unrelated commit (e.g. README edit) so HEAD moves ahead without changing contracts.
            File(freshRepo, "README.md").writeText("# Linkpoint Design\n", Charsets.UTF_8)
            runGit(freshRepo, "add", "README.md")
            runGit(freshRepo, "commit", "-m", "unrelated README update")
            val mainHeadCommit = runGit(freshRepo, "rev-parse", "HEAD")
            runGit(freshRepo, "update-ref", "refs/remotes/origin/main", mainHeadCommit)

            val baseSkinFile =
                File(tempRoot, "base-skin-contracts.json").also { file ->
                    writeJson(file, freshSkinLive.toMutableMap().apply { put("sourceCommit", baseMainCommit) })
                }
            val baseIconFile =
                File(tempRoot, "base-icon-registry.json").also { file ->
                    writeJson(file, freshIconLive.toMutableMap().apply { put("sourceCommit", baseMainCommit) })
                }
            val baseCatalogFile =
                File(tempRoot, "base-screen-catalog.json").also { file ->
                    writeJson(file, freshCatalogLive.toMutableMap().apply { put("sourceCommit", baseMainCommit) })
                }
            val baseTaxonomyFile =
                File(tempRoot, "base-navigation-taxonomy.json").also { file ->
                    writeJson(file, freshTaxonomyLive.toMutableMap().apply { put("sourceCommit", baseMainCommit) })
                }

            // Unrelated commit at origin/main must still pass with requireDesignHead = true.
            SkinContractsVerifier.verify(
                skinContractsFile = baseSkinFile,
                canonicalTokensFile = canonicalSnapshot,
                upstreamDesignRepoDir = freshRepo,
                requireDesignHead = true,
            )
            IconRegistryCodegen.verifyProvenance(
                iconRegistryFile = baseIconFile,
                upstreamDesignRepoDir = freshRepo,
                requireDesignHead = true,
            )
            ScreenCatalogVerifier.verify(
                screenCatalogFile = baseCatalogFile,
                upstreamDesignRepoDir = freshRepo,
                requireDesignHead = true,
            )
            NavigationTaxonomyVerifier.verify(
                navigationTaxonomyFile = baseTaxonomyFile,
                upstreamDesignRepoDir = freshRepo,
                requireDesignHead = true,
            )

            // 20. An unmerged side-branch commit fails ancestry verification against origin/main even when checked out as HEAD.
            runGit(freshRepo, "checkout", "-b", "feature/unmerged-skin")
            val unmergedSkinPayload =
                cloneLive().apply {
                    remove("sourceCommit")
                    remove("contentHash")
                    remove("sourceContentHash")
                    (get("metadata") as MutableMap<String, Any?>)["version"] = "1.0.77"
                }
            writeJson(File(freshRepo, "docs/skin-contracts.v1.json"), unmergedSkinPayload)
            runGit(freshRepo, "add", "docs/skin-contracts.v1.json")
            runGit(freshRepo, "commit", "-m", "unmerged branch skin change")
            val unmergedBranchCommit = runGit(freshRepo, "rev-parse", "HEAD")

            val unmergedSkinHash = SkinContractsVerifier.computeContentHash(unmergedSkinPayload)
            val unmergedAndroidSkinFile =
                File(tempRoot, "unmerged-skin-contracts.json").also { file ->
                    writeJson(
                        file,
                        unmergedSkinPayload.toMutableMap().apply {
                            put("sourceCommit", unmergedBranchCommit)
                            put("contentHash", unmergedSkinHash)
                            put("sourceContentHash", unmergedSkinHash)
                        },
                    )
                }
            expectFailure("unmerged branch commit rejected against origin/main", "not reachable from origin/main") {
                SkinContractsVerifier.verify(
                    skinContractsFile = unmergedAndroidSkinFile,
                    canonicalTokensFile = canonicalSnapshot,
                    upstreamDesignRepoDir = freshRepo,
                    requireDesignHead = true,
                )
            }

            // 21. Merging upstream contract changes into origin/main causes stale ancestor snapshots to fail under requireDesignHead = true.
            runGit(freshRepo, "checkout", mainHeadCommit)
            writeJson(File(freshRepo, "docs/skin-contracts.v1.json"), driftedUpstream)
            writeJson(File(freshRepo, "docs/icon-registry.v1.json"), driftedUpstreamIcons)
            writeJson(File(freshRepo, "docs/screen-catalog.json"), driftedUpstreamCatalog)
            writeJson(File(freshRepo, "docs/navigation-taxonomy.v1.json"), driftedUpstreamTaxonomy)
            runGit(freshRepo, "add", "docs/")
            runGit(freshRepo, "commit", "-m", "advance all contracts on main")
            val advancedMainCommit = runGit(freshRepo, "rev-parse", "HEAD")
            runGit(freshRepo, "update-ref", "refs/remotes/origin/main", advancedMainCommit)

            // Without requireDesignHead, historical ancestor still passes.
            SkinContractsVerifier.verify(
                skinContractsFile = baseSkinFile,
                canonicalTokensFile = canonicalSnapshot,
                upstreamDesignRepoDir = freshRepo,
                requireDesignHead = false,
            )

            // With requireDesignHead = true, all 4 stale contracts fail with an actionable staleness message.
            expectFailure("stale skin-contracts rejected at origin/main", "stale upstream contract") {
                SkinContractsVerifier.verify(
                    skinContractsFile = baseSkinFile,
                    canonicalTokensFile = canonicalSnapshot,
                    upstreamDesignRepoDir = freshRepo,
                    requireDesignHead = true,
                )
            }
            expectFailure("stale icon-registry rejected at origin/main", "stale upstream contract") {
                IconRegistryCodegen.verifyProvenance(
                    iconRegistryFile = baseIconFile,
                    upstreamDesignRepoDir = freshRepo,
                    requireDesignHead = true,
                )
            }
            expectFailure("stale screen-catalog rejected at origin/main", "stale upstream contract") {
                ScreenCatalogVerifier.verify(
                    screenCatalogFile = baseCatalogFile,
                    upstreamDesignRepoDir = freshRepo,
                    requireDesignHead = true,
                )
            }
            expectFailure("stale navigation-taxonomy rejected at origin/main", "stale upstream contract") {
                NavigationTaxonomyVerifier.verify(
                    navigationTaxonomyFile = baseTaxonomyFile,
                    upstreamDesignRepoDir = freshRepo,
                    requireDesignHead = true,
                )
            }

            marker.parentFile?.mkdirs()
            marker.writeText("PASSED\n", Charsets.UTF_8)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun verifyV1ToV2SliderTrackStyleSelfTests(
        liveSkinContracts: File,
        liveSkinContractsV2: File,
        canonicalSnapshot: File,
        tempRoot: File,
    ) {
        SkinContractsVerifier.verify(
            skinContractsFile = liveSkinContracts,
            canonicalTokensFile = canonicalSnapshot,
            skinContractsV2File = liveSkinContractsV2,
        )

        val driftedWinampSliderMap =
            JsonSlurper().parseText(liveSkinContracts.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
        val driftedWinampNav =
            (driftedWinampSliderMap["navChrome"] as List<Map<String, Any?>>).map { entry ->
                if (entry["name"] == "WINAMP_CLASSIC") {
                    entry.toMutableMap().apply { put("sliderTrackStyle", "TACTILE_GROOVE") }
                } else {
                    entry
                }
            }
        driftedWinampSliderMap["navChrome"] = driftedWinampNav
        val driftedWinampHash = SkinContractsVerifier.computeContentHash(driftedWinampSliderMap)
        driftedWinampSliderMap["contentHash"] = driftedWinampHash
        driftedWinampSliderMap["sourceContentHash"] = driftedWinampHash
        val driftedWinampFile = File(tempRoot, "drifted-winamp-slider-v1.json")
        driftedWinampFile.parentFile?.mkdirs()
        driftedWinampFile.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(driftedWinampSliderMap)) + "\n", Charsets.UTF_8)
        val failure =
            try {
                SkinContractsVerifier.verify(
                    skinContractsFile = driftedWinampFile,
                    canonicalTokensFile = canonicalSnapshot,
                    skinContractsV2File = liveSkinContractsV2,
                )
                null
            } catch (e: GradleException) {
                e
            }
        if (failure == null || "WINAMP_CLASSIC" !in failure.message.orEmpty()) {
            throw GradleException(
                "Expected WINAMP_CLASSIC v1-to-v2 sliderTrackStyle mismatch failure, got: ${failure?.message}",
            )
        }

        val driftedMacAquaSliderMap =
            JsonSlurper().parseText(liveSkinContracts.readText(Charsets.UTF_8)) as MutableMap<String, Any?>
        val driftedMacAquaNav =
            (driftedMacAquaSliderMap["navChrome"] as List<Map<String, Any?>>).map { entry ->
                if (entry["name"] == "MAC_AQUA") {
                    entry.toMutableMap().apply { put("sliderTrackStyle", "TACTILE_GROOVE") }
                } else {
                    entry
                }
            }
        driftedMacAquaSliderMap["navChrome"] = driftedMacAquaNav
        val driftedMacAquaHash = SkinContractsVerifier.computeContentHash(driftedMacAquaSliderMap)
        driftedMacAquaSliderMap["contentHash"] = driftedMacAquaHash
        driftedMacAquaSliderMap["sourceContentHash"] = driftedMacAquaHash
        val driftedMacAquaFile = File(tempRoot, "drifted-mac-aqua-slider-v1.json")
        driftedMacAquaFile.parentFile?.mkdirs()
        driftedMacAquaFile.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(driftedMacAquaSliderMap)) + "\n", Charsets.UTF_8)
        val macAquaFailure =
            try {
                SkinContractsVerifier.verify(
                    skinContractsFile = driftedMacAquaFile,
                    canonicalTokensFile = canonicalSnapshot,
                    skinContractsV2File = liveSkinContractsV2,
                )
                null
            } catch (e: GradleException) {
                e
            }
        if (macAquaFailure == null || "MAC_AQUA" !in macAquaFailure.message.orEmpty()) {
            throw GradleException(
                "Expected MAC_AQUA v1-to-v2 sliderTrackStyle mismatch failure, got: ${macAquaFailure?.message}",
            )
        }
    }
}
