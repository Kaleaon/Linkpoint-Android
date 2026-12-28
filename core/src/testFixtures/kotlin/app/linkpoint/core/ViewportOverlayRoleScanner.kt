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
        "SoundRadarOverlay.kt" to 0,
        "TerrainSculptStudio.kt" to 5,
        "ViewportGizmoOverlay.kt" to 0,
        "VoiceActionCoordinator.kt" to 1,
        "WorldModeBanners.kt" to 1,
        "WorldStatusBanners.kt" to 0,
        "lens/VisualLensCropOverlay.kt" to 0,
    )

    private val THEMED_SURFACE_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])ThemedSurface\s*\(""")
    private val VIEWPORT_OVERLAY_ROLE_REGEX = Regex("""\brole\s*=\s*ThemedSurfaceRole\.VIEWPORT_OVERLAY\b""")
    private val USE_DEFAULT_BORDER_FALSE_REGEX = Regex("""\buseDefaultBorder\s*=\s*false\b""")
    private val INLINE_EXEMPTION_REGEX = Regex("""//\s*guardrail-allow-non-overlay-surface:\s*\S+""")

    fun resolveAppUiRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate app/src/main/kotlin/app/linkpoint/viewer/ui from ${File(".").absolutePath}")
    }

    fun scanDirectory(uiRoot: File): List<Violation> {
        val violations = mutableListOf<Violation>()
        for ((relPath, maxAllowed) in MONITORED_FILES_ALLOWLIST) {
            val file = File(uiRoot, relPath)
            require(file.isFile) {
                "Monitored viewport overlay file missing: ${file.path}"
            }
            val fileViolations = scanSource(relPath, file.readText())
            if (fileViolations.size > maxAllowed) {
                violations += fileViolations
            }
        }
        return violations
    }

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
