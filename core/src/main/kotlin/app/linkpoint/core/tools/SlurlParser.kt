package app.linkpoint.core.tools

import app.linkpoint.core.login.LoginClient
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import kotlin.math.roundToInt

/**
 * Parsed destination from a Second Life / OpenSim SLurl (`secondlife://`, `sl://`, `hop://`,
 * `https://maps.secondlife.com/secondlife/`), a `uri:Region&x&y&z` login start location, or a
 * `Region/x/y/z` / plain region string.
 */
data class SlurlDestination(
    val region: String,
    val x: Int = SlurlParser.DEFAULT_X,
    val y: Int = SlurlParser.DEFAULT_Y,
    val z: Int = SlurlParser.DEFAULT_Z,
    val gridHost: String? = null,
) {
    /** Login `start` parameter format validated through [LoginClient.normalizeStart]. */
    fun toStartLocationUri(): String = LoginClient.normalizeStart("uri:$region&$x&$y&$z")

    fun toDisplayLabel(): String = "$region ($x, $y, $z)"

    fun toCoordinatePath(): String = "$region/$x/$y/$z"
}

/**
 * Pure-Kotlin SLurl and coordinate string parser modeled after Official Viewer `llslurl.cpp`.
 */
object SlurlParser {
    const val DEFAULT_X = 128
    const val DEFAULT_Y = 128
    const val DEFAULT_Z = 30
    const val MIN_XY = 0
    const val MAX_XY = 255
    const val MIN_Z = 0
    const val MAX_Z = 4095

    private val REGION_NAME_REGEX = Regex("""[\w .'-]{1,64}""")
    private val HOST_AUTHORITY_REGEX = Regex("""(\[[0-9a-fA-F:]+\]|[A-Za-z0-9.-]+)(:\d{1,5})?""")
    private val WEB_SLURL_HOSTS = setOf(
        "maps.secondlife.com",
        "slurl.com",
        "www.slurl.com",
    )

    /**
     * Strictly parses explicit SLurl link schemes (`secondlife://`, `sl://`, `hop://`,
     * `http(s)://maps.secondlife.com/secondlife/`, `http(s)://(www.)slurl.com/secondlife/`).
     * Rejects plain region names so external `ACTION_VIEW` intents and WebView link interceptors
     * only trigger on genuine SLurl links.
     */
    fun parseUrl(rawUrl: String): SlurlDestination? {
        val url = rawUrl.trim()
        if (url.isEmpty()) return null
        val stripped = stripQueryAndFragment(url)

        return when {
            stripped.startsWith("secondlife://", ignoreCase = true) ->
                parseViewerScheme(stripped.substring("secondlife://".length))

            stripped.startsWith("sl://", ignoreCase = true) ->
                parseViewerScheme(stripped.substring("sl://".length))

            stripped.startsWith("hop://", ignoreCase = true) ->
                parseHopScheme(stripped.substring("hop://".length))

            stripped.startsWith("https://", ignoreCase = true) ->
                parseWebMapScheme(stripped.substring("https://".length))

            stripped.startsWith("http://", ignoreCase = true) ->
                parseWebMapScheme(stripped.substring("http://".length))

            else -> null
        }
    }

    /**
     * Parses any SLurl link supported by [parseUrl], `uri:Region&x&y&z` login start URIs,
     * `Region/x/y/z` coordinate strings, and plain region names.
     */
    fun parse(rawInput: String): SlurlDestination? {
        val input = rawInput.trim()
        if (input.isEmpty()) return null

        parseUrl(input)?.let { return it }

        if (input.startsWith("uri:", ignoreCase = true)) {
            return parseStartUri(input.substring(4))
        }

        // Reject any other URI schemes (e.g. https://example.com, javascript:, mailto:)
        // rather than misinterpreting them as region names.
        if (input.contains(':')) return null

        val clean = stripQueryAndFragment(input).trim().trim('/')
        if (clean.isEmpty()) return null
        return parseRegionSegments(clean.split('/'), gridHost = null)
    }

