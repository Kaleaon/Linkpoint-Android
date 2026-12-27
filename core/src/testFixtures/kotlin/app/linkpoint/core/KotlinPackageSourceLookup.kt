package app.linkpoint.core

import java.io.File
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
    private val fileTextCache = ConcurrentHashMap<String, String>()
    private val maskedTextCache = ConcurrentHashMap<String, String>()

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
        if (symbolName != null) {
            return readSymbolSource(moduleDir, packageName, symbolName, includeSubpackages, sourceSet, repoRoot)
        }
        val files = listPackageFiles(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot)
        check(files.isNotEmpty()) {
            "No Kotlin source files found in $moduleDir ($packageName)"
        }
        return files.joinToString("\n") { readFileCached(it) }
    }

    /** Read and concatenate all `.kt` files across multiple `(moduleDir to packageName)` scopes. */
    fun readPackageSources(
        vararg scopes: Pair<String, String>,
        includeSubpackages: Boolean = false,
        sourceSet: String = "main",
        repoRoot: File = findRepoRoot(),
    ): String {
        require(scopes.isNotEmpty()) { "At least one (moduleDir to packageName) scope is required" }
        return scopes.joinToString("\n") { (moduleDir, packageName) ->
            readPackageSource(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot)
        }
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
        val files = listPackageFiles(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot)
        val matches = files.filter { file ->
            declRegex.containsMatchIn(readMaskedCached(file))
        }
        check(matches.isNotEmpty()) {
            "Symbol '$symbolName' not declared in $moduleDir ($packageName, includeSubpackages=$includeSubpackages)"
        }
        return matches.joinToString("\n") { readFileCached(it) }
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
        val files = listPackageFiles(moduleDir, packageName, includeSubpackages, sourceSet, repoRoot)
        for (file in files) {
            val masked = readMaskedCached(file)
            val match = declRegex.find(masked) ?: continue
            val raw = readFileCached(file)
            return extractBlockFrom(raw, masked, match.range.first)
        }
        error("Declaration '$symbolName' not found in $moduleDir ($packageName, includeSubpackages=$includeSubpackages)")
    }

    /**
     * Read one app production source file by path relative to the repo root,
     * `app/`, or `app/src/main/kotlin/` (legacy contract tests pass both forms).
     */
    fun readAppSource(relativePath: String): String {
        val repoRoot = findRepoRoot()
        val candidates =
            listOf(
                File(relativePath),
                File("app/$relativePath"),
                File("app/src/main/kotlin/$relativePath"),
                File("src/main/kotlin/$relativePath"),
                File("../app/src/main/kotlin/$relativePath"),
                File(repoRoot, relativePath),
                File(repoRoot, "app/$relativePath"),
                File(repoRoot, "app/src/main/kotlin/$relativePath"),
            )
        val file =
            candidates.firstOrNull { it.isFile }
                ?: error("readAppSource: cannot resolve $relativePath from ${File(".").absolutePath}")
        return readFileCached(file)
    }

    /** Clear in-memory caches (for unit tests). */
    fun clearCache() {
        packageFilesCache.clear()
        fileTextCache.clear()
        maskedTextCache.clear()
        cachedRepoRoot = null
    }

    private fun readFileCached(file: File): String = fileTextCache.computeIfAbsent(file.canonicalPath) { file.readText(Charsets.UTF_8) }

    private fun readMaskedCached(file: File): String = maskedTextCache.computeIfAbsent(file.canonicalPath) {
        KotlinSourceMasking.maskCommentsAndStrings(readFileCached(file))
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
