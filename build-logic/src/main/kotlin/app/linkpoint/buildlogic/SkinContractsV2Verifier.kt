package app.linkpoint.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import java.io.File

object SkinContractsV2Verifier {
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
            "chamferGeometry",
            "controlBorderFloorPolicy",
            "searchInputPreset",
            "accessibilityGuardrails",
            "inlineStatusBanner",
            "tactileBevelSurfaces",
            "themeContrastPolicies",
            "controlSemantics",
            "adaptiveLayouts",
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
    private val controlEnumKeys =
        listOf(
            "SwitchControlStyle",
            "CheckboxControlStyle",
            "RadioControlStyle",
            "SliderThumbStyle",
            "SliderTrackStyle",
            "SkinProgressStyle",
        )
    private val controlProfileFieldToEnum =
        mapOf(
            "switchStyle" to "SwitchControlStyle",
            "checkboxStyle" to "CheckboxControlStyle",
            "radioStyle" to "RadioControlStyle",
            "sliderThumbStyle" to "SliderThumbStyle",
            "sliderTrackStyle" to "SliderTrackStyle",
            "progressStyle" to "SkinProgressStyle",
        )
    private val expectedChamferModes = setOf("NONE", "SYMMETRIC_FOUR_CORNER", "ASYMMETRIC_TWO_CORNER")
    private const val EXPECTED_CONTROL_VARIANT_TOTAL = 97

