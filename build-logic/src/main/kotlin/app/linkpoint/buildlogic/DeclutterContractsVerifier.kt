package app.linkpoint.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import java.io.File

object DeclutterContractsVerifier {
    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")
    private val requiredContractSections =
        listOf(
            "parcelAudioBar",
            "voiceBar",
            "activeAudioBarArbitration",
            "splitPane",
            "moreHub",
            "settingsPanels",
            "chatChrome",
            "worldHud",
            "peopleRadar",
            "peopleFriends",
            "areaSearchFilters",
            "buildStudio",
            "appearanceEditors",
            "eepEditor",
            "parcelEstateAdmin",
            "wearableHud",
        )
    private val requiredTopLevelKeys =
        listOf(
            "\$schema",
            "schemaVersion",
            "id",
            "description",
            "sourceCommit",
            "contentHash",
            "sourceContentHash",
        ) + requiredContractSections

    @Suppress("UNCHECKED_CAST")
    fun verify(
        declutterContractsFile: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
        requireDesignHead: Boolean = false,
    ) {
        val errors = mutableListOf<String>()

        if (!declutterContractsFile.isFile) {
            throw GradleException(
                "Missing required declutter-contracts.v1.json at ${declutterContractsFile.path}. " +
                    "Sync docs/declutter-contracts.v1.json from linkpoint-design.",
            )
        }

        val parsed =
            try {
                JsonSlurper().parse(declutterContractsFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException(
                    "Failed to parse declutter-contracts.v1.json at ${declutterContractsFile.path}: ${e.message}",
                    e,
                )
            }
                ?: throw GradleException("declutter-contracts.v1.json root must be a JSON object.")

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
        if (contractId != "linkpoint-declutter-contracts-v1") {
            errors += "id must be 'linkpoint-declutter-contracts-v1' (found '$contractId')"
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
                "Do not hand-edit declutter-contracts.v1.json without updating " +
                "linkpoint-design/docs/declutter-contracts.v1.json first " +
                "and re-syncing sourceCommit, contentHash, and sourceContentHash."
        }

        if (declaredSourceHash == null || !contentHashRegex.matches(declaredSourceHash)) {
            errors += "sourceContentHash must match 'sha256:<64 hex chars>' (found '$declaredSourceHash')"
        } else if (expectedHash != null && declaredSourceHash != expectedHash) {
            errors +=
                "sourceContentHash mismatch: declared '$declaredSourceHash' does not match computed payload '$expectedHash'. " +
                "Update linkpoint-design/docs/declutter-contracts.v1.json first " +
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
                repoRelativePath = "docs/declutter-contracts.v1.json",
                sourceCommit = sourceCommit,
                declaredSourceHash = declaredSourceHash,
                upstreamDesignRepoDir = upstreamDesignRepoDir,
                verifyUpstreamRemote = verifyUpstreamRemote,
                requireDesignHead = requireDesignHead,
                errors = errors,
            )
        }

        for (section in requiredContractSections) {
            val sectionMap = parsed[section] as? Map<*, *>
            if (sectionMap == null || sectionMap.isEmpty()) {
                errors += "'$section' must be a non-empty JSON object"
            }
        }

        val worldHud = parsed["worldHud"] as? Map<String, Any?>
        if (worldHud != null) {
            val tabletEssentials = (worldHud["defaultTopEssentialsTablet"] as? List<*>)?.filterIsInstance<String>()
            if (tabletEssentials.isNullOrEmpty()) {
                errors += "worldHud.defaultTopEssentialsTablet must be a non-empty JSON array"
            } else if ("SLT_CLOCK" !in tabletEssentials) {
                errors += "worldHud.defaultTopEssentialsTablet must include 'SLT_CLOCK'"
            }
            val compactEssentials = (worldHud["defaultTopEssentialsCompact"] as? List<*>)?.filterIsInstance<String>()
            if (compactEssentials.isNullOrEmpty()) {
                errors += "worldHud.defaultTopEssentialsCompact must be a non-empty JSON array"
            }
        }

        val moreHub = parsed["moreHub"] as? Map<String, Any?>
        if (moreHub != null) {
            val expanded = (moreHub["defaultExpandedCategories"] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
            val collapsed = (moreHub["defaultCollapsedCategories"] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
            if (expanded.isEmpty() || collapsed.isEmpty()) {
                errors += "moreHub must declare non-empty defaultExpandedCategories and defaultCollapsedCategories"
            }
            val overlap = expanded intersect collapsed
            if (overlap.isNotEmpty()) {
                errors += "moreHub defaultExpandedCategories and defaultCollapsedCategories overlap: $overlap"
            }
            if (moreHub["allCategoriesToggleable"] !is Boolean) {
                errors += "moreHub.allCategoriesToggleable must be a boolean"
            }
        }

        val parcelEstateAdmin = parsed["parcelEstateAdmin"] as? Map<String, Any?>
        if (parcelEstateAdmin != null) {
            val expanded = (parcelEstateAdmin["defaultExpandedSections"] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
            val collapsed = (parcelEstateAdmin["defaultCollapsedSections"] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
            val danger = (parcelEstateAdmin["dangerSections"] as? List<*>)?.filterIsInstance<String>()?.toSet().orEmpty()
            if (danger.isEmpty()) {
                errors += "parcelEstateAdmin.dangerSections must be a non-empty JSON array"
            }
            if (parcelEstateAdmin["dangerSectionsDefaultCollapsed"] != true) {
                errors += "parcelEstateAdmin.dangerSectionsDefaultCollapsed must be true"
            }
            val expandedOverlap = danger intersect expanded
            if (expandedOverlap.isNotEmpty()) {
                errors += "parcelEstateAdmin dangerSections must not overlap defaultExpandedSections: $expandedOverlap"
            }
            val missingFromCollapsed = danger - collapsed
            if (missingFromCollapsed.isNotEmpty()) {
                errors += "parcelEstateAdmin dangerSections must be collapsed by default: $missingFromCollapsed"
            }
        }

        val wearableHud = parsed["wearableHud"] as? Map<String, Any?>
        if (wearableHud != null) {
            val ambientAod = wearableHud["ambientAodMode"] as? Map<*, *>
            if (ambientAod == null || ambientAod.isEmpty()) {
                errors += "wearableHud.ambientAodMode must be a non-empty JSON object"
            }
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "declutter-contracts.v1.json provenance verification failed:\n" +
                    errors.joinToString("\n") { " - $it" } +
                    "\nSync docs/declutter-contracts.v1.json from linkpoint-design.",
            )
        }
    }
}
