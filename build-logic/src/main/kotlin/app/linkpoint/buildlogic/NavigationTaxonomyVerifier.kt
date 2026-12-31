package app.linkpoint.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import java.io.File

object NavigationTaxonomyVerifier {
    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")
    private val requiredTopLevelKeys =
        listOf(
            "schemaVersion",
            "id",
            "description",
            "sourceCommit",
            "contentHash",
            "sourceContentHash",
            "wideRailIds",
            "compactTabIds",
            "compactPivotSections",
            "moreCategories",
            "moreHubDestinations",
        )
    private val allowedPlatforms = setOf("android", "apple", "web", "desktop", "design")
    private val requiredRecoveryDestinations = setOf("3D View", "More")

    @Suppress("UNCHECKED_CAST")
    fun verify(
        navigationTaxonomyFile: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
    ) {
        val errors = mutableListOf<String>()

        if (!navigationTaxonomyFile.isFile) {
            throw GradleException(
                "Missing required navigation-taxonomy.v1.json at ${navigationTaxonomyFile.path}. " +
                    "Sync docs/navigation-taxonomy.v1.json from linkpoint-design.",
            )
        }

        val parsed =
            try {
                JsonSlurper().parse(navigationTaxonomyFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException(
                    "Failed to parse navigation-taxonomy.v1.json at ${navigationTaxonomyFile.path}: ${e.message}",
                    e,
                )
            }
                ?: throw GradleException("navigation-taxonomy.v1.json root must be a JSON object.")

        for (key in requiredTopLevelKeys) {
            if (!parsed.containsKey(key)) {
                errors += "missing required top-level key '$key'"
            }
        }

        val schemaVersion = (parsed["schemaVersion"] as? Number)?.toInt()
        if (schemaVersion != 1) {
            errors += "schemaVersion must be 1 (found ${parsed["schemaVersion"]})"
        }

        val contractId = parsed["id"] as? String
        if (contractId != "linkpoint-navigation-taxonomy-v1") {
            errors += "id must be 'linkpoint-navigation-taxonomy-v1' (found '$contractId')"
        }

        val description = parsed["description"] as? String
        if (description.isNullOrBlank()) {
            errors += "description must be a non-blank string"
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
                "Do not hand-edit navigation-taxonomy.v1.json without updating " +
                "linkpoint-design/docs/navigation-taxonomy.v1.json first " +
                "and re-syncing sourceCommit, contentHash, and sourceContentHash."
        }

        if (declaredSourceHash == null || !contentHashRegex.matches(declaredSourceHash)) {
            errors += "sourceContentHash must match 'sha256:<64 hex chars>' (found '$declaredSourceHash')"
        } else if (expectedHash != null && declaredSourceHash != expectedHash) {
            errors +=
                "sourceContentHash mismatch: declared '$declaredSourceHash' does not match computed payload '$expectedHash'. " +
                "Update linkpoint-design/docs/navigation-taxonomy.v1.json first " +
                "and re-sync sourceCommit, contentHash, and sourceContentHash."
        }

        if (
            (upstreamDesignRepoDir != null || verifyUpstreamRemote) &&
            sourceCommit != null &&
            gitShaRegex.matches(sourceCommit) &&
            declaredSourceHash != null &&
            contentHashRegex.matches(declaredSourceHash)
        ) {
            val upstreamParsed =
                SkinContractsVerifier.loadUpstreamDesignJson(
                    repoRelativePath = "docs/navigation-taxonomy.v1.json",
                    sourceCommit = sourceCommit,
                    upstreamDesignRepoDir = upstreamDesignRepoDir,
                    verifyUpstreamRemote = verifyUpstreamRemote,
                    errors = errors,
                )
            if (upstreamParsed != null) {
                val upstreamHash = SkinContractsVerifier.computeContentHash(upstreamParsed)
                if (declaredSourceHash != upstreamHash) {
                    errors +=
                        "upstream provenance mismatch: sourceContentHash '$declaredSourceHash' does not match " +
                        "canonical SHA-256 '$upstreamHash' of linkpoint-design@$sourceCommit " +
                        "docs/navigation-taxonomy.v1.json. " +
                        "Update linkpoint-design/docs/navigation-taxonomy.v1.json first and re-sync Android."
                }
            }
        }

        val wideRailIds = parsed["wideRailIds"] as? List<*>
        val seenWideRail = linkedSetOf<String>()
        if (wideRailIds == null || wideRailIds.isEmpty()) {
            errors += "'wideRailIds' must be a non-empty JSON array"
        } else {
            for (entry in wideRailIds) {
                val id = entry as? String
                if (id.isNullOrBlank()) {
                    errors += "wideRailIds contains blank or non-string entry '$entry'"
                } else if (!seenWideRail.add(id)) {
                    errors += "duplicate wideRailIds entry '$id'"
                }
            }
            for (recovery in requiredRecoveryDestinations) {
                if (recovery !in seenWideRail) {
                    errors += "wideRailIds must include required recovery destination '$recovery'"
                }
            }
        }

        val compactTabIds = parsed["compactTabIds"] as? List<*>
        val seenCompactTabs = linkedSetOf<String>()
        if (compactTabIds == null || compactTabIds.isEmpty()) {
            errors += "'compactTabIds' must be a non-empty JSON array"
        } else {
            for (entry in compactTabIds) {
                val id = entry as? String
                if (id.isNullOrBlank()) {
                    errors += "compactTabIds contains blank or non-string entry '$entry'"
                } else {
                    if (!seenCompactTabs.add(id)) {
                        errors += "duplicate compactTabIds entry '$id'"
                    }
                    if (seenWideRail.isNotEmpty() && id !in seenWideRail) {
                        errors += "compactTabIds entry '$id' must also be declared in wideRailIds"
                    }
                }
            }
            for (recovery in requiredRecoveryDestinations) {
                if (recovery !in seenCompactTabs) {
                    errors += "compactTabIds must include required recovery destination '$recovery'"
                }
            }
        }

        val seenAndroidWideRail = linkedSetOf<String>()
        if (parsed.containsKey("androidWideRailIds")) {
            val androidWideRailIds = parsed["androidWideRailIds"] as? List<*>
            if (androidWideRailIds == null || androidWideRailIds.isEmpty()) {
                errors += "'androidWideRailIds' must be a non-empty JSON array when present"
            } else {
                for (entry in androidWideRailIds) {
                    val id = entry as? String
                    if (id.isNullOrBlank()) {
                        errors += "androidWideRailIds contains blank or non-string entry '$entry'"
                    } else if (!seenAndroidWideRail.add(id)) {
                        errors += "duplicate androidWideRailIds entry '$id'"
                    }
                }
                for (recovery in requiredRecoveryDestinations) {
                    if (recovery !in seenAndroidWideRail) {
                        errors += "androidWideRailIds must include required recovery destination '$recovery'"
                    }
                }
            }
        }

        if (parsed.containsKey("androidCompactTabIds")) {
            val androidCompactTabIds = parsed["androidCompactTabIds"] as? List<*>
            val seenAndroidCompactTabs = linkedSetOf<String>()
            if (androidCompactTabIds == null || androidCompactTabIds.isEmpty()) {
                errors += "'androidCompactTabIds' must be a non-empty JSON array when present"
            } else {
                val railForAndroid = if (seenAndroidWideRail.isNotEmpty()) seenAndroidWideRail else seenWideRail
                for (entry in androidCompactTabIds) {
                    val id = entry as? String
                    if (id.isNullOrBlank()) {
                        errors += "androidCompactTabIds contains blank or non-string entry '$entry'"
                    } else {
                        if (!seenAndroidCompactTabs.add(id)) {
                            errors += "duplicate androidCompactTabIds entry '$id'"
                        }
                        if (railForAndroid.isNotEmpty() && id !in railForAndroid) {
                            errors += "androidCompactTabIds entry '$id' must also be declared in androidWideRailIds"
                        }
                    }
                }
                for (recovery in requiredRecoveryDestinations) {
                    if (recovery !in seenAndroidCompactTabs) {
                        errors += "androidCompactTabIds must include required recovery destination '$recovery'"
                    }
                }
            }
        }

        val compactPivotSections = parsed["compactPivotSections"] as? List<Map<String, Any?>>
        val railForPivots = if (seenAndroidWideRail.isNotEmpty()) seenAndroidWideRail else seenWideRail
        if (compactPivotSections == null || compactPivotSections.isEmpty()) {
            errors += "'compactPivotSections' must be a non-empty JSON array"
        } else {
            val seenPivotIds = linkedSetOf<String>()
            val seenPivotScreens = linkedSetOf<String>()
            for (entry in compactPivotSections) {
                val id = entry["id"] as? String
                val screen = entry["screen"] as? String
                if (id.isNullOrBlank()) {
                    errors += "compactPivotSections entry missing non-blank 'id'"
                } else if (!seenPivotIds.add(id)) {
                    errors += "duplicate compactPivotSections id '$id'"
                }
                if (screen.isNullOrBlank()) {
                    errors += "compactPivotSections '$id' missing non-blank 'screen'"
                } else {
                    if (!seenPivotScreens.add(screen)) {
                        errors += "duplicate compactPivotSections screen '$screen'"
                    }
                    if (railForPivots.isNotEmpty() && screen !in railForPivots) {
                        errors += "compactPivotSections '$id' references screen '$screen' not in wideRailIds/androidWideRailIds"
                    }
                }
            }
        }

        val moreCategories = parsed["moreCategories"] as? List<*>
        val seenCategories = linkedSetOf<String>()
        if (moreCategories == null || moreCategories.isEmpty()) {
            errors += "'moreCategories' must be a non-empty JSON array"
        } else {
            for (entry in moreCategories) {
                val category =
                    when (entry) {
                        is String -> entry
                        is Map<*, *> -> entry["id"] as? String
                        else -> null
                    }
                if (category.isNullOrBlank()) {
                    errors += "moreCategories contains blank or invalid entry '$entry'"
                } else if (!seenCategories.add(category)) {
                    errors += "duplicate moreCategories entry '$category'"
                }
            }
        }

        val moreHubDestinations = parsed["moreHubDestinations"] as? List<Map<String, Any?>>
        if (moreHubDestinations == null || moreHubDestinations.isEmpty()) {
            errors += "'moreHubDestinations' must be a non-empty JSON array"
        } else {
            val seenDestinationIds = linkedSetOf<String>()
            for (entry in moreHubDestinations) {
                val id = entry["id"] as? String
                val label = entry["label"] as? String
                val category = entry["category"] as? String
                val platforms = entry["platforms"] as? List<*>
                if (id.isNullOrBlank()) {
                    errors += "moreHubDestinations entry missing non-blank 'id'"
                } else if (!seenDestinationIds.add(id)) {
                    errors += "duplicate moreHubDestinations entry '$id'"
                }
                if (label.isNullOrBlank()) {
                    errors += "moreHubDestinations '$id' missing non-blank 'label'"
                }
                if (category.isNullOrBlank() || (seenCategories.isNotEmpty() && category !in seenCategories)) {
                    errors += "moreHubDestinations '$id' references unknown category '$category'"
                }
                if (platforms == null || platforms.isEmpty()) {
                    errors += "moreHubDestinations '$id' must declare non-empty 'platforms'"
                } else {
                    for (platformEntry in platforms) {
                        val platform = platformEntry as? String
                        if (platform == null || platform !in allowedPlatforms) {
                            errors += "moreHubDestinations '$id' declares invalid platform '$platformEntry'"
                        }
                    }
                }
            }
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "navigation-taxonomy.v1.json provenance verification failed:\n" +
                    errors.joinToString("\n") { " - $it" } +
                    "\nSync docs/navigation-taxonomy.v1.json from linkpoint-design.",
            )
        }
    }
}
