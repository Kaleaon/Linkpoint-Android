package app.linkpoint.viewer.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Automated localization regression guardrail enforced in `:app:testDebugUnitTest` and CI.
 *
 * Verifies:
 * 1. `ui-string-localization-coverage` across all Compose UI files stays >= 95%
 *    (keeping technical/debug tokens and non-alphabetic symbols explicitly exempt).
 * 2. Model-layer enums/status types (`RenderEngineBackend`, `RenderBackendProbe`) use
 *    `@StringRes` IDs and typed `RenderFallbackReason` instead of hardcoded English prose.
 * 3. Core surfaces (`Root`, `GraphicsSettingsSection`, `WorldGesturesSheet`, and
 *    `render_fallback_banner` in `WorldScreen`) resolve labels via `stringResource` /
 *    `pluralStringResource` and debug builds enable `isPseudoLocalesEnabled = true` (`en-rXA`).
 * 4. Domain resource files (`strings_shell.xml`, `strings_world.xml`, `strings_settings.xml`,
 *    `strings_social.xml`, `strings_commerce.xml`) are well-formed, duplicate-free, use
 *    numbered positional format arguments (`%1$s`, `%1$d`), and define both `one` and `other`
 *    for every `<plurals>` entry.
 */
class UiLocalizationCoverageTest {

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }

    private val exemptExactTokens = setOf(
        "L$", "FPS", "HUD", "GLES", "PBR", "UUID", "SLURL", "MCP", "AO", "RLVa",
        "EEP", "BOM", "LSL", "LOD", "VRAM", "RGB", "XYZ", "X", "Y", "Z", "W",
        "2D", "3D", "360°", "UI", "IM", "ID", "IP", "URL", "HTTP", "HTTPS",
        "UDP", "TCP", "DNS", "API", "JSON", "GLSL", "GLB", "DAE", "PNG", "JPEG",
        "J2K", "WAV", "OGG", "BVH", "ANIM", "COLLADA", "glTF", "MFA", "TOTP",
        "1x", "2x", "4x", "MS", "KB", "MB", "GB", "Hz", "dB", "m", "km", "s",
        "A", "B", "C", "D", "L1", "L2", "R1", "R2", "LB", "RB", "LT", "RT",
        "D-Pad", "L3", "R3", "Start", "Select",
    )

    private val exemptUnits = setOf(
        "m", "s", "ms", "px", "dp", "KB", "MB", "GB", "FPS", "Hz", "dB", "x", "X", "Y", "Z", "L",
    )

    private fun extractLiteralOnlyText(rawKotlinString: String): Pair<String, Boolean> {
        val sb = StringBuilder()
        var hasInterpolation = false
        var i = 0
        while (i < rawKotlinString.length) {
            val ch = rawKotlinString[i]
            if (ch == '\\' && i + 1 < rawKotlinString.length) {
                i += 2
                continue
            }
            if (ch == '$') {
                if (i + 1 < rawKotlinString.length && rawKotlinString[i + 1] == '{') {
                    hasInterpolation = true
                    var depth = 1
                    var j = i + 2
                    var inStr = false
                    while (j < rawKotlinString.length && depth > 0) {
                        val c = rawKotlinString[j]
                        if (inStr) {
                            if (c == '\\') {
                                j += 2
                                continue
                            }
                            if (c == '"') inStr = false
                        } else {
                            if (c == '"') inStr = true
                            else if (c == '{') depth++
                            else if (c == '}') depth--
                        }
                        j++
                    }
                    i = j
                    continue
                } else if (i + 1 < rawKotlinString.length && (rawKotlinString[i + 1].isLetter() || rawKotlinString[i + 1] == '_')) {
                    hasInterpolation = true
                    var j = i + 1
                    while (j < rawKotlinString.length && (rawKotlinString[j].isLetterOrDigit() || rawKotlinString[j] == '_')) {
                        j++
                    }
                    i = j
                    continue
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString().trim() to hasInterpolation
    }

    private fun isNonExemptEnglishLiteral(rawKotlinString: String): Boolean {
        val (litText, hasInterp) = extractLiteralOnlyText(rawKotlinString)
        if (litText.isEmpty() || litText in exemptExactTokens) return false
        val words = Regex("[A-Za-z]+").findAll(litText).map { it.value }.toList()
        if (words.isEmpty()) return false
        if (hasInterp && words.all { it in exemptUnits }) return false
        return true
    }

    @Test
    fun composeUiStringLocalizationCoverageMeetsTarget() {
        val uiDir = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui")
        assertTrue("UI directory must exist: ${uiDir.path}", uiDir.isDirectory)

        val ktFiles = uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.path }
            .toList()
        assertTrue("Expected Compose UI files under ${uiDir.path}", ktFiles.size >= 55)

        val textCallRegex = Regex("""(?<![A-Za-z0-9_])Text\s*\(\s*(?:text\s*=\s*)?"((?:[^"\\]|\\.)*)"""")
        val localizedCallRegex = Regex("""\b(?:stringResource|pluralStringResource)\s*\(""")

        var localizedCount = 0
        var hardcodedEnglishCount = 0
        val offenders = mutableListOf<String>()

        for (file in ktFiles) {
            val src = file.readText()
            localizedCount += localizedCallRegex.findAll(src).count()
            for (match in textCallRegex.findAll(src)) {
                val raw = match.groupValues[1]
                if (isNonExemptEnglishLiteral(raw)) {
                    hardcodedEnglishCount++
                    if (offenders.size < 15) {
                        offenders += "${file.name}: \"$raw\""
                    }
                }
            }
        }

        val total = localizedCount + hardcodedEnglishCount
        assertTrue("Expected localized string calls across UI files", total > 0)
        val coverage = localizedCount.toDouble() / total.toDouble()

        assertTrue(
            "UI string localization coverage dropped to ${"%.2f".format(coverage * 100.0)}% " +
                "($localizedCount / $total; $hardcodedEnglishCount hardcoded English Text literals). " +
                "Minimum required is 95.00%. Sample offenders: $offenders",
            coverage >= 0.95,
        )
    }

    @Test
    fun modelLayerUsesStringResAndSealedRenderFallbackReason() {
        val engineSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/world/WorldRenderEngine.kt").readText()
        assertTrue("RenderEngineBackend must expose @StringRes displayNameRes", engineSrc.contains("displayNameRes: Int"))
        assertTrue("RenderEngineBackend must expose @StringRes subtitleRes", engineSrc.contains("subtitleRes: Int"))
        assertTrue("WorldRenderEngine must annotate resource IDs with @StringRes", engineSrc.contains("StringRes"))
        assertFalse(
            "RenderEngineBackend must not embed raw English summary prose",
            engineSrc.contains("Physically based PBR materials"),
        )

        val probeSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/world/RenderBackendProbe.kt").readText()
        assertTrue("RenderBackendProbe must define sealed RenderFallbackReason", probeSrc.contains("sealed interface RenderFallbackReason"))
        assertTrue("RenderFallbackReason must include GlesVersionTooLow", probeSrc.contains("data class GlesVersionTooLow("))
        assertTrue("RenderFallbackReason must include FilamentInitFailed", probeSrc.contains("data class FilamentInitFailed("))
        assertFalse(
            "RenderBackendProbe must not embed raw English GLES fallback sentences",
            probeSrc.contains("This device reports OpenGL ES"),
        )
        assertFalse(
            "RenderBackendProbe must not embed raw English Filament init failure sentences",
            probeSrc.contains("Filament could not initialize on this GPU"),
        )
    }

    @Test
    fun coreSurfacesUseStringResourcesAndDebugEnablesPseudoLocales() {
        val rootSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").readText()
        assertTrue("Root Tab enum must expose @StringRes labelRes", rootSrc.contains("val labelRes: Int"))
        assertTrue("Root must resolve strings via stringResource", rootSrc.contains("stringResource("))

        val graphicsSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/GraphicsSettingsSection.kt").readText()
        assertTrue("GraphicsSettingsSection must resolve engine.displayNameRes", graphicsSrc.contains("stringResource(engine.displayNameRes)"))
        assertTrue("GraphicsSettingsSection must resolve engine.subtitleRes", graphicsSrc.contains("stringResource(engine.subtitleRes)"))
        assertTrue("GraphicsSettingsSection must format RenderFallbackReason via formatLocalized", graphicsSrc.contains("fallbackReason.formatLocalized()"))

        val gesturesSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/WorldGesturesSheet.kt").readText()
        assertTrue("WorldGesturesSheet must use pluralStringResource", gesturesSrc.contains("pluralStringResource("))
        assertTrue("WorldGesturesSheet must use stringResource", gesturesSrc.contains("stringResource("))

        val worldSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt").readText()
        assertTrue("WorldScreen must define RenderFallbackReason.formatLocalized", worldSrc.contains("fun RenderFallbackReason.formatLocalized()"))
        assertTrue("WorldScreen fallback banner must format fallbackReason via stringResource", worldSrc.contains("R.string.render_fallback_running_gles"))
        assertFalse(
            "WorldScreen fallback banner must not hardcode raw English fallback sentence",
            worldSrc.contains("Running on OpenGL ES (\${renderBackendStatus.detectedGlesLabel})."),
        )

        val gradleSrc = resolveAppFile("build.gradle.kts").readText()
        assertTrue("Debug buildType must enable pseudolocales (en-rXA)", gradleSrc.contains("isPseudoLocalesEnabled = true"))
    }

    @Test
    fun domainStringResourcesAreValidPositionalAndCompletePlurals() {
        val valuesDir = resolveAppFile("src/main/res/values")
        val domainFiles = listOf(
            "strings_shell.xml",
            "strings_world.xml",
            "strings_settings.xml",
            "strings_social.xml",
            "strings_commerce.xml",
        )
        val allXmlFiles = listOf("strings.xml") + domainFiles

        val factory = DocumentBuilderFactory.newInstance()
        val seenKeys = mutableMapOf<String, String>()
        val unnumberedFormatRegex = Regex("""(?<!%)%(?!%|\d+\$)[sdfoxegac]""")

        var totalStrings = 0
        var totalPlurals = 0

        for (fileName in allXmlFiles) {
            val xmlFile = File(valuesDir, fileName)
            assertTrue("Expected string resource file: ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                val name = node.getAttribute("name")
                assertTrue("Resource in $fileName must have a name", name.isNotBlank())
                val keyId = "${node.tagName}:$name"
                val prev = seenKeys.put(keyId, fileName)
                assertTrue("Duplicate resource $keyId in $prev and $fileName", prev == null)

                when (node.tagName) {
                    "string" -> {
                        totalStrings++
                        val text = node.textContent ?: ""
                        if (fileName != "strings.xml" && node.getAttribute("formatted") != "false") {
                            assertFalse(
                                "Unnumbered format specifier in $fileName/$name: \"$text\"",
                                unnumberedFormatRegex.containsMatchIn(text),
                            )
                        }
                    }
                    "plurals" -> {
                        totalPlurals++
                        val items = node.getElementsByTagName("item")
                        val quantities = mutableSetOf<String>()
                        for (j in 0 until items.length) {
                            val item = items.item(j) as Element
                            quantities += item.getAttribute("quantity")
                            val text = item.textContent ?: ""
                            if (fileName != "strings.xml") {
                                assertFalse(
                                    "Unnumbered format specifier in plurals $fileName/$name: \"$text\"",
                                    unnumberedFormatRegex.containsMatchIn(text),
                                )
                            }
                        }
                        assertTrue("Plurals $fileName/$name must define 'one' quantity", "one" in quantities)
                        assertTrue("Plurals $fileName/$name must define 'other' quantity", "other" in quantities)
                    }
                }
            }
        }

        assertTrue("Expected >= 400 extracted strings across domain XML files (found $totalStrings)", totalStrings >= 400)
        assertTrue("Expected >= 5 plurals entries across XML files (found $totalPlurals)", totalPlurals >= 5)
    }
}
