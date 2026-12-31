package app.linkpoint.buildlogic

import groovy.json.JsonSlurper
import org.gradle.api.GradleException
import java.io.File

object ScreenCatalogVerifier {
    private val gitShaRegex = Regex("^[0-9a-f]{40}$")
    private val contentHashRegex = Regex("^sha256:[0-9a-f]{64}$")
    private val requiredTopLevelKeys =
        listOf(
            "\$schema",
            "schemaVersion",
            "sourceCommit",
            "contentHash",
            "sourceContentHash",
            "screens",
            "extendedScreens",
            "androidUnmodeledScreens",
            "overlayArchetypes",
            "androidOverlays",
        )
    private const val EXPECTED_CANONICAL_SCREEN_COUNT = 23
    private const val EXPECTED_EXTENDED_SCREEN_COUNT = 13
    private const val EXPECTED_ANDROID_UNMODELED_SCREEN_COUNT = 1
    private const val EXPECTED_OVERLAY_ARCHETYPE_COUNT = 5
    private const val EXPECTED_ANDROID_OVERLAY_COUNT = 22

    @Suppress("UNCHECKED_CAST")
    fun verify(
        screenCatalogFile: File,
        upstreamDesignRepoDir: File? = null,
        verifyUpstreamRemote: Boolean = false,
    ) {
        val errors = mutableListOf<String>()

        if (!screenCatalogFile.isFile) {
            throw GradleException(
                "Missing required screen-catalog.json at ${screenCatalogFile.path}. " +
                    "Sync docs/screen-catalog.json from linkpoint-design.",
            )
        }

        val parsed =
            try {
                JsonSlurper().parse(screenCatalogFile) as? Map<String, Any?>
            } catch (e: Exception) {
                throw GradleException(
                    "Failed to parse screen-catalog.json at ${screenCatalogFile.path}: ${e.message}",
                    e,
                )
            }
                ?: throw GradleException("screen-catalog.json root must be a JSON object.")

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
        val expectedHash = if (hasAllTopLevelKeys) SkinContractsVerifier.computeContentHash(parsed) else null

        if (declaredHash == null || !contentHashRegex.matches(declaredHash)) {
            errors += "contentHash must match 'sha256:<64 hex chars>' (found '$declaredHash')"
        } else if (expectedHash != null && declaredHash != expectedHash) {
            errors +=
                "contentHash mismatch: declared '$declaredHash' does not match computed '$expectedHash'. " +
                "Do not hand-edit screen-catalog.json without updating linkpoint-design/docs/screen-catalog.json first " +
                "and re-syncing sourceCommit, contentHash, and sourceContentHash."
        }

        if (declaredSourceHash == null || !contentHashRegex.matches(declaredSourceHash)) {
            errors += "sourceContentHash must match 'sha256:<64 hex chars>' (found '$declaredSourceHash')"
        } else if (expectedHash != null && declaredSourceHash != expectedHash) {
            errors +=
                "sourceContentHash mismatch: declared '$declaredSourceHash' does not match computed payload '$expectedHash'. " +
                "Update linkpoint-design/docs/screen-catalog.json first and re-sync sourceCommit, contentHash, and sourceContentHash."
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
                    repoRelativePath = "docs/screen-catalog.json",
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
                        "canonical SHA-256 '$upstreamHash' of linkpoint-design@$sourceCommit docs/screen-catalog.json. " +
                        "Update linkpoint-design/docs/screen-catalog.json first and re-sync Android."
                }
            }
        }

        val screens = parsed["screens"] as? List<Map<String, Any?>>
        if (screens == null) {
            errors += "'screens' must be a JSON array"
        } else {
            if (screens.size != EXPECTED_CANONICAL_SCREEN_COUNT) {
                errors += "screens must contain $EXPECTED_CANONICAL_SCREEN_COUNT entries (found ${screens.size})"
            }
            val seenScreenIds = linkedSetOf<String>()
            for (entry in screens) {
                val id = entry["id"] as? String
                if (id.isNullOrBlank()) {
                    errors += "screens entry missing non-blank 'id'"
                } else if (!seenScreenIds.add(id)) {
                    errors += "duplicate screens entry '$id'"
                }
            }
        }

        val extendedScreens = parsed["extendedScreens"] as? List<Map<String, Any?>>
        if (extendedScreens == null) {
            errors += "'extendedScreens' must be a JSON array"
        } else {
            if (extendedScreens.size != EXPECTED_EXTENDED_SCREEN_COUNT) {
                errors +=
                    "extendedScreens must contain $EXPECTED_EXTENDED_SCREEN_COUNT entries " +
                    "(found ${extendedScreens.size})"
            }
            val seenExtendedIds = linkedSetOf<String>()
            for (entry in extendedScreens) {
                val id = entry["id"] as? String
                if (id.isNullOrBlank()) {
                    errors += "extendedScreens entry missing non-blank 'id'"
                } else if (!seenExtendedIds.add(id)) {
                    errors += "duplicate extendedScreens entry '$id'"
                }
            }
        }

        val androidUnmodeledScreens = parsed["androidUnmodeledScreens"] as? List<Map<String, Any?>>
        if (androidUnmodeledScreens == null) {
            errors += "'androidUnmodeledScreens' must be a JSON array"
        } else {
            if (androidUnmodeledScreens.size != EXPECTED_ANDROID_UNMODELED_SCREEN_COUNT) {
                errors +=
                    "androidUnmodeledScreens must contain $EXPECTED_ANDROID_UNMODELED_SCREEN_COUNT entries " +
                    "(found ${androidUnmodeledScreens.size})"
            }
            val seenUnmodeledIds = linkedSetOf<String>()
            for (entry in androidUnmodeledScreens) {
                val id = entry["id"] as? String
                if (id.isNullOrBlank()) {
                    errors += "androidUnmodeledScreens entry missing non-blank 'id'"
                } else if (!seenUnmodeledIds.add(id)) {
                    errors += "duplicate androidUnmodeledScreens entry '$id'"
                }
            }
        }

        val overlayArchetypes = parsed["overlayArchetypes"] as? List<Map<String, Any?>>
        val seenArchetypeIds = linkedSetOf<String>()
        if (overlayArchetypes == null) {
            errors += "'overlayArchetypes' must be a JSON array"
        } else {
            if (overlayArchetypes.size != EXPECTED_OVERLAY_ARCHETYPE_COUNT) {
                errors +=
                    "overlayArchetypes must contain $EXPECTED_OVERLAY_ARCHETYPE_COUNT entries " +
                    "(found ${overlayArchetypes.size})"
            }
            for (entry in overlayArchetypes) {
                val id = entry["id"] as? String
                if (id.isNullOrBlank()) {
                    errors += "overlayArchetypes entry missing non-blank 'id'"
                } else if (!seenArchetypeIds.add(id)) {
                    errors += "duplicate overlayArchetypes entry '$id'"
                }
            }
        }

        val androidOverlays = parsed["androidOverlays"] as? List<Map<String, Any?>>
        if (androidOverlays == null) {
            errors += "'androidOverlays' must be a JSON array"
        } else {
            if (androidOverlays.size != EXPECTED_ANDROID_OVERLAY_COUNT) {
                errors +=
                    "androidOverlays must contain $EXPECTED_ANDROID_OVERLAY_COUNT entries " +
                    "(found ${androidOverlays.size})"
            }
            val seenOverlayIds = linkedSetOf<String>()
            for (entry in androidOverlays) {
                val id = entry["id"] as? String
                val archetype = entry["archetype"] as? String
                val androidSource = entry["androidSource"] as? String
                if (id.isNullOrBlank()) {
                    errors += "androidOverlays entry missing non-blank 'id'"
                } else if (!seenOverlayIds.add(id)) {
                    errors += "duplicate androidOverlays entry '$id'"
                }
                if (archetype.isNullOrBlank() || (seenArchetypeIds.isNotEmpty() && archetype !in seenArchetypeIds)) {
                    errors += "androidOverlays '$id' references unknown archetype '$archetype'"
                }
                if (androidSource.isNullOrBlank() || !androidSource.endsWith(".kt")) {
                    errors += "androidOverlays '$id' must declare a .kt androidSource (found '$androidSource')"
                }
            }
        }

        if (errors.isNotEmpty()) {
            throw GradleException(
                "screen-catalog.json provenance verification failed:\n" +
                    errors.joinToString("\n") { " - $it" } +
                    "\nSync docs/screen-catalog.json from linkpoint-design.",
            )
        }
    }
}