    /** Maps a known SLurl/hop grid authority to a built-in [app.linkpoint.core.login.Grid] key, if recognized. */
    fun matchKnownGridKey(gridHost: String?): String? {
        val host = gridHost?.substringBefore(':')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            host == "osgrid.org" || host.endsWith(".osgrid.org") -> "osgrid"
            host == "kitely.com" || host.endsWith(".kitely.com") -> "kitely"
            host.contains("aditi.lindenlab.com") -> "aditi"
            host.contains("agni.lindenlab.com") || host.endsWith(".secondlife.com") -> "agni"
            else -> null
        }
    }

    private fun parseViewerScheme(body: String): SlurlDestination? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null

        // Handle secondlife:///app/... and secondlife://app/...
        val normalizedApp = trimmed.trimStart('/')
        if (normalizedApp.startsWith("app/", ignoreCase = true)) {
            val afterApp = normalizedApp.substring("app/".length)
            val locationRemainder = when {
                afterApp.startsWith("teleport/", ignoreCase = true) -> afterApp.substring("teleport/".length)
                afterApp.startsWith("worldmap/", ignoreCase = true) -> afterApp.substring("worldmap/".length)
                else -> return null
            }
            val clean = locationRemainder.trim('/')
            if (clean.isEmpty()) return null
            return parseRegionSegments(clean.split('/'), gridHost = null)
        }

        val clean = normalizedApp.trimEnd('/')
        if (clean.isEmpty()) return null
        val segments = clean.split('/')

        // Support grid-qualified viewer SLurls like secondlife://util.aditi.lindenlab.com/secondlife/Region/x/y/z
        if (segments.size >= 3 &&
            segments[1].equals("secondlife", ignoreCase = true) &&
            HOST_AUTHORITY_REGEX.matches(segments[0]) &&
            segments[0].contains('.')
        ) {
            return parseRegionSegments(segments.drop(2), gridHost = segments[0])
        }

        return parseRegionSegments(segments, gridHost = null)
    }

    private fun parseHopScheme(body: String): SlurlDestination? {
        val slash = body.indexOf('/')
        if (slash <= 0 || slash + 1 >= body.length) return null
        val host = body.substring(0, slash).trim()
        if (!HOST_AUTHORITY_REGEX.matches(host)) return null

        val remainder = body.substring(slash + 1).trim('/')
        if (remainder.isEmpty()) return null

        if (remainder.startsWith("app/", ignoreCase = true)) {
            val afterApp = remainder.substring("app/".length)
            val locationRemainder = when {
                afterApp.startsWith("teleport/", ignoreCase = true) -> afterApp.substring("teleport/".length)
                afterApp.startsWith("worldmap/", ignoreCase = true) -> afterApp.substring("worldmap/".length)
                else -> return null
            }.trim('/')
            if (locationRemainder.isEmpty()) return null
            return parseRegionSegments(locationRemainder.split('/'), gridHost = host)
        }

        return parseRegionSegments(remainder.split('/'), gridHost = host)
    }

    private fun parseWebMapScheme(body: String): SlurlDestination? {
        val slash = body.indexOf('/')
        if (slash <= 0 || slash + 1 >= body.length) return null
        val host = body.substring(0, slash).substringBefore(':').lowercase()
        if (host !in WEB_SLURL_HOSTS) return null

        val path = body.substring(slash + 1).trim('/')
        val prefix = "secondlife/"
        if (!path.startsWith(prefix, ignoreCase = true)) return null
        val remainder = path.substring(prefix.length).trim('/')
        if (remainder.isEmpty()) return null
        return parseRegionSegments(remainder.split('/'), gridHost = null)
    }

    private fun parseStartUri(body: String): SlurlDestination? {
        val trimmed = stripQueryAndFragment(body).trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('&')
        if (parts.size != 1 && parts.size != 4) return null
        return parseRegionSegments(parts, gridHost = null)
    }

    private fun parseRegionSegments(segments: List<String>, gridHost: String?): SlurlDestination? {
        if (segments.isEmpty() || segments.size > 4) return null
        if (segments.any { it.isEmpty() }) return null

        val decodedRegion = decodePercentUtf8(segments[0])?.trim() ?: return null
        if (!REGION_NAME_REGEX.matches(decodedRegion)) return null

        val x = if (segments.size >= 2) {
            parseCoordinate(segments[1])?.coerceIn(MIN_XY, MAX_XY) ?: return null
        } else {
            DEFAULT_X
        }
        val y = if (segments.size >= 3) {
            parseCoordinate(segments[2])?.coerceIn(MIN_XY, MAX_XY) ?: return null
        } else {
            DEFAULT_Y
        }
        val z = if (segments.size >= 4) {
            parseCoordinate(segments[3])?.coerceIn(MIN_Z, MAX_Z) ?: return null
        } else {
            DEFAULT_Z
        }

        return SlurlDestination(
            region = decodedRegion,
            x = x,
            y = y,
            z = z,
            gridHost = gridHost,
        )
    }

    private fun parseCoordinate(token: String): Int? {
        val s = token.trim()
        if (s.isEmpty()) return null
        s.toIntOrNull()?.let { return it }
        val dbl = s.toDoubleOrNull() ?: return null
        if (!dbl.isFinite()) return null
        return dbl.roundToInt()
    }

    private fun stripQueryAndFragment(value: String): String =
        value.substringBefore('?').substringBefore('#')

    private fun decodePercentUtf8(value: String): String? {
        if (!value.contains('%')) return value
        val out = ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '%') {
                if (i + 2 >= value.length) return null
                val hi = Character.digit(value[i + 1], 16)
                val lo = Character.digit(value[i + 2], 16)
                if (hi < 0 || lo < 0) return null
                out.write((hi shl 4) or lo)
                i += 3
            } else {
                val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                out.write(bytes, 0, bytes.size)
                i += 1
            }
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return runCatching { decoder.decode(ByteBuffer.wrap(out.toByteArray())).toString() }.getOrNull()
    }
}
