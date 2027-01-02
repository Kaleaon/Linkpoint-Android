package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.R
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import java.io.File
import java.util.Locale

abstract class UiLocalizationCoverageTestSupport {

    protected fun loadPackage(moduleDir: String, packageName: String): String = loadPackageSource(moduleDir, packageName)

    protected fun resolveAppFile(relativePath: String): File {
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

    protected fun resolveUiFile(fileName: String): File = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/$fileName")

    protected fun allModuleResDirs(): List<File> = listOf(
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

    protected fun allModuleRStringNameById(): Map<Int, String> {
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

    protected fun resolveViewerHostFile(relativePath: String): File {
        val candidates = listOf(
            File("../viewer-host/$relativePath"),
            File("viewer-host/$relativePath"),
        )
        return candidates.firstOrNull { it.exists() } ?: File("viewer-host/$relativePath")
    }

    protected val exemptExactTokens = setOf(
        "L$", "L$%s", "FPS", "HUD", "GLES", "PBR", "UUID", "SLURL", "MCP", "AO", "RLVa",
        "EEP", "BOM", "LSL", "LOD", "VRAM", "RGB", "XYZ", "X", "Y", "Z", "W",
        "2D", "3D", "360°", "UI", "IM", "ID", "IP", "URL", "HTTP", "HTTPS",
        "UDP", "TCP", "DNS", "API", "JSON", "GLSL", "GLB", "DAE", "PNG", "JPEG",
        "J2K", "WAV", "OGG", "BVH", "ANIM", "COLLADA", "glTF", "MFA", "TOTP",
        "1x", "2x", "4x", "MS", "KB", "MB", "GB", "Hz", "dB", "m", "km", "s",
        "A", "B", "C", "D", "L1", "L2", "R1", "R2", "LB", "RB", "LT", "RT",
        "D-Pad", "L3", "R3", "Start", "Select",
    )

    protected val exemptUnits = setOf(
        "m", "s", "ms", "px", "dp", "KB", "MB", "GB", "FPS", "Hz", "dB", "kbps", "x", "X", "Y", "Z", "L",
    )

    protected fun extractLiteralOnlyText(rawKotlinString: String): Pair<String, Boolean> {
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

    protected val localizedCallRegex = Regex(
        """\b(?:stringResource|pluralStringResource|viewerStringResource|viewerPluralStringResource)\s*\(""",
    )

    protected val viewerResourceBridgeCallRegex = Regex(
        """\b(?:viewerStringResource|viewerPluralStringResource|ViewerResourceBridge\.(?:getStringByName|getQuantityStringByName|stringResByName|pluralResByName))\s*\(""",
    )

    protected val namedArgRegex = Regex("""^([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)

    protected val directStringLiteralRegex = Regex("""^"((?:[^"\\]|\\.)*)"$""", RegexOption.DOT_MATCHES_ALL)

    /**
     * Strips resource-name and English fallback arguments from cross-module
     * `viewerStringResource` / `viewerPluralStringResource` / `ViewerResourceBridge.get*ByName`
     * calls while preserving any trailing format arguments so genuine hardcoded English arguments
     * are still caught.
     */
    protected fun stripViewerResourceBridgeMetadata(expr: String): String {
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

    protected fun findMatchingParen(src: String, openParenIndex: Int): Int {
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

    protected fun extractStringLiterals(rawExpr: String): List<String> {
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

    protected fun extractTextArgExpression(argList: String): String? {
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

    protected fun findNonExemptTextLiterals(src: String): List<String> {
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

    protected fun findNonExemptConditionalTextLiterals(src: String): List<String> {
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

    protected val buildStringCallRegex = Regex("""\bbuildString(?:\s*\([^)]*\))?\s*\{""")

    protected val chipLabelRefRegex = Regex("""\bchip\.label\b""")

    protected val contextArgExprRegex = Regex("""^(?:context|ctx|LocalContext\.current|.*Context.*)$""")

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

    protected val simpleIdentifierRegex = Regex("""^[a-z_][A-Za-z0-9_]*$""")

    protected val funHeaderRegex = Regex("""\bfun\s+[A-Za-z0-9_<>.]+\s*\(""")

    protected val stringComparisonRegex = Regex("""(?:==|!=)\s*"(?:[^"\\]|\\.)*"""")

    protected val equalsCallLiteralRegex = Regex("""\.equals\s*\(\s*"(?:[^"\\]|\\.)*"""")

    protected val regexConstructorLiteralRegex = Regex("""\bRegex\s*\(\s*"(?:[^"\\]|\\.)*"\s*\)""")

    protected val whenStringConditionRegex = Regex("""(?m)^\s*"(?:[^"\\]|\\.)*"(?:\s*,\s*"(?:[^"\\]|\\.)*")*\s*(?=->)""")

    protected fun extractCallArgsWithOffsets(src: String, callName: String): List<Pair<Int, String>> {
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

    protected val rawMappedEnumLabelRegex =
        Regex("""\b(?:preset|pending\.category|category|wearableType|type)\.label\b""")

    protected val uiFallbackIfBlankRegex =
        Regex("""\.ifBlank\s*\{\s*"((?:[^"\\]|\\.)+)"\s*\}""")

    protected val uiFallbackElvisRegex =
        Regex("""\?:\s*"((?:[^"\\]|\\.)+)"""")

    protected val auditedEnglishFallbackNouns = setOf(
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

    protected fun extractCallArgs(src: String, callName: String): List<String> = extractCallArgsWithOffsets(src, callName).map { it.second }

    protected fun splitTopLevelArgs(argStr: String): List<String> {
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

    protected data class WrapperSpec(
        val callName: String,
        val paramNames: Set<String>,
        val positionalIndices: Set<Int>,
    )

    protected val monitoredWrapperSpecs = listOf(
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

    protected val semanticsPropertyAssignRegex = Regex(
        """(?<![A-Za-z0-9_])(contentDescription|paneTitle|stateDescription|onClickLabel)\s*=\s*(?!=)""",
    )

    protected val valVarDeclPrefixRegex = Regex("""\b(?:val|var)\s+$""")

    protected fun extractAssignedExpression(src: String, startIndex: Int): String {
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

    protected fun isInsideStringLiteral(src: String, index: Int): Boolean {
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

    protected fun localeDirToBcp47Tag(localeDirName: String): String {
        val qualifier = localeDirName.removePrefix("values-")
        return qualifier.replace(Regex("-r([A-Z]{2})$"), "-$1")
    }

    protected val passthroughWhitespaceRegex = Regex("""[\s\u00A0]+""")

    protected val passthroughPunctuationRegex = Regex("""[^\p{L}\p{N}\s%$]""")

    protected fun normalizeForPassthroughComparison(text: String): String = text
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

    protected val requiredProtocolSchemes = listOf(
        "secondlife://",
        "hop://",
        "wss://",
        "https://",
        "http://",
        "sl://",
        "mailto:",
    )

    protected val targetScriptRegexByLocale = mapOf(
        "values-ar" to Regex("""[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF]"""),
        "values-ja" to Regex("""[\u3040-\u309F\u30A0-\u30FF\u4E00-\u9FFF]"""),
        "values-ko" to Regex("""[\uAC00-\uD7AF\u1100-\u11FF\u3130-\u318F]"""),
        "values-ru" to Regex("""[\u0400-\u04FF]"""),
        "values-zh-rCN" to Regex("""[\u4E00-\u9FFF]"""),
    )

    protected val formatPlaceholderStripRegex = Regex(
        """%(?:\d+\$)?(?:[-+# 0,(]*(?:\d+)?(?:\.\d+)?)?[sdfoxegacSDX]|%%""",
    )

    protected val hallucinatedSymbolRegex = Regex("""[♥ღ❤]""")

    protected val asteriskOnlyRegex = Regex("""^[\s*]+$""")

    protected val parenEchoRegex = Regex("""([A-Za-z]{3,})\s*\(\s*\1\s*\)""", RegexOption.IGNORE_CASE)

    protected val doubleEscapedXmlEntityRegex = Regex("""&amp;(?:amp|lt|gt|quot|apos);""")

    protected val xmlCommentRegex = Regex("""<!--[\s\S]*?-->""")

    protected val xmlStringElementRegex = Regex("""<string\b([^>]*)>([\s\S]*?)</string>""")

    protected val xmlPluralsElementRegex = Regex("""<plurals\b([^>]*)>([\s\S]*?)</plurals>""")

    protected val xmlItemElementRegex = Regex("""<item\b([^>]*)>([\s\S]*?)</item>""")

    protected val xmlQuantityAttrRegex = Regex("""\bquantity\s*=\s*"([^"]+)"""")

    protected val unescapedDoubleQuoteRegex = Regex("(?<!\\\\)(?:\\\\\\\\)*\"")

    protected val escapedCurlyApostropheRegex = Regex("""(?<!\\)(?:\\\\)*\\\u2019""")

    protected val combiningDiacriticsRegex = Regex("""\p{Mn}+""")

    protected val latinScriptLocales = setOf("values-es", "values-fr", "values-pt-rBR", "values-de", "values-it")

    protected val englishStatusPrefixRegex = Regex("""^(?:Off|Active|Enabled|Disabled)\s*[—–\-]""")

    protected val englishSafetyPhraseRegex = Regex(
        """\b(?:PANIC STOP|1-Tap|Hide Control|Re-Stop)\b""",
        RegexOption.IGNORE_CASE,
    )

    protected data class GlossaryRule(
        val localeDirName: String,
        val category: String,
        val basePattern: Regex,
        val bannedPattern: Regex,
        val baseExcludePattern: Regex? = null,
        val keyExcludePattern: Regex? = null,
    )

    // Regexes intentionally kept 1:1 with tools/ci/check_xml_localization_guardrails.py.

    protected val arabicHallucinatedAlifPrefixRegex = Regex("""^\s*\(أ\)""")

    protected val arabicDiacriticsRegex = Regex("""[\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED]+""")

    protected val baseLetterAPrefixRegex = Regex("""^\s*\([Aa]\)""")

    protected val zhTrailingNameArtifactRegex = Regex("""Name\s*$""")

    protected val zhBaseSeparatorRegex = Regex("""[·→]""")

    protected val zhCorruptedSeparatorRegex = Regex("""\^|\\(?!['"ntr@?u])""")

    protected val hallucinatedDesktopMnemonicRegex = Regex("""[\(（](?:\s+[A-Za-z]\s*|\s*[A-Za-z]\s+)[\)）]""")

    protected fun compileManifestRegex(pattern: String, ignoreCase: Boolean): Regex = if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)

    protected fun loadGlossaryRules(): List<GlossaryRule> {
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

    protected val glossaryRules: List<GlossaryRule> by lazy { loadGlossaryRules() }

    // Technical unit plurals where Arabic intentionally keeps identical forms across all CLDR quantities.

    protected val arabicIdenticalPluralAllowlist = setOf(
        "chat_ai_digest_slurls_badge",
    )

    // Russian plurals intentionally exempt from plural-inflection checks (for example invariant nouns or unit templates).

    protected val russianPluralInflectionAllowlist = emptySet<String>()

    protected val russianParentheticalPluralRegex = Regex("""\(ов\)""", RegexOption.IGNORE_CASE)

    protected val russianGenitivePluralAfterCountRegex = Regex(
        """%1\${'$'}d\s+(?:[\p{IsCyrillic}]{2,}(?:ых|их)\s+)?[\p{IsCyrillic}]{2,}(?:ов|ев|ей|ек|ок)(?![\p{IsCyrillic}])""",
        RegexOption.IGNORE_CASE,
    )

    protected val russianObliqueCountGovernorRegex = Regex(
        """(?:^|[^\p{IsCyrillic}])(?:у|из|для|после|среди|до|от|без|около|более|менее|всех|поиск|копирование|надевание|отправка|связыванием|обновление|получение)\s+$""",
        RegexOption.IGNORE_CASE,
    )

    protected fun hasRussianNominativeGenitivePluralAfterCount(text: String): Boolean {
        val match = russianGenitivePluralAfterCountRegex.find(text) ?: return false
        val prefix = text.substring(0, match.range.first)
        return russianObliqueCountGovernorRegex.find(prefix) == null
    }

    protected val repeatedWordRegex = Regex(
        """(?<![\p{L}\p{N}_])([\p{L}\p{N}_]{2,})(?:[\s・.,،\-]+\1){1,}(?![\p{L}\p{N}_])""",
        RegexOption.IGNORE_CASE,
    )

    protected val repeatedNonLatinChunkRegex = Regex("""([\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF]{2,8})(?:[\s・.,،]*\1){1,}""")

    protected val repeatedSeparatedCharRegex = Regex(
        """(?<![\p{L}\p{N}_])([^\s\d.,:;!?()\[\]{}\-/\\])(?:[\s・.]+\1){1,}(?![\p{L}\p{N}_])""",
    )

    protected val japaneseWholeDupRegex = Regex("""^([\u3040-\u30FF\u4E00-\u9FFF]{2,10})[\s・]*\1(?:[\s・]*\1)*$""")

    protected val repetitionExemptPhrases = listOf(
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

    protected val uriStripRegex = Regex("""(?:https?|wss?|secondlife|hop|sl)://\S+|mailto:\S+""", RegexOption.IGNORE_CASE)

    protected val exemptEnglishPhrasesRegex = Regex(
        """\b(?:Bakes on Mesh|Second Life Marketplace|Second Life\s*/\s*OpenSim|Second Life ModifyLand|Second Life Twin-Stick|Lovense Standard API|Lovense Remote\s*/\s*Connect|Lovense Remote|Lovense Connect|Push-to-Talk|Wi-Fi\s*/\s*LAN|OpenGL ES|Filament PBR|Picture-in-Picture|Multi-LOD LLMesh|kHz Mono Ogg Vorbis|Mono Ogg Vorbis|Kaleaon/Linkpoint-Android|YYYY-MM-DD\s+HH:MM)\b""",
        RegexOption.IGNORE_CASE,
    )

    // Kept 1:1 with tools/ci/check_xml_localization_guardrails.py.

    protected val protocolJargonDenylistRegex = Regex(
        """\b(?:SendUserReportWithScreenshot|GroupBanList|ModifyMaterialParams|ObjectMedia|ModifyRegion|UpdateMaterialAgentInventory|RetrieveNavMeshSrc|SimConsoleAsync|SimConsole|RenderMaterials|GetObjectCost|EstateChangeInfo|DispatchRegionInfo|ExtEnvironment|AISv3|UDP|HTTP\s+404/410|XML-RPC|LLSD(?:\s+XML)?|linden_genepool|Android\s+Keystore|Keystore|MFA\s+(?:device\s+)?hashes?|malformed\s+JSON|Schema\s+v(?:1\s+JSON|\d+|%\d+[$]d)|backup\s+schema\s+version|ANRs?|coroutine|circuit\s+request|capabilities\s+endpoint|Combat\s+2\.0\s+capability|upload\s+capability|AES-GCM\s+Keystore)\b""",
    )

    // Explicit key-based allowlist for developer-only console/settings screens,
    // network-proxy controls, performance overlays, MCP control center, and
    // expanded technical-detail diagnostic labels.
    protected val protocolJargonKeyAllowlist = setOf(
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

    protected val embeddedEnglishRunRegex = Regex("""\b[A-Za-z]{2,}(?:[\s\-/]+[A-Za-z]{2,}){2,}\b""")

    // Kept 1:1 with tools/ci/check_xml_localization_guardrails.py.

    protected val nonLatinEnglishUiLeakRegex = Regex(
        """(?<![A-Za-z0-9_/-])(?:Active|Enabled|Disabled|Paused|Panic|Saved|Copy|Unpack\s+Box|Settings|Advanced|Safety|Preview|Download|Physics|Server|Saver)(?![A-Za-z0-9_/-])""",
    )

    protected val baseAsciiLetterRegex = Regex("""[A-Za-z]""")

    protected val baseAsciiWordRegex = Regex("""[A-Za-z]{2,}""")

    protected val anyUnicodeLetterRegex = Regex("""\p{L}""")

    protected val time12HourRegex = Regex("""\b\d{1,2}:\d{2}\s*(?:AM|PM)\b""", RegexOption.IGNORE_CASE)

    protected val time24HourRegex = Regex("""\b\d{1,2}:\d{2}\b""")

    protected val xmlNameAttrRegex = Regex("""\bname\s*=\s*"([^"]+)"""")

    // Kept 1:1 with tools/ci/check_xml_localization_guardrails.py.

    protected val longProseMinRatioByLocale = mapOf(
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

    protected val singleSentenceIdiomAllowlist = mapOf(
        "values-es" to setOf("error_recovery_reconnecting"),
        "values-pt-rBR" to setOf("error_recovery_reconnecting"),
    )

    protected val sentenceNumPrefixRegex = Regex("""^\s*\d+\.\s+""")

    protected val sentenceUrlRegex = Regex(
        """\b(?:https?|wss?|sl|secondlife)://[^\s]*?(?=[.!?。！？؟)]*(?:\s|$))""",
        RegexOption.IGNORE_CASE,
    )

    protected val sentenceDomainRegex = Regex(
        """(?:\*?\.|\b)(?:[a-z0-9-]+\.)+(?:com|org|net|io|dev|app|club|edu|gov|gg|me|info)\b""",
        RegexOption.IGNORE_CASE,
    )

    protected val sentenceFileExtRegex = Regex("""(?<!\w)\.[a-z0-9]{1,8}\b""", RegexOption.IGNORE_CASE)

    protected val sentenceIpv4OrDecimalRegex = Regex("""\b[vV]?\d+(?:\.\d+)+\b""")

    protected val sentenceEllipsisRegex = Regex("""\.\.\.|…""")

    protected val sentenceAbbrevRegex = Regex(
        """\b(?:e\.g|i\.e|vs|etc|approx|est|min|max|sec|hr|hrs|no|L|R|Mr|Mrs|Ms|Dr|St)\.""",
        RegexOption.IGNORE_CASE,
    )

    protected val sentenceQuotedSpanRegex = Regex(
        """(?:^|\s)(?:\\'|'|\\"|“|«)[^'"”»\n]{2,80}(?:\\'|'|\\"|”|»)(?=\s|$|[.,;:!?)])""",
    )
}
