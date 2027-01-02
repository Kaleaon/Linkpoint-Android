package app.linkpoint.viewer.ui

import androidx.compose.ui.text.TextStyle
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.CombatLogEventKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchPlaceCategory
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.MeanCollisionType
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ParcelCategory
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.model.WearableCategory
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRailEasing
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.StudioLightPlacement
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.LinkService
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.host.AppViewerUiNamedResources
import app.linkpoint.viewer.input.ActionCategory
import app.linkpoint.viewer.input.GamepadPreset
import app.linkpoint.viewer.input.LeftStickMode
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.isExplicitSlimExport
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.resolveLocaleCatalogFile
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.CanonicalPalettes
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.CustomThemeCodec
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.EditableThemeToken
import app.linkpoint.viewer.theme.FeaturedDesignCombo
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.ThemeContrastPair
import app.linkpoint.viewer.theme.ThemeContrastWarning
import app.linkpoint.viewer.theme.ThemeValidationError
import app.linkpoint.viewer.theme.localizedLabelResOrNull
import app.linkpoint.viewer.theme.localizedNameResOrNull
import app.linkpoint.viewer.theme.localizedNoteResOrNull
import app.linkpoint.viewer.theme.localizedSubtitleResOrNull
import app.linkpoint.viewer.ui.components.UiAudioProfile
import app.linkpoint.viewer.ui.poser.POSER_EMOTE_OPTIONS
import app.linkpoint.viewer.ui.poser.POSER_HAND_POSE_OPTIONS
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.SnapshotSource
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.labelRes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import java.text.Bidi
import java.time.ZoneOffset
import java.util.Locale
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import app.linkpoint.viewer.labelRes as presenceLabelRes
import app.linkpoint.viewer.shortLabelRes as presenceShortLabelRes

/**
 * Automated localization regression guardrail enforced in `:app:testDebugUnitTest` and CI.
 *
 * Verifies:
 * 1. `ui-string-localization-coverage` across all Compose UI files stays >= 95%
 *    (keeping technical/debug tokens and non-alphabetic symbols explicitly exempt).
 * 2. Model-layer enums/status types (`RenderEngineBackend`, `RenderBackendProbe`) use
 *    `@StringRes` IDs and typed `RenderFallbackReason` instead of hardcoded English prose.
 * 3. Core surfaces (`Root`, `GraphicsSettingsSection`, and
 *    `render_fallback_banner` in `WorldScreen`) resolve labels via `stringResource` /
 *    `pluralStringResource` and debug builds enable `isPseudoLocalesEnabled = true` (`en-rXA`).
 * 4. Domain resource files (`strings_shell.xml`, `strings_world.xml`, `strings_settings.xml`,
 *    `strings_social.xml`, `strings_commerce.xml`) are well-formed, duplicate-free, use
 *    numbered positional format arguments (`%1$s`, `%1$d`), and define both `one` and `other`
 *    for every `<plurals>` entry.
 */
class UiLocalizationCoverageTest {
    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    private fun resolveAppFile(relativePath: String): File {
        // Production sources extracted to feature/viewer modules resolve across modules.
        if (relativePath.endsWith(".kt")) {
            return KotlinPackageSourceLookup.resolveAppSourceFile(relativePath)
        }
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../world/$relativePath"),
            File("world/$relativePath"),
            File("../viewer-host/$relativePath"),
            File("viewer-host/$relativePath"),
            File("../viewer-ui-components/$relativePath"),
            File("viewer-ui-components/$relativePath"),
            File("../feature-build-studio/$relativePath"),
            File("feature-build-studio/$relativePath"),
            File("../feature-settings/$relativePath"),
            File("feature-settings/$relativePath"),
            File("../feature-inventory/$relativePath"),
            File("feature-inventory/$relativePath"),
            File("../feature-social/$relativePath"),
            File("feature-social/$relativePath"),
            File("../feature-world-tools/$relativePath"),
            File("feature-world-tools/$relativePath"),
        )
        return candidates.firstOrNull { it.exists() } ?: File("app/$relativePath")
    }

    private fun resolveUiFile(fileName: String): File = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/$fileName")

    private fun allModuleResDirs(): List<File> = listOf(
        "app",
        "viewer-ui-components",
        "viewer-host",
        "viewer-ui-state",
        "viewer-theme",
        "feature-build-studio",
        "feature-settings",
        "feature-inventory",
        "feature-social",
        "feature-world-tools",
    ).mapNotNull { mod ->
        listOf(File("../$mod/src/main/res"), File("$mod/src/main/res")).firstOrNull { it.isDirectory }
    }.distinctBy { it.canonicalPath }

    private fun allModuleRStringNameById(): Map<Int, String> {
        val classes = listOf(
            R.string::class.java,
            app.linkpoint.viewer.uicomponents.R.string::class.java,
            app.linkpoint.viewer.host.R.string::class.java,
            app.linkpoint.viewer.uistate.R.string::class.java,
            app.linkpoint.viewer.theme.R.string::class.java,
            app.linkpoint.feature.buildstudio.R.string::class.java,
            app.linkpoint.feature.settings.R.string::class.java,
            app.linkpoint.feature.inventory.R.string::class.java,
            app.linkpoint.feature.social.R.string::class.java,
            app.linkpoint.feature.worldtools.R.string::class.java,
        )
        return buildMap {
            for (clazz in classes) {
                for (field in clazz.fields) {
                    if (field.type == Int::class.javaPrimitiveType) {
                        put(field.getInt(null), field.name)
                    }
                }
            }
        }
    }

    private fun resolveViewerHostFile(relativePath: String): File {
        val candidates = listOf(
            File("../viewer-host/$relativePath"),
            File("viewer-host/$relativePath"),
        )
        return candidates.firstOrNull { it.exists() } ?: File("viewer-host/$relativePath")
    }

    private fun readUtf8(file: File): String = Files.readString(file.toPath())

    private val exemptExactTokens = setOf(
        "L$", "L$%s", "FPS", "HUD", "GLES", "PBR", "UUID", "SLURL", "MCP", "AO", "RLVa",
        "EEP", "BOM", "LSL", "LOD", "VRAM", "RGB", "XYZ", "X", "Y", "Z", "W",
        "2D", "3D", "360°", "UI", "IM", "ID", "IP", "URL", "HTTP", "HTTPS",
        "UDP", "TCP", "DNS", "API", "JSON", "GLSL", "GLB", "DAE", "PNG", "JPEG",
        "J2K", "WAV", "OGG", "BVH", "ANIM", "COLLADA", "glTF", "MFA", "TOTP",
        "1x", "2x", "4x", "MS", "KB", "MB", "GB", "Hz", "dB", "m", "km", "s",
        "A", "B", "C", "D", "L1", "L2", "R1", "R2", "LB", "RB", "LT", "RT",
        "D-Pad", "L3", "R3", "Start", "Select",
    )

    private val exemptUnits = setOf(
        "m", "s", "ms", "px", "dp", "KB", "MB", "GB", "FPS", "Hz", "dB", "kbps", "x", "X", "Y", "Z", "L",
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
                            if (c == '"') {
                                inStr = true
                            } else if (c == '{') {
                                depth++
                            } else if (c == '}') {
                                depth--
                            }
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

    internal fun isNonExemptEnglishLiteral(rawKotlinString: String): Boolean {
        val (litText, hasInterp) = extractLiteralOnlyText(rawKotlinString)
        if (litText.isEmpty() || (!hasInterp && litText in exemptExactTokens)) return false
        val withoutFormatSpecs = formatPlaceholderStripRegex.replace(litText, "")
        val words = generateSequence(Regex("[A-Za-z]+").find(withoutFormatSpecs)) { it.next() }
            .map { it.value }
            .toList()
        if (words.isEmpty()) return false
        if (hasInterp && words.all { it in exemptUnits }) return false
        return true
    }

    private val localizedCallRegex = Regex(
        """\b(?:stringResource|pluralStringResource|viewerStringResource|viewerPluralStringResource)\s*\(""",
    )
    private val viewerResourceBridgeCallRegex = Regex(
        """\b(?:viewerStringResource|viewerPluralStringResource|ViewerResourceBridge\.(?:getStringByName|getQuantityStringByName|stringResByName|pluralResByName))\s*\(""",
    )
    private val namedArgRegex = Regex("""^([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val directStringLiteralRegex = Regex("""^"((?:[^"\\]|\\.)*)"$""", RegexOption.DOT_MATCHES_ALL)

    /**
     * Strips resource-name and English fallback arguments from cross-module
     * `viewerStringResource` / `viewerPluralStringResource` / `ViewerResourceBridge.get*ByName`
     * calls while preserving any trailing format arguments so genuine hardcoded English arguments
     * are still caught.
     */
    private fun stripViewerResourceBridgeMetadata(expr: String): String {
        if (!expr.contains("viewerStringResource") &&
            !expr.contains("viewerPluralStringResource") &&
            !expr.contains("ViewerResourceBridge")
        ) {
            return expr
        }
        val out = StringBuilder(expr.length)
        var cursor = 0
        while (cursor < expr.length) {
            val match = viewerResourceBridgeCallRegex.find(expr, cursor) ?: break
            val openParen = match.range.last
            val callToken = expr.substring(match.range.first, openParen).trim()
            val closeParen = findMatchingParen(expr, openParen)
            if (closeParen < 0) break
            out.append(expr, cursor, match.range.first)
            val argText = expr.substring(openParen + 1, closeParen)
            val args = splitTopLevelArgs(argText)
            val metadataCount = when {
                callToken == "viewerStringResource" -> 2
                callToken == "viewerPluralStringResource" -> 3
                callToken.endsWith("stringResByName") -> 2
                callToken.endsWith("pluralResByName") -> 3
                callToken.endsWith("getStringByName") -> 3
                callToken.endsWith("getQuantityStringByName") -> 4
                else -> 0
            }
            val metadataParamNames = setOf("name", "fallbackText", "fallbackOne", "fallbackOther")
            val retainedArgs = args.mapIndexedNotNull { index, arg ->
                val named = namedArgRegex.matchEntire(arg)
                if (named != null) {
                    if (named.groupValues[1] in metadataParamNames) null else arg
                } else if (index < metadataCount) {
                    null
                } else {
                    arg
                }
            }
            if (retainedArgs.isNotEmpty()) {
                out.append(retainedArgs.joinToString(", ") { stripViewerResourceBridgeMetadata(it) })
            }
            cursor = closeParen + 1
        }
        if (cursor < expr.length) {
            out.append(expr, cursor, expr.length)
        }
        return out.toString()
    }

    private fun findMatchingParen(src: String, openParenIndex: Int): Int {
        var i = openParenIndex + 1
        var depth = 1
        var inStr = false
        var inTriple = false
        while (i < src.length && depth > 0) {
            val c = src[i]
            when {
                inTriple -> {
                    if (src.startsWith("\"\"\"", i)) {
                        inTriple = false
                        i += 3
                        continue
                    }
                }

                inStr -> {
                    if (c == '\\') {
                        i += 2
                        continue
                    }
                    if (c == '"') inStr = false
                }

                src.startsWith("\"\"\"", i) -> {
                    inTriple = true
                    i += 3
                    continue
                }

                c == '"' -> inStr = true

                c == '(' -> depth++

                c == ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun extractStringLiterals(rawExpr: String): List<String> {
        val expr = stripViewerResourceBridgeMetadata(rawExpr)
        val literals = mutableListOf<String>()
        var i = 0
        val n = expr.length
        while (i < n) {
            if (expr[i] == '"') {
                var j = i + 1
                while (j < n) {
                    if (expr[j] == '\\') {
                        j += 2
                        continue
                    }
                    if (expr[j] == '"') break
                    if (expr[j] == '$' && j + 1 < n && expr[j + 1] == '{') {
                        var depth = 1
                        var k = j + 2
                        var inStr = false
                        while (k < n && depth > 0) {
                            val c = expr[k]
                            if (inStr) {
                                if (c == '\\') {
                                    k += 2
                                    continue
                                }
                                if (c == '"') inStr = false
                            } else {
                                when (c) {
                                    '"' -> inStr = true
                                    '{' -> depth++
                                    '}' -> depth--
                                }
                            }
                            k++
                        }
                        if (depth == 0) {
                            literals += extractStringLiterals(expr.slice((j + 2) until (k - 1)))
                        }
                        j = k
                        continue
                    }
                    j++
                }
                if (j < n) {
                    literals += expr.slice((i + 1) until j)
                }
                i = j + 1
            } else {
                i++
            }
        }
        return literals
    }

    private fun extractTextArgExpression(argList: String): String? {
        val args = splitTopLevelArgs(argList)
        if (args.isEmpty()) return null
        for (arg in args) {
            val named = namedArgRegex.matchEntire(arg)
            if (named != null && named.groupValues[1] == "text") {
                return named.groupValues[2].trim()
            }
        }
        val firstNamed = namedArgRegex.matchEntire(args[0])
        return if (firstNamed == null) args[0].trim() else null
    }

    private fun findNonExemptTextLiterals(src: String): List<String> {
        val results = mutableListOf<String>()
        for (argList in extractCallArgs(src, "Text")) {
            val textExpr = extractTextArgExpression(argList) ?: continue
            for (lit in extractStringLiterals(textExpr)) {
                if (isNonExemptEnglishLiteral(lit)) {
                    results += lit
                }
            }
        }
        return results
    }

    private fun findNonExemptConditionalTextLiterals(src: String): List<String> {
        val results = mutableListOf<String>()
        for (argList in extractCallArgs(src, "Text")) {
            val textExpr = extractTextArgExpression(argList) ?: continue
            if (directStringLiteralRegex.matches(textExpr)) continue
            for (lit in extractStringLiterals(textExpr)) {
                if (isNonExemptEnglishLiteral(lit)) {
                    results += lit
                }
            }
        }
        return results
    }

    private val buildStringCallRegex = Regex("""\bbuildString(?:\s*\([^)]*\))?\s*\{""")
    private val chipLabelRefRegex = Regex("""\bchip\.label\b""")
    private val contextArgExprRegex = Regex("""^(?:context|ctx|LocalContext\.current|.*Context.*)$""")

    internal fun findNonExemptBuildStringLiterals(src: String): List<String> {
        val results = mutableListOf<String>()
        for (match in generateSequence(buildStringCallRegex.find(src)) { it.next() }) {
            var i = match.range.last + 1
            var depth = 1
            var inStr = false
            while (i < src.length && depth > 0) {
                val c = src[i]
                if (inStr) {
                    if (c == '\\') {
                        i += 2
                        continue
                    }
                    if (c == '"') inStr = false
                } else {
                    when (c) {
                        '"' -> inStr = true
                        '{' -> depth++
                        '}' -> depth--
                    }
                }
                i++
            }
            if (depth == 0) {
                val blockBody = src.slice((match.range.last + 1) until (i - 1))
                for (appendArg in extractCallArgs(blockBody, "append")) {
                    for (lit in extractStringLiterals(appendArg)) {
                        if (isNonExemptEnglishLiteral(lit)) {
                            results += lit
                        }
                    }
                }
            }
        }
        return results
    }

    internal fun findChipLabelTextCalls(src: String): List<String> {
        val results = mutableListOf<String>()
        for (argList in extractCallArgs(src, "Text")) {
            val textExpr = extractTextArgExpression(argList) ?: continue
            if (generateSequence(chipLabelRefRegex.find(textExpr)) { it.next() }.any()) {
                results += textExpr
            }
        }
        return results
    }

    internal fun findOmittedContextAssetTypeLabelCalls(src: String): List<String> {
        val results = mutableListOf<String>()
        for (argList in extractCallArgs(src, "assetTypeLabelEnglish")) {
            results += "assetTypeLabelEnglish($argList)"
        }
        for (argList in extractCallArgs(src, "assetTypeLabel")) {
            val args = splitTopLevelArgs(argList)
            val missingContext = when (args.size) {
                0, 1 -> true
                2 -> !contextArgExprRegex.matches(args[1].trim())
                else -> false
            }
            if (missingContext) {
                results += "assetTypeLabel($argList)"
            }
        }
        return results
    }

    private val simpleIdentifierRegex = Regex("""^[a-z_][A-Za-z0-9_]*$""")
    private val funHeaderRegex = Regex("""\bfun\s+[A-Za-z0-9_<>.]+\s*\(""")
    private val stringComparisonRegex = Regex("""(?:==|!=)\s*"(?:[^"\\]|\\.)*"""")
    private val equalsCallLiteralRegex = Regex("""\.equals\s*\(\s*"(?:[^"\\]|\\.)*"""")
    private val regexConstructorLiteralRegex = Regex("""\bRegex\s*\(\s*"(?:[^"\\]|\\.)*"\s*\)""")
    private val whenStringConditionRegex = Regex("""(?m)^\s*"(?:[^"\\]|\\.)*"(?:\s*,\s*"(?:[^"\\]|\\.)*")*\s*(?=->)""")

    private fun extractCallArgsWithOffsets(src: String, callName: String): List<Pair<Int, String>> {
        val results = mutableListOf<Pair<Int, String>>()
        val callRegex = Regex("""(?<![A-Za-z0-9_])$callName\s*\(""")
        val funDeclRegex = Regex("""\bfun\s+$""")
        for (match in callRegex.findAll(src)) {
            val prefix = src.substring((match.range.first - 10).coerceAtLeast(0), match.range.first)
            if (funDeclRegex.containsMatchIn(prefix)) continue
            var i = match.range.last + 1
            var depth = 1
            var inStr = false
            while (i < src.length && depth > 0) {
                val c = src[i]
                if (inStr) {
                    if (c == '\\') {
                        i += 2
                        continue
                    }
                    if (c == '"') inStr = false
                } else {
                    when (c) {
                        '"' -> inStr = true
                        '(' -> depth++
                        ')' -> depth--
                    }
                }
                i++
            }
            if (depth == 0) {
                results += match.range.first to src.substring(match.range.last + 1, i - 1)
            }
        }
        return results
    }

    private val rawMappedEnumLabelRegex =
        Regex("""\b(?:preset|pending\.category|category|wearableType|type)\.label\b""")
    private val uiFallbackIfBlankRegex =
        Regex("""\.ifBlank\s*\{\s*"((?:[^"\\]|\\.)+)"\s*\}""")
    private val uiFallbackElvisRegex =
        Regex("""\?:\s*"((?:[^"\\]|\\.)+)"""")
    private val auditedEnglishFallbackNouns = setOf(
        "Resident",
        "Teleport offer",
        "Unknown",
        "Object",
        "Folder",
        "My Inventory",
        "Conference",
        "Group",
        "Favorite Landmark",
        "Outfit",
        "Unpacked Item",
        "Unpacked Object",
        "Item",
    )

    internal fun findRawMappedEnumLabelFormatArgs(src: String): List<String> {
        val results = mutableListOf<String>()
        val monitoredFormatCalls = listOf(
            "stringResource",
            "getString",
            "LocalizedStringSpec",
            "formatApprovalRequest",
            "mcpHudFormat",
        )
        for (callName in monitoredFormatCalls) {
            for (argList in extractCallArgs(src, callName)) {
                for (match in generateSequence(rawMappedEnumLabelRegex.find(argList)) { it.next() }) {
                    results += "$callName(${match.value})"
                }
            }
        }
        return results
    }

    internal fun findHardcodedUiFallbackLiterals(src: String): List<String> {
        val results = mutableListOf<String>()
        for (match in generateSequence(uiFallbackIfBlankRegex.find(src)) { it.next() }) {
            val lit = match.groupValues[1]
            if (lit in auditedEnglishFallbackNouns) {
                results += "ifBlank { \"$lit\" }"
            }
        }
        for (match in generateSequence(uiFallbackElvisRegex.find(src)) { it.next() }) {
            val lit = match.groupValues[1]
            if (lit in auditedEnglishFallbackNouns) {
                results += "?: \"$lit\""
            }
        }
        return results
    }

    internal fun findNonExemptLocalVariableTextLiterals(src: String): List<String> {
        val results = mutableListOf<String>()
        for ((callOffset, argList) in extractCallArgsWithOffsets(src, "Text")) {
            val textExpr = extractTextArgExpression(argList) ?: continue
            if (!simpleIdentifierRegex.matches(textExpr)) continue

            // Limit search to the enclosing function body before this Text(...) call.
            val beforeCall = src.slice(0 until callOffset)
            val scopeStart = generateSequence(funHeaderRegex.find(beforeCall)) { it.next() }
                .lastOrNull()?.range?.first ?: 0
            val preceding = src.slice(scopeStart until callOffset)

            val escapedName = Regex.escape(textExpr)
            val declRegex = Regex(
                """\b(?:val|var)\s+(?:$escapedName(?:\s*:\s*[^=\n]+)?|\([^)]*\b$escapedName\b[^)]*\))\s*=(?!=)""",
            )
            val declMatch = generateSequence(declRegex.find(preceding)) { it.next() }
                .lastOrNull() ?: continue
            val rhs = extractAssignedExpression(preceding, declMatch.range.last + 1)
            if (rhs.isEmpty()) continue

            val cleanedRhs = whenStringConditionRegex.replace(
                regexConstructorLiteralRegex.replace(
                    equalsCallLiteralRegex.replace(
                        stringComparisonRegex.replace(rhs, ""),
                        "",
                    ),
                    "",
                ),
                "",
            )
            for (lit in extractStringLiterals(cleanedRhs)) {
                if (isNonExemptEnglishLiteral(lit)) {
                    results += "$textExpr = \"$lit\""
                }
            }
        }
        return results
    }

    private fun extractCallArgs(src: String, callName: String): List<String> = extractCallArgsWithOffsets(src, callName).map { it.second }

    private fun splitTopLevelArgs(argStr: String): List<String> {
        val args = mutableListOf<String>()
        var depthParen = 0
        var depthBracket = 0
        var depthBrace = 0
        var inStr = false
        var start = 0
        var i = 0
        while (i < argStr.length) {
            val c = argStr[i]
            if (inStr) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '"') inStr = false
            } else {
                when (c) {
                    '"' -> inStr = true

                    '(' -> depthParen++

                    ')' -> depthParen--

                    '[' -> depthBracket++

                    ']' -> depthBracket--

                    '{' -> depthBrace++

                    '}' -> depthBrace--

                    ',' -> if (depthParen == 0 && depthBracket == 0 && depthBrace == 0) {
                        args += argStr.substring(start, i).trim()
                        start = i + 1
                    }
                }
            }
            i++
        }
        if (start < argStr.length) {
            val tail = argStr.substring(start).trim()
            if (tail.isNotEmpty()) args += tail
        }
        return args
    }

    @Test
    fun composeUiStringLocalizationCoverageMeetsTarget() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val viewerRoots = UiSourceRootManifest.resolveViewerRoots(repoRoot)
        val uiRoots = UiSourceRootManifest.resolveUiDirs(repoRoot)
        assertTrue("Manifest viewer roots must not be empty", viewerRoots.isNotEmpty())
        assertTrue("Manifest UI roots must not be empty", uiRoots.isNotEmpty())

        val ktFiles = UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, viewerRoots)
        assertTrue("Expected Kotlin files across manifest viewer roots", ktFiles.size >= 55)

        var localizedCount = 0
        var hardcodedEnglishCount = 0
        var conditionalHardcodedCount = 0
        var localVarHardcodedCount = 0
        var uploadFlowLocalVarCount = 0
        var rawMappedEnumLabelCount = 0
        var hardcodedUiFallbackCount = 0
        val offenders = mutableListOf<String>()
        val conditionalOffenders = mutableListOf<String>()
        val localVarOffenders = mutableListOf<String>()
        val uploadFlowLocalVarOffenders = mutableListOf<String>()
        val rawMappedEnumLabelOffenders = mutableListOf<String>()
        val hardcodedUiFallbackOffenders = mutableListOf<String>()
        val uploadFlowFiles = setOf(
            "AssetUploadPreviewCards.kt",
            "AssetUploadBulkQueue.kt",
            "AssetUploadBulkIngestionAndQuotes.kt",
            "AssetUploadBulkController.kt",
            "MeshUploadDialog.kt",
        )
        val uiCanonicalPrefixes = uiRoots.map { it.canonicalPath + File.separator }

        for ((repoRelPath, file) in ktFiles) {
            val src = file.readText()
            localizedCount += localizedCallRegex.findAll(src).count()
            for (raw in findNonExemptTextLiterals(src)) {
                hardcodedEnglishCount++
                if (offenders.size < 15) {
                    offenders += "$repoRelPath: \"$raw\""
                }
            }
            for (raw in findNonExemptConditionalTextLiterals(src)) {
                conditionalHardcodedCount++
                if (conditionalOffenders.size < 15) {
                    conditionalOffenders += "$repoRelPath: \"$raw\""
                }
            }
            for (raw in findNonExemptLocalVariableTextLiterals(src)) {
                localVarHardcodedCount++
                if (localVarOffenders.size < 15) {
                    localVarOffenders += "$repoRelPath: $raw"
                }
                if (file.name in uploadFlowFiles) {
                    uploadFlowLocalVarCount++
                    uploadFlowLocalVarOffenders += "$repoRelPath: $raw"
                }
            }
            for (raw in findRawMappedEnumLabelFormatArgs(src)) {
                rawMappedEnumLabelCount++
                if (rawMappedEnumLabelOffenders.size < 15) {
                    rawMappedEnumLabelOffenders += "$repoRelPath: $raw"
                }
            }
            val canonicalPath = file.canonicalPath
            if (uiCanonicalPrefixes.any { canonicalPath.startsWith(it) }) {
                for (raw in findHardcodedUiFallbackLiterals(src)) {
                    hardcodedUiFallbackCount++
                    if (hardcodedUiFallbackOffenders.size < 15) {
                        hardcodedUiFallbackOffenders += "$repoRelPath: $raw"
                    }
                }
            }
        }

        val total = localizedCount + hardcodedEnglishCount
        assertTrue("Expected localized string calls across viewer files", total > 0)
        val coverage = localizedCount.toDouble() / total.toDouble()
        val maxAllowed = 0
        val maxLocalVarRatchet = 9

        assertTrue(
            "Upload-flow files must have zero hardcoded local-variable Text literals " +
                "(found $uploadFlowLocalVarCount): $uploadFlowLocalVarOffenders",
            uploadFlowLocalVarCount == 0,
        )
        assertTrue(
            "Mapped core enums (PrimPreset, McpToolCategory, WearableType) must use @StringRes labelRes() " +
                "instead of raw .label in formatted UI strings (found $rawMappedEnumLabelCount): " +
                "$rawMappedEnumLabelOffenders",
            rawMappedEnumLabelCount == 0,
        )
        assertTrue(
            "UI files must not hardcode English fallback nouns in ifBlank or ?: expressions " +
                "(found $hardcodedUiFallbackCount): $hardcodedUiFallbackOffenders",
            hardcodedUiFallbackCount == 0,
        )

        assertTrue(
            "Hardcoded English Text literals exceeded guardrail of $maxAllowed " +
                "(coverage=${"%.2f".format(coverage * 100.0)}%, $localizedCount / $total; " +
                "$hardcodedEnglishCount hardcoded English Text literals; " +
                "$conditionalHardcodedCount conditional/dynamic Text literals; " +
                "$localVarHardcodedCount/$maxLocalVarRatchet local-variable Text literals). " +
                "Sample offenders: $offenders; conditional offenders: $conditionalOffenders; " +
                "local-variable offenders: $localVarOffenders",
            hardcodedEnglishCount <= maxAllowed &&
                conditionalHardcodedCount == 0 &&
                localVarHardcodedCount <= maxLocalVarRatchet,
        )
    }

    @Test
    fun indirectEnumLabelAndUiFallbackScannersDetectLeaksAndAllowLocalizedForms() {
        val leakyEnumSrc = """
            val a = resources.getString(R.string.world_build_studio_status_changed_shape, preset.label)
            val b = stringResource(R.string.settings_mcp_hud_wants_to_run, pending.clientName, pending.toolTitle, pending.category.label)
            val c = LocalizedStringSpec(R.string.core_notice_rlva_remove_wearable_restricted, listOf(wearableType.label))
            val d = LocalizedStringSpec(R.string.core_notice_cannot_remove_required_body_part_named, listOf(type.label))
        """.trimIndent()
        val enumHits = findRawMappedEnumLabelFormatArgs(leakyEnumSrc)
        assertEquals(4, enumHits.size)

        val localizedEnumSrc = """
            val a = resources.getString(R.string.world_build_studio_status_changed_shape, resources.getString(preset.labelRes()))
            val b = stringResource(R.string.settings_mcp_hud_wants_to_run, pending.clientName, pending.toolTitle, stringResource(pending.category.labelRes()))
            val c = LocalizedStringSpec(R.string.core_notice_rlva_remove_wearable_restricted, listOf(LocalizedStringSpec(wearableType.labelRes())))
        """.trimIndent()
        assertEquals(emptyList<String>(), findRawMappedEnumLabelFormatArgs(localizedEnumSrc))

        val leakyFallbackSrc = """
            val a = name.ifBlank { "Resident" }
            val b = dest.name.ifBlank { "My Inventory" }
            val c = label ?: "Folder"
        """.trimIndent()
        assertEquals(3, findHardcodedUiFallbackLiterals(leakyFallbackSrc).size)

        val localizedFallbackSrc = """
            val a = name.ifBlank { residentFallback }
            val b = dest.name.ifBlank { ctx.getString(R.string.inventory_picker_root_my_inventory) }
            val c = label ?: folderFallback
        """.trimIndent()
        assertEquals(emptyList<String>(), findHardcodedUiFallbackLiterals(localizedFallbackSrc))
    }

    @Test
    fun modelLayerUsesStringResAndSealedRenderFallbackReason() {
        val engineSrc = loadPackage("viewer-contracts", "app.linkpoint.viewer.world")
        assertTrue("RenderEngineBackend must expose @StringRes displayNameRes", engineSrc.contains("displayNameRes: Int"))
        assertTrue("RenderEngineBackend must expose @StringRes subtitleRes", engineSrc.contains("subtitleRes: Int"))
        assertTrue("WorldRenderEngine must annotate resource IDs with @StringRes", engineSrc.contains("StringRes"))
        assertFalse(
            "RenderEngineBackend must not embed raw English summary prose",
            engineSrc.contains("Physically based PBR materials"),
        )

        // RenderFallbackReason lives in viewer-contracts; probe usages stay in world.
        val probeSrc = KotlinPackageSourceLookup.readPackageSources(
            "viewer-contracts" to "app.linkpoint.viewer.world",
            "world" to "app.linkpoint.viewer.world",
        )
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

        // CustomTheme model layer uses @StringRes IDs and typed ThemeValidationError without Context.
        assertTrue(
            "EditableThemeToken must expose non-zero @StringRes labelRes",
            CustomThemeCodec.EDITABLE_THEME_TOKENS.isNotEmpty() &&
                CustomThemeCodec.EDITABLE_THEME_TOKENS.all { it.labelRes != 0 },
        )
        assertTrue(
            "ThemeContrastPair must expose non-zero @StringRes labelRes",
            CustomThemeCodec.CUSTOM_THEME_CONTRAST_PAIRS.isNotEmpty() &&
                CustomThemeCodec.CUSTOM_THEME_CONTRAST_PAIRS.all { it.labelRes != 0 },
        )
        assertEquals(
            Int::class.java,
            EditableThemeToken::class.java.getDeclaredField("labelRes").type,
        )
        assertEquals(
            Int::class.java,
            ThemeContrastPair::class.java.getDeclaredField("labelRes").type,
        )
        assertEquals(
            Int::class.java,
            ThemeContrastWarning::class.java.getDeclaredField("labelRes").type,
        )
        val validationErrors = CustomThemeCodec.validateThemeJson("").errors
        assertEquals(listOf(ThemeValidationError.EmptyInput), validationErrors)
        val validationErrorVariants = ThemeValidationError::class.java.declaredClasses
            .filter { ThemeValidationError::class.java.isAssignableFrom(it) }
        assertTrue(
            "ThemeValidationError must be an interface declaring all 9 error variants",
            ThemeValidationError::class.java.isInterface && validationErrorVariants.size == 9,
        )

        // PBR pack upload model layer exposes @StringRes stage/slot IDs and typed failure reasons.
        assertTrue(
            "PbrPackMapSlot must expose non-zero @StringRes labelRes for every slot",
            PbrPackMapSlot.entries.isNotEmpty() && PbrPackMapSlot.entries.all { it.labelRes != 0 },
        )
        assertEquals(
            Int::class.java,
            PbrPackMapSlot::class.java.getDeclaredField("labelRes").type,
        )
        assertFalse(
            "PbrPackMapSlot must not declare a hardcoded English label field",
            PbrPackMapSlot::class.java.declaredFields.any { it.name == "label" },
        )
        assertTrue(
            "PbrPackUploadStage must expose non-zero @StringRes labelRes for every stage",
            PbrPackUploadStage.entries.size == 4 && PbrPackUploadStage.entries.all { it.labelRes != 0 },
        )
        assertEquals(
            Int::class.java,
            PbrPackUploadStage::class.java.getDeclaredField("labelRes").type,
        )
        val pbrFailureVariants = PbrPackUploadFailureReason::class.java.declaredClasses
            .filter { PbrPackUploadFailureReason::class.java.isAssignableFrom(it) }
        assertTrue(
            "PbrPackUploadFailureReason must be a sealed interface declaring all 5 failure variants",
            PbrPackUploadFailureReason::class.java.isInterface && pbrFailureVariants.size == 5,
        )
        val samplePbrReasons: List<PbrPackUploadFailureReason> = listOf(
            PbrPackUploadFailureReason.MissingTextureQuote,
            PbrPackUploadFailureReason.MissingTexturePayload,
            PbrPackUploadFailureReason.IncompleteTextureSet,
            PbrPackUploadFailureReason.MissingMaterialQuote,
            PbrPackUploadFailureReason.TransportError(IllegalStateException("test")),
        )
        assertTrue(
            "All PbrPackUploadFailureReason variants must resolve non-zero @StringRes messageRes",
            samplePbrReasons.all { it.messageRes != 0 },
        )
    }

    @Test
    fun coreSurfacesUseStringResourcesAndDebugEnablesPseudoLocales() {
        // GraphicsSettingsSection/GraphicsSettingsTabs/RenderEngineStatusCard moved to feature-settings.
        val uiPackageSrc = KotlinPackageSourceLookup.readPackageSources(
            "app" to "app.linkpoint.viewer.ui",
            "feature-settings" to "app.linkpoint.viewer.ui",
        )
        assertTrue("NavDestination enum must expose @StringRes labelRes", uiPackageSrc.contains("val labelRes: Int"))
        assertTrue("Root must resolve strings via stringResource", uiPackageSrc.contains("stringResource("))

        assertTrue("GraphicsSettingsSection must resolve engine.displayNameRes", uiPackageSrc.contains("stringResource(engine.displayNameRes)"))
        assertTrue("GraphicsSettingsSection must resolve engine.subtitleRes", uiPackageSrc.contains("stringResource(engine.subtitleRes)"))
        assertTrue("GraphicsSettingsSection must format RenderFallbackReason via formatLocalized", uiPackageSrc.contains("fallbackReason.formatLocalized()"))

        val worldSrc = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/WorldTopCenterBannerSlot.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/WorldZenToggleAndRenderReasons.kt",
        ).joinToString("\n") { resolveAppFile(it).readText() }
        assertTrue("WorldScreen must define RenderFallbackReason.formatLocalized", worldSrc.contains("fun RenderFallbackReason.formatLocalized()"))
        assertTrue("WorldScreen fallback banner must format fallbackReason via stringResource", worldSrc.contains("R.string.render_fallback_running_gles"))
        assertFalse(
            "WorldScreen fallback banner must not hardcode raw English fallback sentence",
            worldSrc.contains("Running on OpenGL ES (\${renderBackendStatus.detectedGlesLabel})."),
        )

        for (surfacePath in listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/AnimationExplorerPanel.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchPanel.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchFilterSheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/AreaSearchResultRow.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ChatTranscriptList.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/CustomThemeStudioSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GestureEditorDialog.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GestureStepEditorDialogs.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GesturesScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchFiltersSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchResultsSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchInspectorSheets.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupAndSecondarySheetsSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/EventInspectorSheetSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSearchDetailDialogs.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryScreenActionRunners.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupsScreen.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryActionBottomSheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryContentListSection.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryFolderAndItemRows.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryLandmarkInspectorSheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryFilterSheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryActionSheetRows.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryActionSheetHeaderAndClipboard.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupsRolesSubView.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/InventoryDestinationFolderPickerDialog.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupsActiveTitleBanner.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupsListAndDialogsHost.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupDetailView.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupDetailItems.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GroupActiveRoleCard.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/GridSplashPanel.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/LindenPaymentModal.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/ObjectBuySheet.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryTerminal.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryInspectorPane.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryRowsAndControls.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PipBoyInventoryCommandBar.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/components/SkinSwitchControl.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/update/UpdateGate.kt",
        )) {
            val file = resolveAppFile(surfacePath)
            val src = file.readText()
            assertTrue("${file.name} must resolve UI strings via stringResource(", src.contains("stringResource("))
            val hardcoded = findNonExemptTextLiterals(src)
            assertTrue(
                "${file.name} must contain zero non-exempt hardcoded English Text literals (found ${hardcoded.size}: ${hardcoded.take(5)})",
                hardcoded.isEmpty(),
            )
            val buildStringOffenders = findNonExemptBuildStringLiterals(src)
            assertTrue(
                "${file.name} must contain zero non-exempt hardcoded English buildString literals (found ${buildStringOffenders.size}: ${buildStringOffenders.take(5)})",
                buildStringOffenders.isEmpty(),
            )
            val chipLabelOffenders = findChipLabelTextCalls(src)
            assertTrue(
                "${file.name} must not render raw chip.label inside Text(...) (found ${chipLabelOffenders.size}: ${chipLabelOffenders.take(5)})",
                chipLabelOffenders.isEmpty(),
            )
            val assetTypeOffenders = findOmittedContextAssetTypeLabelCalls(src)
            assertTrue(
                "${file.name} must pass Context to InventoryActionLogic.assetTypeLabel (found ${assetTypeOffenders.size}: ${assetTypeOffenders.take(5)})",
                assetTypeOffenders.isEmpty(),
            )
        }

        val gradleSrc = resolveAppFile("build.gradle.kts").readText()
        assertTrue("Debug buildType must enable pseudolocales (en-rXA)", gradleSrc.contains("isPseudoLocalesEnabled = true"))
    }

    @Test
    fun assetTypeFilterChipsExposeStringResourcesAndIndirectLocalizationDetectorsCatchRegressions() {
        assertEquals(
            "Expected all 10 ASSET_TYPE_FILTER_CHIPS entries",
            10,
            InventoryActionLogic.ASSET_TYPE_FILTER_CHIPS.size,
        )
        assertTrue(
            "Every AssetTypeFilterChip must carry a non-zero @StringRes labelRes",
            InventoryActionLogic.ASSET_TYPE_FILTER_CHIPS.all { it.labelRes != 0 },
        )
        assertEquals(
            Int::class.java,
            AssetTypeFilterChip::class.java.getDeclaredField("labelRes").type,
        )

        val badBuildString = """
            val subtitle = buildString {
                append("Worn · layer")
                append(" · ")
                append("Attached · ")
            }
        """.trimIndent()
        assertEquals(
            listOf("Worn · layer", "Attached · "),
            findNonExemptBuildStringLiterals(badBuildString),
        )
        assertTrue(
            findNonExemptBuildStringLiterals(
                """
                val subtitle = buildString {
                    append(localizedLabel)
                    append(" · ")
                }
                """.trimIndent(),
            ).isEmpty(),
        )

        val badChipText = """
            ThemedChip(label = { Text(chip.label, maxLines = 1) })
        """.trimIndent()
        assertEquals(listOf("chip.label"), findChipLabelTextCalls(badChipText))
        assertTrue(
            findChipLabelTextCalls("""ThemedChip(label = { Text(stringResource(chip.labelRes)) })""").isEmpty(),
        )

        val badAssetTypeCalls = """
            val a = InventoryActionLogic.assetTypeLabel(inv, item)
            val b = InventoryActionLogic.assetTypeLabel(item.assetType)
            val c = InventoryActionLogic.assetTypeLabelEnglish(item.assetType)
        """.trimIndent()
        assertEquals(3, findOmittedContextAssetTypeLabelCalls(badAssetTypeCalls).size)
        assertTrue(
            findOmittedContextAssetTypeLabelCalls(
                """
                val a = InventoryActionLogic.assetTypeLabel(inv, item, context)
                val b = InventoryActionLogic.assetTypeLabel(item.assetType, LocalContext.current)
                val c = InventoryActionLogic.assetTypeLabel(inv, item, ctx)
                """.trimIndent(),
            ).isEmpty(),
        )
    }

    private data class WrapperSpec(
        val callName: String,
        val paramNames: Set<String>,
        val positionalIndices: Set<Int>,
    )

    private val monitoredWrapperSpecs = listOf(
        WrapperSpec("ThemedSwitchRow", setOf("title", "summary"), setOf(0)),
        WrapperSpec("ThemedRadioRow", setOf("title", "summary"), setOf(0)),
        WrapperSpec("ThemedSectionTitle", setOf("title"), setOf(0)),
        WrapperSpec("ThemedChip", setOf("label"), setOf(0)),
        WrapperSpec("ThemedHudChip", setOf("label"), setOf(0)),
        WrapperSpec("showSnackbar", setOf("message", "actionLabel"), setOf(0)),
        WrapperSpec("ThemedLabeledSlider", setOf("label", "summary"), setOf(0)),
        WrapperSpec("ThemedToolPanel", setOf("title", "subtitle", "closeContentDescription"), setOf(0)),
        WrapperSpec("ThemedEntityIconButton", setOf("actionLabel", "fallbackEntity"), setOf(1)),
        WrapperSpec("ThemedEntityActionButton", setOf("actionLabel", "fallbackEntity"), setOf(0)),
        WrapperSpec("ThemedStatusBadge", setOf("label", "stateDescriptionText"), setOf(0)),
        WrapperSpec("ThemedDialog", setOf("title", "subtitle", "closeContentDescription", "paneTitleText"), setOf(0)),
        WrapperSpec("ThemedCommerceConfirmationDialog", setOf("title", "subtitle", "closeContentDescription", "paneTitleText"), setOf(0)),
        WrapperSpec("ThemedBottomSheet", setOf("title", "subtitle", "closeContentDescription", "paneTitleText"), setOf(1)),
        WrapperSpec("LinkpointAsyncStateContainer", setOf("loadingLabel", "emptyMessage", "timeoutMessage", "errorMessage", "retryLabel"), setOf(0)),
        WrapperSpec("LinkpointLoadingState", setOf("label", "contentDescription"), emptySet()),
        WrapperSpec("LinkpointStateBlock", setOf("message", "title", "actionLabel", "secondaryActionLabel"), setOf(0)),
        WrapperSpec("ConfirmDestructiveDialog", setOf("title", "message", "confirmLabel", "dismissLabel"), setOf(0, 1, 2)),
        WrapperSpec("ThemedInlineStatusBanner", setOf("message"), setOf(0)),
        WrapperSpec("TranscriptList", setOf("emptyMessage"), setOf(1)),
        WrapperSpec("CustomAccessibilityAction", setOf("label"), setOf(0)),
        WrapperSpec("onClick", setOf("label"), setOf(0)),
        WrapperSpec("DirectionalPadButton", setOf("label"), setOf(0)),
        WrapperSpec("FlagToggle", setOf("label"), setOf(0)),
        WrapperSpec("PipBoyTelemetryCell", setOf("label", "value"), setOf(0, 1)),
        WrapperSpec("EepSliderRow", setOf("label"), setOf(0)),
        WrapperSpec("SubViewEntry", setOf("label", "shortLabel"), setOf(1, 2)),
        WrapperSpec("ShapeSlider", setOf("label"), setOf(0)),
        WrapperSpec("AnalogStickCard", setOf("title", "subtitle"), setOf(0, 1)),
        WrapperSpec("PipelineStepPill", setOf("label"), setOf(0)),
        WrapperSpec("SettingsAccentBadge", setOf("text"), setOf(0)),
        WrapperSpec("TelemetryStatRow", setOf("label", "value"), setOf(0, 1)),
        WrapperSpec("runConnectedSessionAction", setOf("disconnectedMessage"), emptySet()),
    )

    private val semanticsPropertyAssignRegex = Regex(
        """(?<![A-Za-z0-9_])(contentDescription|paneTitle|stateDescription|onClickLabel)\s*=\s*(?!=)""",
    )
    private val valVarDeclPrefixRegex = Regex("""\b(?:val|var)\s+$""")

    private fun extractAssignedExpression(src: String, startIndex: Int): String {
        val n = src.length
        var i = startIndex
        while (i < n && (src[i] == ' ' || src[i] == '\t')) i++
        if (i < n && src[i] == '\n') {
            i++
            while (i < n && (src[i] == ' ' || src[i] == '\t')) i++
        }
        val start = i
        var depthParen = 0
        var depthBracket = 0
        var depthBrace = 0
        var inStr = false
        while (i < n) {
            val c = src[i]
            if (inStr) {
                if (c == '\\') {
                    i += 2
                    continue
                }
                if (c == '"') inStr = false
                i++
                continue
            }
            when (c) {
                '"' -> inStr = true

                '(' -> depthParen++

                ')' -> {
                    if (depthParen == 0) break
                    depthParen--
                }

                '[' -> depthBracket++

                ']' -> {
                    if (depthBracket == 0) break
                    depthBracket--
                }

                '{' -> depthBrace++

                '}' -> {
                    if (depthBrace == 0) break
                    depthBrace--
                }

                ',' -> if (depthParen == 0 && depthBracket == 0 && depthBrace == 0) break

                '\n' -> if (depthParen == 0 && depthBracket == 0 && depthBrace == 0) {
                    var nextNonWs = i + 1
                    while (nextNonWs < n && (src[nextNonWs] == ' ' || src[nextNonWs] == '\t')) nextNonWs++
                    val tail = if (nextNonWs < n) src.slice(nextNonWs until n) else ""
                    val prev = src.slice(start until i).trimEnd()
                    val continuesAfter = tail.startsWith("else") ||
                        tail.startsWith("?:") ||
                        tail.startsWith(".") ||
                        tail.startsWith("+") ||
                        tail.startsWith("&&") ||
                        tail.startsWith("||")
                    val continuesBefore = prev.endsWith("else") ||
                        prev.endsWith("->") ||
                        prev.endsWith("?") ||
                        prev.endsWith("+") ||
                        prev.endsWith("?:") ||
                        prev.endsWith("=") ||
                        prev.endsWith("&&") ||
                        prev.endsWith("||")
                    if (!continuesAfter && !continuesBefore) break
                }
            }
            i++
        }
        return if (i > start) src.slice(start until i).trim() else ""
    }

    private fun isInsideStringLiteral(src: String, index: Int): Boolean {
        var i = 0
        var inStr = false
        var inTriple = false
        while (i < index && i < src.length) {
            when {
                inTriple -> {
                    if (src.startsWith("\"\"\"", i)) {
                        inTriple = false
                        i += 3
                    } else {
                        i++
                    }
                }

                inStr -> {
                    when {
                        src[i] == '\\' -> i += 2

                        src[i] == '"' -> {
                            inStr = false
                            i++
                        }

                        src[i] == '\n' -> {
                            inStr = false
                            i++
                        }

                        else -> i++
                    }
                }

                src.startsWith("\"\"\"", i) -> {
                    inTriple = true
                    i += 3
                }

                src[i] == '"' -> {
                    inStr = true
                    i++
                }

                else -> i++
            }
        }
        return inStr || inTriple
    }

    internal fun findWrapperAndAccessibilityHardcodedLiterals(src: String): Map<String, List<String>> {
        val hits = linkedMapOf<String, MutableList<String>>()
        for (spec in monitoredWrapperSpecs) {
            for (argList in extractCallArgs(src, spec.callName)) {
                for ((index, arg) in splitTopLevelArgs(argList).withIndex()) {
                    val named = namedArgRegex.matchEntire(arg)
                    val expr = when {
                        named != null && named.groupValues[1] in spec.paramNames -> named.groupValues[2].trim()
                        named == null && index in spec.positionalIndices && !arg.startsWith("{") -> arg.trim()
                        else -> null
                    }
                    if (expr != null) {
                        val badLiterals = extractStringLiterals(expr).filter(::isNonExemptEnglishLiteral)
                        if (badLiterals.isNotEmpty()) {
                            hits.getOrPut(spec.callName) { mutableListOf() } += badLiterals.first()
                        }
                    }
                }
            }
        }
        for (match in generateSequence(semanticsPropertyAssignRegex.find(src)) { it.next() }) {
            // Skip matches inside string literals (e.g. MCP error messages that
            // embed "contentDescription=${...}" as diagnostic text, not semantics).
            if (isInsideStringLiteral(src, match.range.first)) continue
            val prefixStart = (match.range.first - 20).coerceAtLeast(0)
            val prefix = src.slice(prefixStart until match.range.first)
            if (valVarDeclPrefixRegex.find(prefix) != null) continue
            val prop = match.groupValues[1]
            val expr = extractAssignedExpression(src, match.range.last + 1)
            // A literal equal to the property name is an argument-key lookup
            // (e.g. argNonBlank("contentDescription")), not user-facing text.
            val badLiterals = extractStringLiterals(expr)
                .filter { it != prop }
                .filter(::isNonExemptEnglishLiteral)
            if (badLiterals.isNotEmpty()) {
                hits.getOrPut(prop) { mutableListOf() } += badLiterals.first()
            }
        }
        return hits
    }

    @Test
    fun wrapperAccessibilityAndSnackbarHardcodedLiteralsStayWithinRatchet() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val viewerRoots = UiSourceRootManifest.resolveViewerRoots(repoRoot)
        assertTrue("Manifest viewer roots must not be empty", viewerRoots.isNotEmpty())

        val ktFiles = UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, viewerRoots)

        var totalHardcoded = 0
        val breakdown = linkedMapOf<String, Int>().apply {
            for (spec in monitoredWrapperSpecs) {
                put(spec.callName, 0)
            }
            put("contentDescription", 0)
            put("paneTitle", 0)
            put("stateDescription", 0)
            put("onClickLabel", 0)
        }
        val sampleOffenders = mutableListOf<String>()

        for ((repoRelPath, file) in ktFiles) {
            val src = file.readText()
            val fileHits = findWrapperAndAccessibilityHardcodedLiterals(src)
            for ((category, literals) in fileHits) {
                for (literal in literals) {
                    totalHardcoded++
                    breakdown[category] = breakdown.getValue(category) + 1
                    if (sampleOffenders.size < 20) {
                        sampleOffenders += "$repoRelPath/$category: $literal"
                    }
                }
            }
        }

        val maxAllowed = 0
        assertTrue(
            "Hardcoded English literals in wrapper composables, accessibility semantics, and showSnackbar " +
                "exceeded ratchet ceiling of $maxAllowed (found $totalHardcoded; breakdown=$breakdown; " +
                "samples=$sampleOffenders). " +
                "Extract new strings to values/strings_*.xml instead of adding hardcoded English literals.",
            totalHardcoded <= maxAllowed,
        )
    }

    @Test
    fun expandedGuardrailCatchesAllNewAccessibilityAndWrapperConstructs() {
        assertTrue(
            "Interpolated phrase starting with exempt token must be flagged as non-exempt English",
            isNonExemptEnglishLiteral("Select \$objName"),
        )
        assertFalse(
            "Standalone exempt token 'Select' must remain exempt",
            isNonExemptEnglishLiteral("Select"),
        )

        val syntheticCases = mapOf(
            "contentDescription" to """Icon(Icons.Filled.PlayArrow, contentDescription = if (playing) "Pause" else "Play")""",
            "paneTitle" to """Modifier.semantics { paneTitle = if (failed) "Teleport failed" else "Teleport progress" }""",
            "stateDescription" to """Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Minimized" }""",
            "onClickLabel" to """Modifier.clickable(onClickLabel = "Switch to shout range") {}""",
            "CustomAccessibilityAction" to """CustomAccessibilityAction("Select ${'$'}objName") { true }""",
            "onClick" to """Modifier.semantics { onClick(label = "Map Left Trigger") { true } }""",
            "LinkpointLoadingState" to """LinkpointLoadingState(label = "Loading pick details…")""",
            "LinkpointStateBlock" to """LinkpointStateBlock(message = "Waiting for region data.")""",
            "ConfirmDestructiveDialog" to """ConfirmDestructiveDialog(title = "Delete item", message = "Are you sure?", confirmLabel = "Delete", onConfirm = {}, onDismiss = {})""",
            "ThemedInlineStatusBanner" to """ThemedInlineStatusBanner(message = "Connection lost.")""",
            "TranscriptList" to """TranscriptList(messages = emptyList(), emptyMessage = "Nothing yet.", clipboardLabel = "Chat", rowTestTagPrefix = "row_")""",
            "DirectionalPadButton" to """DirectionalPadButton("Forward", onPress = {}, onRelease = {})""",
            "FlagToggle" to """FlagToggle("Physical", checked = false, enabled = true, onToggle = {})""",
            "PipBoyTelemetryCell" to """PipBoyTelemetryCell("POWER", "ON")""",
            "EepSliderRow" to """EepSliderRow("Day Length", value = 4f, range = 1f..24f, onChange = {})""",
            "SubViewEntry" to """SubViewEntry("land", "Land & L${'$'}")""",
            "ShapeSlider" to """ShapeSlider("Height", value = 50, onChange = {})""",
            "SettingsAccentBadge" to """SettingsAccentBadge(text = if (enabled) "3D HUD: ON" else "3D HUD: OFF", accent = Color.Green)""",
            "TelemetryStatRow" to """TelemetryStatRow("Source Format", "RIFF WAVE (.wav)")""",
            "runConnectedSessionAction" to """runConnectedSessionAction(host, disconnectedMessage = "Not connected to grid.") {}""",
        )

        for ((expectedCategory, snippet) in syntheticCases) {
            val hits = findWrapperAndAccessibilityHardcodedLiterals(snippet)
            assertTrue(
                "Expected synthetic hardcoded literal for '$expectedCategory' to be flagged, got $hits",
                hits[expectedCategory].orEmpty().isNotEmpty(),
            )
        }

        val subViewShortLabelHits = findWrapperAndAccessibilityHardcodedLiterals(
            """SubViewEntry(id = "marketplace", labelRes = R.string.inventory_tab_marketplace, shortLabel = "Marketplace")""",
        )
        assertTrue(
            "Expected hardcoded SubViewEntry shortLabel to be flagged, got $subViewShortLabelHits",
            subViewShortLabelHits["SubViewEntry"].orEmpty().isNotEmpty(),
        )

        val telemetryNamedValueHits = findWrapperAndAccessibilityHardcodedLiterals(
            """TelemetryStatRow(label = stringResource(R.string.commerce_upload_stat_format), value = "Encoding…")""",
        )
        assertTrue(
            "Expected hardcoded TelemetryStatRow value to be flagged, got $telemetryNamedValueHits",
            telemetryNamedValueHits["TelemetryStatRow"].orEmpty().isNotEmpty(),
        )

        val localWhenBindingSnippet = """
            @Composable
            fun SampleTray(uploading: Boolean) {
                val confirmLabel = when {
                    uploading -> "Uploading…"
                    else -> "Confirm Free Upload"
                }
                Text(text = confirmLabel)
            }
        """.trimIndent()
        val localWhenHits = findNonExemptLocalVariableTextLiterals(localWhenBindingSnippet)
        assertTrue(
            "Expected local val when-expression bound to Text(text = confirmLabel) to be flagged, got $localWhenHits",
            localWhenHits.size == 2,
        )

        val destructuredBindingSnippet = """
            @Composable
            fun SampleBadge(stage: Int) {
                val (label, tint) = when (stage) {
                    0 -> "Idle" to Color.Gray
                    else -> "Error" to Color.Red
                }
                Text(text = label, color = tint)
            }
        """.trimIndent()
        val destructuredHits = findNonExemptLocalVariableTextLiterals(destructuredBindingSnippet)
        assertTrue(
            "Expected destructured local val (label, tint) bound to Text(text = label) to be flagged, got $destructuredHits",
            destructuredHits.size == 2,
        )

        val localizedLocalBindingSnippet = """
            @Composable
            fun CleanTray(uploading: Boolean) {
                val confirmLabel = if (uploading) {
                    stringResource(R.string.upload_quote_badge_uploading)
                } else {
                    stringResource(R.string.commerce_upload_cta_confirm_free)
                }
                Text(text = confirmLabel)
            }
        """.trimIndent()
        assertTrue(
            "Expected localized local val binding to pass cleanly",
            findNonExemptLocalVariableTextLiterals(localizedLocalBindingSnippet).isEmpty(),
        )
    }

    internal fun discoverBaseStringCatalogs(valuesDir: File): List<String> {
        val discovered = valuesDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("strings") && it.name.endsWith(".xml") }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()
        assertTrue("Expected strings.xml under ${valuesDir.path}", "strings.xml" in discovered)
        return discovered
    }

    internal fun findOutOfOrderKeys(entries: List<Pair<String, String>>): List<String> {
        val violations = mutableListOf<String>()
        for (i in 1 until entries.size) {
            val (prevName, prevTag) = entries[i - 1]
            val (currName, currTag) = entries[i]
            val cmp = compareValuesBy(currName to currTag, prevName to prevTag, { it.first }, { it.second })
            if (cmp < 0) {
                violations += "$currTag:$currName after $prevTag:$prevName"
            }
        }
        return violations
    }

    @Test
    fun domainStringResourcesAreValidPositionalAndCompletePlurals() {
        val valuesDir = resolveAppFile("src/main/res/values")
        val allXmlFiles = discoverBaseStringCatalogs(valuesDir)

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
            val orderedEntries = mutableListOf<Pair<String, String>>()
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                val name = node.getAttribute("name")
                assertTrue("Resource in $fileName must have a name", name.isNotBlank())
                orderedEntries += name to node.tagName
                val keyId = "${node.tagName}:$name"
                val prev = seenKeys.put(keyId, fileName)
                assertTrue("Duplicate resource $keyId in $prev and $fileName", prev == null)

                when (node.tagName) {
                    "string" -> {
                        totalStrings++
                        val text = node.textContent ?: ""
                        if (node.getAttribute("formatted") != "false") {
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
                            assertFalse(
                                "Unnumbered format specifier in plurals $fileName/$name: \"$text\"",
                                unnumberedFormatRegex.containsMatchIn(text),
                            )
                        }
                        assertTrue("Plurals $fileName/$name must define 'one' quantity", "one" in quantities)
                        assertTrue("Plurals $fileName/$name must define 'other' quantity", "other" in quantities)
                    }
                }
            }
            val outOfOrder = findOutOfOrderKeys(orderedEntries)
            assertTrue(
                "Keys in values/$fileName are not alphabetically sorted (${outOfOrder.take(5)}). " +
                    "Run: python3 tools/ci/sort_string_catalogs.py --fix",
                outOfOrder.isEmpty(),
            )
        }

        assertTrue("Expected >= 400 extracted strings across domain XML files (found $totalStrings)", totalStrings >= 400)
        assertTrue("Expected >= 5 plurals entries across XML files (found $totalPlurals)", totalPlurals >= 5)
    }

    private fun localeDirToBcp47Tag(localeDirName: String): String {
        val qualifier = localeDirName.removePrefix("values-")
        return qualifier.replace(Regex("-r([A-Z]{2})$"), "-$1")
    }

    private fun parseEnglishPassthroughAllowlist(file: File): Map<String, Set<String>> {
        val sections = linkedMapOf<String, MutableSet<String>>()
        var currentSection: String? = null
        file.readLines().forEachIndexed { idx, rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            if (line.startsWith("[") && line.endsWith("]")) {
                val sectionName = line.substring(1, line.length - 1).trim()
                currentSection = sectionName
                sections.putIfAbsent(sectionName, linkedSetOf())
            } else {
                val section = requireNotNull(currentSection) {
                    "Allowlist entry before section header at ${file.name}:${idx + 1}: $line"
                }
                sections.getValue(section).add(line)
            }
        }
        return sections
    }

    private val passthroughWhitespaceRegex = Regex("""[\s\u00A0]+""")
    private val passthroughPunctuationRegex = Regex("""[^\p{L}\p{N}\s%$]""")

    private fun normalizeForPassthroughComparison(text: String): String = text
        .lowercase(java.util.Locale.ROOT)
        .let { passthroughPunctuationRegex.replace(it, "") }
        .let { passthroughWhitespaceRegex.replace(it, " ") }
        .trim()

    internal fun findEnglishPassthroughViolations(
        localeDirName: String,
        fileName: String,
        localizedStrings: Map<String, String>,
        localizedPlurals: Map<String, Map<String, String>>,
        baseStrings: Map<String, String>,
        basePlurals: Map<String, Set<String>>,
        allowlist: Map<String, Set<String>>,
    ): List<String> {
        val allowed = (allowlist["global"].orEmpty()) + (allowlist[localeDirName].orEmpty())
        val violations = mutableListOf<String>()
        for ((name, text) in localizedStrings) {
            val baseText = baseStrings[name] ?: continue
            val baseWithoutPlaceholders = formatPlaceholderStripRegex.replace(baseText, "")
            val hasAsciiLetters = baseAsciiLetterRegex.find(baseWithoutPlaceholders) != null
            val isPassthrough = hasAsciiLetters && (
                text.trim() == baseText.trim() ||
                    normalizeForPassthroughComparison(text) == normalizeForPassthroughComparison(baseText)
                )
            if (isPassthrough && "string:$name" !in allowed) {
                violations += "$localeDirName/$fileName:string:$name (\"$text\")"
            }
        }
        for ((name, items) in localizedPlurals) {
            val baseTexts = basePlurals[name] ?: continue
            val normalizedBaseTexts = baseTexts.map(::normalizeForPassthroughComparison).toSet()
            for ((quantity, text) in items) {
                val isPassthrough = text.trim() in baseTexts ||
                    normalizeForPassthroughComparison(text) in normalizedBaseTexts
                if (isPassthrough &&
                    "plurals:$name" !in allowed &&
                    "plurals:$name[$quantity]" !in allowed
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name[$quantity] (\"$text\")"
                }
            }
        }
        return violations
    }

    private val requiredProtocolSchemes = listOf(
        "secondlife://",
        "hop://",
        "wss://",
        "https://",
        "http://",
        "sl://",
        "mailto:",
    )

    private val targetScriptRegexByLocale = mapOf(
        "values-ar" to Regex("""[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF]"""),
        "values-ja" to Regex("""[\u3040-\u309F\u30A0-\u30FF\u4E00-\u9FFF]"""),
        "values-ko" to Regex("""[\uAC00-\uD7AF\u1100-\u11FF\u3130-\u318F]"""),
        "values-ru" to Regex("""[\u0400-\u04FF]"""),
        "values-zh-rCN" to Regex("""[\u4E00-\u9FFF]"""),
    )

    private val formatPlaceholderStripRegex = Regex(
        """%(?:\d+\$)?(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?[sdfoxegacSDX]|%%""",
    )
    private val hallucinatedSymbolRegex = Regex("""[♥ღ❤]""")
    private val asteriskOnlyRegex = Regex("""^[\s*]+$""")
    private val parenEchoRegex = Regex("""([A-Za-z]{3,})\s*\(\s*\1\s*\)""", RegexOption.IGNORE_CASE)
    private val doubleEscapedXmlEntityRegex = Regex("""&amp;(?:amp|lt|gt|quot|apos);""")
    private val xmlCommentRegex = Regex("""<!--[\s\S]*?-->""")
    private val xmlStringElementRegex = Regex("""<string\b([^>]*)>([\s\S]*?)</string>""")
    private val xmlPluralsElementRegex = Regex("""<plurals\b([^>]*)>([\s\S]*?)</plurals>""")
    private val xmlItemElementRegex = Regex("""<item\b([^>]*)>([\s\S]*?)</item>""")
    private val xmlQuantityAttrRegex = Regex("""\bquantity\s*=\s*"([^"]+)"""")
    private val unescapedDoubleQuoteRegex = Regex("(?<!\\\\)(?:\\\\\\\\)*\"")
    private val escapedCurlyApostropheRegex = Regex("""(?<!\\)(?:\\\\)*\\\u2019""")
    private val combiningDiacriticsRegex = Regex("""\p{Mn}+""")
    private val latinScriptLocales = setOf("values-es", "values-fr", "values-pt-rBR", "values-de", "values-it")
    private val englishStatusPrefixRegex = Regex("""^(?:Off|Active|Enabled|Disabled)\s*[—–\-]""")
    private val englishSafetyPhraseRegex = Regex(
        """\b(?:PANIC STOP|1-Tap|Hide Control|Re-Stop)\b""",
        RegexOption.IGNORE_CASE,
    )

    private data class GlossaryRule(
        val localeDirName: String,
        val category: String,
        val basePattern: Regex,
        val bannedPattern: Regex,
        val baseExcludePattern: Regex? = null,
        val keyExcludePattern: Regex? = null,
    )

    // Regexes intentionally kept 1:1 with tools/ci/check_xml_localization_guardrails.py.
    private val arabicHallucinatedAlifPrefixRegex = Regex("""^\s*\(أ\)""")
    private val arabicDiacriticsRegex = Regex("""[\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED]+""")
    private val baseLetterAPrefixRegex = Regex("""^\s*\([Aa]\)""")
    private val zhTrailingNameArtifactRegex = Regex("""Name\s*$""")
    private val zhBaseSeparatorRegex = Regex("""[·→]""")
    private val zhCorruptedSeparatorRegex = Regex("""\^|\\(?!['"ntr@?u])""")
    private val hallucinatedDesktopMnemonicRegex = Regex("""[\(（](?:\s+[A-Za-z]\s*|\s*[A-Za-z]\s+)[\)）]""")

    private fun compileManifestRegex(pattern: String, ignoreCase: Boolean): Regex = if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)

    private fun loadGlossaryRules(): List<GlossaryRule> {
        val manifestFile = resolveAppFile("src/test/resources/localization/glossary_rules.json")
        val root = Json.parseToJsonElement(readUtf8(manifestFile)).jsonObject
        val rawRules = root["rules"]?.jsonArray
            ?: error("Expected non-empty 'rules' array in ${manifestFile.path}")
        require(rawRules.isNotEmpty()) { "Expected non-empty 'rules' array in ${manifestFile.path}" }
        return rawRules.map { element ->
            val obj = element.jsonObject
            val baseExclude = obj["baseExcludePattern"]?.jsonPrimitive?.content
            val keyExclude = obj["keyExcludePattern"]?.jsonPrimitive?.content
            GlossaryRule(
                localeDirName = obj.getValue("localeDirName").jsonPrimitive.content,
                category = obj.getValue("category").jsonPrimitive.content,
                basePattern = compileManifestRegex(
                    pattern = obj.getValue("basePattern").jsonPrimitive.content,
                    ignoreCase = obj["baseIgnoreCase"]?.jsonPrimitive?.booleanOrNull ?: false,
                ),
                bannedPattern = compileManifestRegex(
                    pattern = obj.getValue("bannedPattern").jsonPrimitive.content,
                    ignoreCase = obj["bannedIgnoreCase"]?.jsonPrimitive?.booleanOrNull ?: false,
                ),
                baseExcludePattern = baseExclude?.let {
                    compileManifestRegex(
                        pattern = it,
                        ignoreCase = obj["baseExcludeIgnoreCase"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                },
                keyExcludePattern = keyExclude?.let {
                    compileManifestRegex(
                        pattern = it,
                        ignoreCase = obj["keyExcludeIgnoreCase"]?.jsonPrimitive?.booleanOrNull ?: false,
                    )
                },
            )
        }
    }

    // Shared with tools/ci/check_xml_localization_guardrails.py via glossary_rules.json.
    private val glossaryRules: List<GlossaryRule> by lazy { loadGlossaryRules() }

    // Technical unit plurals where Arabic intentionally keeps identical forms across all CLDR quantities.
    private val arabicIdenticalPluralAllowlist = setOf(
        "chat_ai_digest_slurls_badge",
    )

    // Russian plurals intentionally exempt from plural-inflection checks (for example invariant nouns or unit templates).
    private val russianPluralInflectionAllowlist = emptySet<String>()
    private val russianParentheticalPluralRegex = Regex("""\(ов\)""", RegexOption.IGNORE_CASE)
    private val russianGenitivePluralAfterCountRegex = Regex(
        """%1\${'$'}d\s+(?:[\p{IsCyrillic}]{2,}(?:ых|их)\s+)?[\p{IsCyrillic}]{2,}(?:ов|ев|ей|ек|ок)(?![\p{IsCyrillic}])""",
        RegexOption.IGNORE_CASE,
    )
    private val russianObliqueCountGovernorRegex = Regex(
        """(?:^|[^\p{IsCyrillic}])(?:у|из|для|после|среди|до|от|без|около|более|менее|всех|поиск|копирование|надевание|отправка|связыванием|обновление|получение)\s+$""",
        RegexOption.IGNORE_CASE,
    )

    private fun hasRussianNominativeGenitivePluralAfterCount(text: String): Boolean {
        val match = russianGenitivePluralAfterCountRegex.find(text) ?: return false
        val prefix = text.substring(0, match.range.first)
        return russianObliqueCountGovernorRegex.find(prefix) == null
    }
    private val repeatedWordRegex = Regex(
        """(?<![\p{L}\p{N}_])([\p{L}\p{N}_]{2,})(?:[\s・.,،\-]+\1){1,}(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE,
    )
    private val repeatedNonLatinChunkRegex = Regex("""([\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF]{2,8})(?:[\s・.,،]*\1){1,}""")
    private val repeatedSeparatedCharRegex = Regex(
        """(?<![\p{L}\p{N}_])([^\s\d.,:;!?()\[\]{}\-/\\])(?:[\s・.]+\1){1,}(?![\p{L}\p{N}_])""",
    )
    private val japaneseWholeDupRegex = Regex("""^([\u3040-\u30FF\u4E00-\u9FFF]{2,10})[\s・]*\1(?:[\s・]*\1)*$""")
    private val repetitionExemptPhrases = listOf(
        "Sie sie",
        "vous vous",
        "サインイン",
        "スターター",
        "アイデンティティ",
        "オーバーレイ レイアウト",
        "오버레이 레이아웃",
        "プライバシーシールド",
        "オフラインインベントリ",
    )
    private val uriStripRegex = Regex("""(?:https?|wss?|secondlife|hop|sl)://\S+|mailto:\S+""", RegexOption.IGNORE_CASE)
    private val exemptEnglishPhrasesRegex = Regex(
        """\b(?:Bakes on Mesh|Second Life Marketplace|Second Life\s*/\s*OpenSim|Second Life ModifyLand|Second Life Twin-Stick|Lovense Standard API|Lovense Remote\s*/\s*Connect|Lovense Remote|Lovense Connect|Push-to-Talk|Wi-Fi\s*/\s*LAN|OpenGL ES|Filament PBR|Picture-in-Picture|Multi-LOD LLMesh|kHz Mono Ogg Vorbis|Mono Ogg Vorbis|Kaleaon/Linkpoint-Android|YYYY-MM-DD\s+HH:MM)\b""",
        RegexOption.IGNORE_CASE,
    )

    // Kept 1:1 with tools/ci/check_xml_localization_guardrails.py.
    private val protocolJargonDenylistRegex = Regex(
        """\b(?:SendUserReportWithScreenshot|GroupBanList|ModifyMaterialParams|ObjectMedia|ModifyRegion|UpdateMaterialAgentInventory|RetrieveNavMeshSrc|SimConsoleAsync|SimConsole|RenderMaterials|GetObjectCost|EstateChangeInfo|DispatchRegionInfo|ExtEnvironment|AISv3|UDP|HTTP\s+404/410|XML-RPC|LLSD(?:\s+XML)?|linden_genepool|Android\s+Keystore|Keystore|MFA\s+(?:device\s+)?hashes?|malformed\s+JSON|Schema\s+v(?:1\s+JSON|\d+|%\d+[$]d)|backup\s+schema\s+version|ANRs?|coroutine|circuit\s+request|capabilities\s+endpoint|Combat\s+2\.0\s+capability|upload\s+capability|AES-GCM\s+Keystore)\b""",
    )

    // Explicit key-based allowlist for developer-only console/settings screens,
    // network-proxy controls, performance overlays, MCP control center, and
    // expanded technical-detail diagnostic labels.
    private val protocolJargonKeyAllowlist = setOf(
        "core_syschat_updated_pbr_terrain",
        "diagnostics_network_panel_subtitle",
        "diagnostics_udp_inbound_label",
        "diagnostics_udp_outbound_label",
        "qr_mcp_include_secrets_summary",
        "settings_cellular_data_saver_breakdown_udp",
        "settings_connection_max_bandwidth_summary",
        "settings_mcp_control_center_bearer_token_android_keystore",
        "settings_mcp_control_center_internet_security_active_tls_https",
        "settings_proxy_error_other_http_requires_socks5",
        "settings_proxy_socks5_enable_summary",
        "settings_proxy_socks5_enable_title",
        "settings_proxy_socks5_section",
        "settings_proxy_status_socks5",
        "settings_proxy_status_socks5_and_http",
        "shell_dev_auto_capture_enabled_summary",
        "technical_details_missing_capability",
        "world_perf_overlay_network_resend_rate",
        "world_perf_overlay_network_udp",
    )
    private val embeddedEnglishRunRegex = Regex("""\b[A-Za-z]{2,}(?:[\s\-/]+[A-Za-z]{2,}){2,}\b""")

    // Kept 1:1 with tools/ci/check_xml_localization_guardrails.py.
    private val nonLatinEnglishUiLeakRegex = Regex(
        """(?<![A-Za-z0-9_/-])(?:Active|Enabled|Disabled|Paused|Panic|Saved|Copy|Unpack\s+Box|Settings|Advanced|Safety|Preview|Download|Physics|Server|Saver)(?![A-Za-z0-9_/-])""",
    )
    private val baseAsciiLetterRegex = Regex("""[A-Za-z]""")
    private val baseAsciiWordRegex = Regex("""[A-Za-z]{2,}""")
    private val anyUnicodeLetterRegex = Regex("""\p{L}""")
    private val time12HourRegex = Regex("""\b\d{1,2}:\d{2}\s*(?:AM|PM)\b""", RegexOption.IGNORE_CASE)
    private val time24HourRegex = Regex("""\b\d{1,2}:\d{2}\b""")
    private val xmlNameAttrRegex = Regex("""\bname\s*=\s*"([^"]+)"""")

    // Kept 1:1 with tools/ci/check_xml_localization_guardrails.py.
    private val longProseMinRatioByLocale = mapOf(
        "values-es" to 0.70,
        "values-pt-rBR" to 0.70,
        "values-fr" to 0.70,
        "values-de" to 0.70,
        "values-it" to 0.70,
        "values-ru" to 0.70,
        "values-ar" to 0.55,
        "values-ja" to 0.30,
        "values-ko" to 0.30,
        "values-zh-rCN" to 0.20,
    )
    private val singleSentenceIdiomAllowlist = mapOf(
        "values-es" to setOf("error_recovery_reconnecting"),
        "values-pt-rBR" to setOf("error_recovery_reconnecting"),
    )
    private val sentenceNumPrefixRegex = Regex("""^\s*\d+\.\s+""")
    private val sentenceUrlRegex = Regex(
        """\b(?:https?|wss?|sl|secondlife)://[^\s]*?(?=[.!?。！？؟)]*(?:\s|$))""",
        RegexOption.IGNORE_CASE,
    )
    private val sentenceDomainRegex = Regex(
        """(?:\*?\.|\b)(?:[a-z0-9-]+\.)+(?:com|org|net|io|dev|app|club|edu|gov|gg|me|info)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val sentenceFileExtRegex = Regex("""(?<!\w)\.[a-z0-9]{1,8}\b""", RegexOption.IGNORE_CASE)
    private val sentenceIpv4OrDecimalRegex = Regex("""\b[vV]?\d+(?:\.\d+)+\b""")
    private val sentenceEllipsisRegex = Regex("""\.\.\.|…""")
    private val sentenceAbbrevRegex = Regex(
        """\b(?:e\.g|i\.e|vs|etc|approx|est|min|max|sec|hr|hrs|no|L|R|Mr|Mrs|Ms|Dr|St)\.""",
        RegexOption.IGNORE_CASE,
    )
    private val sentenceQuotedSpanRegex = Regex(
        """(?:^|\s)(?:\\'|'|\\"|“|«)[^'"”»\n]{2,80}(?:\\'|'|\\"|”|»)(?=\s|$|[.,;:!?)])""",
    )
    private val sentenceTerminatorRegex = Regex("""[.!?。！？؟]+""")
    private val sentenceWordCharRegex = Regex("""[\p{L}\p{N}]""")

    internal fun countSentences(text: String): Int {
        var cleaned = text.trim()
        if (cleaned.isEmpty()) return 0
        cleaned = sentenceNumPrefixRegex.replace(cleaned, "")
        cleaned = sentenceUrlRegex.replace(cleaned, " ")
        cleaned = sentenceDomainRegex.replace(cleaned, " ")
        cleaned = sentenceFileExtRegex.replace(cleaned, " ")
        cleaned = formatPlaceholderStripRegex.replace(cleaned, " ")
        cleaned = sentenceIpv4OrDecimalRegex.replace(cleaned, " ")
        cleaned = sentenceEllipsisRegex.replace(cleaned, " ")
        cleaned = sentenceAbbrevRegex.replace(cleaned, " ")
        cleaned = sentenceQuotedSpanRegex.replace(cleaned, " quoted ")
        return sentenceTerminatorRegex.split(cleaned).count { part ->
            sentenceWordCharRegex.find(part.trim()) != null
        }
    }

    internal fun cleanProseLength(text: String): Int {
        val withoutPlaceholders = formatPlaceholderStripRegex.replace(text, "")
        return passthroughWhitespaceRegex.replace(withoutPlaceholders, " ").trim().length
    }

    internal fun findTruncationReason(
        localeDirName: String,
        stringName: String,
        baseText: String,
        localizedText: String,
    ): String? {
        val baseSentences = countSentences(baseText)
        if (baseSentences < 2) return null
        val baseLen = cleanProseLength(baseText)
        if (baseLen < 30) return null
        val locSentences = countSentences(localizedText)
        val locLen = cleanProseLength(localizedText)
        val ratio = if (baseLen > 0) locLen.toDouble() / baseLen.toDouble() else 1.0

        val idiomAllowed = singleSentenceIdiomAllowlist[localeDirName].orEmpty()
        if (locSentences < baseSentences && stringName !in idiomAllowed) {
            when (localeDirName) {
                "values-zh-rCN" -> {
                    if (("，" !in localizedText && "," !in localizedText) || ratio < 0.22) {
                        return "dropped sentence(s): expected>=$baseSentences actual=$locSentences " +
                            "ratio=${"%.2f".format(Locale.ROOT, ratio)}"
                    }
                }

                "values-ar" -> {
                    if (ratio < 0.72) {
                        return "dropped sentence(s): expected>=$baseSentences actual=$locSentences " +
                            "ratio=${"%.2f".format(Locale.ROOT, ratio)}"
                    }
                }

                else -> {
                    return "dropped sentence(s): expected>=$baseSentences actual=$locSentences " +
                        "ratio=${"%.2f".format(Locale.ROOT, ratio)}"
                }
            }
        }

        val minLongRatio = longProseMinRatioByLocale[localeDirName]
        if (minLongRatio != null && baseLen >= 120 && ratio < minLongRatio) {
            return "short multi-sentence translation: ratio=${"%.2f".format(Locale.ROOT, ratio)} < " +
                "${"%.2f".format(Locale.ROOT, minLongRatio)} (base_len=$baseLen, loc_len=$locLen)"
        }

        return null
    }

    private fun hasUnescapedDoubleQuote(body: String): Boolean {
        val target = if (body.length >= 2 &&
            body.startsWith("\"") &&
            body.endsWith("\"") &&
            (body[1].isWhitespace() || body[body.length - 2].isWhitespace())
        ) {
            body.drop(1).dropLast(1)
        } else {
            body
        }
        return unescapedDoubleQuoteRegex.find(target) != null
    }

    internal fun findRawXmlEntityViolations(
        localeDirName: String,
        fileName: String,
        rawXml: String,
    ): List<String> {
        val violations = mutableListOf<String>()
        rawXml.lineSequence().forEachIndexed { idx, line ->
            if (doubleEscapedXmlEntityRegex.find(line) != null) {
                val key = xmlNameAttrRegex.find(line)?.groupValues?.get(1) ?: "line:${idx + 1}"
                violations += "$localeDirName/$fileName:$key [double_escaped_entity] (\"${line.trim()}\")"
            }
        }
        val withoutComments = xmlCommentRegex.replace(rawXml, "")
        for (match in generateSequence(xmlStringElementRegex.find(withoutComments)) { it.next() }) {
            val attrs = match.groupValues[1]
            val body = match.groupValues[2]
            val key = xmlNameAttrRegex.find(attrs)?.groupValues?.get(1) ?: "unknown"
            if (hasUnescapedDoubleQuote(body)) {
                violations += "$localeDirName/$fileName:string:$key [unescaped_double_quote] (\"${body.trim()}\")"
            }
            if (escapedCurlyApostropheRegex.find(body) != null) {
                violations += "$localeDirName/$fileName:string:$key [escaped_curly_apostrophe] (\"${body.trim()}\")"
            }
        }
        for (pluralMatch in generateSequence(xmlPluralsElementRegex.find(withoutComments)) { it.next() }) {
            val pluralAttrs = pluralMatch.groupValues[1]
            val pluralName = xmlNameAttrRegex.find(pluralAttrs)?.groupValues?.get(1) ?: "unknown"
            val pluralBody = pluralMatch.groupValues[2]
            for (itemMatch in generateSequence(xmlItemElementRegex.find(pluralBody)) { it.next() }) {
                val itemAttrs = itemMatch.groupValues[1]
                val itemBody = itemMatch.groupValues[2]
                val quantity = xmlQuantityAttrRegex.find(itemAttrs)?.groupValues?.get(1) ?: "unknown"
                if (hasUnescapedDoubleQuote(itemBody)) {
                    violations += "$localeDirName/$fileName:plurals:$pluralName[$quantity] [unescaped_double_quote] (\"${itemBody.trim()}\")"
                }
                if (escapedCurlyApostropheRegex.find(itemBody) != null) {
                    violations += "$localeDirName/$fileName:plurals:$pluralName[$quantity] [escaped_curly_apostrophe] (\"${itemBody.trim()}\")"
                }
            }
        }
        return violations
    }

    private fun stripRepetitionExemptions(text: String): String {
        var cleaned = formatPlaceholderStripRegex.replace(text, " 0 ")
        for (phrase in repetitionExemptPhrases) {
            cleaned = cleaned.replace(phrase, " 0 ")
        }
        return cleaned
    }

    private fun hasRepetitionLoop(text: String, localeDirName: String): Boolean {
        val cleaned = combiningDiacriticsRegex.replace(stripRepetitionExemptions(text), "")
        if (repeatedWordRegex.find(cleaned) != null) return true
        if (repeatedNonLatinChunkRegex.find(cleaned) != null) return true
        if (repeatedSeparatedCharRegex.find(cleaned) != null) return true
        if (localeDirName == "values-ja" && japaneseWholeDupRegex.matches(cleaned.trim())) return true
        return false
    }

    // These exact protocol/product identifiers occur in the two bridge-help resources.
    // The prim name must stay byte-for-byte intact for setup; the prose is still localized.
    private val lslBridgeObjectNameRegex = Regex("""(?<![A-Za-z0-9_])#Linkpoint LSL Bridge v1\.0(?![A-Za-z0-9_]|\.[0-9])""")
    private val lslBridgeProductNames = listOf(
        Regex("""(?<![A-Za-z0-9_#])Firestorm LSL Bridge(?![A-Za-z0-9_])"""),
        Regex("""(?<![A-Za-z0-9_#])Linkpoint LSL Bridge(?![A-Za-z0-9_])"""),
    )

    private fun hasEmbeddedEnglishRun(text: String, resourceLabel: String, baseText: String): Boolean {
        val withoutPlaceholders = formatPlaceholderStripRegex.replace(text, " ")
        val withoutUris = uriStripRegex.replace(withoutPlaceholders, " ")
        var withoutExempt = exemptEnglishPhrasesRegex.replace(withoutUris, " ")
        if (resourceLabel == "string:lsl_bridge_setup_guide_body" ||
            resourceLabel == "string:lsl_bridge_no_bridge_hint"
        ) {
            if (resourceLabel == "string:lsl_bridge_setup_guide_body" &&
                lslBridgeObjectNameRegex.find(baseText) != null
            ) {
                withoutExempt = lslBridgeObjectNameRegex.replace(withoutExempt, " ")
            }
            for (product in lslBridgeProductNames) {
                if (product.find(baseText) != null) {
                    withoutExempt = product.replace(withoutExempt, " ")
                }
            }
        }
        return embeddedEnglishRunRegex.find(withoutExempt) != null
    }

    private fun findNonLatinEnglishUiLeakTokens(text: String): List<String> {
        val withoutPlaceholders = formatPlaceholderStripRegex.replace(text, " ")
        val withoutUris = uriStripRegex.replace(withoutPlaceholders, " ")
        val cleaned = exemptEnglishPhrasesRegex.replace(withoutUris, " ")
        return nonLatinEnglishUiLeakRegex.findAll(cleaned).map { it.value }.toSortedSet().toList()
    }

    internal fun hasBalancedParentheses(text: String): Boolean {
        var depth = 0
        for (ch in text) {
            when (ch) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth < 0) return false
                }
            }
        }
        return depth == 0
    }

    private fun isValidTime12To24Conversion(baseText: String, localizedText: String): Boolean = time12HourRegex.find(baseText) != null && time24HourRegex.find(localizedText) != null

    private fun checkSemanticQualityForEntry(
        localeDirName: String,
        fileName: String,
        resourceLabel: String,
        allowlistKeys: List<String>,
        baseText: String,
        localizedText: String,
        allowed: Set<String>,
        violations: MutableList<String>,
    ) {
        val isAllowlisted = allowlistKeys.any { it in allowed }

        // 1. SentencePiece unknown token (U+2047 ⁇)
        if ("\u2047" in localizedText && "\u2047" !in baseText) {
            violations += "$localeDirName/$fileName:$resourceLabel [u2047_unk] (\"$localizedText\")"
        }

        // 2. NMT repetition loops, hallucinated symbols, asterisk-only garbage, parenthesized echo loops
        if (hallucinatedSymbolRegex.find(localizedText) != null && hallucinatedSymbolRegex.find(baseText) == null) {
            violations += "$localeDirName/$fileName:$resourceLabel [symbol_hallucination] (\"$localizedText\")"
        }
        if (asteriskOnlyRegex.matches(localizedText) && !asteriskOnlyRegex.matches(baseText)) {
            violations += "$localeDirName/$fileName:$resourceLabel [asterisk_only] (\"$localizedText\")"
        }
        if (parenEchoRegex.find(localizedText) != null && parenEchoRegex.find(baseText) == null) {
            violations += "$localeDirName/$fileName:$resourceLabel [paren_echo] (\"$localizedText\")"
        }
        if (hasRepetitionLoop(localizedText, localeDirName) && !hasRepetitionLoop(baseText, localeDirName)) {
            violations += "$localeDirName/$fileName:$resourceLabel [repetition_loop] (\"$localizedText\")"
        }

        // 3. Exact lowercase protocol scheme preservation
        for (scheme in requiredProtocolSchemes) {
            if (scheme in baseText && scheme !in localizedText) {
                violations += "$localeDirName/$fileName:$resourceLabel [uri_scheme:$scheme] (\"$localizedText\")"
            }
        }

        // 4. Ampersand-to-escaped-quote substitution (\" replacing base &)
        if ("&" in baseText && "&" !in localizedText && "\\\"" in localizedText && "\\\"" !in baseText) {
            violations += "$localeDirName/$fileName:$resourceLabel [amp_to_quote] (\"$localizedText\")"
        }

        val isTimeConversion = isValidTime12To24Conversion(baseText, localizedText)
        val baseWithoutPlaceholders = formatPlaceholderStripRegex.replace(baseText, "")
        val locWithoutPlaceholders = formatPlaceholderStripRegex.replace(localizedText, "")

        // 5. Target-script presence in non-Latin locales
        val scriptRegex = targetScriptRegexByLocale[localeDirName]
        if (scriptRegex != null &&
            !isAllowlisted &&
            !isTimeConversion &&
            baseAsciiLetterRegex.find(baseWithoutPlaceholders) != null &&
            scriptRegex.find(localizedText) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [missing_target_script] (\"$localizedText\")"
        }

        // 6. Placeholder-only translation when base English contains non-placeholder prose words
        if (!isAllowlisted &&
            !isTimeConversion &&
            baseAsciiWordRegex.find(baseWithoutPlaceholders) != null &&
            anyUnicodeLetterRegex.find(locWithoutPlaceholders) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [placeholder_only] (\"$localizedText\")"
        }

        // 7. Embedded English prose run (3+ consecutive ASCII words) in non-Latin locales
        if (scriptRegex != null &&
            !isAllowlisted &&
            hasEmbeddedEnglishRun(localizedText, resourceLabel, baseText)
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [embedded_english] (\"$localizedText\")"
        }

        if (resourceLabel == "string:lsl_bridge_setup_guide_body" &&
            lslBridgeObjectNameRegex.find(baseText) != null &&
            lslBridgeObjectNameRegex.find(localizedText) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [lsl_bridge_object_identifier_changed] (\"$localizedText\")"
        }

        // 8. Arabic RTL directional arrow must flip LTR → / ASCII -> to RTL ←
        if (localeDirName == "values-ar" &&
            (("→" in baseText && "→" in localizedText) || "->" in localizedText)
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [unflipped_rtl_arrow] (\"$localizedText\")"
        }

        // 9. Untranslated English status prefixes (Off —, Active —, Enabled —, Disabled —) in Latin-script locales
        if (localeDirName in latinScriptLocales &&
            !isAllowlisted &&
            englishStatusPrefixRegex.find(localizedText.trim()) != null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [english_status_prefix] (\"$localizedText\")"
        }

        // 10. Untranslated English safety command phrases in Latin-script locales
        if (localeDirName in latinScriptLocales &&
            !isAllowlisted &&
            englishSafetyPhraseRegex.find(localizedText) != null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [english_safety_phrase] (\"$localizedText\")"
        }

        // 11. Multi-sentence truncation (dropped sentences or severe length-ratio drop on long prose)
        if (!isAllowlisted && resourceLabel.startsWith("string:")) {
            val stringName = resourceLabel.removePrefix("string:")
            val truncationReason = findTruncationReason(
                localeDirName = localeDirName,
                stringName = stringName,
                baseText = baseText,
                localizedText = localizedText,
            )
            if (truncationReason != null) {
                violations += "$localeDirName/$fileName:$resourceLabel [truncated_translation] ($truncationReason: \"$localizedText\")"
            }
        }

        // 12. Hallucinated Arabic "(أ)" list prefix absent from base English text
        if (localeDirName == "values-ar" &&
            arabicHallucinatedAlifPrefixRegex.find(localizedText) != null &&
            baseLetterAPrefixRegex.find(baseText) == null &&
            "(أ)" !in baseText
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [arabic_hallucinated_alif_prefix] (\"$localizedText\")"
        }

        // 12b. Stray KDE desktop trailing "Name" suffix in Simplified Chinese absent from base English text
        if (localeDirName == "values-zh-rCN" &&
            zhTrailingNameArtifactRegex.find(localizedText) != null &&
            zhTrailingNameArtifactRegex.find(baseText) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [zh_trailing_name_artifact] (\"$localizedText\")"
        }

        // 12c. Corrupted "^" or "\" separator in Simplified Chinese where base uses "·" or "→"
        if (localeDirName == "values-zh-rCN" &&
            zhBaseSeparatorRegex.find(baseText) != null &&
            zhCorruptedSeparatorRegex.find(baseText) == null &&
            zhCorruptedSeparatorRegex.find(localizedText) != null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [zh_separator_corruption] (\"$localizedText\")"
        }

        // 12d. Hallucinated spaced desktop accelerator tokens such as "( A)" or "( E)" absent from base English text
        if (hallucinatedDesktopMnemonicRegex.find(localizedText) != null &&
            hallucinatedDesktopMnemonicRegex.find(baseText) == null
        ) {
            violations += "$localeDirName/$fileName:$resourceLabel [hallucinated_desktop_mnemonic] (\"$localizedText\")"
        }

        // 13. Base-text-conditioned domain glossary and NMT jargon guardrails
        val glossaryMatchText = if (localeDirName == "values-ar") {
            arabicDiacriticsRegex.replace(localizedText, "")
        } else {
            localizedText
        }
        val resourceName = resourceLabel.substringAfter(':').substringBefore('[')
        for (rule in glossaryRules) {
            if (rule.localeDirName != "*" && rule.localeDirName != localeDirName) continue
            if (rule.keyExcludePattern?.find(resourceName) != null) continue
            if (rule.basePattern.find(baseText) == null) continue
            if (rule.baseExcludePattern?.find(baseText) != null) continue
            if (rule.bannedPattern.find(glossaryMatchText) != null) {
                violations += "$localeDirName/$fileName:$resourceLabel [${rule.category}] (\"$localizedText\")"
            }
        }

        // 13b. Unexempted common English UI words leaked inside non-Latin Tier-1 strings
        if (!isAllowlisted && localeDirName in targetScriptRegexByLocale) {
            val leakedTokens = findNonLatinEnglishUiLeakTokens(localizedText)
            if (leakedTokens.isNotEmpty()) {
                violations += "$localeDirName/$fileName:$resourceLabel [non_latin_english_ui_leak] (${leakedTokens.joinToString(", ")}) (\"$localizedText\")"
            }
        }

        // 14. Parenthesis balance when base English is balanced
        if (hasBalancedParentheses(baseText) && !hasBalancedParentheses(localizedText)) {
            violations += "$localeDirName/$fileName:$resourceLabel [unbalanced_parentheses] (\"$localizedText\")"
        }
    }

    internal fun findSemanticQualityViolations(
        localeDirName: String,
        fileName: String,
        localizedStrings: Map<String, String>,
        localizedPlurals: Map<String, Map<String, String>>,
        baseStrings: Map<String, String>,
        basePlurals: Map<String, String>,
        allowlist: Map<String, Set<String>>,
    ): List<String> {
        val allowed = (allowlist["global"].orEmpty()) + (allowlist[localeDirName].orEmpty())
        val violations = mutableListOf<String>()
        for ((name, text) in localizedStrings) {
            val baseText = baseStrings[name] ?: continue
            checkSemanticQualityForEntry(
                localeDirName = localeDirName,
                fileName = fileName,
                resourceLabel = "string:$name",
                allowlistKeys = listOf("string:$name"),
                baseText = baseText,
                localizedText = text,
                allowed = allowed,
                violations = violations,
            )
        }
        for ((name, items) in localizedPlurals) {
            val baseOther = basePlurals[name] ?: continue
            if (localeDirName == "values-ar" &&
                name !in arabicIdenticalPluralAllowlist &&
                "plurals:$name" !in allowed &&
                items.size >= 2
            ) {
                val distinctForms = items.values.map { it.trim() }.toSet()
                val oneForm = items["one"]?.trim()
                val twoForm = items["two"]?.trim()
                val fewForm = items["few"]?.trim()
                val manyForm = items["many"]?.trim()
                val otherForm = items["other"]?.trim()
                if (distinctForms.size == 1) {
                    violations += "$localeDirName/$fileName:plurals:$name [collapsed_arabic_plural] (\"${items.values.first()}\")"
                } else if ("plurals:$name[two]" !in allowed &&
                    oneForm != null &&
                    twoForm != null &&
                    oneForm == twoForm
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [collapsed_arabic_dual] (\"$twoForm\")"
                } else if (twoForm != null &&
                    fewForm != null &&
                    manyForm != null &&
                    otherForm != null &&
                    twoForm == fewForm &&
                    fewForm == manyForm &&
                    manyForm == otherForm
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [collapsed_arabic_non_singular] (\"$twoForm\")"
                } else if (distinctForms.size <= 2) {
                    violations += "$localeDirName/$fileName:plurals:$name [collapsed_arabic_plural_forms] (\"${distinctForms.joinToString(" | ")}\")"
                }
            }
            if (localeDirName == "values-ru" &&
                name !in russianPluralInflectionAllowlist &&
                "plurals:$name" !in allowed &&
                items.size >= 2
            ) {
                val distinctForms = items.values.map { it.trim() }.toSet()
                val oneForm = items["one"]?.trim()
                val fewForm = items["few"]?.trim()
                val manyForm = items["many"]?.trim()
                val parentheticalForm = items.values.firstOrNull { russianParentheticalPluralRegex.find(it) != null }
                if (parentheticalForm != null) {
                    violations += "$localeDirName/$fileName:plurals:$name [russian_parenthetical_plural] (\"$parentheticalForm\")"
                } else if (distinctForms.size == 1 &&
                    oneForm != null &&
                    russianGenitivePluralAfterCountRegex.find(oneForm) != null
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [russian_uninflected_genitive_plural] (\"$oneForm\")"
                } else if (distinctForms.size > 1 &&
                    oneForm != null &&
                    fewForm != null &&
                    oneForm == fewForm
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [russian_collapsed_one_few] (\"$oneForm\")"
                } else if (distinctForms.size > 1 &&
                    fewForm != null &&
                    manyForm != null &&
                    fewForm == manyForm &&
                    hasRussianNominativeGenitivePluralAfterCount(fewForm)
                ) {
                    violations += "$localeDirName/$fileName:plurals:$name [russian_collapsed_few_many_genitive] (\"$fewForm\")"
                }
            }
            for ((quantity, text) in items) {
                checkSemanticQualityForEntry(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    resourceLabel = "plurals:$name[$quantity]",
                    allowlistKeys = listOf("plurals:$name", "plurals:$name[$quantity]"),
                    baseText = baseOther,
                    localizedText = text,
                    allowed = allowed,
                    violations = violations,
                )
            }
        }
        return violations
    }

    @Test
    fun tier1LocalePacksHaveFullKeyPluralAndPlaceholderParity() {
        val gradleFile = resolveAppFile("build.gradle.kts")
        assertTrue("Expected app/build.gradle.kts at ${gradleFile.path}", gradleFile.isFile)
        val gradleText = gradleFile.readText()
        assertTrue(
            "app/build.gradle.kts must enable automatic per-app localeConfig generation (generateLocaleConfig = true)",
            Regex("""generateLocaleConfig\s*=\s*true""").containsMatchIn(gradleText),
        )

        val resDir = resolveAppFile("src/main/res")
        val resourcesProps = File(resDir, "resources.properties")
        assertTrue("Expected app/src/main/res/resources.properties", resourcesProps.isFile)
        assertTrue(
            "app/src/main/res/resources.properties must declare unqualifiedResLocale=en",
            resourcesProps.readLines().any { it.trim() == "unqualifiedResLocale=en" },
        )

        val baseDir = File(resDir, "values")
        val xmlFiles = discoverBaseStringCatalogs(baseDir)
        assertTier1CatalogParity(resDir, xmlFiles)
    }

    @Test
    fun settingsCatalogHasFullTier1ParityAndSemanticQuality() {
        val resDir = resolveAppFile("src/main/res")
        Assume.assumeTrue(
            "Split values/strings_settings.xml required for isolated settings catalog parity",
            !isExplicitSlimExport(resDir),
        )
        assertTier1CatalogParity(resDir, listOf("strings_settings.xml"))
    }

    internal fun assertTier1CatalogParity(resDir: File, xmlFiles: List<String>) {
        val baseDir = File(resDir, "values")

        val tier1Locales = linkedMapOf(
            "values-es" to setOf("one", "many", "other"),
            "values-pt-rBR" to setOf("one", "many", "other"),
            "values-fr" to setOf("one", "many", "other"),
            "values-de" to setOf("one", "other"),
            "values-it" to setOf("one", "many", "other"),
            "values-ru" to setOf("one", "few", "many", "other"),
            "values-ja" to setOf("other"),
            "values-ko" to setOf("other"),
            "values-zh-rCN" to setOf("other"),
            "values-ar" to setOf("zero", "one", "two", "few", "many", "other"),
        )

        // Verify 1:1 directory-to-BCP-47-tag parity with AppLanguages.ALL and actual res/values-* directories.
        val expectedNonEnglishTags = AppLanguages.ALL
            .map { it.tag }
            .filter { it != "en" }
            .toSet()
        val configuredTags = tier1Locales.keys.map(::localeDirToBcp47Tag).toSet()
        assertEquals(
            "Expected tier1Locales directories to match non-English AppLanguages.ALL tags 1:1",
            expectedNonEnglishTags,
            configuredTags,
        )
        val actualLocaleDirs = resDir.listFiles()
            ?.filter { it.isDirectory && it.name.startsWith("values-") && File(it, "strings.xml").isFile }
            ?.map { it.name }
            ?.toSet()
            .orEmpty()
        assertEquals(
            "Expected res/values-* locale directories to match tier1Locales 1:1",
            tier1Locales.keys,
            actualLocaleDirs,
        )

        val allowlistFile = resolveAppFile("src/test/resources/localization/english_passthrough_allowlist.txt")
        assertTrue("Expected passthrough allowlist at ${allowlistFile.path}", allowlistFile.isFile)
        val passthroughAllowlist = parseEnglishPassthroughAllowlist(allowlistFile)
        val validAllowlistSections = setOf("global") + tier1Locales.keys
        val unknownSections = passthroughAllowlist.keys - validAllowlistSections
        assertTrue(
            "Unknown sections in ${allowlistFile.name}: $unknownSections",
            unknownSections.isEmpty(),
        )

        val unnumberedFormatRegex = Regex("""(?<!%)%(?!%|\d+\$)[sdfoxegacSDX]""")
        val positionalFormatRegex = Regex("""(?<!%)%(\d+)\$(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?([sdfoxegacSDX])""")

        fun extractPlaceholders(text: String): Map<Int, String> {
            val result = mutableMapOf<Int, String>()
            for (match in positionalFormatRegex.findAll(text)) {
                val index = match.groupValues[1].toInt()
                val type = match.groupValues[2].lowercase()
                result[index] = type
            }
            return result
        }

        val factory = DocumentBuilderFactory.newInstance()

        data class BaseStringEntry(
            val translatable: Boolean,
            val formatted: Boolean,
            val text: String,
            val placeholders: Map<Int, String>,
        )

        data class BasePluralEntry(
            val itemTexts: Set<String>,
            val otherText: String,
            val placeholders: Map<Int, String>,
        )

        val baseStringsByFile = mutableMapOf<String, Map<String, BaseStringEntry>>()
        val basePluralsByFile = mutableMapOf<String, Map<String, BasePluralEntry>>()
        val orderingViolations = mutableListOf<String>()
        val missingStringViolations = mutableListOf<String>()
        val missingPluralViolations = mutableListOf<String>()
        val passthroughViolations = mutableListOf<String>()
        val semanticViolations = mutableListOf<String>()

        for (fileName in xmlFiles) {
            val baseFile = File(baseDir, fileName)
            assertTrue("Expected base XML file: ${baseFile.path}", baseFile.isFile)
            semanticViolations += findRawXmlEntityViolations(
                localeDirName = "values",
                fileName = fileName,
                rawXml = readUtf8(baseFile),
            )
            val doc = factory.newDocumentBuilder().parse(baseFile)
            val strings = linkedMapOf<String, BaseStringEntry>()
            val plurals = linkedMapOf<String, BasePluralEntry>()
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                val name = node.getAttribute("name")
                when (node.tagName) {
                    "string" -> {
                        val translatable = node.getAttribute("translatable") != "false"
                        val formatted = node.getAttribute("formatted") != "false"
                        val text = node.textContent ?: ""
                        strings[name] = BaseStringEntry(
                            translatable = translatable,
                            formatted = formatted,
                            text = text,
                            placeholders = if (formatted) extractPlaceholders(text) else emptyMap(),
                        )
                    }

                    "plurals" -> {
                        val items = node.getElementsByTagName("item")
                        var otherPlaceholders = emptyMap<Int, String>()
                        var otherText = ""
                        val itemTexts = mutableSetOf<String>()
                        for (j in 0 until items.length) {
                            val item = items.item(j) as Element
                            val itemText = item.textContent ?: ""
                            itemTexts += itemText.trim()
                            if (item.getAttribute("quantity") == "other") {
                                otherText = itemText
                                otherPlaceholders = extractPlaceholders(itemText)
                            }
                        }
                        plurals[name] = BasePluralEntry(
                            itemTexts = itemTexts,
                            otherText = otherText,
                            placeholders = otherPlaceholders,
                        )
                    }
                }
            }
            baseStringsByFile[fileName] = strings
            basePluralsByFile[fileName] = plurals
        }

        for ((localeDirName, expectedQuantities) in tier1Locales) {
            val localeDir = File(resDir, localeDirName)
            assertTrue("Missing Tier-1 locale directory: ${localeDir.path}", localeDir.isDirectory)

            for (fileName in xmlFiles) {
                val localeFile = File(localeDir, fileName)
                assertTrue("Missing translated catalog: ${localeFile.path}", localeFile.isFile)
                val doc = factory.newDocumentBuilder().parse(localeFile)
                val baseStrings = baseStringsByFile.getValue(fileName)
                val basePlurals = basePluralsByFile.getValue(fileName)

                val expectedTranslatableStrings = baseStrings.filterValues { it.translatable }.keys
                val nonTranslatableStrings = baseStrings.filterValues { !it.translatable }.keys
                val foundStrings = mutableMapOf<String, String>()
                val foundPlurals = mutableMapOf<String, Map<String, String>>()
                val orderedEntries = mutableListOf<Pair<String, String>>()

                val children = doc.documentElement.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    val name = node.getAttribute("name")
                    orderedEntries += name to node.tagName
                    when (node.tagName) {
                        "string" -> {
                            assertFalse(
                                "Non-translatable string $name must be omitted from $localeDirName/$fileName",
                                name in nonTranslatableStrings,
                            )
                            val base = baseStrings[name]
                            assertTrue(
                                "Extra string $name in $localeDirName/$fileName not present in values/$fileName",
                                base != null && base.translatable,
                            )
                            val text = node.textContent ?: ""
                            assertTrue(
                                "Duplicate string $name in $localeDirName/$fileName",
                                foundStrings.put(name, text) == null,
                            )
                            assertTrue(
                                "Blank translation for $name in $localeDirName/$fileName",
                                text.isNotBlank(),
                            )
                            if (base!!.formatted) {
                                assertFalse(
                                    "Unnumbered format specifier in $localeDirName/$fileName/$name: \"$text\"",
                                    unnumberedFormatRegex.containsMatchIn(text),
                                )
                                val actualPlaceholders = extractPlaceholders(text)
                                assertTrue(
                                    "Placeholder mismatch in $localeDirName/$fileName/$name: " +
                                        "expected=${base.placeholders} actual=$actualPlaceholders text=\"$text\"",
                                    actualPlaceholders == base.placeholders,
                                )
                            }
                        }

                        "plurals" -> {
                            val base = basePlurals[name]
                            assertTrue(
                                "Extra plurals $name in $localeDirName/$fileName not present in values/$fileName",
                                base != null,
                            )
                            val items = node.getElementsByTagName("item")
                            val actualQuantities = mutableMapOf<String, String>()
                            for (j in 0 until items.length) {
                                val item = items.item(j) as Element
                                val q = item.getAttribute("quantity")
                                val text = item.textContent ?: ""
                                assertTrue(
                                    "Duplicate quantity '$q' in $localeDirName/$fileName/$name",
                                    actualQuantities.put(q, text) == null,
                                )
                                assertTrue(
                                    "Blank plural '$q' for $name in $localeDirName/$fileName",
                                    text.isNotBlank(),
                                )
                                assertFalse(
                                    "Unnumbered format specifier in $localeDirName/$fileName/$name[$q]: \"$text\"",
                                    unnumberedFormatRegex.containsMatchIn(text),
                                )
                                val actualPlaceholders = extractPlaceholders(text)
                                assertTrue(
                                    "Placeholder mismatch in $localeDirName/$fileName/$name[$q]: " +
                                        "expected=${base!!.placeholders} actual=$actualPlaceholders text=\"$text\"",
                                    actualPlaceholders == base.placeholders,
                                )
                            }
                            assertTrue(
                                "Duplicate plurals $name in $localeDirName/$fileName",
                                foundPlurals.put(name, actualQuantities) == null,
                            )
                            assertTrue(
                                "CLDR plural quantity mismatch in $localeDirName/$fileName/$name: " +
                                    "expected=$expectedQuantities actual=${actualQuantities.keys}",
                                actualQuantities.keys == expectedQuantities,
                            )
                        }
                    }
                }

                val outOfOrder = findOutOfOrderKeys(orderedEntries)
                if (outOfOrder.isNotEmpty()) {
                    orderingViolations += "$localeDirName/$fileName (${outOfOrder.size}): ${outOfOrder.take(5)}"
                }

                val missingStrings = expectedTranslatableStrings - foundStrings.keys
                if (missingStrings.isNotEmpty()) {
                    missingStringViolations += "$localeDirName/$fileName (${missingStrings.size}): ${missingStrings.take(10)}"
                }
                val missingPlurals = basePlurals.keys - foundPlurals.keys
                if (missingPlurals.isNotEmpty()) {
                    missingPluralViolations += "$localeDirName/$fileName (${missingPlurals.size}): ${missingPlurals.take(10)}"
                }

                passthroughViolations += findEnglishPassthroughViolations(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    localizedStrings = foundStrings,
                    localizedPlurals = foundPlurals,
                    baseStrings = baseStrings.mapValues { it.value.text },
                    basePlurals = basePlurals.mapValues { it.value.itemTexts },
                    allowlist = passthroughAllowlist,
                )

                val rawXml = readUtf8(localeFile)
                semanticViolations += findRawXmlEntityViolations(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    rawXml = rawXml,
                )
                semanticViolations += findSemanticQualityViolations(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    localizedStrings = foundStrings,
                    localizedPlurals = foundPlurals,
                    baseStrings = baseStrings.mapValues { it.value.text },
                    basePlurals = basePlurals.mapValues { it.value.otherText },
                    allowlist = passthroughAllowlist,
                )
            }
        }

        val failureSections = buildList {
            if (orderingViolations.isNotEmpty()) {
                add(
                    "Found ${orderingViolations.size} catalog(s) with out-of-order keys " +
                        "(run: python3 tools/ci/sort_string_catalogs.py --fix): ${orderingViolations.take(20)}",
                )
            }
            if (missingStringViolations.isNotEmpty()) {
                add(
                    "Found ${missingStringViolations.size} catalog(s) with missing strings: " +
                        "${missingStringViolations.take(20)}",
                )
            }
            if (missingPluralViolations.isNotEmpty()) {
                add(
                    "Found ${missingPluralViolations.size} catalog(s) with missing plurals: " +
                        "${missingPluralViolations.take(20)}",
                )
            }
            if (passthroughViolations.isNotEmpty()) {
                add(
                    "Found ${passthroughViolations.size} untranslated English passthrough string(s)/plural(s) " +
                        "not in ${allowlistFile.name}: ${passthroughViolations.take(20)}",
                )
            }
            if (semanticViolations.isNotEmpty()) {
                add(
                    "Found ${semanticViolations.size} localization semantic quality violation(s): " +
                        "${semanticViolations.take(20)}",
                )
            }
        }
        assertTrue(
            failureSections.joinToString(separator = "\n"),
            failureSections.isEmpty(),
        )
    }

    @Test
    fun antiEnglishPassthroughValidatorRejectsCopiedEnglishStringsAndPlurals() {
        val baseStrings = mapOf(
            "sample_greeting" to "Welcome to Second Life",
            "sample_brand" to "Second Life",
            "sample_case_punct" to "Close purchase preview",
            "sample_trailing_period" to "Beacon",
            "sample_punctuation_template" to "%1\$s. %2\$s",
        )
        val basePlurals = mapOf(
            "sample_items" to setOf("%1\$d item", "%1\$d items"),
            "sample_cognate_plural" to setOf("%1\$d participant", "%1\$d participants"),
        )
        val allowlist = mapOf(
            "global" to setOf("string:sample_brand"),
            "values-fr" to setOf("plurals:sample_cognate_plural[one]"),
        )

        val violations = findEnglishPassthroughViolations(
            localeDirName = "values-fr",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "sample_greeting" to "Welcome to Second Life",
                "sample_brand" to "Second Life",
                "sample_case_punct" to "Close Purchase Preview",
                "sample_trailing_period" to "Beacon.",
                "sample_punctuation_template" to "%1\$s. %2\$s",
            ),
            localizedPlurals = mapOf(
                "sample_items" to mapOf("one" to "%1\$d item", "other" to "%1\$d objets"),
                "sample_cognate_plural" to mapOf("one" to "%1\$d participant", "other" to "%1\$d participants"),
            ),
            baseStrings = baseStrings,
            basePlurals = basePlurals,
            allowlist = allowlist,
        )

        assertEquals(
            listOf(
                "values-fr/strings.xml:string:sample_greeting (\"Welcome to Second Life\")",
                "values-fr/strings.xml:string:sample_case_punct (\"Close Purchase Preview\")",
                "values-fr/strings.xml:string:sample_trailing_period (\"Beacon.\")",
                "values-fr/strings.xml:plurals:sample_items[one] (\"%1\$d item\")",
                "values-fr/strings.xml:plurals:sample_cognate_plural[other] (\"%1\$d participants\")",
            ),
            violations,
        )
    }

    @Test
    fun semanticQualityValidatorsRejectAllCorruptionClasses() {
        val rawXml = """
            <resources>
                <string name="bad_amp">Conexión &amp;amp; fondo</string>
                <string name="bad_gt">Sonidos &amp;gt; texto</string>
                <string name="bad_lt">A &amp;lt; B</string>
                <string name="bad_quot">&amp;quot;Hola&amp;quot;</string>
                <string name="bad_apos">l&amp;apos;état</string>
                <string name="good_entity">Conexión &amp; fondo</string>
            </resources>
        """.trimIndent()
        val entityViolations = findRawXmlEntityViolations("values-es", "strings_settings.xml", rawXml)
        assertEquals(5, entityViolations.size)
        assertTrue(entityViolations.all { "[double_escaped_entity]" in it })
        assertTrue(entityViolations.any { "bad_amp" in it })
        assertTrue(entityViolations.any { "bad_gt" in it })
        assertTrue(entityViolations.any { "bad_lt" in it })
        assertTrue(entityViolations.any { "bad_quot" in it })
        assertTrue(entityViolations.any { "bad_apos" in it })

        val esViolations = findSemanticQualityViolations(
            localeDirName = "values-es",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "amp_quote" to "Conexión \\\" Antecedentes \\\"",
                "downgraded_wss" to "URL cifrada (ws://)",
                "placeholder_only" to "(%1\$s)",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "amp_quote" to "Connection & Background",
                "downgraded_wss" to "Encrypted URL (wss://)",
                "placeholder_only" to "Allowed (%1\$s)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(esViolations.any { "[amp_to_quote]" in it && "amp_quote" in it })
        assertTrue(esViolations.any { "[uri_scheme:wss://]" in it && "downgraded_wss" in it })
        assertTrue(esViolations.any { "[placeholder_only]" in it && "placeholder_only" in it })

        val deCaseViolations = findSemanticQualityViolations(
            localeDirName = "values-de",
            fileName = "strings_shell.xml",
            localizedStrings = mapOf(
                "scheme_case" to "Tippen Sie auf Secondlife:// oder Hop://",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "scheme_case" to "Tap secondlife:// or hop://",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(deCaseViolations.any { "[uri_scheme:secondlife://]" in it })
        assertTrue(deCaseViolations.any { "[uri_scheme:hop://]" in it })

        val koViolations = findSemanticQualityViolations(
            localeDirName = "values-ko",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "unk_token" to "중간 ⁇",
                "hearts" to "ღ♥ღ❤️❤️❤️❤️ღ♥ღ",
                "asterisks" to "* * *",
                "word_loop" to "배터리 보호기가 활성화된 동안 일시적으로 일시적으로 일시적으로 중지됩니다.",
                "char_loop" to "의 의 의",
                "missing_script" to "Rebaking …",
                "mangled_wss" to "TLS (https:// 또는 wsss://)",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "unk_token" to "Med",
                "hearts" to "Animations",
                "asterisks" to "Connection",
                "word_loop" to "Paused while Battery Saver is enabled.",
                "char_loop" to "Owner",
                "missing_script" to "Rebaking…",
                "mangled_wss" to "TLS (https:// or wss://)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(koViolations.any { "[u2047_unk]" in it && "unk_token" in it })
        assertTrue(koViolations.any { "[symbol_hallucination]" in it && "hearts" in it })
        assertTrue(koViolations.any { "[asterisk_only]" in it && "asterisks" in it })
        assertTrue(koViolations.any { "[repetition_loop]" in it && "word_loop" in it })
        assertTrue(koViolations.any { "[repetition_loop]" in it && "char_loop" in it })
        assertTrue(koViolations.any { "[missing_target_script]" in it && "missing_script" in it })
        assertTrue(koViolations.any { "[uri_scheme:wss://]" in it && "mangled_wss" in it })

        val jaViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "paren_echo" to "COPY(COPY) COPY(COPY)",
                "chunk_loop" to "カムカムカム",
                "sep_char_loop" to "ノ ン ン ン",
                "whole_dup" to "すべて すべて",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "paren_echo" to "COPY",
                "chunk_loop" to "Cam",
                "sep_char_loop" to "N",
                "whole_dup" to "All",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(jaViolations.any { "[paren_echo]" in it && "paren_echo" in it })
        assertTrue(jaViolations.any { "[repetition_loop]" in it && "chunk_loop" in it })
        assertTrue(jaViolations.any { "[repetition_loop]" in it && "sep_char_loop" in it })
        assertTrue(jaViolations.any { "[repetition_loop]" in it && "whole_dup" in it })

        val zhViolations = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "filament_loop" to "物理基底为PBR材料，相接相接相接相接",
                "cjk_2x_loop" to "神通神通",
                "embedded_en" to "加入%1\$s的会员费为L$%2\$s. Tap Virtuary Jong to go.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "filament_loop" to "Physically based PBR materials",
                "cjk_2x_loop" to "Avatars",
                "embedded_en" to "Joining %1\$s has a membership fee of L$%2\$s. Tap Confirm Join to proceed.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(zhViolations.any { "[repetition_loop]" in it && "filament_loop" in it })
        assertTrue(zhViolations.any { "[repetition_loop]" in it && "cjk_2x_loop" in it })
        assertTrue(zhViolations.any { "[embedded_english]" in it && "embedded_en" in it })

        val ptAndArViolations = findSemanticQualityViolations(
            localeDirName = "values-pt-rBR",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "case_insensitive_2x" to "Vamos, vamos.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "case_insensitive_2x" to "Tap: Walk · Hold: TP",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(ptAndArViolations.any { "[repetition_loop]" in it && "case_insensitive_2x" in it })

        val arRtlArrowViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_commerce.xml",
            localizedStrings = mapOf(
                "unflipped_arrow" to "الرسوم المقدّرة: %1\$s  →  المتبقي: %2\$s",
                "embedded_en_ar" to "المنطقة: %1\$s m2 · Not currently marked for sale",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "unflipped_arrow" to "Quoted Fee: %1\$s  →  Remaining: %2\$s",
                "embedded_en_ar" to "Area: %1\$s m² · Not currently marked for sale",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(arRtlArrowViolations.any { "[unflipped_rtl_arrow]" in it && "unflipped_arrow" in it })
        assertTrue(arRtlArrowViolations.any { "[embedded_english]" in it && "embedded_en_ar" in it })

        val koMarketplaceExemptViolations = findSemanticQualityViolations(
            localeDirName = "values-ko",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "exempt_marketplace" to "Second Life Marketplace에서 \"%1\$s\" (ID #%2\$d)을(를) 활성화하시겠습니까?",
                "non_exempt_english" to "Second Life Marketplace에서 Activate this listing now",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "exempt_marketplace" to "Activate \"%1\$s\" (ID #%2\$d) on Second Life Marketplace?",
                "non_exempt_english" to "Activate this listing on Second Life Marketplace?",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(koMarketplaceExemptViolations.none { "exempt_marketplace" in it })
        assertTrue(koMarketplaceExemptViolations.any { "[embedded_english]" in it && "non_exempt_english" in it })

        val jaPrivacyShieldViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings_social.xml",
            localizedStrings = mapOf(
                "exempt_compound" to "返信は送信されませんでした — プライバシーシールドまたはRLVaによってブロックされました。",
                "genuine_loop" to "返信は送信されませんでした — シーシーまたはRLVaによってブロックされました。",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "exempt_compound" to "Reply not sent — blocked by Privacy Shield or RLVa.",
                "genuine_loop" to "Reply not sent — blocked by Privacy Shield or RLVa.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(jaPrivacyShieldViolations.none { "exempt_compound" in it })
        assertTrue(jaPrivacyShieldViolations.any { "[repetition_loop]" in it && "genuine_loop" in it })
    }

    @Test
    fun semanticQualityValidatorsEnforceGlossaryAndArabicPrefixGuardrails() {
        val arBadViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "alif_prefix" to "(أ) تتطلب أوضاع تنعيم الحواف محرك Filament PBR",
                "aa_visa" to "وسائل مكافحة التأشيرات تتطلب محرك Filament PBR",
                "uv_rays" to "تحويل الأشعة فوق البنفسجية والمواد إلى glTF",
                "umbrella_shader" to "تجمع المظلات الذكية المحلية .filamat",
                "insect_bugs" to "لا توجد تقارير حشرية بعد",
                "pastry_paste" to "افتح مجلد الخامات أو المعجنات",
                "free_storage" to "عندما تهبط المخازن مجاناً إلى ما دون العتبة",
                "sim_catalyst" to "في انتظار تأكيد المحفز…",
                "parcel_package" to "ليس لديك إذن لتحرير هذا الطرد",
                "cache_hideout" to "تحذف جميع الملفات المخبأة في %1\$s.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "alif_prefix" to "Anti-aliasing modes require the Filament PBR engine",
                "aa_visa" to "Anti-aliasing modes require the Filament PBR engine",
                "uv_rays" to "Converting UVs and materials to glTF",
                "umbrella_shader" to "Custom .mat shaders compile natively into .filamat",
                "insect_bugs" to "No bug reports captured yet.",
                "pastry_paste" to "Open your Textures folder or paste a texture UUID below.",
                "free_storage" to "Evicts files when free storage drops below threshold",
                "sim_catalyst" to "Waiting for simulator confirmation…",
                "parcel_package" to "You do not have permission to edit this parcel.",
                "cache_hideout" to "Deletes all cached files in %1\$s.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(arBadViolations.any { "[arabic_hallucinated_alif_prefix]" in it && "alif_prefix" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "aa_visa" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "uv_rays" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "umbrella_shader" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "insect_bugs" in it })
        assertTrue(arBadViolations.any { "[glossary_jargon_mistranslation]" in it && "pastry_paste" in it })
        assertTrue(arBadViolations.any { "[glossary_free_or_headroom_mistranslation]" in it && "free_storage" in it })
        assertTrue(arBadViolations.any { "[glossary_ar_domain_mistranslation]" in it && "sim_catalyst" in it })
        assertTrue(arBadViolations.any { "[glossary_ar_domain_mistranslation]" in it && "parcel_package" in it })
        assertTrue(arBadViolations.any { "[glossary_ar_domain_mistranslation]" in it && "cache_hideout" in it })

        // Valid Arabic domain terms and legitimate non-corrupt uses must pass.
        val arGoodViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "valid_eject_on_parcel" to "طرد وتجميد المقيمين في القطع",
                "valid_free_upload" to "رفع مجاني",
                "valid_hideout_non_cache" to "اكتشف المخبأ السري في الجزيرة",
                "valid_domain_terms" to "تم حفظ خصائص قطعة الأرض بتأكيد من المحاكي في ذاكرة التخزين المؤقت.",
                "valid_aa" to "تتطلب أوضاع تنعيم الحواف محرك Filament PBR",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_eject_on_parcel" to "Eject and freeze residents on parcels",
                "valid_free_upload" to "Free Upload",
                "valid_hideout_non_cache" to "Discover the secret hideout on the island",
                "valid_domain_terms" to "Saved parcel properties confirmed by simulator in cache.",
                "valid_aa" to "Anti-aliasing modes require the Filament PBR engine",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), arGoodViolations)

        // Broadened Arabic insect-stem (حشر) guardrails for bug reports and joysticks.
        val arInsectBad = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_shell.xml",
            localizedStrings = mapOf(
                "insect_bugs_plural" to "تقرير حشرات",
                "insect_bugs_def" to "تقارير التشخيص عن الحشرات",
                "insect_joystick" to "حشرة فرح الحركة الافتراضية",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "insect_bugs_plural" to "Send bug report",
                "insect_bugs_def" to "Diagnostics & bug reports",
                "insect_joystick" to "Virtual movement joystick",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(
            setOf(
                """values-ar/strings_shell.xml:string:insect_bugs_plural [glossary_jargon_mistranslation] ("تقرير حشرات")""",
                """values-ar/strings_shell.xml:string:insect_bugs_def [glossary_jargon_mistranslation] ("تقارير التشخيص عن الحشرات")""",
                """values-ar/strings_shell.xml:string:insect_joystick [glossary_jargon_mistranslation] ("حشرة فرح الحركة الافتراضية")""",
            ),
            arInsectBad.toSet(),
        )

        // Unbalanced or inverted parentheses must fail across strings and plurals while valid clarifications pass.
        val parenBadAr = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_commerce.xml",
            localizedStrings = mapOf(
                "inverted_parens" to "المحتويات )غير متاحة(",
                "unclosed_parens" to "(أضف (غريد",
            ),
            localizedPlurals = mapOf(
                "broken_plural" to mapOf(
                    "zero" to "%1\$d عنصر",
                    "one" to "عنصر واحد (%1\$d",
                    "two" to "عنصران (%1\$d)",
                    "few" to "%1\$d عناصر",
                    "many" to "%1\$d عنصرًا",
                    "other" to "%1\$d عنصر",
                ),
            ),
            baseStrings = mapOf(
                "inverted_parens" to "Contents (unavailable)",
                "unclosed_parens" to "Add Grid",
            ),
            basePlurals = mapOf(
                "broken_plural" to "%1\$d items",
            ),
            allowlist = emptyMap(),
        )
        assertEquals(
            setOf(
                """values-ar/strings_commerce.xml:string:inverted_parens [unbalanced_parentheses] ("المحتويات )غير متاحة(")""",
                """values-ar/strings_commerce.xml:string:unclosed_parens [unbalanced_parentheses] ("(أضف (غريد")""",
                """values-ar/strings_commerce.xml:plurals:broken_plural[one] [unbalanced_parentheses] ("عنصر واحد (%1${'$'}d")""",
            ),
            parenBadAr.toSet(),
        )

        val parenBadEs = findSemanticQualityViolations(
            localeDirName = "values-es",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "size_section" to "Tamaño m)",
                "inverted_es" to ")text(",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "size_section" to "Size (m)",
                "inverted_es" to "Preview (draft)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(
            setOf(
                """values-es/strings_world.xml:string:size_section [unbalanced_parentheses] ("Tamaño m)")""",
                """values-es/strings_world.xml:string:inverted_es [unbalanced_parentheses] (")text(")""",
            ),
            parenBadEs.toSet(),
        )

        val parenGoodAr = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "valid_lod" to "عامل تفاصيل الشبكة (LOD)",
                "valid_pack_size" to "حزمة غير متصلة (~30 ميغابايت)",
                "valid_joystick" to "عصا التحكم الافتراضية للحركة",
                "valid_bug_report" to "إرسال تقرير خطأ",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_lod" to "Mesh LOD Factor",
                "valid_pack_size" to "~30 MB offline pack",
                "valid_joystick" to "Virtual movement joystick",
                "valid_bug_report" to "Send bug report",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), parenGoodAr)

        val zhBadViolations = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_commerce.xml",
            localizedStrings = mapOf(
                "zh_geom_uv" to "将 Collada XML 几何美图和紫外线转换为 glTF",
                "zh_rig" to "扫描钻机绑定形状矩阵",
                "zh_aa" to "反变异模式需要 Filament PBR 引擎",
                "zh_shader" to "自定义 .mat 遮蔽器",
                "zh_headroom" to "最小自由磁盘空间前厅：%1\$s",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "zh_geom_uv" to "Converting Collada XML geometries and UVs to glTF",
                "zh_rig" to "Scans rig bind-shape matrices",
                "zh_aa" to "Anti-aliasing modes require the Filament PBR engine",
                "zh_shader" to "Custom .mat shaders",
                "zh_headroom" to "Minimum Free Disk Space Headroom: %1\$s",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(zhBadViolations.any { "[glossary_jargon_mistranslation]" in it && "zh_geom_uv" in it })
        assertTrue(zhBadViolations.any { "[glossary_jargon_mistranslation]" in it && "zh_rig" in it })
        assertTrue(zhBadViolations.any { "[glossary_jargon_mistranslation]" in it && "zh_aa" in it })
        assertTrue(zhBadViolations.any { "[glossary_jargon_mistranslation]" in it && "zh_shader" in it })
        assertTrue(zhBadViolations.any { "[glossary_free_or_headroom_mistranslation]" in it && "zh_headroom" in it })

        // Legitimate non-UV ultraviolet reference in Chinese must pass.
        val zhGoodViolations = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "ultraviolet_light" to "环境紫外线强度",
                "valid_headroom" to "最小可用磁盘空间余量：%1\$s",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "ultraviolet_light" to "Ambient ultraviolet intensity",
                "valid_headroom" to "Minimum Free Disk Space Headroom: %1\$s",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), zhGoodViolations)

        // Multi-locale Free Orbit / free storage / Headroom rejections
        val jaBad = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings.xml",
            localizedStrings = mapOf("free_orbit" to "無料の軌道"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("free_orbit" to "Free Orbit"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(jaBad.any { "[glossary_free_or_headroom_mistranslation]" in it })

        val koBad = findSemanticQualityViolations(
            localeDirName = "values-ko",
            fileName = "strings.xml",
            localizedStrings = mapOf("free_orbit" to "무료 궤도"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("free_orbit" to "Free Orbit"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(koBad.any { "[glossary_free_or_headroom_mistranslation]" in it })

        val frBad = findSemanticQualityViolations(
            localeDirName = "values-fr",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf("headroom" to "Salle de tête d'espace disque libre minimum : %1\$s"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("headroom" to "Minimum Free Disk Space Headroom: %1\$s"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(frBad.any { "[glossary_free_or_headroom_mistranslation]" in it })
    }

    @Test
    fun semanticQualityValidatorsRejectPhysicalEquilibriumInFinancialBalanceStrings() {
        val badCases = listOf(
            Triple("values-de", "Insufficient balance: you need %1\$s but have %2\$s.", "Unzureichendes Gleichgewicht: Sie benötigen %1\$s, haben aber %2\$s."),
            Triple("values-es", "Insufficient balance: short by L$ %1\$s", "Equilibrio insuficiente: faltan L$ %1\$s"),
            Triple("values-fr", "Refresh Balance", "Restaurer l'équilibre"),
            Triple("values-pt-rBR", "Balance: %1\$s", "Equilíbrio: %1\$s"),
            Triple("values-zh-rCN", "Live balance & session transfer log", "实时平衡会话传输日志"),
            Triple("values-ar", "Insufficient balance: you need %1\$s but have %2\$s.", "توازن غير كاف: تحتاج إلى %1\$s ولكن لديك %2\$s."),
        )
        for ((localeDirName, baseText, badLocalizedText) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_commerce.xml",
                localizedStrings = mapOf("sample_balance" to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_balance" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Expected [glossary_financial_balance_mistranslation] for $localeDirName",
                listOf("$localeDirName/strings_commerce.xml:string:sample_balance [glossary_financial_balance_mistranslation] (\"$badLocalizedText\")"),
                violations,
            )
        }

        // Non-financial balance strings (photography white balance & graphics tuning) must pass.
        val goodNonFinancialCases = listOf(
            Triple("values-zh-rCN", "White Balance", "白平衡"),
            Triple("values-ar", "White Balance", "توازن اللون الأبيض"),
            Triple(
                "values-fr",
                "Caps decoded world and avatar texture size (clamped to GPU hardware limits) to balance sharpness and memory",
                "Limite la taille décodée des textures du monde et des avatars (selon les limites du GPU) pour équilibrer netteté et mémoire",
            ),
            Triple(
                "values-zh-rCN",
                "Caps decoded world and avatar texture size (clamped to GPU hardware limits) to balance sharpness and memory",
                "限制世界与化身纹理的解码尺寸（受 GPU 硬件上限约束），以平衡清晰度与内存占用",
            ),
            Triple(
                "values-fr",
                "Dynamically balances frame latency and tearing prevention from live display refresh rate, battery/thermal state, and GPU load",
                "Équilibre dynamiquement latence d'image et anti-déchirement selon le taux de rafraîchissement, la batterie/chaleur et la charge GPU",
            ),
        )
        for ((localeDirName, baseText, goodLocalizedText) in goodNonFinancialCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_world.xml",
                localizedStrings = mapOf("non_financial_balance" to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("non_financial_balance" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Non-financial balance string should pass for $localeDirName",
                emptyList<String>(),
                violations,
            )
        }
    }

    @Test
    fun semanticQualityValidatorsRejectPostalPackageTermsInLandParcelStrings() {
        val badCases = listOf(
            Triple("values-de", "Loading parcel details…", "Angaben zum Ladepaket …"),
            Triple("values-de", "Waiting for parcel data from the region…", "Warten auf Paketdaten aus der Region…"),
            Triple("values-ko", "Loading parcel details…", "선적 소포 세부사항…"),
            Triple("values-ja", "Loading parcel details…", "積み荷の小包の細部…"),
            Triple("values-zh-rCN", "Loading parcel details…", "正在装入包裹细节…"),
            Triple("values-fr", "Loading parcel details…", "Chargement des détails du colis…"),
            Triple("values-es", "Loading parcel details…", "Cargando detalles del paquete…"),
            Triple("values-pt-rBR", "Loading parcel details…", "Carregando detalhes de encomendas…"),
            Triple("values-pt-rBR", "You do not have permission to edit this parcel.", "Você não tem permissão para editar este pacote."),
        )
        for ((localeDirName, baseText, badLocalizedText) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_parcel" to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_parcel" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Expected [glossary_parcel_mistranslation] for $localeDirName",
                listOf("$localeDirName/strings_settings.xml:string:sample_parcel [glossary_parcel_mistranslation] (\"$badLocalizedText\")"),
                violations,
            )
        }

        val goodCases = listOf(
            Triple("values-de", "Loading parcel details…", "Parzellendetails werden geladen…"),
            Triple("values-ko", "Loading parcel details…", "구획 세부 정보 불러오는 중…"),
            Triple("values-ja", "Loading parcel details…", "区画の詳細を読み込み中…"),
            Triple("values-zh-rCN", "Loading parcel details…", "正在加载地块详情…"),
            Triple("values-fr", "Loading parcel details…", "Chargement des détails de la parcelle…"),
            Triple("values-es", "Loading parcel details…", "Cargando detalles de la parcela…"),
            Triple("values-pt-rBR", "Loading parcel details…", "Carregando detalhes da parcela…"),
            // Network packet/package strings mentioning parcels must not trigger false positives.
            Triple("values-de", "UDP packet rate for parcel updates", "UDP-Paketrate für Parzellenaktualisierungen"),
            Triple("values-es", "UDP packet rate for parcel updates", "Tasa de paquetes UDP para actualizaciones de la parcela"),
        )
        for ((localeDirName, baseText, goodLocalizedText) in goodCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("valid_parcel" to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("valid_parcel" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Valid parcel or packet string should pass for $localeDirName",
                emptyList<String>(),
                violations,
            )
        }
    }

    @Test
    fun semanticQualityValidatorsEnforceSecondLifeDomainGlossaryAndArabicDiacriticStripping() {
        data class BadDomainCase(
            val localeDirName: String,
            val baseText: String,
            val badLocalizedText: String,
            val expectedCategories: List<String>,
        )

        val badCases = listOf(
            BadDomainCase("values-ar", "Baking appearance…", "جارٍ خَبز المظهر…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase("values-de", "Baking appearance…", "Aussehen wird gebacken…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase("values-es", "Baking appearance…", "Horneando apariencia…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase("values-fr", "Baking appearance…", "Cuisson de l'apparence…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase(
                "values-pt-rBR",
                "Requesting grid bake…",
                "Solicitando grelha de bolo…",
                listOf("glossary_bake_culinary_mistranslation", "glossary_grid_grill_mistranslation"),
            ),
            BadDomainCase("values-zh-rCN", "Requesting grid bake…", "正在请求网格烘烤…", listOf("glossary_bake_culinary_mistranslation")),
            BadDomainCase("values-ar", "Save to Device", "أنقذْ الجهاز", listOf("glossary_save_rescue_mistranslation")),
            BadDomainCase("values-ar", "Clear saved passwords?", "مسح كلمات السر المُنقذة؟", listOf("glossary_save_rescue_mistranslation")),
            BadDomainCase("values-de", "Saving…", "Rettung…", listOf("glossary_save_rescue_mistranslation")),
            BadDomainCase("values-es", "Saving…", "Salvando…", listOf("glossary_save_rescue_mistranslation")),
            BadDomainCase("values-de", "Wear / Add", "Abnutzung/Zufügen", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase(
                "values-es",
                "Saving wearable…",
                "Salvar el desgaste…",
                listOf("glossary_save_rescue_mistranslation", "glossary_wear_abrasion_mistranslation"),
            ),
            BadDomainCase("values-fr", "Outfits, wear & shape", "Combinaisons, usure et forme", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase("values-ja", "Wear / Add", "摩耗/加えて下さい", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase("values-pt-rBR", "New Wearable Name", "Novo nome de desgaste", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase("values-zh-rCN", "No worn wearables or attachments found.", "未找到已磨损的可穿戴物或附件。", listOf("glossary_wear_abrasion_mistranslation")),
            BadDomainCase("values-es", "Grid Access", "Acceso a la parrilla", listOf("glossary_grid_grill_mistranslation")),
            BadDomainCase("values-pt-rBR", "Grid", "Grelha", listOf("glossary_grid_grill_mistranslation")),
            BadDomainCase("values-ar", "About Bio (Second Life · %1\$s/511)", "بشأن البيولوجي (Second Life · %1\$s/511)", listOf("glossary_bio_biology_mistranslation")),
            BadDomainCase("values-fr", "First Life Bio (%1\$s/254)", "Premier cycle biologique (%1\$s/254)", listOf("glossary_bio_biology_mistranslation")),
            BadDomainCase("values-ko", "First Life Bio (%1\$s/254)", "첫번째 생활 생물 (%1\$s/254)", listOf("glossary_bio_biology_mistranslation")),
            BadDomainCase("values-zh-rCN", "First Life Bio (%1\$s/254)", "第一生命生物(%1\$s/254)", listOf("glossary_bio_biology_mistranslation")),
            BadDomainCase("values-ar", "Physically based PBR materials and bloom", "مواد PBR وزهرة", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-de", "Physically based PBR materials and bloom", "PBR-Materialien und Blüte", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-es", "Physically based PBR materials and bloom", "Materiales PBR y florecer", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-fr", "Bloom Strength", "Résistance à la floraison", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-ja", "Physically based PBR materials and bloom", "PBRマテリアルおよび花", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-pt-rBR", "Physically based PBR materials and bloom", "Materiais PBR e florescer", listOf("glossary_bloom_flower_mistranslation")),
            BadDomainCase("values-es", "F fly", "F mosca", listOf("glossary_fly_insect_mistranslation")),
            BadDomainCase("values-fr", "F fly", "F mouche", listOf("glossary_fly_insect_mistranslation")),
            BadDomainCase("values-pt-rBR", "F fly", "F mosca", listOf("glossary_fly_insect_mistranslation")),
            BadDomainCase("values-ar", "Encoding JPEG2000 & requesting fee quote…", "ترميز JPEG2000 وطلب الاقتباس من الرسوم…", listOf("glossary_quote_citation_mistranslation")),
            BadDomainCase("values-de", "Fee: Quote on upload", "Gebühr: Zitat zum Upload", listOf("glossary_quote_citation_mistranslation")),
            BadDomainCase("values-fr", "Fee: Quote on upload", "Frais : Citation lors du téléversement", listOf("glossary_quote_citation_mistranslation")),
            BadDomainCase("values-zh-rCN", "Fee: Quote on upload", "费用：上传时引用", listOf("glossary_quote_citation_mistranslation")),
        )
        for ((localeDirName, baseText, badLocalizedText, expectedCategories) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_domain" to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_domain" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Expected $expectedCategories for $localeDirName (\"$badLocalizedText\")",
                expectedCategories.map { category ->
                    "$localeDirName/strings_settings.xml:string:sample_domain [$category] (\"$badLocalizedText\")"
                },
                violations,
            )
        }

        // Standard 3D graphics baking terms and accurate domain translations must pass with zero false positives.
        val goodCases = listOf(
            Triple("values-zh-rCN", "Baking appearance…", "正在烘焙外观…"),
            Triple("values-ru", "Baking appearance…", "Запекание внешности…"),
            Triple("values-ko", "Baking appearance…", "외형 굽기 중…"),
            Triple("values-ar", "Baking appearance…", "جارٍ معالجة المظهر…"),
            Triple("values-ar", "Save to Device", "حفظ على الجهاز"),
            Triple("values-pt-rBR", "Requesting grid bake…", "Solicitando bake no grid…"),
            Triple("values-de", "Wear / Add", "Anziehen / Hinzufügen"),
            Triple("values-es", "F fly", "F volar"),
            Triple("values-fr", "Bloom Strength", "Intensité du bloom"),
            Triple("values-zh-rCN", "Fee: Quote on upload", "费用：上传时报价"),
        )
        for ((localeDirName, baseText, goodLocalizedText) in goodCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_domain_ok" to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_domain_ok" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Valid domain translation should pass for $localeDirName (\"$goodLocalizedText\")",
                emptyList<String>(),
                violations,
            )
        }
    }

    @Test
    fun semanticQualityValidatorsEnforceMaturityBleedContactSheetLovenseAndArrowPathGlossaryRules() {
        data class BadGlossaryCase(
            val keyName: String,
            val localeDirName: String,
            val baseText: String,
            val badLocalizedText: String,
            val expectedCategory: String,
        )

        val badCases = listOf(
            BadGlossaryCase(
                keyName = "enum_graphics_settings_tab_general",
                localeDirName = "values-ko",
                baseText = "General",
                badLocalizedText = "전체 이용가 (G)",
                expectedCategory = "glossary_maturity_badge_bleed",
            ),
            BadGlossaryCase(
                keyName = "enum_parcel_admin_tab_general",
                localeDirName = "values-ja",
                baseText = "General",
                badLocalizedText = "一般 (G)",
                expectedCategory = "glossary_maturity_badge_bleed",
            ),
            BadGlossaryCase(
                keyName = "enum_parcel_admin_tab_general",
                localeDirName = "values-zh-rCN",
                baseText = "General",
                badLocalizedText = "普通 (G)",
                expectedCategory = "glossary_maturity_badge_bleed",
            ),
            BadGlossaryCase(
                keyName = "contact_sheet_title",
                localeDirName = "values-ar",
                baseText = "Contact Sheet",
                badLocalizedText = "لوحة الاتصال",
                expectedCategory = "glossary_contact_sheet_mistranslation",
            ),
            BadGlossaryCase(
                keyName = "settings_lovense_no_toys_yet",
                localeDirName = "values-ar",
                baseText = "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                badLocalizedText = "لم يتم اكتشاف أي ألعاب بعد. استخدم \"ستينينغز\" ← أجهزة Lovense اللمسية ← اكتشاف الألعاب (GetToys).",
                expectedCategory = "glossary_lovense_setup_mistranslation",
            ),
            BadGlossaryCase(
                keyName = "settings_lovense_no_toys_yet",
                localeDirName = "values-ja",
                baseText = "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                badLocalizedText = "未発見のおもちゃはありません。設定 → Lovenseハプティックス → おもちゃを発見 (GetToys)。",
                expectedCategory = "glossary_lovense_setup_mistranslation",
            ),
            BadGlossaryCase(
                keyName = "settings_lovense_no_toys_yet",
                localeDirName = "values-zh-rCN",
                baseText = "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                badLocalizedText = "尚未发现任何玩具。请使用设置 ^ Lovense Haptics → 发现玩具 (GetToys)。",
                expectedCategory = "glossary_arrow_path_corruption",
            ),
        )
        for ((keyName, localeDirName, baseText, badLocalizedText, expectedCategory) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf(keyName to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf(keyName to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            val expectedViolation =
                "$localeDirName/strings_settings.xml:string:$keyName [$expectedCategory] (\"$badLocalizedText\")"
            assertTrue(
                "Expected [$expectedCategory] for $localeDirName:$keyName (\"$badLocalizedText\"), got: $violations",
                expectedViolation in violations,
            )
        }

        // Maturity keys keep (G) / 전체 이용가, and fixed strings pass cleanly.
        data class GoodGlossaryCase(
            val keyName: String,
            val localeDirName: String,
            val baseText: String,
            val goodLocalizedText: String,
        )

        val goodCases = listOf(
            GoodGlossaryCase("enum_maturity_rating_general", "values-ko", "General", "전체 이용가 (G)"),
            GoodGlossaryCase("enum_maturity_rating_general", "values-ja", "General", "一般 (G)"),
            GoodGlossaryCase("enum_maturity_rating_general", "values-zh-rCN", "General", "普通 (G)"),
            GoodGlossaryCase("enum_graphics_settings_tab_general", "values-ko", "General", "일반"),
            GoodGlossaryCase("enum_parcel_admin_tab_general", "values-ja", "General", "一般"),
            GoodGlossaryCase("enum_parcel_admin_tab_general", "values-zh-rCN", "General", "通用"),
            GoodGlossaryCase("contact_sheet_title", "values-ar", "Contact Sheet", "لوحة الصور المصغّرة"),
            GoodGlossaryCase(
                "settings_lovense_no_toys_yet",
                "values-ar",
                "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                "لم يتم اكتشاف أي ألعاب بعد. استخدم الإعدادات ← أجهزة Lovense اللمسية ← اكتشاف الألعاب (GetToys).",
            ),
            GoodGlossaryCase(
                "settings_lovense_no_toys_yet",
                "values-ja",
                "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                "おもちゃはまだ見つかっていません。設定 → Lovenseハプティックス → おもちゃを発見 (GetToys) を使用してください。",
            ),
            GoodGlossaryCase(
                "settings_lovense_no_toys_yet",
                "values-zh-rCN",
                "No toys discovered yet. Use Settings → Lovense Haptics → Discover Toys (GetToys).",
                "尚未发现任何玩具。请使用设置 → Lovense Haptics → 发现玩具 (GetToys)。",
            ),
        )
        for ((keyName, localeDirName, baseText, goodLocalizedText) in goodCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = localeDirName,
                fileName = "strings_settings.xml",
                localizedStrings = mapOf(keyName to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf(keyName to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Valid localization should pass for $localeDirName:$keyName (\"$goodLocalizedText\")",
                emptyList<String>(),
                violations,
            )
        }
    }

    @Test
    fun zhCnGuardrailsFlagQuoteCitationsTrailingNameSeparatorsAndNmtHallucinations() {
        data class BadZhCase(
            val baseText: String,
            val badLocalizedText: String,
            val expectedCategory: String,
        )

        val badCases = listOf(
            BadZhCase("Quoted Fee: %1\$s  →  Remaining: %2\$s", "引文使用过时参数coauthors (帮助) %1\$s – 剩余: %2\$s", "glossary_quote_citation_mistranslation"),
            BadZhCase("Quoting…", "引文为…", "glossary_quote_citation_mistranslation"),
            BadZhCase("Unmute Mic", "解密密克语Name", "zh_trailing_name_artifact"),
            BadZhCase("Enabled · %1\$s · Cap %2\$d/20", "已启用 ^ %1\$s → Cap %2\$d/20", "zh_separator_corruption"),
            BadZhCase("XMB™ Cross Media · Grid Access", "XMBTM 跨媒体 \\ 网格访问", "zh_separator_corruption"),
            BadZhCase("Ambient Occlusion (SSAO)", "环境渗透(SASAO)", "glossary_zh_nmt_hallucination"),
            BadZhCase("Keystore Bearer token and rate limiting", "Keystore Bearer sorder 以及限制人均IP畜力率", "glossary_zh_nmt_hallucination"),
            BadZhCase("Relays OwnerSay haptic commands", "转发所有者Say hoptic 命令", "glossary_zh_nmt_hallucination"),
            BadZhCase("RestrainedLove API (RLVa) is disabled.", "restractLove API (RLVa) 默认禁用。", "glossary_zh_nmt_hallucination"),
            BadZhCase("Preset name (e.g. Clubbing, Photography)", "预设名称(如 Clubbbing, Photology)", "glossary_zh_nmt_hallucination"),
            BadZhCase("ModifyMaterialParams capability missing", "缺少MeterialParams能力", "glossary_zh_nmt_hallucination"),
            BadZhCase("Store Caches in App-Private Storage", "在 App-Privated 存储中保存缓存", "glossary_zh_nmt_hallucination"),
            BadZhCase("Store your current Draw Distance", "存储您的当前 Draw District", "glossary_zh_nmt_hallucination"),
            BadZhCase("Delete In-World Object?", "删除 Inter- World 对象？", "glossary_zh_nmt_hallucination"),
            BadZhCase("SSAO is paused while Battery Saver is active.", "SSAO 在电池自救器活动时被暂停。", "glossary_zh_nmt_hallucination"),
            BadZhCase("Derender (Perm)", "德伦德(Perm)", "glossary_zh_nmt_hallucination"),
            BadZhCase("Tap to inspect group", "磁带检查组", "glossary_zh_nmt_hallucination"),
        )
        for ((baseText, badLocalizedText, expectedCategory) in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = "values-zh-rCN",
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_zh" to badLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_zh" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertTrue(
                "Expected [$expectedCategory] for \"$badLocalizedText\", got: $violations",
                violations.any { "string:sample_zh [$expectedCategory]" in it },
            )
        }

        val goodCases = listOf(
            "Quoted Fee: %1\$s  →  Remaining: %2\$s" to "报价费用：%1\$s  →  剩余：%2\$s",
            "Quoting…" to "正在报价…",
            "Preset Name" to "预设 Name",
            "\"Sale type: %1\$s · \"" to "\\\"销售类型：%1\$s · \\\"",
            "Ambient Occlusion (SSAO)" to "环境光遮蔽 (SSAO)",
            "Tap to inspect group" to "点击查看群组",
            "Insert audio cassette" to "插入音频磁带",
        )
        for ((baseText, goodLocalizedText) in goodCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = "values-zh-rCN",
                fileName = "strings_settings.xml",
                localizedStrings = mapOf("sample_zh_ok" to goodLocalizedText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf("sample_zh_ok" to baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertEquals(
                "Valid Simplified Chinese translation should pass (\"$goodLocalizedText\")",
                emptyList<String>(),
                violations,
            )
        }
    }

    @Test
    fun desktopMnemonicGuardrailRejectsSpacedLatinTokensAndAllowsMaturityAndUnitTags() {
        val badZh = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_shell.xml",
            localizedStrings = mapOf(
                "all_tab" to "全部( A)",
                "group_everyone" to "组( E)",
                "cam_hover_fullwidth" to "相机高频（ H）",
                "refresh_trailing_space" to "刷新(R )",
            ),
            localizedPlurals = mapOf(
                "items_plural" to mapOf(
                    "other" to "%1\$d 个项目( A)",
                ),
            ),
            baseStrings = mapOf(
                "all_tab" to "All",
                "group_everyone" to "Group & Everyone",
                "cam_hover_fullwidth" to "Camera & Hover",
                "refresh_trailing_space" to "Refresh",
            ),
            basePlurals = mapOf(
                "items_plural" to "%1\$d items",
            ),
            allowlist = emptyMap(),
        )
        assertEquals(
            setOf(
                """values-zh-rCN/strings_shell.xml:string:all_tab [hallucinated_desktop_mnemonic] ("全部( A)")""",
                """values-zh-rCN/strings_shell.xml:string:group_everyone [hallucinated_desktop_mnemonic] ("组( E)")""",
                """values-zh-rCN/strings_shell.xml:string:cam_hover_fullwidth [hallucinated_desktop_mnemonic] ("相机高频（ H）")""",
                """values-zh-rCN/strings_shell.xml:string:refresh_trailing_space [hallucinated_desktop_mnemonic] ("刷新(R )")""",
                """values-zh-rCN/strings_shell.xml:plurals:items_plural[other] [hallucinated_desktop_mnemonic] ("%1${'$'}d 个项目( A)")""",
            ),
            badZh.toSet(),
        )

        val goodZh = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "maturity_adult" to "成人 (A)",
                "maturity_general" to "大众 (G)",
                "maturity_moderate" to "适度 (M)",
                "unit_meter" to "单位 (m)",
                "clean_amp" to "群组与所有人",
                "base_has_spaced" to "示例 ( A)",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "maturity_adult" to "Adult",
                "maturity_general" to "General (G)",
                "maturity_moderate" to "Moderate",
                "unit_meter" to "Grid units (m)",
                "clean_amp" to "Group & Everyone",
                "base_has_spaced" to "Example ( A)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), goodZh)

        val goodJa = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "size_meters" to "サイズ（m）",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "size_meters" to "Size (m)",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), goodJa)
    }

    @Test
    fun transactionsDestinationSubtitlePreservesFinancialBalanceAndTransferLogClauses() {
        val resDir = resolveAppFile("src/main/res")
        fun readShellString(localeDirName: String, key: String): String {
            val file = resolveLocaleCatalogFile(resDir, localeDirName, "strings_shell.xml")
            assertTrue("Missing XML catalog ${file.path}", file.isFile)
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName == "string" && node.getAttribute("name") == key) {
                    return node.textContent ?: ""
                }
            }
            error("Missing string $key in $localeDirName/strings_shell.xml")
        }

        val arSubtitle = readShellString("values-ar", "dest_transactions_subtitle")
        assertEquals("الرصيد المباشر وسجل تحويلات الجلسة", arSubtitle)

        val frSubtitle = readShellString("values-fr", "dest_transactions_subtitle")
        assertEquals("Solde en direct et journal des transferts de la session", frSubtitle)

        val ptSubtitle = readShellString("values-pt-rBR", "dest_transactions_subtitle")
        assertEquals("Saldo ao vivo e registro de transferências da sessão", ptSubtitle)

        val zhSubtitle = readShellString("values-zh-rCN", "dest_transactions_subtitle")
        assertEquals("实时余额与会话转账日志", zhSubtitle)
    }

    @Test
    fun semanticQualityValidatorsAllowValidArabicMorphologyAnd24HourTimeFormats() {
        val arViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "wearable_morphology" to "تحويم الشكل القابل للارتداء",
                "time_24h" to "14:30",
                "valid_schemes" to "اضغط على secondlife:// أو hop:// مع wss:// و https://",
                "allowlisted_token" to "L$ %1\$s",
                "flipped_arrow" to "الرسوم المقدّرة: %1\$s  ←  المتبقي: %2\$s",
                "exempt_brand" to "إعادة معالجة طبقات Bakes on Mesh والملابس الكلاسيكية",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "wearable_morphology" to "Wearable shape hover",
                "time_24h" to "2:30 PM",
                "valid_schemes" to "Tap secondlife:// or hop:// with wss:// and https://",
                "allowlisted_token" to "L$ %1\$s",
                "flipped_arrow" to "Quoted Fee: %1\$s  →  Remaining: %2\$s",
                "exempt_brand" to "Rebake Bakes on Mesh layers and classic wearables",
            ),
            basePlurals = emptyMap(),
            allowlist = mapOf("global" to setOf("string:allowlisted_token")),
        )
        assertEquals(emptyList<String>(), arViolations)

        val grammarPairViolations = findSemanticQualityViolations(
            localeDirName = "values-de",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "valid_sie_sie" to "Aktivieren Sie sie in Einstellungen.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_sie_sie" to "Enable it in Settings.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        ) + findSemanticQualityViolations(
            localeDirName = "values-fr",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "valid_vous_vous" to "La prochaine fois que vous vous connectez.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_vous_vous" to "Next time you sign in.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), grammarPairViolations)

        val jaTimeViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings.xml",
            localizedStrings = mapOf(
                "quoted_only" to "「%1\$s」",
                "time_24h" to "09:15",
                "valid_sign_in" to "サインイン後に続行します。",
                "valid_starter" to "スターター在庫を備えています。",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "quoted_only" to "“%1\$s”",
                "time_24h" to "9:15 AM",
                "valid_sign_in" to "Continue after sign-in.",
                "valid_starter" to "Includes a starter inventory.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), jaTimeViolations)
    }

    @Test
    fun rawXmlAndSemanticQualityValidatorsCatchNewDefectClassesAndAllowValidExemptions() {
        // 1. Unescaped double quotes in base and localized <string> and <plurals><item>
        val rawQuoteXml = """
            <resources>
                <string name="bad_inner_quote">Return "%1${'$'}s" to owner?</string>
                <string name="bad_leading_quote">"%1${'$'}s" is locked.</string>
                <string name="good_escaped_quote">Return \"%1${'$'}s\" to owner?</string>
                <string name="good_whitespace_wrapper">" · Battery Saver (30 FPS)"</string>
                <string name="good_trailing_space_wrapper">"[OK] "</string>
                <plurals name="bad_plural_quote">
                    <item quantity="one">Uploaded "%1${'$'}s" (%2${'$'}d item)</item>
                    <item quantity="other">Uploaded \"%1${'$'}s\" (%2${'$'}d items)</item>
                </plurals>
                <plurals name="good_plural_whitespace_wrapper">
                    <item quantity="one">" · %1${'$'}d mip"</item>
                    <item quantity="other">" · %1${'$'}d mips"</item>
                </plurals>
            </resources>
        """.trimIndent()
        val quoteViolations = findRawXmlEntityViolations("values", "strings_commerce.xml", rawQuoteXml)
        assertEquals(3, quoteViolations.size)
        assertTrue(quoteViolations.all { "[unescaped_double_quote]" in it })
        assertTrue(quoteViolations.any { "string:bad_inner_quote" in it })
        assertTrue(quoteViolations.any { "string:bad_leading_quote" in it })
        assertTrue(quoteViolations.any { "plurals:bad_plural_quote[one]" in it })

        // 2. Untranslated English status prefixes in Latin-script locales vs valid localized / allowlisted strings
        val esPrefixViolations = findSemanticQualityViolations(
            localeDirName = "values-es",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "bad_off" to "Off — una conexión perdida permanece desconectada",
                "bad_active" to "Active — mantiene un bloqueo Wi-Fi",
                "bad_enabled" to "Enabled - animaciones desactivadas",
                "good_off" to "Desactivado — una conexión perdida permanece desconectada",
                "allowlisted_prefix" to "Off — allowlisted token",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "bad_off" to "Off — a dropped connection stays logged out",
                "bad_active" to "Active — holds a Wi-Fi lock",
                "bad_enabled" to "Enabled — animations disabled",
                "good_off" to "Off — a dropped connection stays logged out",
                "allowlisted_prefix" to "Off — allowlisted token",
            ),
            basePlurals = emptyMap(),
            allowlist = mapOf("values-es" to setOf("string:allowlisted_prefix")),
        )
        assertEquals(3, esPrefixViolations.size)
        assertTrue(esPrefixViolations.all { "[english_status_prefix]" in it })
        assertTrue(esPrefixViolations.any { "bad_off" in it })
        assertTrue(esPrefixViolations.any { "bad_active" in it })
        assertTrue(esPrefixViolations.any { "bad_enabled" in it })

        // 3. Collapsed Arabic plurals vs distinct Arabic CLDR forms and explicit technical-unit allowlist
        val arPluralViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_social.xml",
            localizedStrings = emptyMap(),
            localizedPlurals = mapOf(
                "bad_collapsed" to mapOf(
                    "zero" to "%1\$d قيود نشطة",
                    "one" to "%1\$d قيود نشطة",
                    "two" to "%1\$d قيود نشطة",
                    "few" to "%1\$d قيود نشطة",
                    "many" to "%1\$d قيود نشطة",
                    "other" to "%1\$d قيود نشطة",
                ),
                "bad_collapsed_dual" to mapOf(
                    "zero" to "ملخص (%1\$d رسالة)",
                    "one" to "ملخص (%1\$d رسالة)",
                    "two" to "ملخص (%1\$d رسالة)",
                    "few" to "ملخص (%1\$d رسائل)",
                    "many" to "ملخص (%1\$d رسالة)",
                    "other" to "ملخص (%1\$d رسالة)",
                ),
                "bad_collapsed_non_singular" to mapOf(
                    "zero" to "تم تشغيل %1\$d سكربتات في %2\$s",
                    "one" to "تم تشغيل %1\$d سكربت في %2\$s",
                    "two" to "تم تشغيل %1\$d سكربتات في %2\$s",
                    "few" to "تم تشغيل %1\$d سكربتات في %2\$s",
                    "many" to "تم تشغيل %1\$d سكربتات في %2\$s",
                    "other" to "تم تشغيل %1\$d سكربتات في %2\$s",
                ),
                "chat_conference_invite_sent" to mapOf(
                    "zero" to "تمت دعوة %1\$d مشارك",
                    "one" to "تمت دعوة %1\$d مشارك",
                    "two" to "تمت دعوة %1\$d مشاركين",
                    "few" to "تمت دعوة %1\$d مشاركين",
                    "many" to "تمت دعوة %1\$d مشاركاً",
                    "other" to "تمت دعوة %1\$d مشارك",
                ),
                "good_distinct" to mapOf(
                    "zero" to "لا توجد قيود نشطة (%1\$d)",
                    "one" to "قيد واحد نشط (%1\$d)",
                    "two" to "قيدان نشطان (%1\$d)",
                    "few" to "%1\$d قيود نشطة",
                    "many" to "%1\$d قيدًا نشطًا",
                    "other" to "%1\$d قيد نشط",
                ),
                "bad_collapsed_two_forms" to mapOf(
                    "zero" to "%1\$d غير مقروءة",
                    "one" to "%1\$d غير مقروءة",
                    "two" to "%1\$d غير مقروءتين",
                    "few" to "%1\$d غير مقروءة",
                    "many" to "%1\$d غير مقروءة",
                    "other" to "%1\$d غير مقروءة",
                ),
                "chat_ai_digest_slurls_badge" to mapOf(
                    "zero" to "%1\$d SLURL",
                    "one" to "%1\$d SLURL",
                    "two" to "%1\$d SLURL",
                    "few" to "%1\$d SLURL",
                    "many" to "%1\$d SLURL",
                    "other" to "%1\$d SLURL",
                ),
            ),
            baseStrings = emptyMap(),
            basePlurals = mapOf(
                "bad_collapsed" to "%1\$d active restrictions",
                "bad_collapsed_dual" to "Catch-up (%1\$d messages)",
                "bad_collapsed_non_singular" to "Started %1\$d scripts in %2\$s",
                "bad_collapsed_two_forms" to "%1\$d unread",
                "chat_conference_invite_sent" to "Invited %1\$d participants",
                "good_distinct" to "%1\$d active restrictions",
                "chat_ai_digest_slurls_badge" to "%1\$d SLURLs",
            ),
            allowlist = mapOf("global" to setOf("plurals:chat_ai_digest_slurls_badge")),
        )
        assertEquals(4, arPluralViolations.size)
        assertTrue(arPluralViolations.any { "[collapsed_arabic_plural]" in it && "bad_collapsed" in it })
        assertTrue(arPluralViolations.any { "[collapsed_arabic_dual]" in it && "bad_collapsed_dual" in it })
        assertTrue(arPluralViolations.any { "[collapsed_arabic_non_singular]" in it && "bad_collapsed_non_singular" in it })
        assertTrue(arPluralViolations.any { "[collapsed_arabic_plural_forms]" in it && "bad_collapsed_two_forms" in it })

        // 3b. Russian plural inflection guards vs valid inflected, invariant, and allowlisted plurals
        val ruPluralViolations = findSemanticQualityViolations(
            localeDirName = "values-ru",
            fileName = "strings_world.xml",
            localizedStrings = emptyMap(),
            localizedPlurals = mapOf(
                "bad_parenthetical" to mapOf(
                    "one" to "Плоские грани выровнены для %1\$d объект(ов)",
                    "few" to "Плоские грани выровнены для %1\$d объект(ов)",
                    "many" to "Плоские грани выровнены для %1\$d объект(ов)",
                    "other" to "Плоские грани выровнены для %1\$d объект(ов)",
                ),
                "bad_genitive_all_identical" to mapOf(
                    "one" to "Загрузка: %1\$d мешей · %2\$d текстур",
                    "few" to "Загрузка: %1\$d мешей · %2\$d текстур",
                    "many" to "Загрузка: %1\$d мешей · %2\$d текстур",
                    "other" to "Загрузка: %1\$d мешей · %2\$d текстур",
                ),
                "bad_one_eq_few" to mapOf(
                    "one" to "%1\$d / %2\$d байта",
                    "few" to "%1\$d / %2\$d байта",
                    "many" to "%1\$d / %2\$d байт",
                    "other" to "%1\$d / %2\$d байт",
                ),
                "bad_few_eq_many_noun" to mapOf(
                    "one" to "Распределён %1\$d набор по %2\$s",
                    "few" to "Распределено %1\$d наборов по %2\$s",
                    "many" to "Распределено %1\$d наборов по %2\$s",
                    "other" to "Распределено %1\$d наборов по %2\$s",
                ),
                "bad_few_eq_many_adj_noun" to mapOf(
                    "one" to "Пропущен %1\$d заблокированный набор",
                    "few" to "Пропущено %1\$d заблокированных наборов",
                    "many" to "Пропущено %1\$d заблокированных наборов",
                    "other" to "Пропущено %1\$d заблокированных наборов",
                ),
                "bad_few_eq_many_fem_adj_noun" to mapOf(
                    "one" to "Обнаружена %1\$d ключевая точка · %2\$s",
                    "few" to "Обнаружено %1\$d ключевых точек · %2\$s",
                    "many" to "Обнаружено %1\$d ключевых точек · %2\$s",
                    "other" to "Обнаружено %1\$d ключевых точек · %2\$s",
                ),
                "good_inflected" to mapOf(
                    "one" to "Загрузка: %1\$d меш · %2\$d текстур",
                    "few" to "Загрузка: %1\$d меша · %2\$d текстур",
                    "many" to "Загрузка: %1\$d мешей · %2\$d текстур",
                    "other" to "Загрузка: %1\$d мешей · %2\$d текстур",
                ),
                "good_oblique_few_eq_many" to mapOf(
                    "one" to "Копирование %1\$d объекта в инвентарь…",
                    "few" to "Копирование %1\$d объектов в инвентарь…",
                    "many" to "Копирование %1\$d объектов в инвентарь…",
                    "other" to "Копирование %1\$d объектов в инвентарь…",
                ),
                "good_invariant_photo" to mapOf(
                    "one" to "%1\$d фото",
                    "few" to "%1\$d фото",
                    "many" to "%1\$d фото",
                    "other" to "%1\$d фото",
                ),
                "good_allowlisted_ru" to mapOf(
                    "one" to "%1\$d мешей",
                    "few" to "%1\$d мешей",
                    "many" to "%1\$d мешей",
                    "other" to "%1\$d мешей",
                ),
            ),
            baseStrings = emptyMap(),
            basePlurals = mapOf(
                "bad_parenthetical" to "Aligned planar faces across %1\$d objects",
                "bad_genitive_all_identical" to "Loading: %1\$d meshes · %2\$d textures",
                "bad_one_eq_few" to "%1\$d / %2\$d bytes",
                "bad_few_eq_many_noun" to "Distributed %1\$d linksets along %2\$s",
                "bad_few_eq_many_adj_noun" to "Skipped %1\$d locked linksets",
                "bad_few_eq_many_fem_adj_noun" to "%1\$d landmarks detected · %2\$s",
                "good_inflected" to "Loading: %1\$d meshes · %2\$d textures",
                "good_oblique_few_eq_many" to "Copying %1\$d items to inventory…",
                "good_invariant_photo" to "%1\$d photos",
                "good_allowlisted_ru" to "%1\$d meshes",
            ),
            allowlist = mapOf("values-ru" to setOf("plurals:good_allowlisted_ru")),
        )
        assertEquals(6, ruPluralViolations.size)
        assertTrue(ruPluralViolations.any { "[russian_parenthetical_plural]" in it && "bad_parenthetical" in it })
        assertTrue(ruPluralViolations.any { "[russian_uninflected_genitive_plural]" in it && "bad_genitive_all_identical" in it })
        assertTrue(ruPluralViolations.any { "[russian_collapsed_one_few]" in it && "bad_one_eq_few" in it })
        assertTrue(ruPluralViolations.any { "[russian_collapsed_few_many_genitive]" in it && "bad_few_eq_many_noun" in it })
        assertTrue(ruPluralViolations.any { "[russian_collapsed_few_many_genitive]" in it && "bad_few_eq_many_adj_noun" in it })
        assertTrue(ruPluralViolations.any { "[russian_collapsed_few_many_genitive]" in it && "bad_few_eq_many_fem_adj_noun" in it })

        // 4. Diacritic-aware repetition-loop detection (catches vocalized Arabic loops, allows valid vocalization and Japanese dakuten)
        val arDiacriticViolations = findSemanticQualityViolations(
            localeDirName = "values-ar",
            fileName = "strings_social.xml",
            localizedStrings = mapOf(
                "vocalized_loop" to "مُديرة مُديرة أطفأت الميكروفون",
                "mixed_vocalization_loop" to "مُديرة مديرة أطفأت الميكروفون",
                "valid_vocalized_arabic" to "تَحديثُ الإعداداتِ بنجاحٍ",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "vocalized_loop" to "A moderator muted your microphone",
                "mixed_vocalization_loop" to "A moderator muted your microphone",
                "valid_vocalized_arabic" to "Settings updated successfully",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(2, arDiacriticViolations.size)
        assertTrue(arDiacriticViolations.all { "[repetition_loop]" in it })
        assertTrue(arDiacriticViolations.any { "vocalized_loop" in it })
        assertTrue(arDiacriticViolations.any { "mixed_vocalization_loop" in it })

        val jaDakutenViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings_social.xml",
            localizedStrings = mapOf(
                "valid_dakuten" to "レーダータップ: テレポート",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "valid_dakuten" to "Tap radar: Teleport",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), jaDakutenViolations)
    }

    @Test
    fun bridgeIdentifiersAllowOnlyExactNamesInLocalizedSetupProse() {
        val guide = "lsl_bridge_setup_guide_body"
        val hint = "lsl_bridge_no_bridge_hint"
        val baseGuide = "Wear Firestorm LSL Bridge or name the prim #Linkpoint LSL Bridge v1.0."
        val baseHint = "Wear an existing Firestorm LSL Bridge."
        fun check(key: String, localized: String, base: String = baseGuide): List<String> = findSemanticQualityViolations(
            localeDirName = "values-ru",
            fileName = "strings.xml",
            localizedStrings = mapOf(key to localized),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(key to base),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )

        val localizedGuide = "Наденьте Firestorm LSL Bridge или назовите прим «#Linkpoint LSL Bridge v1.0»."
        assertEquals(emptyList<String>(), check(guide, localizedGuide))
        assertEquals(emptyList<String>(), check(hint, "Наденьте существующий Firestorm LSL Bridge.", baseHint))
        assertTrue(check(guide, "$localizedGuide Tap reconnect bridge now.").any { "[embedded_english]" in it })
        assertTrue(check(guide, localizedGuide.replace("v1.0", "v1.1")).any { "[lsl_bridge_object_identifier_changed]" in it })
        assertTrue(check(guide, localizedGuide.replace("v1.0", "v1.01")).any { "[lsl_bridge_object_identifier_changed]" in it })
        assertTrue(check(guide, baseGuide).any { "[missing_target_script]" in it })
        assertTrue(check("unrelated_help", localizedGuide).any { "[embedded_english]" in it })
    }

    @Test
    fun isoDateFormatExemptionAllowsIsoTimestampsWhileRejectingEmbeddedEnglish() {
        val ruViolations = findSemanticQualityViolations(
            localeDirName = "values-ru",
            fileName = "strings_world.xml",
            localizedStrings = mapOf(
                "land_watchdog_error_expiry_format" to "Используйте формат YYYY-MM-DD HH:MM для срока истечения.",
                "land_watchdog_field_expiry" to "Истекает (YYYY-MM-DD HH:MM)",
                "bad_embedded" to "Direct Delivery Marketplace не поддерживается в этой сети.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "land_watchdog_error_expiry_format" to "Use YYYY-MM-DD HH:MM format for expiry.",
                "land_watchdog_field_expiry" to "Expires (YYYY-MM-DD HH:MM)",
                "bad_embedded" to "Direct Delivery Marketplace is not supported on this grid.",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(ruViolations.none { "land_watchdog_error_expiry_format" in it })
        assertTrue(ruViolations.none { "land_watchdog_field_expiry" in it })
        assertEquals(1, ruViolations.size)
        assertTrue("[embedded_english]" in ruViolations.first() && "bad_embedded" in ruViolations.first())
    }

    @Test
    fun englishSafetyPhraseValidatorFlagsPartialEnglishSafetyStringsAndRespectsAllowlist() {
        val frViolations = findSemanticQualityViolations(
            localeDirName = "values-fr",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "bad_panic" to "1-Tap PANIC STOP Tous les jouets",
                "bad_restop" to "PANIC STOP ENGAGED (Appuyez pour Re-Stop)",
                "good_panic" to "ARRÊT D'URGENCE en 1 appui (tous les jouets)",
                "allowlisted_safety" to "1-Tap PANIC STOP",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "bad_panic" to "1-Tap PANIC STOP All Toys",
                "bad_restop" to "PANIC STOP ENGAGED (Tap to Re-Stop)",
                "good_panic" to "1-Tap PANIC STOP All Toys",
                "allowlisted_safety" to "1-Tap PANIC STOP",
            ),
            basePlurals = emptyMap(),
            allowlist = mapOf("values-fr" to setOf("string:allowlisted_safety")),
        )
        assertEquals(2, frViolations.size)
        assertTrue(frViolations.all { "[english_safety_phrase]" in it })
        assertTrue(frViolations.any { "bad_panic" in it })
        assertTrue(frViolations.any { "bad_restop" in it })

        val deViolations = findSemanticQualityViolations(
            localeDirName = "values-de",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "bad_hide" to "Hide Control und Not-Aus",
                "good_hide" to "Steuerung und Not-Aus ausblenden",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf(
                "bad_hide" to "Hide Control & Panic Stop",
                "good_hide" to "Hide Control & Panic Stop",
            ),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(1, deViolations.size)
        assertTrue("[english_safety_phrase]" in deViolations.first() && "bad_hide" in deViolations.first())
    }

    @Test
    fun assertTier1CatalogParityAggregatesMissingKeysPassthroughAndSemanticViolationsAcrossLocales() {
        val tmpResDir = kotlin.io.path.createTempDirectory("linkpoint-l10n-aggregate").toFile()
        try {
            val baseDir = File(tmpResDir, "values").apply { mkdirs() }
            File(baseDir, "strings.xml").writeText(
                """
                <resources>
                    <string name="sample_a">Hello world</string>
                    <string name="sample_b">Stop now</string>
                </resources>
                """.trimIndent(),
            )

            val localePayloads = mapOf(
                // Missing sample_b in the first locale (previously aborted the entire loop).
                "values-es" to """
                    <resources>
                        <string name="sample_a">Hola mundo</string>
                    </resources>
                """.trimIndent(),
                // Passthrough violation in a later locale.
                "values-pt-rBR" to """
                    <resources>
                        <string name="sample_a">Hello world</string>
                        <string name="sample_b">Parar agora</string>
                    </resources>
                """.trimIndent(),
                // Semantic violation (english_safety_phrase) in another later locale.
                "values-fr" to """
                    <resources>
                        <string name="sample_a">Bonjour le monde</string>
                        <string name="sample_b">1-Tap PANIC STOP maintenant</string>
                    </resources>
                """.trimIndent(),
                "values-de" to """
                    <resources>
                        <string name="sample_a">Hallo Welt</string>
                        <string name="sample_b">Jetzt stoppen</string>
                    </resources>
                """.trimIndent(),
                "values-it" to """
                    <resources>
                        <string name="sample_a">Ciao mondo</string>
                        <string name="sample_b">Ferma ora</string>
                    </resources>
                """.trimIndent(),
                "values-ru" to """
                    <resources>
                        <string name="sample_a">Привет мир</string>
                        <string name="sample_b">Остановить сейчас</string>
                    </resources>
                """.trimIndent(),
                "values-ja" to """
                    <resources>
                        <string name="sample_a">こんにちは世界</string>
                        <string name="sample_b">今すぐ停止</string>
                    </resources>
                """.trimIndent(),
                "values-ko" to """
                    <resources>
                        <string name="sample_a">안녕하세요 세계</string>
                        <string name="sample_b">지금 중지</string>
                    </resources>
                """.trimIndent(),
                "values-zh-rCN" to """
                    <resources>
                        <string name="sample_a">你好世界</string>
                        <string name="sample_b">立即停止</string>
                    </resources>
                """.trimIndent(),
                "values-ar" to """
                    <resources>
                        <string name="sample_a">مرحبًا بالعالم</string>
                        <string name="sample_b">أوقف الآن</string>
                    </resources>
                """.trimIndent(),
            )
            for ((dirName, xml) in localePayloads) {
                val dir = File(tmpResDir, dirName).apply { mkdirs() }
                File(dir, "strings.xml").writeText(xml)
            }

            var failureMessage: String? = null
            try {
                assertTier1CatalogParity(tmpResDir, listOf("strings.xml"))
            } catch (e: AssertionError) {
                failureMessage = e.message
            }
            assertTrue("Expected assertTier1CatalogParity to fail with aggregated violations", failureMessage != null)
            val msg = failureMessage!!
            assertTrue("Expected missing strings section in failure message: $msg", "missing strings" in msg && "values-es/strings.xml" in msg)
            assertTrue("Expected passthrough section in failure message: $msg", "untranslated English passthrough" in msg && "values-pt-rBR/strings.xml:string:sample_a" in msg)
            assertTrue("Expected semantic violations section in failure message: $msg", "semantic quality violation" in msg && "values-fr/strings.xml:string:sample_b" in msg)
        } finally {
            tmpResDir.deleteRecursively()
        }
    }

    @Test
    fun arabicAndRussianPluralsHaveValidInflectionAndPlaceholderParity() {
        val resDir = resolveAppFile("src/main/res")
        val baseDir = File(resDir, "values")
        val xmlFiles = discoverBaseStringCatalogs(baseDir)
        val allowlist = parseEnglishPassthroughAllowlist(
            resolveAppFile("src/test/resources/localization/english_passthrough_allowlist.txt"),
        )
        val factory = DocumentBuilderFactory.newInstance()
        val positionalFormatRegex = Regex("""(?<!%)%(\d+)\$(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?([sdfoxegacSDX])""")

        fun extractPlaceholders(text: String): Map<Int, String> {
            val result = mutableMapOf<Int, String>()
            for (match in generateSequence(positionalFormatRegex.find(text)) { it.next() }) {
                result[match.groupValues[1].toInt()] = match.groupValues[2].lowercase()
            }
            return result
        }

        fun parsePlurals(xmlFile: File): Map<String, Map<String, String>> {
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val result = linkedMapOf<String, Map<String, String>>()
            val nodes = doc.getElementsByTagName("plurals")
            for (i in 0 until nodes.length) {
                val elem = nodes.item(i) as Element
                val name = elem.getAttribute("name")
                val items = linkedMapOf<String, String>()
                val itemNodes = elem.getElementsByTagName("item")
                for (j in 0 until itemNodes.length) {
                    val itemElem = itemNodes.item(j) as Element
                    items[itemElem.getAttribute("quantity")] = itemElem.textContent.orEmpty()
                }
                result[name] = items
            }
            return result
        }

        val violations = mutableListOf<String>()
        val placeholderMismatches = mutableListOf<String>()
        for (fileName in xmlFiles) {
            val basePlurals = parsePlurals(File(baseDir, fileName))
            if (basePlurals.isEmpty()) continue
            val baseOtherMap = basePlurals.mapValues { (_, items) -> items["other"] ?: items.values.firstOrNull().orEmpty() }
            val basePlaceholders = baseOtherMap.mapValues { (_, text) -> extractPlaceholders(text) }
            for (localeDirName in listOf("values-ar", "values-ru")) {
                val locFile = File(File(resDir, localeDirName), fileName)
                assertTrue("Expected $localeDirName/$fileName", locFile.isFile)
                val locPlurals = parsePlurals(locFile)
                violations += findSemanticQualityViolations(
                    localeDirName = localeDirName,
                    fileName = fileName,
                    localizedStrings = emptyMap(),
                    localizedPlurals = locPlurals,
                    baseStrings = emptyMap(),
                    basePlurals = baseOtherMap,
                    allowlist = allowlist,
                )
                for ((name, items) in locPlurals) {
                    val expected = basePlaceholders[name] ?: continue
                    for ((quantity, text) in items) {
                        val actual = extractPlaceholders(text)
                        if (actual != expected) {
                            placeholderMismatches += "$localeDirName/$fileName:plurals:$name[$quantity] expected=$expected actual=$actual"
                        }
                    }
                }
            }
        }
        assertTrue(
            "Arabic/Russian plural semantic violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
        assertTrue(
            "Arabic/Russian plural placeholder mismatches:\n${placeholderMismatches.joinToString("\n")}",
            placeholderMismatches.isEmpty(),
        )
    }

    @Test
    fun canonicalKeyOrderAndDynamicCatalogDiscoveryWork() {
        val sorted = listOf(
            "a_first" to "string",
            "m_items" to "plurals",
            "z_last" to "string",
        )
        assertTrue(findOutOfOrderKeys(sorted).isEmpty())

        val unsorted = listOf(
            "z_last" to "string",
            "a_first" to "string",
        )
        assertEquals(listOf("string:a_first after string:z_last"), findOutOfOrderKeys(unsorted))

        val tmpDir = kotlin.io.path.createTempDirectory("linkpoint-l10n-discovery").toFile()
        try {
            File(tmpDir, "strings.xml").writeText("<resources/>")
            File(tmpDir, "strings_example.xml").writeText("<resources/>")
            File(tmpDir, "colors.xml").writeText("<resources/>")
            assertEquals(
                listOf("strings.xml", "strings_example.xml"),
                discoverBaseStringCatalogs(tmpDir),
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun scanLocaleUsViolations(
        repoRoot: File,
        roots: List<File>,
    ): List<String> {
        val localeUsRegex = Regex("""\bLocale\.US\b""")
        val violations = mutableListOf<String>()
        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, roots)) {
            file.readLines().forEachIndexed { idx, line ->
                val lineNumber = idx + 1
                if (localeUsRegex.containsMatchIn(line)) {
                    violations += "$relative:$lineNumber: ${line.trim()}"
                }
            }
        }
        return violations
    }

    @Test
    fun viewerUiDoesNotIntroduceHardcodedLocaleUsOutsideDiagnosticBlock() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val worldSharedDir = File(repoRoot, "world/src/main/kotlin/app/linkpoint/viewer/world/shared")
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())
        assertTrue("world/shared directory must exist: ${worldSharedDir.path}", worldSharedDir.isDirectory)

        val violations = scanLocaleUsViolations(repoRoot, uiDirs + worldSharedDir)

        assertTrue(
            "Found hardcoded Locale.US in viewer/ui or world/shared across manifest modules. " +
                "Use LocaleFormatters for user-facing text or Locale.ROOT for ASCII protocol/diagnostic formatting. " +
                "Violations: $violations",
            violations.isEmpty(),
        )
    }

    private fun scanDecimalFormatAndRawFloatParseViolations(
        repoRoot: File,
        scanDirs: List<File>,
        allowlistedFiles: Map<String, String>,
    ): Pair<List<String>, Set<String>> {
        val forbiddenPatterns = listOf(
            "locale_root_decimal_format" to Regex("""String\.format\s*\(\s*Locale\.ROOT\s*,\s*"%\."""),
            "raw_float_or_double_parse" to Regex("""\.to(?:Float|Double)OrNull\s*\(\s*\)"""),
        )
        val violations = mutableListOf<String>()
        val matchedAllowlistedFiles = mutableSetOf<String>()

        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, scanDirs)) {
            if (file.name == "LocaleFormatters.kt") continue
            val codeOnly = readKotlinSourceWithoutComments(file)
            for ((ruleName, regex) in forbiddenPatterns) {
                var match = regex.find(codeOnly)
                while (match != null) {
                    if (allowlistedFiles[relative] != null) {
                        matchedAllowlistedFiles += relative
                    } else {
                        val offset = match.range.first
                        var lineNumber = 1
                        for (i in 0 until offset) {
                            if (codeOnly[i] == '\n') lineNumber++
                        }
                        val snippet = match.value.trim().replace('\n', ' ')
                        violations += "$relative:$lineNumber [$ruleName]: $snippet"
                    }
                    match = match.next()
                }
            }
        }
        return violations to matchedAllowlistedFiles
    }

    @Test
    fun viewerUiDoesNotIntroduceLocaleRootDecimalFormattingOrRawFloatParsing() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val viewerDataMainDir = File(repoRoot, "viewer-data/src/main/kotlin")
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())
        assertTrue("viewer-data main Kotlin root must exist", viewerDataMainDir.isDirectory)

        // Strict, minimal allowlist keyed by repo-relative path with explicit rationale per file.
        // Do NOT add new UI editors or user-facing parsers here — use LocaleFormatters.formatTrimmedDecimal /
        // LocaleFormatters.parseDecimalFloat / LocaleFormatters.parseDecimalDouble instead.
        val allowlistedFiles = mapOf(
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui/AssetUploadLogic.kt" to
                "ASCII Biovision Hierarchy (.bvh) Frame Time header parser",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/HudOverlayLayoutSettings.kt" to
                "Persisted SharedPreferences ASCII coordinate serialization",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/SavedAccountProfiles.kt" to
                "Persisted SharedPreferences ASCII coordinate serialization",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/SpatialPinStore.kt" to
                "Persisted SharedPreferences ASCII coordinate serialization",
        )
        listOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/QuickPrefsEditMode.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/MaterialEditorDialog.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/MaterialEditorDialog.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatSlashCommands.kt",
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatSlashCommands.kt",
            "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/OfflineLinearArrayDialog.kt",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/PrefsDebugSettings.kt",
        ).forEach { migratedPath ->
            assertNull(
                "$migratedPath must remain migrated to LocaleFormatters and never be allowlisted",
                allowlistedFiles[migratedPath],
            )
        }
        allowlistedFiles.forEach { (file, rationale) ->
            assertTrue("Allowlist entry '$file' must document a non-blank rationale", rationale.isNotBlank())
        }

        val (violations, matchedAllowlistedFiles) = scanDecimalFormatAndRawFloatParseViolations(
            repoRoot = repoRoot,
            scanDirs = uiDirs + viewerDataMainDir,
            allowlistedFiles = allowlistedFiles,
        )

        assertTrue(
            "Found unallowlisted Locale.ROOT decimal formatting or raw .toFloatOrNull()/.toDoubleOrNull() " +
                "in viewer/ui or viewer-data across manifest modules. Use LocaleFormatters.formatTrimmedDecimal and " +
                "LocaleFormatters.parseDecimalFloat/parseDecimalDouble with the active Compose locale instead. " +
                "Violations: $violations",
            violations.isEmpty(),
        )
        val staleAllowlistEntries = (allowlistedFiles.keys - matchedAllowlistedFiles).sorted()
        assertTrue(
            "Remove stale entries from viewerUiDoesNotIntroduceLocaleRootDecimalFormattingOrRawFloatParsing " +
                "allowlist once migrated: $staleAllowlistEntries",
            staleAllowlistEntries.isEmpty(),
        )
    }

    private fun scanUiLocaleGuardrailViolations(
        repoRoot: File,
        scanDirs: List<File>,
        allowlistedLocaleGetDefaultFormatters: Map<String, String>,
    ): Pair<List<String>, Set<String>> {
        val stringFormatCallRegex = Regex("""\bString\.format\s*\(([^,\n)]+)""")
        val localeGetDefaultFormatterRegex = Regex(
            """(?:String\.format\s*\(\s*(?:java\.util\.)?Locale\.getDefault\s*\(\s*\)|\.withLocale\s*\(\s*(?:java\.util\.)?Locale\.getDefault\s*\(\s*\))""",
        )
        val ofLocalizedWithoutWithLocaleRegex = Regex(
            """DateTimeFormatter\.ofLocalized(?:Date|Time|DateTime)\s*\([^)]*\)(?:\s*\.\s*(?!withLocale\b)[A-Za-z0-9_]+\s*\((?:\([^()]*\)|[^()])*\))*\s*\.\s*format\s*\(""",
        )
        val rememberBlockRegex = Regex("""\bremember\s*\(([^)]*)\)\s*\{""")
        val dateFormatterInRememberRegex = Regex("""\b(?:DateTimeFormatter|[A-Za-z0-9_]*(?:DateFmt|TimeFmt)|SimpleDateFormat)\b""")

        val violations = mutableListOf<String>()
        val matchedAllowlisted = mutableSetOf<String>()

        fun lineNumberAt(code: String, offset: Int): Int {
            var lineNumber = 1
            for (i in 0 until offset) {
                if (code[i] == '\n') lineNumber++
            }
            return lineNumber
        }

        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, scanDirs)) {
            if (file.name == "LocaleFormatters.kt") continue
            val codeOnly = readKotlinSourceWithoutComments(file)

            // 1. Implicit-locale String.format(...)
            var fmtMatch = stringFormatCallRegex.find(codeOnly)
            while (fmtMatch != null) {
                val firstArg = fmtMatch.groupValues[1].trim()
                val hasExplicitLocale = firstArg.startsWith("Locale") ||
                    firstArg.startsWith("java.util.Locale") ||
                    firstArg.contains("locale", ignoreCase = true)
                if (!hasExplicitLocale) {
                    val line = lineNumberAt(codeOnly, fmtMatch.range.first)
                    violations += "$relative:$line [implicit_locale_string_format]: ${fmtMatch.value.trim()}"
                }
                fmtMatch = fmtMatch.next()
            }

            // 2. Locale.getDefault() directly inside UI formatters
            var defaultMatch = localeGetDefaultFormatterRegex.find(codeOnly)
            while (defaultMatch != null) {
                if (allowlistedLocaleGetDefaultFormatters[relative] != null) {
                    matchedAllowlisted += relative
                } else {
                    val line = lineNumberAt(codeOnly, defaultMatch.range.first)
                    violations += "$relative:$line [locale_get_default_ui_formatter]: ${defaultMatch.value.trim()}"
                }
                defaultMatch = defaultMatch.next()
            }

            // 3. DateTimeFormatter.ofLocalized* chained directly to .format(...) without .withLocale(...)
            var dtMatch = ofLocalizedWithoutWithLocaleRegex.find(codeOnly)
            while (dtMatch != null) {
                val line = lineNumberAt(codeOnly, dtMatch.range.first)
                violations += "$relative:$line [of_localized_date_time_missing_with_locale]: ${dtMatch.value.trim().replace('\n', ' ')}"
                dtMatch = dtMatch.next()
            }

            // 4. Unkeyed remember(...) blocks caching DateTimeFormatter / *DateFmt / *TimeFmt formatting
            var remMatch = rememberBlockRegex.find(codeOnly)
            while (remMatch != null) {
                val keys = remMatch.groupValues[1]
                val bodyStart = remMatch.range.last + 1
                var depth = 1
                var idx = bodyStart
                while (idx < codeOnly.length && depth > 0) {
                    when (codeOnly[idx]) {
                        '{' -> depth++
                        '}' -> depth--
                    }
                    idx++
                }
                val body = codeOnly.substring(bodyStart, (idx - 1).coerceAtLeast(bodyStart))
                if (dateFormatterInRememberRegex.containsMatchIn(body) && !keys.contains("locale", ignoreCase = true)) {
                    val line = lineNumberAt(codeOnly, remMatch.range.first)
                    violations += "$relative:$line [unkeyed_remember_date_formatter]: remember(${keys.trim().replace('\n', ' ')})"
                }
                remMatch = remMatch.next()
            }
        }
        return violations to matchedAllowlisted
    }

    @Test
    fun viewerUiAndDataEnforceLocaleGuardrailsAcrossModules() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val viewerDataMainDir = File(repoRoot, "viewer-data/src/main/kotlin")
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())
        assertTrue("viewer-data main Kotlin root must exist", viewerDataMainDir.isDirectory)

        val allowlistedLocaleGetDefaultFormatters = mapOf(
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/ChatLogHistorySheet.kt" to
                "Legacy chat log timestamp formatter tracked separately from migrated sites",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/EstateCovenantTab.kt" to
                "Legacy covenant timestamp formatter tracked separately from migrated sites",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/EstateToolsSection.kt" to
                "Legacy covenant timestamp formatter tracked separately from migrated sites",
            "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/ViewerDataHostBridge.kt" to
                "Non-Compose fallback string template formatter in viewer-data bridge",
        )
        listOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsCameraTab.kt",
            "app/src/main/kotlin/app/linkpoint/viewer/ui/PlacesDrawer.kt",
            "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/BuildStudioArrayUi.kt",
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/ProfileInventoryTexturePicker.kt",
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/EventReminderDialog.kt",
        ).forEach { migratedPath ->
            assertNull(
                "$migratedPath must remain migrated and never be allowlisted",
                allowlistedLocaleGetDefaultFormatters[migratedPath],
            )
        }
        allowlistedLocaleGetDefaultFormatters.forEach { (file, rationale) ->
            assertTrue("Allowlist entry '$file' must document a non-blank rationale", rationale.isNotBlank())
        }

        val (violations, matchedAllowlisted) = scanUiLocaleGuardrailViolations(
            repoRoot = repoRoot,
            scanDirs = uiDirs + viewerDataMainDir,
            allowlistedLocaleGetDefaultFormatters = allowlistedLocaleGetDefaultFormatters,
        )
        assertTrue(
            "Found locale guardrail violations across :app, :viewer-host-ui, :viewer-data, and :feature-*:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
        val staleEntries = (allowlistedLocaleGetDefaultFormatters.keys - matchedAllowlisted).sorted()
        assertTrue(
            "Remove stale entries from viewerUiAndDataEnforceLocaleGuardrailsAcrossModules allowlist: $staleEntries",
            staleEntries.isEmpty(),
        )
    }

    @Test
    fun staticLocaleGuardrailScannersCatchSyntheticRegressionsAcrossModules() {
        val tmpRoot = kotlin.io.path.createTempDirectory("linkpoint-l10n-guardrails").toFile()
        try {
            val viewerDataDir = File(tmpRoot, "viewer-data/src/main/kotlin/app/linkpoint/viewer/data").apply { mkdirs() }
            val viewerHostUiDir = File(tmpRoot, "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui").apply { mkdirs() }
            val featureDir = File(tmpRoot, "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui").apply { mkdirs() }

            File(viewerDataDir, "SyntheticDebugParser.kt").writeText(
                """
                package app.linkpoint.viewer.data
                fun parseBad(raw: String): Float? = raw.trim().toFloatOrNull()
                """.trimIndent(),
            )
            File(featureDir, "SyntheticSpeedHud.kt").writeText(
                """
                package app.linkpoint.viewer.ui
                import java.util.Locale
                fun badSpeed(v: Float): String = String.format(Locale.ROOT, "%.1f m/s", v)
                fun badStatus(tpl: String, name: String): String = String.format(tpl, name)
                """.trimIndent(),
            )
            File(viewerHostUiDir, "SyntheticLocaleRegressions.kt").writeText(
                """
                package app.linkpoint.viewer.ui
                import java.time.Instant
                import java.time.ZoneId
                import java.time.format.DateTimeFormatter
                import java.time.format.FormatStyle
                import java.util.Locale
                fun badDefaultFmt(v: Float): String = String.format(Locale.getDefault(), "%.1f", v)
                fun badLocalizedDate(ms: Long): String =
                    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                        .withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochMilli(ms))
                fun badRemember(ts: Long, activeLocale: Locale) {
                    val x = remember(ts) {
                        Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(cooldownDateFmt.withLocale(activeLocale))
                    }
                }
                """.trimIndent(),
            )

            val scanDirs = listOf(viewerDataDir, viewerHostUiDir, featureDir)
            val (numericViolations, _) = scanDecimalFormatAndRawFloatParseViolations(
                repoRoot = tmpRoot,
                scanDirs = scanDirs,
                allowlistedFiles = emptyMap(),
            )
            assertTrue(
                "Expected raw_float_or_double_parse in viewer-data, got: $numericViolations",
                numericViolations.any { it.contains("viewer-data/") && it.contains("[raw_float_or_double_parse]") },
            )
            assertTrue(
                "Expected locale_root_decimal_format in feature-world-tools, got: $numericViolations",
                numericViolations.any { it.contains("feature-world-tools/") && it.contains("[locale_root_decimal_format]") },
            )

            val (uiViolations, _) = scanUiLocaleGuardrailViolations(
                repoRoot = tmpRoot,
                scanDirs = scanDirs,
                allowlistedLocaleGetDefaultFormatters = emptyMap(),
            )
            assertTrue(
                "Expected implicit_locale_string_format in feature-world-tools, got: $uiViolations",
                uiViolations.any { it.contains("feature-world-tools/") && it.contains("[implicit_locale_string_format]") },
            )
            assertTrue(
                "Expected locale_get_default_ui_formatter in viewer-host-ui, got: $uiViolations",
                uiViolations.any { it.contains("viewer-host-ui/") && it.contains("[locale_get_default_ui_formatter]") },
            )
            assertTrue(
                "Expected of_localized_date_time_missing_with_locale in viewer-host-ui, got: $uiViolations",
                uiViolations.any { it.contains("viewer-host-ui/") && it.contains("[of_localized_date_time_missing_with_locale]") },
            )
            assertTrue(
                "Expected unkeyed_remember_date_formatter in viewer-host-ui, got: $uiViolations",
                uiViolations.any { it.contains("viewer-host-ui/") && it.contains("[unkeyed_remember_date_formatter]") },
            )
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    private fun readKotlinSourceWithoutComments(file: File): String = stripKotlinCommentsPreservingLines(readUtf8(file))

    private fun scanListSorterViolations(
        repoRoot: File,
        roots: List<File>,
        allowlistedFiles: Map<String, String> = emptyMap(),
        matchedAllowlistedFiles: MutableSet<String>? = null,
    ): List<String> {
        val forbiddenPatterns = listOf(
            "String.CASE_INSENSITIVE_ORDER" to Regex("""\bString\.CASE_INSENSITIVE_ORDER\b"""),
            "compareCaseInsensitive" to Regex("""\bcompareCaseInsensitive\b"""),
            "lowercase_in_sorter" to Regex(
                """\b(?:sortedBy|sortedByDescending|sortBy|sortByDescending|thenBy|thenByDescending|compareBy|compareByDescending)\b[^{;\n]*\{[^{}]{0,240}\.lowercase\s*\(""",
            ),
            "lowercase_before_compareTo" to Regex("""\.lowercase\s*\([^)]*\)\s*\.compareTo\s*\("""),
            "lowercase_inside_compareTo" to Regex("""\.compareTo\s*\([^)]*\.lowercase\s*\("""),
            "lowerName_in_sorter" to Regex(
                """\b(?:sortedBy|sortedByDescending|sortBy|sortByDescending|thenBy|thenByDescending|compareBy|compareByDescending)\b[^{;\n]*\{[^{}]{0,240}\blowerName\b""",
            ),
            "raw_name_orEmpty_in_sorter" to Regex(
                """\b(?:sortedBy|sortedByDescending|sortBy|sortByDescending|thenBy|thenByDescending|compareBy|compareByDescending)\b[^{;\n]*\{[^{}]{0,240}\.name\.orEmpty\s*\(""",
            ),
        )
        val violations = mutableListOf<String>()

        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, roots)) {
            val codeOnly = readKotlinSourceWithoutComments(file)
            for ((ruleName, regex) in forbiddenPatterns) {
                var match = regex.find(codeOnly)
                while (match != null) {
                    if (allowlistedFiles[relative] != null) {
                        if (matchedAllowlistedFiles != null) {
                            matchedAllowlistedFiles += relative
                        }
                    } else {
                        val offset = match.range.first
                        var lineNumber = 1
                        for (i in 0 until offset) {
                            if (codeOnly[i] == '\n') lineNumber++
                        }
                        val snippet = match.value.trim().replace('\n', ' ')
                        violations += "$relative:$lineNumber [$ruleName]: $snippet"
                    }
                    match = match.next()
                }
            }
        }
        return violations
    }

    @Test
    fun viewerUiAndDataListSortersUseLocaleCollationWithoutRawCaseFolding() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val coreRoot = File(repoRoot, "core/src/main/kotlin")
        assertTrue("Expected :core main Kotlin root to exist at ${coreRoot.absolutePath}", coreRoot.isDirectory)
        val scanRoots = UiSourceRootManifest.resolveUiDirs(repoRoot) +
            UiSourceRootManifest.resolveViewerDataDirs(repoRoot) +
            UiSourceRootManifest.resolveViewerRoots(repoRoot) +
            coreRoot
        assertTrue("Manifest scan roots must not be empty", scanRoots.isNotEmpty())

        // Strict, minimal allowlist keyed by repo-relative path with explicit rationale per file.
        // Only deterministic serialization / archive wire-order sites belong here — all user-facing
        // list sorters in viewer/ui, viewer/data, viewer, and :core must use LocaleCollation.
        val allowlistedFiles = mapOf(
            "core/src/main/kotlin/app/linkpoint/core/sim/LocalGridIarCodec.kt" to
                "Deterministic IAR archive inspection/serialization ordering using Locale.ROOT",
        )
        allowlistedFiles.forEach { (file, rationale) ->
            assertTrue("Allowlist entry '$file' must document a non-blank rationale", rationale.isNotBlank())
        }
        val matchedAllowlistedFiles = mutableSetOf<String>()

        val violations = scanListSorterViolations(
            repoRoot = repoRoot,
            roots = scanRoots,
            allowlistedFiles = allowlistedFiles,
            matchedAllowlistedFiles = matchedAllowlistedFiles,
        )

        assertTrue(
            "Found raw UTF-16 / lowercase list sorters across manifest viewer/ui, viewer/data, viewer, and :core roots. " +
                "Use LocaleFormatters / LocaleCollation (Collator.SECONDARY) instead. " +
                "Violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
        val staleAllowlistEntries = (allowlistedFiles.keys - matchedAllowlistedFiles).sorted()
        assertTrue(
            "Remove stale entries from viewerUiAndDataListSortersUseLocaleCollationWithoutRawCaseFolding " +
                "allowlist once migrated: $staleAllowlistEntries",
            staleAllowlistEntries.isEmpty(),
        )
    }

    @Test
    fun allLocalizedCoreAndAppEnumsBuiltInRoutinesAndAppFunctionsHaveValidStringResources() {
        val checkedIds = mutableListOf<Pair<String, Int>>()
        fun record(label: String, resId: Int) {
            assertTrue("Expected non-zero @StringRes for $label", resId != 0)
            checkedIds += label to resId
        }

        // Pure-JVM :core enum mappers in LocalizedCoreEnums.kt + PresenceLocalization.kt
        AbuseReportCategory.entries.forEach { record("AbuseReportCategory.${it.name}", it.labelRes()) }
        AoSlot.entries.forEach {
            record("AoSlot.${it.name}.label", it.labelRes())
            record("AoSlot.${it.name}.short", it.shortLabelRes())
        }
        AssetBlacklistType.entries.forEach { record("AssetBlacklistType.${it.name}", it.labelRes()) }
        BugReportSeverity.entries.forEach { record("BugReportSeverity.${it.name}", it.labelRes()) }
        BugReportStatus.entries.forEach { record("BugReportStatus.${it.name}", it.labelRes()) }
        CacheBucket.entries.forEach {
            record("CacheBucket.${it.name}.label", it.labelRes())
            record("CacheBucket.${it.name}.desc", it.descriptionRes())
        }
        CameraMode.entries.forEach { record("CameraMode.${it.name}", it.labelRes()) }
        CameraRailEasing.entries.forEach { record("CameraRailEasing.${it.name}", it.labelRes()) }
        assertEquals(
            "CameraRailEasing.labelRes() entries must be distinct",
            CameraRailEasing.entries.size,
            CameraRailEasing.entries.map { it.labelRes() }.toSet().size,
        )
        CameraSnapPreset.entries.forEach { record("CameraSnapPreset.${it.name}", it.labelRes()) }
        ConnectionState.entries.forEach { record("ConnectionState.${it.name}", it.labelRes()) }
        GridSearchLandType.entries.forEach { record("GridSearchLandType.${it.name}", it.labelRes()) }
        GridSearchPlaceCategory.entries.forEach { record("GridSearchPlaceCategory.${it.name}", it.labelRes()) }
        ParcelCategory.entries.forEach { record("ParcelCategory.${it.name}", it.labelRes()) }
        assertEquals(
            "ParcelCategory.labelRes() entries must be distinct",
            ParcelCategory.entries.size,
            ParcelCategory.entries.map { it.labelRes() }.toSet().size,
        )
        GridSearchSortOrder.entries.forEach { record("GridSearchSortOrder.${it.name}", it.labelRes()) }
        GridSearchTab.entries.forEach { record("GridSearchTab.${it.name}", it.labelRes()) }
        MaturityRating.entries.forEach { record("MaturityRating.${it.name}", it.labelRes()) }
        McpAccessScope.entries.forEach {
            record("McpAccessScope.${it.name}.label", it.labelRes())
            record("McpAccessScope.${it.name}.summary", it.summaryRes())
        }
        McpAuditDecision.entries.forEach { record("McpAuditDecision.${it.name}", it.labelRes()) }
        McpPermissionProfile.entries.forEach {
            record("McpPermissionProfile.${it.name}.label", it.labelRes())
            record("McpPermissionProfile.${it.name}.desc", it.descriptionRes())
        }
        McpToolCategory.entries.forEach { record("McpToolCategory.${it.name}", it.labelRes()) }
        McpToolPermission.entries.forEach { record("McpToolPermission.${it.name}", it.labelRes()) }
        MeanCollisionType.entries.forEach { record("MeanCollisionType.${it.name}", it.descriptionRes()) }
        MeshAnomalyType.entries.forEach { record("MeshAnomalyType.${it.name}", it.labelRes()) }
        MeshAssetSourceKind.entries.forEach { record("MeshAssetSourceKind.${it.name}", it.labelRes()) }
        MuteType.entries.forEach { record("MuteType.${it.name}", it.labelRes()) }
        PhotoLookFilter.entries.forEach { record("PhotoLookFilter.${it.name}", it.labelRes()) }
        PoseBoneGroup.entries.forEach { group ->
            record("PoseBoneGroup.${group.name}", group.labelRes())
            group.joints.forEach { joint ->
                record("PoseJointSpec.${joint.boneName}", joint.labelRes())
            }
        }
        POSER_HAND_POSE_OPTIONS.forEach { opt ->
            record("POSER_HAND_POSE_OPTIONS.${opt.id}", opt.labelRes)
        }
        POSER_EMOTE_OPTIONS.forEach { opt ->
            record("POSER_EMOTE_OPTIONS.${opt.emoteName.ifEmpty { "none" }}", opt.labelRes)
        }
        assertEquals(
            "POSER_EMOTE_OPTIONS.labelRes entries must be distinct",
            POSER_EMOTE_OPTIONS.size,
            POSER_EMOTE_OPTIONS.map { it.labelRes }.toSet().size,
        )
        LinkService.entries.forEach { record("LinkService.${it.name}", it.labelRes()) }
        assertEquals(
            "LinkService.labelRes() entries must be distinct",
            LinkService.entries.size,
            LinkService.entries.map { it.labelRes() }.toSet().size,
        )
        PresenceStatus.entries.forEach {
            record("PresenceStatus.${it.name}.label", it.presenceLabelRes())
            record("PresenceStatus.${it.name}.short", it.presenceShortLabelRes())
        }
        PrimPreset.entries.forEach { record("PrimPreset.${it.name}", it.labelRes()) }
        StudioBackdropMode.entries.forEach { record("StudioBackdropMode.${it.name}", it.labelRes()) }
        StudioLightPlacement.entries.forEach { record("StudioLightPlacement.${it.name}", it.labelRes()) }
        TerraformAction.entries.forEach { record("TerraformAction.${it.name}", it.labelRes()) }
        ToneMapperCurve.entries.forEach { record("ToneMapperCurve.${it.name}", it.labelRes()) }
        VideoPolicyBlockReason.entries.forEach { record("VideoPolicyBlockReason.${it.name}", it.labelRes()) }
        WearableCategory.entries.forEach { record("WearableCategory.${it.name}", it.labelRes()) }
        WearableType.entries.forEach { record("WearableType.${it.name}", it.labelRes()) }
        WeatherPreset.entries.forEach { record("WeatherPreset.${it.name}", it.labelRes()) }

        // All 55 attachment points + all 11 BoM channels + wardrobe type badges
        val positiveAttachmentPoints = AttachmentPoints.ALL.filter { it.first > 0 }
        assertEquals(55, positiveAttachmentPoints.size)
        val attachmentPointResIds = positiveAttachmentPoints.map { (id, name) ->
            val resId = attachmentPointLabelResOrNull(id)
            assertNotNull("Missing attachmentPointLabelResOrNull for point $id ($name)", resId)
            record("AttachmentPoint.$id", resId!!)
            resId
        }
        assertEquals(
            "attachmentPointLabelResOrNull entries must be distinct",
            positiveAttachmentPoints.size,
            attachmentPointResIds.toSet().size,
        )
        assertEquals(
            UiText.StringResource(R.string.enum_attachment_point_generic),
            attachmentPointLabelUiText(0),
        )
        assertEquals(
            UiText.StringResource(R.string.enum_attachment_point_numbered, 99),
            attachmentPointLabelUiText(99),
        )

        assertEquals(11, AvatarTextureSlots.BOM_CHANNELS.size)
        val bomLabelResIds = AvatarTextureSlots.BOM_CHANNELS.map { spec ->
            val fullRes = bomChannelLabelResOrNull(spec.bakedSlot)
            val shortRes = bomChannelShortLabelResOrNull(spec.bakedSlot)
            assertNotNull("Missing bomChannelLabelResOrNull for ${spec.label}", fullRes)
            assertNotNull("Missing bomChannelShortLabelResOrNull for ${spec.shortLabel}", shortRes)
            assertEquals(fullRes, spec.labelRes())
            assertEquals(shortRes, spec.shortLabelRes())
            record("BomChannelSpec.${spec.bakedSlot}.label", fullRes!!)
            record("BomChannelSpec.${spec.bakedSlot}.short", shortRes!!)
            fullRes
        }
        assertEquals(
            "bomChannelLabelResOrNull entries must be distinct",
            AvatarTextureSlots.BOM_CHANNELS.size,
            bomLabelResIds.toSet().size,
        )
        val dummyItem = InventoryItem(
            id = java.util.UUID(0L, 1L),
            parentId = java.util.UUID(0L, 2L),
            name = "Sample",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
        )
        for (assetType in listOf(49, 6, 13, 5, 0)) {
            val candidate = InventoryWardrobeCandidate(
                item = dummyItem,
                targetItemId = dummyItem.id,
                resolvedName = dummyItem.name,
                folderBreadcrumb = "Objects",
                wearableType = null,
                effectiveAssetType = assetType,
                isAlreadyWorn = false,
            )
            record("InventoryWardrobeCandidate.assetType.$assetType", candidate.typeBadgeLabelRes)
        }

        // :app enums with @StringRes properties
        MovementControlStyle.entries.forEach {
            record("MovementControlStyle.${it.name}.label", it.labelRes)
            record("MovementControlStyle.${it.name}.short", it.shortLabelRes)
        }
        JoystickHorizontalMode.entries.forEach { record("JoystickHorizontalMode.${it.name}", it.labelRes) }
        ThumbstickPlacement.entries.forEach {
            record("ThumbstickPlacement.${it.name}.label", it.labelRes)
            record("ThumbstickPlacement.${it.name}.short", it.shortLabelRes)
        }
        DoubleTapLandAction.entries.forEach {
            record("DoubleTapLandAction.${it.name}.label", it.labelRes)
            record("DoubleTapLandAction.${it.name}.short", it.shortLabelRes)
        }
        ActionCategory.entries.forEach { record("ActionCategory.${it.name}", it.labelRes) }
        WorldAction.entries.forEach { record("WorldAction.${it.name}", it.labelRes) }
        LeftStickMode.entries.forEach {
            record("LeftStickMode.${it.name}.label", it.labelRes)
            record("LeftStickMode.${it.name}.summary", it.summaryRes)
        }
        GamepadPreset.entries.forEach {
            record("GamepadPreset.${it.name}.label", it.labelRes)
            record("GamepadPreset.${it.name}.summary", it.summaryRes)
        }
        CornerProfile.entries.forEach { record("CornerProfile.${it.name}", it.labelRes) }
        DensityProfile.entries.forEach { record("DensityProfile.${it.name}", it.labelRes) }
        MotionProfile.entries.forEach { record("MotionProfile.${it.name}", it.labelRes) }
        ShadowPolicy.entries.forEach { record("ShadowPolicy.${it.name}", it.labelRes) }
        PaletteFamily.entries.forEach { record("PaletteFamily.${it.name}", it.labelRes) }
        AreaSearchBulkAction.entries.forEach { record("AreaSearchBulkAction.${it.name}", it.labelRes) }
        LayerManagerCategory.entries.forEach { record("LayerManagerCategory.${it.name}", it.labelRes) }
        BuildStudioTab.entries.forEach { record("BuildStudioTab.${it.name}", it.labelRes) }
        LegacyMappingOption.entries.forEach { record("LegacyMappingOption.${it.name}", it.labelRes) }
        LegacyShininessOption.entries.forEach { record("LegacyShininessOption.${it.name}", it.labelRes) }
        LegacyBumpinessOption.entries.forEach { record("LegacyBumpinessOption.${it.name}", it.labelRes) }
        GridSplashTab.entries.forEach { record("GridSplashTab.${it.name}", it.labelRes) }
        InventoryViewMode.entries.forEach { record("InventoryViewMode.${it.name}", it.labelRes) }
        RecentTimeWindow.entries.forEach { record("RecentTimeWindow.${it.name}", it.labelRes) }
        InventoryAssetFilter.entries.forEach { record("InventoryAssetFilter.${it.name}", it.labelRes) }
        NotificationFilterTab.entries.forEach { record("NotificationFilterTab.${it.name}", it.labelRes) }
        PhototoolsTab.entries.forEach { record("PhototoolsTab.${it.name}", it.labelRes) }
        ClassifiedCategory.entries.forEach { record("ClassifiedCategory.${it.name}", it.labelRes) }
        LocalChatRange.entries.forEach {
            record("LocalChatRange.${it.name}.short", it.shortLabelRes)
            record("LocalChatRange.${it.name}.placeholder", it.placeholderRes)
        }
        TouchCockpitTab.entries.forEach { record("TouchCockpitTab.${it.name}", it.labelRes) }
        UiAudioProfile.entries.forEach { record("UiAudioProfile.${it.name}", it.labelRes) }
        VSyncMode.entries.forEach {
            record("VSyncMode.${it.name}.label", it.labelRes)
            record("VSyncMode.${it.name}.short", it.shortLabelRes)
            record("VSyncMode.${it.name}.summary", it.summaryRes)
        }
        FrameRateCap.entries.forEach { record("FrameRateCap.${it.name}", it.labelRes()) }
        GraphicsPreset.entries.forEach {
            record("GraphicsPreset.${it.name}.label", it.labelRes)
            record("GraphicsPreset.${it.name}.short", it.shortLabelRes)
            record("GraphicsPreset.${it.name}.summary", it.summaryRes)
        }
        SnapshotFormat.entries.forEach { record("SnapshotFormat.${it.name}", it.labelRes) }
        SnapshotResolution.entries.forEach { record("SnapshotResolution.${it.name}", it.labelRes) }
        SnapshotFramingMode.entries.forEach { record("SnapshotFramingMode.${it.name}", it.labelRes) }
        SnapshotSource.entries.forEach { record("SnapshotSource.${it.name}", it.labelRes()) }
        VideoResolution.entries.forEach { record("VideoResolution.${it.name}", it.labelRes) }
        RenderEngineBackend.entries.forEach {
            record("RenderEngineBackend.${it.name}.display", it.displayNameRes)
            record("RenderEngineBackend.${it.name}.short", it.shortLabelRes)
        }
        FilamentGraphicsApi.entries.forEach {
            record("FilamentGraphicsApi.${it.name}.display", it.displayNameRes)
            record("FilamentGraphicsApi.${it.name}.short", it.shortLabelRes)
        }
        FilamentBackendApi.entries.forEach {
            record("FilamentBackendApi.${it.name}.label", it.labelRes)
            record("FilamentBackendApi.${it.name}.engine", it.engineLabelRes)
        }
        AntiAliasingMode.entries.forEach {
            record("AntiAliasingMode.${it.name}.label", it.labelRes)
            record("AntiAliasingMode.${it.name}.short", it.shortLabelRes)
        }
        SsaoQuality.entries.forEach {
            record("SsaoQuality.${it.name}.label", it.labelRes)
            record("SsaoQuality.${it.name}.short", it.shortLabelRes)
        }

        // All 10 built-in Quick Routines + all 30 built-in steps
        assertEquals(10, BuiltInRoutines.ALL.size)
        var totalBuiltInSteps = 0
        for (routine in BuiltInRoutines.ALL) {
            val nameRes = LocalizedQuickRoutines.nameResOrNull(routine.id)
            val summaryRes = LocalizedQuickRoutines.summaryResOrNull(routine.id)
            assertNotNull("Missing localized nameRes for built-in routine ${routine.id}", nameRes)
            assertNotNull("Missing localized summaryRes for built-in routine ${routine.id}", summaryRes)
            record("QuickRoutine.${routine.id}.name", nameRes!!)
            record("QuickRoutine.${routine.id}.summary", summaryRes!!)
            routine.steps.forEachIndexed { idx, step ->
                totalBuiltInSteps++
                val stepRes = LocalizedQuickRoutines.stepLabelResOrNull(routine.id, idx)
                assertNotNull("Missing localized stepLabelRes for ${routine.id}[$idx]", stepRes)
                record("QuickRoutine.${routine.id}.step[$idx]", stepRes!!)
                val byToolAndLabel = LocalizedQuickRoutines.builtInStepLabelResOrNull(step.toolName, step.label)
                assertNotNull("Missing builtInStepLabelResOrNull for ${step.toolName}/${step.label}", byToolAndLabel)
                assertTrue("Expected non-zero builtInStepLabelResOrNull", byToolAndLabel!! != 0)
            }
        }
        assertEquals(30, totalBuiltInSteps)
        assertNull(LocalizedQuickRoutines.nameResOrNull("custom_user_routine"))
        assertNull(LocalizedQuickRoutines.summaryResOrNull("custom_user_routine"))
        assertNull(LocalizedQuickRoutines.stepLabelResOrNull("custom_user_routine", 0))

        // All 12 AppFunctions error resources (11 strings + 1 plurals) + routine copy format string
        listOf(
            "app_functions_error_disabled" to R.string.app_functions_error_disabled,
            "app_functions_error_unknown_function" to R.string.app_functions_error_unknown_function,
            "app_functions_error_kill_switch_engaged" to R.string.app_functions_error_kill_switch_engaged,
            "app_functions_error_runner_uninitialized" to R.string.app_functions_error_runner_uninitialized,
            "app_functions_error_missing_routine_selector" to R.string.app_functions_error_missing_routine_selector,
            "app_functions_error_routine_not_found" to R.string.app_functions_error_routine_not_found,
            "app_functions_error_disallowed_routine_tool" to R.string.app_functions_error_disallowed_routine_tool,
            "app_functions_error_routine_cancelled" to R.plurals.app_functions_error_routine_cancelled,
            "app_functions_error_routine_failed" to R.string.app_functions_error_routine_failed,
            "app_functions_error_routine_already_running" to R.string.app_functions_error_routine_already_running,
            "app_functions_error_runtime_unavailable" to R.string.app_functions_error_runtime_unavailable,
            "app_functions_error_cancelled" to R.string.app_functions_error_cancelled,
            "app_functions_error_unexpected" to R.string.app_functions_error_unexpected,
            "automation_routine_copy_name" to R.string.automation_routine_copy_name,
        ).forEach { (k, id) -> record(k, id) }

        assertTrue("Expected hundreds of verified @StringRes mappings", checkedIds.size >= 400)
    }

    @Test
    fun viewerUiFormattingRoutesThroughLocaleFormattersWithoutUnlocalizedPatterns() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val privacyShieldFile = File(repoRoot, "media-audio/src/main/kotlin/app/linkpoint/viewer/PrivacyShield.kt")
        val worldSharedDir = File(repoRoot, "world/src/main/kotlin/app/linkpoint/viewer/world/shared")
        val parcelBudgetModelsFile = File(repoRoot, "core/src/main/kotlin/app/linkpoint/core/scene/ParcelBudgetModels.kt")
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())
        assertTrue("PrivacyShield.kt must exist: ${privacyShieldFile.path}", privacyShieldFile.isFile)
        assertTrue("world/shared directory must exist: ${worldSharedDir.path}", worldSharedDir.isDirectory)
        assertTrue("ParcelBudgetModels.kt must exist: ${parcelBudgetModelsFile.path}", parcelBudgetModelsFile.isFile)

        val forbiddenPatterns = listOf(
            "direct_float_format" to Regex(""""[^"\n]*%[+-]?\d*\.\d+f[^"\n]*"\s*\.format\s*\("""),
            "locale_us" to Regex("""\bLocale\.US\b"""),
            "locale_root" to Regex("""\bLocale\.ROOT\b"""),
            "date_time_of_pattern" to Regex("""\bDateTimeFormatter\.ofPattern\b"""),
        )

        // Explicit technical allowlist keyed by repo-relative path for ASCII tokens, test tags,
        // ISO codes, hex colors, MIME/URL matching, slash-command parsing, and CSV filename timestamps.
        val technicalAllowlist: Map<String, Set<String>> = mapOf(
            "core/src/main/kotlin/app/linkpoint/core/scene/ParcelBudgetModels.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/DestinationScreens.kt" to setOf("locale_root", "date_time_of_pattern"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/GroupDetailItems.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/GroupsChat.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/InventoryFilterSheet.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/PeopleFriendsTab.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/ProfileScreen.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/RootSubViewBarHost.kt" to setOf("locale_root"),
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldScreenStateSyncEffects.kt" to setOf("locale_root"),
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/RecentPeopleScreen.kt" to setOf("locale_root"),
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/SocialAndRlvaUi.kt" to setOf("locale_root"),
            "viewer-host-ui/src/main/kotlin/app/linkpoint/viewer/ui/WorldChatSlashCommands.kt" to setOf("locale_root"),
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/CustomThemeStudioSection.kt" to setOf("locale_root"),
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/BomLayerManagerTab.kt" to setOf("locale_root"),
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/FavoriteWearablesTab.kt" to setOf("locale_root"),
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/OutfitColorMatcherUi.kt" to setOf("locale_root"),
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/WearableColorTintUi.kt" to setOf("locale_root"),
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/ChatMenusAndVoiceCall.kt" to setOf("locale_root"),
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/GroupListSortFilter.kt" to setOf("locale_root"),
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/GroupNotificationRulesSheet.kt" to setOf("locale_root"),
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/CombatSettingsDialog.kt" to setOf("locale_root"),
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/MaterialEditorDialog.kt" to setOf("locale_root"),
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/SharedMediaLogicAndProber.kt" to setOf("locale_root"),
            "viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui/RadarFilterSortLogic.kt" to setOf("locale_root"),
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui/AssetUploadLogic.kt" to setOf("locale_root"),
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui/MerchantImContextLogic.kt" to setOf("locale_root"),
            "viewer-host/src/main/kotlin/app/linkpoint/viewer/ui/OfflineCompanionHubLogic.kt" to setOf("locale_root"),
        )
        listOf(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldHudTopOverlay.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/VehicleCockpitOverlay.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/PlacesRegionTrackerTabContent.kt",
            "feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/ResidentVaultBackupSheets.kt",
            "feature-inventory/src/main/kotlin/app/linkpoint/viewer/ui/InventoryMediaPreviewSheet.kt",
            "feature-social/src/main/kotlin/app/linkpoint/viewer/ui/ParcelVenueProfileSheet.kt",
            "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui/SoundStudioWaveform.kt",
            "world/src/main/kotlin/app/linkpoint/viewer/world/shared/RenderMetadataOverlayCollector.kt",
        ).forEach { migratedPath ->
            assertNull(
                "$migratedPath must remain migrated and never be in technicalAllowlist",
                technicalAllowlist[migratedPath],
            )
        }

        val scanFiles = buildList {
            addAll(UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs))
            add("media-audio/src/main/kotlin/app/linkpoint/viewer/PrivacyShield.kt" to privacyShieldFile)
            addAll(UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, listOf(worldSharedDir)))
            add("core/src/main/kotlin/app/linkpoint/core/scene/ParcelBudgetModels.kt" to parcelBudgetModelsFile)
        }

        val violations = mutableListOf<String>()
        val matchedAllowlistRules = mutableMapOf<String, MutableSet<String>>()
        for ((relative, file) in scanFiles) {
            if (file.name == "LocaleFormatters.kt") continue
            val allowedRules = technicalAllowlist[relative].orEmpty()
            val codeOnly = readKotlinSourceWithoutComments(file)
            for ((ruleName, regex) in forbiddenPatterns) {
                var match = regex.find(codeOnly)
                while (match != null) {
                    if (ruleName in allowedRules) {
                        matchedAllowlistRules.getOrPut(relative) { mutableSetOf() } += ruleName
                    } else {
                        val offset = match.range.first
                        var lineNumber = 1
                        for (i in 0 until offset) {
                            if (codeOnly[i] == '\n') lineNumber++
                        }
                        val snippet = match.value.trim().replace('\n', ' ')
                        violations += "$relative:$lineNumber [$ruleName]: $snippet"
                    }
                    match = match.next()
                }
            }
        }

        assertTrue(
            "Found unlocalized UI formatting calls bypassing LocaleFormatters. " +
                "Route user-facing decimals, currency, timestamps, and case-folding through LocaleFormatters / Locale.getDefault(). " +
                "Violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
        val staleAllowlistEntries = technicalAllowlist.entries.flatMap { (path, rules) ->
            val matched = matchedAllowlistRules[path].orEmpty()
            (rules - matched).map { "$path [$it]" }
        }.sorted()
        assertTrue(
            "Remove stale entries from viewerUiFormattingRoutesThroughLocaleFormattersWithoutUnlocalizedPatterns " +
                "technicalAllowlist once migrated: $staleAllowlistEntries",
            staleAllowlistEntries.isEmpty(),
        )
    }

    private fun stripKotlinCommentsPreservingLines(rawSource: String): String {
        val blockCommentRegex = Regex("""/\*[\s\S]*?\*/""")
        val lineCommentRegex = Regex("""//[^\n]*""")
        val withoutBlock = blockCommentRegex.replace(rawSource) { match ->
            match.value.replace(Regex("""[^\n]"""), " ")
        }
        return lineCommentRegex.replace(withoutBlock) { match ->
            " ".repeat(match.value.length)
        }
    }

    internal fun findManualEnglishPluralViolations(
        relativePath: String,
        rawSource: String,
    ): List<String> {
        val codeOnly = stripKotlinCommentsPreservingLines(rawSource)
        val pluralRegex = Regex("""\bif\s*\([^)\n]*(?:==|!=)\s*1\b[^)\n]*\)\s*"[^"\n]*"""")
        val violations = mutableListOf<String>()
        var match = pluralRegex.find(codeOnly)
        while (match != null) {
            val offset = match.range.first
            var lineNumber = 1
            for (i in 0 until offset) {
                if (codeOnly[i] == '\n') lineNumber++
            }
            violations += "$relativePath:$lineNumber: ${match.value.trim()}"
            match = match.next()
        }
        return violations
    }

    @Test
    fun chatTranslationLanguagePickerLocalizesAndSortsWithLocaleCollation() {
        assertEquals(59, SupportedTranslationLanguages.all.size)

        val locales = listOf(
            java.util.Locale.ENGLISH,
            java.util.Locale.FRENCH,
            java.util.Locale.GERMAN,
        )
        for (locale in locales) {
            val sorted = filterAndSortTranslationLanguages(query = "", locale = locale)
            assertEquals("Expected all 59 languages for $locale", 59, sorted.size)
            val collator = LocaleCollation.stringComparator(locale)
            val expectedOrder = sorted.sortedWith(
                Comparator { a, b ->
                    val cmp = collator.compare(a.localizedDisplayName(locale), b.localizedDisplayName(locale))
                    if (cmp != 0) cmp else a.code.compareTo(b.code)
                },
            )
            assertEquals("Languages must be collated with LocaleCollation for $locale", expectedOrder, sorted)
        }

        // Verify display names actually localize across locales (not stuck on hardcoded English)
        val germanEn = SupportedTranslationLanguages.displayNameFor("de", java.util.Locale.ENGLISH)
        val germanFr = SupportedTranslationLanguages.displayNameFor("de", java.util.Locale.FRENCH)
        val germanDe = SupportedTranslationLanguages.displayNameFor("de", java.util.Locale.GERMAN)
        assertEquals("German", germanEn)
        assertTrue(
            "Expected French localized name for 'de' (got '$germanFr')",
            germanFr.equals("allemand", ignoreCase = true),
        )
        assertTrue(
            "Expected German localized name for 'de' (got '$germanDe')",
            germanDe.equals("Deutsch", ignoreCase = true),
        )

        // Verify filtering matches both localized display name and BCP-47 code
        val frMatchesByName = filterAndSortTranslationLanguages(query = "allemand", locale = java.util.Locale.FRENCH)
        assertTrue("Expected 'de' when searching 'allemand' in French", frMatchesByName.any { it.code == "de" })
        val frMatchesByCode = filterAndSortTranslationLanguages(query = "ja", locale = java.util.Locale.FRENCH)
        assertTrue("Expected 'ja' when searching code 'ja' in French", frMatchesByCode.any { it.code == "ja" })

        // Verify offline packs keep downloaded models first while collating within each partition
        val offlineFr = filterAndSortOfflineLanguagePacks(
            query = "",
            downloadedModels = setOf("ja", "de"),
            locale = java.util.Locale.FRENCH,
        )
        assertEquals(59, offlineFr.size)
        assertEquals(setOf("de", "ja"), offlineFr.take(2).map { it.code }.toSet())
        assertEquals("de", offlineFr[0].code) // "allemand" < "japonais" in French collation
        assertEquals("ja", offlineFr[1].code)
    }

    internal fun findHardcodedUiStateNoticeViolations(
        relativePath: String,
        rawSource: String,
    ): List<String> {
        val codeOnly = stripKotlinCommentsPreservingLines(rawSource)
        val stateNoticeRegex = Regex(
            """\b(?:statusMessage|statusText|errorMessage|errorText|actionStatus|bannerMessage|feedbackMessage|notecardError|contentsError|balanceError|exportStatus|uploadError|importError|saveError|loadError|onStatus|setStatus|adFeeError|startError|uuidError|searchError|captureStatus|openErrorMessage|fallbackMessage|crashOrErrorMessage|slImageUuidError|flImageUuidError|parseError|browserLaunchError|launchError|titleError|minutesError|destinationError|customAmountError|nameError|mfaError|customStartError|cautionTitle|cautionBody)\s*(?:=|\()\s*"[A-Za-z][^"\n]*"""",
        )
        val violations = mutableListOf<String>()
        var match = stateNoticeRegex.find(codeOnly)
        while (match != null) {
            val offset = match.range.first
            var lineNumber = 1
            for (i in 0 until offset) {
                if (codeOnly[i] == '\n') lineNumber++
            }
            violations += "$relativePath:$lineNumber: ${match.value.trim()}"
            match = match.next()
        }
        return violations
    }

    private val elvisStringLiteralRegex = Regex("""\?:\s*"([^"\n\\]*(?:\\.[^"\n\\]*)*)"""")
    private val technicalIdOrRouteRegex = Regex("""^[a-z0-9][a-z0-9_:/.-]*$""")
    private val hexColorLiteralRegex = Regex("""^#[0-9A-Fa-f]{3,8}$""")
    private val contextGetStringFallbackRegex = Regex(
        """\?\.(?:getString|resources\?\.getQuantityString)\s*\(|(?:context|ctx)\s*\?\.\s*let\s*\{""",
    )

    internal fun findHardcodedElvisFallbackViolations(
        relativePath: String,
        rawSource: String,
    ): List<String> {
        val codeOnly = stripKotlinCommentsPreservingLines(rawSource)
        val violations = mutableListOf<String>()
        var match = elvisStringLiteralRegex.find(codeOnly)
        while (match != null) {
            val literal = match.groupValues[1]
            val offset = match.range.first
            val prefixStart = (offset - 160).coerceAtLeast(0)
            val prefix = codeOnly.substring(prefixStart, offset)
            val isContextGetStringFallback = contextGetStringFallbackRegex.containsMatchIn(prefix)
            val isTechnicalToken = technicalIdOrRouteRegex.matches(literal.trim()) ||
                hexColorLiteralRegex.matches(literal.trim()) ||
                literal.startsWith("scene_") ||
                literal.startsWith("folder_") ||
                literal.startsWith("rule_") ||
                literal.startsWith("custom_") ||
                literal.startsWith("local:") ||
                literal.startsWith("application/") ||
                literal.startsWith("image/") ||
                literal.startsWith("text/") ||
                literal.startsWith("audio/") ||
                literal.startsWith("secondlife://") ||
                literal.startsWith("https://") ||
                literal.startsWith("http://")
            if (!isContextGetStringFallback && !isTechnicalToken && isNonExemptEnglishLiteral(literal)) {
                var lineNumber = 1
                for (i in 0 until offset) {
                    if (codeOnly[i] == '\n') lineNumber++
                }
                violations += "$relativePath:$lineNumber: ?: \"$literal\""
            }
            match = match.next()
        }
        return violations
    }

    @Test
    fun appKotlinSourcesDoNotUseManualEnglishPluralization() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val kotlinRoots = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)
        assertTrue("Manifest main Kotlin roots must not be empty", kotlinRoots.isNotEmpty())

        val violations = mutableListOf<String>()
        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, kotlinRoots)) {
            val source = readUtf8(file)
            violations += findManualEnglishPluralViolations(relative, source)
        }

        assertTrue(
            "Found manual English pluralization (`== 1` / `!= 1` string branches) across manifest src/main/kotlin roots. " +
                "Use Android <plurals> resources with UiText.PluralResource, pluralStringResource, or getQuantityString instead.\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun viewerUiDoesNotAssignHardcodedEnglishStateNotices() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())

        val stateViolations = mutableListOf<String>()
        val elvisViolations = mutableListOf<String>()
        val rawCoreResultFieldViolations = mutableListOf<String>()
        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs)) {
            if (file.name.startsWith("Mcp")) continue
            val source = readUtf8(file)
            stateViolations += findHardcodedUiStateNoticeViolations(relative, source)
            elvisViolations += findHardcodedElvisFallbackViolations(relative, source)
            rawCoreResultFieldViolations += findRawCoreResultFieldReads(relative, source)
        }

        assertTrue(
            "Found hardcoded English UI state/error/status notices across manifest viewer/ui roots. " +
                "Move user-facing notices to strings_*.xml and use stringResource / getString / UiText.\n" +
                stateViolations.joinToString("\n"),
            stateViolations.isEmpty(),
        )
        assertTrue(
            "Found hardcoded English Elvis fallback literals (`?: \"...\"`) across manifest viewer/ui roots. " +
                "Move user-facing fallbacks to strings_*.xml and use stringResource / getString / UiText.\n" +
                elvisViolations.joinToString("\n"),
            elvisViolations.isEmpty(),
        )
        assertTrue(
            "Found viewer/ui reads of raw .message/.reason on typed :core result models. " +
                "Use formatLocalized() / toUiText() from LocalizedCoreMessages.kt instead.\n" +
                rawCoreResultFieldViolations.joinToString("\n"),
            rawCoreResultFieldViolations.isEmpty(),
        )
    }

    @Test
    fun voiceAndAudioControllersRespectAppLocaleAndAvoidHardcodedEnglishFallbacks() {
        val localeDefaultRegex = Regex("""\bLocale\.getDefault\s*\(""")
        val localeUsFormatRegex = Regex("""String\.format\s*\(\s*Locale\.US\b""")
        val fallbackBlockLiteralRegex = Regex("""\.(?:ifBlank|ifEmpty)\s*\{\s*"([^"\n$]+)"\s*\}""")
        val defaultLabelConstRegex = Regex("""\bDEFAULT_[A-Z0-9_]*LABEL\b[^=\n]*=\s*"([^"\n$]+)"""")
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val scannedDirs = UiSourceRootManifest.resolveViewerVoiceDirs(repoRoot) +
            UiSourceRootManifest.resolveViewerAudioDirs(repoRoot)
        assertTrue("Manifest viewer/voice and viewer/audio roots must not be empty", scannedDirs.isNotEmpty())
        val localeViolations = mutableListOf<String>()
        val fallbackViolations = mutableListOf<String>()

        for ((relative, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, scannedDirs)) {
            val rawSource = readUtf8(file)
            val codeOnly = stripKotlinCommentsPreservingLines(rawSource)

            var localeMatch = localeDefaultRegex.find(codeOnly)
            while (localeMatch != null) {
                var lineNumber = 1
                for (i in 0 until localeMatch.range.first) {
                    if (codeOnly[i] == '\n') lineNumber++
                }
                localeViolations += "$relative:$lineNumber: Locale.getDefault()"
                localeMatch = localeMatch.next()
            }

            var localeUsMatch = localeUsFormatRegex.find(codeOnly)
            while (localeUsMatch != null) {
                var lineNumber = 1
                for (i in 0 until localeUsMatch.range.first) {
                    if (codeOnly[i] == '\n') lineNumber++
                }
                localeViolations += "$relative:$lineNumber: String.format(Locale.US, ...)"
                localeUsMatch = localeUsMatch.next()
            }

            fallbackViolations += findHardcodedElvisFallbackViolations(relative, rawSource)

            var blockMatch = fallbackBlockLiteralRegex.find(codeOnly)
            while (blockMatch != null) {
                val literal = blockMatch.groupValues[1]
                if (literal.firstOrNull()?.isUpperCase() == true && isNonExemptEnglishLiteral(literal)) {
                    var lineNumber = 1
                    for (i in 0 until blockMatch.range.first) {
                        if (codeOnly[i] == '\n') lineNumber++
                    }
                    fallbackViolations += "$relative:$lineNumber: fallback literal \"$literal\""
                }
                blockMatch = blockMatch.next()
            }

            var constMatch = defaultLabelConstRegex.find(codeOnly)
            while (constMatch != null) {
                val literal = constMatch.groupValues[1]
                if (isNonExemptEnglishLiteral(literal)) {
                    var lineNumber = 1
                    for (i in 0 until constMatch.range.first) {
                        if (codeOnly[i] == '\n') lineNumber++
                    }
                    fallbackViolations += "$relative:$lineNumber: DEFAULT_*_LABEL = \"$literal\""
                }
                constMatch = constMatch.next()
            }
        }

        assertTrue(
            "Found forbidden Locale.getDefault() or String.format(Locale.US, ...) calls in viewer/voice or viewer/audio. " +
                "Use AppLocaleController.resolveEffectiveLocale / LocaleFormatters instead.\n" +
                localeViolations.joinToString("\n"),
            localeViolations.isEmpty(),
        )
        assertTrue(
            "Found hardcoded English fallback labels in viewer/voice or viewer/audio. " +
                "Resolve user-facing labels from strings*.xml via LocalizedContextProvider.\n" +
                fallbackViolations.joinToString("\n"),
            fallbackViolations.isEmpty(),
        )
    }

    @Test
    fun multiModuleGuardrailScannersDetectViolationsInExtractedModules() {
        val tempRoot = Files.createTempDirectory("linkpoint-multimodule-guardrail-").toFile()
        try {
            File(tempRoot, "settings.gradle.kts").writeText("// synthetic root\n")
            val manifestFile = File(tempRoot, UiSourceRootManifest.MANIFEST_REL_PATH)
            manifestFile.parentFile?.mkdirs()
            manifestFile.writeText(
                """
                {
                  "schema_version": 1,
                  "ui_kotlin_source_roots": [
                    "app/src/main/kotlin/app/linkpoint/viewer/ui",
                    "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui",
                    "viewer-data/src/main/kotlin/app/linkpoint/viewer/ui",
                    "media-audio/src/main/kotlin/app/linkpoint/viewer/ui"
                  ]
                }
                """.trimIndent(),
            )
            File(tempRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui").mkdirs()
            val buildStudioUiFile = File(
                tempRoot,
                "feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/ExtractedBuildWidget.kt",
            ).apply {
                parentFile?.mkdirs()
                writeText("package app.linkpoint.viewer.ui\nval s = String.format(Locale.US, \"%.1f\", 1.5f)\n")
            }
            val viewerDataFile = File(
                tempRoot,
                "viewer-data/src/main/kotlin/app/linkpoint/viewer/data/ExtractedSorter.kt",
            ).apply {
                parentFile?.mkdirs()
                writeText("package app.linkpoint.viewer.data\nfun sort(xs: List<String>) = xs.sortedBy { it.lowercase(Locale.ROOT) }\n")
            }
            File(tempRoot, "viewer-data/src/main/kotlin/app/linkpoint/viewer/ui").mkdirs()
            File(tempRoot, "media-audio/src/main/kotlin/app/linkpoint/viewer/ui").mkdirs()
            val mediaAudioFile = File(
                tempRoot,
                "media-audio/src/main/kotlin/app/linkpoint/viewer/audio/ExtractedTimer.kt",
            ).apply {
                parentFile?.mkdirs()
                writeText("package app.linkpoint.viewer.audio\nval t = String.format(Locale.US, \"%02d:%02d\", 1, 2)\n")
            }

            val uiViolations = scanLocaleUsViolations(tempRoot, UiSourceRootManifest.resolveUiDirs(tempRoot))
            assertTrue(
                "Expected Locale.US violation in extracted feature-build-studio module (got $uiViolations)",
                uiViolations.any { it.startsWith("feature-build-studio/src/main/kotlin/app/linkpoint/viewer/ui/ExtractedBuildWidget.kt:") },
            )

            val sorterRoots = UiSourceRootManifest.resolveUiDirs(tempRoot) +
                UiSourceRootManifest.resolveViewerDataDirs(tempRoot) +
                UiSourceRootManifest.resolveViewerRoots(tempRoot)
            val sorterViolations = scanListSorterViolations(tempRoot, sorterRoots)
            assertTrue(
                "Expected lowercase(Locale.ROOT) sorter violation in extracted viewer-data module (got $sorterViolations)",
                sorterViolations.any { it.startsWith("viewer-data/src/main/kotlin/app/linkpoint/viewer/data/ExtractedSorter.kt:") },
            )

            val audioViolations = scanLocaleUsViolations(tempRoot, UiSourceRootManifest.resolveViewerAudioDirs(tempRoot))
            assertTrue(
                "Expected Locale.US violation in extracted media-audio module (got $audioViolations)",
                audioViolations.any { it.startsWith("media-audio/src/main/kotlin/app/linkpoint/viewer/audio/ExtractedTimer.kt:") },
            )
            assertTrue(buildStudioUiFile.isFile && viewerDataFile.isFile && mediaAudioFile.isFile)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun manualPluralAndStateNoticeDetectorsCatchViolations() {
        val badPluralSource = """
            fun label(count: Int): String {
                val suffix = if (count == 1) "" else "s"
                val alt = if (count != 1) "items" else "item"
                return "${'$'}count item${'$'}suffix ${'$'}alt"
            }
        """.trimIndent()
        val pluralViolations = findManualEnglishPluralViolations("BadSample.kt", badPluralSource)
        assertEquals(2, pluralViolations.size)

        val goodPluralSource = """
            // if (count == 1) "commented out"
            fun label(count: Int): UiText = UiText.PluralResource(R.plurals.world_map_resident_count, count, count)
        """.trimIndent()
        assertTrue(findManualEnglishPluralViolations("GoodSample.kt", goodPluralSource).isEmpty())

        val badStateSource = """
            fun onSave() {
                statusMessage = "Saved settings"
                onStatus("Applied region settings.")
                notecardError = "Object ID is unavailable."
                adFeeError = "Fee must be at least L${'$'}50."
                cautionTitle = "Script Debit Warning"
            }
        """.trimIndent()
        val stateViolations = findHardcodedUiStateNoticeViolations("BadUi.kt", badStateSource)
        assertEquals(5, stateViolations.size)

        val goodStateSource = """
            fun onSave(ctx: Context) {
                // statusMessage = "Commented out"
                statusMessage = ctx.getString(R.string.world_estate_status_applied_region_settings)
                onStatus(ctx.getString(R.string.world_estate_status_applied_estate_settings))
                notecardError = ""
            }
        """.trimIndent()
        assertTrue(findHardcodedUiStateNoticeViolations("GoodUi.kt", goodStateSource).isEmpty())

        val badElvisSource = """
            fun render(err: Throwable?) {
                val msg = err?.message ?: "Something went wrong."
                val label = name ?: "Unknown Resident"
            }
        """.trimIndent()
        val elvisViolations = findHardcodedElvisFallbackViolations("BadElvis.kt", badElvisSource)
        assertEquals(2, elvisViolations.size)

        val goodElvisSource = """
            fun render(context: Context?, err: Throwable?, tabs: Map<String, String>) {
                // val commented = err?.message ?: "Commented fallback"
                val localized = err?.message ?: context?.getString(R.string.common_error) ?: "Error"
                val route = tabs["chat"] ?: "local"
                val color = hex ?: "#FFFFFF"
            }
        """.trimIndent()
        assertTrue(findHardcodedElvisFallbackViolations("GoodElvis.kt", goodElvisSource).isEmpty())
    }

    private val arabicCurrencyTokenRegex = Regex("""[+-]?L\$(?:\s*(?:%\d+\$[sdfoxegac]|\d+))?""")
    private val arabicSignedPlaceholderRegex = Regex("""(?<![A-Za-z0-9_$])[+-]%\d+\$(?:[.,0-9]+)?[sdfoxegac]""")
    private val arabicSignedDigitTokenRegex = Regex("""(?<![A-Za-z0-9_$\d])[+-]\d+(?:\.\d+)?""")
    private val arabicNumAtomPattern = """(?:%\d+\$(?:[.,0-9]+)?[sdfoxegac]|\d+(?:\.\d+)?)"""
    private val arabicStrictNumAtomPattern = """(?:%\d+\$(?:[.,0-9]+)?[dfoxeg]|\d+(?:\.\d+)?)"""
    private val arabicSpacedSlashRatioRegex = Regex(
        """(?:L\$\s*)?$arabicNumAtomPattern(?:[a-zA-Z%]{1,3})?(?:\s+/\s+(?:L\$\s*)?$arabicNumAtomPattern(?:[a-zA-Z%]{1,3})?)+|\u2069\s+/\s+\u2066""",
    )
    private val arabicMultiplicationDimensionRegex = Regex(
        """$arabicNumAtomPattern(?:\s*×\s*$arabicNumAtomPattern)+""",
    )
    private val arabicNumericRangeRegex = Regex(
        """$arabicNumAtomPattern(?:%%|[%xم])?(?:\s*–\s*$arabicNumAtomPattern(?:%%|[%xم])?)+|(?<![A-Za-z0-9_])(?:$arabicNumAtomPattern(?:-$arabicNumAtomPattern)+|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?![A-Za-z0-9_])""",
    )
    private val arabicSlashCommandRegex = Regex(
        """(?<![A-Za-z0-9_/:$)\u0600-\u06FF])/(?:[A-Za-z][A-Za-z0-9_-]*|%\d+\$[sdfoxegac])""",
    )
    private val arabicCoordinateTupleRegex = Regex(
        """\(\s*$arabicNumAtomPattern(?:\s*,\s*$arabicNumAtomPattern){1,3}\s*\)|\(\s*$arabicNumAtomPattern(?:\s*،\s*$arabicNumAtomPattern){2,3}\s*\)|\(\s*$arabicStrictNumAtomPattern\s*،\s*$arabicStrictNumAtomPattern\s*\)""",
    )

    private fun isRangeEnclosedInLriPdi(text: String, range: IntRange): Boolean {
        var depth = 0
        var openAtStart = false
        for (i in text.indices) {
            when (text[i]) {
                '\u2066' -> depth++
                '\u2069' -> if (depth > 0) depth--
            }
            if (i == range.first) {
                openAtStart = depth > 0
            }
            if (i in range && depth <= 0) {
                return false
            }
        }
        return openAtStart && depth == 0
    }

    private fun hasBalancedLriPdi(text: String): Boolean {
        var depth = 0
        for (ch in text) {
            when (ch) {
                '\u2066' -> depth++

                '\u2069' -> {
                    depth--
                    if (depth < 0) return false
                }
            }
        }
        return depth == 0
    }

    private fun reorderRtlVisually(text: String): String {
        val bidi = Bidi(text, Bidi.DIRECTION_RIGHT_TO_LEFT)
        val runCount = bidi.runCount
        val levels = ByteArray(runCount)
        val runs = Array(runCount) { "" }
        val indices = Array(runCount) { it }
        for (i in 0 until runCount) {
            levels[i] = bidi.getRunLevel(i).toByte()
            runs[i] = text.substring(bidi.getRunStart(i), bidi.getRunLimit(i))
        }
        Bidi.reorderVisually(levels, 0, indices, 0, runCount)
        return buildString {
            for (idx in indices) {
                val run = runs[idx]
                if ((levels[idx].toInt() and 1) == 1) {
                    append(run.reversed())
                } else {
                    append(run)
                }
            }
        }
    }

    internal fun findArabicRtlBidiViolations(
        fileName: String,
        localizedStrings: Map<String, String>,
        localizedPlurals: Map<String, Map<String, String>>,
    ): List<String> {
        val violations = mutableListOf<String>()

        fun inspect(resourceLabel: String, text: String) {
            if ("->" in text || "→" in text) {
                violations += "values-ar/$fileName:$resourceLabel [unflipped_rtl_arrow] (\"$text\")"
            }
            if (!hasBalancedLriPdi(text)) {
                violations += "values-ar/$fileName:$resourceLabel [unbalanced_rtl_bidi_isolate] (\"$text\")"
            }
            for (match in generateSequence(arabicCurrencyTokenRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_currency:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicSignedPlaceholderRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_signed_number:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicSignedDigitTokenRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_signed_number:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicSpacedSlashRatioRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_ratio:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicMultiplicationDimensionRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_dimension:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicNumericRangeRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_range:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicSlashCommandRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_slash_command:${match.value}] (\"$text\")"
                }
            }
            for (match in generateSequence(arabicCoordinateTupleRegex.find(text)) { it.next() }) {
                if (!isRangeEnclosedInLriPdi(text, match.range)) {
                    violations += "values-ar/$fileName:$resourceLabel [unisolated_rtl_coordinate_tuple:${match.value}] (\"$text\")"
                }
            }
        }

        for ((name, text) in localizedStrings) {
            inspect("string:$name", text)
        }
        for ((name, items) in localizedPlurals) {
            for ((quantity, text) in items) {
                inspect("plurals:$name[$quantity]", text)
            }
        }
        return violations
    }

    @Test
    fun arabicRtlCatalogsFlipArrowsAndIsolateEmbeddedLtrTokens() {
        val resDir = resolveAppFile("src/main/res")
        val arDir = File(resDir, "values-ar")
        assertTrue("Expected values-ar directory at ${arDir.path}", arDir.isDirectory)

        val xmlFiles = discoverBaseStringCatalogs(File(resDir, "values"))
        val factory = DocumentBuilderFactory.newInstance()
        val violations = mutableListOf<String>()
        val allArabicStrings = linkedMapOf<String, String>()
        val allArabicPlurals = linkedMapOf<String, Map<String, String>>()

        for (fileName in xmlFiles) {
            val arFile = File(arDir, fileName)
            assertTrue("Expected Arabic catalog: ${arFile.path}", arFile.isFile)
            val doc = factory.newDocumentBuilder().parse(arFile)
            val strings = linkedMapOf<String, String>()
            val plurals = linkedMapOf<String, Map<String, String>>()
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                val name = node.getAttribute("name")
                when (node.tagName) {
                    "string" -> strings[name] = node.textContent ?: ""

                    "plurals" -> {
                        val items = node.getElementsByTagName("item")
                        val quantities = linkedMapOf<String, String>()
                        for (j in 0 until items.length) {
                            val item = items.item(j) as Element
                            quantities[item.getAttribute("quantity")] = item.textContent ?: ""
                        }
                        plurals[name] = quantities
                    }
                }
            }
            allArabicStrings.putAll(strings)
            allArabicPlurals.putAll(plurals)
            violations += findArabicRtlBidiViolations(fileName, strings, plurals)
        }

        assertTrue(
            "Found ${violations.size} Arabic RTL arrow or BiDi isolate violation(s) in values-ar:\n" +
                violations.take(25).joinToString("\n"),
            violations.isEmpty(),
        )

        // Verify java.text.Bidi in DIRECTION_RIGHT_TO_LEFT mode preserves LTR visual token order
        // on representative values-ar entries across ratios, dimensions, ranges, dates, commands, and tuples.
        val bidiChecks = listOf(
            "conflict_resolver_cap_ready_subtitle" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("conflict_resolver_cap_ready_subtitle"), 12, 38, "Hat"),
                "12 / 38",
            ),
            "contact_sheet_grid_3x2" to Pair(
                allArabicStrings.getValue("contact_sheet_grid_3x2"),
                "3×2",
            ),
            "outfits_attachment_budget_count[other]" to Pair(
                String.format(
                    Locale.ROOT,
                    allArabicPlurals.getValue("outfits_attachment_budget_count").getValue("other"),
                    12,
                    38,
                ),
                "12 / 38",
            ),
            "outfits_slot_occupied_count" to Pair(
                String.format(
                    Locale.ROOT,
                    allArabicStrings.getValue("outfits_slot_occupied_count"),
                    2,
                    5,
                ),
                "2 / 5",
            ),
            "settings_graphics_progressive_draw_distance_interval_summary" to Pair(
                allArabicStrings.getValue("settings_graphics_progressive_draw_distance_interval_summary"),
                "5–30",
            ),
            "settings_parcel_admin_landing_coords" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("settings_parcel_admin_landing_coords"), "128", "64", "25"),
                "(128, 64, 25)",
            ),
            "commerce_texture_dimensions_format" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("commerce_texture_dimensions_format"), 1024, 512, "1.5 MB"),
                "1024 × 512",
            ),
            "world_script_debug_coords" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("world_script_debug_coords"), 128, 64, 25),
                "(128, 64, 25)",
            ),
            "social_calendar_error_start_format" to Pair(
                allArabicStrings.getValue("social_calendar_error_start_format"),
                "2026-11-05 19:30",
            ),
            "world_chat_error_usage_rezplat" to Pair(
                String.format(Locale.ROOT, allArabicStrings.getValue("world_chat_error_usage_rezplat"), "/"),
                "/rezplat [0.01-64]",
            ),
        )
        for ((key, formattedAndExpected) in bidiChecks) {
            val (formatted, expectedVisualToken) = formattedAndExpected
            val visual = reorderRtlVisually(formatted)
            assertTrue(
                "Expected $key to preserve LTR token \"$expectedVisualToken\" in RTL BiDi visual order, got \"$visual\"",
                expectedVisualToken in visual,
            )
        }

        // Verify the detector catches every violation class and accepts isolated RTL strings.
        val syntheticBad = findArabicRtlBidiViolations(
            fileName = "strings_synthetic.xml",
            localizedStrings = mapOf(
                "ascii_arrow" to "ترجمة تلقائية: %1\$s -> %2\$s",
                "unicode_arrow" to "ترجمة تلقائية → %1\$s",
                "unbalanced_lri" to "\u2066+2.00 m",
                "unisolated_linden" to "الرسوم: L\$%1\$d",
                "unisolated_bare_linden" to "دفع L\$",
                "unisolated_signed_linden" to "تم بلوغ الحد اليومي (+L\$ %1\$d إضافي)",
                "unisolated_signed_placeholder" to "أعلى (+%1\$dم)",
                "unisolated_signed_digit" to "تمديد +45 ثانية",
                "unisolated_latin_signed_digit" to "+2.00 m",
                "unisolated_ratio" to "لديك الآن %1\$d / %2\$d ملحقًا",
                "unisolated_split_currency_ratio" to "إنفاق اليوم: \u2066L\$ %1\$d\u2069 / \u2066L\$ %2\$d\u2069",
                "unisolated_dimension_literal" to "عرض 3×2",
                "unisolated_dimension_placeholder" to "%1\$d × %2\$d بكسل",
                "unisolated_endash_range" to "الوقت (5–30 ثانية)",
                "unisolated_hyphen_date" to "استخدم التنسيق 2026-11-05 19:30.",
                "unisolated_hyphen_uuid" to "مثال: 00000000-0000-0000-0000-000000000000.",
                "unisolated_slash_command" to "الاستخدام: /follow <اسم المقيم>",
                "unisolated_slash_placeholder" to "أنت ← /%1\$d",
                "unisolated_coord_tuple" to "نقطة الهبوط: (%1\$s, %2\$s, %3\$s)",
                "unisolated_arabic_comma_tuple" to "الكاميرا (%1\$d، %2\$d، %3\$d)",
            ),
            localizedPlurals = mapOf(
                "unisolated_plural" to mapOf("other" to "المطلوب L\$%1\$d"),
                "unisolated_ratio_plural" to mapOf("other" to "%1\$d / %2\$d ملحق"),
            ),
        )
        assertTrue(syntheticBad.any { "[unflipped_rtl_arrow]" in it && "ascii_arrow" in it })
        assertTrue(syntheticBad.any { "[unflipped_rtl_arrow]" in it && "unicode_arrow" in it })
        assertTrue(syntheticBad.any { "[unbalanced_rtl_bidi_isolate]" in it && "unbalanced_lri" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$%1\$d]" in it && "unisolated_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$]" in it && "unisolated_bare_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:+L\$ %1\$d]" in it && "unisolated_signed_linden" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_signed_number:+%1\$d]" in it && "unisolated_signed_placeholder" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_signed_number:+45]" in it && "unisolated_signed_digit" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_signed_number:+2.00]" in it && "unisolated_latin_signed_digit" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_ratio:%1\$d / %2\$d]" in it && "unisolated_ratio" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_ratio:" in it && "unisolated_split_currency_ratio" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_dimension:3×2]" in it && "unisolated_dimension_literal" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_dimension:%1\$d × %2\$d]" in it && "unisolated_dimension_placeholder" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_range:5–30]" in it && "unisolated_endash_range" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_range:2026-11-05]" in it && "unisolated_hyphen_date" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_range:00000000-0000-0000-0000-000000000000]" in it && "unisolated_hyphen_uuid" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_slash_command:/follow]" in it && "unisolated_slash_command" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_slash_command:/%1\$d]" in it && "unisolated_slash_placeholder" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_coordinate_tuple:(%1\$s, %2\$s, %3\$s)]" in it && "unisolated_coord_tuple" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_coordinate_tuple:(%1\$d، %2\$d، %3\$d)]" in it && "unisolated_arabic_comma_tuple" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_currency:L\$%1\$d]" in it && "unisolated_plural[other]" in it })
        assertTrue(syntheticBad.any { "[unisolated_rtl_ratio:%1\$d / %2\$d]" in it && "unisolated_ratio_plural[other]" in it })

        val syntheticGood = findArabicRtlBidiViolations(
            fileName = "strings_synthetic.xml",
            localizedStrings = mapOf(
                "flipped_arrow" to "ترجمة تلقائية: %1\$s ← %2\$s",
                "isolated_linden" to "الرسوم: \u2066L\$%1\$d\u2069",
                "isolated_bare_linden" to "دفع \u2066L\$\u2069",
                "isolated_signed_linden" to "تم بلوغ الحد اليومي (\u2066+L\$ %1\$d\u2069 إضافي)",
                "isolated_signed_placeholder" to "أعلى (\u2066+%1\$d\u2069م)",
                "isolated_signed_digit" to "تمديد \u2066+45\u2069 ثانية",
                "isolated_latin_signed_digit" to "\u2066+2.00 m\u2069",
                "isolated_ratio" to "لديك الآن \u2066%1\$d / %2\$d\u2069 ملحقًا",
                "isolated_currency_ratio" to "إنفاق اليوم: \u2066L\$ %1\$d / L\$ %2\$d\u2069",
                "isolated_dimension" to "عرض \u20663×2\u2069 و\u2066%1\$d × %2\$d\u2069 بكسل",
                "isolated_range" to "الوقت (\u20665–30\u2069 ثانية)",
                "isolated_date" to "استخدم التنسيق \u20662026-11-05 19:30\u2069.",
                "isolated_uuid" to "مثال: \u206600000000-0000-0000-0000-000000000000\u2069.",
                "isolated_slash_command" to "الاستخدام: \u2066/follow\u2069 <اسم المقيم>",
                "isolated_slash_placeholder" to "أنت ← \u2066/%1\$d\u2069",
                "isolated_coord_tuple" to "نقطة الهبوط: \u2066(%1\$s, %2\$s, %3\$s)\u2069",
                "isolated_arabic_comma_tuple" to "الكاميرا \u2066(%1\$d، %2\$d، %3\$d)\u2069",
                "prose_hyphenation" to "منخفض-متوسط · Wi-Fi · Z-Up · الاسم (أ–ي)",
                "prose_parenthetical" to "بعض الأصول مفقودة (%1\$s، %2\$s)",
                "unspaced_ratio" to "إعدادات محفوظة (%1\$d/%2\$d)",
            ),
            localizedPlurals = mapOf(
                "isolated_plural" to mapOf("other" to "المطلوب \u2066L\$%1\$d\u2069"),
                "isolated_ratio_plural" to mapOf("other" to "\u2066%1\$d / %2\$d\u2069 ملحق"),
            ),
        )
        assertEquals(emptyList<String>(), syntheticGood)
    }

    @Test
    fun chatIntelligenceEnginesAvoidHardcodedEnglishAndHaveFull11LocaleCatalogCoverage() {
        val viewerChatDir = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/chat")
        val coreChatDir = File(resolveAppFile(".."), "core/src/main/kotlin/app/linkpoint/core/chat").canonicalFile
        assertTrue("viewer/chat directory must exist: ${viewerChatDir.path}", viewerChatDir.isDirectory)
        assertTrue("core/chat directory must exist: ${coreChatDir.path}", coreChatDir.isDirectory)

        val forbiddenChatUiLiterals = listOf(
            "\"Mention from ",
            "\"Location/TP from ",
            "\"TP/Location from ",
            "\"Question from ",
            "\"Resident\"",
            "\"On my way!\"",
            "\"Send TP please\"",
            "\"Be there in a min\"",
            "\"Sending TP now\"",
            "\"Just landed\"",
            "\"Hey! How's it going?\"",
            "\"Hi there!\"",
            "\"Hey! Good to see you\"",
            "\"You're welcome!\"",
            "\"Anytime!\"",
            "\"Happy to help\"",
            "\"No rush!\"",
            "\"Sounds good, see you soon\"",
            "\"Okay, take your time\"",
            "\"Ready!\"",
            "\"See you soon!\"",
            "\"Sounds good\"",
            "\"Yes, I'm here!\"",
            "\"One sec, checking\"",
            "\"Sounds good!\"",
            "\"Let me check\"",
            "\"Not right now, sorry\"",
            "\"Got it, thanks!\"",
            "\"On my way\"",
            " speakers\"",
            " unread (",
        )

        val violations = mutableListOf<String>()
        for ((prefix, dir) in listOf("viewer/chat" to viewerChatDir, "core/chat" to coreChatDir)) {
            val files = dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .toList()
            for (file in files) {
                val relative = "$prefix/${file.relativeTo(dir).path.replace('\\', '/')}"
                val source = readUtf8(file)
                violations += findManualEnglishPluralViolations(relative, source)
                if (".setLanguage(SummarizerOptions.Language.ENGLISH)" in source) {
                    violations += "$relative: hardcoded .setLanguage(SummarizerOptions.Language.ENGLISH)"
                }
                for (literal in forbiddenChatUiLiterals) {
                    if (literal in source) {
                        violations += "$relative: hardcoded English UI literal $literal"
                    }
                }
            }
        }
        assertTrue(
            "Found hardcoded English Chat Intelligence literals or locked GenAI English language:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )

        // Verify all Chat Intelligence semantic string and plural keys exist across all 11 locale catalogs.
        val expectedStrings = setOf(
            "chat_ai_catchup_line",
            "chat_ai_digest_bullet_mention",
            "chat_ai_digest_bullet_question",
            "chat_ai_digest_bullet_speaker_turn",
            "chat_ai_digest_bullet_teleport",
            "chat_ai_digest_bullet_teleport_region",
            "chat_ai_resident_fallback",
            "chat_ai_smart_reply_anytime",
            "chat_ai_smart_reply_be_there_in_a_min",
            "chat_ai_smart_reply_got_it_thanks",
            "chat_ai_smart_reply_happy_to_help",
            "chat_ai_smart_reply_hey_good_to_see_you",
            "chat_ai_smart_reply_hey_hows_it_going",
            "chat_ai_smart_reply_hi_there",
            "chat_ai_smart_reply_just_landed",
            "chat_ai_smart_reply_let_me_check",
            "chat_ai_smart_reply_no_rush",
            "chat_ai_smart_reply_not_right_now_sorry",
            "chat_ai_smart_reply_okay_take_your_time",
            "chat_ai_smart_reply_on_my_way",
            "chat_ai_smart_reply_on_my_way_excl",
            "chat_ai_smart_reply_one_sec_checking",
            "chat_ai_smart_reply_ready",
            "chat_ai_smart_reply_see_you_soon",
            "chat_ai_smart_reply_send_tp_please",
            "chat_ai_smart_reply_sending_tp_now",
            "chat_ai_smart_reply_sounds_good",
            "chat_ai_smart_reply_sounds_good_excl",
            "chat_ai_smart_reply_sounds_good_see_you_soon",
            "chat_ai_smart_reply_yes_im_here",
            "chat_ai_smart_reply_youre_welcome",
        )
        val expectedPlurals = setOf(
            "chat_ai_catchup_questions",
            "chat_ai_catchup_speakers",
            "chat_ai_catchup_unread",
            "chat_ai_digest_mentions_badge",
            "chat_ai_digest_slurls_badge",
        )
        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        for (localeDirName in allLocaleDirs) {
            val socialXml = resolveLocaleCatalogFile(resDir, localeDirName, "strings_social.xml")
            assertTrue("Missing ${socialXml.path}", socialXml.isFile)
            val doc = factory.newDocumentBuilder().parse(socialXml)
            val foundStrings = HashSet<String>()
            val foundPlurals = HashSet<String>()
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                val name = node.getAttribute("name")
                when (node.tagName) {
                    "string" -> {
                        val _ = foundStrings.add(name)
                    }

                    "plurals" -> {
                        val _ = foundPlurals.add(name)
                    }
                }
            }
            val missingStrings = expectedStrings - foundStrings
            val missingPlurals = expectedPlurals - foundPlurals
            assertTrue(
                "Missing Chat Intelligence strings in $localeDirName/strings_social.xml: $missingStrings",
                missingStrings.isEmpty(),
            )
            assertTrue(
                "Missing Chat Intelligence plurals in $localeDirName/strings_social.xml: $missingPlurals",
                missingPlurals.isEmpty(),
            )
        }
    }

    private val rawCoreResultFieldRegex = Regex(
        """\b(?:AppearanceSyncState\.(?:Uploading|Baking|Succeeded|Failed)\s*\)\??\.message""" +
            """|AvatarHealthActionResult\s*\)\??\.message""" +
            """|LinkResult\.Error\s*\)\??\.message""" +
            """|SaveOutfitResult\.Failed\s*\)\??\.reason""" +
            """|BuyObjectResult\.InvalidSale\s*\)\??\.reason""" +
            """|StudioPlanRezOutcome\.Interrupted\s*\)\??\.reason""" +
            """|StudioPlanRezOutcome\.Failed\s*\)\??\.message)\b""",
    )

    private val rawExceptionDetailFieldRegex = Regex("""\b(?:err|writeErr|e|outcome)\??\.(?:message|reason)\b""")

    private fun findRawCoreResultFieldReads(relativePath: String, source: String): List<String> {
        val hits = mutableListOf<String>()
        val matches = generateSequence(rawCoreResultFieldRegex.find(source)) { it.next() }
        for (match in matches) {
            hits += "$relativePath: ${match.value}"
        }
        val stem = relativePath.substringBeforeLast('.')
        if (stem == "EstateTerrainTab" || stem == "RezStudioPlanWizardDialog") {
            val codeOnly = stripKotlinCommentsPreservingLines(source)
            val errMatches = generateSequence(rawExceptionDetailFieldRegex.find(codeOnly)) { it.next() }
            for (match in errMatches) {
                hits += "$relativePath: raw ${match.value}"
            }
        }
        return hits
    }

    @Test
    fun typedCoreResultModelsExposeTypedReasonsAndAllLocaleKeysExist() {
        fun fieldNames(clazz: Class<*>): Set<String> = clazz.declaredFields.map { it.name }.toSet()

        // 1. AppearanceSyncState carries typed stages/outcomes/failureReason instead of raw message: String.
        assertTrue("stage" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Uploading::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Uploading::class.java))
        assertTrue("stage" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Baking::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Baking::class.java))
        assertTrue("outcome" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Succeeded::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Succeeded::class.java))
        assertTrue("failureReason" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Failed::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.model.AppearanceSyncState.Failed::class.java))

        // 2. AvatarHealthActionResult carries typed AvatarHealthOutcome instead of raw message: String.
        assertTrue("outcome" in fieldNames(app.linkpoint.core.AvatarHealthActionResult::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.AvatarHealthActionResult::class.java))

        // 3. LinkResult.Error carries typed LinkValidationError instead of raw message: String.
        assertTrue("error" in fieldNames(app.linkpoint.core.tools.LinkResult.Error::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.tools.LinkResult.Error::class.java))

        // 4. SaveOutfitResult.Failed carries typed SessionNoticeReason instead of raw reason: String.
        assertTrue("failureReason" in fieldNames(app.linkpoint.core.model.SaveOutfitResult.Failed::class.java))
        assertFalse("reason" in fieldNames(app.linkpoint.core.model.SaveOutfitResult.Failed::class.java))

        // 5. BuyObjectResult.InvalidSale carries typed InvalidObjectSaleReason instead of raw reason: String.
        assertTrue("saleReason" in fieldNames(app.linkpoint.core.model.BuyObjectResult.InvalidSale::class.java))
        assertFalse("reason" in fieldNames(app.linkpoint.core.model.BuyObjectResult.InvalidSale::class.java))

        // 6. TerrainRawXferException and StudioPlanParseException carry typed failure objects,
        // and StudioPlanRezOutcome.Interrupted/Failed carry typed reasons instead of raw Strings.
        assertTrue("failure" in fieldNames(app.linkpoint.core.net.TerrainRawXferException::class.java))
        assertTrue("failure" in fieldNames(app.linkpoint.core.scene.StudioPlanParseException::class.java))
        assertTrue("interruptionReason" in fieldNames(app.linkpoint.core.scene.StudioPlanRezOutcome.Interrupted::class.java))
        assertFalse("reason" in fieldNames(app.linkpoint.core.scene.StudioPlanRezOutcome.Interrupted::class.java))
        assertTrue("failureReason" in fieldNames(app.linkpoint.core.scene.StudioPlanRezOutcome.Failed::class.java))
        assertFalse("message" in fieldNames(app.linkpoint.core.scene.StudioPlanRezOutcome.Failed::class.java))

        // 7. All required string & plural keys for the typed result models exist in default + all 10 shipped locales.
        val requiredStrings = setOf(
            "core_appearance_upload_shape",
            "core_appearance_save_new_shape",
            "core_appearance_upload_wearable",
            "core_appearance_save_new_wearable",
            "core_appearance_bake_requesting",
            "core_appearance_bake_syncing_shape",
            "core_appearance_bake_in_progress",
            "core_appearance_success_synced_to_grid",
            "core_appearance_success_baked_on_grid",
            "core_appearance_success_synced_body_shape",
            "core_appearance_success_saved_and_synced_shape",
            "core_appearance_success_saved_new_shape_baked",
            "core_appearance_success_saved_new_shape_synced",
            "core_appearance_success_saved_body_shape",
            "core_appearance_success_saved_and_equipped_new_shape",
            "core_appearance_success_saved_wearable",
            "core_appearance_success_saved_wearable_copy_baked",
            "core_appearance_failed_not_connected",
            "core_appearance_failed_rlva_shape_restricted",
            "core_appearance_failed_worn_shape_metadata_unavailable",
            "core_appearance_failed_worn_shape_no_modify",
            "core_appearance_failed_shape_uploaded_bake_failed",
            "core_appearance_failed_wearable_uploaded_bake_failed",
            "core_appearance_failed_grid_bake_http",
            "core_appearance_failed_grid_bake_request",
            "core_appearance_failed_grid_bake_request_detail",
            "core_appearance_failed_legacy_bake",
            "core_appearance_failed_legacy_bake_detail",
            "core_appearance_failed_shape_sync",
            "core_appearance_failed_shape_sync_detail",
            "core_appearance_failed_save_shape",
            "core_appearance_failed_save_shape_detail",
            "core_appearance_failed_save_new_shape",
            "core_appearance_failed_save_new_shape_detail",
            "core_appearance_failed_save_wearable",
            "core_appearance_failed_save_wearable_detail",
            "core_appearance_failed_save_wearable_copy",
            "core_appearance_failed_save_wearable_copy_detail",
            "core_avatar_health_offline",
            "core_avatar_health_offline_local_reset",
            "core_avatar_health_no_animation_selected",
            "core_avatar_health_stopped_and_revoked",
            "core_avatar_health_stopped_single_animation",
            "core_avatar_health_stopped_single_animation_revoked",
            "core_avatar_health_requested_appearance_update",
            "core_avatar_health_full_reset_complete",
            "core_contact_link_error_empty_value",
            "core_contact_link_error_invalid_telegram",
            "core_contact_link_error_invalid_discord",
            "core_contact_link_error_invalid_web_address",
            "core_contact_link_error_unsupported_web_scheme",
            "core_contact_link_error_url_credentials_not_allowed",
            "core_buy_object_invalid_sale",
        )
        val requiredPlurals = setOf(
            "core_avatar_health_stopped_active_animations",
            "core_avatar_health_stopped_animations_clause",
            "core_avatar_health_revoked_objects_clause",
            "core_avatar_health_refreshed_attachments",
        )
        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf("values") + listOf(
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in localeDirs) {
            val xmlFile = File(File(resDir, dirName), "strings.xml")
            assertTrue("Missing catalog ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val stringKeys = mutableSetOf<String>()
            val pluralKeys = mutableSetOf<String>()
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                when (node.tagName) {
                    "string" -> stringKeys += node.getAttribute("name")
                    "plurals" -> pluralKeys += node.getAttribute("name")
                }
            }
            for (key in requiredStrings - stringKeys) {
                missing += "$dirName/strings.xml missing <string name=\"$key\">"
            }
            for (key in requiredPlurals - pluralKeys) {
                missing += "$dirName/strings.xml missing <plurals name=\"$key\">"
            }

            val requiredSettingsStrings = setOf(
                "settings_estate_admin_terrain_error_read_selected_file",
                "settings_estate_admin_terrain_error_write_selected_file",
                "settings_estate_admin_terrain_xfer_download_init_timeout",
                "settings_estate_admin_terrain_xfer_download_packet_timeout",
                "settings_estate_admin_terrain_xfer_download_size_exceeded",
                "settings_estate_admin_terrain_xfer_session_disconnected",
                "settings_estate_admin_terrain_xfer_simulator_aborted_download",
                "settings_estate_admin_terrain_xfer_simulator_aborted_upload",
                "settings_estate_admin_terrain_xfer_truncated_header_packet",
                "settings_estate_admin_terrain_xfer_upload_packet_stalled",
                "settings_estate_admin_terrain_xfer_upload_timeout",
            )
            val requiredSettingsPlurals = setOf(
                "settings_estate_admin_terrain_xfer_download_size_exceeded_bytes",
                "settings_estate_admin_terrain_xfer_invalid_file_size",
            )
            val settingsFile = resolveLocaleCatalogFile(resDir, dirName, "strings_settings.xml")
            assertTrue("Missing catalog ${settingsFile.path}", settingsFile.isFile)
            val settingsDoc = factory.newDocumentBuilder().parse(settingsFile)
            val settingsStringKeys = mutableSetOf<String>()
            val settingsPluralKeys = mutableSetOf<String>()
            val settingsChildren = settingsDoc.documentElement.childNodes
            for (i in 0 until settingsChildren.length) {
                val node = settingsChildren.item(i) as? Element ?: continue
                when (node.tagName) {
                    "string" -> settingsStringKeys += node.getAttribute("name")
                    "plurals" -> settingsPluralKeys += node.getAttribute("name")
                }
            }
            for (key in requiredSettingsStrings - settingsStringKeys) {
                missing += "$dirName/strings_settings.xml missing <string name=\"$key\">"
            }
            for (key in requiredSettingsPlurals - settingsPluralKeys) {
                missing += "$dirName/strings_settings.xml missing <plurals name=\"$key\">"
            }

            val requiredWorldStrings = setOf(
                "world_build_rez_studio_plan_error_open_file",
                "world_build_rez_studio_plan_failed_blocked_by_session",
                "world_build_rez_studio_plan_failed_object_update_timeout",
                "world_build_rez_studio_plan_failed_unexpected",
                "world_build_rez_studio_plan_interrupted_after_prim",
                "world_build_rez_studio_plan_interrupted_awaiting_object_update",
                "world_build_rez_studio_plan_interrupted_before_texture_upload",
                "world_build_rez_studio_plan_interrupted_connection_lost",
                "world_build_rez_studio_plan_parse_empty_file",
                "world_build_rez_studio_plan_parse_invalid_json",
                "world_build_rez_studio_plan_parse_invalid_local_texture_id",
                "world_build_rez_studio_plan_parse_unsupported_version",
            )
            val requiredWorldPlurals = setOf(
                "world_build_rez_studio_plan_interrupted_after_prims",
                "world_build_rez_studio_plan_interrupted_before_linking",
                "world_build_rez_studio_plan_parse_root_index_out_of_range",
            )
            val worldFile = resolveLocaleCatalogFile(resDir, dirName, "strings_world.xml")
            assertTrue("Missing catalog ${worldFile.path}", worldFile.isFile)
            val worldDoc = factory.newDocumentBuilder().parse(worldFile)
            val worldStringKeys = mutableSetOf<String>()
            val worldPluralKeys = mutableSetOf<String>()
            val worldChildren = worldDoc.documentElement.childNodes
            for (i in 0 until worldChildren.length) {
                val node = worldChildren.item(i) as? Element ?: continue
                when (node.tagName) {
                    "string" -> worldStringKeys += node.getAttribute("name")
                    "plurals" -> worldPluralKeys += node.getAttribute("name")
                }
            }
            for (key in requiredWorldStrings - worldStringKeys) {
                missing += "$dirName/strings_world.xml missing <string name=\"$key\">"
            }
            for (key in requiredWorldPlurals - worldPluralKeys) {
                missing += "$dirName/strings_world.xml missing <plurals name=\"$key\">"
            }
        }
        assertEquals("Missing localized keys for typed :core result models", emptyList<String>(), missing)
    }

    @Test
    fun centralizedSkyAndRoutineLabelMappersCoverAllKeysAndSixScreensAvoidRawLiterals() {
        val skyCases = listOf(
            "Region" to R.string.world_quick_prefs_sky_preset_region,
            "Sunrise" to R.string.world_quick_prefs_sky_preset_sunrise,
            "Midday" to R.string.world_quick_prefs_sky_preset_midday,
            "Golden Hour" to R.string.world_quick_prefs_sky_preset_golden_hour,
            "Portrait" to R.string.world_quick_prefs_sky_preset_portrait,
            "Sunset" to R.string.world_quick_prefs_sky_preset_sunset,
            "Midnight" to R.string.world_quick_prefs_sky_preset_midnight,
            "Custom" to R.string.world_quick_prefs_sky_preset_custom,
        )
        for ((key, expectedRes) in skyCases) {
            assertEquals("skyPresetLabelResOrNull($key)", expectedRes, skyPresetLabelResOrNull(key))
            assertEquals("skyPresetLabelRes($key)", expectedRes, skyPresetLabelRes(key))
            assertEquals(
                "Case-insensitive skyPresetLabelRes($key)",
                expectedRes,
                skyPresetLabelRes(key.lowercase()),
            )
        }
        assertEquals(skyCases.size, skyCases.map { it.second }.toSet().size)
        assertNull(skyPresetLabelResOrNull("unknown_sky"))
        assertEquals(R.string.world_quick_prefs_sky_preset_region, skyPresetLabelRes("unknown_sky"))

        val presenceCases = listOf(
            "online" to (PresenceStatus.ONLINE to PresenceStatus.ONLINE.presenceShortLabelRes()),
            "away" to (PresenceStatus.AWAY to PresenceStatus.AWAY.presenceShortLabelRes()),
            "busy" to (PresenceStatus.BUSY to PresenceStatus.BUSY.presenceShortLabelRes()),
        )
        for ((key, expected) in presenceCases) {
            assertEquals("routinePresenceStatusOrNull($key)", expected.first, routinePresenceStatusOrNull(key))
            assertEquals("routinePresenceLabelRes($key)", expected.second, routinePresenceLabelRes(key))
        }
        assertNull(routinePresenceStatusOrNull("unknown_presence"))

        val cameraCases = listOf(
            "behind" to CameraSnapPreset.BEHIND.labelRes(),
            "shoulder" to CameraSnapPreset.SHOULDER.labelRes(),
            "front" to CameraSnapPreset.FRONT.labelRes(),
            "left" to CameraSnapPreset.LEFT.labelRes(),
            "right" to CameraSnapPreset.RIGHT.labelRes(),
            "overhead" to CameraSnapPreset.OVERHEAD.labelRes(),
            "reset" to R.string.automation_camera_preset_reset,
        )
        for ((key, expectedRes) in cameraCases) {
            assertEquals("routineCameraPresetLabelResOrNull($key)", expectedRes, routineCameraPresetLabelResOrNull(key))
            assertEquals("routineCameraPresetLabelRes($key)", expectedRes, routineCameraPresetLabelRes(key))
        }
        assertEquals(cameraCases.size, cameraCases.map { it.second }.toSet().size)
        assertNull(routineCameraPresetLabelResOrNull("unknown_camera"))

        val weatherCases = listOf(
            "clear" to WeatherPreset.CLEAR.labelRes(),
            "light_rain" to WeatherPreset.LIGHT_RAIN.labelRes(),
            "thunderstorm" to WeatherPreset.THUNDERSTORM.labelRes(),
            "gentle_snow" to WeatherPreset.GENTLE_SNOW.labelRes(),
            "blizzard" to WeatherPreset.BLIZZARD.labelRes(),
            "misty_fog" to WeatherPreset.MISTY_FOG.labelRes(),
            "northern_lights" to WeatherPreset.NORTHERN_LIGHTS.labelRes(),
        )
        for ((key, expectedRes) in weatherCases) {
            assertEquals(
                "routineWeatherPresetLabelResOrNull($key)",
                expectedRes,
                routineWeatherPresetLabelResOrNull(key),
            )
            assertEquals("routineWeatherPresetLabelRes($key)", expectedRes, routineWeatherPresetLabelRes(key))
        }
        assertEquals(weatherCases.size, weatherCases.map { it.second }.toSet().size)
        assertNull(routineWeatherPresetLabelResOrNull("unknown_weather"))

        val graphicsCases = listOf(
            "low" to GraphicsPreset.LOW.labelRes,
            "low_mid" to GraphicsPreset.LOW_MID.labelRes,
            "mid" to GraphicsPreset.MID.labelRes,
            "medium" to GraphicsPreset.MID.labelRes,
            "mid_high" to GraphicsPreset.MID_HIGH.labelRes,
            "high" to GraphicsPreset.HIGH.labelRes,
            "high_ultra" to GraphicsPreset.HIGH_ULTRA.labelRes,
            "ultra" to GraphicsPreset.ULTRA.labelRes,
        )
        for ((key, expectedRes) in graphicsCases) {
            assertEquals(
                "routineGraphicsPresetLabelResOrNull($key)",
                expectedRes,
                routineGraphicsPresetLabelResOrNull(key),
            )
            assertEquals("routineGraphicsPresetLabelRes($key)", expectedRes, routineGraphicsPresetLabelRes(key))
        }
        assertNull(routineGraphicsPresetLabelResOrNull("unknown_graphics"))

        // Verify all new string keys exist in default + all 10 shipped locales.
        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val requiredByCatalog = mapOf(
            "strings_world.xml" to setOf(
                "automation_camera_preset_reset",
                "world_object_perm_none",
                "world_quick_prefs_sky_preset_custom",
                "world_quick_prefs_sky_preset_golden_hour",
                "world_quick_prefs_sky_preset_midday",
                "world_quick_prefs_sky_preset_midnight",
                "world_quick_prefs_sky_preset_portrait",
                "world_quick_prefs_sky_preset_region",
                "world_quick_prefs_sky_preset_sunrise",
                "world_quick_prefs_sky_preset_sunset",
            ),
            "strings_social.xml" to setOf("social_profile_action_im"),
            "strings_settings.xml" to setOf(
                "settings_appearance_preview_chip_nearby",
                "settings_appearance_preview_chip_friends",
                "settings_appearance_preview_chip_groups",
            ),
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missingKeys = mutableListOf<String>()
        for (dirName in localeDirs) {
            for ((catalogFile, requiredKeys) in requiredByCatalog) {
                val xmlFile = resolveLocaleCatalogFile(resDir, dirName, catalogFile)
                assertTrue("Missing catalog ${xmlFile.path}", xmlFile.isFile)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val found = mutableSetOf<String>()
                val children = doc.documentElement.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName == "string") {
                        found += node.getAttribute("name")
                    }
                }
                for (key in requiredKeys - found) {
                    missingKeys += "$dirName/$catalogFile missing <string name=\"$key\">"
                }
            }
        }
        assertEquals("Missing localized keys for sky/routine/secondary controls", emptyList<String>(), missingKeys)

        // Verify the six affected screens route through centralized mappers / string resources
        // and do not render raw preset literals or formatted snake_case keys.
        val uiDir = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui")
        val phototoolsSrc = readUtf8(File(uiDir, "PhototoolsDrawer.kt")) + "\n" +
            readUtf8(File(uiDir, "PhototoolsEnvironmentTab.kt"))
        assertTrue("PhototoolsDrawer should use skyPresetLabelRes", "skyPresetLabelRes(preset)" in phototoolsSrc)
        assertFalse("PhototoolsDrawer must not render raw Text(preset)", "Text(preset)" in phototoolsSrc)

        val quickPrefsSrc = readUtf8(File(uiDir, "QuickPrefsDrawer.kt"))
        assertTrue("QuickPrefsDrawer should use skyPresetLabelRes", "skyPresetLabelRes(preset)" in quickPrefsSrc)
        assertFalse("QuickPrefsDrawer must not render raw Text(preset)", "Text(preset)" in quickPrefsSrc)

        val routinesSrc = readUtf8(resolveUiFile("RoutinesAndRulesScreen.kt")) + readUtf8(resolveUiFile("RoutineBuilderUi.kt"))
        assertTrue("RoutinesAndRulesScreen should use skyPresetLabelRes", "skyPresetLabelRes(opt)" in routinesSrc)
        assertTrue(
            "RoutinesAndRulesScreen should use localizedShortLabel",
            "localizedShortLabel()" in routinesSrc,
        )
        assertTrue(
            "RoutinesAndRulesScreen should use routineCameraPresetLabelRes",
            "routineCameraPresetLabelRes(opt)" in routinesSrc,
        )
        assertTrue(
            "RoutinesAndRulesScreen should use routineWeatherPresetLabelRes",
            "routineWeatherPresetLabelRes(opt)" in routinesSrc,
        )
        assertTrue(
            "RoutinesAndRulesScreen should use routineGraphicsPresetLabelRes",
            "routineGraphicsPresetLabelRes(opt)" in routinesSrc,
        )
        assertFalse(
            "RoutinesAndRulesScreen must not format raw keys with replaceFirstChar",
            "opt.replaceFirstChar" in routinesSrc,
        )
        assertFalse(
            "RoutinesAndRulesScreen must not format snake_case keys with replace('_', ' ')",
            "opt.replace('_', ' ')" in routinesSrc,
        )

        val buildStudioSrc =
            listOf(
                "BuildStudioSheet.kt",
                "BuildStudioSections.kt",
                "BuildStudioPermissionsTab.kt",
            ).joinToString("\n") { readUtf8(resolveUiFile(it)) }
        assertTrue(
            "BuildStudioSheet should use inventory_properties_perm_modify",
            "inventory_properties_perm_modify" in buildStudioSrc,
        )
        assertTrue(
            "BuildStudioSheet should use world_object_perm_none",
            "world_object_perm_none" in buildStudioSrc,
        )
        assertFalse("BuildStudioSheet must not hardcode Modify", "add(\"Modify\")" in buildStudioSrc)
        assertFalse("BuildStudioSheet must not hardcode Copy", "add(\"Copy\")" in buildStudioSrc)
        assertFalse("BuildStudioSheet must not hardcode Transfer", "add(\"Transfer\")" in buildStudioSrc)
        assertFalse("BuildStudioSheet must not hardcode None", "listOf(\"None\")" in buildStudioSrc)

        val appearanceSrc = loadPackage("app", "app.linkpoint.viewer.ui") +
            "\n" +
            loadPackage("feature-settings", "app.linkpoint.viewer.ui")
        assertTrue(
            "AppearancePicker should use settings_appearance_preview_chip_nearby",
            "settings_appearance_preview_chip_nearby" in appearanceSrc,
        )
        assertTrue(
            "AppearancePicker should use settings_appearance_preview_chip_friends",
            "settings_appearance_preview_chip_friends" in appearanceSrc,
        )
        assertTrue(
            "AppearancePicker should use settings_appearance_preview_chip_groups",
            "settings_appearance_preview_chip_groups" in appearanceSrc,
        )

        val profileExtrasSrc = readUtf8(resolveUiFile("ProfileExtrasDialog.kt")) +
            "\n" +
            readUtf8(resolveUiFile("ProfileExtrasActionsAndPortrait.kt"))
        assertTrue(
            "ProfileExtrasActionsAndPortrait should use social_profile_action_im",
            "social_profile_action_im" in profileExtrasSrc,
        )
        assertFalse("ProfileExtrasDialog must not hardcode Text(\"IM\")", "Text(\"IM\")" in profileExtrasSrc)
    }

    @Test
    fun frutigerAeroTranslationsAvoidMistranslationsAndMapCatalogMetadataToStringResources() {
        val resDir = resolveAppFile("src/main/res")
        val factory = DocumentBuilderFactory.newInstance()

        fun parseStringMap(xmlFile: File): Map<String, String> {
            assertTrue("Missing XML catalog ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val result = linkedMapOf<String, String>()
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName == "string") {
                    result[node.getAttribute("name")] = node.textContent ?: ""
                }
            }
            return result
        }

        // 1. Guard against the three mistranslated Frutiger Aero XML strings.
        val esShell = parseStringMap(resolveLocaleCatalogFile(resDir, "values-es", "strings_shell.xml"))
        val esGridAccess = esShell["shell_login_aero_glass_grid_access"]
        assertNotNull("Missing shell_login_aero_glass_grid_access in values-es/strings_shell.xml", esGridAccess)
        assertFalse(
            "Spanish shell_login_aero_glass_grid_access must not mistranslate Grid as plancha: $esGridAccess",
            "plancha" in esGridAccess!!.lowercase(),
        )
        assertEquals("Aero Glass · Acceso al grid", esGridAccess)

        val zhSettings = parseStringMap(resolveLocaleCatalogFile(resDir, "values-zh-rCN", "strings_settings.xml"))
        val zhDaylightTagline = zhSettings["settings_settings_theme_style_tagline_daylight"]
        assertNotNull("Missing settings_settings_theme_style_tagline_daylight in values-zh-rCN/strings_settings.xml", zhDaylightTagline)
        assertFalse(
            "Simplified Chinese daylight tagline must not translate aero as 航空: $zhDaylightTagline",
            "航空" in zhDaylightTagline!!,
        )
        assertTrue(
            "Simplified Chinese daylight tagline should retain Aero as a style name: $zhDaylightTagline",
            "Aero" in zhDaylightTagline,
        )

        val arSettings = parseStringMap(resolveLocaleCatalogFile(resDir, "values-ar", "strings_settings.xml"))
        val arDaylightTagline = arSettings["settings_settings_theme_style_tagline_daylight"]
        assertNotNull("Missing settings_settings_theme_style_tagline_daylight in values-ar/strings_settings.xml", arDaylightTagline)
        assertFalse(
            "Arabic daylight tagline must not translate aero as هوائية: $arDaylightTagline",
            "هوائية" in arDaylightTagline!!,
        )
        assertTrue(
            "Arabic daylight tagline should retain Aero as a style name: $arDaylightTagline",
            "Aero" in arDaylightTagline,
        )

        // 2. Verify @StringRes lookup helpers cover 100% of canonical catalog entries while keeping custom fallbacks null.
        assertEquals(
            R.string.settings_theme_pack_frutiger_aero_name,
            LayoutPacks.FRUTIGER_AERO.localizedNameResOrNull(),
        )
        assertEquals(
            R.string.settings_theme_pack_frutiger_aero_subtitle,
            LayoutPacks.FRUTIGER_AERO.localizedSubtitleResOrNull(),
        )
        for (pack in CanonicalLayoutPacks.ALL) {
            assertNotNull("Missing localizedNameResOrNull for layout pack ${pack.key}", pack.localizedNameResOrNull())
            assertNotNull(
                "Missing localizedSubtitleResOrNull for layout pack ${pack.key}",
                pack.localizedSubtitleResOrNull(),
            )
        }
        val customPack = LayoutPacks.DEFAULT.copy(key = "custom_user_pack")
        assertNull(customPack.localizedNameResOrNull())
        assertNull(customPack.localizedSubtitleResOrNull())

        val aeroPalette = Palettes.byKey("aero")
        val aeroAuroraPalette = Palettes.byKey("aero_aurora")
        assertEquals(R.string.settings_theme_palette_aero_name, aeroPalette.localizedNameResOrNull())
        assertEquals(R.string.settings_theme_palette_aero_note, aeroPalette.localizedNoteResOrNull())
        assertEquals(R.string.settings_theme_palette_aero_aurora_name, aeroAuroraPalette.localizedNameResOrNull())
        assertEquals(R.string.settings_theme_palette_aero_aurora_note, aeroAuroraPalette.localizedNoteResOrNull())
        for (palette in CanonicalPalettes.ALL) {
            assertNotNull(
                "Missing localizedNameResOrNull for palette ${palette.key}",
                palette.localizedNameResOrNull(),
            )
            assertNotNull(
                "Missing localizedNoteResOrNull for palette ${palette.key}",
                palette.localizedNoteResOrNull(),
            )
        }
        val customPalette = PaletteDef(
            key = "custom_user_palette",
            name = "Custom Palette",
            light = aeroPalette.light,
            note = "Custom note",
            c = aeroPalette.c,
        )
        assertNull(customPalette.localizedNameResOrNull())
        assertNull(customPalette.localizedNoteResOrNull())

        val aeroCombo = LayoutPacks.FEATURED_COMBOS.firstOrNull { it.id == "frutiger_aero_glass" }
        assertNotNull("Expected frutiger_aero_glass in LayoutPacks.FEATURED_COMBOS", aeroCombo)
        assertEquals(
            R.string.settings_theme_combo_frutiger_aero_glass_label,
            aeroCombo!!.localizedLabelResOrNull(),
        )
        val artDecoCombo = LayoutPacks.FEATURED_COMBOS.firstOrNull { it.id == "art_deco_gold" }
        assertNotNull("Expected art_deco_gold in LayoutPacks.FEATURED_COMBOS", artDecoCombo)
        assertEquals(
            R.string.settings_theme_combo_art_deco_gold_label,
            artDecoCombo!!.localizedLabelResOrNull(),
        )
        assertEquals(
            R.string.settings_theme_combo_art_deco_gold_label,
            artDecoCombo.copy(labelRes = null).localizedLabelResOrNull(),
        )
        val skeuomorphCombo = LayoutPacks.FEATURED_COMBOS.firstOrNull { it.id == "skeuomorph_cassette" }
        assertNotNull("Expected skeuomorph_cassette in LayoutPacks.FEATURED_COMBOS", skeuomorphCombo)
        assertEquals(
            R.string.settings_theme_combo_skeuomorph_cassette_label,
            skeuomorphCombo!!.localizedLabelResOrNull(),
        )
        assertEquals(
            R.string.settings_theme_combo_skeuomorph_cassette_label,
            skeuomorphCombo.copy(labelRes = null).localizedLabelResOrNull(),
        )
        for (combo in LayoutPacks.FEATURED_COMBOS) {
            assertNotNull("Missing labelRes on featured combo ${combo.id}", combo.labelRes)
            assertNotNull(
                "Missing localizedLabelResOrNull for featured combo ${combo.id}",
                combo.localizedLabelResOrNull(),
            )
        }
        val customCombo = FeaturedDesignCombo(
            id = "custom_user_combo",
            label = "Custom Combo",
            layoutKey = LayoutPacks.DEFAULT.key,
            paletteKey = aeroPalette.key,
        )
        assertNull(customCombo.localizedLabelResOrNull())

        // 3. Verify resolveLayoutPackTileTypography supports localized displayName override while keeping default.
        val defaultTile = resolveLayoutPackTileTypography(
            pack = LayoutPacks.FRUTIGER_AERO,
            baseTitleStyle = TextStyle.Default,
            baseSubtitleStyle = TextStyle.Default,
        )
        assertEquals("Frutiger Aero", defaultTile.formattedTitle)
        val localizedTile = resolveLayoutPackTileTypography(
            pack = LayoutPacks.FRUTIGER_AERO,
            baseTitleStyle = TextStyle.Default,
            baseSubtitleStyle = TextStyle.Default,
            displayName = "Frutiger Aero (Localized)",
        )
        assertEquals("Frutiger Aero (Localized)", localizedTile.formattedTitle)

        // 4. Verify all 190 theme catalog keys exist and are non-blank in default + all 10 shipped locales.
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val requiredCatalogKeys = buildSet {
            for (pack in CanonicalLayoutPacks.ALL) {
                add("settings_theme_pack_${pack.key}_name")
                add("settings_theme_pack_${pack.key}_subtitle")
            }
            for (palette in CanonicalPalettes.ALL) {
                add("settings_theme_palette_${palette.key}_name")
                add("settings_theme_palette_${palette.key}_note")
            }
            for (combo in LayoutPacks.FEATURED_COMBOS) {
                val key = if (combo.id == "m3_material_you") {
                    "settings_theme_combo_material_you_label"
                } else {
                    "settings_theme_combo_${combo.id}_label"
                }
                add(key)
            }
        }
        assertEquals("Expected 190 canonical theme catalog keys", 190, requiredCatalogKeys.size)
        val missingOrBlank = mutableListOf<String>()
        val extraModuleResDirs = listOf(
            "feature-settings",
            "viewer-ui-components",
            "viewer-theme",
        ).mapNotNull { mod ->
            listOf(File("../$mod/src/main/res"), File("$mod/src/main/res")).firstOrNull { it.isDirectory }
        }
        for (dirName in localeDirs) {
            val catalog = buildMap<String, String> {
                putAll(parseStringMap(resolveLocaleCatalogFile(resDir, dirName, "strings_settings.xml")))
                for (modResDir in extraModuleResDirs) {
                    val modStrings = File(modResDir, "$dirName/strings.xml")
                    if (modStrings.exists()) {
                        putAll(parseStringMap(modStrings))
                    }
                }
            }
            for (key in requiredCatalogKeys) {
                val value = catalog[key]
                if (value.isNullOrBlank()) {
                    missingOrBlank += "$dirName/strings_settings.xml missing or blank <string name=\"$key\">"
                }
            }
        }
        assertEquals("Missing or blank theme catalog keys", emptyList<String>(), missingOrBlank)
    }

    @Test
    fun stargateShellStringsStayCompactAndWellFormedAcrossTier1Locales() {
        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val chevronTemplateRegex = Regex("""^[^\s;()]+ %1\${'$'}s ?[·・] ?%2\${'$'}s$""")
        val factory = DocumentBuilderFactory.newInstance()
        val chevronByLocale = mutableMapOf<String, String>()
        val sgcByLocale = mutableMapOf<String, String>()

        for (dirName in localeDirs) {
            val xmlFile = resolveLocaleCatalogFile(resDir, dirName, "strings_shell.xml")
            assertTrue("Missing catalog ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName != "string") continue
                when (node.getAttribute("name")) {
                    "shell_design_pack_chevron" -> chevronByLocale[dirName] = node.textContent ?: ""
                    "shell_design_pack_sgc" -> sgcByLocale[dirName] = node.textContent ?: ""
                }
            }
        }

        for (dirName in localeDirs) {
            val chevron = chevronByLocale[dirName]
            assertTrue("Missing shell_design_pack_chevron in $dirName/strings_shell.xml", !chevron.isNullOrBlank())
            val chevronText = chevron!!
            assertTrue(
                "Missing positional placeholders %1\$s and %2\$s in $dirName/strings_shell.xml shell_design_pack_chevron: \"$chevronText\"",
                "%1\$s" in chevronText && "%2\$s" in chevronText,
            )
            assertFalse(
                "Leaked locale tag or parenthetical marker in $dirName/strings_shell.xml shell_design_pack_chevron: \"$chevronText\"",
                '(' in chevronText || ')' in chevronText || "中文" in chevronText || "简体" in chevronText,
            )
            assertFalse(
                "Unexpected semicolon separator in $dirName/strings_shell.xml shell_design_pack_chevron: \"$chevronText\"",
                ';' in chevronText,
            )
            assertTrue(
                "Malformed chevron template in $dirName/strings_shell.xml shell_design_pack_chevron: \"$chevronText\"",
                chevronTemplateRegex.matches(chevronText),
            )

            val sgc = sgcByLocale[dirName]
            assertTrue("Missing shell_design_pack_sgc in $dirName/strings_shell.xml", !sgc.isNullOrBlank())
            val sgcText = sgc!!
            assertTrue(
                "Expected compact SGC rail badge (<= 4 chars) in $dirName/strings_shell.xml, got \"$sgcText\"",
                sgcText.length <= 4,
            )
            assertEquals(
                "Expected compact SGC badge in $dirName/strings_shell.xml",
                "SGC",
                sgcText,
            )
        }

        val jaChevron = chevronByLocale.getValue("values-ja")
        assertFalse("Japanese chevron must not contain シボロン typo: \"$jaChevron\"", "シボロン" in jaChevron)
        assertEquals("シェブロン %1\$s・%2\$s", jaChevron)
        assertEquals("CHEVRON %1\$s · %2\$s", chevronByLocale.getValue("values-zh-rCN"))
        assertEquals("CHEVRON %1\$s · %2\$s", chevronByLocale.getValue("values-ar"))
        Assume.assumeTrue(
            "Split values/strings_shell.xml required for isolated shell catalog parity",
            !isExplicitSlimExport(resDir),
        )
        assertTier1CatalogParity(resDir, listOf("strings_shell.xml"))
    }

    @Test
    fun commerceAndConsoleEnumLabelsAndParcelFallbacksAreLocalizedAcrossAll11Locales() {
        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val requiredByCatalog = mapOf(
            "strings_shell.xml" to setOf(
                "dest_grid_console_severity_info",
                "dest_grid_console_severity_warn",
                "dest_grid_console_severity_error",
            ),
            "strings_settings.xml" to setOf(
                "settings_estate_tools_parcel_fallback",
                "settings_parcel_admin_parcel_fallback_with_id",
            ),
            "strings_commerce.xml" to setOf(
                "commerce_payment_status_sent",
                "commerce_payment_status_confirmed",
                "commerce_payment_status_received",
                "commerce_payment_status_failed",
            ),
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missingOrInvalid = mutableListOf<String>()
        for (dirName in localeDirs) {
            for ((catalogFile, requiredKeys) in requiredByCatalog) {
                val xmlFile = resolveLocaleCatalogFile(resDir, dirName, catalogFile)
                assertTrue("Missing catalog ${xmlFile.path}", xmlFile.isFile)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val valuesByKey = mutableMapOf<String, String>()
                val children = doc.documentElement.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName == "string") {
                        valuesByKey[node.getAttribute("name")] = (node.textContent ?: "").trim()
                    }
                }
                for (key in requiredKeys) {
                    val value = valuesByKey[key]
                    if (value.isNullOrBlank()) {
                        missingOrInvalid += "$dirName/$catalogFile missing or blank <string name=\"$key\">"
                    } else if (key == "settings_parcel_admin_parcel_fallback_with_id" && "%1\$d" !in value) {
                        missingOrInvalid += "$dirName/$catalogFile:$key missing %1\$d placeholder: \"$value\""
                    }
                }
            }
        }
        assertEquals(
            "Missing or malformed severity/parcel/payment localization keys across 11 locales",
            emptyList<String>(),
            missingOrInvalid,
        )

        // Verify GridConsoleSeverity maps exhaustively to localized @StringRes resources.
        val severityResByEnum = GridConsoleSeverity.entries.associateWith { GridConsoleLogic.severityLabelRes(it) }
        assertEquals(R.string.dest_grid_console_severity_info, severityResByEnum[GridConsoleSeverity.INFO])
        assertEquals(R.string.dest_grid_console_severity_warn, severityResByEnum[GridConsoleSeverity.WARN])
        assertEquals(R.string.dest_grid_console_severity_error, severityResByEnum[GridConsoleSeverity.ERROR])

        // Verify TransactionsLogic.formatReceiptText() uses injected ReceiptLabels status text
        // and preserves valid English defaults when called without an Android Context.
        val customLabels = ReceiptLabels(
            status = "Status: %1\$s",
            statusSent = "Gesendet",
            statusConfirmed = "Bestätigt",
            statusReceived = "Empfangen",
            statusFailed = "Fehlgeschlagen",
        )
        val expectedCustom = mapOf(
            PaymentStatus.SENT to "Gesendet",
            PaymentStatus.CONFIRMED to "Bestätigt",
            PaymentStatus.RECEIVED to "Empfangen",
            PaymentStatus.FAILED to "Fehlgeschlagen",
        )
        val expectedDefault = mapOf(
            PaymentStatus.SENT to "Sent",
            PaymentStatus.CONFIRMED to "Confirmed",
            PaymentStatus.RECEIVED to "Received",
            PaymentStatus.FAILED to "Failed",
        )
        for (status in PaymentStatus.entries) {
            val notice = PaymentNotice(
                id = 100L + status.ordinal,
                direction = PaymentDirection.OUTGOING,
                targetId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
                targetName = "Alice Resident",
                isResident = true,
                amount = 50,
                status = status,
                timestampMs = 1_750_000_000_000L,
                description = "Test payment",
                balanceAfter = 950,
            )
            val localizedReceipt = TransactionsLogic.formatReceiptText(
                notice = notice,
                zoneId = ZoneOffset.UTC,
                locale = Locale.GERMANY,
                labels = customLabels,
            )
            assertTrue(
                "Expected localized status '${expectedCustom.getValue(status)}' in receipt:\n$localizedReceipt",
                "Status: ${expectedCustom.getValue(status)}" in localizedReceipt,
            )
            assertFalse(
                "Receipt must not leak raw enum name '${status.name}':\n$localizedReceipt",
                "Status: ${status.name}" in localizedReceipt,
            )

            val defaultReceipt = TransactionsLogic.formatReceiptText(
                notice = notice,
                zoneId = ZoneOffset.UTC,
                locale = Locale.US,
            )
            assertTrue(
                "Expected default English status '${expectedDefault.getValue(status)}' in receipt:\n$defaultReceipt",
                "Status: ${expectedDefault.getValue(status)}" in defaultReceipt,
            )
        }

        // Guard against raw enum .name leaks and hardcoded English "Parcel" .ifBlank fallbacks.
        val uiDir = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui")
        val destinationScreensSrc = readUtf8(resolveUiFile("DestinationScreens.kt"))
        val gridConsoleScreenSrc = readUtf8(resolveUiFile("GridConsoleScreen.kt"))
        assertFalse(
            "DestinationScreens.kt must not interpolate raw notice.status.name in receipts",
            "notice.status.name" in destinationScreensSrc,
        )
        assertFalse(
            "GridConsoleScreen.kt must not render raw [severity.name] in Grid Console rows",
            "[\${severity.name}]" in gridConsoleScreenSrc,
        )
        assertTrue(
            "DestinationScreens.kt should format receipt status via labels.statusLabel(notice.status)",
            "labels.statusLabel(notice.status)" in destinationScreensSrc,
        )
        assertTrue(
            "GridConsoleScreen.kt should resolve Grid Console row severity via GridConsoleLogic.severityLabelRes",
            "GridConsoleLogic.severityLabelRes(severity)" in gridConsoleScreenSrc,
        )

        val buyLandSrc = readUtf8(resolveUiFile("BuyLandModal.kt"))
        assertFalse(
            "BuyLandModal.kt must not hardcode English \"Parcel\" fallback",
            ".ifBlank { \"Parcel\" }" in buyLandSrc,
        )
        assertTrue(
            "BuyLandModal.kt should use R.string.settings_estate_tools_parcel_fallback",
            "settings_estate_tools_parcel_fallback" in buyLandSrc,
        )

        val parcelAdminSrc = KotlinPackageSourceLookup.readSymbolSource("app", "app.linkpoint.viewer.ui", "ParcelAdminScreenState")
        assertFalse(
            "ParcelAdminScreen.kt must not hardcode English \"Parcel #id\" fallback",
            "\"Parcel #\${liveParcel.localId}\"" in parcelAdminSrc,
        )
        assertTrue(
            "ParcelAdminScreen.kt should use R.string.settings_parcel_admin_parcel_fallback_with_id",
            "R.string.settings_parcel_admin_parcel_fallback_with_id" in parcelAdminSrc,
        )
        val splitCatalogs = listOf("strings_shell.xml", "strings_settings.xml", "strings_commerce.xml")
        Assume.assumeTrue(
            "Split strings_shell.xml/strings_settings.xml/strings_commerce.xml required for isolated catalog parity",
            !isExplicitSlimExport(resDir),
        )
        assertTier1CatalogParity(resDir, splitCatalogs)
    }

    @Test
    fun koreanWinampLoginDeckAvoidsDemoMistranslation() {
        val koShellFile = resolveLocaleCatalogFile(resolveAppFile("src/main/res"), "values-ko", "strings_shell.xml")
        assertTrue("Missing XML catalog ${koShellFile.path}", koShellFile.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(koShellFile)
        val strings = linkedMapOf<String, String>()
        val children = doc.documentElement.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            if (node.tagName == "string") {
                strings[node.getAttribute("name")] = node.textContent ?: ""
            }
        }

        val koWinampDeck = strings["shell_login_winamp_linkpoint_deck"]
        assertNotNull("Missing shell_login_winamp_linkpoint_deck in values-ko/strings_shell.xml", koWinampDeck)
        assertFalse(
            "Korean shell_login_winamp_linkpoint_deck must not mistranslate DECK as 데모 (demo): $koWinampDeck",
            "데모" in koWinampDeck!!,
        )
        assertEquals("WINAMP // LINKPOINT 데크", koWinampDeck)
    }

    @Test
    fun desktopChromeFloatersPanelsAndShortcutsUseLocalizedStringResourcesAcrossAllTier1Locales() {
        // Verify no raw English string fields remain on desktop chrome and shortcut models.
        val forbiddenFieldsByClass = mapOf(
            DesktopMenuId::class.java to setOf("label"),
            DesktopDockButtonId::class.java to setOf("label", "contentDescription"),
            DesktopMenuItemSpec::class.java to setOf("label"),
            DesktopFloaterEntry::class.java to setOf("title"),
            DesktopShortcutSheetGroup::class.java to setOf("label"),
            DesktopShortcutEntry::class.java to setOf("label", "sheetLabel"),
        )
        for ((clazz, forbidden) in forbiddenFieldsByClass) {
            val present = clazz.declaredFields.map { it.name }.toSet() intersect forbidden
            assertTrue(
                "${clazz.simpleName} must not declare raw English fields $present",
                present.isEmpty(),
            )
        }

        val rStringNameById: Map<Int, String> = allModuleRStringNameById()

        val referencedKeys = linkedMapOf<String, String>()
        fun recordDesktopRes(owner: String, resId: Int?) {
            assertNotNull("Expected non-null @StringRes for $owner", resId)
            assertTrue("Expected non-zero @StringRes for $owner", resId!! != 0)
            val keyName = rStringNameById[resId]
            assertNotNull("Unknown R.string ID $resId for $owner", keyName)
            referencedKeys[owner] = keyName!!
        }

        // 1. All 6 top-level desktop menus
        DesktopMenuId.entries.forEach { menu ->
            recordDesktopRes("DesktopMenuId.${menu.name}.labelRes", menu.labelRes)
        }

        // 2. All 12 dock buttons (compact label + accessibility contentDescription)
        DesktopDockButtonId.entries.forEach { btn ->
            recordDesktopRes("DesktopDockButtonId.${btn.name}.labelRes", btn.labelRes)
            recordDesktopRes("DesktopDockButtonId.${btn.name}.contentDescriptionRes", btn.contentDescriptionRes)
        }

        // 3. All 32 LpLayoutModel.REGISTRY panels
        assertEquals(32, LpLayoutModel.REGISTRY.size)
        LpLayoutModel.REGISTRY.forEach { panelDef ->
            recordDesktopRes("LpLayoutModel.REGISTRY.${panelDef.id}.titleRes", panelDef.titleRes)
        }

        // 4. All desktop menu items across all 6 menus (including all 20 View floaters)
        val floaters = defaultDesktopFloaters()
        assertEquals(20, floaters.size)
        floaters.forEach { floater ->
            recordDesktopRes("DesktopFloaterEntry.${floater.id}.titleRes", floater.titleRes)
        }
        DesktopMenuId.entries.forEach { menuId ->
            buildDesktopMenuItems(menuId, floaters)
                .filterNot { it.isSeparator }
                .forEach { item ->
                    recordDesktopRes("DesktopMenuItem.${menuId.name}.${item.id}.labelRes", item.labelRes)
                }
        }

        // 5. All shortcut sheet groups and shortcut catalog entries
        DesktopShortcutSheetGroup.entries.forEach { group ->
            recordDesktopRes("DesktopShortcutSheetGroup.${group.name}.labelRes", group.labelRes)
        }
        DesktopShortcutCatalog.ALL.forEachIndexed { index, entry ->
            recordDesktopRes("DesktopShortcutCatalog.ALL[$index].labelRes", entry.labelRes)
            recordDesktopRes("DesktopShortcutCatalog.ALL[$index].sheetLabelRes", entry.sheetLabelRes)
        }

        // 6. Telemetry fallback strings used by DesktopMenuTelemetryStrip
        recordDesktopRes("DesktopMenuTelemetryStrip.fps", R.string.world_lag_meter_fps_value)
        recordDesktopRes("DesktopMenuTelemetryStrip.balance", R.string.commerce_linden_placeholder)

        // Verify every referenced string key exists and is non-blank in base English + all 10 Tier-1 locales.
        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val moduleResDirs = allModuleResDirs()
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in allLocaleDirs) {
            val stringsByKey = mutableMapOf<String, String>()
            for (modResDir in moduleResDirs) {
                val localeDir = File(modResDir, dirName)
                val modXmlFiles = localeDir.listFiles { file ->
                    file.isFile && file.name.startsWith("strings") && file.name.endsWith(".xml")
                }?.sortedBy { it.name }.orEmpty()
                for (xmlFile in modXmlFiles) {
                    val doc = factory.newDocumentBuilder().parse(xmlFile)
                    val children = doc.documentElement.childNodes
                    for (i in 0 until children.length) {
                        val node = children.item(i) as? Element ?: continue
                        if (node.tagName == "string") {
                            stringsByKey[node.getAttribute("name")] = (node.textContent ?: "").trim()
                        }
                    }
                }
            }
            for ((owner, keyName) in referencedKeys) {
                val value = stringsByKey[keyName]
                if (value.isNullOrBlank()) {
                    missing += "$dirName missing or blank <string name=\"$keyName\"> (referenced by $owner)"
                }
            }
        }
        assertEquals(
            "Every desktop chrome, floater, panel, and shortcut resource must exist across all 11 locales",
            emptyList<String>(),
            missing,
        )
    }

    @Test
    fun baseStringCatalogsAvoidPluralSuffixAndCountablePluralsCandidateSuppressions() {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }

        // Matches plural suffix "(s)" attached directly to a word (e.g. "asset(s)", "face(s)"),
        // while keeping standalone unit symbols like "Ease-In (s)" exempt.
        val pluralSuffixRegex = Regex("""\b[A-Za-z]+\(s\)""")
        val countableNounRegex = Regex(
            """%\d+\$[ds]\+?\s+(?:[A-Za-z]+\s+){0,2}(?:angles?|assets?|avatars?|bytes?|contents?|demos?|faces?|folders?|frames?|groups?|items?|layers?|linksets?|notices?|overrides?|parts?|prims?|seconds?|sliders?|slots?|steps?|swatch(?:es)?|textures?|triangles?|uploads?|wearables?)\b""",
            RegexOption.IGNORE_CASE,
        )
        val unsuppressedIntegerCountPluralRegex = Regex(
            """%\d+[$]d\+?\s+(?:[A-Za-z]+\s+){0,2}(?:angles|assets|avatars|bytes|contents|demos|faces|folders|frames|groups|items|layers|linksets|notices|overrides|parts|prims|seconds|sliders|slots|steps|swatches|textures|triangles|uploads|wearables)\b""",
            RegexOption.IGNORE_CASE,
        )
        val knownMultiCountExemptions = setOf(
            "snapshot_preview_outfit_credits_selected_count",
            "world_build_rez_studio_plan_failed_missing_asset_payload",
            "world_lsl_preproc_diag_output_size_limit_exceeded",
        )

        val violations = mutableListOf<String>()
        for (resDir in allModuleResDirs()) {
            val valuesDir = File(resDir, "values")
            if (!valuesDir.isDirectory) continue
            val allXmlFiles = discoverBaseStringCatalogs(valuesDir)
            val moduleLabel = resDir.parentFile?.parentFile?.parentFile?.name ?: "app"
            for (fileName in allXmlFiles) {
                val xmlFile = File(valuesDir, fileName)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val children = doc.documentElement.childNodes
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName != "string") continue
                    val name = node.getAttribute("name")
                    val text = node.textContent ?: ""
                    if (pluralSuffixRegex.find(text) != null) {
                        violations += "$moduleLabel/$fileName/$name embeds literal plural suffix '(s)': \"$text\""
                    }
                    val ignoredChecks = node.getAttributeNS("http://schemas.android.com/tools", "ignore")
                        .split(',')
                        .map { it.trim() }
                    val ignoresPluralsCandidate = ignoredChecks.any { it == "PluralsCandidate" }
                    if (name !in knownMultiCountExemptions) {
                        if (ignoresPluralsCandidate && countableNounRegex.find(text) != null) {
                            violations += "$moduleLabel/$fileName/$name suppresses PluralsCandidate on countable noun: \"$text\""
                        } else if (!ignoresPluralsCandidate && unsuppressedIntegerCountPluralRegex.find(text) != null) {
                            violations += "$moduleLabel/$fileName/$name uses fixed-plural <string> for integer count: \"$text\""
                        }
                    }
                }
            }
        }
        assertTrue(
            "Found variable-count <string> resources that should use <plurals>:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun fiveLocalizedSurfacesAndPoserEmoteOptionsHaveFullTier1CatalogCoverage() {
        assertEquals(
            "POSER_EMOTE_OPTIONS must expose all 10 classic emote fallback options",
            10,
            POSER_EMOTE_OPTIONS.size,
        )
        assertTrue(
            "Every POSER_EMOTE_OPTIONS entry must use a valid non-zero @StringRes",
            POSER_EMOTE_OPTIONS.all { it.labelRes != 0 },
        )
        assertEquals(
            "Every POSER_EMOTE_OPTIONS entry must map to a distinct @StringRes",
            POSER_EMOTE_OPTIONS.size,
            POSER_EMOTE_OPTIONS.map { it.labelRes }.toSet().size,
        )

        val positionalBadgeHits = findWrapperAndAccessibilityHardcodedLiterals(
            """SettingsAccentBadge("Perf Overlay: ON", cs.tertiary)""",
        )
        assertTrue(
            "Positional SettingsAccentBadge hardcoded literal must be flagged, got $positionalBadgeHits",
            positionalBadgeHits["SettingsAccentBadge"].orEmpty().isNotEmpty(),
        )

        val requiredSurfaceKeys = mapOf(
            "strings_settings.xml" to listOf(
                "settings_controls_capture_slot_primary",
                "settings_controls_capture_slot_alt",
                "settings_controls_capture_action_keyboard",
                "settings_controls_capture_action_controller",
                "settings_controls_capture_keyboard_prompt",
                "settings_controls_capture_gamepad_prompt",
                "settings_developer_badge_3d_hud_on",
                "settings_developer_badge_3d_hud_off",
                "settings_developer_badge_file_log_export_on",
                "settings_developer_badge_file_log_export_off",
                "settings_developer_badge_perf_overlay_on",
                "settings_developer_badge_perf_overlay_off",
                "settings_developer_badge_keypad_hardware_on",
                "settings_developer_badge_keypad_preview_on",
                "settings_developer_badge_keypad_preview_off",
                "settings_outfits_appearance_shape_matches_heading",
                "settings_outfits_appearance_wearable_copy_name",
            ),
            "strings_social.xml" to listOf(
                "social_group_notice_meta_from",
                "social_group_notice_meta_group_and_from",
                "social_info_group_notice_fallback",
            ),
            "strings_world.xml" to listOf(
                "world_poser_publish_emote_none",
                "world_poser_publish_emote_smile",
                "world_poser_publish_emote_tooth_smile",
                "world_poser_publish_emote_laugh",
                "world_poser_publish_emote_frown",
                "world_poser_publish_emote_surprise",
                "world_poser_publish_emote_wink",
                "world_poser_publish_emote_sad",
                "world_poser_publish_emote_anger",
                "world_poser_publish_emote_kiss",
            ),
        )

        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in allLocaleDirs) {
            for ((xmlName, expectedKeys) in requiredSurfaceKeys) {
                val xmlFile = resolveLocaleCatalogFile(resDir, dirName, xmlName)
                assertTrue("Missing XML catalog ${xmlFile.path}", xmlFile.isFile)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val children = doc.documentElement.childNodes
                val present = mutableMapOf<String, String>()
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName == "string") {
                        present[node.getAttribute("name")] = (node.textContent ?: "").trim()
                    }
                }
                for (key in expectedKeys) {
                    if (present[key].isNullOrBlank()) {
                        missing += "$dirName/$xmlName missing or blank <string name=\"$key\">"
                    }
                }
            }
        }
        assertEquals(
            "All five localized surfaces and POSER_EMOTE_OPTIONS keys must exist across all 11 locales",
            emptyList<String>(),
            missing,
        )
    }

    @Test
    fun viewerUiDoesNotCallAttachmentPointsNameOfOrRenderRawBomChannelLabels() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        assertTrue("Manifest UI roots must not be empty", uiDirs.isNotEmpty())

        val attachmentNameOfRegex = Regex("""\bAttachmentPoints\s*(?:\.|::)\s*nameOf\b""")
        val rawBomChannelLabelRegex = Regex("""\b(?:diag\.spec|it\.spec|channelSpec)\s*\??\.\s*(?:label|shortLabel)\b""")
        val violations = mutableListOf<String>()

        for ((rel, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs)) {
            val content = readUtf8(file)
            content.lineSequence().forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                if (attachmentNameOfRegex.find(line) != null) {
                    violations += "$rel:${idx + 1}: direct AttachmentPoints.nameOf call ($trimmed)"
                }
                if (file.name != "LocalizedCoreEnums.kt" && rawBomChannelLabelRegex.find(line) != null) {
                    val isTechnicalSketchpadFilename =
                        file.name == "BomLayerManagerTab.kt" && trimmed.startsWith("displayName = \"bom_")
                    if (!isTechnicalSketchpadFilename) {
                        violations += "$rel:${idx + 1}: raw BomChannelSpec label/shortLabel usage ($trimmed)"
                    }
                }
            }
        }

        assertEquals(
            "viewer/ui/ across manifest modules must use LocalizedCoreEnums mappers instead of AttachmentPoints.nameOf or raw BomChannelSpec labels",
            emptyList<String>(),
            violations,
        )
    }

    @Test
    fun materialPathfindingAndRegionDebugConsoleErrorsHaveFullCatalogAndMapperCoverage() {
        val requiredCatalogKeys = mapOf(
            "strings_social.xml" to listOf(
                "material_editor_save_failed",
                "material_editor_error_unresolved_item",
                "material_editor_error_not_a_material",
                "material_editor_error_not_a_material_named",
                "material_editor_error_library_read_only",
                "material_editor_error_in_trash",
                "material_editor_error_no_modify",
                "material_editor_error_no_modify_named",
                "material_editor_error_library_folder_read_only",
                "material_editor_error_trash_folder_read_only",
                "material_editor_error_capability_unavailable",
                "material_editor_error_update_request_http",
                "material_editor_error_update_request_http_status",
                "material_editor_error_malformed_response",
                "material_editor_error_upload_denied",
                "material_editor_error_upload_denied_detail",
                "material_editor_error_upload_http",
                "material_editor_error_upload_http_status",
                "material_editor_error_save_failed_state",
                "material_editor_error_save_failed_state_detail",
                "material_editor_error_invalid_asset_id",
                "material_editor_error_create_timeout",
                "material_editor_error_create_timeout_named",
            ),
            "strings_settings.xml" to listOf(
                "settings_estate_pathfinding_error_unavailable_in_region",
                "settings_estate_pathfinding_error_permission_denied_navmesh",
                "settings_estate_pathfinding_error_permission_denied_terrain",
                "settings_estate_pathfinding_error_capability_unavailable",
                "settings_estate_pathfinding_error_invalid_linkset_use_type",
                "settings_estate_pathfinding_error_http",
                "settings_estate_pathfinding_error_agent_state_load_failed",
                "settings_estate_pathfinding_error_navmesh_status_load_failed",
                "settings_estate_pathfinding_error_refresh_failed",
                "settings_estate_pathfinding_error_rebake_failed",
                "settings_estate_pathfinding_error_linkset_update_failed",
                "settings_estate_pathfinding_error_terrain_walkability_update_failed",
                "region_debug_console_error_not_connected",
                "region_debug_console_error_permission_denied",
                "region_debug_console_error_capability_unavailable",
                "region_debug_console_error_http",
                "region_debug_console_error_request_failed",
                "region_debug_console_error_request_failed_detail",
                "region_debug_console_error_unknown",
                "region_debug_console_copy_error_line",
                "region_debug_console_copy_region_divider",
            ),
        )

        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in allLocaleDirs) {
            for ((xmlName, expectedKeys) in requiredCatalogKeys) {
                val xmlFile = resolveLocaleCatalogFile(resDir, dirName, xmlName)
                assertTrue("Missing XML catalog ${xmlFile.path}", xmlFile.isFile)
                val doc = factory.newDocumentBuilder().parse(xmlFile)
                val children = doc.documentElement.childNodes
                val present = mutableMapOf<String, String>()
                for (i in 0 until children.length) {
                    val node = children.item(i) as? Element ?: continue
                    if (node.tagName == "string") {
                        present[node.getAttribute("name")] = (node.textContent ?: "").trim()
                    }
                }
                for (key in expectedKeys) {
                    if (present[key].isNullOrBlank()) {
                        missing += "$dirName/$xmlName missing or blank <string name=\"$key\">"
                    }
                }
            }
        }
        assertEquals(
            "All material, pathfinding, and region debug console error keys must exist across all 11 locales",
            emptyList<String>(),
            missing,
        )

        assertEquals(
            "MaterialAuthoringError must declare all 16 enum entries",
            16,
            app.linkpoint.core.MaterialAuthoringError.entries.size,
        )
        val pathfindingVariants = app.linkpoint.core.model.PathfindingError::class.java.declaredClasses
            .filter { app.linkpoint.core.model.PathfindingError::class.java.isAssignableFrom(it) }
        assertEquals(
            "PathfindingError must declare all 14 sealed subtypes",
            14,
            pathfindingVariants.size,
        )
        val consoleErrorVariants = app.linkpoint.core.model.RegionDebugConsoleError::class.java.declaredClasses
            .filter { app.linkpoint.core.model.RegionDebugConsoleError::class.java.isAssignableFrom(it) }
        assertEquals(
            "RegionDebugConsoleError must declare all 6 sealed subtypes",
            6,
            consoleErrorVariants.size,
        )
    }

    @Test
    fun truncationGuardrailFlagsDroppedSentencesAndRespectsCjkLengthRatios() {
        val baseStrings = mapOf(
            "rotate_token" to "Immediately invalidates the current Bearer token. Connected MCP clients will need the new token to reconnect.",
            "ptt_hint" to "Active during spatial voice when Push-to-Talk is enabled. Headset Button works in the background; Volume Down and Volume Up work in the foreground only, and the other volume button keeps normal system volume.",
        )

        val ptViolations = findSemanticQualityViolations(
            localeDirName = "values-pt-rBR",
            fileName = "strings_settings.xml",
            localizedStrings = mapOf(
                "rotate_token" to "Os clientes conectados do MCP precisarão do novo token para se reconectar.",
                "ptt_hint" to "Ativo durante a voz espacial quando Pressionar para falar está ativado. O outro botão de volume mantém o volume normal do sistema.",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = baseStrings,
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertTrue(
            "Expected dropped sentence violation for rotate_token, got: $ptViolations",
            ptViolations.any { "string:rotate_token [truncated_translation]" in it },
        )
        assertTrue(
            "Expected short multi-sentence violation for ptt_hint, got: $ptViolations",
            ptViolations.any { "string:ptt_hint [truncated_translation]" in it },
        )

        val zhViolations = findSemanticQualityViolations(
            localeDirName = "values-zh-rCN",
            fileName = "strings_social.xml",
            localizedStrings = mapOf(
                "rotate_token" to "立即使当前 Bearer 令牌失效。已连接的 MCP 客户端需要新令牌才能重新连接。",
                "ptt_hint" to "启用按键通话时在空间语音中生效。耳机按键在后台也可用；音量减和音量加仅在前台生效，另一个音量键保持正常的系统音量控制。",
            ),
            localizedPlurals = emptyMap(),
            baseStrings = baseStrings,
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(
            "Concise complete CJK translations must pass truncation guardrails",
            emptyList<String>(),
            zhViolations,
        )
    }

    @Test
    fun repairedTier1SafetyWarningsPreserveCompleteClausesAndMeaning() {
        val resDir = resolveAppFile("src/main/res")
        val factory = DocumentBuilderFactory.newInstance()

        fun loadString(localeDirName: String, catalogName: String, key: String): String {
            val xmlFile = resolveLocaleCatalogFile(resDir, localeDirName, catalogName)
            assertTrue("Expected XML catalog: ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName == "string" && node.getAttribute("name") == key) {
                    return (node.textContent ?: "").trim()
                }
            }
            error("Missing <string name=\"$key\"> in $localeDirName/$catalogName")
        }

        // Arabic irreversibility notices must say "cannot be undone", never "unintentional" / "incorrect".
        val arGroupReturn = loadString("values-ar", "strings_settings.xml", "settings_parcel_admin_confirm_return_group_message")
        val arOthersReturn = loadString("values-ar", "strings_settings.xml", "settings_parcel_admin_confirm_return_others_message")
        val arDeleteChat = loadString("values-ar", "strings_social.xml", "social_presence_and_logs_delete_all_stored_local_chat")
        for (text in listOf(arGroupReturn, arOthersReturn, arDeleteChat)) {
            assertTrue("Expected Arabic irreversibility notice in: $text", "لا يمكن التراجع" in text)
            assertFalse("Must not contain inverted 'غير مقصود' in: $text", "غير مقصود" in text)
            assertFalse("Must not contain inverted 'غير صحيح' in: $text", "غير صحيح" in text)
        }

        // Arabic Trash deletion dialog must mention Trash (سلة المهملات).
        val arEmptyTrash = loadString("values-ar", "strings_social.xml", "social_info_permanently_delete_all_folders_and")
        assertTrue("Expected Trash reference in Arabic empty-trash dialog: $arEmptyTrash", "سلة المهملات" in arEmptyTrash)

        // Wi-Fi encryption warning in pt-rBR and es must have all 3 sentences.
        assertTrue(countSentences(loadString("values-pt-rBR", "strings_shell.xml", "shell_more_add_this_login_url_as")) >= 3)
        assertTrue(countSentences(loadString("values-es", "strings_shell.xml", "shell_more_add_this_login_url_as")) >= 3)
    }

    @Test
    fun allAppearanceSlidersTextureSlotsAndCategoriesMapToTranslatedResources() {
        val stringNameById = allModuleRStringNameById()

        // 1. All 169 VisualParams.ALL_SLIDERS
        assertEquals(169, VisualParams.ALL_SLIDERS.size)
        assertEquals(
            "PARAM_ID_HOVER must reuse appearance_wearable_shape_hover_label",
            R.string.appearance_wearable_shape_hover_label,
            visualParamLabelResOrNull(VisualParams.PARAM_ID_HOVER),
        )
        val sliderResIds = VisualParams.ALL_SLIDERS.map { spec ->
            val resId = visualParamLabelResOrNull(spec.id)
            assertNotNull("Missing visualParamLabelResOrNull for slider id=${spec.id} (${spec.label})", resId)
            assertTrue("Expected non-zero @StringRes for slider id=${spec.id}", resId!! != 0)
            assertEquals(
                "Pure-JVM visualParamLabel(null, spec) must fall back to canonical English label",
                spec.label,
                visualParamLabel(null, spec),
            )
            resId
        }
        assertEquals(
            "visualParamLabelResOrNull must map all 169 sliders to distinct string resources",
            VisualParams.ALL_SLIDERS.size,
            sliderResIds.toSet().size,
        )
        assertNull(visualParamLabelResOrNull(-999999))

        // 2. All 34 AvatarTextureSlots.WEARABLE_SLOTS
        assertEquals(34, AvatarTextureSlots.WEARABLE_SLOTS.size)
        val slotResIds = AvatarTextureSlots.WEARABLE_SLOTS.map { slot ->
            val resId = wearableTextureSlotLabelResOrNull(slot.teIndex)
            assertNotNull("Missing wearableTextureSlotLabelResOrNull for teIndex=${slot.teIndex} (${slot.label})", resId)
            assertTrue("Expected non-zero @StringRes for texture slot teIndex=${slot.teIndex}", resId!! != 0)
            resId
        }
        assertEquals(
            "wearableTextureSlotLabelResOrNull must map all 34 wearable texture slots to distinct string resources",
            AvatarTextureSlots.WEARABLE_SLOTS.size,
            slotResIds.toSet().size,
        )
        assertNull(wearableTextureSlotLabelResOrNull(-1))

        // 3. All 28 active appearance categories (9 shape + 4 physics + 15 non-physics wearable)
        // plus 2 legacy shape categories ("Arms", "Extremities") = 30 total mapped categories
        val activeCategories = (
            VisualParams.SLIDER_CATEGORIES +
                VisualParams.PHYSICS_CATEGORIES +
                VisualParams.ALL_SLIDERS.map { it.category }
            ).distinct()
        assertEquals(28, activeCategories.size)
        val allCategories = (activeCategories + listOf("Arms", "Extremities")).distinct()
        assertEquals(30, allCategories.size)
        val categoryResIds = allCategories.map { category ->
            val resId = appearanceCategoryLabelResOrNull(category)
            assertNotNull("Missing appearanceCategoryLabelResOrNull for category '$category'", resId)
            assertTrue("Expected non-zero @StringRes for category '$category'", resId!! != 0)
            assertEquals(
                "Pure-JVM appearanceCategoryLabel(null, category) must fall back to canonical English",
                category,
                appearanceCategoryLabel(null, category),
            )
            resId
        }
        assertEquals(
            "appearanceCategoryLabelResOrNull must map all 30 categories to distinct string resources",
            allCategories.size,
            categoryResIds.toSet().size,
        )
        assertNull(appearanceCategoryLabelResOrNull("Unknown Category"))

        // 4. Every mapped resource name must exist with non-blank text in base values/ and all 10 non-English locales
        val allRequiredNames = (sliderResIds + slotResIds + categoryResIds).map { resId ->
            assertNotNull("Could not resolve R.string name for id=$resId", stringNameById[resId])
            stringNameById.getValue(resId)
        }.toSet()

        val resDir = resolveAppFile("src/main/res")
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val moduleResDirs = allModuleResDirs()
        val missingOrBlank = mutableListOf<String>()
        val xmlFactory = DocumentBuilderFactory.newInstance()
        for (localeDirName in localeDirs) {
            val merged = mutableMapOf<String, String>()
            for (modResDir in moduleResDirs) {
                val dir = File(modResDir, localeDirName)
                val catalogFiles = dir.listFiles { file ->
                    file.isFile && file.name.startsWith("strings") && file.name.endsWith(".xml")
                }?.sortedBy { it.name }.orEmpty()
                for (xmlFile in catalogFiles) {
                    val doc = xmlFactory.newDocumentBuilder().parse(xmlFile)
                    val children = doc.documentElement.childNodes
                    for (i in 0 until children.length) {
                        val node = children.item(i) as? Element ?: continue
                        if (node.tagName == "string") {
                            merged[node.getAttribute("name")] = node.textContent ?: ""
                        }
                    }
                }
            }
            for (name in allRequiredNames) {
                val value = merged[name]
                if (value.isNullOrBlank()) {
                    missingOrBlank += "$localeDirName missing or blank <string name=\"$name\">"
                }
            }
        }
        assertTrue(
            "Appearance localization resources must be present and non-blank across all 11 locales:\n" +
                missingOrBlank.joinToString("\n"),
            missingOrBlank.isEmpty(),
        )
    }

    @Test
    fun combatLogEnumLabelResAndAllLocaleCatalogsAndLocaleFormattersGuardrails() {
        val mapped = CombatLogEventKind.entries.map { it.labelRes() }
        assertEquals(
            "Every CombatLogEventKind must map to a distinct non-zero @StringRes",
            CombatLogEventKind.entries.size,
            mapped.distinct().count { it != 0 },
        )

        val requiredKeys = listOf(
            "world_combat_log_detail_collision",
            "world_combat_log_detail_damage",
            "world_combat_log_detail_death",
            "world_combat_log_detail_heal",
            "world_combat_log_detail_reset",
            "world_combat_log_hp_format",
            "world_combat_log_hp_positive_format",
            "world_combat_log_source_detail_format",
        )
        val resDir = resolveAppFile("src/main/res")
        val allLocaleDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val factory = DocumentBuilderFactory.newInstance()
        val missing = mutableListOf<String>()
        for (dirName in allLocaleDirs) {
            val xmlFile = resolveLocaleCatalogFile(resDir, dirName, "strings.xml")
            assertTrue("Missing XML catalog ${xmlFile.path}", xmlFile.isFile)
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            val present = mutableMapOf<String, String>()
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                if (node.tagName == "string") {
                    present[node.getAttribute("name")] = (node.textContent ?: "").trim()
                }
            }
            for (key in requiredKeys) {
                if (present[key].isNullOrBlank()) {
                    missing += "$dirName/strings.xml missing or blank <string name=\"$key\">"
                }
            }
        }
        assertEquals(
            "All combat log detail and HP format keys must exist across all 11 locales",
            emptyList<String>(),
            missing,
        )

        // Verify LocaleFormatters-backed rate, numeric field, pass hours, and distance helpers
        assertEquals("1,5", formatCombatRate(1.5f, Locale.GERMANY))
        assertEquals("1.5", formatCombatRate(1.5f, Locale.US))
        assertEquals("1,5", formatNumericField(1.5f, Locale.GERMANY))
        assertEquals("1.5", formatNumericField(1.5f, Locale.US))
        assertTrue(validateParcelPassInput(sellPasses = true, priceText = "10", hoursText = "1,5", locale = Locale.GERMANY).isValid)
        assertEquals(1.5f, parseOptionalDistanceMeters("1,5", Locale.GERMANY)!!, 0.001f)
        assertEquals("1,5", sanitizeDistanceInput("1,5", Locale.GERMANY))
    }

    @Test
    fun allStaticNamedViewerResourceKeysResolveInAppTableAndBaseXml() {
        val resDir = resolveAppFile("src/main/res").canonicalFile
        val repoRoot = checkNotNull(resDir.parentFile?.parentFile?.parentFile?.parentFile) {
            "Expected repository root ancestor for ${resDir.path}"
        }
        assertTrue(
            "Expected repository root with settings.gradle.kts at ${repoRoot.path}",
            File(repoRoot, "settings.gradle.kts").isFile,
        )

        // Decentralization moved string catalogs out of :app into feature/viewer
        // modules, so a named key may be defined in any module's base values
        // catalog; AppViewerUiNamedResources resolves it against that module's
        // R class. Collect definitions from every module, not just :app.
        val baseXmlFiles = repoRoot
            .listFiles()
            ?.filter { it.isDirectory }
            ?.flatMap { moduleDir ->
                File(moduleDir, "src/main/res/values")
                    .listFiles { file -> file.isFile && file.name.endsWith(".xml") }
                    ?.toList()
                    .orEmpty()
            }
            ?.sortedBy { it.path }
            .orEmpty()
        assertTrue("Expected base values XML catalogs under ${repoRoot.path}", baseXmlFiles.isNotEmpty())

        val factory = DocumentBuilderFactory.newInstance()
        val baseXmlStrings = mutableSetOf<String>()
        val baseXmlPlurals = mutableSetOf<String>()
        for (xmlFile in baseXmlFiles) {
            val doc = factory.newDocumentBuilder().parse(xmlFile)
            val children = doc.documentElement.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i) as? Element ?: continue
                when (node.tagName) {
                    "string" -> baseXmlStrings += node.getAttribute("name")
                    "plurals" -> baseXmlPlurals += node.getAttribute("name")
                }
            }
        }

        val stringCallRegex = Regex(
            """\b(?:viewerStringResource|stringResByName)\s*\(\s*(?:name\s*=\s*)?"([a-z0-9_]+)"|\bgetStringByName\s*\(\s*(?:context\s*=\s*)?[^,()]+,\s*(?:name\s*=\s*)?"([a-z0-9_]+)"|\blabelResName\s*=\s*"([a-z0-9_]+)"""",
            setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL),
        )
        val pluralCallRegex = Regex(
            """\b(?:viewerPluralStringResource|pluralResByName)\s*\(\s*(?:name\s*=\s*)?"([a-z0-9_]+)"|\bgetQuantityStringByName\s*\(\s*(?:context\s*=\s*)?[^,()]+,\s*(?:name\s*=\s*)?"([a-z0-9_]+)"""",
            setOf(RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL),
        )

        val mainKotlinRoots = repoRoot
            .listFiles()
            ?.filter { it.isDirectory }
            ?.map { File(it, "src/main/kotlin") }
            ?.filter { it.isDirectory }
            ?.sortedBy { it.path }
            .orEmpty()
        assertTrue("Expected module src/main/kotlin roots under ${repoRoot.path}", mainKotlinRoots.isNotEmpty())

        val referencedStrings = linkedMapOf<String, MutableList<String>>()
        val referencedPlurals = linkedMapOf<String, MutableList<String>>()
        for (kotlinRoot in mainKotlinRoots) {
            kotlinRoot
                .walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.path }
                .forEach { ktFile ->
                    val relPath = ktFile.relativeTo(repoRoot).invariantSeparatorsPath
                    val content = readUtf8(ktFile)
                    for (match in stringCallRegex.findAll(content)) {
                        val key = match.groupValues[1]
                            .ifEmpty { match.groupValues[2] }
                            .ifEmpty { match.groupValues[3] }
                        referencedStrings.getOrPut(key) { mutableListOf() } += relPath
                    }
                    for (match in pluralCallRegex.findAll(content)) {
                        val key = match.groupValues[1].ifEmpty { match.groupValues[2] }
                        referencedPlurals.getOrPut(key) { mutableListOf() } += relPath
                    }
                }
        }

        assertTrue(
            "Expected > 1000 static named string resource keys across UI modules, found ${referencedStrings.size}",
            referencedStrings.size > 1000,
        )
        assertTrue(
            "Expected > 10 static named plural resource keys across UI modules, found ${referencedPlurals.size}",
            referencedPlurals.size > 10,
        )

        val missingStringsInTable = mutableListOf<String>()
        val missingStringsInXml = mutableListOf<String>()
        for ((key, files) in referencedStrings) {
            if (AppViewerUiNamedResources.resolveStringRes(key) == 0) {
                missingStringsInTable += "$key (referenced by ${files.distinct().joinToString(", ")})"
            }
            if (key !in baseXmlStrings) {
                missingStringsInXml += "$key (referenced by ${files.distinct().joinToString(", ")})"
            }
        }

        val missingPluralsInTable = mutableListOf<String>()
        val missingPluralsInXml = mutableListOf<String>()
        for ((key, files) in referencedPlurals) {
            if (AppViewerUiNamedResources.resolvePluralRes(key) == 0) {
                missingPluralsInTable += "$key (referenced by ${files.distinct().joinToString(", ")})"
            }
            if (key !in baseXmlPlurals) {
                missingPluralsInXml += "$key (referenced by ${files.distinct().joinToString(", ")})"
            }
        }

        assertEquals(
            "Every static named string key must be registered in AppViewerUiNamedResources",
            emptyList<String>(),
            missingStringsInTable,
        )
        assertEquals(
            "Every static named string key must exist in some module src/main/res/values/*.xml",
            emptyList<String>(),
            missingStringsInXml,
        )
        assertEquals(
            "Every static named plural key must be registered in AppViewerUiNamedResources",
            emptyList<String>(),
            missingPluralsInTable,
        )
        assertEquals(
            "Every static named plural key must exist in some module src/main/res/values/*.xml",
            emptyList<String>(),
            missingPluralsInXml,
        )

        assertEquals(0, AppViewerUiNamedResources.resolveStringRes("__nonexistent_named_string_key__"))
        assertEquals(0, AppViewerUiNamedResources.resolvePluralRes("__nonexistent_named_plural_key__"))

        val restoredStringKeys = listOf(
            "settings_developer_badge_keypad_forced_off",
            "shell_dev_keypad_mode_forced_off_subtitle",
            "shell_dev_keypad_mode_forced_off_summary",
            "shell_dev_keypad_mode_option_auto",
            "shell_dev_keypad_mode_option_force_on",
            "shell_dev_keypad_mode_option_force_off",
            "sound_ui_source_parent_muted",
            "sound_ui_source_silent_notification_tone",
            "settings_graphics_avatar_pbr_mode_summary_vulkan_below_1_2",
            "offline_outbox_encryption_unavailable",
            "offline_outbox_empty_content",
        )
        for (key in restoredStringKeys) {
            assertTrue(
                "Expected restored string key '$key' to resolve to a non-zero R.string ID",
                AppViewerUiNamedResources.resolveStringRes(key) != 0,
            )
        }
        assertTrue(
            "Expected restored plural key 'offline_outbox_queue_full' to resolve to a non-zero R.plurals ID",
            AppViewerUiNamedResources.resolvePluralRes("offline_outbox_queue_full") != 0,
        )

        // Dynamically built names the static scan cannot see: foliage species
        // labels interpolate the species ID, and Stargate sector labels feed
        // stringResByName through the enum's labelResName. Every concrete name
        // must resolve non-zero or stringResource(0) crashes at runtime.
        val dynamicStringKeys = buildList {
            for (speciesId in 0..20) add("world_build_foliage_tree_species_$speciesId")
            for (speciesId in 0..5) add("world_build_foliage_grass_species_$speciesId")
            addAll(
                listOf(
                    "shell_stargate_sector_armory",
                    "shell_stargate_sector_cartography",
                    "shell_stargate_sector_comms",
                    "shell_stargate_sector_command",
                    "shell_stargate_sector_contacts",
                    "shell_stargate_sector_gate_room",
                    "shell_stargate_sector_operations",
                ),
            )
            // Floorplan editor and local-lights names that previously resolved to 0.
            addAll(
                listOf(
                    "settings_graphics_local_attached_lights_synced",
                    "settings_graphics_local_attached_lights_title",
                    "settings_graphics_max_local_lights_auto",
                    "settings_graphics_max_local_lights_label",
                    "settings_graphics_max_local_lights_off",
                    "settings_graphics_max_local_lights_summary",
                    "settings_graphics_render_attached_lights_summary",
                    "settings_graphics_render_attached_lights_title",
                    "world_build_floorplan_auto_partition",
                    "world_build_floorplan_budget_summary",
                    "world_build_floorplan_canvas_cd",
                    "world_build_floorplan_ceiling_slab",
                    "world_build_floorplan_clear",
                    "world_build_floorplan_dimensions_summary",
                    "world_build_floorplan_editor_chip",
                    "world_build_floorplan_export_pfs",
                    "world_build_floorplan_floor_slab",
                    "world_build_floorplan_grid_badge",
                    "world_build_floorplan_insert_scene",
                    "world_build_floorplan_new_chain",
                    "world_build_floorplan_preflight_ready",
                    "world_build_floorplan_preset_room",
                    "world_build_floorplan_queue_outbox",
                    "world_build_floorplan_redo",
                    "world_build_floorplan_reset_view",
                    "world_build_floorplan_rez_plan",
                    "world_build_floorplan_rlva_blocked",
                    "world_build_floorplan_subtitle",
                    "world_build_floorplan_title",
                    "world_build_floorplan_tool_door",
                    "world_build_floorplan_tool_erase",
                    "world_build_floorplan_tool_pan",
                    "world_build_floorplan_tool_wall",
                    "world_build_floorplan_tool_window",
                    "world_build_floorplan_undo",
                    "world_build_floorplan_wall_height",
                    "world_build_floorplan_wall_thickness",
                ),
            )
        }
        for (key in dynamicStringKeys) {
            assertTrue(
                "Expected dynamic string key '$key' to resolve to a non-zero R.string ID",
                AppViewerUiNamedResources.resolveStringRes(key) != 0,
            )
            assertTrue(
                "Expected dynamic string key '$key' to exist in some module base values XML",
                key in baseXmlStrings,
            )
        }
    }

    @Test
    fun sharedGlossaryManifestAndCurlyApostropheGuardrailsRejectRegressionsAndExemptMarketplaceStock() {
        assertTrue("Expected shared glossary_rules.json to load rules", glossaryRules.isNotEmpty())

        data class BadGlossaryCase(
            val key: String,
            val locale: String,
            val baseText: String,
            val badText: String,
            val expectedCategory: String,
        )

        val badCases = listOf(
            BadGlossaryCase(
                key = "inventory_search_placeholder",
                locale = "values-ja",
                baseText = "Search all inventory…",
                badText = "すべての在庫を検索…",
                expectedCategory = "glossary_inventory_stock_mistranslation",
            ),
            BadGlossaryCase(
                key = "inventory_search_placeholder",
                locale = "values-ko",
                baseText = "Search all inventory…",
                badText = "모든 재고를 검색…",
                expectedCategory = "glossary_inventory_stock_mistranslation",
            ),
            BadGlossaryCase(
                key = "settings_estate_pathfinding_rebake_confirm_title",
                locale = "values-ko",
                baseText = "Rebake Region Navmesh",
                badText = "리전 내비메시 다시 굽기",
                expectedCategory = "glossary_bake_culinary_mistranslation",
            ),
            BadGlossaryCase(
                key = "commerce_upload_quoted_fee_remaining",
                locale = "values-ko",
                baseText = "Quoted Fee: %1\$s",
                badText = "인용된 요금: %1\$s",
                expectedCategory = "glossary_quote_citation_mistranslation",
            ),
            BadGlossaryCase(
                key = "shell_notification_center_from",
                locale = "values-ko",
                baseText = "From: %1\$s",
                badText = "부터: %1\$s",
                expectedCategory = "glossary_ko_from_prefix_mistranslation",
            ),
            BadGlossaryCase(
                key = "shell_update_up_to_date",
                locale = "values-zh-rCN",
                baseText = "You\\'re on the latest version — v%1\$s",
                badText = "最新版本是V%1\$s,请检查url=值 (帮助).",
                expectedCategory = "glossary_zh_nmt_hallucination",
            ),
            BadGlossaryCase(
                key = "shell_more_controller_l_stick_move_r",
                locale = "values-ar",
                baseText = "Controller: L-Stick Move",
                badText = "المراقب المالي: عصا اليسار للحركة",
                expectedCategory = "glossary_ar_domain_mistranslation",
            ),
            BadGlossaryCase(
                key = "settings_estate_tools_broadcast_region_notice_message",
                locale = "values-ar",
                baseText = "Broadcast Region Notice Message",
                badText = "جهاز إرسال",
                expectedCategory = "glossary_ar_domain_mistranslation",
            ),
        )
        for (case in badCases) {
            val violations = findSemanticQualityViolations(
                localeDirName = case.locale,
                fileName = "strings.xml",
                localizedStrings = mapOf(case.key to case.badText),
                localizedPlurals = emptyMap(),
                baseStrings = mapOf(case.key to case.baseText),
                basePlurals = emptyMap(),
                allowlist = emptyMap(),
            )
            assertTrue(
                "Expected [${case.expectedCategory}] for ${case.locale}/${case.key}, got: $violations",
                violations.any { "[${case.expectedCategory}]" in it },
            )
        }

        // Legitimate Marketplace stock keys remain exempt in both values-ja and values-ko.
        val jaMarketplaceViolations = findSemanticQualityViolations(
            localeDirName = "values-ja",
            fileName = "strings.xml",
            localizedStrings = mapOf("inventory_marketplace_sort_stock" to "在庫"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("inventory_marketplace_sort_stock" to "Inventory stock"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), jaMarketplaceViolations)

        val koMarketplaceViolations = findSemanticQualityViolations(
            localeDirName = "values-ko",
            fileName = "strings.xml",
            localizedStrings = mapOf("inventory_marketplace_action_sync_stock" to "재고 동기화"),
            localizedPlurals = emptyMap(),
            baseStrings = mapOf("inventory_marketplace_action_sync_stock" to "Sync inventory stock"),
            basePlurals = emptyMap(),
            allowlist = emptyMap(),
        )
        assertEquals(emptyList<String>(), koMarketplaceViolations)

        // Backslash-escaped curly apostrophes (\’, U+2019) are rejected in strings and plurals;
        // unescaped ’ and even-backslash \\’ remain valid.
        val rawCurlyXml = """
            <resources>
                <string name="fr_bad">Connectez-vous d\’abord.</string>
                <string name="fr_ok">Connectez-vous d’abord.</string>
                <string name="ok_even_bs">Path \\’ok</string>
                <plurals name="plural_curly">
                    <item quantity="one">l\’objet</item>
                    <item quantity="other">les objets d’art</item>
                </plurals>
            </resources>
        """.trimIndent()
        val curlyViolations = findRawXmlEntityViolations("values-fr", "strings_shell.xml", rawCurlyXml)
        assertEquals(2, curlyViolations.size)
        assertTrue(curlyViolations.all { "[escaped_curly_apostrophe]" in it })
        assertTrue(curlyViolations.any { "string:fr_bad" in it })
        assertTrue(curlyViolations.any { "plurals:plural_curly[one]" in it })
    }

    internal fun findProtocolJargonViolations(
        text: String,
        key: String,
        location: String,
    ): List<String> {
        if (key in protocolJargonKeyAllowlist) return emptyList()
        val matches = protocolJargonDenylistRegex.findAll(text).map { it.value }.distinct().sorted().toList()
        if (matches.isEmpty()) return emptyList()
        return listOf("[protocol_jargon] $location: exposes raw protocol/capability jargon (${matches.joinToString(", ")})")
    }

    @Test
    fun nonDiagnosticStringsDoNotExposeProtocolJargon() {
        // Synthetic violations must be caught while allowlisted diagnostic keys remain exempt.
        val syntheticCapViolation = findProtocolJargonViolations(
            text = "Uploads via SendUserReportWithScreenshot.",
            key = "synthetic_abuse_hint",
            location = "values/strings_shell.xml:string:synthetic_abuse_hint",
        )
        assertTrue("Expected violation for SendUserReportWithScreenshot", syntheticCapViolation.isNotEmpty())
        val syntheticPbrViolation = findProtocolJargonViolations(
            text = "PBR unavailable (ModifyMaterialParams missing).",
            key = "synthetic_pbr_hint",
            location = "values/strings.xml:string:synthetic_pbr_hint",
        )
        assertTrue("Expected violation for ModifyMaterialParams", syntheticPbrViolation.isNotEmpty())
        val syntheticPlainLanguageViolations = listOf(
            "Updated via EstateChangeInfo capability",
            "Push via ExtEnvironment",
            "AISv3 thumbnail sync unavailable",
            "Encrypted in Android Keystore with MFA hashes",
            "Archive missing LLSD manifest or linden_genepool XML",
            "Region session expired — capabilities endpoint returned HTTP 404/410",
            "Captures ANR exits and coroutine failures",
        )
        for (sample in syntheticPlainLanguageViolations) {
            assertTrue(
                "Expected jargon lint violation for: $sample",
                findProtocolJargonViolations(
                    text = sample,
                    key = "synthetic_user_facing_copy",
                    location = "values/strings.xml:string:synthetic_user_facing_copy",
                ).isNotEmpty(),
            )
        }
        assertEquals(
            emptyList<String>(),
            findProtocolJargonViolations(
                text = "UDP inbound",
                key = "diagnostics_udp_inbound_label",
                location = "values/strings.xml:string:diagnostics_udp_inbound_label",
            ),
        )
        assertEquals(
            emptyList<String>(),
            findProtocolJargonViolations(
                text = "Enabled — records fatal crashes, native exits/ANRs, coroutine failures, and shader compile errors.",
                key = "shell_dev_auto_capture_enabled_summary",
                location = "values/strings.xml:string:shell_dev_auto_capture_enabled_summary",
            ),
        )

        val resDirs = allModuleResDirs().map { resDir ->
            val moduleName = resDir.parentFile?.parentFile?.parentFile?.name ?: resDir.name
            moduleName to resDir
        }
        val localeDirs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val violations = mutableListOf<String>()
        for ((moduleName, resDir) in resDirs) {
            if (!resDir.isDirectory) continue
            val xmlFiles = discoverBaseStringCatalogs(File(resDir, "values"))
            for (localeDirName in localeDirs) {
                val localeDir = File(resDir, localeDirName)
                if (!localeDir.isDirectory) continue
                for (fileName in xmlFiles) {
                    val xmlFile = File(localeDir, fileName)
                    if (!xmlFile.isFile) continue
                    val parsed = parseStringsXmlEntries(xmlFile)
                    for ((key, text) in parsed.strings) {
                        violations += findProtocolJargonViolations(
                            text = text,
                            key = key,
                            location = "$moduleName/$localeDirName/$fileName:string:$key",
                        )
                    }
                    for ((key, quantities) in parsed.plurals) {
                        for ((qty, itemText) in quantities) {
                            violations += findProtocolJargonViolations(
                                text = itemText,
                                key = key,
                                location = "$moduleName/$localeDirName/$fileName:plurals:$key[$qty]",
                            )
                        }
                    }
                }
            }
        }
        assertEquals(
            "Unallowlisted protocol jargon found in user-facing string resources:\n${violations.joinToString("\n")}",
            emptyList<String>(),
            violations,
        )
    }

    @Test
    fun featureAndUiComponentModulesComplyWithSharedGlossaryAndNonLatinEnglishLeakGuardrails() {
        assertEquals(listOf("Active"), findNonLatinEnglishUiLeakTokens("Active 역할 제목"))
        assertEquals(listOf("Download", "Physics", "Server"), findNonLatinEnglishUiLeakTokens("التأثير الأرضي: %1\$s ; Download %2\$s ; Physics %3\$s ; Server %4\$s"))
        assertEquals(
            emptyList<String>(),
            findNonLatinEnglishUiLeakTokens("Linkpoint Wi-Fi Lovense RLVa TAA MSAA 3D GPU HTTP HTTPS URL Second Life Marketplace"),
        )

        val featureModules = listOf(
            "feature-social",
            "feature-build-studio",
            "feature-world-tools",
            "feature-settings",
            "feature-inventory",
            "viewer-ui-components",
        )
        val tier1Locales = listOf(
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        val violations = mutableListOf<String>()
        for (moduleName in featureModules) {
            val resDir = resolveModuleResDir(moduleName)
            if (!resDir.isDirectory) continue
            val valuesDir = File(resDir, "values")
            val xmlFiles = discoverBaseStringCatalogs(valuesDir)
            for (fileName in xmlFiles) {
                val baseParsed = parseStringsXmlEntries(File(valuesDir, fileName))
                for (localeDirName in tier1Locales) {
                    val xmlFile = File(File(resDir, localeDirName), fileName)
                    if (!xmlFile.isFile) continue
                    val locParsed = parseStringsXmlEntries(xmlFile)
                    for ((key, text) in locParsed.strings) {
                        val baseText = baseParsed.strings[key] ?: continue
                        val glossaryMatchText = if (localeDirName == "values-ar") {
                            arabicDiacriticsRegex.replace(text, "")
                        } else {
                            text
                        }
                        for (rule in glossaryRules) {
                            if (rule.localeDirName != "*" && rule.localeDirName != localeDirName) continue
                            if (rule.keyExcludePattern?.find(key) != null) continue
                            if (rule.basePattern.find(baseText) == null) continue
                            if (rule.baseExcludePattern?.find(baseText) != null) continue
                            if (rule.bannedPattern.find(glossaryMatchText) != null) {
                                violations += "$moduleName/$localeDirName/$fileName:string:$key [${rule.category}] (\"$text\")"
                            }
                        }
                        if (localeDirName in targetScriptRegexByLocale) {
                            val leakedTokens = findNonLatinEnglishUiLeakTokens(text)
                            if (leakedTokens.isNotEmpty()) {
                                violations += "$moduleName/$localeDirName/$fileName:string:$key [non_latin_english_ui_leak] (${leakedTokens.joinToString(", ")}) (\"$text\")"
                            }
                        }
                    }
                    for ((key, quantities) in locParsed.plurals) {
                        val baseOther = baseParsed.plurals[key]?.get("other") ?: continue
                        for ((qty, itemText) in quantities) {
                            val glossaryMatchText = if (localeDirName == "values-ar") {
                                arabicDiacriticsRegex.replace(itemText, "")
                            } else {
                                itemText
                            }
                            for (rule in glossaryRules) {
                                if (rule.localeDirName != "*" && rule.localeDirName != localeDirName) continue
                                if (rule.keyExcludePattern?.find(key) != null) continue
                                if (rule.basePattern.find(baseOther) == null) continue
                                if (rule.baseExcludePattern?.find(baseOther) != null) continue
                                if (rule.bannedPattern.find(glossaryMatchText) != null) {
                                    violations += "$moduleName/$localeDirName/$fileName:plurals:$key[$qty] [${rule.category}] (\"$itemText\")"
                                }
                            }
                            if (localeDirName in targetScriptRegexByLocale) {
                                val leakedTokens = findNonLatinEnglishUiLeakTokens(itemText)
                                if (leakedTokens.isNotEmpty()) {
                                    violations += "$moduleName/$localeDirName/$fileName:plurals:$key[$qty] [non_latin_english_ui_leak] (${leakedTokens.joinToString(", ")}) (\"$itemText\")"
                                }
                            }
                        }
                    }
                }
            }
        }
        assertEquals(
            "Glossary or non-Latin English UI leak violations in feature/UI-component catalogs:\n${violations.joinToString("\n")}",
            emptyList<String>(),
            violations,
        )
    }

    private fun resolveModuleResDir(moduleName: String): File {
        val candidates = listOf(
            File("../$moduleName/src/main/res"),
            File("$moduleName/src/main/res"),
        )
        return candidates.firstOrNull { it.isDirectory } ?: candidates.first()
    }

    private data class ParsedXmlStrings(
        val strings: Map<String, String>,
        val plurals: Map<String, Map<String, String>>,
    )

    private fun parseStringsXmlEntries(xmlFile: File): ParsedXmlStrings {
        val factory = DocumentBuilderFactory.newInstance()
        val doc = factory.newDocumentBuilder().parse(xmlFile)
        val root = doc.documentElement
        val strings = linkedMapOf<String, String>()
        val plurals = linkedMapOf<String, Map<String, String>>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType != org.w3c.dom.Node.ELEMENT_NODE) continue
            val el = node as Element
            val name = el.getAttribute("name")
            if (name.isBlank() || el.getAttribute("translatable") == "false") continue
            when (el.tagName) {
                "string" -> strings[name] = el.textContent

                "plurals" -> {
                    val items = linkedMapOf<String, String>()
                    val itemNodes = el.getElementsByTagName("item")
                    for (j in 0 until itemNodes.length) {
                        val itemEl = itemNodes.item(j) as Element
                        val qty = itemEl.getAttribute("quantity")
                        if (qty.isNotBlank()) items[qty] = itemEl.textContent
                    }
                    plurals[name] = items
                }
            }
        }
        return ParsedXmlStrings(strings = strings, plurals = plurals)
    }
}
