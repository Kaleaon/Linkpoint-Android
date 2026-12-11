package app.linkpoint.core.audio

import java.net.URI

/**
 * Pure-Kotlin resolver for Second Life parcel music & media URLs.
 *
 * Second Life clubs, DJs, and regions frequently point parcel music URLs at `.pls`, `.m3u`,
 * `.xspf` radio playlists, or bare SHOUTcast v1/v2 endpoints (which require `/;` when the path
 * is empty). Android's legacy `MediaPlayer` rejects all of these; resolving playlists before
 * handing the direct stream URL to Media3/ExoPlayer makes SHOUTcast, Icecast, MP3, AAC+, Ogg,
 * and HLS streams play reliably.
 */
data class ResolvedStream(
    val streamUrl: String,
    val isHls: Boolean = false,
    val fallbackUrls: List<String> = emptyList(),
    val playlistTitle: String? = null,
)

object StreamUrlResolver {
    private val xspfLocationRegex = Regex("""<location>\s*([^<\s][^<]*)\s*</location>""", RegexOption.IGNORE_CASE)
    private val xspfTitleRegex = Regex("""<title>\s*([^<]+)\s*</title>""", RegexOption.IGNORE_CASE)

    /** Returns true if [url] is an HTTP(S) stream URL safe to fetch/play. */
    fun isPlayableHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    /** True if the URL path clearly looks like a playlist file that should be fetched & unpacked. */
    fun looksLikePlaylistUrl(url: String): Boolean {
        val path = runCatching { URI(url.trim()).path?.lowercase() }.getOrNull().orEmpty()
        return path.endsWith(".pls") ||
            path.endsWith(".m3u") ||
            path.endsWith(".m3u8") ||
            path.endsWith(".xspf") ||
            path.endsWith(".ram")
    }

    /** True if the URL or content-type indicates an HLS manifest (handled natively by Media3 HLS). */
    fun isHlsUrl(url: String): Boolean {
        val path = runCatching { URI(url.trim()).path?.lowercase() }.getOrNull().orEmpty()
        return path.endsWith(".m3u8")
    }

    /** True if a raw playlist body is an HLS manifest rather than a regular M3U radio playlist. */
    fun isHlsManifestBody(body: String): Boolean {
        return body.contains("#EXT-X-STREAM-INF", ignoreCase = true) ||
            body.contains("#EXT-X-TARGETDURATION", ignoreCase = true) ||
            body.contains("#EXT-X-MEDIA-SEQUENCE", ignoreCase = true)
    }

