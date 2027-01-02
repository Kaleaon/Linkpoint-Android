package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.KotlinPackageSourceLookup
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.File

abstract class LookTokenAndControlContractTestBase {

    protected fun resolveAppDir(): File = listOf(File("."), File("app"), File("../app"))
        .firstOrNull { File(it, "src/main/design-tokens/skin-contracts.v1.json").isFile }
        ?: error("Could not locate app module from ${File(".").absolutePath}")

    protected fun loadSkinContractsRoot(): JsonObject {
        val file = File(resolveAppDir(), "src/main/design-tokens/skin-contracts.v1.json")
        assertTrue("Expected checked-in skin-contracts.v1.json at ${file.path}", file.isFile)
        val raw = file.inputStream().use { it.readBytes().toString(Charsets.UTF_8) }
        return Json.parseToJsonElement(raw).jsonObject
    }

    protected fun loadCanonicalTokensRoot(): JsonObject {
        val file = File(resolveAppDir(), "src/main/design-tokens/canonical-tokens.json")
        assertTrue("Expected checked-in canonical-tokens.json at ${file.path}", file.isFile)
        val raw = file.inputStream().use { it.readBytes().toString(Charsets.UTF_8) }
        return Json.parseToJsonElement(raw).jsonObject
    }

    protected fun resolveRepoRoot(): File = listOf(File("."), File(".."))
        .firstOrNull { File(it, "tools/ci/ui_token_exemption_manifest.json").isFile }
        ?: error("Could not locate repository root containing tools/ci/ui_token_exemption_manifest.json from ${File(".").absolutePath}")

    protected fun resolveUiDirs(): List<File> {
        val repoRoot = resolveRepoRoot()
        val manifestFile = File(repoRoot, "tools/ci/ui_token_exemption_manifest.json")
        val rawJson = manifestFile.inputStream().use { it.readBytes().toString(Charsets.UTF_8) }
        val roots = Json.parseToJsonElement(rawJson)
            .jsonObject
            .getValue("ui_kotlin_source_roots")
            .jsonArray
            .map { it.jsonPrimitive.content }
        return roots.map { relRoot ->
            val dir = File(repoRoot, relRoot)
            check(dir.isDirectory) {
                "Could not locate UI Kotlin source root '$relRoot' declared in tools/ci/ui_token_exemption_manifest.json from ${repoRoot.absolutePath}"
            }
            dir
        }
    }

    protected fun readAppSource(relPath: String): String {
        val file = File(resolveAppDir(), relPath)
        if (file.name == "WorldScreen.kt" || file.name == "AppearancePicker.kt" || file.name == "ChatScreen.kt") {
            return KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        }
        return KotlinPackageSourceLookup.readAppSource(relPath)
    }

    protected fun loadSkinContractsSurfaceTreatments(): Map<NavChrome, SurfaceTreatment> {
        val root = loadSkinContractsRoot()
        val navChromeArray = root.getValue("navChrome").jsonArray
        val result = linkedMapOf<NavChrome, SurfaceTreatment>()
        for (elem in navChromeArray) {
            val entry = elem.jsonObject
            val chrome = NavChrome.valueOf(entry.getValue("name").jsonPrimitive.content)
            val treatment = SurfaceTreatment.valueOf(entry.getValue("surfaceTreatment").jsonPrimitive.content)
            val previous = result.put(chrome, treatment)
            assertNull("Duplicate navChrome entry '$chrome' in skin-contracts.v1.json", previous)
        }
        return result
    }

    protected fun loadCanonicalShadowPolicies(): Map<String, ShadowPolicy> {
        val root = loadCanonicalTokensRoot()
        val schemaVersion = root.getValue("schemaVersion").jsonPrimitive.content.toIntOrNull()
        assertEquals(
            "canonical-tokens.json must use schemaVersion 7",
            7,
            schemaVersion,
        )
        val layouts = root.getValue("layouts").jsonArray
        val result = linkedMapOf<String, ShadowPolicy>()
        for (elem in layouts) {
            val entry = elem.jsonObject
            val key = entry.getValue("androidKey").jsonPrimitive.content
            val policy = ShadowPolicy.valueOf(entry.getValue("shadowPolicy").jsonPrimitive.content)
            result[key] = policy
        }
        return result
    }

    protected fun findRawInteractiveSurfaceViolations(relPath: String, source: String): List<String> {
        val codeOnly = stripCommentsAndStringBodies(source)
        val surfaceCallPattern = Regex("""(?<![A-Za-z0-9_.])Surface\s*\(""")
        val interactiveArgPattern = Regex("""\b(onClick|selected|checked|onCheckedChange)\s*=""")
        val violations = mutableListOf<String>()
        var searchIndex = 0
        while (searchIndex < codeOnly.length) {
            val match = surfaceCallPattern.find(codeOnly, searchIndex) ?: break
            val argsStart = match.range.last + 1
            val topLevelArgs = StringBuilder()
            var parenDepth = 1
            var braceDepth = 0
            var bracketDepth = 0
            var i = argsStart
            while (i < codeOnly.length && parenDepth > 0) {
                val c = codeOnly[i]
                when (c) {
                    '(' -> parenDepth++

                    ')' -> parenDepth--

                    '{' -> braceDepth++

                    '}' -> if (braceDepth > 0) braceDepth--

                    '[' -> bracketDepth++

                    ']' -> if (bracketDepth > 0) bracketDepth--

                    else -> if (parenDepth == 1 && braceDepth == 0 && bracketDepth == 0) {
                        topLevelArgs.append(c)
                    }
                }
                i++
            }
            val interactiveMatch = interactiveArgPattern.find(topLevelArgs)
            if (interactiveMatch != null) {
                val lineNumber = 1 + codeOnly.take(match.range.first).count { it == '\n' }
                violations += "$relPath:$lineNumber: raw interactive Surface(${interactiveMatch.groupValues[1]} = ...)"
            }
            searchIndex = argsStart
        }
        return violations
    }

