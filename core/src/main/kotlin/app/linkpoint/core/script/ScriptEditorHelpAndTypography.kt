package app.linkpoint.core.script

import java.net.URI
import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * Pure-Kotlin helper for building and validating Second Life Wiki help URLs
 * launched from the LSL/SLua script editor toolbar.
 */
object ScriptWikiHelpLinks {
    const val WIKI_HOST = "wiki.secondlife.com"
    const val WIKI_BASE_URL = "https://wiki.secondlife.com/wiki/"
    const val LSL_PORTAL_URL = "https://wiki.secondlife.com/wiki/LSL_Portal"
    const val SCRIPT_LIBRARY_URL = "https://wiki.secondlife.com/wiki/LSL_Library"

    private const val MAX_SYMBOL_LENGTH = 128
    private val VALID_SYMBOL_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)?$")

    /**
     * Builds a validated Second Life Wiki URL for [symbol], or falls back to [LSL_PORTAL_URL]
     * when [symbol] is null, blank, or not a valid LSL/SLua identifier.
     */
    fun keywordHelpUrl(symbol: String?): String {
        val clean = symbol?.trim().orEmpty()
        if (clean.isEmpty() || clean.length > MAX_SYMBOL_LENGTH || !VALID_SYMBOL_REGEX.matches(clean)) {
            return LSL_PORTAL_URL
        }
        val encoded = URLEncoder.encode(clean, "UTF-8").replace("+", "%20")
        return validateWikiUrl("$WIKI_BASE_URL$encoded") ?: LSL_PORTAL_URL
    }

    /**
     * Validates that [rawUrl] is a strict `https://wiki.secondlife.com/wiki/...` URL with no
     * credentials, custom port, path traversal, whitespace, or control characters.
     */
    fun validateWikiUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) {
            return null
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.host.equals(WIKI_HOST, ignoreCase = true)) return null
        if (uri.userInfo != null || uri.port != -1) return null
        val path = uri.rawPath ?: return null
        if (!path.startsWith("/wiki/") || path.length <= "/wiki/".length) return null
        if (path.contains("..") || path.contains('\\') || path.contains("//")) return null
        return uri.toASCIIString()
    }
}

/**
 * Pure-Kotlin typography sizing constants and proportional scaling helpers for the script editor
 * Source and Preprocessed panes.
 */
object ScriptEditorTypography {
    const val MIN_FONT_SIZE_SP = 10
    const val DEFAULT_FONT_SIZE_SP = 12
    const val MAX_FONT_SIZE_SP = 24
    const val FONT_SIZE_STEP_SP = 1

    private const val BASE_LINE_HEIGHT_RATIO = 16f / 12f
    private const val BASE_GUTTER_WIDTH_DP = 44f
    private const val MIN_GUTTER_WIDTH_DP = 38

    fun clampFontSizeSp(sizeSp: Int): Int = sizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)

    fun lineHeightSpFor(fontSizeSp: Int): Int {
        val clamped = clampFontSizeSp(fontSizeSp)
        return (clamped * BASE_LINE_HEIGHT_RATIO).roundToInt()
    }

    fun lineNumberGutterWidthDp(fontSizeSp: Int): Int {
        val clamped = clampFontSizeSp(fontSizeSp)
        return ((BASE_GUTTER_WIDTH_DP * clamped) / DEFAULT_FONT_SIZE_SP.toFloat())
            .roundToInt()
            .coerceAtLeast(MIN_GUTTER_WIDTH_DP)
    }
}
