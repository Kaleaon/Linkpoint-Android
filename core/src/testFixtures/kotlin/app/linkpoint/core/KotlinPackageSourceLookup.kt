package app.linkpoint.core

import java.io.File
import java.lang.ref.SoftReference
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared package-directory and symbol-scoped Kotlin source lookup helper for legacy contract tests.
 *
 * Resolving declarations by module + package directory (or by declared symbol name within a
 * package) decouples legacy static contract tests from single monolith filenames so oversized
 * files can be split into cohesive same-package `.kt` files without breaking unrelated tests.
 */
object KotlinPackageSourceLookup {
    private data class PackageCacheKey(
        val canonicalDir: String,
        val includeSubpackages: Boolean,
    )

    private val packageFilesCache = ConcurrentHashMap<PackageCacheKey, List<File>>()
    private val androidModulesCache = ConcurrentHashMap<String, List<String>>()

    /** Ordered default Android modules searched when resolving moved production sources. */
    val DEFAULT_ANDROID_MODULES: List<String> = listOf(
        "app",
        "viewer-ui-components",
        "viewer-host-ui",
        "feature-settings",
        "feature-build-studio",
        "feature-inventory",
        "feature-social",
        "feature-world-tools",
        "viewer-ui-state",
        "viewer-theme",
        "viewer-host",
        "viewer-data",
        "media-audio",
        "world",
        "viewer-contracts",
    )

    private val settingsIncludeRegex = Regex("""include\(\s*":([A-Za-z0-9_-]+)"\s*\)""")

    // Source text is held through soft references: contract tests read whole
    // packages (the ui package alone is many MB), and strong retention of
    // every raw + masked file plus each joined package string OOMs the
    // shard test JVMs. Soft references let the GC reclaim source text
    // under heap pressure; a cleared entry is simply re-read from disk.
    private val fileTextCache = ConcurrentHashMap<String, SoftReference<String>>()
    private val maskedTextCache = ConcurrentHashMap<String, SoftReference<String>>()
    private val packageSourceCache = ConcurrentHashMap<PackageCacheKey, SoftReference<String>>()
    private val multiModulePackageSourceCache = ConcurrentHashMap<String, SoftReference<String>>()

    @Volatile
    private var cachedRepoRoot: File? = null

