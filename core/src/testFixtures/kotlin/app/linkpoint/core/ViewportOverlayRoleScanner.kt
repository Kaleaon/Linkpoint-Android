package app.linkpoint.core

import java.io.File

/**
 * Static guardrail scanner ensuring floating 3D viewport overlay files use
 * `ThemedViewportOverlay(...)` or `ThemedSurface(role = ThemedSurfaceRole.VIEWPORT_OVERLAY, ...)`
 * instead of raw `ThemedSurface(...)` calls that default to `CARD` or use `PANEL`/`BADGE`
 * (which lose borders under Metro `CardStyle.FLAT`).
 *
 * Surfaces that explicitly set `useDefaultBorder = false` (such as opaque scrims or camera
 * passthrough surfaces) or carry an inline `// guardrail-allow-non-overlay-surface: <reason>`
 * annotation are exempt.
 */
object ViewportOverlayRoleScanner {

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: raw ThemedSurface(...) in viewport overlay file omits " +
            "role = ThemedSurfaceRole.VIEWPORT_OVERLAY. Use ThemedViewportOverlay(...) instead -> ${line.trim()}"
    }

    data class HudOverlaySurfaceViolation(
        val filePath: String,
        val lineNumber: Int,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: ThemedSurface(...) passes hudOverlaySurface(...) without " +
            "role = ThemedSurfaceRole.VIEWPORT_OVERLAY, explicit border/borderColor, useDefaultBorder = false, or " +
            "// guardrail-allow-non-overlay-surface: <reason>. Use ThemedViewportOverlay(...) instead -> ${line.trim()}"
    }

    data class OuterColorCaptureViolation(
        val filePath: String,
        val lineNumber: Int,
        val token: String,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: outer color token '$token' captured inside frosted " +
            "viewport overlay lambda; read inner MaterialTheme.colorScheme or inherit LocalContentColor.current -> ${line.trim()}"
    }

    /**
     * Monitored viewport overlay files checked for outer color-token captures (`cs.*`,
     * `bannerColors.content`, `fgColor`) inside `ThemedViewportOverlay` and
     * `ThemedSurface(role = ThemedSurfaceRole.VIEWPORT_OVERLAY)` content lambdas.
     */
    val CALIBRATED_TOKEN_MONITORED_FILES: List<String> = listOf(
        "BuildMarqueeOverlay.kt",
        "LookCompareOverlay.kt",
        "SoundRadarOverlay.kt",
        "TerrainSculptStudio.kt",
        "VoiceActionCoordinator.kt",
        "WorldMapCanvasAndTiles.kt",
        "WorldMapSearchAndControls.kt",
        "WorldModeBanners.kt",
        "WorldStatusBanners.kt",
    )

    /**
     * Monitored viewport overlay files (relative to `app/src/main/kotlin/app/linkpoint/viewer/ui/`)
     * mapped to their maximum allowed count of legitimate non-floating `ThemedSurface` calls
     * (such as nested badges or non-overlay settings cards inside the same file).
     */
    val MONITORED_FILES_ALLOWLIST: Map<String, Int> = linkedMapOf(
        "BuildMarqueeOverlay.kt" to 0,
        "HudMacroStripOverlay.kt" to 0,
        "HudPrecisionLoupeOverlay.kt" to 0,
        "LookCompareOverlay.kt" to 0,
        "MapInspectorUi.kt" to 0,
        "MaterialEditorDialog.kt" to 0,
        "NotificationCenterUi.kt" to 0,
        "PlacesDrawerModalOverlay.kt" to 0,
        "RootModalAndOverlayHosts.kt" to 1,
        "SoundRadarOverlay.kt" to 0,
        "TerrainSculptStudio.kt" to 5,
        "TimelapseDimScreenOverlay.kt" to 0,
        "ViewportGizmoOverlay.kt" to 0,
        "VoiceActionCoordinator.kt" to 1,
        "WardrobeHygieneDrawer.kt" to 0,
        "WorldMapCanvasAndTiles.kt" to 4,
        "WorldMapSearchAndControls.kt" to 0,
        "WorldMapTileBadges.kt" to 1,
        "WorldModeBanners.kt" to 1,
        "WorldStatusBanners.kt" to 0,
        "WorldTouchCockpit.kt" to 0,
        "WorldTouchCockpitTrackpad.kt" to 0,
        "lens/VisualLensCropOverlay.kt" to 0,
    )

    private val THEMED_SURFACE_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])ThemedSurface\s*\(""")
    private val THEMED_VIEWPORT_OVERLAY_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])ThemedViewportOverlay\s*\(""")
    private val VIEWPORT_OVERLAY_ROLE_REGEX = Regex("""\brole\s*=\s*ThemedSurfaceRole\.VIEWPORT_OVERLAY\b""")
    private val USE_DEFAULT_BORDER_FALSE_REGEX = Regex("""\buseDefaultBorder\s*=\s*false\b""")
    private val HUD_OVERLAY_SURFACE_CALL_REGEX = Regex("""(?<![A-Za-z0-9_])hudOverlaySurface\s*\(""")
    private val EXPLICIT_BORDER_ARG_REGEX = Regex("""\b(?:border|borderColor)\s*=""")
    private val INLINE_EXEMPTION_REGEX = Regex("""//\s*guardrail-allow-non-overlay-surface:\s*\S+""")
    private val INLINE_OUTER_COLOR_EXEMPTION_REGEX = Regex("""//\s*guardrail-allow-outer-overlay-color:\s*\S+""")
    private val LOCAL_CS_REBIND_REGEX = Regex("""\bval\s+cs\s*=\s*MaterialTheme\.colorScheme\b""")
    private val OUTER_CS_TOKEN_REGEX = Regex("""(?<![A-Za-z0-9_.])cs\.[A-Za-z_][A-Za-z0-9_]*""")
    private val OUTER_CONTENT_TOKEN_REGEX = Regex("""(?<![A-Za-z0-9_.])(?:bannerColors\.content|fgColor)\b""")
    private val LOCAL_COMPOSABLE_LAMBDA_REGEX = Regex("""\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*:\s*@Composable\b""")

    fun resolveUiRoots(repoRoot: File = UiSourceRootManifest.resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveUiDirs(repoRoot)

    fun resolveAppUiRoot(): File = resolveUiRoots().first()

    fun scanDirectories(uiRoots: List<File> = resolveUiRoots()): List<Violation> {
        val violations = mutableListOf<Violation>()
        for ((relPath, maxAllowed) in MONITORED_FILES_ALLOWLIST) {
            val file = UiSourceRootManifest.findFileInRoots(relPath, uiRoots)
            require(file != null) {
                "Monitored viewport overlay file '$relPath' missing across manifest roots: ${uiRoots.map { it.path }}"
            }
            val fileViolations = scanSource(relPath, file.readText())
            if (fileViolations.size > maxAllowed) {
                violations += fileViolations
            }
        }
        return violations
    }

    fun scanDirectory(uiRoot: File): List<Violation> = scanDirectories(listOf(uiRoot))

    fun scanSource(filePath: String, source: String): List<Violation> {
        val masked = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val lineStarts = computeLineStartOffsets(source)
        val violations = mutableListOf<Violation>()

        for (match in THEMED_SURFACE_CALL_REGEX.findAll(masked)) {
            val callStart = match.range.first
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingCloseParen(masked, openParenIdx) ?: continue
            val lineNumber = lineNumberForOffset(lineStarts, callStart)
            val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
            if (INLINE_EXEMPTION_REGEX.containsMatchIn(rawLine)) continue

            val argsMasked = masked.substring(openParenIdx + 1, closeParenIdx)
            val hasOverlayRole = VIEWPORT_OVERLAY_ROLE_REGEX.containsMatchIn(argsMasked)
            val disablesDefaultBorder = USE_DEFAULT_BORDER_FALSE_REGEX.containsMatchIn(argsMasked)
            if (!hasOverlayRole && !disablesDefaultBorder) {
                violations += Violation(
                    filePath = filePath,
                    lineNumber = lineNumber,
                    line = rawLine,
                )
            }
        }
        return violations
    }

    /**
     * Repository-wide scan across all `.kt` files in [uiRoots] (defaulting to
     * [UiSourceRootManifest.resolveUiDirs]) flagging any `ThemedSurface(...)` call that passes
     * `hudOverlaySurface(...)` without `role = ThemedSurfaceRole.VIEWPORT_OVERLAY`, an explicit
     * `border` or `borderColor`, `useDefaultBorder = false`, or an inline
     * `// guardrail-allow-non-overlay-surface: <reason>` exemption.
     */
    fun scanDirectoriesForHudOverlaySurfaceViolations(
        uiRoots: List<File> = resolveUiRoots(),
    ): List<HudOverlaySurfaceViolation> {
        val violations = mutableListOf<HudOverlaySurfaceViolation>()
        for ((relPath, file) in UiSourceRootManifest.listKotlinFiles(uiRoots)) {
            val source = file.readText()
            if (!HUD_OVERLAY_SURFACE_CALL_REGEX.containsMatchIn(source)) continue
            violations += scanSourceForHudOverlaySurfaceViolations(relPath, source)
        }
        return violations
    }

    fun scanSourceForHudOverlaySurfaceViolations(
        filePath: String,
        source: String,
    ): List<HudOverlaySurfaceViolation> {
        val masked = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val lineStarts = computeLineStartOffsets(source)
        val violations = mutableListOf<HudOverlaySurfaceViolation>()

        for (match in THEMED_SURFACE_CALL_REGEX.findAll(masked)) {
            val callStart = match.range.first
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingCloseParen(masked, openParenIdx) ?: continue
            val argsMasked = masked.substring(openParenIdx + 1, closeParenIdx)
            if (!HUD_OVERLAY_SURFACE_CALL_REGEX.containsMatchIn(argsMasked)) continue

            val lineNumber = lineNumberForOffset(lineStarts, callStart)
            val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
            if (INLINE_EXEMPTION_REGEX.containsMatchIn(rawLine)) continue

            val hasOverlayRole = VIEWPORT_OVERLAY_ROLE_REGEX.containsMatchIn(argsMasked)
            val hasExplicitBorder = EXPLICIT_BORDER_ARG_REGEX.containsMatchIn(argsMasked)
            val disablesDefaultBorder = USE_DEFAULT_BORDER_FALSE_REGEX.containsMatchIn(argsMasked)
            if (!hasOverlayRole && !hasExplicitBorder && !disablesDefaultBorder) {
                violations += HudOverlaySurfaceViolation(
                    filePath = filePath,
                    lineNumber = lineNumber,
                    line = rawLine,
                )
            }
        }
        return violations
    }

    fun scanDirectoriesForOuterColorCaptures(
        uiRoots: List<File> = resolveUiRoots(),
    ): List<OuterColorCaptureViolation> {
        val violations = mutableListOf<OuterColorCaptureViolation>()
        for (relPath in CALIBRATED_TOKEN_MONITORED_FILES) {
            val file = UiSourceRootManifest.findFileInRoots(relPath, uiRoots)
            require(file != null) {
                "Monitored viewport overlay file '$relPath' missing across manifest roots: ${uiRoots.map { it.path }}"
            }
            violations += scanSourceForOuterColorCaptures(relPath, file.readText())
        }
        return violations
    }

    fun scanDirectoryForOuterColorCaptures(uiRoot: File): List<OuterColorCaptureViolation> = scanDirectoriesForOuterColorCaptures(listOf(uiRoot))

    fun scanSourceForOuterColorCaptures(filePath: String, source: String): List<OuterColorCaptureViolation> {
        val masked = maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val lineStarts = computeLineStartOffsets(source)
        val helperLambdas = collectLocalComposableLambdas(masked)
        val seen = LinkedHashSet<Triple<Int, String, String>>()
        val violations = mutableListOf<OuterColorCaptureViolation>()

        fun scanBodyRange(bodyStart: Int, bodyEnd: Int) {
            val bodyMasked = masked.substring(bodyStart, bodyEnd)
            val rebindsCsLocally = LOCAL_CS_REBIND_REGEX.containsMatchIn(bodyMasked)
            if (!rebindsCsLocally) {
                for (match in OUTER_CS_TOKEN_REGEX.findAll(bodyMasked)) {
                    val absOffset = bodyStart + match.range.first
                    val lineNumber = lineNumberForOffset(lineStarts, absOffset)
                    val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
                    if (INLINE_OUTER_COLOR_EXEMPTION_REGEX.containsMatchIn(rawLine)) continue
                    val key = Triple(lineNumber, match.value, rawLine)
                    if (seen.add(key)) {
                        violations += OuterColorCaptureViolation(
                            filePath = filePath,
                            lineNumber = lineNumber,
                            token = match.value,
                            line = rawLine,
                        )
                    }
                }
            }
            for (match in OUTER_CONTENT_TOKEN_REGEX.findAll(bodyMasked)) {
                val absOffset = bodyStart + match.range.first
                val lineNumber = lineNumberForOffset(lineStarts, absOffset)
                val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
                if (INLINE_OUTER_COLOR_EXEMPTION_REGEX.containsMatchIn(rawLine)) continue
                val key = Triple(lineNumber, match.value, rawLine)
                if (seen.add(key)) {
                    violations += OuterColorCaptureViolation(
                        filePath = filePath,
                        lineNumber = lineNumber,
                        token = match.value,
                        line = rawLine,
                    )
                }
            }
        }

        val overlayCallOpenParens = mutableListOf<Int>()
        for (match in THEMED_VIEWPORT_OVERLAY_CALL_REGEX.findAll(masked)) {
            overlayCallOpenParens += match.range.last
        }
        for (match in THEMED_SURFACE_CALL_REGEX.findAll(masked)) {
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingCloseParen(masked, openParenIdx) ?: continue
            val argsMasked = masked.substring(openParenIdx + 1, closeParenIdx)
            if (VIEWPORT_OVERLAY_ROLE_REGEX.containsMatchIn(argsMasked)) {
                overlayCallOpenParens += openParenIdx
            }
        }

        for (openParenIdx in overlayCallOpenParens) {
            val closeParenIdx = findMatchingCloseParen(masked, openParenIdx) ?: continue
            var braceIdx = closeParenIdx + 1
            while (braceIdx < masked.length && masked[braceIdx].isWhitespace()) {
                braceIdx++
            }
            if (braceIdx >= masked.length || masked[braceIdx] != '{') continue
            val closeBraceIdx = findMatchingCloseBrace(masked, braceIdx) ?: continue
            val bodyStart = braceIdx + 1
            scanBodyRange(bodyStart, closeBraceIdx)

            val bodyMasked = masked.substring(bodyStart, closeBraceIdx)
            for ((helperName, helperRange) in helperLambdas) {
                if (helperRange.first < openParenIdx && Regex("""\b${Regex.escape(helperName)}\s*\(""").containsMatchIn(bodyMasked)) {
                    scanBodyRange(helperRange.first, helperRange.last)
                }
            }
        }

        return violations.sortedBy { it.lineNumber }
    }

    private fun collectLocalComposableLambdas(masked: String): List<Pair<String, IntRange>> {
        val result = mutableListOf<Pair<String, IntRange>>()
        for (match in LOCAL_COMPOSABLE_LAMBDA_REGEX.findAll(masked)) {
            val name = match.groupValues[1]
            val eqIdx = masked.indexOf('=', match.range.last + 1)
            if (eqIdx < 0) continue
            var braceIdx = eqIdx + 1
            while (braceIdx < masked.length && masked[braceIdx].isWhitespace()) {
                braceIdx++
            }
            if (braceIdx >= masked.length || masked[braceIdx] != '{') continue
            val closeBraceIdx = findMatchingCloseBrace(masked, braceIdx) ?: continue
            result += name to ((braceIdx + 1)..closeBraceIdx)
        }
        return result
    }

    private fun findMatchingCloseBrace(text: String, openBraceIdx: Int): Int? {
        var depth = 0
        for (i in openBraceIdx until text.length) {
            when (text[i]) {
                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun computeLineStartOffsets(source: String): IntArray {
        val starts = ArrayList<Int>(256)
        starts.add(0)
        for (i in source.indices) {
            if (source[i] == '\n') {
                starts.add(i + 1)
            }
        }
        return starts.toIntArray()
    }

    private fun lineNumberForOffset(lineStarts: IntArray, offset: Int): Int {
        var low = 0
        var high = lineStarts.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lineStarts[mid] <= offset) {
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return high + 1
    }

    private fun findMatchingCloseParen(text: String, openParenIdx: Int): Int? {
        var depth = 0
        for (i in openParenIdx until text.length) {
            when (text[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun maskCommentsAndStrings(source: String): String {
        val out = CharArray(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                c == '/' && next == '/' -> {
                    while (i < n && source[i] != '\n') {
                        out[i] = ' '
                        i++
                    }
                }

                c == '/' && next == '*' -> {
                    out[i] = ' '
                    out[i + 1] = ' '
                    i += 2
                    var depth = 1
                    while (i < n && depth > 0) {
                        val cur = source[i]
                        val nxt = if (i + 1 < n) source[i + 1] else '\u0000'
                        if (cur == '/' && nxt == '*') {
                            depth++
                            out[i] = ' '
                            out[i + 1] = ' '
                            i += 2
                        } else if (cur == '*' && nxt == '/') {
                            depth--
                            out[i] = ' '
                            out[i + 1] = ' '
                            i += 2
                        } else {
                            out[i] = if (cur == '\n') '\n' else ' '
                            i++
                        }
                    }
                }

                c == '"' && next == '"' && i + 2 < n && source[i + 2] == '"' -> {
                    out[i] = ' '
                    out[i + 1] = ' '
                    out[i + 2] = ' '
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            out[i] = ' '
                            out[i + 1] = ' '
                            out[i + 2] = ' '
                            i += 3
                            break
                        }
                        out[i] = if (source[i] == '\n') '\n' else ' '
                        i++
                    }
                }

                c == '"' -> {
                    out[i] = ' '
                    i++
                    while (i < n) {
                        val cur = source[i]
                        if (cur == '\\' && i + 1 < n) {
                            out[i] = ' '
                            out[i + 1] = if (source[i + 1] == '\n') '\n' else ' '
                            i += 2
                        } else if (cur == '"') {
                            out[i] = ' '
                            i++
                            break
                        } else {
                            out[i] = if (cur == '\n') '\n' else ' '
                            i++
                        }
                    }
                }

                else -> {
                    out[i] = c
                    i++
                }
            }
        }
        return String(out)
    }
}
