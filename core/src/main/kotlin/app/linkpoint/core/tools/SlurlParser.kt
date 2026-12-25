package app.linkpoint.core.tools

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.core.scene.SpatialPinLimits
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Parsed local coordinates within a region (`<x, y, z>`, `x, y, z`, `x/y/z`, or 2-value `<x, y>`).
 * X and Y are clamped to `0..255`; Z is clamped to `0..4096` and defaults to `20` when omitted.
 */
data class LocalCoordinates(
    val x: Int,
    val y: Int,
    val z: Int = SlurlParser.LOCAL_COORD_DEFAULT_Z,
) {
    fun toAngleBracketLabel(): String = "<$x, $y, $z>"
}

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

/** Supported verbs for `secondlife:///app/agent/<uuid>/<verb>` URIs. */
enum class ViewerAgentVerb {
    ABOUT,
    INSPECT,
    IM,
    PAY,
    OFFER_TELEPORT,
    REQUEST_FRIEND,
    REMOVE_FRIEND,
    MUTE,
    UNMUTE,
    MENTION,
    COMPLETE_NAME,
    LEGACY_NAME,
    DISPLAY_NAME,
    USERNAME,
    ;

    /** Whether this verb renders an inline resident name token rather than an action label. */
    val isNameToken: Boolean
        get() = when (this) {
            COMPLETE_NAME, LEGACY_NAME, DISPLAY_NAME, USERNAME, MENTION -> true
            ABOUT, INSPECT, IM, PAY, OFFER_TELEPORT, REQUEST_FRIEND, REMOVE_FRIEND, MUTE, UNMUTE -> false
        }

    /** Whether invoking this verb mutates money, social graph, teleport offers, or mutes and requires confirmation. */
    val requiresConfirmation: Boolean
        get() = when (this) {
            PAY, OFFER_TELEPORT, REQUEST_FRIEND, REMOVE_FRIEND, MUTE, UNMUTE -> true
            ABOUT, INSPECT, IM, MENTION, COMPLETE_NAME, LEGACY_NAME, DISPLAY_NAME, USERNAME -> false
        }
}

/** Supported verbs for `secondlife:///app/group/<uuid>/<verb>` URIs. */
enum class ViewerGroupVerb {
    ABOUT,
    INSPECT,
    CHAT,
}

/**
 * Unified parsed action for viewer URIs (`secondlife://`, `sl://`, `hop://`, web map SLURLs)
 * and external `http(s)://` web links, modeled after Official Viewer `llurldispatcher.cpp` and
 * Firestorm `llurlentry.cpp`.
 */
sealed class ViewerUriAction {
    data class Teleport(
        val destination: SlurlDestination,
    ) : ViewerUriAction()

    data class WorldMap(
        val destination: SlurlDestination,
    ) : ViewerUriAction()