    /** Locate the repository root by walking upward from [startDir] for `settings.gradle.kts`. */
    fun findRepoRoot(startDir: File = File(".").absoluteFile): File {
        cachedRepoRoot?.let { cached ->
            if (startDir.canonicalPath.startsWith(cached.canonicalPath)) {
                return cached
            }
        }
        var current: File? = startDir.canonicalFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile) {
                if (startDir.canonicalPath == File(".").canonicalPath) {
                    cachedRepoRoot = current
                }
                return current
            }
            current = current.parentFile
        }
        error("Could not locate repository root (settings.gradle.kts) from ${startDir.absolutePath}")
    }

    /** Resolve `<repoRoot>/<moduleDir>/src/<sourceSet>/kotlin/<packagePath>`. */
    fun resolvePackageDir(
        moduleDir: String,
        packageName: String,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
    ): File {
        val packageRel = packageName.trim().replace('.', File.separatorChar)
        val dir = File(repoRoot, "$moduleDir/src/$sourceSet/kotlin/$packageRel")
        check(dir.isDirectory) {
            "Package directory not found: ${dir.absolutePath} (module=$moduleDir, package=$packageName, sourceSet=$sourceSet)"
        }
        return dir
    }

    /** List all `.kt` files in [packageName] under [moduleDir], sorted deterministically by path. */
    fun listPackageFiles(
        moduleDir: String,
        packageName: String,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
    ): List<File> {
        if (moduleDir == "app" && sourceSet == "main" && packageName.startsWith("app.linkpoint.viewer.")) {
            val crossModule = listPackageFilesAcrossModules(
                packageName = packageName,
                includeSubpackages = includeSubpackages,
                sourceSet = sourceSet,
                repoRoot = repoRoot,
            )
            if (crossModule.isNotEmpty()) return crossModule
        }
        return listSingleModulePackageFiles(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot)
    }

    private fun listSingleModulePackageFiles(
        moduleDir: String,
        packageName: String,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
    ): List<File> {
        val dir = resolvePackageDir(moduleDir, packageName, sourceSet, repoRoot)
        val key = PackageCacheKey(dir.canonicalPath, includeSubpackages)
        return packageFilesCache.computeIfAbsent(key) {
            val sequence = if (includeSubpackages) {
                dir.walkTopDown().filter { it.isFile && it.extension == "kt" }
            } else {
                (dir.listFiles()?.asSequence() ?: emptySequence()).filter { it.isFile && it.extension == "kt" }
            }
            sequence.sortedBy { it.relativeTo(dir).invariantSeparatorsPath }.toList()
        }
    }

    /**
     * Read and concatenate all `.kt` files in [packageName] under [moduleDir],
     * or only the file(s) declaring [symbolName] when [symbolName] is provided.
     */
    fun readPackageSource(
        moduleDir: String,
        packageName: String,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
        symbolName: String? = null,
    ): String {
        if (moduleDir == "app" && sourceSet == "main" && packageName.startsWith("app.linkpoint.viewer.")) {
            return readPackageSourceAcrossModules(
                packageName = packageName,
                includeSubpackages = includeSubpackages,
                sourceSet = sourceSet,
                repoRoot = repoRoot,
                symbolName = symbolName,
            )
        }
        if (symbolName != null) {
            return readSymbolSource(moduleDir, packageName, symbolName, includeSubpackages, sourceSet, repoRoot)
        }
        val files = listSingleModulePackageFiles(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot)
        check(files.isNotEmpty()) {
            "No Kotlin source files found in $moduleDir ($packageName)"
        }
        val dir = resolvePackageDir(moduleDir, packageName, sourceSet, repoRoot)
        val key = PackageCacheKey(dir.canonicalPath, includeSubpackages)
        packageSourceCache[key]?.get()?.let { return it }
        val joined = joinSources(files.map { readFileCached(it) })
        packageSourceCache[key] = SoftReference(joined)
        return joined
    }

    /** Read and concatenate all `.kt` files across multiple `(moduleDir to packageName)` scopes. */
    fun readPackageSources(
        vararg scopes: Pair<String, String>,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
    ): String {
        require(scopes.isNotEmpty()) { "At least one (moduleDir to packageName) scope is required" }
        return joinSources(
            scopes.map { (moduleDir, packageName) ->
                readPackageSource(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot)
            },
        )
    }

    /**
     * Read all `.kt` files in `(moduleDir, packageName)` that declare [symbolName]
     * (`class`, `interface`, `object`, `fun`, `val`, `var`, or `typealias`).
     */
    fun readSymbolSource(
        moduleDir: String,
        packageName: String,
        symbolName: String,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
    ): String {
        val declRegex = declarationRegex(symbolName)
        val packageRel = packageName.trim().replace('.', File.separatorChar)
        val primaryExists = File(repoRoot, "$moduleDir/src/$sourceSet/kotlin/$packageRel").isDirectory
        val files = if (primaryExists) {
            listPackageFiles(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot)
        } else {
            emptyList()
        }
        val matches = files.filter { file ->
            declRegex.containsMatchIn(readMaskedCached(file))
        }
        if (matches.isNotEmpty()) {
            return joinSources(matches.map { readFileCached(it) })
        }
        if (moduleDir == "app" && sourceSet == "main") {
            return readSymbolSourceAcrossModules(
                packageName = packageName,
                symbolName = symbolName,
                includeSubpackages = includeSubpackages,
                sourceSet = sourceSet,
                repoRoot = repoRoot,
            )
        }
        if (!primaryExists) {
            val _ = resolvePackageDir(moduleDir, packageName, sourceSet, repoRoot)
        }
        error("Symbol '$symbolName' not declared in $moduleDir ($packageName, includeSubpackages=$includeSubpackages)")
    }

    /**
     * Extract the full declaration block for [symbolName] from `(moduleDir, packageName)`.
     * Uses [KotlinSourceMasking] so braces inside comments and string literals do not skew matching.
     */
    fun readDeclarationBlock(
        moduleDir: String,
        packageName: String,
        symbolName: String,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
    ): String {
        val declRegex = declarationRegex(symbolName)
        val packageRel = packageName.trim().replace('.', File.separatorChar)
        val primaryExists = File(repoRoot, "$moduleDir/src/$sourceSet/kotlin/$packageRel").isDirectory
        val files = if (primaryExists) {
            listPackageFiles(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot)
        } else {
            emptyList()
        }
        for (file in files) {
            val masked = readMaskedCached(file)
            val match = declRegex.find(masked) ?: continue
            val raw = readFileCached(file)
            return extractBlockFrom(raw, masked, match.range.first)
        }
        if (moduleDir == "app" && sourceSet == "main") {
            val acrossFiles = listPackageFilesAcrossModules(
                packageName = packageName,
                includeSubpackages = includeSubpackages,
                sourceSet = sourceSet,
                repoRoot = repoRoot,
            )
            for (file in acrossFiles) {
                val masked = readMaskedCached(file)
                val match = declRegex.find(masked) ?: continue
                val raw = readFileCached(file)
                return extractBlockFrom(raw, masked, match.range.first)
            }
        }
        if (!primaryExists) {
            val _ = resolvePackageDir(moduleDir, packageName, sourceSet, repoRoot)
        }
        error("Declaration '$symbolName' not found in $moduleDir ($packageName, includeSubpackages=$includeSubpackages)")
    }

    /**
     * Return all Android modules declared in `settings.gradle.kts`, ordered with
     * [DEFAULT_ANDROID_MODULES] first followed by any newly added modules.
     */
    fun androidModules(repoRoot: File = findRepoRoot()): List<String> {
        val key = repoRoot.canonicalPath
        return androidModulesCache.computeIfAbsent(key) {
            val settingsFile = File(repoRoot, "settings.gradle.kts")
            val discovered = if (settingsFile.isFile) {
                val excluded = setOf("core", "mockgrid", "wear-contract", "macrobenchmark")
                settingsIncludeRegex.findAll(settingsFile.readText(Charsets.UTF_8))
                    .map { it.groupValues[1] }
                    .filter { it !in excluded }
                    .toList()
            } else {
                emptyList()
            }
            (DEFAULT_ANDROID_MODULES + discovered).distinct()
        }
    }

    /**
     * List all `.kt` files in [packageName] across [modules], sorted deterministically
     * by repo-relative path. Modules that do not contain [packageName] are skipped.
     */
    fun listPackageFilesAcrossModules(
        packageName: String,
        modules: List<String>? = null,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
    ): List<File> {
        val searchModules = modules ?: androidModules(repoRoot)
        val packageRel = packageName.trim().replace('.', File.separatorChar)
        return searchModules
            .asSequence()
            .filter { moduleDir ->
                File(repoRoot, "$moduleDir/src/$sourceSet/kotlin/$packageRel").isDirectory
            }
            .flatMap { moduleDir ->
                listSingleModulePackageFiles(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot).asSequence()
            }
            .sortedBy { it.relativeTo(repoRoot).invariantSeparatorsPath }
            .toList()
    }

    /**
     * Read and concatenate all `.kt` files in [packageName] across [modules],
     * or only the file(s) declaring [symbolName] when [symbolName] is provided.
     * Modules that do not contain [packageName] are skipped.
     */
    fun readPackageSourceAcrossModules(
        packageName: String,
        modules: List<String>? = null,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
        symbolName: String? = null,
    ): String {
        if (symbolName != null) {
            return readSymbolSourceAcrossModules(packageName, symbolName, modules, includeSubpackages, sourceSet, repoRoot)
        }
        val searchModules = modules ?: androidModules(repoRoot)
        val cacheKey = "${repoRoot.canonicalPath}|$sourceSet|$includeSubpackages|$packageName|${searchModules.joinToString(",")}"
        multiModulePackageSourceCache[cacheKey]?.get()?.let { return it }
        val files = listPackageFilesAcrossModules(packageName, searchModules, includeSubpackages, sourceSet, repoRoot)
        check(files.isNotEmpty()) {
            "No Kotlin source files found in $packageName across modules $searchModules"
        }
        val joined = joinSources(files.map { readFileCached(it) })
        multiModulePackageSourceCache[cacheKey] = SoftReference(joined)
        return joined
    }

    /**
     * Read all `.kt` files across [modules] in [packageName] that declare [symbolName].
     */
    fun readSymbolSourceAcrossModules(
        packageName: String,
        symbolName: String,
        modules: List<String>? = null,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
    ): String {
        val searchModules = modules ?: androidModules(repoRoot)
        val declRegex = declarationRegex(symbolName)
        val files = listPackageFilesAcrossModules(packageName, searchModules, includeSubpackages, sourceSet, repoRoot)
        val matches = files.filter { file ->
            declRegex.containsMatchIn(readMaskedCached(file))
        }
        check(matches.isNotEmpty()) {
            "Symbol '$symbolName' not declared in $packageName across modules $searchModules (includeSubpackages=$includeSubpackages)"
        }
        return joinSources(matches.map { readFileCached(it) })
    }

    /**
     * Resolve one production source file across all Android modules declared in `settings.gradle.kts`.
     * Accepts paths relative to the repo root, `<module>/`, or `<module>/src/main/kotlin/`.
     */
    @JvmOverloads
    fun resolveAppSourceFile(
        relativePath: String,
        repoRoot: File = findRepoRoot(),
    ): File {
        val canonicalRoot = repoRoot.canonicalFile
        val normalized = relativePath.trimStart('/')
        val withoutAppPrefix = normalized.removePrefix("app/")
        val modules = androidModules(canonicalRoot)
        val candidates = buildList {
            add(File(canonicalRoot, normalized))
            for (module in modules) {
                add(File(canonicalRoot, "$module/$normalized"))
                add(File(canonicalRoot, "$module/src/main/kotlin/$normalized"))
                if (withoutAppPrefix != normalized) {
                    add(File(canonicalRoot, "$module/$withoutAppPrefix"))
                    add(File(canonicalRoot, "$module/src/main/kotlin/$withoutAppPrefix"))
                }
            }
            add(File(normalized))
            add(File("src/main/kotlin/$normalized"))
        }
        return candidates.firstOrNull { it.isFile }?.canonicalFile
            ?: error("resolveAppSourceFile: cannot resolve $relativePath across modules $modules from ${File(".").absolutePath}")
    }

    /**
     * Resolve the primary `:app` `AndroidManifest.xml`, always checking
     * `<repoRoot>/app/src/main/AndroidManifest.xml` before module-local fallback paths.
     */
    @JvmOverloads
    fun resolveAppManifestFile(repoRoot: File = findRepoRoot()): File {
        val canonicalRoot = repoRoot.canonicalFile
        val candidates = listOf(
            File(canonicalRoot, "app/src/main/AndroidManifest.xml"),
            File("../app/src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
            File("src/main/AndroidManifest.xml"),
        )
        return candidates.firstOrNull { it.isFile }?.canonicalFile
            ?: error("resolveAppManifestFile: cannot locate app/src/main/AndroidManifest.xml from ${canonicalRoot.absolutePath}")
    }

    /**
     * Read one production source file by path relative to the repo root,
     * `<module>/`, or `<module>/src/main/kotlin/` across all Android modules.
     */
    @JvmOverloads
    fun readAppSource(
        relativePath: String,
        repoRoot: File = findRepoRoot(),
    ): String = readFileCached(resolveAppSourceFile(relativePath, repoRoot))

    /** Clear in-memory caches (for unit tests). */
    fun clearCache() {
        packageFilesCache.clear()
        androidModulesCache.clear()
        fileTextCache.clear()
        maskedTextCache.clear()
        packageSourceCache.clear()
        multiModulePackageSourceCache.clear()
        cachedRepoRoot = null
    }

    private fun readFileCached(file: File): String {
        fileTextCache[file.canonicalPath]?.get()?.let { return it }
        val text = file.readText(Charsets.UTF_8)
        fileTextCache[file.canonicalPath] = SoftReference(text)
        return text
    }

    private fun readMaskedCached(file: File): String {
        maskedTextCache[file.canonicalPath]?.get()?.let { return it }
        val masked = KotlinSourceMasking.maskCommentsAndStrings(readFileCached(file))
        maskedTextCache[file.canonicalPath] = SoftReference(masked)
        return masked
    }

    /** Join with a pre-sized builder: joinToString's doubling growth peaks at ~3x the result. */
    private fun joinSources(texts: List<String>): String {
        if (texts.size == 1) {
            return texts[0]
        }
        val total = texts.sumOf { it.length } + texts.size - 1
        val builder = StringBuilder(total)
        texts.forEachIndexed { index, text ->
            if (index > 0) {
                builder.append('\n')
            }
            builder.append(text)
        }
        return builder.toString()
    }

    private fun declarationRegex(symbolName: String): Regex {
        val escaped = Regex.escape(symbolName)
        return Regex(
            """\b(?:class|interface|object|fun|val|var|typealias)\s+(?:<[^>\n]+>\s+)?(?:[A-Za-z_]\w*(?:<[^>\n]+>)?\.\s*)?$escaped\b(?!\s*\.)""",
        )
    }

    private fun extractBlockFrom(raw: String, masked: String, matchStart: Int): String {
        val lineStart = raw.lastIndexOf('\n', matchStart).let { if (it < 0) 0 else it + 1 }
        val n = masked.length
        var i = matchStart
        var parenDepth = 0
        var braceIndex = -1
        var eqIndex = -1

        while (i < n) {
            when (masked[i]) {
                '(' -> parenDepth++

                ')' -> if (parenDepth > 0) parenDepth--

                '{' -> if (parenDepth == 0) {
                    braceIndex = i
                    break
                }

                '=' -> if (parenDepth == 0 && i + 1 < n && masked[i + 1] != '=' && eqIndex < 0) {
                    eqIndex = i
                }

                '\n' -> if (parenDepth == 0 && eqIndex >= 0 && i > eqIndex) {
                    val nextLineStart = i + 1
                    if (nextLineStart < n && !masked[nextLineStart].isWhitespace() && masked[nextLineStart] != '.') {
                        return raw.substring(lineStart, i)
                    }
                }
            }
            i++
        }

        if (braceIndex < 0) {
            return raw.substring(lineStart, i)
        }

        var depth = 0
        var j = braceIndex
        while (j < n) {
            when (masked[j]) {
                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) {
                        return raw.substring(lineStart, j + 1)
                    }
                }
            }
            j++
        }
        return raw.substring(lineStart)
    }
}
