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

        val moreCategories = parsed["moreCategories"] as? List<*>
        val seenCategories = linkedSetOf<String>()
        if (moreCategories == null || moreCategories.isEmpty()) {
            errors += "'moreCategories' must be a non-empty JSON array"
        } else {
            for (entry in moreCategories) {
                val categoryMap = entry as? Map<*, *>
                if (categoryMap == null) {
                    errors += "moreCategories entry must be a JSON object with 'id' and 'defaultExpanded' (found '$entry')"
                    continue
                }
                val category = categoryMap["id"] as? String
                val defaultExpanded = categoryMap["defaultExpanded"]
                if (category.isNullOrBlank()) {
                    errors += "moreCategories entry missing non-blank 'id'"
                } else if (!seenCategories.add(category)) {
                    errors += "duplicate moreCategories entry '$category'"
                }
                if (defaultExpanded !is Boolean) {
                    errors += "moreCategories '$category' must declare boolean 'defaultExpanded'"
                }
            }
        }

        val moreHubDestinations = parsed["moreHubDestinations"] as? List<Map<String, Any?>>
        val seenDestinationIds = linkedSetOf<String>()
        if (moreHubDestinations == null || moreHubDestinations.isEmpty()) {
            errors += "'moreHubDestinations' must be a non-empty JSON array"
        } else {
            for (entry in moreHubDestinations) {
                val id = entry["id"] as? String
                val label = entry["label"] as? String
                val category = entry["category"] as? String
                val platforms = entry["platforms"] as? List<*>
                val requiresDeveloperMode = entry["requiresDeveloperMode"]
                if (id.isNullOrBlank()) {
                    errors += "moreHubDestinations entry missing non-blank 'id'"
                } else {
                    if (!seenDestinationIds.add(id)) {
                        errors += "duplicate moreHubDestinations entry '$id'"
                    }
                    if (id in seenWideRail) {
                        errors += "moreHubDestinations entry '$id' must not overlap with wideRailIds"
                    }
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
                if (requiresDeveloperMode !is Boolean) {
                    errors += "moreHubDestinations '$id' must declare boolean 'requiresDeveloperMode'"
                }
            }
        }

        val compactPivotSections = parsed["compactPivotSections"] as? List<Map<String, Any?>>
        if (compactPivotSections == null || compactPivotSections.isEmpty()) {
            errors += "'compactPivotSections' must be a non-empty JSON array"
        } else {
            val validPivotScreens = seenWideRail + seenDestinationIds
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
                    if (validPivotScreens.isNotEmpty() && screen !in validPivotScreens) {
                        errors +=
                            "compactPivotSections '$id' references screen '$screen' not in wideRailIds or moreHubDestinations"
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