    @Suppress("UNCHECKED_CAST")
    fun verify(
        skinContractsV2File: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
        requireDesignHead: Boolean = false,
    ) {
        val errors = mutableListOf<String>()

        if (!skinContractsV2File.isFile) {
            throw GradleException(
                "Missing required skin-contracts.v2.json at ${skinContractsV2File.path}. " +
                    "Sync docs/skin-contracts.v2.json from linkpoint-design.",
            )
        }

        val parsed =
            try {
                JsonSlurper().parse(skinContractsV2File) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException(
                    "Failed to parse skin-contracts.v2.json at ${skinContractsV2File.path}: ${e.message}",
                    e,
                )
            }
                ?: throw GradleException("skin-contracts.v2.json root must be a JSON object.")

        for (key in requiredTopLevelKeys) {
            if (!parsed.containsKey(key)) {
                errors += "missing required top-level key '$key'"
            }
        }

        val schemaVersion = (parsed["schemaVersion"] as? Number)?.toInt()
        if (schemaVersion != 2) {
            errors += "schemaVersion must be 2 (found ${parsed["schemaVersion"]})"
        }

        val sourceCommit = parsed["sourceCommit"] as? String
        if (sourceCommit == null || !gitShaRegex.matches(sourceCommit)) {
            errors += "sourceCommit must be a 40-character lowercase hex Git SHA (found '$sourceCommit')"
        }

        val declaredHash = parsed["contentHash"] as? String
        val declaredSourceHash = parsed["sourceContentHash"] as? String
        val hasAllTopLevelKeys = errors.none { it.startsWith("missing required top-level key") }
        val expectedHash = if (hasAllTopLevelKeys) SkinContractsVerifier.computeContentHash(parsed) else null

        if (declaredHash == null || !contentHashRegex.matches(declaredHash)) {
            errors += "contentHash must match 'sha256:<64 hex chars>' (found '$declaredHash')"
        } else if (expectedHash != null && declaredHash != expectedHash) {
            errors +=
                "contentHash mismatch: declared '$declaredHash' does not match computed '$expectedHash'. " +
                "Do not hand-edit skin-contracts.v2.json without updating " +
                "linkpoint-design/docs/skin-contracts.v2.json first " +
                "and re-syncing sourceCommit, contentHash, and sourceContentHash."
        }

        if (declaredSourceHash == null || !contentHashRegex.matches(declaredSourceHash)) {
            errors += "sourceContentHash must match 'sha256:<64 hex chars>' (found '$declaredSourceHash')"
        } else if (expectedHash != null && declaredSourceHash != expectedHash) {
            errors +=
                "sourceContentHash mismatch: declared '$declaredSourceHash' does not match computed payload '$expectedHash'. " +
                "Update linkpoint-design/docs/skin-contracts.v2.json first " +
                "and re-sync sourceCommit, contentHash, and sourceContentHash."
        }

        if (
            (upstreamDesignRepoDir != null || verifyUpstreamRemote) &&
            sourceCommit != null &&
            gitShaRegex.matches(sourceCommit) &&
            declaredSourceHash != null &&
            contentHashRegex.matches(declaredSourceHash)
        ) {
            SkinContractsVerifier.verifyUpstreamDesignProvenance(
                repoRelativePath = "docs/skin-contracts.v2.json",
                sourceCommit = sourceCommit,
                declaredSourceHash = declaredSourceHash,
                upstreamDesignRepoDir = upstreamDesignRepoDir,
                verifyUpstreamRemote = verifyUpstreamRemote,
                requireDesignHead = requireDesignHead,
                errors = errors,
            )
        }

        val chromeEnums = parsed["chromeEnums"] as? Map<String, Any?>
        val enumSets = linkedMapOf<String, Set<String>>()
        if (chromeEnums == null) {
            errors += "'chromeEnums' must be a JSON object"
        } else {
            val chamferValues =
                (chromeEnums["ChamferMode"] as? List<*>)
                    ?.mapNotNull { entry ->
                        when (entry) {
                            is String -> entry
                            is Map<*, *> -> entry["name"] as? String
                            else -> null
                        }
                    }?.toSet()
            if (chamferValues != expectedChamferModes) {
                errors += "chromeEnums.ChamferMode must be $expectedChamferModes (found $chamferValues)"
            }
            var totalControlVariants = 0
            for (enumKey in controlEnumKeys) {
                val rawList = chromeEnums[enumKey] as? List<*>
                if (rawList == null || rawList.isEmpty()) {
                    errors += "chromeEnums.$enumKey must be a non-empty JSON array"
                } else {
                    val values = linkedSetOf<String>()
                    for (item in rawList) {
                        val str =
                            when (item) {
                                is String -> item
                                is Map<*, *> -> item["name"] as? String
                                else -> null
                            }
                        if (str.isNullOrBlank()) {
                            errors += "chromeEnums.$enumKey contains blank or invalid entry '$item'"
                        } else if (!values.add(str)) {
                            errors += "chromeEnums.$enumKey contains duplicate entry '$str'"
                        }
                    }
                    enumSets[enumKey] = values
                    totalControlVariants += values.size
                }
            }
            val progressStyles = enumSets["SkinProgressStyle"].orEmpty()
            if ("STARGATE_CHEVRONS" !in progressStyles) {
                errors += "chromeEnums.SkinProgressStyle must include 'STARGATE_CHEVRONS'"
            }
            if (enumSets.size == controlEnumKeys.size && totalControlVariants != EXPECTED_CONTROL_VARIANT_TOTAL) {
                errors +=
                    "chromeEnums interactive control variant count must be $EXPECTED_CONTROL_VARIANT_TOTAL " +
                    "(found $totalControlVariants)"
            }
        }

        val navChromeList = parsed["navChrome"] as? List<*>
        if (navChromeList == null || navChromeList.isEmpty()) {
            errors += "'navChrome' must be a non-empty JSON array"
        } else {
            val seenNavChrome = linkedSetOf<String>()
            for (entry in navChromeList) {
                val item = entry as? Map<String, Any?>
                if (item == null) {
                    errors += "navChrome entry must be a JSON object (found '$entry')"
                    continue
                }
                val name = item["name"] as? String
                if (name.isNullOrBlank()) {
                    errors += "navChrome entry missing non-blank 'name'"
                    continue
                }
                if (!seenNavChrome.add(name)) {
                    errors += "duplicate navChrome entry '$name'"
                }
                val chamferMode = item["chamferMode"] as? String
                if (chamferMode == null || chamferMode !in expectedChamferModes) {
                    errors += "navChrome '$name' declares invalid chamferMode '$chamferMode'"
                }
                val profile = item["controlProfile"] as? Map<String, Any?>
                if (profile == null) {
                    errors += "navChrome '$name' missing 'controlProfile' object"
                } else {
                    for ((field, enumKey) in controlProfileFieldToEnum) {
                        val value = profile[field] as? String
                        val allowed = enumSets[enumKey]
                        if (value.isNullOrBlank()) {
                            errors += "navChrome '$name' controlProfile missing '$field'"
                        } else if (allowed != null && value !in allowed) {
                            errors += "navChrome '$name' controlProfile.$field='$value' not in chromeEnums.$enumKey"
                        }
                    }
                    if (name == "STARGATE_COMMAND" && profile["progressStyle"] != "STARGATE_CHEVRONS") {
                        errors +=
                            "navChrome 'STARGATE_COMMAND' controlProfile.progressStyle must be 'STARGATE_CHEVRONS' " +
                            "(found '${profile["progressStyle"]}')"
                    }
                }
            }
            val missingNav = expectedNavChrome - seenNavChrome
            if (missingNav.isNotEmpty()) {
                errors += "navChrome missing required values: ${missingNav.sorted().joinToString(", ")}"
            }
        }

        for (section in listOf(
            "inlineStatusBanner",
            "tactileBevelSurfaces",
            "themeContrastPolicies",
            "controlSemantics",
            "adaptiveLayouts",
            "accessibilityGuardrails",
        )) {
            val map = parsed[section] as? Map<*, *>
            if (map == null || map.isEmpty()) {
                errors += "'$section' must be a non-empty JSON object"
            }
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "skin-contracts.v2.json provenance verification failed:\n" +
                    errors.joinToString("\n") { " - $it" } +
                    "\nSync docs/skin-contracts.v2.json from linkpoint-design.",
            )
        }
    }
}