    /** Parse a `.pls` (SHOUTcast/Icecast INI) playlist body into ordered stream URLs + optional title. */
    fun parsePls(body: String, baseUrl: String): ResolvedStream? {
        val urls = ArrayList<String>()
        var title: String? = null
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("[") || line.startsWith("#") || line.startsWith(";")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            if (key.startsWith("file") && value.isNotEmpty()) {
                resolveRelative(baseUrl, value)?.let { urls += it }
            } else if (key == "title1" && value.isNotEmpty() && title == null) {
                title = value
            }
        }
        val first = urls.firstOrNull() ?: return null
        return ResolvedStream(
            streamUrl = first,
            isHls = isHlsUrl(first),
            fallbackUrls = urls.drop(1),
            playlistTitle = title,
        )
    }

    /** Parse an `.m3u` / non-HLS `.m3u8` playlist body into ordered stream URLs + optional title. */
    fun parseM3u(body: String, baseUrl: String): ResolvedStream? {
        if (isHlsManifestBody(body)) {
            return ResolvedStream(streamUrl = baseUrl.trim(), isHls = true)
        }
        val urls = ArrayList<String>()
        var title: String? = null
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val comma = line.indexOf(',')
                if (comma >= 0 && title == null) {
                    title = line.substring(comma + 1).trim().takeIf { it.isNotEmpty() }
                }
                continue
            }
            if (line.startsWith("#")) continue
            resolveRelative(baseUrl, line)?.let { urls += it }
        }
        val first = urls.firstOrNull() ?: return null
        return ResolvedStream(
            streamUrl = first,
            isHls = isHlsUrl(first),
            fallbackUrls = urls.drop(1),
            playlistTitle = title,
        )
    }

    /** Parse an `.xspf` XML playlist body. */
    fun parseXspf(body: String, baseUrl: String): ResolvedStream? {
        val urls = xspfLocationRegex.findAll(body)
            .mapNotNull { resolveRelative(baseUrl, it.groupValues[1].trim()) }
            .toList()
        val first = urls.firstOrNull() ?: return null
        val title = xspfTitleRegex.find(body)?.groupValues?.get(1)?.trim()
        return ResolvedStream(
            streamUrl = first,
            isHls = isHlsUrl(first),
            fallbackUrls = urls.drop(1),
            playlistTitle = title,
        )
    }

    /** Auto-detect playlist format from content-type, URL, or body text. */
    fun parsePlaylistBody(body: String, sourceUrl: String, contentType: String? = null): ResolvedStream? {
        val ct = contentType?.lowercase().orEmpty()
        val path = runCatching { URI(sourceUrl.trim()).path?.lowercase() }.getOrNull().orEmpty()
        return when {
            ct.contains("mpegurl") || isHlsManifestBody(body) || path.endsWith(".m3u") || path.endsWith(".m3u8") ->
                parseM3u(body, sourceUrl)
            ct.contains("scpls") || path.endsWith(".pls") || body.contains("[playlist]", ignoreCase = true) ->
                parsePls(body, sourceUrl)
            ct.contains("xspf") || path.endsWith(".xspf") || body.contains("<playlist", ignoreCase = true) ->
                parseXspf(body, sourceUrl)
            else -> null
        }
    }

    /**
     * Build ordered candidate URLs for a direct stream. For bare SHOUTcast v1 host:port URLs
     * (no path or `/`), appends `/;` as a fallback because SHOUTcast v1 returns HTML status pages
     * to HTTP clients unless `/;` or a non-Mozilla User-Agent is sent.
     */
    fun buildCandidates(rawUrl: String): ResolvedStream {
        val trimmed = rawUrl.trim()
        val fallbacks = ArrayList<String>()
        runCatching {
            val uri = URI(trimmed)
            val path = uri.path.orEmpty()
            if ((path.isEmpty() || path == "/") && !trimmed.endsWith(";")) {
                val shoutcastUrl = if (trimmed.endsWith("/")) "${trimmed};" else "$trimmed/;"
                fallbacks += shoutcastUrl
            }
        }.getOrNull()
        return ResolvedStream(
            streamUrl = trimmed,
            isHls = isHlsUrl(trimmed),
            fallbackUrls = fallbacks,
        )
    }

    /** True for HTTP client/policy error codes where retrying the same URL will never succeed (e.g., 404 Not Found). */
    fun isPermanentHttpFailure(statusCode: Int): Boolean =
        statusCode == 400 || statusCode == 401 || statusCode == 403 ||
            statusCode == 404 || statusCode == 410 || statusCode == 451

    /** True if the HTTP Content-Type header indicates an unpacked playlist manifest rather than raw audio/video. */
    fun looksLikePlaylistContentType(contentType: String?): Boolean {
        val ct = contentType?.lowercase().orEmpty()
        return ct.contains("mpegurl") ||
            ct.contains("scpls") ||
            ct.contains("x-pls") ||
            ct.contains("xspf") ||
            ct.contains("audio/x-mpegurl") ||
            ct.contains("application/pls")
    }

    /** True if an HTTP endpoint returned an HTML status/error page instead of an audio stream. */
    fun isHtmlContentType(contentType: String?): Boolean =
        contentType?.lowercase()?.contains("text/html") == true

    private fun resolveRelative(baseUrl: String, entry: String): String? {
        val clean = entry.trim()
        if (clean.isEmpty()) return null
        return runCatching {
            val resolved = URI(baseUrl.trim()).resolve(clean).toString()
            if (isPlayableHttpUrl(resolved)) resolved else null
        }.getOrNull()
    }
}
