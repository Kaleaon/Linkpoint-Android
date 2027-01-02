package app.linkpoint.core.tools

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/** Visit lifecycle state of a stop inside a [HopItinerary]. */
enum class HopStopStatus {
    PENDING,
    VISITED,
    DEFERRED,
}

/** A single destination stop inside a persistent multi-stop [HopItinerary]. */
data class HopItineraryStop(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val regionName: String,
    val x: Int = SlurlParser.DEFAULT_X,
    val y: Int = SlurlParser.DEFAULT_Y,
    val z: Int = SlurlParser.DEFAULT_Z,
    val slurl: String = HopTourShareCodec.canonicalSlurl(regionName, x, y, z),
    val gridScope: String = "",
    val landmarkAssetId: String? = null,
    val status: HopStopStatus = HopStopStatus.PENDING,
    val visitedAtMs: Long? = null,
    val clueText: String? = null,
    val primSearchKeyword: String? = null,
    val maxPriceLinden: Int? = null,
    val prizeClaimed: Boolean = false,
    val eventEndsAtMs: Long? = null,
) {
    /** True when this stop carries a hunt clue, hidden-prim search hint, or max L$ price cap. */
    val hasHuntHint: Boolean
        get() = !clueText.isNullOrBlank() || !primSearchKeyword.isNullOrBlank() || maxPriceLinden != null
}

/** A persistent multi-stop hop itinerary scoped to a resident account and grid. */
data class HopItinerary(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val stops: List<HopItineraryStop> = emptyList(),
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val eventEndsAtMs: Long? = null,
) {
    val visitedCount: Int get() = stops.count { it.status == HopStopStatus.VISITED }
    val deferredCount: Int get() = stops.count { it.status == HopStopStatus.DEFERRED }
    val pendingCount: Int get() = stops.count { it.status == HopStopStatus.PENDING }
    val claimedPrizeCount: Int get() = stops.count { it.prizeClaimed }
    val isHunt: Boolean
        get() = eventEndsAtMs != null || stops.any { it.hasHuntHint || it.prizeClaimed || it.eventEndsAtMs != null }
    val isCompleted: Boolean get() = stops.isNotEmpty() && stops.all { it.status == HopStopStatus.VISITED }

    /**
     * Returns the next actionable stop: the first [HopStopStatus.PENDING] stop, or if no pending
     * stops remain, the first [HopStopStatus.DEFERRED] stop so full venues can be retried.
     */
    fun nextActionableStop(): HopItineraryStop? = stops.firstOrNull { it.status == HopStopStatus.PENDING }
        ?: stops.firstOrNull { it.status == HopStopStatus.DEFERRED }
}

/** Decoded representation of a shared multi-stop hop tour (from QR or plain-text SLURL list). */
data class DecodedHopTour(
    val name: String,
    val stops: List<HopItineraryStop>,
    val eventEndsAtMs: Long? = null,
)

/**
 * Pure-Kotlin encoder and parser for sharing and importing multi-stop hop tours via:
 * - Compact QR URI payloads (`linkpoint://tour?name=...&s=...`)
 * - Plain-text multi-line SLURL lists (optional tour header + numbered or plain `Title - SLURL` lines)
 */
object HopTourShareCodec {
    const val MAX_QR_PAYLOAD_BYTES: Int = 2_200
    const val MAX_IMPORT_STOPS: Int = 64
    const val DEFAULT_TOUR_NAME: String = "Shared Hop Tour"

    private const val SCHEME_LINKPOINT = "linkpoint"
    private const val HOST_TOUR = "tour"
    private const val FIELD_SEPARATOR = "~"
    private const val STOP_SEPARATOR = ";"

    private val SLURL_REGEX = Regex("""(?:secondlife|sl|hop|https?)://\S+""", RegexOption.IGNORE_CASE)
    private val REGION_COORDS_REGEX = Regex("""^[^/]+/\d+(?:/\d+(?:/\d+)?)?$""")
    private val LEADING_BULLET_REGEX = Regex("""^\s*(?:\d+[.)]\s*|[-*•]\s*)""")

