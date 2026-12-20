package app.linkpoint.core.tools

import app.linkpoint.core.login.LoginClient
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.URI
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.core.inventory.NotecardParser as InventoryNotecardParser

/**
 * Pure-Kotlin parser for Second Life Notecard assets (`AssetType = 7`).
 *
 * Official SL notecards use the `Linden text version 2` container framing
 * `LLEmbeddedItems version 1` and `Text length <N>` followed by `<N>` UTF-8 bytes
 * of body text. Also handles plain-text notecards from OpenSim grids gracefully.
 */
object NotecardParser {
    private val urlRegex = Regex("""(?:secondlife://[^\s<>"']+|hop://[^\s<>"']+|https?://maps\.secondlife\.com/secondlife/[^\s<>"']+)""", RegexOption.IGNORE_CASE)

    fun parseText(rawBytes: ByteArray): String = InventoryNotecardParser.extractBodyText(rawBytes)

    /** Extract distinct SLurl destinations embedded inside notecard body text. */
    fun extractSlurls(text: String): List<SlurlDestination> = urlRegex.findAll(text)
        .mapNotNull { SlurlParser.parseUrl(it.value.trimEnd('.', ',', ')', ']')) }
        .distinct()
        .toList()
}

/**
 * Typed error codes for gesture creation and upload operations in [app.linkpoint.core.ViewerSession],
 * allowing UI layers to render localized error messages without adding Android resource
 * dependencies to `:core`.
 */
enum class GestureAuthoringError {
    LIBRARY_GESTURE_READ_ONLY,
    NO_MODIFY_PERMISSION,
    LIBRARY_FOLDER_READ_ONLY,
    CAPABILITY_UNAVAILABLE,
    UPDATE_REQUEST_HTTP_ERROR,
    MALFORMED_UPDATE_RESPONSE,
    UPLOAD_DENIED_BY_REGION,
    UPLOAD_HTTP_ERROR,
    SAVE_FAILED_STATE,
    CREATE_TIMEOUT,
}

/** Common contract for typed gesture authoring exceptions preserving standard JVM exception types. */
interface GestureAuthoringFailure {
    val error: GestureAuthoringError
    val itemName: String?
    val httpStatus: Int?
    val detail: String?
}

/** Validation or permission failure (`IllegalArgumentException` subclass) during gesture authoring. */
class GestureAuthoringValidationException(
    override val error: GestureAuthoringError,
    message: String,
    override val itemName: String? = null,
    override val detail: String? = null,
) : IllegalArgumentException(message),
    GestureAuthoringFailure {
    override val httpStatus: Int? = null
}

/** Network, protocol, or timeout failure (`IOException` subclass) during gesture authoring. */
class GestureAuthoringIoException(
    override val error: GestureAuthoringError,
    message: String,
    override val itemName: String? = null,
    override val httpStatus: Int? = null,
    override val detail: String? = null,
) : IOException(message),
    GestureAuthoringFailure

/**
 * Parsed payload of a Second Life / OpenSim landmark asset (`AT_LANDMARK = 3`, `Landmark version 2`).
 */
data class ParsedLandmarkAsset(
    val regionId: UUID?,
    val localX: Int,
    val localY: Int,
    val localZ: Int,
    val regionHandle: Long,
) {
    val gridX: Int get() = ((regionHandle ushr 32) / 256L).toInt()
    val gridY: Int get() = ((regionHandle and 0xFFFFFFFFL) / 256L).toInt()
}

/**
 * A resident's favorite landmark resolved to a simulator region name and local coordinates,
 * suitable for caching and formatting as a login start URI (`uri:Region&x&y&z`).
 */
data class ResolvedFavoriteLandmark(
    val itemId: UUID,
    val assetId: UUID?,
    val name: String,
    val regionName: String,
    val x: Int,
    val y: Int,
    val z: Int,
) {
    /** Login `start` parameter format validated through [LoginClient.normalizeStart]. */
    fun toStartLocationUri(): String = LoginClient.normalizeStart("uri:$regionName&$x&$y&$z")

    fun coordinatesLabel(): String = "$regionName ($x, $y, $z)"
}

/**
 * Snapshot emitted by [app.linkpoint.core.ViewerSession.resolvedFavoriteLandmarks].
 * [loaded] is `true` only once the session's `Favorites` folder has been fetched from the grid
 * (preventing pre-load empty emissions from wiping an existing on-disk login cache).
 */
data class ResolvedFavoritesSnapshot(
    val loaded: Boolean = false,
    val items: List<ResolvedFavoriteLandmark> = emptyList(),
)

/**
 * Pure-Kotlin parser for Second Life / OpenSim `Landmark version 2` text assets.
 *
 * Example payload:
 * ```
 * Landmark version 2
 * region_id 12345678-1234-1234-1234-123456789abc
 * local_pos 128.5 128.25 30.0
 * region_handle 1099511628032000
 * ```
 */
object LandmarkParser {
    private val WHITESPACE = Regex("""\s+""")

    fun parse(raw: String): ParsedLandmarkAsset? {
        if (raw.isBlank()) return null
        var regionId: UUID? = null
        var localX: Int? = null
        var localY: Int? = null
        var localZ: Int? = null
        var regionHandle: Long? = null

        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val tokens = line.split(WHITESPACE)
            when (tokens[0].lowercase()) {
                "region_id" -> {
                    if (tokens.size >= 2) {
                        regionId = runCatching { UUID.fromString(tokens[1]) }.getOrNull()
                    }
                }

                "local_pos" -> {
                    if (tokens.size >= 4) {
                        val x = tokens[1].toFloatOrNull()
                        val y = tokens[2].toFloatOrNull()
                        val z = tokens[3].toFloatOrNull()
                        if (x != null && y != null && z != null && x.isFinite() && y.isFinite() && z.isFinite()) {
                            localX = x.roundToInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
                            localY = y.roundToInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
                            localZ = z.roundToInt().coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
                        }
                    }
                }

                "region_handle" -> {
                    if (tokens.size >= 2) {
                        regionHandle = tokens[1].toULongOrNull()?.toLong()
                    }
                }
            }
        }

