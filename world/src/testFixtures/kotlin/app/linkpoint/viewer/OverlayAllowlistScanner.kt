package app.linkpoint.viewer

import app.linkpoint.core.KotlinSourceMasking
import app.linkpoint.core.UiSourceRootManifest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * File-level overlay allowlist parity and stale-entry scanner shared by
 * `OverlayMatrixCompletenessTest` and aligned with `tools/ci/check_kotlin_source_invariants.py`.
 *
 * Scans all production viewer UI Kotlin roots (`UiSourceRootManifest.resolveViewerUiDirs`)
 * against the provenance-mirrored `app/src/test/resources/android-overlay-allowlist.json` and
 * the supplemental `tools/ci/feature_module_overlay_allowlist.json` without numeric count ceilings.
 */
object OverlayAllowlistScanner {

    const val OVERLAY_ALLOWLIST_REL_PATH: String = "app/src/test/resources/android-overlay-allowlist.json"
    const val FEATURE_MODULE_ALLOWLIST_REL_PATH: String = "tools/ci/feature_module_overlay_allowlist.json"
    const val SCREEN_CATALOG_REL_PATH: String = "app/src/test/resources/screen-catalog.json"

    private const val SHARED_OVERLAY_PRIMITIVE_PREFIX: String =
        "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/"

    private val OVERLAY_FILENAME_REGEX = Regex("""(Sheet|Overlay|Dialog)\.kt$""")
    private val NON_DEFAULT_ARCHETYPE_REGEX = Regex(
        """\b(?:AdaptiveSheetArchetype\.(?:WORLD_HUD_DRAWER|CONTENT_READER|CREATIVE_STUDIO)|LocalAdaptiveSheetSpec)\b""",
    )
    private val RAW_LEGACY_OVERLAY_SHELL_REGEX = Regex("""\b(?:ThemedDialog|ThemedToolPanel)\s*\(""")
    private val EXPORTED_COMPOSABLE_FUN_REGEX = Regex(
        """\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z0-9_.]+\.)?([A-Z][A-Za-z0-9_]*)\s*\(""",
    )
    private val UPPER_FUN_CALL_REGEX = Regex("""\b([A-Z][A-Za-z0-9_]*)\s*\(""")

    data class AllowlistSection(
        val names: List<String>,
        val repoPaths: Map<String, String>,
    )

    /** Collect all production Kotlin sources under viewer UI roots keyed by repo-relative POSIX path. */
    fun collectViewerUiSources(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): Map<String, String> {
        val viewerRoots = UiSourceRootManifest.resolveViewerUiDirs(repoRoot)
        val result = linkedMapOf<String, String>()
        val rootPath = repoRoot.canonicalFile.toPath()
        for (dir in viewerRoots) {
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .forEach { file ->
                    val rel = rootPath.relativize(file.canonicalFile.toPath()).toString().replace('\\', '/')
                    result[rel] = file.readText(Charsets.UTF_8)
                }
        }
        return result
    }

