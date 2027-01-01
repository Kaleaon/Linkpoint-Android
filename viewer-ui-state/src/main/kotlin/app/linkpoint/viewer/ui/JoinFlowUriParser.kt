package app.linkpoint.viewer.ui

import java.io.ByteArrayOutputStream
import java.net.URI

/**
 * Parsed action from an official Second Life `secondlife:///app/floaterjoin/{ACTION}` SLapp URI.
 */
sealed interface JoinFlowAction {
    /**
     * Completed signup credential handoff. [toString] redacts [password] so plaintext
     * credentials are never emitted to logs or diagnostics.
     */
    data class Join(
        val username: String,
        val password: String,
    ) : JoinFlowAction {
        override fun toString(): String = "Join(username=$username, password=•••)"
    }

    data object Close : JoinFlowAction

    data object TermsOfService : JoinFlowAction

    data object TermsAndConditions : JoinFlowAction

    data object PrivacyPolicy : JoinFlowAction
}

/**
 * Pure parser for `secondlife:///app/floaterjoin/` URIs emitted by the official Second Life
 * join flow (`LLFloaterJoin`) and helper metadata for the in-app `JoinAccountSheet`.
 */
object JoinFlowUriParser {
    const val JOIN_URL: String = "https://join.secondlife.com/"
    const val TERMS_OF_SERVICE_URL: String = "https://lindenlab.com/tos"
    const val TERMS_AND_CONDITIONS_URL: String =
        "https://lindenlab.com/legal/second-life-terms-and-conditions"
    const val PRIVACY_POLICY_URL: String = "https://lindenlab.com/privacy"

    private const val SCHEME_PREFIX = "secondlife://"

    /**
     * Parses a `secondlife:///app/floaterjoin/{ACTION}` URI into a [JoinFlowAction],
     * or returns `null` if the URI is not a valid floaterjoin action.
     */
    fun parse(url: String?): JoinFlowAction? {
        if (url == null || url.length < SCHEME_PREFIX.length + 1) return null
        if (!url.regionMatches(0, SCHEME_PREFIX, 0, SCHEME_PREFIX.length, ignoreCase = true)) {
            return null
        }
        if (url[SCHEME_PREFIX.length] != '/') return null

        val rawPath = url
            .substring(SCHEME_PREFIX.length + 1)
            .substringBefore('?')
            .substringBefore('#')
        val segments = rawPath.split('/').filter { it.isNotEmpty() }
        if (segments.size < 3) return null
        if (segments[0] != "app" || segments[1] != "floaterjoin") return null

        return when (segments[2]) {
            "close" -> JoinFlowAction.Close

            "tos" -> JoinFlowAction.TermsOfService

            "tc" -> JoinFlowAction.TermsAndConditions

            "privacy" -> JoinFlowAction.PrivacyPolicy

            "join" -> {
                if (segments.size < 5) return null
                val username = unescapePathSegment(segments[3]) ?: return null
                val password = unescapePathSegment(segments[4]) ?: return null
                if (username.isBlank() || password.isEmpty()) return null
                JoinFlowAction.Join(username = username, password = password)
            }

            else -> null
        }
    }

    /**
     * Returns the official external legal document URL for legal [JoinFlowAction]s,
     * or `null` for non-document actions.
     */
    fun legalUrlFor(action: JoinFlowAction): String? = when (action) {
        JoinFlowAction.TermsOfService -> TERMS_OF_SERVICE_URL

        JoinFlowAction.TermsAndConditions -> TERMS_AND_CONDITIONS_URL

        JoinFlowAction.PrivacyPolicy -> PRIVACY_POLICY_URL

        is JoinFlowAction.Join,
        JoinFlowAction.Close,
        -> null
    }

    /**
     * Extracts a compact host/origin label (for example `join.secondlife.com`) for display
     * in the join sheet header.
     */
    fun displayOrigin(url: String): String {
        val parsed = runCatching { URI(url.trim()) }.getOrNull()
        val host = parsed?.host?.takeIf { it.isNotBlank() } ?: return url.trim()
        val port = parsed.port
        return if (port > 0) "$host:$port" else host
    }

    /**
     * Strict percent-decoding for one path segment (`LLURI::unescape`).
     * Literal `+` stays `+`, and any malformed `%` escape returns `null`.
     */
    internal fun unescapePathSegment(segment: String): String? {
        if ('%' !in segment) return segment
        val bytes = ByteArrayOutputStream(segment.length)
        var i = 0
        while (i < segment.length) {
            val ch = segment[i]
            if (ch != '%') {
                bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
                i += 1
                continue
            }
            if (i + 2 >= segment.length) return null
            val hi = hexDigit(segment[i + 1])
            val lo = hexDigit(segment[i + 2])
            if (hi < 0 || lo < 0) return null
            bytes.write((hi shl 4) or lo)
            i += 3
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    private fun hexDigit(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch - '0'
        in 'A'..'F' -> ch - 'A' + 10
        in 'a'..'f' -> ch - 'a' + 10
        else -> -1
    }
}
