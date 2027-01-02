package app.linkpoint.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * Shared loader for `ui_kotlin_source_roots` in `tools/ci/ui_token_exemption_manifest.json`.
 *
 * Used by `:core` and `:world` `testFixtures` static guardrail scanners so UI and module-main
 * source roots stay synchronized with the Python CI invariants without hardcoded `:app` paths.
 */
object UiSourceRootManifest {

    const val MANIFEST_REL_PATH: String = "tools/ci/ui_token_exemption_manifest.json"
    const val WEAR_UI_SOURCE_ROOT_REL_PATH: String = "wear/src/main/kotlin/app/linkpoint/wear/ui"
    private const val UI_KOTLIN_SOURCE_ROOTS_KEY: String = "ui_kotlin_source_roots"
    private const val MAIN_KOTLIN_MARKER: String = "/src/main/kotlin"
    private const val TEST_KOTLIN_MARKER: String = "/src/test/kotlin"

    /** Locate the repository root by walking upward from [startDir] for `settings.gradle.kts`. */
    fun resolveRepoRoot(startDir: File = File(".").absoluteFile): File = KotlinPackageSourceLookup.findRepoRoot(startDir)

    /**
     * Read `ui_kotlin_source_roots` from `tools/ci/ui_token_exemption_manifest.json` under
     * [repoRoot], returning normalized forward-slash relative paths in manifest order.
     */
    fun loadUiKotlinSourceRootRelPaths(repoRoot: File = resolveRepoRoot()): List<String> {
        val manifestFile = File(repoRoot, MANIFEST_REL_PATH)
        check(manifestFile.isFile) {
            "Could not locate $MANIFEST_REL_PATH from ${repoRoot.absolutePath}"
        }
        val rawText = manifestFile.readText(Charsets.UTF_8)
        val rootObj = Json.parseToJsonElement(rawText).jsonObject
        val rootsArray = rootObj[UI_KOTLIN_SOURCE_ROOTS_KEY]?.jsonArray
            ?: error("Manifest $MANIFEST_REL_PATH missing '$UI_KOTLIN_SOURCE_ROOTS_KEY' array")
        val relPaths = rootsArray.map { element ->
            val value = (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()
                ?: error("Manifest '$UI_KOTLIN_SOURCE_ROOTS_KEY' contains non-string entry: $element")
            check(value.isNotEmpty()) {
                "Manifest '$UI_KOTLIN_SOURCE_ROOTS_KEY' contains a blank entry"
            }
            value.replace('\\', '/').trimEnd('/')
        }
        check(relPaths.isNotEmpty()) {
            "Manifest '$UI_KOTLIN_SOURCE_ROOTS_KEY' in $MANIFEST_REL_PATH must not be empty"
        }
        return relPaths
    }

    /**
     * Read `ui_kotlin_source_roots` excluding Wear OS UI roots (`wear/src/main/kotlin/app/linkpoint/wear/ui`),
     * so viewer screen and overlay completeness suites remain scoped to viewer modules while token
     * guardrails continue scanning all `ui_kotlin_source_roots`.
     */
    fun loadViewerUiKotlinSourceRootRelPaths(repoRoot: File = resolveRepoRoot()): List<String> {
        val viewerRelPaths = loadUiKotlinSourceRootRelPaths(repoRoot)
            .filterNot { it == WEAR_UI_SOURCE_ROOT_REL_PATH || it.startsWith("wear/") }
        check(viewerRelPaths.isNotEmpty()) {
            "Manifest '$UI_KOTLIN_SOURCE_ROOTS_KEY' in $MANIFEST_REL_PATH must declare at least one viewer UI root"
        }
        return viewerRelPaths
    }

    /** Resolve all UI Kotlin source directories declared in `ui_kotlin_source_roots`. */
    fun resolveUiDirs(repoRoot: File = resolveRepoRoot()): List<File> = resolveDirsFromRelPaths(
        relPaths = loadUiKotlinSourceRootRelPaths(repoRoot),
        repoRoot = repoRoot,
    )

    /** Resolve viewer-only UI Kotlin source directories (excluding Wear OS UI roots). */
    fun resolveViewerUiDirs(repoRoot: File = resolveRepoRoot()): List<File> = resolveDirsFromRelPaths(
        relPaths = loadViewerUiKotlinSourceRootRelPaths(repoRoot),
        repoRoot = repoRoot,
    )

    private fun resolveDirsFromRelPaths(
        relPaths: List<String>,
        repoRoot: File,
    ): List<File> {
        val seen = LinkedHashSet<String>()
        val dirs = mutableListOf<File>()
        for (relRoot in relPaths) {
            val dir = File(repoRoot, relRoot)
            check(dir.isDirectory) {
                "UI Kotlin source root '$relRoot' declared in $MANIFEST_REL_PATH does not exist under ${repoRoot.absolutePath}"
            }
            if (seen.add(dir.canonicalPath)) {
                dirs += dir
            }
        }
        return dirs
    }

    /**
     * Resolve parent `<module>/src/main/kotlin` directories for every module listed in
     * `ui_kotlin_source_roots`, deduplicated in deterministic manifest order.
     */
    fun resolveMainKotlinRoots(repoRoot: File = resolveRepoRoot()): List<File> {
        val seen = LinkedHashSet<String>()
        val roots = mutableListOf<File>()
        for (relRoot in loadUiKotlinSourceRootRelPaths(repoRoot)) {
            val markerIdx = relRoot.indexOf(MAIN_KOTLIN_MARKER)
            check(markerIdx > 0) {
                "UI Kotlin source root '$relRoot' in $MANIFEST_REL_PATH does not contain '$MAIN_KOTLIN_MARKER'"
            }
            val mainRelRoot = relRoot.substring(0, markerIdx + MAIN_KOTLIN_MARKER.length)
            val dir = File(repoRoot, mainRelRoot)
            check(dir.isDirectory) {
                "Parent main Kotlin root '$mainRelRoot' derived from '$relRoot' does not exist under ${repoRoot.absolutePath}"
            }
            if (seen.add(dir.canonicalPath)) {
                roots += dir
            }
        }
        return roots
    }

    /**
     * Resolve existing `<module>/src/test/kotlin` directories for every module listed in
     * `ui_kotlin_source_roots`, deduplicated in deterministic manifest order.
     */
    fun resolveTestKotlinRoots(repoRoot: File = resolveRepoRoot()): List<File> {
        val seen = LinkedHashSet<String>()
        val roots = mutableListOf<File>()
        for (relRoot in loadUiKotlinSourceRootRelPaths(repoRoot)) {
            val markerIdx = relRoot.indexOf(MAIN_KOTLIN_MARKER)
            check(markerIdx > 0) {
                "UI Kotlin source root '$relRoot' in $MANIFEST_REL_PATH does not contain '$MAIN_KOTLIN_MARKER'"
            }
            val testRelRoot = relRoot.substring(0, markerIdx) + TEST_KOTLIN_MARKER
            val dir = File(repoRoot, testRelRoot)
            if (dir.isDirectory && seen.add(dir.canonicalPath)) {
                roots += dir
            }
        }
        return roots
    }

    /**
     * Resolve parent `app/linkpoint/viewer` directories for every UI root in
     * `ui_kotlin_source_roots` (falling back to the UI directory itself if not nested under `ui`).
     */
    fun resolveViewerRoots(repoRoot: File = resolveRepoRoot()): List<File> {
        val seen = LinkedHashSet<String>()
        val roots = mutableListOf<File>()
        for (uiDir in resolveUiDirs(repoRoot)) {
            val candidate = if (uiDir.name == "ui" && uiDir.parentFile?.isDirectory == true) {
                uiDir.parentFile
            } else {
                uiDir
            }
            if (seen.add(candidate.canonicalPath)) {
                roots += candidate
            }
        }
        return roots
    }

    /**
     * Resolve `<viewerRoot>/<subpackage>` directories across all manifest viewer roots,
     * returning existing directories deduplicated in deterministic manifest order.
     */
    fun resolveViewerSubpackageDirs(
        subpackage: String,
        repoRoot: File = resolveRepoRoot(),
    ): List<File> {
        val normalized = subpackage.trim().replace('\\', '/').trim('/')
        check(normalized.isNotEmpty()) { "subpackage must not be blank" }
        val seen = LinkedHashSet<String>()
        val dirs = mutableListOf<File>()
        for (viewerRoot in resolveViewerRoots(repoRoot)) {
            val candidate = File(viewerRoot, normalized)
            if (candidate.isDirectory && seen.add(candidate.canonicalPath)) {
                dirs += candidate
            }
        }
        return dirs
    }

    /** Resolve all existing `app/linkpoint/viewer/data` directories across manifest modules. */
    fun resolveViewerDataDirs(repoRoot: File = resolveRepoRoot()): List<File> = resolveViewerSubpackageDirs("data", repoRoot)

    /** Resolve all existing `app/linkpoint/viewer/voice` directories across manifest modules. */
    fun resolveViewerVoiceDirs(repoRoot: File = resolveRepoRoot()): List<File> = resolveViewerSubpackageDirs("voice", repoRoot)

    /** Resolve all existing `app/linkpoint/viewer/audio` directories across manifest modules. */
    fun resolveViewerAudioDirs(repoRoot: File = resolveRepoRoot()): List<File> = resolveViewerSubpackageDirs("audio", repoRoot)

    /**
     * List all `.kt` files across [roots] as `(relativePath, file)` pairs sorted deterministically
     * by root order and relative path.
     */
    fun listKotlinFiles(roots: List<File>): List<Pair<String, File>> {
        val result = mutableListOf<Pair<String, File>>()
        val seen = HashSet<String>()
        for (root in roots) {
            if (!root.isDirectory) continue
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
                .forEach { file ->
                    if (seen.add(file.canonicalPath)) {
                        val relPath = file.relativeTo(root).invariantSeparatorsPath
                        result += relPath to file
                    }
                }
        }
        return result
    }

    /** List all `.kt` files across all manifest `ui_kotlin_source_roots`. */
    fun listUiKotlinFiles(repoRoot: File = resolveRepoRoot()): List<Pair<String, File>> = listKotlinFiles(resolveUiDirs(repoRoot))

    /**
     * List all `.kt` files across [roots] as `(repoRelativePath, file)` pairs sorted
     * deterministically by root order and repo-relative path, preventing cross-module key
     * collisions when two modules contain files with the same relative path under their UI root.
     */
    fun listRepoRelativeKotlinFiles(
        repoRoot: File,
        roots: List<File>,
    ): List<Pair<String, File>> {
        val canonicalRepoRoot = repoRoot.canonicalFile
        val result = mutableListOf<Pair<String, File>>()
        val seen = HashSet<String>()
        for (root in roots) {
            if (!root.isDirectory) continue
            root.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.canonicalFile.relativeTo(canonicalRepoRoot).invariantSeparatorsPath }
                .forEach { file ->
                    val canonicalFile = file.canonicalFile
                    if (seen.add(canonicalFile.path)) {
                        val repoRelPath = canonicalFile.relativeTo(canonicalRepoRoot).invariantSeparatorsPath
                        result += repoRelPath to file
                    }
                }
        }
        return result
    }