    /** Evaluate live repository overlay allowlist parity from disk. */
    fun validateLiveRepository(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<String> {
        val catalogFile = File(repoRoot, SCREEN_CATALOG_REL_PATH)
        val allowlistFile = File(repoRoot, OVERLAY_ALLOWLIST_REL_PATH)
        val featureFile = File(repoRoot, FEATURE_MODULE_ALLOWLIST_REL_PATH)
        if (!catalogFile.isFile) return listOf("$SCREEN_CATALOG_REL_PATH: file not found")
        if (!allowlistFile.isFile) return listOf("$OVERLAY_ALLOWLIST_REL_PATH: file not found")
        val catalogJson = Json.parseToJsonElement(catalogFile.readText(Charsets.UTF_8)).jsonObject
        val allowlistJson = Json.parseToJsonElement(allowlistFile.readText(Charsets.UTF_8)).jsonObject
        val featureJson = if (featureFile.isFile) {
            Json.parseToJsonElement(featureFile.readText(Charsets.UTF_8)).jsonObject
        } else {
            JsonObject(emptyMap())
        }
        return findViolations(
            viewerUiSources = collectViewerUiSources(repoRoot),
            screenCatalog = catalogJson,
            overlayAllowlist = allowlistJson,
            featureModuleAllowlist = featureJson,
        )
    }

    /**
     * Evaluate file-level allowlist parity, duplicate detection, missing-file checks, and
     * stale-entry checks on in-memory inputs (usable for both live-repo and negative unit tests).
     */
    fun findViolations(
        viewerUiSources: Map<String, String>,
        screenCatalog: JsonObject,
        overlayAllowlist: JsonObject,
        featureModuleAllowlist: JsonObject = JsonObject(emptyMap()),
    ): List<String> {
        val violations = mutableListOf<String>()

        val catalogSources = linkedSetOf<String>()
        val catalogArray = screenCatalog["androidOverlays"] as? JsonArray
        if (catalogArray != null) {
            for (elem in catalogArray) {
                val obj = elem as? JsonObject ?: continue
                val src = obj["androidSource"]?.jsonPrimitive?.contentOrNull?.trim()
                if (!src.isNullOrEmpty()) {
                    catalogSources += src
                }
            }
        }

        val mirroredViewport = extractSection(
            overlayAllowlist,
            "viewportAndHudPrimitives",
            OVERLAY_ALLOWLIST_REL_PATH,
            violations,
        )
        val mirroredLegacy = extractSection(
            overlayAllowlist,
            "legacyNonArchetypeOverlays",
            OVERLAY_ALLOWLIST_REL_PATH,
            violations,
        )
        val mirroredExemptions = extractSection(
            overlayAllowlist,
            "legacyArchetypeExemptions",
            OVERLAY_ALLOWLIST_REL_PATH,
            violations,
        )
        val featureViewport = extractSection(
            featureModuleAllowlist,
            "viewportAndHudPrimitives",
            FEATURE_MODULE_ALLOWLIST_REL_PATH,
            violations,
        )
        val featureLegacy = extractSection(
            featureModuleAllowlist,
            "legacyNonArchetypeOverlays",
            FEATURE_MODULE_ALLOWLIST_REL_PATH,
            violations,
        )
        val migratedPending = extractSection(
            featureModuleAllowlist,
            "migratedPendingUpstreamRemoval",
            FEATURE_MODULE_ALLOWLIST_REL_PATH,
            violations,
        )

        val mirroredViewportSet = mirroredViewport.names.toSet()
        val mirroredLegacySet = mirroredLegacy.names.toSet()
        val mirroredExemptionsSet = mirroredExemptions.names.toSet()
        val featureViewportSet = featureViewport.names.toSet()
        val featureLegacySet = featureLegacy.names.toSet()
        val migratedPendingSet = migratedPending.names.toSet()

        // 1. Section non-overlap checks.
        for (name in (mirroredViewportSet intersect mirroredLegacySet).sorted()) {
            violations += "$OVERLAY_ALLOWLIST_REL_PATH: '$name' appears in both viewportAndHudPrimitives and legacyNonArchetypeOverlays"
        }
        for (name in ((mirroredViewportSet + mirroredLegacySet) intersect mirroredExemptionsSet).sorted()) {
            violations += "$OVERLAY_ALLOWLIST_REL_PATH: '$name' appears in legacyArchetypeExemptions and another allowlist section"
        }
        for (name in (featureViewportSet intersect featureLegacySet).sorted()) {
            violations += "$FEATURE_MODULE_ALLOWLIST_REL_PATH: '$name' appears in both viewportAndHudPrimitives and legacyNonArchetypeOverlays"
        }
        for (name in ((featureViewportSet + featureLegacySet) intersect migratedPendingSet).sorted()) {
            violations += "$FEATURE_MODULE_ALLOWLIST_REL_PATH: '$name' appears in migratedPendingUpstreamRemoval and another allowlist section"
        }
        val mirroredAll = mirroredViewportSet + mirroredLegacySet + mirroredExemptionsSet
        val mirroredLegacyOrExemption = mirroredLegacySet + mirroredExemptionsSet
        val featureAll = featureViewportSet + featureLegacySet
        for (name in (mirroredAll intersect featureAll).sorted()) {
            violations += "$FEATURE_MODULE_ALLOWLIST_REL_PATH: '$name' is already listed in $OVERLAY_ALLOWLIST_REL_PATH (remove duplicate entry)"
        }
        for (name in (migratedPendingSet - mirroredLegacyOrExemption).sorted()) {
            violations += "$FEATURE_MODULE_ALLOWLIST_REL_PATH: stale migratedPendingUpstreamRemoval entry '$name' is no longer in $OVERLAY_ALLOWLIST_REL_PATH legacyNonArchetypeOverlays/legacyArchetypeExemptions; remove it"
        }

        // 2. Catalog vs allowlist duplicate & exemption membership checks.
        for (name in ((mirroredViewportSet + mirroredLegacySet) intersect catalogSources).sorted()) {
            violations += "$OVERLAY_ALLOWLIST_REL_PATH: overlay '$name' appears in both $SCREEN_CATALOG_REL_PATH androidOverlays and $OVERLAY_ALLOWLIST_REL_PATH"
        }
        for (name in (featureAll intersect catalogSources).sorted()) {
            violations += "$FEATURE_MODULE_ALLOWLIST_REL_PATH: overlay '$name' appears in both $SCREEN_CATALOG_REL_PATH androidOverlays and $FEATURE_MODULE_ALLOWLIST_REL_PATH"
        }
        for (name in (mirroredExemptionsSet - catalogSources).sorted()) {
            violations += "$OVERLAY_ALLOWLIST_REL_PATH: legacyArchetypeExemptions entry '$name' is not listed in $SCREEN_CATALOG_REL_PATH androidOverlays"
        }

        // 3. Index production viewer UI sources and detect direct + wrapper AdaptiveSheetArchetype usage.
        val maskedSources = viewerUiSources.mapValues { (_, src) ->
            KotlinSourceMasking.maskCommentsAndStrings(src)
        }
        val filesByName = linkedMapOf<String, MutableList<String>>()
        val directArchetypeFiles = linkedSetOf<String>()
        for ((relPath, masked) in maskedSources) {
            val fileName = relPath.substringAfterLast('/')
            filesByName.getOrPut(fileName) { mutableListOf() }.add(relPath)
            if (NON_DEFAULT_ARCHETYPE_REGEX.containsMatchIn(masked)) {
                directArchetypeFiles += relPath
            }
        }
        val wrapperFuns = collectArchetypeWrapperFuns(maskedSources, directArchetypeFiles)

        fun resolvePaths(name: String, repoPaths: Map<String, String>): List<String> {
            val hinted = repoPaths[name]
            if (hinted != null) {
                return if (hinted in viewerUiSources) listOf(hinted) else emptyList()
            }
            return filesByName[name]?.sorted() ?: emptyList()
        }

        // 4. Verify existence and stale-entry checks for all allowlist sections.
        val sectionsToCheck = listOf(
            Triple(OVERLAY_ALLOWLIST_REL_PATH, "viewportAndHudPrimitives", mirroredViewport to false),
            Triple(OVERLAY_ALLOWLIST_REL_PATH, "legacyNonArchetypeOverlays", mirroredLegacy to true),
            Triple(OVERLAY_ALLOWLIST_REL_PATH, "legacyArchetypeExemptions", mirroredExemptions to true),
            Triple(FEATURE_MODULE_ALLOWLIST_REL_PATH, "viewportAndHudPrimitives", featureViewport to false),
            Triple(FEATURE_MODULE_ALLOWLIST_REL_PATH, "legacyNonArchetypeOverlays", featureLegacy to true),
        )
        for ((label, sectionName, sectionAndStale) in sectionsToCheck) {
            val (section, checkStale) = sectionAndStale
            for (name in section.names) {
                val paths = resolvePaths(name, section.repoPaths)
                if (paths.isEmpty()) {
                    violations += "$label: stale $sectionName entry '$name' not found under production viewer UI source roots"
                    continue
                }
                if (checkStale) {
                    for (relPath in paths) {
                        val usage = fileUsesArchetype(relPath, maskedSources, directArchetypeFiles, wrapperFuns)
                        val acknowledgedMirroredMigration =
                            label == OVERLAY_ALLOWLIST_REL_PATH && name in migratedPendingSet
                        if (usage != null && !acknowledgedMirroredMigration) {
                            violations += "$label: stale $sectionName entry '$name' ($relPath) already uses AdaptiveSheetArchetype ($usage); remove it from $sectionName"
                        }
                    }
                }
            }
        }
        for (name in migratedPending.names) {
            val paths = resolvePaths(name, migratedPending.repoPaths)
            if (paths.isEmpty()) {
                violations += "$FEATURE_MODULE_ALLOWLIST_REL_PATH: stale migratedPendingUpstreamRemoval entry '$name' not found under production viewer UI source roots"
                continue
            }
            val anyUsesArchetype = paths.any { relPath ->
                fileUsesArchetype(relPath, maskedSources, directArchetypeFiles, wrapperFuns) != null
            }
            if (!anyUsesArchetype) {
                violations += "$FEATURE_MODULE_ALLOWLIST_REL_PATH: invalid migratedPendingUpstreamRemoval entry '$name' does not use AdaptiveSheetArchetype yet; remove it from migratedPendingUpstreamRemoval"
            }
        }

        // 5. Reject un-allowlisted non-archetype *(Sheet|Overlay|Dialog).kt files across all viewer UI roots.
        val allAllowlistedNames = mirroredViewportSet + mirroredLegacySet + featureViewportSet + featureLegacySet
        for (relPath in viewerUiSources.keys.sorted()) {
            val fileName = relPath.substringAfterLast('/')
            if (!OVERLAY_FILENAME_REGEX.containsMatchIn(fileName)) continue
            if (relPath.startsWith(SHARED_OVERLAY_PRIMITIVE_PREFIX)) continue
            if (fileName in catalogSources) continue
            if (fileName in allAllowlistedNames) continue
            if (fileUsesArchetype(relPath, maskedSources, directArchetypeFiles, wrapperFuns) != null) continue
            violations += "$relPath: un-allowlisted non-archetype overlay '$fileName' must either adopt AdaptiveSheetArchetype + register in $SCREEN_CATALOG_REL_PATH or be added to the reviewed overlay allowlist"
        }

        return violations
    }

    private fun extractSection(
        doc: JsonObject,
        section: String,
        sourceLabel: String,
        violations: MutableList<String>,
    ): AllowlistSection {
        val raw = doc[section] ?: return AllowlistSection(emptyList(), emptyMap())
        val array = raw as? JsonArray ?: run {
            violations += "$sourceLabel: '$section' must be a JSON array"
            return AllowlistSection(emptyList(), emptyMap())
        }
        val names = mutableListOf<String>()
        val repoPaths = linkedMapOf<String, String>()
        val seen = linkedSetOf<String>()
        for (element in array) {
            val obj = element as? JsonObject ?: run {
                violations += "$sourceLabel: '$section' contains non-object entry"
                continue
            }
            val name = obj["androidSource"]?.jsonPrimitive?.contentOrNull?.trim()
            if (name.isNullOrEmpty()) {
                violations += "$sourceLabel: '$section' entry missing non-blank 'androidSource'"
                continue
            }
            if (!seen.add(name)) {
                violations += "$sourceLabel: duplicate entry '$name' in '$section'"
                continue
            }
            names += name
            val repoPath = obj["repoPath"]?.jsonPrimitive?.contentOrNull?.trim()
            if (!repoPath.isNullOrEmpty()) {
                repoPaths[name] = repoPath
            }
        }
        return AllowlistSection(names, repoPaths)
    }

    private fun collectArchetypeWrapperFuns(
        maskedSources: Map<String, String>,
        directArchetypeFiles: Set<String>,
    ): Map<String, Set<String>> {
        val wrapperFuns = linkedMapOf<String, MutableSet<String>>()
        for (relPath in directArchetypeFiles.sorted()) {
            val masked = maskedSources[relPath] ?: continue
            val n = masked.length
            for (match in EXPORTED_COMPOSABLE_FUN_REGEX.findAll(masked)) {
                val fnName = match.groupValues[1]
                val parenEnd = skipBalanced(masked, match.range.last, '(', ')')
                if (parenEnd < 0) continue
                var pos = parenEnd
                while (pos < n && masked[pos] != '{' && masked[pos] != '=') {
                    pos++
                }
                if (pos >= n) continue
                val body = if (masked[pos] == '{') {
                    val braceEnd = skipBalanced(masked, pos, '{', '}')
                    if (braceEnd >= 0) masked.substring(pos, braceEnd) else masked.substring(pos)
                } else {
                    masked.substring(pos, minOf(n, pos + 500))
                }
                if (NON_DEFAULT_ARCHETYPE_REGEX.containsMatchIn(body)) {
                    wrapperFuns.getOrPut(fnName) { linkedSetOf() }.add(relPath)
                }
            }
        }
        return wrapperFuns
    }

    private fun fileUsesArchetype(
        relPath: String,
        maskedSources: Map<String, String>,
        directArchetypeFiles: Set<String>,
        wrapperFuns: Map<String, Set<String>>,
    ): String? {
        if (relPath in directArchetypeFiles) return "direct"
        val masked = maskedSources[relPath] ?: return null
        if (RAW_LEGACY_OVERLAY_SHELL_REGEX.containsMatchIn(masked)) return null
        for (callMatch in UPPER_FUN_CALL_REGEX.findAll(masked)) {
            val callee = callMatch.groupValues[1]
            val definingFiles = wrapperFuns[callee] ?: continue
            if (definingFiles.none { it != relPath }) continue
            if (parenDepthAt(masked, callMatch.range.first) > 0) continue
            return "wrapper:$callee"
        }
        return null
    }

    private fun parenDepthAt(masked: String, offset: Int): Int {
        var depth = 0
        for (i in 0 until offset) {
            when (masked[i]) {
                '(' -> depth++
                ')' -> depth--
            }
        }
        return depth
    }

    private fun skipBalanced(text: String, openIndex: Int, openChar: Char, closeChar: Char): Int {
        if (openIndex < 0 || openIndex >= text.length || text[openIndex] != openChar) return -1
        var depth = 0
        var i = openIndex
        while (i < text.length) {
            when (text[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return i + 1
                }
            }
            i++
        }
        return -1
    }
}