    /** Formats a canonical SLURL (`secondlife://...` or `hop://<gridHost>/...`) for a stop. */
    fun canonicalSlurl(
        regionName: String,
        x: Int = SlurlParser.DEFAULT_X,
        y: Int = SlurlParser.DEFAULT_Y,
        z: Int = SlurlParser.DEFAULT_Z,
        gridHost: String? = null,
    ): String {
        val cleanRegion = regionName.trim()
        if (cleanRegion.isEmpty()) return ""
        val cx = x.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val cy = y.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val cz = z.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val encodedRegion = cleanRegion.replace(" ", "%20")
        val host = gridHost?.trim()?.takeIf { it.isNotEmpty() }
        return if (host != null) {
            "hop://$host/$encodedRegion/$cx/$cy/$cz"
        } else {
            "secondlife://$encodedRegion/$cx/$cy/$cz"
        }
    }

    /** Encodes [itinerary] as a human-readable plain-text SLURL bundle for clipboard sharing. */
    fun encodePlainText(itinerary: HopItinerary): String {
        val title = itinerary.name.trim().ifEmpty { DEFAULT_TOUR_NAME }
        val lines = ArrayList<String>(itinerary.stops.size + 2)
        lines.add("# $title")
        itinerary.eventEndsAtMs?.takeIf { it > 0L }?.let { endsAt ->
            lines.add("# Ends: $endsAt")
        }
        itinerary.stops.forEachIndexed { index, stop ->
            val slurl = stop.slurl.trim().ifEmpty {
                canonicalSlurl(
                    regionName = stop.regionName,
                    x = stop.x,
                    y = stop.y,
                    z = stop.z,
                    gridHost = stop.gridScope.takeIf { it.contains('.') || it.contains(':') },
                )
            }
            val label = stop.title.trim().ifEmpty { stop.regionName.trim() }
            val meta = buildList {
                stop.clueText?.trim()?.takeIf { it.isNotEmpty() }?.let { add("clue: ${sanitizePlainMeta(it)}") }
                stop.primSearchKeyword?.trim()?.takeIf { it.isNotEmpty() }?.let { add("prim: ${sanitizePlainMeta(it)}") }
                stop.maxPriceLinden?.takeIf { it >= 0 }?.let { add("max: L\$$it") }
                stop.eventEndsAtMs?.takeIf { it > 0L }?.let { add("ends: $it") }
            }
            val suffix = if (meta.isNotEmpty()) " | ${meta.joinToString(" | ")}" else ""
            lines.add("${index + 1}. $label - $slurl$suffix")
        }
        return lines.joinToString("\n")
    }

    /**
     * Encodes [itinerary] into a compact `linkpoint://tour?...` QR payload.
     * Returns `null` if the itinerary has no valid stops or the encoded payload exceeds
     * [MAX_QR_PAYLOAD_BYTES].
     */
    fun encodeQrPayload(itinerary: HopItinerary): String? {
        if (itinerary.stops.isEmpty()) return null
        val cleanName = sanitizeComponent(itinerary.name).ifEmpty { DEFAULT_TOUR_NAME }
        val encodedStops = itinerary.stops.take(MAX_IMPORT_STOPS).mapNotNull { stop ->
            val region = sanitizeComponent(stop.regionName)
            if (region.isEmpty()) return@mapNotNull null
            val title = sanitizeComponent(stop.title).ifEmpty { region }
            val cx = stop.x.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
            val cy = stop.y.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
            val cz = stop.z.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
            val grid = sanitizeComponent(stop.gridScope)
            val clue = stop.clueText?.let(::sanitizeComponent).orEmpty()
            val prim = stop.primSearchKeyword?.let(::sanitizeComponent).orEmpty()
            val maxPrice = stop.maxPriceLinden?.takeIf { it >= 0 }?.toString().orEmpty()
            val stopEnds = stop.eventEndsAtMs?.takeIf { it > 0L }?.toString().orEmpty()
            val hasHuntFields = clue.isNotEmpty() || prim.isNotEmpty() || maxPrice.isNotEmpty() || stopEnds.isNotEmpty()
            val fields = buildList {
                add(encodePart(region))
                add(cx.toString())
                add(cy.toString())
                add(cz.toString())
                add(encodePart(title))
                add(encodePart(grid))
                if (hasHuntFields) {
                    add(encodePart(clue))
                    add(encodePart(prim))
                    add(maxPrice)
                    if (stopEnds.isNotEmpty()) {
                        add(stopEnds)
                    }
                }
            }
            fields.joinToString(FIELD_SEPARATOR)
        }
        if (encodedStops.isEmpty()) return null
        val endsParam = itinerary.eventEndsAtMs?.takeIf { it > 0L }?.let { "&ends=$it" }.orEmpty()
        val payload =
            "$SCHEME_LINKPOINT://$HOST_TOUR?name=${encodeQuery(cleanName)}&s=${encodedStops.joinToString(STOP_SEPARATOR)}$endsParam"
        if (payload.toByteArray(Charsets.UTF_8).size > MAX_QR_PAYLOAD_BYTES) {
            return null
        }
        return payload
    }