    /** List all `.kt` files across manifest `ui_kotlin_source_roots` keyed by repo-relative path. */
    fun listRepoRelativeUiKotlinFiles(repoRoot: File = resolveRepoRoot()): List<Pair<String, File>> = listRepoRelativeKotlinFiles(repoRoot, resolveUiDirs(repoRoot))

    /** List all `.kt` files across manifest viewer roots keyed by repo-relative path. */
    fun listRepoRelativeViewerKotlinFiles(repoRoot: File = resolveRepoRoot()): List<Pair<String, File>> = listRepoRelativeKotlinFiles(repoRoot, resolveViewerRoots(repoRoot))

    /** List all `.kt` files across manifest parent `src/main/kotlin` roots keyed by repo-relative path. */
    fun listRepoRelativeMainKotlinFiles(repoRoot: File = resolveRepoRoot()): List<Pair<String, File>> = listRepoRelativeKotlinFiles(repoRoot, resolveMainKotlinRoots(repoRoot))

    /** Find [relativePath] under any directory in [roots], or return `null` if absent. */
    fun findFileInRoots(relativePath: String, roots: List<File>): File? = roots.firstNotNullOfOrNull { root ->
        File(root, relativePath).takeIf { it.isFile }
    }

    /** Find [relativePath] under any manifest `ui_kotlin_source_roots`, or return `null`. */
    fun findUiFile(relativePath: String, repoRoot: File = resolveRepoRoot()): File? = findFileInRoots(relativePath, resolveUiDirs(repoRoot))

    /** Locate [relativePath] under the manifest `ui_kotlin_source_roots`, failing if missing. */
    fun requireUiFile(relativePath: String, repoRoot: File = resolveRepoRoot()): File = findUiFile(relativePath, repoRoot)
        ?: error("Could not locate UI file '$relativePath' in any manifest ui_kotlin_source_roots under ${repoRoot.absolutePath}")

    /** Find [relativePath] under any parent module `src/main/kotlin` root, or return `null`. */
    fun findMainKotlinFile(relativePath: String, repoRoot: File = resolveRepoRoot()): File? = findFileInRoots(relativePath, resolveMainKotlinRoots(repoRoot))

    /** Locate [relativePath] under the parent module `src/main/kotlin` roots, failing if missing. */
    fun requireMainKotlinFile(relativePath: String, repoRoot: File = resolveRepoRoot()): File = findMainKotlinFile(relativePath, repoRoot)
        ?: error("Could not locate Kotlin file '$relativePath' in any manifest parent src/main/kotlin root under ${repoRoot.absolutePath}")
}
