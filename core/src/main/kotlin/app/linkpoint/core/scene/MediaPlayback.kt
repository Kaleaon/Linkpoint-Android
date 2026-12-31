@file:Suppress("ktlint:standard:filename")

package app.linkpoint.core.scene

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * Object-media (MoaP) playback — the pure state machine + resolvers (design §6,
 * Phase 5, session 267).
 *
 * Viewer behaviour pinned at official viewer cf58687 (`llviewermedia.cpp`,
 * `llvovolume.cpp`, `llmediaentry.h/.cpp`, `llpluginclassmedia.cpp`,
 * `llviewertexture.cpp`, `lltoolpie.cpp`, `mime_types.xml`):
 *
 * - One impl per (object, face): `LLViewerMedia::newMediaImpl`
 *   (`llviewermedia.cpp:274`) creates it, `addMediaImpl`
 *   (`llvovolume.cpp:3008`) attaches it to the face; a navigate reuses the
 *   existing impl, it is NOT removed and the texture is NOT cleared.
 * - Frames arrive on the idle tick (`onIdle` `:634` → `updateMedia` `:640` →
 *   every impl's `update()` `:2925`); uploads are DIRTY-RECT only
 *   (`preMediaTexUpdate` `:3057` → `doMediaTexUpdate` `:3107`, plugin shared
 *   memory, no copy). The texture is created empty, then cleared to the
 *   background colour on the first valid update (`updateMediaImage` `:3150`);
 *   the face is only switched to the media texture by `setPlaying(true)` —
 *   before the first frame it shows its own diffuse texture
 *   (`switchTexture`, `llviewertexture.cpp:3571`).
 * - `play` (`:2058`) inits the source if null, loads the URI and starts;
 *   `stop` (`:2078`) stops the plugin only (the source is kept);
 *   `pause`/`start`/`seek` (`:2088/:2101/:2114`) save the previous
 *   state/time when there is no source yet, and `loadURI` resumes it.
 * - Auto-play is a three-way AND (`isAutoPlayable` `:4091–4096`): the entry's
 *   auto_play AND `ParcelMediaAutoPlayEnable != 0` AND
 *   `MediaTentativeAutoPlay != 0` (settings.xml defaults: both 1).
 * - Texture size: entry w/h are U16, MAX 2048 (`llmediaentry.h:187–188`)
 *   enforced by REJECTION, not clamping (`setWidthPixels` `:570–576`); the GL
 *   texture is always power-of-two (`getTextureWidth/Height` return
 *   nextPowerOf2, `llpluginclassmedia.cpp:297/:302`); LOW/SLIDESHOW priority
 *   halves until ≤ 256; the texture is re-created only when mNeedsNewTexture
 *   is set or the plugin's used size changed (`updateMediaImage` `:3150`).
 * - Navigation posts to the ObjectMediaNavigate cap with exactly
 *   `{object_id, current_url, texture_index}` — NO verb field
 *   (`llmediadataclient.cpp:1049`); it is blocked when the URL fails the
 *   whitelist or the actor lacks MEDIA_PERM_INTERACT (`mediaNavigated`,
 *   `llvovolume.cpp:2835`), and a blocked navigation bounces back to the
 *   current URL, else the home URL, else fails + unloads.
 * - One plugin API for everything: `LLPluginClassMedia`; text/html →
 *   media_plugin_cef, video/audio (glob) → media_plugin_libvlc
 *   (`mime_types.xml`); there is NO separate video-only path.
 *
 * The decoder itself (WebView for text/html, ExoPlayer/MediaPlayer for
 * video (glob)) is device-gated and NOT built here: frames arrive at the seam as
 * [MediaFrame] (RGBA + dirty rect) through `ViewerSession.submitMediaFrame`,
 * and the impl state below is what the future decoder polls. Nothing here
 * draws or talks to the network.
 */
object ObjectMediaPlayback {
    /** Entry w/h ceiling, `LLMediaEntry::MAX_WIDTH_PIXELS/MAX_HEIGHT_PIXELS`. */
    const val MAX_TEXTURE_SIZE = 2048

    /** LOW/SLIDESHOW priority halves the texture until it fits this size. */
    const val LOW_PRIORITY_MAX_SIZE = 256

    /** Media textures idle this long are dropped (`MAX_INACTIVE_TIME` = 30 s). */
    const val MAX_INACTIVE_MS = 30_000L

    /**
     * Trunk default texture size when neither the entry nor the decoder
     * reports a natural size. The viewer's default size value is NOT pinned at
     * cf58687 (setSizeInternal: "if no size was requested it uses the natural
     * size, else the default" — the default itself was not captured); 1024 is
     * the trunk's choice, flagged here rather than presented as the viewer's.
     */
    const val DEFAULT_TEXTURE_SIZE = 1024

    /** `LLMediaEntry` permission bits (`llmediaentry.h:326–336`). */
    const val PERM_OWNER = 0x01
    const val PERM_GROUP = 0x02
    const val PERM_ANYONE = 0x04
    const val PERM_ALL = 0x07

    /** Which plugin binary plays this media (the `mime_types.xml` mapping). */
    enum class MediaPlugin { WEB, VIDEO, UNKNOWN }

    /** Playback state of one media impl (the viewer's `MEDIA_*` states). */
    enum class MediaPlaybackState { IDLE, LOADING, PLAYING, PAUSED, STOPPED }

    /** Smallest power of two >= [n] (n <= 1 gives 1). */
    fun nextPowerOfTwo(n: Int): Int {
        if (n <= 1) return 1
        var p = 1
        while (p < n) p = p shl 1
        return p
    }

    /**
     * The entry's w/h are valid to ingest: 0 means unset, anything over 2048
     * is REJECTED by the viewer (`setWidthPixels` returns
     * LSL_STATUS_BOUNDS_ERROR and the entry keeps its previous value) — the
     * trunk keeps the previous entry on such a value, it never clamps.
     */
    fun isValidEntrySize(widthPx: Int, heightPx: Int): Boolean = widthPx in 0..MAX_TEXTURE_SIZE && heightPx in 0..MAX_TEXTURE_SIZE

    /**
     * The GL texture size for an impl. Entry size wins when set, else the
     * decoder's natural size, else [DEFAULT_TEXTURE_SIZE]; LOW/SLIDESHOW
     * priority halves both dimensions together until the larger fits
     * [LOW_PRIORITY_MAX_SIZE]; the result is always power-of-two (the
     * viewer's GL texture is, per `getTextureWidth/Height`) and clamped to
     * [MAX_TEXTURE_SIZE]. Note `auto_scale` does NOT appear here: it rounds
     * the *plugin's* requested size, while the trunk's GL texture is PoT
     * regardless — the decoder reads the entry's `autoScale` itself.
     */
    fun resolveTextureSize(
        entryWidth: Int,
        entryHeight: Int,
        naturalWidth: Int,
        naturalHeight: Int,
        lowPriority: Boolean,
        maxTextureDimension: Int = MAX_TEXTURE_SIZE,
    ): Pair<Int, Int> {
        val effectiveMax = maxTextureDimension.coerceIn(1, MAX_TEXTURE_SIZE)
        val defaultSize = DEFAULT_TEXTURE_SIZE.coerceAtMost(effectiveMax)
        var w = if (entryWidth > 0) {
            entryWidth
        } else if (naturalWidth > 0) {
            naturalWidth
        } else {
            defaultSize
        }
        var h = if (entryHeight > 0) {
            entryHeight
        } else if (naturalHeight > 0) {
            naturalHeight
        } else {
            defaultSize
        }
        if (lowPriority) {
            while (maxOf(w, h) > LOW_PRIORITY_MAX_SIZE) {
                w = (w / 2).coerceAtLeast(1)
                h = (h / 2).coerceAtLeast(1)
            }
        }
        return nextPowerOfTwo(w).coerceAtMost(effectiveMax) to nextPowerOfTwo(h).coerceAtMost(effectiveMax)
    }

    /**
     * Resolved logical WebView/plugin content size and enclosing power-of-two GL texture size
     * for a Shared Media face.
     */
    data class MediaSurfaceDimensions(
        val contentWidth: Int,
        val contentHeight: Int,
        val textureWidth: Int,
        val textureHeight: Int,
    ) {
        /** Horizontal UV ratio of content inside the power-of-two texture (`contentWidth / textureWidth`). */
        val scaleU: Float
            get() = if (textureWidth > 0) (contentWidth.toFloat() / textureWidth.toFloat()).coerceIn(0f, 1f) else 1f

        /** Vertical UV ratio of content inside the power-of-two texture (`contentHeight / textureHeight`). */
        val scaleV: Float
            get() = if (textureHeight > 0) (contentHeight.toFloat() / textureHeight.toFloat()).coerceIn(0f, 1f) else 1f
    }

    /**
     * Resolves logical content dimensions and enclosing power-of-two texture dimensions for a
     * Shared Media face, preserving aspect ratio when [lowPriority] or [maxTextureDimension] caps
     * require downscaling.
     */
    fun resolveSurfaceDimensions(
        entryWidth: Int,
        entryHeight: Int,
        naturalWidth: Int = 0,
        naturalHeight: Int = 0,
        lowPriority: Boolean = false,
        maxTextureDimension: Int = MAX_TEXTURE_SIZE,
    ): MediaSurfaceDimensions {
        val safeMax = maxTextureDimension.coerceIn(1, MAX_TEXTURE_SIZE)
        val effectiveCap = if (lowPriority) {
            minOf(safeMax, LOW_PRIORITY_MAX_SIZE)
        } else {
            safeMax
        }
        val defaultSize = DEFAULT_TEXTURE_SIZE.coerceAtMost(effectiveCap)
        val rawW = if (entryWidth > 0) {
            entryWidth
        } else if (naturalWidth > 0) {
            naturalWidth
        } else {
            defaultSize
        }
        val rawH = if (entryHeight > 0) {
            entryHeight
        } else if (naturalHeight > 0) {
            naturalHeight
        } else {
            defaultSize
        }
        val maxDim = maxOf(rawW, rawH)
        val (contentW, contentH) = if (maxDim > effectiveCap) {
            val scale = effectiveCap.toFloat() / maxDim.toFloat()
            (rawW * scale).roundToInt().coerceIn(1, effectiveCap) to
                (rawH * scale).roundToInt().coerceIn(1, effectiveCap)
        } else {
            rawW.coerceIn(1, effectiveCap) to rawH.coerceIn(1, effectiveCap)
        }
        val textureW = nextPowerOfTwo(contentW).coerceAtMost(effectiveCap).coerceAtLeast(contentW)
        val textureH = nextPowerOfTwo(contentH).coerceAtMost(effectiveCap).coerceAtLeast(contentH)
        return MediaSurfaceDimensions(
            contentWidth = contentW,
            contentHeight = contentH,
            textureWidth = textureW,
            textureHeight = textureH,
        )
    }

    /**
     * Resolves `(scaleU, scaleV)` for a bound media texture of dimensions [textureWidth] x
     * [textureHeight]. Returns `(1f, 1f)` when [autoScale] is disabled or dimensions are invalid.
     * When declared [widthPx]/[heightPx] exceed the resident texture (for example under tier caps
     * or low-priority downscaling), scales them proportionally to fit inside the resident texture
     * to match [resolveSurfaceDimensions].
     */
    fun resolveAutoScaleUvRatios(
        autoScale: Boolean,
        widthPx: Int,
        heightPx: Int,
        textureWidth: Int,
        textureHeight: Int,
    ): Pair<Float, Float> {
        if (!autoScale || textureWidth <= 0 || textureHeight <= 0) return 1f to 1f
        val rawW = if (widthPx > 0) widthPx else textureWidth
        val rawH = if (heightPx > 0) heightPx else textureHeight
        val (contentW, contentH) = if (rawW > textureWidth || rawH > textureHeight) {
            val scale = minOf(textureWidth.toFloat() / rawW.toFloat(), textureHeight.toFloat() / rawH.toFloat())
            (rawW * scale).roundToInt().coerceIn(1, textureWidth) to
                (rawH * scale).roundToInt().coerceIn(1, textureHeight)
        } else {
            rawW.coerceIn(1, textureWidth) to rawH.coerceIn(1, textureHeight)
        }
        return (contentW.toFloat() / textureWidth.toFloat()).coerceIn(0f, 1f) to
            (contentH.toFloat() / textureHeight.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Composes a media auto-scale UV ratio ([scaleU], [scaleV]) onto an optional base-color
     * [TextureTransform]. Returns [baseTransform] unchanged when both ratios are `1f`.
     *
     * When [flipV] is true (GLES shaders that invert V via `1.0 - baseUv.y` after `khrUv` for
     * top-down textures uploaded at `dirtyY = 0`), applies a `1f - scaleV` vertical offset so
     * face V `[0..1]` samples `[0..scaleV]` instead of the cleared padding `[1 - scaleV..1]`.
     */
    fun composeMediaAutoScaleTransform(
        baseTransform: TextureTransform?,
        scaleU: Float,
        scaleV: Float,
        flipV: Boolean = false,
    ): TextureTransform? {
        if (scaleU == 1f && scaleV == 1f) return baseTransform
        val mediaOffsetV = if (flipV) 1f - scaleV else 0f
        if (baseTransform == null) {
            return TextureTransform(
                offsetU = 0f,
                offsetV = mediaOffsetV,
                scaleU = scaleU,
                scaleV = scaleV,
                rotation = 0f,
            )
        }
        return TextureTransform(
            offsetU = baseTransform.offsetU * scaleU,
            offsetV = baseTransform.offsetV * scaleV + mediaOffsetV,
            scaleU = baseTransform.scaleU * scaleU,
            scaleV = baseTransform.scaleV * scaleV,
            rotation = baseTransform.rotation,
        )
    }

    /**
     * The viewer's `isAutoPlayable` (`llviewermedia.cpp:4091–4096`): the
     * entry's auto_play AND the parcel auto-play setting AND the tentative
     * auto-play flag. The entry's flag alone never starts playback.
     */
    fun isAutoPlayable(entry: MediaEntry, parcelMediaAutoPlayEnabled: Boolean, tentativeAutoPlay: Boolean): Boolean = entry.autoPlay && parcelMediaAutoPlayEnabled && tentativeAutoPlay

    /**
     * The `updateMediaImpl` rule (`llviewermedia.cpp:300`): on entry arrival
     * the impl navigates when the URL is set and (it is a new impl and
     * auto-playable, or it was already loaded and the URL changed) — never
     * when the update came from this viewer itself (`updateFromSelf`). An
     * empty URL unloads instead; that is the caller's branch, not this one.
     */
    fun shouldNavigateOnEntry(
        entry: MediaEntry,
        previousUrl: String,
        wasLoaded: Boolean,
        updateFromSelf: Boolean,
        parcelMediaAutoPlayEnabled: Boolean,
        tentativeAutoPlay: Boolean,
    ): Boolean {
        if (updateFromSelf) return false
        if (entry.currentUrl.isEmpty() && entry.homeUrl.isEmpty()) return false
        if (!wasLoaded) return isAutoPlayable(entry, parcelMediaAutoPlayEnabled, tentativeAutoPlay)
        return effectiveUrl(entry) != previousUrl
    }

    /** The URL an impl navigates to: the current URL, else the home URL. */
    fun effectiveUrl(entry: MediaEntry): String = entry.currentUrl.ifEmpty { entry.homeUrl }

    /**
     * Which plugin plays [url], given the Content-Type when the HEAD probe
     * has already run (null while undiscovered). http/https with no type is
     * UNKNOWN — the decoder must HEAD-probe first (`navigateInternal`);
     * data:/file:/about: are text/html; any other scheme is its own MIME type,
     * and only the "libvlc" scheme maps to video here. The "image" widgetset's
     * impl is NOT pinned at cf58687, so image (glob) is UNKNOWN, not guessed.
     */
    fun resolvePlugin(url: String, contentType: String?): MediaPlugin {
        if (contentType != null) {
            val type = contentType.substringBefore(';').trim().lowercase()
            return when {
                type == "text/html" -> MediaPlugin.WEB
                type.startsWith("video/") || type.startsWith("audio/") -> MediaPlugin.VIDEO
                else -> MediaPlugin.UNKNOWN
            }
        }
        return when (url.substringBefore(':').lowercase()) {
            "", "http", "https" -> MediaPlugin.UNKNOWN
            "data", "file", "about" -> MediaPlugin.WEB
            "libvlc" -> MediaPlugin.VIDEO
            else -> MediaPlugin.UNKNOWN
        }
    }

    /**
     * The ObjectMediaNavigate cap payload
     * (`LLObjectMediaNavigateClient::navigate`, `llmediadataclient.cpp:1049`):
     * exactly `{object_id, current_url, texture_index}` — NO verb field.
     */
    fun navigatePayload(objectId: UUID, faceIndex: Int, currentUrl: String): Map<String, Any?> = mapOf("object_id" to objectId, "current_url" to currentUrl, "texture_index" to faceIndex)

    /** The PERM_INTERACT check: the actor may interact when any bit matches their relation to the object. */
    fun permitsInteract(permsInteract: Int, isOwner: Boolean, isGroupMember: Boolean): Boolean = (permsInteract and PERM_ANYONE) != 0 ||
        (isOwner && (permsInteract and PERM_OWNER) != 0) ||
        (isGroupMember && (permsInteract and PERM_GROUP) != 0)

    /**
     * The whitelist check (`LLMediaEntry::checkCandidateUrl`): the URL passes
     * when whitelisting is disabled or when the candidate URL matches at least
     * one valid whitelist entry under structured URL and wildcard rules:
     *
     * - Explicit schemes match case-insensitively; scheme-less patterns match
     *   `http` and `https` only.
     * - Hosts are normalized to lowercase with trailing dots stripped and match
     *   by exact DNS labels, single-label `*` globs, or leading `*.` subdomain
     *   wildcards without host-prefix confusion.
     * - Explicit pattern ports are enforced against the candidate's effective
     *   port (explicit or default `http`/`https` port).
     * - Patterns without a path match any path; paths containing `*` match via
     *   linear `*` globbing; trailing-slash paths match as directory prefixes;
     *   other paths match exact or `/`/`?` boundaries.
     * - Fails closed (`false`) on empty enabled whitelists, blank or malformed
     *   entries/URLs, and `@` userinfo authority spoofing.
     */
    fun passesWhitelist(entry: MediaEntry, candidateUrl: String): Boolean {
        if (!entry.whitelistEnable) return true
        if (entry.whitelist.isEmpty()) return false
        val candidate = parseCandidateUrl(candidateUrl) ?: return false
        return entry.whitelist.any { rawPattern ->
            val pattern = parseWhitelistPattern(rawPattern) ?: return@any false
            matchesWhitelistPattern(pattern, candidate)
        }
    }

    private data class ParsedCandidateUrl(
        val scheme: String,
        val host: String,
        val port: Int,
        val pathWithQuery: String,
    )

    private data class ParsedWhitelistPattern(
        val scheme: String?,
        val host: String,
        val port: Int?,
        val pathPattern: String?,
    )

    private val schemePrefixRegex = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")

    private fun parseCandidateUrl(rawUrl: String): ParsedCandidateUrl? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
        if (!schemePrefixRegex.containsMatchIn(trimmed)) return null
        val uri = try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            return null
        }
        val rawScheme = uri.scheme?.takeIf { it.isNotEmpty() } ?: return null
        val rawAuthority = uri.rawAuthority?.takeIf { it.isNotEmpty() } ?: return null
        if (uri.rawUserInfo != null || rawAuthority.contains('@')) return null
        val rawHost = uri.host?.takeIf { it.isNotEmpty() } ?: return null
        val host = normalizeHost(rawHost, allowWildcards = false) ?: return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        val scheme = rawScheme.lowercase(Locale.ROOT)
        val port = effectivePort(scheme, uri.port)
        val normalizedPath = normalizeNavigationPath(uri.rawPath?.ifEmpty { "/" } ?: "/")
        val pathWithQuery = uri.rawQuery?.let { "$normalizedPath?$it" } ?: normalizedPath
        return ParsedCandidateUrl(
            scheme = scheme,
            host = host,
            port = port,
            pathWithQuery = pathWithQuery,
        )
    }

    /**
     * Match the path WebView will actually navigate to. Browsers recognize percent-escaped dot
     * segments and preserve empty segments (successive slashes); URI.normalize() does neither.
     * Keep all other escapes and the query intact.
     */
    private fun normalizeNavigationPath(rawPath: String): String {
        val segments = rawPath.removePrefix("/").split('/')
        val normalized = mutableListOf<String>()
        for ((index, segment) in segments.withIndex()) {
            when (segment.replace("%2e", ".", ignoreCase = true)) {
                "." -> if (index == segments.lastIndex) normalized.add("")

                ".." -> {
                    normalized.removeLastOrNull()
                    if (index == segments.lastIndex) normalized.add("")
                }

                else -> normalized.add(segment)
            }
        }
        return "/" + normalized.joinToString("/")
    }

    private fun parseWhitelistPattern(rawPattern: String): ParsedWhitelistPattern? {
        val trimmed = rawPattern.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it.isISOControl() }) return null
        val hasExplicitScheme = schemePrefixRegex.containsMatchIn(trimmed)
        if (!hasExplicitScheme && trimmed.startsWith('/')) return null
        val parseTarget = if (hasExplicitScheme) trimmed else "https://$trimmed"
        val uri = try {
            URI(parseTarget)
        } catch (_: URISyntaxException) {
            return null
        }
        val scheme = if (hasExplicitScheme) {
            uri.scheme?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT) ?: return null
        } else {
            null
        }
        val rawAuthority = uri.rawAuthority?.takeIf { it.isNotEmpty() } ?: return null
        if (uri.rawUserInfo != null || rawAuthority.contains('@')) return null
        val (rawHost, port) = splitAuthority(rawAuthority) ?: return null
        val host = normalizeHost(rawHost, allowWildcards = true) ?: return null
        val rawPath = uri.rawPath.orEmpty()
        val rawQuery = uri.rawQuery
        val pathPattern = if (rawPath.isEmpty() && rawQuery == null) {
            null
        } else {
            val basePath = rawPath.ifEmpty { "/" }
            rawQuery?.let { "$basePath?$it" } ?: basePath
        }
        return ParsedWhitelistPattern(
            scheme = scheme,
            host = host,
            port = port,
            pathPattern = pathPattern,
        )
    }

    private fun splitAuthority(rawAuthority: String): Pair<String, Int?>? {
        if (rawAuthority.startsWith('[')) {
            val closeBracket = rawAuthority.indexOf(']')
            if (closeBracket <= 1) return null
            val host = rawAuthority.substring(0, closeBracket + 1)
            val rest = rawAuthority.substring(closeBracket + 1)
            if (rest.isEmpty()) return host to null
            if (!rest.startsWith(':')) return null
            val port = parsePort(rest.substring(1)) ?: return null
            return host to port
        }
        val colonIndex = rawAuthority.lastIndexOf(':')
        if (colonIndex < 0) return rawAuthority to null
        if (rawAuthority.indexOf(':') != colonIndex) return null
        val host = rawAuthority.substring(0, colonIndex)
        val port = parsePort(rawAuthority.substring(colonIndex + 1)) ?: return null
        return host to port
    }

    private fun parsePort(rawPort: String): Int? {
        if (rawPort.isEmpty() || rawPort.any { it !in '0'..'9' }) return null
        val port = rawPort.toIntOrNull() ?: return null
        return port.takeIf { it in 1..65535 }
    }

    private fun normalizeHost(rawHost: String, allowWildcards: Boolean): String? {
        val lowered = rawHost.lowercase(Locale.ROOT)
        if (lowered.startsWith('[') && lowered.endsWith(']')) {
            if (!allowWildcards && lowered.contains('*')) return null
            return lowered.takeIf { it.length > 2 }
        }
        val stripped = lowered.trimEnd('.')
        if (stripped.isEmpty()) return null
        val labels = stripped.split('.')
        if (labels.any { it.isEmpty() }) return null
        if (!allowWildcards && stripped.contains('*')) return null
        if (labels.all { it == "*" }) return null
        return stripped
    }

    private fun effectivePort(scheme: String, explicitPort: Int): Int = when {
        explicitPort in 1..65535 -> explicitPort
        scheme == "http" -> 80
        scheme == "https" -> 443
        else -> -1
    }

    private fun matchesWhitelistPattern(pattern: ParsedWhitelistPattern, candidate: ParsedCandidateUrl): Boolean {
        val schemeMatches = if (pattern.scheme != null) {
            candidate.scheme == pattern.scheme
        } else {
            candidate.scheme == "http" || candidate.scheme == "https"
        }
        if (!schemeMatches) return false
        if (!matchesHost(pattern.host, candidate.host)) return false
        if (pattern.port != null && candidate.port != pattern.port) return false
        val pathPattern = pattern.pathPattern ?: return true
        return matchesPath(pathPattern, candidate.pathWithQuery)
    }

    private fun matchesHost(patternHost: String, candidateHost: String): Boolean {
        if (patternHost == candidateHost) return true
        if (!patternHost.contains('*')) return false
        val patternLabels = patternHost.split('.')
        val candidateLabels = candidateHost.split('.')
        if (patternLabels.first() == "*") {
            val suffix = patternLabels.drop(1)
            if (candidateLabels.size <= suffix.size) return false
            val offset = candidateLabels.size - suffix.size
            for (i in suffix.indices) {
                if (!matchesGlob(suffix[i], candidateLabels[offset + i])) return false
            }
            return true
        }
        if (patternLabels.size != candidateLabels.size) return false
        for (i in patternLabels.indices) {
            if (!matchesGlob(patternLabels[i], candidateLabels[i])) return false
        }
        return true
    }

    private fun matchesPath(patternPath: String, candidatePathWithQuery: String): Boolean = when {
        patternPath.contains('*') -> matchesGlob(patternPath, candidatePathWithQuery)

        patternPath.endsWith('/') -> candidatePathWithQuery.startsWith(patternPath)

        candidatePathWithQuery == patternPath -> true

        !patternPath.contains('?') -> {
            candidatePathWithQuery.startsWith("$patternPath/") ||
                candidatePathWithQuery.startsWith("$patternPath?")
        }

        else -> false
    }

    private fun matchesGlob(pattern: String, text: String): Boolean {
        var p = 0
        var t = 0
        var starIdx = -1
        var matchIdx = 0
        while (t < text.length) {
            when {
                p < pattern.length && pattern[p] == text[t] -> {
                    p++
                    t++
                }

                p < pattern.length && pattern[p] == '*' -> {
                    starIdx = p
                    matchIdx = t
                    p++
                }

                starIdx != -1 -> {
                    p = starIdx + 1
                    matchIdx++
                    t = matchIdx
                }

                else -> return false
            }
        }
        while (p < pattern.length && pattern[p] == '*') {
            p++
        }
        return p == pattern.length
    }

    /** A navigation is allowed when it passes the whitelist AND the actor may interact. */
    fun isNavigationAllowed(entry: MediaEntry, candidateUrl: String, isOwner: Boolean, isGroupMember: Boolean): Boolean = passesWhitelist(entry, candidateUrl) && permitsInteract(entry.permsInteract, isOwner, isGroupMember)

    /**
     * First-click delivery (`LLToolPie::shouldAllowFirstMediaInteraction`,
     * `lltoolpie.cpp:1505`, via `handleMediaClick` `:1675`): a focused face
     * gets the mouseDown straight through; an unfocused face's first click
     * only focuses it, and delivers the mouseDown only when the entry's
     * first-click flag AND the shell's setting/relationship verdict
     * ([settingAllows], which already excludes the moap flag) both allow it.
     */
    fun firstClickShouldInteract(focused: Boolean, firstClickInteract: Boolean, settingAllows: Boolean): Boolean = focused || (firstClickInteract && settingAllows)

    /** Resolved media face metadata returned by shared-media tap evaluation. */
    data class ResolvedMediaFace(
        val faceIndex: Int,
        val entry: MediaEntry,
        val isPickedFace: Boolean,
    )

    /** Outcome of evaluating a user tap on a prim face for Shared Media interaction. */
    sealed interface MediaTapDecision {
        /** Open the Shared Media sheet immediately for [face]. */
        data class OpenSheet(val face: ResolvedMediaFace) : MediaTapDecision

        /** Focus the unfocused `firstClickInteract = false` media face and consume the tap. */
        data class FocusFace(val faceIndex: Int, val entry: MediaEntry) : MediaTapDecision

        /** Do not handle as Shared Media; clear media focus and fall through to normal click/touch. */
        data object Fallthrough : MediaTapDecision
    }

    /**
     * Evaluates whether a tap on [pickedFaceIndex] should open Shared Media immediately via
     * [firstClickShouldInteract]. Gated on [settingAllows] and [permitsInteract] for the actor
     * relation ([isOwner], [isGroupMember]).
     */
    fun shouldOpenSharedMediaOnFirstClick(
        obj: SimObject,
        pickedFaceIndex: Int,
        mediaImpl: MediaImplState?,
        settingAllows: Boolean = true,
        isOwner: Boolean = false,
        isGroupMember: Boolean = false,
    ): ResolvedMediaFace? {
        if (!settingAllows) return null
        val entry = obj.mediaEntries.getOrNull(pickedFaceIndex) ?: return null
        if (!permitsInteract(entry.permsInteract, isOwner, isGroupMember)) return null
        val shouldInteract = firstClickShouldInteract(
            focused = mediaImpl?.focused == true,
            firstClickInteract = entry.firstClickInteract,
            settingAllows = settingAllows,
        )
        return if (shouldInteract) {
            ResolvedMediaFace(
                faceIndex = pickedFaceIndex,
                entry = entry,
                isPickedFace = true,
            )
        } else {
            null
        }
    }

    /**
     * Evaluates whether a tap on [pickedFaceIndex] should focus an unfocused
     * `firstClickInteract = false` Shared Media face instead of opening immediately or falling
     * through to LSL touch. Gated on [settingAllows] and [permitsInteract] for the actor relation
     * ([isOwner], [isGroupMember]).
     */
    fun shouldFocusSharedMediaOnFirstClick(
        obj: SimObject,
        pickedFaceIndex: Int,
        mediaImpl: MediaImplState?,
        settingAllows: Boolean = true,
        isOwner: Boolean = false,
        isGroupMember: Boolean = false,
    ): ResolvedMediaFace? {
        if (!settingAllows) return null
        val entry = obj.mediaEntries.getOrNull(pickedFaceIndex) ?: return null
        if (!permitsInteract(entry.permsInteract, isOwner, isGroupMember)) return null
        val shouldInteract = firstClickShouldInteract(
            focused = mediaImpl?.focused == true,
            firstClickInteract = entry.firstClickInteract,
            settingAllows = settingAllows,
        )
        return if (!shouldInteract) {
            ResolvedMediaFace(
                faceIndex = pickedFaceIndex,
                entry = entry,
                isPickedFace = true,
            )
        } else {
            null
        }
    }

    /**
     * Evaluates a two-tap Shared Media interaction on [pickedFaceIndex]:
     * - When [mediaEnabled] is false, always returns [MediaTapDecision.Fallthrough].
     * - When the face has no [MediaEntry] or [permitsInteract] denies the actor relation
     *   ([isOwner], [isGroupMember]), returns [MediaTapDecision.Fallthrough].
     * - When the face qualifies for immediate interaction (`firstClickInteract = true` or already
     *   focused), returns [MediaTapDecision.OpenSheet].
     * - Otherwise returns [MediaTapDecision.FocusFace].
     */
    fun evaluateMediaTap(
        obj: SimObject,
        pickedFaceIndex: Int,
        mediaImpl: MediaImplState?,
        mediaEnabled: Boolean,
        isOwner: Boolean = false,
        isGroupMember: Boolean = false,
    ): MediaTapDecision {
        if (!mediaEnabled) return MediaTapDecision.Fallthrough
        val resolved = shouldOpenSharedMediaOnFirstClick(
            obj = obj,
            pickedFaceIndex = pickedFaceIndex,
            mediaImpl = mediaImpl,
            settingAllows = true,
            isOwner = isOwner,
            isGroupMember = isGroupMember,
        )
        if (resolved != null) return MediaTapDecision.OpenSheet(resolved)
        val focusFace = shouldFocusSharedMediaOnFirstClick(
            obj = obj,
            pickedFaceIndex = pickedFaceIndex,
            mediaImpl = mediaImpl,
            settingAllows = true,
            isOwner = isOwner,
            isGroupMember = isGroupMember,
        )
        return if (focusFace != null) {
            MediaTapDecision.FocusFace(focusFace.faceIndex, focusFace.entry)
        } else {
            MediaTapDecision.Fallthrough
        }
    }

    /** One media impl: the playback state of one (object, face). */
    data class MediaImplState(
        val objectId: UUID,
        val faceIndex: Int,
        /** The viewer-local media texture id (`LLMediaEntry::getMediaID`). */
        val mediaTextureId: UUID,
        val homeUrl: String,
        /** The URL the impl is on (empty before the first navigate). */
        val currentUrl: String,
        val state: MediaPlaybackState,
        /** Saved by pause/start/seek while there is no source yet; resumed by loadURI. */
        val previousState: MediaPlaybackState? = null,
        val previousTime: Float = 0f,
        val autoLoop: Boolean,
        val autoScale: Boolean = false,
        val widthPx: Int,
        val heightPx: Int,
        /** Resolved power-of-two GL texture size. */
        val textureWidth: Int,
        val textureHeight: Int,
        val plugin: MediaPlugin = MediaPlugin.UNKNOWN,
        /** True while no decoder source exists for this impl. */
        val hasSource: Boolean = false,
        /** The texture must be (re)created, cleared to the background colour, on the next frame. */
        val needsNewTexture: Boolean = true,
        /** First-click focus: set by the first click on this face. */
        val focused: Boolean = false,
        /** Set when a navigation failed outright and there was nothing to bounce back to. */
        val failed: Boolean = false,
        /** Background colour (ARGB) the texture is cleared to; the viewer's default is white. */
        val backgroundColorArgb: Int = 0xFFFFFFFF.toInt(),
    )

    /** A fresh impl for a face gaining media (`newMediaImpl`, `:274`). */
    fun newImpl(
        objectId: UUID,
        faceIndex: Int,
        mediaTextureId: UUID,
        entry: MediaEntry,
        maxTextureDimension: Int = MAX_TEXTURE_SIZE,
    ): MediaImplState {
        val (w, h) = resolveTextureSize(
            entryWidth = entry.widthPx,
            entryHeight = entry.heightPx,
            naturalWidth = 0,
            naturalHeight = 0,
            lowPriority = false,
            maxTextureDimension = maxTextureDimension,
        )
        return MediaImplState(
            objectId = objectId,
            faceIndex = faceIndex,
            mediaTextureId = mediaTextureId,
            homeUrl = entry.homeUrl,
            currentUrl = "",
            state = MediaPlaybackState.IDLE,
            autoLoop = entry.autoLoop,
            autoScale = entry.autoScale,
            widthPx = entry.widthPx,
            heightPx = entry.heightPx,
            textureWidth = w,
            textureHeight = h,
        )
    }

    /**
     * Apply a newly arrived entry to an impl (the `updateMediaImpl` `:300`
     * sync). Returns null when the entry has no URL at all — the impl
     * unloads. Otherwise refreshes the entry fields, re-resolves the texture
     * size (a size change needs a new texture), and navigates when
     * [shouldNavigateOnEntry] says so.
     */
    fun onEntryArrived(
        state: MediaImplState,
        entry: MediaEntry,
        wasLoaded: Boolean,
        updateFromSelf: Boolean,
        parcelMediaAutoPlayEnabled: Boolean,
        tentativeAutoPlay: Boolean,
        maxTextureDimension: Int = MAX_TEXTURE_SIZE,
    ): MediaImplState? {
        if (entry.currentUrl.isEmpty() && entry.homeUrl.isEmpty()) return null
        val (w, h) = resolveTextureSize(
            entryWidth = entry.widthPx,
            entryHeight = entry.heightPx,
            naturalWidth = 0,
            naturalHeight = 0,
            lowPriority = false,
            maxTextureDimension = maxTextureDimension,
        )
        val navigate = shouldNavigateOnEntry(entry, state.currentUrl, wasLoaded, updateFromSelf, parcelMediaAutoPlayEnabled, tentativeAutoPlay)
        return state.copy(
            homeUrl = entry.homeUrl,
            currentUrl = if (navigate) effectiveUrl(entry) else state.currentUrl,
            state = if (navigate) MediaPlaybackState.LOADING else state.state,
            previousState = if (navigate) null else state.previousState,
            autoLoop = entry.autoLoop,
            autoScale = entry.autoScale,
            widthPx = entry.widthPx,
            heightPx = entry.heightPx,
            textureWidth = w,
            textureHeight = h,
            needsNewTexture = state.needsNewTexture ||
                w != state.textureWidth ||
                h != state.textureHeight ||
                entry.widthPx != state.widthPx ||
                entry.heightPx != state.heightPx,
        )
    }

    /** `play` (`:2058`): init + load + start, unconditionally. */
    fun play(state: MediaImplState): MediaImplState = state.copy(state = MediaPlaybackState.PLAYING, previousState = null, hasSource = true)

    /** `pause` (`:2088`): with a source it pauses; without one it only remembers to pause. */
    fun pause(state: MediaImplState): MediaImplState = if (state.hasSource) {
        state.copy(state = MediaPlaybackState.PAUSED)
    } else {
        state.copy(previousState = MediaPlaybackState.PAUSED)
    }

    /** `start` (`:2101`): with a source it plays; without one it only remembers to play. */
    fun start(state: MediaImplState): MediaImplState = if (state.hasSource) {
        state.copy(state = MediaPlaybackState.PLAYING)
    } else {
        state.copy(previousState = MediaPlaybackState.PLAYING)
    }

    /** `stop` (`:2078`): stops the plugin only — the source is kept. */
    fun stop(state: MediaImplState): MediaImplState = state.copy(state = MediaPlaybackState.STOPPED)

    /** `seek` (`:2114`): the time is remembered whether or not a source exists yet. */
    fun seek(state: MediaImplState, time: Float): MediaImplState = state.copy(previousTime = time)

    /** Mark this media face as focused after the first click on an unfocused face. */
    fun focus(state: MediaImplState): MediaImplState = if (state.focused) state else state.copy(focused = true)

    /**
     * Focus this media face and start loading its effective URL locally when the impl is
     * [MediaPlaybackState.IDLE] or [MediaPlaybackState.STOPPED] and [entry] provides a non-blank
     * [effectiveUrl]. Leaves impls already in [MediaPlaybackState.LOADING],
     * [MediaPlaybackState.PLAYING], or [MediaPlaybackState.PAUSED] focused without disturbing
     * playback.
     */
    fun focusAndLoad(state: MediaImplState, entry: MediaEntry?): MediaImplState {
        val focused = focus(state)
        if (focused.state != MediaPlaybackState.IDLE && focused.state != MediaPlaybackState.STOPPED) {
            return focused
        }
        val url = entry?.let(::effectiveUrl)?.trim().orEmpty()
        if (url.isEmpty()) return focused
        val plugin = resolvePlugin(url, contentType = null)
        return navigateTo(focused, url, plugin)
    }

    /** Clear first-click focus on this media face. */
    fun unfocus(state: MediaImplState): MediaImplState = if (!state.focused) state else state.copy(focused = false)

    /**
     * `navigateTo` (`:2584`): the impl loads [url]; a plugin change needs a
     * new texture (the old frame is cleared to the background colour on the
     * next update, `updateMediaImage` `:3150`).
     */
    fun navigateTo(state: MediaImplState, url: String, plugin: MediaPlugin): MediaImplState {
        val pluginChanged = plugin != MediaPlugin.UNKNOWN && plugin != state.plugin
        return state.copy(
            currentUrl = url,
            state = MediaPlaybackState.LOADING,
            previousState = null,
            previousTime = 0f,
            plugin = if (plugin == MediaPlugin.UNKNOWN) state.plugin else plugin,
            needsNewTexture = state.needsNewTexture || pluginChanged,
        )
    }

    /** The first frame arrived: a loading impl is now playing. */
    fun onFrameArrived(state: MediaImplState): MediaImplState = if (state.state == MediaPlaybackState.LOADING) state.copy(state = MediaPlaybackState.PLAYING) else state

    /** The texture was (re)created: the next frame uploads into it directly. */
    fun onTextureCreated(state: MediaImplState): MediaImplState = state.copy(needsNewTexture = false)

    /** `unload`: the source is gone and the URLs are cleared. */
    fun unload(state: MediaImplState): MediaImplState = state.copy(state = MediaPlaybackState.IDLE, currentUrl = "", hasSource = false, previousState = null, previousTime = 0f)

    /** The plugin exited (`destroyMediaSource`): no source, new texture on the next update. */
    fun onPluginExited(state: MediaImplState): MediaImplState = state.copy(hasSource = false, needsNewTexture = true, state = MediaPlaybackState.IDLE)

    /**
     * Bounce-back (`mediaNavigateBounceBack`): returns the impl state plus the
     * URL the decoder must navigate back to — the current URL, else the home
     * URL, else null, in which case the impl fails and unloads
     * (`setMediaFailed` + `unload()`).
     */
    fun bounceBack(state: MediaImplState): Pair<MediaImplState, String?> {
        val back = state.currentUrl.ifEmpty { state.homeUrl }.ifEmpty { null }
        return if (back == null) {
            state.copy(state = MediaPlaybackState.IDLE, failed = true) to null
        } else {
            state.copy(currentUrl = back, state = MediaPlaybackState.LOADING) to back
        }
    }

    /** A decoded frame for one media face: RGBA8 pixels for the dirty rect only. */
    data class MediaFrame(
        /** Full GL texture size the rect sits in. */
        val textureWidth: Int,
        val textureHeight: Int,
        val dirtyX: Int,
        val dirtyY: Int,
        val dirtyWidth: Int,
        val dirtyHeight: Int,
        /** dirtyWidth*dirtyHeight*4 bytes, row-major RGBA8, top-left origin. */
        val rgba: ByteArray,
        private val onRelease: ((ByteArray) -> Unit)? = null,
    ) {
        private val releaseCallback = AtomicReference(onRelease)

        /**
         * Returns the backing [rgba] buffer to its producer pool once the consumer has finished
         * uploading or discarding this frame. Safe to call from any thread and idempotent.
         */
        fun release() {
            val callback = releaseCallback.getAndSet(null) ?: return
            callback(rgba)
        }

        /**
         * The rect sits inside the texture and the byte count matches it.
         * The V orientation of the rect (whether dirtyY counts from the top,
         * as the plugin reports it, or the bottom) is NOT pinned at cf58687
         * and stays flagged: the trunk passes the rect through unchanged and
         * a device run must confirm which edge is up.
         */
        val isValid: Boolean
            get() = textureWidth > 0 && textureHeight > 0 &&
                dirtyWidth > 0 && dirtyHeight > 0 &&
                dirtyX >= 0 && dirtyY >= 0 &&
                dirtyX + dirtyWidth <= textureWidth &&
                dirtyY + dirtyHeight <= textureHeight &&
                rgba.size == dirtyWidth * dirtyHeight * 4

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is MediaFrame) return false
            return textureWidth == other.textureWidth && textureHeight == other.textureHeight &&
                dirtyX == other.dirtyX && dirtyY == other.dirtyY &&
                dirtyWidth == other.dirtyWidth && dirtyHeight == other.dirtyHeight &&
                rgba.contentEquals(other.rgba)
        }

        override fun hashCode(): Int {
            var result = textureWidth
            result = 31 * result + textureHeight
            result = 31 * result + dirtyX
            result = 31 * result + dirtyY
            result = 31 * result + dirtyWidth
            result = 31 * result + dirtyHeight
            result = 31 * result + rgba.contentHashCode()
            return result
        }
    }

    /** One frame event, queued for the render thread to upload. */
    data class MediaFrameEvent(val objectId: UUID, val faceIndex: Int, val frame: MediaFrame)

    /** One decoded parcel video frame keyed by [app.linkpoint.core.model.ParcelMedia.mediaId], queued for the render thread. */
    data class ParcelVideoFrameEvent(
        val mediaId: UUID,
        val frame: MediaFrame,
        val clearFirst: Boolean = false,
        val backgroundColorArgb: Int = 0xFF000000.toInt(),
    )
}