    /**
     * Decodes a `linkpoint://tour?...` QR URI payload, or returns `null` if invalid.
     */
    fun decodeQrUri(raw: String): DecodedHopTour? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("$SCHEME_LINKPOINT://", ignoreCase = true)) return null
        if (trimmed.any { it.isISOControl() }) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals(SCHEME_LINKPOINT, ignoreCase = true)) return null
        if (!uri.host.equals(HOST_TOUR, ignoreCase = true)) return null
        if (uri.userInfo != null || uri.port != -1 || uri.rawFragment != null) return null
        val rawQuery = uri.rawQuery?.takeIf { it.isNotBlank() } ?: return null

        val params = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            if (eq <= 0) return null
            val key = decodeQuery(pair.substring(0, eq)) ?: return null
            val value = pair.substring(eq + 1)
            params[key] = value
        }

        val name = params["name"]?.let(::decodeQuery)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_TOUR_NAME
        val tourEndsAtMs = params["ends"]?.toLongOrNull()?.takeIf { it > 0L }
        val rawStops = params["s"]?.takeIf { it.isNotBlank() } ?: return null
        val stops = ArrayList<HopItineraryStop>()
        for (token in rawStops.split(STOP_SEPARATOR)) {
            if (stops.size >= MAX_IMPORT_STOPS) break
            if (token.isBlank()) continue
            val parts = token.split(FIELD_SEPARATOR)
            if (parts.size < 4) continue
            val region = decodePart(parts[0])?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val x = parts[1].toIntOrNull()?.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY) ?: SlurlParser.DEFAULT_X
            val y = parts[2].toIntOrNull()?.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY) ?: SlurlParser.DEFAULT_Y
            val z = parts[3].toIntOrNull()?.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z) ?: SlurlParser.DEFAULT_Z
            val title = parts.getOrNull(4)?.let(::decodePart)?.trim()?.takeIf { it.isNotEmpty() } ?: region
            val gridScope = parts.getOrNull(5)?.let(::decodePart)?.trim().orEmpty()
            val clueText = parts.getOrNull(6)?.let(::decodePart)?.trim()?.takeIf { it.isNotEmpty() }
            val primKeyword = parts.getOrNull(7)?.let(::decodePart)?.trim()?.takeIf { it.isNotEmpty() }
            val maxPriceLinden = parts.getOrNull(8)?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
            val stopEndsAtMs = parts.getOrNull(9)?.trim()?.toLongOrNull()?.takeIf { it > 0L }
            val gridHost = gridScope.takeIf { it.contains('.') || it.contains(':') }
            stops.add(
                HopItineraryStop(
                    title = title,
                    regionName = region,
                    x = x,
                    y = y,
                    z = z,
                    slurl = canonicalSlurl(region, x, y, z, gridHost = gridHost),
                    gridScope = gridScope,
                    clueText = clueText,
                    primSearchKeyword = primKeyword,
                    maxPriceLinden = maxPriceLinden,
                    eventEndsAtMs = stopEndsAtMs,
                ),
            )
        }
        if (stops.isEmpty()) return null
        return DecodedHopTour(name = name, stops = stops, eventEndsAtMs = tourEndsAtMs)
    }

    /**
     * Decodes either a `linkpoint://tour?...` QR URI or a plain-text multi-line SLURL list.
     * Returns `null` if no valid SLURL stops are found.
     */
    fun decode(raw: String): DecodedHopTour? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("$SCHEME_LINKPOINT://$HOST_TOUR", ignoreCase = true)) {
            return decodeQrUri(trimmed)
        }

        var tourName: String? = null
        var tourEndsAtMs: Long? = null
        val stops = ArrayList<HopItineraryStop>()
        for (rawLine in trimmed.lineSequence()) {
            if (stops.size >= MAX_IMPORT_STOPS) break
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                val candidate = line.removePrefix("#").trim()
                if (candidate.startsWith("ends:", ignoreCase = true)) {
                    val parsedEnds = candidate.substringAfter(':').trim().toLongOrNull()?.takeIf { it > 0L }
                    if (parsedEnds != null && tourEndsAtMs == null) {
                        tourEndsAtMs = parsedEnds
                    }
                } else if (tourName == null && candidate.isNotEmpty()) {
                    tourName = candidate
                }
                continue
            }

            val slurlMatch = SLURL_REGEX.find(line)
            val candidateUrl = if (slurlMatch != null) {
                slurlMatch.value.trimEnd(',', ';', ')', ']')
            } else {
                val stripped = line.replace(LEADING_BULLET_REGEX, "").trim()
                if (!REGION_COORDS_REGEX.matches(stripped)) continue
                stripped
            }
            val dest = SlurlParser.parse(candidateUrl) ?: continue
            val beforeUrl = if (slurlMatch != null) {
                line.substring(0, slurlMatch.range.first)
                    .replace(LEADING_BULLET_REGEX, "")
                    .trim()
                    .trimEnd('-', ':', '—', '–', '|')
                    .trim()
            } else {
                ""
            }
            val afterUrl = if (slurlMatch != null) {
                line.substring(slurlMatch.range.last + 1).trim()
            } else {
                ""
            }
            var clueText: String? = null
            var primKeyword: String? = null
            var maxPriceLinden: Int? = null
            var stopEndsAtMs: Long? = null
            if (afterUrl.isNotEmpty()) {
                for (segment in afterUrl.split('|')) {
                    val token = segment.trim()
                    if (token.isEmpty()) continue
                    when {
                        token.startsWith("clue:", ignoreCase = true) -> {
                            clueText = token.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                        }

                        token.startsWith("prim:", ignoreCase = true) -> {
                            primKeyword = token.substringAfter(':').trim().takeIf { it.isNotEmpty() }
                        }

                        token.startsWith("max:", ignoreCase = true) -> {
                            val rawPrice = token.substringAfter(':').trim()
                                .removePrefix("L$")
                                .removePrefix("l$")
                                .trim()
                            maxPriceLinden = rawPrice.toIntOrNull()?.takeIf { it >= 0 }
                        }

                        token.startsWith("ends:", ignoreCase = true) -> {
                            stopEndsAtMs = token.substringAfter(':').trim().toLongOrNull()?.takeIf { it > 0L }
                        }
                    }
                }
            }
            val title = beforeUrl.ifEmpty { dest.region }
            val gridHost = dest.gridHost?.trim().orEmpty()
            val slurl = if (slurlMatch != null) {
                candidateUrl
            } else {
                canonicalSlurl(dest.region, dest.x, dest.y, dest.z, gridHost = gridHost.ifEmpty { null })
            }
            stops.add(
                HopItineraryStop(
                    title = title,
                    regionName = dest.region,
                    x = dest.x,
                    y = dest.y,
                    z = dest.z,
                    slurl = slurl,
                    gridScope = gridHost,
                    clueText = clueText,
                    primSearchKeyword = primKeyword,
                    maxPriceLinden = maxPriceLinden,
                    eventEndsAtMs = stopEndsAtMs,
                ),
            )
        }
        if (stops.isEmpty()) return null
        return DecodedHopTour(
            name = tourName ?: DEFAULT_TOUR_NAME,
            stops = stops,
            eventEndsAtMs = tourEndsAtMs,
        )
    }

    private fun sanitizeComponent(raw: String): String = raw.trim().replace("\n", " ").replace("\r", " ")

    private fun sanitizePlainMeta(raw: String): String = sanitizeComponent(raw).replace("|", "/")

    private fun encodeQuery(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    private fun decodeQuery(value: String): String? = runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrNull()

    private fun encodePart(value: String): String = encodeQuery(value)
        .replace("~", "%7E")
        .replace(";", "%3B")

    private fun decodePart(value: String): String? = decodeQuery(value)
}