    protected fun stripCommentsAndStringBodies(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                c == '/' && next == '/' -> {
                    i += 2
                    while (i < n && source[i] != '\n') {
                        i++
                    }
                }

                c == '/' && next == '*' -> {
                    var depth = 1
                    i += 2
                    while (i < n && depth > 0) {
                        val cur = source[i]
                        val nxt = if (i + 1 < n) source[i + 1] else '\u0000'
                        when {
                            cur == '/' && nxt == '*' -> {
                                depth++
                                i += 2
                            }

                            cur == '*' && nxt == '/' -> {
                                depth--
                                i += 2
                            }

                            else -> {
                                if (cur == '\n') out.append('\n')
                                i++
                            }
                        }
                    }
                }

                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append("\"\"")
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            i += 3
                            break
                        }
                        if (source[i] == '\n') out.append('\n')
                        i++
                    }
                }

                c == '"' -> {
                    out.append("\"\"")
                    i++
                    while (i < n) {
                        val cur = source[i]
                        if (cur == '\\' && i + 1 < n) {
                            i += 2
                        } else if (cur == '"') {
                            i++
                            break
                        } else {
                            if (cur == '\n') out.append('\n')
                            i++
                        }
                    }
                }

                c == '\'' -> {
                    out.append("''")
                    i++
                    while (i < n) {
                        val cur = source[i]
                        if (cur == '\\' && i + 1 < n) {
                            i += 2
                        } else if (cur == '\'') {
                            i++
                            break
                        } else {
                            i++
                        }
                    }
                }

                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    protected fun findHardcodedEmphasisBorderWidthViolations(
        relPath: String,
        source: String,
    ): List<String> {
        val codeOnly = stripCommentsAndStringBodies(source)
        val borderCallPattern = Regex("""(?<![A-Za-z0-9_])(themedBorder|borderStroke)\s*\(""")
        val dpLiteralPattern = Regex("""\b(\d+(?:\.\d+)?)\.dp\b""")
        val violations = mutableListOf<String>()
        var searchIndex = 0
        while (searchIndex < codeOnly.length) {
            val match = borderCallPattern.find(codeOnly, searchIndex) ?: break
            val callName = match.groupValues[1]
            val argsStart = match.range.last + 1
            var parenDepth = 1
            var i = argsStart
            while (i < codeOnly.length && parenDepth > 0) {
                when (codeOnly[i]) {
                    '(' -> parenDepth++
                    ')' -> parenDepth--
                }
                i++
            }
            val argsText = codeOnly.substring(argsStart, (i - 1).coerceAtLeast(argsStart))
            val withoutEmphasisHelper = stripFunctionCallSubtrees(argsText, "emphasisBorderWidth")
            val emphasisLiteral = dpLiteralPattern.findAll(withoutEmphasisHelper)
                .firstOrNull { dpMatch -> (dpMatch.groupValues[1].toDoubleOrNull() ?: 0.0) > 1.0 }
            if (emphasisLiteral != null) {
                val lineNumber = 1 + codeOnly.take(match.range.first).count { it == '\n' }
                violations += "$relPath:$lineNumber: hardcoded emphasis border width " +
                    "'${emphasisLiteral.value}' passed directly to $callName(...)"
            }
            searchIndex = argsStart
        }
        return violations
    }

    protected fun stripFunctionCallSubtrees(
        text: String,
        functionName: String,
    ): String {
        val callPattern = Regex("""(?<![A-Za-z0-9_])$functionName\s*\(""")
        val out = StringBuilder(text.length)
        var cursor = 0
        while (cursor < text.length) {
            val match = callPattern.find(text, cursor)
            if (match == null) {
                out.append(text, cursor, text.length)
                break
            }
            out.append(text, cursor, match.range.first)
            var depth = 1
            var i = match.range.last + 1
            while (i < text.length && depth > 0) {
                when (text[i]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                i++
            }
            cursor = i
        }
        return out.toString()
    }

    protected fun assertMinContrast(
        label: String,
        fg: androidx.compose.ui.graphics.Color,
        bg: androidx.compose.ui.graphics.Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ratio ${"%.2f".format(ratio)}:1 is below ${"%.1f".format(minRatio)}:1",
            ratio >= minRatio - 0.01,
        )
    }

    protected fun assertTwoColorFocusContrast(
        label: String,
        ring: androidx.compose.ui.graphics.Color,
        halo: androidx.compose.ui.graphics.Color,
        bg: androidx.compose.ui.graphics.Color,
        minRatio: Double,
    ) {
        val bestRatio = maxOf(
            ColorContrast.contrastRatio(ring, bg),
            ColorContrast.contrastRatio(halo, bg),
        )
        assertTrue(
            "$label best two-color contrast ratio ${"%.2f".format(bestRatio)}:1 is below ${"%.1f".format(minRatio)}:1",
            bestRatio >= minRatio - 0.01,
        )
    }

    protected fun extractFunctionBody(source: String, signaturePrefix: String): String {
        val sigStart = source.indexOf(signaturePrefix)
        assertTrue("Could not find $signaturePrefix in source", sigStart >= 0)
        val openBrace = source.indexOf('{', sigStart)
        assertTrue("Could not find opening brace for $signaturePrefix", openBrace >= 0)
        var depth = 0
        var i = openBrace
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(openBrace, i + 1)
                }
            }
            i++
        }
        error("Unbalanced braces for $signaturePrefix")
    }
}