    data class Agent(
        val agentId: UUID,
        val verb: ViewerAgentVerb,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class Group(
        val groupId: UUID,
        val verb: ViewerGroupVerb,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class Parcel(
        val parcelId: UUID,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class Chat(
        val channel: Int,
        val message: String,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class ObjectIm(
        val objectId: UUID,
        val name: String,
        val ownerId: UUID? = null,
        val slurl: SlurlDestination? = null,
        val rawSlurl: String? = null,
        val groupOwned: Boolean = false,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class Inventory(
        val itemId: UUID,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class Experience(
        val experienceId: UUID,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class Region(
        val destination: SlurlDestination,
    ) : ViewerUriAction()

    data class Place(
        val placeId: UUID,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class Classified(
        val classifiedId: UUID,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class Event(
        val eventId: Long,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class SpatialPinPack(
        val pins: List<SharedSpatialPinEntry>,
        val packTitle: String? = null,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class UnsupportedAppCommand(
        val command: String,
        val gridHost: String? = null,
    ) : ViewerUriAction()

    data class WebUrl(
        val url: String,
        val host: String,
    ) : ViewerUriAction()
}

/** A validated URI span detected inside a chat message or group notice. */
data class DetectedInlineLink(
    val start: Int,
    val end: Int,
    val rawUri: String,
    val action: ViewerUriAction,
    val customLabel: String? = null,
)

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
    const val LOCAL_COORD_DEFAULT_Z = 20
    const val LOCAL_COORD_MAX_Z = 4096
    const val MAX_INLINE_LABEL_LENGTH = 80

    private val NULL_UUID = UUID(0L, 0L)
    private val REGION_NAME_REGEX = Regex("""[\w .'-]{1,64}""")
    private val LOCAL_COORDINATES_NUMBER_REGEX = Regex("""^[+-]?\d+(?:\.\d+)?$""")
    private val APP_COMMAND_TOKEN_REGEX = Regex("""^[A-Za-z][A-Za-z0-9_-]{0,31}$""")
    private val HOST_AUTHORITY_REGEX = Regex("""(\[[0-9a-fA-F:]+\]|[A-Za-z0-9.-]+)(:\d{1,5})?""")
    private val STRICT_UUID_REGEX =
        Regex("""^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$""")
    private val BRACKETED_LABELED_URI_REGEX =
        Regex("""(?i)\[((?:secondlife|sl|hop|https?)://[^\s<>"\]]+)[ \t]+([^\]\r\n]+)\]""")
    private val INLINE_URI_CANDIDATE_REGEX =
        Regex("""(?i)\b(?:secondlife|sl|hop|https?)://[^\s<>"]+""")
    private val WEB_SLURL_HOSTS =
        setOf(
            "maps.secondlife.com",
            "slurl.com",
            "www.slurl.com",
        )

    /**
     * Parses any supported viewer URI (`secondlife://`, `sl://`, `hop://`, web map SLURLs) or
     * `http(s)://` web URL into a typed [ViewerUriAction].
     */
    fun parseAction(rawUrl: String): ViewerUriAction? {
        val url = rawUrl.trim()
        if (url.isEmpty() || url.any { it.isWhitespace() || it.isISOControl() }) return null

        return when {
            url.startsWith("secondlife://", ignoreCase = true) -> {
                parseViewerSchemeAction(url.substring("secondlife://".length))
            }

            url.startsWith("sl://", ignoreCase = true) -> {
                parseViewerSchemeAction(url.substring("sl://".length))
            }

            url.startsWith("hop://", ignoreCase = true) -> {
                parseHopSchemeAction(url.substring("hop://".length))
            }

            url.startsWith("https://", ignoreCase = true) -> {
                parseWebSchemeAction(url, url.substring("https://".length))
            }

            url.startsWith("http://", ignoreCase = true) -> {
                parseWebSchemeAction(url, url.substring("http://".length))
            }

            else -> {
                null
            }
        }
    }

    /**
     * Scans [text] for bracketed labeled SLURLs (`[secondlife://... Custom Label]`), inline viewer
     * URIs, and `http(s)://` links, trimming trailing sentence punctuation while preserving balanced
     * parentheses inside URLs.
     */
    fun extractInlineLinks(text: String): List<DetectedInlineLink> {
        if (text.isEmpty() || !text.contains("://")) return emptyList()
        val results = mutableListOf<DetectedInlineLink>()
        val coveredRanges = mutableListOf<IntRange>()

        if (text.contains('[')) {
            for (match in BRACKETED_LABELED_URI_REGEX.findAll(text)) {
                val innerUri = trimTrailingPunctuation(match.groupValues[1])
                if (innerUri.isEmpty()) continue
                val action = parseAction(innerUri) ?: continue
                val label = sanitizeInlineLabel(match.groupValues[2])
                val start = match.range.first
                val end = match.range.last + 1
                results +=
                    DetectedInlineLink(
                        start = start,
                        end = end,
                        rawUri = innerUri,
                        action = action,
                        customLabel = label,
                    )
                coveredRanges += start until end
            }
        }

        for (match in INLINE_URI_CANDIDATE_REGEX.findAll(text)) {
            val start = match.range.first
            if (coveredRanges.any { start in it }) continue
            var end = match.range.last + 1
            var candidate = text.substring(start, end)
            candidate = trimTrailingPunctuation(candidate)
            end = start + candidate.length
            if (candidate.isEmpty()) continue
            val action = parseAction(candidate) ?: continue
            results +=
                DetectedInlineLink(
                    start = start,
                    end = end,
                    rawUri = candidate,
                    action = action,
                )
        }
        if (results.size > 1) {
            results.sortBy { it.start }
        }
        return results
    }

    /**
     * Sanitizes user-supplied inline labels (custom bracketed SLURL labels and `objectim` names)
     * by stripping ISO control characters and Unicode bidirectional override/isolate controls,
     * collapsing whitespace, and capping length to [maxLength].
     */
    fun sanitizeInlineLabel(
        raw: String,
        maxLength: Int = MAX_INLINE_LABEL_LENGTH,
    ): String? {
        if (raw.isEmpty() || maxLength <= 0) return null
        val sb = StringBuilder(raw.length.coerceAtMost(maxLength + 1))
        var pendingSpace = false
        for (ch in raw) {
            if (ch.isWhitespace()) {
                if (sb.isNotEmpty()) pendingSpace = true
                continue
            }
            if (ch.isISOControl() || isBidiControl(ch)) continue
            if (pendingSpace) {
                sb.append(' ')
                pendingSpace = false
            }
            sb.append(ch)
        }
        val cleaned = sb.toString().trim()
        if (cleaned.isEmpty()) return null
        return if (cleaned.length <= maxLength) {
            cleaned
        } else {
            val keep = (maxLength - 1).coerceAtLeast(1)
            cleaned.substring(0, keep).trimEnd() + "\u2026"
        }
    }

    /**
     * Strictly parses explicit SLurl link schemes (`secondlife://`, `sl://`, `hop://`,
     * `http(s)://maps.secondlife.com/secondlife/`, `http(s)://(www.)slurl.com/secondlife/`).
     * Rejects plain region names so external `ACTION_VIEW` intents and WebView link interceptors
     * only trigger on genuine SLurl links.
     */
    fun parseUrl(rawUrl: String): SlurlDestination? = when (val action = parseAction(rawUrl)) {
        is ViewerUriAction.Teleport -> action.destination
        is ViewerUriAction.WorldMap -> action.destination
        is ViewerUriAction.Region -> action.destination
        else -> null
    }

    /**
     * Parses bare local coordinates (`<x, y, z>`, `x, y, z`, `x/y/z`, and 2-value `<x, y>` /
     * `x, y` / `x/y` tuples) for direct in-region map jumps. Clamps X and Y to `0..255`, clamps Z
     * to `0..4096`, and defaults omitted Z to [LOCAL_COORD_DEFAULT_Z] (`20`).
     *
     * Rejects URI schemes, single numbers, unbalanced angle brackets, and region-prefixed inputs
     * such as `Ahern/128/128/30`.
     */
    fun parseLocalCoordinates(rawInput: String): LocalCoordinates? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || trimmed.contains(':')) return null

        val hasLeadingBracket = trimmed.startsWith('<')
        val hasTrailingBracket = trimmed.endsWith('>')
        if (hasLeadingBracket != hasTrailingBracket) return null

        val inner = if (hasLeadingBracket) {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            trimmed
        }
        if (inner.isEmpty() || inner.contains('<') || inner.contains('>')) return null

        val hasComma = inner.contains(',')
        val hasSlash = inner.contains('/')
        if (hasComma == hasSlash) return null

        val separator = if (hasComma) ',' else '/'
        val tokens = inner.split(separator).map { it.trim() }
        if (tokens.size != 2 && tokens.size != 3) return null
        if (tokens.any { !LOCAL_COORDINATES_NUMBER_REGEX.matches(it) }) return null

        val x = parseCoordinate(tokens[0])?.coerceIn(MIN_XY, MAX_XY) ?: return null
        val y = parseCoordinate(tokens[1])?.coerceIn(MIN_XY, MAX_XY) ?: return null
        val z = if (tokens.size == 3) {
            parseCoordinate(tokens[2])?.coerceIn(MIN_Z, LOCAL_COORD_MAX_Z) ?: return null
        } else {
            LOCAL_COORD_DEFAULT_Z
        }
        return LocalCoordinates(x = x, y = y, z = z)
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
        val host = normalizeAuthorityHost(gridHost) ?: return null
        return when {
            host == "osgrid.org" || host.endsWith(".osgrid.org") -> "osgrid"
            host == "kitely.com" || host.endsWith(".kitely.com") -> "kitely"
            host.contains("aditi.lindenlab.com") -> "aditi"
            host.contains("agni.lindenlab.com") || host.endsWith(".secondlife.com") -> "agni"
            else -> null
        }
    }

    /**
     * Resolves a SLurl/hop grid authority against built-in grids first, then against saved
     * [customGrids] by comparing normalized login URL hosts.
     */
    fun resolveGridKey(
        gridHost: String?,
        customGrids: Iterable<Grid> = emptyList(),
    ): String? {
        val targetHost = normalizeAuthorityHost(gridHost) ?: return null
        matchKnownGridKey(targetHost)?.let { return it }

        // Exact normalized host match against custom grid loginUrl or gridInfoUrl first.
        for (grid in customGrids) {
            val loginHost = extractUrlHost(grid.loginUrl)
            val infoHost = extractUrlHost(grid.gridInfoUrl)
            if (targetHost == loginHost || targetHost == infoHost) {
                return grid.key
            }
        }

        // Secondary match for OpenSim grids where login URL uses `login.<domain>` while hop uses `<domain>` or `grid.<domain>`.
        for (grid in customGrids) {
            val loginHost = extractUrlHost(grid.loginUrl) ?: continue
            val loginBase = stripCommonGridSubdomain(loginHost)
            val targetBase = stripCommonGridSubdomain(targetHost)
            if (loginBase != null && loginBase == targetBase) {
                return grid.key
            }
        }
        return null
    }

    /**
     * Returns `true` when [destination] carries an explicit [SlurlDestination.gridHost] (such as a
     * `hop://` Hypergrid URI) that resolves to a different grid host than the active session's
     * [activeLoginUrl] / [activeGridInfoUrl].
     *
     * Same-grid `hop://` URIs (including common `login.<domain>` vs `grid.<domain>` aliases) return
     * `false`. Destinations without a `gridHost` also return `false`.
     */
    fun isCrossGridDestination(
        destination: SlurlDestination,
        activeLoginUrl: String?,
        activeGridInfoUrl: String? = null,
    ): Boolean {
        val targetHost = normalizeAuthorityHost(destination.gridHost) ?: return false
        val loginHost = activeLoginUrl?.let(::extractUrlHost) ?: normalizeAuthorityHost(activeLoginUrl)
        val infoHost = activeGridInfoUrl?.let(::extractUrlHost) ?: normalizeAuthorityHost(activeGridInfoUrl)
        if (loginHost == null && infoHost == null) return false

        if (targetHost == loginHost || targetHost == infoHost) return false

        val targetBase = stripCommonGridSubdomain(targetHost)
        if (targetBase != null) {
            val loginBase = loginHost?.let(::stripCommonGridSubdomain)
            val infoBase = infoHost?.let(::stripCommonGridSubdomain)
            if (targetBase == loginBase || targetBase == infoBase) {
                return false
            }
        }
        return true
    }

    private fun parseViewerSchemeAction(body: String): ViewerUriAction? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null

        // Handle secondlife:///app/... and secondlife://app/...
        val normalizedApp = trimmed.trimStart('/')
        if (normalizedApp.startsWith("app/", ignoreCase = true)) {
            return parseAppSubpath(normalizedApp.substring("app/".length), gridHost = null)
        }

        val clean = stripQueryAndFragment(normalizedApp).trimEnd('/')
        if (clean.isEmpty()) return null
        val segments = clean.split('/')

        // Support grid-qualified viewer SLurls like secondlife://util.aditi.lindenlab.com/secondlife/Region/x/y/z
        if (segments.size >= 3 &&
            segments[1].equals("secondlife", ignoreCase = true) &&
            HOST_AUTHORITY_REGEX.matches(segments[0]) &&
            segments[0].contains('.')
        ) {
            val dest = parseRegionSegments(segments.drop(2), gridHost = segments[0]) ?: return null
            return ViewerUriAction.Teleport(dest)
        }

        val dest = parseRegionSegments(segments, gridHost = null) ?: return null
        return ViewerUriAction.Teleport(dest)
    }

    private fun parseHopSchemeAction(body: String): ViewerUriAction? {
        val slash = body.indexOf('/')
        if (slash <= 0 || slash + 1 >= body.length) return null
        val host = body.substring(0, slash).trim()
        if (!HOST_AUTHORITY_REGEX.matches(host)) return null

        val remainder = body.substring(slash + 1).trimStart('/')
        if (remainder.isEmpty()) return null

        if (remainder.startsWith("app/", ignoreCase = true)) {
            return parseAppSubpath(remainder.substring("app/".length), gridHost = host)
        }

        val clean = stripQueryAndFragment(remainder).trim('/')
        if (clean.isEmpty()) return null
        val dest = parseRegionSegments(clean.split('/'), gridHost = host) ?: return null
        return ViewerUriAction.Teleport(dest)
    }

    private fun parseAppSubpath(
        afterAppRaw: String,
        gridHost: String?,
    ): ViewerUriAction? {
        val afterApp = afterAppRaw.trimStart('/')
        if (afterApp.isEmpty()) return null

        return when {
            afterApp.startsWith("teleport/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("teleport/".length)).trim('/')
                if (clean.isEmpty()) return null
                parseRegionSegments(clean.split('/'), gridHost = gridHost)?.let { ViewerUriAction.Teleport(it) }
            }

            afterApp.startsWith("worldmap/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("worldmap/".length)).trim('/')
                if (clean.isEmpty()) return null
                parseRegionSegments(clean.split('/'), gridHost = gridHost)?.let { ViewerUriAction.WorldMap(it) }
            }

            afterApp.startsWith("agent/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("agent/".length)).trim('/')
                val parts = clean.split('/')
                if (parts.size != 2) return null
                val uuid = parseStrictUuid(parts[0]) ?: return null
                val verb =
                    when (parts[1].lowercase()) {
                        "about" -> ViewerAgentVerb.ABOUT
                        "inspect" -> ViewerAgentVerb.INSPECT
                        "im" -> ViewerAgentVerb.IM
                        "pay" -> ViewerAgentVerb.PAY
                        "offerteleport" -> ViewerAgentVerb.OFFER_TELEPORT
                        "requestfriend" -> ViewerAgentVerb.REQUEST_FRIEND
                        "removefriend" -> ViewerAgentVerb.REMOVE_FRIEND
                        "mute" -> ViewerAgentVerb.MUTE
                        "unmute" -> ViewerAgentVerb.UNMUTE
                        "mention" -> ViewerAgentVerb.MENTION
                        "completename" -> ViewerAgentVerb.COMPLETE_NAME
                        "legacyname" -> ViewerAgentVerb.LEGACY_NAME
                        "displayname" -> ViewerAgentVerb.DISPLAY_NAME
                        "username" -> ViewerAgentVerb.USERNAME
                        else -> return null
                    }
                ViewerUriAction.Agent(agentId = uuid, verb = verb, gridHost = gridHost)
            }

            afterApp.startsWith("group/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("group/".length)).trim('/')
                val parts = clean.split('/')
                if (parts.size != 2) return null
                val uuid = parseStrictUuid(parts[0]) ?: return null
                val verb =
                    when (parts[1].lowercase()) {
                        "about" -> ViewerGroupVerb.ABOUT
                        "inspect" -> ViewerGroupVerb.INSPECT
                        "chat" -> ViewerGroupVerb.CHAT
                        else -> return null
                    }
                ViewerUriAction.Group(groupId = uuid, verb = verb, gridHost = gridHost)
            }

            afterApp.startsWith("parcel/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("parcel/".length)).trim('/')
                val parts = clean.split('/')
                if (parts.size != 2 || !parts[1].equals("about", ignoreCase = true)) return null
                val uuid = parseStrictUuid(parts[0]) ?: return null
                ViewerUriAction.Parcel(parcelId = uuid, gridHost = gridHost)
            }

            afterApp.startsWith("chat/", ignoreCase = true) -> {
                val remainder = afterApp.substring("chat/".length)
                val slash = remainder.indexOf('/')
                if (slash <= 0 || slash + 1 >= remainder.length) return null
                val channel = remainder.substring(0, slash).trim().toIntOrNull() ?: return null
                val rawMessage = stripQueryAndFragment(remainder.substring(slash + 1))
                val decoded = decodePercentUtf8(rawMessage)?.trim() ?: return null
                if (decoded.isEmpty()) return null
                ViewerUriAction.Chat(channel = channel, message = decoded, gridHost = gridHost)
            }

            afterApp.startsWith("objectim/", ignoreCase = true) -> {
                parseObjectImSubpath(afterApp.substring("objectim/".length), gridHost = gridHost)
            }

            afterApp.startsWith("inventory/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("inventory/".length)).trim('/')
                val parts = clean.split('/')
                if (parts.size != 2 || !parts[1].equals("select", ignoreCase = true)) return null
                val uuid = parseStrictUuid(parts[0]) ?: return null
                ViewerUriAction.Inventory(itemId = uuid, gridHost = gridHost)
            }

            afterApp.startsWith("experience/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("experience/".length)).trim('/')
                val parts = clean.split('/')
                if (parts.size != 2 || !parts[1].equals("profile", ignoreCase = true)) return null
                val uuid = parseStrictUuid(parts[0]) ?: return null
                ViewerUriAction.Experience(experienceId = uuid, gridHost = gridHost)
            }

            afterApp.startsWith("region/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("region/".length)).trim('/')
                if (clean.isEmpty()) return null
                parseRegionSegments(clean.split('/'), gridHost = gridHost)?.let { ViewerUriAction.Region(it) }
            }

            afterApp.startsWith("place/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("place/".length)).trim('/')
                val parts = clean.split('/')
                if (parts.size != 2 || !parts[1].equals("about", ignoreCase = true)) return null
                val uuid = parseStrictUuid(parts[0]) ?: return null
                ViewerUriAction.Place(placeId = uuid, gridHost = gridHost)
            }

            afterApp.startsWith("classified/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("classified/".length)).trim('/')
                val parts = clean.split('/')
                if (parts.size != 2 || !parts[1].equals("about", ignoreCase = true)) return null
                val uuid = parseStrictUuid(parts[0]) ?: return null
                ViewerUriAction.Classified(classifiedId = uuid, gridHost = gridHost)
            }

            afterApp.startsWith("event/", ignoreCase = true) -> {
                val clean = stripQueryAndFragment(afterApp.substring("event/".length)).trim('/')
                val parts = clean.split('/')
                if (parts.size != 2 || !parts[1].equals("about", ignoreCase = true)) return null
                val eventId = parts[0].trim().toLongOrNull()?.takeIf { it > 0L } ?: return null
                ViewerUriAction.Event(eventId = eventId, gridHost = gridHost)
            }

            afterApp.startsWith("pin/", ignoreCase = true) -> {
                parseSpatialPinSubpath(afterApp.substring("pin/".length), gridHost = gridHost)
            }

            afterApp.startsWith("pinpack/", ignoreCase = true) -> {
                parseSpatialPinPackSubpath(afterApp.substring("pinpack/".length), gridHost = gridHost)
            }

            else -> {
                val command = stripQueryAndFragment(afterApp).substringBefore('/').trim()
                if (!APP_COMMAND_TOKEN_REGEX.matches(command)) return null
                ViewerUriAction.UnsupportedAppCommand(
                    command = command.lowercase(),
                    gridHost = gridHost,
                )
            }
        }
    }

    private fun parseObjectImSubpath(
        remainder: String,
        gridHost: String?,
    ): ViewerUriAction.ObjectIm? {
        val withoutFragment = remainder.substringBefore('#')
        val queryStart = withoutFragment.indexOf('?')
        val pathPart = (if (queryStart >= 0) withoutFragment.substring(0, queryStart) else withoutFragment).trim('/')
        val queryPart = if (queryStart >= 0) withoutFragment.substring(queryStart + 1) else ""
        if (pathPart.contains('/')) return null
        val objectId = parseStrictUuid(pathPart) ?: return null

        val params = parseQueryParams(queryPart)
        val sanitizedName = params["name"]?.let { sanitizeInlineLabel(it) }.orEmpty()
        val ownerId = params["owner"]?.let { parseStrictUuid(it) }
        val rawSlurl = params["slurl"]?.let { sanitizeInlineLabel(it, maxLength = 160) }
        val parsedSlurl = rawSlurl?.let { parse(it) }
        val groupOwned =
            params["groupowned"]?.trim()?.let {
                it.equals("true", ignoreCase = true) || it == "1"
            } ?: false

        return ViewerUriAction.ObjectIm(
            objectId = objectId,
            name = sanitizedName,
            ownerId = ownerId,
            slurl = parsedSlurl,
            rawSlurl = rawSlurl,
            groupOwned = groupOwned,
            gridHost = gridHost,
        )
    }

    /**
     * Builds a shareable single-pin Linkpoint SLURL:
     * `secondlife:///app/pin/<Region>/<x>/<y>/<z>?title=...&note=...&cat=...&color=...`
     * (or `hop://<gridHost>/app/pin/...` when [gridHost] is provided).
     */
    fun buildSpatialPinSlurl(
        pin: SpatialPin,
        gridHost: String? = null,
    ): String {
        val clean = pin.sanitized()
        val prefix = buildPinAuthorityPrefix(gridHost)
        val encodedRegion = encodePercentUtf8(clean.regionName)
        val xStr = formatPinCoord(clean.x)
        val yStr = formatPinCoord(clean.y)
        val zStr = formatPinCoord(clean.z)
        val query = buildList {
            if (clean.title.isNotEmpty()) {
                add("title=${encodeQueryComponent(clean.title)}")
            }
            if (clean.note.isNotEmpty()) {
                add("note=${encodeQueryComponent(clean.note)}")
            }
            add("cat=${clean.category.wireKey}")
            add("color=${clean.color.wireKey}")
        }.joinToString("&")
        return "$prefix/app/pin/$encodedRegion/$xStr/$yStr/$zStr?$query"
    }

    /**
     * Builds a compact regional pin pack Linkpoint SLURL:
     * `secondlife:///app/pinpack/<Region>?name=...&p=<x>,<y>,<z>,<cat>,<color>,<title>,<note>&...`
     * Capped to [SpatialPinLimits.MAX_PACK_PINS] entries and [SpatialPinLimits.MAX_SLURL_LENGTH] chars.
     */
    fun buildSpatialPinPackSlurl(
        regionName: String,
        pins: List<SpatialPin>,
        packTitle: String? = null,
        gridHost: String? = null,
    ): String? {
        val cleanRegion = SpatialPinLimits.sanitizeSingleLine(regionName, SpatialPinLimits.MAX_REGION_LENGTH)
        if (!REGION_NAME_REGEX.matches(cleanRegion)) return null
        val boundedPins = pins
            .filter { it.regionName.equals(cleanRegion, ignoreCase = true) }
            .take(SpatialPinLimits.MAX_PACK_PINS)
            .map { it.sanitized() }
        if (boundedPins.isEmpty()) return null
        if (boundedPins.size == 1 && packTitle.isNullOrBlank()) {
            return buildSpatialPinSlurl(boundedPins.first(), gridHost = gridHost)
        }
        val prefix = buildPinAuthorityPrefix(gridHost)
        val encodedRegion = encodePercentUtf8(cleanRegion)
        val sb = StringBuilder("$prefix/app/pinpack/$encodedRegion?")
        val cleanPackTitle = packTitle
            ?.let { SpatialPinLimits.sanitizeSingleLine(it, SpatialPinLimits.MAX_PACK_TITLE_LENGTH) }
            ?.takeIf { it.isNotEmpty() }
        var hasParam = false
        if (cleanPackTitle != null) {
            sb.append("name=").append(encodeQueryComponent(cleanPackTitle))
            hasParam = true
        }
        var addedCount = 0
        for (pin in boundedPins) {
            val encodedEntry = listOf(
                formatPinCoord(pin.x),
                formatPinCoord(pin.y),
                formatPinCoord(pin.z),
                pin.category.wireKey,
                pin.color.wireKey,
                encodePercentUtf8(pin.title),
                encodePercentUtf8(pin.note),
            ).joinToString(",")
            val paramChunk = (if (hasParam) "&" else "") + "p=" + encodeQueryComponent(encodedEntry)
            if (sb.length + paramChunk.length > SpatialPinLimits.MAX_SLURL_LENGTH) {
                break
            }
            sb.append(paramChunk)
            hasParam = true
            addedCount++
        }
        if (addedCount == 0) return null
        return sb.toString()
    }

    private fun buildPinAuthorityPrefix(gridHost: String?): String {
        val host = gridHost?.trim()?.takeIf { it.isNotEmpty() && HOST_AUTHORITY_REGEX.matches(it) }
        return if (host != null) "hop://$host" else "secondlife://"
    }

    private fun parseSpatialPinSubpath(
        remainder: String,
        gridHost: String?,
    ): ViewerUriAction.SpatialPinPack? {
        if (remainder.length > SpatialPinLimits.MAX_SLURL_LENGTH) return null
        val withoutFragment = remainder.substringBefore('#')
        val queryStart = withoutFragment.indexOf('?')
        val pathPart = (if (queryStart >= 0) withoutFragment.substring(0, queryStart) else withoutFragment).trim('/')
        val queryPart = if (queryStart >= 0) withoutFragment.substring(queryStart + 1) else ""
        if (pathPart.isEmpty()) return null
        val segments = pathPart.split('/')
        if (segments.size !in 1..4 || segments.any { it.isEmpty() }) return null

        val decodedRegion = decodePercentUtf8(segments[0])
            ?.let { SpatialPinLimits.sanitizeSingleLine(it, SpatialPinLimits.MAX_REGION_LENGTH) }
            ?.takeIf { REGION_NAME_REGEX.matches(it) }
            ?: return null

        val x = if (segments.size >= 2) {
            parseFinitePinCoordinate(segments[1])?.coerceIn(SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY) ?: return null
        } else {
            DEFAULT_X.toFloat()
        }
        val y = if (segments.size >= 3) {
            parseFinitePinCoordinate(segments[2])?.coerceIn(SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY) ?: return null
        } else {
            DEFAULT_Y.toFloat()
        }
        val z = if (segments.size >= 4) {
            parseFinitePinCoordinate(segments[3])?.coerceIn(SpatialPinLimits.MIN_Z, SpatialPinLimits.MAX_Z) ?: return null
        } else {
            DEFAULT_Z.toFloat()
        }

        val params = parseQueryParams(queryPart)
        val category = SpatialPinCategory.fromWireKey(params["cat"] ?: params["category"])
        val color = params["color"]?.let { SpatialPinColor.fromWireKey(it) }
            ?: SpatialPinColor.defaultForCategory(category)
        val rawTitle = params["title"] ?: params["t"] ?: ""
        val title = SpatialPinLimits.sanitizeSingleLine(rawTitle, SpatialPinLimits.MAX_TITLE_LENGTH)
            .ifEmpty { category.defaultLabel }
        val rawNote = params["note"] ?: params["n"] ?: ""
        val note = SpatialPinLimits.sanitizeMultiline(rawNote, SpatialPinLimits.MAX_NOTE_LENGTH)

        return ViewerUriAction.SpatialPinPack(
            pins = listOf(
                SharedSpatialPinEntry(
                    regionName = decodedRegion,
                    x = x,
                    y = y,
                    z = z,
                    title = title,
                    note = note,
                    category = category,
                    color = color,
                    gridHost = gridHost,
                ),
            ),
            packTitle = null,
            gridHost = gridHost,
        )
    }

    private fun parseSpatialPinPackSubpath(
        remainder: String,
        gridHost: String?,
    ): ViewerUriAction.SpatialPinPack? {
        if (remainder.length > SpatialPinLimits.MAX_SLURL_LENGTH) return null
        val withoutFragment = remainder.substringBefore('#')
        val queryStart = withoutFragment.indexOf('?')
        if (queryStart < 0) return null
        val pathPart = withoutFragment.substring(0, queryStart).trim('/')
        val queryPart = withoutFragment.substring(queryStart + 1)
        if (pathPart.isEmpty() || pathPart.contains('/') || queryPart.isEmpty()) return null

        val decodedRegion = decodePercentUtf8(pathPart)
            ?.let { SpatialPinLimits.sanitizeSingleLine(it, SpatialPinLimits.MAX_REGION_LENGTH) }
            ?.takeIf { REGION_NAME_REGEX.matches(it) }
            ?: return null

        val multiParams = parseMultiQueryParams(queryPart)
        val rawEntries = multiParams["p"].orEmpty()
        if (rawEntries.isEmpty() || rawEntries.size > SpatialPinLimits.MAX_PACK_PINS) return null

        val packTitle = multiParams["name"]?.firstOrNull()
            ?.let { SpatialPinLimits.sanitizeSingleLine(it, SpatialPinLimits.MAX_PACK_TITLE_LENGTH) }
            ?.takeIf { it.isNotEmpty() }

        val parsedPins = ArrayList<SharedSpatialPinEntry>(rawEntries.size)
        for (rawEntry in rawEntries) {
            val fields = rawEntry.split(',')
            if (fields.size < 6 || fields.size > 7) return null
            val x = parseFinitePinCoordinate(fields[0])?.coerceIn(SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY) ?: return null
            val y = parseFinitePinCoordinate(fields[1])?.coerceIn(SpatialPinLimits.MIN_XY, SpatialPinLimits.MAX_XY) ?: return null
            val z = parseFinitePinCoordinate(fields[2])?.coerceIn(SpatialPinLimits.MIN_Z, SpatialPinLimits.MAX_Z) ?: return null
            val category = SpatialPinCategory.fromWireKey(fields[3])
            val color = fields[4].takeIf { it.isNotBlank() }?.let { SpatialPinColor.fromWireKey(it) }
                ?: SpatialPinColor.defaultForCategory(category)
            val decodedTitle = decodePercentUtf8(fields[5]) ?: return null
            val decodedNote = if (fields.size >= 7) decodePercentUtf8(fields[6]) ?: return null else ""
            val title = SpatialPinLimits.sanitizeSingleLine(decodedTitle, SpatialPinLimits.MAX_TITLE_LENGTH)
                .ifEmpty { category.defaultLabel }
            val note = SpatialPinLimits.sanitizeMultiline(decodedNote, SpatialPinLimits.MAX_NOTE_LENGTH)
            parsedPins += SharedSpatialPinEntry(
                regionName = decodedRegion,
                x = x,
                y = y,
                z = z,
                title = title,
                note = note,
                category = category,
                color = color,
                gridHost = gridHost,
            )
        }
        if (parsedPins.isEmpty()) return null
        return ViewerUriAction.SpatialPinPack(
            pins = parsedPins,
            packTitle = packTitle,
            gridHost = gridHost,
        )
    }

    private fun parseMultiQueryParams(query: String): Map<String, List<String>> {
        if (query.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, MutableList<String>>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val rawKey = pair.substring(0, eq)
            val rawValue = pair.substring(eq + 1)
            val key = decodeQueryComponent(rawKey)?.trim()?.lowercase(Locale.ROOT) ?: continue
            val value = decodeQueryComponent(rawValue) ?: continue
            if (key.isNotEmpty()) {
                result.getOrPut(key) { ArrayList() }.add(value)
            }
        }
        return result
    }

    private fun parseFinitePinCoordinate(token: String): Float? {
        val clean = token.trim()
        if (clean.isEmpty() || !LOCAL_COORDINATES_NUMBER_REGEX.matches(clean)) return null
        val value = clean.toFloatOrNull() ?: return null
        return value.takeIf { it.isFinite() }
    }

    private fun formatPinCoord(value: Float): String {
        val rounded = (value * 10f).roundToInt() / 10f
        return if (rounded == rounded.toInt().toFloat()) {
            rounded.toInt().toString()
        } else {
            String.format(Locale.ROOT, "%.1f", rounded)
        }
    }

    private fun encodePercentUtf8(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val code = b.toInt() and 0xFF
            val isUnreserved = (code in 'A'.code..'Z'.code) ||
                (code in 'a'.code..'z'.code) ||
                (code in '0'.code..'9'.code) ||
                code == '-'.code ||
                code == '_'.code ||
                code == '.'.code ||
                code == '~'.code
            if (isUnreserved) {
                sb.append(code.toChar())
            } else {
                sb.append('%')
                sb.append(HEX_DIGITS[code ushr 4])
                sb.append(HEX_DIGITS[code and 0x0F])
            }
        }
        return sb.toString()
    }

    private fun encodeQueryComponent(value: String): String = encodePercentUtf8(value)

    private val HEX_DIGITS = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F')

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val rawKey = pair.substring(0, eq)
            val rawValue = pair.substring(eq + 1)
            val key = decodeQueryComponent(rawKey)?.trim()?.lowercase() ?: continue
            val value = decodeQueryComponent(rawValue) ?: continue
            if (key.isNotEmpty() && key !in result) {
                result[key] = value
            }
        }
        return result
    }

    private fun decodeQueryComponent(value: String): String? = decodePercentUtf8(value.replace('+', ' '))

    private fun isBidiControl(ch: Char): Boolean = ch == '\u200E' ||
        ch == '\u200F' ||
        ch == '\u061C' ||
        ch in '\u202A'..'\u202E' ||
        ch in '\u2066'..'\u2069'

    private fun parseWebSchemeAction(
        fullUrl: String,
        body: String,
    ): ViewerUriAction? {
        // Prefer web map SLURL teleport interpretation for known SLURL map hosts.
        parseWebMapScheme(stripQueryAndFragment(body))?.let { return ViewerUriAction.Teleport(it) }

        val parsed = runCatching { URI(fullUrl) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host =
            parsed.host
                ?.trim()
                ?.lowercase()
                ?.takeIf { it.isNotEmpty() } ?: return null
        if (!HOST_AUTHORITY_REGEX.matches(host)) return null
        return ViewerUriAction.WebUrl(url = fullUrl, host = host)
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

    private fun parseRegionSegments(
        segments: List<String>,
        gridHost: String?,
    ): SlurlDestination? {
        if (segments.isEmpty() || segments.size > 4) return null
        if (segments.any { it.isEmpty() }) return null

        val decodedRegion = decodePercentUtf8(segments[0])?.trim() ?: return null
        if (!REGION_NAME_REGEX.matches(decodedRegion)) return null

        val x =
            if (segments.size >= 2) {
                parseCoordinate(segments[1])?.coerceIn(MIN_XY, MAX_XY) ?: return null
            } else {
                DEFAULT_X
            }
        val y =
            if (segments.size >= 3) {
                parseCoordinate(segments[2])?.coerceIn(MIN_XY, MAX_XY) ?: return null
            } else {
                DEFAULT_Y
            }
        val z =
            if (segments.size >= 4) {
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

    private fun parseStrictUuid(token: String): UUID? {
        val clean = token.trim()
        if (!STRICT_UUID_REGEX.matches(clean)) return null
        val uuid = runCatching { UUID.fromString(clean) }.getOrNull() ?: return null
        return uuid.takeUnless { it == NULL_UUID }
    }

    private fun normalizeAuthorityHost(rawHost: String?): String? {
        val trimmed = rawHost?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return if (trimmed.startsWith('[')) {
            val endBracket = trimmed.indexOf(']')
            if (endBracket > 1) trimmed.substring(1, endBracket) else null
        } else {
            trimmed.substringBefore(':').takeIf { it.isNotEmpty() }
        }
    }

    private fun extractUrlHost(url: String): String? {
        val clean = url.trim()
        if (clean.isEmpty()) return null
        val host = runCatching { URI(clean).host }.getOrNull() ?: return null
        return normalizeAuthorityHost(host)
    }

    private fun stripCommonGridSubdomain(host: String): String? {
        val stripped =
            when {
                host.startsWith("login.") -> host.removePrefix("login.")
                host.startsWith("grid.") -> host.removePrefix("grid.")
                else -> host
            }
        // Require at least a domain + TLD so we never collapse single-label hosts.
        return stripped.takeIf { it.contains('.') }
    }

    private fun trimTrailingPunctuation(raw: String): String {
        var value = raw
        while (value.isNotEmpty()) {
            val last = value.last()
            val shouldTrim =
                when (last) {
                    '.', ',', ';', ':', '!', '?', '\'', '"', '`' -> true
                    ')' -> value.count { it == ')' } > value.count { it == '(' }
                    ']' -> value.count { it == ']' } > value.count { it == '[' }
                    '}' -> value.count { it == '}' } > value.count { it == '{' }
                    else -> false
                }
            if (!shouldTrim) break
            value = value.dropLast(1)
        }
        return value
    }

    private fun parseCoordinate(token: String): Int? {
        val s = token.trim()
        if (s.isEmpty()) return null
        s.toIntOrNull()?.let { return it }
        val dbl = s.toDoubleOrNull() ?: return null
        if (!dbl.isFinite()) return null
        return dbl.roundToInt()
    }

    private fun stripQueryAndFragment(value: String): String = value.substringBefore('?').substringBefore('#')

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
        val decoder =
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
        return runCatching { decoder.decode(ByteBuffer.wrap(out.toByteArray())).toString() }.getOrNull()
    }
}