        val handle = regionHandle ?: return null
        if (handle == 0L) return null
        val gridX = ((handle ushr 32) / 256L).toInt()
        val gridY = ((handle and 0xFFFFFFFFL) / 256L).toInt()
        if (gridX <= 0 && gridY <= 0) return null

        return ParsedLandmarkAsset(
            regionId = regionId,
            localX = localX ?: SlurlParser.DEFAULT_X,
            localY = localY ?: SlurlParser.DEFAULT_Y,
            localZ = localZ ?: SlurlParser.DEFAULT_Z,
            regionHandle = handle,
        )
    }
}

enum class LinkService { TELEGRAM, DISCORD, WEB }

@Serializable
data class ContactLink(val service: LinkService, val label: String, val url: String?)

@Serializable
data class Contact(
    /** The resident's Second Life UUID. */
    val id: String,
    val name: String,
    val note: String = "",
    val links: List<ContactLink> = emptyList(),
    val savedAt: Long,
    val updatedAt: Long,
)

sealed class LinkResult {
    data class Ok(val link: ContactLink) : LinkResult()
    data class Error(val message: String) : LinkResult()
}

object Contacts {
    const val MAX_CONTACTS = 2000
    const val MAX_NOTE = 1000
    private val TELEGRAM_USER = Regex("^[A-Za-z][A-Za-z0-9_]{4,31}$")
    private val TELEGRAM_URL = Regex("^(?:https?://)?(?:t\\.me|telegram\\.me)/([^/?#\\s]+)/?(?:[?#].*)?$", RegexOption.IGNORE_CASE)
    private val DISCORD_ID = Regex("^\\d{17,20}$")
    private val DISCORD_NAME = Regex("^[a-z0-9_.]{2,32}$")
    private val DISCORD_URL = Regex("^(?:https?://)?(?:www\\.)?discord(?:app)?\\.com/users/(\\d{17,20})/?$", RegexOption.IGNORE_CASE)

    /**
     * Validate and normalise a link the user typed or pasted. Only http(s) URLs are ever opened:
     * a javascript: or data: URL is rejected, not escaped.
     */
    fun normalizeLink(service: LinkService, input: String): LinkResult {
        val text = input.trim()
        if (text.isEmpty()) return LinkResult.Error("Enter a value for this link.")
        when (service) {
            LinkService.TELEGRAM -> {
                val user = (TELEGRAM_URL.find(text)?.groupValues?.get(1) ?: text).removePrefix("@")
                if (!TELEGRAM_USER.matches(user)) return LinkResult.Error("Telegram usernames are 5-32 letters, digits or underscores, starting with a letter.")
                return LinkResult.Ok(ContactLink(service, "@$user", "https://t.me/$user"))
            }

            LinkService.DISCORD -> {
                val value = DISCORD_URL.find(text)?.groupValues?.get(1) ?: text.removePrefix("@")
                if (DISCORD_ID.matches(value)) return LinkResult.Ok(ContactLink(service, value, "https://discord.com/users/$value"))
                // Discord cannot link to a username, only to a numeric id, so a username is kept as a label.
                if (DISCORD_NAME.matches(value.lowercase()) && !value.all { it.isDigit() }) return LinkResult.Ok(ContactLink(service, value, null))
                return LinkResult.Error("Enter a Discord user id (17-20 digits), a profile link, or a username.")
            }

            LinkService.WEB -> {
                val uri = try {
                    URI(if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(text)) text else "https://$text")
                } catch (_: Exception) {
                    return LinkResult.Error("That is not a valid web address.")
                }
                if (uri.scheme != "https" && uri.scheme != "http") return LinkResult.Error("Only http and https links are allowed.")
                if (uri.userInfo != null) return LinkResult.Error("Links with a username or password are not allowed.")
                val host = uri.host ?: return LinkResult.Error("That is not a valid web address.")
                if (!host.contains('.')) return LinkResult.Error("That is not a valid web address.")
                val path = (uri.rawPath ?: "").let { if (it == "/") "" else it }
                return LinkResult.Ok(ContactLink(service, "$host$path".take(80), uri.toString()))
            }
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(list: Collection<Contact>): String = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Contact.serializer()), list.toList())

    /** Stored data is not trusted: unusable records are dropped, fields are clamped, links re-validated. */
    fun decode(text: String?, now: Long = System.currentTimeMillis()): List<Contact> {
        if (text.isNullOrBlank()) return emptyList()
        val raw = try {
            json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Contact.serializer()), text)
        } catch (_: Exception) {
            return emptyList()
        }
        val seen = HashSet<String>()
        return raw.mapNotNull { c ->
            val id = c.id.trim()
            val name = c.name.trim()
            if (id.isEmpty() || name.isEmpty() || !seen.add(id)) return@mapNotNull null
            val links = c.links.filter { l -> l.url == null || Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(l.url) }
                .distinctBy { it.service }.map { it.copy(label = it.label.take(80)) }
            Contact(id, name.take(120), c.note.take(MAX_NOTE), links, if (c.savedAt > 0) c.savedAt else now, if (c.updatedAt > 0) c.updatedAt else now)
        }.take(MAX_CONTACTS)
    }
}
